package com.streamforge.cloudstream;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.result.ActivityResult;
import androidx.core.content.FileProvider;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Capacitor 6 bridge plugin exposing the native Android Chromium WebView browser
 * (InAppBrowserActivity) plus silent background anti-bot challenge solving
 * (mirroring CloudStream's CloudflareKiller behavior on-device).
 */
@CapacitorPlugin(name = "NativeBrowser")
public class NativeBrowserPlugin extends Plugin {
    private static final String MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern STREAM_URL_PATTERN = Pattern.compile(
            "(?:\\.m3u8|\\.mp4|\\.mpd|\\.m4v|\\.mov|\\.webm|/hls\\d*/|/m3u8/|/get_video|/videoplayback|/urlset/|/manifest(?:/|\\.|\\?|$)|/playlist(?:/|\\.|\\?|$)|/v/eyJ|(?:f4splay|f4scdn|f4jav)\\.[^/]+/u/[^/?#]+|/u/[a-zA-Z0-9_-]{6,}/\\d+(?:[/?#]|$)|(?:playlist|master|index|chunklist|mono)[^/?#]*\\.txt|[?&](?:mime|type|format)=?(?:m3u8|mp4|video|hls|webm))(?:[/?#&=]|$)",
            Pattern.CASE_INSENSITIVE
    );
    static final Pattern SKIP_RANGE_ASSET_PATTERN = Pattern.compile(
            "\\.(?:ts|m4s|m4a|aac|mp3|ogg|opus|vtt|srt|ass|ssa|wasm|json|xml|html?|php|js|css|jpe?g|png|gif|webp|avif|svg|ico|bmp|woff2?|ttf|otf|eot)(?:[?#]|$)|/(?:seg|chunk|frag)[_-]?\\d+\\.|/(?:thumbs?|sprites?|avatars?|covers?|posters?)/",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SKIP_STREAM_PATTERN = Pattern.compile(
            "(?:\\.(?:jpe?g|png|gif|webp|svg|ico|css|js|woff2?|ttf)(?:[?#]|$)|://(?:sample|preview|trailer|ads?)\\.|(?:^|[./])(?:(?:tencc|cc|awscc)\\d*\\.(?:dmm\\.co\\.jp|r18\\.com)|dmm\\.co\\.jp/(?:pv|litevideo|freepv)/|sample\\.mgstage\\.com|prestige-av\\.com/sample)|(?:^|[./])(?:playhubconnect|chnsrv|exosrv|onclkds|a-ads|ad-maven|propellerads|galaksion|monetag|richads|kadam|evadav|pushub|adcash|bidvertiser|zeropark|plugrush|trafficstars|trafficfactory|adxpansion|adnium|popmyads|clickaine|syndication|saawsedge|stripcdn|doppiocdn|chaturbate|mmcdn|bongacams|livejasmin|camwhores|myfreecams|streamate|camsoda|flirt4free|imlive|xlovecam|xhamsterlive|exoclick|tsyndicate|juicyads|trafficjunky|popads|popcash|clickadu|adsterra|hilltopads|magsrv|realsrv|smartpop|adnxs|spotx|springserve|adservice|adsystem|doubleclick|googlesyndication)\\.|/hls/\\d{6,}/master/|/thumb|/previews?|/samples?|/trailers?|/litevideo/|/freepv/|/pv/|/dmc/|/short/|/demo/|/clips?/|/sprite|/banners?|/preroll|/pre-roll|/vast|/vpaid|/ima/|/ima3/|/ssp/|/rtb/|/openrtb|/adx/|/bid/|/prebid|/adunit|/adserver|/ad[-_]?video|/video[-_]?ad|/pop[-_]?video|/banner[-_]?video|/gif[-_]?video|/floating[-_]?ad|/autoplay[-_]?ad|/promo[-_]?video|/sponsors?/|/creatives?/|/campaigns?/|/floating/|/ads?/|/promo/|/teaser|/popunder|/commercial|/bumper|analytics|_(?:sm|dm|mhb|dmb)_(?:w|s)\\.(?:mp4|m3u8)(?:[?#]|$)|[_-](?:preview|trailer|sample|teaser|demo|ad\\d*|promo|banner)\\.(?:mp4|m3u8|webm|ts)(?:[?#]|$)|[?&](?:ad|preroll|preview|trailer|sample)=1)",
            Pattern.CASE_INSENSITIVE
    );
    static final long REAL_FEATURE_MP4_MIN_BYTES = 25L * 1024L * 1024L;
    static final long TINY_AD_MP4_MAX_BYTES = 5L * 1024L * 1024L;
    static final double REAL_FEATURE_HLS_MIN_SEC = 180.0;
    static final double TINY_AD_HLS_MAX_SEC = 75.0;

    private static volatile long sTinyAdMp4MaxBytes = TINY_AD_MP4_MAX_BYTES;
    private static volatile long sRealFeatureMp4MinBytes = REAL_FEATURE_MP4_MIN_BYTES;
    private static volatile double sTinyAdDurationSec = TINY_AD_HLS_MAX_SEC;
    private static volatile double sRealFeatureDurationSec = REAL_FEATURE_HLS_MIN_SEC;
    private static volatile boolean sSmartBehaviorEnabled = true;
    private static volatile boolean sFilterDynamicOverlays = true;

    public static void applyAdFilterConfig(
            long tinyAdMp4MaxBytes,
            long realFeatureMp4MinBytes,
            double tinyAdDurationSec,
            double realFeatureDurationSec,
            boolean smartBehaviorEnabled,
            boolean filterDynamicOverlays
    ) {
        sTinyAdMp4MaxBytes = Math.max(0L, tinyAdMp4MaxBytes);
        sRealFeatureMp4MinBytes = Math.max(Math.max(5L * 1024L * 1024L, sTinyAdMp4MaxBytes), realFeatureMp4MinBytes);
        sTinyAdDurationSec = Math.max(0.0, tinyAdDurationSec);
        sRealFeatureDurationSec = Math.max(Math.max(30.0, sTinyAdDurationSec), realFeatureDurationSec);
        sSmartBehaviorEnabled = smartBehaviorEnabled;
        sFilterDynamicOverlays = filterDynamicOverlays;
    }

    public static long getTinyAdMp4MaxBytes() { return sTinyAdMp4MaxBytes; }
    public static long getRealFeatureMp4MinBytes() { return sRealFeatureMp4MinBytes; }
    public static double getTinyAdDurationSec() { return sTinyAdDurationSec; }
    public static double getRealFeatureDurationSec() { return sRealFeatureDurationSec; }
    public static boolean isSmartBehaviorEnabled() { return sSmartBehaviorEnabled; }
    public static boolean isFilterDynamicOverlaysEnabled() { return sFilterDynamicOverlays; }
    private static final Pattern EXTINF_DURATION_PATTERN = Pattern.compile("#EXTINF:([0-9]+(?:\\.[0-9]+)?)");
    private static final Pattern HLS_RESOLUTION_PATTERN = Pattern.compile("RESOLUTION=(\\d{2,5}x\\d{2,5})", Pattern.CASE_INSENSITIVE);
    private static final Pattern HLS_BANDWIDTH_PATTERN = Pattern.compile("(?:AVERAGE-)?BANDWIDTH=(\\d{4,10})", Pattern.CASE_INSENSITIVE);
    private static final Pattern HLS_MAP_URI_PATTERN = Pattern.compile("#EXT-X-MAP:[^\\r\\n]*URI=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern DASH_DURATION_PATTERN = Pattern.compile("mediaPresentationDuration=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern DASH_WIDTH_PATTERN = Pattern.compile("\\bwidth=\"(\\d{2,5})\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern DASH_HEIGHT_PATTERN = Pattern.compile("\\bheight=\"(\\d{2,5})\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern DASH_BANDWIDTH_PATTERN = Pattern.compile("\\bbandwidth=\"(\\d{4,10})\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern URL_RES_HINT_PATTERN = Pattern.compile("(?:^|[/_\\-.?&=])(2160|1440|1080|720|540|480|360)p?(?:[/_\\-.?&#]|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTENT_RANGE_TOTAL_PATTERN = Pattern.compile("/(\\d+)\\s*$");
    private static final int MAX_CAPTURED_STREAMS = 60;
    private static final int MAX_PROBED_URLS = 32;
    private static final long REAL_STREAM_SETTLE_BASE_MS = 2400L;
    private static final long REAL_STREAM_SETTLE_MULTI_MS = 3800L;
    private static final String SNIFF_TEMPLATE_PREFS_NAME = "sf_sniff_templates_v1";
    private static final int MAX_SAVED_SNIFF_TEMPLATES = 120;
    private static final String UPDATE_PREFS_NAME = "sf_updater_prefs";
    private static final String KEY_COMPLETED_INSTALL_COUNT = "completed_install_count";
    private static final String KEY_INSTALL_LAUNCH_COUNT = "install_launch_count";
    private static final String KEY_LAST_SEEN_VERSION_CODE = "last_seen_version_code";
    private static final String KEY_LAST_CLEANUP_AT_MS = "last_cleanup_at_ms";
    private static final int CLEANUP_EVERY_N_INSTALLS = 3;
    private static final long STALE_TMP_MAX_AGE_MS = 10L * 60L * 1000L;
    private static final long STALE_APK_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L;
    private static final long INSTALLER_GRACE_WINDOW_MS = 2L * 60L * 1000L;
    private static final long CLEANUP_MIN_CHECK_INTERVAL_MS = 30L * 1000L;
    private static final long STARTUP_CLEANUP_DELAY_MS = 2500L;
    private static final String UPDATE_APK_FILE_NAME = "cloudstream-forge-update.apk";
    private static final String UPDATE_TMP_FILE_NAME = "cloudstream-forge-update.tmp";
    private static final String GESTURE_PREFS_NAME = "sf_player_gestures_v1";
    private static final int MAX_SAVED_GESTURE_HOSTS = 80;

    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final List<WebView> sActiveHiddenWebViews = Collections.synchronizedList(new ArrayList<WebView>());

    private final Handler mainHandler = sMainHandler;
    private WebView silentWebView;
    private Runnable silentPollRunnable;
    private boolean silentActive = false;
    private final List<WebView> activeHiddenWebViews = sActiveHiddenWebViews;
    private final AtomicBoolean updateTransferInProgress = new AtomicBoolean(false);
    private final AtomicBoolean updateCleanupRunning = new AtomicBoolean(false);
    private volatile long lastInstallerLaunchAtMs = 0L;
    private volatile long lastUpdateCleanupCheckAtMs = 0L;
    private final Object pluginRelayLock = new Object();
    private volatile WebViewStreamRelay pluginStreamRelay = null;
    private ViewTreeObserver.OnWindowFocusChangeListener windowFocusListener = null;
    private ViewTreeObserver observedTreeObserver = null;

    private void attachWindowFocusObserver() {
        try {
            Activity act = getActivity();
            if (act == null || act.getWindow() == null || act.getWindow().getDecorView() == null) return;
            ViewTreeObserver vto = act.getWindow().getDecorView().getViewTreeObserver();
            if (vto == null || !vto.isAlive()) return;
            if (windowFocusListener != null && observedTreeObserver == vto) return;
            detachWindowFocusObserver();
            observedTreeObserver = vto;
            windowFocusListener = new ViewTreeObserver.OnWindowFocusChangeListener() {
                @Override
                public void onWindowFocusChanged(boolean hasFocus) {
                    FloatingPipService.setAppVisibleStatic(hasFocus);
                }
            };
            vto.addOnWindowFocusChangeListener(windowFocusListener);
        } catch (Throwable ignored) {
        }
    }

    private void detachWindowFocusObserver() {
        try {
            if (observedTreeObserver != null && observedTreeObserver.isAlive() && windowFocusListener != null) {
                observedTreeObserver.removeOnWindowFocusChangeListener(windowFocusListener);
            }
        } catch (Throwable ignored) {
        } finally {
            observedTreeObserver = null;
            windowFocusListener = null;
        }
    }

    @Override
    public void load() {
        super.load();
        CrashLogManager.install(getContext());
        ProxyRouter.init(getContext());
        NativeStore.INSTANCE.loadAdFilterConfig(getContext());
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                attachWindowFocusObserver();
            }
        });
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                scheduleSilentUpdateCacheCleanup(false);
            }
        }, STARTUP_CLEANUP_DELAY_MS);
    }

    private static boolean isAllowedHttpUrl(String url) {
        if (url == null) return false;
        String low = url.trim().toLowerCase(Locale.ROOT);
        return low.startsWith("http://") || low.startsWith("https://");
    }

    private static String sanitizeHeaderValue(String raw) {
        if (raw == null) return "";
        return raw.replace('\r', ' ').replace('\n', ' ').trim();
    }

    private static boolean looksLikeChallengePage(String title, String htmlSnippet) {
        String combined = ((title != null ? title : "") + "\n" + (htmlSnippet != null ? htmlSnippet : "")).toLowerCase(Locale.ROOT);
        return combined.contains("just a moment")
                || combined.contains("checking your browser")
                || combined.contains("checking browser")
                || combined.contains("please wait while we validate your connection")
                || combined.contains("performing security verification")
                || combined.contains("attention required")
                || combined.contains("cf-browser-verification")
                || combined.contains("challenge-platform")
                || combined.contains("_cf_chl_opt")
                || combined.contains("ddos-guard")
                || combined.contains("enable javascript and cookies to continue")
                || combined.contains("cf-turnstile")
                || combined.contains("verify you are human");
    }

    private static boolean looksLikeInteractiveChallenge(String htmlSnippet) {
        if (htmlSnippet == null || htmlSnippet.isEmpty()) return false;
        String low = htmlSnippet.toLowerCase(Locale.ROOT);
        return low.contains("cf-turnstile")
                || low.contains("challenges.cloudflare.com/turnstile")
                || low.contains("challenges.cloudflare.com/cdn-cgi")
                || low.contains("h-captcha")
                || low.contains("g-recaptcha");
    }

    private static void mergeCookieString(Map<String, String> target, String rawCookies) {
        if (rawCookies == null || rawCookies.isEmpty()) return;
        for (String seg : rawCookies.split(";")) {
            String trimmed = seg.trim();
            int eq = trimmed.indexOf('=');
            if (eq > 0) {
                String name = trimmed.substring(0, eq).trim();
                if (!name.isEmpty()) {
                    target.put(name, trimmed);
                }
            }
        }
    }

    static String mergeCookies(String originCookies, String directCookies) {
        Map<String, String> merged = new LinkedHashMap<>();
        mergeCookieString(merged, originCookies);
        mergeCookieString(merged, directCookies);
        StringBuilder sb = new StringBuilder();
        for (String pair : merged.values()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(pair);
        }
        return sb.toString();
    }

    /**
     * Expires Android WebView cookies strictly for the target hostname (and safe
     * registrable parent domain when given a subdomain) without ever calling removeAllCookies().
     */
    static void clearCookiesForHost(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            return;
        }
        try {
            android.net.Uri parsed = android.net.Uri.parse(rawUrl.trim());
            String host = parsed.getHost();
            if (host == null || host.trim().isEmpty()) {
                return;
            }
            host = host.trim().toLowerCase(Locale.ROOT);
            LinkedHashSet<String> hosts = new LinkedHashSet<>();
            hosts.add(host);

            if (!host.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+$")) {
                String[] labels = host.split("\\.");
                if (labels.length >= 3) {
                    String tld = labels[labels.length - 1];
                    String sld = labels[labels.length - 2];
                    boolean isMultiPartSuffix = tld.length() == 2
                            && ("co".equals(sld) || "com".equals(sld) || "org".equals(sld)
                            || "net".equals(sld) || "gov".equals(sld) || "edu".equals(sld) || "ac".equals(sld));
                    int keep = isMultiPartSuffix ? 3 : 2;
                    if (labels.length > keep) {
                        StringBuilder parent = new StringBuilder();
                        for (int i = labels.length - keep; i < labels.length; i++) {
                            if (parent.length() > 0) parent.append('.');
                            parent.append(labels[i]);
                        }
                        hosts.add(parent.toString());
                    }
                }
            }

            CookieManager cm = CookieManager.getInstance();
            String expire = "Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/";
            String rawPath = parsed.getPath();
            boolean hasSubPath = rawPath != null && !rawPath.isEmpty() && !"/".equals(rawPath);

            for (String h : hosts) {
                LinkedHashSet<String> urls = new LinkedHashSet<>();
                urls.add("https://" + h + "/");
                urls.add("http://" + h + "/");
                if (hasSubPath && h.equals(host)) {
                    urls.add(rawUrl.trim());
                }
                LinkedHashSet<String> cookieNames = new LinkedHashSet<>();
                for (String u : urls) {
                    String existing = cm.getCookie(u);
                    if (existing != null && !existing.isEmpty()) {
                        for (String part : existing.split(";")) {
                            String trimmed = part.trim();
                            int eq = trimmed.indexOf('=');
                            if (eq > 0) {
                                String name = trimmed.substring(0, eq).trim();
                                if (!name.isEmpty()) {
                                    cookieNames.add(name);
                                }
                            }
                        }
                    }
                }
                for (String name : cookieNames) {
                    cm.setCookie("https://" + h + "/", name + "=; " + expire + "; Secure");
                    cm.setCookie("https://" + h + "/", name + "=; " + expire + "; Secure; SameSite=None");
                    cm.setCookie("https://" + h + "/", name + "=; " + expire + "; Secure; SameSite=None; Partitioned");
                    cm.setCookie("https://" + h + "/", name + "=; " + expire + "; Domain=" + h + "; Secure");
                    cm.setCookie("https://" + h + "/", name + "=; " + expire + "; Domain=" + h + "; Secure; SameSite=None");
                    cm.setCookie("https://" + h + "/", name + "=; " + expire + "; Domain=." + h + "; Secure");
                    cm.setCookie("https://" + h + "/", name + "=; " + expire + "; Domain=." + h + "; Secure; SameSite=None");
                    cm.setCookie("https://" + h + "/", name + "=; " + expire + "; Domain=." + h + "; Secure; SameSite=None; Partitioned");
                    cm.setCookie("http://" + h + "/", name + "=; " + expire);
                    cm.setCookie("http://" + h + "/", name + "=; " + expire + "; Domain=" + h);
                    cm.setCookie("http://" + h + "/", name + "=; " + expire + "; Domain=." + h);
                    if (hasSubPath && h.equals(host)) {
                        cm.setCookie(rawUrl.trim(), name + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=" + rawPath);
                    }
                }
            }
            cm.flush();

            // Also remove matching host cookies from CapacitorHttp's java.net.CookieManager jar (if present)
            java.net.CookieHandler handler = java.net.CookieHandler.getDefault();
            if (handler instanceof java.net.CookieManager) {
                java.net.CookieStore store = ((java.net.CookieManager) handler).getCookieStore();
                if (store != null) {
                    java.util.List<java.net.HttpCookie> all = new java.util.ArrayList<>(store.getCookies());
                    for (java.net.HttpCookie c : all) {
                        String dom = c.getDomain() != null ? c.getDomain().trim().toLowerCase(Locale.ROOT) : "";
                        String normDom = dom.startsWith(".") ? dom.substring(1) : dom;
                        boolean matched = false;
                        for (String h : hosts) {
                            if (normDom.equals(h) || normDom.endsWith("." + h) || h.endsWith("." + normDom)) {
                                matched = true;
                                break;
                            }
                        }
                        if (matched) {
                            try {
                                store.remove(null, c);
                            } catch (Exception ignoredRemove) {
                                try {
                                    store.remove(new java.net.URI("https://" + normDom + "/"), c);
                                } catch (Exception ignoredUri) {
                                    // ignore single cookie removal failure
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // Never fall back to removeAllCookies() so unrelated sites remain untouched
        }
    }

    private static String readCookiesForUrlStatic(String url) {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.flush();
            String direct = sanitizeHeaderValue(cm.getCookie(url));
            String byOrigin = "";
            android.net.Uri parsed = android.net.Uri.parse(url);
            if (parsed.getScheme() != null && parsed.getHost() != null) {
                String origin = parsed.getScheme() + "://" + parsed.getHost() + "/";
                byOrigin = sanitizeHeaderValue(cm.getCookie(origin));
            }
            return mergeCookies(byOrigin, direct);
        } catch (Exception ignored) {
            // ignore cookie lookup failures
        }
        return "";
    }

    private String readCookiesForUrl(String url) {
        return readCookiesForUrlStatic(url);
    }

    private static String toOriginHomepage(String rawUrl) {
        try {
            android.net.Uri parsed = android.net.Uri.parse(rawUrl);
            if (parsed.getScheme() != null && parsed.getHost() != null) {
                int port = parsed.getPort();
                if (port > 0 && port != 80 && port != 443) {
                    return parsed.getScheme() + "://" + parsed.getHost() + ":" + port + "/";
                }
                return parsed.getScheme() + "://" + parsed.getHost() + "/";
            }
        } catch (Exception ignored) {
            // fallback to original URL
        }
        return rawUrl;
    }

    private void cleanupSilentWebView() {
        silentActive = false;
        if (silentPollRunnable != null) {
            mainHandler.removeCallbacks(silentPollRunnable);
            silentPollRunnable = null;
        }
        if (silentWebView != null) {
            try {
                ViewGroup parent = (ViewGroup) silentWebView.getParent();
                if (parent != null) {
                    parent.removeView(silentWebView);
                }
                silentWebView.stopLoading();
                silentWebView.destroy();
            } catch (Exception ignored) {
                // ignore cleanup failures
            }
            silentWebView = null;
        }
    }

    private static void destroyHiddenWebViewStatic(final WebView wv) {
        if (wv == null) return;
        sActiveHiddenWebViews.remove(wv);
        try {
            ViewGroup parent = (ViewGroup) wv.getParent();
            if (parent != null) {
                parent.removeView(wv);
            }
            wv.stopLoading();
            wv.destroy();
        } catch (Exception ignored) {
            // ignore cleanup failures
        }
    }

    private void destroyHiddenWebView(final WebView wv) {
        destroyHiddenWebViewStatic(wv);
    }

    private static String normalizeCapturedStreamType(String rawUrl) {
        String low = rawUrl != null ? rawUrl.toLowerCase(Locale.ROOT) : "";
        if (low.contains(".mpd")) return "dash";
        if (low.contains(".mp4") && !low.contains(".m3u8")) return "mp4";
        return "hls";
    }

    private static void seedMissingCookiesStatic(String targetUrl, String cookieHeader) {
        if (cookieHeader == null || cookieHeader.trim().isEmpty()) return;
        try {
            String origin = toOriginHomepage(targetUrl);
            CookieManager cm = CookieManager.getInstance();
            String existingRaw = cm.getCookie(origin);
            LinkedHashSet<String> existingNames = new LinkedHashSet<>();
            if (existingRaw != null && !existingRaw.isEmpty()) {
                for (String seg : existingRaw.split(";")) {
                    String trimmed = seg.trim();
                    int eq = trimmed.indexOf('=');
                    if (eq > 0) {
                        existingNames.add(trimmed.substring(0, eq).trim());
                    }
                }
            }
            boolean isHttps = origin.toLowerCase(Locale.ROOT).startsWith("https://");
            for (String seg : cookieHeader.split(";")) {
                String trimmed = seg.trim();
                int eq = trimmed.indexOf('=');
                if (eq <= 0) continue;
                String name = trimmed.substring(0, eq).trim();
                if (name.isEmpty() || existingNames.contains(name)) continue;
                cm.setCookie(origin, trimmed + "; Path=/" + (isHttps ? "; Secure" : ""));
            }
            cm.flush();
        } catch (Exception ignored) {
            // ignore malformed cookie seed
        }
    }

    private void seedMissingCookies(String targetUrl, String cookieHeader) {
        seedMissingCookiesStatic(targetUrl, cookieHeader);
    }

    static JSONObject probeStreamMetadata(
            String rawUrl,
            String streamType,
            String referer,
            String origin,
            String userAgent,
            String cookie,
            boolean useProxy
    ) {
        JSONObject result = new JSONObject();
        try {
            result.put("probeStatus", "unknown");
        } catch (Exception ignored) {
        }
        if (!isAllowedHttpUrl(rawUrl)) return result;
        String currentUrl = rawUrl;
        HttpURLConnection conn = null;
        InputStream in = null;
        String lowRawProbe = rawUrl.toLowerCase(Locale.ROOT);
        boolean isHls = "hls".equalsIgnoreCase(streamType)
                || lowRawProbe.contains(".m3u8")
                || lowRawProbe.contains("/hls")
                || lowRawProbe.contains("/m3u8/")
                || lowRawProbe.contains("/v/eyj")
                || (lowRawProbe.contains("f4splay.") && lowRawProbe.contains("/u/"))
                || (lowRawProbe.contains("f4scdn.") && lowRawProbe.contains("/u/"))
                || (lowRawProbe.contains("f4jav.") && lowRawProbe.contains("/u/"))
                || Pattern.compile("/u/[a-zA-Z0-9_-]{6,}/\\d+(?:[/?#]|$)").matcher(rawUrl).find()
                || lowRawProbe.contains("type=hls")
                || lowRawProbe.contains("format=hls")
                || lowRawProbe.contains("/playlist.txt")
                || lowRawProbe.contains("/index.txt")
                || lowRawProbe.contains("/master.txt")
                || lowRawProbe.contains("/mono.txt")
                || lowRawProbe.contains("/chunklist.txt");
        boolean isDashHint = "dash".equalsIgnoreCase(streamType)
                || rawUrl.toLowerCase(Locale.ROOT).contains(".mpd");
        try {
            int redirects = 0;
            int headerAttempt = 0;
            while (redirects <= 3) {
                boolean sendRange = (headerAttempt == 0);
                boolean sendReferer = (headerAttempt < 2);
                boolean sendOrigin = (headerAttempt == 0);
                conn = ProxyRouter.openConnection(new URL(currentUrl), useProxy);
                conn.setRequestMethod("GET");
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(2600);
                conn.setReadTimeout(3000);
                conn.setRequestProperty("Accept", "*/*");
                conn.setRequestProperty("Accept-Encoding", "identity");
                if (sendRange) {
                    // Always request 64KB on initial probe so both Content-Range total size AND
                    // MP4/WebM container headers (or manifest start) arrive in a single round-trip.
                    conn.setRequestProperty("Range", (isHls || isDashHint) ? "bytes=0-262143" : "bytes=0-65535");
                }
                if (userAgent != null && !userAgent.isEmpty()) conn.setRequestProperty("User-Agent", userAgent);
                if (sendReferer && referer != null && !referer.isEmpty()) conn.setRequestProperty("Referer", referer);
                if (sendOrigin && origin != null && !origin.isEmpty()) conn.setRequestProperty("Origin", origin);
                if (cookie != null && !cookie.isEmpty()) conn.setRequestProperty("Cookie", cookie);
                int code = conn.getResponseCode();
                if (code == HttpURLConnection.HTTP_MOVED_PERM
                        || code == HttpURLConnection.HTTP_MOVED_TEMP
                        || code == HttpURLConnection.HTTP_SEE_OTHER
                        || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.trim().isEmpty()) break;
                    currentUrl = new URL(new URL(currentUrl), loc.trim()).toString();
                    redirects++;
                    continue;
                }
                if (code < 200 || code >= 400) {
                    boolean looksLikeTrackerEndpoint = isSmartOrCustomAdUrl(currentUrl)
                            || (sSmartBehaviorEnabled && Pattern.compile("(?:\\.(?:php|cgi|aspx?)(?:[?#]|$)|/(?:click|go|redir|redirect|out|pop|popunder|track|tracker|ad|ads|vast|vpaid)(?:[/?#]|$))", Pattern.CASE_INSENSITIVE).matcher(currentUrl).find());
                    boolean retryableCode = (code == 400 || code == 403 || code == 405 || code == 416);
                    if (retryableCode && !looksLikeTrackerEndpoint && headerAttempt < 2) {
                        conn.disconnect();
                        conn = null;
                        headerAttempt++;
                        redirects = 0;
                        currentUrl = rawUrl;
                        continue;
                    }
                    result.put("probeHttpCode", code);
                    String errSnippet = readSmallErrorSnippet(conn);
                    String lowErr = errSnippet.toLowerCase(Locale.ROOT);
                    boolean isXmlDenied = (lowErr.contains("<error") && (lowErr.contains("accessdenied")
                            || lowErr.contains("nosuchkey")
                            || lowErr.contains("nosuchbucket")
                            || lowErr.contains("expiredtoken")
                            || lowErr.contains("signaturedoesnotmatch")
                            || lowErr.contains("invalidaccesskeyid")));
                    if (isXmlDenied) {
                        result.put("deadStream", true);
                        result.put("segmentReachable", false);
                        result.put("probeStatus", "dead_stream");
                        result.put("errorHint", lowErr.contains("expired") ? "签名已过期" : (lowErr.contains("nosuch") ? "资源不存在" : "拒绝访问(403)"));
                    } else if (code == 404 || code == 410 || code == 451) {
                        result.put("deadStream", true);
                        result.put("segmentReachable", false);
                        result.put("probeStatus", "dead_stream");
                        result.put("errorHint", "HTTP " + code);
                    } else if (code == 400 || code == 403) {
                        boolean hasMediaExt = currentUrl.toLowerCase(Locale.ROOT).matches(".*\\.(?:m3u8|mp4|m4v|mov|mkv|webm|mpd)(?:[?#].*)?$");
                        if (looksLikeTrackerEndpoint && !isHls && !hasMediaExt) {
                            result.put("deadStream", true);
                            result.put("adSuspect", true);
                            result.put("segmentReachable", false);
                            result.put("probeStatus", "dead_stream");
                            result.put("errorHint", "拦截追踪/跳转页(" + code + ")");
                        } else {
                            result.put("segmentReachable", false);
                            result.put("errorHint", "HTTP " + code);
                        }
                    }
                    applyReliabilityScoring(result);
                    return result;
                }
                if (headerAttempt == 2) {
                    result.put("preferNoReferer", true);
                }
                result.put("probeHttpCode", code);
                String ct = conn.getHeaderField("Content-Type");
                String lowCt = ct != null ? ct.toLowerCase(Locale.ROOT) : "";
                long totalBytes = -1L;
                String cr = conn.getHeaderField("Content-Range");
                if (cr != null) {
                    java.util.regex.Matcher m = CONTENT_RANGE_TOTAL_PATTERN.matcher(cr);
                    if (m.find()) {
                        try { totalBytes = Long.parseLong(m.group(1)); } catch (Exception ignored) {}
                    }
                }
                if (totalBytes <= 0L) {
                    String cl = conn.getHeaderField("Content-Length");
                    if (cl != null && !cl.trim().isEmpty()) {
                        try {
                            long parsed = Long.parseLong(cl.trim());
                            if (code != HttpURLConnection.HTTP_PARTIAL || parsed > 65536L) {
                                totalBytes = parsed;
                            }
                        } catch (Exception ignored) {}
                    }
                }
                if (totalBytes > 0L) {
                    result.put("contentLengthBytes", totalBytes);
                }

                boolean ctIsHls = lowCt.contains("mpegurl") || lowCt.contains("m3u8") || lowCt.contains("x-mpegurl");
                boolean ctIsDash = lowCt.contains("dash+xml");
                boolean ctIsImage = lowCt.startsWith("image/");
                boolean shouldInspectManifest = isHls || isDashHint || ctIsHls || ctIsDash
                        || lowCt.startsWith("text/plain")
                        || (!lowCt.startsWith("video/") && (totalBytes <= 0L || totalBytes <= 2097152L));

                // Read first chunk (up to 256KB for manifests, 64KB for binary video) in one pass
                int maxRead = shouldInspectManifest ? 262144 : 65536;
                in = new BufferedInputStream(conn.getInputStream());
                ByteArrayOutputStream bos = new ByteArrayOutputStream(shouldInspectManifest ? 16384 : 32768);
                byte[] buf = new byte[8192];
                int n;
                int totalRead = 0;
                while (totalRead < maxRead && (n = in.read(buf, 0, Math.min(buf.length, maxRead - totalRead))) != -1) {
                    bos.write(buf, 0, n);
                    totalRead += n;
                }
                byte[] headBytes = bos.toByteArray();

                if (shouldInspectManifest) {
                    String body = new String(headBytes, StandardCharsets.UTF_8).replace("\uFEFF", "").trim();
                    if (body.startsWith("#EXTM3U")) {
                        result.put("resolvedStreamType", "hls");
                        String playlistText = body;
                        String playlistBase = currentUrl;
                        boolean isMaster = body.contains("#EXT-X-STREAM-INF:");
                        int variantCount = 0;
                        String bestResLabel = "";
                        int bestW = 0;
                        int bestH = 0;
                        long bestBandwidth = 0L;
                        if (isMaster) {
                            result.put("isMaster", true);
                            String[] lines = body.split("\\r?\\n");
                            String bestVariantUrl = "";
                            int bestPixels = -1;
                            for (int li = 0; li < lines.length; li++) {
                                String ln = lines[li].trim();
                                if (ln.startsWith("#EXT-X-STREAM-INF:")) {
                                    variantCount++;
                                    String resRaw = "";
                                    int vw = 0;
                                    int vh = 0;
                                    java.util.regex.Matcher rm = HLS_RESOLUTION_PATTERN.matcher(ln);
                                    if (rm.find()) {
                                        resRaw = rm.group(1);
                                        String[] wh = resRaw.toLowerCase(Locale.ROOT).split("x");
                                        if (wh.length == 2) {
                                            try {
                                                vw = Integer.parseInt(wh[0]);
                                                vh = Integer.parseInt(wh[1]);
                                            } catch (Exception ignored) {}
                                        }
                                    }
                                    long bw = 0L;
                                    java.util.regex.Matcher bm = HLS_BANDWIDTH_PATTERN.matcher(ln);
                                    if (bm.find()) {
                                        try { bw = Long.parseLong(bm.group(1)); } catch (Exception ignored) {}
                                    }
                                    int ni = li + 1;
                                    while (ni < lines.length && (lines[ni].trim().isEmpty() || lines[ni].trim().startsWith("#"))) {
                                        ni++;
                                    }
                                    if (ni < lines.length) {
                                        try {
                                            String subUrl = new URL(new URL(currentUrl), lines[ni].trim()).toString();
                                            int pixels = vw * vh;
                                            boolean better = bestVariantUrl.isEmpty()
                                                    || (pixels > bestPixels)
                                                    || (pixels == bestPixels && bw > bestBandwidth);
                                            if (better) {
                                                bestPixels = pixels;
                                                bestVariantUrl = subUrl;
                                                if (vw > 0 && vh > 0) {
                                                    bestW = vw;
                                                    bestH = vh;
                                                    bestResLabel = resRaw;
                                                }
                                                if (bw > 0L) bestBandwidth = bw;
                                            }
                                        } catch (Exception ignored) {
                                        }
                                    }
                                }
                            }
                            if (variantCount > 0) result.put("variantCount", variantCount);
                            if (bestW > 0 && bestH > 0) {
                                result.put("videoWidth", bestW);
                                result.put("videoHeight", bestH);
                                result.put("resolutionLabel", bestResLabel);
                            }
                            if (bestBandwidth > 0L) result.put("bitrateBps", bestBandwidth);
                            if (!bestVariantUrl.isEmpty()) {
                                HlsProbeFetch subFetch = fetchHlsTextOrHead(bestVariantUrl, referer, origin, userAgent, cookie, useProxy, false);
                                result.put("probeHttpCode", subFetch.statusCode);
                                if (subFetch.statusCode >= 200 && subFetch.statusCode < 300 && subFetch.text.startsWith("#EXTM3U")) {
                                    playlistText = subFetch.text;
                                    playlistBase = subFetch.finalUrl;
                                    if (subFetch.usedNoReferer) result.put("preferNoReferer", true);
                                } else if (subFetch.statusCode == 404 || subFetch.statusCode == 410) {
                                    result.put("segmentReachable", false);
                                    result.put("deadStream", true);
                                    result.put("probeStatus", "dead_stream");
                                    applyReliabilityScoring(result);
                                    return result;
                                } else {
                                    result.put("segmentReachable", false);
                                    result.put("probeStatus", "unknown");
                                    applyReliabilityScoring(result);
                                    return result;
                                }
                            }
                        }

                        boolean encrypted = playlistText.toUpperCase(Locale.ROOT).contains("#EXT-X-KEY")
                                && !playlistText.toUpperCase(Locale.ROOT).contains("METHOD=NONE");
                        if (encrypted) result.put("encrypted", true);
                        boolean hasEndList = playlistText.contains("#EXT-X-ENDLIST");
                        double sumSec = 0.0;
                        java.util.regex.Matcher em = EXTINF_DURATION_PATTERN.matcher(playlistText);
                        while (em.find()) {
                            try { sumSec += Double.parseDouble(em.group(1)); } catch (Exception ignored) {}
                        }
                        String[] pLines = playlistText.split("\\r?\\n");
                        int segCount = 0;
                        String firstSegUrl = "";
                        for (String pl : pLines) {
                            String tr = pl.trim();
                            if (tr.isEmpty() || tr.startsWith("#")) continue;
                            segCount++;
                            if (firstSegUrl.isEmpty()) {
                                try {
                                    firstSegUrl = new URL(new URL(playlistBase), tr).toString();
                                } catch (Exception ignored) {
                                }
                            }
                        }
                        result.put("segmentCount", segCount);
                        if (sumSec > 0.0) {
                            result.put("durationSec", Math.round(sumSec * 10.0) / 10.0);
                        }

                        // If resolution is still missing and playlist declares an fMP4 init segment (#EXT-X-MAP),
                        // inspect that tiny init box to extract exact videoWidth x videoHeight.
                        if (bestW <= 0 || bestH <= 0) {
                            java.util.regex.Matcher mapM = HLS_MAP_URI_PATTERN.matcher(playlistText);
                            if (mapM.find()) {
                                try {
                                    String mapUrl = new URL(new URL(playlistBase), mapM.group(1).trim()).toString();
                                    String mapRef = (referer == null || referer.isEmpty()) ? playlistBase : referer;
                                    byte[] mapBytes = fetchRangeBytes(mapUrl, mapRef, origin, userAgent, cookie, useProxy, "bytes=0-32767", 32768);
                                    if (mapBytes != null && mapBytes.length >= 24) {
                                        ContainerMeta cm = parseMp4ContainerMetadata(mapBytes);
                                        if (cm.width > 0 && cm.height > 0) {
                                            bestW = cm.width;
                                            bestH = cm.height;
                                            bestResLabel = bestW + "x" + bestH;
                                            result.put("videoWidth", bestW);
                                            result.put("videoHeight", bestH);
                                            result.put("resolutionLabel", bestResLabel);
                                        }
                                    }
                                } catch (Exception ignored) {}
                            }
                        }

                        // Fallback resolution hint from playlist URL when manifest has no RESOLUTION attribute
                        if (bestW <= 0 || bestH <= 0) {
                            String resHint = inferResolutionHintFromUrl(playlistBase);
                            if (!resHint.isEmpty()) {
                                result.put("resolutionLabel", resHint);
                                int hintH = parseHeightFromLabel(resHint);
                                if (hintH > 0) result.put("videoHeight", hintH);
                            }
                        }

                        double tinySecLimit = sTinyAdDurationSec;
                        double realSecLimit = sRealFeatureDurationSec;
                        if (tinySecLimit > 0.0 && sumSec > 0.0 && sumSec < tinySecLimit && hasEndList) {
                            result.put("probeStatus", "tiny_ad_clip");
                            result.put("adSuspect", true);
                            applyReliabilityScoring(result);
                            return result;
                        }
                        if (sumSec > 0.0 && sumSec < realSecLimit && hasEndList) {
                            result.put("probeStatus", "short_clip");
                            applyReliabilityScoring(result);
                            return result;
                        }

                        boolean firstSegOk = false;
                        int firstSegCode = 0;
                        long firstSegBytes = 0L;
                        if (!firstSegUrl.isEmpty()) {
                            String segRef = (referer == null || referer.isEmpty()) ? playlistBase : referer;
                            HlsProbeFetch segFetch = fetchHlsTextOrHead(firstSegUrl, segRef, origin, userAgent, cookie, useProxy, true);
                            firstSegCode = segFetch.statusCode;
                            firstSegBytes = segFetch.contentTotalBytes;
                            result.put("segmentHttpCode", firstSegCode);
                            firstSegOk = segFetch.segmentOk;
                            if (firstSegOk && segFetch.usedNoReferer) {
                                result.put("preferNoReferer", true);
                            }
                        }
                        result.put("segmentReachable", firstSegOk);

                        // Estimate total HLS stream size from BANDWIDTH * duration or firstSegmentSize * segCount
                        long estBytes = 0L;
                        if (bestBandwidth > 0L && sumSec > 0.0) {
                            estBytes = Math.round((bestBandwidth / 8.0) * sumSec);
                        } else if (firstSegBytes > 0L && segCount > 0) {
                            estBytes = firstSegBytes * segCount;
                            if (sumSec > 0.0 && bestBandwidth <= 0L) {
                                bestBandwidth = Math.round((estBytes * 8.0) / sumSec);
                                result.put("bitrateBps", bestBandwidth);
                            }
                        }
                        if (estBytes > 0L) {
                            // Overwrite small playlist byte count with estimated full media payload size
                            result.put("contentLengthBytes", estBytes);
                            result.put("isEstimatedSize", true);
                        } else {
                            // Don't leave tiny 12KB m3u8 playlist size masquerading as contentLengthBytes
                            result.remove("contentLengthBytes");
                        }

                        boolean looksLongEnough = sumSec >= realSecLimit
                                || (totalRead >= 200000 && sumSec >= 20.0)
                                || (totalRead >= 60000 && !hasEndList)
                                || (!hasEndList && segCount >= 3);
                        boolean tinyBannerDim = (bestW > 0 && bestH > 0 && Math.max(bestW, bestH) < 280 && sumSec > 0.0 && sumSec < realSecLimit);
                        if (tinyBannerDim) {
                            result.put("probeStatus", "tiny_ad_clip");
                            result.put("adSuspect", true);
                        } else if (firstSegOk && (looksLongEnough || isMaster || segCount >= 3)) {
                            result.put("probeStatus", "verified_real");
                        } else if (encrypted && segCount >= 2 && (looksLongEnough || isMaster)) {
                            result.put("probeStatus", "verified_real");
                        } else if (firstSegCode == 404 || firstSegCode == 410 || segCount == 0) {
                            result.put("deadStream", true);
                            result.put("probeStatus", "dead_stream");
                        } else if (firstSegOk && segCount > 0) {
                            result.put("probeStatus", "verified_real");
                        } else {
                            result.put("probeStatus", "unknown");
                        }
                        applyReliabilityScoring(result);
                        return result;
                    }
                    if (body.contains("<MPD")) {
                        result.put("resolvedStreamType", "dash");
                        double dashDur = 0.0;
                        java.util.regex.Matcher dm = DASH_DURATION_PATTERN.matcher(body);
                        if (dm.find()) {
                            dashDur = parseIso8601DurationSec(dm.group(1));
                        }
                        if (dashDur > 0.0) {
                            result.put("durationSec", Math.round(dashDur * 10.0) / 10.0);
                        }
                        int maxW = 0;
                        int maxH = 0;
                        java.util.regex.Matcher wm = DASH_WIDTH_PATTERN.matcher(body);
                        while (wm.find()) {
                            try { maxW = Math.max(maxW, Integer.parseInt(wm.group(1))); } catch (Exception ignored) {}
                        }
                        java.util.regex.Matcher hm = DASH_HEIGHT_PATTERN.matcher(body);
                        while (hm.find()) {
                            try { maxH = Math.max(maxH, Integer.parseInt(hm.group(1))); } catch (Exception ignored) {}
                        }
                        if (maxW > 0 && maxH > 0) {
                            result.put("videoWidth", maxW);
                            result.put("videoHeight", maxH);
                            result.put("resolutionLabel", maxW + "x" + maxH);
                        }
                        long maxBw = 0L;
                        java.util.regex.Matcher bm = DASH_BANDWIDTH_PATTERN.matcher(body);
                        while (bm.find()) {
                            try { maxBw = Math.max(maxBw, Long.parseLong(bm.group(1))); } catch (Exception ignored) {}
                        }
                        if (maxBw > 0L) {
                            result.put("bitrateBps", maxBw);
                            if (dashDur > 0.0) {
                                result.put("contentLengthBytes", Math.round((maxBw / 8.0) * dashDur));
                                result.put("isEstimatedSize", true);
                            } else {
                                result.remove("contentLengthBytes");
                            }
                        } else {
                            result.remove("contentLengthBytes");
                        }
                        double tinySecLimit = sTinyAdDurationSec;
                        double realSecLimit = sRealFeatureDurationSec;
                        if (tinySecLimit > 0.0 && dashDur > 0.0 && dashDur < tinySecLimit) {
                            result.put("probeStatus", "tiny_ad_clip");
                            result.put("adSuspect", true);
                        } else if (dashDur > 0.0 && dashDur < realSecLimit) {
                            result.put("probeStatus", "short_clip");
                        } else {
                            result.put("segmentReachable", true);
                            result.put("probeStatus", "verified_real");
                        }
                        applyReliabilityScoring(result);
                        return result;
                    }
                    // S3/R2 XML AccessDenied / error document returned with HTTP 200
                    if ((lowCt.contains("xml") || body.startsWith("<?xml") || body.startsWith("<Error"))
                            && body.toLowerCase(Locale.ROOT).contains("<error")
                            && !body.contains("<MPD")) {
                        result.put("deadStream", true);
                        result.put("segmentReachable", false);
                        result.put("probeStatus", "dead_stream");
                        String lowBody = body.toLowerCase(Locale.ROOT);
                        result.put("errorHint", lowBody.contains("accessdenied") ? "拒绝访问" : "XML错误");
                        applyReliabilityScoring(result);
                        return result;
                    }
                    // Image responses that are NOT disguised #EXTM3U / <MPD manifests are banners/trackers
                    if (!isHls && ctIsImage) {
                        result.put("probeStatus", "tiny_ad_clip");
                        result.put("adSuspect", true);
                        applyReliabilityScoring(result);
                        return result;
                    }
                    // If Java HttpURLConnection received HTML/JSON (often anti-hotlink or CF challenge),
                    // do NOT blacklist real media streams; only discard non-media .php/tracker redirectors.
                    if (lowCt.startsWith("text/html") || lowCt.startsWith("application/json")) {
                        boolean looksTrackerHtml = isSmartOrCustomAdUrl(currentUrl)
                                || (sSmartBehaviorEnabled && Pattern.compile("(?:\\.(?:php|cgi|aspx?)(?:[?#]|$)|/(?:click|go|redir|redirect|out|pop|popunder|track|tracker|ad|ads|vast|vpaid)(?:[/?#]|$))", Pattern.CASE_INSENSITIVE).matcher(currentUrl).find());
                        boolean hasMediaExt = currentUrl.toLowerCase(Locale.ROOT).matches(".*\\.(?:m3u8|mp4|m4v|mov|mkv|webm|mpd)(?:[?#].*)?$");
                        if (looksTrackerHtml && !isHls && !hasMediaExt) {
                            result.put("deadStream", true);
                            result.put("adSuspect", true);
                            result.put("segmentReachable", false);
                            result.put("probeStatus", "dead_stream");
                            result.put("errorHint", "非媒体跳转页");
                        }
                        applyReliabilityScoring(result);
                        return result;
                    }
                    if (isHls || isDashHint || ctIsHls || ctIsDash) {
                        applyReliabilityScoring(result);
                        return result;
                    }
                } else if (!isHls && ctIsImage) {
                    result.put("probeStatus", "tiny_ad_clip");
                    result.put("adSuspect", true);
                    applyReliabilityScoring(result);
                    return result;
                }

                // Resolve confirmed video Content-Type so extensionless streams aren't mislabelled
                if (lowCt.startsWith("video/")) {
                    result.put("resolvedStreamType", lowCt.contains("webm") ? "webm" : "mp4");
                }
                // Only classify non-manifest binary/video responses by container + duration + resolution + byte size
                if (lowCt.startsWith("text/html") || lowCt.startsWith("application/json")) {
                    boolean looksTrackerHtml = isSmartOrCustomAdUrl(currentUrl)
                            || (sSmartBehaviorEnabled && Pattern.compile("(?:\\.(?:php|cgi|aspx?)(?:[?#]|$)|/(?:click|go|redir|redirect|out|pop|popunder|track|tracker|ad|ads|vast|vpaid)(?:[/?#]|$))", Pattern.CASE_INSENSITIVE).matcher(currentUrl).find());
                    boolean hasMediaExt = currentUrl.toLowerCase(Locale.ROOT).matches(".*\\.(?:m3u8|mp4|m4v|mov|mkv|webm|mpd)(?:[?#].*)?$");
                    if (looksTrackerHtml && !isHls && !hasMediaExt) {
                        result.put("deadStream", true);
                        result.put("adSuspect", true);
                        result.put("segmentReachable", false);
                        result.put("probeStatus", "dead_stream");
                        result.put("errorHint", "非媒体跳转页");
                    }
                    applyReliabilityScoring(result);
                    return result;
                }

                // Multi-dimensional binary container probing (MP4/MOV/M4V ISO BMFF boxes + WebM/MKV EBML)
                ContainerMeta cMeta = parseMp4ContainerMetadata(headBytes);
                if (!cMeta.validMediaHeader) {
                    ContainerMeta ebmlMeta = parseEbmlContainerMetadata(headBytes);
                    if (ebmlMeta.validMediaHeader) {
                        cMeta = ebmlMeta;
                    }
                }
                // If MP4 has moov box at the end of the file (non-fast-start), fetch a single 128KB tail range
                if (cMeta.validMediaHeader
                        && "mp4".equals(cMeta.detectedContainer)
                        && (cMeta.durationSec <= 0.0 || cMeta.width <= 0)
                        && totalBytes > 65536L) {
                    long tailStart = Math.max(0L, totalBytes - 131072L);
                    String tailRange = "bytes=" + tailStart + "-" + (totalBytes - 1L);
                    String effRef = (headerAttempt < 2 && referer != null) ? referer : "";
                    String effOri = (headerAttempt == 0 && origin != null) ? origin : "";
                    byte[] tailBytes = fetchRangeBytes(currentUrl, effRef, effOri, userAgent, cookie, useProxy, tailRange, 131072);
                    if (tailBytes != null && tailBytes.length >= 24) {
                        ContainerMeta tailMeta = parseMp4ContainerMetadata(tailBytes);
                        if (cMeta.durationSec <= 0.0 && tailMeta.durationSec > 0.0) {
                            cMeta.durationSec = tailMeta.durationSec;
                        }
                        if ((cMeta.width <= 0 || cMeta.height <= 0) && tailMeta.width > 0 && tailMeta.height > 0) {
                            cMeta.width = tailMeta.width;
                            cMeta.height = tailMeta.height;
                        }
                    }
                }

                // Check if head bytes are actually HTML/XML/JSON disguised as a binary video URL
                if (!cMeta.validMediaHeader && headBytes.length >= 16) {
                    String headProbe = new String(headBytes, 0, Math.min(headBytes.length, 96), StandardCharsets.UTF_8).trim().toLowerCase(Locale.ROOT);
                    if (headProbe.startsWith("<!doctype") || headProbe.startsWith("<html")
                            || (headProbe.startsWith("<?xml") && headProbe.contains("<error"))
                            || headProbe.startsWith("<error")) {
                        result.put("deadStream", true);
                        result.put("segmentReachable", false);
                        result.put("probeStatus", "dead_stream");
                        result.put("errorHint", headProbe.contains("accessdenied") ? "拒绝访问" : "返回非视频内容");
                        applyReliabilityScoring(result);
                        return result;
                    }
                }

                if (cMeta.validMediaHeader && !cMeta.detectedContainer.isEmpty()) {
                    result.put("resolvedStreamType", cMeta.detectedContainer);
                }
                if (cMeta.width > 0 && cMeta.height > 0) {
                    result.put("videoWidth", cMeta.width);
                    result.put("videoHeight", cMeta.height);
                    result.put("resolutionLabel", cMeta.width + "x" + cMeta.height);
                } else {
                    String resHint = inferResolutionHintFromUrl(currentUrl);
                    if (!resHint.isEmpty()) {
                        result.put("resolutionLabel", resHint);
                        int hintH = parseHeightFromLabel(resHint);
                        if (hintH > 0) result.put("videoHeight", hintH);
                    }
                }
                double parsedDur = cMeta.durationSec;
                if (parsedDur > 0.0) {
                    result.put("durationSec", Math.round(parsedDur * 10.0) / 10.0);
                    if (totalBytes > 0L) {
                        result.put("bitrateBps", Math.round((totalBytes * 8.0) / parsedDur));
                    }
                }

                long tinyBytesLimit = sTinyAdMp4MaxBytes;
                long realBytesLimit = sRealFeatureMp4MinBytes;
                double tinySecLimit = sTinyAdDurationSec;
                double realSecLimit = sRealFeatureDurationSec;
                boolean tinyBannerDim = cMeta.width > 0 && cMeta.height > 0
                        && Math.max(cMeta.width, cMeta.height) < 280
                        && (parsedDur <= 0.0 || parsedDur < realSecLimit);

                // Cross-dimensional verdict: exact duration overrides raw size to catch high-bitrate 15s 1080p ads
                // AND rescue compressed long-duration full movies!
                if (tinySecLimit > 0.0 && parsedDur > 0.0 && parsedDur < tinySecLimit) {
                    result.put("probeStatus", "tiny_ad_clip");
                    result.put("adSuspect", true);
                } else if (tinyBannerDim) {
                    result.put("probeStatus", "tiny_ad_clip");
                    result.put("adSuspect", true);
                } else if (parsedDur >= realSecLimit) {
                    result.put("segmentReachable", true);
                    result.put("probeStatus", "verified_real");
                } else if (parsedDur > 0.0 && parsedDur < realSecLimit) {
                    result.put("probeStatus", "short_clip");
                } else if (totalBytes >= realBytesLimit) {
                    result.put("segmentReachable", true);
                    result.put("probeStatus", "verified_real");
                } else if (tinyBytesLimit > 0L && totalBytes > 0L && totalBytes < tinyBytesLimit) {
                    result.put("probeStatus", "tiny_ad_clip");
                    result.put("adSuspect", true);
                } else if (totalBytes > 0L && totalBytes < realBytesLimit && totalBytes >= tinyBytesLimit) {
                    result.put("probeStatus", "short_clip");
                }
                applyReliabilityScoring(result);
                return result;
            }
        } catch (Exception ignored) {
            // Keep probeStatus = "unknown" so anti-hotlink streams are never discarded
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            if (conn != null) {
                try { conn.disconnect(); } catch (Exception ignored) {}
            }
        }
        applyReliabilityScoring(result);
        return result;
    }

    private static final class ContainerMeta {
        int width = 0;
        int height = 0;
        double durationSec = 0.0;
        boolean validMediaHeader = false;
        String detectedContainer = "";
    }

    private static int readBeInt(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24)
                | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8)
                | (b[off + 3] & 0xFF);
    }

    private static long readBeUInt(byte[] b, int off) {
        return readBeInt(b, off) & 0xFFFFFFFFL;
    }

    private static long readBeLong(byte[] b, int off) {
        return ((readBeUInt(b, off) << 32) | readBeUInt(b, off + 4));
    }

    private static boolean boxTypeEquals(byte[] b, int off, String fourCc) {
        if (off < 0 || off + 4 > b.length || fourCc.length() != 4) return false;
        return b[off] == (byte) fourCc.charAt(0)
                && b[off + 1] == (byte) fourCc.charAt(1)
                && b[off + 2] == (byte) fourCc.charAt(2)
                && b[off + 3] == (byte) fourCc.charAt(3);
    }

    /**
     * Pure-Java lightweight ISO BMFF (MP4/M4V/MOV/fMP4) container parser.
     * Extracts exact duration (mvhd) and video resolution (trak->tkhd) from a 64-128KB slice.
     */
    private static ContainerMeta parseMp4ContainerMetadata(byte[] data) {
        ContainerMeta meta = new ContainerMeta();
        if (data == null || data.length < 12) return meta;
        int pos = 0;
        int moovStart = -1;
        int moovEnd = -1;
        while (pos + 8 <= data.length) {
            long size = readBeUInt(data, pos);
            int headerLen = 8;
            if (size == 1L) {
                if (pos + 16 > data.length) break;
                size = readBeLong(data, pos + 8);
                headerLen = 16;
            } else if (size == 0L) {
                size = data.length - pos;
            }
            if (size < headerLen) break;
            if (boxTypeEquals(data, pos + 4, "ftyp")
                    || boxTypeEquals(data, pos + 4, "styp")
                    || boxTypeEquals(data, pos + 4, "moof")
                    || boxTypeEquals(data, pos + 4, "mdat")
                    || boxTypeEquals(data, pos + 4, "free")
                    || boxTypeEquals(data, pos + 4, "wide")) {
                meta.validMediaHeader = true;
                meta.detectedContainer = "mp4";
            }
            if (boxTypeEquals(data, pos + 4, "moov")) {
                meta.validMediaHeader = true;
                meta.detectedContainer = "mp4";
                moovStart = pos + headerLen;
                moovEnd = (int) Math.min(data.length, pos + size);
                break;
            }
            if (pos + size > data.length) break;
            pos += (int) size;
        }
        // Tail buffer may start mid-mdat: scan for valid 'moov' atom signature directly
        if (moovStart < 0) {
            for (int i = 4; i + 12 <= data.length; i++) {
                if (boxTypeEquals(data, i, "moov")) {
                    long candidateSize = readBeUInt(data, i - 4);
                    if (candidateSize >= 32L && candidateSize <= 64L * 1024L * 1024L) {
                        meta.validMediaHeader = true;
                        meta.detectedContainer = "mp4";
                        moovStart = i + 4;
                        moovEnd = (int) Math.min(data.length, (i - 4L) + candidateSize);
                        break;
                    }
                }
            }
        }
        if (moovStart >= 0 && moovEnd > moovStart) {
            parseMp4ContainerChildren(data, moovStart, moovEnd, meta, 0);
        }
        return meta;
    }

    private static void parseMp4ContainerChildren(byte[] data, int start, int end, ContainerMeta meta, int depth) {
        if (depth > 3) return;
        int pos = start;
        while (pos + 8 <= end) {
            long size = readBeUInt(data, pos);
            int headerLen = 8;
            if (size == 1L) {
                if (pos + 16 > end) break;
                size = readBeLong(data, pos + 8);
                headerLen = 16;
            } else if (size == 0L) {
                size = end - pos;
            }
            if (size < headerLen) break;
            int childStart = pos + headerLen;
            int childEnd = (int) Math.min(end, pos + size);
            if (boxTypeEquals(data, pos + 4, "mvhd") && childStart + 24 <= childEnd) {
                int version = data[childStart] & 0xFF;
                if (version == 0 && childStart + 20 <= childEnd) {
                    long timescale = readBeUInt(data, childStart + 12);
                    long duration = readBeUInt(data, childStart + 16);
                    if (timescale > 0L && duration > 0L && duration != 0xFFFFFFFFL) {
                        double sec = (double) duration / (double) timescale;
                        if (sec > 0.1 && sec < 86400.0) {
                            meta.durationSec = sec;
                        }
                    }
                } else if (version == 1 && childStart + 32 <= childEnd) {
                    long timescale = readBeUInt(data, childStart + 20);
                    long duration = readBeLong(data, childStart + 24);
                    if (timescale > 0L && duration > 0L) {
                        double sec = (double) duration / (double) timescale;
                        if (sec > 0.1 && sec < 86400.0) {
                            meta.durationSec = sec;
                        }
                    }
                }
            } else if (boxTypeEquals(data, pos + 4, "tkhd") && childStart + 84 <= childEnd) {
                int version = data[childStart] & 0xFF;
                int whOffset = (version == 1) ? (childStart + 88) : (childStart + 76);
                if (whOffset + 8 <= childEnd) {
                    int w = (int) (readBeUInt(data, whOffset) >>> 16);
                    int h = (int) (readBeUInt(data, whOffset + 4) >>> 16);
                    if (w >= 64 && w <= 7680 && h >= 64 && h <= 4320) {
                        if ((long) w * h > (long) meta.width * meta.height) {
                            meta.width = w;
                            meta.height = h;
                        }
                    }
                }
            } else if (boxTypeEquals(data, pos + 4, "trak")) {
                parseMp4ContainerChildren(data, childStart, childEnd, meta, depth + 1);
            }
            if (pos + size > end) break;
            pos += (int) size;
        }
    }

    /**
     * Lightweight WebM/MKV EBML header scanner (magic 0x1A45DFA3) for duration & resolution.
     */
    private static ContainerMeta parseEbmlContainerMetadata(byte[] data) {
        ContainerMeta meta = new ContainerMeta();
        if (data == null || data.length < 32) return meta;
        if ((data[0] & 0xFF) != 0x1A || (data[1] & 0xFF) != 0x45
                || (data[2] & 0xFF) != 0xDF || (data[3] & 0xFF) != 0xA3) {
            return meta;
        }
        meta.validMediaHeader = true;
        meta.detectedContainer = "webm";
        long timecodeScale = 1000000L;
        double rawDuration = 0.0;
        int limit = Math.min(data.length, 32768);
        for (int i = 4; i + 6 < limit; i++) {
            int b0 = data[i] & 0xFF;
            int b1 = data[i + 1] & 0xFF;
            int b2 = data[i + 2] & 0xFF;
            // TimecodeScale (0x2AD7B1)
            if (b0 == 0x2A && b1 == 0xD7 && b2 == 0xB1 && i + 4 < limit) {
                int sz = (data[i + 3] & 0x7F);
                if (sz >= 1 && sz <= 4 && i + 4 + sz <= limit) {
                    long v = 0L;
                    for (int k = 0; k < sz; k++) v = (v << 8) | (data[i + 4 + k] & 0xFF);
                    if (v >= 1000L && v <= 1000000000L) timecodeScale = v;
                }
            }
            // Duration (0x4489)
            if (b0 == 0x44 && b1 == 0x89 && i + 3 < limit) {
                int sz = (data[i + 2] & 0x7F);
                if (sz == 4 && i + 7 <= limit) {
                    float f = Float.intBitsToFloat(readBeInt(data, i + 3));
                    if (!Float.isNaN(f) && !Float.isInfinite(f) && f > 0f) rawDuration = f;
                } else if (sz == 8 && i + 11 <= limit) {
                    double d = Double.longBitsToDouble(readBeLong(data, i + 3));
                    if (!Double.isNaN(d) && !Double.isInfinite(d) && d > 0.0) rawDuration = d;
                }
            }
            // PixelWidth (0xB0) followed closely by PixelHeight (0xBA)
            if (b0 == 0xB0 && i + 8 < limit) {
                int wsz = (data[i + 1] & 0x7F);
                if (wsz >= 1 && wsz <= 2 && i + 2 + wsz + 2 < limit) {
                    int w = 0;
                    for (int k = 0; k < wsz; k++) w = (w << 8) | (data[i + 2 + k] & 0xFF);
                    int next = i + 2 + wsz;
                    if ((data[next] & 0xFF) == 0xBA) {
                        int hsz = (data[next + 1] & 0x7F);
                        if (hsz >= 1 && hsz <= 2 && next + 2 + hsz <= limit) {
                            int h = 0;
                            for (int k = 0; k < hsz; k++) h = (h << 8) | (data[next + 2 + k] & 0xFF);
                            if (w >= 64 && w <= 7680 && h >= 64 && h <= 4320) {
                                meta.width = w;
                                meta.height = h;
                            }
                        }
                    }
                }
            }
        }
        if (rawDuration > 0.0) {
            double sec = (rawDuration * timecodeScale) / 1_000_000_000.0;
            if (sec > 0.1 && sec < 86400.0) {
                meta.durationSec = sec;
            }
        }
        return meta;
    }

    private static byte[] fetchRangeBytes(
            String rawUrl,
            String referer,
            String origin,
            String userAgent,
            String cookie,
            boolean useProxy,
            String rangeHeader,
            int maxBytes
    ) {
        HttpURLConnection c = null;
        InputStream ins = null;
        try {
            c = ProxyRouter.openConnection(new URL(rawUrl), useProxy);
            c.setRequestMethod("GET");
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(2200);
            c.setReadTimeout(2600);
            c.setRequestProperty("Accept", "*/*");
            c.setRequestProperty("Accept-Encoding", "identity");
            if (rangeHeader != null && !rangeHeader.isEmpty()) c.setRequestProperty("Range", rangeHeader);
            if (userAgent != null && !userAgent.isEmpty()) c.setRequestProperty("User-Agent", userAgent);
            if (referer != null && !referer.isEmpty()) c.setRequestProperty("Referer", referer);
            if (origin != null && !origin.isEmpty()) c.setRequestProperty("Origin", origin);
            if (cookie != null && !cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
            int code = c.getResponseCode();
            if (code >= 200 && code < 300) {
                ins = new BufferedInputStream(c.getInputStream());
                ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.min(maxBytes, 32768));
                byte[] buf = new byte[8192];
                int total = 0;
                int n;
                while (total < maxBytes && (n = ins.read(buf, 0, Math.min(buf.length, maxBytes - total))) != -1) {
                    bos.write(buf, 0, n);
                    total += n;
                }
                return bos.toByteArray();
            }
        } catch (Exception ignored) {
        } finally {
            try { if (ins != null) ins.close(); } catch (Exception ignored) {}
            if (c != null) {
                try { c.disconnect(); } catch (Exception ignored) {}
            }
        }
        return null;
    }

    private static double parseIso8601DurationSec(String iso) {
        if (iso == null || iso.trim().isEmpty()) return 0.0;
        java.util.regex.Matcher m = Pattern.compile("PT(?:(\\d+(?:\\.\\d+)?)H)?(?:(\\d+(?:\\.\\d+)?)M)?(?:(\\d+(?:\\.\\d+)?)S)?", Pattern.CASE_INSENSITIVE).matcher(iso.trim());
        if (!m.find()) return 0.0;
        double sec = 0.0;
        try {
            if (m.group(1) != null) sec += Double.parseDouble(m.group(1)) * 3600.0;
            if (m.group(2) != null) sec += Double.parseDouble(m.group(2)) * 60.0;
            if (m.group(3) != null) sec += Double.parseDouble(m.group(3));
        } catch (Exception ignored) {}
        return sec;
    }

    private static String inferResolutionHintFromUrl(String url) {
        if (url == null || url.isEmpty()) return "";
        java.util.regex.Matcher m = URL_RES_HINT_PATTERN.matcher(url);
        if (m.find()) {
            return m.group(1) + "p";
        }
        return "";
    }

    private static int parseHeightFromLabel(String label) {
        if (label == null || label.isEmpty()) return 0;
        String low = label.trim().toLowerCase(Locale.ROOT);
        if (low.contains("x")) {
            String[] parts = low.split("x");
            if (parts.length == 2) {
                try { return Integer.parseInt(parts[1].replaceAll("[^0-9]", "")); } catch (Exception ignored) {}
            }
        }
        try {
            int val = Integer.parseInt(low.replaceAll("[^0-9]", ""));
            if (val >= 144 && val <= 4320) return val;
        } catch (Exception ignored) {}
        return 0;
    }

    static String formatResolutionTag(JSONObject item) {
        if (item == null) return "";
        int h = item.optInt("videoHeight", 0);
        int w = item.optInt("videoWidth", 0);
        String raw = item.optString("resolutionLabel", "").trim();
        int shortSide = (w > 0 && h > 0) ? Math.min(w, h) : h;
        if (shortSide <= 0 && !raw.isEmpty()) {
            shortSide = parseHeightFromLabel(raw);
        }
        if (shortSide >= 2100) return "4K";
        if (shortSide >= 1400) return "2K";
        if (shortSide >= 1000) return "1080p";
        if (shortSide >= 700) return "720p";
        if (shortSide >= 520) return "540p";
        if (shortSide >= 460) return "480p";
        if (shortSide >= 340) return "360p";
        if (shortSide >= 200) return shortSide + "p";
        return raw;
    }

    /**
     * Multi-dimensional reliability score (0-100) combining Duration, Resolution, File/Estimated Size,
     * and Reachability/Container validation so real feature videos cleanly outrank ads and short clips.
     */
    private static void applyReliabilityScoring(JSONObject result) {
        if (result == null) return;
        try {
            String ps = result.optString("probeStatus", "unknown");
            boolean isDead = result.optBoolean("deadStream", false) || "dead_stream".equals(ps);
            boolean isAd = result.optBoolean("adSuspect", false) || "tiny_ad_clip".equals(ps);
            double dur = result.optDouble("durationSec", 0.0);
            long bytes = result.optLong("contentLengthBytes", 0L);
            int w = result.optInt("videoWidth", 0);
            int h = result.optInt("videoHeight", 0);
            if (h <= 0) h = parseHeightFromLabel(result.optString("resolutionLabel", ""));
            boolean reachable = result.optBoolean("segmentReachable", false);
            boolean isMaster = result.optBoolean("isMaster", false);

            int dims = 0;
            if (dur > 0.0) dims++;
            if (h > 0 || !result.optString("resolutionLabel", "").isEmpty()) dims++;
            if (bytes > 0L) dims++;
            if (reachable) dims++;
            result.put("probeDimensions", dims);

            if (isDead) {
                result.put("reliabilityScore", 0);
                return;
            }
            if (isAd) {
                result.put("reliabilityScore", 5);
                return;
            }

            int score = 20;
            // Dimension 1: Duration (up to +40)
            if (dur >= 1200.0) {
                score += 40;
            } else if (dur >= 300.0) {
                score += 34;
            } else if (dur >= sRealFeatureDurationSec) {
                score += 28;
            } else if (dur > 0.0 && dur < sRealFeatureDurationSec) {
                score -= 10;
            }
            // Dimension 2: File / Estimated Size (up to +20)
            if (bytes >= 200L * 1024L * 1024L) {
                score += 20;
            } else if (bytes >= 60L * 1024L * 1024L) {
                score += 16;
            } else if (bytes >= sRealFeatureMp4MinBytes) {
                score += 12;
            }
            // Dimension 3: Resolution (up to +12)
            int resShort = (w > 0 && h > 0) ? Math.min(w, h) : h;
            if (resShort >= 1000) {
                score += 12;
            } else if (resShort >= 700) {
                score += 9;
            } else if (resShort >= 360) {
                score += 6;
            } else if (resShort > 0 && resShort < 240) {
                score -= 15;
            }
            // Dimension 4: Reachability & Master Adaptive Manifest (up to +12)
            if (reachable) score += 10;
            if (isMaster) score += 4;
            if ("verified_real".equals(ps) && score < 70) {
                score = 70;
            }
            result.put("reliabilityScore", Math.max(0, Math.min(100, score)));
        } catch (Exception ignored) {
        }
    }

    private static String readSmallErrorSnippet(HttpURLConnection conn) {
        if (conn == null) return "";
        InputStream err = null;
        try {
            err = conn.getErrorStream();
            if (err == null) return "";
            ByteArrayOutputStream bos = new ByteArrayOutputStream(1024);
            byte[] buf = new byte[1024];
            int total = 0;
            int n;
            while (total < 4096 && (n = err.read(buf, 0, Math.min(buf.length, 4096 - total))) != -1) {
                bos.write(buf, 0, n);
                total += n;
            }
            return bos.toString("UTF-8");
        } catch (Exception ignored) {
            return "";
        } finally {
            try { if (err != null) err.close(); } catch (Exception ignored) {}
        }
    }

    private static final class HlsProbeFetch {
        int statusCode = 0;
        String finalUrl = "";
        String text = "";
        boolean segmentOk = false;
        boolean usedNoReferer = false;
        long contentTotalBytes = 0L;
    }

    private static HlsProbeFetch fetchHlsTextOrHead(
            String rawUrl,
            String referer,
            String origin,
            String userAgent,
            String cookie,
            boolean useProxy,
            boolean isSegment
    ) {
        HlsProbeFetch out = new HlsProbeFetch();
        out.finalUrl = rawUrl;
        String[][] headerAttempts = new String[][]{
                new String[]{referer != null ? referer : "", origin != null ? origin : "", isSegment ? "bytes=0-32767" : "bytes=0-262143"},
                new String[]{"", "", isSegment ? "bytes=0-32767" : ""}
        };
        for (int a = 0; a < headerAttempts.length; a++) {
            String tryRef = headerAttempts[a][0];
            String tryOri = headerAttempts[a][1];
            String tryRange = headerAttempts[a][2];
            if (a == 1 && (referer == null || referer.isEmpty()) && (origin == null || origin.isEmpty()) && !isSegment) {
                break;
            }
            HttpURLConnection c = null;
            InputStream ins = null;
            try {
                c = ProxyRouter.openConnection(new URL(rawUrl), useProxy);
                c.setRequestMethod("GET");
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(isSegment ? 2400 : 2800);
                c.setReadTimeout(isSegment ? 2800 : 3200);
                c.setRequestProperty("Accept", "*/*");
                c.setRequestProperty("Accept-Encoding", "identity");
                if (!tryRange.isEmpty()) c.setRequestProperty("Range", tryRange);
                if (userAgent != null && !userAgent.isEmpty()) c.setRequestProperty("User-Agent", userAgent);
                if (!tryRef.isEmpty()) c.setRequestProperty("Referer", tryRef);
                if (!tryOri.isEmpty()) c.setRequestProperty("Origin", tryOri);
                if (cookie != null && !cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
                int code = c.getResponseCode();
                out.statusCode = code;
                if (c.getURL() != null) out.finalUrl = c.getURL().toString();
                if (code >= 200 && code < 300) {
                    if (isSegment) {
                        String cr = c.getHeaderField("Content-Range");
                        if (cr != null) {
                            java.util.regex.Matcher cm = CONTENT_RANGE_TOTAL_PATTERN.matcher(cr);
                            if (cm.find()) {
                                try { out.contentTotalBytes = Long.parseLong(cm.group(1)); } catch (Exception ignored) {}
                            }
                        }
                        if (out.contentTotalBytes <= 0L) {
                            String cl = c.getHeaderField("Content-Length");
                            if (cl != null && !cl.trim().isEmpty()) {
                                try {
                                    long parsed = Long.parseLong(cl.trim());
                                    if (code != HttpURLConnection.HTTP_PARTIAL || parsed > 32768L) {
                                        out.contentTotalBytes = parsed;
                                    }
                                } catch (Exception ignored) {}
                            }
                        }
                    }
                    ins = new BufferedInputStream(c.getInputStream());
                    int maxBytes = isSegment ? 32768 : 262144;
                    ByteArrayOutputStream bos = new ByteArrayOutputStream(isSegment ? 8192 : 16384);
                    byte[] buf = new byte[8192];
                    int total = 0;
                    int n;
                    while (total < maxBytes && (n = ins.read(buf, 0, Math.min(buf.length, maxBytes - total))) != -1) {
                        bos.write(buf, 0, n);
                        total += n;
                    }
                    byte[] data = bos.toByteArray();
                    if (isSegment) {
                        if (data.length >= 188) {
                            String head = new String(data, 0, Math.min(data.length, 64), StandardCharsets.UTF_8).trim().toLowerCase(Locale.ROOT);
                            boolean isHtmlOrXml = head.startsWith("<!doctype") || head.startsWith("<html") || head.startsWith("<?xml");
                            out.segmentOk = !isHtmlOrXml;
                        }
                        if (out.segmentOk) {
                            out.usedNoReferer = (a == 1);
                            return out;
                        }
                    } else {
                        String txt = new String(data, StandardCharsets.UTF_8).replace("\uFEFF", "").trim();
                        if (txt.startsWith("#EXTM3U")) {
                            out.text = txt;
                            out.usedNoReferer = (a == 1);
                            return out;
                        }
                    }
                } else if (code != 403 && code != 405 && code != 416) {
                    return out;
                }
            } catch (Exception ignored) {
            } finally {
                try { if (ins != null) ins.close(); } catch (Exception ignored) {}
                if (c != null) {
                    try { c.disconnect(); } catch (Exception ignored) {}
                }
            }
        }
        return out;
    }

    static boolean isStreamVerifiedReal(JSONObject item) {
        if (item == null) return false;
        if (item.optBoolean("adSuspect", false)) return false;
        if (item.optBoolean("deadStream", false)) return false;
        String ps = item.optString("probeStatus", "");
        if ("dead_stream".equals(ps) || "tiny_ad_clip".equals(ps)) return false;
        if ("verified_real".equals(ps)) return true;
        double dur = item.optDouble("durationSec", 0.0);
        if (dur >= sRealFeatureDurationSec) return true;
        long bytes = item.optLong("contentLengthBytes", 0L);
        return bytes >= sRealFeatureMp4MinBytes && (dur <= 0.0 || dur >= sTinyAdDurationSec);
    }

    static boolean isStreamDead(JSONObject item) {
        if (item == null) return false;
        return item.optBoolean("deadStream", false) || "dead_stream".equals(item.optString("probeStatus", ""));
    }

    static boolean isStreamAdOrTinyClip(JSONObject item) {
        if (item == null) return false;
        if (item.optBoolean("adSuspect", false)) return true;
        String ps = item.optString("probeStatus", "");
        if ("tiny_ad_clip".equals(ps)) return true;
        String url = item.optString("streamUrl", item.optString("url", ""));
        // A stream already proven to be a full-length feature by duration/size probe must never be
        // discarded by URL-pattern heuristics (only explicit user-blocked custom domains can override).
        if (isStreamVerifiedReal(item)) {
            try {
                return !url.isEmpty() && NativeStore.INSTANCE.isCustomBlockedAdHost(url);
            } catch (Throwable ignored) {
                return false;
            }
        }
        if (!url.isEmpty() && isSmartOrCustomAdUrl(url)) return true;
        long tinyBytes = sTinyAdMp4MaxBytes;
        long bytes = item.optLong("contentLengthBytes", 0L);
        if (tinyBytes > 0L && bytes > 0L && bytes < tinyBytes) return true;
        double tinyDur = sTinyAdDurationSec;
        double dur = item.optDouble("durationSec", 0.0);
        return tinyDur > 0.0 && dur > 0.0 && dur < tinyDur;
    }

    static boolean isSmartOrCustomAdUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        if (SKIP_STREAM_PATTERN.matcher(url).find()) return true;
        try {
            return NativeStore.INSTANCE.isLikelyAdOrPreviewStreamUrl(url);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean ensureRoomForStreamCandidate(Map<String, JSONObject> map, int maxTotal) {
        synchronized (map) {
            if (map.size() < maxTotal) return true;
            // Evict confirmed ad / tiny clips first so real feature streams are never dropped
            java.util.Iterator<Map.Entry<String, JSONObject>> it = map.entrySet().iterator();
            while (it.hasNext() && map.size() >= maxTotal) {
                Map.Entry<String, JSONObject> e = it.next();
                if (isStreamAdOrTinyClip(e.getValue())) {
                    it.remove();
                }
            }
            if (map.size() < maxTotal) return true;
            // Next evict oldest unverified short clip if still full
            it = map.entrySet().iterator();
            while (it.hasNext() && map.size() >= maxTotal) {
                Map.Entry<String, JSONObject> e = it.next();
                if ("short_clip".equals(e.getValue().optString("probeStatus", ""))) {
                    it.remove();
                }
            }
            return map.size() < maxTotal;
        }
    }

    interface AllFrameStreamCallback {
        void onCandidate(String url, String streamType, String sniffKind, String pageBase, String sourceOrigin, boolean adSuspect, double durationSec);
    }

    static String buildAllFrameStreamHookJs() {
        return "(function(){"
                + "try{"
                + "if(window.__sfDocStartHooked)return;"
                + "window.__sfDocStartHooked=true;"
                + "try{['BarcodeDetector','FaceDetector','TextDetector'].forEach(function(n){if(n in window){try{Object.defineProperty(window,n,{value:undefined,configurable:true,writable:true});}catch(e){try{window[n]=undefined;}catch(e2){}}}});}catch(e){}"
                + "var seen={};"
                + "var pat=/(?:\\.m3u8|\\.mp4|\\.mpd|\\.m4v|\\.mov|\\.webm|\\/hls\\d*\\/|\\/m3u8\\/|\\/get_video|\\/videoplayback|\\/urlset\\/|\\/manifest(?:\\/|\\.|\\?|$)|\\/playlist(?:\\/|\\.|\\?|$)|\\/v\\/eyJ|(?:f4splay|f4scdn|f4jav)\\.[^\\/]+\\/u\\/[^\\/?#]+|\\/u\\/[a-zA-Z0-9_-]{6,}\\/\\d+(?:[\\/?#]|$)|(?:playlist|master|index|chunklist|mono)[^\\/?#]*\\.txt)(?:[\\/?#&=]|$)/i;"
                + "var skip=/(?:\\.(?:jpe?g|png|gif|webp|svg|ico|css|js|woff2?|ttf|otf)(?:[?#]|$)|:\\/\\/(?:sample|preview|trailer|ads?)\\.|\\/(?:click|go|redir|redirect|out|pop|popunder|track|tracker|ad|ads|vast|vpaid|ssp|rtb|bid)\\.php(?:[?#]|$)|playhubconnect|chnsrv|exosrv|onclkds|a-ads|ad-maven|propellerads|galaksion|monetag|richads|kadam|evadav|pushub|adcash|bidvertiser|zeropark|plugrush|trafficstars|trafficfactory|adxpansion|adnium|popmyads|clickaine|syndication|\\/ssp\\/|\\/rtb\\/|\\/openrtb|\\/adx\\/|\\/bid\\/|\\/prebid\\/|\\/ima3\\/|exoclick|tsyndicate|juicyads|trafficjunky|popads|popcash|clickadu|adsterra|hilltopads|magsrv|realsrv|smartpop|doubleclick|googlesyndication|analytics|preroll|pre-roll|vast|vpaid|popunder)/i;"
                + "var staticImgSkip=/(?:logo|icon|avatar|emoji|favicon|sprite|badge|poster|cover|thumb|banner|(?:^|[-_/])ads?(?:$|[-_/.?]))/i;"
                + "var binaryExtSkip=/\\.(?:ts|m4s|mp4|webm|mkv|avi|mov|zip|rar|7z|wasm|woff2?|ttf|otf|mp3|aac|m4a|ogg)(?:[?#]|$)/i;"
                + "var emit=function(u,t,k,adFlag,dur){"
                + "  if(!u||typeof u!=='string')return;"
                + "  u=u.trim();if(!/^https?:\\/\\//i.test(u)||/^blob:/i.test(u))return;"
                + "  var bypass=(k==='extm3u'||k==='mpd');"
                + "  if(!bypass&&skip.test(u))return;"
                + "  var key=u+'|'+(k||'')+'|'+(adFlag?'ad':'ok');"
                + "  if(seen[key])return;seen[key]=1;"
                + "  var payload=JSON.stringify({u:u,t:t||'',k:k||'',base:String(location.href||''),ad:Boolean(adFlag),dur:Number(dur||0)||0});"
                + "  try{if(window.sfStreamMsg&&typeof window.sfStreamMsg.postMessage==='function'){window.sfStreamMsg.postMessage(payload);return;}}catch(e){}"
                + "  try{if(window.sfStreamBridge&&typeof window.sfStreamBridge.onCandidate==='function'){window.sfStreamBridge.onCandidate(u,t||'',k||'',String(location.href||''),Boolean(adFlag),Number(dur||0)||0);}}catch(e){}"
                + "};"
                + "var sniffHead=function(buf){"
                + "  try{"
                + "    if(!buf)return '';"
                + "    var bytes=buf instanceof Uint8Array?buf:new Uint8Array(buf,0,Math.min(buf.byteLength||0,128));"
                + "    var i=0;"
                + "    if(bytes.length>=3&&bytes[0]===239&&bytes[1]===187&&bytes[2]===191)i=3;"
                + "    while(i<bytes.length&&(bytes[i]===32||bytes[i]===9||bytes[i]===10||bytes[i]===13))i++;"
                + "    if(i+7<=bytes.length&&bytes[i]===35&&bytes[i+1]===69&&bytes[i+2]===88&&bytes[i+3]===84&&bytes[i+4]===77&&bytes[i+5]===51&&bytes[i+6]===85)return 'extm3u';"
                + "    if(i+4<=bytes.length&&bytes[i]===60&&bytes[i+1]===77&&bytes[i+2]===80&&bytes[i+3]===68)return 'mpd';"
                + "  }catch(e){}"
                + "  return '';"
                + "};"
                + "var sniffText=function(txt){"
                + "  if(!txt||typeof txt!=='string')return '';"
                + "  var h=txt.replace(/^\\uFEFF/,'').trimStart().slice(0,32);"
                + "  if(h.indexOf('#EXTM3U')===0)return 'extm3u';"
                + "  if(h.indexOf('<MPD')===0)return 'mpd';"
                + "  return '';"
                + "};"
                + "var scanObj=function(o,d){"
                + "  if(!o||d>4)return;"
                + "  if(typeof o==='string'){if(pat.test(o))emit(o,'','',false,0);return;}"
                + "  if(Array.isArray(o)){for(var i=0;i<o.length&&i<20;i++)scanObj(o[i],d+1);return;}"
                + "  if(typeof o==='object'){"
                + "    var ks=Object.keys(o);"
                + "    for(var i=0;i<ks.length&&i<40;i++){"
                + "      var k=ks[i],v=o[k];"
                + "      if(typeof v==='string'&&/^https?:\\/\\//i.test(v)&&(pat.test(v)||/^(?:streaming_url|stream_url|hls|hls_url|m3u8|m3u8_url|video_url|play_url|file|src|url)$/i.test(k))){"
                + "        var isH=/m3u8|hls/i.test(k)||/(?:\\.m3u8|\\/hls\\d*\\/)/i.test(v);"
                + "        emit(v,isH?'hls':'','',false,0);"
                + "      }else{scanObj(v,d+1);}"
                + "    }"
                + "  }"
                + "};"
                + "try{var ofetch=window.fetch;if(typeof ofetch==='function'){"
                + "  window.fetch=function(input){"
                + "    var reqUrl=typeof input==='string'?input:(input&&input.url?input.url:'');"
                + "    return ofetch.apply(this,arguments).then(function(resp){"
                + "      try{"
                + "        var abs=resp&&resp.url?resp.url:reqUrl;"
                + "        try{if(abs)abs=new URL(abs,location.href).href;}catch(e){}"
                + "        var ct=((resp&&resp.headers&&resp.headers.get&&resp.headers.get('content-type'))||'').toLowerCase();"
                + "        var cl=parseInt((resp&&resp.headers&&resp.headers.get&&resp.headers.get('content-length'))||'0',10)||0;"
                + "        if(ct.indexOf('video/')===0||ct.indexOf('mpegurl')>=0||ct.indexOf('m3u8')>=0){emit(abs,ct.indexOf('video/')===0?'':'hls','',false,0);return resp;}"
                + "        if(ct.indexOf('dash+xml')>=0){emit(abs,'dash','',false,0);return resp;}"
                + "        if(ct.indexOf('audio/')===0||ct.indexOf('font/')===0)return resp;"
                + "        if(cl>2097152)return resp;"
                + "        if(ct.indexOf('image/')===0){"
                + "          if(!abs||(staticImgSkip.test(abs)&&!pat.test(abs)&&abs.indexOf('/u/')<0&&abs.indexOf('/v/')<0&&abs.indexOf('/hls')<0))return resp;"
                + "          resp.clone().arrayBuffer().then(function(ab){var kind=sniffHead(ab);if(kind)emit(abs,kind==='extm3u'?'hls':'dash',kind,false,0);}).catch(function(){});"
                + "          return resp;"
                + "        }"
                + "        if(ct.indexOf('octet-stream')>=0||ct.indexOf('binary')>=0){"
                + "          if(cl===0&&binaryExtSkip.test(abs||''))return resp;"
                + "          resp.clone().arrayBuffer().then(function(ab){var kind=sniffHead(ab);if(kind)emit(abs,kind==='extm3u'?'hls':'dash',kind,false,0);}).catch(function(){});"
                + "          return resp;"
                + "        }"
                + "        resp.clone().text().then(function(txt){"
                + "          if(!txt)return;"
                + "          var kind=sniffText(txt);"
                + "          if(kind&&abs){emit(abs,kind==='extm3u'?'hls':'dash',kind,false,0);return;}"
                + "          if(txt.length>1572864)return;"
                + "          var unesc=txt.indexOf('\\\\/')>=0?txt.replace(/\\\\\\//g,'/'):txt;"
                + "          try{scanObj(JSON.parse(unesc),0);}catch(e){"
                + "            var ms=unesc.match(/https?:\\/\\/[^\"'\\s<>]+?(?:\\.m3u8|\\.mp4|\\.mpd|\\.webm)(?:[^\"'\\s<>]*)/gi);"
                + "            if(ms)for(var i=0;i<ms.length&&i<16;i++)emit(ms[i],'','',false,0);"
                + "          }"
                + "        }).catch(function(){});"
                + "      }catch(e){}"
                + "      return resp;"
                + "    });"
                + "  };"
                + "}}catch(e){}"
                + "try{var oo=XMLHttpRequest.prototype.open,os=XMLHttpRequest.prototype.send;"
                + "XMLHttpRequest.prototype.open=function(m,u){this.__sfXUrl=u||'';return oo.apply(this,arguments);};"
                + "XMLHttpRequest.prototype.send=function(){"
                + "  var xhr=this;"
                + "  xhr.addEventListener('load',function(){"
                + "    try{"
                + "      var rawUrl=xhr.responseURL||xhr.__sfXUrl||'';"
                + "      var abs=rawUrl;try{if(rawUrl)abs=new URL(rawUrl,location.href).href;}catch(e){}"
                + "      var rt=xhr.responseType||'';"
                + "      if(rt==='arraybuffer'){"
                + "        var kind=sniffHead(xhr.response);"
                + "        if(kind&&abs)emit(abs,kind==='extm3u'?'hls':'dash',kind,false,0);"
                + "        return;"
                + "      }"
                + "      if(rt==='blob'&&xhr.response&&xhr.response.size&&xhr.response.size<=1048576&&typeof xhr.response.slice==='function'){"
                + "        xhr.response.slice(0,128).arrayBuffer().then(function(ab){var kind=sniffHead(ab);if(kind&&abs)emit(abs,kind==='extm3u'?'hls':'dash',kind,false,0);}).catch(function(){});"
                + "        return;"
                + "      }"
                + "      if(rt===''||rt==='text'){"
                + "        var txt=xhr.responseText||'';if(!txt)return;"
                + "        var tk=sniffText(txt);"
                + "        if(tk&&abs){emit(abs,tk==='extm3u'?'hls':'dash',tk,false,0);return;}"
                + "        if(txt.length>1572864)return;"
                + "        var xunesc=txt.indexOf('\\\\/')>=0?txt.replace(/\\\\\\//g,'/'):txt;"
                + "        try{scanObj(JSON.parse(xunesc),0);}catch(e){"
                + "          var ms=xunesc.match(/https?:\\/\\/[^\"'\\s<>]+?(?:\\.m3u8|\\.mp4|\\.mpd|\\.webm)(?:[^\"'\\s<>]*)/gi);"
                + "          if(ms)for(var i=0;i<ms.length&&i<16;i++)emit(ms[i],'','',false,0);"
                + "        }"
                + "      }"
                + "    }catch(e){}"
                + "  });"
                + "  return os.apply(this,arguments);"
                + "};}catch(e){}"
                + "var mseHintRe=/(?:m3u8|hls|\\.mpd|\\.mp4|\\.webm|videoplayback|manifest|playlist|chunklist|get_video|urlset|[?&](?:mime|type|format)=?(?:m3u8|mp4|video|hls|dash|webm))/i;"
                + "var scanPerf=function(hasBlob){"
                + "  try{if(!(window.performance&&window.performance.getEntriesByType))return;"
                + "  var rs=window.performance.getEntriesByType('resource')||[];"
                + "  for(var ri=0;ri<rs.length&&ri<240;ri++){var en=rs[ri];if(!en||!en.name)continue;"
                + "    var nm=en.name;if(pat.test(nm)){emit(nm,'','',false,0);continue;}"
                + "    if(hasBlob&&(en.initiatorType==='fetch'||en.initiatorType==='xmlhttprequest'||en.initiatorType==='video')&&mseHintRe.test(nm)){"
                + "      var isH=/m3u8|hls|chunklist|playlist/i.test(nm);emit(nm,isH?'hls':'','',false,0);"
                + "    }"
                + "  }}catch(e){}"
                + "};"
                + "try{var sd=Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype,'src');"
                + "if(sd&&sd.set){Object.defineProperty(HTMLMediaElement.prototype,'src',{configurable:true,get:sd.get,set:function(v){"
                + "  if(typeof v==='string'){if(!/^blob:/i.test(v)){try{emit(new URL(v,location.href).href,'','',false,0);}catch(e){}}else{setTimeout(function(){scanPerf(true);},350);}}"
                + "  return sd.set.call(this,v);"
                + "}});}}catch(e){}"
                + "try{var oPlay=HTMLMediaElement.prototype.play;if(typeof oPlay==='function'){HTMLMediaElement.prototype.play=function(){try{var cs=this.currentSrc||this.src||'';var dur=(isFinite(Number(this.duration))&&Number(this.duration)>0)?Number(this.duration):0;if(cs&&!/^blob:/i.test(cs)){emit(new URL(cs,location.href).href,'','',(" + (sTinyAdDurationSec > 0.0 ? "true" : "false") + "&&dur>0&&dur<" + ((int) Math.round(sTinyAdDurationSec)) + "),dur);}else{setTimeout(function(){scanPerf(true);},350);}}catch(e){}return oPlay.apply(this,arguments);};}}catch(e){}"
                + "var scanCount=0;"
                + "var scan=function(){"
                + "  scanCount++;"
                + "  if(scanCount>55)return;"
                + "  var hasBlobPlaying=false;"
                + "  try{if(!window.__sfHlsDocHook&&window.Hls&&window.Hls.prototype&&typeof window.Hls.prototype.loadSource==='function'){"
                + "    window.__sfHlsDocHook=true;var oh=window.Hls.prototype.loadSource;"
                + "    window.Hls.prototype.loadSource=function(u){try{if(typeof u==='string')emit(new URL(u,location.href).href,'hls','extm3u',false,0);}catch(e){}return oh.apply(this,arguments);};"
                + "  }}catch(e){}"
                + "  try{var vs=document.querySelectorAll('video,video source,source');for(var i=0;i<vs.length&&i<30;i++){"
                + "    var el=vs[i],vEl=el.tagName==='VIDEO'?el:(el.closest&&el.closest('video'));"
                + "    var dur=(vEl&&isFinite(Number(vEl.duration))&&Number(vEl.duration)>0)?Number(vEl.duration):0;"
                + "    var inReal=Boolean(vEl&&(vEl.hasAttribute('controls')||(vEl.videoWidth>=400&&vEl.videoHeight>=220)||(vEl.closest&&vEl.closest('.plyr,.video-js,.dplayer,.artplayer-app,.jwplayer,.MacPlayer,.myui-player,.stui-player,#player'))));"
                + "    var isDynOverlay=false;"
                + "    if(" + (sFilterDynamicOverlays ? "true" : "false") + "&&vEl&&!inReal){"
                + "      try{"
                + "        var vr=vEl.getBoundingClientRect();"
                + "        if((vEl.hasAttribute('loop')&&(vEl.hasAttribute('muted')||vEl.muted)&&vEl.hasAttribute('autoplay'))||(vr.width>0&&vr.height>0&&(vr.width<220||vr.height<130)))isDynOverlay=true;"
                + "        var ap=vEl,adp=0;while(!isDynOverlay&&ap&&adp<4){var cs0=window.getComputedStyle(ap);if(cs0&&(cs0.position==='fixed'||cs0.position==='sticky')){var ar=ap.getBoundingClientRect();if(ar.width>0&&ar.height>0&&(ar.width<window.innerWidth*0.65||ar.height<window.innerHeight*0.45))isDynOverlay=true;}ap=ap.parentElement;adp++;}"
                + "      }catch(e){}"
                + "    }"
                + "    var adF=isDynOverlay||Boolean(" + (sTinyAdDurationSec > 0.0 ? "true" : "false") + "&&dur>0&&dur<" + ((int) Math.round(sTinyAdDurationSec)) + "&&!(inReal&&vEl&&vEl.videoWidth>=640))||Boolean(!inReal&&el.closest&&el.closest('a[target=\"_blank\"]'));"
                + "    var cs=vEl&&vEl.currentSrc||'';"
                + "    if(vEl&&(/^blob:/i.test(cs)||(!vEl.paused&&vEl.readyState>=2)))hasBlobPlaying=true;"
                + "    if(cs&&!/^blob:/i.test(cs))emit(cs,'','',adF,dur);"
                + "    ['src','data-src','data-file','data-video','data-hls'].forEach(function(a){var av=el.getAttribute&&el.getAttribute(a);if(av&&!/^blob:/i.test(av)){try{emit(new URL(av,location.href).href,'','',adF,dur);}catch(e){}}});"
                + "  }}catch(e){}"
                + "  try{if(typeof window.jwplayer==='function'){var jp=window.jwplayer();if(jp&&typeof jp.getPlaylist==='function')scanObj(jp.getPlaylist(),0);}}catch(e){}"
                + "  try{if(window.videojs&&typeof window.videojs.getPlayers==='function'){var vps=window.videojs.getPlayers();Object.keys(vps||{}).forEach(function(k){var p=vps[k];if(p&&typeof p.currentSrc==='function'){var u=p.currentSrc();if(u&&!/^blob:/i.test(u))emit(u,'','',false,0);}});}}catch(e){}"
                + "  try{if(window.dp&&window.dp.video&&window.dp.video.src&&!/^blob:/i.test(window.dp.video.src))emit(window.dp.video.src,'','',false,0);}catch(e){}"
                + "  try{if(window.dp&&window.dp.options&&window.dp.options.video&&window.dp.options.video.url&&!/^blob:/i.test(window.dp.options.video.url))emit(window.dp.options.video.url,'','',false,0);}catch(e){}"
                + "  try{if(window.art&&window.art.url&&!/^blob:/i.test(window.art.url))emit(window.art.url,'','',false,0);}catch(e){}"
                + "  try{if(window.art&&window.art.option&&window.art.option.url&&!/^blob:/i.test(window.art.option.url))emit(window.art.option.url,'','',false,0);}catch(e){}"
                + "  try{if(window.MacPlayer&&typeof window.MacPlayer.PlayUrl==='string'&&/^https?:\\/\\//i.test(window.MacPlayer.PlayUrl))emit(window.MacPlayer.PlayUrl,'','',false,0);}catch(e){}"
                + "  scanPerf(hasBlobPlaying);"
                + "  setTimeout(scan,1100);"
                + "};"
                + "setTimeout(scan,400);"
                + "}catch(e){}"
                + "})();";
    }

    static boolean attachAllFrameStreamHook(final WebView webView, final AllFrameStreamCallback callback) {
        if (webView == null || callback == null) return false;
        try {
            Class<?> featureClass = Class.forName("androidx.webkit.WebViewFeature");
            Class<?> compatClass = Class.forName("androidx.webkit.WebViewCompat");
            java.lang.reflect.Method isSupported = featureClass.getMethod("isFeatureSupported", String.class);
            boolean hasMsgListener = Boolean.TRUE.equals(isSupported.invoke(null, "WEB_MESSAGE_LISTENER"));
            boolean hasDocStart = Boolean.TRUE.equals(isSupported.invoke(null, "DOCUMENT_START_SCRIPT"));
            if (!hasMsgListener || !hasDocStart) {
                return false;
            }
            Class<?> listenerInterface = Class.forName("androidx.webkit.WebViewCompat$WebMessageListener");
            Object proxyListener = java.lang.reflect.Proxy.newProxyInstance(
                    listenerInterface.getClassLoader(),
                    new Class<?>[]{listenerInterface},
                    new java.lang.reflect.InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) {
                            if ("onPostMessage".equals(method.getName()) && args != null && args.length >= 3) {
                                try {
                                    Object msgObj = args[1];
                                    Object originObj = args[2];
                                    if (msgObj == null) return null;
                                    java.lang.reflect.Method getData = msgObj.getClass().getMethod("getData");
                                    Object raw = getData.invoke(msgObj);
                                    if (!(raw instanceof String)) return null;
                                    JSONObject jo = new JSONObject((String) raw);
                                    String u = jo.optString("u", "").trim();
                                    if (u.isEmpty()) return null;
                                    String t = jo.optString("t", "");
                                    String k = jo.optString("k", "");
                                    String base = jo.optString("base", "");
                                    String srcOrigin = originObj instanceof Uri ? originObj.toString() : "";
                                    boolean ad = jo.optBoolean("ad", false);
                                    double dur = jo.optDouble("dur", 0.0);
                                    callback.onCandidate(u, t, k, base, srcOrigin, ad, dur);
                                } catch (Exception ignored) {
                                }
                            }
                            return null;
                        }
                    }
            );
            java.util.Set<String> allOrigins = java.util.Collections.singleton("*");
            java.lang.reflect.Method addMsg = compatClass.getMethod(
                    "addWebMessageListener", WebView.class, String.class, java.util.Set.class, listenerInterface);
            addMsg.invoke(null, webView, "sfStreamMsg", allOrigins, proxyListener);
            java.lang.reflect.Method addDocStart = compatClass.getMethod(
                    "addDocumentStartJavaScript", WebView.class, String.class, java.util.Set.class);
            addDocStart.invoke(null, webView, buildAllFrameStreamHookJs(), allOrigins);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static int streamCandidateRank(JSONObject item) {
        String u = item.optString("streamUrl", item.optString("url", "")).toLowerCase(Locale.ROOT);
        String t = item.optString("streamType", "").toLowerCase(Locale.ROOT);
        boolean isTxt = Pattern.compile("\\.txt(?:[?#]|$)").matcher(u).find();
        int base;
        if ("hls".equals(t) || u.contains(".m3u8") || u.contains("/hls") || u.contains("/v/eyj") || (u.contains("f4splay.") && u.contains("/u/"))) {
            base = 0;
        } else if ("dash".equals(t) || u.contains(".mpd")) {
            base = 1;
        } else if ("mp4".equals(t) || u.contains(".mp4")) {
            base = 2;
        } else {
            base = 3;
        }
        int tierPenalty;
        if (isStreamVerifiedReal(item) && item.optBoolean("segmentReachable", false)) {
            tierPenalty = -300;
        } else if (isStreamVerifiedReal(item)) {
            tierPenalty = -180;
        } else if (isStreamAdOrTinyClip(item)) {
            tierPenalty = 1000;
        } else if (isStreamDead(item)) {
            tierPenalty = 500;
        } else if ("short_clip".equals(item.optString("probeStatus", ""))) {
            tierPenalty = 60;
        } else {
            tierPenalty = 0;
        }
        int scoreBonus = 0;
        if (tierPenalty < 500) {
            int rel = item.optInt("reliabilityScore", 0);
            int resH = item.optInt("videoHeight", 0);
            if (resH <= 0) resH = parseHeightFromLabel(item.optString("resolutionLabel", ""));
            scoreBonus -= Math.min(80, rel);
            if (resH >= 1000) scoreBonus -= 16;
            else if (resH >= 700) scoreBonus -= 10;
            else if (resH >= 460) scoreBonus -= 4;
        }
        return tierPenalty + scoreBonus + base + (isTxt ? 10 : 0);
    }

    /**
     * Reusable per-domain Sniff Template Profile:
     * learns whether a site uses multi-server/multi-candidate lazy HLS players or needs extended
     * buffering wait time, then automatically applies the upgraded waiting + segment-check strategy
     * on future visits to the same site (and shares sensible defaults across all sites).
     */
    static JSONObject getSniffTemplateProfile(Context ctx, String pageUrl) {
        JSONObject def = new JSONObject();
        try {
            def.put("settleWaitMs", REAL_STREAM_SETTLE_BASE_MS);
            def.put("multiCandidate", false);
            def.put("requireSegmentCheck", true);
            def.put("preferLatestStream", true);
        } catch (Exception ignored) {
        }
        if (ctx == null || pageUrl == null || pageUrl.trim().isEmpty()) return def;
        String domain = extractRegistrableDomainForSniff(pageUrl);
        if (domain.isEmpty()) return def;
        try {
            SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(SNIFF_TEMPLATE_PREFS_NAME, Context.MODE_PRIVATE);
            String raw = sp.getString("templates_json", "{}");
            JSONObject map = new JSONObject(raw != null ? raw : "{}");
            JSONObject saved = map.optJSONObject(domain);
            if (saved != null) {
                long wait = saved.optLong("settleWaitMs", REAL_STREAM_SETTLE_BASE_MS);
                if (wait < REAL_STREAM_SETTLE_BASE_MS) wait = REAL_STREAM_SETTLE_BASE_MS;
                if (wait > 8000L) wait = 8000L;
                def.put("settleWaitMs", wait);
                def.put("multiCandidate", saved.optBoolean("multiCandidate", false));
                def.put("lastCandidateCount", saved.optInt("lastCandidateCount", 1));
                def.put("requireSegmentCheck", saved.optBoolean("requireSegmentCheck", true));
                def.put("preferLatestStream", saved.optBoolean("preferLatestStream", true));
            }
        } catch (Exception ignored) {
        }
        return def;
    }

    static long getRecommendedSettleWaitMs(Context ctx, String pageUrl, int currentNonAdCount, int filteredAdCount) {
        JSONObject prof = getSniffTemplateProfile(ctx, pageUrl);
        long base = prof.optLong("settleWaitMs", REAL_STREAM_SETTLE_BASE_MS);
        boolean multi = prof.optBoolean("multiCandidate", false) || currentNonAdCount >= 2;
        if (multi) {
            base = Math.max(base, REAL_STREAM_SETTLE_MULTI_MS);
        }
        if (filteredAdCount >= 3) {
            base = Math.max(base, 3600L);
        }
        return Math.min(8000L, Math.max(REAL_STREAM_SETTLE_BASE_MS, base));
    }

    static void recordSniffTemplateObservation(
            Context ctx,
            String pageUrl,
            int nonAdCount,
            int filteredAdCount,
            boolean hadDeadStream,
            boolean hadVerifiedReachable
    ) {
        if (ctx == null || pageUrl == null || pageUrl.trim().isEmpty()) return;
        String domain = extractRegistrableDomainForSniff(pageUrl);
        if (domain.isEmpty()) return;
        try {
            SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(SNIFF_TEMPLATE_PREFS_NAME, Context.MODE_PRIVATE);
            String raw = sp.getString("templates_json", "{}");
            JSONObject map = new JSONObject(raw != null ? raw : "{}");
            JSONObject cur = map.optJSONObject(domain);
            if (cur == null) cur = new JSONObject();
            boolean multi = cur.optBoolean("multiCandidate", false) || nonAdCount >= 2;
            long prevWait = cur.optLong("settleWaitMs", REAL_STREAM_SETTLE_BASE_MS);
            long nextWait = prevWait;
            if (multi || hadDeadStream) {
                nextWait = Math.max(prevWait, REAL_STREAM_SETTLE_MULTI_MS);
            } else if (filteredAdCount >= 3) {
                nextWait = Math.max(prevWait, 3600L);
            } else if (hadVerifiedReachable) {
                nextWait = Math.max(prevWait, REAL_STREAM_SETTLE_BASE_MS);
            }
            cur.put("multiCandidate", multi);
            cur.put("lastCandidateCount", Math.max(1, nonAdCount));
            cur.put("settleWaitMs", Math.min(8000L, nextWait));
            cur.put("requireSegmentCheck", true);
            cur.put("preferLatestStream", true);
            cur.put("updatedAt", System.currentTimeMillis());
            map.put(domain, cur);
            if (map.length() > MAX_SAVED_SNIFF_TEMPLATES) {
                java.util.Iterator<String> it = map.keys();
                String oldestKey = null;
                long oldestAt = Long.MAX_VALUE;
                while (it.hasNext()) {
                    String k = it.next();
                    JSONObject o = map.optJSONObject(k);
                    long t = o != null ? o.optLong("updatedAt", 0L) : 0L;
                    if (t < oldestAt) {
                        oldestAt = t;
                        oldestKey = k;
                    }
                }
                if (oldestKey != null) map.remove(oldestKey);
            }
            sp.edit().putString("templates_json", map.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    @PluginMethod
    public void clearHostCookies(PluginCall call) {
        String url = call.getString("url", "");
        if (!isAllowedHttpUrl(url)) {
            call.reject("Only http/https URLs are allowed");
            return;
        }
        clearCookiesForHost(url);
        call.resolve();
    }

    @PluginMethod
    public void listPlayerGestures(PluginCall call) {
        JSObject ret = new JSObject();
        ret.put("available", true);
        JSONArray list = listAllPlayerGestureHints(getContext());
        JSArray arr = new JSArray();
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null) {
                arr.put(item);
            }
        }
        ret.put("items", arr);
        call.resolve(ret);
    }

    @PluginMethod
    public void clearPlayerGesture(PluginCall call) {
        boolean clearAll = call.getBoolean("clearAll", false);
        JSObject ret = new JSObject();
        if (clearAll) {
            int removed = clearAllPlayerGestureHints(getContext());
            ret.put("cleared", removed > 0);
            ret.put("removedCount", removed);
            ret.put("domain", "*");
            call.resolve(ret);
            return;
        }
        String rawTarget = call.getString("domain", "");
        if (rawTarget == null || rawTarget.trim().isEmpty()) {
            rawTarget = call.getString("url", "");
        }
        String domain = extractRegistrableDomainForSniff(rawTarget);
        if (domain.isEmpty()) {
            ret.put("cleared", false);
            ret.put("removedCount", 0);
            ret.put("domain", "");
            call.resolve(ret);
            return;
        }
        boolean removed = clearPlayerGestureHint(getContext(), domain);
        ret.put("cleared", removed);
        ret.put("removedCount", removed ? 1 : 0);
        ret.put("domain", domain);
        call.resolve(ret);
    }

    @PluginMethod
    public void listExternalPlayers(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null) {
            JSObject empty = new JSObject();
            empty.put("players", new JSArray());
            call.resolve(empty);
            return;
        }
        PackageManager pm = activity.getPackageManager();
        String selfPkg = activity.getPackageName();
        Map<String, String> found = new LinkedHashMap<>();

        Intent queryIntent = new Intent(Intent.ACTION_VIEW);
        queryIntent.setDataAndType(Uri.parse("https://example.com/video.m3u8"), "video/*");
        List<ResolveInfo> resolved = pm.queryIntentActivities(queryIntent, PackageManager.MATCH_DEFAULT_ONLY);
        if (resolved == null || resolved.isEmpty()) {
            resolved = pm.queryIntentActivities(queryIntent, 0);
        }
        if (resolved != null) {
            for (ResolveInfo info : resolved) {
                if (info.activityInfo == null || info.activityInfo.packageName == null) continue;
                String pkg = info.activityInfo.packageName.trim();
                if (pkg.isEmpty() || pkg.equals(selfPkg) || found.containsKey(pkg)) continue;
                CharSequence cs = info.loadLabel(pm);
                String label = cs != null ? cs.toString().trim() : pkg;
                found.put(pkg, label.isEmpty() ? pkg : label);
            }
        }

        String[] knownPackages = new String[] {
                "com.lagradost.cloudstream3",
                "com.lagradost.cloudstream3.prerelease",
                "com.lagradost.cloudstream3.beta",
                "com.mxtech.videoplayer.ad",
                "com.mxtech.videoplayer.pro",
                "com.mxtech.videoplayer.beta",
                "org.videolan.vlc",
                "is.xyz.mpv",
                "com.brouken.player",
                "dev.anilbeesetti.nextplayer",
                "com.newin.nplayer.pro",
                "com.newin.nplayer.free",
                "com.maras.nplayer",
                "org.xbmc.kodi",
                "com.kmplayer",
                "com.video.player.videoplayer",
                "com.huawei.himovie",
                "com.miui.video",
                "com.coloros.video"
        };
        for (String pkg : knownPackages) {
            if (pkg.equals(selfPkg) || found.containsKey(pkg)) continue;
            try {
                ApplicationInfo appInfo = pm.getApplicationInfo(pkg, 0);
                CharSequence cs = pm.getApplicationLabel(appInfo);
                String label = cs != null ? cs.toString().trim() : pkg;
                found.put(pkg, label.isEmpty() ? pkg : label);
            } catch (PackageManager.NameNotFoundException ignored) {
                // player not installed
            }
        }

        JSArray list = new JSArray();
        for (Map.Entry<String, String> entry : found.entrySet()) {
            JSObject obj = new JSObject();
            obj.put("packageName", entry.getKey());
            obj.put("label", entry.getValue());
            list.put(obj);
        }
        JSObject ret = new JSObject();
        ret.put("players", list);
        call.resolve(ret);
    }

    @PluginMethod
    public void openExternalPlayer(PluginCall call) {
        String url = call.getString("url", "");
        if (!isAllowedHttpUrl(url)) {
            call.reject("Only http/https URLs are allowed");
            return;
        }
        Activity activity = getActivity();
        if (activity == null) {
            call.reject("No active Android activity");
            return;
        }

        String trimmedUrl = url.trim();
        Uri streamUri = Uri.parse(trimmedUrl);
        String packageName = call.getString("packageName", "");
        if (packageName != null) packageName = packageName.trim();
        String title = call.getString("title", "");
        String referer = sanitizeHeaderValue(call.getString("referer", ""));
        String origin = sanitizeHeaderValue(call.getString("origin", ""));
        String userAgent = sanitizeHeaderValue(call.getString("userAgent", ""));

        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(streamUri, "video/*");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (title != null && !title.trim().isEmpty()) {
            intent.putExtra("title", title.trim());
            intent.putExtra(Intent.EXTRA_TITLE, title.trim());
        }

        ArrayList<String> headers = new ArrayList<>();
        if (!referer.isEmpty()) {
            headers.add("Referer");
            headers.add(referer);
        }
        if (!origin.isEmpty()) {
            headers.add("Origin");
            headers.add(origin);
        }
        if (!userAgent.isEmpty()) {
            headers.add("User-Agent");
            headers.add(userAgent);
        }
        String[] headersArr = !headers.isEmpty() ? headers.toArray(new String[0]) : null;
        if (headersArr != null) {
            intent.putExtra("headers", headersArr);
        }

        boolean hasSpecificPkg = packageName != null
                && !packageName.isEmpty()
                && !"__system_chooser__".equals(packageName);

        JSObject ret = new JSObject();
        if (hasSpecificPkg) {
            // CloudStream exposes DownloadedPlayerActivity via ACTION_SEND (*/*) and content:// ACTION_VIEW
            if (packageName.startsWith("com.lagradost.cloudstream3")) {
                try {
                    Intent csSend = new Intent(Intent.ACTION_SEND);
                    csSend.setType("text/plain");
                    csSend.setPackage(packageName);
                    csSend.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    csSend.putExtra(Intent.EXTRA_TEXT, trimmedUrl);
                    csSend.putExtra(Intent.EXTRA_STREAM, streamUri);
                    if (title != null && !title.trim().isEmpty()) {
                        csSend.putExtra("title", title.trim());
                        csSend.putExtra(Intent.EXTRA_SUBJECT, title.trim());
                        csSend.putExtra(Intent.EXTRA_TITLE, title.trim());
                    }
                    if (headersArr != null) {
                        csSend.putExtra("headers", headersArr);
                    }
                    activity.startActivity(csSend);
                    ret.put("launched", true);
                    ret.put("packageName", packageName);
                    ret.put("usedChooser", false);
                    call.resolve(ret);
                    return;
                } catch (Exception ignoredCloudStreamSend) {
                    try {
                        Intent csDirect = new Intent(Intent.ACTION_VIEW);
                        csDirect.setClassName(packageName, "com.lagradost.cloudstream3.ui.player.DownloadedPlayerActivity");
                        csDirect.setDataAndType(streamUri, "video/*");
                        csDirect.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        if (title != null && !title.trim().isEmpty()) {
                            csDirect.putExtra("title", title.trim());
                            csDirect.putExtra(Intent.EXTRA_TITLE, title.trim());
                        }
                        if (headersArr != null) {
                            csDirect.putExtra("headers", headersArr);
                        }
                        activity.startActivity(csDirect);
                        ret.put("launched", true);
                        ret.put("packageName", packageName);
                        ret.put("usedChooser", false);
                        call.resolve(ret);
                        return;
                    } catch (Exception ignoredCloudStreamDirect) {
                        // continue to standard ACTION_VIEW fallback
                    }
                }
            }

            try {
                intent.setPackage(packageName);
                activity.startActivity(intent);
                ret.put("launched", true);
                ret.put("packageName", packageName);
                ret.put("usedChooser", false);
                call.resolve(ret);
                return;
            } catch (ActivityNotFoundException ignored) {
                intent.setPackage(null);
            } catch (Exception ex) {
                intent.setPackage(null);
            }
        }

        try {
            Intent chooser = Intent.createChooser(intent, "选择第三方播放器");
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(chooser);
            ret.put("launched", true);
            ret.put("packageName", "__system_chooser__");
            ret.put("usedChooser", true);
            call.resolve(ret);
        } catch (Exception ex) {
            call.reject("无法调起第三方播放器: " + ex.getMessage());
        }
    }

    @PluginMethod
    public void open(PluginCall call) {
        String url = call.getString("url", "https://example.com");
        if (!isAllowedHttpUrl(url)) {
            call.reject("Only http/https URLs are allowed");
            return;
        }
        String ua = call.getString("ua", "mobile");
        boolean forceFresh = call.getBoolean("forceFresh", false);
        boolean autoCloseOnPass = call.getBoolean("autoCloseOnPass", false);
        boolean autoCaptureHtml = call.getBoolean("autoCaptureHtml", false);
        boolean verifyOnly = call.getBoolean("verifyOnly", false);
        boolean autoCloseOnStream = call.getBoolean("autoCloseOnStream", false);
        boolean useProxy = call.getBoolean("useProxy", true);
        ProxyRouter.ensureWebViewPolicyForUrl(getContext(), url, useProxy);

        Intent intent = new Intent(getContext(), InAppBrowserActivity.class);
        intent.putExtra(InAppBrowserActivity.EXTRA_URL, url);
        intent.putExtra(InAppBrowserActivity.EXTRA_UA, ua);
        intent.putExtra(InAppBrowserActivity.EXTRA_FORCE_FRESH, forceFresh);
        intent.putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_PASS, autoCloseOnPass);
        intent.putExtra(InAppBrowserActivity.EXTRA_AUTO_CAPTURE_HTML, autoCaptureHtml);
        intent.putExtra(InAppBrowserActivity.EXTRA_VERIFY_ONLY, verifyOnly);
        intent.putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_STREAM, autoCloseOnStream);
        startActivityForResult(call, intent, "handleBrowserResult");
    }

    /**
     * Attempts to clear an anti-bot JS challenge silently in a hidden 1x1 WebView first.
     * Escalates to InAppBrowserActivity (with auto-close on pass) only if interactive
     * verification is detected or the silent timeout expires.
     */
    @SuppressLint("SetJavaScriptEnabled")
    @PluginMethod
    public void solveChallenge(final PluginCall call) {
        final String rawTargetUrl = call.getString("url", "");
        if (!isAllowedHttpUrl(rawTargetUrl)) {
            call.reject("Only http/https URLs are allowed");
            return;
        }
        // Always solve against the site's root homepage by default so Turnstile never loops on API/deep search URLs
        final String targetUrl = call.getBoolean("useExactUrl", false)
                ? rawTargetUrl
                : toOriginHomepage(rawTargetUrl);
        final String uaMode = call.getString("ua", "mobile");
        final boolean forceFresh = call.getBoolean("forceFresh", false);
        final boolean silentOnly = call.getBoolean("silentOnly", false);
        final int requestedMinDwell = call.getInt("minDwellMs", 0);
        final int minDwellMs = Math.max(0, Math.min(6000, requestedMinDwell));
        final int requestedTimeout = call.getInt("timeoutMs", 14000);
        final int silentTimeoutMs = Math.max(5000, Math.min(25000, requestedTimeout));
        final String chosenUa = "desktop".equalsIgnoreCase(uaMode) ? DESKTOP_UA : MOBILE_UA;
        final boolean useProxy = call.getBoolean("useProxy", true);
        ProxyRouter.ensureWebViewPolicyForUrl(getContext(), targetUrl, useProxy);

        final Activity activity = getActivity();
        if (activity == null || activity.isFinishing()) {
            JSObject ret = new JSObject();
            ret.put("solved", false);
            ret.put("reason", "activity_unavailable");
            call.resolve(ret);
            return;
        }

        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                cleanupSilentWebView();
                silentActive = true;

                final long startedAt = System.currentTimeMillis();
                final int[] stablePassCount = new int[]{0};
                final WebView wv = new WebView(activity);
                silentWebView = wv;

                WebSettings settings = wv.getSettings();
                settings.setJavaScriptEnabled(true);
                settings.setDomStorageEnabled(true);
                settings.setDatabaseEnabled(true);
                settings.setAllowFileAccess(false);
                settings.setAllowContentAccess(false);
                settings.setJavaScriptCanOpenWindowsAutomatically(false);
                settings.setUserAgentString(chosenUa);

                CookieManager.getInstance().setAcceptCookie(true);
                CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true);

                wv.setAlpha(0f);
                wv.setVisibility(View.INVISIBLE);
                ViewGroup root = activity.findViewById(android.R.id.content);
                if (root != null) {
                    root.addView(wv, new FrameLayout.LayoutParams(1, 1));
                }

                wv.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                        String scheme = request.getUrl() != null ? request.getUrl().getScheme() : null;
                        return !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme));
                    }

                    @Override
                    public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                        handler.cancel();
                    }
                });

                if (forceFresh) {
                    clearCookiesForHost(targetUrl);
                }

                wv.loadUrl(targetUrl);

                silentPollRunnable = new Runnable() {
                    @Override
                    public void run() {
                        if (!silentActive || silentWebView == null || activity.isFinishing()) {
                            return;
                        }
                        final long elapsed = System.currentTimeMillis() - startedAt;
                        final String currentUrl = wv.getUrl() != null ? wv.getUrl() : targetUrl;

                        wv.evaluateJavascript(
                                "(function(){var h=document.documentElement?document.documentElement.outerHTML:'';"
                                        + "var clean=h.replace(/data:image\\/[^\"'\\s>]+/gi,'data:img');"
                                        + "var cf=Boolean(window._cf_chl_opt||document.querySelector('script[src*=\"/cdn-cgi/challenge-platform/\"],iframe[src*=\"challenges.cloudflare.com\"],#challenge-error-text,#challenge-running,.cf-turnstile'));"
                                        + "var icf=Boolean(document.querySelector('iframe[src*=\"challenges.cloudflare.com\"],.cf-turnstile,input[name=\"cf-turnstile-response\"]'));"
                                        + "return JSON.stringify({t:document.title||'',l:h.length,s:clean.slice(0,8000),cf:cf,icf:icf});})()",
                                new ValueCallback<String>() {
                                    @Override
                                    public void onReceiveValue(String value) {
                                        if (!silentActive || silentWebView == null) return;

                                        boolean looksPassed = false;
                                        boolean interactive = false;
                                        try {
                                            if (value != null && !"null".equals(value)) {
                                                Object parsed = new JSONTokener(value).nextValue();
                                                String jsonStr = parsed instanceof String ? (String) parsed : value;
                                                JSONObject obj = new JSONObject(jsonStr);
                                                String t = obj.optString("t", "");
                                                int len = obj.optInt("l", 0);
                                                String snippet = obj.optString("s", "");
                                                boolean domCf = obj.optBoolean("cf", false);
                                                boolean domIcf = obj.optBoolean("icf", false);
                                                boolean isChal = domCf || looksLikeChallengePage(t, snippet);
                                                if (len > 300 && !isChal) {
                                                    looksPassed = true;
                                                } else if (elapsed > 2800 && (domIcf || looksLikeInteractiveChallenge(snippet))) {
                                                    interactive = true;
                                                }
                                            }
                                        } catch (Exception ignored) {
                                            // keep polling
                                        }

                                        if (looksPassed) {
                                            stablePassCount[0] += 1;
                                            String cookies = readCookiesForUrl(currentUrl);
                                            if (cookies.isEmpty()) {
                                                cookies = readCookiesForUrl(targetUrl);
                                            }
                                            // Wait for minDwellMs (so anti-adblock JS beacons finish) AND cf_clearance or 2 consecutive passing polls
                                            boolean dwellReady = elapsed >= minDwellMs;
                                            boolean cookieReady = silentOnly
                                                    ? stablePassCount[0] >= 2
                                                    : (cookies.contains("cf_clearance=") || stablePassCount[0] >= 2);
                                            if (dwellReady && cookieReady) {
                                                cleanupSilentWebView();
                                                JSObject ret = new JSObject();
                                                ret.put("solved", true);
                                                ret.put("url", currentUrl);
                                                ret.put("cookies", cookies);
                                                ret.put("userAgent", chosenUa);
                                                ret.put("mode", "silent");
                                                call.resolve(ret);
                                                return;
                                            }
                                        } else {
                                            stablePassCount[0] = 0;
                                        }

                                        if (interactive || elapsed >= silentTimeoutMs) {
                                            cleanupSilentWebView();
                                            if (silentOnly) {
                                                JSObject ret = new JSObject();
                                                ret.put("solved", false);
                                                ret.put("mode", "silent");
                                                ret.put("reason", interactive ? "interactive_required" : "silent_timeout");
                                                call.resolve(ret);
                                                return;
                                            }
                                            Intent intent = new Intent(getContext(), InAppBrowserActivity.class);
                                            intent.putExtra(InAppBrowserActivity.EXTRA_URL, targetUrl);
                                            intent.putExtra(InAppBrowserActivity.EXTRA_UA, uaMode);
                                            intent.putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_PASS, true);
                                            intent.putExtra(InAppBrowserActivity.EXTRA_VERIFY_ONLY, true);
                                            startActivityForResult(call, intent, "handleSolveChallengeResult");
                                            return;
                                        }

                                        if (silentPollRunnable != null) {
                                            mainHandler.postDelayed(silentPollRunnable, 800L);
                                        }
                                    }
                                }
                        );
                    }
                };
                mainHandler.postDelayed(silentPollRunnable, 1200L);
            }
        });
    }

    @ActivityCallback
    private void handleSolveChallengeResult(PluginCall call, ActivityResult result) {
        if (call == null) {
            return;
        }
        JSObject ret = new JSObject();
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
            ret.put("solved", false);
            ret.put("mode", "cancelled");
            call.resolve(ret);
            return;
        }

        Intent data = result.getData();
        String filePath = data.getStringExtra(InAppBrowserActivity.RESULT_FILE_PATH);
        if (filePath != null && !filePath.isEmpty()) {
            try {
                //noinspection ResultOfMethodCallIgnored
                new File(filePath).delete();
            } catch (Exception ignored) {
                // ignore
            }
        }
        String url = data.getStringExtra(InAppBrowserActivity.RESULT_URL);
        String cookies = data.getStringExtra(InAppBrowserActivity.RESULT_COOKIES);
        String userAgent = data.getStringExtra(InAppBrowserActivity.RESULT_USER_AGENT);

        ret.put("solved", true);
        ret.put("url", url != null ? url : "");
        ret.put("cookies", cookies != null ? cookies : "");
        ret.put("userAgent", userAgent != null ? userAgent : "");
        ret.put("mode", "interactive");
        call.resolve(ret);
    }

    @ActivityCallback
    private void handleBrowserResult(PluginCall call, ActivityResult result) {
        if (call == null) {
            return;
        }
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
            call.resolve(new JSObject());
            return;
        }

        Intent data = result.getData();
        String url = data.getStringExtra(InAppBrowserActivity.RESULT_URL);
        String title = data.getStringExtra(InAppBrowserActivity.RESULT_TITLE);
        String filePath = data.getStringExtra(InAppBrowserActivity.RESULT_FILE_PATH);
        String action = data.getStringExtra(InAppBrowserActivity.RESULT_ACTION);
        String cookies = data.getStringExtra(InAppBrowserActivity.RESULT_COOKIES);
        String userAgent = data.getStringExtra(InAppBrowserActivity.RESULT_USER_AGENT);
        String streamsJson = data.getStringExtra(InAppBrowserActivity.RESULT_STREAMS_JSON);

        String html = "";
        if (filePath != null && !filePath.isEmpty()) {
            File file = new File(filePath);
            if (file.exists()) {
                try {
                    FileInputStream fis = new FileInputStream(file);
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    try {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = fis.read(buf)) != -1) {
                            bos.write(buf, 0, n);
                        }
                        html = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                    } finally {
                        fis.close();
                    }
                } catch (Exception ignored) {
                    html = "";
                } finally {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
            }
        }

        JSObject ret = new JSObject();
        ret.put("url", url != null ? url : "");
        ret.put("title", title != null ? title : "");
        ret.put("html", html);
        ret.put("action", action != null ? action : "extract");
        if (cookies != null && !cookies.isEmpty()) {
            ret.put("cookies", cookies);
        }
        if (userAgent != null && !userAgent.isEmpty()) {
            ret.put("userAgent", userAgent);
        }
        if (streamsJson != null && !streamsJson.isEmpty()) {
            try {
                ret.put("capturedStreams", new JSArray(streamsJson));
            } catch (Exception ignored) {
                ret.put("capturedStreams", new JSArray());
            }
        }
        call.resolve(ret);
    }

    /**
     * Loads a URL inside a hidden 1x1 Chromium WebView using full Blink TLS and existing
     * WebView cookies, returning rendered document.documentElement.outerHTML.
     */
    @SuppressLint("SetJavaScriptEnabled")
    @PluginMethod
    public void fetchPageHtml(final PluginCall call) {
        final String targetUrl = call.getString("url", "");
        if (!isAllowedHttpUrl(targetUrl)) {
            call.reject("Only http/https URLs are allowed");
            return;
        }
        final String uaMode = call.getString("ua", "mobile");
        final String chosenUa = "desktop".equalsIgnoreCase(uaMode) ? DESKTOP_UA : MOBILE_UA;
        final String cookieHeader = call.getString("cookie", "");
        final String referer = sanitizeHeaderValue(call.getString("referer", ""));
        final int requestedTimeout = call.getInt("timeoutMs", 12000);
        final int timeoutMs = Math.max(4000, Math.min(22000, requestedTimeout));
        final boolean useProxy = call.getBoolean("useProxy", true);
        ProxyRouter.ensureWebViewPolicyForUrl(getContext(), targetUrl, useProxy);

        final Activity activity = getActivity();
        if (activity == null || activity.isFinishing()) {
            JSObject ret = new JSObject();
            ret.put("ok", false);
            ret.put("url", targetUrl);
            ret.put("status", 0);
            ret.put("html", "");
            ret.put("error", "activity_unavailable");
            call.resolve(ret);
            return;
        }

        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                final AtomicBoolean settled = new AtomicBoolean(false);
                final Runnable[] pollHolder = new Runnable[1];
                final Runnable[] timeoutHolder = new Runnable[1];
                final long startedAt = System.currentTimeMillis();

                final WebView wv = new WebView(activity);
                activeHiddenWebViews.add(wv);

                WebSettings settings = wv.getSettings();
                settings.setJavaScriptEnabled(true);
                settings.setDomStorageEnabled(true);
                settings.setDatabaseEnabled(true);
                settings.setAllowFileAccess(false);
                settings.setAllowContentAccess(false);
                settings.setJavaScriptCanOpenWindowsAutomatically(false);
                settings.setBlockNetworkImage(true);
                settings.setUserAgentString(chosenUa);

                CookieManager.getInstance().setAcceptCookie(true);
                CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true);
                seedMissingCookies(targetUrl, cookieHeader);

                wv.setAlpha(0f);
                wv.setVisibility(View.INVISIBLE);
                ViewGroup root = activity.findViewById(android.R.id.content);
                if (root != null) {
                    root.addView(wv, new FrameLayout.LayoutParams(1, 1));
                }

                wv.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                        String u = request.getUrl() != null ? request.getUrl().toString() : "";
                        return !isAllowedHttpUrl(u);
                    }

                    @Override
                    public void onPageFinished(WebView view, String url) {
                        super.onPageFinished(view, url);
                        if (!settled.get() && pollHolder[0] != null) {
                            mainHandler.removeCallbacks(pollHolder[0]);
                            mainHandler.postDelayed(pollHolder[0], 120L);
                        }
                    }

                    @Override
                    public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                        handler.cancel();
                    }
                });

                if (!referer.isEmpty() && isAllowedHttpUrl(referer)) {
                    Map<String, String> headers = new HashMap<>();
                    headers.put("Referer", referer);
                    wv.loadUrl(targetUrl, headers);
                } else {
                    wv.loadUrl(targetUrl);
                }

                final ValueCallback<String> fullHtmlReader = new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String rawHtmlVal) {
                        String html = "";
                        try {
                            if (rawHtmlVal != null && !"null".equals(rawHtmlVal)) {
                                Object parsed = new JSONTokener(rawHtmlVal).nextValue();
                                html = parsed instanceof String ? (String) parsed : rawHtmlVal;
                            }
                        } catch (Exception ignored) {
                            html = rawHtmlVal != null && !"null".equals(rawHtmlVal) ? rawHtmlVal : "";
                        }
                        if (!settled.compareAndSet(false, true)) return;
                        if (pollHolder[0] != null) mainHandler.removeCallbacks(pollHolder[0]);
                        if (timeoutHolder[0] != null) mainHandler.removeCallbacks(timeoutHolder[0]);
                        String finalUrl = wv.getUrl() != null ? wv.getUrl() : targetUrl;
                        String cookies = readCookiesForUrl(finalUrl);
                        if (cookies.isEmpty()) cookies = readCookiesForUrl(targetUrl);
                        destroyHiddenWebView(wv);
                        JSObject ret = new JSObject();
                        ret.put("ok", html.length() > 80);
                        ret.put("url", finalUrl);
                        ret.put("status", html.length() > 80 ? 200 : 500);
                        ret.put("html", html);
                        ret.put("cookies", cookies);
                        ret.put("userAgent", chosenUa);
                        ret.put("interactiveChallenge", false);
                        if (html.length() <= 80) {
                            ret.put("error", "empty_dom");
                        }
                        call.resolve(ret);
                    }
                };

                pollHolder[0] = new Runnable() {
                    @Override
                    public void run() {
                        if (settled.get() || activity.isFinishing()) {
                            return;
                        }
                        final long elapsed = System.currentTimeMillis() - startedAt;
                        final String currentUrl = wv.getUrl() != null ? wv.getUrl() : targetUrl;
                        wv.evaluateJavascript(
                                "(function(){"
                                        + "try{"
                                        + "if(!window.__sfGateClicked){"
                                        + "  var btns=document.querySelectorAll('button,a.btn,a.button,[role=\"button\"],input[type=\"button\"],input[type=\"submit\"]');"
                                        + "  for(var i=0;i<btns.length&&i<30;i++){"
                                        + "    var el=btns[i];var txt=((el.innerText||el.value||'')+' '+(el.className||'')+' '+(el.id||'')).toLowerCase();"
                                        + "    var href=(el.getAttribute&&el.getAttribute('href'))||'';"
                                        + "    if((!href||href==='#'||href.indexOf('javascript:')===0)&&/(18\\+|over\\s*18|i\\s*am\\s*18|enter\\s*site|agree|accept\\s*all|confirm\\s*age|已满\\s*18|继续访问|同意并进入)/.test(txt)&&!/(leave|exit|cancel|decline|reject|离开|退出)/.test(txt)){"
                                        + "      window.__sfGateClicked=true;try{el.click();}catch(e){}break;"
                                        + "    }"
                                        + "  }"
                                        + "}"
                                        + "}catch(e){}"
                                        + "var h=document.documentElement?document.documentElement.outerHTML:'';"
                                        + "var clean=h.replace(/data:image\\/[^\"'\\s>]+/gi,'data:img');"
                                        + "var cf=Boolean(window._cf_chl_opt||document.querySelector('script[src*=\"/cdn-cgi/challenge-platform/\"],iframe[src*=\"challenges.cloudflare.com\"],#challenge-error-text,#challenge-running,.cf-turnstile'));"
                                        + "var icf=Boolean(document.querySelector('iframe[src*=\"challenges.cloudflare.com\"],.cf-turnstile,input[name=\"cf-turnstile-response\"]'));"
                                        + "return JSON.stringify({t:document.title||'',l:h.length,s:clean.slice(0,8000),rs:document.readyState||'',cf:cf,icf:icf});})()",
                                new ValueCallback<String>() {
                                    @Override
                                    public void onReceiveValue(String value) {
                                        if (settled.get()) return;
                                        boolean looksPassed = false;
                                        boolean interactive = false;
                                        try {
                                            if (value != null && !"null".equals(value)) {
                                                Object parsed = new JSONTokener(value).nextValue();
                                                String jsonStr = parsed instanceof String ? (String) parsed : value;
                                                JSONObject obj = new JSONObject(jsonStr);
                                                String t = obj.optString("t", "");
                                                int len = obj.optInt("l", 0);
                                                String snippet = obj.optString("s", "");
                                                String rs = obj.optString("rs", "");
                                                boolean domCf = obj.optBoolean("cf", false);
                                                boolean domIcf = obj.optBoolean("icf", false);
                                                boolean isChal = domCf || looksLikeChallengePage(t, snippet);
                                                if (len > 350 && !isChal && ("complete".equals(rs) || "interactive".equals(rs) || elapsed > 900)) {
                                                    looksPassed = true;
                                                } else if (elapsed > 1800 && (domIcf || looksLikeInteractiveChallenge(snippet))) {
                                                    interactive = true;
                                                }
                                            }
                                        } catch (Exception ignored) {
                                            // keep polling
                                        }

                                        if (looksPassed) {
                                            wv.evaluateJavascript(
                                                    "(function(){return document.documentElement?document.documentElement.outerHTML:'';})()",
                                                    fullHtmlReader
                                            );
                                            return;
                                        }

                                        if (interactive) {
                                            if (!settled.compareAndSet(false, true)) return;
                                            if (pollHolder[0] != null) mainHandler.removeCallbacks(pollHolder[0]);
                                            if (timeoutHolder[0] != null) mainHandler.removeCallbacks(timeoutHolder[0]);
                                            String cookies = readCookiesForUrl(currentUrl);
                                            destroyHiddenWebView(wv);
                                            JSObject ret = new JSObject();
                                            ret.put("ok", false);
                                            ret.put("url", currentUrl);
                                            ret.put("status", 403);
                                            ret.put("html", "");
                                            ret.put("cookies", cookies);
                                            ret.put("userAgent", chosenUa);
                                            ret.put("interactiveChallenge", true);
                                            ret.put("error", "interactive_challenge");
                                            call.resolve(ret);
                                            return;
                                        }

                                        if (pollHolder[0] != null && !settled.get()) {
                                            mainHandler.postDelayed(pollHolder[0], 260L);
                                        }
                                    }
                                }
                        );
                    }
                };

                timeoutHolder[0] = new Runnable() {
                    @Override
                    public void run() {
                        if (settled.get()) return;
                        if (pollHolder[0] != null) mainHandler.removeCallbacks(pollHolder[0]);
                        final String currentUrl = wv.getUrl() != null ? wv.getUrl() : targetUrl;
                        wv.evaluateJavascript(
                                "(function(){var h=document.documentElement?document.documentElement.outerHTML:'';"
                                        + "var clean=h.replace(/data:image\\/[^\"'\\s>]+/gi,'data:img');"
                                        + "var cf=Boolean(window._cf_chl_opt||document.querySelector('script[src*=\"/cdn-cgi/challenge-platform/\"],iframe[src*=\"challenges.cloudflare.com\"],#challenge-error-text,#challenge-running,.cf-turnstile'));"
                                        + "var icf=Boolean(document.querySelector('iframe[src*=\"challenges.cloudflare.com\"],.cf-turnstile,input[name=\"cf-turnstile-response\"]'));"
                                        + "return JSON.stringify({t:document.title||'',h:h,s:clean.slice(0,8000),cf:cf,icf:icf});})()",
                                new ValueCallback<String>() {
                                    @Override
                                    public void onReceiveValue(String value) {
                                        if (!settled.compareAndSet(false, true)) return;
                                        String html = "";
                                        String t = "";
                                        String cleanSnippet = "";
                                        boolean domCf = false;
                                        boolean domIcf = false;
                                        try {
                                            if (value != null && !"null".equals(value)) {
                                                Object parsed = new JSONTokener(value).nextValue();
                                                String jsonStr = parsed instanceof String ? (String) parsed : value;
                                                JSONObject obj = new JSONObject(jsonStr);
                                                t = obj.optString("t", "");
                                                html = obj.optString("h", "");
                                                cleanSnippet = obj.optString("s", "");
                                                domCf = obj.optBoolean("cf", false);
                                                domIcf = obj.optBoolean("icf", false);
                                            }
                                        } catch (Exception ignored) {
                                            // ignore
                                        }
                                        if (cleanSnippet.isEmpty() && !html.isEmpty()) {
                                            cleanSnippet = html.replaceAll("data:image/[^\"'\\s>]+", "data:img");
                                            cleanSnippet = cleanSnippet.substring(0, Math.min(cleanSnippet.length(), 8000));
                                        }
                                        String cookies = readCookiesForUrl(currentUrl);
                                        if (cookies.isEmpty()) cookies = readCookiesForUrl(targetUrl);
                                        destroyHiddenWebView(wv);
                                        boolean isChal = domCf || looksLikeChallengePage(t, cleanSnippet);
                                        boolean ok = html.length() > 350 && !isChal;
                                        JSObject ret = new JSObject();
                                        ret.put("ok", ok);
                                        ret.put("url", currentUrl);
                                        ret.put("status", ok ? 200 : 408);
                                        ret.put("html", ok ? html : "");
                                        ret.put("cookies", cookies);
                                        ret.put("userAgent", chosenUa);
                                        ret.put("interactiveChallenge", domIcf || looksLikeInteractiveChallenge(cleanSnippet));
                                        if (!ok) {
                                            ret.put("error", isChal ? "challenge_timeout" : "timeout");
                                        }
                                        call.resolve(ret);
                                    }
                                }
                        );
                    }
                };

                mainHandler.postDelayed(pollHolder[0], 300L);
                mainHandler.postDelayed(timeoutHolder[0], timeoutMs);
            }
        });
    }

    private static String extractRegistrableDomainForSniff(String urlOrHost) {
        if (urlOrHost == null || urlOrHost.trim().isEmpty()) return "";
        String host = urlOrHost.trim().toLowerCase(Locale.ROOT);
        try {
            if (host.startsWith("http://") || host.startsWith("https://")) {
                Uri u = Uri.parse(host);
                host = u.getHost() != null ? u.getHost().toLowerCase(Locale.ROOT) : "";
            } else {
                int slash = host.indexOf('/');
                if (slash >= 0) host = host.substring(0, slash);
                int colon = host.indexOf(':');
                if (colon >= 0) host = host.substring(0, colon);
            }
        } catch (Exception ignored) {
            return "";
        }
        if (host.startsWith("www.")) host = host.substring(4);
        String[] parts = host.split("\\.");
        if (parts.length <= 2) return host;
        String lastTwo = parts[parts.length - 2] + "." + parts[parts.length - 1];
        if (parts.length >= 3 && (lastTwo.equals("co.uk") || lastTwo.equals("com.cn") || lastTwo.equals("co.jp") || lastTwo.equals("com.tw") || lastTwo.equals("com.hk"))) {
            return parts[parts.length - 3] + "." + lastTwo;
        }
        return lastTwo;
    }

    private static boolean isSameRootDomainForSniff(String aUrl, String bUrl) {
        String a = extractRegistrableDomainForSniff(aUrl);
        String b = extractRegistrableDomainForSniff(bUrl);
        return !a.isEmpty() && a.equals(b);
    }

    private static boolean isSafeChallengeHostForSniff(String rawUrl) {
        try {
            Uri u = Uri.parse(rawUrl);
            String h = u.getHost() != null ? u.getHost().toLowerCase(Locale.ROOT) : "";
            return h.contains("cloudflare.com")
                    || h.contains("challenges.cloudflare")
                    || h.contains("hcaptcha.com")
                    || h.contains("recaptcha.net")
                    || h.endsWith("gstatic.com")
                    || h.contains("ddos-guard.net");
        } catch (Exception ignored) {
            return false;
        }
    }

    static void savePlayerGestureHint(Context ctx, String pageUrl, JSONObject hint) {
        if (ctx == null || hint == null) return;
        String domain = extractRegistrableDomainForSniff(pageUrl);
        if (domain.isEmpty()) return;
        try {
            double nx = hint.optDouble("nx", -1.0);
            double ny = hint.optDouble("ny", -1.0);
            if (!(nx >= 0.01 && nx <= 0.99 && ny >= 0.01 && ny <= 0.99)) return;
            JSONObject safe = new JSONObject();
            String kind = hint.optString("kind", "viewport");
            safe.put("kind", kind);
            safe.put("nx", Math.round(nx * 10000.0) / 10000.0);
            safe.put("ny", Math.round(ny * 10000.0) / 10000.0);
            double relX = hint.optDouble("relX", -1.0);
            double relY = hint.optDouble("relY", -1.0);
            if (relX >= 0.0 && relX <= 1.0 && relY >= 0.0 && relY <= 1.0) {
                safe.put("relX", Math.round(relX * 10000.0) / 10000.0);
                safe.put("relY", Math.round(relY * 10000.0) / 10000.0);
            }
            if ("iframe".equals(kind)) {
                int idx = hint.optInt("iframeIdx", -1);
                if (idx >= 0 && idx < 20) safe.put("iframeIdx", idx);
                String srcHost = hint.optString("srcHost", "").trim().toLowerCase(Locale.ROOT);
                if (!srcHost.isEmpty() && srcHost.length() <= 120) safe.put("srcHost", srcHost);
                String sel = hint.optString("selector", "").trim();
                if (!sel.isEmpty() && sel.length() <= 240) safe.put("selector", sel);
            } else if ("selector".equals(kind)) {
                String sel = hint.optString("selector", "").trim();
                if (!sel.isEmpty() && sel.length() <= 240) safe.put("selector", sel);
            }
            String pathSel = hint.optString("pathSelector", "").trim();
            if (!pathSel.isEmpty() && pathSel.length() <= 320) safe.put("pathSelector", pathSel);
            double docX = hint.optDouble("docX", -1.0);
            double docY = hint.optDouble("docY", -1.0);
            double docW = hint.optDouble("docW", -1.0);
            double docH = hint.optDouble("docH", -1.0);
            if (docX >= 0.0 && docY >= 0.0) {
                safe.put("docX", Math.round(docX * 10.0) / 10.0);
                safe.put("docY", Math.round(docY * 10.0) / 10.0);
                if (docW > 0.0) safe.put("docW", Math.round(docW));
                if (docH > 0.0) safe.put("docH", Math.round(docH));
            }
            if (hint.has("steps")) {
                JSONArray rawSteps = hint.optJSONArray("steps");
                if (rawSteps != null && rawSteps.length() > 0) {
                    JSONArray safeSteps = new JSONArray();
                    int limit = Math.min(rawSteps.length(), 4);
                    for (int si = 0; si < limit; si++) {
                        JSONObject st = rawSteps.optJSONObject(si);
                        if (st == null) continue;
                        double snx = st.optDouble("nx", -1.0);
                        double sny = st.optDouble("ny", -1.0);
                        if (!(snx >= 0.01 && snx <= 0.99 && sny >= 0.01 && sny <= 0.99)) continue;
                        JSONObject sc = new JSONObject();
                        sc.put("kind", st.optString("kind", "viewport"));
                        sc.put("nx", Math.round(snx * 10000.0) / 10000.0);
                        sc.put("ny", Math.round(sny * 10000.0) / 10000.0);
                        double srx = st.optDouble("relX", -1.0);
                        double sry = st.optDouble("relY", -1.0);
                        if (srx >= 0.0 && srx <= 1.0 && sry >= 0.0 && sry <= 1.0) {
                            sc.put("relX", Math.round(srx * 10000.0) / 10000.0);
                            sc.put("relY", Math.round(sry * 10000.0) / 10000.0);
                        }
                        String sSel = st.optString("selector", "").trim();
                        if (!sSel.isEmpty() && sSel.length() <= 240) sc.put("selector", sSel);
                        String sPath = st.optString("pathSelector", "").trim();
                        if (!sPath.isEmpty() && sPath.length() <= 320) sc.put("pathSelector", sPath);
                        String sHost = st.optString("srcHost", "").trim().toLowerCase(Locale.ROOT);
                        if (!sHost.isEmpty() && sHost.length() <= 120) sc.put("srcHost", sHost);
                        int sIdx = st.optInt("iframeIdx", -1);
                        if (sIdx >= 0 && sIdx < 20) sc.put("iframeIdx", sIdx);
                        double sdx = st.optDouble("docX", -1.0);
                        double sdy = st.optDouble("docY", -1.0);
                        if (sdx >= 0.0 && sdy >= 0.0) {
                            sc.put("docX", Math.round(sdx * 10.0) / 10.0);
                            sc.put("docY", Math.round(sdy * 10.0) / 10.0);
                            double sdw = st.optDouble("docW", -1.0);
                            if (sdw > 0.0) sc.put("docW", Math.round(sdw));
                        }
                        safeSteps.put(sc);
                    }
                    if (safeSteps.length() > 0) safe.put("steps", safeSteps);
                }
            }
            safe.put("updatedAt", System.currentTimeMillis());

            SharedPreferences prefs = ctx.getApplicationContext()
                    .getSharedPreferences(GESTURE_PREFS_NAME, Context.MODE_PRIVATE);
            SharedPreferences.Editor editor = prefs.edit();
            Map<String, ?> all = prefs.getAll();
            if (all != null && all.size() >= MAX_SAVED_GESTURE_HOSTS && !prefs.contains(domain)) {
                String oldestKey = null;
                long oldestTs = Long.MAX_VALUE;
                for (Map.Entry<String, ?> entry : all.entrySet()) {
                    try {
                        Object v = entry.getValue();
                        if (v instanceof String) {
                            JSONObject o = new JSONObject((String) v);
                            long ts = o.optLong("updatedAt", 0L);
                            if (ts < oldestTs) {
                                oldestTs = ts;
                                oldestKey = entry.getKey();
                            }
                        }
                    } catch (Exception ignored) {
                        oldestKey = entry.getKey();
                        break;
                    }
                }
                if (oldestKey != null) editor.remove(oldestKey);
            }
            editor.putString(domain, safe.toString()).commit();
        } catch (Exception ignored) {
            // ignore gesture save errors
        }
    }

    static JSONObject loadPlayerGestureHint(Context ctx, String pageUrl) {
        if (ctx == null) return null;
        String domain = extractRegistrableDomainForSniff(pageUrl);
        if (domain.isEmpty()) return null;
        try {
            SharedPreferences prefs = ctx.getApplicationContext()
                    .getSharedPreferences(GESTURE_PREFS_NAME, Context.MODE_PRIVATE);
            String raw = prefs.getString(domain, null);
            if (raw == null || raw.isEmpty()) return null;
            return new JSONObject(raw);
        } catch (Exception ignored) {
            return null;
        }
    }

    static boolean clearPlayerGestureHint(Context ctx, String pageUrlOrDomain) {
        if (ctx == null) return false;
        String domain = extractRegistrableDomainForSniff(pageUrlOrDomain);
        String rawTrim = pageUrlOrDomain != null ? pageUrlOrDomain.trim().toLowerCase(Locale.ROOT) : "";
        if (domain.isEmpty() && rawTrim.isEmpty()) return false;
        try {
            SharedPreferences prefs = ctx.getApplicationContext()
                    .getSharedPreferences(GESTURE_PREFS_NAME, Context.MODE_PRIVATE);
            Map<String, ?> all = prefs.getAll();
            SharedPreferences.Editor editor = prefs.edit();
            boolean removedAny = false;
            if (!domain.isEmpty() && prefs.contains(domain)) {
                editor.remove(domain);
                removedAny = true;
            }
            if (!rawTrim.isEmpty() && prefs.contains(rawTrim)) {
                editor.remove(rawTrim);
                removedAny = true;
            }
            if (all != null && !domain.isEmpty()) {
                for (String key : all.keySet()) {
                    if (key == null) continue;
                    String keyNorm = extractRegistrableDomainForSniff(key);
                    if (domain.equals(keyNorm) || key.equalsIgnoreCase(domain)) {
                        editor.remove(key);
                        removedAny = true;
                    }
                }
            }
            if (removedAny) {
                editor.commit();
            }
            return removedAny;
        } catch (Exception ignored) {
            return false;
        }
    }

    static int clearAllPlayerGestureHints(Context ctx) {
        if (ctx == null) return 0;
        try {
            SharedPreferences prefs = ctx.getApplicationContext()
                    .getSharedPreferences(GESTURE_PREFS_NAME, Context.MODE_PRIVATE);
            Map<String, ?> all = prefs.getAll();
            int count = all != null ? all.size() : 0;
            if (count > 0) {
                prefs.edit().clear().commit();
            }
            return count;
        } catch (Exception ignored) {
            return 0;
        }
    }

    static JSONArray listAllPlayerGestureHints(Context ctx) {
        JSONArray result = new JSONArray();
        if (ctx == null) return result;
        try {
            SharedPreferences prefs = ctx.getApplicationContext()
                    .getSharedPreferences(GESTURE_PREFS_NAME, Context.MODE_PRIVATE);
            Map<String, ?> all = prefs.getAll();
            if (all == null || all.isEmpty()) return result;
            List<JSONObject> rows = new ArrayList<>();
            for (Map.Entry<String, ?> entry : all.entrySet()) {
                Object val = entry.getValue();
                if (!(val instanceof String)) continue;
                try {
                    JSONObject obj = new JSONObject((String) val);
                    obj.put("domain", entry.getKey());
                    rows.add(obj);
                } catch (Exception ignored) {
                    // skip corrupted entry
                }
            }
            Collections.sort(rows, new Comparator<JSONObject>() {
                @Override
                public int compare(JSONObject a, JSONObject b) {
                    long ta = a.optLong("updatedAt", 0L);
                    long tb = b.optLong("updatedAt", 0L);
                    return tb > ta ? 1 : (tb < ta ? -1 : 0);
                }
            });
            for (JSONObject row : rows) {
                result.put(row);
            }
        } catch (Exception ignored) {
            // ignore list errors
        }
        return result;
    }

    public interface NativeSniffCallback {
        void onComplete(JSONObject result);
    }

    private static void dispatchRealTapStatic(
            final WebView wv,
            final float tapX,
            final float tapY,
            final AtomicBoolean settled,
            final boolean[] tapInFlightRef
    ) {
        if (wv == null || settled.get() || tapInFlightRef[0]) return;
        tapInFlightRef[0] = true;
        final long downTime = SystemClock.uptimeMillis();
        try {
            MotionEvent down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, tapX, tapY, 0);
            down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            wv.dispatchTouchEvent(down);
            down.recycle();
        } catch (Exception ignored) {
            tapInFlightRef[0] = false;
            return;
        }
        sMainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!settled.get()) {
                        long upTime = SystemClock.uptimeMillis();
                        if (upTime <= downTime) upTime = downTime + 1L;
                        MotionEvent up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, tapX, tapY, 0);
                        up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                        wv.dispatchTouchEvent(up);
                        up.recycle();
                    }
                } catch (Exception ignored) {
                    // ignore synthetic touch up errors
                } finally {
                    tapInFlightRef[0] = false;
                }
            }
        }, 65L);
    }

    private void dispatchRealTap(
            final WebView wv,
            final float tapX,
            final float tapY,
            final AtomicBoolean settled,
            final boolean[] tapInFlightRef
    ) {
        dispatchRealTapStatic(wv, tapX, tapY, settled, tapInFlightRef);
    }

    /**
     * Loads a detail/player page inside a hidden Chromium WebView, intercepts network stream
     * requests (.m3u8/.mp4/.mpd/hls), neutralizes popunders/transparent ad overlays, mutes
     * media, triggers autoplay, and returns captured stream candidates compatible with BrowserSniffResult.
     */
    @SuppressLint("SetJavaScriptEnabled")
    @PluginMethod
    public void sniffPlayback(final PluginCall call) {
        final String targetUrl = call.getString("url", "");
        if (!isAllowedHttpUrl(targetUrl)) {
            call.reject("Only http/https URLs are allowed");
            return;
        }
        final String uaMode = call.getString("ua", "mobile");
        final String cookieHeader = call.getString("cookie", "");
        final String referer = sanitizeHeaderValue(call.getString("referer", ""));
        final int requestedTimeout = call.getInt("timeoutMs", 12500);
        final boolean useProxy = call.getBoolean("useProxy", true);
        sniffPlaybackForNative(
                getActivity(),
                targetUrl,
                referer,
                uaMode,
                cookieHeader,
                useProxy,
                requestedTimeout,
                new NativeSniffCallback() {
                    @Override
                    public void onComplete(JSONObject result) {
                        try {
                            call.resolve(JSObject.fromJSONObject(result != null ? result : new JSONObject()));
                        } catch (Exception e) {
                            JSObject fallback = new JSObject();
                            fallback.put("used", false);
                            fallback.put("available", false);
                            fallback.put("error", e.getMessage());
                            fallback.put("capturedApis", new JSArray());
                            fallback.put("streams", new JSArray());
                            fallback.put("logs", new JSArray());
                            call.resolve(fallback);
                        }
                    }
                }
        );
    }

    @SuppressLint("SetJavaScriptEnabled")
    public static void sniffPlaybackForNative(
            final Activity activity,
            final String rawTargetUrl,
            final String rawReferer,
            final String rawUaMode,
            final String rawCookieHeader,
            final boolean useProxy,
            final int requestedTimeout,
            final NativeSniffCallback callback
    ) {
        final String targetUrl = rawTargetUrl != null ? rawTargetUrl.trim() : "";
        final String uaMode = rawUaMode != null ? rawUaMode : "mobile";
        final String chosenUa = "desktop".equalsIgnoreCase(uaMode) ? DESKTOP_UA : MOBILE_UA;
        final String cookieHeader = rawCookieHeader != null ? rawCookieHeader : "";
        final String referer = sanitizeHeaderValue(rawReferer != null ? rawReferer : "");
        final int timeoutMs = Math.max(5000, Math.min(22000, requestedTimeout > 0 ? requestedTimeout : 13500));

        if (!isAllowedHttpUrl(targetUrl) || activity == null || activity.isFinishing()) {
            JSONObject ret = new JSONObject();
            try {
                ret.put("used", false);
                ret.put("available", false);
                ret.put("error", !isAllowedHttpUrl(targetUrl) ? "invalid_url" : "activity_unavailable");
                ret.put("capturedApis", new JSONArray());
                ret.put("streams", new JSONArray());
                ret.put("logs", new JSONArray());
            } catch (Exception ignored) {}
            if (callback != null) callback.onComplete(ret);
            return;
        }
        final Context appCtx = activity.getApplicationContext();
        NativeStore.INSTANCE.loadAdFilterConfig(appCtx);
        ProxyRouter.ensureWebViewPolicyForUrl(appCtx, targetUrl, useProxy);

        final JSONObject savedGestureHint = loadPlayerGestureHint(appCtx, targetUrl);
        final String savedGestureJs = savedGestureHint != null ? savedGestureHint.toString() : "null";

        final String sniffBootstrapJs =
                "(function(){"
                + "try{"
                + "if(typeof window.__sfSavedGesture==='undefined')window.__sfSavedGesture=" + savedGestureJs + ";"
                + "if(!window.__sfCapturedStreams)window.__sfCapturedStreams=[];"
                + "if(!window.__sfCapturedApis)window.__sfCapturedApis=[];"
                + "if(!window.__sfCapturedEmbeds)window.__sfCapturedEmbeds=[];"
                + "if(!window.__sfPopupShield){"
                + "  window.__sfPopupShield=true;"
                + "  var noop=function(){};"
                + "  var fakeWin=function(u){return{closed:false,close:noop,focus:noop,blur:noop,postMessage:noop,document:{write:noop,writeln:noop,close:noop,open:noop},location:{href:String(u||''),replace:noop,assign:noop}};};"
                + "  try{window.open=function(u){return fakeWin(u);};}catch(e){}"
                + "  try{Object.defineProperty(window,'open',{configurable:true,writable:true,value:function(u){return fakeWin(u);}});}catch(e){}"
                + "}"
                + "var cfDetected=Boolean(window._cf_chl_opt||document.querySelector('script[src*=\"/cdn-cgi/challenge-platform/\"],iframe[src*=\"challenges.cloudflare.com\"],#challenge-error-text,#challenge-running,.cf-turnstile,input[name=\"cf-turnstile-response\"]'));"
                + "var pat=/(?:\\.m3u8|\\.mp4|\\.mpd|\\.m4v|\\.mov|\\.webm|\\/hls\\d*\\/|\\/m3u8\\/|\\/get_video|\\/videoplayback|\\/v\\/eyJ|(?:f4splay|f4scdn|f4jav)\\.[^\\/]+\\/u\\/[^\\/?#]+|\\/u\\/[a-zA-Z0-9_-]{6,}\\/\\d+(?:[\\/?#]|$)|(?:playlist|master|index|chunklist|mono)[^\\/?#]*\\.txt)(?:[\\/?#&=]|$)/i;"
                + "var skip=/(?:\\.(?:jpe?g|png|gif|webp|svg|ico|css|js|woff2?|ttf)(?:[?#]|$)|:\\/\\/(?:sample|preview|trailer|ads?)\\.|(?:^|[./])(?:playhubconnect|chnsrv|exosrv|onclkds|a-ads|ad-maven|propellerads|galaksion|monetag|richads|kadam|evadav|pushub|adcash|bidvertiser|zeropark|plugrush|trafficstars|trafficfactory|adxpansion|adnium|popmyads|clickaine|syndication|saawsedge|stripcdn|doppiocdn|chaturbate|mmcdn|bongacams|livejasmin|camwhores|myfreecams|streamate|camsoda|flirt4free|imlive|xlovecam|xhamsterlive|exoclick|tsyndicate|juicyads|trafficjunky|popads|popcash|clickadu|adsterra|hilltopads|magsrv|realsrv|smartpop)\\.|\\/hls\\/\\d{6,}\\/master\\/|\\/(?:previews?|trailers?|thumbs?|samples?|banners?|preroll|pre-roll|vast|vpaid|ima3?|ssp|rtb|openrtb|adx|bid|prebid|adserver|ad[-_]?video|video[-_]?ad|pop[-_]?video|gif[-_]?video|floating[-_]?ad|autoplay[-_]?ad|promo[-_]?video|popunder|ads?|promo|sponsors?|creatives?|campaigns?|floating)\\/|doubleclick|googlesyndication|analytics|[_-](?:preview|trailer|sample|teaser|demo|ad\\d*|promo|banner)\\.(?:mp4|m3u8|webm|ts)(?:[?#]|$))/i;"
                + "var embedSkip=/(?:google|doubleclick|facebook|twitter|disqus|ads|analytics|recaptcha|challenges\\.cloudflare|t\\.me\\/|telegram\\.|discord\\.|chnsrv|exosrv|syndication|onclkds|propellerads|monetag|exoclick|tsyndicate|juicyads|trafficjunky|popads|adsterra|hilltopads|magsrv|realsrv)/i;"
                + "var primaryPlaySel='#start,[id=\"start\"],[id*=\"start-btn\"],[class*=\"start-btn\"],[style*=\"play.png\"],[style*=\"play.svg\"],[style*=\"play.webp\"],[style*=\"play.gif\"],[data-plyr=\"play\"],.plyr__control--overlaid,.plyr__poster,.dplayer-play-icon,.dplayer-mobile-play,.art-icon-state,.art-layer-play,.clappr-play-button,.fp-play,.vjs-big-play-button,.jw-display-icon-container,.ec-play,.fed-play,.play-btn,.play-button,.btn-play,.video-play,.play-overlay,.player-cover,.video-cover,[class*=\"play-icon\"],[class*=\"play-btn\"],[class*=\"btn-play\"],[class*=\"video-play\"],[class*=\"big-play\"],[class*=\"playButton\"],[class*=\"play-layer\"],button[class*=\"play\"],a[class*=\"play\"],[data-action=\"play\"],#play,[role=\"button\"][aria-label*=\"play\" i],[role=\"button\"][aria-label*=\"播放\"],[title*=\"播放\"],button[aria-label*=\"Play\"],button[aria-label*=\"play\"],button[aria-label*=\"播放\"]';"
                + "var fallbackSourceSel='.dooplay_player_option,ul#playeroptionsul li,[id^=\"option-\"],[data-post][data-nume],ul.tabs li a,.tab-btn,[onclick*=\"play(\" i],.switch-source,.server-item,.mirror-btn,.btn-server,.server-btn,.btn-player,.player-item,.list-server a,.list-server button,#list-server a,#list-server button,.episode-item a,[data-player],[data-embed],[data-server],[data-mirror],[data-source],[data-film],[data-episode],a[data-id].btn,button[data-id]';"
                + "var boxSel='#start,#a1,[style*=\"play.png\"],[style*=\"play.svg\"],.MacPlayer,.myui-player,.stui-player,.art-video-player,.plyr,.video-js,.dplayer,.artplayer-app,.jwplayer,[class*=\"player-wrap\"],[class*=\"video-box\"],[class*=\"video-player\"],[class*=\"player-container\"],[id*=\"player\"],video';"
                + "function fireClick(el,win){try{var w=win||window;try{if(el.scrollIntoView)el.scrollIntoView({block:'center',inline:'center'});}catch(e){}var r=el.getBoundingClientRect();var cx=r.left+Math.max(1,r.width)/2;var cy=r.top+Math.max(1,r.height)/2;['pointerdown','mousedown','pointerup','mouseup','click'].forEach(function(ev){try{if(ev.indexOf('pointer')===0&&typeof w.PointerEvent==='function'){el.dispatchEvent(new w.PointerEvent(ev,{bubbles:true,cancelable:true,clientX:cx,clientY:cy,view:w}));}else{el.dispatchEvent(new w.MouseEvent(ev,{bubbles:true,cancelable:true,clientX:cx,clientY:cy,view:w}));}}catch(e){}});try{if(typeof el.click==='function')el.click();}catch(e){}}catch(e){}}"
                + "function toNormTap(x,y,kind,label){"
                + "  var vv=window.visualViewport;"
                + "  var vw=Math.max(1,(vv&&vv.width)||window.innerWidth||document.documentElement.clientWidth||360);"
                + "  var vh=Math.max(1,(vv&&vv.height)||window.innerHeight||document.documentElement.clientHeight||640);"
                + "  var ox=(vv&&typeof vv.offsetLeft==='number')?vv.offsetLeft:0;"
                + "  var oy=(vv&&typeof vv.offsetTop==='number')?vv.offsetTop:0;"
                + "  var nx=Math.max(0.02,Math.min(0.98,(x-ox)/vw));"
                + "  var ny=Math.max(0.02,Math.min(0.98,(y-oy)/vh));"
                + "  return{nx:nx,ny:ny,kind:kind||'auto',label:label||''};"
                + "}"
                + "function scanUrlParamsForStream(rawUrl,lbl,baseHref){"
                + "  if(!rawUrl||typeof rawUrl!=='string')return;"
                + "  try{"
                + "    var u=new URL(rawUrl,baseHref||location.href);"
                + "    ['url','v','src','m3u8','mp4','play','file','stream'].forEach(function(k){"
                + "      var val=u.searchParams.get(k);if(!val)return;"
                + "      var cur=val;"
                + "      for(var p=0;p<2;p++){if(/^https?:\\/\\//i.test(cur)&&pat.test(cur)){addStream(cur,'',lbl||'WebView 参数直链','',baseHref);break;}try{var dec=decodeURIComponent(cur);if(dec===cur)break;cur=dec;}catch(e){break;}}"
                + "    });"
                + "  }catch(e){}"
                + "}"
                + "function addEmbed(u){"
                + "  if(!u||typeof u!=='string')return;"
                + "  var m=u.match(/<iframe[^>]+src=[\"']([^\"']+)[\"']/i);"
                + "  if(m&&m[1])u=m[1];"
                + "  u=u.trim();if(!u||u.indexOf('about:')===0||u.indexOf('javascript:')===0)return;"
                + "  try{u=new URL(u,location.href).href;}catch(e){return;}"
                + "  if(!/^https?:\\/\\//i.test(u)||embedSkip.test(u)||u===location.href)return;"
                + "  scanUrlParamsForStream(u,'WebView Iframe 参数直链',location.href);"
                + "  if(window.__sfCapturedEmbeds.indexOf(u)<0&&window.__sfCapturedEmbeds.length<12)window.__sfCapturedEmbeds.push(u);"
                + "}"
                + "function isLikelyAdVideoEl(el,win){"
                + "  if(!el)return false;"
                + "  try{"
                + "    var v=el.tagName==='VIDEO'?el:(el.closest&&el.closest('video'));"
                + "    var target=v||el;"
                + "    var ancLink=target.closest&&target.closest('a[href]');"
                + "    if(ancLink){var al=ancLink.getAttribute('href')||'';if(ancLink.target==='_blank'||(/^https?:\\/\\//i.test(al)&&al.indexOf(location.host)<0))return true;}"
                + "    var hasCtrl=Boolean(v&&(v.hasAttribute('controls')||(v.closest&&v.closest('.plyr,.video-js,.dplayer,.artplayer-app,.jwplayer,.MacPlayer,.myui-player,.stui-player,#player'))));"
                + "    var p=target,depth=0;"
                + "    var adClsRe=/(?:^|[-_\\s])(?:ad|ads|adv|advert|banner|promo|sponsor|floating-?ad|ad-?widget|pop|popup|popunder|overlay-?ad|side-?bar|sticky-?ad|casino|betting|app-?dl|tg-?ad|creative|livecam|cam-?ad|interstitial|preroll|vjs-ad|ima-ad)(?:$|[-_\\s\\d])/i;"
                + "    while(p&&depth<6){var idc=((p.id||'')+' '+(typeof p.className==='string'?p.className:''));if(adClsRe.test(idc))return true;if(" + (sFilterDynamicOverlays ? "true" : "false") + "&&!hasCtrl&&win&&win.getComputedStyle){try{var pcs=win.getComputedStyle(p);if((pcs.position==='fixed'||pcs.position==='sticky')&&depth<4){var pr=p.getBoundingClientRect();if(pr.width>0&&pr.height>0&&(pr.width<win.innerWidth*0.65||pr.height<win.innerHeight*0.45))return true;}}catch(e){}}p=p.parentElement;depth++;}"
                + "    if(v){"
                + "      var d=Number(v.duration);"
                + "      if(" + (sTinyAdDurationSec > 0.0 ? "true" : "false") + "&&isFinite(d)&&d>0&&d<" + ((int) Math.round(sTinyAdDurationSec)) + ")return true;"
                + "      if(" + (sFilterDynamicOverlays ? "true" : "false") + "&&!hasCtrl&&v.hasAttribute('loop')&&(v.hasAttribute('muted')||v.muted)&&v.hasAttribute('autoplay'))return true;"
                + "      var r=v.getBoundingClientRect();if(" + (sFilterDynamicOverlays ? "true" : "false") + "&&r.width>0&&r.height>0&&(r.width<220||r.height<130)&&!hasCtrl)return true;"
                + "    }"
                + "  }catch(e){}"
                + "  return false;"
                + "}"
                + "function addStream(u,t,lbl,kind,baseHref,extraMeta){"
                + "  if(!u||typeof u!=='string')return;"
                + "  u=u.trim();if(!/^https?:\\/\\//i.test(u))return;"
                + "  if(kind!=='extm3u'&&skip.test(u))return;"
                + "  var hlsUrl=/(?:\\.m3u8|\\/hls\\d*\\/|\\/v\\/eyJ|(?:f4splay|f4scdn|f4jav)\\.[^\\/]+\\/u\\/[^\\/?#]+|\\/u\\/[a-zA-Z0-9_-]{6,}\\/\\d+(?:[\\/?#]|$)|(?:playlist|master|index|chunklist|mono)[^\\/?#]*\\.txt)(?:[\\/?#]|$)/i.test(u);"
                + "  var dashUrl=/\\.mpd(?:[\\/?#]|$)/i.test(u);"
                + "  var st=t||(kind==='extm3u'||hlsUrl?'hls':(dashUrl?'dash':'mp4'));"
                + "  var refBase=baseHref||location.href;"
                + "  var refOrigin=location.origin;try{refOrigin=new URL(refBase).origin;}catch(e){}"
                + "  var keepRef=(/^https?:\\/\\//i.test(refBase)&&refBase!==u)?refBase:(refOrigin+'/');"
                + "  var rec={streamUrl:u,streamType:st,referer:keepRef,origin:refOrigin,serverLabel:lbl||'WebView DOM/API 捕流'};"
                + "  if(kind)rec.sniffKind=kind;"
                + "  if(extraMeta&&extraMeta.adSuspect)rec.adSuspect=true;"
                + "  if(extraMeta&&typeof extraMeta.durationSec==='number'&&isFinite(extraMeta.durationSec)&&extraMeta.durationSec>0)rec.durationSec=Math.round(extraMeta.durationSec*10)/10;"
                + "  window.__sfCapturedStreams.push(rec);"
                + "}"
                + "function looksLikeExtM3u(txt){"
                + "  if(!txt||typeof txt!=='string')return false;"
                + "  var head=txt.replace(/^\\uFEFF/,'').trimStart();"
                + "  return head.indexOf('#EXTM3U')===0;"
                + "}"
                + "function scanObj(o,d,baseHref){"
                + "  if(!o||d>4)return;"
                + "  if(typeof o==='string'){if(pat.test(o))addStream(o,'','WebView JSON 抓流','',baseHref);else if(/<iframe/i.test(o))addEmbed(o);return;}"
                + "  if(Array.isArray(o)){for(var i=0;i<o.length&&i<20;i++)scanObj(o[i],d+1,baseHref);return;}"
                + "  if(typeof o==='object'){"
                + "    var ks=Object.keys(o);"
                + "    for(var i=0;i<ks.length&&i<40;i++){"
                + "      var k=ks[i],v=o[k];"
                + "      if(typeof v==='string'&&/^(?:embed_url|embed|iframe|iframe_url|player_url)$/i.test(k)){addEmbed(v);}"
                + "      if(typeof v==='string'&&(/^https?:\\/\\//i.test(v))&&(pat.test(v)||/^(?:streaming_url|stream_url|hls|hls_url|m3u8|m3u8_url|video_url|play_url|file|src|url)$/i.test(k))){"
                + "        var isHlsHint=/m3u8|hls/i.test(k)||/(?:\\.m3u8|\\/hls\\d*\\/)/i.test(v);"
                + "        var isMp4Hint=/mp4|download|file_url/i.test(k)||/(?:\\.mp4|\\/(?:download|file)\\/)/i.test(v);"
                + "        addStream(v,isHlsHint?'hls':(isMp4Hint?'mp4':''),'WebView API JSON 抓流','',baseHref);"
                + "      }else{scanObj(v,d+1,baseHref);}"
                + "    }"
                + "  }"
                + "}"
                + "function sniffHeadBytes(ab){"
                + "  try{if(!ab||ab.byteLength<7)return '';"
                + "  var u8=new Uint8Array(ab,0,Math.min(128,ab.byteLength));"
                + "  var i=0;if(u8.length>=3&&u8[0]===0xEF&&u8[1]===0xBB&&u8[2]===0xBF)i=3;"
                + "  while(i<u8.length&&(u8[i]===32||u8[i]===9||u8[i]===13||u8[i]===10))i++;"
                + "  var s='';for(var k=i;k<Math.min(u8.length,i+48);k++)s+=String.fromCharCode(u8[k]);"
                + "  if(s.indexOf('#EXTM3U')===0)return 'extm3u';"
                + "  if(s.indexOf('<MPD')>=0)return 'mpd';}catch(e){}return '';"
                + "}"
                + "function patchWinNetwork(w,baseHref){"
                + "  if(!w||w.__sfSniffPatched)return;"
                + "  w.__sfSniffPatched=true;"
                + "  try{var origFetch=w.fetch;if(typeof origFetch==='function'){"
                + "    w.fetch=function(input,init){"
                + "      var reqUrl=typeof input==='string'?input:(input&&input.url?input.url:'');"
                + "      var m=(init&&init.method)||'GET';"
                + "      return origFetch.apply(this,arguments).then(function(resp){"
                + "        try{var absUrl=(resp&&resp.url)?resp.url:reqUrl;try{if(absUrl)absUrl=new URL(absUrl,baseHref||w.location.href).href;}catch(e){}"
                + "        var ct=((resp&&resp.headers&&resp.headers.get&&resp.headers.get('content-type'))||'').toLowerCase();"
                + "        var clLen=parseInt((resp&&resp.headers&&resp.headers.get&&resp.headers.get('content-length'))||'0',10)||0;"
                + "        if(ct.indexOf('video/')===0||ct.indexOf('mpegurl')>=0||ct.indexOf('m3u8')>=0){if(absUrl)addStream(absUrl,ct.indexOf('video/')===0?'':'hls','WebView Fetch 响应头','',baseHref);return resp;}"
                + "        if(ct.indexOf('dash+xml')>=0){if(absUrl)addStream(absUrl,'dash','WebView Fetch MPD','',baseHref);return resp;}"
                + "        if(ct.indexOf('audio/')===0||ct.indexOf('font/')===0||clLen>1048576)return resp;"
                + "        if(ct.indexOf('image/')===0||ct.indexOf('octet-stream')>=0||ct.indexOf('binary')>=0){"
                + "          resp.clone().arrayBuffer().then(function(ab){var kind=sniffHeadBytes(ab);if(kind&&absUrl)addStream(absUrl,kind==='extm3u'?'hls':'dash','WebView 伪装二进制抓流',kind,baseHref);}).catch(function(){});"
                + "          return resp;"
                + "        }"
                + "        var cl=resp.clone();cl.text().then(function(txt){"
                + "          if(!txt)return;"
                + "          if(looksLikeExtM3u(txt)&&absUrl){addStream(absUrl,'hls','WebView #EXTM3U 抓流','extm3u',baseHref);return;}"
                + "          if(txt.indexOf('<MPD')>=0&&absUrl){addStream(absUrl,'dash','WebView MPD 抓流','mpd',baseHref);return;}"
                + "          if(txt.length>524288)return;"
                + "          try{var j=JSON.parse(txt);window.__sfCapturedApis.push({url:absUrl||reqUrl,method:m,keys:j&&typeof j==='object'?Object.keys(j).slice(0,12):[]});scanObj(j,0,baseHref);}catch(e){"
                + "            if(/<iframe/i.test(txt))addEmbed(txt);"
                + "            var ms=txt.match(/https?:\\/\\/[^\"'\\s<>]+?(?:\\.m3u8|\\.mp4|\\.mpd)(?:[^\"'\\s<>]*)/gi);"
                + "            if(ms)for(var i=0;i<ms.length;i++)addStream(ms[i],'','WebView Fetch 抓流','',baseHref);"
                + "          }"
                + "        }).catch(function(){});}catch(e){}"
                + "        return resp;"
                + "      });"
                + "    };"
                + "  }}catch(e){}"
                + "  try{var origOpen=w.XMLHttpRequest.prototype.open,origSend=w.XMLHttpRequest.prototype.send;"
                + "  w.XMLHttpRequest.prototype.open=function(m,u){this.__sfMethod=m||'GET';this.__sfUrl=u||'';return origOpen.apply(this,arguments);};"
                + "  w.XMLHttpRequest.prototype.send=function(){"
                + "    var xhr=this;"
                + "    xhr.addEventListener('load',function(){"
                + "      try{"
                + "        var rawUrl=xhr.responseURL||xhr.__sfUrl||'';"
                + "        var absUrl=rawUrl;try{if(rawUrl)absUrl=new URL(rawUrl,baseHref||w.location.href).href;}catch(e){}"
                + "        var rt=xhr.responseType||'';"
                + "        if(rt==='arraybuffer'){var hk=sniffHeadBytes(xhr.response);if(hk&&absUrl)addStream(absUrl,hk==='extm3u'?'hls':'dash','WebView XHR 二进制抓流',hk,baseHref);return;}"
                + "        if(rt==='blob'&&xhr.response&&xhr.response.size&&xhr.response.size<=1048576&&typeof xhr.response.slice==='function'){xhr.response.slice(0,128).arrayBuffer().then(function(ab){var bk=sniffHeadBytes(ab);if(bk&&absUrl)addStream(absUrl,bk==='extm3u'?'hls':'dash','WebView XHR Blob抓流',bk,baseHref);}).catch(function(){});return;}"
                + "        if(rt!==''&&rt!=='text')return;"
                + "        var txt=xhr.responseText||'';if(!txt)return;"
                + "        if(looksLikeExtM3u(txt)&&absUrl){addStream(absUrl,'hls','WebView #EXTM3U 抓流','extm3u',baseHref);return;}"
                + "        if(txt.length>524288)return;"
                + "        try{var j=JSON.parse(txt);window.__sfCapturedApis.push({url:absUrl||rawUrl,method:xhr.__sfMethod||'GET',keys:j&&typeof j==='object'?Object.keys(j).slice(0,12):[]});scanObj(j,0,baseHref);}catch(e){"
                + "          if(/<iframe/i.test(txt))addEmbed(txt);"
                + "          var ms=txt.match(/https?:\\/\\/[^\"'\\s<>]+?(?:\\.m3u8|\\.mp4|\\.mpd)(?:[^\"'\\s<>]*)/gi);"
                + "          if(ms)for(var i=0;i<ms.length;i++)addStream(ms[i],'','WebView XHR 抓流','',baseHref);"
                + "        }"
                + "      }catch(e){}"
                + "    });"
                + "    return origSend.apply(this,arguments);"
                + "  };}catch(e){}"
                + "  try{"
                + "    var srcDesc=Object.getOwnPropertyDescriptor(w.HTMLMediaElement.prototype,'src');"
                + "    if(srcDesc&&srcDesc.set){"
                + "      Object.defineProperty(w.HTMLMediaElement.prototype,'src',{configurable:true,get:srcDesc.get,set:function(val){"
                + "        if(typeof val==='string'&&!/^blob:/i.test(val)){try{addStream(new URL(val,baseHref||w.location.href).href,'','WebView Media.src 劫持','',baseHref);}catch(e){}}"
                + "        return srcDesc.set.call(this,val);"
                + "      }});"
                + "    }"
                + "  }catch(e){}"
                + "}"
                + "function patchWinHlsAndRuntime(w,baseHref){"
                + "  try{if(w&&!w.__sfHlsPatched&&w.Hls&&w.Hls.prototype&&typeof w.Hls.prototype.loadSource==='function'){"
                + "    w.__sfHlsPatched=true;var origHlsLoad=w.Hls.prototype.loadSource;"
                + "    w.Hls.prototype.loadSource=function(u){try{if(typeof u==='string')addStream(new URL(u,baseHref||w.location.href).href,'hls','WebView Hls.js 劫持','',baseHref);}catch(e){}return origHlsLoad.apply(this,arguments);};"
                + "  }}catch(e){}"
                + "  try{if(w.player_aaaa){window.__sfFoundPlayerAaaa=true;var pa=w.player_aaaa;if(typeof pa.url==='string'&&pa.url){var pu=pa.url,pe=Number(pa.encrypt||0);try{if(pe===1)pu=decodeURIComponent(pu);else if(pe===2)pu=decodeURIComponent(atob(pu));}catch(e){}pu=pu.replace(/\\\\\\//g,'/').trim();if(/^https?:\\/\\//i.test(pu)){if(pat.test(pu))addStream(pu,'','WebView player_aaaa 直解','',baseHref);else addEmbed(pu);}}scanObj(pa,0,baseHref);}}catch(e){}"
                + "  try{if(w.MacPlayer){var mp=w.MacPlayer.PlayUrl||w.MacPlayer.Url||'';if(typeof mp==='string'&&/^https?:\\/\\//i.test(mp)){if(pat.test(mp))addStream(mp,'','WebView MacPlayer 直解','',baseHref);else addEmbed(mp);}}}catch(e){}"
                + "  try{if(!w.__sfScriptScanned&&w.document){w.__sfScriptScanned=true;var scs=w.document.querySelectorAll('script:not([src])');for(var sci=0;sci<scs.length&&sci<24;sci++){var st=scs[sci].textContent||'';if(!st||st.length>65536)continue;if(st.indexOf('player_aaaa')>=0||st.indexOf('player_data')>=0){var pm=st.match(/(?:player_aaaa|player_data)\\s*=\\s*(\\{[\\s\\S]{0,4000}?\\})\\s*(?:;|$)/i);if(pm&&pm[1]){try{var po=JSON.parse(pm[1]);window.__sfFoundPlayerAaaa=true;var pu2=po.url||'',pe2=Number(po.encrypt||0);if(pu2){if(pe2===1)pu2=decodeURIComponent(pu2);else if(pe2===2)pu2=decodeURIComponent(atob(pu2));pu2=pu2.replace(/\\\\\\//g,'/').trim();if(/^https?:\\/\\//i.test(pu2)){if(pat.test(pu2))addStream(pu2,'','WebView script player_aaaa','',baseHref);else addEmbed(pu2);}}}catch(e){}}}var sm=st.match(/https?:\\\\?\\/\\\\?\\/[^\"'\\s<>]+?(?:\\.m3u8|\\.mpd)(?:[^\"'\\s<>]*)/gi);if(sm){for(var smi=0;smi<sm.length&&smi<8;smi++)addStream(sm[smi].replace(/\\\\\\//g,'/'),'','WebView script 直链','',baseHref);}}}}catch(e){}"
                + "  try{if(w.dp&&w.dp.video&&w.dp.video.src&&!/^blob:/i.test(w.dp.video.src))addStream(w.dp.video.src,'','WebView DPlayer 运行时','',baseHref);if(w.dp&&w.dp.options)scanObj(w.dp.options,0,baseHref);}catch(e){}"
                + "  try{if(w.art&&w.art.url&&!/^blob:/i.test(w.art.url))addStream(w.art.url,'','WebView ArtPlayer 运行时','',baseHref);}catch(e){}"
                + "  try{if(w.player&&typeof w.player==='object'){if(typeof w.player.src==='string')addStream(w.player.src,'','WebView Player 运行时','',baseHref);if(w.player.options)scanObj(w.player.options,0,baseHref);}}catch(e){}"
                + "  try{if(typeof w.jwplayer==='function'){var jp=w.jwplayer();if(jp&&typeof jp.getPlaylist==='function')scanObj(jp.getPlaylist(),0,baseHref);}}catch(e){}"
                + "  try{if(w.videojs&&typeof w.videojs.getPlayers==='function'){var vps=w.videojs.getPlayers();Object.keys(vps||{}).forEach(function(k){var p=vps[k];if(p&&typeof p.currentSrc==='function')addStream(p.currentSrc(),'','WebView Video.js 运行时','',baseHref);});}}catch(e){}"
                + "  try{if(w.performance&&typeof w.performance.getEntriesByType==='function'){var rs=w.performance.getEntriesByType('resource')||[];for(var ri=0;ri<rs.length&&ri<120;ri++){if(rs[ri]&&rs[ri].name&&pat.test(rs[ri].name))addStream(rs[ri].name,'','WebView Resource 监控','',baseHref);}}}catch(e){}"
                + "}"
                + "function cleanDocOverlays(doc,win){if(cfDetected||!doc)return;try{"
                + "  var skipRe=/turnstile|captcha|cf-|challenge|plyr|jwplayer|vjs|video-js|dplayer|artplayer|controls|play-btn|poster|^start$/i;"
                + "  var adBoxRe=/(?:^|[-_\\s])(?:ad|ads|adv|advert|banner|promo|sponsor|floating-?ad|ad-?widget|popunder|popup-?ad|overlay-?ad|sticky-?ad|casino|betting|app-?dl|tg-?ad|livecam|cam-?ad|interstitial|preroll)(?:$|[-_\\s\\d])/i;"
                + "  var media=Array.prototype.slice.call(doc.querySelectorAll('video,iframe:not([src*=\"challenges.cloudflare.com\"]):not([src*=\"recaptcha\"]):not([src*=\"hcaptcha\"])'));"
                + "  var els=doc.querySelectorAll('a,div,span,aside,section');"
                + "  for(var i=0;i<els.length&&i<360;i++){"
                + "    var el=els[i];if(el.dataset&&el.dataset.sfCleaned)continue;"
                + "    var idc=((el.id||'')+' '+(typeof el.className==='string'?el.className:''));if(skipRe.test(idc))continue;"
                + "    if(el.querySelector&&el.querySelector('video,iframe[src]:not([src*=\"ads\"]):not([src*=\"exoclick\"]):not([src*=\"tsyndicate\"]):not([src*=\"chaturbate\"])')){if(!adBoxRe.test(idc))continue;}"
                + "    var cs=win.getComputedStyle(el);if(cs.pointerEvents==='none'||cs.display==='none'||cs.visibility==='hidden')continue;"
                + "    if(/play\\.(?:png|svg|webp|gif)/i.test(cs.backgroundImage||''))continue;"
                + "    var pos=cs.position;var z=parseInt(cs.zIndex||'0',10)||0;"
                + "    if(pos!=='fixed'&&pos!=='absolute'&&pos!=='sticky')continue;"
                + "    var r=el.getBoundingClientRect();if(r.width<60||r.height<40)continue;"
                + "    var isBlankAd=(el.tagName==='A'&&el.target==='_blank');"
                + "    var isAdCls=adBoxRe.test(idc);"
                + "    var isTrans=parseFloat(cs.opacity||'1')<=0.12||cs.backgroundColor==='rgba(0, 0, 0, 0)'||cs.backgroundColor==='transparent';"
                + "    var covers=false;"
                + "    for(var m=0;m<media.length;m++){var mr=media[m].getBoundingClientRect();if(mr.width>80&&mr.height>50&&r.left<mr.right&&r.right>mr.left&&r.top<mr.bottom&&r.bottom>mr.top){covers=true;break;}}"
                + "    var full=(r.width>=win.innerWidth*0.65&&r.height>=win.innerHeight*0.45&&z>=40);"
                + "    var emptyCover=(isTrans&&z>=1&&!el.querySelector('input,button,img,svg,canvas')&&(el.textContent||'').replace(/\\s+/g,'').length===0&&(covers||full));"
                + "    var adFloat=(isAdCls&&(pos==='fixed'||pos==='sticky'||covers)&&!el.querySelector('video'));"
                + "    var blankCover=(isBlankAd&&covers);"
                + "    if(emptyCover||adFloat||blankCover){el.style.setProperty('pointer-events','none','important');if(adFloat||blankCover){el.style.setProperty('opacity','0','important');el.style.setProperty('visibility','hidden','important');}el.dataset.sfCleaned='1';}"
                + "  }"
                + "}catch(e){}}"
                + "function peelBlockerAt(doc,win,tx,ty){"
                + "  if(!doc||!doc.elementFromPoint)return;"
                + "  try{"
                + "    var safeCtrlRe=/plyr|jwplayer|vjs|video-js|dplayer|art-|controls|play-btn|play-icon|macplayer|^start$/i;"
                + "    var adLinkRe=/ad|ads|adv|advert|banner|promo|sponsor|float|pop|overlay|casino|betting|tg-ad/i;"
                + "    for(var pass=0;pass<4;pass++){"
                + "      var hit=doc.elementFromPoint(tx,ty);"
                + "      if(!hit||hit===doc.body||hit===doc.documentElement)break;"
                + "      var ht=(hit.tagName||'').toLowerCase();"
                + "      if(ht==='video'||ht==='iframe')break;"
                + "      var hidc=((hit.id||'')+' '+(typeof hit.className==='string'?hit.className:''));"
                + "      if(safeCtrlRe.test(hidc)||ht==='button')break;"
                + "      var ancBlank=hit.closest&&hit.closest('a[target=\"_blank\"]');"
                + "      var cs=win.getComputedStyle(hit);"
                + "      var r=hit.getBoundingClientRect();"
                + "      var isOverlay=(cs.position==='fixed'||cs.position==='absolute')&&r.width>=100&&r.height>=60;"
                + "      var isTransparent=parseFloat(cs.opacity||'1')<=0.18||cs.backgroundColor==='rgba(0, 0, 0, 0)'||cs.backgroundColor==='transparent';"
                + "      var hasNoRealText=((hit.textContent||'').replace(/\\s+/g,'').length<=2);"
                + "      if(ancBlank||isLikelyAdVideoEl(hit,win)||adLinkRe.test(hidc)||(isOverlay&&(isTransparent||hasNoRealText))){"
                + "        var targetHide=ancBlank||hit;"
                + "        targetHide.style.setProperty('pointer-events','none','important');"
                + "        if(isLikelyAdVideoEl(targetHide,win)||ancBlank){targetHide.style.setProperty('visibility','hidden','important');}"
                + "      }else{break;}"
                + "    }"
                + "  }catch(e){}"
                + "}"
                + "function probeDoc(doc,win,baseHref,offX,offY,allowRetryClick){"
                + "  if(!doc||!win)return;"
                + "  patchWinNetwork(win,baseHref);"
                + "  patchWinHlsAndRuntime(win,baseHref);"
                + "  try{var ms=doc.querySelectorAll('video,audio');for(var mi=0;mi<ms.length;mi++){ms[mi].muted=true;ms[mi].volume=0;ms[mi].setAttribute('muted','');ms[mi].setAttribute('playsinline','');}}catch(e){}"
                + "  cleanDocOverlays(doc,win);"
                + "  try{var ifrNodes=doc.querySelectorAll('iframe[src],iframe[data-src],iframe[data-lazy-src],iframe[data-litespeed-src],[data-embed],[data-player-url]');"
                + "  for(var ii=0;ii<ifrNodes.length&&ii<20;ii++){"
                + "    var ie=ifrNodes[ii];"
                + "    ['src','data-src','data-lazy-src','data-litespeed-src','data-embed','data-player-url'].forEach(function(a){var v=ie.getAttribute&&ie.getAttribute(a);if(v)addEmbed(v);});"
                + "  }}catch(e){}"
                + "  try{var mediaNodes=doc.querySelectorAll('video,video source,source,[data-setup],[data-file],[data-video],[data-src],[data-hls]');"
                + "  for(var i=0;i<mediaNodes.length&&i<40;i++){"
                + "    var el=mediaNodes[i];"
                + "    var elAd=isLikelyAdVideoEl(el,win);"
                + "    var elV=el.tagName==='VIDEO'?el:(el.closest&&el.closest('video'));"
                + "    var elDur=(elV&&isFinite(Number(elV.duration))&&Number(elV.duration)>0)?Number(elV.duration):0;"
                + "    ['src','data-src','data-file','data-video','data-hls','data-url'].forEach(function(a){"
                + "      var v=el.getAttribute&&el.getAttribute(a);"
                + "      if(v&&!/^blob:/i.test(v)){"
                + "        try{var abs=new URL(v,baseHref).href;if(pat.test(abs)||el.tagName==='VIDEO'||el.tagName==='SOURCE')addStream(abs,el.getAttribute('type')&&el.getAttribute('type').indexOf('mpegurl')>=0?'hls':'','WebView <video>/<source>','',baseHref,{adSuspect:elAd,durationSec:elDur});}catch(e){}"
                + "      }"
                + "    });"
                + "    var ds=el.getAttribute&&el.getAttribute('data-setup');"
                + "    if(ds&&ds.indexOf('{')>=0){try{scanObj(JSON.parse(ds),0,baseHref);}catch(e){}}"
                + "  }}catch(e){}"
                + "  if(cfDetected)return;"
                + "  try{var skipEls=doc.querySelectorAll('[class*=\"skip-ad\" i],[class*=\"ad-skip\" i],[id*=\"skip\" i],.vast-skip-button,.vjs-ad-skip-button,.jw-skip,button,a,span,div');for(var ski=0;ski<skipEls.length&&ski<80;ski++){var ske=skipEls[ski];if(ske.__sfSkipClicked)continue;var scs=win.getComputedStyle(ske);if(scs.display==='none'||scs.visibility==='hidden'||scs.pointerEvents==='none')continue;var sr=ske.getBoundingClientRect();if(sr.width<12||sr.height<12||sr.width>240||sr.height>80)continue;var stxt=((ske.textContent||'')+' '+(ske.getAttribute&&ske.getAttribute('aria-label')||'')).trim();if(/^(?:skip(?:\\s*ad)?s?|跳过(?:广告)?|关闭广告)$/i.test(stxt)){ske.__sfSkipClicked=true;fireClick(ske,win);}}}catch(e){}"
                + "  if(!window.__sfSavedLocked){"
                + "    var clickedThisTick=0;"
                + "    try{var playEls=doc.querySelectorAll(primaryPlaySel);"
                + "    for(var i=0;i<playEls.length&&i<20&&clickedThisTick<3;i++){"
                + "      var pe=playEls[i];"
                + "      var pCs=win.getComputedStyle(pe);if(pCs.display==='none'||pCs.visibility==='hidden')continue;"
                + "      var pTxt=((pe.textContent||'')+' '+(pe.getAttribute&&pe.getAttribute('aria-label')||'')+' '+(pe.getAttribute&&pe.getAttribute('title')||'')).toLowerCase();"
                + "      if(/trailer|preview|download|login|register|signup|share|comment|like|report|pause|暂停/i.test(pTxt))continue;"
                + "      if(!pe.__sfClicked||(allowRetryClick&&clickedThisTick===0)){"
                + "        pe.__sfClicked=true;clickedThisTick++;"
                + "        try{var pr0=pe.getBoundingClientRect();if(pr0.width>14&&pr0.height>14)peelBlockerAt(doc,win,pr0.left+pr0.width/2,pr0.top+pr0.height/2);}catch(e){}"
                + "        fireClick(pe,win);"
                + "        try{var pr=pe.getBoundingClientRect();if(pr.width>14&&pr.height>14){window.__sfTapTarget=toNormTap(offX+pr.left+pr.width/2,offY+pr.top+pr.height/2,'dom_play','');}}catch(e){}"
                + "      }"
                + "    }}catch(e){}"
                + "    if(clickedThisTick===0&&window.__sfClickStage>=2){"
                + "      try{var srcEls=doc.querySelectorAll(fallbackSourceSel);"
                + "      for(var si=0;si<srcEls.length&&si<12&&clickedThisTick<2;si++){"
                + "        var se=srcEls[si];var sCs=win.getComputedStyle(se);if(sCs.display==='none'||sCs.visibility==='hidden')continue;"
                + "        var sNume=(se.getAttribute&&se.getAttribute('data-nume'))||'';"
                + "        var sTxt=((se.textContent||'')+' '+(se.getAttribute&&se.getAttribute('aria-label')||'')).toLowerCase();"
                + "        if(/trailer|preview|download|login|register|signup|share|comment|like|report/i.test(sNume+' '+sTxt))continue;"
                + "        if(!se.__sfClicked){se.__sfClicked=true;clickedThisTick++;fireClick(se,win);}"
                + "      }}catch(e){}"
                + "    }"
                + "    if(clickedThisTick===0){"
                + "      try{var bgDivs=doc.querySelectorAll('div,a,button,span');for(var bi=0;bi<bgDivs.length&&bi<160;bi++){var bd=bgDivs[bi];if(bd.__sfBgClicked&&!allowRetryClick)continue;var bcs=win.getComputedStyle(bd);if(bcs.display==='none'||bcs.visibility==='hidden')continue;if(!/play\\.(?:png|svg|webp|gif)/i.test(bcs.backgroundImage||''))continue;try{if(bd.scrollIntoView)bd.scrollIntoView({block:'center',inline:'center'});}catch(e){}var br2=bd.getBoundingClientRect();if(br2.width<36||br2.height<36)continue;peelBlockerAt(doc,win,br2.left+br2.width/2,br2.top+br2.height/2);bd.__sfBgClicked=true;clickedThisTick++;fireClick(bd,win);window.__sfTapTarget=toNormTap(offX+br2.left+br2.width/2,offY+br2.top+br2.height/2,'bg_play','');break;}}catch(e){}"
                + "    }"
                + "    try{var rawVids=Array.prototype.slice.call(doc.querySelectorAll('video'));var realVids=[];for(var vi=0;vi<rawVids.length&&vi<12;vi++){var rv=rawVids[vi];if(isLikelyAdVideoEl(rv,win))continue;var rvr=rv.getBoundingClientRect();realVids.push({el:rv,area:Math.max(0,rvr.width)*Math.max(0,rvr.height)});}realVids.sort(function(a,b){return b.area-a.area;});for(var rvi=0;rvi<realVids.length&&rvi<3;rvi++){var vd=realVids[rvi].el;vd.muted=true;vd.volume=0;if(vd.paused&&typeof vd.play==='function'){var pr2=vd.play();if(pr2&&typeof pr2.catch==='function')pr2.catch(function(){});}if((!vd.__sfClicked||allowRetryClick)&&clickedThisTick<3){vd.__sfClicked=true;clickedThisTick++;try{if(vd.scrollIntoView)vd.scrollIntoView({block:'center',inline:'center'});var vr=vd.getBoundingClientRect();if(vr.width>120&&vr.height>80){peelBlockerAt(doc,win,vr.left+vr.width/2,vr.top+vr.height/2);window.__sfTapTarget=toNormTap(offX+vr.left+vr.width/2,offY+vr.top+vr.height/2,'video','');}fireClick(vd,win);}catch(e){}}}}catch(e){}"
                + "    if(!window.__sfTapTarget){"
                + "      var bestBox=doc.querySelector(boxSel);"
                + "      if(bestBox){"
                + "        try{if(bestBox.scrollIntoView)bestBox.scrollIntoView({block:'center',inline:'center'});var br=bestBox.getBoundingClientRect();if(br.width>120&&br.height>80){"
                + "          peelBlockerAt(doc,win,br.left+br.width/2,br.top+br.height/2);"
                + "          window.__sfTapTarget=toNormTap(offX+br.left+br.width/2,offY+br.top+br.height/2,'player_box','');"
                + "          if(clickedThisTick===0&&(!win.__sfCenterTapped||allowRetryClick)){win.__sfCenterTapped=true;fireClick(bestBox,win);}"
                + "        }}catch(e){}"
                + "      }"
                + "    }"
                + "  }"
                + "}"
                + "function resolveSavedGestureTap(){"
                + "  var rootG=window.__sfSavedGesture;if(!rootG||cfDetected)return null;"
                + "  if(window.__sfAllowAutoOverride)return null;"
                + "  var g=rootG;"
                + "  if(Array.isArray(rootG.steps)&&rootG.steps.length>0){"
                + "    var si=window.__sfSavedStepIdx||0;"
                + "    if(si<0)si=0;"
                + "    if(si>=rootG.steps.length)si=rootG.steps.length-1;"
                + "    g=rootG.steps[si]||rootG;"
                + "  }"
                + "  var rx=(typeof g.relX==='number'&&g.relX>=0&&g.relX<=1)?g.relX:0.5;"
                + "  var ry=(typeof g.relY==='number'&&g.relY>=0&&g.relY<=1)?g.relY:0.5;"
                + "  if(g.kind==='selector'&&(g.selector||g.pathSelector)){"
                + "    var el=null;"
                + "    try{if(g.selector)el=document.querySelector(g.selector);}catch(e){}"
                + "    if(!el&&g.pathSelector){try{el=document.querySelector(g.pathSelector);}catch(e){}}"
                + "    if(el){try{var cs=window.getComputedStyle(el);if(cs.display!=='none'&&cs.visibility!=='hidden'){try{if(el.scrollIntoView)el.scrollIntoView({block:'center',inline:'center'});}catch(e){}var r=el.getBoundingClientRect();if(r.width>12&&r.height>12){peelBlockerAt(document,window,r.left+r.width*rx,r.top+r.height*ry);if(window.__sfScrollSettled){fireClick(el,window);}return toNormTap(r.left+r.width*rx,r.top+r.height*ry,'saved_selector',g.selector||g.pathSelector);}}}catch(e){}}"
                + "  }"
                + "  if(g.kind==='iframe'){"
                + "    try{"
                + "      var chosen=null;"
                + "      if(g.selector){try{var csIf=document.querySelector(g.selector);if(csIf&&csIf.tagName==='IFRAME')chosen=csIf;}catch(e){}}"
                + "      if(!chosen&&g.pathSelector){try{var cpIf=document.querySelector(g.pathSelector);if(cpIf&&cpIf.tagName==='IFRAME')chosen=cpIf;}catch(e){}}"
                + "      var vis=[];var ifs=document.querySelectorAll('iframe');for(var i=0;i<ifs.length;i++){var fr=ifs[i];var fsrc=fr.getAttribute('src')||fr.getAttribute('data-src')||'';if(embedSkip.test(fsrc))continue;var r=fr.getBoundingClientRect();if(r.width>=120&&r.height>=80)vis.push({el:fr,src:fsrc,area:r.width*r.height});}"
                + "      if(!chosen&&g.srcHost){for(var j=0;j<vis.length;j++){try{var h=new URL(vis[j].src,location.href).host.toLowerCase();if(h===g.srcHost||h.indexOf(g.srcHost)>=0){chosen=vis[j].el;break;}}catch(e){}}}"
                + "      if(!chosen&&typeof g.iframeIdx==='number'&&g.iframeIdx>=0&&g.iframeIdx<vis.length)chosen=vis[g.iframeIdx].el;"
                + "      if(!chosen&&vis.length>0){vis.sort(function(a,b){return b.area-a.area;});chosen=vis[0].el;}"
                + "      if(chosen){try{if(chosen.scrollIntoView)chosen.scrollIntoView({block:'center',inline:'center'});}catch(e){}var cr=chosen.getBoundingClientRect();if(cr.width>=100&&cr.height>=70){peelBlockerAt(document,window,cr.left+cr.width*rx,cr.top+cr.height*ry);return toNormTap(cr.left+cr.width*rx,cr.top+cr.height*ry,'saved_iframe',g.srcHost||('iframe#'+(g.iframeIdx||0)));}}"
                + "    }catch(e){}"
                + "  }"
                + "  if((g.kind==='doc'||g.kind==='selector'||g.kind==='iframe')&&typeof g.docY==='number'&&g.docY>0&&typeof g.docX==='number'&&g.docX>0){"
                + "    try{"
                + "      var vv=window.visualViewport;"
                + "      var vw=Math.max(1,(vv&&vv.width)||window.innerWidth||document.documentElement.clientWidth||360);"
                + "      var vh=Math.max(1,(vv&&vv.height)||window.innerHeight||document.documentElement.clientHeight||640);"
                + "      var ox=(vv&&typeof vv.offsetLeft==='number')?vv.offsetLeft:0;"
                + "      var oy=(vv&&typeof vv.offsetTop==='number')?vv.offsetTop:0;"
                + "      var curDocW=Math.max(vw,(document.documentElement&&document.documentElement.scrollWidth)||0,(document.body&&document.body.scrollWidth)||0);"
                + "      var scaleX=(typeof g.docW==='number'&&g.docW>100&&curDocW>100)?(curDocW/g.docW):1;"
                + "      var targetX=g.docX*scaleX,targetY=g.docY;"
                + "      var wantX=Math.max(0,targetX-vw*0.5),wantY=Math.max(0,targetY-vh*0.45);"
                + "      if(!window.__sfScrollSettled){try{window.scrollTo(wantX,wantY);}catch(e){}}"
                + "      var sx=window.scrollX||window.pageXOffset||(document.documentElement&&document.documentElement.scrollLeft)||0;"
                + "      var sy=window.scrollY||window.pageYOffset||(document.documentElement&&document.documentElement.scrollTop)||0;"
                + "      var cx=ox+(targetX-sx),cy=oy+(targetY-sy);"
                + "      if(cx>=4&&cx<=vw-4&&cy>=4&&cy<=vh-4){"
                + "        peelBlockerAt(document,window,cx,cy);"
                + "        if(window.__sfScrollSettled){try{var hitEl=document.elementFromPoint(cx,cy);if(hitEl&&hitEl!==document.body&&hitEl!==document.documentElement){fireClick(hitEl,window);}}catch(e){}}"
                + "        return toNormTap(cx,cy,'saved_doc','Y:'+Math.round(targetY)+'px');"
                + "      }"
                + "    }catch(e){}"
                + "  }"
                + "  return null;"
                + "}"
                + "if(!window.__sfClickStage)window.__sfClickStage=0;"
                + "window.__sfClickStage++;"
                + "var allowRetry=window.__sfClickStage===2||window.__sfClickStage===4||window.__sfClickStage===7||window.__sfClickStage===10;"
                + "scanUrlParamsForStream(location.href,'WebView 页面参数直链',location.href);"
                + "window.__sfHasSavedGesture=Boolean(window.__sfSavedGesture);"
                + "var savedTap=resolveSavedGestureTap();"
                + "window.__sfSavedLocked=Boolean(savedTap&&(savedTap.kind==='saved_iframe'||savedTap.kind==='saved_selector'||savedTap.kind==='saved_doc'));"
                + "if(savedTap){"
                + "  if(window.__sfSavedLocked&&!window.__sfScrollSettled){window.__sfScrollSettled=true;}"
                + "  else{"
                + "    window.__sfTapTarget=savedTap;"
                + "    var sArr=window.__sfSavedGesture&&window.__sfSavedGesture.steps;"
                + "    if(Array.isArray(sArr)&&sArr.length>1){"
                + "      var curSi=window.__sfSavedStepIdx||0;"
                + "      if(curSi<sArr.length-1){window.__sfSavedStepIdx=curSi+1;window.__sfScrollSettled=false;}"
                + "    }"
                + "  }"
                + "}"
                + "probeDoc(document,window,location.href,0,0,allowRetry);"
                + "try{var allIfrs=document.querySelectorAll('iframe');var scoredIfrs=[];for(var fi=0;fi<allIfrs.length&&fi<12;fi++){var fr=allIfrs[fi];var fsrc=(fr.getAttribute('src')||fr.getAttribute('data-src')||'');if(embedSkip.test(fsrc))continue;var frRect=fr.getBoundingClientRect();var handled=false;try{if(fr.contentDocument&&fr.contentWindow){var fUrl=fr.contentWindow.location.href||fsrc||location.href;if(fUrl!=='about:blank'){probeDoc(fr.contentDocument,fr.contentWindow,fUrl,frRect.left,frRect.top,allowRetry);handled=true;}}}catch(e){}if(fsrc&&/^https?:\\/\\//i.test(fsrc))scanUrlParamsForStream(fsrc,'WebView Iframe 参数直链',location.href);if(!handled&&frRect.width>=120&&frRect.height>=80){scoredIfrs.push({el:fr,area:frRect.width*frRect.height,src:fsrc});}}if(scoredIfrs.length>0){scoredIfrs.sort(function(a,b){return b.area-a.area;});var bestFr=scoredIfrs[0];if(!window.__sfSavedLocked&&!window.__sfTapTarget){try{if(bestFr.el.scrollIntoView)bestFr.el.scrollIntoView({block:'center',inline:'center'});}catch(e){}var bfr=bestFr.el.getBoundingClientRect();if(bfr.width>=120&&bfr.height>=80){peelBlockerAt(document,window,bfr.left+bfr.width/2,bfr.top+bfr.height/2);window.__sfTapTarget=toNormTap(bfr.left+bfr.width/2,bfr.top+bfr.height/2,'cross_origin_iframe','');}}for(var sfi=scoredIfrs.length-1;sfi>=0;sfi--){var su=scoredIfrs[sfi].src;if(su&&/^https?:\\/\\//i.test(su)){var eIdx=window.__sfCapturedEmbeds.indexOf(su);if(eIdx>0)window.__sfCapturedEmbeds.splice(eIdx,1);if(eIdx!==0)window.__sfCapturedEmbeds.unshift(su);}}}}catch(e){}"
                + "if(!window.__sfTapTarget&&window.__sfClickStage>=5&&window.__sfSavedGesture&&window.__sfSavedGesture.kind==='viewport'&&typeof window.__sfSavedGesture.nx==='number'&&typeof window.__sfSavedGesture.ny==='number'&&window.__sfSavedGesture.nx>0.01&&window.__sfSavedGesture.nx<0.99&&window.__sfSavedGesture.ny>0.01&&window.__sfSavedGesture.ny<0.99){"
                + "  window.__sfTapTarget={nx:window.__sfSavedGesture.nx,ny:window.__sfSavedGesture.ny,kind:'saved_viewport',label:'viewport'};"
                + "}"
                + "}catch(e){}"
                + "})()";

        sMainHandler.post(new Runnable() {
            @Override
            public void run() {
                final AtomicBoolean settled = new AtomicBoolean(false);
                final Runnable[] pollHolder = new Runnable[1];
                final Runnable[] timeoutHolder = new Runnable[1];
                final long startedAt = System.currentTimeMillis();
                final long[] deadlineAtRef = new long[]{startedAt + timeoutMs};
                final long[] verifiedRealStreamAt = new long[]{0L};
                final long[] fallbackUnknownStreamAt = new long[]{0L};
                final boolean[] fallbackIsMp4Ref = new boolean[]{false};
                final boolean[] hasVerifiedRealRef = new boolean[]{false};
                final int[] filteredAdClipCountRef = new int[]{0};
                final long[] firstChallengeAt = new long[]{0L};
                final boolean[] challengeDetectedRef = new boolean[]{false};
                final boolean[] embedAutoLoaded = new boolean[]{false};
                final int[] embedDrillCountRef = new int[]{0};
                final long[] lastEmbedDrillAtRef = new long[]{0L};
                final Set<String> triedEmbeds = Collections.synchronizedSet(new LinkedHashSet<String>());
                final Set<String> probedUrls = Collections.synchronizedSet(new LinkedHashSet<String>());
                final String[] activeEmbedUrlRef = new String[]{""};
                final int[] realTapCountRef = new int[]{0};
                final long[] lastRealTapAtRef = new long[]{0L};
                final boolean[] tapInFlightRef = new boolean[]{false};
                final boolean[] savedGestureLoggedRef = new boolean[]{false};
                final boolean[] usedSavedGestureTapRef = new boolean[]{false};
                final long[] firstSavedTapAtRef = new long[]{0L};
                final AtomicBoolean simTapEffectiveLoggedRef = new AtomicBoolean(false);
                final boolean[] savedTapToastShownRef = new boolean[]{false};

                final Map<String, JSONObject> capturedStreams = Collections.synchronizedMap(new LinkedHashMap<String, JSONObject>());
                final List<JSONObject> capturedApis = Collections.synchronizedList(new ArrayList<JSONObject>());
                final Set<String> capturedEmbeds = Collections.synchronizedSet(new LinkedHashSet<String>());
                final List<String> logs = Collections.synchronizedList(new ArrayList<String>());
                if (savedGestureHint != null) {
                    String gKind = savedGestureHint.optString("kind", "viewport");
                    String gTarget = savedGestureHint.optString("srcHost", "");
                    if (gTarget.isEmpty()) gTarget = savedGestureHint.optString("selector", "");
                    if (gTarget.isEmpty() && savedGestureHint.has("docY")) {
                        gTarget = "Y:" + Math.round(savedGestureHint.optDouble("docY", 0.0)) + "px";
                    }
                    if (gTarget.isEmpty()) gTarget = "viewport";
                    logs.add("已读取本站记忆手势（" + gKind + " · " + gTarget + "）");
                } else {
                    logs.add("本站尚无记忆播放手势（首次在内置浏览器点击播放正片后自动记住）");
                }

                class StreamProbeRunner {
                    void schedule(final JSONObject item) {
                        if (item == null || settled.get()) return;
                        final String sUrl = item.optString("streamUrl", "");
                        if (sUrl.isEmpty()) return;
                        if (item.optBoolean("adSuspect", false)) {
                            try { item.put("probeStatus", "tiny_ad_clip"); } catch (Exception ignored) {}
                            if (probedUrls.add("ad:" + sUrl)) {
                                filteredAdClipCountRef[0] += 1;
                            }
                            return;
                        }
                        if (!probedUrls.add(sUrl)) return;
                        int realProbeCount = 0;
                        synchronized (probedUrls) {
                            for (String k : probedUrls) {
                                if (!k.startsWith("ad:")) realProbeCount++;
                            }
                        }
                        if (realProbeCount > MAX_PROBED_URLS) return;
                        try { item.put("probeStatus", "pending"); } catch (Exception ignored) {}
                        final String sType = item.optString("streamType", normalizeCapturedStreamType(sUrl));
                        final String sRef = item.optString("referer", targetUrl);
                        final String sOri = item.optString("origin", "");
                        final String sUa = item.optString("userAgent", chosenUa);
                        final String sCk = readCookiesForUrlStatic(sUrl);
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                JSONObject meta = probeStreamMetadata(sUrl, sType, sRef, sOri, sUa, sCk, useProxy);
                                if (settled.get()) return;
                                String pStatus = meta.optString("probeStatus", "unknown");
                                try {
                                    item.put("probeStatus", pStatus);
                                    String resolvedType = meta.optString("resolvedStreamType", "");
                                    if (!resolvedType.isEmpty()) item.put("streamType", resolvedType);
                                    if (meta.has("contentLengthBytes")) item.put("contentLengthBytes", meta.optLong("contentLengthBytes"));
                                    if (meta.has("isEstimatedSize")) item.put("isEstimatedSize", meta.optBoolean("isEstimatedSize"));
                                    if (meta.has("durationSec")) item.put("durationSec", meta.optDouble("durationSec"));
                                    if (meta.has("segmentReachable")) item.put("segmentReachable", meta.optBoolean("segmentReachable"));
                                    if (meta.has("deadStream")) item.put("deadStream", meta.optBoolean("deadStream"));
                                    if (meta.has("resolutionLabel")) item.put("resolutionLabel", meta.optString("resolutionLabel"));
                                    if (meta.has("videoWidth")) item.put("videoWidth", meta.optInt("videoWidth"));
                                    if (meta.has("videoHeight")) item.put("videoHeight", meta.optInt("videoHeight"));
                                    if (meta.has("bitrateBps")) item.put("bitrateBps", meta.optLong("bitrateBps"));
                                    if (meta.has("reliabilityScore")) item.put("reliabilityScore", meta.optInt("reliabilityScore"));
                                    if (meta.has("probeDimensions")) item.put("probeDimensions", meta.optInt("probeDimensions"));
                                    if (meta.has("variantCount")) item.put("variantCount", meta.optInt("variantCount"));
                                    if (meta.has("segmentCount")) item.put("segmentCount", meta.optInt("segmentCount"));
                                    if (meta.has("encrypted")) item.put("encrypted", meta.optBoolean("encrypted"));
                                    if (meta.has("errorHint")) item.put("errorHint", meta.optString("errorHint"));
                                    if (meta.has("probeHttpCode")) item.put("probeHttpCode", meta.optInt("probeHttpCode"));
                                    if (meta.optBoolean("preferNoReferer", false)) item.put("preferNoReferer", true);
                                    if (meta.optBoolean("adSuspect", false)) {
                                        item.put("adSuspect", true);
                                    } else if ("verified_real".equals(pStatus)) {
                                        item.remove("adSuspect");
                                    }
                                } catch (Exception ignored) {}
                                long now = System.currentTimeMillis();
                                boolean isTxt = Pattern.compile("\\.txt(?:[?#]|$)").matcher(sUrl.toLowerCase(Locale.ROOT)).find();
                                if ("verified_real".equals(pStatus)) {
                                    hasVerifiedRealRef[0] = true;
                                    // Verified #EXTM3U (including disguised .txt / /u/ streams) starts settle wait window
                                    if (verifiedRealStreamAt[0] == 0L) verifiedRealStreamAt[0] = now;
                                    long cl = meta.optLong("contentLengthBytes", 0L);
                                    boolean est = meta.optBoolean("isEstimatedSize", false);
                                    double ds = meta.optDouble("durationSec", 0.0);
                                    String resL = formatResolutionTag(meta);
                                    StringBuilder infoSb = new StringBuilder();
                                    if (!resL.isEmpty()) infoSb.append(resL);
                                    if (ds >= 60.0) {
                                        if (infoSb.length() > 0) infoSb.append("·");
                                        int mins = (int) Math.round(ds / 60.0);
                                        infoSb.append(mins >= 60 ? ((mins / 60) + "时" + (mins % 60) + "分") : (mins + "分"));
                                    } else if (ds >= 1.0) {
                                        if (infoSb.length() > 0) infoSb.append("·");
                                        infoSb.append(Math.round(ds)).append("秒");
                                    }
                                    if (cl > 0L) {
                                        if (infoSb.length() > 0) infoSb.append("·");
                                        double mb = cl / (1024.0 * 1024.0);
                                        infoSb.append(est ? "≈" : "").append(mb >= 1024.0 ? String.format(Locale.US, "%.1fGB", mb / 1024.0) : (Math.round(mb) + "MB"));
                                    }
                                    String info = infoSb.length() > 0 ? infoSb.toString() : "HLS分片已通";
                                    logs.add("已验证正片流并连通首分片（" + info + "）");
                                    long itemCapturedAt = item.optLong("_capturedAtMs", 0L);
                                    boolean triggeredAfterSavedTap = savedGestureHint != null
                                            && usedSavedGestureTapRef[0]
                                            && firstSavedTapAtRef[0] > 0L
                                            && (itemCapturedAt == 0L || itemCapturedAt >= firstSavedTapAtRef[0]);
                                    if (triggeredAfterSavedTap && simTapEffectiveLoggedRef.compareAndSet(false, true)) {
                                        logs.add("记忆手势模拟点击已生效，已捕获并验证正片流（" + info + "）");
                                        final String okTip = "记忆手势点击已生效，捕获正片（" + info + "）";
                                        sMainHandler.post(new Runnable() {
                                            @Override
                                            public void run() {
                                                if (!activity.isFinishing()) {
                                                    Toast.makeText(activity.getApplicationContext(), okTip, Toast.LENGTH_SHORT).show();
                                                }
                                            }
                                        });
                                    }
                                } else if ("tiny_ad_clip".equals(pStatus)) {
                                    filteredAdClipCountRef[0] += 1;
                                    logs.add("已自动过滤动态广告/小文件短流");
                                } else if ("dead_stream".equals(pStatus)) {
                                    logs.add("已跳过不可达/404流（继续等待正片流）");
                                } else if (!isTxt && !"short_clip".equals(pStatus)) {
                                    boolean isMp4 = "mp4".equalsIgnoreCase(sType) && !sUrl.toLowerCase(Locale.ROOT).contains(".m3u8");
                                    if (fallbackUnknownStreamAt[0] == 0L || (fallbackIsMp4Ref[0] && !isMp4)) {
                                        fallbackUnknownStreamAt[0] = now;
                                        fallbackIsMp4Ref[0] = isMp4;
                                    }
                                }
                            }
                        }, "sf-stream-probe").start();
                    }
                }
                final StreamProbeRunner scheduleProbe = new StreamProbeRunner();

                final WebView wv = new WebView(activity);
                sActiveHiddenWebViews.add(wv);

                WebSettings settings = wv.getSettings();
                settings.setJavaScriptEnabled(true);
                settings.setDomStorageEnabled(true);
                settings.setDatabaseEnabled(true);
                settings.setUseWideViewPort(true);
                settings.setLoadWithOverviewMode(true);
                settings.setMediaPlaybackRequiresUserGesture(false);
                settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
                settings.setAllowFileAccess(false);
                settings.setAllowContentAccess(false);
                settings.setSupportMultipleWindows(true);
                settings.setJavaScriptCanOpenWindowsAutomatically(true);
                settings.setUserAgentString(chosenUa);

                CookieManager.getInstance().setAcceptCookie(true);
                CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true);
                seedMissingCookiesStatic(targetUrl, cookieHeader);

                // Keep hidden WebView VISIBLE at 0.01 alpha behind the main app view so Chromium's compositor,
                // IntersectionObserver, requestAnimationFrame, and synthetic MotionEvent taps stay fully active.
                wv.setAlpha(0.01f);
                wv.setVisibility(View.VISIBLE);
                wv.setClickable(true);
                wv.setFocusable(false);
                wv.setFocusableInTouchMode(false);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
                    wv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                }
                android.util.DisplayMetrics dm = activity.getResources().getDisplayMetrics();
                ViewGroup root = activity.findViewById(android.R.id.content);
                int wPx = (root != null && root.getWidth() > 200) ? root.getWidth() : Math.max(360, dm.widthPixels);
                int hPx = (root != null && root.getHeight() > 300) ? root.getHeight() : Math.max(640, dm.heightPixels);
                if (root != null) {
                    root.addView(wv, 0, new FrameLayout.LayoutParams(wPx, hPx));
                }

                wv.setWebChromeClient(new WebChromeClient() {
                    @Override
                    public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                        // Silently swallow popunder / ad windows during background sniffing
                        return false;
                    }
                });

                attachAllFrameStreamHook(wv, new AllFrameStreamCallback() {
                    @Override
                    public void onCandidate(String u, String streamType, String sniffKind, String pageBase, String sourceOrigin, boolean adSuspect, double durationSec) {
                        if (settled.get() || !isAllowedHttpUrl(u)) return;
                        boolean bypass = "extm3u".equalsIgnoreCase(sniffKind) || "mpd".equalsIgnoreCase(sniffKind);
                        if (!bypass && isSmartOrCustomAdUrl(u)) {
                            if (probedUrls.add("ad:" + u)) {
                                filteredAdClipCountRef[0] += 1;
                            }
                            return;
                        }
                        if (adSuspect) {
                            if (probedUrls.add("ad:" + u)) {
                                filteredAdClipCountRef[0] += 1;
                            }
                            return;
                        }
                        String effType = "extm3u".equalsIgnoreCase(sniffKind)
                                ? "hls"
                                : ("mpd".equalsIgnoreCase(sniffKind)
                                    ? "dash"
                                    : (!streamType.isEmpty() ? streamType : normalizeCapturedStreamType(u)));
                        String effRef = (pageBase != null && !pageBase.isEmpty()) ? pageBase : (sourceOrigin != null && !sourceOrigin.isEmpty() ? sourceOrigin + "/" : targetUrl);
                        String effOrigin = (sourceOrigin != null && !sourceOrigin.isEmpty()) ? sourceOrigin : toOriginHomepage(effRef).replaceAll("/+$", "");
                        synchronized (capturedStreams) {
                            JSONObject existing = capturedStreams.get(u);
                            if (existing != null) {
                                if (bypass && !isStreamVerifiedReal(existing)) {
                                    try {
                                        existing.remove("adSuspect");
                                        existing.put("streamType", effType);
                                        existing.put("probeStatus", "pending");
                                        if (!effRef.isEmpty()) existing.put("referer", effRef);
                                        if (!effOrigin.isEmpty()) existing.put("origin", effOrigin);
                                    } catch (Exception ignored) {}
                                    scheduleProbe.schedule(existing);
                                }
                                return;
                            }
                            if (!ensureRoomForStreamCandidate(capturedStreams, MAX_CAPTURED_STREAMS)) return;
                            try {
                                JSONObject item = new JSONObject();
                                item.put("streamUrl", u);
                                item.put("streamType", effType);
                                item.put("referer", effRef);
                                if (!effOrigin.isEmpty()) item.put("origin", effOrigin);
                                item.put("userAgent", chosenUa);
                                item.put("serverLabel", bypass ? "全帧文档钩子 #EXTM3U 抓流" : "全帧文档钩子抓流");
                                item.put("_capturedAtMs", System.currentTimeMillis());
                                if (durationSec > 0.0) item.put("durationSec", Math.round(durationSec * 10.0) / 10.0);
                                capturedStreams.put(u, item);
                                if (bypass) logs.add("全帧文档钩子已捕获伪装/跨域 #EXTM3U 播放流");
                                scheduleProbe.schedule(item);
                            } catch (Exception ignored) {}
                        }
                    }
                });

                wv.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                        String u = request.getUrl() != null ? request.getUrl().toString() : "";
                        if (!isAllowedHttpUrl(u)) return true;
                        // Never block legitimate cross-origin video player iframes; only block known ad hosts
                        if (!request.isForMainFrame()) {
                            return isSmartOrCustomAdUrl(u);
                        }
                        if (embedAutoLoaded[0] && !request.hasGesture() && !isSmartOrCustomAdUrl(u)) {
                            return false;
                        }
                        // Keep hidden WebView locked on the video site (or active auto-drilled embed host); block cross-domain ad jumps
                        String allowedEmbed = activeEmbedUrlRef[0];
                        boolean sameSite = isSameRootDomainForSniff(targetUrl, u);
                        boolean sameEmbed = !allowedEmbed.isEmpty() && isSameRootDomainForSniff(allowedEmbed, u);
                        if (!sameSite && !sameEmbed && !isSafeChallengeHostForSniff(u)) {
                            return true;
                        }
                        return false;
                    }

                    @Override
                    public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                        handler.cancel();
                    }

                    @Override
                    public void onPageFinished(final WebView view, String loadedUrl) {
                        super.onPageFinished(view, loadedUrl);
                        if (!settled.get()) {
                            final String drillPrefix = embedAutoLoaded[0]
                                    ? "window.__sfSavedGesture=null;window.__sfSavedLocked=false;window.__sfAllowAutoOverride=true;"
                                    : "";
                            view.evaluateJavascript(drillPrefix + sniffBootstrapJs, null);
                            sMainHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (!settled.get()) view.evaluateJavascript(drillPrefix + sniffBootstrapJs, null);
                                }
                            }, 350L);
                            sMainHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (!settled.get()) view.evaluateJavascript(drillPrefix + sniffBootstrapJs, null);
                                }
                            }, 950L);
                        }
                    }

                    @Override
                    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                        if (request != null && request.getUrl() != null) {
                            final String reqUrl = request.getUrl().toString();
                            if (!request.isForMainFrame() && NativeStore.INSTANCE.isCustomIgnoredAdHost(reqUrl)) {
                                return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                            }
                            boolean isVideoFetchDest = false;
                            boolean hasByteRange = false;
                            Map<String, String> interceptHdrs = request.getRequestHeaders();
                            if (interceptHdrs != null) {
                                for (Map.Entry<String, String> he : interceptHdrs.entrySet()) {
                                    if (he.getKey() == null || he.getValue() == null) continue;
                                    String hk = he.getKey().toLowerCase(Locale.ROOT);
                                    String hv = he.getValue().toLowerCase(Locale.ROOT);
                                    if (("sec-fetch-dest".equals(hk) && "video".equals(hv))
                                            || ("accept".equals(hk) && (hv.contains("video/") || hv.contains("mpegurl") || hv.contains("dash+xml")))) {
                                        isVideoFetchDest = true;
                                    } else if ("range".equals(hk) && hv.startsWith("bytes=")) {
                                        hasByteRange = true;
                                    }
                                }
                            }
                            boolean isGenericByteRange = hasByteRange && !SKIP_RANGE_ASSET_PATTERN.matcher(reqUrl).find();
                            if (isAllowedHttpUrl(reqUrl)
                                    && (STREAM_URL_PATTERN.matcher(reqUrl).find() || isVideoFetchDest || isGenericByteRange)
                                    && !isSmartOrCustomAdUrl(reqUrl)) {
                                String activeCtxPage = !activeEmbedUrlRef[0].isEmpty() ? activeEmbedUrlRef[0] : targetUrl;
                                String reqReferer = activeCtxPage;
                                String reqOrigin = "";
                                Map<String, String> reqHeaders = request.getRequestHeaders();
                                if (reqHeaders != null) {
                                    for (Map.Entry<String, String> entry : reqHeaders.entrySet()) {
                                        if (entry.getKey() == null) continue;
                                        if ("referer".equalsIgnoreCase(entry.getKey()) && entry.getValue() != null) {
                                            reqReferer = sanitizeHeaderValue(entry.getValue());
                                        } else if ("origin".equalsIgnoreCase(entry.getKey()) && entry.getValue() != null) {
                                            reqOrigin = sanitizeHeaderValue(entry.getValue());
                                        }
                                    }
                                }
                                // Normalize CDN self-referer while preserving real embed-player referer paths (e.g. f4splay.vip/e/...)
                                try {
                                    Uri streamUri = Uri.parse(reqUrl);
                                    Uri pageUri = Uri.parse(activeCtxPage);
                                    String streamHost = streamUri.getHost() != null ? streamUri.getHost().toLowerCase(Locale.ROOT) : "";
                                    String pageHost = pageUri.getHost() != null ? pageUri.getHost().toLowerCase(Locale.ROOT) : "";
                                    String pageOrigin = toOriginHomepage(activeCtxPage).replaceAll("/+$", "");
                                    if (!streamHost.isEmpty() && !pageHost.isEmpty() && !streamHost.equals(pageHost) && !pageOrigin.isEmpty()) {
                                        String refHost = "";
                                        String refPath = "";
                                        if (!reqReferer.isEmpty()) {
                                            Uri ru = Uri.parse(reqReferer);
                                            refHost = ru.getHost() != null ? ru.getHost().toLowerCase(Locale.ROOT) : "";
                                            refPath = ru.getPath() != null ? ru.getPath().toLowerCase(Locale.ROOT) : "";
                                        }
                                        boolean hasEmbedPath = refPath.contains("/e/") || refPath.contains("/embed") || refPath.contains("/play") || refPath.contains("/v/");
                                        if (reqReferer.isEmpty() || (refHost.equals(streamHost) && !hasEmbedPath)) {
                                            reqReferer = !activeEmbedUrlRef[0].isEmpty() ? activeEmbedUrlRef[0] : (pageOrigin + "/");
                                        }
                                        String refOrigin = !reqReferer.isEmpty() ? toOriginHomepage(reqReferer).replaceAll("/+$", "") : "";
                                        String originHost = "";
                                        if (!reqOrigin.isEmpty()) {
                                            Uri ou = Uri.parse(reqOrigin);
                                            originHost = ou.getHost() != null ? ou.getHost().toLowerCase(Locale.ROOT) : "";
                                        }
                                        if (reqOrigin.isEmpty() || originHost.equals(streamHost)) {
                                            reqOrigin = (!refOrigin.isEmpty() && (!refHost.equals(streamHost) || hasEmbedPath))
                                                    ? refOrigin
                                                    : pageOrigin;
                                        }
                                    }
                                } catch (Exception ignored) {
                                    // keep original headers if URI parsing fails
                                }
                                if (reqOrigin.isEmpty() && !reqReferer.isEmpty()) {
                                    reqOrigin = toOriginHomepage(reqReferer).replaceAll("/+$", "");
                                }
                                try {
                                    String sType = normalizeCapturedStreamType(reqUrl);
                                    JSONObject item = new JSONObject();
                                    item.put("streamUrl", reqUrl);
                                    item.put("streamType", sType);
                                    item.put("referer", reqReferer);
                                    if (!reqOrigin.isEmpty()) item.put("origin", reqOrigin);
                                    item.put("userAgent", chosenUa);
                                    item.put("serverLabel", "Android WebView 后台抓流");
                                    item.put("_capturedAtMs", System.currentTimeMillis());
                                    JSONObject existing = capturedStreams.get(reqUrl);
                                    if (existing == null) {
                                        if (ensureRoomForStreamCandidate(capturedStreams, MAX_CAPTURED_STREAMS)) {
                                            capturedStreams.put(reqUrl, item);
                                            scheduleProbe.schedule(item);
                                        }
                                    } else if (existing.optBoolean("adSuspect", false)
                                            && "tiny_ad_clip".equals(existing.optString("probeStatus", ""))
                                            && existing.optLong("contentLengthBytes", 0L) <= 0L
                                            && existing.optDouble("durationSec", 0.0) <= 0.0) {
                                        // Re-promote if real network request arrives for a URL previously flagged only by DOM heuristic
                                        existing.remove("adSuspect");
                                        existing.put("probeStatus", "pending");
                                        existing.put("_capturedAtMs", System.currentTimeMillis());
                                        scheduleProbe.schedule(existing);
                                    }
                                } catch (Exception ignored) {
                                    // ignore JSON record errors
                                }
                            }
                        }
                        return super.shouldInterceptRequest(view, request);
                    }
                });

                if (!referer.isEmpty() && isAllowedHttpUrl(referer)) {
                    Map<String, String> headers = new HashMap<>();
                    headers.put("Referer", referer);
                    wv.loadUrl(targetUrl, headers);
                } else {
                    wv.loadUrl(targetUrl);
                }

                final Runnable finishSniff = new Runnable() {
                    @Override
                    public void run() {
                        if (!settled.compareAndSet(false, true)) return;
                        if (pollHolder[0] != null) sMainHandler.removeCallbacks(pollHolder[0]);
                        if (timeoutHolder[0] != null) sMainHandler.removeCallbacks(timeoutHolder[0]);
                        String finalUrl = wv.getUrl() != null ? wv.getUrl() : targetUrl;
                        String cookies = readCookiesForUrlStatic(finalUrl);
                        if (cookies.isEmpty()) cookies = readCookiesForUrlStatic(targetUrl);
                        destroyHiddenWebViewStatic(wv);

                        List<JSONObject> allCaptured = new ArrayList<>();
                        synchronized (capturedStreams) {
                            allCaptured.addAll(capturedStreams.values());
                        }
                        List<JSONObject> nonAdOnly = new ArrayList<>();
                        boolean hadDeadStream = false;
                        boolean hadVerifiedReachable = false;
                        for (JSONObject s : allCaptured) {
                            if (isStreamDead(s)) hadDeadStream = true;
                            if (isStreamVerifiedReal(s) && s.optBoolean("segmentReachable", false)) hadVerifiedReachable = true;
                            if (!isStreamAdOrTinyClip(s)) nonAdOnly.add(s);
                        }
                        if (!nonAdOnly.isEmpty() || hadDeadStream) {
                            recordSniffTemplateObservation(
                                    activity,
                                    finalUrl.isEmpty() ? targetUrl : finalUrl,
                                    nonAdOnly.size(),
                                    filteredAdClipCountRef[0],
                                    hadDeadStream,
                                    hadVerifiedReachable
                            );
                        }
                        List<JSONObject> sorted = nonAdOnly.isEmpty() ? allCaptured : nonAdOnly;
                        Collections.sort(sorted, new Comparator<JSONObject>() {
                            @Override
                            public int compare(JSONObject a, JSONObject b) {
                                int rc = Integer.compare(streamCandidateRank(a), streamCandidateRank(b));
                                if (rc != 0) return rc;
                                long sb = b.optLong("contentLengthBytes", 0L) - a.optLong("contentLengthBytes", 0L);
                                if (Math.abs(sb) > 524288L) return sb > 0 ? 1 : -1;
                                double dd = b.optDouble("durationSec", 0.0) - a.optDouble("durationSec", 0.0);
                                if (Math.abs(dd) > 20.0) return dd > 0 ? 1 : -1;
                                long ct = b.optLong("_capturedAtMs", 0L) - a.optLong("_capturedAtMs", 0L);
                                return Long.compare(ct, 0L);
                            }
                        });
                        JSONArray streamsArr = new JSONArray();
                        for (JSONObject s : sorted) {
                            streamsArr.put(s);
                        }
                        JSONArray apisArr = new JSONArray();
                        synchronized (capturedApis) {
                            for (JSONObject a : capturedApis) {
                                apisArr.put(a);
                            }
                        }
                        JSONArray embedsArr = new JSONArray();
                        synchronized (capturedEmbeds) {
                            for (String em : capturedEmbeds) {
                                embedsArr.put(em);
                            }
                        }
                        if (challengeDetectedRef[0] && sorted.isEmpty()) {
                            logs.add("后台抓流检测到交互式人机验证，已提前结束以便一键验证后继续");
                        } else {
                            String gestureTag = savedGestureHint != null ? "有记忆手势" : "无记忆手势";
                            String adTag = filteredAdClipCountRef[0] > 0 ? (" · 已过滤广告 " + filteredAdClipCountRef[0]) : "";
                            boolean hasPostSavedTapStream = false;
                            if (savedGestureHint != null && usedSavedGestureTapRef[0] && firstSavedTapAtRef[0] > 0L) {
                                for (JSONObject s : nonAdOnly) {
                                    long capAt = s.optLong("_capturedAtMs", 0L);
                                    if (capAt == 0L || capAt >= firstSavedTapAtRef[0]) {
                                        hasPostSavedTapStream = true;
                                        break;
                                    }
                                }
                            }
                            if (hasPostSavedTapStream && simTapEffectiveLoggedRef.compareAndSet(false, true)) {
                                logs.add("记忆手势模拟点击已生效，已捕获 " + nonAdOnly.size() + " 条播放流");
                                sMainHandler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (!activity.isFinishing()) {
                                            Toast.makeText(activity.getApplicationContext(), "记忆手势点击已生效，已捕获播放流", Toast.LENGTH_SHORT).show();
                                        }
                                    }
                                });
                            }
                            logs.add("Android WebView 后台抓流完成：捕获 " + sorted.size() + " 条流 / " + apisArr.length() + " 个动态接口 / " + embedsArr.length() + " 个嵌入（" + gestureTag + " · 点击 " + realTapCountRef[0] + " 次" + adTag + "）");
                        }
                        JSONArray logsArr = new JSONArray();
                        for (String l : logs) {
                            logsArr.put(l);
                        }

                        JSONObject ret = new JSONObject();
                        try {
                            ret.put("used", true);
                            ret.put("available", true);
                            ret.put("challengeDetected", challengeDetectedRef[0] && sorted.isEmpty());
                            ret.put("cookies", cookies);
                            ret.put("userAgent", chosenUa);
                            ret.put("finalUrl", finalUrl);
                            ret.put("streams", streamsArr);
                            ret.put("capturedApis", apisArr);
                            ret.put("embeds", embedsArr);
                            ret.put("logs", logsArr);
                        } catch (Exception ignored) {}
                        if (callback != null) callback.onComplete(ret);
                    }
                };

                pollHolder[0] = new Runnable() {
                    @Override
                    public void run() {
                        if (settled.get() || activity.isFinishing()) {
                            return;
                        }
                        final String drillResetJs = embedAutoLoaded[0]
                                ? "window.__sfSavedGesture=null;window.__sfSavedLocked=false;"
                                : "";
                        wv.evaluateJavascript(
                                "(function(){" + drillResetJs
                                        + "window.__sfAllowAutoOverride=" + ((realTapCountRef[0] >= 2 || embedAutoLoaded[0]) ? "true" : "false") + ";"
                                        + sniffBootstrapJs + ";"
                                        + "var s=window.__sfCapturedStreams||[];window.__sfCapturedStreams=[];"
                                        + "var a=window.__sfCapturedApis||[];window.__sfCapturedApis=[];"
                                        + "var e=window.__sfCapturedEmbeds||[];window.__sfCapturedEmbeds=[];"
                                        + "var tap=window.__sfTapTarget||null;window.__sfTapTarget=null;"
                                        + "var h=document.documentElement?document.documentElement.outerHTML:'';"
                                        + "var cf=Boolean(window._cf_chl_opt||document.querySelector('script[src*=\"/cdn-cgi/challenge-platform/\"],iframe[src*=\"challenges.cloudflare.com\"],#challenge-error-text,#challenge-running,.cf-turnstile,input[name=\"cf-turnstile-response\"]'));"
                                        + "return JSON.stringify({s:s,a:a,e:e,tap:tap,cf:cf,t:document.title||'',hs:h.slice(0,4000)});})()",
                                new ValueCallback<String>() {
                                    @Override
                                    public void onReceiveValue(String value) {
                                        if (settled.get()) return;
                                        try {
                                            if (value != null && !"null".equals(value)) {
                                                Object parsed = new JSONTokener(value).nextValue();
                                                String jsonStr = parsed instanceof String ? (String) parsed : value;
                                                JSONObject obj = new JSONObject(jsonStr);
                                                boolean pageCf = obj.optBoolean("cf", false)
                                                        || looksLikeChallengePage(obj.optString("t", ""), obj.optString("hs", ""));
                                                if (pageCf) {
                                                    if (firstChallengeAt[0] == 0L) {
                                                        firstChallengeAt[0] = System.currentTimeMillis();
                                                    }
                                                } else {
                                                    firstChallengeAt[0] = 0L;
                                                }
                                                JSONArray sArr = obj.optJSONArray("s");
                                                if (sArr != null) {
                                                    for (int i = 0; i < sArr.length(); i++) {
                                                        JSONObject it = sArr.optJSONObject(i);
                                                        if (it == null) continue;
                                                        String u = it.optString("streamUrl", "");
                                                        boolean isExtM3u = "extm3u".equalsIgnoreCase(it.optString("sniffKind", ""));
                                                        if (!isAllowedHttpUrl(u) || (!isExtM3u && isSmartOrCustomAdUrl(u))) continue;
                                                        if (isExtM3u) {
                                                            it.put("streamType", "hls");
                                                            logs.add("后台响应头钩子已捕获伪装 MIME / #EXTM3U 播放流");
                                                        }
                                                        if (!it.has("userAgent")) it.put("userAgent", chosenUa);
                                                        if (!activeEmbedUrlRef[0].isEmpty() && !it.has("embedUrl")) {
                                                            it.put("embedUrl", activeEmbedUrlRef[0]);
                                                        }
                                                        // Normalize CDN self-referer on JS-side captures while preserving embed player referer/origin
                                                        try {
                                                            String activeCtxPage = !activeEmbedUrlRef[0].isEmpty() ? activeEmbedUrlRef[0] : targetUrl;
                                                            Uri su = Uri.parse(u);
                                                            Uri pu = Uri.parse(activeCtxPage);
                                                            String sh = su.getHost() != null ? su.getHost().toLowerCase(Locale.ROOT) : "";
                                                            String ph = pu.getHost() != null ? pu.getHost().toLowerCase(Locale.ROOT) : "";
                                                            String pageOrigin = toOriginHomepage(activeCtxPage).replaceAll("/+$", "");
                                                            if (!sh.isEmpty() && !ph.isEmpty() && !sh.equals(ph) && !pageOrigin.isEmpty()) {
                                                                String rr = it.optString("referer", "");
                                                                String rh = "";
                                                                String rp = "";
                                                                if (!rr.isEmpty()) {
                                                                    Uri ru = Uri.parse(rr);
                                                                    rh = ru.getHost() != null ? ru.getHost().toLowerCase(Locale.ROOT) : "";
                                                                    rp = ru.getPath() != null ? ru.getPath().toLowerCase(Locale.ROOT) : "";
                                                                }
                                                                boolean hasEmbedPath = rp.contains("/e/") || rp.contains("/embed") || rp.contains("/play") || rp.contains("/v/");
                                                                if (rr.isEmpty() || (rh.equals(sh) && !hasEmbedPath)) {
                                                                    rr = !activeEmbedUrlRef[0].isEmpty() ? activeEmbedUrlRef[0] : (pageOrigin + "/");
                                                                    it.put("referer", rr);
                                                                }
                                                                String refOrigin = !rr.isEmpty() ? toOriginHomepage(rr).replaceAll("/+$", "") : "";
                                                                String ro = it.optString("origin", "");
                                                                String oh = "";
                                                                if (!ro.isEmpty()) {
                                                                    Uri ou = Uri.parse(ro);
                                                                    oh = ou.getHost() != null ? ou.getHost().toLowerCase(Locale.ROOT) : "";
                                                                }
                                                                if (ro.isEmpty() || oh.equals(sh)) {
                                                                    String resolvedOrigin = (!refOrigin.isEmpty() && (!rh.equals(sh) || hasEmbedPath))
                                                                            ? refOrigin
                                                                            : pageOrigin;
                                                                    it.put("origin", resolvedOrigin);
                                                                }
                                                            }
                                                        } catch (Exception ignored) {
                                                        }
                                                        JSONObject existing = capturedStreams.get(u);
                                                        if (existing == null) {
                                                            if (it.optBoolean("adSuspect", false)) {
                                                                it.put("probeStatus", "tiny_ad_clip");
                                                                if (probedUrls.add("ad:" + u)) {
                                                                    filteredAdClipCountRef[0] += 1;
                                                                }
                                                            } else if (ensureRoomForStreamCandidate(capturedStreams, MAX_CAPTURED_STREAMS)) {
                                                                it.put("_capturedAtMs", System.currentTimeMillis());
                                                                capturedStreams.put(u, it);
                                                                scheduleProbe.schedule(it);
                                                            }
                                                        } else if (!it.optBoolean("adSuspect", false)
                                                                && existing.optBoolean("adSuspect", false)
                                                                && existing.optLong("contentLengthBytes", 0L) <= 0L
                                                                && existing.optDouble("durationSec", 0.0) <= 0.0) {
                                                            existing.remove("adSuspect");
                                                            existing.put("probeStatus", "pending");
                                                            existing.put("_capturedAtMs", System.currentTimeMillis());
                                                            scheduleProbe.schedule(existing);
                                                        } else if (isExtM3u && !isStreamVerifiedReal(existing)) {
                                                            existing.remove("adSuspect");
                                                            existing.put("streamType", "hls");
                                                            existing.put("probeStatus", "pending");
                                                            scheduleProbe.schedule(existing);
                                                        }
                                                    }
                                                }
                                                JSONArray aArr = obj.optJSONArray("a");
                                                if (aArr != null) {
                                                    for (int i = 0; i < aArr.length() && capturedApis.size() < 20; i++) {
                                                        JSONObject it = aArr.optJSONObject(i);
                                                        if (it != null) capturedApis.add(it);
                                                    }
                                                }
                                                JSONArray eArr = obj.optJSONArray("e");
                                                if (eArr != null) {
                                                    for (int i = 0; i < eArr.length() && capturedEmbeds.size() < 12; i++) {
                                                        String em = eArr.optString(i, "");
                                                        if (isAllowedHttpUrl(em)) capturedEmbeds.add(em);
                                                    }
                                                }
                                                // Deliver staged real async MotionEvent taps until a VERIFIED real feature stream is captured
                                                // (dynamic ad MP4 banners NEVER stop clicking the real player below!)
                                                long tapNow = System.currentTimeMillis();
                                                if (!hasVerifiedRealRef[0]
                                                        && !pageCf
                                                        && !tapInFlightRef[0]
                                                        && realTapCountRef[0] < 8
                                                        && (tapNow - startedAt) >= 500L
                                                        && (lastRealTapAtRef[0] == 0L || (tapNow - lastRealTapAtRef[0]) >= 1150L)) {
                                                    int curW = wv.getWidth() > 0 ? wv.getWidth() : wPx;
                                                    int curH = wv.getHeight() > 0 ? wv.getHeight() : hPx;
                                                    JSONObject tapObj = obj.optJSONObject("tap");
                                                    float tapX = -1f;
                                                    float tapY = -1f;
                                                    String tapKind = "";
                                                    String tapLabel = "";
                                                    if (tapObj != null) {
                                                        double nx = tapObj.optDouble("nx", -1.0);
                                                        double ny = tapObj.optDouble("ny", -1.0);
                                                        tapKind = tapObj.optString("kind", "");
                                                        tapLabel = tapObj.optString("label", "");
                                                        if (nx >= 0.01 && nx <= 0.99 && ny >= 0.01 && ny <= 0.99) {
                                                            tapX = (float) (nx * curW);
                                                            tapY = (float) (ny * curH);
                                                        }
                                                    } else if (savedGestureHint != null && realTapCountRef[0] >= 2) {
                                                        tapX = curW * 0.5f;
                                                        tapY = curH * (realTapCountRef[0] % 2 == 1 ? 0.36f : 0.48f);
                                                        tapKind = "center_fallback";
                                                    }
                                                    if (tapX > 10f && tapY > 10f && tapX < (curW - 10f) && tapY < (curH - 10f)) {
                                                        dispatchRealTapStatic(wv, tapX, tapY, settled, tapInFlightRef);
                                                        realTapCountRef[0] += 1;
                                                        lastRealTapAtRef[0] = tapNow;
                                                        int pctX = Math.round(tapX * 100f / curW);
                                                        int pctY = Math.round(tapY * 100f / curH);
                                                        String kindDisplay = tapKind.isEmpty() ? "auto" : tapKind;
                                                        boolean isSavedTap = savedGestureHint != null && tapKind.startsWith("saved_");
                                                        if (isSavedTap) {
                                                            usedSavedGestureTapRef[0] = true;
                                                            if (firstSavedTapAtRef[0] == 0L) {
                                                                firstSavedTapAtRef[0] = tapNow;
                                                            }
                                                            if (!savedGestureLoggedRef[0]) {
                                                                savedGestureLoggedRef[0] = true;
                                                                logs.add("已调用本站记忆播放手势 #" + realTapCountRef[0] + "（" + kindDisplay + (tapLabel.isEmpty() ? "" : ": " + tapLabel) + " · " + pctX + "%," + pctY + "%）");
                                                            } else {
                                                                logs.add("后台记忆手势重试点击 #" + realTapCountRef[0] + "（" + kindDisplay + " · " + pctX + "%," + pctY + "%）");
                                                            }
                                                            if (!savedTapToastShownRef[0]) {
                                                                savedTapToastShownRef[0] = true;
                                                                final String tapTip = "已按记忆位置模拟点击（" + kindDisplay + (tapLabel.isEmpty() ? "" : " · " + tapLabel) + "）";
                                                                sMainHandler.post(new Runnable() {
                                                                    @Override
                                                                    public void run() {
                                                                        if (!activity.isFinishing()) {
                                                                            Toast.makeText(activity.getApplicationContext(), tapTip, Toast.LENGTH_SHORT).show();
                                                                        }
                                                                    }
                                                                });
                                                            }
                                                        } else if (savedGestureHint != null) {
                                                            logs.add("记忆手势转自动探测 #" + realTapCountRef[0] + "（" + kindDisplay + " · " + pctX + "%," + pctY + "%）");
                                                        } else {
                                                            logs.add("无记忆手势 · 后台自动探测 #" + realTapCountRef[0] + "（" + kindDisplay + " · " + pctX + "%," + pctY + "%）");
                                                        }
                                                    }
                                                }
                                            }
                                        } catch (Exception ignored) {
                                            // keep polling
                                        }

                                        long now = System.currentTimeMillis();
                                        int nonAdSoFar = 0;
                                        synchronized (capturedStreams) {
                                            for (JSONObject s : capturedStreams.values()) {
                                                if (!isStreamAdOrTinyClip(s) && !isStreamDead(s)) nonAdSoFar++;
                                            }
                                        }
                                        long verifiedWaitMs = getRecommendedSettleWaitMs(
                                                activity,
                                                targetUrl,
                                                nonAdSoFar,
                                                filteredAdClipCountRef[0]
                                        );
                                        if (verifiedRealStreamAt[0] > 0L && (now - verifiedRealStreamAt[0]) >= verifiedWaitMs) {
                                            finishSniff.run();
                                            return;
                                        }
                                        // Only fall back to an unverified stream after generous grace so real feature streams below still win
                                        long unknownGraceMs = fallbackIsMp4Ref[0]
                                                ? (filteredAdClipCountRef[0] > 0 ? 7200L : 5500L)
                                                : (filteredAdClipCountRef[0] > 0 ? 4500L : 3800L);
                                        boolean embedPendingOrBooting = (!capturedEmbeds.isEmpty() && embedDrillCountRef[0] == 0)
                                                || (lastEmbedDrillAtRef[0] > 0L && (now - lastEmbedDrillAtRef[0]) < 4800L);
                                        if (verifiedRealStreamAt[0] == 0L
                                                && !embedPendingOrBooting
                                                && fallbackUnknownStreamAt[0] > 0L
                                                && (now - fallbackUnknownStreamAt[0]) >= unknownGraceMs) {
                                            finishSniff.run();
                                            return;
                                        }
                                        // Give saved gesture taps enough time to trigger iframe playback before drilling away
                                        long initialDrillDelay = (savedGestureHint != null) ? 3600L : 2400L;
                                        boolean savedTapGraceMet = (savedGestureHint == null) || realTapCountRef[0] >= 2 || (now - startedAt) >= 4200L;
                                        // Multi-iframe universal embed drill-in continues even if only tiny ad clips appeared!
                                        boolean canDrillNext = embedDrillCountRef[0] == 0
                                                ? ((now - startedAt) >= initialDrillDelay && savedTapGraceMet)
                                                : (embedDrillCountRef[0] < 3 && (now - lastEmbedDrillAtRef[0]) >= 4200L);
                                        if (!hasVerifiedRealRef[0]
                                                && canDrillNext
                                                && firstChallengeAt[0] == 0L
                                                && !capturedEmbeds.isEmpty()) {
                                            String chosenEmbed = "";
                                            synchronized (capturedEmbeds) {
                                                for (String em : capturedEmbeds) {
                                                    if (isAllowedHttpUrl(em)
                                                            && !triedEmbeds.contains(em)
                                                            && Pattern.compile("(?:yaplay|f4splay|f4scdn|f4jav|streamwish|filemoon|vidhide|dood|mixdrop|voe|luluvdo|earnvids|vtube|javplayer|jable|avgle|parse|jx|artplayer|dplayer|ckplayer|vid=|embed|player|/e/|/v/|/play|stream|video)", Pattern.CASE_INSENSITIVE).matcher(em).find()) {
                                                        chosenEmbed = em;
                                                        break;
                                                    }
                                                }
                                                if (chosenEmbed.isEmpty() && (now - startedAt) >= 3400L) {
                                                    for (String em : capturedEmbeds) {
                                                        if (isAllowedHttpUrl(em) && !triedEmbeds.contains(em)) {
                                                            chosenEmbed = em;
                                                            break;
                                                        }
                                                    }
                                                }
                                            }
                                            if (!chosenEmbed.isEmpty()) {
                                                embedAutoLoaded[0] = true;
                                                embedDrillCountRef[0] += 1;
                                                lastEmbedDrillAtRef[0] = now;
                                                triedEmbeds.add(chosenEmbed);
                                                activeEmbedUrlRef[0] = chosenEmbed;
                                                realTapCountRef[0] = 0;
                                                lastRealTapAtRef[0] = 0L;
                                                // Ensure drilled-in player iframe always gets a fair grace window to init + click play
                                                long extendedDeadline = Math.min(startedAt + 24000L, Math.max(deadlineAtRef[0], now + 7500L));
                                                if (extendedDeadline > deadlineAtRef[0]) {
                                                    deadlineAtRef[0] = extendedDeadline;
                                                    if (timeoutHolder[0] != null) {
                                                        sMainHandler.removeCallbacks(timeoutHolder[0]);
                                                        sMainHandler.postDelayed(timeoutHolder[0], Math.max(500L, extendedDeadline - now));
                                                    }
                                                }
                                                logs.add("主页面未直出流，后台静默模板自动下钻播放器 #" + embedDrillCountRef[0] + "：" + chosenEmbed);
                                                Map<String, String> embedHdrs = new HashMap<>();
                                                embedHdrs.put("Referer", targetUrl);
                                                wv.loadUrl(chosenEmbed, embedHdrs);
                                            }
                                        }
                                        // Early exit if interactive CF challenge persists past 2.8s with no verified streams
                                        if (!hasVerifiedRealRef[0]
                                                && firstChallengeAt[0] > 0L
                                                && (now - firstChallengeAt[0]) >= 2800L) {
                                            challengeDetectedRef[0] = true;
                                            finishSniff.run();
                                            return;
                                        }
                                        if (now >= deadlineAtRef[0]) {
                                            finishSniff.run();
                                            return;
                                        }
                                        if (pollHolder[0] != null && !settled.get()) {
                                            sMainHandler.postDelayed(pollHolder[0], 280L);
                                        }
                                    }
                                }
                        );
                    }
                };

                timeoutHolder[0] = new Runnable() {
                    @Override
                    public void run() {
                        finishSniff.run();
                    }
                };

                sMainHandler.postDelayed(pollHolder[0], 300L);
                sMainHandler.postDelayed(timeoutHolder[0], timeoutMs);
            }
        });
    }

    private static boolean isTrustedGitHubDownloadUrl(String rawUrl) {
        if (rawUrl == null) return false;
        try {
            URL u = new URL(rawUrl.trim());
            if (!"https".equalsIgnoreCase(u.getProtocol())) return false;
            String host = u.getHost();
            if (host == null) return false;
            String h = host.toLowerCase(Locale.ROOT);
            return "github.com".equals(h)
                    || h.endsWith(".github.com")
                    || h.endsWith(".githubusercontent.com");
        } catch (Exception e) {
            return false;
        }
    }

    private File getUpdatesCacheDir(boolean createIfMissing) throws Exception {
        Context ctx = getContext();
        if (ctx == null) {
            throw new Exception("应用上下文不可用");
        }
        File cacheDir = ctx.getCacheDir();
        File updatesDir = new File(cacheDir, "updates");
        if (createIfMissing && !updatesDir.exists() && !updatesDir.mkdirs()) {
            throw new Exception("无法创建更新缓存目录");
        }
        return updatesDir;
    }

    private File getUpdateApkFile() throws Exception {
        File updatesDir = getUpdatesCacheDir(true);
        File outFile = new File(updatesDir, UPDATE_APK_FILE_NAME);
        String baseCanonical = updatesDir.getCanonicalPath() + File.separator;
        String fileCanonical = outFile.getCanonicalPath();
        if (!fileCanonical.startsWith(baseCanonical)) {
            throw new Exception("无效的更新文件路径");
        }
        return outFile;
    }

    private long readCurrentVersionCode(Context ctx) {
        try {
            PackageManager pm = ctx.getPackageManager();
            PackageInfo info = pm.getPackageInfo(ctx.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode()
                    : info.versionCode;
        } catch (Exception ignored) {
            return -1L;
        }
    }

    private void recordInstallerLaunch() {
        lastInstallerLaunchAtMs = System.currentTimeMillis();
        try {
            Context ctx = getContext();
            if (ctx == null) return;
            SharedPreferences prefs = ctx.getSharedPreferences(UPDATE_PREFS_NAME, Context.MODE_PRIVATE);
            int nextLaunchCount = prefs.getInt(KEY_INSTALL_LAUNCH_COUNT, 0) + 1;
            long currentVersion = readCurrentVersionCode(ctx);
            SharedPreferences.Editor editor = prefs.edit()
                    .putInt(KEY_INSTALL_LAUNCH_COUNT, nextLaunchCount);
            if (currentVersion > 0L && prefs.getLong(KEY_LAST_SEEN_VERSION_CODE, -1L) <= 0L) {
                editor.putLong(KEY_LAST_SEEN_VERSION_CODE, currentVersion);
            }
            editor.apply();
        } catch (Exception ignored) {
            // keep silent
        }
    }

    private void cleanupOtherFilesInUpdatesDir(File keepFile) {
        try {
            File dir = keepFile.getParentFile();
            if (dir == null || !dir.isDirectory()) return;
            String baseCanonical = dir.getCanonicalPath() + File.separator;
            String keepName = keepFile.getName();
            File[] children = dir.listFiles();
            if (children == null) return;
            for (File child : children) {
                if (child == null || !child.isFile()) continue;
                String name = child.getName();
                if (keepName.equals(name)) continue;
                if (!name.endsWith(".apk") && !name.endsWith(".tmp") && !name.endsWith(".part")) {
                    continue;
                }
                try {
                    String childCanonical = child.getCanonicalPath();
                    if (!childCanonical.startsWith(baseCanonical)) continue;
                    //noinspection ResultOfMethodCallIgnored
                    child.delete();
                } catch (Exception ignored) {
                    // keep silent
                }
            }
        } catch (Exception ignored) {
            // keep silent
        }
    }

    private JSObject performSilentUpdateCacheCleanup(boolean force) {
        JSObject result = new JSObject();
        int deletedCount = 0;
        long freedBytes = 0L;
        boolean skipped = false;
        try {
            Context ctx = getContext();
            if (ctx == null || updateTransferInProgress.get()) {
                result.put("deletedCount", 0);
                result.put("freedBytes", 0L);
                result.put("skipped", true);
                return result;
            }
            long now = System.currentTimeMillis();
            SharedPreferences prefs = ctx.getSharedPreferences(UPDATE_PREFS_NAME, Context.MODE_PRIVATE);
            long currentVersion = readCurrentVersionCode(ctx);
            long lastSeenVersion = prefs.getLong(KEY_LAST_SEEN_VERSION_CODE, -1L);
            int completedCount = prefs.getInt(KEY_COMPLETED_INSTALL_COUNT, 0);
            int launchCount = prefs.getInt(KEY_INSTALL_LAUNCH_COUNT, 0);

            boolean versionBumped = lastSeenVersion > 0L && currentVersion > lastSeenVersion;
            if (versionBumped) {
                completedCount += 1;
            }

            SharedPreferences.Editor editor = prefs.edit();
            if (currentVersion > 0L && currentVersion != lastSeenVersion) {
                editor.putLong(KEY_LAST_SEEN_VERSION_CODE, currentVersion);
            }
            if (versionBumped) {
                editor.putInt(KEY_COMPLETED_INSTALL_COUNT, completedCount);
            }

            File updatesDir = getUpdatesCacheDir(false);
            boolean inGraceWindow = (lastInstallerLaunchAtMs > 0L)
                    && (now - lastInstallerLaunchAtMs < INSTALLER_GRACE_WINDOW_MS);

            boolean cycleDue = (completedCount >= CLEANUP_EVERY_N_INSTALLS)
                    || (launchCount >= CLEANUP_EVERY_N_INSTALLS)
                    || force;

            if (updatesDir.exists() && updatesDir.isDirectory()) {
                String baseCanonical = updatesDir.getCanonicalPath() + File.separator;
                File mainApk = new File(updatesDir, UPDATE_APK_FILE_NAME);
                boolean mainApkExpired = mainApk.exists()
                        && mainApk.isFile()
                        && (now - mainApk.lastModified() >= STALE_APK_MAX_AGE_MS);
                boolean shouldPurgeMainApk = (cycleDue || mainApkExpired) && !inGraceWindow;

                File[] children = updatesDir.listFiles();
                if (children != null) {
                    for (File child : children) {
                        if (child == null || !child.isFile()) continue;
                        String name = child.getName();
                        boolean shouldDelete = false;
                        if (UPDATE_TMP_FILE_NAME.equals(name)) {
                            shouldDelete = force || (now - child.lastModified() >= STALE_TMP_MAX_AGE_MS);
                        } else if (UPDATE_APK_FILE_NAME.equals(name)) {
                            shouldDelete = shouldPurgeMainApk;
                        } else if (name.endsWith(".tmp") || name.endsWith(".apk") || name.endsWith(".part")) {
                            shouldDelete = true;
                        }
                        if (!shouldDelete) continue;
                        try {
                            String childCanonical = child.getCanonicalPath();
                            if (!childCanonical.startsWith(baseCanonical)) continue;
                            long size = Math.max(0L, child.length());
                            if (child.delete()) {
                                deletedCount += 1;
                                freedBytes += size;
                            }
                        } catch (Exception ignored) {
                            // keep silent
                        }
                    }
                }

                if (shouldPurgeMainApk) {
                    editor.putInt(KEY_COMPLETED_INSTALL_COUNT, 0);
                    editor.putInt(KEY_INSTALL_LAUNCH_COUNT, 0);
                    editor.putLong(KEY_LAST_CLEANUP_AT_MS, now);
                } else if (cycleDue && inGraceWindow) {
                    skipped = true;
                }
            } else if (cycleDue && !inGraceWindow) {
                editor.putInt(KEY_COMPLETED_INSTALL_COUNT, 0);
                editor.putInt(KEY_INSTALL_LAUNCH_COUNT, 0);
                editor.putLong(KEY_LAST_CLEANUP_AT_MS, now);
            }

            editor.apply();
        } catch (Exception ignored) {
            skipped = true;
        }
        result.put("deletedCount", deletedCount);
        result.put("freedBytes", freedBytes);
        result.put("skipped", skipped);
        return result;
    }

    private void scheduleSilentUpdateCacheCleanup(final boolean force) {
        long now = System.currentTimeMillis();
        if (!force && (now - lastUpdateCleanupCheckAtMs < CLEANUP_MIN_CHECK_INTERVAL_MS)) {
            return;
        }
        if (updateTransferInProgress.get() || !updateCleanupRunning.compareAndSet(false, true)) {
            return;
        }
        lastUpdateCleanupCheckAtMs = now;
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                    performSilentUpdateCacheCleanup(force);
                } catch (Throwable ignored) {
                    // completely silent
                } finally {
                    updateCleanupRunning.set(false);
                }
            }
        }, "sf-update-cache-cleanup");
        worker.setDaemon(true);
        worker.start();
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }

    private JSObject launchApkInstallerInternal(Activity activity, File apkFile) {
        JSObject ret = new JSObject();
        ret.put("downloaded", true);
        ret.put("fileName", apkFile.getName());
        if (activity == null || activity.isFinishing()) {
            ret.put("installedPromptOpened", false);
            ret.put("error", "activity_unavailable");
            return ret;
        }
        PackageManager pm = activity.getPackageManager();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !pm.canRequestPackageInstalls()) {
            Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
            permIntent.setData(Uri.parse("package:" + activity.getPackageName()));
            permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                activity.startActivity(permIntent);
            } catch (Exception ignored) {
                // ignore if settings screen unavailable
            }
            ret.put("needsPermission", true);
            ret.put("installedPromptOpened", false);
            return ret;
        }
        try {
            Uri contentUri = FileProvider.getUriForFile(
                    activity,
                    activity.getPackageName() + ".fileprovider",
                    apkFile
            );
            Intent installIntent = new Intent(Intent.ACTION_VIEW);
            installIntent.setDataAndType(contentUri, "application/vnd.android.package-archive");
            installIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(installIntent);
            recordInstallerLaunch();
            ret.put("needsPermission", false);
            ret.put("installedPromptOpened", true);
            return ret;
        } catch (Exception e) {
            ret.put("installedPromptOpened", false);
            ret.put("error", e.getMessage() != null ? e.getMessage() : "拉起安装器失败");
            return ret;
        }
    }

    @PluginMethod
    public void getAppInfo(PluginCall call) {
        try {
            Activity activity = getActivity();
            String pkg = activity != null ? activity.getPackageName() : getContext().getPackageName();
            PackageManager pm = getContext().getPackageManager();
            PackageInfo info = pm.getPackageInfo(pkg, 0);
            long versionCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode()
                    : info.versionCode;
            scheduleSilentUpdateCacheCleanup(false);
            JSObject ret = new JSObject();
            ret.put("packageName", pkg);
            ret.put("versionName", info.versionName != null ? info.versionName : "0.0.0");
            ret.put("versionCode", versionCode);
            ret.put("isNative", true);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject(e.getMessage() != null ? e.getMessage() : "读取应用版本失败");
        }
    }

    @PluginMethod
    public void cleanupUpdateCache(final PluginCall call) {
        final boolean force = call.getBoolean("force", false);
        if (updateTransferInProgress.get() || !updateCleanupRunning.compareAndSet(false, true)) {
            JSObject skipped = new JSObject();
            skipped.put("deletedCount", 0);
            skipped.put("freedBytes", 0L);
            skipped.put("skipped", true);
            call.resolve(skipped);
            return;
        }
        lastUpdateCleanupCheckAtMs = System.currentTimeMillis();
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                JSObject res;
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                    res = performSilentUpdateCacheCleanup(force);
                } catch (Throwable ignored) {
                    res = new JSObject();
                    res.put("deletedCount", 0);
                    res.put("freedBytes", 0L);
                    res.put("skipped", true);
                } finally {
                    updateCleanupRunning.set(false);
                }
                final JSObject finalRes = res;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        call.resolve(finalRes);
                    }
                });
            }
        }, "sf-update-cache-cleanup");
        worker.setDaemon(true);
        worker.start();
    }

    @PluginMethod
    public void installDownloadedApk(PluginCall call) {
        final Activity activity = getActivity();
        try {
            File apkFile = getUpdateApkFile();
            if (!apkFile.exists() || apkFile.length() < 1024) {
                call.reject("未找到已下载的更新安装包，请重新下载");
                return;
            }
            call.resolve(launchApkInstallerInternal(activity, apkFile));
        } catch (Exception e) {
            call.reject(e.getMessage() != null ? e.getMessage() : "安装失败");
        }
    }

    @PluginMethod
    public void downloadAndInstallApk(final PluginCall call) {
        final String startUrl = call.getString("url", "");
        final String expectedShaRaw = call.getString("sha256", "");
        final String expectedSha = expectedShaRaw != null ? expectedShaRaw.trim().toLowerCase(Locale.ROOT) : "";
        if (!isTrustedGitHubDownloadUrl(startUrl)) {
            call.reject("仅允许从受信任的 GitHub HTTPS 地址下载更新包");
            return;
        }
        final Activity activity = getActivity();
        if (!updateTransferInProgress.compareAndSet(false, true)) {
            call.reject("正在下载更新包，请稍候");
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                InputStream in = null;
                FileOutputStream out = null;
                File tempFile = null;
                try {
                    File finalFile = getUpdateApkFile();
                    tempFile = new File(finalFile.getParentFile(), UPDATE_TMP_FILE_NAME);
                    String currentUrl = startUrl;
                    int redirects = 0;
                    while (true) {
                        if (!isTrustedGitHubDownloadUrl(currentUrl)) {
                            throw new Exception("重定向地址不在受信任的 GitHub 域名范围内");
                        }
                        conn = ProxyRouter.openConnection(new URL(currentUrl), true);
                        conn.setInstanceFollowRedirects(false);
                        conn.setConnectTimeout(15000);
                        conn.setReadTimeout(30000);
                        conn.setRequestProperty("User-Agent", "CloudStreamForge-Updater");
                        conn.setRequestProperty("Accept", "application/octet-stream, */*");
                        int code = conn.getResponseCode();
                        if (code == HttpURLConnection.HTTP_MOVED_PERM
                                || code == HttpURLConnection.HTTP_MOVED_TEMP
                                || code == HttpURLConnection.HTTP_SEE_OTHER
                                || code == 307 || code == 308) {
                            String loc = conn.getHeaderField("Location");
                            conn.disconnect();
                            conn = null;
                            if (loc == null || loc.trim().isEmpty() || redirects >= 6) {
                                throw new Exception("更新包下载重定向异常");
                            }
                            currentUrl = new URL(new URL(currentUrl), loc.trim()).toString();
                            redirects++;
                            continue;
                        }
                        if (code < 200 || code >= 300) {
                            throw new Exception("下载失败 (HTTP " + code + ")");
                        }
                        break;
                    }

                    long parsedTotal = -1L;
                    try {
                        String clHeader = conn.getHeaderField("Content-Length");
                        if (clHeader != null && !clHeader.trim().isEmpty()) {
                            parsedTotal = Long.parseLong(clHeader.trim());
                        }
                    } catch (Exception ignored) {
                        parsedTotal = conn.getContentLength();
                    }
                    final long totalBytes = parsedTotal;
                    in = new BufferedInputStream(conn.getInputStream());
                    out = new FileOutputStream(tempFile);
                    MessageDigest digest = MessageDigest.getInstance("SHA-256");
                    byte[] buffer = new byte[16384];
                    long downloaded = 0L;
                    long lastEmitMs = 0L;
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                        digest.update(buffer, 0, read);
                        downloaded += read;
                        long now = System.currentTimeMillis();
                        if (now - lastEmitMs >= 160L || (totalBytes > 0 && downloaded >= totalBytes)) {
                            lastEmitMs = now;
                            final JSObject prog = new JSObject();
                            prog.put("downloaded", downloaded);
                            prog.put("total", totalBytes);
                            prog.put("percent", totalBytes > 0 ? Math.min(100, Math.round((downloaded * 100f) / totalBytes)) : -1);
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    notifyListeners("appUpdateProgress", prog);
                                }
                            });
                        }
                    }
                    out.flush();
                    out.close();
                    out = null;
                    in.close();
                    in = null;
                    conn.disconnect();
                    conn = null;

                    if (downloaded < 4096) {
                        throw new Exception("下载的安装包体积异常，请重试");
                    }
                    String actualSha = bytesToHex(digest.digest());
                    if (!expectedSha.isEmpty() && expectedSha.matches("^[a-f0-9]{64}$") && !expectedSha.equals(actualSha)) {
                        throw new Exception("安装包校验失败（SHA-256 不一致），已取消安装");
                    }
                    if (finalFile.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        finalFile.delete();
                    }
                    if (!tempFile.renameTo(finalFile)) {
                        throw new Exception("保存更新安装包失败");
                    }
                    tempFile = null;
                    cleanupOtherFilesInUpdatesDir(finalFile);

                    final File readyApk = finalFile;
                    final String verifiedSha = actualSha;
                    final long finalSize = downloaded;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            JSObject res = launchApkInstallerInternal(activity, readyApk);
                            res.put("sha256", verifiedSha);
                            res.put("sizeBytes", finalSize);
                            call.resolve(res);
                        }
                    });
                } catch (final Exception e) {
                    if (tempFile != null && tempFile.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        tempFile.delete();
                    }
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            call.reject(e.getMessage() != null ? e.getMessage() : "下载更新失败");
                        }
                    });
                } finally {
                    try {
                        if (out != null) out.close();
                    } catch (Exception ignored) {
                    }
                    try {
                        if (in != null) in.close();
                    } catch (Exception ignored) {
                    }
                    if (conn != null) conn.disconnect();
                    updateTransferInProgress.set(false);
                }
            }
        }).start();
    }

    private int[] computeScreenDockRect(double cssX, double cssY, double cssW, double cssH, double cssFullH, double cssOffsetY) {
        Context ctx = getContext();
        float density = (ctx != null) ? ctx.getResources().getDisplayMetrics().density : 1f;
        int originX = 0;
        int originY = 0;
        try {
            if (getBridge() != null && getBridge().getWebView() != null) {
                WebView wv = getBridge().getWebView();
                int[] loc = new int[2];
                wv.getLocationOnScreen(loc);
                originX = loc[0];
                originY = loc[1];
                density = wv.getResources().getDisplayMetrics().density;
            }
        } catch (Exception ignored) {
        }
        int sx = originX + (int) Math.round(cssX * density);
        int sy = originY + (int) Math.round(cssY * density);
        int sw = Math.max(0, (int) Math.round(cssW * density));
        int sh = Math.max(0, (int) Math.round(cssH * density));
        int sFullH = Math.max(sh, (int) Math.round(cssFullH * density));
        int sOffY = (int) Math.round(cssOffsetY * density);
        return new int[]{sx, sy, sw, sh, sFullH, sOffY};
    }

    @PluginMethod
    public void isFloatingPipRunning(PluginCall call) {
        Context ctx = getContext();
        boolean canDraw = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || (ctx != null && Settings.canDrawOverlays(ctx));
        JSObject ret = new JSObject();
        ret.put("running", FloatingPipService.isRunning());
        ret.put("ready", FloatingPipService.isReady());
        ret.put("firstFrameRendered", FloatingPipService.isFirstFrameRendered());
        ret.put("warmingUp", FloatingPipService.isWarmingUpState());
        ret.put("allowDockMode", FloatingPipService.isAllowDockMode());
        ret.put("launchSeq", FloatingPipService.getLaunchSeq());
        ret.put("revealed", FloatingPipService.isRevealed());
        ret.put("mode", FloatingPipService.getMode());
        ret.put("playing", FloatingPipService.isPlayingState());
        ret.put("buffering", FloatingPipService.isBuffering());
        ret.put("canDrawOverlays", canDraw);
        ret.put("muted", FloatingPipService.isMutedState());
        ret.put("positionMs", FloatingPipService.getCurrentPositionMs());
        ret.put("durationMs", FloatingPipService.getDurationMs());
        ret.put("videoWidth", FloatingPipService.getVideoWidth());
        ret.put("videoHeight", FloatingPipService.getVideoHeight());
        ret.put("usingWebViewRelay", FloatingPipService.isUsingWebViewRelay());
        String curUrl = FloatingPipService.getCurrentUrl();
        if (!curUrl.isEmpty()) {
            ret.put("url", curUrl);
        }
        String lastErr = FloatingPipService.getLastError();
        if (!lastErr.isEmpty()) {
            ret.put("error", lastErr);
        }
        ret.put("androidSdk", Build.VERSION.SDK_INT);
        ret.put("androidRelease", Build.VERSION.RELEASE != null ? Build.VERSION.RELEASE : "");
        ret.put("subtitleEnabled", FloatingPipService.isSubtitleEnabled());
        ret.put("subtitleMode", FloatingPipService.getSubtitleMode());
        ret.put("subtitleFontSize", FloatingPipService.getSubtitleFontSize());
        ret.put("subtitleEnginePref", FloatingPipService.getSubtitleEnginePref());
        ret.put("subtitleCloudProvider", FloatingPipService.getSubtitleCloudProvider());
        ret.put("subtitleActiveEngine", FloatingPipService.getSubtitleActiveEngine());
        ret.put("subtitleJa", FloatingPipService.getSubtitleJa());
        ret.put("subtitleZh", FloatingPipService.getSubtitleZh());
        ret.put("subtitleStatus", FloatingPipService.getSubtitleStatus());
        ret.put("subtitleEngine", FloatingPipService.getSubtitleEngine());
        ret.put("subtitleSeq", FloatingPipService.getSubtitleSeq());
        ret.put("subtitleSyncEnabled", FloatingPipService.isSubtitleSyncEnabled());
        ret.put("subtitleKaraokeEnabled", FloatingPipService.isSubtitleKaraokeEnabled());
        ret.put("subtitleSyncBuffering", FloatingPipService.isSubtitleSyncBuffering());
        ret.put("subtitleSyncLeadMs", FloatingPipService.getSubtitleSyncLeadMs());
        ret.put("subtitleMeasuredLatencyMs", FloatingPipService.getSubtitleMeasuredLatencyMs());
        ret.put("subtitleMeasuredAsrMs", FloatingPipService.getSubtitleMeasuredAsrMs());
        ret.put("subtitleMeasuredTranslateMs", FloatingPipService.getSubtitleMeasuredTranslateMs());
        ret.put("subtitleMeasuredRtf", (double) FloatingPipService.getSubtitleMeasuredRtf());
        ret.put("subtitleLocalModel", FloatingPipService.getSubtitleLocalModel());
        ret.put("subtitleSyncStrategy", FloatingPipService.getSubtitleSyncStrategy());
        ret.put("subtitleSyncOffsetMs", FloatingPipService.getSubtitleSyncOffsetMs());
        ret.put("subtitleKaraokeProgress", FloatingPipService.getSubtitleKaraokeProgress());
        ret.put("subtitleSherpaAvailable", SherpaLocalRecognizer.isLibraryAvailable());
        ret.put("subtitleModelDownloaded", ctx != null && SherpaLocalRecognizer.isModelDownloaded(ctx));
        ret.put("subtitleModelDownloading", SherpaLocalRecognizer.isDownloading());
        ret.put("subtitleModelProgress", SherpaLocalRecognizer.getDownloadProgress());
        ret.put("subtitleModelStatus", SherpaLocalRecognizer.getDownloadStatus());
        ret.put("subtitleModelSizeBytes", ctx != null ? SherpaLocalRecognizer.getDownloadedSizeBytes(ctx) : 0L);
        call.resolve(ret);
    }

    @PluginMethod
    public void setFloatingPipSubtitle(PluginCall call) {
        try {
            boolean enabled = call.getBoolean("enabled", false);
            String mode = call.getString("mode", FloatingPipService.getSubtitleMode());
            String fontSize = call.getString("fontSize", FloatingPipService.getSubtitleFontSize());
            String enginePref = call.getString("enginePref", FloatingPipService.getSubtitleEnginePref());
            String cloudProvider = call.getString("cloudProvider", FloatingPipService.getSubtitleCloudProvider());
            String cloudEndpoint = call.hasOption("cloudEndpoint")
                    ? call.getString("cloudEndpoint", "")
                    : FloatingPipService.getSubtitleCloudEndpoint();
            boolean syncEnabled = call.hasOption("syncEnabled")
                    ? call.getBoolean("syncEnabled", true)
                    : FloatingPipService.isSubtitleSyncEnabled();
            boolean karaokeEnabled = call.hasOption("karaokeEnabled")
                    ? call.getBoolean("karaokeEnabled", true)
                    : FloatingPipService.isSubtitleKaraokeEnabled();
            String localModel = call.hasOption("localModel")
                    ? call.getString("localModel", FloatingPipService.getSubtitleLocalModel())
                    : FloatingPipService.getSubtitleLocalModel();
            String senseVoicePrecision = call.hasOption("senseVoicePrecision")
                    ? call.getString("senseVoicePrecision", FloatingPipService.getSubtitleSenseVoicePrecision())
                    : FloatingPipService.getSubtitleSenseVoicePrecision();
            String tinyAsrDecodeMode = call.hasOption("tinyAsrDecodeMode")
                    ? call.getString("tinyAsrDecodeMode", FloatingPipService.getSubtitleTinyAsrDecodeMode())
                    : FloatingPipService.getSubtitleTinyAsrDecodeMode();
            String openAsrQuant = call.hasOption("openAsrQuant")
                    ? call.getString("openAsrQuant", FloatingPipService.getSubtitleOpenAsrQuant())
                    : FloatingPipService.getSubtitleOpenAsrQuant();
            String asrLanguage = call.hasOption("asrLanguage")
                    ? call.getString("asrLanguage", FloatingPipService.getSubtitleAsrLanguage())
                    : FloatingPipService.getSubtitleAsrLanguage();
            boolean asrUseItn = call.hasOption("asrUseItn")
                    ? call.getBoolean("asrUseItn", FloatingPipService.isSubtitleAsrUseItn())
                    : FloatingPipService.isSubtitleAsrUseItn();
            int asrThreads = call.hasOption("asrThreads")
                    ? call.getInt("asrThreads", FloatingPipService.getSubtitleAsrThreads())
                    : FloatingPipService.getSubtitleAsrThreads();
            String vadMode = call.hasOption("vadMode")
                    ? call.getString("vadMode", FloatingPipService.getSubtitleVadMode())
                    : FloatingPipService.getSubtitleVadMode();
            int streamingChunkMs = call.hasOption("streamingChunkMs")
                    ? call.getInt("streamingChunkMs", FloatingPipService.getSubtitleStreamingChunkMs())
                    : FloatingPipService.getSubtitleStreamingChunkMs();
            int streamingOverlapMs = call.hasOption("streamingOverlapMs")
                    ? call.getInt("streamingOverlapMs", FloatingPipService.getSubtitleStreamingOverlapMs())
                    : FloatingPipService.getSubtitleStreamingOverlapMs();
            String syncStrategy = call.hasOption("syncStrategy")
                    ? call.getString("syncStrategy", FloatingPipService.getSubtitleSyncStrategy())
                    : FloatingPipService.getSubtitleSyncStrategy();
            int syncOffsetMs = call.hasOption("syncOffsetMs")
                    ? call.getInt("syncOffsetMs", FloatingPipService.getSubtitleSyncOffsetMs())
                    : FloatingPipService.getSubtitleSyncOffsetMs();

            boolean ok = FloatingPipService.setSubtitleConfigStatic(
                    enabled,
                    mode,
                    fontSize,
                    enginePref,
                    cloudProvider,
                    cloudEndpoint,
                    syncEnabled,
                    karaokeEnabled,
                    localModel,
                    senseVoicePrecision,
                    tinyAsrDecodeMode,
                    openAsrQuant,
                    asrLanguage,
                    asrUseItn,
                    asrThreads,
                    vadMode,
                    streamingChunkMs,
                    streamingOverlapMs,
                    syncStrategy,
                    syncOffsetMs
            );
            JSObject ret = new JSObject();
            ret.put("ok", ok);
            ret.put("enabled", FloatingPipService.isSubtitleEnabled());
            ret.put("mode", FloatingPipService.getSubtitleMode());
            ret.put("fontSize", FloatingPipService.getSubtitleFontSize());
            ret.put("enginePref", FloatingPipService.getSubtitleEnginePref());
            ret.put("cloudProvider", FloatingPipService.getSubtitleCloudProvider());
            ret.put("syncEnabled", FloatingPipService.isSubtitleSyncEnabled());
            ret.put("karaokeEnabled", FloatingPipService.isSubtitleKaraokeEnabled());
            ret.put("localModel", FloatingPipService.getSubtitleLocalModel());
            ret.put("senseVoicePrecision", FloatingPipService.getSubtitleSenseVoicePrecision());
            ret.put("tinyAsrDecodeMode", FloatingPipService.getSubtitleTinyAsrDecodeMode());
            ret.put("openAsrQuant", FloatingPipService.getSubtitleOpenAsrQuant());
            ret.put("asrLanguage", FloatingPipService.getSubtitleAsrLanguage());
            ret.put("asrUseItn", FloatingPipService.isSubtitleAsrUseItn());
            ret.put("asrThreads", FloatingPipService.getSubtitleAsrThreads());
            ret.put("vadMode", FloatingPipService.getSubtitleVadMode());
            ret.put("streamingChunkMs", FloatingPipService.getSubtitleStreamingChunkMs());
            ret.put("streamingOverlapMs", FloatingPipService.getSubtitleStreamingOverlapMs());
            ret.put("syncStrategy", FloatingPipService.getSubtitleSyncStrategy());
            ret.put("syncOffsetMs", FloatingPipService.getSubtitleSyncOffsetMs());
            call.resolve(ret);
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(getContext(), "plugin_bridge", "error", "setFloatingPipSubtitle", t, Thread.currentThread().getName());
            JSObject ret = new JSObject();
            ret.put("ok", false);
            ret.put("error", t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            call.resolve(ret);
        }
    }

    @PluginMethod
    public void skipSubtitleSyncWait(PluginCall call) {
        FloatingPipService.skipSubtitleSyncWaitStatic();
        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void manageSubtitleModel(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        try {
            String action = call.getString("action", "status");
            String model = LiveSubtitleEngine.normalizeLocalModel(
                    call.getString("model", LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE)
            );
            String precision = call.getString("precision", SherpaLocalRecognizer.PRECISION_INT8);
            String quant = call.hasOption("quant")
                    ? call.getString("quant", OpenAsrLocalRecognizer.QUANT_Q4_K)
                    : precision;
            String customUrl = call.getString("customUrl", "");
            String githubRepo = call.getString("githubRepo", "");

            boolean isTiny = LiveSubtitleEngine.LOCAL_MODEL_TINYASR.equals(model);
            boolean isOpenAsr = LiveSubtitleEngine.LOCAL_MODEL_OPENASR.equals(model);
            boolean isAnime = LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE_ANIME_JA.equals(model);
            String sherpaVariant = isAnime ? SherpaLocalRecognizer.VARIANT_ANIME_JA : SherpaLocalRecognizer.VARIANT_OFFICIAL;

            if ("download".equalsIgnoreCase(action)) {
                if (isTiny) {
                    TinyAsrLocalRecognizer.startModelDownload(ctx);
                } else if (isOpenAsr) {
                    OpenAsrLocalRecognizer.startModelDownload(ctx, quant);
                } else {
                    SherpaLocalRecognizer.startModelDownload(ctx, precision, sherpaVariant, customUrl, githubRepo);
                }
            } else if ("cancel".equalsIgnoreCase(action)) {
                if (isTiny) {
                    TinyAsrLocalRecognizer.cancelDownload(ctx);
                } else if (isOpenAsr) {
                    OpenAsrLocalRecognizer.cancelDownload(ctx);
                } else {
                    SherpaLocalRecognizer.cancelDownload(ctx);
                }
            } else if ("delete".equalsIgnoreCase(action)) {
                if (isTiny) {
                    TinyAsrLocalRecognizer.deleteModel(ctx);
                } else if (isOpenAsr) {
                    String deleteQuant = (call.hasOption("quant") || call.hasOption("precision")) ? quant : null;
                    OpenAsrLocalRecognizer.deleteModel(ctx, deleteQuant);
                } else {
                    String deleteTarget = call.hasOption("precision") ? precision : null;
                    SherpaLocalRecognizer.deleteModel(ctx, deleteTarget, sherpaVariant);
                }
                FloatingPipService.notifySubtitleModelChangedStatic();
            }

            JSObject ret = new JSObject();
            ret.put("ok", true);
            ret.put("androidSdk", Build.VERSION.SDK_INT);
            ret.put("androidRelease", Build.VERSION.RELEASE != null ? Build.VERSION.RELEASE : "");
            // Backward-compatible top-level SenseVoice Official fields
            ret.put("sherpaAvailable", SherpaLocalRecognizer.isLibraryAvailable());
            ret.put("downloaded", SherpaLocalRecognizer.isModelDownloaded(ctx));
            ret.put("downloading", SherpaLocalRecognizer.isDownloading());
            ret.put("progress", SherpaLocalRecognizer.getDownloadProgress());
            ret.put("status", SherpaLocalRecognizer.getDownloadStatus());
            ret.put("sizeBytes", SherpaLocalRecognizer.getDownloadedSizeBytes(ctx));
            // SenseVoice Official per-precision fields
            ret.put("int8Downloaded", SherpaLocalRecognizer.isModelDownloaded(ctx, SherpaLocalRecognizer.PRECISION_INT8, SherpaLocalRecognizer.VARIANT_OFFICIAL));
            ret.put("fp32Downloaded", SherpaLocalRecognizer.isModelDownloaded(ctx, SherpaLocalRecognizer.PRECISION_FP32, SherpaLocalRecognizer.VARIANT_OFFICIAL));
            ret.put("int8SizeBytes", SherpaLocalRecognizer.getDownloadedSizeBytes(ctx, SherpaLocalRecognizer.PRECISION_INT8, SherpaLocalRecognizer.VARIANT_OFFICIAL));
            ret.put("fp32SizeBytes", SherpaLocalRecognizer.getDownloadedSizeBytes(ctx, SherpaLocalRecognizer.PRECISION_FP32, SherpaLocalRecognizer.VARIANT_OFFICIAL));
            ret.put("downloadingPrecision", SherpaLocalRecognizer.getDownloadingPrecision());
            ret.put("downloadingVariant", SherpaLocalRecognizer.getDownloadingVariant());
            // SenseVoice Anime-JA fine-tuned variant fields
            ret.put("animeInt8Downloaded", SherpaLocalRecognizer.isModelDownloaded(ctx, SherpaLocalRecognizer.PRECISION_INT8, SherpaLocalRecognizer.VARIANT_ANIME_JA));
            ret.put("animeFp32Downloaded", SherpaLocalRecognizer.isModelDownloaded(ctx, SherpaLocalRecognizer.PRECISION_FP32, SherpaLocalRecognizer.VARIANT_ANIME_JA));
            ret.put("animeInt8SizeBytes", SherpaLocalRecognizer.getDownloadedSizeBytes(ctx, SherpaLocalRecognizer.PRECISION_INT8, SherpaLocalRecognizer.VARIANT_ANIME_JA));
            ret.put("animeFp32SizeBytes", SherpaLocalRecognizer.getDownloadedSizeBytes(ctx, SherpaLocalRecognizer.PRECISION_FP32, SherpaLocalRecognizer.VARIANT_ANIME_JA));
            // OpenASR (.oasr) Q4_K / Q8_0 / FP16 fields & runtime telemetry (avoid eager dlopen on status poll)
            boolean openAsrPackaged = OpenAsrLocalRecognizer.isLibraryPackaged(ctx);
            ret.put("openAsrAvailable", openAsrPackaged);
            ret.put("openAsrDownloaded", OpenAsrLocalRecognizer.isAnyModelDownloaded(ctx));
            ret.put("openAsrQ4kDownloaded", OpenAsrLocalRecognizer.isModelDownloaded(ctx, OpenAsrLocalRecognizer.QUANT_Q4_K));
            ret.put("openAsrQ80Downloaded", OpenAsrLocalRecognizer.isModelDownloaded(ctx, OpenAsrLocalRecognizer.QUANT_Q8_0));
            ret.put("openAsrFp16Downloaded", OpenAsrLocalRecognizer.isModelDownloaded(ctx, OpenAsrLocalRecognizer.QUANT_FP16));
            ret.put("openAsrQ4kSizeBytes", OpenAsrLocalRecognizer.getDownloadedSizeBytes(ctx, OpenAsrLocalRecognizer.QUANT_Q4_K));
            ret.put("openAsrQ80SizeBytes", OpenAsrLocalRecognizer.getDownloadedSizeBytes(ctx, OpenAsrLocalRecognizer.QUANT_Q8_0));
            ret.put("openAsrFp16SizeBytes", OpenAsrLocalRecognizer.getDownloadedSizeBytes(ctx, OpenAsrLocalRecognizer.QUANT_FP16));
            ret.put("openAsrDownloading", OpenAsrLocalRecognizer.isDownloading());
            ret.put("openAsrProgress", OpenAsrLocalRecognizer.getDownloadProgress());
            ret.put("openAsrStatus", OpenAsrLocalRecognizer.getDownloadStatus());
            ret.put("openAsrDownloadingQuant", OpenAsrLocalRecognizer.getDownloadingQuant());
            ret.put("openAsrSizeBytes", OpenAsrLocalRecognizer.getTotalDownloadedSizeBytes(ctx));
            ret.put("openAsrArch", OpenAsrLocalRecognizer.getLastRuntimeArch());
            ret.put("openAsrThreads", OpenAsrLocalRecognizer.getLastActiveThreads());
            ret.put("openAsrLastInferMs", OpenAsrLocalRecognizer.getLastInferMsStatic());
            ret.put("openAsrLastAvgRtf", (double) OpenAsrLocalRecognizer.getLastAvgRtfStatic());
            ret.put("openAsrLoadError", OpenAsrLocalRecognizer.getLibraryLoadError());
            // Telegram TinyASR INT4 fields & runtime telemetry (avoid eager dlopen on status poll)
            boolean tinyPackaged = TinyAsrLocalRecognizer.isLibraryPackaged(ctx);
            ret.put("tinyAsrAvailable", tinyPackaged);
            ret.put("tinyAsrDownloaded", TinyAsrLocalRecognizer.isModelDownloaded(ctx));
            ret.put("tinyAsrDownloading", TinyAsrLocalRecognizer.isDownloading());
            ret.put("tinyAsrProgress", TinyAsrLocalRecognizer.getDownloadProgress());
            ret.put("tinyAsrStatus", TinyAsrLocalRecognizer.getDownloadStatus());
            ret.put("tinyAsrSizeBytes", TinyAsrLocalRecognizer.getDownloadedSizeBytes(ctx));
            ret.put("tinyAsrArch", TinyAsrLocalRecognizer.getLastRuntimeArch());
            ret.put("tinyAsrThreads", TinyAsrLocalRecognizer.getLastActiveThreads());
            ret.put("tinyAsrLastInferMs", TinyAsrLocalRecognizer.getLastInferMsStatic());
            ret.put("tinyAsrLastAvgRtf", (double) TinyAsrLocalRecognizer.getLastAvgRtfStatic());
            // SenseVoice runtime performance telemetry
            ret.put("activeProvider", SherpaLocalRecognizer.getLastActiveProvider());
            ret.put("activeThreads", SherpaLocalRecognizer.getLastActiveThreads());
            ret.put("lastInferMs", SherpaLocalRecognizer.getLastInferMsStatic());
            ret.put("lastAvgRtf", (double) SherpaLocalRecognizer.getLastAvgRtfStatic());
            ret.put("deviceRamMb", SherpaLocalRecognizer.getDeviceTotalRamMb(ctx));
            ret.put("lowRamForFp32", SherpaLocalRecognizer.isLowRamForFp32(ctx));
            call.resolve(ret);
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(ctx, "plugin_bridge", "error", "manageSubtitleModel", t, Thread.currentThread().getName());
            call.reject("Model action failed: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
        }
    }

    @PluginMethod
    public void openNativeAsrControl(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        try {
            Intent intent = new Intent(ctx, NativeAsrControlActivity.class);
            intent.putExtra(
                    NativeAsrControlActivity.EXTRA_MODEL,
                    LiveSubtitleEngine.normalizeLocalModel(
                            call.getString("model", LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE)
                    )
            );
            intent.putExtra(
                    NativeAsrControlActivity.EXTRA_PRECISION,
                    call.getString("precision", SherpaLocalRecognizer.PRECISION_INT8)
            );
            intent.putExtra(
                    NativeAsrControlActivity.EXTRA_OPENASR_QUANT,
                    OpenAsrLocalRecognizer.normalizeQuant(
                            call.getString("openAsrQuant", OpenAsrLocalRecognizer.QUANT_Q4_K)
                    )
            );
            intent.putExtra(
                    NativeAsrControlActivity.EXTRA_SYNC_OFFSET_MS,
                    call.getInt("syncOffsetMs", 0)
            );
            intent.putExtra(
                    NativeAsrControlActivity.EXTRA_ASR_LANGUAGE,
                    SherpaLocalRecognizer.normalizeLanguage(call.getString("asrLanguage", "ja"))
            );
            intent.putExtra(
                    NativeAsrControlActivity.EXTRA_VAD_MODE,
                    LiveSubtitleEngine.normalizeVadMode(
                            call.getString("vadMode", LiveSubtitleEngine.VAD_MODE_STANDARD)
                    )
            );
            intent.putExtra(
                    NativeAsrControlActivity.EXTRA_SYNC_STRATEGY,
                    LiveSubtitleEngine.normalizeSyncStrategy(
                            call.getString("syncStrategy", LiveSubtitleEngine.SYNC_STRATEGY_AUTO)
                    )
            );
            intent.putExtra(
                    NativeAsrControlActivity.EXTRA_GITHUB_REPO,
                    call.getString("githubRepo", "")
            );
            if (call.hasOption("subtitleEnabled")) {
                intent.putExtra(
                        NativeAsrControlActivity.EXTRA_SUBTITLE_ENABLED,
                        Boolean.TRUE.equals(call.getBoolean("subtitleEnabled", false))
                );
            }
            if (call.hasOption("enginePref")) {
                intent.putExtra(
                        NativeAsrControlActivity.EXTRA_ENGINE_PREF,
                        LiveSubtitleEngine.normalizeEnginePreference(
                                call.getString("enginePref", LiveSubtitleEngine.PREF_AUTO)
                        )
                );
            }
            if (call.hasOption("subtitleMode")) {
                intent.putExtra(
                        NativeAsrControlActivity.EXTRA_SUBTITLE_MODE,
                        call.getString("subtitleMode", "bilingual")
                );
            }
            if (call.hasOption("subtitleFontSize")) {
                intent.putExtra(
                        NativeAsrControlActivity.EXTRA_SUBTITLE_FONT_SIZE,
                        call.getString("subtitleFontSize", "md")
                );
            }
            if (call.hasOption("karaokeEnabled")) {
                intent.putExtra(
                        NativeAsrControlActivity.EXTRA_KARAOKE_ENABLED,
                        Boolean.TRUE.equals(call.getBoolean("karaokeEnabled", true))
                );
            }
            startActivityForResult(call, intent, "handleNativeAsrControlResult");
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(ctx, "plugin_bridge", "error", "openNativeAsrControl", t, Thread.currentThread().getName());
            call.reject("无法打开原生语音控制面板：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
        }
    }

    @ActivityCallback
    private void handleNativeAsrControlResult(PluginCall call, ActivityResult result) {
        if (call == null) {
            return;
        }
        JSObject ret = new JSObject();
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
            ret.put("updated", false);
            call.resolve(ret);
            return;
        }
        Intent data = result.getData();
        ret.put("updated", true);
        ret.put(
                "model",
                LiveSubtitleEngine.normalizeLocalModel(
                        data.getStringExtra(NativeAsrControlActivity.RESULT_MODEL)
                )
        );
        String prec = data.getStringExtra(NativeAsrControlActivity.RESULT_PRECISION);
        ret.put(
                "precision",
                SherpaLocalRecognizer.PRECISION_FP32.equals(prec)
                        ? SherpaLocalRecognizer.PRECISION_FP32
                        : SherpaLocalRecognizer.PRECISION_INT8
        );
        ret.put(
                "openAsrQuant",
                OpenAsrLocalRecognizer.normalizeQuant(
                        data.getStringExtra(NativeAsrControlActivity.RESULT_OPENASR_QUANT)
                )
        );
        ret.put(
                "syncOffsetMs",
                data.getIntExtra(NativeAsrControlActivity.RESULT_SYNC_OFFSET_MS, 0)
        );
        ret.put(
                "asrLanguage",
                SherpaLocalRecognizer.normalizeLanguage(
                        data.getStringExtra(NativeAsrControlActivity.RESULT_ASR_LANGUAGE)
                )
        );
        ret.put(
                "vadMode",
                LiveSubtitleEngine.normalizeVadMode(
                        data.getStringExtra(NativeAsrControlActivity.RESULT_VAD_MODE)
                )
        );
        ret.put(
                "syncStrategy",
                LiveSubtitleEngine.normalizeSyncStrategy(
                        data.getStringExtra(NativeAsrControlActivity.RESULT_SYNC_STRATEGY)
                )
        );
        if (data.hasExtra(NativeAsrControlActivity.RESULT_SUBTITLE_ENABLED)) {
            ret.put(
                    "subtitleEnabled",
                    data.getBooleanExtra(NativeAsrControlActivity.RESULT_SUBTITLE_ENABLED, false)
            );
        }
        if (data.hasExtra(NativeAsrControlActivity.RESULT_ENGINE_PREF)) {
            ret.put(
                    "enginePref",
                    LiveSubtitleEngine.normalizeEnginePreference(
                            data.getStringExtra(NativeAsrControlActivity.RESULT_ENGINE_PREF)
                    )
            );
        }
        if (data.hasExtra(NativeAsrControlActivity.RESULT_SUBTITLE_MODE)) {
            String mode = data.getStringExtra(NativeAsrControlActivity.RESULT_SUBTITLE_MODE);
            if ("zh".equals(mode) || "ja".equals(mode) || "bilingual".equals(mode)) {
                ret.put("subtitleMode", mode);
            }
        }
        if (data.hasExtra(NativeAsrControlActivity.RESULT_SUBTITLE_FONT_SIZE)) {
            String fs = data.getStringExtra(NativeAsrControlActivity.RESULT_SUBTITLE_FONT_SIZE);
            if ("sm".equals(fs) || "md".equals(fs) || "lg".equals(fs)) {
                ret.put("subtitleFontSize", fs);
            }
        }
        if (data.hasExtra(NativeAsrControlActivity.RESULT_KARAOKE_ENABLED)) {
            ret.put(
                    "karaokeEnabled",
                    data.getBooleanExtra(NativeAsrControlActivity.RESULT_KARAOKE_ENABLED, true)
            );
        }
        if (data.getBooleanExtra(NativeAsrControlActivity.RESULT_OPEN_WEB_PANEL, false)) {
            ret.put("openWebPanel", true);
        }
        call.resolve(ret);
    }

    @PluginMethod
    public void syncNativeStoreSnapshot(final PluginCall call) {
        final Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        final String workspacesJson = call.getString("workspacesJson", "");
        final String activeWorkspaceId = call.getString("activeWorkspaceId", "");
        final String watchHistoryJson = call.getString("watchHistoryJson", "");
        final String tagColorsJson = call.getString("tagColorsJson", "");
        final String siteMemoryJson = call.getString("siteMemoryJson", "");
        final String updateRepo = call.getString("updateRepo", "");
        final String githubClientId = call.getString("githubClientId", "");
        final String githubToken = call.getString("githubToken", "");
        final String githubRefreshToken = call.getString("githubRefreshToken", "");
        final String githubUserLogin = call.getString("githubUserLogin", "");
        final String githubUserName = call.getString("githubUserName", "");

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    NativeSyncResult result = NativeStore.syncFromWebJson(
                            ctx.getApplicationContext(),
                            workspacesJson,
                            activeWorkspaceId,
                            watchHistoryJson,
                            tagColorsJson,
                            siteMemoryJson,
                            updateRepo,
                            githubClientId,
                            githubToken,
                            githubRefreshToken,
                            githubUserLogin,
                            githubUserName
                    );
                    JSObject ret = new JSObject();
                    ret.put("synced", true);
                    ret.put("workspaceCount", result.getWorkspaceCount());
                    ret.put("siteCount", result.getSiteCount());
                    ret.put("historyCount", result.getHistoryCount());
                    ret.put("memoryCount", result.getMemoryCount());
                    call.resolve(ret);
                } catch (Throwable t) {
                    CrashLogManager.recordThrowable(
                            ctx,
                            "plugin_bridge",
                            "error",
                            "syncNativeStoreSnapshot",
                            t,
                            Thread.currentThread().getName()
                    );
                    call.reject("同步原生数据失败：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
                }
            }
        }, "sf-native-sync").start();
    }

    @PluginMethod
    public void readNativeStoreSnapshot(final PluginCall call) {
        final Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    java.util.Map<String, String> data = NativeStore.exportSnapshotForWebJson(ctx.getApplicationContext());
                    JSObject ret = new JSObject();
                    for (java.util.Map.Entry<String, String> entry : data.entrySet()) {
                        ret.put(entry.getKey(), entry.getValue() != null ? entry.getValue() : "");
                    }
                    ret.put("ok", true);
                    call.resolve(ret);
                } catch (Throwable t) {
                    call.reject("读取原生数据失败：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
                }
            }
        }, "sf-native-export").start();
    }

    @PluginMethod
    public void openNativeMainShell(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        try {
            Intent intent = new Intent(ctx, NativeMainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            JSObject ret = new JSObject();
            ret.put("opened", true);
            call.resolve(ret);
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(ctx, "plugin_bridge", "error", "openNativeMainShell", t, Thread.currentThread().getName());
            call.reject("无法启动纯原生界面：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
        }
    }

    @PluginMethod
    public void openNativeComposePlayer(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        String url = call.getString("url", "");
        if (url == null || url.trim().isEmpty()) {
            call.reject("Missing stream url");
            return;
        }
        try {
            Intent intent = new Intent(ctx, NativeComposePlayerActivity.class);
            intent.putExtra(NativeComposePlayerActivity.EXTRA_URL, url.trim());
            intent.putExtra(NativeComposePlayerActivity.EXTRA_TITLE, call.getString("title", ""));
            intent.putExtra(NativeComposePlayerActivity.EXTRA_HEADERS_JSON, call.getString("headersJson", ""));
            long startPos = 0L;
            Integer startPosInt = call.getInt("startPositionMs");
            if (startPosInt != null && startPosInt > 0) {
                startPos = startPosInt.longValue();
            }
            intent.putExtra(NativeComposePlayerActivity.EXTRA_START_POSITION_MS, startPos);
            intent.putExtra(NativeComposePlayerActivity.EXTRA_IS_HLS, Boolean.TRUE.equals(call.getBoolean("isHls", false)));
            intent.putExtra(NativeComposePlayerActivity.EXTRA_SUBTITLE_ENABLED, Boolean.TRUE.equals(call.getBoolean("subtitleEnabled", false)));
            intent.putExtra(NativeComposePlayerActivity.EXTRA_SUBTITLE_MODE, call.getString("subtitleMode", "bilingual"));
            intent.putExtra(NativeComposePlayerActivity.EXTRA_SUBTITLE_FONT_SIZE, call.getString("subtitleFontSize", "md"));
            intent.putExtra(NativeComposePlayerActivity.EXTRA_KARAOKE_ENABLED, Boolean.TRUE.equals(call.getBoolean("karaokeEnabled", true)));
            intent.putExtra(NativeComposePlayerActivity.EXTRA_ENGINE_PREF, call.getString("enginePref", LiveSubtitleEngine.PREF_AUTO));
            intent.putExtra(NativeComposePlayerActivity.EXTRA_CLOUD_PROVIDER, call.getString("cloudProvider", LiveSubtitleEngine.CLOUD_PROVIDER_FREE));
            intent.putExtra(NativeComposePlayerActivity.EXTRA_CLOUD_ENDPOINT, call.getString("cloudEndpoint", ""));
            intent.putExtra(
                    NativeComposePlayerActivity.EXTRA_MODEL,
                    LiveSubtitleEngine.normalizeLocalModel(
                            call.getString("model", LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE)
                    )
            );
            intent.putExtra(
                    NativeComposePlayerActivity.EXTRA_PRECISION,
                    call.getString("precision", SherpaLocalRecognizer.PRECISION_INT8)
            );
            intent.putExtra(
                    NativeComposePlayerActivity.EXTRA_TINY_DECODE_MODE,
                    call.getString("tinyDecodeMode", TinyAsrLocalRecognizer.DECODE_ACCURATE)
            );
            intent.putExtra(
                    NativeComposePlayerActivity.EXTRA_OPENASR_QUANT,
                    OpenAsrLocalRecognizer.normalizeQuant(
                            call.getString("openAsrQuant", OpenAsrLocalRecognizer.QUANT_Q4_K)
                    )
            );
            intent.putExtra(
                    NativeComposePlayerActivity.EXTRA_ASR_LANGUAGE,
                    SherpaLocalRecognizer.normalizeLanguage(call.getString("asrLanguage", "ja"))
            );
            intent.putExtra(
                    NativeComposePlayerActivity.EXTRA_VAD_MODE,
                    LiveSubtitleEngine.normalizeVadMode(
                            call.getString("vadMode", LiveSubtitleEngine.VAD_MODE_STANDARD)
                    )
            );
            intent.putExtra(
                    NativeComposePlayerActivity.EXTRA_SYNC_STRATEGY,
                    LiveSubtitleEngine.normalizeSyncStrategy(
                            call.getString("syncStrategy", LiveSubtitleEngine.SYNC_STRATEGY_AUTO)
                    )
            );
            intent.putExtra(
                    NativeComposePlayerActivity.EXTRA_SYNC_OFFSET_MS,
                    call.getInt("syncOffsetMs", 0)
            );
            intent.putExtra(
                    NativeComposePlayerActivity.EXTRA_GITHUB_REPO,
                    call.getString("githubRepo", "")
            );
            startActivityForResult(call, intent, "handleNativeComposePlayerResult");
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(ctx, "plugin_bridge", "error", "openNativeComposePlayer", t, Thread.currentThread().getName());
            call.reject("无法启动原生播放器：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
        }
    }

    @ActivityCallback
    private void handleNativeComposePlayerResult(PluginCall call, ActivityResult result) {
        if (call == null) {
            return;
        }
        JSObject ret = new JSObject();
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
            ret.put("closed", true);
            ret.put("updated", false);
            call.resolve(ret);
            return;
        }
        Intent data = result.getData();
        ret.put("closed", true);
        ret.put("updated", true);
        ret.put("positionMs", data.getLongExtra(NativeComposePlayerActivity.RESULT_POSITION_MS, 0L));
        ret.put("subtitleEnabled", data.getBooleanExtra(NativeComposePlayerActivity.RESULT_SUBTITLE_ENABLED, false));
        ret.put("subtitleMode", data.getStringExtra(NativeComposePlayerActivity.RESULT_SUBTITLE_MODE));
        ret.put("subtitleFontSize", data.getStringExtra(NativeComposePlayerActivity.RESULT_SUBTITLE_FONT_SIZE));
        ret.put("karaokeEnabled", data.getBooleanExtra(NativeComposePlayerActivity.RESULT_KARAOKE_ENABLED, true));
        ret.put(
                "model",
                LiveSubtitleEngine.normalizeLocalModel(
                        data.getStringExtra(NativeComposePlayerActivity.RESULT_MODEL)
                )
        );
        String prec = data.getStringExtra(NativeComposePlayerActivity.RESULT_PRECISION);
        ret.put(
                "precision",
                SherpaLocalRecognizer.PRECISION_FP32.equals(prec)
                        ? SherpaLocalRecognizer.PRECISION_FP32
                        : SherpaLocalRecognizer.PRECISION_INT8
        );
        ret.put(
                "openAsrQuant",
                OpenAsrLocalRecognizer.normalizeQuant(
                        data.getStringExtra(NativeComposePlayerActivity.RESULT_OPENASR_QUANT)
                )
        );
        ret.put(
                "asrLanguage",
                SherpaLocalRecognizer.normalizeLanguage(
                        data.getStringExtra(NativeComposePlayerActivity.RESULT_ASR_LANGUAGE)
                )
        );
        ret.put(
                "vadMode",
                LiveSubtitleEngine.normalizeVadMode(
                        data.getStringExtra(NativeComposePlayerActivity.RESULT_VAD_MODE)
                )
        );
        ret.put(
                "syncStrategy",
                LiveSubtitleEngine.normalizeSyncStrategy(
                        data.getStringExtra(NativeComposePlayerActivity.RESULT_SYNC_STRATEGY)
                )
        );
        ret.put(
                "syncOffsetMs",
                data.getIntExtra(NativeComposePlayerActivity.RESULT_SYNC_OFFSET_MS, 0)
        );
        call.resolve(ret);
    }

    private static final class SubtitleBridgeTask implements Runnable {
        final PluginCall call;
        final Runnable work;
        SubtitleBridgeTask(PluginCall call, Runnable work) {
            this.call = call;
            this.work = work;
        }
        @Override
        public void run() {
            work.run();
        }
        void resolveDropped() {
            try {
                JSObject empty = new JSObject();
                empty.put("ja", "");
                empty.put("zh", "");
                call.resolve(empty);
            } catch (Exception ignored) {
            }
        }
    }

    private static final ThreadPoolExecutor SUBTITLE_BRIDGE_EXECUTOR = new ThreadPoolExecutor(
            1,
            1,
            30L,
            TimeUnit.SECONDS,
            new LinkedBlockingQueue<Runnable>(2),
            new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "sf-subtitle-pcm-bridge");
                    t.setDaemon(true);
                    t.setPriority(Thread.NORM_PRIORITY);
                    return t;
                }
            },
            new RejectedExecutionHandler() {
                @Override
                public void rejectedExecution(Runnable r, ThreadPoolExecutor executor) {
                    // Drop the oldest queued stale chunk so the freshest speech wins without stalling GC/lock
                    Runnable stale = executor.getQueue().poll();
                    if (stale instanceof SubtitleBridgeTask) {
                        ((SubtitleBridgeTask) stale).resolveDropped();
                    }
                    if (!executor.isShutdown() && !executor.getQueue().offer(r)) {
                        if (r instanceof SubtitleBridgeTask) {
                            ((SubtitleBridgeTask) r).resolveDropped();
                        }
                    }
                }
            }
    );
    static {
        SUBTITLE_BRIDGE_EXECUTOR.allowCoreThreadTimeOut(true);
    }

    @PluginMethod
    public void transcribeSubtitlePcm(final PluginCall call) {
        final Context ctx = getContext();
        final String pcmBase64 = call.getString("pcmBase64", "");
        final String enginePref = call.getString("enginePref", LiveSubtitleEngine.PREF_AUTO);
        final String cloudProvider = call.getString("cloudProvider", LiveSubtitleEngine.CLOUD_PROVIDER_FREE);
        final String cloudEndpoint = call.getString("cloudEndpoint", "");
        final String prevContext = call.getString("prevContext", "");
        final String localModel = call.getString("localModel", LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE);
        final String senseVoicePrecision = call.getString("senseVoicePrecision", SherpaLocalRecognizer.PRECISION_INT8);
        final String tinyAsrDecodeMode = call.getString("tinyAsrDecodeMode", TinyAsrLocalRecognizer.DECODE_ACCURATE);
        final String openAsrQuant = call.getString("openAsrQuant", OpenAsrLocalRecognizer.QUANT_Q4_K);
        final String asrLanguage = call.getString("asrLanguage", "ja");
        final boolean asrUseItn = call.getBoolean("asrUseItn", false);
        final int asrThreads = call.getInt("asrThreads", 0);
        if (pcmBase64 == null || pcmBase64.isEmpty()) {
            JSObject empty = new JSObject();
            empty.put("ja", "");
            empty.put("zh", "");
            call.resolve(empty);
            return;
        }
        SUBTITLE_BRIDGE_EXECUTOR.execute(new SubtitleBridgeTask(call, new Runnable() {
            @Override
            public void run() {
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_MORE_FAVORABLE);
                } catch (Throwable ignored) {
                }
                try {
                    byte[] pcmBytes = Base64.decode(pcmBase64, Base64.DEFAULT);
                    org.json.JSONObject res = LiveSubtitleEngine.transcribeSinglePcm16Static(
                            ctx,
                            pcmBytes,
                            enginePref,
                            cloudProvider,
                            cloudEndpoint,
                            prevContext,
                            localModel,
                            senseVoicePrecision,
                            tinyAsrDecodeMode,
                            openAsrQuant,
                            asrLanguage,
                            asrUseItn,
                            asrThreads
                    );
                    JSObject ret = new JSObject();
                    ret.put("ja", res.optString("ja", ""));
                    ret.put("zh", res.optString("zh", ""));
                    ret.put("engine", res.optString("engine", ""));
                    if (res.has("error")) {
                        ret.put("error", res.optString("error", ""));
                    }
                    call.resolve(ret);
                } catch (Throwable e) {
                    CrashLogManager.recordThrowable(ctx, "plugin_bridge", "error", "transcribeSubtitlePcm", e, Thread.currentThread().getName());
                    JSObject ret = new JSObject();
                    ret.put("ja", "");
                    ret.put("zh", "");
                    ret.put("error", e instanceof OutOfMemoryError
                            ? "内存不足，请切换更轻量离线模型或云端识别"
                            : ("识别失败：" + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName())));
                    call.resolve(ret);
                }
            }
        }));
    }

    @PluginMethod
    public void revealFloatingPip(PluginCall call) {
        Context ctx = getContext();
        if (ctx != null && (FloatingPipService.isRunning() || FloatingPipService.isWarmingUpState())) {
            boolean hasMuted = call.hasOption("muted");
            boolean mutedVal = call.getBoolean("muted", false);
            int posMs = call.hasOption("positionMs") ? Math.max(0, call.getInt("positionMs", 0)) : -1;
            boolean skipSeek = call.getBoolean("skipSeek", false);
            long launchSeq = call.hasOption("launchSeq") ? Math.max(0L, (long) call.getInt("launchSeq", 0)) : 0L;
            if (!FloatingPipService.revealFromWarmupStatic(hasMuted, mutedVal, posMs, skipSeek, launchSeq)) {
                try {
                    Intent svc = new Intent(ctx, FloatingPipService.class);
                    svc.setAction(FloatingPipService.ACTION_REVEAL);
                    if (hasMuted) {
                        svc.putExtra(FloatingPipService.EXTRA_MUTED, mutedVal);
                    }
                    if (posMs >= 0) {
                        svc.putExtra(FloatingPipService.EXTRA_START_MS, posMs);
                    }
                    svc.putExtra(FloatingPipService.EXTRA_SKIP_SEEK, skipSeek);
                    if (launchSeq > 0L) {
                        svc.putExtra(FloatingPipService.EXTRA_LAUNCH_SEQ, launchSeq);
                    }
                    ctx.startService(svc);
                } catch (Exception ignored) {
                }
            }
        }
        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void setFloatingPipMode(PluginCall call) {
        final String mode = FloatingPipService.MODE_DOCKED.equals(call.getString("mode", ""))
                ? FloatingPipService.MODE_DOCKED
                : FloatingPipService.MODE_OVERLAY;
        final int overlayWidthDp = Math.max(0, Math.min(480, call.getInt("overlayWidthDp", 0)));
        final boolean hasRect = call.hasOption("width") && call.hasOption("height");
        final int radiusDp = Math.max(0, call.getInt("radiusDp", 0));
        final boolean visible = call.getBoolean("visible", true);

        final double cssX = hasRect ? call.getDouble("x", 0.0) : 0.0;
        final double cssY = hasRect ? call.getDouble("y", 0.0) : 0.0;
        final double cssW = hasRect ? call.getDouble("width", 0.0) : 0.0;
        final double cssH = hasRect ? call.getDouble("height", 0.0) : 0.0;
        final double cssFullH = hasRect ? call.getDouble("fullHeight", cssH) : 0.0;
        final double cssOffY = hasRect ? call.getDouble("offsetY", 0.0) : 0.0;

        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (hasRect) {
                    int[] r = computeScreenDockRect(cssX, cssY, cssW, cssH, cssFullH, cssOffY);
                    FloatingPipService.setModeStatic(mode, true, r[0], r[1], r[2], r[3], r[4], r[5], radiusDp, visible, overlayWidthDp);
                } else {
                    FloatingPipService.setModeStatic(mode, false, 0, 0, 0, 0, 0, 0, radiusDp, visible, overlayWidthDp);
                }
            }
        });
        JSObject ret = new JSObject();
        ret.put("ok", true);
        ret.put("mode", mode);
        call.resolve(ret);
    }

    @PluginMethod
    public void updateFloatingPipBounds(PluginCall call) {
        final double cssX = call.getDouble("x", 0.0);
        final double cssY = call.getDouble("y", 0.0);
        final double cssW = call.getDouble("width", 0.0);
        final double cssH = call.getDouble("height", 0.0);
        final double cssFullH = call.getDouble("fullHeight", cssH);
        final double cssOffY = call.getDouble("offsetY", 0.0);
        final int radiusDp = Math.max(0, call.getInt("radiusDp", 0));
        final boolean visible = call.getBoolean("visible", true);
        final float alpha = call.hasOption("alpha")
                ? (float) Math.max(0.0, Math.min(1.0, call.getDouble("alpha", 1.0)))
                : 1.0f;

        if (Looper.myLooper() == Looper.getMainLooper()) {
            int[] r = computeScreenDockRect(cssX, cssY, cssW, cssH, cssFullH, cssOffY);
            FloatingPipService.updateDockedBoundsStatic(r[0], r[1], r[2], r[3], r[4], r[5], radiusDp, visible, alpha);
        } else {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    int[] r = computeScreenDockRect(cssX, cssY, cssW, cssH, cssFullH, cssOffY);
                    FloatingPipService.updateDockedBoundsStatic(r[0], r[1], r[2], r[3], r[4], r[5], radiusDp, visible, alpha);
                }
            });
        }
        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void controlFloatingPip(PluginCall call) {
        String action = call.getString("action", "toggle");
        long posMs = call.hasOption("positionMs") ? Math.max(0L, (long) call.getInt("positionMs", 0)) : -1L;
        boolean ok = FloatingPipService.controlPlaybackStatic(action, posMs);
        JSObject ret = new JSObject();
        ret.put("ok", ok);
        call.resolve(ret);
    }

    @PluginMethod
    public void setFloatingPipMuted(PluginCall call) {
        final boolean muted = call.getBoolean("muted", false);
        Context ctx = getContext();
        if (!FloatingPipService.setMutedStatic(muted) && ctx != null && FloatingPipService.isRunning()) {
            try {
                Intent svc = new Intent(ctx, FloatingPipService.class);
                svc.setAction(FloatingPipService.ACTION_SET_MUTED);
                svc.putExtra(FloatingPipService.EXTRA_MUTED, muted);
                ctx.startService(svc);
            } catch (Exception ignored) {
            }
        }
        JSObject ret = new JSObject();
        ret.put("ok", true);
        ret.put("muted", muted);
        call.resolve(ret);
    }

    @PluginMethod
    public void requestOverlayPermission(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(ctx)) {
            try {
                Intent intent = new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + ctx.getPackageName())
                );
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
            } catch (Exception e) {
                call.reject("无法打开悬浮窗权限设置页: " + e.getMessage());
                return;
            }
        }
        JSObject ret = new JSObject();
        ret.put("canDrawOverlays", Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx));
        call.resolve(ret);
    }

    @PluginMethod
    public void startFloatingPip(final PluginCall call) {
        final Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        final String streamUrl = call.getString("url", "").trim();
        if (!isAllowedHttpUrl(streamUrl)) {
            call.reject("Only http/https stream URLs are allowed");
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(ctx)) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(ctx, "请先开启「显示在其他应用上层」权限后再点桌面悬浮", Toast.LENGTH_LONG).show();
                }
            });
            try {
                Intent permIntent = new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + ctx.getPackageName())
                );
                permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(permIntent);
            } catch (Exception ignored) {
                // ignore if device lacks settings screen
            }
            JSObject ret = new JSObject();
            ret.put("started", false);
            ret.put("needsPermission", true);
            ret.put("canDrawOverlays", false);
            call.resolve(ret);
            return;
        }

        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                String reqMode = call.getString("mode", FloatingPipService.MODE_OVERLAY);
                boolean reqDocked = FloatingPipService.MODE_DOCKED.equals(reqMode);
                boolean reqWarmup = call.getBoolean("warmup", false) && !reqDocked;
                boolean reqAllowDock = call.hasOption("allowDockMode")
                        ? call.getBoolean("allowDockMode", reqDocked)
                        : reqDocked;
                long launchSeq = FloatingPipService.prepareForLaunchStatic(streamUrl, reqWarmup, reqAllowDock);

                Intent svc = new Intent(ctx, FloatingPipService.class);
                svc.setAction(FloatingPipService.ACTION_START);
                svc.putExtra(FloatingPipService.EXTRA_STREAM_URL, streamUrl);
                svc.putExtra(FloatingPipService.EXTRA_STREAM_TYPE, call.getString("streamType", ""));
                svc.putExtra(FloatingPipService.EXTRA_TITLE, call.getString("title", "悬浮试播"));
                svc.putExtra(FloatingPipService.EXTRA_REFERER, call.getString("referer", ""));
                svc.putExtra(FloatingPipService.EXTRA_ORIGIN, call.getString("origin", ""));
                svc.putExtra(FloatingPipService.EXTRA_PAGE_URL, call.getString("pageUrl", ""));
                svc.putExtra(FloatingPipService.EXTRA_USER_AGENT, call.getString("userAgent", MOBILE_UA));
                svc.putExtra(FloatingPipService.EXTRA_COOKIE, call.getString("cookie", ""));
                svc.putExtra(FloatingPipService.EXTRA_MUTED, call.getBoolean("muted", false));
                svc.putExtra(FloatingPipService.EXTRA_START_MS, Math.max(0, call.getInt("startPositionMs", 0)));
                svc.putExtra(FloatingPipService.EXTRA_WIDTH_DP, Math.max(164, Math.min(480, call.getInt("widthDp", 250))));
                svc.putExtra(FloatingPipService.EXTRA_MODE, reqMode);
                svc.putExtra(FloatingPipService.EXTRA_ALLOW_DOCK_MODE, reqAllowDock);
                svc.putExtra(FloatingPipService.EXTRA_LAUNCH_SEQ, launchSeq);
                svc.putExtra(FloatingPipService.EXTRA_WARMUP, reqWarmup);
                svc.putExtra(FloatingPipService.EXTRA_USE_PROXY, call.getBoolean("useProxy", true));

                if (call.hasOption("width") && call.hasOption("height")) {
                    double cssX = call.getDouble("x", 0.0);
                    double cssY = call.getDouble("y", 0.0);
                    double cssW = call.getDouble("width", 0.0);
                    double cssH = call.getDouble("height", 0.0);
                    double cssFullH = call.getDouble("fullHeight", cssH);
                    double cssOffY = call.getDouble("offsetY", 0.0);
                    int[] r = computeScreenDockRect(cssX, cssY, cssW, cssH, cssFullH, cssOffY);
                    svc.putExtra(FloatingPipService.EXTRA_DOCK_X, r[0]);
                    svc.putExtra(FloatingPipService.EXTRA_DOCK_Y, r[1]);
                    svc.putExtra(FloatingPipService.EXTRA_DOCK_W, r[2]);
                    svc.putExtra(FloatingPipService.EXTRA_DOCK_H, r[3]);
                    svc.putExtra(FloatingPipService.EXTRA_DOCK_FULL_H, r[4]);
                    svc.putExtra(FloatingPipService.EXTRA_DOCK_OFFSET_Y, r[5]);
                    svc.putExtra(FloatingPipService.EXTRA_DOCK_RADIUS_DP, Math.max(0, call.getInt("radiusDp", 0)));
                    svc.putExtra(FloatingPipService.EXTRA_DOCK_VISIBLE, call.getBoolean("visible", true));
                }

                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        ctx.startForegroundService(svc);
                    } else {
                        ctx.startService(svc);
                    }
                    JSObject ret = new JSObject();
                    ret.put("started", true);
                    ret.put("needsPermission", false);
                    ret.put("canDrawOverlays", true);
                    ret.put("launchSeq", launchSeq);
                    call.resolve(ret);
                } catch (Exception e) {
                    call.reject("启动屏幕悬浮窗失败: " + e.getMessage());
                }
            }
        });
    }

    @PluginMethod
    public void stopFloatingPip(PluginCall call) {
        boolean lastMuted = FloatingPipService.isMutedState();
        int lastPositionMs = FloatingPipService.getCurrentPositionMs();
        Context ctx = getContext();
        if (ctx != null) {
            try {
                Intent svc = new Intent(ctx, FloatingPipService.class);
                svc.setAction(FloatingPipService.ACTION_STOP);
                ctx.startService(svc);
            } catch (Exception ignored) {
                try {
                    ctx.stopService(new Intent(ctx, FloatingPipService.class));
                } catch (Exception ignored2) {
                }
            }
        }
        JSObject ret = new JSObject();
        ret.put("stopped", true);
        ret.put("muted", lastMuted);
        ret.put("positionMs", lastPositionMs);
        call.resolve(ret);
    }

    private WebViewStreamRelay getOrCreatePluginStreamRelay(Context ctx) {
        WebViewStreamRelay relay = pluginStreamRelay;
        if (relay != null) return relay;
        synchronized (pluginRelayLock) {
            if (pluginStreamRelay == null) {
                pluginStreamRelay = new WebViewStreamRelay(ctx.getApplicationContext());
            }
            return pluginStreamRelay;
        }
    }

    @PluginMethod
    public void webViewFetch(final PluginCall call) {
        final Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        final String targetUrl = call.getString("url", "").trim();
        if (!isAllowedHttpUrl(targetUrl)) {
            call.reject("Only http/https URLs are allowed");
            return;
        }
        final String baseUrl = call.getString("baseUrl", "").trim();
        final String userAgent = call.getString("userAgent", MOBILE_UA);
        final String rangeHeader = call.getString("range", "");
        final String responseType = call.getString("responseType", "text");
        final int timeoutMs = Math.max(5000, Math.min(25000, call.getInt("timeoutMs", 15000)));
        final boolean wantBinary = "arraybuffer".equalsIgnoreCase(responseType)
                || "blob".equalsIgnoreCase(responseType);

        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    WebViewStreamRelay relay = getOrCreatePluginStreamRelay(ctx);
                    String reqId = relay.allocateRequestId();
                    WebViewStreamRelay.RelayResult res = relay.fetch(
                            reqId,
                            targetUrl,
                            baseUrl,
                            userAgent,
                            (rangeHeader != null && !rangeHeader.trim().isEmpty()) ? rangeHeader.trim() : null,
                            null,
                            timeoutMs
                    );
                    JSObject ret = new JSObject();
                    if (res == null) {
                        ret.put("status", 0);
                        ret.put("url", targetUrl);
                        ret.put("error", "webview_relay_null");
                        ret.put("data", "");
                        call.resolve(ret);
                        return;
                    }
                    ret.put("status", res.status);
                    ret.put("url", (res.finalUrl != null && !res.finalUrl.isEmpty()) ? res.finalUrl : targetUrl);
                    ret.put("contentType", res.contentType != null ? res.contentType : "");
                    if (res.contentRange != null && !res.contentRange.isEmpty()) {
                        ret.put("contentRange", res.contentRange);
                    }
                    if (res.acceptRanges != null && !res.acceptRanges.isEmpty()) {
                        ret.put("acceptRanges", res.acceptRanges);
                    }
                    if (res.error != null && !res.error.isEmpty()) {
                        ret.put("error", res.error);
                    }
                    byte[] body = res.body != null ? res.body : new byte[0];
                    if (wantBinary) {
                        ret.put("data", body.length > 0 ? Base64.encodeToString(body, Base64.NO_WRAP) : "");
                    } else {
                        ret.put("data", body.length > 0 ? new String(body, StandardCharsets.UTF_8) : "");
                    }
                    call.resolve(ret);
                } catch (Throwable t) {
                    call.reject(t.getMessage() != null ? t.getMessage() : "webViewFetch failed");
                }
            }
        }, "sf-plugin-wv-fetch");
        worker.setDaemon(true);
        worker.start();
    }

    @PluginMethod
    public void configureProxy(final PluginCall call) {
        final Context ctx = getContext();
        boolean enabled = call.getBoolean("enabled", false);
        String host = call.getString("host", "127.0.0.1");
        int port = call.getInt("port", 10808);
        String username = call.getString("username", "");
        String password = call.getString("password", "");
        List<String> directHosts = new ArrayList<>();
        JSArray arr = call.getArray("directHosts");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String h = arr.optString(i, "").trim();
                if (!h.isEmpty()) directHosts.add(h);
            }
        }
        ProxyRouter.configure(ctx, enabled, host, port, username, password, directHosts);
        JSObject ret = new JSObject();
        ret.put("ok", true);
        ret.put("enabled", ProxyRouter.isEnabled());
        ret.put("host", ProxyRouter.getHost());
        ret.put("port", ProxyRouter.getPort());
        ret.put("directHostCount", directHosts.size());
        call.resolve(ret);
    }

    @PluginMethod
    public void getProxyConfig(final PluginCall call) {
        ProxyRouter.init(getContext());
        JSObject ret = new JSObject();
        ret.put("enabled", ProxyRouter.isEnabled());
        ret.put("host", ProxyRouter.getHost());
        ret.put("port", ProxyRouter.getPort());
        ret.put("username", ProxyRouter.getUsername());
        JSArray hostsArr = new JSArray();
        for (String h : ProxyRouter.getDirectHostsCopy()) {
            hostsArr.put(h);
        }
        ret.put("directHosts", hostsArr);
        call.resolve(ret);
    }

    @PluginMethod
    public void testProxy(final PluginCall call) {
        final String host = call.getString("host", ProxyRouter.getHost());
        final int port = call.getInt("port", ProxyRouter.getPort());
        final String username = call.getString("username", "");
        final String password = call.getString("password", "");
        final int timeoutMs = Math.max(1500, Math.min(12000, call.getInt("timeoutMs", 5000)));

        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                ProxyRouter.TestResult res = ProxyRouter.testSocks5Handshake(
                        host, port, username, password, timeoutMs);
                JSObject ret = new JSObject();
                ret.put("ok", res.ok);
                ret.put("latencyMs", res.latencyMs);
                ret.put("message", res.message);
                if (res.authMethod != null) {
                    ret.put("authMethod", res.authMethod);
                }
                call.resolve(ret);
            }
        }, "sf-proxy-test");
        worker.setDaemon(true);
        worker.start();
    }

    private static void applyHttpRequestMethod(HttpURLConnection conn, String method) throws Exception {
        String upper = method != null ? method.trim().toUpperCase(Locale.ROOT) : "GET";
        try {
            conn.setRequestMethod(upper);
            return;
        } catch (java.net.ProtocolException pe) {
            if (!"PATCH".equals(upper)) {
                throw pe;
            }
        }
        // Android's HttpURLConnection rejects PATCH; mutate underlying method field (and delegate if wrapped)
        boolean patched = setHttpMethodField(conn, "PATCH");
        if (!patched) {
            conn.setRequestMethod("POST");
            conn.setRequestProperty("X-HTTP-Method-Override", "PATCH");
        }
    }

    private static boolean setHttpMethodField(Object target, String method) {
        if (target == null) return false;
        boolean updated = false;
        Class<?> cls = target.getClass();
        while (cls != null && cls != Object.class) {
            try {
                java.lang.reflect.Field f = cls.getDeclaredField("method");
                f.setAccessible(true);
                if (f.getType() == String.class) {
                    f.set(target, method);
                    updated = true;
                }
            } catch (Throwable ignored) {}
            cls = cls.getSuperclass();
        }
        try {
            java.lang.reflect.Field df = target.getClass().getDeclaredField("delegate");
            df.setAccessible(true);
            Object delegate = df.get(target);
            if (delegate != null && delegate != target) {
                if (setHttpMethodField(delegate, method)) {
                    updated = true;
                }
            }
        } catch (Throwable ignored) {}
        return updated;
    }

    @PluginMethod
    public void proxyHttpRequest(final PluginCall call) {
        ProxyRouter.init(getContext());
        final String targetUrl = call.getString("url", "").trim();
        if (!isAllowedHttpUrl(targetUrl)) {
            call.reject("Only http/https URLs are allowed");
            return;
        }
        final String method = call.getString("method", "GET").trim().toUpperCase(Locale.ROOT);
        final boolean useProxy = call.getBoolean("useProxy", true);
        final String responseType = call.getString("responseType", "text");
        final int connectTimeout = Math.max(2000, Math.min(30000, call.getInt("connectTimeout", 10000)));
        final int readTimeout = Math.max(2000, Math.min(35000, call.getInt("readTimeout", 15000)));
        final boolean followRedirects = call.getBoolean("followRedirects", true);
        final String bodyData = call.getString("data", null);
        final JSObject headersObj = call.getObject("headers");

        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                try {
                    String currentUrl = targetUrl;
                    String currentMethod = method;
                    String currentBody = bodyData;
                    Map<String, String> reqHeaders = new LinkedHashMap<>();
                    if (headersObj != null) {
                        java.util.Iterator<String> keys = headersObj.keys();
                        while (keys.hasNext()) {
                            String k = keys.next();
                            String v = headersObj.optString(k, "");
                            if (k != null && !k.trim().isEmpty() && v != null) {
                                reqHeaders.put(k.trim(), sanitizeHeaderValue(v));
                            }
                        }
                    }

                    int redirects = 0;
                    int statusCode = 0;
                    while (true) {
                        URL parsed = new URL(currentUrl);
                        conn = ProxyRouter.openConnection(parsed, useProxy);
                        conn.setInstanceFollowRedirects(false);
                        conn.setConnectTimeout(connectTimeout);
                        conn.setReadTimeout(readTimeout);
                        applyHttpRequestMethod(conn, currentMethod);
                        conn.setRequestProperty("Accept-Encoding", "gzip, deflate");

                        String existingCookieKey = null;
                        String existingCookieVal = "";
                        for (Map.Entry<String, String> entry : reqHeaders.entrySet()) {
                            if ("cookie".equalsIgnoreCase(entry.getKey())) {
                                existingCookieKey = entry.getKey();
                                existingCookieVal = entry.getValue() != null ? entry.getValue() : "";
                            } else {
                                conn.setRequestProperty(entry.getKey(), entry.getValue());
                            }
                        }
                        String webViewCookies = readCookiesForUrl(currentUrl);
                        String mergedCookie = mergeCookies(webViewCookies, existingCookieVal);
                        if (mergedCookie != null && !mergedCookie.isEmpty()) {
                            conn.setRequestProperty(
                                    existingCookieKey != null ? existingCookieKey : "Cookie",
                                    mergedCookie
                            );
                        }

                        if (currentBody != null && !"GET".equals(currentMethod) && !"HEAD".equals(currentMethod)) {
                            byte[] outBytes = currentBody.getBytes(StandardCharsets.UTF_8);
                            conn.setDoOutput(true);
                            conn.setFixedLengthStreamingMode(outBytes.length);
                            OutputStream os = conn.getOutputStream();
                            try {
                                os.write(outBytes);
                                os.flush();
                            } finally {
                                os.close();
                            }
                        }

                        statusCode = conn.getResponseCode();
                        if (followRedirects
                                && (statusCode == 301 || statusCode == 302 || statusCode == 303
                                || statusCode == 307 || statusCode == 308)
                                && redirects < 6) {
                            String loc = conn.getHeaderField("Location");
                            conn.disconnect();
                            conn = null;
                            if (loc == null || loc.trim().isEmpty()) {
                                break;
                            }
                            URL nextParsed = new URL(parsed, loc.trim());
                            if (!isAllowedHttpUrl(nextParsed.toString())) {
                                break;
                            }
                            if (!parsed.getHost().equalsIgnoreCase(nextParsed.getHost())) {
                                List<String> toRemove = new ArrayList<>();
                                for (String k : reqHeaders.keySet()) {
                                    if ("authorization".equalsIgnoreCase(k) || "cookie".equalsIgnoreCase(k)) {
                                        toRemove.add(k);
                                    }
                                }
                                for (String k : toRemove) reqHeaders.remove(k);
                            }
                            if (statusCode == 303 || ((statusCode == 301 || statusCode == 302) && "POST".equals(currentMethod))) {
                                currentMethod = "GET";
                                currentBody = null;
                            }
                            currentUrl = nextParsed.toString();
                            redirects++;
                            continue;
                        }
                        break;
                    }

                    JSObject respHeaders = new JSObject();
                    Map<String, List<String>> headerFields = conn != null ? conn.getHeaderFields() : null;
                    if (headerFields != null) {
                        for (Map.Entry<String, List<String>> entry : headerFields.entrySet()) {
                            String k = entry.getKey();
                            if (k == null || entry.getValue() == null || entry.getValue().isEmpty()) continue;
                            if ("set-cookie".equalsIgnoreCase(k)) {
                                StringBuilder joined = new StringBuilder();
                                for (int i = 0; i < entry.getValue().size(); i++) {
                                    if (i > 0) joined.append(", ");
                                    joined.append(entry.getValue().get(i));
                                }
                                respHeaders.put(k, joined.toString());
                            } else {
                                respHeaders.put(k, entry.getValue().get(entry.getValue().size() - 1));
                            }
                        }
                    }

                    byte[] bodyBytes = new byte[0];
                    if (conn != null && !"HEAD".equals(currentMethod) && statusCode != 204 && statusCode != 304) {
                        InputStream rawIn = null;
                        try {
                            rawIn = (statusCode >= 200 && statusCode < 400)
                                    ? conn.getInputStream()
                                    : conn.getErrorStream();
                            if (rawIn != null) {
                                String encoding = conn.getContentEncoding();
                                InputStream decodedIn = rawIn;
                                if (encoding != null && encoding.toLowerCase(Locale.ROOT).contains("gzip")) {
                                    decodedIn = new GZIPInputStream(rawIn);
                                } else if (encoding != null && encoding.toLowerCase(Locale.ROOT).contains("deflate")) {
                                    decodedIn = new InflaterInputStream(rawIn);
                                }
                                ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
                                byte[] buf = new byte[16384];
                                int maxBytes = 8 * 1024 * 1024;
                                int total = 0;
                                int n;
                                while ((n = decodedIn.read(buf)) != -1) {
                                    if (total + n > maxBytes) {
                                        baos.write(buf, 0, Math.max(0, maxBytes - total));
                                        break;
                                    }
                                    baos.write(buf, 0, n);
                                    total += n;
                                }
                                bodyBytes = baos.toByteArray();
                                decodedIn.close();
                            }
                        } catch (Exception ignored) {
                            if (rawIn != null) {
                                try {
                                    rawIn.close();
                                } catch (Exception ignored2) {}
                            }
                        }
                    }

                    JSObject ret = new JSObject();
                    ret.put("status", statusCode);
                    ret.put("url", currentUrl);
                    ret.put("headers", respHeaders);
                    ret.put("proxied", ProxyRouter.shouldProxy(useProxy));
                    if ("arraybuffer".equalsIgnoreCase(responseType) || "blob".equalsIgnoreCase(responseType)) {
                        ret.put("data", bodyBytes.length > 0 ? Base64.encodeToString(bodyBytes, Base64.NO_WRAP) : "");
                    } else {
                        ret.put("data", bodyBytes.length > 0 ? new String(bodyBytes, StandardCharsets.UTF_8) : "");
                    }
                    call.resolve(ret);
                } catch (Throwable t) {
                    call.reject(t.getMessage() != null ? t.getMessage() : "proxyHttpRequest failed");
                } finally {
                    if (conn != null) {
                        try {
                            conn.disconnect();
                        } catch (Exception ignored) {}
                    }
                }
            }
        }, "sf-proxy-http");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * Registers a remote progressive video URL (MP4/WebM/MOV/download endpoint) on the
     * loopback LocalMediaProxy so WebView <video>, <canvas> slicing, and Web Audio tapping
     * receive Referer/Origin/UA/Cookie headers, SOCKS5 proxy routing, HTTP 206 Range streaming,
     * and CORS headers without buffering whole files in RAM.
     */
    @PluginMethod
    public void registerLocalStreamProxy(final PluginCall call) {
        final String url = call.getString("url", "");
        if (!isAllowedHttpUrl(url)) {
            call.reject("Only http/https URLs are allowed");
            return;
        }
        final String referer = sanitizeHeaderValue(call.getString("referer", ""));
        final String origin = sanitizeHeaderValue(call.getString("origin", ""));
        final String requestedUa = sanitizeHeaderValue(call.getString("userAgent", ""));
        final String userAgent = requestedUa.isEmpty() ? MOBILE_UA : requestedUa;
        final String explicitCookie = call.getString("cookie", "");
        final boolean useProxy = call.getBoolean("useProxy", true);
        final String fileName = call.getString("fileName", "");

        String mergedCookie = explicitCookie != null ? explicitCookie.trim() : "";
        try {
            CookieManager cm = CookieManager.getInstance();
            String urlCookie = cm.getCookie(url);
            String refCookie = !referer.isEmpty() ? cm.getCookie(referer) : "";
            mergedCookie = mergeCookies(refCookie, mergeCookies(urlCookie, mergedCookie));
        } catch (Throwable ignored) {}

        try {
            String proxyUrl = LocalMediaProxy.getInstance().register(
                    url,
                    referer,
                    origin,
                    userAgent,
                    mergedCookie,
                    useProxy,
                    fileName
            );
            JSObject ret = new JSObject();
            ret.put("ok", true);
            ret.put("proxyUrl", proxyUrl);
            ret.put("proxied", ProxyRouter.shouldProxy(useProxy));
            call.resolve(ret);
        } catch (Throwable t) {
            JSObject ret = new JSObject();
            ret.put("ok", false);
            ret.put("error", t.getMessage() != null ? t.getMessage() : "registerLocalStreamProxy failed");
            call.resolve(ret);
        }
    }

    /**
     * Switches native Android Activity screen orientation and optional immersive system bars:
     * - "sensor_landscape" / "landscape": SCREEN_ORIENTATION_SENSOR_LANDSCAPE (auto-flips 90/270 via gravity sensor)
     * - "portrait": SCREEN_ORIENTATION_PORTRAIT
     * - "auto": SCREEN_ORIENTATION_UNSPECIFIED (returns to natural portrait/system orientation)
     */
    @PluginMethod
    public void setScreenOrientation(final PluginCall call) {
        final String mode = call.getString("orientation", "auto");
        final boolean hasImmersive = call.hasOption("immersive");
        final boolean immersive = call.getBoolean("immersive", false);
        final Activity activity = getActivity();
        if (activity == null || activity.isFinishing()) {
            JSObject res = new JSObject();
            res.put("ok", false);
            call.resolve(res);
            return;
        }

        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    int requested = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
                    if ("sensor_landscape".equalsIgnoreCase(mode) || "landscape".equalsIgnoreCase(mode)) {
                        requested = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
                    } else if ("portrait".equalsIgnoreCase(mode) || "sensor_portrait".equalsIgnoreCase(mode)) {
                        requested = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
                    }
                    activity.setRequestedOrientation(requested);

                    if (hasImmersive) {
                        Window window = activity.getWindow();
                        if (window != null) {
                            View decorView = window.getDecorView();
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                WindowInsetsController controller = window.getInsetsController();
                                if (controller != null) {
                                    if (immersive) {
                                        controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                                        controller.setSystemBarsBehavior(
                                                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                                        );
                                    } else {
                                        controller.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                                    }
                                }
                            } else if (decorView != null) {
                                if (immersive) {
                                    decorView.setSystemUiVisibility(
                                            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                                                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                                                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                    );
                                } else {
                                    decorView.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
                                }
                            }
                        }
                    }

                    JSObject res = new JSObject();
                    res.put("ok", true);
                    res.put("orientation", mode);
                    call.resolve(res);
                } catch (Throwable t) {
                    JSObject res = new JSObject();
                    res.put("ok", false);
                    call.resolve(res);
                }
            }
        });
    }

    @PluginMethod
    public void getCrashLogs(PluginCall call) {
        Context ctx = getContext();
        JSObject ret = new JSObject();
        try {
            org.json.JSONArray arr = ctx != null ? CrashLogManager.getLogs(ctx) : new org.json.JSONArray();
            JSArray jsArr = new JSArray();
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject item = arr.optJSONObject(i);
                if (item != null) {
                    jsArr.put(item);
                }
            }
            ret.put("logs", jsArr);
            ret.put("unreadCount", ctx != null ? CrashLogManager.getUnreadCount(ctx) : 0);
            ret.put("deviceSummary", CrashLogManager.buildDeviceSummary());
            ret.put("appVersion", ctx != null ? CrashLogManager.getAppVersion(ctx) : "");
        } catch (Throwable t) {
            ret.put("logs", new JSArray());
            ret.put("unreadCount", 0);
            ret.put("deviceSummary", CrashLogManager.buildDeviceSummary());
            ret.put("appVersion", "");
        }
        call.resolve(ret);
    }

    @PluginMethod
    public void recordCrashLog(PluginCall call) {
        Context ctx = getContext();
        if (ctx != null) {
            String source = call.getString("source", "js_error");
            String level = call.getString("level", "error");
            String title = call.getString("title", "Error");
            String message = call.getString("message", "");
            String stack = call.getString("stack", "");
            String thread = call.getString("thread", "web-main");
            CrashLogManager.recordEntry(ctx, source, level, title, message, stack, thread);
        }
        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void clearCrashLogs(PluginCall call) {
        Context ctx = getContext();
        if (ctx != null) {
            CrashLogManager.clearLogs(ctx);
        }
        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void markCrashLogsRead(PluginCall call) {
        Context ctx = getContext();
        if (ctx != null) {
            CrashLogManager.markRead(ctx);
        }
        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @Override
    protected void handleOnPause() {
        FloatingPipService.setAppVisibleStatic(false);
        super.handleOnPause();
    }

    @Override
    protected void handleOnResume() {
        super.handleOnResume();
        attachWindowFocusObserver();
        FloatingPipService.setAppVisibleStatic(true);
    }

    @Override
    protected void handleOnDestroy() {
        detachWindowFocusObserver();
        final WebViewStreamRelay relayToDestroy;
        synchronized (pluginRelayLock) {
            relayToDestroy = pluginStreamRelay;
            pluginStreamRelay = null;
        }
        if (relayToDestroy != null) {
            relayToDestroy.destroy();
        }
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                cleanupSilentWebView();
                List<WebView> snapshot;
                synchronized (activeHiddenWebViews) {
                    snapshot = new ArrayList<>(activeHiddenWebViews);
                }
                for (WebView wv : snapshot) {
                    destroyHiddenWebView(wv);
                }
            }
        });
        super.handleOnDestroy();
    }
}
