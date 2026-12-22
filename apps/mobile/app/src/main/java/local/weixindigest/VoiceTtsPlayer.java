package local.weixindigest;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Zero-config free system TextToSpeech player tailored for real-time voice calls.
 * Cleans Markdown formatting, splits replies into natural spoken sentences so the first
 * sentence starts speaking immediately, and supports instant barge-in interruption.
 */
final class VoiceTtsPlayer {
    private final Object lock = new Object();
    private TextToSpeech tts;
    private boolean ready = false;
    private boolean released = false;
    private volatile boolean speaking = false;
    private float speechRate = 1.08f;

    private final AtomicInteger generation = new AtomicInteger(0);
    private String lastUtteranceId = "";
    private Runnable pendingAllDone;

    private String queuedTextBeforeInit;
    private Runnable queuedCallbackBeforeInit;

    VoiceTtsPlayer(Context ctx) {
        Context appCtx = ctx.getApplicationContext();
        try {
            tts = new TextToSpeech(appCtx, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    String toSpeak = null;
                    Runnable cb = null;
                    synchronized (lock) {
                        if (released || tts == null) return;
                        if (status == TextToSpeech.SUCCESS) {
                            configureVoiceLocked();
                            ready = true;
                            toSpeak = queuedTextBeforeInit;
                            cb = queuedCallbackBeforeInit;
                            queuedTextBeforeInit = null;
                            queuedCallbackBeforeInit = null;
                        }
                    }
                    if (toSpeak != null) {
                        speak(toSpeak, cb);
                    } else if (cb != null) {
                        cb.run();
                    }
                }
            });
        } catch (Throwable ignored) {
            ready = false;
        }
    }

    private void configureVoiceLocked() {
        if (tts == null) return;
        try {
            int res = tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                res = tts.setLanguage(Locale.CHINESE);
            }
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.getDefault());
            }
        } catch (Throwable ignored) {
        }
        try {
            tts.setSpeechRate(speechRate);
            tts.setPitch(1.0f);
        } catch (Throwable ignored) {
        }
        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            tts.setAudioAttributes(attrs);
        } catch (Throwable ignored) {
        }
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String utteranceId) {
                speaking = true;
            }

            @Override
            public void onDone(String utteranceId) {
                handleUtteranceFinished(utteranceId);
            }

            @Override
            @SuppressWarnings("deprecation")
            public void onError(String utteranceId) {
                handleUtteranceFinished(utteranceId);
            }

            @Override
            public void onError(String utteranceId, int errorCode) {
                handleUtteranceFinished(utteranceId);
            }
        });
    }

    private void handleUtteranceFinished(String utteranceId) {
        Runnable cb = null;
        synchronized (lock) {
            if (utteranceId != null && utteranceId.equals(lastUtteranceId)) {
                speaking = false;
                cb = pendingAllDone;
                pendingAllDone = null;
            }
        }
        if (cb != null) {
            try {
                cb.run();
            } catch (Throwable ignored) {
            }
        }
    }

    boolean isReady() {
        synchronized (lock) {
            return ready && !released;
        }
    }

    boolean isSpeaking() {
        return speaking;
    }

    void setSpeechRate(float rate) {
        float clamped = Math.max(0.75f, Math.min(1.6f, rate));
        synchronized (lock) {
            speechRate = clamped;
            if (ready && tts != null) {
                try {
                    tts.setSpeechRate(speechRate);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    void speak(String rawText, Runnable onAllDone) {
        String cleaned = stripMarkdownForSpeech(rawText);
        if (cleaned.isEmpty()) {
            if (onAllDone != null) onAllDone.run();
            return;
        }
        List<String> chunks = splitIntoSentences(cleaned);
        if (chunks.isEmpty()) {
            if (onAllDone != null) onAllDone.run();
            return;
        }

        int gen = generation.incrementAndGet();
        synchronized (lock) {
            if (released) {
                if (onAllDone != null) onAllDone.run();
                return;
            }
            if (!ready || tts == null) {
                queuedTextBeforeInit = cleaned;
                queuedCallbackBeforeInit = onAllDone;
                return;
            }
            pendingAllDone = onAllDone;
            speaking = true;
            lastUtteranceId = "arkcall_" + gen + "_" + (chunks.size() - 1);

            Bundle params = new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);

            for (int i = 0; i < chunks.size(); i++) {
                String uid = "arkcall_" + gen + "_" + i;
                int mode = (i == 0) ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
                try {
                    tts.speak(chunks.get(i), mode, params, uid);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    void stop() {
        generation.incrementAndGet();
        synchronized (lock) {
            speaking = false;
            lastUtteranceId = "";
            pendingAllDone = null;
            queuedTextBeforeInit = null;
            queuedCallbackBeforeInit = null;
            if (tts != null) {
                try {
                    tts.stop();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    void release() {
        generation.incrementAndGet();
        synchronized (lock) {
            released = true;
            ready = false;
            speaking = false;
            pendingAllDone = null;
            queuedTextBeforeInit = null;
            queuedCallbackBeforeInit = null;
            if (tts != null) {
                try {
                    tts.stop();
                    tts.shutdown();
                } catch (Throwable ignored) {
                }
                tts = null;
            }
        }
    }

    static String stripMarkdownForSpeech(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        // Remove fenced code blocks
        s = s.replaceAll("(?s)```.*?```", " ");
        // Replace markdown links [label](url) -> label
        s = s.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
        // Remove bare URLs
        s = s.replaceAll("https?://\\S+", "");
        // Remove citation markers like [1], [1.2]
        s = s.replaceAll("\\[\\d+(?:\\.\\d+)*\\]", "");
        // Remove heading markers, blockquotes, list bullets
        s = s.replaceAll("(?m)^\\s{0,3}#{1,6}\\s+", "");
        s = s.replaceAll("(?m)^\\s*>\\s?", "");
        s = s.replaceAll("(?m)^\\s*[-*•+]\\s+", "");
        // Remove inline formatting symbols
        s = s.replace("**", "").replace("__", "").replace("`", "").replace("~~", "");
        s = s.replace("|", "，");
        // Collapse repeated spaces and newlines
        s = s.replaceAll("[ \\t]+", " ");
        s = s.replaceAll("\\n{2,}", "\n");
        return s.trim();
    }

    static List<String> splitIntoSentences(String text) {
        List<String> result = new ArrayList<String>();
        if (text == null || text.trim().isEmpty()) return result;
        StringBuilder cur = new StringBuilder();
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            cur.append(c);
            boolean boundary = (c == '。' || c == '！' || c == '？' || c == '!' || c == '?'
                    || c == '\n' || c == '；' || c == ';');
            boolean longComma = (c == '，' || c == ',') && cur.length() >= 48;
            boolean hardLimit = cur.length() >= 110;
            if (boundary || longComma || hardLimit) {
                String piece = cur.toString().trim();
                if (!piece.isEmpty()) {
                    result.add(piece);
                }
                cur.setLength(0);
            }
        }
        String tail = cur.toString().trim();
        if (!tail.isEmpty()) {
            result.add(tail);
        }
        return result;
    }
}
