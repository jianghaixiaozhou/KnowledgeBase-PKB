#include "bt_sync.h"

#include <BluetoothSerial.h>
#include <LittleFS.h>
#include <M5TimerCAM.h>
#include <Update.h>
#include <esp_bt.h>
#include <esp_ota_ops.h>
#include <esp_spp_api.h>

#include "photo_queue.h"
#include "sync_client.h"

#ifndef ARKMIND_FW_VER_CODE
#define ARKMIND_FW_VER_CODE 3
#endif
#ifndef ARKMIND_FW_VER_NAME
#define ARKMIND_FW_VER_NAME "2.0.1"
#endif

namespace {

constexpr uint32_t kOtaChunkSize = 480;  // Header (~18B) + 480B payload fits inside BluetoothSerial RX_QUEUE_SIZE (512B)
constexpr size_t kOtaMinBytes = 200 * 1024;
constexpr int16_t kOtaMinBatteryMv = 3550;

constexpr const char* kPhoneServiceName = "ArkMindVisionRelay";

volatile bool sHasPeerBda = false;
uint8_t sPeerBda[6] = {0};
volatile uint8_t sDiscCount = 0;
uint8_t sDiscScn[ESP_SPP_MAX_SCN] = {0};
char sDiscName[ESP_SPP_MAX_SCN][48] = {{0}};

void onSppEvent(esp_spp_cb_event_t event, esp_spp_cb_param_t* param) {
    if (!param) return;
    if (event == ESP_SPP_SRV_OPEN_EVT && param->srv_open.status == ESP_SPP_SUCCESS) {
        memcpy(sPeerBda, param->srv_open.rem_bda, 6);
        sHasPeerBda = true;
    } else if (event == ESP_SPP_OPEN_EVT && param->open.status == ESP_SPP_SUCCESS) {
        memcpy(sPeerBda, param->open.rem_bda, 6);
        sHasPeerBda = true;
    } else if (event == ESP_SPP_DISCOVERY_COMP_EVT && param->disc_comp.status == ESP_SPP_SUCCESS) {
        uint8_t n = param->disc_comp.scn_num;
        if (n > ESP_SPP_MAX_SCN) n = ESP_SPP_MAX_SCN;
        for (uint8_t i = 0; i < n; ++i) {
            sDiscScn[i] = param->disc_comp.scn[i];
            sDiscName[i][0] = '\0';
            if (param->disc_comp.service_name[i] != nullptr) {
                strncpy(sDiscName[i], param->disc_comp.service_name[i], sizeof(sDiscName[i]) - 1);
                sDiscName[i][sizeof(sDiscName[i]) - 1] = '\0';
            }
        }
        sDiscCount = n;
    }
}

bool tryConnectChannel(BluetoothSerial& bt, uint8_t macBytes[6], int channel) {
    if (bt.connect(macBytes, channel, ESP_SPP_SEC_NONE, ESP_SPP_ROLE_MASTER)) {
        return true;
    }
    Serial.printf("[BT] Channel %d SEC_NONE failed, retrying encrypted SPP...\n", channel);
    return bt.connect(macBytes, channel, ESP_SPP_SEC_ENCRYPT | ESP_SPP_SEC_AUTHENTICATE, ESP_SPP_ROLE_MASTER);
}

bool isValidEpoch(uint32_t epochUtc) {
    return epochUtc >= 1704067200UL && epochUtc <= 4102444800UL;
}

bool readBtLine(BluetoothSerial& bt, String& outLine, uint32_t timeoutMs, bool isMaster) {
    outLine = "";
    const uint32_t startMs = millis();
    while (millis() - startMs < timeoutMs) {
        while (bt.available() > 0) {
            int ch = bt.read();
            if (ch < 0) break;
            if (ch == '\n') {
                outLine.trim();
                return true;
            }
            if (ch != '\r' && outLine.length() < 512) {
                outLine += static_cast<char>(ch);
            }
        }
        bool alive = isMaster ? bt.connected(0) : bt.hasClient();
        if (!alive && bt.available() == 0 && (millis() - startMs > 250)) {
            return false;
        }
        delay(3);
    }
    return false;
}

bool writeAllBt(BluetoothSerial& bt, const uint8_t* data, size_t len) {
    size_t offset = 0;
    size_t chunksSinceFlush = 0;
    while (offset < len) {
        // 990 bytes = 3 * SPP_TX_MAX (330B) in ESP32 BluetoothSerial; flushing every ~8KB keeps
        // internal DRAM malloc usage under 8KB even when streaming 100KB+ SXGA/UXGA JPEGs.
        size_t chunk = (len - offset > 990) ? 990 : (len - offset);
        size_t w = 0;
        for (int retry = 0; retry < 25; ++retry) {
            w = bt.write(data + offset, chunk);
            if (w > 0) break;
            bt.flush();
            delay(20);
        }
        if (w == 0) return false;
        offset += w;
        chunksSinceFlush++;
        if (chunksSinceFlush >= 8) {
            bt.flush();
            chunksSinceFlush = 0;
        }
    }
    bt.flush();
    return true;
}

bool writeLineBt(BluetoothSerial& bt, const String& line) {
    String payload = line + "\n";
    return writeAllBt(bt, reinterpret_cast<const uint8_t*>(payload.c_str()), payload.length());
}

String buildTelemetryStatLine(const CamConfig& cfg, int16_t batteryMv) {
    int16_t pct = TimerCAM.Power.getBatteryLevel();
    if (pct < 0) pct = 0;
    if (pct > 100) pct = 100;
    int charging = (batteryMv >= 4205) ? 1 : 0;
    size_t fsUsed = PhotoQueue::usedBytes();
    size_t fsTotal = PhotoQueue::totalBytes();
    size_t queued = PhotoQueue::count();
    CamConfig freshCfg;
    ConfigStore::load(freshCfg);
    uint32_t totalCaptured = (freshCfg.nextSeq > 1) ? (freshCfg.nextSeq - 1) : static_cast<uint32_t>(queued);

    String s = "STAT";
    s += " bat_mv=" + String((int)batteryMv);
    s += " bat_pct=" + String((int)pct);
    s += " charging=" + String(charging);
    s += " fs_used=" + String((unsigned)fsUsed);
    s += " fs_total=" + String((unsigned)fsTotal);
    s += " queued=" + String((unsigned)queued);
    s += " total_captured=" + String((unsigned)totalCaptured);
    s += " interval_sec=" + String((unsigned)cfg.intervalSec);
    s += " batch_n=" + String((unsigned)cfg.syncBatchSize);
    s += " frame_size=" + String((unsigned)cfg.frameSize);
    s += " quality=" + String((unsigned)cfg.jpegQuality);
    s += " diff=" + String((unsigned)cfg.diffThreshold);
    s += " stealth=" + String(cfg.ledStealth ? 1 : 0);
    s += " fw_ver=" + String(ARKMIND_FW_VER_CODE);
    s += " fw_name=" + String(ARKMIND_FW_VER_NAME);
    s += " ota=1";
    s += " chip=" + ConfigStore::chipIdHex();
    s += " name=" + ConfigStore::btDeviceName();
    return s;
}

void shutdownBt(BluetoothSerial& bt) {
    bt.flush();
    delay(60);
    bt.disconnect();
    bt.end();
    if (btStarted()) {
        btStop();
    }
    delay(40);
}

bool readBtExactBytes(BluetoothSerial& bt, uint8_t* dst, size_t len, uint32_t timeoutMs, bool isMaster) {
    size_t got = 0;
    uint32_t lastRxMs = millis();
    while (got < len) {
        while (got < len && bt.available() > 0) {
            int ch = bt.read();
            if (ch < 0) break;
            dst[got++] = static_cast<uint8_t>(ch & 0xFF);
            lastRxMs = millis();
        }
        if (got >= len) return true;
        if (millis() - lastRxMs > timeoutMs) {
            return false;
        }
        bool alive = isMaster ? bt.connected(0) : bt.hasClient();
        if (!alive && bt.available() == 0 && (millis() - lastRxMs > 500)) {
            return false;
        }
        delay(1);
    }
    return true;
}

bool handleBluetoothOta(
    BluetoothSerial& bt,
    const String& otaCmd,
    int16_t batteryMv,
    bool isMaster) {
    // Format: OTA <total_bytes> <md5_hex_32>
    String args = otaCmd.substring(4);
    args.trim();
    int sp = args.indexOf(' ');
    if (sp <= 0) {
        writeLineBt(bt, "OTA_ERR bad_header");
        return false;
    }
    size_t totalBytes = static_cast<size_t>(strtoul(args.substring(0, sp).c_str(), nullptr, 10));
    String md5Hex = args.substring(sp + 1);
    md5Hex.trim();
    md5Hex.toLowerCase();

    const esp_partition_t* nextPart = esp_ota_get_next_update_partition(nullptr);
    if (!nextPart) {
        writeLineBt(bt, "OTA_ERR no_ota_partition");
        return false;
    }
    if (totalBytes < kOtaMinBytes || totalBytes > nextPart->size) {
        writeLineBt(bt, "OTA_ERR invalid_size");
        return false;
    }
    if (md5Hex.length() != 32) {
        writeLineBt(bt, "OTA_ERR invalid_md5");
        return false;
    }
    if (batteryMv > 1500 && batteryMv < kOtaMinBatteryMv) {
        writeLineBt(bt, "OTA_ERR low_battery");
        return false;
    }

    if (!Update.begin(totalBytes, U_FLASH)) {
        Serial.printf("[OTA] Update.begin failed: %s\n", Update.errorString());
        writeLineBt(bt, "OTA_ERR begin_failed");
        return false;
    }
    Update.setMD5(md5Hex.c_str());

    Serial.printf("[OTA] Starting BT OTA: %u bytes, target=%s (%u KB), md5=%s\n",
                  (unsigned)totalBytes, nextPart->label,
                  (unsigned)(nextPart->size / 1024), md5Hex.c_str());
    writeLineBt(bt, "OTA_READY " + String(kOtaChunkSize));

    uint8_t* chunkBuf = static_cast<uint8_t*>(malloc(kOtaChunkSize));
    if (!chunkBuf) {
        Update.abort();
        writeLineBt(bt, "OTA_ERR oom");
        return false;
    }

    size_t written = 0;
    bool ledState = false;
    uint32_t lastBlinkMs = millis();

    while (written < totalBytes) {
        String hdr;
        if (!readBtLine(bt, hdr, 10000, isMaster)) {
            Serial.printf("[OTA] Timeout waiting CHUNK at %u/%u\n", (unsigned)written, (unsigned)totalBytes);
            free(chunkBuf);
            Update.abort();
            return false;
        }
        if (hdr.startsWith("OTA_ABORT")) {
            free(chunkBuf);
            Update.abort();
            writeLineBt(bt, "OTA_ABORTED");
            return false;
        }
        if (!hdr.startsWith("CHUNK ")) {
            free(chunkBuf);
            Update.abort();
            writeLineBt(bt, "OTA_ERR expected_chunk");
            return false;
        }
        String cargs = hdr.substring(6);
        int csp = cargs.indexOf(' ');
        if (csp <= 0) {
            free(chunkBuf);
            Update.abort();
            writeLineBt(bt, "OTA_ERR bad_chunk_hdr");
            return false;
        }
        size_t offset = static_cast<size_t>(strtoul(cargs.substring(0, csp).c_str(), nullptr, 10));
        size_t len = static_cast<size_t>(strtoul(cargs.substring(csp + 1).c_str(), nullptr, 10));
        if (offset != written || len == 0 || len > kOtaChunkSize || (written + len) > totalBytes) {
            Serial.printf("[OTA] Bad chunk offset=%u expected=%u len=%u\n",
                          (unsigned)offset, (unsigned)written, (unsigned)len);
            free(chunkBuf);
            Update.abort();
            writeLineBt(bt, "OTA_ERR bad_chunk_bounds");
            return false;
        }
        if (!readBtExactBytes(bt, chunkBuf, len, 10000, isMaster)) {
            Serial.printf("[OTA] Chunk data timeout at %u/%u\n", (unsigned)written, (unsigned)totalBytes);
            free(chunkBuf);
            Update.abort();
            writeLineBt(bt, "OTA_ERR chunk_timeout");
            return false;
        }
        size_t w = Update.write(chunkBuf, len);
        if (w != len) {
            Serial.printf("[OTA] Flash write failed: %s\n", Update.errorString());
            free(chunkBuf);
            Update.abort();
            writeLineBt(bt, "OTA_ERR flash_write_failed");
            return false;
        }
        written += w;
        writeLineBt(bt, "ACK " + String((unsigned)written));

        if (millis() - lastBlinkMs >= 220) {
            lastBlinkMs = millis();
            ledState = !ledState;
            TimerCAM.Power.setLed(ledState ? 200 : 20);
        }
    }

    free(chunkBuf);
    TimerCAM.Power.setLed(255);

    if (!Update.end(true)) {
        Serial.printf("[OTA] Update.end verify failed: %s\n", Update.errorString());
        TimerCAM.Power.setLed(0);
        writeLineBt(bt, "OTA_ERR verify_failed");
        return false;
    }

    Serial.printf("[OTA] SUCCESS! Verified %u bytes -> rebooting into %s\n",
                  (unsigned)written, nextPart->label);
    writeLineBt(bt, "OTA_OK");
    bt.flush();
    for (int i = 0; i < 4; ++i) {
        TimerCAM.Power.setLed(255);
        delay(80);
        TimerCAM.Power.setLed(0);
        delay(80);
    }
    return true;
}

void runTransferSession(
    BluetoothSerial& bt,
    CamConfig& cfg,
    int16_t batteryMv,
    bool isMaster,
    bool saveLearnedMac,
    BtSyncReport& rep) {
    rep.btConnected = true;

    // 1. Wait for ArkMind Android greeting: HELLO ARKMIND_PHONE <epoch_sec> [token]
    String hello;
    if (!readBtLine(bt, hello, 6000, isMaster)) {
        rep.lastError = "BT handshake timeout (no HELLO from ArkMind app)";
        return;
    }
    if (!hello.startsWith("HELLO ARKMIND_PHONE")) {
        writeLineBt(bt, "ERR unexpected_greeting");
        rep.lastError = "Unexpected BT peer greeting: " + hello.substring(0, 40);
        return;
    }

    // Parse epoch and optional shared token from HELLO line
    String rest = hello.substring(String("HELLO ARKMIND_PHONE").length());
    rest.trim();
    uint32_t phoneEpoch = 0;
    String phoneToken = "";
    int sp = rest.indexOf(' ');
    if (sp < 0) {
        phoneEpoch = static_cast<uint32_t>(strtoul(rest.c_str(), nullptr, 10));
    } else {
        phoneEpoch = static_cast<uint32_t>(strtoul(rest.substring(0, sp).c_str(), nullptr, 10));
        phoneToken = rest.substring(sp + 1);
        phoneToken.trim();
    }

    if (cfg.relayToken.length() > 0 && phoneToken != cfg.relayToken) {
        writeLineBt(bt, "ERR unauthorized");
        rep.lastError = "BT relay token mismatch";
        return;
    }

    if (isValidEpoch(phoneEpoch)) {
        SyncClient::writeRtcEpochUtc(phoneEpoch);
    }

    // Send live pre-transfer hardware telemetry snapshot (battery %, flash usage, queue count)
    writeLineBt(bt, buildTelemetryStatLine(cfg, batteryMv));

    if (saveLearnedMac && sHasPeerBda) {
        uint8_t macCopy[6];
        memcpy(macCopy, sPeerBda, 6);
        String macStr = ConfigStore::formatBtMac(macCopy);
        uint8_t parsed[6];
        if (ConfigStore::parseBtMac(macStr, parsed)) {
            if (cfg.phoneBtMac != macStr) {
                rep.newlyBound = true;
            }
            cfg.phoneBtMac = macStr;
            ConfigStore::savePhoneBtMac(macStr);
            rep.boundMac = macStr;
            Serial.printf("[BT] Bound to Android BT MAC: %s\n", macStr.c_str());
        }
    }

    // 2. Stream all queued JPEGs sequentially
    std::vector<QueuedPhoto> items = PhotoQueue::list();
    uint32_t fallbackEpoch = isValidEpoch(phoneEpoch) ? phoneEpoch : SyncClient::readRtcEpochUtc();

    for (const auto& item : items) {
        File f = LittleFS.open(item.path, "r");
        if (!f || item.sizeBytes == 0 || item.sizeBytes > 2 * 1024 * 1024) {
            if (f) f.close();
            PhotoQueue::remove(item.path);
            continue;
        }

        uint8_t* buf = static_cast<uint8_t*>(ps_malloc(item.sizeBytes));
        if (!buf) {
            buf = static_cast<uint8_t*>(malloc(item.sizeBytes));
        }
        if (!buf) {
            f.close();
            rep.failed++;
            rep.lastError = "Out of memory reading queued JPEG";
            break;
        }

        size_t got = f.read(buf, item.sizeBytes);
        f.close();
        if (got != item.sizeBytes) {
            free(buf);
            PhotoQueue::remove(item.path);
            continue;
        }

        uint32_t effEpoch = isValidEpoch(item.epochSec) ? item.epochSec : fallbackEpoch;
        String niceName = SyncClient::buildPhotoFilename(item.seq, effEpoch, cfg.tzOffsetSec);
        String idemKey = "timercam-" + ConfigStore::chipIdHex() + "-" + String(item.seq);

        // PHOTO <size> <capturedAtSec> <batteryMv> <idempotencyKey> <filename>
        String hdr = "PHOTO " + String((unsigned)item.sizeBytes) + " " + String(effEpoch) + " " +
                     String((int)batteryMv) + " " + idemKey + " " + niceName;
        bool sentOk = writeLineBt(bt, hdr) && writeAllBt(bt, buf, item.sizeBytes);
        free(buf);

        if (!sentOk) {
            rep.failed++;
            rep.lastError = "BT socket write interrupted";
            break;
        }

        String ack;
        if (!readBtLine(bt, ack, 12000, isMaster)) {
            rep.failed++;
            rep.lastError = "BT photo ACK timeout";
            break;
        }
        if (ack.startsWith("OK")) {
            if (ack.length() > 3) {
                uint32_t ackEp = static_cast<uint32_t>(strtoul(ack.substring(3).c_str(), nullptr, 10));
                if (isValidEpoch(ackEp)) {
                    SyncClient::writeRtcEpochUtc(ackEp);
                    fallbackEpoch = ackEp;
                }
            }
            PhotoQueue::remove(item.path);
            rep.uploaded++;
            Serial.printf("[BT] Uploaded & purged %s (%u bytes)\n",
                          item.filename.c_str(), (unsigned)item.sizeBytes);
        } else {
            rep.failed++;
            rep.lastError = "Phone rejected photo: " + ack;
            break;
        }
    }

    // 3. Send updated post-transfer telemetry snapshot (reflecting purged queue & freed Flash) + DONE
    writeLineBt(bt, buildTelemetryStatLine(cfg, batteryMv));
    String doneLine = "DONE " + String((unsigned)rep.uploaded) + " " + String((int)batteryMv) +
                      " " + ConfigStore::chipIdHex() + " " + ConfigStore::btDeviceName();
    writeLineBt(bt, doneLine);
    String tailLine;
    bool rebootAfterOta = false;
    for (int step = 0; step < 3; ++step) {
        if (!readBtLine(bt, tailLine, 1500, isMaster)) break;
        tailLine.trim();
        if (tailLine.startsWith("CFG ")) {
            String args = tailLine.substring(4);
            bool changed = false;
            int pos = 0;
            while (pos < (int)args.length()) {
                int sp = args.indexOf(' ', pos);
                String tok = (sp < 0) ? args.substring(pos) : args.substring(pos, sp);
                pos = (sp < 0) ? args.length() : (sp + 1);
                int eq = tok.indexOf('=');
                if (eq <= 0) continue;
                String k = tok.substring(0, eq);
                int v = tok.substring(eq + 1).toInt();
                if (k == "interval_sec" && v >= 15 && v <= 3600) {
                    cfg.intervalSec = static_cast<uint16_t>(v);
                    changed = true;
                } else if (k == "batch_n" && v >= 1 && v <= 40) {
                    cfg.syncBatchSize = static_cast<uint8_t>(v);
                    changed = true;
                } else if (k == "frame_size" && v >= 0 && v <= 2) {
                    cfg.frameSize = static_cast<uint8_t>(v);
                    changed = true;
                } else if (k == "quality" && v >= 10 && v <= 30) {
                    cfg.jpegQuality = static_cast<uint8_t>(v);
                    changed = true;
                } else if (k == "diff" && v >= 0 && v <= 100) {
                    cfg.diffThreshold = static_cast<uint8_t>(v);
                    changed = true;
                } else if (k == "stealth") {
                    cfg.ledStealth = (v != 0);
                    changed = true;
                }
            }
            if (changed) {
                ConfigStore::save(cfg);
                Serial.printf("[BT] Applied remote CFG: interval=%us batch=%u frame=%u q=%u diff=%u stealth=%d\n",
                              (unsigned)cfg.intervalSec, (unsigned)cfg.syncBatchSize,
                              (unsigned)cfg.frameSize, (unsigned)cfg.jpegQuality,
                              (unsigned)cfg.diffThreshold, cfg.ledStealth ? 1 : 0);
            }
            writeLineBt(bt, "CFG_OK");
            continue;
        }
        if (tailLine.startsWith("OTA ")) {
            rebootAfterOta = handleBluetoothOta(bt, tailLine, batteryMv, isMaster);
            break;
        }
        if (tailLine.startsWith("BYE")) {
            break;
        }
        break;
    }
    rep.remaining = PhotoQueue::count();
    if (rebootAfterOta) {
        shutdownBt(bt);
        delay(200);
        ESP.restart();
    }
}

}  // namespace

BtSyncReport BtSync::pushToBoundPhone(const CamConfig& cfg, int16_t batteryMv) {
    BtSyncReport rep = {false, false, cfg.phoneBtMac, 0, 0, PhotoQueue::count(), ""};
    uint8_t macBytes[6] = {0};
    if (!cfg.btEnabled || !ConfigStore::parseBtMac(cfg.phoneBtMac, macBytes)) {
        rep.lastError = "Phone BT MAC not bound";
        return rep;
    }

    sHasPeerBda = false;
    sDiscCount = 0;
    BluetoothSerial bt;
    bt.register_callback(onSppEvent);
    const String devName = ConfigStore::btDeviceName();
    if (!bt.begin(devName, /*isMaster=*/true)) {
        rep.lastError = "BT Master init failed";
        return rep;
    }
    bt.isReady(true, 3000);

    // Discover all SPP (0x1101) RFCOMM channels on the phone instead of relying on BluetoothSerial's
    // channel=0 shortcut, which only connects to scn[0] and fails when Android exposes multiple SPP services.
    Serial.printf("[BT] Discovering SPP channels on bound phone %s...\n", cfg.phoneBtMac.c_str());
    bt.getChannels(BTAddress(macBytes));

    uint8_t orderedScn[ESP_SPP_MAX_SCN] = {0};
    uint8_t orderedCount = 0;
    const uint8_t discCount = sDiscCount;
    for (uint8_t i = 0; i < discCount; ++i) {
        Serial.printf("[BT] SDP[%u]: scn=%u name='%s'\n",
                      (unsigned)i, (unsigned)sDiscScn[i], sDiscName[i]);
    }

    auto appendUniqueScn = [&](uint8_t ch) {
        if (ch == 0 || orderedCount >= ESP_SPP_MAX_SCN) return;
        for (uint8_t k = 0; k < orderedCount; ++k) {
            if (orderedScn[k] == ch) return;
        }
        orderedScn[orderedCount++] = ch;
    };

    // Pass 1: exact or prefix match on ArkMindVisionRelay service name
    for (uint8_t i = 0; i < discCount; ++i) {
        if (strstr(sDiscName[i], kPhoneServiceName) != nullptr ||
            strstr(sDiscName[i], "ArkMind") != nullptr) {
            appendUniqueScn(sDiscScn[i]);
        }
    }
    // Pass 2: remaining discovered SPP channels in case OEM strips SDP service names
    for (uint8_t i = 0; i < discCount; ++i) {
        appendUniqueScn(sDiscScn[i]);
    }

    bool handled = false;
    if (orderedCount > 0) {
        for (uint8_t i = 0; i < orderedCount; ++i) {
            const uint8_t ch = orderedScn[i];
            Serial.printf("[BT] Connecting as Master to %s channel %u (%u/%u)...\n",
                          cfg.phoneBtMac.c_str(), (unsigned)ch,
                          (unsigned)(i + 1), (unsigned)orderedCount);
            if (!tryConnectChannel(bt, macBytes, ch)) {
                continue;
            }
            BtSyncReport attemptRep = {false, false, cfg.phoneBtMac, 0, 0, PhotoQueue::count(), ""};
            CamConfig mutableCfg = cfg;
            runTransferSession(bt, mutableCfg, batteryMv, /*isMaster=*/true, /*saveLearnedMac=*/false, attemptRep);
            const bool wrongService =
                attemptRep.uploaded == 0 &&
                (attemptRep.lastError.startsWith("BT handshake timeout") ||
                 attemptRep.lastError.startsWith("Unexpected BT peer greeting"));
            if (!wrongService || (i + 1 >= orderedCount)) {
                rep = attemptRep;
                handled = true;
                break;
            }
            Serial.printf("[BT] Channel %u is not ArkMind (%s), trying next channel...\n",
                          (unsigned)ch, attemptRep.lastError.c_str());
            bt.disconnect();
            delay(80);
        }
    } else {
        Serial.printf("[BT] SDP returned 0 channels, falling back to auto-connect on %s...\n",
                      cfg.phoneBtMac.c_str());
        if (tryConnectChannel(bt, macBytes, 0)) {
            CamConfig mutableCfg = cfg;
            runTransferSession(bt, mutableCfg, batteryMv, /*isMaster=*/true, /*saveLearnedMac=*/false, rep);
            handled = true;
        }
    }

    if (!handled) {
        rep.lastError = (discCount == 0)
                            ? "BT SDP found no ArkMind SPP service on phone"
                            : "BT connect to bound phone failed";
    }
    shutdownBt(bt);
    rep.remaining = PhotoQueue::count();
    return rep;
}

BtSyncReport BtSync::waitForPhoneBindingOrPull(CamConfig& cfg, int16_t batteryMv, uint32_t waitMs) {
    BtSyncReport rep = {false, false, cfg.phoneBtMac, 0, 0, PhotoQueue::count(), ""};
    if (!cfg.btEnabled) {
        rep.lastError = "Bluetooth disabled";
        return rep;
    }

    sHasPeerBda = false;
    BluetoothSerial bt;
    bt.register_callback(onSppEvent);
    const String devName = ConfigStore::btDeviceName();
    if (!bt.begin(devName, /*isMaster=*/false)) {
        rep.lastError = "BT Server init failed";
        return rep;
    }

    Serial.printf("[BT] Discoverable as '%s' for %u ms (waiting for ArkMind app)...\n",
                  devName.c_str(), (unsigned)waitMs);

    const uint32_t startMs = millis();
    uint32_t lastBlinkMs = 0;
    bool ledState = false;

    while (millis() - startMs < waitMs) {
        if (bt.hasClient()) {
            TimerCAM.Power.setLed(255);
            Serial.println("[BT] Android phone connected to SPP server!");
            runTransferSession(bt, cfg, batteryMv, /*isMaster=*/false, /*saveLearnedMac=*/true, rep);
            TimerCAM.Power.setLed(0);
            shutdownBt(bt);
            return rep;
        }
        if (millis() - lastBlinkMs >= 400) {
            lastBlinkMs = millis();
            ledState = !ledState;
            TimerCAM.Power.setLed(ledState ? 220 : 0);
        }
        delay(20);
    }

    TimerCAM.Power.setLed(0);
    rep.lastError = "No phone connected within pairing window";
    shutdownBt(bt);
    rep.remaining = PhotoQueue::count();
    return rep;
}
