package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanResult;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Minimal bridge to exported Geely / Galaxy digital-key components.
 * Passes freshly scanned vehicle {@link ScanResult} to {@code MiuiService} to wake the official BLE key link,
 * skipping non-exported services (such as {@code DigitalKeyBgService} in Galaxy 2.0+) and replaying
 * pending cold-start {@link ScanResult} payloads on {@link ServiceConnection#onNullBinding(ComponentName)}.
 */
final class GalaxyKeyBridge {
    record ServiceEndpoint(String packageName, String className, String action) {}

    record WakeAttempt(boolean started, GalaxyKeyWakePolicy.Result result, boolean deferredPending) {
        WakeAttempt(boolean started, GalaxyKeyWakePolicy.Result result) {
            this(started, result, false);
        }
    }

    @FunctionalInterface
    interface DeferredWakeListener {
        void onDeferredWakeResult(boolean started);
    }

    interface ConnectionCallbacks {
        void onConnected();
        void onNullBinding();
        void onDisconnected();
        void onBindingDied();
    }

    interface Platform {
        long elapsedRealtime();
        boolean isCallableExportedService(ServiceEndpoint endpoint);
        boolean bindService(ServiceEndpoint endpoint, ConnectionCallbacks callbacks);
        void unbindService(ConnectionCallbacks callbacks);
        GalaxyKeyWakePolicy.Result startExportedService(ServiceEndpoint endpoint, String carId, ScanResult scanResult);
    }

    static final String DK_BG_SERVICE_CLASS = "com.geely.snc.digitalkey.base.service.DigitalKeyBgService";
    static final String LEGACY_DK_BG_SERVICE_CLASS = "com.geely.digitalkey.service.DigitalKeyBgService";
    static final String MIUI_SERVICE_CLASS = "com.ecarx.blekey.thirdadapter.service.MiuiService";
    static final String LEGACY_MIUI_SERVICE_CLASS = "com.geely.digitalkey.service.MiuiService";

    static final String ACTION_DK_START = "com.zeekr.snc.service.action.DK_START";
    static final String LEGACY_ACTION_DK_START = "com.geely.digitalkey.service.ACTION_START";
    static final String ACTION_MIUI_GALAXY = "com.geely.geometry.miuiservice.action";
    static final String ACTION_MIUI_CONSUMER = "com.geely.consumer.miuiservice.action";
    static final String LEGACY_ACTION_MIUI_GALAXY = "com.geely.digitalkey.service.MiuiService.GALAXY";
    static final String LEGACY_ACTION_MIUI_CONSUMER = "com.geely.digitalkey.service.MiuiService.GEELY";

    static final long FORCE_REBIND_COOLDOWN_MS = 3_000L;
    static final long STALE_UNRESPONDED_BIND_MS = 3_000L;
    static final long PENDING_WAKE_TTL_MS = 15_000L;

    private static Context boundContext;
    private static final Coordinator SHARED = new Coordinator(new AndroidPlatform());

    private GalaxyKeyBridge() {}

    static String primaryMiuiActionForPackage(String packageName) {
        return BrandConfig.GEELY.packageName.equals(packageName) ? ACTION_MIUI_CONSUMER : ACTION_MIUI_GALAXY;
    }

    static String secondaryMiuiActionForPackage(String packageName) {
        return BrandConfig.GEELY.packageName.equals(packageName) ? ACTION_MIUI_GALAXY : ACTION_MIUI_CONSUMER;
    }

    static String legacyMiuiActionForPackage(String packageName) {
        return BrandConfig.GEELY.packageName.equals(packageName)
                ? LEGACY_ACTION_MIUI_CONSUMER : LEGACY_ACTION_MIUI_GALAXY;
    }

    static boolean isServiceCallable(String actualPkg, String expectedPkg,
                                     boolean exported, boolean enabled, boolean appEnabled,
                                     String requiredPermission, Predicate<String> permissionGranted) {
        if (actualPkg == null || expectedPkg == null || !expectedPkg.equals(actualPkg)) {
            return false;
        }
        if (!exported || !enabled || !appEnabled) {
            return false;
        }
        if (requiredPermission != null && !requiredPermission.isEmpty()) {
            return permissionGranted != null && permissionGranted.test(requiredPermission);
        }
        return true;
    }

    static boolean isCallableExportedService(Context context, ServiceEndpoint endpoint) {
        if (context == null || endpoint == null
                || endpoint.packageName() == null || endpoint.packageName().isEmpty()
                || endpoint.className() == null || endpoint.className().isEmpty()) {
            return false;
        }
        PackageManager pm = context.getPackageManager();
        if (pm == null) return false;
        ComponentName component = new ComponentName(endpoint.packageName(), endpoint.className());
        ServiceInfo service = null;
        try {
            Intent explicit = (endpoint.action() == null || endpoint.action().isEmpty())
                    ? new Intent().setComponent(component)
                    : new Intent(endpoint.action()).setComponent(component);
            ResolveInfo resolved = pm.resolveService(explicit, 0);
            if (resolved != null) {
                service = resolved.serviceInfo;
            }
            if (service == null) {
                service = pm.getServiceInfo(component, 0);
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
        if (service == null) return false;
        boolean appEnabled = service.applicationInfo == null || service.applicationInfo.enabled;
        return isServiceCallable(
                service.packageName,
                endpoint.packageName(),
                service.exported,
                service.enabled,
                appEnabled,
                service.permission,
                perm -> context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED);
    }

    static List<ServiceEndpoint> candidateMiuiEndpoints(String pkg) {
        return List.of(
                new ServiceEndpoint(pkg, MIUI_SERVICE_CLASS, primaryMiuiActionForPackage(pkg)),
                new ServiceEndpoint(pkg, MIUI_SERVICE_CLASS, secondaryMiuiActionForPackage(pkg)),
                new ServiceEndpoint(pkg, LEGACY_MIUI_SERVICE_CLASS, legacyMiuiActionForPackage(pkg)));
    }

    static List<ServiceEndpoint> candidateDkEndpoints(String pkg) {
        return List.of(
                new ServiceEndpoint(pkg, DK_BG_SERVICE_CLASS, ACTION_DK_START),
                new ServiceEndpoint(pkg, LEGACY_DK_BG_SERVICE_CLASS, LEGACY_ACTION_DK_START));
    }

    static boolean officialAppAvailable(Context context, String packageName) {
        try {
            var info = context.getPackageManager().getApplicationInfo(packageName, 0);
            return info.enabled && (info.flags & ApplicationInfo.FLAG_SUSPENDED) == 0;
        } catch (PackageManager.NameNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    static synchronized void unbindKeepAlive(Context context) {
        if (context != null) {
            Context appCtx = context.getApplicationContext();
            if (boundContext == null) boundContext = appCtx != null ? appCtx : context;
        }
        SHARED.unbindAll();
        boundContext = null;
    }

    static WakeAttempt wakeOfficialService(Context context, ScanResult scanResult) {
        return wakeOfficialService(context, BrandConfig.GALAXY.packageName, null, scanResult, null);
    }

    static WakeAttempt wakeOfficialService(Context context, String preferredCarId, ScanResult scanResult) {
        return wakeOfficialService(context, BrandConfig.GALAXY.packageName, preferredCarId, scanResult, null);
    }

    static WakeAttempt wakeOfficialService(Context context, String packageName,
                                           String preferredCarId, ScanResult scanResult) {
        return wakeOfficialService(context, packageName, preferredCarId, scanResult, null);
    }

    static synchronized WakeAttempt wakeOfficialService(Context context, String packageName,
                                                        String preferredCarId, ScanResult scanResult,
                                                        DeferredWakeListener deferredListener) {
        if (context == null) {
            return new WakeAttempt(false, GalaxyKeyWakePolicy.Result.UNAVAILABLE, false);
        }
        Context appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        boundContext = appContext;
        String pkg = (packageName == null || packageName.isEmpty()) ? BrandConfig.GALAXY.packageName : packageName;
        return SHARED.wake(pkg, preferredCarId, scanResult, deferredListener);
    }

    private static final class AndroidPlatform implements Platform {
        private final Map<ConnectionCallbacks, ServiceConnection> androidConnections = new LinkedHashMap<>();

        @Override public long elapsedRealtime() {
            return SystemClock.elapsedRealtime();
        }

        @Override public boolean isCallableExportedService(ServiceEndpoint endpoint) {
            return GalaxyKeyBridge.isCallableExportedService(boundContext, endpoint);
        }

        @Override public boolean bindService(ServiceEndpoint endpoint, ConnectionCallbacks callbacks) {
            Context target = boundContext;
            if (target == null || endpoint == null) return false;
            ServiceConnection conn = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName name, IBinder service) {
                    callbacks.onConnected();
                }

                @Override public void onNullBinding(ComponentName name) {
                    // MiuiService.onBind() returns null by design; keeping the binding raises process importance
                    // and signals that the official packed Application has finished cold-start initialization.
                    callbacks.onNullBinding();
                }

                @Override public void onServiceDisconnected(ComponentName name) {
                    callbacks.onDisconnected();
                }

                @Override public void onBindingDied(ComponentName name) {
                    callbacks.onBindingDied();
                }
            };
            synchronized (androidConnections) {
                androidConnections.put(callbacks, conn);
            }
            Intent intent = new Intent(endpoint.action())
                    .setComponent(new ComponentName(endpoint.packageName(), endpoint.className()));
            try {
                boolean accepted = target.bindService(
                        intent, conn, Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT);
                if (!accepted) {
                    unbindService(callbacks);
                }
                return accepted;
            } catch (SecurityException | IllegalStateException | IllegalArgumentException denied) {
                unbindService(callbacks);
                return false;
            }
        }

        @Override public void unbindService(ConnectionCallbacks callbacks) {
            ServiceConnection conn;
            synchronized (androidConnections) {
                conn = androidConnections.remove(callbacks);
            }
            Context target = boundContext;
            if (conn == null || target == null) return;
            try {
                target.unbindService(conn);
            } catch (IllegalArgumentException | IllegalStateException ignored) {
                // Already unbound by the system.
            }
        }

        @Override public GalaxyKeyWakePolicy.Result startExportedService(ServiceEndpoint endpoint,
                                                                         String carId,
                                                                         ScanResult scanResult) {
            Context target = boundContext;
            if (target == null || endpoint == null) return GalaxyKeyWakePolicy.Result.UNAVAILABLE;
            return MiuiKeyService.startVerifiedExported(
                    target,
                    new ComponentName(endpoint.packageName(), endpoint.className()),
                    endpoint.action(),
                    carId,
                    scanResult);
        }
    }

    /**
     * Pure Java wake/keep-alive state machine decoupled from Android framework stubs for deterministic unit testing.
     */
    static final class Coordinator {
        private record PendingWake(List<ServiceEndpoint> endpoints, String carId, ScanResult scanResult,
                                   long queuedAtMs, DeferredWakeListener listener) {}

        private final Platform platform;
        private final Map<String, BindingSlot> miuiBindings = new LinkedHashMap<>();
        private final Map<String, BindingSlot> dkBindings = new LinkedHashMap<>();
        private final Map<String, PendingWake> pendingWakes = new LinkedHashMap<>();
        private final Map<String, Long> lastForceRebindAtMs = new LinkedHashMap<>();

        Coordinator(Platform platform) {
            this.platform = platform;
        }

        synchronized WakeAttempt wake(String pkg, String preferredCarId,
                                      ScanResult scanResult, DeferredWakeListener listener) {
            if (pkg == null || pkg.isEmpty()) {
                return new WakeAttempt(false, GalaxyKeyWakePolicy.Result.UNAVAILABLE, false);
            }
            List<ServiceEndpoint> miuiCandidates = resolveExported(candidateMiuiEndpoints(pkg));
            ServiceEndpoint dkEndpoint = firstExported(candidateDkEndpoints(pkg));
            if (miuiCandidates.isEmpty()) {
                pendingWakes.remove(pkg);
                return new WakeAttempt(false, GalaxyKeyWakePolicy.Result.UNAVAILABLE, false);
            }

            long now = platform.elapsedRealtime();
            BindingSlot existingMiui = miuiBindings.get(pkg);
            if (existingMiui != null && !existingMiui.responded
                    && now >= existingMiui.requestedAtMs
                    && now - existingMiui.requestedAtMs >= STALE_UNRESPONDED_BIND_MS) {
                // Previous bindService never received onNullBinding/onConnected (e.g. silent ROM AutoStart drop).
                unbindPackageInternal(pkg, false);
                existingMiui = null;
            }
            boolean hadExistingMiuiBinding = existingMiui != null;

            ensureBindings(pkg, miuiCandidates.get(0), dkEndpoint, now);
            String carId = MiuiKeyService.resolveCarId(preferredCarId, scanResult);
            GalaxyKeyWakePolicy.Result direct = dispatchStart(miuiCandidates, carId, scanResult);
            if (direct == GalaxyKeyWakePolicy.Result.STARTED) {
                pendingWakes.remove(pkg);
                return new WakeAttempt(true, GalaxyKeyWakePolicy.Result.STARTED, false);
            }

            if (hadExistingMiuiBinding && canForceRebind(pkg, now)) {
                lastForceRebindAtMs.put(pkg, now);
                unbindPackageInternal(pkg, false);
                ensureBindings(pkg, miuiCandidates.get(0), dkEndpoint, now);
                direct = dispatchStart(miuiCandidates, carId, scanResult);
                if (direct == GalaxyKeyWakePolicy.Result.STARTED) {
                    pendingWakes.remove(pkg);
                    return new WakeAttempt(true, GalaxyKeyWakePolicy.Result.STARTED, false);
                }
            }

            BindingSlot currentMiui = miuiBindings.get(pkg);
            if (currentMiui != null && !currentMiui.responded) {
                pendingWakes.put(pkg, new PendingWake(miuiCandidates, carId, scanResult, now, listener));
                return new WakeAttempt(false, GalaxyKeyWakePolicy.Result.BLOCKED, true);
            }

            pendingWakes.remove(pkg);
            return new WakeAttempt(false, GalaxyKeyWakePolicy.Result.BLOCKED, false);
        }

        synchronized void unbindAll() {
            pendingWakes.clear();
            List<BindingSlot> active = new ArrayList<>(miuiBindings.size() + dkBindings.size());
            active.addAll(miuiBindings.values());
            active.addAll(dkBindings.values());
            miuiBindings.clear();
            dkBindings.clear();
            for (BindingSlot slot : active) {
                slot.unbound = true;
                platform.unbindService(slot);
            }
        }

        synchronized boolean hasActiveMiuiBinding(String pkg) {
            return miuiBindings.containsKey(pkg);
        }

        synchronized boolean hasActiveDkBinding(String pkg) {
            return dkBindings.containsKey(pkg);
        }

        private List<ServiceEndpoint> resolveExported(List<ServiceEndpoint> candidates) {
            List<ServiceEndpoint> resolved = new ArrayList<>(candidates.size());
            for (ServiceEndpoint candidate : candidates) {
                if (platform.isCallableExportedService(candidate)) {
                    resolved.add(candidate);
                }
            }
            return resolved;
        }

        private ServiceEndpoint firstExported(List<ServiceEndpoint> candidates) {
            for (ServiceEndpoint candidate : candidates) {
                if (platform.isCallableExportedService(candidate)) {
                    return candidate;
                }
            }
            return null;
        }

        private void ensureBindings(String pkg, ServiceEndpoint miuiEndpoint, ServiceEndpoint dkEndpoint, long now) {
            if (miuiEndpoint != null && !miuiBindings.containsKey(pkg)) {
                BindingSlot slot = new BindingSlot(pkg, true, now);
                miuiBindings.put(pkg, slot);
                boolean accepted = platform.bindService(miuiEndpoint, slot);
                if (!accepted && miuiBindings.get(pkg) == slot) {
                    miuiBindings.remove(pkg);
                    slot.unbound = true;
                }
            }
            if (dkEndpoint != null && !dkBindings.containsKey(pkg)) {
                BindingSlot slot = new BindingSlot(pkg, false, now);
                dkBindings.put(pkg, slot);
                boolean accepted = platform.bindService(dkEndpoint, slot);
                if (!accepted && dkBindings.get(pkg) == slot) {
                    dkBindings.remove(pkg);
                    slot.unbound = true;
                }
            }
        }

        private GalaxyKeyWakePolicy.Result dispatchStart(List<ServiceEndpoint> endpoints,
                                                         String carId, ScanResult scanResult) {
            for (ServiceEndpoint endpoint : endpoints) {
                GalaxyKeyWakePolicy.Result res = platform.startExportedService(endpoint, carId, scanResult);
                if (res == GalaxyKeyWakePolicy.Result.STARTED) {
                    return GalaxyKeyWakePolicy.Result.STARTED;
                }
            }
            return GalaxyKeyWakePolicy.Result.BLOCKED;
        }

        private boolean canForceRebind(String pkg, long now) {
            Long last = lastForceRebindAtMs.get(pkg);
            return last == null || now < last || now - last >= FORCE_REBIND_COOLDOWN_MS;
        }

        private PendingWake unbindPackageInternal(String pkg, boolean keepPendingWake) {
            PendingWake pending = keepPendingWake ? null : pendingWakes.remove(pkg);
            BindingSlot miui = miuiBindings.remove(pkg);
            BindingSlot dk = dkBindings.remove(pkg);
            if (miui != null) {
                miui.unbound = true;
                platform.unbindService(miui);
            }
            if (dk != null) {
                dk.unbound = true;
                platform.unbindService(dk);
            }
            return pending;
        }

        private void handleSlotReady(BindingSlot slot) {
            PendingWake pending;
            long now;
            synchronized (this) {
                Map<String, BindingSlot> table = slot.miuiEntry ? miuiBindings : dkBindings;
                if (slot.unbound || table.get(slot.pkg) != slot) return;
                slot.responded = true;
                if (!slot.miuiEntry) return;
                pending = pendingWakes.remove(slot.pkg);
                now = platform.elapsedRealtime();
            }
            if (pending == null) return;
            boolean fresh = now < pending.queuedAtMs || now - pending.queuedAtMs <= PENDING_WAKE_TTL_MS;
            boolean started = false;
            if (fresh) {
                synchronized (this) {
                    started = dispatchStart(pending.endpoints(), pending.carId(), pending.scanResult())
                            == GalaxyKeyWakePolicy.Result.STARTED;
                }
            }
            if (pending.listener() != null) {
                pending.listener().onDeferredWakeResult(started);
            }
        }

        private void handleSlotLost(BindingSlot slot, boolean dropBoth) {
            PendingWake pending = null;
            synchronized (this) {
                Map<String, BindingSlot> table = slot.miuiEntry ? miuiBindings : dkBindings;
                if (slot.unbound || table.get(slot.pkg) != slot) return;
                if (dropBoth) {
                    pending = unbindPackageInternal(slot.pkg, false);
                } else {
                    table.remove(slot.pkg);
                    slot.unbound = true;
                    platform.unbindService(slot);
                    if (slot.miuiEntry) {
                        pending = pendingWakes.remove(slot.pkg);
                    }
                }
            }
            if (pending != null && pending.listener() != null) {
                pending.listener().onDeferredWakeResult(false);
            }
        }

        private final class BindingSlot implements ConnectionCallbacks {
            final String pkg;
            final boolean miuiEntry;
            final long requestedAtMs;
            boolean responded;
            boolean unbound;

            BindingSlot(String pkg, boolean miuiEntry, long requestedAtMs) {
                this.pkg = pkg;
                this.miuiEntry = miuiEntry;
                this.requestedAtMs = requestedAtMs;
            }

            @Override public void onConnected() {
                handleSlotReady(this);
            }

            @Override public void onNullBinding() {
                handleSlotReady(this);
            }

            @Override public void onDisconnected() {
                handleSlotLost(this, false);
            }

            @Override public void onBindingDied() {
                handleSlotLost(this, true);
            }
        }
    }
}
