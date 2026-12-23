package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

/**
 * Tracks the last verified working {@code versionCode} / {@code versionName} of each bound car
 * brand's official Android app, and detects when an official app upgrade correlates with consecutive
 * empty readings or zero recognized control buttons on a previously working widget card.
 *
 * <p>Avoids false alarms during initial setup, ongoing refreshes, or unconfigured cards, and allows
 * the owner to dismiss the notice per {@code (brandId, upgradedVersionCode)} or export a zero-PII
 * widget snapshot in one tap.
 */
final class OfficialAppUpgradeDetector {
    static final int FAILURE_STREAK_THRESHOLD = 2;

    private static final String KEY_GOOD_CODE_PREFIX = "officialApp.goodCode.";
    private static final String KEY_GOOD_NAME_PREFIX = "officialApp.goodName.";
    private static final String KEY_STREAK_PREFIX = "officialApp.emptyStreak.";
    private static final String KEY_STREAK_CODE_PREFIX = "officialApp.streakCode.";
    private static final String KEY_LOGGED_CODE_PREFIX = "officialApp.loggedCode.";
    private static final String KEY_DISMISSED_CODE_PREFIX = "officialApp.dismissedCode.";

    record AppVersion(long versionCode, String versionName) {}

    record UpgradeAlert(
            String brandId,
            String brandName,
            String appName,
            long previousVersionCode,
            String previousVersionName,
            long currentVersionCode,
            String currentVersionName,
            boolean newlyTriggeredLog) {

        String bannerText() {
            String ver = currentVersionName.isEmpty() ? ("#" + currentVersionCode) : ("v" + currentVersionName);
            return "检测到「" + appName + "」已升级至 " + ver + " 且小组件暂未读出有效车况 · 点击查看排查或导出快照";
        }

        String logDetail() {
            String prev = previousVersionName.isEmpty() ? ("#" + previousVersionCode) : ("v" + previousVersionName);
            String curr = currentVersionName.isEmpty() ? ("#" + currentVersionCode) : ("v" + currentVersionName);
            return appName + " 由 " + prev + " 升至 " + curr
                    + " 后连续未能解析到有效车况或按钮；请先打开官方 App 刷新卡片，若仍空白可导出零隐私适配快照反馈";
        }
    }

    private OfficialAppUpgradeDetector() {}

    static AppVersion queryInstalledVersion(Context context, String packageName) {
        if (context == null || packageName == null || packageName.isBlank()) return null;
        PackageManager pm = context.getPackageManager();
        if (pm == null) return null;
        try {
            PackageInfo info = pm.getPackageInfo(packageName, 0);
            if (info == null) return null;
            long code = info.getLongVersionCode();
            String name = info.versionName == null ? "" : info.versionName.trim();
            return code > 0L ? new AppVersion(code, name) : null;
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return null;
        }
    }

    static UpgradeAlert evaluateObservation(SharedPreferences prefs,
                                            BrandConfig brand,
                                            AppVersion installed,
                                            boolean hasBoundCard,
                                            boolean isConfiguringOrSetup,
                                            boolean isRefreshingOrLoading,
                                            boolean hasValidReading,
                                            int resolvedControlCount) {
        if (prefs == null || brand == null || installed == null || installed.versionCode() <= 0L) {
            return null;
        }
        String id = brand.id;
        if (!hasBoundCard || isConfiguringOrSetup || isRefreshingOrLoading) {
            return activeUnacknowledgedAlert(prefs, brand, installed);
        }

        boolean controlsHealthy = brand.readOnly() || resolvedControlCount > 0;
        boolean healthy = hasValidReading && controlsHealthy;
        if (healthy) {
            prefs.edit()
                    .putLong(KEY_GOOD_CODE_PREFIX + id, installed.versionCode())
                    .putString(KEY_GOOD_NAME_PREFIX + id, installed.versionName())
                    .remove(KEY_STREAK_PREFIX + id)
                    .remove(KEY_STREAK_CODE_PREFIX + id)
                    .apply();
            return null;
        }

        long lastGoodCode = prefs.getLong(KEY_GOOD_CODE_PREFIX + id, 0L);
        if (lastGoodCode <= 0L || installed.versionCode() <= lastGoodCode) {
            // Never worked on an older version yet, or official app was not upgraded -> not an upgrade regression.
            return null;
        }

        long trackedCode = prefs.getLong(KEY_STREAK_CODE_PREFIX + id, 0L);
        int streak = (trackedCode == installed.versionCode())
                ? prefs.getInt(KEY_STREAK_PREFIX + id, 0) + 1
                : 1;
        SharedPreferences.Editor editor = prefs.edit()
                .putLong(KEY_STREAK_CODE_PREFIX + id, installed.versionCode())
                .putInt(KEY_STREAK_PREFIX + id, streak);

        if (streak < FAILURE_STREAK_THRESHOLD) {
            editor.apply();
            return null;
        }

        long loggedCode = prefs.getLong(KEY_LOGGED_CODE_PREFIX + id, 0L);
        boolean newlyLogged = loggedCode != installed.versionCode();
        if (newlyLogged) {
            editor.putLong(KEY_LOGGED_CODE_PREFIX + id, installed.versionCode());
        }
        editor.apply();

        long dismissedCode = prefs.getLong(KEY_DISMISSED_CODE_PREFIX + id, 0L);
        if (dismissedCode == installed.versionCode() && !newlyLogged) {
            return null;
        }

        String prevName = prefs.getString(KEY_GOOD_NAME_PREFIX + id, "");
        return new UpgradeAlert(
                id,
                brand.name,
                brand.appName,
                lastGoodCode,
                prevName == null ? "" : prevName,
                installed.versionCode(),
                installed.versionName(),
                newlyLogged);
    }

    static UpgradeAlert activeUnacknowledgedAlert(SharedPreferences prefs,
                                                  BrandConfig brand,
                                                  AppVersion installed) {
        if (prefs == null || brand == null || installed == null || installed.versionCode() <= 0L) {
            return null;
        }
        String id = brand.id;
        long lastGoodCode = prefs.getLong(KEY_GOOD_CODE_PREFIX + id, 0L);
        long streakCode = prefs.getLong(KEY_STREAK_CODE_PREFIX + id, 0L);
        int streak = prefs.getInt(KEY_STREAK_PREFIX + id, 0);
        long dismissedCode = prefs.getLong(KEY_DISMISSED_CODE_PREFIX + id, 0L);
        if (lastGoodCode <= 0L
                || installed.versionCode() <= lastGoodCode
                || streakCode != installed.versionCode()
                || streak < FAILURE_STREAK_THRESHOLD
                || dismissedCode == installed.versionCode()) {
            return null;
        }
        String prevName = prefs.getString(KEY_GOOD_NAME_PREFIX + id, "");
        return new UpgradeAlert(
                id,
                brand.name,
                brand.appName,
                lastGoodCode,
                prevName == null ? "" : prevName,
                installed.versionCode(),
                installed.versionName(),
                false);
    }

    static void dismissAlertForVersion(SharedPreferences prefs, String brandId, long versionCode) {
        if (prefs == null || brandId == null || brandId.isEmpty() || versionCode <= 0L) return;
        prefs.edit().putLong(KEY_DISMISSED_CODE_PREFIX + brandId, versionCode).apply();
    }

    static boolean launchOfficialApp(Activity activity, String packageName) {
        if (activity == null || packageName == null || packageName.isEmpty()) return false;
        PackageManager pm = activity.getPackageManager();
        if (pm == null) return false;
        Intent launch = pm.getLaunchIntentForPackage(packageName);
        if (launch == null) return false;
        try {
            activity.startActivity(launch);
            return true;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            return false;
        }
    }
}
