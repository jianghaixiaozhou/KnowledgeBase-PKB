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
        String normalizedUri = rawUri == null ? "" : rawUri.trim().replaceAll("\\s+", "");
        if (normalizedUri.startsWith("arkmind://lan?")) {
            String query = normalizedUri.substring("arkmind://lan?".length());
            Map<String, String> params = new HashMap<String, String>();
            for (String pair : query.split("&")) {
                int idx = pair.indexOf('=');
                if (idx <= 0) continue;
                String k = URLDecoder.decode(pair.substring(0, idx), "UTF-8");
                String v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8");
                params.put(k, v);
            }
            String lanUrl = params.get("url");
            String lanToken = params.containsKey("token") ? params.get("token") : "";
            String cleanUrl = lanUrl == null ? "" : lanUrl.trim();
            if (cleanUrl.isEmpty() || (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://"))) {
                throw new IllegalArgumentException("局域网配对串缺少合法的桌面端地址（http:// 或 https://）");
            }
            String lanDir = params.containsKey("dir") ? params.get("dir") : "";
            AppConfig appCfg = AppConfig.get(ctx);
            appCfg.saveDesktopApiConfig(cleanUrl, lanToken == null ? "" : lanToken.trim());
            if (lanDir != null && !lanDir.trim().isEmpty()) {
                appCfg.setDesktopLanTargetDir(lanDir.trim());
            }
            return new PairingConfig("lan_direct", cleanUrl, "", "", lanDir == null ? "" : lanDir.trim(), "");
        }
        PairingConfig parsed = parsePairingUri(normalizedUri);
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

    static String uploadMediaViaLan(
            AppConfig cfg, String category, String day, String filename, byte[] bytes, String contentType)
            throws Exception {
        String baseUrl = cfg.getDesktopApiUrl();
        if (baseUrl.isEmpty()) throw new IllegalStateException("未配置桌面端局域网直连地址");
        String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String endpoint = cleanBase + "/api/v1/projects/current/sources/upload";
        String subdir = SyncPathResolver.resolveLanSourcesSubdir(cfg.getDesktopLanTargetDir(), category, day);
        String boundary = "----ArkMindSnap" + java.util.UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream(bytes.length + 512);
        String[] fields = new String[]{"subdir", subdir, "overwrite", "true", "trigger_ingest", "false"};
        for (int i = 0; i < fields.length; i += 2) {
            body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            body.write(("Content-Disposition: form-data; name=\"" + fields[i] + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            body.write((fields[i + 1] + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(bytes);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        byte[] payload = body.toByteArray();
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new URL(endpoint).openConnection();
        try {
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(15000);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            conn.setRequestProperty("Content-Length", String.valueOf(payload.length));
            String tok = cfg.getDesktopApiToken();
            if (!tok.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + tok);
            conn.setDoOutput(true);
            java.io.OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.close();
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code);
            return subdir + "/" + filename;
        } finally {
            conn.disconnect();
        }
    }

    static String uploadDailyViaLan(
            AppConfig cfg, String day, boolean organizeByYearMonth, String markdown) throws Exception {
        return uploadDailyViaLan(cfg, day, organizeByYearMonth, markdown, null);
    }

    static String uploadDailyViaLan(
            AppConfig cfg, String day, boolean organizeByYearMonth, String markdown, String customTargetSubdir)
            throws Exception {
        String baseUrl = cfg.getDesktopApiUrl();
        if (baseUrl.isEmpty()) {
            throw new IllegalStateException("未配置桌面端局域网直连地址");
        }
        String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        URL url = new URL(cleanBase + "/api/v1/projects/current/lan-sync/daily");
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
        try {
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            String tok = cfg.getDesktopApiToken();
            if (!tok.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + tok);
            }
            conn.setDoOutput(true);
            JSONObject body = new JSONObject();
            body.put("day", day);
            body.put("organizeByYearMonth", organizeByYearMonth);
            body.put("markdown", markdown);
            String targetDir = (customTargetSubdir != null && !customTargetSubdir.trim().isEmpty())
                    ? customTargetSubdir.trim()
                    : SyncPathResolver.resolveLanCategoryDir(
                            cfg.getDesktopLanTargetDir(), SyncPathResolver.CAT_DAILY);
            if (targetDir != null && !targetDir.isEmpty()) {
                body.put("targetSubdir", targetDir);
            }
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            java.io.OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.close();

            int code = conn.getResponseCode();
            java.io.InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            if (is != null) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) >= 0) baos.write(buf, 0, n);
                is.close();
            }
            String respText = new String(baos.toByteArray(), StandardCharsets.UTF_8);
            if (code < 200 || code >= 300) {
                throw new java.io.IOException("局域网直传返回 HTTP " + code + "：" + respText);
            }
            JSONObject respObj = new JSONObject(respText);
            return respObj.optString("path", day + ".md");
        } finally {
            conn.disconnect();
        }
    }

    static final class LanConfigInfo {
        final String projectName;
        final String lanDailySubdir;
        final boolean lanOrganizeByYm;
        final List<String> folderNames;
        final List<String> folderLabels;

        LanConfigInfo(String projectName, String lanDailySubdir, boolean lanOrganizeByYm,
                      List<String> folderNames, List<String> folderLabels) {
            this.projectName = projectName;
            this.lanDailySubdir = lanDailySubdir;
            this.lanOrganizeByYm = lanOrganizeByYm;
            this.folderNames = folderNames;
            this.folderLabels = folderLabels;
        }
    }

    static LanConfigInfo fetchLanConfig(AppConfig cfg) throws Exception {
        String baseUrl = cfg.getDesktopApiUrl();
        if (baseUrl.isEmpty()) {
            throw new IllegalStateException("请先填写或粘贴桌面端局域网地址");
        }
        String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        URL url = new URL(cleanBase + "/api/v1/projects/current/lan-sync/config");
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
        try {
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(6000);
            conn.setRequestMethod("GET");
            String tok = cfg.getDesktopApiToken();
            if (!tok.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + tok);
            }
            int code = conn.getResponseCode();
            java.io.InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            if (is != null) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) >= 0) baos.write(buf, 0, n);
                is.close();
            }
            String respText = new String(baos.toByteArray(), StandardCharsets.UTF_8);
            if (code < 200 || code >= 300) {
                throw new java.io.IOException("桌面端返回 HTTP " + code + "：" + respText);
            }
            JSONObject obj = new JSONObject(respText);
            String proj = obj.optString("projectName", "当前知识库");
            String dailyDir = obj.optString("lanDailySubdir", "raw/sources");
            boolean ym = obj.optBoolean("lanOrganizeByYm", true);
            List<String> names = new ArrayList<String>();
            List<String> labels = new ArrayList<String>();
            names.add("");
            labels.add("跟随电脑端默认目录（" + dailyDir + "）");
            org.json.JSONArray arr = obj.optJSONArray("folders");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item == null) continue;
                    String n = item.optString("name", "").trim();
                    String local = item.optString("localSubdir", "").trim();
                    if (!n.isEmpty()) {
                        names.add(n);
                        labels.add(n + " → " + local);
                    }
                }
            }
            return new LanConfigInfo(proj, dailyDir, ym, names, labels);
        } finally {
            conn.disconnect();
        }
    }

    private static FeedSyncResult tryFetchDesktopFeedViaLan(Context ctx, AppConfig cfg) {
        if (!cfg.hasDesktopApi()) return null;
        try {
            String baseUrl = cfg.getDesktopApiUrl();
            String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            URL url = new URL(cleanBase + "/api/v1/projects/current/lan-sync/feed");
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
            try {
                conn.setConnectTimeout(2500);
                conn.setReadTimeout(6000);
                conn.setRequestMethod("GET");
                String tok = cfg.getDesktopApiToken();
                if (!tok.isEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer " + tok);
                }
                if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return null;
                java.io.InputStream is = conn.getInputStream();
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) >= 0) baos.write(buf, 0, n);
                is.close();
                JSONObject root = new JSONObject(new String(baos.toByteArray(), StandardCharsets.UTF_8));
                File cacheDir = new File(ctx.getFilesDir(), "arkmind_feed");
                if (!cacheDir.exists()) cacheDir.mkdirs();

                boolean gotDigest = false;
                String digest = root.optString("digest", "");
                if (!digest.trim().isEmpty() && !"null".equals(digest)) {
                    writeUtf8(new File(cacheDir, "attention-digest.md"), digest);
                    gotDigest = true;
                }
                int wikiCount = 0;
                JSONObject wf = root.optJSONObject("wikiFeed");
                if (wf != null) {
                    writeUtf8(new File(cacheDir, "wiki-feed.json"), wf.toString());
                    JSONArray items = wf.optJSONArray("items");
                    wikiCount = items == null ? 0 : items.length();
                }
                if (!gotDigest && wikiCount == 0) return null;
                return new FeedSyncResult(
                        true,
                        "已通过局域网直连同步桌面简报与 " + wikiCount + " 条 Wiki 索引快照",
                        wikiCount);
            } finally {
                conn.disconnect();
            }
        } catch (Exception ignored) {
            return null;
        }
    }


    static final class TodoSyncResult {
        final boolean ok;
        final String channelLabel;
        final int syncedCount;
        final String message;

        TodoSyncResult(boolean ok, String channelLabel, int syncedCount, String message) {
            this.ok = ok;
            this.channelLabel = channelLabel;
            this.syncedCount = syncedCount;
            this.message = message;
        }
    }

    private static JSONArray buildLocalTodosPayload(Context ctx) {
        long cutoff = System.currentTimeMillis() - 60L * 24L * 3600L * 1000L;
        List<EventQueue.TodoItem> local = EventQueue.get(ctx.getApplicationContext()).listAllTodosForSync(cutoff);
        JSONArray arr = new JSONArray();
        for (EventQueue.TodoItem it : local) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", it.id);
                o.put("title", it.title);
                o.put("status", EventQueue.TodoItem.normalizeStatus(it.status));
                if (!it.note.isEmpty()) o.put("evidence", it.note);
                if (!it.targetKey.isEmpty() && it.targetKey.matches("\\d{4}-\\d{2}-\\d{2}")) {
                    o.put("recordDate", it.targetKey);
                }
                String origin = EventQueue.TodoItem.ORIGIN_MANUAL.equals(it.origin)
                        ? "mobile-manual"
                        : (EventQueue.TodoItem.ORIGIN_DESKTOP.equals(it.origin) ? "kb-rule" : "mobile-ai");
                o.put("origin", origin);
                o.put("updatedAt", it.updatedAtMs > 0L ? it.updatedAtMs : System.currentTimeMillis());
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        return arr;
    }

    private static int applyMergedTodosFromDesktop(Context ctx, JSONArray items) {
        if (items == null) return 0;
        EventQueue queue = EventQueue.get(ctx.getApplicationContext());
        String today = SyncScheduler.todayDay(System.currentTimeMillis());
        int count = 0;
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            String title = o.optString("title", "").trim();
            String id = o.optString("id", "");
            if (o.optBoolean("deleted", false)) {
                queue.deleteBySyncIdOrTitle(id, TodoPlanner.normalizeTitle(title));
                continue;
            }
            if (title.length() < 2) continue;
            String status = EventQueue.TodoItem.normalizeStatus(o.optString("status", ""));
            String evidence = o.optString("evidence", "");
            String recordDate = o.optString("recordDate", "").trim();
            String targetDay = recordDate.matches("\\d{4}-\\d{2}-\\d{2}") ? recordDate : today;
            String srcLabel = o.optString("sourceLabel", "").trim();
            String originRaw = o.optString("origin", "");
            String origin = ("manual".equals(originRaw) || "mobile-manual".equals(originRaw))
                    ? EventQueue.TodoItem.ORIGIN_MANUAL
                    : EventQueue.TodoItem.ORIGIN_DESKTOP;
            long updatedAt = o.optLong("updatedAt", System.currentTimeMillis());
            queue.upsertSyncedTodo(
                    id,
                    targetDay,
                    title,
                    TodoPlanner.normalizeTitle(title),
                    evidence,
                    status,
                    origin,
                    srcLabel,
                    updatedAt);
            count++;
        }
        return count;
    }

    private static TodoSyncResult trySyncTodosViaLan(Context ctx, AppConfig cfg, JSONArray localItems) {
        if (!cfg.hasDesktopApi()) return null;
        try {
            String baseUrl = cfg.getDesktopApiUrl();
            String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            URL url = new URL(cleanBase + "/api/v1/projects/current/lan-sync/todos");
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
            try {
                conn.setConnectTimeout(3000);
                conn.setReadTimeout(8000);
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                String tok = cfg.getDesktopApiToken();
                if (!tok.isEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer " + tok);
                }
                conn.setDoOutput(true);
                JSONObject req = new JSONObject();
                req.put("items", localItems);
                JSONArray handledSuggs = cfg.getHandledDesktopSuggestionsArray();
                if (handledSuggs.length() > 0) {
                    req.put("handledSuggestions", handledSuggs);
                }
                byte[] payload = req.toString().getBytes(StandardCharsets.UTF_8);
                java.io.OutputStream os = conn.getOutputStream();
                os.write(payload);
                os.close();

                if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return null;
                java.io.InputStream is = conn.getInputStream();
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) >= 0) baos.write(buf, 0, n);
                is.close();
                JSONObject resp = new JSONObject(new String(baos.toByteArray(), StandardCharsets.UTF_8));
                JSONArray merged = resp.optJSONArray("items");
                JSONArray suggestions = resp.optJSONArray("suggestions");
                if (suggestions != null) {
                    cfg.setCachedDesktopSuggestionsJson(
                            cfg.overlayLocalHandledSuggestions(suggestions).toString());
                }
                int nApplied = applyMergedTodosFromDesktop(ctx, merged);
                return new TodoSyncResult(
                        true,
                        "局域网直连",
                        nApplied,
                        "已通过局域网直连与电脑端对齐 " + nApplied + " 条待办与建议");
            } finally {
                conn.disconnect();
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    private static JSONArray mergeJsonTodoArraysLww(JSONArray localItems, JSONArray remoteItems) {
        java.util.LinkedHashMap<String, JSONObject> byKey = new java.util.LinkedHashMap<String, JSONObject>();
        JSONArray[] lists = new JSONArray[]{remoteItems, localItems};
        for (JSONArray list : lists) {
            if (list == null) continue;
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.optJSONObject(i);
                if (o == null) continue;
                String title = o.optString("title", "").trim();
                if (title.length() < 2) continue;
                String key = TodoPlanner.normalizeTitle(title);
                if (key.isEmpty()) continue;
                String matchedKey = key;
                if (!byKey.containsKey(key)) {
                    for (String existingKey : byKey.keySet()) {
                        if (TodoPlanner.isDuplicateTitle(key, java.util.Collections.singletonList(existingKey))) {
                            matchedKey = existingKey;
                            break;
                        }
                    }
                }
                JSONObject prev = byKey.get(matchedKey);
                if (prev == null || o.optLong("updatedAt", 0L) >= prev.optLong("updatedAt", 0L)) {
                    byKey.put(matchedKey, o);
                }
            }
        }
        JSONArray out = new JSONArray();
        for (JSONObject v : byKey.values()) {
            out.put(v);
        }
        return out;
    }

    static TodoSyncResult syncTodos(Context ctx) {
        AppConfig cfg = AppConfig.get(ctx.getApplicationContext());
        JSONArray localItems = buildLocalTodosPayload(ctx);

        // Tier 1: Direct LAN bidirectional sync with ArkMind Desktop
        if (cfg.allowLanSync()) {
            TodoSyncResult lan = trySyncTodosViaLan(ctx, cfg, localItems);
            if (lan != null && lan.ok) {
                return lan;
            }
        }

        // Tier 2: WebDAV / Jianguoyun fallback via ArkMind/feed/todos.json
        if (!cfg.allowCloudSync()) {
            return new TodoSyncResult(
                    false,
                    "仅局域网",
                    0,
                    (!cfg.allowLanSync() ? "当前已关闭全部同步，请在「设置 → 同步与云盘」开启" : "当前已设为「仅局域网直连」，桌面端未响应"));
        }
        if (!cfg.hasWebdav()) {
            return new TodoSyncResult(
                    false,
                    "未配置",
                    0,
                    cfg.hasDesktopApi()
                            ? "桌面端局域网直连未响应，且未配置云盘回退账号"
                            : "请先在「设置 → 同步与云盘」配置局域网直连或坚果云账号");
        }
        try {
            String feedBase = resolveFeedBaseUrl(ctx);
            String auth = WebDavClient.basicAuthHeader(cfg.getWebdavUser(), cfg.getWebdavPass());
            URL todosUrl = new URL(feedBase + "todos.json");
            JSONArray remoteItems = new JSONArray();
            try {
                String raw = WebDavClient.downloadText(todosUrl, auth);
                if (raw != null && !raw.trim().isEmpty()) {
                    remoteItems = new JSONArray(raw.trim());
                }
            } catch (Exception ignored) {
                // First sync before todos.json exists on cloud
            }
            JSONArray merged = mergeJsonTodoArraysLww(localItems, remoteItems);
            int nApplied = applyMergedTodosFromDesktop(ctx, merged);
            WebDavClient.uploadJson(todosUrl, cfg.getWebdavUser(), cfg.getWebdavPass(), merged.toString());
            try {
                URL suggUrl = new URL(feedBase + "todo-suggestions.json");
                String suggRaw = WebDavClient.downloadText(suggUrl, auth);
                if (suggRaw != null && suggRaw.trim().startsWith("[")) {
                    JSONArray remoteSuggs = new JSONArray(suggRaw.trim());
                    JSONArray overlaid = cfg.overlayLocalHandledSuggestions(remoteSuggs);
                    String overlaidStr = overlaid.toString();
                    cfg.setCachedDesktopSuggestionsJson(overlaidStr);
                    if (!overlaidStr.equals(remoteSuggs.toString())) {
                        WebDavClient.uploadJson(suggUrl, cfg.getWebdavUser(), cfg.getWebdavPass(), overlaidStr);
                    }
                }
            } catch (Exception ignored) {
                // optional suggestions file
            }
            return new TodoSyncResult(
                    true,
                    "坚果云双向同步",
                    nApplied,
                    "已通过坚果云与电脑端对齐 " + nApplied + " 条待办与建议");
        } catch (Exception e) {
            return new TodoSyncResult(false, "坚果云", 0, "双端同步待办失败：" + WebDavClient.explain(e));
        }
    }

    static FeedSyncResult fetchDesktopKnowledgeFeed(Context ctx) {
        AppConfig cfg = AppConfig.get(ctx);
        if (cfg.allowLanSync()) {
            FeedSyncResult lanRes = tryFetchDesktopFeedViaLan(ctx, cfg);
            if (lanRes != null && lanRes.ok) {
                return lanRes;
            }
        }
        if (!cfg.allowCloudSync()) {
            return new FeedSyncResult(
                    false,
                    (!cfg.allowLanSync() ? "当前已关闭全部同步，请在「设置 → 同步与云盘」开启" : "当前已设为「仅局域网直连」，桌面端未响应"),
                    0);
        }
        if (!cfg.hasWebdav()) {
            return new FeedSyncResult(
                    false,
                    cfg.hasDesktopApi()
                            ? "桌面端局域网直连未响应，且尚未配置云盘回退账号"
                            : "请先在「设置 → 同步与云盘」配置云同步账号或局域网直连配对串",
                    0);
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

    static boolean hasCachedWikiFeed(Context ctx) {
        File f = new File(new File(ctx.getFilesDir(), "arkmind_feed"), "wiki-feed.json");
        return f.isFile() && f.length() > 16L;
    }

    static List<WikiFeedHit> searchCachedWikiFeed(Context ctx, String query) {
        List<WikiFeedHit> hits = new ArrayList<WikiFeedHit>();
        File f = new File(new File(ctx.getFilesDir(), "arkmind_feed"), "wiki-feed.json");
        if (!f.isFile()) return hits;
        String raw = readUtf8(f);
        if (raw.trim().isEmpty()) return hits;
        final SearchScorer.Query parsed = SearchScorer.parse(query);
        try {
            JSONObject obj = new JSONObject(raw);
            JSONArray items = obj.optJSONArray("items");
            if (items == null) return hits;
            List<Object[]> scored = new ArrayList<Object[]>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                String title = it.optString("title", "");
                String relPath = it.optString("relPath", "");
                String excerpt = it.optString("excerpt", "");
                String tags = it.optString("tags", "");
                if (parsed.isEmpty()) {
                    hits.add(new WikiFeedHit(title, relPath, excerpt));
                    if (hits.size() >= 30) break;
                    continue;
                }
                String meta = tags.isEmpty() ? relPath : (relPath + " " + tags);
                int s = SearchScorer.score(parsed, title, meta, excerpt);
                if (s > 0) {
                    String snippet = SearchScorer.buildSnippet(parsed, excerpt, 160);
                    scored.add(new Object[]{Integer.valueOf(s), new WikiFeedHit(title, relPath, snippet)});
                }
            }
            if (!parsed.isEmpty()) {
                java.util.Collections.sort(scored, new java.util.Comparator<Object[]>() {
                    @Override
                    public int compare(Object[] a, Object[] b) {
                        return Integer.compare(((Integer) b[0]).intValue(), ((Integer) a[0]).intValue());
                    }
                });
                int limit = Math.min(scored.size(), 30);
                for (int i = 0; i < limit; i++) {
                    hits.add((WikiFeedHit) scored.get(i)[1]);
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

    static String askKnowledgeBase(Context ctx, String question) throws Exception {
        String q = question == null ? "" : question.trim();
        if (q.isEmpty()) {
            throw new IllegalArgumentException("请先输入你想查询的问题");
        }
        AppConfig cfg = AppConfig.get(ctx.getApplicationContext());
        if (!cfg.isLlmEnabled() || !cfg.hasLlmCredentials()) {
            throw new IllegalStateException("请先在「设置 → 模型配置」填写大模型 API 后再使用 AI 问答");
        }

        // 1. Collect matching desktop Wiki entries by splitting question into tokens + full query
        java.util.Map<String, WikiFeedHit> matched = new java.util.LinkedHashMap<String, WikiFeedHit>();
        for (WikiFeedHit h : searchCachedWikiFeed(ctx, q)) {
            matched.put(h.relPath, h);
            if (matched.size() >= 12) break;
        }
        String[] tokens = q.split("[\\s,，。？?！!、：:；;（）()\\-/]+");
        for (String tok : tokens) {
            String clean = tok.trim();
            if (clean.length() < 2) continue;
            for (WikiFeedHit h : searchCachedWikiFeed(ctx, clean)) {
                if (!matched.containsKey(h.relPath)) {
                    matched.put(h.relPath, h);
                    if (matched.size() >= 14) break;
                }
            }
            if (matched.size() >= 14) break;
        }
        // Supplement with latest desktop Wiki entries if few direct keyword hits
        if (matched.size() < 6) {
            for (WikiFeedHit h : searchCachedWikiFeed(ctx, "")) {
                if (!matched.containsKey(h.relPath)) {
                    matched.put(h.relPath, h);
                    if (matched.size() >= 10) break;
                }
            }
        }

        StringBuilder contextSb = new StringBuilder();
        String digest = loadCachedDigest(ctx);
        if (digest != null && !digest.trim().isEmpty()) {
            String d = digest.trim();
            if (d.length() > 2200) d = d.substring(0, 2200) + "\n…（已截断）";
            contextSb.append("## 电脑端动态治理简报\n").append(d).append("\n\n");
        }
        if (!matched.isEmpty()) {
            contextSb.append("## 电脑端知识库相关 Wiki 词条\n");
            for (WikiFeedHit h : matched.values()) {
                contextSb.append("- **").append(h.title).append("** (`").append(h.relPath).append("`)");
                if (!h.excerpt.isEmpty()) {
                    contextSb.append("：").append(h.excerpt);
                }
                contextSb.append("\n");
            }
            contextSb.append("\n");
        }

        // 2. Also include recent local mobile daily reports (last 7 days)
        try {
            String today = SyncScheduler.todayDay(System.currentTimeMillis());
            List<String> days = SyncScheduler.recentPastDays(today, 7);
            if (!days.isEmpty()) {
                List<EventQueue.ExportRecord> exports = EventQueue.get(ctx.getApplicationContext())
                        .exportsInRange(days.get(0), today);
                if (!exports.isEmpty()) {
                    contextSb.append("## 近期手机日报摘要\n");
                    int added = 0;
                    for (int i = exports.size() - 1; i >= 0 && added < 3; i--) {
                        EventQueue.ExportRecord rec = exports.get(i);
                        if (rec.markdown == null || rec.markdown.trim().isEmpty()) continue;
                        String snippet = rec.markdown.trim();
                        if (snippet.length() > 1400) snippet = snippet.substring(0, 1400) + "\n…";
                        contextSb.append("### ").append(rec.day).append("\n").append(snippet).append("\n\n");
                        added++;
                    }
                }
            }
        } catch (Exception ignored) {
        }

        if (contextSb.length() == 0) {
            throw new IllegalStateException("本地暂无已同步的电脑知识库或日报缓存，请先点「刷新云端简报」拉取数据");
        }

        String sysPrompt = "你是 ArkMind 个人知识库问答助手。请严格根据下面从用户电脑知识库与近期日报中检索到的资料，"
                + "用简洁清晰的中文直接回答用户问题。回答末尾用 1-3 条简短列出参考的 Wiki 词条名或日报日期。"
                + "如果资料里没有相关信息，请诚实说明未查到，不要编造。";
        String userPrompt = "用户问题：" + q + "\n\n<knowledge_context>\n" + contextSb.toString() + "</knowledge_context>";
        return LlmClient.complete(
                cfg.getLlmBaseUrl(),
                cfg.getLlmModel(),
                cfg.getLlmApiKey(),
                cfg.getLlmApiFormat(),
                sysPrompt,
                userPrompt,
                1600);
    }

    static final class LiveSearchHit {
        final String title;
        final String path;
        final String heading;
        final int startLine;
        final int endLine;
        final String snippet;
        final String content;

        LiveSearchHit(String title, String path, String heading, int startLine, int endLine, String snippet, String content) {
            this.title = title == null ? "" : title;
            this.path = path == null ? "" : path;
            this.heading = heading == null ? "" : heading;
            this.startLine = startLine;
            this.endLine = endLine;
            this.snippet = snippet == null ? "" : snippet;
            this.content = content == null ? "" : content;
        }

        String locationLabel() {
            StringBuilder sb = new StringBuilder(path);
            if (!heading.isEmpty()) sb.append(" · ").append(heading);
            if (startLine > 0) {
                sb.append(" (L").append(startLine);
                if (endLine > startLine) sb.append("-").append(endLine);
                sb.append(")");
            }
            return sb.toString();
        }
    }

    static final class LiveSearchResult {
        final String channelLabel;
        final boolean isLiveDesktop;
        final long searchMs;
        final List<LiveSearchHit> hits;

        LiveSearchResult(String channelLabel, boolean isLiveDesktop, long searchMs, List<LiveSearchHit> hits) {
            this.channelLabel = channelLabel;
            this.isLiveDesktop = isLiveDesktop;
            this.searchMs = searchMs;
            this.hits = hits;
        }
    }

    static final class QaResult {
        final String answer;
        final LiveSearchResult search;

        QaResult(String answer, LiveSearchResult search) {
            this.answer = answer;
            this.search = search;
        }
    }

    private static String resolveSyncRootUrl(Context ctx) throws Exception {
        String feedBase = resolveFeedBaseUrl(ctx);
        String trimmed = feedBase.endsWith("/") ? feedBase.substring(0, feedBase.length() - 1) : feedBase;
        int lastSlash = trimmed.lastIndexOf('/');
        String parent = lastSlash > 0 ? trimmed.substring(0, lastSlash + 1) : feedBase;
        return parent + "_sync/";
    }

    private static List<LiveSearchHit> parseSearchResultsArray(JSONArray arr) {
        List<LiveSearchHit> hits = new ArrayList<LiveSearchHit>();
        if (arr == null) return hits;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            hits.add(new LiveSearchHit(
                    o.optString("title", ""),
                    o.optString("path", ""),
                    o.optString("heading", ""),
                    o.optInt("startLine", 0),
                    o.optInt("endLine", 0),
                    o.optString("snippet", ""),
                    o.optString("content", "")));
        }
        return hits;
    }

    private static LiveSearchResult tryDirectDesktopApiSearch(AppConfig cfg, String query, int topK) {
        String baseUrl = cfg.getDesktopApiUrl();
        if (baseUrl.isEmpty()) return null;
        try {
            String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            URL url = new URL(cleanBase + "/api/v1/projects/current/search");
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
            try {
                conn.setConnectTimeout(3500);
                conn.setReadTimeout(8000);
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                String tok = cfg.getDesktopApiToken();
                if (!tok.isEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer " + tok);
                }
                conn.setDoOutput(true);
                JSONObject reqBody = new JSONObject();
                reqBody.put("query", query);
                reqBody.put("topK", topK);
                reqBody.put("includeContent", true);
                byte[] payload = reqBody.toString().getBytes(StandardCharsets.UTF_8);
                java.io.OutputStream os = conn.getOutputStream();
                os.write(payload);
                os.close();

                if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return null;
                java.io.InputStream is = conn.getInputStream();
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) >= 0) baos.write(buf, 0, n);
                is.close();
                JSONObject root = new JSONObject(new String(baos.toByteArray(), StandardCharsets.UTF_8));
                List<LiveSearchHit> hits = parseSearchResultsArray(root.optJSONArray("results"));
                long ms = root.optLong("searchMs", 0L);
                return new LiveSearchResult("直连电脑端全量知识库", true, ms, hits);
            } finally {
                conn.disconnect();
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    private static LiveSearchResult tryWebDavRemoteSearch(Context ctx, AppConfig cfg, String query, int topK) {
        if (!cfg.hasWebdav()) return null;
        try {
            String syncRoot = resolveSyncRootUrl(ctx);
            String reqId = "q_" + System.currentTimeMillis() + "_" + (int) (Math.random() * 9000 + 1000);
            URL qUrl = new URL(syncRoot + "queries/" + reqId + ".json");
            URL aUrl = new URL(syncRoot + "answers/" + reqId + ".json");
            JSONObject reqJson = new JSONObject();
            reqJson.put("id", reqId);
            reqJson.put("query", query);
            reqJson.put("topK", topK);

            WebDavClient.uploadJson(qUrl, cfg.getWebdavUser(), cfg.getWebdavPass(), reqJson.toString());

            String auth = WebDavClient.basicAuthHeader(cfg.getWebdavUser(), cfg.getWebdavPass());
            long startWait = System.currentTimeMillis();
            String ansRaw = null;
            while (System.currentTimeMillis() - startWait < 14000L) {
                try {
                    Thread.sleep(1200L);
                } catch (InterruptedException ie) {
                    break;
                }
                try {
                    ansRaw = WebDavClient.downloadText(aUrl, auth);
                    if (ansRaw != null && !ansRaw.trim().isEmpty()) {
                        break;
                    }
                } catch (Exception ignored) {
                }
            }
            if (ansRaw == null || ansRaw.trim().isEmpty()) {
                WebDavClient.deleteSilently(qUrl, cfg.getWebdavUser(), cfg.getWebdavPass());
                return null;
            }
            WebDavClient.deleteSilently(aUrl, cfg.getWebdavUser(), cfg.getWebdavPass());
            JSONObject ansObj = new JSONObject(ansRaw.trim());
            if (!ansObj.optBoolean("ok", false)) return null;
            List<LiveSearchHit> hits = parseSearchResultsArray(ansObj.optJSONArray("results"));
            long ms = ansObj.optLong("searchMs", 0L);
            return new LiveSearchResult("坚果云实时查电脑全库", true, ms, hits);
        } catch (Exception ignored) {
            return null;
        }
    }

    static LiveSearchResult searchDesktopLive(Context ctx, String query, int topK) {
        AppConfig cfg = AppConfig.get(ctx.getApplicationContext());
        // Tier 1: Direct LAN / Tailscale API (millisecond)
        LiveSearchResult direct = tryDirectDesktopApiSearch(cfg, query, topK);
        if (direct != null) return direct;

        // Tier 2: WebDAV / Jianguoyun Real-Time Remote Query Relay (works anywhere on 5G)
        LiveSearchResult relay = tryWebDavRemoteSearch(ctx, cfg, query, topK);
        if (relay != null) return relay;

        // Tier 3: Offline local cache fallback
        List<LiveSearchHit> fallback = new ArrayList<LiveSearchHit>();
        for (WikiFeedHit h : searchCachedWikiFeed(ctx, query)) {
            fallback.add(new LiveSearchHit(h.title, h.relPath, "", 0, 0, h.excerpt, h.excerpt));
            if (fallback.size() >= topK) break;
        }
        return new LiveSearchResult("离线缓存快照（电脑端未在线）", false, 0L, fallback);
    }

    private static QaResult tryDirectDesktopAgentChat(AppConfig cfg, String question) {
        return tryDirectDesktopAgentChat(cfg, question, null);
    }

    private static QaResult tryDirectDesktopAgentChat(AppConfig cfg, String question, List<String[]> historyTurns) {
        String baseUrl = cfg.getDesktopApiUrl();
        if (baseUrl == null || baseUrl.trim().isEmpty()) return null;
        long t0 = System.currentTimeMillis();
        try {
            String cleanBase = baseUrl.trim();
            if (cleanBase.endsWith("/")) cleanBase = cleanBase.substring(0, cleanBase.length() - 1);
            URL url = new URL(cleanBase + "/api/v1/projects/current/chat");
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
            try {
                conn.setConnectTimeout(3000);
                conn.setReadTimeout(65000);
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                String tok = cfg.getDesktopApiToken();
                if (tok != null && !tok.isEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer " + tok);
                }
                conn.setDoOutput(true);

                JSONObject tools = new JSONObject();
                tools.put("wiki", true);
                tools.put("web", false);
                tools.put("anytxt", false);
                tools.put("allowWikiWrite", false);

                JSONObject reqBody = new JSONObject();
                reqBody.put("message", question);
                reqBody.put("mode", "standard");
                reqBody.put("stream", false);
                reqBody.put("historyExplicit", true);
                JSONArray histArr = new JSONArray();
                if (historyTurns != null) {
                    for (String[] turn : historyTurns) {
                        if (turn == null || turn.length < 2) continue;
                        if (turn[0] != null && !turn[0].trim().isEmpty()) {
                            JSONObject u = new JSONObject();
                            u.put("role", "user");
                            u.put("content", turn[0].trim());
                            histArr.put(u);
                        }
                        if (turn[1] != null && !turn[1].trim().isEmpty()) {
                            JSONObject a = new JSONObject();
                            a.put("role", "assistant");
                            a.put("content", turn[1].trim());
                            histArr.put(a);
                        }
                    }
                }
                reqBody.put("history", histArr);
                reqBody.put("tools", tools);
                reqBody.put("topK", 8);
                reqBody.put("includeContent", true);

                byte[] payload = reqBody.toString().getBytes(StandardCharsets.UTF_8);
                java.io.OutputStream os = conn.getOutputStream();
                os.write(payload);
                os.close();

                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) return null;
                java.io.InputStream is = conn.getInputStream();
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) >= 0) baos.write(buf, 0, n);
                is.close();

                JSONObject root = new JSONObject(new String(baos.toByteArray(), StandardCharsets.UTF_8));
                if (!root.optBoolean("ok", false)) return null;

                String answer = "";
                JSONObject msgObj = root.optJSONObject("message");
                if (msgObj != null) {
                    answer = msgObj.optString("content", "").trim();
                } else {
                    answer = root.optString("message", "").trim();
                }
                if (answer.isEmpty()) return null;

                List<LiveSearchHit> refs = new ArrayList<LiveSearchHit>();
                JSONArray refArr = root.optJSONArray("references");
                if (refArr != null) {
                    for (int i = 0; i < refArr.length(); i++) {
                        JSONObject r = refArr.optJSONObject(i);
                        if (r == null) continue;
                        String title = r.optString("title", "");
                        String path = r.optString("path", "");
                        String snippet = r.optString("snippet", "");
                        if (!title.isEmpty() || !path.isEmpty()) {
                            refs.add(new LiveSearchHit(
                                    title.isEmpty() ? path : title,
                                    path,
                                    r.optString("heading", ""),
                                    r.optInt("startLine", 0),
                                    r.optInt("endLine", 0),
                                    snippet,
                                    snippet));
                        }
                    }
                }
                long elapsed = System.currentTimeMillis() - t0;
                LiveSearchResult searchInfo = new LiveSearchResult(
                        "局域网直连电脑端 Agent（免配手机模型 · 只读查库）", true, elapsed, refs);
                return new QaResult(answer, searchInfo);
            } finally {
                conn.disconnect();
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    static QaResult askKnowledgeBaseLive(Context ctx, String question) throws Exception {
        String q = question == null ? "" : question.trim();
        if (q.isEmpty()) {
            throw new IllegalArgumentException("请先输入你想查询的问题");
        }
        AppConfig cfg = AppConfig.get(ctx.getApplicationContext());

        // Tier 0: Same-LAN Direct Desktop Agent Chat (/api/v1/projects/current/chat)
        // Reuses Desktop's full hybrid search + SAG2 graph + LLM routing (no mobile API key needed!)
        QaResult desktopAgentRes = tryDirectDesktopAgentChat(cfg, q);
        if (desktopAgentRes != null) {
            return desktopAgentRes;
        }

        if (!cfg.isLlmEnabled() || !cfg.hasLlmCredentials()) {
            throw new IllegalStateException(
                    cfg.hasDesktopApi()
                            ? "电脑端局域网直连未响应，且手机端未配置回退大模型 API（请在设置中配置或确认电脑端已开启）"
                            : "请先在「设置 → 同步与云盘」配对电脑端局域网直连，或在「设置 → 模型配置」填写大模型 API");
        }

        LiveSearchResult live = searchDesktopLive(ctx, q, 8);
        StringBuilder contextSb = new StringBuilder();
        if (!live.hits.isEmpty()) {
            contextSb.append("## 检索命中的电脑知识库原文（通道：").append(live.channelLabel).append("）\n");
            for (int i = 0; i < live.hits.size(); i++) {
                LiveSearchHit h = live.hits.get(i);
                contextSb.append("### [").append(i + 1).append("] ").append(h.title)
                        .append("（").append(h.locationLabel()).append("）\n");
                String body = !h.content.isEmpty() ? h.content : h.snippet;
                if (body.length() > 1500) body = body.substring(0, 1500) + "\n…";
                contextSb.append(body).append("\n\n");
            }
        }

        if (!live.isLiveDesktop) {
            String digest = loadCachedDigest(ctx);
            if (digest != null && !digest.trim().isEmpty()) {
                String d = digest.trim();
                if (d.length() > 1600) d = d.substring(0, 1600) + "\n…";
                contextSb.append("## 桌面端动态治理简报\n").append(d).append("\n\n");
            }
        }

        // Also supplement with last 3 local mobile daily reports
        try {
            String today = SyncScheduler.todayDay(System.currentTimeMillis());
            List<String> days = SyncScheduler.recentPastDays(today, 5);
            if (!days.isEmpty()) {
                List<EventQueue.ExportRecord> exports = EventQueue.get(ctx.getApplicationContext())
                        .exportsInRange(days.get(0), today);
                if (!exports.isEmpty()) {
                    contextSb.append("## 手机端近期日报\n");
                    int added = 0;
                    for (int i = exports.size() - 1; i >= 0 && added < 2; i--) {
                        EventQueue.ExportRecord rec = exports.get(i);
                        if (rec.markdown == null || rec.markdown.trim().isEmpty()) continue;
                        String snippet = rec.markdown.trim();
                        if (snippet.length() > 1000) snippet = snippet.substring(0, 1000) + "\n…";
                        contextSb.append("### ").append(rec.day).append("\n").append(snippet).append("\n\n");
                        added++;
                    }
                }
            }
        } catch (Exception ignored) {
        }

        if (contextSb.length() == 0) {
            throw new IllegalStateException("未检索到任何知识库内容，请确认电脑端 ArkMind 已开机并开启云同步");
        }

        String sysPrompt = "你是 ArkMind 个人知识库问答助手。请严格根据下面从用户电脑全量知识库与近期日报中检索到的原文片段，"
                + "用简洁准确的中文直接回答用户问题，并在末尾列出引用出处（文件名、章节或行号）。"
                + "若检索到的原文未提及该信息，请明确说明未查到，绝不编造。";
        String userPrompt = "用户问题：" + q + "\n\n<knowledge_context>\n" + contextSb.toString() + "</knowledge_context>";
        String answer = LlmClient.complete(
                cfg.getLlmBaseUrl(),
                cfg.getLlmModel(),
                cfg.getLlmApiKey(),
                cfg.getLlmApiFormat(),
                sysPrompt,
                userPrompt,
                1800);
        return new QaResult(answer, live);
    }

    static QaResult askKnowledgeBaseForVoiceCall(Context ctx, String question, List<String[]> historyTurns) throws Exception {
        String q = question == null ? "" : question.trim();
        if (q.isEmpty()) {
            throw new IllegalArgumentException("未识别到语音内容");
        }
        AppConfig cfg = AppConfig.get(ctx.getApplicationContext());

        // Live snapshot of user's active Todos & pending AI Suggestions so voice call can discuss & mutate them
        String todoSugCtx = VoiceCallActionBridge.buildLiveTodoAndSuggestionContext(ctx);
        String actionRule = VoiceCallActionBridge.buildActionProtocolInstruction() + "\n" + VoiceCallActionBridge.buildVisualProtocolInstruction();

        // Tier 0: Direct Desktop Agent Chat with voice-call spoken style + live todos/suggestions + action protocol
        StringBuilder vmSb = new StringBuilder();
        vmSb.append("[语音通话模式：用户正在与你实时语音对话。请结合个人知识库与下方当前待办/AI建议，用自然、温暖、简洁的中文口语直接回答，先说结论再补关键细节，控制在2到4句话以内；绝对不要输出Markdown符号、星号、井号、列表编号或链接。]");
        if (!todoSugCtx.isEmpty()) {
            vmSb.append("\n").append(todoSugCtx);
        }
        vmSb.append("\n").append(actionRule).append("\n用户说：").append(q);
        QaResult desktopRes = tryDirectDesktopAgentChat(cfg, vmSb.toString(), historyTurns);
        if (desktopRes != null) {
            return desktopRes;
        }

        if (!cfg.isLlmEnabled() || !cfg.hasLlmCredentials()) {
            throw new IllegalStateException(
                    cfg.hasDesktopApi()
                            ? "电脑端暂未在线，且手机端未配置回退大模型，请在设置中确认电脑端已开启或填写大模型接口"
                            : "请先在设置中配对电脑端直连，或配置手机端大模型接口");
        }

        LiveSearchResult live = searchDesktopLive(ctx, q, 6);
        StringBuilder contextSb = new StringBuilder();
        if (!live.hits.isEmpty()) {
            contextSb.append("## 命中的知识库内容（").append(live.channelLabel).append("）\n");
            for (int i = 0; i < live.hits.size(); i++) {
                LiveSearchHit h = live.hits.get(i);
                contextSb.append("### ").append(h.title).append("\n");
                String body = !h.content.isEmpty() ? h.content : h.snippet;
                if (body.length() > 1000) body = body.substring(0, 1000) + "…";
                contextSb.append(body).append("\n\n");
            }
        }

        if (!live.isLiveDesktop) {
            String digest = loadCachedDigest(ctx);
            if (digest != null && !digest.trim().isEmpty()) {
                String d = digest.trim();
                if (d.length() > 1200) d = d.substring(0, 1200) + "…";
                contextSb.append("## 桌面端知识库简报\n").append(d).append("\n\n");
            }
        }

        // Supplement with today's voice notes & recent daily reports for fresh context
        try {
            String today = VoiceStore.todayString();
            List<VoiceStore.Segment> segs = VoiceStore.loadSegments(ctx.getApplicationContext(), today);
            if (segs != null && !segs.isEmpty()) {
                StringBuilder vsb = new StringBuilder();
                int start = Math.max(0, segs.size() - 8);
                for (int i = start; i < segs.size(); i++) {
                    VoiceStore.Segment seg = segs.get(i);
                    if (seg != null && seg.text != null && !seg.text.trim().isEmpty()) {
                        vsb.append("- ").append(VoiceStore.formatClockTime(seg.timestampMs))
                                .append(" ").append(seg.text.trim()).append("\n");
                    }
                }
                if (vsb.length() > 0) {
                    contextSb.append("## 今日语音记录\n").append(vsb).append("\n");
                }
            }
        } catch (Exception ignored) {
        }

        try {
            String todayDay = SyncScheduler.todayDay(System.currentTimeMillis());
            List<String> days = SyncScheduler.recentPastDays(todayDay, 3);
            if (!days.isEmpty()) {
                List<EventQueue.ExportRecord> exports = EventQueue.get(ctx.getApplicationContext())
                        .exportsInRange(days.get(0), todayDay);
                if (!exports.isEmpty()) {
                    contextSb.append("## 手机端近期日报\n");
                    int added = 0;
                    for (int i = exports.size() - 1; i >= 0 && added < 2; i--) {
                        EventQueue.ExportRecord rec = exports.get(i);
                        if (rec.markdown == null || rec.markdown.trim().isEmpty()) continue;
                        String snippet = rec.markdown.trim();
                        if (snippet.length() > 800) snippet = snippet.substring(0, 800) + "…";
                        contextSb.append("### ").append(rec.day).append("\n").append(snippet).append("\n\n");
                        added++;
                    }
                }
            }
        } catch (Exception ignored) {
        }

        StringBuilder convSb = new StringBuilder();
        if (historyTurns != null && !historyTurns.isEmpty()) {
            convSb.append("## 最近通话上下文\n");
            for (String[] turn : historyTurns) {
                if (turn == null || turn.length < 2) continue;
                convSb.append("用户：").append(turn[0]).append("\n");
                convSb.append("助手：").append(turn[1]).append("\n");
            }
            convSb.append("\n");
        }

        String sysPrompt = "你是 ArkMind 个人知识库实时语音助手，正在和用户进行语音通话。"
                + "请优先根据提供的个人知识库、当前待办/AI建议和今日记录回答；回答必须像真人打电话一样自然简洁，先给结论再补要点，控制在2到4句话以内。"
                + "严禁输出任何Markdown格式、星号、井号、列表编号或网址。如果知识库里没查到，直接坦诚说没查到即可。\n"
                + actionRule;
        if (!todoSugCtx.isEmpty()) {
            contextSb.insert(0, todoSugCtx + "\n\n");
        }
        String userPrompt = convSb.toString()
                + "用户刚才说：" + q + "\n\n<knowledge_context>\n"
                + (contextSb.length() > 0 ? contextSb.toString() : "（当前未命中特定知识库条目）")
                + "</knowledge_context>";
        String answer = LlmClient.complete(
                cfg.getLlmBaseUrl(),
                cfg.getLlmModel(),
                cfg.getLlmApiKey(),
                cfg.getLlmApiFormat(),
                sysPrompt,
                userPrompt,
                1100);
        return new QaResult(answer, live);
    }

    static String completeQuickJsonPrompt(Context ctx, String sysPrompt, String userPrompt) {
        AppConfig cfg = AppConfig.get(ctx.getApplicationContext());
        // Try Desktop Agent first if LAN/Tailscale is configured
        try {
            QaResult desktopRes = tryDirectDesktopAgentChat(
                    cfg,
                    sysPrompt + "\n\n" + userPrompt,
                    null);
            if (desktopRes != null && desktopRes.answer != null && !desktopRes.answer.trim().isEmpty()) {
                return desktopRes.answer.trim();
            }
        } catch (Throwable ignored) {
        }
        // Fallback to mobile LLM if configured
        try {
            if (cfg.isLlmEnabled() && cfg.hasLlmCredentials()) {
                return LlmClient.complete(
                        cfg.getLlmBaseUrl(),
                        cfg.getLlmModel(),
                        cfg.getLlmApiKey(),
                        cfg.getLlmApiFormat(),
                        sysPrompt,
                        userPrompt,
                        800);
            }
        } catch (Throwable ignored) {
        }
        return "";
    }
}
