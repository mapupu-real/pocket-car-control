package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.zip.GZIPOutputStream;

import javax.net.ssl.HttpsURLConnection;

/**
 * Pure-Java client for the {@code feedback.otrong.com} Cloudflare anti-abuse feedback gateway.
 *
 * <p>Performs stateless SHA-256 Proof-of-Work solving, Gzip + Base64 log compression, local
 * cooldown/24h rate limiting, transient retry, and lossless clipboard fallback formatting so
 * typed owner feedback is never lost even when offline or throttled.
 */
final class FeedbackUploader {
    static final String DEFAULT_BASE_URL = "https://feedback.otrong.com";
    static final String CLIENT_HEADER_NAME = "X-PCC-Client";
    static final String CLIENT_HEADER_VALUE = "android-v1";
    static final String PREFS_NAME = "feedback_rate_limit";
    static final String KEY_SUBMIT_TIMESTAMPS = "submit_timestamps_json";

    static final long LOCAL_COOLDOWN_MS = 60_000L;
    static final long ROLLING_WINDOW_MS = 24L * 60L * 60L * 1000L;
    static final int LOCAL_DAILY_MAX = 5;

    static final int MIN_SUMMARY_CODE_POINTS = 4;
    static final int MAX_SUMMARY_CODE_POINTS = 1000;
    static final int MAX_CONTACT_CODE_POINTS = 100;
    static final int MAX_DIAG_UTF8_BYTES = 60 * 1024;
    static final int MAX_SNAP_UTF8_BYTES = 240 * 1024;

    static final int MAX_ALLOWED_DIFFICULTY = 21;
    static final int DEFAULT_MAX_POW_ITERATIONS = 4_000_000;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 15_000;
    private static final int MAX_RESPONSE_BYTES = 32 * 1024;

    private FeedbackUploader() {}

    enum Category {
        CONTROL("control", "控车异常"),
        WEARABLE("wearable", "穿戴断连"),
        BLE_KEY("ble_key", "蓝牙钥匙"),
        BRAND_ADAPT("brand_adapt", "新品牌适配"),
        OTHER("other", "建议与其他");

        final String wireKey;
        final String label;

        Category(String wireKey, String label) {
            this.wireKey = wireKey;
            this.label = label;
        }
    }

    record Payload(
            Category category,
            String brandId,
            String brandName,
            String wearModeId,
            String appVersion,
            String wearVersion,
            String deviceModel,
            String summary,
            String contact,
            String diagnosticsText,
            String snapshotJson
    ) {
        Payload {
            category = category == null ? Category.OTHER : category;
            brandId = safeTrim(brandId, 40);
            brandName = safeTrim(brandName, 48);
            wearModeId = safeTrim(wearModeId, 24);
            appVersion = safeTrim(appVersion, 48);
            wearVersion = safeTrim(wearVersion, 32);
            deviceModel = safeTrim(deviceModel, 80);
            summary = trimCodePoints(summary, MAX_SUMMARY_CODE_POINTS);
            contact = trimCodePoints(contact, MAX_CONTACT_CODE_POINTS);
            diagnosticsText = truncateUtf8Safely(diagnosticsText, MAX_DIAG_UTF8_BYTES);
            snapshotJson = snapshotJson == null ? "" : snapshotJson.trim();
            if (snapshotJson.getBytes(StandardCharsets.UTF_8).length > MAX_SNAP_UTF8_BYTES) {
                snapshotJson = "";
            }
        }
    }

    record SubmitResult(boolean success, String feedbackId, String code, String message) {
        static SubmitResult ok(String feedbackId, String message) {
            return new SubmitResult(true, feedbackId == null ? "" : feedbackId, "OK",
                    message == null ? "" : message);
        }

        static SubmitResult failed(String code, String message) {
            return new SubmitResult(false, "", code == null ? "ERROR" : code,
                    message == null ? "网络请求未完成" : message);
        }
    }

    record ChallengeTicket(String challenge, int difficulty) {}

    static Payload buildFromApp(GarageApp app,
                                Category category,
                                String summary,
                                String contact,
                                boolean attachDiagnostics,
                                String snapshotJson) {
        BrandConfig brand = app == null || app.brand == null ? BrandConfig.GALAXY : app.brand;
        WearDeviceMode mode = app == null || app.wearDeviceMode() == null
                ? WearDeviceMode.AUTO : app.wearDeviceMode();
        String wearVer = app == null ? "" : app.installedWearVersion();
        if (!AppUpdater.isVersion(wearVer)) {
            wearVer = "";
        }
        String appVer = BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")";
        String model = (Build.MANUFACTURER + " " + Build.MODEL).trim()
                + " (Android " + Build.VERSION.RELEASE + " / SDK " + Build.VERSION.SDK_INT + ")";
        String diag = attachDiagnostics && app != null ? app.exportDiagnostics() : "";
        return new Payload(
                category,
                brand.id,
                brand.name,
                mode.id,
                appVer,
                wearVer,
                model,
                summary,
                contact,
                diag,
                snapshotJson == null ? "" : snapshotJson
        );
    }

    static String validateSummary(String summary) {
        String trimmed = summary == null ? "" : summary.trim();
        int count = trimmed.codePointCount(0, trimmed.length());
        if (count < MIN_SUMMARY_CODE_POINTS) {
            return "请至少输入 " + MIN_SUMMARY_CODE_POINTS + " 个字描述遇到的问题";
        }
        if (count > MAX_SUMMARY_CODE_POINTS) {
            return "问题描述请控制在 " + MAX_SUMMARY_CODE_POINTS + " 字以内";
        }
        return "";
    }

    static String checkLocalRateLimit(long nowMs, List<Long> historyMs) {
        if (historyMs == null || historyMs.isEmpty()) return "";
        long latest = Long.MIN_VALUE;
        int within24h = 0;
        for (Long ts : historyMs) {
            if (ts == null) continue;
            if (ts > latest) latest = ts;
            if (nowMs - ts >= 0L && nowMs - ts < ROLLING_WINDOW_MS) {
                within24h++;
            }
        }
        if (latest > 0L && nowMs >= latest && nowMs - latest < LOCAL_COOLDOWN_MS) {
            long remainSec = Math.max(1L, (LOCAL_COOLDOWN_MS - (nowMs - latest) + 999L) / 1000L);
            return "刚刚已提交过反馈，请等待 " + remainSec + " 秒后再试";
        }
        if (within24h >= LOCAL_DAILY_MAX) {
            return "24 小时内最多在线提交 " + LOCAL_DAILY_MAX + " 次反馈，如需补充日志可复制诊断包发至交流群";
        }
        return "";
    }

    static String checkLocalRateLimit(Context context, long nowMs) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return checkLocalRateLimit(nowMs, readTimestamps(prefs));
    }

    static void recordLocalSubmission(Context context, long nowMs) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        List<Long> retained = new ArrayList<>();
        for (Long ts : readTimestamps(prefs)) {
            if (ts != null && nowMs - ts < ROLLING_WINDOW_MS) {
                retained.add(ts);
            }
        }
        retained.add(nowMs);
        JSONArray arr = new JSONArray();
        for (Long ts : retained) arr.put(ts.longValue());
        prefs.edit().putString(KEY_SUBMIT_TIMESTAMPS, arr.toString()).apply();
    }

    private static List<Long> readTimestamps(SharedPreferences prefs) {
        String raw = prefs.getString(KEY_SUBMIT_TIMESTAMPS, "");
        if (raw == null || raw.isEmpty()) return List.of();
        List<Long> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                long v = arr.optLong(i, -1L);
                if (v > 0L) out.add(v);
            }
        } catch (JSONException ignored) {
            return List.of();
        }
        return out;
    }

    static boolean hasLeadingZeroBits(byte[] digest, int zeroBits) {
        if (digest == null || zeroBits < 0 || zeroBits > digest.length * 8) return false;
        int fullBytes = zeroBits / 8;
        int remBits = zeroBits % 8;
        for (int i = 0; i < fullBytes; i++) {
            if (digest[i] != 0) return false;
        }
        if (remBits > 0) {
            int mask = (0xff << (8 - remBits)) & 0xff;
            if (((digest[fullBytes] & 0xff) & mask) != 0) return false;
        }
        return true;
    }

    static String solveProofOfWork(String challenge, int difficulty, int maxIterations) throws IOException {
        Objects.requireNonNull(challenge, "challenge");
        if (challenge.isEmpty()) throw new IOException("挑战凭证为空");
        if (difficulty < 0 || difficulty > MAX_ALLOWED_DIFFICULTY) {
            throw new IOException("算力校验难度超出安全阈值 (" + difficulty + ")");
        }
        MessageDigest sha256;
        try {
            sha256 = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        byte[] prefix = (challenge + ":").getBytes(StandardCharsets.UTF_8);
        int cap = Math.max(1, maxIterations);
        for (int counter = 0; counter < cap; counter++) {
            String nonce = Integer.toString(counter);
            sha256.reset();
            sha256.update(prefix);
            byte[] digest = sha256.digest(nonce.getBytes(StandardCharsets.US_ASCII));
            if (hasLeadingZeroBits(digest, difficulty)) {
                return nonce;
            }
        }
        throw new IOException("算力校验超时，请重试");
    }

    static String gzipBase64(String utf8Text) throws IOException {
        if (utf8Text == null || utf8Text.isEmpty()) return "";
        byte[] input = utf8Text.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(Math.min(input.length, 4096));
        try (GZIPOutputStream gzip = new GZIPOutputStream(buffer)) {
            gzip.write(input);
        }
        return Base64.getEncoder().encodeToString(buffer.toByteArray());
    }

    static JSONObject buildSubmitBody(Payload payload, String challenge, String nonce)
            throws IOException, JSONException {
        JSONObject json = new JSONObject()
                .put("challenge", challenge)
                .put("nonce", nonce)
                .put("category", payload.category().wireKey)
                .put("brandId", payload.brandId())
                .put("brandName", payload.brandName())
                .put("wearMode", payload.wearModeId())
                .put("appVersion", payload.appVersion())
                .put("wearVersion", payload.wearVersion())
                .put("deviceModel", payload.deviceModel())
                .put("summary", payload.summary())
                .put("contact", payload.contact());
        if (!payload.diagnosticsText().isEmpty()) {
            json.put("diagnosticsGzipBase64", gzipBase64(payload.diagnosticsText()));
        }
        if (!payload.snapshotJson().isEmpty()) {
            json.put("snapshotGzipBase64", gzipBase64(payload.snapshotJson()));
        }
        return json;
    }

    static ChallengeTicket parseChallengeResponse(int httpCode, String responseJson) throws IOException {
        if (httpCode != 200) {
            throw new IOException("获取校验令牌失败 (HTTP " + httpCode + ")");
        }
        try {
            JSONObject obj = new JSONObject(responseJson == null ? "" : responseJson);
            String challenge = obj.optString("challenge", "").trim();
            int difficulty = obj.optInt("difficulty", 18);
            if (challenge.isEmpty()) {
                throw new IOException("服务端未返回有效挑战令牌");
            }
            if (difficulty < 0 || difficulty > MAX_ALLOWED_DIFFICULTY) {
                throw new IOException("服务端挑战难度超出客户端上限 (" + difficulty + ")");
            }
            return new ChallengeTicket(challenge, difficulty);
        } catch (JSONException badJson) {
            throw new IOException("校验令牌响应格式异常", badJson);
        }
    }

    static SubmitResult parseSubmitResponse(int httpCode, String responseJson) {
        try {
            JSONObject obj = new JSONObject(responseJson == null ? "" : responseJson);
            boolean ok = obj.optBoolean("ok", false);
            if (httpCode == 200 && ok) {
                String id = obj.optString("feedbackId", "").trim();
                String msg = obj.optString("message", "反馈已提交");
                return SubmitResult.ok(id, msg);
            }
            String code = obj.optString("code", "HTTP_" + httpCode);
            String msg = obj.optString("message", "在线通道暂不可用 (HTTP " + httpCode + ")");
            return SubmitResult.failed(code, msg);
        } catch (JSONException nonJson) {
            return SubmitResult.failed("HTTP_" + httpCode, "在线反馈通道连接受限 (HTTP " + httpCode + ")");
        }
    }

    static SubmitResult submit(Payload payload) {
        return submitToGateway(DEFAULT_BASE_URL, payload);
    }

    static SubmitResult submitToGateway(String baseUrl, Payload payload) {
        String normalizedBase = (baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.trim())
                .replaceAll("/+$", "");
        SubmitResult lastFailure = SubmitResult.failed("NETWORK_ERROR", "网络连接超时");
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(1500L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return lastFailure;
                }
            }
            try {
                ChallengeTicket ticket = fetchChallenge(normalizedBase + "/v1/challenge");
                String nonce = solveProofOfWork(
                        ticket.challenge(), ticket.difficulty(), DEFAULT_MAX_POW_ITERATIONS);
                JSONObject body = buildSubmitBody(payload, ticket.challenge(), nonce);
                SubmitResult result = postSubmit(normalizedBase + "/v1/submit", body.toString());
                if (result.success() || !isRetryableCode(result.code())) {
                    return result;
                }
                lastFailure = result;
            } catch (IOException | JSONException transientErr) {
                lastFailure = SubmitResult.failed("NETWORK_ERROR",
                        transientErr.getMessage() == null ? "网络连接异常" : transientErr.getMessage());
            }
        }
        return lastFailure;
    }

    private static boolean isRetryableCode(String code) {
        if (code == null) return true;
        return code.startsWith("HTTP_5") || "INTERNAL_ERROR".equals(code) || "NETWORK_ERROR".equals(code);
    }

    private static ChallengeTicket fetchChallenge(String endpoint) throws IOException {
        HttpsURLConnection conn = openConnection(endpoint, "GET");
        try {
            int status = conn.getResponseCode();
            String body = readResponseText(conn, status);
            return parseChallengeResponse(status, body);
        } finally {
            conn.disconnect();
        }
    }

    private static SubmitResult postSubmit(String endpoint, String jsonPayload) throws IOException {
        byte[] utf8 = jsonPayload.getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection conn = openConnection(endpoint, "POST");
        try {
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(utf8.length);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(utf8);
            }
            int status = conn.getResponseCode();
            String body = readResponseText(conn, status);
            return parseSubmitResponse(status, body);
        } finally {
            conn.disconnect();
        }
    }

    private static HttpsURLConnection openConnection(String urlString, String method) throws IOException {
        URL url = new URL(urlString);
        if (!"https".equalsIgnoreCase(url.getProtocol())) {
            throw new IOException("仅允许 HTTPS 加密反馈连接");
        }
        HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setUseCaches(false);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty(CLIENT_HEADER_NAME, CLIENT_HEADER_VALUE);
        conn.setRequestProperty("Accept", "application/json");
        return conn;
    }

    private static String readResponseText(HttpsURLConnection conn, int status) throws IOException {
        InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (stream == null) return "";
        try (InputStream in = stream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (out.size() + n > MAX_RESPONSE_BYTES) {
                    throw new IOException("服务端响应超出预期大小");
                }
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static String formatClipboardFallback(Payload payload, String failureReason) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("【口袋车控 · 意见反馈与脱敏诊断】\n");
        sb.append("分类：").append(payload.category().label).append('\n');
        sb.append("品牌：").append(payload.brandName()).append(" (").append(payload.brandId()).append(")\n");
        sb.append("版本：Phone ").append(payload.appVersion());
        if (!payload.wearVersion().isEmpty()) {
            sb.append(" / Wear ").append(payload.wearVersion());
        }
        sb.append(" · 通道 ").append(payload.wearModeId().toUpperCase(Locale.ROOT)).append('\n');
        sb.append("机型：").append(payload.deviceModel()).append('\n');
        if (!payload.contact().isEmpty()) {
            sb.append("联系：").append(payload.contact()).append('\n');
        }
        if (failureReason != null && !failureReason.isBlank()) {
            sb.append("离线原因：").append(failureReason.trim()).append('\n');
        }
        sb.append("\n【问题描述】\n").append(payload.summary()).append('\n');
        if (!payload.diagnosticsText().isEmpty()) {
            sb.append("\n【脱敏运行诊断包】\n").append(payload.diagnosticsText());
        }
        return sb.toString();
    }

    private static String safeTrim(String raw, int maxChars) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        return trimmed.length() <= maxChars ? trimmed : trimmed.substring(0, maxChars);
    }

    private static String trimCodePoints(String raw, int maxCodePoints) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        int count = trimmed.codePointCount(0, trimmed.length());
        if (count <= maxCodePoints) return trimmed;
        int endIndex = trimmed.offsetByCodePoints(0, maxCodePoints);
        return trimmed.substring(0, endIndex);
    }

    static String truncateUtf8Safely(String raw, int maxUtf8Bytes) {
        if (raw == null || raw.isEmpty()) return "";
        byte[] bytes = raw.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxUtf8Bytes) return raw;
        int lo = 0;
        int hi = raw.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            int candidateEnd = Character.isHighSurrogate(raw.charAt(mid - 1)) ? mid - 1 : mid;
            if (raw.substring(0, candidateEnd).getBytes(StandardCharsets.UTF_8).length <= maxUtf8Bytes) {
                lo = candidateEnd;
            } else {
                hi = mid - 1;
            }
        }
        return raw.substring(0, lo);
    }
}
