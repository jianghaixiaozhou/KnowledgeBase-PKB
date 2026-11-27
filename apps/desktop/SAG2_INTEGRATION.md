# LLM Wiki × SAG2 快速索引与多跳检索融合说明（方案 B）

本工程基于 `nashsu/llm_wiki`（GPL v3.0），完整融合了 `Zleap-AI/SAG-Wiki`（MIT License）的 **SQLite WAL + 无内容 FTS5 + 原生 `sag_bm25` 极速索引** 与 **SAG2 v10 查询时动态多跳检索（含可选 JEV 决策模型与 DPP 结果多样化）**，实现 **查的快、查的准、查的到** 的三引擎混合检索体系：

1. **引擎 1（SAG2 极速词法与多跳引擎）**：`src-tauri/src/sag_index/` + `src-tauri/native/sag_rank.c`
2. **引擎 2（可选向量语义引擎）**：原有 LanceDB + Embedding（通过 RRF 融合）
3. **引擎 3（知识图谱扩展引擎）**：原有 `[[wikilinks]]` + `related:` 一跳邻居扩展（元数据已缓存进 SQLite，查询时零磁盘全量扫描）

## 核心改动清单

### 新增文件
- `src-tauri/native/sag_rank.c`、`sqlite3.h`、`sqlite3ext.h`：SAG-Wiki 原生 C FTS5 扩展，提供 `sag_stats` 与 `sag_bm25` 精确 BM25 打分及统计缓存（MIT License）。
- `src-tauri/src/sag_index/types.rs`：SAG2 配置（`SagSearchConfig`）、状态（`SagIndexStatus`）、同步统计（`SagSyncStats`）与多跳追踪结构。
- `src-tauri/src/sag_index/text.rs`：`jieba-rs` 中英文分词 + 8 MiB `TokenCache` + Markdown 标题/句子边界感知切块器（512 字符目标 + 80 字符句级重叠，自动过滤内嵌 base64/SVG 并保留图片 alt 描述）。
- `src-tauri/src/sag_index/store.rs`：单项目独立 `.llm-wiki/fast_index.sqlite`（WAL + 2 GiB `mmap_size` + `content=''` 无内容 FTS5 + `fts5vocab` + WAND 剪枝 BM25 + 增量事务同步 + 图谱链接/图片元数据缓存）。
- `src-tauri/src/sag_index/jev.rs`：JEV 决策模型异步客户端，同时兼容 Zleap / OpenRouter `/systemone`、`/decisions` 协议与 OpenAI `/v1/decisions` 协议。
- `src-tauri/src/sag_index/sag2.rs`：SAG2 v10 语料别名修复、TF-IDF 桥梁词与专有名词短语（`name_phrases`）提取、多跳轮询交错合并（`interleave`）、本地 BM25 降级打分与贪心 Cholesky DPP 多样化。
- `src-tauri/src/sag_index/mod.rs`：统一门面、配置读写、单文件增量写删钩子与多跳单元测试。
- `src-tauri/src/commands/sag_index_cmd.rs`：4 个新增 Tauri Command（`sag_index_status`、`sag_index_rebuild`、`sag_get_config`、`sag_save_config`）。
- `src/lib/sag-index.ts`：前端 TypeScript 管理接口封装。

### 修改文件
- `src-tauri/Cargo.toml` & `src-tauri/build.rs`：加入 `cc`、`rusqlite (bundled)`、`jieba-rs`、`unicode-normalization`、`unicode-casefold`、`regex`、`fancy-regex`、`indexmap`，并在构建时静态编译 `sag_rank.c`。
- `src-tauri/src/lib.rs` & `src-tauri/src/commands/mod.rs`：挂载 `sag_index` 模块并注册 4 个新命令。
- `src-tauri/src/commands/search.rs`：将 `search_project_inner` 的 Phase 1 替换为 SAG2 极速索引 + 多跳检索，保留精确文件名/标题/短语加权、LanceDB RRF 融合与图谱邻居混合；返回新增可选字段 `heading`、`startLine`、`endLine`、`hop` 及响应级统计 `sagHops`、`usedJev`、`indexMs`、`searchMs`、`expansionTerms`。
- `src-tauri/src/commands/fs.rs`：在 `write_file`、`write_file_atomic`、`delete_file` 中挂载毫秒级单文件增量同步钩子。
- `src-tauri/src/api_server.rs`：本地 HTTP API `/api/v1/projects/{id}/search` 自动享受 SAG2 提速并返回多跳统计字段。
- `src/lib/search.ts`：扩展 `SearchResult` 可选定位与跳数字段，完全兼容原有前端调用与 Vitest 契约测试。

## 构建与验证步骤

前提：已安装 Node.js 20+、Rust 1.88+、C 编译器（macOS Xcode CLT / Linux GCC or Clang / Windows MSVC）与 `protoc`。

```bash
# 1. 安装前端依赖并构建 MCP Server
npm install
npm --prefix mcp-server ci && npm run mcp:build

# 2. 运行 Rust 单元测试（含原有搜索测试 + 新增 SAG2 多跳与增量同步测试）
cd src-tauri
cargo test sag_index
cargo test commands::search

# 3. 运行前端契约测试
cd ..
npm test -- src/lib/search-rrf.test.ts src/lib/search.scenarios.test.ts

# 4. 启动桌面端开发模式
npm run tauri dev
```

## 可选：启用 JEV 决策模型（进一步提升复杂多跳召回精度）

默认情况下，SAG2 在**零外部 API、纯本地 CPU** 模式下即可运行（`enabled: true, maxHops: 1, includeRawSources: true, diversify: true`）。

如需启用完整 JEV 决策模型打分（支持 OpenRouter、Zleap、OpenAI Decisions 或本地部署的 JEV 兼容端点），可在项目目录下创建或通过 `saveSagConfig` 写入 `.llm-wiki/sag-config.json`：

```json
{
  "enabled": true,
  "maxHops": 2,
  "includeRawSources": true,
  "diversify": true,
  "candidateK": 80,
  "seedK": 10,
  "expansionTermLimit": 20,
  "jevEnabled": true,
  "jevEndpoint": "https://openrouter.ai/api/alpha/decisions",
  "jevModel": "typesafe/jev-1.13",
  "jevApiKey": "YOUR_API_KEY",
  "jevTimeoutSecs": 15
}
```

## 开源协议声明

- 基础工程：`nashsu/llm_wiki`（GNU General Public License v3.0）。
- `src-tauri/native/sag_rank.c` 及 `src-tauri/src/sag_index/` 中改编自 `Zleap-AI/SAG-Wiki` 的代码遵循原仓库 MIT License。


---

## 搜索驱动的知识库动态自动治理（All Your Attention Is Your Need）

本版本新增 **注意力遥测层（`sag_index/attention.rs`）** 与 **动态治理引擎（`sag_index/governance.rs`）**，让每一次搜索与点击都不再被丢弃，而是持续反哺知识库进化：

1. **注意力衰减热度重排（Attention-Weighted Re-Ranking）**：
   - 自动记录每次检索的查询词、召回曝光、前端点击（`SearchView` 打开结果自动上报 `sag_record_attention_click`）与停留时长，并以 14 天半衰期做指数衰减。
   - 后续检索自动对真正被高频查阅/点击的页面施加有界增益（`attentionBoostWeight`），越用越懂你。
2. **知识盲区自动捕获（Knowledge Gap → Review 队列）**：
   - 反复出现零命中或低置信度（`governanceMinGapQueries`）的查询，会自动以去重 FNV-1a ID 写入 `.llm-wiki/review.json`（`type: "missing-page"`），附带预填 `searchQueries` 与 `Deep Research` / `Create Page` 动作，直接出现在 Review 面板待一键补全。
3. **赫布自愈式隐式连边（Hebbian Co-Retrieval Auto-Linking）**：
   - 若两篇 Wiki 页面在多次检索或 5 分钟内连续点击中反复共同出现，却尚未建立 `[[wikilink]]`：默认生成 `suggestion` 审核项；开启 `governanceAutoApplyLinks: true` 后可自动备份 `file_history` 并在文末安全追加 `## Related (Attention-Discovered)` 双向链接，并实时回写 FTS5 索引。
4. **高频原始资料优先提炼（Hot Raw-Source Promotion）**：
   - 当 `raw/sources/` 下尚未编译为 Wiki 词条的原始文档持续在检索中被命中或点击时，自动推送 `suggestion` 审核项提示优先提炼为结构化 Wiki 页面。
5. **动态治理简报（`wiki/attention-digest.md`）与完整接口**：
   - 每 N 次查询自动触发治理周期（`autoGovernanceEveryNQueries`，默认 5），自动刷新 `wiki/attention-digest.md`（展示当前注意力焦点、高频页面、知识盲区、潜在关联与冷寂孤岛页）。
   - 新增 Tauri 命令：`sag_record_attention_click`、`sag_get_attention_report`、`sag_run_governance`（前端封装在 `src/lib/sag-index.ts`）。
   - 新增本地 HTTP API（`127.0.0.1:19828`）：`GET /api/v1/projects/{id}/governance/report`、`POST /api/v1/projects/{id}/governance/run`、`POST /api/v1/projects/{id}/attention/click`。


---

## 渐进式源文件规则提取与搜索驱动自动重提取（Adaptive Extraction Loop）

针对超大原始文档（如长篇 PDF、DOCX、技术手册），本版本新增 **`src-tauri/src/sag_index/extractor.rs`**，构建了「默认概括提取 → 独立目录沉淀 → Wiki 自动编译 → 搜索演化规则 → 自动重提取并入索引」的全自动闭环：

1. **上传即提炼（`raw/extracted/` + `wiki/extracted/`）**：
   - 文件上传或写入 `raw/sources/` 时（`copy_file` / `write_file` / `write_file_atomic` / `write_file_base64`），自动调用 `on_source_file_added` 复用本地多格式解析缓存（PDF/DOCX/PPTX/XLSX/EPUB/ORG/MD/TXT），零 LLM 调用按 `default-summary` 规则抽出结构骨架、首段导读、关键指标/结论句与表格，输出到 `raw/extracted/<源文件名>__default-summary.md`。
   - 同时自动编译生成带 `sources`、`tags`、`related` 与 `[[wikilinks]]` 交叉引用的结构化 Wiki 页面 `wiki/extracted/<源文件名>__default-summary.md`，并将两者实时写入 SQLite FTS5 倒排索引。
2. **自定义提取规则（`.llm-wiki/extraction-rules.json`）**：
   - 支持配置多条规则共存（`focusKeywords`、`sectionPatterns`、`includeHeadings`、`includeTables`、`includeMetricsLines`、`contextSentences`、`maxOutputChars`、`autoCompileWiki`、`sourceFilter`）。
   - 同一大源文件可按不同规则生成多份专项提取件（`<stem>__<rule_id>.md`）。
3. **搜索反哺规则演化与全自动重提取**：
   - 随着日常搜索积累，动态治理周期（`run_governance_cycle`）会从知识盲区（`knowledgeGaps`）与高频关注焦点（`hotTopics`）中自动合成 `origin: "attention-auto"` 专项提取规则并持久化到 `.llm-wiki/extraction-rules.json`。
   - 治理引擎立即使用新规则重扫 `raw/sources/`，将命中的专项段落连同上下文句子精准提取到 `raw/extracted/<stem>__attn-<hash>.md`，自动编译至 `wiki/extracted/` 并实时更新 FTS5 索引，下一次搜索即可毫秒级直达核心证据。
4. **新增接口**：
   - Tauri 命令：`sag_list_extraction_rules`、`sag_save_extraction_rule`、`sag_delete_extraction_rule`、`sag_extract_source`、`sag_extract_all_sources`（前端封装在 `src/lib/sag-index.ts`）。
   - 本地 HTTP API：`GET /api/v1/projects/{id}/extraction/rules`、`POST /api/v1/projects/{id}/extraction/rules`、`POST /api/v1/projects/{id}/extraction/run`。


---

## 全量原生文件覆盖与量变范围级自动抽取（Universal & Volume-Scoped Autonomy）

1. **所有原生文件统一机制（不限大小）**：
   - 无论是单文件上传（`copy_file` / `write_file*`）、文件夹批量导入（`copy_directory` → `on_source_batch_added`），还是外部拖入 `raw/sources/` 的历史存量文件（治理周期 `ensure_all_sources_default_extracted` 自动补齐），**全部**统一生成默认概括提取件（`raw/extracted/`）、自动编译为 Wiki 页面（`wiki/extracted/`）并实时写入 FTS5 索引。
2. **量变触发范围级规则提炼与定向抽取（`volume-auto`）**：
   - 当 `raw/sources/` 下任一子目录/作用域内的原生文件数量达到阈值（`autoRuleVolumeThreshold`，默认 `5` 篇，可在 `.llm-wiki/sag-config.json` 中调整）时，系统自动分析该范围内所有文档的跨文档高频共性词与共同章节标题，自动提炼一条绑定 `sourceFilter: ["raw/sources/<subdir>/"]` 的专项规则（`origin: "volume-auto"`），并**仅对该相关范围内的原生文件**自动执行抽取、Wiki 编译与 FTS5 索引更新（无关目录不受干扰）；后续该目录新增或修改文件时会自动增量应用该范围规则。
3. **搜索演化规则同步绑定相关范围（`attention-auto`）**：
   - 搜索注意力演化出的专项规则也会自动将 `sourceFilter` 锁定到实际命中的相关原生文件作用域，实现精准定向重提取。


---

## GitHub Actions 一键云端打包 Windows 安装包

本工程已内置 `.github/workflows/build-windows.yml`（支持手动一键触发，无需配置签名密钥或发布 Tag）：

1. 在 GitHub 新建一个仓库（私有库或公开库均可），将解压后的 `llm_wiki_sag` 推送上去。
2. 在仓库页面点击顶部 **Actions** → 左侧选择 **Build Windows Installer (SAG2 Edition)** → 右侧点击 **Run workflow**。
3. 等待约 10 分钟构建完成后，在当次运行页面底部的 **Artifacts** 中下载 `LLM-Wiki-SAG2-Windows-x64`，解压即可获得：
   - `.msi` / `*-setup.exe`（Windows 标准安装程序）
   - `LLM-Wiki-SAG2-windows-x64-portable.zip`（免安装绿色便携版）
