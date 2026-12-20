package com.otrong.carcontrol.watch;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public final class WatchRecoveryTest {
    @Test public void onlyFirstConsecutiveStatusTimeoutRetries() {
        WatchRecovery recovery = new WatchRecovery();
        assertTrue(recovery.retryTimeout("status"));
        assertTrue(recovery.syncing());
        assertFalse(recovery.retryTimeout("status"));
        recovery.statusReceived();
        assertFalse(recovery.syncing());
        assertTrue(recovery.retryTimeout("status"));
        recovery.statusReceived();
        assertTrue(recovery.retryTimeout("status"));
    }

    @Test public void executionAndPreparationNeverRetryOrConsumeStatusBudget() {
        WatchRecovery recovery = new WatchRecovery();
        for (String type : List.of("prepare", "execute", "cancel", "refresh", "hello")) {
            assertFalse(recovery.retryTimeout(type));
            assertFalse(recovery.retryTimeout(type));
        }
        assertFalse(recovery.syncing());
        assertTrue(recovery.retryTimeout("status"));
    }

    @Test public void hiddenAndStaleQueuedCommandsAreNeverSentOnResume() {
        assertFalse(WatchRecovery.canSend(false, 1, 1));
        assertFalse(WatchRecovery.canSend(true, 1, 2));
        assertFalse(WatchRecovery.canSend(false, 1, 2));
        assertTrue(WatchRecovery.canSend(true, 2, 2));
    }

    @Test public void graceIncludesNinetySecondsButExpiresAfterwards() {
        assertFalse(WatchRecovery.withinGrace(-1, 0));
        assertFalse(WatchRecovery.withinGrace(100, 99));
        for (long gap : new long[]{0, 30_000, 89_999, 90_000}) {
            assertTrue(WatchRecovery.withinGrace(100, 100 + gap));
        }
        assertFalse(WatchRecovery.withinGrace(100, 90_101));
        assertFalse(WatchRecovery.withinGrace(100, 300_100));
    }

    @Test public void rememberedPhoneFirstWithEveryFallbackRetained() {
        var car = new PhoneCandidates.Device("car", "A car", false);
        var phone = new PhoneCandidates.Device("phone", "B phone", true);
        var last = new PhoneCandidates.Device("last", "Z phone", true);
        var paired = List.of(car, phone, last);
        assertEquals(List.of(last, phone, car), PhoneCandidates.order(paired, "", "last"));
        assertEquals(List.of(phone, last, car), PhoneCandidates.order(paired, "", "unpaired"));
        assertEquals(List.of(car), PhoneCandidates.order(paired, "car", "last"));
        assertTrue(PhoneCandidates.order(paired, "unpaired", "last").isEmpty());
        // Clearing the manual choice restores the remembered phone and other candidates.
        assertEquals(3, PhoneCandidates.order(paired, "", "last").size());
        assertTrue(PhoneCandidates.order(List.of(), "", "last").isEmpty());
    }

    @Test public void bleBondedUncategorizedXiaomiPhoneRanksAheadOfEarbudsAndSkipsPeripheralsDuringConnect() {
        // 0x1F00 = UNCATEGORIZED (typical for BLE-bonded phones via Mi Fitness), 0x0400 = AUDIO_VIDEO
        assertTrue(PhoneCandidates.isPhoneLikely(0x1F00, true, "Xiaomi 17"));
        assertTrue(PhoneCandidates.isPhoneLikely(0x1F00, true, "小米17 Pro"));
        assertFalse(PhoneCandidates.isPhoneLikely(0x1F00, true, "Xiaomi Buds 5"));
        assertFalse(PhoneCandidates.isPhoneLikely(0x1F00, true, "Xiaomi Watch 6"));
        assertTrue(PhoneCandidates.isPeripheralMajor(0x0400, true));
        assertTrue(PhoneCandidates.isPeripheralMajor(0x0700, true));
        assertFalse(PhoneCandidates.isPeripheralMajor(0x0200, true));

        var buds = new PhoneCandidates.Device("buds", "AirPods Pro", false, true);
        var xiaomi17 = new PhoneCandidates.Device("mi17", "Xiaomi 17",
                PhoneCandidates.isPhoneLikely(0x1F00, true, "Xiaomi 17"), false);
        var carBt = new PhoneCandidates.Device("car", "Car Multimedia", false, false);

        // Manual picker order keeps all bonded devices but puts Xiaomi 17 first and earbuds last.
        assertEquals(List.of(xiaomi17, carBt, buds), PhoneCandidates.order(List.of(buds, carBt, xiaomi17), "", ""));
        // Auto-connect skips obvious audio/wearable peripherals so RFCOMM does not stall 15s on earbuds.
        assertEquals(List.of(xiaomi17, carBt), PhoneCandidates.connectOrder(List.of(buds, carBt, xiaomi17), "", ""));
        // Manual address override is always respected even if device class was misreported as peripheral.
        assertEquals(List.of(buds), PhoneCandidates.connectOrder(List.of(buds, xiaomi17), "buds", ""));
        // If every bonded device was misreported as peripheral, fallback still tries them rather than returning empty.
        assertEquals(List.of(buds), PhoneCandidates.connectOrder(List.of(buds), "", ""));
        assertNotEquals(BluetoothPhoneClient.SERVICE_UUID, BluetoothPhoneClient.INSECURE_SERVICE_UUID);
    }
}
