package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Build;
import android.provider.Settings;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Detects Android 13+ (API 33+) sideloaded installations where {@code NotificationListenerService}
 * is initially greyed out by Enhanced Confirmation Mode ("Restricted settings / 受限设置"),
 * and presents a clear 3-step unlock wizard linking both Notification Access and App Info.
 */
final class RestrictedSettingsGuide {
    static final String PREFS_KEY_SKIP_GUIDE = "skipRestrictedNotificationGuide";

    private static final Set<String> TRUSTED_APP_STORES = Set.of(
            "com.android.vending",
            "com.xiaomi.market",
            "com.heytap.market",
            "com.oppo.market",
            "com.bbk.appstore",
            "com.vivo.appstore",
            "com.huawei.appmarket",
            "com.hihonor.appmarket",
            "com.sec.android.app.samsungapps",
            "com.meizu.mstore"
    );

    private RestrictedSettingsGuide() {}

    static boolean isTrustedAppStoreInstaller(String installerPackage) {
        if (installerPackage == null) return false;
        String normalized = installerPackage.trim().toLowerCase(Locale.ROOT);
        return !normalized.isEmpty() && TRUSTED_APP_STORES.contains(normalized);
    }

    static boolean isLikelySideloaded(String initiatingPackage, String installingPackage) {
        if (isTrustedAppStoreInstaller(initiatingPackage)) return false;
        if ((initiatingPackage == null || initiatingPackage.isBlank())
                && isTrustedAppStoreInstaller(installingPackage)) {
            return false;
        }
        return true;
    }

    static boolean isLikelySideloaded(Context context) {
        if (context == null) return true;
        PackageManager pm = context.getPackageManager();
        if (pm == null) return true;
        String pkg = context.getPackageName();
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                InstallSourceInfo info = pm.getInstallSourceInfo(pkg);
                return isLikelySideloaded(
                        info.getInitiatingPackageName(),
                        info.getInstallingPackageName());
            }
            @SuppressWarnings("deprecation")
            String legacy = pm.getInstallerPackageName(pkg);
            return !isTrustedAppStoreInstaller(legacy);
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            return true;
        }
    }

    static boolean shouldShowGuide(int sdkInt,
                                   boolean hasNotificationAccess,
                                   boolean sideloaded,
                                   boolean userSkippedGuide) {
        return sdkInt >= 33 && !hasNotificationAccess && sideloaded && !userSkippedGuide;
    }

    static String buildStepInstructions(VendorKeepAlive.RomFamily rom) {
        String allowMenuLocation = rom == VendorKeepAlive.RomFamily.XIAOMI_HYPEROS
                ? "滑到「应用信息」页面最底部（部分机型在右上角「⋮」菜单），点击「允许受限设置」并验证锁屏密码；"
                : "在「应用信息」页面点击右上角「⋮」菜单（部分机型在页面底部），选择「允许受限设置」并验证锁屏密码；";
        return "Android 13 及以上系统对网盘或安装包直接安装的应用默认锁定「通知使用权」（开关呈灰色或提示受限设置）。\n\n"
                + "若开关正常可直接开启；若遇到开关变灰无法打开，请按以下 3 步解锁：\n\n"
                + "1. 触发记录：点下方「第 1 / 3 步 · 去通知使用权」，找到「口袋车控」并点一下灰色开关；\n"
                + "2. 解锁限制：返回此处点「第 2 步 · 去应用信息解锁」，" + allowMenuLocation + "\n"
                + "3. 开启权限：再次进入「通知使用权」，即可正常打开口袋车控开关。";
    }

    static void openNotificationAccessOrGuide(Activity activity,
                                              ThemeDialogs dialogs,
                                              PhoneUiKit ui,
                                              SharedPreferences prefs,
                                              Consumer<String> toast) {
        boolean hasAccess = MiHomeNotificationListener.hasAccess(activity);
        boolean skipped = prefs != null && prefs.getBoolean(PREFS_KEY_SKIP_GUIDE, false);
        if (!shouldShowGuide(Build.VERSION.SDK_INT, hasAccess, isLikelySideloaded(activity), skipped)) {
            launchNotificationListenerSettings(activity, toast);
            return;
        }

        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(22), ui.dp(8), ui.dp(22), ui.dp(8));

        TextView guideText = ui.text(
                buildStepInstructions(VendorKeepAlive.currentRomFamily()),
                14, PhoneUiKit.MUTED, false);
        guideText.setLineSpacing(ui.dp(3), 1f);
        ui.add(body, guideText, 0);

        AlertDialog[] holder = new AlertDialog[1];

        ui.add(body, ui.button("第 1 / 3 步 · 去通知使用权", () -> {
            launchNotificationListenerSettings(activity, toast);
        }), 12);

        ui.add(body, ui.button("第 2 步 · 去应用信息开启「允许受限设置」", () -> {
            VendorKeepAlive.openApplicationDetails(activity, toast);
        }), 8);

        CheckBox skipBox = new CheckBox(dialogs.context());
        skipBox.setText("后续不再提示，直接跳转通知使用权");
        skipBox.setTextSize(13);
        skipBox.setMinimumHeight(ui.dp(42));
        ui.themeStyles().bind(skipBox, (view, palette) -> {
            CheckBox cb = (CheckBox) view;
            cb.setTextColor(PhoneUiKit.foreground(PhoneUiKit.MUTED, palette));
            cb.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                    new int[]{PhoneUiKit.foreground(PhoneUiKit.MINT, palette),
                            PhoneUiKit.foreground(PhoneUiKit.MUTED, palette)}));
        });
        if (prefs != null) {
            skipBox.setOnCheckedChangeListener((btn, checked) ->
                    prefs.edit().putBoolean(PREFS_KEY_SKIP_GUIDE, checked).apply());
        }
        ui.add(body, skipBox, 8);

        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        holder[0] = dialogs.builder()
                .setTitle("开启通知使用权（受限设置指引）")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .show();
    }

    static void launchNotificationListenerSettings(Activity activity, Consumer<String> toast) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } catch (ActivityNotFoundException unavailable) {
            toast.accept("请在系统设置中搜索通知使用权");
        }
    }
}
