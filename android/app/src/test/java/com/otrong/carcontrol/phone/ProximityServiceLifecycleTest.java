package com.otrong.carcontrol.phone;

import android.os.BatteryManager;
import org.junit.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Characterization tests locking down the shared lifecycle invariants of
 * {@link GalaxyProximityService}, {@link LynkKeyService}, and {@link GenericKeyService}
 * (including PR #284 in-cabin Car Audio anti-mislock and departure disconnect-lock handoffs)
 * prior to extracting shared service lifecycle helpers into {@link ProximityMonitorRuntime}.
 */
public final class ProximityServiceLifecycleTest {

    private static void setCarAudioConnected(ProximityMonitorRuntime runtime, boolean connected, long nowElapsedMs)
            throws Exception {
        Method m = GenericKeyCarAudioMonitor.class.getDeclaredMethod(
                "updateConnected", boolean.class, long.class, boolean.class);
        m.setAccessible(true);
        m.invoke(runtime.carAudio, connected, nowElapsedMs, false);
    }

    @Test public void inCabinCarAudioSilentlySuppressesLockProposalsAndClearsBleGraceOnly() throws Exception {
        var runtime = new ProximityMonitorRuntime();
        var graceClears = new AtomicInteger();

        // Car audio disconnected: both LOCK and UNLOCK proposals pass through untouched.
        setCarAudioConnected(runtime, false, 1_000L);
        var lockProposal = new GalaxyProximityPolicy.Proposal(ControlDirection.LOCK, 2_000L);
        var unlockProposal = new GalaxyProximityPolicy.Proposal(ControlDirection.UNLOCK, 2_000L);
        assertEquals(lockProposal, runtime.filterProposalForInCabinAudio(lockProposal, graceClears::incrementAndGet));
        assertEquals(unlockProposal, runtime.filterProposalForInCabinAudio(unlockProposal, graceClears::incrementAndGet));
        assertEquals(0, graceClears.get());

        // Car audio connected: LOCK is silently suppressed and BLE disconnect grace cleared;
        // UNLOCK continues normally and null proposals are ignored.
        setCarAudioConnected(runtime, true, 3_000L);
        assertTrue(runtime.suppressesAutoLockForInCabinAudio());
        assertNull(runtime.filterProposalForInCabinAudio(lockProposal, graceClears::incrementAndGet));
        assertEquals(1, graceClears.get());
        assertEquals(unlockProposal, runtime.filterProposalForInCabinAudio(unlockProposal, graceClears::incrementAndGet));
        assertNull(runtime.filterProposalForInCabinAudio(null, graceClears::incrementAndGet));
        assertEquals(1, graceClears.get());

        // Null callback safety when clearing grace.
        assertNull(runtime.filterProposalForInCabinAudio(lockProposal, null));
    }

    @Test public void carAudioDepartureEvaluationFollowsGraceBleTakeoverAndSuppressionGates() throws Exception {
        var runtime = new ProximityMonitorRuntime();
        var engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        GalaxyUnlockProfiles.Choice profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        engine.syncSettings(1L, 1_000L);

        // No pending disconnect -> NONE.
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.NONE,
                runtime.evaluateCarAudioDeparture(true, false, engine, false, 2_000L));

        // Establish recent near reading and Visit.NEAR.
        long at = 2_000L;
        for (int i = 0; i < 4; i++, at += 500L) {
            engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -58, at, at, "connection"),
                    true, true, true, () -> profile);
            runtime.observeBleNearForCarAudio(-58, engine.farDbm(), at);
        }
        assertEquals(GalaxyProximityPolicy.Visit.NEAR, engine.activePolicy(ControlDirection.LOCK).visit());

        // Audio transitions connected -> disconnected at t = 5_000.
        setCarAudioConnected(runtime, true, 4_000L);
        setCarAudioConnected(runtime, false, 5_000L);
        assertTrue(runtime.hasPendingCarAudioDeparture());

        // Inside 10s grace window, always WAIT_FOR_GRACE regardless of BLE takeover capability.
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.WAIT_FOR_GRACE,
                runtime.evaluateCarAudioDeparture(true, false, engine, true, 6_000L));
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.WAIT_FOR_GRACE,
                runtime.evaluateCarAudioDeparture(true, false, engine, false, 8_000L));

        // After 10s grace elapses:
        // - If BLE cannot propose departure lock (e.g. GATT dropped on Lynk/Galaxy) -> TRIGGER_DEPARTURE_LOCK.
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.TRIGGER_DEPARTURE_LOCK,
                runtime.evaluateCarAudioDeparture(true, false, engine, false, 15_500L));

        // - If BLE is actively near & capable right after grace elapses -> HANDOFF_TO_BLE_NEAR.
        engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -58, 14_000L, 14_000L, "connection"),
                true, true, true, () -> profile);
        runtime.observeBleNearForCarAudio(-58, engine.farDbm(), 14_000L);
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.HANDOFF_TO_BLE_NEAR,
                runtime.evaluateCarAudioDeparture(true, false, engine, true, 15_500L));

        // Disabled lock or manual override always suppresses departure lock.
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.NONE,
                runtime.evaluateCarAudioDeparture(false, false, engine, false, 15_500L));
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.NONE,
                runtime.evaluateCarAudioDeparture(true, true, engine, false, 15_500L));

        // Clearing departure resets pending state.
        runtime.clearCarAudioDeparture();
        assertFalse(runtime.hasPendingCarAudioDeparture());
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.NONE,
                runtime.evaluateCarAudioDeparture(true, false, engine, false, 16_000L));
    }

    @Test public void lynkDepartureProposalLinkAndPostFirstTapConfirmationBoundaries() {
        // Proposal link handoff (PR #284): connected proceeds; dropped GATT on LOCK hands off to disconnect lock.
        assertEquals(LynkKeyAutomation.ProposalLinkDecision.PROCEED,
                LynkKeyAutomation.evaluateProposalLink(ControlDirection.LOCK, true, false));
        assertEquals(LynkKeyAutomation.ProposalLinkDecision.PROCEED,
                LynkKeyAutomation.evaluateProposalLink(ControlDirection.UNLOCK, true, true));
        assertEquals(LynkKeyAutomation.ProposalLinkDecision.HANDOFF_DISCONNECT_LOCK,
                LynkKeyAutomation.evaluateProposalLink(ControlDirection.LOCK, false, true));
        assertEquals(LynkKeyAutomation.ProposalLinkDecision.WAIT_FOR_LINK,
                LynkKeyAutomation.evaluateProposalLink(ControlDirection.LOCK, false, false));
        assertEquals(LynkKeyAutomation.ProposalLinkDecision.WAIT_FOR_LINK,
                LynkKeyAutomation.evaluateProposalLink(ControlDirection.UNLOCK, false, true));

        // Post-first-tap confirmation dialog:
        // 1. Live connected far range proceeds.
        assertTrue(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                true, true, true, false, true, GalaxyProximityPolicy.Band.FAR));
        // 2. User walks away and GATT drops with disconnect lock ready -> proceed to confirm.
        assertTrue(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                true, false, false, true, false, GalaxyProximityPolicy.Band.FAR));
        // 3. User turns back into MIDDLE/NEAR with a fresh sample -> MUST abort confirmation safely.
        assertFalse(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                true, false, true, true, true, GalaxyProximityPolicy.Band.MIDDLE));
        assertFalse(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                true, false, true, false, true, GalaxyProximityPolicy.Band.NEAR));
        // 4. Environment or session no longer ready -> never confirm.
        assertFalse(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                false, true, true, true, true, GalaxyProximityPolicy.Band.FAR));
    }

    @Test public void environmentPauseBlocksDisconnectLockAtHomeAndTracksSuppressionTransitions() {
        var runtime = new ProximityMonitorRuntime();
        var engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        GalaxyUnlockProfiles.Choice profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        engine.syncSettings(1L, 1_000L);

        // Seed near + multi-sample departure weakening (single dropped packet does not trip leaving band).
        long at = 1_500L;
        for (int i = 0; i < 4; i++, at += 500L) {
            engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -58, at, at, "connection"),
                    true, true, true, () -> profile);
        }
        engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -89, at, at, "connection"),
                true, true, true, () -> profile);
        assertFalse(runtime.hasDisconnectLockSignal(engine, at));

        for (int i = 0; i < 3; i++) {
            at += 600L;
            engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -89, at, at, "connection"),
                    true, true, true, () -> profile);
        }
        assertTrue(runtime.hasDisconnectLockSignal(engine, at));

        // Smart Wi-Fi marks home -> disconnect lock signal MUST be suppressed.
        runtime.network.updateSnapshot(new NetworkSuppressionGate.WifiSnapshot("Garage-5G", -60, true));
        var eval = runtime.evaluateEnvironment(true, true, true, List.of("Garage-5G"), -75, false, false, at + 100L);
        assertEquals(ProximityMonitorRuntime.GateOutcome.ACTIVE, eval.outcome());
        assertTrue(runtime.arbiter.home());
        assertFalse(runtime.hasDisconnectLockSignal(engine, at + 100L));

        // Charging pause resets arbiter home and suppresses automation.
        runtime.charging.updatePlug(BatteryManager.BATTERY_PLUGGED_USB);
        var chargingEval = runtime.evaluateEnvironment(true, true, true, List.of("Garage-5G"), -75, false, false, at + 200L);
        assertEquals(ProximityMonitorRuntime.GateOutcome.PAUSED_CHARGING, chargingEval.outcome());
        assertTrue(chargingEval.enteredPause());
        assertFalse(runtime.arbiter.home());
        assertEquals(1L, runtime.chargingSuppressions());
    }

    @Test public void carAudioSessionResetClearsPendingDisconnectAndRefreshFlags() throws Exception {
        var runtime = new ProximityMonitorRuntime();
        runtime.observeBleNearForCarAudio(-55, -80, 10_000L);
        setCarAudioConnected(runtime, true, 10_000L);
        setCarAudioConnected(runtime, false, 11_000L);
        runtime.beginCarAudioRefresh();
        assertTrue(runtime.hasPendingCarAudioDeparture());
        assertTrue(runtime.carAudioRefreshInFlight());

        runtime.resetSessionCarAudioState();
        assertFalse(runtime.hasPendingCarAudioDeparture());
        assertFalse(runtime.carAudioRefreshInFlight());
        assertTrue(runtime.canStartCarAudioRefresh());
        assertNotNull(runtime.carAudioBindingDetailLine("11:22:33:44:55:66"));
        assertEquals("关联车机 · 未连接", runtime.carAudioBindingDetailLine("11:22:33:44:55:66"));
    }

    @Test public void startCommandClassificationMatchesAllThreeServices() {
        String stop = "STOP";
        String window = "WINDOW";

        // Null intent always routes to sticky restore.
        assertEquals(ProximityMonitorRuntime.StartCommand.STICKY_RESTORE,
                ProximityMonitorRuntime.classifyStartCommand(false, null, false, false, stop, window));

        // Live island actions take precedence over selected/request checks.
        assertTrue(ProximityMonitorRuntime.isLiveIslandAction(GalaxyLiveIsland.CONTROL));
        assertTrue(ProximityMonitorRuntime.isLiveIslandAction(GalaxyLiveIsland.WASH));
        assertTrue(ProximityMonitorRuntime.isLiveIslandAction(GalaxyLiveIsland.DISMISS));
        assertFalse(ProximityMonitorRuntime.isLiveIslandAction(stop));
        assertEquals(ProximityMonitorRuntime.StartCommand.LIVE_ISLAND,
                ProximityMonitorRuntime.classifyStartCommand(true, GalaxyLiveIsland.CONTROL, false, false, stop, window));
        assertEquals(ProximityMonitorRuntime.StartCommand.LIVE_ISLAND,
                ProximityMonitorRuntime.classifyStartCommand(true, GalaxyLiveIsland.WASH, true, false, stop, window));
        assertEquals(ProximityMonitorRuntime.StartCommand.LIVE_ISLAND,
                ProximityMonitorRuntime.classifyStartCommand(true, GalaxyLiveIsland.DISMISS, false, false, stop, window));

        // STOP only stops when both selected and request match.
        assertEquals(ProximityMonitorRuntime.StartCommand.STOP_SELECTED,
                ProximityMonitorRuntime.classifyStartCommand(true, stop, true, true, stop, window));
        assertEquals(ProximityMonitorRuntime.StartCommand.STOP_SELF_IF_IDLE,
                ProximityMonitorRuntime.classifyStartCommand(true, stop, true, false, stop, window));
        assertEquals(ProximityMonitorRuntime.StartCommand.STOP_SELF_IF_IDLE,
                ProximityMonitorRuntime.classifyStartCommand(true, stop, false, false, stop, window));

        // Invalid or mismatched run -> STOP_SELF_IF_IDLE.
        assertEquals(ProximityMonitorRuntime.StartCommand.STOP_SELF_IF_IDLE,
                ProximityMonitorRuntime.classifyStartCommand(true, null, false, false, stop, window));
        assertEquals(ProximityMonitorRuntime.StartCommand.STOP_SELF_IF_IDLE,
                ProximityMonitorRuntime.classifyStartCommand(true, window, true, false, stop, window));

        // Valid matching run actions.
        assertEquals(ProximityMonitorRuntime.StartCommand.TOGGLE_WASH,
                ProximityMonitorRuntime.classifyStartCommand(true, ProximityMonitorRuntime.ACTION_TOGGLE_WASH, true, true, stop, window));
        assertEquals(ProximityMonitorRuntime.StartCommand.EVALUATE_WINDOW,
                ProximityMonitorRuntime.classifyStartCommand(true, window, true, true, stop, window));
        assertEquals(ProximityMonitorRuntime.StartCommand.START_OR_KEEP,
                ProximityMonitorRuntime.classifyStartCommand(true, null, true, true, stop, window));
    }

    @Test public void washNotificationBodyAndNullSafeCleanupHelpers() {
        assertEquals(ProximityMonitorRuntime.WASH_PAUSED_NOTIFICATION_BODY,
                ProximityMonitorRuntime.washNotificationBody(1_000L, "默认监测文案"));
        assertEquals("默认监测文案",
                ProximityMonitorRuntime.washNotificationBody(0L, "默认监测文案"));
        assertEquals("默认监测文案",
                ProximityMonitorRuntime.washNotificationBody(-1L, "默认监测文案"));
        assertFalse(ProximityMonitorRuntime.toggleWashMode(null));
        ProximityMonitorRuntime.safeUnregisterReceiver(null, null);
        assertNull(ProximityMonitorRuntime.cancelWindowAlarm(null, null));
    }

    @Test public void isVehicleDrivingHandlesNullWidgetsGracefully() {
        assertFalse(ProximityMonitorRuntime.isVehicleDriving(null, 10_000L, true));
        assertFalse(ProximityMonitorRuntime.isVehicleDriving(null, 10_000L, false));
    }
}
