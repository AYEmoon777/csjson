package com.streamforge.cloudstream;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Full-featured native Android Chromium WebView browser for CloudStream Source Forge APK.
 * Uses the phone's direct network, real cookies, adaptive mobile viewport, JS engine,
 * Cloudflare/Turnstile compatibility, live media stream interception, and 1-tap DOM HTML
 * extraction written safely to app cache (avoiding Binder 1 MB TransactionTooLargeException).
 */
public class InAppBrowserActivity extends Activity {
    public static final String EXTRA_URL = "extra_url";
    public static final String EXTRA_UA = "extra_ua";
    public static final String EXTRA_AUTO_CLOSE_ON_PASS = "extra_auto_close_on_pass";
    public static final String EXTRA_AUTO_CAPTURE_HTML = "extra_auto_capture_html";
    public static final String EXTRA_FORCE_FRESH = "extra_force_fresh";
    public static final String EXTRA_VERIFY_ONLY = "extra_verify_only";
    public static final String EXTRA_AUTO_CLOSE_ON_STREAM = "extra_auto_close_on_stream";
    public static final String EXTRA_ENABLE_DIRECT_PLAY = "extra_enable_direct_play";
    public static final String RESULT_URL = "result_url";
    public static final String RESULT_TITLE = "result_title";
    public static final String RESULT_FILE_PATH = "result_file_path";
    public static final String RESULT_ACTION = "result_action";
    public static final String RESULT_COOKIES = "result_cookies";
    public static final String RESULT_USER_AGENT = "result_user_agent";
    public static final String RESULT_STREAMS_JSON = "result_streams_json";

    private static final int MAX_CAPTURED_STREAMS = 60;
    private static final Pattern STREAM_URL_PATTERN = Pattern.compile(
            "(?:\\.m3u8|\\.mp4|\\.mpd|\\.m4v|\\.mov|\\.webm|/hls\\d*/|/m3u8/|/get_video|/videoplayback|/urlset/|/manifest(?:/|\\.|\\?|$)|/playlist(?:/|\\.|\\?|$)|/v/eyJ|(?:f4splay|f4scdn|f4jav)\\.[^/]+/u/[^/?#]+|/u/[a-zA-Z0-9_-]{6,}/\\d+(?:[/?#]|$)|(?:playlist|master|index|chunklist|mono)[^/?#]*\\.txt|[?&](?:mime|type|format)=?(?:m3u8|mp4|video|hls|webm))(?:[/?#&=]|$)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SKIP_STREAM_PATTERN = Pattern.compile(
            "(?:\\.(?:jpe?g|png|gif|webp|svg|ico|css|js|woff2?|ttf)(?:[?#]|$)|://(?:sample|preview|trailer|ads?)\\.|(?:^|[./])(?:(?:tencc|cc|awscc)\\d*\\.(?:dmm\\.co\\.jp|r18\\.com)|dmm\\.co\\.jp/(?:pv|litevideo|freepv)/|sample\\.mgstage\\.com|prestige-av\\.com/sample)|(?:^|[./])(?:playhubconnect|chnsrv|exosrv|onclkds|a-ads|ad-maven|propellerads|galaksion|monetag|richads|kadam|evadav|pushub|adcash|bidvertiser|zeropark|plugrush|trafficstars|trafficfactory|adxpansion|adnium|popmyads|clickaine|syndication|saawsedge|stripcdn|doppiocdn|chaturbate|mmcdn|bongacams|livejasmin|camwhores|myfreecams|streamate|camsoda|flirt4free|imlive|xlovecam|xhamsterlive|exoclick|tsyndicate|juicyads|trafficjunky|popads|popcash|clickadu|adsterra|hilltopads|magsrv|realsrv|smartpop|adnxs|spotx|springserve|adservice|adsystem|doubleclick|googlesyndication)\\.|/hls/\\d{6,}/master/|/thumb|/previews?|/samples?|/trailers?|/litevideo/|/freepv/|/pv/|/dmc/|/short/|/demo/|/clips?/|/sprite|/banners?|/preroll|/pre-roll|/vast|/vpaid|/ima/|/ima3/|/ssp/|/rtb/|/openrtb|/adx/|/bid/|/prebid|/adunit|/adserver|/ad[-_]?video|/video[-_]?ad|/pop[-_]?video|/banner[-_]?video|/gif[-_]?video|/floating[-_]?ad|/autoplay[-_]?ad|/promo[-_]?video|/sponsors?/|/creatives?/|/campaigns?/|/floating/|/ads?/|/promo/|/teaser|/popunder|/commercial|/bumper|analytics|_(?:sm|dm|mhb|dmb)_(?:w|s)\\.(?:mp4|m3u8)(?:[?#]|$)|[_-](?:preview|trailer|sample|teaser|demo|ad\\d*|promo|banner)\\.(?:mp4|m3u8|webm|ts)(?:[?#]|$)|[?&](?:ad|preroll|preview|trailer|sample)=1)",
            Pattern.CASE_INSENSITIVE
    );

    private static final String MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private WebView webView;
    private EditText urlInput;
    private ProgressBar progressBar;
    private TextView uaToggleBtn;
    private TextView popupBlockBtn;
    private TextView clearGestureBtn;
    private TextView streamBadgeView;
    private Button backBtn;
    private Button forwardBtn;
    private Button verifyDoneBtn;
    private Button directPlayBtn;
    private Button pickStreamBtn;
    private Button extractBtnRef;
    private LinearLayout directPlayRow;
    private TextView streamStatusBarView;
    private boolean isDesktopMode = false;
    private boolean blockPopups = true;
    private boolean challengeCleared = false;
    private boolean sawChallengeOnCurrentPage = false;
    private boolean allowNextManualNav = false;
    private int blockedPopupCount = 0;
    private long lastPopupToastAt = 0L;
    private boolean autoCloseOnPass = false;
    private boolean autoCaptureHtml = false;
    private boolean verifyOnly = false;
    private boolean autoCloseOnStream = false;
    private boolean enableDirectPlay = false;
    private boolean autoCloseStreamScheduled = false;
    private boolean autoCloseIsFallbackMode = false;
    private boolean showedAdFilterToast = false;
    private int filteredAdCount = 0;
    private boolean streamHooksInjectedForPage = false;
    private boolean autoCloseFinished = false;
    private final Handler challengeHandler = new Handler(Looper.getMainLooper());
    private Runnable challengePollRunnable;
    private Runnable challengeShieldPollRunnable;
    private Runnable overlayCleanRunnable;
    private Runnable autoCloseStreamRunnable;
    private String initialUrl = "https://example.com";
    private volatile String currentPageUrlCached = "https://example.com";
    private final Map<String, JSONObject> capturedStreams = new LinkedHashMap<>();
    private final java.util.Set<String> filteredAdUrls = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<String>());
    private final ExecutorService probeExecutor = Executors.newFixedThreadPool(4);
    private long pageStartedAtMs = 0L;
    private long challengeClearedAtMs = 0L;
    private float touchDownX = 0f;
    private float touchDownY = 0f;
    private long touchDownAtMs = 0L;
    private volatile JSONObject pendingTapHint = null;
    private volatile long pendingTapAtMs = 0L;
    private volatile String pendingTapPageUrl = "";
    private final List<JSONObject> pendingTapSequence = Collections.synchronizedList(new ArrayList<JSONObject>());
    private volatile boolean gestureSavedForCurrentCapture = false;
    private volatile int gestureClearEpoch = 0;
    private volatile long lastBlockedPopupAtMs = 0L;
    private View tapRippleView;
    private TextView tapHintChip;
    private Runnable tapHintHideRunnable;
    private boolean showedGestureSaveToast = false;

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundedBg(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(radiusDp));
        if (strokeColor != Color.TRANSPARENT) {
            d.setStroke(dp(1), strokeColor);
        }
        return d;
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashLogManager.install(this);
        NativeStore.INSTANCE.loadAdFilterConfig(this);

        String extraUrl = getIntent().getStringExtra(EXTRA_URL);
        if (extraUrl != null && !extraUrl.trim().isEmpty()) {
            initialUrl = normalizeUrl(extraUrl.trim());
        }
        currentPageUrlCached = initialUrl;
        ProxyRouter.init(this);
        ProxyRouter.ensureWebViewPolicyForUrl(this, initialUrl, ProxyRouter.isEnabled());
        String extraUa = getIntent().getStringExtra(EXTRA_UA);
        isDesktopMode = "desktop".equalsIgnoreCase(extraUa);
        autoCloseOnPass = getIntent().getBooleanExtra(EXTRA_AUTO_CLOSE_ON_PASS, false);
        autoCaptureHtml = getIntent().getBooleanExtra(EXTRA_AUTO_CAPTURE_HTML, false);
        verifyOnly = getIntent().getBooleanExtra(EXTRA_VERIFY_ONLY, false);
        autoCloseOnStream = getIntent().getBooleanExtra(EXTRA_AUTO_CLOSE_ON_STREAM, false);
        enableDirectPlay = getIntent().getBooleanExtra(EXTRA_ENABLE_DIRECT_PLAY, false);
        if (autoCaptureHtml) {
            autoCloseOnPass = true;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F8FAFC"));

        // --- Top Navigation & Address Bar ---
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.VERTICAL);
        topBar.setBackgroundColor(Color.WHITE);
        topBar.setPadding(dp(8), dp(8), dp(8), dp(6));

        LinearLayout navRow = new LinearLayout(this);
        navRow.setOrientation(LinearLayout.HORIZONTAL);
        navRow.setGravity(Gravity.CENTER_VERTICAL);

        Button closeBtn = createIconBtn("✕");
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                persistCurrentHostCookiesAndUa();
                if (verifyOnly && hasAnyCapturedStream()) {
                    finishWithVerifiedSession();
                    return;
                }
                Intent cancelData = new Intent();
                String exitUrl = (webView != null && webView.getUrl() != null && !webView.getUrl().trim().isEmpty())
                        ? webView.getUrl().trim()
                        : initialUrl;
                cancelData.putExtra(RESULT_URL, exitUrl != null ? exitUrl : "");
                cancelData.putExtra(RESULT_COOKIES, readCookiesForUrl(exitUrl));
                cancelData.putExtra(RESULT_USER_AGENT, (webView != null && webView.getSettings() != null) ? webView.getSettings().getUserAgentString() : "");
                setResult(RESULT_CANCELED, cancelData);
                finish();
            }
        });
        navRow.addView(closeBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));

        backBtn = createIconBtn("←");
        backBtn.setEnabled(false);
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                }
            }
        });
        navRow.addView(backBtn, new LinearLayout.LayoutParams(dp(34), dp(36)));

        forwardBtn = createIconBtn("→");
        forwardBtn.setEnabled(false);
        forwardBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (webView != null && webView.canGoForward()) {
                    webView.goForward();
                }
            }
        });
        navRow.addView(forwardBtn, new LinearLayout.LayoutParams(dp(34), dp(36)));

        Button reloadBtn = createIconBtn("↻");
        reloadBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (webView != null) {
                    webView.reload();
                }
            }
        });
        navRow.addView(reloadBtn, new LinearLayout.LayoutParams(dp(34), dp(36)));

        urlInput = new EditText(this);
        urlInput.setText(initialUrl);
        urlInput.setHint("输入网址...");
        urlInput.setTextSize(13f);
        urlInput.setTextColor(Color.parseColor("#0F172A"));
        urlInput.setHintTextColor(Color.parseColor("#94A3B8"));
        urlInput.setSingleLine(true);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlInput.setBackground(roundedBg(Color.parseColor("#F1F5F9"), Color.parseColor("#CBD5E1"), 8));
        urlInput.setPadding(dp(10), dp(6), dp(10), dp(6));
        urlInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_GO ||
                        (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    navigateToInput();
                    return true;
                }
                return false;
            }
        });
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                0, dp(36), 1f);
        inputParams.setMargins(dp(4), 0, dp(4), 0);
        navRow.addView(urlInput, inputParams);

        Button goBtn = new Button(this);
        goBtn.setText("前往");
        goBtn.setAllCaps(false);
        goBtn.setTextSize(12f);
        goBtn.setTextColor(Color.WHITE);
        goBtn.setBackground(roundedBg(Color.parseColor("#0F172A"), Color.TRANSPARENT, 8));
        goBtn.setPadding(dp(10), 0, dp(10), 0);
        goBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                navigateToInput();
            }
        });
        navRow.addView(goBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));

        topBar.addView(navRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Secondary compact horizontally-scrollable strip so controls never crowd on phones
        HorizontalScrollView toolScroll = new HorizontalScrollView(this);
        toolScroll.setHorizontalScrollBarEnabled(false);
        toolScroll.setFillViewport(true);

        LinearLayout toolRow = new LinearLayout(this);
        toolRow.setOrientation(LinearLayout.HORIZONTAL);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);
        toolRow.setPadding(dp(2), dp(6), dp(2), dp(2));

        uaToggleBtn = new TextView(this);
        updateUaButtonLabel();
        uaToggleBtn.setTextSize(11.5f);
        uaToggleBtn.setTextColor(Color.parseColor("#334155"));
        uaToggleBtn.setBackground(roundedBg(Color.parseColor("#F1F5F9"), Color.parseColor("#CBD5E1"), 6));
        uaToggleBtn.setPadding(dp(7), dp(3), dp(7), dp(3));
        uaToggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                isDesktopMode = !isDesktopMode;
                applyUserAgent();
                updateUaButtonLabel();
                if (webView != null) {
                    allowNextManualNav = true;
                    webView.reload();
                }
            }
        });
        toolRow.addView(uaToggleBtn);

        popupBlockBtn = new TextView(this);
        updatePopupBlockButton();
        popupBlockBtn.setTextSize(11.5f);
        popupBlockBtn.setPadding(dp(7), dp(3), dp(7), dp(3));
        popupBlockBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                blockPopups = !blockPopups;
                updatePopupBlockButton();
                Toast.makeText(
                        InAppBrowserActivity.this,
                        blockPopups
                                ? (challengeCleared
                                        ? "已开启防弹窗广告拦截（原页点击播放不跳转）"
                                        : "已开启防弹窗拦截（验证通过后自动生效，避免影响勾选验证）")
                                : "已暂停防弹窗拦截，允许新窗口/跨站跳转",
                        Toast.LENGTH_SHORT
                ).show();
                if (blockPopups && challengeCleared && webView != null) {
                    injectPopupShield(webView, true);
                }
            }
        });
        LinearLayout.LayoutParams popupParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        popupParams.setMargins(dp(4), 0, 0, 0);
        toolRow.addView(popupBlockBtn, popupParams);

        TextView clearOverlayBtn = new TextView(this);
        clearOverlayBtn.setText("清遮罩");
        clearOverlayBtn.setTextSize(11.5f);
        clearOverlayBtn.setTextColor(Color.parseColor("#0369A1"));
        clearOverlayBtn.setBackground(roundedBg(Color.parseColor("#F0F9FF"), Color.parseColor("#BAE6FD"), 6));
        clearOverlayBtn.setPadding(dp(7), dp(3), dp(7), dp(3));
        clearOverlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (webView != null) {
                    runOverlayCleaner(webView, true);
                }
            }
        });
        LinearLayout.LayoutParams overlayParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        overlayParams.setMargins(dp(4), 0, 0, 0);
        toolRow.addView(clearOverlayBtn, overlayParams);

        TextView clearSiteCookieBtn = new TextView(this);
        clearSiteCookieBtn.setText("清Cookie");
        clearSiteCookieBtn.setTextSize(11.5f);
        clearSiteCookieBtn.setTextColor(Color.parseColor("#B45309"));
        clearSiteCookieBtn.setBackground(roundedBg(Color.parseColor("#FFFBEB"), Color.parseColor("#FCD34D"), 6));
        clearSiteCookieBtn.setPadding(dp(7), dp(3), dp(7), dp(3));
        clearSiteCookieBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String current = webView != null && webView.getUrl() != null ? webView.getUrl() : initialUrl;
                NativeBrowserPlugin.clearCookiesForHost(current);
                Toast.makeText(InAppBrowserActivity.this, "已清除本站 Cookie，正在刷新重验", Toast.LENGTH_SHORT).show();
                if (webView != null) {
                    allowNextManualNav = true;
                    webView.loadUrl(current);
                }
            }
        });
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clearParams.setMargins(dp(4), 0, 0, 0);
        toolRow.addView(clearSiteCookieBtn, clearParams);

        clearGestureBtn = new TextView(this);
        clearGestureBtn.setTextSize(11.5f);
        clearGestureBtn.setPadding(dp(7), dp(3), dp(7), dp(3));
        clearGestureBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String current = webView != null && webView.getUrl() != null ? webView.getUrl() : initialUrl;
                String prevPendingUrl = pendingTapPageUrl;
                boolean hadPending = pendingTapHint != null;
                gestureClearEpoch += 1;
                pendingTapHint = null;
                pendingTapAtMs = 0L;
                pendingTapPageUrl = "";
                pendingTapSequence.clear();
                gestureSavedForCurrentCapture = false;
                showedGestureSaveToast = false;
                boolean removedSaved = NativeBrowserPlugin.clearPlayerGestureHint(InAppBrowserActivity.this, current);
                if (initialUrl != null && !initialUrl.isEmpty() && !initialUrl.equals(current)) {
                    removedSaved = NativeBrowserPlugin.clearPlayerGestureHint(InAppBrowserActivity.this, initialUrl) || removedSaved;
                }
                if (prevPendingUrl != null && !prevPendingUrl.isEmpty() && !prevPendingUrl.equals(current) && !prevPendingUrl.equals(initialUrl)) {
                    removedSaved = NativeBrowserPlugin.clearPlayerGestureHint(InAppBrowserActivity.this, prevPendingUrl) || removedSaved;
                }
                updateClearGestureButton();
                if (removedSaved || hadPending) {
                    showTapFeedbackChip(
                            "已彻底清除本站记忆手势，请重新点击正片播放按钮",
                            "#E69F1239",
                            "#FDA4AF",
                            3000L
                    );
                    Toast.makeText(InAppBrowserActivity.this, "已清除本站记忆手势，可重新点击记录", Toast.LENGTH_SHORT).show();
                } else {
                    showTapFeedbackChip(
                            "本站当前无已记住的点击手势",
                            "#E6334155",
                            "#94A3B8",
                            2200L
                    );
                }
            }
        });
        LinearLayout.LayoutParams gestureBtnParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gestureBtnParams.setMargins(dp(4), 0, 0, 0);
        toolRow.addView(clearGestureBtn, gestureBtnParams);
        updateClearGestureButton();

        streamBadgeView = new TextView(this);
        streamBadgeView.setTextSize(11f);
        streamBadgeView.setTextColor(Color.parseColor("#047857"));
        streamBadgeView.setBackground(roundedBg(Color.parseColor("#ECFDF5"), Color.parseColor("#A7F3D0"), 6));
        streamBadgeView.setPadding(dp(7), dp(3), dp(7), dp(3));
        streamBadgeView.setVisibility(View.GONE);
        streamBadgeView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showStreamPickerDialog(false);
            }
        });
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeParams.setMargins(dp(4), 0, 0, 0);
        toolRow.addView(streamBadgeView, badgeParams);

        View spacer = new View(this);
        toolRow.addView(spacer, new LinearLayout.LayoutParams(dp(8), 1, 1f));

        TextView externalBtn = new TextView(this);
        externalBtn.setText("系统打开 ↗");
        externalBtn.setTextSize(12f);
        externalBtn.setTextColor(Color.parseColor("#2563EB"));
        externalBtn.setPadding(dp(8), dp(4), dp(4), dp(4));
        externalBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String current = webView != null && webView.getUrl() != null ? webView.getUrl() : initialUrl;
                try {
                    Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(current));
                    startActivity(browserIntent);
                } catch (Exception e) {
                    Toast.makeText(InAppBrowserActivity.this, "无法打开外部浏览器", Toast.LENGTH_SHORT).show();
                }
            }
        });
        toolRow.addView(externalBtn);

        toolScroll.addView(toolRow, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        topBar.addView(toolScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Slim divider + loading progress bar
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.VISIBLE);
        root.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        if (autoCloseOnPass) {
            TextView banner = new TextView(this);
            banner.setText(autoCaptureHtml
                    ? "正在加载页面，完成后将自动回填源码并退出内置浏览器"
                    : "已打开网站进行人机验证，完成勾选后将自动返回并继续操作");
            banner.setTextSize(12f);
            banner.setTextColor(Color.parseColor("#1D4ED8"));
            banner.setBackgroundColor(Color.parseColor("#EFF6FF"));
            banner.setPadding(dp(12), dp(6), dp(12), dp(6));
            root.addView(banner, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else if (verifyOnly) {
            TextView banner = new TextView(this);
            banner.setText(autoCloseOnStream
                    ? "仅验证模式 · 点播正片将自动记住位置并返回"
                    : "本站已提取 · 仅验证模式（已锁定提取按钮，保护已锁定搜索目录与主页）");
            banner.setTextSize(12f);
            banner.setTextColor(Color.parseColor("#1E40AF"));
            banner.setBackgroundColor(Color.parseColor("#EFF6FF"));
            if (autoCloseOnStream) {
                banner.setSingleLine(true);
                banner.setEllipsize(android.text.TextUtils.TruncateAt.END);
                banner.setPadding(dp(10), dp(4), dp(10), dp(4));
            } else {
                banner.setPadding(dp(12), dp(6), dp(12), dp(6));
            }
            root.addView(banner, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // --- Full Adaptive Chromium WebView ---
        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        // Enable multi-window so target="_blank" and window.open() route through onCreateWindow()
        // where our throwaway sink absorbs ad popups instead of hijacking the main video page.
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        applyUserAgent();

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        webView.addJavascriptInterface(new StreamCaptureBridge(), "sfStreamBridge");
        NativeBrowserPlugin.attachAllFrameStreamHook(webView, new NativeBrowserPlugin.AllFrameStreamCallback() {
            @Override
            public void onCandidate(String u, String streamType, String sniffKind, String pageBase, String sourceOrigin, boolean adSuspect, double durationSec) {
                if (u == null || autoCloseFinished || isFinishing()) return;
                String trimmed = u.trim();
                if (!(trimmed.startsWith("http://") || trimmed.startsWith("https://"))) return;
                boolean bypass = "extm3u".equalsIgnoreCase(sniffKind) || "mpd".equalsIgnoreCase(sniffKind);
                if (!bypass && SKIP_STREAM_PATTERN.matcher(trimmed).find()) return;
                String refUrl = (pageBase != null && !pageBase.isEmpty())
                        ? pageBase
                        : ((sourceOrigin != null && !sourceOrigin.isEmpty()) ? sourceOrigin + "/" : currentPageUrlCached);
                String refOrigin = (sourceOrigin != null && !sourceOrigin.isEmpty()) ? sourceOrigin : "";
                if (refOrigin.isEmpty() && refUrl != null && !refUrl.isEmpty()) {
                    try {
                        Uri bu = Uri.parse(refUrl);
                        if (bu.getScheme() != null && bu.getAuthority() != null) {
                            refOrigin = bu.getScheme() + "://" + bu.getAuthority();
                        }
                    } catch (Exception ignored) {
                    }
                }
                String effType = "extm3u".equalsIgnoreCase(sniffKind)
                        ? "hls"
                        : ("mpd".equalsIgnoreCase(sniffKind) ? "dash" : (streamType != null ? streamType : ""));
                enqueueCapturedStreamCandidate(trimmed, effType, refUrl != null ? refUrl : "", refOrigin, bypass, adSuspect, durationSec);
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request != null && request.getUrl() != null) {
                    String reqUrl = request.getUrl().toString();
                    if (!request.isForMainFrame() && NativeStore.INSTANCE.isCustomIgnoredAdHost(reqUrl)) {
                        if (filteredAdUrls.add(reqUrl)) {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (autoCloseFinished || isFinishing()) return;
                                    filteredAdCount = filteredAdUrls.size();
                                    refreshStreamStatusUi();
                                }
                            });
                        }
                        return new WebResourceResponse("text/plain", "utf-8", new java.io.ByteArrayInputStream(new byte[0]));
                    }
                }
                recordStreamIfMatch(request);
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri != null ? uri.getScheme() : null;
                if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
                    return true;
                }
                if (allowNextManualNav) {
                    allowNextManualNav = false;
                    return false;
                }
                if (NativeStore.INSTANCE.isCustomIgnoredAdHost(uri.toString())) {
                    recordBlockedPopup(uri.getHost() != null ? uri.getHost() : "自定义广告域");
                    return true;
                }
                // Block gesture-triggered cross-domain main-frame ad redirects only after challenge clears
                if (isPopupShieldActive()
                        && request.isForMainFrame()
                        && request.hasGesture()) {
                    String currentUrl = view.getUrl() != null ? view.getUrl() : initialUrl;
                    String targetHost = uri.getHost();
                    if (targetHost != null
                            && !isSafeVerifyHost(targetHost)
                            && !isSameRootDomain(currentUrl, uri.toString())) {
                        recordBlockedPopup(targetHost);
                        return true;
                    }
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if (url != null && !url.isEmpty()) {
                    currentPageUrlCached = url;
                }
                allowNextManualNav = false;
                pageStartedAtMs = System.currentTimeMillis();
                challengeCleared = false;
                challengeClearedAtMs = 0L;
                sawChallengeOnCurrentPage = false;
                gestureClearEpoch += 1;
                pendingTapHint = null;
                pendingTapAtMs = 0L;
                pendingTapPageUrl = "";
                pendingTapSequence.clear();
                gestureSavedForCurrentCapture = false;
                showedGestureSaveToast = false;
                streamHooksInjectedForPage = false;
                hideTapFeedbackChip();
                cancelChallengeShieldTimers();
                updatePopupBlockButton();
                updateClearGestureButton();
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handler.cancel();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (url != null) {
                    currentPageUrlCached = url;
                    urlInput.setText(url);
                }
                updateNavButtons();
                updateClearGestureButton();
                progressBar.setVisibility(View.GONE);
                injectStreamCaptureHooks(view);
                persistCurrentHostCookiesAndUa();
                // Always verify page is past Cloudflare/Turnstile before enabling popup & overlay shields
                scheduleChallengeShieldCheck(view);
                if (autoCloseOnPass && !autoCloseFinished) {
                    scheduleAutoCloseCheck();
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 35 && !streamHooksInjectedForPage && !isFinishing() && !autoCloseFinished) {
                    streamHooksInjectedForPage = true;
                    injectStreamCaptureHooks(view);
                }
                if (newProgress >= 100) {
                    progressBar.setVisibility(View.GONE);
                } else {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                }
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                if (!isPopupShieldActive()) {
                    return false;
                }
                if (resultMsg == null || !(resultMsg.obj instanceof WebView.WebViewTransport)) {
                    recordBlockedPopup(null);
                    return true;
                }
                // Absorb popups/popunders in a zero-JS throwaway sink so the main video page stays put.
                final WebView sink = new WebView(view.getContext());
                WebSettings sinkSettings = sink.getSettings();
                sinkSettings.setJavaScriptEnabled(false);
                sinkSettings.setAllowFileAccess(false);
                sinkSettings.setAllowContentAccess(false);
                final boolean[] destroyed = new boolean[]{false};
                final boolean[] counted = new boolean[]{false};
                final Runnable cleanup = new Runnable() {
                    @Override
                    public void run() {
                        if (!destroyed[0]) {
                            destroyed[0] = true;
                            try {
                                sink.stopLoading();
                                sink.destroy();
                            } catch (Exception ignored) {
                                // ignore cleanup error
                            }
                        }
                    }
                };
                sink.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                        if (!counted[0]) {
                            counted[0] = true;
                            Uri u = req != null ? req.getUrl() : null;
                            recordBlockedPopup(u != null ? u.getHost() : null);
                        }
                        challengeHandler.post(cleanup);
                        return true;
                    }

                    @Override
                    public void onPageStarted(WebView v, String url, Bitmap favicon) {
                        if (!counted[0]) {
                            counted[0] = true;
                            Uri u = url != null ? Uri.parse(url) : null;
                            recordBlockedPopup(u != null ? u.getHost() : null);
                        }
                        challengeHandler.post(cleanup);
                    }
                });
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(sink);
                resultMsg.sendToTarget();
                challengeHandler.postDelayed(cleanup, 1500L);
                return true;
            }
        });

        webView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (event == null) return false;
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    touchDownX = event.getX();
                    touchDownY = event.getY();
                    touchDownAtMs = System.currentTimeMillis();
                } else if (action == MotionEvent.ACTION_UP) {
                    long now = System.currentTimeMillis();
                    float dx = Math.abs(event.getX() - touchDownX);
                    float dy = Math.abs(event.getY() - touchDownY);
                    int w = v.getWidth();
                    int h = v.getHeight();
                    boolean readyForTapLearn = challengeCleared
                            ? (now - challengeClearedAtMs) > 400L
                            : (!sawChallengeOnCurrentPage && pageStartedAtMs > 0L && (now - pageStartedAtMs) > 300L);
                    if (autoCloseStreamScheduled && autoCloseIsFallbackMode && autoCloseStreamRunnable != null
                            && (now - touchDownAtMs) <= 500L && dx <= dp(20) && dy <= dp(20)) {
                        // User is still actively clicking past overlays; extend fallback exit so real video wins
                        challengeHandler.removeCallbacks(autoCloseStreamRunnable);
                        challengeHandler.postDelayed(autoCloseStreamRunnable, 5000L);
                    }
                    if (readyForTapLearn
                            && !hasFullMediaStreamCaptured()
                            && w > 60 && h > 60
                            && (now - touchDownAtMs) <= 500L
                            && dx <= dp(20) && dy <= dp(20)) {
                        double nx = Math.max(0.02, Math.min(0.98, event.getX() / (double) w));
                        double ny = Math.max(0.02, Math.min(0.98, event.getY() / (double) h));
                        String curUrl = (webView != null && webView.getUrl() != null) ? webView.getUrl() : initialUrl;
                        showTapRippleAt(event.getX(), event.getY());
                        showTapFeedbackChip(
                                "已记录点击，正在锁定页面元素与文档坐标…",
                                "#0C4A6E",
                                "#38BDF8",
                                2800L
                        );
                        captureTapHintAsync(curUrl, nx, ny, now);
                        updateClearGestureButton();
                    }
                }
                return false;
            }
        });

        FrameLayout webContainer = new FrameLayout(this);
        webContainer.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tapRippleView = new View(this);
        tapRippleView.setClickable(false);
        tapRippleView.setFocusable(false);
        tapRippleView.setVisibility(View.GONE);
        GradientDrawable rippleDrawable = new GradientDrawable();
        rippleDrawable.setShape(GradientDrawable.OVAL);
        rippleDrawable.setColor(Color.parseColor("#4010B981"));
        rippleDrawable.setStroke(dp(2), Color.parseColor("#34D399"));
        tapRippleView.setBackground(rippleDrawable);
        webContainer.addView(tapRippleView, new FrameLayout.LayoutParams(dp(44), dp(44)));

        tapHintChip = new TextView(this);
        tapHintChip.setClickable(false);
        tapHintChip.setFocusable(false);
        tapHintChip.setVisibility(View.GONE);
        tapHintChip.setTextSize(12f);
        tapHintChip.setTextColor(Color.WHITE);
        tapHintChip.setGravity(Gravity.CENTER);
        tapHintChip.setPadding(dp(12), dp(6), dp(12), dp(6));
        tapHintChip.setBackground(roundedBg(Color.parseColor("#E60F172A"), Color.parseColor("#38BDF8"), 16));
        FrameLayout.LayoutParams chipParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        chipParams.setMargins(dp(14), dp(10), dp(14), 0);
        webContainer.addView(tapHintChip, chipParams);

        root.addView(webContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        if (verifyOnly || autoCloseOnStream) {
            JSONObject existingGesture = NativeBrowserPlugin.loadPlayerGestureHint(this, initialUrl);
            if (existingGesture != null) {
                showTapFeedbackChip(
                        "已有记忆手势：" + formatGestureHintLabel(existingGesture) + "（重点击正片可覆盖）",
                        "#E61E293B",
                        "#34D399",
                        3400L
                );
            } else {
                showTapFeedbackChip(
                        "本站尚未记忆点击位置，请点击正片播放按钮以记录",
                        "#E60F172A",
                        "#94A3B8",
                        3400L
                );
            }
        }

        // --- Bottom Source Extraction Bar ---
        View border = new View(this);
        border.setBackgroundColor(Color.parseColor("#E2E8F0"));
        root.addView(border, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackgroundColor(Color.WHITE);
        bottomBar.setPadding(dp(10), dp(8), dp(10), dp(10));

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);

        if (verifyOnly) {
            if (!autoCloseOnStream) {
                Button copyBtn = createActionBtn("复制源码", Color.parseColor("#F1F5F9"), Color.parseColor("#94A3B8"), Color.parseColor("#E2E8F0"));
                copyBtn.setEnabled(false);
                copyBtn.setAlpha(0.75f);
                LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(0, dp(34), 1f);
                copyParams.setMargins(0, 0, dp(6), 0);
                actionRow.addView(copyBtn, copyParams);

                Button fillBtn = createActionBtn("回填源码", Color.parseColor("#F1F5F9"), Color.parseColor("#94A3B8"), Color.parseColor("#E2E8F0"));
                fillBtn.setEnabled(false);
                fillBtn.setAlpha(0.75f);
                LinearLayout.LayoutParams fillParams = new LinearLayout.LayoutParams(0, dp(34), 1f);
                fillParams.setMargins(0, 0, dp(6), 0);
                actionRow.addView(fillBtn, fillParams);

                Button extractBtn = createActionBtn("一键提取(已锁)", Color.parseColor("#E2E8F0"), Color.parseColor("#64748B"), Color.parseColor("#CBD5E1"));
                extractBtn.setEnabled(false);
                extractBtn.setAlpha(0.8f);
                LinearLayout.LayoutParams extractParams = new LinearLayout.LayoutParams(0, dp(34), 1.3f);
                actionRow.addView(extractBtn, extractParams);

                bottomBar.addView(actionRow, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                bottomBar.setPadding(dp(10), dp(6), dp(10), dp(8));
            }

            verifyDoneBtn = createActionBtn("完成验证并返回", Color.parseColor("#059669"), Color.WHITE, Color.TRANSPARENT);
            verifyDoneBtn.setTypeface(Typeface.DEFAULT_BOLD);
            verifyDoneBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    finishWithVerifiedSession();
                }
            });
            LinearLayout.LayoutParams doneParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
            doneParams.setMargins(0, autoCloseOnStream ? 0 : dp(8), 0, 0);
            bottomBar.addView(verifyDoneBtn, doneParams);
        } else {
            streamStatusBarView = new TextView(this);
            streamStatusBarView.setTextSize(11.5f);
            streamStatusBarView.setSingleLine(true);
            streamStatusBarView.setEllipsize(android.text.TextUtils.TruncateAt.END);
            streamStatusBarView.setGravity(Gravity.CENTER);
            streamStatusBarView.setPadding(dp(10), dp(6), dp(10), dp(6));
            streamStatusBarView.setTextColor(Color.parseColor("#475569"));
            streamStatusBarView.setBackground(roundedBg(Color.parseColor("#F1F5F9"), Color.parseColor("#E2E8F0"), 7));
            streamStatusBarView.setText("等待捕获视频流（请点击页面播放器触发播放）");
            streamStatusBarView.setVisibility(enableDirectPlay ? View.VISIBLE : View.GONE);
            streamStatusBarView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (hasAnyCapturedStream()) {
                        showStreamPickerDialog(false);
                    }
                }
            });
            LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            statusParams.setMargins(0, 0, 0, dp(6));
            bottomBar.addView(streamStatusBarView, statusParams);

            directPlayRow = new LinearLayout(this);
            directPlayRow.setOrientation(LinearLayout.HORIZONTAL);
            directPlayRow.setGravity(Gravity.CENTER_VERTICAL);
            directPlayRow.setVisibility(enableDirectPlay ? View.VISIBLE : View.GONE);

            directPlayBtn = createActionBtn(
                    "等待嗅探视频流...",
                    Color.parseColor("#E2E8F0"),
                    Color.parseColor("#64748B"),
                    Color.parseColor("#CBD5E1")
            );
            directPlayBtn.setTypeface(Typeface.DEFAULT_BOLD);
            directPlayBtn.setEnabled(false);
            directPlayBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    List<JSONObject> selectable = getSortedCandidateStreams(true);
                    if (selectable.size() >= 2) {
                        showStreamPickerDialog(false);
                    } else if (!selectable.isEmpty()) {
                        finishWithPlayStream(selectable.get(0).optString("url", ""));
                    } else if (hasAnyCapturedStream()) {
                        showStreamPickerDialog(true);
                    } else {
                        Toast.makeText(InAppBrowserActivity.this, "暂未捕获到可播放视频流，请点击页面播放按钮", Toast.LENGTH_SHORT).show();
                    }
                }
            });
            LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(0, dp(40), 1f);
            directPlayRow.addView(directPlayBtn, playParams);

            pickStreamBtn = createActionBtn(
                    "选流",
                    Color.parseColor("#ECFDF5"),
                    Color.parseColor("#047857"),
                    Color.parseColor("#6EE7B7")
            );
            pickStreamBtn.setTypeface(Typeface.DEFAULT_BOLD);
            pickStreamBtn.setTextSize(12f);
            pickStreamBtn.setMinWidth(dp(76));
            pickStreamBtn.setMinimumWidth(dp(76));
            pickStreamBtn.setPadding(dp(10), 0, dp(10), 0);
            pickStreamBtn.setVisibility(View.GONE);
            pickStreamBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showStreamPickerDialog(false);
                }
            });
            LinearLayout.LayoutParams pickParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
            pickParams.setMargins(dp(6), 0, 0, 0);
            directPlayRow.addView(pickStreamBtn, pickParams);

            LinearLayout.LayoutParams playRowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            playRowParams.setMargins(0, 0, 0, dp(6));
            bottomBar.addView(directPlayRow, playRowParams);

            int secHeight = enableDirectPlay ? dp(34) : dp(42);
            Button copyBtn = createActionBtn("复制源码", Color.WHITE, Color.parseColor("#0F172A"), Color.parseColor("#CBD5E1"));
            if (enableDirectPlay) copyBtn.setTextSize(12f);
            copyBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    captureDomAndFinish("copy");
                }
            });
            LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(0, secHeight, 1f);
            copyParams.setMargins(0, 0, dp(6), 0);
            actionRow.addView(copyBtn, copyParams);

            Button fillBtn = createActionBtn("回填源码", Color.WHITE, Color.parseColor("#0F172A"), Color.parseColor("#CBD5E1"));
            if (enableDirectPlay) fillBtn.setTextSize(12f);
            fillBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    captureDomAndFinish("fill");
                }
            });
            LinearLayout.LayoutParams fillParams = new LinearLayout.LayoutParams(0, secHeight, 1f);
            fillParams.setMargins(0, 0, dp(6), 0);
            actionRow.addView(fillBtn, fillParams);

            Button extractBtn = createActionBtn(
                    enableDirectPlay ? "提取当前页" : "一键提取当前页",
                    enableDirectPlay ? Color.parseColor("#EFF6FF") : Color.parseColor("#2563EB"),
                    enableDirectPlay ? Color.parseColor("#1D4ED8") : Color.WHITE,
                    enableDirectPlay ? Color.parseColor("#BFDBFE") : Color.TRANSPARENT
            );
            extractBtn.setTypeface(Typeface.DEFAULT_BOLD);
            if (enableDirectPlay) extractBtn.setTextSize(12f);
            extractBtnRef = extractBtn;
            extractBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    captureDomAndFinish("extract");
                }
            });
            LinearLayout.LayoutParams extractParams = new LinearLayout.LayoutParams(0, secHeight, enableDirectPlay ? 1.15f : 1.4f);
            actionRow.addView(extractBtn, extractParams);

            bottomBar.addView(actionRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        root.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
        if (getIntent().getBooleanExtra(EXTRA_FORCE_FRESH, false)) {
            NativeBrowserPlugin.clearCookiesForHost(initialUrl);
        }
        webView.loadUrl(initialUrl);
        if (autoCloseOnPass) {
            scheduleAutoCloseCheck();
        }
    }

    private static boolean looksLikeChallengePage(String title, String htmlSnippet) {
        String combined = ((title != null ? title : "") + "\n" + (htmlSnippet != null ? htmlSnippet : "")).toLowerCase(Locale.ROOT);
        if (combined.contains("just a moment")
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
                || combined.contains("verify you are human")) {
            return true;
        }
        return false;
    }

    private void scheduleAutoCloseCheck() {
        if (autoCloseFinished || challengePollRunnable != null) return;
        final int[] stablePassCount = new int[]{0};
        challengePollRunnable = new Runnable() {
            @Override
            public void run() {
                if (autoCloseFinished || isFinishing() || webView == null) {
                    challengePollRunnable = null;
                    return;
                }
                final String currentUrl = webView.getUrl() != null ? webView.getUrl() : initialUrl;
                webView.evaluateJavascript(
                        "(function(){var h=document.documentElement?document.documentElement.outerHTML:'';"
                                + "var clean=h.replace(/data:image\\/[^\"'\\s>]+/gi,'data:img');"
                                + "var cf=Boolean(window._cf_chl_opt||document.querySelector('script[src*=\"/cdn-cgi/challenge-platform/\"],iframe[src*=\"challenges.cloudflare.com\"],#challenge-error-text,#challenge-running,.cf-turnstile'));"
                                + "return JSON.stringify({t:document.title||'',l:h.length,r:document.readyState||'',s:clean.slice(0,8000),cf:cf});})()",
                        new ValueCallback<String>() {
                            @Override
                            public void onReceiveValue(String value) {
                                if (autoCloseFinished || isFinishing()) return;
                                boolean looksPassed = false;
                                boolean docReady = false;
                                int htmlLen = 0;
                                try {
                                    if (value != null && !"null".equals(value)) {
                                        Object parsed = new JSONTokener(value).nextValue();
                                        String jsonStr = parsed instanceof String ? (String) parsed : value;
                                        JSONObject obj = new JSONObject(jsonStr);
                                        String t = obj.optString("t", "");
                                        htmlLen = obj.optInt("l", 0);
                                        String readyState = obj.optString("r", "");
                                        docReady = "complete".equalsIgnoreCase(readyState);
                                        String snippet = obj.optString("s", "");
                                        boolean domCf = obj.optBoolean("cf", false);
                                        int minLen = autoCaptureHtml ? 600 : 300;
                                        if (htmlLen > minLen && !domCf && !looksLikeChallengePage(t, snippet)) {
                                            looksPassed = true;
                                        }
                                    }
                                } catch (Exception ignored) {
                                    looksPassed = false;
                                }
                                if (looksPassed) {
                                    stablePassCount[0] += 1;
                                    String cookies = readCookiesForUrl(currentUrl);
                                    boolean readyToExit = autoCaptureHtml
                                            ? ((docReady && stablePassCount[0] >= 1 && htmlLen > 800) || stablePassCount[0] >= 2)
                                            : (cookies.contains("cf_clearance=") || stablePassCount[0] >= 2);
                                    if (readyToExit) {
                                        autoCloseFinished = true;
                                        challengePollRunnable = null;
                                        CookieManager.getInstance().flush();
                                        captureDomAndFinish(autoCaptureHtml ? "extract" : "challenge_solved");
                                        return;
                                    }
                                } else {
                                    stablePassCount[0] = 0;
                                }
                                challengeHandler.postDelayed(challengePollRunnable, autoCaptureHtml ? 700L : 950L);
                            }
                        }
                );
            }
        };
        challengeHandler.postDelayed(challengePollRunnable, autoCaptureHtml ? 850L : 1200L);
    }

    private Button createIconBtn(String label) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTextSize(15f);
        btn.setTextColor(Color.parseColor("#0F172A"));
        btn.setBackgroundColor(Color.TRANSPARENT);
        btn.setPadding(0, 0, 0, 0);
        return btn;
    }

    private Button createActionBtn(String label, int bg, int fg, int stroke) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(13f);
        btn.setTextColor(fg);
        btn.setBackground(roundedBg(bg, stroke, 8));
        btn.setPadding(dp(8), 0, dp(8), 0);
        return btn;
    }

    private void updateUaButtonLabel() {
        uaToggleBtn.setText(isDesktopMode ? "桌面UA" : "手机UA");
    }

    private boolean isPopupShieldActive() {
        return blockPopups && challengeCleared;
    }

    private void cancelChallengeShieldTimers() {
        if (challengeShieldPollRunnable != null) {
            challengeHandler.removeCallbacks(challengeShieldPollRunnable);
            challengeShieldPollRunnable = null;
        }
        if (overlayCleanRunnable != null) {
            challengeHandler.removeCallbacks(overlayCleanRunnable);
            overlayCleanRunnable = null;
        }
    }

    private void scheduleChallengeShieldCheck(final WebView view) {
        if (view == null || isFinishing() || autoCloseFinished) return;
        cancelChallengeShieldTimers();
        if (challengeCleared) {
            if (blockPopups) {
                injectPopupShield(view, false);
            }
            return;
        }
        challengeShieldPollRunnable = new Runnable() {
            @Override
            public void run() {
                if (autoCloseFinished || isFinishing() || webView == null) {
                    challengeShieldPollRunnable = null;
                    return;
                }
                webView.evaluateJavascript(
                        "(function(){var h=document.documentElement?document.documentElement.outerHTML:'';"
                                + "var clean=h.replace(/data:image\\/[^\"'\\s>]+/gi,'data:img');"
                                + "var cf=Boolean(window._cf_chl_opt||document.querySelector('script[src*=\"/cdn-cgi/challenge-platform/\"],iframe[src*=\"challenges.cloudflare.com\"],#challenge-error-text,#challenge-running,.cf-turnstile,input[name=\"cf-turnstile-response\"]'));"
                                + "return JSON.stringify({t:document.title||'',l:h.length,s:clean.slice(0,8000),cf:cf});})()",
                        new ValueCallback<String>() {
                            @Override
                            public void onReceiveValue(String value) {
                                if (autoCloseFinished || isFinishing() || webView == null) {
                                    challengeShieldPollRunnable = null;
                                    return;
                                }
                                boolean cleared = false;
                                boolean isChallenge = false;
                                try {
                                    if (value != null && !"null".equals(value)) {
                                        Object parsed = new JSONTokener(value).nextValue();
                                        String jsonStr = parsed instanceof String ? (String) parsed : value;
                                        JSONObject obj = new JSONObject(jsonStr);
                                        String t = obj.optString("t", "");
                                        int htmlLen = obj.optInt("l", 0);
                                        String snippet = obj.optString("s", "");
                                        boolean domCf = obj.optBoolean("cf", false);
                                        isChallenge = domCf || looksLikeChallengePage(t, snippet);
                                        if (!isChallenge && htmlLen > 300) {
                                            cleared = true;
                                        }
                                    }
                                } catch (Exception ignored) {
                                    cleared = false;
                                }
                                if (cleared) {
                                    challengeCleared = true;
                                    challengeClearedAtMs = System.currentTimeMillis();
                                    challengeShieldPollRunnable = null;
                                    persistCurrentHostCookiesAndUa();
                                    updatePopupBlockButton();
                                    injectStreamCaptureHooks(webView);
                                    if (blockPopups) {
                                        injectPopupShield(webView, false);
                                        overlayCleanRunnable = new Runnable() {
                                            @Override
                                            public void run() {
                                                overlayCleanRunnable = null;
                                                if (webView != null && isPopupShieldActive() && !isFinishing() && !autoCloseFinished) {
                                                    runOverlayCleaner(webView, false);
                                                }
                                            }
                                        };
                                        challengeHandler.postDelayed(overlayCleanRunnable, 900L);
                                        if (sawChallengeOnCurrentPage) {
                                            Toast.makeText(
                                                    InAppBrowserActivity.this,
                                                    "已通过人机验证，防弹窗拦截已自动开启",
                                                    Toast.LENGTH_SHORT
                                            ).show();
                                        }
                                    }
                                    maybeScheduleAutoCloseOnStream();
                                    return;
                                }
                                if (isChallenge) {
                                    sawChallengeOnCurrentPage = true;
                                }
                                updatePopupBlockButton();
                                if (challengeShieldPollRunnable != null) {
                                    challengeHandler.postDelayed(challengeShieldPollRunnable, 850L);
                                }
                            }
                        }
                );
            }
        };
        challengeHandler.postDelayed(challengeShieldPollRunnable, 450L);
    }

    private void updatePopupBlockButton() {
        if (popupBlockBtn == null) return;
        if (!blockPopups) {
            popupBlockBtn.setText("防弹窗:关");
            popupBlockBtn.setTextColor(Color.parseColor("#475569"));
            popupBlockBtn.setBackground(roundedBg(Color.parseColor("#F1F5F9"), Color.parseColor("#CBD5E1"), 6));
        } else if (!challengeCleared) {
            popupBlockBtn.setText("验证中·暂缓");
            popupBlockBtn.setTextColor(Color.parseColor("#B45309"));
            popupBlockBtn.setBackground(roundedBg(Color.parseColor("#FFFBEB"), Color.parseColor("#FCD34D"), 6));
        } else {
            String label = blockedPopupCount > 0 ? "防弹窗·拦" + blockedPopupCount : "防弹窗:开";
            popupBlockBtn.setText(label);
            popupBlockBtn.setTextColor(Color.parseColor("#047857"));
            popupBlockBtn.setBackground(roundedBg(Color.parseColor("#ECFDF5"), Color.parseColor("#6EE7B7"), 6));
        }
    }

    private void recordBlockedPopup(final String host) {
        lastBlockedPopupAtMs = System.currentTimeMillis();
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                blockedPopupCount += 1;
                updatePopupBlockButton();
                long now = System.currentTimeMillis();
                if (now - lastPopupToastAt > 2500L) {
                    lastPopupToastAt = now;
                    String tip = (host != null && !host.isEmpty())
                            ? "已拦截广告弹窗 (" + host + ")，请继续点击播放"
                            : "已拦截广告弹窗，请继续点击播放";
                    Toast.makeText(InAppBrowserActivity.this, tip, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private static boolean isSafeVerifyHost(String host) {
        if (host == null || host.isEmpty()) return true;
        String h = host.toLowerCase(Locale.ROOT);
        return h.contains("cloudflare.com")
                || h.contains("challenges.cloudflare")
                || h.contains("hcaptcha.com")
                || h.contains("recaptcha.net")
                || h.endsWith("gstatic.com")
                || h.contains("ddos-guard.net");
    }

    private static String extractRegistrableDomain(String urlOrHost) {
        if (urlOrHost == null || urlOrHost.trim().isEmpty()) return "";
        String host = urlOrHost.trim().toLowerCase(Locale.ROOT);
        try {
            if (host.startsWith("http://") || host.startsWith("https://")) {
                Uri u = Uri.parse(host);
                host = u.getHost() != null ? u.getHost().toLowerCase(Locale.ROOT) : "";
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

    private static boolean isSameRootDomain(String currentUrl, String targetUrl) {
        String a = extractRegistrableDomain(currentUrl);
        String b = extractRegistrableDomain(targetUrl);
        return !a.isEmpty() && a.equals(b);
    }

    private void injectPopupShield(final WebView view, boolean alsoCleanOverlays) {
        if (view == null) return;
        String js = "(function(){"
                + "if(!window.__sfPopupShield){"
                + "window.__sfPopupShield=true;"
                + "var noop=function(){};"
                + "var fakeWin=function(u){return{closed:false,close:noop,focus:noop,blur:noop,postMessage:noop,document:{write:noop,writeln:noop,close:noop,open:noop},location:{href:String(u||''),replace:noop,assign:noop}};};"
                + "try{window.open=function(u){return fakeWin(u);};}catch(e){}"
                + "try{Object.defineProperty(window,'open',{configurable:true,writable:true,value:function(u){return fakeWin(u);}});}catch(e){}"
                + "}"
                + "})();";
        view.evaluateJavascript(js, null);
        if (alsoCleanOverlays) {
            runOverlayCleaner(view, false);
        }
    }

    private void runOverlayCleaner(final WebView view, final boolean showToast) {
        if (view == null) return;
        String js = "(function(){"
                + "var count=0;"
                + "var skipRe=/turnstile|captcha|cf-|challenge|plyr|jwplayer|vjs|video-js|dplayer|artplayer|controls|play-btn|poster/i;"
                + "var adBoxRe=/(?:^|[-_\\s])(?:ad|ads|adv|advert|banner|promo|sponsor|floating-?ad|ad-?widget|popunder|popup-?ad|overlay-?ad|sticky-?ad|casino|betting|app-?dl|tg-?ad|livecam|cam-?ad|interstitial|preroll)(?:$|[-_\\s\\d])/i;"
                + "var adModalTextRe=/unblock\\s+adult|use\\s+a\\s+vpn|vpn\\s+for\\s+android|install\\s+vpn|download\\s+vpn|free\\s+vpn|your\\s+device\\s+is\\s+infected|update\\s+your\\s+browser|claim\\s+your\\s+prize|download\\s+app\\s+to\\s+watch|install\\s+app\\s+to\\s+continue/i;"
                + "var media=Array.prototype.slice.call(document.querySelectorAll('video,iframe:not([src*=\"challenges.cloudflare.com\"]):not([src*=\"recaptcha\"]):not([src*=\"hcaptcha\"])'));"
                + "var els=document.querySelectorAll('a,div,span,aside,section');"
                + "for(var i=0;i<els.length&&i<420;i++){"
                + "var el=els[i];"
                + "if(el.dataset&&el.dataset.sfCleaned)continue;"
                + "var idc=((el.id||'')+' '+(typeof el.className==='string'?el.className:''));"
                + "if(skipRe.test(idc))continue;"
                + "if(el.querySelector&&el.querySelector('video,iframe[src]:not([src*=\"ads\"]):not([src*=\"exoclick\"]):not([src*=\"tsyndicate\"]):not([src*=\"chaturbate\"])')){if(!adBoxRe.test(idc))continue;}"
                + "var cs=window.getComputedStyle(el);"
                + "if(cs.pointerEvents==='none'||cs.display==='none'||cs.visibility==='hidden')continue;"
                + "if(/play\\.(?:png|svg|webp|gif)/i.test(cs.backgroundImage||''))continue;"
                + "var pos=cs.position;"
                + "var z=parseInt(cs.zIndex||'0',10)||0;"
                + "if(pos!=='fixed'&&pos!=='absolute'&&pos!=='sticky')continue;"
                + "var r=el.getBoundingClientRect();"
                + "if(r.width<60||r.height<40)continue;"
                + "var isBlankAdEl=(el.tagName==='A'&&el.target==='_blank');"
                + "var isAdCls=adBoxRe.test(idc);"
                + "var isTransparent=parseFloat(cs.opacity||'1')<=0.12||cs.backgroundColor==='rgba(0, 0, 0, 0)'||cs.backgroundColor==='transparent';"
                + "var coversMedia=false;"
                + "for(var m=0;m<media.length;m++){"
                + "var mr=media[m].getBoundingClientRect();"
                + "if(mr.width>100&&mr.height>60&&r.left<mr.right&&r.right>mr.left&&r.top<mr.bottom&&r.bottom>mr.top){coversMedia=true;break;}"
                + "}"
                + "var txt=(el.textContent||'').replace(/\\s+/g,' ').trim();"
                + "var fakeAlertModal=(txt.length>=12&&txt.length<=420&&adModalTextRe.test(txt)&&(pos==='fixed'||z>=10||coversMedia)&&!el.querySelector('video'));"
                + "var fullScreen=(r.width>=window.innerWidth*0.7&&r.height>=window.innerHeight*0.5&&z>=60);"
                + "var emptyCover=(isTransparent&&z>=1&&!isBlankAdEl&&!el.querySelector('input,button,img,svg,canvas')&&txt.length===0&&(coversMedia||fullScreen));"
                + "var adFloat=(isAdCls&&(pos==='fixed'||pos==='sticky'||coversMedia)&&!el.querySelector('video'));"
                + "var isBlankAdLink=(isBlankAdEl&&coversMedia);"
                + "if(emptyCover||adFloat||isBlankAdLink||fakeAlertModal){"
                + "el.style.setProperty('pointer-events','none','important');"
                + "if(adFloat||isBlankAdLink||fakeAlertModal){el.style.setProperty('opacity','0','important');el.style.setProperty('visibility','hidden','important');el.style.setProperty('display','none','important');}"
                + "el.dataset.sfCleaned='1';"
                + "count++;"
                + "}"
                + "}"
                + "return count;"
                + "})();";
        view.evaluateJavascript(js, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                int removed = 0;
                try {
                    if (value != null && !"null".equals(value)) {
                        removed = Integer.parseInt(value.replace("\"", "").trim());
                    }
                } catch (Exception ignored) {
                    removed = 0;
                }
                if (showToast) {
                    Toast.makeText(
                            InAppBrowserActivity.this,
                            removed > 0
                                    ? "已禁用 " + removed + " 层隐形广告遮罩，请直接点播放"
                                    : "未发现透明广告遮罩（已开启弹窗拦截）",
                            Toast.LENGTH_SHORT
                    ).show();
                } else if (removed > 0) {
                    Toast.makeText(
                            InAppBrowserActivity.this,
                            "已自动禁用 " + removed + " 层隐形广告遮罩",
                            Toast.LENGTH_SHORT
                    ).show();
                }
            }
        });
    }

    private void applyUserAgent() {
        if (webView == null) return;
        webView.getSettings().setUserAgentString(isDesktopMode ? DESKTOP_UA : MOBILE_UA);
    }

    private void updateNavButtons() {
        if (webView == null) return;
        boolean canBack = webView.canGoBack();
        boolean canForward = webView.canGoForward();
        backBtn.setEnabled(canBack);
        backBtn.setTextColor(canBack ? Color.parseColor("#0F172A") : Color.parseColor("#CBD5E1"));
        forwardBtn.setEnabled(canForward);
        forwardBtn.setTextColor(canForward ? Color.parseColor("#0F172A") : Color.parseColor("#CBD5E1"));
    }

    private String normalizeUrl(String raw) {
        if (raw.startsWith("http://") || raw.startsWith("https://")) {
            return raw;
        }
        return "https://" + raw;
    }

    private void navigateToInput() {
        String raw = urlInput.getText() != null ? urlInput.getText().toString().trim() : "";
        if (raw.isEmpty()) return;
        String target = normalizeUrl(raw);
        hideKeyboard();
        if (webView != null) {
            allowNextManualNav = true;
            webView.loadUrl(target);
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && urlInput != null) {
            imm.hideSoftInputFromWindow(urlInput.getWindowToken(), 0);
        }
    }

    private String sanitizeHeaderValue(String raw) {
        if (raw == null) return "";
        return raw.replace('\r', ' ').replace('\n', ' ').trim();
    }

    private String detectStreamType(String url) {
        String low = url.toLowerCase(Locale.ROOT);
        if (low.contains(".mpd")) return "dash";
        if (low.contains(".m3u8")
                || low.contains("/hls/")
                || low.contains("/hls1/")
                || low.contains("/hls2/")
                || low.contains("/v/eyj")
                || (low.contains("f4splay.") && low.contains("/u/"))
                || (low.contains("f4scdn.") && low.contains("/u/"))
                || (low.contains("f4jav.") && low.contains("/u/"))
                || Pattern.compile("/u/[a-zA-Z0-9_-]{6,}/\\d+(?:[/?#]|$)").matcher(url).find()
                || low.contains("type=hls")
                || low.contains("format=hls")
                || low.matches(".*(?:playlist|master|index|chunklist|mono)[^/?#]*\\.txt(?:[/?#].*|$)")) {
            return "hls";
        }
        if (low.matches(".*\\.(?:mp4|m4v|mov)(?:[?#].*|$)")) return "mp4";
        if (low.matches(".*\\.webm(?:[?#].*|$)")) return "webm";
        return "unknown";
    }

    private class StreamCaptureBridge {
        @JavascriptInterface
        public void onCandidate(
                final String url,
                final String streamTypeHint,
                final String sniffKind,
                final String pageBase,
                final boolean adSuspect,
                final double durationSec
        ) {
            if (url == null || autoCloseFinished || isFinishing()) return;
            String trimmed = url.trim();
            if (!(trimmed.startsWith("http://") || trimmed.startsWith("https://"))) return;
            boolean bypass = "extm3u".equalsIgnoreCase(sniffKind) || "mpd".equalsIgnoreCase(sniffKind);
            if (!bypass && SKIP_STREAM_PATTERN.matcher(trimmed).find()) return;
            String refOrigin = "";
            String refUrl = "";
            String baseToUse = (pageBase != null && !pageBase.isEmpty()) ? pageBase : currentPageUrlCached;
            try {
                if (baseToUse != null && !baseToUse.isEmpty()) {
                    Uri bu = Uri.parse(baseToUse);
                    if (bu.getScheme() != null && bu.getAuthority() != null) {
                        refOrigin = bu.getScheme() + "://" + bu.getAuthority();
                        refUrl = baseToUse;
                    }
                }
            } catch (Exception ignored) {
                // ignore malformed base URL
            }
            String effectiveType = "extm3u".equalsIgnoreCase(sniffKind)
                    ? "hls"
                    : ("mpd".equalsIgnoreCase(sniffKind) ? "dash" : (streamTypeHint != null ? streamTypeHint : ""));
            enqueueCapturedStreamCandidate(trimmed, effectiveType, refUrl, refOrigin, bypass, adSuspect, durationSec);
        }
    }

    private void injectStreamCaptureHooks(final WebView view) {
        if (view == null || isFinishing() || autoCloseFinished) return;
        final String js = "(function(){"
                + "try{"
                + "try{['BarcodeDetector','FaceDetector','TextDetector'].forEach(function(n){if(n in window){try{Object.defineProperty(window,n,{value:undefined,configurable:true,writable:true});}catch(e){try{window[n]=undefined;}catch(e2){}}}});}catch(e){}"
                + "if(!window.sfStreamBridge||typeof window.sfStreamBridge.onCandidate!=='function')return;"
                + "if(!window.__sfSeenUrls)window.__sfSeenUrls={};"
                + "var pat=/(?:\\.m3u8|\\.mp4|\\.mpd|\\.m4v|\\.mov|\\.webm|\\/hls\\d*\\/|\\/m3u8\\/|\\/get_video|\\/videoplayback|\\/urlset\\/|\\/manifest(?:\\/|\\.|\\?|$)|\\/playlist(?:\\/|\\.|\\?|$)|\\/v\\/eyJ|(?:f4splay|f4scdn|f4jav)\\.[^\\/]+\\/u\\/[^\\/?#]+|\\/u\\/[a-zA-Z0-9_-]{6,}\\/\\d+(?:[\\/?#]|$)|(?:playlist|master|index|chunklist|mono)[^\\/?#]*\\.txt)(?:[\\/?#&=]|$)/i;"
                + "var skip=/(?:\\.(?:jpe?g|png|gif|webp|svg|ico|css|js|woff2?|ttf)(?:[?#]|$)|:\\/\\/(?:sample|preview|trailer|ads?)\\.|(?:^|[./])(?:(?:tencc|cc|awscc)\\d*\\.(?:dmm\\.co\\.jp|r18\\.com)|dmm\\.co\\.jp\\/(?:pv|litevideo|freepv)\\/|sample\\.mgstage\\.com|prestige-av\\.com\\/sample)|(?:^|[./])(?:playhubconnect|chnsrv|exosrv|onclkds|a-ads|ad-maven|propellerads|galaksion|monetag|richads|kadam|evadav|pushub|adcash|bidvertiser|zeropark|plugrush|trafficstars|trafficfactory|adxpansion|adnium|popmyads|clickaine|syndication|saawsedge|stripcdn|doppiocdn|chaturbate|mmcdn|bongacams|livejasmin|camwhores|myfreecams|streamate|camsoda|flirt4free|imlive|xlovecam|xhamsterlive|exoclick|tsyndicate|juicyads|trafficjunky|popads|popcash|clickadu|adsterra|hilltopads|magsrv|realsrv|smartpop|adnxs|spotx|springserve|adservice|adsystem|doubleclick|googlesyndication)\\.|\\/hls\\/\\d{6,}\\/master\\/|\\/thumb|\\/previews?|\\/samples?|\\/trailers?|\\/litevideo\\/|\\/freepv\\/|\\/pv\\/|\\/dmc\\/|\\/short\\/|\\/demo\\/|\\/clips?\\/|\\/sprite|\\/banners?|\\/preroll|\\/pre-roll|\\/vast|\\/vpaid|\\/ima\\/|\\/ima3\\/|\\/ssp\\/|\\/rtb\\/|\\/openrtb|\\/adx\\/|\\/bid\\/|\\/prebid\\/|\\/adunit|\\/adserver|\\/ad[-_]?video|\\/video[-_]?ad|\\/pop[-_]?video|\\/banner[-_]?video|\\/gif[-_]?video|\\/floating[-_]?ad|\\/autoplay[-_]?ad|\\/promo[-_]?video|\\/sponsors?\\/|\\/creatives?\\/|\\/campaigns?\\/|\\/floating\\/|\\/ads?\\/|\\/promo\\/|\\/teaser|\\/popunder|\\/commercial|\\/bumper|analytics|_(?:sm|dm|mhb|dmb)_(?:w|s)\\.(?:mp4|m3u8)(?:[?#]|$)|[_-](?:preview|trailer|sample|teaser|demo|ad\\d*|promo|banner)\\.(?:mp4|m3u8|webm|ts)(?:[?#]|$)|[?&](?:ad|preroll|preview|trailer|sample)=1)/i;"
                + "var hideDynAd=function(v,p){"
                + "  try{"
                + "    if(" + (NativeBrowserPlugin.isFilterDynamicOverlaysEnabled() ? "true" : "false") + "){"
                + "      var tgt=p||v;if(tgt&&tgt.style){tgt.style.setProperty('pointer-events','none','important');tgt.style.setProperty('opacity','0','important');}"
                + "      if(v&&typeof v.pause==='function'){try{v.muted=true;v.pause();}catch(e){}}"
                + "    }"
                + "  }catch(e){}"
                + "};"
                + "var isAdEl=function(el,w){"
                + "  if(!el)return false;"
                + "  try{"
                + "    var v=(el.tagName==='VIDEO')?el:(el.closest&&el.closest('video'));"
                + "    var t=v||el;"
                + "    var hasCtrl=Boolean(v&&(v.hasAttribute('controls')||(v.videoWidth>=400&&v.videoHeight>=220)||(v.closest&&v.closest('.plyr,.video-js,.dplayer,.artplayer-app,.jwplayer,.MacPlayer,.myui-player,.stui-player,#player'))));"
                + "    if(v&&w){var vr0=v.getBoundingClientRect();if(vr0.width>=w.innerWidth*0.6&&vr0.height>=180)hasCtrl=true;}"
                + "    var anc=t.closest&&t.closest('a[href]');"
                + "    if(anc&&!hasCtrl){var al=anc.getAttribute('href')||'';if(anc.target==='_blank'||(/^https?:\\/\\//i.test(al)&&al.indexOf(w.location.host)<0)){hideDynAd(v,anc);return true;}}"
                + "    var p=t,depth=0;"
                + "    var adClsRe=/(?:^|[-_\\s])(?:ad|ads|adv|advert|banner|promo|sponsor|floating-?ad|ad-?widget|popunder|popup-?ad|overlay-?ad|ad-?overlay|sticky-?ad|casino|betting|app-?dl|tg-?ad|creative|livecam|cam-?ad|interstitial|preroll|vjs-ad|ima-ad)(?:$|[-_\\s\\d])/i;"
                + "    while(p&&depth<6){"
                + "      var idc=((p.id||'')+' '+(typeof p.className==='string'?p.className:''));"
                + "      if(!hasCtrl&&adClsRe.test(idc)){hideDynAd(v,p);return true;}"
                + "      if(" + (NativeBrowserPlugin.isFilterDynamicOverlaysEnabled() ? "true" : "false") + "&&!hasCtrl&&w&&w.getComputedStyle){try{var pcs=w.getComputedStyle(p);if((pcs.position==='fixed'||pcs.position==='sticky')&&depth<4){var pr=p.getBoundingClientRect();if(pr.width>0&&pr.height>0&&(pr.width<w.innerWidth*0.65||pr.height<w.innerHeight*0.45)){hideDynAd(v,p);return true;}}}catch(e){}}"
                + "      p=p.parentElement;depth++;"
                + "    }"
                + "    if(v){"
                + "      var d=Number(v.duration);"
                + "      if(" + (NativeBrowserPlugin.getTinyAdDurationSec() > 0.0 ? "true" : "false") + "&&isFinite(d)&&d>0&&d<" + ((int) Math.round(NativeBrowserPlugin.getTinyAdDurationSec())) + "&&!(hasCtrl&&v.videoWidth>=640))return true;"
                + "      if(" + (NativeBrowserPlugin.isFilterDynamicOverlaysEnabled() ? "true" : "false") + "&&!hasCtrl&&v.hasAttribute('loop')&&(v.hasAttribute('muted')||v.muted)&&v.hasAttribute('autoplay')){hideDynAd(v,v);return true;}"
                + "      var r=v.getBoundingClientRect();if(" + (NativeBrowserPlugin.isFilterDynamicOverlaysEnabled() ? "true" : "false") + "&&r.width>0&&r.height>0&&(r.width<220||r.height<130)&&!hasCtrl){hideDynAd(v,v);return true;}"
                + "    }"
                + "  }catch(e){}"
                + "  return false;"
                + "};"
                + "var emit=function(u,t,k,baseHref,adFlag,dur){"
                + "  if(!u||typeof u!=='string')return;"
                + "  u=u.trim();if(!/^https?:\\/\\//i.test(u))return;"
                + "  if(k!=='extm3u'&&skip.test(u))return;"
                + "  var key=u+'|'+(k||'')+'|'+(adFlag?'ad':'ok');"
                + "  if(window.__sfSeenUrls[key])return;"
                + "  window.__sfSeenUrls[key]=1;"
                + "  try{window.sfStreamBridge.onCandidate(u,t||'',k||'',baseHref||location.href,Boolean(adFlag),Number(dur||0)||0);}catch(e){}"
                + "};"
                + "var scanObj=function(o,d,baseHref){"
                + "  if(!o||d>4)return;"
                + "  if(typeof o==='string'){if(pat.test(o))emit(o,'','',baseHref,false,0);return;}"
                + "  if(Array.isArray(o)){for(var i=0;i<o.length&&i<20;i++)scanObj(o[i],d+1,baseHref);return;}"
                + "  if(typeof o==='object'){"
                + "    var ks=Object.keys(o);"
                + "    for(var i=0;i<ks.length&&i<40;i++){"
                + "      var k=ks[i],v=o[k];"
                + "      if(typeof v==='string'&&/^https?:\\/\\//i.test(v)&&(pat.test(v)||/^(?:streaming_url|stream_url|hls|hls_url|m3u8|m3u8_url|video_url|play_url|file|src|url)$/i.test(k))){"
                + "        var isHls=/m3u8|hls/i.test(k)||/(?:\\.m3u8|\\/hls\\d*\\/)/i.test(v);"
                + "        emit(v,isHls?'hls':'','',baseHref,false,0);"
                + "      }else{scanObj(v,d+1,baseHref);}"
                + "    }"
                + "  }"
                + "};"
                + "var sniffHead=function(buf){"
                + "  try{"
                + "    if(!buf)return '';"
                + "    var b=buf instanceof Uint8Array?buf:new Uint8Array(buf,0,Math.min(buf.byteLength||0,128));"
                + "    var i=0;if(b.length>=3&&b[0]===239&&b[1]===187&&b[2]===191)i=3;"
                + "    while(i<b.length&&(b[i]===32||b[i]===9||b[i]===10||b[i]===13))i++;"
                + "    if(i+7<=b.length&&b[i]===35&&b[i+1]===69&&b[i+2]===88&&b[i+3]===84&&b[i+4]===77&&b[i+5]===51&&b[i+6]===85)return 'extm3u';"
                + "    if(i+4<=b.length&&b[i]===60&&b[i+1]===77&&b[i+2]===80&&b[i+3]===68)return 'mpd';"
                + "  }catch(e){}return '';"
                + "};"
                + "var sniffText=function(txt){"
                + "  if(!txt||typeof txt!=='string')return '';"
                + "  var h=txt.replace(/^\\uFEFF/,'').trimStart().slice(0,32);"
                + "  if(h.indexOf('#EXTM3U')===0)return 'extm3u';"
                + "  if(h.indexOf('<MPD')===0)return 'mpd';"
                + "  return '';"
                + "};"
                + "var mseHintRe=/(?:m3u8|hls|\\.mpd|\\.mp4|\\.webm|videoplayback|manifest|playlist|chunklist|get_video|urlset|[?&](?:mime|type|format)=?(?:m3u8|mp4|video|hls|dash|webm))/i;"
                + "var scanPerf=function(w,baseHref,hasBlobPlaying){"
                + "  try{if(!(w&&w.performance&&w.performance.getEntriesByType))return;"
                + "  var rs=w.performance.getEntriesByType('resource')||[];"
                + "  for(var ri=0;ri<rs.length&&ri<240;ri++){var en=rs[ri];if(!en||!en.name)continue;"
                + "    var nm=en.name;if(pat.test(nm)){emit(nm,'','',baseHref,false,0);continue;}"
                + "    if(hasBlobPlaying&&(en.initiatorType==='fetch'||en.initiatorType==='xmlhttprequest'||en.initiatorType==='video')&&mseHintRe.test(nm)){"
                + "      var isH=/m3u8|hls|chunklist|playlist/i.test(nm);emit(nm,isH?'hls':'','',baseHref,false,0);"
                + "    }"
                + "  }}catch(e){}"
                + "};"
                + "var patchWin=function(w,baseHref){"
                + "  if(!w||w.__sfInAppHooked)return;"
                + "  w.__sfInAppHooked=true;"
                + "  try{var ofetch=w.fetch;if(typeof ofetch==='function'){"
                + "    w.fetch=function(input){"
                + "      var reqUrl=typeof input==='string'?input:(input&&input.url?input.url:'');"
                + "      return ofetch.apply(this,arguments).then(function(resp){"
                + "        try{"
                + "          var absUrl=(resp&&resp.url)?resp.url:reqUrl;"
                + "          try{if(absUrl)absUrl=new URL(absUrl,baseHref||w.location.href).href;}catch(e){}"
                + "          var ct=((resp&&resp.headers&&resp.headers.get&&resp.headers.get('content-type'))||'').toLowerCase();"
                + "          var cl=parseInt((resp&&resp.headers&&resp.headers.get&&resp.headers.get('content-length'))||'0',10)||0;"
                + "          if(ct.indexOf('video/')===0||ct.indexOf('mpegurl')>=0||ct.indexOf('m3u8')>=0){emit(absUrl,ct.indexOf('video/')===0?'':'hls','',baseHref,false,0);return resp;}"
                + "          if(ct.indexOf('dash+xml')>=0){emit(absUrl,'dash','',baseHref,false,0);return resp;}"
                + "          if(ct.indexOf('audio/')===0||ct.indexOf('font/')===0||cl>1048576)return resp;"
                + "          if(ct.indexOf('image/')===0||ct.indexOf('octet-stream')>=0||ct.indexOf('binary')>=0){"
                + "            resp.clone().arrayBuffer().then(function(ab){var kind=sniffHead(ab);if(kind&&absUrl)emit(absUrl,kind==='extm3u'?'hls':'dash',kind,baseHref,false,0);}).catch(function(){});"
                + "            return resp;"
                + "          }"
                + "          resp.clone().text().then(function(txt){"
                + "            if(!txt)return;"
                + "            var kind=sniffText(txt);"
                + "            if(kind&&absUrl){emit(absUrl,kind==='extm3u'?'hls':'dash',kind,baseHref,false,0);return;}"
                + "            if(txt.length>524288)return;"
                + "            try{scanObj(JSON.parse(txt),0,baseHref);}catch(e){"
                + "              var ms=txt.match(/https?:\\/\\/[^\"'\\s<>]+?(?:\\.m3u8|\\.mp4|\\.mpd|\\.webm)(?:[^\"'\\s<>]*)/gi);"
                + "              if(ms)for(var i=0;i<ms.length&&i<16;i++)emit(ms[i],'','',baseHref,false,0);"
                + "            }"
                + "          }).catch(function(){});"
                + "        }catch(e){}"
                + "        return resp;"
                + "      });"
                + "    };"
                + "  }}catch(e){}"
                + "  try{var oo=w.XMLHttpRequest.prototype.open,os=w.XMLHttpRequest.prototype.send;"
                + "  w.XMLHttpRequest.prototype.open=function(m,u){this.__sfUrl=u||'';return oo.apply(this,arguments);};"
                + "  w.XMLHttpRequest.prototype.send=function(){"
                + "    var xhr=this;"
                + "    xhr.addEventListener('load',function(){"
                + "      try{"
                + "        var rawUrl=xhr.responseURL||xhr.__sfUrl||'';"
                + "        var absUrl=rawUrl;try{if(rawUrl)absUrl=new URL(rawUrl,baseHref||w.location.href).href;}catch(e){}"
                + "        var rt=xhr.responseType||'';"
                + "        if(rt==='arraybuffer'){var k1=sniffHead(xhr.response);if(k1&&absUrl)emit(absUrl,k1==='extm3u'?'hls':'dash',k1,baseHref,false,0);return;}"
                + "        if(rt==='blob'&&xhr.response&&xhr.response.size<=1048576&&typeof xhr.response.slice==='function'){xhr.response.slice(0,128).arrayBuffer().then(function(ab){var k2=sniffHead(ab);if(k2&&absUrl)emit(absUrl,k2==='extm3u'?'hls':'dash',k2,baseHref,false,0);}).catch(function(){});return;}"
                + "        if(rt&&rt!=='text')return;"
                + "        var txt=xhr.responseText||'';if(!txt)return;"
                + "        var tk=sniffText(txt);"
                + "        if(tk&&absUrl){emit(absUrl,tk==='extm3u'?'hls':'dash',tk,baseHref,false,0);return;}"
                + "        if(txt.length>524288)return;"
                + "        try{scanObj(JSON.parse(txt),0,baseHref);}catch(e){"
                + "          var ms=txt.match(/https?:\\/\\/[^\"'\\s<>]+?(?:\\.m3u8|\\.mp4|\\.mpd|\\.webm)(?:[^\"'\\s<>]*)/gi);"
                + "          if(ms)for(var i=0;i<ms.length&&i<16;i++)emit(ms[i],'','',baseHref,false,0);"
                + "        }"
                + "      }catch(e){}"
                + "    });"
                + "    return os.apply(this,arguments);"
                + "  };}catch(e){}"
                + "  try{var sd=Object.getOwnPropertyDescriptor(w.HTMLMediaElement.prototype,'src');"
                + "  if(sd&&sd.set){Object.defineProperty(w.HTMLMediaElement.prototype,'src',{configurable:true,get:sd.get,set:function(v){"
                + "    if(typeof v==='string'){if(!/^blob:/i.test(v)){try{var sdAd=isAdEl(this,w);emit(new URL(v,baseHref||w.location.href).href,'','',baseHref,sdAd,0);}catch(e){}}else{setTimeout(function(){scanPerf(w,baseHref,true);},350);}}"
                + "    return sd.set.call(this,v);"
                + "  }});}}catch(e){}"
                + "  try{var oPlay=w.HTMLMediaElement.prototype.play;if(typeof oPlay==='function'){w.HTMLMediaElement.prototype.play=function(){try{var cs=this.currentSrc||this.src||'';var d=(isFinite(Number(this.duration))&&Number(this.duration)>0)?Number(this.duration):0;var plAd=Boolean(" + (NativeBrowserPlugin.getTinyAdDurationSec() > 0.0 ? "true" : "false") + "&&d>0&&d<" + ((int) Math.round(NativeBrowserPlugin.getTinyAdDurationSec())) + ")||isAdEl(this,w);if(cs&&!/^blob:/i.test(cs)){emit(new URL(cs,baseHref||w.location.href).href,'','',baseHref,plAd,d);}else if(!plAd){setTimeout(function(){scanPerf(w,baseHref,true);},350);}}catch(e){}return oPlay.apply(this,arguments);};}}catch(e){}"
                + "  try{if(!w.__sfHlsHook&&w.Hls&&w.Hls.prototype&&typeof w.Hls.prototype.loadSource==='function'){"
                + "    w.__sfHlsHook=true;var oh=w.Hls.prototype.loadSource;"
                + "    w.Hls.prototype.loadSource=function(u){try{if(typeof u==='string')emit(new URL(u,baseHref||w.location.href).href,'hls','extm3u',baseHref,false,0);}catch(e){}return oh.apply(this,arguments);};"
                + "  }}catch(e){}"
                + "};"
                + "var scanWin=function(w,baseHref){"
                + "  if(!w||!w.document)return;"
                + "  patchWin(w,baseHref);"
                + "  var hasBlobPlaying=false;"
                + "  try{var vs=w.document.querySelectorAll('video,video source,source');for(var i=0;i<vs.length&&i<30;i++){"
                + "    var el=vs[i],vEl=el.tagName==='VIDEO'?el:(el.closest&&el.closest('video'));"
                + "    var dur=(vEl&&isFinite(Number(vEl.duration))&&Number(vEl.duration)>0)?Number(vEl.duration):0;"
                + "    var adFlg=Boolean(" + (NativeBrowserPlugin.getTinyAdDurationSec() > 0.0 ? "true" : "false") + "&&dur>0&&dur<" + ((int) Math.round(NativeBrowserPlugin.getTinyAdDurationSec())) + ")||isAdEl(el,w);"
                + "    var cSrc=vEl&&vEl.currentSrc||'';"
                + "    if(!adFlg&&vEl&&(/^blob:/i.test(cSrc)||(!vEl.paused&&vEl.readyState>=2)))hasBlobPlaying=true;"
                + "    if(cSrc&&!/^blob:/i.test(cSrc))emit(cSrc,'','',baseHref,adFlg,dur);"
                + "    ['src','data-src','data-file','data-video','data-hls'].forEach(function(a){var av=el.getAttribute&&el.getAttribute(a);if(av&&!/^blob:/i.test(av)){try{emit(new URL(av,baseHref).href,'','',baseHref,adFlg,dur);}catch(e){}}});"
                + "  }}catch(e){}"
                + "  try{if(w.dp&&w.dp.video&&w.dp.video.src&&!/^blob:/i.test(w.dp.video.src))emit(w.dp.video.src,'','',baseHref,false,0);}catch(e){}"
                + "  try{if(w.dp&&w.dp.options&&w.dp.options.video&&w.dp.options.video.url&&!/^blob:/i.test(w.dp.options.video.url))emit(w.dp.options.video.url,'','',baseHref,false,0);}catch(e){}"
                + "  try{if(w.art&&w.art.url&&!/^blob:/i.test(w.art.url))emit(w.art.url,'','',baseHref,false,0);}catch(e){}"
                + "  try{if(w.art&&w.art.option&&w.art.option.url&&!/^blob:/i.test(w.art.option.url))emit(w.art.option.url,'','',baseHref,false,0);}catch(e){}"
                + "  try{if(w.MacPlayer&&typeof w.MacPlayer.PlayUrl==='string'&&/^https?:\\/\\//i.test(w.MacPlayer.PlayUrl))emit(w.MacPlayer.PlayUrl,'','',baseHref,false,0);}catch(e){}"
                + "  try{if(typeof w.jwplayer==='function'){var jp=w.jwplayer();if(jp&&typeof jp.getPlaylist==='function')scanObj(jp.getPlaylist(),0,baseHref);}}catch(e){}"
                + "  try{if(w.videojs&&typeof w.videojs.getPlayers==='function'){var vps=w.videojs.getPlayers();Object.keys(vps||{}).forEach(function(k){var p=vps[k];if(p&&typeof p.currentSrc==='function'){var u=p.currentSrc();if(u&&!/^blob:/i.test(u))emit(u,'','',baseHref,false,0);}});}}catch(e){}"
                + "  try{if(w.player_aaaa&&typeof w.player_aaaa.url==='string'&&w.player_aaaa.url){var pu=w.player_aaaa.url,pe=Number(w.player_aaaa.encrypt||0);if(pe===1)pu=decodeURIComponent(pu);else if(pe===2)pu=decodeURIComponent(atob(pu));pu=pu.replace(/\\\\\\//g,'/').trim();if(/^https?:\\/\\//i.test(pu)&&pat.test(pu))emit(pu,'','',baseHref,false,0);}}catch(e){}"
                + "  scanPerf(w,baseHref,hasBlobPlaying);"
                + "};"
                + "scanWin(window,location.href);"
                + "if(!window.__sfInAppScanTimer){"
                + "  window.__sfInAppScanCount=0;"
                + "  window.__sfInAppScanTimer=setInterval(function(){"
                + "    window.__sfInAppScanCount++;"
                + "    if(window.__sfInAppScanCount>45){clearInterval(window.__sfInAppScanTimer);window.__sfInAppScanTimer=null;return;}"
                + "    scanWin(window,location.href);"
                + "    try{var ifs=document.querySelectorAll('iframe');for(var i=0;i<ifs.length&&i<8;i++){try{if(ifs[i].contentWindow&&ifs[i].contentWindow.location.href!=='about:blank'){scanWin(ifs[i].contentWindow,ifs[i].contentWindow.location.href);}}catch(e){}}}catch(e){}"
                + "  },1100);"
                + "}"
                + "}catch(e){}"
                + "})()";
        view.evaluateJavascript(js, null);
    }

    private void recordStreamIfMatch(WebResourceRequest request) {
        if (request == null || request.getUrl() == null) return;
        String url = request.getUrl().toString();
        if (!(url.startsWith("http://") || url.startsWith("https://"))) return;

        Map<String, String> headers = request.getRequestHeaders();
        String referer = "";
        String origin = "";
        boolean isVideoFetchDest = false;
        boolean hasByteRange = false;
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                String k = entry.getKey();
                if (k == null) continue;
                String v = entry.getValue();
                if ("referer".equalsIgnoreCase(k)) {
                    referer = sanitizeHeaderValue(v);
                } else if ("origin".equalsIgnoreCase(k)) {
                    origin = sanitizeHeaderValue(v);
                } else if ("sec-fetch-dest".equalsIgnoreCase(k) && v != null && "video".equalsIgnoreCase(v.trim())) {
                    isVideoFetchDest = true;
                } else if ("accept".equalsIgnoreCase(k) && v != null) {
                    String lv = v.toLowerCase(Locale.ROOT);
                    if (lv.contains("video/") || lv.contains("mpegurl") || lv.contains("dash+xml")) {
                        isVideoFetchDest = true;
                    }
                } else if ("range".equalsIgnoreCase(k) && v != null && v.toLowerCase(Locale.ROOT).startsWith("bytes=")) {
                    hasByteRange = true;
                }
            }
        }
        boolean isGenericByteRange = hasByteRange && !NativeBrowserPlugin.SKIP_RANGE_ASSET_PATTERN.matcher(url).find();
        if (!STREAM_URL_PATTERN.matcher(url).find() && !isVideoFetchDest && !isGenericByteRange) {
            return;
        }
        // NEVER let Range / Accept: video/* bypass ad/SSP/preview blocklist (e.g. playhubconnect.com/SSP/... or chnsrv/H4sI)
        if (NativeBrowserPlugin.isSmartOrCustomAdUrl(url)) {
            boolean isNewAd = filteredAdUrls.add(url);
            if (isNewAd) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (autoCloseFinished || isFinishing()) return;
                        filteredAdCount = filteredAdUrls.size();
                        refreshStreamStatusUi();
                    }
                });
            }
            return;
        }
        enqueueCapturedStreamCandidate(url, "", referer, origin, false, false, 0.0);
    }

    private void enqueueCapturedStreamCandidate(
            final String url,
            final String streamTypeHint,
            String referer,
            String origin,
            final boolean bypassSkipPattern,
            final boolean preFlaggedAd,
            final double domDurationSec
    ) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) return;
        if (!bypassSkipPattern && SKIP_STREAM_PATTERN.matcher(url).find()) return;
        try {
            String pageUrl = (currentPageUrlCached != null && !currentPageUrlCached.isEmpty()) ? currentPageUrlCached : initialUrl;
            Uri streamUri = Uri.parse(url);
            Uri pageUri = Uri.parse(pageUrl);
            String streamHost = streamUri.getHost() != null ? streamUri.getHost().toLowerCase(Locale.ROOT) : "";
            String pageHost = pageUri.getHost() != null ? pageUri.getHost().toLowerCase(Locale.ROOT) : "";
            String pageOrigin = (pageUri.getScheme() != null && pageUri.getAuthority() != null)
                    ? (pageUri.getScheme() + "://" + pageUri.getAuthority())
                    : "";
            if (!streamHost.isEmpty() && !pageHost.isEmpty() && !streamHost.equals(pageHost) && !pageOrigin.isEmpty()) {
                String refHost = "";
                String refPath = "";
                if (!referer.isEmpty()) {
                    Uri ru = Uri.parse(referer);
                    refHost = ru.getHost() != null ? ru.getHost().toLowerCase(Locale.ROOT) : "";
                    refPath = ru.getPath() != null ? ru.getPath().toLowerCase(Locale.ROOT) : "";
                }
                boolean hasEmbedPath = refPath.contains("/e/") || refPath.contains("/embed") || refPath.contains("/play") || refPath.contains("/v/");
                if (referer.isEmpty() || (refHost.equals(streamHost) && !hasEmbedPath)) {
                    referer = pageOrigin + "/";
                }
                String refOrigin = "";
                if (!referer.isEmpty()) {
                    Uri ruOrigin = Uri.parse(referer);
                    if (ruOrigin.getScheme() != null && ruOrigin.getAuthority() != null) {
                        refOrigin = ruOrigin.getScheme() + "://" + ruOrigin.getAuthority();
                    }
                }
                String originHost = "";
                if (!origin.isEmpty()) {
                    Uri ou = Uri.parse(origin);
                    originHost = ou.getHost() != null ? ou.getHost().toLowerCase(Locale.ROOT) : "";
                }
                if (origin.isEmpty() || originHost.equals(streamHost)) {
                    origin = (!refOrigin.isEmpty() && (!refHost.equals(streamHost) || hasEmbedPath))
                            ? refOrigin
                            : pageOrigin;
                }
            }
        } catch (Exception ignored) {
            // keep original headers if URI parsing fails
        }

        double liveTinyDur = NativeBrowserPlugin.getTinyAdDurationSec();
        boolean definitelyAd = (preFlaggedAd && (
                NativeBrowserPlugin.isSmartOrCustomAdUrl(url)
                        || (liveTinyDur > 0.0 && domDurationSec > 0.0 && domDurationSec < liveTinyDur)
                        || hasVerifiedRealStreamCaptured()
        )) || (!bypassSkipPattern && NativeBrowserPlugin.isSmartOrCustomAdUrl(url));
        if (definitelyAd) {
            // Only hard-drop when clearly an ad URL, confirmed short clip, or after real feature stream is captured
            boolean isNewAd = filteredAdUrls.add(url);
            if (isNewAd) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (autoCloseFinished || isFinishing()) return;
                        filteredAdCount = filteredAdUrls.size();
                        refreshStreamStatusUi();
                    }
                });
            }
            return;
        }

        final String detectedType = (streamTypeHint != null && !streamTypeHint.isEmpty())
                ? streamTypeHint
                : detectStreamType(url);
        final boolean provisionalAdSuspect = preFlaggedAd && !bypassSkipPattern;
        final JSONObject capturedItem;
        final int count;
        synchronized (capturedStreams) {
            JSONObject existing = capturedStreams.get(url);
            if (existing != null) {
                boolean wasHeuristicAd = existing.optBoolean("adSuspect", false)
                        && existing.optLong("contentLengthBytes", 0L) <= 0L
                        && existing.optDouble("durationSec", 0.0) <= 0.0;
                if (!provisionalAdSuspect && wasHeuristicAd) {
                    // Clean non-ad capture upgrades a provisional adSuspect entry
                } else if (!bypassSkipPattern || NativeBrowserPlugin.isStreamVerifiedReal(existing)) {
                    return;
                }
                try {
                    if (!provisionalAdSuspect) {
                        existing.remove("adSuspect");
                        existing.put("probeStatus", "pending");
                    }
                    if (bypassSkipPattern && !"dash".equals(detectedType)) {
                        existing.put("streamType", "hls");
                    }
                    if (!referer.isEmpty()) existing.put("referer", referer);
                    if (!origin.isEmpty()) existing.put("origin", origin);
                    capturedItem = existing;
                } catch (Exception ignored) {
                    return;
                }
            } else {
                if (!NativeBrowserPlugin.ensureRoomForStreamCandidate(capturedStreams, MAX_CAPTURED_STREAMS)) {
                    return;
                }
                try {
                    capturedItem = new JSONObject();
                    capturedItem.put("url", url);
                    if (!referer.isEmpty()) capturedItem.put("referer", referer);
                    if (!origin.isEmpty()) capturedItem.put("origin", origin);
                    capturedItem.put("streamType", detectedType);
                    capturedItem.put("probeStatus", provisionalAdSuspect ? "tiny_ad_clip" : "pending");
                    if (provisionalAdSuspect) capturedItem.put("adSuspect", true);
                    capturedItem.put("_capturedAtMs", System.currentTimeMillis());
                    if (domDurationSec > 0.0) {
                        capturedItem.put("durationSec", Math.round(domDurationSec * 10.0) / 10.0);
                    }
                    capturedStreams.put(url, capturedItem);
                } catch (Exception ignored) {
                    return;
                }
            }
            if (provisionalAdSuspect) {
                filteredAdUrls.add(url);
            } else {
                filteredAdUrls.remove(url);
            }
            filteredAdCount = filteredAdUrls.size();
            count = capturedStreams.size();
        }

        final String probeReferer = referer;
        final String probeOrigin = origin;
        final String probeUa = isDesktopMode ? DESKTOP_UA : MOBILE_UA;
        final String probeCookie = readCookiesForUrl(url);
        Runnable probeTask = new Runnable() {
            @Override
            public void run() {
                if (autoCloseFinished || isFinishing()) return;
                JSONObject meta = NativeBrowserPlugin.probeStreamMetadata(
                        url,
                        capturedItem.optString("streamType", ""),
                        probeReferer,
                        probeOrigin,
                        probeUa,
                        probeCookie,
                        ProxyRouter.isEnabled()
                );
                String status = meta.optString("probeStatus", "unknown");
                if (domDurationSec >= NativeBrowserPlugin.getRealFeatureDurationSec() && "unknown".equals(status)) {
                    status = "verified_real";
                }
                synchronized (capturedStreams) {
                    try {
                        capturedItem.put("probeStatus", status);
                        String resolvedType = meta.optString("resolvedStreamType", "");
                        if (!resolvedType.isEmpty()) {
                            capturedItem.put("streamType", resolvedType);
                        }
                        if (meta.has("contentLengthBytes")) {
                            capturedItem.put("contentLengthBytes", meta.optLong("contentLengthBytes"));
                            capturedItem.put("isEstimatedSize", meta.optBoolean("isEstimatedSize", false));
                        } else if ("hls".equalsIgnoreCase(resolvedType) || "dash".equalsIgnoreCase(resolvedType)) {
                            capturedItem.remove("contentLengthBytes");
                            capturedItem.remove("isEstimatedSize");
                        }
                        if (meta.has("durationSec")) {
                            capturedItem.put("durationSec", meta.optDouble("durationSec"));
                        }
                        if (meta.has("segmentReachable")) {
                            capturedItem.put("segmentReachable", meta.optBoolean("segmentReachable"));
                        }
                        if (meta.has("deadStream")) {
                            capturedItem.put("deadStream", meta.optBoolean("deadStream"));
                        }
                        if (meta.has("resolutionLabel")) {
                            capturedItem.put("resolutionLabel", meta.optString("resolutionLabel"));
                        }
                        if (meta.has("videoWidth")) {
                            capturedItem.put("videoWidth", meta.optInt("videoWidth"));
                        }
                        if (meta.has("videoHeight")) {
                            capturedItem.put("videoHeight", meta.optInt("videoHeight"));
                        }
                        if (meta.has("bitrateBps")) {
                            capturedItem.put("bitrateBps", meta.optLong("bitrateBps"));
                        }
                        if (meta.has("reliabilityScore")) {
                            capturedItem.put("reliabilityScore", meta.optInt("reliabilityScore"));
                        }
                        if (meta.has("probeDimensions")) {
                            capturedItem.put("probeDimensions", meta.optInt("probeDimensions"));
                        }
                        if (meta.has("variantCount")) {
                            capturedItem.put("variantCount", meta.optInt("variantCount"));
                        }
                        if (meta.has("segmentCount")) {
                            capturedItem.put("segmentCount", meta.optInt("segmentCount"));
                        }
                        if (meta.has("encrypted")) {
                            capturedItem.put("encrypted", meta.optBoolean("encrypted"));
                        }
                        if (meta.has("errorHint")) {
                            capturedItem.put("errorHint", meta.optString("errorHint"));
                        }
                        if (meta.has("probeHttpCode")) {
                            capturedItem.put("probeHttpCode", meta.optInt("probeHttpCode"));
                        }
                        if (meta.optBoolean("preferNoReferer", false)) {
                            capturedItem.put("preferNoReferer", true);
                        }
                        if (meta.optBoolean("adSuspect", false)) {
                            capturedItem.put("adSuspect", true);
                        } else if ("verified_real".equals(status)) {
                            capturedItem.remove("adSuspect");
                        }
                    } catch (Exception ignored) {
                    }
                }
                final boolean isTinyAd = "tiny_ad_clip".equals(status) || meta.optBoolean("adSuspect", false);
                final boolean isConfirmedReal = "verified_real".equals(status) && !isTinyAd;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (autoCloseFinished || isFinishing()) return;
                        if (isTinyAd) {
                            filteredAdUrls.add(url);
                            filteredAdCount = filteredAdUrls.size();
                            if (autoCloseStreamScheduled && autoCloseIsFallbackMode && !hasVerifiedRealStreamCaptured() && autoCloseStreamRunnable != null) {
                                challengeHandler.removeCallbacks(autoCloseStreamRunnable);
                                challengeHandler.postDelayed(autoCloseStreamRunnable, 5500L);
                            }
                        } else if (isConfirmedReal && filteredAdUrls.remove(url)) {
                            filteredAdCount = filteredAdUrls.size();
                        }
                        refreshStreamStatusUi();
                        maybeScheduleAutoCloseOnStream();
                        if (isTinyAd && !hasVerifiedRealStreamCaptured() && !showedAdFilterToast) {
                            showedAdFilterToast = true;
                            if (streamStatusBarView == null) {
                                Toast.makeText(
                                        InAppBrowserActivity.this,
                                        "已自动过滤动态广告视频，请继续点击下方真实视频播放",
                                        Toast.LENGTH_SHORT
                                ).show();
                            }
                        }
                    }
                });
            }
        };
        try {
            if (!probeExecutor.isShutdown()) {
                probeExecutor.execute(probeTask);
            }
        } catch (Exception ignored) {
        }

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (autoCloseFinished || isFinishing()) return;
                refreshStreamStatusUi();
                if (count == 1 && !autoCloseOnStream && streamStatusBarView == null && verifyOnly) {
                    Toast.makeText(
                            InAppBrowserActivity.this,
                            "正在识别视频大小，确认正片后点底部「返回播放」",
                            Toast.LENGTH_SHORT
                    ).show();
                }
            }
        });
    }

    private String formatDurationBrief(double sec) {
        if (sec < 1.0) return "";
        int totalSec = (int) Math.round(sec);
        int h = totalSec / 3600;
        int m = (totalSec % 3600) / 60;
        int s = totalSec % 60;
        if (h > 0) {
            return m > 0 ? (h + "时" + m + "分") : (h + "时");
        }
        if (m > 0) {
            return (m >= 10 || s == 0) ? (m + "分") : (m + "分" + s + "秒");
        }
        return s + "秒";
    }

    private String formatBytesBrief(long bytes, boolean estimated) {
        if (bytes <= 0L) return "";
        String prefix = estimated ? "≈" : "";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1024.0) {
            return prefix + String.format(Locale.US, "%.1fGB", mb / 1024.0);
        }
        if (mb >= 10.0) {
            return prefix + Math.round(mb) + "MB";
        }
        if (mb >= 1.0) {
            return prefix + String.format(Locale.US, "%.1fMB", mb);
        }
        return prefix + Math.max(1L, bytes / 1024L) + "KB";
    }

    private String buildStreamSpecSummary(JSONObject item) {
        if (item == null) return "";
        StringBuilder sb = new StringBuilder();
        String res = NativeBrowserPlugin.formatResolutionTag(item);
        if (!res.isEmpty()) sb.append(res);
        String dur = formatDurationBrief(item.optDouble("durationSec", 0.0));
        if (!dur.isEmpty()) {
            if (sb.length() > 0) sb.append("·");
            sb.append(dur);
        }
        String sz = formatBytesBrief(item.optLong("contentLengthBytes", 0L), item.optBoolean("isEstimatedSize", false));
        if (!sz.isEmpty()) {
            if (sb.length() > 0) sb.append("·");
            sb.append(sz);
        }
        return sb.toString();
    }

    private void refreshStreamStatusUi() {
        int realCount = 0;
        int unknownCount = 0;
        int adCount = 0;
        int deadCount = 0;
        int pendingCount = 0;
        int totalCaptured = 0;
        JSONObject bestReal = null;
        int bestRealRank = Integer.MAX_VALUE;
        synchronized (capturedStreams) {
            totalCaptured = capturedStreams.size();
            for (JSONObject item : capturedStreams.values()) {
                String ps = item.optString("probeStatus", "pending");
                if (NativeBrowserPlugin.isStreamVerifiedReal(item) && !NativeBrowserPlugin.isStreamAdOrTinyClip(item)) {
                    realCount++;
                    int r = NativeBrowserPlugin.streamCandidateRank(item);
                    if (bestReal == null || r < bestRealRank) {
                        bestReal = item;
                        bestRealRank = r;
                    }
                } else if (NativeBrowserPlugin.isStreamAdOrTinyClip(item)) {
                    adCount++;
                } else if (NativeBrowserPlugin.isStreamDead(item)) {
                    deadCount++;
                } else if ("pending".equals(ps)) {
                    pendingCount++;
                } else {
                    unknownCount++;
                }
            }
        }
        int selectableCount = realCount + unknownCount + pendingCount;
        adCount = Math.max(adCount, filteredAdUrls.size());
        if (streamBadgeView != null) {
            if (realCount > 0) {
                streamBadgeView.setText("正片" + realCount + (adCount > 0 ? "·广" + adCount : ""));
                streamBadgeView.setVisibility(View.VISIBLE);
            } else if (unknownCount > 0) {
                streamBadgeView.setText("捕流" + unknownCount + (adCount > 0 ? "·广" + adCount : ""));
                streamBadgeView.setVisibility(View.VISIBLE);
            } else if (pendingCount > 0) {
                streamBadgeView.setText("识别" + pendingCount + (adCount > 0 ? "·广" + adCount : ""));
                streamBadgeView.setVisibility(View.VISIBLE);
            } else if (adCount > 0) {
                streamBadgeView.setText("滤广" + adCount);
                streamBadgeView.setVisibility(View.VISIBLE);
            } else if (deadCount > 0) {
                streamBadgeView.setText("失效" + deadCount);
                streamBadgeView.setVisibility(View.VISIBLE);
            }
        }
        if (streamStatusBarView != null) {
            if (realCount > 0) {
                streamStatusBarView.setVisibility(View.VISIBLE);
                String topSpec = buildStreamSpecSummary(bestReal);
                String specPart = topSpec.isEmpty() ? "" : ("（" + topSpec + "）");
                String adPart = adCount > 0 ? (" · 滤广" + adCount) : "";
                String multiTip = selectableCount >= 2 ? " · 点此选流" : " · 点此查看";
                streamStatusBarView.setText("已捕获正片 " + realCount + " 条" + specPart + adPart + multiTip);
                streamStatusBarView.setTextColor(Color.parseColor("#047857"));
                streamStatusBarView.setBackground(roundedBg(Color.parseColor("#ECFDF5"), Color.parseColor("#6EE7B7"), 7));
            } else if (unknownCount > 0) {
                streamStatusBarView.setVisibility(View.VISIBLE);
                String multiTip = unknownCount >= 2 ? "，点此「选流」或直接播放" : "，点此查看直链或播放";
                streamStatusBarView.setText("已捕获视频流 " + unknownCount + " 条" + (adCount > 0 ? "（已滤广告 " + adCount + "）" : "") + multiTip);
                streamStatusBarView.setTextColor(Color.parseColor("#0F766E"));
                streamStatusBarView.setBackground(roundedBg(Color.parseColor("#F0FDFA"), Color.parseColor("#5EEAD4"), 7));
            } else if (pendingCount > 0) {
                streamStatusBarView.setVisibility(View.VISIBLE);
                streamStatusBarView.setText("正在探测分辨率/时长/大小（待确认 " + pendingCount + " 条）· 点此查看");
                streamStatusBarView.setTextColor(Color.parseColor("#0369A1"));
                streamStatusBarView.setBackground(roundedBg(Color.parseColor("#E0F2FE"), Color.parseColor("#7DD3FC"), 7));
            } else if (adCount > 0) {
                streamStatusBarView.setVisibility(View.VISIBLE);
                streamStatusBarView.setText("已自动过滤 " + adCount + " 条广告，请点正片播放（点此可查已滤流）");
                streamStatusBarView.setTextColor(Color.parseColor("#B45309"));
                streamStatusBarView.setBackground(roundedBg(Color.parseColor("#FFFBEB"), Color.parseColor("#FCD34D"), 7));
            } else if (deadCount > 0) {
                streamStatusBarView.setVisibility(View.VISIBLE);
                streamStatusBarView.setText("检测到 " + deadCount + " 条失效流(404/无分片)，点此查看详情或切线");
                streamStatusBarView.setTextColor(Color.parseColor("#B91C1C"));
                streamStatusBarView.setBackground(roundedBg(Color.parseColor("#FEF2F2"), Color.parseColor("#FCA5A5"), 7));
            } else if (enableDirectPlay) {
                streamStatusBarView.setVisibility(View.VISIBLE);
                streamStatusBarView.setText("等待捕获视频流（请点击页面播放器触发播放）");
                streamStatusBarView.setTextColor(Color.parseColor("#475569"));
                streamStatusBarView.setBackground(roundedBg(Color.parseColor("#F1F5F9"), Color.parseColor("#E2E8F0"), 7));
            } else {
                streamStatusBarView.setVisibility(View.GONE);
            }
        }
        boolean showPlayRow = false;
        if (directPlayBtn != null) {
            if (realCount > 0) {
                showPlayRow = true;
                directPlayBtn.setEnabled(true);
                directPlayBtn.setText(selectableCount >= 2 ? "▶ 选择/播放正片（" + selectableCount + "）" : "▶ 立即播放正片");
                directPlayBtn.setTextColor(Color.WHITE);
                directPlayBtn.setBackground(roundedBg(Color.parseColor("#059669"), Color.TRANSPARENT, 8));
            } else if (unknownCount > 0) {
                showPlayRow = true;
                directPlayBtn.setEnabled(true);
                directPlayBtn.setText(selectableCount >= 2 ? "▶ 选择/尝试播放（" + selectableCount + "）" : "▶ 使用已捕流播放");
                directPlayBtn.setTextColor(Color.WHITE);
                directPlayBtn.setBackground(roundedBg(Color.parseColor("#0F766E"), Color.TRANSPARENT, 8));
            } else if (pendingCount > 0) {
                showPlayRow = true;
                directPlayBtn.setEnabled(true);
                directPlayBtn.setText("校验分片中… 点击播放（" + pendingCount + "）");
                directPlayBtn.setTextColor(Color.WHITE);
                directPlayBtn.setBackground(roundedBg(Color.parseColor("#0284C7"), Color.TRANSPARENT, 8));
            } else if (enableDirectPlay) {
                showPlayRow = true;
                directPlayBtn.setEnabled(false);
                directPlayBtn.setText(adCount > 0 ? "已滤广告 · 请继续点击正片播放" : (deadCount > 0 ? "已跳过失效流 · 请等待或切线" : "等待嗅探视频流..."));
                directPlayBtn.setTextColor(Color.parseColor("#64748B"));
                directPlayBtn.setBackground(roundedBg(Color.parseColor("#E2E8F0"), Color.parseColor("#CBD5E1"), 8));
            }
        }
        if (directPlayRow != null) {
            directPlayRow.setVisibility(showPlayRow ? View.VISIBLE : View.GONE);
        }
        if (pickStreamBtn != null) {
            if (showPlayRow && selectableCount >= 1) {
                pickStreamBtn.setVisibility(View.VISIBLE);
                pickStreamBtn.setText("选流(" + selectableCount + ")");
                pickStreamBtn.setTextColor(Color.parseColor("#047857"));
                pickStreamBtn.setBackground(roundedBg(Color.parseColor("#ECFDF5"), Color.parseColor("#6EE7B7"), 8));
            } else if (showPlayRow && totalCaptured > 0) {
                pickStreamBtn.setVisibility(View.VISIBLE);
                pickStreamBtn.setText("看流(" + totalCaptured + ")");
                pickStreamBtn.setTextColor(Color.parseColor("#B45309"));
                pickStreamBtn.setBackground(roundedBg(Color.parseColor("#FFFBEB"), Color.parseColor("#FCD34D"), 8));
            } else {
                pickStreamBtn.setVisibility(View.GONE);
            }
        }
        // Dynamically harmonize bottom extract button so primary emerald Play button is unmistakable
        if (extractBtnRef != null && !verifyOnly) {
            if (showPlayRow && (realCount > 0 || unknownCount > 0 || pendingCount > 0)) {
                extractBtnRef.setText("提取当前页");
                extractBtnRef.setTextColor(Color.parseColor("#1D4ED8"));
                extractBtnRef.setBackground(roundedBg(Color.parseColor("#EFF6FF"), Color.parseColor("#BFDBFE"), 8));
            } else if (!enableDirectPlay) {
                extractBtnRef.setText("一键提取当前页");
                extractBtnRef.setTextColor(Color.WHITE);
                extractBtnRef.setBackground(roundedBg(Color.parseColor("#2563EB"), Color.TRANSPARENT, 8));
            }
        }
        if (verifyDoneBtn != null && !autoCloseStreamScheduled) {
            if (realCount > 0) {
                verifyDoneBtn.setText(selectableCount >= 2 ? "已捕正片 " + realCount + " · 选择/返回播放" : "已捕正片 " + realCount + " · 返回播放");
                verifyDoneBtn.setBackground(roundedBg(Color.parseColor("#047857"), Color.TRANSPARENT, 8));
            } else if (unknownCount > 0) {
                verifyDoneBtn.setText("已捕流 " + unknownCount + " · 返回播放");
                verifyDoneBtn.setBackground(roundedBg(Color.parseColor("#0F766E"), Color.TRANSPARENT, 8));
            } else if (adCount > 0 && pendingCount == 0) {
                verifyDoneBtn.setText("已滤广告 " + adCount + " · 请点正片");
                verifyDoneBtn.setBackground(roundedBg(Color.parseColor("#475569"), Color.TRANSPARENT, 8));
            } else if (pendingCount > 0) {
                verifyDoneBtn.setText("正在校验视频分片...");
                verifyDoneBtn.setBackground(roundedBg(Color.parseColor("#0369A1"), Color.TRANSPARENT, 8));
            }
        }
    }

    private boolean hasAnyCapturedStream() {
        synchronized (capturedStreams) {
            return !capturedStreams.isEmpty();
        }
    }

    private boolean hasVerifiedRealStreamCaptured() {
        synchronized (capturedStreams) {
            for (JSONObject item : capturedStreams.values()) {
                if (NativeBrowserPlugin.isStreamVerifiedReal(item)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean hasFullMediaStreamCaptured() {
        synchronized (capturedStreams) {
            for (JSONObject item : capturedStreams.values()) {
                if (NativeBrowserPlugin.isStreamAdOrTinyClip(item)) continue;
                String ps = item.optString("probeStatus", "pending");
                if ("pending".equals(ps) || "short_clip".equals(ps)) continue;
                String t = item.optString("streamType", "");
                if ("hls".equalsIgnoreCase(t)
                        || "dash".equalsIgnoreCase(t)
                        || "mp4".equalsIgnoreCase(t)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean hasNonAdHlsOrDashUnknown() {
        synchronized (capturedStreams) {
            for (JSONObject item : capturedStreams.values()) {
                if (NativeBrowserPlugin.isStreamAdOrTinyClip(item)) continue;
                String ps = item.optString("probeStatus", "pending");
                if (!"unknown".equals(ps)) continue;
                String t = item.optString("streamType", "");
                if ("hls".equalsIgnoreCase(t) || "dash".equalsIgnoreCase(t)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean maybeScheduleAutoCloseOnStream() {
        if (!autoCloseOnStream || autoCloseFinished) {
            return false;
        }
        if (!challengeCleared && sawChallengeOnCurrentPage) {
            return false;
        }
        boolean hasVerifiedReal = hasVerifiedRealStreamCaptured();
        boolean hasFallbackNonAd = !hasVerifiedReal && hasFullMediaStreamCaptured();
        if (!hasVerifiedReal && !hasFallbackNonAd) {
            return false;
        }
        // If we were waiting on a slow fallback timer and a real large/long feature stream just arrived,
        // upgrade immediately to the snappy 1.1s exit!
        if (autoCloseStreamScheduled && !(autoCloseIsFallbackMode && hasVerifiedReal)) {
            return false;
        }
        if (autoCloseStreamRunnable != null) {
            challengeHandler.removeCallbacks(autoCloseStreamRunnable);
            autoCloseStreamRunnable = null;
        }
        if (!gestureSavedForCurrentCapture && (hasVerifiedReal || hasFallbackNonAd)) {
            maybePersistLearnedTapHint();
        }
        autoCloseStreamScheduled = true;
        autoCloseIsFallbackMode = !hasVerifiedReal;
        int adFiltered = filteredAdUrls.size();
        int nonAdCount = getSortedCandidateStreams(true).size();
        long learnedRealWait = NativeBrowserPlugin.getRecommendedSettleWaitMs(
                InAppBrowserActivity.this,
                currentPageUrlCached,
                nonAdCount,
                adFiltered
        );
        long delayMs = hasVerifiedReal
                ? learnedRealWait
                : (hasNonAdHlsOrDashUnknown()
                    ? (adFiltered >= 2 ? 10500L : (adFiltered > 0 ? 8500L : 6200L))
                    : (adFiltered >= 2 ? 13000L : (adFiltered > 0 ? 10500L : 8500L)));
        if (verifyDoneBtn != null) {
            verifyDoneBtn.setText(hasVerifiedReal
                    ? "已验证正片 · 等待稳定 " + (Math.round(learnedRealWait / 100f) / 10f) + "s 后返回…"
                    : (adFiltered >= 1
                        ? "已滤 " + adFiltered + " 条广告 · 等待正片确认(点此立即使用)"
                        : "已捕获待核验流 · 等待确认正片(点此立即使用)"));
            verifyDoneBtn.setBackground(roundedBg(
                    Color.parseColor(hasVerifiedReal ? "#047857" : "#0F766E"),
                    Color.TRANSPARENT,
                    8
            ));
        }
        if (hasVerifiedReal) {
            if (!showedGestureSaveToast) {
                if (gestureSavedForCurrentCapture) showedGestureSaveToast = true;
                Toast.makeText(
                        InAppBrowserActivity.this,
                        gestureSavedForCurrentCapture
                                ? "已验证正片流并记住播放位置，即将返回播放"
                                : "已验证正片流，即将自动返回播放",
                        Toast.LENGTH_SHORT
                ).show();
            }
        } else if (hasFallbackNonAd && gestureSavedForCurrentCapture && !showedGestureSaveToast) {
            showedGestureSaveToast = true;
            Toast.makeText(
                    InAppBrowserActivity.this,
                    "已记住播放位置并捕获视频流，即将返回播放",
                    Toast.LENGTH_SHORT
            ).show();
        }
        autoCloseStreamRunnable = new Runnable() {
            @Override
            public void run() {
                finishWithVerifiedSession();
            }
        };
        challengeHandler.postDelayed(autoCloseStreamRunnable, delayMs);
        return true;
    }

    private void captureTapHintAsync(final String pageUrl, final double nx, final double ny, final long tapAtMs) {
        if (webView == null) return;
        final int tapEpoch = gestureClearEpoch;
        try {
            JSONObject fallback = new JSONObject();
            fallback.put("kind", "viewport");
            fallback.put("nx", nx);
            fallback.put("ny", ny);
            pendingTapHint = fallback;
            pendingTapAtMs = tapAtMs;
            pendingTapPageUrl = pageUrl;
        } catch (Exception ignored) {
            return;
        }
        final String js = "(function(){"
                + "try{"
                + "var vv=window.visualViewport;"
                + "var vw=Math.max(1,(vv&&vv.width)||window.innerWidth||document.documentElement.clientWidth||360);"
                + "var vh=Math.max(1,(vv&&vv.height)||window.innerHeight||document.documentElement.clientHeight||640);"
                + "var ox=(vv&&typeof vv.offsetLeft==='number')?vv.offsetLeft:0;"
                + "var oy=(vv&&typeof vv.offsetTop==='number')?vv.offsetTop:0;"
                + "var cx=ox+" + nx + "*vw,cy=oy+" + ny + "*vh;"
                + "var sx=window.scrollX||window.pageXOffset||(document.documentElement&&document.documentElement.scrollLeft)||0;"
                + "var sy=window.scrollY||window.pageYOffset||(document.documentElement&&document.documentElement.scrollTop)||0;"
                + "var docW=Math.max(vw,(document.documentElement&&document.documentElement.scrollWidth)||0,(document.body&&document.body.scrollWidth)||0);"
                + "var docH=Math.max(vh,(document.documentElement&&document.documentElement.scrollHeight)||0,(document.body&&document.body.scrollHeight)||0);"
                + "var docX=Math.round((sx+cx)*10)/10;"
                + "var docY=Math.round((sy+cy)*10)/10;"
                + "var el=document.elementFromPoint(cx,cy);"
                + "var getCls=function(n){if(!n)return '';if(typeof n.className==='string')return n.className;if(n.className&&typeof n.className.baseVal==='string')return n.className.baseVal;return '';};"
                + "var isBadId=function(id){return !id||id.length>40||/\\d{5,}|^[0-9]|[^a-zA-Z0-9_-]/.test(id);};"
                + "var buildUniqueSel=function(node){"
                + "  if(!node||node.nodeType!==1)return '';"
                + "  var t=(node.tagName||'').toLowerCase();"
                + "  if(!t||t==='html'||t==='body')return '';"
                + "  var s='';"
                + "  if(!isBadId(node.id)){s='#'+node.id;}"
                + "  else if(node.getAttribute&&node.getAttribute('data-plyr')){s='[data-plyr=\"'+node.getAttribute('data-plyr')+'\"]';}"
                + "  else{"
                + "    var rc=getCls(node).trim();"
                + "    if(rc){var parts=rc.split(/\\s+/).filter(function(c){return c&&c.length<32&&!/^[0-9]/.test(c)&&!/[^a-zA-Z0-9_-]/.test(c)&&!/\\d{5,}/.test(c);}).slice(0,2);if(parts.length>0)s=t+'.'+parts.join('.');}"
                + "  }"
                + "  if(!s)return '';"
                + "  try{if(document.querySelectorAll(s).length===1&&document.querySelector(s)===node)return s;}catch(e){}"
                + "  return '';"
                + "};"
                + "var buildPathSel=function(node){"
                + "  if(!node||node.nodeType!==1)return '';"
                + "  var segs=[];var c=node;"
                + "  for(var k=0;k<7&&c&&c.nodeType===1;k++){"
                + "    var t=(c.tagName||'').toLowerCase();"
                + "    if(!t||t==='html')break;"
                + "    if(!isBadId(c.id)){segs.unshift('#'+c.id);break;}"
                + "    if(t==='body'){segs.unshift('body');break;}"
                + "    var idx=1,sib=c.previousElementSibling;"
                + "    while(sib){if((sib.tagName||'').toLowerCase()===t)idx++;sib=sib.previousElementSibling;}"
                + "    segs.unshift(t+':nth-of-type('+idx+')');"
                + "    c=c.parentElement;"
                + "  }"
                + "  if(segs.length===0)return '';"
                + "  var path=segs.join('>');"
                + "  try{if(document.querySelector(path)===node)return path;}catch(e){}"
                + "  return '';"
                + "};"
                + "if(!el)return JSON.stringify({kind:'doc',docX:docX,docY:docY,docW:docW,docH:docH,nx:" + nx + ",ny:" + ny + "});"
                + "var cur=el;"
                + "for(var d=0;d<8&&cur;d++){"
                + "  if(cur.tagName==='IFRAME'){"
                + "    var ir=cur.getBoundingClientRect();"
                + "    if(ir.width>=120&&ir.height>=80){"
                + "      var vis=[];var all=document.querySelectorAll('iframe');"
                + "      for(var i=0;i<all.length;i++){var ar=all[i].getBoundingClientRect();if(ar.width>=120&&ar.height>=80)vis.push(all[i]);}"
                + "      var idx=vis.indexOf(cur);var host='';"
                + "      try{var s=cur.getAttribute('src')||cur.getAttribute('data-src')||'';if(s)host=new URL(s,location.href).host.toLowerCase();}catch(e){}"
                + "      var rx=Math.max(0.05,Math.min(0.95,(cx-ir.left)/ir.width));"
                + "      var ry=Math.max(0.05,Math.min(0.95,(cy-ir.top)/ir.height));"
                + "      var isel=buildUniqueSel(cur);var ipath=buildPathSel(cur);"
                + "      return JSON.stringify({kind:'iframe',iframeIdx:idx,srcHost:host,selector:isel,pathSelector:ipath,relX:rx,relY:ry,docX:docX,docY:docY,docW:docW,docH:docH,nx:" + nx + ",ny:" + ny + "});"
                + "    }"
                + "  }"
                + "  cur=cur.parentElement;"
                + "}"
                + "var tag=(el.tagName||'').toLowerCase();"
                + "if(tag==='input'||tag==='textarea'||tag==='select'||tag==='option')return JSON.stringify({skipNoise:true});"
                + "var anc=el;var inChromeNav=false;var looksPlayCtrl=false;"
                + "for(var nd=0;nd<7&&anc;nd++){"
                + "  var nt=(anc.tagName||'').toLowerCase();"
                + "  var nc=getCls(anc);"
                + "  var ni=anc.id||'';"
                + "  if(/play|video|player|dplayer|artplayer|plyr|vjs|jw|macplayer|start/i.test(nc+' '+ni)){looksPlayCtrl=true;}"
                + "  if(nt==='header'||nt==='nav'||nt==='footer'){inChromeNav=true;}"
                + "  anc=anc.parentElement;"
                + "}"
                + "if(inChromeNav&&!looksPlayCtrl)return JSON.stringify({skipNoise:true});"
                + "var bestPlay=null,bestAny=null;var walk=el;"
                + "for(var w=0;w<7&&walk;w++){"
                + "  var wt=(walk.tagName||'').toLowerCase();"
                + "  if(!wt||wt==='html'||wt==='body')break;"
                + "  var wr=walk.getBoundingClientRect();"
                + "  if(wr.width>=16&&wr.height>=16){"
                + "    var wc=getCls(walk),wi=walk.id||'';"
                + "    var isSvg=(wt==='svg'||wt==='path'||wt==='circle'||wt==='polygon'||wt==='rect'||wt==='g');"
                + "    var isInter=wt==='button'||wt==='a'||wt==='video'||(walk.getAttribute&&(walk.getAttribute('role')==='button'||walk.getAttribute('onclick')||walk.getAttribute('data-plyr')))||/play|player|start|dplayer|art-|plyr|vjs-|jw-|macplayer/i.test(wc+' '+wi);"
                + "    var uSel=buildUniqueSel(walk);"
                + "    var pSel=isSvg?'':buildPathSel(walk);"
                + "    if(uSel||pSel){"
                + "      if(!bestAny)bestAny={el:walk,uSel:uSel,pSel:pSel,rect:wr};"
                + "      if(isInter&&!bestPlay){bestPlay={el:walk,uSel:uSel,pSel:pSel,rect:wr};break;}"
                + "    }"
                + "  }"
                + "  walk=walk.parentElement;"
                + "}"
                + "var chosen=bestPlay||bestAny;"
                + "if(chosen){"
                + "  var cr=chosen.rect;"
                + "  var erx=Math.max(0.05,Math.min(0.95,(cx-cr.left)/cr.width));"
                + "  var ery=Math.max(0.05,Math.min(0.95,(cy-cr.top)/cr.height));"
                + "  return JSON.stringify({kind:'selector',selector:chosen.uSel||chosen.pSel,pathSelector:chosen.pSel||'',relX:erx,relY:ery,docX:docX,docY:docY,docW:docW,docH:docH,nx:" + nx + ",ny:" + ny + "});"
                + "}"
                + "return JSON.stringify({kind:'doc',docX:docX,docY:docY,docW:docW,docH:docH,nx:" + nx + ",ny:" + ny + "});"
                + "}catch(e){return null;}"
                + "})()";
        webView.evaluateJavascript(js, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                try {
                    if (tapEpoch != gestureClearEpoch || pendingTapAtMs != tapAtMs || value == null || "null".equals(value)) return;
                    Object parsed = new JSONTokener(value).nextValue();
                    String jsonStr = parsed instanceof String ? (String) parsed : value;
                    if (jsonStr == null || jsonStr.isEmpty() || "null".equals(jsonStr)) return;
                    JSONObject obj = new JSONObject(jsonStr);
                    if (obj.optBoolean("skipNoise", false)) {
                        pendingTapHint = null;
                        pendingTapAtMs = 0L;
                        pendingTapPageUrl = "";
                        updateClearGestureButton();
                        showTapFeedbackChip(
                                "已忽略导航/输入框误触，请点击正片播放按钮",
                                "#E678350F",
                                "#FBBF24",
                                2400L
                        );
                        return;
                    }
                    String prevKind = pendingTapHint != null ? pendingTapHint.optString("kind", "") : "";
                    pendingTapHint = obj;
                    synchronized (pendingTapSequence) {
                        boolean dup = false;
                        double nx0 = obj.optDouble("nx", 0.5);
                        double ny0 = obj.optDouble("ny", 0.5);
                        if (!pendingTapSequence.isEmpty()) {
                            JSONObject last = pendingTapSequence.get(pendingTapSequence.size() - 1);
                            double dx = Math.abs(last.optDouble("nx", -1.0) - nx0);
                            double dy = Math.abs(last.optDouble("ny", -1.0) - ny0);
                            if (dx < 0.03 && dy < 0.03) {
                                pendingTapSequence.set(pendingTapSequence.size() - 1, obj);
                                dup = true;
                            }
                        }
                        if (!dup) {
                            if (pendingTapSequence.size() >= 4) pendingTapSequence.remove(0);
                            pendingTapSequence.add(obj);
                        }
                    }
                    if (hasFullMediaStreamCaptured() && (!gestureSavedForCurrentCapture || "viewport".equals(prevKind))) {
                        if ("viewport".equals(prevKind)) {
                            gestureSavedForCurrentCapture = false;
                        }
                        maybePersistLearnedTapHint();
                    } else if (!gestureSavedForCurrentCapture) {
                        showTapFeedbackChip(
                                "已锁定目标：" + formatGestureHintLabel(obj) + "（等待捕获正片）",
                                "#E61E3A8A",
                                "#60A5FA",
                                2800L
                        );
                    }
                } catch (Exception ignored) {
                    // keep viewport fallback
                }
            }
        });
    }

    private void updateClearGestureButton() {
        if (clearGestureBtn == null) return;
        String current = (webView != null && webView.getUrl() != null && !webView.getUrl().isEmpty())
                ? webView.getUrl()
                : initialUrl;
        boolean hasSaved = NativeBrowserPlugin.loadPlayerGestureHint(InAppBrowserActivity.this, current) != null
                || (initialUrl != null && !initialUrl.isEmpty()
                    && NativeBrowserPlugin.loadPlayerGestureHint(InAppBrowserActivity.this, initialUrl) != null);
        boolean hasPending = pendingTapHint != null;
        if (hasSaved) {
            clearGestureBtn.setText("清手势·已记");
            clearGestureBtn.setTextColor(Color.parseColor("#BE123C"));
            clearGestureBtn.setBackground(roundedBg(Color.parseColor("#FFF1F2"), Color.parseColor("#FECDD3"), 6));
        } else if (hasPending) {
            clearGestureBtn.setText("清手势·待存");
            clearGestureBtn.setTextColor(Color.parseColor("#0369A1"));
            clearGestureBtn.setBackground(roundedBg(Color.parseColor("#F0F9FF"), Color.parseColor("#BAE6FD"), 6));
        } else {
            clearGestureBtn.setText("清手势");
            clearGestureBtn.setTextColor(Color.parseColor("#64748B"));
            clearGestureBtn.setBackground(roundedBg(Color.parseColor("#F8FAFC"), Color.parseColor("#CBD5E1"), 6));
        }
    }

    private String formatGestureHintLabel(JSONObject hint) {
        if (hint == null) return "未知位置";
        String kind = hint.optString("kind", "viewport");
        int px = (int) Math.round(hint.optDouble("nx", 0.5) * 100.0);
        int py = (int) Math.round(hint.optDouble("ny", 0.5) * 100.0);
        if ("iframe".equals(kind)) {
            String srcHost = hint.optString("srcHost", "").trim();
            return "内嵌播放器" + (srcHost.isEmpty() ? "" : "(" + srcHost + ")");
        }
        if ("selector".equals(kind)) {
            String sel = hint.optString("selector", "").trim();
            if (sel.isEmpty()) sel = hint.optString("pathSelector", "").trim();
            if (sel.length() > 26) sel = sel.substring(0, 26) + "…";
            return "页面元素" + (sel.isEmpty() ? "" : "(" + sel + ")");
        }
        if ("doc".equals(kind)) {
            double docY = hint.optDouble("docY", -1.0);
            if (docY > 0.0) {
                return "文档位置(Y:" + Math.round(docY) + "px)";
            }
            return "文档位置 " + px + "%," + py + "%";
        }
        return "视口坐标 " + px + "%," + py + "%";
    }

    private void showTapRippleAt(final float x, final float y) {
        if (tapRippleView == null || isFinishing()) return;
        final float half = dp(22);
        tapRippleView.animate().cancel();
        tapRippleView.setX(x - half);
        tapRippleView.setY(y - half);
        tapRippleView.setScaleX(0.45f);
        tapRippleView.setScaleY(0.45f);
        tapRippleView.setAlpha(0.95f);
        tapRippleView.setVisibility(View.VISIBLE);
        tapRippleView.animate()
                .scaleX(1.65f)
                .scaleY(1.65f)
                .alpha(0f)
                .setDuration(550L)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (tapRippleView != null) {
                            tapRippleView.setVisibility(View.GONE);
                        }
                    }
                })
                .start();
    }

    private void showTapFeedbackChip(final String text, final String bgHex, final String borderHex, final long durationMs) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (tapHintChip == null || isFinishing() || autoCloseFinished) return;
                if (tapHintHideRunnable != null) {
                    challengeHandler.removeCallbacks(tapHintHideRunnable);
                    tapHintHideRunnable = null;
                }
                tapHintChip.setText(text);
                tapHintChip.setBackground(roundedBg(Color.parseColor(bgHex), Color.parseColor(borderHex), 16));
                tapHintChip.animate().cancel();
                tapHintChip.setAlpha(1f);
                tapHintChip.setVisibility(View.VISIBLE);
                tapHintHideRunnable = new Runnable() {
                    @Override
                    public void run() {
                        if (tapHintChip != null) {
                            tapHintChip.animate()
                                    .alpha(0f)
                                    .setDuration(240L)
                                    .withEndAction(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (tapHintChip != null) {
                                                tapHintChip.setVisibility(View.GONE);
                                            }
                                        }
                                    })
                                    .start();
                        }
                    }
                };
                challengeHandler.postDelayed(tapHintHideRunnable, Math.max(800L, durationMs));
            }
        });
    }

    private void hideTapFeedbackChip() {
        if (tapHintHideRunnable != null) {
            challengeHandler.removeCallbacks(tapHintHideRunnable);
            tapHintHideRunnable = null;
        }
        if (tapHintChip != null) {
            tapHintChip.animate().cancel();
            tapHintChip.setVisibility(View.GONE);
        }
    }

    private void maybePersistLearnedTapHint() {
        JSONObject hint = pendingTapHint;
        long tapAt = pendingTapAtMs;
        String tapUrl = pendingTapPageUrl;
        if (hint == null || gestureSavedForCurrentCapture || tapAt <= 0L) return;
        long now = System.currentTimeMillis();
        if ((now - tapAt) > 8000L) return;
        if (lastBlockedPopupAtMs >= tapAt && (lastBlockedPopupAtMs - tapAt) <= 900L) {
            // This tap triggered an ad popup instead of the actual player
            pendingTapHint = null;
            pendingTapAtMs = 0L;
            pendingTapPageUrl = "";
            updateClearGestureButton();
            return;
        }
        String currentUrl = (webView != null && webView.getUrl() != null) ? webView.getUrl() : initialUrl;
        if (!isSameRootDomain(tapUrl, currentUrl)) return;
        try {
            JSONArray stepsArr = new JSONArray();
            synchronized (pendingTapSequence) {
                for (JSONObject st : pendingTapSequence) {
                    if (st != null) stepsArr.put(st);
                }
            }
            if (stepsArr.length() > 1) {
                hint.put("steps", stepsArr);
            }
        } catch (Exception ignored) {
        }
        NativeBrowserPlugin.savePlayerGestureHint(InAppBrowserActivity.this, tapUrl, hint);
        gestureSavedForCurrentCapture = true;
        updateClearGestureButton();
        String label = formatGestureHintLabel(hint);
        int stepCount = hint.optJSONArray("steps") != null ? hint.optJSONArray("steps").length() : 1;
        String stepSuffix = stepCount > 1 ? "（共 " + stepCount + " 步连点）" : "";
        showTapFeedbackChip(
                "已记住手势：" + label + stepSuffix + "，下次自动静默回放",
                "#E6064E3B",
                "#34D399",
                3600L
        );
        if (!showedGestureSaveToast && !autoCloseStreamScheduled) {
            showedGestureSaveToast = true;
            Toast.makeText(
                    InAppBrowserActivity.this,
                    "已记住播放点击位置：" + label,
                    Toast.LENGTH_SHORT
            ).show();
        }
    }

    private void finishWithVerifiedSession() {
        finishWithAction("verify_done", "");
    }

    private void finishWithPlayStream(String preferredStreamUrl) {
        finishWithAction("play_stream", preferredStreamUrl != null ? preferredStreamUrl : "");
    }

    private void finishWithAction(String resultAction) {
        finishWithAction(resultAction, "");
    }

    private void finishWithAction(String resultAction, String preferredStreamUrl) {
        if (autoCloseFinished || isFinishing()) return;
        autoCloseFinished = true;
        cancelAllPendingRunnables();
        if (!gestureSavedForCurrentCapture && hasFullMediaStreamCaptured()) {
            maybePersistLearnedTapHint();
        }
        String currentUrl = (webView != null && webView.getUrl() != null) ? webView.getUrl() : initialUrl;
        String currentTitle = (webView != null && webView.getTitle() != null) ? webView.getTitle() : "";
        String currentUa = (webView != null) ? sanitizeHeaderValue(webView.getSettings().getUserAgentString()) : "";
        try {
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {
            // ignore cookie flush error
        }
        String cookies = readCookiesForUrl(currentUrl);
        if (cookies != null && !cookies.trim().isEmpty()) {
            try {
                NativeStore.INSTANCE.saveEphemeralHostSession(currentUrl, cookies, null, currentUa);
            } catch (Throwable ignored) {
                // ignore ephemeral session cache failures
            }
        }
        List<JSONObject> sortedAll = getSortedCandidateStreams(true);
        boolean hadDead = false;
        boolean hadReachable = false;
        synchronized (capturedStreams) {
            for (JSONObject item : capturedStreams.values()) {
                if (NativeBrowserPlugin.isStreamDead(item)) hadDead = true;
                if (NativeBrowserPlugin.isStreamVerifiedReal(item) && item.optBoolean("segmentReachable", false)) {
                    hadReachable = true;
                }
            }
        }
        if (!sortedAll.isEmpty() || hadDead) {
            NativeBrowserPlugin.recordSniffTemplateObservation(
                    InAppBrowserActivity.this,
                    currentUrl,
                    sortedAll.size(),
                    filteredAdUrls.size(),
                    hadDead,
                    hadReachable
            );
        }
        String streamsJson = serializeCapturedStreams(preferredStreamUrl);
        Intent result = new Intent();
        result.putExtra(RESULT_URL, currentUrl);
        result.putExtra(RESULT_TITLE, currentTitle);
        result.putExtra(RESULT_ACTION, resultAction);
        result.putExtra(RESULT_COOKIES, cookies);
        result.putExtra(RESULT_USER_AGENT, currentUa);
        result.putExtra(RESULT_STREAMS_JSON, streamsJson);
        setResult(RESULT_OK, result);
        finish();
    }

    private void cancelAllPendingRunnables() {
        if (challengePollRunnable != null) {
            challengeHandler.removeCallbacks(challengePollRunnable);
            challengePollRunnable = null;
        }
        cancelChallengeShieldTimers();
        if (autoCloseStreamRunnable != null) {
            challengeHandler.removeCallbacks(autoCloseStreamRunnable);
            autoCloseStreamRunnable = null;
        }
        hideTapFeedbackChip();
    }

    private String readCookiesForUrl(String url) {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.flush();
            String direct = sanitizeHeaderValue(cm.getCookie(url));
            String byOrigin = "";
            String byRoot = "";
            Uri parsed = Uri.parse(url);
            if (parsed.getScheme() != null && parsed.getHost() != null) {
                String scheme = parsed.getScheme();
                String host = parsed.getHost().toLowerCase(Locale.ROOT);
                String origin = scheme + "://" + host + "/";
                byOrigin = sanitizeHeaderValue(cm.getCookie(origin));
                String[] parts = host.split("\\.");
                if (parts.length >= 3) {
                    String rootDomain = parts[parts.length - 2] + "." + parts[parts.length - 1];
                    byRoot = sanitizeHeaderValue(cm.getCookie(scheme + "://" + rootDomain + "/"));
                }
            }
            return NativeBrowserPlugin.mergeCookies(NativeBrowserPlugin.mergeCookies(byRoot, byOrigin), direct);
        } catch (Exception ignored) {
            // ignore cookie lookup failures
        }
        return "";
    }

    private void persistCurrentHostCookiesAndUa() {
        try {
            String curUrl = (webView != null && webView.getUrl() != null && !webView.getUrl().isEmpty())
                    ? webView.getUrl()
                    : initialUrl;
            if (curUrl == null || curUrl.trim().isEmpty()) return;
            String ua = (webView != null && webView.getSettings() != null)
                    ? sanitizeHeaderValue(webView.getSettings().getUserAgentString())
                    : MOBILE_UA;
            String cookies = readCookiesForUrl(curUrl);
            if (cookies != null && !cookies.trim().isEmpty()) {
                NativeStore.INSTANCE.saveEphemeralHostSession(curUrl, cookies, null, ua);
            }
        } catch (Throwable ignored) {
            // ignore session cache errors
        }
    }

    private List<JSONObject> getSortedCandidateStreams(boolean excludeAds) {
        List<JSONObject> all = new ArrayList<>();
        synchronized (capturedStreams) {
            for (JSONObject raw : capturedStreams.values()) {
                if (raw == null) continue;
                try {
                    all.add(new JSONObject(raw.toString()));
                } catch (Exception ignored) {
                    all.add(raw);
                }
            }
        }
        boolean hasVerifiedReal = false;
        for (JSONObject item : all) {
            if (NativeBrowserPlugin.isStreamVerifiedReal(item)
                    && !NativeBrowserPlugin.isStreamAdOrTinyClip(item)
                    && !NativeBrowserPlugin.isStreamDead(item)) {
                hasVerifiedReal = true;
                break;
            }
        }
        List<JSONObject> filtered = new ArrayList<>();
        if (excludeAds) {
            for (JSONObject item : all) {
                String u = item.optString("url", "");
                boolean isVerified = NativeBrowserPlugin.isStreamVerifiedReal(item)
                        && !NativeBrowserPlugin.isStreamAdOrTinyClip(item)
                        && !NativeBrowserPlugin.isStreamDead(item);
                if (!isVerified) {
                    if (NativeBrowserPlugin.isStreamAdOrTinyClip(item)) continue;
                    if (NativeBrowserPlugin.isStreamDead(item)) continue;
                    if (NativeStore.INSTANCE.isLikelyAdOrPreviewStreamUrl(u)) continue;
                    if (hasVerifiedReal) {
                        String ps = item.optString("probeStatus", "");
                        if ("short_clip".equals(ps)) continue;
                        String st = item.optString("streamType", "").toLowerCase(Locale.ROOT);
                        long bytes = item.optLong("contentLengthBytes", 0L);
                        double dur = item.optDouble("durationSec", 0.0);
                        boolean isHlsOrDash = "hls".equals(st) || "dash".equals(st)
                                || NativeStore.INSTANCE.isHlsStreamUrl(u) || u.toLowerCase(Locale.ROOT).contains(".mpd");
                        if (!isHlsOrDash && bytes > 0L && bytes < NativeBrowserPlugin.getRealFeatureMp4MinBytes()) {
                            continue;
                        }
                        if (dur > 0.0 && dur < NativeBrowserPlugin.getRealFeatureDurationSec()) {
                            continue;
                        }
                    }
                }
                filtered.add(item);
            }
            if (filtered.isEmpty()) {
                for (JSONObject item : all) {
                    String u = item.optString("url", "");
                    boolean isVerified = NativeBrowserPlugin.isStreamVerifiedReal(item)
                            && !NativeBrowserPlugin.isStreamAdOrTinyClip(item)
                            && !NativeBrowserPlugin.isStreamDead(item);
                    if (isVerified || (!NativeBrowserPlugin.isStreamAdOrTinyClip(item)
                            && !NativeBrowserPlugin.isStreamDead(item)
                            && !NativeStore.INSTANCE.isLikelyAdOrPreviewStreamUrl(u))) {
                        filtered.add(item);
                    }
                }
            }
        }
        List<JSONObject> list = excludeAds ? filtered : all;
        // Reverse so later main-feature streams precede early pre-roll clips
        Collections.reverse(list);
        Collections.sort(list, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                int rc = Integer.compare(
                        NativeBrowserPlugin.streamCandidateRank(a),
                        NativeBrowserPlugin.streamCandidateRank(b)
                );
                if (rc != 0) return rc;
                long sb = b.optLong("contentLengthBytes", 0L) - a.optLong("contentLengthBytes", 0L);
                if (Math.abs(sb) > 524288L) return sb > 0 ? 1 : -1;
                double dd = b.optDouble("durationSec", 0.0) - a.optDouble("durationSec", 0.0);
                if (Math.abs(dd) > 20.0) return dd > 0 ? 1 : -1;
                long ct = b.optLong("_capturedAtMs", 0L) - a.optLong("_capturedAtMs", 0L);
                return Long.compare(ct, 0L);
            }
        });
        return list;
    }

    private void showStreamPickerDialog(final boolean showAllCaptured) {
        if (isFinishing() || autoCloseFinished) return;
        final List<JSONObject> selectable = getSortedCandidateStreams(true);
        final List<JSONObject> allCaptured = getSortedCandidateStreams(false);
        if (allCaptured.isEmpty()) {
            Toast.makeText(InAppBrowserActivity.this, "暂未捕获到任何视频流，请先点击页面播放按钮", Toast.LENGTH_SHORT).show();
            return;
        }
        final boolean effectiveShowAll = showAllCaptured || selectable.isEmpty();
        final List<JSONObject> candidates = effectiveShowAll ? allCaptured : selectable;
        final int filteredExtras = Math.max(0, allCaptured.size() - selectable.size());

        BaseAdapter adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return candidates.size();
            }

            @Override
            public Object getItem(int position) {
                return candidates.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                JSONObject item = candidates.get(position);
                String u = item.optString("url", "");
                String rawType = item.optString("streamType", "unknown").trim();
                String type = ("unknown".equalsIgnoreCase(rawType) || rawType.isEmpty())
                        ? "直链"
                        : rawType.toUpperCase(Locale.ROOT);
                String errHint = item.optString("errorHint", "").trim();
                boolean isVerified = NativeBrowserPlugin.isStreamVerifiedReal(item)
                        && !NativeBrowserPlugin.isStreamAdOrTinyClip(item)
                        && !NativeBrowserPlugin.isStreamDead(item);
                boolean isAd = !isVerified && (NativeBrowserPlugin.isStreamAdOrTinyClip(item)
                        || NativeStore.INSTANCE.isLikelyAdOrPreviewStreamUrl(u));
                boolean isDead = NativeBrowserPlugin.isStreamDead(item);
                boolean isPending = "pending".equals(item.optString("probeStatus", ""));
                int score = item.optInt("reliabilityScore", 0);
                int dims = item.optInt("probeDimensions", 0);
                String resTag = NativeBrowserPlugin.formatResolutionTag(item);
                String durTag = formatDurationBrief(item.optDouble("durationSec", 0.0));
                String sizeTag = formatBytesBrief(item.optLong("contentLengthBytes", 0L), item.optBoolean("isEstimatedSize", false));
                long bitrate = item.optLong("bitrateBps", 0L);

                LinearLayout row = new LinearLayout(InAppBrowserActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(16), dp(11), dp(16), dp(11));
                row.setBackgroundColor(position == 0 && isVerified ? Color.parseColor("#F0FDF4") : Color.WHITE);

                // Line 1: status badge + resolution + duration + file size + format
                LinearLayout topRow = new LinearLayout(InAppBrowserActivity.this);
                topRow.setOrientation(LinearLayout.HORIZONTAL);
                topRow.setGravity(Gravity.CENTER_VERTICAL);

                TextView statusBadge = new TextView(InAppBrowserActivity.this);
                statusBadge.setTextSize(11.5f);
                statusBadge.setTypeface(null, Typeface.BOLD);
                statusBadge.setPadding(dp(6), dp(2), dp(6), dp(2));
                if (isVerified) {
                    String prefix = (position == 0) ? "★ 优选正片" : "✓ 正片";
                    statusBadge.setText(score > 0 ? (prefix + " " + score + "%") : prefix);
                    statusBadge.setTextColor(Color.parseColor("#047857"));
                    statusBadge.setBackground(roundedBg(Color.parseColor("#D1FAE5"), Color.parseColor("#6EE7B7"), 5));
                } else if (isDead) {
                    statusBadge.setText(errHint.isEmpty() ? "✗ 已失效" : ("✗ " + errHint));
                    statusBadge.setTextColor(Color.parseColor("#B91C1C"));
                    statusBadge.setBackground(roundedBg(Color.parseColor("#FEE2E2"), Color.parseColor("#FCA5A5"), 5));
                } else if (isAd) {
                    statusBadge.setText("⚠ 广告/短片");
                    statusBadge.setTextColor(Color.parseColor("#B45309"));
                    statusBadge.setBackground(roundedBg(Color.parseColor("#FEF3C7"), Color.parseColor("#FCD34D"), 5));
                } else if (isPending) {
                    statusBadge.setText("探测中");
                    statusBadge.setTextColor(Color.parseColor("#0369A1"));
                    statusBadge.setBackground(roundedBg(Color.parseColor("#E0F2FE"), Color.parseColor("#7DD3FC"), 5));
                } else {
                    statusBadge.setText(errHint.isEmpty() ? "? 待确认" : ("? " + errHint));
                    statusBadge.setTextColor(Color.parseColor("#475569"));
                    statusBadge.setBackground(roundedBg(Color.parseColor("#F1F5F9"), Color.parseColor("#CBD5E1"), 5));
                }
                topRow.addView(statusBadge);

                StringBuilder metrics = new StringBuilder();
                if (!resTag.isEmpty()) metrics.append(" ").append(resTag);
                if (!durTag.isEmpty()) {
                    if (metrics.length() > 0) metrics.append(" · ");
                    else metrics.append(" ");
                    metrics.append(durTag);
                }
                if (!sizeTag.isEmpty()) {
                    if (metrics.length() > 0) metrics.append(" · ");
                    else metrics.append(" ");
                    metrics.append(sizeTag);
                }
                if (metrics.length() > 0) metrics.append(" · ");
                else metrics.append(" ");
                metrics.append(type);
                if (item.optBoolean("encrypted", false)) metrics.append("·加密");

                TextView metricTv = new TextView(InAppBrowserActivity.this);
                metricTv.setText(metrics.toString());
                metricTv.setTextSize(12.5f);
                metricTv.setTypeface(null, isVerified ? Typeface.BOLD : Typeface.NORMAL);
                metricTv.setTextColor(isDead || isAd ? Color.parseColor("#64748B") : Color.parseColor("#0F172A"));
                metricTv.setSingleLine(true);
                metricTv.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams metricLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                metricLp.leftMargin = dp(6);
                topRow.addView(metricTv, metricLp);
                row.addView(topRow);

                // Line 2: probe verification detail + bitrate + shortened URL
                StringBuilder sub = new StringBuilder();
                if (isVerified && item.optBoolean("segmentReachable", false)) {
                    sub.append("分片已通");
                } else if (dims >= 2 && isVerified) {
                    sub.append(dims).append("维已验");
                } else {
                    sub.append("线路").append(position + 1);
                }
                int vw = item.optInt("videoWidth", 0);
                int vh = item.optInt("videoHeight", 0);
                if (vw > 0 && vh > 0) {
                    sub.append(" · ").append(vw).append("×").append(vh);
                }
                if (bitrate >= 100000L) {
                    sub.append(" · ").append(String.format(Locale.US, "%.1fMbps", bitrate / 1_000_000.0));
                }
                String hostPath = u;
                try {
                    Uri uri = Uri.parse(u);
                    String h = uri.getHost() != null ? uri.getHost() : "";
                    String p = uri.getPath() != null ? uri.getPath() : "";
                    if (p.length() > 34) p = "…" + p.substring(p.length() - 32);
                    hostPath = h + p;
                } catch (Exception ignored) {
                }
                sub.append(" · ").append(hostPath);

                TextView subTv = new TextView(InAppBrowserActivity.this);
                subTv.setText(sub.toString());
                subTv.setTextSize(11f);
                subTv.setTextColor(Color.parseColor("#64748B"));
                subTv.setSingleLine(true);
                subTv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                subLp.topMargin = dp(4);
                row.addView(subTv, subLp);

                return row;
            }
        };

        String title;
        if (effectiveShowAll && selectable.isEmpty()) {
            title = "已捕获流（已滤广告/待确认 " + candidates.size() + " 条，点选可强播）";
        } else if (effectiveShowAll) {
            title = "全部捕获流（正片 " + selectable.size() + " · 已滤 " + filteredExtras + "）";
        } else {
            title = "选择要播放的视频流（共 " + candidates.size() + " 条）";
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(InAppBrowserActivity.this)
                .setTitle(title)
                .setAdapter(adapter, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which >= 0 && which < candidates.size()) {
                            String pickedUrl = candidates.get(which).optString("url", "");
                            finishWithPlayStream(pickedUrl);
                        }
                    }
                })
                .setPositiveButton(selectable.isEmpty() ? "尝试首条播放" : "自动优选并播放", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        List<JSONObject> source = selectable.isEmpty() ? candidates : selectable;
                        finishWithPlayStream(source.get(0).optString("url", ""));
                    }
                })
                .setNegativeButton("关闭", null);

        if (!effectiveShowAll && filteredExtras > 0) {
            builder.setNeutralButton("查看已滤(" + filteredExtras + ")", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    showStreamPickerDialog(true);
                }
            });
        } else if (effectiveShowAll && !selectable.isEmpty()) {
            builder.setNeutralButton("仅看正片(" + selectable.size() + ")", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    showStreamPickerDialog(false);
                }
            });
        }
        builder.show();
    }

    private String serializeCapturedStreams() {
        return serializeCapturedStreams("");
    }

    private String serializeCapturedStreams(String preferredStreamUrl) {
        List<JSONObject> list = getSortedCandidateStreams(true);
        if (preferredStreamUrl != null && !preferredStreamUrl.trim().isEmpty()) {
            String target = preferredStreamUrl.trim();
            int hitIdx = -1;
            for (int i = 0; i < list.size(); i++) {
                if (target.equals(list.get(i).optString("url", ""))) {
                    hitIdx = i;
                    break;
                }
            }
            if (hitIdx > 0) {
                JSONObject chosen = list.remove(hitIdx);
                list.add(0, chosen);
            } else if (hitIdx < 0) {
                // User manually chose a filtered/other stream from the picker: include it at index 0
                JSONObject manualItem = null;
                synchronized (capturedStreams) {
                    JSONObject raw = capturedStreams.get(target);
                    if (raw != null) {
                        try {
                            manualItem = new JSONObject(raw.toString());
                            manualItem.put("adSuspect", false);
                        } catch (Exception ignored) {
                            manualItem = raw;
                        }
                    }
                }
                if (manualItem != null) {
                    list.add(0, manualItem);
                }
            }
        }
        JSONArray arr = new JSONArray();
        for (JSONObject item : list) {
            arr.put(item);
        }
        return arr.toString();
    }

    private void captureDomAndFinish(final String action) {
        if (webView == null) return;
        if (verifyOnly && !autoCaptureHtml && ("copy".equals(action) || "fill".equals(action) || "extract".equals(action))) {
            Toast.makeText(InAppBrowserActivity.this, "本站已提取，仅验证模式下已禁用源码提取", Toast.LENGTH_SHORT).show();
            return;
        }
        final String currentUrl = webView.getUrl() != null ? webView.getUrl() : initialUrl;
        final String currentTitle = webView.getTitle() != null ? webView.getTitle() : "";
        final String currentUa = sanitizeHeaderValue(webView.getSettings().getUserAgentString());

        webView.evaluateJavascript("document.documentElement.outerHTML", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                String html = "";
                try {
                    if (value != null && !"null".equals(value)) {
                        Object decoded = new JSONTokener(value).nextValue();
                        if (decoded instanceof String) {
                            html = "<!doctype html>\n" + (String) decoded;
                        }
                    }
                } catch (Exception ignored) {
                    html = "";
                }

                if (html.trim().isEmpty()) {
                    Toast.makeText(InAppBrowserActivity.this, "当前页面源码为空，请等待加载完成", Toast.LENGTH_SHORT).show();
                    return;
                }

                if ("copy".equals(action)) {
                    ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cb != null) {
                        cb.setPrimaryClip(ClipData.newPlainText("HTML Source", html));
                        Toast.makeText(InAppBrowserActivity.this, "已复制完整网页源码（" + html.length() + " 字符）", Toast.LENGTH_SHORT).show();
                    }
                    return;
                }

                try {
                    File outFile = new File(getCacheDir(), "inapp_extracted_source.html");
                    FileOutputStream fos = new FileOutputStream(outFile, false);
                    try {
                        fos.write(html.getBytes(StandardCharsets.UTF_8));
                    } finally {
                        fos.close();
                    }
                    String cookies = readCookiesForUrl(currentUrl);
                    persistCurrentHostCookiesAndUa();
                    String streamsJson = serializeCapturedStreams();
                    Intent result = new Intent();
                    result.putExtra(RESULT_URL, currentUrl);
                    result.putExtra(RESULT_TITLE, currentTitle);
                    result.putExtra(RESULT_FILE_PATH, outFile.getAbsolutePath());
                    result.putExtra(RESULT_ACTION, action);
                    result.putExtra(RESULT_COOKIES, cookies);
                    result.putExtra(RESULT_USER_AGENT, currentUa);
                    result.putExtra(RESULT_STREAMS_JSON, streamsJson);
                    setResult(RESULT_OK, result);
                    finish();
                } catch (Exception e) {
                    Toast.makeText(InAppBrowserActivity.this, "保存源码缓存失败，请重试", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    @Override
    protected void onPause() {
        persistCurrentHostCookiesAndUa();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        persistCurrentHostCookiesAndUa();
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else if (verifyOnly && (hasAnyCapturedStream() || challengeCleared)) {
            finishWithVerifiedSession();
        } else {
            Intent cancelData = new Intent();
            String exitUrl = (webView != null && webView.getUrl() != null && !webView.getUrl().trim().isEmpty())
                    ? webView.getUrl().trim()
                    : initialUrl;
            cancelData.putExtra(RESULT_URL, exitUrl != null ? exitUrl : "");
            cancelData.putExtra(RESULT_COOKIES, readCookiesForUrl(exitUrl));
            cancelData.putExtra(RESULT_USER_AGENT, (webView != null && webView.getSettings() != null) ? webView.getSettings().getUserAgentString() : "");
            setResult(RESULT_CANCELED, cancelData);
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        persistCurrentHostCookiesAndUa();
        autoCloseFinished = true;
        cancelAllPendingRunnables();
        try {
            probeExecutor.shutdownNow();
        } catch (Exception ignored) {
        }
        if (webView != null) {
            ViewGroup parent = (ViewGroup) webView.getParent();
            if (parent != null) {
                parent.removeView(webView);
            }
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
