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
 * Persistent ring-buffer store of all push/sync events across categories
 * (通知日报, 语音日记, 随身相机, Webhook) and channels (局域网, 坚果云/WebDAV, Webhook).
 */
final class PushLogStore {
    static final String CAT_DAILY = "daily";
    static final String CAT_VOICE = "voice";
    static final String CAT_VOICE_CALL = "voice_call";
    static final String CAT_CAMERA = "camera";
    static final String CAT_WEBHOOK = "webhook";

    static final String CH_LAN = "lan";
    static final String CH_WEBDAV = "webdav";
    static final String CH_WEBHOOK = "webhook";

    private static final String FILE_NAME = "push_history.json";
    private static final int MAX_ENTRIES = 200;
    private static final Object LOCK = new Object();

    static final class Entry {
        final long timestampMs;
        final String day;
        final String category;
        final String channel;
        final boolean ok;
        final String target;
        final String detail;

        Entry(long timestampMs, String day, String category, String channel,
              boolean ok, String target, String detail) {
            this.timestampMs = timestampMs;
            this.day = day == null ? "" : day.trim();
            this.category = category == null ? CAT_DAILY : category.trim();
            this.channel = channel == null ? CH_LAN : channel.trim();
            this.ok = ok;
            this.target = target == null ? "" : target.trim();
            this.detail = detail == null ? "" : detail.trim();
        }

        JSONObject toJson() throws Exception {
            JSONObject obj = new JSONObject();
            obj.put("timestampMs", timestampMs);
            obj.put("day", day);
            obj.put("category", category);
            obj.put("channel", channel);
            obj.put("ok", ok);
            obj.put("target", target);
            obj.put("detail", detail);
            return obj;
        }

        static Entry fromJson(JSONObject obj) {
            if (obj == null) return null;
            return new Entry(
                    obj.optLong("timestampMs", 0L),
                    obj.optString("day", ""),
                    obj.optString("category", CAT_DAILY),
                    obj.optString("channel", CH_LAN),
                    obj.optBoolean("ok", true),
                    obj.optString("target", ""),
                    obj.optString("detail", ""));
        }
    }

    private PushLogStore() {}

    static String categoryLabel(String cat) {
        if (CAT_VOICE.equals(cat)) return "语音日记";
        if (CAT_VOICE_CALL.equals(cat)) return "知识通话";
        if (CAT_CAMERA.equals(cat)) return "随身相机";
        if (CAT_WEBHOOK.equals(cat)) return "Webhook";
        return "通知日报";
    }

    static String channelLabel(String ch) {
        if (CH_WEBDAV.equals(ch)) return "坚果云";
        if (CH_WEBHOOK.equals(ch)) return "Webhook";
        return "局域网";
    }

    static String formatClock(long ms) {
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return fmt.format(new Date(ms > 0 ? ms : System.currentTimeMillis()));
    }

    static void record(
            Context ctx,
            String day,
            String category,
            String channel,
            boolean ok,
            String target,
            String detail) {
        if (ctx == null) return;
        synchronized (LOCK) {
            try {
                List<Entry> list = loadInternal(ctx);
                long now = System.currentTimeMillis();
                String safeDay = (day == null || day.trim().isEmpty())
                        ? VisionRelayManager.formatLocalDay(now / 1000L)
                        : day.trim();
                String cleanDetail = detail == null ? "" : detail.trim();
                if (cleanDetail.length() > 260) {
                    cleanDetail = cleanDetail.substring(0, 259) + "…";
                }
                list.add(0, new Entry(now, safeDay, category, channel, ok, target, cleanDetail));
                while (list.size() > MAX_ENTRIES) {
                    list.remove(list.size() - 1);
                }
                saveInternal(ctx, list);
            } catch (Throwable ignored) {
            }
        }
    }

    static List<Entry> list(Context ctx) {
        if (ctx == null) return new ArrayList<Entry>();
        synchronized (LOCK) {
            return loadInternal(ctx);
        }
    }

    static void clear(Context ctx) {
        if (ctx == null) return;
        synchronized (LOCK) {
            File f = getFile(ctx);
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    static String formatStatsLine(Context ctx) {
        List<Entry> all = list(ctx);
        if (all.isEmpty()) {
            return "暂无推送记录（日报、语音或随身相机同步后将自动记录在此）";
        }
        String today = VisionRelayManager.formatLocalDay(System.currentTimeMillis() / 1000L);
        int todayOk = 0;
        int todayFail = 0;
        for (Entry e : all) {
            if (today.equals(e.day)) {
                if (e.ok) todayOk++;
                else todayFail++;
            }
        }
        return "共 " + all.size() + " 条历史记录 · 今日成功 " + todayOk + " 次"
                + (todayFail > 0 ? (" / 失败 " + todayFail + " 次") : " · 0 失败");
    }

    static String formatPlainTextReport(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) return "（暂无推送日志）";
        StringBuilder sb = new StringBuilder();
        for (Entry e : entries) {
            sb.append("[").append(formatClock(e.timestampMs)).append("] ")
                    .append(e.ok ? "[成功]" : "[失败]").append(' ')
                    .append(categoryLabel(e.category)).append(" · ")
                    .append(channelLabel(e.channel));
            if (!e.target.isEmpty()) {
                sb.append(" → ").append(e.target);
            }
            if (!e.detail.isEmpty()) {
                sb.append(" | ").append(e.detail);
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    private static File getFile(Context ctx) {
        return new File(ctx.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    private static List<Entry> loadInternal(Context ctx) {
        List<Entry> out = new ArrayList<Entry>();
        File f = getFile(ctx);
        if (!f.isFile()) return out;
        try {
            byte[] bytes = readAllBytes(f);
            JSONArray arr = new JSONArray(new String(bytes, StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                Entry e = Entry.fromJson(arr.optJSONObject(i));
                if (e != null) out.add(e);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void saveInternal(Context ctx, List<Entry> list) throws Exception {
        JSONArray arr = new JSONArray();
        for (Entry e : list) {
            arr.put(e.toJson());
        }
        File target = getFile(ctx);
        File tmp = new File(target.getParentFile(), FILE_NAME + ".tmp");
        byte[] data = arr.toString().getBytes(StandardCharsets.UTF_8);
        writeAllBytes(tmp, data);
        if (!tmp.renameTo(target)) {
            writeAllBytes(target, data);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private static byte[] readAllBytes(File file) throws IOException {
        FileInputStream fis = new FileInputStream(file);
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(4096);
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) >= 0) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        } finally {
            fis.close();
        }
    }

    private static void writeAllBytes(File file, byte[] bytes) throws IOException {
        FileOutputStream fos = new FileOutputStream(file);
        try {
            fos.write(bytes);
            fos.flush();
        } finally {
            fos.close();
        }
    }
}
