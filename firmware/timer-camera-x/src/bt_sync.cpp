#include "bt_sync.h"

#include <BluetoothSerial.h>
#include <LittleFS.h>
#include <M5TimerCAM.h>
#include <esp_bt.h>
#include <esp_spp_api.h>

#include "photo_queue.h"
#include "sync_client.h"

namespace {

volatile bool sHasPeerBda = false;
uint8_t sPeerBda[6] = {0};

void onSppEvent(esp_spp_cb_event_t event, esp_spp_cb_param_t* param) {
    if (!param) return;
    if (event == ESP_SPP_SRV_OPEN_EVT && param->srv_open.status == ESP_SPP_SUCCESS) {
        memcpy(sPeerBda, param->srv_open.rem_bda, 6);
        sHasPeerBda = true;
    } else if (event == ESP_SPP_OPEN_EVT && param->open.status == ESP_SPP_SUCCESS) {
        memcpy(sPeerBda, param->open.rem_bda, 6);
        sHasPeerBda = true;
    }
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
    if (readBtLine(bt, tailLine, 1500, isMaster)) {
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
                if (k == "interval_sec" && v >= 30 && v <= 3600) {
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
            String bye;
            readBtLine(bt, bye, 800, isMaster);
        }
    }
    rep.remaining = PhotoQueue::count();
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
    BluetoothSerial bt;
    bt.register_callback(onSppEvent);
    const String devName = ConfigStore::btDeviceName();
    if (!bt.begin(devName, /*isMaster=*/true)) {
        rep.lastError = "BT Master init failed";
        return rep;
    }

    Serial.printf("[BT] Connecting as Master to bound phone %s...\n", cfg.phoneBtMac.c_str());
    bool ok = bt.connect(macBytes, 0, ESP_SPP_SEC_NONE, ESP_SPP_ROLE_MASTER);
    if (!ok) {
        // Fallback if phone bonded and requires encrypted RFCOMM link
        Serial.println("[BT] Retrying with encrypted SPP security...");
        ok = bt.connect(macBytes, 0, ESP_SPP_SEC_ENCRYPT | ESP_SPP_SEC_AUTHENTICATE, ESP_SPP_ROLE_MASTER);
    }

    if (!ok) {
        rep.lastError = "BT connect to bound phone failed";
        shutdownBt(bt);
        rep.remaining = PhotoQueue::count();
        return rep;
    }

    CamConfig mutableCfg = cfg;
    runTransferSession(bt, mutableCfg, batteryMv, /*isMaster=*/true, /*saveLearnedMac=*/false, rep);
    shutdownBt(bt);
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
