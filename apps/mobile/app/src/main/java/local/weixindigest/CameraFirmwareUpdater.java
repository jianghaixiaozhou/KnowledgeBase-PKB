package local.weixindigest;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Checks, downloads, verifies (MD5 + SHA-256), and caches Timer Camera X Bluetooth-OTA
 * firmware images published as GitHub Releases (`cam-fw-v*`).
 */
final class CameraFirmwareUpdater {
    static final String FW_ASSET_NAME = "arkmind-cam-bt-ota.bin";
    static final String FW_MANIFEST_NAME = "firmware-latest.json";
    private static final String OTA_DIR_NAME = "cam_ota";
    private static final int MAX_FW_BYTES = 1441792; // 0x160000 ota slot

    static final class FirmwareInfo {
        final int versionCode;
        final String versionName;
        final long sizeBytes;
        final String md5;
        final String sha256;
        final String downloadUrl;
        final String authHeader;
        final String acceptHeader;
        final String changelog;

        FirmwareInfo(
                int versionCode,
                String versionName,
                long sizeBytes,
                String md5,
                String sha256,
                String downloadUrl,
                String authHeader,
                String acceptHeader,
                String changelog) {
            this.versionCode = versionCode;
            this.versionName = versionName == null ? "" : versionName.trim();
            this.sizeBytes = sizeBytes;
            this.md5 = md5 == null ? "" : md5.trim().toLowerCase(Locale.ROOT);
            this.sha256 = sha256 == null ? "" : sha256.trim().toLowerCase(Locale.ROOT);
            this.downloadUrl = downloadUrl == null ? "" : downloadUrl.trim();
            this.authHeader = authHeader;
            this.acceptHeader = acceptHeader;
            this.changelog = changelog == null ? "" : changelog.trim();
        }
    }

    static final class CheckResult {
        final boolean hasUpdate;
        final FirmwareInfo info;
        final int localCode;
        final String localName;
        final String message;

        CheckResult(boolean hasUpdate, FirmwareInfo info, int localCode, String localName, String message) {
            this.hasUpdate = hasUpdate;
            this.info = info;
            this.localCode = localCode;
            this.localName = localName == null ? "" : localName;
            this.message = message == null ? "" : message;
        }
    }

    private CameraFirmwareUpdater() {}

    static File getOtaDir(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), OTA_DIR_NAME);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static File getCachedFirmwareFile(Context ctx) {
        return new File(getOtaDir(ctx), FW_ASSET_NAME);
    }

    static CheckResult checkLatestFirmware(Context ctx) throws Exception {
        AppConfig cfg = AppConfig.get(ctx);
        String repo = cfg.getUpdateGithubRepo();
        if (repo == null || repo.trim().isEmpty()) {
            repo = AppConfig.DEFAULT_GITHUB_REPO;
        }
        repo = repo.trim();
        String token = cfg.getUpdateGithubToken();
        String auth = (token != null && !token.trim().isEmpty())
                ? ("Bearer " + token.trim())
                : null;

        URL listUrl = new URL("https://api.github.com/repos/" + repo + "/releases?per_page=25");
        String raw = WebDavClient.downloadText(listUrl, auth);
        if (raw == null || raw.trim().isEmpty()) {
            throw new IOException("未能获取 GitHub Release 列表（如为私有仓库请在系统更新里填写 Token）");
        }
        JSONArray releases = new JSONArray(raw);
        FirmwareInfo best = null;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject rel = releases.optJSONObject(i);
            if (rel == null || rel.optBoolean("draft", false)) continue;
            String tag = rel.optString("tag_name", "");
            if (!tag.startsWith("cam-fw-")) continue;

            JSONArray assets = rel.optJSONArray("assets");
            if (assets == null) continue;
            String binUrl = "";
            String binApiUrl = "";
            String manifestUrl = "";
            String manifestApiUrl = "";
            long binSize = 0L;
            for (int j = 0; j < assets.length(); j++) {
                JSONObject a = assets.optJSONObject(j);
                if (a == null) continue;
                String name = a.optString("name", "");
                if (FW_ASSET_NAME.equals(name)) {
                    binUrl = a.optString("browser_download_url", "");
                    binApiUrl = a.optString("url", "");
                    binSize = a.optLong("size", 0L);
                } else if (FW_MANIFEST_NAME.equals(name)) {
                    manifestUrl = a.optString("browser_download_url", "");
                    manifestApiUrl = a.optString("url", "");
                }
            }
            if (binUrl.isEmpty() && binApiUrl.isEmpty()) continue;

            int verCode = 0;
            String verName = tag.replaceFirst("^cam-fw-v?", "");
            String md5 = "";
            String sha256 = "";
            String changelog = rel.optString("body", "");

            String mfFetch = (auth != null && !manifestApiUrl.isEmpty()) ? manifestApiUrl : manifestUrl;
            if (!mfFetch.isEmpty()) {
                try {
                    String mfJson = WebDavClient.downloadText(
                            new URL(mfFetch),
                            auth);
                    if (mfJson != null && !mfJson.trim().isEmpty()) {
                        JSONObject mf = new JSONObject(mfJson);
                        verCode = mf.optInt("versionCode", 0);
                        String mn = mf.optString("versionName", "");
                        if (!mn.isEmpty()) verName = mn;
                        md5 = mf.optString("md5", "");
                        sha256 = mf.optString("sha256", "");
                        if (binSize <= 0L) binSize = mf.optLong("size", 0L);
                        String cl = mf.optString("changelog", "");
                        if (!cl.isEmpty()) changelog = cl;
                    }
                } catch (Exception ignored) {
                }
            }
            String dlUrl = (auth != null && !binApiUrl.isEmpty()) ? binApiUrl : binUrl;
            String accept = (auth != null && !binApiUrl.isEmpty()) ? "application/octet-stream" : null;
            FirmwareInfo cand = new FirmwareInfo(verCode, verName, binSize, md5, sha256, dlUrl, auth, accept, changelog);
            if (best == null || cand.versionCode > best.versionCode) {
                best = cand;
            }
        }

        if (best == null) {
            throw new IOException("GitHub 仓库暂无已发布的相机固件（cam-fw-v* Release）");
        }

        int localCode = cfg.getVisionCamFwVerCode();
        String localName = cfg.getVisionCamFwVerName();
        boolean hasUpdate = best.versionCode > 0 && best.versionCode > localCode;
        String msg;
        if (localCode <= 0) {
            msg = "发现最新蓝牙 OTA 固件 v" + best.versionName + "（Code " + best.versionCode + "）";
        } else if (hasUpdate) {
            msg = "发现相机新固件 v" + best.versionName + "（当前 v" + localName + "）";
        } else {
            msg = "相机已是最新固件 v" + localName + "（Code " + localCode + "）";
        }
        return new CheckResult(hasUpdate, best, localCode, localName, msg);
    }

    static File downloadAndStageFirmware(
            Context ctx,
            FirmwareInfo info,
            WebDavClient.ProgressListener listener) throws Exception {
        File dest = getCachedFirmwareFile(ctx);
        File part = new File(getOtaDir(ctx), FW_ASSET_NAME + ".part");
        if (part.exists()) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
        }
        String actualSha = WebDavClient.downloadToFile(
                new URL(info.downloadUrl),
                info.authHeader,
                info.acceptHeader,
                part,
                listener);
        long len = part.length();
        if (len < 200L * 1024L || len > MAX_FW_BYTES) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("固件文件大小异常（" + len + " 字节）");
        }
        if (!info.sha256.isEmpty() && !info.sha256.equalsIgnoreCase(actualSha)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("固件 SHA-256 校验失败，已中止升级");
        }
        String md5 = computeMd5Hex(part);
        if (!info.md5.isEmpty() && !info.md5.equalsIgnoreCase(md5)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("固件 MD5 校验失败，已中止升级");
        }
        if (dest.exists() && !dest.delete()) {
            throw new IOException("无法覆盖旧的本地固件缓存");
        }
        if (!part.renameTo(dest)) {
            throw new IOException("保存下载固件失败");
        }
        AppConfig.get(ctx).savePendingCamOta(info.versionCode, info.versionName, md5, dest.getAbsolutePath());
        return dest;
    }

    static VisionBluetoothProtocol.OtaPayload loadPendingOtaPayload(
            Context ctx,
            VisionBluetoothProtocol.OtaProgressListener listener) {
        AppConfig cfg = AppConfig.get(ctx);
        if (!cfg.hasPendingCamOta()) return null;
        File f = new File(cfg.getPendingCamOtaPath());
        if (!f.exists() || f.length() < 200L * 1024L || f.length() > MAX_FW_BYTES) {
            return null;
        }
        try {
            byte[] bytes = readAllBytes(f);
            String md5 = cfg.getPendingCamOtaMd5();
            if (md5.length() != 32) {
                md5 = computeMd5Hex(f);
            }
            return new VisionBluetoothProtocol.OtaPayload(
                    bytes, md5, cfg.getPendingCamOtaVerCode(), cfg.getPendingCamOtaVerName(), listener);
        } catch (Exception ignored) {
            return null;
        }
    }

    static byte[] readAllBytes(File f) throws IOException {
        FileInputStream fis = new FileInputStream(f);
        ByteArrayOutputStream baos = new ByteArrayOutputStream((int) f.length());
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) >= 0) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        } finally {
            fis.close();
        }
    }

    static String computeMd5Hex(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        FileInputStream fis = new FileInputStream(file);
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) >= 0) {
                md.update(buf, 0, n);
            }
        } finally {
            fis.close();
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(32);
        for (byte b : digest) {
            sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        }
        return sb.toString();
    }
}
