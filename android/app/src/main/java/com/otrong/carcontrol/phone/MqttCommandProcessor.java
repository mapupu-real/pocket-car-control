package com.otrong.carcontrol.phone;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Pure admission state machine for MQTT commands.
 * Order: signature/time/whitelist -> master switch -> replay guard -> dispatch (or TEST receipt).
 * Every rejection finishes before {@link Dispatcher#dispatch} is called, so click count stays zero.
 */
final class MqttCommandProcessor {
    static final String STATUS_DISPATCHED = "dispatched";
    static final String STATUS_REJECTED = "rejected";
    static final String STATUS_UNKNOWN = "unknown";

    interface Dispatcher {
        void dispatch(String id, String action, CarAction carAction, ControlDirection requiredDirection,
                      String label, Consumer<DispatchResult> callback);
    }

    record DispatchResult(String state, String note) {}

    record Outcome(String id, String action, String status, String reason) {
        boolean test() { return "TEST".equals(action); }
    }

    private final MqttReplayGuard replay;
    private final Dispatcher dispatcher;
    private final BooleanSupplier masterSwitch;
    private final Runnable onTest;

    MqttCommandProcessor(MqttReplayGuard replay, Dispatcher dispatcher, BooleanSupplier masterSwitch, Runnable onTest) {
        this.replay = replay;
        this.dispatcher = dispatcher;
        this.masterSwitch = masterSwitch;
        this.onTest = onTest;
    }

    void handle(String payload, String sharedSecret, long nowMs, Consumer<Outcome> reply) {
        MqttProtocol.Verification verified = MqttProtocol.verifyCommand(payload, sharedSecret, nowMs);
        if (!verified.accepted()) {
            reply.accept(new Outcome(verified.id(), "", STATUS_REJECTED, verified.reason()));
            return;
        }
        String id = verified.id();
        String action = verified.action();
        if (!masterSwitch.getAsBoolean()) {
            reply.accept(new Outcome(id, action, STATUS_REJECTED, "车控总开关未开启"));
            return;
        }
        if (!replay.accept(id, verified.nonce(), nowMs)) {
            reply.accept(new Outcome(id, action, STATUS_REJECTED, "重复的指令 id 或 nonce"));
            return;
        }
        if ("TEST".equals(action)) {
            reply.accept(new Outcome(id, action, STATUS_DISPATCHED, "TEST 已收到"));
            if (onTest != null) onTest.run();
            return;
        }
        CarAction carAction;
        ControlDirection direction;
        String label;
        switch (action) {
            case "CLIMATE" -> { carAction = CarAction.CLIMATE; direction = null; label = "空调"; }
            case "FIND" -> { carAction = CarAction.FIND; direction = null; label = "寻车"; }
            case "LOCK" -> { carAction = CarAction.LOCK; direction = ControlDirection.LOCK; label = "上锁"; }
            case "WINDOW_CLOSE" -> { carAction = CarAction.WINDOW_OPEN; direction = ControlDirection.CLOSE; label = "关闭车窗"; }
            default -> {
                reply.accept(new Outcome(id, action, STATUS_REJECTED, "未知动作: " + action));
                return;
            }
        }
        AtomicBoolean replied = new AtomicBoolean();
        try {
            dispatcher.dispatch(id, action, carAction, direction, label, result -> {
                if (!replied.compareAndSet(false, true)) return;
                String state = result == null || result.state() == null ? "" : result.state();
                String status = switch (state) {
                    case "dispatched" -> STATUS_DISPATCHED;
                    case "unknown" -> STATUS_UNKNOWN;
                    default -> STATUS_REJECTED;
                };
                String note = result == null || result.note() == null ? "" : result.note();
                String reason = note.isEmpty()
                        ? (STATUS_DISPATCHED.equals(status) ? "已派发" : STATUS_REJECTED.equals(status) ? "派发被拦截" : "结果未知")
                        : note;
                reply.accept(new Outcome(id, action, status, reason));
            });
        } catch (RuntimeException unavailable) {
            if (replied.compareAndSet(false, true)) {
                reply.accept(new Outcome(id, action, STATUS_UNKNOWN, "派发异常，结果未知"));
            }
        }
    }
}
