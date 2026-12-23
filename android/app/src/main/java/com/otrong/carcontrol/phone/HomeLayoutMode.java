package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java layout mode and 3-tab routing policy supporting lossless runtime switching between
 * Scheme B 3-tab navigation ({@code 座舱 · 无感 · 穿戴}) and classic single-page vertical scroll
 * ({@code 经典直屏}).
 */
final class HomeLayoutMode {
    static final String PREF_LAYOUT_MODE = "home.layoutMode.v1";
    static final String PREF_ACTIVE_TAB = "home.activeTab.v1";

    enum Mode {
        THREE_TAB("three_tab", "底部三栏", "座舱 · 无感 · 穿戴"),
        CLASSIC("classic", "经典直屏", "单页纵向直滚");

        final String key;
        final String shortTitle;
        final String subtitle;

        Mode(String key, String shortTitle, String subtitle) {
            this.key = key;
            this.shortTitle = shortTitle;
            this.subtitle = subtitle;
        }
    }

    enum Tab {
        COCKPIT("cockpit", "座舱"),
        SEAMLESS("seamless", "无感"),
        WEARABLE("wearable", "穿戴");

        final String key;
        final String label;

        Tab(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    enum DeepLinkTarget {
        COCKPIT_CONTROL,
        BLUETOOTH_KEY_NOTIFICATION,
        WEAR_INSTALLER_RETURN,
        ONBOARDING_WEAR_STEP
    }

    private HomeLayoutMode() {}

    static Mode parseMode(String raw) {
        if (Mode.CLASSIC.key.equalsIgnoreCase(raw == null ? "" : raw.trim())) {
            return Mode.CLASSIC;
        }
        return Mode.THREE_TAB;
    }

    static Mode fromPreferences(SharedPreferences prefs) {
        if (prefs == null) return Mode.THREE_TAB;
        return parseMode(prefs.getString(PREF_LAYOUT_MODE, Mode.THREE_TAB.key));
    }

    static void saveMode(SharedPreferences prefs, Mode mode) {
        if (prefs == null || mode == null) return;
        prefs.edit().putString(PREF_LAYOUT_MODE, mode.key).apply();
    }

    static Tab parseTab(String raw) {
        if (raw == null) return Tab.COCKPIT;
        String clean = raw.trim();
        for (Tab tab : Tab.values()) {
            if (tab.key.equalsIgnoreCase(clean)) {
                return tab;
            }
        }
        return Tab.COCKPIT;
    }

    static Tab activeTabFromPreferences(SharedPreferences prefs) {
        if (prefs == null) return Tab.COCKPIT;
        return parseTab(prefs.getString(PREF_ACTIVE_TAB, Tab.COCKPIT.key));
    }

    static void saveActiveTab(SharedPreferences prefs, Tab tab) {
        if (prefs == null || tab == null) return;
        prefs.edit().putString(PREF_ACTIVE_TAB, tab.key).apply();
    }

    static boolean showsBottomNavBar(Mode mode) {
        return mode == Mode.THREE_TAB;
    }

    /**
     * Architecture Redline 1: Whenever the user switches to {@link Tab#SEAMLESS} or
     * {@link Tab#WEARABLE} in 3-tab mode, the primary cockpit ScrollView MUST stay
     * {@code View.VISIBLE} with {@code alpha = 0f} and touch/focus blocked rather than
     * {@code View.GONE} or {@code View.INVISIBLE}, keeping {@code KeepAliveWidgetContainer}
     * permanently laid out and live in the window tree.
     */
    static boolean shouldGhostKeepAliveCockpitScroll(Mode mode, Tab activeTab) {
        return mode == Mode.THREE_TAB && activeTab != Tab.COCKPIT;
    }

    static boolean showsFeatureTabOverlay(Mode mode, Tab activeTab) {
        return mode == Mode.THREE_TAB && activeTab != Tab.COCKPIT;
    }

    static boolean showsLedgerFloatingButton(Mode mode, Tab activeTab, boolean ledgerEnabled) {
        if (!ledgerEnabled) return false;
        return mode == Mode.CLASSIC || activeTab == Tab.COCKPIT;
    }

    static int extraBottomScrollPaddingDp(Mode mode) {
        return mode == Mode.THREE_TAB ? 78 : 0;
    }

    static int extraLedgerFabBottomMarginDp(Mode mode) {
        return mode == Mode.THREE_TAB ? 70 : 0;
    }

    static boolean showsFeaturePanel(
            Mode mode,
            Tab activeTab,
            HomeFeature feature,
            boolean classicUserChecked,
            boolean brandReadOnly) {
        if (feature == null) return false;
        boolean controlFeature = feature == HomeFeature.QUICK_TILES || feature == HomeFeature.VOICE;
        if (brandReadOnly && controlFeature) {
            return false;
        }
        if (mode == Mode.CLASSIC) {
            return classicUserChecked;
        }
        Tab tab = activeTab == null ? Tab.COCKPIT : activeTab;
        return switch (tab) {
            case COCKPIT -> false;
            case SEAMLESS -> feature == HomeFeature.BLUETOOTH_KEY
                    || feature == HomeFeature.VOICE
                    || feature == HomeFeature.QUICK_TILES;
            case WEARABLE -> feature == HomeFeature.WEARABLE
                    || feature == HomeFeature.LOGS;
        };
    }

    static List<HomeFeature> orderedFeaturesFor(Mode mode, Tab activeTab, List<HomeFeature> classicOrder) {
        if (mode == Mode.CLASSIC) {
            return classicOrder == null ? List.of(HomeFeature.values()) : List.copyOf(classicOrder);
        }
        Tab tab = activeTab == null ? Tab.COCKPIT : activeTab;
        return switch (tab) {
            case COCKPIT -> List.of();
            case SEAMLESS -> List.of(
                    HomeFeature.BLUETOOTH_KEY,
                    HomeFeature.VOICE,
                    HomeFeature.QUICK_TILES);
            case WEARABLE -> List.of(
                    HomeFeature.WEARABLE,
                    HomeFeature.LOGS);
        };
    }

    /**
     * Returns all 5 {@link HomeFeature}s in deterministic container order for 3-tab mode:
     * Seamless carrier cards first, followed by Wearable + co-located Runtime Logs.
     */
    static List<HomeFeature> threeTabContainerOrder() {
        List<HomeFeature> all = new ArrayList<>(5);
        all.add(HomeFeature.BLUETOOTH_KEY);
        all.add(HomeFeature.VOICE);
        all.add(HomeFeature.QUICK_TILES);
        all.add(HomeFeature.WEARABLE);
        all.add(HomeFeature.LOGS);
        return all;
    }

    static Tab tabForDeepLink(DeepLinkTarget target) {
        if (target == null) return Tab.COCKPIT;
        return switch (target) {
            case BLUETOOTH_KEY_NOTIFICATION -> Tab.SEAMLESS;
            case WEAR_INSTALLER_RETURN, ONBOARDING_WEAR_STEP -> Tab.WEARABLE;
            case COCKPIT_CONTROL -> Tab.COCKPIT;
        };
    }

    static boolean shouldInterceptBackToCockpit(Mode mode, Tab activeTab, boolean hasOpenSubpage) {
        return !hasOpenSubpage && mode == Mode.THREE_TAB && activeTab != null && activeTab != Tab.COCKPIT;
    }
}
