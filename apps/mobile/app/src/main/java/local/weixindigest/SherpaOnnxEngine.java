package local.weixindigest;

import android.content.Context;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig;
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
    private static final Object SPK_LOCK = new Object();
    private static SpeakerEmbeddingExtractor sSpeakerExtractor;
    private static String sLoadedSpeakerPath = "";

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

    static final class TranscribeResult {
        final String text;
        final boolean hasBgmMedia;
        TranscribeResult(String text, boolean hasBgmMedia) {
            this.text = text == null ? "" : text;
            this.hasBgmMedia = hasBgmMedia;
        }
    }

    static String transcribeWavLocally(Context ctx, File wavFile) throws Exception {
        return transcribeWavLocallyDetailed(ctx, wavFile).text;
    }

    static String transcribeFloat16kLocally(Context ctx, float[] samples) throws Exception {
        if (!VoiceModelManager.isSenseVoiceReady(ctx)) {
            throw new IllegalStateException("本地 SenseVoice 语音模型尚未下载，请先在「记录 → 语音」下载本地模型");
        }
        if (samples == null || samples.length < 1600) {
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

    static String transcribePcm16kLocally(Context ctx, short[] pcm, int count) throws Exception {
        if (!VoiceModelManager.isSenseVoiceReady(ctx)) {
            throw new IllegalStateException("本地 SenseVoice 语音模型尚未下载，请先在「记录 → 语音」下载本地模型");
        }
        if (pcm == null || count < 1600) {
            return "";
        }
        int n = Math.min(count, pcm.length);
        float[] samples = new float[n];
        for (int i = 0; i < n; i++) {
            samples[i] = pcm[i] / 32768.0f;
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

    static TranscribeResult transcribeWavLocallyDetailed(Context ctx, File wavFile) throws Exception {
        if (!VoiceModelManager.isSenseVoiceReady(ctx)) {
            throw new IllegalStateException("本地 SenseVoice 模型尚未下载，请先在全天收音卡片点击下载");
        }
        float[] samples = VoiceStore.readWav16kMonoAsFloats(wavFile);
        if (samples.length < 1600) {
            return new TranscribeResult("", false);
        }
        synchronized (REC_LOCK) {
            OfflineRecognizer rec = ensureRecognizerLocked(ctx);
            OfflineStream stream = rec.createStream();
            try {
                stream.acceptWaveform(samples, 16000);
                rec.decode(stream);
                OfflineRecognizerResult res = rec.getResult(stream);
                String raw = res == null ? "" : res.getText();
                boolean hasBgm = detectMediaAudioTag(raw);
                return new TranscribeResult(cleanSenseVoiceOutput(raw), hasBgm);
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
        synchronized (SPK_LOCK) {
            releaseSpeakerExtractorLocked();
        }
    }

    /**
     * Extracts a normalized CAM++ speaker embedding vector from a 16kHz mono WAV clip.
     * Returns null if the speaker model is not downloaded or audio is too short (< 0.8s).
     */
    static float[] extractSpeakerEmbedding(Context ctx, File wavFile) {
        if (wavFile == null || !wavFile.isFile() || !VoiceModelManager.isSpeakerModelReady(ctx)) {
            return null;
        }
        try {
            float[] samples = VoiceStore.readWav16kMonoAsFloats(wavFile);
            if (samples.length < 12800) { // < 0.8s is too short for reliable voiceprint
                return null;
            }
            synchronized (SPK_LOCK) {
                SpeakerEmbeddingExtractor extractor = ensureSpeakerExtractorLocked(ctx);
                if (extractor == null) return null;
                OnlineStream stream = extractor.createStream();
                try {
                    stream.acceptWaveform(samples, 16000);
                    stream.inputFinished();
                    if (!extractor.isReady(stream)) return null;
                    float[] emb = extractor.compute(stream);
                    return (emb != null && emb.length > 0) ? VoiceprintStore.l2Normalize(emb) : null;
                } finally {
                    try { stream.release(); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static SpeakerEmbeddingExtractor ensureSpeakerExtractorLocked(Context ctx) {
        String path = VoiceModelManager.speakerModelFile(ctx).getAbsolutePath();
        if (sSpeakerExtractor != null && path.equals(sLoadedSpeakerPath)) {
            return sSpeakerExtractor;
        }
        releaseSpeakerExtractorLocked();
        SpeakerEmbeddingExtractorConfig cfg = new SpeakerEmbeddingExtractorConfig(path, 2, false, "cpu");
        sSpeakerExtractor = new SpeakerEmbeddingExtractor(null, cfg);
        sLoadedSpeakerPath = path;
        return sSpeakerExtractor;
    }

    private static void releaseSpeakerExtractorLocked() {
        if (sSpeakerExtractor != null) {
            try { sSpeakerExtractor.release(); } catch (Throwable ignored) {}
            sSpeakerExtractor = null;
            sLoadedSpeakerPath = "";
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
    public static boolean detectMediaAudioTag(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        String lower = raw.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("<|bgm|>") || lower.contains("<|applause|>");
    }

    public static String cleanSenseVoiceOutput(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String cleaned = raw.replaceAll("<\\|[^|<>]+\\|>", " ");
        cleaned = cleaned.replaceAll("\\s+", " ").trim();
        return cleaned;
    }
}
