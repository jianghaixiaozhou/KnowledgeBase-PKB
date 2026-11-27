# ArkMind（知舟）— 全链路个人知识库系统

> **全面接入 · 动态治理 · 高效消费 · 高效检索**  
> 双端同账号无感同步（自带云账号 BYOC，默认内置坚果云 / 标准 WebDAV，零服务器依赖）

## 产品定位

**ArkMind（知舟）** 将手机端日常碎片采集与电脑端本地个人知识库深度融合为同一套系列软件：

1. **全面接入（手机端 ArkMind Mobile + 桌面端 ArkMind Desktop）**
   - **Android 手机端**：零入侵通知栏采集（微信 / QQ / 云上协同 / 荣耀运动健康）、日常小计拍照识图、三餐饮食记录、天气与硬件计步、端侧 LLM 每日总结、跨日去重待办，自动生成带标准 Frontmatter 的每日日报。
   - **Windows 电脑端**：多格式文档解析（PDF/Office/EPUB/音视频）、Chrome 网页剪藏、文件夹监听、Deep Research、本地 HTTP API 与 MCP Server。
2. **同账号原生跨端同步（彻底摆脱第三方 PC 客户端）**
   - 手机端与电脑端登录同一坚果云（或任意标准 WebDAV）账号，支持**配对串一键导入**；
   - 电脑端内置 Rust 后台同步引擎，自动拉取手机端每日日报，原子落盘至你电脑挂载的知识库目录（默认 `raw/sources/日迹日报/YYYY/MM月/YYYY-MM-DD.md`），冲突自动保留副本，绝不静默覆盖。
3. **动态治理（桌面端核心引擎）**
   - 日报落盘即刻触发 SAG2 增量索引与全量原生文件自适应规则提取，结合 14 天半衰期注意力重排、高频盲区审核（`.llm-wiki/review.json`）与赫布自愈式 `[[wikilink]]` 自动连边，持续演化个人 Wiki。
4. **高效检索 & 高效消费（双向闭环）**
   - 桌面端依托 **SAG2 + LanceDB 向量 + 四信号知识图谱** 三引擎实现「查的快、查的准、查的到」；
   - 桌面端自动将治理简报（`attention-digest.md`）与轻量 Wiki 摘要索引回传云端，手机端随时拉取并在移动端进行**离线极速检索与知识消费**。

## 仓库结构

```text
KnowledgeBase-PKB/
├── apps/
│   ├── desktop/                # ArkMind Desktop（基于 Tauri v2 + Rust + React + SAG2）
│   └── mobile/                 # ArkMind Mobile（基于原生 Android Java）
├── packages/
│   └── sync-protocol/          # ArkMind v1 双端统一同步协议与 Schema
└── .github/workflows/
    ├── build-windows.yml       # 自动编译 Windows 安装包 (.msi / setup.exe / 绿色版 .zip)
    └── build-android.yml       # 自动编译 Android 安装包 (ArkMind.apk + latest.json)
```

## 快速构建（GitHub Actions 一键出包）

- **Windows 桌面端**：进入仓库 **Actions → Build ArkMind Desktop (Windows)** → 点击 **Run workflow**，在 Artifacts 下载 `ArkMind-Desktop-Windows-x64`。
- **Android 手机端**：进入仓库 **Actions → Build ArkMind Mobile (Android)** → 点击 **Run workflow**，在 Artifacts 下载 `ArkMind-Mobile-Android`（含签名好的 `ArkMind.apk` 与 `latest.json`）。
