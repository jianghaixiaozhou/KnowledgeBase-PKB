package local.weixindigest;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

/**
 * Pure Java 8 wire-protocol framing & telemetry parser for zero-hotspot Bluetooth Classic SPP
 * transfer between M5Stack Timer Camera X and ArkMind Android (`ARKMIND-BT-SPP/1`).
 *
 * Protocol:
 *   Phone -> Camera: HELLO ARKMIND_PHONE <unix_epoch_sec> [optional_token]\n
 *   Camera -> Phone: STAT bat_mv=... bat_pct=... charging=... fs_used=... fs_total=... queued=... total_captured=... interval_sec=... batch_n=... chip=... name=...\n
 *   Camera -> Phone: PHOTO <size_bytes> <captured_at_sec> <battery_mv> <idempotency_key> <filename>\n
 *                    <exact size_bytes raw JPEG binary>
 *   Phone -> Camera: OK <unix_epoch_sec>\n   (or ERR <reason>\n)
 *   ... (repeats for each queued photo)
 *   Camera -> Phone: STAT ... (post-upload updated flash usage & remaining queue)\n
 *   Camera -> Phone: DONE <uploaded_count> <battery_mv> [chip_id] [bt_device_name]\n
 *   Phone -> Camera: BYE\n
 */
final class VisionBluetoothProtocol {
    static final String SPP_UUID_STR = "00001101-0000-1000-8000-00805F9B34FB";
    static final UUID SPP_UUID = UUID.fromString(SPP_UUID_STR);
    static final String CAMERA_NAME_PREFIX = "ArkMind-Cam";
    private static final int MAX_HEADER_LINE_BYTES = 1024;
    private static final long AVG_SXGA_JPEG_BYTES = 48L * 1024L;

    static final class CameraTelemetry {
        final int batteryMv;
        final int batteryPct;
        final boolean charging;
        final long fsUsedBytes;
        final long fsTotalBytes;
        final int camQueuedCount;
        final int totalCapturedCount;
        final int intervalSec;
        final int batchSize;
        final int fwVerCode;
        final String fwVerName;
        final boolean otaSupported;
        final String chipId;
        final String cameraName;

        CameraTelemetry(
                int batteryMv,
                int batteryPct,
                boolean charging,
                long fsUsedBytes,
                long fsTotalBytes,
                int camQueuedCount,
                int totalCapturedCount,
                int intervalSec,
                int batchSize,
                String chipId,
                String cameraName) {
            this(batteryMv, batteryPct, charging, fsUsedBytes, fsTotalBytes,
                    camQueuedCount, totalCapturedCount, intervalSec, batchSize,
                    0, "", false, chipId, cameraName);
        }

        CameraTelemetry(
                int batteryMv,
                int batteryPct,
                boolean charging,
                long fsUsedBytes,
                long fsTotalBytes,
                int camQueuedCount,
                int totalCapturedCount,
                int intervalSec,
                int batchSize,
                int fwVerCode,
                String fwVerName,
                boolean otaSupported,
                String chipId,
                String cameraName) {
            this.batteryMv = Math.max(0, batteryMv);
            this.batteryPct = (batteryPct >= 0 && batteryPct <= 100)
                    ? batteryPct
                    : estimateBatteryPercent(batteryMv);
            this.charging = charging || batteryMv >= 4205;
            this.fsUsedBytes = fsUsedBytes;
            this.fsTotalBytes = fsTotalBytes;
            this.camQueuedCount = camQueuedCount;
            this.totalCapturedCount = totalCapturedCount;
            this.intervalSec = intervalSec;
            this.batchSize = batchSize;
            this.fwVerCode = Math.max(0, fwVerCode);
            this.fwVerName = fwVerName == null ? "" : fwVerName;
            this.otaSupported = otaSupported;
            this.chipId = chipId == null ? "" : chipId;
            this.cameraName = cameraName == null ? "" : cameraName;
        }
    }

    interface OtaProgressListener {
        void onOtaProgress(long writtenBytes, long totalBytes, String statusText);
    }

    static final class OtaPayload {
        final byte[] firmwareBytes;
        final String md5Hex;
        final int targetVersionCode;
        final String targetVersionName;
        final OtaProgressListener listener;

        OtaPayload(
                byte[] firmwareBytes,
                String md5Hex,
                int targetVersionCode,
                String targetVersionName,
                OtaProgressListener listener) {
            this.firmwareBytes = firmwareBytes;
            this.md5Hex = md5Hex == null ? "" : md5Hex.trim().toLowerCase(Locale.ROOT);
            this.targetVersionCode = targetVersionCode;
            this.targetVersionName = targetVersionName == null ? "" : targetVersionName;
            this.listener = listener;
        }
    }

    static final class SessionSummary {
        final boolean ok;
        final int receivedCount;
        final int reportedCount;
        final int batteryMv;
        final String chipId;
        final String cameraName;
        final CameraTelemetry telemetry;
        final String error;
        final boolean configApplied;
        final boolean otaApplied;
        final String otaError;

        SessionSummary(
                boolean ok,
                int receivedCount,
                int reportedCount,
                int batteryMv,
                String chipId,
                String cameraName,
                CameraTelemetry telemetry,
                String error) {
            this(ok, receivedCount, reportedCount, batteryMv, chipId, cameraName, telemetry, error, false, false, "");
        }

        SessionSummary(
                boolean ok,
                int receivedCount,
                int reportedCount,
                int batteryMv,
                String chipId,
                String cameraName,
                CameraTelemetry telemetry,
                String error,
                boolean configApplied) {
            this(ok, receivedCount, reportedCount, batteryMv, chipId, cameraName, telemetry, error, configApplied, false, "");
        }

        SessionSummary(
                boolean ok,
                int receivedCount,
                int reportedCount,
                int batteryMv,
                String chipId,
                String cameraName,
                CameraTelemetry telemetry,
                String error,
                boolean configApplied,
                boolean otaApplied,
                String otaError) {
            this.ok = ok;
            this.receivedCount = receivedCount;
            this.reportedCount = reportedCount;
            this.batteryMv = batteryMv;
            this.chipId = chipId == null ? "" : chipId;
            this.cameraName = cameraName == null ? "" : cameraName;
            this.telemetry = telemetry;
            this.error = error == null ? "" : error;
            this.configApplied = configApplied;
            this.otaApplied = otaApplied;
            this.otaError = otaError == null ? "" : otaError;
        }
    }

    private VisionBluetoothProtocol() {}

    static boolean isArkMindCameraName(String name) {
        if (name == null) return false;
        return name.trim().startsWith(CAMERA_NAME_PREFIX);
    }

    /**
     * Matches M5Stack Timer Camera X LiPo voltage curve (3350mV = 0%, 4150mV = 100%).
     * Returns -1 when voltage is unknown (<= 0).
     */
    static int estimateBatteryPercent(int batteryMv) {
        if (batteryMv <= 0) return -1;
        if (batteryMv <= 3350) return 0;
        if (batteryMv >= 4150) return 100;
        int pct = Math.round((batteryMv - 3350) * 100f / (4150f - 3350f));
        return Math.max(0, Math.min(100, pct));
    }

    static String formatBytesCompact(long bytes) {
        if (bytes < 0) return "未知";
        if (bytes == 0) return "0 KB";
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        }
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    static int estimateRemainingPhotoCapacity(long fsUsedBytes, long fsTotalBytes) {
        if (fsTotalBytes <= 0) return -1;
        long free = Math.max(0L, fsTotalBytes - Math.max(0L, fsUsedBytes));
        return (int) (free / AVG_SXGA_JPEG_BYTES);
    }

    /**
     * Parse key=value telemetry frame:
     * STAT bat_mv=4185 bat_pct=100 charging=1 fs_used=81920 fs_total=2162688 queued=4 total_captured=40 interval_sec=120 batch_n=6 chip=1C8F57BD6668 name=ArkMind-Cam-8F1C
     */
    static CameraTelemetry parseStatLine(String line) {
        if (line == null) return null;
        String trimmed = line.trim();
        if (!trimmed.startsWith("STAT")) return null;
        String rest = trimmed.length() > 4 ? trimmed.substring(4).trim() : "";
        int batMv = 0;
        int batPct = -1;
        boolean charging = false;
        long fsUsed = -1L;
        long fsTotal = -1L;
        int queued = -1;
        int totalCap = -1;
        int intervalSec = 0;
        int batchSize = 0;
        int fwVerCode = 0;
        String fwVerName = "";
        boolean otaSupported = false;
        String chip = "";
        String name = "";

        if (!rest.isEmpty()) {
            String[] tokens = rest.split("\\s+");
            for (String tok : tokens) {
                int eq = tok.indexOf('=');
                if (eq <= 0 || eq >= tok.length() - 1) continue;
                String k = tok.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                String v = tok.substring(eq + 1).trim();
                if ("bat_mv".equals(k)) batMv = parseIntSafe(v, 0);
                else if ("bat_pct".equals(k)) batPct = parseIntSafe(v, -1);
                else if ("charging".equals(k)) charging = "1".equals(v) || "true".equalsIgnoreCase(v);
                else if ("fs_used".equals(k)) fsUsed = parseLongSafe(v, -1L);
                else if ("fs_total".equals(k)) fsTotal = parseLongSafe(v, -1L);
                else if ("queued".equals(k)) queued = parseIntSafe(v, -1);
                else if ("total_captured".equals(k)) totalCap = parseIntSafe(v, -1);
                else if ("interval_sec".equals(k)) intervalSec = parseIntSafe(v, 0);
                else if ("batch_n".equals(k)) batchSize = parseIntSafe(v, 0);
                else if ("fw_ver".equals(k)) fwVerCode = parseIntSafe(v, 0);
                else if ("fw_name".equals(k)) fwVerName = v;
                else if ("ota".equals(k)) otaSupported = "1".equals(v) || "true".equalsIgnoreCase(v);
                else if ("chip".equals(k)) chip = v;
                else if ("name".equals(k)) name = v;
            }
        }
        return new CameraTelemetry(
                batMv, batPct, charging, fsUsed, fsTotal, queued, totalCap,
                intervalSec, batchSize, fwVerCode, fwVerName, otaSupported, chip, name);
    }

    static SessionSummary handleStreamSession(
            InputStream rawIn,
            OutputStream rawOut,
            File queueDir,
            String sharedToken,
            VisionRelayManager.OnPhotoReceivedListener listener) {
        return handleStreamSession(rawIn, rawOut, queueDir, sharedToken, listener, "");
    }

    static SessionSummary handleStreamSession(
            InputStream rawIn,
            OutputStream rawOut,
            File queueDir,
            String sharedToken,
            VisionRelayManager.OnPhotoReceivedListener listener,
            String pendingConfigLine) {
        return handleStreamSession(rawIn, rawOut, queueDir, sharedToken, listener, pendingConfigLine, null);
    }

    static SessionSummary handleStreamSession(
            InputStream rawIn,
            OutputStream rawOut,
            File queueDir,
            String sharedToken,
            VisionRelayManager.OnPhotoReceivedListener listener,
            String pendingConfigLine,
            OtaPayload otaPayload) {
        BufferedInputStream in = (rawIn instanceof BufferedInputStream)
                ? (BufferedInputStream) rawIn
                : new BufferedInputStream(rawIn, 8192);
        int received = 0;
        int lastBatteryMv = 0;
        String chipId = "";
        String camName = "";
        CameraTelemetry latestTelemetry = null;

        try {
            long nowEpoch = System.currentTimeMillis() / 1000L;
            String cleanTok = sharedToken == null ? "" : sharedToken.trim();
            String hello = cleanTok.isEmpty()
                    ? ("HELLO ARKMIND_PHONE " + nowEpoch)
                    : ("HELLO ARKMIND_PHONE " + nowEpoch + " " + cleanTok);
            writeLine(rawOut, hello);

            while (true) {
                String line = readUtf8Line(in, MAX_HEADER_LINE_BYTES);
                if (line == null) {
                    CameraTelemetry fallbackTel = ensureTelemetry(latestTelemetry, lastBatteryMv, chipId, camName);
                    return new SessionSummary(received > 0, received, received, lastBatteryMv, chipId, camName,
                            fallbackTel, received > 0 ? "" : "蓝牙连接已关闭（未收到完成帧）");
                }
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;

                if (trimmed.startsWith("ERR ")) {
                    return new SessionSummary(false, received, 0, lastBatteryMv, chipId, camName,
                            latestTelemetry, "相机拒绝握手：" + trimmed.substring(4).trim());
                }

                if (trimmed.startsWith("STAT")) {
                    CameraTelemetry parsed = parseStatLine(trimmed);
                    if (parsed != null) {
                        latestTelemetry = parsed;
                        if (parsed.batteryMv > 0) lastBatteryMv = parsed.batteryMv;
                        if (!parsed.chipId.isEmpty()) chipId = parsed.chipId;
                        if (!parsed.cameraName.isEmpty()) camName = parsed.cameraName;
                    }
                    continue;
                }

                if (trimmed.startsWith("DONE")) {
                    String[] parts = trimmed.split("\\s+");
                    int reported = parts.length >= 2 ? parseIntSafe(parts[1], received) : received;
                    if (parts.length >= 3) {
                        int mv = parseIntSafe(parts[2], 0);
                        if (mv > 0) lastBatteryMv = mv;
                    }
                    if (parts.length >= 4) chipId = parts[3].trim();
                    if (parts.length >= 5) camName = parts[4].trim();
                    boolean cfgApplied = false;
                    if (pendingConfigLine != null && pendingConfigLine.trim().startsWith("CFG ")) {
                        try {
                            writeLine(rawOut, pendingConfigLine.trim());
                            String cfgResp = readUtf8Line(in, 256);
                            if (cfgResp != null && cfgResp.trim().startsWith("CFG_OK")) {
                                cfgApplied = true;
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    boolean otaApplied = false;
                    String otaError = "";
                    CameraTelemetry finalTel = ensureTelemetry(latestTelemetry, lastBatteryMv, chipId, camName);
                    if (otaPayload != null && otaPayload.firmwareBytes != null && otaPayload.firmwareBytes.length > 0) {
                        if (finalTel != null && !finalTel.otaSupported) {
                            otaError = "相机当前为旧版单分区固件，需先插电脑 USB 刷入一次双分区基础固件";
                        } else if (finalTel != null && otaPayload.targetVersionCode > 0
                                && finalTel.fwVerCode == otaPayload.targetVersionCode) {
                            otaError = "";
                        } else {
                            otaError = runOtaPush(in, rawOut, otaPayload);
                            otaApplied = otaError.isEmpty();
                        }
                    }
                    if (!otaApplied) {
                        try {
                            writeLine(rawOut, "BYE");
                        } catch (Exception ignored) {
                        }
                    }
                    return new SessionSummary(true, received, reported, lastBatteryMv, chipId, camName,
                            finalTel, "", cfgApplied, otaApplied, otaError);
                }

                if (trimmed.startsWith("PHOTO ")) {
                    // PHOTO <size> <capturedAtSec> <batteryMv> <idempotencyKey> <filename>
                    String[] parts = trimmed.split("\\s+", 6);
                    if (parts.length < 6) {
                        writeLine(rawOut, "ERR malformed_photo_header");
                        return new SessionSummary(false, received, 0, lastBatteryMv, chipId, camName,
                                latestTelemetry, "相机照片帧头格式错误");
                    }
                    int sizeBytes = parseIntSafe(parts[1], -1);
                    long capturedAtSec = parseLongSafe(parts[2], 0L);
                    int batteryMv = parseIntSafe(parts[3], 0);
                    String idemKey = parts[4].trim();
                    String filename = parts[5].trim();
                    if (batteryMv > 0) lastBatteryMv = batteryMv;

                    if (sizeBytes < 4 || sizeBytes > VisionRelayManager.MAX_JPEG_BYTES) {
                        writeLine(rawOut, "ERR invalid_photo_size");
                        return new SessionSummary(false, received, 0, lastBatteryMv, chipId, camName,
                                latestTelemetry, "照片大小超出范围: " + sizeBytes);
                    }

                    byte[] jpegBytes = readExactBytes(in, sizeBytes);
                    try {
                        VisionRelayManager.QueuedPhotoMeta meta = VisionRelayManager.saveIncomingPhoto(
                                queueDir, jpegBytes, filename, capturedAtSec, idemKey, batteryMv);
                        received++;
                        long ackEpoch = System.currentTimeMillis() / 1000L;
                        writeLine(rawOut, "OK " + ackEpoch);
                        if (listener != null) {
                            int totalQueued = VisionRelayManager.listQueue(queueDir).size();
                            try {
                                listener.onPhotoReceived(meta, totalQueued);
                            } catch (Exception ignored) {
                            }
                        }
                    } catch (IllegalArgumentException badJpg) {
                        writeLine(rawOut, "ERR invalid_jpeg");
                    }
                    continue;
                }

                writeLine(rawOut, "ERR unknown_command");
                return new SessionSummary(false, received, 0, lastBatteryMv, chipId, camName,
                        latestTelemetry, "未知蓝牙指令: " + trimmed);
            }
        } catch (Exception ex) {
            return new SessionSummary(false, received, 0, lastBatteryMv, chipId, camName,
                    latestTelemetry, ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
        }
    }

    private static String runOtaPush(
            BufferedInputStream in,
            OutputStream rawOut,
            OtaPayload ota) {
        byte[] fw = ota.firmwareBytes;
        int total = fw.length;
        String md5 = ota.md5Hex;
        if (md5.length() != 32) {
            return "固件 MD5 校验值无效";
        }
        try {
            if (ota.listener != null) {
                ota.listener.onOtaProgress(0L, total, "正在初始化相机升级分区...");
            }
            writeLine(rawOut, "OTA " + total + " " + md5);
            String readyLine = readUtf8Line(in, 256);
            if (readyLine == null) {
                return "相机未响应升级请求（连接中断）";
            }
            String trimmedReady = readyLine.trim();
            if (trimmedReady.startsWith("OTA_ERR ")) {
                return explainOtaError(trimmedReady.substring(8).trim());
            }
            if (!trimmedReady.startsWith("OTA_READY")) {
                return "相机返回异常指令：" + trimmedReady;
            }
            int chunkSize = 480;
            String[] rp = trimmedReady.split("\\s+");
            if (rp.length >= 2) {
                int negotiated = parseIntSafe(rp[1], 480);
                if (negotiated >= 128 && negotiated <= 2048) {
                    chunkSize = negotiated;
                }
            }

            int offset = 0;
            int lastReportedPct = -1;
            while (offset < total) {
                int len = Math.min(chunkSize, total - offset);
                writeLine(rawOut, "CHUNK " + offset + " " + len);
                rawOut.write(fw, offset, len);
                rawOut.flush();

                String ack = readUtf8Line(in, 256);
                if (ack == null) {
                    return "升级中断（已写入 " + offset + "/" + total + " 字节），旧固件不受影响";
                }
                String trimmedAck = ack.trim();
                if (trimmedAck.startsWith("OTA_ERR ")) {
                    return explainOtaError(trimmedAck.substring(8).trim());
                }
                if (!trimmedAck.startsWith("ACK ")) {
                    return "相机确认帧异常：" + trimmedAck;
                }
                long camWritten = parseLongSafe(trimmedAck.substring(4).trim(), -1L);
                offset += len;
                if (camWritten != offset) {
                    return "写入字节不一致（手机 " + offset + " / 相机 " + camWritten + "）";
                }
                int pct = Math.round(offset * 100f / total);
                if (ota.listener != null && pct != lastReportedPct) {
                    lastReportedPct = pct;
                    ota.listener.onOtaProgress(offset, total,
                            "蓝牙写入固件中 " + pct + "% (" + formatBytesCompact(offset)
                                    + " / " + formatBytesCompact(total) + ")");
                }
            }

            if (ota.listener != null) {
                ota.listener.onOtaProgress(total, total, "正在校验 MD5 并切换新分区...");
            }
            String doneLine = readUtf8Line(in, 256);
            if (doneLine == null) {
                return "未收到升级完成确认（请稍候检查相机版本号）";
            }
            String trimmedDone = doneLine.trim();
            if (trimmedDone.startsWith("OTA_OK")) {
                return "";
            }
            if (trimmedDone.startsWith("OTA_ERR ")) {
                return explainOtaError(trimmedDone.substring(8).trim());
            }
            return "未知升级结果：" + trimmedDone;
        } catch (Exception ex) {
            return "蓝牙升级异常：" + (ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
        }
    }

    private static String explainOtaError(String code) {
        if ("low_battery".equals(code)) return "相机电量偏低（低于 3.55V），请先插电充电后再升级";
        if ("no_ota_partition".equals(code)) return "相机为旧版单分区，需先插电脑 USB 升级一次解锁无线升级";
        if ("invalid_size".equals(code)) return "固件文件大小超出分区容量限制";
        if ("verify_failed".equals(code)) return "相机端 MD5 校验未通过，已安全保留旧固件";
        if ("begin_failed".equals(code)) return "相机初始化 OTA 分区失败";
        if ("chunk_timeout".equals(code)) return "蓝牙传输超时，已安全保留旧固件";
        return "相机升级失败：" + code;
    }

    private static CameraTelemetry ensureTelemetry(
            CameraTelemetry tel, int lastBatteryMv, String chipId, String camName) {
        if (tel != null) return tel;
        if (lastBatteryMv <= 0 && chipId.isEmpty() && camName.isEmpty()) return null;
        return new CameraTelemetry(
                lastBatteryMv,
                estimateBatteryPercent(lastBatteryMv),
                lastBatteryMv >= 4205,
                -1L,
                -1L,
                0,
                -1,
                0,
                0,
                chipId,
                camName);
    }

    /**
     * Byte-exact line reader that stops immediately at '\n' without consuming any trailing
     * binary JPEG payload bytes.
     */
    static String readUtf8Line(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        while (true) {
            int b = in.read();
            if (b < 0) {
                if (buf.size() == 0) return null;
                break;
            }
            if (b == '\n') {
                break;
            }
            if (b != '\r') {
                if (buf.size() < maxBytes) {
                    buf.write(b);
                }
            }
        }
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    static byte[] readExactBytes(InputStream in, int size) throws IOException {
        byte[] out = new byte[size];
        int offset = 0;
        while (offset < size) {
            int r = in.read(out, offset, size - offset);
            if (r < 0) {
                throw new EOFException("蓝牙传输中断（已读 " + offset + "/" + size + " 字节）");
            }
            offset += r;
        }
        return out;
    }

    private static void writeLine(OutputStream out, String line) throws IOException {
        byte[] bytes = (line + "\n").getBytes(StandardCharsets.UTF_8);
        out.write(bytes);
        out.flush();
    }

    private static int parseIntSafe(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static long parseLongSafe(String s, long fallback) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }
}
