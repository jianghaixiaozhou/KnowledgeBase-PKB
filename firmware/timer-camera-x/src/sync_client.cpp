#include "sync_client.h"

#include <M5TimerCAM.h>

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

bool isValidEpoch(uint32_t epochUtc) {
    return epochUtc >= 1704067200UL && epochUtc <= 4102444800UL;  // 2024..2100
}

}  // namespace

uint32_t SyncClient::readRtcEpochUtc() {
    rtc_datetime_t dt;
    if (!TimerCAM.Rtc.getDateTime(&dt)) {
        return 0;
    }
    if (dt.date.year < 2024 || dt.date.year > 2099 ||
        dt.date.month < 1 || dt.date.month > 12 ||
        dt.date.date < 1 || dt.date.date > 31) {
        return 0;
    }
    int64_t days = daysFromCivil(dt.date.year, (unsigned)dt.date.month, (unsigned)dt.date.date);
    int64_t sec = days * 86400LL + dt.time.hours * 3600LL + dt.time.minutes * 60LL + dt.time.seconds;
    if (sec <= 0 || !isValidEpoch((uint32_t)sec)) return 0;
    return (uint32_t)sec;
}

bool SyncClient::writeRtcEpochUtc(uint32_t epochUtc) {
    if (!isValidEpoch(epochUtc)) return false;
    int64_t days = (int64_t)epochUtc / 86400LL;
    uint32_t rem = (uint32_t)((int64_t)epochUtc % 86400LL);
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
