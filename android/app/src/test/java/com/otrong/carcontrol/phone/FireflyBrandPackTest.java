package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;

import static org.junit.Assert.*;

public final class FireflyBrandPackTest {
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

    @Test public void verifiesSignedFireflyPackMetadataSlotsVoiceAndSixActions() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("firefly-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("FIREFLY", pack.id());
        assertEquals("萤火虫", pack.name());
        assertEquals(1, pack.version());
        assertEquals(190, pack.minPhoneVersionCode());
        assertEquals("2.11.0", pack.officialVersionName());
        assertEquals("com.nio.fy", pack.packageName());
        assertEquals("com.nio.rb.app.widget.RbAppWidgetProvider2x4", pack.provider());
        assertEquals(21100L, pack.officialVersion());
        assertEquals("6bc59b73394f7271b92ce3116723179283abdc393b2daa4878775abefd117cd9", pack.certificate());
        assertEquals("rb_aw_widget_layout_2x4", pack.layout());
        assertTrue(pack.matchesLayout("rb_aw_widget_layout_2x4"));
        assertFalse(pack.matchesLayout("rb_aw_widget_layout_2x2_state"));

        assertEquals("tv_vehicle_name", pack.vehicleName());
        assertEquals("none_vehicle_view", pack.login());
        assertEquals("tv_state_remain_range", pack.electric());
        assertEquals("tv_state_soc_percent", pack.battery());
        assertEquals("tip_text_view_1", pack.charge());
        assertEquals("tip_text_view", pack.motion());
        assertEquals(List.of("chronometer_time"), pack.times());

        assertNotNull(pack.controls());
        assertTrue(pack.controls().isIconButtons());
        assertEquals("widget_content_view", pack.controls().vehicleContainer());
        assertEquals("rb_aw_icon_", pack.controls().iconPrefix());
        assertEquals(4, pack.controls().slots().size());
        assertEquals(6, pack.controls().actionLabels().size());

        assertTrue(BrandConfig.knownVoiceNamespace(BrandConfig.FIREFLY_NAMESPACE));
        assertTrue(MiHomeVoice.supported(BrandConfig.FIREFLY_NAMESPACE));
        assertEquals(CarAction.LOCK, MiHomeVoice.action(BrandConfig.FIREFLY_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertEquals(CarAction.CLIMATE, MiHomeVoice.action(BrandConfig.FIREFLY_NAMESPACE, MiHomeVoice.Command.CLIMATE));
        assertEquals(CarAction.TRUNK, MiHomeVoice.action(BrandConfig.FIREFLY_NAMESPACE, MiHomeVoice.Command.TRUNK));
        assertEquals(CarAction.WINDOW_OPEN, MiHomeVoice.action(BrandConfig.FIREFLY_NAMESPACE, MiHomeVoice.Command.WINDOW_OPEN));
        assertEquals(CarAction.FIND, MiHomeVoice.action(BrandConfig.FIREFLY_NAMESPACE, MiHomeVoice.Command.FIND));
        assertEquals(CarAction.SENTRY, MiHomeVoice.action(BrandConfig.FIREFLY_NAMESPACE, MiHomeVoice.Command.SENTRY));

        byte[] iconBytes = Files.readAllBytes(brandPacksDir().resolve("assets/firefly/v1/icon.webp"));
        assertEquals("firefly/v1/icon.webp", pack.icon().path());
        assertEquals(sha256Hex(iconBytes), pack.icon().sha256());
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(iconBytes);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] previewBytes = Files.readAllBytes(brandPacksDir().resolve("assets/firefly/v1/preview.webp"));
        assertTrue(previewBytes.length > 0 && previewBytes.length <= 128 * 1024);
    }
}
