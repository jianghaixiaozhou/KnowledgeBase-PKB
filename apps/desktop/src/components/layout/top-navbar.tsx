import { useState, useEffect, useCallback } from "react"
import {
  LayoutDashboard,
  BookOpen,
  Inbox,
  Settings,
  Search,
  Globe,
  MessageSquare,
  FileText,
  Network,
  ClipboardCheck,
  ClipboardList,
  Sparkles,
  RefreshCw,
  Cloud,
} from "lucide-react"
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from "@/components/ui/tooltip"
import { useWikiStore, type WikiState } from "@/stores/wiki-store"
import { useReviewStore } from "@/stores/review-store"
import { useResearchStore } from "@/stores/research-store"
import { useUpdateStore, hasAvailableUpdate } from "@/stores/update-store"
import { getCloudSyncStatus, runCloudSyncNow, type CloudSyncStatus } from "@/lib/cloud-sync"
import { useTranslation } from "react-i18next"
import {
  isResearchPanelVisible,
  nextResearchPanelNavState,
} from "./research-panel-nav"

type NavView = WikiState["activeView"]
type PrimaryGroup = "workbench" | "knowledge" | "settings"

function getPrimaryGroup(view: NavView): PrimaryGroup {
  switch (view) {
    case "today":
    case "chat":
    case "search":
      return "workbench"
    case "wiki":
    case "sources":
    case "graph":
    case "lint":
    case "review":
    case "skills":
      return "knowledge"
    case "settings":
      return "settings"
    default:
      return "workbench"
  }
}

export function TopNavbar() {
  const { t } = useTranslation()
  const project = useWikiStore((s) => s.project)
  const activeView = useWikiStore((s) => s.activeView)
  const setActiveView = useWikiStore((s) => s.setActiveView)
  const bumpDataVersion = useWikiStore((s) => s.bumpDataVersion)
  const pendingCount = useReviewStore((s) => s.items.filter((i) => !i.resolved).length)
  const researchPanelOpen = useResearchStore((s) => s.panelOpen)
  const researchActiveCount = useResearchStore((s) =>
    s.tasks.filter((task) => task.status !== "done" && task.status !== "error").length,
  )
  const toggleResearchPanel = useResearchStore((s) => s.setPanelOpen)
  const updateAvailable = useUpdateStore((s) => hasAvailableUpdate(s))

  const [daemonStatus, setDaemonStatus] = useState<string>("starting")
  const [cloudStatus, setCloudStatus] = useState<CloudSyncStatus | null>(null)
  const [syncingNow, setSyncingNow] = useState(false)
  const [syncToast, setSyncToast] = useState<string | null>(null)

  const refreshStatuses = useCallback(async () => {
    try {
      const { clipServerStatus } = await import("@/commands/fs")
      const status = await clipServerStatus()
      setDaemonStatus(status)
    } catch {
      setDaemonStatus("error")
    }
    if (project?.path) {
      try {
        const cs = await getCloudSyncStatus(project.path)
        setCloudStatus(cs)
      } catch {
        setCloudStatus(null)
      }
    }
  }, [project?.path])

  useEffect(() => {
    void refreshStatuses()
    const interval = setInterval(() => {
      if (document.hidden || !document.hasFocus()) return
      void refreshStatuses()
    }, 60000)
    const onFocus = () => {
      if (!document.hidden) void refreshStatuses()
    }
    window.addEventListener("focus", onFocus)
    return () => {
      clearInterval(interval)
      window.removeEventListener("focus", onFocus)
    }
  }, [refreshStatuses])

  const handleQuickCloudSync = useCallback(async () => {
    if (!project?.path) return
    if (!cloudStatus?.enabled) {
      setActiveView("settings")
      return
    }
    if (syncingNow) return
    setSyncingNow(true)
    try {
      const report = await runCloudSyncNow(project.path)
      setSyncToast(
        report.ok
          ? `云同步完成 · 新增 ${report.downloaded} / 更新 ${report.updated}`
          : report.message || "云同步异常",
      )
      bumpDataVersion()
      await refreshStatuses()
    } catch (err) {
      setSyncToast(`同步失败：${String(err)}`)
    } finally {
      setSyncingNow(false)
      setTimeout(() => setSyncToast(null), 3500)
    }
  }, [project?.path, cloudStatus?.enabled, syncingNow, setActiveView, bumpDataVersion, refreshStatuses])

  const handleResearchPanelToggle = () => {
    const next = nextResearchPanelNavState(activeView, researchPanelOpen)
    if (next.activeView !== activeView) setActiveView(next.activeView)
    toggleResearchPanel(next.researchPanelOpen)
  }

  const primaryGroup = getPrimaryGroup(activeView)
  const researchVisible = isResearchPanelVisible(activeView, researchPanelOpen)

  const isCloudHealthy = cloudStatus?.enabled && !cloudStatus.lastError
  const isCloudError = cloudStatus?.enabled && Boolean(cloudStatus.lastError)
  const isSyncPulse = syncingNow || Boolean(cloudStatus?.running)
  const dotClass = isSyncPulse
    ? "bg-emerald-400"
    : isCloudError
      ? "bg-amber-500"
      : isCloudHealthy || daemonStatus === "running"
        ? "bg-emerald-500"
        : daemonStatus === "starting"
          ? "bg-amber-400"
          : "bg-red-500"

  const statusTooltip = (() => {
    const parts: string[] = []
    if (cloudStatus?.enabled) {
      if (isSyncPulse) {
        parts.push("云同步运行中...")
      } else if (cloudStatus.lastError) {
        parts.push(`云同步异常：${cloudStatus.lastError}`)
      } else {
        parts.push(
          `云同步正常（已同步 ${cloudStatus.syncedFileCount} 份${
            cloudStatus.lastSyncAt ? ` · 上次 ${cloudStatus.lastSyncAt}` : ""
          }）· 点击立即同步`,
        )
      }
    } else {
      parts.push("云同步未启用（点击前往设置）")
    }
    if (daemonStatus === "running") {
      parts.push("本地剪藏服务运行中")
    } else if (daemonStatus === "port_conflict") {
      parts.push("19827 端口冲突")
    }
    return parts.join(" · ")
  })()

  const primaryTabs: {
    id: Exclude<PrimaryGroup, "settings">
    label: string
    defaultView: NavView
    icon: typeof LayoutDashboard
    badge?: number
  }[] = [
    { id: "workbench", label: "工作台", defaultView: "today", icon: LayoutDashboard },
    {
      id: "knowledge",
      label: "知识库",
      defaultView: "wiki",
      icon: BookOpen,
      badge: pendingCount > 0 ? pendingCount : undefined,
    },
  ]

  const subTabsByGroup: Record<
    Exclude<PrimaryGroup, "settings">,
    { view: NavView; label: string; icon: typeof FileText; badge?: number }[]
  > = {
    workbench: [
      { view: "today", label: "今日工作台", icon: LayoutDashboard },
      { view: "chat", label: "AI 问答", icon: MessageSquare },
      { view: "search", label: "全文检索", icon: Search },
    ],
    knowledge: [
      { view: "wiki", label: "Wiki", icon: FileText },
      { view: "sources", label: "资料与日报", icon: Inbox },
      { view: "graph", label: "图谱", icon: Network },
      { view: "lint", label: "治理", icon: ClipboardCheck },
      { view: "review", label: "待审核", icon: ClipboardList, badge: pendingCount > 0 ? pendingCount : undefined },
      { view: "skills", label: "技能", icon: Sparkles },
    ],
  }

  return (
    <TooltipProvider delay={280}>
      {/* Compact Single-Row 44px Top Navigation Bar (saves 44px vertical space) */}
      <header className="flex h-11 shrink-0 select-none items-center justify-between gap-2 border-b border-border bg-card px-3">
        {/* Left: Primary Tabs + Active Group Sub-Tabs inline on a single row */}
        <div className="flex min-w-0 flex-1 items-center gap-2 overflow-x-auto">
          <nav className="flex shrink-0 items-center gap-0.5 rounded-lg bg-muted/65 p-0.5 ring-1 ring-border/50">
            {primaryTabs.map(({ id, label, defaultView, icon: Icon, badge }) => {
              const isActive = primaryGroup === id
              return (
                <button
                  key={id}
                  type="button"
                  onClick={() => {
                    if (primaryGroup !== id) {
                      setActiveView(defaultView)
                    } else if (id === "workbench" && activeView !== "today") {
                      setActiveView("today")
                    } else if (id === "knowledge" && activeView !== "wiki") {
                      setActiveView("wiki")
                    }
                  }}
                  className={`relative flex items-center gap-1.5 rounded-md px-2.5 py-1 text-xs transition-all ${
                    isActive
                      ? "bg-card font-semibold text-primary shadow-xs ring-1 ring-border/70"
                      : "font-medium text-muted-foreground hover:text-foreground"
                  }`}
                >
                  <Icon className="h-3.5 w-3.5" />
                  <span>{label}</span>
                  {badge !== undefined && primaryGroup !== "knowledge" && (
                    <span className="ml-0.5 inline-flex h-4 min-w-4 items-center justify-center rounded-full bg-amber-500/15 px-1 text-[10px] font-semibold text-amber-700 dark:text-amber-400">
                      {badge > 99 ? "99+" : badge}
                    </span>
                  )}
                </button>
              )
            })}
          </nav>

          {primaryGroup !== "settings" && (
            <>
              <span className="h-4 w-px shrink-0 bg-border/80" />
              <div className="flex items-center gap-0.5">
                {subTabsByGroup[primaryGroup].map(({ view, label, icon: Icon, badge }) => {
                  const isSubActive = activeView === view
                  return (
                    <button
                      key={view}
                      type="button"
                      onClick={() => setActiveView(view)}
                      className={`flex shrink-0 items-center gap-1.5 rounded-md px-2 py-1 text-xs transition-colors ${
                        isSubActive
                          ? "bg-primary/8 font-medium text-primary"
                          : "text-muted-foreground hover:bg-muted/70 hover:text-foreground"
                      }`}
                    >
                      <Icon className="h-3.5 w-3.5" />
                      <span>{label}</span>
                      {badge !== undefined && (
                        <span className="rounded-full bg-amber-500/15 px-1.5 py-0.2 text-[10px] font-semibold text-amber-700 dark:text-amber-400">
                          {badge}
                        </span>
                      )}
                    </button>
                  )
                })}
              </div>
            </>
          )}
        </div>

        {/* Right: Contextual Actions + Cloud Sync Green Dot + Settings */}
        <div className="flex shrink-0 items-center gap-1.5">
          {syncToast && (
            <span className="hidden rounded-md bg-emerald-500/10 px-2 py-0.5 text-[11px] font-medium text-emerald-700 dark:text-emerald-400 md:inline-block">
              {syncToast}
            </span>
          )}

          {activeView === "sources" && (
            <button
              type="button"
              onClick={handleQuickCloudSync}
              disabled={syncingNow}
              className="flex items-center gap-1 rounded-md border border-border/80 bg-background px-2 py-1 text-xs font-medium text-foreground/85 transition-colors hover:border-primary/40 hover:text-primary disabled:opacity-50"
            >
              {syncingNow ? (
                <RefreshCw className="h-3 w-3 animate-spin" />
              ) : (
                <Cloud className="h-3.5 w-3.5 text-emerald-600" />
              )}
              <span>{cloudStatus?.enabled ? "立即云同步" : "配置云同步"}</span>
            </button>
          )}

          {primaryGroup !== "settings" && (
            <button
              type="button"
              onClick={handleResearchPanelToggle}
              className={`relative flex items-center gap-1 rounded-md px-2 py-1 text-xs transition-colors ${
                researchVisible
                  ? "bg-primary/10 font-medium text-primary ring-1 ring-primary/25"
                  : "text-muted-foreground hover:bg-muted/70 hover:text-foreground"
              }`}
              title={t("research.title")}
            >
              <Globe className="h-3.5 w-3.5" />
              <span>深研</span>
              {researchActiveCount > 0 && (
                <span className="h-1.5 w-1.5 rounded-full bg-primary" />
              )}
            </button>
          )}

          <span className="mx-0.5 h-4 w-px bg-border/80" />

          {/* Cloud Sync Status Green Dot */}
          <Tooltip>
            <TooltipTrigger
              onClick={handleQuickCloudSync}
              className="flex h-7 items-center gap-1 rounded-md px-1.5 text-xs text-muted-foreground transition-colors hover:bg-muted/80 hover:text-foreground"
              aria-label="云同步状态"
            >
              <span className={`h-2 w-2 rounded-full ${dotClass}`} />
              {syncingNow && <RefreshCw className="h-3 w-3 animate-spin text-primary" />}
            </TooltipTrigger>
            <TooltipContent side="bottom" className="max-w-xs">
              {syncToast ?? statusTooltip}
            </TooltipContent>
          </Tooltip>

          {/* Settings */}
          <Tooltip>
            <TooltipTrigger
              onClick={() => setActiveView("settings")}
              className={`relative flex h-7 w-7 items-center justify-center rounded-md transition-colors ${
                activeView === "settings"
                  ? "bg-primary/10 text-primary ring-1 ring-primary/25"
                  : "text-muted-foreground hover:bg-muted/80 hover:text-foreground"
              }`}
              aria-label={t("nav.settings")}
            >
              <Settings className="h-4 w-4" />
              {updateAvailable && (
                <span
                  className="absolute right-1 top-1 h-2 w-2 rounded-full bg-red-500 ring-2 ring-card"
                  title={t("nav.updateAvailable")}
                />
              )}
            </TooltipTrigger>
            <TooltipContent side="bottom">
              {t("nav.settings")}
              {t("nav.settingsShortcut")}
              {updateAvailable ? t("nav.updateAvailableSuffix") : ""}
            </TooltipContent>
          </Tooltip>
        </div>
      </header>
    </TooltipProvider>
  )
}
