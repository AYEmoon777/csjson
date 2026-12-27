package com.streamforge.cloudstream;

import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lightweight loopback HTTP/1.1 streaming proxy (127.0.0.1 only) for progressive
 * video playback (MP4/WebM/MOV/download endpoints) and <canvas> frame slicing inside
 * Android WebView. Injects Referer/Origin/User-Agent/Cookie, follows redirects,
 * streams HTTP 206 Range responses without buffering whole files in RAM, routes
 * upstream requests through ProxyRouter (SOCKS5), and adds CORS headers so
 * cross-origin frame capture and Web Audio tapping work seamlessly.
 */
public final class LocalMediaProxy {
    private static final String TAG = "StreamForgeLocalProxy";
    private static final int MAX_ENTRIES = 64;
    private static final int MAX_REDIRECTS = 6;
    private static final int CONNECT_TIMEOUT_MS = 12000;
    private static final int READ_TIMEOUT_MS = 25000;
    private static final int STREAM_BUFFER_SIZE = 65536;
    private static final int MAX_REQUEST_HEADER_BYTES = 32768;

    private static final LocalMediaProxy INSTANCE = new LocalMediaProxy();

    private final Object serverLock = new Object();
    private final Object entriesLock = new Object();
    private final LinkedHashMap<String, ProxyEntry> entries = new LinkedHashMap<>();
    private final LinkedHashMap<String, String> keyToId = new LinkedHashMap<>();
    private final AtomicInteger nextId = new AtomicInteger(1);
    private final SecureRandom secureRandom = new SecureRandom();

    private volatile ServerSocket serverSocket;
    private volatile ExecutorService executor;
    private volatile Thread acceptThread;
    private volatile int listenPort = 0;
    private volatile String sessionToken = "";
    private volatile boolean running = false;

    private LocalMediaProxy() {}

    public static LocalMediaProxy getInstance() {
        return INSTANCE;
    }

    private static final class ProxyEntry {
        final String id;
        final String key;
        final String url;
        final String referer;
        final String origin;
        final String userAgent;
        final String cookie;
        final boolean useProxy;
        final String fileName;
        final String defaultContentType;

        ProxyEntry(
                String id,
                String key,
                String url,
                String referer,
                String origin,
                String userAgent,
                String cookie,
                boolean useProxy,
                String fileName,
                String defaultContentType
        ) {
            this.id = id;
            this.key = key;
            this.url = url;
            this.referer = referer;
            this.origin = origin;
            this.userAgent = userAgent;
            this.cookie = cookie;
            this.useProxy = useProxy;
            this.fileName = fileName;
            this.defaultContentType = defaultContentType;
        }
    }

    private void ensureStarted() throws IOException {
        if (running && serverSocket != null && listenPort > 0) {
            return;
        }
        synchronized (serverLock) {
            if (running && serverSocket != null && listenPort > 0) {
                return;
            }
            byte[] tokenBytes = new byte[12];
            secureRandom.nextBytes(tokenBytes);
            StringBuilder sb = new StringBuilder(24);
            for (byte b : tokenBytes) {
                sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
            }
            sessionToken = sb.toString();

            ServerSocket ss = new ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"));
            serverSocket = ss;
            listenPort = ss.getLocalPort();
            executor = Executors.newCachedThreadPool();
            running = true;

            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    acceptLoop();
                }
            }, "sf-local-media-proxy");
            t.setDaemon(true);
            acceptThread = t;
            t.start();
        }
    }

    private void acceptLoop() {
        while (running) {
            ServerSocket ss = serverSocket;
            if (ss == null || ss.isClosed()) {
                break;
            }
            try {
                final Socket client = ss.accept();
                ExecutorService pool = executor;
                if (pool != null && !pool.isShutdown()) {
                    pool.submit(new Runnable() {
                        @Override
                        public void run() {
                            handleClient(client);
                        }
                    });
                } else {
                    safeClose(client);
                }
            } catch (IOException e) {
                if (!running) break;
            }
        }
    }

    /**
     * Registers a remote progressive video URL and returns its authenticated loopback proxy URL.
     */
    public String register(
            String rawUrl,
            String rawReferer,
            String rawOrigin,
            String rawUserAgent,
            String rawCookie,
            boolean useProxy,
            String rawFileName
    ) throws IOException {
        if (!isAllowedRemoteHttpUrl(rawUrl)) {
            throw new IOException("Only remote http/https stream URLs are allowed");
        }
        ensureStarted();

        String cleanUrl = rawUrl.trim();
        String referer = sanitizeHeaderValue(rawReferer);
        String origin = sanitizeHeaderValue(rawOrigin);
        String userAgent = sanitizeHeaderValue(rawUserAgent);
        String cookie = sanitizeHeaderValue(rawCookie);
        String fileName = sanitizeFileName(rawFileName, cleanUrl);
        String defaultContentType = guessVideoMimeFromFileName(fileName, cleanUrl);

        String dedupeKey = cleanUrl + "\n" + referer + "\n" + origin + "\n" + userAgent + "\n"
                + (useProxy ? "1" : "0") + "\n" + cookie.hashCode();

        String id;
        synchronized (entriesLock) {
            String existingId = keyToId.get(dedupeKey);
            if (existingId != null && entries.containsKey(existingId)) {
                ProxyEntry prev = entries.remove(existingId);
                entries.put(existingId, prev);
                id = existingId;
            } else {
                id = Integer.toHexString(nextId.getAndIncrement());
                ProxyEntry entry = new ProxyEntry(
                        id,
                        dedupeKey,
                        cleanUrl,
                        referer,
                        origin,
                        userAgent,
                        cookie,
                        useProxy,
                        fileName,
                        defaultContentType
                );
                entries.put(id, entry);
                keyToId.put(dedupeKey, id);
                while (entries.size() > MAX_ENTRIES) {
                    Iterator<Map.Entry<String, ProxyEntry>> it = entries.entrySet().iterator();
                    if (!it.hasNext()) break;
                    Map.Entry<String, ProxyEntry> eldest = it.next();
                    keyToId.remove(eldest.getValue().key);
                    it.remove();
                }
            }
        }

        return "http://127.0.0.1:" + listenPort + "/" + sessionToken + "/" + id + "/" + fileName;
    }

    private void handleClient(Socket client) {
        HttpURLConnection conn = null;
        InputStream upstreamIn = null;
        try {
            client.setSoTimeout(READ_TIMEOUT_MS);
            client.setTcpNoDelay(true);
            InputStream rawIn = new BufferedInputStream(client.getInputStream(), 8192);
            OutputStream out = new BufferedOutputStream(client.getOutputStream(), STREAM_BUFFER_SIZE);

            String headerBlock = readHttpHeaderBlock(rawIn);
            if (headerBlock == null || headerBlock.isEmpty()) {
                return;
            }
            String[] lines = headerBlock.split("\r\n");
            if (lines.length == 0) {
                return;
            }
            String[] reqParts = lines[0].split(" ");
            if (reqParts.length < 2) {
                sendSimpleError(out, 400, "Bad Request", "Malformed request line");
                return;
            }

            String method = reqParts[0].toUpperCase(Locale.ROOT);
            String path = reqParts[1];
            int qIdx = path.indexOf('?');
            if (qIdx >= 0) path = path.substring(0, qIdx);

            if ("OPTIONS".equals(method)) {
                sendCorsPreflight(out);
                return;
            }
            if (!"GET".equals(method) && !"HEAD".equals(method)) {
                sendSimpleError(out, 405, "Method Not Allowed", "Only GET/HEAD/OPTIONS supported");
                return;
            }

            // Parse /<token>/<id>/<filename>
            String[] segs = path.startsWith("/") ? path.substring(1).split("/", 4) : path.split("/", 4);
            if (segs.length < 2 || !constantTimeEquals(sessionToken, segs[0])) {
                sendSimpleError(out, 403, "Forbidden", "Invalid session token");
                return;
            }
            ProxyEntry entry;
            synchronized (entriesLock) {
                entry = entries.get(segs[1]);
            }
            if (entry == null) {
                sendSimpleError(out, 404, "Not Found", "Stream entry expired");
                return;
            }

            String rangeHeader = null;
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i];
                int colon = line.indexOf(':');
                if (colon <= 0) continue;
                String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String val = sanitizeHeaderValue(line.substring(colon + 1));
                if ("range".equals(name) && !val.isEmpty()) {
                    rangeHeader = val;
                }
            }

            String currentUrl = entry.url;
            String initialHost = extractHostLower(entry.url);
            int statusCode = 0;

            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                if (!isAllowedRemoteHttpUrl(currentUrl)) {
                    sendSimpleError(out, 502, "Bad Gateway", "Blocked redirect target");
                    return;
                }
                URL target = new URL(currentUrl);
                conn = ProxyRouter.openConnection(target, entry.useProxy);
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setUseCaches(false);
                conn.setRequestMethod(method);

                conn.setRequestProperty("Accept", "*/*");
                conn.setRequestProperty("Accept-Encoding", "identity");
                conn.setRequestProperty("Connection", "close");
                if (!entry.userAgent.isEmpty()) {
                    conn.setRequestProperty("User-Agent", entry.userAgent);
                }
                if (!entry.referer.isEmpty()) {
                    conn.setRequestProperty("Referer", entry.referer);
                }
                if (!entry.origin.isEmpty()) {
                    conn.setRequestProperty("Origin", entry.origin);
                }
                if (!entry.cookie.isEmpty() && shouldSendCookieToHost(initialHost, extractHostLower(currentUrl))) {
                    conn.setRequestProperty("Cookie", entry.cookie);
                }
                if (rangeHeader != null) {
                    conn.setRequestProperty("Range", rangeHeader);
                }

                statusCode = conn.getResponseCode();
                if (statusCode == 301 || statusCode == 302 || statusCode == 303
                        || statusCode == 307 || statusCode == 308) {
                    String location = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (location == null || location.trim().isEmpty()) {
                        sendSimpleError(out, 502, "Bad Gateway", "Redirect missing Location");
                        return;
                    }
                    currentUrl = new URL(target, location.trim()).toString();
                    continue;
                }
                break;
            }

            if (conn == null) {
                sendSimpleError(out, 502, "Bad Gateway", "Too many redirects");
                return;
            }

            String reason = conn.getResponseMessage();
            if (reason == null || reason.isEmpty()) {
                reason = statusCode == 206 ? "Partial Content" : statusCode == 200 ? "OK" : "Status";
            }
            reason = sanitizeHeaderValue(reason);

            String rawContentType = sanitizeHeaderValue(conn.getHeaderField("Content-Type"));
            String contentType = resolveEffectiveContentType(rawContentType, entry.defaultContentType);
            String contentRange = sanitizeHeaderValue(conn.getHeaderField("Content-Range"));
            String acceptRanges = sanitizeHeaderValue(conn.getHeaderField("Accept-Ranges"));
            String contentLength = sanitizeHeaderValue(conn.getHeaderField("Content-Length"));
            if (contentLength.isEmpty()) {
                int cl = conn.getContentLength();
                if (cl >= 0) contentLength = String.valueOf(cl);
            }

            StringBuilder resp = new StringBuilder(512);
            resp.append("HTTP/1.1 ").append(statusCode).append(' ').append(reason).append("\r\n");
            resp.append("Content-Type: ").append(contentType).append("\r\n");
            if (!contentLength.isEmpty()) {
                resp.append("Content-Length: ").append(contentLength).append("\r\n");
            }
            if (!contentRange.isEmpty()) {
                resp.append("Content-Range: ").append(contentRange).append("\r\n");
            }
            resp.append("Accept-Ranges: ").append(acceptRanges.isEmpty() ? "bytes" : acceptRanges).append("\r\n");
            resp.append("Access-Control-Allow-Origin: *\r\n");
            resp.append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n");
            resp.append("Access-Control-Allow-Headers: Range, Origin, Accept, Content-Type\r\n");
            resp.append("Access-Control-Expose-Headers: Content-Range, Accept-Ranges, Content-Length, Content-Type\r\n");
            resp.append("Cache-Control: no-store\r\n");
            resp.append("Connection: close\r\n\r\n");

            out.write(resp.toString().getBytes(StandardCharsets.ISO_8859_1));
            out.flush();

            if ("HEAD".equals(method)) {
                return;
            }

            upstreamIn = statusCode >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (upstreamIn != null) {
                byte[] buf = new byte[STREAM_BUFFER_SIZE];
                int n;
                while ((n = upstreamIn.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
                out.flush();
            }
        } catch (IOException ignored) {
            // Client aborted mid-stream (normal during <video> seek or unmount)
        } catch (Throwable t) {
            Log.w(TAG, "Local media proxy error: " + t.getMessage());
        } finally {
            if (upstreamIn != null) {
                try {
                    upstreamIn.close();
                } catch (Exception ignored) {}
            }
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignored) {}
            }
            safeClose(client);
        }
    }

    private static String readHttpHeaderBlock(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(1024);
        int matched = 0;
        int total = 0;
        while (total < MAX_REQUEST_HEADER_BYTES) {
            int b = in.read();
            if (b < 0) break;
            baos.write(b);
            total++;
            if (b == '\r' && (matched == 0 || matched == 2)) {
                matched++;
            } else if (b == '\n' && (matched == 1 || matched == 3)) {
                matched++;
                if (matched == 4) {
                    return new String(baos.toByteArray(), StandardCharsets.ISO_8859_1);
                }
            } else {
                matched = 0;
            }
        }
        return baos.size() > 0 ? new String(baos.toByteArray(), StandardCharsets.ISO_8859_1) : null;
    }

    private static void sendCorsPreflight(OutputStream out) throws IOException {
        String resp = "HTTP/1.1 204 No Content\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n"
                + "Access-Control-Allow-Headers: Range, Origin, Accept, Content-Type\r\n"
                + "Access-Control-Expose-Headers: Content-Range, Accept-Ranges, Content-Length, Content-Type\r\n"
                + "Access-Control-Max-Age: 600\r\n"
                + "Connection: close\r\n\r\n";
        out.write(resp.getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    private static void sendSimpleError(OutputStream out, int code, String reason, String body) {
        try {
            byte[] payload = (body != null ? body : "").getBytes(StandardCharsets.UTF_8);
            String resp = "HTTP/1.1 " + code + " " + sanitizeHeaderValue(reason) + "\r\n"
                    + "Content-Type: text/plain; charset=utf-8\r\n"
                    + "Content-Length: " + payload.length + "\r\n"
                    + "Access-Control-Allow-Origin: *\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(resp.getBytes(StandardCharsets.ISO_8859_1));
            if (payload.length > 0) out.write(payload);
            out.flush();
        } catch (IOException ignored) {}
    }

    private static String resolveEffectiveContentType(String upstreamType, String fallbackVideoMime) {
        if (upstreamType == null || upstreamType.isEmpty()) {
            return fallbackVideoMime;
        }
        String low = upstreamType.toLowerCase(Locale.ROOT);
        if (low.startsWith("application/octet-stream") || low.startsWith("binary/octet-stream")) {
            return fallbackVideoMime;
        }
        return upstreamType;
    }

    private static String guessVideoMimeFromFileName(String fileName, String rawUrl) {
        String combined = ((fileName != null ? fileName : "") + " " + (rawUrl != null ? rawUrl : ""))
                .toLowerCase(Locale.ROOT);
        if (combined.contains(".webm")) return "video/webm";
        if (combined.contains(".mkv")) return "video/x-matroska";
        if (combined.contains(".mov")) return "video/quicktime";
        if (combined.contains(".m4v")) return "video/x-m4v";
        return "video/mp4";
    }

    private static String sanitizeFileName(String rawFileName, String rawUrl) {
        String candidate = rawFileName != null ? rawFileName.trim() : "";
        if (candidate.isEmpty() && rawUrl != null) {
            try {
                String path = new URL(rawUrl).getPath();
                if (path != null) {
                    int slash = path.lastIndexOf('/');
                    String tail = slash >= 0 ? path.substring(slash + 1) : path;
                    if (tail.matches("(?i).+\\.(mp4|m4v|webm|mov|mkv)$")) {
                        candidate = tail;
                    }
                }
            } catch (Exception ignored) {}
        }
        candidate = candidate.replaceAll("[^A-Za-z0-9._-]", "_");
        if (candidate.length() > 64) {
            candidate = candidate.substring(candidate.length() - 64);
        }
        if (candidate.isEmpty() || candidate.equals(".") || candidate.equals("..")) {
            return "video.mp4";
        }
        if (!candidate.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|m4v|webm|mov|mkv)$")) {
            return "video.mp4";
        }
        return candidate;
    }

    private static String sanitizeHeaderValue(String raw) {
        if (raw == null) return "";
        return raw.replace('\r', ' ').replace('\n', ' ').trim();
    }

    private static String extractHostLower(String rawUrl) {
        if (rawUrl == null) return "";
        try {
            String host = new URL(rawUrl).getHost();
            return host != null ? host.toLowerCase(Locale.ROOT) : "";
        } catch (Exception ignored) {
            return "";
        }
    }

    private static boolean shouldSendCookieToHost(String initialHost, String targetHost) {
        if (initialHost.isEmpty() || targetHost.isEmpty()) return false;
        if (initialHost.equals(targetHost)) return true;
        String initRoot = extractRootDomain(initialHost);
        String targetRoot = extractRootDomain(targetHost);
        return !initRoot.isEmpty() && initRoot.equals(targetRoot);
    }

    private static String extractRootDomain(String host) {
        if (host.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+$")) return host;
        String[] parts = host.split("\\.");
        if (parts.length < 2) return host;
        return parts[parts.length - 2] + "." + parts[parts.length - 1];
    }

    private static boolean isAllowedRemoteHttpUrl(String rawUrl) {
        if (rawUrl == null) return false;
        try {
            URL u = new URL(rawUrl.trim());
            String proto = u.getProtocol().toLowerCase(Locale.ROOT);
            if (!"http".equals(proto) && !"https".equals(proto)) return false;
            String host = u.getHost();
            if (host == null || host.isEmpty()) return false;
            String low = host.toLowerCase(Locale.ROOT);
            if ("127.0.0.1".equals(low)
                    || "localhost".equals(low)
                    || "::1".equals(low)
                    || "0.0.0.0".equals(low)
                    || low.startsWith("169.254.")
                    || "metadata.google.internal".equals(low)
                    || "metadata.goog".equals(low)) {
                return false;
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length() || a.isEmpty()) return false;
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    private static void safeClose(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {}
        }
    }
}
