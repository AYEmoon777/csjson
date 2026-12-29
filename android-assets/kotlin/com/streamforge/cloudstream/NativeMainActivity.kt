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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private enum class NativeTab(val label: String) {
    EXTRACTOR("提取工坊"),
    MEMORY("记忆库"),
    REPO("仓库"),
    GITHUB("GitHub"),
}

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
        applyLightSystemBars(this)
        CrashLogManager.install(this)
        ProxyRouter.init(this)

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
                            putExtra("url", target)
                        }
                        startActivity(intent)
                    },
                    onOpenNativeAsrPanel = {
                        val intent = Intent(this, NativeAsrControlActivity::class.java)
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
    onOpenNativeAsrPanel: () -> Unit,
    onBackToWebShell: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var snapshot by remember { mutableStateOf(NativeStore.getCachedSnapshot() ?: emptySnapshot()) }
    var prefilledQuickUrl by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var activeTab by remember { mutableStateOf(NativeTab.EXTRACTOR) }
    var showProxyDialog by remember { mutableStateOf(false) }
    var showCrashLogsDialog by remember { mutableStateOf(false) }
    var showDebugLogsDialog by remember { mutableStateOf(false) }
    var showAddSiteDialog by remember { mutableStateOf(false) }
    var showAddWorkspaceDialog by remember { mutableStateOf(false) }
    var crashLogsTick by remember { mutableStateOf(0) }
    var posterCacheTick by remember { mutableStateOf(0) }
    var isCheckingRelease by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    var showClearMemoryConfirm by remember { mutableStateOf(false) }
    var editingSitePair by remember { mutableStateOf<Pair<String, NativeSiteItem>?>(null) }
    var editingWorkspace by remember { mutableStateOf<NativeWorkspaceItem?>(null) }
    var editingHistoryKey by remember { mutableStateOf<String?>(null) }
    var isProbingUrl by remember { mutableStateOf(false) }
    var probeResult by remember { mutableStateOf<NativeProbeResult?>(null) }
    var vodSearchSite by remember { mutableStateOf<NativeSiteItem?>(null) }
    var showAggregateSearchDialog by remember { mutableStateOf(false) }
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
    var statusBanner by remember { mutableStateOf<String?>(null) }

    var activePlaybackHistoryKey by remember { mutableStateOf<String?>(null) }
    var activePlaybackDurationMs by remember { mutableStateOf(0L) }
    var playerPrefs by remember { mutableStateOf(NativePlayerPrefs()) }
    var playlistSummaryMap by remember { mutableStateOf<Map<String, Pair<Int, Int>>>(emptyMap()) }
    var favorites by remember { mutableStateOf<List<NativeFavoriteItem>>(emptyList()) }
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
        intent.putExtra(NativeComposePlayerActivity.EXTRA_ASR_LANGUAGE, prefs.asrLanguage)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_VAD_MODE, prefs.vadMode)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_SYNC_OFFSET_MS, prefs.syncOffsetMs)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_PLAYBACK_SPEED, prefs.playbackSpeed)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_ASPECT_MODE, prefs.aspectMode)
        intent.putExtra(NativeComposePlayerActivity.EXTRA_INTRO_SKIP_SEC, prefs.introSkipSec)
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
        if (loaded.updateRepo.isNotBlank()) {
            val autoUpdate = withContext(Dispatchers.IO) {
                try {
                    val curVer = CrashLogManager.getAppVersion(context).ifBlank { "1.0.0" }
                    val res = NativeStore.checkLatestGitHubRelease(
                        rawRepo = loaded.updateRepo,
                        currentVersion = curVer,
                        useProxy = loaded.proxyConfig.enabled,
                    )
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
                    }
                }
            }
        }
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
    ) {
        val cleanStream = streamUrl.trim()
        if (cleanStream.isEmpty()) {
            Toast.makeText(context, "无效的播放链接", Toast.LENGTH_SHORT).show()
        } else {
            scope.launch {
                val (histKey, updatedSnap, nextPMap) = withContext(Dispatchers.IO) {
                    val rec = NativeStore.recordNativeWatchHistory(
                        context = context,
                        title = title,
                        siteName = siteName,
                        pageUrl = pageUrl,
                        streamUrl = cleanStream,
                        posterUrl = posterUrl,
                        episodeLabel = episodeLabel,
                        isHls = isHls,
                        useProxy = useProxy,
                    )
                    if (playlistJson.isNotBlank()) {
                        NativeStore.saveHistoryPlaylist(
                            context = context,
                            historyKey = rec.first,
                            playlistJson = playlistJson,
                            episodeIndex = episodeIndex,
                            baseTitle = title,
                        )
                    }
                    Triple(rec.first, rec.second, NativeStore.getSavedPlaylistSummaryMap(context))
                }
                snapshot = updatedSnap
                playlistSummaryMap = nextPMap
                val savedItem = updatedSnap.watchHistory.firstOrNull { it.key == histKey }
                activePlaybackHistoryKey = histKey
                activePlaybackDurationMs = ((savedItem?.durationSeconds ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val headersJson = savedItem?.let { NativeStore.buildHeadersJson(it) } ?: ""
                val displayTitle = if (episodeLabel.isNotBlank()) "$title · $episodeLabel" else title
                val intent = Intent(context, NativeComposePlayerActivity::class.java).apply {
                    putExtra(NativeComposePlayerActivity.EXTRA_URL, cleanStream)
                    putExtra(NativeComposePlayerActivity.EXTRA_TITLE, displayTitle.ifBlank { "原生播放" })
                    putExtra(NativeComposePlayerActivity.EXTRA_BASE_TITLE, title.ifBlank { "原生播放" })
                    putExtra(NativeComposePlayerActivity.EXTRA_IS_HLS, isHls)
                    if (playlistJson.isNotBlank()) {
                        putExtra(NativeComposePlayerActivity.EXTRA_PLAYLIST_JSON, playlistJson)
                        putExtra(NativeComposePlayerActivity.EXTRA_EPISODE_INDEX, episodeIndex)
                    }
                    putExtra(
                        NativeComposePlayerActivity.EXTRA_START_POSITION_MS,
                        ((savedItem?.currentTimeSeconds ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L),
                    )
                    if (headersJson.isNotBlank()) {
                        putExtra(NativeComposePlayerActivity.EXTRA_HEADERS_JSON, headersJson)
                    }
                    applyPlayerPrefs(this, playerPrefs)
                }
                playerLauncher.launch(intent)
            }
        }
    }

    fun resumeHistoryItem(item: NativeWatchHistoryItem) {
        if (item.streamUrl.isNotBlank()) {
            scope.launch {
                val savedPlaylist = withContext(Dispatchers.IO) {
                    NativeStore.getHistoryPlaylist(context, item.key)
                }
                activePlaybackHistoryKey = item.key
                activePlaybackDurationMs = (item.durationSeconds * 1000.0).toLong().coerceAtLeast(0L)
                val headersJson = NativeStore.buildHeadersJson(item)
                val baseTitle = savedPlaylist?.baseTitle?.ifBlank { item.title } ?: item.title
                val displayTitle = if (item.episodeLabel.isNotBlank() && !item.title.contains(item.episodeLabel)) {
                    "${baseTitle} · ${item.episodeLabel}"
                } else {
                    item.title
                }
                val intent = Intent(context, NativeComposePlayerActivity::class.java).apply {
                    putExtra(NativeComposePlayerActivity.EXTRA_URL, item.streamUrl)
                    putExtra(NativeComposePlayerActivity.EXTRA_TITLE, displayTitle.ifBlank { "原生播放" })
                    putExtra(NativeComposePlayerActivity.EXTRA_BASE_TITLE, baseTitle.ifBlank { "原生播放" })
                    putExtra(NativeComposePlayerActivity.EXTRA_IS_HLS, item.isHls)
                    if (savedPlaylist != null && savedPlaylist.playlistJson.isNotBlank()) {
                        putExtra(NativeComposePlayerActivity.EXTRA_PLAYLIST_JSON, savedPlaylist.playlistJson)
                        putExtra(NativeComposePlayerActivity.EXTRA_EPISODE_INDEX, savedPlaylist.episodeIndex)
                    }
                    putExtra(
                        NativeComposePlayerActivity.EXTRA_START_POSITION_MS,
                        (item.currentTimeSeconds * 1000.0).toLong().coerceAtLeast(0L),
                    )
                    if (headersJson.isNotEmpty()) {
                        putExtra(NativeComposePlayerActivity.EXTRA_HEADERS_JSON, headersJson)
                    }
                    applyPlayerPrefs(this, playerPrefs)
                }
                playerLauncher.launch(intent)
            }
        } else if (item.pageUrl.isNotBlank()) {
            onOpenInAppBrowser(item.pageUrl)
        } else if (item.detailUrl.isNotBlank()) {
            onOpenInAppBrowser(item.detailUrl)
        } else {
            Toast.makeText(context, "当前记录暂无可播放地址", Toast.LENGTH_SHORT).show()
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
                activePlaybackHistoryKey = item.key
                activePlaybackDurationMs = 0L
                val headersJson = NativeStore.buildHeadersJson(item)
                val baseTitle = savedPlaylist.baseTitle.ifBlank { item.title }
                val intent = Intent(context, NativeComposePlayerActivity::class.java).apply {
                    putExtra(NativeComposePlayerActivity.EXTRA_URL, nextUrl)
                    putExtra(NativeComposePlayerActivity.EXTRA_TITLE, "$baseTitle · $nextName")
                    putExtra(NativeComposePlayerActivity.EXTRA_BASE_TITLE, baseTitle.ifBlank { "原生播放" })
                    putExtra(NativeComposePlayerActivity.EXTRA_IS_HLS, nextIsHls)
                    putExtra(NativeComposePlayerActivity.EXTRA_PLAYLIST_JSON, savedPlaylist.playlistJson)
                    putExtra(NativeComposePlayerActivity.EXTRA_EPISODE_INDEX, nextIdx)
                    putExtra(NativeComposePlayerActivity.EXTRA_START_POSITION_MS, 0L)
                    if (headersJson.isNotEmpty()) {
                        putExtra(NativeComposePlayerActivity.EXTRA_HEADERS_JSON, headersJson)
                    }
                    applyPlayerPrefs(this, playerPrefs)
                }
                playerLauncher.launch(intent)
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

    Scaffold(
        containerColor = StreamForgeLightColors.Slate50,
        topBar = {
            NativeTopBar(
                activeTab = activeTab,
                onSelectTab = { activeTab = it },
                proxyConfig = snapshot.proxyConfig,
                historyCount = snapshot.watchHistory.size,
                canBackup = canBackup,
                onOpenProxy = { showProxyDialog = true },
                onOpenRestore = { restoreLauncher.launch(arrayOf("application/json", "*/*")) },
                onExportBackup = { backupLauncher.launch("cloudstream-forge-backup.json") },
            )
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
                NativeTab.EXTRACTOR -> NativeExtractorScreen(
                    snapshot = snapshot,
                    playlistSummaryMap = playlistSummaryMap,
                    prefilledQuickUrl = prefilledQuickUrl,
                    onConsumePrefilledUrl = { prefilledQuickUrl = null },
                    isProbingUrl = isProbingUrl,
                    onResumeHistory = { item -> resumeHistoryItem(item) },
                    onPlayNextHistoryEpisode = { item -> playNextHistoryEpisode(item) },
                    onSelectWorkspace = { wsId ->
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                NativeStore.setActiveWorkspace(context, wsId)
                            }
                            snapshot = updated
                        }
                    },
                    onOpenBrowser = onOpenInAppBrowser,
                    onPlayDirectUrl = { directUrl ->
                        val clean = directUrl.trim()
                        val isHls = NativeStore.isHlsStreamUrl(clean)
                        launchPlayerWithHistory(
                            clean.substringAfterLast('/').substringBefore('?').ifBlank { "直链播放" },
                            "直链播放",
                            clean,
                            clean,
                            "",
                            "",
                            isHls,
                            snapshot.proxyConfig.enabled,
                        )
                    },
                    onSearchVod = { site ->
                        vodSearchSite = site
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
                    onOpenAsrPanel = onOpenNativeAsrPanel,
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
                )

                NativeTab.MEMORY -> NativeMemoryAndHistoryScreen(
                    snapshot = snapshot,
                    playlistSummaryMap = playlistSummaryMap,
                    favorites = favorites,
                    favoriteKeySet = favoriteKeySet,
                    onResumeHistory = { item -> resumeHistoryItem(item) },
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
                            onOpenInAppBrowser(fav.baseUrl)
                        } else {
                            Toast.makeText(context, "该收藏暂无直连播放地址", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onOpenFavoriteSite = { fav ->
                        if (fav.baseUrl.isNotBlank()) {
                            onOpenInAppBrowser(fav.baseUrl)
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
                        onOpenInAppBrowser("https://$host")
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
                    onExportZip = { ws ->
                        scope.launch {
                            val zipBytes = withContext(Dispatchers.IO) {
                                NativeStore.exportWorkspaceZipBytes(ws)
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
                        if (publishingWorkspaceId == null) {
                            publishingWorkspaceId = ws.id
                            scope.launch {
                                try {
                                    val res = withContext(Dispatchers.IO) {
                                        NativeStore.publishWorkspaceToGitHub(
                                            context = context,
                                            workspace = ws,
                                            useProxy = snapshot.proxyConfig.enabled,
                                        )
                                    }
                                    cloudSyncStatus = res.ok to res.message
                                    statusBanner = res.message
                                    if (res.ok) cloudSyncTick++
                                    Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                                } finally {
                                    publishingWorkspaceId = null
                                }
                            }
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
                    onOpenAsrPanel = onOpenNativeAsrPanel,
                    onOpenCrashLogs = { showCrashLogsDialog = true },
                    onOpenDebugLogs = { showDebugLogsDialog = true },
                    onClearPosterCache = {
                        scope.launch {
                            val deleted = withContext(Dispatchers.IO) {
                                NativePosterLoader.clearAllCaches(context)
                            }
                            posterCacheTick++
                            Toast.makeText(context, "已清理海报缓存（$deleted 个文件）", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onExportBackup = { backupLauncher.launch("cloudstream-forge-backup.json") },
                    onOpenRestore = { restoreLauncher.launch(arrayOf("application/json", "*/*")) },
                    onOpenSelectiveBackup = { showSelectiveBackupDialog = true },
                    onOpenKeystoreGenerator = { showKeystoreDialog = true },
                    onOpenGestureMemory = { showGestureMemoryDialog = true },
                    onOpenSmartBrain = { showSmartBrainDialog = true },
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
                                        NativeStore.checkLatestGitHubRelease(
                                            rawRepo = repoText,
                                            currentVersion = versionText,
                                            useProxy = snapshot.proxyConfig.enabled,
                                        )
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

    if (showProxyDialog) {
        NativeProxySettingsDialog(
            initial = snapshot.proxyConfig,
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
    if (sitePair != null) {
        val (wsId, site) = sitePair
        val otherWorkspaces = snapshot.workspaces.filter { it.id != wsId }
        NativeSiteManageDialog(
            site = site,
            otherWorkspaces = otherWorkspaces,
            onDismiss = { editingSitePair = null },
            onOpenBrowser = {
                editingSitePair = null
                onOpenInAppBrowser(site.baseUrl)
            },
            onSearchVod = {
                editingSitePair = null
                vodSearchSite = site
            },
            onSaveDetails = { newName, newUrl ->
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.updateSiteDetails(context, wsId, site.id, newName, newUrl)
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

    if (editingHistoryItem != null) {
        NativeHistoryManageDialog(
            item = editingHistoryItem,
            tagColorMap = snapshot.tagColorMap,
            onDismiss = { editingHistoryKey = null },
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
            onCopyStreamUrl = {
                copyPlainText(context, "流地址", editingHistoryItem.streamUrl)
            },
            onOpenPage = { url ->
                editingHistoryKey = null
                onOpenInAppBrowser(url)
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
    if (probeRes != null) {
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
                probeResult = null
                onOpenInAppBrowser(url)
            },
            onCopyM3u8 = { m3u8Url ->
                copyPlainText(context, "HLS 链接", m3u8Url)
            },
            onPlayM3u8 = { m3u8Url, title ->
                val srcUrl = probeRes.finalUrl.ifBlank { probeRes.url }
                probeResult = null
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

    val searchTargetSite = vodSearchSite
    val activeWsForSearch = snapshot.activeWorkspace
    if (searchTargetSite != null || (showAggregateSearchDialog && activeWsForSearch != null)) {
        val isAggregateMode = searchTargetSite == null
        val targetWsId = activeWsForSearch?.id ?: ""
        NativeVodSearchDialog(
            site = searchTargetSite,
            sites = activeWsForSearch?.sites ?: emptyList(),
            globalProxyEnabled = snapshot.proxyConfig.enabled,
            favoriteKeySet = favoriteKeySet,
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
                vodSearchSite = null
                showAggregateSearchDialog = false
            },
            onOpenBrowser = { url ->
                vodSearchSite = null
                showAggregateSearchDialog = false
                onOpenInAppBrowser(url)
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
                val playlistJson = NativeStore.buildPlaylistJson(lineEpisodes)
                vodSearchSite = null
                showAggregateSearchDialog = false
                if (NativeStore.isDirectMediaUrl(episode.url)) {
                    launchPlayerWithHistory(
                        item.title,
                        item.sourceSiteName,
                        item.sourceBaseUrl,
                        episode.url,
                        item.posterUrl,
                        episode.name,
                        episode.isHls,
                        proxyForPlay,
                        playlistJson,
                        epIndex,
                    )
                } else {
                    Toast.makeText(context, "正在自动解密解析播放流...", Toast.LENGTH_SHORT).show()
                    scope.launch {
                        val resolved = withContext(Dispatchers.IO) {
                            NativeStore.resolveEpisodeStreamUrl(
                                epUrl = episode.url,
                                referer = item.detailUrl.ifBlank { item.sourceBaseUrl },
                                useProxy = proxyForPlay,
                            )
                        }
                        if (resolved.isNotBlank() && NativeStore.isDirectMediaUrl(resolved)) {
                            launchPlayerWithHistory(
                                item.title,
                                item.sourceSiteName,
                                item.sourceBaseUrl,
                                resolved,
                                item.posterUrl,
                                episode.name,
                                NativeStore.isHlsStreamUrl(resolved),
                                proxyForPlay,
                                playlistJson,
                                epIndex,
                            )
                        } else {
                            Toast.makeText(context, "未发现直链，已转原生浏览器嗅探", Toast.LENGTH_SHORT).show()
                            onOpenInAppBrowser(episode.url)
                        }
                    }
                }
            },
        )
    }

    val detailTarget = detailVodPair
    if (detailTarget != null) {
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
                detailVodPair = null
                vodSearchSite = null
                showAggregateSearchDialog = false
                onOpenInAppBrowser(url)
            },
            onPlayEpisode = { latestItem, episode, lineEpisodes, epIndex ->
                val playlistJson = NativeStore.buildPlaylistJson(lineEpisodes)
                detailVodPair = null
                vodSearchSite = null
                showAggregateSearchDialog = false
                if (NativeStore.isDirectMediaUrl(episode.url)) {
                    launchPlayerWithHistory(
                        latestItem.title,
                        latestItem.sourceSiteName,
                        latestItem.sourceBaseUrl,
                        episode.url,
                        latestItem.posterUrl,
                        episode.name,
                        episode.isHls,
                        detailUseProxy,
                        playlistJson,
                        epIndex,
                    )
                } else {
                    Toast.makeText(context, "正在自动解密解析播放流...", Toast.LENGTH_SHORT).show()
                    scope.launch {
                        val resolved = withContext(Dispatchers.IO) {
                            NativeStore.resolveEpisodeStreamUrl(
                                epUrl = episode.url,
                                referer = latestItem.detailUrl.ifBlank { latestItem.sourceBaseUrl },
                                useProxy = detailUseProxy,
                            )
                        }
                        if (resolved.isNotBlank() && NativeStore.isDirectMediaUrl(resolved)) {
                            launchPlayerWithHistory(
                                latestItem.title,
                                latestItem.sourceSiteName,
                                latestItem.sourceBaseUrl,
                                resolved,
                                latestItem.posterUrl,
                                episode.name,
                                NativeStore.isHlsStreamUrl(resolved),
                                detailUseProxy,
                                playlistJson,
                                epIndex,
                            )
                        } else {
                            Toast.makeText(context, "未发现直链，已转原生浏览器嗅探", Toast.LENGTH_SHORT).show()
                            onOpenInAppBrowser(episode.url)
                        }
                    }
                }
            },
        )
    }

    if (showVerifyQueueDialog && activeWsForSearch != null) {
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
                showVerifyQueueDialog = false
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
        val activeWsId = snapshot.activeWorkspace?.id ?: ""
        NativeImportSourcesDialog(
            workspaceLabel = snapshot.activeWorkspace?.label ?: "综合影视",
            globalProxyEnabled = snapshot.proxyConfig.enabled,
            onDismiss = { showImportSourcesDialog = false },
            onImport = { rawInput, useProxy, onDone ->
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.importSitesFromUrlOrJson(
                            context = context,
                            targetWorkspaceId = activeWsId,
                            rawInput = rawInput,
                            useProxy = useProxy,
                        )
                    }
                    if (res.ok && res.snapshot != null) {
                        snapshot = res.snapshot
                        statusBanner = res.message
                    }
                    onDone(res)
                }
            },
        )
    }

    if (showBatchProbeDialog && activeWsForSearch != null) {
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
                showBatchProbeDialog = false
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
        NativeSelectiveBackupDialog(
            snapshot = snapshot,
            favoritesCount = favorites.size,
            onDismiss = { showSelectiveBackupDialog = false },
            onRestored = { msg ->
                scope.launch {
                    val (reloaded, nextFavs, nextPrefs) = withContext(Dispatchers.IO) {
                        Triple(
                            NativeStore.loadSnapshot(context, forceReload = true),
                            NativeStore.getFavorites(context),
                            NativeStore.getPlayerPrefs(context),
                        )
                    }
                    snapshot = reloaded
                    favorites = nextFavs
                    playerPrefs = nextPrefs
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
        NativeKeystoreGeneratorDialog(
            onDismiss = { showKeystoreDialog = false },
        )
    }

    if (showGestureMemoryDialog) {
        NativeGestureMemoryDialog(
            onDismiss = { showGestureMemoryDialog = false },
        )
    }

    if (showSmartBrainDialog) {
        NativeSmartBrainDialog(
            activeWorkspaceId = snapshot.activeWorkspaceId,
            onDismiss = { showSmartBrainDialog = false },
            onOptimized = { msg, updated ->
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

    if (showAutoPipelineDialog) {
        val activeWsForPipeline = snapshot.activeWorkspace
        NativeAutoPipelineDialog(
            initialUrl = autoPipelineInitialUrl,
            workspaceId = activeWsForPipeline?.id ?: "",
            workspaceLabel = activeWsForPipeline?.label ?: "综合影视",
            globalProxyEnabled = snapshot.proxyConfig.enabled,
            onDismiss = { showAutoPipelineDialog = false },
            onPipelineCompleted = { summary ->
                if (summary.snapshot != null) {
                    snapshot = summary.snapshot
                }
                statusBanner = "自动流水线完成：提取 ${summary.extractedCount}/${summary.totalUrls} · 入库 ${summary.addedToWorkspaceCount} · 记忆 ${summary.memorySavedCount}"
            },
            onPlayDetectedStream = { streamUrl, title, pageUrl ->
                showAutoPipelineDialog = false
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
            onOpenBrowser = { url ->
                showAutoPipelineDialog = false
                onOpenInAppBrowser(url)
            },
        )
    }

    val cgWs = codegenWorkspace
    if (cgWs != null) {
        NativeProviderCodegenDialog(
            workspace = cgWs,
            onDismiss = { codegenWorkspace = null },
            onCopyCode = { fileName, code ->
                copyPlainText(context, fileName, code)
            },
            onSaveKotlinFile = { fileName, code ->
                pendingExportJson = code
                exportJsonLauncher.launch(fileName)
            },
            onExportWorkspaceZip = { ws ->
                codegenWorkspace = null
                scope.launch {
                    val zipBytes = withContext(Dispatchers.IO) {
                        NativeStore.exportWorkspaceZipBytes(ws)
                    }
                    pendingExportZipBytes = zipBytes
                    val safeSlug = ws.id.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').ifBlank { "workspace" }
                    exportZipLauncher.launch("cloudstream-repo-$safeSlug.zip")
                }
            },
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
    onOpenProxy: () -> Unit,
    onOpenRestore: () -> Unit,
    onExportBackup: () -> Unit,
) {
    Surface(color = StreamForgeLightColors.White) {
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
                    Image(
                        painter = painterResource(id = R.drawable.app_icon_mark),
                        contentDescription = "云流源工坊",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(6.dp)),
                    )
                    Text(
                        text = "云流源工坊",
                        fontSize = 15.sp,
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
                    Surface(
                        color = if (proxyConfig.enabled) StreamForgeLightColors.Violet50 else StreamForgeLightColors.White,
                        border = BorderStroke(
                            1.dp,
                            if (proxyConfig.enabled) StreamForgeLightColors.Violet300 else StreamForgeLightColors.Slate300,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onOpenProxy() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (proxyConfig.enabled) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(StreamForgeLightColors.Violet600)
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
                                fontSize = 12.sp,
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
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Upload,
                                contentDescription = "恢复",
                                tint = StreamForgeLightColors.Slate700,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "恢复",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Slate700,
                                maxLines = 1,
                            )
                        }
                    }

                    Surface(
                        color = if (canBackup) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable(enabled = canBackup) { onExportBackup() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Download,
                                contentDescription = "备份",
                                tint = if (canBackup) StreamForgeLightColors.White else StreamForgeLightColors.Slate500,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "备份",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (canBackup) StreamForgeLightColors.White else StreamForgeLightColors.Slate500,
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
                    .background(StreamForgeLightColors.White)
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
                                fontWeight = FontWeight.Medium,
                                color = if (active) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate600,
                                maxLines = 1,
                            )
                            if (tab == NativeTab.MEMORY && historyCount > 0) {
                                Text(
                                    text = if (historyCount > 99) "99+" else historyCount.toString(),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = StreamForgeLightColors.Slate400,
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
                                    .width(44.dp)
                                    .height(2.dp)
                                    .background(StreamForgeLightColors.Blue600)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = StreamForgeLightColors.Slate200)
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
                                onClick = onOpenRestore,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.height(36.dp),
                            ) {
                                Icon(
                                    imageVector = StreamForgeIcons.Upload,
                                    contentDescription = null,
                                    tint = StreamForgeLightColors.Slate700,
                                    modifier = Modifier.size(13.5.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("恢复备份", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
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
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                                    if (site.useProxy) {
                                        SmallTag("代理", StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                                    }
                                    if (site.playableVerified) {
                                        SmallTag("已验证", StreamForgeLightColors.Emerald50, StreamForgeLightColors.Emerald700, StreamForgeLightColors.Emerald200)
                                    }
                                    if (site.cmsApiUrl.isNotBlank()) {
                                        SmallTag("CMS", StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                                    }
                                }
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
    onDeleteMemory: (String) -> Unit,
    onRequestClearMemory: () -> Unit,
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
    var mode by remember { mutableStateOf(0) } // 0=history, 1=favorites, 2=memory
    var historyQuery by remember { mutableStateOf("") }
    var historyStatusFilter by remember { mutableStateOf(0) } // 0=all, 1=in_progress, 2=completed, 3=hls, 4=playlist
    var historySortMode by remember { mutableStateOf(0) } // 0=recent, 1=progress, 2=title
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var bulkSelectMode by remember { mutableStateOf(false) }
    var selectedHistoryKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchTagDialog by remember { mutableStateOf(false) }
    var batchTagInput by remember { mutableStateOf("") }
    var favQuery by remember { mutableStateOf("") }
    var favSortMode by remember { mutableStateOf(0) } // 0=recent, 1=title, 2=episodes
    var memoryQuery by remember { mutableStateOf("") }
    var memoryFilter by remember { mutableStateOf(0) } // 0=all, 1=playable, 2=proxy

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

    val filteredHistory by remember(snapshot.watchHistory, historyQuery, historyStatusFilter, historySortMode, selectedTag, playlistSummaryMap) {
        derivedStateOf {
            val q = historyQuery.trim().lowercase(Locale.US)
            val tagKey = selectedTag?.trim() ?: ""
            val baseList = if (q.isEmpty() && historyStatusFilter == 0 && tagKey.isEmpty()) {
                snapshot.watchHistory
            } else {
                snapshot.watchHistory.filter { item ->
                    if (historyStatusFilter == 1 && item.completed) return@filter false
                    if (historyStatusFilter == 2 && !item.completed) return@filter false
                    if (historyStatusFilter == 3 && !item.isHls) return@filter false
                    if (historyStatusFilter == 4 && !playlistSummaryMap.containsKey(item.key)) return@filter false
                    if (tagKey.isNotEmpty()) {
                        val hasTag = item.tags.any {
                            it.equals(tagKey, ignoreCase = true) || it.trim().equals(tagKey, ignoreCase = true)
                        }
                        if (!hasTag) return@filter false
                    }
                    q.isEmpty() || item.searchBlob.contains(q)
                }
            }
            when (historySortMode) {
                1 -> baseList.sortedByDescending { it.progressRatio }
                2 -> baseList.sortedBy { it.title.lowercase(Locale.US) }
                else -> baseList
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
                    1 -> rec.playableVerified
                    2 -> rec.useProxy
                    else -> true
                }
                if (!okFilter) return@filter false
                q.isEmpty() || rec.searchBlob.contains(q)
            }
        }
    }

    val context = LocalContext.current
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
                    if (availableTags.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(14.dp)
                                .background(StreamForgeLightColors.Slate200)
                        )
                        availableTags.forEach { (tagLabel, tagCount) ->
                            val isSelected = selectedTag?.equals(tagLabel, ignoreCase = true) == true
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
                                    selectedTag = if (isSelected) null else tagLabel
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
                                color = if (bulkSelectMode) StreamForgeLightColors.White else StreamForgeLightColors.Blue700,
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
                        EmptyCard("没有匹配的观看记录", "请调整搜索关键词或清除状态/标签筛选。")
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
                    FilterChipPill("可播", active = memoryFilter == 1, onClick = { memoryFilter = 1 })
                    FilterChipPill("需代理", active = memoryFilter == 2, onClick = { memoryFilter = 2 })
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
                    if (snapshot.memoryRecords.isNotEmpty()) {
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
                        Surface(
                            color = StreamForgeLightColors.White,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenMemorySite(rec.host) },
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
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = rec.siteName,
                                        fontSize = 13.sp,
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
                                        if (rec.playableVerified) {
                                            SmallTag("可播", StreamForgeLightColors.Emerald50, StreamForgeLightColors.Emerald700, StreamForgeLightColors.Emerald200)
                                        }
                                        if (rec.searchVerified) {
                                            SmallTag("可搜", StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                                        }
                                        if (rec.useProxy) {
                                            SmallTag("代理", StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                                        }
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
                                        Icon(
                                            imageVector = StreamForgeIcons.Check,
                                            contentDescription = "已在当前仓库",
                                            tint = StreamForgeLightColors.Emerald600,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                    Icon(
                                        imageVector = StreamForgeIcons.Wrench,
                                        contentDescription = "编辑记忆规则",
                                        tint = StreamForgeLightColors.Blue600,
                                        modifier = Modifier
                                            .size(15.dp)
                                            .clickable { onEditMemoryRecord(rec) },
                                    )
                                    Icon(
                                        imageVector = StreamForgeIcons.Network,
                                        contentDescription = if (rec.useProxy) "切换为直连" else "开启代理",
                                        tint = if (rec.useProxy) StreamForgeLightColors.Violet600 else StreamForgeLightColors.Slate400,
                                        modifier = Modifier
                                            .size(15.dp)
                                            .clickable { onToggleMemoryProxy(rec.host) },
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
                        }
                    }
                }
            }
        }
    }
}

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
    onPlayNextEpisode: () -> Unit = {},
    onToggleFavorite: () -> Unit = {},
    onManage: () -> Unit,
    onDelete: () -> Unit,
) {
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
    )

    Surface(
        color = if (selectionMode && selected) StreamForgeLightColors.Blue50 else StreamForgeLightColors.White,
        border = BorderStroke(
            if (selectionMode && selected) 1.5.dp else 1.dp,
            if (selectionMode && selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                if (selectionMode) onToggleSelect() else onResume()
            },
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
                                    tint = StreamForgeLightColors.White,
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
                                color = StreamForgeLightColors.White,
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
                    Text(
                        text = if (item.streamUrl.isNotBlank()) "原生续播 ›" else "打开原页 ›",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = StreamForgeLightColors.Blue600,
                    )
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
                                Text(".kt 源码", fontSize = 11.sp, color = StreamForgeLightColors.Violet700, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onExportZip(ws) },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            ) {
                                Text("导出 ZIP", fontSize = 11.sp, color = StreamForgeLightColors.Emerald700, maxLines = 1)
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
    onClearPosterCache: () -> Unit,
    onExportBackup: () -> Unit,
    onOpenRestore: () -> Unit,
    onOpenSelectiveBackup: () -> Unit = {},
    onOpenKeystoreGenerator: () -> Unit = {},
    onOpenGestureMemory: () -> Unit = {},
    onOpenSmartBrain: () -> Unit = {},
    onRefreshSnapshot: () -> Unit,
    onCheckRelease: (String, String) -> Unit,
    onSaveCloudConfig: (token: String, repoSlug: String, branch: String) -> Unit,
    onClearCloudToken: () -> Unit,
    onPushCloudBackup: (token: String, repoSlug: String, branch: String) -> Unit,
    onPullCloudBackup: (token: String, repoSlug: String, branch: String) -> Unit,
    onBackToWebShell: () -> Unit,
    onSaveUpdateRepo: (String) -> Unit,
) {
    val context = LocalContext.current
    var repoText by remember(snapshot.updateRepo) { mutableStateOf(snapshot.updateRepo) }
    var cloudToken by remember { mutableStateOf("") }
    var cloudRepo by remember { mutableStateOf("") }
    var cloudBranch by remember { mutableStateOf("main") }
    var lastCloudSyncMs by remember { mutableStateOf(0L) }
    var versionStr by remember { mutableStateOf("加载中...") }
    var crashCount by remember { mutableStateOf(0) }
    var cacheSummary by remember { mutableStateOf("计算中...") }

    LaunchedEffect(cloudSyncTick) {
        val cfg = withContext(Dispatchers.IO) {
            NativeStore.getGitHubSyncConfig(context)
        }
        cloudToken = cfg.token
        cloudRepo = cfg.repoSlug
        cloudBranch = cfg.branch
        lastCloudSyncMs = cfg.lastCloudSyncMs
    }

    LaunchedEffect(crashLogsTick) {
        val info = withContext(Dispatchers.IO) {
            val v = CrashLogManager.getAppVersion(context).ifBlank { "未知版本" }
            val c = CrashLogManager.getLogs(context).length()
            v to c
        }
        versionStr = info.first
        crashCount = info.second
    }

    LaunchedEffect(posterCacheTick) {
        val stats = withContext(Dispatchers.IO) {
            NativePosterLoader.getCacheStats(context)
        }
        cacheSummary = "${stats.diskFiles} 张 · ${NativeStore.formatBytes(stats.diskBytes)}"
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            color = StreamForgeLightColors.Blue50,
            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "纯原生无 WebView 架构（Phase 32 · 全功能迁移完成）",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.Blue700,
                )
                Text(
                    text = "已完整迁移全栈功能：CloudStream 一键订阅导入、启动自动更新弹窗、按模块备份/恢复、记忆库规则可视化编辑、播放器实时字幕 SRT 导出与分片快览、Keystore 签名生成器、手势行为记忆与智能引擎诊断。",
                    fontSize = 11.5.sp,
                    lineHeight = 16.5.sp,
                    color = StreamForgeLightColors.Slate700,
                )
                Text(
                    text = syncStatusText,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = StreamForgeLightColors.Blue700,
                )
                Surface(
                    color = Color.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "冷启动直进纯原生（零 WebView）",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Slate900,
                            )
                            Text(
                                text = if (preferNativeStart) "已开启：下次启动不初始化 WebView" else "默认关闭：保持原版 Web 启动方式",
                                fontSize = 10.5.sp,
                                color = StreamForgeLightColors.Slate500,
                            )
                        }
                        Switch(
                            checked = preferNativeStart,
                            onCheckedChange = onTogglePreferNativeStart,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onBackToWebShell,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    ) {
                        Icon(
                            imageVector = StreamForgeIcons.ArrowLeft,
                            contentDescription = null,
                            tint = StreamForgeLightColors.Blue700,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text("切回完整 Web 版", fontSize = 11.5.sp, color = StreamForgeLightColors.Blue700)
                    }
                    OutlinedButton(
                        onClick = onRefreshSnapshot,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    ) {
                        Icon(
                            imageVector = StreamForgeIcons.RefreshCw,
                            contentDescription = null,
                            tint = StreamForgeLightColors.Blue700,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("刷新缓存", fontSize = 11.5.sp, color = StreamForgeLightColors.Blue700)
                    }
                }
            }
        }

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
                        text = "应用与网络",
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
                            text = "异常日志 ›",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (crashCount > 0) StreamForgeLightColors.Rose600 else StreamForgeLightColors.Blue600,
                            modifier = Modifier.clickable { onOpenCrashLogs() },
                        )
                    }
                }
                Text(
                    text = "当前版本：$versionStr · 异常日志：$crashCount 条",
                    fontSize = 11.5.sp,
                    color = StreamForgeLightColors.Slate500,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "海报缓存：$cacheSummary",
                        fontSize = 11.5.sp,
                        color = StreamForgeLightColors.Slate500,
                    )
                    Text(
                        text = "清理缓存 ›",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = StreamForgeLightColors.Blue600,
                        modifier = Modifier.clickable { onClearPosterCache() },
                    )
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onOpenSelectiveBackup,
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("按模块备份/恢复", fontSize = 11.sp, color = StreamForgeLightColors.Blue700, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onOpenSmartBrain,
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp),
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
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("手势行为记忆", fontSize = 11.sp, color = StreamForgeLightColors.Violet700, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onOpenKeystoreGenerator,
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("Keystore 签名生成", fontSize = 11.sp, color = StreamForgeLightColors.Slate700, maxLines = 1)
                    }
                }
            }
        }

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
                Text(
                    text = "GitHub 更新仓库",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
                OutlinedTextField(
                    value = repoText,
                    onValueChange = { repoText = it },
                    placeholder = { Text("例如 owner/repo", fontSize = 12.sp) },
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
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("保存", fontSize = 11.5.sp)
                    }
                    OutlinedButton(
                        enabled = !isCheckingRelease,
                        onClick = { onCheckRelease(repoText, versionStr) },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp),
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
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("导入", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    }
                    OutlinedButton(
                        onClick = onExportBackup,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("导出", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    }
                }
            }
        }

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
                        text = "GitHub 云端同步（免 WebView）",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Slate900,
                    )
                    if (cloudToken.isNotBlank()) {
                        Text(
                            text = "清除 Token",
                            fontSize = 11.sp,
                            color = StreamForgeLightColors.Rose600,
                            modifier = Modifier.clickable { onClearCloudToken() },
                        )
                    }
                }
                Text(
                    text = if (lastCloudSyncMs > 0L) {
                        "上次云同步：${NativeStore.formatRelativeTime(lastCloudSyncMs)} · 路径 cloudstream-forge-backup.json"
                    } else {
                        "直连 GitHub REST API（自动跟随 SOCKS5 代理）；Token 仅保存于本机应用私有目录。"
                    },
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = StreamForgeLightColors.Slate500,
                )
                OutlinedTextField(
                    value = cloudRepo,
                    onValueChange = { cloudRepo = it },
                    label = { Text("云备份仓库 (owner/repo)", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = cloudToken,
                        onValueChange = { cloudToken = it },
                        label = { Text("GitHub PAT (仅本地保存)", fontSize = 11.sp) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                    )
                    OutlinedTextField(
                        value = cloudBranch,
                        onValueChange = { cloudBranch = it },
                        label = { Text("分支", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.width(88.dp),
                        shape = RoundedCornerShape(8.dp),
                    )
                }
                if (cloudSyncStatus != null) {
                    val (ok, msg) = cloudSyncStatus
                    Text(
                        text = msg,
                        fontSize = 11.sp,
                        color = if (ok) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose600,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        enabled = !isCloudSyncing,
                        onClick = { onSaveCloudConfig(cloudToken, cloudRepo, cloudBranch) },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("保存配置", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    }
                    Button(
                        enabled = !isCloudSyncing,
                        onClick = { onPushCloudBackup(cloudToken, cloudRepo, cloudBranch) },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp),
                    ) {
                        Text(if (isCloudSyncing) "同步中..." else "推送云端", fontSize = 11.5.sp)
                    }
                    OutlinedButton(
                        enabled = !isCloudSyncing,
                        onClick = { onPullCloudBackup(cloudToken, cloudRepo, cloudBranch) },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp),
                    ) {
                        Text(
                            text = "拉取恢复",
                            fontSize = 11.5.sp,
                            color = if (isCloudSyncing) StreamForgeLightColors.Slate400 else StreamForgeLightColors.Emerald700,
                        )
                    }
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
    onSaveDetails: (name: String, baseUrl: String) -> Unit,
    onToggleEnabled: () -> Unit,
    onToggleProxy: () -> Unit,
    onPinToTop: () -> Unit = {},
    onDuplicate: () -> Unit = {},
    onMoveToWorkspace: (NativeWorkspaceItem) -> Unit = {},
    onDelete: () -> Unit,
) {
    var editName by remember(site.id) { mutableStateOf(site.name) }
    var editUrl by remember(site.id) { mutableStateOf(site.baseUrl) }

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
                Text(
                    text = "规则数：${site.ruleCount} · ${if (site.playableVerified) "已验证可播" else "未验证"}",
                    fontSize = 11.sp,
                    color = StreamForgeLightColors.Slate500,
                )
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
                onClick = { onSaveDetails(editName, editUrl) },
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
    onDismiss: () -> Unit,
    onToggleCompleted: () -> Unit,
    onResetProgress: () -> Unit,
    onSaveTags: (List<String>) -> Unit,
    onSetTagColor: (tag: String, colorIndex: Int) -> Unit,
    onCopyStreamUrl: () -> Unit,
    onOpenPage: (String) -> Unit,
) {
    var customTag by remember { mutableStateOf("") }
    var colorTargetTag by remember(item.key) { mutableStateOf(item.tags.firstOrNull() ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Text(
                text = item.title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = StreamForgeLightColors.Slate900,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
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
                    val origUrl = item.detailUrl.ifBlank { item.pageUrl }
                    if (origUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = { onOpenPage(origUrl) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("打开原页", fontSize = 11.5.sp, color = StreamForgeLightColors.Blue700)
                        }
                    }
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
private fun NativeProxySettingsDialog(
    initial: NativeProxyConfig,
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
                    text = "SOCKS5 代理设置",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        testMessage = "正在测试 SOCKS5 握手..."
                        val testHost = host.trim().ifBlank { "127.0.0.1" }
                        val testPort = portStr.toIntOrNull()?.coerceIn(1, 65535) ?: 10808
                        val testUser = username.trim()
                        val testPass = password
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                ProxyRouter.testSocks5Handshake(testHost, testPort, testUser, testPass, 4000)
                            }
                            testing = false
                            testOk = res.ok
                            testMessage = if (res.ok) {
                                "${res.message} (${res.latencyMs}ms)"
                            } else {
                                res.message
                            }
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(if (testing) "测试中..." else "测速", fontSize = 12.sp, color = StreamForgeLightColors.Violet700)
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

@Composable
private fun NativeCrashLogsDialog(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var logText by remember { mutableStateOf("正在读取日志...") }
    var count by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            CrashLogManager.markRead(context)
            val arr = CrashLogManager.getLogs(context)
            val sb = StringBuilder()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                sb.append("[").append(obj.optString("timestamp", "")).append("] ")
                sb.append(obj.optString("title", "Error")).append('\n')
                val msg = obj.optString("message", "")
                if (msg.isNotBlank()) sb.append(msg).append('\n')
                val stack = obj.optString("stack", "")
                if (stack.isNotBlank()) sb.append(stack.take(800)).append('\n')
                sb.append("---\n")
            }
            arr.length() to if (sb.isEmpty()) "暂无异常崩溃日志。" else sb.toString()
        }
        count = loaded.first
        logText = loaded.second
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Text(
                text = "原生异常日志 ($count)",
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
                    text = logText,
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
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (count > 0) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { CrashLogManager.clearLogs(context) }
                                count = 0
                                logText = "日志已清空。"
                            }
                        }
                    ) {
                        Text("清空", fontSize = 12.sp, color = StreamForgeLightColors.Rose600)
                    }
                }
                Button(
                    onClick = { copyPlainText(context, "异常日志", logText) },
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                ) {
                    Text("复制", fontSize = 12.sp)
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
    var downloadStatus by remember { mutableStateOf<String?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }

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

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Text(
                text = if (!result.ok) "检查更新失败" else if (result.hasUpdate) "发现新版本 ${result.latestTag}" else "已是最新版本",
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
                Text(
                    text = result.message,
                    fontSize = 12.sp,
                    color = if (result.ok) StreamForgeLightColors.Slate700 else StreamForgeLightColors.Rose600,
                )
                if (isDownloading || downloadedApkFile != null || !downloadStatus.isNullOrBlank()) {
                    val progressFraction = if (totalBytes > 0L) {
                        (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else if (downloadedApkFile != null) {
                        1f
                    } else {
                        0.15f
                    }
                    Surface(
                        color = StreamForgeLightColors.Blue50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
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
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Blue700,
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
                                        .fillMaxWidth(fraction = progressFraction.coerceIn(0.03f, 1f))
                                        .fillMaxHeight()
                                        .background(
                                            if (downloadedApkFile != null) StreamForgeLightColors.Emerald600 else StreamForgeLightColors.Blue600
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
                if (result.body.isNotBlank()) {
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = result.body,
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
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (result.ok && fallbackUrl.isNotBlank() && !isDownloading) {
                    OutlinedButton(
                        onClick = { onOpenUrl(fallbackUrl) },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text(
                            text = if (apkUrl.isNotBlank()) "浏览器" else "发布页",
                            fontSize = 11.5.sp,
                            color = StreamForgeLightColors.Slate700,
                        )
                    }
                }
                if (readyFile != null && readyFile.exists()) {
                    Button(
                        onClick = { triggerInstall(readyFile) },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("立即安装", fontSize = 11.5.sp)
                    }
                } else if (result.ok && apkUrl.isNotBlank()) {
                    Button(
                        enabled = !isDownloading,
                        onClick = {
                            isDownloading = true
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
                                    downloadStatus = "下载完成（${NativeStore.formatBytes(file.length())}），正在调起安装器..."
                                    triggerInstall(file)
                                }.onFailure { err ->
                                    downloadError = err.message ?: "应用内下载失败，可改用右侧「浏览器」下载"
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text(if (isDownloading) "下载中..." else "应用内直装", fontSize = 11.5.sp)
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isDownloading,
                onClick = onDismiss,
            ) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

@Composable
private fun CompactTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector,
    modifier: Modifier = Modifier,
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
private fun FilterChipPill(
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
private fun SegmentButton(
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
                color = if (selected) StreamForgeLightColors.White else StreamForgeLightColors.Slate700,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SmallTag(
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
private fun EmptyCard(title: String, desc: String) {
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

private fun copyPlainText(context: Context, label: String, body: String) {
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
    onToggleFavorite: (NativeVodSearchItem, List<NativeVodEpisode>, Boolean) -> Unit = { _, _, _ -> },
    onDismiss: () -> Unit,
    onOpenBrowser: (String) -> Unit,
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

    var keyword by remember(sessionKey) { mutableStateOf("") }
    var isSearching by remember(sessionKey) { mutableStateOf(false) }
    var statusOk by remember(sessionKey) { mutableStateOf(false) }
    var statusMessage by remember(sessionKey) { mutableStateOf("") }
    var resultItems by remember(sessionKey) { mutableStateOf<List<NativeVodSearchItem>>(emptyList()) }
    var categories by remember(sessionKey) { mutableStateOf<List<NativeVodCategory>>(emptyList()) }
    var selectedTypeId by remember(sessionKey) { mutableStateOf("") }
    var currentPage by remember(sessionKey) { mutableStateOf(1) }
    var pageCount by remember(sessionKey) { mutableStateOf(1) }
    var totalCount by remember(sessionKey) { mutableStateOf(0) }
    var hasSearched by remember(sessionKey) { mutableStateOf(false) }
    var expandedKey by remember(sessionKey) { mutableStateOf<String?>(null) }
    var selectedLineIndex by remember(sessionKey) { mutableStateOf(0) }
    var showAllEpisodesForKey by remember(sessionKey) { mutableStateOf<String?>(null) }
    var directStreamOnly by remember(sessionKey) { mutableStateOf(false) }
    var recentKeywords by remember(sessionKey) { mutableStateOf<List<String>>(emptyList()) }
    val directResultItems = remember(resultItems) {
        resultItems.filter { vod -> vod.playLines.any { it.hasDirectStream } }
    }
    val directCount = directResultItems.size
    val visibleResultItems = if (!directStreamOnly || directCount == 0) resultItems else directResultItems

    val executeQuery: (String, Int, String, Boolean) -> Unit = { rawQ, targetPage, targetTypeId, recordRecent ->
        if (!isSearching) {
            val q = rawQ.trim()
            val safePage = targetPage.coerceAtLeast(1)
            keyword = q
            selectedTypeId = targetTypeId
            isSearching = true
            scope.launch {
                try {
                    if (recordRecent && q.isNotEmpty()) {
                        val nextRecent = withContext(Dispatchers.IO) {
                            NativeStore.addRecentVodSearch(context, q)
                        }
                        recentKeywords = nextRecent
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
                                typeId = targetTypeId,
                            )
                        }
                        hasSearched = true
                        statusOk = res.ok
                        statusMessage = res.message
                        resultItems = res.items
                        currentPage = res.page
                        pageCount = res.pageCount
                        totalCount = res.total
                        if (res.categories.isNotEmpty()) {
                            categories = res.categories
                        }
                        expandedKey = res.items.firstOrNull()?.let { "${it.sourceSiteName}_${it.id}" }
                        selectedLineIndex = 0
                        if (res.ok && res.endpointUrl.isNotBlank() && res.endpointUrl != site.cmsApiUrl) {
                            onDiscoveredEndpoints(mapOf(site.id to res.endpointUrl))
                        }
                        if (res.ok && categories.isEmpty()) {
                            val discoveredApi = res.endpointUrl.ifBlank { site.cmsApiUrl }
                            scope.launch {
                                val cats = withContext(Dispatchers.IO) {
                                    NativeStore.fetchVodCategories(
                                        rawBaseUrl = site.baseUrl,
                                        useProxy = useProxy,
                                        cachedCmsApiUrl = discoveredApi,
                                    )
                                }
                                if (cats.isNotEmpty()) categories = cats
                            }
                        }
                        if (res.ok && res.items.isNotEmpty()) {
                            val posterItems = res.items.take(12).mapNotNull { vod ->
                                vod.posterUrl.takeIf { it.isNotBlank() }?.let { Triple(it, vod.sourceBaseUrl, useProxy) }
                            }
                            if (posterItems.isNotEmpty()) {
                                scope.launch(Dispatchers.IO) {
                                    NativePosterLoader.prefetch(
                                        context = context,
                                        items = posterItems,
                                        maxDimPx = 180,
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
                        resultItems = agg.items
                        currentPage = 1
                        pageCount = 1
                        totalCount = agg.items.size
                        expandedKey = agg.items.firstOrNull()?.let { "${it.sourceSiteName}_${it.id}" }
                        selectedLineIndex = 0
                        if (agg.discoveredEndpoints.isNotEmpty()) {
                            onDiscoveredEndpoints(agg.discoveredEndpoints)
                        }
                        if (agg.items.isNotEmpty()) {
                            val posterItems = agg.items.take(12).mapNotNull { vod ->
                                val vodProxy = globalProxyEnabled || (proxyByBaseUrl[vod.sourceBaseUrl] == true)
                                vod.posterUrl.takeIf { it.isNotBlank() }?.let { Triple(it, vod.sourceBaseUrl, vodProxy) }
                            }
                            if (posterItems.isNotEmpty()) {
                                scope.launch(Dispatchers.IO) {
                                    NativePosterLoader.prefetch(
                                        context = context,
                                        items = posterItems,
                                        maxDimPx = 180,
                                    )
                                }
                            }
                        }
                    }
                } finally {
                    isSearching = false
                }
            }
        }
    }

    val triggerSearch: (String) -> Unit = { rawQ ->
        executeQuery(rawQ, 1, if (rawQ.trim().isNotEmpty()) "" else selectedTypeId, true)
    }

    LaunchedEffect(sessionKey) {
        recentKeywords = withContext(Dispatchers.IO) {
            NativeStore.getRecentVodSearches(context)
        }
        if (site != null) {
            executeQuery("", 1, "", false)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (site != null) "原生片库 · ${site.name}" else "全站并发搜片（当前仓库）",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (site != null) {
                        if (site.cmsApiUrl.isNotBlank()) "已缓存 CMS 接口 · 支持分类浏览、翻页与直连秒搜" else "免 WebView 直连 CMS 接口 · 自动拉取分类与最新片单"
                    } else {
                        "最多并发检索 12 个启用站 · 自动缓存 CMS 接口并优先展示直链"
                    },
                    fontSize = 10.5.sp,
                    color = StreamForgeLightColors.Slate500,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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
                    )
                    Button(
                        onClick = { triggerSearch(keyword) },
                        enabled = !isSearching,
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(38.dp),
                    ) {
                        Text(if (isSearching) "加载中" else "搜索", fontSize = 11.5.sp)
                    }
                }

                if (site != null && categories.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChipPill(
                            label = "全部分类",
                            active = selectedTypeId.isEmpty() && keyword.isBlank(),
                            onClick = { executeQuery("", 1, "", false) },
                        )
                        categories.forEach { cat ->
                            FilterChipPill(
                                label = cat.name,
                                active = selectedTypeId == cat.id,
                                onClick = { executeQuery("", 1, cat.id, false) },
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
                    Text(
                        text = "$statusMessage$extraTotal",
                        fontSize = 11.sp,
                        color = if (statusOk) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose600,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (resultItems.isNotEmpty() && directCount > 0 && directCount < resultItems.size) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChipPill("全部(${resultItems.size})", active = !directStreamOnly, onClick = { directStreamOnly = false })
                        FilterChipPill("仅直链($directCount)", active = directStreamOnly, onClick = { directStreamOnly = true })
                    }
                }

                if (visibleResultItems.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(
                            items = visibleResultItems,
                            key = { idx, item -> "${item.sourceSiteName}_${item.id}_$idx" },
                        ) { _, item ->
                            val itemKey = "${item.sourceSiteName}_${item.id}"
                            val isExpanded = expandedKey == itemKey
                            val itemProxy = globalProxyEnabled || (site?.useProxy ?: (proxyByBaseUrl[item.sourceBaseUrl] == true))
                            val posterBmp = rememberRemotePoster(
                                url = item.posterUrl,
                                useProxy = itemProxy,
                                maxDimPx = 180,
                            )
                            Surface(
                                color = StreamForgeLightColors.Slate50,
                                border = BorderStroke(
                                    1.dp,
                                    if (isExpanded) StreamForgeLightColors.Blue200 else StreamForgeLightColors.Slate200,
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (isExpanded) {
                                                    expandedKey = null
                                                } else {
                                                    expandedKey = itemKey
                                                    selectedLineIndex = 0
                                                }
                                            },
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(width = 46.dp, height = 64.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(StreamForgeLightColors.Slate200),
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
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.Top,
                                            ) {
                                                Text(
                                                    text = item.title,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = StreamForgeLightColors.Slate900,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                val isItemFav = favoriteKeySet.contains(
                                                    NativeStore.resolveFavoriteKey(item.title, item.sourceSiteName, item.id)
                                                ) || favoriteKeySet.contains(
                                                    NativeStore.resolveFavoriteKey(item.title, item.sourceSiteName)
                                                )
                                                val preferredLine = item.playLines.firstOrNull { it.hasDirectStream } ?: item.playLines.firstOrNull()
                                                Surface(
                                                    color = if (isItemFav) StreamForgeLightColors.Amber50 else StreamForgeLightColors.White,
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (isItemFav) StreamForgeLightColors.Amber200 else StreamForgeLightColors.Slate200,
                                                    ),
                                                    shape = RoundedCornerShape(6.dp),
                                                    modifier = Modifier.clickable {
                                                        onToggleFavorite(
                                                            item,
                                                            preferredLine?.episodes ?: emptyList(),
                                                            itemProxy,
                                                        )
                                                    },
                                                ) {
                                                    Text(
                                                        text = if (isItemFav) "★ 已藏" else "☆ 收藏",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = if (isItemFav) StreamForgeLightColors.Amber700 else StreamForgeLightColors.Slate600,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                if (isAggregate && item.sourceSiteName.isNotEmpty()) {
                                                    SmallTag(item.sourceSiteName, StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                                                }
                                                if (item.engineTag.isNotEmpty() && item.engineTag != "CMS") {
                                                    SmallTag(item.engineTag, StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                                                }
                                                if (item.score.isNotEmpty()) {
                                                    SmallTag("★ ${item.score}", StreamForgeLightColors.Amber50, StreamForgeLightColors.Amber700, StreamForgeLightColors.Amber200)
                                                }
                                                if (item.typeName.isNotEmpty()) {
                                                    SmallTag(item.typeName, StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                                                }
                                                if (item.year.isNotEmpty() && item.year != "0") {
                                                    SmallTag(item.year, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate600, StreamForgeLightColors.Slate200)
                                                }
                                                if (item.remarks.isNotEmpty()) {
                                                    SmallTag(item.remarks, StreamForgeLightColors.Emerald50, StreamForgeLightColors.Emerald700, StreamForgeLightColors.Emerald200)
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = if (item.playLines.isEmpty()) {
                                                        if (item.detailUrl.isNotBlank()) "点击「详情」解析选集" else "暂无可解析播放线路"
                                                    } else {
                                                        "${item.playLines.size} 条线路 · 点击${if (isExpanded) "收起" else "选集"}"
                                                    },
                                                    fontSize = 10.5.sp,
                                                    color = StreamForgeLightColors.Slate500,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Surface(
                                                    color = StreamForgeLightColors.Blue50,
                                                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                                    shape = RoundedCornerShape(6.dp),
                                                    modifier = Modifier.clickable { onOpenDetail(item, itemProxy) },
                                                ) {
                                                    Text(
                                                        text = "详情 ›",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = StreamForgeLightColors.Blue700,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (isExpanded && item.playLines.isNotEmpty()) {
                                        val safeIdx = selectedLineIndex.coerceIn(0, item.playLines.lastIndex)
                                        val activeLine = item.playLines[safeIdx]
                                        if (item.playLines.size > 1) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                item.playLines.forEachIndexed { idx, line ->
                                                    val active = idx == safeIdx
                                                    Surface(
                                                        color = if (active) StreamForgeLightColors.Slate900 else StreamForgeLightColors.White,
                                                        border = BorderStroke(
                                                            1.dp,
                                                            if (active) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate200,
                                                        ),
                                                        shape = RoundedCornerShape(6.dp),
                                                        modifier = Modifier.clickable { selectedLineIndex = idx },
                                                    ) {
                                                        Text(
                                                            text = if (line.hasDirectStream) "${line.lineName} · 直链" else line.lineName,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = if (active) StreamForgeLightColors.White else StreamForgeLightColors.Slate700,
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        val lineKey = "${itemKey}_$safeIdx"
                                        val isShowingAll = showAllEpisodesForKey == lineKey
                                        val visibleEpisodes = if (!isShowingAll && activeLine.episodes.size > 48) {
                                            activeLine.episodes.take(48)
                                        } else {
                                            activeLine.episodes
                                        }
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            verticalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            visibleEpisodes.forEachIndexed { epIdx, ep ->
                                                Surface(
                                                    color = StreamForgeLightColors.White,
                                                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                                    shape = RoundedCornerShape(6.dp),
                                                    modifier = Modifier.clickable {
                                                        onPlayEpisode(item, ep, activeLine.episodes, epIdx)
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
                                        if (activeLine.episodes.size > 48) {
                                            Text(
                                                text = if (isShowingAll) {
                                                    "收起（共 ${activeLine.episodes.size} 集）"
                                                } else {
                                                    "展开全部 ${activeLine.episodes.size} 集"
                                                },
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = StreamForgeLightColors.Blue600,
                                                modifier = Modifier
                                                    .clickable {
                                                        showAllEpisodesForKey = if (isShowingAll) null else lineKey
                                                    }
                                                    .padding(vertical = 2.dp),
                                            )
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
                                onClick = { executeQuery(keyword, currentPage - 1, selectedTypeId, false) },
                                modifier = Modifier.height(32.dp),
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
                                onClick = { executeQuery(keyword, currentPage + 1, selectedTypeId, false) },
                                modifier = Modifier.height(32.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(7.dp),
                            ) {
                                Text("下一页", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                            }
                        }
                    }
                } else if (!hasSearched) {
                    Text(
                        text = if (site != null) {
                            "正在直连该站点 CMS JSON 接口拉取最新片单与分类..."
                        } else {
                            "提示：输入片名点「搜索」会并发检索当前仓库最多 12 个启用站，自动缓存可用接口并优先排序直链结果。"
                        },
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = StreamForgeLightColors.Slate500,
                    )
                }
            }
        },
        confirmButton = {
            if (site != null) {
                OutlinedButton(
                    onClick = { onOpenBrowser(site.baseUrl) },
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text("浏览器嗅探", fontSize = 12.sp, color = StreamForgeLightColors.Slate700)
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
private fun NativeImportSourcesDialog(
    workspaceLabel: String,
    globalProxyEnabled: Boolean,
    onDismiss: () -> Unit,
    onImport: (String, Boolean, (NativeImportSitesResult) -> Unit) -> Unit,
) {
    var inputText by remember { mutableStateOf("") }
    var useProxy by remember { mutableStateOf(globalProxyEnabled) }
    var isImporting by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "导入站点源（免 WebView）",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
                Text(
                    text = "目标仓库：$workspaceLabel · 支持 sources.json 链接或粘贴 JSON 数组",
                    fontSize = 10.5.sp,
                    color = StreamForgeLightColors.Slate500,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            text = "粘贴 https://.../sources.json 或 JSON 站点数组...",
                            fontSize = 11.5.sp,
                            color = StreamForgeLightColors.Slate400,
                        )
                    },
                    minLines = 3,
                    maxLines = 6,
                    textStyle = TextStyle(fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = StreamForgeLightColors.Slate900),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "走本机代理拉取并标记新站点",
                        fontSize = 11.5.sp,
                        color = StreamForgeLightColors.Slate700,
                    )
                    Switch(
                        checked = useProxy,
                        onCheckedChange = { useProxy = it },
                    )
                }
                feedback?.let { (ok, msg) ->
                    Text(
                        text = msg,
                        fontSize = 11.sp,
                        color = if (ok) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose600,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isImporting && inputText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                shape = RoundedCornerShape(8.dp),
                onClick = {
                    isImporting = true
                    feedback = null
                    onImport(inputText, useProxy) { res ->
                        isImporting = false
                        feedback = res.ok to res.message
                    }
                },
            ) {
                Text(if (isImporting) "导入中..." else "解析并导入", fontSize = 12.sp)
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isImporting,
                onClick = onDismiss,
            ) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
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
    val timeFmt = remember { java.text.SimpleDateFormat("HH:mm:ss", Locale.US) }

    val filteredLogs = remember(logs, levelFilter, query) {
        val q = query.trim().lowercase(Locale.US)
        logs.filter { entry ->
            val okLevel = levelFilter == "ALL" || entry.level == levelFilter
            if (!okLevel) return@filter false
            q.isEmpty() || entry.tag.lowercase(Locale.US).contains(q) || entry.message.lowercase(Locale.US).contains(q)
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
                    FilterChipPill("全部", active = levelFilter == "ALL", onClick = { levelFilter = "ALL" })
                    FilterChipPill("INFO", active = levelFilter == "INFO", onClick = { levelFilter = "INFO" })
                    FilterChipPill("WARN", active = levelFilter == "WARN", onClick = { levelFilter = "WARN" })
                    FilterChipPill("ERROR", active = levelFilter == "ERROR", onClick = { levelFilter = "ERROR" })
                }
                if (filteredLogs.isEmpty()) {
                    Text(
                        text = if (logs.isEmpty()) "暂无运行日志，执行搜片、探测、批量入库或发布操作后会在此实时记录。" else "没有匹配的日志条目。",
                        fontSize = 11.5.sp,
                        color = StreamForgeLightColors.Slate500,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(290.dp),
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
                                        text = entry.message,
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
                    Button(
                        onClick = {
                            copyPlainText(context, "运行日志", NativeStore.formatDebugLogsText())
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
private fun NativeAutoPipelineDialog(
    initialUrl: String,
    workspaceId: String,
    workspaceLabel: String,
    globalProxyEnabled: Boolean,
    onDismiss: () -> Unit,
    onPipelineCompleted: (NativeAutoPipelineSummary) -> Unit,
    onPlayDetectedStream: (streamUrl: String, title: String, pageUrl: String) -> Unit,
    onOpenBrowser: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rawUrlsText by remember(initialUrl) { mutableStateOf(initialUrl) }
    var useProxy by remember(globalProxyEnabled) { mutableStateOf(globalProxyEnabled) }
    var autoSave by remember { mutableStateOf(true) }
    var running by remember { mutableStateOf(false) }
    var progressDone by remember { mutableStateOf(0) }
    var progressTotal by remember { mutableStateOf(0) }
    var liveResults by remember { mutableStateOf<List<NativeAutoExtractResult>>(emptyList()) }
    var finalSummary by remember { mutableStateOf<NativeAutoPipelineSummary?>(null) }

    val parsedUrls = remember(rawUrlsText) { NativeStore.extractHttpUrlsFromText(rawUrlsText) }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = StreamForgeIcons.Layers,
                    contentDescription = null,
                    tint = StreamForgeLightColors.Violet700,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "纯原生自动提取与流水线",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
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
                Text(
                    text = "粘贴 1 个或多个影视网址（每行或空格分隔），原生并发探测 CMS 接口、HTML 选择器与直链流，并自动写入「$workspaceLabel」与记忆库。",
                    fontSize = 11.sp,
                    lineHeight = 15.5.sp,
                    color = StreamForgeLightColors.Slate600,
                )
                OutlinedTextField(
                    value = rawUrlsText,
                    onValueChange = { rawUrlsText = it },
                    enabled = !running,
                    label = { Text("目标网址列表（已识别 ${parsedUrls.size} 个）", fontSize = 11.sp) },
                    placeholder = { Text("https://example1.com\nhttps://example2.com", fontSize = 11.sp) },
                    minLines = 3,
                    maxLines = 5,
                    textStyle = TextStyle(fontSize = 11.sp, fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("自动入库", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                        Switch(
                            checked = autoSave,
                            onCheckedChange = { autoSave = it },
                            enabled = !running,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("走代理", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                        Switch(
                            checked = useProxy,
                            onCheckedChange = { useProxy = it },
                            enabled = !running,
                        )
                    }
                }

                if (running || progressTotal > 0) {
                    val fraction = if (progressTotal > 0) {
                        (progressDone.toFloat() / progressTotal.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    Surface(
                        color = StreamForgeLightColors.Violet50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Violet300),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            val sum = finalSummary
                            val statusText = if (running) {
                                "正在并发自动提取：$progressDone / $progressTotal..."
                            } else if (sum != null) {
                                "完成：成功 ${sum.extractedCount}/${sum.totalUrls} · 新增入库 ${sum.addedToWorkspaceCount} · 记忆 ${sum.memorySavedCount} · 失败 ${sum.failedCount}"
                            } else {
                                "已处理 $progressDone / $progressTotal"
                            }
                            Text(
                                text = statusText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Violet800,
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
                                            if (running) StreamForgeLightColors.Violet600 else StreamForgeLightColors.Emerald600
                                        ),
                                )
                            }
                        }
                    }
                }

                if (liveResults.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        liveResults.forEach { item ->
                            Surface(
                                color = if (item.ok) StreamForgeLightColors.Slate50 else StreamForgeLightColors.Rose50,
                                border = BorderStroke(
                                    1.dp,
                                    if (item.ok) StreamForgeLightColors.Slate200 else StreamForgeLightColors.Rose200,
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
                                            text = item.siteName.ifBlank { item.host.ifBlank { item.url } },
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = StreamForgeLightColors.Slate900,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = if (item.ok) "${item.latencyMs}ms" else "失败",
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (item.ok) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose700,
                                        )
                                    }
                                    Text(
                                        text = item.message,
                                        fontSize = 10.5.sp,
                                        color = StreamForgeLightColors.Slate600,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (item.hints.isNotEmpty() || item.cmsApiUrl.isNotBlank() || item.hasCloudflare) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            if (item.cmsApiUrl.isNotBlank()) {
                                                SmallTag(
                                                    text = "CMS API",
                                                    bg = StreamForgeLightColors.Emerald50,
                                                    fg = StreamForgeLightColors.Emerald700,
                                                    border = StreamForgeLightColors.Emerald200,
                                                )
                                            }
                                            if (item.hasCloudflare) {
                                                SmallTag(
                                                    text = "CF 盾",
                                                    bg = StreamForgeLightColors.Rose50,
                                                    fg = StreamForgeLightColors.Rose700,
                                                    border = StreamForgeLightColors.Rose200,
                                                )
                                            }
                                            item.hints.take(4).forEach { h ->
                                                SmallTag(
                                                    text = h,
                                                    bg = StreamForgeLightColors.Blue50,
                                                    fg = StreamForgeLightColors.Blue700,
                                                    border = StreamForgeLightColors.Blue200,
                                                )
                                            }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        val firstStream = item.detectedStreams.firstOrNull()
                                        if (!firstStream.isNullOrBlank()) {
                                            Button(
                                                onClick = {
                                                    onPlayDetectedStream(
                                                        firstStream,
                                                        item.siteName.ifBlank { item.host },
                                                        item.finalUrl.ifBlank { item.url },
                                                    )
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                                                shape = RoundedCornerShape(6.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                modifier = Modifier.height(26.dp),
                                            ) {
                                                Text("直链试播", fontSize = 10.sp)
                                            }
                                        }
                                        val targetPage = item.finalUrl.ifBlank { item.url }
                                        if (targetPage.isNotBlank()) {
                                            OutlinedButton(
                                                onClick = { onOpenBrowser(targetPage) },
                                                shape = RoundedCornerShape(6.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                modifier = Modifier.height(26.dp),
                                            ) {
                                                Text("浏览器嗅探", fontSize = 10.sp, color = StreamForgeLightColors.Slate700)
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
            Button(
                enabled = !running && parsedUrls.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Violet600),
                shape = RoundedCornerShape(8.dp),
                onClick = {
                    running = true
                    progressDone = 0
                    progressTotal = parsedUrls.size
                    liveResults = emptyList()
                    finalSummary = null
                    scope.launch {
                        val summary = withContext(Dispatchers.IO) {
                            NativeStore.runAutoPipelineBatch(
                                context = context,
                                workspaceId = workspaceId,
                                urls = parsedUrls,
                                useProxy = useProxy,
                                autoSaveToWorkspace = autoSave,
                                onProgress = { done, total, latest ->
                                    scope.launch {
                                        progressDone = done
                                        progressTotal = total
                                        liveResults = liveResults + latest
                                    }
                                },
                            )
                        }
                        running = false
                        finalSummary = summary
                        liveResults = summary.items
                        onPipelineCompleted(summary)
                    }
                },
            ) {
                Text(
                    text = if (running) "提取中..." else "开始流水线 (${parsedUrls.size})",
                    fontSize = 12.sp,
                )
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
private fun NativeProviderCodegenDialog(
    workspace: NativeWorkspaceItem,
    onDismiss: () -> Unit,
    onCopyCode: (fileName: String, code: String) -> Unit,
    onSaveKotlinFile: (fileName: String, code: String) -> Unit,
    onExportWorkspaceZip: (NativeWorkspaceItem) -> Unit,
) {
    var selectedSiteId by remember(workspace.id) {
        mutableStateOf(workspace.sites.firstOrNull()?.id ?: "")
    }
    val selectedSite = remember(workspace.sites, selectedSiteId) {
        workspace.sites.firstOrNull { it.id == selectedSiteId } ?: workspace.sites.firstOrNull()
    }
    val generatedCode = remember(workspace, selectedSite) {
        if (selectedSite != null) {
            NativeStore.buildCloudStreamKotlinProvider(workspace, selectedSite)
        } else {
            "// 当前仓库暂无站点，请先添加站点后再生成 CloudStream Provider 源码。"
        }
    }
    val fileName = remember(selectedSite) {
        val raw = (selectedSite?.name ?: "StreamForge").replace(Regex("[^A-Za-z0-9]+"), "")
        (if (raw.isBlank()) "StreamForge" else raw.take(28)) + "Provider.kt"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "CloudStream Provider 源码生成",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
                Text(
                    text = "${workspace.label} · $fileName",
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = StreamForgeLightColors.Slate500,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (workspace.sites.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        workspace.sites.forEach { site ->
                            val active = site.id == selectedSite?.id
                            Surface(
                                color = if (active) StreamForgeLightColors.Violet600 else StreamForgeLightColors.Slate100,
                                border = BorderStroke(
                                    1.dp,
                                    if (active) StreamForgeLightColors.Violet600 else StreamForgeLightColors.Slate200,
                                ),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier.clickable { selectedSiteId = site.id },
                            ) {
                                Text(
                                    text = site.name.ifBlank { site.host },
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (active) StreamForgeLightColors.White else StreamForgeLightColors.Slate700,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                Surface(
                    color = StreamForgeLightColors.Slate900,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(270.dp),
                ) {
                    Text(
                        text = generatedCode,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.5.sp,
                        lineHeight = 13.5.sp,
                        color = Color(0xFFE2E8F0),
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                    )
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(
                    onClick = { onExportWorkspaceZip(workspace) },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("整库 ZIP", fontSize = 11.sp, color = StreamForgeLightColors.Emerald700)
                }
                if (selectedSite != null) {
                    OutlinedButton(
                        onClick = { onSaveKotlinFile(fileName, generatedCode) },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("存 .kt", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                    }
                    Button(
                        onClick = { onCopyCode(fileName, generatedCode) },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("复制源码", fontSize = 11.sp)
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
    var item by remember(initialItem.id, initialItem.sourceBaseUrl) { mutableStateOf(initialItem) }
    var isEnriching by remember(initialItem.id) { mutableStateOf(false) }
    var selectedLineIndex by remember(initialItem.id) { mutableStateOf(0) }
    var reverseOrder by remember(initialItem.id) { mutableStateOf(false) }
    var epQuery by remember(initialItem.id) { mutableStateOf("") }
    var isVerifyingStream by remember(initialItem.id) { mutableStateOf(false) }
    var streamVerifyRes by remember(initialItem.id) { mutableStateOf<NativeStreamVerifyResult?>(null) }

    LaunchedEffect(initialItem.id, initialItem.detailUrl) {
        if (initialItem.detailUrl.isNotBlank() && (initialItem.playLines.isEmpty() || initialItem.plot.isBlank())) {
            isEnriching = true
            try {
                val enriched = withContext(Dispatchers.IO) {
                    NativeStore.fetchVodItemDetail(initialItem, useProxy)
                }
                item = enriched
            } finally {
                isEnriching = false
            }
        }
    }

    val posterBmp = rememberRemotePoster(
        url = item.posterUrl,
        referer = item.detailUrl.ifBlank { item.sourceBaseUrl },
        useProxy = useProxy,
        maxDimPx = 320,
    )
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

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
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
                    Text(
                        text = item.title,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = StreamForgeLightColors.Slate900,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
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
                        if (item.year.isNotBlank() && item.year != "0") {
                            SmallTag(item.year, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate600, StreamForgeLightColors.Slate200)
                        }
                        if (item.area.isNotBlank()) {
                            SmallTag(item.area, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate600, StreamForgeLightColors.Slate200)
                        }
                        if (item.typeName.isNotBlank()) {
                            SmallTag(item.typeName, StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                        }
                        if (item.remarks.isNotBlank()) {
                            SmallTag(item.remarks, StreamForgeLightColors.Emerald50, StreamForgeLightColors.Emerald700, StreamForgeLightColors.Emerald200)
                        }
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isEnriching) {
                    Text(
                        text = "正在拉取详情页元数据、选集与自动解密流...",
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Blue700,
                    )
                }
                if (item.director.isNotBlank()) {
                    Text(
                        text = "导演：${item.director}",
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Slate700,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.actors.isNotBlank()) {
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
                                                    val streamUrl = NativeStore.resolveEpisodeStreamUrl(
                                                        epUrl = firstEp.url,
                                                        referer = item.detailUrl.ifBlank { item.sourceBaseUrl },
                                                        useProxy = useProxy,
                                                    ).ifBlank { firstEp.url }
                                                    NativeStore.verifyMediaStreamReal(
                                                        streamUrl = streamUrl,
                                                        referer = item.detailUrl.ifBlank { item.sourceBaseUrl },
                                                        useProxy = useProxy,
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
        },
        confirmButton = {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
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
                val firstEp = activeEpisodes.firstOrNull()
                if (firstEp != null) {
                    OutlinedButton(
                        onClick = { onCopyStreamUrl(firstEp.url) },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("复制链", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                    }
                    Button(
                        onClick = { onPlayEpisode(item, firstEp, activeEpisodes, 0) },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("播放", fontSize = 11.sp)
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
    var downloadedApkFile by remember { mutableStateOf<File?>(null) }
    var statusMsg by remember { mutableStateOf("") }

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

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "发现新版本 ${result.latestTag}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.Blue700,
                )
                Text(
                    text = "当前版本：${result.currentVersion.ifBlank { "未知" }} · ${result.releaseName.ifBlank { "GitHub Release" }}",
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
                if (result.body.isNotBlank()) {
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = result.body.take(1000),
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = StreamForgeLightColors.Slate700,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
                if (downloading || statusMsg.isNotBlank()) {
                    Text(
                        text = if (downloading) "正在下载安装包：$progressPct%" else statusMsg,
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Blue700,
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val readyFile = downloadedApkFile
                if (readyFile != null && readyFile.exists()) {
                    Button(
                        enabled = !downloading,
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                        shape = RoundedCornerShape(8.dp),
                        onClick = { triggerAutoInstall(readyFile) },
                    ) {
                        Text("立即安装", fontSize = 11.5.sp)
                    }
                } else if (result.apkUrl.isNotBlank()) {
                    Button(
                        enabled = !downloading,
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        onClick = {
                            downloading = true
                            progressPct = 0
                            statusMsg = ""
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    NativeStore.downloadApkWithProgress(
                                        context = context,
                                        downloadUrl = result.apkUrl,
                                        versionTag = result.latestTag,
                                        useProxy = useProxy,
                                        onProgress = { dl, total ->
                                            val pct = if (total > 0L) ((dl * 100L) / total).toInt().coerceIn(0, 100) else 0
                                            scope.launch { progressPct = pct }
                                        },
                                    )
                                }
                                downloading = false
                                res.onSuccess { file ->
                                    downloadedApkFile = file
                                    statusMsg = "下载完成（${NativeStore.formatBytes(file.length())}），正在调起安装器..."
                                    triggerAutoInstall(file)
                                }.onFailure { err ->
                                    statusMsg = err.message ?: "下载失败"
                                    Toast.makeText(context, statusMsg, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                    ) {
                        Text(if (downloading) "$progressPct%" else "立即更新 APK", fontSize = 11.5.sp)
                    }
                } else if (result.htmlUrl.isNotBlank()) {
                    Button(
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        onClick = { onOpenReleasePage(result.htmlUrl) },
                    ) {
                        Text("前往下载", fontSize = 11.5.sp)
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    enabled = !downloading,
                    onClick = { onIgnoreVersion(result.latestTag) },
                ) {
                    Text("忽略此版", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate500)
                }
                TextButton(
                    enabled = !downloading,
                    onClick = onDismiss,
                ) {
                    Text("稍后", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                }
            }
        },
    )
}

@Composable
private fun SelectiveBackupModuleRow(
    label: String,
    sub: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate900)
            Text(sub, fontSize = 10.sp, color = StreamForgeLightColors.Slate500)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun NativeSelectiveBackupDialog(
    snapshot: NativeAppSnapshot,
    favoritesCount: Int,
    onDismiss: () -> Unit,
    onRestored: (String) -> Unit,
    onExportTextToFile: (String, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sel by remember { mutableStateOf(NativeBackupModuleSelection()) }
    var pasteJson by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val totalSites = remember(snapshot.workspaces) { snapshot.workspaces.sumOf { it.sites.size } }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("按模块选择性备份与恢复", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate900)
                Text("勾选要导出或恢复的独立数据模块，未勾选模块不受影响", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate500)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SelectiveBackupModuleRow("工作区与视频源", "${snapshot.workspaces.size} 个仓库 · $totalSites 站", sel.workspaces, !busy) { sel = sel.copy(workspaces = it) }
                SelectiveBackupModuleRow("观看历史与进度", "${snapshot.watchHistory.size} 条记录", sel.history, !busy) { sel = sel.copy(history = it) }
                SelectiveBackupModuleRow("我的影片收藏", "$favoritesCount 部收藏", sel.favorites, !busy) { sel = sel.copy(favorites = it) }
                SelectiveBackupModuleRow("站点指纹记忆库", "${snapshot.memoryRecords.size} 条记忆规则", sel.memory, !busy) { sel = sel.copy(memory = it) }
                SelectiveBackupModuleRow("SOCKS5 代理配置", if (snapshot.proxyConfig.enabled) "已开启 :${snapshot.proxyConfig.port}" else "未开启", sel.proxy, !busy) { sel = sel.copy(proxy = it) }
                SelectiveBackupModuleRow("播放器与字幕偏好", "倍速/画面/离线字幕参数", sel.playerPrefs, !busy) { sel = sel.copy(playerPrefs = it) }

                HorizontalDivider(color = StreamForgeLightColors.Slate200)
                OutlinedTextField(
                    value = pasteJson,
                    onValueChange = { pasteJson = it },
                    label = { Text("粘贴备份 JSON 按勾选模块恢复（可选）", fontSize = 10.5.sp) },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                val json = withContext(Dispatchers.IO) {
                                    NativeStore.exportSelectiveBackupJson(context, sel)
                                }
                                copyPlainText(context, "模块化备份 JSON", json)
                            }
                        },
                        modifier = Modifier.weight(1f).height(34.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("复制导出", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                    }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                val json = withContext(Dispatchers.IO) {
                                    NativeStore.exportSelectiveBackupJson(context, sel)
                                }
                                onExportTextToFile(json, "streamforge-selective-backup.json")
                            }
                        },
                        modifier = Modifier.weight(1f).height(34.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("存为文件", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && pasteJson.trim().startsWith("{"),
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                shape = RoundedCornerShape(8.dp),
                onClick = {
                    busy = true
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            NativeStore.importSelectiveBackupJson(context, pasteJson.trim(), sel)
                        }
                        busy = false
                        res.onSuccess { msg ->
                            onRestored(msg)
                            onDismiss()
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: "模块恢复失败", Toast.LENGTH_LONG).show()
                        }
                    }
                },
            ) {
                Text(if (busy) "恢复中..." else "按模块恢复", fontSize = 11.5.sp)
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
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

@Composable
private fun NativeKeystoreGeneratorDialog(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var alias by remember { mutableStateOf("streamforge_release") }
    var storePass by remember { mutableStateOf(NativeStore.generateSecurePassword(20)) }
    var keyPass by remember { mutableStateOf("") }
    var cn by remember { mutableStateOf("CloudStreamForge") }
    var org by remember { mutableStateOf("StreamForge") }
    val (cmdText, secretsText) = remember(alias, storePass, keyPass, cn, org) {
        NativeStore.buildKeystoreCommandsAndSecrets(
            NativeKeystoreConfig(
                alias = alias,
                storePassword = storePass,
                keyPassword = keyPass.ifBlank { storePass },
                cn = cn,
                org = org,
            )
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Android Keystore 签名配置生成器", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate900)
                Text("生成 keytool 命令与 GitHub Actions Secrets 清单（纯本地离线生成）", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate500)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = alias,
                    onValueChange = { alias = it },
                    label = { Text("Key Alias", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = storePass,
                        onValueChange = { storePass = it },
                        label = { Text("Store Password", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                    )
                    OutlinedButton(
                        onClick = { storePass = NativeStore.generateSecurePassword(20) },
                        modifier = Modifier.height(40.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("随机", fontSize = 11.sp)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = cn,
                        onValueChange = { cn = it },
                        label = { Text("CN 名称", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                    )
                    OutlinedTextField(
                        value = org,
                        onValueChange = { org = it },
                        label = { Text("组织 O", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                    )
                }
                Surface(
                    color = StreamForgeLightColors.Slate50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = cmdText,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = StreamForgeLightColors.Slate800,
                        modifier = Modifier.padding(8.dp),
                    )
                }
                Surface(
                    color = StreamForgeLightColors.Blue50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = secretsText,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = StreamForgeLightColors.Blue700,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { copyPlainText(context, "GitHub Secrets 清单", secretsText) },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                ) {
                    Text("复制 Secrets", fontSize = 11.sp)
                }
                Button(
                    onClick = { copyPlainText(context, "Keystore 生成命令", cmdText) },
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                ) {
                    Text("复制命令", fontSize = 11.sp)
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
private fun NativeGestureMemoryDialog(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var mem by remember { mutableStateOf(NativeStore.getGestureMemory(context)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("手势行为记忆与播放器手感", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate900)
                Text("直接生效于纯原生 Compose 播放器，支持按站点记忆倍速", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate500)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Text("双击快进/快退步长（秒）", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate800)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 10, 15, 20, 30).forEach { sec ->
                        val active = mem.doubleTapSeekSec == sec
                        Surface(
                            color = if (active) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate100,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.clickable { mem = mem.copy(doubleTapSeekSec = sec) },
                        ) {
                            Text(
                                text = "${sec}s",
                                fontSize = 11.sp,
                                color = if (active) StreamForgeLightColors.White else StreamForgeLightColors.Slate700,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                Text("长按临时倍速", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate800)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1.5f, 2.0f, 2.5f, 3.0f).forEach { spd ->
                        val active = kotlin.math.abs(mem.longPressSpeed - spd) < 0.05f
                        Surface(
                            color = if (active) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate100,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.clickable { mem = mem.copy(longPressSpeed = spd) },
                        ) {
                            Text(
                                text = "${spd}x",
                                fontSize = 11.sp,
                                color = if (active) StreamForgeLightColors.White else StreamForgeLightColors.Slate700,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                Text("左右滑动快进灵敏度", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate800)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0.7f to "精细", 1.0f to "标准", 1.4f to "灵敏", 1.8f to "极速").forEach { (sens, label) ->
                        val active = kotlin.math.abs(mem.swipeSeekSensitivity - sens) < 0.1f
                        Surface(
                            color = if (active) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate100,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.clickable { mem = mem.copy(swipeSeekSensitivity = sens) },
                        ) {
                            Text(
                                text = "$label(${sens}x)",
                                fontSize = 11.sp,
                                color = if (active) StreamForgeLightColors.White else StreamForgeLightColors.Slate700,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                Text("控制栏自动隐藏（秒）", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate800)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(3, 4, 6, 8).forEach { sec ->
                        val active = mem.autoHideControlsSec == sec
                        Surface(
                            color = if (active) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate100,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.clickable { mem = mem.copy(autoHideControlsSec = sec) },
                        ) {
                            Text(
                                text = "${sec}s",
                                fontSize = 11.sp,
                                color = if (active) StreamForgeLightColors.White else StreamForgeLightColors.Slate700,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("自动记忆各站点常用倍速", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    Switch(
                        checked = mem.rememberPerSiteSpeed,
                        onCheckedChange = { mem = mem.copy(rememberPerSiteSpeed = it) },
                    )
                }

                if (mem.preferredSpeedByHost.isNotEmpty()) {
                    Text(
                        text = "已记录 ${mem.preferredSpeedByHost.size} 个域名倍速习惯：" +
                            mem.preferredSpeedByHost.entries.take(5).joinToString(" · ") { "${it.key}(${it.value}x)" },
                        fontSize = 10.5.sp,
                        color = StreamForgeLightColors.Slate500,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                shape = RoundedCornerShape(8.dp),
                onClick = {
                    NativeStore.saveGestureMemory(context, mem)
                    Toast.makeText(context, "已保存手势行为记忆", Toast.LENGTH_SHORT).show()
                    onDismiss()
                },
            ) {
                Text("保存配置", fontSize = 12.sp)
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
private fun NativeSmartBrainDialog(
    activeWorkspaceId: String,
    onDismiss: () -> Unit,
    onOptimized: (String, NativeAppSnapshot) -> Unit,
    onJumpToVerifyQueue: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<NativeSmartBrainReport?>(null) }
    var optimizing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        report = withContext(Dispatchers.IO) {
            NativeStore.analyzeSmartBrain(context)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!optimizing) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            val r = report
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("智能引擎诊断与自优化", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate900)
                    Text("全库源健康度、记忆命中率与自动去重补全", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate500)
                }
                if (r != null) {
                    SmallTag(
                        text = "${r.healthScore} 分",
                        bg = if (r.healthScore >= 75) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Amber50,
                        fg = if (r.healthScore >= 75) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Amber700,
                        border = if (r.healthScore >= 75) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Amber200,
                    )
                }
            }
        },
        text = {
            val r = report
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (r == null) {
                    Text("正在分析站点健康度与记忆库...", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate500)
                } else {
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(9.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = "启用源 ${r.enabledSites}/${r.totalSites} · 实测可播 ${r.verifiedPlayableSites} · CMS 缓存 ${r.cmsCachedSites}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Slate800,
                            )
                            Text(
                                text = "记忆指纹 ${r.memoryCount}（已验证 ${r.memoryVerifiedCount}）· 观影历史 ${r.historyCount}（已看完 ${r.completedHistoryCount}）",
                                fontSize = 10.5.sp,
                                color = StreamForgeLightColors.Slate600,
                            )
                        }
                    }
                    r.recommendations.forEach { rec ->
                        val (bg, fg, border) = when (rec.severity) {
                            "good" -> Triple(StreamForgeLightColors.Emerald50, StreamForgeLightColors.Emerald700, StreamForgeLightColors.Emerald200)
                            "warn" -> Triple(StreamForgeLightColors.Amber50, StreamForgeLightColors.Amber700, StreamForgeLightColors.Amber200)
                            else -> Triple(StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                        }
                        Surface(
                            color = bg,
                            border = BorderStroke(1.dp, border),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(rec.title, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = fg)
                                Text(rec.detail, fontSize = 10.5.sp, lineHeight = 15.sp, color = StreamForgeLightColors.Slate700)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    enabled = !optimizing,
                    onClick = onJumpToVerifyQueue,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                ) {
                    Text("真播队列", fontSize = 11.sp, color = StreamForgeLightColors.Emerald700)
                }
                Button(
                    enabled = !optimizing,
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    onClick = {
                        optimizing = true
                        scope.launch {
                            val (msg, updated) = withContext(Dispatchers.IO) {
                                NativeStore.applySmartBrainAutoOptimize(context, activeWorkspaceId)
                            }
                            report = withContext(Dispatchers.IO) {
                                NativeStore.analyzeSmartBrain(context)
                            }
                            optimizing = false
                            onOptimized(msg, updated)
                        }
                    },
                ) {
                    Text(if (optimizing) "优化中..." else "一键记忆自优化", fontSize = 11.sp)
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !optimizing, onClick = onDismiss) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}


