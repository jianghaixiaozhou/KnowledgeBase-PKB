import { invoke } from "@tauri-apps/api/core"

export interface SyncFolderMapping {
  id: string
  enabled: boolean
  remoteDir: string
  localSubdir: string
}

export interface CloudSyncConfig {
  enabled: boolean
  provider: "jianguoyun" | "custom_webdav"
  webdavUrl: string
  username: string
  password: string
  remoteDailyDir: string
  remoteFeedDir: string
  localDailySubdir: string
  pollIntervalSecs: number
  pushDigestToMobile: boolean
  extraMappings?: SyncFolderMapping[]
  lanDailySubdir?: string
  lanOrganizeByYm?: boolean
  lanFolderMappings?: SyncFolderMapping[]
}

export interface CloudSyncStatus {
  enabled: boolean
  provider: string
  remoteDailyUrl: string
  localTargetDir: string
  syncedFileCount: number
  lastSyncAt: string | null
  lastError: string | null
  running: boolean
}

export interface CloudSyncRunReport {
  ok: boolean
  downloaded: number
  updated: number
  conflicts: number
  skipped: number
  feedPushed: boolean
  message: string
  syncedAt: string
}

export interface CloudSyncTestResult {
  ok: boolean
  message: string
  dailyFilesFound: number
}

export async function getCloudSyncConfig(projectPath: string): Promise<CloudSyncConfig> {
  return invoke<CloudSyncConfig>("cloud_sync_get_config", { projectPath })
}

export async function saveCloudSyncConfig(
  projectPath: string,
  config: CloudSyncConfig,
): Promise<CloudSyncConfig> {
  return invoke<CloudSyncConfig>("cloud_sync_save_config", { projectPath, config })
}

export async function getCloudSyncStatus(projectPath: string): Promise<CloudSyncStatus> {
  return invoke<CloudSyncStatus>("cloud_sync_status", { projectPath })
}

export async function testCloudSyncConnection(
  config: CloudSyncConfig,
): Promise<CloudSyncTestResult> {
  return invoke<CloudSyncTestResult>("cloud_sync_test_connection", { config })
}

export async function runCloudSyncNow(projectPath: string): Promise<CloudSyncRunReport> {
  return invoke<CloudSyncRunReport>("cloud_sync_run_now", { projectPath })
}

export async function exportCloudSyncPairingUri(projectPath: string): Promise<string> {
  return invoke<string>("cloud_sync_export_pairing_uri", { projectPath })
}

export async function getLanIps(): Promise<string[]> {
  return invoke<string[]>("cloud_sync_get_lan_ips")
}

export async function syncTodosNow(projectPath: string): Promise<number> {
  return invoke<number>("cloud_sync_todos_now", { projectPath })
}
