# ArkMind — Unified Cross-Platform Personal Knowledge Base

> **Omnichannel Capture · Dynamic Governance · Efficient Consumption · Fast Retrieval**  
> Bring-Your-Own-Cloud (BYOC) native WebDAV / Jianguoyun sync — zero server required.

See [README_CN.md](README_CN.md) for the full Chinese overview.

## Monorepo Layout

- `apps/desktop`: **ArkMind Desktop** (Tauri v2 + Rust + React/TypeScript + SAG2 fast local indexing, attention-driven governance, adaptive extraction, and built-in Rust WebDAV sync engine).
- `apps/mobile`: **ArkMind Mobile** (Native Android Java app for zero-intrusion notification capture, health/meal/photo notes, on-device LLM daily digests, todo planning, WebDAV sync, and synced desktop knowledge feed consumption).
- `packages/sync-protocol`: Shared ArkMind v1 sync protocol, Frontmatter specification, and pairing URI format.
- `.github/workflows/`: Automated CI pipelines for Windows installers (`build-windows.yml`) and Android APK (`build-android.yml`).
