import { useState, useEffect, useCallback } from "react"
import {
  LayoutDashboard,
  BookOpen,
  Inbox,
  ShieldCheck,
  Settings,
  Search,
  ArrowLeftRight,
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
import logoImg from "@/assets/logo.jpg"
import {
  isResearchPanelVisible,
  nextResearchPanelNavState,
} from "./research-panel-nav"

type NavView = WikiState["activeView"]
type PrimaryGroup = "workbench" | "knowledge" | "intake" | "governance" | "settings"

function getPrimaryGroup(view: NavView): PrimaryGroup {
  switch (view) {
    case "today":
    case "chat":
    case "search":
      return "workbench"
    case "wiki":
    case "graph":
      return "knowledge"
    case "sources":
      return "intake"
    case "lint":
    case "review":
    case "skills":
      return "governance"
    case "settings":
      return "settings"
    default:
      return "workbench"
  }
}

interface TopNavbarProps {
  onSwitchProject: () => void
  onOpenCommandPalette: () => void
}

export function TopNavbar({ onSwitchProject, onOpenCommandPalette }: TopNavbarProps) {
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

  const isMac =
    typeof document !== "undefined" &&
    document.documentElement.classList.contains("platform-macos")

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
      void refreshStatuses()
    }, 30000)
    return () => clearInterval(interval)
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

  // Cloud sync dot color & tooltip
  const isCloudHealthy = cloudStatus?.enabled && !cloudStatus.lastError
  const isCloudError = cloudStatus?.enabled && Boolean(cloudStatus.lastError)
  const isSyncPulse = syncingNow || Boolean(cloudStatus?.running)
  const dotClass = isSyncPulse
    ? "bg-emerald-400 animate-pulse"
    : isCloudError
      ? "bg-amber-500"
      : isCloudHealthy || daemonStatus === "running"
        ? "bg-emerald-500"
        : daemonStatus === "starting"
          ? "bg-amber-400 animate-pulse"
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
    { id: "knowledge", label: "知识库", defaultView: "wiki", icon: BookOpen },
    { id: "intake", label: "日报接入", defaultView: "sources", icon: Inbox },
    {
      id: "governance",
      label: "动态治理",
      defaultView: "lint",
      icon: ShieldCheck,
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
      { view: "wiki", label: "Wiki 页面", icon: FileText },
      { view: "graph", label: "知识图谱", icon: Network },
    ],
    intake: [
      { view: "sources", label: "资料与手机日报", icon: Inbox },
    ],
    governance: [
      { view: "lint", label: "动态治理 & Lint", icon: ClipboardCheck },
      { view: "review", label: "待审核", icon: ClipboardList, badge: pendingCount > 0 ? pendingCount : undefined },
      { view: "skills", label: "技能管理", icon: Sparkles },
    ],
  }

  return (
    <TooltipProvider delay={280}>
      <header className="shrink-0 select-none">
        {/* 52px Full-Width Primary Top Bar */}
        <div className="flex h-[52px] items-center justify-between gap-3 border-b border-border bg-card/95 px-4 backdrop-blur-xs">
          {/* Left: ArkMind Logo + Knowledge Base Switcher */}
          <div className="flex min-w-0 shrink-0 items-center gap-2.5">
            <button
              type="button"
              onClick={() => setActiveView("today")}
              className="flex items-center gap-2 rounded-lg py-1 pr-1.5 transition-opacity hover:opacity-85"
              title="返回今日工作台"
            >
              <img
                src={logoImg}
                alt="ArkMind"
                className="h-7 w-7 rounded-[24%] shadow-xs ring-1 ring-border/70"
              />
              <span className="text-[14px] font-semibold tracking-tight text-foreground">
                ArkMind
              </span>
            </button>

            <span className="h-4 w-px bg-border/90" />

            <Tooltip>
              <TooltipTrigger
                onClick={onSwitchProject}
                className="flex max-w-[170px] items-center gap-1.5 rounded-lg border border-transparent px-2 py-1 text-xs font-medium text-muted-foreground transition-colors hover:border-border/80 hover:bg-muted/70 hover:text-foreground"
              >
                <span className="truncate">{project?.name ?? "未选择知识库"}</span>
                <ArrowLeftRight className="h-3 w-3 shrink-0 opacity-70" />
              </TooltipTrigger>
              <TooltipContent side="bottom">{t("nav.switchProject")}</TooltipContent>
            </Tooltip>
          </div>

          {/* Center: Ctrl+K Global Search / Ask Capsule */}
          <div className="flex min-w-0 flex-1 justify-center px-2">
            <button
              type="button"
              onClick={onOpenCommandPalette}
              className="group flex h-[34px] w-full max-w-[390px] items-center gap-2.5 rounded-full border border-border/90 bg-background/90 px-3.5 text-left text-xs text-muted-foreground shadow-[0_1px_2px_rgba(0,0,0,0.03)] transition-all hover:border-primary/40 hover:bg-card hover:text-foreground"
            >
              <Search className="h-3.5 w-3.5 shrink-0 text-muted-foreground transition-colors group-hover:text-primary" />
              <span className="min-w-0 flex-1 truncate">
                检索知识库、日报，或向 AI 提问...
              </span>
              <kbd className="hidden shrink-0 items-center rounded-md border border-border/80 bg-muted/70 px-1.5 py-0.5 font-mono text-[10px] font-medium text-muted-foreground sm:inline-flex">
                {isMac ? "⌘K" : "Ctrl K"}
              </kbd>
            </button>
          </div>

          {/* Right: 4 Primary Tabs + Cloud Sync Green Dot + Settings */}
          <div className="flex shrink-0 items-center gap-1.5">
            <nav className="flex items-center gap-0.5 rounded-xl bg-muted/60 p-0.5 ring-1 ring-border/50">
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
                      }
                    }}
                    className={`relative flex items-center gap-1.5 rounded-[10px] px-2.5 py-1.5 text-xs transition-all ${
                      isActive
                        ? "bg-card font-semibold text-primary shadow-xs ring-1 ring-border/70"
                        : "font-medium text-muted-foreground hover:text-foreground"
                    }`}
                  >
                    <Icon className="h-3.5 w-3.5" />
                    <span>{label}</span>
                    {badge !== undefined && (
                      <span className="ml-0.5 inline-flex h-4 min-w-4 items-center justify-center rounded-full bg-amber-500/15 px-1 text-[10px] font-semibold text-amber-700 dark:text-amber-400">
                        {badge > 99 ? "99+" : badge}
                      </span>
                    )}
                  </button>
                )
              })}
            </nav>

            <span className="mx-0.5 h-4 w-px bg-border/80" />

            {/* Cloud Sync Status Green Dot */}
            <Tooltip>
              <TooltipTrigger
                onClick={handleQuickCloudSync}
                className="flex h-8 items-center gap-1.5 rounded-lg px-2 text-xs text-muted-foreground transition-colors hover:bg-muted/80 hover:text-foreground"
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
                className={`relative flex h-8 w-8 items-center justify-center rounded-lg transition-colors ${
                  activeView === "settings"
                    ? "bg-primary/10 text-primary ring-1 ring-primary/25"
                    : "text-muted-foreground hover:bg-muted/80 hover:text-foreground"
                }`}
                aria-label={t("nav.settings")}
              >
                <Settings className="h-4 w-4" />
                {updateAvailable && (
                  <span
                    className="absolute right-1.5 top-1.5 h-2 w-2 rounded-full bg-red-500 ring-2 ring-card"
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
        </div>

        {/* Sleek Secondary Sub-Navigation Bar (converges all existing sub-views) */}
        {primaryGroup !== "settings" && (
          <div className="flex h-9 items-center justify-between border-b border-border/70 bg-sidebar/65 px-4 text-xs">
            <div className="flex items-center gap-1">
              {subTabsByGroup[primaryGroup].map(({ view, label, icon: Icon, badge }) => {
                const isSubActive = activeView === view
                return (
                  <button
                    key={view}
                    type="button"
                    onClick={() => setActiveView(view)}
                    className={`flex items-center gap-1.5 rounded-md px-2.5 py-1 transition-colors ${
                      isSubActive
                        ? "bg-card font-medium text-primary shadow-[0_1px_2px_rgba(0,0,0,0.03)] ring-1 ring-border/70"
                        : "text-muted-foreground hover:bg-card/60 hover:text-foreground"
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

            {/* Contextual Right Actions per Primary Tab */}
            <div className="flex items-center gap-2">
              {syncToast && (
                <span className="rounded-md bg-emerald-500/10 px-2 py-0.5 text-[11px] font-medium text-emerald-700 dark:text-emerald-400">
                  {syncToast}
                </span>
              )}

              {(primaryGroup === "knowledge" || primaryGroup === "workbench") && (
                <button
                  type="button"
                  onClick={handleResearchPanelToggle}
                  className={`relative flex items-center gap-1.5 rounded-md px-2.5 py-1 transition-colors ${
                    researchVisible
                      ? "bg-primary/10 font-medium text-primary ring-1 ring-primary/25"
                      : "text-muted-foreground hover:bg-card/70 hover:text-foreground"
                  }`}
                  title={t("research.title")}
                >
                  <Globe className="h-3.5 w-3.5" />
                  <span>深度研究</span>
                  {researchActiveCount > 0 && (
                    <span className="h-1.5 w-1.5 rounded-full bg-primary" />
                  )}
                </button>
              )}

              {primaryGroup === "intake" && (
                <button
                  type="button"
                  onClick={handleQuickCloudSync}
                  disabled={syncingNow}
                  className="flex items-center gap-1.5 rounded-md border border-border/80 bg-card px-2.5 py-1 font-medium text-foreground/85 transition-colors hover:border-primary/40 hover:text-primary disabled:opacity-50"
                >
                  {syncingNow ? (
                    <RefreshCw className="h-3 w-3 animate-spin" />
                  ) : (
                    <Cloud className="h-3.5 w-3.5 text-emerald-600" />
                  )}
                  <span>{cloudStatus?.enabled ? "立即云同步" : "配置手机云同步"}</span>
                </button>
              )}
            </div>
          </div>
        )}
      </header>
    </TooltipProvider>
  )
}
