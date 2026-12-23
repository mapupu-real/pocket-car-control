package com.otrong.carcontrol.installer;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

enum WearableProfile {
    MANUAL_LITE(R.string.manual_lite, InstallTarget.BAND_LITE, Category.VELA_LITE_DEFAULT, false, false),
    MANUAL_FULL(R.string.manual_full, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, false),
    BAND_10_PRO(R.string.band_10_pro, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, true),
    BAND_8_PRO(R.string.band_8_pro, InstallTarget.BAND_LITE, Category.VELA_LITE_DEFAULT, false, false),
    BAND_9_PRO(R.string.band_9_pro, InstallTarget.BAND_LITE, Category.VELA_LITE_DEFAULT, false, false),
    STRAIGHT_BAND(R.string.straight_band, InstallTarget.BAND_LITE, Category.VELA_LITE_DEFAULT, false, false),
    WATCH_S4(R.string.watch_s4, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, false),
    WATCH_S5(R.string.watch_s5, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, true, true),
    WATCH_H1(R.string.watch_h1, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, false),
    REDMI_WATCH_4(R.string.redmi_watch_4, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, false),
    VELA_WATCH(R.string.vela_watch, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, false),
    WATCH_5(R.string.watch_5, InstallTarget.WATCH, Category.ANDROID_WATCH_APK, false, false),
    WATCH_2(R.string.watch_2, InstallTarget.WATCH, Category.ANDROID_WATCH_APK, true, false);

    enum Category {
        /** A: Android smart watch sideloaded with Watch APK via wireless ADB. */
        ANDROID_WATCH_APK,
        /** B: Vela full RPK by default (with quick switch to Lite if lagging or low storage). */
        VELA_FULL_DEFAULT,
        /** C: Vela Lite RPK by default (with optional manual switch to full RPK). */
        VELA_LITE_DEFAULT,
        /** D: Unsupported Xiaomi wearables (no package offered). */
        UNSUPPORTED
    }

    record UnsupportedInfo(String reason, String alternatives) {}

    record DisambiguationHint(String message, List<WearableProfile> options) {}

    private static final String BAND_PREFIX = "(小米手环|xiaomi(smart)?band|mismartband|miband)";
    private static final String SUFFIX =
            "(nfc版?|esim版?|sport|ceramic|陶瓷版|特别版|标准版|蓝牙版|原神定制版|41mm|42mm|46mm|47mm){0,2}([-_]?[0-9a-f]{4,12})?";

    /**
     * Strips trailing Classic/BLE MAC hex suffixes (e.g. "Xiaomi Smart Band 8 4F2A", "小米手表 S2_3F4E")
     * before collapsing spaces so digits in the MAC suffix do not merge into the model generation number
     * (preserving "2019" for the 2019 Mi Watch).
     */
    private static final Pattern TRAILING_BT_HEX_SUFFIX =
            Pattern.compile("(?:[\\s_-]+(?!2019(?![0-9a-fA-F]))[0-9a-fA-F]{4,12})+$");

    private static final Pattern INTERNAL_MODEL_CODE = Pattern.compile(
            "(?:lchz|miwear|mijia|hqbd3|hmpace)\\.watch\\.[a-z0-9]+");
    private static final Pattern EMBEDDED_BAND_10_PRO =
            Pattern.compile(".*" + BAND_PREFIX + "10pro(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_BAND_8_PRO =
            Pattern.compile(".*" + BAND_PREFIX + "8pro(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_BAND_9_PRO =
            Pattern.compile(".*" + BAND_PREFIX + "9pro(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_STRAIGHT_BAND =
            Pattern.compile(".*" + BAND_PREFIX + "(9|10|11)(?!pro|active|lite|活力|青春|[0-9]).*");
    private static final Pattern EMBEDDED_WATCH_5 =
            Pattern.compile(".*(xiaomiwatch[56]|小米watch[56]|小米手表[56]|m2501w1)(?![0-9]).*");
    private static final Pattern EMBEDDED_WATCH_2 =
            Pattern.compile(".*(xiaomiwatch2|小米watch2|小米手表2)(pro)?(?![0-9]).*");
    private static final Pattern EMBEDDED_WATCH_S4 =
            Pattern.compile(".*(xiaomi|小米)(watch|手表)s4(?![0-9]).*");
    private static final Pattern EMBEDDED_WATCH_S5 =
            Pattern.compile(".*(xiaomi|小米)(watch|手表)s5(?![0-9]).*");
    private static final Pattern EMBEDDED_WATCH_H1 =
            Pattern.compile(".*((xiaomi|小米)(watch|手表)h1e?(?![0-9a-z])|小米腕部心电血压记录仪).*");
    private static final Pattern EMBEDDED_REDMI_WATCH_4 =
            Pattern.compile(".*(redmi|红米)(watch|手表)4(?!active|lite|活力|青春|[0-9]).*");
    private static final Pattern EMBEDDED_VELA_WATCH =
            Pattern.compile(".*((xiaomi|小米)(watch|手表)s[36-9]|(redmi|红米)(watch|手表)[5-9])(?!active|lite|活力|青春|[0-9]).*");

    private static final Pattern EMBEDDED_STORE_ONLY = Pattern.compile(
            ".*(xiaomi|小米)?(watch|手表)(color(2|sport|sports|运动版)?|s1(pro|active)?|s2)(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_WATCH_2019 = Pattern.compile(
            ".*(xiaomi|小米)(watch|手表)(2019|初代|老款|第一代).*");
    private static final Pattern EMBEDDED_ACTIVE_LITE = Pattern.compile(
            ".*(" + BAND_PREFIX + "(8|9|10|11)(active|lite|活力版?|青春版?)"
                    + "|(redmi|红米)(watch|手表)[3-9](active|lite|活力版?|青春版?)).*");
    private static final Pattern EMBEDDED_RTOS_UNSUPPORTED = Pattern.compile(
            ".*(" + BAND_PREFIX + "([1-7](pro)?(?![0-9])|8(?!pro|active|lite|活力|青春|[0-9]))"
                    + "|(redmi|红米)(smart)?(band|手环)[0-9]*"
                    + "|(redmi|红米)(watch|手表)[1-3](?!active|lite|活力|青春|[0-9])).*");

    final int label;
    final InstallTarget target;
    final Category category;
    final boolean unverified;
    final boolean noQuickAppLimit;

    WearableProfile(int label, InstallTarget target, Category category,
                    boolean unverified, boolean noQuickAppLimit) {
        this.label = label;
        this.target = target;
        this.category = category;
        this.unverified = unverified;
        this.noQuickAppLimit = noQuickAppLimit;
    }

    /** True for Category A Android watches installed via wireless ADB. */
    boolean isAndroidWatchApk() {
        return target == InstallTarget.WATCH;
    }

    /** Returns the effective RPK target when a user toggles Full <-> Lite without re-selecting device. */
    InstallTarget resolveTarget(InstallTarget override) {
        if (!target.isRpk()) return target;
        if (override != null && override.isRpk()) return override;
        return target;
    }

    /** True for Vela models subject to the typical 20-quick-app firmware limit (10 Pro and S5 have none). */
    boolean hasQuickAppLimit() {
        return target.isRpk() && !noQuickAppLimit;
    }

    /** First-generation Xiaomi SPP quick-app devices (Band 8 Pro, REDMI Watch 4, Watch H1) use SPP V1 + AES-CCM. */
    boolean prefersV1Spp() {
        return this == BAND_8_PRO || this == REDMI_WATCH_4 || this == WATCH_H1;
    }

    /** Generic RPK selections probe Vela V2 first and fall back to Xiaomi SPP V1 if V2 session init times out. */
    boolean allowsV1SppFallback() {
        return this == MANUAL_LITE || this == MANUAL_FULL || this == VELA_WATCH;
    }

    static WearableProfile[] manualChoices() {
        return new WearableProfile[]{MANUAL_LITE, MANUAL_FULL, WATCH_5};
    }

    static WearableProfile known(String value) {
        for (WearableProfile profile : values()) {
            if (profile.name().equals(value)) return profile;
        }
        return null;
    }

    static WearableProfile fromInternalModelCode(String text) {
        if (text == null || text.isEmpty()) return null;
        String lower = text.toLowerCase(Locale.ROOT).trim();
        Matcher matcher = INTERNAL_MODEL_CODE.matcher(lower);
        while (matcher.find()) {
            String code = matcher.group();
            if (code.startsWith("lchz.watch.m67")) return BAND_8_PRO;
            if (code.startsWith("lchz.watch.n65")) return REDMI_WATCH_4;
            if (code.startsWith("mijia.watch.n60")) return WATCH_H1;
            if (code.startsWith("miwear.watch.p67")) return BAND_10_PRO;
            if (code.startsWith("miwear.watch.n67")) return BAND_9_PRO;
            if (code.startsWith("miwear.watch.n66")
                    || code.startsWith("miwear.watch.o66")
                    || code.startsWith("miwear.watch.q66")) {
                return STRAIGHT_BAND;
            }
            if (code.equals("mijia.watch.n62s")
                    || code.startsWith("mijia.watch.o62")
                    || code.startsWith("miwear.watch.o63")) {
                return WATCH_S4;
            }
            if (code.startsWith("miwear.watch.p62") || code.startsWith("miwear.watch.q63")) {
                return WATCH_S5;
            }
            if (code.startsWith("mijia.watch.n62")
                    || code.startsWith("miwear.watch.o65")
                    || code.startsWith("miwear.watch.p65")) {
                return VELA_WATCH;
            }
        }
        return null;
    }

    static UnsupportedInfo classifyUnsupported(String name, String model) {
        if (fromLogMetadata(name, model) != null) return null;
        UnsupportedInfo info = classifyUnsupportedText(model);
        return info != null ? info : classifyUnsupportedText(name);
    }

    private static UnsupportedInfo classifyUnsupportedText(String text) {
        if (text == null || text.isEmpty()) return null;
        String lower = text.toLowerCase(Locale.ROOT).trim();
        if (lower.contains("miwear.watch.m66")
                || lower.contains("hqbd3.watch.l67")
                || lower.contains("hmpace.watch.l66")) {
            return new UnsupportedInfo(
                    "属于轻智能 RTOS 固件，硬件不含快应用引擎，无法安装任何第三方 RPK。",
                    "可替代方向：C 类（手环 8 Pro、9 Pro、9/10/11 标准版及 NFC）或 B 类（手环 10 Pro、Watch S3/S4/S5、REDMI Watch 4/5/6）。");
        }
        if (lower.contains("mijia.watch.l61")) {
            return new UnsupportedInfo(
                    "仅支持官方应用商店，无法侧载或蓝牙直装口袋车控第三方包。",
                    "可替代方向：B 类（Watch S3/S4/S5、REDMI Watch 4/5/6）或 A 类（Watch 5/6）。");
        }
        if (lower.contains("miwear.watch.q65a")) {
            return new UnsupportedInfo(
                    "Active / Lite / 活力版入门款不含完整快应用直装支持，无法安装口袋车控。",
                    "可替代方向：C 类（手环 8 Pro、9 Pro、9/10/11 标准版及 NFC）或 B 类（手环 10 Pro、REDMI Watch 4/5/6）。");
        }
        String rawNormalized = normalizeBluetoothName(text);
        if (EMBEDDED_WATCH_2019.matcher(rawNormalized).matches()) {
            return new UnsupportedInfo(
                    "2019 老款小米手表系统与连接协议过旧，不支持口袋车控。",
                    "可替代方向：A 类（Watch 5/6）或 B 类（Watch S3/S4/S5、REDMI Watch 4/5/6）。");
        }
        String normalized = normalizeWithoutBtHexSuffix(text);
        if (EMBEDDED_STORE_ONLY.matcher(normalized).matches()) {
            return new UnsupportedInfo(
                    "仅支持官方应用商店，无法侧载或蓝牙直装口袋车控第三方包。",
                    "可替代方向：B 类（Watch S3/S4/S5、REDMI Watch 4/5/6）或 A 类（Watch 5/6）。");
        }
        if (EMBEDDED_WATCH_2019.matcher(normalized).matches()
                || normalized.equals("小米手表") || normalized.equals("miwatch")) {
            return new UnsupportedInfo(
                    "2019 老款小米手表系统与连接协议过旧，不支持口袋车控。",
                    "可替代方向：A 类（Watch 5/6）或 B 类（Watch S3/S4/S5、REDMI Watch 4/5/6）。");
        }
        if (EMBEDDED_ACTIVE_LITE.matcher(normalized).matches()) {
            return new UnsupportedInfo(
                    "Active / Lite / 活力版入门款不含完整快应用引擎，无法安装口袋车控。",
                    "可替代方向：C 类（手环 8 Pro、9 Pro、9/10/11 标准版及 NFC）或 B 类（手环 10 Pro、REDMI Watch 4/5/6）。");
        }
        if (EMBEDDED_RTOS_UNSUPPORTED.matcher(normalized).matches()) {
            return new UnsupportedInfo(
                    "属于轻智能 RTOS 固件，硬件不含快应用引擎，无法安装任何第三方 RPK。",
                    "可替代方向：C 类（手环 8 Pro、9 Pro、9/10/11 标准版及 NFC）或 B 类（手环 10 Pro、Watch S3/S4/S5、REDMI Watch 4/5/6）。");
        }
        return null;
    }

    static boolean isUnsupportedXiaomiRtos(String name, String model) {
        return classifyUnsupported(name, model) != null;
    }

    static DisambiguationHint disambiguateModelQuery(String query) {
        if (query == null) return null;
        String normalized = normalizeWithoutBtHexSuffix(query);
        if (normalized.isEmpty()) return null;
        if (normalized.contains("红米s4") || normalized.contains("redmis4")) {
            return new DisambiguationHint(
                    "没有「红米 S4」这个型号，请确认你要安装哪一款：",
                    List.of(REDMI_WATCH_4, WATCH_S4));
        }
        if (normalized.equals("s5") || normalized.equals("小米s5")
                || (normalized.contains("s5") && !normalized.contains("redmi") && !normalized.contains("红米"))) {
            return new DisambiguationHint(
                    "「S5」易与「Watch 5」混淆：Watch S5 为 B 类 Vela 普通 RPK（蓝牙直装，待验证），Watch 5 为 A 类安卓手表 APK（无线 ADB）。请二选一：",
                    List.of(WATCH_S5, WATCH_5));
        }
        if (normalized.matches(".*(手环|band)8(标准版|nfc版?)?$") && !normalized.contains("pro")) {
            return new DisambiguationHint(
                    "注意区分 Pro 与标准版：小米手环 8 标准版属于 D 类（不支持），小米手环 8 Pro 属于 C 类（Lite RPK，SPP V1 直装）。",
                    List.of(BAND_8_PRO));
        }
        if ((normalized.contains("active") || normalized.contains("lite")
                || normalized.contains("活力") || normalized.contains("青春"))
                && (normalized.contains("band") || normalized.contains("手环")
                || normalized.contains("watch") || normalized.contains("手表")
                || normalized.contains("redmi") || normalized.contains("红米"))) {
            return new DisambiguationHint(
                    "注意区分 Active / Lite（活力版 / 青春版）与标准版：入门款属于 D 类（不支持），请确认是否为标准版或 Pro。",
                    List.of());
        }
        if (normalized.matches(".*(手环|band)(9|10|11)(标准版|nfc版?)?$") && !normalized.contains("pro")) {
            return new DisambiguationHint(
                    "注意区分 Pro 与标准版：手环 10 Pro 默认 B 类普通 RPK，9 Pro 与 9/10/11 标准版默认 C 类 Lite RPK。",
                    List.of(BAND_10_PRO, BAND_9_PRO, STRAIGHT_BAND));
        }
        return null;
    }

    static WearableProfile fromBluetoothName(String name) {
        if (name == null) return null;
        WearableProfile byCode = fromInternalModelCode(name);
        if (byCode != null) return byCode;
        String normalized = normalizeWithoutBtHexSuffix(name);
        if (normalized.matches(BAND_PREFIX + "10pro" + SUFFIX)) return BAND_10_PRO;
        if (normalized.matches(BAND_PREFIX + "8pro" + SUFFIX)) return BAND_8_PRO;
        if (normalized.matches(BAND_PREFIX + "9pro" + SUFFIX)) return BAND_9_PRO;
        if (normalized.matches(BAND_PREFIX + "(9|10|11)" + SUFFIX)) return STRAIGHT_BAND;
        if (normalized.matches("(xiaomiwatch[56]|小米watch[56]|小米手表[56]|m2501w1)" + SUFFIX)) return WATCH_5;
        if (normalized.matches("(xiaomi|小米)(watch|手表)2(pro)?" + SUFFIX)) return WATCH_2;
        if (normalized.matches("(xiaomi|小米)(watch|手表)s4" + SUFFIX)) return WATCH_S4;
        if (normalized.matches("(xiaomi|小米)(watch|手表)s5" + SUFFIX)) return WATCH_S5;
        if (normalized.matches("((xiaomi|小米)(watch|手表)h1e?|小米腕部心电血压记录仪)" + SUFFIX)) return WATCH_H1;
        if (normalized.matches("(redmi|红米)(watch|手表)4" + SUFFIX)) return REDMI_WATCH_4;
        if (normalized.matches("((xiaomi|小米)(watch|手表)s[36-9]|(redmi|红米)(watch|手表)[5-9])" + SUFFIX)) {
            return VELA_WATCH;
        }
        return null;
    }

    static WearableProfile fromLogMetadata(String name, String model) {
        WearableProfile byModelCode = fromInternalModelCode(model);
        if (byModelCode != null) return byModelCode;
        WearableProfile byNameCode = fromInternalModelCode(name);
        if (byNameCode != null) return byNameCode;
        WearableProfile directName = fromBluetoothName(name);
        if (directName != null) return directName;
        WearableProfile directModel = fromBluetoothName(model);
        if (directModel != null) return directModel;
        WearableProfile embeddedModel = fromEmbeddedText(model);
        if (embeddedModel != null) return embeddedModel;
        return fromEmbeddedText(name);
    }

    private static WearableProfile fromEmbeddedText(String text) {
        if (text == null || text.isEmpty() || isVehicleBluetooth(text, 0)) return null;
        WearableProfile byCode = fromInternalModelCode(text);
        if (byCode != null) return byCode;
        String normalized = normalizeWithoutBtHexSuffix(text);
        if (EMBEDDED_BAND_10_PRO.matcher(normalized).matches()) return BAND_10_PRO;
        if (EMBEDDED_BAND_8_PRO.matcher(normalized).matches()) return BAND_8_PRO;
        if (EMBEDDED_BAND_9_PRO.matcher(normalized).matches()) return BAND_9_PRO;
        if (EMBEDDED_STRAIGHT_BAND.matcher(normalized).matches()) return STRAIGHT_BAND;
        if (EMBEDDED_WATCH_5.matcher(normalized).matches()) return WATCH_5;
        if (EMBEDDED_WATCH_2.matcher(normalized).matches()) return WATCH_2;
        if (EMBEDDED_WATCH_S4.matcher(normalized).matches()) return WATCH_S4;
        if (EMBEDDED_WATCH_S5.matcher(normalized).matches()) return WATCH_S5;
        if (EMBEDDED_WATCH_H1.matcher(normalized).matches()) return WATCH_H1;
        if (EMBEDDED_REDMI_WATCH_4.matcher(normalized).matches()) return REDMI_WATCH_4;
        if (EMBEDDED_VELA_WATCH.matcher(normalized).matches()) return VELA_WATCH;
        return null;
    }

    static boolean isLikelyXiaomiWearable(String name) {
        if (fromBluetoothName(name) != null || fromEmbeddedText(name) != null) return true;
        if (name == null) return false;
        String normalized = normalizeBluetoothName(name);
        return normalized.contains("xiaomiwatch")
                || normalized.contains("redmiwatch")
                || normalized.contains("小米watch")
                || normalized.contains("小米手表")
                || normalized.contains("红米手表")
                || normalized.contains("小米腕部心电血压记录仪")
                || normalized.contains("xiaomismartband")
                || normalized.contains("xiaomiband")
                || normalized.contains("mismartband")
                || normalized.contains("miband")
                || normalized.contains("redmiband")
                || normalized.contains("小米手环")
                || normalized.contains("红米手环");
    }

    @SuppressLint("MissingPermission")
    static boolean isVehicleBluetooth(BluetoothDevice device, String advertisedName) {
        BluetoothClass deviceClass = device.getBluetoothClass();
        int classId = deviceClass == null ? 0 : deviceClass.getDeviceClass();
        return isVehicleBluetooth(advertisedName, classId) || isVehicleBluetooth(device.getName(), classId);
    }

    static boolean isVehicleBluetooth(String name, int deviceClass) {
        if (deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO) return true;
        if (name == null) return false;
        String normalized = normalizeBluetoothName(name).replace("&", "");
        return normalized.startsWith("lynkcovehicle") || normalized.startsWith("caraudio")
                || normalized.startsWith("carmultimedia") || normalized.equals("androidauto")
                || normalized.contains("车机") || normalized.contains("车载蓝牙");
    }

    private static String normalizeWithoutBtHexSuffix(String text) {
        String stripped = TRAILING_BT_HEX_SUFFIX.matcher(text.trim()).replaceFirst("");
        return normalizeBluetoothName(stripped);
    }

    private static String normalizeBluetoothName(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Zs}]+", "");
    }
}
