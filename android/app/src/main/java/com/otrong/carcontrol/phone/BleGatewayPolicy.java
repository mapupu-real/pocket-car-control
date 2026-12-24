package com.otrong.carcontrol.phone;

import java.util.Arrays;

/** Pure GATT acceptance policy shared by the Android gateway and JVM tests. */
final class BleGatewayPolicy {
    private static final byte[] ENABLE = {1, 0};
    private static final byte[] DISABLE = {0, 0};

    private BleGatewayPolicy() {}

    static boolean descriptorWrite(boolean ccc, boolean prepared, boolean response, int offset,
                                   byte[] value, boolean bonded) {
        if (!ccc || prepared || !response || offset != 0 || !bonded || value == null) return false;
        return Arrays.equals(value, ENABLE) || Arrays.equals(value, DISABLE);
    }

    static boolean enablesNotifications(byte[] value) {
        return Arrays.equals(value, ENABLE);
    }

    static boolean pipeWrite(boolean hasSession, boolean pipe, boolean prepared, boolean response,
                             int offset, boolean bonded) {
        return hasSession && pipe && !prepared && response && offset == 0 && bonded;
    }

    static boolean notifyTarget(boolean currentPeer, boolean bonded) {
        return currentPeer && bonded;
    }
}
