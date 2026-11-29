import { useEffect, useMemo, useState, useCallback } from "react"
import {
  FileText,
  Calendar,
  CheckCircle2,
  Circle,
  Sparkles,
  Flame,
  ArrowUpRight,
  RefreshCw,
  MessageSquare,
  Network,
  Inbox,
  ShieldCheck,
  Clock,
  BookOpen,
  AlertCircle,
  Link2,
  Play,
} from "lucide-react"
import { useWikiStore } from "@/stores/wiki-store"
import { useReviewStore } from "@/stores/review-store"
import { readFile } from "@/commands/fs"
import {
  getAttentionReport,
  getAutoPilotStatus,
  getSagIndexStatus,
  runKnowledgeGovernance,
  type SagAttentionReport,
  type AutoPilotStatus,
  type SagIndexStatus,
} from "@/lib/sag-index"
import { getCloudSyncStatus, runCloudSyncNow, type CloudSyncStatus } from "@/lib/cloud-sync"
import { normalizePath } from "@/lib/path-utils"
import type { FileNode } from "@/types/wiki"

interface FlatFileItem {
  name: string
  path: string
  relPath: string
}

interface ParsedDailyBrief {
  title: string
  dateLabel: string
  highlights: string[]
  todos: { text: string; done: boolean }[]
  excerpt: string
}

function flattenFiles(nodes: FileNode[], projectRoot: string): FlatFileItem[] {
  const normRoot = normalizePath(projectRoot).replace(/\/$/, "")
  const out: FlatFileItem[] = []
  const walk = (list: FileNode[]) => {
    for (const node of list) {
      if (node.is_dir && node.children) {
        walk(node.children)
      } else if (!node.is_dir) {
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

function extractDateLabel(name: string): string {
  const m = name.match(/(\d{4}[-_./年]\d{1,2}[-_./月]\d{1,2})/)
  if (m) return m[1].replace(/[_./]/g, "-")
  return name.replace(/\.md$/i, "")
}

function parseDailyReportMarkdown(filename: string, rawContent: string): ParsedDailyBrief {
  const body = stripFrontmatter(rawContent)
  const lines = body.split(/\r?\n/)

  let title = filename.replace(/\.md$/i, "")
  const todos: { text: string; done: boolean }[] = []
  const highlights: string[] = []
  const paragraphs: string[] = []

  for (const rawLine of lines) {
    const line = rawLine.trim()
    if (!line) continue

    if (line.startsWith("# ") && title === filename.replace(/\.md$/i, "")) {
      title = line.replace(/^#\s+/, "").trim()
      continue
    }

    const todoMatch = line.match(/^[-*]\s+\[([ xX])\]\s+(.+)$/)
    if (todoMatch) {
      todos.push({
        done: todoMatch[1].toLowerCase() === "x",
        text: todoMatch[2].replace(/\*\*/g, "").trim(),
      })
      continue
    }

    if (/^[-*+]\s+/.test(line)) {
      const cleaned = line
        .replace(/^[-*+]\s+/, "")
        .replace(/\*\*/g, "")
        .replace(/\[\[([^\]|]+)(?:\|([^\]]+))?\]\]/g, (_, target, alias) => alias || target)
        .trim()
      if (cleaned.length > 4 && highlights.length < 6) {
        highlights.push(cleaned)
      }
      continue
    }

    if (!line.startsWith("#") && !line.startsWith("```") && !line.startsWith(">")) {
      const cleaned = line
        .replace(/\*\*/g, "")
        .replace(/\[\[([^\]|]+)(?:\|([^\]]+))?\]\]/g, (_, target, alias) => alias || target)
        .trim()
      if (cleaned.length > 8 && paragraphs.length < 3) {
        paragraphs.push(cleaned)
      }
    }
  }

  return {
    title,
    dateLabel: extractDateLabel(filename),
    highlights,
    todos: todos.slice(0, 8),
    excerpt: paragraphs.join(" ").slice(0, 220),
  }
}

function getGreeting(): string {
  const hour = new Date().getHours()
  if (hour < 6) return "夜深了"
  if (hour < 11) return "早安"
  if (hour < 14) return "午安"
  if (hour < 18) return "下午好"
  return "晚上好"
}

function formatTodayDate(): string {
  const now = new Date()
  const weekdays = ["星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六"]
  return `${now.getFullYear()}年${now.getMonth() + 1}月${now.getDate()}日 · ${weekdays[now.getDay()]}`
}

export function TodayWorkbench() {
  const project = useWikiStore((s) => s.project)
  const fileTree = useWikiStore((s) => s.fileTree)
  const dataVersion = useWikiStore((s) => s.dataVersion)
  const setActiveView = useWikiStore((s) => s.setActiveView)
  const setPendingSearchQuery = useWikiStore((s) => s.setPendingSearchQuery)
  const openPathInPreview = useWikiStore((s) => s.openPathInPreview)
  const bumpDataVersion = useWikiStore((s) => s.bumpDataVersion)

  const reviewItems = useReviewStore((s) => s.items)
  const pendingReviews = useMemo(
    () => reviewItems.filter((item) => !item.resolved),
    [reviewItems],
  )

  const [latestDailyBrief, setLatestDailyBrief] = useState<ParsedDailyBrief | null>(null)
  const [dailyLoading, setDailyLoading] = useState(false)
  const [attentionReport, setAttentionReport] = useState<SagAttentionReport | null>(null)
  const [autoPilot, setAutoPilot] = useState<AutoPilotStatus | null>(null)
  const [sagStatus, setSagStatus] = useState<SagIndexStatus | null>(null)
  const [cloudStatus, setCloudStatus] = useState<CloudSyncStatus | null>(null)
  const [runningGovernance, setRunningGovernance] = useState(false)
  const [syncingCloud, setSyncingCloud] = useState(false)
  const [feedbackMsg, setFeedbackMsg] = useState<string | null>(null)

  const allFiles = useMemo(
    () => (project ? flattenFiles(fileTree, project.path) : []),
    [fileTree, project],
  )

  // Discover daily reports (prefer raw/sources/日迹日报 or any daily/日报 folder)
  const dailyReportFiles = useMemo(() => {
    const mdFiles = allFiles.filter((f) => f.name.toLowerCase().endsWith(".md"))
    const dailyMatches = mdFiles.filter((f) => {
      const lower = f.relPath.toLowerCase()
      return (
        lower.includes("日迹日报") ||
        lower.includes("日报") ||
        lower.includes("/daily/") ||
        lower.startsWith("raw/sources/daily")
      )
    })
    const candidates =
      dailyMatches.length > 0
        ? dailyMatches
        : mdFiles.filter((f) => f.relPath.toLowerCase().startsWith("raw/sources/"))

    return [...candidates].sort((a, b) => b.name.localeCompare(a.name, "zh-CN"))
  }, [allFiles])

  const latestDailyFile = dailyReportFiles[0] ?? null

  // Wiki files fallback for recently active list
  const wikiFiles = useMemo(() => {
    return allFiles.filter(
      (f) =>
        f.relPath.toLowerCase().startsWith("wiki/") &&
        f.name.toLowerCase().endsWith(".md") &&
        f.name.toLowerCase() !== "index.md" &&
        f.name.toLowerCase() !== "log.md",
    )
  }, [allFiles])

  // Load latest daily report content
  useEffect(() => {
    let cancelled = false
    if (!latestDailyFile) {
      setLatestDailyBrief(null)
      setDailyLoading(false)
      return
    }
    setDailyLoading(true)
    readFile(latestDailyFile.path)
      .then((content) => {
        if (cancelled) return
        setLatestDailyBrief(parseDailyReportMarkdown(latestDailyFile.name, content))
      })
      .catch(() => {
        if (!cancelled) setLatestDailyBrief(null)
      })
      .finally(() => {
        if (!cancelled) setDailyLoading(false)
      })
    return () => {
      cancelled = true
    }
  }, [latestDailyFile, dataVersion])

  // Load SAG attention governance, Auto-Pilot, index stats, and cloud sync status
  const loadDashboardMetrics = useCallback(async () => {
    if (!project?.path) return
    const [attRes, apRes, idxRes, csRes] = await Promise.allSettled([
      getAttentionReport(project.path),
      getAutoPilotStatus(project.path),
      getSagIndexStatus(project.path),
      getCloudSyncStatus(project.path),
    ])
    if (attRes.status === "fulfilled") setAttentionReport(attRes.value)
    if (apRes.status === "fulfilled") setAutoPilot(apRes.value)
    if (idxRes.status === "fulfilled") setSagStatus(idxRes.value)
    if (csRes.status === "fulfilled") setCloudStatus(csRes.value)
  }, [project?.path])

  useEffect(() => {
    void loadDashboardMetrics()
  }, [loadDashboardMetrics, dataVersion])

  const showNotice = useCallback((msg: string) => {
    setFeedbackMsg(msg)
    setTimeout(() => setFeedbackMsg(null), 3500)
  }, [])

  const handleRunGovernance = async () => {
    if (!project?.path || runningGovernance) return
    setRunningGovernance(true)
    try {
      const res = await runKnowledgeGovernance(project.path)
      setAttentionReport(res.report)
      showNotice(
        `治理完成：新增 ${res.reviewsAdded} 项审阅，自动关联 ${res.linksAutoApplied} 条`,
      )
      bumpDataVersion()
      await loadDashboardMetrics()
    } catch (err) {
      showNotice(`运行治理失败：${String(err)}`)
    } finally {
      setRunningGovernance(false)
    }
  }

  const handleSyncCloudNow = async () => {
    if (!project?.path || syncingCloud) return
    if (!cloudStatus?.enabled) {
      setActiveView("settings")
      return
    }
    setSyncingCloud(true)
    try {
      const rep = await runCloudSyncNow(project.path)
      showNotice(
        rep.ok
          ? `云同步完成：新增 ${rep.downloaded} 份，更新 ${rep.updated} 份`
          : rep.message || "云同步失败",
      )
      bumpDataVersion()
      await loadDashboardMetrics()
    } catch (err) {
      showNotice(`云同步异常：${String(err)}`)
    } finally {
      setSyncingCloud(false)
    }
  }

  // Build recently active wiki pages (attention hot pages first, then fallback to wiki tree)
  const activeWikiList = useMemo(() => {
    if (!project) return []
    const root = normalizePath(project.path).replace(/\/$/, "")
    const seen = new Set<string>()
    const list: {
      path: string
      title: string
      subtitle: string
      heat?: number
      clicks?: number
    }[] = []

    if (attentionReport?.hotWikiPages?.length) {
      for (const page of attentionReport.hotWikiPages.slice(0, 6)) {
        const norm = normalizePath(page.path)
        const abs =
          norm.startsWith("/") || /^[a-zA-Z]:\//.test(norm)
            ? norm
            : `${root}/${norm.replace(/^\//, "")}`
        seen.add(abs)
        list.push({
          path: abs,
          title: page.title || norm.split("/").pop()?.replace(/\.md$/i, "") || norm,
          subtitle: norm.replace(`${root}/`, ""),
          heat: page.heat,
          clicks: page.clickCount,
        })
      }
    }

    if (list.length < 7) {
      for (const wf of wikiFiles) {
        if (list.length >= 7) break
        const norm = normalizePath(wf.path)
        if (seen.has(norm)) continue
        seen.add(norm)
        list.push({
          path: wf.path,
          title: wf.name.replace(/\.md$/i, ""),
          subtitle: wf.relPath,
        })
      }
    }
    return list
  }, [project, attentionReport, wikiFiles])

  const openSearchWithTerm = (term: string) => {
    setPendingSearchQuery(term)
    setActiveView("search")
  }

  return (
    <div className="h-full overflow-y-auto bg-background">
      <div className="mx-auto flex max-w-6xl flex-col gap-5 px-6 py-6">
        {/* Top Greeting & Quick Action Header */}
        <div className="flex flex-wrap items-end justify-between gap-4">
          <div>
            <div className="flex items-center gap-2 text-xs font-medium text-muted-foreground">
              <Calendar className="h-3.5 w-3.5 text-primary" />
              <span>{formatTodayDate()}</span>
              {project?.name && (
                <>
                  <span>·</span>
                  <span className="rounded-md bg-muted px-1.5 py-0.5 text-[11px] text-foreground/80">
                    {project.name}
                  </span>
                </>
              )}
            </div>
            <h1 className="mt-1.5 text-2xl font-semibold tracking-tight text-foreground">
              {getGreeting()}，欢迎回到今日工作台
            </h1>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {feedbackMsg && (
              <span className="rounded-lg bg-emerald-500/10 px-2.5 py-1.5 text-xs font-medium text-emerald-700 dark:text-emerald-400">
                {feedbackMsg}
              </span>
            )}
            <button
              type="button"
              onClick={() => setActiveView("chat")}
              className="flex items-center gap-1.5 rounded-xl bg-primary px-3.5 py-2 text-xs font-medium text-primary-foreground shadow-xs transition-opacity hover:opacity-92"
            >
              <MessageSquare className="h-3.5 w-3.5" />
              <span>向 AI 提问</span>
            </button>
            <button
              type="button"
              onClick={() => setActiveView("wiki")}
              className="flex items-center gap-1.5 rounded-xl border border-border bg-card px-3 py-2 text-xs font-medium text-foreground/85 transition-colors hover:border-primary/40 hover:text-primary"
            >
              <BookOpen className="h-3.5 w-3.5" />
              <span>浏览知识库</span>
            </button>
            <button
              type="button"
              onClick={handleSyncCloudNow}
              disabled={syncingCloud}
              className="flex items-center gap-1.5 rounded-xl border border-border bg-card px-3 py-2 text-xs font-medium text-foreground/85 transition-colors hover:border-primary/40 hover:text-primary disabled:opacity-50"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${syncingCloud ? "animate-spin" : ""}`} />
              <span>{cloudStatus?.enabled ? "同步日报" : "云同步设置"}</span>
            </button>
          </div>
        </div>

        {/* Compact KPI Strip */}
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
          <button
            type="button"
            onClick={() => setActiveView("wiki")}
            className="flex items-center justify-between rounded-2xl border border-border/80 bg-card px-4 py-3 text-left transition-all hover:border-primary/35 hover:shadow-xs"
          >
            <div>
              <div className="text-[11px] font-medium text-muted-foreground">Wiki 页面</div>
              <div className="mt-0.5 text-xl font-semibold text-foreground">
                {sagStatus?.wikiCount ?? wikiFiles.length}
              </div>
            </div>
            <div className="flex h-8 w-8 items-center justify-center rounded-xl bg-primary/8 text-primary">
              <FileText className="h-4 w-4" />
            </div>
          </button>

          <button
            type="button"
            onClick={() => setActiveView("sources")}
            className="flex items-center justify-between rounded-2xl border border-border/80 bg-card px-4 py-3 text-left transition-all hover:border-primary/35 hover:shadow-xs"
          >
            <div>
              <div className="text-[11px] font-medium text-muted-foreground">已接入资料/日报</div>
              <div className="mt-0.5 text-xl font-semibold text-foreground">
                {sagStatus?.sourceCount ?? dailyReportFiles.length}
              </div>
            </div>
            <div className="flex h-8 w-8 items-center justify-center rounded-xl bg-emerald-500/10 text-emerald-600 dark:text-emerald-400">
              <Inbox className="h-4 w-4" />
            </div>
          </button>

          <button
            type="button"
            onClick={() => setActiveView("review")}
            className="flex items-center justify-between rounded-2xl border border-border/80 bg-card px-4 py-3 text-left transition-all hover:border-primary/35 hover:shadow-xs"
          >
            <div>
              <div className="text-[11px] font-medium text-muted-foreground">待审核事项</div>
              <div className="mt-0.5 text-xl font-semibold text-foreground">
                {pendingReviews.length}
              </div>
            </div>
            <div className="flex h-8 w-8 items-center justify-center rounded-xl bg-amber-500/10 text-amber-600 dark:text-amber-400">
              <AlertCircle className="h-4 w-4" />
            </div>
          </button>

          <button
            type="button"
            onClick={() => setActiveView("lint")}
            className="flex items-center justify-between rounded-2xl border border-border/80 bg-card px-4 py-3 text-left transition-all hover:border-primary/35 hover:shadow-xs"
          >
            <div>
              <div className="text-[11px] font-medium text-muted-foreground">累计检索关注</div>
              <div className="mt-0.5 text-xl font-semibold text-foreground">
                {attentionReport?.totalQueries ?? 0}
              </div>
            </div>
            <div className="flex h-8 w-8 items-center justify-center rounded-xl bg-indigo-500/10 text-primary">
              <Sparkles className="h-4 w-4" />
            </div>
          </button>
        </div>

        {/* Main 2-Column Workbench */}
        <div className="grid grid-cols-1 gap-5 lg:grid-cols-12">
          {/* LEFT COLUMN: Latest Mobile Daily Report Summary + Todos & Timeline */}
          <div className="flex flex-col gap-5 lg:col-span-7">
            {/* Card 1: Latest Mobile Daily Report Summary */}
            <section className="rounded-2xl border border-border/80 bg-card p-5 shadow-[0_1px_2px_rgba(0,0,0,0.02)]">
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-primary/10 text-primary">
                    <Inbox className="h-4 w-4" />
                  </span>
                  <div>
                    <h2 className="text-sm font-semibold text-foreground">最新手机日报摘要</h2>
                    <p className="text-[11px] text-muted-foreground">
                      自动读取自手机端同步的日迹日报（raw/sources/日迹日报）
                    </p>
                  </div>
                </div>
                <div className="flex items-center gap-1.5">
                  {latestDailyFile && (
                    <button
                      type="button"
                      onClick={() => openPathInPreview(latestDailyFile.path)}
                      className="flex items-center gap-1 rounded-lg bg-primary/8 px-2.5 py-1 text-xs font-medium text-primary transition-colors hover:bg-primary/15"
                    >
                      <span>查看全文</span>
                      <ArrowUpRight className="h-3.5 w-3.5" />
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => setActiveView("sources")}
                    className="rounded-lg px-2 py-1 text-xs text-muted-foreground transition-colors hover:bg-muted hover:text-foreground"
                  >
                    全部日报
                  </button>
                </div>
              </div>

              <div className="mt-4">
                {dailyLoading ? (
                  <div className="py-6 text-center text-xs text-muted-foreground">
                    正在读取最新日报...
                  </div>
                ) : latestDailyBrief && latestDailyFile ? (
                  <div className="rounded-xl border border-border/70 bg-background/70 p-4">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <h3 className="text-sm font-semibold text-foreground">
                        {latestDailyBrief.title}
                      </h3>
                      <span className="rounded-full bg-card px-2.5 py-0.5 text-[11px] font-medium text-muted-foreground ring-1 ring-border/70">
                        {latestDailyBrief.dateLabel}
                      </span>
                    </div>

                    {latestDailyBrief.highlights.length > 0 ? (
                      <ul className="mt-3 space-y-2">
                        {latestDailyBrief.highlights.map((item, idx) => (
                          <li
                            key={idx}
                            className="flex items-start gap-2 text-xs leading-relaxed text-foreground/85"
                          >
                            <span className="mt-1.5 h-1.5 w-1.5 shrink-0 rounded-full bg-primary/70" />
                            <span>{item}</span>
                          </li>
                        ))}
                      </ul>
                    ) : latestDailyBrief.excerpt ? (
                      <p className="mt-2.5 text-xs leading-relaxed text-foreground/80">
                        {latestDailyBrief.excerpt}
                      </p>
                    ) : (
                      <p className="mt-2.5 text-xs text-muted-foreground">
                        该日报暂无文本摘要，点击右上角「查看全文」阅览完整内容。
                      </p>
                    )}
                  </div>
                ) : (
                  <div className="flex flex-col items-center justify-center rounded-xl border border-dashed border-border bg-background/50 px-4 py-8 text-center">
                    <Inbox className="h-7 w-7 text-muted-foreground/60" />
                    <p className="mt-2 text-xs font-medium text-foreground/85">
                      暂未检测到手机日报文件
                    </p>
                    <p className="mt-1 max-w-sm text-[11px] text-muted-foreground">
                      在设置中配置坚果云 / WebDAV 云同步后，手机端 ArkMind 生成的日报将自动同步并在此处呈现摘要。
                    </p>
                    <div className="mt-3.5 flex items-center gap-2">
                      <button
                        type="button"
                        onClick={() => setActiveView("settings")}
                        className="rounded-lg bg-primary px-3 py-1.5 text-xs font-medium text-primary-foreground hover:opacity-90"
                      >
                        配置手机云同步
                      </button>
                      <button
                        type="button"
                        onClick={() => setActiveView("sources")}
                        className="rounded-lg border border-border bg-card px-3 py-1.5 text-xs font-medium text-foreground/80 hover:border-primary/40"
                      >
                        手动导入资料
                      </button>
                    </div>
                  </div>
                )}
              </div>
            </section>

            {/* Card 2: Todos & Timeline */}
            <section className="rounded-2xl border border-border/80 bg-card p-5 shadow-[0_1px_2px_rgba(0,0,0,0.02)]">
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-amber-500/12 text-amber-600 dark:text-amber-400">
                    <Clock className="h-4 w-4" />
                  </span>
                  <div>
                    <h2 className="text-sm font-semibold text-foreground">待办与时间轴</h2>
                    <p className="text-[11px] text-muted-foreground">
                      聚合日报待办、待审核知识任务与近期日报时间线
                    </p>
                  </div>
                </div>
                {pendingReviews.length > 0 && (
                  <button
                    type="button"
                    onClick={() => setActiveView("review")}
                    className="rounded-lg bg-amber-500/12 px-2.5 py-1 text-xs font-medium text-amber-700 transition-colors hover:bg-amber-500/20 dark:text-amber-400"
                  >
                    处理 {pendingReviews.length} 项待审核
                  </button>
                )}
              </div>

              {/* Todos Section */}
              <div className="mt-4 space-y-2">
                {latestDailyBrief?.todos && latestDailyBrief.todos.length > 0 ? (
                  latestDailyBrief.todos.map((todo, idx) => (
                    <div
                      key={`todo-${idx}`}
                      className="flex items-start gap-2.5 rounded-xl border border-border/60 bg-background/60 px-3 py-2 text-xs"
                    >
                      {todo.done ? (
                        <CheckCircle2 className="mt-0.5 h-3.5 w-3.5 shrink-0 text-emerald-600" />
                      ) : (
                        <Circle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-primary/70" />
                      )}
                      <span
                        className={
                          todo.done
                            ? "text-muted-foreground line-through"
                            : "text-foreground/90"
                        }
                      >
                        {todo.text}
                      </span>
                    </div>
                  ))
                ) : pendingReviews.length > 0 ? (
                  pendingReviews.slice(0, 4).map((rev) => (
                    <button
                      key={rev.id}
                      type="button"
                      onClick={() => setActiveView("review")}
                      className="flex w-full items-center justify-between gap-2 rounded-xl border border-border/60 bg-background/60 px-3 py-2 text-left text-xs transition-colors hover:border-primary/40 hover:bg-background"
                    >
                      <div className="flex min-w-0 items-center gap-2">
                        <Circle className="h-3.5 w-3.5 shrink-0 text-amber-500" />
                        <span className="truncate font-medium text-foreground/90">
                          {rev.title}
                        </span>
                      </div>
                      <span className="shrink-0 rounded-md bg-muted px-1.5 py-0.5 text-[10px] text-muted-foreground">
                        待审核
                      </span>
                    </button>
                  ))
                ) : (
                  <div className="rounded-xl bg-background/60 px-3.5 py-3 text-xs text-muted-foreground">
                    今日暂无未完成待办或待审核项，知识库状态良好。
                  </div>
                )}
              </div>

              {/* Timeline Section */}
              <div className="mt-5 border-t border-border/70 pt-4">
                <div className="mb-3 text-[11px] font-semibold uppercase tracking-wider text-muted-foreground">
                  近期日报时间轴
                </div>
                {dailyReportFiles.length > 0 ? (
                  <div className="relative space-y-2.5 pl-4 before:absolute before:bottom-1.5 before:left-[5px] before:top-1.5 before:w-px before:bg-border">
                    {dailyReportFiles.slice(0, 5).map((file, idx) => (
                      <button
                        key={file.path}
                        type="button"
                        onClick={() => openPathInPreview(file.path)}
                        className="group relative flex w-full items-center justify-between gap-3 rounded-xl px-2.5 py-1.5 text-left transition-colors hover:bg-muted/70"
                      >
                        <span
                          className={`absolute -left-[15px] h-2.5 w-2.5 rounded-full ring-2 ring-card ${
                            idx === 0 ? "bg-primary" : "bg-border group-hover:bg-primary/60"
                          }`}
                        />
                        <div className="min-w-0 flex-1">
                          <div className="truncate text-xs font-medium text-foreground/90 group-hover:text-primary">
                            {file.name.replace(/\.md$/i, "")}
                          </div>
                          <div className="truncate text-[11px] text-muted-foreground">
                            {file.relPath}
                          </div>
                        </div>
                        <span className="shrink-0 text-[11px] text-muted-foreground">
                          {extractDateLabel(file.name)}
                        </span>
                      </button>
                    ))}
                  </div>
                ) : (
                  <div className="text-xs text-muted-foreground">
                    暂无近期日报记录，接入资料后将自动按时间归档。
                  </div>
                )}
              </div>
            </section>
          </div>

          {/* RIGHT COLUMN: Dynamic Governance Attention Status + Recently Active Wiki */}
          <div className="flex flex-col gap-5 lg:col-span-5">
            {/* Card 3: Dynamic Governance & Attention Status */}
            <section className="rounded-2xl border border-border/80 bg-card p-5 shadow-[0_1px_2px_rgba(0,0,0,0.02)]">
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-indigo-500/12 text-primary">
                    <ShieldCheck className="h-4 w-4" />
                  </span>
                  <div>
                    <h2 className="text-sm font-semibold text-foreground">动态治理关注状态</h2>
                    <p className="text-[11px] text-muted-foreground">
                      SAG 注意力追踪与 Auto-Pilot 自动演化
                    </p>
                  </div>
                </div>
                <button
                  type="button"
                  onClick={handleRunGovernance}
                  disabled={runningGovernance}
                  className="flex items-center gap-1 rounded-lg border border-border bg-background px-2.5 py-1 text-xs font-medium text-foreground/85 transition-colors hover:border-primary/40 hover:text-primary disabled:opacity-50"
                >
                  {runningGovernance ? (
                    <RefreshCw className="h-3 w-3 animate-spin" />
                  ) : (
                    <Play className="h-3 w-3" />
                  )}
                  <span>运行治理</span>
                </button>
              </div>

              {/* Auto-Pilot Status Banner */}
              <div className="mt-4 flex items-center justify-between rounded-xl border border-border/70 bg-background/70 px-3.5 py-2.5">
                <div className="flex items-center gap-2">
                  <span
                    className={`h-2 w-2 rounded-full ${
                      autoPilot?.enabled ? "bg-emerald-500" : "bg-muted-foreground/50"
                    }`}
                  />
                  <span className="text-xs font-medium text-foreground">
                    Auto-Pilot {autoPilot?.enabled ? "自动驾驶运行中" : "手动模式"}
                  </span>
                </div>
                <button
                  type="button"
                  onClick={() => setActiveView("lint")}
                  className="text-[11px] font-medium text-primary hover:underline"
                >
                  管理治理 →
                </button>
              </div>

              {/* 3 Governance Counters */}
              <div className="mt-3 grid grid-cols-3 gap-2">
                <button
                  type="button"
                  onClick={() => setActiveView("lint")}
                  className="rounded-xl border border-border/70 bg-background/60 p-2.5 text-center transition-colors hover:border-primary/35"
                >
                  <div className="text-base font-semibold text-foreground">
                    {attentionReport?.knowledgeGaps.length ?? 0}
                  </div>
                  <div className="mt-0.5 text-[11px] text-muted-foreground">知识缺口</div>
                </button>
                <button
                  type="button"
                  onClick={() => setActiveView("lint")}
                  className="rounded-xl border border-border/70 bg-background/60 p-2.5 text-center transition-colors hover:border-primary/35"
                >
                  <div className="flex items-center justify-center gap-1 text-base font-semibold text-foreground">
                    <Link2 className="h-3.5 w-3.5 text-primary/70" />
                    <span>{attentionReport?.emergingLinks.length ?? 0}</span>
                  </div>
                  <div className="mt-0.5 text-[11px] text-muted-foreground">新兴关联</div>
                </button>
                <button
                  type="button"
                  onClick={() => setActiveView("review")}
                  className="rounded-xl border border-border/70 bg-background/60 p-2.5 text-center transition-colors hover:border-primary/35"
                >
                  <div className="text-base font-semibold text-amber-600 dark:text-amber-400">
                    {pendingReviews.length}
                  </div>
                  <div className="mt-0.5 text-[11px] text-muted-foreground">待审建议</div>
                </button>
              </div>

              {/* Hot Topics */}
              <div className="mt-4">
                <div className="mb-2 flex items-center gap-1.5 text-[11px] font-semibold text-muted-foreground">
                  <Flame className="h-3.5 w-3.5 text-amber-500" />
                  <span>近期关注主题</span>
                </div>
                {attentionReport?.hotTopics && attentionReport.hotTopics.length > 0 ? (
                  <div className="flex flex-wrap gap-1.5">
                    {attentionReport.hotTopics.slice(0, 8).map((topic) => (
                      <button
                        key={topic.term}
                        type="button"
                        onClick={() => openSearchWithTerm(topic.term)}
                        className="inline-flex items-center gap-1 rounded-full border border-border/80 bg-background px-2.5 py-1 text-[11px] font-medium text-foreground/85 transition-colors hover:border-primary/40 hover:bg-primary/6 hover:text-primary"
                      >
                        <span>{topic.term}</span>
                        <span className="text-[10px] text-muted-foreground">{topic.count}</span>
                      </button>
                    ))}
                  </div>
                ) : (
                  <p className="text-xs text-muted-foreground">
                    使用顶部 Ctrl+K 检索或问答后，系统会自动识别高频关注主题。
                  </p>
                )}
              </div>

              {autoPilot && autoPilot.totalRuns > 0 && (
                <div className="mt-3.5 border-t border-border/70 pt-2.5 text-[11px] text-muted-foreground">
                  累计自动治理 {autoPilot.totalRuns} 轮 · 自动建链 {autoPilot.totalLinksApplied} · 消化审核 {autoPilot.totalReviewsResolved} · 补全草稿 {autoPilot.totalDraftsCreated}
                </div>
              )}
            </section>

            {/* Card 4: Recently Active Wiki Pages */}
            <section className="rounded-2xl border border-border/80 bg-card p-5 shadow-[0_1px_2px_rgba(0,0,0,0.02)]">
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-emerald-500/12 text-emerald-600 dark:text-emerald-400">
                    <BookOpen className="h-4 w-4" />
                  </span>
                  <div>
                    <h2 className="text-sm font-semibold text-foreground">最近活跃 Wiki</h2>
                    <p className="text-[11px] text-muted-foreground">
                      按检索关注度与知识库内容快速直达
                    </p>
                  </div>
                </div>
                <div className="flex items-center gap-1.5">
                  <button
                    type="button"
                    onClick={() => setActiveView("graph")}
                    className="flex items-center gap-1 rounded-lg px-2 py-1 text-xs text-muted-foreground transition-colors hover:bg-muted hover:text-foreground"
                    title="打开知识图谱"
                  >
                    <Network className="h-3.5 w-3.5" />
                    <span>图谱</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => setActiveView("wiki")}
                    className="rounded-lg px-2 py-1 text-xs font-medium text-primary hover:bg-primary/8"
                  >
                    全部
                  </button>
                </div>
              </div>

              <div className="mt-3.5 space-y-1.5">
                {activeWikiList.length > 0 ? (
                  activeWikiList.map((page) => (
                    <button
                      key={page.path}
                      type="button"
                      onClick={() => openPathInPreview(page.path)}
                      className="group flex w-full items-center justify-between gap-3 rounded-xl border border-transparent px-3 py-2 text-left transition-all hover:border-border/80 hover:bg-background"
                    >
                      <div className="flex min-w-0 items-center gap-2.5">
                        <FileText className="h-3.5 w-3.5 shrink-0 text-muted-foreground group-hover:text-primary" />
                        <div className="min-w-0">
                          <div className="truncate text-xs font-medium text-foreground/90 group-hover:text-primary">
                            {page.title}
                          </div>
                          <div className="truncate text-[10px] text-muted-foreground">
                            {page.subtitle}
                          </div>
                        </div>
                      </div>
                      {page.heat !== undefined && page.heat > 0 ? (
                        <span className="shrink-0 rounded-full bg-primary/8 px-2 py-0.5 text-[10px] font-medium text-primary">
                          热度 {page.heat.toFixed(1)}
                        </span>
                      ) : (
                        <ArrowUpRight className="h-3.5 w-3.5 shrink-0 text-muted-foreground/50 opacity-0 transition-opacity group-hover:opacity-100" />
                      )}
                    </button>
                  ))
                ) : (
                  <div className="rounded-xl bg-background/60 px-3.5 py-6 text-center text-xs text-muted-foreground">
                    暂无 Wiki 页面，导入资料或手机日报后即可自动编译生成知识页。
                  </div>
                )}
              </div>
            </section>
          </div>
        </div>
      </div>
    </div>
  )
}
