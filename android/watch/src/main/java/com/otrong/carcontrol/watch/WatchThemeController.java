package com.otrong.carcontrol.watch;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import com.otrong.carcontrol.appearance.OnlineTheme;
import com.otrong.carcontrol.appearance.ThemeArtwork;
import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.ThemeEditor;
import com.otrong.carcontrol.appearance.ThemeFiles;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.appearance.WearThemeSync;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.TreeMap;

/**
 * Coordinates watch-local vs. phone-followed appearance themes, online wallpaper transfers,
 * and day/night palette application.
 */
final class WatchThemeController {
    static final String THEME_ASSET = WatchThemeTransfer.REQUEST;
    private static final String LOCAL_THEME_KEY = "theme-local";
    private static final String PHONE_THEME_KEY = "theme-phone";
    private static final String FOLLOW_THEME_KEY = "theme-follow-phone";
    private static final String THEME_FOLLOW_TOKEN_KEY = "theme-follow-token";
    private static final String DOWNLOADED_THEMES_KEY = "downloaded-themes";

    private final Context context;
    private final SharedPreferences prefs;
    private final ThemeStyles themeStyles = new ThemeStyles();
    private final WatchThemeTransfer onlineThemeTransfer;

    private ThemeConfig localTheme;
    private ThemeConfig phoneTheme;
    private boolean followPhoneTheme;
    private OnlineTheme offeredOnlineTheme;
    private String offeredThemeToken = "";
    private int themeChunksSinceStatus;
    private ThemeConfig.Variant themeVariant;

    WatchThemeController(Context context, SharedPreferences prefs) {
        this.context = context;
        this.prefs = prefs;
        this.onlineThemeTransfer = new WatchThemeTransfer(context);
        this.localTheme = readTheme(LOCAL_THEME_KEY);
        this.phoneTheme = readTheme(PHONE_THEME_KEY);
        this.followPhoneTheme = prefs.getBoolean(FOLLOW_THEME_KEY, true);
    }

    ThemeStyles themeStyles() {
        return themeStyles;
    }

    boolean isDay() {
        return themeStyles.isDay();
    }

    ThemeConfig.Variant currentVariant() {
        return themeVariant;
    }

    boolean followPhoneTheme() {
        return followPhoneTheme;
    }

    ThemeConfig activeTheme() {
        return followPhoneTheme ? phoneTheme : localTheme;
    }

    boolean pendingTransfer() {
        return followPhoneTheme && onlineThemeTransfer.pending();
    }

    JSONObject buildAssetRequest(String id) throws JSONException {
        return onlineThemeTransfer.request(id);
    }

    void failTransfer() {
        onlineThemeTransfer.fail();
    }

    boolean retryChunk() {
        return onlineThemeTransfer.retryChunk();
    }

    void resetChunksSinceStatus() {
        themeChunksSinceStatus = 0;
    }

    boolean incrementAndCheckStatusSyncDue() {
        return ++themeChunksSinceStatus >= 12;
    }

    boolean acceptTransferChunk(JSONObject reply, Runnable refreshClock) throws IOException {
        ThemeConfig completed = onlineThemeTransfer.accept(reply);
        if (completed != null) {
            onlineThemeTransfer.clear();
            savePhoneTheme(completed, refreshClock);
            return true;
        }
        return false;
    }

    void receiveTheme(JSONObject reply, Runnable refreshClock) {
        JSONObject value = reply.optJSONObject("theme");
        ThemeConfig received = ThemeConfig.fromJson(value);
        if (received == null) return;
        String followToken = value.optString(ThemeConfig.FOLLOW_TOKEN);
        String retryToken = value.optString(WearThemeSync.RETRY_TOKEN);
        offeredThemeToken = WearThemeSync.validToken(retryToken) ? retryToken : followToken;
        offeredOnlineTheme = received.online();
        boolean ready = received.online() == null || onlineThemeTransfer.ready(received.online());
        if (followToken.length() == 36 && !followToken.equals(prefs.getString(THEME_FOLLOW_TOKEN_KEY, ""))) {
            if (!followPhoneTheme && !ready) savePhoneTheme(localTheme, refreshClock);
            followPhoneTheme = true;
            prefs.edit().putString(THEME_FOLLOW_TOKEN_KEY, followToken).putBoolean(FOLLOW_THEME_KEY, true).apply();
            refreshClock.run();
        }
        if (!ready) {
            if (followPhoneTheme) onlineThemeTransfer.offer(received, offeredThemeToken);
            return;
        }
        onlineThemeTransfer.clear();
        savePhoneTheme(received, refreshClock);
    }

    WearThemeSync.Report themeSyncReport() {
        WearThemeSync.Phase phase = null;
        if (offeredOnlineTheme != null && WearThemeSync.validToken(offeredThemeToken)) {
            if (!followPhoneTheme) phase = WearThemeSync.Phase.LOCAL;
            else if (onlineThemeTransfer.failedFor(offeredOnlineTheme, offeredThemeToken)) phase = WearThemeSync.Phase.FAILED;
            else if (onlineThemeTransfer.pending() || !offeredOnlineTheme.equals(phoneTheme.online())) {
                phase = WearThemeSync.Phase.SYNCING;
            } else phase = WearThemeSync.Phase.APPLIED;
        }
        return new WearThemeSync.Report(offeredThemeToken, phase);
    }

    void openThemeEditor(Activity activity, Runnable refreshClock, Runnable onUpdated) {
        ThemeEditor.showOnWatch(activity, themeStyles, localTheme,
                new ArrayList<>(readDownloadedThemes().values()), followPhoneTheme, (choice, follow) -> {
                    localTheme = choice;
                    followPhoneTheme = follow;
                    prefs.edit().putString(LOCAL_THEME_KEY, choice.encode()).putBoolean(FOLLOW_THEME_KEY, follow).apply();
                    refreshClock.run();
                    onUpdated.run();
                });
    }

    void renderTheme(Activity activity, ZonedDateTime now, WatchDashboardViews views,
                     int systemBarColor, Runnable onVariantChanged) {
        ThemeConfig active = activeTheme();
        ThemeConfig.Variant variant = active.activeVariant(now, ThemeStyles.systemVariant(activity));
        int shade = variant == ThemeConfig.Variant.DAY ? 0x1fe7eff4 : 0x1a0d1626;
        boolean hasArtwork = active.online() == null
                ? ThemeArtwork.show(views.themeBackdrop(), active.wearableAsset(variant), shade)
                : ThemeArtwork.show(views.themeBackdrop(),
                ThemeFiles.asset(activity, active.online(), OnlineTheme.Asset.watch(variant)), shade, 2);
        ThemeConfig.Variant next = hasArtwork ? variant : null;
        ThemeStyles.Palette palette = ThemeStyles.forVariant(next);
        String summary = (followPhoneTheme ? "跟随手机 · " : "") + active.summary(variant, ThemeConfig.SYSTEM_LABEL);
        views.applyThemeBackdrop(palette, hasArtwork, summary);
        if (themeVariant != next) {
            themeVariant = next;
            themeStyles.apply(palette);
            themeStyles.applySystemBars(activity.getWindow(), systemBarColor);
            onVariantChanged.run();
        }
    }

    private ThemeConfig readTheme(String key) {
        ThemeConfig value = ThemeConfig.parse(prefs.getString(key, ""));
        return value == null ? ThemeConfig.CLASSIC : value;
    }

    private void savePhoneTheme(ThemeConfig received, Runnable refreshClock) {
        if (received.equals(phoneTheme)) return;
        var editor = prefs.edit().putString(PHONE_THEME_KEY, received.encode());
        if (received.online() != null || phoneTheme.online() != null) {
            var downloaded = readDownloadedThemes();
            if (received.online() != null) downloaded.put(received.online().id(), received.online());
            var saved = new HashSet<String>();
            for (var theme : downloaded.values()) saved.add(ThemeConfig.CLASSIC.withOnline(theme).encode());
            editor.putStringSet(DOWNLOADED_THEMES_KEY, saved);
        }
        phoneTheme = received;
        editor.apply();
        if (followPhoneTheme) refreshClock.run();
    }

    private Map<String, OnlineTheme> readDownloadedThemes() {
        Map<String, OnlineTheme> downloaded = new TreeMap<>();
        for (String saved : prefs.getStringSet(DOWNLOADED_THEMES_KEY, Collections.emptySet())) {
            ThemeConfig config = ThemeConfig.parse(saved);
            if (config != null && config.online() != null && onlineThemeTransfer.ready(config.online())) {
                downloaded.put(config.online().id(), config.online());
            }
        }
        if (phoneTheme.online() != null && onlineThemeTransfer.ready(phoneTheme.online())) {
            downloaded.putIfAbsent(phoneTheme.online().id(), phoneTheme.online());
        }
        return downloaded;
    }
}
