#include "sync_client.h"

#include <HTTPClient.h>
#include <LittleFS.h>
#include <M5TimerCAM.h>
#include <WiFi.h>
#include <WiFiClient.h>
#include "photo_queue.h"

namespace {

// Howard Hinnant's civil-date <-> days-since-1970-01-01 algorithms (timezone-independent).
int64_t daysFromCivil(int y, unsigned m, unsigned d) {
    y -= m <= 2;
    const int era = (y >= 0 ? y : y - 399) / 400;
    const unsigned yoe = static_cast<unsigned>(y - era * 400);
    const unsigned doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
    const unsigned doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    return era * 146097LL + static_cast<int64_t>(doe) - 719468LL;
}

void civilFromDays(int64_t z, int& y, unsigned& m, unsigned& d) {
    z += 719468LL;
    const int era = static_cast<int>((z >= 0 ? z : z - 146096LL) / 146097LL);
    const unsigned doe = static_cast<unsigned>(z - era * 146097LL);
    const unsigned yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    y = static_cast<int>(yoe) + era * 400;
    const unsigned doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    const unsigned mp = (5 * doy + 2) / 153;
    d = doy - (153 * mp + 2) / 5 + 1;
    m = mp + (mp < 10 ? 3 : -9);
    y += (m <= 2);
}

bool parseHttpDateHeader(const String& dateHdr, uint32_t& epochOut) {
    // Example: "Wed, 16 Dec 2026 05:32:00 GMT"
    if (dateHdr.length() < 25) return false;
    int day = 0, year = 0, hh = 0, mm = 0, ss = 0;
    char monStr[8] = {0};
    int comma = dateHdr.indexOf(',');
    const char* s = (comma >= 0) ? (dateHdr.c_str() + comma + 1) : dateHdr.c_str();
    if (sscanf(s, " %d %3s %d %d:%d:%d", &day, monStr, &year, &hh, &mm, &ss) != 6) {
        return false;
    }
    static const char* kMonths[12] = {"Jan", "Feb", "Mar", "Apr", "May", "Jun",
                                      "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
    int month = 0;
    for (int i = 0; i < 12; ++i) {
        if (strncasecmp(monStr, kMonths[i], 3) == 0) {
            month = i + 1;
            break;
        }
    }
    if (month == 0 || year < 2024 || year > 2099) return false;
    int64_t days = daysFromCivil(year, (unsigned)month, (unsigned)day);
    int64_t sec = days * 86400LL + hh * 3600LL + mm * 60LL + ss;
    if (sec <= 1700000000LL) return false;
    epochOut = (uint32_t)sec;
    return true;
}

bool isValidEpoch(uint32_t epochUtc) {
    return epochUtc >= 1704067200UL && epochUtc <= 4102444800UL;  // 2024..2100
}

bool uploadToMobileRelay(
    const CamConfig& cfg,
    const QueuedPhoto& item,
    const uint8_t* jpgData,
    int16_t batteryMv,
    String& errOut,
    uint32_t& serverEpochOut) {
    IPAddress gw = WiFi.gatewayIP();
    if (gw[0] == 0) {
        errOut = "Mobile hotspot gateway IP unavailable";
        return false;
    }

    String url = "http://" + gw.toString() + ":" + String(cfg.relayPort) + "/vision/upload";
    String niceName = SyncClient::buildPhotoFilename(item.seq, item.epochSec, cfg.tzOffsetSec);
    String idemKey = "timercam-" + ConfigStore::chipIdHex() + "-" + String(item.seq);

    WiFiClient client;
    HTTPClient http;
    http.setTimeout(15000);
    const char* collectHeaders[] = {"X-ArkMind-Epoch", "Date"};
    http.collectHeaders(collectHeaders, 2);

    if (!http.begin(client, url)) {
        errOut = "HTTP begin failed: " + url;
        return false;
    }

    http.addHeader("Content-Type", "image/jpeg");
    http.addHeader("X-ArkMind-Filename", niceName);
    http.addHeader("X-ArkMind-Captured-At", String(item.epochSec));
    http.addHeader("X-ArkMind-Idempotency-Key", idemKey);
    http.addHeader("X-ArkMind-Battery-Mv", String(batteryMv));
    http.addHeader("X-ArkMind-Battery-Pct", String((int)TimerCAM.Power.getBatteryLevel()));
    http.addHeader("X-ArkMind-Charging", String(batteryMv >= 4205 ? 1 : 0));
    http.addHeader("X-ArkMind-Fs-Used", String((unsigned)PhotoQueue::usedBytes()));
    http.addHeader("X-ArkMind-Fs-Total", String((unsigned)PhotoQueue::totalBytes()));
    http.addHeader("X-ArkMind-Cam-Queued", String((unsigned)(PhotoQueue::count() > 0 ? PhotoQueue::count() - 1 : 0)));
    http.addHeader("X-ArkMind-Total-Captured", String((unsigned)(cfg.nextSeq > 1 ? cfg.nextSeq - 1 : item.seq)));
    http.addHeader("X-ArkMind-Interval-Sec", String((unsigned)cfg.intervalSec));
    http.addHeader("X-ArkMind-Batch-Size", String((unsigned)cfg.syncBatchSize));
    http.addHeader("X-ArkMind-Device-Name", ConfigStore::btDeviceName());
    if (cfg.relayToken.length() > 0) {
        http.addHeader("Authorization", "Bearer " + cfg.relayToken);
    }

    int code = http.POST(const_cast<uint8_t*>(jpgData), item.sizeBytes);
    if (code > 0) {
        String ep = http.header("X-ArkMind-Epoch");
        if (ep.length() > 0) {
            uint32_t parsed = (uint32_t)strtoul(ep.c_str(), nullptr, 10);
            if (isValidEpoch(parsed)) serverEpochOut = parsed;
        }
        if (serverEpochOut == 0) {
            String dh = http.header("Date");
            parseHttpDateHeader(dh, serverEpochOut);
        }
    }

    if (code == 200 || code == 201 || code == 409) {
        http.end();
        return true;
    }
    errOut = "Relay HTTP " + String(code) + (code > 0 ? (" " + http.getString().substring(0, 80)) : "");
    http.end();
    return false;
}

bool uploadDirectToDesktop(
    const CamConfig& cfg,
    const QueuedPhoto& item,
    const uint8_t* jpgData,
    uint32_t fallbackEpochUtc,
    String& errOut,
    uint32_t& serverEpochOut) {
    if (cfg.desktopUrl.length() == 0) {
        errOut = "Desktop URL not configured";
        return false;
    }

    String base = cfg.desktopUrl;
    while (base.endsWith("/")) base.remove(base.length() - 1);
    String url = base + "/api/v1/projects/current/sources/upload";

    uint32_t effEpoch = isValidEpoch(item.epochSec) ? item.epochSec : fallbackEpochUtc;
    String day = isValidEpoch(effEpoch) ? SyncClient::formatLocalDay(effEpoch, cfg.tzOffsetSec) : "unsynced";
    String subdir = "vision/" + day;
    String niceName = SyncClient::buildPhotoFilename(item.seq, effEpoch, cfg.tzOffsetSec);
    String idemKey = "timercam-" + ConfigStore::chipIdHex() + "-" + String(item.seq);

    const String boundary = "----ArkMindTimerCamBoundary7429";
    String head;
    head.reserve(512);
    head += "--" + boundary + "\r\n";
    head += "Content-Disposition: form-data; name=\"subdir\"\r\n\r\n" + subdir + "\r\n";
    head += "--" + boundary + "\r\n";
    head += "Content-Disposition: form-data; name=\"overwrite\"\r\n\r\ntrue\r\n";
    head += "--" + boundary + "\r\n";
    head += "Content-Disposition: form-data; name=\"trigger_ingest\"\r\n\r\nfalse\r\n";
    head += "--" + boundary + "\r\n";
    head += "Content-Disposition: form-data; name=\"file\"; filename=\"" + niceName + "\"\r\n";
    head += "Content-Type: image/jpeg\r\n\r\n";

    const String tail = "\r\n--" + boundary + "--\r\n";
    const size_t totalLen = head.length() + item.sizeBytes + tail.length();

    // Allocate contiguous multipart payload in PSRAM (8MB available on Timer Camera X)
    uint8_t* payload = static_cast<uint8_t*>(ps_malloc(totalLen));
    if (!payload) {
        payload = static_cast<uint8_t*>(malloc(totalLen));
    }
    if (!payload) {
        errOut = "OOM allocating multipart buffer";
        return false;
    }

    memcpy(payload, head.c_str(), head.length());
    memcpy(payload + head.length(), jpgData, item.sizeBytes);
    memcpy(payload + head.length() + item.sizeBytes, tail.c_str(), tail.length());

    WiFiClient client;
    HTTPClient http;
    http.setTimeout(15000);
    const char* collectHeaders[] = {"Date"};
    http.collectHeaders(collectHeaders, 1);

    if (!http.begin(client, url)) {
        free(payload);
        errOut = "HTTP begin failed: " + url;
        return false;
    }

    http.addHeader("Content-Type", "multipart/form-data; boundary=" + boundary);
    http.addHeader("Idempotency-Key", idemKey);
    if (cfg.apiToken.length() > 0) {
        http.addHeader("Authorization", "Bearer " + cfg.apiToken);
    }

    int code = http.POST(payload, totalLen);
    free(payload);

    if (code > 0) {
        String dh = http.header("Date");
        parseHttpDateHeader(dh, serverEpochOut);
    }

    if (code == 200 || code == 201 || code == 409) {
        http.end();
        return true;
    }
    errOut = "Desktop HTTP " + String(code) + (code > 0 ? (" " + http.getString().substring(0, 80)) : "");
    http.end();
    return false;
}

}  // namespace

uint32_t SyncClient::readRtcEpochUtc() {
    rtc_datetime_t dt = TimerCAM.Rtc.getDateTime();
    if (dt.date.year < 2024 || dt.date.year > 2099 || dt.date.month < 1 || dt.date.month > 12 ||
        dt.date.date < 1 || dt.date.date > 31) {
        return 0;
    }
    int64_t days = daysFromCivil(dt.date.year, (unsigned)dt.date.month, (unsigned)dt.date.date);
    int64_t sec = days * 86400LL + dt.time.hours * 3600LL + dt.time.minutes * 60LL + dt.time.seconds;
    return isValidEpoch((uint32_t)sec) ? (uint32_t)sec : 0;
}

bool SyncClient::writeRtcEpochUtc(uint32_t epochUtc) {
    if (!isValidEpoch(epochUtc)) return false;
    int64_t days = epochUtc / 86400UL;
    uint32_t rem = epochUtc % 86400UL;
    int y = 0;
    unsigned m = 0, d = 0;
    civilFromDays(days, y, m, d);

    rtc_datetime_t dt;
    dt.date.year = (int16_t)y;
    dt.date.month = (int8_t)m;
    dt.date.date = (int8_t)d;
    dt.date.weekDay = (int8_t)((days + 4) % 7);
    dt.time.hours = (int8_t)(rem / 3600UL);
    dt.time.minutes = (int8_t)((rem % 3600UL) / 60UL);
    dt.time.seconds = (int8_t)(rem % 60UL);
    TimerCAM.Rtc.setDateTime(dt);
    return true;
}

String SyncClient::formatLocalDay(uint32_t epochUtc, int32_t tzOffsetSec) {
    int64_t localSec = (int64_t)epochUtc + (int64_t)tzOffsetSec;
    int64_t days = localSec / 86400LL;
    int y = 0;
    unsigned m = 0, d = 0;
    civilFromDays(days, y, m, d);
    char buf[16];
    snprintf(buf, sizeof(buf), "%04d-%02u-%02u", y, m, d);
    return String(buf);
}

String SyncClient::buildPhotoFilename(uint32_t seq, uint32_t epochUtc, int32_t tzOffsetSec) {
    char buf[48];
    if (isValidEpoch(epochUtc)) {
        int64_t localSec = (int64_t)epochUtc + (int64_t)tzOffsetSec;
        int64_t days = localSec / 86400LL;
        uint32_t rem = (uint32_t)(localSec % 86400LL);
        int y = 0;
        unsigned m = 0, d = 0;
        civilFromDays(days, y, m, d);
        unsigned hh = rem / 3600U;
        unsigned mm = (rem % 3600U) / 60U;
        unsigned ss = rem % 60U;
        snprintf(buf, sizeof(buf), "cam_%04d%02u%02u_%02u%02u%02u_%06lu.jpg",
                 y, m, d, hh, mm, ss, (unsigned long)seq);
    } else {
        snprintf(buf, sizeof(buf), "cam_unsynced_%06lu.jpg", (unsigned long)seq);
    }
    return String(buf);
}

SyncReport SyncClient::syncQueue(const CamConfig& cfg, int16_t batteryMv) {
    SyncReport rep{false, "", false, 0, 0, 0, ""};
    auto items = PhotoQueue::list();
    rep.remaining = items.size();
    if (items.empty() || !ConfigStore::hasAnyWifi(cfg)) {
        return rep;
    }

    WiFi.mode(WIFI_STA);
    WiFi.disconnect(true, false);
    delay(60);

    // Fast scan (~1.5s) so we never waste 10s trying unreachable SSIDs on battery.
    int foundCount = WiFi.scanNetworks(false, false, false, 120);
    int matchedSlot = -1;
    if (foundCount > 0) {
        for (int s = 0; s < 3 && matchedSlot < 0; ++s) {
            if (cfg.wifi[s].ssid.length() == 0) continue;
            for (int i = 0; i < foundCount; ++i) {
                if (WiFi.SSID(i) == cfg.wifi[s].ssid) {
                    matchedSlot = s;
                    break;
                }
            }
        }
    }
    WiFi.scanDelete();

    if (matchedSlot < 0) {
        WiFi.mode(WIFI_OFF);
        rep.lastError = "No configured Wi-Fi in range";
        return rep;
    }

    const WifiSlot& slot = cfg.wifi[matchedSlot];
    Serial.printf("[Sync] Connecting to '%s' (relay=%d)...\n", slot.ssid.c_str(), slot.useMobileRelay ? 1 : 0);
    WiFi.begin(slot.ssid.c_str(), slot.password.c_str());

    uint32_t startMs = millis();
    while (WiFi.status() != WL_CONNECTED && millis() - startMs < 9000) {
        delay(150);
    }
    if (WiFi.status() != WL_CONNECTED) {
        WiFi.disconnect(true, true);
        WiFi.mode(WIFI_OFF);
        rep.lastError = "Wi-Fi connect timeout: " + slot.ssid;
        return rep;
    }

    rep.wifiConnected = true;
    rep.connectedSsid = slot.ssid;
    rep.usedRelay = slot.useMobileRelay;

    uint32_t currentRtc = readRtcEpochUtc();
    bool rtcUpdated = false;

    for (const auto& item : items) {
        File f = LittleFS.open(item.path, "r");
        if (!f) continue;
        size_t sz = f.size();
        if (sz == 0) {
            f.close();
            PhotoQueue::remove(item.path);
            continue;
        }
        uint8_t* buf = static_cast<uint8_t*>(ps_malloc(sz));
        if (!buf) buf = static_cast<uint8_t*>(malloc(sz));
        if (!buf) {
            f.close();
            rep.failed++;
            rep.lastError = "OOM reading queued JPEG";
            break;
        }
        size_t readN = f.read(buf, sz);
        f.close();
        if (readN != sz) {
            free(buf);
            rep.failed++;
            continue;
        }

        String err;
        uint32_t serverEpoch = 0;
        bool ok = slot.useMobileRelay
                      ? uploadToMobileRelay(cfg, item, buf, batteryMv, err, serverEpoch)
                      : uploadDirectToDesktop(cfg, item, buf, currentRtc, err, serverEpoch);
        free(buf);

        if (serverEpoch > 0 && !rtcUpdated) {
            writeRtcEpochUtc(serverEpoch);
            currentRtc = serverEpoch;
            rtcUpdated = true;
            Serial.printf("[Sync] BM8563 RTC synced to epoch %lu\n", (unsigned long)serverEpoch);
        }

        if (ok) {
            PhotoQueue::remove(item.path);
            rep.uploaded++;
            Serial.printf("[Sync] Uploaded & purged %s\n", item.filename.c_str());
        } else {
            rep.failed++;
            rep.lastError = err;
            Serial.printf("[Sync] Upload failed (%s): %s\n", item.filename.c_str(), err.c_str());
            // Stop batch on network failure so we don't drain battery retrying offline server.
            break;
        }
    }

    rep.remaining = PhotoQueue::count();
    WiFi.disconnect(true, true);
    WiFi.mode(WIFI_OFF);
    return rep;
}
