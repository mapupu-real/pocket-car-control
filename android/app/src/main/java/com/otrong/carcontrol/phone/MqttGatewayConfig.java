package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

/** Persists the MQTT gateway connection settings shown on the phone Settings screen. */
final class MqttGatewayConfig {
    private static final String KEY_ENABLED = "mqtt.enabled";
    private static final String KEY_HOST = "mqtt.host";
    private static final String KEY_PORT = "mqtt.port";
    private static final String KEY_USERNAME = "mqtt.username";
    private static final String KEY_PASSWORD = "mqtt.password";
    private static final String KEY_SECRET = "mqtt.secret";
    private static final String KEY_CLIENT_ID = "mqtt.clientId";

    record Values(boolean enabled, String host, int port, String username, String password, String sharedSecret) {
        Values withEnabled(boolean value) {
            return new Values(value, host, port, username, password, sharedSecret);
        }

        boolean complete() {
            return host != null && !host.trim().isEmpty()
                    && port >= 1 && port <= 65535
                    && username != null && !username.trim().isEmpty()
                    && password != null && !password.isEmpty()
                    && sharedSecret != null && !sharedSecret.isEmpty();
        }
    }

    private final SharedPreferences prefs;

    MqttGatewayConfig(SharedPreferences prefs) {
        this.prefs = prefs;
    }

    Values load() {
        return new Values(
                prefs.getBoolean(KEY_ENABLED, false),
                prefs.getString(KEY_HOST, ""),
                prefs.getInt(KEY_PORT, 1883),
                prefs.getString(KEY_USERNAME, ""),
                prefs.getString(KEY_PASSWORD, ""),
                prefs.getString(KEY_SECRET, ""));
    }

    void save(Values values) {
        prefs.edit()
                .putBoolean(KEY_ENABLED, values.enabled())
                .putString(KEY_HOST, values.host() == null ? "" : values.host().trim())
                .putInt(KEY_PORT, values.port())
                .putString(KEY_USERNAME, values.username() == null ? "" : values.username().trim())
                .putString(KEY_PASSWORD, values.password() == null ? "" : values.password())
                .putString(KEY_SECRET, values.sharedSecret() == null ? "" : values.sharedSecret())
                .apply();
    }

    /** Returns an empty string when the values may be saved, otherwise a user-facing reason. */
    static String validate(Values values) {
        if (values.port() < 1 || values.port() > 65535) return "端口必须在 1–65535 之间";
        if (!values.enabled()) return "";
        if (values.host() == null || values.host().trim().isEmpty()) return "请填写 NAS 地址";
        if (!values.complete()) {
            if (values.username() == null || values.username().trim().isEmpty()) return "请填写 MQTT 用户名";
            if (values.password() == null || values.password().isEmpty()) return "请填写 MQTT 密码";
            if (values.sharedSecret() == null || values.sharedSecret().isEmpty()) return "请填写共享密钥";
        }
        return "";
    }

    String clientId() {
        String existing = prefs.getString(KEY_CLIENT_ID, "");
        if (!existing.isEmpty()) return existing;
        String generated = "pocket_galaxy_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        prefs.edit().putString(KEY_CLIENT_ID, generated).apply();
        return generated;
    }
}
