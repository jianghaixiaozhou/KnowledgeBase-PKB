# ArkMind 统一云同步协议（v1）

ArkMind（知舟）采用 **BYOC（Bring Your Own Cloud，自带云账号）** 架构，默认内置坚果云（Jianguoyun）与标准 HTTPS WebDAV 协议。手机端（Android）与桌面端（Windows/macOS/Linux）登录同一云账号即可自动完成双向增量同步，**无需安装坚果云 PC 客户端，也无需自建服务器**。

## 1. 云端目录约定

以用户配置的云端根路径（例如 `https://dav.jianguoyun.com/dav/ArkMind/`，也兼容旧版 `/通知日报/`）为基准：

```text
<WebDAV Root>/
├── daily/                      # 手机端写入 → 桌面端自动拉取落盘到挂载知识库目录
│   └── 2026/
│       └── 11月/
│           └── 2026-11-27.md
├── feed/                       # 桌面端回传 → 手机端拉取实现高效消费与离线检索
│   ├── attention-digest.md     # 桌面端搜索驱动动态治理简报
│   └── wiki-feed.json          # 轻量 Wiki 词条摘要索引（供手机端离线极速检索）
└── _sync/
    └── manifest.json           # 增量同步清单（记录版本号、文件 SHA-256 与同步时间）
```

> **历史目录兼容模式**：桌面端设置中允许将云端日报目录直接指向 `/通知日报/`，即可无缝接管旧版「日迹」已有的 `YYYY/MM月/YYYY-MM-DD.md` 历史日报，无需搬迁。

## 2. 手机日报标准 YAML Frontmatter

手机端在生成或更新每日日报时，于 Markdown 顶部写入标准 Frontmatter，便于桌面端精确识别来源、幂等更新及规则提取：

```yaml
---
arkmind_id: "daily-2026-11-27"
type: "mobile-daily"
date: "2026-11-27"
source: "arkmind-mobile"
updated_at: "2026-11-27T22:30:00+08:00"
---
```

## 3. 桌面端落盘与防冲突规则

- **自动挂载路径**：桌面端后台同步引擎按设定间隔（默认 60 秒）扫描云端日报目录，将新增或内容变更的日报以原子写入（`.tmp` → rename）落盘至本机知识库的 `<project_path>/<local_daily_subdir>/<YYYY>/<MM>月/<YYYY-MM-DD>.md`（默认 `raw/sources/日迹日报/`）。
- **落盘即治理**：文件写入完成后立即触发 `sag_index::on_source_file_added`，毫秒级进入 SAG2 本地 FTS5/BM25 索引并执行自适应规则提取（`raw/extracted/` → `wiki/extracted/`）。
- **冲突保护**：状态保存在 `<project_path>/.llm-wiki/cloud-sync-state.json`。若本机已有同名文件且其当前 SHA-256 既不等于 `last_synced_hash` 也不等于云端新内容，说明用户在电脑端手动修改过该日报；此时保留本机原文件，将云端新版另存为 `YYYY-MM-DD.mobile-conflict.md`，绝不静默覆盖。

## 4. 跨端配对 URI（一键绑定同一账号）

桌面端可导出标准配对串，供手机端一键导入同一账号与目录配置：

```text
arkmind://sync?v=1&provider=jianguoyun&url=<urlencoded>&user=<urlencoded>&pass=<urlencoded>&dailyDir=<urlencoded>&feedDir=<urlencoded>
```

> 配对串包含应用密码，仅在用户本人设备间离线粘贴或扫码传输，不经过任何第三方服务器。
