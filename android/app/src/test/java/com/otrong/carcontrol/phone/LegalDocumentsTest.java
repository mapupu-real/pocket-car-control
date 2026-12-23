package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class LegalDocumentsTest {

    private static String readSharedAsset(String relativePath) throws Exception {
        File file = new File("../shared/src/main/assets/" + relativePath);
        if (!file.isFile()) {
            file = new File("android/shared/src/main/assets/" + relativePath);
        }
        assertTrue("Missing legal asset: " + relativePath, file.isFile());
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void metadataMatchesConfirmedParameters() {
        assertEquals("其乐无穷啊", LegalDocuments.DEVELOPER);
        assertEquals(5, LegalDocuments.DEVELOPER.length());
        assertEquals("zjs215@qq.com", LegalDocuments.CONTACT_EMAIL);
        assertEquals("2026-12-23", LegalDocuments.EFFECTIVE_DATE);
        assertEquals("v1.0", LegalDocuments.VERSION);
        assertEquals("https://otrong.com/terms", LegalDocuments.TERMS_URL);
        assertEquals("https://otrong.com/privacy", LegalDocuments.PRIVACY_URL);
        assertEquals("https://otrong.com/sdk", LegalDocuments.SDK_URL);
        assertTrue(LegalDocuments.metadataLine().contains("其乐无穷啊"));
    }

    @Test
    public void offlineLegalAssetsExistAndContainRequiredDisclosures() throws Exception {
        String terms = readSharedAsset(LegalDocuments.Document.TERMS.assetPath);
        assertTrue(terms.contains("其乐无穷啊"));
        assertTrue(terms.contains("zjs215@qq.com"));
        assertTrue(terms.contains("非官方"));
        assertTrue(terms.contains("不索取"));
        assertTrue(terms.contains("AppWidgetHost"));
        assertTrue(terms.contains("严禁在驾驶过程中操作"));

        String privacy = readSharedAsset(LegalDocuments.Document.PRIVACY.assetPath);
        assertTrue(privacy.contains("其乐无穷啊"));
        assertTrue(privacy.contains("zjs215@qq.com"));
        assertTrue(privacy.contains("allowBackup=\"false\""));
        assertTrue(privacy.contains("feedback.otrong.com"));
        assertTrue(privacy.contains(".pccsnap.json"));
        assertTrue(privacy.contains("90 天"));

        String sdk = readSharedAsset(LegalDocuments.Document.SDK.assetPath);
        assertTrue(sdk.contains("其乐无穷啊"));
        assertTrue(sdk.contains("zjs215@qq.com"));
        assertTrue(sdk.contains("xms-wearable-lib_1.4_release.aar"));
        assertTrue(sdk.contains("libadb-android-bc 3.5.1"));
        assertTrue(sdk.contains("Bouncy Castle 1.84"));
        assertTrue(sdk.contains("Cloudflare Workers / D1"));
        assertTrue(sdk.contains("飞书开放平台"));
        assertTrue(sdk.contains("未集成任何第三方广告"));
    }
}
