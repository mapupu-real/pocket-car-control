package com.otrong.carcontrol.phone;

/** Briefly tracks a named advertisement before it may prompt a check of the existing key. */
final class KeyReconnectDiscovery {
    private static final long CONFIRM_AFTER_MS = 1_000L;
    private String address = "";
    private long firstSeenAt = -1;
    private long lastSeenAt = -1;

    static boolean matchesName(String saved, String advertised) {
        if (saved == null || advertised == null) return false;
        String cleanSaved = saved.trim();
        String cleanAdvertised = advertised.trim();
        if (cleanSaved.isEmpty() || cleanAdvertised.isEmpty()) return false;
        if (cleanSaved.equalsIgnoreCase(cleanAdvertised)) return true;
        return GalaxyKeyPeer.isGenericGeelyAutoName(cleanSaved)
                && GalaxyKeyPeer.isGenericGeelyAutoName(cleanAdvertised);
    }

    boolean observe(String seenAddress, int rssi, long sampleAt, long now) {
        if (seenAddress.isEmpty() || sampleAt <= 0 || sampleAt <= lastSeenAt || sampleAt > now
                || now - sampleAt > GalaxyProximityPolicy.SAMPLE_AGE_MS
                || rssi < GalaxyKeyWakePolicy.NORMAL_WAKE_DBM || rssi >= 0) return false;
        if (!address.equals(seenAddress) || lastSeenAt < 0
                || sampleAt - lastSeenAt > GalaxyProximityPolicy.SAMPLE_AGE_MS) {
            address = seenAddress;
            firstSeenAt = sampleAt;
        }
        lastSeenAt = sampleAt;
        return !candidate(now).isEmpty();
    }

    boolean observeGenericAuto(String seenAddress, int rssi, long sampleAt, long now) {
        if (rssi < GalaxyKeyWakePolicy.GENERIC_AUTO_WAKE_DBM || rssi >= 0) return false;
        return observe(seenAddress, rssi, sampleAt, now);
    }

    boolean tracksAddress(String seenAddress, long now) {
        return seenAddress != null && !seenAddress.isEmpty()
                && address.equalsIgnoreCase(seenAddress)
                && lastSeenAt >= 0 && lastSeenAt <= now
                && now - lastSeenAt <= GalaxyProximityPolicy.SAMPLE_AGE_MS;
    }

    String candidate(long now) {
        return lastSeenAt >= 0 && lastSeenAt <= now && now - lastSeenAt <= GalaxyProximityPolicy.SAMPLE_AGE_MS
                && lastSeenAt - firstSeenAt >= CONFIRM_AFTER_MS ? address : "";
    }

    void clear() {
        address = "";
        firstSeenAt = -1;
        lastSeenAt = -1;
    }
}
