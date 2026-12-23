package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class AppConfigBackupTest {

    @Test public void exportAndParseRoundTripStripsHostWidgetIdsArmedFlagsAndPairingSecrets() throws Exception {
        Map<String, Object> garage = new LinkedHashMap<>();
        garage.put("brand", "DEEPAL");
        garage.put("vehicleName", "我的深蓝");
        garage.put("phoneTheme", "sky_star:system");
        garage.put("wearableHapticsEnabled", true);
        garage.put("wearDial.textScale", "L");
        garage.put("confirm.DEEPAL.TRUNK.wear", true);
        garage.put("miHomeCustom.v1.DEEPAL", "{\"prefix\":\"SL03\"}");

        // Sensitive, ephemeral, or host-bound keys that MUST be stripped:
        garage.put("armedCardId", 42);
        garage.put("armedBrand", "DEEPAL");
        garage.put("miHomeVoiceEnabled", true);
        garage.put("galaxyProximity.monitoring", true);
        garage.put("lynkKeyMonitoringEnabled", true);
        garage.put("genericKey.monitoring", true);
        garage.put("cards", "[101]");
        garage.put("externalCards.DEEPAL", "[202]");
        garage.put("galaxyProximity.card", 101);
        garage.put("lynkKeyWidgetId", 102);
        garage.put("genericKey.widgetId", 202);
        garage.put("zeppWear.token", "secret-loopback-token");
        garage.put("uiEvents", "[{\"title\":\"secret\"}]");
        garage.put("blueOsWatchAddress", "AA:BB:CC:DD:EE:FF");

        // Inactive brand snapshot containing stale cards & widget IDs:
        JSONObject galaxySnap = new JSONObject()
                .put("schema", 1)
                .put("brandId", "GALAXY")
                .put("cards", "[88]")
                .put("shared", new JSONObject().put("vehicleName", "其乐无穷啊"))
                .put("brandKeys", new JSONObject()
                        .put("galaxyProximity.card", 88)
                        .put("galaxyProximity.device", "11:22:33:44:55:66")
                        .put("galaxyUnlock.defaultDbm", -74));
        garage.put("brandProfile.v1.GALAXY", galaxySnap.toString());

        Map<String, Object> lynkPlan = Map.of("galaxyUnlock.defaultDbm", -72);
        Map<String, Object> genericPlan = Map.of("galaxyUnlock.defaultLockDbm", -86);
        Map<String, Object> homeDisplay = Map.of("nativeCockpitPreferred", true, "ledger", true);

        byte[] deepalPack = Files.readAllBytes(resolveRepoBrandPack("deepal-v4.brandpack"));
        byte[] dummyPng = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4};

        byte[] exported = AppConfigBackup.serializeBackup(
                1_766_000_000_000L,
                "0.7.9",
                215,
                garage,
                lynkPlan,
                genericPlan,
                homeDisplay,
                List.of(new AppConfigBackup.BrandPackItem("DEEPAL", deepalPack)),
                List.of(new AppConfigBackup.CustomImageItem("DEEPAL", dummyPng)));

        String jsonText = new String(exported, StandardCharsets.UTF_8);
        assertFalse(jsonText.contains("secret-loopback-token"));
        assertFalse(jsonText.contains("AA:BB:CC:DD:EE:FF"));

        AppConfigBackup.ParsedBackup parsed = AppConfigBackup.parseBackup(exported);
        assertEquals(1, parsed.schemaVersion());
        assertEquals("0.7.9", parsed.appVersionName());
        assertEquals("DEEPAL", parsed.garagePrefs().get("brand"));
        assertEquals("我的深蓝", parsed.garagePrefs().get("vehicleName"));
        assertEquals("L", parsed.garagePrefs().get("wearDial.textScale"));
        assertEquals(Boolean.TRUE, parsed.garagePrefs().get("confirm.DEEPAL.TRUNK.wear"));
        assertEquals(2, parsed.configuredBrandProfileCount());

        // Host widget IDs, armed flags, and secrets must be absent:
        assertFalse(parsed.garagePrefs().containsKey("armedCardId"));
        assertFalse(parsed.garagePrefs().containsKey("miHomeVoiceEnabled"));
        assertFalse(parsed.garagePrefs().containsKey("galaxyProximity.monitoring"));
        assertFalse(parsed.garagePrefs().containsKey("cards"));
        assertFalse(parsed.garagePrefs().containsKey("externalCards.DEEPAL"));
        assertFalse(parsed.garagePrefs().containsKey("genericKey.widgetId"));
        assertFalse(parsed.garagePrefs().containsKey("zeppWear.token"));
        assertFalse(parsed.garagePrefs().containsKey("uiEvents"));

        // Inactive snapshot must preserve device/dBm while stripping cards & galaxyProximity.card:
        String cleanedSnapRaw = (String) parsed.garagePrefs().get("brandProfile.v1.GALAXY");
        assertNotNull(cleanedSnapRaw);
        JSONObject cleanedSnap = new JSONObject(cleanedSnapRaw);
        assertFalse(cleanedSnap.has("cards"));
        assertFalse(cleanedSnap.getJSONObject("brandKeys").has("galaxyProximity.card"));
        assertEquals("11:22:33:44:55:66",
                cleanedSnap.getJSONObject("brandKeys").getString("galaxyProximity.device"));
        assertEquals(-74,
                cleanedSnap.getJSONObject("brandKeys").getInt("galaxyUnlock.defaultDbm"));

        assertEquals(-72, parsed.lynkPlanPrefs().get("galaxyUnlock.defaultDbm"));
        assertEquals(-86, parsed.genericPlanPrefs().get("galaxyUnlock.defaultLockDbm"));
        assertEquals(Boolean.TRUE, parsed.homeDisplayPrefs().get("nativeCockpitPreferred"));
        assertEquals(1, parsed.brandPacks().size());
        assertEquals("DEEPAL", parsed.brandPacks().get(0).id());
        assertArrayEquals(deepalPack, parsed.brandPacks().get(0).envelopeBytes());
        assertEquals(1, parsed.customImages().size());
        assertArrayEquals(dummyPng, parsed.customImages().get(0).pngBytes());
    }

    @Test public void rejectsInvalidFormatFutureSchemaOrForgedBrandPackSignature() throws Exception {
        assertThrows(IOException.class, () -> AppConfigBackup.parseBackup(new byte[0]));
        assertThrows(IOException.class, () -> AppConfigBackup.parseBackup(
                "{\"format\":\"wrong\"}".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class, () -> AppConfigBackup.parseBackup(
                ("{\"format\":\"" + AppConfigBackup.FORMAT_ID + "\",\"schemaVersion\":99}")
                        .getBytes(StandardCharsets.UTF_8)));

        byte[] forged = ("{\"format\":\"" + AppConfigBackup.FORMAT_ID + "\",\"schemaVersion\":1,"
                + "\"brandPacks\":[{\"id\":\"DEEPAL\",\"envelopeBase64\":\"e30=\"}]}")
                .getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> AppConfigBackup.parseBackup(forged));
    }

    private static Path resolveRepoBrandPack(String fileName) {
        for (Path candidate : List.of(
                Path.of("..", "..", "brand-packs", fileName),
                Path.of("..", "brand-packs", fileName),
                Path.of("brand-packs", fileName))) {
            if (Files.isRegularFile(candidate)) return candidate;
        }
        throw new IllegalStateException("Brand pack not found: " + fileName);
    }
}
