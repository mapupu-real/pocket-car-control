package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Installs a chained {@link Thread.UncaughtExceptionHandler} that persists a zero-PII sanitized
 * crash summary (capped at 25 stack frames per cause, 7-day automatic expiry) to internal storage
 * before handing off to Android's default handler.
 *
 * <p>On the next launch, logs a deduplicated notice into the runtime log and attaches the sanitized
 * tombstone to {@code WearDiagnostics} bundles so intermittent crashes never lose their stack trace.
 */
final class CrashRecoveryStore {
    static final String FILE_NAME = "last_crash_sanitized.json";
    static final String KEY_LAST_NOTIFIED_CRASH_TS = "crashDiag.lastNotifiedTs";
    static final long RETENTION_MS = 7L * 24L * 60L * 60L * 1_000L;
    static final int MAX_FRAMES_PER_CAUSE = 25;
    static final int MAX_CAUSE_DEPTH = 4;
    static final int MAX_MESSAGE_CHARS = 240;

    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE_PATTERN = Pattern.compile(
            "(?<!\\d)(?:\\+?86[\\-\\s]?)?1[3-9]\\d[\\-\\s]?\\d{4}[\\-\\s]?\\d{4}(?!\\d)");
    private static final Pattern HEX_SECRET_PATTERN = Pattern.compile(
            "(?i)\\b[0-9a-f]{24,}\\b");

    record StoredCrash(
            long timestampMs,
            String appVersion,
            int sdkInt,
            String brandId,
            String threadName,
            String exceptionType,
            String sanitizedTrace) {}

    private final File crashFile;
    private volatile boolean installed;

    CrashRecoveryStore(Context context) {
        this(new File(context.getFilesDir(), FILE_NAME));
    }

    CrashRecoveryStore(File crashFile) {
        this.crashFile = crashFile;
    }

    synchronized void installGlobalHandler(String appVersion, int sdkInt, Supplier<String> activeBrandSupplier) {
        if (installed) return;
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                String brandId = activeBrandSupplier == null ? "" : safeString(activeBrandSupplier.get());
                String threadName = thread == null ? "unknown" : safeString(thread.getName());
                recordCrash(throwable, threadName, appVersion, sdkInt, brandId, System.currentTimeMillis());
            } catch (Throwable ignored) {
                // Never block or replace the platform crash handler if disk is full.
            } finally {
                if (previous != null) {
                    previous.uncaughtException(thread, throwable);
                }
            }
        });
        installed = true;
    }

    void recordCrash(Throwable throwable,
                     String threadName,
                     String appVersion,
                     int sdkInt,
                     String brandId,
                     long timestampMs) {
        if (throwable == null || crashFile == null) return;
        String trace = formatSanitizedStackTrace(throwable);
        String exType = throwable.getClass().getName();
        try {
            JSONObject json = new JSONObject()
                    .put("timestampMs", timestampMs)
                    .put("appVersion", safeString(appVersion))
                    .put("sdkInt", sdkInt)
                    .put("brandId", safeString(brandId))
                    .put("threadName", sanitizeCrashLine(threadName))
                    .put("exceptionType", exType)
                    .put("sanitizedTrace", trace);
            byte[] bytes = json.toString().getBytes(StandardCharsets.UTF_8);
            File parent = crashFile.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            File tmp = new File(crashFile.getPath() + ".tmp");
            Files.write(tmp.toPath(), bytes);
            Files.move(tmp.toPath(), crashFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (JSONException | IOException ignored) {
            // Best-effort crash persistence.
        }
    }

    StoredCrash readActiveCrash(long nowMs) {
        if (crashFile == null || !crashFile.isFile()) return null;
        try {
            String raw = new String(Files.readAllBytes(crashFile.toPath()), StandardCharsets.UTF_8);
            JSONObject json = new JSONObject(raw);
            long ts = json.optLong("timestampMs", 0L);
            if (ts <= 0L || (nowMs > ts && nowMs - ts > RETENTION_MS)) {
                //noinspection ResultOfMethodCallIgnored
                crashFile.delete();
                return null;
            }
            return new StoredCrash(
                    ts,
                    json.optString("appVersion", ""),
                    json.optInt("sdkInt", 0),
                    json.optString("brandId", ""),
                    json.optString("threadName", ""),
                    json.optString("exceptionType", ""),
                    json.optString("sanitizedTrace", ""));
        } catch (IOException | JSONException corrupt) {
            return null;
        }
    }

    void consumePendingStartupNotice(SharedPreferences prefs,
                                     long nowMs,
                                     BiConsumer<String, String> warningLogger) {
        StoredCrash crash = readActiveCrash(nowMs);
        if (crash == null || prefs == null) return;
        long lastNotified = prefs.getLong(KEY_LAST_NOTIFIED_CRASH_TS, 0L);
        if (crash.timestampMs() <= lastNotified) return;
        prefs.edit().putLong(KEY_LAST_NOTIFIED_CRASH_TS, crash.timestampMs()).apply();
        if (warningLogger != null) {
            String timeText = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
                    .format(new Date(crash.timestampMs()));
            String shortType = simpleExceptionName(crash.exceptionType());
            warningLogger.accept(
                    "检测到上次异常闪退（已留存诊断）",
                    timeText + " · " + shortType + "，点击运行日志「导出」或「复制」可附带脱敏堆栈排查");
        }
    }

    String formatDiagnosticSection(long nowMs) {
        StoredCrash crash = readActiveCrash(nowMs);
        if (crash == null) return "无近 7 天闪退记录\n";
        String timeText = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(new Date(crash.timestampMs()));
        StringBuilder sb = new StringBuilder();
        sb.append("时间: ").append(timeText)
                .append(" | 版本: ").append(crash.appVersion())
                .append(" | API: ").append(crash.sdkInt())
                .append(" | 品牌: ").append(crash.brandId().isEmpty() ? "-" : crash.brandId())
                .append(" | 线程: ").append(crash.threadName()).append('\n');
        sb.append(crash.sanitizedTrace());
        if (!crash.sanitizedTrace().endsWith("\n")) sb.append('\n');
        return sb.toString();
    }

    static String formatSanitizedStackTrace(Throwable rootError) {
        if (rootError == null) return "";
        StringBuilder out = new StringBuilder();
        Throwable current = rootError;
        int depth = 0;
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            if (depth > 0) out.append("Caused by: ");
            out.append(current.getClass().getName());
            String msg = sanitizeCrashLine(current.getMessage());
            if (!msg.isEmpty()) {
                out.append(": ").append(msg);
            }
            out.append('\n');
            StackTraceElement[] stack = current.getStackTrace();
            if (stack != null) {
                int limit = Math.min(stack.length, MAX_FRAMES_PER_CAUSE);
                for (int i = 0; i < limit; i++) {
                    out.append("  at ").append(stack[i].toString()).append('\n');
                }
                if (stack.length > limit) {
                    out.append("  ... ").append(stack.length - limit).append(" more\n");
                }
            }
            Throwable next = current.getCause();
            if (next == current) break;
            current = next;
            depth++;
        }
        return out.toString();
    }

    static String sanitizeCrashLine(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String cleaned = WearDiagnostics.sanitizeText(raw.trim().replace('\n', ' ').replace('\r', ' '));
        cleaned = EMAIL_PATTERN.matcher(cleaned).replaceAll("[EMAIL_REDACTED]");
        cleaned = PHONE_PATTERN.matcher(cleaned).replaceAll("[PHONE_REDACTED]");
        cleaned = HEX_SECRET_PATTERN.matcher(cleaned).replaceAll("[HEX_REDACTED]");
        if (cleaned.length() > MAX_MESSAGE_CHARS) {
            cleaned = cleaned.substring(0, MAX_MESSAGE_CHARS) + "…";
        }
        return cleaned;
    }

    private static String simpleExceptionName(String fqcn) {
        if (fqcn == null || fqcn.isEmpty()) return "RuntimeException";
        int dot = fqcn.lastIndexOf('.');
        return dot >= 0 && dot + 1 < fqcn.length() ? fqcn.substring(dot + 1) : fqcn;
    }

    private static String safeString(String s) {
        return s == null ? "" : s.trim();
    }
}
