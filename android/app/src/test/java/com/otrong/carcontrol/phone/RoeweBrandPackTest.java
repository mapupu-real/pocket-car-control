package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;

import static org.junit.Assert.*;

public final class RoeweBrandPackTest {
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

    @Test public void verifiesSignedRoewePackMetadataSlotsVoiceAndSixActions() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("roewe-v2.brandpack"));
        assertEquals("50d365f3cdc03364",
                new JSONObject(new String(signed, StandardCharsets.UTF_8)).getString("kid"));
        BrandPack pack = BrandPackStore.verified(signed);
        byte[] rawJson = Files.readAllBytes(brandPacksDir().resolve("roewe.json"));
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("ROEWE", pack.id());
        assertEquals("荣威", pack.name());
        assertEquals(2, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("3.4.1", pack.officialVersionName());
        assertEquals("com.saicmotor.tocapp", pack.packageName());
        assertEquals("com.rm.module.widget.rw.MiddleAppWidget", pack.provider());
        assertEquals(202601210L, pack.officialVersion());
        assertEquals("b9b77c274332f1b0ce15fdfbaa4d1c36ee773ed94458ec013d06b6ee94aae99c", pack.certificate());
        assertEquals("middle_app_widget", pack.layout());
        assertTrue(pack.matchesLayout("middle_app_widget"));
        assertFalse(pack.matchesLayout("small_app_widget"));

        assertEquals("tv_middle_widget_title", pack.vehicleName());
        assertEquals("middle_widget_nologin_layout", pack.login());
        assertEquals("ll_middle_widget_vehicle_g25", pack.noCar());
        assertEquals("tv_middle_widget_mileage", pack.total());
        assertEquals("tv_middle_widget_battery_level", pack.battery());
        assertEquals("tv_middle_widget_fuel_level", pack.fuelPercentField());
        assertEquals("tv_middle_widget_adapting_vehicle_model", pack.motion());
        assertEquals(List.of("tv_middle_widget_update_str"), pack.times());

        assertNotNull(pack.controls());
        assertTrue(pack.controls().isIconButtons());
        assertTrue(pack.controls().foregroundLaunch());
        assertEquals("middle_widget_normal_layout", pack.controls().vehicleContainer());
        assertEquals(List.of("middle_widget_refresh_data", "middle_widget_update_ic", "tv_middle_widget_update_str"),
                pack.controls().refreshViews());
        assertEquals("middlewidget_", pack.controls().iconPrefix());
        assertEquals(4, pack.controls().slots().size());
        assertEquals(6, pack.controls().actionLabels().size());

        assertTrue(BrandConfig.knownVoiceNamespace(BrandConfig.ROEWE_NAMESPACE));
        assertTrue(MiHomeVoice.supported(BrandConfig.ROEWE_NAMESPACE));
        assertEquals(CarAction.LOCK, MiHomeVoice.action(BrandConfig.ROEWE_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertEquals(CarAction.CLIMATE, MiHomeVoice.action(BrandConfig.ROEWE_NAMESPACE, MiHomeVoice.Command.CLIMATE));
        assertEquals(CarAction.TRUNK, MiHomeVoice.action(BrandConfig.ROEWE_NAMESPACE, MiHomeVoice.Command.TRUNK));
        assertEquals(CarAction.WINDOW_OPEN, MiHomeVoice.action(BrandConfig.ROEWE_NAMESPACE, MiHomeVoice.Command.WINDOW_OPEN));
        assertEquals(CarAction.LI_WHEEL, MiHomeVoice.action(BrandConfig.ROEWE_NAMESPACE, MiHomeVoice.Command.LI_WHEEL));
        assertEquals(CarAction.FIND, MiHomeVoice.action(BrandConfig.ROEWE_NAMESPACE, MiHomeVoice.Command.FIND));
        assertFalse(MiHomeVoice.enabled(BrandConfig.ROEWE_NAMESPACE, MiHomeVoice.Command.SENTRY));

        byte[] iconBytes = Files.readAllBytes(brandPacksDir().resolve("assets/roewe/v2/icon.webp"));
        assertEquals("roewe/v2/icon.webp", pack.icon().path());
        assertEquals(sha256Hex(iconBytes), pack.icon().sha256());
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(iconBytes);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] previewBytes = Files.readAllBytes(brandPacksDir().resolve("assets/roewe/v2/preview.webp"));
        assertTrue(previewBytes.length > 0 && previewBytes.length <= 128 * 1024);

        BrandConfig config = new BrandConfig(pack);
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(config));
        assertFalse(GenericKeyEligibility.supportsBrand(config));
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(config, null));

        // Legacy v1 remains readable and smoothly upgrades to v2 without CONFLICT
        BrandPack packV1 = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("roewe-v1.brandpack")));
        assertEquals(1, packV1.version());
        assertFalse(packV1.controls().foregroundLaunch());
        assertEquals(BrandResourceCenter.ImportOperation.UPDATE_CURRENT_BRAND,
                BrandResourceCenter.classifyOperation(pack, false, packV1, true, "ROEWE").operation());
        assertEquals(BrandResourceCenter.ImportOperation.UPDATE_OTHER_BRAND,
                BrandResourceCenter.classifyOperation(pack, false, packV1, true, "GALAXY").operation());
    }
}
