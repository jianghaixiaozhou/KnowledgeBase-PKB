package local.weixindigest;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Pure Java 8 wire-protocol framing for zero-hotspot Bluetooth Classic SPP transfer
 * between M5Stack Timer Camera X and ArkMind Android (`ARKMIND-BT-SPP/1`).
 *
 * Protocol:
 *   Phone -> Camera: HELLO ARKMIND_PHONE <unix_epoch_sec> [optional_token]\n
 *   Camera -> Phone: PHOTO <size_bytes> <captured_at_sec> <battery_mv> <idempotency_key> <filename>\n
 *                    <exact size_bytes raw JPEG binary>
 *   Phone -> Camera: OK <unix_epoch_sec>\n   (or ERR <reason>\n)
 *   ... (repeats for each queued photo)
 *   Camera -> Phone: DONE <uploaded_count> <battery_mv> [chip_id] [bt_device_name]\n
 *   Phone -> Camera: BYE\n
 */
final class VisionBluetoothProtocol {
    static final String SPP_UUID_STR = "00001101-0000-1000-8000-00805F9B34FB";
    static final UUID SPP_UUID = UUID.fromString(SPP_UUID_STR);
    static final String CAMERA_NAME_PREFIX = "ArkMind-Cam";
    private static final int MAX_HEADER_LINE_BYTES = 1024;

    static final class SessionSummary {
        final boolean ok;
        final int receivedCount;
        final int reportedCount;
        final int batteryMv;
        final String chipId;
        final String cameraName;
        final String error;

        SessionSummary(
                boolean ok,
                int receivedCount,
                int reportedCount,
                int batteryMv,
                String chipId,
                String cameraName,
                String error) {
            this.ok = ok;
            this.receivedCount = receivedCount;
            this.reportedCount = reportedCount;
            this.batteryMv = batteryMv;
            this.chipId = chipId == null ? "" : chipId;
            this.cameraName = cameraName == null ? "" : cameraName;
            this.error = error == null ? "" : error;
        }
    }

    private VisionBluetoothProtocol() {}

    static boolean isArkMindCameraName(String name) {
        if (name == null) return false;
        return name.trim().startsWith(CAMERA_NAME_PREFIX);
    }

    static SessionSummary handleStreamSession(
            InputStream rawIn,
            OutputStream rawOut,
            File queueDir,
            String sharedToken,
            VisionRelayManager.OnPhotoReceivedListener listener) {
        BufferedInputStream in = (rawIn instanceof BufferedInputStream)
                ? (BufferedInputStream) rawIn
                : new BufferedInputStream(rawIn, 8192);
        int received = 0;
        int lastBatteryMv = 0;
        String chipId = "";
        String camName = "";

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
                    // Clean EOF after transfers or if peer closed early
                    return new SessionSummary(received > 0, received, received, lastBatteryMv, chipId, camName,
                            received > 0 ? "" : "蓝牙连接已关闭（未收到完成帧）");
                }
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;

                if (trimmed.startsWith("ERR ")) {
                    return new SessionSummary(false, received, 0, lastBatteryMv, chipId, camName,
                            "相机拒绝握手：" + trimmed.substring(4).trim());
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
                    writeLine(rawOut, "BYE");
                    return new SessionSummary(true, received, reported, lastBatteryMv, chipId, camName, "");
                }

                if (trimmed.startsWith("PHOTO ")) {
                    // PHOTO <size> <capturedAtSec> <batteryMv> <idempotencyKey> <filename>
                    String[] parts = trimmed.split("\\s+", 6);
                    if (parts.length < 6) {
                        writeLine(rawOut, "ERR malformed_photo_header");
                        return new SessionSummary(false, received, 0, lastBatteryMv, chipId, camName,
                                "相机照片帧头格式错误");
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
                                "照片大小超出范围: " + sizeBytes);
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
                        "未知蓝牙指令: " + trimmed);
            }
        } catch (Exception ex) {
            return new SessionSummary(false, received, 0, lastBatteryMv, chipId, camName,
                    ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
        }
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
