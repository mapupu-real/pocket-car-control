# 架构决策记录（ADR）索引

本目录记录口袋车控（`pocket-car-control`）不可逾越的安全合规红线与核心架构边界。所有功能迭代、品牌适配、重构与 AI 协同开发均须遵守已生效（`Accepted`）的 ADR；术语定义统一参见根目录 [`GLOSSARY.md`](../../GLOSSARY.md)。

| 编号 | 标题 | 状态 | 核心约束摘要 |
| --- | --- | --- | --- |
| [ADR-0001](0001-official-widget-only-no-cloud-api.md) | 只托管与点按车企官方小组件，绝不接入或逆向车企云端接口 | Accepted | 100% 本地 `AppWidgetHost` 交互，零车企账号密码存储、零私有 API 逆向抓包、诊断与反馈强制脱敏。 |
| [ADR-0002](0002-explicit-confirmation-and-safety-gates.md) | 车控动作显式确认、一次性令牌与方向安全门控 | Accepted | 穿戴端 `prepare` → 36 位一次性 `token` → `execute`/`cancel` 两阶段闭环，方向未知禁止盲发，息屏自动撤单。 |
| [ADR-0003](0003-brandpack-data-seam-and-release-channel-isolation.md) | 品牌包声明式数据 Seam 与多通道发版严格隔离 | Accepted | 新品牌走签名 JSON `.brandpack` 数据 Seam 不堆砌品牌子类；开发 PR 不改版本号，各端发布标签与 `latest.json` 严格隔离。 |
