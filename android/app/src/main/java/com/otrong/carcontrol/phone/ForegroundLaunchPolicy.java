package com.otrong.carcontrol.phone;

/**
 * Policy and user-facing copy for brands whose official widget control button uses
 * {@code PendingIntent.getActivity} to jump into the official app foreground and execute directly.
 *
 * <p>Foreground launch is always opt-in via user settings so pure background-broadcast brands are
 * completely unaffected.
 */
final class ForegroundLaunchPolicy {
    static final String PERMISSION_HINT =
            "需保持手机亮屏解锁，并授予口袋车控「后台弹出界面 / 悬浮窗」权限。";

    enum Readiness {
        READY,
        DISABLED,
        SCREEN_OFF,
        LOCKED
    }

    private ForegroundLaunchPolicy() {}

    static boolean defaultEnabled() {
        return false;
    }

    static Readiness checkReadiness(boolean enabled, boolean screenInteractive, boolean keyguardLocked) {
        if (!enabled) return Readiness.DISABLED;
        if (!screenInteractive) return Readiness.SCREEN_OFF;
        if (keyguardLocked) return Readiness.LOCKED;
        return Readiness.READY;
    }

    static String blockedHint(Readiness readiness, String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        return switch (readiness) {
            case DISABLED -> "该操作会跳转" + name + "前台执行，请在授权确认中开启「允许跳转官方 App 执行」";
            case SCREEN_OFF -> "需先点亮并解锁手机，才能跳转" + name + "执行";
            case LOCKED -> "需先解锁手机，才能跳转" + name + "执行";
            case READY -> "";
        };
    }

    static String settingsHint(boolean brandDeclares, String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        if (brandDeclares) {
            return "该品牌官方小组件需跳转" + name + "前台执行（默认关闭）。"
                    + PERMISSION_HINT + " 跳前台后若无状态回传，请以官方 App 为准。";
        }
        return "默认关闭（纯后台广播车型无需开启）。" + PERMISSION_HINT;
    }

    static String dispatchedNote(String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        return "已尝试跳转" + name + "前台执行，请在官方界面核对结果";
    }

    static String timeoutNote(String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        return "已跳转" + name + "前台执行，暂未收到小组件状态回传，请以官方 App 为准";
    }
}
