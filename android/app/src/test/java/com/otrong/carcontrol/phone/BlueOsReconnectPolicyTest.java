package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class BlueOsReconnectPolicyTest {

    public static final class FakeRefreshableGatt {
        int calls;
        final boolean returnValue;
        final boolean throwOnCall;

        FakeRefreshableGatt(boolean returnValue, boolean throwOnCall) {
            this.returnValue = returnValue;
            this.throwOnCall = throwOnCall;
        }

        public boolean refresh() {
            calls++;
            if (throwOnCall) throw new IllegalStateException("binder dead");
            return returnValue;
        }
    }

    public static final class NonRefreshableGatt {
        public void close() {}
    }

    @Test public void missingServiceRefreshesGattCacheOnceThenFailsCleanlyOnSecondMiss() {
        FakeRefreshableGatt gatt = new FakeRefreshableGatt(true, false);

        assertEquals(BlueOsWatchLink.MissingServiceAction.REFRESH_AND_REDISCOVER,
                BlueOsWatchLink.decideMissingServiceAction(false, gatt));
        assertEquals(1, gatt.calls);

        // Second discovery miss in the same GATT session must NOT loop refresh() again
        assertEquals(BlueOsWatchLink.MissingServiceAction.FAIL_SERVICE_MISSING,
                BlueOsWatchLink.decideMissingServiceAction(true, gatt));
        assertEquals(1, gatt.calls);

        // Failure / missing method degrades gracefully to FAIL_SERVICE_MISSING without crashing
        FakeRefreshableGatt rejected = new FakeRefreshableGatt(false, false);
        assertEquals(BlueOsWatchLink.MissingServiceAction.FAIL_SERVICE_MISSING,
                BlueOsWatchLink.decideMissingServiceAction(false, rejected));
        assertEquals(1, rejected.calls);

        FakeRefreshableGatt throwing = new FakeRefreshableGatt(true, true);
        assertEquals(BlueOsWatchLink.MissingServiceAction.FAIL_SERVICE_MISSING,
                BlueOsWatchLink.decideMissingServiceAction(false, throwing));
        assertEquals(1, throwing.calls);

        assertEquals(BlueOsWatchLink.MissingServiceAction.FAIL_SERVICE_MISSING,
                BlueOsWatchLink.decideMissingServiceAction(false, new NonRefreshableGatt()));
        assertEquals(BlueOsWatchLink.MissingServiceAction.FAIL_SERVICE_MISSING,
                BlueOsWatchLink.decideMissingServiceAction(false, null));
    }

    @Test public void rpaScanClassificationMatchesRotatedAddressesAndSuppressesSleepingWatchPingPong() {
        String boundStatic = "C4:12:34:56:CD:03";
        String rotatedRpa = "5E:9A:BC:11:22:33";
        String unrelatedBle = "71:00:11:22:33:44";
        UUID otherUuid = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb");

        // 1. Rotated RPA advertising SERVICE_UUID (primary ADV_IND) -> FOREGROUND_SERVICE
        BlueOsWatchLink.ScanMatchKind rpaByUuid = BlueOsWatchLink.classifyScanMatch(
                boundStatic, rotatedRpa, List.of(BlueOsBleFrames.SERVICE_UUID), null);
        assertEquals(BlueOsWatchLink.ScanMatchKind.FOREGROUND_SERVICE, rpaByUuid);
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(rpaByUuid, false, true));
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(rpaByUuid, true, true));

        // 2. Rotated RPA advertising PCC\x01 serviceData -> FOREGROUND_SERVICE
        BlueOsWatchLink.ScanMatchKind rpaByServiceData = BlueOsWatchLink.classifyScanMatch(
                boundStatic, rotatedRpa, List.of(), BlueOsBleFrames.ADVERTISE_FOREGROUND_DATA);
        assertEquals(BlueOsWatchLink.ScanMatchKind.FOREGROUND_SERVICE, rpaByServiceData);
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(rpaByServiceData, false, true));
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(rpaByServiceData, true, true));

        // 3. Rotated RPA advertising PCC\x00 standby serviceData (watch screen off in onHide):
        //    Ignored by passive wake-scan (zero battery ping-pong), accepted by active 5s connect scan!
        BlueOsWatchLink.ScanMatchKind rpaStandby = BlueOsWatchLink.classifyScanMatch(
                boundStatic, rotatedRpa, List.of(), BlueOsBleFrames.ADVERTISE_STANDBY_DATA);
        assertEquals(BlueOsWatchLink.ScanMatchKind.STANDBY_SERVICE, rpaStandby);
        assertFalse(BlueOsWatchLink.shouldConnectOnScanMatch(rpaStandby, false, false));
        assertFalse(BlueOsWatchLink.shouldConnectOnScanMatch(rpaStandby, false, true));
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(rpaStandby, true, true));

        // 4. Static boundAddress broadcasting vivo Health OS beacon without SERVICE_UUID:
        //    Suppressed in passive wake-scan after watch_bye / service_missing, accepted in active scan
        BlueOsWatchLink.ScanMatchKind osBeacon = BlueOsWatchLink.classifyScanMatch(
                boundStatic, "c4:12:34:56:cd:03", List.of(otherUuid), null);
        assertEquals(BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY, osBeacon);
        assertFalse(BlueOsWatchLink.shouldConnectOnScanMatch(osBeacon, false, true));
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(osBeacon, false, false));
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(osBeacon, true, true));

        // 5. Unrelated nearby BLE device -> NONE
        BlueOsWatchLink.ScanMatchKind unrelated = BlueOsWatchLink.classifyScanMatch(
                boundStatic, unrelatedBle, List.of(otherUuid), new byte[]{0x01, 0x02});
        assertEquals(BlueOsWatchLink.ScanMatchKind.NONE, unrelated);
        assertFalse(BlueOsWatchLink.shouldConnectOnScanMatch(unrelated, false, false));
        assertFalse(BlueOsWatchLink.shouldConnectOnScanMatch(unrelated, true, false));
    }

    @Test public void logicalNodeIdAndDirectWatchdogEscalationStayCompatibleWithWearLinkSessions() {
        // Logical WearLink node ID remains anchored to bound targetAddress even when GATT connects via live RPA
        assertEquals("blueos:C4:12:34:56:CD:03", BlueOsWatchLink.logicalNodeId(" C4:12:34:56:CD:03 "));

        // Static boundAddress direct-connect timeout (6.5s) or status=133 escalates to active RPA scan iff permitted
        assertTrue(BlueOsWatchLink.shouldEscalateToActiveRpaScan(false, true));
        assertFalse(BlueOsWatchLink.shouldEscalateToActiveRpaScan(false, false));
        assertFalse(BlueOsWatchLink.shouldEscalateToActiveRpaScan(true, true));

        assertEquals(650L, BlueOsWatchLink.GATT_REFRESH_REDISCOVER_MS);
        assertEquals(6_500L, BlueOsWatchLink.DIRECT_CONNECT_WATCHDOG_MS);
        assertEquals(5_000L, BlueOsWatchLink.ACTIVE_SCAN_WINDOW_MS);
    }
}
