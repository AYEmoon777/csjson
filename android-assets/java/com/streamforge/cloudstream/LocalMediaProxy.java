package com.streamforge.cloudstream;

import android.content.Context;
import android.os.Build;
import android.util.Log;
import android.webkit.CookieManager;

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
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
    private static final int MAX_ENTRIES = 20000;
    private static final int MAX_REDIRECTS = 6;
    private static final int CONNECT_TIMEOUT_MS = 12000;
    private static final int READ_TIMEOUT_MS = 28000;
    private static final int STREAM_BUFFER_SIZE = 65536;
    private static final int MAX_REQUEST_HEADER_BYTES = 32768;
    private static final int MAX_PLAYLIST_BYTES = 4 * 1024 * 1024;
    private static final Pattern URI_ATTR_PATTERN = Pattern.compile("(URI\\s*=\\s*\")([^\"]+)(\")", Pattern.CASE_INSENSITIVE);
    private static final String DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    private static final LocalMediaProxy INSTANCE = new LocalMediaProxy();

    private final Object serverLock = new Object();
    private final Object entriesLock = new Object();
    private final LinkedHashMap<String, ProxyEntry> entries = new LinkedHashMap<>();
    private final LinkedHashMap<String, String> keyToId = new LinkedHashMap<>();
    private final ConcurrentHashMap<String, Integer> winningHeaderModeByHost = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> hlsDetectedMimeByUrl = new ConcurrentHashMap<>();
    private final Set<String> webviewRelayHosts = ConcurrentHashMap.newKeySet();
    private final Object relayLock = new Object();
    private final AtomicInteger nextId = new AtomicInteger(1);
    private final SecureRandom secureRandom = new SecureRandom();

    private volatile Context appContext;
    private volatile WebViewStreamRelay streamRelay;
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

    /**
     * Binds application context so HLS upstream requests blocked by Cloudflare/CDN
     * TLS-fingerprint (HTTP 403/503 or HTML challenge) automatically escalate to
     * Android's real Chromium WebViewStreamRelay (matching Web's hlsNativeBridge).
     */
    public void bindContext(Context context) {
        if (context != null) {
            appContext = context.getApplicationContext();
        }
    }

    private WebViewStreamRelay getOrCreateStreamRelay() {
        WebViewStreamRelay relay = streamRelay;
        if (relay != null) return relay;
        Context ctx = appContext;
        if (ctx == null) return null;
        synchronized (relayLock) {
            if (streamRelay == null) {
                streamRelay = new WebViewStreamRelay(ctx);
            }
            return streamRelay;
        }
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
        final boolean isHls;
        final String pageUrl;
        final boolean preferNoReferer;
        final AtomicBoolean aes128Flag;
        volatile String detectedMime = "";
        volatile String detectedContainer = "";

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
            this(id, key, url, referer, origin, userAgent, cookie, useProxy, fileName, defaultContentType, false, "", false, new AtomicBoolean(false));
        }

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
                String defaultContentType,
                boolean isHls,
                String pageUrl,
                boolean preferNoReferer,
                AtomicBoolean aes128Flag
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
            this.isHls = isHls;
            this.pageUrl = pageUrl != null ? pageUrl : "";
            this.preferNoReferer = preferNoReferer;
            this.aes128Flag = aes128Flag != null ? aes128Flag : new AtomicBoolean(false);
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

    /**
     * Registers a remote HLS playlist (.m3u8, disguised .txt, or extensionless URL) and returns its
     * rewritten loopback proxy URL with Referer/Origin/Cookie 7-mode ladder and disguised TS unwrapping.
     */
    public String registerHls(
            String rawUrl,
            String rawReferer,
            String rawOrigin,
            String rawUserAgent,
            String rawCookie,
            boolean useProxy,
            String rawPageUrl,
            boolean preferNoReferer
    ) throws IOException {
        if (!isAllowedRemoteHttpUrl(rawUrl)) {
            throw new IOException("Only remote http/https stream URLs are allowed");
        }
        ensureStarted();

        String cleanUrl = rawUrl.trim();
        String referer = preferNoReferer ? "" : sanitizeHeaderValue(rawReferer);
        String origin = preferNoReferer ? "" : sanitizeHeaderValue(rawOrigin);
        String userAgent = sanitizeHeaderValue(rawUserAgent);
        String cookie = sanitizeHeaderValue(rawCookie);
        String pageUrl = preferNoReferer ? "" : sanitizeHeaderValue(rawPageUrl);
        return registerHlsInternal(cleanUrl, referer, origin, userAgent, cookie, useProxy, pageUrl, preferNoReferer, "playlist.m3u8", new AtomicBoolean(false));
    }

    private String registerHlsInternal(
            String cleanUrl,
            String referer,
            String origin,
            String userAgent,
            String cookie,
            boolean useProxy,
            String pageUrl,
            boolean preferNoReferer,
            String fileName,
            AtomicBoolean aes128Flag
    ) {
        String safeName = (fileName != null && !fileName.isEmpty()) ? fileName : "playlist.m3u8";
        String dedupeKey = "hls\n" + cleanUrl + "\n" + referer + "\n" + origin + "\n" + userAgent + "\n"
                + (useProxy ? "1" : "0") + "\n" + (preferNoReferer ? "1" : "0") + "\n" + safeName + "\n" + cookie.hashCode();
        String defaultMime = safeName.endsWith(".m3u8")
                ? "application/vnd.apple.mpegurl"
                : (safeName.endsWith(".ts") ? "video/mp2t" : (safeName.endsWith(".bin") ? "application/octet-stream" : "video/mp4"));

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
                        safeName,
                        defaultMime,
                        true,
                        pageUrl,
                        preferNoReferer,
                        aes128Flag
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
        return "http://127.0.0.1:" + listenPort + "/" + sessionToken + "/" + id + "/" + safeName;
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

            Map<String, String> reqHeaders = new HashMap<>();
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i];
                int colon = line.indexOf(':');
                if (colon <= 0) continue;
                String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String val = sanitizeHeaderValue(line.substring(colon + 1));
                if (!val.isEmpty()) {
                    reqHeaders.put(name, val);
                }
            }
            String reqOrigin = reqHeaders.get("origin");
            String allowOrigin = (reqOrigin != null && !reqOrigin.isEmpty()) ? reqOrigin : "*";

            if ("OPTIONS".equals(method)) {
                sendCorsPreflight(out, allowOrigin);
                return;
            }

            // Parse /<token>/<id-or-relay>/<filename-or-reqId>
            String[] segs = path.startsWith("/") ? path.substring(1).split("/", 4) : path.split("/", 4);
            if (segs.length < 2 || !constantTimeEquals(sessionToken, segs[0])) {
                sendSimpleError(out, 403, "Forbidden", "Invalid session token");
                return;
            }

            // Fast zero-Base64 binary delivery endpoint for Chromium WebViewStreamRelay
            if ("POST".equals(method) && "relay".equals(segs[1]) && segs.length >= 3) {
                String reqId = segs[2];
                int contentLen = 0;
                String clStr = reqHeaders.get("content-length");
                if (clStr != null && !clStr.isEmpty()) {
                    try {
                        contentLen = Integer.parseInt(clStr);
                    } catch (Exception ignored) {}
                }
                if (contentLen < 0 || contentLen > 32 * 1024 * 1024) {
                    sendSimpleError(out, 413, "Payload Too Large", "Relay payload too large");
                    return;
                }
                byte[] body = new byte[contentLen];
                int readSoFar = 0;
                while (readSoFar < contentLen) {
                    int n = rawIn.read(body, readSoFar, contentLen - readSoFar);
                    if (n <= 0) break;
                    readSoFar += n;
                }
                if (readSoFar < contentLen) {
                    byte[] trimmed = new byte[readSoFar];
                    System.arraycopy(body, 0, trimmed, 0, readSoFar);
                    body = trimmed;
                }
                int relayStatus = 0;
                String stStr = reqHeaders.get("x-sf-status");
                if (stStr != null && !stStr.isEmpty()) {
                    try {
                        relayStatus = Integer.parseInt(stStr);
                    } catch (Exception ignored) {}
                }
                WebViewStreamRelay relay = streamRelay;
                if (relay != null) {
                    relay.deliverDirectBytes(
                            reqId,
                            relayStatus,
                            reqHeaders.get("x-sf-ct"),
                            reqHeaders.get("x-sf-final-url"),
                            reqHeaders.get("x-sf-cr"),
                            reqHeaders.get("x-sf-ar"),
                            body,
                            reqHeaders.get("x-sf-err")
                    );
                }
                String okHdr = "HTTP/1.1 200 OK\r\n"
                        + "Access-Control-Allow-Origin: " + allowOrigin + "\r\n"
                        + "Access-Control-Allow-Private-Network: true\r\n"
                        + "Content-Type: text/plain\r\n"
                        + "Content-Length: 2\r\n"
                        + "Connection: close\r\n\r\nOK";
                out.write(okHdr.getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                return;
            }

            if (!"GET".equals(method) && !"HEAD".equals(method)) {
                sendSimpleError(out, 405, "Method Not Allowed", "Only GET/HEAD/POST/OPTIONS supported");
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

            String rangeHeader = reqHeaders.get("range");

            if (entry.isHls) {
                String reqFileName = (segs.length >= 3 && segs[2] != null && !segs[2].isEmpty()) ? segs[2] : entry.fileName;
                forwardHlsUpstream(entry, reqFileName, rangeHeader, "HEAD".equals(method), out);
                return;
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
            String contentRange = sanitizeHeaderValue(conn.getHeaderField("Content-Range"));
            String acceptRanges = sanitizeHeaderValue(conn.getHeaderField("Accept-Ranges"));
            String contentLength = sanitizeHeaderValue(conn.getHeaderField("Content-Length"));
            if (contentLength.isEmpty()) {
                int cl = conn.getContentLength();
                if (cl >= 0) contentLength = String.valueOf(cl);
            }

            byte[] sniffPeek = null;
            int sniffPeekLen = 0;
            boolean isStartOfStream = rangeHeader == null
                    || rangeHeader.toLowerCase(Locale.ROOT).startsWith("bytes=0-");
            boolean upstreamIsGeneric = isGenericBinaryMime(rawContentType);
            if (!"HEAD".equals(method) && statusCode >= 200 && statusCode < 300) {
                upstreamIn = conn.getInputStream();
                if (upstreamIn != null && isStartOfStream && (entry.detectedContainer.isEmpty() || upstreamIsGeneric)) {
                    byte[] peekBuf = new byte[512];
                    int totalRead = 0;
                    while (totalRead < peekBuf.length) {
                        int r = upstreamIn.read(peekBuf, totalRead, peekBuf.length - totalRead);
                        if (r <= 0) break;
                        totalRead += r;
                        if (totalRead >= 192) break;
                    }
                    if (totalRead > 0) {
                        sniffPeek = peekBuf;
                        sniffPeekLen = totalRead;
                        String[] detected = sniffMediaContainer(peekBuf, totalRead);
                        if (detected != null) {
                            entry.detectedContainer = detected[0];
                            entry.detectedMime = detected[1];
                        }
                    }
                }
            } else if (!"HEAD".equals(method) && statusCode >= 400) {
                upstreamIn = conn.getErrorStream();
            }

            String detectedContainer = entry.detectedContainer;
            if (detectedContainer.isEmpty()) {
                detectedContainer = inferContainerFromMime(rawContentType);
            }
            String contentType = !entry.detectedMime.isEmpty()
                    ? entry.detectedMime
                    : resolveEffectiveContentType(rawContentType, entry.defaultContentType);

            StringBuilder resp = new StringBuilder(512);
            resp.append("HTTP/1.1 ").append(statusCode).append(' ').append(reason).append("\r\n");
            resp.append("Content-Type: ").append(contentType).append("\r\n");
            if (!detectedContainer.isEmpty()) {
                resp.append("X-SF-Detected-Container: ").append(detectedContainer).append("\r\n");
            }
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
            resp.append("Access-Control-Expose-Headers: Content-Range, Accept-Ranges, Content-Length, Content-Type, X-SF-Detected-Container\r\n");
            resp.append("Cache-Control: no-store\r\n");
            resp.append("Connection: close\r\n\r\n");

            out.write(resp.toString().getBytes(StandardCharsets.ISO_8859_1));
            if (sniffPeek != null && sniffPeekLen > 0) {
                out.write(sniffPeek, 0, sniffPeekLen);
            }
            out.flush();

            if ("HEAD".equals(method)) {
                return;
            }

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

    private static void sendCorsPreflight(OutputStream out, String allowOrigin) throws IOException {
        String originHdr = (allowOrigin != null && !allowOrigin.isEmpty()) ? allowOrigin : "*";
        String resp = "HTTP/1.1 204 No Content\r\n"
                + "Access-Control-Allow-Origin: " + originHdr + "\r\n"
                + "Access-Control-Allow-Private-Network: true\r\n"
                + "Access-Control-Allow-Methods: GET, HEAD, POST, OPTIONS\r\n"
                + "Access-Control-Allow-Headers: Range, Origin, Accept, Content-Type, X-SF-Status, X-SF-CT, X-SF-Final-Url, X-SF-CR, X-SF-AR, X-SF-Err\r\n"
                + "Access-Control-Expose-Headers: Content-Range, Accept-Ranges, Content-Length, Content-Type, X-SF-Detected-Container\r\n"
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

    private static boolean isGenericBinaryMime(String upstreamType) {
        if (upstreamType == null || upstreamType.isEmpty()) return true;
        String low = upstreamType.toLowerCase(Locale.ROOT);
        return low.startsWith("application/octet-stream")
                || low.startsWith("binary/octet-stream")
                || low.startsWith("application/binary");
    }

    /**
     * Sniffs true media container magic bytes from the start of a stream (offset 0).
     * Returns { containerTag, mimeType } or null if unrecognized.
     */
    private static String[] sniffMediaContainer(byte[] buf, int len) {
        if (buf == null || len < 4) return null;
        // MPEG-TS: 188-byte packets starting with sync byte 0x47
        if (len >= 189 && (buf[0] & 0xFF) == 0x47 && (buf[188] & 0xFF) == 0x47) {
            return new String[]{"mpegts", "video/mp2t"};
        }
        // M2TS / Blu-ray BDAV: 192-byte packets (4-byte timestamp + 0x47 sync byte)
        if (len >= 197 && (buf[4] & 0xFF) == 0x47 && (buf[196] & 0xFF) == 0x47) {
            return new String[]{"mpegts", "video/mp2t"};
        }
        // ISO BMFF / MP4 / MOV
        if (len >= 8) {
            byte b4 = buf[4], b5 = buf[5], b6 = buf[6], b7 = buf[7];
            if ((b4 == 'f' && b5 == 't' && b6 == 'y' && b7 == 'p')
                    || (b4 == 'm' && b5 == 'o' && b6 == 'o' && b7 == 'v')
                    || (b4 == 'm' && b5 == 'o' && b6 == 'o' && b7 == 'f')
                    || (b4 == 's' && b5 == 't' && b6 == 'y' && b7 == 'p')
                    || (b4 == 'f' && b5 == 'r' && b6 == 'e' && b7 == 'e')
                    || (b4 == 'w' && b5 == 'i' && b6 == 'd' && b7 == 'e')) {
                return new String[]{"mp4", "video/mp4"};
            }
        }
        // EBML (Matroska / WebM)
        if ((buf[0] & 0xFF) == 0x1A && (buf[1] & 0xFF) == 0x45
                && (buf[2] & 0xFF) == 0xDF && (buf[3] & 0xFF) == 0xA3) {
            int scan = Math.min(len, 128);
            String ascii = new String(buf, 0, scan, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
            if (ascii.contains("webm")) {
                return new String[]{"webm", "video/webm"};
            }
            return new String[]{"mkv", "video/x-matroska"};
        }
        // FLV
        if (buf[0] == 'F' && buf[1] == 'L' && buf[2] == 'V' && (buf[3] & 0xFF) == 0x01) {
            return new String[]{"flv", "video/x-flv"};
        }
        // AVI
        if (len >= 12
                && buf[0] == 'R' && buf[1] == 'I' && buf[2] == 'F' && buf[3] == 'F'
                && buf[8] == 'A' && buf[9] == 'V' && buf[10] == 'I' && buf[11] == ' ') {
            return new String[]{"avi", "video/x-msvideo"};
        }
        // HLS manifest
        int off = 0;
        if (len >= 3 && (buf[0] & 0xFF) == 0xEF && (buf[1] & 0xFF) == 0xBB && (buf[2] & 0xFF) == 0xBF) {
            off = 3;
        }
        while (off < len && (buf[off] == ' ' || buf[off] == '\t' || buf[off] == '\r' || buf[off] == '\n')) {
            off++;
        }
        if (len - off >= 7
                && buf[off] == '#' && buf[off + 1] == 'E' && buf[off + 2] == 'X' && buf[off + 3] == 'T'
                && buf[off + 4] == 'M' && buf[off + 5] == '3' && buf[off + 6] == 'U') {
            return new String[]{"hls", "application/vnd.apple.mpegurl"};
        }
        return null;
    }

    private static String inferContainerFromMime(String mime) {
        if (mime == null || mime.isEmpty()) return "";
        String low = mime.toLowerCase(Locale.ROOT);
        if (low.contains("mp2t")) return "mpegts";
        if (low.contains("matroska")) return "mkv";
        if (low.contains("webm")) return "webm";
        if (low.contains("x-flv")) return "flv";
        if (low.contains("msvideo") || low.contains("avi")) return "avi";
        if (low.contains("mpegurl")) return "hls";
        if (low.contains("mp4") || low.contains("quicktime") || low.contains("m4v")) return "mp4";
        return "";
    }

    private static String resolveEffectiveContentType(String upstreamType, String fallbackVideoMime) {
        if (isGenericBinaryMime(upstreamType)) {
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
            if (u.getUserInfo() != null && !u.getUserInfo().isEmpty()) return false;
            String host = u.getHost();
            if (host == null || host.isEmpty()) return false;
            if (ProxyRouter.isPrivateOrReservedTargetHost(host)) {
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

    private static void safeClose(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (Exception ignored) {}
        }
    }

    // --- Universal HLS Loopback Pipeline (M3U8 Rewrite + 7-Mode Referer Ladder + Disguised TS Unwrapping) ---

    private static final class HlsUpstreamResult {
        HttpURLConnection conn;
        int status;
        String finalUrl;
    }

    private void forwardHlsUpstream(
            ProxyEntry entry,
            String fileName,
            String rangeHeader,
            boolean headOnly,
            OutputStream out
    ) throws IOException {
        String initialUrl = entry.url;
        String hostKey = extractHostLower(initialUrl);
        String effectiveRange = rangeHeader;
        if (effectiveRange != null && "bytes=0-".equalsIgnoreCase(effectiveRange.trim())
                && fileName != null && (fileName.endsWith(".ts") || fileName.endsWith(".m3u8") || fileName.endsWith(".bin"))) {
            effectiveRange = null;
        }

        // Fast-path: hosts previously verified to require Chromium Blink TLS/HTTP2 skip Java HttpURLConnection 403 retries
        if (!hostKey.isEmpty() && webviewRelayHosts.contains(hostKey) && appContext != null) {
            forwardHlsViaWebViewRelay(entry, hostKey, fileName, effectiveRange, headOnly, out);
            return;
        }

        int startMode;
        if (entry.preferNoReferer) {
            startMode = 5;
        } else {
            Integer learned = !hostKey.isEmpty() ? winningHeaderModeByHost.get(hostKey) : null;
            startMode = (learned != null && learned >= 0 && learned <= 6) ? learned : 0;
        }

        HlsUpstreamResult res = openHlsUpstreamWithMode(entry, initialUrl, effectiveRange, startMode);
        if (res == null || res.conn == null) {
            if (appContext != null) {
                forwardHlsViaWebViewRelay(entry, hostKey, fileName, effectiveRange, headOnly, out);
                return;
            }
            sendSimpleError(out, 502, "Bad Gateway", "Upstream connection failed");
            return;
        }

        if (res.status == 400 || res.status == 403) {
            for (int mode = 0; mode <= 6; mode++) {
                if (mode == startMode) continue;
                HlsUpstreamResult retry = openHlsUpstreamWithMode(entry, initialUrl, effectiveRange, mode);
                if (retry != null && retry.conn != null) {
                    if (retry.status >= 200 && retry.status < 400) {
                        drainAndDisconnect(res.conn);
                        res = retry;
                        if (!hostKey.isEmpty()) winningHeaderModeByHost.put(hostKey, mode);
                        break;
                    }
                    drainAndDisconnect(retry.conn);
                }
            }
        } else if (res.status >= 200 && res.status < 400 && !hostKey.isEmpty()) {
            winningHeaderModeByHost.put(hostKey, startMode);
        }

        // Escalate Cloudflare/CDN TLS-fingerprint HTTP 403/503 blocks to real Chromium WebViewStreamRelay
        if ((res.status == 403 || res.status == 503) && appContext != null) {
            drainAndDisconnect(res.conn);
            forwardHlsViaWebViewRelay(entry, hostKey, fileName, effectiveRange, headOnly, out);
            return;
        }

        HttpURLConnection conn = res.conn;
        boolean escalatedToRelay = false;
        try {
            int status = res.status;
            String finalUrl = res.finalUrl;
            String rawCt = sanitizeHeaderValue(conn.getContentType());
            String lowerCt = rawCt.toLowerCase(Locale.ROOT);
            String lowerName = fileName != null ? fileName.toLowerCase(Locale.ROOT) : "";

            if (status < 200 || status >= 400) {
                sendSimpleError(out, status >= 400 ? status : 502, "Upstream Error", "Upstream HTTP " + status);
                return;
            }
            if (lowerCt.contains("text/html") || lowerCt.contains("application/xhtml")) {
                if (appContext != null) {
                    escalatedToRelay = true;
                } else {
                    sendSimpleError(out, 502, "Bad Gateway", "HTML error response");
                    return;
                }
            }
            if (escalatedToRelay) {
                conn.disconnect();
                forwardHlsViaWebViewRelay(entry, hostKey, fileName, effectiveRange, headOnly, out);
                return;
            }

            if (headOnly) {
                long len = getHlsContentLengthCompat(conn);
                String cachedHeadCt = hlsDetectedMimeByUrl.get(initialUrl);
                String headCt = (cachedHeadCt != null && !cachedHeadCt.isEmpty())
                        ? cachedHeadCt
                        : lowerName.endsWith(".m3u8")
                                ? "application/vnd.apple.mpegurl"
                                : lowerName.endsWith(".ts")
                                        ? "video/mp2t"
                                        : (lowerName.endsWith(".mp4") || lowerName.endsWith(".m4s"))
                                                ? "video/mp4"
                                                : (rawCt.isEmpty() ? "application/octet-stream" : rawCt);
                StringBuilder hdr = new StringBuilder();
                hdr.append("HTTP/1.1 ").append(status).append(status == 206 ? " Partial Content\r\n" : " OK\r\n");
                hdr.append("Content-Type: ").append(headCt).append("\r\n");
                if (len >= 0) hdr.append("Content-Length: ").append(len).append("\r\n");
                String acceptRanges = sanitizeHeaderValue(conn.getHeaderField("Accept-Ranges"));
                if (!acceptRanges.isEmpty()) hdr.append("Accept-Ranges: ").append(acceptRanges).append("\r\n");
                hdr.append("Access-Control-Allow-Origin: *\r\n");
                hdr.append("Connection: close\r\n\r\n");
                out.write(hdr.toString().getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                return;
            }

            boolean isStartOfRange = effectiveRange == null
                    || effectiveRange.trim().isEmpty()
                    || effectiveRange.trim().toLowerCase(Locale.ROOT).startsWith("bytes=0-");
            BufferedInputStream in = new BufferedInputStream(conn.getInputStream(), 16384);
            byte[] peek = new byte[16384];
            int peekLen = readUpTo(in, peek);
            if (peekLen <= 0) {
                sendSimpleError(out, 502, "Bad Gateway", "Empty upstream body");
                return;
            }
            if (looksLikeHtmlBytes(peek, peekLen)) {
                if (appContext != null) {
                    escalatedToRelay = true;
                } else {
                    sendSimpleError(out, 502, "Bad Gateway", "HTML snippet response");
                    return;
                }
            }
            if (escalatedToRelay) {
                conn.disconnect();
                forwardHlsViaWebViewRelay(entry, hostKey, fileName, effectiveRange, headOnly, out);
                return;
            }

            boolean urlLooksM3u8 = finalUrl.toLowerCase(Locale.ROOT).contains(".m3u8") || lowerName.endsWith(".m3u8");
            boolean ctLooksM3u8 = lowerCt.contains("mpegurl") || lowerCt.contains("x-mpegurl");
            boolean bodyLooksM3u8 = startsWithExtM3u(peek, peekLen);

            if (bodyLooksM3u8 || (ctLooksM3u8 && !isBinaryMediaMagic(peek, peekLen)) || (urlLooksM3u8 && peek[0] == '#')) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                bos.write(peek, 0, peekLen);
                byte[] buf = new byte[8192];
                int n;
                while (bos.size() < MAX_PLAYLIST_BYTES && (n = in.read(buf)) != -1) {
                    bos.write(buf, 0, n);
                }
                String rawPlaylist = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                String rewritten = rewriteM3u8Playlist(rawPlaylist, finalUrl, entry);
                byte[] outBytes = rewritten.getBytes(StandardCharsets.UTF_8);
                String hdr = "HTTP/1.1 200 OK\r\n"
                        + "Content-Type: application/vnd.apple.mpegurl\r\n"
                        + "Content-Length: " + outBytes.length + "\r\n"
                        + "Access-Control-Allow-Origin: *\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "Connection: close\r\n\r\n";
                out.write(hdr.getBytes(StandardCharsets.ISO_8859_1));
                out.write(outBytes);
                out.flush();
                return;
            }

            boolean isRangePartial = effectiveRange != null && !effectiveRange.trim().isEmpty();
            boolean hasAes128 = entry.aes128Flag.get();
            int stripOffset = (lowerName.endsWith(".bin") || hasAes128 || isRangePartial)
                    ? 0
                    : findWrappedTsOffset(peek, peekLen, lowerName.endsWith(".ts"));
            if (lowerName.endsWith(".ts") && !hasAes128 && !isRangePartial
                    && looksLikeNonMediaTextError(peek, stripOffset, peekLen)) {
                sendSimpleError(out, 502, "Bad Gateway", "Non-media text segment");
                return;
            }

            String cachedMime = hlsDetectedMimeByUrl.get(initialUrl);
            String resolvedCt;
            if (lowerName.endsWith(".bin")) {
                resolvedCt = "application/octet-stream";
            } else if (!isStartOfRange && cachedMime != null && !cachedMime.isEmpty()) {
                resolvedCt = cachedMime;
            } else {
                resolvedCt = resolveHlsMediaContentType(peek, stripOffset, peekLen, lowerCt, finalUrl, lowerName);
                if (isStartOfRange && resolvedCt != null && !resolvedCt.isEmpty()
                        && !"application/octet-stream".equals(resolvedCt)) {
                    hlsDetectedMimeByUrl.put(initialUrl, resolvedCt);
                }
            }

            long upstreamLen = getHlsContentLengthCompat(conn);
            long outLen = (upstreamLen >= 0) ? Math.max(0L, upstreamLen - stripOffset) : -1L;
            String contentRange = sanitizeHeaderValue(conn.getHeaderField("Content-Range"));
            boolean canEmit206 = (status == 206 && stripOffset == 0 && !contentRange.isEmpty());
            int effectiveStatus = canEmit206 ? 206 : (status == 206 ? 200 : status);
            boolean useChunked = (outLen < 0);

            StringBuilder hdr = new StringBuilder();
            hdr.append("HTTP/1.1 ").append(effectiveStatus).append(effectiveStatus == 206 ? " Partial Content\r\n" : " OK\r\n");
            hdr.append("Content-Type: ").append(resolvedCt).append("\r\n");
            if (!useChunked) {
                hdr.append("Content-Length: ").append(outLen).append("\r\n");
            } else {
                hdr.append("Transfer-Encoding: chunked\r\n");
            }
            if (canEmit206) hdr.append("Content-Range: ").append(contentRange).append("\r\n");
            if (stripOffset == 0) {
                String acceptRanges = sanitizeHeaderValue(conn.getHeaderField("Accept-Ranges"));
                if (!acceptRanges.isEmpty()) hdr.append("Accept-Ranges: ").append(acceptRanges).append("\r\n");
            }
            hdr.append("Access-Control-Allow-Origin: *\r\n");
            hdr.append("Cache-Control: no-store\r\n");
            hdr.append("Connection: close\r\n\r\n");
            out.write(hdr.toString().getBytes(StandardCharsets.ISO_8859_1));

            int firstLen = peekLen - stripOffset;
            if (useChunked) {
                if (firstLen > 0) writeHttpChunk(out, peek, stripOffset, firstLen);
                out.flush();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (n > 0) writeHttpChunk(out, buf, 0, n);
                }
                out.write("0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            } else {
                if (firstLen > 0) out.write(peek, stripOffset, firstLen);
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
            }
            out.flush();
        } finally {
            if (!escalatedToRelay) {
                conn.disconnect();
            }
        }
    }

    private String resolveRelayBaseUrl(ProxyEntry entry, String targetUrl) {
        String streamHost = "";
        String streamOrigin = "";
        try {
            URL su = new URL(targetUrl);
            streamHost = su.getHost() != null ? su.getHost().toLowerCase(Locale.ROOT) : "";
            streamOrigin = su.getProtocol() + "://" + su.getAuthority() + "/";
        } catch (Exception ignored) {}
        String[] candidates = new String[]{
                entry.origin,
                entry.referer,
                entry.pageUrl
        };
        for (String cand : candidates) {
            if (cand == null || cand.trim().isEmpty()) continue;
            try {
                URL cu = new URL(cand.trim());
                String host = cu.getHost() != null ? cu.getHost().toLowerCase(Locale.ROOT) : "";
                if (!host.isEmpty() && !host.equals(streamHost)) {
                    return cu.getProtocol() + "://" + cu.getAuthority() + "/";
                }
            } catch (Exception ignored) {}
        }
        return !streamOrigin.isEmpty() ? streamOrigin : "https://localhost/";
    }

    private void forwardHlsViaWebViewRelay(
            ProxyEntry entry,
            String hostKey,
            String fileName,
            String rangeHeader,
            boolean headOnly,
            OutputStream out
    ) throws IOException {
        WebViewStreamRelay relay = getOrCreateStreamRelay();
        if (relay == null) {
            sendSimpleError(out, 502, "Bad Gateway", "WebView relay unavailable");
            return;
        }
        String initialUrl = entry.url;
        Context ctx = appContext;
        if (ctx != null) {
            ProxyRouter.ensureWebViewPolicyForUrl(ctx, initialUrl, entry.useProxy);
        }
        String reqId = relay.allocateRequestId();
        String relayPostUrl = (running && listenPort > 0 && !sessionToken.isEmpty())
                ? ("http://127.0.0.1:" + listenPort + "/" + sessionToken + "/relay/" + reqId)
                : "";
        String baseOriginUrl = resolveRelayBaseUrl(entry, initialUrl);
        String ua = !entry.userAgent.isEmpty() ? entry.userAgent : DEFAULT_UA;
        WebViewStreamRelay.RelayResult wv = relay.fetch(
                reqId,
                initialUrl,
                baseOriginUrl,
                ua,
                headOnly ? null : rangeHeader,
                relayPostUrl,
                16000
        );
        if (wv == null) {
            sendSimpleError(out, 502, "Bad Gateway", "WebView relay timeout");
            return;
        }
        int status = wv.status;
        if (status < 200 || status >= 400) {
            sendSimpleError(out, status >= 400 ? status : 502, "Upstream Error", "WebView relay HTTP " + status);
            return;
        }
        byte[] body = wv.body != null ? wv.body : new byte[0];
        String contentType = wv.contentType != null ? wv.contentType : "";
        String lowerCt = contentType.toLowerCase(Locale.ROOT);
        String lowerName = fileName != null ? fileName.toLowerCase(Locale.ROOT) : "";
        String finalUrl = (wv.finalUrl != null && !wv.finalUrl.isEmpty()) ? wv.finalUrl : initialUrl;

        if (lowerCt.contains("text/html") || lowerCt.contains("application/xhtml")) {
            sendSimpleError(out, 502, "Bad Gateway", "WebView HTML error response");
            return;
        }
        if (body.length == 0) {
            sendSimpleError(out, 502, "Bad Gateway", "WebView empty upstream body");
            return;
        }
        if (looksLikeHtmlBytes(body, body.length)) {
            sendSimpleError(out, 502, "Bad Gateway", "WebView HTML snippet response");
            return;
        }

        if (!hostKey.isEmpty()) {
            webviewRelayHosts.add(hostKey);
        }

        if (headOnly) {
            String headCt = lowerName.endsWith(".m3u8")
                    ? "application/vnd.apple.mpegurl"
                    : lowerName.endsWith(".ts")
                            ? "video/mp2t"
                            : (lowerName.endsWith(".mp4") || lowerName.endsWith(".m4s"))
                                    ? "video/mp4"
                                    : (contentType.isEmpty() ? "application/octet-stream" : contentType);
            StringBuilder hdr = new StringBuilder();
            hdr.append("HTTP/1.1 ").append(status).append(status == 206 ? " Partial Content\r\n" : " OK\r\n");
            hdr.append("Content-Type: ").append(headCt).append("\r\n");
            hdr.append("Content-Length: ").append(body.length).append("\r\n");
            if (wv.acceptRanges != null && !wv.acceptRanges.isEmpty()) {
                hdr.append("Accept-Ranges: ").append(wv.acceptRanges).append("\r\n");
            }
            hdr.append("Access-Control-Allow-Origin: *\r\n");
            hdr.append("Connection: close\r\n\r\n");
            out.write(hdr.toString().getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            return;
        }

        boolean urlLooksM3u8 = finalUrl.toLowerCase(Locale.ROOT).contains(".m3u8") || lowerName.endsWith(".m3u8");
        boolean ctLooksM3u8 = lowerCt.contains("mpegurl") || lowerCt.contains("x-mpegurl");
        boolean bodyLooksM3u8 = startsWithExtM3u(body, body.length);

        if (bodyLooksM3u8 || (ctLooksM3u8 && !isBinaryMediaMagic(body, body.length)) || (urlLooksM3u8 && body[0] == '#')) {
            String rawPlaylist = new String(body, StandardCharsets.UTF_8);
            String rewritten = rewriteM3u8Playlist(rawPlaylist, finalUrl, entry);
            byte[] outBytes = rewritten.getBytes(StandardCharsets.UTF_8);
            String hdr = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/vnd.apple.mpegurl\r\n"
                    + "Content-Length: " + outBytes.length + "\r\n"
                    + "Access-Control-Allow-Origin: *\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(hdr.getBytes(StandardCharsets.ISO_8859_1));
            out.write(outBytes);
            out.flush();
            return;
        }

        int scanLen = Math.min(body.length, 16384);
        boolean isRangePartial = rangeHeader != null && !rangeHeader.trim().isEmpty();
        boolean hasAes128 = entry.aes128Flag.get();
        int stripOffset = (lowerName.endsWith(".bin") || hasAes128 || isRangePartial)
                ? 0
                : findWrappedTsOffset(body, scanLen, lowerName.endsWith(".ts"));
        if (lowerName.endsWith(".ts") && !hasAes128 && !isRangePartial
                && looksLikeNonMediaTextError(body, stripOffset, scanLen)) {
            sendSimpleError(out, 502, "Bad Gateway", "WebView non-media text segment");
            return;
        }
        int outLen = Math.max(0, body.length - stripOffset);
        String resolvedCt = lowerName.endsWith(".bin")
                ? "application/octet-stream"
                : resolveHlsMediaContentType(body, stripOffset, scanLen, lowerCt, finalUrl, lowerName);
        int effectiveStatus = (stripOffset > 0 && status == 206) ? 200 : status;

        StringBuilder hdr = new StringBuilder();
        hdr.append("HTTP/1.1 ").append(effectiveStatus).append(effectiveStatus == 206 ? " Partial Content\r\n" : " OK\r\n");
        hdr.append("Content-Type: ").append(resolvedCt).append("\r\n");
        hdr.append("Content-Length: ").append(outLen).append("\r\n");
        if (stripOffset == 0 && effectiveStatus == 206 && wv.contentRange != null && !wv.contentRange.isEmpty()) {
            hdr.append("Content-Range: ").append(wv.contentRange).append("\r\n");
        }
        if (stripOffset == 0 && wv.acceptRanges != null && !wv.acceptRanges.isEmpty()) {
            hdr.append("Accept-Ranges: ").append(wv.acceptRanges).append("\r\n");
        }
        hdr.append("Access-Control-Allow-Origin: *\r\n");
        hdr.append("Cache-Control: no-store\r\n");
        hdr.append("Connection: close\r\n\r\n");
        out.write(hdr.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.write(body, stripOffset, outLen);
        out.flush();
    }

    private HlsUpstreamResult openHlsUpstreamWithMode(ProxyEntry entry, String urlStr, String rangeHeader, int mode) {
        String current = urlStr;
        for (int hops = 0; hops <= MAX_REDIRECTS; hops++) {
            HttpURLConnection conn = null;
            try {
                if (!isAllowedRemoteHttpUrl(current)) return null;
                URL url = new URL(current);
                String streamHost = url.getHost() != null ? url.getHost().toLowerCase(Locale.ROOT) : "";
                String streamOrigin = url.getProtocol() + "://" + url.getAuthority();
                String rawRef = entry.referer;
                String rawOrigin = entry.origin;
                String refOrigin = "";
                String refHost = "";
                if (!rawRef.isEmpty()) {
                    try {
                        URL ru = new URL(rawRef);
                        refHost = ru.getHost() != null ? ru.getHost().toLowerCase(Locale.ROOT) : "";
                        refOrigin = ru.getProtocol() + "://" + ru.getAuthority();
                    } catch (Exception ignored) {}
                }
                if ((rawRef.isEmpty() || (!streamHost.isEmpty() && streamHost.equals(refHost)))
                        && !entry.pageUrl.isEmpty()) {
                    try {
                        URL pu = new URL(entry.pageUrl);
                        String pageHost = pu.getHost() != null ? pu.getHost().toLowerCase(Locale.ROOT) : "";
                        if (!pageHost.isEmpty() && !pageHost.equals(streamHost)) {
                            rawRef = entry.pageUrl;
                            refHost = pageHost;
                            refOrigin = pu.getProtocol() + "://" + pu.getAuthority();
                            rawOrigin = refOrigin;
                        }
                    } catch (Exception ignored) {}
                }
                boolean isCrossOrigin = !streamHost.isEmpty() && !refHost.isEmpty() && !streamHost.equals(refHost);

                conn = ProxyRouter.openConnection(url, entry.useProxy);
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setUseCaches(false);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("Accept", "*/*");
                conn.setRequestProperty("Accept-Encoding", "identity");
                conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9,zh-CN;q=0.8");
                conn.setRequestProperty("User-Agent", !entry.userAgent.isEmpty() ? entry.userAgent : DEFAULT_UA);

                String sendRef = null;
                String sendOrigin = null;
                boolean sendCookie = false;
                if (mode == 0) {
                    if (isCrossOrigin && !refOrigin.isEmpty()) {
                        sendRef = refOrigin + "/";
                        sendOrigin = refOrigin;
                    } else {
                        sendRef = rawRef;
                        sendOrigin = rawOrigin;
                        sendCookie = !isCrossOrigin;
                    }
                } else if (mode == 1) {
                    sendRef = rawRef;
                    sendOrigin = !refOrigin.isEmpty() ? refOrigin : rawOrigin;
                    sendCookie = true;
                } else if (mode == 2) {
                    sendRef = !refOrigin.isEmpty() ? (refOrigin + "/") : rawRef;
                } else if (mode == 3) {
                    sendRef = rawRef;
                } else if (mode == 4) {
                    sendRef = streamOrigin + "/";
                    sendOrigin = streamOrigin;
                } else if (mode == 6) {
                    sendRef = rawRef;
                    sendOrigin = !refOrigin.isEmpty() ? refOrigin : rawOrigin;
                }

                if (sendRef != null && !sendRef.isEmpty()) conn.setRequestProperty("Referer", sendRef);
                if (sendOrigin != null && !sendOrigin.isEmpty()) {
                    conn.setRequestProperty("Origin", sendOrigin);
                    String sendOriginHost = extractHostLower(sendOrigin);
                    if (!sendOriginHost.isEmpty() && !streamHost.isEmpty()) {
                        conn.setRequestProperty("Sec-Fetch-Dest", "empty");
                        conn.setRequestProperty("Sec-Fetch-Mode", "cors");
                        conn.setRequestProperty("Sec-Fetch-Site", sendOriginHost.equals(streamHost) ? "same-origin" : "cross-site");
                    }
                }
                if (sendCookie) {
                    String hostCookie = "";
                    try {
                        String cmCookie = CookieManager.getInstance().getCookie(current);
                        if (cmCookie != null && !cmCookie.trim().isEmpty()) hostCookie = cmCookie.trim();
                    } catch (Exception ignored) {}
                    String cookie = !hostCookie.isEmpty() ? hostCookie : entry.cookie;
                    if (cookie != null && !cookie.isEmpty()) conn.setRequestProperty("Cookie", cookie);
                }
                if (rangeHeader != null && !rangeHeader.isEmpty()) {
                    conn.setRequestProperty("Range", rangeHeader);
                }

                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null || loc.trim().isEmpty()) return null;
                    current = new URL(url, loc.trim()).toString();
                    continue;
                }
                HlsUpstreamResult result = new HlsUpstreamResult();
                result.conn = conn;
                result.status = code;
                result.finalUrl = current;
                return result;
            } catch (Exception e) {
                if (conn != null) conn.disconnect();
                return null;
            }
        }
        return null;
    }

    private String rewriteM3u8Playlist(String content, String baseUrl, ProxyEntry parent) {
        StringBuilder out = new StringBuilder(content.length() + 1024);
        String[] lines = content.split("\\r?\\n");
        boolean nextLineIsVariantPlaylist = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                out.append('\n');
                continue;
            }
            if (trimmed.startsWith("#")) {
                String upper = trimmed.toUpperCase(Locale.ROOT);
                if (upper.startsWith("#EXT-X-STREAM-INF")) {
                    nextLineIsVariantPlaylist = true;
                }
                if (upper.startsWith("#EXT-X-KEY") && upper.contains("AES-128")) {
                    parent.aes128Flag.set(true);
                }
                if (trimmed.contains("URI=\"") || trimmed.contains("URI =\"")) {
                    boolean isKeyLine = upper.startsWith("#EXT-X-KEY");
                    boolean isMapLine = upper.startsWith("#EXT-X-MAP");
                    boolean isMediaLine = upper.startsWith("#EXT-X-MEDIA") || upper.startsWith("#EXT-X-I-FRAME-STREAM-INF");
                    Matcher m = URI_ATTR_PATTERN.matcher(line);
                    StringBuffer sb = new StringBuffer();
                    while (m.find()) {
                        String rawUri = m.group(2);
                        String abs = resolveRelativeUrl(baseUrl, rawUri);
                        if (isAllowedRemoteHttpUrl(abs)) {
                            String fname;
                            if (isMediaLine || abs.toLowerCase(Locale.ROOT).contains(".m3u8")) {
                                fname = "playlist.m3u8";
                            } else if (isKeyLine) {
                                fname = "key.bin";
                            } else if (isMapLine) {
                                fname = "init.mp4";
                            } else {
                                fname = "seg.ts";
                            }
                            String proxied = registerHlsInternal(
                                    abs, parent.referer, parent.origin, parent.userAgent, parent.cookie,
                                    parent.useProxy, parent.pageUrl, parent.preferNoReferer, fname, parent.aes128Flag
                            );
                            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + proxied + m.group(3)));
                        } else {
                            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(0)));
                        }
                    }
                    m.appendTail(sb);
                    out.append(sb).append('\n');
                } else {
                    out.append(line).append('\n');
                }
            } else {
                String abs = resolveRelativeUrl(baseUrl, trimmed);
                if (isAllowedRemoteHttpUrl(abs)) {
                    String lowAbs = abs.toLowerCase(Locale.ROOT);
                    boolean isPl = nextLineIsVariantPlaylist || lowAbs.contains(".m3u8") || lowAbs.contains("/playlist");
                    String fname = isPl ? "playlist.m3u8" : (lowAbs.contains(".m4s") ? "seg.m4s" : "seg.ts");
                    String proxied = registerHlsInternal(
                            abs, parent.referer, parent.origin, parent.userAgent, parent.cookie,
                            parent.useProxy, parent.pageUrl, parent.preferNoReferer, fname, parent.aes128Flag
                    );
                    out.append(proxied).append('\n');
                } else {
                    out.append(line).append('\n');
                }
                nextLineIsVariantPlaylist = false;
            }
        }
        return out.toString();
    }

    private static void writeHttpChunk(OutputStream out, byte[] data, int offset, int length) throws IOException {
        if (length <= 0) return;
        String hex = Integer.toHexString(length) + "\r\n";
        out.write(hex.getBytes(StandardCharsets.ISO_8859_1));
        out.write(data, offset, length);
        out.write("\r\n".getBytes(StandardCharsets.ISO_8859_1));
    }

    private static void drainAndDisconnect(HttpURLConnection conn) {
        if (conn == null) return;
        try {
            InputStream es = conn.getErrorStream();
            if (es != null) {
                byte[] buf = new byte[512];
                int total = 0;
                int n;
                while (total < 2048 && (n = es.read(buf)) != -1) total += n;
                safeClose(es);
            }
        } catch (Exception ignored) {}
        try {
            conn.disconnect();
        } catch (Exception ignored) {}
    }

    private static long getHlsContentLengthCompat(HttpURLConnection conn) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return conn.getContentLengthLong();
        }
        String raw = conn.getHeaderField("Content-Length");
        if (raw != null && !raw.trim().isEmpty()) {
            try { return Long.parseLong(raw.trim()); } catch (Exception ignored) {}
        }
        return conn.getContentLength();
    }

    private static String resolveRelativeUrl(String baseUrl, String relative) {
        try {
            return new URL(new URL(baseUrl), relative).toString();
        } catch (Exception e) {
            return relative;
        }
    }

    private static int readUpTo(InputStream in, byte[] target) throws IOException {
        int total = 0;
        while (total < target.length) {
            int n = in.read(target, total, target.length - total);
            if (n == -1) break;
            total += n;
        }
        return total;
    }

    private static boolean startsWithExtM3u(byte[] bytes, int len) {
        int i = 0;
        if (len >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) i = 3;
        while (i < len && (bytes[i] == ' ' || bytes[i] == '\t' || bytes[i] == '\r' || bytes[i] == '\n')) i++;
        if (i + 7 > len) return false;
        String head = new String(bytes, i, 7, StandardCharsets.ISO_8859_1);
        return "#EXTM3U".equalsIgnoreCase(head);
    }

    private static boolean looksLikeHtmlBytes(byte[] bytes, int len) {
        int sampleLen = Math.min(len, 256);
        String sample = new String(bytes, 0, sampleLen, StandardCharsets.UTF_8).trim().toLowerCase(Locale.ROOT);
        return sample.startsWith("<!doctype") || sample.startsWith("<html") || sample.startsWith("<head");
    }

    private static boolean isBinaryMediaMagic(byte[] bytes, int len) {
        if (len >= 1 && (bytes[0] & 0xFF) == 0x47) return true;
        if (len >= 8 && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p') return true;
        if (len >= 8 && bytes[4] == 'm' && bytes[5] == 'o' && bytes[6] == 'o' && bytes[7] == 'f') return true;
        return false;
    }

    private static int findWrappedTsOffset(byte[] bytes, int len, boolean allowGenericScan) {
        if (len <= 32) return 0;
        if ((bytes[0] & 0xFF) == 0x47) return 0;
        if (isBinaryMediaMagic(bytes, len)) return 0;
        if (len >= 3 && bytes[0] == 'I' && bytes[1] == 'D' && bytes[2] == '3') return 0;
        if (len >= 4 && (bytes[0] & 0xFF) == 0x1A && (bytes[1] & 0xFF) == 0x45
                && (bytes[2] & 0xFF) == 0xDF && (bytes[3] & 0xFF) == 0xA3) return 0;

        boolean isBmp = bytes[0] == 0x42 && bytes[1] == 0x4D;
        boolean isPng = (bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47;
        boolean isGif = bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == '8';
        boolean isJpg = (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF;
        boolean isWebp = bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && len >= 12 && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
        boolean isWoff = bytes[0] == 'w' && bytes[1] == 'O' && bytes[2] == 'F' && (bytes[3] == 'F' || bytes[3] == '2');

        if (isBmp || isPng || isGif || isJpg || isWebp || isWoff) {
            int limit = Math.min(len - 1, 16384);
            for (int i = 8; i < limit; i++) {
                if ((bytes[i] & 0xFF) == 0x47
                        && (i + 188 < len && (bytes[i + 188] & 0xFF) == 0x47)
                        && (i + 376 >= len || (bytes[i + 376] & 0xFF) == 0x47)) {
                    return i;
                }
            }
        } else if (allowGenericScan && len >= 565) {
            int limit = Math.min(len - 565, 16384);
            for (int i = 1; i <= limit; i++) {
                if ((bytes[i] & 0xFF) == 0x47
                        && (bytes[i + 188] & 0xFF) == 0x47
                        && (bytes[i + 376] & 0xFF) == 0x47
                        && (bytes[i + 564] & 0xFF) == 0x47) {
                    return i;
                }
            }
        }
        return 0;
    }

    private static boolean looksLikeNonMediaTextError(byte[] bytes, int offset, int len) {
        int avail = len - offset;
        if (avail <= 0) return true;
        int first = bytes[offset] & 0xFF;
        if (first == 0x47) return false;
        if (avail >= 3 && bytes[offset] == 'I' && bytes[offset + 1] == 'D' && bytes[offset + 2] == '3') return false;
        if (avail >= 8 && bytes[offset + 4] == 'f' && bytes[offset + 5] == 't' && bytes[offset + 6] == 'y' && bytes[offset + 7] == 'p') return false;
        if (avail >= 8 && bytes[offset + 4] == 'm' && bytes[offset + 5] == 'o' && bytes[offset + 6] == 'o' && bytes[offset + 7] == 'f') return false;
        if (avail >= 8 && bytes[offset + 4] == 's' && bytes[offset + 5] == 't' && bytes[offset + 6] == 'y' && bytes[offset + 7] == 'p') return false;
        int checkLen = Math.min(avail, 256);
        int printable = 0;
        for (int i = 0; i < checkLen; i++) {
            int b = bytes[offset + i] & 0xFF;
            if ((b >= 0x20 && b <= 0x7E) || b == '\r' || b == '\n' || b == '\t') printable++;
        }
        return printable >= (checkLen * 95) / 100;
    }

    private static String resolveHlsMediaContentType(
            byte[] bytes, int offset, int len, String lowerCt, String url, String lowerFileName
    ) {
        int avail = len - offset;
        if (avail >= 189 && (bytes[offset] & 0xFF) == 0x47 && (bytes[offset + 188] & 0xFF) == 0x47) return "video/mp2t";
        if (avail >= 197 && (bytes[offset + 4] & 0xFF) == 0x47 && (bytes[offset + 196] & 0xFF) == 0x47) return "video/mp2t";
        if (avail >= 1 && avail < 189 && (bytes[offset] & 0xFF) == 0x47
                && ((lowerFileName != null && lowerFileName.endsWith(".ts")) || lowerCt.contains("mp2t"))) {
            return "video/mp2t";
        }
        if (avail >= 8 && bytes[offset + 4] == 'f' && bytes[offset + 5] == 't' && bytes[offset + 6] == 'y' && bytes[offset + 7] == 'p') return "video/mp4";
        if (avail >= 8 && bytes[offset + 4] == 'm' && bytes[offset + 5] == 'o' && bytes[offset + 6] == 'o' && bytes[offset + 7] == 'v') return "video/mp4";
        if (avail >= 8 && bytes[offset + 4] == 'm' && bytes[offset + 5] == 'o' && bytes[offset + 6] == 'o' && bytes[offset + 7] == 'f') return "video/mp4";
        if (avail >= 8 && bytes[offset + 4] == 's' && bytes[offset + 5] == 't' && bytes[offset + 6] == 'y' && bytes[offset + 7] == 'p') return "video/mp4";
        if (avail >= 4 && (bytes[offset] & 0xFF) == 0x1A && (bytes[offset + 1] & 0xFF) == 0x45
                && (bytes[offset + 2] & 0xFF) == 0xDF && (bytes[offset + 3] & 0xFF) == 0xA3) {
            int scan = Math.min(avail, 128);
            String ebmlHeader = new String(bytes, offset, scan, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
            return ebmlHeader.contains("webm") ? "video/webm" : "video/x-matroska";
        }
        if (avail >= 4 && bytes[offset] == 'F' && bytes[offset + 1] == 'L' && bytes[offset + 2] == 'V' && (bytes[offset + 3] & 0xFF) == 0x01) {
            return "video/x-flv";
        }
        if (lowerCt.startsWith("video/") || lowerCt.startsWith("audio/")) {
            return lowerCt.split(";")[0].trim();
        }
        if (lowerFileName != null && lowerFileName.endsWith(".ts")) return "video/mp2t";
        if (lowerFileName != null && (lowerFileName.endsWith(".mp4") || lowerFileName.endsWith(".m4s"))) return "video/mp4";
        if (lowerFileName != null && lowerFileName.endsWith(".mkv")) return "video/x-matroska";
        if (lowerFileName != null && lowerFileName.endsWith(".webm")) return "video/webm";
        if (url != null && url.toLowerCase(Locale.ROOT).contains(".mp4")) return "video/mp4";
        return "application/octet-stream";
    }
}
