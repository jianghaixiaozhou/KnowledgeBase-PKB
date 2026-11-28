import { useCallback, useEffect, useState } from "react"
import { Cloud, Copy, Eye, EyeOff, RefreshCw, CheckCircle2, AlertCircle, Smartphone } from "lucide-react"
import { Button } from "@/components/ui/button"
import { ToggleSwitch } from "@/components/ui/toggle-switch"
import { useWikiStore } from "@/stores/wiki-store"
import {
  exportCloudSyncPairingUri,
  getCloudSyncConfig,
  getCloudSyncStatus,
  runCloudSyncNow,
  saveCloudSyncConfig,
  testCloudSyncConnection,
  type CloudSyncConfig,
  type CloudSyncStatus,
} from "@/lib/cloud-sync"

const DEFAULT_CONFIG: CloudSyncConfig = {
  enabled: false,
  provider: "jianguoyun",
  webdavUrl: "https://dav.jianguoyun.com/dav/",
  username: "",
  password: "",
  remoteDailyDir: "ArkMind/daily",
  remoteFeedDir: "ArkMind/feed",
  localDailySubdir: "raw/sources/日迹日报",
  pollIntervalSecs: 60,
  pushDigestToMobile: true,
}

export function CloudSyncSection() {
  const project = useWikiStore((s) => s.project)
  const projectPath = project?.path ?? ""

  const [config, setConfig] = useState<CloudSyncConfig>(DEFAULT_CONFIG)
  const [status, setStatus] = useState<CloudSyncStatus | null>(null)
  const [showPassword, setShowPassword] = useState(false)
  const [saving, setSaving] = useState(false)
  const [testing, setTesting] = useState(false)
  const [syncing, setSyncing] = useState(false)
  const [feedback, setFeedback] = useState<{ ok: boolean; text: string } | null>(null)
  const [pairingUri, setPairingUri] = useState<string>("")
  const [copiedPairing, setCopiedPairing] = useState(false)

  const refresh = useCallback(async () => {
    if (!projectPath) return
    try {
      const [cfg, st] = await Promise.all([
        getCloudSyncConfig(projectPath),
        getCloudSyncStatus(projectPath),
      ])
      setConfig(cfg)
      setStatus(st)
    } catch (err) {
      setFeedback({ ok: false, text: String(err) })
    }
  }, [projectPath])

  useEffect(() => {
    void refresh()
  }, [refresh])

  const handleSave = async () => {
    if (!projectPath) return
    setSaving(true)
    setFeedback(null)
    try {
      const saved = await saveCloudSyncConfig(projectPath, config)
      setConfig(saved)
      const st = await getCloudSyncStatus(projectPath)
      setStatus(st)
      setFeedback({ ok: true, text: "ArkMind 云同步配置已保存" })
    } catch (err) {
      setFeedback({ ok: false, text: String(err) })
    } finally {
      setSaving(false)
    }
  }

  const handleTest = async () => {
    setTesting(true)
    setFeedback(null)
    try {
      const res = await testCloudSyncConnection(config)
      setFeedback({ ok: res.ok, text: res.message })
    } catch (err) {
      setFeedback({ ok: false, text: String(err) })
    } finally {
      setTesting(false)
    }
  }

  const handleSyncNow = async () => {
    if (!projectPath) return
    setSyncing(true)
    setFeedback(null)
    try {
      await saveCloudSyncConfig(projectPath, config)
      const report = await runCloudSyncNow(projectPath)
      setFeedback({
        ok: report.ok,
        text: report.message + (report.feedPushed ? "（已回传治理简报与 Wiki 索引给手机端）" : ""),
      })
      const st = await getCloudSyncStatus(projectPath)
      setStatus(st)
    } catch (err) {
      setFeedback({ ok: false, text: String(err) })
    } finally {
      setSyncing(false)
    }
  }

  const handleExportPairing = async () => {
    if (!projectPath) return
    setFeedback(null)
    try {
      await saveCloudSyncConfig(projectPath, config)
      const uri = await exportCloudSyncPairingUri(projectPath)
      setPairingUri(uri)
      setCopiedPairing(false)
    } catch (err) {
      setFeedback({ ok: false, text: String(err) })
    }
  }

  const handleCopyPairing = async () => {
    if (!pairingUri) return
    try {
      await navigator.clipboard.writeText(pairingUri)
      setCopiedPairing(true)
      setTimeout(() => setCopiedPairing(false), 2000)
    } catch {
      setFeedback({ ok: false, text: "复制失败，请手动全选复制上方配对串" })
    }
  }

  if (!projectPath) {
    return (
      <div className="space-y-4">
        <div className="flex items-center gap-2 text-lg font-semibold">
          <Cloud className="h-5 w-5" />
          <span>ArkMind 跨端云同步</span>
        </div>
        <p className="text-sm text-muted-foreground">
          请先打开或创建一个知识库项目，即可绑定坚果云 / WebDAV 账号并自动同步手机端每日日报。
        </p>
      </div>
    )
  }

  return (
    <div className="space-y-6">
      <div>
        <div className="flex items-center gap-2 text-lg font-semibold">
          <Cloud className="h-5 w-5" />
          <span>ArkMind 跨端云同步（坚果云 / WebDAV）</span>
        </div>
        <p className="mt-1 text-sm text-muted-foreground">
          手机端与电脑端登录同一坚果云（或任意标准 WebDAV）账号，无需安装坚果云 PC 客户端，自动将手机日报落盘到当前挂载知识库目录并触发 SAG2 索引与动态治理。
        </p>
      </div>

      {/* Status Card */}
      <div className="rounded-xl border bg-card p-4 shadow-xs text-sm space-y-1.5">
        <div className="flex items-center justify-between">
          <span className="font-medium">同步状态</span>
          <span className="text-xs text-muted-foreground">
            {status?.running ? "同步中..." : status?.enabled ? "后台自动同步已开启" : "未开启自动同步"}
          </span>
        </div>
        <div className="text-xs text-muted-foreground">
          已同步日报：<strong className="text-foreground">{status?.syncedFileCount ?? 0}</strong> 篇
          {" · "}上次同步：{status?.lastSyncAt ? new Date(status.lastSyncAt).toLocaleString() : "尚未同步"}
        </div>
        <div className="text-xs text-muted-foreground break-all">
          本地落盘目录：<code>{status?.localTargetDir ?? `${projectPath}/${config.localDailySubdir}`}</code>
        </div>
        {status?.lastError && (
          <div className="text-xs text-destructive pt-1">上次错误：{status.lastError}</div>
        )}
      </div>

      {/* Main form */}
      <div className="space-y-4">
        <div className="flex items-center justify-between rounded-xl border bg-card px-4 py-3 shadow-xs">
          <div>
            <div className="text-sm font-medium">启用 ArkMind 后台自动同步</div>
            <div className="text-xs text-muted-foreground">定时拉取手机端每日日报，原子落盘至挂载知识库目录并触发索引</div>
          </div>
          <ToggleSwitch
            checked={config.enabled}
            onCheckedChange={(checked) => setConfig((c) => ({ ...c, enabled: checked }))}
            ariaLabel="启用 ArkMind 后台自动同步"
          />
        </div>

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <label className="text-xs font-medium text-muted-foreground">云服务预设</label>
            <select
              className="w-full rounded-md border bg-background px-3 py-2 text-sm"
              value={config.provider}
              onChange={(e) => {
                const provider = e.target.value as "jianguoyun" | "custom_webdav"
                setConfig((c) => ({
                  ...c,
                  provider,
                  webdavUrl:
                    provider === "jianguoyun" ? "https://dav.jianguoyun.com/dav/" : c.webdavUrl,
                }))
              }}
            >
              <option value="jianguoyun">坚果云 Jianguoyun（默认推荐）</option>
              <option value="custom_webdav">自定义标准 WebDAV（NAS / Alist / Nextcloud）</option>
            </select>
          </div>

          <div className="space-y-1.5">
            <label className="text-xs font-medium text-muted-foreground">后台轮询间隔（秒）</label>
            <select
              className="w-full rounded-md border bg-background px-3 py-2 text-sm"
              value={config.pollIntervalSecs}
              onChange={(e) =>
                setConfig((c) => ({ ...c, pollIntervalSecs: Number(e.target.value) || 60 }))
              }
            >
              <option value={30}>30 秒</option>
              <option value={60}>60 秒（推荐）</option>
              <option value={180}>3 分钟</option>
              <option value={300}>5 分钟</option>
              <option value={900}>15 分钟</option>
            </select>
          </div>
        </div>

        <div className="space-y-1.5">
          <label className="text-xs font-medium text-muted-foreground">WebDAV 服务器地址</label>
          <input
            type="text"
            className="w-full rounded-md border bg-background px-3 py-2 text-sm"
            value={config.webdavUrl}
            onChange={(e) => setConfig((c) => ({ ...c, webdavUrl: e.target.value }))}
            placeholder="https://dav.jianguoyun.com/dav/"
          />
        </div>

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <label className="text-xs font-medium text-muted-foreground">同步账号（坚果云邮箱）</label>
            <input
              type="text"
              className="w-full rounded-md border bg-background px-3 py-2 text-sm"
              value={config.username}
              onChange={(e) => setConfig((c) => ({ ...c, username: e.target.value }))}
              placeholder="name@example.com"
            />
          </div>

          <div className="space-y-1.5">
            <label className="text-xs font-medium text-muted-foreground">应用密码</label>
            <div className="relative">
              <input
                type={showPassword ? "text" : "password"}
                className="w-full rounded-md border bg-background px-3 py-2 pr-9 text-sm"
                value={config.password}
                onChange={(e) => setConfig((c) => ({ ...c, password: e.target.value }))}
                placeholder="坚果云第三方应用密码"
              />
              <button
                type="button"
                onClick={() => setShowPassword((v) => !v)}
                className="absolute right-2.5 top-2.5 text-muted-foreground hover:text-foreground"
              >
                {showPassword ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
              </button>
            </div>
          </div>
        </div>

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <div className="flex items-center justify-between">
              <label className="text-xs font-medium text-muted-foreground">云端日报目录</label>
              <button
                type="button"
                className="text-xs text-primary hover:underline"
                onClick={() => setConfig((c) => ({ ...c, remoteDailyDir: "通知日报" }))}
              >
                兼容旧版「通知日报」
              </button>
            </div>
            <input
              type="text"
              className="w-full rounded-md border bg-background px-3 py-2 text-sm"
              value={config.remoteDailyDir}
              onChange={(e) => setConfig((c) => ({ ...c, remoteDailyDir: e.target.value }))}
              placeholder="ArkMind/daily"
            />
          </div>

          <div className="space-y-1.5">
            <label className="text-xs font-medium text-muted-foreground">
              本机知识库落盘子目录（相对当前知识库根目录）
            </label>
            <input
              type="text"
              className="w-full rounded-md border bg-background px-3 py-2 text-sm"
              value={config.localDailySubdir}
              onChange={(e) => setConfig((c) => ({ ...c, localDailySubdir: e.target.value }))}
              placeholder="raw/sources/日迹日报"
            />
          </div>
        </div>

        <div className="flex items-center justify-between rounded-xl border bg-card px-4 py-3 shadow-xs">
          <div className="pr-4">
            <div className="text-sm font-medium">回传治理简报与 Wiki 索引给手机端</div>
            <div className="text-xs text-muted-foreground">同步推送 attention-digest.md 与轻量索引快照，供 ArkMind 手机端离线消费与检索</div>
          </div>
          <ToggleSwitch
            checked={config.pushDigestToMobile}
            onCheckedChange={(checked) =>
              setConfig((c) => ({ ...c, pushDigestToMobile: checked }))
            }
            ariaLabel="回传治理简报与 Wiki 索引给手机端"
          />
        </div>
      </div>

      {/* Action buttons */}
      <div className="flex flex-wrap items-center gap-2">
        <Button onClick={handleSave} disabled={saving}>
          {saving ? "保存中..." : "保存配置"}
        </Button>
        <Button variant="outline" onClick={handleTest} disabled={testing}>
          {testing ? "测试中..." : "测试连接"}
        </Button>
        <Button variant="secondary" onClick={handleSyncNow} disabled={syncing}>
          <RefreshCw className={`mr-1.5 h-4 w-4 ${syncing ? "animate-spin" : ""}`} />
          {syncing ? "同步中..." : "立即同步"}
        </Button>
        <Button variant="outline" onClick={handleExportPairing}>
          <Smartphone className="mr-1.5 h-4 w-4" />
          生成手机配对串
        </Button>
      </div>

      {feedback && (
        <div
          className={`flex items-start gap-2 rounded-md border p-3 text-sm ${
            feedback.ok
              ? "border-emerald-500/40 bg-emerald-500/10 text-emerald-700 dark:text-emerald-300"
              : "border-destructive/40 bg-destructive/10 text-destructive"
          }`}
        >
          {feedback.ok ? (
            <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0" />
          ) : (
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
          )}
          <span className="break-all">{feedback.text}</span>
        </div>
      )}

      {pairingUri && (
        <div className="space-y-2 rounded-lg border bg-muted/20 p-4">
          <div className="flex items-center justify-between">
            <span className="text-sm font-medium">手机端一键配对串（在 ArkMind 安卓端设置页粘贴导入）</span>
            <Button size="sm" variant="outline" onClick={handleCopyPairing}>
              <Copy className="mr-1.5 h-3.5 w-3.5" />
              {copiedPairing ? "已复制" : "复制配对串"}
            </Button>
          </div>
          <textarea
            readOnly
            rows={3}
            value={pairingUri}
            className="w-full rounded-md border bg-background p-2 font-mono text-xs"
          />
          <p className="text-xs text-muted-foreground">
            提示：配对串包含你的 WebDAV 应用密码，请仅在本人设备间传输，勿公开分享。
          </p>
        </div>
      )}
    </div>
  )
}
