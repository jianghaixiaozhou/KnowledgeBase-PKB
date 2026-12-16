package local.weixindigest;

import android.content.Context;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.SpeechSegment;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Native Sherpa-ONNX wrapper for on-device Silero VAD and SenseVoiceSmall int8 transcription.
 * Gracefully degrades if the device ABI does not support arm64-v8a native libraries.
 */
public final class SherpaOnnxEngine {
    private static final Object REC_LOCK = new Object();
    private static OfflineRecognizer sRecognizer;
    private static String sLoadedModelPath = "";

    private SherpaOnnxEngine() {}

    static final class VadSession {
        private Vad vad;

        VadSession(String sileroModelPath) {
            SileroVadModelConfig silero = new SileroVadModelConfig();
            silero.setModel(sileroModelPath);
            silero.setThreshold(0.5f);
            silero.setMinSilenceDuration(1.4f);
            silero.setMinSpeechDuration(0.3f);
            silero.setWindowSize(512);
            silero.setMaxSpeechDuration(35.0f);

            VadModelConfig cfg = new VadModelConfig();
            cfg.setSileroVadModelConfig(silero);
            cfg.setSampleRate(16000);
            cfg.setNumThreads(1);
            cfg.setProvider("cpu");
            cfg.setDebug(false);

            this.vad = new Vad(null, cfg);
        }

        List<float[]> acceptAndPopSegments(float[] samples) {
            List<float[]> out = new ArrayList<float[]>();
            if (vad == null || samples == null || samples.length == 0) return out;
            vad.acceptWaveform(samples);
            while (!vad.empty()) {
                SpeechSegment seg = vad.front();
                if (seg != null && seg.getSamples() != null && seg.getSamples().length > 0) {
                    out.add(seg.getSamples());
                }
                vad.pop();
            }
            return out;
        }

        List<float[]> flushAndPopSegments() {
            List<float[]> out = new ArrayList<float[]>();
            if (vad == null) return out;
            vad.flush();
            while (!vad.empty()) {
                SpeechSegment seg = vad.front();
                if (seg != null && seg.getSamples() != null && seg.getSamples().length > 0) {
                    out.add(seg.getSamples());
                }
                vad.pop();
            }
            return out;
        }

        void release() {
            if (vad != null) {
                try {
                    vad.release();
                } catch (Throwable ignored) {
                }
                vad = null;
            }
        }
    }

    static VadSession tryOpenSileroVad(Context ctx) {
        if (!VoiceModelManager.isSileroVadReady(ctx)) return null;
        try {
            return new VadSession(VoiceModelManager.sileroVadFile(ctx).getAbsolutePath());
        } catch (Throwable ignored) {
            return null;
        }
    }

    static String transcribeWavLocally(Context ctx, File wavFile) throws Exception {
        if (!VoiceModelManager.isSenseVoiceReady(ctx)) {
            throw new IllegalStateException("本地 SenseVoice 模型尚未下载，请先在全天收音卡片点击下载");
        }
        float[] samples = VoiceStore.readWav16kMonoAsFloats(wavFile);
        if (samples.length < 1600) {
            return "";
        }
        synchronized (REC_LOCK) {
            OfflineRecognizer rec = ensureRecognizerLocked(ctx);
            OfflineStream stream = rec.createStream();
            try {
                stream.acceptWaveform(samples, 16000);
                rec.decode(stream);
                OfflineRecognizerResult res = rec.getResult(stream);
                String raw = res == null ? "" : res.getText();
                return cleanSenseVoiceOutput(raw);
            } finally {
                try {
                    stream.release();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static OfflineRecognizer ensureRecognizerLocked(Context ctx) {
        String modelPath = VoiceModelManager.senseVoiceModelFile(ctx).getAbsolutePath();
        String tokensPath = VoiceModelManager.senseVoiceTokensFile(ctx).getAbsolutePath();
        if (sRecognizer != null && modelPath.equals(sLoadedModelPath)) {
            return sRecognizer;
        }
        releaseRecognizerLocked();
        int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));

        OfflineSenseVoiceModelConfig sv = new OfflineSenseVoiceModelConfig();
        sv.setModel(modelPath);
        sv.setLanguage("auto");
        sv.setUseInverseTextNormalization(true);

        OfflineModelConfig modelCfg = new OfflineModelConfig();
        modelCfg.setSenseVoice(sv);
        modelCfg.setTokens(tokensPath);
        modelCfg.setNumThreads(threads);
        modelCfg.setProvider("cpu");
        modelCfg.setDebug(false);

        OfflineRecognizerConfig recCfg = new OfflineRecognizerConfig();
        recCfg.setModelConfig(modelCfg);
        recCfg.setDecodingMethod("greedy_search");

        sRecognizer = new OfflineRecognizer(null, recCfg);
        sLoadedModelPath = modelPath;
        return sRecognizer;
    }

    static void releaseRecognizer() {
        synchronized (REC_LOCK) {
            releaseRecognizerLocked();
        }
    }

    private static void releaseRecognizerLocked() {
        if (sRecognizer != null) {
            try {
                sRecognizer.release();
            } catch (Throwable ignored) {
            }
            sRecognizer = null;
            sLoadedModelPath = "";
        }
    }

    /**
     * Strips SenseVoice special metadata tokens such as <|zh|>, <|NEUTRAL|>, <|Speech|>, <|withitn|>.
     */
    public static String cleanSenseVoiceOutput(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String cleaned = raw.replaceAll("<\\|[^|<>]+\\|>", " ");
        cleaned = cleaned.replaceAll("\\s+", " ").trim();
        return cleaned;
    }
}
