#pragma once

#include <Arduino.h>
#include "config_store.h"

struct SyncReport {
    bool wifiConnected;
    String connectedSsid;
    bool usedRelay;
    size_t uploaded;
    size_t failed;
    size_t remaining;
    String lastError;
};

class SyncClient {
   public:
    // Pure epoch helpers (UTC seconds <-> YYYY-MM-DD / BM8563 rtc_datetime_t)
    static uint32_t readRtcEpochUtc();
    static bool writeRtcEpochUtc(uint32_t epochUtc);
    static String formatLocalDay(uint32_t epochUtc, int32_t tzOffsetSec);
    static String buildPhotoFilename(uint32_t seq, uint32_t epochUtc, int32_t tzOffsetSec);

    // Scan for known SSIDs, connect to the first reachable slot, and flush queued photos.
    static SyncReport syncQueue(const CamConfig& cfg, int16_t batteryMv);
};
