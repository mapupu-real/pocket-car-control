package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class Batch4DiagnosticsAndUpgradeTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void officialAppUpgradeDetectorFiresOnlyAfterPreviouslyWorkingAppUpgradesAndFailsTwice() {
        SharedPreferences prefs = inMemoryPrefs();
        OfficialAppUpgradeDetector.AppVersion v100 = new OfficialAppUpgradeDetector.AppVersion(100L, "1.59.0");
        OfficialAppUpgradeDetector.AppVersion v110 = new OfficialAppUpgradeDetector.AppVersion(110L, "1.60.0");

        // Fresh install empty reading before any working baseline -> never triggers false upgrade alert
        assertNull(OfficialAppUpgradeDetector.evaluateObservation(
                prefs, BrandConfig.GALAXY, v100, true, false, false, false, 0));
        assertNull(OfficialAppUpgradeDetector.evaluateObservation(
                prefs, BrandConfig.GALAXY, v100, true, false, false, false, 0));

        // Working baseline recorded on v100
        assertNull(OfficialAppUpgradeDetector.evaluateObservation(
                prefs, BrandConfig.GALAXY, v100, true, false, false, true, 4));

        // Same version v100 temporarily empty -> not an upgrade regression
        assertNull(OfficialAppUpgradeDetector.evaluateObservation(
                prefs, BrandConfig.GALAXY, v100, true, false, false, false, 0));
        assertNull(OfficialAppUpgradeDetector.evaluateObservation(
                prefs, BrandConfig.GALAXY, v100, true, false, false, false, 0));

        // Official app upgrades to v110: 1st empty frame waits for streak threshold (2), loading frames ignored
        assertNull(OfficialAppUpgradeDetector.evaluateObservation(
                prefs, BrandConfig.GALAXY, v110, true, false, true, false, 0));
        assertNull(OfficialAppUpgradeDetector.evaluateObservation(
                prefs, BrandConfig.GALAXY, v110, true, false, false, false, 0));

        // 2nd consecutive non-loading broken observation after upgrade triggers alert & logs once
        var alert1 = OfficialAppUpgradeDetector.evaluateObservation(
                prefs, BrandConfig.GALAXY, v110, true, false, false, false, 0);
        assertNotNull(alert1);
        assertTrue(alert1.newlyTriggeredLog());
        assertTrue(alert1.bannerText().contains("1.60.0"));

        // 3rd observation keeps banner active without duplicating newlyTriggeredLog
        var alert2 = OfficialAppUpgradeDetector.evaluateObservation(
                prefs, BrandConfig.GALAXY, v110, true, false, false, false, 0);
        assertNotNull(alert2);
        assertFalse(alert2.newlyTriggeredLog());

        // Dismissing silences v110 banner
        OfficialAppUpgradeDetector.dismissAlertForVersion(prefs, BrandConfig.GALAXY.id, 110L);
        assertNull(OfficialAppUpgradeDetector.activeUnacknowledgedAlert(prefs, BrandConfig.GALAXY, v110));

        // Once card recovers valid reading on v110, baseline advances to v110
        assertNull(OfficialAppUpgradeDetector.evaluateObservation(
                prefs, BrandConfig.GALAXY, v110, true, false, false, true, 4));
    }

    @Test public void crashRecoveryStoreRedactsPiiPersistsStackAndExpiresAfterSevenDays() throws Exception {
        File crashFile = new File(temp.newFolder(), CrashRecoveryStore.FILE_NAME);
        CrashRecoveryStore store = new CrashRecoveryStore(crashFile);
        SharedPreferences prefs = inMemoryPrefs();

        RuntimeException cause = new IllegalStateException(
                "BLE fail AA:BB:CC:DD:11:22 VIN L6T7824Z5ND123456 phone 13812345678 mail user@test.com token 0123456789abcdef0123456789abcdef");
        RuntimeException top = new RuntimeException("Wrapper failure", cause);

        long t0 = 1_766_000_000_000L;
        store.recordCrash(top, "WearWorker-1", "0.7.9", 36, "GALAXY", t0);

        CrashRecoveryStore.StoredCrash active = store.readActiveCrash(t0 + 5_000L);
        assertNotNull(active);
        assertEquals("GALAXY", active.brandId());
        assertFalse(active.sanitizedTrace().contains("AA:BB:CC:DD"));
        assertTrue(active.sanitizedTrace().contains("**:**:**:**:11:22"));
        assertFalse(active.sanitizedTrace().contains("L6T7824Z5ND123456"));
        assertFalse(active.sanitizedTrace().contains("13812345678"));
        assertFalse(active.sanitizedTrace().contains("user@test.com"));
        assertFalse(active.sanitizedTrace().contains("0123456789abcdef0123456789abcdef"));

        // Startup notice fires exactly once per crash timestamp
        int[] count = {0};
        store.consumePendingStartupNotice(prefs, t0 + 10_000L, (title, detail) -> count[0]++);
        store.consumePendingStartupNotice(prefs, t0 + 20_000L, (title, detail) -> count[0]++);
        assertEquals(1, count[0]);

        String diag = store.formatDiagnosticSection(t0 + 20_000L);
        assertTrue(diag.contains("IllegalStateException"));

        // Expired after 7 days
        assertNull(store.readActiveCrash(t0 + CrashRecoveryStore.RETENTION_MS + 1_000L));
        assertFalse(crashFile.exists());
    }

    @Test public void combinedWearAndCrashDiagnosticBundleIncludesPeerDetailsAndRedactsNodes() {
        String peerSection = WearDiagnostics.formatWearablePeerSection(
                WearDeviceMode.BLUEOS,
                new WearVersionTracker.Snapshot("0.7.6", "蓝河手表", false),
                List.of("vivo Watch 3 (AA:BB:CC:DD:EE:FF)"),
                "内置夜景已同步",
                true,
                "GATT 已连接",
                false,
                "");
        assertTrue(peerSection.contains("v0.7.6"));
        assertFalse(peerSection.contains("AA:BB:CC:DD"));

        String bundle = WearDiagnostics.formatSanitizedDiagnosticBundle(
                "0.7.9 (215)",
                36,
                "Xiaomi 24129PN74C",
                "BlueOS BLE",
                true,
                "手表已连接",
                false,
                false,
                peerSection,
                "品牌: GALAXY\n",
                List.of(),
                List.of(),
                List.of(),
                "无近 7 天闪退记录\n");
        assertTrue(bundle.contains("--- 穿戴跨端连接与版本明细 ---"));
        assertTrue(bundle.contains("--- 最近 7 天脱敏闪退留存 ---"));
    }

    @SuppressWarnings("unchecked")
    private static SharedPreferences inMemoryPrefs() {
        Map<String, Object> store = new HashMap<>();
        SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "putString", "putInt", "putLong", "putBoolean", "putFloat" -> {
                            if (args[1] == null) store.remove((String) args[0]);
                            else store.put((String) args[0], args[1]);
                            return proxy;
                        }
                        case "remove" -> {
                            store.remove((String) args[0]);
                            return proxy;
                        }
                        case "clear" -> {
                            store.clear();
                            return proxy;
                        }
                        case "commit" -> { return true; }
                        case "apply" -> { return null; }
                        default -> { return proxy; }
                    }
                });
        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getAll" -> Map.copyOf(store);
                    case "getString" -> store.getOrDefault((String) args[0], args[1]);
                    case "getInt" -> store.getOrDefault((String) args[0], args[1]);
                    case "getLong" -> store.getOrDefault((String) args[0], args[1]);
                    case "getBoolean" -> store.getOrDefault((String) args[0], args[1]);
                    case "getFloat" -> store.getOrDefault((String) args[0], args[1]);
                    case "getStringSet" -> store.getOrDefault((String) args[0], (Set<String>) args[1]);
                    case "contains" -> store.containsKey((String) args[0]);
                    case "edit" -> editor;
                    default -> null;
                });
    }
}
