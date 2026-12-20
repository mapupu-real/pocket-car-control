package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Pure vendor detection, ColorOS (OPPO / OnePlus / realme) background keep-alive jump helpers,
 * one-tap battery optimization exemption requests, and foreground service notification checks.
 */
final class VendorKeepAlive {
    record ComponentTarget(String packageName, String className) {}

    static final String BATTERY_RESTRICTED_HINT_LABEL = "省电策略受限（锁屏易冻结蓝牙）· 设为无限制";
    static final String COLOROS_KEEPALIVE_HINT_LABEL = "ColorOS 后台保活待核对（防锁屏断连）· 点击设置";
    static final String FOREGROUND_NOTIFICATION_HINT_LABEL = "常驻通知未开启 · 点击开启防后台断连";
    static final String COLOROS_AUTO_START_FALLBACK_TOAST =
            "未直接打开自启动页，请在「手机管家 → 权限隐私 → 自启动」中开启口袋车控";
    static final String COLOROS_RECENTS_HIDE_WARNING_TOAST =
            "ColorOS 开启隐藏后无法在多任务锁定卡片，更容易被后台冻结清理";

    static final List<ComponentTarget> COLOROS_AUTO_START_TARGETS = List.of(
            new ComponentTarget("com.oplus.safecenter",
                    "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
            new ComponentTarget("com.coloros.safecenter",
                    "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            new ComponentTarget("com.coloros.safecenter",
                    "com.coloros.safecenter.startupapp.StartupAppListActivity")
    );

    private VendorKeepAlive() {}

    static boolean isColorOsFamily() {
        return isColorOsFamily(Build.MANUFACTURER, Build.BRAND);
    }

    static boolean isColorOsFamily(String manufacturer, String brand) {
        return isColorOsToken(manufacturer) || isColorOsToken(brand);
    }

    private static boolean isColorOsToken(String raw) {
        if (raw == null) return false;
        String token = raw.trim().toLowerCase(Locale.ROOT);
        return "oppo".equals(token) || "oneplus".equals(token) || "realme".equals(token);
    }

    static boolean isIgnoringBatteryOptimizations(Context context) {
        PowerManager power = context.getSystemService(PowerManager.class);
        return power != null && power.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    static String batterySettingsSubtitle(boolean batteryOptimizationExempt, boolean colorOsFamily) {
        if (colorOsFamily) {
            return (batteryOptimizationExempt ? "电池优化已豁免" : "电池优化未豁免")
                    + " · 还需核对自启动与完全允许后台行为";
        }
        return batteryOptimizationExempt ? "Android 电池优化已豁免" : "Android 电池优化未豁免";
    }

    static String lockGuideSubtitle(boolean hideFromRecents, boolean colorOsFamily) {
        if (hideFromRecents) {
            return colorOsFamily ? "请先关闭隐藏（ColorOS 隐藏后无法锁定）" : "请先关闭隐藏";
        }
        return colorOsFamily ? "多任务点卡片右上角 ⋮ → 锁定" : "在最近任务中锁定应用";
    }

    static String wearableKeepAliveHintLabel(boolean serviceRunning, boolean batteryOptimizationExempt,
                                             boolean colorOsFamily, boolean colorOsKeepAliveConfirmed) {
        if (!serviceRunning) return "";
        if (!batteryOptimizationExempt) return BATTERY_RESTRICTED_HINT_LABEL;
        if (colorOsFamily && !colorOsKeepAliveConfirmed) return COLOROS_KEEPALIVE_HINT_LABEL;
        return "";
    }

    static String hideFromRecentsSummary(boolean colorOsFamily) {
        if (colorOsFamily) {
            return "开启后，回到桌面再查看最近任务时会隐藏口袋车控卡片。"
                    + "ColorOS（OPPO / 一加 / 真我）开启隐藏后将无法在多任务锁定卡片，更容易被系统后台冻结或清理，建议保持关闭。";
        }
        return "开启后，回到桌面再查看最近任务时会隐藏口袋车控卡片。仍可通过桌面图标打开应用。";
    }

    static void applyRecentTaskVisibility(Activity activity, boolean hide) {
        ActivityManager activityManager = activity.getSystemService(ActivityManager.class);
        if (activityManager == null) return;
        for (ActivityManager.AppTask task : activityManager.getAppTasks()) {
            try {
                task.setExcludeFromRecents(hide);
            } catch (IllegalArgumentException removed) {
                Log.d("VendorKeepAlive", "Recent task already removed", removed);
            }
        }
    }

    static boolean shouldShowForegroundNotificationWarning(boolean wearActive,
                                                           boolean appNotificationsEnabled,
                                                           int channelImportance) {
        if (!wearActive) return false;
        return !appNotificationsEnabled || channelImportance == NotificationManager.IMPORTANCE_NONE;
    }

    static boolean isWearNotificationBlocked(Context context, boolean wearActive) {
        if (!wearActive) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return false;
        boolean appEnabled = manager.areNotificationsEnabled();
        int importance = NotificationManager.IMPORTANCE_LOW;
        NotificationChannel channel = manager.getNotificationChannel(BandService.CHANNEL_ID);
        if (channel != null) {
            importance = channel.getImportance();
            if (importance != NotificationManager.IMPORTANCE_NONE && channel.getGroup() != null) {
                NotificationChannelGroup group = manager.getNotificationChannelGroup(channel.getGroup());
                if (group != null && group.isBlocked()) {
                    importance = NotificationManager.IMPORTANCE_NONE;
                }
            }
        }
        return shouldShowForegroundNotificationWarning(true, appEnabled, importance);
    }

    static boolean tryLaunchTargets(List<ComponentTarget> targets, Predicate<ComponentTarget> launcher) {
        for (ComponentTarget target : targets) {
            if (launcher.test(target)) return true;
        }
        return false;
    }

    @SuppressLint("BatteryLife")
    static void requestIgnoreBatteryOptimizations(Activity activity, Consumer<String> toast) {
        if (!isIgnoringBatteryOptimizations(activity)) {
            Intent direct = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.fromParts("package", activity.getPackageName(), null));
            try {
                activity.startActivity(direct);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Fall back to system battery optimization list or application info.
            }
        }
        openBatteryOptimizationSettings(activity, toast);
    }

    static void openBatteryOptimizationSettings(Activity activity, Consumer<String> toast) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            openApplicationDetails(activity, toast);
        }
    }

    static void openColorOsAutoStart(Activity activity, Consumer<String> toast) {
        boolean opened = tryLaunchTargets(COLOROS_AUTO_START_TARGETS, target -> {
            try {
                Intent intent = new Intent()
                        .setComponent(new ComponentName(target.packageName(), target.className()));
                activity.startActivity(intent);
                return true;
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                return false;
            }
        });
        if (!opened) {
            openApplicationDetails(activity, toast);
            toast.accept(COLOROS_AUTO_START_FALLBACK_TOAST);
        }
    }

    static void openAppNotificationSettings(Activity activity, Consumer<String> toast) {
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName());
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            openApplicationDetails(activity, toast);
        }
    }

    static void openApplicationDetails(Activity activity, Consumer<String> toast) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", activity.getPackageName(), null)));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            toast.accept("请在系统设置中搜索口袋车控");
        }
    }
}
