package com.streamforge.cloudstream

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

/**
 * Zero-WebView native Kotlin + Jetpack Compose + Material 3 offline ASR & lip-sync control center.
 * Talks directly to SherpaLocalRecognizer, OpenAsrLocalRecognizer, and TinyAsrLocalRecognizer
 * with full model management, language/VAD/sync strategy tuning, and live lip-sync offset control.
 */
class NativeAsrControlActivity : ComponentActivity() {

    companion object {
        const val EXTRA_MODEL = "model"
        const val EXTRA_PRECISION = "precision"
        const val EXTRA_OPENASR_QUANT = "openAsrQuant"
        const val EXTRA_SYNC_OFFSET_MS = "syncOffsetMs"
        const val EXTRA_ASR_LANGUAGE = "asrLanguage"
        const val EXTRA_VAD_MODE = "vadMode"
        const val EXTRA_SYNC_STRATEGY = "syncStrategy"
        const val EXTRA_GITHUB_REPO = "githubRepo"
        const val EXTRA_SUBTITLE_ENABLED = "subtitleEnabled"
        const val EXTRA_ENGINE_PREF = "enginePref"
        const val EXTRA_SUBTITLE_MODE = "subtitleMode"
        const val EXTRA_SUBTITLE_FONT_SIZE = "subtitleFontSize"
        const val EXTRA_KARAOKE_ENABLED = "karaokeEnabled"
        const val EXTRA_CLOUD_PROVIDER = "cloudProvider"
        const val EXTRA_CLOUD_ENDPOINT = "cloudEndpoint"
        const val EXTRA_TINY_DECODE_MODE = "tinyAsrDecodeMode"
        const val EXTRA_ASR_USE_ITN = "asrUseItn"
        const val EXTRA_ASR_THREADS = "asrThreads"
        const val EXTRA_STREAMING_CHUNK_MS = "streamingChunkMs"
        const val EXTRA_STREAMING_OVERLAP_MS = "streamingOverlapMs"

        const val RESULT_MODEL = "model"
        const val RESULT_PRECISION = "precision"
        const val RESULT_OPENASR_QUANT = "openAsrQuant"
        const val RESULT_SYNC_OFFSET_MS = "syncOffsetMs"
        const val RESULT_ASR_LANGUAGE = "asrLanguage"
        const val RESULT_VAD_MODE = "vadMode"
        const val RESULT_SYNC_STRATEGY = "syncStrategy"
        const val RESULT_SUBTITLE_ENABLED = "subtitleEnabled"
        const val RESULT_ENGINE_PREF = "enginePref"
        const val RESULT_SUBTITLE_MODE = "subtitleMode"
        const val RESULT_SUBTITLE_FONT_SIZE = "subtitleFontSize"
        const val RESULT_KARAOKE_ENABLED = "karaokeEnabled"
        const val RESULT_CLOUD_PROVIDER = "cloudProvider"
        const val RESULT_CLOUD_ENDPOINT = "cloudEndpoint"
        const val RESULT_TINY_DECODE_MODE = "tinyAsrDecodeMode"
        const val RESULT_ASR_USE_ITN = "asrUseItn"
        const val RESULT_ASR_THREADS = "asrThreads"
        const val RESULT_STREAMING_CHUNK_MS = "streamingChunkMs"
        const val RESULT_STREAMING_OVERLAP_MS = "streamingOverlapMs"
        const val RESULT_OPEN_WEB_PANEL = "openWebPanel"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLogManager.install(this)
        applyDarkCinemaSystemBars(this, immersiveFullscreen = false)

        val savedPrefs = NativeStore.getPlayerPrefs(this)
        val initialModel = LiveSubtitleEngine.normalizeLocalModel(
            intent.getStringExtra(EXTRA_MODEL)
                ?: savedPrefs.localModel.ifBlank { LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE }
        )
        val initialPrecision = intent.getStringExtra(EXTRA_PRECISION)
            ?.takeIf { it == SherpaLocalRecognizer.PRECISION_FP32 }
            ?: SherpaLocalRecognizer.PRECISION_INT8
        val initialQuant = OpenAsrLocalRecognizer.normalizeQuant(
            intent.getStringExtra(EXTRA_OPENASR_QUANT) ?: OpenAsrLocalRecognizer.QUANT_Q4_K
        )
        val initialOffsetMs = (if (intent.hasExtra(EXTRA_SYNC_OFFSET_MS)) {
            intent.getIntExtra(EXTRA_SYNC_OFFSET_MS, savedPrefs.syncOffsetMs)
        } else {
            savedPrefs.syncOffsetMs
        }).coerceIn(-2000, 2000)
        val initialLanguage = SherpaLocalRecognizer.normalizeLanguage(
            intent.getStringExtra(EXTRA_ASR_LANGUAGE) ?: savedPrefs.asrLanguage
        )
        val initialVadMode = LiveSubtitleEngine.normalizeVadMode(
            intent.getStringExtra(EXTRA_VAD_MODE) ?: savedPrefs.vadMode
        )
        val initialSyncStrategy = LiveSubtitleEngine.normalizeSyncStrategy(
            intent.getStringExtra(EXTRA_SYNC_STRATEGY) ?: LiveSubtitleEngine.SYNC_STRATEGY_AUTO
        )
        val githubRepo = intent.getStringExtra(EXTRA_GITHUB_REPO) ?: ""
        val showDisplayControls = intent.hasExtra(EXTRA_SUBTITLE_ENABLED)
        val initialSubtitleEnabled = intent.getBooleanExtra(EXTRA_SUBTITLE_ENABLED, savedPrefs.subtitleEnabled)
        val initialEnginePref = LiveSubtitleEngine.normalizeEnginePreference(
            intent.getStringExtra(EXTRA_ENGINE_PREF) ?: savedPrefs.enginePref
        )
        val initialCloudProvider = LiveSubtitleEngine.normalizeCloudProvider(
            intent.getStringExtra(EXTRA_CLOUD_PROVIDER) ?: savedPrefs.cloudProvider
        )
        val initialCloudEndpoint = (intent.getStringExtra(EXTRA_CLOUD_ENDPOINT) ?: savedPrefs.cloudEndpoint)
            .trim()
            .trimEnd('/')
        val initialSubtitleMode = intent.getStringExtra(EXTRA_SUBTITLE_MODE)?.takeIf {
            it == "bilingual" || it == "zh" || it == "ja"
        } ?: savedPrefs.subtitleMode
        val initialSubtitleFontSize = intent.getStringExtra(EXTRA_SUBTITLE_FONT_SIZE)?.takeIf {
            it == "sm" || it == "md" || it == "lg"
        } ?: savedPrefs.subtitleFontSize
        val initialKaraokeEnabled = intent.getBooleanExtra(EXTRA_KARAOKE_ENABLED, savedPrefs.karaokeEnabled)
        val initialTinyDecodeMode = TinyAsrLocalRecognizer.normalizeDecodeMode(
            intent.getStringExtra(EXTRA_TINY_DECODE_MODE) ?: savedPrefs.tinyAsrDecodeMode
        )
        val initialAsrUseItn = intent.getBooleanExtra(EXTRA_ASR_USE_ITN, savedPrefs.asrUseItn)
        val initialAsrThreads = (if (intent.hasExtra(EXTRA_ASR_THREADS)) {
            intent.getIntExtra(EXTRA_ASR_THREADS, savedPrefs.asrThreads)
        } else {
            savedPrefs.asrThreads
        }).coerceIn(0, 6)
        val initialStreamingChunkMs = LiveSubtitleEngine.clampStreamingChunkMs(
            if (intent.hasExtra(EXTRA_STREAMING_CHUNK_MS)) {
                intent.getIntExtra(EXTRA_STREAMING_CHUNK_MS, savedPrefs.streamingChunkMs)
            } else {
                savedPrefs.streamingChunkMs
            }
        )
        val initialStreamingOverlapMs = LiveSubtitleEngine.clampStreamingOverlapMs(
            if (intent.hasExtra(EXTRA_STREAMING_OVERLAP_MS)) {
                intent.getIntExtra(EXTRA_STREAMING_OVERLAP_MS, savedPrefs.streamingOverlapMs)
            } else {
                savedPrefs.streamingOverlapMs
            }
        )

        setContent {
            StreamForgeM3Theme {
                NativeAsrControlScreen(
                    initialModel = initialModel,
                    initialPrecision = initialPrecision,
                    initialQuant = initialQuant,
                    initialOffsetMs = initialOffsetMs,
                    initialLanguage = initialLanguage,
                    initialVadMode = initialVadMode,
                    initialSyncStrategy = initialSyncStrategy,
                    githubRepo = githubRepo,
                    showDisplayControls = showDisplayControls,
                    initialSubtitleEnabled = initialSubtitleEnabled,
                    initialEnginePref = initialEnginePref,
                    initialCloudProvider = initialCloudProvider,
                    initialCloudEndpoint = initialCloudEndpoint,
                    initialSubtitleMode = initialSubtitleMode,
                    initialSubtitleFontSize = initialSubtitleFontSize,
                    initialKaraokeEnabled = initialKaraokeEnabled,
                    initialTinyDecodeMode = initialTinyDecodeMode,
                    initialAsrUseItn = initialAsrUseItn,
                    initialAsrThreads = initialAsrThreads,
                    initialStreamingChunkMs = initialStreamingChunkMs,
                    initialStreamingOverlapMs = initialStreamingOverlapMs,
                    onCancel = {
                        setResult(Activity.RESULT_CANCELED)
                        finish()
                    },
                    onApplyAndClose = { model, precision, quant, offsetMs, language, vadMode, syncStrategy, subEnabled, enginePref, cloudProvider, cloudEndpoint, subMode, subFontSize, karaokeEnabled, tinyDecodeMode, asrUseItn, asrThreads, streamingChunkMs, streamingOverlapMs, openWebPanel ->
                        val cur = NativeStore.getPlayerPrefs(this)
                        NativeStore.savePlayerPrefs(
                            this,
                            cur.copy(
                                localModel = model,
                                asrLanguage = language,
                                vadMode = vadMode,
                                syncOffsetMs = offsetMs,
                                subtitleEnabled = if (showDisplayControls) subEnabled else cur.subtitleEnabled,
                                enginePref = enginePref,
                                cloudProvider = cloudProvider,
                                cloudEndpoint = cloudEndpoint,
                                subtitleMode = if (showDisplayControls) subMode else cur.subtitleMode,
                                subtitleFontSize = if (showDisplayControls) subFontSize else cur.subtitleFontSize,
                                karaokeEnabled = if (showDisplayControls) karaokeEnabled else cur.karaokeEnabled,
                                tinyAsrDecodeMode = tinyDecodeMode,
                                asrUseItn = asrUseItn,
                                asrThreads = asrThreads,
                                streamingChunkMs = streamingChunkMs,
                                streamingOverlapMs = streamingOverlapMs,
                                precision = precision,
                                openAsrQuant = quant,
                                syncStrategy = syncStrategy,
                            ),
                        )
                        val result = Intent().apply {
                            putExtra(RESULT_MODEL, model)
                            putExtra(RESULT_PRECISION, precision)
                            putExtra(RESULT_OPENASR_QUANT, quant)
                            putExtra(RESULT_SYNC_OFFSET_MS, offsetMs)
                            putExtra(RESULT_ASR_LANGUAGE, language)
                            putExtra(RESULT_VAD_MODE, vadMode)
                            putExtra(RESULT_SYNC_STRATEGY, syncStrategy)
                            putExtra(RESULT_ENGINE_PREF, enginePref)
                            putExtra(RESULT_CLOUD_PROVIDER, cloudProvider)
                            putExtra(RESULT_CLOUD_ENDPOINT, cloudEndpoint)
                            putExtra(RESULT_TINY_DECODE_MODE, tinyDecodeMode)
                            putExtra(RESULT_ASR_USE_ITN, asrUseItn)
                            putExtra(RESULT_ASR_THREADS, asrThreads)
                            putExtra(RESULT_STREAMING_CHUNK_MS, streamingChunkMs)
                            putExtra(RESULT_STREAMING_OVERLAP_MS, streamingOverlapMs)
                            if (showDisplayControls) {
                                putExtra(RESULT_SUBTITLE_ENABLED, subEnabled)
                                putExtra(RESULT_SUBTITLE_MODE, subMode)
                                putExtra(RESULT_SUBTITLE_FONT_SIZE, subFontSize)
                                putExtra(RESULT_KARAOKE_ENABLED, karaokeEnabled)
                            }
                            if (openWebPanel) {
                                putExtra(RESULT_OPEN_WEB_PANEL, true)
                            }
                        }
                        setResult(Activity.RESULT_OK, result)
                        finish()
                    },
                )
            }
        }
    }
}

private data class NativeAsrSnapshot(
    val ramMb: Long,
    val primaryAbi: String,
    val sherpaAvailable: Boolean,
    val sherpaInt8Ready: Boolean,
    val sherpaFp32Ready: Boolean,
    val sherpaInt8Mb: Long,
    val sherpaFp32Mb: Long,
    val animeInt8Ready: Boolean,
    val animeFp32Ready: Boolean,
    val animeInt8Mb: Long,
    val animeFp32Mb: Long,
    val sherpaDownloading: Boolean,
    val sherpaProgress: Int,
    val sherpaStatus: String,
    val sherpaProvider: String,
    val sherpaThreads: Int,
    val sherpaInferMs: Int,
    val openAsrAvailable: Boolean,
    val openAsrLoadError: String,
    val openAsrQ4Ready: Boolean,
    val openAsrQ8Ready: Boolean,
    val openAsrFp16Ready: Boolean,
    val openAsrQ4Mb: Long,
    val openAsrQ8Mb: Long,
    val openAsrFp16Mb: Long,
    val openAsrDownloading: Boolean,
    val openAsrProgress: Int,
    val openAsrStatus: String,
    val openAsrArch: String,
    val openAsrThreads: Int,
    val openAsrInferMs: Int,
    val tinyAvailable: Boolean,
    val tinyReady: Boolean,
    val tinyMb: Long,
    val tinyDownloading: Boolean,
    val tinyProgress: Int,
    val tinyStatus: String,
    val tinyArch: String,
    val tinyThreads: Int,
    val tinyInferMs: Long,
)

private fun readNativeAsrSnapshot(ctx: android.content.Context): NativeAsrSnapshot {
    val mb = 1024L * 1024L
    val abis = Build.SUPPORTED_ABIS
    val primaryAbi = if (abis != null && abis.isNotEmpty()) abis[0] else "unknown"
    return NativeAsrSnapshot(
        ramMb = SherpaLocalRecognizer.getDeviceTotalRamMb(ctx),
        primaryAbi = primaryAbi,
        sherpaAvailable = SherpaLocalRecognizer.isLibraryAvailable(),
        sherpaInt8Ready = SherpaLocalRecognizer.isModelDownloaded(
            ctx,
            SherpaLocalRecognizer.PRECISION_INT8,
            SherpaLocalRecognizer.VARIANT_OFFICIAL,
        ),
        sherpaFp32Ready = SherpaLocalRecognizer.isModelDownloaded(
            ctx,
            SherpaLocalRecognizer.PRECISION_FP32,
            SherpaLocalRecognizer.VARIANT_OFFICIAL,
        ),
        sherpaInt8Mb = SherpaLocalRecognizer.getDownloadedSizeBytes(
            ctx,
            SherpaLocalRecognizer.PRECISION_INT8,
            SherpaLocalRecognizer.VARIANT_OFFICIAL,
        ) / mb,
        sherpaFp32Mb = SherpaLocalRecognizer.getDownloadedSizeBytes(
            ctx,
            SherpaLocalRecognizer.PRECISION_FP32,
            SherpaLocalRecognizer.VARIANT_OFFICIAL,
        ) / mb,
        animeInt8Ready = SherpaLocalRecognizer.isModelDownloaded(
            ctx,
            SherpaLocalRecognizer.PRECISION_INT8,
            SherpaLocalRecognizer.VARIANT_ANIME_JA,
        ),
        animeFp32Ready = SherpaLocalRecognizer.isModelDownloaded(
            ctx,
            SherpaLocalRecognizer.PRECISION_FP32,
            SherpaLocalRecognizer.VARIANT_ANIME_JA,
        ),
        animeInt8Mb = SherpaLocalRecognizer.getDownloadedSizeBytes(
            ctx,
            SherpaLocalRecognizer.PRECISION_INT8,
            SherpaLocalRecognizer.VARIANT_ANIME_JA,
        ) / mb,
        animeFp32Mb = SherpaLocalRecognizer.getDownloadedSizeBytes(
            ctx,
            SherpaLocalRecognizer.PRECISION_FP32,
            SherpaLocalRecognizer.VARIANT_ANIME_JA,
        ) / mb,
        sherpaDownloading = SherpaLocalRecognizer.isDownloading(),
        sherpaProgress = SherpaLocalRecognizer.getDownloadProgress(),
        sherpaStatus = SherpaLocalRecognizer.getDownloadStatus() ?: "",
        sherpaProvider = SherpaLocalRecognizer.getLastActiveProvider() ?: "",
        sherpaThreads = SherpaLocalRecognizer.getLastActiveThreads(),
        sherpaInferMs = SherpaLocalRecognizer.getLastInferMsStatic(),
        openAsrAvailable = OpenAsrLocalRecognizer.isLibraryPackaged(ctx),
        openAsrLoadError = OpenAsrLocalRecognizer.getLibraryLoadError() ?: "",
        openAsrQ4Ready = OpenAsrLocalRecognizer.isModelDownloaded(ctx, OpenAsrLocalRecognizer.QUANT_Q4_K),
        openAsrQ8Ready = OpenAsrLocalRecognizer.isModelDownloaded(ctx, OpenAsrLocalRecognizer.QUANT_Q8_0),
        openAsrFp16Ready = OpenAsrLocalRecognizer.isModelDownloaded(ctx, OpenAsrLocalRecognizer.QUANT_FP16),
        openAsrQ4Mb = OpenAsrLocalRecognizer.getDownloadedSizeBytes(ctx, OpenAsrLocalRecognizer.QUANT_Q4_K) / mb,
        openAsrQ8Mb = OpenAsrLocalRecognizer.getDownloadedSizeBytes(ctx, OpenAsrLocalRecognizer.QUANT_Q8_0) / mb,
        openAsrFp16Mb = OpenAsrLocalRecognizer.getDownloadedSizeBytes(ctx, OpenAsrLocalRecognizer.QUANT_FP16) / mb,
        openAsrDownloading = OpenAsrLocalRecognizer.isDownloading(),
        openAsrProgress = OpenAsrLocalRecognizer.getDownloadProgress(),
        openAsrStatus = OpenAsrLocalRecognizer.getDownloadStatus() ?: "",
        openAsrArch = OpenAsrLocalRecognizer.getLastRuntimeArch() ?: "",
        openAsrThreads = OpenAsrLocalRecognizer.getLastActiveThreads(),
        openAsrInferMs = OpenAsrLocalRecognizer.getLastInferMsStatic(),
        tinyAvailable = TinyAsrLocalRecognizer.isLibraryPackaged(ctx),
        tinyReady = TinyAsrLocalRecognizer.isModelDownloaded(ctx),
        tinyMb = TinyAsrLocalRecognizer.getDownloadedSizeBytes(ctx) / mb,
        tinyDownloading = TinyAsrLocalRecognizer.isDownloading(),
        tinyProgress = TinyAsrLocalRecognizer.getDownloadProgress(),
        tinyStatus = TinyAsrLocalRecognizer.getDownloadStatus() ?: "",
        tinyArch = TinyAsrLocalRecognizer.getLastRuntimeArch() ?: "",
        tinyThreads = TinyAsrLocalRecognizer.getLastActiveThreads(),
        tinyInferMs = TinyAsrLocalRecognizer.getLastInferMsStatic(),
    )
}

private fun emptyNativeAsrSnapshot(): NativeAsrSnapshot {
    val abis = Build.SUPPORTED_ABIS
    val primaryAbi = if (abis != null && abis.isNotEmpty()) abis[0] else "unknown"
    return NativeAsrSnapshot(
        ramMb = 0L,
        primaryAbi = primaryAbi,
        sherpaAvailable = false,
        sherpaInt8Ready = false,
        sherpaFp32Ready = false,
        sherpaInt8Mb = 0L,
        sherpaFp32Mb = 0L,
        animeInt8Ready = false,
        animeFp32Ready = false,
        animeInt8Mb = 0L,
        animeFp32Mb = 0L,
        sherpaDownloading = false,
        sherpaProgress = 0,
        sherpaStatus = "",
        sherpaProvider = "",
        sherpaThreads = 0,
        sherpaInferMs = 0,
        openAsrAvailable = false,
        openAsrLoadError = "",
        openAsrQ4Ready = false,
        openAsrQ8Ready = false,
        openAsrFp16Ready = false,
        openAsrQ4Mb = 0L,
        openAsrQ8Mb = 0L,
        openAsrFp16Mb = 0L,
        openAsrDownloading = false,
        openAsrProgress = 0,
        openAsrStatus = "",
        openAsrArch = "",
        openAsrThreads = 0,
        openAsrInferMs = 0,
        tinyAvailable = false,
        tinyReady = false,
        tinyMb = 0L,
        tinyDownloading = false,
        tinyProgress = 0,
        tinyStatus = "",
        tinyArch = "",
        tinyThreads = 0,
        tinyInferMs = 0L,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NativeAsrControlScreen(
    initialModel: String,
    initialPrecision: String,
    initialQuant: String,
    initialOffsetMs: Int,
    initialLanguage: String,
    initialVadMode: String,
    initialSyncStrategy: String,
    githubRepo: String,
    showDisplayControls: Boolean,
    initialSubtitleEnabled: Boolean,
    initialEnginePref: String,
    initialCloudProvider: String,
    initialCloudEndpoint: String,
    initialSubtitleMode: String,
    initialSubtitleFontSize: String,
    initialKaraokeEnabled: Boolean,
    initialTinyDecodeMode: String,
    initialAsrUseItn: Boolean,
    initialAsrThreads: Int,
    initialStreamingChunkMs: Int,
    initialStreamingOverlapMs: Int,
    onCancel: () -> Unit,
    onApplyAndClose: (
        model: String,
        precision: String,
        quant: String,
        offsetMs: Int,
        language: String,
        vadMode: String,
        syncStrategy: String,
        subtitleEnabled: Boolean,
        enginePref: String,
        cloudProvider: String,
        cloudEndpoint: String,
        subtitleMode: String,
        subtitleFontSize: String,
        karaokeEnabled: Boolean,
        tinyDecodeMode: String,
        asrUseItn: Boolean,
        asrThreads: Int,
        streamingChunkMs: Int,
        streamingOverlapMs: Int,
        openWebPanel: Boolean,
    ) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedModel by remember { mutableStateOf(initialModel) }
    var selectedPrecision by remember { mutableStateOf(initialPrecision) }
    var selectedQuant by remember { mutableStateOf(initialQuant) }
    var syncOffsetMs by remember { mutableIntStateOf(initialOffsetMs) }
    var selectedLanguage by remember { mutableStateOf(initialLanguage) }
    var selectedVadMode by remember { mutableStateOf(initialVadMode) }
    var selectedSyncStrategy by remember { mutableStateOf(initialSyncStrategy) }
    var subtitleEnabled by remember { mutableStateOf(initialSubtitleEnabled) }
    var enginePref by remember { mutableStateOf(initialEnginePref) }
    var cloudProvider by remember { mutableStateOf(initialCloudProvider) }
    var cloudEndpointSaved by remember { mutableStateOf(initialCloudEndpoint) }
    var cloudEndpointInput by remember { mutableStateOf(initialCloudEndpoint) }
    var cloudTesting by remember { mutableStateOf(false) }
    var cloudHint by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var subtitleMode by remember { mutableStateOf(initialSubtitleMode) }
    var subtitleFontSize by remember { mutableStateOf(initialSubtitleFontSize) }
    var karaokeEnabled by remember { mutableStateOf(initialKaraokeEnabled) }
    var tinyDecodeMode by remember { mutableStateOf(initialTinyDecodeMode) }
    var asrUseItn by remember { mutableStateOf(initialAsrUseItn) }
    var asrThreads by remember { mutableIntStateOf(initialAsrThreads) }
    var streamingChunkMs by remember { mutableIntStateOf(initialStreamingChunkMs) }
    var streamingOverlapMs by remember { mutableIntStateOf(initialStreamingOverlapMs) }
    val asrPrefs = remember { context.getSharedPreferences("sf_asr_control_prefs", android.content.Context.MODE_PRIVATE) }
    var animeCustomUrl by remember { mutableStateOf(asrPrefs.getString("anime_custom_url", "") ?: "") }
    var snapshot by remember { mutableStateOf(emptyNativeAsrSnapshot()) }
    var confirmDeleteKey by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        while (true) {
            val next = withContext(Dispatchers.IO) {
                try {
                    readNativeAsrSnapshot(context)
                } catch (t: Throwable) {
                    CrashLogManager.recordThrowable(
                        context,
                        "native_asr_control",
                        "error",
                        "readNativeAsrSnapshot",
                        t,
                        Thread.currentThread().name,
                    )
                    null
                }
            }
            var anyDownloading = false
            if (next != null) {
                if (next != snapshot) {
                    snapshot = next
                }
                anyDownloading = next.sherpaDownloading || next.openAsrDownloading || next.tinyDownloading
            }
            delay(if (anyDownloading) 650L else 1800L)
        }
    }

    val modelTabs = remember(
        snapshot.sherpaInt8Ready,
        snapshot.sherpaFp32Ready,
        snapshot.animeInt8Ready,
        snapshot.animeFp32Ready,
        snapshot.openAsrAvailable,
        snapshot.openAsrQ4Ready,
        snapshot.openAsrQ8Ready,
        snapshot.openAsrFp16Ready,
        snapshot.tinyAvailable,
        snapshot.tinyReady,
    ) {
        listOf(
            Triple(LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE, "原版 SV", snapshot.sherpaInt8Ready || snapshot.sherpaFp32Ready),
            Triple(LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE_ANIME_JA, "Anime-JA", snapshot.animeInt8Ready || snapshot.animeFp32Ready),
            Triple(LiveSubtitleEngine.LOCAL_MODEL_STREAMING_SENSEVOICE, "流式版", snapshot.sherpaInt8Ready || snapshot.sherpaFp32Ready),
            Triple(LiveSubtitleEngine.LOCAL_MODEL_OPENASR, "OpenASR", snapshot.openAsrAvailable && (snapshot.openAsrQ4Ready || snapshot.openAsrQ8Ready || snapshot.openAsrFp16Ready)),
            Triple(LiveSubtitleEngine.LOCAL_MODEL_TINYASR, "TinyASR", snapshot.tinyAvailable && snapshot.tinyReady),
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "翻译与离线语音",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 18.sp,
                        )
                        Text(
                            text = "${snapshot.primaryAbi} · ${snapshot.ramMb}MB RAM",
                            fontSize = 9.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    if (showDisplayControls) {
                        OutlinedButton(
                            onClick = {
                                onApplyAndClose(
                                    selectedModel,
                                    selectedPrecision,
                                    selectedQuant,
                                    syncOffsetMs,
                                    selectedLanguage,
                                    selectedVadMode,
                                    selectedSyncStrategy,
                                    subtitleEnabled,
                                    enginePref,
                                    cloudProvider,
                                    cloudEndpointSaved,
                                    subtitleMode,
                                    subtitleFontSize,
                                    karaokeEnabled,
                                    tinyDecodeMode,
                                    asrUseItn,
                                    asrThreads,
                                    streamingChunkMs,
                                    streamingOverlapMs,
                                    true,
                                )
                            },
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .padding(end = 10.dp)
                                .height(28.dp),
                        ) {
                            Text(
                                text = "原界面",
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
            ) {
                Column(modifier = Modifier.navigationBarsPadding()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onCancel,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp),
                        ) {
                            Text("返回", fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                onApplyAndClose(
                                    selectedModel,
                                    selectedPrecision,
                                    selectedQuant,
                                    syncOffsetMs,
                                    selectedLanguage,
                                    selectedVadMode,
                                    selectedSyncStrategy,
                                    subtitleEnabled,
                                    enginePref,
                                    cloudProvider,
                                    cloudEndpointSaved,
                                    subtitleMode,
                                    subtitleFontSize,
                                    karaokeEnabled,
                                    tinyDecodeMode,
                                    asrUseItn,
                                    asrThreads,
                                    streamingChunkMs,
                                    streamingOverlapMs,
                                    false,
                                )
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (showDisplayControls && !subtitleEnabled) {
                                    MaterialTheme.colorScheme.surfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                contentColor = if (showDisplayControls && !subtitleEnabled) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onPrimary
                                },
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(2f)
                                .height(38.dp),
                        ) {
                            Text(
                                text = when {
                                    showDisplayControls && subtitleEnabled -> "应用并开启"
                                    showDisplayControls && !subtitleEnabled -> "应用并关闭"
                                    else -> "应用设置"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            if (showDisplayControls) {
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "实时双语翻译",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = if (subtitleEnabled) "已开启 · 点底部「应用并开启」生效" else "已关闭 · 点底部「应用并关闭」生效",
                                    fontSize = 10.sp,
                                    color = if (subtitleEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = subtitleEnabled,
                                onCheckedChange = { subtitleEnabled = it },
                                modifier = Modifier.scale(0.82f),
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Text(
                            text = "推理模式",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                LiveSubtitleEngine.PREF_AUTO to "自动",
                                LiveSubtitleEngine.PREF_LOCAL to "本地离线",
                                LiveSubtitleEngine.PREF_CLOUD to "云端",
                            ).forEach { (id, label) ->
                                FilterChip(
                                    selected = enginePref == id,
                                    onClick = { enginePref = id },
                                    label = { Text(label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(32.dp),
                                )
                            }
                        }

                        Text(
                            text = "字幕显示",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                "bilingual" to "双语",
                                "zh" to "仅中文",
                                "ja" to "仅原声",
                            ).forEach { (id, label) ->
                                FilterChip(
                                    selected = subtitleMode == id,
                                    onClick = { subtitleMode = id },
                                    label = { Text(label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(32.dp),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            listOf(
                                "sm" to "小字",
                                "md" to "中字",
                                "lg" to "大字",
                            ).forEach { (id, label) ->
                                FilterChip(
                                    selected = subtitleFontSize == id,
                                    onClick = { subtitleFontSize = id },
                                    label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                                    modifier = Modifier.height(30.dp),
                                )
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            FilterChip(
                                selected = karaokeEnabled,
                                onClick = { karaokeEnabled = !karaokeEnabled },
                                label = { Text("KTV逐字", fontSize = 11.sp, maxLines = 1) },
                                modifier = Modifier.height(30.dp),
                            )
                        }
                    }
                }
            }

            // 0B. Cloud Provider & Custom Backend URL Card (Free Public Cloud vs Custom Self-Hosted Backend)
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "云端字幕通道",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Surface(
                            color = if (cloudProvider == LiveSubtitleEngine.CLOUD_PROVIDER_FREE) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = if (cloudProvider == LiveSubtitleEngine.CLOUD_PROVIDER_FREE) "免费公益云端" else "自建后端接口",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (cloudProvider == LiveSubtitleEngine.CLOUD_PROVIDER_FREE) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val isFree = cloudProvider == LiveSubtitleEngine.CLOUD_PROVIDER_FREE
                        Surface(
                            color = if (isFree) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(
                                1.dp,
                                if (isFree) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    cloudProvider = LiveSubtitleEngine.CLOUD_PROVIDER_FREE
                                    enginePref = LiveSubtitleEngine.PREF_CLOUD
                                    cloudHint = true to "已一键启用免费公益云端（SenseVoice CPU 优先 + GPU 限额兜底，零配置低发热）"
                                },
                        ) {
                            Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("免费公益云端", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "免配置即用 · 仅发人声",
                                    fontSize = 9.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        val isCustom = cloudProvider == LiveSubtitleEngine.CLOUD_PROVIDER_CUSTOM
                        Surface(
                            color = if (isCustom) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(
                                1.dp,
                                if (isCustom) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    cloudProvider = LiveSubtitleEngine.CLOUD_PROVIDER_CUSTOM
                                    enginePref = LiveSubtitleEngine.PREF_CLOUD
                                    cloudHint = null
                                },
                        ) {
                            Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = if (cloudEndpointSaved.isNotBlank()) "自建后端(已配)" else "自建后端接口",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "独享 /api/subtitle 服务",
                                    fontSize = 9.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    if (cloudProvider == LiveSubtitleEngine.CLOUD_PROVIDER_CUSTOM) {
                        OutlinedTextField(
                            value = cloudEndpointInput,
                            onValueChange = { cloudEndpointInput = it },
                            label = { Text("https://你的后端域名（无需填密钥）", fontSize = 10.5.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Button(
                                onClick = {
                                    val clean = cloudEndpointInput.trim().trimEnd('/')
                                    if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
                                        cloudHint = false to "地址格式无效，请以 http:// 或 https:// 开头"
                                    } else {
                                        cloudEndpointSaved = clean
                                        cloudEndpointInput = clean
                                        cloudProvider = LiveSubtitleEngine.CLOUD_PROVIDER_CUSTOM
                                        enginePref = LiveSubtitleEngine.PREF_CLOUD
                                        cloudHint = true to "已保存自建后端地址，点击底部「应用」后生效"
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp),
                            ) {
                                Text("保存", fontSize = 11.sp)
                            }
                            OutlinedButton(
                                enabled = !cloudTesting,
                                onClick = {
                                    val cand = (cloudEndpointInput.trim().ifBlank { cloudEndpointSaved }).trimEnd('/')
                                    if (!cand.startsWith("http://", ignoreCase = true) && !cand.startsWith("https://", ignoreCase = true)) {
                                        cloudHint = false to "请先填入有效后端地址再测速"
                                    } else {
                                        cloudTesting = true
                                        cloudHint = null
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                val t0 = System.currentTimeMillis()
                                                var conn: HttpURLConnection? = null
                                                try {
                                                    val useProxy = NativeStore.loadSnapshot(context).proxyConfig.enabled
                                                    conn = ProxyRouter.openConnection(URL("$cand/api/subtitle/translate-ja"), useProxy)
                                                    conn.requestMethod = "POST"
                                                    conn.connectTimeout = 6000
                                                    conn.readTimeout = 6500
                                                    conn.doOutput = true
                                                    conn.setRequestProperty("Content-Type", "application/json")
                                                    conn.outputStream.use { os ->
                                                        os.write("{\"text\":\"テスト\"}".toByteArray(Charsets.UTF_8))
                                                    }
                                                    val code = conn.responseCode
                                                    val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                                                    if (code !in 200..299) {
                                                        false to "后端响应异常 (HTTP $code · ${elapsed}ms)"
                                                    } else {
                                                        val body = conn.inputStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                                                        val zh = try { JSONObject(body).optString("zh", "") } catch (_: Throwable) { "" }
                                                        true to "连接正常 (${elapsed}ms${if (zh.isNotBlank()) " · 译文「$zh」" else ""})"
                                                    }
                                                } catch (_: Throwable) {
                                                    false to "无法连接该后端地址，请检查域名与网络或使用免费公益云端"
                                                } finally {
                                                    try { conn?.disconnect() } catch (_: Throwable) {}
                                                }
                                            }
                                            cloudTesting = false
                                            cloudHint = res
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp),
                            ) {
                                Text(if (cloudTesting) "测速中..." else "测速", fontSize = 11.sp)
                            }
                            if (cloudEndpointSaved.isNotBlank() || cloudEndpointInput.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        cloudEndpointSaved = ""
                                        cloudEndpointInput = ""
                                        cloudProvider = LiveSubtitleEngine.CLOUD_PROVIDER_FREE
                                        cloudHint = true to "已清空自建后端地址，已自动切回免费公益云端"
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Text("清空", fontSize = 11.sp)
                                }
                            }
                        }
                    }

                    val hint = cloudHint
                    if (hint != null) {
                        Surface(
                            color = if (hint.first) {
                                StreamForgeColors.ReadyGreen.copy(alpha = 0.14f)
                            } else {
                                StreamForgeColors.WarnAmber.copy(alpha = 0.16f)
                            },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = hint.second,
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(8.dp),
                            )
                        }
                    }
                }
            }

            if (snapshot.sherpaDownloading) {
                DownloadProgressCard(
                    title = snapshot.sherpaStatus.ifBlank { "正在下载 SenseVoice (${snapshot.sherpaProgress}%)" },
                    progress = snapshot.sherpaProgress,
                    accentColor = MaterialTheme.colorScheme.secondary,
                    onCancel = { SherpaLocalRecognizer.cancelDownload(context) },
                )
            }
            if (snapshot.openAsrDownloading) {
                DownloadProgressCard(
                    title = snapshot.openAsrStatus.ifBlank { "正在下载 OpenASR (${snapshot.openAsrProgress}%)" },
                    progress = snapshot.openAsrProgress,
                    accentColor = MaterialTheme.colorScheme.tertiary,
                    onCancel = { OpenAsrLocalRecognizer.cancelDownload(context) },
                )
            }
            if (snapshot.tinyDownloading) {
                DownloadProgressCard(
                    title = snapshot.tinyStatus.ifBlank { "正在下载 TinyASR (${snapshot.tinyProgress}%)" },
                    progress = snapshot.tinyProgress,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onCancel = { TinyAsrLocalRecognizer.cancelDownload(context) },
                )
            }

            // 1. 5-Engine Selector & Active Model Card
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "本地离线模型",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        modelTabs.forEach { (id, label, ready) ->
                            val selected = selectedModel == id
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    selectedModel = id
                                    confirmDeleteKey = ""
                                },
                                label = { Text(label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(
                                                when {
                                                    ready -> StreamForgeColors.ReadyGreen
                                                    selected -> StreamForgeColors.WarnAmber
                                                    else -> StreamForgeColors.MutedSlate
                                                }
                                            ),
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                modifier = Modifier.height(30.dp),
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    when (selectedModel) {
                        LiveSubtitleEngine.LOCAL_MODEL_OPENASR -> {
                            OpenAsrDetailSection(
                                snapshot = snapshot,
                                selectedQuant = selectedQuant,
                                confirmDeleteKey = confirmDeleteKey,
                                onSelectQuant = {
                                    selectedQuant = it
                                    confirmDeleteKey = ""
                                },
                                onDownload = { quant ->
                                    OpenAsrLocalRecognizer.startModelDownload(context, quant)
                                },
                                onDelete = { quant ->
                                    val key = "openasr-$quant"
                                    if (confirmDeleteKey == key) {
                                        OpenAsrLocalRecognizer.deleteModel(context, quant)
                                        FloatingPipService.notifySubtitleModelChangedStatic()
                                        confirmDeleteKey = ""
                                    } else {
                                        confirmDeleteKey = key
                                    }
                                },
                            )
                        }

                        LiveSubtitleEngine.LOCAL_MODEL_TINYASR -> {
                            TinyAsrDetailSection(
                                snapshot = snapshot,
                                confirmDeleteKey = confirmDeleteKey,
                                onDownload = { TinyAsrLocalRecognizer.startModelDownload(context) },
                                onDelete = {
                                    if (confirmDeleteKey == "tinyasr") {
                                        TinyAsrLocalRecognizer.deleteModel(context)
                                        FloatingPipService.notifySubtitleModelChangedStatic()
                                        confirmDeleteKey = ""
                                    } else {
                                        confirmDeleteKey = "tinyasr"
                                    }
                                },
                            )
                        }

                        else -> {
                            val isAnime = selectedModel == LiveSubtitleEngine.LOCAL_MODEL_SENSEVOICE_ANIME_JA
                            val isStreaming = selectedModel == LiveSubtitleEngine.LOCAL_MODEL_STREAMING_SENSEVOICE
                            val variant = if (isAnime) {
                                SherpaLocalRecognizer.VARIANT_ANIME_JA
                            } else {
                                SherpaLocalRecognizer.VARIANT_OFFICIAL
                            }
                            SherpaDetailSection(
                                isAnime = isAnime,
                                isStreaming = isStreaming,
                                snapshot = snapshot,
                                selectedPrecision = selectedPrecision,
                                confirmDeleteKey = confirmDeleteKey,
                                animeCustomUrl = animeCustomUrl,
                                onAnimeCustomUrlChange = { url ->
                                    animeCustomUrl = url
                                    asrPrefs.edit().putString("anime_custom_url", url.trim()).apply()
                                },
                                onSelectPrecision = {
                                    selectedPrecision = it
                                    confirmDeleteKey = ""
                                },
                                onDownload = { precision ->
                                    val customUrl = if (isAnime) animeCustomUrl.trim() else ""
                                    SherpaLocalRecognizer.startModelDownload(
                                        context,
                                        precision,
                                        variant,
                                        customUrl,
                                        githubRepo,
                                    )
                                },
                                onDelete = { precision ->
                                    val key = "sherpa-$variant-$precision"
                                    if (confirmDeleteKey == key) {
                                        SherpaLocalRecognizer.deleteModel(context, precision, variant)
                                        FloatingPipService.notifySubtitleModelChangedStatic()
                                        confirmDeleteKey = ""
                                    } else {
                                        confirmDeleteKey = key
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // 2. Recognition Language, VAD & Sync Strategy Card
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        text = "语种与抗噪策略",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )

                    Text(
                        text = "识别语种",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            "ja" to "日语",
                            "zh" to "中文",
                            "yue" to "粤语",
                            "en" to "英语",
                            "ko" to "韩语",
                            "auto" to "自动",
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = selectedLanguage == id,
                                onClick = { selectedLanguage = id },
                                label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                                modifier = Modifier.height(30.dp),
                            )
                        }
                    }

                    Text(
                        text = "人声检测（VAD）",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            LiveSubtitleEngine.VAD_MODE_STANDARD to "标准",
                            LiveSubtitleEngine.VAD_MODE_ANIME_BGM to "动漫抗BGM",
                            LiveSubtitleEngine.VAD_MODE_SENSITIVE to "高灵敏",
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = selectedVadMode == id,
                                onClick = { selectedVadMode = id },
                                label = { Text(label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp),
                            )
                        }
                    }

                    Text(
                        text = "音画同步策略",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            LiveSubtitleEngine.SYNC_STRATEGY_AUTO to "自动匹配",
                            LiveSubtitleEngine.SYNC_STRATEGY_LOW_LATENCY to "低延迟",
                            LiveSubtitleEngine.SYNC_STRATEGY_BALANCED to "均衡",
                            LiveSubtitleEngine.SYNC_STRATEGY_HIGH_ACCURACY to "高精度",
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = selectedSyncStrategy == id,
                                onClick = { selectedSyncStrategy = id },
                                label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                                modifier = Modifier.height(30.dp),
                            )
                        }
                    }
                }
            }

            // 2.5 Advanced ASR Inference & Streaming Tuning Card
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "高级推理与流式调优",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "逆文本规范化（ITN）",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "开启后自动保留标点符号与阿拉伯数字",
                                fontSize = 9.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = asrUseItn,
                            onCheckedChange = { asrUseItn = it },
                            modifier = Modifier.scale(0.85f),
                        )
                    }

                    Text(
                        text = "TinyASR 解码模式",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            TinyAsrLocalRecognizer.DECODE_FAST to "极速",
                            TinyAsrLocalRecognizer.DECODE_BALANCED to "均衡",
                            TinyAsrLocalRecognizer.DECODE_ACCURATE to "精确",
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = tinyDecodeMode == id,
                                onClick = { tinyDecodeMode = id },
                                label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp),
                            )
                        }
                    }

                    Text(
                        text = "推理线程数（0=自动）",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(0 to "自动", 1 to "1核", 2 to "2核", 4 to "4核", 6 to "6核").forEach { (n, label) ->
                            FilterChip(
                                selected = asrThreads == n,
                                onClick = { asrThreads = n },
                                label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                                modifier = Modifier.height(30.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "流式分片时长",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "${streamingChunkMs}ms",
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = streamingChunkMs.toFloat(),
                        onValueChange = { raw ->
                            streamingChunkMs = LiveSubtitleEngine.clampStreamingChunkMs(
                                (raw / 100f).roundToInt() * 100
                            )
                        },
                        valueRange = 600f..1600f,
                        steps = 9,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "流式重叠时长",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "${streamingOverlapMs}ms",
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = streamingOverlapMs.toFloat(),
                        onValueChange = { raw ->
                            streamingOverlapMs = LiveSubtitleEngine.clampStreamingOverlapMs(
                                (raw / 40f).roundToInt() * 40
                            )
                        },
                        valueRange = 160f..520f,
                        steps = 8,
                    )
                }
            }

            // 3. Lip-Sync Offset Card
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "唇音同步偏移",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = formatOffsetLabel(syncOffsetMs),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }

                    Slider(
                        value = syncOffsetMs.toFloat(),
                        onValueChange = { raw ->
                            syncOffsetMs = ((raw / 100f).roundToInt() * 100).coerceIn(-2000, 2000)
                        },
                        valueRange = -2000f..2000f,
                        steps = 39,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.secondary,
                            activeTrackColor = MaterialTheme.colorScheme.secondary,
                        ),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(
                            onClick = { syncOffsetMs = (syncOffsetMs - 200).coerceAtLeast(-2000) },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp),
                        ) {
                            Text("-0.2s", fontSize = 11.sp)
                        }
                        FilledTonalButton(
                            onClick = { syncOffsetMs = 0 },
                            enabled = syncOffsetMs != 0,
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp),
                        ) {
                            Text("归零", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { syncOffsetMs = (syncOffsetMs + 200).coerceAtMost(2000) },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp),
                        ) {
                            Text("+0.2s", fontSize = 11.sp)
                        }
                    }
                }
            }

            // 4. Native Engine Readiness Summary Card
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "原生推理引擎",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    RuntimeStatusRow(
                        name = "Sherpa-ONNX",
                        ready = snapshot.sherpaAvailable,
                        detail = if (snapshot.sherpaAvailable) {
                            buildString {
                                append("已内置")
                                if (snapshot.sherpaProvider.isNotBlank() && snapshot.sherpaThreads > 0) {
                                    append(" · ${snapshot.sherpaProvider.uppercase()}×${snapshot.sherpaThreads}")
                                }
                                if (snapshot.sherpaInferMs > 0) {
                                    append(" · ${snapshot.sherpaInferMs}ms")
                                }
                            }
                        } else {
                            "未内置"
                        },
                    )
                    RuntimeStatusRow(
                        name = "OpenASR Rust (arm64)",
                        ready = snapshot.openAsrAvailable,
                        detail = if (snapshot.openAsrAvailable) {
                            buildString {
                                append("已内置")
                                if (snapshot.openAsrArch.isNotBlank() && snapshot.openAsrThreads > 0) {
                                    append(" · ${snapshot.openAsrArch}×${snapshot.openAsrThreads}")
                                }
                                if (snapshot.openAsrInferMs > 0) {
                                    append(" · ${snapshot.openAsrInferMs}ms")
                                }
                            }
                        } else {
                            "未加载"
                        },
                    )
                    RuntimeStatusRow(
                        name = "TinyASR Rust (INT4)",
                        ready = snapshot.tinyAvailable,
                        detail = if (snapshot.tinyAvailable) {
                            buildString {
                                append("已内置")
                                if (snapshot.tinyArch.isNotBlank() && snapshot.tinyThreads > 0) {
                                    append(" · ${snapshot.tinyArch}×${snapshot.tinyThreads}")
                                }
                                if (snapshot.tinyInferMs > 0) {
                                    append(" · ${snapshot.tinyInferMs}ms")
                                }
                            }
                        } else {
                            "未内置"
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun DownloadProgressCard(
    title: String,
    progress: Int,
    accentColor: Color,
    onCancel: () -> Unit,
) {
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = onCancel) {
                    Text("取消", color = MaterialTheme.colorScheme.error)
                }
            }
            LinearProgressIndicator(
                progress = { (progress.coerceIn(0, 100)) / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = accentColor,
                trackColor = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SherpaDetailSection(
    isAnime: Boolean,
    isStreaming: Boolean,
    snapshot: NativeAsrSnapshot,
    selectedPrecision: String,
    confirmDeleteKey: String,
    animeCustomUrl: String = "",
    onAnimeCustomUrlChange: (String) -> Unit = {},
    onSelectPrecision: (String) -> Unit,
    onDownload: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val isFp32 = selectedPrecision == SherpaLocalRecognizer.PRECISION_FP32
    val ready = if (isAnime) {
        if (isFp32) snapshot.animeFp32Ready else snapshot.animeInt8Ready
    } else {
        if (isFp32) snapshot.sherpaFp32Ready else snapshot.sherpaInt8Ready
    }
    val sizeMb = if (isAnime) {
        if (isFp32) snapshot.animeFp32Mb else snapshot.animeInt8Mb
    } else {
        if (isFp32) snapshot.sherpaFp32Mb else snapshot.sherpaInt8Mb
    }
    val variant = if (isAnime) SherpaLocalRecognizer.VARIANT_ANIME_JA else SherpaLocalRecognizer.VARIANT_OFFICIAL
    val delKey = "sherpa-$variant-$selectedPrecision"

    Text(
        text = when {
            isAnime -> "Anime-JA 动漫声优微调版，自动联动抗 BGM 语音检测，高音/语速快场景更准。"
            isStreaming -> "滑窗重叠流式 SenseVoice（复用原版权重），出字最快、跟嘴最紧。"
            else -> "官方 SenseVoice 多语模型，MLAS INT8 / XNNPACK FP32 内存池零抖动，稳健首选。"
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        listOf(
            SherpaLocalRecognizer.PRECISION_INT8 to "INT8 228M",
            SherpaLocalRecognizer.PRECISION_FP32 to "FP32 894M",
        ).forEach { (id, label) ->
            FilterChip(
                selected = selectedPrecision == id,
                onClick = { onSelectPrecision(id) },
                label = { Text(label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp),
            )
        }
    }

    if (isAnime) {
        OutlinedTextField(
            value = animeCustomUrl,
            onValueChange = onAnimeCustomUrlChange,
            label = { Text("自定义 Anime-JA ONNX 下载直链（可选）", fontSize = 11.sp) },
            placeholder = { Text("留空则自动从绑定仓库 Releases 拉取", fontSize = 10.5.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            textStyle = LocalTextStyle.current.copy(fontSize = 11.5.sp),
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (ready) "已就绪 · ${sizeMb} MB" else "未下载",
            fontSize = 11.sp,
            color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (ready) {
            OutlinedButton(
                onClick = { onDelete(selectedPrecision) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = if (confirmDeleteKey == delKey) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ),
            ) {
                Text(if (confirmDeleteKey == delKey) "确认删除" else "清理模型", fontSize = 11.sp)
            }
        } else if (!snapshot.sherpaDownloading && snapshot.sherpaAvailable) {
            Button(
                onClick = { onDownload(selectedPrecision) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
            ) {
                Text("下载 ${selectedPrecision.uppercase()}", fontSize = 11.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenAsrDetailSection(
    snapshot: NativeAsrSnapshot,
    selectedQuant: String,
    confirmDeleteKey: String,
    onSelectQuant: (String) -> Unit,
    onDownload: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val ready = when (selectedQuant) {
        OpenAsrLocalRecognizer.QUANT_FP16 -> snapshot.openAsrFp16Ready
        OpenAsrLocalRecognizer.QUANT_Q8_0 -> snapshot.openAsrQ8Ready
        else -> snapshot.openAsrQ4Ready
    }
    val sizeMb = when (selectedQuant) {
        OpenAsrLocalRecognizer.QUANT_FP16 -> snapshot.openAsrFp16Mb
        OpenAsrLocalRecognizer.QUANT_Q8_0 -> snapshot.openAsrQ8Mb
        else -> snapshot.openAsrQ4Mb
    }
    val delKey = "openasr-$selectedQuant"

    Text(
        text = "OpenASR 原生量化包，支持 Q4_K (130MB) / Q8_0 (241MB) / FP16 (448MB) 三档体积与精度。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        listOf(
            OpenAsrLocalRecognizer.QUANT_Q4_K to "Q4_K 130M",
            OpenAsrLocalRecognizer.QUANT_Q8_0 to "Q8_0 241M",
            OpenAsrLocalRecognizer.QUANT_FP16 to "FP16 448M",
        ).forEach { (id, label) ->
            FilterChip(
                selected = selectedQuant == id,
                onClick = { onSelectQuant(id) },
                label = { Text(label, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp),
            )
        }
    }

    Surface(
        color = if (snapshot.openAsrAvailable) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
        },
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = if (snapshot.openAsrAvailable) {
                    "已内置 OpenASR arm64 原生推理库，下载任意量化包即可离线直连推理。"
                } else {
                    "当前设备/APK 未内置 OpenASR arm64 原生库，启用时将自动回退 SenseVoice ONNX。"
                },
                fontSize = 10.5.sp,
                lineHeight = 14.5.sp,
                color = if (snapshot.openAsrAvailable) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onTertiaryContainer
                },
            )
            if (!snapshot.openAsrAvailable && snapshot.openAsrLoadError.isNotBlank()) {
                Text(
                    text = "诊断: ${snapshot.openAsrLoadError}",
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (ready) {
                "${if (snapshot.openAsrAvailable) "已就绪" else "已缓存"} · ${sizeMb} MB"
            } else {
                "未下载"
            },
            fontSize = 11.sp,
            color = if (ready && snapshot.openAsrAvailable) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        if (ready) {
            OutlinedButton(
                onClick = { onDelete(selectedQuant) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = if (confirmDeleteKey == delKey) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ),
            ) {
                Text(if (confirmDeleteKey == delKey) "确认删除" else "清理模型", fontSize = 11.sp)
            }
        } else if (!snapshot.openAsrDownloading) {
            Button(
                onClick = { onDownload(selectedQuant) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
            ) {
                Text("下载 ${selectedQuant.uppercase()}", fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun TinyAsrDetailSection(
    snapshot: NativeAsrSnapshot,
    confirmDeleteKey: String,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    Text(
        text = "Telegram 开源超轻 INT4 模型（仅 39MB，约 45MB 内存占用），低内存极速推理。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (snapshot.tinyReady) {
                "${if (snapshot.tinyAvailable) "已就绪" else "已缓存"} · ${snapshot.tinyMb} MB"
            } else {
                "未下载"
            },
            fontSize = 11.sp,
            color = if (snapshot.tinyReady && snapshot.tinyAvailable) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        if (snapshot.tinyReady) {
            OutlinedButton(
                onClick = onDelete,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = if (confirmDeleteKey == "tinyasr") {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ),
            ) {
                Text(if (confirmDeleteKey == "tinyasr") "确认删除" else "清理模型", fontSize = 11.sp)
            }
        } else if (!snapshot.tinyDownloading) {
            Button(
                onClick = onDownload,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
            ) {
                Text("下载 INT4", fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun RuntimeStatusRow(
    name: String,
    ready: Boolean,
    detail: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (ready) StreamForgeColors.ReadyGreen else StreamForgeColors.WarnAmber),
            )
            Text(
                text = name,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
            )
        }
        Text(
            text = detail,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatOffsetLabel(offsetMs: Int): String {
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
