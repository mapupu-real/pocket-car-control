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

public final class CheryQqBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void cheryQqPackValidatesSignedBundleTelemetryForegroundLaunchAndVoice() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/cheryqq/v1/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(icon);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] preview = Files.readAllBytes(dir.resolve("assets/cheryqq/v1/preview.webp"));
        assertEquals("image/webp", BrandIcons.header(preview).mimeType());

        Path signed = dir.resolve("cheryqq-v1.brandpack");
        assertTrue(Files.isRegularFile(signed));
        byte[] signedBytes = Files.readAllBytes(signed);
        String kid = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8)).getString("kid");
        assertTrue(BrandPackStore.trustedKeyIds().contains(kid));

        BrandPack verified = BrandPackStore.verified(signedBytes);
        byte[] rawJson = Files.readAllBytes(dir.resolve("cheryqq.json"));
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), verified.payloadSha256()),
                verified);
        assertEquals("CHERYQQ", verified.id());
        assertEquals("奇瑞QQ", verified.name());
        assertEquals(1, verified.version());
        assertEquals(203, verified.minPhoneVersionCode());
        assertEquals("1.0.13", verified.officialVersionName());
        assertEquals("com.chery.app.qq", verified.packageName());
        assertEquals("com.chery.ldk.plugin.widget.view.WidgetProviderM", verified.provider());
        assertEquals(1111261113L, verified.officialVersion());
        assertTrue(verified.controls().foregroundLaunch());
        assertEquals(verified.icon().sha256(), BrandIcons.sha256(icon));

        assertTrue(verified.matchesLayout("widget_layout_m"));
        assertTrue(verified.matchesLayout("widget_layout_l"));
        assertFalse(verified.matchesLayout("widget_layout_s"));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 23, 12, 30).atZone(zone).toInstant().toEpochMilli();

        Map<String, String> valid = Map.of(
                "car_name", "QQ冰淇淋",
                "car_number", "205",
                "car_unit", "km",
                "car_electric", "85%",
                "car_time", "12-23 12:15");
        VehicleStatus evReading = verified.read(
                key -> valid.getOrDefault(key, ""),
                Set.of("ll_hascar")::contains,
                bars -> bars.contains("progress_electric") ? 85 : null,
                now, zone, true);
        assertEquals(Integer.valueOf(205), evReading.totalKm());
        assertEquals(Integer.valueOf(85), evReading.electricPercent());
        assertEquals(LocalDateTime.of(2026, 12, 23, 12, 15).atZone(zone).toInstant().toEpochMilli(),
                evReading.updatedAt());

        // No-car / login overlay visible -> EMPTY
        assertEquals(VehicleStatus.EMPTY, verified.read(
                key -> valid.getOrDefault(key, ""),
                Set.of("ll_hascar", "ll_nocar")::contains,
                bars -> 85, now, zone, true));

        // Voice commands
        assertTrue(MiHomeVoice.supported(BrandConfig.CHERYQQ_NAMESPACE));
        assertEquals(14, MiHomeVoice.commands(BrandConfig.CHERYQQ_NAMESPACE).length);
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.UNLOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.LOCK_TOGGLE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.CLIMATE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.CLIMATE_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.CLIMATE_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.TRUNK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.TRUNK_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.TRUNK_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.WINDOW_TOGGLE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.WINDOW_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.WINDOW_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.FIND));
        assertFalse(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.ENGINE));
        assertFalse(MiHomeVoice.enabled(BrandConfig.CHERYQQ_NAMESPACE, MiHomeVoice.Command.SUNROOF));
    }
}
