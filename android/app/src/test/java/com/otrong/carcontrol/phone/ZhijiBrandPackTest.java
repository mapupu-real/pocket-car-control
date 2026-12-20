package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public final class ZhijiBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static String sha256Hex(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    @Test public void verifiesSignedZhijiPackMetadataSlotsVoiceAndThreeActions() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("zhiji-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("ZHIJI", pack.id());
        assertEquals("智己汽车", pack.name());
        assertEquals(1, pack.version());
        assertEquals(190, pack.minPhoneVersionCode());
        assertEquals("3.3.0", pack.officialVersionName());
        assertEquals("com.immotors.lapp", pack.packageName());
        assertEquals("com.immotors.vehicle.widget.AppWidgetNormal", pack.provider());
        assertEquals(261216142L, pack.officialVersion());
        assertEquals("15109ff456060db7f035bdd6c8d22f785e7f062da4e823b2c6e4901559baae8a", pack.certificate());
        assertEquals("vehicle_widget_normal", pack.layout());
        assertTrue(pack.matchesLayout("vehicle_widget_normal"));
        assertFalse(pack.matchesLayout("vehicle_widget_init"));

        assertEquals("nick_name", pack.vehicleName());
        assertEquals("rl_start_container", pack.login());
        assertEquals("tv_lc", pack.electric());
        assertEquals("electricity", pack.battery());
        assertEquals("tv_car_status", pack.motion());
        assertEquals(List.of("tv_refresh_time"), pack.times());

        assertNotNull(pack.controls());
        assertTrue(pack.controls().isIconButtons());
        assertEquals("rl_control_container", pack.controls().vehicleContainer());
        assertEquals("vehicle_widget_ic_", pack.controls().iconPrefix());
        assertEquals(3, pack.controls().slots().size());
        assertEquals(3, pack.controls().actionLabels().size());

        assertTrue(BrandConfig.knownVoiceNamespace(BrandConfig.ZHIJI_NAMESPACE));
        assertTrue(MiHomeVoice.supported(BrandConfig.ZHIJI_NAMESPACE));
        assertEquals(CarAction.LOCK, MiHomeVoice.action(BrandConfig.ZHIJI_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertEquals(CarAction.CLIMATE, MiHomeVoice.action(BrandConfig.ZHIJI_NAMESPACE, MiHomeVoice.Command.CLIMATE));
        assertEquals(CarAction.FIND, MiHomeVoice.action(BrandConfig.ZHIJI_NAMESPACE, MiHomeVoice.Command.FIND));
        assertFalse(MiHomeVoice.enabled(BrandConfig.ZHIJI_NAMESPACE, MiHomeVoice.Command.SENTRY));

        byte[] iconBytes = Files.readAllBytes(brandPacksDir().resolve("assets/zhiji/v1/icon.webp"));
        assertEquals("zhiji/v1/icon.webp", pack.icon().path());
        assertEquals(sha256Hex(iconBytes), pack.icon().sha256());
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(iconBytes);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] previewBytes = Files.readAllBytes(brandPacksDir().resolve("assets/zhiji/v1/preview.webp"));
        assertTrue(previewBytes.length > 0 && previewBytes.length <= 128 * 1024);
    }

    @Test public void readsBevProgressBarFallbackAndErevDualEnergyContainers() throws Exception {
        BrandPack pack = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("zhiji-v1.brandpack")));
        long now = LocalDateTime.of(2026, 12, 20, 20, 25, 0).atZone(ZONE).toInstant().toEpochMilli();

        // 1. Pure-EV charging / hidden electricity text falls back to pb_power_max/middle/min
        Map<String, String> bevTexts = new HashMap<>();
        bevTexts.put("nick_name", "智己L6");
        bevTexts.put("tv_refresh_time", "更新于 20:24");
        // Hidden left_ll/right_ll XML placeholder values must be ignored when containers are GONE
        bevTexts.put("left_range", "37");
        bevTexts.put("right_range", "65");
        Map<String, Integer> bevBars = Map.of("pb_power_max", 84);
        VehicleStatus bev = pack.read(k -> bevTexts.getOrDefault(k, ""), Set.of("rl_control_container")::contains,
                names -> names.stream().filter(bevBars::containsKey).map(bevBars::get).findFirst().orElse(null),
                now, ZONE, true);
        assertEquals(Integer.valueOf(84), bev.electricPercent());
        assertNull(bev.fuelPercent());

        // 2. Super-EREV dual-energy layout (left_ll + right_ll visible while electricity is hidden)
        Map<String, String> erevTexts = new HashMap<>();
        erevTexts.put("nick_name", "全新智己LS6增程");
        erevTexts.put("tv_lc", "1120");
        erevTexts.put("left_range", "76");
        erevTexts.put("right_range", "88");
        erevTexts.put("tv_refresh_time", "更新于 20:24");
        VehicleStatus erev = pack.read(k -> erevTexts.getOrDefault(k, ""),
                Set.of("rl_control_container", "left_ll", "right_ll")::contains,
                names -> null, now, ZONE, true);
        assertEquals(Integer.valueOf(1120), erev.electricKm());
        assertEquals(Integer.valueOf(76), erev.electricPercent());
        assertEquals(Integer.valueOf(88), erev.fuelPercent());
    }
}
