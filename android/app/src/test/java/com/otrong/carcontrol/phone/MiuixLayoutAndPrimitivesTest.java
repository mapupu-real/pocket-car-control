package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class MiuixLayoutAndPrimitivesTest {

    @Test
    public void squircleGeometryClampsRadiusAndComputesG2ControlArm() {
        assertEquals(0f, MiuixUiPrimitives.clampedCornerRadius(0f, 100f, 23f), 0.001f);
        assertEquals(0f, MiuixUiPrimitives.clampedCornerRadius(200f, 100f, -5f), 0.001f);
        assertEquals(23f, MiuixUiPrimitives.clampedCornerRadius(320f, 140f, 23f), 0.001f);
        // Pill clamping when requested radius exceeds half of shortest side
        assertEquals(24f, MiuixUiPrimitives.clampedCornerRadius(200f, 48f, 30f), 0.001f);
        assertEquals(23f * 0.62f, MiuixUiPrimitives.controlArmOffset(23f), 0.001f);

        assertEquals(0f, MiuixUiPrimitives.headerCollapseFraction(0, 112), 0.001f);
        assertEquals(0.5f, MiuixUiPrimitives.headerCollapseFraction(56, 112), 0.001f);
        assertEquals(1f, MiuixUiPrimitives.headerCollapseFraction(240, 112), 0.001f);
        assertEquals(1.0f, MiuixUiPrimitives.headerTitleScale(0f), 0.001f);
        assertEquals(0.95f, MiuixUiPrimitives.headerTitleScale(0.5f), 0.001f);
        assertEquals(0.90f, MiuixUiPrimitives.headerTitleScale(1f), 0.001f);
    }

    @Test
    public void paletteMapperAndDayDetectionUnifyPrimaryAndSecondaryScreens() {
        assertEquals(MiuixUiPrimitives.PALETTE_DARK, MiuixUiPrimitives.paletteFor(null));
        assertEquals(MiuixUiPrimitives.HYPER_BLUE_DARK, MiuixUiPrimitives.paletteFor(null).accent());

        assertEquals(MiuixUiPrimitives.PALETTE_LIGHT, MiuixUiPrimitives.paletteFor(ThemeStyles.DAY));
        assertEquals(MiuixUiPrimitives.HYPER_BLUE_DAY, MiuixUiPrimitives.paletteFor(ThemeStyles.DAY).accent());
        assertTrue(MiuixUiPrimitives.isDayPalette(ThemeStyles.DAY));
        assertTrue(MiuixUiPrimitives.isDayPalette(MiuixUiPrimitives.PALETTE_LIGHT));
        assertTrue(ThemeDialogs.isDayPalette(ThemeStyles.DAY));

        assertEquals(MiuixUiPrimitives.PALETTE_NIGHT_GLASS, MiuixUiPrimitives.paletteFor(ThemeStyles.NIGHT));
        assertEquals(MiuixUiPrimitives.HYPER_BLUE_NIGHT_GLASS, MiuixUiPrimitives.paletteFor(ThemeStyles.NIGHT).accent());
        assertFalse(MiuixUiPrimitives.isDayPalette(ThemeStyles.NIGHT));
        assertFalse(MiuixUiPrimitives.isDayPalette(null));

        assertEquals(23, MiuixUiPrimitives.upgradedCardRadiusDp(18));
        assertEquals(23, MiuixUiPrimitives.upgradedCardRadiusDp(20));
        assertEquals(20, MiuixUiPrimitives.upgradedCardRadiusDp(16));
        assertEquals(18, MiuixUiPrimitives.upgradedCardRadiusDp(14));
    }

    @Test
    public void layoutModeDefaultsToSchemeBThreeTabAndParsesClassicCleanly() {
        assertEquals(HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.parseMode(null));
        assertEquals(HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.parseMode(""));
        assertEquals(HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.parseMode("three_tab"));
        assertEquals(HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.parseMode("classic"));
        assertEquals(HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.parseMode(" CLASSIC "));

        assertEquals(HomeLayoutMode.Tab.COCKPIT, HomeLayoutMode.parseTab(null));
        assertEquals(HomeLayoutMode.Tab.SEAMLESS, HomeLayoutMode.parseTab("seamless"));
        assertEquals(HomeLayoutMode.Tab.WEARABLE, HomeLayoutMode.parseTab("wearable"));
    }

    @Test
    public void schemeBThreeTabKeepsCockpitGhostAliveAcrossSeamlessAndWearableTabs() {
        // Redline 1: On Cockpit tab or Classic mode, primary cockpit scroll is active in foreground.
        assertFalse(HomeLayoutMode.shouldGhostKeepAliveCockpitScroll(
                HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.Tab.SEAMLESS));
        assertFalse(HomeLayoutMode.shouldGhostKeepAliveCockpitScroll(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.COCKPIT));
        assertFalse(HomeLayoutMode.showsFeatureTabOverlay(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.COCKPIT));

        // On Seamless and Wearable tabs, primary cockpit scroll stays View.VISIBLE in ghost keep-alive mode.
        assertTrue(HomeLayoutMode.shouldGhostKeepAliveCockpitScroll(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS));
        assertTrue(HomeLayoutMode.shouldGhostKeepAliveCockpitScroll(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.WEARABLE));
        assertTrue(HomeLayoutMode.showsFeatureTabOverlay(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS));
        assertTrue(HomeLayoutMode.showsFeatureTabOverlay(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.WEARABLE));
    }

    @Test
    public void schemeBDistributesPanelsIntoCockpitSeamlessAndWearableWithCoLocatedLogs() {
        // Tab 1 (座舱): hides all 5 secondary feature cards so cockpit + auth bar stay crisp
        for (HomeFeature f : HomeFeature.values()) {
            assertFalse(HomeLayoutMode.showsFeaturePanel(
                    HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.COCKPIT, f, true, false));
        }

        // Tab 2 (无感): shows Bluetooth Key + Voice + Quick Tiles (even if unchecked in old single-page prefs)
        assertTrue(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS, HomeFeature.BLUETOOTH_KEY, false, false));
        assertTrue(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS, HomeFeature.VOICE, false, false));
        assertTrue(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS, HomeFeature.QUICK_TILES, false, false));
        assertFalse(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS, HomeFeature.WEARABLE, true, false));
        assertFalse(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS, HomeFeature.LOGS, true, false));

        // Read-only brands still suppress Voice & Quick Tiles on Seamless tab
        assertFalse(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS, HomeFeature.VOICE, true, true));
        assertFalse(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS, HomeFeature.QUICK_TILES, true, true));

        // Tab 3 (穿戴): shows Wearable 2x2 card + co-located Runtime Logs right below it!
        assertTrue(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.WEARABLE, HomeFeature.WEARABLE, false, false));
        assertTrue(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.WEARABLE, HomeFeature.LOGS, false, false));
        assertFalse(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.WEARABLE, HomeFeature.BLUETOOTH_KEY, true, false));
        assertEquals(List.of(HomeFeature.WEARABLE, HomeFeature.LOGS),
                HomeLayoutMode.orderedFeaturesFor(
                        HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.WEARABLE, List.of()));
    }

    @Test
    public void classicSinglePageModePreservesUserCheckboxesAndCustomOrderingVerbatim() {
        assertFalse(HomeLayoutMode.showsBottomNavBar(HomeLayoutMode.Mode.CLASSIC));
        assertEquals(0, HomeLayoutMode.extraBottomScrollPaddingDp(HomeLayoutMode.Mode.CLASSIC));
        assertTrue(HomeLayoutMode.extraBottomScrollPaddingDp(HomeLayoutMode.Mode.THREE_TAB) >= 72);

        List<HomeFeature> customOrder = List.of(
                HomeFeature.WEARABLE,
                HomeFeature.LOGS,
                HomeFeature.BLUETOOTH_KEY,
                HomeFeature.VOICE,
                HomeFeature.QUICK_TILES);
        assertEquals(customOrder, HomeLayoutMode.orderedFeaturesFor(
                HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.Tab.WEARABLE, customOrder));

        assertTrue(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.Tab.COCKPIT, HomeFeature.LOGS, true, false));
        assertFalse(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.Tab.COCKPIT, HomeFeature.LOGS, false, false));
    }

    @Test
    public void deepLinkAndBackNavigationPoliciesRouteSmoothly() {
        assertEquals(HomeLayoutMode.Tab.SEAMLESS,
                HomeLayoutMode.tabForDeepLink(HomeLayoutMode.DeepLinkTarget.BLUETOOTH_KEY_NOTIFICATION));
        assertEquals(HomeLayoutMode.Tab.WEARABLE,
                HomeLayoutMode.tabForDeepLink(HomeLayoutMode.DeepLinkTarget.WEAR_INSTALLER_RETURN));
        assertEquals(HomeLayoutMode.Tab.WEARABLE,
                HomeLayoutMode.tabForDeepLink(HomeLayoutMode.DeepLinkTarget.ONBOARDING_WEAR_STEP));
        assertEquals(HomeLayoutMode.Tab.COCKPIT,
                HomeLayoutMode.tabForDeepLink(HomeLayoutMode.DeepLinkTarget.COCKPIT_CONTROL));

        // Back button returns from Seamless/Wearable to Cockpit when no subpage is open
        assertTrue(HomeLayoutMode.shouldInterceptBackToCockpit(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS, false));
        assertTrue(HomeLayoutMode.shouldInterceptBackToCockpit(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.WEARABLE, false));
        assertFalse(HomeLayoutMode.shouldInterceptBackToCockpit(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS, true));
        assertFalse(HomeLayoutMode.shouldInterceptBackToCockpit(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.COCKPIT, false));
        assertFalse(HomeLayoutMode.shouldInterceptBackToCockpit(
                HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.Tab.SEAMLESS, false));
    }
}
