# 领域词汇表（GLOSSARY）

本表定义口袋车控（`pocket-car-control`）跨端代码、文档与架构决策记录（[ADR](docs/adr/README.md)）统一使用的核心领域术语。新增类、方法、协议字段或测试时请优先沿用以下命名，避免同义混用。

## 一、产品端与发布通道

| 术语 | 代码 / 标签标识 | 定义 |
| --- | --- | --- |
| **手机伴侣（Phone Companion）** | `android/app` · `phone-v*` | Android 手机端主工程（包名 `com.otrong.carcontrol.phone`），托管车主已绑定的车企官方小组件，承担车况解析、动作派发、蓝牙靠近钥匙、语音/快捷磁贴入口与穿戴通信中枢。 |
| **Watch 原生表端** | `android/watch` · `wear-v*` | 面向 Android / Wear OS / 双引擎全智能表标准模式的原生 APK（`wrist-car-control-watch.apk`），通过经典蓝牙 SPP + `WatchFraming` 与手机通信。 |
| **Vela 快应用表端（Band / Lite）** | `band` · `wear-v*` | 面向小米 Vela 手环与手表的快应用包，构建产出完整版（`wrist-car-control.rpk`）与面向低存储老设备的精简版（`wrist-car-control-lite.rpk`）。 |
| **蓝河表端（BlueOS Watch）** | `vivo/watch` · `wear-v*` / `vivo-v*` | 面向 vivo / iQOO 蓝河手表的快应用（包名 `com.otrong.carcontrol.vivo`），通过 BLE GATT 分片邮箱（`0xA1`/`0xA2`/`0xB4`）直连手机伴侣。 |
| **华米表端（Zepp OS Mini Program）** | `zepp` · `zepp-v*` | 面向 Amazfit 手表的 Zepp OS 2.0–5.0 小程序与 `app-side` 伴生桥接服务（`.zab`），通过手机本地回环桥接 `BandMessage` v1。 |
| **车控安装助手（Installer）** | `android/installer` · `installer-v*` | 独立的 Android 选包与侧载辅助应用（独立包名与签名证书），负责型号识别、Vela SPP V1 直推与 Watch 无线 ADB 安装。 |

## 二、品牌适配与官方小组件宿主

| 术语 | 代码标识 | 定义 |
| --- | --- | --- |
| **官方小组件宿主（Widget Host）** | `GalaxyWidgets` · `AppWidgetHostView` | 手机伴侣在本地持有的系统级 `AppWidgetHost`。口袋车控只渲染与点按车主已在车企官方 App 登录绑定的桌面小组件，不接触车企云端接口。 |
| **内置品牌（Built-in Brand）** | `GALAXY` / `LYNKCO` / `GEELY` / `ZEEKR` | 编译期内置在主包中的 4 个早期深度适配品牌标识。 |
| **在线品牌包（BrandPack）** | `brand-packs/*.json` · `*.brandpack` | 以声明式 JSON 描述小组件 Provider、车况字段选择器、动作槽位与图标指纹，经 ECDSA P-256 私钥签名后按需下发的品牌扩展包（品牌扩展的数据 Seam）。 |
| **槽位（Slot）** | `mapped` / `available` / `blocked` | 车企小组件或穿戴表盘上的单个可控功能位。`mapped` 表示已映射的槽位序列，`available` 表示当前满足准入可触发的子集，`blocked` 记录不可点原因。 |
| **标准车控动作（CarAction）** | `CarAction`（26 项 wire ID） | 跨端统一的动作枚举（如 `lock`、`climate`、`window_vent`、`trunk`、`find`、`sentry`、`li_*`、`lynk_*`）。 |
| **控制方向（ControlDirection）** | `lock` / `unlock` · `open` / `close` | 有状态开关或车锁的目标动作方向。当启用开关状态校验（`switchStateCheck`）且方向未知时，除无状态点按动作外禁止盲发。 |
| **无状态点按动作（Stateless Tap）** | `tapActions` | 官方小组件上不暴露开/关当前态、仅支持单次触发切换的槽位集合；穿戴端对其免除 `open`/`close` 方向前置要求。 |
| **前台拉起模式（Foreground Launch）** | `foregroundLaunch: true` | 官方小组件点击绑定为 `PendingIntent.getActivity` 的品牌模式；执行控车时需拉起官方 App 前台页面，锁屏下可进入 60 秒解锁续发队列。 |
| **同槽位自动二次点按（Double-Tap Confirm）** | `doubleTapConfirm` | 针对部分官方小组件（如小米汽车前后备箱）首次点击仅在组件内弹出防误触提示、需在短窗口内二次点击同一槽位才真正下发的兼容策略。 |
| **瞬态提示保活窗（Transient Tip / Settling Window）** | `shouldTreatAsExternalTransientTip` | 官方小组件点按后短暂隐藏更新时间、显示「再按一次/指令发送中」等临时文案的窗口期；解析层在此期间保留上一帧有效车况，防止穿戴端闪现「暂无车况」。 |

## 三、车控派发与穿戴协议

| 术语 | 代码标识 | 定义 |
| --- | --- | --- |
| **车控派发路由器（ActionRouter）** | `ActionRouter` | 统一收敛穿戴、手机原生座舱、快捷磁贴、米家语音、蓝牙钥匙与外部自动化入口的准入、授权、派发、观察与回执核心。 |
| **两阶段确认令牌（Prepare / Execute Token）** | `prepare` → `token`（36 字符 UUID）→ `execute` / `cancel` | 穿戴端发起控车时先发 `prepare`，手机校验准入后签发单次有效、带 TTL 的 36 位 `token`；穿戴端完成弹窗确认或长按蓄力后再发 `execute` 消费该令牌，息屏或关闭弹窗则发 `cancel` 作废。 |
| **穿戴触发模式（Trigger Mode）** | `dialog` / `long_press` | `dialog` 为点按弹出全屏二次确认卡片；`long_press` 为按住槽位蓄力满 `700ms`（5 步 × `140ms`）后自动衔接 `prepare` → `execute`。 |
| **穿戴协议（BandMessage v1）** | `BandMessage` · `v: 1` · `MAX_BYTES = 2048` | 手机与全部穿戴端（Watch、`band`、`vivo`、`zepp`）共用的 UTF-8 JSON 报文契约（基准样例见 [`protocol/band-message-v1-fixtures.json`](protocol/band-message-v1-fixtures.json)）；单包上限 2048 字节，超限时按固定降级序裁剪非核心可选字段。 |
| **穿戴会话状态机（Wear Garage Session Core）** | `protocol/wear-garage-session-core.mjs` | `vivo` 与 `zepp` 共用的纯 ES2015 协议与交互会话状态机单一事实源，经 `scripts/sync-wear-session-core.mjs` 同步并由构建门禁校验零漂移。 |
| **表盘定制快照（Dial Config）** | `dial`（`rev`/`car`/`scale`/`hero`/`evKm`/`bars`/`title`/`meta`/`slots`） | 手机端「表盘定制工坊」下发给穿戴端的布局偏好，控制字号档位（`S`/`M`/`L`）、主读数（总续航或电量百分比 `elec_pct`）、油电分项条、标题显隐与 4/5 键槽位数。 |

## 四、蓝牙靠近钥匙

| 术语 | 代码标识 | 定义 |
| --- | --- | --- |
| **靠近决策引擎（CarProximityEngine）** | `CarProximityEngine` | 纯逻辑深度模块：基于 BLE RSSI 滑动窗口滤波、解锁/落锁双阈值回差（Hysteresis）、离开确认窗与冷却时间判定靠近解锁与离车落锁。 |
| **靠近监测运行时（ProximityMonitorRuntime）** | `ProximityMonitorRuntime` | 统一管理时段门控、车载经典蓝牙在车内抑制、屏幕/电源状态与 WakeLock 预算的后台运行时基座。 |
| **车图像素签名（Car Image Fingerprint）** | `px_<12chars>` | 对官方小组件提取出的真车图做确定性像素采样哈希，用于检测官方 App 换车或改版，同时避免跨版本 Bitmap 重编码造成蓝牙钥匙误失效。 |
