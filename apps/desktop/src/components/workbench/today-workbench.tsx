import { useEffect, useMemo, useRef, useState, useCallback } from "react"
import {
  FileText,
  Calendar,
  Flame,
  ArrowUpRight,
  RefreshCw,
  MessageSquare,
  Network,
  Inbox,
  ShieldCheck,
  BookOpen,
  AlertCircle,
  Link2,
  Play,
  ListChecks,
  Plus,
  Trash2,
  Wand2,
  CheckCircle2,
  Circle,
  Pencil,
} from "lucide-react"
import { listen } from "@tauri-apps/api/event"
import { useWikiStore } from "@/stores/wiki-store"
import { useReviewStore } from "@/stores/review-store"
import { hasUsableLlm } from "@/lib/has-usable-llm"
import {
  ALL_TODO_STATUSES,
  FOCUS_TODO_LIMIT,
  TODO_STATUS_META,
  sortTodosByRelevance,
  computeKnowledgeTodoFingerprint,
  getLocalTodayDateStr,
  inferTodosWithLlm,
  getVisibleTodos,
  loadPersistedTodos,
  markTodoDeleted,
  recordTodoFeedbackRejection,
  refreshTodosFromKnowledgeBase,
  toggleTodoCompleted,
  savePersistedTodos,
  type SmartTodoItem,
  type TodoStatus,
} from "@/lib/kb-today-todos"
import {
  getAttentionReport,
  getAutoPilotStatus,
  getSagConfig,
  getSagIndexStatus,
  saveSagConfig,
  type SagAttentionReport,
  type AutoPilotStatus,
  type SagIndexStatus,
  type SagSearchConfig,
} from "@/lib/sag-index"
import {
  AUTONOMOUS_GOVERNANCE_INTERVAL_OPTIONS,
  AUTONOMOUS_GOVERNANCE_UPDATED_EVENT,
  computeNextRunLabel,
  loadAutonomousGovernanceStatus,
  runAutonomousGovernanceCycle,
  type AutonomousGovernanceStatus,
} from "@/lib/autonomous-governance"
import { getCloudSyncStatus, runCloudSyncNow, syncTodosNow, type CloudSyncStatus } from "@/lib/cloud-sync"
import { normalizePath } from "@/lib/path-utils"
import type { FileNode } from "@/types/wiki"

interface FlatFileItem {
  name: string
  path: string
  relPath: string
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
  const llmConfig = useWikiStore((s) => s.llmConfig)
  const setActiveView = useWikiStore((s) => s.setActiveView)
  const setPendingSearchQuery = useWikiStore((s) => s.setPendingSearchQuery)
  const openPathInPreview = useWikiStore((s) => s.openPathInPreview)
  const bumpDataVersion = useWikiStore((s) => s.bumpDataVersion)

  const reviewItems = useReviewStore((s) => s.items)
  const pendingReviews = useMemo(
    () => reviewItems.filter((item) => !item.resolved),
    [reviewItems],
  )

  const [todos, setTodos] = useState<SmartTodoItem[]>([])
  const [statusFilter, setStatusFilter] = useState<TodoStatus | "active" | "all">("active")
  const [expandAllActiveTodos, setExpandAllActiveTodos] = useState(false)
  const [newTodoText, setNewTodoText] = useState("")
  const [editingTodoId, setEditingTodoId] = useState<string | null>(null)
  const [editingTodoText, setEditingTodoText] = useState("")
  const [lastTodoSyncLabel, setLastTodoSyncLabel] = useState<string>("")
  const [lastAiEvolveLabel, setLastAiEvolveLabel] = useState<string>("")
  const [refreshingTodos, setRefreshingTodos] = useState(false)
  const [inferringAiTodos, setInferringAiTodos] = useState(false)
  const aiEvolveInFlightRef = useRef(false)

  const [attentionReport, setAttentionReport] = useState<SagAttentionReport | null>(null)
  const [autoPilot, setAutoPilot] = useState<AutoPilotStatus | null>(null)
  const [sagConfig, setSagConfig] = useState<SagSearchConfig | null>(null)
  const [autoGovStatus, setAutoGovStatus] = useState<AutonomousGovernanceStatus | null>(null)
  const [governanceStep, setGovernanceStep] = useState<string>("")
  const [sagStatus, setSagStatus] = useState<SagIndexStatus | null>(null)
  const [cloudStatus, setCloudStatus] = useState<CloudSyncStatus | null>(null)
  const [runningGovernance, setRunningGovernance] = useState(false)
  const [syncingCloud, setSyncingCloud] = useState(false)
  const [feedbackMsg, setFeedbackMsg] = useState<string | null>(null)

  const canUseLlm = useMemo(() => hasUsableLlm(llmConfig), [llmConfig])

  const allFiles = useMemo(
    () => (project ? flattenFiles(fileTree, project.path) : []),
    [fileTree, project],
  )

  const wikiFiles = useMemo(() => {
    return allFiles.filter(
      (f) =>
        f.relPath.toLowerCase().startsWith("wiki/") &&
        f.name.toLowerCase().endsWith(".md") &&
        f.name.toLowerCase() !== "index.md" &&
        f.name.toLowerCase() !== "log.md",
    )
  }, [allFiles])

  const showNotice = useCallback((msg: string) => {
    setFeedbackMsg(msg)
    setTimeout(() => setFeedbackMsg(null), 3500)
  }, [])

  const formatClockNow = () => {
    const d = new Date()
    return `${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`
  }

  const pushTodoSyncSilently = useCallback(
    async (projectPath: string) => {
      try {
        await syncTodosNow(projectPath)
        setLastTodoSyncLabel(`已同步 ${formatClockNow()}`)
      } catch {
        // non-fatal when offline or cloud sync disabled
      }
    },
    [],
  )

  const runAutoEvolveTodos = useCallback(
    async (baseTodos: SmartTodoItem[], force = false, silent = true) => {
      if (!project?.path || !canUseLlm || aiEvolveInFlightRef.current) return
      const storageKey = `arkmind:todo-auto-evolve:${project.path}`
      const fp = computeKnowledgeTodoFingerprint(project.path, fileTree)
      const now = Date.now()
      let prevFp = ""
      let prevTs = 0
      try {
        const raw = localStorage.getItem(storageKey)
        if (raw) {
          const parsed = JSON.parse(raw) as { fp?: string; ts?: number; label?: string }
          prevFp = parsed.fp ?? ""
          prevTs = parsed.ts ?? 0
          if (parsed.label && !lastAiEvolveLabel) {
            setLastAiEvolveLabel(parsed.label)
          }
        }
      } catch {
        // ignore storage errors
      }

      const elapsed = now - prevTs
      const changedAndReady = fp !== prevFp && elapsed >= 90_000
      const periodicDue = elapsed >= 15 * 60 * 1000
      if (!force && prevTs > 0 && !changedAndReady && !periodicDue) {
        return
      }

      aiEvolveInFlightRef.current = true
      setInferringAiTodos(true)
      try {
        const evolved = await inferTodosWithLlm({
          projectPath: project.path,
          fileTree,
          llmConfig,
          existingTodos: baseTodos,
        })
        setTodos(evolved)
        await savePersistedTodos(project.path, evolved)
        const clock = formatClockNow()
        const label = `动态演化 ${clock}`
        setLastAiEvolveLabel(label)
        try {
          localStorage.setItem(storageKey, JSON.stringify({ fp, ts: Date.now(), label }))
        } catch {
          // ignore
        }
        void pushTodoSyncSilently(project.path)
        if (!silent) {
          showNotice(`已结合最新知识库动态更新 ${getVisibleTodos(evolved).length} 项个人待办`)
        }
      } catch (err) {
        if (!silent) showNotice(`动态生成待办失败：${String(err)}`)
      } finally {
        aiEvolveInFlightRef.current = false
        setInferringAiTodos(false)
      }
    },
    [project?.path, canUseLlm, fileTree, llmConfig, lastAiEvolveLabel, pushTodoSyncSilently, showNotice],
  )

  // Auto-load, cloud-sync & dynamically refresh smart todos (plus change-aware AI evolution on open/re-entry)
  const runLocalTodoRefresh = useCallback(
    async (silent = false, withCloudSync = true, allowAutoAi = true) => {
      if (!project?.path) return
      setRefreshingTodos(true)
      let latestTodos: SmartTodoItem[] = []
      try {
        if (withCloudSync) {
          try {
            await syncTodosNow(project.path)
            setLastTodoSyncLabel(`已同步 ${formatClockNow()}`)
          } catch {
            // fallback to local
          }
        }
        const persisted = await loadPersistedTodos(project.path)
        const next = await refreshTodosFromKnowledgeBase({
          projectPath: project.path,
          fileTree,
          existingTodos: persisted,
        })
        latestTodos = next
        setTodos(next)
        await savePersistedTodos(project.path, next)
        if (!silent) {
          showNotice(`已同步并实时刷新 ${getVisibleTodos(next).length} 项个人待办`)
        }
      } catch (err) {
        if (!silent) showNotice(`刷新待办失败：${String(err)}`)
      } finally {
        setRefreshingTodos(false)
      }
      if (allowAutoAi && canUseLlm) {
        void runAutoEvolveTodos(latestTodos, false, true)
      }
    },
    [project?.path, fileTree, canUseLlm, runAutoEvolveTodos, showNotice],
  )

  useEffect(() => {
    void runLocalTodoRefresh(true, true, true)
  }, [runLocalTodoRefresh, dataVersion])

  // Real-time listener: instant refresh & change-aware AI evolution when Mobile pushes updates, window regains focus, or 90s tick
  useEffect(() => {
    if (!project?.path) return
    let unlisten: (() => void) | null = null
    void listen("arkmind:todos-updated", () => {
      setLastTodoSyncLabel(`手机实时同步 ${formatClockNow()}`)
      void runLocalTodoRefresh(true, false, true)
    }).then((fn) => {
      unlisten = fn
    })

    const onFocus = () => {
      if (!document.hidden) {
        void runLocalTodoRefresh(true, true, true)
      }
    }
    window.addEventListener("focus", onFocus)
    document.addEventListener("visibilitychange", onFocus)
    const timer = window.setInterval(() => {
      if (!document.hidden && document.hasFocus()) {
        void runLocalTodoRefresh(true, true, true)
      }
    }, 180_000)

    return () => {
      unlisten?.()
      window.removeEventListener("focus", onFocus)
      document.removeEventListener("visibilitychange", onFocus)
      window.clearInterval(timer)
    }
  }, [project?.path, runLocalTodoRefresh])

  const handleAiInferTodos = async () => {
    if (!project?.path || inferringAiTodos) return
    if (!canUseLlm) {
      showNotice("请先在「设置 → 模型配置」配置大模型后再使用动态生成待办")
      return
    }
    // First pull latest local/cloud records so AI sees the freshest state
    const persisted = await loadPersistedTodos(project.path)
    const refreshed = await refreshTodosFromKnowledgeBase({
      projectPath: project.path,
      fileTree,
      existingTodos: persisted,
    })
    setTodos(refreshed)
    await runAutoEvolveTodos(refreshed, true, false)
  }

  const persistAndSyncTodos = async (next: SmartTodoItem[]) => {
    if (!project?.path) return
    setTodos(next)
    await savePersistedTodos(project.path, next)
    void pushTodoSyncSilently(project.path)
  }

  const handleToggleTodoDone = async (id: string) => {
    await persistAndSyncTodos(toggleTodoCompleted(todos, id))
  }

  const handleChangeTodoStatus = async (id: string, status: TodoStatus) => {
    const next = todos.map((item) =>
      item.id === id ? { ...item, status, updatedAt: Date.now() } : item,
    )
    await persistAndSyncTodos(next)
  }

  const handleSaveInlineEdit = async (id: string) => {
    const trimmed = editingTodoText.trim()
    setEditingTodoId(null)
    if (!trimmed) return
    const next = todos.map((item) =>
      item.id === id ? { ...item, title: trimmed, updatedAt: Date.now() } : item,
    )
    await persistAndSyncTodos(next)
  }

  const handleAddManualTodo = async () => {
    const title = newTodoText.trim()
    if (!project?.path || !title) return
    const item: SmartTodoItem = {
      id: `manual-${Date.now()}`,
      title,
      status: "not_started",
      evidence: "手动添加 · 双端实时同步",
      recordDate: getLocalTodayDateStr(),
      origin: "manual",
      updatedAt: Date.now(),
    }
    setNewTodoText("")
    await persistAndSyncTodos([item, ...todos])
  }

  const handleDeleteTodo = async (id: string) => {
    const target = todos.find((it) => it.id === id)
    await persistAndSyncTodos(markTodoDeleted(todos, id))
    if (project?.path && target) {
      void recordTodoFeedbackRejection(project.path, target)
    }
  }

  const handlePurgeAutoTodos = async () => {
    const now = Date.now()
    const next = todos.map((it) =>
      it.origin === "manual" || it.origin === "mobile-manual"
        ? it
        : { ...it, deleted: true, updatedAt: now },
    )
    await persistAndSyncTodos(next)
    showNotice(`已清空自动抓取项，保留 ${getVisibleTodos(next).length} 条手动待办`)
  }

  // Load SAG attention governance, Auto-Pilot, autonomous governance status, index stats, and cloud sync status
  const loadDashboardMetrics = useCallback(async () => {
    if (!project?.path) return
    const [attRes, apRes, cfgRes, govRes, idxRes, csRes] = await Promise.allSettled([
      getAttentionReport(project.path),
      getAutoPilotStatus(project.path),
      getSagConfig(project.path),
      loadAutonomousGovernanceStatus(project.path),
      getSagIndexStatus(project.path),
      getCloudSyncStatus(project.path),
    ])
    if (attRes.status === "fulfilled") setAttentionReport(attRes.value)
    if (apRes.status === "fulfilled") setAutoPilot(apRes.value)
    if (cfgRes.status === "fulfilled") setSagConfig(cfgRes.value)
    if (govRes.status === "fulfilled") setAutoGovStatus(govRes.value)
    if (idxRes.status === "fulfilled") setSagStatus(idxRes.value)
    if (csRes.status === "fulfilled") setCloudStatus(csRes.value)
  }, [project?.path])

  useEffect(() => {
    void loadDashboardMetrics()
  }, [loadDashboardMetrics, dataVersion])

  useEffect(() => {
    const onAutoGovUpdated = () => {
      void loadDashboardMetrics()
    }
    window.addEventListener(AUTONOMOUS_GOVERNANCE_UPDATED_EVENT, onAutoGovUpdated)
    return () => window.removeEventListener(AUTONOMOUS_GOVERNANCE_UPDATED_EVENT, onAutoGovUpdated)
  }, [loadDashboardMetrics])

  const handleRunGovernance = async () => {
    if (!project?.path || runningGovernance) return
    setRunningGovernance(true)
    setGovernanceStep("正在启动全自动治理（待审消化 + 结构修复 + LLM 语义检查）...")
    try {
      const { status: govStatus } = await runAutonomousGovernanceCycle(project.path, {
        onProgress: (step) => setGovernanceStep(step),
      })
      setAutoGovStatus(govStatus)
      showNotice(`全自动治理完成：${govStatus.lastMessage}`)
      bumpDataVersion()
      await loadDashboardMetrics()
    } catch (err) {
      showNotice(`运行治理失败：${String(err)}`)
    } finally {
      setRunningGovernance(false)
      setGovernanceStep("")
    }
  }

  const handleToggleAutoPilotQuick = async () => {
    if (!project?.path || !sagConfig) return
    const nextEnabled = !sagConfig.autoPilotEnabled
    const nextCfg: SagSearchConfig = {
      ...sagConfig,
      autoPilotEnabled: nextEnabled,
      autoGovernanceEnabled: nextEnabled ? true : sagConfig.autoGovernanceEnabled,
      governanceAutoApplyLinks: nextEnabled ? true : sagConfig.governanceAutoApplyLinks,
      autoPilotSemanticLint: sagConfig.autoPilotSemanticLint ?? true,
      autoPilotAutoFix: sagConfig.autoPilotAutoFix ?? true,
      autoPilotIntervalMins: sagConfig.autoPilotIntervalMins ?? 1440,
    }
    try {
      await saveSagConfig(project.path, nextCfg)
      setSagConfig(nextCfg)
      showNotice(
        nextEnabled
          ? "已开启全自动定时治理（含待审消化与 LLM 语义自动修复）"
          : "已切换为手动治理模式",
      )
      await loadDashboardMetrics()
    } catch (err) {
      showNotice(`切换自动治理失败：${String(err)}`)
    }
  }

  const handleChangeGovernanceInterval = async (mins: number) => {
    if (!project?.path || !sagConfig) return
    const nextCfg: SagSearchConfig = {
      ...sagConfig,
      autoPilotIntervalMins: mins,
    }
    try {
      await saveSagConfig(project.path, nextCfg)
      setSagConfig(nextCfg)
      showNotice("已更新自动治理巡检周期")
      await loadDashboardMetrics()
    } catch (err) {
      showNotice(`更新巡检周期失败：${String(err)}`)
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

  const visibleTodos = useMemo(() => getVisibleTodos(todos), [todos])

  const statusCounts = useMemo(() => {
    const counts: Record<TodoStatus, number> = {
      in_progress: 0,
      delayed: 0,
      incomplete: 0,
      not_started: 0,
      pending_confirm: 0,
      completed: 0,
      closed_unnecessary: 0,
    }
    for (const item of visibleTodos) {
      if (item.status in counts) {
        counts[item.status] += 1
      }
    }
    return counts
  }, [visibleTodos])

  const filteredTodos = useMemo(() => {
    const ranked = sortTodosByRelevance(visibleTodos)
    if (statusFilter === "all") return ranked
    if (statusFilter === "active") {
      return ranked.filter(
        (t) => t.status !== "completed" && t.status !== "closed_unnecessary",
      )
    }
    return ranked.filter((t) => t.status === statusFilter)
  }, [visibleTodos, statusFilter])

  const displayedTodos = useMemo(() => {
    if (statusFilter === "active" && !expandAllActiveTodos) {
      return filteredTodos.slice(0, FOCUS_TODO_LIMIT)
    }
    return filteredTodos
  }, [filteredTodos, statusFilter, expandAllActiveTodos])

  const hiddenOverflowCount =
    statusFilter === "active" && !expandAllActiveTodos
      ? Math.max(0, filteredTodos.length - FOCUS_TODO_LIMIT)
      : 0

  // Build recently active wiki pages
  const activeWikiList = useMemo(() => {
    if (!project) return []
    const root = normalizePath(project.path).replace(/\/$/, "")
    const seen = new Set<string>()
    const list: {
      path: string
      title: string
      subtitle: string
      heat?: number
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

  const activeTodoCount =
    statusCounts.in_progress +
    statusCounts.delayed +
    statusCounts.incomplete +
    statusCounts.not_started +
    statusCounts.pending_confirm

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
              className="flex items-center gap-1.5 rounded-xl bg-primary px-3.5 py-2 text-xs font-medium text-primary-foreground"
            >
              <MessageSquare className="h-3.5 w-3.5" />
              <span>向 AI 提问</span>
            </button>
            <button
              type="button"
              onClick={() => setActiveView("wiki")}
              className="flex items-center gap-1.5 rounded-xl border border-border px-3 py-2 text-xs font-medium text-foreground/85 hover:border-primary/40 hover:text-primary"
            >
              <BookOpen className="h-3.5 w-3.5" />
              <span>浏览知识库</span>
            </button>
            <button
              type="button"
              onClick={handleSyncCloudNow}
              disabled={syncingCloud}
              className="flex items-center gap-1.5 rounded-xl border border-border px-3 py-2 text-xs font-medium text-foreground/85 hover:border-primary/40 hover:text-primary disabled:opacity-50"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${syncingCloud ? "animate-spin" : ""}`} />
              <span>{cloudStatus?.enabled ? "同步云端" : "同步设置"}</span>
            </button>
          </div>
        </div>

        {/* Compact KPI Strip */}
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
          <button
            type="button"
            onClick={() => setStatusFilter("active")}
            className="flex items-center justify-between rounded-2xl border border-border/80 bg-card px-4 py-3 text-left transition-colors hover:border-primary/35"
          >
            <div>
              <div className="text-[11px] font-medium text-muted-foreground">待处理今日待办</div>
              <div className="mt-0.5 text-xl font-semibold text-foreground">{activeTodoCount}</div>
            </div>
            <div className="flex h-8 w-8 items-center justify-center rounded-xl bg-primary/8 text-primary">
              <ListChecks className="h-4 w-4" />
            </div>
          </button>

          <button
            type="button"
            onClick={() => setActiveView("wiki")}
            className="flex items-center justify-between rounded-2xl border border-border/80 bg-card px-4 py-3 text-left transition-colors hover:border-primary/35"
          >
            <div>
              <div className="text-[11px] font-medium text-muted-foreground">Wiki 页面</div>
              <div className="mt-0.5 text-xl font-semibold text-foreground">
                {sagStatus?.wikiCount ?? wikiFiles.length}
              </div>
            </div>
            <div className="flex h-8 w-8 items-center justify-center rounded-xl bg-emerald-500/10 text-emerald-600 dark:text-emerald-400">
              <FileText className="h-4 w-4" />
            </div>
          </button>

          <button
            type="button"
            onClick={() => setActiveView("sources")}
            className="flex items-center justify-between rounded-2xl border border-border/80 bg-card px-4 py-3 text-left transition-colors hover:border-primary/35"
          >
            <div>
              <div className="text-[11px] font-medium text-muted-foreground">已接入资料</div>
              <div className="mt-0.5 text-xl font-semibold text-foreground">
                {sagStatus?.sourceCount ?? 0}
              </div>
            </div>
            <div className="flex h-8 w-8 items-center justify-center rounded-xl bg-amber-500/10 text-amber-600 dark:text-amber-400">
              <Inbox className="h-4 w-4" />
            </div>
          </button>

          <button
            type="button"
            onClick={() => setActiveView("review")}
            className="flex items-center justify-between rounded-2xl border border-border/80 bg-card px-4 py-3 text-left transition-colors hover:border-primary/35"
          >
            <div>
              <div className="text-[11px] font-medium text-muted-foreground">待审核事项</div>
              <div className="mt-0.5 text-xl font-semibold text-foreground">
                {pendingReviews.length}
              </div>
            </div>
            <div className="flex h-8 w-8 items-center justify-center rounded-xl bg-indigo-500/10 text-primary">
              <AlertCircle className="h-4 w-4" />
            </div>
          </button>
        </div>

        {/* Main 2-Column Workbench */}
        <div className="grid grid-cols-1 gap-5 lg:grid-cols-12">
          {/* LEFT COLUMN: Personal Smart Todos (raw/sources/** only) with 7 Live Statuses */}
          <div className="flex flex-col gap-5 lg:col-span-7">
            <section id="today-todos-section" className="rounded-2xl border border-border/80 bg-card p-5">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-primary/10 text-primary">
                    <ListChecks className="h-4 w-4" />
                  </span>
                  <div>
                    <div className="flex flex-wrap items-center gap-1.5">
                      <h2 className="text-sm font-semibold text-foreground">今日待办</h2>
                      {inferringAiTodos ? (
                        <span className="inline-flex items-center gap-1 rounded-full bg-primary/12 px-2 py-0.5 text-[10px] font-medium text-primary">
                          <Wand2 className="h-2.5 w-2.5 animate-pulse" />
                          <span>正在结合最新知识库动态更新…</span>
                        </span>
                      ) : lastAiEvolveLabel ? (
                        <span className="rounded-full bg-primary/10 px-2 py-0.5 text-[10px] font-medium text-primary">
                          {lastAiEvolveLabel}
                        </span>
                      ) : null}
                      {lastTodoSyncLabel && (
                        <span className="rounded-full bg-emerald-500/10 px-2 py-0.5 text-[10px] font-medium text-emerald-700 dark:text-emerald-300">
                          {lastTodoSyncLabel}
                        </span>
                      )}
                    </div>
                    <p className="text-[11px] text-muted-foreground">
                      默认仅聚焦最相关的 5 条近期待办，逾 5 天未动自动归档防堆积
                    </p>
                  </div>
                </div>
                <div className="flex items-center gap-1.5">
                  <button
                    type="button"
                    onClick={() => void runLocalTodoRefresh(false)}
                    disabled={refreshingTodos}
                    className="flex items-center gap-1 rounded-lg border border-border px-2.5 py-1 text-xs font-medium text-foreground/85 hover:border-primary/40 hover:text-primary disabled:opacity-50"
                    title="扫描 raw/sources 个人记录并按日期与语义刷新 7 种待办状态"
                  >
                    <RefreshCw className={`h-3 w-3 ${refreshingTodos ? "animate-spin" : ""}`} />
                    <span>刷新状态</span>
                  </button>
                  {visibleTodos.some((t) => t.origin !== "manual" && t.origin !== "mobile-manual") && (
                    <button
                      type="button"
                      onClick={() => void handlePurgeAutoTodos()}
                      className="flex items-center gap-1 rounded-lg border border-border bg-background px-2.5 py-1 text-xs font-medium text-muted-foreground transition-colors hover:border-destructive/40 hover:text-destructive"
                      title="一键清除自动抓取/推测的待办，仅保留手动添加项"
                    >
                      <Trash2 className="h-3 w-3" />
                      <span>清空自动项</span>
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={handleAiInferTodos}
                    disabled={inferringAiTodos}
                    className="flex items-center gap-1 rounded-lg bg-primary px-3 py-1 text-xs font-medium text-primary-foreground transition-colors hover:opacity-90 disabled:opacity-50"
                    title="立即读取最新个人记录与知识库，强制生成并动态刷新全部待办状态"
                  >
                    <Wand2 className={`h-3 w-3 ${inferringAiTodos ? "animate-pulse" : ""}`} />
                    <span>{inferringAiTodos ? "动态更新中..." : "动态生成待办"}</span>
                  </button>
                </div>
              </div>

              {/* 7-State Filter Bar */}
              <div className="mt-4 flex flex-wrap items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => setStatusFilter("active")}
                  className={`rounded-full px-2.5 py-1 text-[11px] font-medium ${
                    statusFilter === "active"
                      ? "bg-foreground text-background"
                      : "bg-muted/70 text-muted-foreground hover:text-foreground"
                  }`}
                >
                  待处理 ({activeTodoCount})
                </button>
                <button
                  type="button"
                  onClick={() => setStatusFilter("all")}
                  className={`rounded-full px-2.5 py-1 text-[11px] font-medium ${
                    statusFilter === "all"
                      ? "bg-foreground text-background"
                      : "bg-muted/70 text-muted-foreground hover:text-foreground"
                  }`}
                >
                  全部 ({visibleTodos.length})
                </button>
                {ALL_TODO_STATUSES.map((st) => {
                  const meta = TODO_STATUS_META[st]
                  const active = statusFilter === st
                  return (
                    <button
                      key={st}
                      type="button"
                      onClick={() => setStatusFilter(st)}
                      className={`inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-[11px] font-medium ${
                        active
                          ? meta.badgeClass
                          : "border-transparent bg-muted/60 text-muted-foreground hover:text-foreground"
                      }`}
                    >
                      <span className={`h-1.5 w-1.5 rounded-full ${meta.dotClass}`} />
                      <span>
                        {meta.shortLabel} ({statusCounts[st]})
                      </span>
                    </button>
                  )
                })}
              </div>

              {/* Quick Manual Add */}
              <div className="mt-3.5 flex items-center gap-2">
                <input
                  type="text"
                  value={newTodoText}
                  onChange={(e) => setNewTodoText(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === "Enter" && !e.nativeEvent.isComposing) {
                      void handleAddManualTodo()
                    }
                  }}
                  placeholder="补充一条个人待办（回车添加，后续将随 raw/sources 个人记录自动追踪状态）..."
                  className="border border-border/80 bg-background/80 min-w-0 flex-1 rounded-xl px-3.5 py-2 text-xs text-foreground placeholder:text-muted-foreground focus:border-primary/50 focus:outline-none"
                />
                <button
                  type="button"
                  onClick={() => void handleAddManualTodo()}
                  disabled={!newTodoText.trim()}
                  className="flex h-8 shrink-0 items-center gap-1 rounded-xl border border-border px-3 text-xs font-medium text-foreground/85 hover:border-primary/40 hover:text-primary disabled:opacity-45"
                >
                  <Plus className="h-3.5 w-3.5" />
                  <span>添加</span>
                </button>
              </div>

              {/* Todo Items */}
              <div className="mt-4 space-y-2">
                {displayedTodos.length > 0 ? (
                  displayedTodos.map((item) => {
                    const meta = TODO_STATUS_META[item.status]
                    const mutedText =
                      item.status === "completed" || item.status === "closed_unnecessary"
                    return (
                      <div
                        key={item.id}
                        className="bg-background/70 group flex items-start justify-between gap-3 rounded-xl border border-border/80 px-3.5 py-2.5 hover:border-primary/35"
                      >
                        <button
                          type="button"
                          onClick={() => void handleToggleTodoDone(item.id)}
                          className="mt-0.5 shrink-0 text-muted-foreground transition-colors hover:text-emerald-600"
                          title={item.status === "completed" ? "点击恢复为进行中" : "一键勾选完成"}
                        >
                          {item.status === "completed" ? (
                            <CheckCircle2 className="h-4.5 w-4.5 text-emerald-600 dark:text-emerald-400" />
                          ) : (
                            <Circle className="h-4.5 w-4.5" />
                          )}
                        </button>
                        <div className="min-w-0 flex-1 space-y-1">
                          <div className="flex flex-wrap items-center gap-2">
                            {editingTodoId === item.id ? (
                              <input
                                type="text"
                                autoFocus
                                value={editingTodoText}
                                onChange={(e) => setEditingTodoText(e.target.value)}
                                onBlur={() => void handleSaveInlineEdit(item.id)}
                                onKeyDown={(e) => {
                                  if (e.key === "Enter") void handleSaveInlineEdit(item.id)
                                  if (e.key === "Escape") setEditingTodoId(null)
                                }}
                                className="border border-border/80 bg-background/80 min-w-[160px] flex-1 rounded-lg px-2 py-0.5 text-xs text-foreground focus:outline-none"
                              />
                            ) : (
                              <span
                                onClick={() => {
                                  setEditingTodoId(item.id)
                                  setEditingTodoText(item.title)
                                }}
                                title="点击直接编辑标题"
                                className={`cursor-text text-xs font-medium leading-snug hover:text-primary ${
                                  mutedText
                                    ? "text-muted-foreground line-through"
                                    : "text-foreground"
                                }`}
                              >
                                {item.title}
                              </span>
                            )}
                            {item.origin === "kb-ai" && (
                              <span className="rounded bg-primary/10 px-1.5 py-0.2 text-[10px] font-medium text-primary">
                                AI 推测
                              </span>
                            )}
                            {(item.origin === "mobile-ai" || item.origin === "mobile-manual") && (
                              <span className="rounded bg-emerald-500/12 px-1.5 py-0.2 text-[10px] font-medium text-emerald-700 dark:text-emerald-300">
                                手机同步
                              </span>
                            )}
                          </div>
                          <div className="flex flex-wrap items-center gap-2 text-[11px] text-muted-foreground">
                            {item.recordDate && (
                              <span className="shrink-0 rounded bg-muted/80 px-1.5 py-0.2 text-[10px] font-medium text-muted-foreground">
                                {item.recordDate}
                              </span>
                            )}
                            {item.evidence && <span className="truncate">{item.evidence}</span>}
                            {item.sourcePath && item.sourceLabel && (
                              <button
                                type="button"
                                onClick={() => openPathInPreview(item.sourcePath!)}
                                className="inline-flex shrink-0 items-center gap-0.5 text-primary hover:underline"
                              >
                                <span>《{item.sourceLabel}》</span>
                                <ArrowUpRight className="h-3 w-3" />
                              </button>
                            )}
                          </div>
                        </div>

                        <div className="flex shrink-0 items-center gap-1.5">
                          <select
                            value={item.status}
                            onChange={(e) =>
                              void handleChangeTodoStatus(item.id, e.target.value as TodoStatus)
                            }
                            aria-label="切换任务状态"
                            className={`cursor-pointer rounded-lg border px-2 py-1 text-[11px] font-medium focus:outline-none ${meta.badgeClass}`}
                          >
                            {ALL_TODO_STATUSES.map((st) => (
                              <option
                                key={st}
                                value={st}
                                className="bg-card text-foreground"
                              >
                                {TODO_STATUS_META[st].label}
                              </option>
                            ))}
                          </select>
                          <button
                            type="button"
                            onClick={() => {
                              setEditingTodoId(item.id)
                              setEditingTodoText(item.title)
                            }}
                            className="flex h-6 w-6 items-center justify-center rounded-md text-muted-foreground/60 opacity-0 transition-opacity hover:bg-primary/10 hover:text-primary group-hover:opacity-100"
                            title="编辑标题"
                          >
                            <Pencil className="h-3 w-3" />
                          </button>
                          <button
                            type="button"
                            onClick={() => void handleDeleteTodo(item.id)}
                            className="flex h-6 w-6 items-center justify-center rounded-md text-muted-foreground/60 opacity-0 transition-opacity hover:bg-destructive/10 hover:text-destructive group-hover:opacity-100"
                            title="移除该待办"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        </div>
                      </div>
                    )
                  })
                ) : (
                  <div className="flex flex-col items-center justify-center rounded-xl border border-dashed border-border bg-background/50 px-4 py-10 text-center">
                    <ListChecks className="h-7 w-7 text-muted-foreground/60" />
                    <p className="mt-2 text-xs font-medium text-foreground/85">
                      {visibleTodos.length === 0
                        ? "暂无今日个人待办"
                        : "当前状态筛选下暂无待办事项"}
                    </p>
                    <p className="mt-1 max-w-sm text-[11px] text-muted-foreground">
                      点击右上角「动态生成待办」根据近期记录自动生成最相关待办，或直接在上方输入框手动添加。
                    </p>
                  </div>
                )}
                {statusFilter === "active" && filteredTodos.length > FOCUS_TODO_LIMIT && (
                  <button
                    type="button"
                    onClick={() => setExpandAllActiveTodos((prev) => !prev)}
                    className="w-full rounded-xl border border-dashed border-border/80 py-2 text-center text-xs font-medium text-muted-foreground transition-colors hover:border-primary/40 hover:text-primary"
                  >
                    {expandAllActiveTodos
                      ? `收起，仅聚焦最相关 ${FOCUS_TODO_LIMIT} 条`
                      : `展开其余 ${hiddenOverflowCount} 条较早待办（共 ${filteredTodos.length} 条）`}
                  </button>
                )}
              </div>
            </section>
          </div>

          {/* RIGHT COLUMN: Dynamic Governance Attention Status + Recently Active Wiki */}
          <div className="flex flex-col gap-5 lg:col-span-5">

            {/* Dynamic Governance & Attention Status */}
            <section className="rounded-2xl border border-border/80 bg-card p-5">
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-indigo-500/12 text-primary">
                    <ShieldCheck className="h-4 w-4" />
                  </span>
                  <div>
                    <h2 className="text-sm font-semibold text-foreground">动态治理关注状态</h2>
                    <p className="text-[11px] text-muted-foreground">
                      待审事项消化 · LLM 语义检查 · 定时全自动修复
                    </p>
                  </div>
                </div>
                <button
                  type="button"
                  onClick={handleRunGovernance}
                  disabled={runningGovernance}
                  className="flex items-center gap-1 rounded-lg border border-border px-2.5 py-1 text-xs font-medium text-foreground/85 hover:border-primary/40 hover:text-primary disabled:opacity-50"
                >
                  {runningGovernance ? (
                    <RefreshCw className="h-3 w-3 animate-spin" />
                  ) : (
                    <Play className="h-3 w-3" />
                  )}
                  <span>{runningGovernance ? "治理修复中..." : "立即全自动治理"}</span>
                </button>
              </div>

              <div className="border border-border/80 bg-background/80 mt-4 flex flex-wrap items-center justify-between gap-2 rounded-xl px-3.5 py-2.5">
                <button
                  type="button"
                  onClick={() => void handleToggleAutoPilotQuick()}
                  className="flex items-center gap-2 text-left"
                  title="点击切换定时全自动治理开关"
                >
                  <span
                    className={`h-2 w-2 rounded-full ${
                      (sagConfig?.autoPilotEnabled ?? autoPilot?.enabled)
                        ? "bg-emerald-500"
                        : "bg-muted-foreground/50"
                    }`}
                  />
                  <span className="text-xs font-medium text-foreground">
                    {(sagConfig?.autoPilotEnabled ?? autoPilot?.enabled)
                      ? "全自动托管运行中"
                      : "手动模式（点击开启自动修复）"}
                  </span>
                </button>
                <div className="flex items-center gap-2">
                  <select
                    aria-label="自动治理巡检周期"
                    value={sagConfig?.autoPilotIntervalMins ?? autoPilot?.intervalMins ?? 1440}
                    onChange={(e) => void handleChangeGovernanceInterval(Number(e.target.value) || 1440)}
                    className="rounded-md border border-border bg-card px-2 py-0.5 text-[11px] text-foreground"
                  >
                    {AUTONOMOUS_GOVERNANCE_INTERVAL_OPTIONS.map((opt) => (
                      <option key={opt.mins} value={opt.mins}>
                        {opt.label}
                      </option>
                    ))}
                  </select>
                  <button
                    type="button"
                    onClick={() => setActiveView("lint")}
                    className="text-[11px] font-medium text-primary hover:underline"
                  >
                    详情 →
                  </button>
                </div>
              </div>

              {governanceStep && (
                <div className="mt-2.5 rounded-lg border border-primary/25 bg-primary/5 px-3 py-1.5 text-[11px] text-primary">
                  {governanceStep}
                </div>
              )}

              <div className="mt-3 grid grid-cols-2 gap-2 sm:grid-cols-4">
                <button
                  type="button"
                  onClick={() => setActiveView("review")}
                  className="bg-background/70 rounded-xl border border-border/80 p-2.5 text-center hover:border-primary/35"
                >
                  <div
                    className={`text-base font-semibold ${
                      pendingReviews.length > 0
                        ? "text-amber-600 dark:text-amber-400"
                        : "text-emerald-600 dark:text-emerald-400"
                    }`}
                  >
                    {pendingReviews.length}
                  </div>
                  <div className="mt-0.5 text-[11px] text-muted-foreground">待审事项</div>
                </button>
                <button
                  type="button"
                  onClick={() => setActiveView("lint")}
                  className="bg-background/70 rounded-xl border border-border/80 p-2.5 text-center hover:border-primary/35"
                >
                  <div className="text-base font-semibold text-emerald-600 dark:text-emerald-400">
                    {autoGovStatus && autoGovStatus.totalRuns > 0
                      ? `${autoGovStatus.lastStructuralFixed + autoGovStatus.lastSemanticFixed}/${autoGovStatus.lastStructuralFound + autoGovStatus.lastSemanticFound}`
                      : "就绪"}
                  </div>
                  <div className="mt-0.5 text-[11px] text-muted-foreground">语义/结构已修</div>
                </button>
                <button
                  type="button"
                  onClick={() => setActiveView("lint")}
                  className="bg-background/70 rounded-xl border border-border/80 p-2.5 text-center hover:border-primary/35"
                >
                  <div className="text-base font-semibold text-foreground">
                    {attentionReport?.knowledgeGaps.length ?? 0}
                  </div>
                  <div className="mt-0.5 text-[11px] text-muted-foreground">知识缺口</div>
                </button>
                <button
                  type="button"
                  onClick={() => setActiveView("lint")}
                  className="bg-background/70 rounded-xl border border-border/80 p-2.5 text-center hover:border-primary/35"
                >
                  <div className="flex items-center justify-center gap-1 text-base font-semibold text-foreground">
                    <Link2 className="h-3.5 w-3.5 text-primary/70" />
                    <span>{attentionReport?.emergingLinks.length ?? 0}</span>
                  </div>
                  <div className="mt-0.5 text-[11px] text-muted-foreground">新兴关联</div>
                </button>
              </div>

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

              {(autoGovStatus?.lastRunAt || (autoPilot && autoPilot.totalRuns > 0)) && (
                <div className="mt-3.5 space-y-1 border-t border-border/70 pt-2.5 text-[11px] text-muted-foreground">
                  <div>
                    上次治理：{new Date(autoGovStatus?.lastRunAt ?? autoPilot?.lastRunAt ?? "").toLocaleString()}
                    {(sagConfig?.autoPilotEnabled ?? autoPilot?.enabled)
                      ? ` · 下次预计：${computeNextRunLabel(autoGovStatus?.lastRunAt ?? autoPilot?.lastRunAt, sagConfig?.autoPilotIntervalMins ?? autoPilot?.intervalMins)}`
                      : ""}
                  </div>
                  {autoGovStatus?.lastMessage && (
                    <div className="text-foreground/80">{autoGovStatus.lastMessage}</div>
                  )}
                  <div>
                    累计自动治理 {Math.max(autoPilot?.totalRuns ?? 0, autoGovStatus?.totalRuns ?? 0)} 轮 · 消化待审 {Math.max(autoPilot?.totalReviewsResolved ?? 0, autoGovStatus?.totalReviewsResolved ?? 0)} · 结构修复 {autoGovStatus?.totalStructuralFixed ?? 0} · LLM 语义修复 {autoGovStatus?.totalSemanticFixed ?? 0} · 自动建链 {autoPilot?.totalLinksApplied ?? 0}
                  </div>
                </div>
              )}
            </section>

            {/* Recently Active Wiki Pages */}
            <section className="rounded-2xl border border-border/80 bg-card p-5">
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
                    暂无 Wiki 页面，导入资料后即可自动编译生成知识页。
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
