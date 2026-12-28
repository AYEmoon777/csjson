package com.streamforge.cloudstream;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * OpenASR SenseVoice-Small (.oasr quantized runtime pack) local speech recognizer.
 *
 * Official HuggingFace repository: https://huggingface.co/OpenASR/sensevoice-small
 * Native Rust FFI runtime: https://github.com/QuintinShaw/openasr (libopenasr_jni.so)
 *
 * Supported quantizations (verified exact file names & sizes):
 * - q4_k: sensevoice-small-q4_k.oasr (~130.0 MB, ultra-compact, fastest RAM bandwidth)
 * - q8_0: sensevoice-small-q8_0.oasr (~240.8 MB, balanced quality & speed)
 * - fp16: sensevoice-small-fp16.oasr (~448.4 MB, near-lossless half precision)
 *
 * Safe native loading: probes System.loadLibrary("openasr_jni") gracefully so older/32-bit
 * APKs without libopenasr_jni.so never crash and cleanly guide or fall back to Sherpa-ONNX.
 */
public final class OpenAsrLocalRecognizer {
    public interface DownloadListener {
        void onDownloadStateChanged(boolean downloading, int progress, boolean downloaded, String statusMessage);
    }

    public static final String QUANT_Q4_K = "q4_k";
    public static final String QUANT_Q8_0 = "q8_0";
    public static final String QUANT_FP16 = "fp16";

    private static final String MODEL_SUBDIR = "subtitle-models/openasr-sensevoice-small";
    private static final String FILE_Q4_K = "sensevoice-small-q4_k.oasr";
    private static final String FILE_Q8_0 = "sensevoice-small-q8_0.oasr";
    private static final String FILE_FP16 = "sensevoice-small-fp16.oasr";

    private static final long MIN_BYTES_Q4_K = 90L * 1024L * 1024L;
    private static final long MIN_BYTES_Q8_0 = 180L * 1024L * 1024L;
    private static final long MIN_BYTES_FP16 = 360L * 1024L * 1024L;

    private static final long EST_BYTES_Q4_K = 136_320_000L;
    private static final long EST_BYTES_Q8_0 = 252_500_000L;
    private static final long EST_BYTES_FP16 = 470_180_000L;

    private static final String MIRROR_HF_CN = "https://hf-mirror.com/OpenASR/sensevoice-small/resolve/main/";
    private static final String MIRROR_HF_ORG = "https://huggingface.co/OpenASR/sensevoice-small/resolve/main/";

    private static final AtomicBoolean sDownloading = new AtomicBoolean(false);
    private static final AtomicBoolean sCancelRequested = new AtomicBoolean(false);
    private static volatile int sDownloadProgress = 0;
    private static volatile String sDownloadStatus = "";
    private static volatile String sDownloadingQuant = QUANT_Q4_K;
    private static volatile Thread sDownloadThread = null;
    private static final CopyOnWriteArrayList<DownloadListener> sListeners = new CopyOnWriteArrayList<>();
    private static volatile Boolean sLibraryAvailableCache = null;
    private static volatile String sLibraryLoadError = "";
    private static volatile Context sLastAppContext = null;
    private static final String PROBE_PREFS = "sf_native_probe_v1";
    private static final String KEY_OPENASR_PROBING = "openasr_probing";
    private static final String KEY_OPENASR_BLOCKED = "openasr_blocked";
    private static final String KEY_OPENASR_VERSION = "openasr_ver";

    private static volatile String sLastRuntimeArch = "";
    private static volatile int sLastActiveThreads = 0;
    private static volatile int sLastInferMs = 0;
    private static volatile float sLastAvgRtf = 0f;

    private final Object nativeLock = new Object();
    private long nativeHandle = 0L;
    private volatile String initializedQuant = QUANT_Q4_K;
    private volatile String activeLanguage = "ja";
    private volatile int requestedThreads = 0;
    private volatile String activeArch = "";
    private volatile int activeThreads = 0;
    private volatile float avgRtf = 0f;
    private volatile int lastInferMs = 0;
    private volatile String lastInitError = "";

    private static native long nativeCreate(String modelPath, String language, int threads);
    private static native String nativeTranscribePcm16(long handle, float[] pcm16k, String language, int threads);
    private static native String nativeGetRuntimeInfo(long handle);
    private static native void nativeRelease(long handle);

    public static String normalizeQuant(String raw) {
        if (QUANT_FP16.equalsIgnoreCase(raw)) return QUANT_FP16;
        if (QUANT_Q8_0.equalsIgnoreCase(raw)) return QUANT_Q8_0;
        return QUANT_Q4_K;
    }

    public static String getQuantLabel(String raw) {
        String q = normalizeQuant(raw);
        if (QUANT_FP16.equals(q)) return "FP16";
        if (QUANT_Q8_0.equals(q)) return "Q8_0";
        return "Q4_K";
    }

    public static String normalizeLanguage(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "ja";
        String low = raw.trim().toLowerCase(Locale.ROOT);
        if ("auto".equals(low) || "ja".equals(low) || "zh".equals(low)
                || "en".equals(low) || "ko".equals(low) || "yue".equals(low)) {
            return low;
        }
        return "ja";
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
        boolean ready = ctx != null && isAnyModelDownloaded(ctx);
        for (DownloadListener l : sListeners) {
            try {
                l.onDownloadStateChanged(dl, prog, ready, sDownloadStatus);
            } catch (Exception ignored) {
            }
        }
    }

    public static boolean isLibraryPackaged(Context context) {
        if (context == null) return false;
        try {
            Context appCtx = context.getApplicationContext();
            if (appCtx == null) appCtx = context;
            sLastAppContext = appCtx;
            String nativeDir = appCtx.getApplicationInfo().nativeLibraryDir;
            if (nativeDir == null || nativeDir.isEmpty()) return false;
            return new File(nativeDir, "libopenasr_jni.so").isFile();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLibraryAvailable() {
        return isLibraryAvailable(sLastAppContext);
    }

    public static boolean isLibraryAvailable(Context context) {
        Boolean cached = sLibraryAvailableCache;
        if (cached != null) return cached;
        Context appCtx = context != null ? context.getApplicationContext() : sLastAppContext;
        if (appCtx != null) {
            sLastAppContext = appCtx;
        }
        if (appCtx != null && !isLibraryPackaged(appCtx)) {
            sLibraryLoadError = "未打包 libopenasr_jni.so";
            sLibraryAvailableCache = false;
            return false;
        }
        SharedPreferences prefs = null;
        String currentVer = "";
        if (appCtx != null) {
            try {
                prefs = appCtx.getSharedPreferences(PROBE_PREFS, Context.MODE_PRIVATE);
                currentVer = CrashLogManager.getAppVersion(appCtx);
                String savedVer = prefs.getString(KEY_OPENASR_VERSION, "");
                if (!currentVer.equals(savedVer)) {
                    prefs.edit()
                            .putString(KEY_OPENASR_VERSION, currentVer)
                            .putBoolean(KEY_OPENASR_PROBING, false)
                            .putBoolean(KEY_OPENASR_BLOCKED, false)
                            .commit();
                } else if (prefs.getBoolean(KEY_OPENASR_BLOCKED, false) || prefs.getBoolean(KEY_OPENASR_PROBING, false)) {
                    prefs.edit()
                            .putBoolean(KEY_OPENASR_PROBING, false)
                            .putBoolean(KEY_OPENASR_BLOCKED, true)
                            .commit();
                    sLibraryLoadError = "检测到上次加载 libopenasr_jni.so 触发底层崩溃，已自动禁用以保护应用";
                    sLibraryAvailableCache = false;
                    return false;
                }
                prefs.edit()
                        .putString(KEY_OPENASR_VERSION, currentVer)
                        .putBoolean(KEY_OPENASR_PROBING, true)
                        .commit();
            } catch (Throwable ignored) {
            }
        }
        boolean ok;
        try {
            // Preload libc++_shared (and optional shared libopenasr_ffi if built in shared fallback mode)
            try {
                System.loadLibrary("c++_shared");
            } catch (Throwable ignored) {
            }
            try {
                System.loadLibrary("openasr_ffi");
            } catch (Throwable ignored) {
            }
            System.loadLibrary("openasr_jni");
            sLibraryLoadError = "";
            ok = true;
        } catch (Throwable t) {
            String msg = t.getMessage();
            sLibraryLoadError = (msg != null && !msg.trim().isEmpty())
                    ? msg.trim()
                    : t.getClass().getSimpleName();
            ok = false;
        } finally {
            if (prefs != null) {
                try {
                    prefs.edit().putBoolean(KEY_OPENASR_PROBING, false).commit();
                } catch (Throwable ignored) {
                }
            }
        }
        sLibraryAvailableCache = ok;
        return ok;
    }

    public static String getLibraryLoadError() {
        return sLibraryLoadError != null ? sLibraryLoadError : "";
    }

    public static File getModelDir(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), MODEL_SUBDIR);
    }

    private static String fileNameForQuant(String quant) {
        String q = normalizeQuant(quant);
        if (QUANT_FP16.equals(q)) return FILE_FP16;
        if (QUANT_Q8_0.equals(q)) return FILE_Q8_0;
        return FILE_Q4_K;
    }

    private static long minBytesForQuant(String quant) {
        String q = normalizeQuant(quant);
        if (QUANT_FP16.equals(q)) return MIN_BYTES_FP16;
        if (QUANT_Q8_0.equals(q)) return MIN_BYTES_Q8_0;
        return MIN_BYTES_Q4_K;
    }

    private static long estBytesForQuant(String quant) {
        String q = normalizeQuant(quant);
        if (QUANT_FP16.equals(q)) return EST_BYTES_FP16;
        if (QUANT_Q8_0.equals(q)) return EST_BYTES_Q8_0;
        return EST_BYTES_Q4_K;
    }

    public static File getModelFile(Context context, String quant) {
        return new File(getModelDir(context), fileNameForQuant(quant));
    }

    public static boolean isModelDownloaded(Context context, String quant) {
        if (context == null) return false;
        File f = getModelFile(context, quant);
        return f.isFile() && f.length() >= minBytesForQuant(quant);
    }

    public static boolean isAnyModelDownloaded(Context context) {
        return isModelDownloaded(context, QUANT_Q4_K)
                || isModelDownloaded(context, QUANT_Q8_0)
                || isModelDownloaded(context, QUANT_FP16);
    }

    public static long getDownloadedSizeBytes(Context context, String quant) {
        if (context == null) return 0L;
        File f = getModelFile(context, quant);
        return f.isFile() ? f.length() : 0L;
    }

    public static long getTotalDownloadedSizeBytes(Context context) {
        return getDownloadedSizeBytes(context, QUANT_Q4_K)
                + getDownloadedSizeBytes(context, QUANT_Q8_0)
                + getDownloadedSizeBytes(context, QUANT_FP16);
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

    public static String getDownloadingQuant() {
        return sDownloadingQuant != null ? sDownloadingQuant : QUANT_Q4_K;
    }

    public static String getLastRuntimeArch() {
        return sLastRuntimeArch != null ? sLastRuntimeArch : "";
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

    public static void cancelDownload(Context context) {
        sCancelRequested.set(true);
        Thread t = sDownloadThread;
        if (t != null) {
            t.interrupt();
        }
        notifyDownloadListeners(context, "已取消 OpenASR 下载");
    }

    public static boolean deleteModel(Context context, String quantOrNull) {
        if (context == null) return false;
        cancelDownload(context);
        if (quantOrNull != null && !quantOrNull.trim().isEmpty()) {
            String q = normalizeQuant(quantOrNull);
            File f = getModelFile(context, q);
            File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
            boolean ok = true;
            if (f.exists() && !f.delete()) ok = false;
            if (tmp.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            sDownloadProgress = 0;
            notifyDownloadListeners(context, "已清理 OpenASR " + getQuantLabel(q));
            return ok;
        }
        File dir = getModelDir(context);
        boolean ok = true;
        if (dir.isDirectory()) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!f.delete()) ok = false;
                }
            }
        }
        sDownloadProgress = 0;
        notifyDownloadListeners(context, "已清理 OpenASR 本地模型");
        return ok;
    }

    public static boolean startModelDownload(final Context context, final String quantRaw) {
        if (context == null) return false;
        final Context appCtx = context.getApplicationContext();
        final String quant = normalizeQuant(quantRaw);
        final String label = getQuantLabel(quant);
        if (isModelDownloaded(appCtx, quant)) {
            sDownloadProgress = 100;
            notifyDownloadListeners(appCtx, "OpenASR " + label + " 模型已就绪");
            return true;
        }
        if (!sDownloading.compareAndSet(false, true)) {
            return true;
        }
        sDownloadingQuant = quant;
        sCancelRequested.set(false);
        sDownloadProgress = 0;
        notifyDownloadListeners(appCtx, "正在连接 OpenASR " + label + " 镜像源...");

        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    File dir = getModelDir(appCtx);
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw new IOException("无法创建 OpenASR 模型目录");
                    }
                    String fname = fileNameForQuant(quant);
                    String[] urls = new String[]{
                            MIRROR_HF_ORG + fname,
                            MIRROR_HF_CN + fname
                    };
                    File destFile = getModelFile(appCtx, quant);
                    ModelDownloadHelper.downloadWithMirrors(
                            urls,
                            destFile,
                            minBytesForQuant(quant),
                            estBytesForQuant(quant),
                            0,
                            99,
                            sCancelRequested,
                            new ModelDownloadHelper.ProgressCallback() {
                                @Override
                                public void onProgress(int percent, long downloadedBytes, long totalBytes, double bytesPerSec, String mirrorTag, int connections) {
                                    sDownloadProgress = Math.max(0, Math.min(99, percent));
                                    double doneMb = downloadedBytes / (1024.0 * 1024.0);
                                    double totMb = totalBytes / (1024.0 * 1024.0);
                                    String spd = ModelDownloadHelper.formatSpeed(bytesPerSec);
                                    String extra = (spd.isEmpty() ? "" : (" · " + spd))
                                            + (connections > 1 ? (" · " + connections + "线程") : "")
                                            + (mirrorTag != null && !mirrorTag.isEmpty() ? (" · " + mirrorTag) : "");
                                    notifyDownloadListeners(
                                            appCtx,
                                            String.format(Locale.US, "下载 OpenASR %s %d%% (%.1f/%.1f MB%s)", label, sDownloadProgress, doneMb, totMb, extra)
                                    );
                                }

                                @Override
                                public void onStatus(String message) {
                                    notifyDownloadListeners(appCtx, "OpenASR " + label + " · " + message);
                                }
                            }
                    );
                    if (sCancelRequested.get()) {
                        notifyDownloadListeners(appCtx, "已取消 OpenASR 下载");
                        return;
                    }
                    sDownloadProgress = 100;
                    sDownloading.set(false);
                    notifyDownloadListeners(
                            appCtx,
                            isLibraryAvailable()
                                    ? ("OpenASR " + label + " 已就绪")
                                    : ("OpenASR " + label + " 模型已缓存（需新版 arm64 APK 启用原生推理）")
                    );
                } catch (Exception e) {
                    sDownloading.set(false);
                    String msg = sCancelRequested.get()
                            ? "已取消下载"
                            : ("OpenASR 下载失败：" + (e.getMessage() != null ? e.getMessage() : "网络异常"));
                    notifyDownloadListeners(appCtx, msg);
                } finally {
                    sDownloading.set(false);
                    sDownloadThread = null;
                }
            }
        }, "sf-openasr-model-dl");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        sDownloadThread = t;
        t.start();
        return true;
    }

    public void setDecodeParams(String language, int threads) {
        synchronized (nativeLock) {
            activeLanguage = normalizeLanguage(language);
            requestedThreads = Math.max(0, Math.min(6, threads));
        }
    }

    public String getInitializedQuant() {
        return initializedQuant;
    }

    public String getActiveArch() {
        return activeArch != null ? activeArch : "";
    }

    public int getActiveThreads() {
        return activeThreads;
    }

    public float getAvgRtf() {
        return avgRtf;
    }

    public int getLastInferMs() {
        return lastInferMs;
    }

    public String getLastInitError() {
        return lastInitError != null ? lastInitError : "";
    }

    public boolean isInitialized() {
        synchronized (nativeLock) {
            return nativeHandle != 0L;
        }
    }

    public boolean initIfReady(Context context, String requestedQuant, String language, int threads) {
        String desired = normalizeQuant(requestedQuant);
        String effective = isModelDownloaded(context, desired)
                ? desired
                : (isModelDownloaded(context, QUANT_Q4_K)
                ? QUANT_Q4_K
                : (isModelDownloaded(context, QUANT_Q8_0)
                ? QUANT_Q8_0
                : (isModelDownloaded(context, QUANT_FP16) ? QUANT_FP16 : desired)));
        String lang = normalizeLanguage(language);
        int clampedThreads = Math.max(0, Math.min(6, threads));

        synchronized (nativeLock) {
            activeLanguage = lang;
            requestedThreads = clampedThreads;
            if (nativeHandle != 0L && effective.equals(initializedQuant)) {
                return true;
            }
            if (nativeHandle != 0L) {
                release();
            }
            lastInitError = "";
            if (!isLibraryAvailable(context)) {
                lastInitError = "当前安装包未打包 OpenASR 原生库 (libopenasr_jni.so，仅支持 arm64-v8a)";
                return false;
            }
            if (!isModelDownloaded(context, effective)) {
                lastInitError = "尚未下载 OpenASR " + getQuantLabel(effective) + " 模型包";
                return false;
            }
            try {
                File f = getModelFile(context, effective);
                long h = nativeCreate(f.getAbsolutePath(), lang, clampedThreads);
                if (h == 0L) {
                    lastInitError = "OpenASR 模型初始化失败";
                    return false;
                }
                nativeHandle = h;
                initializedQuant = effective;
                avgRtf = 0f;
                lastInferMs = 0;
                parseAndStoreRuntimeInfo(h);
                return true;
            } catch (Throwable t) {
                lastInitError = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                nativeHandle = 0L;
                return false;
            }
        }
    }

    private void parseAndStoreRuntimeInfo(long handle) {
        try {
            String raw = nativeGetRuntimeInfo(handle);
            if (raw == null || raw.isEmpty()) return;
            String[] parts = raw.split("\\|");
            if (parts.length >= 1 && !parts[0].isEmpty()) {
                activeArch = parts[0];
                sLastRuntimeArch = parts[0];
            }
            if (parts.length >= 2) {
                try {
                    int t = Integer.parseInt(parts[1]);
                    if (t > 0) {
                        activeThreads = t;
                        sLastActiveThreads = t;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public String transcribe16kPcm16(byte[] pcm16Le, boolean keepPunctuation) {
        if (pcm16Le == null || pcm16Le.length < 3200) return "";
        int sampleCount = pcm16Le.length / 2;
        float[] samples = new float[sampleCount];
        for (int i = 0; i < sampleCount; i++) {
            int lo = pcm16Le[i * 2] & 0xFF;
            int hi = pcm16Le[i * 2 + 1];
            short s = (short) ((hi << 8) | lo);
            samples[i] = s * (1.0f / 32768.0f);
        }

        synchronized (nativeLock) {
            if (nativeHandle == 0L) return "";
            long t0 = SystemClock.elapsedRealtime();
            try {
                String raw = nativeTranscribePcm16(nativeHandle, samples, activeLanguage, requestedThreads);
                int inferMs = (int) Math.max(1L, SystemClock.elapsedRealtime() - t0);
                float audioMs = Math.max(200f, (sampleCount * 1000f) / 16000f);
                float rtf = inferMs / audioMs;
                avgRtf = avgRtf <= 0f ? rtf : (avgRtf * 0.65f + rtf * 0.35f);
                lastInferMs = inferMs;
                sLastInferMs = inferMs;
                sLastAvgRtf = avgRtf;
                if (raw == null) return "";
                return keepPunctuation
                        ? SherpaLocalRecognizer.cleanKeepPunctuation(raw)
                        : SherpaLocalRecognizer.stripSubtitlePunctuation(raw);
            } catch (Throwable ignored) {
                return "";
            }
        }
    }

    public void release() {
        synchronized (nativeLock) {
            long h = nativeHandle;
            nativeHandle = 0L;
            if (h != 0L && isLibraryAvailable()) {
                try {
                    nativeRelease(h);
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
