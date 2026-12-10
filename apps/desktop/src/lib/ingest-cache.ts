import { readFile, writeFile, fileExists } from "@/commands/fs"
import { normalizePath, isAbsolutePath } from "@/lib/path-utils"

/**
 * SHA256-based ingest cache.
 * Stores hash of source file content → skips re-ingest if unchanged.
 * Cache file: .llm-wiki/ingest-cache.json
 */

interface CacheEntry {
  hash: string
  timestamp: number
  filesWritten: string[]
}

interface CacheData {
  entries: Record<string, CacheEntry> // keyed by source filename
  hashMigrationVersion?: number
}

const HASH_MIGRATION_VERSION = 1

function normalizeContentForHash(content: string): string {
  return content.replace(/\r\n/g, "\n").replace(/\r/g, "\n").trimEnd()
}

function normalizeSourceForHash(sourceIdentity: string, content: string): string {
  const normalized = normalizeContentForHash(content)
  if (!/\.md$/i.test(sourceIdentity) || !normalized.startsWith("---\n")) {
    return normalized
  }
  const end = normalized.indexOf("\n---\n", 3)
  if (end < 0) return normalized

  const frontmatter = normalized.slice(4, end)
  const volatileFields: RegExp[] = []
  if (/^type:[ \t]*["']?mobile-daily["']?[ \t]*$/m.test(frontmatter)) {
    volatileFields.push(/^updated_at:[ \t]*["']?\d{4}-\d{2}-\d{2}T[^\n]+$/u)
  } else if (
    /(?:^|\/)Resound-Memory\//i.test(normalizePath(sourceIdentity)) ||
    /^来源:[ \t]*["']?自动生成，请勿手动修改/m.test(frontmatter)
  ) {
    volatileFields.push(/^更新:[ \t]*["']?\d{4}-\d{2}-\d{2}[ T][^\n]+$/u)
    if (/^类型:[ \t]*["']?使用说明["']?[ \t]*$/m.test(frontmatter)) {
      volatileFields.push(/^条数:[ \t]*\d+[ \t]*$/u)
    }
  } else {
    return normalized
  }

  const stableFrontmatter = frontmatter
    .split("\n")
    .filter((line) => !volatileFields.some((pattern) => pattern.test(line)))
  return ["---", ...stableFrontmatter, normalized.slice(end + 1)].join("\n")
}

async function computeSourceHashes(
  sourceIdentity: string,
  content: string,
): Promise<{ stableHash: string; allHashes: string[] }> {
  const stable = normalizeSourceForHash(sourceIdentity, content)
  const normalized = normalizeContentForHash(content)
  const stableHash = await sha256(stable)
  const legacyVariants = [...new Set([normalized, content])].filter((text) => text !== stable)
  const legacyHashes = await Promise.all(legacyVariants.map(sha256))
  return {
    stableHash,
    allHashes: [stableHash, ...legacyHashes],
  }
}

async function sha256(content: string): Promise<string> {
  const encoder = new TextEncoder()
  const data = encoder.encode(content)
  const hashBuffer = await crypto.subtle.digest("SHA-256", data)
  const hashArray = Array.from(new Uint8Array(hashBuffer))
  return hashArray.map((b) => b.toString(16).padStart(2, "0")).join("")
}

const cacheLocks = new Map<string, Promise<void>>()
const DAILY_INGEST_INTERVAL_MS = 60 * 60 * 1000

async function withCacheLock<T>(projectPath: string, fn: () => Promise<T>): Promise<T> {
  const key = normalizePath(projectPath).toLowerCase()
  const prev = cacheLocks.get(key) ?? Promise.resolve()
  let release!: () => void
  const next = new Promise<void>((resolve) => {
    release = resolve
  })
  const chained = prev.then(() => next)
  cacheLocks.set(key, chained)
  await prev
  try {
    return await fn()
  } finally {
    release()
    if (cacheLocks.get(key) === chained) {
      cacheLocks.delete(key)
    }
  }
}

function findCacheEntryMatch(
  entries: Record<string, CacheEntry>,
  sourceIdentity: string,
  hashes: readonly string[],
): { key: string; entry: CacheEntry } | undefined {
  const direct = entries[sourceIdentity]
  if (direct && hashes.includes(direct.hash)) return { key: sourceIdentity, entry: direct }
  const targetLower = normalizePath(sourceIdentity).toLowerCase()
  const targetBase = targetLower.split("/").pop() ?? targetLower
  let baseMatch: { key: string; entry: CacheEntry } | undefined
  for (const [k, v] of Object.entries(entries)) {
    if (!hashes.includes(v.hash)) continue
    const kLower = normalizePath(k).toLowerCase()
    if (kLower === targetLower) return { key: k, entry: v }
    const kBase = kLower.split("/").pop() ?? kLower
    if (kBase === targetBase && !baseMatch) {
      baseMatch = { key: k, entry: v }
    }
  }
  return baseMatch
}

async function upgradeMatchedEntryHash(
  projectPath: string,
  entryKey: string,
  matchedHash: string,
  stableHash: string,
): Promise<void> {
  if (matchedHash === stableHash) return
  await withCacheLock(projectPath, async () => {
    const cache = await loadCache(projectPath)
    const current = cache.entries[entryKey]
    if (!current || current.hash !== matchedHash) return
    await saveCache(projectPath, {
      ...cache,
      entries: {
        ...cache.entries,
        [entryKey]: { ...current, hash: stableHash },
      },
    })
  })
}

/**
 * One-time upgrade for pre-existing cache entries whose hashes were computed
 * before volatile generated timestamps were stripped. Rehashes untouched source
 * files on disk in place so future timestamp-only refreshes stay cache hits.
 */
export async function migrateLegacyIngestCacheHashes(projectPath: string): Promise<number> {
  const pp = normalizePath(projectPath)
  return withCacheLock(pp, async () => {
    const cache = await loadCache(pp)
    if (cache.hashMigrationVersion === HASH_MIGRATION_VERSION) return 0

    const entryPairs = Object.entries(cache.entries)
    if (entryPairs.length === 0) return 0

    let migrated = 0
    const nextEntries: Record<string, CacheEntry> = { ...cache.entries }
    for (const [sourceIdentity, entry] of entryPairs) {
      if (!/\.md$/i.test(sourceIdentity)) continue
      const fullPath = isAbsolutePath(sourceIdentity)
        ? normalizePath(sourceIdentity)
        : `${pp}/raw/sources/${normalizePath(sourceIdentity).replace(/^\/+/, "")}`
      let content: string
      try {
        content = await readFile(fullPath)
      } catch {
        continue
      }
      if (!content) continue
      const stable = normalizeSourceForHash(sourceIdentity, content)
      const normalized = normalizeContentForHash(content)
      if (stable === normalized) continue
      const { stableHash, allHashes } = await computeSourceHashes(sourceIdentity, content)
      if (entry.hash === stableHash) continue
      if (allHashes.includes(entry.hash)) {
        nextEntries[sourceIdentity] = { ...entry, hash: stableHash }
        migrated += 1
      }
    }

    await saveCache(pp, {
      ...cache,
      entries: nextEntries,
      hashMigrationVersion: HASH_MIGRATION_VERSION,
    })
    return migrated
  })
}

function cachePath(projectPath: string): string {
  return `${normalizePath(projectPath)}/.llm-wiki/ingest-cache.json`
}

async function loadCache(projectPath: string): Promise<CacheData> {
  try {
    const raw = await readFile(cachePath(projectPath))
    return JSON.parse(raw) as CacheData
  } catch {
    return { entries: {} }
  }
}

/** Source identities with a recorded successful ingest result. */
export async function listIngestedSourceIdentities(projectPath: string): Promise<string[]> {
  const cache = await loadCache(projectPath)
  return Object.keys(cache.entries)
}

/** Delay automatic re-ingest of today's continuously edited reports. */
export async function dailyIngestReadyAt(
  projectPath: string,
  identity: string,
  sourcePath: string,
  now = Date.now(),
): Promise<number> {
  const date = new Date(now).toLocaleDateString("sv-SE")
  const name = normalizePath(identity).split("/").pop() ?? ""
  if (name !== date + ".md" && !(name.startsWith(date + "-") && name.endsWith("_daily-record.md"))) {
    return 0
  }
  const { entries } = await loadCache(projectPath)
  const timestamp = entries[identity]?.timestamp
  if (!timestamp || timestamp > now || timestamp + DAILY_INGEST_INTERVAL_MS <= now) return 0
  try {
    const absolute = isAbsolutePath(sourcePath) ? sourcePath : projectPath + "/" + sourcePath
    const content = await readFile(absolute)
    // Only reports with a recognized producer header are subject to the cooldown.
    if (normalizeSourceForHash(identity, content) !== normalizeContentForHash(content)) {
      return timestamp + DAILY_INGEST_INTERVAL_MS
    }
  } catch {
    // Let the normal ingest path handle read errors.
  }
  return 0
}

async function saveCache(projectPath: string, cache: CacheData): Promise<void> {
  try {
    await writeFile(cachePath(projectPath), JSON.stringify(cache, null, 2))
  } catch {
    // non-critical
  }
}

/**
 * Check if a source file has already been ingested with the same content.
 * Returns the list of previously written files if cached, or null if ingest
 * is needed.
 *
 * IMPORTANT: a cache hit is only returned if every previously-written file
 * still exists on disk. Otherwise we treat the cache as stale and fall
 * through to a full re-ingest. Historically we returned the cached list
 * blindly, which surfaced ghost entries in the activity panel — clicking
 * them gave the preview panel a missing file, and the auto-save path then
 * materialized a `[Binary file: ...]` stub at the now-empty location.
 */
export async function checkIngestCache(
  projectPath: string,
  sourceFileName: string,
  sourceContent: string,
): Promise<string[] | null> {
  const cache = await loadCache(projectPath)
  const { stableHash, allHashes } = await computeSourceHashes(sourceFileName, sourceContent)
  const matched = findCacheEntryMatch(cache.entries, sourceFileName, allHashes)
  if (!matched) return null
  const { key: matchedKey, entry } = matched

  const pp = normalizePath(projectPath)
  for (const filePath of entry.filesWritten) {
    const fullPath = isAbsolutePath(filePath)
      ? normalizePath(filePath)
      : `${pp}/${filePath}`
    try {
      if (!(await fileExists(fullPath))) {
        console.log(
          `[ingest-cache] cache miss for ${sourceFileName}: ${filePath} no longer on disk`,
        )
        return null
      }
    } catch {
      return null
    }
  }

  await upgradeMatchedEntryHash(pp, matchedKey, entry.hash, stableHash)
  return entry.filesWritten
}

/**
 * Save ingest result to cache after successful ingest.
 */
export async function saveIngestCache(
  projectPath: string,
  sourceFileName: string,
  sourceContent: string,
  filesWritten: string[],
): Promise<void> {
  const hash = await sha256(normalizeSourceForHash(sourceFileName, sourceContent))
  await withCacheLock(projectPath, async () => {
    const cache = await loadCache(projectPath)
    const newEntries = { ...cache.entries }
    newEntries[sourceFileName] = {
      hash,
      timestamp: Date.now(),
      filesWritten,
    }
    await saveCache(projectPath, { ...cache, entries: newEntries })
  })
}

/**
 * Remove a source file entry from cache (e.g., when source is deleted).
 */
export async function removeFromIngestCache(
  projectPath: string,
  sourceFileName: string,
): Promise<void> {
  await withCacheLock(projectPath, async () => {
    const cache = await loadCache(projectPath)
    const newEntries = { ...cache.entries }
    delete newEntries[sourceFileName]
    await saveCache(projectPath, { ...cache, entries: newEntries })
  })
}

/** Move a cache entry when an unchanged source is renamed inside raw/sources. */
export async function moveIngestCacheEntry(
  projectPath: string,
  oldSourceIdentity: string,
  newSourceIdentity: string,
  movedFiles: ReadonlyMap<string, string> = new Map(),
): Promise<void> {
  if (oldSourceIdentity === newSourceIdentity) return
  await withCacheLock(projectPath, async () => {
    const cache = await loadCache(projectPath)
    const entry = cache.entries[oldSourceIdentity]
    if (!entry) return
    const migratedEntry: CacheEntry = {
      ...entry,
      filesWritten: entry.filesWritten.map((path) => movedFiles.get(path) ?? path),
    }
    const newEntries = { ...cache.entries, [newSourceIdentity]: migratedEntry }
    delete newEntries[oldSourceIdentity]
    await saveCache(projectPath, { ...cache, entries: newEntries })
  })
}

/**
 * Fast pre-enqueue check for text/Markdown raw sources: returns true if the
 * file's normalized content is already recorded in ingest-cache and at least
 * one generated wiki page still exists on disk.
 */
export async function isTextSourceAlreadyIngested(
  projectPath: string,
  sourceIdentity: string,
  absOrRelSourcePath: string,
): Promise<boolean> {
  const lower = absOrRelSourcePath.toLowerCase()
  if (!/\.(md|mdx|txt|json|yaml|yml|csv|html|htm|xml|org)$/.test(lower)) {
    return false
  }
  try {
    const pp = normalizePath(projectPath)
    const fullPath = isAbsolutePath(absOrRelSourcePath)
      ? normalizePath(absOrRelSourcePath)
      : `${pp}/${normalizePath(absOrRelSourcePath).replace(/^\/+/, "")}`
    const content = await readFile(fullPath)
    if (!content) return false
    const cache = await loadCache(pp)
    const { stableHash, allHashes } = await computeSourceHashes(sourceIdentity, content)
    const matched = findCacheEntryMatch(cache.entries, sourceIdentity, allHashes)
    if (!matched) return false
    const { key: matchedKey, entry } = matched
    if (entry.filesWritten.length === 0) {
      await upgradeMatchedEntryHash(pp, matchedKey, entry.hash, stableHash)
      return true
    }
    for (const filePath of entry.filesWritten) {
      const outPath = isAbsolutePath(filePath) ? normalizePath(filePath) : `${pp}/${filePath}`
      try {
        if (await fileExists(outPath)) {
          await upgradeMatchedEntryHash(pp, matchedKey, entry.hash, stableHash)
          return true
        }
      } catch {
        // continue checking other written outputs
      }
    }
    return false
  } catch {
    return false
  }
}
