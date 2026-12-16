package local.weixindigest;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Local storage for all-day voice capture segments, 16kHz mono WAV clips,
 * and daily voice summary Markdown files.
 */
public final class VoiceStore {
    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_DONE = "done";
    public static final String STATUS_ERROR = "error";

    public static final class Segment {
        public final String id;
        public final String day;
        public final long timestampMs;
        public final int durationMs;
        public String text;
        public boolean edited;
        public boolean starred;
        public boolean pinned;
        public String audioPath;
        public String status;
        public String engine;
        public String errorMsg;
        public String speaker;
        public String topic;
        public boolean mediaPlayback;

        public Segment(
                String id, String day, long timestampMs, int durationMs,
                String text, boolean edited, boolean starred, boolean pinned,
                String audioPath, String status, String engine, String errorMsg) {
            this.id = id == null ? "" : id;
            this.day = day == null ? "" : day;
            this.timestampMs = timestampMs;
            this.durationMs = Math.max(0, durationMs);
            this.text = text == null ? "" : text;
            this.edited = edited;
            this.starred = starred;
            this.pinned = pinned;
            this.audioPath = audioPath == null ? "" : audioPath;
            this.status = status == null ? STATUS_PENDING : status;
            this.engine = engine == null ? "" : engine;
            this.errorMsg = errorMsg == null ? "" : errorMsg;
            this.speaker = "";
            this.topic = "";
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("id", id);
                obj.put("day", day);
                obj.put("timestampMs", timestampMs);
                obj.put("durationMs", durationMs);
                obj.put("text", text);
                obj.put("edited", edited);
                obj.put("starred", starred);
                obj.put("pinned", pinned);
                obj.put("audioPath", audioPath);
                obj.put("status", status);
                obj.put("engine", engine);
                obj.put("errorMsg", errorMsg);
                obj.put("speaker", speaker == null ? "" : speaker);
                obj.put("topic", topic == null ? "" : topic);
                obj.put("mediaPlayback", mediaPlayback);
            } catch (Exception ignored) {
            }
            return obj;
        }

        public static Segment fromJson(JSONObject obj) {
            if (obj == null) return null;
            Segment s = new Segment(
                    obj.optString("id", ""),
                    obj.optString("day", ""),
                    obj.optLong("timestampMs", 0L),
                    obj.optInt("durationMs", 0),
                    obj.optString("text", ""),
                    obj.optBoolean("edited", false),
                    obj.optBoolean("starred", false),
                    obj.optBoolean("pinned", false),
                    obj.optString("audioPath", ""),
                    obj.optString("status", STATUS_PENDING),
                    obj.optString("engine", ""),
                    obj.optString("errorMsg", ""));
            s.speaker = obj.optString("speaker", "");
            s.topic = obj.optString("topic", "");
            s.mediaPlayback = obj.optBoolean("mediaPlayback", false);
            return s;
        }
    }

    private static final Object LOCK = new Object();

    private VoiceStore() {}

    static File rootDir(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), "voice_journal");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static File audioDirForDay(Context ctx, String day) {
        File dir = new File(new File(rootDir(ctx), "audio"), day);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static File transcriptFileForDay(Context ctx, String day) {
        File dir = new File(rootDir(ctx), "transcripts");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return new File(dir, day + ".json");
    }

    static File summaryFileForDay(Context ctx, String day) {
        File dir = new File(rootDir(ctx), "summaries");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return new File(dir, day + ".md");
    }

    static String todayString() {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return fmt.format(new Date());
    }

    static String formatClockTime(long tsMs) {
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return fmt.format(new Date(tsMs));
    }

    static List<Segment> loadSegments(Context ctx, String day) {
        synchronized (LOCK) {
            return loadSegmentsLocked(ctx, day);
        }
    }

    private static List<Segment> loadSegmentsLocked(Context ctx, String day) {
        List<Segment> out = new ArrayList<Segment>();
        File f = transcriptFileForDay(ctx, day);
        if (!f.isFile()) return out;
        try {
            String raw = readUtf8(f);
            if (raw.trim().isEmpty()) return out;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                Segment seg = Segment.fromJson(arr.optJSONObject(i));
                if (seg != null && !seg.id.isEmpty()) {
                    out.add(seg);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void saveSegmentsLocked(Context ctx, String day, List<Segment> list) {
        JSONArray arr = new JSONArray();
        for (Segment seg : list) {
            arr.put(seg.toJson());
        }
        File target = transcriptFileForDay(ctx, day);
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try {
            writeUtf8(tmp, arr.toString());
            if (!tmp.renameTo(target)) {
                writeUtf8(target, arr.toString());
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Exception ignored) {
        }
    }

    static Segment addPendingSegment(
            Context ctx, String day, long timestampMs, int durationMs, File wavFile, boolean pinned) {
        return addPendingSegment(ctx, day, timestampMs, durationMs, wavFile, pinned, "");
    }

    static Segment addPendingSegment(
            Context ctx, String day, long timestampMs, int durationMs, File wavFile, boolean pinned, String topic) {
        return addPendingSegment(ctx, day, timestampMs, durationMs, wavFile, pinned, topic, false);
    }

    static Segment addPendingSegment(
            Context ctx, String day, long timestampMs, int durationMs, File wavFile, boolean pinned, String topic, boolean mediaPlayback) {
        synchronized (LOCK) {
            String id = "v_" + timestampMs + "_" + (int) (Math.random() * 1000);
            Segment seg = new Segment(
                    id, day, timestampMs, durationMs,
                    "", false, false, pinned,
                    wavFile == null ? "" : wavFile.getAbsolutePath(),
                    STATUS_PENDING, "", "");
            seg.topic = topic == null ? "" : topic.trim();
            seg.mediaPlayback = mediaPlayback;
            List<Segment> list = loadSegmentsLocked(ctx, day);
            list.add(seg);
            saveSegmentsLocked(ctx, day, list);
            return seg;
        }
    }

    static void markTranscribed(Context ctx, String day, String id, String text, String engine) {
        markTranscribed(ctx, day, id, text, engine, null);
    }

    static void markTranscribed(Context ctx, String day, String id, String text, String engine, String speaker) {
        markTranscribed(ctx, day, id, text, engine, speaker, false);
    }

    static void markTranscribed(Context ctx, String day, String id, String text, String engine, String speaker, boolean mediaDetected) {
        synchronized (LOCK) {
            List<Segment> list = loadSegmentsLocked(ctx, day);
            for (Segment seg : list) {
                if (seg.id.equals(id)) {
                    seg.text = text == null ? "" : text.trim();
                    seg.status = STATUS_DONE;
                    seg.engine = engine == null ? "" : engine;
                    seg.errorMsg = "";
                    if (speaker != null && !speaker.trim().isEmpty()) seg.speaker = speaker.trim();
                    if (mediaDetected) seg.mediaPlayback = true;
                    break;
                }
            }
            saveSegmentsLocked(ctx, day, list);
        }
    }

    static boolean updateMediaPlayback(Context ctx, String day, String id, boolean isMedia) {
        synchronized (LOCK) {
            List<Segment> list = loadSegmentsLocked(ctx, day);
            boolean updated = false;
            for (Segment seg : list) {
                if (seg.id.equals(id)) {
                    seg.mediaPlayback = isMedia;
                    if (isMedia) {
                        seg.speaker = "";
                    }
                    updated = true;
                    break;
                }
            }
            if (updated) {
                saveSegmentsLocked(ctx, day, list);
            }
            return updated;
        }
    }

    static void markError(Context ctx, String day, String id, String errorMsg) {
        synchronized (LOCK) {
            List<Segment> list = loadSegmentsLocked(ctx, day);
            for (Segment seg : list) {
                if (seg.id.equals(id)) {
                    seg.status = STATUS_ERROR;
                    seg.errorMsg = errorMsg == null ? "" : errorMsg;
                    break;
                }
            }
            saveSegmentsLocked(ctx, day, list);
        }
    }

    static boolean updateText(Context ctx, String day, String id, String newText) {
        synchronized (LOCK) {
            List<Segment> list = loadSegmentsLocked(ctx, day);
            for (Segment seg : list) {
                if (seg.id.equals(id)) {
                    seg.text = newText == null ? "" : newText.trim();
                    seg.edited = true;
                    seg.status = STATUS_DONE;
                    saveSegmentsLocked(ctx, day, list);
                    return true;
                }
            }
            return false;
        }
    }

    static boolean toggleStar(Context ctx, String day, String id) {
        synchronized (LOCK) {
            List<Segment> list = loadSegmentsLocked(ctx, day);
            for (Segment seg : list) {
                if (seg.id.equals(id)) {
                    seg.starred = !seg.starred;
                    saveSegmentsLocked(ctx, day, list);
                    return seg.starred;
                }
            }
            return false;
        }
    }

    static boolean pinLatestSegment(Context ctx, String day) {
        synchronized (LOCK) {
            List<Segment> list = loadSegmentsLocked(ctx, day);
            if (list.isEmpty()) return false;
            Segment last = list.get(list.size() - 1);
            last.pinned = true;
            last.starred = true;
            saveSegmentsLocked(ctx, day, list);
            return true;
        }
    }

    static boolean deleteSegment(Context ctx, String day, String id) {
        synchronized (LOCK) {
            List<Segment> list = loadSegmentsLocked(ctx, day);
            boolean removed = false;
            for (int i = list.size() - 1; i >= 0; i--) {
                Segment seg = list.get(i);
                if (seg.id.equals(id)) {
                    deleteFileQuietly(seg.audioPath);
                    list.remove(i);
                    removed = true;
                    break;
                }
            }
            if (removed) {
                saveSegmentsLocked(ctx, day, list);
            }
            return removed;
        }
    }

    /**
     * Privacy erase: permanently removes segments and WAV audio from the last N minutes.
     */
    static int deleteRecentMinutes(Context ctx, int minutes) {
        synchronized (LOCK) {
            long cutoff = System.currentTimeMillis() - Math.max(1, minutes) * 60_000L;
            String day = todayString();
            List<Segment> list = loadSegmentsLocked(ctx, day);
            int removed = 0;
            for (int i = list.size() - 1; i >= 0; i--) {
                Segment seg = list.get(i);
                if (seg.timestampMs >= cutoff) {
                    deleteFileQuietly(seg.audioPath);
                    list.remove(i);
                    removed++;
                }
            }
            if (removed > 0) {
                saveSegmentsLocked(ctx, day, list);
            }
            return removed;
        }
    }

    static List<Segment> pendingSegments(Context ctx, String day) {
        synchronized (LOCK) {
            List<Segment> all = loadSegmentsLocked(ctx, day);
            List<Segment> out = new ArrayList<Segment>();
            for (Segment seg : all) {
                if (STATUS_PENDING.equals(seg.status) || STATUS_ERROR.equals(seg.status)) {
                    if (seg.audioPath != null && !seg.audioPath.isEmpty() && new File(seg.audioPath).isFile()) {
                        out.add(seg);
                    }
                }
            }
            return out;
        }
    }

    /**
     * Deletes unstarred raw WAV audio older than retentionDays while keeping transcripts intact.
     */
    static int cleanupOldAudio(Context ctx, int retentionDays) {
        synchronized (LOCK) {
            int keepDays = Math.max(1, Math.min(365, retentionDays));
            long cutoffMs = System.currentTimeMillis() - keepDays * 24L * 3600_000L;
            File tDir = new File(rootDir(ctx), "transcripts");
            File[] files = tDir.listFiles();
            if (files == null) return 0;
            int deleted = 0;
            for (File f : files) {
                if (!f.getName().endsWith(".json")) continue;
                String day = f.getName().substring(0, f.getName().length() - 5);
                List<Segment> list = loadSegmentsLocked(ctx, day);
                boolean dirty = false;
                for (Segment seg : list) {
                    if (!seg.starred && !seg.pinned
                            && seg.timestampMs > 0 && seg.timestampMs < cutoffMs
                            && seg.audioPath != null && !seg.audioPath.isEmpty()) {
                        File af = new File(seg.audioPath);
                        if (af.isFile() && af.delete()) {
                            deleted++;
                        }
                        seg.audioPath = "";
                        dirty = true;
                    }
                }
                if (dirty) {
                    saveSegmentsLocked(ctx, day, list);
                }
            }
            return deleted;
        }
    }

    static void saveDailySummary(Context ctx, String day, String markdown) {
        synchronized (LOCK) {
            try {
                writeUtf8(summaryFileForDay(ctx, day), markdown == null ? "" : markdown);
            } catch (Exception ignored) {
            }
        }
    }

    static String loadDailySummary(Context ctx, String day) {
        synchronized (LOCK) {
            File f = summaryFileForDay(ctx, day);
            if (!f.isFile()) return "";
            try {
                return readUtf8(f);
            } catch (Exception ignored) {
                return "";
            }
        }
    }

    /**
     * Pure-logic builder for raw voice transcript timeline Markdown.
     */
    public static String buildRawTranscriptMarkdown(String day, List<Segment> segments) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 🎙️ 当日原话时间轴\n\n");
        if (segments == null || segments.isEmpty()) {
            sb.append("（今日暂无已转写的语音片段）\n");
            return sb.toString();
        }
        int count = 0;
        for (Segment seg : segments) {
            if (seg == null) continue;
            String txt = seg.text == null ? "" : seg.text.trim();
            if (txt.isEmpty()) continue;
            count++;
            String clock = formatClockTime(seg.timestampMs);
            int sec = Math.max(1, (seg.durationMs + 500) / 1000);
            sb.append("- **").append(clock).append("** (").append(sec).append("s)");
            if (seg.pinned) sb.append(" 📌");
            if (seg.starred) sb.append(" ★");
            if (seg.topic != null && !seg.topic.isEmpty()) sb.append(" [").append(seg.topic).append("]");
            if (seg.mediaPlayback) sb.append(" [📺外放]");
            if (seg.speaker != null && !seg.speaker.isEmpty()) sb.append(" 【").append(seg.speaker).append("】");
            if (seg.edited) sb.append(" [已修正]");
            sb.append("：").append(txt).append("\n");
        }
        if (count == 0) {
            sb.append("（今日暂无有效语音转写内容）\n");
        }
        return sb.toString();
    }

    /**
     * Encodes 16kHz 16-bit mono PCM samples to a standard RIFF WAVE file.
     */
    public static void writeWav16kMono(File outFile, short[] pcm, int sampleCount) throws IOException {
        int n = Math.max(0, Math.min(sampleCount, pcm.length));
        int dataBytes = n * 2;
        int totalDataLen = dataBytes + 36;
        int sampleRate = 16000;
        int byteRate = sampleRate * 2;
        byte[] header = new byte[44];
        header[0] = 'R'; header[1] = 'I'; header[2] = 'F'; header[3] = 'F';
        writeLeInt(header, 4, totalDataLen);
        header[8] = 'W'; header[9] = 'A'; header[10] = 'V'; header[11] = 'E';
        header[12] = 'f'; header[13] = 'm'; header[14] = 't'; header[15] = ' ';
        writeLeInt(header, 16, 16); // PCM chunk size
        writeLeShort(header, 20, (short) 1); // PCM format
        writeLeShort(header, 22, (short) 1); // mono
        writeLeInt(header, 24, sampleRate);
        writeLeInt(header, 28, byteRate);
        writeLeShort(header, 32, (short) 2); // block align
        writeLeShort(header, 34, (short) 16); // bits per sample
        header[36] = 'd'; header[37] = 'a'; header[38] = 't'; header[39] = 'a';
        writeLeInt(header, 40, dataBytes);

        byte[] pcmBytes = new byte[dataBytes];
        for (int i = 0; i < n; i++) {
            short v = pcm[i];
            pcmBytes[i * 2] = (byte) (v & 0xff);
            pcmBytes[i * 2 + 1] = (byte) ((v >> 8) & 0xff);
        }
        FileOutputStream fos = new FileOutputStream(outFile);
        try {
            fos.write(header);
            fos.write(pcmBytes);
            fos.flush();
        } finally {
            fos.close();
        }
    }

    /**
     * Reads a 16-bit mono PCM WAV file into normalized float samples in [-1.0, 1.0].
     */
    public static float[] readWav16kMonoAsFloats(File wavFile) throws IOException {
        FileInputStream fis = new FileInputStream(wavFile);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[8192];
            int r;
            while ((r = fis.read(buf)) >= 0) {
                baos.write(buf, 0, r);
            }
        } finally {
            fis.close();
        }
        byte[] all = baos.toByteArray();
        if (all.length <= 44) return new float[0];
        int dataOffset = 44;
        int dataLen = all.length - dataOffset;
        int sampleCount = dataLen / 2;
        float[] floats = new float[sampleCount];
        for (int i = 0; i < sampleCount; i++) {
            int lo = all[dataOffset + i * 2] & 0xff;
            int hi = all[dataOffset + i * 2 + 1];
            short s = (short) ((hi << 8) | lo);
            floats[i] = s / 32768.0f;
        }
        return floats;
    }

    private static void writeLeInt(byte[] buf, int off, int v) {
        buf[off] = (byte) (v & 0xff);
        buf[off + 1] = (byte) ((v >> 8) & 0xff);
        buf[off + 2] = (byte) ((v >> 16) & 0xff);
        buf[off + 3] = (byte) ((v >> 24) & 0xff);
    }

    private static void writeLeShort(byte[] buf, int off, short v) {
        buf[off] = (byte) (v & 0xff);
        buf[off + 1] = (byte) ((v >> 8) & 0xff);
    }

    private static void deleteFileQuietly(String path) {
        if (path == null || path.isEmpty()) return;
        try {
            File f = new File(path);
            if (f.isFile()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Exception ignored) {
        }
    }

    private static String readUtf8(File f) throws IOException {
        FileInputStream fis = new FileInputStream(f);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) >= 0) baos.write(buf, 0, n);
        } finally {
            fis.close();
        }
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void writeUtf8(File f, String content) throws IOException {
        FileOutputStream fos = new FileOutputStream(f);
        try {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        } finally {
            fos.close();
        }
    }

    static boolean updateSpeaker(Context ctx, String day, String id, String speakerName) {
        synchronized (LOCK) {
            List<Segment> list = loadSegmentsLocked(ctx, day);
            for (Segment seg : list) {
                if (seg.id.equals(id)) {
                    seg.speaker = speakerName == null ? "" : speakerName.trim();
                    saveSegmentsLocked(ctx, day, list);
                    return true;
                }
            }
            return false;
        }
    }

    static List<String> listAvailableDays(Context ctx) {
        synchronized (LOCK) {
            List<String> days = new ArrayList<String>();
            File dir = new File(rootDir(ctx), "transcripts");
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.getName().endsWith(".json") && f.getName().length() == 15) {
                        days.add(f.getName().substring(0, 10));
                    }
                }
            }
            String today = todayString();
            if (!days.contains(today)) days.add(today);
            java.util.Collections.sort(days);
            return days;
        }
    }

    static List<Segment> searchSegments(Context ctx, String query) {
        List<Segment> out = new ArrayList<Segment>();
        if (query == null || query.trim().isEmpty()) return out;
        String q = query.trim().toLowerCase(Locale.ROOT);
        synchronized (LOCK) {
            List<String> days = listAvailableDays(ctx);
            for (int i = days.size() - 1; i >= 0; i--) {
                List<Segment> segs = loadSegmentsLocked(ctx, days.get(i));
                for (int j = segs.size() - 1; j >= 0; j--) {
                    Segment s = segs.get(j);
                    String hay = ((s.text == null ? "" : s.text) + " "
                            + (s.speaker == null ? "" : s.speaker) + " "
                            + (s.topic == null ? "" : s.topic)).toLowerCase(Locale.ROOT);
                    if (hay.contains(q)) {
                        out.add(s);
                        if (out.size() >= 40) return out;
                    }
                }
            }
        }
        return out;
    }

    /**
     * Applies user-configured homophone / hotword replacement rules (format: "wrong=right" per line).
     */
    public static String applyHotwords(String text, String rulesText) {
        if (text == null || text.isEmpty() || rulesText == null || rulesText.trim().isEmpty()) {
            return text == null ? "" : text;
        }
        String result = text;
        String[] lines = rulesText.split("\r?\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            int eq = trimmed.indexOf('=');
            if (eq <= 0) eq = trimmed.indexOf("->");
            if (eq <= 0) continue;
            String from = trimmed.substring(0, eq).trim();
            String to = trimmed.substring(eq + (trimmed.charAt(eq) == '=' ? 1 : 2)).trim();
            if (!from.isEmpty() && !to.isEmpty()) {
                result = result.replace(from, to);
            }
        }
        return result;
    }
}
