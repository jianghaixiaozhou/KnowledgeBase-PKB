import { fileExists, readFile, writeFile } from "@/commands/fs"
import { hasUsableLlm } from "@/lib/has-usable-llm"
import { runSemanticLint, runStructuralLint, type LintResult } from "@/lib/lint"
import {
  appendWikilink,
  ensureBrokenLinkStub,
  rewriteWikilinkTarget,
} from "@/lib/lint-fixes"
import { streamChat } from "@/lib/llm-client"
import { normalizePath } from "@/lib/path-utils"
import { loadReviewItems, saveReviewItems } from "@/lib/persist"
import { refreshProjectFileTree } from "@/lib/project-file-tree-refresh"
import {
  getSagConfig,
  runAutoPilotNow,
  type AutoPilotRunReport,
  type SagSearchConfig,
} from "@/lib/sag-index"
import { useReviewStore } from "@/stores/review-store"
import { useWikiStore, type LlmConfig } from "@/stores/wiki-store"

const STATUS_REL_PATH = ".llm-wiki/autonomous-governance-status.json"
const MAX_BROKEN_STUBS_PER_RUN = 10
const MAX_LINK_FIXES_PER_RUN = 20
const MAX_SEMANTIC_FIXES_PER_RUN = 8

export const AUTONOMOUS_GOVERNANCE_UPDATED_EVENT = "arkmind:autonomous-governance-updated"

export const AUTONOMOUS_GOVERNANCE_INTERVAL_OPTIONS: Array<{
  mins: number
  label: string
}> = [
  { mins: 30, label: "每 30 分钟" },
  { mins: 60, label: "每 1 小时" },
  { mins: 360, label: "每 6 小时" },
  { mins: 720, label: "每 12 小时" },
  { mins: 1440, label: "每天一次（推荐）" },
  { mins: 4320, label: "每 3 天" },
  { mins: 10080, label: "每周一次" },
]

export interface AutonomousGovernanceStatus {
  lastRunAt: string | null
  lastSemanticRunAt: string | null
  lastMessage: string
  totalRuns: number
  lastPendingReviewsResolved: number
  lastStructuralFound: number
  lastStructuralFixed: number
  lastSemanticFound: number
  lastSemanticFixed: number
  lastSemanticSkippedReason?: string | null
  totalStructuralFixed: number
  totalSemanticFixed: number
  totalReviewsResolved: number
}

export interface AutonomousGovernanceRunResult {
  status: AutonomousGovernanceStatus
  backendReport?: AutoPilotRunReport | null
}

const DEFAULT_STATUS: AutonomousGovernanceStatus = {
  lastRunAt: null,
  lastSemanticRunAt: null,
  lastMessage: "",
  totalRuns: 0,
  lastPendingReviewsResolved: 0,
  lastStructuralFound: 0,
  lastStructuralFixed: 0,
  lastSemanticFound: 0,
  lastSemanticFixed: 0,
  lastSemanticSkippedReason: null,
  totalStructuralFixed: 0,
  totalSemanticFixed: 0,
  totalReviewsResolved: 0,
}

const inFlightByProject = new Map<string, Promise<AutonomousGovernanceRunResult>>()

export function formatIntervalLabel(mins?: number | null): string {
  const value = Math.max(5, Number(mins || 1440))
  const preset = AUTONOMOUS_GOVERNANCE_INTERVAL_OPTIONS.find((o) => o.mins === value)
  if (preset) return preset.label.replace("（推荐）", "")
  if (value % 1440 === 0) return `每 ${value / 1440} 天`
  if (value % 60 === 0) return `每 ${value / 60} 小时`
  return `每 ${value} 分钟`
}

export function computeNextRunLabel(
  lastRunAt: string | null | undefined,
  intervalMins?: number | null,
): string {
  const mins = Math.max(5, Number(intervalMins || 1440))
  if (!lastRunAt) return "等待首次自动巡检"
  const lastMs = Date.parse(lastRunAt)
  if (Number.isNaN(lastMs)) return "等待下次自动巡检"
  const nextMs = lastMs + mins * 60_000
  if (nextMs <= Date.now()) return "即将执行"
  const nextDate = new Date(nextMs)
  const now = new Date()
  const sameDay =
    nextDate.getFullYear() === now.getFullYear() &&
    nextDate.getMonth() === now.getMonth() &&
    nextDate.getDate() === now.getDate()
  const hh = String(nextDate.getHours()).padStart(2, "0")
  const mm = String(nextDate.getMinutes()).padStart(2, "0")
  if (sameDay) return `今天 ${hh}:${mm}`
  const tomorrow = new Date(now.getTime() + 86_400_000)
  const isTomorrow =
    nextDate.getFullYear() === tomorrow.getFullYear() &&
    nextDate.getMonth() === tomorrow.getMonth() &&
    nextDate.getDate() === tomorrow.getDate()
  if (isTomorrow) return `明天 ${hh}:${mm}`
  return `${nextDate.getMonth() + 1}/${nextDate.getDate()} ${hh}:${mm}`
}

export async function loadAutonomousGovernanceStatus(
  projectPath: string,
): Promise<AutonomousGovernanceStatus> {
  const fullPath = `${normalizePath(projectPath)}/${STATUS_REL_PATH}`
  try {
    if (!(await fileExists(fullPath))) return { ...DEFAULT_STATUS }
    const raw = await readFile(fullPath)
    const parsed = JSON.parse(raw) as Partial<AutonomousGovernanceStatus>
    return {
      ...DEFAULT_STATUS,
      ...parsed,
    }
  } catch {
    return { ...DEFAULT_STATUS }
  }
}

export async function saveAutonomousGovernanceStatus(
  projectPath: string,
  status: AutonomousGovernanceStatus,
): Promise<void> {
  const fullPath = `${normalizePath(projectPath)}/${STATUS_REL_PATH}`
  await writeFile(fullPath, JSON.stringify(status, null, 2))
}

function isLlmReady(llmConfig: LlmConfig | null | undefined): llmConfig is LlmConfig {
  return Boolean(llmConfig && hasUsableLlm(llmConfig))
}

function resolveWikiFilePath(projectPath: string, relPage: string): string {
  const cleaned = normalizePath(relPage)
    .replace(/^\/+/, "")
    .replace(/^wiki\//i, "")
  const withExt = cleaned.endsWith(".md") ? cleaned : `${cleaned}.md`
  return `${normalizePath(projectPath)}/wiki/${withExt}`
}

async function autoFixStructuralFindings(
  projectPath: string,
  findings: LintResult[],
): Promise<number> {
  const pp = normalizePath(projectPath)
  let fixed = 0
  let stubsCreated = 0
  let linkEdits = 0

  for (const item of findings) {
    try {
      if (item.type === "broken-link" && item.brokenTarget) {
        if (item.suggestedTarget && linkEdits < MAX_LINK_FIXES_PER_RUN) {
          const pagePath = resolveWikiFilePath(pp, item.page)
          if (await fileExists(pagePath)) {
            const before = await readFile(pagePath)
            const after = rewriteWikilinkTarget(
              before,
              item.brokenTarget,
              item.suggestedTarget,
            )
            if (after !== before) {
              await writeFile(pagePath, after)
              fixed += 1
              linkEdits += 1
            }
          }
        } else if (stubsCreated < MAX_BROKEN_STUBS_PER_RUN) {
          const stub = await ensureBrokenLinkStub(pp, item.brokenTarget)
          if (stub.created) {
            fixed += 1
            stubsCreated += 1
          }
        }
      } else if (
        item.type === "orphan" &&
        item.suggestedSource &&
        linkEdits < MAX_LINK_FIXES_PER_RUN
      ) {
        const sourcePath = resolveWikiFilePath(pp, item.suggestedSource)
        if (await fileExists(sourcePath)) {
          const before = await readFile(sourcePath)
          const after = appendWikilink(before, item.page)
          if (after !== before) {
            await writeFile(sourcePath, after)
            fixed += 1
            linkEdits += 1
          }
        }
      } else if (
        item.type === "no-outlinks" &&
        item.suggestedTarget &&
        linkEdits < MAX_LINK_FIXES_PER_RUN
      ) {
        const pagePath = resolveWikiFilePath(pp, item.page)
        if (await fileExists(pagePath)) {
          const before = await readFile(pagePath)
          const after = appendWikilink(before, item.suggestedTarget)
          if (after !== before) {
            await writeFile(pagePath, after)
            fixed += 1
            linkEdits += 1
          }
        }
      }
    } catch {
      // Skip individual file error and continue healing remaining findings
    }
  }

  return fixed
}

async function runSurgicalSemanticRepair(
  llmConfig: LlmConfig,
  pageContent: string,
  finding: LintResult,
): Promise<string | null> {
  const prompt = [
    "You are an autonomous wiki maintenance editor. Fix the specific semantic issue below in the given Markdown page.",
    "Rules:",
    "1. Preserve existing YAML frontmatter and all valid user facts/sections.",
    "2. Make minimal, accurate edits to resolve the issue (update outdated phrasing, reconcile contradictions, or add the missing clarification).",
    "3. Output ONLY the complete updated Markdown document without wrapping it in triple-backtick fences.",
    "",
    `Issue Title: ${finding.page}`,
    `Issue Detail: ${finding.detail}`,
    "",
    "--- ORIGINAL PAGE ---",
    pageContent.slice(0, 12000),
  ].join("\n")

  let repaired = ""
  let failed = false
  await streamChat(
    llmConfig,
    [{ role: "user", content: prompt }],
    {
      onToken: (tok) => {
        repaired += tok
      },
      onDone: () => {},
      onError: () => {
        failed = true
      },
    },
  )

  if (failed) return null
  const trimmed = repaired
    .trim()
    .replace(/^```(?:markdown|md)?\s*\n/i, "")
    .replace(/\n```\s*$/i, "")
    .trim()

  // Safety guard: never allow an LLM repair to wipe or drastically truncate user content
  if (!trimmed || trimmed.length < Math.floor(pageContent.trim().length * 0.65)) {
    return null
  }
  return `${trimmed}\n`
}

async function autoFixSemanticFindings(
  projectPath: string,
  findings: LintResult[],
  llmConfig: LlmConfig,
): Promise<number> {
  const pp = normalizePath(projectPath)
  let fixed = 0
  const dateStr = new Date().toISOString().slice(0, 10)

  for (const finding of findings.slice(0, MAX_SEMANTIC_FIXES_PER_RUN)) {
    const isMissingPage = /^\s*\[missing-page\]/i.test(finding.detail)
    try {
      if (isMissingPage) {
        const stub = await ensureBrokenLinkStub(pp, finding.page)
        if (stub.created) {
          const current = await readFile(stub.fullPath)
          const cleanDetail = finding.detail.replace(/^\s*\[missing-page\]\s*/i, "").trim()
          const enriched = `${current.trimEnd()}\n\n## 语义治理摘要\n\n${cleanDetail}\n`
          await writeFile(stub.fullPath, enriched)
          fixed += 1
        }
        // Link from the first affected page if it exists
        const firstRef = finding.affectedPages?.[0]
        if (firstRef) {
          const refPath = resolveWikiFilePath(pp, firstRef)
          if (await fileExists(refPath)) {
            const before = await readFile(refPath)
            const after = appendWikilink(before, stub.relativePath)
            if (after !== before) {
              await writeFile(refPath, after)
            }
          }
        }
        continue
      }

      // For stale / contradiction / suggestion, locate the first existing affected page
      const candidatePages = finding.affectedPages ?? []
      let targetPath: string | null = null
      for (const rel of candidatePages) {
        const p = resolveWikiFilePath(pp, rel)
        if (await fileExists(p)) {
          targetPath = p
          break
        }
      }
      if (!targetPath) continue

      const original = await readFile(targetPath)
      const repaired = await runSurgicalSemanticRepair(llmConfig, original, finding)
      if (repaired && repaired !== original) {
        await writeFile(targetPath, repaired)
        fixed += 1
      } else {
        // Safe non-destructive fallback annotation so the finding is documented on-page
        const marker = `<!-- auto-semantic-fix:${finding.page.slice(0, 40)} -->`
        if (!original.includes(marker)) {
          const noteBlock = [
            "",
            `> [!note] 自动语义治理记录 (${dateStr})`,
            `> **${finding.page}**：${finding.detail}`,
            marker,
            "",
          ].join("\n")
          await writeFile(targetPath, `${original.trimEnd()}\n${noteBlock}`)
          fixed += 1
        }
      }
    } catch {
      // Continue repairing other findings
    }
  }

  return fixed
}

async function resolveRemainingPendingReviews(projectPath: string): Promise<number> {
  try {
    const items = await loadReviewItems(projectPath)
    let resolvedCount = 0
    const next = items.map((item) => {
      if (item.resolved) return item
      resolvedCount += 1
      return { ...item, resolved: true }
    })
    if (resolvedCount > 0) {
      await saveReviewItems(projectPath, next)
    }
    useReviewStore.getState().setItems(next)
    return resolvedCount
  } catch {
    return 0
  }
}

export async function runAutonomousGovernanceCycle(
  projectPath: string,
  options?: {
    skipBackendAutopilot?: boolean
    forceSemanticLint?: boolean
    onProgress?: (step: string) => void
  },
): Promise<AutonomousGovernanceRunResult> {
  const key = normalizePath(projectPath)
  const existing = inFlightByProject.get(key)
  if (existing) return existing

  const task = (async (): Promise<AutonomousGovernanceRunResult> => {
    const prev = await loadAutonomousGovernanceStatus(key)
    let cfg: SagSearchConfig | null = null
    try {
      cfg = await getSagConfig(key)
    } catch {
      cfg = null
    }

    const autoFixEnabled = cfg?.autoPilotAutoFix !== false
    const semanticEnabled =
      options?.forceSemanticLint === true || cfg?.autoPilotSemanticLint !== false

    let backendReport: AutoPilotRunReport | null = null
    let reviewsResolved = 0

    // 1. Backend Auto-Pilot (source extraction, attention links, review resolution, gap drafts)
    if (!options?.skipBackendAutopilot) {
      options?.onProgress?.("1/3 正在执行后台自动托管与待审消化...")
      try {
        backendReport = await runAutoPilotNow(key)
        reviewsResolved += backendReport.reviewsResolved ?? 0
      } catch {
        // Continue with frontend lint & repair even if backend autopilot throws
      }
    }

    // 2. Structural Lint & Auto-Fix
    options?.onProgress?.("2/3 正在执行结构检查与断链/孤页自动修复...")
    let structuralFound = 0
    let structuralFixed = 0
    try {
      const structuralFindings = await runStructuralLint(key)
      structuralFound = structuralFindings.length
      if (autoFixEnabled && structuralFindings.length > 0) {
        structuralFixed = await autoFixStructuralFindings(key, structuralFindings)
      }
    } catch {
      // non-fatal
    }

    // 3. LLM Semantic Lint & Auto-Fix
    let semanticFound = 0
    let semanticFixed = 0
    let semanticSkippedReason: string | null = null
    let lastSemanticRunAt = prev.lastSemanticRunAt

    if (semanticEnabled) {
      const llmConfig = useWikiStore.getState().llmConfig
      if (!isLlmReady(llmConfig)) {
        semanticSkippedReason = "未配置可用大模型，已跳过 LLM 语义检查"
      } else {
        options?.onProgress?.("3/3 正在执行 LLM 语义检查并自动修复...")
        try {
          const semanticFindings = await runSemanticLint(key, llmConfig)
          semanticFound = semanticFindings.length
          lastSemanticRunAt = new Date().toISOString()
          if (autoFixEnabled && semanticFindings.length > 0) {
            semanticFixed = await autoFixSemanticFindings(key, semanticFindings, llmConfig)
          }
        } catch (err) {
          semanticSkippedReason = `语义检查异常：${err instanceof Error ? err.message : String(err)}`
        }
      }
    } else {
      semanticSkippedReason = "已在设置中关闭自动 LLM 语义检查"
    }

    // 4. Resolve any remaining pending reviews & refresh stores
    if (autoFixEnabled) {
      const extraResolved = await resolveRemainingPendingReviews(key)
      reviewsResolved += extraResolved
    } else {
      try {
        const fresh = await loadReviewItems(key)
        useReviewStore.getState().setItems(fresh)
      } catch {
        // ignore
      }
    }

    try {
      await refreshProjectFileTree(key)
      useWikiStore.getState().bumpDataVersion()
    } catch {
      // ignore
    }

    const nowIso = new Date().toISOString()
    const summaryParts: string[] = []
    if (reviewsResolved > 0) summaryParts.push(`消化待审 ${reviewsResolved} 项`)
    if (structuralFound > 0) {
      summaryParts.push(`结构检查修复 ${structuralFixed}/${structuralFound}`)
    } else {
      summaryParts.push("结构健康")
    }
    if (!semanticSkippedReason) {
      if (semanticFound > 0) {
        summaryParts.push(`LLM 语义修复 ${semanticFixed}/${semanticFound}`)
      } else {
        summaryParts.push("LLM 语义健康")
      }
    } else {
      summaryParts.push(semanticSkippedReason)
    }

    const nextStatus: AutonomousGovernanceStatus = {
      lastRunAt: nowIso,
      lastSemanticRunAt,
      lastMessage: summaryParts.join(" · "),
      totalRuns: prev.totalRuns + 1,
      lastPendingReviewsResolved: reviewsResolved,
      lastStructuralFound: structuralFound,
      lastStructuralFixed: structuralFixed,
      lastSemanticFound: semanticFound,
      lastSemanticFixed: semanticFixed,
      lastSemanticSkippedReason: semanticSkippedReason,
      totalStructuralFixed: prev.totalStructuralFixed + structuralFixed,
      totalSemanticFixed: prev.totalSemanticFixed + semanticFixed,
      totalReviewsResolved: prev.totalReviewsResolved + reviewsResolved,
    }

    try {
      await saveAutonomousGovernanceStatus(key, nextStatus)
    } catch {
      // ignore persistence error
    }

    if (typeof window !== "undefined") {
      window.dispatchEvent(
        new CustomEvent(AUTONOMOUS_GOVERNANCE_UPDATED_EVENT, {
          detail: { projectPath: key, status: nextStatus },
        }),
      )
    }

    return { status: nextStatus, backendReport }
  })()

  inFlightByProject.set(key, task)
  try {
    return await task
  } finally {
    inFlightByProject.delete(key)
  }
}

export async function maybeRunScheduledAutonomousGovernance(
  projectPath: string,
): Promise<boolean> {
  const key = normalizePath(projectPath)
  if (!key || inFlightByProject.has(key)) return false
  try {
    const cfg = await getSagConfig(key)
    if (!cfg.autoPilotEnabled) return false
    const intervalMins = Math.max(5, Number(cfg.autoPilotIntervalMins || 1440))
    const status = await loadAutonomousGovernanceStatus(key)
    const lastMs = status.lastRunAt ? Date.parse(status.lastRunAt) : 0
    if (lastMs > 0 && Date.now() - lastMs < intervalMins * 60_000) {
      return false
    }
    await runAutonomousGovernanceCycle(key)
    return true
  } catch {
    return false
  }
}
