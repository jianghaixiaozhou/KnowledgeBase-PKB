package local.weixindigest;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Nighttime sleep sound monitor inspired by TaoSheng:
 * records ambient loudness timeline (dB) and detects snore / cough / sleep-talk events.
 */
public final class VoiceSleepMonitor {
    public static final String TYPE_SNORE = "snore";
    public static final String TYPE_TALK = "talk";
    public static final String TYPE_COUGH = "cough";

    public static final class SleepEvent {
        public final String id;
        public final long timestampMs;
        public final String type; // snore / talk / cough
        public final int peakDb;
        public String transcript;
        public String audioPath;
        public boolean dismissed;

        public SleepEvent(
                String id, long timestampMs, String type, int peakDb,
                String transcript, String audioPath, boolean dismissed) {
            this.id = id == null ? "" : id;
            this.timestampMs = timestampMs;
            this.type = type == null ? TYPE_SNORE : type;
            this.peakDb = peakDb;
            this.transcript = transcript == null ? "" : transcript;
            this.audioPath = audioPath == null ? "" : audioPath;
            this.dismissed = dismissed;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("timestampMs", timestampMs);
                o.put("type", type);
                o.put("peakDb", peakDb);
                o.put("transcript", transcript);
                o.put("audioPath", audioPath);
                o.put("dismissed", dismissed);
            } catch (Exception ignored) {}
            return o;
        }

        public static SleepEvent fromJson(JSONObject o) {
            if (o == null) return null;
            return new SleepEvent(
                    o.optString("id", ""),
                    o.optLong("timestampMs", 0L),
                    o.optString("type", TYPE_SNORE),
                    o.optInt("peakDb", 0),
                    o.optString("transcript", ""),
                    o.optString("audioPath", ""),
                    o.optBoolean("dismissed", false));
        }
    }

    public static final class SleepNightLog {
        public final String day;
        public final List<Integer> dbTimeline; // 1 sample per ~5 min (0-90 dB)
        public final List<SleepEvent> events;

        public SleepNightLog(String day, List<Integer> dbTimeline, List<SleepEvent> events) {
            this.day = day;
            this.dbTimeline = dbTimeline == null ? new ArrayList<Integer>() : dbTimeline;
            this.events = events == null ? new ArrayList<SleepEvent>() : events;
        }
    }

    private static final Object LOCK = new Object();

    private VoiceSleepMonitor() {}

    static File sleepFileForDay(Context ctx, String day) {
        File dir = new File(VoiceStore.rootDir(ctx), "sleep_logs");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return new File(dir, day + ".json");
    }

    static SleepNightLog loadNight(Context ctx, String day) {
        synchronized (LOCK) {
            return loadNightLocked(ctx, day);
        }
    }

    static void recordDbSample(Context ctx, String day, int db) {
        synchronized (LOCK) {
            SleepNightLog log = loadNightLocked(ctx, day);
            log.dbTimeline.add(Math.max(0, Math.min(95, db)));
            while (log.dbTimeline.size() > 160) {
                log.dbTimeline.remove(0);
            }
            saveNightLocked(ctx, log);
        }
    }

    static void addEvent(
            Context ctx, String day, long tsMs, String type, int peakDb, String transcript, String audioPath) {
        synchronized (LOCK) {
            SleepNightLog log = loadNightLocked(ctx, day);
            String id = "slp_" + tsMs + "_" + (int) (Math.random() * 100);
            log.events.add(new SleepEvent(id, tsMs, type, peakDb, transcript, audioPath, false));
            saveNightLocked(ctx, log);
        }
    }

    static void dismissEvent(Context ctx, String day, String eventId) {
        synchronized (LOCK) {
            SleepNightLog log = loadNightLocked(ctx, day);
            for (SleepEvent ev : log.events) {
                if (ev.id.equals(eventId)) {
                    ev.dismissed = true;
                    break;
                }
            }
            saveNightLocked(ctx, log);
        }
    }

    /**
     * Pure-logic classifier for nighttime sound bursts (snore vs sleep-talk vs cough).
     */
    public static String classifySleepBurst(int durationMs, int peakDb, String transcript) {
        String txt = transcript == null ? "" : transcript.trim();
        if (txt.length() >= 2) {
            return TYPE_TALK;
        }
        if (durationMs <= 1200 && peakDb >= 58) {
            return TYPE_COUGH;
        }
        return TYPE_SNORE;
    }

    /**
     * Computes approximate sound pressure level in dB (0-90) from PCM16 samples.
     */
    public static int computeApproxDb(short[] pcm, int count) {
        if (pcm == null || count <= 0) return 0;
        int n = Math.min(count, pcm.length);
        double sumSq = 0.0;
        for (int i = 0; i < n; i++) {
            sumSq += (double) pcm[i] * (double) pcm[i];
        }
        double rms = Math.sqrt(sumSq / n);
        if (rms < 1.0) return 0;
        // Map 16-bit full-scale RMS (32768) roughly to 90 dB SPL
        double db = 20.0 * Math.log10(rms / 32768.0) + 90.0;
        return (int) Math.max(0, Math.min(90, Math.round(db)));
    }

    public static String buildSleepMarkdown(SleepNightLog log) {
        if (log == null) return "";
        int snores = 0;
        int talks = 0;
        int coughs = 0;
        int maxDb = 0;
        StringBuilder evLines = new StringBuilder();
        for (SleepEvent ev : log.events) {
            if (ev == null || ev.dismissed) continue;
            if (ev.peakDb > maxDb) maxDb = ev.peakDb;
            if (TYPE_TALK.equals(ev.type)) {
                talks++;
                evLines.append("- **").append(VoiceStore.formatClockTime(ev.timestampMs))
                        .append("** 🗣️ 梦话（").append(ev.peakDb).append(" dB）：")
                        .append(ev.transcript).append("\n");
            } else if (TYPE_COUGH.equals(ev.type)) {
                coughs++;
            } else {
                snores++;
            }
        }
        if (snores == 0 && talks == 0 && coughs == 0 && log.dbTimeline.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("## 🌙 夜间睡眠声音监测\n\n");
        sb.append("- 鼾声片段：").append(snores).append(" 次 · 梦话：").append(talks)
                .append(" 次 · 咳嗽/短响：").append(coughs).append(" 次");
        if (maxDb > 0) sb.append(" · 最响峰值：").append(maxDb).append(" dB");
        sb.append("\n");
        if (evLines.length() > 0) {
            sb.append("\n### 夜间梦话记录\n").append(evLines);
        }
        return sb.toString();
    }

    private static SleepNightLog loadNightLocked(Context ctx, String day) {
        List<Integer> dbs = new ArrayList<Integer>();
        List<SleepEvent> evs = new ArrayList<SleepEvent>();
        File f = sleepFileForDay(ctx, day);
        if (!f.isFile()) return new SleepNightLog(day, dbs, evs);
        try {
            FileInputStream fis = new FileInputStream(f);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try {
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) >= 0) baos.write(buf, 0, n);
            } finally {
                fis.close();
            }
            JSONObject root = new JSONObject(new String(baos.toByteArray(), StandardCharsets.UTF_8));
            JSONArray dbArr = root.optJSONArray("dbTimeline");
            if (dbArr != null) {
                for (int i = 0; i < dbArr.length(); i++) dbs.add(dbArr.optInt(i, 0));
            }
            JSONArray evArr = root.optJSONArray("events");
            if (evArr != null) {
                for (int i = 0; i < evArr.length(); i++) {
                    SleepEvent ev = SleepEvent.fromJson(evArr.optJSONObject(i));
                    if (ev != null) evs.add(ev);
                }
            }
        } catch (Exception ignored) {}
        return new SleepNightLog(day, dbs, evs);
    }

    private static void saveNightLocked(Context ctx, SleepNightLog log) {
        try {
            JSONObject root = new JSONObject();
            root.put("day", log.day);
            JSONArray dbArr = new JSONArray();
            for (Integer v : log.dbTimeline) dbArr.put(v);
            root.put("dbTimeline", dbArr);
            JSONArray evArr = new JSONArray();
            for (SleepEvent ev : log.events) evArr.put(ev.toJson());
            root.put("events", evArr);
            File target = sleepFileForDay(ctx, log.day);
            FileOutputStream fos = new FileOutputStream(target);
            try {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
                fos.flush();
            } finally {
                fos.close();
            }
        } catch (Exception ignored) {}
    }
}
