package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;

import static org.junit.Assert.*;

public final class ZhijiBrandPackTest {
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
        assertEquals(186, pack.minPhoneVersionCode());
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
}
