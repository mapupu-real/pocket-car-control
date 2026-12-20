package com.otrong.carcontrol.phone;

final class SppRecovery {
    enum Decision { STOPPED, WAIT_PERMISSION, WAIT_BLUETOOTH, RESTART, HEALTHY }

    static Decision decide(boolean enabled, boolean permission, boolean bluetooth, boolean threadAlive) {
        return decide(enabled, permission, bluetooth, threadAlive, true);
    }

    static Decision decide(boolean enabled, boolean permission, boolean bluetooth,
                           boolean secureAlive, boolean compatAlive) {
        if (!enabled) return Decision.STOPPED;
        if (!permission) return Decision.WAIT_PERMISSION;
        if (!bluetooth) return Decision.WAIT_BLUETOOTH;
        return secureAlive && compatAlive ? Decision.HEALTHY : Decision.RESTART;
    }

    static boolean resumeService(boolean enabled, boolean running, boolean permission) {
        return enabled && !running && permission;
    }
}
