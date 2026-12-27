#include <Arduino.h>
#include <LittleFS.h>
#include <M5TimerCAM.h>
#include <esp_ota_ops.h>
#include <esp_sleep.h>

#include "bt_sync.h"
#include "config_store.h"
#include "frame_diff.h"
#include "photo_queue.h"
#include "sync_client.h"

namespace {

constexpr const char* kBootPendingFlag = "/boot_pending";
constexpr int16_t kLowBatteryMv = 3350;
constexpr int16_t kUsbChargingMv = 4210;

framesize_t resolveFrameSize(uint8_t code) {
    switch (code) {
        case 0:
            return FRAMESIZE_XGA;   // 1024x768
        case 2:
            return FRAMESIZE_UXGA;  // 1600x1200
        case 1:
        default:
            return FRAMESIZE_SXGA;  // 1280x1024
    }
}

void blinkLed(uint8_t times, uint16_t onMs = 70, uint16_t offMs = 70, uint8_t brightness = 80) {
    for (uint8_t i = 0; i < times; ++i) {
        TimerCAM.Power.setLed(brightness);
        delay(onMs);
        TimerCAM.Power.setLed(0);
        if (i + 1 < times) delay(offMs);
    }
}

void sleepSafely(uint16_t seconds) {
    if (LittleFS.exists(kBootPendingFlag)) {
        LittleFS.remove(kBootPendingFlag);
    }
    TimerCAM.Power.setLed(0);
    Serial.printf("[Power] Entering sleep for %u s...\n", (unsigned)seconds);
    Serial.flush();

    // Critical fix: TimerCAM.Power.timerSleep() drops POWER_HOLD_PIN=33 (2uA battery cut-off)
    // and calls esp_deep_sleep_start(). When powered over USB 5V, POWER_HOLD_PIN does not cut
    // USB power, so enabling ESP32's internal timer wakeup guarantees periodic wakeup on USB too.
    esp_sleep_enable_timer_wakeup(static_cast<uint64_t>(seconds) * 1000000ULL);
    TimerCAM.Power.timerSleep(seconds);
}

bool tryFlushStorageBeforeSave(
    const CamConfig& cfg,
    int16_t batMv,
    bool isRtcWake,
    bool& btAttempted,
    bool& wifiAttempted,
    bool& anyUploaded) {
    if (PhotoQueue::count() == 0) return false;
    Serial.printf("[Storage] Queue near full (free=%u KB, used=%u%%) -> flushing before eviction\n",
                  (unsigned)(PhotoQueue::freeBytes() / 1024), (unsigned)PhotoQueue::usedPercent());
    bool uploaded = false;
    if (cfg.btEnabled && ConfigStore::hasBoundPhoneBt(cfg) && !btAttempted) {
        btAttempted = true;
        BtSyncReport btRep = BtSync::pushToBoundPhone(cfg, batMv);
        Serial.printf("[BT-FullFlush] connected=%d mac=%s uploaded=%u failed=%u rem=%u err=%s\n",
                      btRep.btConnected ? 1 : 0, cfg.phoneBtMac.c_str(),
                      (unsigned)btRep.uploaded, (unsigned)btRep.failed,
                      (unsigned)btRep.remaining, btRep.lastError.c_str());
        if (btRep.uploaded > 0) {
            uploaded = true;
            anyUploaded = true;
            if (!cfg.ledStealth || !isRtcWake) {
                blinkLed(2, 130, 100, 255);
            }
        }
    }
    if (PhotoQueue::isNearFull(0) && PhotoQueue::count() > 0 && ConfigStore::hasAnyWifi(cfg) && !wifiAttempted) {
        (void)wifiAttempted;
    }
    return uploaded;
}

bool captureAndMaybeQueue(
    const CamConfig& cfg,
    bool forceSave,
    bool isRtcWake,
    int16_t batMv,
    uint32_t epochUtc,
    bool& savedOut,
    bool& storagePressureOut,
    bool& btAttemptedOut,
    bool& wifiAttemptedOut,
    bool& anyUploadedOut) {
    savedOut = false;
    storagePressureOut = false;
    if (!TimerCAM.Camera.begin()) {
        Serial.println("[Cam] Camera init failed");
        return false;
    }

    sensor_t* s = TimerCAM.Camera.sensor;
    s->set_pixformat(s, PIXFORMAT_JPEG);
    s->set_framesize(s, resolveFrameSize(cfg.frameSize));
    s->set_quality(s, cfg.jpegQuality);
    // M5Stack Timer Camera X OV3660 sensor orientation fix
    s->set_vflip(s, 1);
    s->set_hmirror(s, 0);

    // Discard 2 warmup frames so auto-exposure / AWB stabilize after cold boot
    for (int i = 0; i < 2; ++i) {
        if (TimerCAM.Camera.get()) {
            TimerCAM.Camera.free();
        }
        delay(90);
    }

    if (!TimerCAM.Camera.get()) {
        Serial.println("[Cam] Frame grab failed");
        TimerCAM.Camera.deinit();
        return false;
    }

    const uint8_t* jpgData = TimerCAM.Camera.fb->buf;
    const size_t jpgLen = TimerCAM.Camera.fb->len;
    Serial.printf("[Cam] Grabbed JPEG %u bytes (force=%d)\n", (unsigned)jpgLen, forceSave ? 1 : 0);

    FrameFingerprint curFp;
    bool fpOk = FrameDiff::computeFromJpeg(jpgData, jpgLen, curFp);

    bool shouldSave = forceSave || cfg.diffThreshold == 0 || !fpOk;
    if (!shouldSave) {
        FrameFingerprint prevFp;
        if (!FrameDiff::loadLast(prevFp)) {
            shouldSave = true;
        } else {
            uint8_t dist = FrameDiff::distance(curFp, prevFp);
            Serial.printf("[Cam] Frame diff=%u (threshold=%u)\n", (unsigned)dist, (unsigned)cfg.diffThreshold);
            shouldSave = (dist >= cfg.diffThreshold);
        }
    }

    if (shouldSave && (PhotoQueue::wouldEvict(jpgLen) || PhotoQueue::isNearFull(jpgLen)) && PhotoQueue::count() > 0) {
        storagePressureOut = true;
        // If LittleFS would have to evict older photos, copy the new JPEG into PSRAM, shut down
        // camera DMA first (prevents DRAM/brownout spikes during BT TX), flush via BT, then save.
        if (PhotoQueue::wouldEvict(jpgLen)) {
            uint8_t* heldBuf = static_cast<uint8_t*>(ps_malloc(jpgLen));
            if (!heldBuf) heldBuf = static_cast<uint8_t*>(malloc(jpgLen));
            if (heldBuf) {
                memcpy(heldBuf, jpgData, jpgLen);
                TimerCAM.Camera.free();
                TimerCAM.Camera.deinit();

                tryFlushStorageBeforeSave(cfg, batMv, isRtcWake, btAttemptedOut, wifiAttemptedOut, anyUploadedOut);

                uint32_t seq = ConfigStore::bumpSeq();
                String savedPath;
                if (PhotoQueue::enqueue(heldBuf, jpgLen, seq, epochUtc, savedPath)) {
                    savedOut = true;
                    if (fpOk) FrameDiff::saveLast(curFp);
                    Serial.printf("[Cam] Saved %s after pre-eviction flush (queued=%u, free=%u KB)\n",
                                  savedPath.c_str(), (unsigned)PhotoQueue::count(),
                                  (unsigned)(PhotoQueue::freeBytes() / 1024));
                } else {
                    Serial.println("[Cam] Queue enqueue failed after flush");
                }
                free(heldBuf);
                return true;
            }
        }
    }

    if (shouldSave) {
        uint32_t seq = ConfigStore::bumpSeq();
        String savedPath;
        if (PhotoQueue::enqueue(jpgData, jpgLen, seq, epochUtc, savedPath)) {
            savedOut = true;
            if (fpOk) FrameDiff::saveLast(curFp);
            Serial.printf("[Cam] Saved %s (queued=%u, free=%u KB)\n",
                          savedPath.c_str(), (unsigned)PhotoQueue::count(),
                          (unsigned)(PhotoQueue::freeBytes() / 1024));
        } else {
            Serial.println("[Cam] Queue enqueue failed");
        }
    } else {
        Serial.println("[Cam] Static scene skipped to save Flash");
    }

    TimerCAM.Camera.free();
    TimerCAM.Camera.deinit();
    return true;
}

}  // namespace

void setup() {
    // 1. Latch POWER_HOLD_PIN (GPIO33) HIGH immediately and initialize BM8563 RTC.
    TimerCAM.begin(true);
    esp_ota_mark_app_valid_cancel_rollback();

    const esp_sleep_wakeup_cause_t wakeCause = esp_sleep_get_wakeup_cause();
    const bool rtcIrq = TimerCAM.Rtc.getIRQstatus();
    const bool isRtcWake = rtcIrq || (wakeCause == ESP_SLEEP_WAKEUP_TIMER);
    TimerCAM.Rtc.clearIRQ();
    TimerCAM.Rtc.disableIRQ();

    const int16_t batMv = TimerCAM.Power.getBatteryVoltage();
    const int16_t batPct = TimerCAM.Power.getBatteryLevel();
    const esp_partition_t* runningPart = esp_ota_get_running_partition();
    Serial.printf("\n[ArkMindCam] Boot fw=%s(%d) slot=%s (rtcWake=%d, rtcIrq=%d, cause=%d, bat=%dmV/%d%%)\n",
                  ARKMIND_FW_VER_NAME, ARKMIND_FW_VER_CODE,
                  runningPart ? runningPart->label : "?",
                  isRtcWake ? 1 : 0, rtcIrq ? 1 : 0, (int)wakeCause, (int)batMv, (int)batPct);

    if (!PhotoQueue::begin()) {
        Serial.println("[FS] LittleFS mount failed!");
        blinkLed(5, 100, 100);
        sleepSafely(120);
        return;
    }

    CamConfig cfg;
    ConfigStore::load(cfg);
    // BT-only OTA build always keeps Bluetooth enabled.
    cfg.btEnabled = true;

    // 2. Double-press side button enters 60s discoverable Bluetooth pairing/OTA window.
    const bool doubleBootDetected = (!isRtcWake && LittleFS.exists(kBootPendingFlag));
    if (doubleBootDetected) {
        if (LittleFS.exists(kBootPendingFlag)) LittleFS.remove(kBootPendingFlag);
        Serial.println("[ArkMindCam] Double-press detected -> opening 60s BT pairing/OTA window...");
        BtSyncReport btPair = BtSync::waitForPhoneBindingOrPull(cfg, batMv, 60000);
        Serial.printf("[BT-Pair] connected=%d newlyBound=%d mac=%s uploaded=%u rem=%u err=%s\n",
                      btPair.btConnected ? 1 : 0, btPair.newlyBound ? 1 : 0,
                      btPair.boundMac.c_str(), (unsigned)btPair.uploaded,
                      (unsigned)btPair.remaining, btPair.lastError.c_str());
        if (btPair.btConnected) {
            blinkLed(btPair.newlyBound ? 3 : 2, 130, 100, 255);
        }
        ConfigStore::load(cfg);
        sleepSafely(cfg.intervalSec);
        return;
    }

    // Mark boot in progress so pressing side Reset/Wake again while awake triggers Web Portal.
    if (!isRtcWake) {
        File flag = LittleFS.open(kBootPendingFlag, "w", true);
        if (flag) {
            flag.print("1");
            flag.close();
        }
        // Clearly visible 1-blink acknowledgment for manual wake/button press (10-bit LEDC max uint8 = 255).
        blinkLed(1, 160, 0, 255);
    }

    // 3. Low-battery guard: protect LittleFS from brownout during BT/Wi-Fi TX bursts.
    if (batMv > 1500 && batMv < kLowBatteryMv) {
        Serial.printf("[Power] Low battery (%dmV), deferring capture/sync.\n", (int)batMv);
        sleepSafely(1800);
        return;
    }

    // 4. Capture photo (manual button press forces save; scheduled RTC wake applies frame-diff dedup).
    const uint32_t epochUtc = SyncClient::readRtcEpochUtc();
    bool savedPhoto = false;
    bool storagePressure = false;
    bool btAttempted = false;
    bool wifiAttempted = false;
    bool anyUploaded = false;
    captureAndMaybeQueue(
        cfg, !isRtcWake, isRtcWake, batMv, epochUtc,
        savedPhoto, storagePressure, btAttempted, wifiAttempted, anyUploaded);

    if (savedPhoto && !cfg.ledStealth && isRtcWake) {
        blinkLed(1, 90, 0, 180);
    }

    // 5. Zero-Hotspot Bluetooth First -> Optional Wi-Fi Fallback:
    const size_t qCount = PhotoQueue::count();
    const bool isCharging = (batMv >= kUsbChargingMv);
    const bool storageNearFull = PhotoQueue::isNearFull(0) || storagePressure;
    const bool batchDue = (qCount >= cfg.syncBatchSize);
    const bool shouldTrySync =
        (qCount > 0) && (!isRtcWake || isCharging || storageNearFull || batchDue || epochUtc == 0);

    if (cfg.btEnabled && !btAttempted) {
        if (!ConfigStore::hasBoundPhoneBt(cfg)) {
            // Unbound camera: open 60s discoverable Bluetooth Server window whenever on USB, button-pressed, or storage full
            if (!isRtcWake || isCharging || storageNearFull) {
                btAttempted = true;
                BtSyncReport btBind = BtSync::waitForPhoneBindingOrPull(cfg, batMv, storageNearFull && isRtcWake ? 25000 : 60000);
                Serial.printf("[BT-Bind] connected=%d newlyBound=%d mac=%s uploaded=%u rem=%u err=%s\n",
                              btBind.btConnected ? 1 : 0, btBind.newlyBound ? 1 : 0,
                              btBind.boundMac.c_str(), (unsigned)btBind.uploaded,
                              (unsigned)btBind.remaining, btBind.lastError.c_str());
                if (btBind.btConnected) {
                    if (btBind.uploaded > 0) anyUploaded = true;
                    blinkLed(btBind.newlyBound ? 3 : 2, 130, 100, 255);
                }
            }
        } else if (shouldTrySync) {
            btAttempted = true;
            if (storageNearFull) {
                Serial.printf("[BT-Sync] Storage near full (queued=%u, free=%u KB, used=%u%%) -> auto syncing via Bluetooth\n",
                              (unsigned)qCount, (unsigned)(PhotoQueue::freeBytes() / 1024),
                              (unsigned)PhotoQueue::usedPercent());
            }
            BtSyncReport btRep = BtSync::pushToBoundPhone(cfg, batMv);
            Serial.printf("[BT-Sync] connected=%d mac=%s uploaded=%u failed=%u rem=%u err=%s\n",
                          btRep.btConnected ? 1 : 0, cfg.phoneBtMac.c_str(),
                          (unsigned)btRep.uploaded, (unsigned)btRep.failed,
                          (unsigned)btRep.remaining, btRep.lastError.c_str());
            if (btRep.uploaded > 0) {
                anyUploaded = true;
                if (!cfg.ledStealth || !isRtcWake) {
                    blinkLed(2, 130, 100, 255);
                }
            }
            // If user manually pressed the button and bound phone didn't answer, open 25s discoverable window
            // so user can re-bind a new phone or pull manually from ArkMind App.
            if (!btRep.btConnected && !isRtcWake) {
                BtSyncReport btPull = BtSync::waitForPhoneBindingOrPull(cfg, batMv, 25000);
                Serial.printf("[BT-PullFallback] connected=%d mac=%s uploaded=%u rem=%u err=%s\n",
                              btPull.btConnected ? 1 : 0, btPull.boundMac.c_str(),
                              (unsigned)btPull.uploaded, (unsigned)btPull.remaining,
                              btPull.lastError.c_str());
                if (btPull.btConnected) {
                    if (btPull.uploaded > 0) anyUploaded = true;
                    blinkLed(2, 130, 100, 255);
                }
            }
        }
    }

    // 6. Sleep until next interval.
    ConfigStore::load(cfg);
    (void)wifiAttempted;
    (void)anyUploaded;
    sleepSafely(cfg.intervalSec);
}

void loop() {
    // Unreachable: setup() always enters sleepSafely() or restarts after portal.
    delay(1000);
}
