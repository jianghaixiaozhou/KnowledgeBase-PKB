import { readFile, writeFile } from "@/commands/fs"
import { streamChat } from "@/lib/llm-client"
import { normalizePath } from "@/lib/path-utils"
import {
  appendFeedbackRule,
  loadFeedbackRules,
  loadProjectOntology,
} from "@/lib/ontology"
import type { LlmConfig } from "@/stores/wiki-store"
import type { FileNode } from "@/types/wiki"

export type TodoStatus =
  | "in_progress"
  | "delayed"
  | "incomplete"
  | "not_started"
  | "pending_confirm"
  | "completed"
  | "closed_unnecessary"

export interface SmartTodoItem {
  id: string
  title: string
  status: TodoStatus
  evidence?: string
  sourcePath?: string
  sourceLabel?: string
  recordDate?: string
  origin: "kb-rule" | "kb-ai" | "review" | "manual" | "mobile-ai" | "mobile-manual"
  updatedAt: number
  deleted?: boolean
}

export const TODO_STATUS_META: Record<
  TodoStatus,
  { label: string; shortLabel: string; badgeClass: string; dotClass: string }
> = {
  in_progress: {
    label: "进行中",
    shortLabel: "进行中",
    badgeClass: "bg-indigo-500/12 text-indigo-700 border-indigo-500/30 dark:text-indigo-300",
    dotClass: "bg-indigo-500",
  },
  delayed: {
    label: "已延迟",
    shortLabel: "已延迟",
    badgeClass: "bg-rose-500/12 text-rose-700 border-rose-500/30 dark:text-rose-300",
    dotClass: "bg-rose-500",
  },
  incomplete: {
    label: "未完成",
    shortLabel: "未完成",
    badgeClass: "bg-orange-500/12 text-orange-700 border-orange-500/30 dark:text-orange-300",
    dotClass: "bg-orange-500",
  },
  not_started: {
    label: "未开始",
    shortLabel: "未开始",
    badgeClass: "bg-slate-500/10 text-slate-700 border-slate-500/25 dark:text-slate-300",
    dotClass: "bg-slate-400",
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
  "in_progress",
  "delayed",
  "incomplete",
  "not_started",
  "pending_confirm",
  "completed",
  "closed_unnecessary",
]

const TODO_STATUS_SET = new Set<TodoStatus>(ALL_TODO_STATUSES)

const EXCLUDED_FILENAMES = new Set([
  "log.md",
  "index.md",
  "attention-digest.md",
  "changelog.md",
  "readme.md",
])

const KB_MAINTENANCE_PATTERN =
  /知识库维护|知识库整理|整理知识库|知识治理|动态治理|wiki\s*(?:页面|整理|维护|补全|更新|同步|建链|索引)|回链|反链|双向链接|立实体页|建实体页|实体页|补全实体|孤立页|二次摄入|重新摄入|知识摄入|文档摄入|待摄入|摄入日志|抓取滞后|快照校验|重建索引|索引重建|审阅队列|待审核|待审建议|知识缺口|标签治理|图谱治理|图谱整理|注意力摘要|attention-digest|log\.md|index\.md|frontmatter|wikilink|backlink|orphan\s*page|re-?ingest|sag\s*索引|auto-?pilot|自动治理|自动建链|消化审核|补全草稿/i

interface FlatMdFile {
  name: string
  path: string
  relPath: string
}

interface ScannedDoc {
  file: FlatMdFile
  content: string
  recordDate?: string
}

export function getLocalTodayDateStr(now = new Date()): string {
  const y = now.getFullYear()
  const m = String(now.getMonth() + 1).padStart(2, "0")
  const d = String(now.getDate()).padStart(2, "0")
  return `${y}-${m}-${d}`
}

function pad2(n: number): string {
  return String(n).padStart(2, "0")
}

function isValidYmd(year: number, month: number, day: number): boolean {
  if (year < 2000 || year > 2099 || month < 1 || month > 12 || day < 1 || day > 31) {
    return false
  }
  const dt = new Date(Date.UTC(year, month - 1, day))
  return (
    dt.getUTCFullYear() === year &&
    dt.getUTCMonth() === month - 1 &&
    dt.getUTCDate() === day
  )
}

function diffCalendarDays(fromYmd: string, toYmd: string): number | null {
  const a = fromYmd.match(/^(\d{4})-(\d{2})-(\d{2})$/)
  const b = toYmd.match(/^(\d{4})-(\d{2})-(\d{2})$/)
  if (!a || !b) return null
  const fromMs = Date.UTC(Number(a[1]), Number(a[2]) - 1, Number(a[3]))
  const toMs = Date.UTC(Number(b[1]), Number(b[2]) - 1, Number(b[3]))
  return Math.round((toMs - fromMs) / 86_400_000)
}

function extractDateFromText(text: string): string | undefined {
  const sepMatch = text.match(/(?:^|[^\d])(20\d{2})[-_/.年](\d{1,2})[-_/.月](\d{1,2})(?:日|[^\d]|$)/)
  if (sepMatch) {
    const y = Number(sepMatch[1])
    const m = Number(sepMatch[2])
    const d = Number(sepMatch[3])
    if (isValidYmd(y, m, d)) {
      return `${y}-${pad2(m)}-${pad2(d)}`
    }
  }
  const compactMatch = text.match(/(?:^|[^\d])(20\d{2})(\d{2})(\d{2})(?:[^\d]|$)/)
  if (compactMatch) {
    const y = Number(compactMatch[1])
    const m = Number(compactMatch[2])
    const d = Number(compactMatch[3])
    if (isValidYmd(y, m, d)) {
      return `${y}-${pad2(m)}-${pad2(d)}`
    }
  }
  return undefined
}

function extractFrontmatterDate(md: string): string | undefined {
  const trimmed = md.trimStart()
  if (!trimmed.startsWith("---")) return undefined
  const endIdx = trimmed.indexOf("\n---", 3)
  if (endIdx === -1) return undefined
  const fm = trimmed.slice(3, endIdx)
  for (const line of fm.split(/\r?\n/)) {
    if (/^\s*(?:date|created|created_at|updated|updated_at|日期)\s*:/i.test(line)) {
      const found = extractDateFromText(line)
      if (found) return found
    }
  }
  return undefined
}

function extractDocRecordDate(file: FlatMdFile, content: string): string | undefined {
  const fromPath = extractDateFromText(file.name) ?? extractDateFromText(file.relPath)
  if (fromPath) return fromPath
  const fromFm = extractFrontmatterDate(content)
  if (fromFm) return fromFm
  const headLines = stripFrontmatter(content).split(/\r?\n/).slice(0, 8).join("\n")
  return extractDateFromText(headLines)
}

function extractDeadlineFromLine(line: string, fallbackYear: number): string | undefined {
  const cue = line.match(
    /(?:截止|ddl|deadline|due|不晚于|最晚|前完成)[:：\s]*([^\s,，。；;）)\]]+)/i,
  )
  if (!cue) return undefined
  const raw = cue[1]
  const full = extractDateFromText(raw)
  if (full) return full
  const mdMatch = raw.match(/^(\d{1,2})[-/.月](\d{1,2})日?$/)
  if (mdMatch) {
    const m = Number(mdMatch[1])
    const d = Number(mdMatch[2])
    if (isValidYmd(fallbackYear, m, d)) {
      return `${fallbackYear}-${pad2(m)}-${pad2(d)}`
    }
  }
  return undefined
}

const PERSONAL_LOG_PATH_HINT =
  /日报|日迹|日记|随身相机|待办|计划|周报|daily|diary|journal|todo|plan|weekly/i

const NON_ACTIONABLE_TITLE_PATTERN =
  /^(?:暂无|无待办|无未完成|无已安排|今日无|本周无|可从「|http:\/\/|https:\/\/|#|!\[)/i

const AUTO_SCAN_LOOKBACK_DAYS = 7
const AUTO_STALE_ARCHIVE_DAYS = 5
const MAX_ACTIVE_AUTO_TODOS = 5
const MAX_TOTAL_TODOS = 12
export const FOCUS_TODO_LIMIT = 5

export function isAllowedPersonalSourcePath(relPath: string): boolean {
  const norm = normalizePath(relPath).replace(/^\/+/, "").toLowerCase()
  if (!norm.startsWith("raw/sources/")) return false
  if (!norm.endsWith(".md")) return false
  const segments = norm.split("/")
  const fileName = segments[segments.length - 1] ?? ""
  if (EXCLUDED_FILENAMES.has(fileName)) return false
  if (
    segments.includes("wiki") ||
    segments.includes(".llm-wiki") ||
    norm.includes("attention-digest")
  ) {
    return false
  }
  // Only scan genuine personal daily/todo logs, never imported web clips, books, PRDs, or reference docs
  const hasDateFileName = /^20\d{2}[-_]?\d{2}[-_]?\d{2}\.md$/i.test(fileName)
  return hasDateFileName || PERSONAL_LOG_PATH_HINT.test(norm)
}

export function isAllowedRecentWikiContextPath(relPath: string): boolean {
  const norm = normalizePath(relPath).replace(/^\/+/, "").toLowerCase()
  if (!norm.startsWith("wiki/")) return false
  if (!norm.endsWith(".md")) return false
  const segments = norm.split("/")
  const fileName = segments[segments.length - 1] ?? ""
  if (EXCLUDED_FILENAMES.has(fileName)) return false
  if (segments.includes(".llm-wiki") || norm.includes("attention-digest")) return false
  return true
}

function flattenRecentWikiContextFiles(nodes: FileNode[], projectRoot: string): FlatMdFile[] {
  const normRoot = normalizePath(projectRoot).replace(/\/$/, "")
  const out: FlatMdFile[] = []
  const walk = (list: FileNode[]) => {
    for (const node of list) {
      if (node.is_dir && node.children) {
        walk(node.children)
      } else if (!node.is_dir && node.name.toLowerCase().endsWith(".md")) {
        const norm = normalizePath(node.path)
        const rel = norm.startsWith(`${normRoot}/`) ? norm.slice(normRoot.length + 1) : node.name
        if (isAllowedRecentWikiContextPath(rel)) {
          out.push({ name: node.name, path: node.path, relPath: rel })
        }
      }
    }
  }
  walk(nodes)
  return out
}

export function computeKnowledgeTodoFingerprint(projectPath: string, fileTree: FileNode[]): string {
  const todayStr = getLocalTodayDateStr()
  const personal = flattenPersonalSourceFiles(fileTree, projectPath)
    .map((f) => f.relPath)
    .sort()
    .slice(-12)
  const wiki = flattenRecentWikiContextFiles(fileTree, projectPath)
    .map((f) => f.relPath)
    .sort()
    .slice(-10)
  return `${todayStr}|p:${personal.length}:${personal.join(",")}|w:${wiki.length}:${wiki.join(",")}`
}

function isActionableTodoTitle(title: string): boolean {
  const t = title.trim()
  if (t.length < 3 || t.length > 64) return false
  if (NON_ACTIONABLE_TITLE_PATTERN.test(t)) return false
  if (/https?:\/\//i.test(t)) return false
  if (isKbMaintenanceText(t)) return false
  return true
}

function stripRawDumpSections(md: string): string {
  const lines = md.split(/\r?\n/)
  const kept: string[] = []
  let skipping = false
  for (const line of lines) {
    const trimmed = line.trim()
    if (/^##\s+/.test(trimmed)) {
      skipping = /^##\s+(?:完整收发明细|通知摘录|原始记录|资料摘录|拍照记录|今日饮食|统计摘要|天气与步数|健康记录)/.test(
        trimmed,
      )
    }
    if (!skipping) kept.push(line)
  }
  return kept.join("\n")
}

function extractExplicitTodoLines(md: string, isDailyReport: boolean): string[] {
  const cleaned = stripRawDumpSections(stripFrontmatter(md))
  if (!isDailyReport) {
    return cleaned.split(/\r?\n/)
  }
  // Inside daily reports, only scan explicit todo headings so forwarded messages / summaries never leak in
  const lines = cleaned.split(/\r?\n/)
  const out: string[] = []
  let inTodoSection = false
  for (const rawLine of lines) {
    const trimmed = rawLine.trim()
    if (/^#{2,3}\s+/.test(trimmed)) {
      inTodoSection =
        /^#{2,3}\s+(?:今日待办|本周待办|待办|待办事项|行动项|今日待跟进线索|待跟进线索|建议跟进事项|待跟进|TODO)/i.test(
          trimmed,
        )
      continue
    }
    if (inTodoSection) {
      out.push(rawLine)
    }
  }
  return out
}

export function isKbMaintenanceText(text?: string): boolean {
  if (!text) return false
  return KB_MAINTENANCE_PATTERN.test(text)
}

function toProjectRelPath(absOrRelPath: string, projectPath: string): string {
  const norm = normalizePath(absOrRelPath)
  const normRoot = normalizePath(projectPath).replace(/\/$/, "")
  if (norm.startsWith(`${normRoot}/`)) {
    return norm.slice(normRoot.length + 1)
  }
  return norm.replace(/^\/+/, "")
}

function isDisallowedStoredSource(
  item: Pick<SmartTodoItem, "sourcePath" | "sourceLabel">,
  projectPath: string,
): boolean {
  const label = (item.sourceLabel ?? "").trim().toLowerCase()
  if (
    label === "log" ||
    label === "log.md" ||
    label === "index" ||
    label === "index.md" ||
    label === "attention-digest" ||
    label === "attention-digest.md"
  ) {
    return true
  }
  if (item.sourcePath) {
    const rel = toProjectRelPath(item.sourcePath, projectPath)
    if (!isAllowedPersonalSourcePath(rel)) {
      return true
    }
  }
  return false
}

export function isValidPersonalTodo(item: SmartTodoItem, projectPath: string): boolean {
  if (!item || typeof item.title !== "string" || item.title.trim().length < 2) return false
  if (item.origin === "review") return false
  if (item.origin === "manual" || item.origin === "mobile-manual") {
    if (item.sourcePath && isDisallowedStoredSource(item, projectPath)) {
      return false
    }
    return true
  }
  if (isDisallowedStoredSource(item, projectPath)) return false
  if (!isActionableTodoTitle(item.title)) return false
  if (isKbMaintenanceText(item.evidence)) return false
  // Auto-prune stale auto-extracted items older than AUTO_SCAN_LOOKBACK_DAYS
  if (item.recordDate) {
    const age = diffCalendarDays(item.recordDate, getLocalTodayDateStr())
    if (age !== null && age > AUTO_SCAN_LOOKBACK_DAYS) {
      return false
    }
  }
  return true
}

function flattenPersonalSourceFiles(nodes: FileNode[], projectRoot: string): FlatMdFile[] {
  const normRoot = normalizePath(projectRoot).replace(/\/$/, "")
  const out: FlatMdFile[] = []
  const walk = (list: FileNode[]) => {
    for (const node of list) {
      if (node.is_dir && node.children) {
        walk(node.children)
      } else if (!node.is_dir && node.name.toLowerCase().endsWith(".md")) {
        const norm = normalizePath(node.path)
        const rel = norm.startsWith(`${normRoot}/`) ? norm.slice(normRoot.length + 1) : node.name
        if (isAllowedPersonalSourcePath(rel)) {
          out.push({ name: node.name, path: node.path, relPath: rel })
        }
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

const TODO_ACTION_WRAPPER_RE =
  /(?:回归验证|定位并验证|修复并验证|排查并修复|排查并验证|验证并修复|确认并修复|核实并修复|跟进并确认|排查|定位|修复|验证|回归|闭环|确认|核实|跟进|处理|推进|完成|检查|解决|优化|完善|整理|补充|更新|测试|复查|复盘|认证|错误修复|问题修复|并|和|及|的|问题|任务|事项|待办|计划|工作)/g

function extractCoreTopicKey(title: string): string {
  const norm = normalizeTaskKey(title)
  const stripped = norm.replace(TODO_ACTION_WRAPPER_RE, "")
  return stripped.length >= 3 ? stripped : norm
}

function extractAnchorTokens(title: string): string[] {
  const matches = title.toLowerCase().match(/[a-z0-9]{2,}/g)
  if (!matches) return []
  return [...new Set(matches)]
}

function bigramDice(a: string, b: string): number {
  if (!a || !b) return 0
  if (a === b) return 1
  if (a.length < 2 || b.length < 2) return 0
  const mapA = new Map<string, number>()
  for (let i = 0; i < a.length - 1; i++) {
    const bg = a.slice(i, i + 2)
    mapA.set(bg, (mapA.get(bg) ?? 0) + 1)
  }
  let inter = 0
  const mapB = new Map<string, number>()
  for (let i = 0; i < b.length - 1; i++) {
    const bg = b.slice(i, i + 2)
    mapB.set(bg, (mapB.get(bg) ?? 0) + 1)
  }
  for (const [bg, cntA] of mapA) {
    const cntB = mapB.get(bg)
    if (cntB) inter += Math.min(cntA, cntB)
  }
  return (2 * inter) / (a.length - 1 + (b.length - 1))
}

export function areTodoTitlesDuplicate(a: string, b: string): boolean {
  const normA = normalizeTaskKey(a)
  const normB = normalizeTaskKey(b)
  if (!normA || !normB) return false
  if (normA === normB) return true

  const coreA = extractCoreTopicKey(a)
  const coreB = extractCoreTopicKey(b)
  if (coreA.length >= 4 && coreA === coreB) return true
  const minCore = Math.min(coreA.length, coreB.length)
  if (minCore >= 5 && (coreA.includes(coreB) || coreB.includes(coreA))) return true
  if (bigramDice(coreA, coreB) >= 0.55) return true
  if (bigramDice(normA, normB) >= 0.62) return true

  // Shared technical/numeric anchor tokens (e.g., "mano", "api", "key", "500")
  const tokA = extractAnchorTokens(a)
  const tokB = extractAnchorTokens(b)
  if (tokA.length >= 2 && tokB.length >= 2) {
    const setB = new Set(tokB)
    const overlap = tokA.filter((tk) => setB.has(tk)).length
    const minTok = Math.min(tokA.length, tokB.length)
    if (overlap >= 2 && overlap / minTok >= 0.75 && bigramDice(coreA, coreB) >= 0.4) {
      return true
    }
  }
  return false
}

function findDuplicateTodoEntry(
  map: Map<string, SmartTodoItem>,
  candidateTitle: string,
): { key: string; item: SmartTodoItem } | null {
  const exactKey = normalizeTaskKey(candidateTitle)
  const direct = map.get(exactKey)
  if (direct) return { key: exactKey, item: direct }
  for (const [k, item] of map.entries()) {
    if (areTodoTitlesDuplicate(candidateTitle, item.title)) {
      return { key: k, item }
    }
  }
  return null
}

export function scoreTodoRelevance(item: SmartTodoItem, todayStr = getLocalTodayDateStr()): number {
  let score = 0
  const isTerminal = item.status === "completed" || item.status === "closed_unnecessary"
  if (isTerminal) return -100 + item.updatedAt / 1e13

  // Status urgency weight
  const statusWeight: Record<TodoStatus, number> = {
    in_progress: 30,
    not_started: 24,
    delayed: 18,
    incomplete: 14,
    pending_confirm: 10,
    completed: -100,
    closed_unnecessary: -100,
  }
  score += statusWeight[item.status] ?? 0

  // Recency weight (favor today & last 2 days strongly so old items never crowd out fresh priorities)
  const ageDays = item.recordDate ? diffCalendarDays(item.recordDate, todayStr) : null
  if (ageDays !== null) {
    if (ageDays <= 0) score += 45
    else if (ageDays === 1) score += 32
    else if (ageDays <= 3) score += 18
    else if (ageDays <= 5) score += 4
    else score -= 18
  } else {
    const hoursOld = Math.max(0, (Date.now() - item.updatedAt) / 3_600_000)
    if (hoursOld <= 24) score += 36
    else if (hoursOld <= 72) score += 18
    else score -= 8
  }

  // Slight boost for explicitly user-added items
  if (item.origin === "manual" || item.origin === "mobile-manual") {
    score += 10
  }
  return score
}

export function sortTodosByRelevance(items: SmartTodoItem[]): SmartTodoItem[] {
  const todayStr = getLocalTodayDateStr()
  return [...items].sort(
    (a, b) =>
      scoreTodoRelevance(b, todayStr) - scoreTodoRelevance(a, todayStr) ||
      b.updatedAt - a.updatedAt,
  )
}

function applyDateAgingToStatus(
  status: TodoStatus,
  recordDate: string | undefined,
  todayStr: string,
  baseReason: string,
  origin?: SmartTodoItem["origin"],
): { status: TodoStatus; reason: string } {
  const isTerminal = status === "completed" || status === "closed_unnecessary"
  if (isTerminal || !recordDate) {
    return { status, reason: baseReason }
  }
  const age = diffCalendarDays(recordDate, todayStr)
  if (age === null) return { status, reason: baseReason }

  // Auto-fade untouched auto-generated todos older than AUTO_STALE_ARCHIVE_DAYS to prevent pileup
  const isManual = origin === "manual" || origin === "mobile-manual"
  if (!isManual && age >= AUTO_STALE_ARCHIVE_DAYS) {
    return {
      status: "closed_unnecessary",
      reason: `已逾 ${age} 天未更新，自动归档以保持待办清爽`,
    }
  }
  if (status === "not_started" && age >= 3) {
    return {
      status: "delayed",
      reason: `记录于 ${recordDate}（已逾 ${age} 天未闭环），自动归类为「已延迟」`,
    }
  }
  if (status === "not_started" && age >= 1) {
    return {
      status: "incomplete",
      reason: `往日（${recordDate}）未闭环事项，自动归类为「未完成」`,
    }
  }
  return { status, reason: baseReason }
}

function detectStatusFromLine(
  line: string,
  options: { checkboxMark?: string; recordDate?: string; todayStr: string },
): { status: TodoStatus; reason: string } {
  const { checkboxMark, recordDate, todayStr } = options
  const lower = line.toLowerCase()

  if (checkboxMark) {
    const m = checkboxMark.toLowerCase()
    if (m === "x") return { status: "completed", reason: "个人记录中已勾选完成" }
    if (m === "-") return { status: "closed_unnecessary", reason: "个人记录标记为取消/非必要" }
    if (m === "?") return { status: "pending_confirm", reason: "个人记录标记为待确定" }
    if (m === "!" || m === ">") return { status: "delayed", reason: "个人记录标记为已延迟" }
    if (m === "/") return { status: "in_progress", reason: "个人记录标记为进行中" }
  }

  if (
    /已取消|不再需要|非必要|无需处理|已放弃|已结束|作废|不做了|无需再|cancelled|canceled|obsolete|wontfix/.test(
      lower,
    )
  ) {
    return { status: "closed_unnecessary", reason: "记录语义显示已结束或非必要" }
  }
  if (
    /已完成|已解决|已上线|已发布|已搞定|已闭环|已提交|已发送|已处理|已确认完成|\bdone\b|completed|finished|resolved/.test(
      lower,
    )
  ) {
    return { status: "completed", reason: "记录语义显示已完成" }
  }
  if (
    /已延迟|已延期|延期|推迟|延后|逾期|超时|滞后|拖延|暂缓|顺延|卡住|受阻|blocked|delayed|overdue|postponed|deferred/.test(
      lower,
    )
  ) {
    return { status: "delayed", reason: "记录语义显示已延迟或顺延" }
  }
  if (
    /未完成|没完成|还没完成|未闭环|遗留|未搞定|尚未完成|未提交|未处理|incomplete|unfinished|uncompleted/.test(
      lower,
    )
  ) {
    return { status: "incomplete", reason: "记录语义显示尚未完成" }
  }
  if (
    /待确定|待确认|待讨论|待评估|待沟通|是否需要|待定|需确认|待拍板|待回复|\btbd\b|pending/.test(
      lower,
    )
  ) {
    return { status: "pending_confirm", reason: "记录语义显示尚待确认" }
  }
  if (
    /进行中|推进中|开发中|处理中|正在做|跟进中|筹备中|对接中|起草中|in progress|\bwip\b/.test(
      lower,
    )
  ) {
    return { status: "in_progress", reason: "记录语义显示正在推进" }
  }

  const todayYear = Number(todayStr.slice(0, 4)) || new Date().getFullYear()
  const deadline = extractDeadlineFromLine(line, todayYear)
  if (deadline) {
    const overdueDays = diffCalendarDays(deadline, todayStr)
    if (overdueDays !== null && overdueDays >= 1) {
      return {
        status: "delayed",
        reason: `已超过截止日期（${deadline}），自动判定为「已延迟」`,
      }
    }
  }

  return applyDateAgingToStatus("not_started", recordDate, todayStr, "从个人记录中提取的待办项")
}

function cleanTodoTitle(raw: string): string {
  return raw
    .replace(/^[-*+]\s+\[[ xX/\-?!>]\]\s*/, "")
    .replace(/^\[\d{1,2}:\d{2}\]\s*/, "")
    .replace(
      /^(?:TODO|todo|待办|下一步|Action|行动项|待确认|待确定|进行中|已延迟|未完成)[:：]\s*/i,
      "",
    )
    .replace(/\*\*/g, "")
    .replace(/\[\[([^\]|]+)(?:\|([^\]]+))?\]\]/g, (_, target, alias) => alias || target)
    .trim()
}

function scorePersonalFilePriority(file: FlatMdFile): number {
  const lower = file.relPath.toLowerCase()
  let score = 0
  if (lower.includes("日报") || lower.includes("日迹") || lower.includes("daily")) score += 50
  if (lower.includes("随身相机")) score += 45
  if (lower.includes("todo") || lower.includes("待办") || lower.includes("计划")) score += 45
  if (extractDateFromText(file.name) || extractDateFromText(file.relPath)) score += 30
  return score
}

async function scanPersonalSourceDocs(
  projectPath: string,
  fileTree: FileNode[],
  maxFiles = 10,
): Promise<ScannedDoc[]> {
  const todayStr = getLocalTodayDateStr()
  const personalMd = flattenPersonalSourceFiles(fileTree, projectPath)
  const prioritized = [...personalMd]
    .filter((file) => {
      const pathDate = extractDateFromText(file.name) ?? extractDateFromText(file.relPath)
      if (!pathDate) return true
      const age = diffCalendarDays(pathDate, todayStr)
      return age === null || age <= AUTO_SCAN_LOOKBACK_DAYS
    })
    .sort((a, b) => {
      const dateA = extractDateFromText(a.name) ?? extractDateFromText(a.relPath) ?? ""
      const dateB = extractDateFromText(b.name) ?? extractDateFromText(b.relPath) ?? ""
      if (dateA !== dateB) return dateB.localeCompare(dateA)
      const diff = scorePersonalFilePriority(b) - scorePersonalFilePriority(a)
      if (diff !== 0) return diff
      return b.name.localeCompare(a.name, "zh-CN")
    })
    .slice(0, maxFiles)

  const settled = await Promise.allSettled(
    prioritized.map(async (file): Promise<ScannedDoc> => {
      const content = await readFile(file.path)
      const recordDate = extractDocRecordDate(file, content)
      return { file, content, recordDate }
    }),
  )

  return settled
    .filter((r): r is PromiseFulfilledResult<ScannedDoc> => r.status === "fulfilled")
    .map((r) => r.value)
    .filter((doc) => {
      if (!doc.recordDate) return true
      const age = diffCalendarDays(doc.recordDate, todayStr)
      return age === null || age <= AUTO_SCAN_LOOKBACK_DAYS
    })
}

function inferCrossDocStatus(
  title: string,
  currentStatus: TodoStatus,
  docs: ScannedDoc[],
  todayStr: string,
): {
  status: TodoStatus
  evidence?: string
  sourcePath?: string
  sourceLabel?: string
  recordDate?: string
} {
  const key = normalizeTaskKey(title)
  if (key.length < 3) return { status: currentStatus }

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

      const cb = line.match(/^[-*+]\s+\[([ xX/\-?!>])\]/)
      const detected = detectStatusFromLine(line, {
        checkboxMark: cb?.[1],
        recordDate: doc.recordDate,
        todayStr,
      })
      if (detected.status !== "not_started") {
        const label = doc.file.name.replace(/\.md$/i, "")
        return {
          status: detected.status,
          evidence: `依据《${label}》刷新为「${TODO_STATUS_META[detected.status].label}」`,
          sourcePath: doc.file.path,
          sourceLabel: label,
          recordDate: doc.recordDate,
        }
      }
    }
  }
  return { status: currentStatus }
}

const PERSIST_REL = ".llm-wiki/today-todos.json"
const SUPPRESSIONS_REL = ".llm-wiki/todo-suppressions.json"
const MAX_SUPPRESSIONS = 500

export type TodoSuppressionReason = "completed" | "ignored" | "deleted" | "rejected_suggestion"

export interface TodoSuppressionEntry {
  key: string
  title: string
  reason: TodoSuppressionReason
  createdAt: number
}

export function isTerminalTodoStatus(status: TodoStatus | string | undefined): boolean {
  return status === "completed" || status === "closed_unnecessary"
}

function sanitizePersistedItem(raw: unknown, projectPath: string): SmartTodoItem | null {
  if (!raw || typeof raw !== "object") return null
  const candidate = raw as Partial<SmartTodoItem>
  if (typeof candidate.title !== "string" || candidate.title.trim().length < 2) return null
  const status: TodoStatus =
    candidate.status && TODO_STATUS_SET.has(candidate.status)
      ? candidate.status
      : normalizeLlmStatus(String(candidate.status ?? ""))
  const item: SmartTodoItem = {
    id: typeof candidate.id === "string" && candidate.id ? candidate.id : `todo-${normalizeTaskKey(candidate.title)}`,
    title: candidate.title.trim(),
    status,
    evidence: typeof candidate.evidence === "string" ? candidate.evidence : undefined,
    sourcePath: typeof candidate.sourcePath === "string" ? candidate.sourcePath : undefined,
    sourceLabel: typeof candidate.sourceLabel === "string" ? candidate.sourceLabel : undefined,
    recordDate: typeof candidate.recordDate === "string" ? candidate.recordDate : undefined,
    origin:
      candidate.origin === "manual" ||
      candidate.origin === "mobile-manual" ||
      candidate.origin === "mobile-ai" ||
      candidate.origin === "kb-ai" ||
      candidate.origin === "kb-rule" ||
      candidate.origin === "review"
        ? candidate.origin
        : "kb-rule",
    updatedAt: typeof candidate.updatedAt === "number" ? candidate.updatedAt : Date.now(),
    deleted: Boolean(candidate.deleted),
  }
  if (!isValidPersonalTodo(item, projectPath)) return null
  return item
}

export async function loadPersistedTodos(projectPath: string): Promise<SmartTodoItem[]> {
  try {
    const raw = await readFile(`${normalizePath(projectPath).replace(/\/$/, "")}/${PERSIST_REL}`)
    const parsed = JSON.parse(raw) as unknown
    if (!Array.isArray(parsed)) return []
    const cleaned = parsed
      .map((entry) => sanitizePersistedItem(entry, projectPath))
      .filter((x): x is SmartTodoItem => x !== null)
    const deduped = pruneTodoList(cleaned)
    // Automatically clean up legacy log.md / wiki / KB-maintenance & duplicate items persisted on disk
    if (deduped.length !== parsed.length) {
      await savePersistedTodos(projectPath, deduped)
    }
    return deduped
  } catch {
    return []
  }
}

export async function loadTodoSuppressions(
  projectPath: string,
): Promise<TodoSuppressionEntry[]> {
  try {
    const raw = await readFile(
      `${normalizePath(projectPath).replace(/\/$/, "")}/${SUPPRESSIONS_REL}`,
    )
    const parsed = JSON.parse(raw) as unknown
    if (!Array.isArray(parsed)) return []
    return parsed.filter(
      (x): x is TodoSuppressionEntry =>
        Boolean(
          x &&
            typeof x === "object" &&
            typeof (x as TodoSuppressionEntry).title === "string" &&
            (x as TodoSuppressionEntry).title.trim().length >= 2,
        ),
    )
  } catch {
    return []
  }
}

export async function recordTodoSuppressions(
  projectPath: string,
  additions: Array<{ title: string; reason: TodoSuppressionReason }>,
): Promise<TodoSuppressionEntry[]> {
  const valid = additions
    .map((a) => ({ title: (a.title ?? "").trim(), reason: a.reason }))
    .filter((a) => a.title.length >= 2)
  if (valid.length === 0) return loadTodoSuppressions(projectPath)
  const existing = await loadTodoSuppressions(projectPath)
  const now = Date.now()
  const byKey = new Map<string, TodoSuppressionEntry>()
  for (const item of existing) {
    const k = item.key || normalizeTaskKey(item.title)
    if (!k) continue
    byKey.set(k, { ...item, key: k })
  }
  let changed = false
  for (const add of valid) {
    const k = normalizeTaskKey(add.title)
    if (!k) continue
    const prev = byKey.get(k)
    if (!prev) {
      byKey.set(k, { key: k, title: add.title, reason: add.reason, createdAt: now })
      changed = true
    } else if (prev.reason !== add.reason) {
      byKey.set(k, { ...prev, reason: add.reason, createdAt: Math.max(prev.createdAt, now) })
      changed = true
    }
  }
  const merged = [...byKey.values()]
    .sort((a, b) => b.createdAt - a.createdAt)
    .slice(0, MAX_SUPPRESSIONS)
  if (changed) {
    try {
      await writeFile(
        `${normalizePath(projectPath).replace(/\/$/, "")}/${SUPPRESSIONS_REL}`,
        JSON.stringify(merged, null, 2),
      )
    } catch {
      // non-fatal
    }
  }
  return merged
}

export function isTitleSuppressed(
  candidateTitle: string,
  suppressions: TodoSuppressionEntry[],
): boolean {
  const clean = (candidateTitle ?? "").trim()
  if (!clean) return true
  for (const entry of suppressions) {
    if (areTodoTitlesDuplicate(clean, entry.title)) {
      return true
    }
  }
  return false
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
    const terminalSuppressions: Array<{ title: string; reason: TodoSuppressionReason }> = []
    for (const it of items) {
      if (it.deleted) {
        terminalSuppressions.push({ title: it.title, reason: "deleted" })
      } else if (it.status === "completed") {
        terminalSuppressions.push({ title: it.title, reason: "completed" })
      } else if (it.status === "closed_unnecessary") {
        terminalSuppressions.push({ title: it.title, reason: "ignored" })
      }
    }
    if (terminalSuppressions.length > 0) {
      await recordTodoSuppressions(projectPath, terminalSuppressions)
    }
  } catch {
    // non-fatal
  }
}

export async function refreshTodosFromKnowledgeBase(params: {
  projectPath: string
  fileTree: FileNode[]
  existingTodos: SmartTodoItem[]
}): Promise<SmartTodoItem[]> {
  const { projectPath, fileTree, existingTodos } = params
  const [docs, suppressions] = await Promise.all([
    scanPersonalSourceDocs(projectPath, fileTree, 10),
    loadTodoSuppressions(projectPath),
  ])
  const now = Date.now()
  const todayStr = getLocalTodayDateStr()
  const byKey = new Map<string, SmartTodoItem>()

  // 1. Preserve valid personal todos (purging any legacy wiki/log/KB-maintenance items)
  //    and refresh status against latest raw/sources/** records + calendar date
  for (const item of existingTodos) {
    if (!isValidPersonalTodo(item, projectPath)) continue
    const key = normalizeTaskKey(item.title)
    if (!key) continue

    // Terminal-state immutability: never resurrect completed, ignored, or deleted todos
    if (item.deleted || isTerminalTodoStatus(item.status)) {
      byKey.set(key, item)
      continue
    }

    if (item.origin === "manual" || item.origin === "kb-ai" || item.origin === "mobile-manual" || item.origin === "mobile-ai") {
      const refreshed = inferCrossDocStatus(item.title, item.status, docs, todayStr)
      const aged = applyDateAgingToStatus(
        refreshed.status,
        refreshed.recordDate ?? item.recordDate,
        todayStr,
        refreshed.evidence ?? item.evidence ?? "",
        item.origin,
      )
      byKey.set(key, {
        ...item,
        status: aged.status,
        evidence: aged.reason || item.evidence,
        sourcePath: refreshed.sourcePath ?? item.sourcePath,
        sourceLabel: refreshed.sourceLabel ?? item.sourceLabel,
        recordDate: refreshed.recordDate ?? item.recordDate,
        updatedAt: now,
      })
    } else {
      const aged = applyDateAgingToStatus(
        item.status,
        item.recordDate,
        todayStr,
        item.evidence ?? "",
        item.origin,
      )
      byKey.set(key, {
        ...item,
        status: aged.status,
        evidence: aged.reason || item.evidence,
      })
    }
  }

  // 2. Scan recent personal daily/todo logs (explicit todo sections only)
  for (const doc of docs) {
    const label = doc.file.name.replace(/\.md$/i, "")
    const isDaily = /日报|日迹|随身相机|daily|^20\d{2}[-_]?\d{2}[-_]?\d{2}/i.test(doc.file.relPath)
    const candidateLines = extractExplicitTodoLines(doc.content, isDaily)
    for (const rawLine of candidateLines) {
      const line = rawLine.trim()
      if (!line || line.length < 4) continue

      const cbMatch = line.match(/^[-*+]\s+\[([ xX/\-?!>])\]\s+(.+)$/)
      const cueMatch =
        !cbMatch &&
        /^(?:[-*+]\s+)?(?:TODO|待办|行动项)[:：]\s*(.+)$/i.test(line)

      if (!cbMatch && !cueMatch) continue

      const title = cleanTodoTitle(cbMatch ? cbMatch[2] : line)
      if (!isActionableTodoTitle(title) || isKbMaintenanceText(line)) continue

      const key = normalizeTaskKey(title)
      if (!key) continue

      const detected = detectStatusFromLine(line, {
        checkboxMark: cbMatch?.[1],
        recordDate: doc.recordDate,
        todayStr,
      })
      const dupMatch = findDuplicateTodoEntry(byKey, title)
      const prev = dupMatch?.item
      const targetKey = dupMatch?.key ?? key
      if (prev && (prev.deleted || isTerminalTodoStatus(prev.status))) continue
      if (!prev) {
        if (isTitleSuppressed(title, suppressions)) continue
        byKey.set(key, {
          id: `kb-${key}`,
          title,
          status: detected.status,
          evidence: `${detected.reason}（来源：${label}）`,
          sourcePath: doc.file.path,
          sourceLabel: label,
          recordDate: doc.recordDate,
          origin: "kb-rule",
          updatedAt: now,
        })
      } else if (prev.origin !== "manual" && prev.origin !== "mobile-manual" && prev.status !== detected.status) {
        byKey.set(targetKey, {
          ...prev,
          status: detected.status,
          evidence: `依据《${label}》更新为「${TODO_STATUS_META[detected.status].label}」`,
          sourcePath: doc.file.path,
          sourceLabel: label,
          recordDate: doc.recordDate ?? prev.recordDate,
          updatedAt: now,
        })
      }
    }
  }

  return pruneTodoList([...byKey.values()])
}

function pruneTodoList(items: SmartTodoItem[]): SmartTodoItem[] {
  const now = Date.now()
  const NINETY_DAYS = 90 * 86_400_000
  const tombstones = items.filter((it) => it.deleted && now - it.updatedAt <= NINETY_DAYS).slice(0, 120)
  const visible = sortTodosByRelevance(items.filter((it) => !it.deleted))
  const out: SmartTodoItem[] = []
  let activeAutoCount = 0
  for (const item of visible) {
    const isManual = item.origin === "manual" || item.origin === "mobile-manual"
    const isTerminal = item.status === "completed" || item.status === "closed_unnecessary"
    // Collapse near-duplicate AI/auto todos (e.g. paraphrased verbs for the same underlying issue)
    if (!isManual && out.some((kept) => areTodoTitlesDuplicate(item.title, kept.title))) {
      continue
    }
    if (!isManual && !isTerminal) {
      if (activeAutoCount >= MAX_ACTIVE_AUTO_TODOS) continue
      activeAutoCount += 1
    }
    out.push(item)
    if (out.length >= MAX_TOTAL_TODOS) break
  }
  return [...out, ...tombstones]
}

export function getVisibleTodos(items: SmartTodoItem[]): SmartTodoItem[] {
  return items.filter((it) => !it.deleted)
}

export function markTodoDeleted(items: SmartTodoItem[], id: string): SmartTodoItem[] {
  const now = Date.now()
  return items.map((it) => (it.id === id ? { ...it, deleted: true, updatedAt: now } : it))
}

/**
 * FDE feedback loop: when the user deletes an AI-inferred todo, record a concise
 * negative rule in `.llm-wiki/feedback-rules.md` so future inferences avoid repeating it.
 */
export async function recordTodoFeedbackRejection(
  projectPath: string,
  item: SmartTodoItem | undefined,
): Promise<void> {
  if (!item) return
  if (item.origin !== "kb-ai" && item.origin !== "mobile-ai") return
  const cleanTitle = item.title.replace(/\s+/g, " ").trim()
  if (cleanTitle.length < 4) return
  try {
    await appendFeedbackRule(
      projectPath,
      `避免再次推荐或拆分为重复待办（用户已手动删除）: ${cleanTitle}`,
    )
  } catch {
    // non-fatal feedback write
  }
}

export function toggleTodoCompleted(items: SmartTodoItem[], id: string): SmartTodoItem[] {
  const now = Date.now()
  return items.map((it) => {
    if (it.id !== id) return it
    const nextStatus: TodoStatus = it.status === "completed" ? "in_progress" : "completed"
    return {
      ...it,
      status: nextStatus,
      evidence: nextStatus === "completed" ? "已一键勾选完成" : "已重新打开为进行中",
      updatedAt: now,
    }
  })
}

export function purgeAutoTodos(items: SmartTodoItem[]): SmartTodoItem[] {
  return items.filter((it) => it.origin === "manual" || it.origin === "mobile-manual")
}

function normalizeLlmStatus(raw: string): TodoStatus {
  const s = (raw || "").trim().toLowerCase()
  if (s === "completed" || s.includes("已完成") || s === "done") return "completed"
  if (s === "in_progress" || s.includes("进行中") || s.includes("推进")) return "in_progress"
  if (
    s === "delayed" ||
    s.includes("已延迟") ||
    s.includes("延迟") ||
    s.includes("延期") ||
    s.includes("逾期") ||
    s.includes("推迟") ||
    s === "overdue"
  ) {
    return "delayed"
  }
  if (
    s === "incomplete" ||
    s.includes("未完成") ||
    s.includes("未闭环") ||
    s.includes("遗留") ||
    s === "unfinished"
  ) {
    return "incomplete"
  }
  if (s === "pending_confirm" || s.includes("待确定") || s.includes("待确认")) {
    return "pending_confirm"
  }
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

async function scanRecentWikiContextDocs(
  projectPath: string,
  fileTree: FileNode[],
  maxFiles = 4,
): Promise<ScannedDoc[]> {
  const wikiFiles = flattenRecentWikiContextFiles(fileTree, projectPath)
  if (wikiFiles.length === 0) return []
  const prioritized = [...wikiFiles]
    .sort((a, b) => {
      const dateA = extractDateFromText(a.name) ?? extractDateFromText(a.relPath) ?? ""
      const dateB = extractDateFromText(b.name) ?? extractDateFromText(b.relPath) ?? ""
      if (dateA !== dateB) return dateB.localeCompare(dateA)
      const prio = (f: FlatMdFile) => {
        const l = f.relPath.toLowerCase()
        if (l.includes("/timeline/")) return 30
        if (l.includes("/topics/")) return 20
        if (l.includes("/entities/")) return 15
        return 10
      }
      const d = prio(b) - prio(a)
      if (d !== 0) return d
      return b.name.localeCompare(a.name, "zh-CN")
    })
    .slice(0, maxFiles)

  const settled = await Promise.allSettled(
    prioritized.map(async (file): Promise<ScannedDoc> => {
      const content = await readFile(file.path)
      const recordDate = extractDocRecordDate(file, content)
      return { file, content, recordDate }
    }),
  )
  return settled
    .filter((r): r is PromiseFulfilledResult<ScannedDoc> => r.status === "fulfilled")
    .map((r) => r.value)
}

export async function inferTodosWithLlm(params: {
  projectPath: string
  fileTree: FileNode[]
  llmConfig: LlmConfig
  existingTodos: SmartTodoItem[]
}): Promise<SmartTodoItem[]> {
  const { projectPath, fileTree, llmConfig, existingTodos } = params
  const validExisting = existingTodos.filter((item) => isValidPersonalTodo(item, projectPath))
  const visibleExisting = validExisting.filter((item) => !item.deleted)
  const [docs, wikiDocs] = await Promise.all([
    scanPersonalSourceDocs(projectPath, fileTree, 7),
    scanRecentWikiContextDocs(projectPath, fileTree, 4),
  ])
  if (docs.length === 0 && wikiDocs.length === 0) {
    return validExisting
  }

  const contextBlocks = docs
    .map((d) => {
      const snippet = stripRawDumpSections(stripFrontmatter(d.content)).slice(0, 1200)
      const dateTag = d.recordDate ? `（记录日期：${d.recordDate}）` : ""
      return `### 个人记录：${d.file.relPath}${dateTag}\n${snippet}`
    })
    .join("\n\n")

  const wikiContextBlocks = wikiDocs
    .map((d) => {
      const snippet = stripFrontmatter(d.content).slice(0, 650)
      const dateTag = d.recordDate ? `（更新日期：${d.recordDate}）` : ""
      return `### 知识背景：${d.file.relPath}${dateTag}\n${snippet}`
    })
    .join("\n\n")

  const existingSummary = visibleExisting
    .slice(0, 20)
    .map(
      (t) =>
        `- id=${t.id} | status=${t.status}（${TODO_STATUS_META[t.status].label}） | date=${t.recordDate ?? "未知"} | title=${t.title}${t.evidence ? ` | note=${t.evidence}` : ""}`,
    )
    .join("\n")

  const [ontology, feedbackRules, suppressions] = await Promise.all([
    loadProjectOntology(projectPath).catch(() => null),
    loadFeedbackRules(projectPath).catch(() => []),
    loadTodoSuppressions(projectPath).catch(() => []),
  ])
  const aliasLines = ontology
    ? Object.entries(ontology.aliases)
        .slice(0, 30)
        .map(([alias, canonical]) => `- "${alias}" 统一归并为 "${canonical}"`)
        .join("\n")
    : ""
  const feedbackLines = feedbackRules
    .slice(-15)
    .map((rule) => `- ${rule}`)
    .join("\n")

  const todayStr = getLocalTodayDateStr()
  const prompt = [
    `今天是 ${todayStr}。请作为姚福景的【动态待办演化引擎】，阅读下方最新个人记录与近期知识背景，结合当前日期与时间推移，完成两件事：`,
    `A. 自动刷新【当前已有待办】的状态与进展（无需用户手动改状态）：如果最新记录/知识表明某条已有待办已经完成、正在推进、已延迟/逾期、往日未完成、需要待确认或已取消非必要，请在 statusUpdates 中给出它的 id、新 status 和简短 evidence。`,
    `B. 发现真正新出现的【本人（姚福景）】工作或生活待办，放入 newTodos（宁缺毋滥，不要重复已有待办）。`,
    `严格规则（必须遵守）：`,
    `1. 严控数量防堆积：活跃待办总数尽量控制在 5 条以内！如果已有待办超过 3 天未再提及、已被新事项取代或不再紧迫，请主动在 statusUpdates 中将其流转为 closed_unnecessary（已结束（非必要））。newTodos 最多输出 4 条最相关事项，每条标题 6~24 字、动词开头、具体可执行。`,
    `2. 严禁凑数与泛化：绝不要把群聊闲聊、新闻资讯、阅读笔记、他人负责的事务或模糊感想列为待办；没有新待办则 newTodos 返回 []。`,
    `3. 严禁生成任何知识库/Wiki整理、回链、立实体页、二次摄入、抓取滞后、快照校验、审阅队列或图谱治理类任务（知识背景仅用于判断个人真实事项的进展与状态）。`,
    `4. 状态必须严格从以下 7 种英文枚举中选其一：`,
    `- in_progress（进行中）：正在推进或持续处理中`,
    `- delayed（已延迟）：已过截止时间、明确推迟/延期/受阻，或较早往日（3 天及以上）仍未闭环`,
    `- incomplete（未完成）：近期往日（昨日/前日）记录中提及但尚未闭环`,
    `- not_started（未开始）：今日新增或尚未启动`,
    `- pending_confirm（待确定）：尚需确认、讨论、评估或等待他人回复`,
    `- completed（已完成）：最新记录已明确表明完成、解决、提交或闭环`,
    `- closed_unnecessary（已结束（非必要））：已取消、放弃、过期无需再做或明确非必要`,
    `请仅输出一个合法的 JSON 对象（不要使用 markdown 代码块或多余文字），格式如下：`,
    `{"statusUpdates":[{"id":"已有待办id","status":"completed","title":"可选更精炼标题","evidence":"依据最新记录判断的简短理由"}],"newTodos":[{"title":"新增待办内容","status":"in_progress","evidence":"一句简短判断依据","sourceRelPath":"raw/sources/...（可选）"}]}`,
    aliasLines ? `\n## 本体实体别名归一化规则（同一实体禁止重复生成多条待办）\n${aliasLines}` : "",
    feedbackLines ? `\n## 历史人工纠偏规则（必须遵守，避免重犯）\n${feedbackLines}` : "",
    existingSummary ? `\n## 当前已有个人待办（请自动检查其最新状态）\n${existingSummary}` : "",
    suppressions.length > 0
      ? `\n## 已完成、已忽略或已删除事项（严禁再次生成或复活）\n${suppressions.slice(0, 40).map((s) => `- ${s.title}`).join("\n")}`
      : "",
    contextBlocks ? `\n## 近 7 天个人记录\n${contextBlocks}` : "",
    wikiContextBlocks ? `\n## 近期知识库背景（仅用于辅助判断个人事项进展）\n${wikiContextBlocks}` : "",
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
            "你是姚福景的动态个人待办演化助理。你根据时间推移和最新个人知识内容，自动更新已有待办的7种状态并提炼真正需要本人办理的新待办。严禁生成任何知识库/Wiki整理、回链、实体页、二次摄入、抓取滞后或快照校验类任务。只输出严格合法的 JSON 对象。",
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
  let statusUpdates: Array<{
    id?: string
    status?: string
    title?: string
    evidence?: string
  }> = []
  let newTodoRows: Array<{
    title?: string
    status?: string
    evidence?: string
    sourceRelPath?: string
  }> = []

  const objStart = cleaned.indexOf("{")
  const objEnd = cleaned.lastIndexOf("}")
  const arrStart = cleaned.indexOf("[")
  const arrEnd = cleaned.lastIndexOf("]")

  if (objStart >= 0 && objEnd > objStart && (arrStart < 0 || objStart < arrStart)) {
    const parsedObj = JSON.parse(cleaned.slice(objStart, objEnd + 1)) as {
      statusUpdates?: typeof statusUpdates
      newTodos?: typeof newTodoRows
    }
    if (Array.isArray(parsedObj.statusUpdates)) statusUpdates = parsedObj.statusUpdates
    if (Array.isArray(parsedObj.newTodos)) newTodoRows = parsedObj.newTodos
  } else if (arrStart >= 0 && arrEnd > arrStart) {
    newTodoRows = JSON.parse(cleaned.slice(arrStart, arrEnd + 1)) as typeof newTodoRows
  } else {
    throw new Error("AI 未返回可解析的动态待办 JSON")
  }

  const now = Date.now()
  const normRoot = normalizePath(projectPath).replace(/\/$/, "")
  const docByRel = new Map(docs.map((d) => [normalizePath(d.file.relPath), d]))
  const mergedByKey = new Map<string, SmartTodoItem>()
  const keyById = new Map<string, string>()

  // 1. Preserve all valid existing items (including deleted tombstones) and index by id
  for (const item of validExisting) {
    const key = normalizeTaskKey(item.title)
    if (!key) continue
    mergedByKey.set(key, item)
    keyById.set(item.id, key)
  }

  // 2. Apply AI status & evidence evolution to existing items without requiring manual edits
  for (const upd of statusUpdates) {
    const id = (upd.id ?? "").trim()
    if (!id) continue
    const key = keyById.get(id)
    if (!key) continue
    const prev = mergedByKey.get(key)
    if (!prev || prev.deleted || isTerminalTodoStatus(prev.status)) continue

    const nextStatus = upd.status ? normalizeLlmStatus(upd.status) : prev.status
    const nextEvidence = (upd.evidence ?? "").trim()
    const rawNewTitle = (upd.title ?? "").trim()
    const nextTitle =
      rawNewTitle && isActionableTodoTitle(rawNewTitle) && prev.origin !== "manual" && prev.origin !== "mobile-manual"
        ? rawNewTitle
        : prev.title

    if (
      nextStatus !== prev.status ||
      (nextEvidence && nextEvidence !== prev.evidence) ||
      nextTitle !== prev.title
    ) {
      const aged = applyDateAgingToStatus(
        nextStatus,
        prev.recordDate,
        todayStr,
        nextEvidence || `AI 动态刷新为「${TODO_STATUS_META[nextStatus].label}」`,
      )
      mergedByKey.set(key, {
        ...prev,
        title: nextTitle,
        status: aged.status,
        evidence: aged.reason,
        updatedAt: now,
      })
    }
  }

  // 3. Add genuinely new personal todos (deduped against existing & tombstones)
  let aiAdded = 0
  for (const row of newTodoRows) {
    if (aiAdded >= 4) break
    const title = (row.title ?? "").trim()
    const evidence = (row.evidence ?? "").trim()
    if (!isActionableTodoTitle(title) || isKbMaintenanceText(evidence)) continue

    const rel = normalizePath((row.sourceRelPath ?? "").trim()).replace(/^\/+/, "")
    if (rel && !isAllowedPersonalSourcePath(rel)) {
      continue
    }

    const key = normalizeTaskKey(title)
    if (!key) continue
    const dupMatch = findDuplicateTodoEntry(mergedByKey, title)
    const existing = dupMatch?.item
    const targetKey = dupMatch?.key ?? key
    if (existing && (existing.deleted || isTerminalTodoStatus(existing.status))) continue
    if (!existing && isTitleSuppressed(title, suppressions)) continue

    const matchedDoc = rel ? docByRel.get(rel) : undefined
    const rawStatus = normalizeLlmStatus(row.status ?? "")
    const aged = applyDateAgingToStatus(
      rawStatus,
      matchedDoc?.recordDate ?? existing?.recordDate ?? todayStr,
      todayStr,
      evidence || `AI 动态识别为「${TODO_STATUS_META[rawStatus].label}」`,
    )

    if (existing) {
      // Update existing near-duplicate item's status & evidence in place instead of spawning a duplicate
      if (existing.status !== aged.status || (evidence && evidence !== existing.evidence)) {
        mergedByKey.set(targetKey, {
          ...existing,
          status: aged.status,
          evidence: aged.reason,
          updatedAt: now,
        })
      }
      continue
    }

    const sourcePath = matchedDoc
      ? matchedDoc.file.path
      : rel
        ? `${normRoot}/${rel}`
        : undefined
    const sourceLabel = matchedDoc
      ? matchedDoc.file.name.replace(/\.md$/i, "")
      : rel
        ? rel.split("/").pop()?.replace(/\.md$/i, "")
        : "知识库动态识别"

    mergedByKey.set(key, {
      id: `ai-${key}`,
      title,
      status: aged.status,
      evidence: aged.reason,
      sourcePath,
      sourceLabel,
      recordDate: matchedDoc?.recordDate ?? todayStr,
      origin: "kb-ai",
      updatedAt: now,
    })
    aiAdded += 1
  }

  return pruneTodoList([...mergedByKey.values()])
}
