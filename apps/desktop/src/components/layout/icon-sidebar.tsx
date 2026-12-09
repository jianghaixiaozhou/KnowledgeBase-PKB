import { useState, useEffect } from "react"
import {
  FileText,
  FolderOpen,
  Search,
  Network,
  ClipboardCheck,
  Settings,
  ArrowLeftRight,
  ClipboardList,
  Globe,
  MessageSquare,
  Sparkles,
} from "lucide-react"
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from "@/components/ui/tooltip"
import { useWikiStore } from "@/stores/wiki-store"
import { useReviewStore } from "@/stores/review-store"
import { useResearchStore } from "@/stores/research-store"
import { useUpdateStore, hasAvailableUpdate } from "@/stores/update-store"
import { useTranslation } from "react-i18next"
import logoImg from "@/assets/logo.jpg"
import type { WikiState } from "@/stores/wiki-store"
import {
  isResearchPanelVisible,
  nextResearchPanelNavState,
} from "./research-panel-nav"

type NavView = WikiState["activeView"]

interface NavItem {
  view: NavView
  icon: typeof FileText
  labelKey: string
  shortLabel: string
}

const CONSUME_SEARCH_ITEMS: NavItem[] = [
  { view: "chat", icon: MessageSquare, labelKey: "nav.chat", shortLabel: "问答" },
  { view: "search", icon: Search, labelKey: "nav.search", shortLabel: "检索" },
  { view: "wiki", icon: FileText, labelKey: "nav.wiki", shortLabel: "知识" },
  { view: "graph", icon: Network, labelKey: "nav.graph", shortLabel: "图谱" },
]

const CAPTURE_ITEMS: NavItem[] = [
  { view: "sources", icon: FolderOpen, labelKey: "nav.sources", shortLabel: "接入" },
]

const GOVERN_ITEMS: NavItem[] = [
  { view: "lint", icon: ClipboardCheck, labelKey: "nav.lint", shortLabel: "治理" },
  { view: "review", icon: ClipboardList, labelKey: "nav.review", shortLabel: "审核" },
  { view: "skills", icon: Sparkles, labelKey: "nav.skills", shortLabel: "技能" },
]

interface IconSidebarProps {
  onSwitchProject: () => void
}

export function IconSidebar({ onSwitchProject }: IconSidebarProps) {
  const { t } = useTranslation()
  const activeView = useWikiStore((s) => s.activeView)
  const setActiveView = useWikiStore((s) => s.setActiveView)
  const pendingCount = useReviewStore((s) => s.items.filter((i) => !i.resolved).length)
  const researchPanelOpen = useResearchStore((s) => s.panelOpen)
  const researchActiveCount = useResearchStore((s) =>
    s.tasks.filter((task) => task.status !== "done" && task.status !== "error").length,
  )
  const toggleResearchPanel = useResearchStore((s) => s.setPanelOpen)
  const updateAvailable = useUpdateStore((s) => hasAvailableUpdate(s))

  const [daemonStatus, setDaemonStatus] = useState<string>("starting")
  useEffect(() => {
    const check = async () => {
      try {
        const { clipServerStatus } = await import("@/commands/fs")
        const status = await clipServerStatus()
        setDaemonStatus(status)
      } catch {
        setDaemonStatus("error")
      }
    }
    check()
    const interval = setInterval(() => {
      if (document.hidden || !document.hasFocus()) return
      void check()
    }, 60000)
    return () => clearInterval(interval)
  }, [])

  function handleResearchPanelToggle() {
    const next = nextResearchPanelNavState(activeView, researchPanelOpen)
    if (next.activeView !== activeView) setActiveView(next.activeView)
    toggleResearchPanel(next.researchPanelOpen)
  }

  const renderNavItem = ({ view, icon: Icon, labelKey, shortLabel }: NavItem) => {
    const isActive = activeView === view
    return (
      <Tooltip key={view}>
        <TooltipTrigger
          onClick={() => setActiveView(view)}
          className={`group relative flex w-14 flex-col items-center justify-center gap-0.5 rounded-xl py-1.5 transition-all ${
            isActive
              ? "bg-card text-primary shadow-xs ring-1 ring-border/80"
              : "text-muted-foreground hover:bg-card/60 hover:text-foreground"
          }`}
        >
          <Icon className={`h-[18px] w-[18px] transition-transform ${isActive ? "scale-[1.03]" : ""}`} />
          <span className={`text-[10px] leading-tight ${isActive ? "font-semibold text-primary" : "font-medium"}`}>
            {shortLabel}
          </span>
          {view === "review" && pendingCount > 0 && (
            <span
              className="absolute right-1.5 top-1 h-2 w-2 rounded-full bg-amber-500 ring-2 ring-sidebar"
              title={`${pendingCount} 项待审核`}
            />
          )}
        </TooltipTrigger>
        <TooltipContent side="right">
          {t(labelKey)}
          {view === "review" && pendingCount > 0 && ` (${pendingCount})`}
        </TooltipContent>
      </Tooltip>
    )
  }

  const researchVisible = isResearchPanelVisible(activeView, researchPanelOpen)

  return (
    <TooltipProvider delay={300}>
      <div className="flex h-full w-[70px] shrink-0 flex-col items-center border-r border-sidebar-border bg-sidebar py-3 select-none">
        {/* ArkMind Brand Mark */}
        <div className="mb-3 flex flex-col items-center gap-1">
          <img
            src={logoImg}
            alt="ArkMind"
            className="h-9 w-9 rounded-[24%] shadow-xs ring-1 ring-border/60"
          />
          <span className="text-[10px] font-semibold tracking-tight text-foreground/80">
            ArkMind
          </span>
        </div>

        {/* Core Pillars Navigation */}
        <div className="flex flex-1 flex-col items-center gap-1 overflow-y-auto px-1">
          {CONSUME_SEARCH_ITEMS.map(renderNavItem)}

          <div className="my-1.5 h-px w-8 bg-border/80" />

          {CAPTURE_ITEMS.map(renderNavItem)}
          <Tooltip>
            <TooltipTrigger
              onClick={handleResearchPanelToggle}
              className={`group relative flex w-14 flex-col items-center justify-center gap-0.5 rounded-xl py-1.5 transition-all ${
                researchVisible
                  ? "bg-card text-primary shadow-xs ring-1 ring-border/80"
                  : "text-muted-foreground hover:bg-card/60 hover:text-foreground"
              }`}
            >
              <Globe className="h-[18px] w-[18px]" />
              <span className={`text-[10px] leading-tight ${researchVisible ? "font-semibold text-primary" : "font-medium"}`}>
                深研
              </span>
              {researchActiveCount > 0 && (
                <span className="absolute right-1.5 top-1 h-2 w-2 rounded-full bg-primary ring-2 ring-sidebar" />
              )}
            </TooltipTrigger>
            <TooltipContent side="right">{t("research.title")}</TooltipContent>
          </Tooltip>

          <div className="my-1.5 h-px w-8 bg-border/80" />

          {GOVERN_ITEMS.map(renderNavItem)}
        </div>

        {/* Bottom: service status + settings + switch vault */}
        <div className="mt-2 flex flex-col items-center gap-1 border-t border-border/70 pt-2">
          <Tooltip>
            <TooltipTrigger className="flex h-5 w-5 items-center justify-center">
              <span
                className={`h-2 w-2 rounded-full ${
                  daemonStatus === "running"
                    ? "bg-emerald-500"
                    : daemonStatus === "starting"
                      ? "bg-amber-400"
                      : "bg-red-500"
                }`}
              />
            </TooltipTrigger>
            <TooltipContent side="right">
              {daemonStatus === "running" && "剪藏与本地服务运行中"}
              {daemonStatus === "starting" && "本地服务启动中..."}
              {daemonStatus === "port_conflict" && "19827 端口被占用，网页剪藏不可用"}
              {daemonStatus === "error" && "本地服务异常，正在重试..."}
            </TooltipContent>
          </Tooltip>

          <Tooltip>
            <TooltipTrigger
              onClick={() => setActiveView("settings")}
              className={`relative flex w-14 flex-col items-center justify-center gap-0.5 rounded-xl py-1.5 transition-all ${
                activeView === "settings"
                  ? "bg-card text-primary shadow-xs ring-1 ring-border/80"
                  : "text-muted-foreground hover:bg-card/60 hover:text-foreground"
              }`}
            >
              <Settings className="h-[18px] w-[18px]" />
              <span className={`text-[10px] leading-tight ${activeView === "settings" ? "font-semibold text-primary" : "font-medium"}`}>
                设置
              </span>
              {updateAvailable && (
                <span
                  className="absolute right-2 top-1 h-2 w-2 rounded-full bg-red-500 ring-2 ring-sidebar"
                  title={t("nav.updateAvailable")}
                />
              )}
            </TooltipTrigger>
            <TooltipContent side="right">
              {t("nav.settings")}
              {t("nav.settingsShortcut")}
              {updateAvailable ? t("nav.updateAvailableSuffix") : ""}
            </TooltipContent>
          </Tooltip>

          <Tooltip>
            <TooltipTrigger
              onClick={onSwitchProject}
              className="flex w-14 flex-col items-center justify-center gap-0.5 rounded-xl py-1.5 text-muted-foreground transition-all hover:bg-card/60 hover:text-foreground"
            >
              <ArrowLeftRight className="h-[17px] w-[17px]" />
              <span className="text-[10px] font-medium leading-tight">切换</span>
            </TooltipTrigger>
            <TooltipContent side="right">{t("nav.switchProject")}</TooltipContent>
          </Tooltip>
        </div>
      </div>
    </TooltipProvider>
  )
}
