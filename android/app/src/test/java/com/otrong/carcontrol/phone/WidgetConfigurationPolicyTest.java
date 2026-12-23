package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.appwidget.AppWidgetManager;

import java.util.List;

import org.junit.Test;

import static org.junit.Assert.*;

public final class WidgetConfigurationPolicyTest {

    @Test public void autoConfiguresOnBindOnlyWhenProviderDeclaresSystemConfigureActivity() {
        assertTrue(WidgetConfigurationPolicy.shouldAutoConfigureOnBind(true, true));
        assertFalse(WidgetConfigurationPolicy.shouldAutoConfigureOnBind(true, false));
        assertFalse(WidgetConfigurationPolicy.shouldAutoConfigureOnBind(false, true));
    }

    @Test public void detectsUninitializedSystemConfigurableCardAndClearsOnceReadingArrives() {
        // Uninitialized BYD initialLayout ("我的爱车", "---", "--%", validReading=false)
        assertTrue(WidgetConfigurationPolicy.needsConfiguration(true, true, false, false, false));
        // Populated BYD card ("豹豹巴士", "523 km", "95%", validReading=true)
        assertFalse(WidgetConfigurationPolicy.needsConfiguration(true, true, true, false, false));
        // Provider without AppWidgetProviderInfo.configure
        assertFalse(WidgetConfigurationPolicy.needsConfiguration(true, false, false, false, false));
        // Loading or unavailable states do not misreport as unconfigured
        assertFalse(WidgetConfigurationPolicy.needsConfiguration(true, true, false, true, false));
        assertFalse(WidgetConfigurationPolicy.needsConfiguration(true, true, false, false, true));
        assertFalse(WidgetConfigurationPolicy.needsConfiguration(false, true, false, false, false));
    }

    @Test public void exposesConfigureAndRebindButtonsAndClearHintsDuringDisarmedSetup() {
        // BYD unconfigured state (0/4 ready, disarmed): show both Configure (highlighted) and Rebind
        assertTrue(WidgetConfigurationPolicy.showsConfigureButton(false, false, true, true));
        assertTrue(WidgetConfigurationPolicy.showsRebindButton(false, false));
        assertEquals("待配置比亚迪小组件",
                WidgetConfigurationPolicy.mappingStatusOverride(false, false, true, true, "比亚迪", "比亚迪"));
        assertEquals("请点击下方「配置小组件」，在比亚迪选择车辆与车控按钮",
                WidgetConfigurationPolicy.setupHint(true, "比亚迪"));

        // BYD configured (4/4 ready, still disarmed): keep Configure available to tweak vehicle/slots, hide Rebind
        assertTrue(WidgetConfigurationPolicy.showsConfigureButton(false, true, true, true));
        assertFalse(WidgetConfigurationPolicy.showsRebindButton(false, true));
        assertEquals("",
                WidgetConfigurationPolicy.mappingStatusOverride(false, false, true, false, "比亚迪", "比亚迪"));
        assertEquals("请刷新车况或在比亚迪 App 核对小组件按钮",
                WidgetConfigurationPolicy.setupHint(false, "比亚迪"));

        // Chery / sub-process widget showing 未登录 (showsSetup=true, needsConfiguration=false): guide user to car tab
        assertEquals("请点击上方卡片打开奇瑞汽车，进入车控页刷新一次车况后切回",
                WidgetConfigurationPolicy.setupHint(false, true, "奇瑞汽车"));
        // System configure takes precedence if both flags are true
        assertEquals("请点击下方「配置小组件」，在比亚迪选择车辆与车控按钮",
                WidgetConfigurationPolicy.setupHint(true, true, "比亚迪"));
        assertEquals("仍未同步登录态，请点击上方卡片打开奇瑞汽车进入车控页刷新一次后切回",
                WidgetConfigurationPolicy.setupRefreshBlockedNote("奇瑞汽车"));

        // Armed state keeps home control panel compact (management remains in Settings -> 车辆 -> 官方小组件)
        assertFalse(WidgetConfigurationPolicy.showsConfigureButton(true, true, true, true));
        assertFalse(WidgetConfigurationPolicy.showsRebindButton(true, true));

        // Non-system-configure brand with in-card settings button: shown only while 0/4 unready & disarmed
        assertTrue(WidgetConfigurationPolicy.showsConfigureButton(false, false, false, true));
        assertFalse(WidgetConfigurationPolicy.showsConfigureButton(false, true, false, true));

        // Unavailable / guest setup messages retain higher precedence
        assertEquals("当前车辆不支持远程控制",
                WidgetConfigurationPolicy.mappingStatusOverride(true, true, true, true, "比亚迪", "比亚迪"));
        assertEquals("请在比亚迪 App 绑定车辆并配置小组件",
                WidgetConfigurationPolicy.mappingStatusOverride(false, true, true, true, "比亚迪", "比亚迪"));
    }

    @Test public void fallsBackToProviderBroadcastRefreshOnlyForUnconfiguredGuestOrPendingCards() {
        // Chery 未登录 (ll_nocar visible, ll_hascar gone -> no visible refresh button): allow broadcast refresh
        assertTrue(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, false, false, false, true, false));
        // Newly bound card whose initial RemoteViews has not arrived yet (layoutPending=true)
        assertTrue(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, false, false, false, false, true));

        // Normal logged-in card without a refresh button, read-only brand, system-configure card, loading, or unavailable
        assertFalse(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, false, false, false, false, false));
        assertFalse(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                true, false, false, false, false, true, false));
        assertFalse(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, true, false, false, false, true, false));
        assertFalse(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, true, false, false, true, false));
        assertFalse(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, false, true, false, true, false));
        assertFalse(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, false, false, true, true, false));
    }

    @Test public void refreshesSetupOrPendingCardOnHostResumeWithCooldown() {
        // Returning from Chery App (pausedSinceResume=true) while card shows 未登录 -> trigger reload & exposure nudge
        assertTrue(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, false, true, false, -1L, 10_000L));
        assertTrue(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, false, false, true, -1L, 10_000L));

        // Cold initial launch (pausedSinceResume=false) must not double-reload
        assertFalse(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                false, true, false, false, true, false, -1L, 10_000L));

        // Cooldown suppresses rapid consecutive nudges within 3s, then allows after 3s
        assertFalse(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, false, true, false, 10_000L, 12_999L));
        assertTrue(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, false, true, false, 10_000L, 13_000L));

        // Normal logged-in card, system-configure card, or unavailable card must not reload on resume
        assertFalse(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, false, false, false, -1L, 10_000L));
        assertFalse(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, true, false, true, false, -1L, 10_000L));
        assertFalse(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, true, true, false, -1L, 10_000L));
    }

    @Test public void mapsVerifiedExportedProviderCustomRefreshActions() {
        assertEquals(List.of("com.digitalmall.chery.ACTION_UPDATE_MYWIDGET"),
                WidgetConfigurationPolicy.providerCustomRefreshActions("com.digitalmall.chery"));
        assertEquals(List.of("com.ldk.vehicle_control.WIDGET_REFRESH"),
                WidgetConfigurationPolicy.providerCustomRefreshActions("com.chery.icar"));
        assertEquals(List.of(),
                WidgetConfigurationPolicy.providerCustomRefreshActions("com.geely.galaxy"));
        assertEquals(List.of(),
                WidgetConfigurationPolicy.providerCustomRefreshActions(""));
        assertEquals(List.of(),
                WidgetConfigurationPolicy.providerCustomRefreshActions(null));
    }

    @Test public void handlesSingleTaskEarlyCancelWithoutDroppingSessionUntilHostResumes() {
        var session = new WidgetConfigurationPolicy.ConfigureSession();
        session.start(108, 1_000L);
        assertTrue(session.isActive(1_000L));
        assertEquals(108, session.widgetId());

        // Cross-task launchMode="singleTask" (BYD WidgetSetActivity) immediately delivers RESULT_CANCELED
        // before MainActivity pauses. Session must stay alive so AppWidgetHost keeps listening.
        assertEquals(AppWidgetManager.INVALID_APPWIDGET_ID,
                session.onActivityResult(Activity.RESULT_CANCELED, 1_010L));
        assertTrue(session.isActive(1_010L));

        // MainActivity now pauses/stops while user configures vehicle & 4 slots in WidgetSetActivity.
        session.onHostPaused();
        assertTrue(session.pausedSinceLaunch());
        assertTrue(session.isActive(15_000L));

        // User saves in WidgetSetActivity and returns to MainActivity -> onResume completes session once.
        assertEquals(108, session.onHostResumed(20_000L));
        assertFalse(session.isActive(20_000L));
        assertEquals(AppWidgetManager.INVALID_APPWIDGET_ID, session.onHostResumed(20_010L));
    }

    @Test public void handlesStandardActivityForResultAndRestoresOrExpiresCleanly() {
        var session = new WidgetConfigurationPolicy.ConfigureSession();
        session.start(205, 5_000L);
        session.onHostPaused();

        // Simulate Activity recreation while external configuration screen is open
        int savedId = session.widgetId();
        boolean savedPaused = session.pausedSinceLaunch();
        long savedDeadline = session.deadlineElapsedMs();

        var restored = new WidgetConfigurationPolicy.ConfigureSession();
        restored.restore(savedId, savedPaused, savedDeadline, 12_000L);
        assertTrue(restored.isActive(12_000L));

        // Standard RESULT_OK completion on return
        assertEquals(205, restored.onActivityResult(Activity.RESULT_OK, 12_500L));
        assertFalse(restored.isActive(12_500L));
        // Subsequent onResume must not double-trigger
        assertEquals(AppWidgetManager.INVALID_APPWIDGET_ID, restored.onHostResumed(12_510L));

        // Timeout expiration clears stale session
        session.start(309, 10_000L);
        session.onHostPaused();
        long expiredAt = 10_000L + WidgetConfigurationPolicy.CONFIGURE_LISTEN_TIMEOUT_MS;
        assertFalse(session.isActive(expiredAt));
        assertEquals(AppWidgetManager.INVALID_APPWIDGET_ID, session.onHostResumed(expiredAt));
    }
}
