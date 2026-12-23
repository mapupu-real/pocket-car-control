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
        if (transport == value) transport = null;
    }

    void onDetached() {
        transport = null;
        if (isEnabled() && status != Status.RECONNECTING) {
            status = Status.RECONNECTING;
            statusDetail = "服务已停止";
            app.runOnMain(app::changed);
        }
    }

    void onConnecting(String detail) {
        status = Status.CONNECTING;
        statusDetail = detail == null ? "" : detail;
        app.runOnMain(app::changed);
    }

    void onConnected(boolean reconnect) {
        status = Status.CONNECTED;
        statusDetail = reconnect ? "已重连" : "";
        // Initial state snapshot once connected; later snapshots follow widget updates and TEST.
        publishStateIfActive();
        app.runOnMain(() -> {
            app.appendEvent("MQTT 网关已连接", subtitle(), false);
            app.changed();
        });
    }

    void onConnectionLost(String detail) {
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
        status = Status.DISABLED;
        statusDetail = "";
        app.runOnMain(app::changed);
    }

    /** Handles one incoming command from the MQTT thread; admission runs on the main thread. */
    void onMessage(String topic, byte[] payload) {
        if (!MqttProtocol.TOPIC_CMD.equals(topic) || !isEnabled()) return;
        String text = payload == null ? "" : new String(payload, StandardCharsets.UTF_8);
        app.runOnMain(() -> {
            if (!isEnabled()) return;
            processor.handle(text, config().sharedSecret(), System.currentTimeMillis(), outcome -> {
                publish(MqttProtocol.TOPIC_RESULT,
                        MqttProtocol.resultJson(outcome.id(), outcome.status(), outcome.reason()), false);
                boolean warning = MqttCommandProcessor.highRisk(outcome.action()) || !MqttCommandProcessor.STATUS_DISPATCHED.equals(outcome.status());
                String action = outcome.action().isEmpty() ? "" : " " + outcome.action();
                String id = outcome.id().isEmpty() ? "" : "（" + outcome.id() + "）";
                app.appendEvent((MqttCommandProcessor.highRisk(outcome.action()) ? "高风险 MQTT 指令" : "MQTT 指令") + action + id, outcome.status()
                        + (outcome.reason().isEmpty() ? "" : " · " + outcome.reason()), warning);
                if (outcome.test() && MqttCommandProcessor.STATUS_DISPATCHED.equals(outcome.status())) {
                    publishStateIfActive();
                }
            });
        });
    }

    /** Publishes the retained vehicle state on widget updates and after TEST. */
    void publishStateIfActive() {
        if (!isEnabled() || status != Status.CONNECTED) return;
        Map<CarAction, BrandAdapter.Control> controls = app.widgets == null ? Map.of() : app.widgets.resolve();
        VehicleStatus readings = app.widgets == null ? VehicleStatus.EMPTY : app.widgets.read();
        String json = MqttStateBuilder.build(readings, controls, MqttStateBuilder.GALAXY_SLOTS,
                System.currentTimeMillis());
        publish(MqttProtocol.TOPIC_STATE, json, true);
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
