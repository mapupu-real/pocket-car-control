package com.otrong.carcontrol.phone;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pure Java wire contract and verification for the signed MQTT command entry.
 * Keep this class free of Android imports so it can be unit tested on the JVM.
 */
final class MqttProtocol {
    static final String TOPIC_CMD = "galaxy_e5/cmd";
    static final String TOPIC_RESULT = "galaxy_e5/result";
    static final String TOPIC_STATE = "galaxy_e5/state";
    static final String TOPIC_AVAILABILITY = "galaxy_e5/availability";
    static final String AVAILABILITY_ONLINE = "online";
    static final String AVAILABILITY_OFFLINE = "offline";

    static final long MAX_CLOCK_SKEW_MS = 30_000L;
    static final Set<String> ALLOWED_ACTIONS = Set.of("TEST", "CLIMATE", "FIND", "LOCK", "WINDOW_CLOSE", "UNLOCK", "TRUNK", "WINDOW_VENT", "HEAT_ON", "HEAT_OFF");
    /** Known control vocabulary that this gateway deliberately does not expose in v1. */
    static final Set<String> NOT_OPEN_ACTIONS = Set.of("WINDOW_OPEN");

    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Pattern ACTION = Pattern.compile("[A-Z][A-Z_]{0,31}");

    private MqttProtocol() {}

    record Verification(boolean accepted, String id, String action, String nonce, long timestampMs, String reason) {
        static Verification reject(String id, String reason) {
            return new Verification(false, id == null ? "" : id, "", "", 0L, reason);
        }
    }

    /** Canonical signing input: id + "\n" + action + "\n" + timestamp + "\n" + nonce (UTF-8). */
    static String canonical(String id, String action, String timestampText, String nonce) {
        return id + "\n" + action + "\n" + timestampText + "\n" + nonce;
    }

    static String hmacHex(String sharedSecret, String canonical) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(sharedSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) hex.append(String.format("%02x", value & 0xff));
            return hex.toString();
        } catch (Exception unavailable) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", unavailable);
        }
    }

    static String sign(String sharedSecret, String id, String action, String timestamp, String nonce) {
        return hmacHex(sharedSecret, canonical(id, action, timestamp, nonce));
    }

    private static boolean constantTimeEquals(String expectedHex, String providedHex) {
        byte[] left = expectedHex.getBytes(StandardCharsets.US_ASCII);
        byte[] right = providedHex.getBytes(StandardCharsets.US_ASCII);
        int diff = left.length ^ right.length;
        int length = Math.min(left.length, right.length);
        for (int i = 0; i < length; i++) diff |= left[i] ^ right[i];
        return diff == 0;
    }

    /**
     * Verifies structure, HMAC signature, clock window and action whitelist.
     * Replay protection (id/nonce) and the master switch are enforced by {@link MqttCommandProcessor}.
     */
    static Verification verifyCommand(String payload, String sharedSecret, long nowMs) {
        if (payload == null || payload.trim().isEmpty()) return Verification.reject("", "指令为空");
        JSONObject json;
        try {
            json = new JSONObject(payload);
        } catch (Exception invalid) {
            return Verification.reject("", "JSON 解析失败");
        }
        String id = stringField(json, "id");
        String action = stringField(json, "action");
        String nonce = stringField(json, "nonce");
        String hmac = stringField(json, "hmac");
        String timestampText = timestampText(json);
        if (id.isEmpty()) return Verification.reject("", "缺少字段: id");
        if (action.isEmpty()) return Verification.reject(id, "缺少字段: action");
        if (timestampText.isEmpty()) return Verification.reject(id, "缺少字段: timestamp");
        if (nonce.isEmpty()) return Verification.reject(id, "缺少字段: nonce");
        if (hmac.isEmpty()) return Verification.reject(id, "缺少字段: hmac");
        if (!TOKEN.matcher(id).matches() || !TOKEN.matcher(nonce).matches()) {
            return Verification.reject(id, "id 或 nonce 格式无效");
        }
        if (!ACTION.matcher(action).matches()) return Verification.reject(id, "动作格式无效");
        if (sharedSecret == null || sharedSecret.isEmpty()) return Verification.reject(id, "未配置共享密钥");

        String expected = hmacHex(sharedSecret, canonical(id, action, timestampText, nonce));
        if (!constantTimeEquals(expected, hmac.trim().toLowerCase(java.util.Locale.ROOT))) {
            return Verification.reject(id, "签名校验失败");
        }

        long timestampMs = parseTimestampMs(timestampText);
        if (timestampMs <= 0L) return Verification.reject(id, "timestamp 格式无效");
        if (Math.abs(nowMs - timestampMs) > MAX_CLOCK_SKEW_MS) {
            return Verification.reject(id, "timestamp 与手机时间相差超过 30 秒");
        }
        if (NOT_OPEN_ACTIONS.contains(action)) {
            return Verification.reject(id, "动作未开放: " + action);
        }
        if (!ALLOWED_ACTIONS.contains(action)) {
            return Verification.reject(id, "未知动作: " + action);
        }
        return new Verification(true, id, action, nonce, timestampMs, "");
    }

    private static String stringField(JSONObject json, String key) {
        Object raw = json.opt(key);
        if (raw instanceof String text) return text.trim();
        return "";
    }

    private static String timestampText(JSONObject json) {
        Object raw = json.opt("timestamp");
        if (raw instanceof String text) return text.trim();
        if (raw instanceof Integer || raw instanceof Long || raw instanceof Short || raw instanceof Byte
                || raw instanceof java.math.BigInteger) {
            return raw.toString();
        }
        return "";
    }

    /** Accepts Unix epoch milliseconds (13 digits) or seconds (10 digits, converted to ms). */
    static long parseTimestampMs(String text) {
        if (text == null) return -1L;
        String value = text.trim();
        if (!value.matches("\\d{10}|\\d{13}")) return -1L;
        try {
            long parsed = Long.parseLong(value);
            return value.length() == 10 ? parsed * 1000L : parsed;
        } catch (NumberFormatException invalid) {
            return -1L;
        }
    }

    static String resultJson(String id, String status, String reason) {
        try {
            return new JSONObject()
                    .put("id", id == null ? "" : id)
                    .put("status", status == null ? "" : status)
                    .put("reason", reason == null ? "" : reason)
                    .toString();
        } catch (Exception ignored) {
            return "{\"id\":\"\",\"status\":\"rejected\",\"reason\":\"result encode failed\"}";
        }
    }
}
