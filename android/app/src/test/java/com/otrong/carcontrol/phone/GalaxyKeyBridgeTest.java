package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanResult;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class GalaxyKeyBridgeTest {
    private static final String GALAXY_PKG = BrandConfig.GALAXY.packageName;
    private static final String GEELY_PKG = BrandConfig.GEELY.packageName;

    @Test
    public void serviceCallabilityRejectsNonExportedDisabledOrPermissionLockedComponents() {
        // Galaxy 2.0.0 MiuiService: exported=true, enabled=true, no permission -> callable
        assertTrue(GalaxyKeyBridge.isServiceCallable(
                GALAXY_PKG, GALAXY_PKG, true, true, true, null, perm -> false));
        assertTrue(GalaxyKeyBridge.isServiceCallable(
                GALAXY_PKG, GALAXY_PKG, true, true, true, "", perm -> false));

        // Galaxy 2.0.0 DigitalKeyBgService: exported=false -> NOT callable by 3P apps
        assertFalse(GalaxyKeyBridge.isServiceCallable(
                GALAXY_PKG, GALAXY_PKG, false, true, true, null, perm -> true));

        // Disabled service or disabled application -> NOT callable
        assertFalse(GalaxyKeyBridge.isServiceCallable(
                GALAXY_PKG, GALAXY_PKG, true, false, true, null, perm -> true));
        assertFalse(GalaxyKeyBridge.isServiceCallable(
                GALAXY_PKG, GALAXY_PKG, true, true, false, null, perm -> true));

        // Vendor permission-locked service (e.g. vivo NearbyService CAR_PERMISSION) -> rejected unless granted
        assertFalse(GalaxyKeyBridge.isServiceCallable(
                GALAXY_PKG, GALAXY_PKG, true, true, true,
                "com.vivo.car.networking.CAR_PERMISSION", perm -> false));
        assertTrue(GalaxyKeyBridge.isServiceCallable(
                GALAXY_PKG, GALAXY_PKG, true, true, true,
                "com.example.CUSTOM_PERM", "com.example.CUSTOM_PERM"::equals));

        // Package mismatch -> rejected
        assertFalse(GalaxyKeyBridge.isServiceCallable(
                GEELY_PKG, GALAXY_PKG, true, true, true, null, perm -> true));
    }

    @Test
    public void miuiStartNullOnVerifiedExportedServiceIsClassifiedAsBlockedNeverUnavailable() {
        assertEquals(GalaxyKeyWakePolicy.Result.STARTED,
                MiuiKeyService.classifyStartOutcome(true, true));
        assertEquals(GalaxyKeyWakePolicy.Result.BLOCKED,
                MiuiKeyService.classifyStartOutcome(false, true));
        assertEquals(GalaxyKeyWakePolicy.Result.UNAVAILABLE,
                MiuiKeyService.classifyStartOutcome(false, false));

        assertEquals(GalaxyProximityService.WAKE_BLOCKED_REASON,
                GalaxyProximityService.wakeFailureReason(GalaxyKeyWakePolicy.Result.BLOCKED));
        assertEquals(GalaxyProximityService.WAKE_UNAVAILABLE_REASON,
                GalaxyProximityService.wakeFailureReason(GalaxyKeyWakePolicy.Result.UNAVAILABLE));
        assertTrue(GalaxyProximityService.WAKE_BLOCKED_REASON.contains("吉利银河"));
        assertTrue(GalaxyProximityService.WAKE_BLOCKED_REASON.contains("自启动"));
    }

    @Test
    public void galaxy200SkipsNonExportedDigitalKeyBgServiceAndStartsExportedMiuiServiceCleanly() {
        FakePlatform platform = new FakePlatform();
        platform.exportMiuiService(GALAXY_PKG);
        // DigitalKeyBgService is exported=false in Galaxy 2.0.0, so do NOT add it to exported set.
        platform.nextStartResult = GalaxyKeyWakePolicy.Result.STARTED;

        GalaxyKeyBridge.Coordinator coordinator = new GalaxyKeyBridge.Coordinator(platform);
        GalaxyKeyBridge.WakeAttempt attempt = coordinator.wake(GALAXY_PKG, "GeelyVehicle866", null, null);

        assertTrue(attempt.started());
        assertEquals(GalaxyKeyWakePolicy.Result.STARTED, attempt.result());
        assertFalse(attempt.deferredPending());
        assertTrue(coordinator.hasActiveMiuiBinding(GALAXY_PKG));
        assertFalse(coordinator.hasActiveDkBinding(GALAXY_PKG));
        assertEquals(1, platform.bindCalls.size());
        assertEquals(GalaxyKeyBridge.MIUI_SERVICE_CLASS, platform.bindCalls.get(0).className());
        assertEquals(1, platform.startCalls.size());
        assertEquals("GeelyVehicle866", platform.startCarIds.get(0));
    }

    @Test
    public void hyperOsSilentStartNullWithPendingBindClassifiesAsBlockedAndRecoversWhenAutoStartEnabled() {
        FakePlatform platform = new FakePlatform();
        platform.exportMiuiService(GALAXY_PKG);
        // HyperOS AutoStart restriction: bindService returns true in client, but onNullBinding never fires
        // and startService silently returns null (BLOCKED).
        platform.bindAccepted = true;
        platform.nextStartResult = GalaxyKeyWakePolicy.Result.BLOCKED;
        platform.nowMs = 10_000L;

        GalaxyKeyBridge.Coordinator coordinator = new GalaxyKeyBridge.Coordinator(platform);
        GalaxyKeyBridge.WakeAttempt blockedAttempt = coordinator.wake(GALAXY_PKG, "Geely_Auto", null, null);

        assertFalse(blockedAttempt.started());
        // Must NEVER be misclassified as UNAVAILABLE ("官方 App 未提供可用的唤醒入口")
        assertEquals(GalaxyKeyWakePolicy.Result.BLOCKED, blockedAttempt.result());
        assertTrue(blockedAttempt.deferredPending());
        // Should NOT immediately tear down & double-bind on the initial cold wake
        assertEquals(1, platform.bindCalls.size());
        assertEquals(0, platform.unbindCount);

        // 60s later, user enables AutoStart & Unrestricted battery for Galaxy App;
        // stale unresponded binding (>= 3s old) is automatically replaced and wake succeeds.
        platform.nowMs = 70_000L;
        platform.nextStartResult = GalaxyKeyWakePolicy.Result.STARTED;
        GalaxyKeyBridge.WakeAttempt recovered = coordinator.wake(GALAXY_PKG, "Geely_Auto", null, null);

        assertTrue(recovered.started());
        assertEquals(GalaxyKeyWakePolicy.Result.STARTED, recovered.result());
        assertFalse(recovered.deferredPending());
        assertEquals(1, platform.unbindCount);
        assertEquals(2, platform.bindCalls.size());
    }

    @Test
    public void coldPackedShellReplaysPendingWakeOnceOnNullBindingFiresWithinTtl() {
        FakePlatform platform = new FakePlatform();
        platform.exportMiuiService(GALAXY_PKG);
        // Cold start of 124 MB KiwiSec StubApplication: initial synchronous startService is rejected (BLOCKED)
        // while bindService spawns the process; 1.1s later StubApplication finishes unpacking and onNullBinding fires.
        platform.bindAccepted = true;
        platform.nextStartResult = GalaxyKeyWakePolicy.Result.BLOCKED;
        platform.nowMs = 1_000L;

        GalaxyKeyBridge.Coordinator coordinator = new GalaxyKeyBridge.Coordinator(platform);
        AtomicReference<Boolean> deferredOutcome = new AtomicReference<>();
        GalaxyKeyBridge.WakeAttempt initial = coordinator.wake(
                GALAXY_PKG, "GeelyAuto", null, deferredOutcome::set);

        assertFalse(initial.started());
        assertEquals(GalaxyKeyWakePolicy.Result.BLOCKED, initial.result());
        assertTrue(initial.deferredPending());
        assertNull(deferredOutcome.get());
        int startsBeforeBindReady = platform.startCalls.size();

        // 1.1s later, process is alive and onNullBinding fires; startService now succeeds!
        platform.nowMs = 2_100L;
        platform.nextStartResult = GalaxyKeyWakePolicy.Result.STARTED;
        assertNotNull(platform.lastMiuiCallbacks);
        platform.lastMiuiCallbacks.onNullBinding();

        assertEquals(Boolean.TRUE, deferredOutcome.get());
        assertEquals(startsBeforeBindReady + 1, platform.startCalls.size());
        assertEquals("GeelyAuto", platform.startCarIds.get(platform.startCarIds.size() - 1));

        // Subsequent onNullBinding / onConnected must NOT replay a duplicate ScanResult
        platform.lastMiuiCallbacks.onNullBinding();
        assertEquals(startsBeforeBindReady + 1, platform.startCalls.size());
    }

    @Test
    public void expiredPendingWakeBeyondTtlIsNotReplayedAndReportsFalse() {
        FakePlatform platform = new FakePlatform();
        platform.exportMiuiService(GALAXY_PKG);
        platform.bindAccepted = true;
        platform.nextStartResult = GalaxyKeyWakePolicy.Result.BLOCKED;
        platform.nowMs = 5_000L;

        GalaxyKeyBridge.Coordinator coordinator = new GalaxyKeyBridge.Coordinator(platform);
        AtomicReference<Boolean> deferredOutcome = new AtomicReference<>();
        coordinator.wake(GALAXY_PKG, "Geely_Auto", null, deferredOutcome::set);
        int startsBefore = platform.startCalls.size();

        platform.nowMs = 5_000L + GalaxyKeyBridge.PENDING_WAKE_TTL_MS + 1L;
        platform.nextStartResult = GalaxyKeyWakePolicy.Result.STARTED;
        platform.lastMiuiCallbacks.onNullBinding();

        assertEquals(Boolean.FALSE, deferredOutcome.get());
        assertEquals(startsBefore, platform.startCalls.size());
    }

    @Test
    public void previouslyRespondedFrozenBindingForcesRebindOnSubsequentWakeFailure() {
        FakePlatform platform = new FakePlatform();
        platform.exportMiuiService(GALAXY_PKG);
        platform.bindAccepted = true;
        platform.nextStartResult = GalaxyKeyWakePolicy.Result.STARTED;
        platform.nowMs = 1_000L;

        GalaxyKeyBridge.Coordinator coordinator = new GalaxyKeyBridge.Coordinator(platform);
        assertTrue(coordinator.wake(GALAXY_PKG, "GeelyVehicle866", null, null).started());
        platform.lastMiuiCallbacks.onNullBinding(); // binding marked responded

        // 10 minutes later, official process was frozen in background; first startService fails,
        // triggering forceRebind which unbinds & rebinds, and retry succeeds.
        platform.nowMs = 601_000L;
        platform.failFirstStartThenSucceed = true;
        GalaxyKeyBridge.WakeAttempt retryAttempt = coordinator.wake(GALAXY_PKG, "GeelyVehicle866", null, null);

        assertTrue(retryAttempt.started());
        assertEquals(GalaxyKeyWakePolicy.Result.STARTED, retryAttempt.result());
        assertEquals(1, platform.unbindCount);
        assertEquals(2, platform.bindCalls.size());
    }

    @Test
    public void trulyMissingMiuiServiceReturnsUnavailable() {
        FakePlatform platform = new FakePlatform();
        // Neither current nor legacy MiuiService exported
        GalaxyKeyBridge.Coordinator coordinator = new GalaxyKeyBridge.Coordinator(platform);
        GalaxyKeyBridge.WakeAttempt attempt = coordinator.wake(GALAXY_PKG, "Geely_Auto", null, null);

        assertFalse(attempt.started());
        assertEquals(GalaxyKeyWakePolicy.Result.UNAVAILABLE, attempt.result());
        assertFalse(attempt.deferredPending());
        assertTrue(platform.bindCalls.isEmpty());
        assertTrue(platform.startCalls.isEmpty());
    }

    private static final class FakePlatform implements GalaxyKeyBridge.Platform {
        long nowMs = 1_000L;
        boolean bindAccepted = true;
        GalaxyKeyWakePolicy.Result nextStartResult = GalaxyKeyWakePolicy.Result.STARTED;
        boolean failFirstStartThenSucceed;
        final Set<String> exportedClasses = new HashSet<>();
        final List<GalaxyKeyBridge.ServiceEndpoint> bindCalls = new ArrayList<>();
        final List<GalaxyKeyBridge.ServiceEndpoint> startCalls = new ArrayList<>();
        final List<String> startCarIds = new ArrayList<>();
        GalaxyKeyBridge.ConnectionCallbacks lastMiuiCallbacks;
        int unbindCount;

        void exportMiuiService(String pkg) {
            exportedClasses.add(pkg + "/" + GalaxyKeyBridge.MIUI_SERVICE_CLASS);
        }

        @Override public long elapsedRealtime() {
            return nowMs;
        }

        @Override public boolean isCallableExportedService(GalaxyKeyBridge.ServiceEndpoint endpoint) {
            return exportedClasses.contains(endpoint.packageName() + "/" + endpoint.className());
        }

        @Override public boolean bindService(GalaxyKeyBridge.ServiceEndpoint endpoint,
                                             GalaxyKeyBridge.ConnectionCallbacks callbacks) {
            bindCalls.add(endpoint);
            if (GalaxyKeyBridge.MIUI_SERVICE_CLASS.equals(endpoint.className())) {
                lastMiuiCallbacks = callbacks;
            }
            return bindAccepted;
        }

        @Override public void unbindService(GalaxyKeyBridge.ConnectionCallbacks callbacks) {
            unbindCount++;
        }

        @Override public GalaxyKeyWakePolicy.Result startExportedService(GalaxyKeyBridge.ServiceEndpoint endpoint,
                                                                         String carId,
                                                                         ScanResult scanResult) {
            startCalls.add(endpoint);
            startCarIds.add(carId);
            if (failFirstStartThenSucceed) {
                // Fail both primary & secondary action on first dispatch, succeed after forceRebind
                if (unbindCount == 0) {
                    return GalaxyKeyWakePolicy.Result.BLOCKED;
                }
                return GalaxyKeyWakePolicy.Result.STARTED;
            }
            return nextStartResult;
        }
    }
}
