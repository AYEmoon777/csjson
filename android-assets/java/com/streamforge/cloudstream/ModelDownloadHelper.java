package com.streamforge.cloudstream;

import android.os.SystemClock;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * High-speed resumable model downloader shared by OpenASR and Sherpa-ONNX recognizers.
 *
 * Features:
 * 1) Parallel mirror speed-racing (64 KB Range probe) so fast global CDNs (huggingface.co /
 *    github.com) automatically beat throttled mainland mirrors (hf-mirror.com / gh-proxy.com)
 *    when the user has fast international or VPN/proxy access — while still automatically
 *    picking China mirrors when huggingface.co is unreachable.
 * 2) 4-connection parallel HTTP Range download via RandomAccessFile for files >= 8 MB when
 *    the CDN supports byte ranges, pushing single-stream throttled transfers to full wire speed.
 * 3) Slow-mirror throughput watchdog + byte-range resume so a trickling mirror (< 180 KB/s)
 *    is automatically replaced by the next mirror without losing already-downloaded bytes.
 */
public final class ModelDownloadHelper {
    public interface ProgressCallback {
        void onProgress(int percent, long downloadedBytes, long totalBytes, double bytesPerSec, String mirrorTag, int connections);
        void onStatus(String message);
    }

    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final int IO_BUFFER_BYTES = 128 * 1024;
    private static final long PARALLEL_MIN_BYTES = 8L * 1024L * 1024L;
    private static final int PARALLEL_CONNECTIONS = 4;
    private static final int PROBE_BYTES = 64 * 1024;
    private static final long PROBE_TIMEOUT_MS = 5500L;
    private static final long SLOW_WATCHDOG_WINDOW_MS = 5500L;
    private static final double SLOW_WATCHDOG_MIN_BPS = 180.0 * 1024.0;

    private static final class SlowMirrorException extends IOException {
        SlowMirrorException(String message) {
            super(message);
        }
    }

    private static final class ResolvedEndpoint {
        final String finalUrl;
        final long totalBytes;
        final boolean acceptsRanges;
        final int httpCode;

        ResolvedEndpoint(String finalUrl, long totalBytes, boolean acceptsRanges, int httpCode) {
            this.finalUrl = finalUrl;
            this.totalBytes = totalBytes;
            this.acceptsRanges = acceptsRanges;
            this.httpCode = httpCode;
        }
    }

    private static final class ProbeResult {
        final int index;
        final String url;
        volatile boolean ok;
        volatile int httpCode;
        volatile long elapsedMs = Long.MAX_VALUE;
        volatile double bytesPerSec = 0.0;

        ProbeResult(int index, String url) {
            this.index = index;
            this.url = url;
        }
    }

    private ModelDownloadHelper() {}

    public static String describeMirrorTag(String url) {
        if (url == null) return "镜像";
        String low = url.toLowerCase(Locale.ROOT);
        if (low.contains("hf-mirror.com")) return "HF镜像";
        if (low.contains("huggingface.co")) return "HF官方";
        if (low.contains("gh-proxy.com") || low.contains("ghfast.top") || low.contains("mirror.ghproxy")) {
            return "GH加速";
        }
        if (low.contains("github.com") || low.contains("githubusercontent.com")) return "GH直连";
        return "直连";
    }

    public static String formatSpeed(double bytesPerSec) {
        if (bytesPerSec <= 1.0) return "";
        if (bytesPerSec >= 1024.0 * 1024.0) {
            return String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0);
    }

    /**
     * Orders candidate mirrors by racing a tiny 64 KB Range GET in parallel so the fastest
     * reachable CDN is always tried first regardless of VPN/proxy/region.
     */
    public static String[] raceMirrors(
            String[] rawUrls,
            final AtomicBoolean cancelFlag,
            ProgressCallback cb
    ) {
        if (rawUrls == null || rawUrls.length <= 1) {
            return rawUrls != null ? rawUrls : new String[0];
        }
        // Heuristic pre-order: when in-app proxy is enabled, prefer global origins first as tie-breaker
        final String[] candidates = rawUrls.clone();
        if (ProxyRouter.isEnabled()) {
            Arrays.sort(candidates, new Comparator<String>() {
                @Override
                public int compare(String a, String b) {
                    return Integer.compare(proxyPriority(a), proxyPriority(b));
                }
            });
        }

        if (cb != null) {
            cb.onStatus("正在测速优选最快下载节点...");
        }

        final ProbeResult[] results = new ProbeResult[candidates.length];
        final CountDownLatch latch = new CountDownLatch(candidates.length);
        for (int i = 0; i < candidates.length; i++) {
            final int idx = i;
            final ProbeResult pr = new ProbeResult(idx, candidates[idx]);
            results[idx] = pr;
            Thread pt = new Thread(new Runnable() {
                @Override
                public void run() {
                    HttpURLConnection conn = null;
                    try {
                        if (cancelFlag != null && cancelFlag.get()) return;
                        long t0 = SystemClock.elapsedRealtime();
                        conn = openWithRedirects(pr.url, 0L, PROBE_BYTES - 1L, 4500, 5000);
                        int code = conn.getResponseCode();
                        pr.httpCode = code;
                        if (code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) {
                            InputStream in = conn.getInputStream();
                            byte[] buf = new byte[16384];
                            int total = 0;
                            int n;
                            while (total < PROBE_BYTES && (n = in.read(buf, 0, Math.min(buf.length, PROBE_BYTES - total))) != -1) {
                                if (cancelFlag != null && cancelFlag.get()) break;
                                total += n;
                            }
                            long dt = Math.max(1L, SystemClock.elapsedRealtime() - t0);
                            if (total >= 4096) {
                                pr.ok = true;
                                pr.elapsedMs = dt;
                                pr.bytesPerSec = (total * 1000.0) / dt;
                            }
                        }
                    } catch (Throwable ignored) {
                        pr.ok = false;
                    } finally {
                        if (conn != null) {
                            try {
                                conn.disconnect();
                            } catch (Throwable ignored) {
                            }
                        }
                        latch.countDown();
                    }
                }
            }, "sf-mirror-probe-" + idx);
            pt.setDaemon(true);
            pt.start();
        }

        try {
            latch.await(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }

        List<ProbeResult> sorted = new ArrayList<>(Arrays.asList(results));
        sorted.sort(new Comparator<ProbeResult>() {
            @Override
            public int compare(ProbeResult a, ProbeResult b) {
                if (a.ok != b.ok) return a.ok ? -1 : 1;
                if (a.ok) {
                    int cmp = Long.compare(a.elapsedMs, b.elapsedMs);
                    if (cmp != 0) return cmp;
                }
                return Integer.compare(a.index, b.index);
            }
        });

        String[] ordered = new String[sorted.size()];
        for (int i = 0; i < sorted.size(); i++) {
            ordered[i] = sorted.get(i).url;
        }
        return ordered;
    }

    private static int proxyPriority(String url) {
        if (url == null) return 5;
        String low = url.toLowerCase(Locale.ROOT);
        if (low.contains("huggingface.co")) return 0;
        if (low.contains("github.com") && !low.contains("gh-proxy")) return 0;
        if (low.contains("hf-mirror.com") || low.contains("gh-proxy")) return 2;
        return 1;
    }

    public static void downloadWithMirrors(
            String[] rawUrls,
            File destFile,
            long minValidBytes,
            long estimatedBytes,
            int basePercent,
            int spanPercent,
            AtomicBoolean cancelFlag,
            ProgressCallback cb
    ) throws IOException {
        String[] urls = raceMirrors(rawUrls, cancelFlag, cb);
        if (urls.length == 0) {
            throw new IOException("无可用下载地址");
        }
        IOException lastErr = null;
        File tmpFile = new File(destFile.getParentFile(), destFile.getName() + ".tmp");
        for (int i = 0; i < urls.length; i++) {
            if (isCancelled(cancelFlag)) throw new IOException("已取消");
            String urlStr = urls[i];
            String tag = describeMirrorTag(urlStr);
            boolean hasMoreMirrors = (i + 1 < urls.length);
            if (i > 0 && cb != null) {
                cb.onStatus("正在切换更快节点 (" + tag + ")...");
            }
            try {
                downloadSingleMirror(
                        urlStr,
                        tag,
                        tmpFile,
                        minValidBytes,
                        estimatedBytes,
                        basePercent,
                        spanPercent,
                        hasMoreMirrors,
                        cancelFlag,
                        cb
                );
                if (destFile.exists() && !destFile.delete()) {
                    throw new IOException("无法覆盖旧模型文件");
                }
                if (!tmpFile.renameTo(destFile)) {
                    throw new IOException("保存模型文件失败");
                }
                return;
            } catch (IOException ex) {
                lastErr = ex;
                if (isCancelled(cancelFlag)) {
                    //noinspection ResultOfMethodCallIgnored
                    tmpFile.delete();
                    throw ex;
                }
                // For HTTP 404/403 or incomplete file, delete partial if tiny so next mirror starts clean
                if (!(ex instanceof SlowMirrorException) && tmpFile.length() < 256L * 1024L) {
                    //noinspection ResultOfMethodCallIgnored
                    tmpFile.delete();
                }
            }
        }
        if (lastErr != null) throw lastErr;
        throw new IOException("所有镜像源下载失败");
    }

    private static void downloadSingleMirror(
            String initialUrl,
            String mirrorTag,
            File tmpFile,
            long minValidBytes,
            long estimatedBytes,
            int basePercent,
            int spanPercent,
            boolean hasMoreMirrors,
            AtomicBoolean cancelFlag,
            ProgressCallback cb
    ) throws IOException {
        long existingBytes = tmpFile.isFile() ? tmpFile.length() : 0L;

        // If starting fresh (or tiny leftover < 512KB) on a large model file, probe for 4-thread Range support
        if (existingBytes < 512L * 1024L && estimatedBytes >= PARALLEL_MIN_BYTES) {
            ResolvedEndpoint ep = probeEndpoint(initialUrl);
            if (ep != null && ep.httpCode >= 400) {
                throw new IOException("HTTP " + ep.httpCode);
            }
            if (ep != null && ep.acceptsRanges && ep.totalBytes >= PARALLEL_MIN_BYTES && ep.totalBytes >= minValidBytes) {
                if (existingBytes > 0L) {
                    //noinspection ResultOfMethodCallIgnored
                    tmpFile.delete();
                }
                try {
                    downloadParallelRanges(
                            ep.finalUrl,
                            mirrorTag,
                            tmpFile,
                            ep.totalBytes,
                            basePercent,
                            spanPercent,
                            hasMoreMirrors,
                            cancelFlag,
                            cb
                    );
                    if (tmpFile.length() >= minValidBytes) {
                        return;
                    }
                } catch (SlowMirrorException slow) {
                    // Clean up sparse preallocated file before trying next mirror
                    //noinspection ResultOfMethodCallIgnored
                    tmpFile.delete();
                    throw slow;
                } catch (IOException parallelErr) {
                    if (isCancelled(cancelFlag)) throw parallelErr;
                    // Fall back to single-stream download on this same mirror
                    //noinspection ResultOfMethodCallIgnored
                    tmpFile.delete();
                    existingBytes = 0L;
                }
            }
        }

        downloadSingleStream(
                initialUrl,
                mirrorTag,
                tmpFile,
                existingBytes,
                minValidBytes,
                estimatedBytes,
                basePercent,
                spanPercent,
                hasMoreMirrors,
                cancelFlag,
                cb
        );
    }

    private static ResolvedEndpoint probeEndpoint(String initialUrl) {
        HttpURLConnection conn = null;
        try {
            // Request bytes=0-0 to simultaneously follow all redirects, verify Range support, and read exact total size
            conn = openWithRedirects(initialUrl, 0L, 0L, 10000, 12000);
            int code = conn.getResponseCode();
            String finalUrl = conn.getURL() != null ? conn.getURL().toString() : initialUrl;
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                long total = parseTotalFromContentRange(conn.getHeaderField("Content-Range"));
                if (total > 0L) {
                    return new ResolvedEndpoint(finalUrl, total, true, code);
                }
            }
            if (code == HttpURLConnection.HTTP_OK) {
                long len = getContentLengthLongCompat(conn);
                String ar = conn.getHeaderField("Accept-Ranges");
                boolean ranges = ar != null && ar.toLowerCase(Locale.ROOT).contains("bytes");
                return new ResolvedEndpoint(finalUrl, len, ranges, code);
            }
            return new ResolvedEndpoint(finalUrl, -1L, false, code);
        } catch (IOException ignored) {
            return null;
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void downloadParallelRanges(
            final String resolvedUrl,
            final String mirrorTag,
            final File tmpFile,
            final long totalBytes,
            final int basePercent,
            final int spanPercent,
            final boolean hasMoreMirrors,
            final AtomicBoolean cancelFlag,
            final ProgressCallback cb
    ) throws IOException {
        try (RandomAccessFile prealloc = new RandomAccessFile(tmpFile, "rw")) {
            prealloc.setLength(totalBytes);
        }

        final int numThreads = PARALLEL_CONNECTIONS;
        final long chunkSize = (totalBytes + numThreads - 1L) / numThreads;
        final AtomicLong totalDownloaded = new AtomicLong(0L);
        final AtomicBoolean abort = new AtomicBoolean(false);
        final AtomicReference<IOException> firstError = new AtomicReference<>(null);
        final CountDownLatch doneLatch = new CountDownLatch(numThreads);
        final long startWallMs = SystemClock.elapsedRealtime();

        Thread[] workers = new Thread[numThreads];
        for (int i = 0; i < numThreads; i++) {
            final long rangeStart = i * chunkSize;
            final long rangeEnd = Math.min(totalBytes - 1L, rangeStart + chunkSize - 1L);
            if (rangeStart > rangeEnd) {
                doneLatch.countDown();
                continue;
            }
            final int workerIdx = i;
            Thread w = new Thread(new Runnable() {
                @Override
                public void run() {
                    long cursor = rangeStart;
                    int attempts = 0;
                    try (RandomAccessFile raf = new RandomAccessFile(tmpFile, "rw")) {
                        byte[] buf = new byte[IO_BUFFER_BYTES];
                        while (cursor <= rangeEnd) {
                            if (abort.get() || isCancelled(cancelFlag)) {
                                return;
                            }
                            HttpURLConnection conn = null;
                            try {
                                conn = openWithRedirects(resolvedUrl, cursor, rangeEnd, 12000, 20000);
                                int code = conn.getResponseCode();
                                if (code != HttpURLConnection.HTTP_PARTIAL) {
                                    throw new IOException("分片响应 HTTP " + code);
                                }
                                raf.seek(cursor);
                                InputStream in = new BufferedInputStream(conn.getInputStream(), IO_BUFFER_BYTES);
                                try {
                                    int n;
                                    while ((n = in.read(buf)) != -1) {
                                        if (abort.get() || isCancelled(cancelFlag)) {
                                            return;
                                        }
                                        long remain = (rangeEnd - cursor) + 1L;
                                        int toWrite = (int) Math.min(n, remain);
                                        if (toWrite <= 0) break;
                                        raf.write(buf, 0, toWrite);
                                        cursor += toWrite;
                                        totalDownloaded.addAndGet(toWrite);
                                        if (cursor > rangeEnd) break;
                                    }
                                } finally {
                                    try {
                                        in.close();
                                    } catch (Throwable ignored) {
                                    }
                                }
                                if (cursor <= rangeEnd) {
                                    throw new IOException("分片提前中断");
                                }
                            } catch (IOException ex) {
                                attempts++;
                                if (attempts >= 3 || abort.get() || isCancelled(cancelFlag)) {
                                    firstError.compareAndSet(null, ex);
                                    abort.set(true);
                                    return;
                                }
                                try {
                                    Thread.sleep(250L * attempts);
                                } catch (InterruptedException ie) {
                                    return;
                                }
                            } finally {
                                if (conn != null) {
                                    try {
                                        conn.disconnect();
                                    } catch (Throwable ignored) {
                                    }
                                }
                            }
                        }
                    } catch (IOException ex) {
                        firstError.compareAndSet(null, ex);
                        abort.set(true);
                    } finally {
                        doneLatch.countDown();
                    }
                }
            }, "sf-dl-seg-" + workerIdx);
            w.setDaemon(true);
            workers[i] = w;
            w.start();
        }

        // Progress + slow-mirror watchdog loop on calling download thread
        long lastSampleMs = startWallMs;
        long lastSampleBytes = 0L;
        double smoothBps = 0.0;
        int lastPct = -1;
        while (true) {
            try {
                if (doneLatch.await(260L, TimeUnit.MILLISECONDS)) {
                    break;
                }
            } catch (InterruptedException ie) {
                abort.set(true);
                break;
            }
            if (isCancelled(cancelFlag)) {
                abort.set(true);
                for (Thread w : workers) {
                    if (w != null) w.interrupt();
                }
                throw new IOException("已取消");
            }
            long now = SystemClock.elapsedRealtime();
            long done = totalDownloaded.get();
            long dt = Math.max(1L, now - lastSampleMs);
            if (dt >= 250L) {
                double instBps = ((done - lastSampleBytes) * 1000.0) / dt;
                smoothBps = smoothBps <= 1.0 ? instBps : (smoothBps * 0.55 + instBps * 0.45);
                lastSampleMs = now;
                lastSampleBytes = done;

                int pct = basePercent + (int) Math.min(spanPercent, Math.round((done * (double) spanPercent) / Math.max(1L, totalBytes)));
                if (cb != null && (pct != lastPct || dt >= 500L)) {
                    lastPct = pct;
                    cb.onProgress(Math.max(0, Math.min(99, pct)), done, totalBytes, smoothBps, mirrorTag, numThreads);
                }

                long elapsed = now - startWallMs;
                if (hasMoreMirrors && elapsed >= SLOW_WATCHDOG_WINDOW_MS && done < totalBytes / 3L) {
                    double avgBps = (done * 1000.0) / Math.max(1L, elapsed);
                    if (avgBps < SLOW_WATCHDOG_MIN_BPS) {
                        abort.set(true);
                        for (Thread w : workers) {
                            if (w != null) w.interrupt();
                        }
                        throw new SlowMirrorException("节点速度过慢 (" + formatSpeed(avgBps) + ")");
                    }
                }
            }
        }

        if (isCancelled(cancelFlag)) {
            throw new IOException("已取消");
        }
        IOException err = firstError.get();
        if (err != null) {
            throw err;
        }
        if (totalDownloaded.get() < totalBytes) {
            throw new IOException("分片下载不完整");
        }
    }

    private static void downloadSingleStream(
            String initialUrl,
            String mirrorTag,
            File tmpFile,
            long existingBytes,
            long minValidBytes,
            long estimatedBytes,
            int basePercent,
            int spanPercent,
            boolean hasMoreMirrors,
            AtomicBoolean cancelFlag,
            ProgressCallback cb
    ) throws IOException {
        HttpURLConnection conn = openWithRedirects(initialUrl, existingBytes > 0L ? existingBytes : -1L, -1L, 12000, 25000);
        try {
            int code = conn.getResponseCode();
            boolean resuming = (code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L);
            if (code == 416) {
                conn.disconnect();
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
                existingBytes = 0L;
                conn = openWithRedirects(initialUrl, -1L, -1L, 12000, 25000);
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
            long sessionStartBytes = downloaded;
            long sessionStartMs = SystemClock.elapsedRealtime();

            InputStream in = new BufferedInputStream(conn.getInputStream(), IO_BUFFER_BYTES);
            BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(tmpFile, resuming), IO_BUFFER_BYTES);
            try {
                byte[] buf = new byte[IO_BUFFER_BYTES];
                int n;
                long lastReportMs = sessionStartMs;
                long lastReportBytes = downloaded;
                double smoothBps = 0.0;
                int lastReportedPct = -1;
                while ((n = in.read(buf)) != -1) {
                    if (isCancelled(cancelFlag)) {
                        throw new IOException("已取消");
                    }
                    out.write(buf, 0, n);
                    downloaded += n;
                    long now = SystemClock.elapsedRealtime();
                    long dt = now - lastReportMs;
                    int pct = basePercent + (int) Math.min(spanPercent, Math.round((downloaded * (double) spanPercent) / Math.max(1L, totalBytes)));
                    if (dt >= 280L || pct != lastReportedPct && dt >= 180L) {
                        double instBps = ((downloaded - lastReportBytes) * 1000.0) / Math.max(1L, dt);
                        smoothBps = smoothBps <= 1.0 ? instBps : (smoothBps * 0.55 + instBps * 0.45);
                        lastReportMs = now;
                        lastReportBytes = downloaded;
                        lastReportedPct = pct;
                        if (cb != null) {
                            cb.onProgress(Math.max(0, Math.min(99, pct)), downloaded, totalBytes, smoothBps, mirrorTag, 1);
                        }
                        long elapsed = now - sessionStartMs;
                        if (hasMoreMirrors && elapsed >= SLOW_WATCHDOG_WINDOW_MS && downloaded < (totalBytes * 4L) / 10L) {
                            double avgBps = ((downloaded - sessionStartBytes) * 1000.0) / Math.max(1L, elapsed);
                            if (avgBps < SLOW_WATCHDOG_MIN_BPS) {
                                out.flush();
                                throw new SlowMirrorException("节点速度过慢 (" + formatSpeed(avgBps) + ")");
                            }
                        }
                    }
                }
                out.flush();
            } finally {
                try {
                    out.close();
                } catch (Throwable ignored) {
                }
                try {
                    in.close();
                } catch (Throwable ignored) {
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

    public static HttpURLConnection openWithRedirects(
            String initialUrl,
            long rangeStart,
            long rangeEnd,
            int connectTimeoutMs,
            int readTimeoutMs
    ) throws IOException {
        String current = initialUrl;
        for (int hops = 0; hops < 8; hops++) {
            URL u = new URL(current);
            HttpURLConnection conn = ProxyRouter.openConnection(u, true);
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (rangeStart >= 0L && rangeEnd >= rangeStart) {
                conn.setRequestProperty("Range", "bytes=" + rangeStart + "-" + rangeEnd);
            } else if (rangeStart > 0L) {
                conn.setRequestProperty("Range", "bytes=" + rangeStart + "-");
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

    private static long parseTotalFromContentRange(String header) {
        if (header == null) return -1L;
        int slash = header.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= header.length()) return -1L;
        try {
            return Long.parseLong(header.substring(slash + 1).trim());
        } catch (NumberFormatException ignored) {
            return -1L;
        }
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

    private static boolean isCancelled(AtomicBoolean cancelFlag) {
        return (cancelFlag != null && cancelFlag.get()) || Thread.currentThread().isInterrupted();
    }
}
