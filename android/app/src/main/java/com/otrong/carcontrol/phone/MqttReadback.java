package com.otrong.carcontrol.phone;

import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Main-thread only. Invalidate old timers and refresh callbacks on session changes. */
final class MqttReadback {
    interface Timer { void after(Runnable task, long ms); }
    private final Timer timer;
    private final Predicate<String> publish;
    private final Consumer<Runnable> refresh;
    private int session, sequence;
    private boolean active;
    String action = "";

    MqttReadback(Timer timer, Predicate<String> publish, Consumer<Runnable> refresh) {
        this.timer = timer;
        this.publish = publish;
        this.refresh = refresh;
    }

    void stop() { active = false; session++; sequence++; }
    void start() {
        stop();
        active = true;
        beat(session);
    }
    private void beat(int generation) {
        if (generation != session) return;
        publish.test(null);
        timer.after(() -> beat(generation), 60_000);
    }

    void result(MqttCommandProcessor.Outcome outcome) {
        if (!active || !MqttCommandProcessor.STATUS_DISPATCHED.equals(outcome.status())) return;
        int generation = session;
        if (outcome.test()) {
            refresh.accept(() -> {
                if (generation == session) publish.test(outcome.id());
            });
            return;
        }
        int ticket = ++sequence;
        action = outcome.action();
        for (long delay : new long[]{3000, 8000, 15000}) {
            timer.after(() -> {
                if (ticket != sequence) return;
                if (publish.test(outcome.id())) { sequence++; return; }
                refresh.accept(() -> {
                    if (ticket == sequence && publish.test(outcome.id())) sequence++;
                });
            }, delay);
        }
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
