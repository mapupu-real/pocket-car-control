package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import java.util.function.Consumer;

final class BleCoordinator {
    private final GarageApp app;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final BleReadback reads = new BleReadback(main::postDelayed);
    private final BleGateway radio;
    private int session;
    private final BleGatewayConfig store;
    private final BleReplayGuard replay = new BleReplayGuard();
    private final BleCommandProcessor processor;

    BleCoordinator(GarageApp app, SharedPreferences prefs) {
        this.app = app;
        this.store = new BleGatewayConfig(prefs);
        long now = System.currentTimeMillis();
        replay.restore(prefs.getString("mqtt.replay", "[]"), now);
        replay.setOnChange(() -> prefs.edit()
                .putString("mqtt.replay", replay.serialize(System.currentTimeMillis())).apply());
        processor = new BleCommandProcessor(replay, this::dispatchToRouter, app::isArmed, null, this::highRiskEnabled);
        radio = new BleGateway(app, this);
    }
    BleGatewayConfig.Values config() { return store.load(); }
    boolean isEnabled() { return config().enabled() && !config().sharedSecret().isEmpty(); }
    boolean highRiskEnabled() { return store.highRiskEnabled(); }
    String subtitle() { return !isEnabled() ? "已关闭" : radio.running() ? "蓝牙已启动" : "检查蓝牙与附近设备权限"; }
    String saveConfig(BleGatewayConfig.Values next) {
        if (next.enabled() && next.sharedSecret().isEmpty()) return "请填写共享密钥";
        try { store.save(next); } catch (IllegalStateException e) { return "密钥保存失败"; }
        session++;
        reads.stop();
        radio.stop();
        onAppStarted();
        app.changed();
        return "";
    }
    void onAppStarted() {
        if (isEnabled()) radio.start();
        app.updateWidgetListening();
    }
    void onWidget() { reads.changed(); }

    void receiveBle(String json, Consumer<String> reply) {
        if (!isEnabled()) return;
        var host = app.widgets;
        var card = host == null ? null : host.primary();
        int generation = session;
        long baseline = card == null ? -1 : host.revision(card);
        java.util.function.BooleanSupplier current = () -> generation == session && isEnabled() && app.isArmed()
                && host != null && app.widgets == host && card != null && host.primary() == card;
        processor.handle(json, config().sharedSecret(), System.currentTimeMillis(), outcome -> {
            if (generation != session) return;
            boolean accepted = BleCommandProcessor.STATUS_DISPATCHED.equals(outcome.status());
            if (accepted && "REFRESH".equals(outcome.action()) && current.getAsBoolean()) {
                host.flushDirtyReadings();
                long requestedAt = System.currentTimeMillis();
                long previous = host.read().updatedAt();
                String old = state(host, outcome.id(), true);
                reads.request(finish -> {
                    host.refreshForBle((result, note) -> main.post(() -> finish.accept("refreshed".equals(result)
                            && host.revision(card) > baseline && host.hasValidReading(card.id)
                            && BleReadback.freshMinute(previous, host.read().updatedAt(), requestedAt, System.currentTimeMillis()))));
                    host.supportWearRefresh(current);
                }, fresh -> {
                    if (!current.getAsBoolean()) return;
                    android.util.Log.d("BleWidget", "reply fresh=" + fresh + " revision=" + host.revision(card));
                    reply.accept(fresh ? state(host, outcome.id(), false) : old);
                });
                return;
            }
            reply.accept(BleProtocol.resultJson(outcome.id(), outcome.status(), outcome.reason()));
            if (!accepted || !("LOCK".equals(outcome.action()) || "UNLOCK".equals(outcome.action()))
                    || !current.getAsBoolean()) return;
            try {
                var power = app.getSystemService(android.os.PowerManager.class);
                if (power != null && !power.isInteractive()) {
                    power.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "PocketCar:BleReadback").acquire(25000L);
                }
            } catch (SecurityException ignored) { /* best effort during screen-off */ }
            reads.watch(() -> current.getAsBoolean() && host.revision(card) > baseline
                    && host.hasValidReading(card.id) && BleReadback.confirmed(outcome.action(), host.resolve()), () -> {
                if (!current.getAsBoolean()) { reads.stop(); return; }
                host.refreshForBle((result, note) -> main.post(reads::changed));
                host.supportWearRefresh(current);
            }, () -> reply.accept(state(host, outcome.id(), false)));
            reads.changed();
        });
    }
    private String state(GalaxyWidgets host, String id, boolean cached) {
        return BleStateBuilder.build(host.read(), host.resolve(), BleStateBuilder.GALAXY_SLOTS,
                System.currentTimeMillis(), id, cached);
    }

    private void dispatchToRouter(String id, String action, CarAction carAction, ControlDirection direction,
                                  String label, Consumer<BleCommandProcessor.DispatchResult> callback) {
        if (app.actions == null) {
            callback.accept(new BleCommandProcessor.DispatchResult("blocked", "车控尚未就绪"));
            return;
        }
        app.actions.onBleCommand(id, carAction, direction, label, result ->
                callback.accept(new BleCommandProcessor.DispatchResult(result.state(), result.note())));
    }
}
