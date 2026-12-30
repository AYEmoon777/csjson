package com.streamforge.cloudstream;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.webkit.CookieManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.VideoSize;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.SeekPoint;
import androidx.media3.extractor.TrackOutput;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;
import androidx.media3.extractor.ts.TsExtractor;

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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Single-instance Media3 ExoPlayer video overlay service (SYSTEM_ALERT_WINDOW).
 *
 * TRUE ZERO-RELOAD SEAMLESS SWITCHING:
 * Inline, In-App PiP ("docked"), and Screen-Top Floating Overlay ("overlay") ALL
 * share the EXACT same live ExoPlayer + TextureView instance. Switching modes
 * simply morphs WindowManager bounds and toggles touch/HUD chrome in 1 frame —
 * zero reload, zero re-buffering, zero frame drop, zero audio gap.
 *
 * AUDIO INDEPENDENCE:
 * Configured with handleAudioFocus = false so playback never interrupts, ducks,
 * or competes with music, calls, or other apps' audio focus.
 *
 * UNIVERSAL STREAM PROXY:
 * Ephemeral 127.0.0.1 loopback proxy with short extension-bearing paths
 * (.m3u8/.ts/.mp4/.bin), Referer/Origin/Cookie/UA persistence, 400/403
 * no-referer retry, tiny 1-byte Range probe stripping for .ts segments,
 * BMP/PNG/GIF/JPEG/WebP/WOFF disguised header stripping, and strict MIME
 * normalization so disguised HLS (e.g. font/woff, image/png) plays reliably.
 */
@UnstableApi
public class FloatingPipService extends Service {
    public static final String ACTION_START = "com.streamforge.cloudstream.action.START_PIP";
    public static final String ACTION_REVEAL = "com.streamforge.cloudstream.action.REVEAL_PIP";
    public static final String ACTION_SET_MODE = "com.streamforge.cloudstream.action.SET_MODE";
    public static final String ACTION_STOP = "com.streamforge.cloudstream.action.STOP_PIP";
    public static final String ACTION_SET_MUTED = "com.streamforge.cloudstream.action.SET_MUTED";
    public static final String ACTION_TOGGLE_PLAY = "com.streamforge.cloudstream.action.TOGGLE_PLAY";
    public static final String ACTION_TOGGLE_MUTE = "com.streamforge.cloudstream.action.TOGGLE_MUTE";
    public static final String ACTION_RETURN_APP = "com.streamforge.cloudstream.action.RETURN_APP";

    public static final String MODE_DOCKED = "docked";
    public static final String MODE_OVERLAY = "overlay";

    public static final String EXTRA_STREAM_URL = "extra_stream_url";
    public static final String EXTRA_STREAM_TYPE = "extra_stream_type";
    public static final String EXTRA_TITLE = "extra_title";
    public static final String EXTRA_REFERER = "extra_referer";
    public static final String EXTRA_ORIGIN = "extra_origin";
    public static final String EXTRA_PAGE_URL = "extra_page_url";
    public static final String EXTRA_USER_AGENT = "extra_user_agent";
    public static final String EXTRA_COOKIE = "extra_cookie";
    public static final String EXTRA_MUTED = "extra_muted";
    public static final String EXTRA_START_MS = "extra_start_ms";
    public static final String EXTRA_WIDTH_DP = "extra_width_dp";
    public static final String EXTRA_WARMUP = "extra_warmup";
    public static final String EXTRA_MODE = "extra_mode";
    public static final String EXTRA_ALLOW_DOCK_MODE = "extra_allow_dock_mode";
    public static final String EXTRA_LAUNCH_SEQ = "extra_launch_seq";
    public static final String EXTRA_SKIP_SEEK = "extra_skip_seek";
    public static final String EXTRA_DOCK_X = "extra_dock_x";
    public static final String EXTRA_DOCK_Y = "extra_dock_y";
    public static final String EXTRA_DOCK_W = "extra_dock_w";
    public static final String EXTRA_DOCK_H = "extra_dock_h";
    public static final String EXTRA_DOCK_FULL_H = "extra_dock_full_h";
    public static final String EXTRA_DOCK_OFFSET_Y = "extra_dock_offset_y";
    public static final String EXTRA_DOCK_RADIUS_DP = "extra_dock_radius_dp";
    public static final String EXTRA_DOCK_VISIBLE = "extra_dock_visible";
    public static final String EXTRA_USE_PROXY = "extra_use_proxy";

    private static final String CHANNEL_ID = "floating_pip_channel";
    private static final String PREFS_PIP_GEOMETRY = "streamforge_pip_prefs";
    private static final String KEY_PREFERRED_WIDTH_DP = "sf_pip_preferred_width";
    private static final int DEFAULT_WIDTH_DP = 250;
    private static final int NOTIFICATION_ID = 43021;
    private static final int MIN_WIDTH_DP = 164;
    private static final int MAX_PREF_WIDTH_DP = 480;
    private static final int SAFE_MARGIN_DP = 10;
    private static final long HUD_AUTO_HIDE_MS = 2800L;
    private static final long WARMUP_WATCHDOG_MS = 22000L;

    public static int getSavedPreferredWidthDp(Context context) {
        if (context == null) return DEFAULT_WIDTH_DP;
        try {
            int saved = context.getApplicationContext()
                    .getSharedPreferences(PREFS_PIP_GEOMETRY, Context.MODE_PRIVATE)
                    .getInt(KEY_PREFERRED_WIDTH_DP, DEFAULT_WIDTH_DP);
            return Math.max(MIN_WIDTH_DP, Math.min(MAX_PREF_WIDTH_DP, saved));
        } catch (Throwable ignored) {
            return DEFAULT_WIDTH_DP;
        }
    }

    public static void savePreferredWidthDp(Context context, int widthDp) {
        if (context == null || widthDp <= 0) return;
        try {
            int clamped = Math.max(MIN_WIDTH_DP, Math.min(MAX_PREF_WIDTH_DP, widthDp));
            context.getApplicationContext()
                    .getSharedPreferences(PREFS_PIP_GEOMETRY, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_PREFERRED_WIDTH_DP, clamped)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    private static long readLongExtraCompat(Intent intent, String key, long fallback) {
        if (intent == null || !intent.hasExtra(key)) return fallback;
        try {
            android.os.Bundle extras = intent.getExtras();
            if (extras != null && extras.containsKey(key)) {
                Object raw = extras.get(key);
                if (raw instanceof Number) {
                    return ((Number) raw).longValue();
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            long v = intent.getLongExtra(key, Long.MIN_VALUE);
            if (v != Long.MIN_VALUE) return v;
        } catch (Throwable ignored) {
        }
        try {
            return intent.getIntExtra(key, (int) fallback);
        } catch (Throwable ignored) {
            return fallback;
        }
    }
    private static final int MAX_PLAYLIST_BYTES = 4 * 1024 * 1024;
    private static final Pattern URI_ATTR_PATTERN = Pattern.compile("(URI\\s*=\\s*\")([^\"]+)(\")", Pattern.CASE_INSENSITIVE);
    private static final Pattern RANGE_BYTES_PATTERN = Pattern.compile("bytes\\s*=\\s*(\\d+)-(\\d*)", Pattern.CASE_INSENSITIVE);

    private static volatile FloatingPipService sInstance = null;
    private static volatile boolean sRunning = false;
    private static volatile boolean sReady = false;
    private static volatile boolean sFirstFrameRendered = false;
    private static volatile boolean sWarmingUp = false;
    private static volatile boolean sAllowDockMode = false;
    private static volatile long sLaunchSeq = 0L;
    private static volatile long sPendingRevealSeq = 0L;
    private static volatile boolean sPendingRevealHasMuted = false;
    private static volatile boolean sPendingRevealMuted = false;
    private static volatile int sPendingRevealPosMs = -1;
    private static volatile boolean sPendingRevealSkipSeek = false;
    private static volatile boolean sRevealed = true;
    private static volatile boolean sMuted = false;
    private static volatile boolean sPlaying = false;
    private static volatile boolean sBuffering = false;
    private static volatile String sMode = MODE_OVERLAY;
    private static volatile String sCurrentUrl = "";
    private static volatile long sLastPositionMs = 0L;
    private static volatile long sDurationMs = 0L;
    private static volatile int sVideoWidth = 0;
    private static volatile int sVideoHeight = 0;
    private static volatile String sLastError = "";
    private static volatile boolean sUsingWebViewRelay = false;
    private static volatile boolean sSubtitleEnabled = false;
    private static volatile String sSubtitleMode = "bilingual";
    private static volatile String sSubtitleFontSize = "md";
    private static volatile String sSubtitleEnginePref = LiveSubtitleEngine.PREF_AUTO;
    private static volatile String sSubtitleActiveEngine = LiveSubtitleEngine.ENGINE_NONE;
    private static volatile String sSubtitleCloudProvider = LiveSubtitleEngine.CLOUD_PROVIDER_FREE;
    private static volatile String sSubtitleCloudEndpoint = "";
    private static volatile String sSubtitleLocalModel = LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE;
    private static volatile String sSubtitleSenseVoicePrecision = SherpaLocalRecognizer.PRECISION_INT8;
    private static volatile String sSubtitleTinyAsrDecodeMode = TinyAsrLocalRecognizer.DECODE_ACCURATE;
    private static volatile String sSubtitleOpenAsrQuant = OpenAsrLocalRecognizer.QUANT_Q4_K;
    private static volatile String sSubtitleAsrLanguage = "ja";
    private static volatile boolean sSubtitleAsrUseItn = false;
    private static volatile int sSubtitleAsrThreads = 0;
    private static volatile String sSubtitleVadMode = LiveSubtitleEngine.VAD_MODE_STANDARD;
    private static volatile int sSubtitleStreamingChunkMs = 900;
    private static volatile int sSubtitleStreamingOverlapMs = 320;
    private static volatile String sSubtitleSyncStrategy = LiveSubtitleEngine.SYNC_STRATEGY_AUTO;
    private static volatile int sSubtitleSyncOffsetMs = 0;
    private static volatile String sSubtitleJa = "";
    private static volatile String sSubtitleZh = "";
    private static volatile String sSubtitleStatus = "";
    private static volatile String sSubtitleEngine = "";
    private static volatile long sSubtitleSeq = 0L;
    private static volatile boolean sSubtitleSyncEnabled = true;
    private static volatile boolean sSubtitleKaraokeEnabled = true;
    private static volatile boolean sSubtitleSyncBuffering = false;
    private static volatile int sSubtitleSyncLeadMs = 4200;
    private static volatile int sSubtitleMeasuredLatencyMs = 0;
    private static volatile int sSubtitleMeasuredAsrMs = 0;
    private static volatile int sSubtitleMeasuredTranslateMs = 0;
    private static volatile float sSubtitleMeasuredRtf = 0f;
    private static volatile float sSubtitleKaraokeProgress = 0f;
    private static final ConcurrentHashMap<String, PiecewisePtsSeekMap> sPtsSeekMapCache = new ConcurrentHashMap<>();

    public static synchronized long prepareForLaunchStatic(String url, boolean warmup, boolean allowDock) {
        long nextSeq = ++sLaunchSeq;
        boolean sameLive = sRunning && sCurrentUrl != null && sCurrentUrl.equals(url) && sLastError.isEmpty();
        sAllowDockMode = allowDock;
        sPendingRevealSeq = 0L;
        if (!sameLive) {
            sReady = false;
            sFirstFrameRendered = false;
            sBuffering = false;
            sLastError = "";
        }
        sWarmingUp = warmup;
        sRevealed = !warmup;
        return nextSeq;
    }

    public static boolean isRunning() {
        return sRunning;
    }

    public static boolean isReady() {
        return sReady;
    }

    public static boolean isFirstFrameRendered() {
        return sFirstFrameRendered;
    }

    public static boolean isWarmingUpState() {
        return sWarmingUp;
    }

    public static boolean isAllowDockMode() {
        return sAllowDockMode;
    }

    public static long getLaunchSeq() {
        return sLaunchSeq;
    }

    public static boolean isRevealed() {
        return sRevealed;
    }

    public static boolean isMutedState() {
        return sMuted;
    }

    public static boolean isPlayingState() {
        return sPlaying;
    }

    public static boolean isBuffering() {
        return sBuffering;
    }

    public static String getMode() {
        return sMode;
    }

    public static String getCurrentUrl() {
        return sCurrentUrl != null ? sCurrentUrl : "";
    }

    public static int getCurrentPositionMs() {
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, sLastPositionMs));
    }

    public static int getDurationMs() {
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, sDurationMs));
    }

    public static int getVideoWidth() {
        return sVideoWidth;
    }

    public static int getVideoHeight() {
        return sVideoHeight;
    }

    public static String getLastError() {
        return sLastError != null ? sLastError : "";
    }

    public static boolean isUsingWebViewRelay() {
        return sUsingWebViewRelay;
    }

    public static boolean isSubtitleEnabled() {
        return sSubtitleEnabled;
    }

    public static String getSubtitleMode() {
        return sSubtitleMode != null ? sSubtitleMode : "bilingual";
    }

    public static String getSubtitleFontSize() {
        return sSubtitleFontSize != null ? sSubtitleFontSize : "md";
    }

    public static String getSubtitleJa() {
        return sSubtitleJa != null ? sSubtitleJa : "";
    }

    public static String getSubtitleZh() {
        return sSubtitleZh != null ? sSubtitleZh : "";
    }

    public static String getSubtitleStatus() {
        return sSubtitleStatus != null ? sSubtitleStatus : "";
    }

    public static String getSubtitleEngine() {
        return sSubtitleEngine != null ? sSubtitleEngine : "";
    }

    public static String getSubtitleEnginePref() {
        return sSubtitleEnginePref != null ? sSubtitleEnginePref : LiveSubtitleEngine.PREF_AUTO;
    }

    public static String getSubtitleActiveEngine() {
        return sSubtitleActiveEngine != null ? sSubtitleActiveEngine : LiveSubtitleEngine.ENGINE_NONE;
    }

    public static String getSubtitleCloudProvider() {
        return sSubtitleCloudProvider != null ? sSubtitleCloudProvider : LiveSubtitleEngine.CLOUD_PROVIDER_FREE;
    }

    public static String getSubtitleCloudEndpoint() {
        return sSubtitleCloudEndpoint != null ? sSubtitleCloudEndpoint : "";
    }

    public static String getSubtitleLocalModel() {
        return sSubtitleLocalModel != null ? sSubtitleLocalModel : LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE;
    }

    public static String getSubtitleSenseVoicePrecision() {
        return sSubtitleSenseVoicePrecision != null ? sSubtitleSenseVoicePrecision : SherpaLocalRecognizer.PRECISION_INT8;
    }

    public static String getSubtitleTinyAsrDecodeMode() {
        return sSubtitleTinyAsrDecodeMode != null ? sSubtitleTinyAsrDecodeMode : TinyAsrLocalRecognizer.DECODE_ACCURATE;
    }

    public static String getSubtitleOpenAsrQuant() {
        return sSubtitleOpenAsrQuant != null ? sSubtitleOpenAsrQuant : OpenAsrLocalRecognizer.QUANT_Q4_K;
    }

    public static String getSubtitleAsrLanguage() {
        return sSubtitleAsrLanguage != null ? sSubtitleAsrLanguage : "ja";
    }

    public static boolean isSubtitleAsrUseItn() {
        return sSubtitleAsrUseItn;
    }

    public static int getSubtitleAsrThreads() {
        return sSubtitleAsrThreads;
    }

    public static String getSubtitleVadMode() {
        return sSubtitleVadMode != null ? sSubtitleVadMode : LiveSubtitleEngine.VAD_MODE_STANDARD;
    }

    public static int getSubtitleStreamingChunkMs() {
        return sSubtitleStreamingChunkMs;
    }

    public static int getSubtitleStreamingOverlapMs() {
        return sSubtitleStreamingOverlapMs;
    }

    public static String getSubtitleSyncStrategy() {
        return sSubtitleSyncStrategy != null ? sSubtitleSyncStrategy : LiveSubtitleEngine.SYNC_STRATEGY_AUTO;
    }

    public static int getSubtitleSyncOffsetMs() {
        return sSubtitleSyncOffsetMs;
    }

    public static long getSubtitleSeq() {
        return sSubtitleSeq;
    }

    public static boolean isSubtitleSyncEnabled() {
        return sSubtitleSyncEnabled;
    }

    public static boolean isSubtitleKaraokeEnabled() {
        return sSubtitleKaraokeEnabled;
    }

    public static boolean isSubtitleSyncBuffering() {
        return sSubtitleSyncBuffering;
    }

    public static int getSubtitleSyncLeadMs() {
        return sSubtitleSyncLeadMs;
    }

    public static int getSubtitleMeasuredLatencyMs() {
        return sSubtitleMeasuredLatencyMs;
    }

    public static int getSubtitleMeasuredAsrMs() {
        return sSubtitleMeasuredAsrMs;
    }

    public static int getSubtitleMeasuredTranslateMs() {
        return sSubtitleMeasuredTranslateMs;
    }

    public static float getSubtitleMeasuredRtf() {
        return sSubtitleMeasuredRtf;
    }

    public static float getSubtitleKaraokeProgress() {
        return sSubtitleKaraokeProgress;
    }

    public static boolean setSubtitleConfigStatic(
            final boolean enabled,
            final String mode,
            final String fontSize,
            final String enginePref,
            final String cloudProvider,
            final String cloudEndpoint
    ) {
        return setSubtitleConfigStatic(
                enabled,
                mode,
                fontSize,
                enginePref,
                cloudProvider,
                cloudEndpoint,
                sSubtitleSyncEnabled,
                sSubtitleKaraokeEnabled
        );
    }

    public static boolean setSubtitleConfigStatic(
            final boolean enabled,
            final String mode,
            final String fontSize,
            final String enginePref,
            final String cloudProvider,
            final String cloudEndpoint,
            final boolean syncEnabled,
            final boolean karaokeEnabled
    ) {
        return setSubtitleConfigStatic(
                enabled,
                mode,
                fontSize,
                enginePref,
                cloudProvider,
                cloudEndpoint,
                syncEnabled,
                karaokeEnabled,
                sSubtitleLocalModel,
                sSubtitleSenseVoicePrecision,
                sSubtitleTinyAsrDecodeMode
        );
    }

    public static boolean setSubtitleConfigStatic(
            final boolean enabled,
            final String mode,
            final String fontSize,
            final String enginePref,
            final String cloudProvider,
            final String cloudEndpoint,
            final boolean syncEnabled,
            final boolean karaokeEnabled,
            final String localModel,
            final String senseVoicePrecision,
            final String tinyAsrDecodeMode
    ) {
        return setSubtitleConfigStatic(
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
                sSubtitleOpenAsrQuant,
                sSubtitleAsrLanguage,
                sSubtitleAsrUseItn,
                sSubtitleAsrThreads,
                sSubtitleVadMode,
                sSubtitleStreamingChunkMs,
                sSubtitleStreamingOverlapMs,
                sSubtitleSyncStrategy,
                sSubtitleSyncOffsetMs
        );
    }

    public static boolean setSubtitleConfigStatic(
            final boolean enabled,
            final String mode,
            final String fontSize,
            final String enginePref,
            final String cloudProvider,
            final String cloudEndpoint,
            final boolean syncEnabled,
            final boolean karaokeEnabled,
            final String localModel,
            final String senseVoicePrecision,
            final String tinyAsrDecodeMode,
            final String openAsrQuant,
            final String asrLanguage,
            final boolean asrUseItn,
            final int asrThreads,
            final String vadMode,
            final int streamingChunkMs,
            final int streamingOverlapMs,
            final String syncStrategy,
            final int syncOffsetMs
    ) {
        sSubtitleEnabled = enabled;
        if ("zh".equals(mode) || "ja".equals(mode) || "bilingual".equals(mode)) {
            sSubtitleMode = mode;
        }
        if ("sm".equals(fontSize) || "md".equals(fontSize) || "lg".equals(fontSize)) {
            sSubtitleFontSize = fontSize;
        }
        if (enginePref != null && !enginePref.isEmpty()) {
            sSubtitleEnginePref = LiveSubtitleEngine.normalizeEnginePreference(enginePref);
        }
        if (cloudProvider != null && !cloudProvider.isEmpty()) {
            sSubtitleCloudProvider = LiveSubtitleEngine.normalizeCloudProvider(cloudProvider);
        }
        if (cloudEndpoint != null) {
            sSubtitleCloudEndpoint = cloudEndpoint.trim();
        }
        if (localModel != null && !localModel.isEmpty()) {
            sSubtitleLocalModel = LiveSubtitleEngine.normalizeLocalModel(localModel);
        }
        if (senseVoicePrecision != null && !senseVoicePrecision.isEmpty()) {
            sSubtitleSenseVoicePrecision = SherpaLocalRecognizer.normalizePrecision(senseVoicePrecision);
        }
        if (tinyAsrDecodeMode != null && !tinyAsrDecodeMode.isEmpty()) {
            sSubtitleTinyAsrDecodeMode = TinyAsrLocalRecognizer.normalizeDecodeMode(tinyAsrDecodeMode);
        }
        if (openAsrQuant != null && !openAsrQuant.isEmpty()) {
            sSubtitleOpenAsrQuant = OpenAsrLocalRecognizer.normalizeQuant(openAsrQuant);
        }
        if (asrLanguage != null && !asrLanguage.isEmpty()) {
            sSubtitleAsrLanguage = SherpaLocalRecognizer.normalizeLanguage(asrLanguage);
        }
        sSubtitleAsrUseItn = asrUseItn;
        sSubtitleAsrThreads = Math.max(0, Math.min(6, asrThreads));
        if (vadMode != null && !vadMode.isEmpty()) {
            sSubtitleVadMode = LiveSubtitleEngine.normalizeVadMode(vadMode);
        }
        sSubtitleStreamingChunkMs = LiveSubtitleEngine.clampStreamingChunkMs(streamingChunkMs);
        sSubtitleStreamingOverlapMs = LiveSubtitleEngine.clampStreamingOverlapMs(streamingOverlapMs);
        if (syncStrategy != null && !syncStrategy.isEmpty()) {
            sSubtitleSyncStrategy = LiveSubtitleEngine.normalizeSyncStrategy(syncStrategy);
        }
        sSubtitleSyncOffsetMs = LiveSubtitleEngine.clampSyncOffsetMs(syncOffsetMs);
        sSubtitleSyncEnabled = syncEnabled;
        sSubtitleKaraokeEnabled = karaokeEnabled;
        final FloatingPipService inst = sInstance;
        if (inst == null || !sRunning) return false;
        inst.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                inst.applySubtitleConfig(
                        sSubtitleEnabled,
                        sSubtitleMode,
                        sSubtitleFontSize,
                        sSubtitleEnginePref,
                        sSubtitleCloudProvider,
                        sSubtitleCloudEndpoint,
                        sSubtitleSyncEnabled,
                        sSubtitleKaraokeEnabled
                );
            }
        });
        return true;
    }

    public static void skipSubtitleSyncWaitStatic() {
        final FloatingPipService inst = sInstance;
        if (inst == null || !sRunning) return;
        inst.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                inst.finishNativeSyncPrebuffer(true);
            }
        });
    }

    public static void notifySubtitleModelChangedStatic() {
        final FloatingPipService inst = sInstance;
        if (inst == null || !sRunning || !sSubtitleEnabled) return;
        inst.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                inst.applySubtitleConfig(
                        sSubtitleEnabled,
                        sSubtitleMode,
                        sSubtitleFontSize,
                        sSubtitleEnginePref,
                        sSubtitleCloudProvider,
                        sSubtitleCloudEndpoint,
                        sSubtitleSyncEnabled,
                        sSubtitleKaraokeEnabled
                );
            }
        });
    }

    // --- High-frequency zero-IPC direct static hooks (called from NativeBrowserPlugin) ---

    public static boolean updateDockedBoundsStatic(
            final int x,
            final int y,
            final int width,
            final int height,
            final int fullHeight,
            final int offsetY,
            final int radiusDp,
            final boolean visible
    ) {
        return updateDockedBoundsStatic(x, y, width, height, fullHeight, offsetY, radiusDp, visible, 1f);
    }

    public static boolean updateDockedBoundsStatic(
            final int x,
            final int y,
            final int width,
            final int height,
            final int fullHeight,
            final int offsetY,
            final int radiusDp,
            final boolean visible,
            final float alpha
    ) {
        final FloatingPipService inst = sInstance;
        if (inst == null || !sRunning) return false;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            inst.applyDockedBounds(x, y, width, height, fullHeight, offsetY, radiusDp, visible, alpha);
        } else {
            inst.mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    inst.applyDockedBounds(x, y, width, height, fullHeight, offsetY, radiusDp, visible, alpha);
                }
            });
        }
        return true;
    }

    public static boolean revealFromWarmupStatic(
            final boolean hasMuted,
            final boolean mutedVal,
            final int positionMs
    ) {
        return revealFromWarmupStatic(hasMuted, mutedVal, positionMs, false, 0L);
    }

    public static boolean revealFromWarmupStatic(
            final boolean hasMuted,
            final boolean mutedVal,
            final int positionMs,
            final boolean skipSeek,
            final long launchSeq
    ) {
        if (launchSeq > 0L && launchSeq != sLaunchSeq) {
            return true;
        }
        sPendingRevealSeq = sLaunchSeq;
        sPendingRevealHasMuted = hasMuted;
        sPendingRevealMuted = mutedVal;
        sPendingRevealPosMs = positionMs;
        sPendingRevealSkipSeek = skipSeek;
        final FloatingPipService inst = sInstance;
        if (inst == null || !sRunning) return false;
        inst.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                inst.revealFromWarmupInternal(hasMuted, mutedVal, positionMs, skipSeek, launchSeq);
            }
        });
        return true;
    }

    public static boolean setModeStatic(
            final String mode,
            final boolean hasDockRect,
            final int x,
            final int y,
            final int width,
            final int height,
            final int fullHeight,
            final int offsetY,
            final int radiusDp,
            final boolean visible,
            final int overlayWidthDp
    ) {
        final FloatingPipService inst = sInstance;
        if (inst == null || !sRunning) return false;
        inst.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (MODE_DOCKED.equals(mode)) {
                    if (hasDockRect) {
                        inst.dockX = x;
                        inst.dockY = y;
                        inst.dockW = width;
                        inst.dockH = height;
                        inst.dockFullH = fullHeight > 0 ? fullHeight : height;
                        inst.dockOffsetY = offsetY;
                        inst.dockRadiusDp = Math.max(0, radiusDp);
                        inst.dockVisible = visible;
                    }
                    inst.switchToMode(MODE_DOCKED, overlayWidthDp, true);
                } else {
                    inst.switchToMode(MODE_OVERLAY, overlayWidthDp, true);
                }
            }
        });
        return true;
    }

    public static boolean setMutedStatic(final boolean muted) {
        final FloatingPipService inst = sInstance;
        if (inst == null || !sRunning) return false;
        inst.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                inst.setMutedInternal(muted);
            }
        });
        return true;
    }

    public static boolean controlPlaybackStatic(final String action, final long positionMs) {
        final FloatingPipService inst = sInstance;
        if (inst == null || !sRunning) return false;
        inst.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                inst.handlePlaybackControl(action, positionMs);
            }
        });
        return true;
    }

    public static void setAppVisibleStatic(final boolean visible) {
        final FloatingPipService inst = sInstance;
        if (inst == null || !sRunning) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            inst.handleAppVisibilityChanged(visible);
        } else {
            inst.mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    inst.handleAppVisibilityChanged(visible);
                }
            });
        }
    }

    // --- Instance state ---

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable positionSyncRunnable = new Runnable() {
        @Override
        public void run() {
            if (!sRunning) return;
            syncPlayerTelemetry();
            updateProgressBar();
            maybeRefreshNotificationPeriodic();
            mainHandler.postDelayed(this, 350L);
        }
    };
    private final Runnable hideHudRunnable = new Runnable() {
        @Override
        public void run() {
            setHudVisible(false, true);
        }
    };
    private final Runnable warmupWatchdogRunnable = new Runnable() {
        @Override
        public void run() {
            if (isWarmingUp && sRunning) {
                isWarmingUp = false;
                sWarmingUp = false;
                dismissAndStop();
            }
        }
    };
    private final Runnable dismissFallbackRunnable = new Runnable() {
        @Override
        public void run() {
            if (isDismissing && sRunning) {
                stopSelfClean();
            }
        }
    };

    private WindowManager windowManager;
    private WindowManager.LayoutParams wmParams;
    private FrameLayout rootView;
    private TextureView textureView;
    private View hudLayer;
    private View statusDot;
    private ProgressBar loadingSpinner;
    private ProgressBar progressBar;
    private TextView titleView;
    private ImageView centerPlayBtn;
    private ImageView muteBtn;
    private TextView ratioLabelView;
    private TextView errorView;
    private LinearLayout subtitleContainer;
    private TextView subtitleZhView;
    private TextView subtitleJaView;
    private LiveSubtitleEngine subtitleEngine;
    private final Runnable hideSubtitleRunnable = new Runnable() {
        @Override
        public void run() {
            if (subtitleContainer != null) {
                subtitleContainer.animate().cancel();
                subtitleContainer.animate().alpha(0f).setDuration(240L).withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (subtitleContainer != null && subtitleContainer.getAlpha() < 0.05f) {
                            subtitleContainer.setVisibility(View.GONE);
                        }
                    }
                }).start();
            }
        }
    };
    private ValueAnimator sizeAnimator;
    private ValueAnimator morphAnimator;

    private ExoPlayer exoPlayer;
    private ExoPlayer shadowSubtitlePlayer;
    private String lastPlayUrl = "";
    private boolean lastPlayIsHls = false;
    private volatile long seekGuardTargetMs = -1L;
    private volatile long seekGuardUntilMs = 0L;
    private volatile boolean currentUseProxy = true;
    private boolean subtitleSyncPrebuffering = false;
    private boolean resumeMainAfterSync = false;
    private long syncPrebufferStartedAtMs = 0L;
    private long syncPrebufferTargetPosMs = 0L;
    private int subtitleTickCounter = 0;
    private String lastRenderedJa = "";
    private String lastRenderedZh = "";
    private int lastRenderedLit = -1;
    private int lastRenderedActive = -1;
    private boolean lastRenderedKaraoke = true;
    private boolean subtitleTickActive = false;
    private final Runnable subtitleKaraokeTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!sRunning || !sSubtitleEnabled) {
                subtitleTickActive = false;
                return;
            }
            onSubtitleKaraokeTick();
            mainHandler.postDelayed(this, 33L);
        }
    };

    private static final int PROXY_CACHE_MAX_ENTRIES = 10;
    private static final int PROXY_CACHE_MAX_ENTRY_BYTES = 3584 * 1024;
    private static final long PROXY_CACHE_MAX_TOTAL_BYTES = 18L * 1024L * 1024L;
    private static final class ProxyCacheEntry {
        final byte[] data;
        final long expiresAtMs;
        ProxyCacheEntry(byte[] data, long expiresAtMs) {
            this.data = data;
            this.expiresAtMs = expiresAtMs;
        }
    }
    private final Object proxyCacheLock = new Object();
    private final LinkedHashMap<String, ProxyCacheEntry> proxyResponseCache =
            new LinkedHashMap<String, ProxyCacheEntry>(16, 0.75f, true);
    private long proxyCacheTotalBytes = 0L;

    private static final class TeeCaptureOutputStream extends OutputStream {
        private final OutputStream delegate;
        private final int maxBytes;
        private final ByteArrayOutputStream capture = new ByteArrayOutputStream(8192);
        private boolean overflowed = false;

        TeeCaptureOutputStream(OutputStream delegate, int maxBytes) {
            this.delegate = delegate;
            this.maxBytes = maxBytes;
        }

        @Override
        public void write(int b) throws IOException {
            delegate.write(b);
            if (!overflowed) {
                if (capture.size() < maxBytes) {
                    capture.write(b);
                } else {
                    overflowed = true;
                    capture.reset();
                }
            }
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            delegate.write(b, off, len);
            if (!overflowed && len > 0) {
                if (capture.size() + len <= maxBytes) {
                    capture.write(b, off, len);
                } else {
                    overflowed = true;
                    capture.reset();
                }
            }
        }

        @Override
        public void flush() throws IOException {
            delegate.flush();
        }

        byte[] getCapturedOrNull() {
            if (overflowed || capture.size() < 32) return null;
            return capture.toByteArray();
        }
    }

    private ScaleGestureDetector scaleDetector;

    private String currentUrl = "";
    private String currentStreamType = "";
    private String currentTitle = "悬浮试播";
    private volatile String currentPageUrl = "";
    private volatile Map<String, String> currentHeaders = new HashMap<>();
    private volatile boolean liveWindowRetried = false;
    private volatile boolean isMuted = false;
    private volatile boolean isWarmingUp = false;
    private boolean isDockedMode = false;
    private boolean allowDockMode = false;
    private long activeLaunchSeq = 0L;
    private boolean isAppVisible = true;
    private boolean isHudVisible = true;
    private boolean isDismissing = false;
    private long pendingSeekMs = 0L;
    private float aspectRatio = 16f / 9f;
    private int currentWidthPx = 0;

    // Rich MediaSession + Notification player state (zero audio focus interference)
    private MediaSession mediaSession;
    private Bitmap cachedArtworkBitmap;
    private String cachedArtworkKey = "";
    private long lastNotificationUpdateAtMs = 0L;
    private String lastNotificationFingerprint = "";
    private boolean foregroundStarted = false;

    // Last docked (inline / in-app PiP) rect in physical screen pixels
    private int dockX = 0;
    private int dockY = 0;
    private int dockW = 0;
    private int dockH = 0;
    private int dockFullH = 0;
    private int dockOffsetY = 0;
    private int dockRadiusDp = 0;
    private boolean dockVisible = true;
    private float dockAlpha = 1f;

    // Saved screen-top overlay position/size so re-detaching returns seamlessly
    private boolean hasSavedOverlayRect = false;
    private int savedOverlayX = 0;
    private int savedOverlayY = 0;
    private int savedOverlayWidthPx = 0;

    // Cached rootView background & WindowManager layout tuple to eliminate redundant IPCs & allocations
    private int lastBgFillColor = 0;
    private int lastBgStrokeColor = -1;
    private int lastBgRadiusDp = -1;
    private int lastDockedElevationDp = -1;
    private int lastWmX = Integer.MIN_VALUE;
    private int lastWmY = Integer.MIN_VALUE;
    private int lastWmW = -1;
    private int lastWmH = -1;
    private int lastWmFlags = -1;
    private boolean hasLastWmLayout = false;

    // Ephemeral loopback proxy state
    private ServerSocket proxyServer;
    private ExecutorService proxyExecutor;
    private Thread proxyAcceptThread;
    private volatile boolean proxyActive = false;
    private int proxyPort = 0;
    private String proxyToken = "";
    private final AtomicInteger proxyIdGen = new AtomicInteger(1);
    private final ConcurrentHashMap<String, String> proxyIdToUrl = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> proxyUrlToId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> proxyDetectedMimeByUrl = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> winningHeaderModeByHost = new ConcurrentHashMap<>();
    private final Set<String> webviewRelayHosts = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private volatile WebViewStreamRelay streamRelay = null;
    private final AtomicInteger proxyHitCount = new AtomicInteger(0);
    private volatile String lastProxyError = "";
    private volatile String lastProxyTrace = "";
    private volatile boolean playlistHasAes128 = false;
    private volatile boolean hasPlayedSuccessfully = false;
    private int midPlaybackRecoveryCount = 0;
    private long lastRecoveryAtMs = 0L;
    private Runnable pendingSeekRunnable = null;
    private long lastSeekDispatchAtMs = 0L;

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundedBg(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(radiusDp));
        if (strokeColor != Color.TRANSPARENT) {
            d.setStroke(Math.max(1, dp(1)), strokeColor);
        }
        return d;
    }

    private GradientDrawable verticalGradient(int topColor, int bottomColor) {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topColor, bottomColor});
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            syncPlayerTelemetry();
            dismissAndStop();
            return START_NOT_STICKY;
        }

        if (ACTION_TOGGLE_PLAY.equals(intent.getAction())) {
            if (sRunning && exoPlayer != null) {
                togglePlayPause();
                refreshNotificationNow();
            }
            return START_NOT_STICKY;
        }

        if (ACTION_TOGGLE_MUTE.equals(intent.getAction())) {
            if (sRunning) {
                setMutedInternal(!isMuted);
                refreshNotificationNow();
            }
            return START_NOT_STICKY;
        }

        if (ACTION_RETURN_APP.equals(intent.getAction())) {
            if (sRunning) {
                handleReturnToAppAction();
            } else {
                launchMainActivity();
            }
            return START_NOT_STICKY;
        }

        if (ACTION_SET_MUTED.equals(intent.getAction())) {
            boolean muted = intent.getBooleanExtra(EXTRA_MUTED, isMuted);
            setMutedInternal(muted);
            return START_NOT_STICKY;
        }

        if (ACTION_REVEAL.equals(intent.getAction())) {
            boolean hasMuted = intent.hasExtra(EXTRA_MUTED);
            boolean mutedVal = intent.getBooleanExtra(EXTRA_MUTED, isMuted);
            long syncMsLong = readLongExtraCompat(intent, EXTRA_START_MS, -1L);
            int syncMs = syncMsLong < 0L ? -1 : (int) Math.min((long) Integer.MAX_VALUE, syncMsLong);
            boolean skipSeek = intent.getBooleanExtra(EXTRA_SKIP_SEEK, false);
            long launchSeq = intent.getLongExtra(EXTRA_LAUNCH_SEQ, 0L);
            revealFromWarmupInternal(hasMuted, mutedVal, syncMs, skipSeek, launchSeq);
            return START_NOT_STICKY;
        }

        if (ACTION_SET_MODE.equals(intent.getAction())) {
            String targetMode = intent.getStringExtra(EXTRA_MODE);
            if (intent.hasExtra(EXTRA_DOCK_W) && intent.getIntExtra(EXTRA_DOCK_W, 0) > 0) {
                dockX = intent.getIntExtra(EXTRA_DOCK_X, dockX);
                dockY = intent.getIntExtra(EXTRA_DOCK_Y, dockY);
                dockW = intent.getIntExtra(EXTRA_DOCK_W, dockW);
                dockH = intent.getIntExtra(EXTRA_DOCK_H, dockH);
                dockFullH = intent.getIntExtra(EXTRA_DOCK_FULL_H, dockH);
                dockOffsetY = intent.getIntExtra(EXTRA_DOCK_OFFSET_Y, 0);
                dockRadiusDp = intent.getIntExtra(EXTRA_DOCK_RADIUS_DP, 0);
                dockVisible = intent.getBooleanExtra(EXTRA_DOCK_VISIBLE, true);
            }
            int widthDp = intent.getIntExtra(EXTRA_WIDTH_DP, 0);
            switchToMode(MODE_DOCKED.equals(targetMode) ? MODE_DOCKED : MODE_OVERLAY, widthDp, true);
            return START_NOT_STICKY;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予「显示在其他应用上层」悬浮窗权限", Toast.LENGTH_SHORT).show();
            stopSelfClean();
            return START_NOT_STICKY;
        }

        String url = intent.getStringExtra(EXTRA_STREAM_URL);
        if (url == null || url.trim().isEmpty()) {
            stopSelfClean();
            return START_NOT_STICKY;
        }

        long intentLaunchSeq = intent.getLongExtra(EXTRA_LAUNCH_SEQ, 0L);
        if (intentLaunchSeq > 0L && intentLaunchSeq < sLaunchSeq) {
            return START_NOT_STICKY;
        }

        // Cancel any pending dismiss/watchdog timer from a prior close so a rapid restart is never killed!
        mainHandler.removeCallbacks(dismissFallbackRunnable);
        mainHandler.removeCallbacks(warmupWatchdogRunnable);

        String nextUrl = url.trim();
        String st = intent.getStringExtra(EXTRA_STREAM_TYPE);
        String nextStreamType = (st != null) ? st.trim().toLowerCase(Locale.US) : "";
        String title = intent.getStringExtra(EXTRA_TITLE);
        String nextTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : "悬浮试播";
        boolean nextMuted = intent.getBooleanExtra(EXTRA_MUTED, false);
        long startMs = Math.max(0L, readLongExtraCompat(intent, EXTRA_START_MS, 0L));
        int explicitWidthDp = intent.getIntExtra(EXTRA_WIDTH_DP, 0);
        int requestedWidthDp = explicitWidthDp >= MIN_WIDTH_DP
                ? Math.min(MAX_PREF_WIDTH_DP, explicitWidthDp)
                : getSavedPreferredWidthDp(this);
        String requestedMode = intent.getStringExtra(EXTRA_MODE);
        boolean startDocked = MODE_DOCKED.equals(requestedMode);
        boolean nextAllowDock = intent.getBooleanExtra(EXTRA_ALLOW_DOCK_MODE, startDocked);
        if (startDocked) {
            nextAllowDock = true;
        }
        boolean startWarmup = intent.getBooleanExtra(EXTRA_WARMUP, false) && !startDocked;
        boolean nextUseProxy = intent.getBooleanExtra(EXTRA_USE_PROXY, true);
        ProxyRouter.init(this);
        ProxyRouter.ensureWebViewPolicyForUrl(this, nextUrl, nextUseProxy);

        // If revealFromWarmupStatic arrived BEFORE this async startForegroundService intent ran,
        // honor the reveal immediately instead of getting stuck in invisible FLAG_NOT_TOUCHABLE warmup!
        long effectiveSeq = intentLaunchSeq > 0L ? intentLaunchSeq : sLaunchSeq;
        if (startWarmup && effectiveSeq > 0L && sPendingRevealSeq == effectiveSeq) {
            startWarmup = false;
            if (sPendingRevealHasMuted) {
                nextMuted = sPendingRevealMuted;
            }
            if (sPendingRevealPosMs >= 0 && !sPendingRevealSkipSeek) {
                startMs = sPendingRevealPosMs;
            }
        }

        if (intent.hasExtra(EXTRA_DOCK_W) && intent.getIntExtra(EXTRA_DOCK_W, 0) > 0) {
            dockX = intent.getIntExtra(EXTRA_DOCK_X, 0);
            dockY = intent.getIntExtra(EXTRA_DOCK_Y, 0);
            dockW = intent.getIntExtra(EXTRA_DOCK_W, 0);
            dockH = intent.getIntExtra(EXTRA_DOCK_H, 0);
            dockFullH = intent.getIntExtra(EXTRA_DOCK_FULL_H, dockH);
            dockOffsetY = intent.getIntExtra(EXTRA_DOCK_OFFSET_Y, 0);
            dockRadiusDp = intent.getIntExtra(EXTRA_DOCK_RADIUS_DP, 0);
            dockVisible = intent.getBooleanExtra(EXTRA_DOCK_VISIBLE, true);
        }

        // If the exact same stream is already alive with the same proxy policy, DO NOT reload — just update mode/state!
        boolean sameStreamAlive = sRunning && exoPlayer != null && nextUrl.equals(currentUrl) && currentUseProxy == nextUseProxy && sLastError.isEmpty();

        currentUrl = nextUrl;
        currentUseProxy = nextUseProxy;
        sCurrentUrl = nextUrl;
        currentStreamType = nextStreamType;
        currentTitle = nextTitle;
        isMuted = nextMuted;
        sMuted = nextMuted;
        allowDockMode = nextAllowDock;
        sAllowDockMode = nextAllowDock;
        activeLaunchSeq = effectiveSeq;
        isWarmingUp = startWarmup;
        sWarmingUp = startWarmup;
        isDismissing = false;
        isAppVisible = true;

        Map<String, String> headers = new HashMap<>();
        String referer = intent.getStringExtra(EXTRA_REFERER);
        String origin = intent.getStringExtra(EXTRA_ORIGIN);
        String pageUrlExtra = intent.getStringExtra(EXTRA_PAGE_URL);
        String ua = intent.getStringExtra(EXTRA_USER_AGENT);
        String cookie = intent.getStringExtra(EXTRA_COOKIE);
        currentPageUrl = (pageUrlExtra != null) ? pageUrlExtra.trim() : "";
        if (referer != null && !referer.trim().isEmpty()) headers.put("Referer", referer.trim());
        if (origin != null && !origin.trim().isEmpty()) {
            headers.put("Origin", origin.trim());
        } else if (referer != null && !referer.trim().isEmpty()) {
            try {
                URL refUrl = new URL(referer.trim());
                headers.put("Origin", refUrl.getProtocol() + "://" + refUrl.getAuthority());
            } catch (Exception ignored) {
            }
        }
        if (ua != null && !ua.trim().isEmpty()) headers.put("User-Agent", ua.trim());
        if (cookie != null && !cookie.trim().isEmpty()) headers.put("Cookie", cookie.trim());
        currentHeaders = headers;

        ensureMediaSession();
        promoteToForeground();
        ensureProxyStarted();

        if (rootView == null) {
            isDockedMode = startDocked && allowDockMode;
            sMode = isDockedMode ? MODE_DOCKED : MODE_OVERLAY;
            buildOverlayView(requestedWidthDp);
        } else {
            rootView.animate().cancel();
            rootView.setScaleX(1f);
            rootView.setScaleY(1f);
            if (titleView != null) titleView.setText(currentTitle);
            if (errorView != null) errorView.setVisibility(View.GONE);
            if (!sameStreamAlive && loadingSpinner != null && !isDockedMode && !isWarmingUp) {
                loadingSpinner.setVisibility(View.VISIBLE);
            }
            updateMuteButton();
            updatePlayPauseButton();
            updateRatioLabel();
            updateProgressBar();
        }

        sRunning = true;
        sRevealed = !isWarmingUp;
        if (isWarmingUp) {
            mainHandler.postDelayed(warmupWatchdogRunnable, WARMUP_WATCHDOG_MS);
        }
        mainHandler.removeCallbacks(positionSyncRunnable);
        mainHandler.postDelayed(positionSyncRunnable, 300L);

        if (sameStreamAlive) {
            if (isWarmingUp) {
                applyVolume();
                applyVisualChromeForCurrentMode(false);
                if (startMs > 0L && exoPlayer != null && Math.abs(exoPlayer.getCurrentPosition() - startMs) > 2200L) {
                    sFirstFrameRendered = false;
                    exoPlayer.seekTo(startMs);
                }
                if (exoPlayer != null && !exoPlayer.isPlaying()) {
                    exoPlayer.setPlayWhenReady(true);
                }
            } else {
                applyVolume();
                switchToMode((startDocked && allowDockMode) ? MODE_DOCKED : MODE_OVERLAY, requestedWidthDp, true);
            }
        } else {
            pendingSeekMs = startMs;
            sLastPositionMs = startMs;
            sDurationMs = 0L;
            sReady = false;
            sFirstFrameRendered = false;
            sPlaying = false;
            sLastError = "";
            sUsingWebViewRelay = false;
            lastProxyError = "";
            lastProxyTrace = "";
            playlistHasAes128 = false;
            hasPlayedSuccessfully = false;
            midPlaybackRecoveryCount = 0;
            lastRecoveryAtMs = 0L;
            liveWindowRetried = false;
            proxyHitCount.set(0);
            proxyIdToUrl.clear();
            proxyUrlToId.clear();
            proxyDetectedMimeByUrl.clear();

            isDockedMode = startDocked && allowDockMode;
            sMode = isDockedMode ? MODE_DOCKED : MODE_OVERLAY;
            applyVisualChromeForCurrentMode(isDockedMode);
            if (isDockedMode) {
                applyDockedBounds(dockX, dockY, dockW, dockH, dockFullH, dockOffsetY, dockRadiusDp, dockVisible, dockAlpha);
            }
            startExoPlayback();
        }
        refreshNotificationNow();
        return START_NOT_STICKY;
    }

    private void launchMainActivity() {
        try {
            Intent launch = new Intent(FloatingPipService.this, MainActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(launch);
        } catch (Exception ignored) {
        }
    }

    private void handleReturnToAppAction() {
        syncPlayerTelemetry();
        launchMainActivity();
        // ONLY dock seamlessly back when the host page actually runs the single-engine docked architecture!
        // In youtubeMode / dual-player mode (allowDockMode == false), docking would leave an untouchable
        // TYPE_APPLICATION_OVERLAY locked over the top-docked WebView player; dismiss cleanly instead so
        // the inline WebView player resumes seamlessly at sLastPositionMs!
        if (allowDockMode && dockW > 0 && dockH > 0) {
            switchToMode(MODE_DOCKED, 0, true);
        } else {
            dismissAndStop();
        }
    }

    // --- Single-engine seamless Docked <-> Overlay switching (0ms reload!) ---

    private void revealFromWarmupInternal(boolean hasMuted, boolean mutedVal, int positionMs, boolean skipSeek, long launchSeq) {
        if (launchSeq > 0L && activeLaunchSeq > 0L && launchSeq != activeLaunchSeq) {
            return;
        }
        mainHandler.removeCallbacks(warmupWatchdogRunnable);
        isWarmingUp = false;
        sWarmingUp = false;
        if (hasMuted) {
            isMuted = mutedVal;
            sMuted = mutedVal;
            updateMuteButton();
            updateRatioLabel();
        }
        applyVolume();
        if (!skipSeek && positionMs >= 0 && exoPlayer != null) {
            try {
                long cur = exoPlayer.getCurrentPosition();
                // Use generous 3.5s tolerance so large MP4s (e.g. 7GB+) NEVER suffer a surprise post-reveal Range re-seek pause!
                if (Math.abs(cur - positionMs) > 3500L) {
                    exoPlayer.seekTo(positionMs);
                }
                if (!exoPlayer.isPlaying()) {
                    exoPlayer.setPlayWhenReady(true);
                }
            } catch (Exception ignored) {
            }
        } else if (exoPlayer != null) {
            try {
                if (!exoPlayer.isPlaying()) {
                    exoPlayer.setPlayWhenReady(true);
                }
            } catch (Exception ignored) {
            }
        }
        switchToMode(MODE_OVERLAY, 0, true);
        refreshNotificationNow();
    }

    private void switchToMode(String targetMode, int requestedOverlayWidthDp, boolean animate) {
        if (rootView == null || wmParams == null || windowManager == null) return;
        cancelMorphAnimator();
        cancelSizeAnimator();
        mainHandler.removeCallbacks(warmupWatchdogRunnable);

        boolean toDocked = MODE_DOCKED.equals(targetMode);
        if (toDocked && !allowDockMode) {
            // Hard guard: never trap dual-player / youtubeMode in an untouchable top-docked overlay!
            syncPlayerTelemetry();
            dismissAndStop();
            return;
        }
        if (toDocked && (dockW <= 0 || dockH <= 0)) {
            return;
        }

        boolean wasWarmingUp = isWarmingUp;
        isWarmingUp = false;
        sWarmingUp = false;
        boolean wasDocked = isDockedMode;
        if (!wasDocked && toDocked) {
            // Remember where user placed the floating overlay window
            savedOverlayX = wmParams.x;
            savedOverlayY = wmParams.y;
            savedOverlayWidthPx = currentWidthPx;
            hasSavedOverlayRect = true;
        }

        isDockedMode = toDocked;
        sMode = toDocked ? MODE_DOCKED : MODE_OVERLAY;
        sRevealed = true;
        applyVolume();

        // If emerging from silent warmup with a known top-docked slot, morph directly out of that slot!
        if (!toDocked && wasWarmingUp && dockW > 4 && dockH > 4) {
            wmParams.x = dockX;
            wmParams.y = dockY;
            wmParams.width = dockW;
            wmParams.height = dockH;
            safeUpdateLayout();
        }

        final int startX = wmParams.x;
        final int startY = wmParams.y;
        final int startW = wmParams.width;
        final int startH = wmParams.height;

        if (toDocked) {
            applyVisualChromeForCurrentMode(true);
            final int endX = dockX;
            final int endY = dockY;
            final int endW = Math.max(1, dockW);
            final int endH = Math.max(1, dockH);

            // Atomic one-shot WindowManager snap (0ms relayout storm, 0 dropped frames on TextureView!)
            rootView.animate().cancel();
            rootView.setScaleX(1f);
            rootView.setScaleY(1f);
            rootView.setTranslationX(0f);
            rootView.setTranslationY(0f);
            applyDockedBounds(endX, endY, endW, endH, dockFullH, dockOffsetY, dockRadiusDp, dockVisible, dockAlpha);
            if (animate && wasDocked == false && isAppVisible && dockVisible && endW > 4 && endH > 4) {
                rootView.setAlpha(Math.min(dockAlpha, 0.9f));
                rootView.animate()
                        .alpha(dockAlpha)
                        .setDuration(110L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            }
            refreshNotificationNow();
        } else {
            // Popping out to Screen-Top Floating Overlay — ONE atomic layout commit + GPU-only settle!
            DisplayMetrics dm = getResources().getDisplayMetrics();
            int screenW = dm.widthPixels;
            int screenH = dm.heightPixels;
            int minSafeY = getStatusBarHeightPx() + dp(4);
            int desiredW = hasSavedOverlayRect && savedOverlayWidthPx >= dp(MIN_WIDTH_DP)
                    ? savedOverlayWidthPx
                    : (requestedOverlayWidthDp > 0 ? dp(requestedOverlayWidthDp) : dp(250));
            final int endW = Math.max(dp(MIN_WIDTH_DP), Math.min(getMaxAllowedWidthPx(), desiredW));
            final int endH = Math.max(dp(92), Math.round(endW / aspectRatio));
            int margin = dp(SAFE_MARGIN_DP);
            int maxSafeX = Math.max(margin, screenW - endW - margin);
            int maxSafeY = Math.max(minSafeY, screenH - endH - margin);
            final int endX = hasSavedOverlayRect
                    ? Math.max(margin, Math.min(maxSafeX, savedOverlayX))
                    : Math.max(margin, screenW - endW - dp(12));
            final int endY = hasSavedOverlayRect
                    ? Math.max(minSafeY, Math.min(maxSafeY, savedOverlayY))
                    : Math.max(minSafeY, screenH - endH - dp(104));

            currentWidthPx = endW;
            applyVisualChromeForCurrentMode(false);
            resetTextureFill();
            wmParams.x = endX;
            wmParams.y = endY;
            wmParams.width = endW;
            wmParams.height = endH;
            rootView.setVisibility(View.VISIBLE);
            safeUpdateLayout();
            updateRatioLabel();
            setHudVisible(true, true);

            rootView.animate().cancel();
            if (animate && (wasDocked || wasWarmingUp)) {
                rootView.setScaleX(0.94f);
                rootView.setScaleY(0.94f);
                rootView.setAlpha(wasWarmingUp ? 0.0f : 0.88f);
                rootView.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(140L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            } else {
                rootView.setScaleX(1f);
                rootView.setScaleY(1f);
                rootView.setAlpha(1f);
            }
            refreshNotificationNow();
        }
    }

    private void applyRootBackgroundCached(int fillColor, int strokeColor, int radiusDp) {
        if (rootView == null) return;
        int safeRadius = Math.max(0, radiusDp);
        if (lastBgFillColor == fillColor && lastBgStrokeColor == strokeColor && lastBgRadiusDp == safeRadius) {
            return;
        }
        lastBgFillColor = fillColor;
        lastBgStrokeColor = strokeColor;
        lastBgRadiusDp = safeRadius;
        rootView.setBackground(roundedBg(fillColor, strokeColor, safeRadius));
    }

    private void morphWindow(
            final int startX, final int startY, final int startW, final int startH,
            final int endX, final int endY, final int endW, final int endH,
            long durationMs,
            final Runnable onDone
    ) {
        cancelMorphAnimator();
        morphAnimator = ValueAnimator.ofFloat(0f, 1f);
        morphAnimator.setDuration(durationMs);
        morphAnimator.setInterpolator(new DecelerateInterpolator());
        morphAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                if (wmParams == null || rootView == null) return;
                float t = (Float) animation.getAnimatedValue();
                wmParams.x = Math.round(startX + (endX - startX) * t);
                wmParams.y = Math.round(startY + (endY - startY) * t);
                wmParams.width = Math.max(1, Math.round(startW + (endW - startW) * t));
                wmParams.height = Math.max(1, Math.round(startH + (endH - startH) * t));
                currentWidthPx = wmParams.width;
                safeUpdateLayout();
            }
        });
        morphAnimator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled = false;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (!cancelled && onDone != null) {
                    onDone.run();
                }
            }
        });
        morphAnimator.start();
    }

    private void cancelMorphAnimator() {
        if (morphAnimator != null) {
            morphAnimator.cancel();
            morphAnimator = null;
        }
    }

    private void cancelSizeAnimator() {
        if (sizeAnimator != null) {
            sizeAnimator.cancel();
            sizeAnimator = null;
        }
    }

    private void applyVisualChromeForCurrentMode(boolean docked) {
        if (rootView == null || wmParams == null) return;
        if (isWarmingUp) {
            wmParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            rootView.setAlpha(0f);
            if (hudLayer != null) {
                hudLayer.animate().cancel();
                hudLayer.setAlpha(0f);
                hudLayer.setVisibility(View.GONE);
            }
            if (progressBar != null) progressBar.setVisibility(View.GONE);
            if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);
            if (errorView != null) errorView.setVisibility(View.GONE);
            mainHandler.removeCallbacks(hideHudRunnable);
            safeUpdateLayout();
            return;
        }
        if (docked) {
            wmParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            int safeDockRadius = Math.max(0, dockRadiusDp);
            int dockedStroke = safeDockRadius >= 8 ? Color.parseColor("#38FFFFFF") : Color.TRANSPARENT;
            applyRootBackgroundCached(Color.BLACK, dockedStroke, safeDockRadius);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                int targetElevDp = safeDockRadius >= 8 ? 10 : 0;
                if (lastDockedElevationDp != targetElevDp) {
                    lastDockedElevationDp = targetElevDp;
                    rootView.setElevation(dp(targetElevDp));
                }
                rootView.setClipToOutline(true);
            }
            if (hudLayer != null) {
                hudLayer.animate().cancel();
                hudLayer.setAlpha(0f);
                hudLayer.setVisibility(View.GONE);
            }
            if (progressBar != null) {
                progressBar.setVisibility(View.GONE);
            }
            if (loadingSpinner != null) {
                loadingSpinner.setVisibility(View.GONE);
            }
            if (errorView != null) {
                errorView.setVisibility(View.GONE);
            }
            mainHandler.removeCallbacks(hideHudRunnable);
        } else {
            wmParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            applyRootBackgroundCached(Color.BLACK, Color.parseColor("#40FFFFFF"), 14);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                lastDockedElevationDp = -1;
                rootView.setElevation(dp(14));
                rootView.setClipToOutline(true);
            }
            if (progressBar != null) {
                progressBar.setVisibility(View.VISIBLE);
            }
            if (loadingSpinner != null) {
                loadingSpinner.setVisibility((!sReady && !hasPlayedSuccessfully && sLastError.isEmpty()) ? View.VISIBLE : View.GONE);
            }
            if (errorView != null && !sLastError.isEmpty()) {
                errorView.setText("无法播放：" + sLastError + "\n点右上角返回应用观看");
                errorView.setVisibility(View.VISIBLE);
            }
        }
        updateSubtitleTypography();
        safeUpdateLayout();
    }

    private void resetTextureFill() {
        if (textureView == null) return;
        ViewGroup.LayoutParams lp = textureView.getLayoutParams();
        if (lp != null && lp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            textureView.setLayoutParams(lp);
        }
        if (textureView.getTranslationY() != 0f) {
            textureView.setTranslationY(0f);
        }
    }

    private void applyDockedBounds(
            int x, int y, int width, int height,
            int fullHeight, int offsetY, int radiusDp, boolean visible
    ) {
        applyDockedBounds(x, y, width, height, fullHeight, offsetY, radiusDp, visible, dockAlpha);
    }

    private void applyDockedBounds(
            int x, int y, int width, int height,
            int fullHeight, int offsetY, int radiusDp, boolean visible, float alpha
    ) {
        dockX = x;
        dockY = y;
        dockW = width;
        dockH = height;
        dockFullH = fullHeight > 0 ? fullHeight : height;
        dockOffsetY = offsetY;
        dockRadiusDp = Math.max(0, radiusDp);
        dockVisible = visible;
        float clampedAlpha = Float.isNaN(alpha) ? 1f : Math.max(0f, Math.min(1f, alpha));
        dockAlpha = clampedAlpha;

        if (!isDockedMode || !allowDockMode || rootView == null || wmParams == null) return;
        if (morphAnimator != null && morphAnimator.isRunning()) return;

        boolean showNow = visible && isAppVisible && width > 4 && height > 4 && clampedAlpha > 0.01f;
        if (!showNow) {
            rootView.setVisibility(View.GONE);
            rootView.setAlpha(0f);
            wmParams.x = 0;
            wmParams.y = 0;
            wmParams.width = 1;
            wmParams.height = 1;
            safeUpdateLayout();
            return;
        }

        if (Math.abs(rootView.getAlpha() - clampedAlpha) > 0.01f) {
            rootView.setAlpha(clampedAlpha);
        }
        rootView.setVisibility(View.VISIBLE);
        int safeRadius = Math.max(0, radiusDp);
        int dockedStroke = safeRadius >= 8 ? Color.parseColor("#38FFFFFF") : Color.TRANSPARENT;
        applyRootBackgroundCached(Color.BLACK, dockedStroke, safeRadius);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            int targetElevDp = safeRadius >= 8 ? 10 : 0;
            if (lastDockedElevationDp != targetElevDp) {
                lastDockedElevationDp = targetElevDp;
                rootView.setElevation(dp(targetElevDp));
            }
            rootView.setClipToOutline(true);
        }
        if (textureView != null) {
            ViewGroup.LayoutParams lp = textureView.getLayoutParams();
            int targetTexH = Math.max(height, dockFullH);
            if (lp != null && lp.height != targetTexH) {
                lp.height = targetTexH;
                textureView.setLayoutParams(lp);
            }
            if (Math.abs(textureView.getTranslationY() - offsetY) > 0.5f) {
                textureView.setTranslationY(offsetY);
            }
        }
        wmParams.x = x;
        wmParams.y = y;
        wmParams.width = width;
        wmParams.height = height;
        currentWidthPx = width;
        safeUpdateLayout();
    }

    private void handleAppVisibilityChanged(boolean visible) {
        isAppVisible = visible;
        if (rootView == null || wmParams == null) return;
        if (!isDockedMode) {
            // Re-entering app while in desktop floating mode MUST keep overlay 100% interactive & visible!
            if (visible && !isWarmingUp && !isDismissing) {
                wmParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                rootView.setVisibility(View.VISIBLE);
                if (rootView.getAlpha() < 0.98f) {
                    rootView.animate().cancel();
                    rootView.setAlpha(1f);
                }
                clampAndUpdatePosition(wmParams.x, wmParams.y);
            }
            return;
        }
        if (!allowDockMode) {
            // Defensive self-heal: never allow a stray docked window when single-engine dock is inactive
            dismissAndStop();
            return;
        }
        if (!visible) {
            // Hide docked window immediately when app loses focus (Recents/drawer/home/sub-activity);
            // overlay mode keeps floating above all apps!
            rootView.setVisibility(View.GONE);
            rootView.setAlpha(0f);
            wmParams.width = 1;
            wmParams.height = 1;
            safeUpdateLayout();
        } else {
            applyDockedBounds(dockX, dockY, dockW, dockH, dockFullH, dockOffsetY, dockRadiusDp, dockVisible, dockAlpha);
        }
    }

    private void handlePlaybackControl(String action, long positionMs) {
        if (exoPlayer == null) return;
        if ("play".equals(action)) {
            if (subtitleSyncPrebuffering) {
                finishNativeSyncPrebuffer(false);
            }
            exoPlayer.play();
        } else if ("pause".equals(action)) {
            if (subtitleSyncPrebuffering) {
                finishNativeSyncPrebuffer(false);
            }
            exoPlayer.pause();
        } else if ("toggle".equals(action)) {
            togglePlayPause();
        } else if ("seek".equals(action) && positionMs >= 0L) {
            final long targetMs = positionMs;
            seekGuardTargetMs = targetMs;
            seekGuardUntilMs = System.currentTimeMillis() + 1400L;
            sLastPositionMs = targetMs;
            if (pendingSeekRunnable != null) {
                mainHandler.removeCallbacks(pendingSeekRunnable);
                pendingSeekRunnable = null;
            }
            long now = System.currentTimeMillis();
            long elapsed = now - lastSeekDispatchAtMs;
            if (elapsed >= 90L) {
                lastSeekDispatchAtMs = now;
                if (isWarmingUp) sFirstFrameRendered = false;
                exoPlayer.seekTo(targetMs);
                onMainPlayerSeeked(targetMs);
                updateProgressBar();
            } else {
                pendingSeekRunnable = new Runnable() {
                    @Override
                    public void run() {
                        pendingSeekRunnable = null;
                        if (exoPlayer != null) {
                            lastSeekDispatchAtMs = System.currentTimeMillis();
                            seekGuardTargetMs = targetMs;
                            seekGuardUntilMs = lastSeekDispatchAtMs + 1400L;
                            if (isWarmingUp) sFirstFrameRendered = false;
                            exoPlayer.seekTo(targetMs);
                            onMainPlayerSeeked(targetMs);
                            sLastPositionMs = targetMs;
                            updateProgressBar();
                        }
                    }
                };
                mainHandler.postDelayed(pendingSeekRunnable, 90L - elapsed);
            }
        }
        syncPlayerTelemetry();
        updatePlayPauseButton();
        refreshNotificationNow();
    }

    private void dismissAndStop() {
        if (isDismissing) return;
        isDismissing = true;
        mainHandler.removeCallbacks(warmupWatchdogRunnable);
        cancelMorphAnimator();
        cancelSizeAnimator();
        if (rootView == null || isDockedMode || (!isAppVisible && rootView.getAlpha() < 0.1f)) {
            stopSelfClean();
            return;
        }
        mainHandler.removeCallbacks(hideHudRunnable);
        rootView.animate().cancel();
        rootView.animate()
                .alpha(0f)
                .scaleX(0.93f)
                .scaleY(0.93f)
                .setDuration(150L)
                .setInterpolator(new AccelerateInterpolator())
                .setListener(new AnimatorListenerAdapter() {
                    private boolean cancelled = false;

                    @Override
                    public void onAnimationCancel(Animator animation) {
                        cancelled = true;
                    }

                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (!cancelled && isDismissing) {
                            stopSelfClean();
                        }
                    }
                })
                .start();
        mainHandler.removeCallbacks(dismissFallbackRunnable);
        mainHandler.postDelayed(dismissFallbackRunnable, 260L);
    }

    private void setMutedInternal(boolean muted) {
        isMuted = muted;
        sMuted = muted;
        applyVolume();
        updateMuteButton();
        updateRatioLabel();
        refreshNotificationNow();
    }

    private void syncPlayerTelemetry() {
        if (exoPlayer == null) return;
        try {
            int pbState = exoPlayer.getPlaybackState();
            sBuffering = (pbState == Player.STATE_BUFFERING);
            long pos = exoPlayer.getCurrentPosition();
            long guardTarget = seekGuardTargetMs;
            if (guardTarget >= 0L) {
                long now = System.currentTimeMillis();
                if (now < seekGuardUntilMs) {
                    if (pbState == Player.STATE_READY && pos >= 0L && Math.abs(pos - guardTarget) < 3500L) {
                        seekGuardTargetMs = -1L;
                        sLastPositionMs = pos;
                    } else {
                        sLastPositionMs = guardTarget;
                    }
                } else {
                    seekGuardTargetMs = -1L;
                    if (pos >= 0L) sLastPositionMs = pos;
                }
            } else if (pos >= 0L) {
                sLastPositionMs = pos;
            }
            long dur = exoPlayer.getDuration();
            if (dur <= 0L || dur == C.TIME_UNSET) {
                Timeline tl = exoPlayer.getCurrentTimeline();
                if (!tl.isEmpty()) {
                    int idx = exoPlayer.getCurrentMediaItemIndex();
                    if (idx >= 0 && idx < tl.getWindowCount()) {
                        Timeline.Window win = new Timeline.Window();
                        tl.getWindow(idx, win);
                        long winDur = win.getDurationMs();
                        if (winDur > 0L && winDur != C.TIME_UNSET) {
                            dur = winDur;
                        }
                    }
                }
            }
            if (dur > 0L && dur != C.TIME_UNSET) sDurationMs = dur;
            sPlaying = exoPlayer.isPlaying();
        } catch (Exception ignored) {
        }
    }

    private void updateProgressBar() {
        if (progressBar == null || exoPlayer == null || isDockedMode) return;
        try {
            long dur = exoPlayer.getDuration();
            if (dur <= 0L || dur == C.TIME_UNSET) {
                dur = sDurationMs;
            }
            long guardTarget = seekGuardTargetMs;
            long pos = (guardTarget >= 0L && System.currentTimeMillis() < seekGuardUntilMs)
                    ? guardTarget
                    : exoPlayer.getCurrentPosition();
            if (dur > 0L && dur != C.TIME_UNSET && pos >= 0L) {
                int pct = (int) Math.max(0L, Math.min(1000L, Math.round(pos * 1000.0 / dur)));
                progressBar.setProgress(pct);
            }
        } catch (Exception ignored) {
        }
    }

    // --- Hardened Ephemeral Local Loopback Proxy ---

    private synchronized void ensureProxyStarted() {
        if (proxyActive && proxyServer != null && !proxyServer.isClosed()) {
            return;
        }
        stopProxy();
        try {
            proxyToken = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            proxyServer = new ServerSocket(0, 48, InetAddress.getByName("127.0.0.1"));
            proxyPort = proxyServer.getLocalPort();
            proxyExecutor = Executors.newCachedThreadPool();
            proxyActive = true;

            proxyAcceptThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (proxyActive) {
                        try {
                            final Socket socket = proxyServer.accept();
                            ExecutorService exec = proxyExecutor;
                            if (exec != null && !exec.isShutdown()) {
                                exec.submit(new Runnable() {
                                    @Override
                                    public void run() {
                                        handleProxyClient(socket);
                                    }
                                });
                            } else {
                                safeClose(socket);
                            }
                        } catch (IOException e) {
                            if (!proxyActive) break;
                        }
                    }
                }
            }, "FloatingPipProxy");
            proxyAcceptThread.setDaemon(true);
            proxyAcceptThread.start();
        } catch (Exception e) {
            lastProxyError = "本地转发启动失败";
            stopProxy();
        }
    }

    private synchronized WebViewStreamRelay getOrCreateStreamRelay() {
        if (streamRelay == null) {
            streamRelay = new WebViewStreamRelay(this);
        }
        return streamRelay;
    }

    private synchronized void stopProxy() {
        proxyActive = false;
        if (proxyServer != null) {
            try {
                proxyServer.close();
            } catch (Exception ignored) {
            }
            proxyServer = null;
        }
        if (proxyExecutor != null) {
            proxyExecutor.shutdownNow();
            proxyExecutor = null;
        }
        if (streamRelay != null) {
            streamRelay.destroy();
            streamRelay = null;
        }
        proxyAcceptThread = null;
        proxyPort = 0;
        proxyIdToUrl.clear();
        proxyUrlToId.clear();
        proxyDetectedMimeByUrl.clear();
        sPtsSeekMapCache.clear();
        clearProxyResponseCache();
    }

    private void clearProxyResponseCache() {
        synchronized (proxyCacheLock) {
            proxyResponseCache.clear();
            proxyCacheTotalBytes = 0L;
        }
    }

    private byte[] getProxyCachedResponse(String key) {
        long now = System.currentTimeMillis();
        synchronized (proxyCacheLock) {
            ProxyCacheEntry entry = proxyResponseCache.get(key);
            if (entry == null) return null;
            if (now > entry.expiresAtMs) {
                proxyResponseCache.remove(key);
                proxyCacheTotalBytes = Math.max(0L, proxyCacheTotalBytes - entry.data.length);
                return null;
            }
            return entry.data;
        }
    }

    private void putProxyCachedResponse(String key, byte[] raw, long ttlMs) {
        if (key == null || raw == null || raw.length < 32 || raw.length > PROXY_CACHE_MAX_ENTRY_BYTES) {
            return;
        }
        // Only cache HTTP 200 or 206 responses
        if (raw.length < 12) return;
        String prefix = new String(raw, 0, Math.min(16, raw.length), StandardCharsets.US_ASCII);
        if (!prefix.startsWith("HTTP/1.1 200") && !prefix.startsWith("HTTP/1.1 206")) {
            return;
        }
        long expiresAt = System.currentTimeMillis() + ttlMs;
        synchronized (proxyCacheLock) {
            ProxyCacheEntry prev = proxyResponseCache.remove(key);
            if (prev != null) {
                proxyCacheTotalBytes = Math.max(0L, proxyCacheTotalBytes - prev.data.length);
            }
            proxyResponseCache.put(key, new ProxyCacheEntry(raw, expiresAt));
            proxyCacheTotalBytes += raw.length;
            while (proxyResponseCache.size() > PROXY_CACHE_MAX_ENTRIES
                    || proxyCacheTotalBytes > PROXY_CACHE_MAX_TOTAL_BYTES) {
                Iterator<Map.Entry<String, ProxyCacheEntry>> it = proxyResponseCache.entrySet().iterator();
                if (!it.hasNext()) break;
                Map.Entry<String, ProxyCacheEntry> eldest = it.next();
                proxyCacheTotalBytes = Math.max(0L, proxyCacheTotalBytes - eldest.getValue().data.length);
                it.remove();
            }
        }
    }

    private String registerProxyUrl(String targetUrl, String fileName) {
        String id = proxyUrlToId.get(targetUrl);
        if (id == null) {
            id = String.valueOf(proxyIdGen.getAndIncrement());
            proxyUrlToId.put(targetUrl, id);
            proxyIdToUrl.put(id, targetUrl);
        }
        return "http://127.0.0.1:" + proxyPort + "/" + proxyToken + "/" + id + "/" + fileName;
    }

    private static String readAsciiLine(InputStream in) throws IOException {
        ByteArrayOutputStream lineBuf = new ByteArrayOutputStream(128);
        int b;
        boolean sawAny = false;
        while ((b = in.read()) != -1) {
            sawAny = true;
            if (b == '\n') break;
            if (b != '\r' && lineBuf.size() < 16384) {
                lineBuf.write(b);
            }
        }
        if (!sawAny) return null;
        return new String(lineBuf.toByteArray(), StandardCharsets.US_ASCII);
    }

    private void handleProxyClient(Socket socket) {
        try {
            socket.setSoTimeout(35000);
            try {
                socket.setTcpNoDelay(true);
                socket.setSendBufferSize(256 * 1024);
            } catch (Exception ignored) {
            }
            BufferedInputStream sockIn = new BufferedInputStream(socket.getInputStream(), 16384);
            String requestLine = readAsciiLine(sockIn);
            if (requestLine == null || requestLine.isEmpty()) {
                safeClose(socket);
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                safeClose(socket);
                return;
            }
            String method = parts[0].toUpperCase(Locale.US);
            String rawPath = parts[1];

            Map<String, String> reqHeaders = new HashMap<>();
            String line;
            while ((line = readAsciiLine(sockIn)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String name = line.substring(0, colon).trim().toLowerCase(Locale.US);
                    reqHeaders.put(name, line.substring(colon + 1).trim());
                }
            }

            OutputStream out = new BufferedOutputStream(socket.getOutputStream(), 65536);
            String expectedPrefix = "/" + proxyToken + "/";
            if (!rawPath.startsWith(expectedPrefix)) {
                writeSimpleError(out, 403, "Forbidden");
                return;
            }

            int qIdx = rawPath.indexOf('?');
            String pathOnly = qIdx >= 0 ? rawPath.substring(0, qIdx) : rawPath;
            String rest = pathOnly.substring(expectedPrefix.length());
            String reqOrigin = reqHeaders.get("origin");
            String allowOrigin = (reqOrigin != null && !reqOrigin.isEmpty()) ? reqOrigin : "*";

            if ("OPTIONS".equals(method)) {
                String hdr = "HTTP/1.1 204 No Content\r\n"
                        + "Access-Control-Allow-Origin: " + allowOrigin + "\r\n"
                        + "Access-Control-Allow-Methods: POST, GET, HEAD, OPTIONS\r\n"
                        + "Access-Control-Allow-Headers: Content-Type, X-SF-Status, X-SF-CT, X-SF-Final-Url, X-SF-CR, X-SF-AR, X-SF-Err\r\n"
                        + "Access-Control-Allow-Private-Network: true\r\n"
                        + "Access-Control-Max-Age: 600\r\n"
                        + "Content-Length: 0\r\n"
                        + "Connection: close\r\n\r\n";
                out.write(hdr.getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }

            if ("POST".equals(method) && rest.startsWith("relay/")) {
                String reqId = rest.substring("relay/".length());
                int contentLen = 0;
                String clStr = reqHeaders.get("content-length");
                if (clStr != null && !clStr.isEmpty()) {
                    try {
                        contentLen = Integer.parseInt(clStr);
                    } catch (Exception ignored) {
                        contentLen = 0;
                    }
                }
                if (contentLen < 0 || contentLen > 32 * 1024 * 1024) {
                    writeSimpleError(out, 413, "Payload Too Large");
                    return;
                }
                byte[] body = new byte[contentLen];
                int readTotal = 0;
                while (readTotal < contentLen) {
                    int n = sockIn.read(body, readTotal, contentLen - readTotal);
                    if (n == -1) break;
                    readTotal += n;
                }
                if (readTotal < contentLen) {
                    byte[] trimmed = new byte[readTotal];
                    System.arraycopy(body, 0, trimmed, 0, readTotal);
                    body = trimmed;
                }
                int relayStatus = 0;
                String stStr = reqHeaders.get("x-sf-status");
                if (stStr != null && !stStr.isEmpty()) {
                    try {
                        relayStatus = Integer.parseInt(stStr);
                    } catch (Exception ignored) {
                    }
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
                out.write(okHdr.getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }

            if (!"GET".equals(method) && !"HEAD".equals(method)) {
                writeSimpleError(out, 405, "Method Not Allowed");
                return;
            }

            String rangeHeader = reqHeaders.get("range");
            int slashIdx = rest.indexOf('/');
            String id = slashIdx >= 0 ? rest.substring(0, slashIdx) : "";
            String fileName = slashIdx >= 0 ? rest.substring(slashIdx + 1) : "";
            String lowerName = fileName.toLowerCase(Locale.US);

            String targetUrl = proxyIdToUrl.get(id);
            if (targetUrl == null || !isAllowedHttpUrl(targetUrl)) {
                writeSimpleError(out, 404, "Unknown stream id");
                return;
            }

            proxyHitCount.incrementAndGet();
            boolean isPlaylistReq = lowerName.endsWith(".m3u8");
            boolean isKeyReq = lowerName.endsWith(".bin");
            boolean isTsReq = lowerName.endsWith(".ts");
            boolean isProgressiveVideo = lowerName.endsWith(".mp4")
                    || lowerName.endsWith(".mkv")
                    || lowerName.endsWith(".webm")
                    || lowerName.endsWith(".media");
            // Never forward Range probes for playlists/keys, and strip tiny 1-byte Range probes on .ts
            // so disguised segments (font/woff, image/png, BMP-TS, etc.) always get cleanly sniffed/unwrapped.
            String effectiveRange = (isPlaylistReq || isKeyReq || (isTsReq && isTinyProbeRange(rangeHeader)))
                    ? null
                    : rangeHeader;
            boolean isHeadReq = "HEAD".equals(method);
            // Never cache/tee-capture progressive MP4/MKV/WebM streams (avoids 3.5MB RAM churn on every Range seek of multi-GB files!)
            String cacheKey = (!isHeadReq && !isProgressiveVideo)
                    ? (id + "|" + (effectiveRange != null ? effectiveRange : ""))
                    : null;
            if (cacheKey != null) {
                byte[] cached = getProxyCachedResponse(cacheKey);
                if (cached != null) {
                    out.write(cached);
                    out.flush();
                    return;
                }
            }
            if (cacheKey != null && (isPlaylistReq || isKeyReq || isTsReq)) {
                TeeCaptureOutputStream tee = new TeeCaptureOutputStream(out, PROXY_CACHE_MAX_ENTRY_BYTES);
                forwardUpstream(targetUrl, fileName, effectiveRange, false, tee);
                byte[] captured = tee.getCapturedOrNull();
                if (captured != null) {
                    long ttlMs = isPlaylistReq ? 8000L : 120000L;
                    putProxyCachedResponse(cacheKey, captured, ttlMs);
                }
            } else {
                forwardUpstream(targetUrl, fileName, effectiveRange, isHeadReq, out);
            }
        } catch (Exception ignored) {
        } finally {
            safeClose(socket);
        }
    }

    private static boolean isTinyProbeRange(String rangeHeader) {
        if (rangeHeader == null || rangeHeader.isEmpty()) return false;
        Matcher m = RANGE_BYTES_PATTERN.matcher(rangeHeader);
        if (!m.find()) return false;
        try {
            long start = Long.parseLong(m.group(1));
            String endStr = m.group(2);
            if (endStr != null && !endStr.isEmpty()) {
                long end = Long.parseLong(endStr);
                return end >= start && (end - start) <= 4L;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private String resolveRelayBaseUrl(String targetUrl) {
        String streamHost = "";
        String streamOrigin = "";
        try {
            URL su = new URL(targetUrl);
            streamHost = su.getHost() != null ? su.getHost().toLowerCase(Locale.US) : "";
            streamOrigin = su.getProtocol() + "://" + su.getAuthority() + "/";
        } catch (Exception ignored) {
        }
        String[] candidates = new String[]{
                currentHeaders.get("Origin"),
                currentHeaders.get("Referer"),
                currentPageUrl
        };
        for (String cand : candidates) {
            if (cand == null || cand.trim().isEmpty()) continue;
            try {
                URL cu = new URL(cand.trim());
                String host = cu.getHost() != null ? cu.getHost().toLowerCase(Locale.US) : "";
                if (!host.isEmpty() && !host.equals(streamHost)) {
                    return cu.getProtocol() + "://" + cu.getAuthority() + "/";
                }
            } catch (Exception ignored) {
            }
        }
        return !streamOrigin.isEmpty() ? streamOrigin : "https://localhost/";
    }

    private void forwardViaWebViewRelay(
            String initialUrl,
            String hostKey,
            String fileName,
            String rangeHeader,
            boolean headOnly,
            OutputStream out
    ) throws IOException {
        WebViewStreamRelay relay = getOrCreateStreamRelay();
        String reqId = relay.allocateRequestId();
        String relayPostUrl = (proxyActive && proxyPort > 0)
                ? ("http://127.0.0.1:" + proxyPort + "/" + proxyToken + "/relay/" + reqId)
                : "";
        String baseOriginUrl = resolveRelayBaseUrl(initialUrl);
        String ua = currentHeaders.get("User-Agent");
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
            lastProxyError = "浏览器内核代理无响应";
            lastProxyTrace = "wv-null@" + fileName;
            writeSimpleError(out, 502, "WebView relay unavailable");
            return;
        }
        int status = wv.status;
        if (status < 200 || status >= 400) {
            lastProxyError = (status == 403 || status == 503)
                    ? "CDN/Cloudflare 拦截直连 (内核 HTTP " + status + ")"
                    : (status > 0 ? "CDN HTTP " + status : "浏览器内核拉流失败" + (!wv.error.isEmpty() ? " (" + wv.error + ")" : ""));
            lastProxyTrace = "wv" + status + "@" + fileName;
            writeSimpleError(out, status >= 400 ? status : 502, "WebView relay HTTP " + status);
            return;
        }

        byte[] body = wv.body != null ? wv.body : new byte[0];
        String contentType = wv.contentType != null ? wv.contentType : "";
        String lowerCt = contentType.toLowerCase(Locale.US);
        String lowerName = fileName != null ? fileName.toLowerCase(Locale.US) : "";
        String finalUrl = (wv.finalUrl != null && !wv.finalUrl.isEmpty()) ? wv.finalUrl : initialUrl;

        if (lowerCt.contains("text/html") || lowerCt.contains("application/xhtml")) {
            lastProxyError = "上游返回 HTML 拦截页";
            lastProxyTrace = "wv-html@" + fileName;
            writeSimpleError(out, 502, "HTML error response");
            return;
        }
        if (body.length == 0) {
            lastProxyError = "上游返回空内容";
            lastProxyTrace = "wv-empty@" + fileName;
            writeSimpleError(out, 502, "Empty upstream body");
            return;
        }
        if (looksLikeHtmlBytes(body, body.length)) {
            lastProxyError = "分片返回 HTML 报错页";
            lastProxyTrace = "wv-htmlbody@" + fileName;
            writeSimpleError(out, 502, "HTML snippet response");
            return;
        }

        if (!hostKey.isEmpty()) {
            webviewRelayHosts.add(hostKey);
        }
        sUsingWebViewRelay = true;
        lastProxyError = "";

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
            hdr.append("Connection: close\r\n\r\n");
            out.write(hdr.toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();
            return;
        }

        boolean urlLooksM3u8 = finalUrl.toLowerCase(Locale.US).contains(".m3u8") || lowerName.endsWith(".m3u8");
        boolean ctLooksM3u8 = lowerCt.contains("mpegurl") || lowerCt.contains("x-mpegurl");
        boolean bodyLooksM3u8 = startsWithExtM3u(body, body.length);

        if (bodyLooksM3u8 || (ctLooksM3u8 && !isBinaryMediaMagic(body, body.length)) || (urlLooksM3u8 && body[0] == '#')) {
            String rawPlaylist = new String(body, StandardCharsets.UTF_8);
            String rewritten = rewriteM3u8Playlist(rawPlaylist, finalUrl);
            byte[] outBytes = rewritten.getBytes(StandardCharsets.UTF_8);
            lastProxyTrace = "wv" + status + ",m3u8," + outBytes.length + "B";
            String hdr = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/vnd.apple.mpegurl\r\n"
                    + "Content-Length: " + outBytes.length + "\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(hdr.getBytes(StandardCharsets.US_ASCII));
            out.write(outBytes);
            out.flush();
            return;
        }

        int scanLen = Math.min(body.length, 16384);
        int stripOffset = (lowerName.endsWith(".bin") || playlistHasAes128)
                ? 0
                : findWrappedTsOffset(body, scanLen, lowerName.endsWith(".ts"));
        if (lowerName.endsWith(".ts") && !playlistHasAes128 && looksLikeNonMediaTextError(body, stripOffset, scanLen)) {
            lastProxyError = "分片返回异常文本数据";
            lastProxyTrace = "wv-textseg@" + fileName;
            writeSimpleError(out, 502, "Non-media text segment");
            return;
        }
        int outLen = Math.max(0, body.length - stripOffset);
        String resolvedCt = lowerName.endsWith(".bin")
                ? "application/octet-stream"
                : resolveMediaContentType(body, stripOffset, scanLen, lowerCt, finalUrl, lowerName);
        int effectiveStatus = (stripOffset > 0 && status == 206) ? 200 : status;
        lastProxyTrace = "wv" + effectiveStatus + "," + resolvedCt + "," + outLen + "B";

        StringBuilder hdr = new StringBuilder();
        hdr.append("HTTP/1.1 ").append(effectiveStatus).append(effectiveStatus == 206 ? " Partial Content\r\n" : " OK\r\n");
        hdr.append("Content-Type: ").append(resolvedCt).append("\r\n");
        hdr.append("Content-Length: ").append(outLen).append("\r\n");
        if (stripOffset == 0 && effectiveStatus == 206) {
            if (wv.contentRange != null && !wv.contentRange.isEmpty()) {
                hdr.append("Content-Range: ").append(wv.contentRange).append("\r\n");
            }
        }
        if (stripOffset == 0 && wv.acceptRanges != null && !wv.acceptRanges.isEmpty()) {
            hdr.append("Accept-Ranges: ").append(wv.acceptRanges).append("\r\n");
        }
        hdr.append("Connection: close\r\n\r\n");
        out.write(hdr.toString().getBytes(StandardCharsets.US_ASCII));
        out.write(body, stripOffset, outLen);
        out.flush();
    }

    private void forwardUpstream(String initialUrl, String fileName, String rangeHeader, boolean headOnly, OutputStream out) throws IOException {
        String hostKey = "";
        try {
            URL u = new URL(initialUrl);
            if (u.getHost() != null) hostKey = u.getHost().toLowerCase(Locale.US);
        } catch (Exception ignored) {
        }

        // Avoid spurious HTTP 206 chunked responses on trivial open-ended Range: bytes=0- for HLS segments
        String effectiveRange = rangeHeader;
        if (effectiveRange != null && "bytes=0-".equalsIgnoreCase(effectiveRange.trim())
                && fileName != null && (fileName.endsWith(".ts") || fileName.endsWith(".m3u8") || fileName.endsWith(".bin"))) {
            effectiveRange = null;
        }

        // Fast-path: hosts previously verified to require Chromium Blink TLS/HTTP2 skip HttpURLConnection 403 retries
        if (!hostKey.isEmpty() && webviewRelayHosts.contains(hostKey)) {
            forwardViaWebViewRelay(initialUrl, hostKey, fileName, effectiveRange, headOnly, out);
            return;
        }

        Integer learnedMode = !hostKey.isEmpty() ? winningHeaderModeByHost.get(hostKey) : null;
        int startMode = (learnedMode != null && learnedMode >= 0 && learnedMode <= 6) ? learnedMode : 0;

        HttpResult res = openUpstreamWithMode(initialUrl, effectiveRange, startMode);
        if (res == null || res.conn == null) {
            lastProxyError = "上游连接超时";
            lastProxyTrace = "err@" + fileName;
            writeSimpleError(out, 502, "Upstream failed");
            return;
        }

        boolean triedAllModes = false;
        if (res.status == 400 || res.status == 403) {
            triedAllModes = true;
            for (int mode = 0; mode <= 6; mode++) {
                if (mode == startMode) continue;
                HttpResult retry = openUpstreamWithMode(initialUrl, effectiveRange, mode);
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

        // Escalate 403/503 (Cloudflare TLS/JA3/HTTP2 fingerprint blocks) to real Chromium WebView relay!
        if (res.status == 403 || res.status == 503) {
            drainAndDisconnect(res.conn);
            forwardViaWebViewRelay(initialUrl, hostKey, fileName, effectiveRange, headOnly, out);
            return;
        }

        HttpURLConnection conn = res.conn;
        try {
            int status = res.status;
            String finalUrl = res.finalUrl;
            String contentType = conn.getContentType();
            if (contentType == null) contentType = "";
            String lowerCt = contentType.toLowerCase(Locale.US);
            String lowerName = fileName != null ? fileName.toLowerCase(Locale.US) : "";

            if (status < 200 || status >= 400) {
                boolean isCfBlock = (status == 403 || status == 503) && looksLikeCloudflareBlock(conn);
                lastProxyError = isCfBlock
                        ? "CDN/Cloudflare 拦截直连 (HTTP " + status + ")"
                        : "CDN HTTP " + status;
                lastProxyTrace = (triedAllModes ? status + "(m0-6)@" : status + "@") + fileName;
                writeSimpleError(out, status >= 400 ? status : 502, "Upstream HTTP " + status);
                return;
            }

            if (lowerCt.contains("text/html") || lowerCt.contains("application/xhtml")) {
                lastProxyError = "上游返回 HTML 拦截页";
                lastProxyTrace = "html@" + fileName;
                writeSimpleError(out, 502, "HTML error response");
                return;
            }

            if (headOnly) {
                long len = getContentLengthCompat(conn);
                String cachedHeadCt = proxyDetectedMimeByUrl.get(initialUrl);
                String headCt = (cachedHeadCt != null && !cachedHeadCt.isEmpty())
                        ? cachedHeadCt
                        : lowerName.endsWith(".m3u8")
                                ? "application/vnd.apple.mpegurl"
                                : lowerName.endsWith(".ts")
                                        ? "video/mp2t"
                                        : (lowerName.endsWith(".mp4") || lowerName.endsWith(".m4s"))
                                                ? "video/mp4"
                                                : (contentType.isEmpty() ? "application/octet-stream" : contentType);
                StringBuilder hdr = new StringBuilder();
                hdr.append("HTTP/1.1 ").append(status).append(status == 206 ? " Partial Content\r\n" : " OK\r\n");
                hdr.append("Content-Type: ").append(headCt).append("\r\n");
                if (len >= 0) hdr.append("Content-Length: ").append(len).append("\r\n");
                String acceptRanges = conn.getHeaderField("Accept-Ranges");
                if (acceptRanges != null && !acceptRanges.isEmpty()) {
                    hdr.append("Accept-Ranges: ").append(acceptRanges).append("\r\n");
                }
                hdr.append("Connection: close\r\n\r\n");
                out.write(hdr.toString().getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }

            boolean isProgressiveFile = lowerName.endsWith(".mp4")
                    || lowerName.endsWith(".mkv")
                    || lowerName.endsWith(".webm")
                    || lowerName.endsWith(".media");
            boolean isStartOfRange = effectiveRange == null
                    || effectiveRange.trim().isEmpty()
                    || effectiveRange.trim().toLowerCase(Locale.US).startsWith("bytes=0-");
            boolean isProgressiveRange = (effectiveRange != null && !effectiveRange.trim().isEmpty())
                    && isProgressiveFile;
            int streamBufSize = isProgressiveFile ? 65536 : 16384;
            BufferedInputStream in = new BufferedInputStream(conn.getInputStream(), streamBufSize);
            byte[] peek = new byte[16384];
            // On progressive Range seeks (e.g. 7GB+ PikPak MP4/MPEG-TS keyframe seeks), emit headers after the
            // very first TCP packet instead of blocking until 16KB fills up (still ensure >= 256B at offset 0 for container sniff).
            int peekLen;
            if (isProgressiveRange) {
                peekLen = in.read(peek);
                if (isStartOfRange && peekLen > 0 && peekLen < 256) {
                    int extra = in.read(peek, peekLen, Math.min(256 - peekLen, peek.length - peekLen));
                    if (extra > 0) peekLen += extra;
                }
            } else {
                peekLen = readUpTo(in, peek);
            }

            if (peekLen <= 0) {
                lastProxyError = "上游返回空内容";
                lastProxyTrace = "empty@" + fileName;
                writeSimpleError(out, 502, "Empty upstream body");
                return;
            }

            if (looksLikeHtmlBytes(peek, peekLen)) {
                lastProxyError = "分片返回 HTML 报错页";
                lastProxyTrace = "htmlbody@" + fileName;
                writeSimpleError(out, 502, "HTML snippet response");
                return;
            }

            boolean urlLooksM3u8 = finalUrl.toLowerCase(Locale.US).contains(".m3u8") || lowerName.endsWith(".m3u8");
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
                String rewritten = rewriteM3u8Playlist(rawPlaylist, finalUrl);
                byte[] outBytes = rewritten.getBytes(StandardCharsets.UTF_8);
                lastProxyTrace = status + ",m3u8," + outBytes.length + "B";
                String hdr = "HTTP/1.1 200 OK\r\n"
                        + "Content-Type: application/vnd.apple.mpegurl\r\n"
                        + "Content-Length: " + outBytes.length + "\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "Connection: close\r\n\r\n";
                out.write(hdr.getBytes(StandardCharsets.US_ASCII));
                out.write(outBytes);
                out.flush();
                return;
            }

            boolean isRangePartial = effectiveRange != null && !effectiveRange.trim().isEmpty();
            int stripOffset = (lowerName.endsWith(".bin") || playlistHasAes128 || isRangePartial)
                    ? 0
                    : findWrappedTsOffset(peek, peekLen, lowerName.endsWith(".ts"));
            if (lowerName.endsWith(".ts") && !playlistHasAes128 && !isRangePartial
                    && looksLikeNonMediaTextError(peek, stripOffset, peekLen)) {
                lastProxyError = "分片返回异常文本数据";
                lastProxyTrace = "textseg@" + fileName;
                writeSimpleError(out, 502, "Non-media text segment");
                return;
            }
            String cachedMime = proxyDetectedMimeByUrl.get(initialUrl);
            String resolvedCt;
            if (lowerName.endsWith(".bin")) {
                resolvedCt = "application/octet-stream";
            } else if (!isStartOfRange && cachedMime != null && !cachedMime.isEmpty()) {
                resolvedCt = cachedMime;
            } else {
                resolvedCt = resolveMediaContentType(peek, stripOffset, peekLen, lowerCt, finalUrl, lowerName);
                if (isStartOfRange && resolvedCt != null && !resolvedCt.isEmpty()
                        && !"application/octet-stream".equals(resolvedCt)) {
                    proxyDetectedMimeByUrl.put(initialUrl, resolvedCt);
                }
            }
            long upstreamLen = getContentLengthCompat(conn);
            long outLen = (upstreamLen >= 0) ? Math.max(0L, upstreamLen - stripOffset) : -1L;
            String contentRange = conn.getHeaderField("Content-Range");
            boolean canEmit206 = (status == 206 && stripOffset == 0 && contentRange != null && !contentRange.isEmpty());
            int effectiveStatus = canEmit206 ? 206 : (status == 206 ? 200 : status);
            boolean useChunked = (outLen < 0);
            lastProxyTrace = effectiveStatus + "," + resolvedCt + "," + (outLen >= 0 ? outLen + "B" : "chunked");

            StringBuilder hdr = new StringBuilder();
            hdr.append("HTTP/1.1 ").append(effectiveStatus).append(effectiveStatus == 206 ? " Partial Content\r\n" : " OK\r\n");
            hdr.append("Content-Type: ").append(resolvedCt).append("\r\n");
            if (!useChunked) {
                hdr.append("Content-Length: ").append(outLen).append("\r\n");
            } else {
                // HTTP/1.1 chunked framing guarantees ExoPlayer detects mid-stream TCP drops as retryable IO errors
                // instead of treating a truncated stream as valid EOF (which causes ERROR_CODE_PARSING_CONTAINER_MALFORMED).
                hdr.append("Transfer-Encoding: chunked\r\n");
            }
            if (canEmit206) {
                hdr.append("Content-Range: ").append(contentRange).append("\r\n");
            }
            if (stripOffset == 0) {
                String acceptRanges = conn.getHeaderField("Accept-Ranges");
                if (acceptRanges != null && !acceptRanges.isEmpty()) {
                    hdr.append("Accept-Ranges: ").append(acceptRanges).append("\r\n");
                }
            }
            hdr.append("Connection: close\r\n\r\n");
            out.write(hdr.toString().getBytes(StandardCharsets.US_ASCII));

            int firstLen = peekLen - stripOffset;
            if (useChunked) {
                if (firstLen > 0) {
                    writeHttpChunk(out, peek, stripOffset, firstLen);
                }
                out.flush();
                byte[] buf = new byte[streamBufSize];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (n > 0) {
                        writeHttpChunk(out, buf, 0, n);
                    }
                }
                // Only emit terminating 0-chunk after clean upstream EOF!
                out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            } else {
                if (firstLen > 0) {
                    out.write(peek, stripOffset, firstLen);
                }
                if (isProgressiveRange) {
                    out.flush();
                }
                byte[] buf = new byte[streamBufSize];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
            }
            out.flush();
        } finally {
            conn.disconnect();
        }
    }

    private static void writeHttpChunk(OutputStream out, byte[] data, int offset, int length) throws IOException {
        if (length <= 0) return;
        String hex = Integer.toHexString(length) + "\r\n";
        out.write(hex.getBytes(StandardCharsets.US_ASCII));
        out.write(data, offset, length);
        out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
    }

    private static class HttpResult {
        HttpURLConnection conn;
        int status;
        String finalUrl;
    }

    private static void drainAndDisconnect(HttpURLConnection conn) {
        if (conn == null) return;
        try {
            InputStream es = conn.getErrorStream();
            if (es != null) {
                byte[] buf = new byte[512];
                int total = 0;
                int n;
                while (total < 2048 && (n = es.read(buf)) != -1) {
                    total += n;
                }
                safeClose(es);
            }
        } catch (Exception ignored) {
        }
        try {
            conn.disconnect();
        } catch (Exception ignored) {
        }
    }

    private static boolean looksLikeCloudflareBlock(HttpURLConnection conn) {
        if (conn == null) return false;
        String cfMitigated = conn.getHeaderField("cf-mitigated");
        if (cfMitigated != null && !cfMitigated.isEmpty()) return true;
        String server = conn.getHeaderField("Server");
        boolean cfServer = server != null && server.toLowerCase(Locale.US).contains("cloudflare");
        String cfRay = conn.getHeaderField("CF-Ray");
        boolean hasCfRay = cfRay != null && !cfRay.isEmpty();
        InputStream es = null;
        try {
            es = conn.getErrorStream();
            if (es != null) {
                byte[] buf = new byte[2048];
                int len = readUpTo(es, buf);
                if (len > 0) {
                    String snippet = new String(buf, 0, len, StandardCharsets.UTF_8).toLowerCase(Locale.US);
                    if (snippet.contains("just a moment")
                            || snippet.contains("attention required")
                            || snippet.contains("cf-browser-verification")
                            || snippet.contains("enable javascript")
                            || snippet.contains("error 1020")
                            || snippet.contains("error 1010")
                            || snippet.contains("cloudflare")) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            safeClose(es);
        }
        return cfServer && hasCfRay;
    }

    private HttpResult openUpstreamWithMode(String urlStr, String rangeHeader, int mode) {
        String current = urlStr;
        for (int hops = 0; hops < 6; hops++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(current);
                String streamHost = url.getHost() != null ? url.getHost().toLowerCase(Locale.US) : "";
                String streamOrigin = url.getProtocol() + "://" + url.getAuthority();
                String rawRef = currentHeaders.get("Referer");
                String rawOrigin = currentHeaders.get("Origin");
                String refOrigin = "";
                String refHost = "";
                if (rawRef != null && !rawRef.isEmpty()) {
                    try {
                        URL ru = new URL(rawRef);
                        refHost = ru.getHost() != null ? ru.getHost().toLowerCase(Locale.US) : "";
                        refOrigin = ru.getProtocol() + "://" + ru.getAuthority();
                    } catch (Exception ignored) {
                    }
                }

                // Guard against stale CDN self-referers (e.g. c.surrit.com referring to itself)
                // when we know the actual site page URL (e.g. https://missav.ws/en/...).
                if ((rawRef == null || rawRef.isEmpty() || (!streamHost.isEmpty() && streamHost.equals(refHost)))
                        && currentPageUrl != null && !currentPageUrl.isEmpty()) {
                    try {
                        URL pu = new URL(currentPageUrl);
                        String pageHost = pu.getHost() != null ? pu.getHost().toLowerCase(Locale.US) : "";
                        if (!pageHost.isEmpty() && !pageHost.equals(streamHost)) {
                            rawRef = currentPageUrl;
                            refHost = pageHost;
                            refOrigin = pu.getProtocol() + "://" + pu.getAuthority();
                            rawOrigin = refOrigin;
                        }
                    } catch (Exception ignored) {
                    }
                }

                boolean isCrossOrigin = !streamHost.isEmpty() && !refHost.isEmpty() && !streamHost.equals(refHost);

                conn = ProxyRouter.openConnection(url, currentUseProxy);
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(30000);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("Accept", "*/*");
                conn.setRequestProperty("Accept-Encoding", "identity");
                conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9,zh-CN;q=0.8");
                String ua = currentHeaders.get("User-Agent");
                conn.setRequestProperty("User-Agent", (ua != null && !ua.isEmpty())
                        ? ua
                        : "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36");

                // Mode ladder:
                // 0: origin-root Referer + Origin (no foreign cookie) when cross-origin, else initial
                // 1: exact Referer + Origin + Cookie
                // 2: origin-root Referer only (no Origin, no foreign cookie, no CORS Sec-Fetch)
                // 3: exact full Referer only (no Origin, no foreign cookie, no CORS Sec-Fetch)
                // 4: stream-origin Referer + Origin (same-origin Sec-Fetch)
                // 5: bare request (no Referer, no Origin, no Cookie, no Sec-Fetch)
                // 6: exact full Referer + Origin (no foreign cookie)
                String sendRef = null;
                String sendOrigin = null;
                boolean sendCookie = false;
                if (mode == 0) {
                    if (isCrossOrigin && !refOrigin.isEmpty()) {
                        sendRef = refOrigin + "/";
                        sendOrigin = refOrigin;
                        sendCookie = false;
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
                    sendOrigin = null;
                    sendCookie = false;
                } else if (mode == 3) {
                    sendRef = rawRef;
                    sendOrigin = null;
                    sendCookie = false;
                } else if (mode == 4) {
                    sendRef = streamOrigin + "/";
                    sendOrigin = streamOrigin;
                    sendCookie = false;
                } else if (mode == 6) {
                    sendRef = rawRef;
                    sendOrigin = !refOrigin.isEmpty() ? refOrigin : rawOrigin;
                    sendCookie = false;
                } else {
                    sendRef = null;
                    sendOrigin = null;
                    sendCookie = false;
                }

                if (sendRef != null && !sendRef.isEmpty()) conn.setRequestProperty("Referer", sendRef);
                if (sendOrigin != null && !sendOrigin.isEmpty()) {
                    conn.setRequestProperty("Origin", sendOrigin);
                    String sendOriginHost = "";
                    try {
                        URL sou = new URL(sendOrigin);
                        sendOriginHost = sou.getHost() != null ? sou.getHost().toLowerCase(Locale.US) : "";
                    } catch (Exception ignored) {
                    }
                    // Only emit CORS Sec-Fetch-* headers when Origin is actually sent, matching the real site relation.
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
                        if (cmCookie != null && !cmCookie.trim().isEmpty()) {
                            hostCookie = cmCookie.trim();
                        }
                    } catch (Exception ignored) {
                    }
                    String cookie = !hostCookie.isEmpty() ? hostCookie : currentHeaders.get("Cookie");
                    if (cookie != null && !cookie.isEmpty()) {
                        conn.setRequestProperty("Cookie", cookie);
                    }
                }
                if (rangeHeader != null && !rangeHeader.isEmpty()) {
                    conn.setRequestProperty("Range", rangeHeader);
                }

                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null || loc.isEmpty()) return null;
                    current = resolveRelativeUrl(current, loc);
                    if (!isAllowedHttpUrl(current)) return null;
                    continue;
                }
                HttpResult result = new HttpResult();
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

    private String rewriteM3u8Playlist(String content, String baseUrl) {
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
                String upper = trimmed.toUpperCase(Locale.US);
                if (upper.startsWith("#EXT-X-STREAM-INF")) {
                    nextLineIsVariantPlaylist = true;
                }
                if (upper.startsWith("#EXT-X-KEY") && upper.contains("AES-128")) {
                    playlistHasAes128 = true;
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
                        if (isAllowedHttpUrl(abs)) {
                            String fname;
                            if (isMediaLine || abs.toLowerCase(Locale.US).contains(".m3u8")) {
                                fname = "playlist.m3u8";
                            } else if (isKeyLine) {
                                fname = "key.bin";
                            } else if (isMapLine) {
                                fname = "init.mp4";
                            } else {
                                fname = "seg.ts";
                            }
                            String proxied = registerProxyUrl(abs, fname);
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
                if (isAllowedHttpUrl(abs)) {
                    String lowAbs = abs.toLowerCase(Locale.US);
                    boolean isPl = nextLineIsVariantPlaylist || lowAbs.contains(".m3u8") || lowAbs.contains("/playlist");
                    String fname = isPl ? "playlist.m3u8" : (lowAbs.contains(".m4s") ? "seg.m4s" : "seg.ts");
                    out.append(registerProxyUrl(abs, fname)).append('\n');
                } else {
                    out.append(line).append('\n');
                }
                nextLineIsVariantPlaylist = false;
            }
        }
        return out.toString();
    }

    private static long getContentLengthCompat(HttpURLConnection conn) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return conn.getContentLengthLong();
        }
        String raw = conn.getHeaderField("Content-Length");
        if (raw != null && !raw.trim().isEmpty()) {
            try {
                return Long.parseLong(raw.trim());
            } catch (Exception ignored) {
            }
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

    private static boolean isAllowedHttpUrl(String url) {
        if (url == null) return false;
        String low = url.trim().toLowerCase(Locale.US);
        return low.startsWith("http://") || low.startsWith("https://");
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
        if (len >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            i = 3;
        }
        while (i < len && (bytes[i] == ' ' || bytes[i] == '\t' || bytes[i] == '\r' || bytes[i] == '\n')) {
            i++;
        }
        if (i + 7 > len) return false;
        String head = new String(bytes, i, 7, StandardCharsets.US_ASCII);
        return "#EXTM3U".equalsIgnoreCase(head);
    }

    private static boolean looksLikeHtmlBytes(byte[] bytes, int len) {
        int sampleLen = Math.min(len, 256);
        String sample = new String(bytes, 0, sampleLen, StandardCharsets.UTF_8).trim().toLowerCase(Locale.US);
        return sample.startsWith("<!doctype") || sample.startsWith("<html") || sample.startsWith("<head");
    }

    private static boolean isBinaryMediaMagic(byte[] bytes, int len) {
        if (len >= 1 && (bytes[0] & 0xFF) == 0x47) return true;
        if (len >= 8 && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p') return true;
        if (len >= 8 && bytes[4] == 'm' && bytes[5] == 'o' && bytes[6] == 'o' && bytes[7] == 'f') return true;
        return false;
    }

    /**
     * Strips disguised fake-image / fake-font / fake-JS-comment headers when followed
     * by verified MPEG-TS 0x47 sync bytes at exact 188-byte packet stride.
     */
    private static int findWrappedTsOffset(byte[] bytes, int len, boolean allowGenericScan) {
        if (len <= 32) return 0;
        if ((bytes[0] & 0xFF) == 0x47) return 0;
        // Never touch valid fMP4 / WebM / ID3 media containers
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
            // Require 4 consecutive 0x47 sync bytes at exact 188-byte stride (false-positive rate ~1 in 4 billion)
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

    /**
     * Detects short JSON / plain-text error responses (e.g. CDN rate-limit, token-expired JSON,
     * or empty text stubs) disguised under a .ts segment URL so ExoPlayer retries via HTTP 502
     * instead of crashing fatally with ERROR_CODE_PARSING_CONTAINER_MALFORMED.
     */
    private static boolean looksLikeNonMediaTextError(byte[] bytes, int offset, int len) {
        int avail = len - offset;
        if (avail <= 0) return true;
        int first = bytes[offset] & 0xFF;
        if (first == 0x47) return false;
        if (avail >= 3 && bytes[offset] == 'I' && bytes[offset + 1] == 'D' && bytes[offset + 2] == '3') return false;
        if (avail >= 8 && bytes[offset + 4] == 'f' && bytes[offset + 5] == 't'
                && bytes[offset + 6] == 'y' && bytes[offset + 7] == 'p') return false;
        if (avail >= 8 && bytes[offset + 4] == 'm' && bytes[offset + 5] == 'o'
                && bytes[offset + 6] == 'o' && bytes[offset + 7] == 'f') return false;
        if (avail >= 8 && bytes[offset + 4] == 's' && bytes[offset + 5] == 't'
                && bytes[offset + 6] == 'y' && bytes[offset + 7] == 'p') return false;

        int checkLen = Math.min(avail, 256);
        int printable = 0;
        for (int i = 0; i < checkLen; i++) {
            int b = bytes[offset + i] & 0xFF;
            if ((b >= 0x20 && b <= 0x7E) || b == '\r' || b == '\n' || b == '\t') {
                printable++;
            }
        }
        // Almost purely ASCII text where an unencrypted MPEG-TS segment was expected -> CDN error/rate-limit stub
        return printable >= (checkLen * 95) / 100;
    }

    private static String resolveMediaContentType(
            byte[] bytes, int offset, int len, String lowerCt, String url, String lowerFileName
    ) {
        int avail = len - offset;
        // Require 2-packet 0x47 sync (0 & 188) for generic progressive streams so mid-file seeks never false-positive
        if (avail >= 189 && (bytes[offset] & 0xFF) == 0x47 && (bytes[offset + 188] & 0xFF) == 0x47) {
            return "video/mp2t";
        }
        if (avail >= 197 && (bytes[offset + 4] & 0xFF) == 0x47 && (bytes[offset + 196] & 0xFF) == 0x47) {
            return "video/mp2t";
        }
        if (avail >= 1 && avail < 189 && (bytes[offset] & 0xFF) == 0x47
                && ((lowerFileName != null && lowerFileName.endsWith(".ts")) || lowerCt.contains("mp2t"))) {
            return "video/mp2t";
        }
        if (avail >= 8 && bytes[offset + 4] == 'f' && bytes[offset + 5] == 't'
                && bytes[offset + 6] == 'y' && bytes[offset + 7] == 'p') return "video/mp4";
        if (avail >= 8 && bytes[offset + 4] == 'm' && bytes[offset + 5] == 'o'
                && bytes[offset + 6] == 'o' && bytes[offset + 7] == 'v') return "video/mp4";
        if (avail >= 8 && bytes[offset + 4] == 'm' && bytes[offset + 5] == 'o'
                && bytes[offset + 6] == 'o' && bytes[offset + 7] == 'f') return "video/mp4";
        if (avail >= 8 && bytes[offset + 4] == 's' && bytes[offset + 5] == 't'
                && bytes[offset + 6] == 'y' && bytes[offset + 7] == 'p') return "video/mp4";
        if (avail >= 4 && (bytes[offset] & 0xFF) == 0x1A && (bytes[offset + 1] & 0xFF) == 0x45
                && (bytes[offset + 2] & 0xFF) == 0xDF && (bytes[offset + 3] & 0xFF) == 0xA3) {
            int scan = Math.min(avail, 128);
            String ebmlHeader = new String(bytes, offset, scan, StandardCharsets.ISO_8859_1).toLowerCase(Locale.US);
            return ebmlHeader.contains("webm") ? "video/webm" : "video/x-matroska";
        }
        if (avail >= 4 && bytes[offset] == 'F' && bytes[offset + 1] == 'L'
                && bytes[offset + 2] == 'V' && (bytes[offset + 3] & 0xFF) == 0x01) {
            return "video/x-flv";
        }
        if (avail >= 12 && bytes[offset] == 'R' && bytes[offset + 1] == 'I'
                && bytes[offset + 2] == 'F' && bytes[offset + 3] == 'F'
                && bytes[offset + 8] == 'A' && bytes[offset + 9] == 'V'
                && bytes[offset + 10] == 'I' && bytes[offset + 11] == ' ') {
            return "video/x-msvideo";
        }
        if (lowerCt.startsWith("video/") || lowerCt.startsWith("audio/")) {
            return lowerCt.split(";")[0].trim();
        }
        // Always serve .ts segments as video/mp2t rather than generic application/octet-stream
        if (lowerFileName != null && lowerFileName.endsWith(".ts")) return "video/mp2t";
        if (lowerFileName != null && (lowerFileName.endsWith(".mp4") || lowerFileName.endsWith(".m4s"))) return "video/mp4";
        if (lowerFileName != null && lowerFileName.endsWith(".mkv")) return "video/x-matroska";
        if (lowerFileName != null && lowerFileName.endsWith(".webm")) return "video/webm";
        if (url != null && url.toLowerCase(Locale.US).contains(".mp4")) return "video/mp4";
        return "application/octet-stream";
    }

    private static void writeSimpleError(OutputStream out, int code, String msg) throws IOException {
        byte[] body = msg.getBytes(StandardCharsets.UTF_8);
        String hdr = "HTTP/1.1 " + code + " " + msg + "\r\n"
                + "Content-Type: text/plain\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static void safeClose(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static void safeClose(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (Exception ignored) {
            }
        }
    }

    // --- Redesigned MediaStyle Foreground Notification + MediaSession (Zero AudioFocus!) ---

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        "屏幕最上层悬浮试播",
                        NotificationManager.IMPORTANCE_LOW
                );
                ch.setDescription("通知栏媒体控制与悬浮小窗播放状态（独立音频不抢占焦点）");
                ch.setSound(null, null);
                ch.enableVibration(false);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void ensureMediaSession() {
        if (mediaSession != null) return;
        try {
            mediaSession = new MediaSession(this, "StreamForgeFloatingPip");
            mediaSession.setCallback(new MediaSession.Callback() {
                @Override
                public void onPlay() {
                    handlePlaybackControl("play", -1L);
                }

                @Override
                public void onPause() {
                    handlePlaybackControl("pause", -1L);
                }

                @Override
                public void onSeekTo(long pos) {
                    handlePlaybackControl("seek", Math.max(0L, pos));
                }

                @Override
                public void onStop() {
                    syncPlayerTelemetry();
                    dismissAndStop();
                }
            }, mainHandler);
            mediaSession.setActive(true);
        } catch (Exception ignored) {
            mediaSession = null;
        }
    }

    private void releaseMediaSession() {
        if (mediaSession != null) {
            try {
                mediaSession.setActive(false);
                mediaSession.release();
            } catch (Exception ignored) {
            }
            mediaSession = null;
        }
        if (cachedArtworkBitmap != null) {
            try {
                cachedArtworkBitmap.recycle();
            } catch (Exception ignored) {
            }
            cachedArtworkBitmap = null;
            cachedArtworkKey = "";
        }
        foregroundStarted = false;
    }

    private String formatClockMs(long ms) {
        if (ms <= 0L) return "00:00";
        long totalSec = ms / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0L) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    private String buildQualityFormatBadge() {
        String res = "";
        int shortEdge = Math.min(sVideoWidth, sVideoHeight);
        int longEdge = Math.max(sVideoWidth, sVideoHeight);
        if (longEdge >= 3800 || shortEdge >= 2000) res = "4K";
        else if (longEdge >= 2500 || shortEdge >= 1400) res = "2K";
        else if (shortEdge >= 1000 || longEdge >= 1900) res = "1080P";
        else if (shortEdge >= 700 || longEdge >= 1200) res = "720P";
        else if (shortEdge >= 450) res = "480P";
        String fmt = lastPlayIsHls ? "HLS" : "MP4";
        return res.isEmpty() ? fmt : (res + " " + fmt);
    }

    private Bitmap getOrCreateNotificationArtwork(String modeBadge, String qualityBadge, boolean playing, boolean muted) {
        String key = modeBadge + "|" + qualityBadge + "|" + (playing ? "1" : "0") + "|" + (muted ? "1" : "0");
        if (cachedArtworkBitmap != null && !cachedArtworkBitmap.isRecycled() && key.equals(cachedArtworkKey)) {
            return cachedArtworkBitmap;
        }
        try {
            int size = 256;
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);

            // Deep midnight-slate to ocean-indigo sleek gradient background
            Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            bgPaint.setShader(new LinearGradient(
                    0f, 0f, size, size,
                    new int[]{Color.parseColor("#0F172A"), Color.parseColor("#1E293B"), Color.parseColor("#0C4A6E")},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP
            ));
            c.drawRoundRect(new RectF(0f, 0f, size, size), 36f, 36f, bgPaint);

            // Subtle cyan ambient glow ring
            Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(4f);
            ringPaint.setColor(playing ? Color.parseColor("#5538BDF8") : Color.parseColor("#4094A3B8"));
            c.drawCircle(size * 0.5f, size * 0.45f, size * 0.27f, ringPaint);

            // Center frosted glass play/pause disc
            Paint discPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            discPaint.setColor(Color.parseColor("#2BFFFFFF"));
            c.drawCircle(size * 0.5f, size * 0.45f, size * 0.22f, discPaint);

            OverlayIconDrawable centerIcon = new OverlayIconDrawable(
                    playing ? OverlayIconDrawable.PLAY : OverlayIconDrawable.PAUSE,
                    Color.WHITE
            );
            int iconPad = Math.round(size * 0.30f);
            int iconTop = Math.round(size * 0.25f);
            int iconSize = Math.round(size * 0.40f);
            centerIcon.setBounds(iconPad, iconTop, iconPad + iconSize, iconTop + iconSize);
            centerIcon.draw(c);

            // Bottom sleek quality + mode pill
            Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            pillPaint.setColor(muted ? Color.parseColor("#D978350F") : Color.parseColor("#CC020617"));
            RectF pillRect = new RectF(22f, size - 62f, size - 22f, size - 20f);
            c.drawRoundRect(pillRect, 14f, 14f, pillPaint);

            Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(2f);
            borderPaint.setColor(muted ? Color.parseColor("#88FBBF24") : Color.parseColor("#5538BDF8"));
            c.drawRoundRect(pillRect, 14f, 14f, borderPaint);

            Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            textPaint.setColor(Color.WHITE);
            textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            textPaint.setTextSize(22f);
            textPaint.setTextAlign(Paint.Align.CENTER);
            String badgeText = muted ? (qualityBadge + " · 静音") : (modeBadge + " · " + qualityBadge);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float ty = pillRect.centerY() - (fm.ascent + fm.descent) * 0.5f;
            c.drawText(badgeText, size * 0.5f, ty, textPaint);

            if (cachedArtworkBitmap != null && !cachedArtworkBitmap.isRecycled()) {
                cachedArtworkBitmap.recycle();
            }
            cachedArtworkBitmap = bmp;
            cachedArtworkKey = key;
            return bmp;
        } catch (Exception ignored) {
            return null;
        }
    }

    private Bitmap renderActionIconBitmap(int iconType) {
        int px = 54;
        Bitmap bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        OverlayIconDrawable d = new OverlayIconDrawable(iconType, Color.WHITE);
        d.setBounds(0, 0, px, px);
        d.draw(c);
        return bmp;
    }

    private Notification.Action buildNotificationAction(int iconType, int legacyResId, String label, PendingIntent pi) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                Icon icon = Icon.createWithBitmap(renderActionIconBitmap(iconType));
                return new Notification.Action.Builder(icon, label, pi).build();
            } catch (Exception ignored) {
            }
        }
        return new Notification.Action.Builder(legacyResId, label, pi).build();
    }

    private Notification buildPlayerNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent openPending = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        Intent playPauseIntent = new Intent(this, FloatingPipService.class);
        playPauseIntent.setAction(ACTION_TOGGLE_PLAY);
        PendingIntent playPausePending = PendingIntent.getService(this, 10, playPauseIntent, piFlags);

        Intent muteIntent = new Intent(this, FloatingPipService.class);
        muteIntent.setAction(ACTION_TOGGLE_MUTE);
        PendingIntent mutePending = PendingIntent.getService(this, 11, muteIntent, piFlags);

        Intent returnIntent = new Intent(this, FloatingPipService.class);
        returnIntent.setAction(ACTION_RETURN_APP);
        PendingIntent returnPending = PendingIntent.getService(this, 12, returnIntent, piFlags);

        Intent stopIntent = new Intent(this, FloatingPipService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(this, 13, stopIntent, piFlags);

        boolean playing = exoPlayer != null && exoPlayer.isPlaying();
        boolean buffering = !sReady && sLastError.isEmpty();
        String modeShort = isDockedMode ? "应用内" : "桌面悬浮";
        String qualityBadge = buildQualityFormatBadge();
        String timeStr = sDurationMs > 0L
                ? (formatClockMs(sLastPositionMs) + " / " + formatClockMs(sDurationMs))
                : (sLastPositionMs > 0L ? formatClockMs(sLastPositionMs) : "准备中");

        StringBuilder statusLine = new StringBuilder();
        statusLine.append(modeShort);
        if (!sLastError.isEmpty()) {
            statusLine.append(" · 播放受阻");
        } else if (buffering) {
            statusLine.append(" · 缓冲中");
        } else if (!playing) {
            statusLine.append(" · 已暂停");
        }
        statusLine.append(" · ").append(qualityBadge);
        if (isMuted) {
            statusLine.append(" · 静音");
        }
        if (sSubtitleEnabled) {
            statusLine.append(" · 字幕");
        }
        statusLine.append(" · ").append(timeStr);

        String displayTitle = (currentTitle != null && !currentTitle.trim().isEmpty())
                ? currentTitle.trim()
                : "云流源工坊试播";
        String subtitleText = statusLine.toString();

        Bitmap artwork = getOrCreateNotificationArtwork(modeShort, qualityBadge, playing, isMuted);

        // Sync MediaSession metadata & playback state so Android 11+ Media Controls shows live scrubber & rich card
        if (mediaSession != null) {
            try {
                MediaMetadata.Builder meta = new MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, displayTitle)
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitleText)
                        .putString(MediaMetadata.METADATA_KEY_ALBUM, "云流源工坊 · 独立音频");
                if (sDurationMs > 0L) {
                    meta.putLong(MediaMetadata.METADATA_KEY_DURATION, sDurationMs);
                }
                if (artwork != null) {
                    meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork);
                }
                mediaSession.setMetadata(meta.build());

                int pbState = !sLastError.isEmpty()
                        ? PlaybackState.STATE_ERROR
                        : buffering
                                ? PlaybackState.STATE_BUFFERING
                                : (playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
                long actions = PlaybackState.ACTION_PLAY
                        | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_STOP
                        | (sDurationMs > 0L ? PlaybackState.ACTION_SEEK_TO : 0L);
                PlaybackState.Builder pb = new PlaybackState.Builder()
                        .setActions(actions)
                        .setState(pbState, Math.max(0L, sLastPositionMs), playing ? 1.0f : 0.0f);
                mediaSession.setPlaybackState(pb.build());
            } catch (Exception ignored) {
            }
        }

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        builder.setSmallIcon(playing ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause)
                .setContentTitle(displayTitle)
                .setContentText(subtitleText)
                .setSubText("云流源工坊 · 独立音频")
                .setContentIntent(openPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setColor(Color.parseColor("#0EA5E9"));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setColorized(true);
        }
        if (artwork != null) {
            builder.setLargeIcon(artwork);
        }

        // 4 crisp interactive media actions: [Play/Pause] [Mute] [Return App] [Close]
        builder.addAction(buildNotificationAction(
                playing ? OverlayIconDrawable.PAUSE : OverlayIconDrawable.PLAY,
                playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                playing ? "暂停" : "播放",
                playPausePending
        ));
        builder.addAction(buildNotificationAction(
                isMuted ? OverlayIconDrawable.VOLUME_OFF : OverlayIconDrawable.VOLUME_ON,
                android.R.drawable.ic_lock_silent_mode_off,
                isMuted ? "取消静音" : "静音",
                mutePending
        ));
        builder.addAction(buildNotificationAction(
                OverlayIconDrawable.RETURN_APP,
                android.R.drawable.ic_menu_revert,
                "返回应用",
                returnPending
        ));
        builder.addAction(buildNotificationAction(
                OverlayIconDrawable.CLOSE,
                android.R.drawable.ic_menu_close_clear_cancel,
                "关闭",
                stopPending
        ));

        Notification.MediaStyle mediaStyle = new Notification.MediaStyle()
                .setShowActionsInCompactView(0, 1, 3);
        if (mediaSession != null) {
            mediaStyle.setMediaSession(mediaSession.getSessionToken());
        }
        builder.setStyle(mediaStyle);

        return builder.build();
    }

    private void promoteToForeground() {
        try {
            Notification notification = buildPlayerNotification();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            foregroundStarted = true;
            lastNotificationUpdateAtMs = System.currentTimeMillis();
        } catch (Exception ignored) {
        }
    }

    private void refreshNotificationNow() {
        if (!sRunning || !foregroundStarted) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIFICATION_ID, buildPlayerNotification());
                lastNotificationUpdateAtMs = System.currentTimeMillis();
            }
        } catch (Exception ignored) {
        }
    }

    private void maybeRefreshNotificationPeriodic() {
        if (!sRunning || !foregroundStarted) return;
        long now = System.currentTimeMillis();
        long posSec = sLastPositionMs / 1000L;
        long durSec = sDurationMs / 1000L;
        String fp = (sPlaying ? "1" : "0") + "|" + (isMuted ? "1" : "0") + "|" + (isDockedMode ? "D" : "O")
                + "|" + (sSubtitleEnabled ? "S" : "N") + "|" + sVideoWidth + "x" + sVideoHeight
                + "|" + (posSec / 2L) + "/" + durSec;
        if (!fp.equals(lastNotificationFingerprint) && (now - lastNotificationUpdateAtMs) >= 1800L) {
            lastNotificationFingerprint = fp;
            refreshNotificationNow();
        }
    }

    // --- Crisp Vector Icon Drawable (zero font/emoji glitches) ---

    private static class OverlayIconDrawable extends Drawable {
        static final int PLAY = 1;
        static final int PAUSE = 2;
        static final int VOLUME_ON = 3;
        static final int VOLUME_OFF = 4;
        static final int RETURN_APP = 5;
        static final int CLOSE = 6;
        static final int CORNER_BL = 7;
        static final int CORNER_BR = 8;

        private final int type;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        OverlayIconDrawable(int type, int color) {
            this.type = type;
            paint.setColor(color);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(Canvas canvas) {
            int w = getBounds().width();
            int h = getBounds().height();
            float cx = w / 2f;
            float cy = h / 2f;
            float s = Math.min(w, h) * 0.28f;

            if (type == PLAY) {
                paint.setStyle(Paint.Style.FILL);
                path.reset();
                path.moveTo(cx - s * 0.55f, cy - s * 0.85f);
                path.lineTo(cx + s * 0.9f, cy);
                path.lineTo(cx - s * 0.55f, cy + s * 0.85f);
                path.close();
                canvas.drawPath(path, paint);
            } else if (type == PAUSE) {
                paint.setStyle(Paint.Style.FILL);
                float bw = s * 0.42f;
                float gap = s * 0.26f;
                float bh = s * 0.85f;
                canvas.drawRoundRect(cx - gap - bw, cy - bh, cx - gap, cy + bh, bw * 0.35f, bw * 0.35f, paint);
                canvas.drawRoundRect(cx + gap, cy - bh, cx + gap + bw, cy + bh, bw * 0.35f, bw * 0.35f, paint);
            } else if (type == VOLUME_ON || type == VOLUME_OFF) {
                paint.setStyle(Paint.Style.FILL);
                path.reset();
                path.moveTo(cx - s * 0.9f, cy - s * 0.38f);
                path.lineTo(cx - s * 0.45f, cy - s * 0.38f);
                path.lineTo(cx + s * 0.08f, cy - s * 0.86f);
                path.lineTo(cx + s * 0.08f, cy + s * 0.86f);
                path.lineTo(cx - s * 0.45f, cy + s * 0.38f);
                path.lineTo(cx - s * 0.9f, cy + s * 0.38f);
                path.close();
                canvas.drawPath(path, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(2f, s * 0.24f));
                if (type == VOLUME_ON) {
                    canvas.drawArc(cx - s * 0.1f, cy - s * 0.45f, cx + s * 0.52f, cy + s * 0.45f, -55f, 110f, false, paint);
                    canvas.drawArc(cx + s * 0.08f, cy - s * 0.82f, cx + s * 0.95f, cy + s * 0.82f, -50f, 100f, false, paint);
                } else {
                    canvas.drawLine(cx + s * 0.32f, cy - s * 0.42f, cx + s * 0.95f, cy + s * 0.42f, paint);
                    canvas.drawLine(cx + s * 0.95f, cy - s * 0.42f, cx + s * 0.32f, cy + s * 0.42f, paint);
                }
            } else if (type == RETURN_APP) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(2f, s * 0.26f));
                canvas.drawLine(cx - s * 0.65f, cy + s * 0.65f, cx + s * 0.65f, cy - s * 0.65f, paint);
                canvas.drawLine(cx - s * 0.05f, cy - s * 0.65f, cx + s * 0.65f, cy - s * 0.65f, paint);
                canvas.drawLine(cx + s * 0.65f, cy - s * 0.65f, cx + s * 0.65f, cy + s * 0.05f, paint);
            } else if (type == CLOSE) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(2f, s * 0.26f));
                canvas.drawLine(cx - s * 0.65f, cy - s * 0.65f, cx + s * 0.65f, cy + s * 0.65f, paint);
                canvas.drawLine(cx + s * 0.65f, cy - s * 0.65f, cx - s * 0.65f, cy + s * 0.65f, paint);
            } else if (type == CORNER_BL || type == CORNER_BR) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(3f, Math.min(w, h) * 0.11f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                float pad = Math.min(w, h) * 0.24f;
                float r = Math.min(w, h) * 0.36f;
                if (type == CORNER_BL) {
                    canvas.drawArc(pad, h - pad - r * 2f, pad + r * 2f, h - pad, 90f, 90f, false, paint);
                } else {
                    canvas.drawArc(w - pad - r * 2f, h - pad - r * 2f, w - pad, h - pad, 0f, 90f, false, paint);
                }
            }
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // --- Borderless Full-Bleed Overlay View with Frosted Auto-Hiding HUD ---

    @SuppressLint("ClickableViewAccessibility")
    private void buildOverlayView(int requestedWidthDp) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        int screenH = dm.heightPixels;
        int maxW = Math.max(dp(MIN_WIDTH_DP), screenW - dp(SAFE_MARGIN_DP * 2));
        currentWidthPx = Math.max(dp(MIN_WIDTH_DP), Math.min(maxW, dp(requestedWidthDp)));
        int videoH = Math.round(currentWidthPx / aspectRatio);

        int overlayType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        int winFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (isDockedMode || isWarmingUp) {
            winFlags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }

        boolean hasValidDockRect = (isDockedMode || isWarmingUp) && dockW > 4 && dockH > 4;
        int initW = (isDockedMode || isWarmingUp) ? (hasValidDockRect ? dockW : 1) : currentWidthPx;
        int initH = (isDockedMode || isWarmingUp) ? (hasValidDockRect ? dockH : 1) : videoH;
        int initX = (isDockedMode || isWarmingUp) ? (hasValidDockRect ? dockX : 0) : Math.max(dp(SAFE_MARGIN_DP), screenW - currentWidthPx - dp(12));
        int initY = (isDockedMode || isWarmingUp) ? (hasValidDockRect ? dockY : 0) : Math.max(dp(56), screenH - videoH - dp(104));

        wmParams = new WindowManager.LayoutParams(
                initW,
                initH,
                overlayType,
                winFlags,
                PixelFormat.TRANSLUCENT
        );
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            wmParams.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        wmParams.gravity = Gravity.TOP | Gravity.START;
        wmParams.x = initX;
        wmParams.y = initY;

        rootView = new FrameLayout(this);
        rootView.setClipChildren(true);
        rootView.setClipToPadding(true);
        if (isWarmingUp || (isDockedMode && !hasValidDockRect)) {
            rootView.setAlpha(0f);
        }
        rootView.setBackground(roundedBg(
                Color.BLACK,
                (isDockedMode || isWarmingUp) ? Color.TRANSPARENT : Color.parseColor("#40FFFFFF"),
                (isDockedMode || isWarmingUp) ? Math.max(0, dockRadiusDp) : 14
        ));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            rootView.setClipToOutline(true);
            rootView.setElevation((isDockedMode || isWarmingUp) ? 0f : dp(14));
        }

        // 1. Full-bleed TextureView (shared seamlessly between docked and overlay modes!)
        textureView = new TextureView(this);
        rootView.addView(textureView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2. Gesture handler (tap HUD, double-tap play/pause, drag w/ edge-snap, pinch zoom)
        scaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                if (detector == null || isDockedMode) return false;
                float scale = detector.getScaleFactor();
                int nextW = Math.round(currentWidthPx * scale);
                int centerX = wmParams.x + currentWidthPx / 2;
                applyOverlayWidth(nextW, centerX - nextW / 2, wmParams.y);
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector detector) {
                persistCurrentOverlayWidthDp();
            }
        });
        attachVideoTouchListener(rootView);

        // 3. Loading indicator (compact frosted ring)
        loadingSpinner = new ProgressBar(this);
        FrameLayout.LayoutParams spinParams = new FrameLayout.LayoutParams(dp(28), dp(28));
        spinParams.gravity = Gravity.CENTER;
        loadingSpinner.setVisibility((isDockedMode || isWarmingUp) ? View.GONE : View.VISIBLE);
        rootView.addView(loadingSpinner, spinParams);

        // 4. Auto-hiding Frosted Glass HUD Overlay (overlay mode only)
        FrameLayout hud = new FrameLayout(this);
        hudLayer = hud;

        // Top gradient scrim + status dot + title + circular icon actions
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackground(verticalGradient(Color.parseColor("#B8020617"), Color.TRANSPARENT));
        topBar.setPadding(dp(9), dp(6), dp(6), dp(14));

        statusDot = new View(this);
        statusDot.setBackground(roundedBg(Color.parseColor("#34D399"), Color.TRANSPARENT, 4));
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(6), dp(6));
        dotParams.setMarginEnd(dp(5));
        topBar.addView(statusDot, dotParams);

        titleView = new TextView(this);
        titleView.setText(currentTitle);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(10.5f);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"));
        topBar.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        muteBtn = makeCircleIconBtn(OverlayIconDrawable.VOLUME_ON, Color.WHITE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setMutedInternal(!isMuted);
                scheduleHudAutoHide();
            }
        });
        topBar.addView(muteBtn, makeIconBtnParams(4));

        ImageView returnBtn = makeCircleIconBtn(OverlayIconDrawable.RETURN_APP, Color.WHITE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                handleReturnToAppAction();
            }
        });
        topBar.addView(returnBtn, makeIconBtnParams(4));

        ImageView closeBtn = makeCircleIconBtn(OverlayIconDrawable.CLOSE, Color.parseColor("#FCA5A5"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                syncPlayerTelemetry();
                dismissAndStop();
            }
        });
        topBar.addView(closeBtn, makeIconBtnParams(0));

        FrameLayout.LayoutParams topParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topParams.gravity = Gravity.TOP;
        hud.addView(topBar, topParams);

        // Center frosted Play / Pause button
        centerPlayBtn = new ImageView(this);
        centerPlayBtn.setBackground(roundedBg(Color.parseColor("#88020617"), Color.parseColor("#55FFFFFF"), 24));
        centerPlayBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        centerPlayBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        centerPlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePlayPause();
            }
        });
        FrameLayout.LayoutParams centerParams = new FrameLayout.LayoutParams(dp(42), dp(42));
        centerParams.gravity = Gravity.CENTER;
        hud.addView(centerPlayBtn, centerParams);

        // Bottom gradient scrim + aspect/preset pill + curved corner resize arcs
        FrameLayout bottomBar = new FrameLayout(this);
        bottomBar.setBackground(verticalGradient(Color.TRANSPARENT, Color.parseColor("#B8020617")));
        bottomBar.setPadding(dp(2), dp(12), dp(2), dp(2));

        ImageView resizeBl = new ImageView(this);
        resizeBl.setImageDrawable(new OverlayIconDrawable(OverlayIconDrawable.CORNER_BL, Color.parseColor("#E2E8F0")));
        attachCornerResizeListener(resizeBl, true);
        FrameLayout.LayoutParams blParams = new FrameLayout.LayoutParams(dp(28), dp(26));
        blParams.gravity = Gravity.BOTTOM | Gravity.START;
        bottomBar.addView(resizeBl, blParams);

        ratioLabelView = new TextView(this);
        ratioLabelView.setTextColor(Color.parseColor("#E2E8F0"));
        ratioLabelView.setTextSize(9.5f);
        ratioLabelView.setTypeface(Typeface.MONOSPACE);
        ratioLabelView.setBackground(roundedBg(Color.parseColor("#66020617"), Color.parseColor("#33FFFFFF"), 8));
        ratioLabelView.setPadding(dp(7), dp(2), dp(7), dp(2));
        ratioLabelView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cyclePresetSizeAnimated();
                scheduleHudAutoHide();
            }
        });
        FrameLayout.LayoutParams ratioParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ratioParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        ratioParams.bottomMargin = dp(4);
        bottomBar.addView(ratioLabelView, ratioParams);

        ImageView resizeBr = new ImageView(this);
        resizeBr.setImageDrawable(new OverlayIconDrawable(OverlayIconDrawable.CORNER_BR, Color.parseColor("#E2E8F0")));
        attachCornerResizeListener(resizeBr, false);
        FrameLayout.LayoutParams brParams = new FrameLayout.LayoutParams(dp(28), dp(26));
        brParams.gravity = Gravity.BOTTOM | Gravity.END;
        bottomBar.addView(resizeBr, brParams);

        FrameLayout.LayoutParams bottomParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bottomParams.gravity = Gravity.BOTTOM;
        hud.addView(bottomBar, bottomParams);

        hud.setVisibility(isDockedMode ? View.GONE : View.VISIBLE);
        hud.setAlpha(isDockedMode ? 0f : 1f);
        rootView.addView(hud, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 5. Ultra-slim persistent playback progress hairline along bottom edge (overlay mode)
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressBar.setProgress(0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#38BDF8")));
            progressBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#33FFFFFF")));
        }
        progressBar.setVisibility(isDockedMode ? View.GONE : View.VISIBLE);
        FrameLayout.LayoutParams progParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(2, dp(2)));
        progParams.gravity = Gravity.BOTTOM;
        rootView.addView(progressBar, progParams);

        // 6. Real-time Japanese -> Chinese dual subtitle overlay (shared in docked & floating modes)
        subtitleContainer = new LinearLayout(this);
        subtitleContainer.setOrientation(LinearLayout.VERTICAL);
        subtitleContainer.setGravity(Gravity.CENTER_HORIZONTAL);
        subtitleContainer.setClickable(false);
        subtitleContainer.setFocusable(false);
        subtitleContainer.setBackground(roundedBg(Color.parseColor("#C4020617"), Color.parseColor("#26FFFFFF"), 9));
        subtitleContainer.setPadding(dp(12), dp(5), dp(12), dp(6));
        subtitleContainer.setVisibility(View.GONE);
        subtitleContainer.setAlpha(0f);

        subtitleZhView = new TextView(this);
        subtitleZhView.setTextColor(Color.WHITE);
        subtitleZhView.setTypeface(Typeface.DEFAULT_BOLD);
        subtitleZhView.setGravity(Gravity.CENTER);
        subtitleZhView.setMaxLines(2);
        subtitleZhView.setLineSpacing(0f, 1.12f);
        subtitleZhView.setEllipsize(TextUtils.TruncateAt.END);
        subtitleZhView.setShadowLayer(4.5f, 0f, 1.5f, Color.parseColor("#EB000000"));
        subtitleContainer.addView(subtitleZhView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        subtitleJaView = new TextView(this);
        subtitleJaView.setTextColor(Color.parseColor("#CBD5E1"));
        subtitleJaView.setGravity(Gravity.CENTER);
        subtitleJaView.setMaxLines(2);
        subtitleJaView.setLineSpacing(0f, 1.10f);
        subtitleJaView.setEllipsize(TextUtils.TruncateAt.END);
        subtitleJaView.setShadowLayer(3.5f, 0f, 1f, Color.parseColor("#D9000000"));
        LinearLayout.LayoutParams jaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        jaLp.topMargin = dp(2);
        subtitleContainer.addView(subtitleJaView, jaLp);

        FrameLayout.LayoutParams subParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        subParams.leftMargin = dp(10);
        subParams.rightMargin = dp(10);
        subParams.bottomMargin = dp(8);
        rootView.addView(subtitleContainer, subParams);
        updateSubtitleTypography();

        // 7. Error message overlay (overlay mode only)
        errorView = new TextView(this);
        errorView.setTextColor(Color.parseColor("#FDE68A"));
        errorView.setTextSize(10.5f);
        errorView.setGravity(Gravity.CENTER);
        errorView.setPadding(dp(12), dp(12), dp(12), dp(12));
        errorView.setBackgroundColor(Color.parseColor("#D90F172A"));
        errorView.setVisibility(View.GONE);
        rootView.addView(errorView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        updateMuteButton();
        updatePlayPauseButton();
        updateRatioLabel();

        windowManager.addView(rootView, wmParams);
        if (!isDockedMode) {
            scheduleHudAutoHide();
        }
    }

    private ImageView makeCircleIconBtn(int iconType, int color, View.OnClickListener listener) {
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(new OverlayIconDrawable(iconType, color));
        iv.setBackground(roundedBg(Color.parseColor("#66020617"), Color.parseColor("#2EFFFFFF"), 12));
        iv.setPadding(dp(5), dp(5), dp(5), dp(5));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setOnClickListener(listener);
        return iv;
    }

    private LinearLayout.LayoutParams makeIconBtnParams(int marginEndDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(24), dp(24));
        p.setMarginEnd(dp(marginEndDp));
        return p;
    }

    private void setHudVisible(boolean visible, boolean animate) {
        if (hudLayer == null || isDockedMode) return;
        isHudVisible = visible;
        mainHandler.removeCallbacks(hideHudRunnable);
        hudLayer.animate().cancel();
        if (visible) {
            hudLayer.setVisibility(View.VISIBLE);
            if (animate) {
                hudLayer.animate().alpha(1f).setDuration(160L).start();
            } else {
                hudLayer.setAlpha(1f);
            }
            if (exoPlayer != null && exoPlayer.isPlaying()) {
                scheduleHudAutoHide();
            }
        } else {
            if (animate) {
                hudLayer.animate().alpha(0f).setDuration(220L)
                        .setListener(new AnimatorListenerAdapter() {
                            @Override
                            public void onAnimationEnd(Animator animation) {
                                if (!isHudVisible && hudLayer != null) {
                                    hudLayer.setVisibility(View.GONE);
                                }
                            }
                        }).start();
            } else {
                hudLayer.setAlpha(0f);
                hudLayer.setVisibility(View.GONE);
            }
        }
    }

    private void scheduleHudAutoHide() {
        if (isDockedMode) return;
        mainHandler.removeCallbacks(hideHudRunnable);
        if (exoPlayer != null && exoPlayer.isPlaying()) {
            mainHandler.postDelayed(hideHudRunnable, HUD_AUTO_HIDE_MS);
        }
    }

    private int getStatusBarHeightPx() {
        try {
            int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (resId > 0) {
                int px = getResources().getDimensionPixelSize(resId);
                if (px > 0 && px < dp(96)) return px;
            }
        } catch (Exception ignored) {
        }
        return dp(28);
    }

    private int getNavBarSafeBottomPx() {
        try {
            int resId = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
            if (resId > 0) {
                int px = getResources().getDimensionPixelSize(resId);
                if (px > 0 && px < dp(96)) return Math.min(px, dp(48));
            }
        } catch (Exception ignored) {
        }
        return dp(16);
    }

    private void safeUpdateLayout() {
        if (windowManager == null || rootView == null || wmParams == null) return;
        // Safety invariant: a revealed desktop floating overlay MUST NEVER stay untouchable!
        if (!isDockedMode && !isWarmingUp) {
            wmParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        if (hasLastWmLayout
                && lastWmX == wmParams.x
                && lastWmY == wmParams.y
                && lastWmW == wmParams.width
                && lastWmH == wmParams.height
                && lastWmFlags == wmParams.flags) {
            return;
        }
        try {
            windowManager.updateViewLayout(rootView, wmParams);
            lastWmX = wmParams.x;
            lastWmY = wmParams.y;
            lastWmW = wmParams.width;
            lastWmH = wmParams.height;
            lastWmFlags = wmParams.flags;
            hasLastWmLayout = true;
        } catch (Exception ignored) {
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private void attachVideoTouchListener(View target) {
        target.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;
            private boolean dragged = false;
            private long lastTapMs = 0L;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (isDockedMode) return false;
                if (scaleDetector != null) {
                    scaleDetector.onTouchEvent(event);
                    if (scaleDetector.isInProgress()) {
                        dragged = true;
                        scheduleHudAutoHide();
                        return true;
                    }
                }
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        cancelSizeAnimator();
                        cancelMorphAnimator();
                        startX = wmParams.x;
                        startY = wmParams.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - touchX;
                        float dy = event.getRawY() - touchY;
                        if (!dragged && (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6))) {
                            dragged = true;
                        }
                        if (dragged) {
                            clampAndUpdatePosition(Math.round(startX + dx), Math.round(startY + dy));
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (!dragged) {
                            long now = System.currentTimeMillis();
                            if (now - lastTapMs < 270L) {
                                lastTapMs = 0L;
                                togglePlayPause();
                                setHudVisible(true, true);
                            } else {
                                lastTapMs = now;
                                setHudVisible(!isHudVisible, true);
                            }
                        } else {
                            snapHorizontallyIfClose();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void snapHorizontallyIfClose() {
        if (wmParams == null || isDockedMode) return;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int margin = dp(SAFE_MARGIN_DP);
        int snapZone = dp(40);
        int leftDist = wmParams.x - margin;
        int rightDist = (dm.widthPixels - margin) - (wmParams.x + currentWidthPx);
        int targetX = wmParams.x;
        if (leftDist < snapZone && leftDist <= rightDist) {
            targetX = margin;
        } else if (rightDist < snapZone) {
            targetX = dm.widthPixels - margin - currentWidthPx;
        }
        if (targetX == wmParams.x) return;

        final int startX = wmParams.x;
        final int endX = targetX;
        final int fixedY = wmParams.y;
        cancelSizeAnimator();
        sizeAnimator = ValueAnimator.ofInt(startX, endX);
        sizeAnimator.setDuration(180L);
        sizeAnimator.setInterpolator(new DecelerateInterpolator());
        sizeAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                clampAndUpdatePosition((Integer) animation.getAnimatedValue(), fixedY);
            }
        });
        sizeAnimator.start();
    }

    @SuppressLint("ClickableViewAccessibility")
    private void attachCornerResizeListener(View handle, final boolean anchorRightEdge) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float startRawX, startRawY;
            private int startWidth, startX, startY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (isDockedMode) return false;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        cancelSizeAnimator();
                        cancelMorphAnimator();
                        startRawX = event.getRawX();
                        startRawY = event.getRawY();
                        startWidth = currentWidthPx;
                        startX = wmParams.x;
                        startY = wmParams.y;
                        mainHandler.removeCallbacks(hideHudRunnable);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - startRawX;
                        float dy = event.getRawY() - startRawY;
                        float deltaX = anchorRightEdge ? -dx : dx;
                        float widthFromY = dy * aspectRatio;
                        float delta = Math.abs(deltaX) >= Math.abs(widthFromY) ? deltaX : widthFromY;
                        int nextW = Math.round(startWidth + delta);
                        int nextX = anchorRightEdge ? (startX + startWidth - nextW) : startX;
                        applyOverlayWidth(nextW, nextX, startY);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        persistCurrentOverlayWidthDp();
                        scheduleHudAutoHide();
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void persistCurrentOverlayWidthDp() {
        if (isDockedMode || currentWidthPx <= 0) return;
        float density = getResources().getDisplayMetrics().density;
        if (density <= 0f) return;
        int widthDp = Math.round(currentWidthPx / density);
        if (widthDp >= MIN_WIDTH_DP) {
            savePreferredWidthDp(this, widthDp);
        }
    }

    private void cyclePresetSizeAnimated() {
        int[] presetsDp = new int[]{200, 270, 340};
        int curDp = Math.round(currentWidthPx / getResources().getDisplayMetrics().density);
        int nextDp = presetsDp[0];
        for (int p : presetsDp) {
            if (p > curDp + 18) {
                nextDp = p;
                break;
            }
        }
        final int startW = currentWidthPx;
        final int endW = Math.max(dp(MIN_WIDTH_DP), Math.min(getMaxAllowedWidthPx(), dp(nextDp)));
        final int rightEdge = wmParams.x + currentWidthPx;
        final int fixedY = wmParams.y;
        savePreferredWidthDp(this, nextDp);

        cancelSizeAnimator();
        sizeAnimator = ValueAnimator.ofInt(startW, endW);
        sizeAnimator.setDuration(200L);
        sizeAnimator.setInterpolator(new DecelerateInterpolator());
        sizeAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                int w = (Integer) animation.getAnimatedValue();
                applyOverlayWidth(w, rightEdge - w, fixedY);
            }
        });
        sizeAnimator.start();
    }

    private int getMaxAllowedWidthPx() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        // Keep safe horizontal inset (16dp total) so a max-enlarged overlay never traps system edge gestures or collides with docked slot
        int maxByW = Math.max(dp(MIN_WIDTH_DP), dm.widthPixels - dp(16));
        int topSafe = getStatusBarHeightPx() + dp(12);
        int bottomSafe = getNavBarSafeBottomPx() + dp(24);
        int availH = Math.max(dp(100), dm.heightPixels - topSafe - bottomSafe);
        int maxByH = Math.max(dp(MIN_WIDTH_DP), Math.round(availH * aspectRatio));
        return Math.min(maxByW, maxByH);
    }

    private void applyOverlayWidth(int requestedWidthPx, int requestedX, int requestedY) {
        if (wmParams == null || windowManager == null || rootView == null || isDockedMode) return;
        int minW = dp(MIN_WIDTH_DP);
        int maxW = getMaxAllowedWidthPx();
        int clampedW = Math.max(minW, Math.min(maxW, requestedWidthPx));
        int videoH = Math.max(dp(92), Math.round(clampedW / aspectRatio));

        currentWidthPx = clampedW;
        wmParams.width = clampedW;
        wmParams.height = videoH;

        clampAndUpdatePosition(requestedX, requestedY);
        updateRatioLabel();
    }

    private void clampAndUpdatePosition(int x, int y) {
        if (wmParams == null || windowManager == null || rootView == null) return;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int marginX = Math.min(dp(SAFE_MARGIN_DP), Math.max(dp(4), (dm.widthPixels - currentWidthPx) / 2));
        int minY = getStatusBarHeightPx() + dp(4);
        int maxX = Math.max(marginX, dm.widthPixels - currentWidthPx - marginX);
        int maxY = Math.max(minY, dm.heightPixels - wmParams.height - dp(SAFE_MARGIN_DP));

        wmParams.x = Math.max(marginX, Math.min(maxX, x));
        wmParams.y = Math.max(minY, Math.min(maxY, y));
        safeUpdateLayout();
    }

    // --- Media3 ExoPlayer (handles HLS, disguised MIME, AES-128, MP4, MPEG-TS/HEVC, MKV, WebM, zero AudioFocus!) ---

    private static final long TS_PACKET_SIZE = 188L;
    private static final long PTS_MODULO_90K = 1L << 33;
    private static final long PTS_MASK_90K = PTS_MODULO_90K - 1L;
    private static final long PTS_HALF_MODULO_90K = 1L << 32;

    private static long alignDownTsPacket(long bytePos) {
        if (bytePos <= 0L) return 0L;
        return (bytePos / TS_PACKET_SIZE) * TS_PACKET_SIZE;
    }

    private static long ptsSignedDiff90k(long a, long b) {
        long diff = (a - b) & PTS_MASK_90K;
        if (diff >= PTS_HALF_MODULO_90K) {
            diff -= PTS_MODULO_90K;
        }
        return diff;
    }

    private static long ptsForwardDelta90k(long startPts90k, long endPts90k) {
        long diff = (endPts90k - startPts90k) & PTS_MASK_90K;
        // Handle slight negative B-frame reordering near start (wrap > 13.25h means slightly before start)
        if (diff >= PTS_HALF_MODULO_90K) {
            return 0L;
        }
        return diff;
    }

    private static long pts90kToUs(long pts90k) {
        if (pts90k <= 0L) return 0L;
        return (pts90k * 100L) / 9L;
    }

    private static final class PtsProbeSample {
        final long rangeStart;
        final long minPts90k;
        final long maxPts90k;
        final long firstPts90k;
        final int firstPtsOffset;
        final int sampleCount;

        PtsProbeSample(long rangeStart, long minPts90k, long maxPts90k, long firstPts90k, int firstPtsOffset, int sampleCount) {
            this.rangeStart = rangeStart;
            this.minPts90k = minPts90k;
            this.maxPts90k = maxPts90k;
            this.firstPts90k = firstPts90k;
            this.firstPtsOffset = firstPtsOffset;
            this.sampleCount = sampleCount;
        }
    }

    /**
     * Piecewise-linear 188-byte-aligned SeekMap constructed from sparse PES PTS probes.
     * Solves PikPak transcoded MPEG-TS streams that omit PCR packets for multi-MB spans
     * while emitting dense PES PTS frames every ~5-30 KB.
     */
    private static final class PiecewisePtsSeekMap implements SeekMap {
        private final long[] timesUs;
        private final long[] bytePositions;
        private final long durationUs;
        private final long maxAlignedBytePos;

        PiecewisePtsSeekMap(long[] timesUs, long[] bytePositions, long durationUs, long maxAlignedBytePos) {
            this.timesUs = timesUs;
            this.bytePositions = bytePositions;
            this.durationUs = durationUs;
            this.maxAlignedBytePos = maxAlignedBytePos;
        }

        @Override
        public boolean isSeekable() {
            return durationUs > 0L && timesUs.length >= 2;
        }

        @Override
        public long getDurationUs() {
            return durationUs;
        }

        @Override
        public SeekPoints getSeekPoints(long timeUs) {
            if (durationUs <= 0L || timesUs.length < 2) {
                return new SeekPoints(new SeekPoint(0L, 0L));
            }
            long clamped = Math.max(0L, Math.min(durationUs, timeUs));
            if (clamped <= 0L) {
                return new SeekPoints(new SeekPoint(0L, 0L));
            }
            if (clamped >= durationUs) {
                return new SeekPoints(new SeekPoint(durationUs, maxAlignedBytePos));
            }
            int seg = 0;
            for (int i = 0; i < timesUs.length - 1; i++) {
                if (clamped >= timesUs[i] && clamped <= timesUs[i + 1]) {
                    seg = i;
                    break;
                }
                if (clamped > timesUs[i + 1]) {
                    seg = i;
                }
            }
            long t0 = timesUs[seg];
            long t1 = timesUs[seg + 1];
            long p0 = bytePositions[seg];
            long p1 = bytePositions[seg + 1];
            long rawPos;
            if (t1 <= t0 || p1 <= p0) {
                rawPos = p0;
            } else {
                double frac = (double) (clamped - t0) / (double) (t1 - t0);
                rawPos = p0 + Math.round(frac * (double) (p1 - p0));
            }
            long clampedPos = Math.max(0L, Math.min(maxAlignedBytePos, rawPos));
            long alignedPos = alignDownTsPacket(clampedPos);
            return new SeekPoints(new SeekPoint(clamped, alignedPos));
        }
    }

    private static PtsProbeSample scanBufferForPesPts(byte[] buf, int len, long rangeStart) {
        if (buf == null || len < 188) return null;
        int syncStart = -1;
        int searchLimit = Math.min(len - 377, 188 * 4);
        for (int i = 0; i <= searchLimit; i++) {
            if ((buf[i] & 0xFF) == 0x47
                    && (buf[i + 188] & 0xFF) == 0x47
                    && (buf[i + 376] & 0xFF) == 0x47) {
                syncStart = i;
                break;
            }
        }
        if (syncStart < 0) {
            int fallbackLimit = Math.min(len - 188, 188 * 2);
            for (int i = 0; i <= fallbackLimit; i++) {
                if ((buf[i] & 0xFF) == 0x47 && (i + 188 >= len || (buf[i + 188] & 0xFF) == 0x47)) {
                    syncStart = i;
                    break;
                }
            }
        }
        if (syncStart < 0) return null;

        boolean hasVideo = false;
        long vMin = -1L;
        long vMax = -1L;
        long vFirst = -1L;
        int vFirstOff = 0;
        int vCount = 0;

        boolean hasAudio = false;
        long aMin = -1L;
        long aMax = -1L;
        long aFirst = -1L;
        int aFirstOff = 0;
        int aCount = 0;

        for (int off = syncStart; off + 188 <= len; off += 188) {
            if ((buf[off] & 0xFF) != 0x47) continue;
            int b1 = buf[off + 1] & 0xFF;
            if ((b1 & 0x80) != 0) continue; // transport_error_indicator
            if ((b1 & 0x40) == 0) continue; // PUSI must be 1 for PES start
            int pid = ((b1 & 0x1F) << 8) | (buf[off + 2] & 0xFF);
            if (pid == 0x0000 || pid == 0x1FFF) continue;

            int b3 = buf[off + 3] & 0xFF;
            int afc = (b3 >> 4) & 0x03;
            if ((afc & 0x01) == 0) continue; // no payload
            int p = off + 4;
            if ((afc & 0x02) != 0) {
                int adaptLen = buf[off + 4] & 0xFF;
                p = off + 5 + adaptLen;
            }
            if (p + 14 > off + 188) continue;
            if (buf[p] != 0x00 || buf[p + 1] != 0x00 || buf[p + 2] != 0x01) continue;

            int streamId = buf[p + 3] & 0xFF;
            boolean isVideo = (streamId >= 0xE0 && streamId <= 0xEF);
            boolean isAudio = (streamId >= 0xC0 && streamId <= 0xDF);
            if (!isVideo && !isAudio) continue;

            int ptsDtsFlags = (buf[p + 7] >> 6) & 0x03;
            if ((ptsDtsFlags & 0x02) == 0) continue;
            int headerDataLen = buf[p + 8] & 0xFF;
            if (headerDataLen < 5 || p + 9 + 5 > off + 188) continue;

            int m0 = buf[p + 9] & 0xFF;
            int m1 = buf[p + 10] & 0xFF;
            int m2 = buf[p + 11] & 0xFF;
            int m3 = buf[p + 12] & 0xFF;
            int m4 = buf[p + 13] & 0xFF;
            if ((m0 & 0x01) == 0 || (m2 & 0x01) == 0 || (m4 & 0x01) == 0) continue;
            int prefixNibble = (m0 >> 4) & 0x0F;
            if (prefixNibble != ptsDtsFlags) continue;

            long pts90k = (((long) (m0 & 0x0E)) << 29)
                    | (((long) m1) << 22)
                    | (((long) (m2 & 0xFE)) << 14)
                    | (((long) m3) << 7)
                    | (((long) (m4 & 0xFE)) >> 1);

            if (isVideo) {
                if (!hasVideo) {
                    hasVideo = true;
                    vMin = pts90k;
                    vMax = pts90k;
                    vFirst = pts90k;
                    vFirstOff = off;
                } else {
                    if (ptsSignedDiff90k(pts90k, vMin) < 0L) vMin = pts90k;
                    if (ptsSignedDiff90k(pts90k, vMax) > 0L) vMax = pts90k;
                }
                vCount++;
            } else {
                if (!hasAudio) {
                    hasAudio = true;
                    aMin = pts90k;
                    aMax = pts90k;
                    aFirst = pts90k;
                    aFirstOff = off;
                } else {
                    if (ptsSignedDiff90k(pts90k, aMin) < 0L) aMin = pts90k;
                    if (ptsSignedDiff90k(pts90k, aMax) > 0L) aMax = pts90k;
                }
                aCount++;
            }
        }

        if (hasVideo) {
            return new PtsProbeSample(rangeStart, vMin, vMax, vFirst, vFirstOff, vCount);
        }
        if (hasAudio) {
            return new PtsProbeSample(rangeStart, aMin, aMax, aFirst, aFirstOff, aCount);
        }
        return null;
    }

    private static PtsProbeSample fetchLoopbackPtsRange(String loopbackUrl, long startByte, long lengthBytes, int timeoutMs) {
        if (loopbackUrl == null || !loopbackUrl.startsWith("http://127.0.0.1:") || startByte < 0L || lengthBytes < 188L) {
            return null;
        }
        HttpURLConnection conn = null;
        try {
            long endByte = startByte + lengthBytes - 1L;
            URL u = new URL(loopbackUrl);
            conn = (HttpURLConnection) u.openConnection();
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(Math.min(4000, timeoutMs));
            conn.setReadTimeout(timeoutMs);
            conn.setRequestProperty("Range", "bytes=" + startByte + "-" + endByte);
            conn.setRequestProperty("Connection", "close");
            int code = conn.getResponseCode();
            if (code != 206 && !(code == 200 && startByte == 0L)) {
                return null;
            }
            int maxRead = (int) Math.min(lengthBytes, 1024L * 1024L);
            byte[] buf = new byte[maxRead];
            int totalRead = 0;
            try (InputStream is = conn.getInputStream()) {
                while (totalRead < maxRead) {
                    int n = is.read(buf, totalRead, maxRead - totalRead);
                    if (n <= 0) break;
                    totalRead += n;
                }
            }
            if (totalRead < 188) return null;
            return scanBufferForPesPts(buf, totalRead, startByte);
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static PiecewisePtsSeekMap buildOrGetPtsSeekMap(final String loopbackUrl, final long totalLen) {
        if (loopbackUrl == null || !loopbackUrl.startsWith("http://127.0.0.1:") || totalLen < 512L * 1024L) {
            return null;
        }
        final String cacheKey = loopbackUrl + "|" + totalLen;
        PiecewisePtsSeekMap cached = sPtsSeekMapCache.get(cacheKey);
        if (cached != null) return cached;

        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            final long headLen = Math.min(256L * 1024L, totalLen);
            final long tailStart = alignDownTsPacket(Math.max(0L, totalLen - 256L * 1024L));
            final long tailLen = Math.max(0L, totalLen - tailStart);
            final long mid50Start = alignDownTsPacket(totalLen / 2L);
            final long mid50Len = Math.min(192L * 1024L, Math.max(0L, totalLen - mid50Start));

            Future<PtsProbeSample> headFut = pool.submit(new Callable<PtsProbeSample>() {
                @Override
                public PtsProbeSample call() {
                    return fetchLoopbackPtsRange(loopbackUrl, 0L, headLen, 6000);
                }
            });
            Future<PtsProbeSample> tailFut = pool.submit(new Callable<PtsProbeSample>() {
                @Override
                public PtsProbeSample call() {
                    return fetchLoopbackPtsRange(loopbackUrl, tailStart, tailLen, 6000);
                }
            });
            Future<PtsProbeSample> mid50Fut = (totalLen >= 4L * 1024L * 1024L)
                    ? pool.submit(new Callable<PtsProbeSample>() {
                        @Override
                        public PtsProbeSample call() {
                            return fetchLoopbackPtsRange(loopbackUrl, mid50Start, mid50Len, 5000);
                        }
                    })
                    : null;

            PtsProbeSample head = null;
            PtsProbeSample tail = null;
            PtsProbeSample mid50 = null;
            try {
                head = headFut.get(7000L, TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
            }
            try {
                tail = tailFut.get(7000L, TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
            }
            if (mid50Fut != null) {
                try {
                    mid50 = mid50Fut.get(4500L, TimeUnit.MILLISECONDS);
                } catch (Exception ignored) {
                }
            }

            // Fallback: if last 256KB had trailing padding without PES PTS, widen tail scan to last 1MB
            if (head != null && tail == null && totalLen > 1024L * 1024L) {
                long wideStart = alignDownTsPacket(Math.max(0L, totalLen - 1024L * 1024L));
                long wideLen = Math.min(768L * 1024L, totalLen - wideStart);
                tail = fetchLoopbackPtsRange(loopbackUrl, wideStart, wideLen, 6000);
            }
            if (head == null || tail == null || head.minPts90k < 0L || tail.maxPts90k < 0L) {
                return null;
            }

            long dur90k = ptsForwardDelta90k(head.minPts90k, tail.maxPts90k);
            // Sanity check: between 1 second and 24 hours
            if (dur90k < 90_000L || dur90k > 90_000L * 86_400L) {
                return null;
            }
            long durationUs = pts90kToUs(dur90k);

            // Second tiny batch: 25% and 75% VBR calibration anchors for multi-10MB movies (2 concurrent conns)
            PtsProbeSample q25 = null;
            PtsProbeSample q75 = null;
            if (totalLen >= 16L * 1024L * 1024L && mid50 != null) {
                final long q25Start = alignDownTsPacket(totalLen / 4L);
                final long q25Len = Math.min(192L * 1024L, Math.max(0L, totalLen - q25Start));
                final long q75Start = alignDownTsPacket((totalLen * 3L) / 4L);
                final long q75Len = Math.min(192L * 1024L, Math.max(0L, totalLen - q75Start));
                Future<PtsProbeSample> q25Fut = pool.submit(new Callable<PtsProbeSample>() {
                    @Override
                    public PtsProbeSample call() {
                        return fetchLoopbackPtsRange(loopbackUrl, q25Start, q25Len, 3500);
                    }
                });
                Future<PtsProbeSample> q75Fut = pool.submit(new Callable<PtsProbeSample>() {
                    @Override
                    public PtsProbeSample call() {
                        return fetchLoopbackPtsRange(loopbackUrl, q75Start, q75Len, 3500);
                    }
                });
                try {
                    q25 = q25Fut.get(3800L, TimeUnit.MILLISECONDS);
                } catch (Exception ignored) {
                }
                try {
                    q75 = q75Fut.get(3800L, TimeUnit.MILLISECONDS);
                } catch (Exception ignored) {
                }
            }

            long maxAlignedBytePos = alignDownTsPacket(Math.max(0L, totalLen - TS_PACKET_SIZE * 64L));
            List<Long> anchorTimes = new ArrayList<>();
            List<Long> anchorBytes = new ArrayList<>();
            anchorTimes.add(0L);
            anchorBytes.add(0L);

            PtsProbeSample[] interiors = new PtsProbeSample[]{ q25, mid50, q75 };
            long prevT = 0L;
            long prevP = 0L;
            for (PtsProbeSample sample : interiors) {
                if (sample == null || sample.firstPts90k < 0L) continue;
                long rel90k = ptsForwardDelta90k(head.minPts90k, sample.firstPts90k);
                long tUs = pts90kToUs(rel90k);
                long bPos = alignDownTsPacket(sample.rangeStart + Math.max(0, sample.firstPtsOffset));
                if (tUs > prevT + 1_000_000L
                        && tUs < durationUs - 1_000_000L
                        && bPos > prevP
                        && bPos < maxAlignedBytePos) {
                    anchorTimes.add(tUs);
                    anchorBytes.add(bPos);
                    prevT = tUs;
                    prevP = bPos;
                }
            }

            anchorTimes.add(durationUs);
            anchorBytes.add(maxAlignedBytePos);

            long[] timesArr = new long[anchorTimes.size()];
            long[] bytesArr = new long[anchorBytes.size()];
            for (int i = 0; i < anchorTimes.size(); i++) {
                timesArr[i] = anchorTimes.get(i);
                bytesArr[i] = anchorBytes.get(i);
            }

            PiecewisePtsSeekMap map = new PiecewisePtsSeekMap(timesArr, bytesArr, durationUs, maxAlignedBytePos);
            if (sPtsSeekMapCache.size() > 8) {
                sPtsSeekMapCache.clear();
            }
            sPtsSeekMapCache.put(cacheKey, map);
            return map;
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Media3 Extractor wrapper around final TsExtractor: passes native PCR SeekMaps through untouched,
     * and transparently upgrades Unseekable/TIME_UNSET sparse-PCR MPEG-TS streams via PES-PTS probing.
     */
    private static final class PtsSeekableTsExtractor implements Extractor {
        private final Extractor delegate;
        private final String loopbackUrl;
        private long knownLength = C.LENGTH_UNSET;
        private boolean customSeekMapEmitted = false;

        PtsSeekableTsExtractor(Extractor delegate, String loopbackUrl) {
            this.delegate = delegate;
            this.loopbackUrl = loopbackUrl;
        }

        @Override
        public boolean sniff(ExtractorInput input) throws IOException {
            return delegate.sniff(input);
        }

        @Override
        public void init(final ExtractorOutput output) {
            delegate.init(new ExtractorOutput() {
                @Override
                public TrackOutput track(int id, int type) {
                    return output.track(id, type);
                }

                @Override
                public void endTracks() {
                    output.endTracks();
                }

                @Override
                public void seekMap(SeekMap seekMap) {
                    if (seekMap != null && seekMap.isSeekable() && seekMap.getDurationUs() != C.TIME_UNSET) {
                        output.seekMap(seekMap);
                        return;
                    }
                    if (!customSeekMapEmitted
                            && knownLength > 512L * 1024L
                            && loopbackUrl != null
                            && loopbackUrl.startsWith("http://127.0.0.1:")) {
                        customSeekMapEmitted = true;
                        PiecewisePtsSeekMap ptsMap = buildOrGetPtsSeekMap(loopbackUrl, knownLength);
                        if (ptsMap != null) {
                            output.seekMap(ptsMap);
                            return;
                        }
                    }
                    output.seekMap(seekMap);
                }
            });
        }

        @Override
        public int read(ExtractorInput input, PositionHolder seekPosition) throws IOException {
            long len = input.getLength();
            if (len > 0L) {
                knownLength = len;
            }
            return delegate.read(input, seekPosition);
        }

        @Override
        public void seek(long position, long timeUs) {
            delegate.seek(position, timeUs);
        }

        @Override
        public void release() {
            delegate.release();
        }
    }

    private static Extractor[] wrapTsExtractorsWithPtsSeek(Extractor[] raw, String loopbackPlayUrl) {
        if (raw == null || raw.length == 0 || loopbackPlayUrl == null || !loopbackPlayUrl.startsWith("http://127.0.0.1:")) {
            return raw;
        }
        for (int i = 0; i < raw.length; i++) {
            if (raw[i] instanceof TsExtractor) {
                raw[i] = new PtsSeekableTsExtractor(raw[i], loopbackPlayUrl);
            }
        }
        return raw;
    }

    private static ExtractorsFactory buildProgressiveExtractorsFactory(final String loopbackPlayUrl) {
        final DefaultExtractorsFactory baseFactory = new DefaultExtractorsFactory()
                .setConstantBitrateSeekingEnabled(true)
                .setTsExtractorFlags(
                        DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
                                | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
                )
                .setTsExtractorTimestampSearchBytes(600 * 188 * 2);
        return new ExtractorsFactory() {
            @Override
            public Extractor[] createExtractors() {
                return wrapTsExtractorsWithPtsSeek(baseFactory.createExtractors(), loopbackPlayUrl);
            }

            @Override
            public Extractor[] createExtractors(Uri uri, Map<String, List<String>> responseHeaders) {
                return wrapTsExtractorsWithPtsSeek(baseFactory.createExtractors(uri, responseHeaders), loopbackPlayUrl);
            }
        };
    }

    private void startExoPlayback() {
        if (textureView == null || currentUrl.isEmpty()) return;
        releaseExoPlayer();
        sReady = false;
        sLastError = "";
        if (!isDockedMode && loadingSpinner != null) loadingSpinner.setVisibility(View.VISIBLE);
        if (errorView != null) errorView.setVisibility(View.GONE);

        try {
            ensureProxyStarted();
            String lowUrl = currentUrl.toLowerCase(Locale.US);
            boolean urlLooksHls = lowUrl.contains(".m3u8")
                    || lowUrl.contains("/hls/")
                    || lowUrl.contains("/api/stream")
                    || lowUrl.contains("/v/eyj")
                    || lowUrl.matches(".*(?:playlist|master|index|chunklist)[^/?#]*\\.txt(?:[/?#].*|$)");
            boolean urlLooksDirectDownload = lowUrl.contains("/download/")
                    || lowUrl.contains("/download?")
                    || lowUrl.contains("?fid=")
                    || lowUrl.contains("&fid=");
            boolean isHls = urlLooksHls || ("hls".equals(currentStreamType) && !urlLooksDirectDownload);
            String initFile;
            if (isHls) {
                initFile = "playlist.m3u8";
            } else if (lowUrl.contains(".mkv")) {
                initFile = "video.mkv";
            } else if (lowUrl.contains(".webm")) {
                initFile = "video.webm";
            } else if (lowUrl.matches(".*\\.ts(?:[?#].*|$)")) {
                initFile = "video.ts";
            } else if (lowUrl.contains(".mp4") || lowUrl.contains(".m4v") || lowUrl.contains(".mov")) {
                initFile = "video.mp4";
            } else {
                // Neutral extension for extensionless download endpoints (e.g. PikPak category=transcoded MPEG-TS/HEVC)
                // so Media3 trusts the sniffed Content-Type (video/mp2t / video/mp4 / video/x-matroska) and magic bytes!
                initFile = "stream.media";
            }
            String playUrl = (proxyActive && proxyPort > 0)
                    ? registerProxyUrl(currentUrl, initFile)
                    : currentUrl;
            lastPlayUrl = playUrl;
            lastPlayIsHls = isHls;

            AudioAttributes audioAttrs = new AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build();

            ensureSubtitleEngine();
            DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(this) {
                @Override
                protected AudioSink buildAudioSink(
                        Context context,
                        boolean enableFloatOutput,
                        boolean enableAudioOutputPlaybackParams
                ) {
                    LiveSubtitleEngine eng = subtitleEngine;
                    DefaultAudioSink.Builder builder = new DefaultAudioSink.Builder(context)
                            .setEnableFloatOutput(false);
                    if (eng != null) {
                        builder.setAudioProcessors(new AudioProcessor[]{ eng.getAudioProcessor() });
                    }
                    return builder.build();
                }
            };

            // Fast-start LoadControl: prevents 5-second (15-25MB) post-seek rebuffer stalls on multi-GB direct MP4s!
            DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                            8000,   // minBufferMs
                            24000,  // maxBufferMs
                            1000,   // bufferForPlaybackMs
                            1500    // bufferForPlaybackAfterRebufferMs
                    )
                    .build();

            // handleAudioFocus = false -> 100% independent audio focus!
            final ExoPlayer player = new ExoPlayer.Builder(this, renderersFactory)
                    .setLoadControl(loadControl)
                    .setAudioAttributes(audioAttrs, false)
                    .build();
            // On direct multi-GB MP4s, snap seeks to closest keyframe so warmup/handoff & scrubbing are instant
            player.setSeekParameters(isHls ? SeekParameters.DEFAULT : SeekParameters.CLOSEST_SYNC);
            if (subtitleEngine != null) {
                subtitleEngine.setEngineConfig(
                        sSubtitleEnginePref,
                        sSubtitleCloudProvider,
                        sSubtitleCloudEndpoint,
                        sSubtitleLocalModel,
                        sSubtitleSenseVoicePrecision,
                        sSubtitleTinyAsrDecodeMode,
                        sSubtitleOpenAsrQuant,
                        sSubtitleAsrLanguage,
                        sSubtitleAsrUseItn,
                        sSubtitleAsrThreads,
                        sSubtitleVadMode,
                        sSubtitleStreamingChunkMs,
                        sSubtitleStreamingOverlapMs,
                        sSubtitleSyncStrategy,
                        sSubtitleSyncOffsetMs
                );
                subtitleEngine.setEnabled(sSubtitleEnabled);
                if (sSubtitleEnabled) {
                    startSubtitleKaraokeLoop();
                }
            }

            player.setVideoTextureView(textureView);
            player.setVolume((isMuted || isWarmingUp) ? 0f : 1f);
            player.addListener(new Player.Listener() {
                @Override
                public void onRenderedFirstFrame() {
                    sReady = true;
                    sBuffering = false;
                    sFirstFrameRendered = true;
                    hasPlayedSuccessfully = true;
                    if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);
                    syncPlayerTelemetry();
                    updatePlayPauseButton();
                    updateProgressBar();
                    refreshNotificationNow();
                    if (sSubtitleEnabled) {
                        syncShadowLookAheadState(false);
                    }
                }

                @Override
                public void onVideoSizeChanged(VideoSize videoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        sVideoWidth = videoSize.width;
                        sVideoHeight = videoSize.height;
                        float raw = (float) videoSize.width / (float) videoSize.height;
                        aspectRatio = Math.max(0.45f, Math.min(2.8f, raw));
                        if (!isDockedMode && !isWarmingUp && (morphAnimator == null || !morphAnimator.isRunning())) {
                            applyOverlayWidth(currentWidthPx, wmParams.x, wmParams.y);
                        }
                        refreshNotificationNow();
                    }
                }

                @Override
                public void onTimelineChanged(Timeline timeline, int reason) {
                    syncPlayerTelemetry();
                    updateProgressBar();
                    refreshNotificationNow();
                }

                @Override
                public void onPlaybackStateChanged(int playbackState) {
                    if (playbackState == Player.STATE_READY) {
                        sReady = true;
                        sBuffering = false;
                        hasPlayedSuccessfully = true;
                        if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);
                        syncPlayerTelemetry();
                        updateProgressBar();
                        updatePlayPauseButton();
                        refreshNotificationNow();
                        if (sSubtitleEnabled) {
                            syncShadowLookAheadState(false);
                        }
                    } else if (playbackState == Player.STATE_BUFFERING) {
                        sBuffering = true;
                        if (!isDockedMode && !isWarmingUp && loadingSpinner != null) {
                            loadingSpinner.setVisibility(View.VISIBLE);
                        }
                        refreshNotificationNow();
                    } else if (playbackState == Player.STATE_ENDED) {
                        sBuffering = false;
                        sPlaying = false;
                        updatePlayPauseButton();
                        refreshNotificationNow();
                        if (!isDockedMode && !isWarmingUp) setHudVisible(true, true);
                    }
                }

                @Override
                public void onIsPlayingChanged(boolean isPlaying) {
                    sPlaying = isPlaying;
                    updatePlayPauseButton();
                    refreshNotificationNow();
                    if (!isDockedMode) {
                        if (isPlaying) {
                            scheduleHudAutoHide();
                        } else {
                            mainHandler.removeCallbacks(hideHudRunnable);
                        }
                    }
                }

                @Override
                public void onPlayerError(PlaybackException error) {
                    if (error != null
                            && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
                            && !liveWindowRetried) {
                        liveWindowRetried = true;
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (exoPlayer == player) {
                                    player.seekToDefaultPosition();
                                    player.prepare();
                                    player.setPlayWhenReady(true);
                                }
                            }
                        });
                        return;
                    }

                    // Smooth mid-playback auto-recovery for single corrupted TS segment or post-seek transient glitches
                    int errCode = error != null ? error.errorCode : 0;
                    boolean isRecoverableMidStream = hasPlayedSuccessfully && (
                            errCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
                                    || errCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                                    || errCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                                    || errCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                                    || errCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                    );
                    if (isRecoverableMidStream) {
                        long now = System.currentTimeMillis();
                        if (now - lastRecoveryAtMs > 30000L) {
                            midPlaybackRecoveryCount = 0;
                        }
                        if (midPlaybackRecoveryCount < 3) {
                            midPlaybackRecoveryCount++;
                            lastRecoveryAtMs = now;
                            long basePos = Math.max(0L, sLastPositionMs);
                            long dur = sDurationMs;
                            // On malformed segment, nudge forward 3s to hop cleanly past a single corrupted TS packet
                            long bumpMs = (errCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)
                                    ? (3000L * midPlaybackRecoveryCount)
                                    : 0L;
                            final long resumeTarget = (dur > 6000L)
                                    ? Math.min(dur - 2000L, basePos + bumpMs)
                                    : basePos + bumpMs;
                            lastProxyError = "";
                            mainHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (exoPlayer == player && sRunning) {
                                        sLastError = "";
                                        player.seekTo(Math.max(0L, resumeTarget));
                                        player.prepare();
                                        player.setPlayWhenReady(true);
                                    }
                                }
                            }, 280L);
                            return;
                        }
                    }

                    String trace = "hits=" + proxyHitCount.get()
                            + (lastProxyTrace != null && !lastProxyTrace.isEmpty() ? "," + lastProxyTrace : "");
                    String codeName = error != null ? error.getErrorCodeName() : "UNKNOWN";
                    String friendlyCode = "ERROR_CODE_BEHIND_LIVE_WINDOW".equals(codeName)
                            ? "动态直播短窗口流（疑似广告或已失效）"
                            : codeName;
                    final String detail = (lastProxyError != null && !lastProxyError.isEmpty())
                            ? lastProxyError + " (" + trace + ")"
                            : friendlyCode + " (" + trace + ")";
                    sLastError = detail;
                    sReady = false;
                    sPlaying = false;
                    sBuffering = false;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);
                            if (!isDockedMode && errorView != null) {
                                errorView.setText("无法播放：" + detail + "\n点右上角返回应用观看");
                                errorView.setVisibility(View.VISIBLE);
                            }
                            refreshNotificationNow();
                        }
                    });
                }
            });

            DefaultHttpDataSource.Factory httpFactory = new DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(12000)
                    .setReadTimeoutMs(30000);

            DefaultLoadErrorHandlingPolicy loadErrorPolicy = new DefaultLoadErrorHandlingPolicy(4);

            MediaSource mediaSource;
            if (isHls) {
                MediaItem item = new MediaItem.Builder()
                        .setUri(playUrl)
                        .setMimeType(MimeTypes.APPLICATION_M3U8)
                        .build();
                DefaultHlsExtractorFactory extractorFactory = new DefaultHlsExtractorFactory(
                        DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
                                | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS,
                        true
                );
                mediaSource = new HlsMediaSource.Factory(httpFactory)
                        .setExtractorFactory(extractorFactory)
                        .setLoadErrorHandlingPolicy(loadErrorPolicy)
                        .setAllowChunklessPreparation(true)
                        .createMediaSource(item);
            } else {
                MediaItem item = MediaItem.fromUri(playUrl);
                mediaSource = new DefaultMediaSourceFactory(httpFactory, buildProgressiveExtractorsFactory(playUrl))
                        .setLoadErrorHandlingPolicy(loadErrorPolicy)
                        .createMediaSource(item);
            }

            exoPlayer = player;
            player.setMediaSource(mediaSource);
            if (pendingSeekMs > 0L) {
                seekGuardTargetMs = pendingSeekMs;
                seekGuardUntilMs = System.currentTimeMillis() + 2000L;
                sLastPositionMs = pendingSeekMs;
                player.seekTo(pendingSeekMs);
                pendingSeekMs = 0L;
            }
            player.setPlayWhenReady(true);
            player.prepare();
        } catch (Exception e) {
            String reason = e.getMessage() != null && !e.getMessage().isEmpty() ? e.getMessage() : "启动异常";
            sLastError = reason;
            if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);
            if (!isDockedMode && errorView != null) {
                errorView.setText("悬浮播放启动失败：" + reason + "\n点右上角返回应用观看");
                errorView.setVisibility(View.VISIBLE);
            }
        }
    }

    private void applyVolume() {
        if (exoPlayer == null) return;
        try {
            exoPlayer.setVolume((isMuted || isWarmingUp) ? 0f : 1f);
        } catch (Exception ignored) {
        }
    }

    private void togglePlayPause() {
        if (exoPlayer == null) return;
        try {
            if (subtitleSyncPrebuffering) {
                finishNativeSyncPrebuffer(true);
                syncPlayerTelemetry();
                updatePlayPauseButton();
                return;
            }
            if (exoPlayer.isPlaying()) {
                exoPlayer.pause();
                mainHandler.removeCallbacks(hideHudRunnable);
            } else {
                exoPlayer.play();
                scheduleHudAutoHide();
            }
            syncPlayerTelemetry();
            updatePlayPauseButton();
        } catch (Exception ignored) {
        }
    }

    private void updatePlayPauseButton() {
        if (centerPlayBtn == null) return;
        boolean playing = exoPlayer != null && exoPlayer.isPlaying();
        centerPlayBtn.setImageDrawable(new OverlayIconDrawable(
                playing ? OverlayIconDrawable.PAUSE : OverlayIconDrawable.PLAY,
                Color.WHITE
        ));
    }

    private void updateMuteButton() {
        if (muteBtn != null) {
            muteBtn.setImageDrawable(new OverlayIconDrawable(
                    isMuted ? OverlayIconDrawable.VOLUME_OFF : OverlayIconDrawable.VOLUME_ON,
                    isMuted ? Color.parseColor("#FCD34D") : Color.WHITE
            ));
        }
        if (statusDot != null) {
            statusDot.setBackground(roundedBg(
                    isMuted ? Color.parseColor("#FBBF24") : Color.parseColor("#34D399"),
                    Color.TRANSPARENT,
                    4
            ));
        }
    }

    private void updateRatioLabel() {
        if (ratioLabelView == null) return;
        String ratioText;
        if (Math.abs(aspectRatio - 16f / 9f) <= 0.1f) ratioText = "16:9";
        else if (Math.abs(aspectRatio - 9f / 16f) <= 0.08f) ratioText = "9:16";
        else if (Math.abs(aspectRatio - 4f / 3f) <= 0.08f) ratioText = "4:3";
        else if (Math.abs(aspectRatio - 1f) <= 0.06f) ratioText = "1:1";
        else ratioText = String.format(Locale.US, "%.1f:1", aspectRatio);
        ratioLabelView.setText(ratioText);
    }

    private void ensureSubtitleEngine() {
        if (subtitleEngine != null) return;
        try {
            subtitleEngine = new LiveSubtitleEngine(this, new LiveSubtitleEngine.Listener() {
                @Override
                public void onSubtitleUpdate(
                        String jaText,
                        String zhText,
                        boolean isFinal,
                        String statusText,
                        String engineLabel,
                        String activeEngineId
                ) {
                    try {
                        sSubtitleEngine = engineLabel != null ? engineLabel : "";
                        sSubtitleActiveEngine = activeEngineId != null ? activeEngineId : LiveSubtitleEngine.ENGINE_NONE;
                        sSubtitleStatus = statusText != null ? statusText : "";
                        boolean lookAhead = subtitleEngine != null && subtitleEngine.isLookAheadActive();
                        if (!lookAhead) {
                            sSubtitleJa = jaText != null ? jaText : "";
                            sSubtitleZh = zhText != null ? zhText : "";
                            sSubtitleSeq++;
                            renderNativeSubtitleOverlay();
                        } else if (sSubtitleJa.isEmpty() && sSubtitleZh.isEmpty()) {
                            renderNativeSubtitleOverlay();
                        }
                        if (sSubtitleEnabled) {
                            syncShadowLookAheadState(false);
                        }
                    } catch (Throwable t) {
                        CrashLogManager.recordThrowable(FloatingPipService.this, "pip_subtitle", "warn", "onSubtitleUpdate", t, Thread.currentThread().getName());
                    }
                }
            });
            subtitleEngine.setSyncListener(new LiveSubtitleEngine.SyncListener() {
                @Override
                public void onSyncCueReady(
                        final long cueStartMs,
                        final long cueEndMs,
                        final int measuredLatencyMs,
                        final int targetLeadMs
                ) {
                    sSubtitleMeasuredLatencyMs = measuredLatencyMs;
                    sSubtitleSyncLeadMs = targetLeadMs;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                if (!sRunning || !sSubtitleEnabled) return;
                                if (subtitleSyncPrebuffering && cueEndMs >= syncPrebufferTargetPosMs - 400L) {
                                    finishNativeSyncPrebuffer(true);
                                }
                            } catch (Throwable t) {
                                CrashLogManager.recordThrowable(FloatingPipService.this, "pip_subtitle", "warn", "onSyncCueReady", t, Thread.currentThread().getName());
                            }
                        }
                    });
                }
            });
            subtitleEngine.setEngineConfig(
                    sSubtitleEnginePref,
                    sSubtitleCloudProvider,
                    sSubtitleCloudEndpoint,
                    sSubtitleLocalModel,
                    sSubtitleSenseVoicePrecision,
                    sSubtitleTinyAsrDecodeMode,
                    sSubtitleOpenAsrQuant,
                    sSubtitleAsrLanguage,
                    sSubtitleAsrUseItn,
                    sSubtitleAsrThreads,
                    sSubtitleVadMode,
                    sSubtitleStreamingChunkMs,
                    sSubtitleStreamingOverlapMs,
                    sSubtitleSyncStrategy,
                    sSubtitleSyncOffsetMs
            );
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(this, "pip_subtitle", "error", "ensureSubtitleEngine", t, Thread.currentThread().getName());
            subtitleEngine = null;
            sSubtitleStatus = "字幕引擎初始化失败：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
        }
    }

    private void applySubtitleConfig(
            boolean enabled,
            String mode,
            String fontSize,
            String enginePref,
            String cloudProvider,
            String cloudEndpoint,
            boolean syncEnabled,
            boolean karaokeEnabled
    ) {
        try {
            boolean prevEnabled = sSubtitleEnabled;
            boolean prevSync = sSubtitleSyncEnabled;
            sSubtitleEnabled = enabled;
            sSubtitleMode = mode;
            sSubtitleFontSize = fontSize;
            sSubtitleEnginePref = LiveSubtitleEngine.normalizeEnginePreference(enginePref);
            sSubtitleCloudProvider = LiveSubtitleEngine.normalizeCloudProvider(cloudProvider);
            sSubtitleCloudEndpoint = cloudEndpoint != null ? cloudEndpoint.trim() : "";
            sSubtitleSyncEnabled = syncEnabled;
            sSubtitleKaraokeEnabled = karaokeEnabled;
            ensureSubtitleEngine();
            if (subtitleEngine != null) {
                subtitleEngine.setEngineConfig(
                        sSubtitleEnginePref,
                        sSubtitleCloudProvider,
                        sSubtitleCloudEndpoint,
                        sSubtitleLocalModel,
                        sSubtitleSenseVoicePrecision,
                        sSubtitleTinyAsrDecodeMode,
                        sSubtitleOpenAsrQuant,
                        sSubtitleAsrLanguage,
                        sSubtitleAsrUseItn,
                        sSubtitleAsrThreads,
                        sSubtitleVadMode,
                        sSubtitleStreamingChunkMs,
                        sSubtitleStreamingOverlapMs,
                        sSubtitleSyncStrategy,
                        sSubtitleSyncOffsetMs
                );
                subtitleEngine.setEnabled(enabled);
            }
            if (enabled) {
                startSubtitleKaraokeLoop();
                boolean shouldPrebuffer = (!prevEnabled || !prevSync) && syncEnabled;
                syncShadowLookAheadState(shouldPrebuffer);
            } else {
                stopSubtitleKaraokeLoop();
                releaseShadowSubtitlePlayer();
                finishNativeSyncPrebuffer(false);
            }
            lastRenderedJa = "";
            lastRenderedZh = "";
            lastRenderedLit = -1;
            lastRenderedActive = -1;
            updateSubtitleTypography();
            renderNativeSubtitleOverlay();
            refreshNotificationNow();
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(this, "pip_subtitle", "error", "applySubtitleConfig", t, Thread.currentThread().getName());
            sSubtitleStatus = "字幕切换异常：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
        }
    }

    private void startSubtitleKaraokeLoop() {
        if (subtitleTickActive) return;
        subtitleTickActive = true;
        subtitleTickCounter = 0;
        mainHandler.removeCallbacks(subtitleKaraokeTickRunnable);
        mainHandler.post(subtitleKaraokeTickRunnable);
    }

    private void stopSubtitleKaraokeLoop() {
        subtitleTickActive = false;
        mainHandler.removeCallbacks(subtitleKaraokeTickRunnable);
        sSubtitleKaraokeProgress = 0f;
    }

    private boolean isLowMemoryForShadowPlayer() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return false;
            if (am.isLowRamDevice()) return true;
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            // Skip concurrent second ExoPlayer decoder when free RAM drops below 650MB
            return mi.availMem > 0L && mi.availMem < 650L * 1024L * 1024L;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean canUseLookAheadSync() {
        if (!sRunning || !sSubtitleEnabled || !sSubtitleSyncEnabled) return false;
        if (exoPlayer == null || subtitleEngine == null || lastPlayUrl == null || lastPlayUrl.isEmpty()) return false;
        if (!subtitleEngine.isChunkedEngineActive()) return false;
        if (shadowSubtitlePlayer == null && isLowMemoryForShadowPlayer()) return false;
        try {
            if (exoPlayer.isCurrentMediaItemLive()) return false;
            long dur = exoPlayer.getDuration();
            return dur != C.TIME_UNSET && dur > 15000L;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void syncShadowLookAheadState(boolean forcePrebuffer) {
        if (!canUseLookAheadSync()) {
            if (shadowSubtitlePlayer != null) {
                releaseShadowSubtitlePlayer();
            }
            if (subtitleEngine != null && subtitleEngine.isLookAheadActive()) {
                subtitleEngine.setLookAheadActive(false);
            }
            if (subtitleSyncPrebuffering) {
                finishNativeSyncPrebuffer(true);
            }
            return;
        }

        boolean newlyCreated = (shadowSubtitlePlayer == null);
        if (newlyCreated) {
            startShadowSubtitlePlayer();
        }
        if (shadowSubtitlePlayer == null || subtitleEngine == null) return;

        if (!subtitleEngine.isLookAheadActive()) {
            subtitleEngine.setLookAheadActive(true);
        }
        if (newlyCreated || forcePrebuffer) {
            long mainPos = 0L;
            try {
                mainPos = Math.max(0L, exoPlayer.getCurrentPosition());
            } catch (Exception ignored) {
            }
            try {
                shadowSubtitlePlayer.seekTo(mainPos);
                shadowSubtitlePlayer.setPlaybackSpeed(1.28f);
                shadowSubtitlePlayer.setPlayWhenReady(true);
            } catch (Exception ignored) {
            }
            beginNativeSyncPrebuffer(mainPos);
        }
    }

    private void startShadowSubtitlePlayer() {
        releaseShadowSubtitlePlayer();
        if (subtitleEngine == null || lastPlayUrl == null || lastPlayUrl.isEmpty()) return;
        try {
            DefaultTrackSelector trackSelector = new DefaultTrackSelector(this);
            trackSelector.setParameters(
                    trackSelector.buildUponParameters()
                            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            );
            DefaultRenderersFactory shadowFactory = new DefaultRenderersFactory(this) {
                @Override
                protected AudioSink buildAudioSink(
                        Context context,
                        boolean enableFloatOutput,
                        boolean enableAudioOutputPlaybackParams
                ) {
                    LiveSubtitleEngine eng = subtitleEngine;
                    DefaultAudioSink.Builder builder = new DefaultAudioSink.Builder(context)
                            .setEnableFloatOutput(false);
                    if (eng != null) {
                        builder.setAudioProcessors(new AudioProcessor[]{ eng.getLookAheadAudioProcessor() });
                    }
                    return builder.build();
                }
            };
            AudioAttributes audioAttrs = new AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build();

            final ExoPlayer shadow = new ExoPlayer.Builder(this, shadowFactory)
                    .setTrackSelector(trackSelector)
                    .setAudioAttributes(audioAttrs, false)
                    .build();
            shadow.setVolume(0f);
            shadow.addListener(new Player.Listener() {
                @Override
                public void onPlayerError(PlaybackException error) {
                    // Fail-safe: silently fall back to direct audio tap so playback is never affected
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (shadowSubtitlePlayer == shadow) {
                                releaseShadowSubtitlePlayer();
                                if (subtitleEngine != null) {
                                    subtitleEngine.setLookAheadActive(false);
                                }
                                finishNativeSyncPrebuffer(true);
                            }
                        }
                    });
                }
            });

            DefaultHttpDataSource.Factory httpFactory = new DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(10000)
                    .setReadTimeoutMs(18000);
            DefaultLoadErrorHandlingPolicy loadErrorPolicy = new DefaultLoadErrorHandlingPolicy(2);

            MediaSource mediaSource;
            if (lastPlayIsHls) {
                MediaItem item = new MediaItem.Builder()
                        .setUri(lastPlayUrl)
                        .setMimeType(MimeTypes.APPLICATION_M3U8)
                        .build();
                DefaultHlsExtractorFactory extractorFactory = new DefaultHlsExtractorFactory(
                        DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
                                | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS,
                        true
                );
                mediaSource = new HlsMediaSource.Factory(httpFactory)
                        .setExtractorFactory(extractorFactory)
                        .setLoadErrorHandlingPolicy(loadErrorPolicy)
                        .setAllowChunklessPreparation(true)
                        .createMediaSource(item);
            } else {
                MediaItem item = MediaItem.fromUri(lastPlayUrl);
                mediaSource = new DefaultMediaSourceFactory(httpFactory, buildProgressiveExtractorsFactory(lastPlayUrl))
                        .setLoadErrorHandlingPolicy(loadErrorPolicy)
                        .createMediaSource(item);
            }

            shadowSubtitlePlayer = shadow;
            shadow.setMediaSource(mediaSource);
            long startPos = exoPlayer != null ? Math.max(0L, exoPlayer.getCurrentPosition()) : 0L;
            if (startPos > 0L) {
                shadow.seekTo(startPos);
            }
            shadow.setPlayWhenReady(true);
            shadow.prepare();
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(this, "pip_subtitle", "warn", "startShadowSubtitlePlayer", t, Thread.currentThread().getName());
            releaseShadowSubtitlePlayer();
            if (subtitleEngine != null) {
                subtitleEngine.setLookAheadActive(false);
            }
        }
    }

    private void releaseShadowSubtitlePlayer() {
        ExoPlayer shadow = shadowSubtitlePlayer;
        shadowSubtitlePlayer = null;
        if (shadow != null) {
            try {
                shadow.release();
            } catch (Exception ignored) {
            }
        }
    }

    private void beginNativeSyncPrebuffer(long targetPosMs) {
        if (exoPlayer == null || !sSubtitleEnabled || !sSubtitleSyncEnabled) return;
        // Silent background look-ahead catch-up: never freeze main playback or pop up disruptive sync prompts.
        resumeMainAfterSync = false;
        subtitleSyncPrebuffering = false;
        sSubtitleSyncBuffering = false;
        syncPrebufferStartedAtMs = System.currentTimeMillis();
        syncPrebufferTargetPosMs = Math.max(0L, targetPosMs);
        if (shadowSubtitlePlayer != null) {
            try {
                shadowSubtitlePlayer.setPlaybackSpeed(1.28f);
                shadowSubtitlePlayer.setPlayWhenReady(true);
            } catch (Exception ignored) {
            }
        }
    }

    private void finishNativeSyncPrebuffer(boolean resumeIfNeeded) {
        boolean wasBuffering = subtitleSyncPrebuffering;
        boolean shouldResume = resumeMainAfterSync;
        subtitleSyncPrebuffering = false;
        resumeMainAfterSync = false;
        sSubtitleSyncBuffering = false;
        if (wasBuffering && resumeIfNeeded && shouldResume && exoPlayer != null && sRunning) {
            try {
                exoPlayer.play();
            } catch (Exception ignored) {
            }
            syncPlayerTelemetry();
            updatePlayPauseButton();
        }
    }

    private void onMainPlayerSeeked(long targetMs) {
        if (subtitleEngine != null) {
            subtitleEngine.onSeek();
        }
        lastRenderedJa = "";
        lastRenderedZh = "";
        lastRenderedLit = -1;
        lastRenderedActive = -1;
        if (shadowSubtitlePlayer != null && canUseLookAheadSync()) {
            try {
                shadowSubtitlePlayer.seekTo(Math.max(0L, targetMs));
                shadowSubtitlePlayer.setPlaybackSpeed(1.28f);
                shadowSubtitlePlayer.setPlayWhenReady(true);
                beginNativeSyncPrebuffer(targetMs);
            } catch (Exception ignored) {
            }
        }
    }

    private void reconcileShadowSubtitleSync() {
        if (subtitleEngine == null || exoPlayer == null) return;
        sSubtitleSyncLeadMs = subtitleEngine.getTargetLeadMs();
        sSubtitleMeasuredLatencyMs = subtitleEngine.getMeasuredLatencyMs();
        sSubtitleMeasuredAsrMs = subtitleEngine.getMeasuredAsrMs();
        sSubtitleMeasuredTranslateMs = subtitleEngine.getMeasuredTranslateMs();
        sSubtitleMeasuredRtf = subtitleEngine.getMeasuredRtf();

        if (!canUseLookAheadSync()) {
            if (shadowSubtitlePlayer != null) {
                releaseShadowSubtitlePlayer();
            }
            if (subtitleEngine.isLookAheadActive()) {
                subtitleEngine.setLookAheadActive(false);
            }
            if (subtitleSyncPrebuffering) {
                finishNativeSyncPrebuffer(true);
            }
            return;
        }
        if (shadowSubtitlePlayer == null) {
            syncShadowLookAheadState(false);
            return;
        }

        long mainPos = 0L;
        long dur = 0L;
        boolean mainPlaying = false;
        long shadowPos = 0L;
        float mainSpeed = 1.0f;
        try {
            mainPos = Math.max(0L, exoPlayer.getCurrentPosition());
            dur = exoPlayer.getDuration();
            mainPlaying = exoPlayer.isPlaying();
            shadowPos = Math.max(0L, shadowSubtitlePlayer.getCurrentPosition());
            float sp = exoPlayer.getPlaybackParameters().speed;
            if (sp >= 0.25f && sp <= 4.0f) {
                mainSpeed = sp;
            }
        } catch (Exception ignored) {
            return;
        }

        int targetLead = subtitleEngine.getTargetLeadMs();
        long leadMs = shadowPos - mainPos;

        if (subtitleSyncPrebuffering) {
            long elapsed = System.currentTimeMillis() - syncPrebufferStartedAtMs;
            boolean hasCue = subtitleEngine.hasQueuedCueNear(syncPrebufferTargetPosMs, targetLead + 1500L);
            if (hasCue || leadMs >= targetLead || elapsed >= 4200L) {
                finishNativeSyncPrebuffer(true);
            } else {
                try {
                    shadowSubtitlePlayer.setPlayWhenReady(true);
                } catch (Exception ignored) {
                }
            }
            return;
        }

        if (!mainPlaying) {
            // Pause shadow once lead window is filled so paused videos never waste CPU/quota
            try {
                boolean needFill = leadMs < targetLead - 250L;
                shadowSubtitlePlayer.setPlaybackSpeed(needFill ? Math.min(1.28f, Math.max(1.08f, mainSpeed * 1.2f)) : mainSpeed);
                shadowSubtitlePlayer.setPlayWhenReady(needFill);
            } catch (Exception ignored) {
            }
            return;
        }

        long driftMs = (long) targetLead - leadMs;
        if (leadMs < -2000L || leadMs > targetLead + 4600L) {
            // Only hard-seek shadow after real drift/recovery; keep target close so no dialogue is skipped
            long desired = mainPos + Math.min(1800L, targetLead);
            if (dur > 0L && dur != C.TIME_UNSET) {
                desired = Math.min(Math.max(0L, dur - 500L), desired);
            }
            try {
                shadowSubtitlePlayer.seekTo(Math.max(0L, desired));
                shadowSubtitlePlayer.setPlaybackSpeed(Math.min(2.5f, mainSpeed * 1.28f));
                shadowSubtitlePlayer.setPlayWhenReady(true);
            } catch (Exception ignored) {
            }
        } else if (leadMs > targetLead + 2400L) {
            // Too far ahead even after gentle slow-down; pause shadow until main playhead catches up
            try {
                shadowSubtitlePlayer.setPlaybackSpeed(mainSpeed);
                shadowSubtitlePlayer.setPlayWhenReady(false);
            } catch (Exception ignored) {
            }
        } else if (driftMs > 220L) {
            // Smooth proportional catch-up (1.06x..1.32x) — never drops words or jars audio buffers
            float ratio = Math.max(1.06f, Math.min(1.32f, 1.0f + (driftMs / 4200f)));
            try {
                shadowSubtitlePlayer.setPlaybackSpeed(Math.min(2.6f, mainSpeed * ratio));
                shadowSubtitlePlayer.setPlayWhenReady(true);
            } catch (Exception ignored) {
            }
        } else if (driftMs < -220L) {
            // Smooth proportional slow-down (0.78x..0.94x) — eliminates harsh pause/resume jitter
            float ratio = Math.max(0.78f, Math.min(0.94f, 1.0f + (driftMs / 4800f)));
            try {
                shadowSubtitlePlayer.setPlaybackSpeed(Math.max(0.5f, mainSpeed * ratio));
                shadowSubtitlePlayer.setPlayWhenReady(true);
            } catch (Exception ignored) {
            }
        } else {
            try {
                shadowSubtitlePlayer.setPlaybackSpeed(mainSpeed);
                shadowSubtitlePlayer.setPlayWhenReady(true);
            } catch (Exception ignored) {
            }
        }
    }

    private void onSubtitleKaraokeTick() {
        try {
            if (exoPlayer == null || subtitleEngine == null) return;
            long mainPos = 0L;
            boolean mainPlaying = false;
            try {
                mainPos = Math.max(0L, exoPlayer.getCurrentPosition());
                mainPlaying = exoPlayer.isPlaying();
            } catch (Throwable ignored) {
            }
            subtitleEngine.getAudioProcessor().updateMediaClockAnchor(mainPos, mainPlaying);

            ExoPlayer shadow = shadowSubtitlePlayer;
            if (shadow != null) {
                try {
                    long shadowPos = Math.max(0L, shadow.getCurrentPosition());
                    boolean shadowPlaying = shadow.isPlaying();
                    subtitleEngine.getLookAheadAudioProcessor().updateMediaClockAnchor(shadowPos, shadowPlaying);
                } catch (Throwable ignored) {
                }
            }

            subtitleTickCounter++;
            if (subtitleTickCounter % 10 == 0) {
                reconcileShadowSubtitleSync();
            }

            LiveSubtitleEngine.ActiveSubtitleFrame frame = subtitleEngine.sampleActiveCue(mainPos);
            boolean lookAhead = subtitleEngine.isLookAheadActive();

            if (lookAhead) {
                boolean textChanged = !frame.ja.equals(sSubtitleJa) || !frame.zh.equals(sSubtitleZh);
                if (textChanged) {
                    sSubtitleJa = frame.ja;
                    sSubtitleZh = frame.zh;
                    sSubtitleSeq++;
                }
            }
            sSubtitleKaraokeProgress = frame.hasCue ? frame.progress : 0f;

            boolean visualChanged = !frame.ja.equals(lastRenderedJa)
                    || !frame.zh.equals(lastRenderedZh)
                    || frame.litCount != lastRenderedLit
                    || frame.activeCharIndex != lastRenderedActive
                    || sSubtitleKaraokeEnabled != lastRenderedKaraoke;
            if (visualChanged) {
                lastRenderedJa = frame.ja;
                lastRenderedZh = frame.zh;
                lastRenderedLit = frame.litCount;
                lastRenderedActive = frame.activeCharIndex;
                lastRenderedKaraoke = sSubtitleKaraokeEnabled;
                renderSubtitleFrameToOverlay(frame);
            }
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(this, "pip_subtitle", "warn", "onSubtitleKaraokeTick", t, Thread.currentThread().getName());
        }
    }

    private CharSequence buildNativeKaraokeText(
            String ja,
            int litCount,
            int activeIdx,
            boolean jaOnlyMode
    ) {
        if (!sSubtitleKaraokeEnabled || ja == null || ja.isEmpty()) {
            return ja != null ? ja : "";
        }
        try {
            int len = ja.length();
            int safeLit = Math.max(0, Math.min(len, litCount));
            SpannableStringBuilder ssb = new SpannableStringBuilder(ja);
            int spokenColor = Color.parseColor("#FDE047"); // Warm luminous karaoke gold
            int activeColor = Color.parseColor("#FFFFFF"); // Crisp glowing active syllable
            int upcomingColor = jaOnlyMode ? Color.parseColor("#CBD5E1") : Color.parseColor("#94A3B8");

            if (safeLit > 0) {
                ssb.setSpan(new ForegroundColorSpan(spokenColor), 0, safeLit, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new StyleSpan(Typeface.BOLD), 0, safeLit, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            int restStart = safeLit;
            if (activeIdx >= safeLit && activeIdx < len) {
                ssb.setSpan(new ForegroundColorSpan(activeColor), activeIdx, activeIdx + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new StyleSpan(Typeface.BOLD), activeIdx, activeIdx + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                restStart = activeIdx + 1;
            }
            if (restStart < len) {
                ssb.setSpan(new ForegroundColorSpan(upcomingColor), restStart, len, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            return ssb;
        } catch (Throwable ignored) {
            return ja;
        }
    }

    private void renderSubtitleFrameToOverlay(LiveSubtitleEngine.ActiveSubtitleFrame frame) {
        if (subtitleContainer == null || subtitleZhView == null || subtitleJaView == null) return;
        mainHandler.removeCallbacks(hideSubtitleRunnable);

        if (!sSubtitleEnabled) {
            subtitleContainer.animate().cancel();
            subtitleContainer.setAlpha(0f);
            subtitleContainer.setVisibility(View.GONE);
            return;
        }

        String ja = frame != null ? frame.ja.trim() : "";
        String zh = frame != null ? frame.zh.trim() : "";
        String mode = sSubtitleMode != null ? sSubtitleMode : "bilingual";

        boolean hasSpeech = !ja.isEmpty() || !zh.isEmpty();
        if (!hasSpeech) {
            // Keep the subtitle area 100% clean during silent gaps — never flash intermittent sync/status prompts
            subtitleContainer.animate().cancel();
            subtitleContainer.setAlpha(0f);
            subtitleContainer.setVisibility(View.GONE);
            return;
        }

        if ("ja".equals(mode)) {
            subtitleZhView.setVisibility(View.GONE);
            if (!ja.isEmpty()) {
                subtitleJaView.setText(buildNativeKaraokeText(ja, frame.litCount, frame.activeCharIndex, true));
                if (!sSubtitleKaraokeEnabled) {
                    subtitleJaView.setTextColor(Color.WHITE);
                }
            } else {
                subtitleJaView.setText(zh);
                subtitleJaView.setTextColor(Color.WHITE);
            }
            subtitleJaView.setVisibility(View.VISIBLE);
        } else if ("zh".equals(mode)) {
            subtitleJaView.setVisibility(View.GONE);
            subtitleZhView.setText(zh.isEmpty() ? ja : zh);
            subtitleZhView.setVisibility(View.VISIBLE);
        } else {
            if (!zh.isEmpty()) {
                subtitleZhView.setText(zh);
                subtitleZhView.setVisibility(View.VISIBLE);
            } else {
                subtitleZhView.setVisibility(View.GONE);
            }
            if (!ja.isEmpty()) {
                subtitleJaView.setText(buildNativeKaraokeText(ja, frame.litCount, frame.activeCharIndex, false));
                if (!sSubtitleKaraokeEnabled) {
                    subtitleJaView.setTextColor(Color.parseColor("#CBD5E1"));
                }
                subtitleJaView.setVisibility(View.VISIBLE);
            } else {
                subtitleJaView.setVisibility(View.GONE);
            }
        }

        showSubtitleContainerAnimated();
        if (frame == null || !frame.isLookAheadCue) {
            mainHandler.postDelayed(hideSubtitleRunnable, 5500L);
        }
    }

    private void updateSubtitleTypography() {
        if (subtitleZhView == null || subtitleJaView == null) return;
        float scale = isDockedMode ? 1.0f : 0.84f;
        float zhSp;
        float jaSp;
        if ("sm".equals(sSubtitleFontSize)) {
            zhSp = 11.5f * scale;
            jaSp = 9.5f * scale;
        } else if ("lg".equals(sSubtitleFontSize)) {
            zhSp = 15.5f * scale;
            jaSp = 12.0f * scale;
        } else {
            zhSp = 13.5f * scale;
            jaSp = 10.5f * scale;
        }
        subtitleZhView.setTextSize(zhSp);
        subtitleJaView.setTextSize(jaSp);
        if (subtitleContainer != null && subtitleContainer.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) subtitleContainer.getLayoutParams();
            lp.bottomMargin = isDockedMode ? dp(8) : dp(10);
            subtitleContainer.setLayoutParams(lp);
        }
    }

    private void renderNativeSubtitleOverlay() {
        if (subtitleEngine != null && exoPlayer != null) {
            long pos = 0L;
            try {
                pos = Math.max(0L, exoPlayer.getCurrentPosition());
            } catch (Exception ignored) {
            }
            renderSubtitleFrameToOverlay(subtitleEngine.sampleActiveCue(pos));
            return;
        }
        if (subtitleContainer == null || subtitleZhView == null || subtitleJaView == null) return;
        mainHandler.removeCallbacks(hideSubtitleRunnable);
        subtitleContainer.animate().cancel();
        subtitleContainer.setAlpha(0f);
        subtitleContainer.setVisibility(View.GONE);
    }

    private void showSubtitleContainerAnimated() {
        if (subtitleContainer == null) return;
        subtitleContainer.animate().cancel();
        if (subtitleContainer.getVisibility() != View.VISIBLE || subtitleContainer.getAlpha() < 0.95f) {
            subtitleContainer.setVisibility(View.VISIBLE);
            subtitleContainer.animate().alpha(1f).setDuration(55L).start();
        }
    }

    private void releaseSubtitleEngine() {
        stopSubtitleKaraokeLoop();
        releaseShadowSubtitlePlayer();
        subtitleSyncPrebuffering = false;
        resumeMainAfterSync = false;
        sSubtitleSyncBuffering = false;
        mainHandler.removeCallbacks(hideSubtitleRunnable);
        if (subtitleEngine != null) {
            try {
                subtitleEngine.release();
            } catch (Exception ignored) {
            }
            subtitleEngine = null;
        }
        sSubtitleJa = "";
        sSubtitleZh = "";
        sSubtitleStatus = "";
        sSubtitleEngine = "";
        sSubtitleActiveEngine = LiveSubtitleEngine.ENGINE_NONE;
        sSubtitleKaraokeProgress = 0f;
    }

    private void releaseExoPlayer() {
        releaseShadowSubtitlePlayer();
        subtitleSyncPrebuffering = false;
        resumeMainAfterSync = false;
        sSubtitleSyncBuffering = false;
        if (exoPlayer != null) {
            try {
                if (textureView != null) {
                    exoPlayer.clearVideoTextureView(textureView);
                }
            } catch (Exception ignored) {
            }
            try {
                exoPlayer.release();
            } catch (Exception ignored) {
            }
            exoPlayer = null;
        }
        sPlaying = false;
        sBuffering = false;
        seekGuardTargetMs = -1L;
    }

    private void removeOverlayView() {
        if (rootView != null && windowManager != null) {
            try {
                windowManager.removeView(rootView);
            } catch (Exception ignored) {
            }
        }
        rootView = null;
        hasLastWmLayout = false;
        lastWmX = Integer.MIN_VALUE;
        lastWmY = Integer.MIN_VALUE;
        lastWmW = -1;
        lastWmH = -1;
        lastWmFlags = -1;
        lastBgFillColor = 0;
        lastBgStrokeColor = -1;
        lastBgRadiusDp = -1;
        lastDockedElevationDp = -1;
    }

    private void stopSelfClean() {
        isWarmingUp = false;
        sWarmingUp = false;
        sRunning = false;
        sReady = false;
        sFirstFrameRendered = false;
        sRevealed = false;
        sPlaying = false;
        sBuffering = false;
        sUsingWebViewRelay = false;
        sCurrentUrl = "";
        mainHandler.removeCallbacks(positionSyncRunnable);
        mainHandler.removeCallbacks(hideHudRunnable);
        mainHandler.removeCallbacks(warmupWatchdogRunnable);
        mainHandler.removeCallbacks(dismissFallbackRunnable);
        if (pendingSeekRunnable != null) {
            mainHandler.removeCallbacks(pendingSeekRunnable);
            pendingSeekRunnable = null;
        }
        cancelSizeAnimator();
        cancelMorphAnimator();
        releaseSubtitleEngine();
        releaseExoPlayer();
        releaseMediaSession();
        stopProxy();
        removeOverlayView();
        try {
            stopForeground(true);
        } catch (Exception ignored) {
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        isWarmingUp = false;
        sWarmingUp = false;
        sInstance = null;
        sRunning = false;
        sReady = false;
        sFirstFrameRendered = false;
        sRevealed = false;
        sPlaying = false;
        sBuffering = false;
        sCurrentUrl = "";
        mainHandler.removeCallbacks(positionSyncRunnable);
        mainHandler.removeCallbacks(hideHudRunnable);
        mainHandler.removeCallbacks(warmupWatchdogRunnable);
        mainHandler.removeCallbacks(dismissFallbackRunnable);
        cancelSizeAnimator();
        cancelMorphAnimator();
        releaseSubtitleEngine();
        releaseExoPlayer();
        releaseMediaSession();
        stopProxy();
        removeOverlayView();
        super.onDestroy();
    }
}
