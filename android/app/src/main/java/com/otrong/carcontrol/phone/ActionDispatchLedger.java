package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure in-memory ledger for {@link ActionRouter}: owns request receipt deduplication,
 * bounded dispatch history, and monotonic manual (non-proximity) dispatch sequencing.
 */
final class ActionDispatchLedger {
    static final int MAX_RECEIPTS = 24;
    static final int MAX_HISTORY = 20;

    record RequestKey(ModuleRegistry.Wear transport, String device, String id) {}
    record Receipt(BandMessage request, String state, String note) {}

    private final Map<RequestKey, Receipt> receipts = new LinkedHashMap<>();
    private final List<ActionRouter.DispatchHistoryEntry> history = new ArrayList<>();
    private long nonProximityDispatchSeq;
    private ControlDirection lastNonProximityLockDirection;

    static RequestKey keyOf(WearTransport.Session session, String requestId) {
        return new RequestKey(session.transport(), session.node(), requestId);
    }

    static boolean isProximityEntry(String entry) {
        return "PROXIMITY".equals(entry)
                || "LYNK_PROXIMITY".equals(entry)
                || "GENERIC_PROXIMITY".equals(entry);
    }

    Receipt findReceipt(RequestKey key) {
        return key == null ? null : receipts.get(key);
    }

    Receipt recordReceipt(RequestKey key, BandMessage request, String state, String note) {
        Receipt receipt = new Receipt(request, state, note);
        receipts.put(key, receipt);
        if (receipts.size() > MAX_RECEIPTS) {
            receipts.remove(receipts.keySet().iterator().next());
        }
        return receipt;
    }

    void clearReceipts() {
        receipts.clear();
    }

    int receiptCount() {
        return receipts.size();
    }

    void recordDispatch(long timeMs, String entry, String action, String state, String note) {
        if (!isProximityEntry(entry)) {
            nonProximityDispatchSeq++;
        }
        history.add(new ActionRouter.DispatchHistoryEntry(
                timeMs, entry, action, state, note == null ? "" : note));
        if (history.size() > MAX_HISTORY) {
            history.remove(0);
        }
    }

    long nonProximityDispatchSeq() {
        return nonProximityDispatchSeq;
    }

    boolean matchesManualSequence(long sequence) {
        return sequence == nonProximityDispatchSeq;
    }

    void recordManualLockDirection(ControlDirection direction) {
        if (direction != null) {
            lastNonProximityLockDirection = direction;
        }
    }

    ControlDirection lastNonProximityLockDirection() {
        return lastNonProximityLockDirection;
    }

    List<ActionRouter.DispatchHistoryEntry> recentDispatches() {
        return List.copyOf(history);
    }
}
