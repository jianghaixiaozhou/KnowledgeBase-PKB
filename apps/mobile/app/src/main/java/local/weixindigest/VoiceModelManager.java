package local.weixindigest;

import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Downloads and manages on-device Sherpa-ONNX models (Silero VAD + SenseVoiceSmall int8)
 * with China-friendly mirrors and automatic fallback.
 */
public final class VoiceModelManager {
    public interface ProgressListener {
        void onProgress(String stage, int percent, long downloadedBytes, long totalBytes);
    }

    private static final String[] SILERO_VAD_URLS = new String[] {
            "https://modelscope.cn/models/pengzhendong/silero-vad/resolve/master/silero_vad.onnx",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"
    };

    private static final String[] SENSEVOICE_MODEL_URLS = new String[] {
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx",
            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx"
    };

    private static final String[] SENSEVOICE_TOKENS_URLS = new String[] {
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt",
            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt"
    };

    private static final long MIN_SILERO_BYTES = 500_000L;
    private static final long MIN_SENSEVOICE_MODEL_BYTES = 50_000_000L;
    private static final String[] SPEAKER_MODEL_URLS = new String[] {
            "https://hf-mirror.com/csukuangfj/speaker-embedding-models/resolve/main/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx"
    };
    private static final long MIN_TOKENS_BYTES = 10_000L;
    private static final long MIN_SPEAKER_BYTES = 10_000_000L;

    private static final AtomicBoolean sDownloading = new AtomicBoolean(false);

    private VoiceModelManager() {}

    static File modelsRoot(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), "asr_models");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static File sileroVadFile(Context ctx) {
        return new File(modelsRoot(ctx), "silero_vad.onnx");
    }

    static File senseVoiceDir(Context ctx) {
        File dir = new File(modelsRoot(ctx), "sensevoice");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static File senseVoiceModelFile(Context ctx) {
        return new File(senseVoiceDir(ctx), "model.int8.onnx");
    }

    static File senseVoiceTokensFile(Context ctx) {
        return new File(senseVoiceDir(ctx), "tokens.txt");
    }

    static File speakerModelFile(Context ctx) {
        return new File(modelsRoot(ctx), "campplus_zh.onnx");
    }

    static boolean isSpeakerModelReady(Context ctx) {
        File f = speakerModelFile(ctx);
        return f.isFile() && f.length() >= MIN_SPEAKER_BYTES;
    }

    static boolean areAllModelsReady(Context ctx) {
        return isSileroVadReady(ctx) && isSenseVoiceReady(ctx) && isSpeakerModelReady(ctx);
    }

    static boolean isSileroVadReady(Context ctx) {
        File f = sileroVadFile(ctx);
        return f.isFile() && f.length() >= MIN_SILERO_BYTES;
    }

    static boolean isSenseVoiceReady(Context ctx) {
        File m = senseVoiceModelFile(ctx);
        File t = senseVoiceTokensFile(ctx);
        return m.isFile() && m.length() >= MIN_SENSEVOICE_MODEL_BYTES
                && t.isFile() && t.length() >= MIN_TOKENS_BYTES;
    }

    static boolean isDownloading() {
        return sDownloading.get();
    }

    static long installedTotalBytes(Context ctx) {
        long sum = 0;
        File[] files = new File[] {
                sileroVadFile(ctx), senseVoiceModelFile(ctx), senseVoiceTokensFile(ctx), speakerModelFile(ctx)
        };
        for (File f : files) {
            if (f.isFile()) sum += f.length();
        }
        return sum;
    }

    static String statusSummary(Context ctx) {
        boolean vad = isSileroVadReady(ctx);
        boolean asr = isSenseVoiceReady(ctx);
        boolean spk = isSpeakerModelReady(ctx);
        if (vad && asr && spk) {
            long mb = Math.max(1L, installedTotalBytes(ctx) / (1024L * 1024L));
            return "离线模型已全部就绪（Silero VAD + SenseVoice + CAM++ 声纹认人，约 " + mb + " MB）";
        }
        if (vad && asr) {
            return "VAD 与 SenseVoice 已就绪，点下方可补齐 CAM++ 声纹认人模型（约 28 MB）";
        }
        if (asr) {
            return "SenseVoice 已就绪（Silero VAD 待补全）";
        }
        if (vad) {
            return "Silero VAD 已就绪，SenseVoice 转写模型尚未下载";
        }
        return "尚未下载本地离线模型（约 230 MB，支持国内镜像一键下载）";
    }

    static void deleteAllModels(Context ctx) {
        SherpaOnnxEngine.releaseRecognizer();
        deleteQuietly(sileroVadFile(ctx));
        deleteQuietly(senseVoiceModelFile(ctx));
        deleteQuietly(senseVoiceTokensFile(ctx));
        deleteQuietly(speakerModelFile(ctx));
    }

    static void downloadAllModels(Context ctx, AtomicBoolean cancelFlag, ProgressListener listener) throws IOException {
        if (!sDownloading.compareAndSet(false, true)) {
            throw new IOException("模型正在下载中，请稍候");
        }
        try {
            if (!isSileroVadReady(ctx)) {
                downloadWithMirrors(
                        SILERO_VAD_URLS, sileroVadFile(ctx), MIN_SILERO_BYTES,
                        "下载 Silero VAD 人声检测模型", cancelFlag, listener);
            }
            if (cancelFlag != null && cancelFlag.get()) {
                throw new IOException("已取消下载");
            }
            if (!senseVoiceTokensFile(ctx).isFile() || senseVoiceTokensFile(ctx).length() < MIN_TOKENS_BYTES) {
                downloadWithMirrors(
                        SENSEVOICE_TOKENS_URLS, senseVoiceTokensFile(ctx), MIN_TOKENS_BYTES,
                        "下载 SenseVoice 词表", cancelFlag, listener);
            }
            if (cancelFlag != null && cancelFlag.get()) {
                throw new IOException("已取消下载");
            }
            if (!senseVoiceModelFile(ctx).isFile() || senseVoiceModelFile(ctx).length() < MIN_SENSEVOICE_MODEL_BYTES) {
                downloadWithMirrors(
                        SENSEVOICE_MODEL_URLS, senseVoiceModelFile(ctx), MIN_SENSEVOICE_MODEL_BYTES,
                        "下载 SenseVoice int8 离线模型", cancelFlag, listener);
            }
            if (cancelFlag != null && cancelFlag.get()) {
                throw new IOException("已取消下载");
            }
            if (!isSpeakerModelReady(ctx)) {
                downloadWithMirrors(
                        SPEAKER_MODEL_URLS, speakerModelFile(ctx), MIN_SPEAKER_BYTES,
                        "下载 CAM++ 中文声纹认人模型", cancelFlag, listener);
            }
            if (listener != null) {
                listener.onProgress("本地模型全部就绪", 100, installedTotalBytes(ctx), installedTotalBytes(ctx));
            }
        } finally {
            sDownloading.set(false);
        }
    }

    private static void downloadWithMirrors(
            String[] urls, File target, long minBytes, String stage,
            AtomicBoolean cancelFlag, ProgressListener listener) throws IOException {
        IOException lastErr = null;
        for (int i = 0; i < urls.length; i++) {
            if (cancelFlag != null && cancelFlag.get()) {
                throw new IOException("已取消下载");
            }
            try {
                downloadSingle(urls[i], target, minBytes, stage, cancelFlag, listener);
                return;
            } catch (IOException e) {
                lastErr = e;
            }
        }
        throw lastErr != null ? lastErr : new IOException(stage + " 失败");
    }

    private static void downloadSingle(
            String urlStr, File target, long minBytes, String stage,
            AtomicBoolean cancelFlag, ProgressListener listener) throws IOException {
        File part = new File(target.getParentFile(), target.getName() + ".part");
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(30_000);
            conn.setRequestProperty("User-Agent", "ArkMind-Mobile/4.0");
            int code = conn.getResponseCode();
            // Handle cross-protocol redirects (http <-> https) manually if needed
            int redirects = 0;
            while ((code == 301 || code == 302 || code == 303 || code == 307 || code == 308) && redirects < 5) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) break;
                conn = (HttpURLConnection) new URL(loc).openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15_000);
                conn.setReadTimeout(30_000);
                conn.setRequestProperty("User-Agent", "ArkMind-Mobile/4.0");
                code = conn.getResponseCode();
                redirects++;
            }
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " (" + urlStr + ")");
            }
            long total = conn.getContentLengthLong();
            InputStream is = conn.getInputStream();
            FileOutputStream fos = new FileOutputStream(part);
            long downloaded = 0;
            long lastNotifyMs = 0;
            try {
                byte[] buf = new byte[32768];
                int n;
                while ((n = is.read(buf)) >= 0) {
                    if (cancelFlag != null && cancelFlag.get()) {
                        throw new IOException("已取消下载");
                    }
                    fos.write(buf, 0, n);
                    downloaded += n;
                    long now = System.currentTimeMillis();
                    if (listener != null && (now - lastNotifyMs >= 250 || downloaded == total)) {
                        int pct = total > 0 ? (int) Math.min(99, (downloaded * 100L) / total) : 0;
                        listener.onProgress(stage, pct, downloaded, total);
                        lastNotifyMs = now;
                    }
                }
                fos.flush();
            } finally {
                try { fos.close(); } catch (Exception ignored) {}
                try { is.close(); } catch (Exception ignored) {}
            }
            if (downloaded < minBytes) {
                deleteQuietly(part);
                throw new IOException("下载文件不完整（仅 " + downloaded + " 字节）");
            }
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            if (!part.renameTo(target)) {
                throw new IOException("保存模型文件失败：" + target.getName());
            }
        } catch (IOException e) {
            deleteQuietly(part);
            throw e;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void deleteQuietly(File f) {
        if (f != null && f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }
}
