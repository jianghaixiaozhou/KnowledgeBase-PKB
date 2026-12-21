#pragma once

#include <Arduino.h>

class SyncClient {
   public:
    // Pure epoch helpers (UTC seconds <-> YYYY-MM-DD / BM8563 rtc_datetime_t)
    static uint32_t readRtcEpochUtc();
    static bool writeRtcEpochUtc(uint32_t epochUtc);
    static String formatLocalDay(uint32_t epochUtc, int32_t tzOffsetSec);
    static String buildPhotoFilename(uint32_t seq, uint32_t epochUtc, int32_t tzOffsetSec);
};
