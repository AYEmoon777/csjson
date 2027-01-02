package com.streamforge.cloudstream

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.TextureView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Active YouTube-style in-app player session hosted seamlessly inside NativeMainActivity.
 */
data class NativeYoutubePlayerSession(
    val historyKey: String,
    val title: String,
    val baseTitle: String,
    val siteName: String,
    val streamUrl: String,
    val pageUrl: String,
    val detailUrl: String,
    val posterUrl: String,
    val referer: String,
    val origin: String,
    val userAgent: String,
    val cookie: String,
    val isHls: Boolean,
    val useProxy: Boolean,
    val startPositionMs: Long = 0L,
    val episodeLabel: String = "",
    val playlistJson: String = "",
    val episodeIndex: Int = -1,
    val playLinesJson: String = "",
    val activeLineIndex: Int = 0,
    val lineName: String = "",
    val plot: String = "",
    val releaseDate: String = "",
    val score: String = "",
    val originTabName: String = "EXTRACTOR",
    val minimized: Boolean = false,
    val enterNonce: Long = System.currentTimeMillis(),
    val preferNoReferer: Boolean = false,
    val recapturingMessage: String = "",
)

/**
 * 100% faithful pure-native Jetpack Compose + Media3 ExoPlayer port of the Web YouTube-style player:
 * - Top-docked playback flush below NativeTopBar with unified companion sheet (VideoTitleInfoCard + WatchHistory).
 * - Smooth follow-finger pull-down morph into bottom-right in-app floating mini player (drag + rubber-band + 2-finger pinch resize).
 * - Pull-down on VideoTitleInfoCard glides borderless video into centered Portrait Fullscreen with cinema black backdrop.
 * - Tapping VideoTitleInfoCard opens the docked VideoDetailDrawer anchored flush to player bottom edge (drag-halfway dismiss).
 * - Seamless handoff to NativeComposePlayerActivity (landscape fullscreen cinema) or FloatingPipService (system-top overlay).
 */
@OptIn(UnstableApi::class)
@Composable
fun NativeYoutubePlayerOverlay(
    session: NativeYoutubePlayerSession,
    snapshot: NativeAppSnapshot,
    playerPrefs: NativePlayerPrefs,
    topBarBottomDp: Float,
    onMinimizedChange: (Boolean) -> Unit,
    onUpdateSession: (NativeYoutubePlayerSession) -> Unit,
    onPersistProgress: (historyKey: String, posMs: Long, durMs: Long, episodeLabel: String, streamUrl: String, isHls: Boolean) -> Unit,
    onUpdateTags: (String, List<String>) -> Unit,
    onSwitchHistoryItem: (NativeWatchHistoryItem) -> Unit,
    onOpenHistoryPlayPage: (NativeWatchHistoryItem) -> Unit = {},
    onOpenLandscapeFullscreen: (NativeYoutubePlayerSession, Long) -> Unit,
    onOpenAsrSettings: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    onRecaptureHistoryItem: (NativeWatchHistoryItem) -> Unit,
    onBrowserRecaptureHistoryItem: ((NativeWatchHistoryItem) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val gestureMemory = remember { NativeStore.getGestureMemory(context) }
    val latestSession by rememberUpdatedState(session)
    val latestSnapshot by rememberUpdatedState(snapshot)
    val latestPrefs by rememberUpdatedState(playerPrefs)
    val latestOnMinimizedChange by rememberUpdatedState(onMinimizedChange)
    val latestOnPersistProgress by rememberUpdatedState(onPersistProgress)
    val latestOnRecaptureHistoryItem by rememberUpdatedState(onRecaptureHistoryItem)

    // Core transition animatables:
    // ytProgress: 0f = Top-Docked Expanded, 1f = Bottom-Right Floating Mini
    // portraitFsProgress: 0f = Docked, 1f = Centered Portrait Fullscreen
    val ytProgress = remember { Animatable(if (session.minimized) 1f else 0f) }
    val portraitFsProgress = remember { Animatable(0f) }
    var isYtDragging by remember { mutableStateOf(false) }
    var isPortraitFsDragging by remember { mutableStateOf(false) }
    var isMiniDragging by remember { mutableStateOf(false) }
    var liveDragYtProgress by remember { mutableFloatStateOf(-1f) }
    var liveDragFsProgress by remember { mutableFloatStateOf(-1f) }
    var stageCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var attachedTextureView by remember { mutableStateOf<TextureView?>(null) }
    var customMiniRect by remember { mutableStateOf<NativePipRect?>(null) }
    var preferredMiniWidthDp by remember {
        mutableFloatStateOf(FloatingPipService.getSavedPreferredWidthDp(context).toFloat())
    }
    var resizeBadgeText by remember { mutableStateOf<String?>(null) }
    var detailDrawerOpen by remember { mutableStateOf(!session.minimized) }
    var showExternalPicker by remember { mutableStateOf(false) }

    // Playback state
    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var isMuted by remember { mutableStateOf(false) }
    var playbackError by remember { mutableStateOf("") }
    var positionMs by remember { mutableLongStateOf(session.startPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var videoWidth by remember { mutableIntStateOf(16) }
    var videoHeight by remember { mutableIntStateOf(9) }
    var controlsVisible by remember { mutableStateOf(true) }
    var hudTick by remember { mutableIntStateOf(0) }
    var currentPlaybackSpeed by remember {
        mutableFloatStateOf(playerPrefs.playbackSpeed.coerceIn(0.5f, 2.0f))
    }
    var isSpeedBoost2x by remember { mutableStateOf(false) }
    var seekFeedback by remember { mutableStateOf<Triple<String, Int, Long>?>(null) } // side, totalDeltaSec, pulseId
    var edgeScrubbing by remember { mutableStateOf(false) }
    var edgeScrubRatio by remember { mutableFloatStateOf(0f) }
    var retryStage by remember { mutableIntStateOf(0) }
    var activeForceHls by remember { mutableStateOf(false) }
    var activeStripReferer by remember { mutableStateOf(false) }
    var activeForceLocalProxy by remember { mutableStateOf(false) }
    var loadGeneration by remember { mutableIntStateOf(0) }
    var overlayDisposed by remember { mutableStateOf(false) }
    var autoSilentRecaptureForKeyNonce by remember { mutableStateOf("") }

    // Lossless video slices, highlight preview reel, and multi-line episode resolving state
    var showSlicesSheet by remember { mutableStateOf(false) }
    var videoSlices by remember(session.streamUrl) {
        mutableStateOf<List<NativeVideoMediaTools.NativeVideoSliceItem>>(emptyList())
    }
    var previewReel by remember(session.streamUrl) {
        mutableStateOf<NativeVideoMediaTools.NativeGeneratedPreviewReel?>(null)
    }
    var reelPlaying by remember { mutableStateOf(false) }
    var reelMuted by remember { mutableStateOf(false) }
    var reelSegmentIndex by remember { mutableIntStateOf(0) }
    var reelSavedVolume by remember { mutableFloatStateOf(1f) }
    var resolvingEpUrl by remember { mutableStateOf("") }

    // Live bilingual subtitles state
    var subtitleEnabled by remember { mutableStateOf(playerPrefs.subtitleEnabled) }
    var subtitleOriginal by remember { mutableStateOf("") }
    var subtitleTranslated by remember { mutableStateOf("") }

    // YouTube-style real-time Network Latency & CDN Node Health HUD state
    var showNetworkStats by remember { mutableStateOf(false) }
    var netHealthLevel by remember { mutableStateOf(NativeNetworkHealthLevel.PROBING) }

    // Embedded LiveSubtitleEngine + Media3 ExoPlayer (with TextureView for 60fps Compose transforms)
    val subtitleEngine = remember {
        LiveSubtitleEngine(
            context.applicationContext,
            LiveSubtitleEngine.Listener { orig, trans, _, _, _, _ ->
                subtitleOriginal = orig ?: ""
                subtitleTranslated = trans ?: ""
            },
        )
    }

    val exoPlayer = remember {
        val renderersFactory = object : DefaultRenderersFactory(context.applicationContext) {
            override fun buildAudioSink(
                ctx: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean,
            ): AudioSink {
                return DefaultAudioSink.Builder(ctx)
                    .setEnableFloatOutput(false)
                    .setAudioProcessors(arrayOf<AudioProcessor>(subtitleEngine.audioProcessor))
                    .build()
            }
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(7000, 22000, 900, 1400)
            .build()
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(context.applicationContext, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    fun applySubtitleEngineConfig(prefs: NativePlayerPrefs) {
        try {
            NativeKeystoreAndBrainEngine.applySubtitleTranslationConfig(context)
            subtitleEngine.setEngineConfig(
                prefs.enginePref,
                prefs.cloudProvider,
                prefs.cloudEndpoint,
                prefs.localModel,
                prefs.precision,
                prefs.tinyAsrDecodeMode,
                prefs.openAsrQuant,
                prefs.asrLanguage,
                prefs.asrUseItn,
                prefs.asrThreads,
                prefs.vadMode,
                prefs.streamingChunkMs,
                prefs.streamingOverlapMs,
                prefs.syncStrategy,
                prefs.syncOffsetMs,
            )
        } catch (_: Throwable) {
        }
    }

    fun describePlaybackError(error: PlaybackException): String {
        var cur: Throwable? = error.cause
        var depth = 0
        while (cur != null && depth < 6) {
            when (cur) {
                is HttpDataSource.InvalidResponseCodeException -> {
                    val code = cur.responseCode
                    return when (code) {
                        403 -> "HTTP 403（防盗链拒绝或链接已过期）"
                        404, 410 -> "HTTP $code（资源不存在或已失效）"
                        401 -> "HTTP 401（需要站点登录/Cookie）"
                        else -> "HTTP $code（源站响应异常）"
                    }
                }
                is UnrecognizedInputFormatException -> return "格式不识别（非标准MP4/HLS清单）"
                is ParserException -> return "流清单解析失败（可能是伪装分片或加密）"
                is HttpDataSource.HttpDataSourceException -> {
                    val m = cur.cause?.message ?: cur.message ?: ""
                    if (m.contains("Unable to resolve host", true)) return "域名解析失败（检查网络或代理）"
                    if (m.contains("timeout", true) || m.contains("timed out", true)) return "连接源站超时（检查网络或代理）"
                    if (m.contains("SSL", true) || m.contains("Cert", true)) return "HTTPS 证书校验异常"
                    if (m.isNotBlank()) return "网络读取失败：${m.take(48)}"
                }
            }
            cur = cur.cause
            depth++
        }
        return error.message ?: error.errorCodeName
    }

    fun isDisguisedHlsUrl(rawUrl: String): Boolean {
        val low = rawUrl.trim().lowercase(Locale.US)
        if (low.isEmpty()) return false
        val path = low.substringBefore('?').substringBefore('#')
        if (path.contains("f4splay.") || path.contains("/u/") || path.contains("/v/eyj") || Regex("/hls\\d*/").containsMatchIn(path)) {
            return true
        }
        if (path.endsWith(".txt") && !path.endsWith(".vtt") && !path.endsWith(".srt")) {
            return true
        }
        val hasKnownStdExt = path.endsWith(".m3u8") || path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".webm") || path.endsWith(".flv")
        return !hasKnownStdExt
    }

    fun buildYoutubeMediaSource(
        resolvedUrl: String,
        likelyHls: Boolean,
        usingLocalProxy: Boolean,
        effectiveReferer: String,
        effectiveOrigin: String,
        effectiveUa: String,
        effectiveCookie: String,
        allowChunkless: Boolean = true,
    ): MediaSource {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(22000)
        if (!usingLocalProxy) {
            val hdrs = LinkedHashMap<String, String>()
            if (effectiveReferer.isNotBlank()) hdrs["Referer"] = effectiveReferer
            if (effectiveOrigin.isNotBlank()) hdrs["Origin"] = effectiveOrigin
            if (effectiveUa.isNotBlank()) {
                hdrs["User-Agent"] = effectiveUa
                httpFactory.setUserAgent(effectiveUa)
            }
            if (effectiveCookie.isNotBlank()) hdrs["Cookie"] = effectiveCookie
            if (hdrs.isNotEmpty()) httpFactory.setDefaultRequestProperties(hdrs)
        }

        val itemBuilder = MediaItem.Builder().setUri(Uri.parse(resolvedUrl))
        if (likelyHls) {
            itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
            return HlsMediaSource.Factory(httpFactory)
                .setAllowChunklessPreparation(allowChunkless)
                .createMediaSource(itemBuilder.build())
        }
        return DefaultMediaSourceFactory(context.applicationContext)
            .setDataSourceFactory(httpFactory)
            .createMediaSource(itemBuilder.build())
    }

    fun loadSessionIntoPlayer(
        s: NativeYoutubePlayerSession,
        stripReferer: Boolean = false,
        forceHls: Boolean = false,
        allowChunkless: Boolean = true,
        forceLocalProxy: Boolean = false,
        stage: Int = 0,
    ) {
        val gen = ++loadGeneration
        playbackError = ""
        isBuffering = true
        retryStage = stage
        activeForceHls = forceHls
        activeStripReferer = stripReferer
        activeForceLocalProxy = forceLocalProxy
        subtitleOriginal = ""
        subtitleTranslated = ""
        if (stage == 0) {
            durationMs = 0L
        }
        val cleanUrl = s.streamUrl.trim()
        if (cleanUrl.isEmpty()) {
            if (s.recapturingMessage.isNotBlank()) {
                playbackError = ""
                isBuffering = true
            } else {
                playbackError = "播放失败：暂未获取到有效直链，可点「静默重抓」或「浏览器抓流」"
                isBuffering = false
            }
            return
        }
        val effectiveStripRef = stripReferer || s.preferNoReferer
        val effectiveReferer = if (effectiveStripRef) "" else s.referer.trim()
        val effectiveOrigin = if (effectiveStripRef) "" else s.origin.trim()
        val effectiveUa = s.userAgent.trim()
        val effectiveCookie = s.cookie.trim()
        val effectiveHls = forceHls || s.isHls || NativeStore.isHlsStreamUrl(cleanUrl)
        val useUpstreamSocks = s.useProxy && ProxyRouter.isEnabled()
        val hasCustomStreamHeaders = effectiveReferer.isNotBlank() || effectiveOrigin.isNotBlank() || effectiveCookie.isNotBlank()
        val useHlsLoopback = effectiveHls && (forceLocalProxy || useUpstreamSocks || hasCustomStreamHeaders || isDisguisedHlsUrl(cleanUrl))
        val useProgressiveLoopback = !effectiveHls && useUpstreamSocks
        val usingLocalProxy = useHlsLoopback || useProgressiveLoopback

        scope.launch {
            val resolvedUrl = withContext(Dispatchers.IO) {
                LocalMediaProxy.getInstance().bindContext(context.applicationContext)
                if (useHlsLoopback) {
                    try {
                        LocalMediaProxy.getInstance().registerHls(
                            cleanUrl,
                            effectiveReferer,
                            effectiveOrigin,
                            effectiveUa,
                            effectiveCookie,
                            useUpstreamSocks,
                            s.pageUrl,
                            effectiveStripRef,
                        ).ifBlank { cleanUrl }
                    } catch (_: Throwable) {
                        cleanUrl
                    }
                } else if (useProgressiveLoopback) {
                    try {
                        LocalMediaProxy.getInstance().register(
                            cleanUrl,
                            effectiveReferer,
                            effectiveOrigin,
                            effectiveUa,
                            effectiveCookie,
                            true,
                            "stream.mp4",
                        ).ifBlank { cleanUrl }
                    } catch (_: Throwable) {
                        cleanUrl
                    }
                } else {
                    cleanUrl
                }
            }
            if (overlayDisposed || gen != loadGeneration) return@launch
            try {
                val ms = buildYoutubeMediaSource(
                    resolvedUrl = resolvedUrl,
                    likelyHls = effectiveHls,
                    usingLocalProxy = usingLocalProxy && resolvedUrl != cleanUrl,
                    effectiveReferer = effectiveReferer,
                    effectiveOrigin = effectiveOrigin,
                    effectiveUa = effectiveUa,
                    effectiveCookie = effectiveCookie,
                    allowChunkless = allowChunkless,
                )
                exoPlayer.setSeekParameters(if (effectiveHls) SeekParameters.DEFAULT else SeekParameters.CLOSEST_SYNC)
                exoPlayer.setPlaybackSpeed(currentPlaybackSpeed.coerceIn(0.5f, 2.0f))
                exoPlayer.volume = if (isMuted) 0f else 1f
                exoPlayer.setMediaSource(ms)
                if (s.startPositionMs > 0L) {
                    exoPlayer.seekTo(s.startPositionMs)
                    positionMs = s.startPositionMs
                } else {
                    positionMs = 0L
                }
                exoPlayer.playWhenReady = true
                exoPlayer.prepare()
                subtitleEngine.onSeek()
            } catch (t: Throwable) {
                playbackError = t.message ?: "播放器加载失败"
                isBuffering = false
            }
        }
    }

    // Load or switch stream when URL/nonce/recapture state changes (always open info card when playing/switching in expanded view)
    LaunchedEffect(session.streamUrl, session.enterNonce, session.recapturingMessage) {
        if (!session.minimized) {
            detailDrawerOpen = true
        }
        applySubtitleEngineConfig(latestPrefs)
        try {
            subtitleEngine.setEnabled(subtitleEnabled)
        } catch (_: Throwable) {
        }
        loadSessionIntoPlayer(
            session,
            stripReferer = session.preferNoReferer,
            forceHls = false,
            allowChunkless = true,
            forceLocalProxy = false,
            stage = 0,
        )
    }

    // Sync external minimized requests (e.g. switching tabs auto-minimizes to mini window)
    LaunchedEffect(session.minimized) {
        if (isYtDragging) return@LaunchedEffect
        val target = if (session.minimized) 1f else 0f
        if (session.minimized) {
            detailDrawerOpen = false
            if (ytProgress.value < 0.5f) {
                customMiniRect = null
            }
            if (portraitFsProgress.value > 0.01f) {
                portraitFsProgress.animateTo(0f, tween(180))
            }
        }
        if (abs(ytProgress.value - target) > 0.01f) {
            ytProgress.animateTo(
                targetValue = target,
                animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
            )
        }
        // Once expanded back to top-docked, clear stale custom mini coordinates so next drag-down
        // or minimize button always lands cleanly in the bottom-right corner.
        if (!session.minimized && ytProgress.value <= 0.02f) {
            customMiniRect = null
        }
    }

    // Sync subtitle & speed preferences when returning from settings/fullscreen
    LaunchedEffect(playerPrefs) {
        applySubtitleEngineConfig(playerPrefs)
        val nextSpeed = playerPrefs.playbackSpeed.coerceIn(0.5f, 2.0f)
        if (!isSpeedBoost2x && abs(currentPlaybackSpeed - nextSpeed) > 0.01f) {
            currentPlaybackSpeed = nextSpeed
            exoPlayer.setPlaybackSpeed(nextSpeed)
        }
    }

    // Attach ExoPlayer listeners & cleanup cleanly on dispose
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing && latestSession.historyKey.isNotBlank()) {
                    val pos = max(0L, exoPlayer.currentPosition)
                    val dur = max(0L, exoPlayer.duration)
                    latestOnPersistProgress(
                        latestSession.historyKey,
                        pos,
                        dur,
                        latestSession.episodeLabel,
                        latestSession.streamUrl,
                        latestSession.isHls,
                    )
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playbackError = ""
                    durationMs = max(0L, exoPlayer.duration)
                }
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    videoWidth = size.width
                    videoHeight = size.height
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val curHls = activeForceHls || latestSession.isHls || NativeStore.isHlsStreamUrl(latestSession.streamUrl)
                val hasRefOrOrigin = latestSession.referer.isNotBlank() || latestSession.origin.isNotBlank()
                when {
                    // Stage 1: If non-HLS failed or HLS not yet routed via LocalMediaProxy.registerHls (supports 7-mode Referer ladder + disguised PNG/BMP TS unwrapping)
                    retryStage < 1 && (!curHls || !activeForceLocalProxy) -> {
                        loadSessionIntoPlayer(
                            latestSession,
                            stripReferer = activeStripReferer,
                            forceHls = true,
                            allowChunkless = false,
                            forceLocalProxy = true,
                            stage = 1,
                        )
                        return
                    }
                    // Stage 2: Retry stripping Referer/Origin via LocalMediaProxy (fixes anti-hotlink 403 / Origin rejection)
                    retryStage < 2 && hasRefOrOrigin && !activeStripReferer -> {
                        loadSessionIntoPlayer(
                            latestSession,
                            stripReferer = true,
                            forceHls = curHls || !latestSession.streamUrl.contains(".mp4", ignoreCase = true),
                            allowChunkless = false,
                            forceLocalProxy = true,
                            stage = 2,
                        )
                        return
                    }
                    // Stage 3: Final retry forcing HLS with chunkless preparation disabled via LocalMediaProxy
                    retryStage < 3 && !latestSession.streamUrl.contains(".mp4", ignoreCase = true) -> {
                        loadSessionIntoPlayer(
                            latestSession,
                            stripReferer = hasRefOrOrigin,
                            forceHls = true,
                            allowChunkless = false,
                            forceLocalProxy = true,
                            stage = 3,
                        )
                        return
                    }
                }
                val liveItem = latestSnapshot.watchHistory.firstOrNull { it.key == latestSession.historyKey }
                val canAutoRecapture = liveItem != null &&
                    latestSession.recapturingMessage.isBlank() &&
                    (latestSession.pageUrl.startsWith("http", true) || latestSession.detailUrl.startsWith("http", true))
                val keyToken = "${latestSession.historyKey}#${latestSession.streamUrl}"
                if (canAutoRecapture && autoSilentRecaptureForKeyNonce != keyToken) {
                    autoSilentRecaptureForKeyNonce = keyToken
                    playbackError = ""
                    isBuffering = true
                    latestOnRecaptureHistoryItem(liveItem!!)
                    return
                }
                isBuffering = false
                playbackError = "播放失败：${describePlaybackError(error)}"
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            overlayDisposed = true
            try {
                val pos = max(0L, exoPlayer.currentPosition)
                val dur = max(0L, exoPlayer.duration)
                if (latestSession.historyKey.isNotBlank() && (pos > 0L || dur > 0L)) {
                    latestOnPersistProgress(
                        latestSession.historyKey,
                        pos,
                        dur,
                        latestSession.episodeLabel,
                        latestSession.streamUrl,
                        latestSession.isHls,
                    )
                }
            } catch (_: Throwable) {
            }
            exoPlayer.removeListener(listener)
            try { subtitleEngine.release() } catch (_: Throwable) {}
            try { exoPlayer.release() } catch (_: Throwable) {}
        }
    }

    // Periodic position tick (250ms) + watch progress auto-save every 5s
    LaunchedEffect(exoPlayer) {
        var tickCount = 0
        while (true) {
            delay(250L)
            if (!edgeScrubbing) {
                positionMs = max(0L, exoPlayer.currentPosition)
            }
            val dur = exoPlayer.duration
            if (dur > 0L) durationMs = dur
            tickCount++
            if (tickCount % 20 == 0 && exoPlayer.isPlaying && latestSession.historyKey.isNotBlank()) {
                latestOnPersistProgress(
                    latestSession.historyKey,
                    positionMs,
                    durationMs,
                    latestSession.episodeLabel,
                    latestSession.streamUrl,
                    latestSession.isHls,
                )
            }
        }
    }

    // Auto-hide controls after 3s while playing
    LaunchedEffect(controlsVisible, isPlaying, hudTick, edgeScrubbing) {
        if (controlsVisible && isPlaying && !edgeScrubbing) {
            delay(3000L)
            controlsVisible = false
        }
    }

    // Auto-clear double-tap seek feedback pill
    LaunchedEffect(seekFeedback?.third) {
        if (seekFeedback != null) {
            delay(750L)
            seekFeedback = null
        }
    }

    // Multi-segment audio-enabled Highlight Preview Reel loop
    LaunchedEffect(reelPlaying, previewReel, reelSegmentIndex, reelMuted) {
        val reel = previewReel
        if (!reelPlaying || reel == null || reel.segments.isEmpty()) return@LaunchedEffect
        val seg = reel.segments.getOrNull(reelSegmentIndex)
        if (seg == null) {
            reelPlaying = false
            exoPlayer.volume = if (isMuted) 0f else reelSavedVolume
            return@LaunchedEffect
        }
        exoPlayer.volume = if (reelMuted) 0f else reelSavedVolume
        val startMs = (seg.startSeconds * 1000.0).toLong().coerceAtLeast(0L)
        val endMs = (seg.endSeconds * 1000.0).toLong().coerceAtLeast(startMs + 1500L)
        if (exoPlayer.currentPosition < startMs - 400L || exoPlayer.currentPosition > endMs) {
            exoPlayer.seekTo(startMs)
            subtitleEngine.onSeek()
        }
        if (!exoPlayer.isPlaying) exoPlayer.play()
        while (reelPlaying) {
            delay(180L)
            val curPos = exoPlayer.currentPosition
            if (curPos >= endMs - 120L) {
                if (reelSegmentIndex + 1 < reel.segments.size) {
                    reelSegmentIndex += 1
                } else {
                    reelPlaying = false
                    exoPlayer.volume = if (isMuted) 0f else reelSavedVolume
                    Toast.makeText(context, "精华预览连播完成", Toast.LENGTH_SHORT).show()
                }
                break
            }
        }
    }

    fun animateYoutubeTo(target: Float, resetMiniPosition: Boolean = false) {
        val clamped = target.coerceIn(0f, 1f)
        val willMinimize = clamped >= 0.5f
        if (willMinimize) {
            detailDrawerOpen = false
            if (resetMiniPosition) {
                customMiniRect = null
            }
        }
        latestOnMinimizedChange(willMinimize)
        scope.launch {
            ytProgress.animateTo(
                targetValue = clamped,
                animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
            )
            // After returning to top-docked (0f), forget any previous off-corner mini coordinates
            // while keeping preferredMiniWidthDp so the next minimize always targets bottom-right.
            if (!willMinimize && ytProgress.value <= 0.02f) {
                customMiniRect = null
            }
        }
    }

    fun animatePortraitFsTo(target: Float) {
        val clamped = target.coerceIn(0f, 1f)
        if (clamped >= 0.5f) {
            detailDrawerOpen = false
        }
        scope.launch {
            portraitFsProgress.animateTo(
                targetValue = clamped,
                animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
            )
        }
    }

    fun stepSeekSeconds(deltaSec: Int) {
        val dur = max(0L, exoPlayer.duration)
        val cur = max(0L, exoPlayer.currentPosition)
        val next = (cur + deltaSec * 1000L).coerceIn(0L, if (dur > 0L) dur else Long.MAX_VALUE)
        exoPlayer.seekTo(next)
        subtitleEngine.onSeek()
        positionMs = next
        val side = if (deltaSec < 0) "left" else "right"
        val prev = seekFeedback
        val acc = if (prev != null && prev.first == side) prev.second + deltaSec else deltaSec
        seekFeedback = Triple(side, acc, System.currentTimeMillis())
        hudTick++
    }

    fun launchSystemFloatingOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
            Toast.makeText(context, "请先开启「悬浮窗」权限以使用全局桌面小窗", Toast.LENGTH_LONG).show()
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {
            }
            return
        }
        val pos = max(0L, exoPlayer.currentPosition)
        val dur = max(0L, exoPlayer.duration)
        if (session.historyKey.isNotBlank()) {
            onPersistProgress(session.historyKey, pos, dur, session.episodeLabel, session.streamUrl, session.isHls)
        }
        exoPlayer.pause()
        val svcIntent = Intent(context, FloatingPipService::class.java).apply {
            action = FloatingPipService.ACTION_START
            putExtra(FloatingPipService.EXTRA_STREAM_URL, session.streamUrl)
            putExtra(FloatingPipService.EXTRA_STREAM_TYPE, if (session.isHls) "hls" else "mp4")
            putExtra(FloatingPipService.EXTRA_TITLE, session.title)
            putExtra(FloatingPipService.EXTRA_START_MS, pos)
            putExtra(FloatingPipService.EXTRA_WIDTH_DP, FloatingPipService.getSavedPreferredWidthDp(context))
            if (session.referer.isNotBlank()) putExtra(FloatingPipService.EXTRA_REFERER, session.referer)
            if (session.userAgent.isNotBlank()) putExtra(FloatingPipService.EXTRA_USER_AGENT, session.userAgent)
            if (session.cookie.isNotBlank()) putExtra(FloatingPipService.EXTRA_COOKIE, session.cookie)
            if (session.pageUrl.isNotBlank()) putExtra(FloatingPipService.EXTRA_PAGE_URL, session.pageUrl)
            putExtra(FloatingPipService.EXTRA_USE_PROXY, session.useProxy)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svcIntent)
            } else {
                context.startService(svcIntent)
            }
            onClose()
        } catch (t: Throwable) {
            Toast.makeText(context, "启动全局小窗失败：${t.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
        }
    }

    // YouTube-style Android Back button priority stack
    val interceptBack = detailDrawerOpen || portraitFsProgress.value > 0.05f || ytProgress.value < 0.5f
    BackHandler(enabled = interceptBack) {
        when {
            detailDrawerOpen -> detailDrawerOpen = false
            portraitFsProgress.value > 0.05f -> animatePortraitFsTo(0f)
            else -> animateYoutubeTo(1f, resetMiniPosition = true)
        }
    }

    val liveHistoryItem = remember(snapshot.watchHistory, session.historyKey) {
        snapshot.watchHistory.firstOrNull { it.key == session.historyKey }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().zIndex(999f)) {
        val viewport = NativeViewportSize(maxWidth.value, maxHeight.value)
        val aspectRatio = NativeYoutubeGeometry.sanitizeAspectRatio(videoWidth, videoHeight)
        val safeTopBarDp = max(56f, topBarBottomDp)
        val ytP = if (isYtDragging && liveDragYtProgress >= 0f) liveDragYtProgress else ytProgress.value
        val fsP = if (isPortraitFsDragging && liveDragFsProgress >= 0f) liveDragFsProgress else portraitFsProgress.value
        val isMiniSettled = ytP >= 0.98f && !isYtDragging && fsP < 0.02f
        val isPortraitFsActive = fsP > 0.01f
        val isTransitioning = isYtDragging || isPortraitFsDragging || (ytP > 0.01f && ytP < 0.99f) || (fsP > 0.01f && fsP < 0.99f)

        val latestIsMiniSettled by rememberUpdatedState(isMiniSettled)
        val latestIsPortraitFsActive by rememberUpdatedState(isPortraitFsActive)
        val latestViewport by rememberUpdatedState(viewport)
        val latestAspectRatio by rememberUpdatedState(aspectRatio)
        val latestSafeTopBarDp by rememberUpdatedState(safeTopBarDp)
        val latestPreferredMiniWidth by rememberUpdatedState(preferredMiniWidthDp)
        val latestCustomMiniRect by rememberUpdatedState(customMiniRect)
        val latestPlaybackError by rememberUpdatedState(playbackError)
        val latestPlaybackSpeed by rememberUpdatedState(currentPlaybackSpeed)
        val latestVideoWidth by rememberUpdatedState(videoWidth)
        val latestVideoHeight by rememberUpdatedState(videoHeight)

        val ytFrame = NativeYoutubeGeometry.computeYoutubeTransitionFrame(
            progress = ytP,
            viewport = viewport,
            aspectRatio = aspectRatio,
            topBarBottom = safeTopBarDp,
            preferredMiniWidth = preferredMiniWidthDp,
            customMiniRect = if (isYtDragging) null else customMiniRect,
        )
        val fsFrame = if (isPortraitFsActive) {
            NativeYoutubeGeometry.computePortraitFullscreenFrame(
                progress = fsP,
                viewport = viewport,
                aspectRatio = aspectRatio,
                topBarBottom = safeTopBarDp,
            )
        } else {
            null
        }
        val compMotion = NativeYoutubeGeometry.computeCompanionListMotion(ytP)

        val activeX = fsFrame?.x ?: ytFrame.x
        val activeY = fsFrame?.y ?: ytFrame.y
        val activeW = fsFrame?.width ?: ytFrame.width
        val activeH = fsFrame?.height ?: ytFrame.videoHeight
        val activeRadius = if (fsFrame != null) 0f else ytFrame.borderRadius
        val activeShadow = if (fsFrame != null) 0f else ytFrame.shadowOpacity

        // 1. Portrait Fullscreen Cinema Black Backdrop (covers TopBar + screen cleanly)
        if (fsFrame != null && fsFrame.backdropOpacity > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(10f)
                    .background(Color.Black.copy(alpha = fsFrame.backdropOpacity))
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startY = down.position.y
                            var dragged = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) {
                                    if (dragged) {
                                        isPortraitFsDragging = false
                                        animatePortraitFsTo(if (portraitFsProgress.value < 0.65f) 0f else 1f)
                                    } else {
                                        controlsVisible = !controlsVisible
                                        hudTick++
                                    }
                                    break
                                }
                                val dyDp = (ch.position.y - startY) / density.density
                                if (dyDp > 14f) {
                                    dragged = true
                                    isPortraitFsDragging = true
                                    val nextP = (1f - (dyDp / 260f)).coerceIn(0f, 1f)
                                    scope.launch { portraitFsProgress.snapTo(nextP) }
                                    ch.consume()
                                }
                            }
                        }
                    },
            )
        }

        // 2. Unified Companion Sheet (VideoTitleInfoCard + Watch History) flush beneath Top-Docked Player
        val sheetOpacity = if (fsFrame != null) fsFrame.sheetOpacity else compMotion.opacity
        val sheetTranslateY = if (fsFrame != null) fsFrame.sheetTranslateY else compMotion.translateY
        val sheetScale = fsFrame?.sheetScale ?: 1f
        val sheetInteractive = if (fsFrame != null) fsFrame.sheetInteractive else compMotion.interactive
        val companionTopDp = ytFrame.y + ytFrame.totalHeight
        val companionRegionH = max(160f, viewport.height - companionTopDp)

        if (sheetOpacity > 0.01f && !isMiniSettled) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(companionRegionH.dp)
                    .offset(y = companionTopDp.dp)
                    .zIndex(20f)
                    .graphicsLayer {
                        alpha = sheetOpacity
                        translationY = sheetTranslateY * density.density
                        scaleX = sheetScale
                        scaleY = sheetScale
                    },
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    NativeVideoTitleInfoCard(
                        title = session.title.ifBlank { session.baseTitle },
                        episodeBadge = session.episodeLabel,
                        subtitleMeta = "",
                        drawerOpen = detailDrawerOpen,
                        onToggleDrawer = {
                            if (sheetInteractive) detailDrawerOpen = !detailDrawerOpen
                        },
                        onPullDownStart = {
                            isPortraitFsDragging = true
                            controlsVisible = false
                        },
                        onPullDownDeltaDp = { totalDyDp ->
                            val nextP = (totalDyDp / max(180f, viewport.height * 0.34f)).coerceIn(0f, 1f)
                            scope.launch { portraitFsProgress.snapTo(nextP) }
                        },
                        onPullDownEnd = { _ ->
                            isPortraitFsDragging = false
                            animatePortraitFsTo(if (portraitFsProgress.value >= 0.32f) 1f else 0f)
                        },
                    )
                    NativeYoutubeCompanionHistoryList(
                        items = snapshot.watchHistory,
                        excludeKey = session.historyKey,
                        globalProxyEnabled = snapshot.proxyConfig.enabled,
                        onSelectItem = { nextItem ->
                            if (sheetInteractive) onSwitchHistoryItem(nextItem)
                        },
                        onOpenPlayPage = { nextItem ->
                            if (sheetInteractive) {
                                animateYoutubeTo(1f)
                                onOpenHistoryPlayPage(nextItem)
                            }
                        },
                        onOpenInBrowser = onOpenInBrowser,
                        modifier = Modifier.weight(1f),
                    )
                }

                // 2B. Docked VideoDetailDrawer anchored flush to top of companion region
                if (detailDrawerOpen && sheetInteractive) {
                    NativeDockedVideoDetailDrawer(
                        session = session,
                        historyItem = liveHistoryItem,
                        tagColorMap = snapshot.tagColorMap,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        videoWidth = videoWidth,
                        videoHeight = videoHeight,
                        regionHeightDp = companionRegionH,
                        sliceCount = videoSlices.size,
                        resolvingEpUrl = resolvingEpUrl,
                        onClose = { detailDrawerOpen = false },
                        onReplayFromStart = {
                            exoPlayer.seekTo(0L)
                            subtitleEngine.onSeek()
                            positionMs = 0L
                            exoPlayer.playWhenReady = true
                            detailDrawerOpen = false
                        },
                        onOpenLandscapeFullscreen = {
                            val pos = max(0L, exoPlayer.currentPosition)
                            exoPlayer.pause()
                            detailDrawerOpen = false
                            onOpenLandscapeFullscreen(session, pos)
                        },
                        onOpenSlicesSheet = {
                            detailDrawerOpen = false
                            showSlicesSheet = true
                        },
                        onMinimize = { animateYoutubeTo(1f, resetMiniPosition = true) },
                        onOpenExternalPlayer = { showExternalPicker = true },
                        onOpenInBrowser = { targetUrl ->
                            val cleanTarget = targetUrl.trim().ifBlank { session.pageUrl.ifBlank { session.detailUrl } }
                            if (cleanTarget.isNotBlank()) {
                                animateYoutubeTo(1f, resetMiniPosition = true)
                                onOpenInBrowser(cleanTarget)
                            }
                        },
                        onRecaptureStream = {
                            val targetItem = liveHistoryItem
                            if (targetItem != null) {
                                detailDrawerOpen = false
                                onRecaptureHistoryItem(targetItem)
                            }
                        },
                        onUpdateTags = onUpdateTags,
                        onSelectLineEpisode = { lineIdx, nextLineName, epIdx, epName, epUrl, lineEps ->
                            val cleanUrl = epUrl.trim()
                            if (cleanUrl.isEmpty() || resolvingEpUrl.isNotEmpty()) return@NativeDockedVideoDetailDrawer
                            val nextPlaylistJson = NativeStore.buildPlaylistJson(lineEps)
                            val targetEp = lineEps.getOrNull(epIdx)
                            val switchWithResolvedUrl: (String, String, String, String, Boolean) -> Unit = { directUrl, pageRef, epRef, epOrig, epNoRef ->
                                val nextIsHls = (targetEp?.isHls == true) ||
                                    NativeStore.isHlsStreamUrl(directUrl) ||
                                    epName.contains("HLS", ignoreCase = true)
                                val base = session.baseTitle.ifBlank { session.title }
                                if (session.historyKey.isNotBlank()) {
                                    scope.launch(Dispatchers.IO) {
                                        NativeStore.saveHistoryPlaylist(
                                            context = context,
                                            historyKey = session.historyKey,
                                            playlistJson = nextPlaylistJson,
                                            episodeIndex = epIdx,
                                            baseTitle = base,
                                            playLinesJson = session.playLinesJson,
                                            activeLineIndex = lineIdx,
                                        )
                                        NativeStore.updateWatchProgress(
                                            context = context,
                                            itemKey = session.historyKey,
                                            positionMs = 0L,
                                            durationMs = 0L,
                                            episodeLabel = epName,
                                            streamUrl = directUrl,
                                            isHls = nextIsHls,
                                        )
                                    }
                                }
                                val nextPageRef = pageRef.ifBlank { session.pageUrl }
                                val bestHeaders = NativeStore.resolveBestBrowserStreamHeaders(
                                    streamUrl = directUrl,
                                    rawReferer = epRef.ifBlank { session.referer },
                                    rawOrigin = epOrig.ifBlank { session.origin },
                                    pageUrl = nextPageRef.ifBlank { session.detailUrl },
                                    userAgent = session.userAgent,
                                )
                                val updated = session.copy(
                                    streamUrl = directUrl,
                                    pageUrl = nextPageRef,
                                    referer = if (epNoRef) "" else bestHeaders["Referer"].orEmpty(),
                                    origin = if (epNoRef) "" else bestHeaders["Origin"].orEmpty(),
                                    preferNoReferer = epNoRef,
                                    title = "$base · $epName",
                                    episodeLabel = epName,
                                    playlistJson = nextPlaylistJson,
                                    episodeIndex = epIdx,
                                    activeLineIndex = lineIdx,
                                    lineName = nextLineName,
                                    isHls = nextIsHls,
                                    startPositionMs = 0L,
                                    enterNonce = System.currentTimeMillis(),
                                )
                                detailDrawerOpen = true
                                onUpdateSession(updated)
                            }
                            val isCapturedDirect = nextLineName.startsWith("捕获线路") ||
                                targetEp?.isHls == true ||
                                lineEps.any { it.isHls || NativeStore.isDirectMediaUrl(it.url) }
                            if (NativeStore.isDirectMediaUrl(cleanUrl) || NativeStore.isHlsStreamUrl(cleanUrl) || isCapturedDirect) {
                                switchWithResolvedUrl(
                                    cleanUrl,
                                    session.pageUrl,
                                    targetEp?.referer.orEmpty(),
                                    targetEp?.origin.orEmpty(),
                                    targetEp?.preferNoReferer ?: false,
                                )
                            } else {
                                resolvingEpUrl = cleanUrl
                                scope.launch {
                                    val resolved = withContext(Dispatchers.IO) {
                                        NativeStore.resolveEpisodeStreamDetail(
                                            epUrl = cleanUrl,
                                            referer = targetEp?.referer?.ifBlank { session.detailUrl.ifBlank { session.pageUrl } }
                                                ?: session.detailUrl.ifBlank { session.pageUrl },
                                            useProxy = session.useProxy,
                                        )
                                    }
                                    if (resolved.url.isNotBlank() && (NativeStore.isDirectMediaUrl(resolved.url) || NativeStore.isHlsStreamUrl(resolved.url))) {
                                        resolvingEpUrl = ""
                                        switchWithResolvedUrl(
                                            resolved.url,
                                            cleanUrl,
                                            resolved.referer,
                                            resolved.origin,
                                            resolved.preferNoReferer,
                                        )
                                    } else {
                                        // Stage 2: Try hidden Chromium WebView silent sniff before falling back to visible browser
                                        val silentReport = withContext(Dispatchers.IO) {
                                            NativeSilentSniffAndAdblockEngine.runNativeSilentSniffPipeline(
                                                context = context,
                                                targetUrl = cleanUrl,
                                                title = epName,
                                                useProxy = session.useProxy,
                                            )
                                        }
                                        resolvingEpUrl = ""
                                        val bestSilent = silentReport.bestRoute
                                        if (bestSilent != null && bestSilent.streamUrl.isNotBlank() && !bestSilent.isAdSuspect) {
                                            switchWithResolvedUrl(
                                                bestSilent.streamUrl,
                                                cleanUrl,
                                                bestSilent.referer,
                                                bestSilent.origin,
                                                bestSilent.preferNoReferer,
                                            )
                                        } else {
                                            Toast.makeText(context, "后台未捕获直链，已转浏览器打开该集", Toast.LENGTH_SHORT).show()
                                            detailDrawerOpen = false
                                            animateYoutubeTo(1f)
                                            onOpenInBrowser(cleanUrl)
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }

        // 3. The Video Stage Card (Top-Docked / Drag-Transition / Floating Mini / Portrait Fullscreen)
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (activeX * density.density).roundToInt(),
                        (activeY * density.density).roundToInt(),
                    )
                }
                .width(activeW.dp)
                .height(activeH.dp)
                .zIndex(50f)
                .onGloballyPositioned { stageCoords = it }
                .then(
                    if (activeShadow > 0.05f) {
                        Modifier.shadow(
                            elevation = (16f * activeShadow).dp,
                            shape = RoundedCornerShape(activeRadius.dp),
                        )
                    } else {
                        Modifier
                    }
                )
                .clip(RoundedCornerShape(activeRadius.dp))
                .background(Color.Black)
                .then(
                    if (activeShadow > 0.25f) {
                        val borderColor = if (StreamForgeLightColors.isDark) {
                            StreamForgeLightColors.NeonCyan.copy(alpha = 0.48f * activeShadow)
                        } else {
                            Color.White.copy(alpha = 0.24f * activeShadow)
                        }
                        Modifier.border(
                            width = 1.dp,
                            color = borderColor,
                            shape = RoundedCornerShape(activeRadius.dp),
                        )
                    } else {
                        Modifier
                    }
                )
                .pointerInput(Unit) {
                    var lastTapTimeMs = 0L
                    var lastTapX = 0f
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val startLocalX = firstDown.position.x
                        val startWin = stageCoords?.localToWindow(firstDown.position) ?: firstDown.position
                        val downTime = System.currentTimeMillis()
                        val gestureMiniAtStart = latestIsMiniSettled
                        val gestureFsAtStart = latestIsPortraitFsActive
                        val vpStart = latestViewport
                        val arStart = latestAspectRatio
                        val topBarStart = latestSafeTopBarDp
                        val prefWStart = latestPreferredMiniWidth
                        var gestureMode = "none" // "none" | "yt_pull" | "fs_pull" | "mini_drag" | "mini_pinch" | "boost2x"
                        val startYtP = ytProgress.value
                        val startFsP = portraitFsProgress.value
                        var lastDragWinY = startWin.y
                        var lastDragTimeMs = downTime
                        var dragVyDpPerMs = 0f
                        val miniStartRect: NativePipRect = latestCustomMiniRect ?: NativeYoutubeGeometry.getYoutubeMiniRect(
                            viewport = vpStart,
                            aspectRatio = arStart,
                            preferredWidth = prefWStart,
                        ).let { f -> NativePipRect(x = f.x, y = f.y, width = f.width) }
                        var liveMiniRect: NativePipRect = miniStartRect
                        var prevPinchDist = -1f
                        var prevPinchCenterWinX = 0f
                        var prevPinchCenterWinY = 0f

                        // Arm YouTube long-press 2x speed boost in top-docked or portrait fullscreen mode
                        val boostJob = if (!gestureMiniAtStart && latestPlaybackError.isEmpty()) {
                            scope.launch {
                                delay(320L)
                                if (gestureMode == "none") {
                                    gestureMode = "boost2x"
                                    isSpeedBoost2x = true
                                    controlsVisible = false
                                    exoPlayer.setPlaybackSpeed(gestureMemory.longPressSpeed.coerceIn(1.5f, 3.0f))
                                }
                            }
                        } else {
                            null
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressedChanges = event.changes.filter { it.pressed }
                                if (pressedChanges.isEmpty()) {
                                    boostJob?.cancel()
                                    if (gestureMode == "boost2x" || isSpeedBoost2x) {
                                        isSpeedBoost2x = false
                                        exoPlayer.setPlaybackSpeed(latestPlaybackSpeed.coerceIn(0.5f, 2.0f))
                                    } else if (gestureMode == "yt_pull") {
                                        val finalP = if (liveDragYtProgress >= 0f) liveDragYtProgress else ytProgress.value
                                        isYtDragging = false
                                        liveDragYtProgress = -1f
                                        // Always evaluate against the canonical bottom-right mini target (never stale off-corner customMiniRect)
                                        customMiniRect = null
                                        val f = NativeYoutubeGeometry.computeYoutubeTransitionFrame(
                                            progress = finalP,
                                            viewport = vpStart,
                                            aspectRatio = arStart,
                                            topBarBottom = topBarStart,
                                            preferredMiniWidth = prefWStart,
                                            customMiniRect = null,
                                        )
                                        val crossedCenter = NativeYoutubeGeometry.hasPlayerCrossedScreenCenter(
                                            f.y,
                                            f.videoHeight,
                                            vpStart.height,
                                        )
                                        val briskDownwardFlick = dragVyDpPerMs > 0.45f && finalP >= 0.16f
                                        val shouldMin = crossedCenter || finalP >= 0.42f || briskDownwardFlick
                                        scope.launch {
                                            ytProgress.snapTo(finalP)
                                            animateYoutubeTo(if (shouldMin) 1f else 0f, resetMiniPosition = shouldMin)
                                        }
                                    } else if (gestureMode == "fs_pull") {
                                        val finalFsP = if (liveDragFsProgress >= 0f) liveDragFsProgress else portraitFsProgress.value
                                        isPortraitFsDragging = false
                                        liveDragFsProgress = -1f
                                        scope.launch {
                                            portraitFsProgress.snapTo(finalFsP)
                                            animatePortraitFsTo(if (finalFsP < 0.65f) 0f else 1f)
                                        }
                                    } else if (gestureMode == "mini_drag") {
                                        isMiniDragging = false
                                        customMiniRect = NativeYoutubeGeometry.clampPipRect(
                                            rect = liveMiniRect,
                                            viewport = vpStart,
                                            aspectRatio = arStart,
                                            topSafeInset = topBarStart + 6f,
                                            bottomSafeInset = 14f,
                                        )
                                    } else if (gestureMode == "mini_pinch") {
                                        isMiniDragging = false
                                        resizeBadgeText = null
                                        val clamped = NativeYoutubeGeometry.clampPipRect(
                                            rect = liveMiniRect,
                                            viewport = vpStart,
                                            aspectRatio = arStart,
                                            topSafeInset = topBarStart + 6f,
                                            bottomSafeInset = 14f,
                                        )
                                        customMiniRect = clamped
                                        preferredMiniWidthDp = clamped.width
                                        FloatingPipService.savePreferredWidthDp(context, clamped.width.roundToInt())
                                    } else if (System.currentTimeMillis() - downTime < 340L) {
                                        // Tap or Double-Tap
                                        val now = System.currentTimeMillis()
                                        val isDoubleTap = (now - lastTapTimeMs) < 300L && abs(startLocalX - lastTapX) < size.width * 0.35f
                                        if (isDoubleTap) {
                                            lastTapTimeMs = 0L
                                            if (gestureMiniAtStart) {
                                                animateYoutubeTo(0f)
                                            } else {
                                                val seekSec = gestureMemory.doubleTapSeekSec.coerceIn(5, 30)
                                                if (startLocalX < size.width * 0.42f) {
                                                    stepSeekSeconds(-seekSec)
                                                } else if (startLocalX > size.width * 0.58f) {
                                                    stepSeekSeconds(seekSec)
                                                } else {
                                                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                                }
                                            }
                                        } else {
                                            lastTapTimeMs = now
                                            lastTapX = startLocalX
                                            controlsVisible = !controlsVisible
                                            hudTick++
                                        }
                                    }
                                    break
                                }

                                if (gestureMode == "boost2x") {
                                    pressedChanges.forEach { it.consume() }
                                    continue
                                }

                                // 2-finger pinch zoom inside floating mini player using window-space positions (zero feedback jitter)
                                if (gestureMiniAtStart && pressedChanges.size >= 2) {
                                    boostJob?.cancel()
                                    gestureMode = "mini_pinch"
                                    isMiniDragging = true
                                    val coords = stageCoords
                                    val p0 = coords?.localToWindow(pressedChanges[0].position) ?: pressedChanges[0].position
                                    val p1 = coords?.localToWindow(pressedChanges[1].position) ?: pressedChanges[1].position
                                    val dist = kotlin.math.hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat()
                                    val midX = (p0.x + p1.x) / 2f
                                    val midY = (p0.y + p1.y) / 2f
                                    if (prevPinchDist > 12f && dist > 12f) {
                                        val zoom = (dist / prevPinchDist).coerceIn(0.8f, 1.25f)
                                        val panX = midX - prevPinchCenterWinX
                                        val panY = midY - prevPinchCenterWinY
                                        val curW = liveMiniRect.width
                                        val nextW = (curW * zoom).coerceIn(
                                            NativeYoutubeGeometry.PIP_MIN_WIDTH,
                                            NativeYoutubeGeometry.getMaxPipWidth(vpStart, arStart),
                                        )
                                        val curH = curW / arStart
                                        val nextH = nextW / arStart
                                        val cx = liveMiniRect.x + curW / 2f + panX / density.density
                                        val cy = liveMiniRect.y + curH / 2f + panY / density.density
                                        liveMiniRect = NativePipRect(
                                            x = cx - nextW / 2f,
                                            y = cy - nextH / 2f,
                                            width = nextW,
                                        )
                                        customMiniRect = liveMiniRect
                                        val rl = NativeYoutubeGeometry.formatAspectRatioLabel(latestVideoWidth, latestVideoHeight)
                                        resizeBadgeText = "${nextW.roundToInt()}dp" + if (rl.isNotBlank()) " · $rl" else ""
                                    }
                                    prevPinchDist = dist
                                    prevPinchCenterWinX = midX
                                    prevPinchCenterWinY = midY
                                    pressedChanges.forEach { it.consume() }
                                    continue
                                } else {
                                    prevPinchDist = -1f
                                }

                                val ch = pressedChanges.first()
                                // Window-space delta: completely immune to .offset/.width/.height changes on this Box!
                                val curWin = stageCoords?.localToWindow(ch.position) ?: ch.position
                                val nowMs = System.currentTimeMillis()
                                val dtMs = max(8L, nowMs - lastDragTimeMs)
                                val instVyDpPerMs = ((curWin.y - lastDragWinY) / density.density) / dtMs.toFloat()
                                dragVyDpPerMs = dragVyDpPerMs * 0.45f + instVyDpPerMs * 0.55f
                                lastDragWinY = curWin.y
                                lastDragTimeMs = nowMs

                                val dxPx = curWin.x - startWin.x
                                val dyPx = curWin.y - startWin.y
                                val dxDp = dxPx / density.density
                                val dyDp = dyPx / density.density

                                if (abs(dxDp) > 8f || abs(dyDp) > 8f) {
                                    boostJob?.cancel()
                                }

                                if (gestureMode == "none") {
                                    if (gestureMiniAtStart) {
                                        if (abs(dxDp) > 5f || abs(dyDp) > 5f) {
                                            gestureMode = "mini_drag"
                                            isMiniDragging = true
                                            controlsVisible = false
                                        }
                                    } else if (gestureFsAtStart) {
                                        if (dyDp > 10f && abs(dyPx) >= abs(dxPx)) {
                                            gestureMode = "fs_pull"
                                            isPortraitFsDragging = true
                                            liveDragFsProgress = startFsP
                                            controlsVisible = false
                                        }
                                    } else {
                                        if (dyDp > 6f && abs(dyPx) >= abs(dxPx) * 0.95f) {
                                            gestureMode = "yt_pull"
                                            // Reset any prior off-corner mini position so pulling down always glides
                                            // cleanly to the canonical bottom-right corner like the top-left minimize button.
                                            customMiniRect = null
                                            isYtDragging = true
                                            liveDragYtProgress = startYtP
                                            controlsVisible = false
                                        }
                                    }
                                }

                                when (gestureMode) {
                                    "yt_pull" -> {
                                        val miniEnd = NativeYoutubeGeometry.computeYoutubeTransitionFrame(
                                            progress = 1f,
                                            viewport = vpStart,
                                            aspectRatio = arStart,
                                            topBarBottom = topBarStart,
                                            preferredMiniWidth = prefWStart,
                                            customMiniRect = null,
                                        )
                                        val dragRange = max(220f, miniEnd.y - topBarStart)
                                        liveDragYtProgress = NativeYoutubeGeometry.clamp01(startYtP + dyDp / dragRange)
                                        ch.consume()
                                    }
                                    "fs_pull" -> {
                                        liveDragFsProgress = NativeYoutubeGeometry.clamp01(startFsP - dyDp / 260f)
                                        ch.consume()
                                    }
                                    "mini_drag" -> {
                                        val rawRect = NativePipRect(
                                            x = miniStartRect.x + dxDp,
                                            y = miniStartRect.y + dyDp,
                                            width = miniStartRect.width,
                                        )
                                        liveMiniRect = rawRect
                                        customMiniRect = NativeYoutubeGeometry.applyRubberBandRect(
                                            rect = rawRect,
                                            viewport = vpStart,
                                            aspectRatio = arStart,
                                            topSafeInset = topBarStart + 6f,
                                            bottomSafeInset = 14f,
                                        )
                                        ch.consume()
                                    }
                                }
                            }
                        } finally {
                            boostJob?.cancel()
                            if (isYtDragging) {
                                val snapVal = if (liveDragYtProgress >= 0f) liveDragYtProgress else ytProgress.value
                                isYtDragging = false
                                liveDragYtProgress = -1f
                                val shouldMin = snapVal >= 0.42f
                                scope.launch {
                                    ytProgress.snapTo(snapVal)
                                    animateYoutubeTo(if (shouldMin) 1f else 0f, resetMiniPosition = shouldMin)
                                }
                            }
                            if (isPortraitFsDragging) {
                                val snapFs = if (liveDragFsProgress >= 0f) liveDragFsProgress else portraitFsProgress.value
                                isPortraitFsDragging = false
                                liveDragFsProgress = -1f
                                scope.launch {
                                    portraitFsProgress.snapTo(snapFs)
                                    animatePortraitFsTo(if (snapFs < 0.65f) 0f else 1f)
                                }
                            }
                            if (isMiniDragging) {
                                isMiniDragging = false
                                resizeBadgeText = null
                                customMiniRect = NativeYoutubeGeometry.clampPipRect(
                                    rect = liveMiniRect,
                                    viewport = vpStart,
                                    aspectRatio = arStart,
                                    topSafeInset = topBarStart + 6f,
                                    bottomSafeInset = 14f,
                                )
                            }
                            if (isSpeedBoost2x) {
                                isSpeedBoost2x = false
                                exoPlayer.setPlaybackSpeed(latestPlaybackSpeed.coerceIn(0.5f, 2.0f))
                            }
                        }
                    }
                },
        ) {
            // 3A. Hardware TextureView bound ONCE to Media3 ExoPlayer (never re-attached on 250ms ticks!)
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { tv ->
                        attachedTextureView = tv
                        exoPlayer.setVideoTextureView(tv)
                    }
                },
                update = { tv ->
                    if (attachedTextureView !== tv) {
                        attachedTextureView = tv
                        exoPlayer.setVideoTextureView(tv)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )

            // 3B. Live Bilingual Subtitles Overlay
            if (subtitleEnabled && (subtitleTranslated.isNotBlank() || subtitleOriginal.isNotBlank()) && !isTransitioning) {
                val showTrans = playerPrefs.subtitleMode != "original_only" && subtitleTranslated.isNotBlank()
                val showOrig = playerPrefs.subtitleMode != "translated_only" && subtitleOriginal.isNotBlank()
                val fontSp = when {
                    isMiniSettled -> 10.sp
                    playerPrefs.subtitleFontSize == "lg" -> 16.sp
                    playerPrefs.subtitleFontSize == "sm" -> 12.sp
                    else -> 14.sp
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            horizontal = if (isMiniSettled) 6.dp else 14.dp,
                            vertical = if (isMiniSettled) 8.dp else 18.dp,
                        ),
                ) {
                    Surface(
                        color = Color(0xB8020617),
                        shape = RoundedCornerShape(7.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            if (showTrans) {
                                Text(
                                    text = subtitleTranslated,
                                    fontSize = fontSp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    textAlign = TextAlign.Center,
                                    maxLines = if (isMiniSettled) 1 else 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (showOrig && !isMiniSettled) {
                                Text(
                                    text = subtitleOriginal,
                                    fontSize = (fontSp.value - 2f).coerceAtLeast(10f).sp,
                                    color = Color(0xFFCBD5E1),
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // 3C. Long-press 2x speed boost pill
            if (isSpeedBoost2x) {
                Surface(
                    color = Color(0xB8020617),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp),
                ) {
                    Text(
                        text = "${gestureMemory.longPressSpeed}x 倍速播放中 >>",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF38BDF8),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }

            // 3D. Pinch resize size indicator pill
            resizeBadgeText?.let { badge ->
                Surface(
                    color = Color(0xCC020617),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    Text(
                        text = badge,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            // 3E. Silent Recapture Status Overlay OR Quiet Frosted Buffering Spinner
            if (session.recapturingMessage.isNotBlank() && playbackError.isEmpty() && !isTransitioning) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xC8020617)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                        modifier = Modifier.padding(horizontal = 18.dp),
                    ) {
                        CircularProgressIndicator(
                            color = Color(0xFF38BDF8),
                            strokeWidth = 2.6.dp,
                            modifier = Modifier.size(26.dp),
                        )
                        Text(
                            text = session.recapturingMessage,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!isMiniSettled) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (liveHistoryItem != null && onBrowserRecaptureHistoryItem != null) {
                                    Surface(
                                        color = Color.White.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(7.dp),
                                        modifier = Modifier.clickable { onBrowserRecaptureHistoryItem(liveHistoryItem) },
                                    ) {
                                        Text(
                                            text = "浏览器抓流",
                                            fontSize = 11.sp,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                                Surface(
                                    color = Color.White.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(7.dp),
                                    modifier = Modifier.clickable { onClose() },
                                ) {
                                    Text(
                                        text = "取消",
                                        fontSize = 11.sp,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (isBuffering && playbackError.isEmpty() && !isTransitioning && seekFeedback == null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(0x99020617)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = Color(0xFF38BDF8),
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // 3F. Left / Right Double-Tap Seek Feedback Pill
            seekFeedback?.let { (side, deltaSec, _) ->
                if (!isMiniSettled && !isSpeedBoost2x) {
                    Box(
                        modifier = Modifier
                            .align(if (side == "left") Alignment.CenterStart else Alignment.CenterEnd)
                            .fillMaxWidth(0.38f)
                            .fillMaxHeight()
                            .background(
                                Brush.horizontalGradient(
                                    if (side == "left") {
                                        listOf(Color(0x73000000), Color.Transparent)
                                    } else {
                                        listOf(Color.Transparent, Color(0x73000000))
                                    }
                                )
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            color = Color(0x8C000000),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = if (side == "left") StreamForgeIcons.Rewind else StreamForgeIcons.FastForward,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = if (deltaSec > 0) "+${deltaSec}s" else "${deltaSec}s",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.White,
                                )
                            }
                        }
                    }
                }
            }

            // 3G. Playback Error Overlay
            if (playbackError.isNotEmpty() && !isTransitioning) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xCC020617)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    ) {
                        Text(
                            text = playbackError,
                            fontSize = 11.5.sp,
                            color = Color(0xFFFCD34D),
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                color = StreamForgeLightColors.Blue600,
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier.clickable {
                                    loadSessionIntoPlayer(session, stripReferer = false, forceHls = false, allowChunkless = true, stage = 0)
                                },
                            ) {
                                Text(
                                    text = "重试",
                                    fontSize = 11.sp,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                            if (liveHistoryItem != null) {
                                Surface(
                                    color = Color(0xFF0EA5E9),
                                    shape = RoundedCornerShape(7.dp),
                                    modifier = Modifier.clickable {
                                        playbackError = ""
                                        onRecaptureHistoryItem(liveHistoryItem)
                                    },
                                ) {
                                    Text(
                                        text = "静默重抓",
                                        fontSize = 11.sp,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                                if (onBrowserRecaptureHistoryItem != null) {
                                    Surface(
                                        color = Color.White.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(7.dp),
                                        modifier = Modifier.clickable { onBrowserRecaptureHistoryItem(liveHistoryItem) },
                                    ) {
                                        Text(
                                            text = "浏览器抓流",
                                            fontSize = 11.sp,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                            Surface(
                                color = Color.White.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier.clickable { onClose() },
                            ) {
                                Text(
                                    text = "关闭",
                                    fontSize = 11.sp,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 3H. Persistent Bright-White Mini Floating Corner Controls (top-left Play/Pause, top-right Close)
            if (isMiniSettled && !isMiniDragging && playbackError.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    YtIconCircleButton(
                        icon = if (isPlaying) StreamForgeIcons.Pause else StreamForgeIcons.Play,
                        contentDescription = if (isPlaying) "暂停播放" else "继续播放",
                        sizeDp = 34,
                        iconDp = 17,
                        onClick = {
                            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                        },
                    )
                    YtIconCircleButton(
                        icon = StreamForgeIcons.Close,
                        contentDescription = "关闭视频",
                        sizeDp = 34,
                        iconDp = 17,
                        onClick = onClose,
                    )
                }
            }

            // 3I. Auto-Hiding Bright-White Minimalist Controls Overlay
            AnimatedVisibility(
                visible = controlsVisible && !isTransitioning && !isSpeedBoost2x && playbackError.isEmpty() && session.recapturingMessage.isBlank(),
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(160)),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0x80000000),
                                    Color.Transparent,
                                    Color(0x99000000),
                                )
                            )
                        ),
                ) {
                    if (!isMiniSettled) {
                        if (!isPortraitFsActive) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 7.dp)
                                    .width(34.dp)
                                    .height(3.5.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.50f)),
                            )
                        }
                        // Top bar inside docked / portrait-fullscreen video
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .then(if (isPortraitFsActive) Modifier.statusBarsPadding() else Modifier)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isPortraitFsActive) {
                                YtIconCircleButton(
                                    icon = StreamForgeIcons.Minimize2,
                                    contentDescription = "退出全屏",
                                    onClick = { animatePortraitFsTo(0f) },
                                )
                            } else {
                                YtIconCircleButton(
                                    icon = StreamForgeIcons.ChevronDown,
                                    contentDescription = "收起为右下角小窗",
                                    onClick = {
                                        controlsVisible = false
                                        animateYoutubeTo(1f, resetMiniPosition = true)
                                    },
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                val netTint = if (!showNetworkStats) {
                                    Color.White
                                } else {
                                    when (netHealthLevel) {
                                        NativeNetworkHealthLevel.EXCELLENT -> Color(0xFF34D399)
                                        NativeNetworkHealthLevel.GOOD -> Color(0xFF38BDF8)
                                        NativeNetworkHealthLevel.DEGRADED -> Color(0xFFFBBF24)
                                        NativeNetworkHealthLevel.POOR -> Color(0xFFFB7185)
                                        NativeNetworkHealthLevel.PROBING -> Color(0xFF22D3EE)
                                    }
                                }
                                YtIconCircleButton(
                                    icon = StreamForgeIcons.Activity,
                                    contentDescription = "网络延迟与 CDN 节点详情",
                                    tint = netTint,
                                    bgAlpha = if (showNetworkStats) 0.46f else 0.16f,
                                    onClick = {
                                        showNetworkStats = !showNetworkStats
                                        hudTick++
                                    },
                                )
                                YtIconCircleButton(
                                    icon = StreamForgeIcons.Captions,
                                    contentDescription = "实时双语字幕",
                                    tint = if (subtitleEnabled) Color(0xFF6EE7B7) else Color.White,
                                    onClick = {
                                        val next = !subtitleEnabled
                                        subtitleEnabled = next
                                        try { subtitleEngine.setEnabled(next) } catch (_: Throwable) {}
                                        Toast.makeText(
                                            context,
                                            if (next) "已开启实时双语字幕" else "已关闭实时字幕",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        hudTick++
                                    },
                                )
                                YtIconCircleButton(
                                    icon = if (isMuted) StreamForgeIcons.VolumeX else StreamForgeIcons.Volume2,
                                    contentDescription = if (isMuted) "取消静音" else "静音",
                                    tint = if (isMuted) Color(0xFFFDE68A) else Color.White,
                                    onClick = {
                                        isMuted = !isMuted
                                        exoPlayer.volume = if (isMuted) 0f else 1f
                                        hudTick++
                                    },
                                )
                                if (!isPortraitFsActive) {
                                    YtIconCircleButton(
                                        icon = StreamForgeIcons.Layers,
                                        contentDescription = "全局桌面悬浮小窗",
                                        onClick = { launchSystemFloatingOverlay() },
                                    )
                                }
                                YtIconCircleButton(
                                    icon = StreamForgeIcons.Close,
                                    contentDescription = "关闭视频",
                                    onClick = onClose,
                                )
                            }
                        }

                        // Center Rewind (-10s) / Play-Pause / FastForward (+10s)
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalArrangement = Arrangement.spacedBy(28.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            YtIconCircleButton(
                                icon = StreamForgeIcons.Rewind,
                                contentDescription = "快退 10 秒",
                                sizeDp = 46,
                                iconDp = 21,
                                bgAlpha = 0.45f,
                                onClick = { stepSeekSeconds(-10) },
                            )
                            YtIconCircleButton(
                                icon = if (isPlaying) StreamForgeIcons.Pause else StreamForgeIcons.Play,
                                contentDescription = if (isPlaying) "暂停" else "播放",
                                sizeDp = 48,
                                iconDp = 22,
                                bgAlpha = 0.45f,
                                onClick = {
                                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                    hudTick++
                                },
                            )
                            YtIconCircleButton(
                                icon = StreamForgeIcons.FastForward,
                                contentDescription = "快进 10 秒",
                                sizeDp = 46,
                                iconDp = 21,
                                bgAlpha = 0.45f,
                                onClick = { stepSeekSeconds(10) },
                            )
                        }
                    }

                    // Bottom bar: Mini -> Expand + Mute; Docked -> Timestamps + Landscape Fullscreen; Portrait FS -> Slider + Landscape
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        if (isMiniSettled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                YtIconCircleButton(
                                    icon = StreamForgeIcons.Maximize2,
                                    contentDescription = "展开播放器",
                                    sizeDp = 32,
                                    iconDp = 16,
                                    bgAlpha = 0.48f,
                                    onClick = {
                                        controlsVisible = false
                                        animateYoutubeTo(0f)
                                    },
                                )
                                YtIconCircleButton(
                                    icon = if (isMuted) StreamForgeIcons.VolumeX else StreamForgeIcons.Volume2,
                                    contentDescription = if (isMuted) "取消静音" else "静音",
                                    sizeDp = 32,
                                    iconDp = 16,
                                    bgAlpha = 0.48f,
                                    tint = if (isMuted) Color(0xFFFDE68A) else Color.White,
                                    onClick = {
                                        isMuted = !isMuted
                                        exoPlayer.volume = if (isMuted) 0f else 1f
                                        hudTick++
                                    },
                                )
                            }
                        } else if (isPortraitFsActive) {
                            val safeDur = max(1L, durationMs)
                            val sliderVal = (positionMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = formatYtTime(positionMs),
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.White,
                                )
                                Slider(
                                    value = sliderVal,
                                    onValueChange = { r ->
                                        val nextMs = (r * safeDur).toLong()
                                        positionMs = nextMs
                                        exoPlayer.seekTo(nextMs)
                                        subtitleEngine.onSeek()
                                        hudTick++
                                    },
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = Color(0xFF38BDF8),
                                        inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = if (durationMs > 0L) formatYtTime(durationMs) else "--:--",
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.White.copy(alpha = 0.85f),
                                )
                                YtIconCircleButton(
                                    icon = StreamForgeIcons.Maximize2,
                                    contentDescription = "横屏全屏",
                                    sizeDp = 32,
                                    iconDp = 16,
                                    bgAlpha = 0.2f,
                                    onClick = {
                                        val pos = max(0L, exoPlayer.currentPosition)
                                        exoPlayer.pause()
                                        onOpenLandscapeFullscreen(session, pos)
                                    },
                                )
                            }
                        } else {
                            // Docked bottom bar (exact Web layout: cur / dur on left, Landscape Fullscreen + ASR shortcut on right)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = formatYtTime(positionMs),
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = if (edgeScrubbing) FontWeight.Bold else FontWeight.Medium,
                                        color = Color.White,
                                    )
                                    Text("/", fontSize = 10.sp, color = Color.White.copy(alpha = 0.55f))
                                    Text(
                                        text = if (durationMs > 0L) formatYtTime(durationMs) else "--:--",
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color.White.copy(alpha = 0.82f),
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    if (session.playLinesJson.isNotBlank() || session.playlistJson.isNotBlank()) {
                                        Surface(
                                            color = Color.White.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(999.dp),
                                            modifier = Modifier.clickable {
                                                detailDrawerOpen = true
                                                controlsVisible = false
                                            },
                                        ) {
                                            Text(
                                                text = session.lineName.ifBlank { "线路" }.take(6),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                    Surface(
                                        color = if (videoSlices.isNotEmpty() || reelPlaying) Color(0x558B5CF6) else Color.White.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(999.dp),
                                        modifier = Modifier.clickable {
                                            detailDrawerOpen = false
                                            showSlicesSheet = true
                                        },
                                    ) {
                                        Text(
                                            text = if (videoSlices.isNotEmpty()) "切片(${videoSlices.size})" else "切片",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                        )
                                    }
                                    val speedLabel = if (abs(currentPlaybackSpeed - 1.0f) < 0.01f) {
                                        "1.0x"
                                    } else {
                                        String.format(Locale.US, "%.2fx", currentPlaybackSpeed)
                                            .replace("0x", "x")
                                    }
                                    Surface(
                                        color = if (abs(currentPlaybackSpeed - 1.0f) > 0.01f) {
                                            Color(0x5538BDF8)
                                        } else {
                                            Color.White.copy(alpha = 0.14f)
                                        },
                                        shape = RoundedCornerShape(999.dp),
                                        modifier = Modifier.clickable {
                                            val steps = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
                                            val curIdx = steps.indexOfFirst { abs(it - currentPlaybackSpeed) < 0.05f }
                                            val nextSpd = steps[(curIdx + 1) % steps.size]
                                            currentPlaybackSpeed = nextSpd
                                            exoPlayer.setPlaybackSpeed(nextSpd)
                                            hudTick++
                                        },
                                    ) {
                                        Text(
                                            text = speedLabel,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                    Surface(
                                        color = Color.White.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(999.dp),
                                        modifier = Modifier.clickable { onOpenAsrSettings() },
                                    ) {
                                        Text(
                                            text = "字幕",
                                            fontSize = 10.sp,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                    YtIconCircleButton(
                                        icon = StreamForgeIcons.Maximize2,
                                        contentDescription = "进入横屏全屏",
                                        sizeDp = 32,
                                        iconDp = 17,
                                        bgAlpha = 0.16f,
                                        onClick = {
                                            val pos = max(0L, exoPlayer.currentPosition)
                                            exoPlayer.pause()
                                            onOpenLandscapeFullscreen(session, pos)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3I-b. YouTube-style real-time Network Latency & CDN Node Health Monitor HUD
            if (!isMiniSettled && showNetworkStats) {
                NativePlayerNetworkStatsHud(
                    open = true,
                    onClose = { showNetworkStats = false },
                    exoPlayer = exoPlayer,
                    streamUrl = session.streamUrl,
                    referer = session.referer,
                    useProxy = session.useProxy,
                    isHls = activeForceHls || session.isHls || NativeStore.isHlsStreamUrl(session.streamUrl),
                    usingLocalProxy = activeForceLocalProxy,
                    playbackError = playbackError,
                    onHealthChanged = { netHealthLevel = it },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .then(if (isPortraitFsActive) Modifier.statusBarsPadding() else Modifier)
                        .padding(start = 10.dp, top = 44.dp, end = 10.dp),
                )
            }

            // 3J. Always-On Bottom-Edge Interactive Seekbar (Docked) or Passive Hairline (Mini)
            if (playbackError.isEmpty() && !isPortraitFsActive) {
                val safeDur = max(1L, durationMs)
                val liveRatio = if (edgeScrubbing) {
                    edgeScrubRatio
                } else if (durationMs > 0L) {
                    (positionMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }

                if (isMiniSettled) {
                    if (!controlsVisible) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(2.dp)
                                .background(Color.White.copy(alpha = 0.22f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(liveRatio)
                                    .fillMaxHeight()
                                    .background(Color.White.copy(alpha = 0.92f)),
                            )
                        }
                    }
                } else if (!isTransitioning) {
                    // Floating scrub preview bubble
                    if (edgeScrubbing && durationMs > 0L) {
                        Surface(
                            color = Color(0xCC020617),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 18.dp),
                        ) {
                            Text(
                                text = "${formatYtTime((edgeScrubRatio * durationMs).toLong())} / ${formatYtTime(durationMs)}",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }
                    // Interactive edge seekbar hit area (18dp tall touch zone, 2.5dp/5dp visible track)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(18.dp)
                            .pointerInput(durationMs) {
                                if (durationMs <= 0L) return@pointerInput
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = true)
                                    edgeScrubbing = true
                                    edgeScrubRatio = (down.position.x / max(1f, size.width.toFloat())).coerceIn(0f, 1f)
                                    down.consume()
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) {
                                            val targetMs = (edgeScrubRatio * durationMs).toLong().coerceIn(0L, durationMs)
                                            exoPlayer.seekTo(targetMs)
                                            subtitleEngine.onSeek()
                                            positionMs = targetMs
                                            edgeScrubbing = false
                                            hudTick++
                                            break
                                        }
                                        edgeScrubRatio = (ch.position.x / max(1f, size.width.toFloat())).coerceIn(0f, 1f)
                                        ch.consume()
                                    }
                                }
                            },
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (edgeScrubbing) 5.dp else 2.5.dp)
                                .background(Color.White.copy(alpha = 0.24f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(liveRatio)
                                    .fillMaxHeight()
                                    .background(if (edgeScrubbing) Color(0xFF38BDF8) else Color(0xFFEF4444)),
                            )
                        }
                    }
                }
            }
        }
    }

    // External Player Picker Sheet
    if (showExternalPicker) {
        NativeExternalPlayerPickerSheet(
            streamUrl = session.streamUrl,
            title = session.title.ifBlank { session.baseTitle },
            isHls = session.isHls,
            referer = session.referer,
            userAgent = session.userAgent,
            cookie = session.cookie,
            positionMs = max(0L, exoPlayer.currentPosition),
            useProxy = session.useProxy,
            onLaunched = { msg ->
                exoPlayer.pause()
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showExternalPicker = false },
        )
    }

    // Lossless Video Slices & Smart Highlight Preview Reel Sheet
    if (showSlicesSheet) {
        val sliceHeaders = remember(session.referer, session.origin, session.userAgent, session.cookie) {
            buildMap {
                if (session.referer.isNotBlank()) put("Referer", session.referer)
                if (session.origin.isNotBlank()) put("Origin", session.origin)
                if (session.userAgent.isNotBlank()) put("User-Agent", session.userAgent)
                if (session.cookie.isNotBlank()) put("Cookie", session.cookie)
            }
        }
        NativeVideoSlicesAndReelSheet(
            videoTitle = session.title.ifBlank { session.baseTitle },
            streamUrl = session.streamUrl,
            requestHeaders = sliceHeaders,
            durationMs = durationMs,
            positionMs = positionMs,
            slices = videoSlices,
            onAppendSlice = { slice ->
                videoSlices = (videoSlices + slice).takeLast(36)
            },
            onClearSlices = { videoSlices = emptyList() },
            previewReel = previewReel,
            onPreviewReelChange = { previewReel = it },
            reelPlaying = reelPlaying,
            reelMuted = reelMuted,
            reelSegmentIndex = reelSegmentIndex,
            onStartReelPlayback = { idx ->
                reelSavedVolume = if (exoPlayer.volume > 0f) exoPlayer.volume else 1f
                reelSegmentIndex = idx
                reelPlaying = true
                showSlicesSheet = false
            },
            onToggleReelPause = {
                if (reelPlaying) {
                    exoPlayer.pause()
                } else {
                    exoPlayer.play()
                }
            },
            onToggleReelMute = {
                reelMuted = !reelMuted
                exoPlayer.volume = if (reelMuted) 0f else reelSavedVolume
            },
            onStopReel = {
                reelPlaying = false
                exoPlayer.volume = if (isMuted) 0f else reelSavedVolume
            },
            onSeekToMs = { targetMs, _ ->
                exoPlayer.seekTo(targetMs)
                subtitleEngine.onSeek()
                positionMs = targetMs
                exoPlayer.play()
            },
            onToggleOrientation = {
                val pos = max(0L, exoPlayer.currentPosition)
                exoPlayer.pause()
                showSlicesSheet = false
                onOpenLandscapeFullscreen(session, pos)
            },
            onDismiss = { showSlicesSheet = false },
        )
    }
}

@Composable
private fun YtIconCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    sizeDp: Int = 32,
    iconDp: Int = 17,
    bgAlpha: Float = 0.42f,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = bgAlpha))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconDp.dp),
        )
    }
}
