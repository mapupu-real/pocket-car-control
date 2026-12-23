package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

/**
 * Passes the Android scan result to the official app's exported {@code MiuiService}.
 *
 * <p>Official {@code com.ecarx.blekey.thirdadapter.service.MiuiService.onStartCommand} rejects an
 * empty {@code setCarId} with a {@link NullPointerException}, so a non-empty identifier is always
 * supplied. On domestic ROMs (Xiaomi HyperOS/MIUI, ColorOS, OriginOS), background auto-start or
 * battery restrictions commonly intercept {@link Context#startService(Intent)} by returning
 * {@code null} without throwing; when the target service is already verified as an enabled,
 * exported component, a {@code null} return value is classified as
 * {@link GalaxyKeyWakePolicy.Result#BLOCKED} rather than {@code UNAVAILABLE}.
 */
final class MiuiKeyService {
    static final String DEFAULT_CAR_ID = "geely-ble";

    private MiuiKeyService() {}

    static String resolveCarId(String preferredCarId, ScanResult scanResult) {
        if (preferredCarId != null) {
            String trimmed = preferredCarId.trim();
            if (!trimmed.isEmpty()) return trimmed;
        }
        ScanRecord record = scanResult == null ? null : scanResult.getScanRecord();
        String advertised = record == null ? null : record.getDeviceName();
        if (advertised != null) {
            String trimmed = advertised.trim();
            if (!trimmed.isEmpty()) return trimmed;
        }
        return DEFAULT_CAR_ID;
    }

    static GalaxyKeyWakePolicy.Result classifyStartOutcome(boolean startedNonNull, boolean verifiedExportedCallable) {
        if (startedNonNull) return GalaxyKeyWakePolicy.Result.STARTED;
        return verifiedExportedCallable
                ? GalaxyKeyWakePolicy.Result.BLOCKED
                : GalaxyKeyWakePolicy.Result.UNAVAILABLE;
    }

    static GalaxyKeyWakePolicy.Result start(Context context, ComponentName component, String action, ScanResult scanResult) {
        return start(context, component, action, null, scanResult);
    }

    static GalaxyKeyWakePolicy.Result start(Context context, ComponentName component, String action,
                                            String preferredCarId, ScanResult scanResult) {
        if (context == null || component == null) return GalaxyKeyWakePolicy.Result.UNAVAILABLE;
        boolean verifiedExported = GalaxyKeyBridge.isCallableExportedService(
                context,
                new GalaxyKeyBridge.ServiceEndpoint(component.getPackageName(), component.getClassName(), action));
        if (!verifiedExported) return GalaxyKeyWakePolicy.Result.UNAVAILABLE;
        return startVerifiedExported(context, component, action, preferredCarId, scanResult);
    }

    static GalaxyKeyWakePolicy.Result startVerifiedExported(Context context, ComponentName component, String action,
                                                            String preferredCarId, ScanResult scanResult) {
        Intent intent = new Intent(action).setComponent(component)
                .putExtra("setCarId", resolveCarId(preferredCarId, scanResult))
                .putExtra("ScanResult", scanResult);
        try {
            return classifyStartOutcome(context.startService(intent) != null, true);
        } catch (SecurityException | IllegalStateException | IllegalArgumentException denied) {
            return GalaxyKeyWakePolicy.Result.BLOCKED;
        }
    }
}
