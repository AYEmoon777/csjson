package com.streamforge.cloudstream;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/**
 * Persistent synchronous crash & fatal error logger for Android.
 *
 * Captures:
 * - Uncaught Java/Kotlin/Chromium-JNI exceptions via Thread.setDefaultUncaughtExceptionHandler
 * - Caught critical runtime errors (WebView render crashes, Media3 fatal errors, plugin faults)
 * - Mirrored Web/JS fatal errors sent from the JS crash logger
 *
 * Writes synchronously to internal app files so logs survive immediate process death ("应用已停止").
 */
public final class CrashLogManager {
    private static final String LOG_FILE_NAME = "sf_crash_logs_v1.json";
    private static final String PREFS_NAME = "sf_crash_meta_v1";
    private static final String KEY_UNREAD_COUNT = "unread_count";
    private static final int MAX_ENTRIES = 40;
    private static final int MAX_STACK_CHARS = 12000;
    private static final int MAX_MSG_CHARS = 1000;

    private static final Object LOCK = new Object();
    private static volatile boolean sInstalled = false;
    private static volatile Context sAppContext = null;
    private static volatile Thread.UncaughtExceptionHandler sPreviousHandler = null;

    private CrashLogManager() {}

    public static void install(Context context) {
        if (context == null) return;
        final Context appCtx = context.getApplicationContext();
        if (appCtx == null) return;
        sAppContext = appCtx;
        synchronized (LOCK) {
            if (sInstalled) return;
            sInstalled = true;
            sPreviousHandler = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
                @Override
                public void uncaughtException(Thread thread, Throwable throwable) {
                    try {
                        recordThrowable(
                                appCtx,
                                "native_crash",
                                "fatal",
                                throwable != null ? throwable.getClass().getName() : "UncaughtException",
                                throwable,
                                thread != null ? thread.getName() : "unknown"
                        );
                    } catch (Throwable ignored) {
                        // Never mask the original crash
                    }
                    Thread.UncaughtExceptionHandler prev = sPreviousHandler;
                    if (prev != null && prev != this) {
                        prev.uncaughtException(thread, throwable);
                    } else {
                        android.os.Process.killProcess(android.os.Process.myPid());
                        System.exit(10);
                    }
                }
            });
        }
    }

    public static String getAppVersion(Context context) {
        if (context == null) return "";
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(context.getPackageName(), 0);
            String name = pi.versionName != null ? pi.versionName : "";
            long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? pi.getLongVersionCode()
                    : pi.versionCode;
            return name.isEmpty() ? String.valueOf(code) : (name + " (" + code + ")");
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static void recordThrowable(
            Context context,
            String source,
            String level,
            String title,
            Throwable throwable,
            String threadName
    ) {
        Context ctx = context != null ? context.getApplicationContext() : sAppContext;
        if (ctx == null) return;
        String message = "";
        String stack = "";
        if (throwable != null) {
            message = throwable.getMessage() != null ? throwable.getMessage() : throwable.toString();
            try {
                StringWriter sw = new StringWriter();
                PrintWriter pw = new PrintWriter(sw);
                throwable.printStackTrace(pw);
                pw.flush();
                stack = sw.toString();
            } catch (Throwable ignored) {
                stack = throwable.toString();
            }
        }
        String safeTitle = (title != null && !title.trim().isEmpty())
                ? title.trim()
                : (throwable != null ? throwable.getClass().getSimpleName() : "UnknownError");
        recordEntry(ctx, source, level, safeTitle, message, stack, threadName);
    }

    private static boolean isIgnorableNoise(String source, String level, String title, String message) {
        if ("fatal".equalsIgnoreCase(level) || "native_crash".equalsIgnoreCase(source)) {
            return false;
        }
        String combined = ((title != null ? title : "") + " " + (message != null ? message : "")).toLowerCase(Locale.US);
        if (combined.contains("resizeobserver loop") ||
                combined.contains("script error") ||
                combined.contains("non-error promise rejection") ||
                combined.contains("aborterror") ||
                combined.contains("the user aborted a request")) {
            return true;
        }
        return false;
    }

    public static void recordEntry(
            Context context,
            String source,
            String level,
            String title,
            String message,
            String stack,
            String threadName
    ) {
        Context ctx = context != null ? context.getApplicationContext() : sAppContext;
        if (ctx == null) return;
        String safeSource = source != null && !source.isEmpty() ? source : "native_crash";
        String safeLevel = level != null && !level.isEmpty() ? level : "fatal";
        if (isIgnorableNoise(safeSource, safeLevel, title, message)) return;
        synchronized (LOCK) {
            try {
                JSONArray existing = readArrayUnsafe(ctx);
                JSONObject entry = new JSONObject();
                String safeTitle = truncate(sanitizeSecrets(title), 160);
                String safeMsg = truncate(sanitizeSecrets(message), MAX_MSG_CHARS);
                String safeStack = truncate(sanitizeSecrets(stack), MAX_STACK_CHARS);
                DiagnosticInfo diag = analyzeCrash(safeSource, safeTitle, safeMsg, safeStack);

                entry.put("id", "an-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 6));
                entry.put("timestamp", formatIsoNow());
                entry.put("timestampMs", System.currentTimeMillis());
                entry.put("source", safeSource);
                entry.put("level", safeLevel);
                entry.put("errorCode", diag.errorCode);
                entry.put("categoryLabel", diag.categoryLabel);
                entry.put("rootLocation", diag.rootLocation);
                entry.put("rootCause", diag.rootCause);
                entry.put("title", safeTitle);
                entry.put("message", safeMsg);
                entry.put("stack", safeStack);
                entry.put("thread", threadName != null ? threadName : Thread.currentThread().getName());
                entry.put("device", buildDeviceSummary());
                entry.put("appVersion", getAppVersion(ctx));

                JSONArray next = new JSONArray();
                next.put(entry);
                int limit = Math.min(existing.length(), MAX_ENTRIES - 1);
                for (int i = 0; i < limit; i++) {
                    JSONObject item = existing.optJSONObject(i);
                    if (item != null) next.put(item);
                }

                writeArrayUnsafe(ctx, next);
                if ("fatal".equalsIgnoreCase(level) || "native_crash".equalsIgnoreCase(source) || "webview_crash".equalsIgnoreCase(source)) {
                    SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                    int cur = prefs.getInt(KEY_UNREAD_COUNT, 0);
                    prefs.edit().putInt(KEY_UNREAD_COUNT, Math.min(99, cur + 1)).commit();
                }
            } catch (Throwable ignored) {
                // Swallow to avoid secondary crash loops
            }
        }
    }

    public static JSONArray getLogs(Context context) {
        Context ctx = context != null ? context.getApplicationContext() : sAppContext;
        if (ctx == null) return new JSONArray();
        synchronized (LOCK) {
            return readArrayUnsafe(ctx);
        }
    }

    public static int getUnreadCount(Context context) {
        Context ctx = context != null ? context.getApplicationContext() : sAppContext;
        if (ctx == null) return 0;
        try {
            return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_UNREAD_COUNT, 0);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static void markRead(Context context) {
        Context ctx = context != null ? context.getApplicationContext() : sAppContext;
        if (ctx == null) return;
        try {
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_UNREAD_COUNT, 0)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static void clearLogs(Context context) {
        Context ctx = context != null ? context.getApplicationContext() : sAppContext;
        if (ctx == null) return;
        synchronized (LOCK) {
            try {
                File file = new File(ctx.getFilesDir(), LOG_FILE_NAME);
                if (file.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putInt(KEY_UNREAD_COUNT, 0)
                        .commit();
            } catch (Throwable ignored) {
            }
        }
    }

    public static String buildDeviceSummary() {
        String manufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER : "";
        String model = Build.MODEL != null ? Build.MODEL : "";
        String rel = Build.VERSION.RELEASE != null ? Build.VERSION.RELEASE : "";
        return (manufacturer + " " + model).trim() + " · Android " + rel + " (API " + Build.VERSION.SDK_INT + ")";
    }

    private static JSONArray readArrayUnsafe(Context ctx) {
        File file = new File(ctx.getFilesDir(), LOG_FILE_NAME);
        if (!file.isFile() || file.length() == 0) return new JSONArray();
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) >= 0) {
                bos.write(buf, 0, n);
            }
            String json = bos.toString(StandardCharsets.UTF_8.name());
            return new JSONArray(json);
        } catch (Throwable ignored) {
            return new JSONArray();
        } finally {
            if (fis != null) {
                try {
                    fis.close();
                } catch (Throwable ignored) {}
            }
        }
    }

    private static void writeArrayUnsafe(Context ctx, JSONArray arr) {
        File target = new File(ctx.getFilesDir(), LOG_FILE_NAME);
        File tmp = new File(ctx.getFilesDir(), LOG_FILE_NAME + ".tmp");
        FileOutputStream fos = null;
        try {
            byte[] data = arr.toString().getBytes(StandardCharsets.UTF_8);
            fos = new FileOutputStream(tmp, false);
            fos.write(data);
            fos.flush();
            try {
                fos.getFD().sync();
            } catch (Throwable ignored) {}
            fos.close();
            fos = null;
            if (!tmp.renameTo(target)) {
                // Fallback direct write
                FileOutputStream direct = new FileOutputStream(target, false);
                direct.write(data);
                direct.flush();
                try {
                    direct.getFD().sync();
                } catch (Throwable ignored) {}
                direct.close();
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Throwable ignored) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (Throwable ignored) {}
            }
        }
    }

    private static String sanitizeSecrets(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String out = raw;
        out = out.replaceAll("(?i)(authorization\\s*[:=]\\s*bearer\\s+)[a-z0-9._\\-]+", "$1[REDACTED]");
        out = out.replaceAll("(?i)(cookie\\s*[:=]\\s*)[^\\r\\n]+", "$1[REDACTED]");
        out = out.replaceAll("(?i)(token|password|secret|api[_-]?key)=([^&\\s\"']+)", "$1=[REDACTED]");
        return out;
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) return "";
        if (s.length() <= maxLen) return s;
        return s.substring(0, maxLen) + "\n...[truncated]";
    }

    private static String formatIsoNow() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date());
    }

    /**
     * Compact structured diagnostic summary derived from raw exception + stack trace:
     * - errorCode: deterministic SF-XXXX code (Module + ExceptionType + 2-digit LocationHash)
     * - categoryLabel: short Chinese fault category
     * - rootLocation: innermost app source frame (e.g. NativeParityEngines.kt:74)
     * - rootCause: deepest Caused-by exception message
     */
    public static final class DiagnosticInfo {
        public final String errorCode;
        public final String categoryLabel;
        public final String rootLocation;
        public final String rootCause;

        public DiagnosticInfo(String errorCode, String categoryLabel, String rootLocation, String rootCause) {
            this.errorCode = errorCode != null ? errorCode : "SF-9000";
            this.categoryLabel = categoryLabel != null ? categoryLabel : "运行时异常";
            this.rootLocation = rootLocation != null ? rootLocation : "";
            this.rootCause = rootCause != null ? rootCause : "";
        }
    }

    public static DiagnosticInfo analyzeCrash(String source, String title, String message, String stack) {
        String sSrc = source != null ? source.toLowerCase(Locale.US) : "";
        String sTitle = title != null ? title : "";
        String sMsg = message != null ? message : "";
        String sStack = stack != null ? stack : "";
        String combinedLower = (sSrc + " " + sTitle + " " + sMsg + " " + sStack).toLowerCase(Locale.US);

        // 1. Extract deepest "Caused by:" line if present
        String rootCause = "";
        if (!sStack.isEmpty()) {
            String[] lines = sStack.split("\\r?\\n");
            for (String rawLine : lines) {
                String trimmed = rawLine.trim();
                if (trimmed.startsWith("Caused by:")) {
                    rootCause = trimmed.substring("Caused by:".length()).trim();
                }
            }
            if (rootCause.isEmpty() && lines.length > 0) {
                rootCause = lines[0].trim();
            }
        }
        if (rootCause.isEmpty()) {
            rootCause = !sMsg.isEmpty() ? sMsg : sTitle;
        }
        if (rootCause.length() > 220) {
            rootCause = rootCause.substring(0, 220) + "...";
        }

        // 2. Extract innermost app-owned frame (File.kt:123 or File.java:123)
        // Prefer frames inside the deepest Caused-by block first, then fallback to first app frame.
        String rootLocation = extractAppLocation(sStack);

        // 3. Module digit (1=Core/UI, 2=Network/Extractor, 3=Player, 4=Subtitle/ASR, 5=Store/Sync, 6=PiP/Browser, 9=Other)
        int modDigit = 9;
        String locLower = rootLocation.toLowerCase(Locale.US);
        if (sSrc.contains("subtitle") || sSrc.contains("asr") || locLower.contains("subtitle") || locLower.contains("asr") || locLower.contains("sherpa")) {
            modDigit = 4;
        } else if (sSrc.contains("pip") || sSrc.contains("browser") || sSrc.contains("webview") || sSrc.contains("plugin") || locLower.contains("pip") || locLower.contains("browser")) {
            modDigit = 6;
        } else if (sSrc.contains("player") || locLower.contains("player") || locLower.contains("youtube") || combinedLower.contains("media3") || combinedLower.contains("exoplayer")) {
            modDigit = 3;
        } else if (sSrc.contains("store") || locLower.contains("store") || locLower.contains("keystore") || combinedLower.contains("sharedpreferences") || combinedLower.contains("jsonexception")) {
            modDigit = 5;
        } else if (combinedLower.contains("http") || combinedLower.contains("socket") || combinedLower.contains("ssl") || combinedLower.contains("proxy") || locLower.contains("extractor") || locLower.contains("parity")) {
            modDigit = 2;
        } else if (sSrc.contains("native_crash") || locLower.contains("mainactivity") || combinedLower.contains("compose")) {
            modDigit = 1;
        }

        // 4. Fault type digit + concise Chinese label
        String rcLower = rootCause.toLowerCase(Locale.US);
        int typeDigit = 0;
        String catLabel = "运行时异常";
        if (rcLower.contains("patternsyntaxexception")) {
            typeDigit = 1;
            catLabel = "正则语法异常";
        } else if (rcLower.contains("jsonexception") || rcLower.contains("numberformatexception") || rcLower.contains("parseexception")) {
            typeDigit = 1;
            catLabel = "数据解析异常";
        } else if (rcLower.contains("nullpointerexception")) {
            typeDigit = 2;
            catLabel = "空指针异常";
        } else if (rcLower.contains("illegalstateexception") || rcLower.contains("illegalargumentexception")) {
            typeDigit = 2;
            catLabel = "状态参数异常";
        } else if (rcLower.contains("exceptionininitializererror") || rcLower.contains("noclassdeffounderror") || rcLower.contains("unsatisfiedlinkerror") || rcLower.contains("nosuchmethoderror")) {
            typeDigit = 3;
            catLabel = "模块初始化异常";
        } else if (rcLower.contains("outofmemoryerror")) {
            typeDigit = 4;
            catLabel = "内存不足";
        } else if (rcLower.contains("timeout") || rcLower.contains("ioexception") || rcLower.contains("unknownhost") || rcLower.contains("ssl") || rcLower.contains("connectexception")) {
            typeDigit = 5;
            catLabel = "网络连接异常";
        } else if (rcLower.contains("securityexception") || rcLower.contains("activitynotfound")) {
            typeDigit = 6;
            catLabel = "系统权限或组件异常";
        } else if (rcLower.contains("indexoutofbounds") || rcLower.contains("concurrentmodification")) {
            typeDigit = 7;
            catLabel = "集合越界或并发异常";
        }

        // 5. Stable 2-digit location fingerprint (00..99)
        String hashSeed = !rootLocation.isEmpty() ? rootLocation : (sTitle + "|" + rootCause);
        int hash = 0;
        for (int i = 0; i < hashSeed.length(); i++) {
            hash = ((hash * 31) + hashSeed.charAt(i)) & 0x7fffffff;
        }
        int suffix = hash % 100;
        String code = String.format(Locale.US, "SF-%d%d%02d", modDigit, typeDigit, suffix);
        return new DiagnosticInfo(code, catLabel, rootLocation, rootCause);
    }

    private static String extractAppLocation(String stack) {
        if (stack == null || stack.isEmpty()) return "";
        String[] lines = stack.split("\\r?\\n");
        String firstOverall = "";
        String lastCausedByFrame = "";
        boolean afterCausedBy = false;
        for (String rawLine : lines) {
            String trimmed = rawLine.trim();
            if (trimmed.startsWith("Caused by:")) {
                afterCausedBy = true;
                lastCausedByFrame = "";
                continue;
            }
            if (trimmed.contains("com.streamforge.cloudstream.")) {
                int lp = trimmed.lastIndexOf('(');
                int rp = trimmed.lastIndexOf(')');
                if (lp >= 0 && rp > lp + 1) {
                    String loc = trimmed.substring(lp + 1, rp).trim();
                    if (!loc.isEmpty() && !"Unknown Source".equals(loc) && !loc.endsWith(":1")) {
                        if (firstOverall.isEmpty()) firstOverall = loc;
                        if (afterCausedBy && lastCausedByFrame.isEmpty()) {
                            lastCausedByFrame = loc;
                        }
                    }
                }
            }
        }
        return !lastCausedByFrame.isEmpty() ? lastCausedByFrame : firstOverall;
    }

    public static String formatCompactDigest(
            String errorCode,
            String categoryLabel,
            String rootLocation,
            String rootCause,
            String appVersion,
            String device
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("[").append(errorCode != null && !errorCode.isEmpty() ? errorCode : "SF-9000").append("] ");
        sb.append(categoryLabel != null && !categoryLabel.isEmpty() ? categoryLabel : "运行时异常");
        if (rootLocation != null && !rootLocation.isEmpty()) {
            sb.append(" · ").append(rootLocation);
        }
        if (rootCause != null && !rootCause.isEmpty()) {
            sb.append("\n根因: ").append(rootCause);
        }
        if ((appVersion != null && !appVersion.isEmpty()) || (device != null && !device.isEmpty())) {
            sb.append("\n环境: ");
            if (appVersion != null && !appVersion.isEmpty()) {
                sb.append("v").append(appVersion);
            }
            if (device != null && !device.isEmpty()) {
                if (appVersion != null && !appVersion.isEmpty()) sb.append(" · ");
                sb.append(device);
            }
        }
        return sb.toString();
    }
}
