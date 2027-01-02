package com.streamforge.cloudstream

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Rational
import android.view.TextureView
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin + Jetpack Compose + Material 3 full-screen cinema player.
 *
 * Runs Media3 ExoPlayer + LiveSubtitleEngine (offline Sherpa-ONNX / OpenASR / TinyASR)
 * + 60fps native KTV bilingual subtitles completely outside Chromium WebView, eliminating
 * WebView reconciliation & JS bridge overhead during playback.
 */
@OptIn(UnstableApi::class)
class NativeComposePlayerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_HEADERS_JSON = "headersJson"
        const val EXTRA_START_POSITION_MS = "startPositionMs"
        const val EXTRA_IS_HLS = "isHls"
        const val EXTRA_SUBTITLE_ENABLED = "subtitleEnabled"
        const val EXTRA_SUBTITLE_MODE = "subtitleMode"
        const val EXTRA_SUBTITLE_FONT_SIZE = "subtitleFontSize"
        const val EXTRA_KARAOKE_ENABLED = "karaokeEnabled"
        const val EXTRA_ENGINE_PREF = "enginePref"
        const val EXTRA_CLOUD_PROVIDER = "cloudProvider"
        const val EXTRA_CLOUD_ENDPOINT = "cloudEndpoint"
        const val EXTRA_MODEL = "model"
        const val EXTRA_PRECISION = "precision"
        const val EXTRA_TINY_DECODE_MODE = "tinyDecodeMode"
        const val EXTRA_ASR_USE_ITN = "asrUseItn"
        const val EXTRA_ASR_THREADS = "asrThreads"
        const val EXTRA_STREAMING_CHUNK_MS = "streamingChunkMs"
        const val EXTRA_STREAMING_OVERLAP_MS = "streamingOverlapMs"
        const val EXTRA_OPENASR_QUANT = "openAsrQuant"
        const val EXTRA_ASR_LANGUAGE = "asrLanguage"
        const val EXTRA_VAD_MODE = "vadMode"
        const val EXTRA_SYNC_STRATEGY = "syncStrategy"
        const val EXTRA_SYNC_OFFSET_MS = "syncOffsetMs"
        const val EXTRA_GITHUB_REPO = "githubRepo"
        const val EXTRA_PLAYLIST_JSON = "playlistJson"
        const val EXTRA_EPISODE_INDEX = "episodeIndex"
        const val EXTRA_BASE_TITLE = "baseTitle"
        const val EXTRA_PLAYBACK_SPEED = "playbackSpeed"
        const val EXTRA_ASPECT_MODE = "aspectMode"
        const val EXTRA_INTRO_SKIP_SEC = "introSkipSec"
        const val EXTRA_PAGE_URL = "pageUrl"
        const val EXTRA_USE_PROXY = "useProxy"
        const val EXTRA_PREFER_NO_REFERER = "preferNoReferer"

        const val RESULT_POSITION_MS = "positionMs"
        const val RESULT_DURATION_MS = "durationMs"
        const val RESULT_EPISODE_INDEX = "episodeIndex"
        const val RESULT_EPISODE_LABEL = "episodeLabel"
        const val RESULT_STREAM_URL = "streamUrl"
        const val RESULT_IS_HLS = "isHls"
        const val RESULT_SUBTITLE_ENABLED = "subtitleEnabled"
        const val RESULT_SUBTITLE_MODE = "subtitleMode"
        const val RESULT_SUBTITLE_FONT_SIZE = "subtitleFontSize"
        const val RESULT_KARAOKE_ENABLED = "karaokeEnabled"
        const val RESULT_MODEL = "model"
        const val RESULT_PRECISION = "precision"
        const val RESULT_OPENASR_QUANT = "openAsrQuant"
        const val RESULT_ASR_LANGUAGE = "asrLanguage"
        const val RESULT_VAD_MODE = "vadMode"
        const val RESULT_SYNC_STRATEGY = "syncStrategy"
        const val RESULT_SYNC_OFFSET_MS = "syncOffsetMs"
        const val RESULT_PLAYBACK_SPEED = "playbackSpeed"
        const val RESULT_ASPECT_MODE = "aspectMode"
        const val RESULT_INTRO_SKIP_SEC = "introSkipSec"
        const val RESULT_ENGINE_PREF = "enginePref"
        const val RESULT_CLOUD_PROVIDER = "cloudProvider"
        const val RESULT_CLOUD_ENDPOINT = "cloudEndpoint"
        const val RESULT_TINY_DECODE_MODE = "tinyAsrDecodeMode"
        const val RESULT_ASR_USE_ITN = "asrUseItn"
        const val RESULT_ASR_THREADS = "asrThreads"
        const val RESULT_STREAMING_CHUNK_MS = "streamingChunkMs"
        const val RESULT_STREAMING_OVERLAP_MS = "streamingOverlapMs"
    }

    private data class PlaylistEpisode(
        val name: String,
        val url: String,
        val isHls: Boolean,
        val referer: String = "",
        val origin: String = "",
        val preferNoReferer: Boolean = false,
    )

    private var exoPlayer: ExoPlayer? = null
    private var subtitleEngine: LiveSubtitleEngine? = null
    private var inPipModeState = mutableStateOf(false)

    // Live mutable settings shared with ActivityResult & onFinish
    private val subtitleEnabledState = mutableStateOf(false)
    private val subtitleModeState = mutableStateOf("bilingual")
    private val subtitleFontSizeState = mutableStateOf("md")
    private val karaokeEnabledState = mutableStateOf(true)
    private val localModelState = mutableStateOf(LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE)
    private val precisionState = mutableStateOf(SherpaLocalRecognizer.PRECISION_INT8)
    private val openAsrQuantState = mutableStateOf(OpenAsrLocalRecognizer.QUANT_Q4_K)
    private val asrLanguageState = mutableStateOf("ja")
    private val vadModeState = mutableStateOf(LiveSubtitleEngine.VAD_MODE_STANDARD)
    private val syncStrategyState = mutableStateOf(LiveSubtitleEngine.SYNC_STRATEGY_AUTO)
    private val syncOffsetMsState = mutableIntStateOf(0)
    private val playbackSpeedState = mutableFloatStateOf(1.0f)
    private val aspectModeState = mutableStateOf("fit")
    private val orientationLockModeState = mutableStateOf("auto")
    private val introSkipSecState = mutableIntStateOf(85)
    private var audioManager: AudioManager? = null

    private var enginePref = LiveSubtitleEngine.PREF_AUTO
    private var cloudProvider = LiveSubtitleEngine.CLOUD_PROVIDER_FREE
    private var cloudEndpoint = ""
    private var tinyDecodeMode = TinyAsrLocalRecognizer.DECODE_ACCURATE
    private var asrUseItn = false
    private var asrThreads = 0
    private var streamingChunkMs = 900
    private var streamingOverlapMs = 320
    private var githubRepo = ""
    private var videoWidth = 16
    private var videoHeight = 9
    private var playlist: List<PlaylistEpisode> = emptyList()
    private var playlistNames: List<String> = emptyList()
    private var cachedHttpFactory: DefaultHttpDataSource.Factory? = null
    private var baseTitleText: String = ""
    private val currentTitleState = mutableStateOf("原生播放")
    private val currentEpisodeIndexState = mutableIntStateOf(-1)
    private var currentStreamUrl: String = ""
    private val currentStreamUrlState = mutableStateOf("")
    private var currentIsHls: Boolean = false
    private val currentIsHlsState = mutableStateOf(false)
    private val currentPageUrlState = mutableStateOf("")
    private var currentUseProxy: Boolean = false
    private var currentReferer: String = ""
    private var currentOrigin: String = ""
    private var currentUserAgent: String = ""
    private var currentCookie: String = ""
    private var currentPreferNoReferer: Boolean = false
    private var autoRetryStage: Int = 0
    private var forceLocalHlsProxy: Boolean = false
    private var activeLoadNonce: Int = 0
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val asrControlLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val d = result.data
        if (result.resultCode == Activity.RESULT_OK && d != null) {
            d.getStringExtra(NativeAsrControlActivity.RESULT_MODEL)?.let {
                localModelState.value = LiveSubtitleEngine.normalizeLocalModel(it)
            }
            d.getStringExtra(NativeAsrControlActivity.RESULT_PRECISION)?.let {
                precisionState.value = SherpaLocalRecognizer.normalizePrecision(it)
            }
            d.getStringExtra(NativeAsrControlActivity.RESULT_OPENASR_QUANT)?.let {
                openAsrQuantState.value = OpenAsrLocalRecognizer.normalizeQuant(it)
            }
            d.getStringExtra(NativeAsrControlActivity.RESULT_ASR_LANGUAGE)?.let {
                asrLanguageState.value = SherpaLocalRecognizer.normalizeLanguage(it)
            }
            d.getStringExtra(NativeAsrControlActivity.RESULT_VAD_MODE)?.let {
                vadModeState.value = LiveSubtitleEngine.normalizeVadMode(it)
            }
            d.getStringExtra(NativeAsrControlActivity.RESULT_SYNC_STRATEGY)?.let {
                syncStrategyState.value = LiveSubtitleEngine.normalizeSyncStrategy(it)
            }
            d.getStringExtra(NativeAsrControlActivity.RESULT_ENGINE_PREF)?.let {
                enginePref = LiveSubtitleEngine.normalizeEnginePreference(it)
            }
            d.getStringExtra(NativeAsrControlActivity.RESULT_CLOUD_PROVIDER)?.let {
                cloudProvider = LiveSubtitleEngine.normalizeCloudProvider(it)
            }
            d.getStringExtra(NativeAsrControlActivity.RESULT_CLOUD_ENDPOINT)?.let {
                cloudEndpoint = it.trim().trimEnd('/')
            }
            d.getStringExtra(NativeAsrControlActivity.RESULT_TINY_DECODE_MODE)?.let {
                tinyDecodeMode = TinyAsrLocalRecognizer.normalizeDecodeMode(it)
            }
            if (d.hasExtra(NativeAsrControlActivity.RESULT_ASR_USE_ITN)) {
                asrUseItn = d.getBooleanExtra(NativeAsrControlActivity.RESULT_ASR_USE_ITN, false)
            }
            if (d.hasExtra(NativeAsrControlActivity.RESULT_ASR_THREADS)) {
                asrThreads = d.getIntExtra(NativeAsrControlActivity.RESULT_ASR_THREADS, 0).coerceIn(0, 6)
            }
            if (d.hasExtra(NativeAsrControlActivity.RESULT_STREAMING_CHUNK_MS)) {
                streamingChunkMs = LiveSubtitleEngine.clampStreamingChunkMs(
                    d.getIntExtra(NativeAsrControlActivity.RESULT_STREAMING_CHUNK_MS, 900)
                )
            }
            if (d.hasExtra(NativeAsrControlActivity.RESULT_STREAMING_OVERLAP_MS)) {
                streamingOverlapMs = LiveSubtitleEngine.clampStreamingOverlapMs(
                    d.getIntExtra(NativeAsrControlActivity.RESULT_STREAMING_OVERLAP_MS, 320)
                )
            }
            if (d.hasExtra(NativeAsrControlActivity.RESULT_SYNC_OFFSET_MS)) {
                syncOffsetMsState.intValue = LiveSubtitleEngine.clampSyncOffsetMs(
                    d.getIntExtra(NativeAsrControlActivity.RESULT_SYNC_OFFSET_MS, 0)
                )
            }
            pushSubtitleConfigToEngine()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLogManager.install(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyDarkCinemaSystemBars(this, immersiveFullscreen = true)

        val streamUrl = intent.getStringExtra(EXTRA_URL)?.trim().orEmpty()
        if (streamUrl.isEmpty()) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        val title = intent.getStringExtra(EXTRA_TITLE)?.trim().orEmpty().ifBlank { "原生播放" }
        baseTitleText = intent.getStringExtra(EXTRA_BASE_TITLE)?.trim().orEmpty().ifBlank {
            title.substringBefore(" · ").ifBlank { title }
        }
        playlist = parsePlaylistJson(intent.getStringExtra(EXTRA_PLAYLIST_JSON))
        playlistNames = playlist.map { it.name }
        val requestedIdx = intent.getIntExtra(EXTRA_EPISODE_INDEX, -1)
        val initialIdx = if (requestedIdx in playlist.indices) requestedIdx else -1
        currentEpisodeIndexState.intValue = initialIdx
        currentTitleState.value = title
        currentStreamUrl = streamUrl
        currentStreamUrlState.value = streamUrl
        currentPageUrlState.value = intent.getStringExtra(EXTRA_PAGE_URL)?.trim().orEmpty()
        currentUseProxy = intent.getBooleanExtra(EXTRA_USE_PROXY, false)
        currentPreferNoReferer = intent.getBooleanExtra(EXTRA_PREFER_NO_REFERER, false)
        val headersMap = parseHeadersJson(intent.getStringExtra(EXTRA_HEADERS_JSON))
        currentReferer = if (currentPreferNoReferer) "" else headersMap.entries.firstOrNull { it.key.equals("referer", ignoreCase = true) }?.value.orEmpty()
        currentOrigin = if (currentPreferNoReferer) "" else headersMap.entries.firstOrNull { it.key.equals("origin", ignoreCase = true) }?.value.orEmpty()
        currentUserAgent = headersMap.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value.orEmpty()
        currentCookie = headersMap.entries.firstOrNull { it.key.equals("cookie", ignoreCase = true) }?.value.orEmpty()
        val startPosMs = max(0L, intent.getLongExtra(EXTRA_START_POSITION_MS, 0L))
        val isHlsHint = intent.getBooleanExtra(EXTRA_IS_HLS, false) ||
            NativeStore.isHlsStreamUrl(streamUrl)
        currentIsHls = isHlsHint
        currentIsHlsState.value = isHlsHint

        subtitleEnabledState.value = intent.getBooleanExtra(EXTRA_SUBTITLE_ENABLED, false)
        subtitleModeState.value = intent.getStringExtra(EXTRA_SUBTITLE_MODE)?.takeIf {
            it == "bilingual" || it == "zh" || it == "ja"
        } ?: "bilingual"
        subtitleFontSizeState.value = intent.getStringExtra(EXTRA_SUBTITLE_FONT_SIZE)?.takeIf {
            it == "sm" || it == "md" || it == "lg"
        } ?: "md"
        karaokeEnabledState.value = intent.getBooleanExtra(EXTRA_KARAOKE_ENABLED, true)

        enginePref = LiveSubtitleEngine.normalizeEnginePreference(
            intent.getStringExtra(EXTRA_ENGINE_PREF) ?: LiveSubtitleEngine.PREF_AUTO
        )
        cloudProvider = LiveSubtitleEngine.normalizeCloudProvider(
            intent.getStringExtra(EXTRA_CLOUD_PROVIDER) ?: LiveSubtitleEngine.CLOUD_PROVIDER_FREE
        )
        cloudEndpoint = intent.getStringExtra(EXTRA_CLOUD_ENDPOINT) ?: ""
        localModelState.value = LiveSubtitleEngine.normalizeLocalModel(
            intent.getStringExtra(EXTRA_MODEL) ?: LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE
        )
        precisionState.value = SherpaLocalRecognizer.normalizePrecision(
            intent.getStringExtra(EXTRA_PRECISION) ?: SherpaLocalRecognizer.PRECISION_INT8
        )
        tinyDecodeMode = TinyAsrLocalRecognizer.normalizeDecodeMode(
            intent.getStringExtra(EXTRA_TINY_DECODE_MODE) ?: TinyAsrLocalRecognizer.DECODE_ACCURATE
        )
        asrUseItn = intent.getBooleanExtra(EXTRA_ASR_USE_ITN, false)
        asrThreads = intent.getIntExtra(EXTRA_ASR_THREADS, 0).coerceIn(0, 6)
        streamingChunkMs = LiveSubtitleEngine.clampStreamingChunkMs(intent.getIntExtra(EXTRA_STREAMING_CHUNK_MS, 900))
        streamingOverlapMs = LiveSubtitleEngine.clampStreamingOverlapMs(intent.getIntExtra(EXTRA_STREAMING_OVERLAP_MS, 320))
        openAsrQuantState.value = OpenAsrLocalRecognizer.normalizeQuant(
            intent.getStringExtra(EXTRA_OPENASR_QUANT) ?: OpenAsrLocalRecognizer.QUANT_Q4_K
        )
        asrLanguageState.value = SherpaLocalRecognizer.normalizeLanguage(
            intent.getStringExtra(EXTRA_ASR_LANGUAGE) ?: "ja"
        )
        vadModeState.value = LiveSubtitleEngine.normalizeVadMode(
            intent.getStringExtra(EXTRA_VAD_MODE) ?: LiveSubtitleEngine.VAD_MODE_STANDARD
        )
        syncStrategyState.value = LiveSubtitleEngine.normalizeSyncStrategy(
            intent.getStringExtra(EXTRA_SYNC_STRATEGY) ?: LiveSubtitleEngine.SYNC_STRATEGY_AUTO
        )
        syncOffsetMsState.intValue = LiveSubtitleEngine.clampSyncOffsetMs(
            intent.getIntExtra(EXTRA_SYNC_OFFSET_MS, 0)
        )
        val rawSpeedExtra = intent.getFloatExtra(EXTRA_PLAYBACK_SPEED, 1.0f)
        playbackSpeedState.floatValue = if (rawSpeedExtra.isFinite()) rawSpeedExtra.coerceIn(0.5f, 2.0f) else 1.0f
        aspectModeState.value = intent.getStringExtra(EXTRA_ASPECT_MODE)?.takeIf {
            it == "fit" || it == "fill" || it == "16:9" || it == "4:3"
        } ?: "fit"
        introSkipSecState.intValue = intent.getIntExtra(EXTRA_INTRO_SKIP_SEC, 85).coerceIn(15, 300)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        githubRepo = intent.getStringExtra(EXTRA_GITHUB_REPO) ?: ""

        val engineStatusState = mutableStateOf("")
        val engineLabelState = mutableStateOf("")

        val engine = LiveSubtitleEngine(
            this,
            LiveSubtitleEngine.Listener { _, _, _, statusText, engineLabel, _ ->
                if (!isFinishing && !isDestroyed) {
                    engineStatusState.value = statusText ?: ""
                    engineLabelState.value = engineLabel ?: ""
                }
            },
        )
        subtitleEngine = engine
        pushSubtitleConfigToEngine()

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean,
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(false)
                    .setAudioProcessors(arrayOf<AudioProcessor>(engine.audioProcessor))
                    .build()
            }
        }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(8000, 24000, 1000, 1500)
            .build()

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(12000)
            .setReadTimeoutMs(18000)

        val userAgent = headersMap.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value
        if (!userAgent.isNullOrBlank()) {
            httpFactory.setUserAgent(userAgent)
        }
        if (headersMap.isNotEmpty()) {
            httpFactory.setDefaultRequestProperties(headersMap)
        }
        cachedHttpFactory = httpFactory

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        exoPlayer = player
        prepareAndPlayStream(
            rawUrl = streamUrl,
            isHlsHint = isHlsHint,
            seekPosMs = startPosMs,
            stripReferer = currentPreferNoReferer,
            forceHls = false,
            allowChunkless = true,
            forceLocalProxy = false,
            stage = 0,
        )

        try {
            engine.setEnabled(subtitleEnabledState.value)
        } catch (t: Throwable) {
            CrashLogManager.recordThrowable(this, "compose_player", "error", "initEngineSetEnabled", t, Thread.currentThread().name)
            subtitleEnabledState.value = false
            engineStatusState.value = "字幕初始化异常：${t.message ?: t.javaClass.simpleName}"
        }

        setContent {
            StreamForgeM3Theme {
                val epIdx = currentEpisodeIndexState.intValue
                NativeComposePlayerScreen(
                    player = player,
                    subtitleEngine = engine,
                    title = currentTitleState.value,
                    inPipMode = inPipModeState.value,
                    episodeIndex = epIdx,
                    episodeCount = playlist.size,
                    episodeNames = playlistNames,
                    hasPrevEpisode = epIdx > 0 && playlist.size > 1,
                    hasNextEpisode = epIdx >= 0 && epIdx + 1 < playlist.size,
                    onPrevEpisode = { switchToEpisode(currentEpisodeIndexState.intValue - 1) },
                    onNextEpisode = { switchToEpisode(currentEpisodeIndexState.intValue + 1) },
                    onSelectEpisode = { targetIdx -> switchToEpisode(targetIdx) },
                    subtitleEnabled = subtitleEnabledState.value,
                    subtitleMode = subtitleModeState.value,
                    subtitleFontSize = subtitleFontSizeState.value,
                    karaokeEnabled = karaokeEnabledState.value,
                    localModel = localModelState.value,
                    precision = precisionState.value,
                    openAsrQuant = openAsrQuantState.value,
                    asrLanguage = asrLanguageState.value,
                    vadMode = vadModeState.value,
                    syncStrategy = syncStrategyState.value,
                    syncOffsetMs = syncOffsetMsState.intValue,
                    engineStatus = engineStatusState.value,
                    engineLabel = engineLabelState.value,
                    initialPlaybackSpeed = playbackSpeedState.floatValue,
                    onPlaybackSpeedChange = { next ->
                        val clamped = if (next.isFinite()) next.coerceIn(0.5f, 2.0f) else 1.0f
                        playbackSpeedState.floatValue = clamped
                        try {
                            val h = java.net.URL(currentStreamUrl).host.orEmpty()
                            if (h.isNotBlank()) NativeStore.recordGestureHostSpeed(this, h, clamped)
                        } catch (_: Throwable) {}
                    },
                    initialAspectMode = aspectModeState.value,
                    onAspectModeChange = { next ->
                        aspectModeState.value = if (next == "fit" || next == "fill" || next == "16:9" || next == "4:3") next else "fit"
                    },
                    initialIntroSkipSec = introSkipSecState.intValue,
                    onIntroSkipSecChange = { next ->
                        introSkipSecState.intValue = next.coerceIn(15, 300)
                    },
                    onGetBrightnessLevel = { readBrightnessLevel() },
                    onSetBrightnessLevel = { level -> applyBrightnessLevel(level) },
                    onGetVolumeLevel = { readVolumeLevel() },
                    onSetVolumeLevel = { level -> applyVolumeLevel(level) },
                    onCopyStreamUrl = { copyCurrentStreamUrl() },
                    onReloadStream = { reloadCurrentStream(stripReferer = false) },
                    onReloadStreamWithoutReferer = { reloadCurrentStream(stripReferer = true) },
                    streamUrl = currentStreamUrlState.value,
                    pageUrl = currentPageUrlState.value,
                    useProxy = currentUseProxy,
                    episodeUrls = playlist.map { it.url },
                    streamHeaders = buildMap {
                        if (currentReferer.isNotBlank()) put("Referer", currentReferer)
                        if (currentUserAgent.isNotBlank()) put("User-Agent", currentUserAgent)
                        if (currentCookie.isNotBlank()) put("Cookie", currentCookie)
                    },
                    isHlsStream = currentIsHlsState.value,
                    onSwitchDirectStream = { u, t, p, hls, ref, ua, ck, pos ->
                        switchDirectStreamInPlace(u, t, p, hls, ref, ua, ck, pos)
                    },
                    onOpenExternalPlayer = { openInExternalPlayer() },
                    onLaunchFloatingOverlay = { launchFloatingOverlayPip() },
                    onVideoSizeChanged = { w, h ->
                        if (w > 0 && h > 0) {
                            videoWidth = w
                            videoHeight = h
                        }
                    },
                    onToggleSubtitle = { next ->
                        subtitleEnabledState.value = next
                        try {
                            engine.setEnabled(next)
                        } catch (t: Throwable) {
                            CrashLogManager.recordThrowable(this, "compose_player", "error", "onToggleSubtitle", t, Thread.currentThread().name)
                            subtitleEnabledState.value = false
                            engineStatusState.value = "字幕切换异常：${t.message ?: t.javaClass.simpleName}"
                        }
                    },
                    onSubtitleModeChange = { subtitleModeState.value = it },
                    onSubtitleFontSizeChange = { subtitleFontSizeState.value = it },
                    onKaraokeChange = { karaokeEnabledState.value = it },
                    onModelChange = {
                        localModelState.value = it
                        pushSubtitleConfigToEngine()
                    },
                    onLanguageChange = {
                        asrLanguageState.value = SherpaLocalRecognizer.normalizeLanguage(it)
                        pushSubtitleConfigToEngine()
                    },
                    onVadModeChange = {
                        vadModeState.value = LiveSubtitleEngine.normalizeVadMode(it)
                        pushSubtitleConfigToEngine()
                    },
                    onSyncOffsetChange = {
                        syncOffsetMsState.intValue = LiveSubtitleEngine.clampSyncOffsetMs(it)
                        pushSubtitleConfigToEngine()
                    },
                    onOpenFullAsrCenter = {
                        try {
                            val intent = Intent(this, NativeAsrControlActivity::class.java).apply {
                                putExtra(NativeAsrControlActivity.EXTRA_MODEL, localModelState.value)
                                putExtra(NativeAsrControlActivity.EXTRA_PRECISION, precisionState.value)
                                putExtra(NativeAsrControlActivity.EXTRA_OPENASR_QUANT, openAsrQuantState.value)
                                putExtra(NativeAsrControlActivity.EXTRA_SYNC_OFFSET_MS, syncOffsetMsState.intValue)
                                putExtra(NativeAsrControlActivity.EXTRA_ASR_LANGUAGE, asrLanguageState.value)
                                putExtra(NativeAsrControlActivity.EXTRA_VAD_MODE, vadModeState.value)
                                putExtra(NativeAsrControlActivity.EXTRA_SYNC_STRATEGY, syncStrategyState.value)
                                putExtra(NativeAsrControlActivity.EXTRA_ENGINE_PREF, enginePref)
                                putExtra(NativeAsrControlActivity.EXTRA_CLOUD_PROVIDER, cloudProvider)
                                putExtra(NativeAsrControlActivity.EXTRA_CLOUD_ENDPOINT, cloudEndpoint)
                                putExtra(NativeAsrControlActivity.EXTRA_TINY_DECODE_MODE, tinyDecodeMode)
                                putExtra(NativeAsrControlActivity.EXTRA_ASR_USE_ITN, asrUseItn)
                                putExtra(NativeAsrControlActivity.EXTRA_ASR_THREADS, asrThreads)
                                putExtra(NativeAsrControlActivity.EXTRA_STREAMING_CHUNK_MS, streamingChunkMs)
                                putExtra(NativeAsrControlActivity.EXTRA_STREAMING_OVERLAP_MS, streamingOverlapMs)
                                putExtra(NativeAsrControlActivity.EXTRA_GITHUB_REPO, githubRepo)
                            }
                            asrControlLauncher.launch(intent)
                        } catch (t: Throwable) {
                            CrashLogManager.recordThrowable(this, "compose_player", "error", "openFullAsrCenter", t, Thread.currentThread().name)
                            engineStatusState.value = "无法打开模型管理：${t.message ?: t.javaClass.simpleName}"
                        }
                    },
                    orientationLockMode = orientationLockModeState.value,
                    onToggleOrientation = { toggleScreenOrientation() },
                    onEnterPip = { enterSystemPip() },
                    onAutoRetryPlaybackError = { error -> handleComposePlaybackErrorRetry(error) },
                    onFormatPlaybackError = { error -> describeComposePlaybackError(error) },
                    onClose = { finishWithResult() },
                )
            }
        }
    }

    private fun pushSubtitleConfigToEngine() {
        try {
            NativeKeystoreAndBrainEngine.applySubtitleTranslationConfig(this)
            subtitleEngine?.setEngineConfig(
                enginePref,
                cloudProvider,
                cloudEndpoint,
                localModelState.value,
                precisionState.value,
                tinyDecodeMode,
                openAsrQuantState.value,
                asrLanguageState.value,
                asrUseItn,
                asrThreads,
                vadModeState.value,
                streamingChunkMs,
                streamingOverlapMs,
                syncStrategyState.value,
                syncOffsetMsState.intValue,
            )
        } catch (t: Throwable) {
            CrashLogManager.recordThrowable(this, "compose_player", "error", "pushSubtitleConfigToEngine", t, Thread.currentThread().name)
        }
    }

    private fun toggleScreenOrientation() {
        val nextMode = when (orientationLockModeState.value) {
            "auto" -> "landscape"
            "landscape" -> "portrait"
            else -> "auto"
        }
        orientationLockModeState.value = nextMode
        requestedOrientation = when (nextMode) {
            "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun readBrightnessLevel(): Float {
        return try {
            val current = window?.attributes?.screenBrightness ?: -1f
            if (current >= 0f && current.isFinite()) current.coerceIn(0.05f, 1.0f) else 0.5f
        } catch (_: Throwable) {
            0.5f
        }
    }

    private fun applyBrightnessLevel(level: Float) {
        try {
            val w = window ?: return
            val lp = w.attributes
            lp.screenBrightness = if (level.isFinite()) level.coerceIn(0.05f, 1.0f) else 0.5f
            w.attributes = lp
        } catch (_: Throwable) {
            // Ignore window attribute failures on restricted OEM ROMs
        }
    }

    private fun readVolumeLevel(): Float {
        return try {
            val am = audioManager ?: return 0.5f
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (maxVol <= 0) 0f else (am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
        } catch (_: Throwable) {
            0.5f
        }
    }

    private fun applyVolumeLevel(level: Float) {
        try {
            val am = audioManager ?: return
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (maxVol <= 0) return
            val safe = if (level.isFinite()) level.coerceIn(0f, 1f) else 0.5f
            val targetVol = (safe * maxVol).roundToInt().coerceIn(0, maxVol)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
        } catch (_: Throwable) {
            // Ignore Do-Not-Disturb or OEM volume restriction exceptions
        }
    }

    private fun copyCurrentStreamUrl(): Boolean {
        val url = currentStreamUrl.trim()
        if (url.isEmpty()) return false
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            cm.setPrimaryClip(ClipData.newPlainText("stream_url", url))
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun openInExternalPlayer(): Boolean {
        val url = currentStreamUrl.trim()
        if (url.isEmpty()) return false
        return try {
            val posMs = max(0L, exoPlayer?.currentPosition ?: 0L)
            exoPlayer?.pause()
            val defPlayer = NativeExternalPlayerEngine.loadDefaultExternalPlayer(this)
            val targetPkg = defPlayer?.packageName ?: NativeExternalPlayerEngine.SYSTEM_PLAYER_CHOOSER_PKG
            val needTunnel = currentCookie.isNotBlank() || currentReferer.isNotBlank() || currentUseProxy
            val (ok, msg) = NativeExternalPlayerEngine.launchExternalPlayer(
                context = this,
                streamUrl = url,
                title = currentTitleState.value,
                isHls = currentIsHls,
                packageName = targetPkg,
                referer = currentReferer,
                userAgent = currentUserAgent,
                cookie = currentCookie,
                positionMs = posMs,
                useLocalProxyTunnel = needTunnel,
                useProxy = currentUseProxy,
            )
            NativeStore.appendLog("INFO", "PLAYER", "调用外部播放器($targetPkg)：$msg")
            ok
        } catch (_: Throwable) {
            false
        }
    }

    private fun launchFloatingOverlayPip(): Boolean {
        val url = currentStreamUrl.trim()
        if (url.isEmpty()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return false
        }
        return try {
            val posMs = max(0L, exoPlayer?.currentPosition ?: 0L)
            exoPlayer?.pause()
            val svcIntent = Intent(this, FloatingPipService::class.java).apply {
                action = FloatingPipService.ACTION_START
                putExtra(FloatingPipService.EXTRA_STREAM_URL, url)
                putExtra(FloatingPipService.EXTRA_STREAM_TYPE, if (currentIsHls) "hls" else "mp4")
                putExtra(FloatingPipService.EXTRA_TITLE, currentTitleState.value)
                putExtra(FloatingPipService.EXTRA_START_MS, posMs)
                putExtra(FloatingPipService.EXTRA_WIDTH_DP, FloatingPipService.getSavedPreferredWidthDp(this@NativeComposePlayerActivity))
                if (currentReferer.isNotBlank()) putExtra(FloatingPipService.EXTRA_REFERER, currentReferer)
                if (currentUserAgent.isNotBlank()) putExtra(FloatingPipService.EXTRA_USER_AGENT, currentUserAgent)
                if (currentCookie.isNotBlank()) putExtra(FloatingPipService.EXTRA_COOKIE, currentCookie)
                if (currentPageUrlState.value.isNotBlank()) putExtra(FloatingPipService.EXTRA_PAGE_URL, currentPageUrlState.value)
                putExtra(FloatingPipService.EXTRA_USE_PROXY, currentUseProxy)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svcIntent)
            } else {
                startService(svcIntent)
            }
            NativeStore.appendLog("INFO", "PLAYER", "切至全局悬浮小窗播放")
            finishWithResult()
            true
        } catch (t: Throwable) {
            CrashLogManager.recordThrowable(this, "compose_player", "error", "launchFloatingOverlayPip", t, Thread.currentThread().name)
            false
        }
    }

    private fun enterSystemPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val safeW = videoWidth.coerceIn(1, 3840)
                val safeH = videoHeight.coerceIn(1, 2160)
                val ratio = Rational(safeW, safeH)
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(ratio)
                    .build()
                enterPictureInPictureMode(params)
            } catch (_: Exception) {
                // Ignore if device disables PiP
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPipModeState.value = isInPictureInPictureMode
        if (!isInPictureInPictureMode) {
            applyDarkCinemaSystemBars(this, immersiveFullscreen = true)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (exoPlayer?.isPlaying == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            enterSystemPip()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isInPictureInPictureMode) {
            exoPlayer?.pause()
        }
    }

    private fun finishWithResult() {
        val posMs = max(0L, exoPlayer?.currentPosition ?: 0L)
        val durMs = max(0L, exoPlayer?.duration ?: 0L)
        val epIdx = currentEpisodeIndexState.intValue
        val epLabel = if (epIdx in playlist.indices) playlist[epIdx].name else ""
        val result = Intent().apply {
            putExtra(RESULT_POSITION_MS, posMs)
            putExtra(RESULT_DURATION_MS, durMs)
            putExtra(RESULT_EPISODE_INDEX, epIdx)
            putExtra(RESULT_EPISODE_LABEL, epLabel)
            putExtra(RESULT_STREAM_URL, currentStreamUrl)
            putExtra(RESULT_IS_HLS, currentIsHls)
            putExtra(RESULT_SUBTITLE_ENABLED, subtitleEnabledState.value)
            putExtra(RESULT_SUBTITLE_MODE, subtitleModeState.value)
            putExtra(RESULT_SUBTITLE_FONT_SIZE, subtitleFontSizeState.value)
            putExtra(RESULT_KARAOKE_ENABLED, karaokeEnabledState.value)
            putExtra(RESULT_MODEL, localModelState.value)
            putExtra(RESULT_PRECISION, precisionState.value)
            putExtra(RESULT_OPENASR_QUANT, openAsrQuantState.value)
            putExtra(RESULT_ASR_LANGUAGE, asrLanguageState.value)
            putExtra(RESULT_VAD_MODE, vadModeState.value)
            putExtra(RESULT_SYNC_STRATEGY, syncStrategyState.value)
            putExtra(RESULT_SYNC_OFFSET_MS, syncOffsetMsState.intValue)
            putExtra(RESULT_PLAYBACK_SPEED, playbackSpeedState.floatValue)
            putExtra(RESULT_ASPECT_MODE, aspectModeState.value)
            putExtra(RESULT_INTRO_SKIP_SEC, introSkipSecState.intValue)
            putExtra(RESULT_ENGINE_PREF, enginePref)
            putExtra(RESULT_CLOUD_PROVIDER, cloudProvider)
            putExtra(RESULT_CLOUD_ENDPOINT, cloudEndpoint)
            putExtra(RESULT_TINY_DECODE_MODE, tinyDecodeMode)
            putExtra(RESULT_ASR_USE_ITN, asrUseItn)
            putExtra(RESULT_ASR_THREADS, asrThreads)
            putExtra(RESULT_STREAMING_CHUNK_MS, streamingChunkMs)
            putExtra(RESULT_STREAMING_OVERLAP_MS, streamingOverlapMs)
        }
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private fun isDisguisedHlsUrl(rawUrl: String): Boolean {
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

    private fun buildMediaSource(
        url: String,
        isHlsHint: Boolean,
        httpFactory: DefaultHttpDataSource.Factory,
        allowChunkless: Boolean = true,
    ): MediaSource {
        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(url))
        if (isHlsHint) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        val mediaItem = mediaItemBuilder.build()
        return if (isHlsHint) {
            HlsMediaSource.Factory(httpFactory)
                .setAllowChunklessPreparation(allowChunkless)
                .createMediaSource(mediaItem)
        } else {
            DefaultMediaSourceFactory(this)
                .setDataSourceFactory(httpFactory)
                .createMediaSource(mediaItem)
        }
    }

    private fun prepareAndPlayStream(
        rawUrl: String,
        isHlsHint: Boolean,
        seekPosMs: Long,
        stripReferer: Boolean = false,
        forceHls: Boolean = false,
        allowChunkless: Boolean = true,
        forceLocalProxy: Boolean = false,
        stage: Int = 0,
    ) {
        val player = exoPlayer ?: return
        val cleanUrl = rawUrl.trim()
        if (cleanUrl.isEmpty()) return
        val nonce = ++activeLoadNonce
        autoRetryStage = stage
        forceLocalHlsProxy = forceLocalProxy
        val effectiveStripRef = stripReferer || currentPreferNoReferer
        val effectiveReferer = if (effectiveStripRef) "" else currentReferer.trim()
        val effectiveOrigin = if (effectiveStripRef) "" else currentOrigin.trim()
        val effectiveUa = currentUserAgent.trim()
        val effectiveCookie = currentCookie.trim()
        val effectiveHls = forceHls || isHlsHint || NativeStore.isHlsStreamUrl(cleanUrl)
        val useUpstreamSocks = currentUseProxy && ProxyRouter.isEnabled()
        val hasCustomStreamHeaders = effectiveReferer.isNotBlank() || effectiveOrigin.isNotBlank() || effectiveCookie.isNotBlank()
        val useHlsLoopback = effectiveHls && (forceLocalProxy || useUpstreamSocks || hasCustomStreamHeaders || isDisguisedHlsUrl(cleanUrl))
        val useProgressiveLoopback = !effectiveHls && useUpstreamSocks

        activityScope.launch {
            val resolvedUrl = withContext(Dispatchers.IO) {
                LocalMediaProxy.getInstance().bindContext(applicationContext)
                if (useHlsLoopback) {
                    try {
                        LocalMediaProxy.getInstance().registerHls(
                            cleanUrl,
                            effectiveReferer,
                            effectiveOrigin,
                            effectiveUa,
                            effectiveCookie,
                            useUpstreamSocks,
                            currentPageUrlState.value,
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
            if (nonce != activeLoadNonce || isFinishing || isDestroyed) return@launch
            val usingLocalProxy = (useHlsLoopback || useProgressiveLoopback) && resolvedUrl != cleanUrl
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
            cachedHttpFactory = httpFactory
            currentIsHls = effectiveHls
            currentIsHlsState.value = effectiveHls
            try {
                player.setSeekParameters(if (effectiveHls) SeekParameters.DEFAULT else SeekParameters.CLOSEST_SYNC)
                player.setPlaybackSpeed(playbackSpeedState.floatValue)
                player.setMediaSource(buildMediaSource(resolvedUrl, effectiveHls, httpFactory, allowChunkless = allowChunkless))
                if (seekPosMs > 0L) {
                    player.seekTo(seekPosMs)
                } else {
                    player.seekTo(0L)
                }
                player.playWhenReady = true
                player.prepare()
                subtitleEngine?.onSeek()
            } catch (t: Throwable) {
                CrashLogManager.recordThrowable(this@NativeComposePlayerActivity, "compose_player", "error", "prepareAndPlayStream", t, Thread.currentThread().name)
            }
        }
    }

    private fun handleComposePlaybackErrorRetry(error: PlaybackException): Boolean {
        val player = exoPlayer ?: return false
        val url = currentStreamUrl.trim()
        if (url.isEmpty()) return false
        val resumePos = max(0L, player.currentPosition)
        val curHls = currentIsHls || NativeStore.isHlsStreamUrl(url)
        val hasRef = currentReferer.isNotBlank() || currentOrigin.isNotBlank()
        if (autoRetryStage < 1 && (!curHls || !forceLocalHlsProxy)) {
            prepareAndPlayStream(
                rawUrl = url,
                isHlsHint = true,
                seekPosMs = resumePos,
                stripReferer = false,
                forceHls = true,
                allowChunkless = false,
                forceLocalProxy = true,
                stage = 1,
            )
            return true
        }
        if (autoRetryStage < 2 && hasRef && !currentPreferNoReferer) {
            prepareAndPlayStream(
                rawUrl = url,
                isHlsHint = curHls || !url.contains(".mp4", ignoreCase = true),
                seekPosMs = resumePos,
                stripReferer = true,
                forceHls = curHls || !url.contains(".mp4", ignoreCase = true),
                allowChunkless = false,
                forceLocalProxy = true,
                stage = 2,
            )
            return true
        }
        return false
    }

    private fun describeComposePlaybackError(error: PlaybackException): String {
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
                }
            }
            cur = cur.cause
            depth++
        }
        return error.errorCodeName + (error.message?.let { ": $it" } ?: "")
    }

    private fun switchToEpisode(targetIndex: Int) {
        if (targetIndex !in playlist.indices) return
        val ep = playlist[targetIndex]
        val isHls = ep.isHls || NativeStore.isHlsStreamUrl(ep.url)
        currentEpisodeIndexState.intValue = targetIndex
        currentStreamUrl = ep.url
        currentStreamUrlState.value = ep.url
        currentIsHls = isHls
        currentIsHlsState.value = isHls
        if (ep.referer.isNotBlank()) currentReferer = ep.referer
        if (ep.origin.isNotBlank()) currentOrigin = ep.origin
        currentPreferNoReferer = ep.preferNoReferer
        currentTitleState.value = if (baseTitleText.isNotBlank()) "$baseTitleText · ${ep.name}" else ep.name
        prepareAndPlayStream(
            rawUrl = ep.url,
            isHlsHint = isHls,
            seekPosMs = 0L,
            stripReferer = ep.preferNoReferer,
            forceHls = false,
            allowChunkless = true,
            forceLocalProxy = false,
            stage = 0,
        )
    }

    /** Switches the live ExoPlayer instance in place to a new HLS variant, crawled episode, or watch history item. */
    private fun switchDirectStreamInPlace(
        newUrl: String,
        newTitle: String,
        newPageUrl: String,
        isHls: Boolean,
        referer: String,
        userAgent: String,
        cookie: String,
        startPositionMs: Long = 0L,
    ) {
        val cleanUrl = newUrl.trim()
        if (cleanUrl.isEmpty()) return
        val effectiveHls = isHls || NativeStore.isHlsStreamUrl(cleanUrl)
        currentStreamUrl = cleanUrl
        currentStreamUrlState.value = cleanUrl
        currentIsHls = effectiveHls
        currentIsHlsState.value = effectiveHls
        if (newTitle.isNotBlank()) {
            currentTitleState.value = newTitle.trim()
        }
        if (newPageUrl.isNotBlank()) {
            currentPageUrlState.value = newPageUrl.trim()
        }
        if (referer.isNotBlank()) {
            currentReferer = referer.trim()
            currentOrigin = NativeStore.safeOriginOf(currentReferer)
            currentPreferNoReferer = false
        }
        if (userAgent.isNotBlank()) currentUserAgent = userAgent.trim()
        if (cookie.isNotBlank()) currentCookie = cookie.trim()
        prepareAndPlayStream(
            rawUrl = cleanUrl,
            isHlsHint = effectiveHls,
            seekPosMs = startPositionMs,
            stripReferer = currentPreferNoReferer,
            forceHls = false,
            allowChunkless = true,
            forceLocalProxy = false,
            stage = 0,
        )
    }

    /** Re-prepares the active MediaSource at the current playback position to recover from CDN stalls or anti-hotlink 403s. */
    private fun reloadCurrentStream(stripReferer: Boolean = false) {
        val player = exoPlayer ?: return
        val url = currentStreamUrl.trim()
        if (url.isEmpty()) return
        if (stripReferer) {
            currentReferer = ""
            currentOrigin = ""
            currentPreferNoReferer = true
        }
        val resumePos = max(0L, player.currentPosition)
        prepareAndPlayStream(
            rawUrl = url,
            isHlsHint = currentIsHls,
            seekPosMs = resumePos,
            stripReferer = stripReferer || currentPreferNoReferer,
            forceHls = currentIsHls,
            allowChunkless = false,
            forceLocalProxy = currentIsHls || isDisguisedHlsUrl(url),
            stage = 0,
        )
    }

    private fun parsePlaylistJson(raw: String?): List<PlaylistEpisode> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val limit = min(arr.length(), 200)
            val list = ArrayList<PlaylistEpisode>(limit)
            for (i in 0 until limit) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("url", "").trim()
                if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                    continue
                }
                val name = obj.optString("name", "").trim().ifBlank { "第${i + 1}集" }
                val isHls = obj.optBoolean("isHls", NativeStore.isHlsStreamUrl(url))
                list.add(
                    PlaylistEpisode(
                        name = name,
                        url = url,
                        isHls = isHls,
                        referer = obj.optString("referer", "").trim(),
                        origin = obj.optString("origin", "").trim(),
                        preferNoReferer = obj.optBoolean("preferNoReferer", false),
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        finishWithResult()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            activityScope.cancel()
        } catch (_: Exception) {
        }
        try {
            subtitleEngine?.release()
        } catch (_: Exception) {
        }
        subtitleEngine = null
        try {
            exoPlayer?.release()
        } catch (_: Exception) {
        }
        exoPlayer = null
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        NativePosterLoader.trimMemory(level)
    }

    private fun parseHeadersJson(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val map = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (k.isNotBlank() && v.isNotBlank()) {
                    map[k] = v
                }
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NativeComposePlayerScreen(
    player: ExoPlayer,
    subtitleEngine: LiveSubtitleEngine,
    title: String,
    inPipMode: Boolean,
    episodeIndex: Int = -1,
    episodeCount: Int = 0,
    episodeNames: List<String> = emptyList(),
    hasPrevEpisode: Boolean = false,
    hasNextEpisode: Boolean = false,
    onPrevEpisode: () -> Unit = {},
    onNextEpisode: () -> Unit = {},
    onSelectEpisode: (Int) -> Unit = {},
    subtitleEnabled: Boolean,
    subtitleMode: String,
    subtitleFontSize: String,
    karaokeEnabled: Boolean,
    localModel: String,
    precision: String,
    openAsrQuant: String,
    asrLanguage: String,
    vadMode: String,
    syncStrategy: String,
    syncOffsetMs: Int,
    engineStatus: String,
    engineLabel: String,
    initialPlaybackSpeed: Float = 1.0f,
    onPlaybackSpeedChange: (Float) -> Unit = {},
    initialAspectMode: String = "fit",
    onAspectModeChange: (String) -> Unit = {},
    initialIntroSkipSec: Int = 85,
    onIntroSkipSecChange: (Int) -> Unit = {},
    onGetBrightnessLevel: () -> Float = { 0.5f },
    onSetBrightnessLevel: (Float) -> Unit = {},
    onGetVolumeLevel: () -> Float = { 0.5f },
    onSetVolumeLevel: (Float) -> Unit = {},
    onCopyStreamUrl: () -> Boolean = { false },
    onReloadStream: () -> Unit = {},
    onReloadStreamWithoutReferer: () -> Unit = {},
    streamUrl: String = "",
    pageUrl: String = "",
    useProxy: Boolean = false,
    episodeUrls: List<String> = emptyList(),
    streamHeaders: Map<String, String> = emptyMap(),
    isHlsStream: Boolean = false,
    onSwitchDirectStream: (url: String, title: String, pageUrl: String, isHls: Boolean, referer: String, ua: String, cookie: String, startPositionMs: Long) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onOpenExternalPlayer: () -> Boolean = { false },
    onLaunchFloatingOverlay: () -> Boolean = { false },
    onVideoSizeChanged: (Int, Int) -> Unit,
    onToggleSubtitle: (Boolean) -> Unit,
    onSubtitleModeChange: (String) -> Unit,
    onSubtitleFontSizeChange: (String) -> Unit,
    onKaraokeChange: (Boolean) -> Unit,
    onModelChange: (String) -> Unit,
    onLanguageChange: (String) -> Unit,
    onVadModeChange: (String) -> Unit,
    onSyncOffsetChange: (Int) -> Unit,
    onOpenFullAsrCenter: () -> Unit,
    orientationLockMode: String = "auto",
    onToggleOrientation: () -> Unit,
    onEnterPip: () -> Unit,
    onAutoRetryPlaybackError: (PlaybackException) -> Boolean = { false },
    onFormatPlaybackError: (PlaybackException) -> String = { it.errorCodeName + (it.message?.let { m -> ": $m" } ?: "") },
    onClose: () -> Unit,
) {
    var isPlaying by remember { mutableStateOf(player.isPlaying) }
    var isBuffering by remember { mutableStateOf(true) }
    var hasFirstFrame by remember { mutableStateOf(false) }
    var playbackError by remember { mutableStateOf("") }
    var positionMs by remember { mutableLongStateOf(max(0L, player.currentPosition)) }
    var durationMs by remember { mutableLongStateOf(max(0L, player.duration)) }
    var videoAspectRatio by remember { mutableFloatStateOf(16f / 9f) }
    var aspectMode by remember { mutableStateOf(initialAspectMode) }
    var introSkipSec by remember { mutableIntStateOf(initialIntroSkipSec) }
    var loopStartMs by remember { mutableLongStateOf(-1L) }
    var loopEndMs by remember { mutableLongStateOf(-1L) }
    var speed by remember { mutableFloatStateOf(initialPlaybackSpeed) }
    var controlsVisible by remember { mutableStateOf(true) }
    var controlsLocked by remember { mutableStateOf(false) }
    var hudInteractionTick by remember { mutableIntStateOf(0) }
    var showNetworkStats by remember { mutableStateOf(false) }
    var netHealthLevel by remember { mutableStateOf(NativeNetworkHealthLevel.PROBING) }
    var seekToast by remember { mutableStateOf("") }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubValueMs by remember { mutableLongStateOf(0L) }
    val context = LocalContext.current
    val playerScope = rememberCoroutineScope()
    val gestureMemory = remember { NativeStore.getGestureMemory(context) }
    var subtitleStyle by remember { mutableStateOf(NativeKeystoreAndBrainEngine.getSubtitleStylePrefs(context)) }
    var videoSlices by remember(streamUrl) { mutableStateOf<List<NativeVideoMediaTools.NativeVideoSliceItem>>(emptyList()) }
    var previewReel by remember(streamUrl) { mutableStateOf<NativeVideoMediaTools.NativeGeneratedPreviewReel?>(null) }
    var reelPlaying by remember(streamUrl) { mutableStateOf(false) }
    var reelMuted by remember { mutableStateOf(false) }
    var reelSegmentIndex by remember(streamUrl) { mutableIntStateOf(0) }
    var reelSavedVolume by remember { mutableFloatStateOf(1f) }
    var showSubtitleSheet by remember { mutableStateOf(false) }
    var showSubtitleHistorySheet by remember { mutableStateOf(false) }
    var showVideoSlicesSheet by remember { mutableStateOf(false) }
    var showEpisodeSheet by remember { mutableStateOf(false) }
    var showSleepSheet by remember { mutableStateOf(false) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var showSpecsDiagSheet by remember { mutableStateOf(false) }
    var showExternalPlayerSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showAudioVideoBookmarkSheet by remember { mutableStateOf(false) }
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    val audioController = remember { NativePlayerAudioController() }
    var boostPercent by remember { mutableIntStateOf(100) }
    var eqPreset by remember { mutableStateOf("default") }
    var videoMirrorH by remember { mutableStateOf(false) }
    var videoFlipV by remember { mutableStateOf(false) }
    var videoRotateDeg by remember { mutableIntStateOf(0) }
    var videoZoom by remember { mutableFloatStateOf(1f) }
    var videoPanX by remember { mutableFloatStateOf(0f) }
    var videoPanY by remember { mutableFloatStateOf(0f) }
    val captureKeyframeScreenshot: () -> Unit = captureKeyframe@{
        val tv = textureViewRef
        val bmp = try { tv?.getBitmap() } catch (_: Throwable) { null }
        if (bmp == null) {
            seekToast = "当前画面尚未渲染完成"
            return@captureKeyframe
        }
        playerScope.launch {
            val res = withContext(Dispatchers.IO) {
                try {
                    NativeBookmarkAndScreenshotEngine.savePlayerBitmapToGallery(context, bmp, title)
                } finally {
                    try { bmp.recycle() } catch (_: Throwable) {}
                }
            }
            seekToast = res.getOrElse { "截图失败：${it.message ?: "存储异常"}" }
        }
    }
    var discoveredCatalog by remember(pageUrl, episodeUrls) {
        mutableStateOf(
            NativeSeriesCatalogEngine.buildCatalogFromSimplePlaylist(
                episodes = episodeNames.zip(episodeUrls),
                activeUrl = streamUrl,
            )
        )
    }
    var subtitleHistory by remember { mutableStateOf<List<NativeSubtitleHistoryEntry>>(emptyList()) }

    LaunchedEffect(Unit) {
        NativeKeystoreAndBrainEngine.applySubtitleTranslationConfig(context)
    }

    // Multi-segment audio-enabled Highlight Preview Reel loop
    LaunchedEffect(reelPlaying, previewReel, reelSegmentIndex, reelMuted) {
        val reel = previewReel
        if (!reelPlaying || reel == null || reel.segments.isEmpty()) return@LaunchedEffect
        val seg = reel.segments.getOrNull(reelSegmentIndex)
        if (seg == null) {
            reelPlaying = false
            player.volume = reelSavedVolume
            return@LaunchedEffect
        }
        player.volume = if (reelMuted) 0f else reelSavedVolume
        val startMs = (seg.startSeconds * 1000.0).toLong().coerceAtLeast(0L)
        val endMs = (seg.endSeconds * 1000.0).toLong().coerceAtLeast(startMs + 1500L)
        if (player.currentPosition < startMs - 400L || player.currentPosition > endMs) {
            player.seekTo(startMs)
            subtitleEngine.onSeek()
        }
        if (!player.isPlaying) player.play()
        while (reelPlaying) {
            delay(180L)
            val curPos = player.currentPosition
            if (curPos >= endMs - 120L) {
                if (reelSegmentIndex + 1 < reel.segments.size) {
                    reelSegmentIndex += 1
                } else {
                    reelPlaying = false
                    player.volume = reelSavedVolume
                    seekToast = "精华预览连播完成"
                }
                break
            }
        }
    }
    var sleepTimerActive by remember { mutableStateOf(false) }
    var sleepRemainingSec by remember { mutableIntStateOf(0) }
    var sleepAfterEpisode by remember { mutableStateOf(false) }
    var isHoldSpeeding by remember { mutableStateOf(false) }
    var preHoldSpeed by remember { mutableFloatStateOf(initialPlaybackSpeed) }
    var isDragSeeking by remember { mutableStateOf(false) }
    var dragSeekTargetMs by remember { mutableLongStateOf(0L) }
    var dragAccumPx by remember { mutableFloatStateOf(0f) }
    var dragStartPosMs by remember { mutableLongStateOf(0L) }
    var lastDragToastSec by remember { mutableLongStateOf(-1L) }
    var isVerticalDragging by remember { mutableStateOf(false) }
    var verticalAdjustMode by remember { mutableIntStateOf(0) } // 1=brightness, 2=volume
    var verticalStartLevel by remember { mutableFloatStateOf(0.5f) }
    var verticalAccumPx by remember { mutableFloatStateOf(0f) }
    var lastVerticalPct by remember { mutableIntStateOf(-1) }

    // 60fps native KTV bilingual subtitle frame directly from LiveSubtitleEngine
    var activeSubtitle by remember {
        mutableStateOf<LiveSubtitleEngine.ActiveSubtitleFrame?>(null)
    }
    var liveLeadMs by remember { mutableIntStateOf(3600) }
    var liveMeasuredAsrMs by remember { mutableIntStateOf(0) }
    var liveMeasuredRtf by remember { mutableFloatStateOf(0f) }

    val currentHasNext by rememberUpdatedState(hasNextEpisode)
    val currentOnNext by rememberUpdatedState(onNextEpisode)
    val currentSleepAfterEpisode by rememberUpdatedState(sleepAfterEpisode)

    DisposableEffect(player) {
        try {
            if (player.audioSessionId > 0) {
                audioController.bindSession(player.audioSessionId)
            }
        } catch (_: Throwable) {}
        val listener = object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                audioController.bindSession(audioSessionId)
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onRenderedFirstFrame() {
                hasFirstFrame = true
                isBuffering = false
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playbackError = ""
                    if (player.duration > 0L) {
                        durationMs = player.duration
                    }
                } else if (playbackState == Player.STATE_ENDED) {
                    if (currentSleepAfterEpisode) {
                        sleepAfterEpisode = false
                        sleepTimerActive = false
                        sleepRemainingSec = 0
                        player.pause()
                        seekToast = "本集播完已定时暂停"
                    } else if (currentHasNext) {
                        seekToast = "即将自动播放下一集"
                        positionMs = 0L
                        durationMs = 0L
                        playbackError = ""
                        isBuffering = true
                        currentOnNext()
                    }
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) /
                        videoSize.height.toFloat()
                    if (ratio in 0.3f..4.0f) {
                        videoAspectRatio = ratio
                    }
                    onVideoSizeChanged(videoSize.width, videoSize.height)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (onAutoRetryPlaybackError(error)) {
                    isBuffering = true
                    playbackError = ""
                    return
                }
                isBuffering = false
                playbackError = onFormatPlaybackError(error)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            audioController.release()
            try {
                player.clearVideoTextureView(textureViewRef)
            } catch (_: Throwable) {}
        }
    }

    // Auto-reset A-B loop & subtitle history when switching episodes
    LaunchedEffect(episodeIndex) {
        loopStartMs = -1L
        loopEndMs = -1L
        subtitleHistory = emptyList()
    }

    // Auto-hide transport HUD using gesture memory timeout while playing
    LaunchedEffect(
        controlsVisible,
        isPlaying,
        hudInteractionTick,
        showSubtitleSheet,
        showSubtitleHistorySheet,
        showVideoSlicesSheet,
        showEpisodeSheet,
        showSleepSheet,
        showInfoSheet,
        showAudioVideoBookmarkSheet,
    ) {
        if (controlsVisible && isPlaying && !showSubtitleSheet && !showSubtitleHistorySheet && !showVideoSlicesSheet && !showEpisodeSheet && !showSleepSheet && !showInfoSheet && !showAudioVideoBookmarkSheet) {
            delay((gestureMemory.autoHideControlsSec * 1000L).coerceIn(2000L, 10000L))
            controlsVisible = false
        }
    }

    // Sleep timer 1Hz countdown loop (runs only while active)
    LaunchedEffect(sleepTimerActive) {
        if (!sleepTimerActive) return@LaunchedEffect
        while (sleepRemainingSec > 0) {
            delay(1000L)
            sleepRemainingSec = max(0, sleepRemainingSec - 1)
        }
        if (sleepTimerActive) {
            sleepTimerActive = false
            sleepAfterEpisode = false
            try {
                player.pause()
            } catch (_: Throwable) {
            }
            seekToast = "定时暂停已生效"
        }
    }

    // Clear seek gesture toast
    LaunchedEffect(seekToast) {
        if (seekToast.isNotBlank()) {
            delay(900L)
            seekToast = ""
        }
    }

    // 250ms transport position + audio-clock anchor sync loop
    LaunchedEffect(player, subtitleEngine) {
        while (true) {
            var playing = false
            try {
                playing = player.isPlaying
                val pos = max(0L, player.currentPosition)
                val dur = if (player.duration > 0L) player.duration else durationMs
                if (!isScrubbing && positionMs != pos) {
                    positionMs = pos
                }
                if (durationMs != dur) {
                    durationMs = dur
                }
                if (playing && loopStartMs >= 0L && loopEndMs > loopStartMs + 500L && pos >= loopEndMs) {
                    player.seekTo(loopStartMs)
                    subtitleEngine.onSeek()
                    positionMs = loopStartMs
                }
                subtitleEngine.audioProcessor.updateMediaClockAnchor(pos, playing)
                val nextLead = subtitleEngine.targetLeadMs
                if (liveLeadMs != nextLead) liveLeadMs = nextLead
                val nextAsrMs = subtitleEngine.measuredAsrMs
                if (liveMeasuredAsrMs != nextAsrMs) liveMeasuredAsrMs = nextAsrMs
                val nextRtf = subtitleEngine.measuredRtf
                if (kotlin.math.abs(liveMeasuredRtf - nextRtf) >= 0.005f) liveMeasuredRtf = nextRtf
            } catch (_: Throwable) {
                // Ignore transient player teardown races
            }
            delay(if (playing) 250L else 500L)
        }
    }

    // 60fps native Compose KTV karaoke sampling loop (active only when subtitles enabled)
    LaunchedEffect(subtitleEnabled, player, subtitleEngine) {
        if (!subtitleEnabled) {
            activeSubtitle = null
            return@LaunchedEffect
        }
        while (true) {
            var playing = false
            try {
                playing = player.isPlaying
                val pos = max(0L, player.currentPosition)
                val next = subtitleEngine.sampleActiveCue(pos)
                val prev = activeSubtitle
                if (prev == null || !isSameSubtitleFrame(prev, next)) {
                    activeSubtitle = next
                    if (next.hasCue) {
                        val orig = next.ja.orEmpty().trim()
                        val trans = next.zh.orEmpty().trim()
                        if (orig.isNotEmpty() || trans.isNotEmpty()) {
                            val startAt = if (next.cueStartMs > 0L) next.cueStartMs else pos
                            val endAt = if (next.cueEndMs > startAt) next.cueEndMs else startAt + 3500L
                            val last = subtitleHistory.lastOrNull()
                            if (last == null || (last.original != orig && last.translated != trans)) {
                                val nextList = if (subtitleHistory.size >= 500) {
                                    subtitleHistory.drop(1) + NativeSubtitleHistoryEntry(startAt, endAt, orig, trans)
                                } else {
                                    subtitleHistory + NativeSubtitleHistoryEntry(startAt, endAt, orig, trans)
                                }
                                subtitleHistory = nextList
                            } else if (last.translated.isEmpty() && trans.isNotEmpty()) {
                                subtitleHistory = subtitleHistory.dropLast(1) + last.copy(translated = trans, endMs = max(last.endMs, endAt))
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // Keep playback running if subtitle engine resets
            }
            delay(if (playing) 16L else 120L)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // 1. Hardware Video TextureView supporting mirror/flip/rotate/pinch-zoom & keyframe screenshot
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .pointerInput(controlsLocked, inPipMode) {
                    awaitEachGesture {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (controlsLocked || inPipMode) {
                                if (pressed.isEmpty()) break
                                continue
                            }
                            if (pressed.size >= 2) {
                                val zc = event.calculateZoom()
                                val pc = event.calculatePan()
                                if (zc != 1f || pc != Offset.Zero) {
                                    videoZoom = (videoZoom * zc).coerceIn(0.5f, 3.0f)
                                    if (videoZoom > 1.02f) {
                                        videoPanX = (videoPanX + pc.x).coerceIn(-600f, 600f)
                                        videoPanY = (videoPanY + pc.y).coerceIn(-400f, 400f)
                                    } else {
                                        videoPanX = 0f
                                        videoPanY = 0f
                                    }
                                    pressed.forEach { it.consume() }
                                }
                            }
                            if (pressed.isEmpty()) break
                        }
                    }
                }
                .pointerInput(controlsLocked, inPipMode, gestureMemory) {
                    detectTapGestures(
                        onPress = {
                            try {
                                tryAwaitRelease()
                            } finally {
                                if (isHoldSpeeding) {
                                    isHoldSpeeding = false
                                    player.setPlaybackSpeed(preHoldSpeed)
                                }
                            }
                        },
                        onLongPress = {
                            if (controlsLocked || inPipMode || !isPlaying) return@detectTapGestures
                            preHoldSpeed = speed
                            isHoldSpeeding = true
                            val boost = gestureMemory.longPressSpeed.coerceIn(1.5f, 3.0f)
                            player.setPlaybackSpeed(boost)
                            seekToast = "${String.format(java.util.Locale.US, "%.1fx", boost)} 长按倍速中"
                        },
                        onTap = {
                            if (inPipMode) return@detectTapGestures
                            controlsVisible = !controlsVisible
                            hudInteractionTick++
                        },
                        onDoubleTap = { offset ->
                            if (controlsLocked || inPipMode) return@detectTapGestures
                            val widthPx = size.width.toFloat().coerceAtLeast(1f)
                            val seekSec = gestureMemory.doubleTapSeekSec.coerceIn(5, 30)
                            val seekMs = seekSec * 1000L
                            when {
                                offset.x < widthPx * 0.35f -> {
                                    val target = max(0L, player.currentPosition - seekMs)
                                    player.seekTo(target)
                                    subtitleEngine.onSeek()
                                    positionMs = target
                                    seekToast = "快退 $seekSec 秒"
                                }
                                offset.x > widthPx * 0.65f -> {
                                    val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                                    val target = min(maxDur, player.currentPosition + seekMs)
                                    player.seekTo(target)
                                    subtitleEngine.onSeek()
                                    positionMs = target
                                    seekToast = "快进 $seekSec 秒"
                                }
                                else -> {
                                    if (player.isPlaying) player.pause() else player.play()
                                    controlsVisible = true
                                    hudInteractionTick++
                                }
                            }
                        },
                    )
                }
                .pointerInput(controlsLocked, inPipMode, durationMs, gestureMemory) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            if (controlsLocked || inPipMode || isHoldSpeeding || isVerticalDragging || durationMs <= 0L) return@detectHorizontalDragGestures
                            isDragSeeking = true
                            dragAccumPx = 0f
                            dragStartPosMs = max(0L, player.currentPosition)
                            dragSeekTargetMs = dragStartPosMs
                            lastDragToastSec = dragStartPosMs / 1000L
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            if (!isDragSeeking || durationMs <= 0L) return@detectHorizontalDragGestures
                            change.consume()
                            dragAccumPx += dragAmount
                            val widthPx = size.width.toFloat().coerceAtLeast(1f)
                            val deltaMs = ((dragAccumPx / widthPx) * 90_000f * gestureMemory.swipeSeekSensitivity).toLong()
                            val targetMs = (dragStartPosMs + deltaMs).coerceIn(0L, durationMs)
                            dragSeekTargetMs = targetMs
                            val sec = targetMs / 1000L
                            if (sec != lastDragToastSec) {
                                lastDragToastSec = sec
                                val deltaSec = ((targetMs - dragStartPosMs) / 1000L)
                                val sign = if (deltaSec >= 0L) "+" else ""
                                seekToast = "${formatClockMs(targetMs)}  (${sign}${deltaSec}s)"
                            }
                        },
                        onDragCancel = {
                            isDragSeeking = false
                            lastDragToastSec = -1L
                        },
                        onDragEnd = {
                            if (isDragSeeking) {
                                val target = dragSeekTargetMs
                                isDragSeeking = false
                                lastDragToastSec = -1L
                                player.seekTo(target)
                                subtitleEngine.onSeek()
                                positionMs = target
                                hudInteractionTick++
                            }
                        },
                    )
                }
                .pointerInput(controlsLocked, inPipMode, gestureMemory) {
                    detectVerticalDragGestures(
                        onDragStart = { startOffset ->
                            if (controlsLocked || inPipMode || isHoldSpeeding || isDragSeeking) return@detectVerticalDragGestures
                            val widthPx = size.width.toFloat().coerceAtLeast(1f)
                            val isLeftHalf = startOffset.x < widthPx * 0.5f
                            isVerticalDragging = true
                            verticalAdjustMode = if (isLeftHalf) 1 else 2
                            verticalStartLevel = if (isLeftHalf) onGetBrightnessLevel() else onGetVolumeLevel()
                            verticalAccumPx = 0f
                            lastVerticalPct = (verticalStartLevel * 100f).roundToInt()
                        },
                        onVerticalDrag = { change, dragAmount ->
                            if (!isVerticalDragging || verticalAdjustMode == 0) return@detectVerticalDragGestures
                            change.consume()
                            verticalAccumPx -= dragAmount // upward swipe increases brightness/volume
                            val heightPx = (size.height.toFloat() * 0.7f).coerceAtLeast(120f)
                            val baseDelta = verticalAccumPx / heightPx
                            if (verticalAdjustMode == 1) {
                                val nextLevel = (verticalStartLevel + baseDelta * gestureMemory.brightnessStep).coerceIn(0.05f, 1.0f)
                                onSetBrightnessLevel(nextLevel)
                                val pct = (nextLevel * 100f).roundToInt()
                                if (pct != lastVerticalPct) {
                                    lastVerticalPct = pct
                                    seekToast = "亮度 $pct%"
                                }
                            } else {
                                val nextLevel = (verticalStartLevel + baseDelta * gestureMemory.volumeStep).coerceIn(0f, 1f)
                                onSetVolumeLevel(nextLevel)
                                val pct = (nextLevel * 100f).roundToInt()
                                if (pct != lastVerticalPct) {
                                    lastVerticalPct = pct
                                    seekToast = "音量 $pct%"
                                }
                            }
                        },
                        onDragCancel = {
                            isVerticalDragging = false
                            verticalAdjustMode = 0
                            lastVerticalPct = -1
                        },
                        onDragEnd = {
                            isVerticalDragging = false
                            verticalAdjustMode = 0
                            lastVerticalPct = -1
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            val containerW = maxWidth
            val containerH = maxHeight
            val containerRatio = if (containerH.value > 0f) containerW.value / containerH.value else 16f / 9f
            val targetRatio = when (aspectMode) {
                "16:9" -> 16f / 9f
                "4:3" -> 4f / 3f
                else -> videoAspectRatio.coerceIn(0.3f, 4.0f)
            }
            val (surfaceW, surfaceH) = if (aspectMode == "fill") {
                if (containerRatio > targetRatio) {
                    containerW to (containerW / targetRatio)
                } else {
                    (containerH * targetRatio) to containerH
                }
            } else {
                if (containerRatio > targetRatio) {
                    (containerH * targetRatio) to containerH
                } else {
                    containerW to (containerW / targetRatio)
                }
            }

            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        keepScreenOn = true
                        tag = player
                        textureViewRef = this
                        player.setVideoTextureView(this)
                    }
                },
                update = { tv ->
                    textureViewRef = tv
                    if (tv.tag != player) {
                        tv.tag = player
                        player.setVideoTextureView(tv)
                    }
                },
                modifier = Modifier
                    .width(surfaceW)
                    .height(surfaceH)
                    .graphicsLayer {
                        scaleX = videoZoom * (if (videoMirrorH) -1f else 1f)
                        scaleY = videoZoom * (if (videoFlipV) -1f else 1f)
                        rotationZ = videoRotateDeg.toFloat()
                        translationX = videoPanX
                        translationY = videoPanY
                    },
            )
        }

        // 2. Cinema skeleton (initial parse/first-frame) & luminous frosted indicator (mid-playback rebuffer)
        if ((isBuffering || !hasFirstFrame) && playbackError.isEmpty()) {
            CinemaLoadingOverlay(
                isInitialParse = !hasFirstFrame,
                label = if (durationMs > 0L) "正在加载首帧画面" else "正在解析视频流",
                compact = inPipMode,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (playbackError.isNotEmpty() && !inPipMode) {
            Surface(
                color = StreamForgeColors.SubtitleScrim,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "原生播放器加载失败",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = playbackError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onClose) {
                            Text("返回")
                        }
                        OutlinedButton(
                            onClick = {
                                if (onCopyStreamUrl()) {
                                    seekToast = "已复制流地址"
                                }
                            },
                        ) {
                            Text("复制地址")
                        }
                        Button(
                            onClick = {
                                playbackError = ""
                                isBuffering = true
                                player.prepare()
                                player.play()
                            },
                        ) {
                            Text("重试")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            playbackError = ""
                            isBuffering = true
                            seekToast = "正在去防盗链重试..."
                            onReloadStreamWithoutReferer()
                        },
                    ) {
                        Text("去防盗链重试")
                    }
                }
            }
        }

        // 3. Double-tap / swipe seek feedback toast
        AnimatedVisibility(
            visible = seekToast.isNotBlank() && !inPipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = 72.dp),
        ) {
            Surface(
                color = StreamForgeColors.SubtitleScrim,
                shape = RoundedCornerShape(20.dp),
            ) {
                Text(
                    text = seekToast,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        // 3b. Long-press 2.0x speed hold indicator
        AnimatedVisibility(
            visible = isHoldSpeeding && !inPipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 18.dp),
        ) {
            Surface(
                color = StreamForgeColors.SubtitleScrim,
                shape = RoundedCornerShape(20.dp),
            ) {
                Text(
                    text = "2.0× 倍速播放中 · 松手恢复",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }

        // 3.5 Active Highlight Preview Reel Banner
        if (reelPlaying && !inPipMode && previewReel != null) {
            val segs = previewReel!!.segments
            val activeSeg = segs.getOrNull(reelSegmentIndex)
            if (activeSeg != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xCC0F172A),
                    border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(top = 56.dp, start = 14.dp, end = 14.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "精华连播 ${activeSeg.index}/${segs.size} · ${activeSeg.tag} (${activeSeg.startLabel})",
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (reelMuted) "静音" else "有声",
                            color = Color(0xFF93C5FD),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable {
                                reelMuted = !reelMuted
                                player.volume = if (reelMuted) 0f else reelSavedVolume
                            },
                        )
                        Text(
                            text = "退出",
                            color = Color(0xFFFCA5A5),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable {
                                reelPlaying = false
                                player.volume = reelSavedVolume
                            },
                        )
                    }
                }
            }
        }

        // 4. 60fps Native Jetpack Compose KTV Bilingual Subtitle Overlay
        val sub = activeSubtitle
        val targetBottomOffset = when {
            inPipMode -> 8.dp
            controlsVisible && !controlsLocked -> (subtitleStyle.bottomMarginDp + 96).coerceAtMost(210).dp
            else -> subtitleStyle.bottomMarginDp.dp
        }
        val bottomOffset by animateDpAsState(targetValue = targetBottomOffset, label = "subBottomOffset")
        if (subtitleEnabled && sub != null && sub.hasCue && (sub.ja.isNotBlank() || sub.zh.isNotBlank())) {
            NativeKtvSubtitleOverlay(
                frame = sub,
                mode = subtitleMode,
                fontSize = subtitleFontSize,
                customFontSizeSp = subtitleStyle.fontSizeSp,
                bgOpacity = subtitleStyle.bgOpacity,
                karaokeEnabled = karaokeEnabled,
                compact = inPipMode,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = if (inPipMode) 8.dp else 20.dp, vertical = bottomOffset),
            )
        }

        // 4b. YouTube-style Network Latency & CDN Node Health Monitor HUD
        if (!inPipMode && showNetworkStats) {
            NativePlayerNetworkStatsHud(
                open = true,
                onClose = { showNetworkStats = false },
                exoPlayer = player,
                streamUrl = streamUrl,
                referer = streamHeaders["Referer"] ?: streamHeaders["referer"] ?: pageUrl,
                useProxy = useProxy,
                isHls = isHlsStream || NativeStore.isHlsStreamUrl(streamUrl),
                usingLocalProxy = streamUrl.contains("127.0.0.1"),
                playbackError = playbackError,
                onHealthChanged = { netHealthLevel = it },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 14.dp, top = 54.dp, end = 14.dp),
            )
        }

        // 5. Locked-screen minimal unlock pill
        if (!inPipMode && controlsLocked && controlsVisible) {
            FilledTonalButton(
                onClick = {
                    controlsLocked = false
                    hudInteractionTick++
                },
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 18.dp),
            ) {
                Text("已锁定 · 点击解锁")
            }
        }

        // 6. Cinema Transport Top & Bottom HUD
        AnimatedVisibility(
            visible = controlsVisible && !controlsLocked && !inPipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top gradient bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xD9020617), Color.Transparent),
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = onClose) {
                        Text("← 返回", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (subtitleEnabled) {
                            val telemetryLine = formatSyncTelemetryText(
                                leadMs = liveLeadMs,
                                syncOffsetMs = syncOffsetMs,
                                measuredAsrMs = liveMeasuredAsrMs,
                                measuredRtf = liveMeasuredRtf,
                            )
                            val subMeta = buildString {
                                append(engineLabel.ifBlank { "实时字幕" })
                                if (engineStatus.isNotBlank()) {
                                    append(" · ")
                                    append(engineStatus)
                                }
                            }
                            Text(
                                text = subMeta,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = telemetryLine,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFFCBD5E1),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    val netIconTint = if (!showNetworkStats) {
                        Color(0xFFE2E8F0)
                    } else {
                        when (netHealthLevel) {
                            NativeNetworkHealthLevel.EXCELLENT -> Color(0xFF34D399)
                            NativeNetworkHealthLevel.GOOD -> Color(0xFF38BDF8)
                            NativeNetworkHealthLevel.DEGRADED -> Color(0xFFFBBF24)
                            NativeNetworkHealthLevel.POOR -> Color(0xFFFB7185)
                            NativeNetworkHealthLevel.PROBING -> Color(0xFF22D3EE)
                        }
                    }
                    Surface(
                        color = if (showNetworkStats) netIconTint.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.12f),
                        border = BorderStroke(
                            1.dp,
                            if (showNetworkStats) netIconTint.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.18f),
                        ),
                        shape = CircleShape,
                        modifier = Modifier
                            .size(32.dp)
                            .clickable {
                                showNetworkStats = !showNetworkStats
                                hudInteractionTick++
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = StreamForgeIcons.Activity,
                                contentDescription = "网络延迟与 CDN 节点详情",
                                tint = netIconTint,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        TextButton(onClick = onEnterPip) {
                            Text("画中画", color = Color(0xFFE2E8F0))
                        }
                    }
                    TextButton(
                        onClick = {
                            onToggleOrientation()
                            seekToast = when (orientationLockMode) {
                                "auto" -> "已锁定横屏"
                                "landscape" -> "已锁定竖屏"
                                else -> "已恢复自动旋转"
                            }
                        },
                    ) {
                        val orientLabel = when (orientationLockMode) {
                            "landscape" -> "横屏"
                            "portrait" -> "竖屏"
                            else -> "自动"
                        }
                        Text(orientLabel, color = Color(0xFFE2E8F0))
                    }
                    TextButton(
                        onClick = {
                            controlsLocked = true
                            controlsVisible = false
                        },
                    ) {
                        Text("锁屏", color = Color(0xFFE2E8F0))
                    }
                }

                // Bottom gradient transport bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color(0xE6020617)),
                            )
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val sliderDuration = max(1L, durationMs)
                    val displayPos = if (isScrubbing) scrubValueMs else positionMs
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = formatClockMs(displayPos),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White,
                        )
                        Slider(
                            value = displayPos.coerceIn(0L, sliderDuration).toFloat(),
                            onValueChange = { v ->
                                isScrubbing = true
                                scrubValueMs = v.toLong()
                                hudInteractionTick++
                            },
                            onValueChangeFinished = {
                                val target = scrubValueMs.coerceIn(0L, sliderDuration)
                                player.seekTo(target)
                                subtitleEngine.onSeek()
                                positionMs = target
                                isScrubbing = false
                                hudInteractionTick++
                            },
                            valueRange = 0f..sliderDuration.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (durationMs > 0L) formatClockMs(durationMs) else "--:--",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFCBD5E1),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = {
                                if (player.isPlaying) player.pause() else player.play()
                                hudInteractionTick++
                            },
                        ) {
                            Text(if (isPlaying) "暂停" else "播放", fontWeight = FontWeight.SemiBold)
                        }
                        if (episodeCount > 1) {
                            OutlinedButton(
                                onClick = {
                                    onPrevEpisode()
                                    positionMs = 0L
                                    durationMs = 0L
                                    playbackError = ""
                                    isBuffering = true
                                    hudInteractionTick++
                                },
                                enabled = hasPrevEpisode,
                            ) {
                                Text("上一集", color = if (hasPrevEpisode) Color.White else Color(0xFF64748B))
                            }
                            if (episodeNames.size > 1) {
                                OutlinedButton(
                                    onClick = {
                                        showEpisodeSheet = true
                                        hudInteractionTick++
                                    },
                                ) {
                                    val pickerLabel = if (episodeIndex >= 0) "选集 (${episodeIndex + 1}/$episodeCount)" else "选集 ($episodeCount)"
                                    Text(pickerLabel, color = Color.White)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    onNextEpisode()
                                    positionMs = 0L
                                    durationMs = 0L
                                    playbackError = ""
                                    isBuffering = true
                                    hudInteractionTick++
                                },
                                enabled = hasNextEpisode,
                            ) {
                                Text("下一集", color = if (hasNextEpisode) Color.White else Color(0xFF64748B))
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    showEpisodeSheet = true
                                    hudInteractionTick++
                                },
                            ) {
                                val crawledCount = discoveredCatalog?.totalEpisodes ?: 0
                                Text(
                                    text = if (crawledCount > 1) "选集 ($crawledCount)" else "选集/爬取",
                                    color = if (crawledCount > 1) StreamForgeColors.ReadyGreen else Color.White,
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                val target = max(0L, player.currentPosition - 10_000L)
                                player.seekTo(target)
                                subtitleEngine.onSeek()
                                positionMs = target
                                hudInteractionTick++
                            },
                        ) {
                            Text("-10s", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                                val target = min(maxDur, player.currentPosition + 10_000L)
                                player.seekTo(target)
                                subtitleEngine.onSeek()
                                positionMs = target
                                hudInteractionTick++
                            },
                        ) {
                            Text("+10s", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                                val target = min(maxDur, player.currentPosition + introSkipSec * 1000L)
                                player.seekTo(target)
                                subtitleEngine.onSeek()
                                positionMs = target
                                seekToast = "跳过片头 +${introSkipSec}秒"
                                hudInteractionTick++
                            },
                        ) {
                            Text("跳过 ${introSkipSec}s", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
                                val idx = speeds.indexOfFirst { kotlin.math.abs(it - speed) < 0.05f }
                                val next = speeds[(idx + 1) % speeds.size]
                                speed = next
                                player.setPlaybackSpeed(next)
                                onPlaybackSpeedChange(next)
                                hudInteractionTick++
                            },
                        ) {
                            Text("${speed}×", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                val next = when (aspectMode) {
                                    "fit" -> "fill"
                                    "fill" -> "16:9"
                                    "16:9" -> "4:3"
                                    else -> "fit"
                                }
                                aspectMode = next
                                onAspectModeChange(next)
                                val label = when (next) {
                                    "fill" -> "撑满"
                                    "16:9" -> "16:9"
                                    "4:3" -> "4:3"
                                    else -> "适配"
                                }
                                seekToast = "画面：$label"
                                hudInteractionTick++
                            },
                        ) {
                            val aspectLabel = when (aspectMode) {
                                "fill" -> "撑满"
                                "16:9" -> "16:9"
                                "4:3" -> "4:3"
                                else -> "适配"
                            }
                            Text(aspectLabel, color = Color.White)
                        }
                        FilledTonalButton(
                            onClick = {
                                onToggleSubtitle(!subtitleEnabled)
                                hudInteractionTick++
                            },
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (subtitleEnabled) {
                                                StreamForgeColors.ReadyGreen
                                            } else {
                                                StreamForgeColors.MutedSlate
                                            }
                                        ),
                                )
                                Text(if (subtitleEnabled) "字幕开" else "字幕关")
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                showSubtitleSheet = true
                                hudInteractionTick++
                            },
                        ) {
                            Text("字幕与语音", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                showSubtitleHistorySheet = true
                                hudInteractionTick++
                            },
                        ) {
                            Text(
                                text = if (subtitleHistory.isNotEmpty()) "字幕记录(${subtitleHistory.size})" else "字幕记录",
                                color = if (subtitleHistory.isNotEmpty()) StreamForgeColors.ReadyGreen else Color.White,
                            )
                        }
                        if (durationMs > 30_000L) {
                            OutlinedButton(
                                onClick = {
                                    showVideoSlicesSheet = true
                                    hudInteractionTick++
                                },
                            ) {
                                Text("分片预览", color = Color.White)
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                showSleepSheet = true
                                hudInteractionTick++
                            },
                        ) {
                            val sleepLabel = when {
                                sleepTimerActive && sleepRemainingSec > 0 -> {
                                    val mins = sleepRemainingSec / 60
                                    val secs = sleepRemainingSec % 60
                                    "定时 ${mins}:${secs.toString().padStart(2, '0')}"
                                }
                                sleepAfterEpisode -> "播完停"
                                else -> "定时"
                            }
                            Text(
                                text = sleepLabel,
                                color = if (sleepTimerActive || sleepAfterEpisode) StreamForgeColors.ReadyGreen else Color.White,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                captureKeyframeScreenshot()
                                hudInteractionTick++
                            },
                        ) {
                            Text("截图", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                showAudioVideoBookmarkSheet = true
                                hudInteractionTick++
                            },
                        ) {
                            val activeBoostOrEq = boostPercent > 100 || eqPreset != "default" || videoMirrorH || videoFlipV || videoRotateDeg != 0 || videoZoom > 1.02f
                            Text(
                                text = "音画/书签",
                                color = if (activeBoostOrEq) StreamForgeColors.ReadyGreen else Color.White,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                showSpecsDiagSheet = true
                                hudInteractionTick++
                            },
                        ) {
                            Text("画质/诊断", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                showHistorySheet = true
                                hudInteractionTick++
                            },
                        ) {
                            Text("历史", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                showExternalPlayerSheet = true
                                hudInteractionTick++
                            },
                        ) {
                            Text("外部", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                showInfoSheet = true
                                hudInteractionTick++
                            },
                        ) {
                            val loopActive = loopStartMs >= 0L && loopEndMs > loopStartMs
                            Text(
                                text = if (loopActive) "信息 · AB" else "信息",
                                color = if (loopActive) StreamForgeColors.ReadyGreen else Color.White,
                            )
                        }
                    }
                }
            }
        }

        // 7. In-Player Material 3 ModalBottomSheet for Instant Subtitle & ASR Tuning
        if (showSubtitleSheet && !inPipMode) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showSubtitleSheet = false },
                sheetState = sheetState,
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "实时双语字幕与离线语音",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "${asrLanguage.uppercase()} · ${if (vadMode == LiveSubtitleEngine.VAD_MODE_ANIME_BGM) "抗BGM" else if (vadMode == LiveSubtitleEngine.VAD_MODE_SENSITIVE) "敏感" else "标准"} · $syncStrategy · ${precision.uppercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Switch(
                            checked = subtitleEnabled,
                            onCheckedChange = onToggleSubtitle,
                        )
                    }

                    if (engineLabel.isNotBlank() || engineStatus.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (subtitleEnabled) StreamForgeColors.ReadyGreen else StreamForgeColors.MutedSlate
                                        ),
                                )
                                Text(
                                    text = buildString {
                                        if (engineLabel.isNotBlank()) append(engineLabel)
                                        if (engineStatus.isNotBlank()) {
                                            if (isNotEmpty()) append(" · ")
                                            append(engineStatus)
                                        }
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    // Live ASR sync telemetry strip (parity with Web telemetryStripIsland.ts)
                    val sheetTelemetryLine = formatSyncTelemetryText(
                        leadMs = liveLeadMs,
                        syncOffsetMs = syncOffsetMs,
                        measuredAsrMs = liveMeasuredAsrMs,
                        measuredRtf = liveMeasuredRtf,
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "同步遥测",
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                            Text(
                                text = sheetTelemetryLine,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("bilingual" to "双语", "zh" to "仅中文", "ja" to "仅原文").forEach { (id, label) ->
                            FilterChip(
                                selected = subtitleMode == id,
                                onClick = { onSubtitleModeChange(id) },
                                label = { Text(label, maxLines = 1) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        listOf("sm" to ("小字" to 13.5f), "md" to ("中字" to 16f), "lg" to ("大字" to 20f)).forEach { (id, pair) ->
                            FilterChip(
                                selected = subtitleFontSize == id,
                                onClick = {
                                    onSubtitleFontSizeChange(id)
                                    val nextStyle = subtitleStyle.copy(fontSizeSp = pair.second)
                                    subtitleStyle = nextStyle
                                    NativeKeystoreAndBrainEngine.saveSubtitleStylePrefs(context, nextStyle)
                                },
                                label = { Text(pair.first, maxLines = 1) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        FilterChip(
                            selected = karaokeEnabled,
                            onClick = { onKaraokeChange(!karaokeEnabled) },
                            label = { Text("KTV", maxLines = 1) },
                        )
                    }

                    // Advanced Subtitle Style Controls (Item 11: Font Size, Vertical Margin, Bg Opacity)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("字号大小", style = MaterialTheme.typography.bodySmall)
                        Text("${subtitleStyle.fontSizeSp.roundToInt()} sp", style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                    }
                    Slider(
                        value = subtitleStyle.fontSizeSp,
                        onValueChange = { v ->
                            val nextStyle = subtitleStyle.copy(fontSizeSp = v.coerceIn(12f, 28f))
                            subtitleStyle = nextStyle
                            NativeKeystoreAndBrainEngine.saveSubtitleStylePrefs(context, nextStyle)
                        },
                        valueRange = 12f..28f,
                        steps = 15,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("字幕垂直位置（距底部）", style = MaterialTheme.typography.bodySmall)
                        Text("${subtitleStyle.bottomMarginDp} dp", style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                    }
                    Slider(
                        value = subtitleStyle.bottomMarginDp.toFloat(),
                        onValueChange = { v ->
                            val nextStyle = subtitleStyle.copy(bottomMarginDp = v.roundToInt().coerceIn(4, 140))
                            subtitleStyle = nextStyle
                            NativeKeystoreAndBrainEngine.saveSubtitleStylePrefs(context, nextStyle)
                        },
                        valueRange = 4f..140f,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("字幕背景不透明度", style = MaterialTheme.typography.bodySmall)
                        Text("${(subtitleStyle.bgOpacity * 100f).roundToInt()}%", style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                    }
                    Slider(
                        value = subtitleStyle.bgOpacity,
                        onValueChange = { v ->
                            val nextStyle = subtitleStyle.copy(bgOpacity = v.coerceIn(0f, 0.95f))
                            subtitleStyle = nextStyle
                            NativeKeystoreAndBrainEngine.saveSubtitleStylePrefs(context, nextStyle)
                        },
                        valueRange = 0f..0.95f,
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "语种",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        listOf("ja" to "JA", "auto" to "AUTO", "zh" to "ZH", "en" to "EN").forEach { (id, label) ->
                            FilterChip(
                                selected = asrLanguage.equals(id, ignoreCase = true),
                                onClick = { onLanguageChange(id) },
                                label = { Text(label, maxLines = 1) },
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "VAD",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        listOf(
                            LiveSubtitleEngine.VAD_MODE_STANDARD to "标准",
                            LiveSubtitleEngine.VAD_MODE_ANIME_BGM to "抗BGM",
                            LiveSubtitleEngine.VAD_MODE_SENSITIVE to "敏感",
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = vadMode == id,
                                onClick = { onVadModeChange(id) },
                                label = { Text(label, maxLines = 1) },
                            )
                        }
                    }

                    Text(
                        text = "离线识别引擎",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE to "原版 SV",
                            LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE_ANIME_JA to "Anime-JA",
                            LiveSubtitleEngine.LOCAL_MODEL_STREAMING_SENSEVOICE to "流式版",
                            LiveSubtitleEngine.LOCAL_MODEL_OPENASR to "OpenASR (${openAsrQuant.uppercase()})",
                            LiveSubtitleEngine.LOCAL_MODEL_TINYASR to "TinyASR",
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = localModel == id,
                                onClick = { onModelChange(id) },
                                label = { Text(label, maxLines = 1) },
                            )
                        }
                    }

                    // Lip-Sync Time Offset (-3.0s .. +3.0s) + Quick Fine-Tuning
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "唇音同步偏移 (-3.0s ～ +3.0s)",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = formatPlayerOffsetLabel(syncOffsetMs),
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    Slider(
                        value = syncOffsetMs.toFloat(),
                        onValueChange = { raw ->
                            onSyncOffsetChange(((raw / 100f).roundToInt() * 100).coerceIn(-3000, 3000))
                        },
                        valueRange = -3000f..3000f,
                        steps = 59,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(
                            onClick = { onSyncOffsetChange((syncOffsetMs - 500).coerceIn(-3000, 3000)) },
                            modifier = Modifier.weight(1f),
                        ) { Text("-0.5s", fontSize = 11.5.sp) }
                        OutlinedButton(
                            onClick = { onSyncOffsetChange(0) },
                            modifier = Modifier.weight(1f),
                        ) { Text("归零 0.0s", fontSize = 11.5.sp) }
                        OutlinedButton(
                            onClick = { onSyncOffsetChange((syncOffsetMs + 500).coerceIn(-3000, 3000)) },
                            modifier = Modifier.weight(1f),
                        ) { Text("+0.5s", fontSize = 11.5.sp) }
                    }

                    // Cloud Translation Fallback Configuration (Item 11)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        text = "云端翻译回退通道（识别日文后自动转中文）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            LiveSubtitleEngine.TRANSLATE_MODE_AUTO to "双通道免费",
                            LiveSubtitleEngine.TRANSLATE_MODE_MYMEMORY to "MyMemory",
                            LiveSubtitleEngine.TRANSLATE_MODE_CUSTOM to "自定义接口",
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = subtitleStyle.translateProviderMode == id,
                                onClick = {
                                    val nextStyle = subtitleStyle.copy(translateProviderMode = id)
                                    subtitleStyle = nextStyle
                                    NativeKeystoreAndBrainEngine.saveSubtitleStylePrefs(context, nextStyle)
                                },
                                label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    if (subtitleStyle.translateProviderMode == LiveSubtitleEngine.TRANSLATE_MODE_CUSTOM) {
                        OutlinedTextField(
                            value = subtitleStyle.customTranslateEndpoint,
                            onValueChange = { v ->
                                val nextStyle = subtitleStyle.copy(customTranslateEndpoint = v)
                                subtitleStyle = nextStyle
                                NativeKeystoreAndBrainEngine.saveSubtitleStylePrefs(context, nextStyle)
                            },
                            label = { Text("自定义翻译 API 地址（LibreTranslate 等）", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = subtitleStyle.customTranslateApiKey,
                            onValueChange = { v ->
                                val nextStyle = subtitleStyle.copy(customTranslateApiKey = v)
                                subtitleStyle = nextStyle
                                NativeKeystoreAndBrainEngine.saveSubtitleStylePrefs(context, nextStyle)
                            },
                            label = { Text("可选 API Key（Bearer / api_key）", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    var translateTestStatus by remember { mutableStateOf("") }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = {
                                translateTestStatus = "测译中..."
                                playerScope.launch {
                                    val out = withContext(Dispatchers.IO) {
                                        LiveSubtitleEngine.testCloudTranslation("おはようございます")
                                    }
                                    translateTestStatus = if (out.isNotBlank()) "✓ 测译成功：$out" else "× 翻译失败，请检查代理或接口"
                                }
                            },
                        ) {
                            Text("在线测译", fontSize = 11.5.sp)
                        }
                        if (translateTestStatus.isNotBlank()) {
                            Text(
                                text = translateTestStatus,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 2,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                showSubtitleSheet = false
                                onOpenFullAsrCenter()
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("完整模型与语种管理", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = { showSubtitleSheet = false },
                            modifier = Modifier.weight(0.75f),
                        ) {
                            Text("完成")
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
        }

        // 7B. Subtitle History Transcript & SRT Export ModalBottomSheet (Phase 32)
        if (showSubtitleHistorySheet && !inPipMode) {
            val histSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showSubtitleHistorySheet = false },
                sheetState = histSheetState,
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "实时字幕记录与 SRT 导出（${subtitleHistory.size} 条）",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (subtitleHistory.isNotEmpty()) {
                            TextButton(onClick = { subtitleHistory = emptyList() }) {
                                Text("清空")
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            enabled = subtitleHistory.isNotEmpty(),
                            onClick = {
                                val srt = buildSrtTranscript(subtitleHistory)
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("SRT字幕", srt))
                                Toast.makeText(context, "已复制 ${subtitleHistory.size} 条 SRT 字幕", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("复制 SRT")
                        }
                        Button(
                            enabled = subtitleHistory.isNotEmpty(),
                            onClick = {
                                try {
                                    val srt = buildSrtTranscript(subtitleHistory)
                                    val file = NativeStore.saveSrtTranscriptToFile(context, title, srt)
                                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        putExtra(Intent.EXTRA_SUBJECT, "$title.srt")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(share, "导出并分享 SRT 字幕"))
                                } catch (t: Throwable) {
                                    Toast.makeText(context, "导出失败：${t.message ?: t.javaClass.simpleName}", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("导出 .srt")
                        }
                        OutlinedButton(
                            enabled = subtitleHistory.isNotEmpty(),
                            onClick = {
                                try {
                                    val vtt = buildVttTranscript(subtitleHistory)
                                    val file = NativeStore.saveSubtitleTranscriptToFile(context, title, vtt, "vtt")
                                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/vtt"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        putExtra(Intent.EXTRA_SUBJECT, "$title.vtt")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(share, "导出并分享 WebVTT 字幕"))
                                } catch (t: Throwable) {
                                    Toast.makeText(context, "导出失败：${t.message ?: t.javaClass.simpleName}", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("导出 .vtt")
                        }
                    }
                    if (subtitleHistory.isEmpty()) {
                        Text(
                            text = "开启实时字幕并播放后，识别到的双语台词会自动记录在这里，支持点击时间点回跳与导出标准 SRT。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            itemsIndexed(subtitleHistory.asReversed()) { _, entry ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            player.seekTo(entry.startMs)
                                            subtitleEngine.onSeek()
                                            positionMs = entry.startMs
                                            seekToast = "已跳转到 ${formatClockMs(entry.startMs)}"
                                            showSubtitleHistorySheet = false
                                        },
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            text = "${formatClockMs(entry.startMs)} → ${formatClockMs(entry.endMs)}",
                                            fontSize = 10.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        if (entry.translated.isNotBlank()) {
                                            Text(
                                                text = entry.translated,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                        if (entry.original.isNotBlank()) {
                                            Text(
                                                text = entry.original,
                                                fontSize = 11.5.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }

        // 7C. Full-Parity Video Frame Slices + Original Lightbox + Smart Highlight Preview Reel (Item 6)
        if (showVideoSlicesSheet && !inPipMode && durationMs > 4_000L) {
            NativeVideoSlicesAndReelSheet(
                videoTitle = title,
                streamUrl = streamUrl,
                requestHeaders = streamHeaders,
                durationMs = durationMs,
                positionMs = positionMs,
                slices = videoSlices,
                onAppendSlice = { item -> videoSlices = videoSlices + item },
                onClearSlices = { videoSlices = emptyList() },
                previewReel = previewReel,
                onPreviewReelChange = { previewReel = it },
                reelPlaying = reelPlaying,
                reelMuted = reelMuted,
                reelSegmentIndex = reelSegmentIndex,
                onStartReelPlayback = { startIdx ->
                    if (!reelPlaying) {
                        reelSavedVolume = player.volume.takeIf { it > 0.05f } ?: 1f
                    }
                    reelSegmentIndex = startIdx
                    reelPlaying = true
                },
                onToggleReelPause = {
                    reelPlaying = !reelPlaying
                    if (!reelPlaying) {
                        player.pause()
                        player.volume = reelSavedVolume
                    }
                },
                onToggleReelMute = {
                    reelMuted = !reelMuted
                    if (reelPlaying) {
                        player.volume = if (reelMuted) 0f else reelSavedVolume
                    }
                },
                onStopReel = {
                    reelPlaying = false
                    player.volume = reelSavedVolume
                },
                onSeekToMs = { tsMs, toastMsg ->
                    player.seekTo(tsMs)
                    subtitleEngine.onSeek()
                    positionMs = tsMs
                    seekToast = toastMsg
                },
                onToggleOrientation = onToggleOrientation,
                onDismiss = { showVideoSlicesSheet = false },
            )
        }

        // 8. In-Player Full-Parity Series Episode Crawler & Multi-Line Paginated Drawer (Item 1)
        if (showEpisodeSheet && !inPipMode) {
            val activeRef = streamHeaders["Referer"] ?: streamHeaders["referer"] ?: ""
            val activeUa = streamHeaders["User-Agent"] ?: streamHeaders["user-agent"] ?: ""
            val activeCookie = streamHeaders["Cookie"] ?: streamHeaders["cookie"] ?: ""
            val cachedUrlSet = remember(episodeUrls) { episodeUrls.toSet() }
            NativeSeriesEpisodeSheet(
                initialCatalog = discoveredCatalog,
                pageUrl = pageUrl.ifBlank { activeRef },
                activeEpisodeUrl = streamUrl,
                streamHeaders = streamHeaders,
                useProxy = useProxy,
                cachedUrls = cachedUrlSet,
                onSelectEpisode = { ep, sourceLabel ->
                    val matchedIdx = episodeUrls.indexOfFirst {
                        NativeSeriesCatalogEngine.normalizeComparableEpisodeUrl(it) ==
                            NativeSeriesCatalogEngine.normalizeComparableEpisodeUrl(ep.url)
                    }
                    if (matchedIdx >= 0) {
                        onSelectEpisode(matchedIdx)
                        positionMs = 0L
                        durationMs = 0L
                        playbackError = ""
                        isBuffering = true
                        seekToast = "切换至：${ep.label}"
                        showEpisodeSheet = false
                        hudInteractionTick++
                    } else {
                        val lowerUrl = ep.url.lowercase()
                        val looksDirect = lowerUrl.contains(".m3u8") ||
                            lowerUrl.contains(".mp4") ||
                            lowerUrl.contains(".mkv") ||
                            lowerUrl.contains(".webm") ||
                            lowerUrl.contains(".flv") ||
                            lowerUrl.contains(".mpd") ||
                            lowerUrl.contains(".ts")
                        val baseTitle = title.substringBefore(" · ").ifBlank { title }
                        val nextTitle = "$baseTitle · ${ep.label}"
                        if (looksDirect) {
                            onSwitchDirectStream(
                                ep.url,
                                nextTitle,
                                pageUrl,
                                lowerUrl.contains(".m3u8"),
                                activeRef,
                                activeUa,
                                activeCookie,
                                0L,
                            )
                            positionMs = 0L
                            durationMs = 0L
                            playbackError = ""
                            isBuffering = true
                            seekToast = "切换至：${ep.label}（$sourceLabel）"
                            showEpisodeSheet = false
                            hudInteractionTick++
                        } else {
                            // Crawled episode webpage URL -> run silent sniff + 7-stage decrypt right inside player
                            playerScope.launch {
                                seekToast = "正在极速解析 ${ep.label}..."
                                val report = withContext(Dispatchers.IO) {
                                    NativeSilentSniffAndAdblockEngine.runNativeSilentSniffPipeline(
                                        context = context,
                                        targetUrl = ep.url,
                                        title = nextTitle,
                                        useProxy = useProxy,
                                    )
                                }
                                val best = report.bestRoute
                                if (best != null && best.streamUrl.isNotBlank()) {
                                    onSwitchDirectStream(
                                        best.streamUrl,
                                        nextTitle,
                                        ep.url,
                                        best.streamType.equals("hls", ignoreCase = true) ||
                                            best.streamUrl.contains(".m3u8", ignoreCase = true),
                                        best.referer.ifBlank { ep.url },
                                        best.userAgent.ifBlank { activeUa },
                                        best.cookie.ifBlank { activeCookie },
                                        0L,
                                    )
                                    positionMs = 0L
                                    durationMs = 0L
                                    playbackError = ""
                                    isBuffering = true
                                    seekToast = "已解析并切至 ${ep.label}（${best.serverLabel}）"
                                    showEpisodeSheet = false
                                    hudInteractionTick++
                                } else {
                                    seekToast = if (report.challengeDetected) {
                                        "${ep.label} 触发人机验证，请通过内置浏览器打开"
                                    } else {
                                        "${ep.label} 未解析到直链，可尝试切换线路"
                                    }
                                    showEpisodeSheet = false
                                }
                            }
                        }
                    }
                },
                onCatalogDiscovered = { cat ->
                    discoveredCatalog = cat
                },
                onDismiss = { showEpisodeSheet = false },
            )
        }

        // 9. In-Player Material 3 Sleep Timer ModalBottomSheet
        if (showSleepSheet && !inPipMode) {
            val sleepSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showSleepSheet = false },
                sheetState = sleepSheetState,
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "定时暂停",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = when {
                                    sleepTimerActive && sleepRemainingSec > 0 -> {
                                        val mins = sleepRemainingSec / 60
                                        val secs = sleepRemainingSec % 60
                                        "倒计时中：剩余 ${mins} 分 ${secs.toString().padStart(2, '0')} 秒"
                                    }
                                    sleepAfterEpisode -> "当前已设为本集播完后自动暂停"
                                    else -> "到达设定时间后将自动暂停播放"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { showSleepSheet = false }) {
                            Text("关闭")
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = !sleepTimerActive && !sleepAfterEpisode,
                            onClick = {
                                sleepTimerActive = false
                                sleepRemainingSec = 0
                                sleepAfterEpisode = false
                                seekToast = "已取消定时暂停"
                                showSleepSheet = false
                            },
                            label = { Text("关闭") },
                        )
                        listOf(15, 30, 45, 60).forEach { minutes ->
                            val targetSec = minutes * 60
                            val selected = sleepTimerActive && sleepRemainingSec in (targetSec - 59)..targetSec
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    sleepAfterEpisode = false
                                    sleepRemainingSec = targetSec
                                    sleepTimerActive = true
                                    seekToast = "已设定 ${minutes} 分钟后暂停"
                                    showSleepSheet = false
                                },
                                label = { Text("${minutes} 分钟") },
                            )
                        }
                    }
                    FilterChip(
                        selected = sleepAfterEpisode,
                        onClick = {
                            sleepTimerActive = false
                            sleepRemainingSec = 0
                            sleepAfterEpisode = true
                            seekToast = "已设定本集播完后暂停"
                            showSleepSheet = false
                        },
                        label = { Text("本集播完后暂停（不自动连播）") },
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }

        // 10. In-Player Media Tech Info & External/Overlay Actions ModalBottomSheet (zero polling overhead)
        if (showInfoSheet && !inPipMode) {
            val infoSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            val vFmt = player.videoFormat
            val aFmt = player.audioFormat
            val resLabel = if (vFmt != null && vFmt.width > 0 && vFmt.height > 0) {
                "${vFmt.width} × ${vFmt.height}"
            } else {
                "未知"
            }
            val fpsLabel = if (vFmt != null && vFmt.frameRate > 0f && vFmt.frameRate.isFinite()) {
                "${vFmt.frameRate.roundToInt()} fps"
            } else {
                "-"
            }
            val vCodecLabel = listOfNotNull(
                vFmt?.sampleMimeType?.substringAfter('/'),
                vFmt?.codecs?.takeIf { it.isNotBlank() },
            ).joinToString(" · ").ifBlank { "未知" }
            val aCodecLabel = buildString {
                val base = aFmt?.sampleMimeType?.substringAfter('/') ?: "未知"
                append(base)
                if (aFmt != null && aFmt.channelCount > 0) append(" · ${aFmt.channelCount}ch")
                if (aFmt != null && aFmt.sampleRate > 0) append(" · ${aFmt.sampleRate / 1000}kHz")
            }
            val bufAheadSec = max(0L, (player.bufferedPosition - player.currentPosition) / 1000L)
            val streamHost = try {
                Uri.parse(streamUrl).host?.ifBlank { "本地/未知" } ?: "未知"
            } catch (_: Throwable) {
                "未知"
            }
            ModalBottomSheet(
                onDismissRequest = { showInfoSheet = false },
                sheetState = infoSheetState,
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "媒体信息与播放工具",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "${if (isHlsStream) "HLS (m3u8)" else "直连视频"} · $streamHost",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { showInfoSheet = false }) {
                            Text("关闭")
                        }
                    }
                    HorizontalDivider()
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "视频规格：$resLabel · $fpsLabel · $vCodecLabel",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            text = "音频轨道：$aCodecLabel",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            text = "缓冲余量：+${bufAheadSec} 秒 · 倍速 ${speed}× · 画幅 $aspectMode",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    HorizontalDivider()
                    // Playback speed direct preset chips (including 0.5x slow-mo & 1.75x)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "播放倍速：${speed}×",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f).forEach { rate ->
                                FilterChip(
                                    selected = kotlin.math.abs(speed - rate) < 0.05f,
                                    onClick = {
                                        speed = rate
                                        player.setPlaybackSpeed(rate)
                                        onPlaybackSpeedChange(rate)
                                        seekToast = "播放倍速：${rate}×"
                                    },
                                    label = { Text("${rate}×") },
                                )
                            }
                        }
                    }
                    // Quick seek jump chips
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "快捷进度跳转",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                -30 to "-30s",
                                -10 to "-10s",
                                10 to "+10s",
                                30 to "+30s",
                                introSkipSec to "+${introSkipSec}s",
                            ).forEach { (deltaSec, chipLabel) ->
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                                        val target = (player.currentPosition + deltaSec * 1000L).coerceIn(0L, maxDur)
                                        player.seekTo(target)
                                        subtitleEngine.onSeek()
                                        positionMs = target
                                        seekToast = "已跳转 $chipLabel"
                                    },
                                    label = { Text(chipLabel) },
                                )
                            }
                        }
                    }
                    // Intro skip duration selector
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "跳过片头时长：${introSkipSec} 秒",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(30, 60, 85, 90, 120).forEach { sec ->
                                FilterChip(
                                    selected = introSkipSec == sec,
                                    onClick = {
                                        introSkipSec = sec
                                        onIntroSkipSecChange(sec)
                                        seekToast = "片头跳过已设为 ${sec} 秒"
                                    },
                                    label = { Text("${sec}s") },
                                )
                            }
                        }
                    }
                    // A-B Loop repeat control (great for language learning / highlight replay)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val abStatus = when {
                            loopStartMs >= 0L && loopEndMs > loopStartMs ->
                                "A-B 复读中：${formatClockMs(loopStartMs)} ⇄ ${formatClockMs(loopEndMs)}"
                            loopStartMs >= 0L ->
                                "已标记 A 点 (${formatClockMs(loopStartMs)}) · 播放至目标位置后点「设 B 点」"
                            else -> "A-B 片段复读：未开启"
                        }
                        Text(
                            text = abStatus,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    val nowPos = max(0L, player.currentPosition)
                                    when {
                                        loopStartMs < 0L -> {
                                            loopStartMs = nowPos
                                            loopEndMs = -1L
                                            seekToast = "已设 A 点：${formatClockMs(nowPos)}"
                                        }
                                        loopEndMs < 0L -> {
                                            if (nowPos > loopStartMs + 1000L) {
                                                loopEndMs = nowPos
                                                player.seekTo(loopStartMs)
                                                subtitleEngine.onSeek()
                                                seekToast = "开启 A-B 复读"
                                            } else {
                                                seekToast = "B 点需晚于 A 点至少 1 秒"
                                            }
                                        }
                                        else -> {
                                            loopStartMs = -1L
                                            loopEndMs = -1L
                                            seekToast = "已关闭 A-B 复读"
                                        }
                                    }
                                    showInfoSheet = false
                                },
                            ) {
                                Text(
                                    when {
                                        loopStartMs < 0L -> "设 A 点"
                                        loopEndMs < 0L -> "设 B 点"
                                        else -> "取消 A-B"
                                    }
                                )
                            }
                            if (loopStartMs >= 0L) {
                                OutlinedButton(
                                    onClick = {
                                        loopStartMs = -1L
                                        loopEndMs = -1L
                                        seekToast = "已清除 A-B 标记"
                                        showInfoSheet = false
                                    },
                                ) {
                                    Text("清除")
                                }
                            }
                        }
                    }
                    // Lazy-sampled Media3 embedded Audio & Text tracks
                    val currentTracks = player.currentTracks
                    val audioTrackGroups = currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.length > 0 }
                    val textTrackGroups = currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.length > 0 }
                    if (audioTrackGroups.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "内嵌音轨切换",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                var trackNum = 0
                                audioTrackGroups.forEach { grp ->
                                    for (i in 0 until grp.length) {
                                        trackNum++
                                        val fmt = grp.getTrackFormat(i)
                                        val label = buildString {
                                            append(fmt.label?.takeIf { it.isNotBlank() } ?: fmt.language?.takeIf { it.isNotBlank() } ?: "音轨 $trackNum")
                                            if (fmt.channelCount > 0) append(" ${fmt.channelCount}ch")
                                        }
                                        val selected = grp.isTrackSelected(i)
                                        FilterChip(
                                            selected = selected,
                                            onClick = {
                                                try {
                                                    val params = player.trackSelectionParameters.buildUpon()
                                                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                                                        .setOverrideForType(TrackSelectionOverride(grp.mediaTrackGroup, i))
                                                        .build()
                                                    player.trackSelectionParameters = params
                                                    seekToast = "已切换音轨：$label"
                                                } catch (_: Throwable) {
                                                }
                                                showInfoSheet = false
                                            },
                                            label = { Text(label) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (textTrackGroups.isNotEmpty()) {
                        val textDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "内嵌字幕轨",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilterChip(
                                    selected = textDisabled,
                                    onClick = {
                                        try {
                                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                                .build()
                                            seekToast = "已关闭内嵌字幕轨"
                                        } catch (_: Throwable) {
                                        }
                                        showInfoSheet = false
                                    },
                                    label = { Text("关闭") },
                                )
                                var subNum = 0
                                textTrackGroups.forEach { grp ->
                                    for (i in 0 until grp.length) {
                                        subNum++
                                        val fmt = grp.getTrackFormat(i)
                                        val label = fmt.label?.takeIf { it.isNotBlank() }
                                            ?: fmt.language?.takeIf { it.isNotBlank() }
                                            ?: "内嵌字幕 $subNum"
                                        val selected = !textDisabled && grp.isTrackSelected(i)
                                        FilterChip(
                                            selected = selected,
                                            onClick = {
                                                try {
                                                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                                        .setOverrideForType(TrackSelectionOverride(grp.mediaTrackGroup, i))
                                                        .build()
                                                    seekToast = "已切换内嵌字幕：$label"
                                                } catch (_: Throwable) {
                                                }
                                                showInfoSheet = false
                                            },
                                            label = { Text(label) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = {
                                seekToast = if (onCopyStreamUrl()) "已复制流地址" else "复制失败"
                                showInfoSheet = false
                            },
                        ) {
                            Text("复制流地址")
                        }
                        OutlinedButton(
                            onClick = {
                                playbackError = ""
                                isBuffering = true
                                seekToast = "正在重连刷新流..."
                                showInfoSheet = false
                                onReloadStream()
                            },
                        ) {
                            Text("重连刷新")
                        }
                        OutlinedButton(
                            onClick = {
                                showInfoSheet = false
                                showExternalPlayerSheet = true
                            },
                        ) {
                            Text("外部播放器")
                        }
                        OutlinedButton(
                            onClick = {
                                showInfoSheet = false
                                if (!onLaunchFloatingOverlay()) {
                                    seekToast = "请先在系统设置中授予悬浮窗权限"
                                }
                            },
                        ) {
                            Text("悬浮小窗")
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }

        // 11. Full VideoTitleInfoCard + VideoSpecs + StreamLinkProfile + Container & Quality Ladder Sheet (Item 2)
        if (showSpecsDiagSheet && !inPipMode) {
            val vFmt = player.videoFormat
            val epLabelText = if (episodeIndex in episodeNames.indices) {
                episodeNames[episodeIndex]
            } else {
                title.substringAfter(" · ", "").takeIf { it != title }.orEmpty()
            }
            val activeRef = streamHeaders["Referer"] ?: streamHeaders["referer"] ?: ""
            val activeUa = streamHeaders["User-Agent"] ?: streamHeaders["user-agent"] ?: ""
            val activeCookie = streamHeaders["Cookie"] ?: streamHeaders["cookie"] ?: ""
            NativeVideoInfoAndSpecsSheet(
                title = title,
                episodeLabel = epLabelText,
                streamUrl = streamUrl,
                isHls = isHlsStream,
                videoWidth = vFmt?.width?.takeIf { it > 0 } ?: 0,
                videoHeight = vFmt?.height?.takeIf { it > 0 } ?: 0,
                videoCodec = listOfNotNull(
                    vFmt?.codecs?.takeIf { it.isNotBlank() },
                    vFmt?.sampleMimeType?.takeIf { it.isNotBlank() },
                ).joinToString(" "),
                videoFps = vFmt?.frameRate?.takeIf { it > 0f && it.isFinite() } ?: 0f,
                videoBitrateBps = vFmt?.bitrate?.takeIf { it > 0 }?.toLong() ?: 0L,
                durationMs = durationMs,
                streamHeaders = streamHeaders,
                useProxy = useProxy,
                onSwitchVariantUrl = { variantUrl, qualityLabel ->
                    val resumeAt = max(0L, player.currentPosition)
                    onSwitchDirectStream(
                        variantUrl,
                        title,
                        pageUrl,
                        variantUrl.contains(".m3u8", ignoreCase = true) || isHlsStream,
                        activeRef,
                        activeUa,
                        activeCookie,
                        resumeAt,
                    )
                    playbackError = ""
                    isBuffering = true
                    seekToast = "已切换画质：$qualityLabel"
                    showSpecsDiagSheet = false
                },
                onCopyStreamUrl = onCopyStreamUrl,
                onReloadStream = {
                    playbackError = ""
                    isBuffering = true
                    seekToast = "正在重连刷新流..."
                    showSpecsDiagSheet = false
                    onReloadStream()
                },
                onOpenExternalPicker = {
                    showSpecsDiagSheet = false
                    showExternalPlayerSheet = true
                },
                onLaunchFloatingOverlay = onLaunchFloatingOverlay,
                onToast = { msg -> seekToast = msg },
                onDismiss = { showSpecsDiagSheet = false },
            )
        }

        // 12. Full Multi-External Player Picker Sheet (Item 3)
        if (showExternalPlayerSheet && !inPipMode) {
            val activeRef = streamHeaders["Referer"] ?: streamHeaders["referer"] ?: ""
            val activeUa = streamHeaders["User-Agent"] ?: streamHeaders["user-agent"] ?: ""
            val activeCookie = streamHeaders["Cookie"] ?: streamHeaders["cookie"] ?: ""
            NativeExternalPlayerPickerSheet(
                streamUrl = streamUrl,
                title = title,
                isHls = isHlsStream,
                referer = activeRef,
                userAgent = activeUa,
                cookie = activeCookie,
                positionMs = max(0L, player.currentPosition),
                useProxy = useProxy,
                onLaunched = { msg -> seekToast = msg },
                onDismiss = { showExternalPlayerSheet = false },
            )
        }

        // 13. Full In-Player HistoryBottomSheet Quick Switcher (Item 5A)
        if (showHistorySheet && !inPipMode) {
            val siteHost = remember(pageUrl, streamUrl) {
                try {
                    Uri.parse(pageUrl.ifBlank { streamUrl }).host.orEmpty()
                } catch (_: Throwable) {
                    ""
                }
            }
            NativePlayerHistoryBottomSheet(
                currentTitle = title,
                currentSiteHost = siteHost,
                onSelectHistoryItem = { hist ->
                    if (hist.streamUrl.isNotBlank()) {
                        val resumeAt = (hist.currentTimeSeconds * 1000.0).toLong().coerceAtLeast(0L)
                        val display = if (hist.episodeLabel.isNotBlank() && !hist.title.contains(hist.episodeLabel)) {
                            "${hist.title} · ${hist.episodeLabel}"
                        } else hist.title
                        onSwitchDirectStream(
                            hist.streamUrl,
                            display,
                            hist.pageUrl,
                            hist.isHls,
                            hist.referer,
                            hist.userAgent,
                            hist.rawJson.optString("cookie", ""),
                            resumeAt,
                        )
                        positionMs = resumeAt
                        durationMs = (hist.durationSeconds * 1000.0).toLong().coerceAtLeast(0L)
                        playbackError = ""
                        isBuffering = true
                        seekToast = "已快切至：$display"
                        showHistorySheet = false
                        hudInteractionTick++
                    } else {
                        seekToast = "该记录暂无直连流地址"
                    }
                },
                onDismiss = { showHistorySheet = false },
            )
        }

        // 14. In-Player Audio Gain / 5-Band EQ / Track Switcher / Video Transforms / Screenshot / Bookmarks
        if (showAudioVideoBookmarkSheet && !inPipMode) {
            NativePlayerAudioVideoAndBookmarkSheet(
                player = player,
                videoKey = streamUrl.ifBlank { pageUrl.ifBlank { title } },
                currentPositionMs = positionMs,
                boostPercent = boostPercent,
                onBoostPercentChange = { pct ->
                    boostPercent = pct
                    audioController.setLoudnessPercent(pct)
                },
                eqPreset = eqPreset,
                onEqPresetChange = { id ->
                    eqPreset = id
                    audioController.applyEqualizerPreset(id)
                },
                mirrorH = videoMirrorH,
                onToggleMirrorH = { videoMirrorH = !videoMirrorH },
                flipV = videoFlipV,
                onToggleFlipV = { videoFlipV = !videoFlipV },
                rotateDeg = videoRotateDeg,
                onRotate90 = { videoRotateDeg = (videoRotateDeg + 90) % 360 },
                videoZoom = videoZoom,
                onResetTransform = {
                    videoMirrorH = false
                    videoFlipV = false
                    videoRotateDeg = 0
                    videoZoom = 1f
                    videoPanX = 0f
                    videoPanY = 0f
                    seekToast = "已重置画面变换"
                },
                onTakeScreenshot = captureKeyframeScreenshot,
                onSeekToMs = { target ->
                    player.seekTo(target)
                    subtitleEngine.onSeek()
                    positionMs = target
                },
                onToast = { msg -> seekToast = msg },
                onDismiss = { showAudioVideoBookmarkSheet = false },
            )
        }
    }
}

private val KARAOKE_LIT_STYLE = SpanStyle(
    color = StreamForgeColors.KaraokeLit,
    fontWeight = FontWeight.SemiBold,
)
private val KARAOKE_ACTIVE_STYLE = SpanStyle(
    color = StreamForgeColors.KaraokeActive,
    fontWeight = FontWeight.SemiBold,
)
private val KARAOKE_UNLIT_STYLE = SpanStyle(
    color = StreamForgeColors.KaraokeUnlit,
    fontWeight = FontWeight.Normal,
)

private fun isSameSubtitleFrame(
    a: LiveSubtitleEngine.ActiveSubtitleFrame,
    b: LiveSubtitleEngine.ActiveSubtitleFrame,
): Boolean {
    return a.hasCue == b.hasCue &&
        a.litCount == b.litCount &&
        a.activeCharIndex == b.activeCharIndex &&
        a.isLookAheadCue == b.isLookAheadCue &&
        a.ja == b.ja &&
        a.zh == b.zh &&
        a.statusText == b.statusText &&
        a.engineLabel == b.engineLabel
}

@Composable
private fun NativeKtvSubtitleOverlay(
    frame: LiveSubtitleEngine.ActiveSubtitleFrame,
    mode: String,
    fontSize: String,
    customFontSizeSp: Float = 0f,
    bgOpacity: Float = 0.72f,
    karaokeEnabled: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val primarySp = when {
        compact -> 11.5.sp
        customFontSizeSp >= 12f -> customFontSizeSp.coerceIn(12f, 28f).sp
        fontSize == "sm" -> 13.5.sp
        fontSize == "lg" -> 18.sp
        else -> 15.5.sp
    }
    val secondarySp = when {
        compact -> 10.sp
        customFontSizeSp >= 12f -> (customFontSizeSp * 0.82f).coerceIn(10.5f, 22f).sp
        fontSize == "sm" -> 11.5.sp
        fontSize == "lg" -> 14.5.sp
        else -> 13.sp
    }
    val jaText = frame.ja.orEmpty()
    val zhText = frame.zh.orEmpty()

    Surface(
        color = Color.Black.copy(alpha = bgOpacity.coerceIn(0f, 0.95f)),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = if (compact) 8.dp else 14.dp,
                vertical = if (compact) 4.dp else 7.dp,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if ((mode == "bilingual" || mode == "zh") && (zhText.isNotBlank() || jaText.isNotBlank())) {
                Text(
                    text = zhText.ifBlank { jaText },
                    color = Color.White,
                    fontSize = primarySp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = primarySp * 1.32f,
                    textAlign = TextAlign.Center,
                )
            }
            if ((mode == "bilingual" || mode == "ja") && jaText.isNotBlank()) {
                val targetSp = if (mode == "ja") primarySp else secondarySp
                if (karaokeEnabled) {
                    val litCount = frame.litCount.coerceIn(0, jaText.length)
                    val activeIdx = frame.activeCharIndex.coerceIn(-1, jaText.length - 1)
                    val annotated = remember(jaText, litCount, activeIdx) {
                        val len = jaText.length
                        buildAnnotatedString {
                            append(jaText)
                            if (litCount > 0) {
                                addStyle(KARAOKE_LIT_STYLE, 0, litCount)
                            }
                            if (activeIdx in litCount until len) {
                                if (activeIdx > litCount) {
                                    addStyle(KARAOKE_UNLIT_STYLE, litCount, activeIdx)
                                }
                                addStyle(KARAOKE_ACTIVE_STYLE, activeIdx, activeIdx + 1)
                                if (activeIdx + 1 < len) {
                                    addStyle(KARAOKE_UNLIT_STYLE, activeIdx + 1, len)
                                }
                            } else if (litCount < len) {
                                addStyle(KARAOKE_UNLIT_STYLE, litCount, len)
                            }
                        }
                    }
                    Text(
                        text = annotated,
                        fontSize = targetSp,
                        lineHeight = targetSp * 1.3f,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Text(
                        text = jaText,
                        color = if (mode == "ja") Color.White else Color(0xFFE2E8F0),
                        fontSize = targetSp,
                        fontWeight = if (mode == "ja") FontWeight.SemiBold else FontWeight.Normal,
                        lineHeight = targetSp * 1.3f,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

private fun formatClockMs(ms: Long): String {
    val totalSec = max(0L, ms / 1000L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return buildString(8) {
        if (h > 0L) {
            append(h).append(':')
        }
        if (m < 10L) append('0')
        append(m).append(':')
        if (s < 10L) append('0')
        append(s)
    }
}

private fun formatPlayerOffsetLabel(offsetMs: Int): String {
    if (offsetMs == 0) return "0.0s (默认)"
    val absMs = if (offsetMs < 0) -offsetMs else offsetMs
    val tenths = (absMs + 50) / 100
    val whole = tenths / 10
    val frac = tenths % 10
    return buildString(14) {
        append(if (offsetMs > 0) '+' else '-')
        append(whole).append('.').append(frac).append("s ")
        append(if (offsetMs > 0) "(提前)" else "(延后)")
    }
}

/**
 * Pure Jetpack Compose redraw of the original Web player cinema skeleton & buffering shimmer:
 * deep slate gradient, breathing radial aurora glow, full-width diagonal light sweep,
 * corner chrome skeleton hints, glowing dual-ring spinner, equalizer bars, and 2.5dp bottom beam.
 */
@Composable
private fun CinemaLoadingOverlay(
    isInitialParse: Boolean,
    label: String,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "cinema_loading")
    val sweepProgress by transition.animateFloat(
        initialValue = -0.45f,
        targetValue = 1.45f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sweep",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.48f,
        targetValue = 0.88f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breathe",
    )
    val spinDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "spin",
    )
    val edgeProgress by transition.animateFloat(
        initialValue = -0.42f,
        targetValue = 1.42f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "edge",
    )
    val eqPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 950, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "eq",
    )

    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            if (isInitialParse) {
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF060A13),
                            Color(0xFF0C1424),
                            Color(0xFF070C17),
                        ),
                        start = Offset.Zero,
                        end = Offset(w, h),
                    )
                )
            } else {
                drawRect(color = Color(0x47020617))
            }

            // Breathing ambient aurora blobs
            val auraScale = if (isInitialParse) 1f else 0.55f
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF38BDF8).copy(alpha = 0.22f * breathe * auraScale),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.22f, h * 0.28f),
                    radius = max(w, h) * 0.62f,
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF6366F1).copy(alpha = 0.20f * breathe * auraScale),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.78f, h * 0.72f),
                    radius = max(w, h) * 0.62f,
                )
            )

            // Diagonal luminous sweep across the full width
            val beamW = w * 0.44f
            val beamStart = w * sweepProgress
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        if (isInitialParse) Color(0x18E0F2FE) else Color(0x0FFFFFFF),
                        Color.Transparent,
                    ),
                    start = Offset(beamStart, 0f),
                    end = Offset(beamStart + beamW, h * 0.35f),
                )
            )

            // Bottom edge luminous shimmer beam (2.5.dp)
            val edgeH = 2.5.dp.toPx()
            val edgeY = h - edgeH
            drawRect(
                color = Color(0x24FFFFFF),
                topLeft = Offset(0f, edgeY),
                size = Size(w, edgeH),
            )
            val edgeBeamW = w * 0.42f
            val edgeStart = w * edgeProgress
            val clampedStart = edgeStart.coerceAtLeast(0f)
            val clampedWidth = ((edgeStart + edgeBeamW).coerceAtMost(w) - clampedStart).coerceAtLeast(0f)
            if (clampedWidth > 0f) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(0xFF7DD3FC),
                            Color(0xFFA5B4FC),
                            Color.Transparent,
                        ),
                        startX = edgeStart,
                        endX = edgeStart + edgeBeamW,
                    ),
                    topLeft = Offset(clampedStart, edgeY),
                    size = Size(clampedWidth, edgeH),
                )
            }
        }

        // Subtle skeleton chrome placeholders during initial stream parse
        if (isInitialParse && !compact) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp)
                    .alpha(0.35f + (breathe - 0.48f) * 0.75f),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f))
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.06f))
                        )
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.06f))
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .width(40.dp)
                                .height(10.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.08f))
                        )
                        Box(
                            modifier = Modifier
                                .width(48.dp)
                                .height(10.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.055f))
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(56.dp)
                            .height(20.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                    )
                }
            }
        }

        // Center frosted pill with glowing dual-ring spinner
        Surface(
            color = Color(0x94020617),
            shape = CircleShape,
            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Row(
                modifier = if (isInitialParse && !compact) {
                    Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                } else {
                    Modifier.padding(9.dp)
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Canvas(modifier = Modifier.size(16.dp)) {
                    val strokePx = 1.75.dp.toPx()
                    drawCircle(
                        color = Color(0xFF38BDF8).copy(alpha = 0.22f * breathe),
                        radius = size.minDimension * 0.62f,
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.16f),
                        style = Stroke(width = strokePx),
                    )
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(Color(0xFF7DD3FC), Color(0xFFA5B4FC), Color.Transparent)
                        ),
                        startAngle = spinDeg,
                        sweepAngle = 210f,
                        useCenter = false,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
                if (isInitialParse && !compact) {
                    Text(
                        text = label,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.92f),
                        maxLines = 1,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.Bottom,
                        modifier = Modifier.height(10.dp),
                    ) {
                        val h1 = (4f + 6f * eqPhase).dp
                        val h2 = (4f + 6f * (1f - eqPhase)).dp
                        val h3 = (5f + 5f * eqPhase).dp
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height(h1)
                                .clip(CircleShape)
                                .background(Color(0xE67DD3FC))
                        )
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height(h2)
                                .clip(CircleShape)
                                .background(Color(0xE693C5FD))
                        )
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height(h3)
                                .clip(CircleShape)
                                .background(Color(0xE6A5B4FC))
                        )
                    }
                }
            }
        }
    }
}

private data class NativeSubtitleHistoryEntry(
    val startMs: Long,
    val endMs: Long,
    val original: String,
    val translated: String,
)

private fun formatSrtTimestamp(rawMs: Long): String {
    val ms = max(0L, rawMs)
    val hours = ms / 3_600_000L
    val mins = (ms % 3_600_000L) / 60_000L
    val secs = (ms % 60_000L) / 1000L
    val remMs = ms % 1000L
    return String.format(java.util.Locale.US, "%02d:%02d:%02d,%03d", hours, mins, secs, remMs)
}

private fun buildSrtTranscript(entries: List<NativeSubtitleHistoryEntry>): String {
    return buildString {
        entries.forEachIndexed { idx, e ->
            append(idx + 1).append('\n')
            append(formatSrtTimestamp(e.startMs))
            append(" --> ")
            append(formatSrtTimestamp(max(e.endMs, e.startMs + 1000L)))
            append('\n')
            if (e.translated.isNotBlank()) append(e.translated).append('\n')
            if (e.original.isNotBlank()) append(e.original).append('\n')
            append('\n')
        }
    }.trimEnd()
}

private fun formatVttTimestamp(rawMs: Long): String {
    val ms = max(0L, rawMs)
    val hours = ms / 3_600_000L
    val mins = (ms % 3_600_000L) / 60_000L
    val secs = (ms % 60_000L) / 1000L
    val remMs = ms % 1000L
    return String.format(java.util.Locale.US, "%02d:%02d:%02d.%03d", hours, mins, secs, remMs)
}

private fun buildVttTranscript(entries: List<NativeSubtitleHistoryEntry>): String {
    return buildString {
        append("WEBVTT\n\n")
        entries.forEachIndexed { idx, e ->
            append(idx + 1).append('\n')
            append(formatVttTimestamp(e.startMs))
            append(" --> ")
            append(formatVttTimestamp(max(e.endMs, e.startMs + 1000L)))
            append('\n')
            if (e.translated.isNotBlank()) append(e.translated).append('\n')
            if (e.original.isNotBlank()) append(e.original).append('\n')
            append('\n')
        }
    }.trimEnd()
}

private fun formatSyncTelemetryText(
    leadMs: Int,
    syncOffsetMs: Int,
    measuredAsrMs: Int,
    measuredRtf: Float,
): String {
    val leadSec = String.format(java.util.Locale.US, "%.1f", max(0, leadMs) / 1000f)
    val parts = ArrayList<String>(4)
    parts.add("预读 ${leadSec}s")
    if (syncOffsetMs != 0) {
        parts.add("微调 ${formatPlayerOffsetLabel(syncOffsetMs)}")
    }
    if (measuredAsrMs > 0) {
        parts.add("ASR ${measuredAsrMs}ms")
    }
    if (measuredRtf > 0f && measuredRtf.isFinite()) {
        parts.add("RTF ${String.format(java.util.Locale.US, "%.2f", measuredRtf)}")
    }
    return parts.joinToString(" · ")
}
