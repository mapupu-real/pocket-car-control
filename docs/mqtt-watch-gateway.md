## 当前网关协议（优先于下文旧版示例）

MQTT 使用 cleanSession=true，沿用手机 clientId，每次连接重新订阅；忽略 retained 投递。命令发布方必须使用 retain=false。不要离线排队或重试物理动作。

|动作|必要条件|
|---|---|
|TEST|仅回执和状态，不点击|
|CLIMATE / FIND|原空调 / 寻车控制就绪|
|LOCK / UNLOCK|车锁槽分别为 lock / unlock|
|TRUNK|后备箱槽 ready|
|WINDOW_VENT|微开槽 open；WINDOW_OPEN 全开仍拒绝|
|WINDOW_CLOSE|现有关闭槽 close|
|HEAT_ON / HEAT_OFF|升温槽分别为 open / close|

依次校验结构、签名、时间、白名单、允许车控、id/nonce 防重放，再校验高风险开关、在途与同动作 10 秒冷却、槽位就绪及方向。MQTT 方向检查不受本地状态检查设置影响。解锁和后备箱另需打开「允许高风险动作（解锁/后备箱）」；默认关闭，事件日志标记高风险。TEST 不受冷却限制。冷却记录只在进程内保存，进程重启后重新计时。

密码与共享密钥使用 Android Keystore AES-GCM 分字段加密。首次加载时将旧值加密并回读校验，然后在同一次提交中删除明文键。保存时清理首尾空白；密钥输入框留空保留原值。旧配置默认沿用 TCP。外网使用时打开 TLS，填写与证书匹配的域名和监听端口（通常为 8883）。使用系统信任链和主机名校验，失败不降级。

# MQTT 远程指令入口（Apple Watch 控车网关）设计说明

目标：在 fork 的安卓端新增一个带签名校验的 MQTT 指令入口，复用现有银河小组件车控派发链路。
Apple Watch / iPhone 端不在本仓库范围内；只约定主题与签名格式。

## 1. 现有派发链路与校验点

语音入口的现状（`MiHomeNotificationListener` → `GarageApp` → `ActionRouter`）：

1. `MiHomeNotificationListener.onNotificationPosted` 只接受 `com.xiaomi.smarthome`（及小布）来源，读取通知文本。
2. `GarageApp.onVoiceNotification` → `VoiceIngress.receive`：来源白名单、通知时间 ≤ 30 秒、按通知 key 去重、同动作 5 秒合并；`MiHomeVoice.parse` 把指令码映射成 `VoiceAdapter.Proposal`。
3. `ActionRouter.onVoiceProposal` → `routeMiHome`：
   - `resolveVoiceControl` 解析动作和方向；
   - `voiceBlockedReason` 检查总开关 `isArmed()`、在途车控 `controlPause()`、按钮可用性 `control.blockedReason()`；
   - 方向校验：`proposal.directionBlock(control.wearDirection())`（`switchStateCheckEnabled` 默认开启）；
   - 二次确认：若该动作开启了语音确认，`confirmations.requestMiHome` 等待手机确认；否则直接派发；
   - 银河（`brand.controls != null`）：`confirmLi` →（可选强制刷新）→ `dispatchLi` → `executeDispatchControl` → `clickAuthorizedControl` 唯一一次点击，`ControlDispatches` 保证同一功能在途互斥；
   - 回执：`app.reportMiHomeControl(...)` 写入事件与最近结果。
4. 官方卡片出现二次确认时由现有 `ConfirmationCoordinator` / `ActionRouter` 逻辑提示在手机处理。

关键结论：不能复用 `MiHomeVoice`（来源与格式不匹配），但可以直接复用 `ActionRouter` 的
`resolveVoiceControl` + `voiceBlockedReason` + 方向校验 + `confirmLi` + `ControlDispatches`。
仅需新增一个包内可见的 `ActionRouter.onMqttCommand(...)` 入口，使用现有 `LegacyEntry.PHONE_WIDGET`
作为传输标识（其 `sourceReady` 只要求 `!brand.readOnly()`，`executeDispatchControl` 内部仍会再次校验
`isArmed()` 和在途状态），不修改品牌适配、不改 `MiHomeVoice`、不改 `Confirmation`。

## 2. 新增/修改文件

新增（包 `com.otrong.carcontrol.phone`）：

| 文件 | 职责 |
| --- | --- |
| `MqttProtocol.java` | 纯 Java：主题常量、JSON 命令解析、HMAC-SHA256 校验、时间窗/白名单校验、签名规范串、结果/状态 JSON 构造辅助。 |
| `MqttReplayGuard.java` | 纯 Java：已见 `id` / `nonce` 缓存（TTL 10 分钟，有界），支持序列化恢复，跨服务重启防重放。 |
| `MqttCommandProcessor.java` | 纯 Java 准入状态机：验签 → 时间窗/白名单 → 总开关 → 防重放 → 动作映射（TEST/CLIMATE/FIND/LOCK/WINDOW_CLOSE）→ 调用注入的 `Dispatcher` 并把结果映射为 `dispatched/rejected/unknown`。可单测。 |
| `MqttStateBuilder.java` | 纯 Java：由 `VehicleStatus`、当前解析出的控件与 4 个槽位生成 `galaxy_e5/state` JSON。 |
| `MqttGatewayConfig.java` | 设置页字段读写（`garage` SharedPreferences：host/port/username/password/sharedSecret/enabled）。 |
| `MqttGateway.java` | `GarageApp` 持有的协调器：消息入口、结果/车况发布、状态机（已连接/重连中/已停用）、启动/停止服务。 |
| `MqttGatewayService.java` | 前台服务 + Eclipse Paho `MqttAsyncClient`：出站 TCP、自动重连、遗嘱 `offline`、上线 `online`、订阅 `cmd`、QoS1 发布。 |

修改：

| 文件 | 改动 |
| --- | --- |
| `ActionRouter.java` | 只新增 `onMqttCommand(...)`，复用现有解析、方向校验、总开关/在途校验、`confirmLi` 与回执记录。 |
| `GarageApp.java` | 创建 `MqttGateway`；`onWidgetChange` 时触发状态发布；暴露 `mqttEnabled()` / `appendEvent`。 |
| `SettingsPageController.java` | 新增“远程网关 / MQTT 网关”设置行与配置对话框（host/port/用户名/密码/共享密钥/启用开关 + 状态）。 |
| `AndroidManifest.xml` | 声明 `MqttGatewayService`（`foregroundServiceType="specialUse"`）与 `FOREGROUND_SERVICE_SPECIAL_USE` 权限。 |
| `app/build.gradle` | 新增 Paho MQTT 客户端依赖；debug 构建使用 `applicationIdSuffix ".mqtt"` 与 `versionNameSuffix "-mqtt"`。 |
| `src/debug/AndroidManifest.xml` | 仅 debug 覆盖应用名“口袋车控 MQTT”，便于与官方版区分。 |

测试：`app/src/test/.../MqttGatewayTest.java`（JVM 单测，mock Dispatcher 统计点击次数，不触发真实车控）。

## 3. 协议约定

主题（`galaxy_e5/` 前缀）：

- `galaxy_e5/cmd`：订阅，指令 JSON。
- `galaxy_e5/result`：发布，回执 JSON `{id, status, reason}`，`status ∈ dispatched|rejected|unknown`。
- `galaxy_e5/state`：发布，车况 JSON，retain，QoS1；小组件更新与 TEST 指令时各发一次。
- `galaxy_e5/availability`：`online`/`offline`，retain；上线时主动发 `online`，遗嘱发 `offline`。

指令 JSON：

```json
{"id":"cmd-001","action":"CLIMATE","timestamp":1766500000000,"nonce":"a1b2c3","hmac":"<hex>"}
```

- 签名规范串：`id + "\n" + action + "\n" + timestamp + "\n" + nonce`（UTF-8）。
- `hmac`：共享密钥为 key 的 HMAC-SHA256，小写十六进制；比较使用常量时间比较。
- `timestamp`：Unix 毫秒（10 位整数按秒自动换算为毫秒）；与手机时间差超过 30 秒拒绝。
- `id` / `nonce`：1–64 字符 `[A-Za-z0-9._-]`；重复的 `id` 或 `nonce` 拒绝（最近 10 分钟持久缓存，重启后仍生效）。
- 动作白名单（v1）：`TEST`、`CLIMATE`、`FIND`、`LOCK`（要求卡片当前存在“上锁”方向按钮）、`WINDOW_CLOSE`（要求关闭方向按钮）。
- 明确未开放：`UNLOCK`、`TRUNK`、`WINDOW_OPEN`、`WINDOW_VENT`，拒绝原因注明“未开放”；其他未知动作返回未知动作。
- 校验顺序：JSON 合法性 → 字段 → HMAC 验签 → 时间窗 → 动作白名单 → 总开关（`isArmed()`，关闭时包括 TEST 在内全部拒绝）→ 防重放记录 → 派发。任一失败均为 `rejected`，Dispatcher 调用次数为 0。
- 所有派发结果由 `ActionRouter` 回传：`dispatched` → dispatched；`unknown` → unknown；其余（blocked/confirm 等）→ rejected 并附原因。
- 银河内置品牌走现有 `dispatchControl(new AuthorizedTarget(LegacyEntry.PHONE_WIDGET, ...))`（`brand.controls == null`）；外部图标控件品牌走 `confirmLi` 异步回调；语音手机二次确认开启的动作直接拒绝并说明，避免进入仅米家通知可用的确认流程。官方小组件二次确认仍由现有派发观察逻辑处理。

`state` JSON 字段：`rangeKm`、`batteryPercent`、`parked`（`motion` 为“已驻车”）、`motion`、`slots`（4 项，含 `slot/action/label/direction/ready`）、`widgetUpdatedAt`、`widgetUpdatedLabel`、`publishedAt`。空值输出 `null`，不猜测。

## 4. 共存与签名方案（applicationIdSuffix）

自构建包使用本机开发证书，与官方发布包签名不同，同 `applicationId` 无法覆盖安装。

- 方案 A（不换包名）：必须卸载官方版才能装 fork 包。会丢失官方已绑定的小组件卡片、车控授权与已调好的官方卡片配置，违背“保留官方版”要求。**不采用。**
- 方案 B（debug 构建 `applicationIdSuffix ".mqtt"`）：应用 ID 为 `com.otrong.carcontrol.phone.mqtt`，与官方版并存：
  - 利：官方版与已绑定小组件、米家语音原样保留；fork 版独立进程、独立 `AppWidgetHost` 绑定、独立通知监听组件与授权，互不覆盖；`${applicationId}.updates` 等 provider authority 自动适配；设置页版本号显示 `-mqtt`，应用名区分。
  - 弊：fork 版是全新应用数据，需要重新绑定一张银河中号卡并重新点“允许车控”；同一手机有两份通知监听/桌面图标。
  - 双触发控制：fork 版首次安装所有开关默认关闭，**米家语音默认关闭**（`miHomeVoiceEnabled` 默认 false），只由官方版处理米家语音/小爱；fork 版仅走 MQTT 入口，不会与官方版同时响应米家通知。不要手动打开 fork 版的米家语音。
- **采用方案 B。**

## 5. NAS 侧（只交付配置，不操作 NAS）

`deploy/mosquitto/` 提供 QNAP Portainer Stack 可用的 `docker-compose.yml` 与 `mosquitto.conf`：
仅映射 `192.168.1.228:1883:1883`（局域网地址，不新增公网端口），`allow_anonymous false`，
密码文件与数据目录挂载到 `/share/Container/mosquitto/`，持久化开启，并附创建用户与验证命令。

## 6. 验证计划

- JVM 单测：验签成功/篡改、过期/超前、重放 id/nonce、白名单及未开放动作、总开关关闭、TEST 零点击、CLIMATE/FIND 一次派发、dispatch 结果映射。
- Android 构建：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`。
- 真机（由用户执行）：安装 fork APK，重新绑定银河中号卡并“允许车控”，在设置页填 NAS Mosquitto 参数并启用，确认状态“已连接”且 `galaxy_e5/availability=online`；用 hmac 工具发 `TEST` 验证 `state` 与 `result`，再验证一次 `FIND` 或 `LOCK`。
