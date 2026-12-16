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
                    if (!useCloud) {
                        text = SherpaOnnxEngine.transcribeWavLocally(ctx, wav);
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
                        VoiceStore.markTranscribed(ctx, day, seg.id, text, usedEngine);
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
        if (!aiSummary.isEmpty()) {
            doc.append(aiSummary).append("\n\n");
        }
        doc.append(VoiceStore.buildRawTranscriptMarkdown(day, segments));

        String finalMd = doc.toString();
        VoiceStore.saveDailySummary(ctx, day, finalMd);

        if (!uploadToDesktop) {
            return new UploadJob.SyncResult(true, "已生成今日语音总结（" + validCount + " 段原话）");
        }

        boolean lanOk = false;
        boolean davOk = false;
        StringBuilder notes = new StringBuilder();

        if (cfg.hasDesktopApi()) {
            try {
                String path = ArkMindSyncBridge.uploadDailyViaLan(
                        cfg, day, cfg.isOrganizeByYearMonth(), finalMd, DESKTOP_VOICE_SUBDIR);
                lanOk = true;
                notes.append("局域网已同步至 ").append(path);
            } catch (Exception e) {
                notes.append("局域网失败(").append(e.getMessage()).append(")");
            }
        }

        if (cfg.hasWebdav()) {
            try {
                String baseUrl = cfg.getWebdavUrl().trim();
                if (!baseUrl.endsWith("/")) baseUrl = baseUrl + "/";
                String voiceDirUrl = baseUrl + WebDavClient.encodePathSegment("语音日记") + "/";
                WebDavClient.uploadMarkdown(
                        voiceDirUrl, cfg.getWebdavUser(), cfg.getWebdavPass(), day + ".md", finalMd);
                davOk = true;
                if (notes.length() > 0) notes.append("；");
                notes.append("坚果云已同步语音日记/").append(day).append(".md");
            } catch (Exception e) {
                if (notes.length() > 0) notes.append("；");
                notes.append("WebDAV失败(").append(e.getMessage()).append(")");
            }
        }

        if (lanOk || davOk) {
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
}
