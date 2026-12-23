package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.*;

public final class LockscreenRelayPhase1Test {
    @Test public void defersClickUntilUnlockedOnlyForLockedNonQuickTileForegroundLaunch() {
        assertFalse(ForegroundLaunchPolicy.shouldDeferClickUntilUnlocked(false, false, true));
        assertFalse(ForegroundLaunchPolicy.shouldDeferClickUntilUnlocked(true, true, true));
        assertFalse(ForegroundLaunchPolicy.shouldDeferClickUntilUnlocked(true, false, false));
        assertTrue(ForegroundLaunchPolicy.shouldDeferClickUntilUnlocked(true, false, true));
        assertEquals(12_000L, ForegroundLaunchPolicy.RELAY_TIMEOUT_MS);
    }

    @Test public void suppressesRedundantLauncherIntentWhenWidgetAlreadyLaunchedActivity() {
        assertTrue(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(true, true, false, false));
        assertFalse(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(true, true, false, true));
        assertFalse(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(true, false, false, false));
        assertFalse(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(true, true, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(false, true, false, false));
    }

    @Test public void lockedQueueConsumesAtomicallyOnceAcrossRelayAndUserPresent() {
        LockedActionQueue queue = new LockedActionQueue();
        LockedActionQueue.QueuedContinuation slot =
                queue.enqueue("CHANGAN", "com.changan.uni", "长安引力域", CarAction.LOCK, 10_000L);
        assertNotNull(slot);

        // First unlock callback (e.g. LockscreenRelayActivity.onDismissSucceeded) claims the slot
        LockedActionQueue.PollOutcome first = queue.pollOnUnlock(12_000L, "CHANGAN", true);
        assertEquals(LockedActionQueue.PollStatus.READY_TO_RESUME, first.status());
        assertEquals(slot.id(), first.continuation().id());

        // Racing second callback (e.g. Intent.ACTION_USER_PRESENT) sees NONE -> zero double-click risk
        LockedActionQueue.PollOutcome second = queue.pollOnUnlock(12_050L, "CHANGAN", true);
        assertEquals(LockedActionQueue.PollStatus.NONE, second.status());
        assertNull(second.continuation());
    }

    @Test public void queuedDispatchNoteClearlyIndicatesWaitingForUnlock() {
        String note = LockedActionQueue.queuedDispatchNote("长安引力域", CarAction.LOCK);
        assertTrue(note.contains("等待手机解锁"));
        assertTrue(note.contains("60 秒内解锁手机"));
        assertFalse(note.contains("预发"));
    }
}
