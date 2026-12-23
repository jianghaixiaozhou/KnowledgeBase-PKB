package local.weixindigest;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Full-duplex turn-taking voice call engine for ArkMind:
 * 16kHz PCM capture (with AEC/NS) -> Silero/Adaptive VAD endpointing ->
 * Sherpa-ONNX offline SenseVoice ASR -> Desktop SAG2 / Offline RAG -> System TTS playback.
 */
final class VoiceCallEngine {

    enum State {
        IDLE,
        LISTENING,
        TRANSCRIBING,
        THINKING,
        SPEAKING,
        MUTED,
        ERROR
    }

    static final class CallTurn {
        final String userText;
        final String assistantText;
        final String channelLabel;
        final boolean isLiveDesktop;
        final List<String> refTitles;
        final List<String> actionBadges;
        final VoiceCallVisualStage.VisualSpec visualSpec;
        final long timestampMs;

        CallTurn(
                String userText,
                String assistantText,
                String channelLabel,
                boolean isLiveDesktop,
                List<String> refTitles,
                List<String> actionBadges,
                VoiceCallVisualStage.VisualSpec visualSpec,
                long timestampMs) {
            this.userText = userText == null ? "" : userText;
            this.assistantText = assistantText == null ? "" : assistantText;
            this.channelLabel = channelLabel == null ? "" : channelLabel;
            this.isLiveDesktop = isLiveDesktop;
            this.refTitles = refTitles == null ? new ArrayList<String>() : refTitles;
            this.actionBadges = actionBadges == null ? new ArrayList<String>() : actionBadges;
            this.visualSpec = visualSpec;
            this.timestampMs = timestampMs;
        }
    }

    interface Listener {
        void onStateChanged(State state, String statusHint);
        void onAudioLevel(float level);
        void onUserTranscript(String text);
        void onAssistantReply(CallTurn turn);
        void onError(String message);
    }

    private static final int SAMPLE_RATE = 16000;
    private static final int FRAME_SAMPLES = 512; // 32ms @ 16kHz
    private static final int PRE_ROLL_SAMPLES = SAMPLE_RATE * 35 / 100; // 0.35s
    private static final int MIN_SPEECH_SAMPLES = SAMPLE_RATE * 35 / 100; // 0.35s
    private static final int MAX_SPEECH_SAMPLES = SAMPLE_RATE * 25; // 25s max per turn
    private static final int SILERO_END_SILENCE_FRAMES = 34; // ~1.08s conversational pause

    private final Context appCtx;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final VoiceTtsPlayer ttsPlayer;
    private final ExecutorService workerExecutor = Executors.newSingleThreadExecutor();

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean muted = new AtomicBoolean(false);
    private final AtomicBoolean resetVadRequested = new AtomicBoolean(false);
    private final AtomicBoolean archived = new AtomicBoolean(false);
    private final AtomicInteger turnToken = new AtomicInteger(0);

    private volatile State currentState = State.IDLE;
    private Thread captureThread;
    private long callStartMs = 0L;

    private final List<CallTurn> turns = new ArrayList<CallTurn>();
    private final List<String[]> historyTurns = new ArrayList<String[]>();

    VoiceCallEngine(Context ctx, Listener listener) {
        this.appCtx = ctx.getApplicationContext();
        this.listener = listener;
        this.ttsPlayer = new VoiceTtsPlayer(this.appCtx);
    }

    void start() {
        if (!running.compareAndSet(false, true)) return;
        callStartMs = System.currentTimeMillis();
        muted.set(false);
        setState(State.LISTENING, "正在聆听，请直接说话…");

        captureThread = new Thread(new Runnable() {
            @Override
            public void run() {
                runCaptureLoop();
            }
        }, "ArkMindVoiceCallCapture");
        captureThread.start();
    }

    void stop() {
        running.set(false);
        turnToken.incrementAndGet();
        ttsPlayer.stop();
        if (captureThread != null) {
            try {
                captureThread.interrupt();
                captureThread.join(1000);
            } catch (Exception ignored) {
            }
            captureThread = null;
        }
        ttsPlayer.release();
        workerExecutor.shutdownNow();
        currentState = State.IDLE;
    }

    void setMuted(boolean mute) {
        muted.set(mute);
        if (mute) {
            if (currentState == State.LISTENING) {
                setState(State.MUTED, "已静音，点击取消静音继续对话");
            }
        } else {
            if (currentState == State.MUTED) {
                resetVadRequested.set(true);
                setState(State.LISTENING, "正在聆听，请直接说话…");
            }
        }
    }

    boolean isMuted() {
        return muted.get();
    }

    State getState() {
        return currentState;
    }

    long getCallStartMs() {
        return callStartMs;
    }

    String getVoicePreset() {
        return ttsPlayer.getCurrentPreset();
    }

    void previewVoicePreset(String presetId) {
        if (!running.get()) {
            ttsPlayer.setVoicePreset(presetId);
            return;
        }
        final int token = turnToken.incrementAndGet();
        setState(State.SPEAKING, "正在试听「" + VoiceTtsPlayer.presetDisplayName(presetId) + "」…");
        ttsPlayer.previewPreset(presetId, new Runnable() {
            @Override
            public void run() {
                resumeListeningIfCurrent(token);
            }
        });
    }

    int getTurnCount() {
        synchronized (turns) {
            return turns.size();
        }
    }

    /**
     * Immediately interrupts current TTS playback or in-flight request and resumes listening.
     */
    void interruptAndListen() {
        if (!running.get()) return;
        turnToken.incrementAndGet();
        ttsPlayer.stop();
        resetVadRequested.set(true);
        if (muted.get()) {
            setState(State.MUTED, "已打断（当前静音）");
        } else {
            setState(State.LISTENING, "已打断，请继续说…");
        }
    }

    /**
     * Allows sending a typed question inside the call screen (useful in noisy environments or without offline ASR).
     */
    void submitTextQuestion(final String text) {
        if (!running.get()) return;
        final String clean = text == null ? "" : text.trim();
        if (clean.isEmpty()) return;
        final int token = turnToken.incrementAndGet();
        ttsPlayer.stop();
        workerExecutor.execute(new Runnable() {
            @Override
            public void run() {
                handleUserText(clean, token);
            }
        });
    }

    /**
     * Saves the full voice call Q&A log into today's VoiceStore so it joins today's timeline & nightly digest.
     */
    boolean archiveCallAutomatically() {
        List<CallTurn> snapshot;
        synchronized (turns) {
            if (turns.isEmpty()) return false;
            snapshot = new ArrayList<CallTurn>(turns);
        }
        if (!archived.compareAndSet(false, true)) return false;
        VoiceCallActionBridge.archiveCallMarkdownAsync(appCtx, snapshot, callStartMs);
        VoiceCallActionBridge.reconcileTodosAfterCallAsync(appCtx, snapshot);
        return true;
    }

    boolean saveCallToVoiceStore() {
        List<CallTurn> snapshot;
        synchronized (turns) {
            if (turns.isEmpty()) return false;
            snapshot = new ArrayList<CallTurn>(turns);
        }
        try {
            String day = VoiceStore.todayString();
            long now = System.currentTimeMillis();
            int durMs = (int) Math.max(1000L, now - callStartMs);
            StringBuilder sb = new StringBuilder();
            sb.append("【知识库语音通话（共 ").append(snapshot.size()).append(" 轮）】\n");
            for (int i = 0; i < snapshot.size(); i++) {
                CallTurn t = snapshot.get(i);
                sb.append("问：").append(t.userText).append("\n");
                sb.append("答：").append(t.assistantText);
                if (!t.refTitles.isEmpty()) {
                    sb.append("（引用：").append(joinStrings(t.refTitles, "、")).append("）");
                }
                if (i < snapshot.size() - 1) sb.append("\n");
            }
            VoiceStore.Segment seg = VoiceStore.addPendingSegment(
                    appCtx, day, now, durMs, null, true, "知识库语音通话", false);
            VoiceStore.markTranscribed(appCtx, day, seg.id, sb.toString(), "voice-call", "语音通话", false);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void runCaptureLoop() {
        AudioRecord recorder = null;
        AcousticEchoCanceler aec = null;
        NoiseSuppressor ns = null;
        SherpaOnnxEngine.VadSession sileroVad = null;
        VoiceVadFilter fallbackVad = new VoiceVadFilter();

        try {
            int minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufBytes = Math.max(minBuf * 2, FRAME_SAMPLES * 2 * 8);
            recorder = openRecorder(bufBytes);
            if (recorder == null || recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                notifyError("麦克风启动失败，请确认已授予录音权限并关闭其他占用麦克风的应用");
                setState(State.ERROR, "麦克风不可用");
                return;
            }

            int audioSessionId = recorder.getAudioSessionId();
            try {
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(audioSessionId);
                    if (aec != null) aec.setEnabled(true);
                }
            } catch (Throwable ignored) {
            }
            try {
                if (NoiseSuppressor.isAvailable()) {
                    ns = NoiseSuppressor.create(audioSessionId);
                    if (ns != null) ns.setEnabled(true);
                }
            } catch (Throwable ignored) {
            }

            sileroVad = SherpaOnnxEngine.tryOpenSileroVad(appCtx);
            recorder.startRecording();

            short[] frame = new short[FRAME_SAMPLES];
            float[] floatFrame = new float[FRAME_SAMPLES];
            short[] preRoll = new short[PRE_ROLL_SAMPLES];
            int preRollPos = 0;
            boolean preRollFilled = false;

            short[] speechBuf = new short[MAX_SPEECH_SAMPLES];
            int speechLen = 0;
            boolean inSpeech = false;
            int sileroSpeechStreak = 0;
            int sileroSilenceStreak = 0;
            long lastLevelEmitMs = 0L;

            while (running.get()) {
                int read = recorder.read(frame, 0, FRAME_SAMPLES);
                if (read <= 0) {
                    try { Thread.sleep(15); } catch (InterruptedException ignored) { break; }
                    continue;
                }

                if (resetVadRequested.getAndSet(false)) {
                    inSpeech = false;
                    speechLen = 0;
                    sileroSpeechStreak = 0;
                    sileroSilenceStreak = 0;
                    preRollPos = 0;
                    preRollFilled = false;
                    fallbackVad.reset();
                    if (sileroVad != null) sileroVad.flushAndPopSegments();
                }

                // Only actively listen when in LISTENING state and not muted
                if (muted.get() || currentState != State.LISTENING) {
                    if (inSpeech) {
                        inSpeech = false;
                        speechLen = 0;
                        sileroSpeechStreak = 0;
                        sileroSilenceStreak = 0;
                    }
                    long now = System.currentTimeMillis();
                    if (now - lastLevelEmitMs >= 90) {
                        lastLevelEmitMs = now;
                        emitAudioLevel(0f);
                    }
                    continue;
                }

                // Compute normalized RMS level for visual breathing orb
                long now = System.currentTimeMillis();
                if (now - lastLevelEmitMs >= 60) {
                    lastLevelEmitMs = now;
                    emitAudioLevel(computeNormalizedLevel(frame, read));
                }

                if (sileroVad != null) {
                    for (int i = 0; i < read; i++) {
                        floatFrame[i] = frame[i] / 32768.0f;
                    }
                    List<float[]> popped = sileroVad.acceptAndPopSegments(floatFrame);
                    if (popped != null && !popped.isEmpty()) {
                        final float[] segSamples = popped.get(popped.size() - 1);
                        if (segSamples != null && segSamples.length >= MIN_SPEECH_SAMPLES) {
                            final int token = turnToken.incrementAndGet();
                            setState(State.TRANSCRIBING, "正在识别你的话…");
                            workerExecutor.execute(new Runnable() {
                                @Override
                                public void run() {
                                    handleCapturedFloatUtterance(segSamples, token);
                                }
                            });
                        }
                    }
                    continue;
                }
                boolean frameSpeechNow = fallbackVad.processFrame(frame, read);

                if (!inSpeech && frameSpeechNow) {
                    // Utterance started: flush pre-roll buffer
                    inSpeech = true;
                    speechLen = 0;
                    if (preRollFilled) {
                        int tailLen = PRE_ROLL_SAMPLES - preRollPos;
                        System.arraycopy(preRoll, preRollPos, speechBuf, 0, tailLen);
                        System.arraycopy(preRoll, 0, speechBuf, tailLen, preRollPos);
                        speechLen = PRE_ROLL_SAMPLES;
                    } else if (preRollPos > 0) {
                        System.arraycopy(preRoll, 0, speechBuf, 0, preRollPos);
                        speechLen = preRollPos;
                    }
                }

                if (inSpeech) {
                    int copyLen = Math.min(read, MAX_SPEECH_SAMPLES - speechLen);
                    if (copyLen > 0) {
                        System.arraycopy(frame, 0, speechBuf, speechLen, copyLen);
                        speechLen += copyLen;
                    }
                    boolean reachedMax = (speechLen >= MAX_SPEECH_SAMPLES);
                    if (!frameSpeechNow || reachedMax) {
                        inSpeech = false;
                        if (speechLen >= MIN_SPEECH_SAMPLES) {
                            final short[] utteranceCopy = new short[speechLen];
                            System.arraycopy(speechBuf, 0, utteranceCopy, 0, speechLen);
                            final int capturedLen = speechLen;
                            final int token = turnToken.incrementAndGet();
                            setState(State.TRANSCRIBING, "正在识别你的话…");
                            workerExecutor.execute(new Runnable() {
                                @Override
                                public void run() {
                                    handleCapturedUtterance(utteranceCopy, capturedLen, token);
                                }
                            });
                        }
                        speechLen = 0;
                        preRollPos = 0;
                        preRollFilled = false;
                        fallbackVad.reset();
                        if (sileroVad != null) sileroVad.flushAndPopSegments();
                    }
                } else {
                    // Write into pre-roll ring buffer
                    for (int i = 0; i < read; i++) {
                        preRoll[preRollPos] = frame[i];
                        preRollPos++;
                        if (preRollPos >= PRE_ROLL_SAMPLES) {
                            preRollPos = 0;
                            preRollFilled = true;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            if (running.get()) {
                notifyError("语音采集异常：" + t.getMessage());
                setState(State.ERROR, "语音采集异常");
            }
        } finally {
            if (sileroVad != null) {
                try { sileroVad.release(); } catch (Throwable ignored) {}
            }
            if (aec != null) {
                try { aec.release(); } catch (Throwable ignored) {}
            }
            if (ns != null) {
                try { ns.release(); } catch (Throwable ignored) {}
            }
            if (recorder != null) {
                try { recorder.stop(); } catch (Throwable ignored) {}
                try { recorder.release(); } catch (Throwable ignored) {}
            }
        }
    }

    private AudioRecord openRecorder(int bufBytes) {
        int[] sources = new int[] {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC
        };
        for (int src : sources) {
            try {
                AudioRecord rec = new AudioRecord(
                        src,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufBytes);
                if (rec.getState() == AudioRecord.STATE_INITIALIZED) {
                    return rec;
                }
                rec.release();
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private void handleCapturedFloatUtterance(float[] samples, final int token) {
        if (!running.get() || token != turnToken.get()) return;
        try {
            if (!VoiceModelManager.isSenseVoiceReady(appCtx)) {
                notifyError("本地 SenseVoice 语音识别模型尚未下载，请先在「记录 → 语音」下载离线模型，或直接用下方输入框提问");
                resumeListeningIfCurrent(token);
                return;
            }
            String text = SherpaOnnxEngine.transcribeFloat16kLocally(appCtx, samples);
            AppConfig cfg = AppConfig.get(appCtx);
            String hotwords = cfg.getVoiceHotwords();
            if (hotwords != null && !hotwords.trim().isEmpty()) {
                text = VoiceStore.applyHotwords(text, hotwords);
            }
            text = text == null ? "" : text.trim();
            if (text.isEmpty() || text.length() <= 1) {
                resumeListeningIfCurrent(token);
                return;
            }
            handleUserText(text, token);
        } catch (Throwable t) {
            if (running.get() && token == turnToken.get()) {
                notifyError("语音识别失败：" + t.getMessage());
                resumeListeningIfCurrent(token);
            }
        }
    }

    private void handleCapturedUtterance(short[] pcm, int len, final int token) {
        if (!running.get() || token != turnToken.get()) return;
        try {
            if (!VoiceModelManager.isSenseVoiceReady(appCtx)) {
                notifyError("本地 SenseVoice 语音识别模型尚未下载，请先在「记录 → 语音」下载离线模型，或直接用下方输入框提问");
                resumeListeningIfCurrent(token);
                return;
            }
            String text = SherpaOnnxEngine.transcribePcm16kLocally(appCtx, pcm, len);
            AppConfig cfg = AppConfig.get(appCtx);
            String hotwords = cfg.getVoiceHotwords();
            if (hotwords != null && !hotwords.trim().isEmpty()) {
                text = VoiceStore.applyHotwords(text, hotwords);
            }
            text = text == null ? "" : text.trim();
            if (text.isEmpty() || text.length() <= 1) {
                // Ignore accidental cough/noise
                resumeListeningIfCurrent(token);
                return;
            }
            handleUserText(text, token);
        } catch (Throwable t) {
            if (running.get() && token == turnToken.get()) {
                notifyError("语音识别失败：" + t.getMessage());
                resumeListeningIfCurrent(token);
            }
        }
    }

    private void handleUserText(final String userText, final int token) {
        if (!running.get() || token != turnToken.get()) return;

        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onUserTranscript(userText);
            }
        });

        setState(State.THINKING, "正在检索你的知识库…");

        try {
            List<String[]> historyCopy;
            synchronized (historyTurns) {
                historyCopy = new ArrayList<String[]>(historyTurns);
            }
            ArkMindSyncBridge.QaResult res =
                    ArkMindSyncBridge.askKnowledgeBaseForVoiceCall(appCtx, userText, historyCopy);
            if (!running.get() || token != turnToken.get()) return;

            String rawAnswer = res != null && res.answer != null ? res.answer.trim() : "";
            VoiceCallActionBridge.ActionParseResult actRes =
                    VoiceCallActionBridge.parseAndExecuteActions(appCtx, rawAnswer);
            String spokenAnswer = VoiceTtsPlayer.stripMarkdownForSpeech(actRes.cleanReply);
            if (spokenAnswer.isEmpty()) {
                spokenAnswer = !actRes.executedBadges.isEmpty()
                        ? "好的，已经帮你更新好了。"
                        : "抱歉，我暂时没有在知识库里查到相关内容。";
            }

            List<String> refTitles = new ArrayList<String>();
            String channelLabel = "";
            boolean isLive = false;
            if (res != null && res.search != null) {
                channelLabel = res.search.channelLabel;
                isLive = res.search.isLiveDesktop;
                if (res.search.hits != null) {
                    for (int i = 0; i < res.search.hits.size() && refTitles.size() < 4; i++) {
                        ArkMindSyncBridge.LiveSearchHit h = res.search.hits.get(i);
                        if (h != null && h.title != null && !h.title.trim().isEmpty()) {
                            String title = h.title.trim();
                            if (!refTitles.contains(title)) refTitles.add(title);
                        }
                    }
                }
            }

            final CallTurn turn = new CallTurn(
                    userText, spokenAnswer, channelLabel, isLive, refTitles, actRes.executedBadges, actRes.visualSpec, System.currentTimeMillis());
            synchronized (turns) {
                turns.add(turn);
            }
            synchronized (historyTurns) {
                historyTurns.add(new String[] { userText, spokenAnswer });
                while (historyTurns.size() > 6) {
                    historyTurns.remove(0);
                }
            }

            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (listener != null) listener.onAssistantReply(turn);
                }
            });

            if (!running.get() || token != turnToken.get()) return;
            setState(State.SPEAKING, "正在回答（轻点光圈可随时打断）");
            ttsPlayer.speak(spokenAnswer, new Runnable() {
                @Override
                public void run() {
                    resumeListeningIfCurrent(token);
                }
            });
        } catch (Throwable t) {
            if (!running.get() || token != turnToken.get()) return;
            String msg = t.getMessage() != null ? t.getMessage() : "知识库检索失败";
            notifyError(msg);
            ttsPlayer.speak("抱歉，刚才查知识库出了点问题，你可以再说一遍。", new Runnable() {
                @Override
                public void run() {
                    resumeListeningIfCurrent(token);
                }
            });
        }
    }

    private void resumeListeningIfCurrent(int token) {
        if (!running.get() || token != turnToken.get()) return;
        resetVadRequested.set(true);
        if (muted.get()) {
            setState(State.MUTED, "已静音，点击取消静音继续对话");
        } else {
            setState(State.LISTENING, "正在聆听，请直接说话…");
        }
    }

    private void setState(final State state, final String hint) {
        currentState = state;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onStateChanged(state, hint);
            }
        });
    }

    private void emitAudioLevel(final float level) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onAudioLevel(level);
            }
        });
    }

    private void notifyError(final String msg) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onError(msg);
            }
        });
    }

    private static float computeNormalizedLevel(short[] pcm, int count) {
        if (pcm == null || count <= 0) return 0f;
        double sum = 0.0;
        for (int i = 0; i < count; i++) {
            double v = pcm[i];
            sum += v * v;
        }
        double rms = Math.sqrt(sum / count);
        float norm = (float) ((rms - 150.0) / 3800.0);
        if (norm < 0f) return 0f;
        if (norm > 1f) return 1f;
        return norm;
    }

    private static String joinStrings(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }
}
