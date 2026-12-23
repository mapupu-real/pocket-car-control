package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.OnlineTheme;
import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.WearThemeSync.Report;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

final class WearThemeSyncStatus {
    private static final long DEVICE_IDLE_MS = 45_000;
    static final String LITE_WALLPAPER_HINT =
            "当前穿戴端为轻量版（Lite），不支持背景壁纸；Watch S4 等圆表可在安装助手切换完整版";
    static final String BLUEOS_LITE_WALLPAPER_HINT =
            "当前蓝河手表为轻量版（Lite），已固定纯色深色外观以保障流畅度；如需壁纸可在官网换装完整版";
    static final String BLUEOS_ONLINE_WALLPAPER_HINT =
            "蓝河手表暂不支持在线壁纸，请在「穿戴主题」中选择 6 款内置场景";
    static final String ZEPP_ONLINE_WALLPAPER_HINT =
            "华米手表暂不支持在线壁纸，请在「穿戴主题」中选择 6 款内置主题配色";

    private enum State {
        SYNCING("同步中"), APPLIED("已应用"), PALETTE("已应用配色"), LITE("轻量版不支持壁纸"),
        FAILED("同步失败"), LOCAL("使用本机主题"), LEGACY("穿戴端需更新以回传进度");

        final String label;
        State(String label) { this.label = label; }
    }

    private record Device(Report report, boolean lite, long expiresAt) {}
    record Summary(String text, boolean canRetry) {}
    private final Map<WearTransport.Session, Device> devices = new LinkedHashMap<>();

    void observe(WearTransport.Session session, Report report, long now) {
        devices.put(session, new Device(report, false, now + DEVICE_IDLE_MS));
    }

    void observeLite(WearTransport.Session session, long now) {
        devices.put(session, new Device(null, true, now + DEVICE_IDLE_MS));
    }

    boolean disconnected(WearTransport.Session session) { return devices.remove(session) != null; }

    void expire(long now) { devices.values().removeIf(device -> device.expiresAt() <= now); }

    long nextExpiry() {
        return devices.values().stream().mapToLong(Device::expiresAt).min().orElse(0);
    }

    Summary summary(String selectedToken) {
        if (devices.isEmpty()) return new Summary("待连接 · 请在穿戴端打开腕上车控", false);
        Map<State, Integer> counts = new EnumMap<>(State.class);
        for (Device device : devices.values()) {
            State state;
            if (device.lite()) {
                state = State.LITE;
            } else {
                Report report = device.report();
                state = report == null ? State.LEGACY
                        : !selectedToken.equals(report.token()) || report.phase() == null ? State.SYNCING
                        : State.valueOf(report.phase().name());
            }
            counts.merge(state, 1, Integer::sum);
        }
        var labels = new ArrayList<String>();
        counts.forEach((state, count) -> labels.add(devices.size() == 1 ? state.label : state.label + " " + count + " 台"));
        return new Summary(String.join(" · ", labels), counts.containsKey(State.FAILED));
    }

    static boolean mapsOnlineToBuiltInScene(OnlineTheme online) {
        if (online == null) return false;
        String id = online.id();
        for (ThemeConfig.Scene scene : ThemeConfig.Scene.values()) {
            if (scene != ThemeConfig.Scene.CLASSIC
                    && scene.name().toLowerCase(Locale.ROOT).equals(id)) {
                return true;
            }
        }
        return false;
    }

    static Summary resolveWearableThemeStatus(
            WearDeviceMode mode,
            ThemeConfig wearableTheme,
            boolean velaLiteActive,
            Summary onlineSyncSummary) {
        return resolveWearableThemeStatus(mode, wearableTheme, velaLiteActive, false, onlineSyncSummary);
    }

    static Summary resolveWearableThemeStatus(
            WearDeviceMode mode,
            ThemeConfig wearableTheme,
            boolean velaLiteActive,
            boolean blueOsLiteActive,
            Summary onlineSyncSummary) {
        if (wearableTheme == null) return new Summary("", false);
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (effective == WearDeviceMode.BLUEOS
                && blueOsLiteActive
                && !wearableTheme.isClassic()) {
            return new Summary(BLUEOS_LITE_WALLPAPER_HINT, false);
        }
        if (effective == WearDeviceMode.BLUEOS
                && wearableTheme.online() != null
                && !mapsOnlineToBuiltInScene(wearableTheme.online())) {
            return new Summary(BLUEOS_ONLINE_WALLPAPER_HINT, false);
        }
        if (effective == WearDeviceMode.ZEPP_OS
                && wearableTheme.online() != null
                && !mapsOnlineToBuiltInScene(wearableTheme.online())) {
            return new Summary(ZEPP_ONLINE_WALLPAPER_HINT, false);
        }
        if ((effective == WearDeviceMode.XIAOMI_VELA || effective == WearDeviceMode.AUTO)
                && velaLiteActive
                && !wearableTheme.isClassic()) {
            return new Summary(LITE_WALLPAPER_HINT, false);
        }
        if (wearableTheme.online() == null || !effective.supportsOnlineWearableThemes()) {
            return new Summary("", false);
        }
        return onlineSyncSummary == null ? new Summary("", false) : onlineSyncSummary;
    }
}
