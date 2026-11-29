import { useState, useEffect, useMemo, useRef, useCallback } from "react"
import {
  Search,
  MessageSquare,
  FileText,
  LayoutDashboard,
  Network,
  Inbox,
  ShieldCheck,
  ClipboardList,
  Sparkles,
  Settings,
  Globe,
  CornerDownLeft,
  X,
} from "lucide-react"
import { useWikiStore, type WikiState } from "@/stores/wiki-store"
import { useResearchStore } from "@/stores/research-store"
import { searchWiki, type SearchResult } from "@/lib/search"
import { normalizePath } from "@/lib/path-utils"
import type { FileNode } from "@/types/wiki"
import { nextResearchPanelNavState } from "./research-panel-nav"

interface CommandPaletteProps {
  open: boolean
  onOpenChange: (open: boolean) => void
}

interface QuickItem {
  id: string
  kind: "action" | "result" | "nav"
  title: string
  subtitle?: string
  icon: typeof Search
  onSelect: () => void
}

function flattenMarkdownFiles(nodes: FileNode[], limit = 120): FileNode[] {
  const out: FileNode[] = []
  const walk = (list: FileNode[]) => {
    for (const node of list) {
      if (out.length >= limit) return
      if (node.is_dir && node.children) {
        walk(node.children)
      } else if (!node.is_dir && node.name.toLowerCase().endsWith(".md")) {
        out.push(node)
      }
    }
  }
  walk(nodes)
  return out
}

export function CommandPalette({ open, onOpenChange }: CommandPaletteProps) {
  const project = useWikiStore((s) => s.project)
  const fileTree = useWikiStore((s) => s.fileTree)
  const activeView = useWikiStore((s) => s.activeView)
  const setActiveView = useWikiStore((s) => s.setActiveView)
  const setPendingSearchQuery = useWikiStore((s) => s.setPendingSearchQuery)
  const openPathInPreview = useWikiStore((s) => s.openPathInPreview)
  const researchPanelOpen = useResearchStore((s) => s.panelOpen)
  const setResearchPanelOpen = useResearchStore((s) => s.setPanelOpen)

  const [query, setQuery] = useState("")
  const [results, setResults] = useState<SearchResult[]>([])
  const [searching, setSearching] = useState(false)
  const [selectedIndex, setSelectedIndex] = useState(0)
  const inputRef = useRef<HTMLInputElement>(null)

  const close = useCallback(() => {
    onOpenChange(false)
  }, [onOpenChange])

  useEffect(() => {
    if (open) {
      setQuery("")
      setResults([])
      setSelectedIndex(0)
      requestAnimationFrame(() => inputRef.current?.focus())
    }
  }, [open])

  useEffect(() => {
    if (!open || !project) return
    const trimmed = query.trim()
    if (!trimmed) {
      setResults([])
      setSearching(false)
      return
    }
    let cancelled = false
    setSearching(true)
    const timer = setTimeout(async () => {
      try {
        const found = await searchWiki(normalizePath(project.path), trimmed)
        if (!cancelled) {
          setResults(found.slice(0, 6))
        }
      } catch {
        if (!cancelled) setResults([])
      } finally {
        if (!cancelled) setSearching(false)
      }
    }, 180)
    return () => {
      cancelled = true
      clearTimeout(timer)
    }
  }, [open, project, query])

  const localMdFiles = useMemo(() => flattenMarkdownFiles(fileTree), [fileTree])

  const items: QuickItem[] = useMemo(() => {
    const list: QuickItem[] = []
    const trimmed = query.trim()

    if (trimmed) {
      list.push({
        id: "action-search",
        kind: "action",
        title: `全文检索「${trimmed}」`,
        subtitle: "在知识库与手机日报中运行 SAG2 混合检索",
        icon: Search,
        onSelect: () => {
          setPendingSearchQuery(trimmed)
          setActiveView("search")
          close()
        },
      })
      list.push({
        id: "action-chat",
        kind: "action",
        title: `向 AI 提问「${trimmed}」`,
        subtitle: "切换到 AI 问答工作区",
        icon: MessageSquare,
        onSelect: () => {
          setActiveView("chat")
          close()
        },
      })

      for (const hit of results) {
        list.push({
          id: `hit-${hit.path}`,
          kind: "result",
          title: hit.title || hit.path.split(/[\\/]/).pop() || hit.path,
          subtitle: hit.snippet?.slice(0, 90) || hit.path,
          icon: FileText,
          onSelect: () => {
            openPathInPreview(hit.path)
            close()
          },
        })
      }

      if (results.length === 0) {
        const lower = trimmed.toLowerCase()
        const nameMatches = localMdFiles
          .filter((f) => f.name.toLowerCase().includes(lower))
          .slice(0, 5)
        for (const f of nameMatches) {
          list.push({
            id: `file-${f.path}`,
            kind: "result",
            title: f.name.replace(/\.md$/i, ""),
            subtitle: f.path,
            icon: FileText,
            onSelect: () => {
              openPathInPreview(f.path)
              close()
            },
          })
        }
      }
      return list
    }

    // Empty query: Quick navigation shortcuts
    const navEntries: {
      view: WikiState["activeView"]
      title: string
      subtitle: string
      icon: typeof Search
    }[] = [
      { view: "today", title: "今日工作台", subtitle: "手机日报摘要、待办时间轴与动态治理总览", icon: LayoutDashboard },
      { view: "chat", title: "AI 问答", subtitle: "基于知识库与原始资料的多轮对话问答", icon: MessageSquare },
      { view: "search", title: "全文检索", subtitle: "SAG2 语义与关键词混合搜索", icon: Search },
      { view: "wiki", title: "Wiki 知识库", subtitle: "浏览与编辑结构化知识页面", icon: FileText },
      { view: "graph", title: "知识图谱", subtitle: "可视化实体关系与社群洞察", icon: Network },
      { view: "sources", title: "日报接入与资料库", subtitle: "管理手机日报同步、文档导入与网页剪藏", icon: Inbox },
      { view: "lint", title: "动态治理 & Lint", subtitle: "注意力治理、Auto-Pilot 与结构检查", icon: ShieldCheck },
      { view: "review", title: "待审核队列", subtitle: "审阅知识缺口与自动合并建议", icon: ClipboardList },
      { view: "skills", title: "技能管理", subtitle: "管理知识库自定义处理技能", icon: Sparkles },
      { view: "settings", title: "设置", subtitle: "模型、云同步、检索与偏好设置", icon: Settings },
    ]

    for (const entry of navEntries) {
      list.push({
        id: `nav-${entry.view}`,
        kind: "nav",
        title: entry.title,
        subtitle: entry.subtitle,
        icon: entry.icon,
        onSelect: () => {
          setActiveView(entry.view)
          close()
        },
      })
    }

    list.push({
      id: "nav-research",
      kind: "nav",
      title: "打开深度研究面板",
      subtitle: "联网或本地多源深度调研并沉淀为 Wiki",
      icon: Globe,
      onSelect: () => {
        const next = nextResearchPanelNavState(activeView, researchPanelOpen)
        if (next.activeView !== activeView) setActiveView(next.activeView)
        setResearchPanelOpen(true)
        close()
      },
    })

    return list
  }, [
    query,
    results,
    localMdFiles,
    activeView,
    researchPanelOpen,
    setPendingSearchQuery,
    setActiveView,
    setResearchPanelOpen,
    openPathInPreview,
    close,
  ])

  useEffect(() => {
    setSelectedIndex(0)
  }, [query, results.length])

  const handleKeyDown = (e: React.KeyboardEvent) => {
    if (e.key === "Escape") {
      e.preventDefault()
      close()
      return
    }
    if (e.key === "ArrowDown") {
      e.preventDefault()
      setSelectedIndex((prev) => (items.length > 0 ? (prev + 1) % items.length : 0))
      return
    }
    if (e.key === "ArrowUp") {
      e.preventDefault()
      setSelectedIndex((prev) =>
        items.length > 0 ? (prev - 1 + items.length) % items.length : 0,
      )
      return
    }
    if (e.key === "Enter" && !e.nativeEvent.isComposing) {
      e.preventDefault()
      const current = items[selectedIndex]
      if (current) current.onSelect()
    }
  }

  if (!open) return null

  return (
    <div
      className="fixed inset-0 z-50 flex items-start justify-center bg-foreground/20 px-4 pt-[11vh] backdrop-blur-[2px]"
      onMouseDown={(e) => {
        if (e.target === e.currentTarget) close()
      }}
    >
      <div
        className="w-full max-w-xl overflow-hidden rounded-2xl border border-border bg-card shadow-2xl"
        onKeyDown={handleKeyDown}
      >
        {/* Search Input Row */}
        <div className="flex items-center gap-2.5 border-b border-border/80 px-4 py-3">
          <Search className="h-4 w-4 shrink-0 text-primary" />
          <input
            ref={inputRef}
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="输入关键词检索知识库/日报，或选择功能跳转..."
            className="min-w-0 flex-1 bg-transparent text-sm text-foreground placeholder:text-muted-foreground focus:outline-none"
          />
          {searching && (
            <span className="text-[11px] text-muted-foreground">检索中...</span>
          )}
          <button
            type="button"
            onClick={close}
            className="flex h-6 w-6 items-center justify-center rounded-md text-muted-foreground hover:bg-muted hover:text-foreground"
            aria-label="关闭"
          >
            <X className="h-3.5 w-3.5" />
          </button>
        </div>

        {/* Results / Quick Nav List */}
        <div className="max-h-[380px] overflow-y-auto p-2">
          {items.length === 0 ? (
            <div className="py-10 text-center text-xs text-muted-foreground">
              未找到匹配结果
            </div>
          ) : (
            <div className="flex flex-col gap-0.5">
              {items.map((item, idx) => {
                const Icon = item.icon
                const active = idx === selectedIndex
                return (
                  <button
                    key={item.id}
                    type="button"
                    onMouseEnter={() => setSelectedIndex(idx)}
                    onClick={item.onSelect}
                    className={`flex w-full items-center gap-3 rounded-xl px-3 py-2 text-left transition-colors ${
                      active
                        ? "bg-primary/8 text-foreground"
                        : "text-foreground/85 hover:bg-muted/60"
                    }`}
                  >
                    <div
                      className={`flex h-7 w-7 shrink-0 items-center justify-center rounded-lg ${
                        active
                          ? "bg-primary text-primary-foreground"
                          : "bg-muted text-muted-foreground"
                      }`}
                    >
                      <Icon className="h-3.5 w-3.5" />
                    </div>
                    <div className="min-w-0 flex-1">
                      <div className="truncate text-xs font-medium">{item.title}</div>
                      {item.subtitle && (
                        <div className="truncate text-[11px] text-muted-foreground">
                          {item.subtitle}
                        </div>
                      )}
                    </div>
                    {active && (
                      <CornerDownLeft className="h-3.5 w-3.5 shrink-0 text-primary/70" />
                    )}
                  </button>
                )
              })}
            </div>
          )}
        </div>

        {/* Footer Hints */}
        <div className="flex items-center justify-between border-t border-border/70 bg-sidebar/60 px-4 py-2 text-[11px] text-muted-foreground">
          <div className="flex items-center gap-3">
            <span>↑↓ 选择</span>
            <span>Enter 确认</span>
            <span>Esc 关闭</span>
          </div>
          <span>ArkMind 全局指令台</span>
        </div>
      </div>
    </div>
  )
}
