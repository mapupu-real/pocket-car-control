package com.otrong.carcontrol.phone;

import org.json.JSONArray;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bounded in-memory replay cache keyed by both command id and nonce.
 * Serialization lets the gateway keep rejecting within the timestamp window after a process restart.
 */
final class MqttReplayGuard {
    static final long TTL_MS = 10 * 60_000L;
    static final int LIMIT = 512;

    private final Map<String, Long> seen = new LinkedHashMap<>();
    private Runnable onChange;

    MqttReplayGuard() {}

    void setOnChange(Runnable onChange) {
        this.onChange = onChange;
    }

    boolean accept(String id, String nonce, long nowMs) {
        purge(nowMs);
        String idKey = "id:" + id;
        String nonceKey = "nonce:" + nonce;
        if (seen.containsKey(idKey) || seen.containsKey(nonceKey)) return false;
        long expiresAt = nowMs + TTL_MS;
        seen.put(idKey, expiresAt);
        seen.put(nonceKey, expiresAt);
        while (seen.size() > LIMIT) {
            Iterator<String> iterator = seen.keySet().iterator();
            if (!iterator.hasNext()) break;
            iterator.next();
            iterator.remove();
        }
        if (onChange != null) onChange.run();
        return true;
    }

    private void purge(long nowMs) {
        seen.entrySet().removeIf(entry -> entry.getValue() <= nowMs);
    }

    String serialize(long nowMs) {
        purge(nowMs);
        JSONArray entries = new JSONArray();
        try {
            for (Map.Entry<String, Long> entry : seen.entrySet()) {
                entries.put(new JSONArray().put(entry.getKey()).put(entry.getValue()));
            }
        } catch (Exception ignored) {
            return "[]";
        }
        return entries.toString();
    }

    void restore(String serialized, long nowMs) {
        seen.clear();
        if (serialized == null || serialized.isEmpty()) return;
        try {
            JSONArray entries = new JSONArray(serialized);
            for (int i = 0; i < entries.length(); i++) {
                JSONArray item = entries.getJSONArray(i);
                String key = item.getString(0);
                long expiresAt = item.getLong(1);
                if (expiresAt > nowMs) seen.put(key, expiresAt);
            }
        } catch (Exception ignored) {
            seen.clear();
        }
    }

    int size() {
        return seen.size();
    }
}
