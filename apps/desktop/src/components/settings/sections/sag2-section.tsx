import { useCallback, useEffect, useState } from "react"
import {
  Zap,
  RefreshCw,
  Brain,
  FileSearch,
  Sparkles,
  Plus,
  Trash2,
  Eye,
  EyeOff,
  CheckCircle2,
  AlertCircle,
  Play,
} from "lucide-react"
import { Button } from "@/components/ui/button"
import { ToggleSwitch } from "@/components/ui/toggle-switch"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { useWikiStore } from "@/stores/wiki-store"
import { useReviewStore } from "@/stores/review-store"
import { loadReviewItems } from "@/lib/persist"
import { refreshProjectFileTree } from "@/lib/project-file-tree-refresh"
import {
  AUTONOMOUS_GOVERNANCE_INTERVAL_OPTIONS,
  computeNextRunLabel,
  loadAutonomousGovernanceStatus,
  runAutonomousGovernanceCycle,
  type AutonomousGovernanceStatus,
} from "@/lib/autonomous-governance"
import {
  deleteExtractionRule,
  extractAllSources,
  getAttentionReport,
  getAutoPilotStatus,
  getSagConfig,
  getSagIndexStatus,
  listExtractionRules,
  rebuildSagIndex,
  runKnowledgeGovernance,
  saveExtractionRule,
  saveSagConfig,
  type AutoPilotStatus,
  type ExtractionRule,
  type SagAttentionReport,
  type SagIndexStatus,
  type SagSearchConfig,
} from "@/lib/sag-index"

const DEFAULT_CONFIG: SagSearchConfig = {
  enabled: true,
  maxHops: 1,
  includeRawSources: true,
  diversify: true,
  candidateK: 60,
  seedK: 8,
  expansionTermLimit: 16,
  jevEnabled: false,
  jevEndpoint: "",
  jevModel: "",
  jevApiKey: "",
  jevTimeoutSecs: 15,
  attentionRerankEnabled: true,
  attentionBoostWeight: 3.5,
  autoGovernanceEnabled: true,
  autoGovernanceEveryNQueries: 5,
  governanceMinGapQueries: 2,
  governanceMinCooccurrence: 3,
  governanceAutoApplyLinks: false,
  governanceWriteDigest: true,
  autoExtractOnUpload: true,
  autoEvolveExtractionRules: true,
  autoRuleVolumeThreshold: 5,
  autoPilotEnabled: false,
  autoPilotIntervalMins: 1440,
  autoPilotSemanticLint: true,
  autoPilotAutoFix: true,
}

const JEV_PRESETS = [
  {
    label: "OpenRouter JEV",
    endpoint: "https://openrouter.ai/api/alpha/decisions",
    model: "typesafe/jev-1.13",
  },
  {
    label: "Zleap Official",
    endpoint: "https://api.zleap.com/v1",
    model: "jev-1.13",
  },
  {
    label: "Local JEV (127.0.0.1:8000)",
    endpoint: "http://127.0.0.1:8000/v1",
    model: "jev-local",
  },
]

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
}

export function Sag2Section() {
  const project = useWikiStore((s) => s.project)
  const projectPath = project?.path ?? ""

  const [config, setConfig] = useState<SagSearchConfig>(DEFAULT_CONFIG)
  const [status, setStatus] = useState<SagIndexStatus | null>(null)
  const [rules, setRules] = useState<ExtractionRule[]>([])
  const [report, setReport] = useState<SagAttentionReport | null>(null)
  const [autoPilot, setAutoPilot] = useState<AutoPilotStatus | null>(null)
  const [autoGovStatus, setAutoGovStatus] = useState<AutonomousGovernanceStatus | null>(null)
  const [runningAutoPilot, setRunningAutoPilot] = useState(false)
  const [autoPilotStep, setAutoPilotStep] = useState<string>("")

  const [loading, setLoading] = useState(false)
  const [saving, setSaving] = useState(false)
  const [rebuilding, setRebuilding] = useState(false)
  const [extractingAll, setExtractingAll] = useState(false)
  const [governing, setGoverning] = useState(false)
  const [showJevKey, setShowJevKey] = useState(false)
  const [feedback, setFeedback] = useState<{ kind: "ok" | "err"; text: string } | null>(null)

  // New custom extraction rule form
  const [newRuleName, setNewRuleName] = useState("")
  const [newRuleKeywords, setNewRuleKeywords] = useState("")
  const [newRuleSections, setNewRuleSections] = useState("")
  const [newRuleScope, setNewRuleScope] = useState("")
  const [newRuleTheme, setNewRuleTheme] = useState("")

  const loadAll = useCallback(async () => {
    if (!projectPath) return
    setLoading(true)
    try {
      const [cfg, st, rl, rpt, ap, ag] = await Promise.all([
        getSagConfig(projectPath),
        getSagIndexStatus(projectPath).catch(() => null),
        listExtractionRules(projectPath).catch(() => []),
        getAttentionReport(projectPath).catch(() => null),
        getAutoPilotStatus(projectPath).catch(() => null),
        loadAutonomousGovernanceStatus(projectPath).catch(() => null),
      ])
      setConfig(cfg)
      setStatus(st)
      setRules(rl)
      setReport(rpt)
      setAutoPilot(ap)
      setAutoGovStatus(ag)
    } catch (err) {
      setFeedback({ kind: "err", text: `加载 SAG2 配置失败：${String(err)}` })
    } finally {
      setLoading(false)
    }
  }, [projectPath])

  useEffect(() => {
    void loadAll()
  }, [loadAll])

  const handleSaveConfig = async (nextConfig: SagSearchConfig = config) => {
    if (!projectPath) return
    setSaving(true)
    setFeedback(null)
    try {
      await saveSagConfig(projectPath, nextConfig)
      setConfig(nextConfig)
      setFeedback({ kind: "ok", text: "SAG2、JEV 决策模型与动态治理配置已保存到 .llm-wiki/sag-config.json" })
      const st = await getSagIndexStatus(projectPath).catch(() => null)
      if (st) setStatus(st)
    } catch (err) {
      setFeedback({ kind: "err", text: `保存失败：${String(err)}` })
    } finally {
      setSaving(false)
    }
  }

  const syncReviewsAfterAutoPilot = async () => {
    if (!projectPath) return
    try {
      const freshReviews = await loadReviewItems(projectPath)
      useReviewStore.getState().setItems(freshReviews)
      await refreshProjectFileTree(projectPath)
    } catch {
      // ignore refresh race
    }
  }

  const handleRunAutoPilotNow = async () => {
    if (!projectPath) return
    setRunningAutoPilot(true)
    setAutoPilotStep("正在启动全自动治理（待审消化 + 结构修复 + LLM 语义检查）...")
    setFeedback(null)
    try {
      const { status: govStatus, backendReport } = await runAutonomousGovernanceCycle(projectPath, {
        onProgress: (step) => setAutoPilotStep(step),
      })
      setAutoGovStatus(govStatus)
      const parts = [backendReport?.message, govStatus.lastMessage].filter(Boolean)
      setFeedback({ kind: "ok", text: parts.join(" ｜ ") || "全自动治理已完成" })
      await syncReviewsAfterAutoPilot()
      await loadAll()
    } catch (err) {
      setFeedback({ kind: "err", text: `全自动托管执行失败：${String(err)}` })
    } finally {
      setRunningAutoPilot(false)
      setAutoPilotStep("")
    }
  }

  const handleToggleAutoPilot = async (enabled: boolean) => {
    if (!projectPath) return
    const nextConfig: SagSearchConfig = {
      ...config,
      autoPilotEnabled: enabled,
      autoGovernanceEnabled: enabled ? true : config.autoGovernanceEnabled,
      governanceAutoApplyLinks: enabled ? true : config.governanceAutoApplyLinks,
      governanceWriteDigest: enabled ? true : config.governanceWriteDigest,
      autoExtractOnUpload: enabled ? true : config.autoExtractOnUpload,
    }
    await handleSaveConfig(nextConfig)
    if (enabled) {
      await handleRunAutoPilotNow()
    } else {
      const ap = await getAutoPilotStatus(projectPath).catch(() => null)
      if (ap) setAutoPilot(ap)
    }
  }

    const handleRebuildIndex = async () => {
    if (!projectPath) return
    setRebuilding(true)
    setFeedback(null)
    try {
      const stats = await rebuildSagIndex(projectPath, config.includeRawSources)
      setFeedback({
        kind: "ok",
        text: `索引重建完成：写入 ${stats.indexedFiles} 个文件 / ${stats.totalChunks} 个分块，耗时 ${stats.elapsedMs} ms`,
      })
      await loadAll()
    } catch (err) {
      setFeedback({ kind: "err", text: `重建索引失败：${String(err)}` })
    } finally {
      setRebuilding(false)
    }
  }

  const handleExtractAll = async (ruleId?: string) => {
    if (!projectPath) return
    setExtractingAll(true)
    setFeedback(null)
    try {
      const res = await extractAllSources(projectPath, ruleId)
      setFeedback({
        kind: "ok",
        text: `规则 [${res.ruleId}] 执行完成：扫描 ${res.processedSources} 个源文件，生成 ${res.artifacts.length} 份提取件并已同步至 Wiki 与 FTS5 索引`,
      })
      await loadAll()
    } catch (err) {
      setFeedback({ kind: "err", text: `批量提取失败：${String(err)}` })
    } finally {
      setExtractingAll(false)
    }
  }

  const handleRunGovernance = async () => {
    if (!projectPath) return
    setGoverning(true)
    setFeedback(null)
    try {
      const res = await runKnowledgeGovernance(projectPath, config.governanceAutoApplyLinks)
      setReport(res.report)
      setFeedback({
        kind: "ok",
        text: `动态治理完成：新增 ${res.reviewsAdded} 条审核（盲区 ${res.gapReviewsAdded} / 热点源文件 ${res.sourcePromotionReviewsAdded} / 关联建议 ${res.linkSuggestionsAdded}），自动连边 ${res.linksAutoApplied} 条，演化新规则 ${res.evolvedRulesCount} 条，重提取 ${res.reextractedFilesCount} 份`,
      })
      await loadAll()
    } catch (err) {
      setFeedback({ kind: "err", text: `执行治理失败：${String(err)}` })
    } finally {
      setGoverning(false)
    }
  }

  const handleCreateRule = async () => {
    if (!projectPath || !newRuleName.trim()) return
    const focusKeywords = newRuleKeywords
      .split(/[,，\n]+/)
      .map((s) => s.trim())
      .filter(Boolean)
    const sectionPatterns = newRuleSections
      .split(/[,，\n]+/)
      .map((s) => s.trim())
      .filter(Boolean)
    const sourceFilter = newRuleScope
      .split(/[,，\n]+/)
      .map((s) => s.trim())
      .filter(Boolean)

    const now = Math.floor(Date.now() / 1000)
    const rule: ExtractionRule = {
      id: "",
      name: newRuleName.trim(),
      theme: newRuleTheme.trim() || undefined,
      description: focusKeywords.length
        ? `自定义规则，聚焦关键词：${focusKeywords.join("、")}`
        : "自定义结构化提取规则",
      origin: "user",
      enabled: true,
      focusKeywords,
      sectionPatterns,
      includeHeadings: true,
      includeTables: true,
      includeMetricsLines: true,
      contextSentences: 2,
      maxOutputChars: 10000,
      autoCompileWiki: true,
      sourceFilter,
      createdAt: now,
      updatedAt: now,
    }
    try {
      const saved = await saveExtractionRule(projectPath, rule)
      setNewRuleName("")
      setNewRuleKeywords("")
      setNewRuleSections("")
      setNewRuleScope("")
      setNewRuleTheme("")
      setFeedback({ kind: "ok", text: `已添加提取规则「${saved.name}」(${saved.id})` })
      await loadAll()
    } catch (err) {
      setFeedback({ kind: "err", text: `添加规则失败：${String(err)}` })
    }
  }

  const handleToggleRule = async (rule: ExtractionRule) => {
    if (!projectPath) return
    try {
      await saveExtractionRule(projectPath, { ...rule, enabled: !rule.enabled })
      await loadAll()
    } catch (err) {
      setFeedback({ kind: "err", text: `更新规则状态失败：${String(err)}` })
    }
  }

  const handleDeleteRule = async (ruleId: string) => {
    if (!projectPath) return
    try {
      await deleteExtractionRule(projectPath, ruleId)
      await loadAll()
    } catch (err) {
      setFeedback({ kind: "err", text: `删除规则失败：${String(err)}` })
    }
  }

  if (!projectPath) {
    return (
      <div className="space-y-4">
        <div>
          <h3 className="text-base font-semibold">SAG2 极速索引与动态治理</h3>
          <p className="text-xs text-muted-foreground mt-1">
            请先打开或创建一个知识库项目，再配置该项目的 SAG2 索引、JEV 决策模型与源文件提取规则。
          </p>
        </div>
      </div>
    )
  }

  return (
    <div className="space-y-6 pb-8">
      {/* Header */}
      <div className="flex items-start justify-between gap-4">
        <div>
          <h3 className="text-base font-semibold flex items-center gap-2">
            <Zap className="h-4 w-4 text-amber-500" />
            SAG2 极速索引、JEV 决策与动态治理
          </h3>
          <p className="text-xs text-muted-foreground mt-1">
            查的快、查的准、查的到 —— 嵌入式 SQLite FTS5 + 原生 BM25 多跳检索、JEV 决策模型打分，以及搜索驱动的自适应规则提取与动态治理。
          </p>
        </div>
        <Button
          size="sm"
          onClick={() => handleSaveConfig(config)}
          disabled={saving || loading}
        >
          {saving ? "保存中..." : "保存配置"}
        </Button>
      </div>

      {/* Auto-Pilot Master Switch Card */}
      <div className="rounded-xl border border-primary/30 bg-card p-4 shadow-xs space-y-3">
        <div className="flex items-start justify-between gap-4">
          <div className="space-y-1">
            <div className="flex items-center gap-2 text-sm font-semibold text-foreground">
              <Sparkles className="h-4 w-4 text-primary" />
              <span>全自动治理与审核托管（Auto-Pilot）</span>
            </div>
            <p className="text-xs text-muted-foreground leading-relaxed">
              打开总开关后完全免人工值守：系统将按设定周期自动完成待审核事项消化、结构断链/孤页修复、LLM 语义检查与自动修订、高共现 [[wikilink]] 连边以及高频盲区草稿补全。
            </p>
          </div>
          <ToggleSwitch
            checked={Boolean(config.autoPilotEnabled)}
            onCheckedChange={(checked) => void handleToggleAutoPilot(checked)}
            ariaLabel="全自动治理与审核托管总开关"
          />
        </div>

        <div className="flex flex-wrap items-center gap-4 border-t border-border/70 pt-3 text-xs">
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={config.autoPilotSemanticLint !== false}
              onChange={(e) => {
                const next = { ...config, autoPilotSemanticLint: e.target.checked }
                setConfig(next)
                void handleSaveConfig(next)
              }}
              className="rounded border-input"
            />
            <span>定时自动执行 LLM 语义检查</span>
          </label>
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={config.autoPilotAutoFix !== false}
              onChange={(e) => {
                const next = { ...config, autoPilotAutoFix: e.target.checked }
                setConfig(next)
                void handleSaveConfig(next)
              }}
              className="rounded border-input"
            />
            <span>自动修复结构/语义问题并消化待审事项</span>
          </label>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 border-t border-border/70 pt-3">
          <div className="flex flex-wrap items-center gap-3 text-xs text-muted-foreground">
            <span>巡检周期：</span>
            <select
              className="rounded-md border bg-background px-2 py-1 text-xs text-foreground"
              value={config.autoPilotIntervalMins ?? 1440}
              onChange={(e) => {
                const mins = Number(e.target.value) || 1440
                const next = { ...config, autoPilotIntervalMins: mins }
                setConfig(next)
                void handleSaveConfig(next)
              }}
            >
              {AUTONOMOUS_GOVERNANCE_INTERVAL_OPTIONS.map((opt) => (
                <option key={opt.mins} value={opt.mins}>
                  {opt.label}
                </option>
              ))}
            </select>
            <span>
              累计托管 <strong className="text-foreground">{Math.max(autoPilot?.totalRuns ?? 0, autoGovStatus?.totalRuns ?? 0)}</strong> 次
              {" · "}消化待审 <strong className="text-foreground">{Math.max(autoPilot?.totalReviewsResolved ?? 0, autoGovStatus?.totalReviewsResolved ?? 0)}</strong> 项
              {" · "}结构修复 <strong className="text-foreground">{autoGovStatus?.totalStructuralFixed ?? 0}</strong>
              {" · "}LLM 语义修复 <strong className="text-foreground">{autoGovStatus?.totalSemanticFixed ?? 0}</strong>
            </span>
          </div>
          <Button
            size="sm"
            variant="outline"
            onClick={() => void handleRunAutoPilotNow()}
            disabled={runningAutoPilot}
            className="gap-1.5"
          >
            <Play className="h-3.5 w-3.5" />
            {runningAutoPilot ? "正在全面治理..." : "立即全自动治理"}
          </Button>
        </div>
        {autoPilotStep && (
          <div className="text-[11px] font-medium text-primary">{autoPilotStep}</div>
        )}
        {(autoGovStatus?.lastRunAt || autoPilot?.lastRunAt) && (
          <div className="text-[11px] text-muted-foreground">
            上次全面治理：{new Date(autoGovStatus?.lastRunAt ?? autoPilot?.lastRunAt ?? "").toLocaleString()}
            {config.autoPilotEnabled
              ? ` · 下次预计：${computeNextRunLabel(autoGovStatus?.lastRunAt ?? autoPilot?.lastRunAt, config.autoPilotIntervalMins)}`
              : " · 自动定时已关闭"}
            {autoGovStatus?.lastMessage ? ` · ${autoGovStatus.lastMessage}` : autoPilot?.lastMessage ? ` · ${autoPilot.lastMessage}` : ""}
          </div>
        )}
      </div>

            {feedback && (
        <div
          className={`flex items-start gap-2 rounded-lg border px-3 py-2 text-xs ${
            feedback.kind === "ok"
              ? "border-emerald-500/40 bg-emerald-500/10 text-emerald-700 dark:text-emerald-300"
              : "border-destructive/40 bg-destructive/10 text-destructive"
          }`}
        >
          {feedback.kind === "ok" ? (
            <CheckCircle2 className="h-4 w-4 shrink-0 mt-0.5" />
          ) : (
            <AlertCircle className="h-4 w-4 shrink-0 mt-0.5" />
          )}
          <span>{feedback.text}</span>
        </div>
      )}

      {/* 1. Index Status & Core Switches */}
      <div className="rounded-lg border p-4 space-y-4">
        <div className="flex items-center justify-between">
          <div className="font-medium text-sm flex items-center gap-1.5">
            <Zap className="h-4 w-4 text-cyan-500" />
            1. SAG2 本地极速索引与多跳检索
          </div>
          <Button
            variant="outline"
            size="sm"
            onClick={handleRebuildIndex}
            disabled={rebuilding}
            className="h-7 text-xs gap-1"
          >
            <RefreshCw className={`h-3 w-3 ${rebuilding ? "animate-spin" : ""}`} />
            {rebuilding ? "重建中..." : "重建索引"}
          </Button>
        </div>

        {status && (
          <div className="grid grid-cols-2 sm:grid-cols-5 gap-2 text-xs">
            <div className="rounded-md bg-muted/50 p-2">
              <div className="text-muted-foreground">Wiki 页面</div>
              <div className="font-semibold text-sm mt-0.5">{status.wikiCount}</div>
            </div>
            <div className="rounded-md bg-muted/50 p-2">
              <div className="text-muted-foreground">已提取件</div>
              <div className="font-semibold text-sm mt-0.5">{status.extractedCount}</div>
            </div>
            <div className="rounded-md bg-muted/50 p-2">
              <div className="text-muted-foreground">原生文件</div>
              <div className="font-semibold text-sm mt-0.5">{status.sourceCount}</div>
            </div>
            <div className="rounded-md bg-muted/50 p-2">
              <div className="text-muted-foreground">索引分块</div>
              <div className="font-semibold text-sm mt-0.5">{status.chunkCount}</div>
            </div>
            <div className="rounded-md bg-muted/50 p-2">
              <div className="text-muted-foreground">索引体积</div>
              <div className="font-semibold text-sm mt-0.5">{formatBytes(status.dbSizeBytes)}</div>
            </div>
          </div>
        )}

        <div className="rounded-md border bg-muted/30 px-3 py-2 text-[11px] text-muted-foreground">
          <span className="font-medium text-foreground">当前索引覆盖目录：</span>
          <code>wiki/</code>（含 <code>wiki/extracted/</code>）· <code>raw/extracted/</code>
          {config.includeRawSources ? (
            <>
              {" · "}
              <code>raw/sources/</code>
            </>
          ) : (
            <span>（未包含 raw/sources/ 原始文件）</span>
          )}
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={config.enabled}
              onChange={(e) => setConfig({ ...config, enabled: e.target.checked })}
              className="rounded border-input"
            />
            <span>启用 SAG2 SQLite FTS5 极速索引</span>
          </label>
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={config.includeRawSources}
              onChange={(e) => setConfig({ ...config, includeRawSources: e.target.checked })}
              className="rounded border-input"
            />
            <span>额外索引 raw/sources/ 原始文本（extracted 目录默认始终索引）</span>
          </label>
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={config.diversify}
              onChange={(e) => setConfig({ ...config, diversify: e.target.checked })}
              className="rounded border-input"
            />
            <span>开启 DPP 结果多样化去重排序</span>
          </label>
          <div className="flex items-center gap-2">
            <Label htmlFor="sag-max-hops" className="text-xs whitespace-nowrap">
              多跳扩展轮数 (0-2)
            </Label>
            <Input
              id="sag-max-hops"
              type="number"
              min={0}
              max={2}
              value={config.maxHops}
              onChange={(e) =>
                setConfig({
                  ...config,
                  maxHops: Math.max(0, Math.min(2, Number(e.target.value) || 0)),
                })
              }
              className="h-7 w-20 text-xs"
            />
          </div>
        </div>
      </div>

      {/* 2. JEV Decision Model */}
      <div className="rounded-lg border p-4 space-y-3">
        <div className="flex items-center justify-between flex-wrap gap-2">
          <div className="font-medium text-sm flex items-center gap-1.5">
            <Brain className="h-4 w-4 text-purple-500" />
            2. JEV 决策模型配置（可选，强化跨文档多跳精度）
          </div>
          <label className="flex items-center gap-2 text-xs cursor-pointer">
            <input
              type="checkbox"
              checked={config.jevEnabled}
              onChange={(e) => setConfig({ ...config, jevEnabled: e.target.checked })}
              className="rounded border-input"
            />
            <span>启用 JEV 决策模型打分</span>
          </label>
        </div>

        <p className="text-[11px] text-muted-foreground">
          未开启或端点不可达时自动降级为本地 BM25+IDF 打分（零外部调用）。支持 OpenRouter / Zleap / OpenAI Decisions 及本地 JEV 兼容服务。
        </p>

        <div className="flex flex-wrap gap-1.5">
          {JEV_PRESETS.map((preset) => (
            <Button
              key={preset.label}
              type="button"
              variant="outline"
              size="sm"
              className="h-6 text-[11px] px-2"
              onClick={() =>
                setConfig({
                  ...config,
                  jevEnabled: true,
                  jevEndpoint: preset.endpoint,
                  jevModel: preset.model,
                })
              }
            >
              {preset.label}
            </Button>
          ))}
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
          <div className="space-y-1">
            <Label className="text-xs">JEV 接口地址 (Endpoint)</Label>
            <Input
              value={config.jevEndpoint}
              onChange={(e) => setConfig({ ...config, jevEndpoint: e.target.value })}
              placeholder="https://openrouter.ai/api/alpha/decisions"
              className="h-8 text-xs"
            />
          </div>
          <div className="space-y-1">
            <Label className="text-xs">决策模型名称 (Model)</Label>
            <Input
              value={config.jevModel}
              onChange={(e) => setConfig({ ...config, jevModel: e.target.value })}
              placeholder="typesafe/jev-1.13"
              className="h-8 text-xs"
            />
          </div>
          <div className="space-y-1">
            <Label className="text-xs">API Key（本地无鉴权端点可留空）</Label>
            <div className="relative flex items-center">
              <Input
                type={showJevKey ? "text" : "password"}
                value={config.jevApiKey}
                onChange={(e) => setConfig({ ...config, jevApiKey: e.target.value })}
                placeholder="sk-... 或留空"
                className="h-8 text-xs pr-8"
              />
              <button
                type="button"
                onClick={() => setShowJevKey((v) => !v)}
                className="absolute right-2 text-muted-foreground hover:text-foreground"
                aria-label="Toggle API Key visibility"
              >
                {showJevKey ? <EyeOff className="h-3.5 w-3.5" /> : <Eye className="h-3.5 w-3.5" />}
              </button>
            </div>
          </div>
          <div className="space-y-1">
            <Label className="text-xs">单批超时时间 (秒)</Label>
            <Input
              type="number"
              min={3}
              max={120}
              value={config.jevTimeoutSecs}
              onChange={(e) =>
                setConfig({
                  ...config,
                  jevTimeoutSecs: Math.max(3, Math.min(120, Number(e.target.value) || 15)),
                })
              }
              className="h-8 text-xs"
            />
          </div>
        </div>
      </div>

      {/* 3. Progressive Source Extraction & Rules */}
      <div className="rounded-lg border p-4 space-y-4">
        <div className="flex items-center justify-between flex-wrap gap-2">
          <div className="font-medium text-sm flex items-center gap-1.5">
            <FileSearch className="h-4 w-4 text-emerald-500" />
            3. 原生文件自动提取与自适应规则
          </div>
          <Button
            variant="outline"
            size="sm"
            onClick={() => handleExtractAll("default-summary")}
            disabled={extractingAll}
            className="h-7 text-xs gap-1"
          >
            <Play className="h-3 w-3" />
            {extractingAll ? "提取中..." : "立即全量提取"}
          </Button>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3 text-xs">
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={config.autoExtractOnUpload}
              onChange={(e) => setConfig({ ...config, autoExtractOnUpload: e.target.checked })}
              className="rounded border-input"
            />
            <span>上传后按规则主题自动提取至 raw/extracted/&lt;主题&gt;/ & 编译 Wiki</span>
          </label>
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={config.autoEvolveExtractionRules}
              onChange={(e) => setConfig({ ...config, autoEvolveExtractionRules: e.target.checked })}
              className="rounded border-input"
            />
            <span>量变与搜索自动演化专项规则</span>
          </label>
          <div className="flex items-center gap-2">
            <Label htmlFor="sag-vol-threshold" className="text-xs whitespace-nowrap">
              量变触发阈值 (篇)
            </Label>
            <Input
              id="sag-vol-threshold"
              type="number"
              min={2}
              max={100}
              value={config.autoRuleVolumeThreshold}
              onChange={(e) =>
                setConfig({
                  ...config,
                  autoRuleVolumeThreshold: Math.max(2, Number(e.target.value) || 5),
                })
              }
              className="h-7 w-20 text-xs"
            />
          </div>
        </div>

        {/* Rule List */}
        <div className="space-y-2">
          <div className="text-xs font-medium text-muted-foreground">
            当前生效规则（.llm-wiki/extraction-rules.json，共 {rules.length} 条）
          </div>
          <div className="space-y-1.5 max-h-60 overflow-y-auto pr-1">
            {rules.map((rule) => (
              <div
                key={rule.id}
                className="flex items-start justify-between gap-2 rounded-md border bg-muted/20 p-2.5 text-xs"
              >
                <div className="min-w-0 flex-1 space-y-1">
                  <div className="flex items-center gap-1.5 flex-wrap">
                    <span className="font-medium">{rule.name}</span>
                    <span className="rounded bg-primary/10 text-primary px-1.5 py-0.5 text-[10px]">
                      {rule.origin}
                    </span>
                    {rule.theme && (
                      <span className="rounded bg-emerald-500/10 text-emerald-700 dark:text-emerald-400 px-1.5 py-0.5 text-[10px] font-medium">
                        主题目录：{rule.theme}
                      </span>
                    )}
                    <span className="text-[10px] text-muted-foreground font-mono">{rule.id}</span>
                  </div>
                  {rule.focusKeywords.length > 0 && (
                    <div className="text-[11px] text-muted-foreground">
                      关键词：{rule.focusKeywords.join("、")}
                    </div>
                  )}
                  {rule.sourceFilter.length > 0 && (
                    <div className="text-[11px] text-muted-foreground">
                      作用范围：{rule.sourceFilter.join(", ")}
                    </div>
                  )}
                </div>
                <div className="flex items-center gap-1 shrink-0">
                  <Button
                    type="button"
                    variant="ghost"
                    size="sm"
                    className="h-6 px-2 text-[11px]"
                    onClick={() => handleExtractAll(rule.id)}
                    disabled={extractingAll}
                    title="按此规则重新提取全部匹配源文件"
                  >
                    运行
                  </Button>
                  <Button
                    type="button"
                    variant="ghost"
                    size="sm"
                    className="h-6 px-2 text-[11px]"
                    onClick={() => handleToggleRule(rule)}
                  >
                    {rule.enabled ? "已启用" : "已停用"}
                  </Button>
                  {rule.id !== "default-summary" && (
                    <Button
                      type="button"
                      variant="ghost"
                      size="sm"
                      className="h-6 w-6 p-0 text-destructive"
                      onClick={() => handleDeleteRule(rule.id)}
                      title="删除规则"
                    >
                      <Trash2 className="h-3 w-3" />
                    </Button>
                  )}
                </div>
              </div>
            ))}
          </div>
        </div>

        {/* Add Custom Rule */}
        <div className="rounded-md border border-dashed p-3 space-y-2.5">
          <div className="text-xs font-medium flex items-center gap-1">
            <Plus className="h-3.5 w-3.5" />
            新增自定义提取规则
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
            <Input
              value={newRuleName}
              onChange={(e) => setNewRuleName(e.target.value)}
              placeholder="规则名称（如：财报指标提取）"
              className="h-8 text-xs"
            />
            <Input
              value={newRuleKeywords}
              onChange={(e) => setNewRuleKeywords(e.target.value)}
              placeholder="聚焦关键词（逗号分隔，如：营收, 毛利率, 现金流）"
              className="h-8 text-xs"
            />
            <Input
              value={newRuleSections}
              onChange={(e) => setNewRuleSections(e.target.value)}
              placeholder="目标章节标题（可选，逗号分隔）"
              className="h-8 text-xs"
            />
            <Input
              value={newRuleScope}
              onChange={(e) => setNewRuleScope(e.target.value)}
              placeholder="作用目录范围（可选，如：raw/sources/finance/）"
              className="h-8 text-xs"
            />
            <Input
              value={newRuleTheme}
              onChange={(e) => setNewRuleTheme(e.target.value)}
              placeholder="抽取主题文件夹名（可选，留空自动按规则总结）"
              className="h-8 text-xs sm:col-span-2"
            />
          </div>
          <div className="flex justify-end">
            <Button
              type="button"
              size="sm"
              variant="secondary"
              onClick={handleCreateRule}
              disabled={!newRuleName.trim()}
              className="h-7 text-xs"
            >
              添加规则
            </Button>
          </div>
        </div>
      </div>

      {/* 4. Search-Driven Dynamic Governance */}
      <div className="rounded-lg border p-4 space-y-4">
        <div className="flex items-center justify-between flex-wrap gap-2">
          <div className="font-medium text-sm flex items-center gap-1.5">
            <Sparkles className="h-4 w-4 text-amber-500" />
            4. 搜索驱动的动态自动治理（All Your Attention Is Your Need）
          </div>
          <Button
            variant="outline"
            size="sm"
            onClick={handleRunGovernance}
            disabled={governing}
            className="h-7 text-xs gap-1"
          >
            <Sparkles className="h-3 w-3" />
            {governing ? "治理中..." : "立即执行动态治理"}
          </Button>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={config.attentionRerankEnabled}
              onChange={(e) => setConfig({ ...config, attentionRerankEnabled: e.target.checked })}
              className="rounded border-input"
            />
            <span>启用 14 天半衰期注意力重排</span>
          </label>
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={config.autoGovernanceEnabled}
              onChange={(e) => setConfig({ ...config, autoGovernanceEnabled: e.target.checked })}
              className="rounded border-input"
            />
            <span>智能时机自动治理（按盲区 / 跨页共现 / 热度信号自适应触发，含 5 分钟防抖冷却）</span>
          </label>
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={config.governanceAutoApplyLinks}
              onChange={(e) => setConfig({ ...config, governanceAutoApplyLinks: e.target.checked })}
              className="rounded border-input"
            />
            <span>自动将赫布高共现页面写入 [[wikilink]]</span>
          </label>
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={config.governanceWriteDigest}
              onChange={(e) => setConfig({ ...config, governanceWriteDigest: e.target.checked })}
              className="rounded border-input"
            />
            <span>自动维护 wiki/attention-digest.md 简报</span>
          </label>
        </div>

        {report && (
          <div className="rounded-md bg-muted/40 p-3 space-y-2 text-xs">
            <div className="flex flex-wrap gap-4 text-muted-foreground">
              <span>
                累计搜索：<strong className="text-foreground">{report.totalQueries}</strong>
              </span>
              <span>
                深度点击：<strong className="text-foreground">{report.totalClicks}</strong>
              </span>
              <span>
                知识盲区：<strong className="text-foreground">{report.knowledgeGaps.length}</strong>
              </span>
              <span>
                潜在关联：<strong className="text-foreground">{report.emergingLinks.length}</strong>
              </span>
              <span>
                冷寂孤岛页：<strong className="text-foreground">{report.coldPages.length}</strong>
              </span>
            </div>
            {report.hotTopics.length > 0 && (
              <div className="flex flex-wrap gap-1.5 pt-1">
                {report.hotTopics.slice(0, 8).map((t) => (
                  <span
                    key={t.term}
                    className="rounded-full bg-background border px-2 py-0.5 text-[11px]"
                  >
                    {t.term} ({t.count})
                  </span>
                ))}
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  )
}
