package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class QuickSettingsTilePolicyTest {
    @Test public void unavailableWhenUnarmedUnmappedOrBlocked() {
        var unarmed = QuickSettingsTilePolicy.evaluate(CarAction.LOCK, false,
                control(ControlDirection.UNLOCK, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE, unarmed.state());
        assertEquals("请先开启允许车控", unarmed.subtitle());

        var unmapped = QuickSettingsTilePolicy.evaluate(CarAction.CLIMATE, true, null);
        assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE, unmapped.state());
        assertEquals("未映射", unmapped.subtitle());

        var blocked = QuickSettingsTilePolicy.evaluate(CarAction.TRUNK, true,
                control(ControlDirection.OPEN, "行驶中不可开启"));
        assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE, blocked.state());
        assertEquals("行驶中不可开启", blocked.subtitle());
    }

    @Test public void lockAndWindowRespectActiveStateAndLockscreenGate() {
        var locked = QuickSettingsTilePolicy.evaluate(CarAction.LOCK, true,
                control(ControlDirection.UNLOCK, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.ACTIVE, locked.state());
        assertEquals("已闭锁 · 点击解锁", locked.subtitle());
        assertTrue(locked.requiresUnlock());

        var unlocked = QuickSettingsTilePolicy.evaluate(CarAction.LOCK, true,
                control(ControlDirection.LOCK, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, unlocked.state());
        assertEquals("已解锁 · 点击上锁", unlocked.subtitle());
        assertTrue(unlocked.requiresUnlock());

        var openWindow = QuickSettingsTilePolicy.evaluate(CarAction.WINDOW_VENT, true,
                control(ControlDirection.OPEN, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, openWindow.state());
        assertTrue(openWindow.requiresUnlock());

        var closeWindow = QuickSettingsTilePolicy.evaluate(CarAction.WINDOW_VENT, true,
                control(ControlDirection.CLOSE, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.ACTIVE, closeWindow.state());
        assertTrue(closeWindow.requiresUnlock());
    }

    @Test public void switchAndMomentaryActionsEvaluateCleanly() {
        var climateOn = QuickSettingsTilePolicy.evaluate(CarAction.CLIMATE, true,
                control(ControlDirection.CLOSE, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.ACTIVE, climateOn.state());
        assertEquals("已开启", climateOn.subtitle());
        assertTrue(climateOn.requiresUnlock());

        var climateOff = QuickSettingsTilePolicy.evaluate(CarAction.CLIMATE, true,
                control(ControlDirection.OPEN, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, climateOff.state());
        assertEquals("已关闭", climateOff.subtitle());

        var trunk = QuickSettingsTilePolicy.evaluate(CarAction.TRUNK, true,
                control(ControlDirection.OPEN, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, trunk.state());
        assertTrue(trunk.requiresUnlock());

        var find = QuickSettingsTilePolicy.evaluate(CarAction.FIND, true,
                control(ControlDirection.OPEN, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, find.state());
        assertTrue(find.requiresUnlock());
    }

    @Test public void ambiguousDirectionsAreUnavailableForNonLynkBrands() {
        for (var action : new CarAction[]{CarAction.LOCK, CarAction.WINDOW_OPEN, CarAction.CLIMATE}) {
            assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE,
                    QuickSettingsTilePolicy.evaluate(action, true, control(null, "")).state());
        }
    }

    @Test public void lynkSlotsBridgeToSemanticQuickTilesAndSupportToggleFallback() {
        Map<CarAction, BrandAdapter.Control> raw = new LinkedHashMap<>();
        raw.put(CarAction.LYNK_UNLOCK, lynkControl("fr_unlock", LynkWidgetIcons.Kind.ENGINE, ControlDirection.OPEN));
        raw.put(CarAction.LYNK_WINDOW, lynkControl("fr_window", LynkWidgetIcons.Kind.CLIMATE, ControlDirection.CLOSE));
        raw.put(CarAction.LYNK_KJCK, lynkControl("fr_kjck", LynkWidgetIcons.Kind.CLOSED_LOCK, ControlDirection.UNLOCK));
        raw.put(CarAction.LYNK_CCQK, lynkControl("fr_ccqk", LynkWidgetIcons.Kind.WINDOW, null));

        var tiles = QuickTiles.resolveTiles(BrandConfig.LYNKCO, raw);
        assertEquals(CarAction.LYNK_UNLOCK, tiles.get(CarAction.ENGINE).dispatchAction());
        assertEquals(CarAction.LYNK_WINDOW, tiles.get(CarAction.CLIMATE).dispatchAction());
        assertEquals(CarAction.LYNK_KJCK, tiles.get(CarAction.LOCK).dispatchAction());
        assertEquals(CarAction.LYNK_CCQK, tiles.get(CarAction.WINDOW_OPEN).dispatchAction());

        var enginePresentation = QuickSettingsTilePolicy.evaluate(CarAction.ENGINE, true, tiles.get(CarAction.ENGINE).control());
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, enginePresentation.state());
        assertEquals("已关闭", enginePresentation.subtitle());

        var climatePresentation = QuickSettingsTilePolicy.evaluate(CarAction.CLIMATE, true, tiles.get(CarAction.CLIMATE).control());
        assertEquals(QuickSettingsTilePolicy.TileState.ACTIVE, climatePresentation.state());
        assertEquals("已开启", climatePresentation.subtitle());

        var lockPresentation = QuickSettingsTilePolicy.evaluate(CarAction.LOCK, true, tiles.get(CarAction.LOCK).control());
        assertEquals(QuickSettingsTilePolicy.TileState.ACTIVE, lockPresentation.state());
        assertEquals("已闭锁 · 点击解锁", lockPresentation.subtitle());

        var windowToggleFallback = QuickSettingsTilePolicy.evaluate(CarAction.WINDOW_OPEN, true, tiles.get(CarAction.WINDOW_OPEN).control());
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, windowToggleFallback.state());
        assertEquals("车窗", windowToggleFallback.label());
        assertEquals("点击切换车窗", windowToggleFallback.subtitle());
        assertTrue(windowToggleFallback.requiresUnlock());
        var toggleRequest = new QuickSettingsTilePolicy.Request(CarAction.WINDOW_OPEN,
                tiles.get(CarAction.WINDOW_OPEN).control().target(), 0);
        assertTrue(toggleRequest.consume(CarAction.WINDOW_OPEN, tiles.get(CarAction.WINDOW_OPEN).control(), 500));

        // Duplicate same-category slots are blocked safely.
        Map<CarAction, BrandAdapter.Control> duplicate = new LinkedHashMap<>();
        duplicate.put(CarAction.LYNK_UNLOCK, lynkControl("fr_unlock", LynkWidgetIcons.Kind.CLIMATE, ControlDirection.OPEN));
        duplicate.put(CarAction.LYNK_WINDOW, lynkControl("fr_window", LynkWidgetIcons.Kind.CLIMATE, ControlDirection.OPEN));
        var dupResolved = QuickTiles.resolveTile(BrandConfig.LYNKCO, duplicate, CarAction.CLIMATE);
        assertNotNull(dupResolved);
        assertNull(dupResolved.dispatchAction());
        assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE,
                QuickSettingsTilePolicy.evaluate(CarAction.CLIMATE, true, dupResolved.control()).state());
    }

    @Test public void requestsAreBoundToOneTargetAndExpire() {
        var c = control(ControlDirection.UNLOCK, "");
        var request = new QuickSettingsTilePolicy.Request(CarAction.LOCK, c.target(), 0);
        assertFalse(request.consume(CarAction.LOCK, control(ControlDirection.LOCK, ""), 100));
        assertFalse(request.consume(CarAction.LOCK, c, 101));
        assertFalse(new QuickSettingsTilePolicy.Request(CarAction.LOCK, c.target(), 0)
                .consume(CarAction.LOCK, c, 15000));
        assertFalse(new QuickSettingsTilePolicy.Request(CarAction.LOCK, c.target(), 0)
                .consume(CarAction.TRUNK, c, 10));
        var once = new QuickSettingsTilePolicy.Request(CarAction.LOCK, c.target(), 0);
        assertTrue(once.consume(CarAction.LOCK, c, 100));
        assertFalse(once.consume(CarAction.LOCK, c, 101));

        // Directionless non-Lynk control becomes clickable when switchStateCheck is disabled
        var directionless = control(null, "");
        assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE,
                QuickSettingsTilePolicy.evaluate(CarAction.LOCK, true, directionless, true).state());
        var seamlessTile = QuickSettingsTilePolicy.evaluate(CarAction.LOCK, true, directionless, false);
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, seamlessTile.state());
        assertTrue(seamlessTile.requiresUnlock());
        var seamlessReq = new QuickSettingsTilePolicy.Request(CarAction.LOCK, directionless.target(), 0);
        assertTrue(seamlessReq.consume(CarAction.LOCK, directionless, 100, false));

        // Stateless single-tap switch controls remain clickable even with switchStateCheck=true,
        // and CLIMATE_TOGGLE / WINDOW_TOGGLE bridge to system CLIMATE / WINDOW_OPEN tiles.
        var target = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 1, 1L, "slot_defrost", "fp_defrost", "前除霜", "", null, null, 0L);
        var statelessDefrost = new BrandAdapter.Control(target, "", "", "", null, true);
        var defrostTile = QuickSettingsTilePolicy.evaluate(CarAction.DEFROST, true, statelessDefrost, true);
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, defrostTile.state());
        assertEquals("点击切换除霜", defrostTile.subtitle());
        assertTrue(defrostTile.requiresUnlock());
        assertTrue(new QuickSettingsTilePolicy.Request(CarAction.DEFROST, target, 0)
                .consume(CarAction.DEFROST, statelessDefrost, 100, true));

        Map<CarAction, BrandAdapter.Control> toggleRaw = new LinkedHashMap<>();
        var climateToggleCtrl = new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 1, 1L, "s3", "fp3", "空调", "", null, null, 0L),
                "", "", "", null, true);
        var windowToggleCtrl = new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 1, 1L, "s4", "fp4", "切换车窗", "", null, null, 0L),
                "", "", "", null, true);
        toggleRaw.put(CarAction.CLIMATE_TOGGLE, climateToggleCtrl);
        toggleRaw.put(CarAction.WINDOW_TOGGLE, windowToggleCtrl);
        var bridged = QuickTiles.resolveTiles(BrandConfig.GALAXY, toggleRaw);
        assertEquals(CarAction.CLIMATE_TOGGLE, bridged.get(CarAction.CLIMATE).dispatchAction());
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE,
                QuickSettingsTilePolicy.evaluate(CarAction.CLIMATE, true, bridged.get(CarAction.CLIMATE).control(), true).state());
        assertEquals(CarAction.WINDOW_TOGGLE, bridged.get(CarAction.WINDOW_OPEN).dispatchAction());
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE,
                QuickSettingsTilePolicy.evaluate(CarAction.WINDOW_OPEN, true, bridged.get(CarAction.WINDOW_OPEN).control(), true).state());

        var unknownSlotControl = new BrandAdapter.Control(target, "请核对尾门状态", "unknown", "");
        assertTrue(GarageApp.isDirectionUnknownBlock(unknownSlotControl));
    }

    @Test public void dedicatedStaticLockAndUnlockBridgeWithoutFalseUnlockedSubtitle() throws Exception {
        byte[] raw = java.nio.file.Files.readAllBytes(
                java.util.List.of("../../brand-packs/byd.json", "../brand-packs/byd.json", "brand-packs/byd.json")
                        .stream().map(java.nio.file.Path::of).filter(java.nio.file.Files::isRegularFile).findFirst().orElseThrow());
        BrandConfig byd = new BrandConfig(BrandPack.parse(new org.json.JSONObject(new String(raw, java.nio.charset.StandardCharsets.UTF_8))));

        var staticLock = new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 3, 1L, "s1", "fp_l", "闭锁", "", ControlDirection.LOCK, null, 1L),
                "", "", "", ControlDirection.LOCK);
        var lockPres = QuickSettingsTilePolicy.evaluate(byd, CarAction.LOCK, true, staticLock, true);
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, lockPres.state());
        assertEquals("闭锁", lockPres.label());
        assertEquals("点击闭锁", lockPres.subtitle());

        // When only 解锁 is on the card, LockTile bridges to CarAction.UNLOCK cleanly
        var staticUnlock = new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 3, 1L, "s2", "fp_u", "解锁", "", null, null, 1L),
                "", "", "", null, true);
        var bridged = QuickTiles.resolveTiles(byd, Map.of(CarAction.UNLOCK, staticUnlock));
        assertEquals(CarAction.UNLOCK, bridged.get(CarAction.LOCK).dispatchAction());
        var unlockPres = QuickSettingsTilePolicy.evaluate(byd, CarAction.LOCK, true, bridged.get(CarAction.LOCK).control(), true);
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, unlockPres.state());
        assertEquals("解锁", unlockPres.label());
        assertEquals("点击解锁", unlockPres.subtitle());
    }

    private static BrandAdapter.Control control(ControlDirection direction, String blockedReason) {
        var target = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 1, 1L, "slot", "fp", "测试", "", direction, null, 0L);
        return new BrandAdapter.Control(target, blockedReason);
    }

    private static BrandAdapter.Control lynkControl(String slot, LynkWidgetIcons.Kind icon, ControlDirection direction) {
        var target = new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, 7, 3L, slot, "fp-" + slot, icon.label(), "", direction, icon, 0L);
        return new BrandAdapter.Control(target, "", direction == null ? LynkWidgets.STATE_UNKNOWN : "", target.lynkShortLabel());
    }
}
