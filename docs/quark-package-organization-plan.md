# 夸克网盘全套包资源化与同步目录方案（MVP 草案）

> **注意**：本文档仅为**方案与建议 diff**，**未直接修改 VPS `/opt/quark-sync` 或线上夸克分享目录结构**。请狗子（Meta Muse）与用户确认后再执行生产变更。

## 1. 现状审计结论

- **官网 `otrong.com`**：夸克已为第一主入口（底部推荐卡 + 下载弹窗主按钮），原有 `/quark` 仅做裸 `302` 跳转至 `https://pan.quark.cn/s/d3dd8ef1cf7a`，未带来源参数与服务端跳转统计；已在本任务官网 PR 中补齐 `?src=` 归因、`quark_exposure` / `quark_redirect` 埋点与 D1 查询说明。
- **镜像页 `car.otrong.com`**：`scripts/publish-cf-pages.ps1` 顶部导航与 `.card-quark` 已置顶夸克，但链接均为裸 `https://otrong.com/quark`；本次 PR 补齐 `?src=car_nav` 与 `?src=car_card`。
- **主仓 `README.md`**：此前「下载」区直接列 GitHub Release APK/RPK 表格，**缺少夸克主入口**；本次 PR 在下载区首段补充 `https://otrong.com/quark?src=github_readme` 入口（不改版本号）。
- **安装助手 `android/installer/`**：此前无夸克入口与分享入口；本次 PR 保留自动升级主按钮不变，仅在首次安装成功、重大/次版本更新完成及页脚分享入口增加非阻塞软提示与「关闭不再打扰」频控（14 天冷却）。
- **夸克同步组件现状**：线上已自动同步 `phone`、`wear`、`installer`、`vivo`、`zepp`（`wrist-car-control-zepp-0.1.0.zab`）五大组件，旧版自动归档，分享链接固定不变。

## 2. 推荐夸克分享目录结构（资源化、按平台清晰分层）

```text
口袋车控-腕上车控/
├── 00-先看我-安装与选包说明.md        # 手机打开→先保存整包→再下载安装、平台对照表
├── 01-全套最新安装包/                 # 自动同步覆盖（核心单目录，保持一次保存即可）
│   ├── 车控安装助手-installer.apk
│   ├── 口袋车控手机端-phone.apk
│   ├── 小米手环与Vela-完整版.rpk
│   ├── 小米手环与Vela-Lite版.rpk
│   ├── 安卓手表-WatchAPK.apk
│   ├── vivo-蓝河手表.rpk
│   └── 华米Amazfit-ZeppOS.zab
├── 02-图文教程与常见问题/             # 静态说明（低频更新）
│   ├── 小米手环蓝牙直装与AuthKey导出.md
│   ├── 小米Watch5-6无线调试配对.md
│   ├── vivo蓝河手表与华米ZeppOS安装.md
│   └── 双后台保活与故障救援.md
├── 03-在线品牌适配包说明/             # 提示优先在 App 内「品牌资源中心」一键导入
│   └── 品牌适配清单与导入说明.md
└── 99-历史稳定版快照/                 # 自动归档上一稳定版，供回滚救援
    ├── phone/
    ├── wear/
    ├── installer/
    ├── vivo/
    └── zepp/
```

**为什么把所有最新包平铺在 `01-全套最新安装包/`？**
- 符合「**一次保存整包**」的用户体验与合规要求（绝不拆成碎片包诱导多次保存，不隐藏文件刷停留）。
- 新手只需转存一次整个根目录即可覆盖手机、全部穿戴平台与教程。

## 3. VPS `/opt/quark-sync` 建议改动（仅 diff 草案，待确认）

当前 `/opt/quark-sync` 已包含 `phone` / `wear` / `installer` / `vivo` / `zepp`。如后续决定升级为分层目录，仅需调整目标目录映射变量（不改变下载源、校验与 webhook 触发逻辑）：

```diff
 # /opt/quark-sync/config.env (建议草案，尚未写入生产)
-QUARK_TARGET_DIR="/口袋车控"
-QUARK_ARCHIVE_DIR="/口袋车控/archive"
+QUARK_TARGET_DIR="/口袋车控-腕上车控/01-全套最新安装包"
+QUARK_ARCHIVE_DIR="/口袋车控-腕上车控/99-历史稳定版快照"
+QUARK_README_FILE="/opt/quark-sync/assets/00-先看我-安装与选包说明.md"
```

## 4. 风险与回滚预案

- **风险**：调整目录层级时，若旧分享链接指向的是子目录而非根目录，需确保外层分享 ID `d3dd8ef1cf7a` 绑定在根目录 `/口袋车控-腕上车控`。
- **灰度与回滚**：先保留原目录 48 小时，确认新目录 webhook 触发与 30 分钟对账均返回 OK 后再迁移归档；若异常，恢复 `config.env` 原路径并执行一次手动对账即可秒级回滚。

## 5. 合规红线核查

- ✅ **不强制 / 不延迟自动升级**：安装助手「立即更新」主按钮与 `car.otrong.com` 直链逻辑零改动。
- ✅ **不拆包刷转存 / 不藏文件刷停留 / 不诱导重复保存**：全套最新包平铺于同一目录，一次转存即得。
- ✅ **透明文案**：公开说明「保存整包可免费支持作者持续维护」。
- ✅ **不采集 PII**：`/quark?src=...` 仅按日聚合渠道计数，零 IP / Cookie / 账号记录。
