package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class NetaBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void netaPackValidatesSignedBundleTelemetryOverlaysAndVoice() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/neta/v1/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(icon);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] preview = Files.readAllBytes(dir.resolve("assets/neta/v1/preview.webp"));
        assertEquals("image/webp", BrandIcons.header(preview).mimeType());

        Path signed = dir.resolve("neta-v1.brandpack");
        assertTrue(Files.isRegularFile(signed));
        byte[] signedBytes = Files.readAllBytes(signed);
        String kid = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8)).getString("kid");
        assertTrue(BrandPackStore.trustedKeyIds().contains(kid));

        BrandPack verified = BrandPackStore.verified(signedBytes);
        byte[] rawJson = Files.readAllBytes(dir.resolve("neta.json"));
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), verified.payloadSha256()),
                verified);
        assertEquals("NETA", verified.id());
        assertEquals("哪吒汽车", verified.name());
        assertEquals(1, verified.version());
        assertEquals(203, verified.minPhoneVersionCode());
        assertEquals("6.4.3", verified.officialVersionName());
        assertEquals("com.hezhong.nezha", verified.packageName());
        assertEquals("com.hezhong.vehicle.appwidget.CarConditionAppWidgetProvider", verified.provider());
        assertEquals(163L, verified.officialVersion());
        assertFalse(verified.controls().foregroundLaunch());
        assertEquals(verified.icon().sha256(), BrandIcons.sha256(icon));

        assertTrue(verified.matchesLayout("ve_appwidget_layout_car_condition"));
        assertFalse(verified.matchesLayout("ve_appwidget_layout_energy_housekeeper"));
        assertFalse(verified.matchesLayout("ve_appwidget_layout_car_360_find"));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 23, 12, 30).atZone(zone).toInstant().toEpochMilli();

        // Pure EV telemetry with Chinese month/day timestamp
        Map<String, String> valid = Map.of(
                "car_endurance", "420",
                "car_endurance_unit", "KM",
                "tv_update_time", "12月23日 12:15");
        VehicleStatus evReading = verified.read(
                key -> valid.getOrDefault(key, ""),
                Set.of("condition")::contains,
                bars -> bars.contains("progress_high") ? 82 : null,
                now, zone, true);
        assertEquals(Integer.valueOf(420), evReading.totalKm());
        assertEquals(Integer.valueOf(82), evReading.electricPercent());
        assertEquals(LocalDateTime.of(2026, 12, 23, 12, 15).atZone(zone).toInstant().toEpochMilli(),
                evReading.updatedAt());

        // Range-extender (EREV) telemetry with both electric & oil bars
        VehicleStatus erevReading = verified.read(
                key -> valid.getOrDefault(key, ""),
                Set.of("condition")::contains,
                bars -> bars.contains("progress_high") ? 65 : (bars.contains("oilmass_progress_high") ? 50 : null),
                now, zone, true);
        assertEquals(Integer.valueOf(420), erevReading.totalKm());
        assertEquals(Integer.valueOf(65), erevReading.electricPercent());
        assertEquals(Integer.valueOf(50), erevReading.fuelPercent());

        // Unbound / no-car overlay visible -> EMPTY
        assertEquals(VehicleStatus.EMPTY, verified.read(
                key -> valid.getOrDefault(key, ""),
                Set.of("condition", "new_car")::contains,
                bars -> 82, now, zone, true));

        // Placeholder "- -" -> EMPTY
        Map<String, String> placeholder = Map.of(
                "car_endurance", "- -",
                "car_endurance_unit", "KM",
                "tv_update_time", "- -");
        assertEquals(VehicleStatus.EMPTY, verified.read(
                key -> placeholder.getOrDefault(key, ""),
                Set.of("condition")::contains,
                bars -> null, now, zone, true));

        // Voice commands
        assertTrue(MiHomeVoice.supported(BrandConfig.NETA_NAMESPACE));
        assertEquals(11, MiHomeVoice.commands(BrandConfig.NETA_NAMESPACE).length);
        assertTrue(MiHomeVoice.enabled(BrandConfig.NETA_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NETA_NAMESPACE, MiHomeVoice.Command.UNLOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NETA_NAMESPACE, MiHomeVoice.Command.LOCK_TOGGLE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NETA_NAMESPACE, MiHomeVoice.Command.CLIMATE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NETA_NAMESPACE, MiHomeVoice.Command.CLIMATE_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NETA_NAMESPACE, MiHomeVoice.Command.CLIMATE_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NETA_NAMESPACE, MiHomeVoice.Command.TRUNK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NETA_NAMESPACE, MiHomeVoice.Command.TRUNK_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NETA_NAMESPACE, MiHomeVoice.Command.TRUNK_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NETA_NAMESPACE, MiHomeVoice.Command.FIND));
        assertFalse(MiHomeVoice.enabled(BrandConfig.NETA_NAMESPACE, MiHomeVoice.Command.ENGINE));
        assertFalse(MiHomeVoice.enabled(BrandConfig.NETA_NAMESPACE, MiHomeVoice.Command.SUNROOF));
    }
}
