package com.streamforge.cloudstream

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.core.content.FileProvider
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private enum class NativeTab(val label: String) {
    EXTRACTOR("提取工坊"),
    MEMORY("记忆库"),
    REPO("仓库"),
    GITHUB("GitHub"),
}

private data class NativeVodSearchSessionState(
    val keyword: String = "",
    val statusOk: Boolean = false,
    val statusMessage: String = "",
    val cacheBadgeText: String = "",
    val resultItems: List<NativeVodSearchItem> = emptyList(),
    val categories: List<NativeVodCategory> = emptyList(),
    val searchDirs: List<String> = emptyList(),
    val selectedTypeId: String = "",
    val selectedCatalogUrl: String = "",
    val activeSearchTemplate: String = "",
    val currentPage: Int = 1,
    val pageCount: Int = 1,
    val totalCount: Int = 0,
    val hasSearched: Boolean = false,
    val expandedKey: String? = null,
    val selectedLineIndex: Int = 0,
    val directStreamOnly: Boolean = false,
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0,
)

private fun emptySnapshot(): NativeAppSnapshot {
    return NativeAppSnapshot(
        workspaces = emptyList(),
        activeWorkspaceId = "",
        watchHistory = emptyList(),
        tagColorMap = emptyMap(),
        memoryRecords = emptyList(),
        proxyConfig = NativeProxyConfig(),
        updateRepo = "",
        lastSyncedAtMs = 0L,
    )
}

/**
 * Pure Kotlin + Jetpack Compose zero-WebView main shell (Phase 3).
 * Preserves the exact original TopBar, app icon, light Slate/Blue/Violet palette,
 * 4-tab layout, and Lucide vector icons while delivering full native diagnostics,
 * SOCKS5 handshake testing, GitHub release check, site/history editors,
 * precomputed searchBlob filtering, ThreadLocal date formatters, and
 * two-tier LRU poster caching with negative failure TTL.
 */
class NativeMainActivity : ComponentActivity() {

    private val incomingExternalUrlState = mutableStateOf<Pair<Long, String>?>(null)

    private fun extractIncomingHttpUrl(intent: Intent?): String? {
        if (intent == null) return null
        val action = intent.action ?: return null
        val candidate = when (action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        }?.trim() ?: return null
        val idx = candidate.indexOf("http://", ignoreCase = true)
            .takeIf { it >= 0 }
            ?: candidate.indexOf("https://", ignoreCase = true)
        if (idx < 0) return null
        val slice = candidate.substring(idx)
        val end = slice.indexOfFirst { it.isWhitespace() || it == '"' || it == '\'' || it == '>' }
        val url = (if (end >= 0) slice.substring(0, end) else slice).trim()
        return url.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StreamForgeLightColors.initFromContext(this)
        applyLightSystemBars(this)
        CrashLogManager.install(this)
        ProxyRouter.init(this)
        LocalMediaProxy.getInstance().bindContext(applicationContext)
        NativeStore.bindAppContext(applicationContext)

        extractIncomingHttpUrl(intent)?.let { url ->
            incomingExternalUrlState.value = System.nanoTime() to url
        }

        setContent {
            StreamForgeLightTheme {
                NativeMainShell(
                    incomingExternalUrl = incomingExternalUrlState.value,
                    onConsumeIncomingUrl = { incomingExternalUrlState.value = null },
                    onOpenInAppBrowser = { url ->
                        val target = url.trim().ifBlank { "https://example.com" }
                        val intent = Intent(this, InAppBrowserActivity::class.java).apply {
                            putExtra(InAppBrowserActivity.EXTRA_URL, target)
                        }
                        startActivity(intent)
                    },
                    onBackToWebShell = {
                        val intent = Intent(this, MainActivity::class.java).apply {
                            putExtra(LaunchRouterActivity.EXTRA_FORCE_WEB, true)
                            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                        startActivity(intent)
                        finish()
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingHttpUrl(intent)?.let { url ->
            incomingExternalUrlState.value = System.nanoTime() to url
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        NativePosterLoader.trimMemory(level)
    }
}

@Composable
private fun NativeMainShell(
    incomingExternalUrl: Pair<Long, String>?,
    onConsumeIncomingUrl: () -> Unit,
    onOpenInAppBrowser: (url: String) -> Unit,
    onBackToWebShell: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var snapshot by remember { mutableStateOf(NativeStore.getCachedSnapshot() ?: emptySnapshot()) }
    var prefilledQuickUrl by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var activeTab by rememberSaveable { mutableStateOf(NativeTab.EXTRACTOR) }
    var showProxyDialog by remember { mutableStateOf(false) }
    var showCrashLogsDialog by remember { mutableStateOf(false) }
    var showDebugLogsDialog by remember { mutableStateOf(false) }
    var showAddSiteDialog by remember { mutableStateOf(false) }
    var showAddWorkspaceDialog by remember { mutableStateOf(false) }
    var crashLogsTick by remember { mutableStateOf(0) }
    var posterCacheTick by remember { mutableStateOf(0) }
    var showPosterCodecDialog by remember { mutableStateOf(false) }
    var isCheckingRelease by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    var showClearMemoryConfirm by remember { mutableStateOf(false) }
    var editingSitePair by remember { mutableStateOf<Pair<String, NativeSiteItem>?>(null) }
    var editingWorkspace by remember { mutableStateOf<NativeWorkspaceItem?>(null) }
    var editingHistoryKey by remember { mutableStateOf<String?>(null) }
    var isProbingUrl by remember { mutableStateOf(false) }
    var probeResult by remember { mutableStateOf<NativeProbeResult?>(null) }
    var vodSearchSite by remember { mutableStateOf<NativeSiteItem?>(null) }
    var savedVodSearchSiteId by rememberSaveable { mutableStateOf<String?>(null) }
    var showAggregateSearchDialog by rememberSaveable { mutableStateOf(false) }
    val vodSearchSessions = remember { mutableStateMapOf<String, NativeVodSearchSessionState>() }
    var browserReturnTick by remember { mutableIntStateOf(0) }
    var showImportSourcesDialog by remember { mutableStateOf(false) }
    var showBatchProbeDialog by remember { mutableStateOf(false) }
    var showPruneDisabledConfirm by remember { mutableStateOf(false) }
    var isCloudSyncing by remember { mutableStateOf(false) }
    var publishingWorkspaceId by remember { mutableStateOf<String?>(null) }
    var cloudSyncTick by remember { mutableStateOf(0) }
    var cloudSyncStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var preferNativeStart by remember { mutableStateOf(false) }
    var releaseResult by remember { mutableStateOf<NativeReleaseCheckResult?>(null) }
    var jsonPreviewTitle by remember { mutableStateOf<String?>(null) }
    var jsonPreviewBody by remember { mutableStateOf("") }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    var pendingExportZipBytes by remember { mutableStateOf<ByteArray?>(null) }
    var showAutoPipelineDialog by remember { mutableStateOf(false) }
    var autoPipelineInitialUrl by remember { mutableStateOf("") }
    var showVerifyQueueDialog by remember { mutableStateOf(false) }
    var detailVodPair by remember { mutableStateOf<Pair<NativeVodSearchItem, Boolean>?>(null) }
    var codegenWorkspace by remember { mutableStateOf<NativeWorkspaceItem?>(null) }
    var startupUpdateResult by remember { mutableStateOf<NativeReleaseCheckResult?>(null) }
    var showSelectiveBackupDialog by remember { mutableStateOf(false) }
    var editingMemoryRecord by remember { mutableStateOf<NativeMemoryItem?>(null) }
    var showKeystoreDialog by remember { mutableStateOf(false) }
    var showGestureMemoryDialog by remember { mutableStateOf(false) }
    var showSmartBrainDialog by remember { mutableStateOf(false) }
    var deepDebugPair by remember { mutableStateOf<Pair<String, NativeSiteItem>?>(null) }
    var showSilentSniffDialog by remember { mutableStateOf(false) }
    var pendingImportZipPair by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var gitHubPublishTargetWs by remember { mutableStateOf<NativeWorkspaceItem?>(null) }
    var showGitHubPublishModal by remember { mutableStateOf(false) }
    var qrCodeDialogPair by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showManualExtractorLab by remember { mutableStateOf(false) }
    var pendingBrowserCaptureCallback by remember { mutableStateOf<((NativeBrowserCaptureResult?) -> Unit)?>(null) }

    val density = LocalDensity.current
    var topBarBottomDp by remember { mutableFloatStateOf(96f) }
    var youtubeSession by remember { mutableStateOf<NativeYoutubePlayerSession?>(null) }
    var activePlaybackHistoryKey by remember { mutableStateOf<String?>(null) }
    var activePlaybackDurationMs by remember { mutableStateOf(0L) }
    var playerPrefs by remember { mutableStateOf(NativePlayerPrefs()) }
    var playlistSummaryMap by remember { mutableStateOf<Map<String, Pair<Int, Int>>>(emptyMap()) }
    var favorites by remember { mutableStateOf<List<NativeFavoriteItem>>(emptyList()) }

    // YouTube-style auto-minimize when navigating away from the player's origin tab
    LaunchedEffect(activeTab) {
        val cur = youtubeSession
        if (cur != null && !cur.minimized && activeTab.name != cur.originTabName) {
            youtubeSession = cur.copy(minimized = true)
        }
    }
    val favoriteKeySet = remember(favorites) {
        val set = HashSet<String>(favorites.size * 2)
        for (f in favorites) {
            set.add(f.key)
            set.add(NativeStore.resolveFavoriteKey(f.title, f.siteName))
        }
        set
    }

    fun applyPlayerPrefs(intent: Intent, prefs: NativePlayerPrefs) {
        intent.putExtra(NativeComposePlayerActivity.EXTRA_SUBTITLE_ENABLED, prefs.subtitleEnabled)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_SUBTITLE_MODE, prefs.subtitleMode)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_SUBTITLE_FONT_SIZE, prefs.subtitleFontSize)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_KARAOKE_ENABLED, prefs.karaokeEnabled)
        if (prefs.localModel.isNotBlank()) {
            intent.putExtra(NativeComposePlayerActivity.EXTRA_MODEL, prefs.localModel)
        }
        intent.putExtra(NativeComposePlayerActivity.EXTRA_ENGINE_PREF, prefs.enginePref)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_CLOUD_PROVIDER, prefs.cloudProvider)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_CLOUD_ENDPOINT, prefs.cloudEndpoint)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_TINY_DECODE_MODE, prefs.tinyAsrDecodeMode)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_ASR_USE_ITN, prefs.asrUseItn)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_ASR_THREADS, prefs.asrThreads)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_STREAMING_CHUNK_MS, prefs.streamingChunkMs)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_STREAMING_OVERLAP_MS, prefs.streamingOverlapMs)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_ASR_LANGUAGE, prefs.asrLanguage)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_VAD_MODE, prefs.vadMode)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_SYNC_OFFSET_MS, prefs.syncOffsetMs)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_PLAYBACK_SPEED, prefs.playbackSpeed)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_ASPECT_MODE, prefs.aspectMode)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_INTRO_SKIP_SEC, prefs.introSkipSec)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_PRECISION, prefs.precision)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_OPENASR_QUANT, prefs.openAsrQuant)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_SYNC_STRATEGY, prefs.syncStrategy)
    }

    LaunchedEffect(Unit) {
        var pref = false
        var pPrefs = NativePlayerPrefs()
        var loaded = snapshot
        var pMap: Map<String, Pair<Int, Int>> = emptyMap()
        var favs: List<NativeFavoriteItem> = emptyList()
        withContext(Dispatchers.IO) {
            pref = NativeStore.isPreferNativeStart(context)
            pPrefs = NativeStore.getPlayerPrefs(context)
            loaded = NativeStore.loadSnapshot(context, forceReload = true)
            pMap = NativeStore.getSavedPlaylistSummaryMap(context)
            favs = NativeStore.getFavorites(context)
        }
        preferNativeStart = pref
        playerPrefs = pPrefs
        snapshot = loaded
        playlistSummaryMap = pMap
        favorites = favs
        val apkCleaned = withContext(Dispatchers.IO) {
            NativeStore.runStartupApkCleanup(context)
        }
        if (apkCleaned.second > 0L) {
            Toast.makeText(
                context,
                "已自动清理安装包缓存，释放 ${NativeStore.formatBytes(apkCleaned.second)}",
                Toast.LENGTH_SHORT,
            ).show()
        }
        if (loaded.updateRepo.isNotBlank() && NativeStore.isAutoUpdateCheckEnabled(context)) {
            val autoUpdate = withContext(Dispatchers.IO) {
                try {
                    val curVer = CrashLogManager.getAppVersion(context).ifBlank { "1.0.0" }
                    val curBuildCode = NativeStore.getInstalledVersionCode(context)
                    val res = NativeStore.checkLatestGitHubRelease(
                        rawRepo = loaded.updateRepo,
                        currentVersion = curVer,
                        useProxy = loaded.proxyConfig.enabled,
                        currentVersionCode = curBuildCode,
                    )
                    NativeStore.recordLastUpdateCheckAtMs(context)
                    val ignored = NativeStore.getDismissedUpdateTag(context)
                    if (res.ok && res.hasUpdate && res.latestTag.isNotBlank() && res.latestTag != ignored) res else null
                } catch (_: Throwable) {
                    null
                }
            }
            if (autoUpdate != null) {
                startupUpdateResult = autoUpdate
            }
        }
    }

    // Restore vodSearchSite if Activity was recreated while returning from InAppBrowserActivity or fullscreen player
    LaunchedEffect(snapshot.workspaces, savedVodSearchSiteId) {
        val targetId = savedVodSearchSiteId
        if (vodSearchSite == null && !targetId.isNullOrBlank()) {
            val restored = snapshot.workspaces.asSequence()
                .flatMap { it.sites.asSequence() }
                .firstOrNull { it.id == targetId }
            if (restored != null) {
                vodSearchSite = restored
            }
        }
    }

    val browserCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = pendingBrowserCaptureCallback
        pendingBrowserCaptureCallback = null
        val rawData = result.data
        if (rawData != null) {
            val exitUrl = rawData.getStringExtra(InAppBrowserActivity.RESULT_URL).orEmpty().trim()
            val exitCookies = rawData.getStringExtra(InAppBrowserActivity.RESULT_COOKIES).orEmpty().trim()
            val exitUa = rawData.getStringExtra(InAppBrowserActivity.RESULT_USER_AGENT).orEmpty().trim()
            if (exitUrl.isNotEmpty() && exitCookies.isNotEmpty()) {
                NativeStore.saveEphemeralHostSession(
                    rawUrl = exitUrl,
                    cookieHeader = exitCookies,
                    userAgent = exitUa,
                )
            }
        }
        browserReturnTick++
        val captured = if (result.resultCode == Activity.RESULT_OK) {
            NativeBrowserCaptureParser.fromActivityResultIntent(rawData)
        } else {
            null
        }
        cb?.invoke(captured)
    }

    val playerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val histKey = activePlaybackHistoryKey
        val histDurMs = activePlaybackDurationMs
        activePlaybackHistoryKey = null
        activePlaybackDurationMs = 0L

        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val nextPrefs = NativePlayerPrefs(
                subtitleEnabled = data.getBooleanExtra(
                    NativeComposePlayerActivity.RESULT_SUBTITLE_ENABLED,
                    playerPrefs.subtitleEnabled,
                ),
                subtitleMode = data.getStringExtra(NativeComposePlayerActivity.RESULT_SUBTITLE_MODE)
                    ?: playerPrefs.subtitleMode,
                subtitleFontSize = data.getStringExtra(NativeComposePlayerActivity.RESULT_SUBTITLE_FONT_SIZE)
                    ?: playerPrefs.subtitleFontSize,
                karaokeEnabled = data.getBooleanExtra(
                    NativeComposePlayerActivity.RESULT_KARAOKE_ENABLED,
                    playerPrefs.karaokeEnabled,
                ),
                localModel = data.getStringExtra(NativeComposePlayerActivity.RESULT_MODEL)
                    ?: playerPrefs.localModel,
                asrLanguage = data.getStringExtra(NativeComposePlayerActivity.RESULT_ASR_LANGUAGE)
                    ?: playerPrefs.asrLanguage,
                vadMode = data.getStringExtra(NativeComposePlayerActivity.RESULT_VAD_MODE)
                    ?: playerPrefs.vadMode,
                syncOffsetMs = data.getIntExtra(
                    NativeComposePlayerActivity.RESULT_SYNC_OFFSET_MS,
                    playerPrefs.syncOffsetMs,
                ),
                playbackSpeed = data.getFloatExtra(
                    NativeComposePlayerActivity.RESULT_PLAYBACK_SPEED,
                    playerPrefs.playbackSpeed,
                ).let { if (it.isFinite()) it.coerceIn(0.5f, 2.0f) else playerPrefs.playbackSpeed },
                aspectMode = data.getStringExtra(NativeComposePlayerActivity.RESULT_ASPECT_MODE)?.takeIf {
                    it == "fit" || it == "fill" || it == "16:9" || it == "4:3"
                } ?: playerPrefs.aspectMode,
                introSkipSec = data.getIntExtra(
                    NativeComposePlayerActivity.RESULT_INTRO_SKIP_SEC,
                    playerPrefs.introSkipSec,
                ).coerceIn(15, 300),
                enginePref = data.getStringExtra(NativeComposePlayerActivity.RESULT_ENGINE_PREF)
                    ?: playerPrefs.enginePref,
                cloudProvider = data.getStringExtra(NativeComposePlayerActivity.RESULT_CLOUD_PROVIDER)
                    ?: playerPrefs.cloudProvider,
                cloudEndpoint = data.getStringExtra(NativeComposePlayerActivity.RESULT_CLOUD_ENDPOINT)
                    ?: playerPrefs.cloudEndpoint,
                tinyAsrDecodeMode = data.getStringExtra(NativeComposePlayerActivity.RESULT_TINY_DECODE_MODE)
                    ?: playerPrefs.tinyAsrDecodeMode,
                asrUseItn = data.getBooleanExtra(
                    NativeComposePlayerActivity.RESULT_ASR_USE_ITN,
                    playerPrefs.asrUseItn,
                ),
                asrThreads = data.getIntExtra(
                    NativeComposePlayerActivity.RESULT_ASR_THREADS,
                    playerPrefs.asrThreads,
                ).coerceIn(0, 6),
                streamingChunkMs = LiveSubtitleEngine.clampStreamingChunkMs(
                    data.getIntExtra(
                        NativeComposePlayerActivity.RESULT_STREAMING_CHUNK_MS,
                        playerPrefs.streamingChunkMs,
                    )
                ),
                streamingOverlapMs = LiveSubtitleEngine.clampStreamingOverlapMs(
                    data.getIntExtra(
                        NativeComposePlayerActivity.RESULT_STREAMING_OVERLAP_MS,
                        playerPrefs.streamingOverlapMs,
                    )
                ),
                precision = data.getStringExtra(NativeComposePlayerActivity.RESULT_PRECISION)
                    ?: playerPrefs.precision,
                openAsrQuant = data.getStringExtra(NativeComposePlayerActivity.RESULT_OPENASR_QUANT)
                    ?: playerPrefs.openAsrQuant,
                syncStrategy = data.getStringExtra(NativeComposePlayerActivity.RESULT_SYNC_STRATEGY)
                    ?: playerPrefs.syncStrategy,
            )
            if (nextPrefs != playerPrefs) {
                playerPrefs = nextPrefs
                scope.launch(Dispatchers.IO) {
                    NativeStore.savePlayerPrefs(context, nextPrefs)
                }
            }

            if (!histKey.isNullOrBlank()) {
                val posMs = data.getLongExtra(NativeComposePlayerActivity.RESULT_POSITION_MS, -1L)
                val returnedDurMs = data.getLongExtra(NativeComposePlayerActivity.RESULT_DURATION_MS, 0L)
                val effectiveDurMs = if (returnedDurMs > 0L) returnedDurMs else histDurMs
                val returnedEpIdx = data.getIntExtra(NativeComposePlayerActivity.RESULT_EPISODE_INDEX, -1)
                val returnedEp = data.getStringExtra(NativeComposePlayerActivity.RESULT_EPISODE_LABEL)?.trim().orEmpty()
                val returnedUrl = data.getStringExtra(NativeComposePlayerActivity.RESULT_STREAM_URL)?.trim().orEmpty()
                val returnedIsHls = if (data.hasExtra(NativeComposePlayerActivity.RESULT_IS_HLS)) {
                    data.getBooleanExtra(NativeComposePlayerActivity.RESULT_IS_HLS, false)
                } else {
                    null
                }
                if (posMs >= 0L) {
                    scope.launch {
                        val (updated, pMap) = withContext(Dispatchers.IO) {
                            if (returnedEpIdx >= 0) {
                                NativeStore.updateHistoryPlaylistIndex(context, histKey, returnedEpIdx)
                            }
                            val snap = NativeStore.updateWatchProgress(
                                context = context,
                                itemKey = histKey,
                                positionMs = posMs,
                                durationMs = effectiveDurMs,
                                episodeLabel = returnedEp,
                                streamUrl = returnedUrl,
                                isHls = returnedIsHls,
                            )
                            snap to NativeStore.getSavedPlaylistSummaryMap(context)
                        }
                        snapshot = updated
                        playlistSummaryMap = pMap
                        val activeYt = youtubeSession
                        if (activeYt != null && activeYt.historyKey == histKey) {
                            val nextStream = returnedUrl.ifBlank { activeYt.streamUrl }
                            val nextEpLabel = returnedEp.ifBlank { activeYt.episodeLabel }
                            val nextEpIndex = if (returnedEpIdx >= 0) returnedEpIdx else activeYt.episodeIndex
                            val nextTitle = if (nextEpLabel.isNotBlank() && !activeYt.baseTitle.contains(nextEpLabel)) {
                                "${activeYt.baseTitle} · $nextEpLabel"
                            } else {
                                activeYt.title
                            }
                            youtubeSession = activeYt.copy(
                                streamUrl = nextStream,
                                title = nextTitle,
                                episodeLabel = nextEpLabel,
                                episodeIndex = nextEpIndex,
                                isHls = returnedIsHls ?: activeYt.isHls,
                                startPositionMs = posMs,
                                enterNonce = System.currentTimeMillis(),
                            )
                        }
                    }
                }
            }
        }
    }

    fun openLandscapeComposePlayer(s: NativeYoutubePlayerSession, startPosMs: Long) {
        activePlaybackHistoryKey = s.historyKey.ifBlank { null }
        val savedItem = snapshot.watchHistory.firstOrNull { it.key == s.historyKey }
        activePlaybackDurationMs = ((savedItem?.durationSeconds ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L)
        val headersObj = org.json.JSONObject().apply {
            if (!s.preferNoReferer && s.referer.isNotBlank()) put("Referer", s.referer)
            if (!s.preferNoReferer && s.origin.isNotBlank()) put("Origin", s.origin)
            if (s.userAgent.isNotBlank()) put("User-Agent", s.userAgent)
            if (s.cookie.isNotBlank()) put("Cookie", s.cookie)
        }
        val headersJson = if (headersObj.length() > 0) headersObj.toString() else ""
        val intent = Intent(context, NativeComposePlayerActivity::class.java).apply {
            putExtra(NativeComposePlayerActivity.EXTRA_URL, s.streamUrl)
            putExtra(NativeComposePlayerActivity.EXTRA_TITLE, s.title.ifBlank { "原生播放" })
            putExtra(NativeComposePlayerActivity.EXTRA_BASE_TITLE, s.baseTitle.ifBlank { "原生播放" })
            putExtra(NativeComposePlayerActivity.EXTRA_PAGE_URL, s.pageUrl.ifBlank { s.detailUrl })
            putExtra(NativeComposePlayerActivity.EXTRA_USE_PROXY, s.useProxy)
            putExtra(NativeComposePlayerActivity.EXTRA_IS_HLS, s.isHls)
            putExtra(NativeComposePlayerActivity.EXTRA_PREFER_NO_REFERER, s.preferNoReferer)
            if (s.playlistJson.isNotBlank()) {
                putExtra(NativeComposePlayerActivity.EXTRA_PLAYLIST_JSON, s.playlistJson)
                putExtra(NativeComposePlayerActivity.EXTRA_EPISODE_INDEX, s.episodeIndex)
            }
            putExtra(NativeComposePlayerActivity.EXTRA_START_POSITION_MS, startPosMs.coerceAtLeast(0L))
            if (headersJson.isNotBlank()) {
                putExtra(NativeComposePlayerActivity.EXTRA_HEADERS_JSON, headersJson)
            }
            applyPlayerPrefs(this, playerPrefs)
        }
        playerLauncher.launch(intent)
    }

    fun launchPlayerWithHistory(
        title: String,
        siteName: String,
        pageUrl: String,
        streamUrl: String,
        posterUrl: String,
        episodeLabel: String,
        isHls: Boolean,
        useProxy: Boolean,
        playlistJson: String = "",
        episodeIndex: Int = -1,
        detailUrl: String = "",
        siteUrl: String = "",
        playLinesJson: String = "",
        activeLineIndex: Int = 0,
        lineName: String = "",
        plot: String = "",
        releaseDate: String = "",
        score: String = "",
        refererOverride: String = "",
        originOverride: String = "",
        userAgentOverride: String = "",
        cookieOverride: String = "",
        preferNoReferer: Boolean = false,
    ) {
        val cleanStream = streamUrl.trim()
        val cleanPageUrl = pageUrl.trim()
        val cleanDetailUrl = detailUrl.trim()
        val cleanSiteUrl = siteUrl.trim()
        if (cleanStream.isEmpty()) {
            Toast.makeText(context, "无效的播放链接", Toast.LENGTH_SHORT).show()
        } else {
            scope.launch {
                val (histKey, updatedSnap, nextPMap) = withContext(Dispatchers.IO) {
                    val rec = NativeStore.recordNativeWatchHistory(
                        context = context,
                        title = title,
                        siteName = siteName,
                        pageUrl = cleanPageUrl,
                        streamUrl = cleanStream,
                        posterUrl = posterUrl,
                        episodeLabel = episodeLabel,
                        isHls = isHls,
                        useProxy = useProxy,
                        detailUrl = cleanDetailUrl,
                        siteUrl = cleanSiteUrl,
                        plot = plot,
                        releaseDate = releaseDate,
                        score = score,
                        lineName = lineName,
                    )
                    if (playlistJson.isNotBlank() || playLinesJson.isNotBlank()) {
                        NativeStore.saveHistoryPlaylist(
                            context = context,
                            historyKey = rec.first,
                            playlistJson = playlistJson,
                            episodeIndex = episodeIndex,
                            baseTitle = title,
                            playLinesJson = playLinesJson,
                            activeLineIndex = activeLineIndex,
                        )
                    }
                    Triple(rec.first, rec.second, NativeStore.getSavedPlaylistSummaryMap(context))
                }
                snapshot = updatedSnap
                playlistSummaryMap = nextPMap
                val savedItem = updatedSnap.watchHistory.firstOrNull { it.key == histKey }
                val effectivePageUrl = cleanPageUrl.ifBlank { cleanDetailUrl }.ifBlank { savedItem?.pageUrl.orEmpty() }
                val effectiveDetailUrl = cleanDetailUrl.ifBlank { savedItem?.detailUrl.orEmpty() }.ifBlank { effectivePageUrl }
                val bestHeaders = NativeStore.resolveBestBrowserStreamHeaders(
                    streamUrl = cleanStream,
                    rawReferer = refererOverride.ifBlank { savedItem?.referer.orEmpty() },
                    rawOrigin = originOverride.ifBlank { savedItem?.origin.orEmpty() },
                    pageUrl = effectivePageUrl.ifBlank { cleanSiteUrl },
                    userAgent = userAgentOverride.ifBlank { savedItem?.userAgent.orEmpty() },
                )
                val displayTitle = if (episodeLabel.isNotBlank() && !title.contains(episodeLabel)) {
                    "$title · $episodeLabel"
                } else {
                    title
                }
                val startPosMs = ((savedItem?.currentTimeSeconds ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                youtubeSession = NativeYoutubePlayerSession(
                    historyKey = histKey,
                    title = displayTitle.ifBlank { "原生播放" },
                    baseTitle = title.ifBlank { "原生播放" },
                    siteName = siteName.ifBlank { savedItem?.siteName.orEmpty() },
                    streamUrl = cleanStream,
                    pageUrl = effectivePageUrl,
                    detailUrl = effectiveDetailUrl,
                    posterUrl = posterUrl.ifBlank { savedItem?.posterUrl.orEmpty() },
                    referer = if (preferNoReferer) "" else bestHeaders["Referer"].orEmpty(),
                    origin = if (preferNoReferer) "" else bestHeaders["Origin"].orEmpty(),
                    userAgent = bestHeaders["User-Agent"].orEmpty(),
                    cookie = cookieOverride.ifBlank { savedItem?.rawJson?.optString("cookie", "").orEmpty() },
                    isHls = isHls,
                    useProxy = useProxy,
                    startPositionMs = startPosMs,
                    episodeLabel = episodeLabel,
                    playlistJson = playlistJson,
                    episodeIndex = episodeIndex,
                    playLinesJson = playLinesJson,
                    activeLineIndex = activeLineIndex,
                    lineName = lineName.ifBlank { savedItem?.rawJson?.optString("lineName", "").orEmpty() },
                    plot = plot.ifBlank { savedItem?.rawJson?.optString("plot", "").orEmpty() },
                    releaseDate = releaseDate.ifBlank { savedItem?.rawJson?.optString("releaseDate", "").orEmpty() },
                    score = score.ifBlank { savedItem?.rawJson?.optString("score", "").orEmpty() },
                    originTabName = activeTab.name,
                    minimized = false,
                    enterNonce = System.currentTimeMillis(),
                    preferNoReferer = preferNoReferer,
                )
            }
        }
    }

    fun launchPlayableInAppBrowser(rawUrl: String) {
        val targetUrl = rawUrl.trim().ifBlank { "https://example.com" }
        if (!(targetUrl.startsWith("http://", true) || targetUrl.startsWith("https://", true))) {
            onOpenInAppBrowser(targetUrl)
            return
        }
        pendingBrowserCaptureCallback = { captured ->
            val pageUrl = captured?.url.orEmpty().ifBlank { targetUrl }
            val cookies = captured?.cookies.orEmpty()
            val ua = captured?.userAgent.orEmpty()
            if (cookies.isNotBlank()) {
                NativeStore.saveEphemeralHostSession(
                    rawUrl = pageUrl,
                    cookieHeader = cookies,
                    userAgent = ua,
                )
            }
            val streams = captured?.streams.orEmpty()
            val filteredStreams = filterFeatureCapturedStreams(streams)
            val selectableStreams = if (captured?.action == "play_stream" && streams.isNotEmpty()) {
                val chosen = streams.first()
                if (filteredStreams.any { it.url == chosen.url }) {
                    listOf(chosen) + filteredStreams.filter { it.url != chosen.url }
                } else {
                    listOf(chosen) + filteredStreams
                }
            } else {
                filteredStreams
            }
            // Preserve user's explicit selection order returned by InAppBrowserActivity (index 0 first)
            val picked = if (captured?.action == "play_stream" && selectableStreams.isNotEmpty()) {
                selectableStreams.first()
            } else {
                selectableStreams.firstOrNull { !it.deadStream && it.segmentReachable }
                    ?: selectableStreams.firstOrNull { !it.deadStream && (it.streamType.equals("hls", true) || it.streamType.equals("dash", true) || NativeStore.isHlsStreamUrl(it.url)) }
                    ?: selectableStreams.firstOrNull { !it.deadStream }
                    ?: selectableStreams.firstOrNull()
            }
            if (picked != null && picked.url.isNotBlank()) {
                val isHls = picked.streamType.equals("hls", true) || NativeStore.isHlsStreamUrl(picked.url)
                val rawRef = picked.headers.entries.firstOrNull { it.key.equals("referer", true) }?.value.orEmpty()
                val rawOrigin = picked.headers.entries.firstOrNull { it.key.equals("origin", true) }?.value.orEmpty()
                val rawUa = picked.headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value?.ifBlank { ua } ?: ua
                val rawCk = picked.headers.entries.firstOrNull { it.key.equals("cookie", true) }?.value?.ifBlank { cookies } ?: cookies
                val siteHost = NativeStore.extractHost(pageUrl)
                val badUrls = streams.map { it.url }.filter {
                    it.isNotBlank() && it != picked.url && NativeStore.isLikelyAdOrPreviewStreamUrl(it)
                }
                if (badUrls.isNotEmpty() && siteHost.isNotEmpty()) {
                    scope.launch(Dispatchers.IO) {
                        NativeStore.recordIgnoredStreamHostsInMemory(context, siteHost, badUrls, listOf(picked.url))
                    }
                }
                val orderedForPlayer = (listOf(picked) + selectableStreams.filter { it.url != picked.url }).take(8)
                val capturedLinesJson = if (orderedForPlayer.size >= 2) {
                    val eps = orderedForPlayer.mapIndexed { idx, s ->
                        val sIsHls = s.streamType.equals("hls", true) || NativeStore.isHlsStreamUrl(s.url)
                        val statusTag = when {
                            s.segmentReachable -> "已通"
                            s.probeStatus == "verified_real" -> "正片"
                            s.deadStream -> s.errorHint.ifBlank { "失效" }
                            s.errorHint.isNotBlank() -> s.errorHint
                            else -> "待确认"
                        }
                        val fmtTag = when {
                            sIsHls -> "HLS"
                            s.streamType.equals("unknown", true) || s.streamType.isBlank() -> "直链"
                            else -> s.streamType.uppercase()
                        }
                        val resTag = s.resolutionLabel.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                        val sRef = s.headers.entries.firstOrNull { it.key.equals("referer", true) }?.value.orEmpty()
                        val sOrigin = s.headers.entries.firstOrNull { it.key.equals("origin", true) }?.value.orEmpty()
                        NativeVodEpisode(
                            name = "线路${idx + 1} · $statusTag · $fmtTag$resTag",
                            url = s.url,
                            isHls = sIsHls,
                            referer = sRef,
                            origin = sOrigin,
                            preferNoReferer = s.preferNoReferer,
                        )
                    }
                    NativeStore.buildPlayLinesJson(
                        listOf(
                            NativeVodPlayLine(
                                lineName = "捕获线路",
                                episodes = eps,
                                hasDirectStream = true,
                            )
                        )
                    )
                } else ""
                val capturedPlaylistJson = if (orderedForPlayer.size >= 2) {
                    NativeStore.buildPlaylistJson(
                        orderedForPlayer.mapIndexed { idx, s ->
                            val sRef = s.headers.entries.firstOrNull { it.key.equals("referer", true) }?.value.orEmpty()
                            val sOrigin = s.headers.entries.firstOrNull { it.key.equals("origin", true) }?.value.orEmpty()
                            NativeVodEpisode(
                                name = "线路${idx + 1}",
                                url = s.url,
                                isHls = s.streamType.equals("hls", true) || NativeStore.isHlsStreamUrl(s.url),
                                referer = sRef,
                                origin = sOrigin,
                                preferNoReferer = s.preferNoReferer,
                            )
                        }
                    )
                } else ""
                val playTitle = captured?.title?.trim().orEmpty().ifBlank { siteHost.ifBlank { "内置浏览器抓流" } }
                val tipMsg = if (orderedForPlayer.size >= 2) {
                    "已捕获 ${orderedForPlayer.size} 条线路，可在播放器内切换"
                } else {
                    "已捕获播放流，正在拉起播放器"
                }
                Toast.makeText(context, tipMsg, Toast.LENGTH_SHORT).show()
                launchPlayerWithHistory(
                    title = playTitle,
                    siteName = siteHost,
                    pageUrl = pageUrl,
                    streamUrl = picked.url,
                    posterUrl = "",
                    episodeLabel = if (orderedForPlayer.size >= 2) "线路1" else "",
                    isHls = isHls,
                    useProxy = snapshot.proxyConfig.enabled,
                    playlistJson = capturedPlaylistJson,
                    episodeIndex = if (orderedForPlayer.size >= 2) 0 else -1,
                    detailUrl = pageUrl,
                    siteUrl = siteHost.takeIf { it.isNotEmpty() }?.let { "https://$it" }.orEmpty(),
                    playLinesJson = capturedLinesJson,
                    activeLineIndex = 0,
                    lineName = if (orderedForPlayer.size >= 2) "捕获线路" else "",
                    refererOverride = rawRef,
                    originOverride = rawOrigin,
                    userAgentOverride = rawUa,
                    cookieOverride = rawCk,
                    preferNoReferer = picked.preferNoReferer,
                )
            } else if (captured != null && (captured.action == "fill" || captured.action == "extract" || captured.action == "play_stream")) {
                Toast.makeText(context, "暂未捕获到可播放视频流，请在页面中点击播放器触发播放", Toast.LENGTH_SHORT).show()
                if (captured.action == "fill" || captured.action == "extract") {
                    prefilledQuickUrl = System.nanoTime() to pageUrl
                }
            }
        }
        val intent = Intent(context, InAppBrowserActivity::class.java).apply {
            putExtra(InAppBrowserActivity.EXTRA_URL, targetUrl)
            putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_PASS, false)
            putExtra(InAppBrowserActivity.EXTRA_AUTO_CAPTURE_HTML, false)
            putExtra(InAppBrowserActivity.EXTRA_VERIFY_ONLY, false)
            putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_STREAM, false)
            putExtra(InAppBrowserActivity.EXTRA_ENABLE_DIRECT_PLAY, true)
        }
        browserCaptureLauncher.launch(intent)
    }

    fun playVodEpisodeInYoutube(
        item: NativeVodSearchItem,
        episode: NativeVodEpisode,
        lineEpisodes: List<NativeVodEpisode>,
        epIndex: Int,
        useProxy: Boolean,
    ) {
        val playlistJson = NativeStore.buildPlaylistJson(lineEpisodes)
        val playLinesJson = NativeStore.buildPlayLinesJson(item.playLines)
        val matchedLineIdx = item.playLines.indexOfFirst { line ->
            line.episodes === lineEpisodes ||
                (line.episodes.size == lineEpisodes.size &&
                    line.episodes.getOrNull(epIndex)?.url == episode.url)
        }.coerceAtLeast(0)
        val matchedLineName = item.playLines.getOrNull(matchedLineIdx)?.lineName.orEmpty()
        val rawEpUrl = episode.url.trim()
        val realPlayPageUrl = rawEpUrl.takeIf { it.isNotEmpty() && !NativeStore.isDirectMediaUrl(it) }.orEmpty()
        val realDetailUrl = item.detailUrl.trim().ifBlank { realPlayPageUrl }
        val effectivePageUrl = realPlayPageUrl.ifBlank { realDetailUrl }.ifBlank { item.sourceBaseUrl.trim() }
        val effectiveSiteUrl = item.sourceBaseUrl.trim()

        if (NativeStore.isDirectMediaUrl(rawEpUrl) || NativeStore.isHlsStreamUrl(rawEpUrl)) {
            launchPlayerWithHistory(
                title = item.title,
                siteName = item.sourceSiteName,
                pageUrl = effectivePageUrl,
                streamUrl = rawEpUrl,
                posterUrl = item.posterUrl,
                episodeLabel = episode.name,
                isHls = episode.isHls || NativeStore.isHlsStreamUrl(rawEpUrl),
                useProxy = useProxy,
                playlistJson = playlistJson,
                episodeIndex = epIndex,
                detailUrl = realDetailUrl,
                siteUrl = effectiveSiteUrl,
                playLinesJson = playLinesJson,
                activeLineIndex = matchedLineIdx,
                lineName = matchedLineName,
                plot = item.plot,
                releaseDate = item.releaseDate,
                score = item.score,
                refererOverride = episode.referer,
                originOverride = episode.origin,
                preferNoReferer = episode.preferNoReferer,
            )
        } else {
            Toast.makeText(context, "正在自动解析播放流...", Toast.LENGTH_SHORT).show()
            scope.launch {
                val resolved = withContext(Dispatchers.IO) {
                    NativeStore.resolveEpisodeStreamDetail(
                        epUrl = rawEpUrl,
                        referer = episode.referer.ifBlank { realDetailUrl.ifBlank { effectiveSiteUrl } },
                        useProxy = useProxy,
                    )
                }
                if (resolved.url.isNotBlank() && (NativeStore.isDirectMediaUrl(resolved.url) || NativeStore.isHlsStreamUrl(resolved.url))) {
                    launchPlayerWithHistory(
                        title = item.title,
                        siteName = item.sourceSiteName,
                        pageUrl = effectivePageUrl,
                        streamUrl = resolved.url,
                        posterUrl = item.posterUrl,
                        episodeLabel = episode.name,
                        isHls = NativeStore.isHlsStreamUrl(resolved.url),
                        useProxy = useProxy,
                        playlistJson = playlistJson,
                        episodeIndex = epIndex,
                        detailUrl = realDetailUrl,
                        siteUrl = effectiveSiteUrl,
                        playLinesJson = playLinesJson,
                        activeLineIndex = matchedLineIdx,
                        lineName = matchedLineName,
                        plot = item.plot,
                        releaseDate = item.releaseDate,
                        score = item.score,
                        refererOverride = resolved.referer,
                        originOverride = resolved.origin,
                        preferNoReferer = resolved.preferNoReferer,
                    )
                } else {
                    val recaptureTarget = rawEpUrl.ifBlank { effectivePageUrl }
                    if (recaptureTarget.startsWith("http://", true) || recaptureTarget.startsWith("https://", true)) {
                        Toast.makeText(context, "正在后台静默抓流，请稍候...", Toast.LENGTH_SHORT).show()
                        val silentReport = withContext(Dispatchers.IO) {
                            NativeSilentSniffAndAdblockEngine.runNativeSilentSniffPipeline(
                                context = context,
                                targetUrl = recaptureTarget,
                                title = item.title,
                                useProxy = useProxy,
                            )
                        }
                        val bestSilent = silentReport.bestRoute
                        if (bestSilent != null && bestSilent.streamUrl.isNotBlank() && !bestSilent.isAdSuspect) {
                            val silentValidRoutes = silentReport.routes.filter { !it.isAdSuspect && it.streamUrl.isNotBlank() }
                            val silentPlayLinesJson = if (silentValidRoutes.size >= 2 && item.playLines.size <= 1 && lineEpisodes.size <= 1) {
                                val altEps = silentValidRoutes.take(8).mapIndexed { idx, r ->
                                    val rIsHls = r.streamType.equals("hls", true) || NativeStore.isHlsStreamUrl(r.streamUrl)
                                    val fmt = if (rIsHls) "HLS" else r.streamType.uppercase().ifBlank { "直链" }
                                    val st = if (r.playable) "已通" else "备用"
                                    NativeVodEpisode(
                                        name = "线路${idx + 1} · $st · $fmt",
                                        url = r.streamUrl,
                                        isHls = rIsHls,
                                        referer = r.referer,
                                        origin = r.origin,
                                        preferNoReferer = r.preferNoReferer,
                                    )
                                }
                                NativeStore.buildPlayLinesJson(
                                    listOf(NativeVodPlayLine(lineName = "捕获线路", episodes = altEps, hasDirectStream = true))
                                )
                            } else playLinesJson
                            launchPlayerWithHistory(
                                title = item.title,
                                siteName = item.sourceSiteName,
                                pageUrl = effectivePageUrl.ifBlank { recaptureTarget },
                                streamUrl = bestSilent.streamUrl,
                                posterUrl = item.posterUrl,
                                episodeLabel = episode.name,
                                isHls = bestSilent.streamType.equals("hls", true) || NativeStore.isHlsStreamUrl(bestSilent.streamUrl),
                                useProxy = useProxy,
                                playlistJson = playlistJson,
                                episodeIndex = epIndex,
                                detailUrl = realDetailUrl,
                                siteUrl = effectiveSiteUrl,
                                playLinesJson = silentPlayLinesJson,
                                activeLineIndex = matchedLineIdx,
                                lineName = matchedLineName,
                                plot = item.plot,
                                releaseDate = item.releaseDate,
                                score = item.score,
                                refererOverride = bestSilent.referer,
                                originOverride = bestSilent.origin,
                                userAgentOverride = bestSilent.userAgent,
                                cookieOverride = bestSilent.cookie,
                                preferNoReferer = bestSilent.preferNoReferer,
                            )
                            return@launch
                        }
                        Toast.makeText(context, "后台未直解到正片，已切入内置浏览器抓流", Toast.LENGTH_SHORT).show()
                        pendingBrowserCaptureCallback = { captured ->
                            val streams = captured?.streams.orEmpty()
                            val selectable = filterFeatureCapturedStreams(streams)
                            val picked = if (captured?.action == "play_stream" && selectable.isNotEmpty()) {
                                selectable.first()
                            } else {
                                selectable.firstOrNull { !it.deadStream && it.segmentReachable }
                                    ?: selectable.firstOrNull { !it.deadStream && it.streamType.equals("hls", true) }
                                    ?: selectable.firstOrNull { !it.deadStream }
                                    ?: selectable.firstOrNull()
                            }
                            if (picked != null && picked.url.isNotBlank()) {
                                val badUrls = streams.map { it.url }.filter { it.isNotBlank() && it != picked.url && NativeStore.isLikelyAdOrPreviewStreamUrl(it) }
                                val siteHost = NativeStore.extractHost(captured?.url.orEmpty().ifBlank { effectivePageUrl })
                                if (badUrls.isNotEmpty() && siteHost.isNotEmpty()) {
                                    scope.launch(Dispatchers.IO) {
                                        NativeStore.recordIgnoredStreamHostsInMemory(context, siteHost, badUrls, listOf(picked.url))
                                    }
                                }
                                val orderedBackup = listOf(picked) + selectable.filter { it.url != picked.url && !it.deadStream }.take(7)
                                val mergedPlayLinesJson = if (orderedBackup.size >= 2 && item.playLines.size <= 1 && lineEpisodes.size <= 1) {
                                    val altEps = orderedBackup.mapIndexed { idx, s ->
                                        val sIsHls = s.streamType.equals("hls", true) || NativeStore.isHlsStreamUrl(s.url)
                                        val fmt = when {
                                            sIsHls -> "HLS"
                                            s.streamType.equals("unknown", true) || s.streamType.isBlank() -> "直链"
                                            else -> s.streamType.uppercase()
                                        }
                                        val st = when {
                                            s.segmentReachable -> "已通"
                                            s.deadStream -> s.errorHint.ifBlank { "失效" }
                                            s.errorHint.isNotBlank() -> s.errorHint
                                            else -> "备用"
                                        }
                                        val sRef = s.headers.entries.firstOrNull { it.key.equals("referer", true) }?.value.orEmpty()
                                        val sOrigin = s.headers.entries.firstOrNull { it.key.equals("origin", true) }?.value.orEmpty()
                                        NativeVodEpisode(
                                            name = "线路${idx + 1} · $st · $fmt",
                                            url = s.url,
                                            isHls = sIsHls,
                                            referer = sRef,
                                            origin = sOrigin,
                                            preferNoReferer = s.preferNoReferer,
                                        )
                                    }
                                    NativeStore.buildPlayLinesJson(
                                        listOf(NativeVodPlayLine(lineName = "捕获线路", episodes = altEps, hasDirectStream = true))
                                    )
                                } else playLinesJson
                                val pickedRef = picked.headers.entries.firstOrNull { it.key.equals("referer", true) }?.value.orEmpty()
                                val pickedOrigin = picked.headers.entries.firstOrNull { it.key.equals("origin", true) }?.value.orEmpty()
                                val pickedUa = picked.headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value.orEmpty().ifBlank { captured?.userAgent.orEmpty() }
                                val pickedCk = picked.headers.entries.firstOrNull { it.key.equals("cookie", true) }?.value.orEmpty().ifBlank { captured?.cookies.orEmpty() }
                                launchPlayerWithHistory(
                                    title = item.title,
                                    siteName = item.sourceSiteName,
                                    pageUrl = captured?.url.orEmpty().ifBlank { effectivePageUrl },
                                    streamUrl = picked.url,
                                    posterUrl = item.posterUrl,
                                    episodeLabel = episode.name,
                                    isHls = picked.streamType.equals("hls", true) || NativeStore.isHlsStreamUrl(picked.url),
                                    useProxy = useProxy,
                                    playlistJson = playlistJson,
                                    episodeIndex = epIndex,
                                    detailUrl = realDetailUrl,
                                    siteUrl = effectiveSiteUrl,
                                    playLinesJson = mergedPlayLinesJson,
                                    activeLineIndex = matchedLineIdx,
                                    lineName = matchedLineName,
                                    plot = item.plot,
                                    releaseDate = item.releaseDate,
                                    score = item.score,
                                    refererOverride = pickedRef,
                                    originOverride = pickedOrigin,
                                    userAgentOverride = pickedUa,
                                    cookieOverride = pickedCk,
                                    preferNoReferer = picked.preferNoReferer,
                                )
                            }
                        }
                        val intent = Intent(context, InAppBrowserActivity::class.java).apply {
                            putExtra(InAppBrowserActivity.EXTRA_URL, recaptureTarget)
                            putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_PASS, false)
                            putExtra(InAppBrowserActivity.EXTRA_AUTO_CAPTURE_HTML, false)
                            putExtra(InAppBrowserActivity.EXTRA_VERIFY_ONLY, false)
                            putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_STREAM, true)
                        }
                        browserCaptureLauncher.launch(intent)
                    } else {
                        Toast.makeText(context, "未发现直链，已转原生浏览器嗅探", Toast.LENGTH_SHORT).show()
                        launchPlayableInAppBrowser(recaptureTarget)
                    }
                }
            }
        }
    }

    val asrPanelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        scope.launch {
            val reloaded = withContext(Dispatchers.IO) {
                NativeStore.getPlayerPrefs(context)
            }
            val data = result.data
            val merged = if (result.resultCode == Activity.RESULT_OK && data != null) {
                reloaded.copy(
                    localModel = data.getStringExtra(NativeAsrControlActivity.RESULT_MODEL) ?: reloaded.localModel,
                    asrLanguage = data.getStringExtra(NativeAsrControlActivity.RESULT_ASR_LANGUAGE) ?: reloaded.asrLanguage,
                    vadMode = data.getStringExtra(NativeAsrControlActivity.RESULT_VAD_MODE) ?: reloaded.vadMode,
                    syncOffsetMs = if (data.hasExtra(NativeAsrControlActivity.RESULT_SYNC_OFFSET_MS)) {
                        data.getIntExtra(NativeAsrControlActivity.RESULT_SYNC_OFFSET_MS, reloaded.syncOffsetMs)
                    } else {
                        reloaded.syncOffsetMs
                    },
                    enginePref = data.getStringExtra(NativeAsrControlActivity.RESULT_ENGINE_PREF) ?: reloaded.enginePref,
                    cloudProvider = data.getStringExtra(NativeAsrControlActivity.RESULT_CLOUD_PROVIDER) ?: reloaded.cloudProvider,
                    cloudEndpoint = data.getStringExtra(NativeAsrControlActivity.RESULT_CLOUD_ENDPOINT) ?: reloaded.cloudEndpoint,
                    tinyAsrDecodeMode = data.getStringExtra(NativeAsrControlActivity.RESULT_TINY_DECODE_MODE) ?: reloaded.tinyAsrDecodeMode,
                    asrUseItn = if (data.hasExtra(NativeAsrControlActivity.RESULT_ASR_USE_ITN)) {
                        data.getBooleanExtra(NativeAsrControlActivity.RESULT_ASR_USE_ITN, reloaded.asrUseItn)
                    } else reloaded.asrUseItn,
                    asrThreads = if (data.hasExtra(NativeAsrControlActivity.RESULT_ASR_THREADS)) {
                        data.getIntExtra(NativeAsrControlActivity.RESULT_ASR_THREADS, reloaded.asrThreads).coerceIn(0, 6)
                    } else reloaded.asrThreads,
                    streamingChunkMs = if (data.hasExtra(NativeAsrControlActivity.RESULT_STREAMING_CHUNK_MS)) {
                        LiveSubtitleEngine.clampStreamingChunkMs(
                            data.getIntExtra(NativeAsrControlActivity.RESULT_STREAMING_CHUNK_MS, reloaded.streamingChunkMs)
                        )
                    } else reloaded.streamingChunkMs,
                    streamingOverlapMs = if (data.hasExtra(NativeAsrControlActivity.RESULT_STREAMING_OVERLAP_MS)) {
                        LiveSubtitleEngine.clampStreamingOverlapMs(
                            data.getIntExtra(NativeAsrControlActivity.RESULT_STREAMING_OVERLAP_MS, reloaded.streamingOverlapMs)
                        )
                    } else reloaded.streamingOverlapMs,
                    precision = data.getStringExtra(NativeAsrControlActivity.RESULT_PRECISION) ?: reloaded.precision,
                    openAsrQuant = data.getStringExtra(NativeAsrControlActivity.RESULT_OPENASR_QUANT) ?: reloaded.openAsrQuant,
                    syncStrategy = data.getStringExtra(NativeAsrControlActivity.RESULT_SYNC_STRATEGY) ?: reloaded.syncStrategy,
                )
            } else {
                reloaded
            }
            playerPrefs = merged
        }
    }

    fun openNativeAsrControlPanel() {
        val intent = Intent(context, NativeAsrControlActivity::class.java).apply {
            if (playerPrefs.localModel.isNotBlank()) {
                putExtra(NativeAsrControlActivity.EXTRA_MODEL, playerPrefs.localModel)
            }
            putExtra(NativeAsrControlActivity.EXTRA_PRECISION, playerPrefs.precision)
            putExtra(NativeAsrControlActivity.EXTRA_OPENASR_QUANT, playerPrefs.openAsrQuant)
            putExtra(NativeAsrControlActivity.EXTRA_SYNC_STRATEGY, playerPrefs.syncStrategy)
            putExtra(NativeAsrControlActivity.EXTRA_ASR_LANGUAGE, playerPrefs.asrLanguage)
            putExtra(NativeAsrControlActivity.EXTRA_VAD_MODE, playerPrefs.vadMode)
            putExtra(NativeAsrControlActivity.EXTRA_SYNC_OFFSET_MS, playerPrefs.syncOffsetMs)
            putExtra(NativeAsrControlActivity.EXTRA_ENGINE_PREF, playerPrefs.enginePref)
            putExtra(NativeAsrControlActivity.EXTRA_CLOUD_PROVIDER, playerPrefs.cloudProvider)
            putExtra(NativeAsrControlActivity.EXTRA_CLOUD_ENDPOINT, playerPrefs.cloudEndpoint)
            putExtra(NativeAsrControlActivity.EXTRA_TINY_DECODE_MODE, playerPrefs.tinyAsrDecodeMode)
            putExtra(NativeAsrControlActivity.EXTRA_ASR_USE_ITN, playerPrefs.asrUseItn)
            putExtra(NativeAsrControlActivity.EXTRA_ASR_THREADS, playerPrefs.asrThreads)
            putExtra(NativeAsrControlActivity.EXTRA_STREAMING_CHUNK_MS, playerPrefs.streamingChunkMs)
            putExtra(NativeAsrControlActivity.EXTRA_STREAMING_OVERLAP_MS, playerPrefs.streamingOverlapMs)
        }
        asrPanelLauncher.launch(intent)
    }

    fun launchBrowserRecapture(item: NativeWatchHistoryItem, onSuccessResume: (NativeWatchHistoryItem) -> Unit) {
        val targetUrl = (NativeStore.getResumeTargetPageUrl(item)
            ?: item.pageUrl.ifBlank { item.detailUrl }.ifBlank { item.streamUrl }).trim()
        if (targetUrl.isEmpty() || !(targetUrl.startsWith("http://", true) || targetUrl.startsWith("https://", true))) {
            Toast.makeText(context, "当前记录缺少可重抓的网页地址", Toast.LENGTH_SHORT).show()
            return
        }
        pendingBrowserCaptureCallback = { captured ->
            val streams = captured?.streams.orEmpty()
            val selectable = filterFeatureCapturedStreams(streams)
            val picked = if (captured?.action == "play_stream" && selectable.isNotEmpty()) {
                selectable.first()
            } else {
                selectable.firstOrNull { !it.deadStream && it.segmentReachable }
                    ?: selectable.firstOrNull { !it.deadStream && it.streamType.equals("hls", true) }
                    ?: selectable.firstOrNull { !it.deadStream }
                    ?: selectable.firstOrNull()
            }
            if (picked != null && picked.url.isNotBlank()) {
                val isHls = picked.streamType.equals("hls", true) || NativeStore.isHlsStreamUrl(picked.url)
                val badUrls = streams.map { it.url }.filter { it.isNotBlank() && it != picked.url && NativeStore.isLikelyAdOrPreviewStreamUrl(it) }
                val rawRef = picked.headers.entries
                    .firstOrNull { it.key.equals("referer", true) }?.value.orEmpty()
                val rawOrigin = picked.headers.entries
                    .firstOrNull { it.key.equals("origin", true) }?.value.orEmpty()
                val ua = picked.headers.entries
                    .firstOrNull { it.key.equals("user-agent", true) }?.value?.ifBlank { captured?.userAgent.orEmpty() }
                    ?: captured?.userAgent.orEmpty()
                val bestHeaders = NativeStore.resolveBestBrowserStreamHeaders(
                    streamUrl = picked.url,
                    rawReferer = rawRef,
                    rawOrigin = rawOrigin,
                    pageUrl = captured?.url.orEmpty().ifBlank { item.pageUrl },
                    userAgent = ua,
                )
                val referer = if (picked.preferNoReferer) "" else bestHeaders["Referer"].orEmpty().ifBlank { captured?.url.orEmpty() }
                val cookie = picked.headers.entries
                    .firstOrNull { it.key.equals("cookie", true) }?.value?.ifBlank { captured?.cookies.orEmpty() }
                    ?: captured?.cookies.orEmpty()
                scope.launch {
                    val updatedSnap = withContext(Dispatchers.IO) {
                        val siteHost = NativeStore.extractHost(captured?.url.orEmpty().ifBlank { item.pageUrl })
                        if (badUrls.isNotEmpty() && siteHost.isNotEmpty()) {
                            NativeStore.recordIgnoredStreamHostsInMemory(context, siteHost, badUrls, listOf(picked.url))
                        }
                        NativeStore.updateWatchHistoryCapturedStream(
                            context = context,
                            itemKey = item.key,
                            streamUrl = picked.url,
                            isHls = isHls,
                            referer = referer,
                            userAgent = ua,
                            pageUrl = captured?.url.orEmpty().ifBlank { item.pageUrl },
                            cookie = cookie,
                        )
                    }
                    snapshot = updatedSnap
                    val refreshed = updatedSnap.watchHistory.firstOrNull { it.key == item.key }
                        ?: item.copy(
                            streamUrl = picked.url,
                            isHls = isHls,
                            referer = referer.ifBlank { item.referer },
                            userAgent = ua.ifBlank { item.userAgent },
                        )
                    Toast.makeText(context, "已捕获最新直链，正在继续播放", Toast.LENGTH_SHORT).show()
                    onSuccessResume(refreshed)
                }
            } else {
                Toast.makeText(context, "未捕获到新的视频流，请确认页面已加载播放", Toast.LENGTH_SHORT).show()
            }
        }
        val intent = Intent(context, InAppBrowserActivity::class.java).apply {
            putExtra(InAppBrowserActivity.EXTRA_URL, targetUrl)
            putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_PASS, false)
            putExtra(InAppBrowserActivity.EXTRA_AUTO_CAPTURE_HTML, false)
            putExtra(InAppBrowserActivity.EXTRA_VERIFY_ONLY, false)
            putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_STREAM, true)
        }
        browserCaptureLauncher.launch(intent)
    }

    fun openHistoryPlayPage(item: NativeWatchHistoryItem) {
        val page = item.pageUrl.trim()
        val detail = item.detailUrl.trim()
        val site = item.rawJson.optString("siteUrl", "").trim()
        val target = when {
            page.isNotBlank() && !NativeStore.isDirectMediaUrl(page) -> page
            detail.isNotBlank() && !NativeStore.isDirectMediaUrl(detail) -> detail
            page.isNotBlank() -> page
            detail.isNotBlank() -> detail
            site.isNotBlank() -> site
            else -> ""
        }
        if (target.isNotBlank()) {
            launchPlayableInAppBrowser(target)
        } else {
            Toast.makeText(context, "该历史记录暂无播放页地址", Toast.LENGTH_SHORT).show()
        }
    }

    fun silentSniffHistoryIntoYoutubeSession(
        item: NativeWatchHistoryItem,
        fromStart: Boolean = false,
        fallbackToBrowserOnFail: Boolean = false,
    ) {
        val targetPage = (NativeStore.getResumeTargetPageUrl(item)
            ?: item.pageUrl.ifBlank { item.detailUrl }).trim()
        if (!targetPage.startsWith("http://", true) && !targetPage.startsWith("https://", true)) {
            Toast.makeText(context, "当前记录缺少可静默抓流的原网页地址", Toast.LENGTH_SHORT).show()
            return
        }
        val effectiveUseProxy = item.useProxy || snapshot.proxyConfig.enabled
        scope.launch {
            val savedPlaylist = withContext(Dispatchers.IO) {
                NativeStore.getHistoryPlaylist(context, item.key)
            }
            val baseTitle = savedPlaylist?.baseTitle?.ifBlank { item.title } ?: item.title
            val displayTitle = if (item.episodeLabel.isNotBlank() && !item.title.contains(item.episodeLabel)) {
                "${baseTitle} · ${item.episodeLabel}"
            } else {
                item.title
            }
            val startPosMs = if (fromStart) {
                0L
            } else {
                (item.currentTimeSeconds * 1000.0).toLong().coerceAtLeast(0L)
            }
            val resumedLines = NativeStore.parseVodPlayLinesJson(savedPlaylist?.playLinesJson.orEmpty())
            val resumedLineIdx = savedPlaylist?.activeLineIndex ?: 0
            val resumedLineName = item.rawJson.optString("lineName", "")
                .ifBlank { resumedLines.getOrNull(resumedLineIdx)?.lineName.orEmpty() }
            val prevStreamUrl = youtubeSession?.takeIf { it.historyKey == item.key }?.streamUrl.orEmpty()
                .trim()
                .ifBlank { item.streamUrl.trim() }
            val loadingNonce = System.currentTimeMillis()
            // Immediately enter top-docked state (顶格播放) while hidden Chromium WebView resolves real feature stream
            youtubeSession = NativeYoutubePlayerSession(
                historyKey = item.key,
                title = displayTitle.ifBlank { "原生播放" },
                baseTitle = baseTitle.ifBlank { "原生播放" },
                siteName = item.siteName,
                streamUrl = "",
                pageUrl = item.pageUrl.ifBlank { targetPage },
                detailUrl = item.detailUrl.ifBlank { targetPage },
                posterUrl = item.posterUrl,
                referer = item.referer,
                origin = item.origin,
                userAgent = item.userAgent,
                cookie = item.rawJson.optString("cookie", ""),
                isHls = item.isHls,
                useProxy = effectiveUseProxy,
                startPositionMs = startPosMs,
                episodeLabel = item.episodeLabel,
                playlistJson = savedPlaylist?.playlistJson.orEmpty(),
                episodeIndex = savedPlaylist?.episodeIndex ?: -1,
                playLinesJson = savedPlaylist?.playLinesJson.orEmpty(),
                activeLineIndex = resumedLineIdx,
                lineName = resumedLineName,
                plot = item.rawJson.optString("plot", ""),
                releaseDate = item.rawJson.optString("releaseDate", ""),
                score = item.rawJson.optString("score", ""),
                originTabName = activeTab.name,
                minimized = false,
                enterNonce = loadingNonce,
                recapturingMessage = "正在后台静默嗅探正片直链...",
            )

            val report = withContext(Dispatchers.IO) {
                NativeSilentSniffAndAdblockEngine.runNativeSilentSniffPipeline(
                    context = context,
                    targetUrl = targetPage,
                    title = baseTitle.ifBlank { "静默抓流" },
                    useProxy = effectiveUseProxy,
                    skipHttpStage = true,
                )
            }
            val best = report.bestRoute
            if (best != null && best.streamUrl.isNotBlank() && !best.isAdSuspect) {
                val isHls = best.streamType.equals("hls", true) || NativeStore.isHlsStreamUrl(best.streamUrl)
                val bestHeaders = NativeStore.resolveBestBrowserStreamHeaders(
                    streamUrl = best.streamUrl,
                    rawReferer = best.referer,
                    rawOrigin = best.origin,
                    pageUrl = targetPage,
                    userAgent = best.userAgent.ifBlank { item.userAgent },
                )
                val effRef = if (best.preferNoReferer) "" else bestHeaders["Referer"].orEmpty().ifBlank { best.referer }
                val effOrigin = if (best.preferNoReferer) "" else bestHeaders["Origin"].orEmpty().ifBlank { best.origin }
                val effUa = bestHeaders["User-Agent"].orEmpty().ifBlank { best.userAgent }
                val validRoutes = report.routes.filter { !it.isAdSuspect && it.streamUrl.isNotBlank() }
                val mergedPlayLinesJson = if (validRoutes.size >= 2 && resumedLines.size <= 1) {
                    val altEps = validRoutes.take(8).mapIndexed { idx, r ->
                        val rIsHls = r.streamType.equals("hls", true) || NativeStore.isHlsStreamUrl(r.streamUrl)
                        val fmt = if (rIsHls) "HLS" else r.streamType.uppercase().ifBlank { "直链" }
                        val st = if (r.playable) "已通" else "备用"
                        NativeVodEpisode(
                            name = "线路${idx + 1} · $st · $fmt",
                            url = r.streamUrl,
                            isHls = rIsHls,
                            referer = r.referer,
                            origin = r.origin,
                            preferNoReferer = r.preferNoReferer,
                        )
                    }
                    NativeStore.buildPlayLinesJson(
                        listOf(NativeVodPlayLine(lineName = "捕获线路", episodes = altEps, hasDirectStream = true))
                    )
                } else {
                    savedPlaylist?.playLinesJson.orEmpty()
                }
                val updatedSnap = withContext(Dispatchers.IO) {
                    if (mergedPlayLinesJson.isNotBlank() && mergedPlayLinesJson != savedPlaylist?.playLinesJson.orEmpty()) {
                        NativeStore.saveHistoryPlaylist(
                            context = context,
                            historyKey = item.key,
                            playlistJson = savedPlaylist?.playlistJson.orEmpty(),
                            episodeIndex = savedPlaylist?.episodeIndex ?: 0,
                            baseTitle = baseTitle,
                            playLinesJson = mergedPlayLinesJson,
                            activeLineIndex = 0,
                        )
                    }
                    NativeStore.updateWatchHistoryCapturedStream(
                        context = context,
                        itemKey = item.key,
                        streamUrl = best.streamUrl,
                        isHls = isHls,
                        referer = effRef,
                        userAgent = effUa,
                        pageUrl = targetPage,
                        cookie = best.cookie,
                        origin = effOrigin,
                        preferNoReferer = best.preferNoReferer,
                    )
                }
                snapshot = updatedSnap
                val current = youtubeSession
                if (current != null && current.historyKey == item.key) {
                    youtubeSession = current.copy(
                        streamUrl = best.streamUrl,
                        referer = effRef,
                        origin = effOrigin,
                        userAgent = effUa,
                        cookie = best.cookie.ifBlank { current.cookie },
                        isHls = isHls,
                        preferNoReferer = best.preferNoReferer,
                        playLinesJson = mergedPlayLinesJson,
                        minimized = false,
                        recapturingMessage = "",
                        enterNonce = System.currentTimeMillis(),
                    )
                }
                Toast.makeText(context, "已静默捕获正片直链，开始顶格播放", Toast.LENGTH_SHORT).show()
            } else {
                val current = youtubeSession
                if (current != null && current.historyKey == item.key) {
                    youtubeSession = current.copy(
                        streamUrl = current.streamUrl.ifBlank { prevStreamUrl },
                        recapturingMessage = "",
                        enterNonce = System.currentTimeMillis(),
                    )
                }
                if (report.challengeDetected && fallbackToBrowserOnFail) {
                    Toast.makeText(context, "该站触发人机验证，可点「浏览器抓流」完成验证", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun resumeHistoryItem(item: NativeWatchHistoryItem, fromStart: Boolean = false, skipAutoSniff: Boolean = false) {
        val cleanStream = item.streamUrl.trim()
        val hasUsableDirect = (cleanStream.startsWith("http://", true) || cleanStream.startsWith("https://", true)) &&
            !NativeStore.isLikelyAdOrPreviewStreamUrl(cleanStream)
        val targetPage = (NativeStore.getResumeTargetPageUrl(item)
            ?: item.pageUrl.ifBlank { item.detailUrl }).trim()

        // Always enter top-docked playback (顶格播放) immediately — NEVER jump to browser play page on double-click!
        if (!hasUsableDirect && !skipAutoSniff && (targetPage.startsWith("http://", true) || targetPage.startsWith("https://", true))) {
            silentSniffHistoryIntoYoutubeSession(item, fromStart = fromStart, fallbackToBrowserOnFail = false)
            return
        }
        if (cleanStream.isNotBlank()) {
            scope.launch {
                val savedPlaylist = withContext(Dispatchers.IO) {
                    NativeStore.getHistoryPlaylist(context, item.key)
                }
                val preferNoRef = item.rawJson.optBoolean("preferNoReferer", false)
                val bestHeaders = NativeStore.resolveBestBrowserStreamHeaders(
                    streamUrl = cleanStream,
                    rawReferer = item.referer,
                    rawOrigin = item.origin,
                    pageUrl = item.pageUrl.ifBlank { item.detailUrl },
                    userAgent = item.userAgent,
                )
                val baseTitle = savedPlaylist?.baseTitle?.ifBlank { item.title } ?: item.title
                val displayTitle = if (item.episodeLabel.isNotBlank() && !item.title.contains(item.episodeLabel)) {
                    "${baseTitle} · ${item.episodeLabel}"
                } else {
                    item.title
                }
                val startPosMs = if (fromStart) {
                    0L
                } else {
                    (item.currentTimeSeconds * 1000.0).toLong().coerceAtLeast(0L)
                }
                val resumedLines = NativeStore.parseVodPlayLinesJson(savedPlaylist?.playLinesJson.orEmpty())
                val resumedLineIdx = savedPlaylist?.activeLineIndex ?: 0
                val resumedLineName = item.rawJson.optString("lineName", "")
                    .ifBlank { resumedLines.getOrNull(resumedLineIdx)?.lineName.orEmpty() }
                youtubeSession = NativeYoutubePlayerSession(
                    historyKey = item.key,
                    title = displayTitle.ifBlank { "原生播放" },
                    baseTitle = baseTitle.ifBlank { "原生播放" },
                    siteName = item.siteName,
                    streamUrl = cleanStream,
                    pageUrl = item.pageUrl,
                    detailUrl = item.detailUrl,
                    posterUrl = item.posterUrl,
                    referer = if (preferNoRef) "" else bestHeaders["Referer"].orEmpty(),
                    origin = if (preferNoRef) "" else bestHeaders["Origin"].orEmpty(),
                    userAgent = bestHeaders["User-Agent"].orEmpty(),
                    cookie = item.rawJson.optString("cookie", ""),
                    isHls = item.isHls || NativeStore.isHlsStreamUrl(cleanStream),
                    useProxy = item.useProxy || snapshot.proxyConfig.enabled,
                    startPositionMs = startPosMs,
                    episodeLabel = item.episodeLabel,
                    playlistJson = savedPlaylist?.playlistJson.orEmpty(),
                    episodeIndex = savedPlaylist?.episodeIndex ?: -1,
                    playLinesJson = savedPlaylist?.playLinesJson.orEmpty(),
                    activeLineIndex = resumedLineIdx,
                    lineName = resumedLineName,
                    plot = item.rawJson.optString("plot", ""),
                    releaseDate = item.rawJson.optString("releaseDate", ""),
                    score = item.rawJson.optString("score", ""),
                    originTabName = activeTab.name,
                    minimized = false,
                    enterNonce = System.currentTimeMillis(),
                    preferNoReferer = preferNoRef,
                    recapturingMessage = "",
                )
            }
        } else if (targetPage.startsWith("http://", true) || targetPage.startsWith("https://", true)) {
            silentSniffHistoryIntoYoutubeSession(item, fromStart = fromStart, fallbackToBrowserOnFail = false)
        } else {
            Toast.makeText(context, "当前记录暂无可播放地址", Toast.LENGTH_SHORT).show()
        }
    }

    fun recaptureHistoryItemViaBrowser(item: NativeWatchHistoryItem) {
        launchBrowserRecapture(item) { refreshed ->
            resumeHistoryItem(refreshed, fromStart = false, skipAutoSniff = true)
        }
    }

    fun playNextHistoryEpisode(item: NativeWatchHistoryItem) {
        scope.launch {
            val savedPlaylist = withContext(Dispatchers.IO) {
                NativeStore.getHistoryPlaylist(context, item.key)
            }
            val nextEp = savedPlaylist?.let { NativeStore.resolveNextEpisodeFromPlaylist(it) }
            if (savedPlaylist == null || nextEp == null) {
                Toast.makeText(context, "暂无下一集信息", Toast.LENGTH_SHORT).show()
            } else {
                val (nextIdx, nextName, nextUrl) = nextEp
                val nextIsHls = NativeStore.isHlsStreamUrl(nextUrl)
                val (updated, pMap) = withContext(Dispatchers.IO) {
                    NativeStore.updateHistoryPlaylistIndex(context, item.key, nextIdx)
                    val snap = NativeStore.updateWatchProgress(
                        context = context,
                        itemKey = item.key,
                        positionMs = 0L,
                        durationMs = 0L,
                        episodeLabel = nextName,
                        streamUrl = nextUrl,
                        isHls = nextIsHls,
                    )
                    snap to NativeStore.getSavedPlaylistSummaryMap(context)
                }
                snapshot = updated
                playlistSummaryMap = pMap
                val bestHeaders = NativeStore.resolveBestBrowserStreamHeaders(
                    streamUrl = nextUrl,
                    rawReferer = item.referer,
                    rawOrigin = item.origin,
                    pageUrl = item.pageUrl.ifBlank { item.detailUrl },
                    userAgent = item.userAgent,
                )
                val baseTitle = savedPlaylist.baseTitle.ifBlank { item.title }
                val nextLines = NativeStore.parseVodPlayLinesJson(savedPlaylist.playLinesJson)
                val nextLineName = item.rawJson.optString("lineName", "")
                    .ifBlank { nextLines.getOrNull(savedPlaylist.activeLineIndex)?.lineName.orEmpty() }
                youtubeSession = NativeYoutubePlayerSession(
                    historyKey = item.key,
                    title = "$baseTitle · $nextName",
                    baseTitle = baseTitle.ifBlank { "原生播放" },
                    siteName = item.siteName,
                    streamUrl = nextUrl,
                    pageUrl = item.pageUrl,
                    detailUrl = item.detailUrl,
                    posterUrl = item.posterUrl,
                    referer = bestHeaders["Referer"].orEmpty(),
                    origin = bestHeaders["Origin"].orEmpty(),
                    userAgent = bestHeaders["User-Agent"].orEmpty(),
                    cookie = item.rawJson.optString("cookie", ""),
                    isHls = nextIsHls,
                    useProxy = item.useProxy || snapshot.proxyConfig.enabled,
                    startPositionMs = 0L,
                    episodeLabel = nextName,
                    playlistJson = savedPlaylist.playlistJson,
                    episodeIndex = nextIdx,
                    playLinesJson = savedPlaylist.playLinesJson,
                    activeLineIndex = savedPlaylist.activeLineIndex,
                    lineName = nextLineName,
                    plot = item.rawJson.optString("plot", ""),
                    releaseDate = item.rawJson.optString("releaseDate", ""),
                    score = item.rawJson.optString("score", ""),
                    originTabName = activeTab.name,
                    minimized = false,
                    enterNonce = System.currentTimeMillis(),
                )
            }
        }
    }

    LaunchedEffect(incomingExternalUrl?.first) {
        val entry = incomingExternalUrl ?: return@LaunchedEffect
        val url = entry.second.trim()
        onConsumeIncomingUrl()
        if (url.isNotEmpty()) {
            if (NativeStore.isDirectMediaUrl(url)) {
                val isHls = NativeStore.isHlsStreamUrl(url)
                launchPlayerWithHistory(
                    url.substringAfterLast('/').substringBefore('?').ifBlank { "外部直链" },
                    "外部链接",
                    url,
                    url,
                    "",
                    "",
                    isHls,
                    snapshot.proxyConfig.enabled,
                )
            } else {
                activeTab = NativeTab.EXTRACTOR
                prefilledQuickUrl = entry
                statusBanner = "已接收外部链接，可点击「探测」或「嗅探」"
            }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    try {
                        val text = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                            it.readText()
                        }
                        if (text == null) {
                            Result.failure(IllegalStateException("无法读取所选文件"))
                        } else {
                            NativeStore.importBackupJson(context, text)
                        }
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                }
                result.onSuccess { msg ->
                    val (reloaded, reloadedFavs, reloadedPrefs) = withContext(Dispatchers.IO) {
                        val snap = NativeStore.loadSnapshot(context, forceReload = true)
                        Triple(snap, NativeStore.getFavorites(context), NativeStore.getPlayerPrefs(context))
                    }
                    val reloadedPMap = withContext(Dispatchers.IO) {
                        NativeStore.getSavedPlaylistSummaryMap(context)
                    }
                    snapshot = reloaded
                    favorites = reloadedFavs
                    playerPrefs = reloadedPrefs
                    playlistSummaryMap = reloadedPMap
                    statusBanner = msg
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(context, "恢复失败：${err.message ?: "格式无效"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val repoZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    try {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        if (bytes == null || bytes.isEmpty()) {
                            Result.failure(IllegalStateException("无法读取所选压缩包文件"))
                        } else {
                            val name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "repository.zip" } ?: "repository.zip"
                            Result.success(name to bytes)
                        }
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                }
                res.onSuccess { pair ->
                    pendingImportZipPair = pair
                    showImportSourcesDialog = true
                }.onFailure { err ->
                    Toast.makeText(context, err.message ?: "读取压缩包失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val backupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        val json = NativeStore.exportFullBackupJson(context)
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                        }
                        true
                    } catch (_: Throwable) {
                        false
                    }
                }
                Toast.makeText(
                    context,
                    if (ok) "已导出统一备份 JSON" else "备份导出失败",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val body = pendingExportJson
        pendingExportJson = null
        if (uri != null && !body.isNullOrBlank()) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(body.toByteArray(Charsets.UTF_8))
                        } != null
                    } catch (_: Throwable) {
                        false
                    }
                }
                Toast.makeText(
                    context,
                    if (ok) "已保存文件" else "保存文件失败",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val zipBytes = pendingExportZipBytes
        pendingExportZipBytes = null
        if (uri != null && zipBytes != null && zipBytes.isNotEmpty()) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(zipBytes)
                        } != null
                    } catch (_: Throwable) {
                        false
                    }
                }
                if (ok) {
                    statusBanner = "已导出完整仓库 ZIP（${NativeStore.formatBytes(zipBytes.size.toLong())}）"
                }
                Toast.makeText(
                    context,
                    if (ok) "已保存仓库 ZIP 包" else "保存 ZIP 失败",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    val canBackup = snapshot.nonEmptyRepoCount > 0 || snapshot.memoryRecords.isNotEmpty()
    val editingHistoryItem = remember(snapshot.watchHistory, editingHistoryKey) {
        if (editingHistoryKey == null) null else snapshot.watchHistory.firstOrNull { it.key == editingHistoryKey }
    }

    val isFullPlayerExpanded = youtubeSession != null && !youtubeSession!!.minimized
    val activeWsForSearch = snapshot.activeWorkspace
    val searchTargetSite = vodSearchSite?.let { cur ->
        activeWsForSearch?.sites?.firstOrNull { it.id == cur.id } ?: cur
    }
    val detailTarget = detailVodPair

    val isDarkMode = StreamForgeLightColors.isDark
    val hostActivity = context as? Activity
    LaunchedEffect(isDarkMode, hostActivity) {
        hostActivity?.let { applySystemBarsForTheme(it, isDarkMode) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(StreamForgeLightColors.Slate50),
    ) {
        if (isDarkMode) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF38BDF8).copy(alpha = 0.14f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width * 0.14f, size.height * 0.08f),
                        radius = size.maxDimension * 0.58f,
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF8B5CF6).copy(alpha = 0.15f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width * 0.88f, size.height * 0.16f),
                        radius = size.maxDimension * 0.52f,
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF10B981).copy(alpha = 0.09f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width * 0.5f, size.height * 0.92f),
                        radius = size.maxDimension * 0.50f,
                    ),
                )
            }
        }
        Scaffold(
            containerColor = if (isDarkMode) Color.Transparent else StreamForgeLightColors.Slate50,
            topBar = {
                Box(
                    modifier = Modifier.onGloballyPositioned { coords ->
                        val bottomInRoot = coords.boundsInRoot().bottom / density.density
                        val heightDp = coords.size.height / density.density
                        val measured = maxOf(bottomInRoot, heightDp)
                        if (measured >= 48f) {
                            topBarBottomDp = measured
                        }
                    },
                ) {
                    NativeTopBar(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it },
                        proxyConfig = snapshot.proxyConfig,
                        historyCount = snapshot.watchHistory.size,
                        canBackup = canBackup,
                        isDarkMode = isDarkMode,
                        onToggleDarkMode = { StreamForgeLightColors.toggleDarkMode(context) },
                        onOpenProxy = { showProxyDialog = true },
                        onOpenRestore = { restoreLauncher.launch(arrayOf("application/json", "*/*")) },
                        onExportBackup = { backupLauncher.launch("cloudstream-forge-backup.json") },
                    )
                }
            },
        ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (!statusBanner.isNullOrBlank()) {
                Surface(
                    color = StreamForgeLightColors.Emerald50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = statusBanner ?: "",
                            fontSize = 11.5.sp,
                            color = StreamForgeLightColors.Emerald700,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = StreamForgeIcons.Close,
                            contentDescription = "关闭提示",
                            tint = StreamForgeLightColors.Emerald700,
                            modifier = Modifier
                                .size(15.dp)
                                .clickable { statusBanner = null },
                        )
                    }
                }
            }

            when (activeTab) {
                NativeTab.EXTRACTOR -> NativeWebParityExtractorScreen(
                    snapshot = snapshot,
                    playlistSummaryMap = playlistSummaryMap,
                    prefilledQuickUrl = prefilledQuickUrl,
                    onConsumePrefilledUrl = { prefilledQuickUrl = null },
                    isProbingUrl = isProbingUrl,
                    onResumeHistory = { item -> resumeHistoryItem(item) },
                    onOpenHistoryPlayPage = { item -> openHistoryPlayPage(item) },
                    onPlayNextHistoryEpisode = { item -> playNextHistoryEpisode(item) },
                    onSelectWorkspace = { wsId ->
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                NativeStore.setActiveWorkspace(context, wsId)
                            }
                            snapshot = updated
                        }
                    },
                    onOpenBrowser = { url -> launchPlayableInAppBrowser(url) },
                    onPlayDirectUrl = { directUrl ->
                        val clean = directUrl.trim()
                        val isHls = NativeStore.isHlsStreamUrl(clean)
                        launchPlayerWithHistory(
                            title = clean.substringAfterLast('/').substringBefore('?').ifBlank { "直链播放" },
                            siteName = "直链播放",
                            pageUrl = clean,
                            streamUrl = clean,
                            posterUrl = "",
                            episodeLabel = "",
                            isHls = isHls,
                            useProxy = snapshot.proxyConfig.enabled,
                        )
                    },
                    onPlayVodEpisode = { item, episode, lineEpisodes, epIndex, useProxy ->
                        playVodEpisodeInYoutube(item, episode, lineEpisodes, epIndex, useProxy)
                    },
                    onOpenVodDetail = { vodItem, itemProxy ->
                        detailVodPair = vodItem to itemProxy
                    },
                    onSearchVodModal = { site ->
                        vodSearchSite = site
                        savedVodSearchSiteId = site.id
                    },
                    onOpenAggregateSearch = {
                        showAggregateSearchDialog = true
                    },
                    onOpenImportSources = {
                        showImportSourcesDialog = true
                    },
                    onOpenBatchProbe = {
                        showBatchProbeDialog = true
                    },
                    onOpenVerifyQueue = {
                        showVerifyQueueDialog = true
                    },
                    onOpenAutoPipeline = { initialUrl ->
                        autoPipelineInitialUrl = initialUrl
                        showAutoPipelineDialog = true
                    },
                    onOpenManualLab = {
                        showManualExtractorLab = true
                    },
                    onOpenDeepDebug = { wsId, site ->
                        deepDebugPair = wsId to site
                    },
                    onEnableAllSites = { wsId ->
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                NativeStore.batchSetWorkspaceSitesEnabled(context, wsId, true)
                            }
                            snapshot = updated
                            statusBanner = "已启用当前仓库全部站点"
                            Toast.makeText(context, "已启用全部站点", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRequestPruneDisabled = {
                        showPruneDisabledConfirm = true
                    },
                    onProbeUrl = { rawUrl ->
                        if (!isProbingUrl) {
                            isProbingUrl = true
                            scope.launch {
                                try {
                                    val res = withContext(Dispatchers.IO) {
                                        NativeStore.probeSiteUrl(rawUrl, snapshot.proxyConfig.enabled)
                                    }
                                    probeResult = res
                                } finally {
                                    isProbingUrl = false
                                }
                            }
                        }
                    },
                    onOpenAsrPanel = { openNativeAsrControlPanel() },
                    onOpenRestore = { restoreLauncher.launch(arrayOf("application/json", "*/*")) },
                    onOpenRepoTab = { activeTab = NativeTab.REPO },
                    onAddWorkspace = { showAddWorkspaceDialog = true },
                    onAddSite = { showAddSiteDialog = true },
                    onManageSite = { wsId, site ->
                        editingSitePair = wsId to site
                    },
                    onToggleSiteProxy = { wsId, siteId ->
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                NativeStore.toggleSiteProxy(context, wsId, siteId)
                            }
                            snapshot = updated
                            val nowProxy = updated.workspaces
                                .firstOrNull { it.id == wsId }
                                ?.sites
                                ?.firstOrNull { it.id == siteId }
                                ?.useProxy == true
                            Toast.makeText(
                                context,
                                if (nowProxy) "已切换为代理模式" else "已切换为直连模式",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    onSnapshotMutated = { updatedSnap ->
                        snapshot = updatedSnap
                    },
                )

                NativeTab.MEMORY -> NativeMemoryAndHistoryScreen(
                    snapshot = snapshot,
                    playlistSummaryMap = playlistSummaryMap,
                    favorites = favorites,
                    favoriteKeySet = favoriteKeySet,
                    onResumeHistory = { item -> resumeHistoryItem(item) },
                    onOpenHistoryPlayPage = { item -> openHistoryPlayPage(item) },
                    onPlayNextHistoryEpisode = { item -> playNextHistoryEpisode(item) },
                    onToggleHistoryFavorite = { item ->
                        scope.launch {
                            val (nowFav, updatedFavs) = withContext(Dispatchers.IO) {
                                val savedPl = NativeStore.getHistoryPlaylist(context, item.key)
                                NativeStore.toggleFavoriteFromHistory(context, item, savedPl)
                            }
                            favorites = updatedFavs
                            Toast.makeText(context, if (nowFav) "已加入我的收藏" else "已取消收藏", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onPlayFavorite = { fav ->
                        if (fav.streamUrl.isNotBlank()) {
                            launchPlayerWithHistory(
                                fav.title,
                                fav.siteName,
                                fav.baseUrl,
                                fav.streamUrl,
                                fav.posterUrl,
                                fav.episodeLabel,
                                fav.isHls,
                                fav.useProxy || snapshot.proxyConfig.enabled,
                                fav.playlistJson,
                                if (fav.playlistJson.isNotBlank()) 0 else -1,
                            )
                        } else if (fav.baseUrl.isNotBlank()) {
                            launchPlayableInAppBrowser(fav.baseUrl)
                        } else {
                            Toast.makeText(context, "该收藏暂无直连播放地址", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onOpenFavoriteSite = { fav ->
                        if (fav.baseUrl.isNotBlank()) {
                            launchPlayableInAppBrowser(fav.baseUrl)
                        }
                    },
                    onRemoveFavorite = { favKey ->
                        scope.launch {
                            val updatedFavs = withContext(Dispatchers.IO) {
                                NativeStore.removeFavorite(context, favKey)
                            }
                            favorites = updatedFavs
                        }
                    },
                    onClearFavorites = {
                        scope.launch {
                            val updatedFavs = withContext(Dispatchers.IO) {
                                NativeStore.clearFavorites(context)
                            }
                            favorites = updatedFavs
                            Toast.makeText(context, "已清空收藏片单", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onManageHistory = { item ->
                        editingHistoryKey = item.key
                    },
                    onDeleteHistory = { key ->
                        scope.launch {
                            val (updated, pMap) = withContext(Dispatchers.IO) {
                                NativeStore.removeWatchHistory(context, key) to NativeStore.getSavedPlaylistSummaryMap(context)
                            }
                            snapshot = updated
                            playlistSummaryMap = pMap
                        }
                    },
                    onRequestClearHistory = {
                        showClearHistoryConfirm = true
                    },
                    onBatchDeleteHistory = { keys ->
                        if (keys.isNotEmpty()) {
                            scope.launch {
                                val (updated, pMap) = withContext(Dispatchers.IO) {
                                    NativeStore.batchRemoveWatchHistory(context, keys) to NativeStore.getSavedPlaylistSummaryMap(context)
                                }
                                snapshot = updated
                                playlistSummaryMap = pMap
                                statusBanner = "已批量删除 ${keys.size} 条观看历史"
                                Toast.makeText(context, "已删除 ${keys.size} 条记录", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onBatchMarkHistoryCompleted = { keys, completed ->
                        if (keys.isNotEmpty()) {
                            scope.launch {
                                val updated = withContext(Dispatchers.IO) {
                                    NativeStore.batchMarkWatchHistoryCompleted(context, keys, completed)
                                }
                                snapshot = updated
                                val label = if (completed) "已看完" else "观看中"
                                statusBanner = "已批量将 ${keys.size} 条历史标为「$label」"
                                Toast.makeText(context, "已标为$label", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onBatchAddTagHistory = { keys, rawTag ->
                        if (keys.isNotEmpty() && rawTag.isNotBlank()) {
                            scope.launch {
                                val updated = withContext(Dispatchers.IO) {
                                    NativeStore.batchAddTagToWatchHistory(context, keys, rawTag)
                                }
                                snapshot = updated
                                statusBanner = "已为 ${keys.size} 条历史添加标签「${rawTag.trim()}」"
                                Toast.makeText(context, "批量加标签成功", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onExportWatchHistory = {
                        scope.launch {
                            val json = withContext(Dispatchers.IO) {
                                NativeStore.exportWatchHistoryOnlyJson(context)
                            }
                            pendingExportJson = json
                            exportJsonLauncher.launch("cloudstream-watch-history.json")
                        }
                    },
                    onOpenMemorySite = { host ->
                        launchPlayableInAppBrowser("https://$host")
                    },
                    onToggleMemoryProxy = { host ->
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                NativeStore.toggleMemoryProxy(context, host)
                            }
                            snapshot = updated
                        }
                    },
                    onPromoteMemorySite = { memory ->
                        val activeWsId = snapshot.activeWorkspace?.id ?: ""
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                NativeStore.addSiteFromMemory(context, activeWsId, memory)
                            }
                            res.onSuccess { updated ->
                                snapshot = updated
                                statusBanner = "已将「${memory.siteName.ifBlank { memory.host }}」加入当前仓库"
                                Toast.makeText(context, "已加入当前仓库", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                Toast.makeText(context, err.message ?: "加入失败", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onPromoteAllPlayableMemories = {
                        val activeWsId = snapshot.activeWorkspace?.id ?: ""
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                NativeStore.promotePlayableMemoriesToWorkspace(context, activeWsId)
                            }
                            res.onSuccess { (addedCount, updated) ->
                                snapshot = updated
                                statusBanner = "已批量将 $addedCount 个可播站点加入当前仓库"
                                Toast.makeText(context, "批量入库成功：$addedCount 个站点", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                Toast.makeText(context, err.message ?: "批量入库失败", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onEditMemoryRecord = { rec ->
                        editingMemoryRecord = rec
                    },
                    onRetestMemorySite = { rec ->
                        val mainUrl = rec.rawJson.optString("mainUrl", "").trim().ifBlank { "https://${rec.host}" }
                        autoPipelineInitialUrl = mainUrl
                        showAutoPipelineDialog = true
                    },
                    onApplyMemoryRecipe = { rec ->
                        val activeWsId = snapshot.activeWorkspace?.id ?: ""
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                NativeStore.applyMemoryRecipeToWorkspaceSite(context, activeWsId, rec)
                            }
                            res.onSuccess { (msg, updated) ->
                                snapshot = updated
                                statusBanner = msg
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                Toast.makeText(context, err.message ?: "套用配方失败", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onSyncVerifiedSitesToMemory = {
                        scope.launch {
                            val (syncedCnt, updated) = withContext(Dispatchers.IO) {
                                NativeStore.syncVerifiedWorkspaceSitesToMemory(context)
                            }
                            snapshot = updated
                            val msg = if (syncedCnt > 0) "已将 $syncedCnt 个已验站点同步到记忆库" else "暂无待同步的新增已验站点"
                            statusBanner = msg
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onHistoryPosterRecovered = { updatedSnap ->
                        snapshot = updatedSnap
                    },
                    onDeleteMemory = { host ->
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                NativeStore.removeMemoryRecord(context, host)
                            }
                            snapshot = updated
                        }
                    },
                    onRequestClearMemory = {
                        showClearMemoryConfirm = true
                    },
                    onOpenGestureMemory = {
                        showGestureMemoryDialog = true
                    },
                    onOpenSelectiveBackup = {
                        showSelectiveBackupDialog = true
                    },
                    onExportMemoryOnly = {
                        val json = NativeStore.exportSelectiveBackupJson(
                            context,
                            NativeBackupModuleSelection(
                                workspaces = false,
                                history = false,
                                favorites = false,
                                memory = true,
                                proxy = false,
                                playerPrefs = false,
                            ),
                        )
                        copyPlainText(context, "网站记忆库 JSON", json)
                    },
                )

                NativeTab.REPO -> NativeRepoStudioScreen(
                    snapshot = snapshot,
                    publishingWorkspaceId = publishingWorkspaceId,
                    onAddWorkspace = { showAddWorkspaceDialog = true },
                    onPreviewRepo = { ws ->
                        scope.launch {
                            val json = withContext(Dispatchers.IO) { NativeStore.buildRepoJson(ws) }
                            jsonPreviewTitle = "${ws.label} - repo.json"
                            jsonPreviewBody = json
                        }
                    },
                    onPreviewPlugins = { ws ->
                        scope.launch {
                            val json = withContext(Dispatchers.IO) { NativeStore.buildPluginsJson(ws) }
                            jsonPreviewTitle = "${ws.label} - plugins.json"
                            jsonPreviewBody = json
                        }
                    },
                    onCopySources = { ws ->
                        scope.launch {
                            val json = withContext(Dispatchers.IO) { NativeStore.buildSourcesJson(ws) }
                            copyPlainText(context, "sources.json", json)
                        }
                    },
                    onCopyRepoUrl = { ws ->
                        scope.launch {
                            val url = withContext(Dispatchers.IO) {
                                NativeStore.buildPublishedRepoRawUrl(context, ws)
                            }
                            if (url.isNotBlank()) {
                                copyPlainText(context, "订阅链", url)
                            } else {
                                Toast.makeText(context, "请先在「GitHub」页配置云同步仓库或仓库 baseRawUrl", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onInstallCloudStreamRepo = { ws ->
                        scope.launch {
                            val rawUrl = withContext(Dispatchers.IO) {
                                NativeStore.buildPublishedRepoRawUrl(context, ws)
                                    .ifBlank { NativeStore.resolveWorkspaceRepoJsonUrl(ws) }
                            }
                            val launched = NativeStore.launchCloudStreamRepoInstall(context, rawUrl)
                            if (launched) {
                                Toast.makeText(context, "已唤起 CloudStream 一键导入仓库", Toast.LENGTH_SHORT).show()
                            } else {
                                val uri = NativeStore.buildCloudStreamInstallUri(rawUrl)
                                copyPlainText(context, "CloudStream 导入链接", uri)
                                Toast.makeText(context, "未检测到 CloudStream 客户端，已复制 cloudstreamrepo:// 链接", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    onDedupeWorkspace = { ws ->
                        scope.launch {
                            val (removed, updated) = withContext(Dispatchers.IO) {
                                NativeStore.deduplicateWorkspaceSites(context, ws.id)
                            }
                            snapshot = updated
                            val msg = if (removed > 0) "已从「${ws.label}」清理 $removed 个重复站点" else "「${ws.label}」没有重复域名站点"
                            statusBanner = msg
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onShareSources = { ws ->
                        scope.launch {
                            val json = withContext(Dispatchers.IO) { NativeStore.buildSourcesJson(ws) }
                            sharePlainText(context, "${ws.label} sources.json", json)
                        }
                    },
                    onSaveSourcesFile = { ws ->
                        scope.launch {
                            val json = withContext(Dispatchers.IO) { NativeStore.buildSourcesJson(ws) }
                            pendingExportJson = json
                            val safeSlug = ws.id.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').ifBlank { "workspace" }
                            exportJsonLauncher.launch("sources-$safeSlug.json")
                        }
                    },
                    onOpenCodegen = { ws ->
                        codegenWorkspace = ws
                    },
                    onShowQr = { ws ->
                        val url = NativeStore.buildPublishedRepoRawUrl(context, ws)
                            .ifBlank { NativeStore.resolveWorkspaceRepoJsonUrl(ws) }
                        qrCodeDialogPair = url to ws.label
                    },
                    onExportZip = { ws ->
                        scope.launch {
                            val zipBytes = withContext(Dispatchers.IO) {
                                NativeStore.exportFullGradleRepoZipBytes(ws)
                            }
                            pendingExportZipBytes = zipBytes
                            val safeSlug = ws.id.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').ifBlank { "workspace" }
                            exportZipLauncher.launch("cloudstream-repo-$safeSlug.zip")
                        }
                    },
                    onEditWorkspace = { ws ->
                        editingWorkspace = ws
                    },
                    onPublishWorkspace = { ws ->
                        val issues = NativeStore.validateCloudStreamRepo(ws)
                        val errors = issues.filter { it.first == "error" }
                        val warnings = issues.filter { it.first == "warn" }
                        if (errors.isNotEmpty()) {
                            val msg = "发布前校验未通过：${errors.first().second}"
                            statusBanner = msg
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        } else {
                            if (warnings.isNotEmpty()) {
                                Toast.makeText(context, "校验提醒：${warnings.first().second}", Toast.LENGTH_SHORT).show()
                            }
                            gitHubPublishTargetWs = ws
                            showGitHubPublishModal = true
                        }
                    },
                )

                NativeTab.GITHUB -> NativeGitHubAndSystemScreen(
                    snapshot = snapshot,
                    favoritesCount = favorites.size,
                    crashLogsTick = crashLogsTick,
                    posterCacheTick = posterCacheTick,
                    isCheckingRelease = isCheckingRelease,
                    isCloudSyncing = isCloudSyncing,
                    cloudSyncTick = cloudSyncTick,
                    cloudSyncStatus = cloudSyncStatus,
                    preferNativeStart = preferNativeStart,
                    onTogglePreferNativeStart = { enabled ->
                        preferNativeStart = enabled
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                NativeStore.setPreferNativeStart(context, enabled)
                            }
                            Toast.makeText(
                                context,
                                if (enabled) "已开启：下次冷启动直进纯原生（零 WebView）" else "已关闭：下次冷启动恢复默认 Web 版",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    onOpenProxy = { showProxyDialog = true },
                    onOpenAsrPanel = { openNativeAsrControlPanel() },
                    onOpenCrashLogs = { showCrashLogsDialog = true },
                    onOpenDebugLogs = { showDebugLogsDialog = true },
                    onOpenPosterCodecSettings = { showPosterCodecDialog = true },
                    onClearPosterCache = {
                        scope.launch {
                            val (deletedPosters, deletedCatalogs) = withContext(Dispatchers.IO) {
                                NativePosterLoader.clearAllCaches(context) to NativeCatalogCache.clearAll(context)
                            }
                            posterCacheTick++
                            Toast.makeText(
                                context,
                                "已手动清除封面 $deletedPosters 项、持久片单 $deletedCatalogs 项",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    onExportBackup = { backupLauncher.launch("cloudstream-forge-backup.json") },
                    onOpenRestore = { restoreLauncher.launch(arrayOf("application/json", "*/*")) },
                    onOpenSelectiveBackup = { showSelectiveBackupDialog = true },
                    onOpenKeystoreGenerator = { showKeystoreDialog = true },
                    onOpenGestureMemory = { showGestureMemoryDialog = true },
                    onOpenSmartBrain = { showSmartBrainDialog = true },
                    onOpenDeepWorkbench = {
                        val activeWs = snapshot.activeWorkspace ?: snapshot.workspaces.firstOrNull { it.sites.isNotEmpty() }
                        val firstSite = activeWs?.sites?.firstOrNull()
                        if (activeWs != null && firstSite != null) {
                            deepDebugPair = activeWs.id to firstSite
                        } else {
                            Toast.makeText(context, "当前仓库暂无站点，请先在「提取」页添加站点", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onOpenSilentSniff = { showSilentSniffDialog = true },
                    onOpenGitHubDirectPublish = {
                        gitHubPublishTargetWs = snapshot.activeWorkspace ?: snapshot.workspaces.firstOrNull()
                        showGitHubPublishModal = true
                    },
                    onRefreshSnapshot = {
                        scope.launch {
                            NativePosterLoader.clearFailedCache()
                            val reloaded = withContext(Dispatchers.IO) {
                                NativeStore.loadSnapshot(context, forceReload = true)
                            }
                            snapshot = reloaded
                            posterCacheTick++
                            Toast.makeText(context, "已刷新缓存并重置海报重试", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onCheckRelease = { repoText, versionText ->
                        if (!isCheckingRelease) {
                            isCheckingRelease = true
                            scope.launch {
                                try {
                                    val res = withContext(Dispatchers.IO) {
                                        val r = NativeStore.checkLatestGitHubRelease(
                                            rawRepo = repoText,
                                            currentVersion = versionText,
                                            useProxy = snapshot.proxyConfig.enabled,
                                            currentVersionCode = NativeStore.getInstalledVersionCode(context),
                                        )
                                        NativeStore.recordLastUpdateCheckAtMs(context)
                                        r
                                    }
                                    releaseResult = res
                                } finally {
                                    isCheckingRelease = false
                                }
                            }
                        }
                    },
                    onSaveCloudConfig = { token, repoSlug, branch ->
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                NativeStore.saveGitHubSyncConfig(context, token, repoSlug, branch)
                            }
                            cloudSyncTick++
                            cloudSyncStatus = true to "已保存云同步配置"
                            Toast.makeText(context, "已保存云同步配置", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onClearCloudToken = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                NativeStore.clearGitHubToken(context)
                            }
                            cloudSyncTick++
                            cloudSyncStatus = true to "已清除本地 Token"
                            Toast.makeText(context, "已清除本地 Token", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onPushCloudBackup = { token, repoSlug, branch ->
                        if (!isCloudSyncing) {
                            isCloudSyncing = true
                            cloudSyncStatus = null
                            scope.launch {
                                try {
                                    val res = withContext(Dispatchers.IO) {
                                        NativeStore.pushCloudBackupToGitHub(
                                            context = context,
                                            rawToken = token,
                                            rawRepoSlug = repoSlug,
                                            rawBranch = branch,
                                            useProxy = snapshot.proxyConfig.enabled,
                                        )
                                    }
                                    cloudSyncStatus = res.ok to res.message
                                    if (res.ok) cloudSyncTick++
                                    Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                                } finally {
                                    isCloudSyncing = false
                                }
                            }
                        }
                    },
                    onPullCloudBackup = { token, repoSlug, branch ->
                        if (!isCloudSyncing) {
                            isCloudSyncing = true
                            cloudSyncStatus = null
                            scope.launch {
                                try {
                                    val res = withContext(Dispatchers.IO) {
                                        NativeStore.pullCloudBackupFromGitHub(
                                            context = context,
                                            rawToken = token,
                                            rawRepoSlug = repoSlug,
                                            rawBranch = branch,
                                            useProxy = snapshot.proxyConfig.enabled,
                                        )
                                    }
                                    cloudSyncStatus = res.ok to res.message
                                    if (res.ok) {
                                        val (reloaded, reloadedFavs, reloadedPrefs) = withContext(Dispatchers.IO) {
                                            val snap = NativeStore.loadSnapshot(context, forceReload = true)
                                            Triple(snap, NativeStore.getFavorites(context), NativeStore.getPlayerPrefs(context))
                                        }
                                        val reloadedPMap = withContext(Dispatchers.IO) {
                                            NativeStore.getSavedPlaylistSummaryMap(context)
                                        }
                                        snapshot = reloaded
                                        favorites = reloadedFavs
                                        playerPrefs = reloadedPrefs
                                        playlistSummaryMap = reloadedPMap
                                        cloudSyncTick++
                                    }
                                    Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                                } finally {
                                    isCloudSyncing = false
                                }
                            }
                        }
                    },
                    onBackToWebShell = onBackToWebShell,
                    onCloudSnapshotReloaded = {
                        scope.launch {
                            val (reloaded, reloadedFavs, reloadedPrefs, reloadedPMap) = withContext(Dispatchers.IO) {
                                val snap = NativeStore.loadSnapshot(context, forceReload = true)
                                val favs = NativeStore.getFavorites(context)
                                val prefs = NativeStore.getPlayerPrefs(context)
                                val pMap = NativeStore.getSavedPlaylistSummaryMap(context)
                                listOf(snap, favs, prefs, pMap)
                            }
                            @Suppress("UNCHECKED_CAST")
                            snapshot = reloaded as NativeAppSnapshot
                            @Suppress("UNCHECKED_CAST")
                            favorites = reloadedFavs as List<NativeFavoriteItem>
                            playerPrefs = reloadedPrefs as NativePlayerPrefs
                            @Suppress("UNCHECKED_CAST")
                            playlistSummaryMap = reloadedPMap as Map<String, Pair<Int, Int>>
                            cloudSyncTick++
                        }
                    },
                    onCloudConfigSaved = {
                        cloudSyncTick++
                    },
                    onSaveUpdateRepo = { repo ->
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                NativeStore.saveUpdateRepo(context, repo)
                            }
                            snapshot = updated
                            Toast.makeText(context, "已保存更新仓库", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }
        }
    }

        if (!isFullPlayerExpanded && (searchTargetSite != null || (showAggregateSearchDialog && activeWsForSearch != null))) {
            val isAggregateMode = searchTargetSite == null
            val targetWsId = activeWsForSearch?.id ?: ""
            val vodSessionKey = searchTargetSite?.id ?: "__aggregate__"
            NativeVodSearchDialog(
                site = searchTargetSite,
                sites = activeWsForSearch?.sites ?: emptyList(),
                globalProxyEnabled = snapshot.proxyConfig.enabled,
                favoriteKeySet = favoriteKeySet,
                browserReturnTick = browserReturnTick,
                preservedState = vodSearchSessions[vodSessionKey],
                onStateChanged = { nextState -> vodSearchSessions[vodSessionKey] = nextState },
                onPersistDiscoveredCatalogs = { siteId, discoveredCats, discoveredDirs, activeTpl ->
                    if (targetWsId.isNotBlank() && siteId.isNotBlank()) {
                        scope.launch {
                            val latest = withContext(Dispatchers.IO) {
                                NativeStore.persistSiteDiscoveredCatalogs(
                                    context = context,
                                    workspaceId = targetWsId,
                                    siteId = siteId,
                                    catalogs = discoveredCats,
                                    searchTemplates = discoveredDirs,
                                    activeSearchTemplate = activeTpl,
                                )
                            }
                            snapshot = latest
                            latest.workspaces.firstOrNull { it.id == targetWsId }
                                ?.sites?.firstOrNull { it.id == siteId }
                                ?.let { refreshed -> vodSearchSite = refreshed }
                        }
                    }
                },
                onOpenPosterCodecSettings = { showPosterCodecDialog = true },
                onToggleFavorite = { vodItem, lineEpisodes, useProxy ->
                    scope.launch {
                        val (nowFav, updatedFavs) = withContext(Dispatchers.IO) {
                            NativeStore.toggleFavoriteFromVod(context, vodItem, lineEpisodes, useProxy)
                        }
                        favorites = updatedFavs
                        Toast.makeText(context, if (nowFav) "已加入我的收藏" else "已取消收藏", Toast.LENGTH_SHORT).show()
                    }
                },
                onDismiss = {
                    vodSearchSessions.remove(vodSessionKey)
                    vodSearchSite = null
                    savedVodSearchSiteId = null
                    showAggregateSearchDialog = false
                },
                onOpenBrowser = { url ->
                    launchPlayableInAppBrowser(url)
                },
                onVerifyAndRetry = { url, onVerified ->
                    pendingBrowserCaptureCallback = { captured ->
                        val targetUrl = captured?.url.orEmpty().ifBlank { url }
                        if (!captured?.cookies.isNullOrBlank()) {
                            NativeStore.saveEphemeralHostSession(
                                rawUrl = targetUrl,
                                cookieHeader = captured?.cookies.orEmpty(),
                                userAgent = captured?.userAgent.orEmpty(),
                            )
                        }
                        onVerified()
                    }
                    val intent = Intent(context, InAppBrowserActivity::class.java).apply {
                        putExtra(InAppBrowserActivity.EXTRA_URL, url)
                        putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_PASS, true)
                        putExtra(InAppBrowserActivity.EXTRA_AUTO_CAPTURE_HTML, false)
                        putExtra(InAppBrowserActivity.EXTRA_VERIFY_ONLY, true)
                        putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_STREAM, false)
                    }
                    browserCaptureLauncher.launch(intent)
                },
                onDiscoveredEndpoints = { endpoints ->
                    if (targetWsId.isNotBlank() && endpoints.isNotEmpty()) {
                        scope.launch {
                            val latest = withContext(Dispatchers.IO) {
                                NativeStore.saveDiscoveredCmsEndpointsBatch(context, targetWsId, endpoints)
                            }
                            snapshot = latest
                        }
                    }
                },
                onOpenDetail = { vodItem, itemProxy ->
                    detailVodPair = vodItem to itemProxy
                },
                onPlayEpisode = { item, episode, lineEpisodes, epIndex ->
                    val proxyForPlay = if (isAggregateMode) {
                        activeWsForSearch?.sites?.firstOrNull { it.baseUrl == item.sourceBaseUrl }?.useProxy == true || snapshot.proxyConfig.enabled
                    } else {
                        searchTargetSite?.useProxy == true || snapshot.proxyConfig.enabled
                    }
                    playVodEpisodeInYoutube(item, episode, lineEpisodes, epIndex, proxyForPlay)
                },
            )
        }

        if (!isFullPlayerExpanded && detailTarget != null) {
            val (detailItem, detailUseProxy) = detailTarget
            NativeVodDetailDialog(
                initialItem = detailItem,
                useProxy = detailUseProxy,
                isFavorite = favoriteKeySet.contains(
                    NativeStore.resolveFavoriteKey(detailItem.title, detailItem.sourceSiteName, detailItem.id)
                ) || favoriteKeySet.contains(
                    NativeStore.resolveFavoriteKey(detailItem.title, detailItem.sourceSiteName)
                ),
                onDismiss = { detailVodPair = null },
                onToggleFavorite = { latestItem, lineEpisodes ->
                    scope.launch {
                        val (nowFav, updatedFavs) = withContext(Dispatchers.IO) {
                            NativeStore.toggleFavoriteFromVod(context, latestItem, lineEpisodes, detailUseProxy)
                        }
                        favorites = updatedFavs
                        Toast.makeText(context, if (nowFav) "已加入我的收藏" else "已取消收藏", Toast.LENGTH_SHORT).show()
                    }
                },
                onCopyStreamUrl = { url ->
                    copyPlainText(context, "播放流链接", url)
                },
                onOpenBrowser = { url ->
                    launchPlayableInAppBrowser(url)
                },
                onPlayEpisode = { latestItem, episode, lineEpisodes, epIndex ->
                    playVodEpisodeInYoutube(latestItem, episode, lineEpisodes, epIndex, detailUseProxy)
                },
            )
        }

        youtubeSession?.let { activeYt ->
            NativeYoutubePlayerOverlay(
                session = activeYt,
                snapshot = snapshot,
                playerPrefs = playerPrefs,
                topBarBottomDp = topBarBottomDp,
                onMinimizedChange = { isMin ->
                    val cur = youtubeSession ?: return@NativeYoutubePlayerOverlay
                    if (cur.minimized != isMin) {
                        youtubeSession = if (!isMin) {
                            cur.copy(minimized = false, originTabName = activeTab.name)
                        } else {
                            cur.copy(minimized = true)
                        }
                    }
                },
                onUpdateSession = { nextSession ->
                    youtubeSession = nextSession
                    if (nextSession.historyKey.isNotBlank() && nextSession.episodeIndex >= 0) {
                        scope.launch {
                            val (updated, pMap) = withContext(Dispatchers.IO) {
                                NativeStore.updateHistoryPlaylistIndex(context, nextSession.historyKey, nextSession.episodeIndex)
                                val snap = NativeStore.updateWatchProgress(
                                    context = context,
                                    itemKey = nextSession.historyKey,
                                    positionMs = nextSession.startPositionMs,
                                    durationMs = 0L,
                                    episodeLabel = nextSession.episodeLabel,
                                    streamUrl = nextSession.streamUrl,
                                    isHls = nextSession.isHls,
                                )
                                snap to NativeStore.getSavedPlaylistSummaryMap(context)
                            }
                            snapshot = updated
                            playlistSummaryMap = pMap
                        }
                    }
                },
                onPersistProgress = { histKey, posMs, durMs, epLabel, stUrl, hlsFlag ->
                    if (histKey.isNotBlank()) {
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                NativeStore.updateWatchProgress(
                                    context = context,
                                    itemKey = histKey,
                                    positionMs = posMs,
                                    durationMs = durMs,
                                    episodeLabel = epLabel,
                                    streamUrl = stUrl,
                                    isHls = hlsFlag,
                                )
                            }
                            snapshot = updated
                        }
                    }
                },
                onUpdateTags = { histKey, nextTags ->
                    scope.launch {
                        val updated = withContext(Dispatchers.IO) {
                            NativeStore.updateWatchHistoryTags(context, histKey, nextTags)
                        }
                        snapshot = updated
                    }
                },
                onSwitchHistoryItem = { nextItem ->
                    resumeHistoryItem(nextItem, fromStart = false)
                },
                onOpenHistoryPlayPage = { nextItem ->
                    openHistoryPlayPage(nextItem)
                },
                onOpenLandscapeFullscreen = { curSession, curPosMs ->
                    openLandscapeComposePlayer(curSession, curPosMs)
                },
                onOpenAsrSettings = { openNativeAsrControlPanel() },
                onOpenInBrowser = { url -> launchPlayableInAppBrowser(url) },
                onRecaptureHistoryItem = { targetItem ->
                    silentSniffHistoryIntoYoutubeSession(targetItem, fromStart = false, fallbackToBrowserOnFail = false)
                },
                onBrowserRecaptureHistoryItem = { targetItem ->
                    recaptureHistoryItemViaBrowser(targetItem)
                },
                onClose = { youtubeSession = null },
            )
        }
    }

    if (!isFullPlayerExpanded && showProxyDialog) {
        NativeProxySettingsDialog(
            initial = snapshot.proxyConfig,
            activeWorkspace = snapshot.activeWorkspace,
            onBatchSetWorkspaceProxy = { wsId, targetUseProxy ->
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.batchSetWorkspaceProxy(context, wsId, targetUseProxy)
                    }
                    snapshot = updated
                    Toast.makeText(
                        context,
                        if (targetUseProxy) "当前仓库已全部设为走代理" else "当前仓库已全部设为默认直连",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
            onDismiss = { showProxyDialog = false },
            onSave = { updatedCfg ->
                showProxyDialog = false
                scope.launch {
                    val updatedSnap = withContext(Dispatchers.IO) {
                        NativeStore.saveProxyConfig(context, updatedCfg)
                    }
                    snapshot = updatedSnap
                    Toast.makeText(
                        context,
                        if (updatedCfg.enabled) "SOCKS5 代理已开启 (:${updatedCfg.port})" else "SOCKS5 代理已关闭",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
        )
    }

    if (showAddWorkspaceDialog) {
        NativeAddWorkspaceDialog(
            onDismiss = { showAddWorkspaceDialog = false },
            onAdd = { label, category ->
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.addWorkspace(context, label, category)
                    }
                    res.onSuccess { updated ->
                        snapshot = updated
                        showAddWorkspaceDialog = false
                        Toast.makeText(context, "已创建仓库「$label」", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "创建失败", Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
    }

    if (showAddSiteDialog) {
        NativeAddSiteDialog(
            onDismiss = { showAddSiteDialog = false },
            onAdd = { name, url, useProxy ->
                val targetWsId = snapshot.activeWorkspace?.id ?: ""
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.addSite(context, targetWsId, name, url, useProxy)
                    }
                    res.onSuccess { updated ->
                        snapshot = updated
                        showAddSiteDialog = false
                        Toast.makeText(context, "已新增站点", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "新增失败", Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
    }

    val sitePair = editingSitePair
    if (!isFullPlayerExpanded && sitePair != null) {
        val (wsId, site) = sitePair
        val otherWorkspaces = snapshot.workspaces.filter { it.id != wsId }
        NativeSiteManageDialog(
            site = site,
            otherWorkspaces = otherWorkspaces,
            onDismiss = { editingSitePair = null },
            onOpenBrowser = {
                launchPlayableInAppBrowser(site.baseUrl)
            },
            onSearchVod = {
                editingSitePair = null
                vodSearchSite = site
                savedVodSearchSiteId = site.id
            },
            onOpenDeepDebug = {
                editingSitePair = null
                deepDebugPair = wsId to site
            },
            onSaveDetails = { newName, newUrl, newLang, newStatus, newHomeUrl, newSearchTpl, newLocked ->
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.updateSiteDetails(
                            context = context,
                            workspaceId = wsId,
                            siteId = site.id,
                            rawName = newName,
                            rawBaseUrl = newUrl,
                            language = newLang,
                            pluginStatus = newStatus,
                            homePageUrl = newHomeUrl,
                            searchUrlTemplate = newSearchTpl,
                            searchTemplateLocked = newLocked,
                        )
                    }
                    res.onSuccess { updated ->
                        snapshot = updated
                        editingSitePair = null
                        Toast.makeText(context, "已保存站点修改", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "保存失败", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onReextractFromHome = { targetHomeUrl, keepLocked ->
                scope.launch {
                    val cleanTarget = NativeStore.normalizeHttpUrlInput(targetHomeUrl)
                    if (cleanTarget.isEmpty()) {
                        Toast.makeText(context, "请输入有效的自定义首页入口 URL", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    Toast.makeText(context, "正按入口重新抓取规则...", Toast.LENGTH_SHORT).show()
                    val (ext, updated) = withContext(Dispatchers.IO) {
                        val r = NativeStore.autoExtractSiteRules(cleanTarget, site.useProxy)
                        val snapAfter = if (r.ok) {
                            val nextHome = NativeStore.normalizeHomePageUrl(cleanTarget, site.baseUrl)
                            val resSave = NativeStore.updateSiteDetails(
                                context = context,
                                workspaceId = wsId,
                                siteId = site.id,
                                rawName = site.name,
                                rawBaseUrl = site.baseUrl,
                                homePageUrl = nextHome,
                                searchUrlTemplate = if (keepLocked) null else r.searchUrlTemplate,
                                searchTemplateLocked = if (keepLocked) true else null,
                            )
                            val baseSnap = resSave.getOrElse { snapshot }
                            if (r.dynamicPlayer != null || r.detectedStreams.isNotEmpty()) {
                                NativeStore.buildAndApplySuggestedSitePatch(
                                    context = context,
                                    workspaceId = wsId,
                                    siteId = site.id,
                                    detailHtml = "",
                                    bestStreamUrl = r.detectedStreams.firstOrNull().orEmpty(),
                                    bestStreamType = if (r.detectedStreams.firstOrNull()?.contains(".m3u8", ignoreCase = true) == true) "hls" else "",
                                ).second
                            } else {
                                baseSnap
                            }
                        } else {
                            snapshot
                        }
                        r to snapAfter
                    }
                    if (ext.ok) {
                        snapshot = updated
                        val suffix = if (keepLocked) "（已保留锁定的搜索目录）" else ""
                        Toast.makeText(context, "重抓完成：${ext.ruleCount} 项规则$suffix", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, ext.message.ifBlank { "按入口重抓失败" }, Toast.LENGTH_LONG).show()
                    }
                }
            },
            onToggleSearchLocked = { locked ->
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.setSiteSearchTemplateLocked(context, wsId, site.id, locked)
                    }
                    snapshot = updated
                    Toast.makeText(context, if (locked) "已锁定当前搜索目录" else "已解锁搜索目录", Toast.LENGTH_SHORT).show()
                }
            },
            onClearLearnedMemory = {
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.clearLearnedSitePlayerMemory(context, wsId, site.id, site.baseUrl)
                    }
                    snapshot = updated
                    Toast.makeText(context, "已清除该站播放器学习记忆与临时会话，下次验证将重新学习", Toast.LENGTH_SHORT).show()
                }
            },
            onToggleEnabled = {
                editingSitePair = null
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.toggleSiteEnabled(context, wsId, site.id)
                    }
                    snapshot = updated
                }
            },
            onToggleProxy = {
                editingSitePair = null
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.toggleSiteProxy(context, wsId, site.id)
                    }
                    snapshot = updated
                }
            },
            onPinToTop = {
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.pinSiteToTop(context, wsId, site.id)
                    }
                    res.onSuccess { updated ->
                        snapshot = updated
                        editingSitePair = null
                        Toast.makeText(context, "已置顶站点「${site.name}」", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "置顶失败", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDuplicate = {
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.duplicateSite(context, wsId, site.id)
                    }
                    res.onSuccess { updated ->
                        snapshot = updated
                        editingSitePair = null
                        Toast.makeText(context, "已复制站点「${site.name}」", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "复制失败", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onMoveToWorkspace = { targetWs ->
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.moveSiteToWorkspace(context, wsId, site.id, targetWs.id)
                    }
                    res.onSuccess { updated ->
                        snapshot = updated
                        editingSitePair = null
                        statusBanner = "已移动「${site.name}」至「${targetWs.label}」"
                        Toast.makeText(context, "已移至「${targetWs.label}」", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "移动失败", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onCopyToWorkspace = { targetWs ->
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.copySiteToWorkspace(context, wsId, site.id, targetWs.id)
                    }
                    res.onSuccess { updated ->
                        snapshot = updated
                        editingSitePair = null
                        statusBanner = "已将「${site.name}」复制到「${targetWs.label}」（保留原库）"
                        Toast.makeText(context, "已复制到「${targetWs.label}」", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "复制失败", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDelete = {
                editingSitePair = null
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.removeSite(context, wsId, site.id)
                    }
                    snapshot = updated
                    Toast.makeText(context, "已删除站点 ${site.name}", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    if (!isFullPlayerExpanded && editingHistoryItem != null) {
        NativeHistoryManageDialog(
            item = editingHistoryItem,
            tagColorMap = snapshot.tagColorMap,
            globalProxyEnabled = snapshot.proxyConfig.enabled,
            onDismiss = { editingHistoryKey = null },
            onResumeContinue = {
                val target = editingHistoryItem
                resumeHistoryItem(target, fromStart = false)
            },
            onReplayFromStart = {
                val target = editingHistoryItem
                resumeHistoryItem(target, fromStart = true)
            },
            onForceRecapture = {
                val target = editingHistoryItem
                recaptureHistoryItemViaBrowser(target)
            },
            onToggleCompleted = {
                val targetKey = editingHistoryItem.key
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.toggleWatchHistoryCompleted(context, targetKey)
                    }
                    snapshot = updated
                }
            },
            onResetProgress = {
                val targetKey = editingHistoryItem.key
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.resetWatchHistoryProgress(context, targetKey)
                    }
                    snapshot = updated
                    Toast.makeText(context, "已重置观看进度", Toast.LENGTH_SHORT).show()
                }
            },
            onSaveTags = { newTags ->
                val targetKey = editingHistoryItem.key
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.updateWatchHistoryTags(context, targetKey, newTags)
                    }
                    snapshot = updated
                }
            },
            onSetTagColor = { tag, colorIdx ->
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.setTagColor(context, tag, colorIdx)
                    }
                    snapshot = updated
                }
            },
            onSaveNote = { rawNote ->
                val targetKey = editingHistoryItem.key
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.updateWatchHistoryNote(context, targetKey, rawNote)
                    }
                    snapshot = updated
                    Toast.makeText(context, "已保存备注", Toast.LENGTH_SHORT).show()
                }
            },
            onCopyStreamUrl = {
                copyPlainText(context, "流地址", editingHistoryItem.streamUrl)
            },
            onReloadPoster = {
                val target = editingHistoryItem
                val detail = target.detailUrl.ifBlank { target.pageUrl }
                scope.launch {
                    var recoveredUrl = ""
                    val bmp = withContext(Dispatchers.IO) {
                        if (target.posterUrl.isNotBlank()) {
                            NativePosterLoader.evictPosterUrl(context, target.posterUrl)
                        }
                        NativePosterLoader.load(
                            context = context,
                            rawUrl = target.posterUrl,
                            referer = target.referer.ifBlank { detail },
                            useProxy = target.useProxy || snapshot.proxyConfig.enabled,
                            maxDimPx = 280,
                            detailUrl = detail,
                            onPosterRecovered = { newUrl -> recoveredUrl = newUrl },
                        )
                    }
                    if (recoveredUrl.isNotBlank() && recoveredUrl != target.posterUrl) {
                        val updated = withContext(Dispatchers.IO) {
                            NativeStore.updateWatchHistoryPoster(context, target.key, recoveredUrl)
                        }
                        snapshot = updated
                        Toast.makeText(context, "已补抓并更新封面", Toast.LENGTH_SHORT).show()
                    } else if (bmp != null) {
                        Toast.makeText(context, "已重新加载封面", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "暂未获取到新封面", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onOpenPage = { url ->
                launchPlayableInAppBrowser(url)
            },
            onOpenInWorkbench = {
                val targetItem = editingHistoryItem
                editingHistoryKey = null
                val itemHost = NativeStore.extractHost(targetItem.detailUrl.ifBlank { targetItem.pageUrl }).lowercase(Locale.US)
                var matchedPair: Pair<String, NativeSiteItem>? = null
                for (ws in snapshot.workspaces) {
                    val hit = ws.sites.firstOrNull { s ->
                        (itemHost.isNotEmpty() && s.host.equals(itemHost, ignoreCase = true)) ||
                            (targetItem.siteName.isNotBlank() && s.name.equals(targetItem.siteName, ignoreCase = true))
                    }
                    if (hit != null) {
                        matchedPair = ws.id to hit
                        break
                    }
                }
                activeTab = NativeTab.EXTRACTOR
                if (matchedPair != null) {
                    deepDebugPair = matchedPair
                } else {
                    autoPipelineInitialUrl = targetItem.detailUrl.ifBlank { targetItem.pageUrl }
                    showAutoPipelineDialog = true
                }
            },
        )
    }

    if (showClearHistoryConfirm) {
        AlertDialog(
            onDismissRequest = { showClearHistoryConfirm = false },
            containerColor = StreamForgeLightColors.White,
            title = {
                Text(
                    text = "清空观看历史？",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
            },
            text = {
                Text(
                    text = "将清空本地原生存储中的全部 ${snapshot.watchHistory.size} 条观看历史记录，此操作不可撤销。",
                    fontSize = 12.sp,
                    color = StreamForgeLightColors.Slate600,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearHistoryConfirm = false
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                NativeStore.clearWatchHistory(context)
                            }
                            snapshot = updated
                            playlistSummaryMap = emptyMap()
                            Toast.makeText(context, "已清空观看历史", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Rose600),
                ) {
                    Text("确认清空", fontSize = 12.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryConfirm = false }) {
                    Text("取消", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
                }
            },
        )
    }

    if (showClearMemoryConfirm) {
        AlertDialog(
            onDismissRequest = { showClearMemoryConfirm = false },
            containerColor = StreamForgeLightColors.White,
            title = {
                Text(
                    text = "清空全部站点记忆？",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
            },
            text = {
                Text(
                    text = "此操作将清空原生端保存的 ${snapshot.memoryRecords.size} 条站点提取与代理记忆。",
                    fontSize = 12.sp,
                    color = StreamForgeLightColors.Slate600,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearMemoryConfirm = false
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                NativeStore.clearMemoryRecords(context)
                            }
                            snapshot = updated
                            Toast.makeText(context, "已清空站点记忆", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Rose600),
                ) {
                    Text("确认清空", fontSize = 12.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearMemoryConfirm = false }) {
                    Text("取消", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
                }
            },
        )
    }

    val editingWs = editingWorkspace
    if (editingWs != null) {
        NativeRepoEditDialog(
            workspace = editingWs,
            onDismiss = { editingWorkspace = null },
            onSave = { label, category, repoName, desc, author, baseRawUrl ->
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.updateWorkspaceConfig(
                            context = context,
                            workspaceId = editingWs.id,
                            rawLabel = label,
                            rawCategory = category,
                            rawGithubRepoName = repoName,
                            rawDescription = desc,
                            rawAuthor = author,
                            rawBaseRawUrl = baseRawUrl,
                        )
                    }
                    res.onSuccess { updated ->
                        snapshot = updated
                        editingWorkspace = null
                        Toast.makeText(context, "已保存仓库配置", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "保存失败", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDelete = {
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.deleteWorkspace(context, editingWs.id)
                    }
                    res.onSuccess { updated ->
                        snapshot = updated
                        editingWorkspace = null
                        Toast.makeText(context, "已删除仓库「${editingWs.label}」", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "删除失败", Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
    }

    val probeRes = probeResult
    if (!isFullPlayerExpanded && probeRes != null) {
        NativeProbeResultDialog(
            result = probeRes,
            onDismiss = { probeResult = null },
            onAddSite = { name, url ->
                val targetWsId = snapshot.activeWorkspace?.id ?: ""
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.addSite(context, targetWsId, name, url, snapshot.proxyConfig.enabled)
                    }
                    res.onSuccess { updated ->
                        snapshot = updated
                        probeResult = null
                        Toast.makeText(context, "已加入当前仓库", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "添加失败", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onOpenBrowser = { url ->
                launchPlayableInAppBrowser(url)
            },
            onCopyM3u8 = { m3u8Url ->
                copyPlainText(context, "HLS 链接", m3u8Url)
            },
            onPlayM3u8 = { m3u8Url, title ->
                val srcUrl = probeRes.finalUrl.ifBlank { probeRes.url }
                launchPlayerWithHistory(
                    title.ifBlank { "探测流预览" },
                    "",
                    srcUrl,
                    m3u8Url,
                    "",
                    "",
                    true,
                    snapshot.proxyConfig.enabled,
                )
            },
            onAutoExtract = { url ->
                probeResult = null
                autoPipelineInitialUrl = url
                showAutoPipelineDialog = true
            },
        )
    }

    if (!isFullPlayerExpanded && showPosterCodecDialog) {
        NativePosterCodecDialog(
            onDismiss = { showPosterCodecDialog = false },
            onCacheChanged = { posterCacheTick++ },
        )
    }

    // NativeVodSearchDialog & NativeVodDetailDialog are rendered inside the root Box below NativeYoutubePlayerOverlay
    // so the floating/docked video player ALWAYS stays on the topmost layer without being covered.

    if (!isFullPlayerExpanded && showVerifyQueueDialog && activeWsForSearch != null) {
        val targetWs = activeWsForSearch
        NativeVerifyQueueDialog(
            workspaceId = targetWs.id,
            workspaceLabel = targetWs.label,
            sites = targetWs.sites,
            globalProxyEnabled = snapshot.proxyConfig.enabled,
            onDismiss = { showVerifyQueueDialog = false },
            onQueueCompleted = { summary ->
                if (summary.snapshot != null) {
                    snapshot = summary.snapshot
                }
                statusBanner = "真播校验完成：${summary.playableCount}/${summary.totalSites} 站实测可播（CMS ${summary.cmsCount} · SSR/HTML ${summary.htmlSsrCount}）"
            },
            onPlaySampleStream = { item ->
                launchPlayerWithHistory(
                    item.sampleTitle.ifBlank { item.siteName },
                    item.siteName,
                    item.baseUrl,
                    item.sampleStreamUrl,
                    "",
                    item.statusLabel.ifBlank { "真播样本" },
                    NativeStore.isHlsStreamUrl(item.sampleStreamUrl),
                    snapshot.proxyConfig.enabled,
                )
            },
        )
    }

    if (showImportSourcesDialog) {
        NativeRepoImportModal(
            workspaces = snapshot.workspaces,
            activeWorkspaceLabel = snapshot.activeWorkspace?.label ?: "综合影视",
            globalProxyEnabled = snapshot.proxyConfig.enabled,
            preloadedZipBytes = pendingImportZipPair,
            onRequestPickZipFile = {
                repoZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*"))
            },
            onImported = { updatedSnap, msg ->
                snapshot = updatedSnap
                statusBanner = msg
                pendingImportZipPair = null
                showImportSourcesDialog = false
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            },
            onDismiss = {
                pendingImportZipPair = null
                showImportSourcesDialog = false
            },
        )
    }

    if (!isFullPlayerExpanded && showSilentSniffDialog) {
        NativeSilentSniffAndAdblockDialog(
            initialUrl = prefilledQuickUrl?.second.orEmpty(),
            globalProxyEnabled = snapshot.proxyConfig.enabled,
            onPlayStream = { streamUrl, streamTitle, referer, _, isHls, useProxy ->
                val hostLabel = try {
                    java.net.URL(referer.ifBlank { streamUrl }).host.orEmpty().ifBlank { "静默嗅探" }
                } catch (_: Throwable) {
                    "静默嗅探"
                }
                launchPlayerWithHistory(
                    title = streamTitle.ifBlank { "静默嗅探直链" },
                    siteName = hostLabel,
                    pageUrl = referer.ifBlank { streamUrl },
                    streamUrl = streamUrl,
                    posterUrl = "",
                    episodeLabel = "静默嗅探",
                    isHls = isHls,
                    useProxy = useProxy,
                )
            },
            onOpenInAppBrowser = { url ->
                launchPlayableInAppBrowser(url)
            },
            onDismiss = { showSilentSniffDialog = false },
        )
    }

    if (!isFullPlayerExpanded && showBatchProbeDialog && activeWsForSearch != null) {
        val targetWs = activeWsForSearch
        NativeBatchProbeDialog(
            workspaceLabel = targetWs.label,
            sites = targetWs.sites,
            globalProxyEnabled = snapshot.proxyConfig.enabled,
            onDismiss = { showBatchProbeDialog = false },
            onApplyVerified = { items ->
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.applyBatchProbeResults(
                            context = context,
                            workspaceId = targetWs.id,
                            items = items,
                        )
                    }
                    snapshot = updated
                    val count = items.count { it.ok }
                    statusBanner = "已批量标记 $count 个可达站点为已验证"
                    Toast.makeText(context, "已写回 $count 个可达站点", Toast.LENGTH_SHORT).show()
                }
            },
            onPlaySampleM3u8 = { item ->
                launchPlayerWithHistory(
                    item.siteName,
                    item.siteName,
                    item.baseUrl,
                    item.sampleM3u8Url,
                    "",
                    "探测样本",
                    true,
                    snapshot.proxyConfig.enabled,
                )
            },
            onSearchSite = { siteId ->
                val found = targetWs.sites.firstOrNull { it.id == siteId }
                if (found != null) {
                    showBatchProbeDialog = false
                    vodSearchSite = found
                    savedVodSearchSiteId = found.id
                }
            },
        )
    }

    if (showPruneDisabledConfirm && activeWsForSearch != null) {
        val targetWs = activeWsForSearch
        val disabledCount = targetWs.sites.count { !it.enabled }
        AlertDialog(
            onDismissRequest = { showPruneDisabledConfirm = false },
            containerColor = StreamForgeLightColors.White,
            title = {
                Text(
                    text = "清理已禁用站点",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
            },
            text = {
                Text(
                    text = "确定从「${targetWs.label}」中移除全部 $disabledCount 个已禁用站点吗？此操作不可撤销。",
                    fontSize = 12.sp,
                    color = StreamForgeLightColors.Slate600,
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Rose600),
                    shape = RoundedCornerShape(8.dp),
                    onClick = {
                        showPruneDisabledConfirm = false
                        scope.launch {
                            val (removed, updated) = withContext(Dispatchers.IO) {
                                NativeStore.removeDisabledSites(context, targetWs.id)
                            }
                            snapshot = updated
                            statusBanner = "已清理 $removed 个已禁用站点"
                            Toast.makeText(context, "已清理 $removed 个站点", Toast.LENGTH_SHORT).show()
                        }
                    },
                ) {
                    Text("确认清理", fontSize = 12.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPruneDisabledConfirm = false }) {
                    Text("取消", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
                }
            },
        )
    }

    if (showCrashLogsDialog) {
        NativeCrashLogsDialog(
            onDismiss = {
                showCrashLogsDialog = false
                crashLogsTick++
            },
        )
    }

    if (showDebugLogsDialog) {
        NativeDebugLogDialog(
            onDismiss = { showDebugLogsDialog = false },
        )
    }

    val relRes = releaseResult
    if (relRes != null) {
        NativeReleaseCheckDialog(
            result = relRes,
            useProxy = snapshot.proxyConfig.enabled,
            onDismiss = { releaseResult = null },
            onOpenUrl = { url ->
                releaseResult = null
                openExternalUrl(context, url)
            },
        )
    }

    val autoUpd = startupUpdateResult
    if (autoUpd != null) {
        NativeAutoUpdateModal(
            result = autoUpd,
            useProxy = snapshot.proxyConfig.enabled,
            onDismiss = { startupUpdateResult = null },
            onIgnoreVersion = { tag ->
                NativeStore.setDismissedUpdateTag(context, tag)
                startupUpdateResult = null
                Toast.makeText(context, "已忽略版本 $tag", Toast.LENGTH_SHORT).show()
            },
            onOpenReleasePage = { url ->
                startupUpdateResult = null
                openExternalUrl(context, url)
            },
        )
    }

    if (showSelectiveBackupDialog) {
        NativeFullBackupRestoreDialog(
            snapshot = snapshot,
            favoritesCount = favorites.size,
            onDismiss = { showSelectiveBackupDialog = false },
            onRestored = { msg ->
                scope.launch {
                    val reloaded = withContext(Dispatchers.IO) {
                        NativeStore.loadSnapshot(context, forceReload = true)
                    }
                    val nextFavs = withContext(Dispatchers.IO) { NativeStore.getFavorites(context) }
                    val nextPrefs = withContext(Dispatchers.IO) { NativeStore.getPlayerPrefs(context) }
                    val nextPMap = withContext(Dispatchers.IO) { NativeStore.getSavedPlaylistSummaryMap(context) }
                    snapshot = reloaded
                    favorites = nextFavs
                    playerPrefs = nextPrefs
                    playlistSummaryMap = nextPMap
                    statusBanner = msg
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            },
            onExportTextToFile = { json, filename ->
                pendingExportJson = json
                exportJsonLauncher.launch(filename)
            },
        )
    }

    val memEditTarget = editingMemoryRecord
    if (memEditTarget != null) {
        NativeMemoryRuleEditorDialog(
            record = memEditTarget,
            onDismiss = { editingMemoryRecord = null },
            onSaved = { updated ->
                snapshot = updated
                editingMemoryRecord = null
                Toast.makeText(context, "已保存站点记忆规则", Toast.LENGTH_SHORT).show()
            },
        )
    }

    if (showKeystoreDialog) {
        NativeFullKeystoreGeneratorDialog(
            onDismiss = { showKeystoreDialog = false },
        )
    }

    if (showGestureMemoryDialog) {
        NativeFullGestureMemoryDialog(
            snapshot = snapshot,
            onDismiss = { showGestureMemoryDialog = false },
        )
    }

    if (showSmartBrainDialog) {
        NativeFullSmartBrainDialog(
            snapshot = snapshot,
            activeWorkspaceId = snapshot.activeWorkspaceId,
            onDismiss = { showSmartBrainDialog = false },
            onOptimized = { updated, msg ->
                snapshot = updated
                statusBanner = msg
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            },
            onJumpToVerifyQueue = {
                showSmartBrainDialog = false
                showVerifyQueueDialog = true
            },
        )
    }

    val activeDeepPair = deepDebugPair
    if (!isFullPlayerExpanded && activeDeepPair != null) {
        val (debugWsId, debugSite) = activeDeepPair
        val wsSites = snapshot.workspaces.firstOrNull { it.id == debugWsId }?.sites ?: listOf(debugSite)
        NativeDeepExtractorWorkbenchDialog(
            workspaceId = debugWsId,
            initialSite = debugSite,
            allSitesInWorkspace = wsSites,
            onSiteUpdated = { updated, msg ->
                snapshot = updated
                statusBanner = msg
                val refreshedSite = updated.workspaces
                    .firstOrNull { it.id == debugWsId }
                    ?.sites
                    ?.firstOrNull { it.id == debugSite.id }
                if (refreshedSite != null) {
                    deepDebugPair = debugWsId to refreshedSite
                }
            },
            onPlayDirectStream = { streamUrl, title, referer, useProxy ->
                launchPlayerWithHistory(
                    title.ifBlank { debugSite.name },
                    debugSite.name,
                    referer.ifBlank { debugSite.baseUrl },
                    streamUrl,
                    "",
                    "",
                    NativeStore.isHlsStreamUrl(streamUrl),
                    useProxy,
                )
            },
            onDismiss = { deepDebugPair = null },
        )
    }

    if (!isFullPlayerExpanded && showAutoPipelineDialog) {
        val activeWsForPipeline = snapshot.activeWorkspace
        NativeAutoPipelineFullDialog(
            initialUrl = autoPipelineInitialUrl,
            workspaceId = activeWsForPipeline?.id ?: "",
            workspaceLabel = activeWsForPipeline?.label ?: "综合影视",
            globalProxyEnabled = snapshot.proxyConfig.enabled,
            onDismiss = { showAutoPipelineDialog = false },
            onSnapshotChanged = {
                scope.launch {
                    val reloaded = withContext(Dispatchers.IO) {
                        NativeStore.loadSnapshot(context, forceReload = true)
                    }
                    snapshot = reloaded
                }
            },
            onPipelineCompleted = { summary ->
                if (summary.snapshot != null) {
                    snapshot = summary.snapshot
                }
                statusBanner = "自动流水线完成：提取 ${summary.extractedCount}/${summary.totalUrls} · 入库 ${summary.addedToWorkspaceCount} · 记忆 ${summary.memorySavedCount}"
            },
            onPlayDetectedStream = { streamUrl, title, pageUrl ->
                launchPlayerWithHistory(
                    title.ifBlank { "自动提取流" },
                    "",
                    pageUrl,
                    streamUrl,
                    "",
                    "",
                    NativeStore.isHlsStreamUrl(streamUrl),
                    snapshot.proxyConfig.enabled,
                )
            },
            onLaunchBrowserCapture = { url, autoCloseOnPass, autoCaptureHtml, verifyOnly, onResult ->
                pendingBrowserCaptureCallback = onResult
                val intent = Intent(context, InAppBrowserActivity::class.java).apply {
                    putExtra(InAppBrowserActivity.EXTRA_URL, url)
                    putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_PASS, autoCloseOnPass)
                    putExtra(InAppBrowserActivity.EXTRA_AUTO_CAPTURE_HTML, autoCaptureHtml)
                    putExtra(InAppBrowserActivity.EXTRA_VERIFY_ONLY, verifyOnly)
                    putExtra(InAppBrowserActivity.EXTRA_AUTO_CLOSE_ON_STREAM, !autoCloseOnPass && autoCaptureHtml)
                }
                browserCaptureLauncher.launch(intent)
            },
        )
    }

    val cgWs = codegenWorkspace
    if (cgWs != null) {
        NativeFullRepoStudioDeliverablesDialog(
            workspace = cgWs,
            onCopyCode = { fileName, code ->
                copyPlainText(context, fileName, code)
            },
            onSaveFile = { fileName, code ->
                pendingExportJson = code
                exportJsonLauncher.launch(fileName)
            },
            onExportFullGradleZip = { ws ->
                codegenWorkspace = null
                scope.launch {
                    val zipBytes = withContext(Dispatchers.IO) {
                        NativeStore.exportFullGradleRepoZipBytes(ws)
                    }
                    pendingExportZipBytes = zipBytes
                    val safeSlug = ws.id.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').ifBlank { "workspace" }
                    exportZipLauncher.launch("cloudstream-repo-$safeSlug.zip")
                }
            },
            onOpenQr = { repoJsonUrl, title ->
                codegenWorkspace = null
                qrCodeDialogPair = repoJsonUrl to title
            },
            onDismiss = { codegenWorkspace = null },
        )
    }

    if (showGitHubPublishModal) {
        NativeGitHubPublishAndMonitorDialog(
            workspaces = snapshot.workspaces,
            initialWorkspace = gitHubPublishTargetWs ?: snapshot.activeWorkspace,
            useProxy = snapshot.proxyConfig.enabled,
            onOpenQr = { repoJsonUrl, title ->
                qrCodeDialogPair = repoJsonUrl to title
            },
            onPublishedSuccess = { out ->
                cloudSyncStatus = out.ok to out.message
                statusBanner = out.message
                cloudSyncTick++
            },
            onDismiss = { showGitHubPublishModal = false },
        )
    }

    val qrTarget = qrCodeDialogPair
    if (qrTarget != null) {
        NativeQrCodeDialog(
            initialRepoJsonUrl = qrTarget.first,
            workspaceTitle = qrTarget.second,
            onDismiss = { qrCodeDialogPair = null },
        )
    }

    if (!isFullPlayerExpanded && showManualExtractorLab) {
        val targetWsId = snapshot.activeWorkspace?.id ?: snapshot.workspaces.firstOrNull()?.id.orEmpty()
        NativeManualExtractorLabDialog(
            workspaceId = targetWsId,
            useProxy = snapshot.proxyConfig.enabled,
            onOpenInAppBrowser = { url ->
                launchPlayableInAppBrowser(url)
            },
            onWorkspaceUpdated = { updatedSnap, msg ->
                snapshot = updatedSnap
                statusBanner = msg
            },
            onDismiss = { showManualExtractorLab = false },
        )
    }

    if (jsonPreviewTitle != null) {
        val previewLimit = 16_000
        val displayJson = remember(jsonPreviewBody) {
            if (jsonPreviewBody.length <= previewLimit) {
                jsonPreviewBody
            } else {
                buildString(previewLimit + 80) {
                    append(jsonPreviewBody, 0, previewLimit)
                    append("\n\n…（预览已截断，完整共 ")
                    append(jsonPreviewBody.length)
                    append(" 字符；点击下方「复制」可复制全部内容）")
                }
            }
        }
        AlertDialog(
            onDismissRequest = { jsonPreviewTitle = null },
            containerColor = StreamForgeLightColors.White,
            title = {
                Text(
                    text = jsonPreviewTitle ?: "",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
            },
            text = {
                Surface(
                    color = StreamForgeLightColors.Slate900,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                ) {
                    Text(
                        text = displayJson,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = Color(0xFFE2E8F0),
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val rawTitle = jsonPreviewTitle ?: "export.json"
                            val safeName = rawTitle
                                .replace(" - ", "-")
                                .replace(Regex("[^A-Za-z0-9._-]+"), "-")
                                .trim('-')
                                .ifBlank { "export.json" }
                                .let {
                                    if (it.endsWith(".json", ignoreCase = true) || it.endsWith(".kt", ignoreCase = true)) {
                                        it
                                    } else {
                                        "$it.json"
                                    }
                                }
                            pendingExportJson = jsonPreviewBody
                            exportJsonLauncher.launch(safeName)
                        },
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                    ) {
                        Text("存文件", fontSize = 12.sp, color = StreamForgeLightColors.Slate700)
                    }
                    Button(
                        onClick = {
                            copyPlainText(context, jsonPreviewTitle ?: "JSON", jsonPreviewBody)
                            jsonPreviewTitle = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    ) {
                        Text("复制", fontSize = 12.sp)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { jsonPreviewTitle = null }) {
                    Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
                }
            },
        )
    }
}

/**
 * 1:1 replica of TopBar.tsx (white sticky header + original app icon + proxy/restore/backup + 4 mobile tabs).
 */
@Composable
private fun NativeTopBar(
    activeTab: NativeTab,
    onSelectTab: (NativeTab) -> Unit,
    proxyConfig: NativeProxyConfig,
    historyCount: Int,
    canBackup: Boolean,
    isDarkMode: Boolean,
    onToggleDarkMode: () -> Unit,
    onOpenProxy: () -> Unit,
    onOpenRestore: () -> Unit,
    onExportBackup: () -> Unit,
) {
    val headerBg = if (isDarkMode) Color(0xFF0A1124) else StreamForgeLightColors.White
    Surface(color = headerBg) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.clickable { onSelectTab(NativeTab.EXTRACTOR) },
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .then(
                                if (isDarkMode) {
                                    Modifier.border(
                                        1.1.dp,
                                        Brush.linearGradient(
                                            listOf(
                                                StreamForgeLightColors.NeonCyan,
                                                StreamForgeLightColors.NeonViolet,
                                            ),
                                        ),
                                        RoundedCornerShape(7.dp),
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .padding(if (isDarkMode) 1.dp else 0.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.app_icon_mark),
                            contentDescription = "云流源工坊",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(6.dp)),
                        )
                    }
                    Text(
                        text = "云流源工坊",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = StreamForgeLightColors.Slate900,
                        letterSpacing = (-0.2).sp,
                        maxLines = 1,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    // Luminous Dark / Light theme toggle button
                    Surface(
                        color = if (isDarkMode) Color(0xFF281D08) else StreamForgeLightColors.Slate100,
                        border = BorderStroke(
                            1.dp,
                            if (isDarkMode) StreamForgeLightColors.NeonAmber.copy(alpha = 0.65f)
                            else StreamForgeLightColors.Slate300,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onToggleDarkMode() },
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isDarkMode) StreamForgeIcons.Sun else StreamForgeIcons.Moon,
                                contentDescription = if (isDarkMode) "切换浅色模式" else "切换暗黑模式",
                                tint = if (isDarkMode) StreamForgeLightColors.NeonAmber else StreamForgeLightColors.Slate700,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }

                    Surface(
                        color = if (proxyConfig.enabled) StreamForgeLightColors.Violet50 else StreamForgeLightColors.White,
                        border = BorderStroke(
                            1.dp,
                            if (proxyConfig.enabled) {
                                if (isDarkMode) StreamForgeLightColors.NeonViolet.copy(alpha = 0.75f)
                                else StreamForgeLightColors.Violet300
                            } else {
                                StreamForgeLightColors.Slate300
                            },
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onOpenProxy() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (proxyConfig.enabled) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isDarkMode) StreamForgeLightColors.NeonViolet
                                            else StreamForgeLightColors.Violet600,
                                        )
                                )
                            } else {
                                Icon(
                                    imageVector = StreamForgeIcons.Network,
                                    contentDescription = "代理",
                                    tint = StreamForgeLightColors.Slate500,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            Text(
                                text = "代理",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (proxyConfig.enabled) StreamForgeLightColors.Violet800 else StreamForgeLightColors.Slate700,
                                maxLines = 1,
                            )
                        }
                    }

                    Surface(
                        color = StreamForgeLightColors.White,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onOpenRestore() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Upload,
                                contentDescription = "恢复",
                                tint = StreamForgeLightColors.Slate700,
                                modifier = Modifier.size(13.5.dp),
                            )
                            Text(
                                text = "恢复",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Slate700,
                                maxLines = 1,
                            )
                        }
                    }

                    Surface(
                        color = if (canBackup) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
                        border = if (canBackup && isDarkMode) {
                            BorderStroke(1.dp, StreamForgeLightColors.NeonCyan.copy(alpha = 0.7f))
                        } else null,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable(enabled = canBackup) { onExportBackup() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Download,
                                contentDescription = "备份",
                                tint = if (canBackup) StreamForgeLightColors.PureWhite else StreamForgeLightColors.Slate500,
                                modifier = Modifier.size(13.5.dp),
                            )
                            Text(
                                text = "备份",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (canBackup) StreamForgeLightColors.PureWhite else StreamForgeLightColors.Slate500,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = StreamForgeLightColors.Slate100)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NativeTab.values().forEach { tab ->
                    val active = activeTab == tab
                    Box(
                        modifier = Modifier
                            .height(44.dp)
                            .clickable { onSelectTab(tab) }
                            .then(
                                if (active && isDarkMode) {
                                    Modifier.background(
                                        Brush.verticalGradient(
                                            listOf(
                                                Color.Transparent,
                                                StreamForgeLightColors.NeonCyan.copy(alpha = 0.14f),
                                            ),
                                        ),
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = tab.label,
                                fontSize = 12.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) {
                                    if (isDarkMode) StreamForgeLightColors.NeonCyan else StreamForgeLightColors.Blue600
                                } else {
                                    StreamForgeLightColors.Slate600
                                },
                                maxLines = 1,
                            )
                            if (tab == NativeTab.MEMORY && historyCount > 0) {
                                Text(
                                    text = if (historyCount > 99) "99+" else historyCount.toString(),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (active && isDarkMode) StreamForgeLightColors.NeonCyan.copy(alpha = 0.85f)
                                    else StreamForgeLightColors.Slate400,
                                )
                            }
                            if (proxyConfig.enabled) {
                                Surface(
                                    color = StreamForgeLightColors.Violet100,
                                    border = BorderStroke(0.5.dp, StreamForgeLightColors.Violet300),
                                    shape = RoundedCornerShape(4.dp),
                                ) {
                                    Text(
                                        text = "代",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = StreamForgeLightColors.Violet800,
                                        modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                        if (active) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .width(46.dp)
                                    .height(if (isDarkMode) 2.5.dp else 2.dp)
                                    .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                                    .background(
                                        if (isDarkMode) {
                                            Brush.horizontalGradient(
                                                listOf(
                                                    StreamForgeLightColors.NeonCyan,
                                                    StreamForgeLightColors.NeonViolet,
                                                ),
                                            )
                                        } else {
                                            Brush.horizontalGradient(
                                                listOf(
                                                    StreamForgeLightColors.Blue600,
                                                    StreamForgeLightColors.Blue600,
                                                ),
                                            )
                                        },
                                    )
                            )
                        }
                    }
                }
            }

            if (isDarkMode) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.2.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    StreamForgeLightColors.Slate200,
                                    StreamForgeLightColors.NeonCyan.copy(alpha = 0.65f),
                                    StreamForgeLightColors.NeonViolet.copy(alpha = 0.65f),
                                    StreamForgeLightColors.NeonEmerald.copy(alpha = 0.45f),
                                    StreamForgeLightColors.Slate200,
                                ),
                            ),
                        ),
                )
            } else {
                HorizontalDivider(thickness = 1.dp, color = StreamForgeLightColors.Slate200)
            }
        }
    }
}

@Composable
private fun NativeExtractorScreen(
    snapshot: NativeAppSnapshot,
    playlistSummaryMap: Map<String, Pair<Int, Int>>,
    prefilledQuickUrl: Pair<Long, String>?,
    onConsumePrefilledUrl: () -> Unit,
    isProbingUrl: Boolean,
    onResumeHistory: (NativeWatchHistoryItem) -> Unit,
    onPlayNextHistoryEpisode: (NativeWatchHistoryItem) -> Unit,
    onSelectWorkspace: (String) -> Unit,
    onOpenBrowser: (String) -> Unit,
    onPlayDirectUrl: (String) -> Unit,
    onSearchVod: (NativeSiteItem) -> Unit,
    onOpenAggregateSearch: () -> Unit,
    onOpenImportSources: () -> Unit,
    onOpenBatchProbe: () -> Unit,
    onOpenVerifyQueue: () -> Unit,
    onOpenAutoPipeline: (String) -> Unit,
    onOpenManualLab: () -> Unit = {},
    onEnableAllSites: (String) -> Unit,
    onRequestPruneDisabled: () -> Unit,
    onProbeUrl: (String) -> Unit,
    onOpenAsrPanel: () -> Unit,
    onOpenRestore: () -> Unit,
    onOpenRepoTab: () -> Unit,
    onAddWorkspace: () -> Unit,
    onAddSite: () -> Unit,
    onManageSite: (String, NativeSiteItem) -> Unit,
    onToggleSiteProxy: (String, String) -> Unit,
) {
    var quickUrl by remember { mutableStateOf("") }
    LaunchedEffect(prefilledQuickUrl?.first) {
        val incoming = prefilledQuickUrl ?: return@LaunchedEffect
        quickUrl = incoming.second
        onConsumePrefilledUrl()
    }
    val isQuickUrlDirectMedia = remember(quickUrl) { NativeStore.isDirectMediaUrl(quickUrl) }
    var siteQuery by remember { mutableStateOf("") }
    var siteFilter by remember { mutableStateOf(0) } // 0=all, 1=verified, 2=proxy, 3=disabled, 4=cms
    var siteSortMode by remember { mutableStateOf(0) } // 0=default, 1=verified/cms first, 2=name A-Z

    val quickResumeItem = remember(snapshot.watchHistory) {
        snapshot.watchHistory.firstOrNull { !it.completed && it.streamUrl.isNotBlank() }
            ?: snapshot.watchHistory.firstOrNull { it.streamUrl.isNotBlank() }
    }

    val activeWs = snapshot.activeWorkspace
    val filteredSites by remember(activeWs, siteQuery, siteFilter, siteSortMode) {
        derivedStateOf {
            val all = activeWs?.sites ?: emptyList()
            val q = siteQuery.trim().lowercase(Locale.US)
            val baseList = if (q.isEmpty() && siteFilter == 0) {
                all
            } else {
                all.filter { site ->
                    val filterOk = when (siteFilter) {
                        1 -> site.playableVerified
                        2 -> site.useProxy
                        3 -> !site.enabled
                        4 -> site.cmsApiUrl.isNotBlank()
                        else -> true
                    }
                    if (!filterOk) return@filter false
                    q.isEmpty() || site.searchBlob.contains(q)
                }
            }
            when (siteSortMode) {
                1 -> baseList.sortedWith(
                    compareByDescending<NativeSiteItem> { it.enabled }
                        .thenByDescending { it.playableVerified }
                        .thenByDescending { it.cmsApiUrl.isNotBlank() }
                )
                2 -> baseList.sortedBy { it.name.lowercase(Locale.US) }
                else -> baseList
            }
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (snapshot.workspaces.isNotEmpty()) {
            item(key = "ws-strip", contentType = "ws-strip") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    snapshot.workspaces.forEach { ws ->
                        val selected = activeWs?.id == ws.id
                        Surface(
                            color = if (selected) StreamForgeLightColors.Slate900 else StreamForgeLightColors.White,
                            border = BorderStroke(
                                1.dp,
                                if (selected) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate200,
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.clickable { onSelectWorkspace(ws.id) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = ws.label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) StreamForgeLightColors.White else StreamForgeLightColors.Slate800,
                                )
                                Text(
                                    text = "${ws.sites.size}",
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (selected) Color(0xFF93C5FD) else StreamForgeLightColors.Slate500,
                                )
                            }
                        }
                    }
                    Surface(
                        color = StreamForgeLightColors.White,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable { onAddWorkspace() },
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Plus,
                                contentDescription = "新建仓库",
                                tint = StreamForgeLightColors.Slate600,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
        }

        if (quickResumeItem != null) {
            item(key = "quick-resume-card", contentType = "quick-resume") {
                val resumePoster = rememberRemotePoster(
                    url = quickResumeItem.posterUrl,
                    referer = quickResumeItem.referer.ifBlank { quickResumeItem.detailUrl.ifBlank { quickResumeItem.pageUrl } },
                    useProxy = quickResumeItem.useProxy,
                    maxDimPx = 180,
                    detailUrl = quickResumeItem.detailUrl.ifBlank { quickResumeItem.pageUrl },
                )
                val pInfo = playlistSummaryMap[quickResumeItem.key]
                val hasNextEp = pInfo != null && pInfo.second > 1 && pInfo.first >= 0 && pInfo.first + 1 < pInfo.second
                val pct = (quickResumeItem.progressRatio * 100.0).toInt().coerceIn(0, 100)
                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onResumeHistory(quickResumeItem) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 44.dp, height = 58.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(StreamForgeLightColors.Slate100),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (resumePoster != null) {
                                Image(
                                    bitmap = resumePoster,
                                    contentDescription = quickResumeItem.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(
                                    imageVector = StreamForgeIcons.Play,
                                    contentDescription = null,
                                    tint = StreamForgeLightColors.Blue600,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Surface(
                                    color = StreamForgeLightColors.Blue50,
                                    shape = RoundedCornerShape(4.dp),
                                ) {
                                    Text(
                                        text = "继续观看",
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = StreamForgeLightColors.Blue700,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    )
                                }
                                if (quickResumeItem.episodeLabel.isNotBlank()) {
                                    Text(
                                        text = quickResumeItem.episodeLabel,
                                        fontSize = 10.sp,
                                        color = StreamForgeLightColors.Slate500,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                text = quickResumeItem.title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Slate900,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${quickResumeItem.siteName.ifBlank { "直连" }} · ${NativeStore.formatDuration(quickResumeItem.currentTimeSeconds)} (${pct}%)",
                                fontSize = 10.5.sp,
                                color = StreamForgeLightColors.Slate500,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(StreamForgeLightColors.Slate200),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(fraction = quickResumeItem.progressRatio.toFloat().coerceIn(0.02f, 1f))
                                        .fillMaxHeight()
                                        .background(StreamForgeLightColors.Blue600),
                                )
                            }
                        }
                        Column(
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            horizontalAlignment = Alignment.End,
                        ) {
                            Button(
                                onClick = { onResumeHistory(quickResumeItem) },
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text("续播", fontSize = 11.sp)
                            }
                            if (hasNextEp) {
                                OutlinedButton(
                                    onClick = { onPlayNextHistoryEpisode(quickResumeItem) },
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Text("下集", fontSize = 10.5.sp, color = StreamForgeLightColors.Blue700)
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "extractor-header", contentType = "card-header") {
            Surface(
                color = StreamForgeLightColors.White,
                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "规则提取工坊（纯原生外壳）",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = StreamForgeLightColors.Slate900,
                            )
                            Text(
                                text = "零 WebView 主界面 · 直接调用原生代理、嗅探与 Compose 播放器",
                                fontSize = 11.sp,
                                color = StreamForgeLightColors.Slate500,
                            )
                        }
                        Surface(
                            color = StreamForgeLightColors.Emerald50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = "无 WebView",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Emerald700,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CompactTextField(
                            value = quickUrl,
                            onValueChange = { quickUrl = it },
                            placeholder = "输入视频网页地址打开嗅探...",
                            leadingIcon = StreamForgeIcons.Globe,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = { onProbeUrl(quickUrl) },
                            enabled = !isProbingUrl && quickUrl.isNotBlank(),
                            shape = RoundedCornerShape(9.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(38.dp),
                        ) {
                            Text(
                                text = if (isProbingUrl) "探测中" else "探测",
                                fontSize = 11.5.sp,
                                color = if (isProbingUrl || quickUrl.isBlank()) StreamForgeLightColors.Slate400 else StreamForgeLightColors.Blue700,
                                maxLines = 1,
                            )
                        }
                        Button(
                            onClick = { onOpenBrowser(quickUrl) },
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            shape = RoundedCornerShape(9.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(38.dp),
                        ) {
                            Text("打开", fontSize = 12.sp)
                        }
                    }

                    if (isQuickUrlDirectMedia) {
                        Button(
                            onClick = { onPlayDirectUrl(quickUrl) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Play,
                                contentDescription = null,
                                modifier = Modifier.size(13.5.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text("检测到直链 · 原生播放并自动记录历史", fontSize = 11.5.sp)
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = onOpenAggregateSearch,
                            enabled = activeWs != null && activeWs.sites.any { it.enabled },
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Search,
                                contentDescription = null,
                                tint = StreamForgeLightColors.Blue700,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text("全站搜片", fontSize = 11.sp, color = StreamForgeLightColors.Blue700, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { onOpenAutoPipeline(quickUrl.trim()) },
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Violet300),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Layers,
                                contentDescription = null,
                                tint = StreamForgeLightColors.Violet700,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text("自动提取", fontSize = 11.sp, color = StreamForgeLightColors.Violet700, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onOpenManualLab,
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Violet300),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Wrench,
                                contentDescription = null,
                                tint = StreamForgeLightColors.Violet700,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text("示例/实验台", fontSize = 11.sp, color = StreamForgeLightColors.Violet700, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onOpenBatchProbe,
                            enabled = activeWs != null && activeWs.sites.any { it.enabled },
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.CheckCircle,
                                contentDescription = null,
                                tint = StreamForgeLightColors.Emerald700,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text("体检", fontSize = 11.sp, color = StreamForgeLightColors.Emerald700, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onOpenVerifyQueue,
                            enabled = activeWs != null && activeWs.sites.any { it.enabled },
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Play,
                                contentDescription = null,
                                tint = StreamForgeLightColors.Blue700,
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text("真播验证", fontSize = 11.sp, color = StreamForgeLightColors.Blue700, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onOpenImportSources,
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Download,
                                contentDescription = null,
                                tint = StreamForgeLightColors.Blue700,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text("导入源", fontSize = 11.sp, color = StreamForgeLightColors.Blue700, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onOpenAsrPanel,
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Languages,
                                contentDescription = null,
                                tint = StreamForgeLightColors.Slate700,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text("翻译", fontSize = 11.sp, color = StreamForgeLightColors.Slate700, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onAddSite,
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Plus,
                                contentDescription = "新增站点",
                                tint = StreamForgeLightColors.Blue700,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(2.dp))
                            Text("新增", fontSize = 11.sp, color = StreamForgeLightColors.Blue700, maxLines = 1)
                        }
                        Button(
                            onClick = onOpenRepoTab,
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Slate900),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Layers,
                                contentDescription = null,
                                tint = StreamForgeLightColors.White,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text("仓库", fontSize = 11.sp, color = StreamForgeLightColors.White, maxLines = 1)
                        }
                    }
                }
            }
        }

        if (activeWs == null || activeWs.sites.isEmpty()) {
            item(key = "extractor-empty", contentType = "empty") {
                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = StreamForgeIcons.Database,
                            contentDescription = null,
                            tint = StreamForgeLightColors.Slate400,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = "尚未同步站点规则数据",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate800,
                        )
                        Text(
                            text = "从 Web 版点击「打开原生外壳」会自动同步全部仓库与历史，也可点顶部「恢复」手动导入统一备份 JSON。",
                            fontSize = 11.5.sp,
                            color = StreamForgeLightColors.Slate500,
                        )
                        Spacer(Modifier.height(2.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = onOpenImportSources,
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.height(36.dp),
                            ) {
                                Icon(
                                    imageVector = StreamForgeIcons.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text("导入源 JSON / 链接", fontSize = 11.5.sp)
                            }
                            OutlinedButton(
                                onClick = onOpenManualLab,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Violet300),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.height(36.dp),
                            ) {
                                Text("3套示例 / 实验台", fontSize = 11.5.sp, color = StreamForgeLightColors.Violet700)
                            }
                            OutlinedButton(
                                onClick = onOpenRestore,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.height(36.dp),
                            ) {
                                Text("恢复", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                            }
                        }
                    }
                }
            }
        } else {
            item(key = "site-filter-bar", contentType = "filter-bar") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactTextField(
                        value = siteQuery,
                        onValueChange = { siteQuery = it },
                        placeholder = "搜索当前仓库站点 (${activeWs.sites.size})...",
                        leadingIcon = StreamForgeIcons.Search,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val siteCounts = remember(activeWs) {
                        var disabled = 0
                        var cms = 0
                        for (s in activeWs.sites) {
                            if (!s.enabled) disabled++
                            if (s.cmsApiUrl.isNotBlank()) cms++
                        }
                        disabled to cms
                    }
                    val disabledCount = siteCounts.first
                    val cmsCount = siteCounts.second
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChipPill("全部", active = siteFilter == 0, onClick = { siteFilter = 0 })
                        if (cmsCount > 0 || siteFilter == 4) {
                            FilterChipPill("CMS($cmsCount)", active = siteFilter == 4, onClick = { siteFilter = 4 })
                        }
                        FilterChipPill("已验证", active = siteFilter == 1, onClick = { siteFilter = 1 })
                        FilterChipPill("需代理", active = siteFilter == 2, onClick = { siteFilter = 2 })
                        FilterChipPill("已禁用", active = siteFilter == 3, onClick = { siteFilter = 3 })
                        val siteSortLabel = when (siteSortMode) {
                            1 -> "排序:可播优先"
                            2 -> "排序:名称"
                            else -> "排序:默认"
                        }
                        Surface(
                            color = if (siteSortMode != 0) StreamForgeLightColors.Blue50 else StreamForgeLightColors.Slate100,
                            border = BorderStroke(
                                1.dp,
                                if (siteSortMode != 0) StreamForgeLightColors.Blue200 else StreamForgeLightColors.Slate200,
                            ),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable { siteSortMode = (siteSortMode + 1) % 3 },
                        ) {
                            Text(
                                text = siteSortLabel,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (siteSortMode != 0) StreamForgeLightColors.Blue700 else StreamForgeLightColors.Slate700,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                maxLines = 1,
                            )
                        }
                        if (disabledCount > 0) {
                            FilterChipPill(
                                label = "全启用($disabledCount)",
                                active = false,
                                onClick = { onEnableAllSites(activeWs.id) },
                            )
                            FilterChipPill(
                                label = "清禁用($disabledCount)",
                                active = false,
                                onClick = onRequestPruneDisabled,
                            )
                        }
                    }
                }
            }

            if (filteredSites.isEmpty()) {
                item(key = "site-no-match", contentType = "empty") {
                    EmptyCard("没有匹配的站点", "尝试清空搜索词或切换筛选条件。")
                }
            } else {
                itemsIndexed(
                    items = filteredSites,
                    key = { idx, site -> "${site.id}#$idx" },
                    contentType = { _, _ -> "site-row" },
                ) { _, site ->
                    Surface(
                        color = if (site.enabled) StreamForgeLightColors.White else StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenBrowser(site.baseUrl) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                ) {
                                    Text(
                                        text = site.name,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (site.enabled) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate500,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!site.enabled) {
                                        SmallTag("禁用", StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate500, StreamForgeLightColors.Slate200)
                                    }
                                    if (site.cmsApiUrl.isNotBlank()) {
                                        SmallTag("CMS", StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                                    }
                                }
                                SiteCheckBadgesPillRow(
                                    searchVerified = site.searchVerified,
                                    playbackVerified = site.playableVerified,
                                    playbackTrailerOnly = site.playbackTrailerOnly,
                                    globalProxyEnabled = snapshot.proxyConfig.enabled,
                                    useProxy = site.useProxy,
                                    onToggleProxy = { onToggleSiteProxy(activeWs.id, site.id) },
                                )
                                Text(
                                    text = site.summaryLine,
                                    fontSize = 11.sp,
                                    color = StreamForgeLightColors.Slate500,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = StreamForgeIcons.Globe,
                                    contentDescription = if (site.useProxy) "切换为直连" else "开启代理",
                                    tint = if (site.useProxy) StreamForgeLightColors.Violet600 else StreamForgeLightColors.Slate400,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { onToggleSiteProxy(activeWs.id, site.id) },
                                )
                                Icon(
                                    imageVector = StreamForgeIcons.Search,
                                    contentDescription = "原生搜片",
                                    tint = StreamForgeLightColors.Blue600,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { onSearchVod(site) },
                                )
                                Icon(
                                    imageVector = StreamForgeIcons.Wrench,
                                    contentDescription = "站点管理",
                                    tint = StreamForgeLightColors.Slate400,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { onManageSite(activeWs.id, site) },
                                )
                                Icon(
                                    imageVector = StreamForgeIcons.ChevronRight,
                                    contentDescription = "打开",
                                    tint = StreamForgeLightColors.Slate400,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeMemoryAndHistoryScreen(
    snapshot: NativeAppSnapshot,
    playlistSummaryMap: Map<String, Pair<Int, Int>>,
    favorites: List<NativeFavoriteItem>,
    favoriteKeySet: Set<String>,
    onResumeHistory: (NativeWatchHistoryItem) -> Unit,
    onOpenHistoryPlayPage: (NativeWatchHistoryItem) -> Unit = {},
    onPlayNextHistoryEpisode: (NativeWatchHistoryItem) -> Unit,
    onToggleHistoryFavorite: (NativeWatchHistoryItem) -> Unit,
    onPlayFavorite: (NativeFavoriteItem) -> Unit,
    onOpenFavoriteSite: (NativeFavoriteItem) -> Unit,
    onRemoveFavorite: (String) -> Unit,
    onClearFavorites: () -> Unit,
    onManageHistory: (NativeWatchHistoryItem) -> Unit,
    onDeleteHistory: (String) -> Unit,
    onRequestClearHistory: () -> Unit,
    onBatchDeleteHistory: (Set<String>) -> Unit,
    onBatchMarkHistoryCompleted: (Set<String>, Boolean) -> Unit,
    onBatchAddTagHistory: (Set<String>, String) -> Unit,
    onExportWatchHistory: () -> Unit,
    onOpenMemorySite: (String) -> Unit,
    onToggleMemoryProxy: (String) -> Unit,
    onPromoteMemorySite: (NativeMemoryItem) -> Unit,
    onPromoteAllPlayableMemories: () -> Unit,
    onEditMemoryRecord: (NativeMemoryItem) -> Unit = {},
    onRetestMemorySite: (NativeMemoryItem) -> Unit = {},
    onApplyMemoryRecipe: (NativeMemoryItem) -> Unit = {},
    onSyncVerifiedSitesToMemory: () -> Unit = {},
    onHistoryPosterRecovered: (NativeAppSnapshot) -> Unit = {},
    onDeleteMemory: (String) -> Unit,
    onRequestClearMemory: () -> Unit,
    onOpenGestureMemory: () -> Unit = {},
    onOpenSelectiveBackup: () -> Unit = {},
    onExportMemoryOnly: () -> Unit = {},
) {
    val activeWsHostSet = remember(snapshot.activeWorkspace) {
        val sites = snapshot.activeWorkspace?.sites ?: emptyList()
        val set = HashSet<String>(sites.size)
        for (s in sites) {
            val h = s.host.lowercase(Locale.US)
            if (h.isNotEmpty()) set.add(h)
        }
        set
    }
    val memHostSet = remember(snapshot.memoryRecords) {
        snapshot.memoryRecords.map { it.host.trim().lowercase(Locale.US) }.filter { it.isNotEmpty() }.toHashSet()
    }
    val unsyncedVerifiedCount = remember(snapshot.workspaces, memHostSet) {
        val seen = HashSet<String>()
        var cnt = 0
        for (ws in snapshot.workspaces) {
            for (s in ws.sites) {
                if (!s.playableVerified) continue
                val h = s.host.trim().lowercase(Locale.US)
                if (h.isNotEmpty() && !memHostSet.contains(h) && seen.add(h)) cnt++
            }
        }
        cnt
    }
    val promotablePlayableCount = remember(snapshot.memoryRecords, activeWsHostSet) {
        var count = 0
        val seen = HashSet<String>()
        for (rec in snapshot.memoryRecords) {
            if (!rec.playableVerified) continue
            val h = rec.host.trim().lowercase(Locale.US)
            if (h.isNotEmpty() && !activeWsHostSet.contains(h) && seen.add(h)) {
                count++
            }
        }
        count
    }
    val dualVerifiedMemCount = remember(snapshot.memoryRecords) {
        snapshot.memoryRecords.count { it.searchVerified && it.playableVerified }
    }
    val context = LocalContext.current
    var mode by remember {
        mutableStateOf(
            if (snapshot.watchHistory.isEmpty() && snapshot.memoryRecords.isNotEmpty()) 2 else 0
        )
    } // 0=history, 1=favorites, 2=memory
    var historyQuery by remember { mutableStateOf("") }
    var historyStatusFilter by remember { mutableStateOf(0) } // 0=all, 1=in_progress, 2=completed, 3=hls, 4=playlist
    var historySortMode by remember { mutableStateOf(0) } // 0=recent, 1=progress, 2=title
    var dedupeSeries by remember { mutableStateOf(false) }
    var selectedTags by remember { mutableStateOf<Set<String>>(emptySet()) }
    var tagMatchMode by remember { mutableStateOf("all") } // "all" | "any"
    var siteFilterKey by remember { mutableStateOf("all") }
    var historyLayout by remember { mutableStateOf(NativeStore.getWatchHistoryLayout(context)) } // "large" | "grid"
    var bulkSelectMode by remember { mutableStateOf(false) }
    var selectedHistoryKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchTagDialog by remember { mutableStateOf(false) }
    var batchTagInput by remember { mutableStateOf("") }
    var favQuery by remember { mutableStateOf("") }
    var favSortMode by remember { mutableStateOf(0) } // 0=recent, 1=title, 2=episodes
    var memoryQuery by remember { mutableStateOf("") }
    var memoryFilter by remember { mutableStateOf(0) } // 0=all, 1=both(双✓), 2=playable, 3=proxy
    var savedGestures by remember { mutableStateOf(NativeKeystoreAndBrainEngine.listSavedWebsiteGestures(context)) }
    val attemptedPosterKeys = remember { HashSet<String>() }

    val filteredFavorites by remember(favorites, favQuery, favSortMode) {
        derivedStateOf {
            val q = favQuery.trim().lowercase(Locale.US)
            val baseList = if (q.isEmpty()) favorites else favorites.filter { it.searchBlob.contains(q) }
            when (favSortMode) {
                1 -> baseList.sortedBy { it.title.lowercase(Locale.US) }
                2 -> baseList.sortedByDescending { it.episodeCount }
                else -> baseList
            }
        }
    }

    val availableSites by remember(snapshot.watchHistory) {
        derivedStateOf {
            val map = LinkedHashMap<String, Triple<String, String, Int>>() // key -> (key, label, count)
            for (item in snapshot.watchHistory) {
                val host = NativeAutoPipelineSingleEngine.extractHostFromUrl(item.detailUrl.ifBlank { item.pageUrl })
                val key = host.ifBlank { item.siteName.trim().lowercase(Locale.US) }
                if (key.isEmpty()) continue
                val label = item.siteName.ifBlank { host }
                val prev = map[key]
                map[key] = if (prev == null) Triple(key, label, 1) else Triple(key, prev.second, prev.third + 1)
            }
            map.values.sortedByDescending { it.third }
        }
    }

    val availableTags by remember(snapshot.watchHistory) {
        derivedStateOf {
            val counts = LinkedHashMap<String, Pair<String, Int>>()
            val seen = HashSet<String>()
            for (item in snapshot.watchHistory) {
                seen.clear()
                for (t in item.tags) {
                    val key = t.trim().lowercase(Locale.US)
                    if (key.isEmpty() || !seen.add(key)) continue
                    val prev = counts[key]
                    counts[key] = if (prev == null) (t to 1) else (prev.first to prev.second + 1)
                }
            }
            counts.entries
                .sortedWith(compareByDescending<Map.Entry<String, Pair<String, Int>>> { it.value.second }.thenBy { it.value.first })
                .map { it.value }
        }
    }

    val filteredHistory by remember(
        snapshot.watchHistory,
        historyQuery,
        historyStatusFilter,
        historySortMode,
        selectedTags,
        tagMatchMode,
        siteFilterKey,
        playlistSummaryMap,
    ) {
        derivedStateOf {
            val q = historyQuery.trim().lowercase(Locale.US)
            val normSelectedTags = selectedTags.map { it.trim().lowercase(Locale.US) }.filter { it.isNotEmpty() }
            val hasFilter = q.isNotEmpty() || historyStatusFilter != 0 || normSelectedTags.isNotEmpty() || siteFilterKey != "all"
            val baseList = if (!hasFilter) {
                snapshot.watchHistory
            } else {
                snapshot.watchHistory.filter { item ->
                    if (historyStatusFilter == 1 && item.completed) return@filter false
                    if (historyStatusFilter == 2 && !item.completed) return@filter false
                    if (historyStatusFilter == 3 && !item.isHls) return@filter false
                    if (historyStatusFilter == 4 && !playlistSummaryMap.containsKey(item.key)) return@filter false
                    if (siteFilterKey != "all") {
                        val itemHost = NativeAutoPipelineSingleEngine.extractHostFromUrl(item.detailUrl.ifBlank { item.pageUrl })
                        val itemKey = itemHost.ifBlank { item.siteName.trim().lowercase(Locale.US) }
                        if (itemKey != siteFilterKey) return@filter false
                    }
                    if (normSelectedTags.isNotEmpty()) {
                        val itemTagKeys = item.tags.map { it.trim().lowercase(Locale.US) }.toSet()
                        val tagMatched = if (tagMatchMode == "any") {
                            normSelectedTags.any { itemTagKeys.contains(it) }
                        } else {
                            normSelectedTags.all { itemTagKeys.contains(it) }
                        }
                        if (!tagMatched) return@filter false
                    }
                    q.isEmpty() || item.searchBlob.contains(q)
                }
            }
            val dedupedList = if (dedupeSeries) NativeStore.dedupeSeriesHistoryItems(baseList) else baseList
            when (historySortMode) {
                1 -> dedupedList.sortedByDescending { it.progressRatio }
                2 -> dedupedList.sortedBy { it.title.lowercase(Locale.US) }
                else -> dedupedList
            }
        }
    }

    val filteredMemory by remember(snapshot.memoryRecords, memoryQuery, memoryFilter) {
        derivedStateOf {
            val q = memoryQuery.trim().lowercase(Locale.US)
            if (q.isEmpty() && memoryFilter == 0) {
                return@derivedStateOf snapshot.memoryRecords
            }
            snapshot.memoryRecords.filter { rec ->
                val okFilter = when (memoryFilter) {
                    1 -> rec.searchVerified && rec.playableVerified
                    2 -> rec.playableVerified
                    3 -> rec.useProxy
                    else -> true
                }
                if (!okFilter) return@filter false
                q.isEmpty() || rec.searchBlob.contains(q)
            }
        }
    }

    LaunchedEffect(mode) {
        if (mode == 2) {
            savedGestures = withContext(Dispatchers.IO) {
                NativeKeystoreAndBrainEngine.listSavedWebsiteGestures(context)
            }
        }
    }

    val historyListState = rememberLazyListState()
    LaunchedEffect(mode, filteredHistory, historyListState) {
        if (mode != 0 || filteredHistory.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            historyListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        }
            .distinctUntilChanged()
            .collectLatest { lastVisible ->
                val start = (lastVisible - 2).coerceAtLeast(0)
                val end = (lastVisible + 8).coerceAtMost(filteredHistory.lastIndex)
                if (start <= end) {
                    val targets = ArrayList<Triple<String, String, Boolean>>(end - start + 1)
                    for (i in start..end) {
                        val item = filteredHistory[i]
                        if (item.posterUrl.isNotBlank()) {
                            targets.add(
                                Triple(
                                    item.posterUrl,
                                    item.referer.ifBlank { item.detailUrl.ifBlank { item.pageUrl } },
                                    item.useProxy,
                                )
                            )
                        }
                    }
                    if (targets.isNotEmpty()) {
                        NativePosterLoader.prefetch(context, targets, maxDimPx = 280)
                    }
                }
            }
    }

    // Bounded background HTML og:image poster recovery for history items missing covers
    LaunchedEffect(mode, filteredHistory) {
        if (mode != 0 || filteredHistory.isEmpty()) return@LaunchedEffect
        val missingItems = filteredHistory
            .asSequence()
            .filter {
                it.posterUrl.isBlank() &&
                    !attemptedPosterKeys.contains(it.key) &&
                    (it.detailUrl.isNotBlank() || it.pageUrl.isNotBlank())
            }
            .take(8)
            .toList()
        if (missingItems.isEmpty()) return@LaunchedEffect
        val sem = Semaphore(2)
        for (item in missingItems) {
            attemptedPosterKeys.add(item.key)
            launch(Dispatchers.IO) {
                sem.withPermit {
                    val res = NativeStore.recoverAndPersistHistoryPoster(context, item.key)
                    if (res != null) {
                        withContext(Dispatchers.Main) {
                            onHistoryPosterRecovered(res.first)
                        }
                    }
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SegmentButton(
                label = "历史 (${snapshot.watchHistory.size})",
                selected = mode == 0,
                onClick = { mode = 0 },
                modifier = Modifier.weight(1f),
            )
            SegmentButton(
                label = "收藏 (${favorites.size})",
                selected = mode == 1,
                onClick = { mode = 1 },
                modifier = Modifier.weight(1f),
            )
            SegmentButton(
                label = "记忆 (${snapshot.memoryRecords.size})",
                selected = mode == 2,
                onClick = { mode = 2 },
                modifier = Modifier.weight(1f),
            )
        }

        if (mode == 0) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CompactTextField(
                    value = historyQuery,
                    onValueChange = { historyQuery = it },
                    placeholder = "搜索标题、站点、集数或标签...",
                    leadingIcon = StreamForgeIcons.Search,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChipPill("全部", active = historyStatusFilter == 0, onClick = { historyStatusFilter = 0 })
                    FilterChipPill("观看中", active = historyStatusFilter == 1, onClick = { historyStatusFilter = 1 })
                    FilterChipPill("已看完", active = historyStatusFilter == 2, onClick = { historyStatusFilter = 2 })
                    FilterChipPill("HLS", active = historyStatusFilter == 3, onClick = { historyStatusFilter = 3 })
                    if (playlistSummaryMap.isNotEmpty()) {
                        FilterChipPill("连播", active = historyStatusFilter == 4, onClick = { historyStatusFilter = 4 })
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(14.dp)
                            .background(StreamForgeLightColors.Slate200)
                    )
                    FilterChipPill(
                        label = "大图",
                        active = historyLayout == "large",
                        onClick = {
                            historyLayout = "large"
                            NativeStore.setWatchHistoryLayout(context, "large")
                        },
                    )
                    FilterChipPill(
                        label = "双列",
                        active = historyLayout == "grid",
                        onClick = {
                            historyLayout = "grid"
                            NativeStore.setWatchHistoryLayout(context, "grid")
                        },
                    )
                    val sortLabel = when (historySortMode) {
                        1 -> "排序:进度"
                        2 -> "排序:片名"
                        else -> "排序:最近"
                    }
                    Surface(
                        color = if (historySortMode != 0) StreamForgeLightColors.Blue50 else StreamForgeLightColors.Slate100,
                        border = BorderStroke(
                            1.dp,
                            if (historySortMode != 0) StreamForgeLightColors.Blue200 else StreamForgeLightColors.Slate200,
                        ),
                        shape = RoundedCornerShape(7.dp),
                        modifier = Modifier.clickable { historySortMode = (historySortMode + 1) % 3 },
                    ) {
                        Text(
                            text = sortLabel,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (historySortMode != 0) StreamForgeLightColors.Blue700 else StreamForgeLightColors.Slate700,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                            maxLines = 1,
                        )
                    }
                    FilterChipPill(
                        label = "聚合剧集",
                        active = dedupeSeries,
                        onClick = { dedupeSeries = !dedupeSeries },
                    )
                    if (historyQuery.isNotBlank() || historyStatusFilter != 0 || siteFilterKey != "all" || selectedTags.isNotEmpty() || dedupeSeries) {
                        Surface(
                            color = StreamForgeLightColors.Slate100,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable {
                                historyQuery = ""
                                historyStatusFilter = 0
                                siteFilterKey = "all"
                                selectedTags = emptySet()
                                dedupeSeries = false
                            },
                        ) {
                            Text(
                                text = "重置",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Slate700,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (snapshot.watchHistory.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(14.dp)
                                .background(StreamForgeLightColors.Slate200)
                        )
                        Surface(
                            color = if (bulkSelectMode) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Blue50,
                            border = BorderStroke(
                                1.dp,
                                if (bulkSelectMode) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Blue200,
                            ),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable {
                                bulkSelectMode = !bulkSelectMode
                                if (!bulkSelectMode) selectedHistoryKeys = emptySet()
                            },
                        ) {
                            Text(
                                text = if (bulkSelectMode) "完成多选" else "多选",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (bulkSelectMode) StreamForgeLightColors.PureWhite else StreamForgeLightColors.Blue700,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        Surface(
                            color = StreamForgeLightColors.Emerald50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable { onExportWatchHistory() },
                        ) {
                            Text(
                                text = "导出历史",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Emerald700,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        Surface(
                            color = StreamForgeLightColors.Rose50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Rose200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable { onRequestClearHistory() },
                        ) {
                            Text(
                                text = "清空",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Rose700,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                if (snapshot.watchHistory.isNotEmpty()) {
                    Text(
                        text = "提示：双击任意历史卡片立即进入顶格播放 · 点「播放页」打开原网页",
                        fontSize = 10.sp,
                        color = StreamForgeLightColors.Slate400,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }

                // Site source quick filter row
                if (availableSites.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("来源", fontSize = 10.sp, color = StreamForgeLightColors.Slate400)
                        FilterChipPill("全部站点", active = siteFilterKey == "all", onClick = { siteFilterKey = "all" })
                        availableSites.forEach { (key, label, count) ->
                            val active = siteFilterKey == key
                            FilterChipPill(
                                label = "$label $count",
                                active = active,
                                onClick = { siteFilterKey = if (active) "all" else key },
                            )
                        }
                    }
                }

                // Multi-select tag filter row with AND/OR toggle
                if (availableTags.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("标签", fontSize = 10.sp, color = StreamForgeLightColors.Slate400)
                        if (selectedTags.size >= 2) {
                            Surface(
                                color = StreamForgeLightColors.Slate100,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable {
                                    tagMatchMode = if (tagMatchMode == "all") "any" else "all"
                                },
                            ) {
                                Text(
                                    text = if (tagMatchMode == "all") "全部匹配 (且)" else "任一匹配 (或)",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Blue700,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
                        }
                        availableTags.forEach { (tagLabel, tagCount) ->
                            val norm = tagLabel.trim().lowercase(Locale.US)
                            val isSelected = selectedTags.any { it.trim().lowercase(Locale.US) == norm }
                            val palette = remember(tagLabel, snapshot.tagColorMap) {
                                NativeStore.resolveTagColorPalette(tagLabel, snapshot.tagColorMap)
                            }
                            Surface(
                                color = if (isSelected) palette.pillActiveBg else palette.pillBg,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) palette.pillActiveBg else palette.pillBorder,
                                ),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier.clickable {
                                    selectedTags = if (isSelected) {
                                        selectedTags.filterNot { it.trim().lowercase(Locale.US) == norm }.toSet()
                                    } else {
                                        selectedTags + tagLabel
                                    }
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(if (isSelected) palette.pillActiveFg.copy(alpha = 0.85f) else palette.dot)
                                    )
                                    Text(
                                        text = "$tagLabel $tagCount",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (isSelected) palette.pillActiveFg else palette.pillFg,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }

                if (bulkSelectMode && snapshot.watchHistory.isNotEmpty()) {
                    val allVisibleKeys = remember(filteredHistory) { filteredHistory.map { it.key }.toSet() }
                    val allSelected = allVisibleKeys.isNotEmpty() && selectedHistoryKeys.containsAll(allVisibleKeys)
                    Surface(
                        color = StreamForgeLightColors.Blue50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "已选 ${selectedHistoryKeys.size} 项",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Blue700,
                            )
                            Surface(
                                color = StreamForgeLightColors.White,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable {
                                    selectedHistoryKeys = if (allSelected) emptySet() else allVisibleKeys
                                },
                            ) {
                                Text(
                                    text = if (allSelected) "全不选" else "全选(${allVisibleKeys.size})",
                                    fontSize = 10.5.sp,
                                    color = StreamForgeLightColors.Blue700,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
                            if (selectedHistoryKeys.isNotEmpty()) {
                                Surface(
                                    color = StreamForgeLightColors.Emerald50,
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.clickable {
                                        onBatchMarkHistoryCompleted(selectedHistoryKeys, true)
                                        selectedHistoryKeys = emptySet()
                                        bulkSelectMode = false
                                    },
                                ) {
                                    Text(
                                        text = "标已看",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = StreamForgeLightColors.Emerald700,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    )
                                }
                                Surface(
                                    color = StreamForgeLightColors.Violet50,
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Violet300),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.clickable {
                                        batchTagInput = ""
                                        showBatchTagDialog = true
                                    },
                                ) {
                                    Text(
                                        text = "加标签",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = StreamForgeLightColors.Violet700,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    )
                                }
                                Surface(
                                    color = StreamForgeLightColors.Rose50,
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Rose200),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.clickable {
                                        onBatchDeleteHistory(selectedHistoryKeys)
                                        selectedHistoryKeys = emptySet()
                                        bulkSelectMode = false
                                    },
                                ) {
                                    Text(
                                        text = "删除(${selectedHistoryKeys.size})",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = StreamForgeLightColors.Rose700,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showBatchTagDialog) {
                AlertDialog(
                    onDismissRequest = { showBatchTagDialog = false },
                    containerColor = StreamForgeLightColors.White,
                    title = {
                        Text(
                            text = "为 ${selectedHistoryKeys.size} 条记录批量加标签",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate900,
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = batchTagInput,
                                onValueChange = { batchTagInput = it.take(16) },
                                label = { Text("输入标签名称", fontSize = 11.5.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                NativeStore.PRESET_TAGS.forEach { preset ->
                                    Surface(
                                        color = StreamForgeLightColors.Slate100,
                                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.clickable { batchTagInput = preset },
                                    ) {
                                        Text(
                                            text = preset,
                                            fontSize = 10.5.sp,
                                            color = StreamForgeLightColors.Slate700,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            enabled = batchTagInput.isNotBlank() && selectedHistoryKeys.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            onClick = {
                                onBatchAddTagHistory(selectedHistoryKeys, batchTagInput)
                                showBatchTagDialog = false
                                selectedHistoryKeys = emptySet()
                                bulkSelectMode = false
                            },
                        ) {
                            Text("应用标签", fontSize = 12.sp)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showBatchTagDialog = false }) {
                            Text("取消", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
                        }
                    },
                )
            }

            LazyColumn(
                state = historyListState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (snapshot.watchHistory.isEmpty()) {
                    item(key = "hist-empty", contentType = "empty") {
                        EmptyCard("暂无观看历史记录", "从 Web 版点击「打开原生外壳」自动同步，或使用原生播放器观看后自动保存。")
                    }
                } else if (filteredHistory.isEmpty()) {
                    item(key = "hist-no-match", contentType = "empty") {
                        EmptyCard("没有匹配的观看记录", "请调整搜索关键词或点击上方「重置」清除筛选。")
                    }
                } else if (historyLayout == "grid") {
                    val rows = filteredHistory.chunked(2)
                    itemsIndexed(
                        items = rows,
                        key = { idx, rowItems -> "grid-${rowItems.firstOrNull()?.key ?: idx}#$idx" },
                        contentType = { _, _ -> "history-grid-row" },
                    ) { _, pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            pair.forEach { item ->
                                val isFav = favoriteKeySet.contains(NativeStore.resolveFavoriteKey(item.title, item.siteName))
                                val isSelected = selectedHistoryKeys.contains(item.key)
                                WatchHistoryGridCard(
                                    item = item,
                                    tagColorMap = snapshot.tagColorMap,
                                    playlistInfo = playlistSummaryMap[item.key],
                                    isFavorite = isFav,
                                    selectionMode = bulkSelectMode,
                                    selected = isSelected,
                                    onToggleSelect = {
                                        selectedHistoryKeys = if (isSelected) selectedHistoryKeys - item.key else selectedHistoryKeys + item.key
                                    },
                                    onResume = { onResumeHistory(item) },
                                    onOpenPlayPage = { onOpenHistoryPlayPage(item) },
                                    onPlayNextEpisode = { onPlayNextHistoryEpisode(item) },
                                    onToggleFavorite = { onToggleHistoryFavorite(item) },
                                    onManage = { onManageHistory(item) },
                                    onDelete = { onDeleteHistory(item.key) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    itemsIndexed(
                        items = filteredHistory,
                        key = { idx, item -> "${item.key}#$idx" },
                        contentType = { _, _ -> "history-card" },
                    ) { _, item ->
                        val isFav = favoriteKeySet.contains(NativeStore.resolveFavoriteKey(item.title, item.siteName))
                        val isSelected = selectedHistoryKeys.contains(item.key)
                        WatchHistoryRowCard(
                            item = item,
                            tagColorMap = snapshot.tagColorMap,
                            playlistInfo = playlistSummaryMap[item.key],
                            isFavorite = isFav,
                            selectionMode = bulkSelectMode,
                            selected = isSelected,
                            onToggleSelect = {
                                selectedHistoryKeys = if (isSelected) {
                                    selectedHistoryKeys - item.key
                                } else {
                                    selectedHistoryKeys + item.key
                                }
                            },
                            onResume = { onResumeHistory(item) },
                            onOpenPlayPage = { onOpenHistoryPlayPage(item) },
                            onPlayNextEpisode = { onPlayNextHistoryEpisode(item) },
                            onToggleFavorite = { onToggleHistoryFavorite(item) },
                            onManage = { onManageHistory(item) },
                            onDelete = { onDeleteHistory(item.key) },
                        )
                    }
                }
            }
        } else if (mode == 1) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactTextField(
                        value = favQuery,
                        onValueChange = { favQuery = it },
                        placeholder = "搜索已收藏片名、站点或分类...",
                        leadingIcon = StreamForgeIcons.Search,
                        modifier = Modifier.weight(1f),
                    )
                    if (favorites.isNotEmpty()) {
                        Surface(
                            color = StreamForgeLightColors.Rose50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Rose200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable { onClearFavorites() },
                        ) {
                            Text(
                                text = "清空",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Rose700,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
                if (favorites.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val favSortLabel = when (favSortMode) {
                            1 -> "排序:片名"
                            2 -> "排序:集数"
                            else -> "排序:最近"
                        }
                        Surface(
                            color = if (favSortMode != 0) StreamForgeLightColors.Blue50 else StreamForgeLightColors.Slate100,
                            border = BorderStroke(
                                1.dp,
                                if (favSortMode != 0) StreamForgeLightColors.Blue200 else StreamForgeLightColors.Slate200,
                            ),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable { favSortMode = (favSortMode + 1) % 3 },
                        ) {
                            Text(
                                text = favSortLabel,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (favSortMode != 0) StreamForgeLightColors.Blue700 else StreamForgeLightColors.Slate700,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        Surface(
                            color = StreamForgeLightColors.Blue50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable {
                                val text = NativeStore.buildFavoritesShareText(filteredFavorites)
                                if (text.isNotEmpty()) {
                                    copyPlainText(context, "我的收藏片单", text)
                                }
                            },
                        ) {
                            Text(
                                text = "复制片单",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Blue700,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        Surface(
                            color = StreamForgeLightColors.Emerald50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable {
                                val text = NativeStore.buildFavoritesShareText(filteredFavorites)
                                if (text.isNotEmpty()) {
                                    try {
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, "我的收藏片单")
                                            putExtra(Intent.EXTRA_TEXT, text)
                                        }
                                        context.startActivity(Intent.createChooser(shareIntent, "分享收藏片单"))
                                    } catch (_: Throwable) {
                                        copyPlainText(context, "我的收藏片单", text)
                                    }
                                }
                            },
                        ) {
                            Text(
                                text = "分享片单",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Emerald700,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            LazyColumn(
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (favorites.isEmpty()) {
                    item(key = "fav-empty", contentType = "empty") {
                        EmptyCard("暂无收藏影片", "在「原生片库/搜片」或「观看历史」中点击 ☆ 即可一键收藏并保留全集连播列表。")
                    }
                } else if (filteredFavorites.isEmpty()) {
                    item(key = "fav-no-match", contentType = "empty") {
                        EmptyCard("没有匹配的收藏", "请调整搜索关键词。")
                    }
                } else {
                    itemsIndexed(
                        items = filteredFavorites,
                        key = { idx, fav -> "${fav.key}#$idx" },
                        contentType = { _, _ -> "fav-card" },
                    ) { _, fav ->
                        val favPoster = rememberRemotePoster(
                            url = fav.posterUrl,
                            referer = fav.baseUrl,
                            useProxy = fav.useProxy,
                            maxDimPx = 220,
                            detailUrl = fav.baseUrl,
                        )
                        Surface(
                            color = StreamForgeLightColors.White,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPlayFavorite(fav) },
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 56.dp, height = 74.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(StreamForgeLightColors.Slate100)
                                        .border(0.5.dp, StreamForgeLightColors.Slate200, RoundedCornerShape(8.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (favPoster != null) {
                                        Image(
                                            bitmap = favPoster,
                                            contentDescription = fav.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Icon(
                                            imageVector = StreamForgeIcons.Play,
                                            contentDescription = null,
                                            tint = StreamForgeLightColors.Slate400,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = fav.title,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = StreamForgeLightColors.Slate900,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Icon(
                                            imageVector = StreamForgeIcons.Trash,
                                            contentDescription = "取消收藏",
                                            tint = StreamForgeLightColors.Slate400,
                                            modifier = Modifier
                                                .size(15.dp)
                                                .clickable { onRemoveFavorite(fav.key) },
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (fav.siteName.isNotBlank()) {
                                            SmallTag(fav.siteName, StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                                        }
                                        if (fav.episodeCount > 1) {
                                            SmallTag("共 ${fav.episodeCount} 集", StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                                        }
                                        if (fav.typeName.isNotBlank()) {
                                            SmallTag(fav.typeName, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate700, StreamForgeLightColors.Slate200)
                                        }
                                        if (fav.remarks.isNotBlank()) {
                                            SmallTag(fav.remarks, StreamForgeLightColors.Emerald50, StreamForgeLightColors.Emerald700, StreamForgeLightColors.Emerald200)
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "收藏于 ${NativeStore.formatRelativeTime(fav.addedAtMs).ifBlank { "近期" }}",
                                            fontSize = 10.5.sp,
                                            color = StreamForgeLightColors.Slate500,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (fav.baseUrl.isNotBlank()) {
                                                Text(
                                                    text = "源站",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = StreamForgeLightColors.Slate600,
                                                    modifier = Modifier.clickable { onOpenFavoriteSite(fav) },
                                                )
                                            }
                                            Text(
                                                text = if (fav.streamUrl.isNotBlank()) "立即播放 ›" else "打开 ›",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = StreamForgeLightColors.Blue600,
                                                modifier = Modifier.clickable { onPlayFavorite(fav) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val scopeMem = rememberCoroutineScope()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CompactTextField(
                    value = memoryQuery,
                    onValueChange = { memoryQuery = it },
                    placeholder = "搜索站名、域名或分类...",
                    leadingIcon = StreamForgeIcons.Search,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChipPill("全部", active = memoryFilter == 0, onClick = { memoryFilter = 0 })
                    FilterChipPill("双✓全通 ($dualVerifiedMemCount)", active = memoryFilter == 1, onClick = { memoryFilter = 1 })
                    FilterChipPill("可播", active = memoryFilter == 2, onClick = { memoryFilter = 2 })
                    FilterChipPill("需代理", active = memoryFilter == 3, onClick = { memoryFilter = 3 })
                    if (savedGestures.isNotEmpty()) {
                        SmallTag(
                            "点击手势 ${savedGestures.size}",
                            StreamForgeLightColors.Blue50,
                            StreamForgeLightColors.Blue700,
                            StreamForgeLightColors.Blue200,
                        )
                    }
                    if (unsyncedVerifiedCount > 0) {
                        Surface(
                            color = StreamForgeLightColors.Blue50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable { onSyncVerifiedSitesToMemory() },
                        ) {
                            Text(
                                text = "同步已验($unsyncedVerifiedCount)",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Blue700,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                maxLines = 1,
                            )
                        }
                    }
                    if (promotablePlayableCount > 0) {
                        Surface(
                            color = StreamForgeLightColors.Emerald50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable { onPromoteAllPlayableMemories() },
                        ) {
                            Text(
                                text = "批量入库($promotablePlayableCount)",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Emerald700,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                maxLines = 1,
                            )
                        }
                    }
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(7.dp),
                        modifier = Modifier.clickable { onOpenGestureMemory() },
                    ) {
                        Text(
                            text = if (savedGestures.isNotEmpty()) "手势管理(${savedGestures.size})" else "手势管理",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Slate700,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            maxLines = 1,
                        )
                    }
                    Surface(
                        color = StreamForgeLightColors.Violet50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Violet100),
                        shape = RoundedCornerShape(7.dp),
                        modifier = Modifier.clickable { onOpenSelectiveBackup() },
                    ) {
                        Text(
                            text = "备份/恢复",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Violet700,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            maxLines = 1,
                        )
                    }
                    if (snapshot.memoryRecords.isNotEmpty()) {
                        Surface(
                            color = StreamForgeLightColors.Blue50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable { onExportMemoryOnly() },
                        ) {
                            Text(
                                text = "复制记忆JSON",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Blue700,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                maxLines = 1,
                            )
                        }
                        Surface(
                            color = StreamForgeLightColors.Rose50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Rose200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable { onRequestClearMemory() },
                        ) {
                            Text(
                                text = "清空",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Rose700,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            LazyColumn(
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (snapshot.memoryRecords.isEmpty()) {
                    item(key = "mem-empty", contentType = "empty") {
                        EmptyCard("暂无站点记忆", "同步或导入统一备份 JSON 后会在这里展示全部站点提取与验证记忆。")
                    }
                } else if (filteredMemory.isEmpty()) {
                    item(key = "mem-no-match", contentType = "empty") {
                        EmptyCard("没有匹配的站点记忆", "请调整搜索关键词或切换筛选条件。")
                    }
                } else {
                    itemsIndexed(
                        items = filteredMemory,
                        key = { idx, rec -> "${rec.host}#$idx" },
                        contentType = { _, _ -> "memory-card" },
                    ) { _, rec ->
                        val memGesture = remember(savedGestures, rec.host) {
                            val h = rec.host.lowercase(Locale.US)
                            savedGestures.firstOrNull { g ->
                                val d = g.domain.lowercase(Locale.US)
                                h == d || h.endsWith(".$d")
                            }
                        }
                        val streamProfileSummary = remember(rec.rawJson) {
                            val prof = rec.rawJson.optJSONObject("streamLinkProfile") ?: return@remember ""
                            val type = when (prof.optString("primaryType", "")) {
                                "static_direct" -> "静态直链"
                                "signed_expiring" -> "签名限时"
                                "session_bound" -> "会话绑定"
                                else -> "直链画像"
                            }
                            val ttl = prof.optInt("typicalTtlSeconds", 0)
                            val ttlText = if (ttl >= 3600) "TTL ${ttl / 3600}h" else if (ttl >= 60) "TTL ${ttl / 60}m" else if (ttl > 0) "TTL ${ttl}s" else ""
                            val obs = prof.optInt("observedCount", 0)
                            listOfNotNull(type, ttlText.takeIf { it.isNotEmpty() }, if (obs > 0) "记忆${obs}次" else null).joinToString(" · ")
                        }
                        val ignoredHostsText = remember(rec.rawJson) {
                            val arr = rec.rawJson.optJSONArray("ignoredStreamHosts") ?: return@remember ""
                            val list = ArrayList<String>(arr.length())
                            for (i in 0 until arr.length()) {
                                val v = arr.optString(i, "").trim()
                                if (v.isNotEmpty()) list.add(v)
                            }
                            list.joinToString(" · ")
                        }
                        val solutionSummary = remember(rec.rawJson) {
                            rec.rawJson.optString("solutionSummary", "").trim()
                        }
                        val verifiedTimeShort = remember(rec.lastVerifiedAt, rec.updatedAt) {
                            val raw = rec.lastVerifiedAt.ifBlank { rec.updatedAt }
                            if (raw.length >= 16) raw.take(16).replace('T', ' ') else raw
                        }
                        val dynamicPlayerSummary = remember(rec.dynamicPlayerEndpoint, rec.dynamicPlayerMethod, rec.dynamicPlayerEncryption) {
                            if (rec.dynamicPlayerEndpoint.isBlank()) ""
                            else buildString {
                                append(rec.dynamicPlayerMethod.ifBlank { "POST" })
                                append(" ")
                                append(rec.dynamicPlayerEndpoint)
                                if (rec.dynamicPlayerEncryption.isNotBlank()) {
                                    append(" (")
                                    append(rec.dynamicPlayerEncryption)
                                    append(")")
                                }
                            }
                        }
                        Surface(
                            color = StreamForgeLightColors.White,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenMemorySite(rec.host) },
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            text = rec.siteName,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = StreamForgeLightColors.Slate900,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            SmallTag(rec.host, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate600, StreamForgeLightColors.Slate200)
                                            if (rec.category.isNotBlank()) {
                                                SmallTag(rec.category, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate600, StreamForgeLightColors.Slate200)
                                            }
                                            if (rec.searchTemplateLocked) {
                                                SmallTag("已锁定", StreamForgeLightColors.Amber50, StreamForgeLightColors.Amber700, StreamForgeLightColors.Amber200)
                                            }
                                        }
                                        if (rec.successCount > 0 || verifiedTimeShort.isNotBlank()) {
                                            val metaText = buildList {
                                                if (rec.successCount > 0) add("成功 ${rec.successCount} 次")
                                                if (verifiedTimeShort.isNotBlank()) add(verifiedTimeShort)
                                            }.joinToString(" · ")
                                            Text(
                                                text = metaText,
                                                fontSize = 10.sp,
                                                color = StreamForgeLightColors.Slate500,
                                            )
                                        }
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        val alreadyInWs = activeWsHostSet.contains(rec.host.lowercase(Locale.US))
                                        if (!alreadyInWs) {
                                            Icon(
                                                imageVector = StreamForgeIcons.Plus,
                                                contentDescription = "加入当前仓库",
                                                tint = StreamForgeLightColors.Blue600,
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .clickable { onPromoteMemorySite(rec) },
                                            )
                                        } else {
                                            Surface(
                                                color = StreamForgeLightColors.Emerald50,
                                                border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                                                shape = RoundedCornerShape(6.dp),
                                                modifier = Modifier.clickable { onApplyMemoryRecipe(rec) },
                                            ) {
                                                Text(
                                                    text = "套用配方",
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = StreamForgeLightColors.Emerald700,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                        Icon(
                                            imageVector = StreamForgeIcons.RefreshCw,
                                            contentDescription = "一键复测",
                                            tint = StreamForgeLightColors.Violet600,
                                            modifier = Modifier
                                                .size(15.dp)
                                                .clickable { onRetestMemorySite(rec) },
                                        )
                                        Icon(
                                            imageVector = StreamForgeIcons.Wrench,
                                            contentDescription = "编辑记忆规则",
                                            tint = StreamForgeLightColors.Blue600,
                                            modifier = Modifier
                                                .size(15.dp)
                                                .clickable { onEditMemoryRecord(rec) },
                                        )
                                        Icon(
                                            imageVector = StreamForgeIcons.Trash,
                                            contentDescription = "删除",
                                            tint = StreamForgeLightColors.Slate400,
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable { onDeleteMemory(rec.host) },
                                        )
                                    }
                                }
                                SiteCheckBadgesPillRow(
                                    searchVerified = rec.searchVerified,
                                    playbackVerified = rec.playableVerified,
                                    playbackTrailerOnly = false,
                                    globalProxyEnabled = snapshot.proxyConfig.enabled,
                                    useProxy = rec.useProxy,
                                    onToggleProxy = { onToggleMemoryProxy(rec.host) },
                                )
                                if (solutionSummary.isNotEmpty() || streamProfileSummary.isNotEmpty() || ignoredHostsText.isNotEmpty() || rec.searchUrlTemplate.isNotEmpty() || dynamicPlayerSummary.isNotEmpty() || rec.homePageUrl.isNotEmpty()) {
                                    Surface(
                                        color = StreamForgeLightColors.Slate50,
                                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate100),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            if (solutionSummary.isNotEmpty()) {
                                                Text(
                                                    text = "方案组合：$solutionSummary",
                                                    fontSize = 11.sp,
                                                    color = StreamForgeLightColors.Slate700,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (rec.searchUrlTemplate.isNotEmpty()) {
                                                Text(
                                                    text = "搜索目录：${rec.searchMethod} ${rec.searchUrlTemplate}",
                                                    fontSize = 10.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = StreamForgeLightColors.Slate700,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (dynamicPlayerSummary.isNotEmpty()) {
                                                Text(
                                                    text = "动态接口：$dynamicPlayerSummary",
                                                    fontSize = 10.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = StreamForgeLightColors.Violet700,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (rec.homePageUrl.isNotEmpty()) {
                                                Text(
                                                    text = "首页入口：${rec.homePageUrl}",
                                                    fontSize = 10.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = StreamForgeLightColors.Blue700,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (streamProfileSummary.isNotEmpty()) {
                                                Text(
                                                    text = "直链画像：$streamProfileSummary",
                                                    fontSize = 10.5.sp,
                                                    color = StreamForgeLightColors.Emerald700,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (ignoredHostsText.isNotEmpty()) {
                                                Text(
                                                    text = "过滤干扰源：$ignoredHostsText",
                                                    fontSize = 10.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = StreamForgeLightColors.Amber700,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }

                                if (memGesture != null) {
                                    Surface(
                                        color = StreamForgeLightColors.Blue50,
                                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue100),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 8.dp, vertical = 5.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "已记手势：${NativeKeystoreAndBrainEngine.formatSavedWebsiteGestureLabel(memGesture)}",
                                                fontSize = 10.5.sp,
                                                color = StreamForgeLightColors.Blue700,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = "清手势",
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = StreamForgeLightColors.Rose700,
                                                modifier = Modifier.clickable {
                                                    scopeMem.launch {
                                                        withContext(Dispatchers.IO) {
                                                            NativeKeystoreAndBrainEngine.clearWebsiteGesture(context, memGesture.domain)
                                                        }
                                                        savedGestures = withContext(Dispatchers.IO) {
                                                            NativeKeystoreAndBrainEngine.listSavedWebsiteGestures(context)
                                                        }
                                                        Toast.makeText(context, "已清除 ${memGesture.domain} 手势", Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WatchHistoryRowCard(
    item: NativeWatchHistoryItem,
    tagColorMap: Map<String, Int>,
    playlistInfo: Pair<Int, Int>? = null,
    isFavorite: Boolean = false,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onResume: () -> Unit,
    onOpenPlayPage: () -> Unit = {},
    onPlayNextEpisode: () -> Unit = {},
    onToggleFavorite: () -> Unit = {},
    onManage: () -> Unit,
    onDelete: () -> Unit,
) {
    val cardContext = LocalContext.current
    val cardScope = rememberCoroutineScope()
    val pct = remember(item.progressRatio) { ((item.progressRatio.coerceIn(0.0, 1.0)) * 100.0).toInt() }
    val relTime = remember(item.updatedAtMs) { NativeStore.formatRelativeTime(item.updatedAtMs) }
    val resText = remember(item.resolutionLabel, item.videoWidth, item.videoHeight) {
        item.resolutionLabel.ifBlank {
            if (item.videoWidth > 0 && item.videoHeight > 0) "${item.videoWidth}×${item.videoHeight}" else ""
        }
    }
    val footerMetaText = remember(item.currentTimeSeconds, item.durationSeconds, pct, relTime) {
        buildString(40) {
            append(NativeStore.formatDuration(item.currentTimeSeconds))
            append(" / ")
            append(NativeStore.formatDuration(item.durationSeconds))
            append(" · ")
            append(pct)
            append('%')
            if (relTime.isNotEmpty()) {
                append(" · ")
                append(relTime)
            }
        }
    }
    val poster = rememberRemotePoster(
        url = item.posterUrl,
        referer = item.referer.ifBlank { item.detailUrl.ifBlank { item.pageUrl } },
        useProxy = item.useProxy,
        maxDimPx = 280,
        detailUrl = item.detailUrl.ifBlank { item.pageUrl },
        onPosterRecovered = { recoveredUrl ->
            if (recoveredUrl.isNotBlank() && recoveredUrl != item.posterUrl) {
                cardScope.launch(Dispatchers.IO) {
                    NativeStore.updateWatchHistoryPoster(cardContext, item.key, recoveredUrl)
                }
            }
        },
    )

    var doubleTapCueVisible by remember(item.key) { mutableStateOf(false) }
    LaunchedEffect(doubleTapCueVisible) {
        if (doubleTapCueVisible) {
            delay(1300L)
            doubleTapCueVisible = false
        }
    }

    Surface(
        color = if (selectionMode && selected) StreamForgeLightColors.Blue50 else StreamForgeLightColors.White,
        border = BorderStroke(
            if (selectionMode && selected) 1.5.dp else 1.dp,
            if (selectionMode && selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (selectionMode) onToggleSelect() else doubleTapCueVisible = true
                },
                onDoubleClick = {
                    if (selectionMode) {
                        onToggleSelect()
                    } else {
                        doubleTapCueVisible = false
                        onResume()
                    }
                },
            ),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        .width(92.dp)
                        .height(56.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(StreamForgeLightColors.Slate100)
                        .border(0.5.dp, StreamForgeLightColors.Slate200, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (poster != null) {
                        Image(
                            bitmap = poster,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            imageVector = StreamForgeIcons.Play,
                            contentDescription = null,
                            tint = StreamForgeLightColors.Slate400,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (doubleTapCueVisible && !selectionMode) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0x99020617)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "双击顶格播",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                        }
                    }
                    if (selectionMode) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(4.dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.White.copy(alpha = 0.92f)
                                )
                                .border(
                                    1.2.dp,
                                    if (selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate400,
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = StreamForgeIcons.Check,
                                    contentDescription = "已选中",
                                    tint = StreamForgeLightColors.PureWhite,
                                    modifier = Modifier.size(11.dp),
                                )
                            }
                        }
                    }
                    if (item.completed) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(3.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(StreamForgeLightColors.Emerald600.copy(alpha = 0.92f))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "已完",
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.PureWhite,
                            )
                        }
                    }
                    val slicedCount = item.rawJson.optInt("sliceCount", 0)
                    if (item.rawJson.optBoolean("hasSlices", false) || slicedCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(3.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(StreamForgeLightColors.Violet600.copy(alpha = 0.9f))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = if (slicedCount > 0) "已切${slicedCount}" else "已切片",
                                fontSize = 8.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.PureWhite,
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = item.title,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate900,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Text(
                                text = if (isFavorite) "★" else "☆",
                                fontSize = 14.5.sp,
                                color = if (isFavorite) StreamForgeLightColors.Amber700 else StreamForgeLightColors.Slate400,
                                modifier = Modifier.clickable { onToggleFavorite() },
                            )
                            Icon(
                                imageVector = StreamForgeIcons.Wrench,
                                contentDescription = "管理标签与进度",
                                tint = StreamForgeLightColors.Slate400,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { onManage() },
                            )
                            Icon(
                                imageVector = StreamForgeIcons.Trash,
                                contentDescription = "删除",
                                tint = StreamForgeLightColors.Slate400,
                                modifier = Modifier
                                    .size(15.dp)
                                    .clickable { onDelete() },
                            )
                        }
                    }

                    val metaBadgeCount =
                        (if (item.siteName.isNotBlank()) 1 else 0) +
                            (if (item.episodeLabel.isNotBlank()) 1 else 0) +
                            (if (playlistInfo != null) 1 else 0) +
                            (if (resText.isNotBlank()) 1 else 0) +
                            (if (item.isHls) 1 else 0) +
                            (if (item.useProxy) 1 else 0)
                    val metaModifier = if (metaBadgeCount > 3) {
                        Modifier.horizontalScroll(rememberScrollState())
                    } else {
                        Modifier
                    }
                    Row(
                        modifier = metaModifier,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.siteName.isNotBlank()) {
                            Text(
                                text = item.siteName,
                                fontSize = 10.5.sp,
                                color = StreamForgeLightColors.Slate500,
                                maxLines = 1,
                            )
                        }
                        if (item.episodeLabel.isNotBlank()) {
                            SmallTag(item.episodeLabel, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate700, StreamForgeLightColors.Slate200)
                        }
                        if (playlistInfo != null && playlistInfo.second > 1) {
                            val queueLabel = if (playlistInfo.first >= 0) {
                                "连播 ${playlistInfo.first + 1}/${playlistInfo.second}"
                            } else {
                                "连播 ${playlistInfo.second}集"
                            }
                            SmallTag(queueLabel, StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                        }
                        if (resText.isNotBlank()) {
                            SmallTag(resText, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate700, StreamForgeLightColors.Slate200)
                        }
                        if (item.isHls) {
                            SmallTag("HLS", StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                        }
                        if (item.useProxy) {
                            SmallTag("代理", StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                        }
                    }

                    if (item.tags.isNotEmpty()) {
                        val displayTags = remember(item.tags) {
                            if (item.tags.size <= 4) item.tags else item.tags.take(4)
                        }
                        val tagsModifier = if (displayTags.size > 2) {
                            Modifier.horizontalScroll(rememberScrollState())
                        } else {
                            Modifier
                        }
                        Row(
                            modifier = tagsModifier,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            displayTags.forEach { tag ->
                                val palette = remember(tag, tagColorMap) {
                                    NativeStore.resolveTagColorPalette(tag, tagColorMap)
                                }
                                SmallTag(tag, palette.pillBg, palette.pillFg, palette.pillBorder)
                            }
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(StreamForgeLightColors.Slate100)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth((item.progressRatio.toFloat()).coerceIn(0f, 1f))
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(
                            if (item.completed) StreamForgeLightColors.Emerald600 else StreamForgeLightColors.Blue600
                        )
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = footerMetaText,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = StreamForgeLightColors.Slate500,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val hasNextInQueue = playlistInfo != null &&
                        playlistInfo.first >= 0 &&
                        playlistInfo.first + 1 < playlistInfo.second
                    if (hasNextInQueue) {
                        Surface(
                            color = StreamForgeLightColors.Emerald50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.clickable { onPlayNextEpisode() },
                        ) {
                            Text(
                                text = "下集 ›",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Emerald700,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Surface(
                        color = StreamForgeLightColors.Slate100,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.clickable { onOpenPlayPage() },
                    ) {
                        Text(
                            text = "播放页",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Slate700,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Surface(
                        color = StreamForgeLightColors.Blue50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.clickable { onResume() },
                    ) {
                        Text(
                            text = "顶格续播 ›",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Blue700,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeRepoStudioScreen(
    snapshot: NativeAppSnapshot,
    publishingWorkspaceId: String?,
    onAddWorkspace: () -> Unit,
    onPreviewRepo: (NativeWorkspaceItem) -> Unit,
    onPreviewPlugins: (NativeWorkspaceItem) -> Unit,
    onCopySources: (NativeWorkspaceItem) -> Unit,
    onCopyRepoUrl: (NativeWorkspaceItem) -> Unit,
    onInstallCloudStreamRepo: (NativeWorkspaceItem) -> Unit = {},
    onDedupeWorkspace: (NativeWorkspaceItem) -> Unit,
    onShareSources: (NativeWorkspaceItem) -> Unit,
    onSaveSourcesFile: (NativeWorkspaceItem) -> Unit,
    onOpenCodegen: (NativeWorkspaceItem) -> Unit,
    onShowQr: (NativeWorkspaceItem) -> Unit = {},
    onExportZip: (NativeWorkspaceItem) -> Unit,
    onEditWorkspace: (NativeWorkspaceItem) -> Unit,
    onPublishWorkspace: (NativeWorkspaceItem) -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "repo-header", contentType = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "多仓库管理 (${snapshot.workspaces.size})",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Slate900,
                    )
                    Text(
                        text = "共 ${snapshot.totalSiteCount} 个站点 · 支持导出 sources.json 与一键发布",
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Slate500,
                    )
                }
                Button(
                    onClick = onAddWorkspace,
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                ) {
                    Icon(
                        imageVector = StreamForgeIcons.Plus,
                        contentDescription = null,
                        modifier = Modifier.size(13.5.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("新建仓库", fontSize = 11.sp, maxLines = 1)
                }
            }
        }
        if (snapshot.workspaces.isEmpty()) {
            item(key = "repo-empty", contentType = "empty") {
                EmptyCard("暂无仓库数据", "点击右上角「新建仓库」，或从顶部「恢复」导入备份 JSON。")
            }
        } else {
            itemsIndexed(
                items = snapshot.workspaces,
                key = { idx, ws -> "${ws.id}#$idx" },
                contentType = { _, _ -> "repo-card" },
            ) { _, ws ->
                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ws.label,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Slate900,
                                )
                                Text(
                                    text = "${ws.githubRepoName} · ${ws.enabledSiteCount}/${ws.sites.size} 站点启用",
                                    fontSize = 11.sp,
                                    color = StreamForgeLightColors.Slate500,
                                )
                            }
                            SmallTag(ws.category, StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = { onPreviewRepo(ws) },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("repo.json", fontSize = 11.sp, color = StreamForgeLightColors.Slate700, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onPreviewPlugins(ws) },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("plugins.json", fontSize = 11.sp, color = StreamForgeLightColors.Slate700, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onOpenCodegen(ws) },
                                enabled = ws.sites.isNotEmpty(),
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Violet300),
                            ) {
                                Text("源码/工作流", fontSize = 11.sp, color = StreamForgeLightColors.Violet700, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onShowQr(ws) },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            ) {
                                Text("二维码", fontSize = 11.sp, color = StreamForgeLightColors.Blue700, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onExportZip(ws) },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            ) {
                                Text("整库 ZIP", fontSize = 11.sp, color = StreamForgeLightColors.Emerald700, maxLines = 1)
                            }
                            Button(
                                onClick = { onCopySources(ws) },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            ) {
                                Text("复制源", fontSize = 11.sp, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onCopyRepoUrl(ws) },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("订阅链", fontSize = 11.sp, color = StreamForgeLightColors.Blue700, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onInstallCloudStreamRepo(ws) },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            ) {
                                Text("一键导入 CS", fontSize = 11.sp, color = StreamForgeLightColors.Blue700, maxLines = 1)
                            }
                            if (ws.sites.size > 1) {
                                OutlinedButton(
                                    onClick = { onDedupeWorkspace(ws) },
                                    modifier = Modifier.height(34.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text("去重", fontSize = 11.sp, color = StreamForgeLightColors.Slate700, maxLines = 1)
                                }
                            }
                            OutlinedButton(
                                onClick = { onEditWorkspace(ws) },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Icon(
                                    imageVector = StreamForgeIcons.Wrench,
                                    contentDescription = "编辑仓库",
                                    tint = StreamForgeLightColors.Slate700,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            OutlinedButton(
                                onClick = { onSaveSourcesFile(ws) },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Icon(
                                    imageVector = StreamForgeIcons.Download,
                                    contentDescription = "保存 sources.json",
                                    tint = StreamForgeLightColors.Slate700,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            OutlinedButton(
                                onClick = { onShareSources(ws) },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Icon(
                                    imageVector = StreamForgeIcons.Share,
                                    contentDescription = "分享",
                                    tint = StreamForgeLightColors.Slate700,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                        val isPublishingThis = publishingWorkspaceId == ws.id
                        val anyPublishing = publishingWorkspaceId != null
                        OutlinedButton(
                            enabled = !anyPublishing,
                            onClick = { onPublishWorkspace(ws) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(34.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isPublishingThis) StreamForgeLightColors.Slate200 else StreamForgeLightColors.Emerald200,
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Upload,
                                contentDescription = null,
                                tint = if (anyPublishing) StreamForgeLightColors.Slate400 else StreamForgeLightColors.Emerald700,
                                modifier = Modifier.size(13.5.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (isPublishingThis) "正在发布到 GitHub..." else "发布 repo / plugins / sources 到 GitHub",
                                fontSize = 11.sp,
                                color = if (anyPublishing) StreamForgeLightColors.Slate400 else StreamForgeLightColors.Emerald700,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NativeGitHubAndSystemScreen(
    snapshot: NativeAppSnapshot,
    favoritesCount: Int,
    crashLogsTick: Int,
    posterCacheTick: Int,
    isCheckingRelease: Boolean,
    isCloudSyncing: Boolean,
    cloudSyncTick: Int,
    cloudSyncStatus: Pair<Boolean, String>?,
    preferNativeStart: Boolean,
    onTogglePreferNativeStart: (Boolean) -> Unit,
    onOpenProxy: () -> Unit,
    onOpenAsrPanel: () -> Unit,
    onOpenCrashLogs: () -> Unit,
    onOpenDebugLogs: () -> Unit,
    onOpenPosterCodecSettings: () -> Unit = {},
    onClearPosterCache: () -> Unit,
    onExportBackup: () -> Unit,
    onOpenRestore: () -> Unit,
    onOpenSelectiveBackup: () -> Unit = {},
    onOpenKeystoreGenerator: () -> Unit = {},
    onOpenGestureMemory: () -> Unit = {},
    onOpenSmartBrain: () -> Unit = {},
    onOpenDeepWorkbench: () -> Unit = {},
    onOpenSilentSniff: () -> Unit = {},
    onOpenGitHubDirectPublish: () -> Unit = {},
    onRefreshSnapshot: () -> Unit,
    onCheckRelease: (String, String) -> Unit,
    onSaveCloudConfig: (token: String, repoSlug: String, branch: String) -> Unit,
    onClearCloudToken: () -> Unit,
    onPushCloudBackup: (token: String, repoSlug: String, branch: String) -> Unit,
    onPullCloudBackup: (token: String, repoSlug: String, branch: String) -> Unit,
    onBackToWebShell: () -> Unit,
    onCloudSnapshotReloaded: () -> Unit = {},
    onCloudConfigSaved: () -> Unit = {},
    onSaveUpdateRepo: (String) -> Unit,
) {
    val context = LocalContext.current
    val settingsScope = rememberCoroutineScope()
    var repoText by remember(snapshot.updateRepo) { mutableStateOf(snapshot.updateRepo) }
    var versionStr by remember { mutableStateOf("加载中...") }
    var crashCount by remember { mutableStateOf(0) }
    var unreadCrashCount by remember { mutableStateOf(0) }
    var cacheSummary by remember { mutableStateOf("计算中...") }
    var autoUpdateEnabled by remember { mutableStateOf(NativeStore.isAutoUpdateCheckEnabled(context)) }
    var apkRetentionPolicy by remember { mutableStateOf(NativeStore.getApkRetentionPolicy(context)) }
    var apkCacheTick by remember { mutableStateOf(0) }
    var apkCacheSummary by remember { mutableStateOf(NativeStore.NativeApkCacheSummary()) }
    var isCleaningApk by remember { mutableStateOf(false) }
    val lastCheckAtMs = remember(isCheckingRelease) { NativeStore.getLastUpdateCheckAtMs(context) }
    val lastCheckLabel = remember(lastCheckAtMs) {
        if (lastCheckAtMs <= 0L) "尚未检测"
        else java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(java.util.Date(lastCheckAtMs))
    }

    LaunchedEffect(apkCacheTick, isCheckingRelease) {
        apkCacheSummary = withContext(Dispatchers.IO) {
            NativeStore.getApkCacheSummary(context)
        }
    }

    LaunchedEffect(crashLogsTick) {
        val info = withContext(Dispatchers.IO) {
            val v = CrashLogManager.getAppVersion(context).ifBlank { "未知版本" }
            val c = CrashLogManager.getLogs(context).length()
            val u = CrashLogManager.getUnreadCount(context)
            Triple(v, c, u)
        }
        versionStr = info.first
        crashCount = info.second
        unreadCrashCount = info.third
    }

    LaunchedEffect(posterCacheTick) {
        val loaded = withContext(Dispatchers.IO) {
            NativePosterLoader.getCacheStats(context) to NativeCatalogCache.getStats(context)
        }
        val stats = loaded.first
        val cStats = loaded.second
        val savedPart = if (stats.savedRatioPct > 0) " · 省${stats.savedRatioPct}%" else ""
        val fmtPart = if (stats.jxlFiles > 0) "JXL ${stats.jxlFiles}" else if (stats.webpFiles > 0) "WebP ${stats.webpFiles}" else "${stats.diskFiles} 张"
        cacheSummary = "$fmtPart · ${NativeStore.formatBytes(stats.diskBytes)}$savedPart · 片单 ${cStats.videoCount} 部"
    }

    val syncStatusText = remember(
        snapshot.lastSyncedAtMs,
        snapshot.workspaces.size,
        snapshot.watchHistory.size,
        snapshot.memoryRecords.size,
        favoritesCount,
    ) {
        if (snapshot.lastSyncedAtMs > 0L) {
            "最近同步：${NativeStore.formatRelativeTime(snapshot.lastSyncedAtMs)} · ${snapshot.workspaces.size} 库 / ${snapshot.watchHistory.size} 历史 / $favoritesCount 收藏 / ${snapshot.memoryRecords.size} 记忆"
        } else {
            "${snapshot.workspaces.size} 库 / ${snapshot.watchHistory.size} 历史 / $favoritesCount 收藏 / ${snapshot.memoryRecords.size} 记忆"
        }
    }

    var showAdvancedTools by remember { mutableStateOf(false) }
    var showAdFilterPanel by remember { mutableStateOf(false) }
    var adFilterConfig by remember { mutableStateOf(NativeStore.loadAdFilterConfig(context)) }
    var customAdHostsDraft by remember { mutableStateOf(adFilterConfig.customIgnoredHosts) }
    val githubScrollState = rememberScrollState()
    var githubReauthTick by remember { mutableStateOf(0) }
    var githubInvalidatedTick by remember { mutableStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(githubScrollState)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. Web-parity GitHub 8-digit Device Flow Auth Card (right at top!)
        NativeGitHubDeviceAuthCard(
            useProxy = snapshot.proxyConfig.enabled,
            authTick = cloudSyncTick,
            onAuthStateChanged = onCloudConfigSaved,
            reauthTriggerTick = githubReauthTick,
            invalidatedTick = githubInvalidatedTick,
        )

        // 2. GitHub Plugin Repo Publisher & .cs3 Build Monitor
        Surface(
            color = StreamForgeLightColors.White,
            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "GitHub 插件源仓发布",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate900,
                        )
                        Text(
                            text = "一键创建/推送 CloudStream 插件仓库并监控 .cs3 云端编译",
                            fontSize = 11.sp,
                            color = StreamForgeLightColors.Slate500,
                        )
                    }
                }
                Button(
                    onClick = onOpenGitHubDirectPublish,
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Slate900),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp),
                ) {
                    Icon(StreamForgeIcons.Upload, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("打开源仓发布与 .cs3 编译监控", fontSize = 12.sp)
                }
            }
        }

        // 3. GitHub Cloud Sync V2 (shares the exact same GitHub token!)
        NativeCloudSyncV2Card(
            snapshot = snapshot,
            cloudSyncTick = cloudSyncTick,
            onSnapshotReloaded = onCloudSnapshotReloaded,
            onConfigSaved = onCloudConfigSaved,
            onJumpToGithubAuth = {
                settingsScope.launch {
                    githubScrollState.animateScrollTo(0)
                }
                githubReauthTick++
            },
            onAuthInvalidated = {
                githubInvalidatedTick++
            },
        )

        // 4. App Update & Backup / Shell Switch
        Surface(
            color = StreamForgeLightColors.White,
            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "应用更新与数据管理",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Slate900,
                    )
                    Text(
                        text = versionStr,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = StreamForgeLightColors.Slate500,
                    )
                }
                Text(
                    text = syncStatusText,
                    fontSize = 11.sp,
                    color = StreamForgeLightColors.Slate500,
                )
                OutlinedTextField(
                    value = repoText,
                    onValueChange = { repoText = it },
                    placeholder = { Text("GitHub 更新仓库，例如 owner/repo", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = { onSaveUpdateRepo(repoText) },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("保存", fontSize = 11.5.sp)
                    }
                    OutlinedButton(
                        enabled = !isCheckingRelease,
                        onClick = { onCheckRelease(repoText, versionStr) },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text(
                            text = if (isCheckingRelease) "检查中..." else "检查更新",
                            fontSize = 11.5.sp,
                            color = if (isCheckingRelease) StreamForgeLightColors.Slate400 else StreamForgeLightColors.Blue700,
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenRestore,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("导入备份", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    }
                    OutlinedButton(
                        onClick = onExportBackup,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("导出", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    }
                }
                HorizontalDivider(color = StreamForgeLightColors.Slate100)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "启动时自动检测更新",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Slate800,
                        )
                        Text(
                            text = "上次检测：$lastCheckLabel",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = StreamForgeLightColors.Slate500,
                        )
                    }
                    Switch(
                        checked = autoUpdateEnabled,
                        onCheckedChange = { enabled ->
                            autoUpdateEnabled = enabled
                            NativeStore.setAutoUpdateCheckEnabled(context, enabled)
                        },
                    )
                }
                HorizontalDivider(color = StreamForgeLightColors.Slate100)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "安装包自动清理",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Slate800,
                            )
                            Text(
                                text = if (apkCacheSummary.fileCount > 0) {
                                    "当前残留：${NativeStore.formatBytes(apkCacheSummary.totalBytes)}（${apkCacheSummary.fileCount} 个文件）"
                                } else {
                                    "当前无残留安装包或解压缓存"
                                },
                                fontSize = 10.sp,
                                color = if (apkCacheSummary.fileCount > 0) StreamForgeLightColors.Amber700 else StreamForgeLightColors.Emerald700,
                            )
                        }
                        Surface(
                            color = if (apkCacheSummary.fileCount > 0) StreamForgeLightColors.Rose50 else StreamForgeLightColors.Slate50,
                            border = BorderStroke(
                                1.dp,
                                if (apkCacheSummary.fileCount > 0) StreamForgeLightColors.Rose200 else StreamForgeLightColors.Slate200,
                            ),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .clickable(enabled = !isCleaningApk && apkCacheSummary.fileCount > 0) {
                                    isCleaningApk = true
                                    settingsScope.launch {
                                        val (cnt, freed) = withContext(Dispatchers.IO) {
                                            NativeStore.deleteAllApkCache(context)
                                        }
                                        isCleaningApk = false
                                        apkCacheTick++
                                        val msg = if (cnt > 0) {
                                            "已清理 $cnt 个安装包/缓存，释放 ${NativeStore.formatBytes(freed)}"
                                        } else {
                                            "暂无可清理的安装包"
                                        }
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                },
                        ) {
                            Text(
                                text = if (isCleaningApk) "清理中..." else "立刻删除",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (apkCacheSummary.fileCount > 0) StreamForgeLightColors.Rose700 else StreamForgeLightColors.Slate400,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        val options = listOf(
                            "after_install" to "安装完即删",
                            "1d" to "1天",
                            "3d" to "3天",
                            "7d" to "7天",
                            "30d" to "1个月",
                        )
                        for ((key, label) in options) {
                            val selected = apkRetentionPolicy == key
                            Surface(
                                color = if (selected) StreamForgeLightColors.Blue50 else StreamForgeLightColors.Slate50,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
                                ),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier
                                    .weight(if (key == "after_install") 1.55f else 1f)
                                    .height(28.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .clickable {
                                        apkRetentionPolicy = key
                                        NativeStore.setApkRetentionPolicy(context, key)
                                        Toast.makeText(
                                            context,
                                            if (key == "after_install") "已设为：安装完重新打开软件自动清理" else "已设为：安装包保留 $label 后自动清理",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        fontSize = 10.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) StreamForgeLightColors.Blue700 else StreamForgeLightColors.Slate600,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = "默认「安装完即删」：新版本安装完成并重新进入应用后，自动清空安装包、临时分片与解压缓存。",
                        fontSize = 9.5.sp,
                        lineHeight = 13.sp,
                        color = StreamForgeLightColors.Slate500,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "启动直进原生界面",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Slate800,
                        )
                        Text(
                            text = if (preferNativeStart) "已开启：下次冷启动直接进入原生版" else "默认关闭：下次冷启动进入 Web 版",
                            fontSize = 10.5.sp,
                            color = StreamForgeLightColors.Slate500,
                        )
                    }
                    Switch(
                        checked = preferNativeStart,
                        onCheckedChange = onTogglePreferNativeStart,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onBackToWebShell,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                        modifier = Modifier.weight(1f).height(34.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    ) {
                        Icon(
                            imageVector = StreamForgeIcons.ArrowLeft,
                            contentDescription = null,
                            tint = StreamForgeLightColors.Blue700,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text("切回 Web 版", fontSize = 11.5.sp, color = StreamForgeLightColors.Blue700)
                    }
                    OutlinedButton(
                        onClick = onRefreshSnapshot,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        modifier = Modifier.weight(1f).height(34.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    ) {
                        Icon(
                            imageVector = StreamForgeIcons.RefreshCw,
                            contentDescription = null,
                            tint = StreamForgeLightColors.Slate700,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text("刷新数据缓存", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    }
                }
            }
        }

        // 5. Network, Diagnostics & Collapsible Advanced Tools
        Surface(
            color = StreamForgeLightColors.White,
            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "网络与系统设置",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Slate900,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "运行日志 ›",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Blue600,
                            modifier = Modifier.clickable { onOpenDebugLogs() },
                        )
                        Text(
                            text = if (unreadCrashCount > 0) "异常日志 ($unreadCrashCount) ›" else "异常日志 ›",
                            fontSize = 11.5.sp,
                            fontWeight = if (unreadCrashCount > 0) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (unreadCrashCount > 0 || crashCount > 0) StreamForgeLightColors.Rose600 else StreamForgeLightColors.Blue600,
                            modifier = Modifier.clickable { onOpenCrashLogs() },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "持久缓存：$cacheSummary",
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Slate500,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "JXL设置 ›",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Blue600,
                            modifier = Modifier.clickable { onOpenPosterCodecSettings() },
                        )
                        Text(
                            text = "手动清除 ›",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Rose600,
                            modifier = Modifier.clickable { onClearPosterCache() },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onOpenProxy,
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            text = if (snapshot.proxyConfig.enabled) "代理已开 :${snapshot.proxyConfig.port}" else "配置 SOCKS5 代理",
                            fontSize = 11.5.sp,
                            color = if (snapshot.proxyConfig.enabled) StreamForgeLightColors.Violet700 else StreamForgeLightColors.Slate700,
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenAsrPanel,
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("离线翻译设置", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    }
                }
                HorizontalDivider(color = StreamForgeLightColors.Slate100)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAdFilterPanel = !showAdFilterPanel }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "智能广告与短视频过滤",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Slate800,
                            )
                            Surface(
                                color = StreamForgeLightColors.Emerald50,
                                border = BorderStroke(0.5.dp, StreamForgeLightColors.Emerald200),
                                shape = RoundedCornerShape(4.dp),
                            ) {
                                Text(
                                    text = "实时生效",
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = StreamForgeLightColors.Emerald700,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                            }
                        }
                        Text(
                            text = NativeStore.formatAdFilterSummary(adFilterConfig),
                            fontSize = 10.sp,
                            color = StreamForgeLightColors.Slate500,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = if (showAdFilterPanel) "收起 ▴" else "调节 ▾",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = StreamForgeLightColors.Blue600,
                    )
                }
                if (showAdFilterPanel) {
                    val tinyMbSteps = listOf(0, 2, 3, 5, 8, 12, 15, 20, 30, 50)
                    val realMbSteps = listOf(5, 10, 12, 15, 20, 25, 40, 60, 80, 120)
                    val tinySecSteps = listOf(0, 15, 25, 30, 45, 60, 75, 90, 120, 180)
                    val realSecSteps = listOf(30, 60, 90, 120, 180, 240, 300, 600)
                    fun stepValue(steps: List<Int>, current: Int, delta: Int): Int {
                        return if (delta > 0) {
                            steps.firstOrNull { it > current } ?: steps.last()
                        } else {
                            steps.lastOrNull { it < current } ?: steps.first()
                        }
                    }
                    fun commitAdCfg(next: NativeStore.NativeAdFilterConfig, syncDraft: Boolean = false) {
                        val saved = NativeStore.saveAdFilterConfig(context, next)
                        adFilterConfig = saved
                        if (syncDraft) {
                            customAdHostsDraft = saved.customIgnoredHosts
                        }
                    }
                    val activeCustomHosts = remember(adFilterConfig.customIgnoredHosts) {
                        NativeStore.parseAdHostList(adFilterConfig.customIgnoredHosts)
                    }
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                val presets = listOf(
                                    "loose" to "宽松",
                                    "standard" to "标准",
                                    "strict" to "严格",
                                    "custom" to "自定义",
                                )
                                for ((pKey, pLabel) in presets) {
                                    val selected = adFilterConfig.preset == pKey
                                    Surface(
                                        color = if (selected) StreamForgeLightColors.Blue50 else StreamForgeLightColors.White,
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
                                        ),
                                        shape = RoundedCornerShape(7.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(28.dp)
                                            .clip(RoundedCornerShape(7.dp))
                                            .clickable {
                                                if (pKey == "custom") {
                                                    commitAdCfg(adFilterConfig.copy(preset = "custom"))
                                                } else {
                                                    commitAdCfg(
                                                        NativeStore.presetAdFilterConfig(
                                                            pKey,
                                                            keepHosts = adFilterConfig.customIgnoredHosts,
                                                        ),
                                                    )
                                                }
                                            },
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = pLabel,
                                                fontSize = 10.5.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (selected) StreamForgeLightColors.Blue700 else StreamForgeLightColors.Slate600,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                            Text(
                                text = when (adFilterConfig.preset) {
                                    "loose" -> "宽松防误杀：适合短片/预告站，仅过滤 <3MB 或 <25 秒的极短广告。"
                                    "strict" -> "严格去广：适合长片站，拦截 <12MB 或 <120 秒的片头广告。"
                                    "custom" -> "自定义规则：微调大小/时长/开关后，静默嗅探与内置浏览器即时生效。"
                                    else -> "标准推荐：兼顾正片识别与广告拦截，默认 <5MB / <75 秒，≥25MB / ≥180 秒锁定正片。"
                                },
                                fontSize = 9.5.sp,
                                lineHeight = 13.sp,
                                color = StreamForgeLightColors.Slate500,
                            )
                            HorizontalDivider(color = StreamForgeLightColors.Slate200)
                            NativeAdThresholdStepperRow(
                                label = "拦截短片/广告 MP4",
                                valueText = if (adFilterConfig.tinyAdMp4Mb <= 0) "不限" else "< ${adFilterConfig.tinyAdMp4Mb} MB",
                                hint = "误杀小视频时调低或设为「不限」",
                                canMinus = adFilterConfig.tinyAdMp4Mb > tinyMbSteps.first(),
                                canPlus = adFilterConfig.tinyAdMp4Mb < tinyMbSteps.last(),
                                onMinus = {
                                    commitAdCfg(
                                        adFilterConfig.copy(
                                            preset = "custom",
                                            tinyAdMp4Mb = stepValue(tinyMbSteps, adFilterConfig.tinyAdMp4Mb, -1),
                                        ),
                                    )
                                },
                                onPlus = {
                                    commitAdCfg(
                                        adFilterConfig.copy(
                                            preset = "custom",
                                            tinyAdMp4Mb = stepValue(tinyMbSteps, adFilterConfig.tinyAdMp4Mb, 1),
                                        ),
                                    )
                                },
                            )
                            NativeAdThresholdStepperRow(
                                label = "认定正片 MP4 下限",
                                valueText = "≥ ${adFilterConfig.realFeatureMp4Mb} MB",
                                hint = "达到即优先排在最前并锁定正片",
                                canMinus = adFilterConfig.realFeatureMp4Mb > maxOf(realMbSteps.first(), adFilterConfig.tinyAdMp4Mb),
                                canPlus = adFilterConfig.realFeatureMp4Mb < realMbSteps.last(),
                                onMinus = {
                                    commitAdCfg(
                                        adFilterConfig.copy(
                                            preset = "custom",
                                            realFeatureMp4Mb = stepValue(realMbSteps, adFilterConfig.realFeatureMp4Mb, -1),
                                        ),
                                    )
                                },
                                onPlus = {
                                    commitAdCfg(
                                        adFilterConfig.copy(
                                            preset = "custom",
                                            realFeatureMp4Mb = stepValue(realMbSteps, adFilterConfig.realFeatureMp4Mb, 1),
                                        ),
                                    )
                                },
                            )
                            NativeAdThresholdStepperRow(
                                label = "拦截短片/广告时长",
                                valueText = if (adFilterConfig.tinyAdDurationSec <= 0) "不限" else "< ${adFilterConfig.tinyAdDurationSec} 秒",
                                hint = "同时作用于 HLS 时长探测与页面动态广告",
                                canMinus = adFilterConfig.tinyAdDurationSec > tinySecSteps.first(),
                                canPlus = adFilterConfig.tinyAdDurationSec < tinySecSteps.last(),
                                onMinus = {
                                    commitAdCfg(
                                        adFilterConfig.copy(
                                            preset = "custom",
                                            tinyAdDurationSec = stepValue(tinySecSteps, adFilterConfig.tinyAdDurationSec, -1),
                                        ),
                                    )
                                },
                                onPlus = {
                                    commitAdCfg(
                                        adFilterConfig.copy(
                                            preset = "custom",
                                            tinyAdDurationSec = stepValue(tinySecSteps, adFilterConfig.tinyAdDurationSec, 1),
                                        ),
                                    )
                                },
                            )
                            NativeAdThresholdStepperRow(
                                label = "认定正片时长下限",
                                valueText = "≥ ${adFilterConfig.realFeatureDurationSec} 秒",
                                hint = "高于此时长且分片可达即视为正片",
                                canMinus = adFilterConfig.realFeatureDurationSec > maxOf(realSecSteps.first(), adFilterConfig.tinyAdDurationSec),
                                canPlus = adFilterConfig.realFeatureDurationSec < realSecSteps.last(),
                                onMinus = {
                                    commitAdCfg(
                                        adFilterConfig.copy(
                                            preset = "custom",
                                            realFeatureDurationSec = stepValue(realSecSteps, adFilterConfig.realFeatureDurationSec, -1),
                                        ),
                                    )
                                },
                                onPlus = {
                                    commitAdCfg(
                                        adFilterConfig.copy(
                                            preset = "custom",
                                            realFeatureDurationSec = stepValue(realSecSteps, adFilterConfig.realFeatureDurationSec, 1),
                                        ),
                                    )
                                },
                            )
                            HorizontalDivider(color = StreamForgeLightColors.Slate200)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text("未知广告跳转特征识别", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate800)
                                    Text("不依赖固定域名，识别 H4sI 压缩跳转、追踪 .php/.cgi 及 zoneid/clickid 参数", fontSize = 9.sp, lineHeight = 12.sp, color = StreamForgeLightColors.Slate500)
                                }
                                Switch(
                                    checked = adFilterConfig.smartBehaviorEnabled,
                                    onCheckedChange = { checked ->
                                        commitAdCfg(adFilterConfig.copy(preset = "custom", smartBehaviorEnabled = checked))
                                    },
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text("过滤动态遮挡/小视频广告", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate800)
                                    Text("自动隐藏并忽略悬浮/固定定位、无控件静音循环播放的小视频遮挡层", fontSize = 9.sp, lineHeight = 12.sp, color = StreamForgeLightColors.Slate500)
                                }
                                Switch(
                                    checked = adFilterConfig.filterDynamicOverlays,
                                    onCheckedChange = { checked ->
                                        commitAdCfg(adFilterConfig.copy(preset = "custom", filterDynamicOverlays = checked))
                                    },
                                )
                            }
                            HorizontalDivider(color = StreamForgeLightColors.Slate200)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (activeCustomHosts.isEmpty()) "自定义拦截广告域名（可选）" else "自定义拦截广告域名（已生效 ${activeCustomHosts.size} 项）",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = StreamForgeLightColors.Slate800,
                                    )
                                    if (activeCustomHosts.isNotEmpty()) {
                                        Text(
                                            text = "清空域名",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = StreamForgeLightColors.Rose600,
                                            modifier = Modifier.clickable {
                                                commitAdCfg(adFilterConfig.copy(customIgnoredHosts = ""), syncDraft = true)
                                                Toast.makeText(context, "已清空自定义广告域名", Toast.LENGTH_SHORT).show()
                                            },
                                        )
                                    }
                                }
                                if (activeCustomHosts.isNotEmpty()) {
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        activeCustomHosts.forEach { host ->
                                            Surface(
                                                color = StreamForgeLightColors.White,
                                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                                shape = RoundedCornerShape(6.dp),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Text(
                                                        text = host,
                                                        fontSize = 10.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = StreamForgeLightColors.Slate700,
                                                        maxLines = 1,
                                                    )
                                                    Text(
                                                        text = "×",
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = StreamForgeLightColors.Slate400,
                                                        modifier = Modifier.clickable {
                                                            val nextHosts = activeCustomHosts.filterNot { it == host }.joinToString(", ")
                                                            commitAdCfg(adFilterConfig.copy(customIgnoredHosts = nextHosts), syncDraft = true)
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                OutlinedTextField(
                                    value = customAdHostsDraft,
                                    onValueChange = { customAdHostsDraft = it },
                                    placeholder = { Text("输入广告域名，如 badad.com, tracker.xyz（逗号或换行分隔）", fontSize = 10.sp) },
                                    singleLine = false,
                                    minLines = 1,
                                    maxLines = 3,
                                    textStyle = LocalTextStyle.current.copy(fontSize = 11.sp),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            commitAdCfg(
                                                NativeStore.presetAdFilterConfig("standard", keepHosts = adFilterConfig.customIgnoredHosts),
                                            )
                                            Toast.makeText(context, "已恢复标准阈值（已保留自定义域名）", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.weight(1f).height(30.dp),
                                        shape = RoundedCornerShape(7.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    ) {
                                        Text("恢复标准", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate700, maxLines = 1)
                                    }
                                    Button(
                                        onClick = {
                                            val parsed = NativeStore.parseAdHostList(customAdHostsDraft)
                                            val normalizedText = parsed.joinToString(", ")
                                            commitAdCfg(adFilterConfig.copy(customIgnoredHosts = normalizedText), syncDraft = true)
                                            val msg = if (parsed.isEmpty()) {
                                                if (customAdHostsDraft.isBlank()) "已清空自定义广告域名" else "未识别到有效域名（需包含点号，如 ad.com）"
                                            } else {
                                                "已生效 ${parsed.size} 个自定义广告域名（网络与抓流同步拦截）"
                                            }
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.weight(1f).height(30.dp),
                                        shape = RoundedCornerShape(7.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    ) {
                                        Text("保存域名", fontSize = 10.5.sp, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = StreamForgeLightColors.Slate100)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAdvancedTools = !showAdvancedTools }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "更多高级工具（按模块备份 / 诊断 / 调试台）",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = StreamForgeLightColors.Slate600,
                    )
                    Text(
                        text = if (showAdvancedTools) "收起 ▴" else "展开 ▾",
                        fontSize = 11.5.sp,
                        color = StreamForgeLightColors.Blue600,
                    )
                }
                if (showAdvancedTools) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onOpenSelectiveBackup,
                            modifier = Modifier.weight(1f).height(34.dp),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("按模块备份/恢复", fontSize = 11.sp, color = StreamForgeLightColors.Blue700, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onOpenSmartBrain,
                            modifier = Modifier.weight(1f).height(34.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("智能引擎诊断", fontSize = 11.sp, color = StreamForgeLightColors.Emerald700, maxLines = 1)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onOpenGestureMemory,
                            modifier = Modifier.weight(1f).height(34.dp),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("手势行为记忆", fontSize = 11.sp, color = StreamForgeLightColors.Violet700, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onOpenKeystoreGenerator,
                            modifier = Modifier.weight(1f).height(34.dp),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("Keystore 证书", fontSize = 11.sp, color = StreamForgeLightColors.Slate700, maxLines = 1)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onOpenDeepWorkbench,
                            modifier = Modifier.weight(1f).height(34.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("工坊深度调试台", fontSize = 11.sp, color = StreamForgeLightColors.Blue700, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onOpenSilentSniff,
                            modifier = Modifier.weight(1f).height(34.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("静默嗅探与反屏蔽", fontSize = 11.sp, color = StreamForgeLightColors.Emerald700, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeAdThresholdStepperRow(
    label: String,
    valueText: String,
    hint: String,
    canMinus: Boolean = true,
    canPlus: Boolean = true,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate800)
            Text(hint, fontSize = 9.sp, color = StreamForgeLightColors.Slate500, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Surface(
                color = if (canMinus) StreamForgeLightColors.White else StreamForgeLightColors.Slate100,
                border = BorderStroke(1.dp, if (canMinus) StreamForgeLightColors.Slate200 else StreamForgeLightColors.Slate100),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = canMinus) { onMinus() },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        "−",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canMinus) StreamForgeLightColors.Slate700 else StreamForgeLightColors.Slate300,
                    )
                }
            }
            Box(
                modifier = Modifier.widthIn(min = 52.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = valueText,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Blue700,
                    maxLines = 1,
                )
            }
            Surface(
                color = if (canPlus) StreamForgeLightColors.White else StreamForgeLightColors.Slate100,
                border = BorderStroke(1.dp, if (canPlus) StreamForgeLightColors.Slate200 else StreamForgeLightColors.Slate100),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = canPlus) { onPlus() },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        "+",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canPlus) StreamForgeLightColors.Slate700 else StreamForgeLightColors.Slate300,
                    )
                }
            }
        }
    }
}

@Composable
private fun NativeAddSiteDialog(
    onDismiss: () -> Unit,
    onAdd: (name: String, baseUrl: String, useProxy: Boolean) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("https://") }
    var useProxy by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Text(
                text = "新增站点",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = StreamForgeLightColors.Slate900,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("站点名称（可留空自动取域名）", fontSize = 11.5.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("站点地址", fontSize = 11.5.sp) },
                    placeholder = { Text("https://example.com", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("默认走 SOCKS5 代理", fontSize = 12.sp, color = StreamForgeLightColors.Slate700)
                    Switch(checked = useProxy, onCheckedChange = { useProxy = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(name, url, useProxy) },
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("添加", fontSize = 12.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

@Composable
private fun NativeSiteManageDialog(
    site: NativeSiteItem,
    otherWorkspaces: List<NativeWorkspaceItem> = emptyList(),
    onDismiss: () -> Unit,
    onOpenBrowser: () -> Unit,
    onSearchVod: () -> Unit,
    onOpenDeepDebug: () -> Unit = {},
    onSaveDetails: (name: String, baseUrl: String, language: String, pluginStatus: Int, homePageUrl: String, searchUrlTemplate: String, searchTemplateLocked: Boolean) -> Unit,
    onReextractFromHome: (homeUrl: String, keepSearchLocked: Boolean) -> Unit = { _, _ -> },
    onToggleSearchLocked: (Boolean) -> Unit = {},
    onClearLearnedMemory: () -> Unit = {},
    onToggleEnabled: () -> Unit,
    onToggleProxy: () -> Unit,
    onPinToTop: () -> Unit = {},
    onDuplicate: () -> Unit = {},
    onMoveToWorkspace: (NativeWorkspaceItem) -> Unit = {},
    onCopyToWorkspace: (NativeWorkspaceItem) -> Unit = {},
    onDelete: () -> Unit,
) {
    var editName by remember(site.id) { mutableStateOf(site.name) }
    var editUrl by remember(site.id) { mutableStateOf(site.baseUrl) }
    var editHomeUrl by remember(site.id) { mutableStateOf(site.homePageUrl) }
    var editSearchTpl by remember(site.id) { mutableStateOf(site.searchUrlTemplate) }
    var editSearchLocked by remember(site.id) { mutableStateOf(site.searchTemplateLocked) }
    var editLang by remember(site.id) {
        mutableStateOf(site.rawJson.optString("language", "zh").lowercase(Locale.US).ifBlank { "zh" })
    }
    var editStatus by remember(site.id) {
        mutableStateOf(site.rawJson.optInt("status", 1).coerceIn(0, 3))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Text(
                text = "管理站点",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = StreamForgeLightColors.Slate900,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = editName,
                    onValueChange = { editName = it },
                    label = { Text("站点名称", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = editUrl,
                    onValueChange = { editUrl = it },
                    label = { Text("站点地址", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                        value = editHomeUrl,
                        onValueChange = { editHomeUrl = it },
                        label = { Text("自定义首页入口（非根目录，如 /cn/）", fontSize = 10.5.sp) },
                        placeholder = { Text("留空则使用站点根目录", fontSize = 10.5.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = {
                                val target = editHomeUrl.trim().ifBlank { editUrl.trim() }
                                onReextractFromHome(target, editSearchLocked)
                            },
                            shape = RoundedCornerShape(7.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Text("按入口重抓规则", fontSize = 10.5.sp, color = StreamForgeLightColors.Blue700)
                        }
                        if (editHomeUrl.isNotBlank()) {
                            TextButton(
                                onClick = { editHomeUrl = "" },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text("清除入口", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate500)
                            }
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                        value = editSearchTpl,
                        onValueChange = { if (!editSearchLocked) editSearchTpl = it },
                        readOnly = editSearchLocked,
                        label = { Text(if (editSearchLocked) "搜索模板（已锁定保护）" else "搜索模板（支持 {query}）", fontSize = 10.5.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (editSearchLocked) "换词/嗅探/重抓均不会覆盖" else "允许嗅探与重抓自动更新",
                            fontSize = 10.sp,
                            color = if (editSearchLocked) StreamForgeLightColors.Amber700 else StreamForgeLightColors.Slate500,
                        )
                        Surface(
                            color = if (editSearchLocked) StreamForgeLightColors.Amber50 else StreamForgeLightColors.Slate100,
                            border = BorderStroke(1.dp, if (editSearchLocked) StreamForgeLightColors.Amber200 else StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clickable {
                                val next = !editSearchLocked
                                editSearchLocked = next
                                onToggleSearchLocked(next)
                            },
                        ) {
                            Text(
                                text = if (editSearchLocked) "已锁定 · 解锁" else "锁定搜索目录",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (editSearchLocked) StreamForgeLightColors.Amber700 else StreamForgeLightColors.Slate700,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
                if (site.dynamicPlayerEndpoint.isNotBlank()) {
                    Text(
                        text = "动态接口：${site.dynamicPlayerEndpoint}",
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = StreamForgeLightColors.Violet700,
                    )
                }
                if (NativeStore.isEphemeralHostSessionExpired(site.baseUrl)) {
                    Text(
                        text = "提示：临时反爬会话已过期，建议重新打开浏览器过盾",
                        fontSize = 10.sp,
                        color = StreamForgeLightColors.Amber700,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "规则数：${site.ruleCount} · ${if (site.playableVerified) "已验证可播" else "未验证"}",
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Slate500,
                    )
                    OutlinedButton(
                        onClick = onClearLearnedMemory,
                        shape = RoundedCornerShape(7.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(26.dp),
                    ) {
                        Text("清除学习记忆", fontSize = 10.sp, color = StreamForgeLightColors.Slate700)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("插件语言", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate600)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val langOptions = listOf("zh" to "zh (中文)", "ja" to "ja (日本語)", "en" to "en (English)", "multi" to "multi (多语言)")
                        langOptions.forEach { (code, label) ->
                            val selected = editLang == code
                            Surface(
                                color = if (selected) StreamForgeLightColors.Blue50 else StreamForgeLightColors.Slate50,
                                border = BorderStroke(1.dp, if (selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier.clickable { editLang = code },
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 10.5.sp,
                                    color = if (selected) StreamForgeLightColors.Blue700 else StreamForgeLightColors.Slate600,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("运行状态", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate600)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val statusOptions = listOf(1 to "1 正常", 2 to "2 较慢", 3 to "3 测试版", 0 to "0 维护中")
                        statusOptions.forEach { (st, label) ->
                            val selected = editStatus == st
                            Surface(
                                color = if (selected) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Slate50,
                                border = BorderStroke(1.dp, if (selected) StreamForgeLightColors.Emerald600 else StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier.clickable { editStatus = st },
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 10.5.sp,
                                    color = if (selected) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Slate600,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onToggleEnabled,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            text = if (site.enabled) "禁用站点" else "启用站点",
                            fontSize = 12.sp,
                            color = StreamForgeLightColors.Slate700,
                        )
                    }
                    OutlinedButton(
                        onClick = onToggleProxy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            text = if (site.useProxy) "切为直连" else "开启代理",
                            fontSize = 12.sp,
                            color = StreamForgeLightColors.Violet700,
                        )
                    }
                }
                OutlinedButton(
                    onClick = onSearchVod,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(
                        imageVector = StreamForgeIcons.Search,
                        contentDescription = null,
                        tint = StreamForgeLightColors.Blue700,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("原生片库（免 WebView 直连 CMS 接口）", fontSize = 12.sp, color = StreamForgeLightColors.Blue700)
                }
                OutlinedButton(
                    onClick = onOpenDeepDebug,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, StreamForgeLightColors.Violet300),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(
                        imageVector = StreamForgeIcons.Wrench,
                        contentDescription = null,
                        tint = StreamForgeLightColors.Violet700,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("工坊深度调试（请求头 / 规则测试 / 7 阶段解密）", fontSize = 11.5.sp, color = StreamForgeLightColors.Violet700)
                }
                if (otherWorkspaces.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "移动到其他仓库：",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Slate600,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            otherWorkspaces.forEach { targetWs ->
                                Surface(
                                    color = StreamForgeLightColors.Slate100,
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                    shape = RoundedCornerShape(7.dp),
                                    modifier = Modifier.clickable { onMoveToWorkspace(targetWs) },
                                ) {
                                    Text(
                                        text = "→ ${targetWs.label}",
                                        fontSize = 11.sp,
                                        color = StreamForgeLightColors.Slate700,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                        Text(
                            text = "复制到其他仓库（保留原库）：",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Slate600,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            otherWorkspaces.forEach { targetWs ->
                                Surface(
                                    color = StreamForgeLightColors.Blue50,
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                    shape = RoundedCornerShape(7.dp),
                                    modifier = Modifier.clickable { onCopyToWorkspace(targetWs) },
                                ) {
                                    Text(
                                        text = "+ ${targetWs.label}",
                                        fontSize = 11.sp,
                                        color = StreamForgeLightColors.Blue700,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = onOpenBrowser,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("打开浏览", fontSize = 11.5.sp)
                    }
                    OutlinedButton(
                        onClick = onPinToTop,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("置顶", fontSize = 11.5.sp, color = StreamForgeLightColors.Blue700)
                    }
                    OutlinedButton(
                        onClick = onDuplicate,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("复制", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    }
                    OutlinedButton(
                        onClick = onDelete,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Rose200),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("删除", fontSize = 11.5.sp, color = StreamForgeLightColors.Rose600)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSaveDetails(editName, editUrl, editLang, editStatus, editHomeUrl, editSearchTpl, editSearchLocked) },
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Slate900),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("保存修改", fontSize = 12.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

@Composable
private fun NativeAddWorkspaceDialog(
    onDismiss: () -> Unit,
    onAdd: (label: String, category: String) -> Unit,
) {
    var label by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("综合影视") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Text(
                text = "新建仓库",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = StreamForgeLightColors.Slate900,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("仓库名称", fontSize = 11.5.sp) },
                    placeholder = { Text("例如 动漫源库", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it },
                    label = { Text("分类", fontSize = 11.5.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                val suggestedSlug = remember(label, category) {
                    NativeStore.suggestGithubRepoName(label, category)
                }
                Text(
                    text = "建议 GitHub 仓库名：$suggestedSlug",
                    fontSize = 10.5.sp,
                    color = StreamForgeLightColors.Slate500,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(label, category) },
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("创建", fontSize = 12.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

@Composable
private fun NativeRepoEditDialog(
    workspace: NativeWorkspaceItem,
    onDismiss: () -> Unit,
    onSave: (
        label: String,
        category: String,
        githubRepoName: String,
        description: String,
        author: String,
        baseRawUrl: String,
    ) -> Unit,
    onDelete: () -> Unit,
) {
    var label by remember(workspace.id) { mutableStateOf(workspace.label) }
    var category by remember(workspace.id) { mutableStateOf(workspace.category) }
    var repoName by remember(workspace.id) { mutableStateOf(workspace.githubRepoName) }
    var description by remember(workspace.id) { mutableStateOf(workspace.config.optString("description", "")) }
    var author by remember(workspace.id) { mutableStateOf(workspace.config.optString("author", "CloudStreamForge")) }
    var baseRawUrl by remember(workspace.id) { mutableStateOf(workspace.config.optString("baseRawUrl", "")) }
    var confirmDelete by remember(workspace.id) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Text(
                text = "编辑仓库配置",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = StreamForgeLightColors.Slate900,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("仓库名称", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it },
                    label = { Text("分类", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = repoName,
                    onValueChange = { repoName = it },
                    label = { Text("GitHub 仓库名", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = author,
                    onValueChange = { author = it },
                    label = { Text("作者名", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("描述", fontSize = 11.sp) },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = baseRawUrl,
                    onValueChange = { baseRawUrl = it },
                    label = { Text("Raw 根地址（留空自动生成）", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                HorizontalDivider(color = StreamForgeLightColors.Slate200)
                if (!confirmDelete) {
                    TextButton(
                        onClick = { confirmDelete = true },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            imageVector = StreamForgeIcons.Trash,
                            contentDescription = null,
                            tint = StreamForgeLightColors.Rose600,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("删除此仓库", fontSize = 11.5.sp, color = StreamForgeLightColors.Rose600)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "确认删除「${workspace.label}」？",
                            fontSize = 11.5.sp,
                            color = StreamForgeLightColors.Rose700,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { confirmDelete = false }) {
                            Text("取消", fontSize = 11.sp, color = StreamForgeLightColors.Slate600)
                        }
                        Button(
                            onClick = onDelete,
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Rose600),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp),
                            shape = RoundedCornerShape(7.dp),
                        ) {
                            Text("删除", fontSize = 11.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(label, category, repoName, description, author, baseRawUrl) },
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("保存", fontSize = 12.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NativeProbeResultDialog(
    result: NativeProbeResult,
    onDismiss: () -> Unit,
    onAddSite: (name: String, url: String) -> Unit,
    onOpenBrowser: (String) -> Unit,
    onCopyM3u8: (String) -> Unit,
    onPlayM3u8: (m3u8Url: String, title: String) -> Unit,
    onAutoExtract: (String) -> Unit = {},
) {
    val targetUrl = result.finalUrl.ifBlank { result.url }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = if (result.ok) StreamForgeIcons.CheckCircle else StreamForgeIcons.AlertTriangle,
                    contentDescription = null,
                    tint = if (result.ok) StreamForgeLightColors.Emerald600 else StreamForgeLightColors.Amber500,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "纯原生站点探测",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = result.message,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (result.ok) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Slate700,
                )
                if (result.title.isNotBlank()) {
                    Text(
                        text = "标题：${result.title}",
                        fontSize = 12.sp,
                        color = StreamForgeLightColors.Slate900,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (targetUrl.isNotBlank()) {
                    Text(
                        text = targetUrl,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = StreamForgeLightColors.Slate500,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (result.detectedHints.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        result.detectedHints.forEach { hint ->
                            SmallTag(
                                text = hint,
                                bg = StreamForgeLightColors.Blue50,
                                fg = StreamForgeLightColors.Blue700,
                                border = StreamForgeLightColors.Blue200,
                            )
                        }
                    }
                }
                if (result.sampleM3u8Url.isNotBlank()) {
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "发现直链流：${result.sampleM3u8Url}",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = StreamForgeLightColors.Slate700,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = { onCopyM3u8(result.sampleM3u8Url) },
                                    modifier = Modifier.height(30.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    shape = RoundedCornerShape(7.dp),
                                ) {
                                    Text("复制 m3u8", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate700)
                                }
                                Button(
                                    onClick = { onPlayM3u8(result.sampleM3u8Url, result.title) },
                                    modifier = Modifier.height(30.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    shape = RoundedCornerShape(7.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                                ) {
                                    Text("直接播放", fontSize = 10.5.sp)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (targetUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = { onAutoExtract(targetUrl) },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Violet300),
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("自动提取", fontSize = 11.sp, color = StreamForgeLightColors.Violet700)
                    }
                    OutlinedButton(
                        onClick = { onOpenBrowser(targetUrl) },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("嗅探", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                    }
                    Button(
                        onClick = { onAddSite(result.title, targetUrl) },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("入库", fontSize = 11.sp)
                    }
                } else {
                    Button(onClick = onDismiss, shape = RoundedCornerShape(8.dp)) {
                        Text("关闭", fontSize = 12.sp)
                    }
                }
            }
        },
        dismissButton = {
            if (targetUrl.isNotBlank()) {
                TextButton(onClick = onDismiss) {
                    Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
                }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NativeHistoryManageDialog(
    item: NativeWatchHistoryItem,
    tagColorMap: Map<String, Int>,
    globalProxyEnabled: Boolean = false,
    onDismiss: () -> Unit,
    onResumeContinue: () -> Unit = {},
    onReplayFromStart: () -> Unit = {},
    onForceRecapture: () -> Unit = {},
    onToggleCompleted: () -> Unit,
    onResetProgress: () -> Unit,
    onSaveTags: (List<String>) -> Unit,
    onSetTagColor: (tag: String, colorIndex: Int) -> Unit,
    onSaveNote: (String) -> Unit = {},
    onCopyStreamUrl: () -> Unit,
    onReloadPoster: () -> Unit = {},
    onOpenPage: (String) -> Unit,
    onOpenInWorkbench: () -> Unit = {},
) {
    var customTag by remember { mutableStateOf("") }
    var colorTargetTag by remember(item.key) { mutableStateOf(item.tags.firstOrNull() ?: "") }
    val initialNote = remember(item.key, item.rawJson) {
        val single = item.rawJson.optString("note", "").trim()
        if (single.isNotEmpty()) {
            single
        } else {
            val arr = item.rawJson.optJSONArray("notes")
            if (arr != null && arr.length() > 0) {
                (0 until arr.length())
                    .mapNotNull { i -> arr.optString(i, "").trim().takeIf { it.isNotEmpty() } }
                    .joinToString("\n")
            } else {
                ""
            }
        }
    }
    var noteDraft by remember(item.key, initialNote) { mutableStateOf(initialNote) }

    val lineName = item.rawJson.optString("lineName", "").trim()
    val serverLabel = item.rawJson.optString("serverLabel", "").trim()
    val lineSummary = buildList {
        if (item.episodeLabel.isNotBlank()) add(item.episodeLabel)
        if (lineName.isNotBlank()) add(lineName)
        if (serverLabel.isNotBlank() && serverLabel != lineName) add(serverLabel)
    }.joinToString(" · ")

    val streamFormat = when {
        item.isHls || NativeStore.isHlsStreamUrl(item.streamUrl) -> "HLS"
        item.streamUrl.contains(".mpd", ignoreCase = true) -> "DASH"
        Regex("\\.(?:mp4|m4v|mov)(?:[?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(item.streamUrl) -> "MP4"
        Regex("\\.webm(?:[?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(item.streamUrl) -> "WEBM"
        item.streamUrl.isNotBlank() -> {
            val rawType = item.rawJson.optString("streamType", "").trim()
            if (rawType.isEmpty() || rawType.equals("unknown", true)) "直链" else rawType.uppercase(Locale.US)
        }
        else -> ""
    }
    val requiresChallenge = item.rawJson.optBoolean("requiresChallenge", false)
    val specSummary = buildList {
        if (item.resolutionLabel.isNotBlank()) add(item.resolutionLabel)
        else if (item.videoWidth > 0 && item.videoHeight > 0) add("${item.videoWidth}×${item.videoHeight}")
        if (streamFormat.isNotBlank()) add(streamFormat)
        add(if (item.useProxy || globalProxyEnabled) "代理通道" else "直连通道")
        if (requiresChallenge) add("需人机验证")
    }.joinToString(" · ")

    val lastSourceRaw = item.rawJson.optString("lastSource", "").trim()
    val captureMethodRaw = item.rawJson.optString("captureMethod", "").trim()
    val sourceText = when (lastSourceRaw.lowercase(Locale.US)) {
        "in_app_browser" -> "内置浏览器嗅探"
        "vod_search" -> "片源搜索直解"
        "quick_probe" -> "快探提取工坊"
        "native_player" -> "原生播放器续播"
        "deep_workbench" -> "深度调试工坊"
        else -> lastSourceRaw
    }
    val methodText = when (captureMethodRaw.lowercase(Locale.US)) {
        "browser_sniff" -> "实时网络抓流"
        "cms_api" -> "CMS JSON API"
        "html_regex" -> "HTML/IFRAME 正则"
        "direct_url" -> "用户输入直链"
        else -> captureMethodRaw
    }
    val captureSummary = buildList {
        if (sourceText.isNotBlank()) add(sourceText)
        if (methodText.isNotBlank() && methodText != sourceText) add(methodText)
    }.joinToString(" · ")

    val liveLinkAnalysis = remember(item.streamUrl, item.referer, item.rawJson) {
        if (item.streamUrl.isNotBlank()) {
            NativeVideoSpecsAndProfileEngine.analyzeStreamLink(
                streamUrl = item.streamUrl,
                referer = item.referer,
                cookie = item.rawJson.optString("cookie", ""),
            )
        } else {
            null
        }
    }
    val storedType = item.rawJson.optString("streamLinkType", "").trim()
    val storedReason = item.rawJson.optString("streamLinkReason", "").trim()
    val storedExpiresMs = item.rawJson.optLong("streamExpiresAt", 0L).takeIf { it > 0L }
    val effectiveExpiryMs = storedExpiresMs ?: liveLinkAnalysis?.expiresAtMs
    val expiryPair = NativeVideoSpecsAndProfileEngine.formatExpiryStatus(effectiveExpiryMs)
    val effectiveType = storedType.ifBlank { liveLinkAnalysis?.type.orEmpty() }
    val linkBadgeText = when {
        effectiveType == "signed_expiring" && expiryPair?.first == true -> "签名已过期"
        effectiveType == "signed_expiring" -> "时效签名"
        effectiveType == "header_or_cookie" -> "防盗链头签"
        effectiveType == "static_direct" -> "静态直链"
        else -> liveLinkAnalysis?.label.orEmpty()
    }
    val linkBadgeColors = when {
        effectiveType == "static_direct" -> StreamForgeLightColors.Emerald50 to StreamForgeLightColors.Emerald700
        effectiveType == "header_or_cookie" -> StreamForgeLightColors.Blue50 to StreamForgeLightColors.Blue700
        effectiveType == "signed_expiring" && expiryPair?.first == true -> StreamForgeLightColors.Rose50 to StreamForgeLightColors.Rose700
        effectiveType == "signed_expiring" -> StreamForgeLightColors.Amber50 to StreamForgeLightColors.Amber700
        else -> StreamForgeLightColors.Slate100 to StreamForgeLightColors.Slate700
    }
    val cdnHost = item.rawJson.optString("streamHost", "").ifBlank { liveLinkAnalysis?.streamHost.orEmpty() }
    val linkDetailParts = buildList {
        val reason = storedReason.ifBlank { liveLinkAnalysis?.reason.orEmpty() }
        if (reason.isNotBlank()) add(reason)
        if (expiryPair != null) add(expiryPair.second)
        else {
            val ttlText = NativeVideoSpecsAndProfileEngine.formatTtlDuration(liveLinkAnalysis?.ttlSeconds)
            if (ttlText.isNotBlank()) add("预计${ttlText}有效")
        }
    }.joinToString(" · ")

    val replayStrategyLabel = liveLinkAnalysis?.strategyLabel?.ifBlank {
        when (effectiveType) {
            "static_direct" -> "直接续播（免重抓）"
            "header_or_cookie" -> "附带 Referer / Cookie 续播"
            "signed_expiring" -> if (expiryPair?.first == true) "直链已过期，建议强制重抓" else "到期后静默重抓或进浏览器重抓"
            else -> ""
        }
    }.orEmpty()

    val hasDur = item.durationSeconds > 0.0
    val pct = if (hasDur) {
        ((if (item.progressRatio > 0.0) item.progressRatio else item.currentTimeSeconds / item.durationSeconds) * 100.0)
            .toInt()
            .coerceIn(0, 100)
    } else 0
    val firstWatched = item.rawJson.optString("firstWatchedAt", "").trim()
    val origPageUrl = item.detailUrl.ifBlank { item.pageUrl }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subLine = buildList {
                    if (item.siteName.isNotBlank()) add(item.siteName)
                    if (item.episodeLabel.isNotBlank()) add(item.episodeLabel)
                    if (hasDur) add("$pct% · ${NativeStore.formatDuration(item.currentTimeSeconds)}/${NativeStore.formatDuration(item.durationSeconds)}")
                }.joinToString(" · ")
                if (subLine.isNotEmpty()) {
                    Text(
                        text = subLine,
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Slate500,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = onResumeContinue,
                        modifier = Modifier.weight(1.25f),
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = StreamForgeIcons.Play,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = when {
                                item.completed -> "从头重播"
                                item.currentTimeSeconds > 2.0 -> "续播 ${NativeStore.formatDuration(item.currentTimeSeconds)}"
                                else -> "立即播放"
                            },
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (item.streamUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = onReplayFromStart,
                            modifier = Modifier.weight(0.9f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "从头(0s)",
                                fontSize = 11.sp,
                                color = StreamForgeLightColors.Slate700,
                                maxLines = 1,
                            )
                        }
                    }
                }

                if (origPageUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = onForceRecapture,
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(
                            1.dp,
                            if (requiresChallenge || expiryPair?.first == true) StreamForgeLightColors.Amber500 else StreamForgeLightColors.Blue200,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = StreamForgeIcons.RefreshCw,
                            contentDescription = null,
                            tint = if (requiresChallenge || expiryPair?.first == true) StreamForgeLightColors.Amber700 else StreamForgeLightColors.Blue600,
                            modifier = Modifier.size(13.5.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (requiresChallenge) "过人机验证并强制重抓直链" else "强制重抓直链并续播",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (requiresChallenge || expiryPair?.first == true) StreamForgeLightColors.Amber700 else StreamForgeLightColors.Blue700,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onToggleCompleted,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = if (item.completed) "标为观看中" else "标为已看完",
                            fontSize = 11.5.sp,
                            color = StreamForgeLightColors.Emerald700,
                        )
                    }
                    OutlinedButton(
                        onClick = onResetProgress,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Text("重置进度", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    }
                    OutlinedButton(
                        onClick = onReloadPoster,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Text("刷新封面", fontSize = 11.5.sp, color = StreamForgeLightColors.Blue700)
                    }
                }

                // Structured metadata panel matching Web VideoDetailDrawer
                Surface(
                    color = StreamForgeLightColors.Slate50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (lineSummary.isNotBlank()) {
                            HistoryMetaRow(label = "剧集 / 线路", value = lineSummary)
                        }
                        HistoryMetaRow(label = "画质与传输", value = specSummary)
                        if (captureSummary.isNotBlank()) {
                            HistoryMetaRow(label = "解析方式", value = captureSummary)
                        }
                        if (linkBadgeText.isNotBlank()) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("直链类型", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate500)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Surface(
                                            color = linkBadgeColors.first,
                                            shape = RoundedCornerShape(4.dp),
                                        ) {
                                            Text(
                                                text = linkBadgeText,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = linkBadgeColors.second,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                            )
                                        }
                                        if (cdnHost.isNotBlank()) {
                                            Surface(
                                                color = StreamForgeLightColors.White,
                                                border = BorderStroke(0.5.dp, StreamForgeLightColors.Slate200),
                                                shape = RoundedCornerShape(4.dp),
                                            ) {
                                                Text(
                                                    text = cdnHost,
                                                    fontSize = 9.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = StreamForgeLightColors.Slate600,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                if (linkDetailParts.isNotBlank()) {
                                    Text(
                                        text = linkDetailParts,
                                        fontSize = 10.5.sp,
                                        color = StreamForgeLightColors.Slate600,
                                        lineHeight = 14.sp,
                                    )
                                }
                            }
                        }
                        if (replayStrategyLabel.isNotBlank()) {
                            HistoryMetaRow(label = "重播策略", value = replayStrategyLabel)
                        }
                        val recordText = buildList {
                            add("已看 ${maxOf(1, item.watchCount)} 次")
                            if (item.updatedAtMs > 0L) add("最近 ${NativeStore.formatRelativeTime(item.updatedAtMs)}")
                            else if (item.lastWatchedAt.isNotBlank()) add("最近 ${item.lastWatchedAt.take(16).replace('T', ' ')}")
                            if (firstWatched.isNotBlank() && firstWatched != item.lastWatchedAt) {
                                add("首次 ${firstWatched.take(10)}")
                            }
                        }.joinToString(" · ")
                        HistoryMetaRow(label = "观看记录", value = recordText)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = "简介与备注",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = StreamForgeLightColors.Slate700,
                    )
                    OutlinedTextField(
                        value = noteDraft,
                        onValueChange = { noteDraft = it.take(500) },
                        placeholder = { Text("输入剧集备注、路线标记或观看心得...", fontSize = 11.sp) },
                        minLines = 2,
                        maxLines = 4,
                        textStyle = TextStyle(fontSize = 11.5.sp, color = StreamForgeLightColors.Slate900),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                    )
                    val noteChanged = noteDraft.trim() != initialNote
                    if (noteChanged || noteDraft.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (initialNote.isNotEmpty() && noteDraft.isNotBlank()) {
                                TextButton(
                                    onClick = {
                                        noteDraft = ""
                                        onSaveNote("")
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text("清空备注", fontSize = 11.sp, color = StreamForgeLightColors.Rose600)
                                }
                            }
                            Button(
                                enabled = noteChanged,
                                onClick = { onSaveNote(noteDraft) },
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                shape = RoundedCornerShape(7.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text("保存备注", fontSize = 11.sp)
                            }
                        }
                    }
                }

                Text(
                    text = "标签（点击预设快速切换）",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = StreamForgeLightColors.Slate700,
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    NativeStore.PRESET_TAGS.forEach { preset ->
                        val active = item.tags.any { it.equals(preset, ignoreCase = true) }
                        val palette = remember(preset, tagColorMap) {
                            NativeStore.resolveTagColorPalette(preset, tagColorMap)
                        }
                        Surface(
                            color = if (active) palette.pillActiveBg else palette.pillBg,
                            border = BorderStroke(
                                1.dp,
                                if (active) palette.pillActiveBg else palette.pillBorder,
                            ),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.clickable {
                                val next = if (active) {
                                    item.tags.filterNot { it.equals(preset, ignoreCase = true) }
                                } else {
                                    item.tags + preset
                                }
                                onSaveTags(next)
                            },
                        ) {
                            Text(
                                text = preset,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (active) palette.pillActiveFg else palette.pillFg,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                val customExisting = item.tags.filterNot { t ->
                    NativeStore.PRESET_TAGS.any { it.equals(t, ignoreCase = true) }
                }
                if (customExisting.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        customExisting.forEach { tag ->
                            val palette = remember(tag, tagColorMap) {
                                NativeStore.resolveTagColorPalette(tag, tagColorMap)
                            }
                            Surface(
                                color = palette.pillBg,
                                border = BorderStroke(1.dp, palette.pillBorder),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable {
                                    onSaveTags(item.tags.filterNot { it.equals(tag, ignoreCase = true) })
                                },
                            ) {
                                Text(
                                    text = "$tag ×",
                                    fontSize = 11.sp,
                                    color = palette.pillFg,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }

                if (item.tags.isNotEmpty()) {
                    val activeTarget = item.tags.firstOrNull { it.equals(colorTargetTag, ignoreCase = true) }
                        ?: item.tags.first()
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = "标签配色（$activeTarget）",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Slate600,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            item.tags.forEach { t ->
                                val isTarget = t.equals(activeTarget, ignoreCase = true)
                                val p = remember(t, tagColorMap) {
                                    NativeStore.resolveTagColorPalette(t, tagColorMap)
                                }
                                Surface(
                                    color = if (isTarget) p.pillActiveBg else p.pillBg,
                                    border = BorderStroke(1.dp, if (isTarget) p.pillActiveBg else p.pillBorder),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.clickable { colorTargetTag = t },
                                ) {
                                    Text(
                                        text = t,
                                        fontSize = 10.sp,
                                        color = if (isTarget) p.pillActiveFg else p.pillFg,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val activePalette = remember(activeTarget, tagColorMap) {
                                NativeStore.resolveTagColorPalette(activeTarget, tagColorMap)
                            }
                            NativeStore.TAG_PALETTE.forEachIndexed { idx, token ->
                                val isSelected = token.id == activePalette.id
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(token.dot)
                                        .border(
                                            width = if (isSelected) 2.dp else 0.5.dp,
                                            color = if (isSelected) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate200,
                                            shape = CircleShape,
                                        )
                                        .clickable { onSetTagColor(activeTarget, idx) }
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactTextField(
                        value = customTag,
                        onValueChange = { customTag = it.take(16) },
                        placeholder = "新增自定义标签...",
                        leadingIcon = StreamForgeIcons.Plus,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val clean = NativeStore.normalizeTagName(customTag)
                            if (clean.isNotEmpty()) {
                                onSaveTags(item.tags + clean)
                                customTag = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(38.dp),
                    ) {
                        Text("添加", fontSize = 11.5.sp)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (item.streamUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = onCopyStreamUrl,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("复制流地址", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                        }
                    }
                    if (origPageUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = { onOpenPage(origPageUrl) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("打开原页", fontSize = 11.5.sp, color = StreamForgeLightColors.Blue700)
                        }
                    }
                }
                OutlinedButton(
                    onClick = onOpenInWorkbench,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, StreamForgeLightColors.Violet300),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(
                        imageVector = StreamForgeIcons.Wrench,
                        contentDescription = null,
                        tint = StreamForgeLightColors.Violet700,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("跳转提取工坊深度调试对应站点", fontSize = 11.5.sp, color = StreamForgeLightColors.Violet700)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("完成", fontSize = 12.sp, color = StreamForgeLightColors.Blue600)
            }
        },
    )
}

@Composable
private fun HistoryMetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            color = StreamForgeLightColors.Slate500,
            modifier = Modifier.width(66.dp),
        )
        Text(
            text = value,
            fontSize = 11.sp,
            color = StreamForgeLightColors.Slate800,
            lineHeight = 15.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun SiteCheckBadgesPillRow(
    searchVerified: Boolean,
    playbackVerified: Boolean,
    playbackTrailerOnly: Boolean = false,
    globalProxyEnabled: Boolean = false,
    useProxy: Boolean = false,
    onToggleProxy: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Check 1: Search Directory Verified (Sky Blue / Slate)
        Surface(
            color = if (searchVerified) Color(0xFFE0F2FE) else StreamForgeLightColors.Slate100,
            border = BorderStroke(
                1.dp,
                if (searchVerified) Color(0xFF7DD3FC) else StreamForgeLightColors.Slate200,
            ),
            shape = RoundedCornerShape(6.dp),
        ) {
            Text(
                text = if (searchVerified) "目录✓" else "待目录",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (searchVerified) Color(0xFF0369A1) else StreamForgeLightColors.Slate500,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                maxLines = 1,
            )
        }

        // Check 2: Playable Video Decrypted (Emerald / Amber Trailer Only / Slate)
        Surface(
            color = when {
                playbackVerified -> StreamForgeLightColors.Emerald50
                playbackTrailerOnly -> StreamForgeLightColors.Amber50
                else -> StreamForgeLightColors.Slate100
            },
            border = BorderStroke(
                1.dp,
                when {
                    playbackVerified -> StreamForgeLightColors.Emerald200
                    playbackTrailerOnly -> StreamForgeLightColors.Amber200
                    else -> StreamForgeLightColors.Slate200
                },
            ),
            shape = RoundedCornerShape(6.dp),
        ) {
            Text(
                text = when {
                    playbackVerified -> "播放✓"
                    playbackTrailerOnly -> "仅样片"
                    else -> "待解密"
                },
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    playbackVerified -> StreamForgeLightColors.Emerald700
                    playbackTrailerOnly -> StreamForgeLightColors.Amber700
                    else -> StreamForgeLightColors.Slate500
                },
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                maxLines = 1,
            )
        }

        // Check 3: Dual Verified Dark Badge
        if (searchVerified && playbackVerified) {
            Surface(
                color = StreamForgeLightColors.Slate900,
                shape = RoundedCornerShape(6.dp),
            ) {
                Text(
                    text = "双✓全通",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.White,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    maxLines = 1,
                )
            }
        }

        // Check 4: Global SOCKS5 Proxy Route Toggle Pill
        if (globalProxyEnabled) {
            Surface(
                color = if (useProxy) StreamForgeLightColors.Violet50 else StreamForgeLightColors.Slate100,
                border = BorderStroke(
                    1.dp,
                    if (useProxy) StreamForgeLightColors.Violet300 else StreamForgeLightColors.Slate300,
                ),
                shape = RoundedCornerShape(6.dp),
                modifier = if (onToggleProxy != null) Modifier.clickable { onToggleProxy() } else Modifier,
            ) {
                Text(
                    text = if (useProxy) "代理" else "直连",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (useProxy) StreamForgeLightColors.Violet700 else StreamForgeLightColors.Slate600,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun NativeProxySettingsDialog(
    initial: NativeProxyConfig,
    activeWorkspace: NativeWorkspaceItem? = null,
    onBatchSetWorkspaceProxy: (workspaceId: String, useProxy: Boolean) -> Unit = { _, _ -> },
    onDismiss: () -> Unit,
    onSave: (NativeProxyConfig) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(initial.enabled) }
    var host by remember { mutableStateOf(initial.host) }
    var portStr by remember { mutableStateOf(initial.port.toString()) }
    var username by remember { mutableStateOf(initial.username) }
    var password by remember { mutableStateOf(initial.password) }
    var testing by remember { mutableStateOf(false) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    var testOk by remember { mutableStateOf(false) }

    val wsProxyCount = remember(activeWorkspace) { activeWorkspace?.sites?.count { it.useProxy } ?: 0 }
    val wsTotalCount = activeWorkspace?.sites?.size ?: 0
    val wsDirectCount = (wsTotalCount - wsProxyCount).coerceAtLeast(0)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "SOCKS5 代理与分流策略",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("代理主机", fontSize = 11.5.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = portStr,
                    onValueChange = { portStr = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("端口", fontSize = 11.5.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(10808, 7890, 1080, 2080).forEach { preset ->
                        Surface(
                            color = if (portStr == preset.toString()) StreamForgeLightColors.Violet50 else StreamForgeLightColors.Slate100,
                            border = BorderStroke(
                                1.dp,
                                if (portStr == preset.toString()) StreamForgeLightColors.Violet300 else StreamForgeLightColors.Slate200,
                            ),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { portStr = preset.toString() },
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(vertical = 5.dp),
                            ) {
                                Text(
                                    text = preset.toString(),
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (portStr == preset.toString()) StreamForgeLightColors.Violet800 else StreamForgeLightColors.Slate700,
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("用户名（可选）", fontSize = 11.5.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码（可选）", fontSize = 11.5.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (activeWorkspace != null && wsTotalCount > 0) {
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(9.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "按站分流（${activeWorkspace.label}）：走代理 $wsProxyCount 站 / 直连 $wsDirectCount 站",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Slate700,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { onBatchSetWorkspaceProxy(activeWorkspace.id, true) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(30.dp),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    shape = RoundedCornerShape(6.dp),
                                ) {
                                    Text("全部走代理", fontSize = 10.5.sp, color = StreamForgeLightColors.Violet700)
                                }
                                OutlinedButton(
                                    onClick = { onBatchSetWorkspaceProxy(activeWorkspace.id, false) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(30.dp),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    shape = RoundedCornerShape(6.dp),
                                ) {
                                    Text("全部默认直连", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate700)
                                }
                            }
                        }
                    }
                }
                if (testMessage != null) {
                    Surface(
                        color = if (testOk) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Rose50,
                        border = BorderStroke(
                            1.dp,
                            if (testOk) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Rose200,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = testMessage ?: "",
                            fontSize = 11.sp,
                            color = if (testOk) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose700,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    enabled = !testing,
                    onClick = {
                        testing = true
                        testMessage = "正在实测 SOCKS5 握手与 HTTPS 出口连通性..."
                        val testHost = host.trim().ifBlank { "127.0.0.1" }
                        val testPort = portStr.toIntOrNull()?.coerceIn(1, 65535) ?: 10808
                        val testUser = username.trim()
                        val testPass = password
                        scope.launch {
                            val rep = withContext(Dispatchers.IO) {
                                NativeProxyFullTester.testDraftSocks5AndHttps(testHost, testPort, testUser, testPass, 5500)
                            }
                            testing = false
                            testOk = rep.ok
                            testMessage = rep.message + if (rep.exitIp.isNotBlank()) "\n出口 IP：${rep.exitIp}" else ""
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(if (testing) "全链路测速中..." else "全链路测速", fontSize = 12.sp, color = StreamForgeLightColors.Violet700)
                }
                Button(
                    onClick = {
                        val p = portStr.toIntOrNull()?.coerceIn(1, 65535) ?: 10808
                        onSave(
                            NativeProxyConfig(
                                enabled = enabled,
                                host = host.trim().ifBlank { "127.0.0.1" },
                                port = p,
                                username = username.trim(),
                                password = password,
                            )
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Violet600),
                ) {
                    Text("保存并应用", fontSize = 12.sp)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

private data class CrashItemUi(
    val id: String,
    val timestamp: String,
    val source: String,
    val level: String,
    val errorCode: String,
    val categoryLabel: String,
    val rootLocation: String,
    val rootCause: String,
    val title: String,
    val message: String,
    val stack: String,
    val thread: String,
    val device: String,
    val appVersion: String,
)

@Composable
private fun NativeCrashLogsDialog(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<CrashItemUi>>(emptyList()) }
    var expandedStackId by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var sourceFilter by remember { mutableStateOf("all") }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            CrashLogManager.markRead(context)
            val arr = CrashLogManager.getLogs(context)
            val list = ArrayList<CrashItemUi>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val src = obj.optString("source", "native")
                val ttl = obj.optString("title", "未命名异常")
                val msg = obj.optString("message", "")
                val stk = obj.optString("stack", "")
                val savedCode = obj.optString("errorCode", "")
                val diag = if (savedCode.isBlank()) {
                    CrashLogManager.analyzeCrash(src, ttl, msg, stk)
                } else {
                    null
                }
                list.add(
                    CrashItemUi(
                        id = obj.optString("id", "crash_$i"),
                        timestamp = obj.optString("timestamp", ""),
                        source = src,
                        level = obj.optString("level", "error"),
                        errorCode = savedCode.ifBlank { diag?.errorCode ?: "SF-9000" },
                        categoryLabel = obj.optString("categoryLabel", "").ifBlank { diag?.categoryLabel ?: "运行时异常" },
                        rootLocation = obj.optString("rootLocation", "").ifBlank { diag?.rootLocation ?: "" },
                        rootCause = obj.optString("rootCause", "").ifBlank { diag?.rootCause ?: msg.ifBlank { ttl } },
                        title = ttl,
                        message = msg,
                        stack = stk,
                        thread = obj.optString("thread", ""),
                        device = obj.optString("device", ""),
                        appVersion = obj.optString("appVersion", ""),
                    )
                )
            }
            list
        }
        entries = loaded
    }

    val filteredEntries = remember(entries, sourceFilter) {
        when (sourceFilter) {
            "crash" -> entries.filter { it.source.contains("crash", ignoreCase = true) || it.level.equals("fatal", ignoreCase = true) }
            "player" -> entries.filter { it.source.contains("player", ignoreCase = true) || it.source.contains("pip", ignoreCase = true) }
            "subtitle" -> entries.filter { it.source.contains("subtitle", ignoreCase = true) || it.source.contains("asr", ignoreCase = true) }
            else -> entries
        }
    }

    fun formatCompact(e: CrashItemUi): String = CrashLogManager.formatCompactDigest(
        e.errorCode,
        e.categoryLabel,
        e.rootLocation,
        e.rootCause,
        e.appVersion,
        e.device,
    )

    fun formatFull(e: CrashItemUi): String = buildString {
        append(formatCompact(e)).append("\n")
        append("时间: ${e.timestamp} | 来源: ${e.source}")
        if (e.thread.isNotBlank()) append(" | 线程: ${e.thread}")
        append("\n原始标题: ${e.title}\n")
        if (e.stack.isNotBlank()) append("完整堆栈:\n${e.stack}")
    }.trim()

    val compactAllText = remember(filteredEntries) {
        if (filteredEntries.isEmpty()) "暂无异常崩溃日志。"
        else filteredEntries.joinToString("\n\n") { formatCompact(it) }
    }

    val fullAllText = remember(filteredEntries) {
        if (filteredEntries.isEmpty()) "暂无异常崩溃日志。"
        else filteredEntries.joinToString("\n\n----------------------------------------\n\n") { formatFull(it) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "异常诊断日志 (${filteredEntries.size}/${entries.size})",
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.Slate900,
                )
                Text(
                    text = "已生成精简错误码 (SF-XXXX) 与精准定位行号 · 完整堆栈默认折叠",
                    fontSize = 10.sp,
                    color = StreamForgeLightColors.Slate500,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (entries.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val tabs = listOf(
                            "all" to "全部 (${entries.size})",
                            "crash" to "严重崩溃",
                            "player" to "播放器",
                            "subtitle" to "字幕引擎",
                        )
                        tabs.forEach { (key, label) ->
                            val selected = sourceFilter == key
                            Surface(
                                color = if (selected) StreamForgeLightColors.Blue50 else StreamForgeLightColors.Slate50,
                                border = BorderStroke(1.dp, if (selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.clickable { sourceFilter = key },
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) StreamForgeLightColors.Blue700 else StreamForgeLightColors.Slate600,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
                if (filteredEntries.isEmpty()) {
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (entries.isEmpty()) "暂无崩溃或严重错误记录，运行状态良好。" else "当前筛选条件下无匹配日志。",
                            fontSize = 12.sp,
                            color = StreamForgeLightColors.Slate500,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 340.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(filteredEntries, key = { _, item -> item.id }) { _, item ->
                            val isStackOpen = expandedStackId == item.id
                            val isFatal = item.level.equals("fatal", ignoreCase = true) || item.source.contains("crash", ignoreCase = true)
                            Surface(
                                color = if (isFatal) StreamForgeLightColors.Rose50 else StreamForgeLightColors.Slate50,
                                border = BorderStroke(1.dp, if (isFatal) StreamForgeLightColors.Rose200 else StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(11.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    // Top row: Structured Error Code Pill + Category + Time
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Surface(
                                                color = if (isFatal) StreamForgeLightColors.Rose600 else StreamForgeLightColors.Amber500,
                                                shape = RoundedCornerShape(6.dp),
                                            ) {
                                                Text(
                                                    text = item.errorCode,
                                                    fontSize = 10.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                )
                                            }
                                            Text(
                                                text = item.categoryLabel,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = StreamForgeLightColors.Slate900,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = item.timestamp.take(19).replace('T', ' ').takeLast(14),
                                            fontSize = 9.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = StreamForgeLightColors.Slate500,
                                        )
                                    }

                                    // Exact source location chip (File.kt:line)
                                    if (item.rootLocation.isNotBlank()) {
                                        Surface(
                                            color = StreamForgeLightColors.White,
                                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                            shape = RoundedCornerShape(6.dp),
                                        ) {
                                            Text(
                                                text = "定位: ${item.rootLocation}",
                                                fontSize = 10.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Medium,
                                                color = StreamForgeLightColors.Blue700,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp),
                                            )
                                        }
                                    }

                                    // Concise 2-line root cause summary
                                    Text(
                                        text = item.rootCause.ifBlank { item.title },
                                        fontSize = 11.sp,
                                        lineHeight = 15.5.sp,
                                        color = StreamForgeLightColors.Slate700,
                                        maxLines = if (isStackOpen) 4 else 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )

                                    // Action bar: Copy Compact Code / Toggle Raw Stack / Copy Full
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Surface(
                                                color = StreamForgeLightColors.Blue600,
                                                shape = RoundedCornerShape(7.dp),
                                                modifier = Modifier.clickable {
                                                    copyPlainText(context, "精简错误码", formatCompact(item))
                                                },
                                            ) {
                                                Text(
                                                    text = "复制简码",
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color.White,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                            Surface(
                                                color = StreamForgeLightColors.White,
                                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                                shape = RoundedCornerShape(7.dp),
                                                modifier = Modifier.clickable {
                                                    copyPlainText(context, "完整异常堆栈", formatFull(item))
                                                },
                                            ) {
                                                Text(
                                                    text = "复制完整",
                                                    fontSize = 10.5.sp,
                                                    color = StreamForgeLightColors.Slate700,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                        if (item.stack.isNotBlank()) {
                                            Text(
                                                text = if (isStackOpen) "收起堆栈 ▲" else "查看堆栈 ▼",
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = StreamForgeLightColors.Slate600,
                                                modifier = Modifier
                                                    .clickable { expandedStackId = if (isStackOpen) null else item.id }
                                                    .padding(horizontal = 4.dp, vertical = 3.dp),
                                            )
                                        }
                                    }

                                    // Collapsible raw stack block (hidden by default for clean readability)
                                    if (isStackOpen && item.stack.isNotBlank()) {
                                        Surface(
                                            color = StreamForgeLightColors.Slate900,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(
                                                text = item.stack,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 9.sp,
                                                lineHeight = 12.5.sp,
                                                color = Color(0xFFE2E8F0),
                                                modifier = Modifier.padding(8.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (entries.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            if (!confirmClear) {
                                confirmClear = true
                            } else {
                                scope.launch {
                                    withContext(Dispatchers.IO) { CrashLogManager.clearLogs(context) }
                                    entries = emptyList()
                                    expandedStackId = null
                                    confirmClear = false
                                    Toast.makeText(context, "异常日志已清空", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    ) {
                        Text(
                            text = if (confirmClear) "确认清空" else "清空",
                            fontSize = 11.5.sp,
                            fontWeight = if (confirmClear) FontWeight.Bold else FontWeight.Normal,
                            color = StreamForgeLightColors.Rose600,
                        )
                    }
                    TextButton(
                        onClick = {
                            try {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "StreamForge 精简诊断报告")
                                    putExtra(Intent.EXTRA_TEXT, compactAllText)
                                }
                                context.startActivity(Intent.createChooser(share, "分享诊断简码"))
                            } catch (_: Throwable) {
                                copyPlainText(context, "诊断简码", compactAllText)
                            }
                        }
                    ) {
                        Text("分享简码", fontSize = 11.5.sp, color = StreamForgeLightColors.Emerald700)
                    }
                    TextButton(
                        onClick = { copyPlainText(context, "完整异常报告", fullAllText) },
                    ) {
                        Text("全量", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate600)
                    }
                }
                Button(
                    onClick = { copyPlainText(context, "精简诊断报告", compactAllText) },
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("复制简码", fontSize = 11.5.sp)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

@Composable
private fun NativeVersionBadgesRow(
    currentVersion: String,
    latestTag: String,
    hasUpdate: Boolean,
    isError: Boolean = false,
) {
    val curLabel = currentVersion.trim().ifBlank { "未知" }.let { if (it.startsWith("v", true)) it else "v$it" }
    val newLabel = latestTag.trim().ifBlank { "" }.let {
        if (it.isEmpty()) "" else if (it.startsWith("v", true)) it else "v$it"
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            color = StreamForgeLightColors.Slate100,
            border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
            shape = RoundedCornerShape(6.dp),
        ) {
            Text(
                text = "当前 $curLabel",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                color = StreamForgeLightColors.Slate700,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }
        if (newLabel.isNotEmpty() && !isError) {
            Text(
                text = "→",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = StreamForgeLightColors.Slate400,
            )
            Surface(
                color = if (hasUpdate) StreamForgeLightColors.Emerald600 else StreamForgeLightColors.Blue600,
                shape = RoundedCornerShape(6.dp),
            ) {
                Text(
                    text = if (hasUpdate) "新版 $newLabel" else "最新 $newLabel",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = StreamForgeLightColors.PureWhite,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun NativeReleaseCheckDialog(
    result: NativeReleaseCheckResult,
    useProxy: Boolean = false,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isDownloading by remember { mutableStateOf(false) }
    var downloadedBytes by remember { mutableStateOf(0L) }
    var totalBytes by remember { mutableStateOf(-1L) }
    var downloadedApkFile by remember { mutableStateOf<File?>(null) }
    var alreadyCached by remember { mutableStateOf(false) }
    var downloadStatus by remember { mutableStateOf<String?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(result.ok, result.hasUpdate, result.latestTag, result.expectedSha256) {
        if (result.ok && result.hasUpdate && result.latestTag.isNotBlank()) {
            val cached = withContext(Dispatchers.IO) {
                NativeStore.findValidCachedApkForRelease(
                    context = context,
                    versionTag = result.latestTag,
                    expectedSha256 = result.expectedSha256,
                    expectedCertSha256 = result.certSha256,
                )
            }
            if (cached != null) {
                downloadedApkFile = cached
                alreadyCached = true
                downloadStatus = "已存在完整新版本安装包（${NativeStore.formatBytes(cached.length())}），无需重新下载"
            }
        }
    }

    fun triggerInstall(apkFile: File) {
        val installRes = NativeStore.launchApkInstaller(context, apkFile)
        installRes.onSuccess { status ->
            if (status == "NEED_PERMISSION") {
                downloadStatus = "已跳转系统「允许安装未知应用」权限页，开启后返回点击「立即安装」"
                Toast.makeText(context, "请先授予「安装未知应用」权限", Toast.LENGTH_LONG).show()
            } else {
                downloadStatus = "已唤起系统安装器（${apkFile.name}）"
            }
        }.onFailure { err ->
            downloadError = err.message ?: "唤起安装器失败"
        }
    }

    fun startDownload() {
        val apkUrl = result.apkUrl.trim()
        if (apkUrl.isBlank()) return
        isDownloading = true
        alreadyCached = false
        downloadError = null
        downloadStatus = null
        downloadedBytes = 0L
        totalBytes = -1L
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                NativeStore.downloadApkWithProgress(
                    context = context,
                    downloadUrl = apkUrl,
                    versionTag = result.latestTag,
                    useProxy = useProxy,
                    expectedSha256 = result.expectedSha256,
                    expectedCertSha256 = result.certSha256,
                    onProgress = { dl, tot ->
                        scope.launch {
                            downloadedBytes = dl
                            totalBytes = tot
                        }
                    },
                )
            }
            isDownloading = false
            res.onSuccess { file ->
                downloadedApkFile = file
                alreadyCached = false
                downloadStatus = "下载完成（${NativeStore.formatBytes(file.length())}），正在调起安装器..."
                triggerInstall(file)
            }.onFailure { err ->
                downloadError = err.message ?: "应用内下载失败，可改用「浏览器」下载"
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (!result.ok) "检查更新失败" else if (result.hasUpdate) "发现新版本" else "已是最新版本",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (!result.ok) StreamForgeLightColors.Rose700 else StreamForgeLightColors.Slate900,
                    )
                    if (result.ok && result.hasUpdate) {
                        Surface(
                            color = StreamForgeLightColors.Amber50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Amber200),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = "待更新",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Amber700,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                if (result.ok) {
                    NativeVersionBadgesRow(
                        currentVersion = result.currentVersion,
                        latestTag = result.latestTag,
                        hasUpdate = result.hasUpdate,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!result.ok || !result.hasUpdate || result.buildCode <= 0) {
                    Text(
                        text = result.message,
                        fontSize = 11.5.sp,
                        color = if (result.ok) StreamForgeLightColors.Slate600 else StreamForgeLightColors.Rose600,
                    )
                }
                if (isDownloading || downloadedApkFile != null || !downloadStatus.isNullOrBlank()) {
                    val progressFraction = if (totalBytes > 0L) {
                        (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else if (downloadedApkFile != null) {
                        1f
                    } else {
                        0.15f
                    }
                    val readyOk = downloadedApkFile != null && !isDownloading
                    Surface(
                        color = if (readyOk) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Blue50,
                        border = BorderStroke(1.dp, if (readyOk) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Blue200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val pctText = if (totalBytes > 0L) {
                                "${(progressFraction * 100f).toInt()}% · ${NativeStore.formatBytes(downloadedBytes)} / ${NativeStore.formatBytes(totalBytes)}"
                            } else if (downloadedBytes > 0L) {
                                "已下载 ${NativeStore.formatBytes(downloadedBytes)}"
                            } else {
                                "正在连接下载..."
                            }
                            Text(
                                text = downloadStatus ?: pctText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (readyOk) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Blue700,
                            )
                            if (alreadyCached && readyOk) {
                                Text(
                                    text = "文件已通过完整性校验，点击下方绿色按钮即可直接安装。",
                                    fontSize = 10.sp,
                                    color = StreamForgeLightColors.Emerald700,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(StreamForgeLightColors.Slate200),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(fraction = progressFraction.coerceIn(0.03f, 1f))
                                        .fillMaxHeight()
                                        .background(
                                            if (readyOk) StreamForgeLightColors.Emerald600 else StreamForgeLightColors.Blue600
                                        ),
                                )
                            }
                        }
                    }
                }
                if (!downloadError.isNullOrBlank()) {
                    Surface(
                        color = StreamForgeLightColors.Rose50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Rose200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = downloadError ?: "",
                            fontSize = 11.sp,
                            color = StreamForgeLightColors.Rose700,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
                if (result.buildCode > 0 || result.expectedSha256.isNotBlank()) {
                    val verifyMeta = buildList {
                        if (result.buildCode > 0) add("build ${result.buildCode}")
                        if (result.expectedSha256.isNotBlank()) add("SHA-256 ${result.expectedSha256.take(10)}…")
                        if (result.certSha256.isNotBlank()) add("签名 ${result.certSha256.take(10)}…")
                    }.joinToString(" · ")
                    Text(
                        text = verifyMeta,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = StreamForgeLightColors.Emerald700,
                    )
                }
                if (result.body.isNotBlank()) {
                    val cleanNoteLines = remember(result.body) {
                        NativeStore.extractCleanReleaseNoteLines(result.body)
                    }
                    val displayNotes = if (cleanNoteLines.isNotEmpty()) {
                        cleanNoteLines.joinToString("\n")
                    } else {
                        result.body.take(1000)
                    }
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = displayNotes,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = StreamForgeLightColors.Slate700,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            val apkUrl = result.apkUrl.trim()
            val fallbackUrl = apkUrl.ifBlank { result.htmlUrl }
            val readyFile = downloadedApkFile
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (readyFile != null && readyFile.exists()) {
                    Button(
                        enabled = !isDownloading,
                        onClick = { triggerInstall(readyFile) },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().height(38.dp),
                    ) {
                        Text(
                            text = if (alreadyCached) "立即安装（已下载）" else "立即安装",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else if (result.ok && apkUrl.isNotBlank() && result.hasUpdate) {
                    Button(
                        enabled = !isDownloading,
                        onClick = { startDownload() },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().height(38.dp),
                    ) {
                        Text(
                            text = if (isDownloading) {
                                val pct = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                                "下载中 $pct%..."
                            } else "下载并安装新版本",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        enabled = !isDownloading,
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text("关闭", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate600)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (readyFile != null && readyFile.exists() && apkUrl.isNotBlank() && !isDownloading) {
                            TextButton(
                                onClick = {
                                    readyFile.delete()
                                    downloadedApkFile = null
                                    alreadyCached = false
                                    downloadStatus = null
                                    startDownload()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Text("删除重下", fontSize = 11.sp, color = StreamForgeLightColors.Rose600)
                            }
                        }
                        if (result.ok && fallbackUrl.isNotBlank() && !isDownloading) {
                            OutlinedButton(
                                onClick = { onOpenUrl(fallbackUrl) },
                                shape = RoundedCornerShape(7.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text(
                                    text = if (apkUrl.isNotBlank()) "浏览器" else "发布页",
                                    fontSize = 11.sp,
                                    color = StreamForgeLightColors.Slate700,
                                )
                            }
                        }
                    }
                }
            }
        },
        dismissButton = null,
    )
}

@Composable
internal fun CompactTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector,
    modifier: Modifier = Modifier,
    onSearch: (() -> Unit)? = null,
) {
    Surface(
        color = StreamForgeLightColors.White,
        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
        shape = RoundedCornerShape(9.dp),
        modifier = modifier.height(38.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = StreamForgeLightColors.Slate400,
                modifier = Modifier.size(14.dp),
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 12.sp,
                        color = StreamForgeLightColors.Slate400,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 12.sp,
                        color = StreamForgeLightColors.Slate900,
                    ),
                    keyboardOptions = if (onSearch != null) {
                        KeyboardOptions(imeAction = ImeAction.Search)
                    } else {
                        KeyboardOptions.Default
                    },
                    keyboardActions = if (onSearch != null) {
                        KeyboardActions(onSearch = { onSearch() })
                    } else {
                        KeyboardActions.Default
                    },
                    cursorBrush = SolidColor(StreamForgeLightColors.Blue600),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (value.isNotEmpty()) {
                Icon(
                    imageVector = StreamForgeIcons.Close,
                    contentDescription = "清空",
                    tint = StreamForgeLightColors.Slate400,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable { onValueChange("") },
                )
            }
        }
    }
}

@Composable
internal fun FilterChipPill(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        color = if (active) StreamForgeLightColors.Slate900 else StreamForgeLightColors.White,
        border = BorderStroke(
            1.dp,
            if (active) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate200,
        ),
        shape = RoundedCornerShape(7.dp),
        modifier = Modifier.clickable { onClick() },
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (active) StreamForgeLightColors.White else StreamForgeLightColors.Slate600,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun SegmentButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = if (selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.White,
        border = BorderStroke(
            1.dp,
            if (selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
        ),
        shape = RoundedCornerShape(9.dp),
        modifier = modifier
            .height(36.dp)
            .clickable { onClick() },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (selected) StreamForgeLightColors.PureWhite else StreamForgeLightColors.Slate700,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun SmallTag(
    text: String,
    bg: Color,
    fg: Color,
    border: Color,
) {
    Surface(
        color = bg,
        border = BorderStroke(0.5.dp, border),
        shape = RoundedCornerShape(5.dp),
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun EmptyCard(title: String, desc: String) {
    Surface(
        color = StreamForgeLightColors.White,
        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = StreamForgeLightColors.Slate800,
            )
            Text(
                text = desc,
                fontSize = 11.5.sp,
                color = StreamForgeLightColors.Slate500,
            )
        }
    }
}

internal fun copyPlainText(context: Context, label: String, body: String) {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, body))
        Toast.makeText(context, "已复制 $label", Toast.LENGTH_SHORT).show()
    } catch (_: Throwable) {
        Toast.makeText(context, "复制失败（内容过长或受限）", Toast.LENGTH_SHORT).show()
    }
}

private fun sharePlainText(context: Context, title: String, body: String) {
    if (body.length > 250_000) {
        copyPlainText(context, "$title（内容过大已改为复制）", body)
        return
    }
    try {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        context.startActivity(Intent.createChooser(intent, title))
    } catch (_: Throwable) {
        Toast.makeText(context, "分享失败，请改用复制", Toast.LENGTH_SHORT).show()
    }
}

private fun openExternalUrl(context: Context, rawUrl: String) {
    val trimmed = rawUrl.trim()
    val low = trimmed.lowercase(Locale.US)
    if (!low.startsWith("http://") && !low.startsWith("https://")) {
        Toast.makeText(context, "链接格式无效", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed))
        context.startActivity(intent)
    } catch (_: Throwable) {
        Toast.makeText(context, "未找到可打开此链接的应用", Toast.LENGTH_SHORT).show()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NativeVodSearchDialog(
    site: NativeSiteItem?,
    sites: List<NativeSiteItem>,
    globalProxyEnabled: Boolean,
    favoriteKeySet: Set<String> = emptySet(),
    browserReturnTick: Int = 0,
    preservedState: NativeVodSearchSessionState? = null,
    onStateChanged: (NativeVodSearchSessionState) -> Unit = {},
    onPersistDiscoveredCatalogs: (String, List<NativeVodCategory>, List<String>, String) -> Unit = { _, _, _, _ -> },
    onOpenPosterCodecSettings: () -> Unit = {},
    onToggleFavorite: (NativeVodSearchItem, List<NativeVodEpisode>, Boolean) -> Unit = { _, _, _ -> },
    onDismiss: () -> Unit,
    onOpenBrowser: (String) -> Unit,
    onVerifyAndRetry: ((String, () -> Unit) -> Unit)? = null,
    onDiscoveredEndpoints: (Map<String, String>) -> Unit,
    onOpenDetail: (NativeVodSearchItem, Boolean) -> Unit = { _, _ -> },
    onPlayEpisode: (NativeVodSearchItem, NativeVodEpisode, List<NativeVodEpisode>, Int) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isAggregate = site == null
    val sessionKey = site?.id ?: "__aggregate__"
    val proxyByBaseUrl = remember(sites) {
        sites.associate { it.baseUrl to it.useProxy }
    }
    val initialSiteCatalogsPair = remember(site?.id, site?.searchUrlTemplate, site?.rawJson) {
        if (site != null) NativeStore.readSiteSwitchableCatalogsAndSearchDirs(site)
        else emptyList<NativeVodCategory>() to emptyList()
    }

    fun mergeCategories(existing: List<NativeVodCategory>, incoming: List<NativeVodCategory>): List<NativeVodCategory> {
        if (incoming.isEmpty()) return existing
        val out = ArrayList<NativeVodCategory>(existing.size + incoming.size)
        val seen = HashSet<String>()
        for (c in (existing + incoming)) {
            val key = if (c.url.isNotBlank()) c.url.trim().lowercase(Locale.US) else "${c.kind}:${c.id.ifBlank { c.name.lowercase(Locale.US) }}"
            if (seen.add(key)) out.add(c)
        }
        return out.take(32)
    }

    fun mergeSearchDirs(existing: List<String>, incoming: List<String>): List<String> {
        if (incoming.isEmpty()) return existing
        val out = ArrayList<String>(existing.size + incoming.size)
        val seen = HashSet<String>()
        for (raw in (existing + incoming)) {
            val clean = raw.trim()
            if (clean.isEmpty() || clean.contains("{slug}")) continue
            val key = clean.lowercase(Locale.US)
            if (seen.add(key)) out.add(clean)
        }
        return out.take(12)
    }

    fun formatSearchDirChipLabel(rawTpl: String): String {
        val noOrigin = rawTpl.trim().replace(Regex("^https?://[^/]+", RegexOption.IGNORE_CASE), "")
        val compact = noOrigin.ifBlank { rawTpl.trim() }
            .replace("{query}", "{q}")
            .replace("-------------", "…")
        return if (compact.length > 24) compact.take(23) + "…" else compact
    }

    var keyword by remember(sessionKey) { mutableStateOf(preservedState?.keyword ?: "") }
    var isSearching by remember(sessionKey) { mutableStateOf(false) }
    var isSyncingBg by remember(sessionKey) { mutableStateOf(false) }
    var isSniffingDirs by remember(sessionKey) { mutableStateOf(false) }
    var statusOk by remember(sessionKey) { mutableStateOf(preservedState?.statusOk ?: false) }
    var statusMessage by remember(sessionKey) { mutableStateOf(preservedState?.statusMessage ?: "") }
    var cacheBadgeText by remember(sessionKey) { mutableStateOf(preservedState?.cacheBadgeText ?: "") }
    var resultItems by remember(sessionKey) { mutableStateOf(preservedState?.resultItems ?: emptyList()) }
    var categories by remember(sessionKey) {
        mutableStateOf(mergeCategories(preservedState?.categories ?: emptyList(), initialSiteCatalogsPair.first))
    }
    var searchDirs by remember(sessionKey) {
        mutableStateOf(mergeSearchDirs(preservedState?.searchDirs ?: emptyList(), initialSiteCatalogsPair.second))
    }
    var selectedTypeId by remember(sessionKey) { mutableStateOf(preservedState?.selectedTypeId ?: "") }
    var selectedCatalogUrl by remember(sessionKey) { mutableStateOf(preservedState?.selectedCatalogUrl ?: "") }
    var activeSearchTemplate by remember(sessionKey) {
        mutableStateOf(
            preservedState?.activeSearchTemplate?.takeIf { it.isNotBlank() }
                ?: initialSiteCatalogsPair.second.firstOrNull().orEmpty()
                .ifBlank { site?.searchUrlTemplate.orEmpty() }
        )
    }
    var catalogsExpanded by remember(sessionKey) { mutableStateOf(false) }
    var currentPage by remember(sessionKey) { mutableStateOf(preservedState?.currentPage ?: 1) }
    var pageCount by remember(sessionKey) { mutableStateOf(preservedState?.pageCount ?: 1) }
    var totalCount by remember(sessionKey) { mutableStateOf(preservedState?.totalCount ?: 0) }
    var hasSearched by remember(sessionKey) { mutableStateOf(preservedState?.hasSearched ?: false) }
    var expandedKey by remember(sessionKey) { mutableStateOf(preservedState?.expandedKey) }
    var selectedLineIndex by remember(sessionKey) { mutableStateOf(preservedState?.selectedLineIndex ?: 0) }
    var showAllEpisodesForKey by remember(sessionKey) { mutableStateOf<String?>(null) }
    var directStreamOnly by remember(sessionKey) { mutableStateOf(preservedState?.directStreamOnly ?: false) }
    var searchPageSize by remember { mutableIntStateOf(NativeStore.getSearchPageSize(context)) }
    var layoutMode by remember { mutableStateOf(NativeStore.getVodLayoutMode(context)) }
    var recentKeywords by remember(sessionKey) { mutableStateOf<List<String>>(emptyList()) }
    var suggestBatchIndex by remember(sessionKey) { mutableStateOf(0) }
    var lastObservedBrowserTick by remember(sessionKey) { mutableIntStateOf(browserReturnTick) }
    var cookieStatus by remember(sessionKey) {
        mutableStateOf(
            site?.baseUrl?.takeIf { it.isNotBlank() }?.let { NativeStore.getEphemeralHostSessionStatus(it) }
                ?: NativeStore.NativeSessionCookieStatus(active = false)
        )
    }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = preservedState?.scrollIndex ?: 0,
        initialFirstVisibleItemScrollOffset = preservedState?.scrollOffset ?: 0,
    )

    LaunchedEffect(initialSiteCatalogsPair) {
        if (initialSiteCatalogsPair.first.isNotEmpty()) {
            categories = mergeCategories(categories, initialSiteCatalogsPair.first)
        }
        if (initialSiteCatalogsPair.second.isNotEmpty()) {
            searchDirs = mergeSearchDirs(searchDirs, initialSiteCatalogsPair.second)
            if (activeSearchTemplate.isBlank()) {
                activeSearchTemplate = initialSiteCatalogsPair.second.first()
            }
        }
    }

    LaunchedEffect(
        sessionKey,
        keyword,
        statusOk,
        statusMessage,
        cacheBadgeText,
        resultItems,
        categories,
        searchDirs,
        selectedTypeId,
        selectedCatalogUrl,
        activeSearchTemplate,
        currentPage,
        pageCount,
        totalCount,
        hasSearched,
        expandedKey,
        selectedLineIndex,
        directStreamOnly,
        listState.firstVisibleItemIndex,
    ) {
        onStateChanged(
            NativeVodSearchSessionState(
                keyword = keyword,
                statusOk = statusOk,
                statusMessage = statusMessage,
                cacheBadgeText = cacheBadgeText,
                resultItems = resultItems,
                categories = categories,
                searchDirs = searchDirs,
                selectedTypeId = selectedTypeId,
                selectedCatalogUrl = selectedCatalogUrl,
                activeSearchTemplate = activeSearchTemplate,
                currentPage = currentPage,
                pageCount = pageCount,
                totalCount = totalCount,
                hasSearched = hasSearched,
                expandedKey = expandedKey,
                selectedLineIndex = selectedLineIndex,
                directStreamOnly = directStreamOnly,
                scrollIndex = listState.firstVisibleItemIndex,
                scrollOffset = listState.firstVisibleItemScrollOffset,
            )
        )
    }

    LaunchedEffect(site?.baseUrl, isSearching, isSyncingBg, browserReturnTick) {
        val targetBase = site?.baseUrl?.trim().orEmpty()
        if (targetBase.isEmpty()) {
            cookieStatus = NativeStore.NativeSessionCookieStatus(active = false)
            return@LaunchedEffect
        }
        while (true) {
            cookieStatus = withContext(Dispatchers.IO) {
                NativeStore.getEphemeralHostSessionStatus(targetBase)
            }
            kotlinx.coroutines.delay(30_000L)
        }
    }

    val suggestedPool = remember(site?.id, sites) {
        val list = ArrayList<String>()
        val seen = HashSet<String>()
        val sources = if (site != null) listOf(site) else sites
        for (s in sources) {
            val arr = s.rawJson.optJSONArray("suggestedKeywords") ?: continue
            for (i in 0 until arr.length()) {
                val kw = arr.optString(i, "").trim()
                if (kw.length >= 2 && seen.add(kw.lowercase(Locale.US))) list.add(kw)
            }
        }
        list
    }
    val visibleSuggestedKeywords = remember(suggestedPool, sessionKey, suggestBatchIndex) {
        NativeStore.pickSuggestedKeywords(
            pool = suggestedPool,
            seedKey = sessionKey,
            count = 4,
            batchIndex = suggestBatchIndex,
        )
    }
    val directResultItems = remember(resultItems) {
        resultItems.filter { vod -> vod.playLines.any { it.hasDirectStream } }
    }
    val directCount = directResultItems.size
    val visibleResultItems = if (!directStreamOnly || directCount == 0) resultItems else directResultItems
    val decodeDimForLayout = when (layoutMode) {
        "single_wide" -> 640
        "double_grid" -> 420
        else -> 280
    }
    val gridRows = remember(visibleResultItems, layoutMode) {
        if (layoutMode == "double_grid") visibleResultItems.chunked(2) else emptyList()
    }

    // Streaming lookahead preload as the user scrolls
    LaunchedEffect(listState, visibleResultItems, layoutMode) {
        if (visibleResultItems.isEmpty()) return@LaunchedEffect
        val preloadCount = NativePosterLoader.getCodecPrefs(context).preloadCount
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collectLatest { lastVisibleRow ->
                val startIdx = if (layoutMode == "double_grid") {
                    ((lastVisibleRow + 1) * 2).coerceAtLeast(0)
                } else {
                    (lastVisibleRow + 1).coerceAtLeast(0)
                }
                if (startIdx >= visibleResultItems.size) return@collectLatest
                val endIdx = (startIdx + preloadCount).coerceAtMost(visibleResultItems.size)
                val slice = visibleResultItems.subList(startIdx, endIdx).mapNotNull { vod ->
                    val vodProxy = globalProxyEnabled || (site?.useProxy ?: (proxyByBaseUrl[vod.sourceBaseUrl] == true))
                    vod.posterUrl.takeIf { it.isNotBlank() }?.let {
                        Triple(it, vod.detailUrl.ifBlank { vod.sourceBaseUrl }, vodProxy)
                    }
                }
                if (slice.isNotEmpty()) {
                    NativePosterLoader.prefetch(
                        context = context,
                        items = slice,
                        maxDimPx = decodeDimForLayout,
                    )
                }
                // Stream-prefetch structured metadata (Director, Studio, Label, Cast, Genre, Runtime, Quality)
                val metaStart = (startIdx - 4).coerceAtLeast(0)
                val metaEnd = (startIdx + preloadCount.coerceAtMost(8)).coerceAtMost(visibleResultItems.size)
                if (metaStart < metaEnd) {
                    val metaSlice = visibleResultItems.subList(metaStart, metaEnd).map { vod ->
                        val vodProxy = globalProxyEnabled || (site?.useProxy ?: (proxyByBaseUrl[vod.sourceBaseUrl] == true))
                        vod to vodProxy
                    }
                    NativeMetaPrefetcher.prefetch(
                        context = context,
                        items = metaSlice,
                        onItemEnriched = { enriched ->
                            scope.launch(Dispatchers.Main) {
                                val enrichedKey = NativeCatalogCache.canonicalVideoKey(enriched)
                                resultItems = resultItems.map { cur ->
                                    if (NativeCatalogCache.canonicalVideoKey(cur) == enrichedKey) enriched else cur
                                }
                            }
                        },
                    )
                }
            }
    }

    fun executeQuery(
        rawQ: String,
        targetPage: Int,
        targetTypeId: String,
        recordRecent: Boolean,
        forceRefresh: Boolean,
        targetCatalogUrl: String = selectedCatalogUrl,
        overrideSearchTemplate: String = activeSearchTemplate,
    ) {
        if (isSearching) return
        val q = rawQ.trim()
        val safePage = targetPage.coerceAtLeast(1)
        val cleanCatUrl = if (q.isNotEmpty()) "" else targetCatalogUrl.trim()
        val effectiveTypeId = if (q.isNotEmpty()) "" else targetTypeId
        val cacheScope = site?.baseUrl?.trim().orEmpty().ifBlank { "__aggregate__" }
        val cacheTypeKey = if (cleanCatUrl.isNotEmpty()) "url:$cleanCatUrl" else effectiveTypeId
        val effectiveSearchTpl = overrideSearchTemplate.trim().ifBlank { site?.searchUrlTemplate.orEmpty() }
        keyword = q
        selectedTypeId = effectiveTypeId
        selectedCatalogUrl = cleanCatUrl
        if (effectiveSearchTpl.isNotBlank()) activeSearchTemplate = effectiveSearchTpl
        isSearching = true
        scope.launch {
            try {
                if (recordRecent && q.isNotEmpty()) {
                    val nextRecent = withContext(Dispatchers.IO) {
                        NativeStore.addRecentVodSearch(context, q)
                    }
                    recentKeywords = nextRecent
                }

                // 1) Instant frame-1 load from persistent local catalog cache!
                val cached = if (!forceRefresh) {
                    withContext(Dispatchers.IO) {
                        NativeCatalogCache.loadCachedQuery(
                            context = context,
                            scopeKey = cacheScope,
                            keyword = q,
                            typeId = cacheTypeKey,
                            page = safePage,
                            pageSize = searchPageSize,
                        )
                    }
                } else null

                if (cached != null && cached.items.isNotEmpty()) {
                    hasSearched = true
                    statusOk = true
                    statusMessage = cached.message.ifBlank { "已秒开 ${cached.items.size} 部" }
                    cacheBadgeText = "本地秒开 · ${NativeStore.formatRelativeTime(cached.savedAtMs)}"
                    resultItems = cached.items
                    currentPage = cached.page
                    pageCount = cached.pageCount
                    totalCount = cached.total
                    if (cached.categories.isNotEmpty()) {
                        categories = mergeCategories(categories, cached.categories)
                    }
                    expandedKey = null
                    selectedLineIndex = 0
                    isSearching = false
                    // Immediately warm visible + lookahead covers from persistent JXL cache
                    val warmCount = NativePosterLoader.getCodecPrefs(context).preloadCount.coerceAtLeast(8)
                    val cachedWarm = cached.items.take(warmCount).mapNotNull { vod ->
                        val vodProxy = globalProxyEnabled || (site?.useProxy ?: (proxyByBaseUrl[vod.sourceBaseUrl] == true))
                        vod.posterUrl.takeIf { it.isNotBlank() }?.let { Triple(it, vod.detailUrl.ifBlank { vod.sourceBaseUrl }, vodProxy) }
                    }
                    if (cachedWarm.isNotEmpty()) {
                        scope.launch(Dispatchers.IO) {
                            NativePosterLoader.prefetch(context, cachedWarm, maxDimPx = decodeDimForLayout)
                        }
                    }
                    return@launch
                }

                if (forceRefresh && resultItems.isNotEmpty()) {
                    isSyncingBg = true
                } else {
                    cacheBadgeText = ""
                }

                if (site != null) {
                    val useProxy = site.useProxy || globalProxyEnabled
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.searchVodCatalog(
                            siteName = site.name,
                            rawBaseUrl = site.baseUrl,
                            keyword = q,
                            useProxy = useProxy,
                            cachedCmsApiUrl = site.cmsApiUrl,
                            page = safePage,
                            typeId = effectiveTypeId,
                            customSearchTemplate = effectiveSearchTpl,
                            homePageUrl = site.homePageUrl,
                            searchTemplateLocked = site.searchTemplateLocked && effectiveSearchTpl == site.searchUrlTemplate,
                            dynamicPlayerEndpoint = site.dynamicPlayerEndpoint,
                            maxItems = searchPageSize,
                            browseCatalogUrl = cleanCatUrl,
                        )
                    }
                    hasSearched = true
                    statusOk = res.ok
                    statusMessage = res.message
                    cacheBadgeText = ""
                    val nextMergedCats = mergeCategories(categories, res.categories)
                    val incomingDirs = ArrayList<String>().apply {
                        if (res.searchTemplateUrl.isNotBlank()) add(res.searchTemplateUrl)
                        addAll(res.discoveredSearchTemplates)
                    }
                    val nextMergedDirs = mergeSearchDirs(searchDirs, incomingDirs)
                    if (nextMergedCats != categories) categories = nextMergedCats
                    if (nextMergedDirs != searchDirs) searchDirs = nextMergedDirs
                    if (res.searchTemplateUrl.isNotBlank() && res.ok) {
                        activeSearchTemplate = res.searchTemplateUrl
                    }
                    if (res.categories.isNotEmpty() || incomingDirs.isNotEmpty()) {
                        onPersistDiscoveredCatalogs(
                            site.id,
                            nextMergedCats,
                            nextMergedDirs,
                            if (res.ok && res.searchTemplateUrl.isNotBlank()) res.searchTemplateUrl else "",
                        )
                    }
                    if (res.ok || !forceRefresh) {
                        resultItems = res.items
                        currentPage = res.page
                        pageCount = res.pageCount
                        totalCount = res.total
                        expandedKey = null
                        selectedLineIndex = 0
                    }
                    if (res.ok && res.endpointUrl.isNotBlank() && res.endpointUrl != site.cmsApiUrl) {
                        onDiscoveredEndpoints(mapOf(site.id to res.endpointUrl))
                    }
                    if (res.ok && res.items.isNotEmpty()) {
                        scope.launch(Dispatchers.IO) {
                            NativeCatalogCache.saveQueryResult(
                                context = context,
                                scopeKey = cacheScope,
                                keyword = q,
                                typeId = cacheTypeKey,
                                page = res.page,
                                pageSize = searchPageSize,
                                endpointUrl = res.endpointUrl,
                                message = res.message,
                                pageCount = res.pageCount,
                                total = res.total,
                                categories = nextMergedCats,
                                items = res.items,
                            )
                        }
                    }
                    if (res.ok && nextMergedCats.isEmpty()) {
                        val discoveredApi = res.endpointUrl.ifBlank { site.cmsApiUrl }
                        scope.launch {
                            val cats = withContext(Dispatchers.IO) {
                                NativeStore.fetchVodCategories(
                                    rawBaseUrl = site.baseUrl,
                                    useProxy = useProxy,
                                    cachedCmsApiUrl = discoveredApi,
                                )
                            }
                            if (cats.isNotEmpty()) categories = mergeCategories(categories, cats)
                        }
                    }
                    if (res.ok && res.items.isNotEmpty()) {
                        val warmCount = NativePosterLoader.getCodecPrefs(context).preloadCount.coerceAtLeast(8)
                        val posterItems = res.items.take(warmCount).mapNotNull { vod ->
                            vod.posterUrl.takeIf { it.isNotBlank() }?.let { Triple(it, vod.detailUrl.ifBlank { vod.sourceBaseUrl }, useProxy) }
                        }
                        if (posterItems.isNotEmpty()) {
                            scope.launch(Dispatchers.IO) {
                                NativePosterLoader.prefetch(
                                    context = context,
                                    items = posterItems,
                                    maxDimPx = decodeDimForLayout,
                                )
                            }
                        }
                    }
                } else {
                    val agg = withContext(Dispatchers.IO) {
                        NativeStore.searchVodAcrossSites(
                            sites = sites,
                            keyword = q,
                            globalProxyEnabled = globalProxyEnabled,
                        )
                    }
                    hasSearched = true
                    statusOk = agg.ok
                    statusMessage = agg.message
                    cacheBadgeText = ""
                    if (agg.ok || !forceRefresh) {
                        resultItems = agg.items
                        currentPage = 1
                        pageCount = 1
                        totalCount = agg.items.size
                        expandedKey = null
                        selectedLineIndex = 0
                    }
                    if (agg.discoveredEndpoints.isNotEmpty()) {
                        onDiscoveredEndpoints(agg.discoveredEndpoints)
                    }
                    if (agg.ok && agg.items.isNotEmpty()) {
                        scope.launch(Dispatchers.IO) {
                            NativeCatalogCache.saveQueryResult(
                                context = context,
                                scopeKey = cacheScope,
                                keyword = q,
                                typeId = "",
                                page = 1,
                                pageSize = searchPageSize,
                                endpointUrl = "",
                                message = agg.message,
                                pageCount = 1,
                                total = agg.items.size,
                                categories = emptyList(),
                                items = agg.items,
                            )
                        }
                        val warmCount = NativePosterLoader.getCodecPrefs(context).preloadCount.coerceAtLeast(8)
                        val posterItems = agg.items.take(warmCount).mapNotNull { vod ->
                            val vodProxy = globalProxyEnabled || (proxyByBaseUrl[vod.sourceBaseUrl] == true)
                            vod.posterUrl.takeIf { it.isNotBlank() }?.let { Triple(it, vod.detailUrl.ifBlank { vod.sourceBaseUrl }, vodProxy) }
                        }
                        if (posterItems.isNotEmpty()) {
                            scope.launch(Dispatchers.IO) {
                                NativePosterLoader.prefetch(
                                    context = context,
                                    items = posterItems,
                                    maxDimPx = decodeDimForLayout,
                                )
                            }
                        }
                    }
                }
            } finally {
                isSearching = false
                isSyncingBg = false
            }
        }
    }

    fun sniffSiteDirectories() {
        val targetSite = site ?: return
        if (isSniffingDirs) return
        isSniffingDirs = true
        scope.launch {
            try {
                val useProxy = targetSite.useProxy || globalProxyEnabled
                val res = withContext(Dispatchers.IO) {
                    NativeStore.sniffSearchDirectories(
                        siteName = targetSite.name,
                        rawBaseUrl = targetSite.baseUrl,
                        keyword = keyword,
                        useProxy = useProxy,
                        cachedCmsApiUrl = targetSite.cmsApiUrl,
                        customSearchTemplate = activeSearchTemplate.ifBlank { targetSite.searchUrlTemplate },
                        homePageUrl = targetSite.homePageUrl,
                        searchTemplateLocked = false,
                        maxItems = searchPageSize,
                    )
                }
                val newCats = mergeCategories(categories, res.discoveredCatalogs)
                val candTemplates = buildList {
                    if (res.bestSearchTemplate.isNotBlank()) add(res.bestSearchTemplate)
                    res.candidates.forEach { c ->
                        if (c.template.isNotBlank()) add(c.template)
                    }
                }
                val newDirs = mergeSearchDirs(searchDirs, candTemplates)
                categories = newCats
                searchDirs = newDirs
                val bestTpl = res.bestSearchTemplate.ifBlank { newDirs.firstOrNull().orEmpty() }
                if (bestTpl.isNotBlank()) activeSearchTemplate = bestTpl
                if (res.bestCmsApiUrl.isNotBlank() && res.bestCmsApiUrl != targetSite.cmsApiUrl) {
                    onDiscoveredEndpoints(mapOf(targetSite.id to res.bestCmsApiUrl))
                }
                if (newCats.isNotEmpty() || newDirs.isNotEmpty()) {
                    onPersistDiscoveredCatalogs(targetSite.id, newCats, newDirs, res.bestSearchTemplate)
                }
                if (res.ok && res.items.isNotEmpty() && resultItems.isEmpty()) {
                    resultItems = res.items
                    hasSearched = true
                    statusOk = true
                    statusMessage = "嗅探命中 · ${res.message}"
                }
                val summary = when {
                    newCats.isNotEmpty() || newDirs.isNotEmpty() ->
                        "已嗅探 ${newCats.size} 个浏览目录 · ${newDirs.size} 个搜片目录"
                    res.needsBrowserAuth -> "站点触发验证，请先点「浏览器嗅探」过验证"
                    else -> res.message.ifBlank { "暂未发现新目录" }
                }
                Toast.makeText(context, summary, Toast.LENGTH_SHORT).show()
            } finally {
                isSniffingDirs = false
            }
        }
    }

    val triggerSearch: (String) -> Unit = { rawQ ->
        val clean = rawQ.trim()
        executeQuery(
            rawQ = clean,
            targetPage = 1,
            targetTypeId = if (clean.isNotEmpty()) "" else selectedTypeId,
            recordRecent = true,
            forceRefresh = false,
            targetCatalogUrl = if (clean.isNotEmpty()) "" else selectedCatalogUrl,
            overrideSearchTemplate = activeSearchTemplate,
        )
    }

    LaunchedEffect(browserReturnTick) {
        if (browserReturnTick != lastObservedBrowserTick) {
            lastObservedBrowserTick = browserReturnTick
            if (site != null) {
                val refreshed = withContext(Dispatchers.IO) {
                    NativeStore.getEphemeralHostSessionStatus(site.baseUrl)
                }
                cookieStatus = refreshed
                if (hasSearched && !statusOk && !isSearching) {
                    executeQuery(
                        rawQ = keyword,
                        targetPage = currentPage,
                        targetTypeId = selectedTypeId,
                        recordRecent = false,
                        forceRefresh = true,
                        targetCatalogUrl = selectedCatalogUrl,
                        overrideSearchTemplate = activeSearchTemplate,
                    )
                }
            }
        }
    }

    LaunchedEffect(sessionKey) {
        recentKeywords = withContext(Dispatchers.IO) {
            NativeStore.getRecentVodSearches(context)
        }
        if (site != null && !hasSearched) {
            executeQuery("", 1, "", false, false, "")
        }
    }

    BackHandler(onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(20f)
            .background(Color.Black.copy(alpha = 0.45f))
            .statusBarsPadding()
            .navigationBarsPadding()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = StreamForgeLightColors.White,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
            shadowElevation = 10.dp,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.90f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {},
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Header row with Sniff Dirs, Refresh, and JXL Settings
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = if (site != null) "原生片库 · ${site.name}" else "全站并发搜片（当前仓库）",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate900,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val activeCatName = remember(categories, selectedTypeId, selectedCatalogUrl) {
                            categories.firstOrNull {
                                (selectedCatalogUrl.isNotBlank() && it.url == selectedCatalogUrl) ||
                                    (selectedTypeId.isNotBlank() && it.id == selectedTypeId)
                            }?.name.orEmpty()
                        }
                        Text(
                            text = if (site != null) {
                                when {
                                    activeCatName.isNotBlank() -> "当前目录：$activeCatName · 留空浏览 / 输入搜索"
                                    site.cmsApiUrl.isNotBlank() -> "CMS 接口 · 持久片单秒开"
                                    activeSearchTemplate.isNotBlank() -> "搜片 ${formatSearchDirChipLabel(activeSearchTemplate)} · 留空拉最新"
                                    else -> "自动嗅探目录 · JXL 封面持久缓存"
                                }
                            } else {
                                "最多并发 12 站 · JXL 持久封面秒开"
                            },
                            fontSize = 10.sp,
                            color = StreamForgeLightColors.Slate500,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (site != null) {
                            Surface(
                                color = if (isSniffingDirs) StreamForgeLightColors.Blue100 else StreamForgeLightColors.Slate100,
                                border = BorderStroke(1.dp, if (isSniffingDirs) StreamForgeLightColors.Blue200 else StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier
                                    .height(30.dp)
                                    .clickable(enabled = !isSniffingDirs) { sniffSiteDirectories() },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp),
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (isSniffingDirs) {
                                        CircularProgressIndicator(
                                            strokeWidth = 1.6.dp,
                                            color = StreamForgeLightColors.Blue600,
                                            modifier = Modifier.size(11.dp),
                                        )
                                    } else {
                                        Icon(
                                            imageVector = StreamForgeIcons.Globe,
                                            contentDescription = "嗅探目录",
                                            tint = StreamForgeLightColors.Slate700,
                                            modifier = Modifier.size(12.dp),
                                        )
                                    }
                                    Text(
                                        text = if (isSniffingDirs) "嗅探中" else "嗅探目录",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (isSniffingDirs) StreamForgeLightColors.Blue700 else StreamForgeLightColors.Slate700,
                                    )
                                }
                            }
                        }
                        Surface(
                            color = StreamForgeLightColors.Slate100,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier
                                .size(30.dp)
                                .clickable(enabled = !isSearching) {
                                    executeQuery(keyword, currentPage, selectedTypeId, false, true, selectedCatalogUrl)
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = StreamForgeIcons.RefreshCw,
                                    contentDescription = "刷新最新",
                                    tint = if (isSearching || isSyncingBg) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate700,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                        Surface(
                            color = StreamForgeLightColors.Blue50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier
                                .size(30.dp)
                                .clickable { onOpenPosterCodecSettings() },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = StreamForgeIcons.SlidersHorizontal,
                                    contentDescription = "JXL 压缩与缓存设置",
                                    tint = StreamForgeLightColors.Blue600,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                        Surface(
                            color = StreamForgeLightColors.Slate100,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier
                                .size(30.dp)
                                .clickable { onDismiss() },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = StreamForgeIcons.Close,
                                    contentDescription = "关闭片库",
                                    tint = StreamForgeLightColors.Slate700,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }

                // Live temporary session Cookie status row (shown right above search input)
                if (site != null && cookieStatus.active) {
                    val statusLabel = remember(cookieStatus) {
                        val remMin = if (cookieStatus.remainingMs > 0L) {
                            ((cookieStatus.remainingMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                        } else 0L
                        when {
                            remMin > 0L && cookieStatus.isExactExpiry ->
                                "已加载当前会话临时 Cookie · 有效约 $remMin 分钟"
                            remMin > 0L ->
                                "已加载当前会话临时 Cookie · 剩余 $remMin 分钟"
                            cookieStatus.cookieCount > 0 ->
                                "已加载当前会话临时 Cookie（${cookieStatus.cookieCount} 项）"
                            else -> "已加载当前会话临时 Cookie"
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(7.dp))
                            .background(StreamForgeLightColors.Emerald50)
                            .border(0.6.dp, StreamForgeLightColors.Emerald200, RoundedCornerShape(7.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(StreamForgeLightColors.Emerald600),
                            )
                            Text(
                                text = statusLabel,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Emerald700,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "清除",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Emerald700,
                            modifier = Modifier
                                .clickable {
                                    val base = site.baseUrl
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            NativeStore.clearEphemeralHostSession(base)
                                        }
                                        cookieStatus = NativeStore.NativeSessionCookieStatus(active = false)
                                        Toast.makeText(context, "已清除当前站点临时 Cookie", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }

                // Search input
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactTextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        placeholder = "片名关键词（留空拉最新）...",
                        leadingIcon = StreamForgeIcons.Search,
                        modifier = Modifier.weight(1f),
                        onSearch = { triggerSearch(keyword) },
                    )
                    Button(
                        onClick = { triggerSearch(keyword) },
                        enabled = !isSearching,
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(38.dp),
                    ) {
                        Text(if (isSearching || isSyncingBg) "加载中" else "搜索", fontSize = 11.5.sp)
                    }
                }

                // Compact wrapped switchable catalogs & sniffed search directories
                if (site != null && (categories.isNotEmpty() || searchDirs.isNotEmpty())) {
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(0.8.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (categories.isNotEmpty()) {
                                val maxCollapsed = 10
                                val shownCats = if (catalogsExpanded || categories.size <= maxCollapsed) {
                                    categories
                                } else {
                                    categories.take(maxCollapsed)
                                }
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    val isHomeActive = selectedTypeId.isEmpty() && selectedCatalogUrl.isEmpty() && keyword.isBlank()
                                    Surface(
                                        color = if (isHomeActive) StreamForgeLightColors.Slate900 else StreamForgeLightColors.White,
                                        border = BorderStroke(
                                            0.8.dp,
                                            if (isHomeActive) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate200,
                                        ),
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.clickable(enabled = !isSearching) {
                                            executeQuery("", 1, "", false, false, "")
                                        },
                                    ) {
                                        Text(
                                            text = "全部/最新",
                                            fontSize = 10.sp,
                                            fontWeight = if (isHomeActive) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (isHomeActive) StreamForgeLightColors.PureWhite else StreamForgeLightColors.Slate700,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        )
                                    }
                                    shownCats.forEach { cat ->
                                        val isCatActive = (cat.url.isNotBlank() && selectedCatalogUrl == cat.url) ||
                                            (cat.url.isBlank() && selectedTypeId == cat.id)
                                        Surface(
                                            color = if (isCatActive) StreamForgeLightColors.Blue600 else StreamForgeLightColors.White,
                                            border = BorderStroke(
                                                0.8.dp,
                                                if (isCatActive) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
                                            ),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.clickable(enabled = !isSearching) {
                                                val targetUrl = if (cat.kind == "html_cat") cat.url else ""
                                                executeQuery("", 1, cat.id, false, false, targetUrl)
                                            },
                                        ) {
                                            Text(
                                                text = cat.name,
                                                fontSize = 10.sp,
                                                fontWeight = if (isCatActive) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (isCatActive) StreamForgeLightColors.PureWhite else StreamForgeLightColors.Slate700,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            )
                                        }
                                    }
                                    if (categories.size > maxCollapsed) {
                                        Surface(
                                            color = StreamForgeLightColors.Blue50,
                                            border = BorderStroke(0.8.dp, StreamForgeLightColors.Blue200),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.clickable { catalogsExpanded = !catalogsExpanded },
                                        ) {
                                            Text(
                                                text = if (catalogsExpanded) "收起" else "展开 +${categories.size - maxCollapsed}",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = StreamForgeLightColors.Blue700,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            if (searchDirs.isNotEmpty()) {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = "搜片目录",
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = StreamForgeLightColors.Slate500,
                                        modifier = Modifier.padding(end = 2.dp, top = 3.dp),
                                    )
                                    searchDirs.forEach { dirTpl ->
                                        val isDirActive = activeSearchTemplate.equals(dirTpl, ignoreCase = true)
                                        Surface(
                                            color = if (isDirActive) StreamForgeLightColors.Blue50 else StreamForgeLightColors.White,
                                            border = BorderStroke(
                                                0.8.dp,
                                                if (isDirActive) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
                                            ),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.clickable(enabled = !isSearching) {
                                                activeSearchTemplate = dirTpl
                                                onPersistDiscoveredCatalogs(site.id, categories, searchDirs, dirTpl)
                                                if (keyword.isNotBlank()) {
                                                    executeQuery(
                                                        rawQ = keyword,
                                                        targetPage = 1,
                                                        targetTypeId = "",
                                                        recordRecent = false,
                                                        forceRefresh = true,
                                                        targetCatalogUrl = "",
                                                        overrideSearchTemplate = dirTpl,
                                                    )
                                                } else {
                                                    Toast.makeText(
                                                        context,
                                                        "已切换搜片目录：${formatSearchDirChipLabel(dirTpl)}",
                                                        Toast.LENGTH_SHORT,
                                                    ).show()
                                                }
                                            },
                                        ) {
                                            Text(
                                                text = formatSearchDirChipLabel(dirTpl),
                                                fontSize = 9.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = if (isDirActive) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (isDirActive) StreamForgeLightColors.Blue700 else StreamForgeLightColors.Slate600,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.5.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (visibleSuggestedKeywords.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "推荐",
                            fontSize = 10.sp,
                            color = StreamForgeLightColors.Blue700,
                            fontWeight = FontWeight.Medium,
                        )
                        visibleSuggestedKeywords.forEach { kw ->
                            Surface(
                                color = StreamForgeLightColors.Blue50,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable { triggerSearch(kw) },
                            ) {
                                Text(
                                    text = kw,
                                    fontSize = 10.5.sp,
                                    color = StreamForgeLightColors.Blue700,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
                        }
                        if (suggestedPool.size > 4) {
                            Text(
                                text = "换一批",
                                fontSize = 10.sp,
                                color = StreamForgeLightColors.Blue600,
                                modifier = Modifier
                                    .clickable { suggestBatchIndex++ }
                                    .padding(horizontal = 4.dp, vertical = 3.dp),
                            )
                        }
                    }
                }

                if (recentKeywords.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        recentKeywords.forEach { kw ->
                            Surface(
                                color = StreamForgeLightColors.Slate100,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable { triggerSearch(kw) },
                            ) {
                                Text(
                                    text = kw,
                                    fontSize = 10.5.sp,
                                    color = StreamForgeLightColors.Slate700,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
                        }
                        Text(
                            text = "清空",
                            fontSize = 10.sp,
                            color = StreamForgeLightColors.Slate500,
                            modifier = Modifier
                                .clickable {
                                    scope.launch {
                                        recentKeywords = withContext(Dispatchers.IO) {
                                            NativeStore.clearRecentVodSearches(context)
                                        }
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 3.dp),
                        )
                    }
                }

                if (hasSearched && statusMessage.isNotEmpty()) {
                    val extraTotal = if (site != null && totalCount > resultItems.size) " · 共 $totalCount 部" else ""
                    val needsVerifyBtn = !statusOk && site != null && onVerifyAndRetry != null && (
                        statusMessage.contains("人机验证") ||
                            statusMessage.contains("过验证") ||
                            statusMessage.contains("Cookie") ||
                            statusMessage.contains("HTTP 403") ||
                            statusMessage.contains("HTTP 503")
                        )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "$statusMessage$extraTotal",
                            fontSize = 10.5.sp,
                            color = if (statusOk) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose600,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (cacheBadgeText.isNotEmpty()) {
                            SmallTag(cacheBadgeText, StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                        }
                        if (needsVerifyBtn && site != null && onVerifyAndRetry != null) {
                            Surface(
                                color = StreamForgeLightColors.Blue50,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable {
                                    onVerifyAndRetry(selectedCatalogUrl.ifBlank { site.baseUrl }) {
                                        executeQuery(keyword, 1, selectedTypeId, false, true, selectedCatalogUrl)
                                    }
                                },
                            ) {
                                Text(
                                    text = "过验证并重试",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Blue700,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }

                // Controls toolbar: 3-icon Layout Switcher + Direct filter + Page size
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (resultItems.isNotEmpty() && directCount > 0 && directCount < resultItems.size) {
                            FilterChipPill("全部(${resultItems.size})", active = !directStreamOnly, onClick = { directStreamOnly = false })
                            FilterChipPill("仅直链($directCount)", active = directStreamOnly, onClick = { directStreamOnly = true })
                        }
                        Text("每页", fontSize = 10.sp, color = StreamForgeLightColors.Slate500)
                        listOf(12, 24, 36, 48).forEach { sz ->
                            FilterChipPill(
                                label = "$sz",
                                active = searchPageSize == sz,
                                onClick = {
                                    if (searchPageSize != sz) {
                                        searchPageSize = NativeStore.saveSearchPageSize(context, sz)
                                        if (hasSearched && site != null) {
                                            executeQuery(keyword, 1, selectedTypeId, false, false, selectedCatalogUrl)
                                        }
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    NativeVodLayoutToggleBar(
                        currentMode = layoutMode,
                        onSelectMode = { next ->
                            layoutMode = NativeStore.saveVodLayoutMode(context, next)
                        },
                    )
                }

                // Main scrollable results area
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    if (visibleResultItems.isNotEmpty()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (layoutMode == "double_grid") {
                                itemsIndexed(
                                    items = gridRows,
                                    key = { rIdx, row -> "row_${rIdx}_${row.first().sourceSiteName}_${row.first().id}" },
                                ) { _, row ->
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            row.forEach { item ->
                                                val itemKey = "${item.sourceSiteName}_${item.id}"
                                                val isExpanded = expandedKey == itemKey
                                                val itemProxy = globalProxyEnabled || (site?.useProxy ?: (proxyByBaseUrl[item.sourceBaseUrl] == true))
                                                val isItemFav = favoriteKeySet.contains(
                                                    NativeStore.resolveFavoriteKey(item.title, item.sourceSiteName, item.id)
                                                ) || favoriteKeySet.contains(
                                                    NativeStore.resolveFavoriteKey(item.title, item.sourceSiteName)
                                                )
                                                val preferredLine = item.playLines.firstOrNull { it.hasDirectStream } ?: item.playLines.firstOrNull()
                                                NativeVodDoubleGridCard(
                                                    item = item,
                                                    isExpanded = isExpanded,
                                                    isAggregate = isAggregate,
                                                    itemProxy = itemProxy,
                                                    isFavorite = isItemFav,
                                                    onToggleExpand = {
                                                        if (item.playLines.isEmpty()) {
                                                            onOpenDetail(item, itemProxy)
                                                        } else if (isExpanded) {
                                                            expandedKey = null
                                                        } else {
                                                            expandedKey = itemKey
                                                            selectedLineIndex = 0
                                                        }
                                                    },
                                                    onToggleFavorite = {
                                                        onToggleFavorite(item, preferredLine?.episodes ?: emptyList(), itemProxy)
                                                    },
                                                    onOpenDetail = { onOpenDetail(item, itemProxy) },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            if (row.size == 1) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                        val expandedItem = row.firstOrNull { "${it.sourceSiteName}_${it.id}" == expandedKey && it.playLines.isNotEmpty() }
                                        if (expandedItem != null) {
                                            Surface(
                                                color = StreamForgeLightColors.Slate50,
                                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Box(modifier = Modifier.padding(8.dp)) {
                                                    NativeVodExpandedEpisodePanel(
                                                        item = expandedItem,
                                                        selectedLineIndex = selectedLineIndex,
                                                        showAllEpisodesForKey = showAllEpisodesForKey,
                                                        onSelectLine = { selectedLineIndex = it },
                                                        onToggleShowAll = { showAllEpisodesForKey = it },
                                                        onPlayEpisode = { ep, list, idx ->
                                                            onPlayEpisode(expandedItem, ep, list, idx)
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                itemsIndexed(
                                    items = visibleResultItems,
                                    key = { idx, item -> "${layoutMode}_${item.sourceSiteName}_${item.id}_$idx" },
                                ) { _, item ->
                                    val itemKey = "${item.sourceSiteName}_${item.id}"
                                    val isExpanded = expandedKey == itemKey
                                    val itemProxy = globalProxyEnabled || (site?.useProxy ?: (proxyByBaseUrl[item.sourceBaseUrl] == true))
                                    val isItemFav = favoriteKeySet.contains(
                                        NativeStore.resolveFavoriteKey(item.title, item.sourceSiteName, item.id)
                                    ) || favoriteKeySet.contains(
                                        NativeStore.resolveFavoriteKey(item.title, item.sourceSiteName)
                                    )
                                    val preferredLine = item.playLines.firstOrNull { it.hasDirectStream } ?: item.playLines.firstOrNull()
                                    if (layoutMode == "single_wide") {
                                        NativeVodSingleWideCard(
                                            item = item,
                                            isExpanded = isExpanded,
                                            isAggregate = isAggregate,
                                            itemProxy = itemProxy,
                                            isFavorite = isItemFav,
                                            selectedLineIndex = selectedLineIndex,
                                            showAllEpisodesForKey = showAllEpisodesForKey,
                                            onSelectLine = { selectedLineIndex = it },
                                            onToggleShowAll = { showAllEpisodesForKey = it },
                                            onToggleExpand = {
                                                if (item.playLines.isEmpty()) {
                                                    onOpenDetail(item, itemProxy)
                                                } else if (isExpanded) {
                                                    expandedKey = null
                                                } else {
                                                    expandedKey = itemKey
                                                    selectedLineIndex = 0
                                                }
                                            },
                                            onToggleFavorite = {
                                                onToggleFavorite(item, preferredLine?.episodes ?: emptyList(), itemProxy)
                                            },
                                            onOpenDetail = { onOpenDetail(item, itemProxy) },
                                            onPlayEpisode = { ep, list, idx -> onPlayEpisode(item, ep, list, idx) },
                                        )
                                    } else {
                                        NativeVodCompactListCard(
                                            item = item,
                                            isExpanded = isExpanded,
                                            isAggregate = isAggregate,
                                            itemProxy = itemProxy,
                                            isFavorite = isItemFav,
                                            selectedLineIndex = selectedLineIndex,
                                            showAllEpisodesForKey = showAllEpisodesForKey,
                                            onSelectLine = { selectedLineIndex = it },
                                            onToggleShowAll = { showAllEpisodesForKey = it },
                                            onToggleExpand = {
                                                if (isExpanded) expandedKey = null
                                                else {
                                                    expandedKey = itemKey
                                                    selectedLineIndex = 0
                                                }
                                            },
                                            onToggleFavorite = {
                                                onToggleFavorite(item, preferredLine?.episodes ?: emptyList(), itemProxy)
                                            },
                                            onOpenDetail = { onOpenDetail(item, itemProxy) },
                                            onPlayEpisode = { ep, list, idx -> onPlayEpisode(item, ep, list, idx) },
                                        )
                                    }
                                }
                            }
                        }
                    } else if (isSearching) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator(
                                strokeWidth = 2.2.dp,
                                color = StreamForgeLightColors.Blue600,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "正在拉取片单与解析可切换目录...",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Slate700,
                            )
                            Text(
                                text = "如站点依赖前端渲染或会话 Cookie，将自动切换 WebView 内核解析",
                                fontSize = 10.sp,
                                color = StreamForgeLightColors.Slate500,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    } else if (!hasSearched) {
                        Text(
                            text = if (site != null) {
                                if (site.cmsApiUrl.isNotBlank()) "正在直连该站点 CMS JSON 接口拉取最新片单与分类..." else "正在读取本地持久片单或直连站点拉取最新影片..."
                            } else {
                                "提示：输入片名点「搜索」会并发检索当前仓库最多 12 个启用站，结果与 JXL 封面自动持久化秒开。"
                            },
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = StreamForgeLightColors.Slate500,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    } else {
                        Surface(
                            color = StreamForgeLightColors.Slate50,
                            border = BorderStroke(0.8.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = if (statusOk) "当前筛选下暂无影片" else "暂未获取到片单卡片",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Slate800,
                                )
                                Text(
                                    text = if (site != null) {
                                        "可点击下方「强制重试」重新启用 WebView 渲染抓取，或「嗅探目录」切换其他目录，也可在「浏览器嗅探」浏览后直接返回自动刷新。"
                                    } else {
                                        "可更换更短的关键词重新搜索，或检查网络与代理设置。"
                                    },
                                    fontSize = 10.5.sp,
                                    lineHeight = 15.sp,
                                    color = StreamForgeLightColors.Slate500,
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Surface(
                                        color = StreamForgeLightColors.Blue600,
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.clickable {
                                            executeQuery(keyword, 1, selectedTypeId, false, true, selectedCatalogUrl)
                                        },
                                    ) {
                                        Text(
                                            text = "强制重试",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = StreamForgeLightColors.PureWhite,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        )
                                    }
                                    if (site != null) {
                                        Surface(
                                            color = StreamForgeLightColors.White,
                                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.clickable(enabled = !isSniffingDirs) { sniffSiteDirectories() },
                                        ) {
                                            Text(
                                                text = if (isSniffingDirs) "嗅探中..." else "嗅探目录",
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = StreamForgeLightColors.Slate700,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            )
                                        }
                                        Surface(
                                            color = StreamForgeLightColors.Blue50,
                                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.clickable {
                                                onOpenBrowser(selectedCatalogUrl.ifBlank { site.baseUrl })
                                            },
                                        ) {
                                            Text(
                                                text = "浏览器打开",
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = StreamForgeLightColors.Blue700,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (site != null && pageCount > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            enabled = !isSearching && currentPage > 1,
                            onClick = { executeQuery(keyword, currentPage - 1, selectedTypeId, false, false, selectedCatalogUrl) },
                            modifier = Modifier.height(30.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(7.dp),
                        ) {
                            Text("上一页", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                        }
                        Text(
                            text = "第 $currentPage / $pageCount 页",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = StreamForgeLightColors.Slate600,
                        )
                        OutlinedButton(
                            enabled = !isSearching && currentPage < pageCount,
                            onClick = { executeQuery(keyword, currentPage + 1, selectedTypeId, false, false, selectedCatalogUrl) },
                            modifier = Modifier.height(30.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(7.dp),
                        ) {
                            Text("下一页", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                        }
                    }
                }

                // Footer buttons (left-aligned so bottom-right floating mini player never obstructs them)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
                    }
                    if (site != null) {
                        Spacer(Modifier.width(6.dp))
                        OutlinedButton(
                            onClick = { onOpenBrowser(selectedCatalogUrl.ifBlank { site.baseUrl }) },
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text("浏览器嗅探", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeBatchProbeDialog(
    workspaceLabel: String,
    sites: List<NativeSiteItem>,
    globalProxyEnabled: Boolean,
    onDismiss: () -> Unit,
    onApplyVerified: (List<NativeBatchProbeItem>) -> Unit,
    onPlaySampleM3u8: (NativeBatchProbeItem) -> Unit,
    onSearchSite: (String) -> Unit,
) {
    var isRunning by remember { mutableStateOf(true) }
    var result by remember { mutableStateOf<NativeBatchProbeResult?>(null) }
    var runTick by remember { mutableStateOf(0) }
    var unverifiedOnly by remember { mutableStateOf(false) }
    val hasMixedVerification = remember(sites) {
        val enabled = sites.filter { it.enabled && it.baseUrl.isNotBlank() }
        enabled.any { it.playableVerified } && enabled.any { !it.playableVerified }
    }

    LaunchedEffect(runTick, unverifiedOnly) {
        isRunning = true
        result = withContext(Dispatchers.IO) {
            NativeStore.probeWorkspaceSitesBatch(sites, globalProxyEnabled, unverifiedOnly = unverifiedOnly)
        }
        isRunning = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "批量站点体检 · $workspaceLabel",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "4 线程并发检测最多 20 个启用站 · 自动识别 HLS / CMS / Cloudflare",
                    fontSize = 10.5.sp,
                    color = StreamForgeLightColors.Slate500,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasMixedVerification) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChipPill("全部启用", active = !unverifiedOnly, onClick = { unverifiedOnly = false })
                        FilterChipPill("仅测未验", active = unverifiedOnly, onClick = { unverifiedOnly = true })
                    }
                }
                val res = result
                if (isRunning) {
                    Text(
                        text = "正在并发探测启用站点，请稍候...",
                        fontSize = 11.5.sp,
                        color = StreamForgeLightColors.Blue700,
                    )
                } else if (res != null) {
                    Text(
                        text = res.message,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (res.ok) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose600,
                    )
                    if (res.items.isNotEmpty()) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(290.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            itemsIndexed(
                                items = res.items,
                                key = { _, item -> item.siteId },
                            ) { _, item ->
                                Surface(
                                    color = StreamForgeLightColors.Slate50,
                                    border = BorderStroke(
                                        1.dp,
                                        if (item.ok) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Slate200,
                                    ),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = item.siteName,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = StreamForgeLightColors.Slate900,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                text = if (item.ok) "${item.httpCode} · ${item.latencyMs}ms" else if (item.httpCode > 0) "HTTP ${item.httpCode}" else "不可达",
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = if (item.ok) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose600,
                                            )
                                        }
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            if (item.hasCmsHint) {
                                                SmallTag("CMS接口", StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                                            }
                                            if (item.hasHlsHint) {
                                                SmallTag("HLS", StreamForgeLightColors.Emerald50, StreamForgeLightColors.Emerald700, StreamForgeLightColors.Emerald200)
                                            }
                                            if (item.hasCloudflare) {
                                                SmallTag("CF验证", StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                                            }
                                            Spacer(Modifier.weight(1f))
                                            if (item.sampleM3u8Url.isNotBlank()) {
                                                Text(
                                                    text = "播放样本",
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = StreamForgeLightColors.Blue600,
                                                    modifier = Modifier
                                                        .clickable { onPlaySampleM3u8(item) }
                                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                                )
                                            }
                                            if (item.ok) {
                                                Text(
                                                    text = "搜片",
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = StreamForgeLightColors.Slate700,
                                                    modifier = Modifier
                                                        .clickable { onSearchSite(item.siteId) }
                                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val res = result
            if (!isRunning && res != null && res.reachableCount > 0) {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald700),
                    shape = RoundedCornerShape(8.dp),
                    onClick = { onApplyVerified(res.items) },
                ) {
                    Text("标记可达为已验证", fontSize = 11.5.sp)
                }
            } else {
                OutlinedButton(
                    enabled = !isRunning,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                    onClick = { runTick++ },
                ) {
                    Text("重测", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

@Composable
private fun NativeDebugLogDialog(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var logs by remember { mutableStateOf(NativeStore.getDebugLogs()) }
    var levelFilter by remember { mutableStateOf("ALL") }
    var query by remember { mutableStateOf("") }
    var autoFollow by remember { mutableStateOf(true) }
    var expandedHeight by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val timeFmt = remember { java.text.SimpleDateFormat("HH:mm:ss", Locale.US) }

    val infoCount = remember(logs) { logs.count { it.level == "INFO" } }
    val warnCount = remember(logs) { logs.count { it.level == "WARN" } }
    val errorCount = remember(logs) { logs.count { it.level == "ERROR" } }

    val filteredLogs = remember(logs, levelFilter, query) {
        val q = query.trim().lowercase(Locale.US)
        logs.filter { entry ->
            val okLevel = levelFilter == "ALL" || entry.level == levelFilter
            if (!okLevel) return@filter false
            q.isEmpty() || entry.tag.lowercase(Locale.US).contains(q) || entry.message.lowercase(Locale.US).contains(q)
        }
    }

    LaunchedEffect(filteredLogs.size, autoFollow) {
        if (autoFollow && filteredLogs.isNotEmpty()) {
            try {
                listState.animateScrollToItem(filteredLogs.size - 1)
            } catch (_: Throwable) {
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "实时运行日志 (${logs.size})",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Slate900,
                    )
                    Text(
                        text = "纯内存环形缓冲（最多 200 条 · 不含任何密钥）",
                        fontSize = 10.5.sp,
                        color = StreamForgeLightColors.Slate500,
                    )
                }
                Text(
                    text = "刷新",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = StreamForgeLightColors.Blue600,
                    modifier = Modifier
                        .clickable { logs = NativeStore.getDebugLogs() }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "筛选标签或日志内容...",
                    leadingIcon = StreamForgeIcons.Search,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChipPill("全部(${logs.size})", active = levelFilter == "ALL", onClick = { levelFilter = "ALL" })
                    FilterChipPill("INFO($infoCount)", active = levelFilter == "INFO", onClick = { levelFilter = "INFO" })
                    FilterChipPill("WARN($warnCount)", active = levelFilter == "WARN", onClick = { levelFilter = "WARN" })
                    FilterChipPill("ERROR($errorCount)", active = levelFilter == "ERROR", onClick = { levelFilter = "ERROR" })
                    FilterChipPill(
                        if (autoFollow) "跟随底部" else "手动浏览",
                        active = autoFollow,
                        onClick = { autoFollow = !autoFollow },
                    )
                    FilterChipPill(
                        if (expandedHeight) "收起高度" else "展开视图",
                        active = expandedHeight,
                        onClick = { expandedHeight = !expandedHeight },
                    )
                }
                if (filteredLogs.isEmpty()) {
                    Text(
                        text = if (logs.isEmpty()) "暂无运行日志，执行搜片、探测、批量入库或发布操作后会在此实时记录。" else "没有匹配的日志条目。",
                        fontSize = 11.5.sp,
                        color = StreamForgeLightColors.Slate500,
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (expandedHeight) 440.dp else 290.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        itemsIndexed(
                            items = filteredLogs,
                            key = { _, item -> item.id },
                        ) { _, entry ->
                            val badgeBg = when (entry.level) {
                                "ERROR" -> StreamForgeLightColors.Rose50
                                "WARN" -> StreamForgeLightColors.Amber50
                                else -> StreamForgeLightColors.Blue50
                            }
                            val badgeFg = when (entry.level) {
                                "ERROR" -> StreamForgeLightColors.Rose700
                                "WARN" -> StreamForgeLightColors.Amber700
                                else -> StreamForgeLightColors.Blue700
                            }
                            Surface(
                                color = StreamForgeLightColors.Slate50,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = timeFmt.format(java.util.Date(entry.tsMs)),
                                            fontSize = 9.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = StreamForgeLightColors.Slate500,
                                        )
                                        Surface(
                                            color = badgeBg,
                                            shape = RoundedCornerShape(4.dp),
                                        ) {
                                            Text(
                                                text = entry.level,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = badgeFg,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                            )
                                        }
                                        Text(
                                            text = entry.tag,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = FontFamily.Monospace,
                                            color = StreamForgeLightColors.Slate700,
                                        )
                                    }
                                    Text(
                                        text = buildHighlightedLogAnnotatedString(entry.message, query),
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        color = StreamForgeLightColors.Slate800,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (logs.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            NativeStore.clearDebugLogs()
                            logs = emptyList()
                            Toast.makeText(context, "已清空运行日志", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Rose200),
                    ) {
                        Text("清空", fontSize = 11.5.sp, color = StreamForgeLightColors.Rose700)
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val file = NativeStore.saveDebugLogsToFile(context)
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(share, "导出运行日志"))
                            }.onFailure { err ->
                                Toast.makeText(context, "导出失败：${err.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
                            }
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                    ) {
                        Text("导出 .log", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    }
                    Button(
                        onClick = {
                            copyPlainText(context, "运行日志", NativeStore.formatDebugLogExportText())
                        },
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    ) {
                        Text("复制全部", fontSize = 11.5.sp)
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}



@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NativeVodDetailDialog(
    initialItem: NativeVodSearchItem,
    useProxy: Boolean,
    isFavorite: Boolean,
    onDismiss: () -> Unit,
    onToggleFavorite: (NativeVodSearchItem, List<NativeVodEpisode>) -> Unit,
    onCopyStreamUrl: (String) -> Unit,
    onOpenBrowser: (String) -> Unit,
    onPlayEpisode: (NativeVodSearchItem, NativeVodEpisode, List<NativeVodEpisode>, Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val initialCached = remember(initialItem.id, initialItem.detailUrl) {
        if (initialItem.detailUrl.isNotBlank()) {
            NativeMetaPrefetcher.getCachedItem(context, initialItem.detailUrl) ?: initialItem
        } else initialItem
    }
    var item by remember(initialItem.id, initialItem.sourceBaseUrl) { mutableStateOf(initialCached) }
    var isEnriching by remember(initialItem.id) { mutableStateOf(false) }
    var selectedLineIndex by remember(initialItem.id) { mutableStateOf(0) }
    var reverseOrder by remember(initialItem.id) { mutableStateOf(false) }
    var epQuery by remember(initialItem.id) { mutableStateOf("") }
    var isVerifyingStream by remember(initialItem.id) { mutableStateOf(false) }
    var streamVerifyRes by remember(initialItem.id) { mutableStateOf<NativeStreamVerifyResult?>(null) }

    LaunchedEffect(initialItem.id, initialItem.detailUrl) {
        if (initialItem.detailUrl.isNotBlank() && (item.playLines.isEmpty() || item.plot.isBlank() || item.extraMeta.isEmpty())) {
            isEnriching = true
            try {
                val enriched = withContext(Dispatchers.IO) {
                    NativeStore.fetchVodItemDetail(item, useProxy, context)
                }
                item = enriched
            } finally {
                isEnriching = false
            }
        }
    }

    val effectivePosterUrl = remember(item.posterUrl, item.posterFallbacks) {
        if (item.posterUrl.isNotBlank()) item.posterUrl
        else item.posterFallbacks.firstOrNull().orEmpty()
    }
    var posterFallbackIndex by remember(item.id, item.posterUrl, item.posterFallbacks) { mutableIntStateOf(0) }
    val activePosterUrl = remember(effectivePosterUrl, item.posterFallbacks, posterFallbackIndex) {
        val chain = buildList {
            if (effectivePosterUrl.isNotBlank()) add(effectivePosterUrl)
            item.posterFallbacks.forEach { fb ->
                if (fb.isNotBlank() && !contains(fb)) add(fb)
            }
        }
        chain.getOrNull(posterFallbackIndex.coerceAtLeast(0)) ?: effectivePosterUrl
    }
    val posterBmp = rememberRemotePoster(
        url = activePosterUrl,
        referer = item.detailUrl.ifBlank { item.sourceBaseUrl },
        useProxy = useProxy,
        maxDimPx = 320,
        detailUrl = item.detailUrl,
        onPosterRecovered = { recovered ->
            if (recovered.isNotBlank() && recovered != activePosterUrl) {
                item = item.copy(posterUrl = recovered)
            }
        },
    )
    LaunchedEffect(posterBmp, activePosterUrl, item.posterFallbacks) {
        if (posterBmp == null && posterFallbackIndex < item.posterFallbacks.size) {
            kotlinx.coroutines.delay(900L)
            if (posterFallbackIndex < item.posterFallbacks.size) {
                posterFallbackIndex += 1
            }
        }
    }
    val safeLineIdx = if (item.playLines.isEmpty()) 0 else selectedLineIndex.coerceIn(0, item.playLines.lastIndex)
    val activeLine = item.playLines.getOrNull(safeLineIdx)
    val activeEpisodes = activeLine?.episodes ?: emptyList()
    val displayEpisodes = remember(activeEpisodes, reverseOrder, epQuery) {
        val indexed = activeEpisodes.mapIndexed { idx, ep -> idx to ep }
        val filtered = if (epQuery.isBlank()) {
            indexed
        } else {
            val q = epQuery.trim().lowercase(Locale.US)
            indexed.filter { it.second.name.lowercase(Locale.US).contains(q) }
        }
        if (reverseOrder) filtered.reversed() else filtered
    }

    BackHandler(onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(30f)
            .background(Color.Black.copy(alpha = 0.50f))
            .statusBarsPadding()
            .navigationBarsPadding()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = StreamForgeLightColors.White,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
            shadowElevation = 10.dp,
            modifier = Modifier
                .fillMaxWidth(0.93f)
                .heightIn(max = 640.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {},
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 64.dp, height = 90.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(StreamForgeLightColors.Slate100)
                            .border(0.5.dp, StreamForgeLightColors.Slate200, RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (posterBmp != null) {
                            Image(
                                bitmap = posterBmp,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = StreamForgeIcons.Play,
                                contentDescription = null,
                                tint = StreamForgeLightColors.Slate400,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = item.title,
                                fontSize = 13.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = StreamForgeLightColors.Slate900,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 6.dp),
                            )
                            Surface(
                                color = StreamForgeLightColors.Slate100,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier
                                    .size(26.dp)
                                    .clickable { onDismiss() },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = StreamForgeIcons.Close,
                                        contentDescription = "关闭详情",
                                        tint = StreamForgeLightColors.Slate700,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (item.sourceSiteName.isNotBlank()) {
                                SmallTag(item.sourceSiteName, StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                            }
                            if (item.engineTag.isNotBlank()) {
                                SmallTag(item.engineTag, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate700, StreamForgeLightColors.Slate200)
                            }
                            if (item.score.isNotBlank()) {
                                SmallTag("★ ${item.score}", StreamForgeLightColors.Amber50, StreamForgeLightColors.Amber700, StreamForgeLightColors.Amber200)
                            }
                            val formattedRelease = if (Regex("^\\d{4}-\\d{2}-\\d{2}T").containsMatchIn(item.releaseDate)) {
                                item.releaseDate.take(10)
                            } else {
                                item.releaseDate
                            }
                            if (item.year.isNotBlank() && item.year != "0" && !formattedRelease.startsWith(item.year)) {
                                SmallTag(item.year, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate600, StreamForgeLightColors.Slate200)
                            }
                            if (formattedRelease.isNotBlank() && formattedRelease != item.year) {
                                SmallTag("发行 $formattedRelease", StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate700, StreamForgeLightColors.Slate200)
                            }
                            if (item.area.isNotBlank()) {
                                SmallTag(item.area, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate600, StreamForgeLightColors.Slate200)
                            }
                            if (item.typeName.isNotBlank() && !item.typeName.equals(item.engineTag, ignoreCase = true)) {
                                SmallTag(item.typeName, StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                            }
                            if (item.remarks.isNotBlank() && item.remarks != "点击查看详情与选集") {
                                SmallTag(item.remarks, StreamForgeLightColors.Emerald50, StreamForgeLightColors.Emerald700, StreamForgeLightColors.Emerald200)
                            }
                        }
                    }
                }

                HorizontalDivider(color = StreamForgeLightColors.Slate200)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                if (isEnriching) {
                    Text(
                        text = "正在极速拉取详情元数据、选集与自动解密流...",
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Blue700,
                    )
                }
                NativeVodExtraMetaSection(
                    item = item,
                    onItemUpdated = { updated -> item = updated },
                    onCopyText = { text -> onCopyStreamUrl(text) },
                )
                val hasMetaDirector = item.extraMeta.any { NativeVodMetaEngine.normalizeKey(it.rawKey) == "director" }
                val hasMetaCast = item.extraMeta.any { NativeVodMetaEngine.normalizeKey(it.rawKey) == "cast" }
                if (!hasMetaDirector && item.director.isNotBlank()) {
                    Text(
                        text = "导演：${item.director}",
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Slate700,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!hasMetaCast && item.actors.isNotBlank()) {
                    Text(
                        text = "主演：${item.actors}",
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Slate700,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.plot.isNotBlank()) {
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = "剧情简介",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Slate800,
                            )
                            Text(
                                text = item.plot,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                color = StreamForgeLightColors.Slate600,
                            )
                        }
                    }
                }

                val verifyState = streamVerifyRes
                if (verifyState != null) {
                    Surface(
                        color = if (verifyState.ok) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Rose50,
                        border = BorderStroke(
                            1.dp,
                            if (verifyState.ok) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Rose200,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = verifyState.message,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (verifyState.ok) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose700,
                            )
                            if (verifyState.codecHint.isNotBlank() || verifyState.firstSegmentBytes > 0) {
                                Text(
                                    text = buildString {
                                        if (verifyState.codecHint.isNotBlank()) append("编码 ${verifyState.codecHint} · ")
                                        if (verifyState.firstSegmentBytes > 0) append("首包 ${NativeStore.formatBytes(verifyState.firstSegmentBytes.toLong())}")
                                    },
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = StreamForgeLightColors.Slate600,
                                )
                            }
                        }
                    }
                }

                if (item.playLines.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        item.playLines.forEachIndexed { idx, line ->
                            val active = idx == safeLineIdx
                            Surface(
                                color = if (active) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate100,
                                border = BorderStroke(
                                    1.dp,
                                    if (active) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate200,
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable {
                                    selectedLineIndex = idx
                                    streamVerifyRes = null
                                },
                            ) {
                                Text(
                                    text = if (line.hasDirectStream) "${line.lineName}(${line.episodes.size})·直链" else "${line.lineName}(${line.episodes.size})",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (active) StreamForgeLightColors.White else StreamForgeLightColors.Slate700,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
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
                            text = "选集列表（共 ${activeEpisodes.size} 集）",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate800,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                color = StreamForgeLightColors.Slate100,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable { reverseOrder = !reverseOrder },
                            ) {
                                Text(
                                    text = if (reverseOrder) "倒序" else "正序",
                                    fontSize = 10.sp,
                                    color = StreamForgeLightColors.Slate700,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                            val firstEp = activeEpisodes.firstOrNull()
                            if (firstEp != null) {
                                Surface(
                                    color = StreamForgeLightColors.Emerald50,
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.clickable(enabled = !isVerifyingStream) {
                                        isVerifyingStream = true
                                        streamVerifyRes = null
                                        scope.launch {
                                            try {
                                                val res = withContext(Dispatchers.IO) {
                                                    val candidates = activeEpisodes.take(6)
                                                    val refUrl = item.detailUrl.ifBlank { item.sourceBaseUrl }
                                                    var bestFail: NativeStreamVerifyResult? = null
                                                    var foundOk: NativeStreamVerifyResult? = null
                                                    for (ep in candidates) {
                                                        if (NativeStore.isLikelyAdOrPreviewStreamUrl(ep.url) && candidates.size > 1) {
                                                            continue
                                                        }
                                                        val streamUrl = NativeStore.resolveEpisodeStreamUrl(
                                                            epUrl = ep.url,
                                                            referer = refUrl,
                                                            useProxy = useProxy,
                                                        ).ifBlank { ep.url }
                                                        val probed = NativeStore.verifyMediaStreamReal(
                                                            streamUrl = streamUrl,
                                                            referer = refUrl,
                                                            useProxy = useProxy,
                                                        )
                                                        if (probed.ok) {
                                                            foundOk = probed.copy(
                                                                message = if (candidates.size > 1) "${ep.name} · ${probed.message}" else probed.message,
                                                            )
                                                            break
                                                        }
                                                        if (bestFail == null) bestFail = probed
                                                    }
                                                    foundOk ?: bestFail?.let { fail ->
                                                        fail.copy(
                                                            message = if (candidates.size > 1) {
                                                                "已检测 ${candidates.size} 条均不可达（首条：${fail.message}）· 可点「原页」重新嗅探"
                                                            } else {
                                                                "${fail.message} · 可点「原页」重新嗅探"
                                                            },
                                                        )
                                                    } ?: NativeStreamVerifyResult(
                                                        ok = false,
                                                        streamUrl = firstEp.url,
                                                        message = "未找到可校验直链",
                                                    )
                                                }
                                                streamVerifyRes = res
                                            } finally {
                                                isVerifyingStream = false
                                            }
                                        }
                                    },
                                ) {
                                    Text(
                                        text = if (isVerifyingStream) "校验中..." else "真播校验",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = StreamForgeLightColors.Emerald700,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }

                    if (activeEpisodes.size > 16) {
                        CompactTextField(
                            value = epQuery,
                            onValueChange = { epQuery = it },
                            placeholder = "快速筛选集数（如 12 或 OVA）...",
                            leadingIcon = StreamForgeIcons.Search,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        displayEpisodes.take(120).forEach { (origIdx, ep) ->
                            Surface(
                                color = StreamForgeLightColors.White,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable {
                                    onPlayEpisode(item, ep, activeEpisodes, origIdx)
                                },
                            ) {
                                Text(
                                    text = ep.name,
                                    fontSize = 10.5.sp,
                                    color = StreamForgeLightColors.Blue700,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                } else if (!isEnriching) {
                    Text(
                        text = "当前未直接提取到选集，可点击下方「原页」用原生浏览器嗅探播放。",
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Slate500,
                    )
                }
                }

                HorizontalDivider(color = StreamForgeLightColors.Slate200)

                // Left-aligned action bar so bottom-right floating mini player never obstructs key buttons
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val firstEp = activeEpisodes.firstOrNull()
                    if (firstEp != null) {
                        Button(
                            onClick = { onPlayEpisode(item, firstEp, activeEpisodes, 0) },
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text("播放", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { onCopyStreamUrl(firstEp.url) },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text("复制链", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                        }
                    } else {
                        val pageUrl = item.detailUrl.ifBlank { item.sourceBaseUrl }
                        if (pageUrl.isNotBlank()) {
                            Button(
                                onClick = { onOpenBrowser(pageUrl) },
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(34.dp),
                            ) {
                                Text("原页嗅探", fontSize = 11.sp)
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { onToggleFavorite(item, activeEpisodes) },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isFavorite) StreamForgeLightColors.Amber200 else StreamForgeLightColors.Slate300,
                        ),
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text(
                            text = if (isFavorite) "★ 已藏" else "☆ 收藏",
                            fontSize = 11.sp,
                            color = if (isFavorite) StreamForgeLightColors.Amber700 else StreamForgeLightColors.Slate700,
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NativeVerifyQueueDialog(
    workspaceId: String,
    workspaceLabel: String,
    sites: List<NativeSiteItem>,
    globalProxyEnabled: Boolean,
    onDismiss: () -> Unit,
    onQueueCompleted: (NativeSiteVerifyQueueSummary) -> Unit,
    onPlaySampleStream: (NativeSiteVerifyQueueItem) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabledCount = remember(sites) { sites.count { it.enabled && it.baseUrl.isNotBlank() }.coerceAtMost(20) }
    var autoWriteBack by remember { mutableStateOf(true) }
    var running by remember { mutableStateOf(false) }
    var doneCount by remember { mutableStateOf(0) }
    var totalCount by remember { mutableStateOf(0) }
    var liveItems by remember { mutableStateOf<List<NativeSiteVerifyQueueItem>>(emptyList()) }
    var summary by remember { mutableStateOf<NativeSiteVerifyQueueSummary?>(null) }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "纯原生真流播校验队列",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
                Text(
                    text = "$workspaceLabel · 实测拉片 + 自动解密 + HLS/分片/容器魔数校验",
                    fontSize = 10.5.sp,
                    color = StreamForgeLightColors.Slate500,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "自动写回「实测可播」与 CMS 接口",
                        fontSize = 11.5.sp,
                        color = StreamForgeLightColors.Slate700,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = autoWriteBack,
                        onCheckedChange = { autoWriteBack = it },
                        enabled = !running,
                    )
                }

                if (running || totalCount > 0) {
                    val fraction = if (totalCount > 0) (doneCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f) else 0f
                    val sum = summary
                    Surface(
                        color = StreamForgeLightColors.Blue50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = if (running) {
                                    "正在并发真播校验：$doneCount / $totalCount..."
                                } else if (sum != null) {
                                    "实测可播 ${sum.playableCount}/${sum.totalSites} · CMS ${sum.cmsCount} · SSR/HTML ${sum.htmlSsrCount} · 耗时 ${sum.latencyMs}ms"
                                } else {
                                    "已校验 $doneCount / $totalCount"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Blue700,
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(StreamForgeLightColors.Slate200),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(fraction = fraction.coerceIn(0.03f, 1f))
                                        .fillMaxHeight()
                                        .background(
                                            if (running) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Emerald600
                                        ),
                                )
                            }
                        }
                    }
                }

                if (liveItems.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        liveItems.forEach { item ->
                            val sv = item.streamVerify
                            Surface(
                                color = if (item.ok) StreamForgeLightColors.Slate50 else StreamForgeLightColors.Rose50,
                                border = BorderStroke(
                                    1.dp,
                                    if (item.ok) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Rose200,
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = item.siteName,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = StreamForgeLightColors.Slate900,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = "${item.latencyMs}ms",
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (item.ok) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose700,
                                        )
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (item.statusLabel.isNotBlank()) {
                                            SmallTag(
                                                text = item.statusLabel,
                                                bg = if (item.ok) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Rose50,
                                                fg = if (item.ok) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose700,
                                                border = if (item.ok) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Rose200,
                                            )
                                        }
                                        if (item.engineTag.isNotBlank()) {
                                            SmallTag(
                                                text = item.engineTag,
                                                bg = StreamForgeLightColors.Violet50,
                                                fg = StreamForgeLightColors.Violet700,
                                                border = StreamForgeLightColors.Violet300,
                                            )
                                        }
                                        if (sv != null && sv.segmentCount > 0) {
                                            SmallTag(
                                                text = "${sv.segmentCount}片",
                                                bg = StreamForgeLightColors.Blue50,
                                                fg = StreamForgeLightColors.Blue700,
                                                border = StreamForgeLightColors.Blue200,
                                            )
                                        }
                                    }
                                    Text(
                                        text = item.message,
                                        fontSize = 10.5.sp,
                                        color = StreamForgeLightColors.Slate600,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (item.ok && item.sampleStreamUrl.isNotBlank()) {
                                        Button(
                                            onClick = { onPlaySampleStream(item) },
                                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                                            shape = RoundedCornerShape(6.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                            modifier = Modifier.height(26.dp),
                                        ) {
                                            Text("试播样本", fontSize = 10.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !running && enabledCount > 0,
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                shape = RoundedCornerShape(8.dp),
                onClick = {
                    running = true
                    doneCount = 0
                    totalCount = enabledCount
                    liveItems = emptyList()
                    summary = null
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            NativeStore.runRealPlaybackVerifyQueue(
                                context = context,
                                workspaceId = workspaceId,
                                sites = sites,
                                globalProxyEnabled = globalProxyEnabled,
                                autoWriteBack = autoWriteBack,
                                onProgress = { done, total, latest ->
                                    scope.launch {
                                        doneCount = done
                                        totalCount = total
                                        liveItems = liveItems + latest
                                    }
                                },
                            )
                        }
                        running = false
                        summary = res
                        liveItems = res.items
                        onQueueCompleted(res)
                    }
                },
            ) {
                Text(if (running) "校验中..." else "开始真播队列 ($enabledCount)", fontSize = 12.sp)
            }
        },
        dismissButton = {
            TextButton(
                enabled = !running,
                onClick = onDismiss,
            ) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

@Composable
private fun NativeAutoUpdateModal(
    result: NativeReleaseCheckResult,
    useProxy: Boolean,
    onDismiss: () -> Unit,
    onIgnoreVersion: (String) -> Unit,
    onOpenReleasePage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf(false) }
    var progressPct by remember { mutableStateOf(0) }
    var downloadedBytes by remember { mutableStateOf(0L) }
    var totalBytes by remember { mutableStateOf(-1L) }
    var downloadedApkFile by remember { mutableStateOf<File?>(null) }
    var alreadyCached by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf("") }

    LaunchedEffect(result.latestTag, result.expectedSha256) {
        if (result.latestTag.isNotBlank()) {
            val cached = withContext(Dispatchers.IO) {
                NativeStore.findValidCachedApkForRelease(
                    context = context,
                    versionTag = result.latestTag,
                    expectedSha256 = result.expectedSha256,
                    expectedCertSha256 = result.certSha256,
                )
            }
            if (cached != null) {
                downloadedApkFile = cached
                alreadyCached = true
                statusMsg = "已存在完整新版本安装包（${NativeStore.formatBytes(cached.length())}），无需重新下载"
            }
        }
    }

    fun triggerAutoInstall(apkFile: File) {
        NativeStore.launchApkInstaller(context, apkFile).onSuccess { status ->
            if (status == "NEED_PERMISSION") {
                statusMsg = "已跳转系统「允许安装未知应用」权限页，开启后返回点击「立即安装」"
                Toast.makeText(context, "请先授予「安装未知应用」权限", Toast.LENGTH_LONG).show()
            } else {
                statusMsg = "已唤起系统安装器（${apkFile.name}）"
            }
        }.onFailure { err ->
            statusMsg = err.message ?: "唤起安装器失败"
            Toast.makeText(context, statusMsg, Toast.LENGTH_LONG).show()
        }
    }

    fun startAutoDownload() {
        if (result.apkUrl.isBlank()) return
        downloading = true
        alreadyCached = false
        progressPct = 0
        downloadedBytes = 0L
        totalBytes = -1L
        statusMsg = ""
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                NativeStore.downloadApkWithProgress(
                    context = context,
                    downloadUrl = result.apkUrl,
                    versionTag = result.latestTag,
                    useProxy = useProxy,
                    expectedSha256 = result.expectedSha256,
                    expectedCertSha256 = result.certSha256,
                    onProgress = { dl, total ->
                        val pct = if (total > 0L) ((dl * 100L) / total).toInt().coerceIn(0, 100) else 0
                        scope.launch {
                            progressPct = pct
                            downloadedBytes = dl
                            totalBytes = total
                        }
                    },
                )
            }
            downloading = false
            res.onSuccess { file ->
                downloadedApkFile = file
                alreadyCached = false
                statusMsg = "下载完成（${NativeStore.formatBytes(file.length())}），正在调起安装器..."
                triggerAutoInstall(file)
            }.onFailure { err ->
                statusMsg = err.message ?: "下载失败"
                Toast.makeText(context, statusMsg, Toast.LENGTH_LONG).show()
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "发现新版本",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = StreamForgeLightColors.Slate900,
                    )
                    val pubDate = result.publishedAt.take(10)
                    if (pubDate.isNotBlank()) {
                        Text(
                            text = pubDate,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = StreamForgeLightColors.Slate500,
                        )
                    }
                }
                NativeVersionBadgesRow(
                    currentVersion = result.currentVersion,
                    latestTag = result.latestTag,
                    hasUpdate = true,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (downloading || downloadedApkFile != null || statusMsg.isNotBlank()) {
                    val readyOk = downloadedApkFile != null && !downloading
                    val barFrac = if (downloading) (progressPct / 100f).coerceIn(0.05f, 1f) else 1f
                    Surface(
                        color = if (readyOk) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Blue50,
                        border = BorderStroke(1.dp, if (readyOk) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Blue200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = if (downloading) {
                                    if (totalBytes > 0L) "正在下载 $progressPct% · ${NativeStore.formatBytes(downloadedBytes)} / ${NativeStore.formatBytes(totalBytes)}"
                                    else "正在下载安装包：$progressPct%"
                                } else statusMsg,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (readyOk) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Blue700,
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(StreamForgeLightColors.Slate200),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(fraction = barFrac)
                                        .fillMaxHeight()
                                        .background(if (readyOk) StreamForgeLightColors.Emerald600 else StreamForgeLightColors.Blue600),
                                )
                            }
                        }
                    }
                }
                if (result.buildCode > 0 || result.expectedSha256.isNotBlank() || result.certSha256.isNotBlank()) {
                    val meta = buildList {
                        if (result.buildCode > 0) add("build ${result.buildCode}")
                        if (result.expectedSha256.isNotBlank()) add("SHA-256 ${result.expectedSha256.take(10)}…")
                        if (result.certSha256.isNotBlank()) add("签名 ${result.certSha256.take(10)}…")
                    }.joinToString(" · ")
                    Text(
                        text = meta,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = StreamForgeLightColors.Emerald700,
                    )
                }
                if (result.body.isNotBlank()) {
                    val cleanNoteLines = remember(result.body) {
                        NativeStore.extractCleanReleaseNoteLines(result.body)
                    }
                    val displayNotes = if (cleanNoteLines.isNotEmpty()) {
                        cleanNoteLines.joinToString("\n")
                    } else {
                        result.body.take(1000)
                    }
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = displayNotes,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = StreamForgeLightColors.Slate700,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            val readyFile = downloadedApkFile
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (readyFile != null && readyFile.exists()) {
                    Button(
                        enabled = !downloading,
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                        shape = RoundedCornerShape(8.dp),
                        onClick = { triggerAutoInstall(readyFile) },
                        modifier = Modifier.fillMaxWidth().height(38.dp),
                    ) {
                        Text(
                            text = if (alreadyCached) "立即安装（已存在安装包）" else "立即安装",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else if (result.apkUrl.isNotBlank()) {
                    Button(
                        enabled = !downloading,
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        onClick = { startAutoDownload() },
                        modifier = Modifier.fillMaxWidth().height(38.dp),
                    ) {
                        Text(
                            text = if (downloading) "下载中 $progressPct%..." else "下载并更新 APK",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else if (result.htmlUrl.isNotBlank()) {
                    Button(
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        onClick = { onOpenReleasePage(result.htmlUrl) },
                        modifier = Modifier.fillMaxWidth().height(38.dp),
                    ) {
                        Text("前往下载", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(
                            enabled = !downloading,
                            onClick = { onIgnoreVersion(result.latestTag) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text("忽略此版", fontSize = 11.sp, color = StreamForgeLightColors.Slate500)
                        }
                        if (readyFile != null && readyFile.exists() && result.apkUrl.isNotBlank() && !downloading) {
                            TextButton(
                                onClick = {
                                    readyFile.delete()
                                    downloadedApkFile = null
                                    alreadyCached = false
                                    statusMsg = ""
                                    startAutoDownload()
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text("删除重下", fontSize = 11.sp, color = StreamForgeLightColors.Rose600)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (result.htmlUrl.isNotBlank()) {
                            TextButton(
                                enabled = !downloading,
                                onClick = { onOpenReleasePage(result.htmlUrl) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text("发布页", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                            }
                        }
                        OutlinedButton(
                            enabled = !downloading,
                            onClick = onDismiss,
                            shape = RoundedCornerShape(7.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Text("稍后", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                        }
                    }
                }
            }
        },
        dismissButton = null,
    )
}



@Composable
private fun NativeMemoryRuleEditorDialog(
    record: NativeMemoryItem,
    onDismiss: () -> Unit,
    onSaved: (NativeAppSnapshot) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var siteName by remember(record.host) { mutableStateOf(record.siteName) }
    var category by remember(record.host) { mutableStateOf(record.category) }
    var cmsApiUrl by remember(record.host) { mutableStateOf(record.rawJson.optString("cmsApiUrl", "")) }
    var searchTemplate by remember(record.host) { mutableStateOf(record.rawJson.optString("searchUrlTemplate", "")) }
    var notes by remember(record.host) { mutableStateOf(record.rawJson.optString("notes", "")) }
    var rulesJson by remember(record.host) {
        val rawRules = record.rawJson.opt("rules")
        mutableStateOf(
            when (rawRules) {
                is org.json.JSONObject -> rawRules.toString(2)
                is org.json.JSONArray -> rawRules.toString(2)
                else -> ""
            }
        )
    }
    var useProxy by remember(record.host) { mutableStateOf(record.useProxy) }
    var playableVerified by remember(record.host) { mutableStateOf(record.playableVerified) }
    var searchVerified by remember(record.host) { mutableStateOf(record.searchVerified) }
    var errorMsg by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("记忆库规则可视化编辑", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate900)
                Text(record.host, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = StreamForgeLightColors.Blue700)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                OutlinedTextField(
                    value = siteName,
                    onValueChange = { siteName = it },
                    label = { Text("站点名称", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it },
                    label = { Text("分类标签", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = cmsApiUrl,
                    onValueChange = { cmsApiUrl = it },
                    label = { Text("CMS API 地址（可选）", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = searchTemplate,
                    onValueChange = { searchTemplate = it },
                    label = { Text("搜索 URL 模板（含 {q} 占位符）", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("备注", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = rulesJson,
                    onValueChange = {
                        rulesJson = it
                        errorMsg = ""
                    },
                    label = { Text("提取规则 JSON（selectors / regex）", fontSize = 11.sp) },
                    minLines = 3,
                    maxLines = 6,
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("默认走 SOCKS5 代理", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    Switch(checked = useProxy, onCheckedChange = { useProxy = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("标记实测可播 / 可搜", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = playableVerified, onCheckedChange = { playableVerified = it })
                        Switch(checked = searchVerified, onCheckedChange = { searchVerified = it })
                    }
                }
                if (errorMsg.isNotBlank()) {
                    Text(errorMsg, fontSize = 11.sp, color = StreamForgeLightColors.Rose600)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !saving,
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                shape = RoundedCornerShape(8.dp),
                onClick = {
                    saving = true
                    errorMsg = ""
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            NativeStore.updateMemoryRecord(
                                context = context,
                                host = record.host,
                                siteName = siteName,
                                category = category,
                                cmsApiUrl = cmsApiUrl,
                                searchTemplate = searchTemplate,
                                notes = notes,
                                rulesJson = rulesJson,
                                useProxy = useProxy,
                                playableVerified = playableVerified,
                                searchVerified = searchVerified,
                            )
                        }
                        saving = false
                        res.onSuccess { updated -> onSaved(updated) }
                            .onFailure { err -> errorMsg = err.message ?: "保存失败" }
                    }
                },
            ) {
                Text(if (saving) "保存中..." else "保存规则", fontSize = 12.sp)
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) {
                Text("取消", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

private val LOG_SEMANTIC_TOKEN_REGEX = Regex(
    "(https?://[^\\s,;)）\"'<>]+)|(\\[(?:大脑决策|ERROR|ERR|WARN|WARNING|INFO|DEBUG|线路[^\\]]*|[^\\]\\n]{1,18})\\])|(HTTP\\s+[1-5]\\d\\d)|(\\b(?:E_ADBLOCK|CAPTCHA|Cloudflare|Turnstile|WebView|Playwright|CSRF|Cookie|Referer|m3u8|mp4|hls|JSON|HTML|RSS|POST|GET|WAF|api/proxy\\.php)\\b)|(请求失败|解析失败|抓取失败|验证失败|未能从响应中解析|返回空内容|无法播放|无法解析|失败|错误|异常|未通过|SyntaxError|TypeError|NetworkError)|(验证码|反爬|反广告|人机验证|门禁|拦截|超时|跳过|降级|回退|重试|无结果|疑似)|(精确匹配|重试成功|已自动修正|已成功通过|已自动同步|已自动获取|命中|通过|成功|已获取|已解析|已验证)",
    RegexOption.IGNORE_CASE,
)

private fun buildHighlightedLogAnnotatedString(
    message: String,
    searchQuery: String,
): AnnotatedString {
    if (message.isEmpty()) return AnnotatedString("")
    return buildAnnotatedString {
        append(message)
        LOG_SEMANTIC_TOKEN_REGEX.findAll(message).forEach { m ->
            val color = when {
                m.groupValues[1].isNotEmpty() -> StreamForgeLightColors.Blue700
                m.groupValues[2].isNotEmpty() -> StreamForgeLightColors.Slate700
                m.groupValues[3].isNotEmpty() -> {
                    val codeStr = m.groupValues[3]
                    when {
                        codeStr.contains(" 5") || codeStr.contains(" 404") -> StreamForgeLightColors.Rose700
                        codeStr.contains(" 4") || codeStr.contains(" 3") -> StreamForgeLightColors.Amber700
                        else -> StreamForgeLightColors.Emerald700
                    }
                }
                m.groupValues[4].isNotEmpty() -> StreamForgeLightColors.Violet700
                m.groupValues[5].isNotEmpty() -> StreamForgeLightColors.Rose700
                m.groupValues[6].isNotEmpty() -> StreamForgeLightColors.Amber700
                m.groupValues[7].isNotEmpty() -> StreamForgeLightColors.Emerald700
                else -> StreamForgeLightColors.Slate800
            }
            val weight = if (m.groupValues[2].isNotEmpty() || m.groupValues[3].isNotEmpty() || m.groupValues[5].isNotEmpty()) {
                FontWeight.SemiBold
            } else {
                FontWeight.Normal
            }
            addStyle(
                style = SpanStyle(color = color, fontWeight = weight),
                start = m.range.first,
                end = m.range.last + 1,
            )
        }
        val needle = searchQuery.trim()
        if (needle.isNotEmpty()) {
            val lowerMsg = message.lowercase(Locale.US)
            val lowerNeedle = needle.lowercase(Locale.US)
            var idx = lowerMsg.indexOf(lowerNeedle, 0)
            while (idx >= 0) {
                addStyle(
                    style = SpanStyle(
                        background = StreamForgeLightColors.Amber200,
                        color = StreamForgeLightColors.Slate800,
                        fontWeight = FontWeight.Bold,
                    ),
                    start = idx,
                    end = (idx + needle.length).coerceAtMost(message.length),
                )
                idx = lowerMsg.indexOf(lowerNeedle, idx + needle.length)
            }
        }
    }
}
