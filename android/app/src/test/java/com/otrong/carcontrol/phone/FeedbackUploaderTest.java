package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.zip.GZIPInputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class FeedbackUploaderTest {

    @Test
    public void solveProofOfWorkProducesDigestWithRequiredLeadingZeroBits() throws Exception {
        String challenge = "v1.1798041600.9f3a1c2e.12.4b8e2d109a7c6f51.deadbeef";
        String nonce = FeedbackUploader.solveProofOfWork(challenge, 12, 500_000);
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest((challenge + ":" + nonce).getBytes(StandardCharsets.UTF_8));
        assertTrue(FeedbackUploader.hasLeadingZeroBits(digest, 12));
        assertEquals(0, digest[0] & 0xff);
        assertEquals(0, digest[1] & 0xf0);
    }

    @Test
    public void solveProofOfWorkRejectsExcessiveServerDifficulty() {
        try {
            FeedbackUploader.solveProofOfWork("v1.1.a.25.b.c", 25, 100);
            fail("Expected IOException for difficulty above MAX_ALLOWED_DIFFICULTY");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("安全阈值"));
        }
    }

    @Test
    public void gzipBase64RoundTripsDiagnosticsAndSubmitBodyIncludesBothAttachments() throws Exception {
        FeedbackUploader.Payload payload = new FeedbackUploader.Payload(
                FeedbackUploader.Category.BRAND_ADAPT,
                "MERCEDES",
                "梅赛德斯-奔驰",
                "vela",
                "0.7.9 (209)",
                "0.7.6",
                "Xiaomi 15 (Android 15 / SDK 35)",
                "奔驰 5x3 组件点击空调后状态未及时刷新",
                "wx: car_owner",
                "=== 口袋车控脱敏诊断包 ===\n运行正常",
                "{\"schema\":\"pcc-widget-snapshot/v1\",\"frames\":[]}"
        );

        JSONObject body = FeedbackUploader.buildSubmitBody(payload, "ch_token", "42");
        assertEquals("brand_adapt", body.getString("category"));
        assertEquals("MERCEDES", body.getString("brandId"));
        assertEquals("42", body.getString("nonce"));

        String inflatedDiag = gunzipBase64(body.getString("diagnosticsGzipBase64"));
        assertEquals("=== 口袋车控脱敏诊断包 ===\n运行正常", inflatedDiag);

        String inflatedSnap = gunzipBase64(body.getString("snapshotGzipBase64"));
        assertEquals("{\"schema\":\"pcc-widget-snapshot/v1\",\"frames\":[]}", inflatedSnap);
    }

    @Test
    public void localRateLimitEnforcesCooldownAndDailyCap() {
        long now = 1_000_000L;
        assertEquals("", FeedbackUploader.checkLocalRateLimit(now, List.of()));

        String cooldownMsg = FeedbackUploader.checkLocalRateLimit(now, List.of(now - 15_000L));
        assertTrue(cooldownMsg.contains("45 秒"));

        List<Long> fiveIn24h = List.of(
                now - 500_000L,
                now - 400_000L,
                now - 300_000L,
                now - 200_000L,
                now - 120_000L
        );
        String capMsg = FeedbackUploader.checkLocalRateLimit(now, fiveIn24h);
        assertTrue(capMsg.contains("24 小时内最多"));
    }

    @Test
    public void parseSubmitResponseHandlesSuccessAndCircuitBreaker429() {
        FeedbackUploader.SubmitResult ok = FeedbackUploader.parseSubmitResponse(
                200, "{\"ok\":true,\"feedbackId\":\"FB-261223-A7K2\",\"message\":\"提交成功\"}");
        assertTrue(ok.success());
        assertEquals("FB-261223-A7K2", ok.feedbackId());

        FeedbackUploader.SubmitResult throttled = FeedbackUploader.parseSubmitResponse(
                429, "{\"ok\":false,\"code\":\"DAILY_CAP_REACHED\",\"message\":\"今日在线反馈通道已满\"}");
        assertFalse(throttled.success());
        assertEquals("DAILY_CAP_REACHED", throttled.code());
        assertTrue(throttled.message().contains("已满"));
    }

    @Test
    public void formatClipboardFallbackPreservesUserSummaryAndDiagnostics() {
        FeedbackUploader.Payload payload = new FeedbackUploader.Payload(
                FeedbackUploader.Category.BLE_KEY,
                "BUICK",
                "别克",
                "blueos",
                "0.7.9 (209)",
                "0.7.6",
                "vivo X200 (SDK 35)",
                "靠近车辆偶发延迟两秒才解锁",
                "",
                "ble_rssi=-74",
                ""
        );
        String clip = FeedbackUploader.formatClipboardFallback(payload, "网络连接超时");
        assertTrue(clip.contains("蓝牙钥匙"));
        assertTrue(clip.contains("别克 (BUICK)"));
        assertTrue(clip.contains("靠近车辆偶发延迟两秒才解锁"));
        assertTrue(clip.contains("ble_rssi=-74"));
        assertTrue(clip.contains("网络连接超时"));
    }

    private static String gunzipBase64(String b64) throws IOException {
        byte[] compressed = Base64.getDecoder().decode(b64);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
        return out.toString(StandardCharsets.UTF_8);
    }
}
