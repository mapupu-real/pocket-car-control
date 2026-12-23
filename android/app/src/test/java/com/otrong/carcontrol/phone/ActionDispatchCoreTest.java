package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ActionDispatchCoreTest {
    @Test
    public void deduplicatesReceiptsAndEvictsOldestBeyondLimit() {
        ActionDispatchLedger ledger = new ActionDispatchLedger();
        WearTransport.Session session = new WearTransport.Session(ModuleRegistry.Wear.VELA, "band-1", 1L);

        ActionDispatchLedger.RequestKey firstKey = ActionDispatchLedger.keyOf(session, "req-0");
        ledger.recordReceipt(firstKey, null, "dispatched", "ok-0");
        assertNotNull(ledger.findReceipt(firstKey));
        assertEquals("dispatched", ledger.findReceipt(firstKey).state());

        for (int i = 1; i <= ActionDispatchLedger.MAX_RECEIPTS; i++) {
            ledger.recordReceipt(ActionDispatchLedger.keyOf(session, "req-" + i), null, "ready", "ok-" + i);
        }

        assertEquals(ActionDispatchLedger.MAX_RECEIPTS, ledger.receiptCount());
        assertNull(ledger.findReceipt(firstKey));
        assertNotNull(ledger.findReceipt(ActionDispatchLedger.keyOf(session, "req-" + ActionDispatchLedger.MAX_RECEIPTS)));

        ledger.clearReceipts();
        assertEquals(0, ledger.receiptCount());
    }

    @Test
    public void tracksManualSequenceSeparatelyFromProximityAndCapsHistory() {
        ActionDispatchLedger ledger = new ActionDispatchLedger();

        ledger.recordDispatch(1L, "PROXIMITY", "lock", "dispatched", "auto");
        assertEquals(0L, ledger.nonProximityDispatchSeq());

        ledger.recordDispatch(2L, "LYNK_PROXIMITY", "unlock", "dispatched", "auto");
        assertEquals(0L, ledger.nonProximityDispatchSeq());

        ledger.recordDispatch(3L, "GENERIC_PROXIMITY", "lock", "dispatched", "auto");
        assertEquals(0L, ledger.nonProximityDispatchSeq());

        ledger.recordDispatch(4L, "WEAR", "lock", "dispatched", "manual");
        assertEquals(1L, ledger.nonProximityDispatchSeq());
        assertTrue(ledger.matchesManualSequence(1L));
        assertFalse(ledger.matchesManualSequence(0L));

        ledger.recordManualLockDirection(ControlDirection.LOCK);
        assertEquals(ControlDirection.LOCK, ledger.lastNonProximityLockDirection());

        for (int i = 0; i < ActionDispatchLedger.MAX_HISTORY + 5; i++) {
            ledger.recordDispatch(100L + i, "MI_HOME", "climate", "ready", null);
        }
        List<ActionRouter.DispatchHistoryEntry> history = ledger.recentDispatches();
        assertEquals(ActionDispatchLedger.MAX_HISTORY, history.size());
        assertEquals("", history.get(0).note());
        assertEquals(105L, history.get(0).timeMs());
    }

    @Test
    public void evaluatesSecondTapCompletionGateBoundaries() {
        assertTrue(ActionRouter.canCompleteSecondTap(true, true, true, false, false, false, true));
        assertFalse(ActionRouter.canCompleteSecondTap(false, true, true, false, false, true, false));
        assertFalse(ActionRouter.canCompleteSecondTap(true, false, true, false, false, true, false));
        assertFalse(ActionRouter.canCompleteSecondTap(true, true, false, false, false, true, false));
        assertFalse(ActionRouter.canCompleteSecondTap(true, true, true, true, false, true, false));
        // SCREEN_OFF / LOCKED trigger wake attempt instead of hard blocking when foreground launch is enabled.
        assertTrue(ActionRouter.canCompleteSecondTap(true, true, true, true, true, false, false));
        assertTrue(ForegroundLaunchPolicy.needsDispatchWakeAttempt(true, true, false, false));
        assertTrue(ActionRouter.canCompleteSecondTap(true, true, true, true, true, true, true));
        assertTrue(ForegroundLaunchPolicy.needsDispatchWakeAttempt(true, true, true, true));
        assertTrue(ActionRouter.canCompleteSecondTap(true, true, true, true, true, true, false));
        assertFalse(ForegroundLaunchPolicy.needsDispatchWakeAttempt(true, true, true, false));
    }
}
