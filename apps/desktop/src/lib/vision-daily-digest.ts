import {
  createDirectory,
  fileExists,
  listDirectory,
  readFile,
  readFileAsBase64,
  writeFile,
} from "@/commands/fs"
import { hasUsableLlm } from "@/lib/has-usable-llm"
import { getLocalTodayDateStr, loadPersistedTodos } from "@/lib/kb-today-todos"
import { streamChat } from "@/lib/llm-client"
import { normalizePath } from "@/lib/path-utils"
import {
  isNearDuplicateTitle,
  loadProactiveSuggestions,
  normalizeComparableTitle,
  saveProactiveSuggestions,
  type ProactiveSuggestion,
} from "@/lib/proactive-brief"
import { refreshProjectFileTree } from "@/lib/project-file-tree-refresh"
import { captionImage } from "@/lib/vision-caption"
import { useWikiStore, type LlmConfig } from "@/stores/wiki-store"

export const VISION_DIGEST_UPDATED_EVENT = "arkmind:vision-digest-updated"

const STATE_REL_PATH = ".llm-wiki/vision-digest-state.json"
const MAX_NEW_CAPTIONS_PER_RUN = 40

export interface VisionPhotoEntry {
  filename: string
  absPath: string
  relPath: string
  timeLabel: string
}

export interface CachedVisionCaption {
  caption: string
  isJunk: boolean
  captionedAt: number
}

export interface VisionDigestState {
  captions: Record<string, CachedVisionCaption>
  lastDigestByDay: Record<
    string,
    {
      photoCount: number
      validCount: number
      updatedAt: number
      digestRelPath: string
    }
  >
}

export interface VisionSceneCluster {
  timeRange: string
  scene: string
  summary: string
  extractedText?: string[]
  photos: string[]
}

export interface VisionActionItem {
  title: string
  reason: string
  bucket?: "today" | "later"
}

export interface VisionDigestSynthesis {
  overview: string
  clusters: VisionSceneCluster[]
  highlights: string[]
  actionItems: VisionActionItem[]
}

export interface VisionDigestRunResult {
  day: string
  photoCount: number
  newlyCaptioned: number
  validCount: number
  junkCount: number
  digestRelPath: string | null
  suggestionsAdded: number
  usedFallbackSummary: boolean
  fromMobileDiary?: boolean
  message: string
}

export interface SyncedVisionDiaryEntry {
  day: string
  relPath: string
  absPath: string
}

const DEFAULT_STATE: VisionDigestState = {
  captions: {},
  lastDigestByDay: {},
}

const IMAGE_EXT_RE = /\.(jpe?g|png|webp)$/i

export function isVisionImageFilename(name: string): boolean {
  const base = (name || "").trim()
  if (!base || base.startsWith(".")) return false
  return IMAGE_EXT_RE.test(base)
}

export function parseVisionPhotoTimeLabel(filename: string): string {
  // Matches cam_20261216_143012_000042.jpg or 20261216_143012.jpg
  const m = filename.match(/(?:^|_)(\d{8})_(\d{2})(\d{2})(\d{2})(?:_|\.)/)
  if (m) {
    return `${m[2]}:${m[3]}`
  }
  const hm = filename.match(/(?:^|_)(\d{2})-(\d{2})(?:_|\.)/)
  if (hm) {
    return `${hm[1]}:${hm[2]}`
  }
  return "未校时"
}

export function extractVisionDayFromSubdir(subdir: string): string | null {
  const norm = (subdir || "").trim().replace(/\\/g, "/").replace(/^\/+|\/+$/g, "")
  const m = norm.match(/(?:^|\/)(?:vision|随身相机)\/(?:\d{4}-\d{2}\/)?(\d{4}-\d{2}-\d{2})$/)
  return m ? m[1] : null
}

export function classifyVisionCaption(rawCaption: string): {
  isJunk: boolean
  cleanCaption: string
} {
  const trimmed = (rawCaption || "").trim()
  if (!trimmed) {
    return { isJunk: true, cleanCaption: "" }
  }
  if (/^\[?\s*(?:JUNK|废片|无效画面)\s*\]?[:：]?/i.test(trimmed)) {
    const cleaned = trimmed.replace(/^\[?\s*(?:JUNK|废片|无效画面)\s*\]?[:：]?\s*/i, "").trim()
    return { isJunk: true, cleanCaption: cleaned || "模糊或无有效信息的废片" }
  }
  if (
    trimmed.length <= 28 &&
    /(纯黑|一片漆黑|全白|严重模糊|完全模糊|无法辨认|镜头被遮挡)/.test(trimmed)
  ) {
    return { isJunk: true, cleanCaption: trimmed }
  }
  return { isJunk: false, cleanCaption: trimmed }
}

async function findVisionDaySubdirs(
  projectPath: string,
  day: string,
  hintSubdir?: string,
): Promise<string[]> {
  const root = normalizePath(projectPath)
  const sourcesAbs = `${root}/raw/sources`
  const ym = day.slice(0, 7) // YYYY-MM
  const candidates = new Set<string>()

  const cleanHint = (hintSubdir || "").trim().replace(/\\/g, "/").replace(/^\/+|\/+$/g, "")
  if (cleanHint && extractVisionDayFromSubdir(cleanHint) === day) {
    candidates.add(cleanHint)
  }

  // Fast direct checks for unified root and legacy vision root
  candidates.add(`随身相机/${ym}/${day}`)
  candidates.add(`随身相机/${day}`)
  candidates.add(`vision/${day}`)

  // Discover `<anyRoot>/随身相机/YYYY-MM/YYYY-MM-DD` (e.g. `社交信息/随身相机/2026-12/2026-12-18`)
  try {
    if (await fileExists(sourcesAbs)) {
      const tree = await listDirectory(sourcesAbs, { includeHidden: false, maxDepth: 3 })
      const walk = (nodes: typeof tree, prefix: string) => {
        for (const node of nodes) {
          if (!node.is_dir) continue
          const rel = prefix ? `${prefix}/${node.name}` : node.name
          if (node.name === "随身相机" || node.name === "vision") {
            candidates.add(`${rel}/${ym}/${day}`)
            candidates.add(`${rel}/${day}`)
          } else if (node.children && node.children.length > 0) {
            walk(node.children, rel)
          }
        }
      }
      walk(tree, "")
    }
  } catch {
    // ignore and rely on direct candidates
  }

  const existing: string[] = []
  for (const sub of candidates) {
    if (await fileExists(`${sourcesAbs}/${sub}`)) {
      existing.push(sub)
    }
  }
  return existing
}

export async function listVisionPhotosForDay(
  projectPath: string,
  day: string,
  hintSubdir?: string,
): Promise<VisionPhotoEntry[]> {
  const root = normalizePath(projectPath)
  const subdirs = await findVisionDaySubdirs(root, day, hintSubdir)
  const photos: VisionPhotoEntry[] = []
  const seenRel = new Set<string>()

  for (const sub of subdirs) {
    const dirAbs = `${root}/raw/sources/${sub}`
    const nodes = await listDirectory(dirAbs, { includeHidden: false, maxDepth: 1 })
    for (const node of nodes) {
      if (node.is_dir) continue
      if (!isVisionImageFilename(node.name)) continue
      const relPath = `raw/sources/${sub}/${node.name}`
      if (seenRel.has(relPath)) continue
      seenRel.add(relPath)
      photos.push({
        filename: node.name,
        absPath: normalizePath(node.path),
        relPath,
        timeLabel: parseVisionPhotoTimeLabel(node.name),
      })
    }
  }
  photos.sort((a, b) => a.filename.localeCompare(b.filename))
  return photos
}

/**
 * Locate the daily Markdown vision diary distilled on Mobile and synced to Desktop
 * via LAN (`receive_lan_daily_markdown`) or WebDAV (`cloud_sync`).
 * Supports `随身相机/YYYY/MM月/YYYY-MM-DD.md`, `随身相机/YYYY-MM/YYYY-MM-DD.md`,
 * `随身相机/YYYY-MM-DD.md` (either directly under `raw/sources/` or under a unified root
 * such as `raw/sources/社交信息/随身相机/...`), as well as Desktop-generated `线下视觉摘要.md`.
 */
export async function findSyncedVisionDiaryMdForDay(
  projectPath: string,
  day: string,
): Promise<SyncedVisionDiaryEntry | null> {
  const root = normalizePath(projectPath)
  const sourcesAbs = `${root}/raw/sources`
  const year = day.slice(0, 4)
  const month = day.slice(5, 7)
  const ym = day.slice(0, 7)

  const relCandidates = new Set<string>([
    `随身相机/${year}/${month}月/${day}.md`,
    `随身相机/${ym}/${day}.md`,
    `随身相机/${day}.md`,
    `随身相机/${ym}/${day}/线下视觉摘要.md`,
    `随身相机/${day}/线下视觉摘要.md`,
    `vision/${day}/线下视觉摘要.md`,
  ])

  try {
    if (await fileExists(sourcesAbs)) {
      const tree = await listDirectory(sourcesAbs, { includeHidden: false, maxDepth: 3 })
      const walk = (nodes: typeof tree, prefix: string) => {
        for (const node of nodes) {
          if (!node.is_dir) continue
          const rel = prefix ? `${prefix}/${node.name}` : node.name
          if (node.name === "随身相机" || node.name === "vision") {
            relCandidates.add(`${rel}/${year}/${month}月/${day}.md`)
            relCandidates.add(`${rel}/${ym}/${day}.md`)
            relCandidates.add(`${rel}/${day}.md`)
            relCandidates.add(`${rel}/${ym}/${day}/线下视觉摘要.md`)
            relCandidates.add(`${rel}/${day}/线下视觉摘要.md`)
          } else if (node.children && node.children.length > 0) {
            walk(node.children, rel)
          }
        }
      }
      walk(tree, "")
    }
  } catch {
    // fall back to direct candidate paths
  }

  for (const sub of relCandidates) {
    const absPath = `${sourcesAbs}/${sub}`
    if (await fileExists(absPath)) {
      return {
        day,
        relPath: `raw/sources/${sub}`,
        absPath,
      }
    }
  }
  return null
}

/**
 * Parse action clues from Mobile's `VisionDiaryProcessor.renderDailyMarkdown()` section:
 * `## 今日待跟进线索` -> `- [ ] [14:20] 确认接口联调`
 */
export function extractActionItemsFromVisionDiaryMarkdown(markdown: string): VisionActionItem[] {
  const lines = (markdown || "").split(/\r?\n/)
  const out: VisionActionItem[] = []
  let inActionSection = false

  for (const rawLine of lines) {
    const trimmed = rawLine.trim()
    if (/^#{2,3}\s+/.test(trimmed)) {
      inActionSection = /^#{2,3}\s+(?:今日待跟进线索|待跟进线索|建议跟进事项)/.test(trimmed)
      continue
    }
    if (!inActionSection) continue

    const cb = trimmed.match(/^[-*+]\s+\[\s\]\s+(.+)$/)
    if (!cb) continue

    let rest = cb[1].trim()
    let timeTag = ""
    const tm = rest.match(/^\[(\d{1,2}:\d{2})\]\s*(.+)$/)
    if (tm) {
      timeTag = tm[1]
      rest = tm[2].trim()
    }
    // Strip optional bold + reason suffix from desktop format (`**title** — reason`)
    let reason = timeTag ? `来自手机端随身相机视觉日记（${timeTag}）` : "来自手机端随身相机视觉日记"
    const dashMatch = rest.match(/^\*\*(.+?)\*\*\s*[—-]\s*(.+)$/)
    if (dashMatch) {
      rest = dashMatch[1].trim()
      reason = dashMatch[2].trim() || reason
    } else {
      rest = rest.replace(/\*\*/g, "").trim()
    }

    if (rest.length >= 4 && rest.length <= 48) {
      out.push({
        title: rest,
        reason,
        bucket: "today",
      })
    }
  }
  return out
}

export async function syncMobileVisionDiarySuggestions(
  projectPath: string,
  day?: string,
): Promise<{ diary: SyncedVisionDiaryEntry | null; suggestionsAdded: number }> {
  const targetDay = day?.trim() || getLocalTodayDateStr()
  const diary = await findSyncedVisionDiaryMdForDay(projectPath, targetDay)
  if (!diary) {
    return { diary: null, suggestionsAdded: 0 }
  }
  try {
    const content = await readFile(diary.absPath)
    const items = extractActionItemsFromVisionDiaryMarkdown(content)
    const suggestionsAdded = await pushVisionActionsToSuggestionInbox(
      projectPath,
      targetDay,
      diary.relPath,
      items,
    )
    return { diary, suggestionsAdded }
  } catch {
    return { diary, suggestionsAdded: 0 }
  }
}

export async function loadVisionDigestState(projectPath: string): Promise<VisionDigestState> {
  const fullPath = `${normalizePath(projectPath)}/${STATE_REL_PATH}`
  try {
    if (!(await fileExists(fullPath))) {
      return { captions: {}, lastDigestByDay: {} }
    }
    const parsed = JSON.parse(await readFile(fullPath)) as Partial<VisionDigestState>
    return {
      captions: parsed.captions && typeof parsed.captions === "object" ? parsed.captions : {},
      lastDigestByDay:
        parsed.lastDigestByDay && typeof parsed.lastDigestByDay === "object"
          ? parsed.lastDigestByDay
          : {},
    }
  } catch {
    return { ...DEFAULT_STATE, captions: {}, lastDigestByDay: {} }
  }
}

export async function saveVisionDigestState(
  projectPath: string,
  state: VisionDigestState,
): Promise<void> {
  const root = normalizePath(projectPath)
  const metaDir = `${root}/.llm-wiki`
  if (!(await fileExists(metaDir))) {
    await createDirectory(metaDir)
  }
  // Cap caption cache to most recent 1500 photos so state stays compact
  const entries = Object.entries(state.captions)
  if (entries.length > 1500) {
    entries.sort((a, b) => (b[1]?.captionedAt ?? 0) - (a[1]?.captionedAt ?? 0))
    state = {
      ...state,
      captions: Object.fromEntries(entries.slice(0, 1500)),
    }
  }
  await writeFile(`${root}/${STATE_REL_PATH}`, JSON.stringify(state, null, 2))
}

function buildWearableCaptionContext(timeLabel: string, filename: string): string {
  return [
    `这是佩戴在胸前的随身视觉相机在 ${timeLabel} 自动抓拍的第一视角画面（文件：${filename}）。`,
    "如果画面严重模糊、纯黑/被衣物遮挡、完全过曝白屏、或仅仅是毫无信息量的地板/天花板/墙壁，请在最开头输出 [JUNK] 后简述原因。",
    "如果是有效画面，请如实提取：1) 所处场景或活动；2) 白板、PPT、书页、屏幕、单据或招牌上能看清的关键文字（原文保留）；3) 明显的人物交互、物品或饮食记录。2-4句纯文本中文，不要编造看不清的字。",
  ].join("\n")
}

function buildLocalFallbackSynthesis(
  validEntries: Array<{ photo: VisionPhotoEntry; caption: string }>,
): VisionDigestSynthesis {
  const clusters: VisionSceneCluster[] = validEntries.map(({ photo, caption }) => ({
    timeRange: photo.timeLabel,
    scene: `记录片段（${photo.timeLabel}）`,
    summary: caption,
    photos: [photo.filename],
  }))
  return {
    overview: `当日共识别到 ${validEntries.length} 张有效线下视觉记录，按时间顺序整理如下。`,
    clusters,
    highlights: [],
    actionItems: [],
  }
}

async function synthesizeDailyVisionDigest(
  day: string,
  validEntries: Array<{ photo: VisionPhotoEntry; caption: string }>,
  llmConfig: LlmConfig,
  signal?: AbortSignal,
): Promise<{ synthesis: VisionDigestSynthesis; usedFallback: boolean }> {
  if (validEntries.length === 0) {
    return {
      synthesis: {
        overview: "今日抓拍的画面均被判定为重复或模糊废片，暂无可归档的有效线下信息。",
        clusters: [],
        highlights: [],
        actionItems: [],
      },
      usedFallback: false,
    }
  }

  const timelineText = validEntries
    .map(
      ({ photo, caption }, idx) =>
        `${idx + 1}. [${photo.timeLabel}] (${photo.filename}) ${caption}`,
    )
    .join("\n")

  const prompt = [
    `以下是用户 ${day} 佩戴随身相机拍摄并经过初步识别的有效第一视角画面列表（按时间排序）：`,
    "",
    timelineText,
    "",
    "请将这些连续抓拍聚合成清晰、克制的《今日线下视觉摘要》，严格只输出合法 JSON（不要 Markdown 代码块）：",
    "{",
    '  "overview": "2-3句概括今天的主要线下行程、所见内容与重点",',
    '  "clusters": [',
    "    {",
    '      "timeRange": "如 09:30-10:15 或 14:20",',
    '      "scene": "简短场景标题（如 会议室白板讨论 / 咖啡馆阅读 / 午餐记录）",',
    '      "summary": "合并同一场景连续画面的关键信息，去除重复描述",',
    '      "extractedText": ["画面中拍到的重要文字、书名、白板要点（没有可留空数组）"],',
    '      "photos": ["对应代表性文件名"]',
    "    }",
    "  ],",
    '  "highlights": ["值得长期记住的 1-5 条事实/灵感/书目/饮食记录"],',
    '  "actionItems": [',
    "    {",
    '      "title": "仅在画面中明确出现待办/白板任务/需跟进事项时提取（6-36字，没有就返回空数组）",',
    '      "reason": "来自哪张画面/白板的简要依据",',
    '      "bucket": "today 或 later"',
    "    }",
    "  ]",
    "}",
  ].join("\n")

  try {
    const raw = await new Promise<string>((resolve, reject) => {
      let acc = ""
      streamChat(
        llmConfig,
        [
          {
            role: "system",
            content:
              "你是严谨的个人视觉记忆整理助手。你只输出合法 JSON，不编造画面中不存在的信息，也不强行凑待办事项。",
          },
          { role: "user", content: prompt },
        ],
        {
          onToken: (tok) => {
            acc += tok
          },
          onDone: () => resolve(acc),
          onError: (err) => reject(err),
        },
        signal,
      ).catch(reject)
    })

    const cleaned = raw.replace(/```(?:json)?/gi, "").replace(/```/g, "").trim()
    const start = cleaned.indexOf("{")
    const end = cleaned.lastIndexOf("}")
    if (start < 0 || end <= start) {
      throw new Error("未返回有效 JSON")
    }
    const parsed = JSON.parse(cleaned.slice(start, end + 1)) as Partial<VisionDigestSynthesis>
    const clusters: VisionSceneCluster[] = Array.isArray(parsed.clusters)
      ? parsed.clusters
          .filter((c) => c && typeof c.summary === "string" && c.summary.trim().length > 0)
          .map((c) => ({
            timeRange: String(c.timeRange ?? "").trim() || "全天",
            scene: String(c.scene ?? "").trim() || "线下场景",
            summary: String(c.summary ?? "").trim(),
            extractedText: Array.isArray(c.extractedText)
              ? c.extractedText.map((s) => String(s).trim()).filter(Boolean)
              : [],
            photos: Array.isArray(c.photos)
              ? c.photos.map((s) => String(s).trim()).filter(Boolean)
              : [],
          }))
      : []

    const highlights = Array.isArray(parsed.highlights)
      ? parsed.highlights.map((s) => String(s).trim()).filter(Boolean)
      : []
    const actionItems: VisionActionItem[] = Array.isArray(parsed.actionItems)
      ? parsed.actionItems
          .filter((a) => a && typeof a.title === "string" && a.title.trim().length >= 4)
          .slice(0, 3)
          .map((a) => ({
            title: String(a.title).trim().slice(0, 48),
            reason: String(a.reason ?? "").trim() || "来自随身相机线下视觉记录",
            bucket: a.bucket === "later" ? "later" : "today",
          }))
      : []

    return {
      synthesis: {
        overview:
          typeof parsed.overview === "string" && parsed.overview.trim()
            ? parsed.overview.trim()
            : `当日共整理 ${validEntries.length} 张有效线下视觉记录。`,
        clusters: clusters.length > 0 ? clusters : buildLocalFallbackSynthesis(validEntries).clusters,
        highlights,
        actionItems,
      },
      usedFallback: false,
    }
  } catch {
    return {
      synthesis: buildLocalFallbackSynthesis(validEntries),
      usedFallback: true,
    }
  }
}

export function buildVisionDailyMarkdown(params: {
  day: string
  photoCount: number
  validCount: number
  junkCount: number
  synthesis: VisionDigestSynthesis
  validEntries: Array<{ photo: VisionPhotoEntry; caption: string }>
}): string {
  const { day, photoCount, validCount, junkCount, synthesis, validEntries } = params
  const nowIso = new Date().toISOString()
  const lines: string[] = [
    "---",
    `arkmind_id: "vision-daily-${day}"`,
    'type: "vision-daily"',
    `date: "${day}"`,
    'source: "arkmind-vision-camera"',
    `photo_count: ${photoCount}`,
    `valid_count: ${validCount}`,
    `junk_filtered: ${junkCount}`,
    `updated_at: "${nowIso}"`,
    "---",
    "",
    `# ${day} 线下视觉摘要`,
    "",
    `> 当日共接收 **${photoCount}** 张随身相机照片，过滤废片 ${junkCount} 张，有效记录 **${validCount}** 张。`,
    "",
    "## 今日概览",
    "",
    synthesis.overview,
    "",
  ]

  if (synthesis.highlights.length > 0) {
    lines.push("## 关键信息与亮点", "")
    for (const h of synthesis.highlights) {
      lines.push(`- ${h}`)
    }
    lines.push("")
  }

  if (synthesis.clusters.length > 0) {
    lines.push("## 场景时间轴", "")
    for (const c of synthesis.clusters) {
      lines.push(`### ${c.timeRange} · ${c.scene}`, "")
      lines.push(c.summary, "")
      if (c.extractedText && c.extractedText.length > 0) {
        lines.push("**提取文字 / 要点：**")
        for (const t of c.extractedText) {
          lines.push(`- ${t}`)
        }
        lines.push("")
      }
      if (c.photos.length > 0) {
        lines.push(`*关联画面：${c.photos.map((p) => `\`${p}\``).join("、")}*`, "")
      }
    }
  }

  if (synthesis.actionItems.length > 0) {
    lines.push("## 建议跟进事项（已推送至 AI 建议箱）", "")
    for (const a of synthesis.actionItems) {
      lines.push(`- [ ] **${a.title}** — ${a.reason}`)
    }
    lines.push("")
  }

  if (validEntries.length > 0) {
    lines.push("## 有效画面明细", "")
    for (const { photo, caption } of validEntries) {
      lines.push(`- **${photo.timeLabel}** [\`${photo.filename}\`](./${photo.filename})：${caption}`)
    }
    lines.push("")
  }

  return lines.join("\n")
}

async function pushVisionActionsToSuggestionInbox(
  projectPath: string,
  day: string,
  digestRelPath: string,
  actionItems: VisionActionItem[],
): Promise<number> {
  if (actionItems.length === 0) return 0
  const [existingSuggestions, existingTodos] = await Promise.all([
    loadProactiveSuggestions(projectPath),
    loadPersistedTodos(projectPath),
  ])

  const blockedTitles = [
    ...existingTodos.map((t) => t.title),
    ...existingSuggestions.map((s) => s.title),
  ]

  const next: ProactiveSuggestion[] = [...existingSuggestions]
  const now = Date.now()
  let added = 0

  for (const item of actionItems.slice(0, 3)) {
    const title = item.title.trim()
    if (title.length < 4 || title.length > 48) continue
    if (blockedTitles.some((bt) => isNearDuplicateTitle(title, bt))) continue
    blockedTitles.push(title)
    next.unshift({
      id: `sugg-vision-${day}-${normalizeComparableTitle(title)}-${now}`,
      kind: "new_todo",
      title,
      reason: item.reason || `来自 ${day} 随身相机线下视觉记录`,
      suggestedBucket: item.bucket === "later" ? "later" : "today",
      sourcePath: digestRelPath,
      sourceLabel: `随身相机 ${day}`,
      createdAt: now,
      status: "pending",
    })
    added += 1
  }

  if (added > 0) {
    await saveProactiveSuggestions(projectPath, next)
  }
  return added
}

const inFlightByKey = new Map<string, Promise<VisionDigestRunResult>>()

export async function runVisionDailyDigest(
  projectPath: string,
  options?: {
    day?: string
    subdir?: string
    llmConfig?: LlmConfig
    onProgress?: (step: string) => void
    signal?: AbortSignal
  },
): Promise<VisionDigestRunResult> {
  const day = options?.day?.trim() || getLocalTodayDateStr()
  const key = `${normalizePath(projectPath)}::${day}`
  const existing = inFlightByKey.get(key)
  if (existing) return existing

  const task = (async (): Promise<VisionDigestRunResult> => {
    const llmConfig = options?.llmConfig ?? useWikiStore.getState().llmConfig
    const photos = await listVisionPhotosForDay(projectPath, day, options?.subdir)
    if (photos.length === 0) {
      const { diary, suggestionsAdded } = await syncMobileVisionDiarySuggestions(projectPath, day)
      if (diary) {
        try {
          await refreshProjectFileTree(projectPath)
        } catch {
          // ignore in non-UI/test environments
        }
        if (typeof window !== "undefined" && suggestionsAdded > 0) {
          window.dispatchEvent(
            new CustomEvent(VISION_DIGEST_UPDATED_EVENT, {
              detail: {
                day,
                digestRelPath: diary.relPath,
                photoCount: 0,
                validCount: 0,
                suggestionsAdded,
              },
            }),
          )
        }
        return {
          day,
          photoCount: 0,
          newlyCaptioned: 0,
          validCount: 0,
          junkCount: 0,
          digestRelPath: diary.relPath,
          suggestionsAdded,
          usedFallbackSummary: false,
          fromMobileDiary: true,
          message: `已打开手机端同步的 ${day} 随身相机视觉日记${
            suggestionsAdded > 0 ? `（新增 ${suggestionsAdded} 条待跟进建议）` : ""
          }`,
        }
      }
      return {
        day,
        photoCount: 0,
        newlyCaptioned: 0,
        validCount: 0,
        junkCount: 0,
        digestRelPath: null,
        suggestionsAdded: 0,
        usedFallbackSummary: false,
        message: `${day} 暂无随身相机视觉日记（手机端同步后位于 raw/sources/…/随身相机/）`,
      }
    }

    if (!hasUsableLlm(llmConfig)) {
      throw new Error("未配置可用的多模态/大模型 API，请先在设置中配置模型。")
    }

    const state = await loadVisionDigestState(projectPath)
    let newlyCaptioned = 0

    for (let i = 0; i < photos.length; i++) {
      const photo = photos[i]
      if (state.captions[photo.relPath]) continue
      if (newlyCaptioned >= MAX_NEW_CAPTIONS_PER_RUN) break

      options?.onProgress?.(`正在识别画面 (${i + 1}/${photos.length})：${photo.filename}`)
      try {
        const { base64, mimeType } = await readFileAsBase64(photo.absPath)
        const rawCaption = await captionImage(base64, mimeType || "image/jpeg", llmConfig, options?.signal, {
          contextBefore: buildWearableCaptionContext(photo.timeLabel, photo.filename),
          outputLanguage: "Chinese",
          temperature: 0,
        })
        const { isJunk, cleanCaption } = classifyVisionCaption(rawCaption)
        state.captions[photo.relPath] = {
          caption: cleanCaption,
          isJunk,
          captionedAt: Date.now(),
        }
        newlyCaptioned += 1
        await saveVisionDigestState(projectPath, state)
      } catch (err) {
        // Keep fault-tolerant: record failure silently and continue with remaining frames
        if (options?.signal?.aborted) throw err
      }
    }

    const validEntries: Array<{ photo: VisionPhotoEntry; caption: string }> = []
    let junkCount = 0
    for (const photo of photos) {
      const cached = state.captions[photo.relPath]
      if (!cached) continue
      if (cached.isJunk) {
        junkCount += 1
      } else if (cached.caption.trim()) {
        validEntries.push({ photo, caption: cached.caption.trim() })
      }
    }

    options?.onProgress?.(`正在按场景聚类生成 ${day} 线下视觉摘要...`)
    const { synthesis, usedFallback } = await synthesizeDailyVisionDigest(
      day,
      validEntries,
      llmConfig,
      options?.signal,
    )

    const firstDirRel = photos[0].relPath.slice(0, photos[0].relPath.lastIndexOf("/"))
    const digestRelPath = `${firstDirRel}/线下视觉摘要.md`
    const digestAbsPath = `${normalizePath(projectPath)}/${digestRelPath}`
    const markdown = buildVisionDailyMarkdown({
      day,
      photoCount: photos.length,
      validCount: validEntries.length,
      junkCount,
      synthesis,
      validEntries,
    })
    await writeFile(digestAbsPath, markdown)

    const suggestionsAdded = await pushVisionActionsToSuggestionInbox(
      projectPath,
      day,
      digestRelPath,
      synthesis.actionItems,
    )

    state.lastDigestByDay[day] = {
      photoCount: photos.length,
      validCount: validEntries.length,
      updatedAt: Date.now(),
      digestRelPath,
    }
    await saveVisionDigestState(projectPath, state)

    try {
      await refreshProjectFileTree(projectPath)
    } catch {
      // ignore in non-UI/test environments
    }

    if (typeof window !== "undefined") {
      window.dispatchEvent(
        new CustomEvent(VISION_DIGEST_UPDATED_EVENT, {
          detail: { day, digestRelPath, photoCount: photos.length, validCount: validEntries.length, suggestionsAdded },
        }),
      )
    }

    return {
      day,
      photoCount: photos.length,
      newlyCaptioned,
      validCount: validEntries.length,
      junkCount,
      digestRelPath,
      suggestionsAdded,
      usedFallbackSummary: usedFallback,
      message: `已生成 ${day} 线下视觉摘要（有效 ${validEntries.length}/${photos.length} 张${
        suggestionsAdded > 0 ? `，新增 ${suggestionsAdded} 条 AI 建议` : ""
      }）`,
    }
  })()

  inFlightByKey.set(key, task)
  try {
    return await task
  } finally {
    if (inFlightByKey.get(key) === task) {
      inFlightByKey.delete(key)
    }
  }
}

const autoDigestTimers = new Map<string, ReturnType<typeof setTimeout>>()

/**
 * Debounced auto-trigger invoked when `arkmind:source-uploaded` reports a new file under
 * `vision/YYYY-MM-DD`. Waits 20 seconds after the last photo in a batch arrives before
 * running one clean daily vision digest pass.
 */
export function scheduleAutoVisionDigestForUpload(
  projectPath: string,
  subdir: string,
  debounceMs = 20_000,
): boolean {
  const day = extractVisionDayFromSubdir(subdir)
  if (!day || !projectPath) return false
  const key = `${normalizePath(projectPath)}::${day}`
  const prev = autoDigestTimers.get(key)
  if (prev) clearTimeout(prev)

  const timer = setTimeout(() => {
    autoDigestTimers.delete(key)
    void runVisionDailyDigest(projectPath, { day, subdir }).catch(() => {
      // silent background failure; user can still trigger manually from Workbench
    })
  }, debounceMs)
  autoDigestTimers.set(key, timer)
  return true
}
