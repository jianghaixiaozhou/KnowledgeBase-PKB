package local.weixindigest;

import android.content.Context;
import android.content.SharedPreferences;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

final class AppConfig {
    private static final String PREFS_NAME = "private_settings";

    private static final String KEY_WEBDAV_URL = "webdav_url";
    private static final String KEY_AUTO_DYNAMIC_TODO = "auto_dynamic_todo_enabled";
    private static final String KEY_DESKTOP_API_URL = "desktop_api_url";
    private static final String KEY_DESKTOP_API_TOKEN = "desktop_api_token";
    private static final String KEY_DESKTOP_LAN_TARGET_DIR = "desktop_lan_target_dir";
    private static final String KEY_SYNC_CHANNEL_MODE = "sync_channel_mode";
    private static final String KEY_VISION_RELAY_PORT = "vision_relay_port";
    private static final String KEY_VISION_RELAY_TOKEN = "vision_relay_token";
    private static final String KEY_VISION_RELAY_LAST_STATUS = "vision_relay_last_status";
    private static final String KEY_VISION_RELAY_AUTO_START = "vision_relay_auto_start";
    private static final String KEY_VISION_BT_BOUND_MAC = "vision_bt_bound_mac";
    private static final String KEY_VISION_BT_BOUND_NAME = "vision_bt_bound_name";
    private static final String KEY_VISION_BT_LAST_BAT_MV = "vision_bt_last_bat_mv";
    private static final String KEY_VISION_BT_LAST_BAT_PCT = "vision_bt_last_bat_pct";
    private static final String KEY_VISION_CAM_CHARGING = "vision_cam_charging";
    private static final String KEY_VISION_CAM_FS_USED = "vision_cam_fs_used";
    private static final String KEY_VISION_CAM_FS_TOTAL = "vision_cam_fs_total";
    private static final String KEY_VISION_CAM_QUEUED = "vision_cam_queued";
    private static final String KEY_VISION_CAM_TOTAL_CAPTURED = "vision_cam_total_captured";
    private static final String KEY_VISION_CAM_INTERVAL_SEC = "vision_cam_interval_sec";
    private static final String KEY_VISION_CAM_BATCH_SIZE = "vision_cam_batch_size";
    private static final String KEY_VISION_CAM_FW_VER_CODE = "vision_cam_fw_ver_code";
    private static final String KEY_VISION_CAM_FW_VER_NAME = "vision_cam_fw_ver_name";
    private static final String KEY_VISION_CAM_OTA_SUPPORTED = "vision_cam_ota_supported";
    private static final String KEY_VISION_OTA_PENDING_CODE = "vision_ota_pending_code";
    private static final String KEY_VISION_OTA_PENDING_NAME = "vision_ota_pending_name";
    private static final String KEY_VISION_OTA_PENDING_MD5 = "vision_ota_pending_md5";
    private static final String KEY_VISION_OTA_PENDING_PATH = "vision_ota_pending_path";
    private static final String KEY_VISION_BT_LAST_SYNC_MS = "vision_bt_last_sync_ms";
    private static final String KEY_VOICE_ASR_MODE = "voice_asr_mode";
    private static final String KEY_VOICE_CLOUD_URL = "voice_cloud_url";
    private static final String KEY_VOICE_CLOUD_MODEL = "voice_cloud_model";
    private static final String KEY_VOICE_CLOUD_KEY = "voice_cloud_key";
    private static final String KEY_VOICE_RETENTION_DAYS = "voice_retention_days";
    private static final String KEY_VOICE_QUIET_ENABLED = "voice_quiet_enabled";
    private static final String KEY_VOICE_QUIET_START = "voice_quiet_start_hour";
    private static final String KEY_VOICE_QUIET_END = "voice_quiet_end_hour";
    private static final String KEY_VOICE_AUTO_SYNC = "voice_auto_sync_desktop";
    private static final String KEY_VOICE_LAST_STATUS = "voice_last_status";
    private static final String KEY_VOICE_HOTWORDS = "voice_hotwords_rules";
    private static final String KEY_VOICE_PLAYBACK_POLICY = "voice_playback_policy";
    private static final String KEY_VOICE_SLEEP_MONITOR = "voice_sleep_monitor_enabled";
    private static final String KEY_VOICE_CUSTOM_SKILL = "voice_custom_skill_prompt";
    private static final String KEY_PUSH_VOICE_SUMMARY = "push_voice_summary";
    private static final String KEY_PUSH_VOICE_TRANSCRIPT = "push_voice_transcript";
    private static final String KEY_PUSH_VOICE_SLEEP = "push_voice_sleep";
    private static final String KEY_PUSH_VOICE_SKILLS = "push_voice_skills";
    private static final String KEY_PUSH_VOICE_MERGE_INTO_DIGEST = "push_voice_merge_into_digest";
    private static final String KEY_PUSH_RAW_PHOTOS = "push_raw_photos";
    private static final String KEY_VOICE_PUSH_MODE = "voice_push_mode";
    private static final String KEY_PUSH_CAMERA_DIARY = "push_camera_diary";
    private static final String KEY_PUSH_CAMERA_AUDIO_ALIGN = "push_camera_audio_align";
    private static final String KEY_PUSH_CAMERA_ACTIONS = "push_camera_actions";
    private static final String KEY_PUSH_CAMERA_WEBHOOK = "push_camera_webhook";
    private static final String KEY_CAMERA_PUSH_MODE = "camera_push_mode";
    static final String CAMERA_PUSH_AUTO = "auto";
    static final String CAMERA_PUSH_SYNC = "sync";
    static final String CAMERA_PUSH_MANUAL = "manual";
    static final String MOD_DAILY = "daily";
    static final String MOD_VOICE = "voice";
    static final String MOD_CAMERA = "camera";
    static final String MOD_SNAPSHOT = "snapshot";
    private static final String KEY_WEBHOOK_ENABLED = "webhook_enabled";
    private static final String KEY_WEBHOOK_URL = "webhook_url";
    private static final String KEY_WEBHOOK_SECRET = "webhook_secret";

    public static final String VOICE_PUSH_AUTO = "auto";
    public static final String VOICE_PUSH_MANUAL = "manual";
    public static final String VOICE_PUSH_HOURLY = "hourly";

    static final String SYNC_CHANNEL_LAN_FIRST = "lan_first";
    static final String SYNC_CHANNEL_LAN_ONLY = "lan_only";
    static final String SYNC_CHANNEL_CLOUD_ONLY = "cloud_only";
    static final String SYNC_CHANNEL_BOTH = "both";
    static final String SYNC_CHANNEL_PAUSED = "paused";
    private static final String KEY_WEBDAV_USER = "webdav_user";
    private static final String KEY_WEBDAV_PASS = "webdav_pass";
    private static final String KEY_WEBDAV_ORGANIZE_YM = "webdav_organize_ym";
    private static final String KEY_V1_MIGRATED = "v1_migrated_notice";

    private static final String KEY_LLM_ENABLED = "llm_enabled";
    private static final String KEY_LLM_FALLBACK = "llm_fallback_local";
    private static final String KEY_LLM_BASE_URL = "llm_base_url";
    private static final String KEY_LLM_MODEL = "llm_model";
    private static final String KEY_LLM_API_KEY = "llm_api_key";
    private static final String KEY_LLM_API_FORMAT = "llm_api_format";
    private static final String KEY_INCLUDE_RAW = "include_raw_details";

    // Digest push content category toggles
    private static final String KEY_PUSH_DAILY_SUMMARY = "push_daily_summary";
    private static final String KEY_PUSH_WEATHER_STEPS = "push_weather_steps";
    private static final String KEY_PUSH_TODOS = "push_todos";
    private static final String KEY_PUSH_PHOTO_NOTES = "push_photo_notes";
    private static final String KEY_PUSH_MEALS = "push_meals";
    private static final String KEY_PUSH_STATS = "push_stats";

    // Daily summary fallback/status notice
    private static final String KEY_LAST_SUMMARY_NOTICE = "last_summary_notice";

    // Health notification capture
    private static final String KEY_HEALTH_NOTIF_ENABLED = "health_notif_enabled";
    private static final String KEY_CUSTOM_HEALTH_PKGS = "custom_health_pkgs";

    // Weather & Steps settings
    private static final String KEY_WEATHER_AUTO_LOC = "weather_auto_location";
    private static final String KEY_WEATHER_CITY = "weather_city";
    private static final String KEY_WEATHER_LAT = "weather_lat";
    private static final String KEY_WEATHER_LON = "weather_lon";
    private static final String KEY_STEPS_AUTO = "steps_auto_enabled";
    private static final String KEY_STEP_LAST_DAY = "step_last_day";
    private static final String KEY_STEP_LAST_RAW = "step_last_raw";
    private static final String KEY_STEP_DAY_ACCUM = "step_day_accum";
    private static final String KEY_STEP_LAST_SAMPLE_MS = "step_last_sample_ms";

    // Vision LLM settings (multimodal food recognition)
    private static final String KEY_VISION_USE_MAIN = "vision_use_main";
    private static final String KEY_VISION_BASE_URL = "vision_base_url";
    private static final String KEY_VISION_MODEL = "vision_model";
    private static final String KEY_VISION_API_KEY = "vision_api_key";
    private static final String KEY_VISION_API_FORMAT = "vision_api_format";

    // Auto-update settings
    private static final String KEY_AUTO_UPDATE_ENABLED = "auto_update_enabled";
    private static final String KEY_UPDATE_CHANNEL = "update_channel";
    private static final String KEY_UPDATE_WEBDAV_URL = "update_webdav_url";
    private static final String KEY_UPDATE_GITHUB_REPO = "update_github_repo";
    private static final String KEY_UPDATE_GITHUB_TOKEN = "update_github_token";
    private static final String KEY_UPDATE_CUSTOM_URL = "update_custom_url";
    private static final String KEY_LAST_UPDATE_CHECK_MS = "last_update_check_ms";
    private static final String KEY_IGNORED_UPDATE_VER = "ignored_update_ver";

    // Todo planner settings
    private static final String KEY_TODO_LOOKBACK_DAYS = "todo_lookback_days";
    private static final String KEY_TODO_AUTO_ON_SYNC = "todo_auto_on_sync";
    private static final String KEY_LAST_TODO_GEN_DAY = "last_todo_gen_day";
    private static final String KEY_LAST_TODO_GEN_MS = "last_todo_gen_ms";
    private static final String KEY_LAST_TODO_GEN_SUMMARY = "last_todo_gen_summary";

    private static final String KEY_SOURCES_CSV = "enabled_sources_csv";
    private static final String KEY_CUSTOM_CCWORK = "custom_ccwork_pkgs";
    private static final String KEY_MONITORED_APPS_JSON = "monitored_apps_json";

    private static final String KEY_SYNC_MODE = "sync_mode";
    private static final String KEY_DAILY_HOUR = "daily_hour";
    private static final String KEY_DAILY_MINUTE = "daily_minute";
    private static final String KEY_INTERVAL_MIN = "interval_minutes";

    private static final String KEY_LAST_SYNC_MS = "last_sync_ms";
    private static final String KEY_LAST_SYNC_SUMMARY = "last_sync_summary";
    private static final String KEY_LAST_ERROR = "last_error";

    static final String DEFAULT_LLM_BASE_URL = "https://openrouter.ai/api/v1";
    static final String DEFAULT_LLM_MODEL = "nvidia/nemotron-3-ultra-550b-a55b:free";

    static final String UPDATE_CHANNEL_WEBDAV = "webdav";
    static final String UPDATE_CHANNEL_GITHUB = "github";
    static final String UPDATE_CHANNEL_CUSTOM = "custom_url";
    static final String DEFAULT_GITHUB_REPO = "jianghaixiaozhou/KnowledgeBase-PKB";

    private final SharedPreferences prefs;

    private AppConfig(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        migrateV1IfNeeded();
    }

    static AppConfig get(Context context) {
        return new AppConfig(context);
    }

    private void migrateV1IfNeeded() {
        if (prefs.contains(KEY_WEBDAV_URL)) return;
        String legacy = prefs.getString("pair", null);
        if (legacy == null || legacy.trim().isEmpty()) return;
        try {
            JSONObject obj = new JSONObject(legacy);
            String url = obj.optString("url", "").trim();
            String user = obj.optString("username", "").trim();
            String pass = obj.optString("password", "");
            if (url.toLowerCase(Locale.ROOT).startsWith("https://") && !user.isEmpty() && !pass.isEmpty()) {
                prefs.edit()
                        .putString(KEY_WEBDAV_URL, url)
                        .putString(KEY_WEBDAV_USER, user)
                        .putString(KEY_WEBDAV_PASS, pass)
                        .putBoolean(KEY_V1_MIGRATED, true)
                        .apply();
            }
        } catch (Exception ignored) {
        }
    }

    String getWebdavUrl() {
        return prefs.getString(KEY_WEBDAV_URL, "");
    }

    String getWebdavUser() {
        return prefs.getString(KEY_WEBDAV_USER, "");
    }

    String getWebdavPass() {
        return prefs.getString(KEY_WEBDAV_PASS, "");
    }

    boolean isOrganizeByYearMonth() {
        return prefs.getBoolean(KEY_WEBDAV_ORGANIZE_YM, true);
    }

    int getVisionRelayPort() {
        int p = prefs.getInt(KEY_VISION_RELAY_PORT, VisionRelayManager.DEFAULT_PORT);
        return (p > 0 && p < 65536) ? p : VisionRelayManager.DEFAULT_PORT;
    }

    void setVisionRelayPort(int port) {
        int clamped = (port > 0 && port < 65536) ? port : VisionRelayManager.DEFAULT_PORT;
        prefs.edit().putInt(KEY_VISION_RELAY_PORT, clamped).apply();
    }

    String getVisionRelayToken() {
        return prefs.getString(KEY_VISION_RELAY_TOKEN, "");
    }

    void setVisionRelayToken(String token) {
        prefs.edit().putString(KEY_VISION_RELAY_TOKEN, token == null ? "" : token.trim()).apply();
    }

    String getVisionRelayLastStatus() {
        return prefs.getString(KEY_VISION_RELAY_LAST_STATUS, "");
    }

    void setVisionRelayLastStatus(String status) {
        prefs.edit().putString(KEY_VISION_RELAY_LAST_STATUS, status == null ? "" : status.trim()).apply();
    }

    boolean isVisionRelayAutoStart() {
        return prefs.getBoolean(KEY_VISION_RELAY_AUTO_START, false);
    }

    void setVisionRelayAutoStart(boolean enabled) {
        prefs.edit().putBoolean(KEY_VISION_RELAY_AUTO_START, enabled).apply();
    }

    String getVisionBtBoundMac() {
        return prefs.getString(KEY_VISION_BT_BOUND_MAC, "");
    }

    void setVisionBtBoundMac(String mac) {
        prefs.edit().putString(KEY_VISION_BT_BOUND_MAC, mac == null ? "" : mac.trim().toUpperCase(Locale.ROOT)).apply();
    }

    String getVisionBtBoundName() {
        return prefs.getString(KEY_VISION_BT_BOUND_NAME, "");
    }

    void setVisionBtBoundName(String name) {
        prefs.edit().putString(KEY_VISION_BT_BOUND_NAME, name == null ? "" : name.trim()).apply();
    }

    int getVisionBtLastBatteryMv() {
        return prefs.getInt(KEY_VISION_BT_LAST_BAT_MV, 0);
    }

    void setVisionBtLastBatteryMv(int mv) {
        prefs.edit().putInt(KEY_VISION_BT_LAST_BAT_MV, Math.max(0, mv)).apply();
    }

    long getVisionBtLastSyncMs() {
        return prefs.getLong(KEY_VISION_BT_LAST_SYNC_MS, 0L);
    }

    void setVisionBtLastSyncMs(long ms) {
        prefs.edit().putLong(KEY_VISION_BT_LAST_SYNC_MS, Math.max(0L, ms)).apply();
    }

    int getVisionBtLastBatteryPct() {
        int stored = prefs.getInt(KEY_VISION_BT_LAST_BAT_PCT, -1);
        if (stored >= 0 && stored <= 100) return stored;
        return VisionBluetoothProtocol.estimateBatteryPercent(getVisionBtLastBatteryMv());
    }

    boolean isVisionCamCharging() {
        if (prefs.contains(KEY_VISION_CAM_CHARGING)) {
            return prefs.getBoolean(KEY_VISION_CAM_CHARGING, false);
        }
        return getVisionBtLastBatteryMv() >= 4205;
    }

    long getVisionCamFsUsedBytes() {
        return prefs.getLong(KEY_VISION_CAM_FS_USED, -1L);
    }

    long getVisionCamFsTotalBytes() {
        return prefs.getLong(KEY_VISION_CAM_FS_TOTAL, -1L);
    }

    int getVisionCamQueuedCount() {
        return prefs.getInt(KEY_VISION_CAM_QUEUED, -1);
    }

    int getVisionCamTotalCaptured() {
        return prefs.getInt(KEY_VISION_CAM_TOTAL_CAPTURED, -1);
    }

    int getVisionCamIntervalSec() {
        return prefs.getInt(KEY_VISION_CAM_INTERVAL_SEC, 120);
    }

    int getVisionCamBatchSize() {
        return prefs.getInt(KEY_VISION_CAM_BATCH_SIZE, 6);
    }

    void saveVisionCameraTelemetry(
            String mac,
            String name,
            VisionBluetoothProtocol.CameraTelemetry tel) {
        android.content.SharedPreferences.Editor ed = prefs.edit();
        if (mac != null && !mac.trim().isEmpty()) {
            ed.putString(KEY_VISION_BT_BOUND_MAC, mac.trim().toUpperCase(Locale.ROOT));
        }
        String bestName = (tel != null && !tel.cameraName.isEmpty()) ? tel.cameraName : name;
        if (bestName != null && !bestName.trim().isEmpty()) {
            ed.putString(KEY_VISION_BT_BOUND_NAME, bestName.trim());
        }
        if (tel != null) {
            if (tel.batteryMv > 0) ed.putInt(KEY_VISION_BT_LAST_BAT_MV, tel.batteryMv);
            if (tel.batteryPct >= 0) ed.putInt(KEY_VISION_BT_LAST_BAT_PCT, tel.batteryPct);
            if (tel.batteryMv > 0) ed.putBoolean(KEY_VISION_CAM_CHARGING, tel.charging);
            if (tel.fsUsedBytes >= 0) ed.putLong(KEY_VISION_CAM_FS_USED, tel.fsUsedBytes);
            if (tel.fsTotalBytes > 0) ed.putLong(KEY_VISION_CAM_FS_TOTAL, tel.fsTotalBytes);
            if (tel.camQueuedCount >= 0) ed.putInt(KEY_VISION_CAM_QUEUED, tel.camQueuedCount);
            if (tel.totalCapturedCount >= 0) ed.putInt(KEY_VISION_CAM_TOTAL_CAPTURED, tel.totalCapturedCount);
            if (tel.intervalSec > 0) ed.putInt(KEY_VISION_CAM_INTERVAL_SEC, tel.intervalSec);
            if (tel.batchSize > 0) ed.putInt(KEY_VISION_CAM_BATCH_SIZE, tel.batchSize);
            if (tel.fwVerCode > 0) ed.putInt(KEY_VISION_CAM_FW_VER_CODE, tel.fwVerCode);
            if (!tel.fwVerName.isEmpty()) ed.putString(KEY_VISION_CAM_FW_VER_NAME, tel.fwVerName);
            if (tel.fwVerCode > 0 || tel.otaSupported) {
                ed.putBoolean(KEY_VISION_CAM_OTA_SUPPORTED, tel.otaSupported);
            }
        }
        ed.putLong(KEY_VISION_BT_LAST_SYNC_MS, System.currentTimeMillis());
        ed.apply();
    }

    int getVisionCamFwVerCode() {
        return prefs.getInt(KEY_VISION_CAM_FW_VER_CODE, 0);
    }

    String getVisionCamFwVerName() {
        return prefs.getString(KEY_VISION_CAM_FW_VER_NAME, "");
    }

    boolean isVisionCamOtaSupported() {
        return prefs.getBoolean(KEY_VISION_CAM_OTA_SUPPORTED, false);
    }

    int getPendingCamOtaVerCode() {
        return prefs.getInt(KEY_VISION_OTA_PENDING_CODE, 0);
    }

    String getPendingCamOtaVerName() {
        return prefs.getString(KEY_VISION_OTA_PENDING_NAME, "");
    }

    String getPendingCamOtaMd5() {
        return prefs.getString(KEY_VISION_OTA_PENDING_MD5, "");
    }

    String getPendingCamOtaPath() {
        return prefs.getString(KEY_VISION_OTA_PENDING_PATH, "");
    }

    boolean hasPendingCamOta() {
        String p = getPendingCamOtaPath();
        return getPendingCamOtaVerCode() > 0 && !p.isEmpty() && getPendingCamOtaMd5().length() == 32;
    }

    void savePendingCamOta(int verCode, String verName, String md5Hex, String filePath) {
        prefs.edit()
                .putInt(KEY_VISION_OTA_PENDING_CODE, verCode)
                .putString(KEY_VISION_OTA_PENDING_NAME, verName == null ? "" : verName.trim())
                .putString(KEY_VISION_OTA_PENDING_MD5, md5Hex == null ? "" : md5Hex.trim().toLowerCase(Locale.ROOT))
                .putString(KEY_VISION_OTA_PENDING_PATH, filePath == null ? "" : filePath.trim())
                .apply();
    }

    void clearPendingCamOta() {
        prefs.edit()
                .remove(KEY_VISION_OTA_PENDING_CODE)
                .remove(KEY_VISION_OTA_PENDING_NAME)
                .remove(KEY_VISION_OTA_PENDING_MD5)
                .remove(KEY_VISION_OTA_PENDING_PATH)
                .apply();
    }

    void setOrganizeByYearMonth(boolean enabled) {
        prefs.edit().putBoolean(KEY_WEBDAV_ORGANIZE_YM, enabled).apply();
    }

    boolean hasWebdav() {
        return !getWebdavUrl().trim().isEmpty()
                && !getWebdavUser().trim().isEmpty()
                && !getWebdavPass().isEmpty();
    }

    boolean isV1MigratedNotice() {
        return prefs.getBoolean(KEY_V1_MIGRATED, false);
    }

    void saveWebdav(String url, String user, String passOrEmptyKeep) throws Exception {
        saveWebdav(url, user, passOrEmptyKeep, isOrganizeByYearMonth());
    }

    void saveWebdav(String url, String user, String passOrEmptyKeep, boolean organizeByYearMonth)
            throws Exception {
        String normalized = WebDavClient.normalizeDirUrl(url).toString();
        String u = user == null ? "" : user.trim();
        if (u.isEmpty()) throw new IllegalArgumentException("WebDAV 账号不能为空");
        String effectivePass = (passOrEmptyKeep == null || passOrEmptyKeep.isEmpty())
                ? getWebdavPass() : passOrEmptyKeep;
        if (effectivePass.isEmpty()) throw new IllegalArgumentException("WebDAV 密码不能为空");
        prefs.edit()
                .putString(KEY_WEBDAV_URL, normalized)
                .putString(KEY_WEBDAV_USER, u)
                .putString(KEY_WEBDAV_PASS, effectivePass)
                .putBoolean(KEY_WEBDAV_ORGANIZE_YM, organizeByYearMonth)
                .putBoolean(KEY_V1_MIGRATED, false)
                .remove(KEY_LAST_ERROR)
                .apply();
    }

    boolean isLlmEnabled() {
        return prefs.getBoolean(KEY_LLM_ENABLED, hasLlmCredentials());
    }

    boolean isLlmFallbackLocal() {
        return prefs.getBoolean(KEY_LLM_FALLBACK, true);
    }

    boolean isIncludeRawDetails() {
        return prefs.getBoolean(KEY_INCLUDE_RAW, true);
    }

    void setIncludeRawDetails(boolean include) {
        prefs.edit().putBoolean(KEY_INCLUDE_RAW, include).apply();
    }

    boolean isPushDailySummary() {
        return prefs.getBoolean(KEY_PUSH_DAILY_SUMMARY, true);
    }

    void setPushDailySummary(boolean enabled) {
        prefs.edit().putBoolean(KEY_PUSH_DAILY_SUMMARY, enabled).apply();
    }

    boolean isPushWeatherSteps() {
        return prefs.getBoolean(KEY_PUSH_WEATHER_STEPS, true);
    }

    void setPushWeatherSteps(boolean enabled) {
        prefs.edit().putBoolean(KEY_PUSH_WEATHER_STEPS, enabled).apply();
    }

    boolean isPushTodos() {
        return prefs.getBoolean(KEY_PUSH_TODOS, true);
    }

    void setPushTodos(boolean enabled) {
        prefs.edit().putBoolean(KEY_PUSH_TODOS, enabled).apply();
    }

    boolean isPushPhotoNotes() {
        return prefs.getBoolean(KEY_PUSH_PHOTO_NOTES, true);
    }

    void setPushPhotoNotes(boolean enabled) {
        prefs.edit().putBoolean(KEY_PUSH_PHOTO_NOTES, enabled).apply();
    }

    boolean isPushMeals() {
        return prefs.getBoolean(KEY_PUSH_MEALS, true);
    }

    void setPushMeals(boolean enabled) {
        prefs.edit().putBoolean(KEY_PUSH_MEALS, enabled).apply();
    }

    boolean isPushStats() {
        return prefs.getBoolean(KEY_PUSH_STATS, true);
    }

    void setPushStats(boolean enabled) {
        prefs.edit().putBoolean(KEY_PUSH_STATS, enabled).apply();
    }

    DigestFormatter.PushSections getPushSections() {
        return new DigestFormatter.PushSections(
                isPushDailySummary(),
                isPushWeatherSteps(),
                isPushTodos(),
                isPushPhotoNotes(),
                isPushMeals(),
                isIncludeRawDetails(),
                isPushStats());
    }

    void savePushSections(DigestFormatter.PushSections sections) {
        if (sections == null) return;
        prefs.edit()
                .putBoolean(KEY_PUSH_DAILY_SUMMARY, sections.dailySummary)
                .putBoolean(KEY_PUSH_WEATHER_STEPS, sections.weatherSteps)
                .putBoolean(KEY_PUSH_TODOS, sections.todos)
                .putBoolean(KEY_PUSH_PHOTO_NOTES, sections.photoNotes)
                .putBoolean(KEY_PUSH_MEALS, sections.meals)
                .putBoolean(KEY_INCLUDE_RAW, sections.rawDetails)
                .putBoolean(KEY_PUSH_STATS, sections.stats)
                .apply();
    }

    String getLastSummaryNotice() {
        return prefs.getString(KEY_LAST_SUMMARY_NOTICE, "");
    }

    void setLastSummaryNotice(String notice) {
        prefs.edit().putString(KEY_LAST_SUMMARY_NOTICE, notice == null ? "" : notice.trim()).apply();
    }

    // --- Health Notification Capture ---

    boolean isHealthNotifEnabled() {
        return prefs.getBoolean(KEY_HEALTH_NOTIF_ENABLED, true);
    }

    void setHealthNotifEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_HEALTH_NOTIF_ENABLED, enabled).apply();
    }

    String getCustomHealthPkgs() {
        return prefs.getString(KEY_CUSTOM_HEALTH_PKGS, "");
    }

    void setCustomHealthPkgs(String pkgs) {
        prefs.edit().putString(KEY_CUSTOM_HEALTH_PKGS, pkgs == null ? "" : pkgs.trim()).apply();
    }

    // --- Weather & Steps ---

    boolean isWeatherAutoLocation() {
        return prefs.getBoolean(KEY_WEATHER_AUTO_LOC, true);
    }

    void setWeatherAutoLocation(boolean auto) {
        prefs.edit().putBoolean(KEY_WEATHER_AUTO_LOC, auto).apply();
    }

    String getWeatherCity() {
        return prefs.getString(KEY_WEATHER_CITY, "");
    }

    void setWeatherCity(String city) {
        prefs.edit().putString(KEY_WEATHER_CITY, city == null ? "" : city.trim()).apply();
    }

    double getWeatherLat() {
        String raw = prefs.getString(KEY_WEATHER_LAT, "").trim();
        if (raw.isEmpty()) return Double.NaN;
        try {
            return Double.parseDouble(raw);
        } catch (NumberFormatException ex) {
            return Double.NaN;
        }
    }

    double getWeatherLon() {
        String raw = prefs.getString(KEY_WEATHER_LON, "").trim();
        if (raw.isEmpty()) return Double.NaN;
        try {
            return Double.parseDouble(raw);
        } catch (NumberFormatException ex) {
            return Double.NaN;
        }
    }

    boolean hasWeatherCoords() {
        double lat = getWeatherLat();
        double lon = getWeatherLon();
        return !Double.isNaN(lat) && !Double.isNaN(lon)
                && lat >= -90.0 && lat <= 90.0 && lon >= -180.0 && lon <= 180.0;
    }

    void saveWeatherLocation(String city, double lat, double lon) {
        SharedPreferences.Editor ed = prefs.edit();
        if (city != null) {
            ed.putString(KEY_WEATHER_CITY, city.trim());
        }
        if (!Double.isNaN(lat) && !Double.isNaN(lon)) {
            ed.putString(KEY_WEATHER_LAT, String.format(Locale.US, "%.4f", lat));
            ed.putString(KEY_WEATHER_LON, String.format(Locale.US, "%.4f", lon));
        }
        ed.apply();
    }

    boolean isStepsAutoEnabled() {
        return prefs.getBoolean(KEY_STEPS_AUTO, true);
    }

    void setStepsAutoEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_STEPS_AUTO, enabled).apply();
    }

    StepTracker.StepState getStepState() {
        return new StepTracker.StepState(
                prefs.getString(KEY_STEP_LAST_DAY, ""),
                prefs.getLong(KEY_STEP_LAST_RAW, -1L),
                prefs.getLong(KEY_STEP_DAY_ACCUM, 0L));
    }

    void saveStepState(StepTracker.StepState state, long sampledAtMs) {
        if (state == null) return;
        prefs.edit()
                .putString(KEY_STEP_LAST_DAY, state.lastDay)
                .putLong(KEY_STEP_LAST_RAW, state.lastRawTotal)
                .putLong(KEY_STEP_DAY_ACCUM, state.dayAccumulated)
                .putLong(KEY_STEP_LAST_SAMPLE_MS, sampledAtMs)
                .apply();
    }

    long getStepLastSampleMs() {
        return prefs.getLong(KEY_STEP_LAST_SAMPLE_MS, 0L);
    }

    void setStepLastSampleMs(long ms) {
        prefs.edit().putLong(KEY_STEP_LAST_SAMPLE_MS, ms).apply();
    }

    String getLlmBaseUrl() {
        return prefs.getString(KEY_LLM_BASE_URL, DEFAULT_LLM_BASE_URL);
    }

    String getLlmModel() {
        return prefs.getString(KEY_LLM_MODEL, DEFAULT_LLM_MODEL);
    }

    String getLlmApiKey() {
        return prefs.getString(KEY_LLM_API_KEY, "");
    }

    String getLlmApiFormat() {
        return LlmClient.normalizeFormat(prefs.getString(KEY_LLM_API_FORMAT, LlmClient.FORMAT_AUTO));
    }

    boolean hasLlmCredentials() {
        return !getLlmBaseUrl().trim().isEmpty()
                && !getLlmModel().trim().isEmpty()
                && !getLlmApiKey().trim().isEmpty();
    }

    private static String maskSecret(String secret) {
        String k = secret == null ? "" : secret.trim();
        if (k.isEmpty()) return "未设置";
        if (k.length() <= 8) return "已设置（****）";
        return k.substring(0, 4) + "…" + k.substring(k.length() - 4);
    }

    String maskedApiKey() {
        return maskSecret(getLlmApiKey());
    }

    void saveLlm(
            boolean enabled,
            boolean fallbackLocal,
            boolean includeRawDetails,
            String baseUrl,
            String model,
            String apiKeyOrEmptyKeep)
            throws Exception {
        saveLlm(enabled, fallbackLocal, includeRawDetails, baseUrl, model, apiKeyOrEmptyKeep, getLlmApiFormat());
    }

    void saveLlm(
            boolean enabled,
            boolean fallbackLocal,
            boolean includeRawDetails,
            String baseUrl,
            String model,
            String apiKeyOrEmptyKeep,
            String apiFormat)
            throws Exception {
        String urlTrim = baseUrl == null ? "" : baseUrl.trim();
        String modelTrim = model == null ? "" : model.trim();
        String fmt = LlmClient.normalizeFormat(apiFormat);
        String effectiveKey = (apiKeyOrEmptyKeep == null || apiKeyOrEmptyKeep.trim().isEmpty())
                ? getLlmApiKey() : apiKeyOrEmptyKeep.trim();
        if (enabled) {
            LlmClient.resolveEndpointUrl(urlTrim, fmt);
            if (modelTrim.isEmpty()) throw new IllegalArgumentException("启用 AI 总结时模型名称不能为空");
            if (effectiveKey.isEmpty()) throw new IllegalArgumentException("启用 AI 总结时 API Key 不能为空");
        } else if (!urlTrim.isEmpty()) {
            LlmClient.resolveEndpointUrl(urlTrim, fmt);
        }
        prefs.edit()
                .putBoolean(KEY_LLM_ENABLED, enabled)
                .putBoolean(KEY_LLM_FALLBACK, fallbackLocal)
                .putBoolean(KEY_INCLUDE_RAW, includeRawDetails)
                .putString(KEY_LLM_BASE_URL, urlTrim.isEmpty() ? DEFAULT_LLM_BASE_URL : urlTrim)
                .putString(KEY_LLM_MODEL, modelTrim.isEmpty() ? DEFAULT_LLM_MODEL : modelTrim)
                .putString(KEY_LLM_API_KEY, effectiveKey)
                .putString(KEY_LLM_API_FORMAT, fmt)
                .remove(KEY_LAST_ERROR)
                .apply();
    }

    // --- Vision LLM ---

    boolean isVisionUseMainApi() {
        return prefs.getBoolean(KEY_VISION_USE_MAIN, true);
    }

    String getVisionBaseUrl() {
        return prefs.getString(KEY_VISION_BASE_URL, "");
    }

    String getVisionModel() {
        return prefs.getString(KEY_VISION_MODEL, "");
    }

    String getVisionApiKey() {
        return prefs.getString(KEY_VISION_API_KEY, "");
    }

    String getVisionApiFormat() {
        return LlmClient.normalizeFormat(prefs.getString(KEY_VISION_API_FORMAT, LlmClient.FORMAT_AUTO));
    }

    String getEffectiveVisionBaseUrl() {
        if (isVisionUseMainApi()) return getLlmBaseUrl();
        return getVisionBaseUrl();
    }

    String getEffectiveVisionModel() {
        String explicit = getVisionModel().trim();
        if (!explicit.isEmpty()) return explicit;
        return isVisionUseMainApi() ? getLlmModel().trim() : "";
    }

    String getEffectiveVisionApiKey() {
        if (isVisionUseMainApi()) return getLlmApiKey();
        return getVisionApiKey();
    }

    String getEffectiveVisionApiFormat() {
        if (isVisionUseMainApi()) return getLlmApiFormat();
        return getVisionApiFormat();
    }

    boolean hasVisionConfigured() {
        return !getEffectiveVisionBaseUrl().trim().isEmpty()
                && !getEffectiveVisionModel().trim().isEmpty()
                && !getEffectiveVisionApiKey().trim().isEmpty();
    }

    String maskedVisionApiKey() {
        return maskSecret(getVisionApiKey());
    }

    void saveVision(
            boolean useMainApi,
            String baseUrl,
            String model,
            String apiKeyOrEmptyKeep,
            String apiFormat)
            throws Exception {
        String urlTrim = baseUrl == null ? "" : baseUrl.trim();
        String modelTrim = model == null ? "" : model.trim();
        String fmt = LlmClient.normalizeFormat(apiFormat);
        String effectiveKey = (apiKeyOrEmptyKeep == null || apiKeyOrEmptyKeep.trim().isEmpty())
                ? getVisionApiKey() : apiKeyOrEmptyKeep.trim();
        if (useMainApi) {
            if (!urlTrim.isEmpty()) {
                LlmClient.resolveEndpointUrl(urlTrim, fmt);
            }
        } else {
            boolean anyProvided = !urlTrim.isEmpty() || !modelTrim.isEmpty() || !effectiveKey.isEmpty();
            if (anyProvided) {
                LlmClient.resolveEndpointUrl(urlTrim, fmt);
                if (modelTrim.isEmpty()) throw new IllegalArgumentException("独立视觉模型名称不能为空");
                if (effectiveKey.isEmpty()) throw new IllegalArgumentException("独立视觉模型 API Key 不能为空");
            }
        }
        prefs.edit()
                .putBoolean(KEY_VISION_USE_MAIN, useMainApi)
                .putString(KEY_VISION_BASE_URL, urlTrim)
                .putString(KEY_VISION_MODEL, modelTrim)
                .putString(KEY_VISION_API_KEY, effectiveKey)
                .putString(KEY_VISION_API_FORMAT, fmt)
                .apply();
    }

    // --- Auto-Update ---

    boolean isAutoUpdateEnabled() {
        return prefs.getBoolean(KEY_AUTO_UPDATE_ENABLED, true);
    }

    String getUpdateChannel() {
        String ch = prefs.getString(KEY_UPDATE_CHANNEL, UPDATE_CHANNEL_GITHUB);
        if (UPDATE_CHANNEL_GITHUB.equals(ch) || UPDATE_CHANNEL_CUSTOM.equals(ch)) {
            return ch;
        }
        return UPDATE_CHANNEL_WEBDAV;
    }

    String getUpdateWebdavUrl() {
        return prefs.getString(KEY_UPDATE_WEBDAV_URL, "");
    }

    String getEffectiveUpdateWebdavUrl() {
        String explicit = getUpdateWebdavUrl().trim();
        if (!explicit.isEmpty()) return explicit;
        String digestUrl = getWebdavUrl().trim();
        if (!digestUrl.isEmpty()) {
            return AppUpdater.inferDefaultWebdavUpdateUrl(digestUrl);
        }
        return "";
    }

    String getUpdateGithubRepo() {
        String r = prefs.getString(KEY_UPDATE_GITHUB_REPO, DEFAULT_GITHUB_REPO).trim();
        return r.isEmpty() ? DEFAULT_GITHUB_REPO : r;
    }

    String getUpdateGithubToken() {
        return prefs.getString(KEY_UPDATE_GITHUB_TOKEN, "");
    }

    String maskedGithubToken() {
        return maskSecret(getUpdateGithubToken());
    }

    String getUpdateCustomJsonUrl() {
        return prefs.getString(KEY_UPDATE_CUSTOM_URL, "");
    }

    long getLastUpdateCheckMs() {
        return prefs.getLong(KEY_LAST_UPDATE_CHECK_MS, 0L);
    }

    void recordUpdateCheckNow() {
        prefs.edit().putLong(KEY_LAST_UPDATE_CHECK_MS, System.currentTimeMillis()).apply();
    }

    long getIgnoredUpdateVersionCode() {
        return prefs.getLong(KEY_IGNORED_UPDATE_VER, 0L);
    }

    void setIgnoredUpdateVersionCode(long versionCode) {
        prefs.edit().putLong(KEY_IGNORED_UPDATE_VER, versionCode).apply();
    }

    private static String normalizeHttpsFileUrl(String rawUrl) throws Exception {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "";
        URI uri = new URI(rawUrl.trim());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("自定义更新 JSON 地址须为合法的 https:// 地址");
        }
        return uri.toASCIIString();
    }

    void saveUpdateConfig(
            boolean autoEnabled,
            String channel,
            String webdavUrl,
            String githubRepo,
            String githubTokenOrEmptyKeep,
            String customJsonUrl)
            throws Exception {
        String validChannel = UPDATE_CHANNEL_WEBDAV;
        if (UPDATE_CHANNEL_GITHUB.equals(channel)) validChannel = UPDATE_CHANNEL_GITHUB;
        else if (UPDATE_CHANNEL_CUSTOM.equals(channel)) validChannel = UPDATE_CHANNEL_CUSTOM;

        String davTrim = webdavUrl == null ? "" : webdavUrl.trim();
        if (!davTrim.isEmpty()) {
            davTrim = WebDavClient.normalizeDirUrl(davTrim).toString();
        }
        String repoTrim = githubRepo == null ? "" : githubRepo.trim();
        if (repoTrim.isEmpty()) repoTrim = DEFAULT_GITHUB_REPO;
        if (UPDATE_CHANNEL_GITHUB.equals(validChannel) && !repoTrim.contains("/")) {
            throw new IllegalArgumentException("GitHub 仓库格式应为 owner/repo");
        }

        String token = (githubTokenOrEmptyKeep == null || githubTokenOrEmptyKeep.trim().isEmpty())
                ? getUpdateGithubToken() : githubTokenOrEmptyKeep.trim();

        String customNorm = normalizeHttpsFileUrl(customJsonUrl);
        if (UPDATE_CHANNEL_CUSTOM.equals(validChannel) && customNorm.isEmpty()) {
            throw new IllegalArgumentException("请填写自定义更新 JSON 地址");
        }

        prefs.edit()
                .putBoolean(KEY_AUTO_UPDATE_ENABLED, autoEnabled)
                .putString(KEY_UPDATE_CHANNEL, validChannel)
                .putString(KEY_UPDATE_WEBDAV_URL, davTrim)
                .putString(KEY_UPDATE_GITHUB_REPO, repoTrim)
                .putString(KEY_UPDATE_GITHUB_TOKEN, token)
                .putString(KEY_UPDATE_CUSTOM_URL, customNorm)
                .apply();
    }

    // --- Todo Planner ---

    static int clampLookbackDays(int days) {
        return Math.max(1, Math.min(30, days));
    }

    String getDesktopApiUrl() {
        return prefs.getString(KEY_DESKTOP_API_URL, "").trim();
    }

    boolean hasDesktopApi() {
        String u = getDesktopApiUrl();
        return u.startsWith("http://") || u.startsWith("https://");
    }

    String getDesktopApiToken() {
        return prefs.getString(KEY_DESKTOP_API_TOKEN, "").trim();
    }

    void saveDesktopApiConfig(String url, String token) {
        prefs.edit()
                .putString(KEY_DESKTOP_API_URL, url == null ? "" : url.trim())
                .putString(KEY_DESKTOP_API_TOKEN, token == null ? "" : token.trim())
                .remove(KEY_LAST_ERROR)
                .apply();
    }

    String getDesktopLanTargetDir() {
        return prefs.getString(KEY_DESKTOP_LAN_TARGET_DIR, "").trim();
    }

    void setDesktopLanTargetDir(String dir) {
        prefs.edit()
                .putString(KEY_DESKTOP_LAN_TARGET_DIR, dir == null ? "" : dir.trim())
                .apply();
    }

    String getSyncChannelMode() {
        String raw = prefs.getString(KEY_SYNC_CHANNEL_MODE, SYNC_CHANNEL_LAN_FIRST);
        if (SYNC_CHANNEL_LAN_ONLY.equals(raw)
                || SYNC_CHANNEL_CLOUD_ONLY.equals(raw)
                || SYNC_CHANNEL_BOTH.equals(raw)
                || SYNC_CHANNEL_PAUSED.equals(raw)
                || SYNC_CHANNEL_LAN_FIRST.equals(raw)) {
            return raw;
        }
        return SYNC_CHANNEL_LAN_FIRST;
    }

    void setSyncChannelMode(String mode) {
        String normalized = SYNC_CHANNEL_LAN_FIRST;
        if (SYNC_CHANNEL_LAN_ONLY.equals(mode)
                || SYNC_CHANNEL_CLOUD_ONLY.equals(mode)
                || SYNC_CHANNEL_BOTH.equals(mode)
                || SYNC_CHANNEL_PAUSED.equals(mode)
                || SYNC_CHANNEL_LAN_FIRST.equals(mode)) {
            normalized = mode;
        }
        prefs.edit().putString(KEY_SYNC_CHANNEL_MODE, normalized).apply();
    }

    boolean allowLanSync() {
        String m = getSyncChannelMode();
        return !SYNC_CHANNEL_CLOUD_ONLY.equals(m) && !SYNC_CHANNEL_PAUSED.equals(m);
    }

    boolean allowCloudSync() {
        String m = getSyncChannelMode();
        return !SYNC_CHANNEL_LAN_ONLY.equals(m) && !SYNC_CHANNEL_PAUSED.equals(m);
    }

    boolean hasAnyActiveSyncTarget() {
        return (allowLanSync() && hasDesktopApi()) || (allowCloudSync() && hasWebdav());
    }

    String syncChannelLabel() {
        String m = getSyncChannelMode();
        if (SYNC_CHANNEL_PAUSED.equals(m)) return "已关闭全部同步";
        if (SYNC_CHANNEL_LAN_ONLY.equals(m)) return "仅局域网直连";
        if (SYNC_CHANNEL_CLOUD_ONLY.equals(m)) return "仅坚果云 / WebDAV";
        if (SYNC_CHANNEL_BOTH.equals(m)) return "局域网 + 云盘同时同步";
        return "局域网优先（离线回退云盘）";
    }

    private static final String KEY_DESKTOP_SUGGESTIONS_JSON = "desktop_todo_suggestions_json";
    private static final String KEY_SUPPRESSED_TODOS_JSON = "suppressed_todos_json";
    static final String VISION_RETENTION_BURN = "burn";
    static final String VISION_RETENTION_24H = "24h";
    static final String VISION_RETENTION_7D = "7d";
    static final String VISION_RETENTION_MANUAL = "manual";
    private static final String KEY_VISION_PHOTO_RETENTION = "vision_photo_retention";
    private static final String KEY_CAM_CFG_INTERVAL_SEC = "cam_cfg_interval_sec";
    private static final String KEY_CAM_CFG_BATCH_SIZE = "cam_cfg_batch_size";
    private static final String KEY_CAM_CFG_FRAME_SIZE = "cam_cfg_frame_size";
    private static final String KEY_CAM_CFG_JPEG_QUALITY = "cam_cfg_jpeg_quality";
    private static final String KEY_CAM_CFG_DIFF_THRESH = "cam_cfg_diff_thresh";
    private static final String KEY_CAM_CFG_LED_STEALTH = "cam_cfg_led_stealth";
    private static final String KEY_CAM_CFG_PENDING_SYNC = "cam_cfg_pending_sync";
    private static final String KEY_CAM_CFG_SYNCED_MS = "cam_cfg_synced_ms";
    private static final String KEY_HANDLED_SUGGESTIONS_JSON = "handled_suggestions_json";

    boolean isAutoDynamicTodoEnabled() {
        // Single-Brain architecture: default false on mobile so desktop handles AI dedup & suggestions
        return prefs.getBoolean(KEY_AUTO_DYNAMIC_TODO, false);
    }

    void setAutoDynamicTodoEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_DYNAMIC_TODO, enabled).apply();
    }

    String getCachedDesktopSuggestionsJson() {
        return prefs.getString(KEY_DESKTOP_SUGGESTIONS_JSON, "[]");
    }

    void setCachedDesktopSuggestionsJson(String json) {
        prefs.edit().putString(KEY_DESKTOP_SUGGESTIONS_JSON, json == null ? "[]" : json).apply();
    }

    void addSuppressedTodo(String title) {
        if (title == null) return;
        String clean = title.trim();
        if (clean.length() < 2) return;
        String norm = TodoPlanner.normalizeTitle(clean);
        if (norm.isEmpty()) return;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(prefs.getString(KEY_SUPPRESSED_TODOS_JSON, "[]"));
            org.json.JSONArray next = new org.json.JSONArray();
            org.json.JSONObject fresh = new org.json.JSONObject();
            fresh.put("key", norm);
            fresh.put("title", clean);
            fresh.put("ts", System.currentTimeMillis());
            next.put(fresh);
            for (int i = 0; i < arr.length() && next.length() < 300; i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String k = o.optString("key", "");
                if (k.isEmpty()) k = TodoPlanner.normalizeTitle(o.optString("title", ""));
                if (k.isEmpty() || k.equals(norm)) continue;
                next.put(o);
            }
            prefs.edit().putString(KEY_SUPPRESSED_TODOS_JSON, next.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    java.util.List<String> getSuppressedTodoTitles() {
        java.util.List<String> out = new java.util.ArrayList<String>();
        try {
            org.json.JSONArray arr = new org.json.JSONArray(prefs.getString(KEY_SUPPRESSED_TODOS_JSON, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String t = o.optString("title", "").trim();
                if (!t.isEmpty()) out.add(t);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    void recordHandledDesktopSuggestion(String id, String status, String title, String suggestedAction) {
        if (id == null || id.trim().isEmpty()) return;
        String cleanId = id.trim();
        String cleanStatus = status == null ? "" : status.trim();
        if (cleanStatus.isEmpty()) return;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(prefs.getString(KEY_HANDLED_SUGGESTIONS_JSON, "[]"));
            org.json.JSONArray next = new org.json.JSONArray();
            org.json.JSONObject entry = new org.json.JSONObject();
            entry.put("id", cleanId);
            entry.put("status", cleanStatus);
            entry.put("title", title == null ? "" : title.trim());
            if (suggestedAction != null && !suggestedAction.trim().isEmpty()) {
                entry.put("suggestedAction", suggestedAction.trim());
            }
            entry.put("updatedAt", System.currentTimeMillis());
            next.put(entry);
            for (int i = 0; i < arr.length() && next.length() < 200; i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (cleanId.equals(o.optString("id", ""))) continue;
                next.put(o);
            }
            prefs.edit().putString(KEY_HANDLED_SUGGESTIONS_JSON, next.toString()).apply();
            if ("rejected".equals(cleanStatus) || "accepted".equals(cleanStatus) || "deferred".equals(cleanStatus)) {
                if (title != null && !title.trim().isEmpty()) addSuppressedTodo(title);
                if (suggestedAction != null && !suggestedAction.trim().isEmpty()) addSuppressedTodo(suggestedAction);
            }
        } catch (Exception ignored) {
        }
    }

    org.json.JSONArray getHandledDesktopSuggestionsArray() {
        try {
            return new org.json.JSONArray(prefs.getString(KEY_HANDLED_SUGGESTIONS_JSON, "[]"));
        } catch (Exception ignored) {
            return new org.json.JSONArray();
        }
    }

    org.json.JSONArray overlayLocalHandledSuggestions(org.json.JSONArray remoteSuggestions) {
        if (remoteSuggestions == null) return new org.json.JSONArray();
        java.util.Map<String, String> handledById = new java.util.HashMap<String, String>();
        org.json.JSONArray handled = getHandledDesktopSuggestionsArray();
        for (int i = 0; i < handled.length(); i++) {
            org.json.JSONObject h = handled.optJSONObject(i);
            if (h == null) continue;
            String id = h.optString("id", "").trim();
            String st = h.optString("status", "").trim();
            if (!id.isEmpty() && !st.isEmpty()) handledById.put(id, st);
        }
        java.util.List<String> suppressedTitles = getSuppressedTodoTitles();
        java.util.Set<String> suppressedNorms = new java.util.LinkedHashSet<String>();
        for (String st : suppressedTitles) {
            String n = TodoPlanner.normalizeTitle(st);
            if (!n.isEmpty()) suppressedNorms.add(n);
        }
        org.json.JSONArray out = new org.json.JSONArray();
        for (int i = 0; i < remoteSuggestions.length(); i++) {
            org.json.JSONObject src = remoteSuggestions.optJSONObject(i);
            if (src == null) continue;
            try {
                org.json.JSONObject copy = new org.json.JSONObject(src.toString());
                String id = copy.optString("id", "").trim();
                String status = copy.optString("status", "pending").trim();
                if ("pending".equals(status)) {
                    String localSt = handledById.get(id);
                    if (localSt != null && !localSt.isEmpty()) {
                        copy.put("status", localSt);
                    } else if (!suppressedNorms.isEmpty()) {
                        String tNorm = TodoPlanner.normalizeTitle(copy.optString("title", ""));
                        String aNorm = TodoPlanner.normalizeTitle(copy.optString("suggestedAction", ""));
                        if ((!tNorm.isEmpty() && TodoPlanner.isDuplicateTitle(tNorm, suppressedNorms))
                                || (!aNorm.isEmpty() && TodoPlanner.isDuplicateTitle(aNorm, suppressedNorms))) {
                            copy.put("status", "rejected");
                        }
                    }
                }
                out.put(copy);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    int getTodoLookbackDays() {
        return clampLookbackDays(prefs.getInt(KEY_TODO_LOOKBACK_DAYS, 7));
    }

    void setTodoLookbackDays(int days) {
        prefs.edit().putInt(KEY_TODO_LOOKBACK_DAYS, clampLookbackDays(days)).apply();
    }

    boolean isTodoAutoOnSync() {
        return prefs.getBoolean(KEY_TODO_AUTO_ON_SYNC, true);
    }

    void setTodoAutoOnSync(boolean auto) {
        prefs.edit().putBoolean(KEY_TODO_AUTO_ON_SYNC, auto).apply();
    }

    String getLastTodoGenDay() {
        return prefs.getString(KEY_LAST_TODO_GEN_DAY, "");
    }

    long getLastTodoGenMs() {
        return prefs.getLong(KEY_LAST_TODO_GEN_MS, 0L);
    }

    String getLastTodoGenSummary() {
        return prefs.getString(KEY_LAST_TODO_GEN_SUMMARY, "");
    }

    void recordTodoGen(String day, String summary) {
        prefs.edit()
                .putString(KEY_LAST_TODO_GEN_DAY, day == null ? "" : day)
                .putLong(KEY_LAST_TODO_GEN_MS, System.currentTimeMillis())
                .putString(KEY_LAST_TODO_GEN_SUMMARY, summary == null ? "" : summary)
                .apply();
    }

    // --- Sources & Schedule ---

    List<String> getEnabledSources() {
        String raw = prefs.getString(KEY_SOURCES_CSV, null);
        List<String> ordered = new ArrayList<String>();
        if (raw == null) {
            ordered.addAll(SourceCatalog.ALL_SOURCES);
        } else {
            Set<String> set = new LinkedHashSet<String>();
            for (String tok : raw.split(",")) {
                String t = tok.trim();
                if (SourceCatalog.ALL_SOURCES.contains(t)) {
                    set.add(t);
                }
            }
            for (String src : SourceCatalog.ALL_SOURCES) {
                if (set.contains(src)) ordered.add(src);
            }
        }
        Map<String, String> customApps = getMonitoredAppsMap();
        for (Map.Entry<String, String> entry : customApps.entrySet()) {
            SourceCatalog.registerAppLabel(entry.getKey(), entry.getValue());
            ordered.add(SourceCatalog.appSourceId(entry.getKey()));
        }
        return ordered;
    }

    Map<String, String> getMonitoredAppsMap() {
        Map<String, String> map = new LinkedHashMap<String, String>();
        String raw = prefs.getString(KEY_MONITORED_APPS_JSON, "");
        if (raw == null || raw.trim().isEmpty()) return map;
        try {
            JSONObject obj = new JSONObject(raw);
            java.util.Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                String pkg = it.next();
                if (pkg == null || pkg.trim().isEmpty()) continue;
                String label = obj.optString(pkg, pkg).trim();
                if (label.isEmpty()) label = pkg;
                map.put(pkg.trim(), label);
                SourceCatalog.registerAppLabel(pkg.trim(), label);
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    boolean isAppMonitored(String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        return getMonitoredAppsMap().containsKey(pkg.trim());
    }

    int getMonitoredAppCount() {
        return getMonitoredAppsMap().size();
    }

    void setAppMonitored(String pkg, String label, boolean enabled) {
        if (pkg == null || pkg.trim().isEmpty()) return;
        String cleanPkg = pkg.trim();
        Map<String, String> map = getMonitoredAppsMap();
        if (enabled) {
            String cleanLabel = (label == null || label.trim().isEmpty()) ? cleanPkg : label.trim();
            map.put(cleanPkg, cleanLabel);
            SourceCatalog.registerAppLabel(cleanPkg, cleanLabel);
        } else {
            map.remove(cleanPkg);
        }
        JSONObject obj = new JSONObject();
        for (Map.Entry<String, String> e : map.entrySet()) {
            try {
                obj.put(e.getKey(), e.getValue());
            } catch (Exception ignored) {
            }
        }
        prefs.edit().putString(KEY_MONITORED_APPS_JSON, obj.toString()).apply();
    }

    List<String> getEnabledSourceLabels() {
        List<String> srcs = getEnabledSources();
        List<String> labels = new ArrayList<String>(srcs.size());
        for (String src : srcs) {
            labels.add(SourceCatalog.labelOf(src));
        }
        return labels;
    }

    boolean isSourceEnabled(String source) {
        return getEnabledSources().contains(source);
    }

    void setEnabledSources(List<String> sources) {
        Set<String> valid = new LinkedHashSet<String>();
        if (sources != null) {
            for (String s : sources) {
                if (SourceCatalog.ALL_SOURCES.contains(s)) valid.add(s);
            }
        }
        StringBuilder csv = new StringBuilder();
        for (String src : SourceCatalog.ALL_SOURCES) {
            if (valid.contains(src)) {
                if (csv.length() > 0) csv.append(',');
                csv.append(src);
            }
        }
        prefs.edit().putString(KEY_SOURCES_CSV, csv.toString()).apply();
    }

    void setSourceEnabled(String source, boolean enabled) {
        List<String> current = getEnabledSources();
        if (enabled && !current.contains(source)) current.add(source);
        else if (!enabled) current.remove(source);
        setEnabledSources(current);
    }

    String getCustomCcworkPkgs() {
        return prefs.getString(KEY_CUSTOM_CCWORK, "");
    }

    void setCustomCcworkPkgs(String pkgs) {
        prefs.edit().putString(KEY_CUSTOM_CCWORK, pkgs == null ? "" : pkgs.trim()).apply();
    }

    String getSyncMode() {
        String mode = prefs.getString(KEY_SYNC_MODE, SyncScheduler.MODE_DAILY);
        if (SyncScheduler.MODE_OFF.equals(mode) || SyncScheduler.MODE_INTERVAL.equals(mode)
                || SyncScheduler.MODE_DAILY.equals(mode)) {
            return mode;
        }
        return SyncScheduler.MODE_DAILY;
    }

    int getDailyHour() {
        return SyncScheduler.clampHour(prefs.getInt(KEY_DAILY_HOUR, 23));
    }

    int getDailyMinute() {
        return SyncScheduler.clampMinute(prefs.getInt(KEY_DAILY_MINUTE, 30));
    }

    int getIntervalMinutes() {
        return SyncScheduler.clampIntervalMinutes(prefs.getInt(KEY_INTERVAL_MIN, 60));
    }

    void saveSchedule(String mode, int hour, int minute, int intervalMinutes) {
        String validMode = SyncScheduler.MODE_DAILY;
        if (SyncScheduler.MODE_OFF.equals(mode)) validMode = SyncScheduler.MODE_OFF;
        else if (SyncScheduler.MODE_INTERVAL.equals(mode)) validMode = SyncScheduler.MODE_INTERVAL;
        prefs.edit()
                .putString(KEY_SYNC_MODE, validMode)
                .putInt(KEY_DAILY_HOUR, SyncScheduler.clampHour(hour))
                .putInt(KEY_DAILY_MINUTE, SyncScheduler.clampMinute(minute))
                .putInt(KEY_INTERVAL_MIN, SyncScheduler.clampIntervalMinutes(intervalMinutes))
                .apply();
    }

    long getLastSyncMs() {
        return prefs.getLong(KEY_LAST_SYNC_MS, 0L);
    }

    String getLastSyncSummary() {
        return prefs.getString(KEY_LAST_SYNC_SUMMARY, "");
    }

    String getLastError() {
        return WebDavClient.explainSavedSyncError(prefs.getString(KEY_LAST_ERROR, ""));
    }

    void recordSuccess(String summary) {
        prefs.edit()
                .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                .putString(KEY_LAST_SYNC_SUMMARY, summary == null ? "" : summary)
                .remove(KEY_LAST_ERROR)
                .apply();
    }

    void recordError(String error) {
        prefs.edit()
                .putString(KEY_LAST_ERROR, error == null ? "" : error)
                .apply();
    }

    void clearLastError() {
        prefs.edit().remove(KEY_LAST_ERROR).apply();
    }

    static String importJson(Context context, String rawJson) throws Exception {
        JSONObject root = new JSONObject(rawJson.trim());
        AppConfig cfg = AppConfig.get(context);
        List<String> importedParts = new ArrayList<String>();

        if (root.has("webdav") || root.has("llm") || root.has("sources") || root.has("schedule")
                || root.has("include_raw_details") || root.has("vision")
                || root.has("update") || root.has("todo")
                || root.has("digest_sections") || root.has("summary_schedule")
                || root.has("weather") || root.has("steps") || root.has("health")) {
            JSONObject wd = root.optJSONObject("webdav");
            if (wd != null) {
                boolean orgYm = wd.optBoolean("organize_by_year_month", cfg.isOrganizeByYearMonth());
                cfg.saveWebdav(wd.getString("url"), wd.getString("username"), wd.optString("password", ""), orgYm);
                importedParts.add("WebDAV");
            }
            boolean includeRaw = root.optBoolean("include_raw_details", cfg.isIncludeRawDetails());
            JSONObject llm = root.optJSONObject("llm");
            if (llm != null) {
                boolean enabled = llm.optBoolean("enabled", true);
                boolean fallback = llm.optBoolean("fallback_local", true);
                String baseUrl = llm.optString("base_url", DEFAULT_LLM_BASE_URL);
                String model = llm.optString("model", DEFAULT_LLM_MODEL);
                String apiKey = llm.optString("api_key", "");
                String apiFormat = llm.optString("api_format", cfg.getLlmApiFormat());
                cfg.saveLlm(enabled, fallback, includeRaw, baseUrl, model, apiKey, apiFormat);
                importedParts.add("AI模型");
            } else if (root.has("include_raw_details")) {
                cfg.setIncludeRawDetails(includeRaw);
            }
            JSONObject vision = root.optJSONObject("vision");
            if (vision != null) {
                cfg.saveVision(
                        vision.optBoolean("use_main_api", cfg.isVisionUseMainApi()),
                        vision.optString("base_url", cfg.getVisionBaseUrl()),
                        vision.optString("model", cfg.getVisionModel()),
                        vision.optString("api_key", ""),
                        vision.optString("api_format", cfg.getVisionApiFormat()));
                importedParts.add("视觉模型");
            }
            JSONObject upd = root.optJSONObject("update");
            if (upd != null) {
                cfg.saveUpdateConfig(
                        upd.optBoolean("enabled", cfg.isAutoUpdateEnabled()),
                        upd.optString("channel", cfg.getUpdateChannel()),
                        upd.optString("webdav_url", cfg.getUpdateWebdavUrl()),
                        upd.optString("github_repo", cfg.getUpdateGithubRepo()),
                        upd.optString("github_token", ""),
                        upd.optString("custom_url", cfg.getUpdateCustomJsonUrl()));
                importedParts.add("自动更新");
            }
            JSONObject todo = root.optJSONObject("todo");
            if (todo != null) {
                if (todo.has("lookback_days")) {
                    cfg.setTodoLookbackDays(todo.optInt("lookback_days", cfg.getTodoLookbackDays()));
                }
                if (todo.has("auto_on_sync")) {
                    cfg.setTodoAutoOnSync(todo.optBoolean("auto_on_sync", cfg.isTodoAutoOnSync()));
                }
                importedParts.add("待办规则");
            }
            JSONArray sourcesArr = root.optJSONArray("sources");
            if (sourcesArr != null) {
                List<String> list = new ArrayList<String>();
                for (int i = 0; i < sourcesArr.length(); i++) {
                    String s = sourcesArr.optString(i, "").trim().toLowerCase(Locale.ROOT);
                    if (SourceCatalog.ALL_SOURCES.contains(s)) list.add(s);
                }
                cfg.setEnabledSources(list);
                importedParts.add("通知来源");
            }
            if (root.has("custom_ccwork_packages")) {
                cfg.setCustomCcworkPkgs(root.optString("custom_ccwork_packages", ""));
            }
            JSONObject sched = root.optJSONObject("schedule");
            if (sched != null) {
                cfg.saveSchedule(
                        sched.optString("mode", cfg.getSyncMode()),
                        sched.optInt("hour", cfg.getDailyHour()),
                        sched.optInt("minute", cfg.getDailyMinute()),
                        sched.optInt("interval_minutes", cfg.getIntervalMinutes()));
                importedParts.add("同步计划");
            }
            JSONObject sec = root.optJSONObject("digest_sections");
            if (sec != null) {
                cfg.savePushSections(new DigestFormatter.PushSections(
                        sec.optBoolean("daily_summary", cfg.isPushDailySummary()),
                        sec.optBoolean("weather_steps", cfg.isPushWeatherSteps()),
                        sec.optBoolean("todos", cfg.isPushTodos()),
                        sec.optBoolean("photo_notes", cfg.isPushPhotoNotes()),
                        sec.optBoolean("meals", cfg.isPushMeals()),
                        sec.optBoolean("raw_details", cfg.isIncludeRawDetails()),
                        sec.optBoolean("stats", cfg.isPushStats())));
                importedParts.add("日报大类");
            }
            JSONObject steps = root.optJSONObject("steps");
            if (steps != null && steps.has("auto_enabled")) {
                cfg.setStepsAutoEnabled(steps.optBoolean("auto_enabled", cfg.isStepsAutoEnabled()));
                importedParts.add("步数设置");
            }
            JSONObject health = root.optJSONObject("health");
            if (health != null) {
                if (health.has("notifications_enabled")) {
                    cfg.setHealthNotifEnabled(
                            health.optBoolean("notifications_enabled", cfg.isHealthNotifEnabled()));
                }
                if (health.has("custom_packages")) {
                    cfg.setCustomHealthPkgs(health.optString("custom_packages", cfg.getCustomHealthPkgs()));
                }
                importedParts.add("健康通知");
            }
            if (importedParts.isEmpty()) {
                throw new IllegalArgumentException("JSON 中未包含有效配置项");
            }
            StringBuilder summary = new StringBuilder();
            for (int i = 0; i < importedParts.size(); i++) {
                if (i > 0) summary.append("、");
                summary.append(importedParts.get(i));
            }
            return summary.toString();
        }

        if (root.has("url") && root.has("username") && root.has("password")) {
            cfg.saveWebdav(root.getString("url"), root.getString("username"), root.getString("password"));
            return "WebDAV（来自旧版配对文件）";
        }
        throw new IllegalArgumentException("无法识别的配置 JSON 格式");
    }

    String getVoiceAsrMode() {
        String v = prefs.getString(KEY_VOICE_ASR_MODE, VoiceTranscriber.ENGINE_LOCAL_SENSEVOICE);
        return VoiceTranscriber.ENGINE_CLOUD_OPENAI.equals(v)
                ? VoiceTranscriber.ENGINE_CLOUD_OPENAI
                : VoiceTranscriber.ENGINE_LOCAL_SENSEVOICE;
    }

    void setVoiceAsrMode(String mode) {
        String v = VoiceTranscriber.ENGINE_CLOUD_OPENAI.equals(mode)
                ? VoiceTranscriber.ENGINE_CLOUD_OPENAI
                : VoiceTranscriber.ENGINE_LOCAL_SENSEVOICE;
        prefs.edit().putString(KEY_VOICE_ASR_MODE, v).apply();
    }

    String getVoiceCloudBaseUrl() {
        return prefs.getString(KEY_VOICE_CLOUD_URL, "https://api.siliconflow.cn/v1").trim();
    }

    String getVoiceCloudModel() {
        return prefs.getString(KEY_VOICE_CLOUD_MODEL, "FunAudioLLM/SenseVoiceSmall").trim();
    }

    String getVoiceCloudApiKey() {
        return prefs.getString(KEY_VOICE_CLOUD_KEY, "").trim();
    }

    void saveVoiceCloudConfig(String url, String model, String apiKey) {
        prefs.edit()
                .putString(KEY_VOICE_CLOUD_URL, url == null ? "" : url.trim())
                .putString(KEY_VOICE_CLOUD_MODEL, model == null ? "" : model.trim())
                .putString(KEY_VOICE_CLOUD_KEY, apiKey == null ? "" : apiKey.trim())
                .apply();
    }

    int getVoiceRetentionDays() {
        return Math.max(1, Math.min(365, prefs.getInt(KEY_VOICE_RETENTION_DAYS, 3)));
    }

    void setVoiceRetentionDays(int days) {
        prefs.edit().putInt(KEY_VOICE_RETENTION_DAYS, Math.max(1, Math.min(365, days))).apply();
    }

    boolean isVoiceQuietEnabled() {
        return prefs.getBoolean(KEY_VOICE_QUIET_ENABLED, true);
    }

    void setVoiceQuietEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_VOICE_QUIET_ENABLED, enabled).apply();
    }

    int getVoiceQuietStartHour() {
        return prefs.getInt(KEY_VOICE_QUIET_START, 23);
    }

    int getVoiceQuietEndHour() {
        return prefs.getInt(KEY_VOICE_QUIET_END, 7);
    }

    void setVoiceQuietHours(int startHour, int endHour) {
        prefs.edit()
                .putInt(KEY_VOICE_QUIET_START, ((startHour % 24) + 24) % 24)
                .putInt(KEY_VOICE_QUIET_END, ((endHour % 24) + 24) % 24)
                .apply();
    }

    boolean isVoiceAutoSyncDesktop() {
        return prefs.getBoolean(KEY_VOICE_AUTO_SYNC, true);
    }

    void setVoiceAutoSyncDesktop(boolean enabled) {
        prefs.edit().putBoolean(KEY_VOICE_AUTO_SYNC, enabled).apply();
    }

    String getVoiceLastStatus() {
        return prefs.getString(KEY_VOICE_LAST_STATUS, "").trim();
    }

    void setVoiceLastStatus(String status) {
        prefs.edit().putString(KEY_VOICE_LAST_STATUS, status == null ? "" : status.trim()).apply();
    }

    String getVoiceHotwords() {
        return prefs.getString(KEY_VOICE_HOTWORDS, "套声=涛声\n阿克迈=ArkMind");
    }

    void setVoiceHotwords(String rules) {
        prefs.edit().putString(KEY_VOICE_HOTWORDS, rules == null ? "" : rules.trim()).apply();
    }

    static final String PLAYBACK_TAG = "tag";
    static final String PLAYBACK_SKIP = "skip";
    static final String PLAYBACK_NORMAL = "normal";

    String getVoicePlaybackPolicy() {
        String v = prefs.getString(KEY_VOICE_PLAYBACK_POLICY, PLAYBACK_TAG);
        if (PLAYBACK_SKIP.equals(v) || PLAYBACK_NORMAL.equals(v)) return v;
        return PLAYBACK_TAG;
    }

    void setVoicePlaybackPolicy(String policy) {
        String v = (PLAYBACK_SKIP.equals(policy) || PLAYBACK_NORMAL.equals(policy)) ? policy : PLAYBACK_TAG;
        prefs.edit().putString(KEY_VOICE_PLAYBACK_POLICY, v).apply();
    }

    boolean isVoiceSleepMonitorEnabled() {
        return prefs.getBoolean(KEY_VOICE_SLEEP_MONITOR, false);
    }

    void setVoiceSleepMonitorEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_VOICE_SLEEP_MONITOR, enabled).apply();
    }

    String getVoiceCustomSkillPrompt() {
        return prefs.getString(KEY_VOICE_CUSTOM_SKILL,
                "请从今日原话中提炼我今天的情绪变化、精力高点/低点、最有价值的一段对话，以及明天可以改进的 1 个具体做法。");
    }

    void setVoiceCustomSkillPrompt(String prompt) {
        prefs.edit().putString(KEY_VOICE_CUSTOM_SKILL, prompt == null ? "" : prompt.trim()).apply();
    }

    boolean isPushVoiceSummary() { return prefs.getBoolean(KEY_PUSH_VOICE_SUMMARY, true); }
    void setPushVoiceSummary(boolean v) { prefs.edit().putBoolean(KEY_PUSH_VOICE_SUMMARY, v).apply(); }

    boolean isPushVoiceTranscript() { return prefs.getBoolean(KEY_PUSH_VOICE_TRANSCRIPT, true); }
    void setPushVoiceTranscript(boolean v) { prefs.edit().putBoolean(KEY_PUSH_VOICE_TRANSCRIPT, v).apply(); }

    boolean isPushVoiceSleep() { return prefs.getBoolean(KEY_PUSH_VOICE_SLEEP, true); }
    void setPushVoiceSleep(boolean v) { prefs.edit().putBoolean(KEY_PUSH_VOICE_SLEEP, v).apply(); }

    boolean isPushVoiceSkills() { return prefs.getBoolean(KEY_PUSH_VOICE_SKILLS, true); }
    void setPushVoiceSkills(boolean v) { prefs.edit().putBoolean(KEY_PUSH_VOICE_SKILLS, v).apply(); }

    boolean isPushVoiceMergeIntoDigest() { return prefs.getBoolean(KEY_PUSH_VOICE_MERGE_INTO_DIGEST, false); }
    void setPushVoiceMergeIntoDigest(boolean v) { prefs.edit().putBoolean(KEY_PUSH_VOICE_MERGE_INTO_DIGEST, v).apply(); }

    boolean isPushRawPhotos() { return prefs.getBoolean(KEY_PUSH_RAW_PHOTOS, false); }
    void setPushRawPhotos(boolean v) { prefs.edit().putBoolean(KEY_PUSH_RAW_PHOTOS, v).apply(); }

    String getVoicePushMode() {
        String v = prefs.getString(KEY_VOICE_PUSH_MODE, VOICE_PUSH_AUTO);
        return (v == null || v.isEmpty()) ? VOICE_PUSH_AUTO : v;
    }
    void setVoicePushMode(String mode) {
        prefs.edit().putString(KEY_VOICE_PUSH_MODE, mode == null ? VOICE_PUSH_AUTO : mode).apply();
    }

    boolean isPushCameraDiary() { return prefs.getBoolean(KEY_PUSH_CAMERA_DIARY, true); }
    void setPushCameraDiary(boolean v) { prefs.edit().putBoolean(KEY_PUSH_CAMERA_DIARY, v).apply(); }

    boolean isPushCameraAudioAlign() { return prefs.getBoolean(KEY_PUSH_CAMERA_AUDIO_ALIGN, true); }
    void setPushCameraAudioAlign(boolean v) { prefs.edit().putBoolean(KEY_PUSH_CAMERA_AUDIO_ALIGN, v).apply(); }

    boolean isPushCameraActions() { return prefs.getBoolean(KEY_PUSH_CAMERA_ACTIONS, true); }
    void setPushCameraActions(boolean v) { prefs.edit().putBoolean(KEY_PUSH_CAMERA_ACTIONS, v).apply(); }

    boolean isPushCameraWebhook() { return prefs.getBoolean(KEY_PUSH_CAMERA_WEBHOOK, false); }
    void setPushCameraWebhook(boolean v) { prefs.edit().putBoolean(KEY_PUSH_CAMERA_WEBHOOK, v).apply(); }

    String getCameraPushMode() {
        String v = prefs.getString(KEY_CAMERA_PUSH_MODE, CAMERA_PUSH_AUTO);
        return (v == null || v.isEmpty()) ? CAMERA_PUSH_AUTO : v;
    }
    void setCameraPushMode(String mode) {
        prefs.edit().putString(KEY_CAMERA_PUSH_MODE, mode == null ? CAMERA_PUSH_AUTO : mode).apply();
    }

    boolean isWebhookEnabled() { return prefs.getBoolean(KEY_WEBHOOK_ENABLED, false); }
    void setWebhookEnabled(boolean v) { prefs.edit().putBoolean(KEY_WEBHOOK_ENABLED, v).apply(); }

    String getWebhookUrl() { return prefs.getString(KEY_WEBHOOK_URL, "").trim(); }
    String getWebhookSecret() { return prefs.getString(KEY_WEBHOOK_SECRET, "").trim(); }
    void saveWebhookConfig(boolean enabled, String url, String secret) {
        prefs.edit()
                .putBoolean(KEY_WEBHOOK_ENABLED, enabled)
                .putString(KEY_WEBHOOK_URL, url == null ? "" : url.trim())
                .putString(KEY_WEBHOOK_SECRET, secret == null ? "" : secret.trim())
                .apply();
    }

    // -------------------------------------------------------------------------
    // Per-module push override model (default = follow global push settings)
    // -------------------------------------------------------------------------

    boolean isModuleFollowGlobal(String mod) {
        return prefs.getBoolean("push_mod_" + mod + "_follow_global", true);
    }

    void setModuleFollowGlobal(String mod, boolean follow) {
        prefs.edit().putBoolean("push_mod_" + mod + "_follow_global", follow).apply();
    }

    boolean isModuleUseLan(String mod) {
        return prefs.getBoolean("push_mod_" + mod + "_lan", allowLanSync());
    }

    void setModuleUseLan(String mod, boolean enabled) {
        prefs.edit().putBoolean("push_mod_" + mod + "_lan", enabled).apply();
    }

    boolean isModuleUseCloud(String mod) {
        return prefs.getBoolean("push_mod_" + mod + "_cloud", allowCloudSync());
    }

    void setModuleUseCloud(String mod, boolean enabled) {
        prefs.edit().putBoolean("push_mod_" + mod + "_cloud", enabled).apply();
    }

    boolean isModuleUseWebhook(String mod) {
        boolean def = (MOD_DAILY.equals(mod) || MOD_VOICE.equals(mod)) ? isWebhookEnabled() : false;
        return prefs.getBoolean("push_mod_" + mod + "_webhook", def);
    }

    void setModuleUseWebhook(String mod, boolean enabled) {
        prefs.edit().putBoolean("push_mod_" + mod + "_webhook", enabled).apply();
    }

    String getModuleTiming(String mod) {
        if (MOD_VOICE.equals(mod)) return getVoicePushMode();
        if (MOD_CAMERA.equals(mod)) return getCameraPushMode();
        String v = prefs.getString("push_mod_" + mod + "_timing", "sync");
        return (v == null || v.isEmpty()) ? "sync" : v;
    }

    void setModuleTiming(String mod, String timing) {
        if (MOD_VOICE.equals(mod)) {
            setVoicePushMode(timing);
            return;
        }
        if (MOD_CAMERA.equals(mod)) {
            setCameraPushMode(timing);
            return;
        }
        prefs.edit().putString("push_mod_" + mod + "_timing", timing == null ? "sync" : timing).apply();
    }

    boolean effectiveAllowLan(String mod) {
        if (!hasDesktopApi()) return false;
        return isModuleFollowGlobal(mod) ? allowLanSync() : isModuleUseLan(mod);
    }

    boolean effectiveAllowCloud(String mod) {
        if (!hasWebdav()) return false;
        return isModuleFollowGlobal(mod) ? allowCloudSync() : isModuleUseCloud(mod);
    }

    boolean effectiveAllowWebhook(String mod) {
        if (MOD_SNAPSHOT.equals(mod) || getWebhookUrl().isEmpty()) return false;
        if (isModuleFollowGlobal(mod)) {
            if (MOD_CAMERA.equals(mod)) {
                return isWebhookEnabled() && isPushCameraWebhook();
            }
            return isWebhookEnabled();
        }
        return isModuleUseWebhook(mod);
    }

    String effectiveModuleTiming(String mod) {
        if (isModuleFollowGlobal(mod)) {
            String globalMode = getSyncMode();
            if (SyncScheduler.MODE_OFF.equals(globalMode)) {
                return "manual";
            }
            if (MOD_CAMERA.equals(mod)) return CAMERA_PUSH_AUTO;
            if (MOD_VOICE.equals(mod)) return VOICE_PUSH_AUTO;
            return "sync";
        }
        return getModuleTiming(mod);
    }

    String describeGlobalPushSummary() {
        StringBuilder ch = new StringBuilder();
        if (allowLanSync() && hasDesktopApi()) ch.append("局域网");
        if (allowCloudSync() && hasWebdav()) {
            if (ch.length() > 0) ch.append(" + ");
            ch.append("坚果云");
        }
        if (isWebhookEnabled() && !getWebhookUrl().isEmpty()) {
            if (ch.length() > 0) ch.append(" + ");
            ch.append("Webhook");
        }
        String chStr = ch.length() == 0 ? "未连通通道" : ch.toString();

        String mode = getSyncMode();
        String schedStr;
        if (SyncScheduler.MODE_DAILY.equals(mode)) {
            schedStr = String.format(java.util.Locale.US, "每日 %02d:%02d", getDailyHour(), getDailyMinute());
        } else if (SyncScheduler.MODE_INTERVAL.equals(mode)) {
            schedStr = "每 " + getIntervalMinutes() + " 分钟";
        } else {
            schedStr = "仅手动";
        }
        return chStr + " · " + schedStr;
    }

    String getVisionPhotoRetention() {
        String v = prefs.getString(KEY_VISION_PHOTO_RETENTION, VISION_RETENTION_24H);
        if (VISION_RETENTION_BURN.equals(v) || VISION_RETENTION_24H.equals(v)
                || VISION_RETENTION_7D.equals(v) || VISION_RETENTION_MANUAL.equals(v)) {
            return v;
        }
        return VISION_RETENTION_24H;
    }

    void setVisionPhotoRetention(String mode) {
        String safe = (VISION_RETENTION_BURN.equals(mode) || VISION_RETENTION_7D.equals(mode)
                || VISION_RETENTION_MANUAL.equals(mode)) ? mode : VISION_RETENTION_24H;
        prefs.edit().putString(KEY_VISION_PHOTO_RETENTION, safe).apply();
    }

    static String visionRetentionLabel(String mode) {
        if (VISION_RETENTION_BURN.equals(mode)) return "提炼后即焚";
        if (VISION_RETENTION_7D.equals(mode)) return "保留 7 天";
        if (VISION_RETENTION_MANUAL.equals(mode)) return "仅手动清理";
        return "保留 24 小时";
    }

    int getCamCfgIntervalSec() {
        return Math.max(15, Math.min(3600, prefs.getInt(KEY_CAM_CFG_INTERVAL_SEC, 120)));
    }

    int getCamCfgBatchSize() {
        return Math.max(1, Math.min(40, prefs.getInt(KEY_CAM_CFG_BATCH_SIZE, 6)));
    }

    int getCamCfgFrameSize() {
        return Math.max(0, Math.min(2, prefs.getInt(KEY_CAM_CFG_FRAME_SIZE, 1)));
    }

    int getCamCfgJpegQuality() {
        return Math.max(10, Math.min(30, prefs.getInt(KEY_CAM_CFG_JPEG_QUALITY, 14)));
    }

    int getCamCfgDiffThreshold() {
        return Math.max(0, Math.min(100, prefs.getInt(KEY_CAM_CFG_DIFF_THRESH, 11)));
    }

    boolean isCamCfgLedStealth() {
        return prefs.getBoolean(KEY_CAM_CFG_LED_STEALTH, true);
    }

    boolean isCamCfgPendingSync() {
        return prefs.getBoolean(KEY_CAM_CFG_PENDING_SYNC, false);
    }

    long getCamCfgSyncedMs() {
        return prefs.getLong(KEY_CAM_CFG_SYNCED_MS, 0L);
    }

    void saveCamRemoteConfig(
            int intervalSec,
            int batchSize,
            int frameSize,
            int jpegQuality,
            int diffThreshold,
            boolean ledStealth,
            boolean markPending) {
        prefs.edit()
                .putInt(KEY_CAM_CFG_INTERVAL_SEC, Math.max(15, Math.min(3600, intervalSec)))
                .putInt(KEY_CAM_CFG_BATCH_SIZE, Math.max(1, Math.min(40, batchSize)))
                .putInt(KEY_CAM_CFG_FRAME_SIZE, Math.max(0, Math.min(2, frameSize)))
                .putInt(KEY_CAM_CFG_JPEG_QUALITY, Math.max(10, Math.min(30, jpegQuality)))
                .putInt(KEY_CAM_CFG_DIFF_THRESH, Math.max(0, Math.min(100, diffThreshold)))
                .putBoolean(KEY_CAM_CFG_LED_STEALTH, ledStealth)
                .putBoolean(KEY_CAM_CFG_PENDING_SYNC, markPending)
                .apply();
    }

    String buildPendingCamConfigCommand() {
        if (!isCamCfgPendingSync()) return "";
        return "CFG interval_sec=" + getCamCfgIntervalSec()
                + " batch_n=" + getCamCfgBatchSize()
                + " frame_size=" + getCamCfgFrameSize()
                + " quality=" + getCamCfgJpegQuality()
                + " diff=" + getCamCfgDiffThreshold()
                + " stealth=" + (isCamCfgLedStealth() ? 1 : 0);
    }

    void markCamConfigSynced() {
        prefs.edit()
                .putBoolean(KEY_CAM_CFG_PENDING_SYNC, false)
                .putLong(KEY_CAM_CFG_SYNCED_MS, System.currentTimeMillis())
                .apply();
    }
}
