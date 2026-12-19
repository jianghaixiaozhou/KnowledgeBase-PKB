#include "config_store.h"

#include <Preferences.h>

namespace {
constexpr const char* kPrefsNs = "arkcam";
}

String ConfigStore::chipIdHex() {
    uint64_t mac = ESP.getEfuseMac();
    char buf[16];
    snprintf(buf, sizeof(buf), "%04X%08X", (uint16_t)(mac >> 32), (uint32_t)mac);
    return String(buf);
}

String ConfigStore::btDeviceName() {
    String id = chipIdHex();
    String suffix = id.length() >= 4 ? id.substring(id.length() - 4) : id;
    return "ArkMind-Cam-" + suffix;
}

bool ConfigStore::parseBtMac(const String& macStr, uint8_t out[6]) {
    String s = macStr;
    s.trim();
    if (s.length() != 17) return false;
    unsigned int b[6] = {0};
    if (sscanf(s.c_str(), "%02x:%02x:%02x:%02x:%02x:%02x",
               &b[0], &b[1], &b[2], &b[3], &b[4], &b[5]) != 6) {
        return false;
    }
    bool nonZero = false;
    for (int i = 0; i < 6; ++i) {
        out[i] = static_cast<uint8_t>(b[i] & 0xFF);
        if (out[i] != 0) nonZero = true;
    }
    // Reject dummy Android masked MAC 02:00:00:00:00:00
    if (out[0] == 0x02 && out[1] == 0 && out[2] == 0 && out[3] == 0 && out[4] == 0 && out[5] == 0) {
        return false;
    }
    return nonZero;
}

String ConfigStore::formatBtMac(const uint8_t mac[6]) {
    char buf[20];
    snprintf(buf, sizeof(buf), "%02X:%02X:%02X:%02X:%02X:%02X",
             mac[0], mac[1], mac[2], mac[3], mac[4], mac[5]);
    return String(buf);
}

bool ConfigStore::load(CamConfig& out) {
    Preferences prefs;
    if (!prefs.begin(kPrefsNs, true)) {
        // First boot defaults
        out.wifi[0] = {"", "", true};   // Slot 0: Mobile hotspot relay
        out.wifi[1] = {"", "", false};  // Slot 1: Home Wi-Fi -> Desktop
        out.wifi[2] = {"", "", false};  // Slot 2: Office Wi-Fi -> Desktop
        out.btEnabled = true;
        out.phoneBtMac = "";
        out.desktopUrl = "";
        out.apiToken = "";
        out.relayPort = 19829;
        out.relayToken = "";
        out.intervalSec = 120;
        out.frameSize = 1;  // SXGA 1280x1024
        out.jpegQuality = 14;
        out.diffThreshold = 11;
        out.syncBatchSize = 6;
        out.ledStealth = true;
        out.nextSeq = 1;
        out.tzOffsetSec = 8 * 3600;
        return false;
    }

    out.wifi[0].ssid = prefs.getString("w0_ssid", "");
    out.wifi[0].password = prefs.getString("w0_pass", "");
    out.wifi[0].useMobileRelay = prefs.getBool("w0_rel", true);

    out.wifi[1].ssid = prefs.getString("w1_ssid", "");
    out.wifi[1].password = prefs.getString("w1_pass", "");
    out.wifi[1].useMobileRelay = false;

    out.wifi[2].ssid = prefs.getString("w2_ssid", "");
    out.wifi[2].password = prefs.getString("w2_pass", "");
    out.wifi[2].useMobileRelay = false;

    out.btEnabled = prefs.getBool("bt_en", true);
    out.phoneBtMac = prefs.getString("bt_mac", "");

    out.desktopUrl = prefs.getString("desk_url", "");
    out.apiToken = prefs.getString("api_tok", "");
    out.relayPort = prefs.getUShort("rel_port", 19829);
    out.relayToken = prefs.getString("rel_tok", "");
    out.intervalSec = prefs.getUShort("int_sec", 120);
    if (out.intervalSec < 15) out.intervalSec = 15;
    if (out.intervalSec > 3600) out.intervalSec = 3600;

    out.frameSize = prefs.getUChar("fsize", 1);
    if (out.frameSize > 2) out.frameSize = 1;

    out.jpegQuality = prefs.getUChar("jqual", 14);
    if (out.jpegQuality < 8) out.jpegQuality = 8;
    if (out.jpegQuality > 35) out.jpegQuality = 35;

    out.diffThreshold = prefs.getUChar("diff_th", 11);
    out.syncBatchSize = prefs.getUChar("sync_n", 6);
    if (out.syncBatchSize < 1) out.syncBatchSize = 1;

    out.ledStealth = prefs.getBool("stealth", true);
    out.nextSeq = prefs.getUInt("seq", 1);
    out.tzOffsetSec = prefs.getInt("tz_off", 8 * 3600);

    prefs.end();
    return true;
}

bool ConfigStore::save(const CamConfig& cfg) {
    Preferences prefs;
    if (!prefs.begin(kPrefsNs, false)) {
        return false;
    }

    prefs.putString("w0_ssid", cfg.wifi[0].ssid);
    prefs.putString("w0_pass", cfg.wifi[0].password);
    prefs.putBool("w0_rel", cfg.wifi[0].useMobileRelay);

    prefs.putString("w1_ssid", cfg.wifi[1].ssid);
    prefs.putString("w1_pass", cfg.wifi[1].password);
    prefs.putBool("w1_rel", cfg.wifi[1].useMobileRelay);

    prefs.putString("w2_ssid", cfg.wifi[2].ssid);
    prefs.putString("w2_pass", cfg.wifi[2].password);
    prefs.putBool("w2_rel", cfg.wifi[2].useMobileRelay);

    prefs.putBool("bt_en", cfg.btEnabled);
    prefs.putString("bt_mac", cfg.phoneBtMac);

    prefs.putString("desk_url", cfg.desktopUrl);
    prefs.putString("api_tok", cfg.apiToken);
    prefs.putUShort("rel_port", cfg.relayPort);
    prefs.putString("rel_tok", cfg.relayToken);
    prefs.putUShort("int_sec", cfg.intervalSec);
    prefs.putUChar("fsize", cfg.frameSize);
    prefs.putUChar("jqual", cfg.jpegQuality);
    prefs.putUChar("diff_th", cfg.diffThreshold);
    prefs.putUChar("sync_n", cfg.syncBatchSize);
    prefs.putBool("stealth", cfg.ledStealth);
    prefs.putUInt("seq", cfg.nextSeq);
    prefs.putInt("tz_off", cfg.tzOffsetSec);

    prefs.end();
    return true;
}

uint32_t ConfigStore::bumpSeq() {
    Preferences prefs;
    if (!prefs.begin(kPrefsNs, false)) return 1;
    uint32_t seq = prefs.getUInt("seq", 1);
    prefs.putUInt("seq", seq + 1);
    prefs.end();
    return seq;
}

bool ConfigStore::savePhoneBtMac(const String& macStr) {
    Preferences prefs;
    if (!prefs.begin(kPrefsNs, false)) return false;
    String clean = macStr;
    clean.trim();
    prefs.putString("bt_mac", clean);
    prefs.end();
    return true;
}

bool ConfigStore::hasBoundPhoneBt(const CamConfig& cfg) {
    uint8_t dummy[6];
    return cfg.btEnabled && parseBtMac(cfg.phoneBtMac, dummy);
}

bool ConfigStore::hasAnyWifi(const CamConfig& cfg) {
    for (int i = 0; i < 3; ++i) {
        if (cfg.wifi[i].ssid.length() > 0) return true;
    }
    return false;
}
