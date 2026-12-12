import { invoke } from "@tauri-apps/api/core"
import { normalizePath } from "@/lib/path-utils"

export interface SagSearchConfig {
  enabled: boolean
  maxHops: number
  includeRawSources: boolean
  diversify: boolean
  candidateK: number
  seedK: number
  expansionTermLimit: number
  jevEnabled: boolean
  jevEndpoint: string
  jevModel: string
  jevApiKey: string
  jevTimeoutSecs: number
  // Search-driven dynamic governance ("All Your Attention Is Your Need")
  attentionRerankEnabled: boolean
  attentionBoostWeight: number
  autoGovernanceEnabled: boolean
  autoGovernanceEveryNQueries: number
  governanceMinGapQueries: number
  governanceMinCooccurrence: number
  governanceAutoApplyLinks: boolean
  governanceWriteDigest: boolean
  // Progressive source extraction & attention-driven rule evolution
  autoExtractOnUpload: boolean
  autoEvolveExtractionRules: boolean
  autoRuleVolumeThreshold: number
  autoPilotEnabled?: boolean
  autoPilotIntervalMins?: number
  autoPilotSemanticLint?: boolean
  autoPilotAutoFix?: boolean
}

export interface SagIndexStatus {
  dbPath: string
  dbSizeBytes: number
  documentCount: number
  wikiCount: number
  extractedCount: number
  sourceCount: number
  chunkCount: number
  indexVersion: number
  jevConfigured: boolean
}

export interface SagSyncStats {
  indexedFiles: number
  skippedUnchanged: number
  removedFiles: number
  totalChunks: number
  elapsedMs: number
}

export interface ExtractionRule {
  id: string
  name: string
  theme?: string
  description: string
  origin: "default" | "user" | "attention-auto" | "volume-auto"
  enabled: boolean
  focusKeywords: string[]
  sectionPatterns: string[]
  includeHeadings: boolean
  includeTables: boolean
  includeMetricsLines: boolean
  contextSentences: number
  maxOutputChars: number
  autoCompileWiki: boolean
  sourceFilter: string[]
  createdAt: number
  updatedAt: number
}

export interface ExtractionArtifact {
  sourcePath: string
  extractedPath: string
  wikiPath?: string | null
  ruleId: string
  ruleName: string
  theme?: string
  originalChars: number
  extractedChars: number
  matchedSegments: number
  indexed: boolean
}

export interface BatchExtractionResult {
  ruleId: string
  processedSources: number
  artifacts: ExtractionArtifact[]
}

export interface EvolvedExtractionSummary {
  rulesCreated: ExtractionRule[]
  artifacts: ExtractionArtifact[]
}

export interface GovernanceTopic {
  term: string
  count: number
}

export interface HotDocumentStat {
  path: string
  title: string
  sourceKind: string
  impressionCount: number
  clickCount: number
  heat: number
  lastHitAt: number
}

export interface QueryGapCandidate {
  normalizedQuery: string
  sampleQuery: string
  searchCount: number
  avgHits: number
  maxTopScore: number
  lastSearchedAt: number
}

export interface EmergingLinkCandidate {
  pathA: string
  titleA: string
  pathB: string
  titleB: string
  weight: number
  hitCount: number
  sharedQueries: string[]
}

export interface ColdPageCandidate {
  path: string
  title: string
  outgoingLinks: number
  impressionCount: number
}

export interface SagAttentionReport {
  totalQueries: number
  totalClicks: number
  hotTopics: GovernanceTopic[]
  hotWikiPages: HotDocumentStat[]
  hotRawSources: HotDocumentStat[]
  knowledgeGaps: QueryGapCandidate[]
  emergingLinks: EmergingLinkCandidate[]
  coldPages: ColdPageCandidate[]
}

export interface SagGovernanceRunResult {
  reviewsAdded: number
  gapReviewsAdded: number
  sourcePromotionReviewsAdded: number
  linkSuggestionsAdded: number
  linksAutoApplied: number
  evolvedRulesCount: number
  reextractedFilesCount: number
  evolvedExtraction: EvolvedExtractionSummary
  digestWritten: boolean
  report: SagAttentionReport
}

export async function getSagIndexStatus(projectPath: string): Promise<SagIndexStatus> {
  return invoke<SagIndexStatus>("sag_index_status", {
    projectPath: normalizePath(projectPath),
  })
}

export async function rebuildSagIndex(
  projectPath: string,
  includeRawSources?: boolean,
): Promise<SagSyncStats> {
  return invoke<SagSyncStats>("sag_index_rebuild", {
    projectPath: normalizePath(projectPath),
    includeRawSources: includeRawSources ?? null,
  })
}

export async function getSagConfig(projectPath: string): Promise<SagSearchConfig> {
  return invoke<SagSearchConfig>("sag_get_config", {
    projectPath: normalizePath(projectPath),
  })
}

export async function saveSagConfig(
  projectPath: string,
  config: SagSearchConfig,
): Promise<void> {
  return invoke<void>("sag_save_config", {
    projectPath: normalizePath(projectPath),
    config,
  })
}

export async function recordAttentionClick(
  projectPath: string,
  path: string,
  query?: string,
  dwellMs?: number,
): Promise<void> {
  try {
    await invoke<void>("sag_record_attention_click", {
      projectPath: normalizePath(projectPath),
      path: normalizePath(path),
      query: query ?? null,
      dwellMs: dwellMs ?? null,
    })
  } catch {
    // Non-blocking telemetry
  }
}

export async function getAttentionReport(projectPath: string): Promise<SagAttentionReport> {
  return invoke<SagAttentionReport>("sag_get_attention_report", {
    projectPath: normalizePath(projectPath),
  })
}

export async function runKnowledgeGovernance(
  projectPath: string,
  autoApplyLinks?: boolean,
): Promise<SagGovernanceRunResult> {
  return invoke<SagGovernanceRunResult>("sag_run_governance", {
    projectPath: normalizePath(projectPath),
    autoApplyLinks: autoApplyLinks ?? null,
  })
}

export async function listExtractionRules(projectPath: string): Promise<ExtractionRule[]> {
  return invoke<ExtractionRule[]>("sag_list_extraction_rules", {
    projectPath: normalizePath(projectPath),
  })
}

export async function saveExtractionRule(
  projectPath: string,
  rule: ExtractionRule,
): Promise<ExtractionRule> {
  return invoke<ExtractionRule>("sag_save_extraction_rule", {
    projectPath: normalizePath(projectPath),
    rule,
  })
}

export async function deleteExtractionRule(
  projectPath: string,
  ruleId: string,
): Promise<boolean> {
  return invoke<boolean>("sag_delete_extraction_rule", {
    projectPath: normalizePath(projectPath),
    ruleId,
  })
}

export async function extractSourceFile(
  projectPath: string,
  sourcePath: string,
  ruleId?: string,
): Promise<ExtractionArtifact | null> {
  return invoke<ExtractionArtifact | null>("sag_extract_source", {
    projectPath: normalizePath(projectPath),
    sourcePath: normalizePath(sourcePath),
    ruleId: ruleId ?? null,
  })
}

export async function extractAllSources(
  projectPath: string,
  ruleId?: string,
): Promise<BatchExtractionResult> {
  return invoke<BatchExtractionResult>("sag_extract_all_sources", {
    projectPath: normalizePath(projectPath),
    ruleId: ruleId ?? null,
  })
}


export interface AutoPilotStatus {
  enabled: boolean
  intervalMins: number
  lastRunAt: string | null
  lastMessage: string | null
  totalRuns: number
  totalReviewsResolved: number
  totalDraftsCreated: number
  totalLinksApplied: number
}

export interface AutoPilotRunReport {
  ok: boolean
  extractedFiles: number
  linksApplied: number
  reviewsResolved: number
  draftsCreated: number
  message: string
  ranAt: string
}

export async function getAutoPilotStatus(projectPath: string): Promise<AutoPilotStatus> {
  return invoke<AutoPilotStatus>("sag_get_autopilot_status", { projectPath })
}

export async function runAutoPilotNow(projectPath: string): Promise<AutoPilotRunReport> {
  return invoke<AutoPilotRunReport>("sag_run_autopilot_now", { projectPath })
}
