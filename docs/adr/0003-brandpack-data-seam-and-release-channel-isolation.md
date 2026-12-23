# ADR-0003：品牌包声明式数据 Seam 与多通道发版严格隔离

- **状态**：Accepted
- **日期**：2026-12-23

## 背景

项目已覆盖 4 个内置品牌与 33+ 个在线品牌包，并同时维护 Android 手机伴侣、Watch APK、小米 Vela 完整版/Lite 版、vivo 蓝河表端、华米 Zepp OS 表端及独立车控安装助手。若每接入一个车企就在手机端派生新的 Java 业务子类，或将日常功能 PR 与升号发版耦合，会导致包体积失控、跨分支合并频繁冲突及线上正式下载清单被测试包污染。

## 决策

1. **品牌扩展坚守声明式数据 Seam（BrandPack Data Seam）**
   - 新增或更新外部车企适配时，统一通过 `brand-packs/<brand>-v<N>.json` + ECDSA P-256 签名产物 `.brandpack` + 单一活跃清单描述，不在手机端为单个外部品牌新建独立控制器子类。
   - 手机宿主层与解析层只对通用能力建模（如 `foregroundLaunch`、`tapActions`、`doubleTapConfirm`、选择器与图标指纹），严禁继续向通用接口泄漏特定品牌的硬编码分支，保障手机主 APK 远低于 CI `6.00 MB` 体积门禁。
2. **跨穿戴端协议契约与会话单一事实源**
   - 五端（Phone `BandMessage`、Watch、`band`、`vivo`、`zepp`）共享 `protocol/band-message-v1-fixtures.json` 报文契约样例并在各自单测中强制校验。
   - 多端同构逻辑（如 `vivo` 与 `zepp` 的会话状态机 `protocol/wear-garage-session-core.mjs`）采用单一事实源 + 构建同步/漂移校验（`scripts/sync-wear-session-core.mjs --check`），既消除多端手工复制漂移，又避免跨目录运行时引用破坏各平台专有打包器（`blueos-pack` / `zeus build`）。
3. **开发 PR 与多通道发布列车彻底解耦**
   - 日常功能、修复、架构演进与品牌适配 PR **严禁修改任何端版本号、`CHANGELOG.md`、Git Tag 或发版工作流**。
   - 发布通道严格按独立标签隔离：`phone-v*`（`/latest.json`）、`wear-v*`（Watch APK + Vela 完整/Lite + 蓝河 `.rpk`，`/updates/latest.json`）、`installer-v*`（`/installer/latest.json`）、`zepp-v*`。任何实验或内测包仅允许标记为 `prerelease`，绝不写入正式版 `latest.json` 指针。

## 影响与边界

- 架构演进应聚焦「深化已有深模块 Seam」（如派发核心、穿戴会话核心、发版计划纯模块），不做无实质边界收益的全量 Java 包目录大搬家，避免破坏 `AndroidManifest.xml` 组件导出名、持久化序列化兼容与 R8 混淆规则。
