import { Suspense, lazy, useEffect, useState } from "react"
import { useWikiStore } from "@/stores/wiki-store"
import { TodayWorkbench } from "@/components/workbench/today-workbench"

const ChatPanel = lazy(() =>
  import("@/components/chat/chat-panel").then((m) => ({ default: m.ChatPanel })),
)
const SettingsView = lazy(() =>
  import("@/components/settings/settings-view").then((m) => ({ default: m.SettingsView })),
)
const SkillsSection = lazy(() =>
  import("@/components/settings/sections/skills-section").then((m) => ({ default: m.SkillsSection })),
)
const SourcesView = lazy(() =>
  import("@/components/sources/sources-view").then((m) => ({ default: m.SourcesView })),
)
const ReviewView = lazy(() =>
  import("@/components/review/review-view").then((m) => ({ default: m.ReviewView })),
)
const LintView = lazy(() =>
  import("@/components/lint/lint-view").then((m) => ({ default: m.LintView })),
)
const SearchView = lazy(() =>
  import("@/components/search/search-view").then((m) => ({ default: m.SearchView })),
)
const GraphView = lazy(() =>
  import("@/components/graph/graph-view").then((m) => ({ default: m.GraphView })),
)
const PreviewPanel = lazy(() =>
  import("./preview-panel").then((m) => ({ default: m.PreviewPanel })),
)

const SOURCES_IDLE_UNMOUNT_MS = 60_000

function ViewLoadingFallback() {
  return (
    <div className="flex h-full items-center justify-center text-xs text-muted-foreground">
      Loading...
    </div>
  )
}

export function ContentArea({ onSwitchProject }: { onSwitchProject?: () => void }) {
  const activeView = useWikiStore((s) => s.activeView)

  // Keep SourcesView mounted briefly while previewing a source so returning is
  // instant, but unmount after 60s away to reclaim DOM/memory.
  const [hasMountedSources, setHasMountedSources] = useState(activeView === "sources")

  useEffect(() => {
    if (activeView === "sources") {
      setHasMountedSources(true)
      return
    }
    if (!hasMountedSources) return
    const timer = window.setTimeout(() => {
      setHasMountedSources(false)
    }, SOURCES_IDLE_UNMOUNT_MS)
    return () => window.clearTimeout(timer)
  }, [activeView, hasMountedSources])

  if (hasMountedSources || activeView === "sources") {
    return (
      <Suspense fallback={<ViewLoadingFallback />}>
        <div className={activeView === "sources" ? "h-full" : "hidden"}>
          <SourcesView />
        </div>
        {activeView !== "sources" && (
          <ActiveContent activeView={activeView} onSwitchProject={onSwitchProject} />
        )}
      </Suspense>
    )
  }

  return (
    <Suspense fallback={<ViewLoadingFallback />}>
      <ActiveContent activeView={activeView} onSwitchProject={onSwitchProject} />
    </Suspense>
  )
}

function ActiveContent({
  activeView,
  onSwitchProject,
}: {
  activeView: ReturnType<typeof useWikiStore.getState>["activeView"]
  onSwitchProject?: () => void
}) {
  switch (activeView) {
    case "today":
      return <TodayWorkbench />
    case "chat":
      return <ChatPanel />
    case "wiki":
      return <PreviewPanel />
    case "settings":
      return <SettingsView onSwitchProject={onSwitchProject} />
    case "skills":
      return <SkillsView />
    case "sources":
      return null
    case "review":
      return <ReviewView />
    case "lint":
      return <LintView />
    case "search":
      return <SearchView />
    case "graph":
      return <GraphView />
    default:
      return <TodayWorkbench />
  }
}

function SkillsView() {
  return (
    <div className="h-full overflow-y-auto px-8 py-6">
      <div className="mx-auto max-w-3xl">
        <SkillsSection />
      </div>
    </div>
  )
}
