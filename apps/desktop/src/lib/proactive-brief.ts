import { createDirectory, fileExists, readFile, writeFile } from "@/commands/fs"
import { streamChat } from "@/lib/llm-client"
import {
  appendFeedbackRule,
  loadFeedbackRules,
  loadProjectOntology,
} from "@/lib/ontology"
import {
  areTodoTitlesDuplicate,
  getLocalTodayDateStr,
  isAllowedPersonalSourcePath,
  isAllowedRecentWikiContextPath,
  isTerminalTodoStatus,
  isTitleSuppressed,
  loadTodoSuppressions,
  recordTodoSuppressions,
  type SmartTodoItem,
  type TodoStatus,
} from "@/lib/kb-today-todos"
import { normalizePath } from "@/lib/path-utils"
import type { LlmConfig } from "@/stores/wiki-store"
import type { FileNode } from "@/types/wiki"

export type SimpleTodoBucket = "today" | "later" | "done"
export type DisturbMode = "quiet" | "daily_brief" | "active"

export interface RelatedDocHint {
  path: string
  title: string
}

export interface ProactiveSuggestion {
  id: string
  kind: "new_todo" | "complete_existing" | "topic_digest" | "forecast"
  title: string
  reason: string
  suggestedBucket?: "today" | "later"
  targetTodoId?: string
  sourcePath?: string
  sourceLabel?: string
  /** Dynamic future-event prediction metadata (when kind === "forecast") */
  timeWindow?: string
  confidence?: "high" | "medium"
  signalTag?: string
  suggestedAction?: string
  createdAt: number
  status: "pending" | "accepted" | "deferred" | "rejected"
}

export interface ProactiveBriefPrefs {
  disturbMode: DisturbMode
  dailyBriefHour: number
  lastBriefDate?: string
  lastBriefAt?: number
}

const SUGGESTIONS_REL_PATH = ".llm-wiki/todo-suggestions.json"
const PREFS_REL_PATH = ".llm-wiki/proactive-prefs.json"

const DEFAULT_PREFS: ProactiveBriefPrefs = {
  disturbMode: "daily_brief",
  dailyBriefHour: 9,
}

export function toSimpleBucket(status: TodoStatus | string): SimpleTodoBucket {
  if (status === "completed" || status === "closed_unnecessary") return "done"
  if (status === "not_started" || status === "pending_confirm") return "later"
  // in_progress, delayed, incomplete -> Today focus
  return "today"
}

export function bucketToWireStatus(bucket: SimpleTodoBucket): TodoStatus {
  if (bucket === "done") return "completed"
  if (bucket === "later") return "not_started"
  return "in_progress"
}

export function normalizeComparableTitle(raw: string): string {
  return (raw || "")
    .toLowerCase()
    .replace(/[\s\-_.,，。！？!?:：;；()（）[\]【】"'`]/g, "")
    .slice(0, 48)
}

const CORE_VERB_RE =
  /回归验证|定位并验证|修复并验证|排查并修复|排查并验证|验证并修复|确认并修复|核实并修复|跟进并确认|排查|定位|修复|验证|回归|闭环|确认|核实|跟进|处理|推进|完成|检查|解决|优化|完善|整理|补充|更新|测试|复查|复盘|任务|事项|待办|计划|工作/g

export function isNearDuplicateTitle(a: string, b: string): boolean {
  if (areTodoTitlesDuplicate(a, b)) return true
  const na = normalizeComparableTitle(a)
  const nb = normalizeComparableTitle(b)
  if (!na || !nb) return false
  if (na === nb) return true
  if (Math.min(na.length, nb.length) >= 5 && (na.includes(nb) || nb.includes(na))) {
    return true
  }
  const ca = na.replace(CORE_VERB_RE, "")
  const cb = nb.replace(CORE_VERB_RE, "")
  if (ca.length >= 4 && cb.length >= 4) {
    if (ca === cb) return true
    if (Math.min(ca.length, cb.length) >= 5 && (ca.includes(cb) || cb.includes(ca))) {
      return true
    }
  }
  return false
}

export async function loadProactivePrefs(projectPath: string): Promise<ProactiveBriefPrefs> {
  const fullPath = `${normalizePath(projectPath)}/${PREFS_REL_PATH}`
  try {
    if (!(await fileExists(fullPath))) return { ...DEFAULT_PREFS }
    const parsed = JSON.parse(await readFile(fullPath)) as Partial<ProactiveBriefPrefs>
    return {
      ...DEFAULT_PREFS,
      ...parsed,
    }
  } catch {
    return { ...DEFAULT_PREFS }
  }
}

export async function saveProactivePrefs(
  projectPath: string,
  prefs: ProactiveBriefPrefs,
): Promise<void> {
  const fullPath = `${normalizePath(projectPath)}/${PREFS_REL_PATH}`
  await writeFile(fullPath, JSON.stringify(prefs, null, 2))
}

export async function loadProactiveSuggestions(
  projectPath: string,
): Promise<ProactiveSuggestion[]> {
  const fullPath = `${normalizePath(projectPath)}/${SUGGESTIONS_REL_PATH}`
  try {
    if (!(await fileExists(fullPath))) return []
    const parsed = JSON.parse(await readFile(fullPath))
    if (!Array.isArray(parsed)) return []
    return parsed.filter(
      (x): x is ProactiveSuggestion =>
        Boolean(x && typeof x.id === "string" && typeof x.title === "string"),
    )
  } catch {
    return []
  }
}

export async function saveProactiveSuggestions(
  projectPath: string,
  items: ProactiveSuggestion[],
): Promise<void> {
  const fullPath = `${normalizePath(projectPath)}/${SUGGESTIONS_REL_PATH}`
  const cutoff = Date.now() - 90 * 86_400_000
  const trimmed = items
    .filter((it) => it.status === "pending" || it.createdAt >= cutoff)
    .slice(0, 200)
  await writeFile(fullPath, JSON.stringify(trimmed, null, 2))
  const handledSuppressions: Array<{ title: string; reason: "rejected_suggestion" | "ignored" }> = []
  for (const it of items) {
    if (it.status === "pending") continue
    const reason = it.status === "rejected" ? "rejected_suggestion" : "ignored"
    if (it.title.trim().length >= 2) {
      handledSuppressions.push({ title: it.title.trim(), reason })
    }
    if (it.suggestedAction && it.suggestedAction.trim().length >= 2) {
      handledSuppressions.push({ title: it.suggestedAction.trim(), reason })
    }
  }
  if (handledSuppressions.length > 0) {
    await recordTodoSuppressions(projectPath, handledSuppressions)
  }
}

export function getPendingSuggestions(items: ProactiveSuggestion[]): ProactiveSuggestion[] {
  const pending = items.filter((it) => it.status === "pending")
  const forecasts = pending.filter((it) => it.kind === "forecast").slice(0, 4)
  const others = pending.filter((it) => it.kind !== "forecast").slice(0, 4)
  return [...forecasts, ...others]
}

export function partitionPendingSuggestions(items: ProactiveSuggestion[]): {
  forecasts: ProactiveSuggestion[]
  todoSuggestions: ProactiveSuggestion[]
} {
  const pending = items.filter((it) => it.status === "pending")
  return {
    forecasts: pending.filter((it) => it.kind === "forecast").slice(0, 4),
    todoSuggestions: pending.filter((it) => it.kind !== "forecast").slice(0, 4),
  }
}

/**
 * Instant zero-token Context Pre-fetch: find up to 2 relevant wiki/source docs
 * for a given todo title so the user can jump straight into context.
 */
export function prefetchRelatedDocsForTodo(
  todo: SmartTodoItem,
  fileTree: FileNode[],
  projectPath: string,
): RelatedDocHint[] {
  const normRoot = normalizePath(projectPath).replace(/\/$/, "")
  const rawTitle = (todo.title || "").trim()
  if (rawTitle.length < 2) return []

  const core = normalizeComparableTitle(rawTitle).replace(CORE_VERB_RE, "")
  const tokens = new Set<string>()
  for (const m of rawTitle.toLowerCase().matchAll(/[a-z0-9]{2,}|[\u4e00-\u9fff]{2,}/g)) {
    const t = m[0]
    tokens.add(t)
    if (/^[\u4e00-\u9fff]{4,}$/.test(t)) {
      for (let i = 0; i < t.length - 1; i += 1) {
        tokens.add(t.slice(i, i + 2))
      }
    }
  }
  if (core.length >= 2) tokens.add(core)

  const candidates: Array<{ path: string; title: string; score: number }> = []
  const walk = (nodes: FileNode[]) => {
    for (const node of nodes) {
      if (node.is_dir && node.children) {
        walk(node.children)
      } else if (!node.is_dir && node.name.endsWith(".md")) {
        const norm = normalizePath(node.path)
        const rel = norm.startsWith(`${normRoot}/`) ? norm.slice(normRoot.length + 1) : node.name
        if (
          rel.includes(".llm-wiki/") ||
          node.name === "log.md" ||
          node.name === "index.md" ||
          node.name === "attention-digest.md"
        ) {
          continue
        }
        const cleanName = node.name.replace(/\.md$/i, "")
        const lowerRel = rel.toLowerCase()
        let score = 0
        if (todo.sourcePath && normalizePath(todo.sourcePath) === norm) {
          score += 12
        }
        for (const tok of tokens) {
          if (cleanName.toLowerCase().includes(tok)) score += tok.length >= 3 ? 6 : 3
          else if (lowerRel.includes(tok)) score += 2
        }
        if (score >= 4) {
          candidates.push({ path: node.path, title: cleanName, score })
        }
      }
    }
  }
  walk(fileTree)

  return candidates
    .sort((a, b) => b.score - a.score)
    .slice(0, 2)
    .map(({ path, title }) => ({ path, title }))
}

export interface UniversalCaptureResult {
  kind: "todo" | "note"
  bucket?: SimpleTodoBucket
  todoItem?: SmartTodoItem
  notePath?: string
  summary: string
}

const PURE_NOTE_PREFIX_RE = /^(?:记一下|随手记|笔记|想法|灵感|复盘|记录|note|memo)[:：\s]+/i
const LATER_TIME_HINT_RE = /(?:明天|后天|下周|下个月|周[一二三四五六日天]|以后|稍后|待定|有空|等.*回复|等待)/i

/**
 * Unified one-line capture: accepts natural language and routes cleanly to either
 * a confirmed Today/Later todo or today's personal note without forcing manual categorization.
 */
export async function classifyAndCaptureInput(params: {
  projectPath: string
  rawText: string
  mode: "auto" | "todo" | "note"
  defaultBucket?: SimpleTodoBucket
}): Promise<UniversalCaptureResult> {
  const { projectPath, rawText, mode, defaultBucket = "today" } = params
  const text = rawText.trim()
  const todayStr = getLocalTodayDateStr()
  const now = Date.now()

  const shouldSaveAsNote =
    mode === "note" ||
    (mode === "auto" && (PURE_NOTE_PREFIX_RE.test(text) || text.length > 72))

  if (shouldSaveAsNote) {
    const cleanNote = text.replace(PURE_NOTE_PREFIX_RE, "").trim() || text
    const dir = `${normalizePath(projectPath)}/raw/sources`
    const notePath = `${dir}/${todayStr}.md`
    try {
      await createDirectory(dir)
    } catch {
      // ignore if exists
    }
    const hh = String(new Date(now).getHours()).padStart(2, "0")
    const mm = String(new Date(now).getMinutes()).padStart(2, "0")
    const entry = `- ${hh}:${mm} ${cleanNote}\n`
    if (await fileExists(notePath)) {
      const prev = await readFile(notePath)
      await writeFile(notePath, `${prev.trimEnd()}\n${entry}`)
    } else {
      await writeFile(notePath, `# ${todayStr} 个人记录\n\n${entry}`)
    }
    return {
      kind: "note",
      notePath,
      summary: `已记入今日记录（${todayStr}.md）`,
    }
  }

  const bucket: SimpleTodoBucket =
    defaultBucket === "done"
      ? "today"
      : LATER_TIME_HINT_RE.test(text) && !text.includes("今天")
        ? "later"
        : defaultBucket

  const todoItem: SmartTodoItem = {
    id: `manual-${now}`,
    title: text,
    status: bucketToWireStatus(bucket),
    evidence: bucket === "later" ? "稍后/等待处理 · 双端同步" : "今日聚焦 · 双端同步",
    recordDate: todayStr,
    origin: "manual",
    updatedAt: now,
  }
  return {
    kind: "todo",
    bucket,
    todoItem,
    summary: bucket === "later" ? "已加入「以后 / 等待」并同步" : "已加入「今天做」并同步",
  }
}

export async function rejectProactiveSuggestion(
  projectPath: string,
  suggestions: ProactiveSuggestion[],
  suggestionId: string,
): Promise<ProactiveSuggestion[]> {
  const target = suggestions.find((s) => s.id === suggestionId)
  const next = suggestions.map((s) =>
    s.id === suggestionId ? { ...s, status: "rejected" as const } : s,
  )
  await saveProactiveSuggestions(projectPath, next)
  if (target) {
    const toSuppress: Array<{ title: string; reason: "rejected_suggestion" }> = []
    if (target.title.trim().length >= 2) {
      toSuppress.push({ title: target.title.trim(), reason: "rejected_suggestion" })
    }
    if (target.suggestedAction && target.suggestedAction.trim().length >= 2) {
      toSuppress.push({ title: target.suggestedAction.trim(), reason: "rejected_suggestion" })
    }
    if (toSuppress.length > 0) {
      await recordTodoSuppressions(projectPath, toSuppress)
    }
  }
  if (target && target.title.trim().length >= 3) {
    try {
      const prefix =
        target.kind === "forecast"
          ? `用户认为此类趋势预判不准或不关心，降低该方向权重${target.signalTag ? `（${target.signalTag}）` : ""}`
          : "用户明确不需要此类主动建议，请勿再推荐"
      await appendFeedbackRule(projectPath, `${prefix}: ${target.title.trim()}`)
    } catch {
      // non-fatal
    }
  }
  return next
}

export async function recordAcceptedForecastFeedback(
  projectPath: string,
  sugg: ProactiveSuggestion,
): Promise<void> {
  if (sugg.kind !== "forecast" || sugg.title.trim().length < 3) return
  try {
    const tagPart = sugg.signalTag ? `（${sugg.signalTag}）` : ""
    await appendFeedbackRule(
      projectPath,
      `用户认可此类未来事件预判并转为待办，后续可继续重点研判此类信号${tagPart}: ${sugg.title.trim()}`,
    )
  } catch {
    // non-fatal
  }
}

function collectRecentFiles(
  nodes: FileNode[],
  projectPath: string,
  predicate: (rel: string) => boolean,
  maxCount: number,
): Array<{ path: string; relPath: string; name: string }> {
  const normRoot = normalizePath(projectPath).replace(/\/$/, "")
  const out: Array<{ path: string; relPath: string; name: string }> = []
  const walk = (list: FileNode[]) => {
    for (const node of list) {
      if (node.is_dir && node.children) {
        walk(node.children)
      } else if (!node.is_dir && node.name.endsWith(".md")) {
        const norm = normalizePath(node.path)
        const rel = norm.startsWith(`${normRoot}/`) ? norm.slice(normRoot.length + 1) : node.name
        if (predicate(rel)) {
          out.push({ path: node.path, relPath: rel, name: node.name })
        }
      }
    }
  }
  walk(nodes)
  return out
    .sort((a, b) => b.name.localeCompare(a.name, "zh-CN"))
    .slice(0, maxCount)
}

export interface ProactiveBriefRunOutput {
  suggestions: ProactiveSuggestion[]
  updatedTodos: SmartTodoItem[]
  progressUpdatedCount: number
  newSuggestionsCount: number
  completionSuggestionsCount: number
  forecastsCount: number
}

/**
 * Single-Brain Diff-only Proactive Intelligence engine:
 * - NEVER injects unconfirmed AI todos into the user's official list.
 * - Updates progress notes in-place on existing todos.
 * - Produces at most 3 high-confidence candidates into `.llm-wiki/todo-suggestions.json`.
 */
export async function generateProactiveBrief(params: {
  projectPath: string
  fileTree: FileNode[]
  llmConfig: LlmConfig
  existingTodos: SmartTodoItem[]
  existingSuggestions: ProactiveSuggestion[]
}): Promise<ProactiveBriefRunOutput> {
  const { projectPath, fileTree, llmConfig, existingTodos, existingSuggestions } = params
  const todayStr = getLocalTodayDateStr()
  const now = Date.now()

  const personalFiles = collectRecentFiles(
    fileTree,
    projectPath,
    (rel) => isAllowedPersonalSourcePath(rel),
    12,
  )
  const wikiFiles = collectRecentFiles(
    fileTree,
    projectPath,
    (rel) => isAllowedRecentWikiContextPath(rel),
    8,
  )

  const readBlocks = async (
    files: Array<{ path: string; relPath: string; name: string }>,
    maxChars: number,
  ) => {
    const settled = await Promise.allSettled(
      files.map(async (f) => {
        const content = await readFile(f.path)
        return `### ${f.relPath}\n${content.slice(0, maxChars)}`
      }),
    )
    return settled
      .filter((r): r is PromiseFulfilledResult<string> => r.status === "fulfilled")
      .map((r) => r.value)
      .join("\n\n")
  }

  const [personalContext, wikiContext, ontology, feedbackRules, suppressions] = await Promise.all([
    readBlocks(personalFiles, 1000),
    readBlocks(wikiFiles, 600),
    loadProjectOntology(projectPath).catch(() => null),
    loadFeedbackRules(projectPath).catch(() => []),
    loadTodoSuppressions(projectPath).catch(() => []),
  ])

  if (!personalContext && !wikiContext) {
    return {
      suggestions: existingSuggestions,
      updatedTodos: existingTodos,
      progressUpdatedCount: 0,
      newSuggestionsCount: 0,
      completionSuggestionsCount: 0,
      forecastsCount: 0,
    }
  }

  const visibleTodos = existingTodos.filter((t) => !t.deleted)
  const activeTodos = visibleTodos.filter((t) => !isTerminalTodoStatus(t.status))
  const existingTodoLines = activeTodos
    .slice(0, 25)
    .map(
      (t) =>
        `- id=${t.id} | bucket=${toSimpleBucket(t.status)} | title=${t.title}${t.evidence ? ` | note=${t.evidence}` : ""}`,
    )
    .join("\n")

  const rejectedTitles = [
    ...new Set([
      ...visibleTodos.filter((t) => isTerminalTodoStatus(t.status)).map((t) => t.title),
      ...existingTodos.filter((t) => t.deleted).map((t) => t.title),
      ...existingSuggestions.filter((s) => s.status === "rejected").map((s) => s.title),
      ...suppressions.map((s) => s.title),
    ]),
  ].slice(0, 50)

  const aliasText = ontology
    ? Object.entries(ontology.aliases)
        .slice(0, 20)
        .map(([k, v]) => `- "${k}" = "${v}"`)
        .join("\n")
    : ""

  const acceptedForecastHints = existingSuggestions
    .filter((s) => s.kind === "forecast" && (s.status === "accepted" || s.status === "deferred"))
    .slice(0, 8)
    .map((s) => `${s.signalTag ? `[${s.signalTag}] ` : ""}${s.title}`)

  const prompt = [
    `今天是 ${todayStr}。你是用户的「主动智能个人参谋」。你的职责不只是整理流水账待办，更重要的是结合用户的个人知识库与近期动态，动态研判「接下来可能发生在用户身上的事」，帮用户提前做好准备。`,
    `请阅读用户的【当前正式清单】和【近期个人记录/知识背景】，仅输出增量 Diff JSON（不要 markdown 代码块、不要解释文字）：`,
    `{`,
    `  "progressUpdates": [{"id": "已有待办id", "latestProgress": "依据最新记录的一句话最新进展（18字内）"}],`,
    `  "completionSuggestions": [{"targetTodoId": "已有待办id", "title": "原待办标题", "reason": "为何判断似乎已完成（一句话依据）"}],`,
    `  "newSuggestions": [{"title": "确定要做的待办候选（6~20字，动词开头）", "bucket": "today|later", "reason": "为何值得关注（一句话依据）", "sourceRelPath": "可选来源路径"}],`,
    `  "forecasts": [{"title": "接下来可能发生的事（8~28字，直接说清可能发生什么）", "timeWindow": "时间窗口（如：今明两天/近3天/本周内/月底前）", "confidence": "high|medium", "signalTag": "动态自定2~4字信号标签（如：跟进预警/周期节点/风险前置/提前备料/关系维护/健康节奏）", "reason": "推断依据：明确说明是从哪几条记录/对话/Wiki线索推演出的（一句话）", "suggestedAction": "建议提前准备的动作（6~22字，动词开头）", "bucket": "today|later", "sourceRelPath": "可选来源路径"}],`,
    `  "topicDigestHint": {"title": "可选：近期高频关注主题摘要建议", "reason": "一句话说明为何值得整理"}`,
    `}`,
    `硬性纪律：`,
    `1. 区分确定与预判：newSuggestions 只放已有明确承诺/指令的确定待办（最多 3 条）；forecasts 放你从跨天日志、语音、聊天和 Wiki 综合研判出的「接下来可能发生的事件、风险、对方催办、周期节点或需要提前备料的决策」（最多 3 条）。`,
    `2. 动态研判、不设死模板：由你自己综合扫描全部信号，按「发生概率 × 影响程度 × 时间紧迫度」挑出最有价值的 0~3 条 forecasts；没有扎实证据绝不硬凑、绝不说空话套话。`,
    `3. 严禁重复：凡与【当前正式清单】或【已拒绝/已删除事项】语义相近的事，绝不放入 newSuggestions 或 forecasts；若是已有事项的新进展，请放到 progressUpdates。`,
    `4. 严禁把知识库维护、回链、实体页、审阅队列、新闻阅读或随口闲聊当作待办或预判。`,
    aliasText ? `\n## 实体别名归一化\n${aliasText}` : "",
    feedbackRules.length > 0 ? `\n## 用户个人偏好与纠偏规则（严格遵守）\n${feedbackRules.slice(-18).map((r) => `- ${r}`).join("\n")}` : "",
    acceptedForecastHints.length > 0 ? `\n## 用户曾认可的预判方向（说明用户看重这类信号）\n${acceptedForecastHints.map((t) => `- ${t}`).join("\n")}` : "",
    existingTodoLines ? `\n## 当前正式清单\n${existingTodoLines}` : "\n## 当前正式清单\n无",
    rejectedTitles.length > 0 ? `\n## 已拒绝或已删除事项（绝不再推）\n${rejectedTitles.map((t) => `- ${t}`).join("\n")}` : "",
    personalContext ? `\n## 近期个人记录\n${personalContext}` : "",
    wikiContext ? `\n## 近期知识背景\n${wikiContext}` : "",
  ]
    .filter(Boolean)
    .join("\n")

  const rawText = await new Promise<string>((resolve, reject) => {
    let acc = ""
    streamChat(
      llmConfig,
      [
        {
          role: "system",
          content:
            "你是克制、精准的主动智能个人助理。你只输出合法 JSON，绝不重复已有待办，绝不编造知识库维护任务。",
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
    ).catch(reject)
  })

  const cleaned = rawText.replace(/```(?:json)?/gi, "").replace(/```/g, "").trim()
  const objStart = cleaned.indexOf("{")
  const objEnd = cleaned.lastIndexOf("}")
  if (objStart < 0 || objEnd <= objStart) {
    throw new Error("AI 未返回有效的主动建议 JSON")
  }

  const parsed = JSON.parse(cleaned.slice(objStart, objEnd + 1)) as {
    progressUpdates?: Array<{ id?: string; latestProgress?: string }>
    completionSuggestions?: Array<{ targetTodoId?: string; title?: string; reason?: string }>
    newSuggestions?: Array<{
      title?: string
      bucket?: string
      reason?: string
      sourceRelPath?: string
    }>
    forecasts?: Array<{
      title?: string
      timeWindow?: string
      confidence?: string
      signalTag?: string
      reason?: string
      suggestedAction?: string
      bucket?: string
      sourceRelPath?: string
    }>
    topicDigestHint?: { title?: string; reason?: string } | null
  }

  // 1. Apply in-place progress updates to existing todos without adding duplicates
  let progressUpdatedCount = 0
  const progressById = new Map<string, string>()
  for (const p of parsed.progressUpdates ?? []) {
    const id = (p.id ?? "").trim()
    const note = (p.latestProgress ?? "").trim()
    if (id && note) progressById.set(id, note)
  }

  const updatedTodos = existingTodos.map((item) => {
    if (item.deleted || toSimpleBucket(item.status) === "done") return item
    const nextProgress = progressById.get(item.id)
    if (!nextProgress || nextProgress === item.evidence) return item
    progressUpdatedCount += 1
    return {
      ...item,
      evidence: `最新进展：${nextProgress}`,
      updatedAt: now,
    }
  })

  // 2. Build deduplicated proactive suggestions
  const nextSuggestions = [...existingSuggestions]
  const blockedTitles = [
    ...visibleTodos.map((t) => t.title),
    ...existingTodos.filter((t) => t.deleted).map((t) => t.title),
    ...existingSuggestions.map((s) => s.title),
    ...existingSuggestions.map((s) => s.suggestedAction ?? "").filter((x) => x.length >= 4),
    ...suppressions.map((s) => s.title),
  ]

  let completionSuggestionsCount = 0
  for (const cs of (parsed.completionSuggestions ?? []).slice(0, 2)) {
    const targetId = (cs.targetTodoId ?? "").trim()
    const target = visibleTodos.find(
      (t) => t.id === targetId && toSimpleBucket(t.status) !== "done",
    )
    if (!target) continue
    const alreadyPending = nextSuggestions.some(
      (s) => s.kind === "complete_existing" && s.targetTodoId === targetId,
    )
    if (alreadyPending) continue
    nextSuggestions.unshift({
      id: `sugg-done-${targetId}-${now}`,
      kind: "complete_existing",
      title: target.title,
      reason: (cs.reason ?? "").trim() || "近期记录显示这件事似乎已完成，需要帮你勾选吗？",
      targetTodoId: target.id,
      createdAt: now,
      status: "pending",
    })
    completionSuggestionsCount += 1
  }

  let newSuggestionsCount = 0
  for (const row of (parsed.newSuggestions ?? []).slice(0, 3)) {
    const title = (row.title ?? "").trim()
    if (title.length < 4 || title.length > 48) continue
    if (blockedTitles.some((bt) => isNearDuplicateTitle(title, bt))) continue
    blockedTitles.push(title)
    nextSuggestions.unshift({
      id: `sugg-new-${normalizeComparableTitle(title)}-${now}`,
      kind: "new_todo",
      title,
      reason: (row.reason ?? "").trim() || "近期个人记录中提及，建议纳入清单",
      suggestedBucket: row.bucket === "later" ? "later" : "today",
      sourceLabel: row.sourceRelPath?.split("/").pop()?.replace(/\.md$/i, ""),
      createdAt: now,
      status: "pending",
    })
    newSuggestionsCount += 1
  }

  let forecastsCount = 0
  for (const fc of (parsed.forecasts ?? []).slice(0, 3)) {
    const title = (fc.title ?? "").trim()
    if (title.length < 4 || title.length > 56) continue
    const action = (fc.suggestedAction ?? "").trim()
    if (
      blockedTitles.some(
        (bt) => isNearDuplicateTitle(title, bt) || (action.length >= 4 && isNearDuplicateTitle(action, bt)),
      )
    ) {
      continue
    }
    blockedTitles.push(title)
    if (action.length >= 4) blockedTitles.push(action)
    nextSuggestions.unshift({
      id: `sugg-forecast-${normalizeComparableTitle(title)}-${now}`,
      kind: "forecast",
      title,
      reason: (fc.reason ?? "").trim() || "基于近期个人记录与知识库线索综合推演",
      timeWindow: (fc.timeWindow ?? "").trim() || "近期",
      confidence: fc.confidence === "high" ? "high" : "medium",
      signalTag: (fc.signalTag ?? "").trim() || "趋势预判",
      suggestedAction: action || undefined,
      suggestedBucket: fc.bucket === "later" ? "later" : "today",
      sourceLabel: fc.sourceRelPath?.split("/").pop()?.replace(/\.md$/i, ""),
      createdAt: now,
      status: "pending",
    })
    forecastsCount += 1
  }

  if (parsed.topicDigestHint?.title?.trim()) {
    const digestTitle = parsed.topicDigestHint.title.trim()
    if (
      !nextSuggestions.some((s) => isNearDuplicateTitle(s.title, digestTitle)) &&
      !isTitleSuppressed(digestTitle, suppressions)
    ) {
      nextSuggestions.push({
        id: `sugg-digest-${normalizeComparableTitle(digestTitle)}-${now}`,
        kind: "topic_digest",
        title: digestTitle,
        reason: parsed.topicDigestHint.reason?.trim() || "近期多次提及该主题，可一键生成专题摘要",
        createdAt: now,
        status: "pending",
      })
    }
  }

  await saveProactiveSuggestions(projectPath, nextSuggestions)
  const prefs = await loadProactivePrefs(projectPath)
  await saveProactivePrefs(projectPath, {
    ...prefs,
    lastBriefDate: todayStr,
    lastBriefAt: now,
  })

  return {
    suggestions: nextSuggestions,
    updatedTodos,
    progressUpdatedCount,
    newSuggestionsCount,
    completionSuggestionsCount,
    forecastsCount,
  }
}
