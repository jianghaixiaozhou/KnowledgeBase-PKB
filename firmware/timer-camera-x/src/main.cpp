#include <Arduino.h>
#include <LittleFS.h>
#include <M5TimerCAM.h>
#include <esp_sleep.h>

#include "config_store.h"
#include "frame_diff.h"
#include "photo_queue.h"
#include "sync_client.h"
#include "web_portal.h"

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

bool captureAndMaybeQueue(const CamConfig& cfg, bool forceSave, uint32_t epochUtc, bool& savedOut) {
    savedOut = false;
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

    const bool isRtcWake = TimerCAM.Rtc.getIRQstatus();
    TimerCAM.Rtc.clearIRQ();
    TimerCAM.Rtc.disableIRQ();

    const int16_t batMv = TimerCAM.Power.getBatteryVoltage();
    const int16_t batPct = TimerCAM.Power.getBatteryLevel();
    Serial.printf("\n[ArkMindCam] Boot (rtcWake=%d, bat=%dmV/%d%%)\n",
                  isRtcWake ? 1 : 0, (int)batMv, (int)batPct);

    if (!PhotoQueue::begin()) {
        Serial.println("[FS] LittleFS mount failed!");
        blinkLed(5, 100, 100);
        sleepSafely(120);
        return;
    }

    CamConfig cfg;
    ConfigStore::load(cfg);

    // 2. Enter Captive Portal if unconfigured OR if user double-pressed the side button.
    const bool doubleBootDetected = (!isRtcWake && LittleFS.exists(kBootPendingFlag));
    if (!ConfigStore::hasAnyWifi(cfg) || doubleBootDetected) {
        if (LittleFS.exists(kBootPendingFlag)) LittleFS.remove(kBootPendingFlag);
        Serial.println("[ArkMindCam] Entering Web Config Portal (ArkMind-Cam-Setup)...");
        WebPortal::runBlocking(cfg);
        ESP.restart();
        return;
    }

    // Mark boot in progress so pressing side Reset/Wake again while awake triggers Web Portal.
    if (!isRtcWake) {
        File flag = LittleFS.open(kBootPendingFlag, "w");
        if (flag) {
            flag.print("1");
            flag.close();
        }
        // Subtle 1-blink acknowledgment for manual wake/button press.
        blinkLed(1, 60, 0, 50);
    }

    // 3. Low-battery guard: protect LittleFS from brownout during Wi-Fi TX bursts.
    if (batMv > 1500 && batMv < kLowBatteryMv) {
        Serial.printf("[Power] Low battery (%dmV), deferring capture/sync.\n", (int)batMv);
        sleepSafely(1800);
        return;
    }

    // 4. Capture photo (manual button press forces save; scheduled RTC wake applies frame-diff dedup).
    const uint32_t epochUtc = SyncClient::readRtcEpochUtc();
    bool savedPhoto = false;
    captureAndMaybeQueue(cfg, !isRtcWake, epochUtc, savedPhoto);

    if (savedPhoto && (!cfg.ledStealth || !isRtcWake)) {
        blinkLed(1, 45, 0, 45);
    }

    // 5. Smart Wi-Fi sync trigger:
    //    - Always on manual button press (user just opened phone hotspot & tapped button!)
    //    - Always while charging on USB (batMv >= 4210mV)
    //    - Whenever queued photos reach syncBatchSize (default 12)
    //    - On first unsynced boot with >= 1 photo so RTC gets calibrated quickly
    const size_t qCount = PhotoQueue::count();
    const bool isCharging = (batMv >= kUsbChargingMv);
    const bool shouldTrySync =
        (qCount > 0) &&
        (!isRtcWake || isCharging || qCount >= cfg.syncBatchSize || epochUtc == 0);

    if (shouldTrySync) {
        SyncReport rep = SyncClient::syncQueue(cfg, batMv);
        Serial.printf("[Sync] done: wifi=%d ssid=%s relay=%d uploaded=%u failed=%u rem=%u err=%s\n",
                      rep.wifiConnected ? 1 : 0, rep.connectedSsid.c_str(), rep.usedRelay ? 1 : 0,
                      (unsigned)rep.uploaded, (unsigned)rep.failed, (unsigned)rep.remaining,
                      rep.lastError.c_str());
        if (rep.uploaded > 0 && (!cfg.ledStealth || !isRtcWake)) {
            blinkLed(2, 55, 65, 70);
        }
    }

    // 6. Sleep until next interval.
    sleepSafely(cfg.intervalSec);
}

void loop() {
    // Unreachable: setup() always enters sleepSafely() or restarts after portal.
    delay(1000);
}
