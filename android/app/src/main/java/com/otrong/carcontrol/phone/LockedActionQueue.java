package com.otrong.carcontrol.phone;

/**
 * Single-slot 60-second TTL lock-screen continuation queue for foreground-launch vehicle actions
 * triggered while the phone keyguard is locked.
 *
 * <p>When a wearable or voice command dispatches on a {@code foregroundLaunch} brand while the
 * phone is locked in the user's pocket, Android's secure keyguard prevents bringing the OEM car
 * app's {@code Activity} into the resumed foreground state. Enqueuing a short-lived continuation
 * slot allows {@code Intent.ACTION_USER_PRESENT} to immediately resume and launch the primed OEM
 * app the moment the owner unlocks their phone within 60 seconds, while strictly discarding stale
 * slots after 60 seconds so no ghost action can ever fire later.
 */
final class LockedActionQueue {
    static final long TTL_MS = 60_000L;
    static final String ACTION_CANCEL_QUEUED = "com.otrong.carcontrol.phone.CANCEL_LOCKED_QUEUE";

    enum PollStatus {
        NONE,
        READY_TO_RESUME,
        EXPIRED,
        BRAND_MISMATCH,
        DISARMED
    }

    record QueuedContinuation(
            long id,
            String brandId,
            String packageName,
            String appName,
            CarAction action,
            long enqueuedAtElapsedMs,
            long expiresAtElapsedMs) {

        long remainingSeconds(long nowElapsedMs) {
            long diff = expiresAtElapsedMs - nowElapsedMs;
            return diff <= 0L ? 0L : Math.max(1L, (diff + 999L) / 1_000L);
        }
    }

    record PollOutcome(PollStatus status, QueuedContinuation continuation) {}

    private long nextId = 1L;
    private QueuedContinuation activeSlot;

    synchronized QueuedContinuation enqueue(String brandId,
                                            String packageName,
                                            String appName,
                                            CarAction action,
                                            long nowElapsedMs) {
        if (brandId == null || brandId.isEmpty() || packageName == null || packageName.isEmpty() || action == null) {
            return null;
        }
        String safeAppName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        QueuedContinuation slot = new QueuedContinuation(
                nextId++,
                brandId,
                packageName,
                safeAppName,
                action,
                nowElapsedMs,
                nowElapsedMs + TTL_MS);
        activeSlot = slot;
        return slot;
    }

    synchronized QueuedContinuation peek(long nowElapsedMs) {
        if (activeSlot == null) return null;
        if (nowElapsedMs >= activeSlot.expiresAtElapsedMs()) {
            activeSlot = null;
            return null;
        }
        return activeSlot;
    }

    synchronized PollOutcome pollOnUnlock(long nowElapsedMs, String currentBrandId, boolean isArmed) {
        QueuedContinuation slot = activeSlot;
        activeSlot = null;
        if (slot == null) {
            return new PollOutcome(PollStatus.NONE, null);
        }
        if (nowElapsedMs >= slot.expiresAtElapsedMs() || nowElapsedMs < slot.enqueuedAtElapsedMs()) {
            return new PollOutcome(PollStatus.EXPIRED, slot);
        }
        if (currentBrandId == null || !currentBrandId.equals(slot.brandId())) {
            return new PollOutcome(PollStatus.BRAND_MISMATCH, slot);
        }
        if (!isArmed) {
            return new PollOutcome(PollStatus.DISARMED, slot);
        }
        return new PollOutcome(PollStatus.READY_TO_RESUME, slot);
    }

    synchronized QueuedContinuation expireIfMatches(long expectedId, long nowElapsedMs) {
        if (activeSlot == null || activeSlot.id() != expectedId) return null;
        if (nowElapsedMs < activeSlot.expiresAtElapsedMs()) return null;
        QueuedContinuation expired = activeSlot;
        activeSlot = null;
        return expired;
    }

    synchronized QueuedContinuation clear() {
        QueuedContinuation previous = activeSlot;
        activeSlot = null;
        return previous;
    }

    static String queuedDispatchNote(String appName, CarAction action) {
        String safeName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        String label = action == null ? "车控" : action.label;
        return "已在锁屏预发「" + label + "」，60 秒内解锁手机将自动拉起" + safeName + "完成执行";
    }

    static String notificationTitle(String appName, CarAction action) {
        String safeName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        String label = action == null ? "车控" : action.label;
        return "解锁手机以继续执行「" + label + "」（60 秒内有效）";
    }

    static String notificationBody(String appName) {
        String safeName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        return "解锁后将自动打开" + safeName + "完成发包；如无需执行可点击下方取消";
    }
}
