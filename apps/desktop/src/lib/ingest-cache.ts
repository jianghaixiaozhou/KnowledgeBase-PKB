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
}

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
  let volatileField: RegExp
  if (/^type:[ \t]*["']?mobile-daily["']?[ \t]*$/m.test(frontmatter)) {
    volatileField = /^updated_at:[ \t]*["']?\d{4}-\d{2}-\d{2}T[^\n]+$/u
  } else if (/(?:^|\/)Resound-Memory\//i.test(normalizePath(sourceIdentity))) {
    volatileField = /^更新:[ \t]*["']?\d{4}-\d{2}-\d{2}[ T][^\n]+$/u
  } else {
    return normalized
  }

  const stableFrontmatter = frontmatter.split("\n").filter((line) => !volatileField.test(line))
  return ["---", ...stableFrontmatter, normalized.slice(end + 1)].join("\n")
}

async function sourceHashes(sourceIdentity: string, content: string): Promise<string[]> {
  return Promise.all(
    [...new Set([
      normalizeSourceForHash(sourceIdentity, content),
      normalizeContentForHash(content),
      content,
    ])].map(sha256),
  )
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

function findCacheEntry(
  entries: Record<string, CacheEntry>,
  sourceIdentity: string,
  hashes: readonly string[],
): CacheEntry | undefined {
  const direct = entries[sourceIdentity]
  if (direct && hashes.includes(direct.hash)) return direct
  const targetLower = normalizePath(sourceIdentity).toLowerCase()
  const targetBase = targetLower.split("/").pop() ?? targetLower
  let baseMatch: CacheEntry | undefined
  for (const [k, v] of Object.entries(entries)) {
    if (!hashes.includes(v.hash)) continue
    const kLower = normalizePath(k).toLowerCase()
    if (kLower === targetLower) return v
    const kBase = kLower.split("/").pop() ?? kLower
    if (kBase === targetBase && !baseMatch) {
      baseMatch = v
    }
  }
  return baseMatch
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
  const hashes = await sourceHashes(sourceFileName, sourceContent)
  const entry = findCacheEntry(cache.entries, sourceFileName, hashes)
  if (!entry) return null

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
    await saveCache(projectPath, { entries: newEntries })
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
    await saveCache(projectPath, { entries: newEntries })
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
    await saveCache(projectPath, { entries: newEntries })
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
    const hashes = await sourceHashes(sourceIdentity, content)
    const entry = findCacheEntry(cache.entries, sourceIdentity, hashes)
    if (!entry) return false
    if (entry.filesWritten.length === 0) return true
    for (const filePath of entry.filesWritten) {
      const outPath = isAbsolutePath(filePath) ? normalizePath(filePath) : `${pp}/${filePath}`
      try {
        if (await fileExists(outPath)) return true
      } catch {
        // continue checking other written outputs
      }
    }
    return false
  } catch {
    return false
  }
}
