# 全面接入 AI：打造你的第二大脑

> **ArkMind（知舟）** — 跨端个人知识库与生活工作流操作系统  
> **全面接入 · 动态治理 · 按主题自动抽取 · 高效检索与消费**  
> 双端同账号无感同步（自带云账号 BYOC，默认内置坚果云 / 标准 WebDAV，零服务器依赖）

## 核心理念：全面接入 AI，打造持续进化的第二大脑

日常信息散落在微信/QQ 通知、拍照记录、网页文章、PDF 文档与灵感碎片里。**ArkMind（知舟）** 将手机端无感生活采集与电脑端本地个人知识库融为一体，围绕「采集 → 同步 → 按主题抽取 → 动态治理 → 随时问答与消费」构建完整闭环：

1. **全面接入（手机端 ArkMind Mobile + 桌面端 ArkMind Desktop）**
   - **Android 手机端**：零入侵通知栏采集（内置微信 / QQ 及自定义监听应用）、日常随手记与拍照识图、三餐饮食记录、天气与步数、端侧 LLM 每日日报总结、跨日去重待办，自动生成带标准 Frontmatter 的每日日报。
   - **Windows 电脑端**：多格式文档解析（PDF / Office / EPUB / 音视频）、Chrome 网页剪藏、本地文件夹自动监听、Deep Research 深度研究、本地 HTTP API 与 MCP Server。
2. **双端同账号无感云同步（BYOC，零第三方服务器）**
   - 手机端与电脑端登录同一坚果云（或任意标准 WebDAV）账号，支持**配对串一键导入**；
   - 电脑端内置 Rust 后台同步引擎，自动拉取手机端每日日报，原子落盘至本地知识库目录（默认 `raw/sources/日迹日报/YYYY/MM月/YYYY-MM-DD.md`），冲突自动保留副本，绝不静默覆盖；
   - 同步状态直接常驻桌面端顶栏绿点，支持一键手动触发同步。
3. **按规则自动总结主题并分目录抽取（Progressive Theme Extraction）**
   - 源文件与手机日报落盘后，零 LLM 成本毫秒级触发渐进式规则抽取，并自动按抽取规则总结**抽取主题**，在 `raw/extracted/<抽取主题>/` 与 `wiki/extracted/<抽取主题>/` 下分类存放（例如默认结构概括归入 `综合概览/`，范围聚合与注意力演化规则自动按主题命名子目录）；
   - 支持在设置中查看、启停或自定义规则及主题文件夹名，并自动将历史平铺旧文件平滑迁移至对应主题目录。
4. **搜索驱动的动态治理与 Auto-Pilot 自动驾驶**
   - 依托 SAG2 增量索引、14 天半衰期注意力重排、高频知识缺口发现（`.llm-wiki/review.json`）与赫布自愈式 `[[wikilink]]` 自动连边，知识库随你的日常搜索与阅读持续自我演化；
   - 开启 **Auto-Pilot 自动驾驶** 后，后台按设定周期自动完成抽取、建链、审阅消化与缺失页草稿补全。
5. **暖纸极简风桌面工作台 & 双端高效消费**
   - **52px 顶部通栏 + 居中 `Ctrl+K` 全局指令台**：左侧一键切换知识库，居中 `Ctrl+K` 秒级检索知识库/日报或直达 AI 问答，右侧精简收敛为 **工作台 / 知识库** 两大主标签；
   - **默认首页「今日工作台」**：左栏自动聚合最新手机日报摘要、待办清单与近期日报时间轴；右栏实时呈现动态治理关注状态、热门关注主题与最近活跃 Wiki；
   - **移动端离线回流**：桌面端自动将治理简报（`attention-digest.md`）与轻量 Wiki 摘要回传云端，手机端随时离线检索与阅读。

## 仓库结构

```text
KnowledgeBase-PKB/
├── apps/
│   ├── desktop/                # ArkMind Desktop（Tauri v2 + Rust + React + TypeScript + SAG2）
│   └── mobile/                 # ArkMind Mobile（原生 Android Java）
├── packages/
│   └── sync-protocol/          # ArkMind v1 双端统一同步协议与 Frontmatter Schema
└── .github/workflows/
    ├── build-windows.yml       # 自动编译 Windows 安装包（.msi / setup.exe / 绿色便携版 .zip）并发布 Release
    └── build-android.yml       # 自动编译 Android 安装包（ArkMind.apk + latest.json）
```

## 获取与一键构建

- **直接下载安装包**：前往本仓库 [Releases 页面](https://github.com/jianghaixiaozhou/KnowledgeBase-PKB/releases) 下载最新 Windows 安装包（`.exe` / `.msi` / 绿色便携版 `.zip`），桌面端亦支持应用内一键检查更新。
- **GitHub Actions 手动出包**：
  - **Windows 桌面端**：进入 **Actions → Build ArkMind Desktop (Windows)** → 点击 **Run workflow**（自动运行 Rust SAG2 / CloudSync / Search 单元测试并构建发布）。
  - **Android 手机端**：进入 **Actions → Build ArkMind Mobile (Android)** → 点击 **Run workflow**，在 Artifacts 下载签名后的 `ArkMind.apk`。

> 中文完整说明亦同步维护于 [README_CN.md](README_CN.md)。
