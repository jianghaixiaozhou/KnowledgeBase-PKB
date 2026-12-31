import { findLlmPreset } from "@/components/settings/llm-presets"
import { resolveConfig } from "@/components/settings/preset-resolver"
import { hasUsableLlm } from "@/lib/has-usable-llm"
import type {
  LlmConfig,
  ProjectLlmOverride,
  CustomLlmPreset,
  ProviderConfigs,
  TaskModelRoutingConfig,
} from "@/stores/wiki-store"
import { useWikiStore } from "@/stores/wiki-store"

export type LlmTaskKind = "chat" | "ingest" | "verify" | "orchestrate"

export function resolveProjectLlmConfig(
  globalConfig: LlmConfig,
  providerConfigs: ProviderConfigs,
  projectOverride: ProjectLlmOverride,
  customPresets: CustomLlmPreset[] = [],
): LlmConfig {
  // Keep this fallback contract aligned with project_llm_config in
  // src-tauri/src/api_server.rs. Native API/MCP callers resolve the same
  // persisted override without running this TypeScript code.
  if (!projectOverride.enabled || !projectOverride.presetId) return globalConfig
  const preset = findLlmPreset(projectOverride.presetId, customPresets)
  if (!preset) return globalConfig
  const baseOverride = providerConfigs[projectOverride.presetId]
  const override = projectOverride.model.trim()
    ? { ...baseOverride, model: projectOverride.model.trim() }
    : baseOverride
  return resolveConfig(preset, override, globalConfig)
}

export function projectLlmProfile(
  config: LlmConfig,
): Omit<LlmConfig, "apiKey" | "customHeaders" | "fallbackConfigs"> {
  // Headers can contain gateway credentials, so keep them in the provider
  // credential record and merge them at runtime just like the API key.
  const {
    apiKey: _apiKey,
    customHeaders: _customHeaders,
    fallbackConfigs: _fallbackConfigs,
    ...profile
  } = config
  return profile
}

function dedupePresetIds(ids: Array<string | null | undefined>): string[] {
  const seen = new Set<string>()
  const out: string[] = []
  for (const raw of ids) {
    if (typeof raw !== "string") continue
    const trimmed = raw.trim()
    if (!trimmed || seen.has(trimmed)) continue
    seen.add(trimmed)
    out.push(trimmed)
  }
  return out
}

/**
 * Returns the explicit ordered preset ID list configured for a task
 * (without implicit cross-task fallback). Used by Settings UI.
 */
export function getDirectTaskPresetIds(
  task: LlmTaskKind,
  routing: TaskModelRoutingConfig,
): string[] {
  if (task === "chat") {
    return routing.chatPresetIds !== undefined
      ? dedupePresetIds(routing.chatPresetIds)
      : dedupePresetIds([routing.chatPresetId])
  }
  if (task === "ingest") {
    return routing.ingestPresetIds !== undefined
      ? dedupePresetIds(routing.ingestPresetIds)
      : dedupePresetIds([routing.ingestPresetId])
  }
  if (task === "verify") {
    return routing.verifyPresetIds !== undefined
      ? dedupePresetIds(routing.verifyPresetIds)
      : dedupePresetIds([routing.verifyPresetId])
  }
  return routing.orchestratePresetIds !== undefined
    ? dedupePresetIds(routing.orchestratePresetIds)
    : dedupePresetIds([routing.orchestratePresetId])
}

/**
 * Returns the effective ordered preset ID list for a task, including
 * cross-task defaults (`verify` -> `ingest`, `orchestrate` -> `chat`).
 */
export function getTaskPresetIds(
  task: LlmTaskKind,
  routing: TaskModelRoutingConfig,
): string[] {
  const direct = getDirectTaskPresetIds(task, routing)
  if (direct.length > 0) return direct
  if (task === "verify") return getDirectTaskPresetIds("ingest", routing)
  if (task === "orchestrate") return getDirectTaskPresetIds("chat", routing)
  return []
}

function llmConfigFingerprint(cfg: LlmConfig): string {
  return [
    cfg.provider,
    cfg.model.trim(),
    cfg.customEndpoint.trim(),
    cfg.ollamaUrl.trim(),
    cfg.apiMode ?? "",
  ].join("|")
}

/**
 * Resolve the full ordered candidate chain for a task.
 * Valid task presets appear first in user-selected order; the active global
 * config is appended at the end as a final safety net when usable and distinct.
 */
export function resolveTaskLlmConfigChain(
  task: LlmTaskKind,
  fallback: LlmConfig,
  providerConfigs: ProviderConfigs,
  routing: TaskModelRoutingConfig,
  projectOverride?: ProjectLlmOverride,
  customPresets: CustomLlmPreset[] = [],
): LlmConfig[] {
  if (projectOverride?.enabled) return [fallback]

  const presetIds = getTaskPresetIds(task, routing)
  if (presetIds.length === 0) return [fallback]

  const resolved: LlmConfig[] = []
  const seenFingerprints = new Set<string>()
  for (const presetId of presetIds) {
    const preset = findLlmPreset(presetId, customPresets)
    if (!preset) continue
    const cfg = resolveConfig(preset, providerConfigs[presetId], fallback)
    const fp = llmConfigFingerprint(cfg)
    if (seenFingerprints.has(fp)) continue
    seenFingerprints.add(fp)
    resolved.push(cfg)
  }

  if (resolved.length === 0) return [fallback]

  if (hasUsableLlm(fallback) && !seenFingerprints.has(llmConfigFingerprint(fallback))) {
    resolved.push(fallback)
  }

  return resolved
}

/**
 * Resolve a task-specific provider from the current preset overrides.
 * Routing stores preset ids rather than credential snapshots so API-key,
 * endpoint, and model edits take effect immediately. Missing/deleted preset
 * ids fail safely to the next configured preset or the active global config.
 * When multiple models are configured, remaining candidates are attached to
 * `fallbackConfigs` so `streamChat` can fail over sequentially.
 */
export function resolveTaskLlmConfig(
  task: LlmTaskKind,
  fallback: LlmConfig,
  providerConfigs: ProviderConfigs,
  routing: TaskModelRoutingConfig,
  projectOverride?: ProjectLlmOverride,
  customPresets: CustomLlmPreset[] = [],
): LlmConfig {
  const chain = resolveTaskLlmConfigChain(
    task,
    fallback,
    providerConfigs,
    routing,
    projectOverride,
    customPresets,
  )
  if (chain.length === 0) return fallback
  const [primary, ...rest] = chain
  if (rest.length === 0) return primary
  return {
    ...primary,
    fallbackConfigs: rest,
  }
}

/** Resolve against one atomic Zustand snapshot for imperative/background code. */
export function getTaskLlmConfig(task: LlmTaskKind, fallback?: LlmConfig): LlmConfig {
  const state = useWikiStore.getState()
  return resolveTaskLlmConfig(
    task,
    fallback ?? state.llmConfig,
    state.providerConfigs,
    state.taskModelRouting,
    state.projectLlmOverride,
    state.customLlmPresets,
  )
}
