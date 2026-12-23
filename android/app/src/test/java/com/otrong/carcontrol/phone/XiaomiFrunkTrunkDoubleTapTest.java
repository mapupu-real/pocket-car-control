package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class XiaomiFrunkTrunkDoubleTapTest {

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject xiaomiJson() throws Exception {
        return new JSONObject(new String(
                Files.readAllBytes(brandPacksDir().resolve("xiaomi.json")), StandardCharsets.UTF_8));
    }

    @Test public void verifiedXiaomiV1EnablesBuiltInFrunkAndTrunkDoubleTapWithoutReimport() throws Exception {
        BrandPack verified = BrandPackStore.verified(
                Files.readAllBytes(brandPacksDir().resolve("xiaomi-v1.brandpack")));
        BrandConfig xiaomi = new BrandConfig(verified);

        assertEquals("XIAOMI", xiaomi.id);
        assertNull(verified.controls().doubleTapConfirm());
        assertNotNull(xiaomi.doubleTapConfirm());
        assertEquals(Set.of(CarAction.TRUNK, CarAction.LI_FRUNK), xiaomi.doubleTapConfirm().actions());
        assertEquals(700L, xiaomi.secondTapMinDelayMs(CarAction.TRUNK));
        assertEquals(4_000L, xiaomi.secondTapTimeoutMs(CarAction.TRUNK));
        assertEquals(700L, xiaomi.secondTapMinDelayMs(CarAction.LI_FRUNK));
        assertEquals(4_000L, xiaomi.secondTapTimeoutMs(CarAction.LI_FRUNK));
        assertTrue(xiaomi.requiresDoubleTapConfirm(CarAction.TRUNK));
        assertTrue(xiaomi.requiresSecondTap(CarAction.TRUNK));
        assertTrue(xiaomi.requiresDoubleTapConfirm(CarAction.LI_FRUNK));
        assertTrue(xiaomi.requiresSecondTap(CarAction.LI_FRUNK));

        for (CarAction singleTap : List.of(
                CarAction.LOCK, CarAction.CLIMATE, CarAction.DEFROST, CarAction.SENTRY,
                CarAction.WINDOW_VENT, CarAction.WINDOW_OPEN, CarAction.FIND)) {
            assertFalse(singleTap.id, xiaomi.requiresDoubleTapConfirm(singleTap));
            assertFalse(singleTap.id, xiaomi.requiresSecondTap(singleTap));
            assertEquals(0L, xiaomi.secondTapMinDelayMs(singleTap));
        }

        // Background widget broadcast passes second-tap gate even when foregroundLaunch toggle is disabled.
        assertFalse(xiaomi.controls.foregroundLaunch());
        assertTrue(ActionRouter.canCompleteSecondTap(
                true, true, true, xiaomi.controls.foregroundLaunch(), false, false, true));

        // Explicit empty actions array cleanly opts out if a future brandpack removes double-tap.
        JSONObject optOutJson = xiaomiJson();
        optOutJson.getJSONObject("controls").put("doubleTapConfirm", new JSONObject()
                .put("actions", new JSONArray()));
        BrandConfig optOut = new BrandConfig(BrandPack.parse(optOutJson));
        assertFalse(optOut.requiresDoubleTapConfirm(CarAction.TRUNK));
        assertFalse(optOut.requiresDoubleTapConfirm(CarAction.LI_FRUNK));
    }

    @Test public void preservesWearTelemetryWhenXiaomiHidesTimeViewForSiblingWarningPrompt() {
        // 1. Xiaomi hides tv_widget_desc (timeTexts empty) and reveals tv_widget_warning_desc (chargeTexts)
        assertTrue(WidgetTree.shouldTreatAsExternalTransientTip(
                true, List.of(), List.of("再次点击开启前备厢")));
        assertTrue(WidgetTree.shouldTreatAsExternalTransientTip(
                true, List.of(""), List.of("再按一次打开后备箱")));
        assertTrue(WidgetTree.shouldTreatAsExternalTransientTip(
                true, List.of(), List.of("正在开启前备厢")));
        assertTrue(WidgetTree.shouldTreatAsExternalTransientTip(
                true, List.of(), List.of("前备厢已开启")));
        assertTrue(WidgetTree.shouldTreatAsExternalTransientTip(
                true, List.of(), List.of("车辆未在P挡")));

        // 2. Time view itself showing transient double-tap / result / loading copy without "请"
        assertTrue(WidgetTree.isTransientTimeTipText("再次点击开启前备厢"));
        assertTrue(WidgetTree.isTransientTimeTipText("再点一次打开后备箱"));
        assertTrue(WidgetTree.isTransientTimeTipText("请确认周边安全后再次点击"));
        assertTrue(WidgetTree.isTransientTimeTipText("打开成功"));
        assertTrue(WidgetTree.isTransientTimeTipText("操作失败"));
        assertTrue(WidgetTree.shouldTreatAsExternalTransientTip(
                true, List.of("再次点击开启前备厢"), List.of()));
        assertTrue(WidgetTree.shouldTreatAsExternalTransientTip(
                true, List.of("正在开启"), List.of()));

        // 3. Normal idle empty time without any warning/charge text (e.g. uninitialized template) must NOT be preserved
        assertFalse(WidgetTree.shouldTreatAsExternalTransientTip(
                true, List.of(), List.of()));
        assertFalse(WidgetTree.shouldTreatAsExternalTransientTip(
                true, List.of("--"), List.of()));

        // 4. Logout / maintenance overlay (ownerContainerActive=false) must NEVER preserve stale readings
        assertFalse(WidgetTree.shouldTreatAsExternalTransientTip(
                false, List.of(), List.of("再次点击开启前备厢")));
        assertFalse(WidgetTree.shouldTreatAsExternalTransientTip(
                false, List.of("再次点击开启前备厢"), List.of()));

        // 5. Slot dispatch settle window tracks active window and expires cleanly
        GalaxyWidgets.Card card = new GalaxyWidgets.Card(7, null, List.of());
        assertFalse(card.hasAnySlotDispatchSettling(1_000L));
        card.markSlotDispatchSettling("fl_car_control_third", 25L, 11_000L);
        assertTrue(card.hasAnySlotDispatchSettling(1_500L));
        assertFalse(card.hasAnySlotDispatchSettling(11_000L));
        assertFalse(card.hasAnySlotDispatchSettling(11_500L));
    }

    @Test public void scopesPerActionOfficialAppConfirmationToXiaomiUnlockAndSupportsDirectionalVoice() throws Exception {
        BrandConfig xiaomi = new BrandConfig(BrandPack.parse(xiaomiJson()));
        BrandConfig xpeng = new BrandConfig(BrandPackStore.verified(
                Files.readAllBytes(brandPacksDir().resolve("xpeng-v1.brandpack"))));

        BrandAdapter.Target unlockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 1, 25L, "fl_car_control_first", "fp_lock",
                "解锁车门", WidgetTree.LOCKED, ControlDirection.UNLOCK, null, 25L);
        BrandAdapter.Target lockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 1, 25L, "fl_car_control_first", "fp_unlock",
                "上锁车门", WidgetTree.UNLOCKED, ControlDirection.LOCK, null, 25L);
        BrandAdapter.Target frunkTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 1, 25L, "fl_car_control_third", "fp_frunk",
                "开启前备厢", "", ControlDirection.OPEN, null, 25L);

        assertTrue(ActionRouter.requiresPerActionOfficialAppConfirmation(xiaomi, CarAction.LOCK, unlockTarget));
        assertFalse(ActionRouter.requiresPerActionOfficialAppConfirmation(xiaomi, CarAction.LOCK, lockTarget));
        assertFalse(ActionRouter.requiresPerActionOfficialAppConfirmation(xiaomi, CarAction.LI_FRUNK, frunkTarget));
        assertFalse(ActionRouter.requiresPerActionOfficialAppConfirmation(xpeng, CarAction.LOCK, unlockTarget));
        assertEquals("已发起解锁，请在小米汽车 App 二次确认",
                ActionRouter.perActionOfficialConfirmationNote(xiaomi.appName, CarAction.LOCK, unlockTarget));

        MiHomeVoice miHome = new MiHomeVoice();
        for (String cmd : List.of("TRUNK", "TRUNK_OPEN", "TRUNK_CLOSE", "LI_FRUNK",
                "CLIMATE", "CLIMATE_OPEN", "CLIMATE_CLOSE")) {
            assertNotNull(cmd, miHome.parse(xiaomi, new VoiceAdapter.Notice(
                    MiHomeVoice.PACKAGE, "xm_" + cmd, 1_000L, "XIAOMI_EXTERNAL:" + cmd, null, null)));
        }
    }
}
