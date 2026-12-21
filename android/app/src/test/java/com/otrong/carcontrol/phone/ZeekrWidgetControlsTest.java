package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class ZeekrWidgetControlsTest {
    @Test public void zeekrIconCatalogCoversClosedUnlockedAndOpenTrunkAcrossVehicleTypes() {
        Map<String, WidgetIcons.Match> icons = WidgetIcons.zeekrIcons();
        for (String closedOrUnlocked : List.of(
                "back", "back_suv", "back_mpv",
                "back_unlock", "back_unlock_suv", "back_unlock_mpv")) {
            assertEquals(closedOrUnlocked,
                    new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN),
                    icons.get(closedOrUnlocked));
        }
        for (String opened : List.of("back_open", "back_open_suv", "back_open_mpv")) {
            assertEquals(opened,
                    new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE),
                    icons.get(opened));
        }
    }

    @Test public void zeekrIconCatalogCoversAllCustomizableV5Controls() {
        Map<String, WidgetIcons.Match> icons = WidgetIcons.zeekrIcons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED), icons.get("lock"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED), icons.get("unlock"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), icons.get("air"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), icons.get("air_open"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, ""), icons.get("search"));

        assertEquals(new WidgetIcons.Match(CarAction.SENTRY, "", ControlDirection.OPEN),
                icons.get("vehicle_widget_car_sentry"));
        assertEquals(new WidgetIcons.Match(CarAction.SENTRY, "", ControlDirection.CLOSE),
                icons.get("vehicle_ic_sentry_open"));

        assertEquals(new WidgetIcons.Match(CarAction.CHARGE_PORT, "", ControlDirection.OPEN),
                icons.get("vehicle_widget_quicker_charge_fast_close"));
        assertEquals(new WidgetIcons.Match(CarAction.CHARGE_PORT, "", ControlDirection.CLOSE),
                icons.get("vehicle_widget_quicker_charge_fast_open"));

        assertEquals(new WidgetIcons.Match(CarAction.DEFROST, "", ControlDirection.OPEN),
                icons.get("vehicle_widget_env_hot"));
        assertEquals(new WidgetIcons.Match(CarAction.DEFROST, "", ControlDirection.CLOSE),
                icons.get("vehicle_env_hot_open"));

        assertEquals(new WidgetIcons.Match(CarAction.PURIFY, "", ControlDirection.OPEN),
                icons.get("vehicle_widget_env_wind_normal"));
        assertEquals(new WidgetIcons.Match(CarAction.PURIFY, "", ControlDirection.CLOSE),
                icons.get("vehicle_env_wind_open"));
    }

    @Test public void zeekrPreservesLastValidReadingDuringRefreshSpinnerOrTransientActionBanner() {
        assertTrue(GalaxyWidgets.shouldPreserveZeekrReading(true, true, true, true, false));
        assertTrue(GalaxyWidgets.shouldPreserveZeekrReading(true, true, true, false, true));
        assertFalse(GalaxyWidgets.shouldPreserveZeekrReading(true, true, true, false, false));
        assertFalse(GalaxyWidgets.shouldPreserveZeekrReading(true, false, true, true, true));
        assertFalse(GalaxyWidgets.shouldPreserveZeekrReading(true, true, false, true, true));
        assertFalse(GalaxyWidgets.shouldPreserveZeekrReading(false, true, true, true, true));
    }

    @Test public void zeekrMiHomeVoiceSupportsV5ControlsWithoutLeakingToGeely() {
        MiHomeVoice voice = new MiHomeVoice();
        for (String code : List.of("ZEEKR_V1:SENTRY", "ZEEKR_V1:DEFROST", "ZEEKR_V1:PURIFY",
                "ZEEKR_V1:CHARGE_PORT_OPEN", "ZEEKR_V1:CHARGE_PORT_CLOSE",
                "ZEEKR_V1:TRUNK", "ZEEKR_V1:TRUNK_TOGGLE")) {
            assertNotNull(code, voice.parse(BrandConfig.ZEEKR,
                    new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "id", 10_000, code, null, null)));
        }
        for (String geelyUnsupported : List.of("GEELY_V1:SENTRY", "GEELY_V1:DEFROST",
                "GEELY_V1:CHARGE_PORT_OPEN", "GEELY_V1:TRUNK")) {
            assertNull(geelyUnsupported, voice.parse(BrandConfig.GEELY,
                    new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "id", 10_000, geelyUnsupported, null, null)));
        }

        var slots = BrandConfig.ZEEKR.slots;
        int cardId = 23;
        var snapshot = MiHomeCommandList.read(BrandConfig.ZEEKR, cardId, true, Set.copyOf(slots), Map.of(
                CarAction.LOCK, control(slots.get(0), "解锁车门", ControlDirection.UNLOCK),
                CarAction.CLIMATE, control(slots.get(1), "开启空调", ControlDirection.OPEN),
                CarAction.TRUNK, control(slots.get(2), "关闭后备箱", null),
                CarAction.SENTRY, control(slots.get(3), "开启哨兵模式", ControlDirection.OPEN)));
        assertEquals(MiHomeCommandList.CardState.READABLE, snapshot.state());
        assertEquals(Set.of("车锁", "空调", "后备箱", "哨兵模式"), Set.copyOf(snapshot.functions()));
        assertEquals("已配置", status(snapshot, "ZEEKR_V1:TRUNK"));
        assertEquals("已配置", status(snapshot, "ZEEKR_V1:TRUNK_TOGGLE"));
        assertEquals("已配置", status(snapshot, "ZEEKR_V1:SENTRY"));

        var chargePortOpen = MiHomeCommandList.read(BrandConfig.ZEEKR, cardId, true, Set.of(slots.get(0)), Map.of(
                CarAction.CHARGE_PORT, control(slots.get(0), "关闭充电口盖", ControlDirection.CLOSE)));
        assertEquals("已配置 · 当前方向不可用", status(chargePortOpen, "ZEEKR_V1:CHARGE_PORT_OPEN"));
        assertEquals("已配置", status(chargePortOpen, "ZEEKR_V1:CHARGE_PORT_CLOSE"));
    }

    private static BrandAdapter.Control control(String slot, String title, ControlDirection direction) {
        return new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.ZEEKR, 23, 1, slot, "fp-" + slot, title, "", direction, null, 0), "");
    }

    private static String status(MiHomeCommandList.Snapshot snapshot, String code) {
        return snapshot.rows().stream().filter(row -> row.code().equals(code)).findFirst().orElseThrow().status();
    }
}
