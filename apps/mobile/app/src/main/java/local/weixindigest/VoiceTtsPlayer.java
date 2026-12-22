package local.weixindigest;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Zero-config free system TextToSpeech player tailored for real-time voice calls.
 * Supports curated male/female voice presets (combining installed system zh-CN voices
 * with natural pitch/rate tuning), Markdown cleanup, sentence streaming, and instant barge-in.
 */
final class VoiceTtsPlayer {

    static final String PRESET_FEMALE_BRIGHT = "female_bright";
    static final String PRESET_FEMALE_WARM = "female_warm";
    static final String PRESET_MALE_CALM = "male_calm";
    static final String PRESET_MALE_ENERGETIC = "male_energetic";

    static final String[][] PRESETS = new String[][] {
            { PRESET_FEMALE_BRIGHT, "清亮女声", "清晰自然 · 语速轻快" },
            { PRESET_FEMALE_WARM, "温柔女声", "柔和舒缓 · 适合长聊" },
            { PRESET_MALE_CALM, "沉稳男声", "低沉稳重 · 播报清晰" },
            { PRESET_MALE_ENERGETIC, "活力男声", "干练利落 · 节奏紧凑" }
    };

    private static final String PREF_NAME = "arkmind_voice_call_prefs";
    private static final String KEY_VOICE_PRESET = "voice_preset";

    private final Context appCtx;
    private final Object lock = new Object();
    private TextToSpeech tts;
    private boolean ready = false;
    private boolean released = false;
    private volatile boolean speaking = false;

    private String currentPreset = PRESET_FEMALE_BRIGHT;
    private final List<Voice> zhVoices = new ArrayList<Voice>();

    private final AtomicInteger generation = new AtomicInteger(0);
    private String lastUtteranceId = "";
    private Runnable pendingAllDone;

    private String queuedTextBeforeInit;
    private Runnable queuedCallbackBeforeInit;

    VoiceTtsPlayer(Context ctx) {
        this.appCtx = ctx.getApplicationContext();
        this.currentPreset = loadSavedPreset(this.appCtx);
        try {
            tts = new TextToSpeech(this.appCtx, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    String toSpeak = null;
                    Runnable cb = null;
                    synchronized (lock) {
                        if (released || tts == null) return;
                        if (status == TextToSpeech.SUCCESS) {
                            configureBaseLocked();
                            discoverChineseVoicesLocked();
                            applyPresetLocked(currentPreset);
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

    static String loadSavedPreset(Context ctx) {
        try {
            SharedPreferences sp = ctx.getApplicationContext()
                    .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            String saved = sp.getString(KEY_VOICE_PRESET, PRESET_FEMALE_BRIGHT);
            for (String[] p : PRESETS) {
                if (p[0].equals(saved)) return saved;
            }
        } catch (Throwable ignored) {
        }
        return PRESET_FEMALE_BRIGHT;
    }

    static String presetDisplayName(String presetId) {
        for (String[] p : PRESETS) {
            if (p[0].equals(presetId)) return p[1];
        }
        return "清亮女声";
    }

    String getCurrentPreset() {
        synchronized (lock) {
            return currentPreset;
        }
    }

    void setVoicePreset(String presetId) {
        String valid = PRESET_FEMALE_BRIGHT;
        for (String[] p : PRESETS) {
            if (p[0].equals(presetId)) {
                valid = p[0];
                break;
            }
        }
        try {
            appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_VOICE_PRESET, valid)
                    .apply();
        } catch (Throwable ignored) {
        }
        synchronized (lock) {
            currentPreset = valid;
            if (ready && tts != null) {
                applyPresetLocked(valid);
            }
        }
    }

    void previewPreset(String presetId, Runnable onDone) {
        setVoicePreset(presetId);
        String sample;
        if (PRESET_MALE_CALM.equals(presetId)) {
            sample = "你好，我是沉稳男声，随时帮你检索个人知识库。";
        } else if (PRESET_MALE_ENERGETIC.equals(presetId)) {
            sample = "你好，我是活力男声，有什么想法直接说。";
        } else if (PRESET_FEMALE_WARM.equals(presetId)) {
            sample = "你好，我是温柔女声，我们可以慢慢聊你的知识库。";
        } else {
            sample = "你好，我是清亮女声，随时为你检索知识库。";
        }
        speak(sample, onDone);
    }

    private void configureBaseLocked() {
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

    private void discoverChineseVoicesLocked() {
        zhVoices.clear();
        if (tts == null) return;
        try {
            Set<Voice> all = tts.getVoices();
            if (all == null) return;
            for (Voice v : all) {
                if (v == null || v.getLocale() == null) continue;
                String lang = v.getLocale().getLanguage();
                if ("zh".equalsIgnoreCase(lang) && !v.isNetworkConnectionRequired()) {
                    zhVoices.add(v);
                }
            }
            // If no offline zh voice found, allow any zh voice
            if (zhVoices.isEmpty()) {
                for (Voice v : all) {
                    if (v == null || v.getLocale() == null) continue;
                    if ("zh".equalsIgnoreCase(v.getLocale().getLanguage())) {
                        zhVoices.add(v);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private Voice findMatchingSystemVoiceLocked(boolean wantMale, boolean preferAlt) {
        if (zhVoices.isEmpty()) return null;
        List<Voice> matched = new ArrayList<Voice>();
        for (Voice v : zhVoices) {
            String n = v.getName() == null ? "" : v.getName().toLowerCase(Locale.US);
            boolean looksMale = n.contains("male") && !n.contains("female")
                    || n.contains("-m-") || n.contains("_m_") || n.contains("man")
                    || n.contains("boy") || n.contains("cjd") || n.contains("yufeng")
                    || n.contains("kangkang") || n.contains("yunxi") || n.contains("yunyang");
            boolean looksFemale = n.contains("female") || n.contains("-f-") || n.contains("_f_")
                    || n.contains("woman") || n.contains("girl") || n.contains("xiaoxiao")
                    || n.contains("xiaoyi") || n.contains("yaoyao") || n.contains("huihui")
                    || n.contains("cmn-cn-x-ccc") || n.contains("cmn-cn-x-cce");
            if (wantMale && looksMale) {
                matched.add(v);
            } else if (!wantMale && looksFemale) {
                matched.add(v);
            }
        }
        if (!matched.isEmpty()) {
            return matched.get(preferAlt && matched.size() > 1 ? 1 : 0);
        }
        return null;
    }

    private void applyPresetLocked(String presetId) {
        if (tts == null) return;
        boolean wantMale = PRESET_MALE_CALM.equals(presetId) || PRESET_MALE_ENERGETIC.equals(presetId);
        boolean preferAlt = PRESET_FEMALE_WARM.equals(presetId) || PRESET_MALE_ENERGETIC.equals(presetId);

        Voice picked = findMatchingSystemVoiceLocked(wantMale, preferAlt);
        boolean hasDistinctMaleVoice = (wantMale && picked != null);

        if (picked != null) {
            try {
                tts.setVoice(picked);
            } catch (Throwable ignored) {
            }
        } else {
            try {
                tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
            } catch (Throwable ignored) {
            }
        }

        float pitch;
        float rate;
        if (PRESET_FEMALE_WARM.equals(presetId)) {
            pitch = 0.96f;
            rate = 0.98f;
        } else if (PRESET_MALE_CALM.equals(presetId)) {
            pitch = hasDistinctMaleVoice ? 0.95f : 0.76f;
            rate = 1.02f;
        } else if (PRESET_MALE_ENERGETIC.equals(presetId)) {
            pitch = hasDistinctMaleVoice ? 1.04f : 0.84f;
            rate = 1.14f;
        } else {
            // PRESET_FEMALE_BRIGHT
            pitch = 1.06f;
            rate = 1.08f;
        }

        try {
            tts.setPitch(pitch);
            tts.setSpeechRate(rate);
        } catch (Throwable ignored) {
        }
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
        s = s.replaceAll("(?s)```.*?```", " ");
        s = s.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
        s = s.replaceAll("https?://\\S+", "");
        s = s.replaceAll("\\[\\d+(?:\\.\\d+)*\\]", "");
        s = s.replaceAll("(?m)^\\s{0,3}#{1,6}\\s+", "");
        s = s.replaceAll("(?m)^\\s*>\\s?", "");
        s = s.replaceAll("(?m)^\\s*[-*•+]\\s+", "");
        s = s.replace("**", "").replace("__", "").replace("`", "").replace("~~", "");
        s = s.replace("|", "，");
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
