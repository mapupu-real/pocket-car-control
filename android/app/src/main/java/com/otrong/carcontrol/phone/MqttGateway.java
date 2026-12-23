package com.otrong.carcontrol.phone;

import android.content.Intent;
import android.content.SharedPreferences;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Consumer;

/**
 * App-scoped coordinator for the MQTT command entry: owns the replay cache, command admission,
 * result/state publishing and the foreground service lifecycle. All entry points stay small so
 * the upstream dispatch core remains untouched.
 */
final class MqttGateway {
    enum Status { DISABLED, CONNECTING, CONNECTED, RECONNECTING }

    interface Transport {
        void publish(String topic, String payload, boolean retained);
        void disconnect();
    }

    private final GarageApp app;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final MqttReadback reads = new MqttReadback(main::postDelayed, this::snapshot, this::refreshWidget);

    boolean online() { return status == Status.CONNECTED && transport != null; }
    private final MqttGatewayConfig store;
    private final MqttReplayGuard replay = new MqttReplayGuard();
    private final MqttCommandProcessor processor;
    private volatile Transport transport;
    private volatile Status status = Status.DISABLED;
    private volatile String statusDetail = "";

    MqttGateway(GarageApp app, SharedPreferences prefs) {
        this.app = app;
        this.store = new MqttGatewayConfig(prefs);
        long now = System.currentTimeMillis();
        replay.restore(prefs.getString("mqtt.replay", "[]"), now);
        replay.setOnChange(() -> prefs.edit()
                .putString("mqtt.replay", replay.serialize(System.currentTimeMillis())).apply());
        processor = new MqttCommandProcessor(replay, this::dispatchToRouter, app::isArmed, null, this::highRiskEnabled);
    }

    MqttGatewayConfig.Values config() { return store.load(); }

    boolean isEnabled() { return store.load().enabled(); }

    boolean highRiskEnabled() { return store.highRiskEnabled(); }

    String clientId() { return store.clientId(); }

    String statusLabel() {
        if (!isEnabled()) return "已停用";
        return switch (status) {
            case CONNECTED -> "已连接";
            case CONNECTING, RECONNECTING -> "重连中";
            case DISABLED -> "已停用";
        };
    }

    String subtitle() {
        MqttGatewayConfig.Values values = config();
        if (!values.enabled()) return "已停用";
        String target = values.host() + ":" + values.port();
        return switch (status) {
            case CONNECTED -> "已连接 · " + target;
            case CONNECTING, RECONNECTING -> "重连中 · " + target
                    + (statusDetail.isEmpty() ? "" : " · " + statusDetail);
            case DISABLED -> "已停用";
        };
    }

    /** Called from the settings dialog. Returns empty on success, otherwise a user-facing error. */
    String saveConfig(MqttGatewayConfig.Values next) {
        String error = MqttGatewayConfig.validate(next);
        if (!error.isEmpty()) return error;
        MqttGatewayConfig.Values previous = store.load();
        try { store.save(next); } catch (IllegalStateException failed) { return "凭据加密保存失败"; }
        if (!next.enabled()) {
            stopService();
            status = Status.DISABLED;
            statusDetail = "";
        } else {
            if (!next.complete()) return "请填写完整的 MQTT 连接参数";
            boolean reconnect = previous.enabled();
            status = reconnect ? Status.RECONNECTING : Status.CONNECTING;
            statusDetail = "";
            startService(reconnect);
        }
        app.changed();
        return "";
    }

    void onAppStarted() {
        MqttGatewayConfig.Values values = config();
        if (!values.enabled()) {
            status = Status.DISABLED;
            return;
        }
        if (!values.complete()) {
            status = Status.RECONNECTING;
            statusDetail = "配置不完整";
            return;
        }
        startService(false);
    }

    private void startService(boolean reconnect) {
        Intent intent = new Intent(app, MqttGatewayService.class)
                .setAction(MqttGatewayService.ACTION_START)
                .putExtra(MqttGatewayService.EXTRA_RECONNECT, reconnect);
        try {
            app.startForegroundService(intent);
        } catch (RuntimeException restricted) {
            status = Status.RECONNECTING;
            statusDetail = "后台启动受限，请打开 App";
            app.changed();
        }
    }

    private void stopService() {
        try {
            app.stopService(new Intent(app, MqttGatewayService.class));
        } catch (RuntimeException ignored) {
            // Service not running.
        }
    }

    void attach(Transport value) { transport = value; }

    void detach(Transport value) {
        if (transport == value) reads.stop();
        if (transport == value) transport = null;
    }

    void onDetached() {
        reads.stop();
        transport = null;
        if (isEnabled() && status != Status.RECONNECTING) {
            status = Status.RECONNECTING;
            statusDetail = "服务已停止";
            app.runOnMain(app::changed);
        }
    }

    void onConnecting(String detail) {
        reads.stop();
        status = Status.CONNECTING;
        statusDetail = detail == null ? "" : detail;
        app.runOnMain(app::changed);
    }

    void onConnected(boolean reconnect) {
        status = Status.CONNECTED;
        statusDetail = reconnect ? "已重连" : "";
        reads.start();
        app.runOnMain(() -> {
            app.appendEvent("MQTT 网关已连接", subtitle(), false);
            app.changed();
        });
    }

    void onConnectionLost(String detail) {
        reads.stop();
        if (!isEnabled()) {
            status = Status.DISABLED;
        } else {
            status = Status.RECONNECTING;
            statusDetail = detail == null ? "" : detail;
        }
        app.runOnMain(app::changed);
    }

    void reportConnectFailure(String detail) {
        app.runOnMain(() -> app.appendEvent("MQTT 连接失败", detail, true));
    }

    void onDisabled() {
        reads.stop();
        status = Status.DISABLED;
        statusDetail = "";
        app.runOnMain(app::changed);
    }

    /** Handles one incoming command from the MQTT thread; admission runs on the main thread. */
    void onMessage(String topic, byte[] payload) {
        if (!MqttProtocol.TOPIC_CMD.equals(topic) || !isEnabled()) return;
        long received = android.os.SystemClock.elapsedRealtime();
        long wall = System.currentTimeMillis();
        String text = payload == null ? "" : new String(payload, StandardCharsets.UTF_8);
        app.runOnMain(() -> {
            if (!isEnabled()) return;
            long started = android.os.SystemClock.elapsedRealtime();
            processor.handle(text, config().sharedSecret(), System.currentTimeMillis(), outcome -> {
                long resolved = android.os.SystemClock.elapsedRealtime();
                publish(MqttProtocol.TOPIC_RESULT,
                        MqttProtocol.resultJson(outcome.id(), outcome.status(), outcome.reason()), false);
                android.util.Log.i("MqttTiming", "rxMs=" + wall + " queueMs=" + (started - received)
                        + " processingMs=" + (resolved - started) + " publishReturnMs="
                        + (android.os.SystemClock.elapsedRealtime() - received));
                boolean warning = MqttCommandProcessor.highRisk(outcome.action()) || !MqttCommandProcessor.STATUS_DISPATCHED.equals(outcome.status());
                String action = outcome.action().isEmpty() ? "" : " " + outcome.action();
                String id = outcome.id().isEmpty() ? "" : "（" + outcome.id() + "）";
                app.appendEvent((MqttCommandProcessor.highRisk(outcome.action()) ? "高风险 MQTT 指令" : "MQTT 指令") + action + id, outcome.status()
                        + (outcome.reason().isEmpty() ? "" : " · " + outcome.reason()), warning);
                reads.result(outcome);
            });
        });
    }

    // Same main-thread admission and persistent replay guard, even if MQTT is down.
    void receiveBle(String json, java.util.function.Consumer<String> reply) {
        if (!isEnabled()) return;
        processor.handle(json, config().sharedSecret(), System.currentTimeMillis(), outcome -> {
            reply.accept(MqttProtocol.resultJson(outcome.id(), outcome.status(), outcome.reason()));
            app.appendEvent("BLE " + outcome.action(), outcome.status(),
                    !MqttCommandProcessor.STATUS_DISPATCHED.equals(outcome.status()));
            if (!outcome.test()) reads.result(outcome);
        });
    }

    void publishStateIfActive() { snapshot(null); }

    private void refreshWidget(Runnable done) {
        GalaxyWidgets host = app.widgets;
        if (!online() || !isEnabled() || host == null || !host.hasRefreshButton()) {
            done.run();
            return;
        }
        host.refresh((state, note) -> main.post(done));
    }

    private boolean snapshot(String requestId) {
        if (!online() || !isEnabled() || app.widgets == null || app.widgets.primary() == null) return false;
        app.widgets.flushDirtyReadings();
        Map<CarAction, BrandAdapter.Control> controls = app.widgets.resolve();
        VehicleStatus readings = app.widgets.read();
        String json = MqttStateBuilder.build(readings, controls, MqttStateBuilder.GALAXY_SLOTS,
                System.currentTimeMillis(), requestId);
        publish(MqttProtocol.TOPIC_STATE, json, true);
        return MqttReadback.confirmed(reads.action, controls);
    }

    private void publish(String topic, String payload, boolean retained) {
        Transport current = transport;
        if (current != null) current.publish(topic, payload, retained);
    }

    private void dispatchToRouter(String id, String action, CarAction carAction, ControlDirection direction,
                                  String label, Consumer<MqttCommandProcessor.DispatchResult> callback) {
        if (app.actions == null) {
            callback.accept(new MqttCommandProcessor.DispatchResult("blocked", "车控尚未就绪"));
            return;
        }
        app.actions.onMqttCommand(id, carAction, direction, label, result ->
                callback.accept(new MqttCommandProcessor.DispatchResult(result.state(), result.note())));
    }
}
