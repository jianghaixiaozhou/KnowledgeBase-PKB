<div align="center">
  <img src="apps/mobile/app/src/main/res/drawable-nodpi/ic_arkmind_logo.png" width="112" alt="ArkMind Logo" />
  <h1>ArkMind（知舟）</h1>
  <p><strong>全面接入 AI：打造持续进化的个人第二大脑与生活工作流操作系统</strong></p>
  <p>多端全量采集 · 局域网 / BYOC 双通道无感同步 · SAG2 自治理知识库 · 主动智能与未来预测 · MCP 开放生态</p>

  <p>
    <a href="https://github.com/jianghaixiaozhou/KnowledgeBase-PKB/releases">
      <img src="https://img.shields.io/github/v/release/jianghaixiaozhou/KnowledgeBase-PKB?label=Release&color=111827" alt="Latest Release" />
    </a>
    <img src="https://img.shields.io/badge/Platforms-Windows%20%7C%20Android%20%7C%20ESP32-2563EB" alt="Platforms" />
    <img src="https://img.shields.io/badge/Desktop-Tauri%20v2%20%C2%B7%20Rust%20%C2%B7%20React-0F766E" alt="Desktop Stack" />
    <img src="https://img.shields.io/badge/Mobile-Android%20%C2%B7%20Sherpa--ONNX-D97706" alt="Mobile Stack" />
    <a href="apps/desktop/LICENSE">
      <img src="https://img.shields.io/badge/License-GPL--3.0-4B5563" alt="GPL-3.0 License" />
    </a>
  </p>

  <p>
    <a href="#一图看懂-arkmind端到端总流程图">核心架构流程图</a> ·
    <a href="#多端采集随身相机中转与双通道同步拓扑">多端同步拓扑</a> ·
    <a href="#sag2-渐进抽取动态治理与主动智能闭环">自治理与主动智能闭环</a> ·
    <a href="#四大核心模块能力矩阵">核心能力矩阵</a> ·
    <a href="#仓库结构">仓库结构</a> ·
    <a href="#获取快速构建与接入">快速开始与构建</a> ·
    <a href="#统一同步协议与-mcp-开放接入">MCP 接入</a>
  </p>
</div>

---

日常信息散落在微信 / QQ 通知、全天语音对话、随身抓拍画面、网页文章、PDF 文档与灵感碎片里。**ArkMind（知舟）** 将 **M5Stack 随身视觉硬件**、**Android 手机端** 与 **Windows 桌面知识库** 融为一体，围绕「**全量采集 → 双通道同步 → 渐进主题抽取 → SAG2 自治理 → 主动智能与多端消费**」构建真正会自我演化的本地个人知识基础设施。

> **为什么选择 ArkMind？**
> - **零第三方服务器（Local-First + BYOC）**：数据主权完全归你；支持局域网 / Tailscale 直连，也支持自带坚果云或标准 WebDAV 账号无感同步。
> - **多模态全天候感知**：不止收文档和网页，更涵盖手机零入侵通知栏采集、本地端侧语音日记（SenseVoice + CAM++ 声纹）以及 2µA 极低功耗随身相机的定时去重抓拍。
> - **检索即治理，用得越多越聪明**：依托 SQLite FTS5 + 原生 `sag_bm25` + 14 天半衰期注意力重排 + 赫布式 `[[wikilink]]` 自愈 + 定时自治理，知识库自动随阅读与搜索进化，并生成带反馈闭环的明日工作台建议与未来事件预测。

---

## 一图看懂 ArkMind：端到端总流程图

```mermaid
flowchart LR
    classDef hardware fill:#FEF3C7,stroke:#D97706,color:#78350F,stroke-width:1.5px
    classDef mobile fill:#DBEAFE,stroke:#2563EB,color:#1E3A8A,stroke-width:1.5px
    classDef desktop fill:#D1FAE5,stroke:#059669,color:#064E3B,stroke-width:1.5px
    classDef sync fill:#E0E7FF,stroke:#4F46E5,color:#312E81,stroke-width:1.5px
    classDef engine fill:#CCFBF1,stroke:#0D9488,color:#134E4A,stroke-width:1.5px
    classDef consume fill:#FCE7F3,stroke:#DB2777,color:#831843,stroke-width:1.5px

    subgraph capture["1. 多端全量采集"]
        direction TB
        CAM["M5Stack Timer Camera X<br/>定时抓拍 · 16x12 帧差去重<br/>2.1MB LittleFS 离线队列"]:::hardware
        MOB["ArkMind Mobile (Android)<br/>微信/QQ 通知 · SenseVoice + Silero VAD<br/>CAM++ 声纹 · 随手拍饮食 · 天气步数睡眠"]:::mobile
        DSK["ArkMind Desktop (Windows)<br/>PDF/Office/EPUB/音视频 · Chrome 剪藏<br/>文件夹监听 · Deep Research · 远程上传"]:::desktop
    end

    subgraph sync["2. 双通道统一同步"]
        direction TB
        LAN["局域网 / Tailscale 直连<br/>手机热点中转 :19829<br/>直推桌面 API :19828"]:::sync
        WEBDAV["BYOC 云同步（零自建服务器）<br/>坚果云 / 标准 WebDAV<br/>arkmind://sync 一键配对"]:::sync
    end

    subgraph engine["3. 认知引擎与自治理"]
        direction TB
        EXTRACT["零 LLM 渐进式主题抽取<br/>raw/extracted/{主题}/<br/>-> wiki/extracted/{主题}/"]:::engine
        SAG2["SAG2 多引擎混合检索<br/>SQLite FTS5 + sag_bm25<br/>LanceDB 向量 + 四信号知识图谱"]:::engine
        AUTOPILOT["定时 Auto-Pilot 与自治理<br/>结构/语义 Lint 自动修复<br/>赫布 wikilink 自愈 · 审阅消化"]:::engine
    end

    subgraph consume["4. 主动智能与多端消费"]
        direction TB
        WORKBENCH["暖纸极简「今日工作台」<br/>Ctrl+K 全局指令台 · 三态待办<br/>AI 建议收件箱 · 动态未来事件预测"]:::consume
        OUTBOUND["多端离线回流与消息推送<br/>attention-digest / wiki-feed<br/>飞书 / 钉钉 / 企微 Webhook"]:::consume
        OPENAPI["开放协议与 Agent 生态<br/>本地 HTTP API :19828<br/>15 个 MCP 工具接入外部 AI"]:::consume
    end

    CAM --> LAN
    MOB --> LAN
    MOB --> WEBDAV
    DSK --> EXTRACT
    LAN --> EXTRACT
    WEBDAV --> EXTRACT
    EXTRACT --> SAG2
    SAG2 --> AUTOPILOT
    AUTOPILOT --> WORKBENCH
    AUTOPILOT --> OUTBOUND
    SAG2 --> OPENAPI
    WORKBENCH -. "曝光/点击停留 + 预测/待办反馈<br/>驱动注意力重排与本体规则进化" .-> SAG2
```

---

## 多端采集、随身相机中转与双通道同步拓扑

手机端与随身硬件采集的内容均遵循 `SyncPathResolver` 定义的**统一单根目录规范**（四类平级目录按 `YYYY-MM` 分层），支持在**局域网 / Tailscale 极速直连**与 **BYOC WebDAV 云同步**间无缝协同，桌面端原子落盘后还会将治理简报与预测建议回流至手机端。

```mermaid
flowchart TB
    classDef hw fill:#FEF3C7,stroke:#D97706,color:#78350F,stroke-width:1.5px
    classDef mob fill:#DBEAFE,stroke:#2563EB,color:#1E3A8A,stroke-width:1.5px
    classDef net fill:#E0E7FF,stroke:#4F46E5,color:#312E81,stroke-width:1.5px
    classDef dsk fill:#D1FAE5,stroke:#059669,color:#064E3B,stroke-width:1.5px
    classDef hook fill:#FCE7F3,stroke:#DB2777,color:#831843,stroke-width:1.5px

    subgraph field["外出 / 随身采集与中转"]
        CAM["M5Stack Timer Camera X<br/>2uA RTC 唤醒 · 帧差去重 · 离线队列"]:::hw
        HOTSPOT["手机 2.4GHz 热点接收<br/>VisionRelayService :19829/vision/upload<br/>幂等去重 + 硬件 RTC 校准"]:::mob
        CAM -- "外出模式：热点推图" --> HOTSPOT
    end

    subgraph mobile_pipe["手机端统一四类上行与推送"]
        CATALOG["SyncPathResolver 单根目录分层<br/>通知日记/ · 语音日记/<br/>随身相机/YYYY-MM · 随手拍/YYYY-MM"]:::mob
        WEBHOOK["可选 Webhook 实时推送<br/>飞书 / 钉钉 / 企业微信 / 通用 JSON"]:::hook
        HOTSPOT --> CATALOG
        CATALOG -. "按日程/合并策略推送" .-> WEBHOOK
    end

    subgraph channels["双通道传输"]
        LAN_API["LAN / Tailscale 直连<br/>POST /api/v1/projects/current/sources/upload<br/>& /lan-sync/daily"]:::net
        CLOUD["WebDAV 云盘中转<br/>坚果云 / 标准 WebDAV<br/>daily/ + _sync/manifest.json"]:::net
    end

    CAM -- "居家/办公 Wi-Fi 直连<br/>(带 Idempotency-Key)" --> LAN_API
    HOTSPOT -- "LAN / Tailscale 自动转发" --> LAN_API
    CATALOG --> LAN_API
    CATALOG --> CLOUD

    subgraph desktop_core["桌面端原子落盘与双向回流"]
        ATOMIC["Rust 后台同步引擎<br/>原子写入 (.tmp -> rename)<br/>冲突保护: *.mobile-conflict.md"]:::dsk
        VISION_DIGEST["每日视觉与日记消化<br/>vision-daily-digest.ts<br/>自动生成图文每日简报"]:::dsk
        DOWNLINK["下行回流包（feed/ 与 lan-sync）<br/>attention-digest.md · wiki-feed.json<br/>todo-suggestions.json（含预测）"]:::dsk
    end

    LAN_API --> ATOMIC
    CLOUD --> ATOMIC
    ATOMIC --> VISION_DIGEST
    VISION_DIGEST --> DOWNLINK
    DOWNLINK -- "手机端离线检索 · 待办与预测反馈" --> CATALOG
```

---

## SAG2 渐进抽取、动态治理与主动智能闭环

所有文件进入 `raw/sources/` 后，ArkMind 不仅立即完成无向量毫秒级索引，更通过**规则演化、注意力衰减、赫布自愈连边与主动预测反馈**形成持续自我优化的知识闭环：

```mermaid
flowchart LR
    classDef input fill:#DBEAFE,stroke:#2563EB,color:#1E3A8A,stroke-width:1.5px
    classDef extract fill:#CCFBF1,stroke:#0D9488,color:#134E4A,stroke-width:1.5px
    classDef govern fill:#E0E7FF,stroke:#4F46E5,color:#312E81,stroke-width:1.5px
    classDef proactive fill:#FEF3C7,stroke:#D97706,color:#78350F,stroke-width:1.5px
    classDef feedback fill:#FCE7F3,stroke:#DB2777,color:#831843,stroke-width:1.5px

    SRC["raw/sources/ 源文件落盘<br/>（文档 / 网页 / 日报 / 语音 / 相机图）"]:::input
    SAG["sag_index 增量入库<br/>FTS5 + sag_bm25 + jieba-rs<br/>毫秒级多跳召回"]:::extract
    RULES["零 LLM 渐进式主题抽取<br/>raw/extracted/{主题}/<br/>-> wiki/extracted/{主题}/"]:::extract
    EVOLVE["范围规则自动演化<br/>目录达量触发 volume-auto<br/>搜索升温触发 attention-auto"]:::extract

    ATTN["14 天半衰期注意力重排<br/>记录曝光 / 点击 / 停留时长<br/>盲区写入 .llm-wiki/review.json"]:::govern
    HEBBIAN["赫布自愈式构图<br/>共现页面自动补全 wikilink<br/>更新 wiki/attention-digest.md"]:::govern
    AUTO["Auto-Pilot 与定时自治理<br/>autonomous-governance.ts<br/>结构断链修补 + 语义 Lint 修复"]:::govern

    BRIEF["主动智能工作台生成<br/>proactive-brief.ts + ontology.ts<br/>三态待办 · AI 建议 · 未来事件预测"]:::proactive
    USER["用户交互与反馈闭环<br/>接受 / 延迟 / 拒绝建议与预测<br/>沉淀本体反馈规则持续校准"]:::feedback

    SRC --> SAG
    SRC --> RULES
    RULES --> SAG
    SAG --> ATTN
    ATTN --> EVOLVE
    EVOLVE -. "定向重提取历史源文件" .-> RULES
    ATTN --> HEBBIAN
    HEBBIAN --> AUTO
    AUTO --> BRIEF
    SAG --> BRIEF
    BRIEF --> USER
    USER -. "校准后续预测与建议权重" .-> BRIEF
    USER -. "搜索与阅读行为继续重塑排序" .-> ATTN
```

---

## 四大核心模块能力矩阵

| 模块 | 运行平台 / 技术栈 | 核心能力与亮点 | 详细文档 |
| :--- | :--- | :--- | :--- |
| **ArkMind Desktop** | Windows (Tauri v2 + Rust + React + TypeScript + SQLite/LanceDB) | 暖纸极简工作台（52px 顶栏 + `Ctrl+K` 全局指令台）、三态待办与 AI 建议收件箱、动态未来事件预测、SAG2 混合检索、四信号知识图谱与 Louvain 社区洞察、定时自治理、Chrome 网页剪藏、Obsidian 兼容 | [桌面端完整文档](apps/desktop/README_CN.md)<br/>[SAG2 架构说明](apps/desktop/SAG2_INTEGRATION.md) |
| **ArkMind Mobile** | Android（原生 Java + Sherpa-ONNX） | 零入侵通知采集（微信/QQ/自定义）、全天端侧语音日记（SenseVoice + Silero VAD + CAM++ 声纹识别 + ZIP 声纹导入 + 热词 + 睡眠监测与交互式 Canvas 图表）、拍照识图与三餐/步数/荣耀健康/天气、随身相机热点中转、双通道同步与 Webhook 推送、移动端离线 Wiki 检索与预测反馈 | [移动端源码](apps/mobile/app/src/main/java/local/weixindigest) |
| **M5Stack Timer Camera X** | ESP32 + OV3660 3MP + 8MB PSRAM + BM8563 RTC | 2µA 极低功耗定时休眠唤醒、1/8 缩放 JPEG 16×12 亮度指纹帧差去重、2.1MB LittleFS 环形离线队列、手机热点中转 + 居家 Wi-Fi 直连双模推图、免重刷 `ArkMind-Cam-Setup` 网页配网 | [相机固件文档](firmware/timer-camera-x/README.md) |
| **Sync Protocol & MCP** | WebDAV / HTTP REST API (`:19828`) / Node.js MCP Server | 统一单根四类目录规范（`通知日记`/`语音日记`/`随身相机`/`随手拍`）、`arkmind://sync` 一键配对串、冲突副本保护（`*.mobile-conflict.md`）、15 个标准化 MCP 工具供外部 Agent 读写与检索知识库 | [同步协议规范](packages/sync-protocol/PROTOCOL.md)<br/>[MCP Server 文档](apps/desktop/mcp-server/README.md) |

<details>
<summary><strong>展开查看各模块关键特性细节</strong></summary>

### 1. ArkMind Desktop（知识治理与主动工作台）
- **暖纸极简双主视图**：52px 顶部通栏左侧切换知识库，居中 `Ctrl+K` 秒级联合检索知识库/日报或直达 AI 问答，右侧精简收敛为 **工作台 / 知识库** 两大主视图。
- **今日工作台与主动智能（`proactive-brief.ts` + `ontology.ts`）**：聚合最新手机通知日记、语音日记与随身相机每日视觉简报（`vision-daily-digest.ts`），维护 **今日 / 稍后 / 已完成** 三态跨日待办、AI 建议收件箱，并基于知识库上下文给出带时间窗口与置信度的**动态未来事件预测（Forecast）**，每一次接受/延迟/拒绝都会反馈进本地本体规则持续校准。
- **SAG2 混合检索与四信号知识图谱**：融合 SQLite 无内容 FTS5 + 原生 C `sag_bm25` + `jieba-rs` 分词、可选 JEV/DPP 多样化重排、LanceDB 向量检索与四信号知识图谱（直接链接、来源重叠、Adamic-Adar、类型亲和）及 Louvain 社区发现。
- **定时自治理（`autonomous-governance.ts`）**：按周期后台执行结构 Lint（断链自动补全或生成草稿桩）、语义 Lint 自动修复与 `.llm-wiki/review.json` 审阅项消化，并产出 `wiki/attention-digest.md`。
- **全格式文档与网页接入**：内置 PDF（含 MinerU 与多模态图片理解）、Office、EPUB/MOBI、音视频、Chrome 网页剪藏扩展（`apps/desktop/extension/`）、文件夹监听与 Deep Research 深度研究。

### 2. ArkMind Mobile（全天无感生活感知终端）
- **全天本地语音日记**：基于 Sherpa-ONNX 在端侧离线运行 **SenseVoice ASR + Silero VAD + CAM++ 声纹识别**，支持 ZIP 声纹包批量导入、自定义热词、主题备忘、睡眠阶段分析与交互式 Canvas 图表。
- **零入侵通知与健康生活记录**：支持微信、QQ 及自定义应用通知采集、拍照识图与随手拍、三餐饮食、天气、步数及荣耀健康数据接入，并按跨日去重策略生成标准 Frontmatter 日报。
- **随身相机中转站**：开启手机 2.4GHz 热点与「相机接收」服务（`VisionRelayService`，端口 `19829`），十余秒内接收相机离线队列照片并校准硬件时钟，随后通过局域网 / Tailscale 自动转发至桌面端。
- **多渠道 Webhook 推送**：支持按粒度的通知/语音日报开关、合并推送与定时触发，直推飞书、钉钉、企业微信或通用 JSON Webhook。

### 3. M5Stack Timer Camera X（随身低功耗视觉硬件）
- **片上帧差去重**：开机抓取后提取 16×12 缩略图亮度指纹并与 LittleFS 持久化基准比对，静止画面不落盘，大幅减少无效冗余图。
- **无网自愈队列**：2.1MB LittleFS 环形队列可缓存约 35–55 张去重 JPEG，满容量自动淘汰最旧帧，联网即批量回传并自动清空队列。

</details>

---

## 统一同步协议与 MCP 开放接入

### 1. 统一目录约定（LAN & WebDAV Single-Root）

无论是局域网直推至本地知识库（默认 `raw/sources/`）还是挂载 BYOC 云盘根路径，双端均遵循统一的四类分目录结构（详见 [`SyncPathResolver.java`](apps/mobile/app/src/main/java/local/weixindigest/SyncPathResolver.java) 与 [`PROTOCOL.md`](packages/sync-protocol/PROTOCOL.md)）：

```text
{Root}/
├── 通知日记/YYYY/MM月/YYYY-MM-DD.md           # 通知日报（支持兼容历史 /日迹日报/）
├── 语音日记/                                   # 语音转写日记、说话人分段与主题备忘
├── 随身相机/YYYY-MM/YYYY-MM-DD/*.jpg           # Timer Camera X 随身抓拍归档
└── 随手拍/YYYY-MM/YYYY-MM-DD/*.jpg             # 手机随手拍与三餐饮食图像
```

- **下行消费目录（`feed/` & `lan-sync`）**：桌面端自动回传 `attention-digest.md`（治理简报）、`wiki-feed.json`（轻量离线检索索引）与 `todo-suggestions.json`（待办建议及未来预测）。
- **一键配对串**：桌面端支持导出 `arkmind://sync?v=1&provider=...` URI，手机端一键导入即可完成同账号双向绑定。

### 2. 本地 HTTP API (`127.0.0.1:19828`) 与 15 个 MCP 工具

在桌面端 **设置 → API + MCP** 开启本地 HTTP API 与 MCP 访问后，外部 Agent（Claude Code、Codex、Cursor 等）可通过 [`apps/desktop/mcp-server`](apps/desktop/mcp-server/README.md) 直接调用知识库能力（与桌面端共用同一套权限、索引与图谱后端）：

| 能力域 | MCP 工具名称 | 用途说明 |
| :--- | :--- | :--- |
| **状态与项目路由** | `llm_wiki_status` / `llm_wiki_projects` / `llm_wiki_set_project` | 检查服务健康度、列出已知知识库、为当前 MCP 会话固定目标项目 |
| **检索、问答与图谱** | `llm_wiki_search` / `llm_wiki_chat` / `llm_wiki_graph` / `llm_wiki_reviews` | Hybrid 关键词/向量检索、带引用与工具调用的 Agent 问答、知识图谱遍历、未解决审核项查询 |
| **文件读写与远程入库** | `llm_wiki_files` / `llm_wiki_read_file` / `llm_wiki_write_page` / `llm_wiki_embed_page` | 列出/读取白名单文件、写入 Wiki 页面并更新向量索引 |
| **源文件发现与审计** | `llm_wiki_list_source_folders` / `llm_wiki_upload_source` / `llm_wiki_rescan_sources` / `llm_wiki_audit_log` | 发现 `raw/sources/` 子目录与上传策略、远程上传文件（文本/Base64/本地路径）、触发重扫与审计日志 |

---

## 仓库结构

```text
KnowledgeBase-PKB/
├── apps/
│   ├── desktop/                        # ArkMind Desktop（Tauri v2 + Rust + React + TS + SAG2）
│   │   ├── src/                        # 暖纸工作台、主动智能预测、图谱洞察、本体规则、设置面板
│   │   ├── src-tauri/src/              # Rust 后端（sag_index、cloud_sync、api_server :19828、agent）
│   │   ├── mcp-server/                 # Model Context Protocol Server（15 个标准工具）
│   │   └── extension/                  # Chrome 网页剪藏扩展
│   └── mobile/                         # ArkMind Mobile（原生 Android Java + Sherpa-ONNX）
│       ├── app/src/main/java/local/weixindigest/  # 通知/语音/声纹/相机中转/同步/Webhook/工作台 UI
│       └── tests/                      # 纯 Java 逻辑单元测试（PureLogicTest.java）
├── firmware/
│   └── timer-camera-x/                 # M5Stack Timer Camera X ESP32 固件（PlatformIO + flash.ps1）
├── packages/
│   └── sync-protocol/                  # ArkMind v1 双端统一同步协议与 Manifest Schema
└── .github/workflows/
    ├── build-windows.yml               # 自动运行 Rust SAG2/CloudSync/Search 测试并打包 Windows 安装包
    └── build-android.yml               # 自动拉取端侧语音模型依赖、跑单测并构建签名 ArkMind.apk
```

---

## 获取、快速构建与接入

### 1. 直接下载安装包
前往仓库 **[Releases 页面](https://github.com/jianghaixiaozhou/KnowledgeBase-PKB/releases)** 获取预编译产物（桌面端与手机端均支持应用内自动检查更新）：
- **Windows 桌面端**：`.exe` 安装包 / `.msi` 安装包 / 绿色便携版 `.zip`
- **Android 手机端**：签名安装包 `ArkMind.apk`

### 2. GitHub Actions 手动出包
- **Windows 桌面端**（[`.github/workflows/build-windows.yml`](.github/workflows/build-windows.yml)）：进入 **Actions → Build ArkMind Desktop (Windows) → Run workflow**。
- **Android 手机端**（[`.github/workflows/build-android.yml`](.github/workflows/build-android.yml)）：进入 **Actions → Build ArkMind Mobile (Android APK) → Run workflow**。

### 3. 随身相机固件烧录（M5Stack Timer Camera X）
使用 Type-C 数据线连接硬件后，在固件目录执行一键编译烧录脚本（详见 [`firmware/timer-camera-x/README.md`](firmware/timer-camera-x/README.md)）：

```powershell
cd firmware/timer-camera-x
.\flash.ps1
```

### 4. 构建并接入 MCP Server

```bash
cd apps/desktop/mcp-server
npm install
npm run build
```

在支持 MCP 的客户端中配置如下（建议通过环境变量传递 `LLM_WIKI_API_TOKEN`）：

```json
{
  "mcpServers": {
    "llm-wiki": {
      "command": "node",
      "args": ["/abs/path/to/KnowledgeBase-PKB/apps/desktop/mcp-server/dist/src/index.js"],
      "env": {
        "LLM_WIKI_API_TOKEN": "your-token"
      }
    }
  }
}
```

---

## 致谢与开源协议

- **方法论与上游致谢**：桌面端核心架构致敬 **Andrej Karpathy** 的 [LLM Wiki 方法论](https://gist.github.com/karpathy/442a6bf555914893e9891c11519de94f) 与 [nash_su](https://x.com/nash_su) 创建的 `llm_wiki` 项目；检索与抽取引擎融合 SAG2 思路并结合 `jieba-rs`、SQLite FTS5 与 LanceDB；端侧语音识别与声纹能力基于 **Sherpa-ONNX**（SenseVoice / Silero VAD / CAM++）。
- **开源协议**：本项目基于 **GNU General Public License v3.0 (GPL-3.0)** 开源，详见 [`apps/desktop/LICENSE`](apps/desktop/LICENSE)。
