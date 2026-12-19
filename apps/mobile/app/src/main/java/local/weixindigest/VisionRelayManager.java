package local.weixindigest;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/**
 * Pure Java 8 HTTP receiver + disk queue + Desktop forwarder for the ArkMind wearable camera
 * (M5Stack Timer Camera X).
 *
 * Flow:
 *   1. Camera connects to phone's 2.4GHz personal hotspot and POSTs JPEGs to
 *      http://<hotspotGateway>:19829/vision/upload.
 *   2. RelayServer validates optional Bearer token & JPEG magic bytes, deduplicates via
 *      X-ArkMind-Idempotency-Key, persists atomically in queueDir, and responds with
 *      X-ArkMind-Epoch so the camera's BM8563 hardware RTC stays calibrated.
 *   3. flushQueueToDesktop() uploads queued JPEGs to Desktop ArkMind via Tailscale or LAN:
 *      POST <desktopApiUrl>/api/v1/projects/current/sources/upload (multipart/form-data,
 *      subdir=vision/YYYY-MM-DD, trigger_ingest=false) and deletes each local file ONLY
 *      after HTTP 200/201/409.
 */
final class VisionRelayManager {
    static final int DEFAULT_PORT = 19829;
    static final int MAX_JPEG_BYTES = 4 * 1024 * 1024;
    static final String QUEUE_DIR_NAME = "vision_relay_queue";
    static final String GALLERY_DIR_NAME = "vision_gallery";
    private static final Object FLUSH_LOCK = new Object();

    interface OnPhotoReceivedListener {
        void onPhotoReceived(QueuedPhotoMeta meta, int totalQueued);
    }

    interface OnTelemetryReceivedListener {
        void onTelemetryReceived(VisionBluetoothProtocol.CameraTelemetry telemetry);
    }

    static final class QueuedPhotoMeta {
        final String id;
        final String filename;
        final String day;
        final long capturedAtSec;
        final long receivedAtMs;
        final String idempotencyKey;
        final int batteryMv;
        final int sizeBytes;

        QueuedPhotoMeta(
                String id,
                String filename,
                String day,
                long capturedAtSec,
                long receivedAtMs,
                String idempotencyKey,
                int batteryMv,
                int sizeBytes) {
            this.id = id;
            this.filename = filename;
            this.day = day;
            this.capturedAtSec = capturedAtSec;
            this.receivedAtMs = receivedAtMs;
            this.idempotencyKey = idempotencyKey;
            this.batteryMv = batteryMv;
            this.sizeBytes = sizeBytes;
        }

        JSONObject toJson() throws Exception {
            JSONObject obj = new JSONObject();
            obj.put("id", id);
            obj.put("filename", filename);
            obj.put("day", day);
            obj.put("capturedAtSec", capturedAtSec);
            obj.put("receivedAtMs", receivedAtMs);
            obj.put("idempotencyKey", idempotencyKey);
            obj.put("batteryMv", batteryMv);
            obj.put("sizeBytes", sizeBytes);
            return obj;
        }

        static QueuedPhotoMeta fromJson(JSONObject obj) {
            return new QueuedPhotoMeta(
                    obj.optString("id", ""),
                    obj.optString("filename", "cam_photo.jpg"),
                    obj.optString("day", "unsynced"),
                    obj.optLong("capturedAtSec", 0L),
                    obj.optLong("receivedAtMs", 0L),
                    obj.optString("idempotencyKey", ""),
                    obj.optInt("batteryMv", 0),
                    obj.optInt("sizeBytes", 0));
        }
    }

    static final class FlushResult {
        final boolean ok;
        final int uploaded;
        final int failed;
        final int remaining;
        final String message;

        FlushResult(boolean ok, int uploaded, int failed, int remaining, String message) {
            this.ok = ok;
            this.uploaded = uploaded;
            this.failed = failed;
            this.remaining = remaining;
            this.message = message;
        }
    }

    private VisionRelayManager() {}

    static String formatLocalDay(long epochSec) {
        long ms = (epochSec >= 1704067200L && epochSec <= 4102444800L)
                ? (epochSec * 1000L)
                : System.currentTimeMillis();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return fmt.format(new Date(ms));
    }

    static String sanitizeFilename(String raw, long capturedAtSec) {
        String s = raw == null ? "" : raw.trim();
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0) s = s.substring(slash + 1);
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.') {
                clean.append(c);
            }
        }
        String res = clean.toString();
        while (res.startsWith(".")) res = res.substring(1);
        if (res.isEmpty() || !res.toLowerCase(Locale.ROOT).endsWith(".jpg")) {
            long ms = (capturedAtSec >= 1704067200L) ? (capturedAtSec * 1000L) : System.currentTimeMillis();
            SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
            fmt.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
            String stamp = fmt.format(new Date(ms));
            res = "cam_" + stamp + "_" + (System.currentTimeMillis() % 10000L) + ".jpg";
        }
        if (res.length() > 96) {
            res = res.substring(res.length() - 96);
        }
        return res;
    }

    static boolean looksLikeJpeg(byte[] data) {
        return data != null && data.length >= 4 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8;
    }

    static List<QueuedPhotoMeta> listQueue(File queueDir) {
        List<QueuedPhotoMeta> out = new ArrayList<QueuedPhotoMeta>();
        if (queueDir == null || !queueDir.isDirectory()) return out;
        File[] files = queueDir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            if (!f.isFile() || !f.getName().endsWith(".meta.json")) continue;
            try {
                byte[] bytes = readAllBytes(f);
                JSONObject obj = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                QueuedPhotoMeta meta = QueuedPhotoMeta.fromJson(obj);
                File jpg = new File(queueDir, meta.id + ".jpg");
                if (!meta.id.isEmpty() && jpg.isFile() && jpg.length() > 0) {
                    out.add(meta);
                }
            } catch (Exception ignored) {
            }
        }
        Collections.sort(out, new Comparator<QueuedPhotoMeta>() {
            @Override
            public int compare(QueuedPhotoMeta a, QueuedPhotoMeta b) {
                int c = Long.compare(a.receivedAtMs, b.receivedAtMs);
                return c != 0 ? c : a.filename.compareTo(b.filename);
            }
        });
        return out;
    }

    static QueuedPhotoMeta saveIncomingPhoto(
            File queueDir,
            byte[] jpegBytes,
            String rawFilename,
            long capturedAtSec,
            String idempotencyKey,
            int batteryMv) throws Exception {
        if (!looksLikeJpeg(jpegBytes)) {
            throw new IllegalArgumentException("Payload is not a valid JPEG image");
        }
        if (jpegBytes.length > MAX_JPEG_BYTES) {
            throw new IllegalArgumentException("JPEG exceeds max allowed size");
        }
        if (!queueDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            queueDir.mkdirs();
        }
        String normIdem = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (!normIdem.isEmpty()) {
            for (QueuedPhotoMeta existing : listQueue(queueDir)) {
                if (normIdem.equals(existing.idempotencyKey)) {
                    return existing;
                }
            }
        }

        long nowMs = System.currentTimeMillis();
        String id = nowMs + "_" + UUID.randomUUID().toString().substring(0, 8);
        String filename = sanitizeFilename(rawFilename, capturedAtSec);
        String day = formatLocalDay(capturedAtSec);
        if (normIdem.isEmpty()) {
            normIdem = "relay-" + id;
        }

        File tmpJpg = new File(queueDir, id + ".jpg.tmp");
        File finalJpg = new File(queueDir, id + ".jpg");
        writeAllBytes(tmpJpg, jpegBytes);
        if (!tmpJpg.renameTo(finalJpg)) {
            writeAllBytes(finalJpg, jpegBytes);
            //noinspection ResultOfMethodCallIgnored
            tmpJpg.delete();
        }

        QueuedPhotoMeta meta = new QueuedPhotoMeta(
                id, filename, day, capturedAtSec, nowMs, normIdem, batteryMv, jpegBytes.length);
        File tmpMeta = new File(queueDir, id + ".meta.tmp");
        File finalMeta = new File(queueDir, id + ".meta.json");
        byte[] metaBytes = meta.toJson().toString().getBytes(StandardCharsets.UTF_8);
        writeAllBytes(tmpMeta, metaBytes);
        if (!tmpMeta.renameTo(finalMeta)) {
            writeAllBytes(finalMeta, metaBytes);
            //noinspection ResultOfMethodCallIgnored
            tmpMeta.delete();
        }
        return meta;
    }

    static FlushResult flushQueueToDesktop(File queueDir, String desktopApiUrl, String desktopApiToken) {
        return flushQueueToDesktop(queueDir, desktopApiUrl, desktopApiToken, "");
    }

    static FlushResult flushQueueToDesktop(File queueDir, String desktopApiUrl, String desktopApiToken, String lanTargetDir) {
        synchronized (FLUSH_LOCK) {
            List<QueuedPhotoMeta> items = listQueue(queueDir);
            if (items.isEmpty()) {
                return new FlushResult(true, 0, 0, 0, "暂无待转发的相机照片");
            }
            String base = desktopApiUrl == null ? "" : desktopApiUrl.trim();
            if (base.isEmpty()) {
                return new FlushResult(false, 0, items.size(), items.size(),
                        "尚未配置桌面端地址（请在上方配置局域网或 Tailscale 地址）");
            }
            while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
            String endpoint = base + "/api/v1/projects/current/sources/upload";

            int uploaded = 0;
            int failed = 0;
            String lastErr = "";

            for (QueuedPhotoMeta meta : items) {
                File jpg = new File(queueDir, meta.id + ".jpg");
                File metaFile = new File(queueDir, meta.id + ".meta.json");
                if (!jpg.isFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    metaFile.delete();
                    continue;
                }
                try {
                    byte[] jpgBytes = readAllBytes(jpg);
                    int code = postPhotoMultipart(endpoint, desktopApiToken, lanTargetDir, meta, jpgBytes);
                    if (code == 200 || code == 201 || code == 409) {
                        //noinspection ResultOfMethodCallIgnored
                        jpg.delete();
                        //noinspection ResultOfMethodCallIgnored
                        metaFile.delete();
                        uploaded++;
                    } else {
                        failed++;
                        lastErr = "桌面端返回 HTTP " + code;
                        break;
                    }
                } catch (Exception ex) {
                    failed++;
                    lastErr = WebDavClient.explain(ex);
                    break;
                }
            }

            int rem = listQueue(queueDir).size();
            if (failed == 0) {
                return new FlushResult(true, uploaded, 0, rem,
                        "已转发 " + uploaded + " 张照片到电脑端");
            }
            return new FlushResult(false, uploaded, failed, rem,
                    "已转发 " + uploaded + " 张，剩余 " + rem + " 张待传：" + lastErr);
        }
    }

    private static int postPhotoMultipart(
            String endpoint, String token, String lanTargetDir, QueuedPhotoMeta meta, byte[] jpgBytes) throws Exception {
        String boundary = "----ArkMindMobileRelay" + UUID.randomUUID().toString().replace("-", "");
        String subdir = SyncPathResolver.resolveLanSourcesSubdir(
                lanTargetDir, SyncPathResolver.CAT_CAMERA, meta.day);

        ByteArrayOutputStream body = new ByteArrayOutputStream(jpgBytes.length + 512);
        writeFormField(body, boundary, "subdir", subdir);
        writeFormField(body, boundary, "overwrite", "true");
        writeFormField(body, boundary, "trigger_ingest", "false");
        body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + meta.filename + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.write("Content-Type: image/jpeg\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        body.write(jpgBytes);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        byte[] payload = body.toByteArray();
        URL url = new URL(endpoint);
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
        try {
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(15000);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            conn.setRequestProperty("Content-Length", String.valueOf(payload.length));
            if (meta.idempotencyKey != null && !meta.idempotencyKey.isEmpty()) {
                conn.setRequestProperty("Idempotency-Key", meta.idempotencyKey);
            }
            if (token != null && !token.trim().isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token.trim());
            }
            conn.setDoOutput(true);
            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            if (is != null) {
                byte[] drain = new byte[1024];
                while (is.read(drain) >= 0) {
                    // drain response
                }
                is.close();
            }
            return code;
        } finally {
            conn.disconnect();
        }
    }

    private static void writeFormField(OutputStream out, String boundary, String name, String value)
            throws IOException {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    static List<String> listLocalIpv4Hints() {
        List<String> ips = new ArrayList<String>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        ips.add(addr.getHostAddress());
                    }
                }
            }
        } catch (SocketException ignored) {
        }
        return ips;
    }

    /**
     * Lightweight pure-Java single-endpoint HTTP server listening for Timer Camera X uploads.
     */
    static final class RelayServer {
        private final File queueDir;
        private final int requestedPort;
        private final String authToken;
        private final OnPhotoReceivedListener listener;
        private final OnTelemetryReceivedListener telemetryListener;
        private final AtomicBoolean running = new AtomicBoolean(false);
        private volatile ServerSocket serverSocket;
        private volatile Thread acceptThread;

        RelayServer(File queueDir, int port, String authToken, OnPhotoReceivedListener listener) {
            this(queueDir, port, authToken, listener, null);
        }

        RelayServer(
                File queueDir,
                int port,
                String authToken,
                OnPhotoReceivedListener listener,
                OnTelemetryReceivedListener telemetryListener) {
            this.queueDir = queueDir;
            this.requestedPort = port;
            this.authToken = authToken == null ? "" : authToken.trim();
            this.listener = listener;
            this.telemetryListener = telemetryListener;
        }

        int start() throws IOException {
            if (running.get()) {
                return getBoundPort();
            }
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress("0.0.0.0", requestedPort));
            this.serverSocket = ss;
            this.running.set(true);

            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    acceptLoop();
                }
            }, "arkmind-vision-relay");
            t.setDaemon(true);
            this.acceptThread = t;
            t.start();
            return ss.getLocalPort();
        }

        int getBoundPort() {
            ServerSocket ss = this.serverSocket;
            return ss == null ? -1 : ss.getLocalPort();
        }

        boolean isRunning() {
            return running.get();
        }

        void stop() {
            running.set(false);
            ServerSocket ss = this.serverSocket;
            this.serverSocket = null;
            if (ss != null) {
                try {
                    ss.close();
                } catch (IOException ignored) {
                }
            }
            Thread t = this.acceptThread;
            if (t != null) t.interrupt();
        }

        private void acceptLoop() {
            while (running.get()) {
                ServerSocket ss = this.serverSocket;
                if (ss == null || ss.isClosed()) break;
                try {
                    final Socket sock = ss.accept();
                    Thread worker = new Thread(new Runnable() {
                        @Override
                        public void run() {
                            handleClient(sock);
                        }
                    }, "arkmind-vision-req");
                    worker.setDaemon(true);
                    worker.start();
                } catch (IOException e) {
                    if (!running.get()) break;
                }
            }
        }

        private void handleClient(Socket sock) {
            try {
                sock.setSoTimeout(15000);
                BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
                OutputStream out = sock.getOutputStream();

                String reqLine = readAsciiLine(in);
                if (reqLine == null || reqLine.trim().isEmpty()) {
                    writeJsonResponse(out, 400, "Bad Request", "{\"ok\":false,\"error\":\"Empty request\"}");
                    return;
                }
                String[] parts = reqLine.trim().split(" ");
                if (parts.length < 2) {
                    writeJsonResponse(out, 400, "Bad Request", "{\"ok\":false,\"error\":\"Malformed request line\"}");
                    return;
                }
                String method = parts[0].toUpperCase(Locale.ROOT);
                String path = parts[1];
                int qIdx = path.indexOf('?');
                if (qIdx >= 0) path = path.substring(0, qIdx);

                Map<String, String> headers = new HashMap<String, String>();
                String line;
                int headerCount = 0;
                while ((line = readAsciiLine(in)) != null && !line.isEmpty() && headerCount < 64) {
                    headerCount++;
                    int colon = line.indexOf(':');
                    if (colon > 0) {
                        String k = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                        String v = line.substring(colon + 1).trim();
                        headers.put(k, v);
                    }
                }

                if ("GET".equals(method) && ("/health".equals(path) || "/".equals(path))) {
                    int pending = listQueue(queueDir).size();
                    long epoch = System.currentTimeMillis() / 1000L;
                    writeJsonResponse(out, 200, "OK",
                            "{\"ok\":true,\"service\":\"arkmind-vision-relay\",\"pendingCount\":"
                                    + pending + ",\"epochSec\":" + epoch + "}");
                    return;
                }

                if (!"POST".equals(method) || !"/vision/upload".equals(path)) {
                    writeJsonResponse(out, 404, "Not Found", "{\"ok\":false,\"error\":\"Not found\"}");
                    return;
                }

                if (!authToken.isEmpty()) {
                    String auth = headers.get("authorization");
                    String expected = "Bearer " + authToken;
                    if (auth == null || !expected.equals(auth.trim())) {
                        writeJsonResponse(out, 401, "Unauthorized", "{\"ok\":false,\"error\":\"Unauthorized\"}");
                        return;
                    }
                }

                String clStr = headers.get("content-length");
                int contentLength = -1;
                if (clStr != null) {
                    try {
                        contentLength = Integer.parseInt(clStr.trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
                if (contentLength <= 0 || contentLength > MAX_JPEG_BYTES) {
                    writeJsonResponse(out, 413, "Payload Too Large",
                            "{\"ok\":false,\"error\":\"Invalid or oversized Content-Length\"}");
                    return;
                }

                byte[] body = readExactBytes(in, contentLength);
                String rawName = headers.get("x-arkmind-filename");
                String idemKey = headers.get("x-arkmind-idempotency-key");
                long capturedAtSec = parseLongSafe(headers.get("x-arkmind-captured-at"), 0L);
                int batteryMv = (int) parseLongSafe(headers.get("x-arkmind-battery-mv"), 0L);
                int batteryPct = (int) parseLongSafe(headers.get("x-arkmind-battery-pct"), -1L);
                boolean charging = parseLongSafe(headers.get("x-arkmind-charging"), 0L) == 1L;
                long fsUsed = parseLongSafe(headers.get("x-arkmind-fs-used"), -1L);
                long fsTotal = parseLongSafe(headers.get("x-arkmind-fs-total"), -1L);
                int camQueued = (int) parseLongSafe(headers.get("x-arkmind-cam-queued"), -1L);
                int totalCap = (int) parseLongSafe(headers.get("x-arkmind-total-captured"), -1L);
                int intervalSec = (int) parseLongSafe(headers.get("x-arkmind-interval-sec"), 0L);
                int batchSize = (int) parseLongSafe(headers.get("x-arkmind-batch-size"), 0L);
                String devName = headers.get("x-arkmind-device-name");

                if (telemetryListener != null && (batteryMv > 0 || fsTotal > 0)) {
                    try {
                        telemetryListener.onTelemetryReceived(
                                new VisionBluetoothProtocol.CameraTelemetry(
                                        batteryMv, batteryPct, charging, fsUsed, fsTotal,
                                        camQueued, totalCap, intervalSec, batchSize, "", devName));
                    } catch (Exception ignored) {
                    }
                }

                QueuedPhotoMeta saved = saveIncomingPhoto(
                        queueDir, body, rawName, capturedAtSec, idemKey, batteryMv);
                int totalQueued = listQueue(queueDir).size();

                JSONObject resp = new JSONObject();
                resp.put("ok", true);
                resp.put("filename", saved.filename);
                resp.put("day", saved.day);
                resp.put("queuedCount", totalQueued);
                resp.put("epochSec", System.currentTimeMillis() / 1000L);
                writeJsonResponse(out, 200, "OK", resp.toString());

                if (listener != null) {
                    try {
                        listener.onPhotoReceived(saved, totalQueued);
                    } catch (Exception ignored) {
                    }
                }
            } catch (IllegalArgumentException badReq) {
                try {
                    JSONObject err = new JSONObject();
                    err.put("ok", false);
                    err.put("error", badReq.getMessage() == null ? "Bad request" : badReq.getMessage());
                    writeJsonResponse(sock.getOutputStream(), 400, "Bad Request", err.toString());
                } catch (Exception ignored) {
                }
            } catch (Exception ex) {
                try {
                    JSONObject err = new JSONObject();
                    err.put("ok", false);
                    err.put("error", String.valueOf(ex.getMessage()));
                    writeJsonResponse(sock.getOutputStream(), 500, "Internal Server Error", err.toString());
                } catch (Exception ignored) {
                }
            } finally {
                try {
                    sock.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static long parseLongSafe(String raw, long fallback) {
        if (raw == null || raw.trim().isEmpty()) return fallback;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String readAsciiLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int b;
        boolean sawAny = false;
        while ((b = in.read()) != -1) {
            sawAny = true;
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
            if (buf.size() > 8192) throw new IOException("Header line too long");
        }
        if (!sawAny && buf.size() == 0) return null;
        return new String(buf.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static byte[] readExactBytes(InputStream in, int length) throws IOException {
        byte[] out = new byte[length];
        int offset = 0;
        while (offset < length) {
            int n = in.read(out, offset, length - offset);
            if (n < 0) throw new IOException("Unexpected EOF while reading body");
            offset += n;
        }
        return out;
    }

    private static void writeJsonResponse(OutputStream out, int code, String reason, String json)
            throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        long epochSec = System.currentTimeMillis() / 1000L;
        String header = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "X-ArkMind-Epoch: " + epochSec + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static byte[] readAllBytes(File file) throws IOException {
        FileInputStream fis = new FileInputStream(file);
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream((int) Math.min(file.length(), MAX_JPEG_BYTES));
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

    private static void writeAllBytes(File file, byte[] bytes) throws IOException {
        FileOutputStream fos = new FileOutputStream(file);
        try {
            fos.write(bytes);
            fos.flush();
        } finally {
            fos.close();
        }
    }

    static final class StoredVisionPhoto {
        final File jpegFile;
        final File metaFile;
        final File okFile;
        final QueuedPhotoMeta meta;
        final boolean archived;

        StoredVisionPhoto(File jpegFile, File metaFile, File okFile, QueuedPhotoMeta meta, boolean archived) {
            this.jpegFile = jpegFile;
            this.metaFile = metaFile;
            this.okFile = okFile;
            this.meta = meta;
            this.archived = archived;
        }

        long displayTimeMs() {
            if (meta != null && meta.capturedAtSec > 1600000000L) {
                return meta.capturedAtSec * 1000L;
            }
            if (meta != null && meta.receivedAtMs > 0L) {
                return meta.receivedAtMs;
            }
            return jpegFile != null ? jpegFile.lastModified() : 0L;
        }
    }

    static File resolveGalleryDir(File queueDir) {
        File parent = (queueDir != null && queueDir.getParentFile() != null)
                ? queueDir.getParentFile()
                : queueDir;
        File dir = new File(parent, GALLERY_DIR_NAME);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static void archivePhotoAfterDistill(File queueDir, QueuedPhotoMeta meta, String retentionMode) {
        if (queueDir == null || meta == null) return;
        File jpg = new File(queueDir, meta.id + ".jpg");
        File mf = new File(queueDir, meta.id + ".meta.json");
        File ok = new File(queueDir, meta.id + ".ok");
        //noinspection ResultOfMethodCallIgnored
        if (ok.exists()) ok.delete();

        if ("burn".equals(retentionMode)) {
            //noinspection ResultOfMethodCallIgnored
            if (jpg.exists()) jpg.delete();
            //noinspection ResultOfMethodCallIgnored
            if (mf.exists()) mf.delete();
            return;
        }
        File galleryDir = resolveGalleryDir(queueDir);
        File dstJpg = new File(galleryDir, meta.id + ".jpg");
        File dstMeta = new File(galleryDir, meta.id + ".meta.json");
        if (jpg.exists()) {
            if (!jpg.renameTo(dstJpg)) {
                try {
                    writeAllBytes(dstJpg, readAllBytes(jpg));
                } catch (Exception ignored) {
                }
                //noinspection ResultOfMethodCallIgnored
                jpg.delete();
            }
        }
        if (mf.exists()) {
            if (!mf.renameTo(dstMeta)) {
                try {
                    writeAllBytes(dstMeta, readAllBytes(mf));
                } catch (Exception ignored) {
                }
                //noinspection ResultOfMethodCallIgnored
                mf.delete();
            }
        }
    }

    static int purgeExpiredGalleryPhotos(File queueDir, String retentionMode) {
        if (queueDir == null || "manual".equals(retentionMode)) return 0;
        File galleryDir = resolveGalleryDir(queueDir);
        File[] files = galleryDir.listFiles();
        if (files == null || files.length == 0) return 0;
        long maxAgeMs = "burn".equals(retentionMode)
                ? 0L
                : ("7d".equals(retentionMode) ? 7L * 86_400_000L : 86_400_000L);
        long now = System.currentTimeMillis();
        int deleted = 0;
        for (File f : files) {
            if (!f.isFile() || !f.getName().endsWith(".jpg")) continue;
            long age = Math.max(0L, now - f.lastModified());
            if ("burn".equals(retentionMode) || age >= maxAgeMs) {
                String base = f.getName().substring(0, f.getName().length() - 4);
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                File mf = new File(galleryDir, base + ".meta.json");
                //noinspection ResultOfMethodCallIgnored
                if (mf.exists()) mf.delete();
                deleted++;
            }
        }
        return deleted;
    }

    static List<StoredVisionPhoto> listAllStoredPhotos(File queueDir) {
        List<StoredVisionPhoto> out = new ArrayList<StoredVisionPhoto>();
        if (queueDir == null) return out;
        collectStoredFromDir(queueDir, false, out);
        collectStoredFromDir(resolveGalleryDir(queueDir), true, out);
        Collections.sort(out, new Comparator<StoredVisionPhoto>() {
            @Override
            public int compare(StoredVisionPhoto a, StoredVisionPhoto b) {
                return Long.compare(b.displayTimeMs(), a.displayTimeMs());
            }
        });
        return out;
    }

    private static void collectStoredFromDir(File dir, boolean archived, List<StoredVisionPhoto> out) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (!f.isFile() || !f.getName().endsWith(".jpg")) continue;
            String id = f.getName().substring(0, f.getName().length() - 4);
            File mf = new File(dir, id + ".meta.json");
            File ok = new File(dir, id + ".ok");
            QueuedPhotoMeta meta = null;
            if (mf.exists()) {
                try {
                    String raw = new String(readAllBytes(mf), StandardCharsets.UTF_8);
                    meta = QueuedPhotoMeta.fromJson(new JSONObject(raw));
                } catch (Exception ignored) {
                }
            }
            out.add(new StoredVisionPhoto(f, mf, ok, meta, archived));
        }
    }

    static boolean deleteStoredPhoto(StoredVisionPhoto photo) {
        if (photo == null) return false;
        boolean ok = true;
        if (photo.jpegFile != null && photo.jpegFile.exists()) {
            ok = photo.jpegFile.delete();
        }
        if (photo.metaFile != null && photo.metaFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            photo.metaFile.delete();
        }
        if (photo.okFile != null && photo.okFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            photo.okFile.delete();
        }
        return ok;
    }

    static int clearAllStoredPhotos(File queueDir) {
        List<StoredVisionPhoto> all = listAllStoredPhotos(queueDir);
        int count = 0;
        for (StoredVisionPhoto p : all) {
            if (deleteStoredPhoto(p)) count++;
        }
        return count;
    }
}
