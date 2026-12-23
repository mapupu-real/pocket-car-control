package com.otrong.carcontrol.phone;

import java.util.Map;
import java.util.function.Consumer;

/** Main-thread only. Invalidate old timers and refresh callbacks on session changes. */
final class BleReadback {
    interface Timer { void after(Runnable task, long ms); }
    private final Timer timer;
    private int sequence;
    private Runnable check;
    BleReadback(Timer timer) { this.timer = timer; }
    void stop() { sequence++; check = null; }
    void changed() { if (check != null) check.run(); }

    void request(Consumer<Consumer<Boolean>> trigger, Consumer<Boolean> reply) {
        var done = new java.util.concurrent.atomic.AtomicBoolean();
        Consumer<Boolean> finish = fresh -> { if (done.compareAndSet(false, true)) reply.accept(fresh); };
        timer.after(() -> finish.accept(false), 9500);
        trigger.accept(finish);
    }

    void watch(java.util.function.BooleanSupplier flipped, Runnable refresh, Runnable push) {
        int ticket = ++sequence;
        check = () -> {
            if (ticket == sequence && flipped.getAsBoolean()) { stop(); push.run(); }
        };
        for (long delay : new long[]{3000, 8000, 15000}) {
            timer.after(() -> {
                if (ticket != sequence) return;
                changed();
                if (ticket == sequence) refresh.run();
            }, delay);
        }
        timer.after(() -> { if (ticket == sequence) stop(); }, 25000);
    }

    static boolean freshMinute(long before, long after, long requestedAt, long now) {
        return after > 0 && after >= before && after / 60000 >= requestedAt / 60000
                && after <= now;
    }

    static boolean confirmed(String action, Map<CarAction, BrandAdapter.Control> controls) {
        ControlDirection expected = switch (action) {
            case "UNLOCK" -> ControlDirection.LOCK;
            case "LOCK" -> ControlDirection.UNLOCK;
            case "HEAT_ON", "WINDOW_VENT" -> ControlDirection.CLOSE;
            case "HEAT_OFF", "WINDOW_CLOSE" -> ControlDirection.OPEN;
            default -> null;
        };
        if (expected == null) return false;
        CarAction key = switch (action) {
            case "UNLOCK", "LOCK" -> CarAction.LOCK;
            case "HEAT_ON", "HEAT_OFF" -> CarAction.HEAT;
            case "WINDOW_VENT" -> CarAction.WINDOW_VENT;
            default -> CarAction.WINDOW_OPEN;
        };
        BrandAdapter.Control control = controls.get(key);
        return control != null && control.ready() && control.wearDirection() == expected;
    }
}
