# ArkMind 随身视觉采集器固件（M5Stack Timer Camera X）

为 **M5Stack Timer Camera X**（ESP32 + OV3660 3MP + 8MB PSRAM + 140mAh + BM8563 RTC）定制的低功耗无线视觉采集固件，支持：

- **2µA 极低功耗休眠**：调用 BM8563 独立硬件时钟定时唤醒（兼容电池真断电休眠与 USB 5V 充电唤醒）。
- **片上缩略图帧差去重**：使用 ESP32 内置 1/8 缩放 JPEG 解码提取 16×12 亮度指纹（持久化于 LittleFS），静止画面不占存储。
- **2.1MB LittleFS 环形离线队列**：无网时自动暂存 ~35–55 张去重照片，满容量自动淘汰最旧帧，永不报错卡死。
- **双通道无线自动同步**：
  1. **手机热点中转（外出主力）**：连接手机 2.4GHz 个人热点后，自动往网关 `http://<gatewayIP>:19829/vision/upload` 推图给 **ArkMind 手机端**，再由手机端通过 Tailscale / 局域网自动转发到电脑端；
  2. **家里 / 公司 Wi-Fi 直连电脑**：直接以 `multipart/form-data` 推送到 ArkMind 桌面端 `/api/v1/projects/current/sources/upload`（`subdir=vision/YYYY-MM-DD`, `trigger_ingest=false`, 带 `Idempotency-Key` 幂等键）。
- **免重刷网页配网**：首次开机或连按两次机身侧键自动开启热点 `ArkMind-Cam-Setup`（`http://192.168.4.1`），支持实时测试抓拍预览与参数修改。

## 烧录步骤（Windows）

1. 用支持数据传输的 Type-C 线把 M5Stack Timer Camera X 连接到电脑（如设备管理器未出现 COM 口，安装 CH9102 / CP2104 串口驱动）。
2. 在本目录执行一键编译烧录脚本：

```powershell
.\flash.ps1
```

可选参数：
- 仅编译检查：`.\flash.ps1 -BuildOnly`
- 指定串口并打开日志：`.\flash.ps1 -Port COM5 -Monitor`

## 日常使用方式

- **首次配网**：烧录后自动放出热点 `ArkMind-Cam-Setup`，手机连上访问 `http://192.168.4.1`，填入你的 **手机 2.4GHz 热点**（以及可选的家里 Wi-Fi、电脑 ArkMind 地址与 API Token）并保存。
- **外出佩戴**：挂胸前自动每 2 分钟唤醒拍一张（仅保存明显变化的新画面），低调模式关闭正面蓝灯。
- **手动补拍 / 触发热点倒图**：
  - 看到重要白板/书页，按一下机身侧键 → 强制保存当前画面；
  - 想把照片倒进手机：打开手机 2.4GHz 热点 → 打开 ArkMind 手机端「开启相机接收」→ 按一下机身侧键 → 十几秒内全部传完并自动清空机身队列（同时自动校准硬件 RTC 时钟）。
- **重新进入配网**：按一下机身侧键唤醒后，在 3 秒内再按一次侧键，即可重新进入 `ArkMind-Cam-Setup` 网页配网。
