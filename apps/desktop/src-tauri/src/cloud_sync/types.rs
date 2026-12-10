use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

pub const DEFAULT_JIANGUOYUN_URL: &str = "https://dav.jianguoyun.com/dav/";
pub const DEFAULT_REMOTE_DAILY_DIR: &str = "ArkMind/daily";
pub const DEFAULT_REMOTE_FEED_DIR: &str = "ArkMind/feed";
pub const DEFAULT_LOCAL_DAILY_SUBDIR: &str = "raw/sources/日迹日报";

fn default_provider() -> String {
    "jianguoyun".to_string()
}

fn default_webdav_url() -> String {
    DEFAULT_JIANGUOYUN_URL.to_string()
}

fn default_remote_daily_dir() -> String {
    DEFAULT_REMOTE_DAILY_DIR.to_string()
}

fn default_remote_feed_dir() -> String {
    DEFAULT_REMOTE_FEED_DIR.to_string()
}

fn default_local_daily_subdir() -> String {
    DEFAULT_LOCAL_DAILY_SUBDIR.to_string()
}

fn default_poll_interval_secs() -> u64 {
    60
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncFolderMapping {
    #[serde(default)]
    pub id: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default)]
    pub remote_dir: String,
    #[serde(default)]
    pub local_subdir: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CloudSyncConfig {
    #[serde(default)]
    pub enabled: bool,
    #[serde(default = "default_provider")]
    pub provider: String,
    #[serde(default = "default_webdav_url")]
    pub webdav_url: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub password: String,
    #[serde(default = "default_remote_daily_dir")]
    pub remote_daily_dir: String,
    #[serde(default = "default_remote_feed_dir")]
    pub remote_feed_dir: String,
    #[serde(default = "default_local_daily_subdir")]
    pub local_daily_subdir: String,
    #[serde(default = "default_poll_interval_secs")]
    pub poll_interval_secs: u64,
    #[serde(default = "default_true")]
    pub push_digest_to_mobile: bool,
    /// Additional remote-folder -> local-subdir sync mappings (1-to-many).
    #[serde(default)]
    pub extra_mappings: Vec<SyncFolderMapping>,
    /// Dedicated target subdir for LAN direct daily uploads (empty = inherit local_daily_subdir).
    #[serde(default)]
    pub lan_daily_subdir: String,
    /// Organize LAN daily uploads into YYYY/MM月/YYYY-MM-DD.md subfolders.
    #[serde(default = "default_true")]
    pub lan_organize_by_ym: bool,
    /// Optional mobile-folder -> desktop-local-subdir mappings for LAN direct sync.
    #[serde(default)]
    pub lan_folder_mappings: Vec<SyncFolderMapping>,
}

impl Default for CloudSyncConfig {
    fn default() -> Self {
        Self {
            enabled: false,
            provider: default_provider(),
            webdav_url: default_webdav_url(),
            username: String::new(),
            password: String::new(),
            remote_daily_dir: default_remote_daily_dir(),
            remote_feed_dir: default_remote_feed_dir(),
            local_daily_subdir: default_local_daily_subdir(),
            poll_interval_secs: default_poll_interval_secs(),
            push_digest_to_mobile: true,
            extra_mappings: Vec::new(),
            lan_daily_subdir: String::new(),
            lan_organize_by_ym: true,
            lan_folder_mappings: Vec::new(),
        }
    }
}

impl CloudSyncConfig {
    pub fn normalized(&self) -> Self {
        let mut cfg = self.clone();
        cfg.provider = if cfg.provider.trim().eq_ignore_ascii_case("custom_webdav") {
            "custom_webdav".to_string()
        } else {
            "jianguoyun".to_string()
        };
        let mut url = cfg.webdav_url.trim().to_string();
        if url.is_empty() {
            url = DEFAULT_JIANGUOYUN_URL.to_string();
        }
        if !url.ends_with('/') {
            url.push('/');
        }
        cfg.webdav_url = url;
        cfg.username = cfg.username.trim().to_string();
        cfg.password = cfg.password.trim().to_string();
        cfg.remote_daily_dir = cfg
            .remote_daily_dir
            .trim()
            .trim_matches('/')
            .replace('\\', "/");
        if cfg.remote_daily_dir.is_empty() {
            cfg.remote_daily_dir = DEFAULT_REMOTE_DAILY_DIR.to_string();
        }
        cfg.remote_feed_dir = cfg
            .remote_feed_dir
            .trim()
            .trim_matches('/')
            .replace('\\', "/");
        if cfg.remote_feed_dir.is_empty() {
            cfg.remote_feed_dir = DEFAULT_REMOTE_FEED_DIR.to_string();
        }
        cfg.local_daily_subdir = cfg
            .local_daily_subdir
            .trim()
            .trim_matches('/')
            .replace('\\', "/");
        if cfg.local_daily_subdir.is_empty() {
            cfg.local_daily_subdir = DEFAULT_LOCAL_DAILY_SUBDIR.to_string();
        }
        cfg.poll_interval_secs = cfg.poll_interval_secs.clamp(30, 3600);
        let mut clean_extra = Vec::new();
        for (idx, mut m) in cfg.extra_mappings.into_iter().enumerate() {
            m.remote_dir = m.remote_dir.trim().trim_matches('/').replace('\\', "/");
            m.local_subdir = m.local_subdir.trim().trim_matches('/').replace('\\', "/");
            if m.remote_dir.is_empty() || m.local_subdir.is_empty() {
                continue;
            }
            if m.id.trim().is_empty() {
                m.id = format!("map-{}", idx + 1);
            }
            clean_extra.push(m);
        }
        cfg.extra_mappings = clean_extra;
        cfg.lan_daily_subdir = cfg
            .lan_daily_subdir
            .trim()
            .trim_matches('/')
            .replace('\\', "/");
        let mut clean_lan = Vec::new();
        for (idx, mut m) in cfg.lan_folder_mappings.into_iter().enumerate() {
            m.remote_dir = m.remote_dir.trim().trim_matches('/').replace('\\', "/");
            m.local_subdir = m.local_subdir.trim().trim_matches('/').replace('\\', "/");
            if m.remote_dir.is_empty() || m.local_subdir.is_empty() {
                continue;
            }
            if m.id.trim().is_empty() {
                m.id = format!("lan-map-{}", idx + 1);
            }
            clean_lan.push(m);
        }
        cfg.lan_folder_mappings = clean_lan;
        cfg
    }

    pub fn has_credentials(&self) -> bool {
        !self.webdav_url.trim().is_empty()
            && !self.username.trim().is_empty()
            && !self.password.trim().is_empty()
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncedFileRecord {
    pub remote_path: String,
    pub local_rel_path: String,
    pub last_synced_hash: String,
    pub remote_etag: Option<String>,
    pub synced_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CloudSyncState {
    pub version: u32,
    pub last_sync_at: Option<String>,
    pub last_error: Option<String>,
    pub files: BTreeMap<String, SyncedFileRecord>,
    #[serde(default)]
    pub lan_daily_hashes: BTreeMap<String, String>,
}

impl Default for CloudSyncState {
    fn default() -> Self {
        Self {
            version: 1,
            last_sync_at: None,
            last_error: None,
            files: BTreeMap::new(),
            lan_daily_hashes: BTreeMap::new(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CloudSyncRunReport {
    pub ok: bool,
    pub downloaded: usize,
    pub updated: usize,
    pub conflicts: usize,
    pub skipped: usize,
    pub feed_pushed: bool,
    pub message: String,
    pub synced_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CloudSyncStatus {
    pub enabled: bool,
    pub provider: String,
    pub remote_daily_url: String,
    pub local_target_dir: String,
    pub synced_file_count: usize,
    pub last_sync_at: Option<String>,
    pub last_error: Option<String>,
    pub running: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CloudSyncTestResult {
    pub ok: bool,
    pub message: String,
    pub daily_files_found: usize,
}
