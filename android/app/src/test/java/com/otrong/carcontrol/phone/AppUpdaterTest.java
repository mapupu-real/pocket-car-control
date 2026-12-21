package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AppUpdaterTest {
    private static final String LEGACY_CERT = "51219f2d00000000000000000000000000000000000000000000000000000001";
    private static final String ROTATED_CERT = "cc0c3a4b00000000000000000000000000000000000000000000000000000002";
    private static final String OTHER_CERT = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String SAMPLE_SHA = "2709cacba7a5f751b3f4884948086addac0e739c6f3492623b02840eab7a5798";
    private static final String WEAR_SHA = "55fd5db6a430c59ed017f34ffa7afc77df41e61fc04c6fb56f625445578429da";
    private static final String VIVO_SHA = "bd5251cffd5acb968cc7b41f120da865816c9dcfc3867b51ff13431421268b25";

    @Test
    public void versionParsingAndComparison() {
        assertTrue(AppUpdater.isVersion("0.6.29"));
        assertTrue(AppUpdater.isVersion("1.10.2"));
        assertFalse(AppUpdater.isVersion("0.6"));
        assertFalse(AppUpdater.isVersion("v0.6.29"));
        assertFalse(AppUpdater.isVersion(""));

        assertEquals("0.6.29", AppUpdater.versionOfTag("phone-v0.6.29"));
        assertEquals("0.6.15", AppUpdater.versionOfTag("wear-v0.6.15"));
        assertEquals("0.2.0", AppUpdater.versionOfTag("vivo-v0.2.0"));
        assertEquals("0.6.19", AppUpdater.versionOfTag("v0.6.19"));
        assertEquals("", AppUpdater.versionOfTag("beta-1"));

        assertTrue(AppUpdater.compareVersions("0.6.30", "0.6.29") > 0);
        assertTrue(AppUpdater.compareVersions("0.7.0", "0.6.99") > 0);
        assertEquals(0, AppUpdater.compareVersions("0.6.29", "0.6.29"));
        assertTrue(AppUpdater.compareVersions("0.6.28", "0.6.29") < 0);

        assertTrue(AppUpdater.isNewerVersion("0.6.29", "0.6.30"));
        assertFalse(AppUpdater.isNewerVersion("0.6.29", "0.6.29"));
        assertFalse(AppUpdater.isNewerVersion("0.6.30", "0.6.29"));
        assertFalse(AppUpdater.isNewerVersion("", "0.6.30"));
    }

    @Test
    public void parseMainUpdatesManifestSelectsNewestPhoneAndWear() throws Exception {
        String json = "{"
                + "\"releases\":["
                + "  {\"tag_name\":\"phone-v0.6.30\",\"name\":\"phone-v0.6.30\",\"draft\":false,\"prerelease\":false,"
                + "   \"body\":\"- 新增应用内更新\\r\\n- 修复已知问题\","
                + "   \"assets\":[{\"name\":\"pocket-car-control.apk\",\"size\":2380062,\"state\":\"uploaded\","
                + "     \"digest\":\"sha256:" + SAMPLE_SHA + "\","
                + "     \"browser_download_url\":\"https://car.otrong.com/phone-v0.6.30/pocket-car-control.apk\"}]},"
                + "  {\"tag_name\":\"phone-v0.7.0\",\"draft\":false,\"prerelease\":true,"
                + "   \"assets\":[{\"name\":\"pocket-car-control.apk\",\"size\":2380062,\"state\":\"uploaded\","
                + "     \"digest\":\"sha256:" + SAMPLE_SHA + "\","
                + "     \"browser_download_url\":\"https://car.otrong.com/phone-v0.7.0/pocket-car-control.apk\"}]},"
                + "  {\"tag_name\":\"v0.6.19\",\"draft\":false,\"prerelease\":false,"
                + "   \"assets\":[{\"name\":\"pocket-car-control.apk\",\"size\":3179634,\"state\":\"uploaded\","
                + "     \"digest\":\"sha256:" + SAMPLE_SHA + "\","
                + "     \"browser_download_url\":\"https://car.otrong.com/v0.6.19/pocket-car-control.apk\"}]},"
                + "  {\"tag_name\":\"wear-v0.6.15\",\"draft\":false,\"prerelease\":false,"
                + "   \"body\":\"穿戴端更新说明\","
                + "   \"assets\":[{\"name\":\"wrist-car-control-watch.apk\",\"size\":1105220,\"state\":\"uploaded\","
                + "     \"digest\":\"sha256:" + WEAR_SHA + "\","
                + "     \"browser_download_url\":\"https://car.otrong.com/wear-v0.6.15/wrist-car-control-watch.apk\"}]}"
                + "]}";

        AppUpdater.UpdatesManifest manifest = AppUpdater.parseUpdatesManifest(json);
        assertNotNull(manifest.phone());
        assertEquals("phone-v0.6.30", manifest.phone().tag());
        assertEquals("0.6.30", manifest.phone().version());
        assertEquals(SAMPLE_SHA, manifest.phone().digestSha256());
        assertFalse(manifest.phone().isVivo());
        assertTrue(manifest.phone().body().contains("• 新增应用内更新"));

        assertNotNull(manifest.wear());
        assertEquals("wear-v0.6.15", manifest.wear().tag());
        assertEquals("0.6.15", manifest.wear().version());
        assertEquals(WEAR_SHA, manifest.wear().digestSha256());
    }

    @Test
    public void parseVivoManifestAllowsPrereleaseAndIsolatesChannel() throws Exception {
        String json = "{"
                + "\"tag_name\":\"vivo-v0.2.0\",\"name\":\"v0.2.0\",\"draft\":false,\"prerelease\":true,"
                + "\"body\":\"### 核心更新\\n- 蓝河手表握手修复\","
                + "\"assets\":[{\"name\":\"wrist-car-control-vivo-0.2.0.rpk\",\"size\":534202,\"state\":\"uploaded\","
                + "\"digest\":\"sha256:" + VIVO_SHA + "\","
                + "\"browser_download_url\":\"https://car.otrong.com/vivo-v0.2.0/wrist-car-control-vivo-0.2.0.rpk\"}]"
                + "}";

        AppUpdater.ReleaseInfo vivo = AppUpdater.parseVivoManifest(json);
        assertEquals("vivo-v0.2.0", vivo.tag());
        assertEquals("0.2.0", vivo.version());
        assertEquals(VIVO_SHA, vivo.digestSha256());
        assertTrue(vivo.isVivo());
        assertEquals("https://otrong.com/?tab=download&device=vivo", AppUpdater.wearDownloadUrl(true));
        assertEquals("https://otrong.com/", AppUpdater.wearDownloadUrl(false));
    }

    @Test(expected = java.io.IOException.class)
    public void parseVivoManifestRejectsDraft() throws Exception {
        String json = "{\"tag_name\":\"vivo-v0.3.0\",\"draft\":true,\"assets\":[]}";
        AppUpdater.parseVivoManifest(json);
    }

    @Test(expected = java.io.IOException.class)
    public void parseVivoManifestRejectsNonVivoTag() throws Exception {
        String json = "{\"tag_name\":\"wear-v0.6.15\",\"draft\":false,\"prerelease\":false,\"assets\":[]}";
        AppUpdater.parseVivoManifest(json);
    }

    @Test
    public void parseAndVerifySha256Sums() {
        String sums = "# comment\r\n"
                + "1b1be75d105a06ffd1e6a3fd98c9912da2ff98275b047a8db47f6af4f9c700d1  avatr-v1.brandpack\r\n"
                + SAMPLE_SHA.toUpperCase() + "  pocket-car-control.apk\r\n"
                + WEAR_SHA + " *wrist-car-control-watch.apk\n";

        assertEquals(SAMPLE_SHA, AppUpdater.parseSha256Sums(sums, "pocket-car-control.apk"));
        assertEquals(WEAR_SHA, AppUpdater.parseSha256Sums(sums, "wrist-car-control-watch.apk"));
        assertEquals("", AppUpdater.parseSha256Sums(sums, "missing.apk"));

        assertTrue(AppUpdater.verifySha256(SAMPLE_SHA.toUpperCase(), SAMPLE_SHA));
        assertFalse(AppUpdater.verifySha256(WEAR_SHA, SAMPLE_SHA));
        assertFalse(AppUpdater.verifySha256("invalid", SAMPLE_SHA));

        String helloSha = AppUpdater.sha256Hex("hello".getBytes(StandardCharsets.UTF_8));
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", helloSha);
    }

    @Test
    public void signingCompatibilitySupportsApkV31Rotation() {
        // Legacy -> Legacy
        assertTrue(AppUpdater.verifySigningCompatibility(Set.of(LEGACY_CERT), Set.of(LEGACY_CERT)));
        // Installed legacy -> v3.1 dual-signed on API 28-32 (legacy signer visible)
        assertTrue(AppUpdater.verifySigningCompatibility(Set.of(LEGACY_CERT), Set.of(LEGACY_CERT)));
        // Installed legacy -> v3.1 dual-signed on API 33+ (rotated signer + legacy in lineage history)
        assertTrue(AppUpdater.verifySigningCompatibility(Set.of(LEGACY_CERT), Set.of(ROTATED_CERT, LEGACY_CERT)));
        // Installed v3.1 dual-signed -> v3.1 dual-signed on API 33+
        assertTrue(AppUpdater.verifySigningCompatibility(Set.of(ROTATED_CERT, LEGACY_CERT), Set.of(ROTATED_CERT)));
        // Unknown third-party cert must be rejected
        assertFalse(AppUpdater.verifySigningCompatibility(Set.of(LEGACY_CERT, ROTATED_CERT), Set.of(OTHER_CERT)));
        // Empty sets rejected
        assertFalse(AppUpdater.verifySigningCompatibility(Set.of(), Set.of(LEGACY_CERT)));
        assertFalse(AppUpdater.verifySigningCompatibility(Set.of(LEGACY_CERT), Set.of()));
    }

    @Test
    public void cooldownSkipAndDialogGatePolicies() {
        long t0 = 1_700_000_000_000L;
        long cooldown = AppUpdater.AUTO_CHECK_COOLDOWN_MS;
        assertTrue(AppUpdater.shouldRunAutoCheck(0L, t0, cooldown));
        assertFalse(AppUpdater.shouldRunAutoCheck(t0, t0 + cooldown - 1, cooldown));
        assertTrue(AppUpdater.shouldRunAutoCheck(t0, t0 + cooldown, cooldown));
        // Clock jumped backwards should re-check safely
        assertTrue(AppUpdater.shouldRunAutoCheck(t0, t0 - 10_000L, cooldown));

        // Phone prompt gate
        assertTrue(AppUpdater.shouldPromptPhoneUpdate("0.6.29", "0.6.30", "", false, true, false, false));
        assertFalse(AppUpdater.shouldPromptPhoneUpdate("0.6.29", "0.6.30", "0.6.30", false, true, false, false));
        // Manual check ignores skip & overlay gate
        assertTrue(AppUpdater.shouldPromptPhoneUpdate("0.6.29", "0.6.30", "0.6.30", true, true, true, true));
        // Auto check respects freeNotice / officialDialog / overlay gate
        assertFalse(AppUpdater.shouldPromptPhoneUpdate("0.6.29", "0.6.30", "", false, false, false, false));
        assertFalse(AppUpdater.shouldPromptPhoneUpdate("0.6.29", "0.6.30", "", false, true, true, false));
        assertFalse(AppUpdater.shouldPromptPhoneUpdate("0.6.29", "0.6.30", "", false, true, false, true));

        // Wear prompt gate: never false-alarm when watch version is unavailable
        assertFalse(AppUpdater.shouldPromptWearUpdate("", "0.6.16", "", false, true, false, false));
        assertFalse(AppUpdater.shouldPromptWearUpdate(null, "0.6.16", "", true, true, false, false));
        assertTrue(AppUpdater.shouldPromptWearUpdate("0.6.15", "0.6.16", "", false, true, false, false));
        assertFalse(AppUpdater.shouldPromptWearUpdate("0.6.15", "0.6.16", "0.6.16", false, true, false, false));
        assertFalse(AppUpdater.shouldPromptWearUpdate("0.6.15", "0.6.15", "", false, true, false, false));
    }

    @Test
    public void urlHostAllowListChecks() {
        assertTrue(AppUpdater.isAllowedHost("car.otrong.com"));
        assertTrue(AppUpdater.isAllowedHost("github.com"));
        assertTrue(AppUpdater.isAllowedHost("objects.githubusercontent.com"));
        assertFalse(AppUpdater.isAllowedHost("evil.example.com"));
        assertFalse(AppUpdater.isAllowedHost(null));
    }
}
