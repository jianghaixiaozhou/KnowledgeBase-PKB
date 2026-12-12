import { useCallback, useEffect, useMemo, useState } from "react"
import {
  Copy,
  Eye,
  EyeOff,
  ExternalLink,
  FolderUp,
  RefreshCw,
  Server,
  ShieldAlert,
} from "lucide-react"
import { useTranslation } from "react-i18next"
import { openUrl } from "@tauri-apps/plugin-opener"
import { apiServerStatus, mcpServerEntryPath } from "@/commands/fs"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { API_SERVER_BASE_URL, API_SERVER_HEALTH_URL } from "@/lib/api-server-constants"
import { generateApiToken } from "@/lib/api-token"
import { getLanIps } from "@/lib/cloud-sync"
import { useWikiStore } from "@/stores/wiki-store"
import type { SettingsDraft, DraftSetter } from "../settings-types"

interface Props {
  draft: SettingsDraft
  setDraft: DraftSetter
}

interface ApiHealth {
  ok?: boolean
  status?: string
  enabled?: boolean
  mcpEnabled?: boolean
  authRequired?: boolean
  authConfigured?: boolean
  allowUnauthenticated?: boolean
  allowLanAccess?: boolean
  tokenSource?: "env" | "store" | "none"
}

/**
 * Documented endpoint surface. Kept in lock-step with
 * `src-tauri/src/api_server.rs::handle_request`. When you add or remove
 * a route there, update this list — it's the only place users discover
 * the API contract until we ship a proper OpenAPI doc.
 */
export const API_ENDPOINTS: Array<{ method: "GET" | "POST" | "PATCH"; path: string; noteKey: string }> = [
  { method: "GET", path: "/api/v1/health", noteKey: "endpointHealthNote" },
  { method: "GET", path: "/api/v1/projects", noteKey: "endpointProjectsNote" },
  { method: "GET", path: "/api/v1/projects/{id}/files", noteKey: "endpointFilesNote" },
  { method: "GET", path: "/api/v1/projects/{id}/files/content", noteKey: "endpointContentNote" },
  { method: "GET", path: "/api/v1/projects/{id}/reviews", noteKey: "endpointReviewsNote" },
  { method: "PATCH", path: "/api/v1/projects/{id}/reviews/{reviewId}", noteKey: "endpointPatchReviewNote" },
  { method: "POST", path: "/api/v1/projects/{id}/reviews/resolve", noteKey: "endpointBulkResolveNote" },
  { method: "POST", path: "/api/v1/projects/{id}/search", noteKey: "endpointSearchNote" },
  { method: "GET", path: "/api/v1/projects/{id}/graph", noteKey: "endpointGraphNote" },
  { method: "GET", path: "/api/v1/projects/{id}/sources/folders", noteKey: "endpointSourceFoldersNote" },
  { method: "POST", path: "/api/v1/projects/{id}/sources/upload", noteKey: "endpointSourceUploadNote" },
  { method: "GET", path: "/api/v1/projects/{id}/audit", noteKey: "endpointAuditNote" },
  { method: "POST", path: "/api/v1/projects/{id}/sources/rescan", noteKey: "endpointRescanNote" },
  { method: "POST", path: "/api/v1/projects/{id}/pages/embed", noteKey: "endpointEmbedPageNote" },
  { method: "POST", path: "/api/v1/projects/{id}/chat", noteKey: "endpointChatNote" },
  { method: "POST", path: "/api/v1/projects/{id}/chat/{sessionId}/cancel", noteKey: "endpointChatCancelNote" },
]

export function ApiServerSection({ draft, setDraft }: Props) {
  const { t } = useTranslation()
  const [showToken, setShowToken] = useState(false)
  const [copiedField, setCopiedField] = useState<"token" | "curl" | "chat" | "mcp" | "uploadPrompt" | null>(null)
  const [serverStatus, setServerStatus] = useState<string>("...")
  const [health, setHealth] = useState<ApiHealth | null>(null)
  const [mcpEntryPath, setMcpEntryPath] = useState<string | null>(null)
  const [mcpPathError, setMcpPathError] = useState<string | null>(null)
  const [lanIps, setLanIps] = useState<string[]>([])
  const [remoteHost, setRemoteHost] = useState<string>("127.0.0.1")
  const [auditEntries, setAuditEntries] = useState<
    Array<{ ts: number; method: string; path: string; tier: string; status: number; target?: string; bytes?: number; durationMs?: number }>
  >([])
  const [auditLoading, setAuditLoading] = useState(false)
  const [auditError, setAuditError] = useState<string | null>(null)
  const persistedApiConfig = useWikiStore((s) => s.apiConfig)

  useEffect(() => {
    let alive = true
    apiServerStatus()
      .then((s) => {
        if (alive) setServerStatus(s)
      })
      .catch(() => {
        if (alive) setServerStatus("unknown")
      })
    fetch(API_SERVER_HEALTH_URL)
      .then((res) => res.json() as Promise<ApiHealth>)
      .then((value) => {
        if (alive) setHealth(value)
      })
      .catch(() => {
        if (alive) setHealth(null)
      })
    mcpServerEntryPath()
      .then((path) => {
        if (!alive) return
        setMcpEntryPath(path)
        setMcpPathError(null)
      })
      .catch((err) => {
        if (!alive) return
        setMcpEntryPath(null)
        setMcpPathError(err instanceof Error ? err.message : String(err))
      })
    getLanIps()
      .then((ips) => {
        if (!alive) return
        setLanIps(ips)
        if (ips.length > 0) {
          setRemoteHost((prev) => (prev === "127.0.0.1" ? ips[0] : prev))
        }
      })
      .catch(() => {
        if (alive) setLanIps([])
      })
    return () => {
      alive = false
    }
  }, [])

  const handleGenerate = useCallback(() => {
    setDraft("apiToken", generateApiToken())
    setShowToken(true)
  }, [setDraft])

  const handleCopyToken = useCallback(async () => {
    if (!draft.apiToken) return
    try {
      await navigator.clipboard.writeText(draft.apiToken)
      setCopiedField("token")
      setTimeout(() => setCopiedField(null), 1500)
    } catch (err) {
      console.error("[api-settings] copy token failed:", err)
    }
  }, [draft.apiToken])

  const sampleCurl = useMemo(() => {
    if (draft.apiAllowUnauthenticated) {
      return `curl ${API_SERVER_BASE_URL}/api/v1/projects`
    }
    // Show the user a complete, paste-runnable example. The Bearer
    // header is the recommended auth (never put the token in URL
    // query — it leaks into logs / shell history / Referer).
    const tokenForExample = draft.apiToken || "<your-token>"
    return `curl -H "Authorization: Bearer ${tokenForExample}" ${API_SERVER_BASE_URL}/api/v1/projects`
  }, [draft.apiAllowUnauthenticated, draft.apiToken])

  const sampleChatCurl = useMemo(() => {
    const tokenForExample = health?.tokenSource === "env"
      ? "$LLM_WIKI_API_TOKEN"
      : draft.apiToken || "<your-token>"
    return `curl -N -X POST \\
  -H "Authorization: Bearer ${tokenForExample}" \\
  -H 'Content-Type: application/json' \\
  -H 'Accept: text/event-stream' \\
  ${API_SERVER_BASE_URL}/api/v1/projects/current/chat \\
  -d '{"message":"Summarize this knowledge base.","stream":true}'`
  }, [draft.apiToken, health?.tokenSource])

  const remoteBaseUrl = useMemo(() => {
    const cleanHost = (draft.apiAllowLanAccess ? remoteHost : "127.0.0.1").trim() || "127.0.0.1"
    if (cleanHost.startsWith("http://") || cleanHost.startsWith("https://")) {
      return cleanHost.replace(/\/+$/, "")
    }
    return cleanHost.includes(":") ? `http://${cleanHost}` : `http://${cleanHost}:19828`
  }, [draft.apiAllowLanAccess, remoteHost])

  const sampleMcpConfig = useMemo(() => {
    if (!mcpEntryPath) return ""
    const env: Record<string, string> = {}
    if (draft.apiAllowLanAccess && remoteBaseUrl !== API_SERVER_BASE_URL) {
      env.LLM_WIKI_API_BASE_URL = remoteBaseUrl
    }
    if (health?.tokenSource === "env") {
      env.LLM_WIKI_API_TOKEN = "<same value as the LLM Wiki process environment>"
    } else if (draft.apiToken) {
      env.LLM_WIKI_API_TOKEN = draft.apiToken
    } else if (!draft.apiAllowUnauthenticated) {
      env.LLM_WIKI_API_TOKEN = "<your-token>"
    }
    return JSON.stringify(
      {
        mcpServers: {
          "llm-wiki": {
            command: "node",
            args: [mcpEntryPath],
            ...(Object.keys(env).length > 0 ? { env } : {}),
          },
        },
      },
      null,
      2,
    )
  }, [draft.apiAllowLanAccess, draft.apiAllowUnauthenticated, draft.apiToken, health?.tokenSource, mcpEntryPath, remoteBaseUrl])

  const remoteUploadPrompt = useMemo(() => {
    const tokenVal =
      health?.tokenSource === "env"
        ? "$LLM_WIKI_API_TOKEN"
        : draft.apiToken.trim() || "<your-token>"
    const defaultSubdir = draft.apiSourceUploadDefaultSubdir.trim() || "远程上传"
    const subdirRule = draft.apiSourceUploadAllowCreateSubdir
      ? `优先选择最匹配的已有子目录；如果没有合适分类，可自主创建一个简明的新子目录名作为 subdir；若省略 subdir 则落盘到默认目录「${defaultSubdir}」。`
      : `请从已返回的 folders 中选择一个最匹配的已有子目录（当前已禁止创建新目录），或省略 subdir 落盘到默认目录「${defaultSubdir}」。`
    return [
      "你现在具备向我的 ArkMind / LLM Wiki 知识库远程上传原始资料文件（raw/sources/）的能力：",
      "",
      `- 服务地址：${remoteBaseUrl}`,
      `- 认证方式：Authorization: Bearer ${tokenVal}`,
      `- 单文件大小上限：${draft.apiSourceUploadMaxMb} MB`,
      `- 覆盖已有文件：${draft.apiSourceUploadAllowOverwrite ? "允许（需传 overwrite: true）" : "禁止（同名文件将返回 409）"}`,
      `- 上传后自动入库：${draft.apiSourceUploadAutoIngest ? "开启" : "关闭"}`,
      "",
      "【标准两步上传流程（重要）】",
      "1. 先查询当前知识库 raw/sources/ 下的已有目录结构：",
      "   - 若已接入 MCP：直接调用工具 `llm_wiki_list_source_folders`",
      `   - 若通过 HTTP 调用：`,
      `     curl -H "Authorization: Bearer ${tokenVal}" ${remoteBaseUrl}/api/v1/projects/current/sources/folders`,
      "",
      `2. ${subdirRule}`,
      "   - 若已接入 MCP：调用 `llm_wiki_upload_source`（支持传 `content` 文本、`content_base64` 二进制或 `local_file_path` 本地路径，以及 `subdir` 与 `filename`）",
      "   - 若通过 HTTP 上传文本（JSON）：",
      `     curl -X POST "${remoteBaseUrl}/api/v1/projects/current/sources/upload" \\`,
      `       -H "Authorization: Bearer ${tokenVal}" \\`,
      `       -H "Content-Type: application/json" \\`,
      `       -d '{"filename":"笔记.md","subdir":"${defaultSubdir}","content":"# 标题\\n正文内容"}'`,
      "   - 若通过 HTTP 上传 PDF/Word/图片等二进制文件（multipart/form-data）：",
      `     curl -X POST "${remoteBaseUrl}/api/v1/projects/current/sources/upload" \\`,
      `       -H "Authorization: Bearer ${tokenVal}" \\`,
      `       -F "subdir=${defaultSubdir}" \\`,
      `       -F "file=@/path/to/report.pdf"`,
    ].join("\n")
  }, [
    draft.apiSourceUploadAllowCreateSubdir,
    draft.apiSourceUploadAllowOverwrite,
    draft.apiSourceUploadAutoIngest,
    draft.apiSourceUploadDefaultSubdir,
    draft.apiSourceUploadMaxMb,
    draft.apiToken,
    health?.tokenSource,
    remoteBaseUrl,
  ])

  const hasUnsavedApiConfig =
    persistedApiConfig.enabled !== draft.apiEnabled ||
    persistedApiConfig.allowUnauthenticated !== draft.apiAllowUnauthenticated ||
    persistedApiConfig.allowLanAccess !== draft.apiAllowLanAccess ||
    persistedApiConfig.mcpEnabled !== draft.apiMcpEnabled ||
    persistedApiConfig.token !== draft.apiToken.trim() ||
    (persistedApiConfig.sourceUploadEnabled === true) !== draft.apiSourceUploadEnabled ||
    (persistedApiConfig.sourceUploadDefaultSubdir ?? "远程上传") !== draft.apiSourceUploadDefaultSubdir.trim() ||
    (persistedApiConfig.sourceUploadAllowCreateSubdir !== false) !== draft.apiSourceUploadAllowCreateSubdir ||
    (persistedApiConfig.sourceUploadAllowOverwrite === true) !== draft.apiSourceUploadAllowOverwrite ||
    (persistedApiConfig.sourceUploadMaxMb ?? 20) !== draft.apiSourceUploadMaxMb ||
    (persistedApiConfig.sourceUploadAutoIngest !== false) !== draft.apiSourceUploadAutoIngest

  const handleCopyCurl = useCallback(async () => {
    try {
      await navigator.clipboard.writeText(sampleCurl)
      setCopiedField("curl")
      setTimeout(() => setCopiedField(null), 1500)
    } catch (err) {
      console.error("[api-settings] copy curl failed:", err)
    }
  }, [sampleCurl])

  const handleCopyChatCurl = useCallback(async () => {
    try {
      await navigator.clipboard.writeText(sampleChatCurl)
      setCopiedField("chat")
      setTimeout(() => setCopiedField(null), 1500)
    } catch (err) {
      console.error("[api-settings] copy streaming chat curl failed:", err)
    }
  }, [sampleChatCurl])

  const handleCopyMcpConfig = useCallback(async () => {
    if (!mcpEntryPath) return
    try {
      await navigator.clipboard.writeText(sampleMcpConfig)
      setCopiedField("mcp")
      setTimeout(() => setCopiedField(null), 1500)
    } catch (err) {
      console.error("[api-settings] copy MCP config failed:", err)
    }
  }, [mcpEntryPath, sampleMcpConfig])

  const handleCopyUploadPrompt = useCallback(async () => {
    try {
      await navigator.clipboard.writeText(remoteUploadPrompt)
      setCopiedField("uploadPrompt")
      setTimeout(() => setCopiedField(null), 1500)
    } catch (err) {
      console.error("[api-settings] copy upload prompt failed:", err)
    }
  }, [remoteUploadPrompt])

  const handleLoadAudit = useCallback(async () => {
    setAuditLoading(true)
    setAuditError(null)
    try {
      const headers: Record<string, string> = { Accept: "application/json" }
      const token = persistedApiConfig.token?.trim()
      if (token) headers.Authorization = `Bearer ${token}`
      const res = await fetch(`${API_SERVER_BASE_URL}/api/v1/projects/current/audit?limit=20`, { headers })
      const data = (await res.json()) as {
        ok?: boolean
        error?: string
        entries?: Array<{ ts: number; method: string; path: string; tier: string; status: number; target?: string; bytes?: number; durationMs?: number }>
      }
      if (!res.ok || data.ok === false) {
        throw new Error(data.error || `HTTP ${res.status}`)
      }
      setAuditEntries(Array.isArray(data.entries) ? data.entries : [])
    } catch (err) {
      setAuditError(err instanceof Error ? err.message : String(err))
    } finally {
      setAuditLoading(false)
    }
  }, [persistedApiConfig.token])

  const handleOpenHealth = useCallback(() => {
    void openUrl(API_SERVER_HEALTH_URL).catch((err) => {
      console.error("[api-settings] open health failed:", err)
    })
  }, [])

  const statusLabel = useMemo(() => {
    if (!draft.apiEnabled) {
      return t("settings.sections.apiServer.statusDisabled", { defaultValue: "Disabled" })
    }
    if (health?.allowUnauthenticated || draft.apiAllowUnauthenticated) {
      return t("settings.sections.apiServer.statusOpen", { defaultValue: "Running, no auth" })
    }
    if (serverStatus === "running" && health?.authConfigured === false && !draft.apiToken) {
      return t("settings.sections.apiServer.statusNoToken", { defaultValue: "Running, no token" })
    }
    switch (serverStatus) {
      case "running":
        return t("settings.sections.apiServer.statusRunning", { defaultValue: "Running" })
      case "starting":
        return t("settings.sections.apiServer.statusStarting", { defaultValue: "Starting…" })
      case "port_conflict":
        return t("settings.sections.apiServer.statusPortConflict", {
          defaultValue: "Port 19828 in use",
        })
      case "error":
        return t("settings.sections.apiServer.statusError", { defaultValue: "Error" })
      case "unknown":
        return t("settings.sections.apiServer.statusUnknown", { defaultValue: "Unknown" })
      default:
        return serverStatus
    }
  }, [draft.apiAllowUnauthenticated, draft.apiEnabled, draft.apiToken, health, serverStatus, t])

  const statusToneClass =
    !draft.apiEnabled
      ? "text-muted-foreground"
      : (health?.allowUnauthenticated || draft.apiAllowUnauthenticated)
        ? "text-amber-700 dark:text-amber-400"
        : serverStatus === "running"
      ? "text-emerald-600 dark:text-emerald-400"
      : serverStatus === "starting"
        ? "text-muted-foreground"
        : serverStatus === "unknown"
          ? "text-muted-foreground"
          : "text-destructive"

  const tokenStrength: "unused" | "missing" | "weak" | "ok" = draft.apiAllowUnauthenticated
    ? "unused"
    : !draft.apiToken
      ? "missing"
      : draft.apiToken.length < 16
        ? "weak"
        : "ok"

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-xl font-semibold">
          {t("settings.sections.apiServer.title", { defaultValue: "API + MCP" })}
        </h2>
        <p className="mt-1 text-sm text-muted-foreground">
          {t("settings.sections.apiServer.description", {
            defaultValue:
              "Expose LLM Wiki to your own tools through the local HTTP API, and optionally through the bundled MCP server for agent clients.",
          })}
        </p>
      </div>

      {/* ── Enable + status ───────────────────────────────────────── */}
      <div className="space-y-4 rounded-lg border border-border/60 bg-muted/20 p-4">
        <label className="flex items-start gap-3">
          <input
            type="checkbox"
            checked={draft.apiEnabled}
            onChange={(event) => setDraft("apiEnabled", event.target.checked)}
            className="mt-1 h-4 w-4"
          />
          <div className="space-y-1">
            <div className="flex items-center gap-2 text-sm font-semibold">
              <Server className="h-4 w-4 text-muted-foreground" />
              {t("settings.sections.apiServer.enable", {
                defaultValue: "Enable local HTTP API",
              })}
            </div>
            <p className="text-xs leading-relaxed text-muted-foreground">
              {t("settings.sections.apiServer.enableHint", {
                defaultValue:
                  "Disable to make every non-/health endpoint return 503 even if a token is configured. Useful as a kill-switch without unsetting the token.",
              })}
            </p>
          </div>
        </label>

        <label className="flex items-start gap-3 rounded-md border border-amber-200 bg-amber-50 px-3 py-2 dark:border-amber-900/50 dark:bg-amber-950/30">
          <input
            type="checkbox"
            checked={draft.apiAllowUnauthenticated}
            onChange={(event) => setDraft("apiAllowUnauthenticated", event.target.checked)}
            className="mt-1 h-4 w-4"
          />
          <div className="space-y-1">
            <div className="text-sm font-semibold text-amber-900 dark:text-amber-200">
              {t("settings.sections.apiServer.allowUnauthenticated", {
                defaultValue: "Allow access without a token",
              })}
            </div>
            <p className="text-xs leading-relaxed text-amber-900 dark:text-amber-200">
              {t("settings.sections.apiServer.allowUnauthenticatedHint", {
                defaultValue:
                  "Use only for trusted local agents. Any process or browser page on this machine can call the API while this is enabled.",
              })}
            </p>
          </div>
        </label>

        <label className="flex items-start gap-3 rounded-md border border-border/60 bg-background/40 px-3 py-2">
          <input
            type="checkbox"
            checked={draft.apiAllowLanAccess}
            onChange={(event) => setDraft("apiAllowLanAccess", event.target.checked)}
            className="mt-1 h-4 w-4"
          />
          <div className="space-y-1">
            <div className="text-sm font-semibold">
              {t("settings.sections.apiServer.allowLanAccess", {
                defaultValue: "Allow API and Clip server access from the local network",
              })}
            </div>
            <p className="text-xs leading-relaxed text-muted-foreground">
              {t("settings.sections.apiServer.allowLanAccessHint", {
                defaultValue:
                  "After restarting the app, the API and Clip server listen on 0.0.0.0 instead of 127.0.0.1. Use only on trusted networks, and keep token auth enabled unless you fully trust the LAN.",
              })}
            </p>
          </div>
        </label>

        <div className="grid grid-cols-1 gap-3 rounded-md border border-border/60 bg-background/40 p-3 text-sm sm:grid-cols-2">
          <div className="space-y-0.5">
            <div className="text-[11px] uppercase tracking-wide text-muted-foreground">
              {t("settings.sections.apiServer.status", { defaultValue: "Status" })}
            </div>
            <div className={`font-mono text-xs ${statusToneClass}`}>{statusLabel}</div>
          </div>
          <div className="space-y-0.5">
            <div className="text-[11px] uppercase tracking-wide text-muted-foreground">
              {t("settings.sections.apiServer.baseUrl", { defaultValue: "Base URL" })}
            </div>
            <div className="font-mono text-xs">{API_SERVER_BASE_URL}</div>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <Button variant="outline" size="sm" onClick={handleOpenHealth} className="gap-1.5">
            <ExternalLink className="h-3.5 w-3.5" />
            {t("settings.sections.apiServer.openHealth", { defaultValue: "Open /health" })}
          </Button>
          <span className="text-[11px] text-muted-foreground">
            {t("settings.sections.apiServer.openHealthHint", {
              defaultValue: "/health never requires authentication. Other endpoints follow the access mode below, except Agent chat, which always requires a token.",
            })}
          </span>
        </div>
      </div>

      {/* ── Token ─────────────────────────────────────────────────── */}
      <div className="space-y-3 rounded-lg border border-border/60 bg-muted/20 p-4">
        <div>
          <h3 className="text-sm font-semibold">
            {t("settings.sections.apiServer.token", { defaultValue: "Access token" })}
          </h3>
          <p className="mt-1 text-xs leading-relaxed text-muted-foreground">
            {t("settings.sections.apiServer.tokenHint", {
              defaultValue:
                "Send as `Authorization: Bearer <token>` or `X-LLM-Wiki-Token: <token>`. Read-oriented endpoints may omit it when unauthenticated access is enabled, but Agent chat and cancellation always require it. The environment variable LLM_WIKI_API_TOKEN overrides this field if set.",
            })}
          </p>
        </div>

        <Label htmlFor="api-token-input" className="sr-only">
          {t("settings.sections.apiServer.token", { defaultValue: "Access token" })}
        </Label>
        <div className="flex gap-2">
          <Input
            id="api-token-input"
            type={showToken ? "text" : "password"}
            value={draft.apiToken}
            onChange={(event) => setDraft("apiToken", event.target.value)}
            placeholder={t("settings.sections.apiServer.tokenPlaceholder", {
              defaultValue: "Paste an existing token or click Generate",
            })}
            className="font-mono"
            autoComplete="off"
            spellCheck={false}
          />
          <Button
            type="button"
            variant="outline"
            size="icon"
            onClick={() => setShowToken((value) => !value)}
            title={
              showToken
                ? t("settings.sections.apiServer.hide", { defaultValue: "Hide" })
                : t("settings.sections.apiServer.show", { defaultValue: "Show" })
            }
            aria-label={
              showToken
                ? t("settings.sections.apiServer.hide", { defaultValue: "Hide" })
                : t("settings.sections.apiServer.show", { defaultValue: "Show" })
            }
          >
            {showToken ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
          </Button>
          <Button
            type="button"
            variant="outline"
            size="icon"
            onClick={handleCopyToken}
            disabled={!draft.apiToken}
            title={t("settings.sections.apiServer.copy", { defaultValue: "Copy" })}
            aria-label={t("settings.sections.apiServer.copy", { defaultValue: "Copy" })}
          >
            <Copy className="h-4 w-4" />
          </Button>
        </div>

        <div className="flex items-center gap-2">
          <Button type="button" variant="outline" size="sm" onClick={handleGenerate} className="gap-1.5">
            <RefreshCw className="h-3.5 w-3.5" />
            {t("settings.sections.apiServer.generate", { defaultValue: "Generate new token" })}
          </Button>
          {copiedField === "token" && (
            <span className="text-xs text-emerald-600 dark:text-emerald-400">
              {t("settings.sections.apiServer.copied", { defaultValue: "Copied" })}
            </span>
          )}
          {tokenStrength === "missing" && (
            <span className="text-xs text-amber-700 dark:text-amber-400">
              {t("settings.sections.apiServer.tokenMissing", {
                defaultValue: "No token — Agent chat is unavailable and protected endpoints return 401",
              })}
            </span>
          )}
          {tokenStrength === "unused" && health?.tokenSource !== "env" && (
            <span className="text-xs text-amber-700 dark:text-amber-400">
              {t("settings.sections.apiServer.tokenUnused", {
                defaultValue: "Read endpoints are open, but Agent chat still uses this token",
              })}
            </span>
          )}
          {health?.tokenSource === "env" && (
            <span className="text-xs text-amber-700 dark:text-amber-400">
              {t("settings.sections.apiServer.envTokenActive", {
                defaultValue: "LLM_WIKI_API_TOKEN is active and overrides this field",
              })}
            </span>
          )}
          {hasUnsavedApiConfig && (
            <span className="text-xs text-muted-foreground">
              {t("settings.sections.apiServer.saveFirst", {
                defaultValue: "Save settings to apply API changes",
              })}
            </span>
          )}
          {tokenStrength === "weak" && (
            <span className="text-xs text-amber-700 dark:text-amber-400">
              {t("settings.sections.apiServer.tokenWeak", {
                defaultValue: "Token is short — consider Generate for 256-bit entropy",
              })}
            </span>
          )}
        </div>

        <div className="flex items-start gap-2 rounded-md border border-amber-200 bg-amber-50 px-3 py-2 text-xs leading-relaxed text-amber-900 dark:border-amber-900/50 dark:bg-amber-950/40 dark:text-amber-200">
          <ShieldAlert className="mt-0.5 h-3.5 w-3.5 shrink-0" />
          <div className="space-y-1">
            <div>
              {t("settings.sections.apiServer.tokenWarning", {
                defaultValue:
                  "Keep this token secret. Anyone with the token on this machine can read your project files via localhost.",
              })}
            </div>
            <div>
              {t("settings.sections.apiServer.tokenQueryWarning", {
                defaultValue:
                  "Prefer the Authorization header — passing ?token=… via URL leaks the value into shell history, logs, and Referer headers.",
              })}
            </div>
          </div>
        </div>
      </div>

      {/* ── Sample curl ───────────────────────────────────────────── */}
      <div className="space-y-3 rounded-lg border border-border/60 bg-muted/20 p-4">
        <div className="flex items-center justify-between gap-2">
          <h3 className="text-sm font-semibold">
            {t("settings.sections.apiServer.sample", { defaultValue: "Example request" })}
          </h3>
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={handleCopyCurl}
            disabled={hasUnsavedApiConfig}
            className="gap-1.5"
          >
            <Copy className="h-3.5 w-3.5" />
            {copiedField === "curl"
              ? t("settings.sections.apiServer.copied", { defaultValue: "Copied" })
              : t("settings.sections.apiServer.copy", { defaultValue: "Copy" })}
          </Button>
        </div>
        <pre className="overflow-x-auto whitespace-pre-wrap break-all rounded-md bg-background/60 px-3 py-2 text-[11px] font-mono leading-relaxed">
          {hasUnsavedApiConfig
            ? t("settings.sections.apiServer.saveFirstExample", {
                defaultValue: "Save settings first, then copy an example request.",
              })
            : sampleCurl}
        </pre>
      </div>

      {/* ── Endpoint catalog ──────────────────────────────────────── */}
      <div className="space-y-3 rounded-lg border border-border/60 bg-muted/20 p-4">
        <div className="flex items-start justify-between gap-3">
          <div>
            <h3 className="text-sm font-semibold">
              {t("settings.sections.apiServer.chatTitle", { defaultValue: "Agent chat and streaming" })}
            </h3>
            <p className="mt-1 text-xs leading-relaxed text-muted-foreground">
              {t("settings.sections.apiServer.chatHint", {
                defaultValue:
                  "POST a message to /chat. The default response is one JSON document. Set stream: true or send Accept: text/event-stream to receive SSE frames while the Agent works.",
              })}
            </p>
          </div>
          <Button type="button" variant="outline" size="sm" onClick={handleCopyChatCurl} disabled={hasUnsavedApiConfig} className="shrink-0 gap-1.5">
            <Copy className="h-3.5 w-3.5" />
            {copiedField === "chat"
              ? t("settings.sections.apiServer.copied", { defaultValue: "Copied" })
              : t("settings.sections.apiServer.copy", { defaultValue: "Copy" })}
          </Button>
        </div>
        <div className="grid gap-2 text-xs sm:grid-cols-2">
          <div className="rounded-md border border-border/60 bg-background/40 px-3 py-2">
            <div className="font-medium">{t("settings.sections.apiServer.chatJsonTitle", { defaultValue: "JSON mode" })}</div>
            <p className="mt-1 leading-relaxed text-muted-foreground">
              {t("settings.sections.apiServer.chatJsonHint", { defaultValue: "Omit stream or set it to false. The request returns after the complete Agent turn." })}
            </p>
          </div>
          <div className="rounded-md border border-border/60 bg-background/40 px-3 py-2">
            <div className="font-medium">{t("settings.sections.apiServer.chatSseTitle", { defaultValue: "SSE mode" })}</div>
            <p className="mt-1 leading-relaxed text-muted-foreground">
              {t("settings.sections.apiServer.chatSseHint", { defaultValue: "Frames: meta, incremental agent events, then done, cancelled, or error. done contains the complete aggregate response." })}
            </p>
          </div>
        </div>
        <div className="flex items-start gap-2 text-xs leading-relaxed text-amber-700 dark:text-amber-400">
          <ShieldAlert className="mt-0.5 h-3.5 w-3.5 shrink-0" />
          <span>
            {t("settings.sections.apiServer.chatTokenRequired", { defaultValue: "Agent chat and its cancellation endpoint always require a token, even when read endpoints allow unauthenticated access." })}
          </span>
        </div>
        <pre className="overflow-x-auto whitespace-pre-wrap break-all rounded-md bg-background/60 px-3 py-2 text-[11px] font-mono leading-relaxed">
          {hasUnsavedApiConfig
            ? t("settings.sections.apiServer.saveFirstExample", { defaultValue: "Save settings first, then copy an example request." })
            : sampleChatCurl}
        </pre>
      </div>

      <div className="space-y-2 rounded-lg border border-border/60 bg-muted/20 p-4">
        <h3 className="text-sm font-semibold">
          {t("settings.sections.apiServer.endpoints", { defaultValue: "Endpoints" })}
        </h3>
        <p className="text-xs leading-relaxed text-muted-foreground">
          {t("settings.sections.apiServer.endpointsHint", {
            defaultValue: "Replace {id} with a project UUID, a project filesystem path, or the literal 'current'.",
          })}
        </p>
        <div className="space-y-1 text-xs">
          {API_ENDPOINTS.map((endpoint) => {
            const note = t(`settings.sections.apiServer.${endpoint.noteKey}`, {
              defaultValue: "",
            })
            const methodClass =
              endpoint.method === "GET"
                ? "bg-blue-500/10 text-blue-700 dark:text-blue-400"
                : endpoint.method === "PATCH"
                  ? "bg-amber-500/10 text-amber-700 dark:text-amber-400"
                  : "bg-emerald-500/10 text-emerald-700 dark:text-emerald-400"
            return (
              <div
                key={`${endpoint.method} ${endpoint.path}`}
                className="flex flex-wrap items-baseline gap-2 rounded border border-border/40 bg-background/50 px-2 py-1"
              >
                <span
                  className={`inline-block rounded px-1.5 py-0.5 text-[10px] font-semibold ${methodClass}`}
                >
                  {endpoint.method}
                </span>
                <span className="font-mono">{endpoint.path}</span>
                {note && <span className="text-muted-foreground">— {note}</span>}
              </div>
            )
          })}
        </div>
      </div>

      {/* ── Remote Source Upload (HTTP + MCP) ─────────────────────── */}
      <div className="space-y-4 rounded-lg border border-border/60 bg-muted/20 p-4">
        <div className="flex items-start justify-between gap-3">
          <div className="space-y-1">
            <div className="flex items-center gap-2 text-sm font-semibold">
              <FolderUp className="h-4 w-4 text-muted-foreground" />
              {t("settings.sections.apiServer.sourceUploadTitle", {
                defaultValue: "源文件远程上传（HTTP + MCP）",
              })}
            </div>
            <p className="text-xs leading-relaxed text-muted-foreground">
              {t("settings.sections.apiServer.sourceUploadDesc", {
                defaultValue:
                  "允许其他机器的 AI 智能体或脚本通过同一套 Bearer Token 查询 raw/sources/ 目录并上传原始文件（文本或 PDF/Word/图片二进制），落盘后立即更新 SAG2 索引。",
              })}
            </p>
          </div>
          <label className="flex shrink-0 cursor-pointer items-center gap-2 rounded-md border border-border/60 bg-background/60 px-2.5 py-1.5 text-xs font-medium">
            <input
              type="checkbox"
              checked={draft.apiSourceUploadEnabled}
              onChange={(event) => setDraft("apiSourceUploadEnabled", event.target.checked)}
              className="h-4 w-4"
            />
            <span>{draft.apiSourceUploadEnabled ? "已开启" : "已关闭"}</span>
          </label>
        </div>

        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <div className="space-y-1">
            <Label htmlFor="api-source-upload-subdir" className="text-xs">
              默认兜底子目录（调用方未指定 subdir 时使用）
            </Label>
            <Input
              id="api-source-upload-subdir"
              value={draft.apiSourceUploadDefaultSubdir}
              onChange={(event) => setDraft("apiSourceUploadDefaultSubdir", event.target.value)}
              placeholder="远程上传"
              className="h-8 text-xs"
            />
          </div>
          <div className="space-y-1">
            <Label htmlFor="api-source-upload-max-mb" className="text-xs">
              单文件大小上限（MB，1–100）
            </Label>
            <Input
              id="api-source-upload-max-mb"
              type="number"
              min={1}
              max={100}
              value={draft.apiSourceUploadMaxMb}
              onChange={(event) => {
                const n = Number.parseInt(event.target.value, 10)
                setDraft(
                  "apiSourceUploadMaxMb",
                  Number.isFinite(n) ? Math.min(100, Math.max(1, n)) : 20,
                )
              }}
              className="h-8 text-xs"
            />
          </div>
        </div>

        <div className="grid grid-cols-1 gap-2 sm:grid-cols-3">
          <label className="flex items-start gap-2 rounded-md border border-border/50 bg-background/40 px-2.5 py-2 text-xs">
            <input
              type="checkbox"
              checked={draft.apiSourceUploadAllowCreateSubdir}
              onChange={(event) => setDraft("apiSourceUploadAllowCreateSubdir", event.target.checked)}
              className="mt-0.5 h-3.5 w-3.5"
            />
            <span>允许智能体自动创建新子目录</span>
          </label>
          <label className="flex items-start gap-2 rounded-md border border-border/50 bg-background/40 px-2.5 py-2 text-xs">
            <input
              type="checkbox"
              checked={draft.apiSourceUploadAllowOverwrite}
              onChange={(event) => setDraft("apiSourceUploadAllowOverwrite", event.target.checked)}
              className="mt-0.5 h-3.5 w-3.5"
            />
            <span>允许覆盖同名文件</span>
          </label>
          <label className="flex items-start gap-2 rounded-md border border-border/50 bg-background/40 px-2.5 py-2 text-xs">
            <input
              type="checkbox"
              checked={draft.apiSourceUploadAutoIngest}
              onChange={(event) => setDraft("apiSourceUploadAutoIngest", event.target.checked)}
              className="mt-0.5 h-3.5 w-3.5"
            />
            <span>上传后自动触发 Wiki 入库</span>
          </label>
        </div>

        <div className="space-y-2 rounded-md border border-border/50 bg-background/50 p-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h4 className="text-xs font-semibold">跨机 AI 接入指令（直接发给另一台机器的智能体）</h4>
              <p className="mt-0.5 text-[11px] text-muted-foreground">
                包含地址、Token 与「先查已有目录 → 选目录或新建目录 → 上传」完整说明。
              </p>
            </div>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={handleCopyUploadPrompt}
              disabled={hasUnsavedApiConfig || !draft.apiSourceUploadEnabled}
              className="gap-1.5"
            >
              <Copy className="h-3.5 w-3.5" />
              {copiedField === "uploadPrompt"
                ? t("settings.sections.apiServer.copied", { defaultValue: "Copied" })
                : "复制跨机 AI 接入指令"}
            </Button>
          </div>

          {draft.apiAllowLanAccess && (
            <div className="flex flex-wrap items-center gap-2 text-xs">
              <span className="text-[11px] text-muted-foreground">本机远程地址（局域网 / Tailscale IP）：</span>
              <Input
                value={remoteHost}
                onChange={(event) => setRemoteHost(event.target.value)}
                placeholder="例如 192.168.1.10 或 100.x.y.z"
                className="h-7 w-52 font-mono text-xs"
              />
              {lanIps.map((ip) => (
                <button
                  key={ip}
                  type="button"
                  onClick={() => setRemoteHost(ip)}
                  className={`rounded border px-1.5 py-0.5 font-mono text-[11px] transition-colors ${
                    remoteHost === ip
                      ? "border-primary bg-primary/10 text-primary"
                      : "border-border/60 bg-background hover:bg-muted"
                  }`}
                >
                  {ip}
                </button>
              ))}
            </div>
          )}

          {!draft.apiAllowLanAccess && (
            <div className="text-[11px] text-amber-700 dark:text-amber-400">
              提示：若要从另一台机器上传，请同时勾选上方「允许 API 和 Clip server 局域网访问」并保存重启应用。
            </div>
          )}

          <pre className="max-h-56 overflow-auto whitespace-pre-wrap break-all rounded-md bg-background/60 px-3 py-2 text-[11px] font-mono leading-relaxed">
            {hasUnsavedApiConfig
              ? t("settings.sections.apiServer.saveFirstExample", {
                  defaultValue: "Save settings first, then copy an example request.",
                })
              : !draft.apiSourceUploadEnabled
                ? "请先开启上方「源文件远程上传」开关并保存设置，即可复制跨机 AI 接入指令。"
                : remoteUploadPrompt}
          </pre>
        </div>
      </div>

            {/* ── MCP ──────────────────────────────────────────────────── */}
      <div className="space-y-3 rounded-lg border border-border/60 bg-muted/20 p-4">
        <label className="flex items-start gap-3">
          <input
            type="checkbox"
            checked={draft.apiMcpEnabled}
            onChange={(event) => setDraft("apiMcpEnabled", event.target.checked)}
            className="mt-1 h-4 w-4"
          />
          <div className="space-y-1">
            <div className="text-sm font-semibold">
              {t("settings.sections.apiServer.mcpEnable", {
                defaultValue: "Enable MCP access",
              })}
            </div>
            <p className="text-xs leading-relaxed text-muted-foreground">
              {t("settings.sections.apiServer.mcpEnableHint", {
                defaultValue:
                  "MCP uses the local API and the same token rules. Keep the HTTP API enabled, then connect an MCP client to the bundled Node server.",
              })}
            </p>
          </div>
        </label>

        <div className="rounded-md border border-border/50 bg-background/50 p-3">
          <div className="flex items-center justify-between gap-2">
            <h3 className="text-sm font-semibold">
              {t("settings.sections.apiServer.mcpUsage", { defaultValue: "MCP usage" })}
            </h3>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={handleCopyMcpConfig}
              disabled={hasUnsavedApiConfig || !draft.apiMcpEnabled || !mcpEntryPath}
              className="gap-1.5"
            >
              <Copy className="h-3.5 w-3.5" />
              {copiedField === "mcp"
                ? t("settings.sections.apiServer.copied", { defaultValue: "Copied" })
                : t("settings.sections.apiServer.copy", { defaultValue: "Copy" })}
            </Button>
          </div>
          <p className="mt-2 text-xs leading-relaxed text-muted-foreground">
            {t("settings.sections.apiServer.mcpUsageHint", {
              defaultValue:
                "Build once with `npm run mcp:build`, then configure your MCP client to run the server below. Use LLM_WIKI_API_TOKEN unless unauthenticated access is enabled.",
            })}
          </p>
          {mcpPathError && (
            <p className="mt-2 text-xs leading-relaxed text-amber-700 dark:text-amber-400">
              {mcpPathError}
            </p>
          )}
          <pre className="mt-3 overflow-x-auto whitespace-pre-wrap break-all rounded-md bg-background/60 px-3 py-2 text-[11px] font-mono leading-relaxed">
            {hasUnsavedApiConfig
              ? t("settings.sections.apiServer.saveFirstExample", {
                  defaultValue: "Save settings first, then copy an example request.",
                })
              : !mcpEntryPath
                ? t("settings.sections.apiServer.mcpPathUnavailable", {
                    defaultValue:
                      "MCP server entry was not found. Run `npm run mcp:build` from the LLM Wiki repository, then reopen Settings.",
                  })
              : sampleMcpConfig}
          </pre>
        </div>
      </div>

      {/* ── Harness Governance Audit Log ──────────────────────────── */}
      <div className="space-y-3 rounded-lg border border-border/60 bg-muted/20 p-4">
        <div className="flex items-center justify-between gap-2">
          <div>
            <h3 className="text-sm font-semibold">Harness 外部调用审计日志</h3>
            <p className="mt-0.5 text-xs text-muted-foreground">
              记录最近外部 HTTP / MCP 写入动作（权限等级、落盘路径、字节数与耗时），支持 Idempotency-Key 幂等防重。
            </p>
          </div>
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={handleLoadAudit}
            disabled={auditLoading}
            className="gap-1.5"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${auditLoading ? "animate-spin" : ""}`} />
            {auditLoading ? "加载中..." : "刷新审计日志"}
          </Button>
        </div>
        {auditError && (
          <p className="text-xs text-amber-700 dark:text-amber-400">{auditError}</p>
        )}
        {auditEntries.length === 0 && !auditError ? (
          <p className="text-xs text-muted-foreground">暂无外部写入记录（点击「刷新审计日志」读取当前项目记录）。</p>
        ) : (
          <div className="max-h-48 space-y-1 overflow-y-auto text-[11px] font-mono">
            {auditEntries.map((entry, idx) => (
              <div
                key={`${entry.ts}-${idx}`}
                className="flex flex-wrap items-center gap-2 rounded border border-border/40 bg-background/60 px-2 py-1"
              >
                <span className="text-muted-foreground">
                  {entry.ts ? new Date(entry.ts).toLocaleString() : "-"}
                </span>
                <span
                  className={`rounded px-1.5 py-0.5 text-[10px] font-semibold ${
                    entry.tier === "high_risk"
                      ? "bg-amber-500/15 text-amber-700 dark:text-amber-400"
                      : "bg-emerald-500/15 text-emerald-700 dark:text-emerald-400"
                  }`}
                >
                  {entry.tier}
                </span>
                <span>{entry.method} {entry.path}</span>
                {entry.target && <span className="text-primary">{entry.target}</span>}
                {typeof entry.bytes === "number" && (
                  <span className="text-muted-foreground">{entry.bytes} B</span>
                )}
                <span className="text-muted-foreground">HTTP {entry.status}</span>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  )
}
