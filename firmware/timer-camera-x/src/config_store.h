#pragma once

#include <Arduino.h>

struct WifiSlot {
    String ssid;
    String password;
    // true = Mobile Hotspot Relay (upload to http://<WiFi.gatewayIP()>:relayPort/vision/upload)
    // false = Home/Office LAN (upload directly to desktopUrl /api/v1/projects/current/sources/upload)
    bool useMobileRelay;
};

struct CamConfig {
    WifiSlot wifi[3];
    String desktopUrl;      // e.g. http://192.168.1.100:19828
    String apiToken;        // ArkMind Desktop Bearer token (optional for relay if relayToken empty)
    uint16_t relayPort;     // Default 19829 (ArkMind Android VisionRelayService)
    String relayToken;      // Optional shared secret for Android relay
    uint16_t intervalSec;   // Default 120s (2 min)
    uint8_t frameSize;      // 0=XGA(1024x768), 1=SXGA(1280x1024), 2=UXGA(1600x1200)
    uint8_t jpegQuality;    // 10-30 (lower = higher quality; default 14)
    uint8_t diffThreshold;  // 0-100 mean luma delta threshold (default 11; 0 disables dedup)
    uint8_t syncBatchSize;  // Attempt Wi-Fi sync when queued >= N (default 12)
    bool ledStealth;        // true = keep LED off during scheduled captures
    uint32_t nextSeq;       // Monotonic photo sequence counter
    int32_t tzOffsetSec;    // Default +28800 (UTC+8)
};

class ConfigStore {
   public:
    static bool load(CamConfig& out);
    static bool save(const CamConfig& cfg);
    static uint32_t bumpSeq();
    static bool hasAnyWifi(const CamConfig& cfg);
    static String chipIdHex();
};
