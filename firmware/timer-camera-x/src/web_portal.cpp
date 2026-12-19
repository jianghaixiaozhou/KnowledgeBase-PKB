#include "web_portal.h"

#include <DNSServer.h>
#include <M5TimerCAM.h>
#include <WebServer.h>
#include <WiFi.h>
#include "photo_queue.h"
#include "sync_client.h"

namespace {

String htmlEscape(const String& s) {
    String out;
    out.reserve(s.length() + 16);
    for (size_t i = 0; i < s.length(); ++i) {
        char c = s[i];
        if (c == '&') out += "&amp;";
        else if (c == '<') out += "&lt;";
        else if (c == '>') out += "&gt;";
        else if (c == '"') out += "&quot;";
        else out += c;
    }
    return out;
}

String renderPage(const CamConfig& cfg, const String& notice) {
    int16_t batMv = TimerCAM.Power.getBatteryVoltage();
    int16_t batPct = TimerCAM.Power.getBatteryLevel();
    size_t qCount = PhotoQueue::count();
    size_t freeKb = PhotoQueue::freeBytes() / 1024;
    size_t totalKb = PhotoQueue::totalBytes() / 1024;

    String html;
    html.reserve(4096);
    html += "<!DOCTYPE html><html lang='zh-CN'><head><meta charset='utf-8'>";
    html += "<meta name='viewport' content='width=device-width,initial-scale=1'>";
    html += "<title>ArkMind 随身相机配置</title>";
    html += "<style>body{font-family:-apple-system,sans-serif;max-width:520px;margin:0 auto;padding:16px;background:#f7f8fa;color:#111}";
    html += ".card{background:#fff;border-radius:12px;padding:14px;margin-bottom:14px;box-shadow:0 1px 4px rgba(0,0,0,.06)}";
    html += "h2{margin:0 0 8px;font-size:18px}h3{margin:0 0 10px;font-size:15px}label{display:block;font-size:13px;margin:8px 0 4px;color:#444}";
    html += "input,select{width:100%;box-sizing:border-box;padding:8px 10px;border:1px solid #d0d7de;border-radius:8px;font-size:14px}";
    html += ".row{display:flex;gap:8px;margin-top:10px}.btn{flex:1;padding:10px;border:none;border-radius:8px;font-size:14px;font-weight:600;cursor:pointer}";
    html += ".pri{background:#2563eb;color:#fff}.sec{background:#e5e7eb;color:#111}.note{background:#ecfdf5;border:1px solid #6ee7b7;padding:10px;border-radius:8px;margin-bottom:12px;font-size:13px}";
    html += ".meta{font-size:13px;color:#555;line-height:1.6}img{width:100%;border-radius:8px;margin-top:8px;background:#000}</style></head><body>";
    html += "<h2>ArkMind 随身视觉相机 · 配网</h2>";
    if (notice.length() > 0) {
        html += "<div class='note'>" + htmlEscape(notice) + "</div>";
    }
    html += "<div class='card'><div class='meta'>设备 ID: <b>" + ConfigStore::chipIdHex() + "</b><br>";
    html += "电池: <b>" + String(batPct) + "%</b> (" + String(batMv) + "mV) · 待传队列: <b>" + String(qCount) + "</b> 张<br>";
    html += "剩余 Flash: <b>" + String(freeKb) + " KB</b> / " + String(totalKb) + " KB</div>";
    html += "<div class='row'><a class='btn sec' style='text-align:center;text-decoration:none' href='/preview'>测试拍一张</a>";
    html += "<a class='btn sec' style='text-align:center;text-decoration:none' href='/sync'>立即同步队列</a></div></div>";

    html += "<form method='POST' action='/save'>";
    html += "<div class='card'><h3>0. 蓝牙免热点直连手机（外出首选，无需开热点）</h3>";
    html += "<div class='meta'>相机蓝牙名: <b>" + htmlEscape(ConfigStore::btDeviceName()) + "</b> · 当前绑定手机: <b>"
            + (ConfigStore::hasBoundPhoneBt(cfg) ? htmlEscape(cfg.phoneBtMac) : String("待手机端一键扫描绑定")) + "</b></div>";
    html += "<label><input type='checkbox' name='bt_en' value='1' style='width:auto;margin-right:6px'" + String(cfg.btEnabled ? " checked" : "") + ">启用蓝牙免热点自动传图（优先走蓝牙，失败再尝试下方 Wi-Fi）</label>";
    html += "<label>已绑定手机蓝牙 MAC（留空可解除绑定，重新在手机 ArkMind 一键绑定）</label><input name='bt_mac' value='" + htmlEscape(cfg.phoneBtMac) + "' placeholder='手机连接一次后自动填入'></div>";

    html += "<div class='card'><h3>1. 手机热点中转（可选备用）</h3>";
    html += "<label>手机 2.4GHz 热点名称 (SSID)</label><input name='w0_ssid' value='" + htmlEscape(cfg.wifi[0].ssid) + "' placeholder='例如 iPhone / Android 热点名'>";
    html += "<label>手机热点密码</label><input name='w0_pass' type='password' value='" + htmlEscape(cfg.wifi[0].password) + "'>";
    html += "<label>手机中转端口 (默认 19829)</label><input name='rel_port' type='number' value='" + String(cfg.relayPort) + "'>";
    html += "<label>手机中转密钥 (可选，需与手机端一致)</label><input name='rel_tok' value='" + htmlEscape(cfg.relayToken) + "'></div>";

    html += "<div class='card'><h3>2. 家里 / 公司 Wi-Fi（直连电脑 ArkMind）</h3>";
    html += "<label>Wi-Fi 1 名称 (家里)</label><input name='w1_ssid' value='" + htmlEscape(cfg.wifi[1].ssid) + "'>";
    html += "<label>Wi-Fi 1 密码</label><input name='w1_pass' type='password' value='" + htmlEscape(cfg.wifi[1].password) + "'>";
    html += "<label>Wi-Fi 2 名称 (公司，可选)</label><input name='w2_ssid' value='" + htmlEscape(cfg.wifi[2].ssid) + "'>";
    html += "<label>Wi-Fi 2 密码</label><input name='w2_pass' type='password' value='" + htmlEscape(cfg.wifi[2].password) + "'>";
    html += "<label>电脑端 ArkMind 地址</label><input name='desk_url' value='" + htmlEscape(cfg.desktopUrl) + "' placeholder='http://192.168.1.100:19828'>";
    html += "<label>电脑端 API Bearer Token</label><input name='api_tok' value='" + htmlEscape(cfg.apiToken) + "' placeholder='Settings -> API + MCP 中的 Token'></div>";

    html += "<div class='card'><h3>3. 抓拍与省电参数</h3>";
    html += "<label>自动抓拍间隔（秒，推荐 120 秒）</label><input name='int_sec' type='number' min='15' max='3600' value='" + String(cfg.intervalSec) + "'>";
    html += "<label>分辨率</label><select name='fsize'>";
    html += String("<option value='0'") + (cfg.frameSize == 0 ? " selected" : "") + ">XGA 1024x768 (存图最多 ~65张)</option>";
    html += String("<option value='1'") + (cfg.frameSize == 1 ? " selected" : "") + ">SXGA 1280x1024 (推荐 ~45张)</option>";
    html += String("<option value='2'") + (cfg.frameSize == 2 ? " selected" : "") + ">UXGA 1600x1200 (更清晰 ~30张)</option></select>";
    html += "<label>画面变化去重阈值 (0=关闭去重, 推荐 11)</label><input name='diff_th' type='number' min='0' max='100' value='" + String(cfg.diffThreshold) + "'>";
    html += "<label>累计满 N 张自动尝试联网同步</label><input name='sync_n' type='number' min='1' max='60' value='" + String(cfg.syncBatchSize) + "'>";
    html += "<label><input type='checkbox' name='stealth' value='1' style='width:auto;margin-right:6px'" + String(cfg.ledStealth ? " checked" : "") + ">低调模式（自动抓拍时关闭正面蓝灯）</label></div>";

    html += "<div class='row'><button class='btn pri' type='submit'>保存并开始自动抓拍</button></div></form></body></html>";
    return html;
}

}  // namespace

void WebPortal::runBlocking(CamConfig& cfg, uint32_t timeoutMs) {
    const String apSsid = "ArkMind-Cam-Setup";
    WiFi.mode(WIFI_AP);
    WiFi.softAP(apSsid.c_str());
    delay(150);

    IPAddress apIp = WiFi.softAPIP();
    DNSServer dns;
    dns.start(53, "*", apIp);

    WebServer server(80);
    bool shouldExit = false;
    uint32_t lastActivityMs = millis();

    auto touch = [&]() { lastActivityMs = millis(); };

    server.on("/", HTTP_GET, [&]() {
        touch();
        server.send(200, "text/html; charset=utf-8", renderPage(cfg, ""));
    });

    server.on("/preview", HTTP_GET, [&]() {
        touch();
        String page = "<!DOCTYPE html><html lang='zh-CN'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'></head><body style='font-family:sans-serif;max-width:520px;margin:0 auto;padding:16px'>";
        page += "<a href='/'>← 返回配置</a><h3>实时测试抓拍</h3><img src='/capture.jpg?t=" + String(millis()) + "' style='width:100%;border-radius:8px'></body></html>";
        server.send(200, "text/html; charset=utf-8", page);
    });

    server.on("/capture.jpg", HTTP_GET, [&]() {
        touch();
        if (!TimerCAM.Camera.begin()) {
            server.send(500, "text/plain", "Camera init failed");
            return;
        }
        TimerCAM.Camera.sensor->set_vflip(TimerCAM.Camera.sensor, 1);
        TimerCAM.Camera.sensor->set_hmirror(TimerCAM.Camera.sensor, 0);
        TimerCAM.Camera.sensor->set_framesize(TimerCAM.Camera.sensor, FRAMESIZE_XGA);
        // Warm up AE/AWB
        for (int i = 0; i < 2; ++i) {
            if (TimerCAM.Camera.get()) TimerCAM.Camera.free();
            delay(80);
        }
        if (TimerCAM.Camera.get()) {
            server.sendHeader("Cache-Control", "no-store");
            server.send_P(200, "image/jpeg", reinterpret_cast<const char*>(TimerCAM.Camera.fb->buf), TimerCAM.Camera.fb->len);
            TimerCAM.Camera.free();
        } else {
            server.send(500, "text/plain", "Capture failed");
        }
        TimerCAM.Camera.deinit();
    });

    server.on("/sync", HTTP_GET, [&]() {
        touch();
        server.send(200, "text/html; charset=utf-8", renderPage(cfg, "配置页正在尝试同步，请稍候查看待传数量..."));
        delay(200);
        // Temporarily switch to STA to flush queue, then resume AP
        SyncReport rep = SyncClient::syncQueue(cfg, TimerCAM.Power.getBatteryVoltage());
        Serial.printf("[PortalSync] connected=%d uploaded=%u failed=%u err=%s\n",
                      rep.wifiConnected ? 1 : 0, (unsigned)rep.uploaded, (unsigned)rep.failed, rep.lastError.c_str());
        WiFi.mode(WIFI_AP);
        WiFi.softAP(apSsid.c_str());
    });

    server.on("/save", HTTP_POST, [&]() {
        touch();
        cfg.wifi[0].ssid = server.arg("w0_ssid");
        cfg.wifi[0].ssid.trim();
        cfg.wifi[0].password = server.arg("w0_pass");
        cfg.wifi[0].useMobileRelay = true;

        cfg.wifi[1].ssid = server.arg("w1_ssid");
        cfg.wifi[1].ssid.trim();
        cfg.wifi[1].password = server.arg("w1_pass");
        cfg.wifi[1].useMobileRelay = false;

        cfg.wifi[2].ssid = server.arg("w2_ssid");
        cfg.wifi[2].ssid.trim();
        cfg.wifi[2].password = server.arg("w2_pass");
        cfg.wifi[2].useMobileRelay = false;

        cfg.btEnabled = server.hasArg("bt_en");
        cfg.phoneBtMac = server.arg("bt_mac");
        cfg.phoneBtMac.trim();
        cfg.phoneBtMac.toUpperCase();

        cfg.desktopUrl = server.arg("desk_url");
        cfg.desktopUrl.trim();
        cfg.apiToken = server.arg("api_tok");
        cfg.apiToken.trim();
        cfg.relayToken = server.arg("rel_tok");
        cfg.relayToken.trim();

        int rp = server.arg("rel_port").toInt();
        if (rp > 0 && rp < 65536) cfg.relayPort = (uint16_t)rp;

        int iv = server.arg("int_sec").toInt();
        if (iv >= 15 && iv <= 3600) cfg.intervalSec = (uint16_t)iv;

        int fs = server.arg("fsize").toInt();
        if (fs >= 0 && fs <= 2) cfg.frameSize = (uint8_t)fs;

        int dt = server.arg("diff_th").toInt();
        if (dt >= 0 && dt <= 100) cfg.diffThreshold = (uint8_t)dt;

        int sn = server.arg("sync_n").toInt();
        if (sn >= 1 && sn <= 60) cfg.syncBatchSize = (uint8_t)sn;

        cfg.ledStealth = server.hasArg("stealth");
        ConfigStore::save(cfg);

        server.send(200, "text/html; charset=utf-8",
                    renderPage(cfg, "配置已保存！设备将在 2 秒后重启并进入自动抓拍休眠模式。"));
        delay(1800);
        shouldExit = true;
    });

    server.onNotFound([&]() {
        server.sendHeader("Location", String("http://") + apIp.toString() + "/", true);
        server.send(302, "text/plain", "");
    });

    server.begin();
    Serial.printf("[Portal] AP '%s' started at http://%s\n", apSsid.c_str(), apIp.toString().c_str());

    uint32_t blinkMs = 0;
    bool ledOn = false;
    while (!shouldExit && (millis() - lastActivityMs < timeoutMs)) {
        dns.processNextRequest();
        server.handleClient();
        if (millis() - blinkMs > 500) {
            blinkMs = millis();
            ledOn = !ledOn;
            TimerCAM.Power.setLed(ledOn ? 64 : 0);
        }
        delay(5);
    }

    TimerCAM.Power.setLed(0);
    server.stop();
    dns.stop();
    WiFi.softAPdisconnect(true);
    WiFi.mode(WIFI_OFF);
}
