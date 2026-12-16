package local.weixindigest;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import java.io.File;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * All-day foreground microphone capture service inspired by TaoSheng:
 * - Uses Silero VAD ONNX (when downloaded) or adaptive pure-Java VAD fallback so silence writes zero disk.
 * - Keeps a short pre-roll ring buffer so the start of utterances is never clipped.
 * - Automatically pauses during phone calls and configured quiet hours.
 * - Saves 16kHz mono WAV segments to VoiceStore and triggers on-device SenseVoice transcription.
 */
public final class VoiceCaptureService extends Service {
    static final String ACTION_START = "local.weixindigest.VOICE_CAPTURE_START";
    static final String ACTION_STOP = "local.weixindigest.VOICE_CAPTURE_STOP";
    static final String ACTION_TOGGLE_PAUSE = "local.weixindigest.VOICE_CAPTURE_TOGGLE_PAUSE";
    static final String ACTION_PIN_NEXT = "local.weixindigest.VOICE_CAPTURE_PIN_NEXT";

    private static final String CHANNEL_ID = "arkmind_voice_capture";
    private static final int NOTIFICATION_ID = 3902;
    private static final int SAMPLE_RATE = 16000;
    private static final int FRAME_SAMPLES = 512; // 32ms @ 16kHz (matches Silero VAD window)
    private static final int MAX_SEGMENT_SAMPLES = SAMPLE_RATE * 45; // 45s max per clip
    private static final int MIN_SEGMENT_SAMPLES = SAMPLE_RATE / 2;  // 0.5s min clip
    private static final int PRE_ROLL_SAMPLES = SAMPLE_RATE * 2 / 5; // 0.4s pre-roll

    private static volatile boolean sRunning = false;
    private static volatile boolean sPaused = false;
    private static volatile boolean sUsingSileroVad = false;
    private static volatile String sActiveTopic = "";
    private static final AtomicBoolean sPinNextSegment = new AtomicBoolean(false);
    private static final AtomicInteger sSessionSegments = new AtomicInteger(0);
    private static volatile Runnable sStatusListener;

    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private Thread captureThread;
    private PowerManager.WakeLock wakeLock;

    static boolean isRunning() {
        return sRunning;
    }

    static boolean isPaused() {
        return sPaused;
    }

    static boolean isUsingSileroVad() {
        return sUsingSileroVad;
    }

    static String getActiveTopic() { return sActiveTopic; }

    static void setActiveTopic(String topic) {
        sActiveTopic = topic == null ? "" : topic.trim();
        notifyStatusChanged();
    }

    static int getSessionSegmentCount() {
        return sSessionSegments.get();
    }

    static void setStatusListener(Runnable listener) {
        sStatusListener = listener;
    }

    static void start(Context ctx) {
        Intent i = new Intent(ctx, VoiceCaptureService.class);
        i.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    static void stop(Context ctx) {
        Intent i = new Intent(ctx, VoiceCaptureService.class);
        i.setAction(ACTION_STOP);
        ctx.startService(i);
    }

    static void togglePause(Context ctx) {
        Intent i = new Intent(ctx, VoiceCaptureService.class);
        i.setAction(ACTION_TOGGLE_PAUSE);
        ctx.startService(i);
    }

    static void pinMoment(Context ctx) {
        // Mark the latest captured segment as pinned, and also arm pin for the next utterance
        String day = VoiceStore.todayString();
        VoiceStore.pinLatestSegment(ctx, day);
        sPinNextSegment.set(true);
        notifyStatusChanged();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            stopCapture();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE_PAUSE.equals(action)) {
            sPaused = !sPaused;
            updateNotification();
            notifyStatusChanged();
            return START_STICKY;
        }
        if (ACTION_PIN_NEXT.equals(action)) {
            pinMoment(this);
            updateNotification();
            return START_STICKY;
        }

        ensureNotificationChannel();
        Notification notif = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIFICATION_ID, notif);
        }

        if (!sRunning) {
            startCaptureLoop();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopCapture();
        super.onDestroy();
    }

    private void startCaptureLoop() {
        stopRequested.set(false);
        sPaused = false;
        sRunning = true;
        sSessionSegments.set(0);
        acquireWakeLock();

        captureThread = new Thread(new Runnable() {
            @Override
            public void run() {
                runAudioLoop();
            }
        }, "ArkMindVoiceCapture");
        captureThread.start();
        notifyStatusChanged();
    }

    private void stopCapture() {
        stopRequested.set(true);
        sRunning = false;
        sPaused = false;
        if (captureThread != null) {
            try {
                captureThread.interrupt();
                captureThread.join(1200);
            } catch (Exception ignored) {
            }
            captureThread = null;
        }
        releaseWakeLock();
        notifyStatusChanged();
    }

    private void runAudioLoop() {
        AudioRecord recorder = null;
        SherpaOnnxEngine.VadSession sileroVad = null;
        VoiceVadFilter fallbackVad = new VoiceVadFilter();
        AppConfig cfg = AppConfig.get(this);

        try {
            int minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufBytes = Math.max(minBuf * 2, FRAME_SAMPLES * 2 * 8);
            recorder = openAudioRecord(bufBytes);
            if (recorder == null || recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                cfg.setVoiceLastStatus("麦克风初始化失败，请检查录音权限");
                sRunning = false;
                notifyStatusChanged();
                stopSelf();
                return;
            }

            sileroVad = SherpaOnnxEngine.tryOpenSileroVad(this);
            sUsingSileroVad = (sileroVad != null);
            cfg.setVoiceLastStatus(sUsingSileroVad
                    ? "全天收音运行中（Silero VAD 本机人声检测）"
                    : "全天收音运行中（轻量 VAD，下载本地模型后自动升级 Silero VAD）");
            updateNotification();
            notifyStatusChanged();

            recorder.startRecording();

            short[] frame = new short[FRAME_SAMPLES];
            float[] floatFrame = new float[FRAME_SAMPLES];
            short[] preRoll = new short[PRE_ROLL_SAMPLES];
            int preRollPos = 0;
            boolean preRollFilled = false;

            short[] speechBuf = new short[MAX_SEGMENT_SAMPLES];
            int speechLen = 0;
            boolean wasInSpeech = false;
            long speechStartMs = 0L;
            long lastStateCheckMs = 0L;
            long lastSleepDbSampleMs = 0L;

            AudioManager audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

            while (!stopRequested.get()) {
                int read = recorder.read(frame, 0, FRAME_SAMPLES);
                if (read <= 0) {
                    try { Thread.sleep(20); } catch (InterruptedException ignored) { break; }
                    continue;
                }

                long now = System.currentTimeMillis();
                // Periodically check pause / quiet hours / active phone call
                if (now - lastStateCheckMs >= 1500) {
                    lastStateCheckMs = now;
                    boolean inCall = audioManager != null
                            && (audioManager.getMode() == AudioManager.MODE_IN_CALL
                            || audioManager.getMode() == AudioManager.MODE_RINGTONE);
                    boolean sleepModeNow = cfg.isVoiceSleepMonitorEnabled() && isQuietHourNow(cfg);
                    boolean quietNow = isQuietHourNow(cfg) && !sleepModeNow;
                    if (sleepModeNow && now - lastSleepDbSampleMs >= 60_000L) {
                        lastSleepDbSampleMs = now;
                        VoiceSleepMonitor.recordDbSample(
                                this, VoiceStore.todayString(), VoiceSleepMonitor.computeApproxDb(frame, read));
                    }
                    if (sPaused || inCall || quietNow) {
                        if (speechLen >= MIN_SEGMENT_SAMPLES) {
                            commitSegment(speechBuf, speechLen, speechStartMs);
                            speechLen = 0;
                            wasInSpeech = false;
                        }
                        try { Thread.sleep(250); } catch (InterruptedException ignored) { break; }
                        continue;
                    }
                }

                if (sileroVad != null) {
                    for (int i = 0; i < read; i++) {
                        floatFrame[i] = frame[i] / 32768.0f;
                    }
                    float[] chunk = (read == FRAME_SAMPLES) ? floatFrame : java.util.Arrays.copyOf(floatFrame, read);
                    List<float[]> segments = sileroVad.acceptAndPopSegments(chunk);
                    for (float[] segFloats : segments) {
                        if (segFloats.length >= MIN_SEGMENT_SAMPLES) {
                            short[] pcm = floatsToShorts(segFloats);
                            long estStart = now - (pcm.length * 1000L / SAMPLE_RATE);
                            commitSegment(pcm, pcm.length, estStart);
                        }
                    }
                } else {
                    boolean inSpeech = fallbackVad.processFrame(frame, read);
                    if (inSpeech && !wasInSpeech) {
                        // Copy pre-roll buffer so initial syllable is preserved
                        speechLen = 0;
                        speechStartMs = now - 400L;
                        if (preRollFilled) {
                            int tail = PRE_ROLL_SAMPLES - preRollPos;
                            System.arraycopy(preRoll, preRollPos, speechBuf, 0, tail);
                            System.arraycopy(preRoll, 0, speechBuf, tail, preRollPos);
                            speechLen = PRE_ROLL_SAMPLES;
                        } else if (preRollPos > 0) {
                            System.arraycopy(preRoll, 0, speechBuf, 0, preRollPos);
                            speechLen = preRollPos;
                        }
                    }

                    if (inSpeech) {
                        int copy = Math.min(read, MAX_SEGMENT_SAMPLES - speechLen);
                        if (copy > 0) {
                            System.arraycopy(frame, 0, speechBuf, speechLen, copy);
                            speechLen += copy;
                        }
                        if (speechLen >= MAX_SEGMENT_SAMPLES) {
                            commitSegment(speechBuf, speechLen, speechStartMs);
                            speechLen = 0;
                            speechStartMs = now;
                        }
                    } else {
                        if (wasInSpeech && speechLen >= MIN_SEGMENT_SAMPLES) {
                            commitSegment(speechBuf, speechLen, speechStartMs);
                            speechLen = 0;
                        }
                        // Maintain circular pre-roll buffer during silence
                        for (int i = 0; i < read; i++) {
                            preRoll[preRollPos] = frame[i];
                            preRollPos++;
                            if (preRollPos >= PRE_ROLL_SAMPLES) {
                                preRollPos = 0;
                                preRollFilled = true;
                            }
                        }
                    }
                    wasInSpeech = inSpeech;
                }
            }

            // Flush any trailing speech when stopping
            if (sileroVad != null) {
                List<float[]> tailSegs = sileroVad.flushAndPopSegments();
                for (float[] segFloats : tailSegs) {
                    if (segFloats.length >= MIN_SEGMENT_SAMPLES) {
                        short[] pcm = floatsToShorts(segFloats);
                        long estStart = System.currentTimeMillis() - (pcm.length * 1000L / SAMPLE_RATE);
                        commitSegment(pcm, pcm.length, estStart);
                    }
                }
            } else if (speechLen >= MIN_SEGMENT_SAMPLES) {
                commitSegment(speechBuf, speechLen, speechStartMs);
            }
        } catch (Throwable t) {
            cfg.setVoiceLastStatus("收音异常停止：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
        } finally {
            if (sileroVad != null) sileroVad.release();
            if (recorder != null) {
                try { recorder.stop(); } catch (Throwable ignored) {}
                try { recorder.release(); } catch (Throwable ignored) {}
            }
            sRunning = false;
            sUsingSileroVad = false;
            notifyStatusChanged();
        }
    }

    private void commitSegment(short[] pcm, int sampleCount, long startMs) {
        try {
            String day = VoiceStore.todayString();
            File dir = VoiceStore.audioDirForDay(this, day);
            File wav = new File(dir, "seg_" + startMs + ".wav");
            VoiceStore.writeWav16kMono(wav, pcm, sampleCount);
            int durationMs = (int) ((sampleCount * 1000L) / SAMPLE_RATE);
            AppConfig cfg = AppConfig.get(this);
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            boolean playingMedia = (am != null && am.isMusicActive());
            String pbPolicy = cfg.getVoicePlaybackPolicy();
            if (playingMedia && AppConfig.PLAYBACK_SKIP.equals(pbPolicy)) {
                //noinspection ResultOfMethodCallIgnored
                wav.delete();
                return;
            }
            boolean markMedia = playingMedia && AppConfig.PLAYBACK_TAG.equals(pbPolicy);
            boolean sleepModeNow = cfg.isVoiceSleepMonitorEnabled() && isQuietHourNow(cfg);
            if (sleepModeNow) {
                int peakDb = VoiceSleepMonitor.computeApproxDb(pcm, sampleCount);
                String txt = "";
                try {
                    if (VoiceModelManager.isSenseVoiceReady(this)) {
                        txt = SherpaOnnxEngine.transcribeWavLocally(this, wav);
                    }
                } catch (Throwable ignored) {}
                String evType = VoiceSleepMonitor.classifySleepBurst(durationMs, peakDb, txt);
                VoiceSleepMonitor.addEvent(this, day, startMs, evType, peakDb, txt, wav.getAbsolutePath());
                updateNotification();
                notifyStatusChanged();
                return;
            }
            boolean pinned = sPinNextSegment.getAndSet(false);
            VoiceStore.addPendingSegment(this, day, startMs, durationMs, wav, pinned, sActiveTopic, markMedia);
            sSessionSegments.incrementAndGet();
            updateNotification();
            notifyStatusChanged();
            VoiceTranscriber.triggerPendingTranscription(this, day);
        } catch (Throwable ignored) {
        }
    }

    private AudioRecord openAudioRecord(int bufBytes) {
        int[] sources = new int[] {
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC
        };
        for (int src : sources) {
            try {
                AudioRecord rec = new AudioRecord(
                        src, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, bufBytes);
                if (rec.getState() == AudioRecord.STATE_INITIALIZED) {
                    return rec;
                }
                rec.release();
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static boolean isQuietHourNow(AppConfig cfg) {
        if (!cfg.isVoiceQuietEnabled()) return false;
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        return VoiceVadFilter.isWithinQuietHours(
                hour, cfg.getVoiceQuietStartHour(), cfg.getVoiceQuietEndHour());
    }

    private static short[] floatsToShorts(float[] floats) {
        short[] out = new short[floats.length];
        for (int i = 0; i < floats.length; i++) {
            float v = floats[i] * 32767.0f;
            if (v > 32767.0f) v = 32767.0f;
            if (v < -32768.0f) v = -32768.0f;
            out[i] = (short) v;
        }
        return out;
    }

    private void acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ArkMind:VoiceCapture");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
            wakeLock = null;
        } catch (Throwable ignored) {
        }
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "全天语音收音", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("ArkMind 全天人声检测与本地转写服务");
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, SetupActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 3902, openIntent,
                Build.VERSION.SDK_INT >= 23
                        ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                        : PendingIntent.FLAG_UPDATE_CURRENT);

        String title = sPaused ? "ArkMind 全天收音（已暂停）" : "ArkMind 全天收音中";
        String body = (sUsingSileroVad ? "Silero VAD 监听中" : "轻量 VAD 监听中")
                + " · 本次已捕获 " + sSessionSegments.get() + " 段人声";

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return b.setContentTitle(title)
                .setContentText(body)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .setContentIntent(openPi)
                .build();
    }

    private void updateNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && sRunning) {
                nm.notify(NOTIFICATION_ID, buildNotification());
            }
        } catch (Throwable ignored) {
        }
    }

    private static void notifyStatusChanged() {
        Runnable r = sStatusListener;
        if (r != null) {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        }
    }
}
