package com.otrong.carcontrol.phone;

import android.Manifest;

import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.WearThemeSync;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class PhoneControllersTest {

    @Test public void homeFeatureParseOrderInsertsNewQuickTilesAfterBluetoothKeyAndRoundTrips() {
        List<HomeFeature> legacyOrder = HomeFeature.parseOrder("voice,bluetooth_key,wearable,logs");
        assertEquals(List.of(
                HomeFeature.VOICE,
                HomeFeature.BLUETOOTH_KEY,
                HomeFeature.QUICK_TILES,
                HomeFeature.WEARABLE,
                HomeFeature.LOGS
        ), legacyOrder);
        assertEquals("voice,bluetooth_key,quick_tiles,wearable,logs",
                HomeFeature.serializeOrder(legacyOrder));
    }

    @Test public void homeFeatureParseOrderDeduplicatesAndIgnoresUnknownKeys() {
        List<HomeFeature> order = HomeFeature.parseOrder("logs,unknown,logs,voice");
        assertEquals(List.of(
                HomeFeature.LOGS,
                HomeFeature.VOICE,
                HomeFeature.BLUETOOTH_KEY,
                HomeFeature.QUICK_TILES,
                HomeFeature.WEARABLE
        ), order);
    }

    @Test public void bluetoothKeyPanelStateLabelExtractsPauseReasonOrFallsBackToScanLabel() {
        assertEquals("未监测", BluetoothKeyPanelController.keyPanelStateLabel(
                MainActivity.KeyStep.READY, false, GalaxyProximity.ScanState.STOPPED, ""));
        assertEquals("监测中 · 平衡扫描", BluetoothKeyPanelController.keyPanelStateLabel(
                MainActivity.KeyStep.MONITORING, true, GalaxyProximity.ScanState.BALANCED, "信号正常"));
        assertEquals("监测中 · 快速扫描", BluetoothKeyPanelController.keyPanelStateLabel(
                MainActivity.KeyStep.MONITORING, true, GalaxyProximity.ScanState.FAST, ""));
        assertEquals("已暂停 · 家庭 Wi-Fi 静默", BluetoothKeyPanelController.keyPanelStateLabel(
                MainActivity.KeyStep.MONITORING, true, GalaxyProximity.ScanState.PAUSED,
                "家庭 Wi-Fi 静默 · 离开后自动恢复\n附加说明"));
    }

    @Test public void wearableTriggerModeButtonLabelReflectsDialogAndLongPressModes() {
        assertEquals("车控触发方式 · 弹框确认", WearableSectionController.triggerModeButtonLabel(false));
        assertEquals("车控触发方式 · 长按触发", WearableSectionController.triggerModeButtonLabel(true));
        assertEquals("蓝河手表确认、执行与异常提示时短震",
                WearableSectionController.hapticsSubtitleLabel(WearDeviceMode.BLUEOS));
        assertEquals("轻量版手环确认、执行与异常提示时短震",
                WearableSectionController.hapticsSubtitleLabel(WearDeviceMode.XIAOMI_VELA));
    }

    @Test public void wearableBatteryOptimizationHintShowsOnlyWhenServiceRunningAndNotExempt() {
        assertTrue(WearableSectionController.shouldShowBatteryOptimizationHint(true, false));
        assertFalse(WearableSectionController.shouldShowBatteryOptimizationHint(true, true));
        assertFalse(WearableSectionController.shouldShowBatteryOptimizationHint(false, false));
        assertFalse(WearableSectionController.shouldShowBatteryOptimizationHint(false, true));
    }

    @Test public void wearDeviceModeMigrationAndChannelIsolation() {
        // Unset preference migrates smoothly from existing persisted device footprints.
        assertEquals(WearDeviceMode.BLUEOS, WearDeviceMode.resolve("", true, false));
        assertEquals(WearDeviceMode.BLUEOS, WearDeviceMode.resolve("", true, true));
        assertEquals(WearDeviceMode.ANDROID_WATCH, WearDeviceMode.resolve("", false, true));
        assertEquals(WearDeviceMode.AUTO, WearDeviceMode.resolve("", false, false));

        // Explicit user selection overrides legacy inferred state.
        assertEquals(WearDeviceMode.XIAOMI_VELA, WearDeviceMode.resolve("vela", true, true));
        assertEquals(WearDeviceMode.ANDROID_WATCH, WearDeviceMode.resolve("android_watch", true, false));
        assertEquals(WearDeviceMode.BLUEOS, WearDeviceMode.resolve("blueos", false, false));
        assertEquals(WearDeviceMode.AUTO, WearDeviceMode.resolve("auto", true, true));

        // BlueOS UI and BLE GATT transport are strictly isolated to BLUEOS mode.
        assertFalse(WearDeviceMode.XIAOMI_VELA.showsBlueOsControls());
        assertFalse(WearDeviceMode.ANDROID_WATCH.showsBlueOsControls());
        assertFalse(WearDeviceMode.AUTO.showsBlueOsControls());
        assertTrue(WearDeviceMode.BLUEOS.showsBlueOsControls());

        assertTrue(WearDeviceMode.XIAOMI_VELA.runsVela());
        assertFalse(WearDeviceMode.XIAOMI_VELA.runsSpp());
        assertFalse(WearDeviceMode.XIAOMI_VELA.runsBlueOs());
        assertTrue(WearDeviceMode.XIAOMI_VELA.showsAutoExitControl());
        assertTrue(WearDeviceMode.AUTO.showsAutoExitControl());

        assertFalse(WearDeviceMode.ANDROID_WATCH.runsVela());
        assertTrue(WearDeviceMode.ANDROID_WATCH.runsSpp());
        assertFalse(WearDeviceMode.ANDROID_WATCH.runsBlueOs());
        assertFalse(WearDeviceMode.ANDROID_WATCH.showsVelaBandControls());
        assertFalse(WearDeviceMode.ANDROID_WATCH.showsAutoExitControl());
        assertTrue(WearDeviceMode.ANDROID_WATCH.showsThemePreview());

        assertFalse(WearDeviceMode.BLUEOS.runsVela());
        assertFalse(WearDeviceMode.BLUEOS.runsSpp());
        assertTrue(WearDeviceMode.BLUEOS.runsBlueOs());
        assertTrue(WearDeviceMode.BLUEOS.showsVelaBandControls());
        assertFalse(WearDeviceMode.BLUEOS.showsAutoExitControl());
        assertTrue(WearDeviceMode.BLUEOS.showsThemePreview());

        assertEquals("穿戴设备类型 · 安卓手表 APK", WearDeviceMode.buttonLabel(WearDeviceMode.ANDROID_WATCH));
        assertEquals(4, WearDeviceMode.dialogChoiceLabels().length);
    }

    @Test public void blueOsWearCommunicationRequestsBluetoothScanOnApi31Plus() {
        assertEquals(List.of(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN),
                WearableSectionController.requiredWearCommunicationPermissions(34, false, false, true, false));
        assertEquals(List.of(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.POST_NOTIFICATIONS),
                WearableSectionController.requiredWearCommunicationPermissions(34, true, false, true, true));
        assertEquals(List.of(),
                WearableSectionController.requiredWearCommunicationPermissions(34, true, false, false, false));
        assertEquals(List.of(),
                WearableSectionController.requiredWearCommunicationPermissions(30, false, false, true, true));
    }

    @Test public void configBroadcastCoversVelaSppAndBlueOsBleTransports() {
        assertTrue(WearLink.supportsConfigBroadcast(ModuleRegistry.Wear.VELA));
        assertTrue(WearLink.supportsConfigBroadcast(ModuleRegistry.Wear.SPP));
        assertTrue(WearLink.supportsConfigBroadcast(ModuleRegistry.Wear.BLUEOS_BLE));
    }

    @Test public void sanitizeBlueOsThemeAndWirePayloadsExcludeBandAutoExitSeconds() throws Exception {
        JSONObject raw = new JSONObject()
                .put("themeId", "ridge")
                .put("mode", "fixed")
                .put("variant", "night")
                .put("dayStartMinute", 360)
                .put("nightStartMinute", 1080)
                .put("online", new JSONObject().put("id", "custom_photo"))
                .put(ThemeConfig.FOLLOW_TOKEN, "tok_follow")
                .put(WearThemeSync.RETRY_TOKEN, "tok_retry");

        JSONObject cleaned = GarageApp.sanitizeBlueOsTheme(raw);
        assertEquals("ridge", cleaned.getString("themeId"));
        assertEquals("fixed", cleaned.getString("mode"));
        assertEquals("night", cleaned.getString("variant"));
        assertFalse(cleaned.has("online"));
        assertFalse(cleaned.has(ThemeConfig.FOLLOW_TOKEN));
        assertFalse(cleaned.has(WearThemeSync.RETRY_TOKEN));

        JSONObject bandDisplayJson = new JSONObject().put("twoPage", true).put("revision", 3);
        JSONObject hello = BandMessage.helloReply("hello_1", "0.6.29").put("autoExitSeconds", 10);
        GarageApp.applyBlueOsHelloFields(hello, cleaned, bandDisplayJson);
        assertFalse("BLUEOS_BLE hello-reply must never carry band autoExitSeconds", hello.has("autoExitSeconds"));
        assertEquals("ridge", hello.getJSONObject("theme").getString("themeId"));
        assertTrue(hello.getJSONObject("bandDisplay").getBoolean("twoPage"));

        JSONObject state = new JSONObject()
                .put("type", "reply")
                .put("autoExitSeconds", 10)
                .put("carImageHash", "abc")
                .put("carImageChunks", 4)
                .put("noCarImage", true);
        GarageApp.applyBlueOsStateFields(state, cleaned, bandDisplayJson);
        assertFalse("BLUEOS_BLE state reply must never carry band autoExitSeconds", state.has("autoExitSeconds"));
        assertFalse(state.has("carImageHash"));
        assertFalse(state.has("carImageChunks"));
        assertFalse(state.has("noCarImage"));
        assertEquals("ridge", state.getJSONObject("theme").getString("themeId"));
    }
}
