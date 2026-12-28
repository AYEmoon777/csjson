package com.streamforge.cloudstream;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/**
 * Telegram Messenger TinyASR (https://huggingface.co/TelegramMessenger/TinyASR)
 * Japanese INT4 offline speech recognizer companion alongside Sherpa-ONNX SenseVoice.
 *
 * Key architecture facts:
 * - TinyASR distributes INT4 quantized `.tzf.gz` runtime packs (~39 MB compressed for Japanese)
 *   powered by a custom Rust/C library (`libtinyasr_jni.so`), NOT ONNX Runtime.
 * - Full-precision float32 checkpoints in the HF repo are for fine-tuning only.
 * - Runtime quality/speed control is exposed via decoding mode (`fast`, `balanced`, `accurate`),
 *   corresponding to greedy streaming pass vs full-context second-pass beam search (`beam=4`).
 * - License: GPL-3.0-or-later.
 *
 * Safe native loading: probes `System.loadLibrary("tinyasr_jni")` gracefully so APKs built
 * without the Rust/NDK library never crash and seamlessly fall back to Sherpa-ONNX SenseVoice.
 */
public final class TinyAsrLocalRecognizer {
    public interface DownloadListener {
        void onDownloadStateChanged(boolean downloading, int progress, boolean downloaded, String statusMessage);
    }

    public static final String DECODE_FAST = "fast";
    public static final String DECODE_BALANCED = "balanced";
    public static final String DECODE_ACCURATE = "accurate";

    private static final String MODEL_SUBDIR = "subtitle-models/tinyasr-ja";
    private static final String MODEL_FILE_NAME = "ja.tzf";
    private static final String VAD_FILE_NAME = "silero_vad.onnx";
    private static final String MODEL_GZ_NAME = "ja.tzf.gz";
    private static final String VAD_GZ_NAME = "silero_vad.onnx.gz";

    private static final long MIN_MODEL_GZ_BYTES = 20L * 1024L * 1024L;
    private static final long MIN_MODEL_RAW_BYTES = 20L * 1024L * 1024L;
    private static final long MIN_VAD_GZ_BYTES = 200L * 1024L;
    private static final long MIN_VAD_RAW_BYTES = 200L * 1024L;
    private static final long ESTIMATED_MODEL_GZ_BYTES = 38_764_152L;
    private static final long ESTIMATED_VAD_GZ_BYTES = 1_936_861L;

    private static final String[] MODEL_URLS = new String[]{
            "https://hf-mirror.com/TelegramMessenger/TinyASR/resolve/main/models/ja.tzf.gz",
            "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models/ja.tzf.gz"
    };
    private static final String[] VAD_URLS = new String[]{
            "https://hf-mirror.com/TelegramMessenger/TinyASR/resolve/main/models/silero_vad.onnx.gz",
            "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models/silero_vad.onnx.gz"
    };

    private static final AtomicBoolean sDownloading = new AtomicBoolean(false);
    private static final AtomicBoolean sCancelRequested = new AtomicBoolean(false);
    private static volatile int sDownloadProgress = 0;
    private static volatile String sDownloadStatus = "";
    private static volatile Thread sDownloadThread = null;
    private static final CopyOnWriteArrayList<DownloadListener> sListeners = new CopyOnWriteArrayList<>();
    private static volatile Boolean sLibraryAvailableCache = null;
    private static volatile Context sLastAppContext = null;
    private static final String PROBE_PREFS = "sf_native_probe_v1";
    private static final String KEY_TINYASR_PROBING = "tinyasr_probing";
    private static final String KEY_TINYASR_BLOCKED = "tinyasr_blocked";
    private static final String KEY_TINYASR_VERSION = "tinyasr_ver";

    private static volatile String sLastRuntimeArch = "";
    private static volatile int sLastActiveThreads = 0;
    private static volatile long sLastInferMs = 0L;
    private static volatile float sLastAvgRtf = 0f;

    private final Object nativeLock = new Object();
    private long nativeHandle = 0L;
    private volatile String activeDecodeMode = DECODE_ACCURATE;
    private volatile String activeArch = "";
    private volatile int activeThreads = 0;
    private volatile float avgRtf = 0f;
    private volatile String lastInitError = "";

    // Native JNI bridge entry points implemented by libtinyasr_jni.so (dkaraush/tinyasr Rust core).
    private static native long nativeCreate(String modelPath, String vadPath, String decodeMode);
    private static native String nativeTranscribePcm16(long handle, float[] pcm16k, String decodeMode);
    private static native String nativeGetRuntimeInfo(long handle);
    private static native void nativeRelease(long handle);

    public static String normalizeDecodeMode(String raw) {
        if (DECODE_FAST.equalsIgnoreCase(raw)) return DECODE_FAST;
        if (DECODE_BALANCED.equalsIgnoreCase(raw)) return DECODE_BALANCED;
        return DECODE_ACCURATE;
    }

    public static String getDecodeModeLabel(String raw) {
        String m = normalizeDecodeMode(raw);
        if (DECODE_FAST.equals(m)) return "极速";
        if (DECODE_BALANCED.equals(m)) return "均衡";
        return "高精度";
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

    public static boolean isLibraryPackaged(Context context) {
        if (context == null) return false;
        try {
            Context appCtx = context.getApplicationContext();
            if (appCtx == null) appCtx = context;
            sLastAppContext = appCtx;
            String nativeDir = appCtx.getApplicationInfo().nativeLibraryDir;
            if (nativeDir == null || nativeDir.isEmpty()) return false;
            return new File(nativeDir, "libtinyasr_jni.so").isFile();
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
            sLibraryAvailableCache = false;
            return false;
        }
        SharedPreferences prefs = null;
        if (appCtx != null) {
            try {
                prefs = appCtx.getSharedPreferences(PROBE_PREFS, Context.MODE_PRIVATE);
                String currentVer = CrashLogManager.getAppVersion(appCtx);
                String savedVer = prefs.getString(KEY_TINYASR_VERSION, "");
                if (!currentVer.equals(savedVer)) {
                    prefs.edit()
                            .putString(KEY_TINYASR_VERSION, currentVer)
                            .putBoolean(KEY_TINYASR_PROBING, false)
                            .putBoolean(KEY_TINYASR_BLOCKED, false)
                            .commit();
                } else if (prefs.getBoolean(KEY_TINYASR_BLOCKED, false) || prefs.getBoolean(KEY_TINYASR_PROBING, false)) {
                    prefs.edit()
                            .putBoolean(KEY_TINYASR_PROBING, false)
                            .putBoolean(KEY_TINYASR_BLOCKED, true)
                            .commit();
                    sLibraryAvailableCache = false;
                    return false;
                }
                prefs.edit()
                        .putString(KEY_TINYASR_VERSION, currentVer)
                        .putBoolean(KEY_TINYASR_PROBING, true)
                        .commit();
            } catch (Throwable ignored) {
            }
        }
        boolean ok;
        try {
            System.loadLibrary("tinyasr_jni");
            ok = true;
        } catch (Throwable ignored) {
            ok = false;
        } finally {
            if (prefs != null) {
                try {
                    prefs.edit().putBoolean(KEY_TINYASR_PROBING, false).commit();
                } catch (Throwable ignored) {
                }
            }
        }
        sLibraryAvailableCache = ok;
        return ok;
    }

    public static File getModelDir(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), MODEL_SUBDIR);
    }

    public static File getModelFile(Context context) {
        return new File(getModelDir(context), MODEL_FILE_NAME);
    }

    public static File getVadFile(Context context) {
        return new File(getModelDir(context), VAD_FILE_NAME);
    }

    public static boolean isModelDownloaded(Context context) {
        if (context == null) return false;
        File model = getModelFile(context);
        File vad = getVadFile(context);
        return model.isFile() && model.length() >= MIN_MODEL_RAW_BYTES
                && vad.isFile() && vad.length() >= MIN_VAD_RAW_BYTES;
    }

    public static long getDownloadedSizeBytes(Context context) {
        if (context == null) return 0L;
        long total = 0L;
        File model = getModelFile(context);
        File vad = getVadFile(context);
        if (model.isFile()) total += model.length();
        if (vad.isFile()) total += vad.length();
        return total;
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
        notifyDownloadListeners(context, "已取消 TinyASR 下载");
    }

    public static boolean deleteModel(Context context) {
        if (context == null) return false;
        cancelDownload(context);
        File dir = getModelDir(context);
        boolean ok = true;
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
        notifyDownloadListeners(context, "已清理 TinyASR 本地模型");
        return ok;
    }

    public static boolean startModelDownload(final Context context) {
        if (context == null) return false;
        final Context appCtx = context.getApplicationContext();
        if (isModelDownloaded(appCtx)) {
            sDownloadProgress = 100;
            notifyDownloadListeners(appCtx, "TinyASR 日语模型已就绪");
            return true;
        }
        if (!sDownloading.compareAndSet(false, true)) {
            return true;
        }
        sCancelRequested.set(false);
        sDownloadProgress = 0;
        notifyDownloadListeners(appCtx, "正在连接 TinyASR 模型镜像源...");

        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    File dir = getModelDir(appCtx);
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw new IOException("无法创建 TinyASR 模型目录");
                    }

                    File vadFile = getVadFile(appCtx);
                    if (!vadFile.isFile() || vadFile.length() < MIN_VAD_RAW_BYTES) {
                        File vadGz = new File(dir, VAD_GZ_NAME);
                        notifyDownloadListeners(appCtx, "正在下载 Silero VAD 检测模型...");
                        downloadWithMirrors(VAD_URLS, vadGz, MIN_VAD_GZ_BYTES, ESTIMATED_VAD_GZ_BYTES, 0, 8, "VAD", appCtx);
                        if (sCancelRequested.get()) {
                            //noinspection ResultOfMethodCallIgnored
                            vadGz.delete();
                            notifyDownloadListeners(appCtx, "已取消下载");
                            return;
                        }
                        notifyDownloadListeners(appCtx, "正在解压 Silero VAD...");
                        gunzipAtomic(vadGz, vadFile, MIN_VAD_RAW_BYTES);
                    }

                    File modelFile = getModelFile(appCtx);
                    if (!modelFile.isFile() || modelFile.length() < MIN_MODEL_RAW_BYTES) {
                        File modelGz = new File(dir, MODEL_GZ_NAME);
                        notifyDownloadListeners(appCtx, "正在下载 TinyASR 日语 INT4 (~39MB)...");
                        downloadWithMirrors(MODEL_URLS, modelGz, MIN_MODEL_GZ_BYTES, ESTIMATED_MODEL_GZ_BYTES, 10, 82, "TinyASR", appCtx);
                        if (sCancelRequested.get()) {
                            //noinspection ResultOfMethodCallIgnored
                            modelGz.delete();
                            notifyDownloadListeners(appCtx, "已取消下载");
                            return;
                        }
                        sDownloadProgress = 94;
                        notifyDownloadListeners(appCtx, "正在解压 TinyASR 模型包...");
                        gunzipAtomic(modelGz, modelFile, MIN_MODEL_RAW_BYTES);
                    }

                    sDownloadProgress = 100;
                    sDownloading.set(false);
                    notifyDownloadListeners(
                            appCtx,
                            isLibraryAvailable()
                                    ? "TinyASR 日语 INT4 模型已就绪"
                                    : "TinyASR 模型包已下载（需打包 libtinyasr_jni.so 后启用推理）"
                    );
                } catch (Exception e) {
                    sDownloading.set(false);
                    String msg = sCancelRequested.get()
                            ? "已取消下载"
                            : ("TinyASR 下载失败：" + (e.getMessage() != null ? e.getMessage() : "网络异常"));
                    notifyDownloadListeners(appCtx, msg);
                } finally {
                    sDownloading.set(false);
                    sDownloadThread = null;
                }
            }
        }, "sf-tinyasr-model-dl");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        sDownloadThread = t;
        t.start();
        return true;
    }

    private static void gunzipAtomic(File gzFile, File destFile, long minRawBytes) throws IOException {
        File tmpOut = new File(destFile.getParentFile(), destFile.getName() + ".tmp");
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new GZIPInputStream(new BufferedInputStream(new FileInputStream(gzFile), 32768), 32768);
            out = new BufferedOutputStream(new FileOutputStream(tmpOut, false), 32768);
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (sCancelRequested.get() || Thread.currentThread().isInterrupted()) {
                    throw new IOException("已取消");
                }
                out.write(buf, 0, n);
            }
            out.flush();
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {}
            }
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {}
            }
        }
        if (tmpOut.length() < minRawBytes) {
            //noinspection ResultOfMethodCallIgnored
            tmpOut.delete();
            throw new IOException("解压文件不完整");
        }
        if (destFile.exists() && !destFile.delete()) {
            //noinspection ResultOfMethodCallIgnored
            tmpOut.delete();
            throw new IOException("无法覆盖旧模型文件");
        }
        if (!tmpOut.renameTo(destFile)) {
            throw new IOException("保存解压模型失败");
        }
        //noinspection ResultOfMethodCallIgnored
        gzFile.delete();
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
            if (i > 0) {
                notifyDownloadListeners(appCtx, "正在切换 " + label + " 备用镜像源...");
            }
            try {
                downloadSingleFile(urls[i], tmpFile, minValidBytes, estimatedBytes, basePercent, spanPercent, label, appCtx);
                if (destFile.exists() && !destFile.delete()) {
                    throw new IOException("无法覆盖临时文件");
                }
                if (!tmpFile.renameTo(destFile)) {
                    throw new IOException("保存下载文件失败");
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
            long totalBytes = (resuming && contentLen > 0L)
                    ? existingBytes + contentLen
                    : (contentLen > 0L ? contentLen : estimatedBytes);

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
                        sDownloadProgress = Math.max(0, Math.min(93, pct));
                        double doneMb = downloaded / (1024.0 * 1024.0);
                        double totMb = totalBytes / (1024.0 * 1024.0);
                        notifyDownloadListeners(
                                appCtx,
                                String.format(Locale.US, "下载 %s %d%% (%.1f/%.1f MB)", label, sDownloadProgress, doneMb, totMb)
                        );
                    }
                }
                out.flush();
            } finally {
                try {
                    out.close();
                } catch (Exception ignored) {}
                try {
                    in.close();
                } catch (Exception ignored) {}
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
        } catch (Exception ignored) {}
        return conn.getContentLength();
    }

    public static String getLastRuntimeArch() {
        return sLastRuntimeArch != null ? sLastRuntimeArch : "";
    }

    public static int getLastActiveThreads() {
        return sLastActiveThreads;
    }

    public static long getLastInferMsStatic() {
        return sLastInferMs;
    }

    public static float getLastAvgRtfStatic() {
        return sLastAvgRtf;
    }

    public void setDecodeMode(String decodeMode) {
        String next = normalizeDecodeMode(decodeMode);
        synchronized (nativeLock) {
            activeDecodeMode = next;
        }
    }

    public String getDecodeMode() {
        return activeDecodeMode;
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

    public String getLastInitError() {
        return lastInitError != null ? lastInitError : "";
    }

    public boolean isInitialized() {
        synchronized (nativeLock) {
            return nativeHandle != 0L;
        }
    }

    public boolean initIfReady(Context context, String decodeMode) {
        String mode = normalizeDecodeMode(decodeMode);
        synchronized (nativeLock) {
            activeDecodeMode = mode;
            // Decode mode (beam width 1/2/4) is applied per transcription call — no model reload needed!
            if (nativeHandle != 0L) {
                return true;
            }
            lastInitError = "";
            if (!isLibraryAvailable(context)) {
                lastInitError = "当前安装包未打包 TinyASR 原生库 (libtinyasr_jni.so)";
                return false;
            }
            if (!isModelDownloaded(context)) {
                lastInitError = "尚未下载 TinyASR 日语模型 (~39MB)";
                return false;
            }
            try {
                long h = nativeCreate(
                        getModelFile(context).getAbsolutePath(),
                        getVadFile(context).getAbsolutePath(),
                        mode
                );
                if (h == 0L) {
                    lastInitError = "TinyASR 模型初始化失败";
                    return false;
                }
                nativeHandle = h;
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
            // Older/custom native builds without nativeGetRuntimeInfo still work cleanly
        }
    }

    private static boolean isCjkOrKana(char c) {
        return (c >= '\u3040' && c <= '\u30FF')   // Hiragana & Katakana
                || (c >= '\u4E00' && c <= '\u9FFF') // CJK Unified Ideographs
                || (c >= '\u3400' && c <= '\u4DBF') // CJK Extension A
                || (c >= '\uFF00' && c <= '\uFFEF') // Fullwidth forms
                || (c >= '\u3000' && c <= '\u303F'); // CJK punctuation
    }

    static String parseTinyAsrPiecesJson(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        if (!trimmed.startsWith("[")) {
            return trimmed;
        }
        try {
            JSONArray pieces = new JSONArray(trimmed);
            StringBuilder sb = new StringBuilder();
            for (int p = 0; p < pieces.length(); p++) {
                Object item = pieces.opt(p);
                if (item instanceof JSONArray) {
                    appendWordsArray((JSONArray) item, sb);
                } else if (item instanceof JSONObject) {
                    appendSingleWord((JSONObject) item, sb);
                }
            }
            String joined = sb.toString().trim();
            while (joined.endsWith("...") || joined.endsWith("…")) {
                if (joined.endsWith("...")) {
                    joined = joined.substring(0, joined.length() - 3).trim();
                } else {
                    joined = joined.substring(0, joined.length() - 1).trim();
                }
            }
            return joined;
        } catch (Exception ignored) {
            return trimmed;
        }
    }

    private static void appendWordsArray(JSONArray words, StringBuilder sb) {
        for (int i = 0; i < words.length(); i++) {
            JSONObject w = words.optJSONObject(i);
            if (w != null) {
                appendSingleWord(w, sb);
            }
        }
    }

    private static void appendSingleWord(JSONObject w, StringBuilder sb) {
        String text = w.optString("text", "");
        if (text == null || text.isEmpty()) return;
        String clean = text.replace("\r", " ").replace("\n", " ").trim();
        if (clean.isEmpty()) return;
        boolean join = w.optBoolean("join", false);
        if (sb.length() > 0 && !join) {
            char prev = sb.charAt(sb.length() - 1);
            char next = clean.charAt(0);
            if (!isCjkOrKana(prev) && !isCjkOrKana(next)) {
                sb.append(' ');
            }
        }
        sb.append(clean);
    }

    public String transcribe16kPcm16(byte[] pcm16Le) {
        if (pcm16Le == null || pcm16Le.length < 3200) return "";
        int sampleCount = pcm16Le.length / 2;
        float[] samples = new float[sampleCount];
        for (int i = 0; i < sampleCount; i++) {
            int lo = pcm16Le[i * 2] & 0xFF;
            int hi = pcm16Le[i * 2 + 1];
            short s = (short) ((hi << 8) | lo);
            samples[i] = s / 32768.0f;
        }

        synchronized (nativeLock) {
            if (nativeHandle == 0L) return "";
            long t0 = System.nanoTime();
            try {
                String raw = nativeTranscribePcm16(nativeHandle, samples, activeDecodeMode);
                long inferMs = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
                float audioMs = Math.max(200f, (sampleCount * 1000f) / 16000f);
                float rtf = inferMs / audioMs;
                avgRtf = avgRtf <= 0f ? rtf : (avgRtf * 0.65f + rtf * 0.35f);
                sLastInferMs = inferMs;
                sLastAvgRtf = avgRtf;
                String assembled = parseTinyAsrPiecesJson(raw);
                return SherpaLocalRecognizer.stripSubtitlePunctuation(assembled);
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
                } catch (Throwable ignored) {}
            }
        }
    }
}
