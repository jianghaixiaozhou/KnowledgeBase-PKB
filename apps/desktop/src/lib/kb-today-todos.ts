import { readFile, writeFile } from "@/commands/fs"
import { streamChat } from "@/lib/llm-client"
import { normalizePath } from "@/lib/path-utils"
import type { LlmConfig } from "@/stores/wiki-store"
import type { FileNode } from "@/types/wiki"

export type TodoStatus =
  | "not_started"
  | "in_progress"
  | "completed"
  | "pending_confirm"
  | "closed_unnecessary"

export interface SmartTodoItem {
  id: string
  title: string
  status: TodoStatus
  evidence?: string
  sourcePath?: string
  sourceLabel?: string
  origin: "kb-rule" | "kb-ai" | "review" | "manual"
  updatedAt: number
}

export const TODO_STATUS_META: Record<
  TodoStatus,
  { label: string; shortLabel: string; badgeClass: string; dotClass: string }
> = {
  not_started: {
    label: "未开始",
    shortLabel: "未开始",
    badgeClass: "bg-slate-500/10 text-slate-700 border-slate-500/25 dark:text-slate-300",
    dotClass: "bg-slate-400",
  },
  in_progress: {
    label: "进行中",
    shortLabel: "进行中",
    badgeClass: "bg-indigo-500/12 text-indigo-700 border-indigo-500/30 dark:text-indigo-300",
    dotClass: "bg-indigo-500",
  },
  pending_confirm: {
    label: "待确定",
    shortLabel: "待确定",
    badgeClass: "bg-amber-500/12 text-amber-700 border-amber-500/30 dark:text-amber-300",
    dotClass: "bg-amber-500",
  },
  completed: {
    label: "已完成",
    shortLabel: "已完成",
    badgeClass: "bg-emerald-500/12 text-emerald-700 border-emerald-500/30 dark:text-emerald-300",
    dotClass: "bg-emerald-500",
  },
  closed_unnecessary: {
    label: "已结束（非必要）",
    shortLabel: "已结束(非必要)",
    badgeClass: "bg-zinc-500/10 text-zinc-600 border-zinc-500/25 dark:text-zinc-400",
    dotClass: "bg-zinc-400",
  },
}

export const ALL_TODO_STATUSES: TodoStatus[] = [
  "not_started",
  "in_progress",
  "pending_confirm",
  "completed",
  "closed_unnecessary",
]

interface FlatMdFile {
  name: string
  path: string
  relPath: string
}

interface ScannedDoc {
  file: FlatMdFile
  content: string
}

function flattenMarkdownFiles(nodes: FileNode[], projectRoot: string): FlatMdFile[] {
  const normRoot = normalizePath(projectRoot).replace(/\/$/, "")
  const out: FlatMdFile[] = []
  const walk = (list: FileNode[]) => {
    for (const node of list) {
      if (node.is_dir && node.children) {
        walk(node.children)
      } else if (!node.is_dir && node.name.toLowerCase().endsWith(".md")) {
        const norm = normalizePath(node.path)
        const rel = norm.startsWith(`${normRoot}/`) ? norm.slice(normRoot.length + 1) : node.name
        out.push({ name: node.name, path: node.path, relPath: rel })
      }
    }
  }
  walk(nodes)
  return out
}

function stripFrontmatter(md: string): string {
  const trimmed = md.trimStart()
  if (!trimmed.startsWith("---")) return md
  const endIdx = trimmed.indexOf("\n---", 3)
  if (endIdx === -1) return md
  return trimmed.slice(endIdx + 4).trim()
}

function normalizeTaskKey(title: string): string {
  return title
    .toLowerCase()
    .replace(/[\s\-_.,，。！？!?:：;；()（）[\]【】"'`]/g, "")
    .slice(0, 48)
}

function detectStatusFromLine(line: string, checkboxMark?: string): { status: TodoStatus; reason: string } {
  const lower = line.toLowerCase()

  if (checkboxMark) {
    const m = checkboxMark.toLowerCase()
    if (m === "x") return { status: "completed", reason: "知识库中已勾选完成" }
    if (m === "/") return { status: "in_progress", reason: "知识库标记为进行中" }
    if (m === "-") return { status: "closed_unnecessary", reason: "知识库标记为取消/结束" }
    if (m === "?") return { status: "pending_confirm", reason: "知识库标记为待确定" }
  }

  if (
    /已取消|不再需要|非必要|无需处理|已放弃|暂缓|已结束|作废|cancelled|canceled|obsolete|wontfix/.test(
      lower,
    )
  ) {
    return { status: "closed_unnecessary", reason: "文档语义显示已结束或非必要" }
  }
  if (/已完成|已解决|已上线|已发布|已搞定|已闭环|done\b|completed|finished|resolved/.test(lower)) {
    return { status: "completed", reason: "文档语义显示已完成" }
  }
  if (/待确定|待确认|待讨论|待评估|待沟通|是否需要|待定|需确认|\btbd\b|pending/.test(lower)) {
    return { status: "pending_confirm", reason: "文档语义显示尚待确认" }
  }
  if (/进行中|推进中|开发中|处理中|正在做|跟进中|in progress|\bwip\b/.test(lower)) {
    return { status: "in_progress", reason: "文档语义显示正在推进" }
  }

  return { status: "not_started", reason: "从知识库文档中提取的待办项" }
}

function cleanTodoTitle(raw: string): string {
  return raw
    .replace(/^[-*+]\s+\[[ xX/\-?]\]\s*/, "")
    .replace(/^(?:TODO|todo|待办|下一步|Action|行动项|待确认|进行中)[:：]\s*/i, "")
    .replace(/\*\*/g, "")
    .replace(/\[\[([^\]|]+)(?:\|([^\]]+))?\]\]/g, (_, target, alias) => alias || target)
    .trim()
}

function scoreFilePriority(file: FlatMdFile): number {
  const lower = file.relPath.toLowerCase()
  let score = 0
  if (lower.includes("日报") || lower.includes("daily")) score += 50
  if (lower.includes("todo") || lower.includes("待办") || lower.includes("计划")) score += 45
  if (lower.startsWith("raw/sources/")) score += 20
  if (lower.startsWith("wiki/")) score += 15
  if (/\d{4}[-_]\d{2}[-_]\d{2}/.test(file.name)) score += 30
  if (lower.endsWith("index.md") || lower.endsWith("log.md")) score -= 30
  return score
}

async function scanRecentKnowledgeDocs(
  projectPath: string,
  fileTree: FileNode[],
  maxFiles = 20,
): Promise<ScannedDoc[]> {
  const allMd = flattenMarkdownFiles(fileTree, projectPath)
  const prioritized = [...allMd]
    .sort((a, b) => {
      const diff = scoreFilePriority(b) - scoreFilePriority(a)
      if (diff !== 0) return diff
      return b.name.localeCompare(a.name, "zh-CN")
    })
    .slice(0, maxFiles)

  const settled = await Promise.allSettled(
    prioritized.map(async (file) => {
      const content = await readFile(file.path)
      return { file, content }
    }),
  )

  return settled
    .filter((r): r is PromiseFulfilledResult<ScannedDoc> => r.status === "fulfilled")
    .map((r) => r.value)
}

function inferCrossDocStatus(
  title: string,
  currentStatus: TodoStatus,
  docs: ScannedDoc[],
): { status: TodoStatus; evidence?: string; sourcePath?: string; sourceLabel?: string } {
  const key = normalizeTaskKey(title)
  if (key.length < 3) return { status: currentStatus }

  // Extract 1-2 meaningful keyword fragments from title to match cross-document updates
  const fragments = title
    .replace(/[\s\-_.,，。！？!?:：;；()（）[\]【】"'`]+/g, " ")
    .split(" ")
    .map((s) => s.trim())
    .filter((s) => s.length >= 2)
    .slice(0, 3)

  for (const doc of docs) {
    const body = stripFrontmatter(doc.content)
    for (const rawLine of body.split(/\r?\n/)) {
      const line = rawLine.trim()
      if (!line) continue
      const normLine = normalizeTaskKey(line)
      const matched =
        normLine.includes(key.slice(0, 12)) ||
        (fragments.length >= 2 && fragments.every((f) => line.includes(f)))
      if (!matched) continue

      const cb = line.match(/^[-*+]\s+\[([ xX/\-?])\]/)
      const detected = detectStatusFromLine(line, cb?.[1])
      if (detected.status !== "not_started") {
        return {
          status: detected.status,
          evidence: `依据《${doc.file.name.replace(/\.md$/i, "")}》刷新为「${TODO_STATUS_META[detected.status].label}」`,
          sourcePath: doc.file.path,
          sourceLabel: doc.file.name.replace(/\.md$/i, ""),
        }
      }
    }
  }
  return { status: currentStatus }
}

const PERSIST_REL = ".llm-wiki/today-todos.json"

export async function loadPersistedTodos(projectPath: string): Promise<SmartTodoItem[]> {
  try {
    const raw = await readFile(`${normalizePath(projectPath).replace(/\/$/, "")}/${PERSIST_REL}`)
    const parsed = JSON.parse(raw) as unknown
    if (!Array.isArray(parsed)) return []
    return parsed.filter(
      (x): x is SmartTodoItem =>
        Boolean(x) && typeof x === "object" && typeof (x as SmartTodoItem).title === "string",
    )
  } catch {
    return []
  }
}

export async function savePersistedTodos(
  projectPath: string,
  items: SmartTodoItem[],
): Promise<void> {
  try {
    await writeFile(
      `${normalizePath(projectPath).replace(/\/$/, "")}/${PERSIST_REL}`,
      JSON.stringify(items, null, 2),
    )
  } catch {
    // non-fatal
  }
}

export async function refreshTodosFromKnowledgeBase(params: {
  projectPath: string
  fileTree: FileNode[]
  existingTodos: SmartTodoItem[]
  pendingReviews: { id: string; title: string; resolved: boolean }[]
}): Promise<SmartTodoItem[]> {
  const { projectPath, fileTree, existingTodos, pendingReviews } = params
  const docs = await scanRecentKnowledgeDocs(projectPath, fileTree, 20)
  const now = Date.now()
  const byKey = new Map<string, SmartTodoItem>()

  // 1. Preserve existing manual / AI todos and refresh their status against latest KB docs
  for (const item of existingTodos) {
    const key = normalizeTaskKey(item.title)
    if (!key) continue
    if (item.origin === "manual" || item.origin === "kb-ai") {
      const refreshed = inferCrossDocStatus(item.title, item.status, docs)
      byKey.set(key, {
        ...item,
        status: refreshed.status,
        evidence: refreshed.evidence ?? item.evidence,
        sourcePath: refreshed.sourcePath ?? item.sourcePath,
        sourceLabel: refreshed.sourceLabel ?? item.sourceLabel,
        updatedAt: now,
      })
    } else {
      byKey.set(key, item)
    }
  }

  // 2. Scan recent knowledge base docs for explicit checkboxes & task cues
  for (const doc of docs) {
    const body = stripFrontmatter(doc.content)
    const label = doc.file.name.replace(/\.md$/i, "")
    for (const rawLine of body.split(/\r?\n/)) {
      const line = rawLine.trim()
      if (!line || line.length < 4) continue

      const cbMatch = line.match(/^[-*+]\s+\[([ xX/\-?])\]\s+(.+)$/)
      const cueMatch =
        !cbMatch &&
        /^(?:[-*+]\s+)?(?:TODO|待办|下一步|Action|行动项|待确认|待确定|进行中)[:：]\s*(.+)$/i.test(
          line,
        )

      if (!cbMatch && !cueMatch) continue

      const title = cleanTodoTitle(cbMatch ? cbMatch[2] : line)
      if (title.length < 2 || title.length > 140) continue
      const key = normalizeTaskKey(title)
      if (!key) continue

      const detected = detectStatusFromLine(line, cbMatch?.[1])
      const prev = byKey.get(key)
      if (!prev) {
        byKey.set(key, {
          id: `kb-${key}`,
          title,
          status: detected.status,
          evidence: `${detected.reason}（来源：${label}）`,
          sourcePath: doc.file.path,
          sourceLabel: label,
          origin: "kb-rule",
          updatedAt: now,
        })
      } else if (prev.origin !== "manual" && prev.status !== detected.status) {
        // Newer/higher-priority doc updates status
        byKey.set(key, {
          ...prev,
          status: detected.status,
          evidence: `依据《${label}》更新为「${TODO_STATUS_META[detected.status].label}」`,
          sourcePath: doc.file.path,
          sourceLabel: label,
          updatedAt: now,
        })
      }
    }
  }

  // 3. Merge pending knowledge-governance review items as actionable tasks
  for (const rev of pendingReviews.slice(0, 6)) {
    const title = rev.title.trim()
    if (!title) continue
    const key = normalizeTaskKey(title)
    if (!key) continue
    const nextStatus: TodoStatus = rev.resolved ? "completed" : "pending_confirm"
    const prev = byKey.get(key)
    if (!prev) {
      byKey.set(key, {
        id: `rev-${rev.id}`,
        title,
        status: nextStatus,
        evidence: rev.resolved ? "审阅项已在动态治理中解决" : "来自知识库动态治理待审核队列",
        sourceLabel: "动态治理审阅",
        origin: "review",
        updatedAt: now,
      })
    } else if (prev.origin === "review") {
      byKey.set(key, {
        ...prev,
        status: nextStatus,
        updatedAt: now,
      })
    }
  }

  // Sort: in_progress -> not_started -> pending_confirm -> completed -> closed_unnecessary
  const order: Record<TodoStatus, number> = {
    in_progress: 0,
    not_started: 1,
    pending_confirm: 2,
    completed: 3,
    closed_unnecessary: 4,
  }
  return [...byKey.values()]
    .sort((a, b) => order[a.status] - order[b.status] || b.updatedAt - a.updatedAt)
    .slice(0, 30)
}

function normalizeLlmStatus(raw: string): TodoStatus {
  const s = (raw || "").trim().toLowerCase()
  if (s === "completed" || s.includes("已完成") || s === "done") return "completed"
  if (s === "in_progress" || s.includes("进行中") || s.includes("推进")) return "in_progress"
  if (s === "pending_confirm" || s.includes("待确定") || s.includes("待确认")) return "pending_confirm"
  if (
    s === "closed_unnecessary" ||
    s.includes("已结束") ||
    s.includes("非必要") ||
    s.includes("取消")
  ) {
    return "closed_unnecessary"
  }
  return "not_started"
}

export async function inferTodosWithLlm(params: {
  projectPath: string
  fileTree: FileNode[]
  llmConfig: LlmConfig
  existingTodos: SmartTodoItem[]
}): Promise<SmartTodoItem[]> {
  const { projectPath, fileTree, llmConfig, existingTodos } = params
  const docs = await scanRecentKnowledgeDocs(projectPath, fileTree, 10)
  if (docs.length === 0) {
    return existingTodos
  }

  const contextBlocks = docs
    .map((d) => {
      const snippet = stripFrontmatter(d.content).slice(0, 900)
      return `### 文件：${d.file.relPath}\n${snippet}`
    })
    .join("\n\n")

  const existingSummary = existingTodos
    .slice(0, 15)
    .map((t) => `- [${TODO_STATUS_META[t.status].label}] ${t.title}`)
    .join("\n")

  const todayStr = new Date().toISOString().slice(0, 10)
  const prompt = [
    `今天是 ${todayStr}。请根据下方个人知识库的近期文档内容与现有待办，推测用户今日最需要关注的待办事项，并结合知识库最新进展实时判断每项待办的准确状态。`,
    `状态必须严格从以下 5 种中选其一：`,
    `- not_started（未开始）`,
    `- in_progress（进行中）`,
    `- completed（已完成）`,
    `- pending_confirm（待确定）`,
    `- closed_unnecessary（已结束（非必要））`,
    `请仅输出一个合法的 JSON 数组，不要输出多余说明，格式如下：`,
    `[{"title":"待办内容","status":"in_progress","evidence":"一句简短判断依据","sourceRelPath":"对应相对路径（可选）"}]`,
    existingSummary ? `\n## 当前已有待办\n${existingSummary}` : "",
    `\n## 知识库近期文档片段\n${contextBlocks}`,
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
            "你是 ArkMind 个人知识库智能待办管家。只输出严格合法的 JSON 数组，不要包含 Markdown 代码块之外的闲聊。",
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

  const jsonMatch = rawText.match(/\[[\s\S]*\]/)
  if (!jsonMatch) {
    throw new Error("AI 未返回可解析的待办 JSON 列表")
  }
  const parsed = JSON.parse(jsonMatch[0]) as Array<{
    title?: string
    status?: string
    evidence?: string
    sourceRelPath?: string
  }>

  const now = Date.now()
  const normRoot = normalizePath(projectPath).replace(/\/$/, "")
  const docByRel = new Map(docs.map((d) => [d.file.relPath, d.file]))
  const merged = new Map<string, SmartTodoItem>()

  for (const item of existingTodos) {
    merged.set(normalizeTaskKey(item.title), item)
  }

  for (const row of parsed) {
    const title = (row.title ?? "").trim()
    if (title.length < 2) continue
    const key = normalizeTaskKey(title)
    if (!key) continue
    const status = normalizeLlmStatus(row.status ?? "")
    const rel = (row.sourceRelPath ?? "").trim().replace(/^\/+/, "")
    const matchedDoc = docByRel.get(rel)
    const sourcePath = matchedDoc ? matchedDoc.path : rel ? `${normRoot}/${rel}` : undefined
    const sourceLabel = matchedDoc
      ? matchedDoc.name.replace(/\.md$/i, "")
      : rel
        ? rel.split("/").pop()?.replace(/\.md$/i, "")
        : "知识库推测"

    merged.set(key, {
      id: `ai-${key}`,
      title,
      status,
      evidence: (row.evidence ?? "").trim() || `AI 依据知识库判断为「${TODO_STATUS_META[status].label}」`,
      sourcePath,
      sourceLabel,
      origin: "kb-ai",
      updatedAt: now,
    })
  }

  const order: Record<TodoStatus, number> = {
    in_progress: 0,
    not_started: 1,
    pending_confirm: 2,
    completed: 3,
    closed_unnecessary: 4,
  }
  return [...merged.values()]
    .sort((a, b) => order[a.status] - order[b.status] || b.updatedAt - a.updatedAt)
    .slice(0, 30)
}
