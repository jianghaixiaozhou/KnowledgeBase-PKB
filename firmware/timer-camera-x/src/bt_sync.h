#pragma once

#include <Arduino.h>
#include "config_store.h"

struct BtSyncReport {
    bool btConnected;
    bool newlyBound;
    String boundMac;
    size_t uploaded;
    size_t failed;
    size_t remaining;
    String lastError;
};

/**
 * Zero-hotspot Bluetooth Classic SPP (RFCOMM UUID 00001101-0000-1000-8000-00805F9B34FB)
 * photo uploader for M5Stack Timer Camera X <-> ArkMind Android.
 *
 * Lifecycle:
 *   1. Initial 1-tap bind (`waitForPhoneBindingOrPull`):
 *      Camera advertises SPP Server `ArkMind-Cam-XXXX`. User taps "扫描并绑定随身相机蓝牙"
 *      in ArkMind Android. Upon `HELLO ARKMIND_PHONE <epoch> <token>`, Camera records the
 *      phone's real 6-byte hardware BT MAC (`rem_bda`) in NVS, calibrates its BM8563 RTC,
 *      and flushes any queued photos immediately.
 *   2. Background zero-hotspot push (`pushToBoundPhone`):
 *      Whenever queued photos reach threshold (or on button press / USB charge), Camera
 *      wakes from 2uA sleep in SPP Master mode and pages the bound phone's BT MAC directly
 *      (works even while phone screen is off and non-discoverable, zero phone hotspot needed).
 */
class BtSync {
   public:
    static BtSyncReport pushToBoundPhone(const CamConfig& cfg, int16_t batteryMv);
    static BtSyncReport waitForPhoneBindingOrPull(CamConfig& cfg, int16_t batteryMv, uint32_t waitMs);
};
