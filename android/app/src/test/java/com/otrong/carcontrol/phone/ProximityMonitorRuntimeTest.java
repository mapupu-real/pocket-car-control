package com.otrong.carcontrol.phone;

import android.os.BatteryManager;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ProximityMonitorRuntimeTest {

    @Test public void chargingAndStrictNetworkGatesTrackEdgeEntriesAndSequences() {
        var runtime = new ProximityMonitorRuntime();
        List<String> homeSsids = List.of("Home-5G");

        // 1. Active baseline
        var active = runtime.evaluateEnvironment(true, false, true, homeSsids, -75, true, false, 1_000L);
        assertEquals(ProximityMonitorRuntime.GateOutcome.ACTIVE, active.outcome());
        assertFalse(active.enteredPause());
        assertFalse(runtime.environmentPaused());

        // 2. Charging pause increments sequence only on edge entry and resets on unplug
        runtime.charging.updatePlug(BatteryManager.BATTERY_PLUGGED_AC);
        var chg1 = runtime.evaluateEnvironment(true, false, true, homeSsids, -75, true, false, 2_000L);
        assertEquals(ProximityMonitorRuntime.GateOutcome.PAUSED_CHARGING, chg1.outcome());
        assertTrue(chg1.enteredPause());
        assertEquals(1L, chg1.suppressionSequence());
        assertEquals(ProximityMonitorRuntime.CHARGING_PAUSED_STATUS, chg1.statusText());
        assertTrue(runtime.chargingPaused());

        var chg2 = runtime.evaluateEnvironment(true, false, true, homeSsids, -75, true, false, 2_500L);
        assertEquals(ProximityMonitorRuntime.GateOutcome.PAUSED_CHARGING, chg2.outcome());
        assertFalse(chg2.enteredPause());
        assertEquals(1L, chg2.suppressionSequence());

        runtime.charging.updatePlug(0);

        // 3. Strict Wi-Fi pause increments network sequence only on edge entry
        runtime.network.updateSnapshot(new NetworkSuppressionGate.WifiSnapshot("Home-5G", -62, true));
        var net1 = runtime.evaluateEnvironment(true, false, true, homeSsids, -75, true, false, 3_000L);
        assertEquals(ProximityMonitorRuntime.GateOutcome.PAUSED_NETWORK, net1.outcome());
        assertTrue(net1.enteredPause());
        assertEquals(1L, net1.suppressionSequence());
        assertEquals("Home-5G", net1.ssid());
        assertEquals("已连上「Home-5G」· 自动解闭锁已暂停", net1.statusText());
        assertFalse(runtime.chargingPaused());
        assertTrue(runtime.networkPaused());

        var net2 = runtime.evaluateEnvironment(true, false, true, homeSsids, -75, true, false, 3_500L);
        assertEquals(ProximityMonitorRuntime.GateOutcome.PAUSED_NETWORK, net2.outcome());
        assertFalse(net2.enteredPause());
        assertEquals(1L, net2.suppressionSequence());

        // 4. Smart network suppression stays ACTIVE (handled by arbiter rather than strict pause)
        var smartActive = runtime.evaluateEnvironment(true, true, true, homeSsids, -75, false, false, 4_000L);
        assertEquals(ProximityMonitorRuntime.GateOutcome.ACTIVE, smartActive.outcome());
        assertTrue(smartActive.homeChanged());
        assertTrue(runtime.arbiter.home());
        assertFalse(runtime.networkPaused());

        // 5. Charging overrides and resets arbiter home state
        runtime.charging.updatePlug(BatteryManager.BATTERY_PLUGGED_WIRELESS);
        var chg3 = runtime.evaluateEnvironment(true, true, true, homeSsids, -75, false, false, 5_000L);
        assertEquals(ProximityMonitorRuntime.GateOutcome.PAUSED_CHARGING, chg3.outcome());
        assertTrue(chg3.enteredPause());
        assertEquals(2L, chg3.suppressionSequence());
        assertFalse(runtime.arbiter.home());
    }

    @Test public void wakeLockRenewalPolicyRespectsHoldStateAndDeadline() {
        assertTrue(ProximityMonitorRuntime.shouldRenewWake(false, 1_000L, 9_000L));
        assertFalse(ProximityMonitorRuntime.shouldRenewWake(true, 5_000L, 8_000L));
        assertTrue(ProximityMonitorRuntime.shouldRenewWake(true, 8_000L, 8_000L));
        assertTrue(ProximityMonitorRuntime.shouldRenewWake(true, 9_500L, 8_000L));
    }

    @Test public void widgetLockReconciliationPrefersFreshObservationThenCachedLockedThenPrevious() {
        var coordinator = new KeyLockRefreshCoordinator();
        var engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);

        var unknown = ProximityMonitorRuntime.reconcileWidgetLock(
                coordinator, engine, KeyLockRefreshCoordinator.LockState.UNKNOWN, 0L, false, 0L);
        assertEquals(KeyLockRefreshCoordinator.LockState.UNKNOWN, unknown.state());

        var cachedLocked = ProximityMonitorRuntime.reconcileWidgetLock(
                coordinator, engine, KeyLockRefreshCoordinator.LockState.UNKNOWN, 0L, true, 10_000L);
        assertEquals(KeyLockRefreshCoordinator.LockState.LOCKED, cachedLocked.state());
        assertEquals(10_000L, cachedLocked.observedWallMs());

        var freshUnlocked = ProximityMonitorRuntime.reconcileWidgetLock(
                coordinator, engine, KeyLockRefreshCoordinator.LockState.UNLOCKED, 15_000L, true, 10_000L);
        assertEquals(KeyLockRefreshCoordinator.LockState.UNLOCKED, freshUnlocked.state());
        assertEquals(15_000L, freshUnlocked.observedWallMs());

        var fallback = ProximityMonitorRuntime.reconcileWidgetLock(
                coordinator, engine, KeyLockRefreshCoordinator.LockState.UNKNOWN, 0L, false, 0L);
        assertEquals(KeyLockRefreshCoordinator.LockState.UNLOCKED, fallback.state());
        assertEquals(15_000L, fallback.observedWallMs());
    }

    @Test public void disconnectLockSignalRequiresRecentNearDepartureOrPendingLockOutsideHome() {
        var runtime = new ProximityMonitorRuntime();
        var engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        GalaxyUnlockProfiles.Choice profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        engine.syncSettings(1, 1_000L);
        assertFalse(runtime.hasDisconnectLockSignal(engine, 1_000L));

        // Feed near samples followed by weakening departure samples
        for (int i = 0; i < 4; i++) {
            long at = 1_500L + i * 600L;
            engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -58, at, at, "connection"),
                    true, true, true, () -> profile);
        }
        for (int i = 0; i < 3; i++) {
            long at = 4_500L + i * 800L;
            engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -88, at, at, "connection"),
                    true, true, true, () -> profile);
        }
        assertTrue(runtime.hasDisconnectLockSignal(engine, 7_000L));

        // Resetting ranging clears near departure evidence
        engine.resetRanging(50_000L);
        assertFalse(runtime.hasDisconnectLockSignal(engine, 50_000L));
    }
}
