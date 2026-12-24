package local.weixindigest;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class UploadJob extends JobService {
    static final class SyncResult {
        final boolean ok;
        final String message;

        SyncResult(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    private static final int LEGACY_JOB_PERIODIC = 1001;
    private static final int LEGACY_JOB_FLUSH = 1002;
    private static final int JOB_INTERVAL = 2001;
    private static final int JOB_DAILY = 2002;
    private static final int LEGACY_JOB_SUMMARY_DAILY = 2003;
    private static final int JOB_VOICE_CALL_FLUSH = 2004;
    private static final Object LOCK = new Object();

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile Thread worker;

    static void reschedule(Context context) {
        JobScheduler scheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null) return;
        scheduler.cancel(LEGACY_JOB_PERIODIC);
        scheduler.cancel(LEGACY_JOB_FLUSH);
        scheduler.cancel(JOB_INTERVAL);
        scheduler.cancel(JOB_DAILY);
        scheduler.cancel(LEGACY_JOB_SUMMARY_DAILY);

        AppConfig cfg = AppConfig.get(context);
        ComponentName comp = new ComponentName(context, UploadJob.class);

        if (!cfg.hasAnyActiveSyncTarget()) return;

        String mode = cfg.getSyncMode();
        if (SyncScheduler.MODE_OFF.equals(mode)) return;

        if (SyncScheduler.MODE_INTERVAL.equals(mode)) {
            long periodMs = cfg.getIntervalMinutes() * 60L * 1000L;
            JobInfo job = new JobInfo.Builder(JOB_INTERVAL, comp)
                    .setPeriodic(periodMs)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build();
            scheduler.schedule(job);
        } else {
            long delayMs = SyncScheduler.millisUntilNextDaily(
                    System.currentTimeMillis(), cfg.getDailyHour(), cfg.getDailyMinute(), SyncScheduler.BJ_TZ);
            JobInfo job = new JobInfo.Builder(JOB_DAILY, comp)
                    .setMinimumLatency(delayMs)
                    .setOverrideDeadline(delayMs + 30L * 60L * 1000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .setPersisted(true)
                    .build();
            scheduler.schedule(job);
        }
    }


    static void scheduleVoiceCallFlush(Context context) {
        if (context == null) return;
        JobScheduler scheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null) return;
        try {
            ComponentName comp = new ComponentName(context, UploadJob.class);
            JobInfo job = new JobInfo.Builder(JOB_VOICE_CALL_FLUSH, comp)
                    .setMinimumLatency(3_000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .setPersisted(true)
                    .build();
            scheduler.schedule(job);
        } catch (Throwable ignored) {
        }
    }

    static SyncResult generateDailySummary(Context context, String day) {
        synchronized (LOCK) {
            AppConfig cfg = AppConfig.get(context);
            EventQueue queue = EventQueue.get(context);
            List<String> sources = cfg.getEnabledSources();
            List<DigestFormatter.Item> items = queue.eventsForDay(day, sources);
            SyncResult notificationResult = generateNotificationSummary(cfg, queue, day, sources, items, true);
            if (!notificationResult.ok) return notificationResult;
            EventQueue.DailySummaryRecord draft = dailyReviewDraft(context, day);
            if (draft.markdown.isEmpty()) return new SyncResult(true, "今日暂无可汇总的记录，可直接填写");
            refreshTodayDigestAfterDataChange(context, false);
            return new SyncResult(true, draft.isManual() ? "已保留手动编辑的总结" : notificationResult.message);
        }
    }

    private static SyncResult generateNotificationSummary(
            AppConfig cfg, EventQueue queue, String day, List<String> sources,
            List<DigestFormatter.Item> items, boolean forceRegenerate) {
        EventQueue.DailySummaryRecord cached = queue.getDailySummary(day);
        if ((cached != null && cached.isManual()) || items.isEmpty()) {
            cfg.setLastSummaryNotice("");
            return new SyncResult(true, "已生成今日本地总结");
        }
        String itemsFp = DigestFormatter.computeItemsFingerprint(sources, items);
        boolean llmConfigured = cfg.isLlmEnabled() && cfg.hasLlmCredentials();
        if (!forceRegenerate && cached != null && itemsFp.equals(cached.sourceFingerprint)
                && !cached.markdown.trim().isEmpty()) {
            boolean cachedIsAi = cached.engine.startsWith("AI");
            if (!llmConfigured || cachedIsAi) {
                return new SyncResult(true, "已复用 " + day + " 每日总结（" + cached.engine + "）");
            }
        }

        String summaryMd;
        String engineLabel;
        String notice = "";
        if (llmConfigured) {
            try {
                String blocks = DigestFormatter.buildNotificationBlocks(items, 28000);
                String rawMd = LlmClient.complete(
                        cfg.getLlmBaseUrl(),
                        cfg.getLlmModel(),
                        cfg.getLlmApiKey(),
                        cfg.getLlmApiFormat(),
                        DigestFormatter.buildSystemPrompt(),
                        DigestFormatter.buildUserPrompt(day, cfg.getEnabledSourceLabels(), blocks),
                        8000);
                summaryMd = DigestFormatter.normalizeDailySummaryMarkdown(rawMd);
                if (summaryMd.isEmpty()) {
                    throw new java.io.IOException("大模型未输出有效每日总结");
                }
                engineLabel = "AI（" + cfg.getLlmModel() + "）";
            } catch (Exception llmEx) {
                String llmReason = LlmClient.explain(llmEx);
                if (!cfg.isLlmFallbackLocal()) {
                    cfg.recordError(llmReason);
                    return new SyncResult(false, llmReason);
                }
                summaryMd = DigestFormatter.buildLocalDailySummary(day, items);
                engineLabel = "本地汇总";
                notice = "每日总结 AI 调用失败，已改用本地汇总（" + llmReason + "）";
            }
        } else {
            summaryMd = DigestFormatter.buildLocalDailySummary(day, items);
            engineLabel = "本地汇总";
        }

        queue.saveDailySummary(day, itemsFp, engineLabel, summaryMd);
        cfg.setLastSummaryNotice(notice);

        return new SyncResult(true, "已生成今日总结（" + engineLabel + "）"
                + (notice.isEmpty() ? "" : ("；" + notice)));
    }

    static EventQueue.DailySummaryRecord dailyReviewDraft(Context context, String day) {
        AppConfig cfg = AppConfig.get(context);
        EventQueue queue = EventQueue.get(context);
        List<String> sources = cfg.getEnabledSources();
        return dailyReview(queue, day, cfg.getPushSections(), sources,
                queue.eventsForDay(day, sources), queue.photoNotesForDay(day),
                queue.todosForScopeAndTarget(EventQueue.TodoItem.SCOPE_DAILY, day));
    }

    private static EventQueue.DailySummaryRecord dailyReview(
            EventQueue queue, String day, DigestFormatter.PushSections sections,
            List<String> sources, List<DigestFormatter.Item> items,
            List<EventQueue.PhotoNoteRecord> notes, List<EventQueue.TodoItem> todos) {
        EventQueue.DailySummaryRecord saved = queue.getDailySummary(day);
        if (saved != null && saved.isManual()) return saved;
        String engine = "本地汇总";
        String notificationSummary = "";
        if (!items.isEmpty()) {
            if (saved != null && !saved.markdown.trim().isEmpty()
                    && DigestFormatter.computeItemsFingerprint(sources, items).equals(saved.sourceFingerprint)) {
                engine = saved.engine;
                notificationSummary = saved.markdown;
            } else {
                notificationSummary = DigestFormatter.buildLocalDailySummary(day, items);
            }
        }
        List<EventQueue.TodoItem> tomorrowTodos = sections.todos
                ? queue.openTodosForScopeAndTarget(EventQueue.TodoItem.SCOPE_DAILY, SyncScheduler.daysAgo(day, -1))
                : Collections.<EventQueue.TodoItem>emptyList();
        String markdown = DigestFormatter.buildDailyReview(notificationSummary,
                sections.photoNotes ? notes : Collections.<EventQueue.PhotoNoteRecord>emptyList(),
                sections.todos ? todos : Collections.<EventQueue.TodoItem>emptyList(), tomorrowTodos);
        return new EventQueue.DailySummaryRecord(day, "", engine, markdown, 0L);
    }

    static SyncResult saveDailyReview(Context context, String day, String markdown) {
        synchronized (LOCK) {
            EventQueue queue = EventQueue.get(context);
            try {
                if (markdown == null) {
                    queue.clearManualDailySummary(day);
                } else {
                    queue.saveDailySummary(day, "", EventQueue.DailySummaryRecord.MANUAL_ENGINE, markdown);
                }
                if (day.equals(SyncScheduler.todayDay(System.currentTimeMillis()))) {
                    refreshTodayDigestAfterDataChange(context, false);
                }
                return new SyncResult(true, markdown == null ? "已恢复自动总结" : "已保存总结");
            } catch (RuntimeException error) {
                return new SyncResult(false, "无法更新总结，请重试");
            }
        }
    }

    private static List<EventQueue.TodoItem> dailyTodosForExport(EventQueue queue, String day) {
        List<EventQueue.TodoItem> result = new ArrayList<>();
        for (EventQueue.TodoItem item : queue.todosForScopeAndTarget(
                EventQueue.TodoItem.SCOPE_DAILY, day)) {
            // Desktop-inferred todos already have their own sync channel. Including
            // them in exported source material feeds the inference back to desktop.
            if (!EventQueue.TodoItem.ORIGIN_DESKTOP.equals(item.origin)) {
                result.add(item);
            }
        }
        return result;
    }

    static SyncResult syncDay(Context context, String day, boolean forceRegenerate) {
        synchronized (LOCK) {
            Context appCtx = context.getApplicationContext();
            AppConfig cfg = AppConfig.get(appCtx);
            if (!cfg.hasAnyActiveSyncTarget()) {
                String msg = "请先配置云同步账号（WebDAV）或局域网免云直连";
                cfg.recordError(msg);
                return new SyncResult(false, msg);
            }
            List<String> sources = cfg.getEnabledSources();
            DigestFormatter.PushSections sections = cfg.getPushSections();
            if (!sections.anyEnabled()) {
                String msg = "请至少开启一个日报推送内容大类";
                cfg.recordError(msg);
                return new SyncResult(false, msg);
            }

            EventQueue queue = EventQueue.get(appCtx);
            List<DigestFormatter.Item> items = queue.eventsForDay(day, sources);
            List<EventQueue.MealRecord> meals = queue.mealsForDay(day);
            List<EventQueue.PhotoNoteRecord> photoNotes = queue.photoNotesForDay(day);
            List<EventQueue.TodoItem> dailyTodos = dailyTodosForExport(queue, day);
            String today = SyncScheduler.todayDay(System.currentTimeMillis());
            List<EventQueue.TodoItem> weeklyOpenTodos = day.equals(today)
                    ? queue.openTodosForScopeAndTarget(
                            EventQueue.TodoItem.SCOPE_WEEKLY, SyncScheduler.weekStartDay(day))
                    : Collections.<EventQueue.TodoItem>emptyList();

            if (sections.weatherSteps) {
                if (day.equals(today)) {
                    StepTracker.sampleSync(appCtx, 2500L);
                }
                WeatherClient.refreshDayWeather(appCtx, day, false);
            }
            EventQueue.DailyContext dailyCtx = queue.getDailyContext(day);
            List<EventQueue.HealthRecord> healthRecords = queue.healthRecordsForDay(day);
            boolean hasCtxData = sections.weatherSteps
                    && ((dailyCtx != null && (dailyCtx.hasWeather() || dailyCtx.hasAnyHealth()))
                    || !healthRecords.isEmpty());

            if (sections.dailySummary) {
                SyncResult result = generateNotificationSummary(cfg, queue, day, sources, items, forceRegenerate);
                if (!result.ok) return result;
            }
            EventQueue.DailySummaryRecord review = sections.dailySummary
                    ? dailyReview(queue, day, sections, sources, items, photoNotes, dailyTodos) : null;
            String dailySummaryMd = review == null ? "" : review.markdown;
            String summaryEngine = review == null ? "本地汇总" : review.engine;
            EventQueue.ExportRecord existing = queue.getExport(day);
            if (existing == null && items.isEmpty() && meals.isEmpty() && photoNotes.isEmpty()
                    && dailyTodos.isEmpty() && weeklyOpenTodos.isEmpty() && !hasCtxData
                    && dailySummaryMd.isEmpty() && !forceRegenerate) {
                return new SyncResult(true, day + " 暂无新记录，已跳过");
            }
            boolean llmConfigured = cfg.isLlmEnabled() && cfg.hasLlmCredentials();

            String fingerprint = DigestFormatter.computeFingerprint(
                    sources,
                    llmConfigured,
                    llmConfigured ? cfg.getLlmModel() : "",
                    sections,
                    sections.weatherSteps ? dailyCtx : null,
                    sections.weatherSteps ? healthRecords : Collections.<EventQueue.HealthRecord>emptyList(),
                    dailySummaryMd,
                    summaryEngine,
                    items,
                    meals,
                    photoNotes,
                    dailyTodos,
                    weeklyOpenTodos);
            if (!forceRegenerate && existing != null && existing.wasUploaded()
                    && fingerprint.equals(existing.fingerprint)) {
                return new SyncResult(true, day + " 内容无变化，已跳过");
            }

            String markdown = DigestFormatter.assembleDigestMarkdown(
                    day,
                    sections,
                    dailyCtx,
                    healthRecords,
                    dailySummaryMd,
                    summaryEngine,
                    items,
                    meals,
                    photoNotes,
                    dailyTodos,
                    weeklyOpenTodos);
            String modeUsed = summaryEngine.startsWith("AI") ? "llm" : "local";
            if (cfg.isPushVoiceMergeIntoDigest()) {
                List<VoiceStore.Segment> voiceSegs = VoiceStore.loadSegments(appCtx, day);
                if (voiceSegs != null && !voiceSegs.isEmpty()) {
                    StringBuilder vSec = new StringBuilder();
                    vSec.append("\n\n## 🎙 今日语音摘录（共 ").append(voiceSegs.size()).append(" 段）\n\n");
                    int added = 0;
                    for (VoiceStore.Segment vs : voiceSegs) {
                        if (vs.text == null || vs.text.trim().isEmpty()) continue;
                        vSec.append("- `").append(VoiceStore.formatClockTime(vs.timestampMs)).append("` ");
                        if (vs.speaker != null && !vs.speaker.isEmpty()) {
                            vSec.append("**[").append(vs.speaker).append("]** ");
                        }
                        if (vs.pinned) vSec.append("📌 ");
                        vSec.append(vs.text.trim()).append("\n");
                        added++;
                        if (added >= 20) break;
                    }
                    if (added > 0) {
                        markdown = markdown + vSec.toString();
                    }
                }
            }

            String lanPath = null;
            String webdavPath = null;
            Exception lanErr = null;
            Exception davErr = null;
            String channelMode = cfg.getSyncChannelMode();
            if (cfg.effectiveAllowLan(AppConfig.MOD_DAILY)) {
                try {
                    lanPath = ArkMindSyncBridge.uploadDailyViaLan(
                            cfg, day, cfg.isOrganizeByYearMonth(), markdown);
                    PushLogStore.record(appCtx, day, PushLogStore.CAT_DAILY, PushLogStore.CH_LAN,
                            true, lanPath, "消息 " + items.size() + " 条");
                } catch (Exception lanEx) {
                    lanErr = lanEx;
                    PushLogStore.record(appCtx, day, PushLogStore.CAT_DAILY, PushLogStore.CH_LAN,
                            false, "通知日记/" + day + ".md", lanEx.getMessage());
                }
            }
            boolean shouldCloud = cfg.effectiveAllowCloud(AppConfig.MOD_DAILY)
                    && (!cfg.isModuleFollowGlobal(AppConfig.MOD_DAILY) || AppConfig.SYNC_CHANNEL_BOTH.equals(channelMode) || lanPath == null);
            if (shouldCloud) {
                try {
                    String dailyDavUrl = SyncPathResolver.resolveWebDavCategoryUrl(
                            cfg.getWebdavUrl(), SyncPathResolver.CAT_DAILY);
                    webdavPath = SyncPathResolver.CAT_DAILY + "/" + WebDavClient.uploadMarkdown(
                            dailyDavUrl,
                            cfg.getWebdavUser(),
                            cfg.getWebdavPass(),
                            day,
                            cfg.isOrganizeByYearMonth(),
                            markdown);
                    PushLogStore.record(appCtx, day, PushLogStore.CAT_DAILY, PushLogStore.CH_WEBDAV,
                            true, webdavPath, "消息 " + items.size() + " 条");
                } catch (Exception davEx) {
                    davErr = davEx;
                    PushLogStore.record(appCtx, day, PushLogStore.CAT_DAILY, PushLogStore.CH_WEBDAV,
                            false, "通知日记/" + day + ".md", davEx.getMessage());
                }
            }
            if (lanPath != null || webdavPath != null) {
                queue.saveExport(day, fingerprint, modeUsed, markdown);
                String modeDesc = "llm".equals(modeUsed) ? "AI 总结" : "本地汇总";
                String channelLabel = (lanPath != null && webdavPath != null)
                        ? ("局域网直连 + 云盘 " + webdavPath)
                        : (lanPath != null ? ("局域网直连 " + lanPath) : webdavPath);
                String summary = "已上传 " + channelLabel + "（消息 " + items.size()
                        + (photoNotes.isEmpty() ? "" : (" / 小计 " + photoNotes.size()))
                        + (meals.isEmpty() ? "" : (" / 饮食 " + meals.size()))
                        + (dailyTodos.isEmpty() ? "" : (" / 待办 " + dailyTodos.size()))
                        + ((dailyCtx != null && dailyCtx.effectiveSteps() >= 0) ? (" / " + dailyCtx.effectiveSteps() + " 步") : "")
                        + ((dailyCtx != null && dailyCtx.hasSleep())
                        ? (" / 睡眠 " + HealthImageProcessor.formatSleepDuration(dailyCtx.sleepTotalMin)) : "")
                        + (healthRecords.isEmpty() ? "" : (" / 身体 " + healthRecords.size()))
                        + "，" + modeDesc + "）";
                if (cfg.effectiveAllowWebhook(AppConfig.MOD_DAILY)) {
                    WebhookPushClient.PushResult wr = WebhookPushClient.pushMarkdown(
                            appCtx, day + " 每日日报",
                            (dailySummaryMd != null && !dailySummaryMd.trim().isEmpty()) ? dailySummaryMd : markdown);
                    PushLogStore.record(appCtx, day, PushLogStore.CAT_DAILY, PushLogStore.CH_WEBHOOK,
                            wr.ok, "Webhook", wr.message);
                    if (wr.ok) summary = summary + " · 已推送 Webhook";
                }
                if (!AppConfig.VOICE_PUSH_MANUAL.equals(cfg.effectiveModuleTiming(AppConfig.MOD_VOICE))) {
                    try {
                        List<VoiceStore.Segment> vs = VoiceStore.loadSegments(appCtx, day);
                        if (vs != null && !vs.isEmpty()) {
                            VoiceTranscriber.generateAndSyncDailyVoiceSummary(appCtx, day, true);
                        }
                    } catch (Exception ignored) {
                    }
                }
                cfg.recordSuccess(summary);
                return new SyncResult(true, summary);
            } else {
                String msg = explainSyncErrors(lanErr, davErr);
                cfg.recordError(msg);
                return new SyncResult(false, msg);
            }
        }
    }

    private static String explainSyncErrors(Exception lanErr, Exception davErr) {
        StringBuilder sb = new StringBuilder();
        if (lanErr != null) {
            String em = lanErr.getMessage();
            sb.append("局域网/Tailscale 连接失败");
            if (em != null && !em.trim().isEmpty()) {
                sb.append("（").append(em.trim()).append("）");
            }
        }
        if (davErr != null) {
            if (sb.length() > 0) sb.append("；");
            sb.append(WebDavClient.explain(davErr));
        }
        return sb.length() > 0 ? sb.toString() : "同步失败";
    }

    static SyncResult refreshTodayDigestAfterDataChange(Context context, boolean allowUpload) {
        synchronized (LOCK) {
            Context appCtx = context.getApplicationContext();
            AppConfig cfg = AppConfig.get(appCtx);
            EventQueue queue = EventQueue.get(appCtx);
            String today = SyncScheduler.todayDay(System.currentTimeMillis());

            List<String> sources = cfg.getEnabledSources();
            DigestFormatter.PushSections sections = cfg.getPushSections();
            List<DigestFormatter.Item> items = queue.eventsForDay(today, sources);
            List<EventQueue.MealRecord> meals = queue.mealsForDay(today);
            List<EventQueue.PhotoNoteRecord> photoNotes = queue.photoNotesForDay(today);
            List<EventQueue.TodoItem> dailyTodos = dailyTodosForExport(queue, today);
            List<EventQueue.TodoItem> weeklyOpenTodos = queue.openTodosForScopeAndTarget(
                    EventQueue.TodoItem.SCOPE_WEEKLY, SyncScheduler.weekStartDay(today));
            EventQueue.DailyContext dailyCtx = queue.getDailyContext(today);
            List<EventQueue.HealthRecord> healthRecords = queue.healthRecordsForDay(today);
            EventQueue.DailySummaryRecord review = sections.dailySummary
                    ? dailyReview(queue, today, sections, sources, items, photoNotes, dailyTodos) : null;
            String summaryMd = review == null ? "" : review.markdown;
            String summaryEngine = review == null ? "本地汇总" : review.engine;

            boolean hasCtxData = (dailyCtx != null && (dailyCtx.hasWeather() || dailyCtx.hasAnyHealth()))
                    || !healthRecords.isEmpty();
            EventQueue.ExportRecord existing = queue.getExport(today);
            if (existing == null && items.isEmpty() && meals.isEmpty() && photoNotes.isEmpty()
                    && dailyTodos.isEmpty() && weeklyOpenTodos.isEmpty() && !hasCtxData && summaryMd.isEmpty()) {
                return new SyncResult(true, "今日暂无可更新内容");
            }

            String markdown = DigestFormatter.assembleDigestMarkdown(
                    today,
                    sections,
                    dailyCtx,
                    healthRecords,
                    summaryMd,
                    summaryEngine,
                    items,
                    meals,
                    photoNotes,
                    dailyTodos,
                    weeklyOpenTodos);
            String modeUsed = summaryEngine.startsWith("AI") ? "llm" : "local";

            boolean llmConfigured = cfg.isLlmEnabled() && cfg.hasLlmCredentials();
            String fingerprint = DigestFormatter.computeFingerprint(
                    sources,
                    llmConfigured,
                    llmConfigured ? cfg.getLlmModel() : "",
                    sections,
                    sections.weatherSteps ? dailyCtx : null,
                    sections.weatherSteps ? healthRecords : Collections.<EventQueue.HealthRecord>emptyList(),
                    summaryMd,
                    summaryEngine,
                    items,
                    meals,
                    photoNotes,
                    dailyTodos,
                    weeklyOpenTodos);
            if (existing == null || !fingerprint.equals(existing.fingerprint)) {
                queue.saveExport(today, fingerprint, modeUsed + "-live", markdown);
            }

            if (allowUpload && cfg.hasAnyActiveSyncTarget()) {
                String lanPath = null;
                String webdavPath = null;
                Exception lanErr = null;
                Exception davErr = null;
                String channelMode = cfg.getSyncChannelMode();
                if (cfg.effectiveAllowLan(AppConfig.MOD_DAILY)) {
                    try {
                        lanPath = ArkMindSyncBridge.uploadDailyViaLan(
                                cfg, today, cfg.isOrganizeByYearMonth(), markdown);
                        PushLogStore.record(appCtx, today, PushLogStore.CAT_DAILY, PushLogStore.CH_LAN,
                                true, lanPath, "实时更新日报");
                    } catch (Exception lanEx) {
                        lanErr = lanEx;
                        PushLogStore.record(appCtx, today, PushLogStore.CAT_DAILY, PushLogStore.CH_LAN,
                                false, "通知日记/" + today + ".md", lanEx.getMessage());
                    }
                }
                boolean shouldCloud = cfg.effectiveAllowCloud(AppConfig.MOD_DAILY)
                        && (!cfg.isModuleFollowGlobal(AppConfig.MOD_DAILY) || AppConfig.SYNC_CHANNEL_BOTH.equals(channelMode) || lanPath == null);
                if (shouldCloud) {
                    try {
                        String dailyDavUrl = SyncPathResolver.resolveWebDavCategoryUrl(
                                cfg.getWebdavUrl(), SyncPathResolver.CAT_DAILY);
                        webdavPath = SyncPathResolver.CAT_DAILY + "/" + WebDavClient.uploadMarkdown(
                                dailyDavUrl,
                                cfg.getWebdavUser(),
                                cfg.getWebdavPass(),
                                today,
                                cfg.isOrganizeByYearMonth(),
                                markdown);
                        PushLogStore.record(appCtx, today, PushLogStore.CAT_DAILY, PushLogStore.CH_WEBDAV,
                                true, webdavPath, "实时更新日报");
                    } catch (Exception davEx) {
                        davErr = davEx;
                        PushLogStore.record(appCtx, today, PushLogStore.CAT_DAILY, PushLogStore.CH_WEBDAV,
                                false, "通知日记/" + today + ".md", davEx.getMessage());
                    }
                }
                if (lanPath != null || webdavPath != null) {
                    queue.saveExport(today, fingerprint, modeUsed, markdown);
                    try {
                        ArkMindSyncBridge.syncTodos(appCtx);
                    } catch (Exception ignored) {
                    }
                    String target = (lanPath != null && webdavPath != null)
                            ? ("局域网直连 + 云盘 " + webdavPath)
                            : (lanPath != null ? ("局域网直连 " + lanPath) : webdavPath);
                    String summary = "已自动更新日报 " + target;
                    cfg.recordSuccess(summary);
                    return new SyncResult(true, summary);
                } else {
                    String msg = explainSyncErrors(lanErr, davErr);
                    cfg.recordError(msg);
                    return new SyncResult(false, msg);
                }
            }
            return new SyncResult(true, "已更新今日本地日报");
        }
    }

    static SyncResult syncAuto(Context context, AtomicBoolean stopFlag) {
        Context appCtx = context.getApplicationContext();
        AppConfig cfg = AppConfig.get(appCtx);
        long now = System.currentTimeMillis();
        String today = SyncScheduler.todayDay(now);

        if (cfg.isTodoAutoOnSync() && !today.equals(cfg.getLastTodoGenDay())) {
            if (stopFlag == null || !stopFlag.get()) {
                try {
                    TodoPlanner.generateAndSync(appCtx, cfg.getTodoLookbackDays());
                } catch (Exception ignored) {
                }
            }
        }

        synchronized (LOCK) {
            if (!cfg.hasAnyActiveSyncTarget()) {
                return new SyncResult(false, "尚未配置云同步或局域网直连");
            }
            String yesterday = SyncScheduler.yesterdayDay(now);
            String[] days = new String[]{yesterday, today};
            int uploadedCount = 0;
            String lastDetail = "暂无新记录需要上传";

            EventQueue queue = EventQueue.get(appCtx);
            for (String day : days) {
                if (stopFlag != null && stopFlag.get()) {
                    return new SyncResult(false, "任务已中断");
                }
                SyncResult r = syncDay(appCtx, day, false);
                if (!r.ok) {
                    return r;
                }
                if (r.message.startsWith("已上传")) {
                    uploadedCount++;
                    lastDetail = r.message;
                }
            }
            if (uploadedCount == 0) {
                cfg.recordSuccess(lastDetail);
            }
            // Best-effort on-device distillation & daily Markdown sync for wearable camera frames
            if (!AppConfig.CAMERA_PUSH_MANUAL.equals(cfg.effectiveModuleTiming(AppConfig.MOD_CAMERA))
                    && (VisionRelayService.pendingCount(appCtx) > 0 || VisionDiaryProcessor.hasUnsyncedDays(appCtx))) {
                VisionRelayService.flushPending(appCtx, true);
            }
            try {
                if (AppConfig.get(context).isVoiceAutoSyncDesktop()) {
                    String voiceDay = VoiceStore.todayString();
                    if (!VoiceStore.loadSegments(context, voiceDay).isEmpty()) {
                        VoiceTranscriber.generateAndSyncDailyVoiceSummary(context, voiceDay, true);
                    }
                }
            } catch (Throwable ignored) {
            }
            try {
                if (VoiceCallActionBridge.pendingVoiceCallSyncCount(appCtx) > 0) {
                    VoiceCallActionBridge.flushPendingVoiceCallsSync(appCtx);
                }
            } catch (Throwable ignored) {
            }
            return new SyncResult(true, lastDetail);
        }
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        cancelled.set(false);
        final Context appCtx = getApplicationContext();
        final int jobId = params.getJobId();
        final boolean isDailyJob = (jobId == JOB_DAILY);
        final boolean isVoiceCallFlush = (jobId == JOB_VOICE_CALL_FLUSH);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                if (isVoiceCallFlush) {
                    boolean allDone = VoiceCallActionBridge.flushPendingVoiceCallsSync(appCtx);
                    jobFinished(params, !allDone && !cancelled.get());
                    return;
                }
                SyncResult res = syncAuto(appCtx, cancelled);
                if (isDailyJob) {
                    reschedule(appCtx);
                    jobFinished(params, false);
                } else {
                    jobFinished(params, !res.ok && !cancelled.get());
                }
            }
        }, "wx-sync-job");
        worker = t;
        t.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        cancelled.set(true);
        Thread t = worker;
        if (t != null) t.interrupt();
        return true;
    }
}
