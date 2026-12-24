package local.weixindigest;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;

final class EventQueue extends SQLiteOpenHelper {
    static final class SeenPkg {
        final String pkg;
        final long lastTs;
        final String sampleTitle;

        SeenPkg(String pkg, long lastTs, String sampleTitle) {
            this.pkg = pkg;
            this.lastTs = lastTs;
            this.sampleTitle = sampleTitle;
        }
    }

    static final class ExportRecord {
        final String day;
        final String fingerprint;
        final String mode;
        final String markdown;
        final long exportedAtMs;

        ExportRecord(String day, String fingerprint, String mode, String markdown, long exportedAtMs) {
            this.day = day;
            this.fingerprint = fingerprint;
            this.mode = mode;
            this.markdown = markdown;
            this.exportedAtMs = exportedAtMs;
        }

        boolean wasUploaded() {
            return "local".equals(mode) || "llm".equals(mode);
        }
    }

    static final class MealRecord {
        static final String MEAL_BREAKFAST = "breakfast";
        static final String MEAL_LUNCH = "lunch";
        static final String MEAL_DINNER = "dinner";
        static final String MEAL_EXTRA = "extra";

        static final List<String> ALL_MEAL_TYPES = Collections.unmodifiableList(
                Arrays.asList(MEAL_BREAKFAST, MEAL_LUNCH, MEAL_DINNER, MEAL_EXTRA));

        final String id;
        final String day;
        final long atMs;
        final String mealType;
        final String summary;
        final String note;
        final String model;
        final long createdAtMs;

        MealRecord(
                String id,
                String day,
                long atMs,
                String mealType,
                String summary,
                String note,
                String model,
                long createdAtMs) {
            this.id = id == null ? "" : id;
            this.day = day == null ? "" : day;
            this.atMs = atMs;
            this.mealType = normalizeMealType(mealType);
            this.summary = summary == null ? "" : summary;
            this.note = note == null ? "" : note;
            this.model = model == null ? "" : model;
            this.createdAtMs = createdAtMs;
        }

        static String normalizeMealType(String raw) {
            if (MEAL_BREAKFAST.equals(raw)) return MEAL_BREAKFAST;
            if (MEAL_LUNCH.equals(raw)) return MEAL_LUNCH;
            if (MEAL_DINNER.equals(raw)) return MEAL_DINNER;
            return MEAL_EXTRA;
        }

        static String mealTypeLabel(String type) {
            if (MEAL_BREAKFAST.equals(type)) return "早餐";
            if (MEAL_LUNCH.equals(type)) return "午餐";
            if (MEAL_DINNER.equals(type)) return "晚餐";
            return "额外吃";
        }
    }

    static final class PhotoNoteRecord {
        static final String CAT_WORK = "work";
        static final String CAT_DOC = "doc";
        static final String CAT_RECEIPT = "receipt";
        static final String CAT_MEMO = "memo";

        static final List<String> ALL_CATEGORIES = Collections.unmodifiableList(
                Arrays.asList(CAT_WORK, CAT_DOC, CAT_RECEIPT, CAT_MEMO));

        final String id;
        final String day;
        final long atMs;
        final String category;
        final String title;
        final String summary;
        final String details;
        final String note;
        final String model;
        final long createdAtMs;

        PhotoNoteRecord(
                String id,
                String day,
                long atMs,
                String category,
                String title,
                String summary,
                String details,
                String note,
                String model,
                long createdAtMs) {
            this.id = id == null ? "" : id;
            this.day = day == null ? "" : day;
            this.atMs = atMs;
            this.category = normalizeCategory(category);
            this.title = title == null ? "" : title;
            this.summary = summary == null ? "" : summary;
            this.details = details == null ? "" : details;
            this.note = note == null ? "" : note;
            this.model = model == null ? "" : model;
            this.createdAtMs = createdAtMs;
        }

        static String normalizeCategory(String raw) {
            if (raw == null) return CAT_MEMO;
            String s = raw.trim().toLowerCase(Locale.ROOT);
            if (CAT_WORK.equals(s) || s.contains("工作") || s.contains("会议") || s.contains("白板")) {
                return CAT_WORK;
            }
            if (CAT_DOC.equals(s) || s.contains("资料") || s.contains("摘录") || s.contains("文档") || s.contains("书籍")) {
                return CAT_DOC;
            }
            if (CAT_RECEIPT.equals(s) || s.contains("票据") || s.contains("证件") || s.contains("发票") || s.contains("小票")) {
                return CAT_RECEIPT;
            }
            if (CAT_MEMO.equals(s) || s.contains("随手记") || s.contains("随记") || s.contains("便签")) {
                return CAT_MEMO;
            }
            return CAT_MEMO;
        }

        static String categoryLabel(String cat) {
            String norm = normalizeCategory(cat);
            if (CAT_WORK.equals(norm)) return "工作/会议";
            if (CAT_DOC.equals(norm)) return "资料/摘录";
            if (CAT_RECEIPT.equals(norm)) return "票据/证件";
            return "随手记";
        }

        static String categoryShortLabel(String cat) {
            String norm = normalizeCategory(cat);
            if (CAT_WORK.equals(norm)) return "工作";
            if (CAT_DOC.equals(norm)) return "资料";
            if (CAT_RECEIPT.equals(norm)) return "票据";
            return "随记";
        }
    }

    static final class TodoItem {
        static final String SCOPE_DAILY = "daily";
        static final String SCOPE_WEEKLY = "weekly";

        // 7 canonical statuses shared with ArkMind Desktop
        static final String STATUS_IN_PROGRESS = "in_progress";
        static final String STATUS_DELAYED = "delayed";
        static final String STATUS_INCOMPLETE = "incomplete";
        static final String STATUS_NOT_STARTED = "not_started";
        static final String STATUS_PENDING_CONFIRM = "pending_confirm";
        static final String STATUS_COMPLETED = "completed";
        static final String STATUS_CLOSED_UNNECESSARY = "closed_unnecessary";

        // Legacy aliases kept for backward compatibility
        static final String STATUS_OPEN = STATUS_NOT_STARTED;
        static final String STATUS_DONE = STATUS_COMPLETED;
        static final String STATUS_DISMISSED = STATUS_CLOSED_UNNECESSARY;

        static final String[] ALL_STATUSES = new String[]{
                STATUS_IN_PROGRESS,
                STATUS_DELAYED,
                STATUS_INCOMPLETE,
                STATUS_NOT_STARTED,
                STATUS_PENDING_CONFIRM,
                STATUS_COMPLETED,
                STATUS_CLOSED_UNNECESSARY
        };

        static final String ORIGIN_AI = "ai";
        static final String ORIGIN_MANUAL = "manual";
        static final String ORIGIN_DESKTOP = "desktop";

        final String id;
        final String scope;
        final String targetKey;
        final String title;
        final String normTitle;
        final String note;
        final String status;
        final String origin;
        final String sourceDays;
        final long createdAtMs;
        final long updatedAtMs;
        final long completedAtMs;

        TodoItem(
                String id,
                String scope,
                String targetKey,
                String title,
                String normTitle,
                String note,
                String status,
                String origin,
                String sourceDays,
                long createdAtMs,
                long updatedAtMs,
                long completedAtMs) {
            this.id = id == null ? "" : id;
            this.scope = SCOPE_WEEKLY.equals(scope) ? SCOPE_WEEKLY : SCOPE_DAILY;
            this.targetKey = targetKey == null ? "" : targetKey;
            this.title = title == null ? "" : title;
            this.normTitle = normTitle == null ? "" : normTitle;
            this.note = note == null ? "" : note;
            this.status = normalizeStatus(status);
            if (ORIGIN_MANUAL.equals(origin) || ORIGIN_DESKTOP.equals(origin)) {
                this.origin = origin;
            } else {
                this.origin = ORIGIN_AI;
            }
            this.sourceDays = sourceDays == null ? "" : sourceDays;
            this.createdAtMs = createdAtMs;
            this.updatedAtMs = updatedAtMs;
            this.completedAtMs = completedAtMs;
        }

        static String normalizeStatus(String raw) {
            if (raw == null) return STATUS_NOT_STARTED;
            String s = raw.trim().toLowerCase(Locale.ROOT);
            if (STATUS_COMPLETED.equals(s) || "done".equals(s) || "已完成".equals(s)) {
                return STATUS_COMPLETED;
            }
            if (STATUS_CLOSED_UNNECESSARY.equals(s) || "dismissed".equals(s)
                    || "已结束（非必要）".equals(s) || "已结束(非必要)".equals(s)) {
                return STATUS_CLOSED_UNNECESSARY;
            }
            if (STATUS_IN_PROGRESS.equals(s) || "进行中".equals(s)) {
                return STATUS_IN_PROGRESS;
            }
            if (STATUS_DELAYED.equals(s) || "已延迟".equals(s) || "overdue".equals(s)) {
                return STATUS_DELAYED;
            }
            if (STATUS_INCOMPLETE.equals(s) || "未完成".equals(s) || "unfinished".equals(s)) {
                return STATUS_INCOMPLETE;
            }
            if (STATUS_PENDING_CONFIRM.equals(s) || "待确定".equals(s) || "待确认".equals(s)) {
                return STATUS_PENDING_CONFIRM;
            }
            return STATUS_NOT_STARTED;
        }

        static boolean isCompleted(String status) {
            return STATUS_COMPLETED.equals(normalizeStatus(status));
        }

        static boolean isClosed(String status) {
            return STATUS_CLOSED_UNNECESSARY.equals(normalizeStatus(status));
        }

        static boolean isTerminal(String status) {
            String n = normalizeStatus(status);
            return STATUS_COMPLETED.equals(n) || STATUS_CLOSED_UNNECESSARY.equals(n);
        }

        static boolean isActive(String status) {
            return !isTerminal(status);
        }

        static int statusOrder(String status) {
            String n = normalizeStatus(status);
            if (STATUS_IN_PROGRESS.equals(n)) return 0;
            if (STATUS_DELAYED.equals(n)) return 1;
            if (STATUS_INCOMPLETE.equals(n)) return 2;
            if (STATUS_NOT_STARTED.equals(n)) return 3;
            if (STATUS_PENDING_CONFIRM.equals(n)) return 4;
            if (STATUS_COMPLETED.equals(n)) return 5;
            return 6;
        }

        static String statusLabel(String status) {
            String n = normalizeStatus(status);
            if (STATUS_IN_PROGRESS.equals(n)) return "进行中";
            if (STATUS_DELAYED.equals(n)) return "已延迟";
            if (STATUS_INCOMPLETE.equals(n)) return "未完成";
            if (STATUS_PENDING_CONFIRM.equals(n)) return "待确定";
            if (STATUS_COMPLETED.equals(n)) return "已完成";
            if (STATUS_CLOSED_UNNECESSARY.equals(n)) return "已结束（非必要）";
            return "未开始";
        }

        static String statusShortLabel(String status) {
            String n = normalizeStatus(status);
            if (STATUS_CLOSED_UNNECESSARY.equals(n)) return "已结束(非必要)";
            return statusLabel(n);
        }

        static String markdownCheckboxMark(String status) {
            String n = normalizeStatus(status);
            if (STATUS_COMPLETED.equals(n)) return "x";
            if (STATUS_CLOSED_UNNECESSARY.equals(n)) return "-";
            if (STATUS_IN_PROGRESS.equals(n)) return "/";
            if (STATUS_DELAYED.equals(n)) return "!";
            if (STATUS_PENDING_CONFIRM.equals(n)) return "?";
            return " ";
        }
    }

    static final class DailySummaryRecord {
        static final String MANUAL_ENGINE = "手动编辑";

        final String day;
        final String sourceFingerprint;
        final String engine;
        final String markdown;
        final long generatedAtMs;

        DailySummaryRecord(
                String day,
                String sourceFingerprint,
                String engine,
                String markdown,
                long generatedAtMs) {
            this.day = day == null ? "" : day;
            this.sourceFingerprint = sourceFingerprint == null ? "" : sourceFingerprint;
            this.engine = engine == null ? "" : engine;
            this.markdown = markdown == null ? "" : markdown;
            this.generatedAtMs = generatedAtMs;
        }

        boolean isManual() {
            return MANUAL_ENGINE.equals(engine);
        }
    }

    static final class DailyContext {
        static final String STEP_SRC_SENSOR = "sensor";
        static final String STEP_SRC_MANUAL = "manual";
        static final String STEP_SRC_WATCH = "watch";
        static final String STEP_SRC_WATCH_NOTIF = "watch-notif";
        static final String SLEEP_SRC_WATCH_SCREENSHOT = "watch-screenshot";
        static final String SLEEP_SRC_WATCH_NOTIF = "watch-notif";
        static final String SLEEP_SRC_MANUAL = "manual";

        final String day;
        final String weatherCity;
        final String weatherSummary;
        final int weatherCode;
        final double tempMin;
        final double tempMax;
        final double tempCurrent;
        final int humidity;
        final double windKmh;
        final double precipMm;
        final long weatherUpdatedMs;
        final int sensorSteps;
        final int manualSteps;
        final String stepSource;
        final long stepsUpdatedMs;
        final int sleepTotalMin;
        final int sleepScore;
        final int sleepDeepMin;
        final int sleepLightMin;
        final int sleepRemMin;
        final int sleepAwakeMin;
        final String sleepSource;
        final long sleepUpdatedMs;
        final int heartRateBpm;
        final int spo2Percent;
        final int caloriesKcal;
        final double distanceKm;
        final long healthUpdatedMs;

        DailyContext(
                String day,
                String weatherCity,
                String weatherSummary,
                int weatherCode,
                double tempMin,
                double tempMax,
                double tempCurrent,
                int humidity,
                double windKmh,
                double precipMm,
                long weatherUpdatedMs,
                int sensorSteps,
                int manualSteps,
                String stepSource,
                long stepsUpdatedMs) {
            this(day, weatherCity, weatherSummary, weatherCode, tempMin, tempMax, tempCurrent,
                    humidity, windKmh, precipMm, weatherUpdatedMs, sensorSteps, manualSteps,
                    stepSource, stepsUpdatedMs, -1, -1, -1, -1, -1, -1, "", 0L,
                    -1, -1, -1, -1.0, 0L);
        }

        DailyContext(
                String day,
                String weatherCity,
                String weatherSummary,
                int weatherCode,
                double tempMin,
                double tempMax,
                double tempCurrent,
                int humidity,
                double windKmh,
                double precipMm,
                long weatherUpdatedMs,
                int sensorSteps,
                int manualSteps,
                String stepSource,
                long stepsUpdatedMs,
                int sleepTotalMin,
                int sleepScore,
                int sleepDeepMin,
                int sleepLightMin,
                int sleepRemMin,
                int sleepAwakeMin,
                String sleepSource,
                long sleepUpdatedMs) {
            this(day, weatherCity, weatherSummary, weatherCode, tempMin, tempMax, tempCurrent,
                    humidity, windKmh, precipMm, weatherUpdatedMs, sensorSteps, manualSteps,
                    stepSource, stepsUpdatedMs, sleepTotalMin, sleepScore, sleepDeepMin,
                    sleepLightMin, sleepRemMin, sleepAwakeMin, sleepSource, sleepUpdatedMs,
                    -1, -1, -1, -1.0, 0L);
        }

        DailyContext(
                String day,
                String weatherCity,
                String weatherSummary,
                int weatherCode,
                double tempMin,
                double tempMax,
                double tempCurrent,
                int humidity,
                double windKmh,
                double precipMm,
                long weatherUpdatedMs,
                int sensorSteps,
                int manualSteps,
                String stepSource,
                long stepsUpdatedMs,
                int sleepTotalMin,
                int sleepScore,
                int sleepDeepMin,
                int sleepLightMin,
                int sleepRemMin,
                int sleepAwakeMin,
                String sleepSource,
                long sleepUpdatedMs,
                int heartRateBpm,
                int spo2Percent,
                int caloriesKcal,
                double distanceKm,
                long healthUpdatedMs) {
            this.day = day == null ? "" : day;
            this.weatherCity = weatherCity == null ? "" : weatherCity;
            this.weatherSummary = weatherSummary == null ? "" : weatherSummary;
            this.weatherCode = weatherCode;
            this.tempMin = tempMin;
            this.tempMax = tempMax;
            this.tempCurrent = tempCurrent;
            this.humidity = humidity;
            this.windKmh = windKmh;
            this.precipMm = precipMm;
            this.weatherUpdatedMs = weatherUpdatedMs;
            this.sensorSteps = sensorSteps;
            this.manualSteps = manualSteps;
            this.stepSource = stepSource == null ? "" : stepSource;
            this.stepsUpdatedMs = stepsUpdatedMs;
            this.sleepTotalMin = sleepTotalMin;
            this.sleepScore = sleepScore;
            this.sleepDeepMin = sleepDeepMin;
            this.sleepLightMin = sleepLightMin;
            this.sleepRemMin = sleepRemMin;
            this.sleepAwakeMin = sleepAwakeMin;
            this.sleepSource = sleepSource == null ? "" : sleepSource;
            this.sleepUpdatedMs = sleepUpdatedMs;
            this.heartRateBpm = heartRateBpm;
            this.spo2Percent = spo2Percent;
            this.caloriesKcal = caloriesKcal;
            this.distanceKm = distanceKm;
            this.healthUpdatedMs = healthUpdatedMs;
        }

        boolean hasWeather() {
            return !weatherSummary.trim().isEmpty() || tempMin > -200.0 || tempMax > -200.0;
        }

        int effectiveSteps() {
            if (manualSteps >= 0) return manualSteps;
            if (sensorSteps >= 0) return sensorSteps;
            return -1;
        }

        String effectiveStepSourceLabel() {
            if (manualSteps >= 0) {
                if (STEP_SRC_WATCH_NOTIF.equals(stepSource)) return "手表通知";
                if (STEP_SRC_WATCH.equals(stepSource)) return "手表截图";
                return "手动录入";
            }
            if (sensorSteps >= 0) {
                return "手机计步";
            }
            return "";
        }

        boolean hasSleep() {
            return sleepTotalMin >= 0;
        }

        String effectiveSleepSourceLabel() {
            if (sleepTotalMin < 0) return "";
            if (SLEEP_SRC_WATCH_NOTIF.equals(sleepSource)) return "手表通知";
            if (SLEEP_SRC_WATCH_SCREENSHOT.equals(sleepSource)) return "手表截图";
            if (SLEEP_SRC_MANUAL.equals(sleepSource)) return "手动录入";
            return "";
        }

        boolean hasVitals() {
            return heartRateBpm > 0 || spo2Percent > 0 || caloriesKcal > 0 || distanceKm > 0.0;
        }

        boolean hasAnyHealth() {
            return effectiveSteps() >= 0 || hasSleep() || hasVitals();
        }
    }

    static final class HealthRecord {
        static final String SRC_WATCH_NOTIF = "watch-notif";
        static final String SRC_WATCH_SCREENSHOT = "watch-screenshot";
        static final String SRC_MANUAL = "manual";

        final String id;
        final String day;
        final long atMs;
        final String category;
        final String source;
        final String pkg;
        final String title;
        final String summary;
        final String rawText;
        final String dedupKey;
        final long createdAtMs;

        HealthRecord(
                String id,
                String day,
                long atMs,
                String category,
                String source,
                String pkg,
                String title,
                String summary,
                String rawText,
                String dedupKey,
                long createdAtMs) {
            this.id = id == null ? "" : id;
            this.day = day == null ? "" : day;
            this.atMs = atMs;
            this.category = HealthNotificationParser.normalizeCategory(category);
            this.source = source == null ? SRC_MANUAL : source;
            this.pkg = pkg == null ? "" : pkg;
            this.title = title == null ? "" : title;
            this.summary = summary == null ? "" : summary;
            this.rawText = rawText == null ? "" : rawText;
            this.dedupKey = dedupKey == null ? "" : dedupKey;
            this.createdAtMs = createdAtMs;
        }

        static String sourceLabel(String src) {
            if (SRC_WATCH_NOTIF.equals(src)) return "健康通知";
            if (SRC_WATCH_SCREENSHOT.equals(src)) return "截图识别";
            return "手动记录";
        }
    }

    private static final int DB_VERSION = 10;
    private static final int MAX_QUEUE_ROWS = 30000;
    private static final long RETENTION_MS = 30L * 24L * 3600L * 1000L;
    private static EventQueue instance;

    static synchronized EventQueue get(Context context) {
        if (instance == null) instance = new EventQueue(context.getApplicationContext());
        return instance;
    }

    private final Context appCtx;

    private EventQueue(Context context) {
        super(context, "notification_events.db", null, DB_VERSION);
        this.appCtx = context.getApplicationContext();
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE events ("
                + "id TEXT PRIMARY KEY, "
                + "at_ms INTEGER NOT NULL, "
                + "day TEXT NOT NULL, "
                + "source TEXT NOT NULL, "
                + "pkg TEXT NOT NULL, "
                + "title TEXT NOT NULL, "
                + "sender TEXT NOT NULL, "
                + "direction TEXT NOT NULL, "
                + "body TEXT NOT NULL)");
        createSupportTables(db);
    }

    private static void createSupportTables(SQLiteDatabase db) {
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_events_day_source ON events(day, source, at_ms)");
        db.execSQL("CREATE TABLE IF NOT EXISTS daily_exports ("
                + "day TEXT PRIMARY KEY, "
                + "fingerprint TEXT NOT NULL, "
                + "mode TEXT NOT NULL, "
                + "markdown TEXT NOT NULL, "
                + "exported_at_ms INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS seen_packages ("
                + "pkg TEXT PRIMARY KEY, "
                + "last_ts INTEGER NOT NULL, "
                + "sample_title TEXT NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS meal_records ("
                + "id TEXT PRIMARY KEY, "
                + "day TEXT NOT NULL, "
                + "at_ms INTEGER NOT NULL, "
                + "meal_type TEXT NOT NULL, "
                + "summary TEXT NOT NULL, "
                + "note TEXT NOT NULL DEFAULT '', "
                + "model TEXT NOT NULL DEFAULT '', "
                + "created_at_ms INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_meal_day ON meal_records(day, at_ms)");
        db.execSQL("CREATE TABLE IF NOT EXISTS photo_notes ("
                + "id TEXT PRIMARY KEY, "
                + "day TEXT NOT NULL, "
                + "at_ms INTEGER NOT NULL, "
                + "category TEXT NOT NULL, "
                + "title TEXT NOT NULL, "
                + "summary TEXT NOT NULL, "
                + "details TEXT NOT NULL DEFAULT '', "
                + "note TEXT NOT NULL DEFAULT '', "
                + "model TEXT NOT NULL DEFAULT '', "
                + "created_at_ms INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_photo_notes_day ON photo_notes(day, at_ms)");
        db.execSQL("CREATE TABLE IF NOT EXISTS todo_items ("
                + "id TEXT PRIMARY KEY, "
                + "scope TEXT NOT NULL, "
                + "target_key TEXT NOT NULL, "
                + "title TEXT NOT NULL, "
                + "norm_title TEXT NOT NULL, "
                + "note TEXT NOT NULL DEFAULT '', "
                + "status TEXT NOT NULL, "
                + "origin TEXT NOT NULL, "
                + "source_days TEXT NOT NULL DEFAULT '', "
                + "created_at_ms INTEGER NOT NULL, "
                + "updated_at_ms INTEGER NOT NULL, "
                + "completed_at_ms INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_todo_scope_target ON todo_items(scope, target_key, status, created_at_ms)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_todo_status_updated ON todo_items(status, updated_at_ms)");
        db.execSQL("CREATE TABLE IF NOT EXISTS daily_summaries ("
                + "day TEXT PRIMARY KEY, "
                + "source_fingerprint TEXT NOT NULL, "
                + "engine TEXT NOT NULL, "
                + "markdown TEXT NOT NULL, "
                + "generated_at_ms INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS daily_context ("
                + "day TEXT PRIMARY KEY, "
                + "weather_city TEXT NOT NULL DEFAULT '', "
                + "weather_summary TEXT NOT NULL DEFAULT '', "
                + "weather_code INTEGER NOT NULL DEFAULT -1, "
                + "temp_min REAL NOT NULL DEFAULT -999, "
                + "temp_max REAL NOT NULL DEFAULT -999, "
                + "temp_current REAL NOT NULL DEFAULT -999, "
                + "humidity INTEGER NOT NULL DEFAULT -1, "
                + "wind_kmh REAL NOT NULL DEFAULT -1, "
                + "precip_mm REAL NOT NULL DEFAULT 0, "
                + "weather_updated_ms INTEGER NOT NULL DEFAULT 0, "
                + "sensor_steps INTEGER NOT NULL DEFAULT -1, "
                + "manual_steps INTEGER NOT NULL DEFAULT -1, "
                + "step_source TEXT NOT NULL DEFAULT '', "
                + "steps_updated_ms INTEGER NOT NULL DEFAULT 0, "
                + "sleep_total_min INTEGER NOT NULL DEFAULT -1, "
                + "sleep_score INTEGER NOT NULL DEFAULT -1, "
                + "sleep_deep_min INTEGER NOT NULL DEFAULT -1, "
                + "sleep_light_min INTEGER NOT NULL DEFAULT -1, "
                + "sleep_rem_min INTEGER NOT NULL DEFAULT -1, "
                + "sleep_awake_min INTEGER NOT NULL DEFAULT -1, "
                + "sleep_source TEXT NOT NULL DEFAULT '', "
                + "sleep_updated_ms INTEGER NOT NULL DEFAULT 0, "
                + "heart_rate_bpm INTEGER NOT NULL DEFAULT -1, "
                + "spo2_percent INTEGER NOT NULL DEFAULT -1, "
                + "calories_kcal INTEGER NOT NULL DEFAULT -1, "
                + "distance_km REAL NOT NULL DEFAULT -1, "
                + "health_updated_ms INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE IF NOT EXISTS health_records ("
                + "id TEXT PRIMARY KEY, "
                + "day TEXT NOT NULL, "
                + "at_ms INTEGER NOT NULL, "
                + "category TEXT NOT NULL, "
                + "source TEXT NOT NULL, "
                + "pkg TEXT NOT NULL DEFAULT '', "
                + "title TEXT NOT NULL DEFAULT '', "
                + "summary TEXT NOT NULL, "
                + "raw_text TEXT NOT NULL DEFAULT '', "
                + "dedup_key TEXT NOT NULL DEFAULT '', "
                + "created_at_ms INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_health_day ON health_records(day, at_ms)");
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_health_dedup ON health_records(day, dedup_key)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE events ADD COLUMN day TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE events ADD COLUMN source TEXT NOT NULL DEFAULT 'wechat'");
            db.execSQL("ALTER TABLE events ADD COLUMN pkg TEXT NOT NULL DEFAULT 'com.tencent.mm'");
            try (Cursor c = db.rawQuery("SELECT id, at_ms FROM events WHERE day=''", null)) {
                while (c.moveToNext()) {
                    String id = c.getString(0);
                    long atMs = c.getLong(1);
                    String day = SyncScheduler.formatDay(atMs, SyncScheduler.BJ_TZ);
                    db.execSQL("UPDATE events SET day=? WHERE id=?", new Object[]{day, id});
                }
            }
            createSupportTables(db);
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE events ADD COLUMN sender TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE events ADD COLUMN direction TEXT NOT NULL DEFAULT 'in'");
            db.delete("events", "source=?", new String[]{"sms"});
        }
        if (oldVersion < 4) {
            createSupportTables(db);
        }
        if (oldVersion < 5) {
            createSupportTables(db);
        }
        if (oldVersion < 6) {
            createSupportTables(db);
        }
        if (oldVersion < 7) {
            addColumnIfMissing(db, "daily_context", "sleep_total_min", "INTEGER NOT NULL DEFAULT -1");
            addColumnIfMissing(db, "daily_context", "sleep_score", "INTEGER NOT NULL DEFAULT -1");
            addColumnIfMissing(db, "daily_context", "sleep_deep_min", "INTEGER NOT NULL DEFAULT -1");
            addColumnIfMissing(db, "daily_context", "sleep_light_min", "INTEGER NOT NULL DEFAULT -1");
            addColumnIfMissing(db, "daily_context", "sleep_rem_min", "INTEGER NOT NULL DEFAULT -1");
            addColumnIfMissing(db, "daily_context", "sleep_awake_min", "INTEGER NOT NULL DEFAULT -1");
            addColumnIfMissing(db, "daily_context", "sleep_source", "TEXT NOT NULL DEFAULT ''");
            addColumnIfMissing(db, "daily_context", "sleep_updated_ms", "INTEGER NOT NULL DEFAULT 0");
        }
        if (oldVersion < 8) {
            createSupportTables(db);
            addColumnIfMissing(db, "daily_context", "heart_rate_bpm", "INTEGER NOT NULL DEFAULT -1");
            addColumnIfMissing(db, "daily_context", "spo2_percent", "INTEGER NOT NULL DEFAULT -1");
            addColumnIfMissing(db, "daily_context", "calories_kcal", "INTEGER NOT NULL DEFAULT -1");
            addColumnIfMissing(db, "daily_context", "distance_km", "REAL NOT NULL DEFAULT -1");
            addColumnIfMissing(db, "daily_context", "health_updated_ms", "INTEGER NOT NULL DEFAULT 0");
        }
        if (oldVersion < 10) {
            repairMisclassifiedHealthStepRecords(db);
        }
    }

    private static void repairMisclassifiedHealthStepRecords(SQLiteDatabase db) {
        Map<String, String[]> keptOngoingByDay = new LinkedHashMap<String, String[]>();
        Map<String, Integer> maxStepsByDay = new LinkedHashMap<String, Integer>();
        Set<String> touchedDays = new LinkedHashSet<String>();
        List<String> deleteIds = new ArrayList<String>();
        List<String[]> singleRowUpdates = new ArrayList<String[]>();

        try (Cursor c = db.rawQuery(
                "SELECT id, day, category, title, summary, raw_text, dedup_key "
                        + "FROM health_records WHERE source=? AND raw_text<>'' "
                        + "ORDER BY day ASC, at_ms DESC, created_at_ms DESC",
                new String[]{HealthRecord.SRC_WATCH_NOTIF})) {
            while (c.moveToNext()) {
                String id = c.getString(0);
                String day = c.getString(1);
                String oldCat = c.getString(2);
                String title = c.getString(3);
                String oldSummary = c.getString(4);
                String rawText = c.getString(5);
                String dedupKey = c.getString(6);
                if (day == null || day.isEmpty() || rawText == null || rawText.isEmpty()) {
                    continue;
                }
                touchedDays.add(day);
                String safeTitle = title == null ? "" : title;
                String body;
                if (!safeTitle.isEmpty() && rawText.startsWith(safeTitle + " ")) {
                    body = rawText.substring(safeTitle.length() + 1);
                } else if (rawText.equals(safeTitle)) {
                    body = "";
                } else {
                    body = rawText;
                }
                boolean wasOngoing = "ongoing-steps".equals(dedupKey);
                HealthNotificationParser.ParsedHealth reParsed =
                        HealthNotificationParser.parse(safeTitle, body, wasOngoing);
                if (!reParsed.relevant) {
                    deleteIds.add(id);
                    continue;
                }
                if (reParsed.hasSteps()) {
                    Integer prev = maxStepsByDay.get(day);
                    if (prev == null || reParsed.steps > prev) {
                        maxStepsByDay.put(day, reParsed.steps);
                    }
                }
                if (reParsed.isOngoingStepsOnly) {
                    if (!keptOngoingByDay.containsKey(day)) {
                        keptOngoingByDay.put(day, new String[]{id, reParsed.category, reParsed.summary});
                    } else {
                        deleteIds.add(id);
                    }
                } else if (!reParsed.category.equals(oldCat) || !reParsed.summary.equals(oldSummary)) {
                    singleRowUpdates.add(new String[]{id, reParsed.category, reParsed.summary});
                }
            }
        } catch (Exception ignored) {
            return;
        }

        try {
            for (String delId : deleteIds) {
                db.delete("health_records", "id=?", new String[]{delId});
            }
            for (Map.Entry<String, String[]> entry : keptOngoingByDay.entrySet()) {
                String dayKey = entry.getKey();
                String[] upd = entry.getValue();
                db.delete("health_records", "day=? AND dedup_key=? AND id<>?",
                        new String[]{dayKey, "ongoing-steps", upd[0]});
                ContentValues cv = new ContentValues();
                cv.put("category", upd[1]);
                cv.put("summary", upd[2]);
                cv.put("dedup_key", "ongoing-steps");
                db.update("health_records", cv, "id=?", new String[]{upd[0]});
            }
            for (String[] upd : singleRowUpdates) {
                ContentValues cv = new ContentValues();
                cv.put("category", upd[1]);
                cv.put("summary", upd[2]);
                db.update("health_records", cv, "id=?", new String[]{upd[0]});
            }
            for (String day : touchedDays) {
                Integer repairedSteps = maxStepsByDay.get(day);
                ContentValues cv = new ContentValues();
                if (repairedSteps != null && repairedSteps > 0) {
                    cv.put("manual_steps", repairedSteps);
                } else {
                    cv.put("manual_steps", -1);
                    cv.put("step_source", DailyContext.STEP_SRC_SENSOR);
                }
                db.update("daily_context", cv, "day=? AND step_source=?",
                        new String[]{day, DailyContext.STEP_SRC_WATCH_NOTIF});
            }
        } catch (Exception ignored) {
        }
    }

    private static void addColumnIfMissing(
            SQLiteDatabase db, String table, String column, String definition) {
        boolean exists = false;
        try (Cursor c = db.rawQuery("PRAGMA table_info(" + table + ")", null)) {
            while (c.moveToNext()) {
                if (column.equalsIgnoreCase(c.getString(1))) {
                    exists = true;
                    break;
                }
            }
        } catch (Exception ignored) {
        }
        if (!exists) {
            db.execSQL("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
        }
    }

    private static String sha256Hex(String input) {
        try {
            byte[] dig = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            char[] hexDigits = "0123456789abcdef".toCharArray();
            char[] out = new char[dig.length * 2];
            for (int i = 0; i < dig.length; i++) {
                int v = dig[i] & 0xFF;
                out[2 * i] = hexDigits[v >>> 4];
                out[2 * i + 1] = hexDigits[v & 15];
            }
            return new String(out);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    boolean addEvent(
            String key,
            long timestamp,
            String source,
            String pkg,
            String title,
            String sender,
            String direction,
            String body) {
        String safeKey = key == null ? "" : key;
        String safeSource = source == null ? SourceCatalog.SRC_WECHAT : source;
        String safePkg = pkg == null ? "" : pkg;
        String safeTitle = title == null ? "" : title;
        String safeSender = sender == null ? "" : sender;
        String safeDir = "out".equals(direction) ? "out" : "in";
        String safeBody = body == null ? "" : body;
        String day = SyncScheduler.formatDay(timestamp, SyncScheduler.BJ_TZ);

        JSONArray parts = new JSONArray()
                .put(safeSource)
                .put(safeDir)
                .put(safeKey)
                .put(timestamp)
                .put(safeTitle)
                .put(safeSender)
                .put(safeBody);
        String id = sha256Hex(parts.toString());

        ContentValues row = new ContentValues();
        row.put("id", id);
        row.put("at_ms", timestamp);
        row.put("day", day);
        row.put("source", safeSource);
        row.put("pkg", safePkg);
        row.put("title", safeTitle);
        row.put("sender", safeSender);
        row.put("direction", safeDir);
        row.put("body", safeBody);

        SQLiteDatabase db = getWritableDatabase();
        long inserted = db.insertWithOnConflict("events", null, row, SQLiteDatabase.CONFLICT_IGNORE);
        if (inserted != -1L) {
            long cutoffMs = System.currentTimeMillis() - RETENTION_MS;
            db.delete("events", "at_ms < ?", new String[]{String.valueOf(cutoffMs)});
            db.execSQL("DELETE FROM events WHERE id IN ("
                    + "SELECT id FROM events ORDER BY at_ms DESC, id DESC LIMIT -1 OFFSET " + MAX_QUEUE_ROWS
                    + ")");
            return true;
        }
        return false;
    }

    void recordSeenPackage(String pkg, long ts, String sampleTitle) {
        if (pkg == null || pkg.trim().isEmpty()) return;
        ContentValues row = new ContentValues();
        row.put("pkg", pkg.trim());
        row.put("last_ts", ts);
        row.put("sample_title", sampleTitle == null ? "" : sampleTitle);
        SQLiteDatabase db = getWritableDatabase();
        db.insertWithOnConflict("seen_packages", null, row, SQLiteDatabase.CONFLICT_REPLACE);
        db.execSQL("DELETE FROM seen_packages WHERE pkg NOT IN ("
                + "SELECT pkg FROM seen_packages ORDER BY last_ts DESC LIMIT 30)");
    }

    List<SeenPkg> recentSeenPackages() {
        List<SeenPkg> result = new ArrayList<SeenPkg>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT pkg, last_ts, sample_title FROM seen_packages ORDER BY last_ts DESC LIMIT 30", null)) {
            while (c.moveToNext()) {
                result.add(new SeenPkg(c.getString(0), c.getLong(1), c.getString(2)));
            }
        }
        return result;
    }

    long latestSeenPackageTs() {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT MAX(last_ts) FROM seen_packages", null)) {
            if (c.moveToFirst() && !c.isNull(0)) {
                return c.getLong(0);
            }
        } catch (Exception ignored) {
        }
        return 0L;
    }

    private List<DigestFormatter.Item> queryDayEvents(
            String day, List<String> sources, boolean desc, int limit) {
        List<DigestFormatter.Item> result = new ArrayList<DigestFormatter.Item>();
        if (day == null || day.isEmpty() || sources == null || sources.isEmpty()) {
            return result;
        }
        StringBuilder placeholders = new StringBuilder();
        String[] args = new String[sources.size() + 1];
        args[0] = day;
        for (int i = 0; i < sources.size(); i++) {
            if (i > 0) placeholders.append(',');
            placeholders.append('?');
            args[i + 1] = sources.get(i);
        }
        String order = desc ? "ORDER BY at_ms DESC, id DESC" : "ORDER BY at_ms ASC, id ASC";
        String limitSql = limit > 0 ? (" LIMIT " + limit) : "";
        String sql = "SELECT at_ms, source, title, sender, direction, body FROM events "
                + "WHERE day=? AND source IN (" + placeholders + ") " + order + limitSql;
        try (Cursor c = getReadableDatabase().rawQuery(sql, args)) {
            while (c.moveToNext()) {
                result.add(new DigestFormatter.Item(
                        c.getLong(0), c.getString(1), c.getString(2),
                        c.getString(3), c.getString(4), c.getString(5)));
            }
        }
        return result;
    }

    List<DigestFormatter.Item> eventsForDay(String day, List<String> sources) {
        return queryDayEvents(day, sources, false, 0);
    }

    List<DigestFormatter.Item> recentEventsForDay(String day, List<String> sources, int limit) {
        return queryDayEvents(day, sources, true, limit);
    }

    int countBySourceForDay(String day, String source) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT count(*) FROM events WHERE day=? AND source=?",
                new String[]{day, source})) {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    int totalCount() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT count(*) FROM events", null)) {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    ExportRecord getExport(String day) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT day, fingerprint, mode, markdown, exported_at_ms FROM daily_exports WHERE day=?",
                new String[]{day})) {
            if (c.moveToFirst()) {
                return new ExportRecord(
                        c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4));
            }
        }
        return null;
    }

    ExportRecord latestExport() {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT day, fingerprint, mode, markdown, exported_at_ms "
                        + "FROM daily_exports ORDER BY exported_at_ms DESC LIMIT 1",
                null)) {
            if (c.moveToFirst()) {
                return new ExportRecord(
                        c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4));
            }
        }
        return null;
    }

    List<ExportRecord> exportsInRange(String startDay, String endDay) {
        List<ExportRecord> list = new ArrayList<ExportRecord>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT day, fingerprint, mode, markdown, exported_at_ms FROM daily_exports "
                        + "WHERE day >= ? AND day <= ? ORDER BY day ASC",
                new String[]{startDay, endDay})) {
            while (c.moveToNext()) {
                list.add(new ExportRecord(
                        c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4)));
            }
        }
        return list;
    }

    void saveExport(String day, String fingerprint, String mode, String markdown) {
        ContentValues row = new ContentValues();
        row.put("day", day);
        row.put("fingerprint", fingerprint);
        row.put("mode", mode);
        row.put("markdown", markdown);
        row.put("exported_at_ms", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict(
                "daily_exports", null, row, SQLiteDatabase.CONFLICT_REPLACE);
    }

    // --- Meal Records ---

    MealRecord addMeal(
            String day, long atMs, String mealType, String summary, String note, String model) {
        String id = UUID.randomUUID().toString();
        String safeType = MealRecord.normalizeMealType(mealType);
        String safeSummary = summary == null ? "" : summary.trim();
        String safeNote = note == null ? "" : note.trim();
        String safeModel = model == null ? "" : model.trim();
        long now = System.currentTimeMillis();

        ContentValues row = new ContentValues();
        row.put("id", id);
        row.put("day", day);
        row.put("at_ms", atMs);
        row.put("meal_type", safeType);
        row.put("summary", safeSummary);
        row.put("note", safeNote);
        row.put("model", safeModel);
        row.put("created_at_ms", now);
        getWritableDatabase().insertOrThrow("meal_records", null, row);
        return new MealRecord(id, day, atMs, safeType, safeSummary, safeNote, safeModel, now);
    }

    void updateMeal(String id, String mealType, String summary, String note) {
        ContentValues cv = new ContentValues();
        cv.put("meal_type", MealRecord.normalizeMealType(mealType));
        cv.put("summary", summary == null ? "" : summary.trim());
        cv.put("note", note == null ? "" : note.trim());
        getWritableDatabase().update("meal_records", cv, "id=?", new String[]{id});
    }

    void deleteMeal(String id) {
        getWritableDatabase().delete("meal_records", "id=?", new String[]{id});
    }

    List<MealRecord> mealsForDay(String day) {
        List<MealRecord> result = new ArrayList<MealRecord>();
        if (day == null || day.isEmpty()) return result;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, day, at_ms, meal_type, summary, note, model, created_at_ms "
                        + "FROM meal_records WHERE day=? ORDER BY at_ms ASC, created_at_ms ASC",
                new String[]{day})) {
            while (c.moveToNext()) {
                result.add(new MealRecord(
                        c.getString(0), c.getString(1), c.getLong(2), c.getString(3),
                        c.getString(4), c.getString(5), c.getString(6), c.getLong(7)));
            }
        }
        return result;
    }

    int countMealsForDay(String day) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT count(*) FROM meal_records WHERE day=?", new String[]{day})) {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    int totalMealCount() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT count(*) FROM meal_records", null)) {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    // --- Photo Notes ---

    PhotoNoteRecord addPhotoNote(
            String day,
            long atMs,
            String category,
            String title,
            String summary,
            String details,
            String note,
            String model) {
        String id = UUID.randomUUID().toString();
        String safeCat = PhotoNoteRecord.normalizeCategory(category);
        String safeTitle = title == null ? "" : title.trim();
        String safeSummary = summary == null ? "" : summary.trim();
        String safeDetails = details == null ? "" : details.trim();
        String safeNote = note == null ? "" : note.trim();
        String safeModel = model == null ? "" : model.trim();
        long now = System.currentTimeMillis();

        ContentValues row = new ContentValues();
        row.put("id", id);
        row.put("day", day);
        row.put("at_ms", atMs);
        row.put("category", safeCat);
        row.put("title", safeTitle);
        row.put("summary", safeSummary);
        row.put("details", safeDetails);
        row.put("note", safeNote);
        row.put("model", safeModel);
        row.put("created_at_ms", now);
        getWritableDatabase().insertOrThrow("photo_notes", null, row);
        return new PhotoNoteRecord(
                id, day, atMs, safeCat, safeTitle, safeSummary, safeDetails, safeNote, safeModel, now);
    }

    void updatePhotoNote(
            String id, String category, String title, String summary, String details, String note) {
        ContentValues cv = new ContentValues();
        cv.put("category", PhotoNoteRecord.normalizeCategory(category));
        cv.put("title", title == null ? "" : title.trim());
        cv.put("summary", summary == null ? "" : summary.trim());
        cv.put("details", details == null ? "" : details.trim());
        cv.put("note", note == null ? "" : note.trim());
        getWritableDatabase().update("photo_notes", cv, "id=?", new String[]{id});
    }

    void deletePhotoNote(String id) {
        getWritableDatabase().delete("photo_notes", "id=?", new String[]{id});
    }

    List<PhotoNoteRecord> photoNotesForDay(String day) {
        List<PhotoNoteRecord> result = new ArrayList<PhotoNoteRecord>();
        if (day == null || day.isEmpty()) return result;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, day, at_ms, category, title, summary, details, note, model, created_at_ms "
                        + "FROM photo_notes WHERE day=? ORDER BY at_ms ASC, created_at_ms ASC",
                new String[]{day})) {
            while (c.moveToNext()) {
                result.add(new PhotoNoteRecord(
                        c.getString(0), c.getString(1), c.getLong(2), c.getString(3),
                        c.getString(4), c.getString(5), c.getString(6), c.getString(7),
                        c.getString(8), c.getLong(9)));
            }
        }
        return result;
    }

    int countPhotoNotesForDay(String day) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT count(*) FROM photo_notes WHERE day=?", new String[]{day})) {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    int totalPhotoNoteCount() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT count(*) FROM photo_notes", null)) {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    // --- Todo Items ---

    private static TodoItem readTodoRow(Cursor c) {
        return new TodoItem(
                c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                c.getString(4), c.getString(5), c.getString(6), c.getString(7),
                c.getString(8), c.getLong(9), c.getLong(10), c.getLong(11));
    }

    TodoItem addTodo(
            String scope,
            String targetKey,
            String title,
            String normTitle,
            String note,
            String origin,
            String sourceDays) {
        String id = UUID.randomUUID().toString();
        String safeScope = TodoItem.SCOPE_WEEKLY.equals(scope) ? TodoItem.SCOPE_WEEKLY : TodoItem.SCOPE_DAILY;
        String safeTitle = title == null ? "" : title.trim();
        String safeNorm = normTitle == null ? "" : normTitle;
        String safeNote = note == null ? "" : note.trim();
        String safeOrigin = TodoItem.ORIGIN_MANUAL.equals(origin) ? TodoItem.ORIGIN_MANUAL : TodoItem.ORIGIN_AI;
        String safeSrcDays = sourceDays == null ? "" : sourceDays.trim();
        long now = System.currentTimeMillis();

        ContentValues row = new ContentValues();
        row.put("id", id);
        row.put("scope", safeScope);
        row.put("target_key", targetKey);
        row.put("title", safeTitle);
        row.put("norm_title", safeNorm);
        row.put("note", safeNote);
        row.put("status", TodoItem.STATUS_OPEN);
        row.put("origin", safeOrigin);
        row.put("source_days", safeSrcDays);
        row.put("created_at_ms", now);
        row.put("updated_at_ms", now);
        row.put("completed_at_ms", 0L);
        getWritableDatabase().insertOrThrow("todo_items", null, row);
        return new TodoItem(
                id, safeScope, targetKey, safeTitle, safeNorm, safeNote,
                TodoItem.STATUS_OPEN, safeOrigin, safeSrcDays, now, now, 0L);
    }

    void updateTodo(String id, String title, String normTitle, String note) {
        ContentValues cv = new ContentValues();
        cv.put("title", title == null ? "" : title.trim());
        cv.put("norm_title", normTitle == null ? "" : normTitle);
        cv.put("note", note == null ? "" : note.trim());
        cv.put("updated_at_ms", System.currentTimeMillis());
        getWritableDatabase().update("todo_items", cv, "id=?", new String[]{id});
    }

    private String getTodoTitleById(String id) {
        if (id == null || id.trim().isEmpty()) return "";
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT title FROM todo_items WHERE id=? LIMIT 1",
                new String[]{id.trim()})) {
            if (c.moveToFirst()) {
                return c.getString(0) == null ? "" : c.getString(0).trim();
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    void setTodoStatus(String id, String status) {
        String safeStatus = TodoItem.normalizeStatus(status);
        long now = System.currentTimeMillis();
        ContentValues cv = new ContentValues();
        cv.put("status", safeStatus);
        cv.put("updated_at_ms", now);
        cv.put("completed_at_ms", TodoItem.STATUS_DONE.equals(safeStatus) ? now : 0L);
        getWritableDatabase().update("todo_items", cv, "id=?", new String[]{id});
        if (TodoItem.isClosed(safeStatus)) {
            String title = getTodoTitleById(id);
            if (!title.isEmpty()) {
                AppConfig.get(appCtx).addSuppressedTodo(title);
            }
        }
    }

    void deleteBySyncIdOrTitle(String id, String normTitle) {
        if (id != null && !id.trim().isEmpty()) {
            getWritableDatabase().delete("todo_items", "id=?", new String[]{id.trim()});
        }
        if (normTitle != null && !normTitle.trim().isEmpty()) {
            getWritableDatabase().delete("todo_items", "norm_title=?", new String[]{normTitle.trim()});
        }
    }

    void applyAutoDateAging(String todayYmd) {
        if (todayYmd == null || !todayYmd.matches("\\d{4}-\\d{2}-\\d{2}")) return;
        try {
            java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US);
            java.util.Date todayDt = sdf.parse(todayYmd);
            if (todayDt == null) return;
            long todayMs = todayDt.getTime();
            long now = System.currentTimeMillis();
            List<TodoItem> candidates = new ArrayList<TodoItem>();
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT id, scope, target_key, title, norm_title, note, status, origin, source_days, "
                            + "created_at_ms, updated_at_ms, completed_at_ms "
                            + "FROM todo_items WHERE status IN ('not_started', 'open', 'incomplete', 'in_progress', 'delayed', 'pending_confirm')",
                    null)) {
                while (c.moveToNext()) {
                    candidates.add(readTodoRow(c));
                }
            }
            for (TodoItem it : candidates) {
                if (it.targetKey == null || !it.targetKey.matches("\\d{4}-\\d{2}-\\d{2}")) continue;
                java.util.Date recDt = sdf.parse(it.targetKey);
                if (recDt == null) continue;
                long ageDays = (todayMs - recDt.getTime()) / 86_400_000L;
                long untouchedDays = Math.max(0L, (now - it.updatedAtMs) / 86_400_000L);
                boolean isManual = TodoItem.ORIGIN_MANUAL.equals(it.origin);
                String nextStatus = null;
                if (!isManual && ageDays >= 3L && untouchedDays >= 2L) {
                    // Auto-fade untouched stale auto-generated todos so they never require manual daily cleanup
                    nextStatus = TodoItem.STATUS_CLOSED_UNNECESSARY;
                } else if (ageDays >= 3L && (TodoItem.STATUS_NOT_STARTED.equals(it.status) || TodoItem.STATUS_INCOMPLETE.equals(it.status))) {
                    nextStatus = TodoItem.STATUS_DELAYED;
                } else if (ageDays >= 1L && ageDays < 3L && TodoItem.STATUS_NOT_STARTED.equals(it.status)) {
                    nextStatus = TodoItem.STATUS_INCOMPLETE;
                }
                if (nextStatus != null) {
                    ContentValues cv = new ContentValues();
                    cv.put("status", nextStatus);
                    if (TodoItem.STATUS_CLOSED_UNNECESSARY.equals(nextStatus)) {
                        cv.put("note", "逾 3 天未更新，自动归档免手动清理");
                    }
                    cv.put("updated_at_ms", now);
                    getWritableDatabase().update("todo_items", cv, "id=?", new String[]{it.id});
                }
            }
        } catch (Exception ignored) {
        }
    }

    void deleteTodoPermanent(String id) {
        String title = getTodoTitleById(id);
        if (!title.isEmpty()) {
            AppConfig.get(appCtx).addSuppressedTodo(title);
        }
        getWritableDatabase().delete("todo_items", "id=?", new String[]{id});
    }

    List<TodoItem> todosForScopeAndTarget(String scope, String targetKey) {
        List<TodoItem> result = new ArrayList<TodoItem>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, scope, target_key, title, norm_title, note, status, origin, source_days, "
                        + "created_at_ms, updated_at_ms, completed_at_ms "
                        + "FROM todo_items WHERE scope=? AND target_key=? "
                        + "ORDER BY updated_at_ms DESC",
                new String[]{scope, targetKey})) {
            while (c.moveToNext()) {
                result.add(readTodoRow(c));
            }
        }
        java.util.Collections.sort(result, new java.util.Comparator<TodoItem>() {
            @Override
            public int compare(TodoItem a, TodoItem b) {
                int oa = TodoItem.statusOrder(a.status);
                int ob = TodoItem.statusOrder(b.status);
                if (oa != ob) return oa - ob;
                return Long.compare(b.updatedAtMs, a.updatedAtMs);
            }
        });
        return result;
    }

    List<TodoItem> listAllActiveTodos() {
        List<TodoItem> result = new ArrayList<TodoItem>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, scope, target_key, title, norm_title, note, status, origin, source_days, "
                        + "created_at_ms, updated_at_ms, completed_at_ms "
                        + "FROM todo_items WHERE status IN ('not_started', 'open', 'incomplete', 'in_progress', 'delayed', 'pending_confirm') "
                        + "ORDER BY updated_at_ms DESC LIMIT 30",
                null)) {
            while (c.moveToNext()) {
                result.add(readTodoRow(c));
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    List<TodoItem> openTodosForScopeAndTarget(String scope, String targetKey) {
        List<TodoItem> result = new ArrayList<TodoItem>();
        for (TodoItem item : todosForScopeAndTarget(scope, targetKey)) {
            if (TodoItem.isActive(item.status)) {
                result.add(item);
            }
        }
        return result;
    }

    List<TodoItem> recentTodosByStatus(String status, long minUpdatedMs) {
        String canonical = TodoItem.normalizeStatus(status);
        List<TodoItem> result = new ArrayList<TodoItem>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, scope, target_key, title, norm_title, note, status, origin, source_days, "
                        + "created_at_ms, updated_at_ms, completed_at_ms "
                        + "FROM todo_items WHERE updated_at_ms >= ? "
                        + "ORDER BY updated_at_ms DESC",
                new String[]{String.valueOf(minUpdatedMs)})) {
            while (c.moveToNext()) {
                TodoItem it = readTodoRow(c);
                if (canonical.equals(it.status)) {
                    result.add(it);
                }
            }
        }
        return result;
    }

    List<TodoItem> listAllTodosForSync(long minUpdatedMs) {
        List<TodoItem> result = new ArrayList<TodoItem>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, scope, target_key, title, norm_title, note, status, origin, source_days, "
                        + "created_at_ms, updated_at_ms, completed_at_ms "
                        + "FROM todo_items WHERE updated_at_ms >= ? "
                        + "ORDER BY updated_at_ms DESC LIMIT 80",
                new String[]{String.valueOf(minUpdatedMs)})) {
            while (c.moveToNext()) {
                result.add(readTodoRow(c));
            }
        }
        java.util.Collections.sort(result, new java.util.Comparator<TodoItem>() {
            @Override
            public int compare(TodoItem a, TodoItem b) {
                int oa = TodoItem.statusOrder(a.status);
                int ob = TodoItem.statusOrder(b.status);
                if (oa != ob) return oa - ob;
                return Long.compare(b.updatedAtMs, a.updatedAtMs);
            }
        });
        return result;
    }

    void upsertSyncedTodo(
            String id,
            String targetDay,
            String title,
            String normTitle,
            String note,
            String status,
            String origin,
            String sourceDays,
            long updatedAtMs) {
        String safeTitle = title == null ? "" : title.trim();
        if (safeTitle.length() < 2) return;
        String safeNorm = (normTitle == null || normTitle.isEmpty())
                ? TodoPlanner.normalizeTitle(safeTitle) : normTitle;
        String safeStatus = TodoItem.normalizeStatus(status);
        String safeDay = (targetDay == null || targetDay.trim().isEmpty())
                ? SyncScheduler.todayDay(System.currentTimeMillis()) : targetDay.trim();
        String safeNote = note == null ? "" : note.trim();
        String safeOrigin = TodoItem.ORIGIN_MANUAL.equals(origin)
                ? TodoItem.ORIGIN_MANUAL
                : (TodoItem.ORIGIN_DESKTOP.equals(origin) ? TodoItem.ORIGIN_DESKTOP : TodoItem.ORIGIN_AI);
        String safeSrcDays = sourceDays == null ? "" : sourceDays.trim();
        long ts = updatedAtMs > 0L ? updatedAtMs : System.currentTimeMillis();

        TodoItem existing = null;
        if (id != null && !id.trim().isEmpty()) {
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT id, scope, target_key, title, norm_title, note, status, origin, source_days, "
                            + "created_at_ms, updated_at_ms, completed_at_ms "
                            + "FROM todo_items WHERE id=? LIMIT 1",
                    new String[]{id.trim()})) {
                if (c.moveToFirst()) existing = readTodoRow(c);
            }
        }
        if (existing == null && !safeNorm.isEmpty()) {
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT id, scope, target_key, title, norm_title, note, status, origin, source_days, "
                            + "created_at_ms, updated_at_ms, completed_at_ms "
                            + "FROM todo_items WHERE norm_title=? ORDER BY updated_at_ms DESC LIMIT 1",
                    new String[]{safeNorm})) {
                if (c.moveToFirst()) existing = readTodoRow(c);
            }
        }

        if (existing != null) {
            if (ts <= existing.updatedAtMs && safeStatus.equals(existing.status)) {
                return;
            }
            if (ts < existing.updatedAtMs) {
                return;
            }
            ContentValues cv = new ContentValues();
            cv.put("title", safeTitle);
            cv.put("norm_title", safeNorm);
            if (!safeNote.isEmpty()) cv.put("note", safeNote);
            cv.put("status", safeStatus);
            cv.put("updated_at_ms", ts);
            cv.put("completed_at_ms", TodoItem.isCompleted(safeStatus) ? ts : 0L);
            getWritableDatabase().update("todo_items", cv, "id=?", new String[]{existing.id});
            return;
        }

        String newId = (id != null && !id.trim().isEmpty()) ? id.trim() : UUID.randomUUID().toString();
        ContentValues row = new ContentValues();
        row.put("id", newId);
        row.put("scope", TodoItem.SCOPE_DAILY);
        row.put("target_key", safeDay);
        row.put("title", safeTitle);
        row.put("norm_title", safeNorm);
        row.put("note", safeNote);
        row.put("status", safeStatus);
        row.put("origin", safeOrigin);
        row.put("source_days", safeSrcDays);
        row.put("created_at_ms", ts);
        row.put("updated_at_ms", ts);
        row.put("completed_at_ms", TodoItem.isCompleted(safeStatus) ? ts : 0L);
        getWritableDatabase().insertWithOnConflict("todo_items", null, row, SQLiteDatabase.CONFLICT_REPLACE);
    }

    int countTodosForDay(String day, String statusFilterOrNull) {
        List<TodoItem> items = todosForScopeAndTarget(TodoItem.SCOPE_DAILY, day);
        int count = 0;
        if (statusFilterOrNull == null) {
            for (TodoItem it : items) {
                if (!TodoItem.isClosed(it.status)) count++;
            }
            return count;
        }
        String canonical = TodoItem.normalizeStatus(statusFilterOrNull);
        for (TodoItem it : items) {
            if (canonical.equals(it.status)) count++;
        }
        return count;
    }

    int totalTodoCount() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT count(*) FROM todo_items", null)) {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    // --- Daily Summaries & Context (Weather / Steps) ---

    DailySummaryRecord getDailySummary(String day) {
        if (day == null || day.isEmpty()) return null;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT day, source_fingerprint, engine, markdown, generated_at_ms "
                        + "FROM daily_summaries WHERE day=?",
                new String[]{day})) {
            if (c.moveToFirst()) {
                return new DailySummaryRecord(
                        c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4));
            }
        }
        return null;
    }

    void saveDailySummary(String day, String sourceFingerprint, String engine, String markdown) {
        if (day == null || day.isEmpty()) return;
        ContentValues row = new ContentValues();
        row.put("day", day);
        row.put("source_fingerprint", sourceFingerprint == null ? "" : sourceFingerprint);
        row.put("engine", engine == null ? "" : engine);
        row.put("markdown", markdown == null ? "" : markdown);
        row.put("generated_at_ms", System.currentTimeMillis());
        getWritableDatabase().replaceOrThrow("daily_summaries", null, row);
    }

    void clearManualDailySummary(String day) {
        getWritableDatabase().delete("daily_summaries", "day=? AND engine=?",
                new String[]{day, DailySummaryRecord.MANUAL_ENGINE});
    }

    DailyContext getDailyContext(String day) {
        if (day == null || day.isEmpty()) return null;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT day, weather_city, weather_summary, weather_code, temp_min, temp_max, "
                        + "temp_current, humidity, wind_kmh, precip_mm, weather_updated_ms, "
                        + "sensor_steps, manual_steps, step_source, steps_updated_ms, "
                        + "sleep_total_min, sleep_score, sleep_deep_min, sleep_light_min, "
                        + "sleep_rem_min, sleep_awake_min, sleep_source, sleep_updated_ms, "
                        + "heart_rate_bpm, spo2_percent, calories_kcal, distance_km, health_updated_ms "
                        + "FROM daily_context WHERE day=?",
                new String[]{day})) {
            if (c.moveToFirst()) {
                return new DailyContext(
                        c.getString(0),
                        c.getString(1),
                        c.getString(2),
                        c.getInt(3),
                        c.getDouble(4),
                        c.getDouble(5),
                        c.getDouble(6),
                        c.getInt(7),
                        c.getDouble(8),
                        c.getDouble(9),
                        c.getLong(10),
                        c.getInt(11),
                        c.getInt(12),
                        c.getString(13),
                        c.getLong(14),
                        c.getInt(15),
                        c.getInt(16),
                        c.getInt(17),
                        c.getInt(18),
                        c.getInt(19),
                        c.getInt(20),
                        c.getString(21),
                        c.getLong(22),
                        c.getInt(23),
                        c.getInt(24),
                        c.getInt(25),
                        c.getDouble(26),
                        c.getLong(27));
            }
        }
        return null;
    }

    private void ensureDailyContextRow(SQLiteDatabase db, String day) {
        ContentValues init = new ContentValues();
        init.put("day", day);
        db.insertWithOnConflict("daily_context", null, init, SQLiteDatabase.CONFLICT_IGNORE);
    }

    void saveDailyWeather(String day, WeatherClient.WeatherSnapshot snap) {
        if (day == null || day.isEmpty() || snap == null) return;
        SQLiteDatabase db = getWritableDatabase();
        ensureDailyContextRow(db, day);
        ContentValues cv = new ContentValues();
        cv.put("weather_city", snap.city);
        cv.put("weather_summary", WeatherClient.formatWeatherSummary(snap));
        cv.put("weather_code", snap.weatherCode);
        cv.put("temp_min", snap.tempMin);
        cv.put("temp_max", snap.tempMax);
        cv.put("temp_current", snap.tempCurrent);
        cv.put("humidity", snap.humidity);
        cv.put("wind_kmh", snap.windKmh);
        cv.put("precip_mm", snap.precipMm);
        cv.put("weather_updated_ms", snap.fetchedAtMs);
        db.update("daily_context", cv, "day=?", new String[]{day});
    }

    void saveDailySensorSteps(String day, int steps) {
        if (day == null || day.isEmpty() || steps < 0) return;
        SQLiteDatabase db = getWritableDatabase();
        ensureDailyContextRow(db, day);
        ContentValues cv = new ContentValues();
        cv.put("sensor_steps", steps);
        cv.put("steps_updated_ms", System.currentTimeMillis());
        db.update("daily_context", cv, "day=?", new String[]{day});
    }

    void saveDailyManualSteps(String day, int manualStepsOrNegativeToClear, String source) {
        if (day == null || day.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        ensureDailyContextRow(db, day);
        ContentValues cv = new ContentValues();
        if (manualStepsOrNegativeToClear < 0) {
            cv.put("manual_steps", -1);
            cv.put("step_source", DailyContext.STEP_SRC_SENSOR);
        } else {
            cv.put("manual_steps", manualStepsOrNegativeToClear);
            String src = (source == null || source.trim().isEmpty())
                    ? DailyContext.STEP_SRC_MANUAL : source.trim();
            cv.put("step_source", src);
        }
        cv.put("steps_updated_ms", System.currentTimeMillis());
        db.update("daily_context", cv, "day=?", new String[]{day});
    }

    void saveDailySleep(
            String day,
            int totalMinutes,
            int score,
            int deepMinutes,
            int lightMinutes,
            int remMinutes,
            int awakeMinutes,
            String source) {
        if (day == null || day.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        ensureDailyContextRow(db, day);
        ContentValues cv = new ContentValues();
        if (totalMinutes < 0) {
            cv.put("sleep_total_min", -1);
            cv.put("sleep_score", -1);
            cv.put("sleep_deep_min", -1);
            cv.put("sleep_light_min", -1);
            cv.put("sleep_rem_min", -1);
            cv.put("sleep_awake_min", -1);
            cv.put("sleep_source", "");
        } else {
            cv.put("sleep_total_min", totalMinutes);
            cv.put("sleep_score", score >= 0 ? score : -1);
            cv.put("sleep_deep_min", deepMinutes >= 0 ? deepMinutes : -1);
            cv.put("sleep_light_min", lightMinutes >= 0 ? lightMinutes : -1);
            cv.put("sleep_rem_min", remMinutes >= 0 ? remMinutes : -1);
            cv.put("sleep_awake_min", awakeMinutes >= 0 ? awakeMinutes : -1);
            String src = (source == null || source.trim().isEmpty())
                    ? DailyContext.SLEEP_SRC_WATCH_SCREENSHOT : source.trim();
            cv.put("sleep_source", src);
        }
        cv.put("sleep_updated_ms", System.currentTimeMillis());
        db.update("daily_context", cv, "day=?", new String[]{day});
    }

    // --- Health Vitals & Records ---

    void saveDailyVitals(
            String day,
            int heartRateBpm,
            int spo2Percent,
            int caloriesKcal,
            double distanceKm,
            boolean overwriteEmpty) {
        if (day == null || day.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        ensureDailyContextRow(db, day);
        ContentValues cv = new ContentValues();
        if (overwriteEmpty || heartRateBpm > 0) {
            cv.put("heart_rate_bpm", heartRateBpm > 0 ? heartRateBpm : -1);
        }
        if (overwriteEmpty || spo2Percent > 0) {
            cv.put("spo2_percent", spo2Percent > 0 ? spo2Percent : -1);
        }
        if (overwriteEmpty || caloriesKcal > 0) {
            cv.put("calories_kcal", caloriesKcal > 0 ? caloriesKcal : -1);
        }
        if (overwriteEmpty || distanceKm > 0.0) {
            cv.put("distance_km", distanceKm > 0.0 ? distanceKm : -1.0);
        }
        if (cv.size() == 0) return;
        cv.put("health_updated_ms", System.currentTimeMillis());
        db.update("daily_context", cv, "day=?", new String[]{day});
    }

    boolean applyParsedHealthNotification(
            String day,
            long atMs,
            String pkg,
            HealthNotificationParser.ParsedHealth parsed,
            boolean isOngoing) {
        if (day == null || day.isEmpty() || parsed == null || !parsed.relevant) {
            return false;
        }
        DailyContext existingCtx = getDailyContext(day);
        boolean ctxUpdated = false;

        if (parsed.hasSteps()) {
            boolean replacingPollutedGoal = existingCtx != null
                    && DailyContext.STEP_SRC_WATCH_NOTIF.equals(existingCtx.stepSource)
                    && parsed.isOngoingStepsOnly
                    && parsed.stepTarget > 0
                    && existingCtx.manualSteps == parsed.stepTarget
                    && parsed.steps < parsed.stepTarget;
            boolean allowStepWrite = existingCtx == null
                    || existingCtx.manualSteps < 0
                    || replacingPollutedGoal
                    || (!DailyContext.STEP_SRC_MANUAL.equals(existingCtx.stepSource)
                    && parsed.steps > existingCtx.manualSteps);
            if (allowStepWrite) {
                saveDailyManualSteps(day, parsed.steps, DailyContext.STEP_SRC_WATCH_NOTIF);
                ctxUpdated = true;
            }
        }

        if (parsed.hasSleep()) {
            boolean allowSleepWrite = existingCtx == null
                    || !DailyContext.SLEEP_SRC_MANUAL.equals(existingCtx.sleepSource);
            if (allowSleepWrite) {
                int score = parsed.sleepScore > 0 ? parsed.sleepScore
                        : (existingCtx != null ? existingCtx.sleepScore : -1);
                int deep = parsed.sleepDeepMin > 0 ? parsed.sleepDeepMin
                        : (existingCtx != null ? existingCtx.sleepDeepMin : -1);
                int light = parsed.sleepLightMin > 0 ? parsed.sleepLightMin
                        : (existingCtx != null ? existingCtx.sleepLightMin : -1);
                int rem = parsed.sleepRemMin > 0 ? parsed.sleepRemMin
                        : (existingCtx != null ? existingCtx.sleepRemMin : -1);
                int awake = parsed.sleepAwakeMin > 0 ? parsed.sleepAwakeMin
                        : (existingCtx != null ? existingCtx.sleepAwakeMin : -1);
                saveDailySleep(
                        day,
                        parsed.sleepTotalMin,
                        score,
                        deep,
                        light,
                        rem,
                        awake,
                        DailyContext.SLEEP_SRC_WATCH_NOTIF);
                ctxUpdated = true;
            }
        }

        if (parsed.heartRateBpm > 0 || parsed.spo2Percent > 0
                || parsed.caloriesKcal > 0 || parsed.distanceKm > 0.0) {
            int mergedCal = parsed.caloriesKcal;
            if (existingCtx != null && existingCtx.caloriesKcal > 0 && mergedCal > 0) {
                mergedCal = Math.max(existingCtx.caloriesKcal, mergedCal);
            }
            double mergedDist = parsed.distanceKm;
            if (existingCtx != null && existingCtx.distanceKm > 0.0 && mergedDist > 0.0) {
                mergedDist = Math.max(existingCtx.distanceKm, mergedDist);
            }
            saveDailyVitals(
                    day,
                    parsed.heartRateBpm,
                    parsed.spo2Percent,
                    mergedCal,
                    mergedDist,
                    false);
            ctxUpdated = true;
        }

        String dedupKey = HealthNotificationParser.buildDedupKey(parsed, isOngoing);
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        String safeTitle = parsed.title == null ? "" : parsed.title.trim();
        String safeSummary = parsed.summary == null ? "" : parsed.summary.trim();
        String safeRaw = parsed.rawText == null ? "" : parsed.rawText.trim();
        String safePkg = pkg == null ? "" : pkg.trim();

        if (parsed.isOngoingStepsOnly) {
            String existingId = null;
            String existingTitle = "";
            String existingSum = "";
            String existingRaw = "";
            try (Cursor c = db.rawQuery(
                    "SELECT id, title, summary, raw_text FROM health_records WHERE day=? AND dedup_key=?",
                    new String[]{day, dedupKey})) {
                if (c.moveToFirst()) {
                    existingId = c.getString(0);
                    existingTitle = c.getString(1) == null ? "" : c.getString(1);
                    existingSum = c.getString(2) == null ? "" : c.getString(2);
                    existingRaw = c.getString(3) == null ? "" : c.getString(3);
                }
            }
            if (existingId != null) {
                if (safeTitle.equals(existingTitle)
                        && safeSummary.equals(existingSum)
                        && safeRaw.equals(existingRaw)) {
                    return ctxUpdated;
                }
                ContentValues cv = new ContentValues();
                cv.put("at_ms", atMs);
                cv.put("category", parsed.category);
                cv.put("source", HealthRecord.SRC_WATCH_NOTIF);
                cv.put("pkg", safePkg);
                cv.put("title", safeTitle);
                cv.put("summary", safeSummary);
                cv.put("raw_text", safeRaw);
                db.update("health_records", cv, "id=?", new String[]{existingId});
                return true;
            }
        }

        String id = UUID.randomUUID().toString();
        ContentValues row = new ContentValues();
        row.put("id", id);
        row.put("day", day);
        row.put("at_ms", atMs);
        row.put("category", parsed.category);
        row.put("source", HealthRecord.SRC_WATCH_NOTIF);
        row.put("pkg", safePkg);
        row.put("title", safeTitle);
        row.put("summary", safeSummary);
        row.put("raw_text", safeRaw);
        row.put("dedup_key", dedupKey);
        row.put("created_at_ms", now);
        long inserted = db.insertWithOnConflict("health_records", null, row, SQLiteDatabase.CONFLICT_IGNORE);
        return inserted != -1L || ctxUpdated;
    }

    HealthRecord addManualHealthRecord(
            String day, long atMs, String category, String title, String summary) {
        String id = UUID.randomUUID().toString();
        String safeCat = HealthNotificationParser.normalizeCategory(category);
        String safeTitle = title == null ? "" : title.trim();
        String safeSummary = summary == null ? "" : summary.trim();
        String dedupKey = "manual-" + id;
        long now = System.currentTimeMillis();

        ContentValues row = new ContentValues();
        row.put("id", id);
        row.put("day", day);
        row.put("at_ms", atMs);
        row.put("category", safeCat);
        row.put("source", HealthRecord.SRC_MANUAL);
        row.put("pkg", "");
        row.put("title", safeTitle);
        row.put("summary", safeSummary);
        row.put("raw_text", "");
        row.put("dedup_key", dedupKey);
        row.put("created_at_ms", now);
        getWritableDatabase().insertOrThrow("health_records", null, row);
        return new HealthRecord(
                id, day, atMs, safeCat, HealthRecord.SRC_MANUAL, "",
                safeTitle, safeSummary, "", dedupKey, now);
    }

    void updateHealthRecord(String id, String category, String title, String summary) {
        ContentValues cv = new ContentValues();
        cv.put("category", HealthNotificationParser.normalizeCategory(category));
        cv.put("title", title == null ? "" : title.trim());
        cv.put("summary", summary == null ? "" : summary.trim());
        getWritableDatabase().update("health_records", cv, "id=?", new String[]{id});
    }

    void deleteHealthRecord(String id) {
        getWritableDatabase().delete("health_records", "id=?", new String[]{id});
    }

    List<HealthRecord> healthRecordsForDay(String day) {
        List<HealthRecord> result = new ArrayList<HealthRecord>();
        if (day == null || day.isEmpty()) return result;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, day, at_ms, category, source, pkg, title, summary, raw_text, dedup_key, created_at_ms "
                        + "FROM health_records WHERE day=? ORDER BY at_ms DESC, created_at_ms DESC",
                new String[]{day})) {
            while (c.moveToNext()) {
                result.add(new HealthRecord(
                        c.getString(0), c.getString(1), c.getLong(2), c.getString(3),
                        c.getString(4), c.getString(5), c.getString(6), c.getString(7),
                        c.getString(8), c.getString(9), c.getLong(10)));
            }
        }
        return result;
    }

    int countHealthRecordsForDay(String day) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT count(*) FROM health_records WHERE day=?", new String[]{day})) {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    int countHealthNotifRecordsForDay(String day) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT count(*) FROM health_records WHERE day=? AND source=?",
                new String[]{day, HealthRecord.SRC_WATCH_NOTIF})) {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    int totalHealthRecordCount() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT count(*) FROM health_records", null)) {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    /**
     * Returns recent distinct notification senders / chat titles (for building the known-people roster).
     */
    List<String> listRecentSenders(int limit) {
        int cap = Math.max(10, Math.min(limit, 200));
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<String>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT sender, title FROM events ORDER BY at_ms DESC LIMIT ?",
                new String[]{String.valueOf(cap * 4)})) {
            while (c.moveToNext() && out.size() < cap) {
                String sender = c.getString(0);
                String title = c.getString(1);
                if (sender != null && !sender.trim().isEmpty()) {
                    out.add(sender.trim());
                } else if (title != null && !title.trim().isEmpty()) {
                    out.add(title.trim());
                }
            }
        } catch (Throwable ignored) {
        }
        return new ArrayList<String>(out);
    }
}
