# 口袋车控（pocket-car-control）主干优化实施方案

本文档基于 `zjs215/pocket-car-control` 主干提交 `main @ 3f0dc46`（手机端 `0.6.24 / versionCode 192`、穿戴端 `0.6.11 / versionCode 135`、安装助手 `0.6.1 / versionCode 86`）制定，可直接存入 `docs/architecture/` 作为分阶段重构与工程治理的执行蓝图。

## 1. 实施原则与并行开发约束

所有优化改动严格遵循仓库《并行开发与统一发布规范》的四条边界，确保重构期间不阻塞日常品牌适配与常规发车：

1. **开发 PR 与发版彻底解耦**：以下所有优化 PR 均只修改源码、构建配置、脚本或单测，严禁在功能/重构 PR 中递增 `build.gradle`、`manifest.json`、`lite-version.json`、`package.json` 版本号，严禁修改 `CHANGELOG.md` 或手动打 Tag。
2. **热点文件单窗收口**：涉及 `.github/workflows/publish-release.yml`、`scripts/publish-cf-pages.ps1`、`scripts/build-brand-center.ps1` 的改动合并在单一独立窗口（PR-2）一次性合入，避免与品牌攒批上线冲突。
3. **覆盖升级零断代**：涉及签名配置、构建变体（`debug` 切 `release`）或 R8 混淆的改动，合入前必须使用线上已发布正式包做真机/模拟器覆盖升级实测，确保 `applicationId`、签名证书指纹、`SharedPreferences`（`garage.xml`）、`files/brand-packs/`、已绑定 `appWidgetId` 及系统通知监听授权（`com.garage.bandcontrol.MiHomeNotificationListener`）100% 无损继承。
4. **体积预算硬门禁**：所有改动须持续通过 `scripts/build.ps1 -FailOnSizeBudget` 门禁（手机端 `<= 6 MB`、Watch `<= 4 MB`、Vela 完整版 `<= 1536 KB`、Vela Lite `<= 512 KB`）。

## 2. 分批推进路线图（PR 切分矩阵）

建议将全部优化拆分为 **6 个边界正交、可独立验证与回滚的 PR**，按「先止血去冲突 → 再加固安全与性能基线 → 最后渐进拆解大类」的顺序推进：

| 批次 | 优先级 | 目标主题 | 涉及文件范围 | 触碰发版热点 | 预估风险与收益 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **PR-1** | P0 | 安装助手 CI 路径断裂修复与签名连续性加固 | `android/installer/build.gradle`、`.github/workflows/build.yml`、`.github/workflows/publish-release.yml` | 是（仅 `installer` 分支与归档路径） | 低风险；直接修复 `channel=installer` 发版报错及 CI 漏传助手产物的现存缺陷 |
| **PR-2** | P1 | 品牌包清单自动发现与 Cloudflare 镜像活跃拉取 | `scripts/Get-ActiveBrandPacks.ps1`（新增）、`scripts/build.ps1`、`scripts/build-brand-center.ps1`、`scripts/publish-cf-pages.ps1`、`.github/workflows/publish-release.yml`、`.github/workflows/release-cf.yml` | 是（建议冻结窗口一次合入） | 低风险；彻底消灭 4 处品牌硬编码冲突源，解除镜像部署 15 分钟超时隐患 |
| **PR-3** | P0 | Android 三端切换正式 `release` 变体与 R8 加固 | `android/app/build.gradle`、`android/app/proguard-rules.pro`、`android/watch/build.gradle`、`android/watch/proguard-rules.pro`、`android/installer/build.gradle`、`scripts/build.ps1`、`scripts/build-installer.ps1`、`.github/workflows/publish-release.yml` | 是 | 中风险（需核对 R8 keep 规则与覆盖安装）；消除生产包 `debuggable=true` 与 `BuildConfig.DEBUG=true` 安全隐患并缩减包体积 |
| **PR-4** | P1 | `BrandPackStore` 密钥分级缓存与主线程图标 I/O 治理 | `BrandPackStore.java`、`BrandIcons.java`、`MainActivity.java`、`OnlineThemePicker.java`、`GarageApp.java` 及配套单测 | 否 | 低风险；消除安装时双倍全盘验签与 `onResume` 主线程同步 SHA-256 读盘解码，收紧试装密钥越权覆盖面 |
| **PR-5** | P1 | Vela 完整版与 Lite 版 98% 重合样式同源抽取 | `band/src/common/garage-base.css`（新增）、`band/src/pages/garage/index.ux`、`band/src/pages/garage/lite.ux` | 否 | 低风险；消除超 1100 行重复内联 CSS，防止圆表边距或双屏布局修改在双端漏同步 |
| **PR-6** | P1–P2 | 双蓝牙钥匙服务底座收敛与 `MainActivity` 卡片控制器拆分 | `GalaxyProximityService.java`、`LynkKeyService.java`、`ProximityMonitorRuntime.java`（新增）、`MainActivity.java` 及新增 `ui/*Controller.java` | 否 | 中风险（可拆为 2–3 个小 PR 渐进合入）；削减 ~900 行重复状态机代码，将 `MainActivity` 从 3464 行收敛至 ~600 行 |

## 3. 各批次详细技术方案与改造蓝图

### 3.1 PR-1：安装助手 CI 路径断裂修复与签名连续性加固（P0）

#### 现状问题定位
1. **发版拷贝路径断裂**：`scripts/build-installer.ps1:25-28` 强制要求输出与输入隔离，产物实际输出至 `artifacts/installer-v<instVer>/wrist-car-control-installer.apk`；但 `.github/workflows/publish-release.yml:158-159` 在 `installer` 分支仍从 `artifacts/v<velaVer>/wrist-car-control-installer.apk` 拷贝，触发该通道发版会直接报文件不存在。
2. **主干 CI 归档失效**：`.github/workflows/build.yml:73` 配置为 `artifacts/v*/pocket-car-control-installer.apk`，目录前缀与包名均不匹配，导致每次构建均未归档助手产物。
3. **助手缺少固定签名绑定**：`android/installer/build.gradle:20-32` 未声明 `signingConfigs`，在 GitHub Actions 临时 Runner 上构建时会回退到随机生成的 `~/.android/debug.keystore`，导致用户无法跨版本覆盖安装（`INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES`）。

#### 前置核验（动手前必查）
先下载线上最新稳定版 `installer-v*` 中的 `wrist-car-control-installer.apk`，执行以下命令确认线上存量安装助手的签名证书指纹：

```powershell
apksigner verify --print-certs wrist-car-control-installer.apk
```

- 若 SHA-256 指纹与 `brand-packs/release-app-links.json` 中的正式证书一致（即此前由本地正式环境打包上传），直接在 `android/installer/build.gradle` 绑定 `.local/companion.p12` 即可无缝覆盖升级。
- 若线上旧版曾由某把独立密钥签发，需将该密钥纳入 GitHub Secrets 或在发版说明中明确一次性卸载重装提示后再切入 `companion.p12`。

#### 具体代码改动
1. **`android/installer/build.gradle`**：对齐 `app` 与 `watch` 的 `.local/companion.p12` 签名加载逻辑：

```groovy
def workspace = projectDir.parentFile.parentFile
def signing = new Properties()
def signingFile = new File(workspace, '.local/signing.properties')
if (!signingFile.isFile()) {
    throw new GradleException('Run scripts/prepare.ps1 to create the matching Android and Vela signing files.')
}
signingFile.withInputStream { signing.load(it) }

android {
    // ... 保持既有 defaultConfig ...
    signingConfigs {
        localPair {
            storeFile new File(workspace, '.local/companion.p12')
            storeType 'PKCS12'
            storePassword signing.getProperty('password')
            keyAlias 'bandcontrol'
            keyPassword signing.getProperty('password')
        }
    }
    buildTypes {
        debug {
            signingConfig signingConfigs.localPair
        }
    }
}
```

2. **`.github/workflows/publish-release.yml`（L153-161）**：修正 `installer` 分支取包目录，并补充 `apksigner` 证书指纹校验：

```powershell
'installer' {
  $version = $instVer.name
  $tag = "installer-v$version"
  $title = "车控安装助手 $version（构建号 $($instVer.code)）"
  $latestFlag = $false
  $instDir = "artifacts/installer-v$version"
  Copy-Item -LiteralPath (Join-Path $instDir 'wrist-car-control-installer.apk') -Destination $stage
}
```

3. **`.github/workflows/build.yml`（L70-75）**：修正 CI Artifact 路径：

```yaml
          path: |
            android/watch/build/outputs/apk/debug/watch-debug.apk
            band/dist/*.rpk
            artifacts/installer-v*/wrist-car-control-installer.apk
            artifacts/installer-v*/SHA256SUMS.txt
            artifacts/v*/SHA256SUMS.txt
```

### 3.2 PR-2：品牌包清单自动发现与 Cloudflare 镜像活跃拉取（P1）

#### 现状问题定位
1. **品牌列表 4 处硬编码**：`scripts/build.ps1:46-52`、`scripts/build-brand-center.ps1:15-19`、`.github/workflows/publish-release.yml:131` 与 `:151` 重复维护了 18+1 个 `.brandpack` 清单。每次品牌升版（如 `deepal-v3` 升 `deepal-v4`）或新增品牌，极易漏改或引发多分支合并冲突。
2. **镜像同步全量串行重下**：`.github/workflows/release-cf.yml:53-69` 每次遍历 `>= 0.4.0` 的全部历史 Release 串行下载所有二进制包，受限于 `timeout-minutes: 15` 与 Cloudflare Pages 单次部署文件数/体积配额，随版本增长存在断流风险；而 `publish-cf-pages.ps1:190-191` 生成 `/updates/latest.json` 实际仅消费最新活跃标签（`$activeTags`）。

#### 具体改造设计
1. **新增 `scripts/Get-ActiveBrandPacks.ps1` 单一发现入口**：
   - 自动扫描 `brand-packs/*.json`（排除 `release-app-links.json`）。
   - 解析每个规则 JSON 的 `id`（转小写作为文件名前缀，或以 JSON 文件基名 `<slug>` 为准）与 `version`，推导目标签发包路径 `brand-packs/<slug>-v<version>.brandpack`。
   - 返回结构化对象：`Slug`、`BrandId`、`Version`、`JsonPath`、`PackFileName`、`PackPath`、`IsSigned`（`Test-Path $PackPath`）。
   - **兼容待签发规则**：当 `-SignedOnly` 开启时（用于 `build.ps1` 与 `publish-release.yml`），自动收集所有 `IsSigned -eq $true` 的 `.brandpack`（天然兼容 `jiyue-v2` 等先合规则、后签发包的场景），同时校验若同品牌存在旧版残留 `.brandpack` 但当前 `version` 未签发时给出明确告警。
2. **改造 3 个调用方**：
   - `scripts/build.ps1`、`scripts/build-brand-center.ps1`、`.github/workflows/publish-release.yml` 全部改为调用 `& ./scripts/Get-ActiveBrandPacks.ps1 -SignedOnly`，彻底移除硬编码字符串列表。
3. **`release-cf.yml` 按活跃版本收敛下载**：
   - 在下载阶段先用 `gh api --paginate "repos/$repo/releases?per_page=100"` 一次性在内存中拉取 Release 元数据列表（仅 JSON，不下载资产）。
   - 按语义化版本降序选出：**1 个最新 `companionTag`（`v*`）**、**1 个最新稳定 `installerTag`（`installer-v*`）**、**1 个最新稳定 `phone-v*`**、**1 个最新稳定 `wear-v*`** 以及 **1 个最新非草稿 `vivo-v*`**（若版本号高于 `companionTag` 则纳入活跃集）。
   - 仅对这 3–5 个活跃标签执行 `gh release download`，将镜像同步耗时稳定控制在 1–2 分钟以内，不再随历史发版次数线性膨胀；历史归档链接在静态页直接指向 `https://github.com/zjs215/pocket-car-control/releases`。

### 3.3 PR-3：Android 三端正式 `release` 构建变体与 R8 安全加固（P0）

#### 现状问题定位
- `scripts/build.ps1:13` 与 `publish-release.yml:130,150` 直接将 `:app:assembleDebug`、`:watch:assembleDebug` 的产物作为正式版发布。
- 生产 APK 合并后的 `AndroidManifest.xml` 带有 `android:debuggable="true"`（允许非 Root 设备通过 `adb shell run-as` 读取应用私有配置、授权卡 ID 与蓝牙钥匙配对状态，或挂载 JDWP 调试器），且 `BuildConfig.DEBUG` 恒为 `true`，导致 `BrandCatalog.java:194` 的本地明文 HTTP 拦截在生产包中失效。

#### 具体改造设计
1. **三端 `build.gradle` 职责分离（`debug` vs `release`）**：
   - `debug` 变体：仅用于本地开发与 `themePreviewPort` / `brandPreviewPort` 本地回环预览，保留 `BuildConfig.DEBUG == true`。
   - `release` 变体：显式配置 `signingConfig signingConfigs.localPair`、`debuggable false`、`minifyEnabled true`、`shrinkResources true`，固定注入生产 `https://otrong.com/...` 目录常量，且**不挂载** `.local/android-res` 调试资源目录。
2. **定制最小化 `proguard-rules.pro`（防止 R8 误裁关键入口）**：
   - **手机端 `android/app/proguard-rules.pro`**：

```proguard
# 保留小米穿戴本地 AAR 全部公开/回调接口与 Parcelable/序列化字段
-keep class com.xiaomi.xms.wearable.** { *; }
-dontwarn com.xiaomi.xms.wearable.**

# 保留历史兼容组件别名与通知监听、快捷磁贴子类（Manifest 直接引用）
-keep public class com.garage.bandcontrol.** { *; }
-keep public class com.otrong.carcontrol.phone.QuickTiles$* { *; }

# 保留行号与源文件信息以便脱敏崩溃日志定位
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
```

   - **安装助手 `android/installer/proguard-rules.pro`**：保留 `com.github.osservatorionessuno.**`（`libadb-android-bc`）与 `org.bouncycastle.**` 的 JCA Provider 注册类，并开启 `-dontwarn org.bouncycastle.**` 中 Android 未引用的桌面 JNDI 可选类。
3. **构建与验签脚本切换**：
   - `scripts/build.ps1` 增加 `-Variant` 参数（默认 `Release`，开发单测同时跑 `testReleaseUnitTest` 与 `lintRelease`），输出路径指向 `build/outputs/apk/release/app-release.apk` 与 `watch-release.apk`。
   - 在 `scripts/build-brand-center.ps1` 的 `-ApkPath` 校验步骤中追加一行 `aapt dump badging` / `xmltree` 断言：**正式 Release 模式下若检测到 `android:debuggable(0x0101000f)=(type 0x12)0xffffffff` 则直接抛错阻断发版**，形成永久防回退护栏。

### 3.4 PR-4：`BrandPackStore` 密钥分级缓存与主线程 I/O 治理（P1）

#### 现状问题定位
1. **平权试装公钥与重复验签开销**：`BrandPackStore.java:28-34` 中 5 把 EC P-256 公钥全部拥有相同的全局信任权限，无 `kid` 索引与品牌/版本作用域隔离；且 `install()`（`prepare()` + `commit()`）会连续两次调用 `installed()` 遍历磁盘上全部 19 个 `.json` 文件并重复调用 `KeyFactory.getInstance("EC").generatePublic(...)` 验签。
2. **UI 主线程同步读盘校验与二次解码**：`MainActivity.java:313-322` 的 `brandIcon()` 在每次 `onResume()`（L385）和设置摘要刷新（L1079）时，在主线程同步读取图标完整字节做 SHA-256 校验（`BrandIcons.verifiedCached`），紧接着又调 `BitmapFactory.decodeFile` 二次读盘解码，无内存缓存。
3. **裸线程散落**：`MainActivity.java:1148` 与 `OnlineThemePicker.java:109` 直接 `new Thread(...).start()`，未绑定统一的线程池管理。

#### 具体改造设计
1. **`BrandPackStore` 公钥静态预编译 + 信封 `kid` 分级 + 文件指纹缓存**：
   - 定义 `TrustedKey(String kid, PublicKey publicKey, Set<String> allowedBrands, int maxPackVersion)`：类加载时一次性完成 Base64 解码与 `PublicKey` 构造；正式发布密钥 `allowedBrands = Set.of("*")`；历史试装密钥按实际签发过的品牌（如萤火虫、智己试装期）收敛 `allowedBrands` 或 `maxPackVersion`，防止任意一把历史试装私钥跨品牌签发高版本覆盖包。
   - 信封 JSON 支持可选 `"kid"` 字段（旧包无 `"kid"` 时仍按序回退匹配，新签发脚本 `scripts/sign-brand-pack.ps1` 自动写入公钥 SHA-256 前 8 位作为 `kid`），实现单次 ECDSA 验签命中。
   - 在 `BrandPackStore` 实例内维护 `Map<String, CachedPack>`（键为 `id`，记录磁盘文件 `lastModified`、`length` 与已验签 `BrandPack`），只要文件未变则直接命中内存，将 `prepare() + commit()` 的 38 次磁盘验签降至 **1 次（仅验待安装新包）**。
2. **`BrandIcons` 内存 `LruCache` 与异步预热**：
   - 增加 `android.util.LruCache<String, Bitmap>`（键为 `pack.id() + ":" + pack.iconSha256()`，容量约 `2 MB`）。
   - `MainActivity.brandIcon()` 优先从 `LruCache` 同步取图构造 `BitmapDrawable`；未命中时先返回首字母占位图（`brandInitialIcon`），交由 `GarageApp.ioExecutor()` 后台完成 `verifiedCached` + `decodeFile` 后写回缓存并刷新 `TextView` 图标，彻底清空 `onResume()` 主线程磁盘 I/O。
   - 在 `GarageApp.commitBrandPack()` / `repairBrandIcon()` 成功后主动失效对应品牌缓存键。
3. **统一受控 I/O 线程池**：
   - 在 `GarageApp` 内提供共享 `ExecutorService ioExecutor`（2 个守护工作线程，命名 `garage-io-N`），替换 `MainActivity:1148` 与 `OnlineThemePicker:109` 的裸 `new Thread(...)`，并在弹窗关闭时通过 `Future.cancel(true)` 及时中止无用下载。

### 3.5 PR-5：Vela 完整版与 Lite 版样式同源抽取（P1）

#### 现状问题定位
- `band/src/pages/garage/index.ux` 共 2,665 行（其中 `<style>` 2,288 行，含 441 个类选择器）；`band/src/pages/garage/lite.ux` 共 1,380 行（其中 `<style>` 1,206 行，含 229 个类选择器）。
- `lite.ux` 中有 **225 / 229（98.3%）** 的选择器与 `index.ux` 重名共源。手工双写两套千行样式极易在圆表安全边距、`watchSwiper` 按需挂载或加载态颜色调整时发生一端遗漏。

#### 具体改造设计
1. **抽取 `band/src/common/garage-base.css`**：
   - 将圆表（`round`）/ 方屏（`rect`）/ 窄带（`pill`）公共布局容器、车况数字排版、车控按钮栅格（`hero / pair / trio / grid`）、确认弹层及加载态色板抽入 `band/src/common/garage-base.css`。
   - `band/scripts/build-lite.cjs:34-39` 已默认将 `src/common/` 下的所有顶层文件拷入 `.lite-build/lite/src/common/`，无需额外改动打包脚本即可直接被 Lite 构建识别。
2. **双端按层引用**：
   - `lite.ux` 的 `<style>` 改为 `@import '../../common/garage-base.css';` 加少量 Lite 专属覆盖（预计 `<style>` 从 1,206 行缩减至 **80 行以内**）。
   - `index.ux` 的 `<style>` 改为 `@import '../../common/garage-base.css';` 加在线主题壁纸、日间图标与腕上设置页专属样式（预计缩减约 1,100 行）。
   - **体积核验**：注意核对 AIoT 快应用编译器打包后 Lite RPK 的 CSS 体积，确保 `garage-base.css` 中不包含仅完整版使用的设置页/主题选择器冗余规则，保持 `wrist-car-control-lite.rpk` 严格控制在 `512 KB` 预算线以内。

### 3.6 PR-6：双蓝牙钥匙服务底座收敛与 `MainActivity` 卡片控制器拆分（P1–P2）

建议分两个独立子 PR 推进，确保每一步都可由既有 70+ 单测独立护航：

#### 子阶段 6A：收敛 `GalaxyProximityService`（2,359 行）与 `LynkKeyService`（1,240 行）
1. **识别同构状态机**：两套前台服务目前各自实例化并重复调度了以下组件：
   - 抑制门控：`ChargingGate`、`NetworkSuppressionGate`、`NetworkProximityArbiter`
   - 姿态与距离：`PocketDetector`、`CarProximityEngine`、`KeyLockRefreshCoordinator`
   - 电源与定时：`PowerManager.WakeLock`（`RANGE_WAKE_MS = 20_000L`、`WAKE_RENEW_MS = 8_000L`）、断连延时锁车（`DISCONNECT_LOCK_GRACE_MS = 12_000L`、`DISCONNECT_NEAR_MAX_AGE_MS = 20_000L`）、`AlarmManager` 时间窗唤醒及 `ACTION_SCREEN_ON / OFF / TIME_CHANGED` 广播监听
   - 语音伴随恢复：`MiHomeNotificationListener.recoverIfNeeded(app)`
2. **抽离 `ProximityMonitorRuntime` 组合底座**：
   - 采用**组合优于重型继承**的方式，新增包级私有协调器 `ProximityMonitorRuntime`，统一托管上述门控、WakeLock 生命周期、屏幕与时钟广播、时间窗 `AlarmManager` 调度及前台服务类型（`connectedDevice` 与 `connectedDevice|location`）升降级。
   - 定义窄接口 `BrandProximityDriver`（负责启动/停止品牌专属 BLE 扫描或连接 RSSI 轮询、校验车辆信标、触发官方保活唤醒及最终派发锁车/解锁动作），分别由银河驱动与领克驱动实现。
   - 收益：消减约 800–1,000 行重复胶水代码，并为后续新增第三个品牌的蓝牙靠近解锁提供现成底座。

#### 子阶段 6B：按 `HomeFeature` 拆解 `MainActivity`（3,464 行）与穿戴端大 Activity
1. **`MainActivity` 模块化拆分**：
   - 参照仓库已有的 `LedgerScreen` 与 `BrandCenterUi` 解耦模式，新建一组包级私有视图控制器（均接收窄上下文接口 `HostCallbacks`，不反向持有 `MainActivity` 内部字段）：
     - `WidgetCardController`：顶部车辆名、品牌切换条、托管官方小组件容器、绑卡/重绑/车控授权卡片
     - `BluetoothKeyPanelController`：银河与领克蓝牙钥匙面板、地理围栏/时段策略弹窗入口
     - `QuickTilesSectionController`：控制中心快捷磁贴开关与状态渲染
     - `VoiceSectionController`：米家语音通知监听检查、指令复制弹窗（`MiHomeCopyPage`）与小布快捷指令入口
     - `WearableSectionController`：穿戴连接状态、双屏/单屏切换、自动退出秒数、震动与穿戴主题同步卡片
     - `RuntimeLogSectionController`：运行日志折叠列表与脱敏诊断导出
     - `SettingsPageController`：设置二级页构建与状态同步
   - 拆分后 `MainActivity` 降至 **~600 行**，仅负责 Activity 生命周期、系统权限请求回调（`onRequestPermissionsResult` / `onActivityResult`）、Deep Link 路由与返回栈协调。
2. **同理延展至 Watch 与安装助手**：
   - `WatchActivity.java`（2,730 行）：拆离「表盘/列表 Canvas 与 View 渲染」与「连接重连及主题分块接收协调」。
   - `InstallerActivity.java`（2,424 行）：拆离「Vela RFCOMM 安装会话驱动」、「Watch 无线 ADB 配对/安装驱动」与「选包/诊断 UI 页面」。

## 4. 验收测试矩阵与上线护栏

每个 PR 提交前须在本地与 CI 通过以下对应检查项：

| 验证维度 | 执行命令 / 检查方法 | 通过标准 |
| :--- | :--- | :--- |
| **手机端单测与 Lint** | `cd android; .\gradlew.bat :app:testDebugUnitTest :app:lintDebug`（PR-3 后同步跑 `Release`） | 70+ 单测全绿，Lint 零新增 Error |
| **Watch 端单测与 Lint** | `cd android; .\gradlew.bat :watch:testDebugUnitTest :watch:lintDebug` | 协议、分帧、重连与动效状态单测全绿 |
| **Vela 双端构建与回归** | `cd band; npm ci; npm run build; npm run build:lite; node --test test/garage.test.cjs test/garage-lite.test.cjs test/lynkco-regression.test.cjs` | 双包编译通过，Node 回归测试全绿，Lite 包无样式丢失且 `< 512 KB` |
| **全量打包与安装助手** | `.\scripts\build.ps1 -FailOnSizeBudget -IncludeInstaller` | 四端产物 + 全部已签发 `.brandpack` 校验和生成完整，全部满足体积预算 |
| **生产包安全红线核验** | `apksigner verify --print-certs` + `aapt dump badging` 检查 `pocket-car-control.apk` | 证书 SHA-256 精确匹配 `release-app-links.json` 白名单，且无 `application-debuggable` 标记 |
| **存量数据无损覆盖升级** | 在装有线上 `phone-v0.6.24 (192)` 且已绑卡开启授权的设备上执行 `adb install -r` | 覆盖安装成功；原已绑官方卡片、车控授权、授权确认双开关、已装在线品牌包及通知监听权限均保持原状 |
