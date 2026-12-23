package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanResult;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal bridge to exported Geely / Galaxy digital-key components.
 * Passes freshly scanned vehicle {@link ScanResult} to {@code MiuiService} to wake the official BLE key link.
 */
final class GalaxyKeyBridge {
    record WakeAttempt(boolean started, GalaxyKeyWakePolicy.Result result) {}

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

    private static final long FORCE_REBIND_COOLDOWN_MS = 3_000L;

    private static final Map<String, ServiceConnection> dkBindings = new LinkedHashMap<>();
    private static final Map<String, ServiceConnection> miuiBindings = new LinkedHashMap<>();
    private static final Map<String, Long> lastForceRebindAtMs = new LinkedHashMap<>();
    private static Context boundContext;

    private GalaxyKeyBridge() {}

    static String primaryMiuiActionForPackage(String packageName) {
        return BrandConfig.GEELY.packageName.equals(packageName) ? ACTION_MIUI_CONSUMER : ACTION_MIUI_GALAXY;
    }

    static String secondaryMiuiActionForPackage(String packageName) {
        return BrandConfig.GEELY.packageName.equals(packageName) ? ACTION_MIUI_GALAXY : ACTION_MIUI_CONSUMER;
    }

    private static ServiceConnection createConnection(String expectedPkg, boolean miuiEntry) {
        return new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {}

            @Override public void onNullBinding(ComponentName name) {
                // MiuiService.onBind() returns null by design; keeping the binding raises process importance.
            }

            @Override public void onServiceDisconnected(ComponentName name) {
                String pkg = name != null ? name.getPackageName() : expectedPkg;
                synchronized (GalaxyKeyBridge.class) {
                    if (miuiEntry) miuiBindings.remove(pkg);
                    else dkBindings.remove(pkg);
                }
            }

            @Override public void onBindingDied(ComponentName name) {
                String pkg = name != null ? name.getPackageName() : expectedPkg;
                unbindPackage(boundContext, pkg);
            }
        };
    }

    private static synchronized GalaxyKeyWakePolicy.Result bindKeepAlivePackage(
            Context context, String pkg, boolean forceRebind) {
        if (context == null || pkg == null || pkg.isEmpty()) return GalaxyKeyWakePolicy.Result.UNAVAILABLE;
        Context appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        if (forceRebind) {
            unbindPackage(appContext, pkg);
        }
        boolean anyBound = miuiBindings.containsKey(pkg) || dkBindings.containsKey(pkg);
        boolean anyResolved = anyBound;

        if (!miuiBindings.containsKey(pkg)) {
            Intent miuiIntent = resolveServiceIntent(appContext, pkg,
                    MIUI_SERVICE_CLASS, primaryMiuiActionForPackage(pkg),
                    LEGACY_MIUI_SERVICE_CLASS, LEGACY_ACTION_MIUI_GALAXY);
            if (miuiIntent != null) {
                anyResolved = true;
                ServiceConnection conn = createConnection(pkg, true);
                try {
                    boolean accepted = appContext.bindService(
                            miuiIntent, conn, Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT);
                    if (accepted) {
                        miuiBindings.put(pkg, conn);
                        boundContext = appContext;
                        anyBound = true;
                    } else {
                        safeUnbind(appContext, conn);
                    }
                } catch (SecurityException | IllegalStateException | IllegalArgumentException ignored) {
                    safeUnbind(appContext, conn);
                }
            }
        }

        if (!dkBindings.containsKey(pkg)) {
            Intent dkIntent = resolveServiceIntent(appContext, pkg,
                    DK_BG_SERVICE_CLASS, ACTION_DK_START,
                    LEGACY_DK_BG_SERVICE_CLASS, LEGACY_ACTION_DK_START);
            if (dkIntent != null) {
                anyResolved = true;
                ServiceConnection conn = createConnection(pkg, false);
                try {
                    boolean accepted = appContext.bindService(
                            dkIntent, conn, Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT);
                    if (accepted) {
                        dkBindings.put(pkg, conn);
                        boundContext = appContext;
                        anyBound = true;
                    } else {
                        safeUnbind(appContext, conn);
                    }
                } catch (SecurityException | IllegalStateException | IllegalArgumentException ignored) {
                    safeUnbind(appContext, conn);
                }
            }
        }

        if (anyBound) return GalaxyKeyWakePolicy.Result.STARTED;
        return anyResolved ? GalaxyKeyWakePolicy.Result.BLOCKED : GalaxyKeyWakePolicy.Result.UNAVAILABLE;
    }

    private static Intent resolveServiceIntent(Context context, String pkg,
                                               String primaryClass, String primaryAction,
                                               String legacyClass, String legacyAction) {
        PackageManager pm = context.getPackageManager();
        Intent primary = new Intent(primaryAction).setComponent(new ComponentName(pkg, primaryClass));
        if (pm.resolveService(primary, 0) != null) return primary;
        Intent legacy = new Intent(legacyAction).setComponent(new ComponentName(pkg, legacyClass));
        if (pm.resolveService(legacy, 0) != null) return legacy;
        return null;
    }

    private static synchronized void unbindPackage(Context context, String pkg) {
        Context target = boundContext != null ? boundContext
                : (context == null ? null : (context.getApplicationContext() != null ? context.getApplicationContext() : context));
        ServiceConnection miui = miuiBindings.remove(pkg);
        ServiceConnection dk = dkBindings.remove(pkg);
        if (target != null) {
            if (miui != null) safeUnbind(target, miui);
            if (dk != null) safeUnbind(target, dk);
        }
        if (miuiBindings.isEmpty() && dkBindings.isEmpty()) {
            boundContext = null;
        }
    }

    static synchronized void unbindKeepAlive(Context context) {
        Context target = boundContext != null ? boundContext
                : (context == null ? null : (context.getApplicationContext() != null ? context.getApplicationContext() : context));
        List<ServiceConnection> active = new ArrayList<>(miuiBindings.size() + dkBindings.size());
        active.addAll(miuiBindings.values());
        active.addAll(dkBindings.values());
        miuiBindings.clear();
        dkBindings.clear();
        boundContext = null;
        if (target == null) return;
        for (ServiceConnection conn : active) {
            safeUnbind(target, conn);
        }
    }

    private static void safeUnbind(Context target, ServiceConnection conn) {
        try {
            target.unbindService(conn);
        } catch (IllegalArgumentException | IllegalStateException ignored) {
            // Already unbound by the system.
        }
    }

    static boolean officialAppAvailable(Context context, String packageName) {
        try {
            var info = context.getPackageManager().getApplicationInfo(packageName, 0);
            return info.enabled && (info.flags & ApplicationInfo.FLAG_SUSPENDED) == 0;
        } catch (PackageManager.NameNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    static WakeAttempt wakeOfficialService(Context context, ScanResult scanResult) {
        return wakeOfficialService(context, BrandConfig.GALAXY.packageName, null, scanResult);
    }

    static WakeAttempt wakeOfficialService(Context context, String preferredCarId, ScanResult scanResult) {
        return wakeOfficialService(context, BrandConfig.GALAXY.packageName, preferredCarId, scanResult);
    }

    static WakeAttempt wakeOfficialService(Context context, String packageName,
                                           String preferredCarId, ScanResult scanResult) {
        String pkg = (packageName == null || packageName.isEmpty()) ? BrandConfig.GALAXY.packageName : packageName;
        var binding = bindKeepAlivePackage(context, pkg, false);
        var result = dispatchMiuiWake(context, pkg, preferredCarId, scanResult);
        if (result != GalaxyKeyWakePolicy.Result.STARTED && maybeForceRebind(context, pkg)) {
            result = dispatchMiuiWake(context, pkg, preferredCarId, scanResult);
        }
        return new WakeAttempt(result == GalaxyKeyWakePolicy.Result.STARTED,
                result == GalaxyKeyWakePolicy.Result.STARTED
                        ? GalaxyKeyWakePolicy.Result.STARTED
                        : (binding == GalaxyKeyWakePolicy.Result.STARTED ? result : binding));
    }

    private static GalaxyKeyWakePolicy.Result dispatchMiuiWake(Context context, String pkg,
                                                               String preferredCarId, ScanResult scanResult) {
        ComponentName realMiui = new ComponentName(pkg, MIUI_SERVICE_CLASS);
        var result = MiuiKeyService.start(context, realMiui, primaryMiuiActionForPackage(pkg), preferredCarId, scanResult);
        if (result == GalaxyKeyWakePolicy.Result.STARTED) return result;

        var secondary = MiuiKeyService.start(context, realMiui, secondaryMiuiActionForPackage(pkg), preferredCarId, scanResult);
        if (secondary == GalaxyKeyWakePolicy.Result.STARTED) return secondary;

        ComponentName legacyMiui = new ComponentName(pkg, LEGACY_MIUI_SERVICE_CLASS);
        String legacyPrimary = BrandConfig.GEELY.packageName.equals(pkg)
                ? LEGACY_ACTION_MIUI_CONSUMER : LEGACY_ACTION_MIUI_GALAXY;
        var legacy = MiuiKeyService.start(context, legacyMiui, legacyPrimary, preferredCarId, scanResult);
        if (legacy == GalaxyKeyWakePolicy.Result.STARTED) return legacy;
        return result == GalaxyKeyWakePolicy.Result.BLOCKED || secondary == GalaxyKeyWakePolicy.Result.BLOCKED
                ? GalaxyKeyWakePolicy.Result.BLOCKED : result;
    }

    private static synchronized boolean maybeForceRebind(Context context, String pkg) {
        long now = SystemClock.elapsedRealtime();
        Long last = lastForceRebindAtMs.get(pkg);
        if (last != null && now >= last && now - last < FORCE_REBIND_COOLDOWN_MS) return false;
        lastForceRebindAtMs.put(pkg, now);
        bindKeepAlivePackage(context, pkg, true);
        return true;
    }
}
