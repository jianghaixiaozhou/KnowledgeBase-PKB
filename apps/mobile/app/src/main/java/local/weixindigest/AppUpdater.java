package local.weixindigest;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

final class AppUpdater {
    static final class UpdateInfo {
        final long versionCode;
        final String versionName;
        final String downloadUrl;
        final String authHeader;
        final String acceptHeader;
        final String sha256;
        final String changelog;
        final String sourceLabel;

        UpdateInfo(
                long versionCode,
                String versionName,
                String downloadUrl,
                String authHeader,
                String acceptHeader,
                String sha256,
                String changelog,
                String sourceLabel) {
            this.versionCode = versionCode;
            this.versionName = versionName == null ? "" : versionName.trim();
            this.downloadUrl = downloadUrl == null ? "" : downloadUrl.trim();
            this.authHeader = authHeader;
            this.acceptHeader = acceptHeader;
            this.sha256 = sha256 == null ? "" : sha256.trim().toLowerCase(Locale.ROOT);
            this.changelog = changelog == null ? "" : changelog.trim();
            this.sourceLabel = sourceLabel == null ? "" : sourceLabel;
        }
    }

    static final class CheckOutcome {
        final boolean hasUpdate;
        final UpdateInfo info;
        final long localVersionCode;
        final String localVersionName;
        final String summaryMessage;

        CheckOutcome(
                boolean hasUpdate,
                UpdateInfo info,
                long localVersionCode,
                String localVersionName,
                String summaryMessage) {
            this.hasUpdate = hasUpdate;
            this.info = info;
            this.localVersionCode = localVersionCode;
            this.localVersionName = localVersionName;
            this.summaryMessage = summaryMessage;
        }
    }

    private static final Pattern VERSION_CODE_TAG_RE = Pattern.compile(
            "(?i)versionCode\\s*[:=]\\s*(\\d+)");

    private AppUpdater() {}

    private static String inferWebdavUpdateUrlWithFolder(String digestWebdavUrl, String folderName) {
        if (digestWebdavUrl == null || digestWebdavUrl.trim().isEmpty()) return "";
        try {
            URL base = WebDavClient.normalizeDirUrl(digestWebdavUrl);
            URI uri = base.toURI();
            String path = uri.getRawPath();
            if (path == null || path.isEmpty() || "/".equals(path)) {
                return base.toURI().resolve(WebDavClient.encodePathSegment(folderName) + "/").toString();
            }
            String trimmed = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
            int slash = trimmed.lastIndexOf('/');
            String parentPath = slash >= 0 ? trimmed.substring(0, slash + 1) : "/";
            URI parentUri = new URI(uri.getScheme(), uri.getAuthority(), parentPath, null, null);
            return parentUri.resolve(WebDavClient.encodePathSegment(folderName) + "/").toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    static String inferDefaultWebdavUpdateUrl(String digestWebdavUrl) {
        return inferWebdavUpdateUrlWithFolder(digestWebdavUrl, "日迹更新");
    }

    static String inferLegacyWebdavUpdateUrl(String digestWebdavUrl) {
        return inferWebdavUpdateUrlWithFolder(digestWebdavUrl, "舟报更新");
    }

    private static List<Integer> parseVersionParts(String versionName) {
        List<Integer> parts = new ArrayList<Integer>();
        if (versionName == null) return parts;
        String v = versionName.trim();
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        String[] tokens = v.split("[._\\-+]");
        for (String tok : tokens) {
            if (tok.isEmpty()) continue;
            StringBuilder digits = new StringBuilder();
            for (int i = 0; i < tok.length(); i++) {
                char c = tok.charAt(i);
                if (Character.isDigit(c)) digits.append(c);
                else break;
            }
            if (digits.length() > 0) {
                try {
                    parts.add(Integer.parseInt(digits.toString()));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return parts;
    }

    static int compareVersionNames(String a, String b) {
        List<Integer> pa = parseVersionParts(a);
        List<Integer> pb = parseVersionParts(b);
        int len = Math.max(pa.size(), pb.size());
        for (int i = 0; i < len; i++) {
            int va = i < pa.size() ? pa.get(i) : 0;
            int vb = i < pb.size() ? pb.get(i) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    static boolean isNewer(long remoteCode, String remoteName, long localCode, String localName) {
        if (remoteCode > 0 && localCode > 0) {
            if (remoteCode != localCode) {
                return remoteCode > localCode;
            }
            return compareVersionNames(remoteName, localName) > 0;
        }
        return compareVersionNames(remoteName, localName) > 0;
    }

    static UpdateInfo parseLatestJson(String json, String manifestUrl, String authHeader)
            throws Exception {
        JSONObject obj = new JSONObject(json.trim());
        long versionCode = obj.optLong("versionCode", 0L);
        String versionName = obj.optString("versionName", "").trim();
        String sha256 = obj.optString("sha256", "").trim();
        String changelog = obj.optString("changelog", "").trim();

        String explicitUrl = obj.optString("apkUrl", "").trim();
        String apkFile = obj.optString("apkFile", "").trim();
        String downloadUrl;
        if (!explicitUrl.isEmpty()) {
            URI u = new URI(explicitUrl);
            if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null) {
                throw new IllegalArgumentException("apkUrl 必须使用 https://");
            }
            downloadUrl = u.toASCIIString();
        } else {
            String relFile = apkFile.isEmpty() ? "日迹.apk" : apkFile;
            URI baseUri = new URI(manifestUrl);
            String encodedRel = relFile.contains("/") ? relFile : WebDavClient.encodePathSegment(relFile);
            downloadUrl = baseUri.resolve(encodedRel).toString();
        }
        if (versionCode <= 0 && versionName.isEmpty()) {
            throw new IllegalArgumentException("latest.json 缺少 versionCode 或 versionName");
        }
        return new UpdateInfo(
                versionCode,
                versionName.isEmpty() ? String.valueOf(versionCode) : versionName,
                downloadUrl,
                authHeader,
                null,
                sha256,
                changelog,
                "更新清单");
    }

    static UpdateInfo parseGithubReleaseJson(String json, String tokenOrNull) throws Exception {
        JSONObject root = new JSONObject(json.trim());
        String tagName = root.optString("tag_name", "").trim();
        String relName = root.optString("name", "").trim();
        String body = root.optString("body", "").trim();

        String versionName = tagName;
        if (versionName.startsWith("v") || versionName.startsWith("V")) {
            versionName = versionName.substring(1).trim();
        }
        if (versionName.isEmpty()) {
            versionName = relName;
        }

        long versionCode = 0L;
        Matcher m = VERSION_CODE_TAG_RE.matcher(body);
        if (m.find()) {
            try {
                versionCode = Long.parseLong(m.group(1));
            } catch (NumberFormatException ignored) {
            }
        }

        JSONArray assets = root.optJSONArray("assets");
        if (assets == null || assets.length() == 0) {
            throw new IOException("该 GitHub Release 尚未上传 .apk 安装包");
        }
        JSONObject chosen = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) continue;
            String name = a.optString("name", "").toLowerCase(Locale.ROOT);
            if (!name.endsWith(".apk")) continue;
            if (chosen == null || name.contains("arkmind") || name.contains("日迹") || name.contains("riji")
                    || name.contains("舟报") || name.contains("zhoubao")) {
                chosen = a;
            }
        }
        if (chosen == null) {
            throw new IOException("该 GitHub Release 中未找到 .apk 资产");
        }

        String token = tokenOrNull == null ? "" : tokenOrNull.trim();
        String downloadUrl;
        String authHeader = null;
        String acceptHeader = null;
        if (!token.isEmpty()) {
            downloadUrl = chosen.optString("url", "").trim();
            if (downloadUrl.isEmpty()) {
                downloadUrl = chosen.optString("browser_download_url", "").trim();
            }
            authHeader = "Bearer " + token;
            acceptHeader = "application/octet-stream";
        } else {
            downloadUrl = chosen.optString("browser_download_url", "").trim();
        }
        if (downloadUrl.isEmpty()) {
            throw new IOException("GitHub Release APK 下载地址为空");
        }
        return new UpdateInfo(
                versionCode,
                versionName,
                downloadUrl,
                authHeader,
                acceptHeader,
                "",
                body,
                "GitHub Release");
    }

    static long currentVersionCode(Context context) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) {
                return pi.getLongVersionCode();
            }
            //noinspection deprecation
            return pi.versionCode;
        } catch (Exception ex) {
            return 1L;
        }
    }

    static String currentVersionName(Context context) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "3.5";
        } catch (Exception ex) {
            return "3.5";
        }
    }

    static CheckOutcome checkForUpdate(Context context) throws Exception {
        Context appCtx = context.getApplicationContext();
        AppConfig cfg = AppConfig.get(appCtx);
        long localCode = currentVersionCode(appCtx);
        String localName = currentVersionName(appCtx);
        String channel = cfg.getUpdateChannel();

        UpdateInfo remote;
        if (AppConfig.UPDATE_CHANNEL_GITHUB.equals(channel)) {
            String repo = cfg.getUpdateGithubRepo();
            if (!repo.contains("/")) {
                throw new IllegalArgumentException("GitHub 仓库格式应为 owner/repo");
            }
            String token = cfg.getUpdateGithubToken().trim();
            String auth = token.isEmpty() ? null : ("Bearer " + token);
            URL listUrl = new URL("https://api.github.com/repos/" + repo + "/releases?per_page=20");
            String listJson = WebDavClient.downloadText(listUrl, auth);
            UpdateInfo found = null;
            if (listJson != null && listJson.trim().startsWith("[")) {
                JSONArray arr = new JSONArray(listJson.trim());
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject rel = arr.optJSONObject(i);
                    if (rel == null || rel.optBoolean("draft", false)) continue;
                    try {
                        UpdateInfo cand = parseGithubReleaseJson(rel.toString(), token);
                        if (found == null || isNewer(cand.versionCode, cand.versionName, found.versionCode, found.versionName)) {
                            found = cand;
                        }
                    } catch (Exception ignored) {
                        // Skip desktop-only releases without .apk assets
                    }
                }
            }
            if (found != null) {
                remote = found;
            } else {
                URL apiUrl = new URL("https://api.github.com/repos/" + repo + "/releases/latest");
                String json = WebDavClient.downloadText(apiUrl, auth);
                if (json == null) {
                    throw new IOException("GitHub 仓库暂无已发布的 APK Release（私有仓库请在下方填写只读 Token）");
                }
                remote = parseGithubReleaseJson(json, token);
            }
        } else if (AppConfig.UPDATE_CHANNEL_CUSTOM.equals(channel)) {
            String customUrl = cfg.getUpdateCustomJsonUrl();
            if (customUrl.isEmpty()) {
                throw new IllegalArgumentException("请先在「设置 → 端侧自动升级」填写自定义 JSON 地址");
            }
            String json = WebDavClient.downloadText(new URL(customUrl), null);
            if (json == null) {
                throw new IOException("未找到更新清单（HTTP 404）：" + customUrl);
            }
            remote = parseLatestJson(json, customUrl, null);
        } else {
            if (!cfg.hasWebdav()) {
                throw new IllegalArgumentException("使用 WebDAV 更新通道需先配置 WebDAV 账号与密码");
            }
            String davDir = cfg.getEffectiveUpdateWebdavUrl();
            if (davDir.isEmpty()) {
                throw new IllegalArgumentException("请填写 WebDAV 更新目录地址");
            }
            URL base = WebDavClient.normalizeDirUrl(davDir);
            URL manifestUrl = base.toURI().resolve("latest.json").toURL();
            String auth = WebDavClient.basicAuthHeader(cfg.getWebdavUser(), cfg.getWebdavPass());
            String json = WebDavClient.downloadText(manifestUrl, auth);
            if (json == null && cfg.getUpdateWebdavUrl().trim().isEmpty()) {
                String legacyDir = inferLegacyWebdavUpdateUrl(cfg.getWebdavUrl().trim());
                if (!legacyDir.isEmpty() && !legacyDir.equals(davDir)) {
                    URL legacyBase = WebDavClient.normalizeDirUrl(legacyDir);
                    URL legacyManifest = legacyBase.toURI().resolve("latest.json").toURL();
                    String legacyJson = WebDavClient.downloadText(legacyManifest, auth);
                    if (legacyJson != null) {
                        json = legacyJson;
                        manifestUrl = legacyManifest;
                    }
                }
            }
            if (json == null) {
                throw new IOException("更新目录中未找到 latest.json：" + manifestUrl);
            }
            remote = parseLatestJson(json, manifestUrl.toString(), auth);
        }

        cfg.recordUpdateCheckNow();
        boolean newer = isNewer(remote.versionCode, remote.versionName, localCode, localName);
        if (!newer) {
            return new CheckOutcome(
                    false,
                    remote,
                    localCode,
                    localName,
                    "当前已是最新版本 v" + localName + " (Build " + localCode + ")");
        }
        return new CheckOutcome(
                true,
                remote,
                localCode,
                localName,
                "发现新版本 v" + remote.versionName
                        + (remote.versionCode > 0 ? (" (Build " + remote.versionCode + ")") : ""));
    }

    static File downloadUpdate(
            Context context, UpdateInfo info, WebDavClient.ProgressListener listener)
            throws Exception {
        Context appCtx = context.getApplicationContext();
        File finalApk = AppFileProvider.apkFile(appCtx);
        File partApk = new File(finalApk.getParentFile(), "riji-update.apk.part");
        if (partApk.exists()) {
            //noinspection ResultOfMethodCallIgnored
            partApk.delete();
        }

        String actualSha = WebDavClient.downloadToFile(
                new URL(info.downloadUrl),
                info.authHeader,
                info.acceptHeader,
                partApk,
                listener);

        if (!info.sha256.isEmpty() && !info.sha256.equalsIgnoreCase(actualSha)) {
            //noinspection ResultOfMethodCallIgnored
            partApk.delete();
            throw new IOException("安装包 SHA-256 校验不匹配，已中止安装");
        }

        PackageManager pm = appCtx.getPackageManager();
        PackageInfo archiveInfo = pm.getPackageArchiveInfo(partApk.getAbsolutePath(), 0);
        if (archiveInfo == null) {
            //noinspection ResultOfMethodCallIgnored
            partApk.delete();
            throw new IOException("下载的文件不是有效的 Android APK 安装包");
        }
        if (!appCtx.getPackageName().equals(archiveInfo.packageName)) {
            //noinspection ResultOfMethodCallIgnored
            partApk.delete();
            throw new IOException("安装包包名不匹配：" + archiveInfo.packageName);
        }

        if (finalApk.exists() && !finalApk.delete()) {
            throw new IOException("无法替换旧版本临时安装包");
        }
        if (!partApk.renameTo(finalApk)) {
            throw new IOException("保存安装包失败");
        }
        return finalApk;
    }

    static boolean canRequestPackageInstalls(Context context) {
        if (Build.VERSION.SDK_INT >= 26) {
            return context.getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    static Intent createUnknownSourcesIntent(Context context) {
        return new Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + context.getPackageName()));
    }

    static Intent createInstallIntent() {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(AppFileProvider.apkUri(), "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    static String explain(Exception ex) {
        String msg = ex.getMessage();
        if (msg != null) {
            if (msg.contains("HTTP 401")) return "更新源认证失败（HTTP 401），请核对账号密码或 GitHub Token";
            if (msg.contains("HTTP 403")) return "更新源无访问权限或触发限流（HTTP 403）";
            if (msg.contains("HTTP 404")) return "未找到更新文件或 Release（HTTP 404）";
        }
        return WebDavClient.explain(ex);
    }
}
