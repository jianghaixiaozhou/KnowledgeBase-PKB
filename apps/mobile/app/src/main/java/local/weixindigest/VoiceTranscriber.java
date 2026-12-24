package local.weixindigest;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/**
 * Transcribes captured 16kHz WAV speech segments using on-device SenseVoice (Sherpa-ONNX)
 * or an optional OpenAI-compatible cloud endpoint, and builds/syncs daily voice summaries
 * to ArkMind Desktop (raw/sources/语音日记/YYYY-MM-DD.md).
 */
public final class VoiceTranscriber {
    public static final String ENGINE_LOCAL_SENSEVOICE = "local_sensevoice";
    public static final String ENGINE_CLOUD_OPENAI = "cloud_openai";
    public static final String DESKTOP_VOICE_SUBDIR = "raw/sources/语音日记";

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean sProcessing = new AtomicBoolean(false);
    private static volatile Runnable sUiListener;

    private VoiceTranscriber() {}

    static void setUiListener(Runnable listener) {
        sUiListener = listener;
    }

    private static void notifyUi() {
        Runnable r = sUiListener;
        if (r != null) {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        }
    }

    static boolean isProcessing() {
        return sProcessing.get();
    }

    static void triggerPendingTranscription(final Context ctx, final String day) {
        final Context appCtx = ctx.getApplicationContext();
        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                processPendingForDay(appCtx, day);
            }
        });
    }

    static int processPendingForDay(Context ctx, String day) {
        if (!sProcessing.compareAndSet(false, true)) return 0;
        int doneCount = 0;
        try {
            AppConfig cfg = AppConfig.get(ctx);
            List<VoiceStore.Segment> pending = VoiceStore.pendingSegments(ctx, day);
            if (pending.isEmpty()) return 0;

            String mode = cfg.getVoiceAsrMode();
            boolean useCloud = ENGINE_CLOUD_OPENAI.equals(mode);

            for (VoiceStore.Segment seg : pending) {
                File wav = new File(seg.audioPath);
                if (!wav.isFile()) continue;
                try {
                    String text;
                    String usedEngine;
                    boolean detectedMediaBgm = false;
                    if (!useCloud) {
                        SherpaOnnxEngine.TranscribeResult tr = SherpaOnnxEngine.transcribeWavLocallyDetailed(ctx, wav);
                        text = tr.text;
                        detectedMediaBgm = tr.hasBgmMedia;
                        usedEngine = ENGINE_LOCAL_SENSEVOICE;
                    } else {
                        text = transcribeViaCloudOpenAi(cfg, wav);
                        usedEngine = ENGINE_CLOUD_OPENAI;
                    }
                    if (text == null || text.trim().isEmpty()) {
                        // Drop empty noise-only segments unless starred/pinned
                        if (!seg.starred && !seg.pinned) {
                            VoiceStore.deleteSegment(ctx, day, seg.id);
                        } else {
                            VoiceStore.markTranscribed(ctx, day, seg.id, "（无明显人声内容）", usedEngine);
                        }
                    } else {
                        text = VoiceStore.applyHotwords(text, cfg.getVoiceHotwords());
                        String detectedSpeaker = "";
                        float[] extractedEmb = null;
                        SpeakerSemanticResolver.SemanticHint semanticHint = null;
                        try {
                            extractedEmb = SherpaOnnxEngine.extractSpeakerEmbedding(ctx, wav);
                            if (extractedEmb != null) {
                                VoiceprintStore.MatchResult mr = VoiceprintStore.identify(
                                        ctx, extractedEmb, VoiceprintStore.DEFAULT_MATCH_THRESHOLD);
                                if (!mr.speaker.isEmpty()) {
                                    detectedSpeaker = mr.speaker;
                                    // Adaptive self-learning: strengthen speaker profile on unambiguous high-confidence hits
                                    if (!detectedMediaBgm && mr.score >= 0.72f && (mr.score - mr.secondBestScore) >= 0.10f) {
                                        VoiceprintStore.enrollSampleIfDiverse(ctx, detectedSpeaker, extractedEmb);
                                    }
                                }
                            }
                            // Track 2: Conversational semantic turn-taking inference + soft voiceprint fusion
                            if (detectedSpeaker.isEmpty() && !detectedMediaBgm) {
                                boolean likelySelf = extractedEmb != null
                                        && VoiceprintStore.isLikelyUserSelf(ctx, extractedEmb);
                                if (!likelySelf) {
                                    VoiceStore.Segment prevSeg = findPreviousTranscribedSegment(ctx, day, seg);
                                    semanticHint = SpeakerSemanticResolver.inferSpeakerHint(
                                            ctx, prevSeg, seg.timestampMs, text);
                                    if (semanticHint != null && !semanticHint.name.isEmpty() && extractedEmb != null) {
                                        float boostedScore = VoiceprintStore.scoreForSpeaker(
                                                ctx, semanticHint.name, extractedEmb);
                                        if (boostedScore >= VoiceprintStore.SEMANTIC_BOOST_THRESHOLD) {
                                            detectedSpeaker = semanticHint.name;
                                        }
                                    }
                                }
                            }
                        } catch (Throwable ignored) {}
                        VoiceStore.markTranscribed(ctx, day, seg.id, text, usedEngine, detectedSpeaker, detectedMediaBgm);
                        if (detectedSpeaker.isEmpty() && !detectedMediaBgm && extractedEmb != null) {
                            try {
                                VoiceprintClusterStore.recordUnknownEmbedding(
                                        ctx, day, seg.id, seg.timestampMs, seg.durationMs, seg.audioPath, text,
                                        extractedEmb,
                                        semanticHint != null ? semanticHint.name : "",
                                        semanticHint != null ? semanticHint.reason : "");
                            } catch (Throwable ignored) {}
                        }
                        doneCount++;
                    }
                    cfg.setVoiceLastStatus("已转写 " + VoiceStore.formatClockTime(seg.timestampMs)
                            + "（" + (ENGINE_LOCAL_SENSEVOICE.equals(usedEngine) ? "本机SenseVoice" : "云端ASR") + "）");
                } catch (Throwable t) {
                    String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                    VoiceStore.markError(ctx, day, seg.id, msg);
                    cfg.setVoiceLastStatus("转写待重试：" + msg);
                    // Stop loop immediately if local model is missing so we don't spam errors
                    if (msg.contains("尚未下载")) {
                        break;
                    }
                }
                notifyUi();
            }

            // Periodic cleanup of expired unstarred audio files
            VoiceStore.cleanupOldAudio(ctx, cfg.getVoiceRetentionDays());
        } finally {
            sProcessing.set(false);
            notifyUi();
        }
        return doneCount;
    }

    private static VoiceStore.Segment findPreviousTranscribedSegment(
            Context ctx, String day, VoiceStore.Segment current) {
        if (ctx == null || current == null) return null;
        try {
            List<VoiceStore.Segment> all = VoiceStore.loadSegments(ctx, day);
            VoiceStore.Segment prev = null;
            for (VoiceStore.Segment s : all) {
                if (s == null || s.id.equals(current.id)) continue;
                if (s.timestampMs >= current.timestampMs) continue;
                if (!VoiceStore.STATUS_DONE.equals(s.status)) continue;
                if (s.text == null || s.text.trim().isEmpty()) continue;
                if (prev == null || s.timestampMs > prev.timestampMs) {
                    prev = s;
                }
            }
            return prev;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Generates the structured daily voice summary Markdown and optionally syncs it to Desktop
     * over LAN (raw/sources/语音日记/YYYY-MM-DD.md) and/or WebDAV.
     */
    static UploadJob.SyncResult generateAndSyncDailyVoiceSummary(
            Context ctx, String day, boolean uploadToDesktop) {
        AppConfig cfg = AppConfig.get(ctx);
        // Drain any pending transcripts first if local model or cloud is ready
        processPendingForDay(ctx, day);

        List<VoiceStore.Segment> segments = VoiceStore.loadSegments(ctx, day);
        int validCount = 0;
        int pinnedCount = 0;
        int totalSec = 0;
        StringBuilder transcriptForLlm = new StringBuilder();
        for (VoiceStore.Segment seg : segments) {
            if (seg == null) continue;
            String txt = seg.text == null ? "" : seg.text.trim();
            if (txt.isEmpty()) continue;
            validCount++;
            if (seg.pinned) pinnedCount++;
            totalSec += Math.max(1, (seg.durationMs + 500) / 1000);
            transcriptForLlm.append("[").append(VoiceStore.formatClockTime(seg.timestampMs)).append("]");
            if (seg.pinned) transcriptForLlm.append(" [重点打点]");
            if (seg.starred) transcriptForLlm.append(" [标星]");
            if (seg.topic != null && !seg.topic.isEmpty()) transcriptForLlm.append(" [专题:").append(seg.topic).append("]");
            if (seg.speaker != null && !seg.speaker.isEmpty()) transcriptForLlm.append(" 【").append(seg.speaker).append("】");
            transcriptForLlm.append(" ").append(txt).append("\n");
        }
        if (validCount == 0) {
            return new UploadJob.SyncResult(true, "今日暂无已转写的语音内容");
        }

        String aiSummary = "";
        if (cfg.isLlmEnabled() && cfg.hasLlmCredentials()) {
            try {
                String sysPrompt =
                        "你是 ArkMind 个人知识库的语音日记整理助手。请根据用户全天自动录制的真实语音原话，"
                        + "整理为清晰、精炼、可直接归档到个人知识库的中文 Markdown 摘要。\n"
                        + "严格使用以下小节（无内容的小节可省略，绝不编造原话里没有的事实）：\n"
                        + "## 一句话回顾\n"
                        + "## 关键事件与对话\n"
                        + "## 决定、约定与潜在行动项\n"
                        + "## 灵感与重点打点\n"
                        + "注意：带 [重点打点] 或 [标星] 的原话务必重点保留细节；口头答应的事项写清楚对象、内容和截止时间，方便桌面端建议箱自动提取。";
                String userInput = "日期：" + day + "\n有效语音片段：" + validCount + " 段（总计约 "
                        + Math.max(1, totalSec / 60) + " 分钟）\n\n语音原话：\n"
                        + trimForLlm(transcriptForLlm.toString(), 14000);
                aiSummary = LlmClient.stripCodeFences(LlmClient.complete(
                        cfg.getLlmBaseUrl(), cfg.getLlmModel(), cfg.getLlmApiKey(),
                        cfg.getLlmApiFormat(), sysPrompt, userInput, 1800)).trim();
            } catch (Exception e) {
                aiSummary = "> （大模型汇总暂时不可用：" + LlmClient.explain(e) + "，已保留完整原话时间轴）";
            }
        }

        StringBuilder doc = new StringBuilder();
        doc.append("---\n");
        doc.append("date: ").append(day).append("\n");
        doc.append("source: arkmind-mobile-voice\n");
        doc.append("segments: ").append(validCount).append("\n");
        doc.append("pinned: ").append(pinnedCount).append("\n");
        doc.append("---\n\n");
        doc.append("# ").append(day).append(" 语音日记与总结\n\n");
        if (cfg.isPushVoiceSummary() && !aiSummary.isEmpty()) {
            doc.append(aiSummary).append("\n\n");
        }
        if (cfg.isPushVoiceSleep()) {
            String sleepMd = VoiceSleepMonitor.buildSleepMarkdown(VoiceSleepMonitor.loadNight(ctx, day));
            if (!sleepMd.isEmpty()) {
                doc.append(sleepMd).append("\n");
            }
        }
        if (cfg.isPushVoiceTranscript()) {
            doc.append(VoiceStore.buildRawTranscriptMarkdown(day, segments));
        }

        String finalMd = doc.toString();
        VoiceStore.saveDailySummary(ctx, day, finalMd);

        if (!uploadToDesktop) {
            return new UploadJob.SyncResult(true, "已生成今日语音总结（" + validCount + " 段原话）");
        }

        boolean lanOk = false;
        boolean davOk = false;
        StringBuilder notes = new StringBuilder();

        if (cfg.effectiveAllowLan(AppConfig.MOD_VOICE)) {
            try {
                String lanVoiceDir = SyncPathResolver.resolveLanCategoryDir(
                        cfg.getDesktopLanTargetDir(), SyncPathResolver.CAT_VOICE);
                String path = ArkMindSyncBridge.uploadDailyViaLan(
                        cfg, day, cfg.isOrganizeByYearMonth(), finalMd, lanVoiceDir);
                lanOk = true;
                notes.append("局域网已同步至 ").append(path);
                PushLogStore.record(ctx, day, PushLogStore.CAT_VOICE, PushLogStore.CH_LAN,
                        true, path, validCount + " 段语音原话");
            } catch (Exception e) {
                notes.append("局域网失败(").append(e.getMessage()).append(")");
                PushLogStore.record(ctx, day, PushLogStore.CAT_VOICE, PushLogStore.CH_LAN,
                        false, "语音日记/" + day + ".md", e.getMessage());
            }
        }

        boolean shouldCloud = cfg.effectiveAllowCloud(AppConfig.MOD_VOICE)
                && (!cfg.isModuleFollowGlobal(AppConfig.MOD_VOICE)
                        || AppConfig.SYNC_CHANNEL_BOTH.equals(cfg.getSyncChannelMode())
                        || !lanOk);
        if (shouldCloud) {
            try {
                String voiceDirUrl = SyncPathResolver.resolveWebDavCategoryUrl(
                        cfg.getWebdavUrl(), SyncPathResolver.CAT_VOICE);
                String relPath = WebDavClient.uploadMarkdown(
                        voiceDirUrl, cfg.getWebdavUser(), cfg.getWebdavPass(),
                        day, cfg.isOrganizeByYearMonth(), finalMd);
                davOk = true;
                if (notes.length() > 0) notes.append("；");
                notes.append("坚果云已同步 语音日记/").append(relPath);
                PushLogStore.record(ctx, day, PushLogStore.CAT_VOICE, PushLogStore.CH_WEBDAV,
                        true, "语音日记/" + relPath, validCount + " 段语音原话");
            } catch (Exception e) {
                if (notes.length() > 0) notes.append("；");
                notes.append("WebDAV失败(").append(e.getMessage()).append(")");
                PushLogStore.record(ctx, day, PushLogStore.CAT_VOICE, PushLogStore.CH_WEBDAV,
                        false, "语音日记/" + day + ".md", e.getMessage());
            }
        }

        boolean webhookOk = false;
        if (cfg.effectiveAllowWebhook(AppConfig.MOD_VOICE)) {
            WebhookPushClient.PushResult wr = WebhookPushClient.pushMarkdown(
                    ctx, day + " 语音日记", !aiSummary.isEmpty() ? aiSummary : finalMd);
            webhookOk = wr.ok;
            if (notes.length() > 0) notes.append("；");
            notes.append(wr.message);
            PushLogStore.record(ctx, day, PushLogStore.CAT_VOICE, PushLogStore.CH_WEBHOOK,
                    wr.ok, "Webhook", wr.message);
        }

        if (lanOk || davOk || webhookOk) {
            cfg.setVoiceLastStatus("语音总结已同步：" + notes.toString());
            return new UploadJob.SyncResult(true, "已同步今日语音总结（" + validCount + " 段）：" + notes.toString());
        }
        if (!cfg.hasAnyActiveSyncTarget()) {
            return new UploadJob.SyncResult(true, "已保存本地语音总结（尚未配置桌面端局域网或坚果云同步）");
        }
        return new UploadJob.SyncResult(false, "语音总结同步失败：" + notes.toString());
    }

    private static String trimForLlm(String s, int maxChars) {
        if (s == null || s.length() <= maxChars) return s == null ? "" : s;
        return s.substring(0, maxChars) + "\n...（后续片段已截断，完整原话已保留在文档末尾）";
    }

    private static String transcribeViaCloudOpenAi(AppConfig cfg, File wavFile) throws IOException {
        String baseUrl = cfg.getVoiceCloudBaseUrl().trim();
        String apiKey = cfg.getVoiceCloudApiKey().trim();
        String model = cfg.getVoiceCloudModel().trim();
        if (baseUrl.isEmpty() || apiKey.isEmpty()) {
            throw new IOException("未配置云端语音转写 Base URL 或 API Key");
        }
        if (model.isEmpty()) {
            model = "FunAudioLLM/SenseVoiceSmall";
        }
        String endpoint = baseUrl.endsWith("/audio/transcriptions")
                ? baseUrl
                : (baseUrl.endsWith("/") ? baseUrl + "audio/transcriptions" : baseUrl + "/audio/transcriptions");

        String boundary = "----ArkMindVoice" + System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(60_000);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            conn.setDoOutput(true);

            OutputStream os = conn.getOutputStream();
            writeFormField(os, boundary, "model", model);
            writeFilePart(os, boundary, "file", wavFile.getName(), "audio/wav", wavFile);
            os.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String resp = readAll(is);
            if (code < 200 || code >= 300) {
                throw new IOException("云端转写 HTTP " + code + "：" + resp);
            }
            try {
                JSONObject obj = new JSONObject(resp);
                return SherpaOnnxEngine.cleanSenseVoiceOutput(obj.optString("text", ""));
            } catch (Exception e) {
                return SherpaOnnxEngine.cleanSenseVoiceOutput(resp);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static void writeFormField(OutputStream os, String boundary, String name, String value) throws IOException {
        String part = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n";
        os.write(part.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeFilePart(
            OutputStream os, String boundary, String fieldName, String fileName, String mimeType, File file)
            throws IOException {
        String header = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + fieldName + "\"; filename=\"" + fileName + "\"\r\n"
                + "Content-Type: " + mimeType + "\r\n\r\n";
        os.write(header.getBytes(StandardCharsets.UTF_8));
        FileInputStream fis = new FileInputStream(file);
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) >= 0) {
                os.write(buf, 0, n);
            }
        } finally {
            fis.close();
        }
        os.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private static String readAll(InputStream is) throws IOException {
        if (is == null) return "";
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) >= 0) baos.write(buf, 0, n);
        } finally {
            is.close();
        }
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * Generates a dedicated meeting/topic memo for segments tagged with topicTitle and syncs to Desktop.
     */
    static UploadJob.SyncResult generateAndSyncTopicMemo(Context ctx, String day, String topicTitle) {
        if (topicTitle == null || topicTitle.trim().isEmpty()) {
            return generateAndSyncDailyVoiceSummary(ctx, day, true);
        }
        String cleanTopic = topicTitle.trim();
        processPendingForDay(ctx, day);
        List<VoiceStore.Segment> all = VoiceStore.loadSegments(ctx, day);
        List<VoiceStore.Segment> matched = new java.util.ArrayList<VoiceStore.Segment>();
        StringBuilder body = new StringBuilder();
        for (VoiceStore.Segment seg : all) {
            if (seg != null && cleanTopic.equals(seg.topic) && seg.text != null && !seg.text.trim().isEmpty()) {
                matched.add(seg);
                body.append("[").append(VoiceStore.formatClockTime(seg.timestampMs)).append("]");
                if (seg.speaker != null && !seg.speaker.isEmpty()) {
                    body.append(" 【").append(seg.speaker).append("】");
                }
                if (seg.pinned) body.append(" [重点]");
                body.append(" ").append(seg.text.trim()).append("\n");
            }
        }
        if (matched.isEmpty()) {
            return new UploadJob.SyncResult(true, "专题「" + cleanTopic + "」暂无已转写内容");
        }
        AppConfig cfg = AppConfig.get(ctx);
        String memo = "";
        if (cfg.isLlmEnabled() && cfg.hasLlmCredentials()) {
            try {
                String sys = "你是 ArkMind 会议与专题纪要助手。请根据带说话人标签的真实原话，生成结构化中文专题纪要："
                        + "## 专题概览 / ## 核心结论与共识 / ## 分工与后续行动 / ## 关键原话摘录。绝不编造未提及信息。";
                memo = LlmClient.stripCodeFences(LlmClient.complete(
                        cfg.getLlmBaseUrl(), cfg.getLlmModel(), cfg.getLlmApiKey(),
                        cfg.getLlmApiFormat(), sys,
                        "专题：" + cleanTopic + "\n日期：" + day + "\n\n原话：\n" + trimForLlm(body.toString(), 14000),
                        1800)).trim();
            } catch (Exception e) {
                memo = "> （大模型整理暂不可用：" + LlmClient.explain(e) + "）";
            }
        }
        StringBuilder doc = new StringBuilder();
        doc.append("# ").append(day).append(" 专题纪要：").append(cleanTopic).append("\n\n");
        if (!memo.isEmpty()) doc.append(memo).append("\n\n");
        doc.append(VoiceStore.buildRawTranscriptMarkdown(day, matched));
        String md = doc.toString();

        // Also refresh the full daily voice summary & sync to Desktop
        UploadJob.SyncResult dailyRes = generateAndSyncDailyVoiceSummary(ctx, day, true);
        if (cfg.hasWebdav()) {
            try {
                String topicDirUrl = SyncPathResolver.resolveWebDavCategoryUrl(
                        cfg.getWebdavUrl(), SyncPathResolver.CAT_VOICE);
                String safeName = cleanTopic.replaceAll("[^a-zA-Z0-9\u4e00-\u9fa5_-]+", "_");
                WebDavClient.uploadMarkdown(
                        topicDirUrl, cfg.getWebdavUser(), cfg.getWebdavPass(),
                        day + "_专题_" + safeName + ".md", md);
            } catch (Exception ignored) {
            }
        }
        return new UploadJob.SyncResult(dailyRes.ok,
                "专题「" + cleanTopic + "」纪要已生成（" + matched.size() + " 段）· " + dailyRes.message);
    }

    static final class AskResult {
        final boolean ok;
        final String answer;
        final List<VoiceStore.Segment> citations;

        AskResult(boolean ok, String answer, List<VoiceStore.Segment> citations) {
            this.ok = ok;
            this.answer = answer == null ? "" : answer;
            this.citations = citations == null ? new java.util.ArrayList<VoiceStore.Segment>() : citations;
        }
    }

    /**
     * TaoSheng-style "AI 问问": searches across all saved daily voice transcripts and answers with verbatim citations.
     */
    static AskResult askVoiceMemory(Context ctx, String question) {
        if (question == null || question.trim().isEmpty()) {
            return new AskResult(false, "请输入想反查的问题", null);
        }
        String q = question.trim();
        List<VoiceStore.Segment> matched = VoiceStore.searchSegments(ctx, q);
        if (matched.isEmpty()) {
            // Fall back to keyword-split search + recent 2 days context
            String[] tokens = q.split("[\\s，。！？?、：:]+");
            java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<String>();
            for (String tok : tokens) {
                if (tok.length() < 2) continue;
                for (VoiceStore.Segment s : VoiceStore.searchSegments(ctx, tok)) {
                    if (seen.add(s.id)) matched.add(s);
                    if (matched.size() >= 25) break;
                }
            }
            if (matched.isEmpty()) {
                List<String> days = VoiceStore.listAvailableDays(ctx);
                for (int i = days.size() - 1; i >= Math.max(0, days.size() - 3); i--) {
                    List<VoiceStore.Segment> segs = VoiceStore.loadSegments(ctx, days.get(i));
                    for (int j = segs.size() - 1; j >= 0 && matched.size() < 30; j--) {
                        VoiceStore.Segment s = segs.get(j);
                        if (s.text != null && !s.text.trim().isEmpty()) matched.add(s);
                    }
                }
            }
        }
        if (matched.isEmpty()) {
            return new AskResult(true, "本地语音记忆库中暂无已转写的原话记录。", matched);
        }
        AppConfig cfg = AppConfig.get(ctx);
        if (!cfg.isLlmEnabled() || !cfg.hasLlmCredentials()) {
            return new AskResult(true,
                    "已找到 " + matched.size() + " 条相关原话（配置大模型后可直接 AI 总结回答）。", matched);
        }
        StringBuilder ctxBuf = new StringBuilder();
        for (int i = 0; i < Math.min(30, matched.size()); i++) {
            VoiceStore.Segment s = matched.get(i);
            ctxBuf.append("[").append(s.day).append(" ").append(VoiceStore.formatClockTime(s.timestampMs)).append("]");
            if (s.speaker != null && !s.speaker.isEmpty()) ctxBuf.append(" 【").append(s.speaker).append("】");
            if (s.topic != null && !s.topic.isEmpty()) ctxBuf.append(" [").append(s.topic).append("]");
            if (s.mediaPlayback) ctxBuf.append(" [外放]");
            ctxBuf.append(" ").append(s.text).append("\n");
        }
        try {
            String sys = "你是 ArkMind 个人语音记忆问答助手。请严格基于下面提供的带时间戳语音原话回答用户问题，"
                    + "每条结论务必注明对应的日期与时间点（如 [2026-12-16 14:20]），如果原话中没有提到，直接诚实说明未找到，绝不编造。";
            String ans = LlmClient.stripCodeFences(LlmClient.complete(
                    cfg.getLlmBaseUrl(), cfg.getLlmModel(), cfg.getLlmApiKey(), cfg.getLlmApiFormat(),
                    sys, "用户问题：" + q + "\n\n相关原话：\n" + trimForLlm(ctxBuf.toString(), 12000), 1200)).trim();
            return new AskResult(true, ans, matched);
        } catch (Exception e) {
            return new AskResult(false, "AI 问问失败：" + LlmClient.explain(e), matched);
        }
    }

    /**
     * TaoSheng-style Skill Cards: runs a preset or custom prompt over recent voice transcripts.
     */
    static UploadJob.SyncResult runVoiceSkill(
            Context ctx, String skillTitle, String skillInstruction, int lookbackDays, boolean syncToDesktop) {
        AppConfig cfg = AppConfig.get(ctx);
        if (!cfg.isLlmEnabled() || !cfg.hasLlmCredentials()) {
            return new UploadJob.SyncResult(false, "请先在设置 → AI 大模型中配置 API Key");
        }
        List<String> days = VoiceStore.listAvailableDays(ctx);
        int startIdx = Math.max(0, days.size() - Math.max(1, lookbackDays));
        StringBuilder corpus = new StringBuilder();
        int count = 0;
        for (int i = startIdx; i < days.size(); i++) {
            String d = days.get(i);
            for (VoiceStore.Segment s : VoiceStore.loadSegments(ctx, d)) {
                if (s == null || s.text == null || s.text.trim().isEmpty()) continue;
                count++;
                corpus.append("[").append(d).append(" ").append(VoiceStore.formatClockTime(s.timestampMs)).append("]");
                if (s.speaker != null && !s.speaker.isEmpty()) corpus.append(" 【").append(s.speaker).append("】");
                if (s.topic != null && !s.topic.isEmpty()) corpus.append(" [").append(s.topic).append("]");
                corpus.append(" ").append(s.text.trim()).append("\n");
            }
        }
        if (count == 0) {
            return new UploadJob.SyncResult(false, "最近 " + lookbackDays + " 天暂无已转写的语音原话");
        }
        try {
            String sys = "你是 ArkMind 语音技能卡片引擎，正在执行技能「" + skillTitle + "」。请严格依据真实原话输出清晰、精炼的中文 Markdown，不编造内容。";
            String out = LlmClient.stripCodeFences(LlmClient.complete(
                    cfg.getLlmBaseUrl(), cfg.getLlmModel(), cfg.getLlmApiKey(), cfg.getLlmApiFormat(),
                    sys, "技能要求：" + skillInstruction + "\n\n语音原话（共 " + count + " 段）：\n"
                            + trimForLlm(corpus.toString(), 14000), 1800)).trim();
            if (syncToDesktop && cfg.hasWebdav()) {
                try {
                    String dirUrl = SyncPathResolver.resolveWebDavCategoryUrl(
                            cfg.getWebdavUrl(), SyncPathResolver.CAT_VOICE);
                    String safe = skillTitle.replaceAll("[^a-zA-Z0-9\u4e00-\u9fa5_-]+", "_");
                    WebDavClient.uploadMarkdown(
                            dirUrl, cfg.getWebdavUser(), cfg.getWebdavPass(),
                            VoiceStore.todayString() + "_技能_" + safe + ".md",
                            "# " + VoiceStore.todayString() + " · " + skillTitle + "\n\n" + out + "\n");
                } catch (Exception ignored) {}
            }
            return new UploadJob.SyncResult(true, out);
        } catch (Exception e) {
            return new UploadJob.SyncResult(false, "技能执行失败：" + LlmClient.explain(e));
        }
    }
}
