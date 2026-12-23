package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class Batch3LockQueueAndShortcutsTest {

    @Test public void lockedActionQueueEnforces60SecondTtlBrandMatchAndArmedSafety() {
        LockedActionQueue queue = new LockedActionQueue();
        assertEquals(LockedActionQueue.PollStatus.NONE,
                queue.pollOnUnlock(10_000L, "CHERY", true).status());

        var slot = queue.enqueue("CHERY", "com.digitalmall.chery", "奇瑞汽车", CarAction.CLIMATE, 10_000L);
        assertNotNull(slot);
        assertEquals(60L, slot.remainingSeconds(10_000L));
        assertNotNull(queue.peek(69_999L));

        // Unlock within 60s with matching armed brand succeeds and consumes the single slot:
        var ok = queue.pollOnUnlock(45_000L, "CHERY", true);
        assertEquals(LockedActionQueue.PollStatus.READY_TO_RESUME, ok.status());
        assertEquals(CarAction.CLIMATE, ok.continuation().action());
        assertNull(queue.peek(45_001L));

        // Expired after 60s (>= expiresAtElapsedMs) is strictly discarded:
        queue.enqueue("CHERY", "com.digitalmall.chery", "奇瑞汽车", CarAction.LOCK, 100_000L);
        var expired = queue.pollOnUnlock(100_000L + LockedActionQueue.TTL_MS, "CHERY", true);
        assertEquals(LockedActionQueue.PollStatus.EXPIRED, expired.status());

        // Brand mismatch or disarmed state on unlock is strictly rejected:
        queue.enqueue("CHERY", "com.digitalmall.chery", "奇瑞汽车", CarAction.LOCK, 200_000L);
        assertEquals(LockedActionQueue.PollStatus.BRAND_MISMATCH,
                queue.pollOnUnlock(210_000L, "GALAXY", true).status());

        queue.enqueue("CHERY", "com.digitalmall.chery", "奇瑞汽车", CarAction.LOCK, 300_000L);
        assertEquals(LockedActionQueue.PollStatus.DISARMED,
                queue.pollOnUnlock(310_000L, "CHERY", false).status());

        assertTrue(LockedActionQueue.queuedDispatchNote("奇瑞汽车", CarAction.CLIMATE).contains("60 秒内解锁手机"));
    }

    @Test public void launcherShortcutsRespectFourSlotCapPriorityAndSafetyStates() {
        // Unbound / fresh install -> only Ledger shortcut
        List<LauncherShortcuts.PlannedShortcut> fresh = LauncherShortcuts.planShortcuts(
                false, BrandConfig.GALAXY, false, false, Map.of(), false);
        assertEquals(1, fresh.size());
        assertEquals(LauncherShortcuts.Kind.LEDGER, fresh.get(0).kind());

        // Bound & armed with multiple ready controls -> Top 2 controls + Refresh + Ledger = 4
        BrandAdapter.Target dummyTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 1, 1L, "lock_slot", "fp_lock", "车锁", "",
                ControlDirection.LOCK, null, 0L);
        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<>();
        controls.put(CarAction.TRUNK, new BrandAdapter.Control(dummyTarget, ""));
        controls.put(CarAction.LOCK, new BrandAdapter.Control(dummyTarget, ""));
        controls.put(CarAction.CLIMATE, new BrandAdapter.Control(dummyTarget, ""));
        controls.put(CarAction.FIND, new BrandAdapter.Control(dummyTarget, ""));

        List<LauncherShortcuts.PlannedShortcut> armed = LauncherShortcuts.planShortcuts(
                true, BrandConfig.GALAXY, true, true, controls, false);
        assertEquals(4, armed.size());
        assertEquals(CarAction.LOCK, armed.get(0).carAction());
        assertEquals(CarAction.CLIMATE, armed.get(1).carAction());
        assertEquals(LauncherShortcuts.Kind.REFRESH, armed.get(2).kind());
        assertEquals(LauncherShortcuts.Kind.LEDGER, armed.get(3).kind());

        // When OPPO Breeno voice is also enabled -> still strictly <= 4 shortcuts, preserving ID_OPPO_CONFIRM
        List<LauncherShortcuts.PlannedShortcut> withOppo = LauncherShortcuts.planShortcuts(
                true, BrandConfig.GALAXY, true, true, controls, true);
        assertEquals(4, withOppo.size());
        assertTrue(withOppo.stream().anyMatch(s -> LauncherShortcuts.ID_OPPO_CONFIRM.equals(s.id())));
        for (LauncherShortcuts.PlannedShortcut item : withOppo) {
            assertTrue(item.shortLabel().codePointCount(0, item.shortLabel().length()) <= 10);
            assertTrue(item.longLabel().codePointCount(0, item.longLabel().length()) <= 25);
        }

        // Disarmed -> zero car-control shortcuts exposed, falls back to Refresh + Ledger
        List<LauncherShortcuts.PlannedShortcut> disarmed = LauncherShortcuts.planShortcuts(
                true, BrandConfig.GALAXY, true, false, controls, false);
        assertEquals(2, disarmed.size());
        assertTrue(disarmed.stream().noneMatch(s -> s.kind() == LauncherShortcuts.Kind.CAR_CONTROL));
    }
}
