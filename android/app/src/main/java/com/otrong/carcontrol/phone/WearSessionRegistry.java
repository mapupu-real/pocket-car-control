package com.otrong.carcontrol.phone;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Owns per-session wear transport state (theme day/night, Vela versioned hello,
 * Vela / BlueOS Lite classification) so {@link GarageApp} does not store raw transport maps.
 */
final class WearSessionRegistry {
    enum LiteTransition {
        NONE,
        MARK_LITE,
        CLEAR_LITE
    }

    record StatusLiteDecision(boolean isLiteSession, LiteTransition transition) {}

    private final Map<WearTransport.Session, Boolean> nodeThemeDay = new LinkedHashMap<>();
    private final Set<WearTransport.Session> velaVersionedHelloSessions = new HashSet<>();
    private final Set<WearTransport.Session> liteSessions = new HashSet<>();

    void recordHello(WearTransport.Session session, String bandApp, boolean lite) {
        if (session == null) return;
        ModuleRegistry.Wear transport = session.transport();
        if (transport == ModuleRegistry.Wear.VELA) {
            if (lite) {
                liteSessions.add(session);
            } else if (bandApp != null && !bandApp.isEmpty()) {
                velaVersionedHelloSessions.add(session);
            }
            return;
        }
        if (transport == ModuleRegistry.Wear.BLUEOS_BLE) {
            if (lite) {
                liteSessions.add(session);
            } else {
                liteSessions.remove(session);
            }
        }
    }

    StatusLiteDecision resolveStatusLiteMode(WearTransport.Session session, boolean hasThemeSync) {
        if (session == null || session.transport() != ModuleRegistry.Wear.VELA) {
            return new StatusLiteDecision(false, LiteTransition.NONE);
        }
        boolean isLite = liteSessions.contains(session)
                || (!hasThemeSync && velaVersionedHelloSessions.contains(session));
        if (isLite) {
            liteSessions.add(session);
            return new StatusLiteDecision(true, LiteTransition.MARK_LITE);
        }
        if (hasThemeSync) {
            liteSessions.remove(session);
            return new StatusLiteDecision(false, LiteTransition.CLEAR_LITE);
        }
        return new StatusLiteDecision(false, LiteTransition.NONE);
    }

    void recordThemeDay(WearTransport.Session session, Boolean themeDay) {
        if (session == null || themeDay == null) return;
        nodeThemeDay.put(session, themeDay);
    }

    Boolean themeDayFor(WearTransport.Session session) {
        return session == null ? null : nodeThemeDay.get(session);
    }

    boolean isLiteSession(WearTransport.Session session) {
        return session != null && liteSessions.contains(session);
    }

    boolean hasVersionedHello(WearTransport.Session session) {
        return session != null && velaVersionedHelloSessions.contains(session);
    }

    void onDisconnected(WearTransport.Session session) {
        if (session == null) return;
        nodeThemeDay.remove(session);
        velaVersionedHelloSessions.remove(session);
        liteSessions.remove(session);
    }

    void clear() {
        nodeThemeDay.clear();
        velaVersionedHelloSessions.clear();
        liteSessions.clear();
    }

    int trackedSessionCount() {
        Set<WearTransport.Session> all = new HashSet<>(nodeThemeDay.keySet());
        all.addAll(velaVersionedHelloSessions);
        all.addAll(liteSessions);
        return all.size();
    }
}
