package local.weixindigest;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * ArkMind Cross-Platform Sync Bridge (Android <-> Desktop).
 * Supports one-click pairing URI import (`arkmind://sync?v=1&...`),
 * standard YAML frontmatter generation for daily reports, and
 * pulling/searching desktop governance digests & wiki feed snapshots.
 */
final class ArkMindSyncBridge {
    private static final String PREF_FEED_DIR = "arkmind_feed_dir";
    private static final String PREF_WEBDAV_ROOT = "arkmind_webdav_root";
    private static final String DEFAULT_FEED_DIR = "ArkMind/feed";

    static final class PairingConfig {
        final String provider;
        final String webdavRoot;
        final String username;
        final String password;
        final String dailyDir;
        final String feedDir;

        PairingConfig(
                String provider,
                String webdavRoot,
                String username,
                String password,
                String dailyDir,
                String feedDir) {
            this.provider = provider;
            this.webdavRoot = webdavRoot;
            this.username = username;
            this.password = password;
            this.dailyDir = dailyDir;
            this.feedDir = feedDir;
        }

        String fullDailyDirUrl() throws Exception {
            URL base = WebDavClient.normalizeDirUrl(webdavRoot);
            StringBuilder sb = new StringBuilder(base.toString());
            if (dailyDir != null && !dailyDir.trim().isEmpty()) {
                String[] parts = dailyDir.trim().replace('\\', '/').split("/");
                for (String p : parts) {
                    String s = p.trim();
                    if (!s.isEmpty() && !".".equals(s) && !"..".equals(s)) {
                        sb.append(WebDavClient.encodePathSegment(s)).append("/");
                    }
                }
            }
            return WebDavClient.normalizeDirUrl(sb.toString()).toString();
        }
    }

    static final class FeedSyncResult {
        final boolean ok;
        final String message;
        final int wikiCount;

        FeedSyncResult(boolean ok, String message, int wikiCount) {
            this.ok = ok;
            this.message = message;
            this.wikiCount = wikiCount;
        }
    }

    static final class WikiFeedHit {
        final String title;
        final String relPath;
        final String excerpt;

        WikiFeedHit(String title, String relPath, String excerpt) {
            this.title = title;
            this.relPath = relPath;
            this.excerpt = excerpt;
        }
    }

    private ArkMindSyncBridge() {}

    static String buildFrontmatter(String day) {
        String safeDay = (day == null || day.trim().isEmpty()) ? "unknown" : day.trim();
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);
        String now = iso.format(new Date());
        return "---\n"
                + "arkmind_id: \"daily-" + safeDay + "\"\n"
                + "type: \"mobile-daily\"\n"
                + "date: \"" + safeDay + "\"\n"
                + "source: \"arkmind-mobile\"\n"
                + "updated_at: \"" + now + "\"\n"
                + "---\n\n";
    }

    static PairingConfig parsePairingUri(String rawUri) throws Exception {
        if (rawUri == null) {
            throw new IllegalArgumentException("配对串不能为空");
        }
        String trimmed = rawUri.trim();
        if (!trimmed.startsWith("arkmind://sync?")) {
            throw new IllegalArgumentException("配对串格式无效，应以 arkmind://sync? 开头");
        }
        String query = trimmed.substring("arkmind://sync?".length());
        Map<String, String> params = new HashMap<String, String>();
        for (String pair : query.split("&")) {
            int idx = pair.indexOf('=');
            if (idx <= 0) continue;
            String k = URLDecoder.decode(pair.substring(0, idx), "UTF-8");
            String v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8");
            params.put(k, v);
        }
        String url = params.get("url");
        String user = params.get("user");
        String pass = params.get("pass");
        if (url == null || url.trim().isEmpty() || user == null || user.trim().isEmpty()
                || pass == null || pass.trim().isEmpty()) {
            throw new IllegalArgumentException("配对串缺少必要参数（url / user / pass）");
        }
        String provider = params.containsKey("provider") ? params.get("provider") : "jianguoyun";
        String dailyDir = params.containsKey("dailyDir") ? params.get("dailyDir") : "ArkMind/daily";
        String feedDir = params.containsKey("feedDir") ? params.get("feedDir") : DEFAULT_FEED_DIR;
        return new PairingConfig(provider, url.trim(), user.trim(), pass.trim(), dailyDir.trim(), feedDir.trim());
    }

    static PairingConfig applyPairingUri(Context ctx, String rawUri) throws Exception {
        PairingConfig parsed = parsePairingUri(rawUri);
        String dailyUrl = parsed.fullDailyDirUrl();
        AppConfig.get(ctx).saveWebdav(dailyUrl, parsed.username, parsed.password, true);
        SharedPreferences sp = ctx.getSharedPreferences("arkmind_sync_meta", Context.MODE_PRIVATE);
        sp.edit()
                .putString(PREF_WEBDAV_ROOT, WebDavClient.normalizeDirUrl(parsed.webdavRoot).toString())
                .putString(PREF_FEED_DIR, parsed.feedDir)
                .apply();
        return parsed;
    }

    static String resolveFeedBaseUrl(Context ctx) throws Exception {
        AppConfig cfg = AppConfig.get(ctx);
        SharedPreferences sp = ctx.getSharedPreferences("arkmind_sync_meta", Context.MODE_PRIVATE);
        String root = sp.getString(PREF_WEBDAV_ROOT, "");
        String feedDir = sp.getString(PREF_FEED_DIR, DEFAULT_FEED_DIR);
        if (root == null || root.trim().isEmpty()) {
            // Infer root from existing WebDAV URL (e.g. https://dav.jianguoyun.com/dav/...)
            String webdavUrl = cfg.getWebdavUrl();
            int davIdx = webdavUrl.indexOf("/dav/");
            if (davIdx > 0) {
                root = webdavUrl.substring(0, davIdx + 5);
            } else {
                URL u = WebDavClient.normalizeDirUrl(webdavUrl);
                root = u.getProtocol() + "://" + u.getAuthority() + "/";
            }
        }
        StringBuilder sb = new StringBuilder(WebDavClient.normalizeDirUrl(root).toString());
        for (String seg : feedDir.replace('\\', '/').split("/")) {
            String s = seg.trim();
            if (!s.isEmpty() && !".".equals(s) && !"..".equals(s)) {
                sb.append(WebDavClient.encodePathSegment(s)).append("/");
            }
        }
        return sb.toString();
    }

    static FeedSyncResult fetchDesktopKnowledgeFeed(Context ctx) {
        AppConfig cfg = AppConfig.get(ctx);
        if (!cfg.hasWebdav()) {
            return new FeedSyncResult(false, "请先在「设置 → 同步与云盘」配置同一云同步账号", 0);
        }
        try {
            String feedBase = resolveFeedBaseUrl(ctx);
            String auth = WebDavClient.basicAuthHeader(cfg.getWebdavUser(), cfg.getWebdavPass());
            File cacheDir = new File(ctx.getFilesDir(), "arkmind_feed");
            if (!cacheDir.exists()) {
                cacheDir.mkdirs();
            }
            boolean gotDigest = false;
            try {
                String digest = WebDavClient.downloadText(new URL(feedBase + "attention-digest.md"), auth);
                if (digest != null && !digest.trim().isEmpty()) {
                    writeUtf8(new File(cacheDir, "attention-digest.md"), digest);
                    gotDigest = true;
                }
            } catch (Exception ignored) {
                // Digest might not be generated on desktop yet
            }

            int wikiCount = 0;
            try {
                String feedJson = WebDavClient.downloadText(new URL(feedBase + "wiki-feed.json"), auth);
                if (feedJson != null && !feedJson.trim().isEmpty()) {
                    writeUtf8(new File(cacheDir, "wiki-feed.json"), feedJson);
                    JSONObject obj = new JSONObject(feedJson);
                    JSONArray items = obj.optJSONArray("items");
                    wikiCount = items == null ? 0 : items.length();
                }
            } catch (Exception ignored) {
                // Feed snapshot might not be pushed yet
            }

            if (!gotDigest && wikiCount == 0) {
                return new FeedSyncResult(
                        false,
                        "云端暂未找到桌面端回传的知识简报，请先在 ArkMind 桌面端执行一次「立即同步」",
                        0);
            }
            return new FeedSyncResult(
                    true,
                    "已同步桌面端知识简报与 " + wikiCount + " 条 Wiki 索引快照",
                    wikiCount);
        } catch (Exception e) {
            return new FeedSyncResult(false, "拉取桌面知识简报失败：" + WebDavClient.explain(e), 0);
        }
    }

    static String loadCachedDigest(Context ctx) {
        File f = new File(new File(ctx.getFilesDir(), "arkmind_feed"), "attention-digest.md");
        if (!f.isFile()) return "";
        return readUtf8(f);
    }

    static List<WikiFeedHit> searchCachedWikiFeed(Context ctx, String query) {
        List<WikiFeedHit> hits = new ArrayList<WikiFeedHit>();
        File f = new File(new File(ctx.getFilesDir(), "arkmind_feed"), "wiki-feed.json");
        if (!f.isFile()) return hits;
        String raw = readUtf8(f);
        if (raw.trim().isEmpty()) return hits;
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        try {
            JSONObject obj = new JSONObject(raw);
            JSONArray items = obj.optJSONArray("items");
            if (items == null) return hits;
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                String title = it.optString("title", "");
                String relPath = it.optString("relPath", "");
                String excerpt = it.optString("excerpt", "");
                if (q.isEmpty()
                        || title.toLowerCase(Locale.ROOT).contains(q)
                        || relPath.toLowerCase(Locale.ROOT).contains(q)
                        || excerpt.toLowerCase(Locale.ROOT).contains(q)) {
                    hits.add(new WikiFeedHit(title, relPath, excerpt));
                    if (hits.size() >= 30) break;
                }
            }
        } catch (Exception ignored) {
        }
        return hits;
    }

    private static void writeUtf8(File file, String content) throws Exception {
        FileOutputStream fos = new FileOutputStream(file);
        try {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        } finally {
            fos.close();
        }
    }

    private static String readUtf8(File file) {
        try {
            FileInputStream fis = new FileInputStream(file);
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            } finally {
                fis.close();
            }
        } catch (Exception e) {
            return "";
        }
    }
}
