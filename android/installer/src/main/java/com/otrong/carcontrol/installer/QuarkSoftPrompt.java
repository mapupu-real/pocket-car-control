package com.otrong.carcontrol.installer;

import android.content.SharedPreferences;

/**
 * Policy helper for the non-blocking Quark netdisk soft entry in the installer.
 * <p>
 * Auto-update and direct install buttons always stay primary and unthrottled.
 * This soft entry is only eligible on:
 * <ul>
 *   <li>First successful phone installation</li>
 *   <li>Major/minor version upgrade completion (never every patch update)</li>
 *   <li>Manual share action ("分享给车友")</li>
 * </ul>
 * Respects a 14-day cooldown and a permanent "关闭不再打扰" flag.
 */
final class QuarkSoftPrompt {
    static final String QUARK_BASE_URL = "https://otrong.com/quark";
    static final String SRC_FIRST_INSTALL = "installer_first_install";
    static final String SRC_MAJOR_UPDATE = "installer_major_update";
    static final String SRC_SHARE = "installer_share";

    static final String KEY_DISMISSED = "quark_soft_prompt_dismissed";
    static final String KEY_LAST_PROMPT_MS = "quark_soft_prompt_last_ms";
    static final String KEY_LAST_PROMPT_VERSION = "quark_soft_prompt_last_version";
    static final String KEY_LAST_PHONE_VERSION = "quark_last_phone_version";

    static final long COOLDOWN_MS = 14L * 24L * 60L * 60L * 1000L;

    enum Trigger {
        FIRST_INSTALL(SRC_FIRST_INSTALL,
                "已安装完成，欢迎把全套包存一份备用或分享给车友"),
        MAJOR_UPDATE(SRC_MAJOR_UPDATE,
                "已完成重要版本更新，顺手保存最新全套包或分享给车友");

        final String src;
        final String headline;

        Trigger(String src, String headline) {
            this.src = src;
            this.headline = headline;
        }
    }

    static final String BODY_COPY =
            "自动升级通道保持不变。如想备份或推荐给车友，可手机打开夸克先保存整包再下载安装（保存整包也能免费支持作者持续维护）。";

    private QuarkSoftPrompt() {}

    static String sanitizeSource(String raw) {
        if (raw == null) return "direct";
        String cleaned = raw.trim().toLowerCase()
                .replaceAll("[^a-z0-9_-]", "_")
                .replaceAll("_+", "_")
                .replaceAll("^[-_]+|[-_]+$", "");
        if (cleaned.length() > 32) cleaned = cleaned.substring(0, 32);
        return cleaned.isEmpty() ? "direct" : cleaned;
    }

    static String urlForSource(String src) {
        return QUARK_BASE_URL + "?src=" + sanitizeSource(src);
    }

    static String shareText() {
        return "推荐「口袋车控 / 腕上车控」，手机打开夸克先保存整包再下载安装"
                + "（含手机端、穿戴端与安装助手，自动同步更新）："
                + urlForSource(SRC_SHARE);
    }

    /**
     * Returns true only when {@code newVersion} advances the major or minor
     * component relative to {@code previousVersion} (e.g. 0.6.3 -&gt; 0.7.0 or
     * 0.7.5 -&gt; 1.0.0). Patch-only bumps (e.g. 0.7.4 -&gt; 0.7.5) return false.
     */
    static boolean isMajorOrMinorUpgrade(String previousVersion, String newVersion) {
        int[] prev = parseMajorMinor(previousVersion);
        int[] next = parseMajorMinor(newVersion);
        if (prev == null || next == null) return false;
        if (next[0] != prev[0]) return next[0] > prev[0];
        return next[1] > prev[1];
    }

    private static int[] parseMajorMinor(String raw) {
        if (raw == null) return null;
        String clean = raw.trim();
        if (clean.startsWith("v") || clean.startsWith("V")) {
            clean = clean.substring(1);
        }
        String[] parts = clean.split("\\.");
        if (parts.length < 2) return null;
        try {
            int major = Integer.parseInt(parts[0].trim());
            int minor = Integer.parseInt(parts[1].trim());
            if (major < 0 || minor < 0) return null;
            return new int[]{major, minor};
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * Pure evaluation helper for unit tests and runtime callers.
     */
    static Trigger evaluate(boolean dismissed,
                            long lastPromptMs,
                            String lastPromptVersion,
                            String previousVersion,
                            String currentVersion,
                            long nowMs) {
        if (dismissed) return null;
        String normalizedCurrent = currentVersion == null ? "" : currentVersion.trim();
        if (!normalizedCurrent.isEmpty() && normalizedCurrent.equals(lastPromptVersion)) {
            return null;
        }
        if (lastPromptMs > 0 && nowMs >= lastPromptMs && (nowMs - lastPromptMs) < COOLDOWN_MS) {
            return null;
        }
        if (previousVersion == null || previousVersion.trim().isEmpty()) {
            return Trigger.FIRST_INSTALL;
        }
        if (isMajorOrMinorUpgrade(previousVersion, normalizedCurrent)) {
            return Trigger.MAJOR_UPDATE;
        }
        return null;
    }

    static Trigger recordAndEvaluatePhoneInstall(SharedPreferences prefs,
                                                 String installedVersion,
                                                 long nowMs) {
        if (prefs == null) return null;
        boolean dismissed = prefs.getBoolean(KEY_DISMISSED, false);
        long lastPromptMs = prefs.getLong(KEY_LAST_PROMPT_MS, 0L);
        String lastPromptVersion = prefs.getString(KEY_LAST_PROMPT_VERSION, "");
        String previousVersion = prefs.getString(KEY_LAST_PHONE_VERSION, "");
        String currentVersion = installedVersion == null ? "" : installedVersion.trim();

        Trigger trigger = evaluate(dismissed, lastPromptMs, lastPromptVersion,
                previousVersion, currentVersion, nowMs);

        SharedPreferences.Editor editor = prefs.edit();
        if (!currentVersion.isEmpty()) {
            editor.putString(KEY_LAST_PHONE_VERSION, currentVersion);
        }
        if (trigger != null) {
            editor.putLong(KEY_LAST_PROMPT_MS, nowMs);
            editor.putString(KEY_LAST_PROMPT_VERSION, currentVersion);
        }
        editor.apply();
        return trigger;
    }

    static void dismissForever(SharedPreferences prefs) {
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_DISMISSED, true).apply();
    }
}
