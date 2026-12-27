package com.streamforge.cloudstream;

import android.app.ActivityManager;
import android.content.Context;
import android.content.res.AssetManager;
import android.os.SystemClock;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Self-contained offline Japanese speech recognizer backed by Sherpa-ONNX +
 * quantized SenseVoice-Small INT8 (works on Android 11, 12, 13, 14+ without
 * requiring Google SpeechRecognizer or microphone permissions).
 *
 * Uses reflection against com.k2fsa.sherpa.onnx.* (verified against
 * sherpa-onnx-1.12.0.aar) so compilation remains decoupled and runtime JNI
 * executes natively at full speed with numThreads=2 for cool thermals.
 *
 * Model weights (~226 MB) are downloaded on-demand to app-private filesDir with
 * atomic temp-file swap, dual-mirror failover (hf-mirror.com + huggingface.co),
 * live progress callbacks, cancellation, and 1-tap deletion.
 */
public final class SherpaLocalRecognizer {
    public interface DownloadListener {
        void onDownloadStateChanged(boolean downloading, int progress, boolean downloaded, String statusMessage);
    }

    public static final String PRECISION_INT8 = "int8";
    public static final String PRECISION_FP32 = "fp32";

    // Official FunAudioLLM SenseVoiceSmall (2024-07-17) — exact same model as Cloud SenseVoice.
    // NOTE: Do NOT use 2025-09-09 (WSYue-ASR), which was fine-tuned on 21,800h Cantonese and degrades Japanese.
    private static final String MODEL_SUBDIR = "subtitle-models/sensevoice-ja-official-20240717";
    private static final String LEGACY_MODEL_SUBDIR = "subtitle-models/sensevoice";
    private static final String MODEL_FILE_NAME_INT8 = "model.int8.onnx";
    private static final String MODEL_FILE_NAME_FP32 = "model.onnx";
    private static final String TOKENS_FILE_NAME = "tokens.txt";
    private static final long MIN_MODEL_BYTES_INT8 = 180L * 1024L * 1024L;
    private static final long MIN_MODEL_BYTES_FP32 = 750L * 1024L * 1024L;
    private static final long MIN_TOKENS_BYTES = 100L * 1024L;
    private static final long ESTIMATED_TOTAL_BYTES_INT8 = 239_549_735L;
    private static final long ESTIMATED_TOTAL_BYTES_FP32 = 938_000_000L;

    private static final String[] TOKENS_URLS = new String[]{
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt",
            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt"
    };
    private static final String[] MODEL_URLS_INT8 = new String[]{
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx",
            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx"
    };
    private static final String[] MODEL_URLS_FP32 = new String[]{
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.onnx",
            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.onnx"
    };

    private static final Pattern SENSEVOICE_TAG_PATTERN = Pattern.compile("<\\|[^|>]*\\|>");
    private static final Pattern BRACKET_QUOTE_PUNCT_PATTERN = Pattern.compile(
            "[\"'`‘’“”«»‹›「」『』（）()【】《》〈〉〔〕［］\\[\\]｛｝{}｢｣]+"
    );
    private static final Pattern SEPARATOR_PUNCT_PATTERN = Pattern.compile(
            "[。、，．！？：；…‥・･｡､‧—–―~〜,.!?;:/\\\\|@#$%^&*_+=<>\\-\\p{P}\\p{S}]+"
    );
    private static final AtomicBoolean sLegacyCleaned = new AtomicBoolean(false);

    private static final AtomicBoolean sDownloading = new AtomicBoolean(false);
    private static final AtomicBoolean sCancelRequested = new AtomicBoolean(false);
    private static volatile int sDownloadProgress = 0;
    private static volatile String sDownloadStatus = "";
    private static volatile String sDownloadingPrecision = PRECISION_INT8;
    private static volatile Thread sDownloadThread = null;
    private static final CopyOnWriteArrayList<DownloadListener> sListeners = new CopyOnWriteArrayList<>();
    private static volatile Boolean sLibraryAvailableCache = null;
    private static volatile String sLastActiveProvider = "";
    private static volatile int sLastActiveThreads = 0;
    private static volatile int sLastInferMs = 0;
    private static volatile float sLastAvgRtf = 0f;

    private final Object nativeLock = new Object();
    private Object recognizerObj = null;
    private String initializedPrecision = PRECISION_INT8;
    private String activeProvider = "cpu";
    private int activeThreads = 2;
    private float[] scratchSamples = null;
    private volatile int lastInferMs = 0;
    private volatile int lastAudioDurMs = 0;
    private volatile float lastRtf = 0f;
    private volatile float avgRtf = 0f;
    private Method createStreamMethod = null;
    private Method decodeMethod = null;
    private Method getResultMethod = null;
    private Method releaseRecognizerMethod = null;
    private Method acceptWaveformMethod = null;
    private Method releaseStreamMethod = null;
    private Method getTextMethod = null;
    private volatile String lastInitError = "";

    public static String normalizePrecision(String raw) {
        if (PRECISION_FP32.equalsIgnoreCase(raw)) return PRECISION_FP32;
        return PRECISION_INT8;
    }

    public static void addDownloadListener(DownloadListener listener) {
        if (listener != null && !sListeners.contains(listener)) {
            sListeners.add(listener);
        }
    }

    public static void removeDownloadListener(DownloadListener listener) {
        if (listener != null) {
            sListeners.remove(listener);
        }
    }

    private static void notifyDownloadListeners(Context ctx, String statusMessage) {
        sDownloadStatus = statusMessage != null ? statusMessage : "";
        boolean dl = sDownloading.get();
        int prog = sDownloadProgress;
        boolean ready = ctx != null && isModelDownloaded(ctx);
        for (DownloadListener l : sListeners) {
            try {
                l.onDownloadStateChanged(dl, prog, ready, sDownloadStatus);
            } catch (Exception ignored) {
            }
        }
    }

    public static boolean isLibraryAvailable() {
        Boolean cached = sLibraryAvailableCache;
        if (cached != null) return cached;
        boolean ok;
        try {
            Class.forName("com.k2fsa.sherpa.onnx.OfflineRecognizer");
            Class.forName("com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig");
            ok = true;
        } catch (Throwable ignored) {
            ok = false;
        }
        sLibraryAvailableCache = ok;
        return ok;
    }

    public static File getModelDir(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), MODEL_SUBDIR);
    }

    public static File getModelFile(Context context) {
        return getModelFile(context, PRECISION_INT8);
    }

    public static File getModelFile(Context context, String precision) {
        String p = normalizePrecision(precision);
        return new File(getModelDir(context), PRECISION_FP32.equals(p) ? MODEL_FILE_NAME_FP32 : MODEL_FILE_NAME_INT8);
    }

    public static File getTokensFile(Context context) {
        return new File(getModelDir(context), TOKENS_FILE_NAME);
    }

    private static long minBytesForPrecision(String precision) {
        return PRECISION_FP32.equals(normalizePrecision(precision)) ? MIN_MODEL_BYTES_FP32 : MIN_MODEL_BYTES_INT8;
    }

    private static long estimatedBytesForPrecision(String precision) {
        return PRECISION_FP32.equals(normalizePrecision(precision)) ? ESTIMATED_TOTAL_BYTES_FP32 : ESTIMATED_TOTAL_BYTES_INT8;
    }

    private static void cleanupLegacyCantoneseModelIfPresent(Context context) {
        if (context == null || !sLegacyCleaned.compareAndSet(false, true)) return;
        try {
            File legacyDir = new File(context.getApplicationContext().getFilesDir(), LEGACY_MODEL_SUBDIR);
            if (legacyDir.isDirectory()) {
                File[] files = legacyDir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
                //noinspection ResultOfMethodCallIgnored
                legacyDir.delete();
            }
        } catch (Exception ignored) {
        }
    }

    public static boolean isModelDownloaded(Context context) {
        return isModelDownloaded(context, PRECISION_INT8) || isModelDownloaded(context, PRECISION_FP32);
    }

    public static boolean isModelDownloaded(Context context, String precision) {
        if (context == null) return false;
        cleanupLegacyCantoneseModelIfPresent(context);
        File model = getModelFile(context, precision);
        File tokens = getTokensFile(context);
        return model.isFile() && model.length() >= minBytesForPrecision(precision)
                && tokens.isFile() && tokens.length() >= MIN_TOKENS_BYTES;
    }

    public static long getDownloadedSizeBytes(Context context) {
        if (context == null) return 0L;
        long total = 0L;
        File int8 = getModelFile(context, PRECISION_INT8);
        File fp32 = getModelFile(context, PRECISION_FP32);
        File tokens = getTokensFile(context);
        if (int8.isFile()) total += int8.length();
        if (fp32.isFile()) total += fp32.length();
        if (tokens.isFile()) total += tokens.length();
        return total;
    }

    public static long getDownloadedSizeBytes(Context context, String precision) {
        if (context == null) return 0L;
        long total = 0L;
        File model = getModelFile(context, precision);
        File tokens = getTokensFile(context);
        if (model.isFile()) total += model.length();
        if (tokens.isFile()) total += tokens.length();
        return total;
    }

    public static String getDownloadingPrecision() {
        return sDownloadingPrecision;
    }

    public static boolean isDownloading() {
        return sDownloading.get();
    }

    public static int getDownloadProgress() {
        return sDownloadProgress;
    }

    public static String getDownloadStatus() {
        return sDownloadStatus != null ? sDownloadStatus : "";
    }

    public static void cancelDownload(Context context) {
        sCancelRequested.set(true);
        Thread t = sDownloadThread;
        if (t != null) {
            t.interrupt();
        }
        notifyDownloadListeners(context, "已取消下载");
    }

    public static boolean deleteModel(Context context) {
        return deleteModel(context, null);
    }

    public static boolean deleteModel(Context context, String precisionOrNullForAll) {
        if (context == null) return false;
        cancelDownload(context);
        sLegacyCleaned.set(false);
        cleanupLegacyCantoneseModelIfPresent(context);
        File dir = getModelDir(context);
        boolean ok = true;
        if (precisionOrNullForAll != null && !precisionOrNullForAll.trim().isEmpty()) {
            String p = normalizePrecision(precisionOrNullForAll);
            File target = getModelFile(context, p);
            if (target.isFile() && !target.delete()) {
                ok = false;
            }
            // Keep tokens.txt if the other precision weight is still installed
            String other = PRECISION_FP32.equals(p) ? PRECISION_INT8 : PRECISION_FP32;
            if (!isModelDownloaded(context, other)) {
                File tokens = getTokensFile(context);
                if (tokens.isFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    tokens.delete();
                }
            }
            sDownloadProgress = 0;
            notifyDownloadListeners(context, "已清理 SenseVoice " + (PRECISION_FP32.equals(p) ? "FP32" : "INT8") + " 模型");
            return ok;
        }
        if (dir.isDirectory()) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!f.delete()) {
                        ok = false;
                    }
                }
            }
        }
        sDownloadProgress = 0;
        notifyDownloadListeners(context, "已清理本地日语模型");
        return ok;
    }

    public static boolean startModelDownload(final Context context) {
        return startModelDownload(context, PRECISION_INT8);
    }

    public static boolean startModelDownload(final Context context, final String rawPrecision) {
        if (context == null) return false;
        final String precision = normalizePrecision(rawPrecision);
        final boolean isFp32 = PRECISION_FP32.equals(precision);
        final String label = isFp32 ? "FP32 (~894MB)" : "INT8 (~228MB)";
        final Context appCtx = context.getApplicationContext();
        if (isModelDownloaded(appCtx, precision)) {
            sDownloadProgress = 100;
            notifyDownloadListeners(appCtx, "离线日语模型 " + label + " 已就绪");
            return true;
        }
        if (!sDownloading.compareAndSet(false, true)) {
            return true;
        }
        sDownloadingPrecision = precision;
        sCancelRequested.set(false);
        sDownloadProgress = 0;
        notifyDownloadListeners(appCtx, "正在连接模型镜像源...");

        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    File dir = getModelDir(appCtx);
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw new IOException("无法创建模型存储目录");
                    }
                    File tokensFile = getTokensFile(appCtx);
                    if (!tokensFile.isFile() || tokensFile.length() < MIN_TOKENS_BYTES) {
                        notifyDownloadListeners(appCtx, "正在下载词表 (tokens.txt)...");
                        downloadWithMirrors(TOKENS_URLS, tokensFile, MIN_TOKENS_BYTES, 320_000L, 0, 2, label, appCtx);
                    }
                    if (sCancelRequested.get()) {
                        notifyDownloadListeners(appCtx, "已取消下载");
                        return;
                    }
                    File modelFile = getModelFile(appCtx, precision);
                    long minBytes = minBytesForPrecision(precision);
                    long estBytes = estimatedBytesForPrecision(precision);
                    String[] urls = isFp32 ? MODEL_URLS_FP32 : MODEL_URLS_INT8;
                    if (!modelFile.isFile() || modelFile.length() < minBytes) {
                        notifyDownloadListeners(appCtx, "正在下载 SenseVoice " + label + "...");
                        downloadWithMirrors(urls, modelFile, minBytes, estBytes, 2, 98, label, appCtx);
                    }
                    if (sCancelRequested.get()) {
                        notifyDownloadListeners(appCtx, "已取消下载");
                        return;
                    }
                    sDownloadProgress = 100;
                    sDownloading.set(false);
                    notifyDownloadListeners(appCtx, "SenseVoice " + label + " 已就绪，正在启动本地识别...");
                } catch (Exception e) {
                    sDownloading.set(false);
                    String msg = sCancelRequested.get()
                            ? "已取消下载"
                            : ("模型下载失败：" + (e.getMessage() != null ? e.getMessage() : "网络异常"));
                    notifyDownloadListeners(appCtx, msg);
                } finally {
                    sDownloading.set(false);
                    sDownloadThread = null;
                }
            }
        }, "sf-sherpa-model-dl");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        sDownloadThread = t;
        t.start();
        return true;
    }

    private static void downloadWithMirrors(
            String[] urls,
            File destFile,
            long minValidBytes,
            long estimatedBytes,
            int basePercent,
            int spanPercent,
            String label,
            Context appCtx
    ) throws IOException {
        IOException lastErr = null;
        File tmpFile = new File(destFile.getParentFile(), destFile.getName() + ".tmp");
        for (int i = 0; i < urls.length; i++) {
            if (sCancelRequested.get()) {
                throw new IOException("已取消");
            }
            String urlStr = urls[i];
            if (i > 0) {
                notifyDownloadListeners(appCtx, "正在切换备用镜像源下载...");
            }
            try {
                downloadSingleFile(urlStr, tmpFile, minValidBytes, estimatedBytes, basePercent, spanPercent, label, appCtx);
                if (destFile.exists() && !destFile.delete()) {
                    throw new IOException("无法覆盖旧模型文件");
                }
                if (!tmpFile.renameTo(destFile)) {
                    throw new IOException("模型文件保存失败");
                }
                return;
            } catch (IOException ex) {
                lastErr = ex;
                if (sCancelRequested.get()) {
                    //noinspection ResultOfMethodCallIgnored
                    tmpFile.delete();
                    throw ex;
                }
            }
        }
        if (lastErr != null) throw lastErr;
        throw new IOException("所有镜像源下载失败");
    }

    private static void downloadSingleFile(
            String initialUrl,
            File tmpFile,
            long minValidBytes,
            long estimatedBytes,
            int basePercent,
            int spanPercent,
            String label,
            Context appCtx
    ) throws IOException {
        long existingBytes = tmpFile.isFile() ? tmpFile.length() : 0L;
        HttpURLConnection conn = openWithRedirects(initialUrl, existingBytes);
        try {
            int code = conn.getResponseCode();
            boolean resuming = (code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L);
            if (code == 416) {
                // Range not satisfiable -> restart cleanly
                conn.disconnect();
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
                existingBytes = 0L;
                conn = openWithRedirects(initialUrl, 0L);
                code = conn.getResponseCode();
                resuming = false;
            }
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }

            long contentLen = getContentLengthLongCompat(conn);
            long totalBytes;
            if (resuming && contentLen > 0L) {
                totalBytes = existingBytes + contentLen;
            } else if (contentLen > 0L) {
                totalBytes = contentLen;
            } else {
                totalBytes = estimatedBytes;
            }

            long downloaded = resuming ? existingBytes : 0L;
            InputStream in = new BufferedInputStream(conn.getInputStream(), 32768);
            BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(tmpFile, resuming), 32768);
            try {
                byte[] buf = new byte[32768];
                int n;
                long lastReportMs = 0L;
                int lastReportedPct = -1;
                while ((n = in.read(buf)) != -1) {
                    if (sCancelRequested.get() || Thread.currentThread().isInterrupted()) {
                        throw new IOException("已取消");
                    }
                    out.write(buf, 0, n);
                    downloaded += n;
                    long now = System.currentTimeMillis();
                    int pct = basePercent + (int) Math.min(spanPercent, Math.round((downloaded * (double) spanPercent) / Math.max(1L, totalBytes)));
                    if (pct != lastReportedPct && (now - lastReportMs >= 260L || pct == basePercent + spanPercent)) {
                        lastReportMs = now;
                        lastReportedPct = pct;
                        sDownloadProgress = Math.max(0, Math.min(99, pct));
                        if (minValidBytes >= MIN_MODEL_BYTES_INT8) {
                            double doneMb = downloaded / (1024.0 * 1024.0);
                            double totMb = totalBytes / (1024.0 * 1024.0);
                            notifyDownloadListeners(
                                    appCtx,
                                    String.format(Locale.US, "下载 %s %d%% (%.1f/%.0f MB)", label, sDownloadProgress, doneMb, totMb)
                            );
                        }
                    }
                }
                out.flush();
            } finally {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }

            if (tmpFile.length() < minValidBytes) {
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
                throw new IOException("下载文件不完整");
            }
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openWithRedirects(String initialUrl, long rangeOffset) throws IOException {
        String current = initialUrl;
        for (int hops = 0; hops < 6; hops++) {
            URL u = new URL(current);
            HttpURLConnection conn = ProxyRouter.openConnection(u, true);
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(25000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept", "*/*");
            if (rangeOffset > 0L) {
                conn.setRequestProperty("Range", "bytes=" + rangeOffset + "-");
            }
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307
                    || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.trim().isEmpty()) {
                    throw new IOException("重定向缺少目标地址");
                }
                current = new URL(u, loc.trim()).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("重定向次数过多");
    }

    private static long getContentLengthLongCompat(HttpURLConnection conn) {
        try {
            String raw = conn.getHeaderField("Content-Length");
            if (raw != null && !raw.trim().isEmpty()) {
                return Long.parseLong(raw.trim());
            }
        } catch (Exception ignored) {
        }
        return conn.getContentLength();
    }

    public static String getLastActiveProvider() {
        return sLastActiveProvider != null ? sLastActiveProvider : "";
    }

    public static int getLastActiveThreads() {
        return sLastActiveThreads;
    }

    public static int getLastInferMsStatic() {
        return sLastInferMs;
    }

    public static float getLastAvgRtfStatic() {
        return sLastAvgRtf;
    }

    public static long getDeviceTotalRamMb(Context context) {
        if (context == null) return 0L;
        try {
            ActivityManager am = (ActivityManager) context.getApplicationContext().getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return 0L;
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return Math.max(0L, mi.totalMem / (1024L * 1024L));
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static boolean isLowRamForFp32(Context context) {
        if (context == null) return false;
        try {
            ActivityManager am = (ActivityManager) context.getApplicationContext().getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return false;
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            long totalMb = mi.totalMem / (1024L * 1024L);
            long availMb = mi.availMem / (1024L * 1024L);
            return mi.lowMemory || (totalMb > 0L && totalMb < 5500L) || (availMb > 0L && availMb < 1400L);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int computeOptimalThreads(String precision, int cpuCores) {
        int cores = Math.max(2, cpuCores);
        boolean isFp32 = PRECISION_FP32.equals(normalizePrecision(precision));
        // On Android big.LITTLE SoCs, exceeding 4 threads spills onto LITTLE cores and adds barrier spin overhead.
        if (isFp32) {
            if (cores >= 8) return 4;
            if (cores >= 6) return 3;
            return 2;
        }
        if (cores >= 8) return 3;
        if (cores >= 6) return 3;
        return 2;
    }

    public String getLastInitError() {
        return lastInitError != null ? lastInitError : "";
    }

    public boolean isInitialized() {
        synchronized (nativeLock) {
            return recognizerObj != null;
        }
    }

    public String getInitializedPrecision() {
        synchronized (nativeLock) {
            return initializedPrecision;
        }
    }

    public String getActiveProvider() {
        synchronized (nativeLock) {
            return activeProvider;
        }
    }

    public int getActiveThreads() {
        synchronized (nativeLock) {
            return activeThreads;
        }
    }

    public int getLastInferMs() {
        return lastInferMs;
    }

    public int getLastAudioDurMs() {
        return lastAudioDurMs;
    }

    public float getLastRtf() {
        return lastRtf;
    }

    public float getAvgRtf() {
        return avgRtf;
    }

    public boolean initIfReady(Context context) {
        return initIfReady(context, PRECISION_INT8);
    }

    public boolean initIfReady(Context context, String requestedPrecision) {
        String desired = normalizePrecision(requestedPrecision);
        // If requested precision isn't downloaded yet but the other precision is, use what's available
        String effective = isModelDownloaded(context, desired)
                ? desired
                : (isModelDownloaded(context, PRECISION_INT8) ? PRECISION_INT8 : (isModelDownloaded(context, PRECISION_FP32) ? PRECISION_FP32 : desired));
        synchronized (nativeLock) {
            if (recognizerObj != null && effective.equals(initializedPrecision)) return true;
            if (recognizerObj != null) {
                release();
            }
            lastInitError = "";
            if (!isLibraryAvailable()) {
                lastInitError = "当前安装包未包含 Sherpa-ONNX 离线库";
                return false;
            }
            if (!isModelDownloaded(context, effective)) {
                lastInitError = "尚未下载离线日语模型";
                return false;
            }
            try {
                File modelFile = getModelFile(context, effective);
                File tokensFile = getTokensFile(context);
                boolean isFp32 = PRECISION_FP32.equals(effective);
                int threads = computeOptimalThreads(effective, Runtime.getRuntime().availableProcessors());

                // For FP32 (894MB) try XNNPACK first for faster ARM NEON FP32 kernels, falling back cleanly to CPU.
                // For INT8 (228MB) prefer CPU directly so ONNX Runtime uses optimized quantized MLAS kernels.
                String[] providerCandidates = isFp32
                        ? new String[]{"xnnpack", "cpu"}
                        : new String[]{"cpu"};

                Throwable lastProviderErr = null;
                for (String candidate : providerCandidates) {
                    Object createdRec = null;
                    Method cStream = null;
                    Method dec = null;
                    Method gRes = null;
                    Method rRec = null;
                    Method aWave = null;
                    Method rStream = null;
                    Method gText = null;
                    try {
                        Class<?> svCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig");
                        Object svCfg = svCls.getDeclaredConstructor().newInstance();
                        svCls.getMethod("setModel", String.class).invoke(svCfg, modelFile.getAbsolutePath());
                        svCls.getMethod("setLanguage", String.class).invoke(svCfg, "ja");
                        // Disable ITN so SenseVoice neither injects punctuation nor converts spoken numbers to Chinese numerals
                        svCls.getMethod("setUseInverseTextNormalization", boolean.class).invoke(svCfg, false);

                        Class<?> modelCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineModelConfig");
                        Object modelCfg = modelCls.getDeclaredConstructor().newInstance();
                        modelCls.getMethod("setSenseVoice", svCls).invoke(modelCfg, svCfg);
                        modelCls.getMethod("setTokens", String.class).invoke(modelCfg, tokensFile.getAbsolutePath());
                        modelCls.getMethod("setNumThreads", int.class).invoke(modelCfg, threads);
                        modelCls.getMethod("setProvider", String.class).invoke(modelCfg, candidate);
                        modelCls.getMethod("setDebug", boolean.class).invoke(modelCfg, false);

                        Class<?> recCfgCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineRecognizerConfig");
                        Object recCfg = recCfgCls.getDeclaredConstructor().newInstance();
                        recCfgCls.getMethod("setModelConfig", modelCls).invoke(recCfg, modelCfg);
                        recCfgCls.getMethod("setDecodingMethod", String.class).invoke(recCfg, "greedy_search");

                        Class<?> recCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineRecognizer");
                        Constructor<?> ctor = recCls.getConstructor(AssetManager.class, recCfgCls);
                        createdRec = ctor.newInstance(null, recCfg);

                        Class<?> streamCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineStream");
                        Class<?> resultCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineRecognizerResult");

                        cStream = recCls.getMethod("createStream");
                        dec = recCls.getMethod("decode", streamCls);
                        gRes = recCls.getMethod("getResult", streamCls);
                        rRec = recCls.getMethod("release");
                        aWave = streamCls.getMethod("acceptWaveform", float[].class, int.class);
                        rStream = streamCls.getMethod("release");
                        gText = resultCls.getMethod("getText");

                        // Pre-warm ONNX Runtime arena & kernels on a tiny 0.35s silent buffer so the first line never stalls.
                        Object warmStream = null;
                        try {
                            warmStream = cStream.invoke(createdRec);
                            if (warmStream != null) {
                                float[] warmPcm = new float[5600];
                                aWave.invoke(warmStream, warmPcm, 16000);
                                dec.invoke(createdRec, warmStream);
                            }
                        } catch (Throwable warmErr) {
                            if ("xnnpack".equals(candidate)) {
                                throw warmErr;
                            }
                        } finally {
                            if (warmStream != null) {
                                try {
                                    rStream.invoke(warmStream);
                                } catch (Throwable ignored) {
                                }
                            }
                        }

                        recognizerObj = createdRec;
                        createStreamMethod = cStream;
                        decodeMethod = dec;
                        getResultMethod = gRes;
                        releaseRecognizerMethod = rRec;
                        acceptWaveformMethod = aWave;
                        releaseStreamMethod = rStream;
                        getTextMethod = gText;
                        initializedPrecision = effective;
                        activeProvider = candidate;
                        activeThreads = threads;
                        avgRtf = 0f;
                        lastRtf = 0f;
                        lastInferMs = 0;
                        sLastActiveProvider = candidate;
                        sLastActiveThreads = threads;
                        sLastAvgRtf = 0f;
                        sLastInferMs = 0;
                        return true;
                    } catch (Throwable pt) {
                        lastProviderErr = pt;
                        if (createdRec != null && rRec != null) {
                            try {
                                rRec.invoke(createdRec);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }

                Throwable cause = (lastProviderErr != null && lastProviderErr.getCause() != null)
                        ? lastProviderErr.getCause()
                        : lastProviderErr;
                lastInitError = cause != null && cause.getMessage() != null
                        ? cause.getMessage()
                        : (cause != null ? cause.getClass().getSimpleName() : "初始化失败");
                release();
                return false;
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                lastInitError = cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
                release();
                return false;
            }
        }
    }

    public String transcribe16kPcm16(byte[] pcm16Le) {
        if (pcm16Le == null || pcm16Le.length < 3200) return "";
        int sampleCount = pcm16Le.length / 2;

        // Prepend 80ms & append 160ms silence so SenseVoice LFR-7 stacking never clips boundary morae
        final int padHead = 1280;
        final int padTail = 2560;
        final int totalLen = padHead + sampleCount + padTail;
        final int audioDurMs = Math.max(100, (sampleCount * 1000) / 16000);

        synchronized (nativeLock) {
            if (recognizerObj == null || createStreamMethod == null) return "";

            float[] buf = scratchSamples;
            if (buf == null || buf.length < totalLen) {
                buf = new float[Math.max(totalLen, 16000 * 5)];
                scratchSamples = buf;
            }
            for (int i = 0; i < padHead; i++) buf[i] = 0f;
            for (int i = padHead + sampleCount; i < totalLen; i++) buf[i] = 0f;

            // Single-pass decode + mean (DC) + peak detection (cache-friendly, zero extra allocation)
            double meanSum = 0.0;
            float maxAbs = 0f;
            int outIdx = padHead;
            for (int i = 0; i < sampleCount; i++) {
                int bi = i << 1;
                short s = (short) ((pcm16Le[bi + 1] << 8) | (pcm16Le[bi] & 0xFF));
                float v = s * (1.0f / 32768.0f);
                buf[outIdx++] = v;
                meanSum += v;
                float a = v < 0f ? -v : v;
                if (a > maxAbs) maxAbs = a;
            }

            float dcOffset = (float) (meanSum / Math.max(1, sampleCount));
            boolean removeDc = dcOffset > 0.004f || dcOffset < -0.004f;
            float estPeak = maxAbs + (removeDc ? Math.abs(dcOffset) : 0f);
            boolean applyAgc = estPeak > 0.015f && estPeak < 0.65f;

            if (removeDc || applyAgc) {
                float gain = 1.0f;
                if (applyAgc) {
                    // Quick exact peak when DC is removed, else reuse measured maxAbs
                    float peak = maxAbs;
                    if (removeDc) {
                        peak = 0f;
                        for (int i = padHead; i < padHead + sampleCount; i++) {
                            float v = buf[i] - dcOffset;
                            buf[i] = v;
                            float a = v < 0f ? -v : v;
                            if (a > peak) peak = a;
                        }
                        removeDc = false;
                    }
                    if (peak > 0.015f && peak < 0.65f) {
                        gain = Math.min(3.2f, 0.72f / peak);
                    }
                }
                if (removeDc || gain != 1.0f) {
                    for (int i = padHead; i < padHead + sampleCount; i++) {
                        float v = (removeDc ? (buf[i] - dcOffset) : buf[i]) * gain;
                        if (v > 0.99f) v = 0.99f;
                        else if (v < -0.99f) v = -0.99f;
                        buf[i] = v;
                    }
                }
            }

            // Note: pass exact-length slice only if scratch buffer is substantially larger (>15% slack)
            float[] waveform = buf;
            if (buf.length > totalLen + 1600) {
                waveform = new float[totalLen];
                System.arraycopy(buf, 0, waveform, 0, totalLen);
            }

            Object stream = null;
            long t0 = SystemClock.elapsedRealtime();
            try {
                stream = createStreamMethod.invoke(recognizerObj);
                if (stream == null) return "";
                acceptWaveformMethod.invoke(stream, waveform, 16000);
                decodeMethod.invoke(recognizerObj, stream);
                Object result = getResultMethod.invoke(recognizerObj, stream);
                String raw = result != null ? (String) getTextMethod.invoke(result) : "";

                int inferMs = (int) Math.max(1L, SystemClock.elapsedRealtime() - t0);
                float rtf = (float) inferMs / (float) audioDurMs;
                lastInferMs = inferMs;
                lastAudioDurMs = audioDurMs;
                lastRtf = rtf;
                float nextAvg = avgRtf > 0f ? (avgRtf * 0.65f + rtf * 0.35f) : rtf;
                avgRtf = nextAvg;
                sLastInferMs = inferMs;
                sLastAvgRtf = nextAvg;

                return cleanSenseVoiceText(raw);
            } catch (Throwable ignored) {
                return "";
            } finally {
                if (stream != null && releaseStreamMethod != null) {
                    try {
                        releaseStreamMethod.invoke(stream);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    public void release() {
        synchronized (nativeLock) {
            Object rec = recognizerObj;
            Method rel = releaseRecognizerMethod;
            recognizerObj = null;
            createStreamMethod = null;
            decodeMethod = null;
            getResultMethod = null;
            releaseRecognizerMethod = null;
            acceptWaveformMethod = null;
            releaseStreamMethod = null;
            getTextMethod = null;
            scratchSamples = null;
            if (rec != null && rel != null) {
                try {
                    rel.invoke(rec);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static String stripSubtitlePunctuation(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String noTags = SENSEVOICE_TAG_PATTERN.matcher(raw).replaceAll(" ");
        StringBuilder sb = new StringBuilder(noTags.length());
        for (int i = 0; i < noTags.length(); i++) {
            char c = noTags.charAt(i);
            if (Character.isSurrogate(c) || (c >= '\u2600' && c <= '\u27BF')) {
                continue;
            }
            sb.append(c);
        }
        // Preserve Katakana prolonged sound mark 'ー' (U+30FC) while removing all brackets, quotes, and punctuation
        String step1 = BRACKET_QUOTE_PUNCT_PATTERN.matcher(sb.toString()).replaceAll("");
        String step2 = SEPARATOR_PUNCT_PATTERN.matcher(step1).replaceAll(" ");
        return step2
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String cleanSenseVoiceText(String raw) {
        String cleaned = stripSubtitlePunctuation(raw);
        if (cleaned.isEmpty()) return "";
        String low = cleaned.toLowerCase(Locale.ROOT);
        if (low.contains("subtitles by")
                || low.contains("amara")
                || low.contains("thank you for watching")
                || low.contains("thanks for watching")
                || cleaned.contains("ご視聴ありがとう")
                || cleaned.contains("チャンネル登録")) {
            return "";
        }
        String compact = cleaned.replace(" ", "");
        if (compact.length() <= 1) {
            return "";
        }
        return cleaned;
    }
}
