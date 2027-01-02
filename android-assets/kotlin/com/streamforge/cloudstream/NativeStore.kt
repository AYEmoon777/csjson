package com.streamforge.cloudstream

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import androidx.compose.ui.graphics.Color
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-native, zero-WebView JSON persistence store aligned 1:1 with the Web app's
 * localStorage keys and full-backup v2 schema so records migrate losslessly.
 *
 * Phase 3 optimizations:
 * - ThreadLocal SimpleDateFormat cache (zero per-row formatter allocations)
 * - Precomputed lowercase searchBlob on sites, history, and memory items
 * - Thread-safe ioLock + volatile snapshot cache + atomic temp-rename writes
 * - Full native mutation helpers (tags, completed, reset, site toggle/proxy/delete)
 * - Pure-native GitHub release update check routed via ProxyRouter
 */
data class NativeSiteItem(
    val id: String,
    val name: String,
    val baseUrl: String,
    val host: String,
    val enabled: Boolean,
    val useProxy: Boolean,
    val ruleCount: Int,
    val playableVerified: Boolean,
    val summaryLine: String,
    val searchBlob: String,
    val rawJson: JSONObject,
    val cmsApiUrl: String = "",
    val searchVerified: Boolean = false,
    val playbackTrailerOnly: Boolean = false,
    val homePageUrl: String = "",
    val searchTemplateLocked: Boolean = false,
    val dynamicPlayerEndpoint: String = "",
    val searchUrlTemplate: String = "",
)

data class NativeWorkspaceItem(
    val id: String,
    val label: String,
    val category: String,
    val githubRepoName: String,
    val config: JSONObject,
    val sites: List<NativeSiteItem>,
    val rawJson: JSONObject,
) {
    val enabledSiteCount: Int
        get() = sites.count { it.enabled }
}

data class NativeWatchHistoryItem(
    val key: String,
    val title: String,
    val siteName: String,
    val pageUrl: String,
    val detailUrl: String,
    val posterUrl: String,
    val streamUrl: String,
    val referer: String,
    val origin: String,
    val userAgent: String,
    val resolutionLabel: String,
    val episodeLabel: String,
    val isHls: Boolean,
    val currentTimeSeconds: Double,
    val durationSeconds: Double,
    val progressRatio: Double,
    val completed: Boolean,
    val watchCount: Int,
    val videoWidth: Int,
    val videoHeight: Int,
    val updatedAtMs: Long,
    val lastWatchedAt: String,
    val tags: List<String>,
    val useProxy: Boolean,
    val searchBlob: String,
    val rawJson: JSONObject,
)

data class NativeMemoryItem(
    val host: String,
    val siteName: String,
    val category: String,
    val useProxy: Boolean,
    val playableVerified: Boolean,
    val searchVerified: Boolean,
    val updatedAt: String,
    val searchBlob: String,
    val rawJson: JSONObject,
    val successCount: Int = 0,
    val lastVerifiedAt: String = "",
    val searchUrlTemplate: String = "",
    val searchMethod: String = "GET",
    val dynamicPlayerEndpoint: String = "",
    val dynamicPlayerMethod: String = "POST",
    val dynamicPlayerEncryption: String = "",
    val homePageUrl: String = "",
    val searchTemplateLocked: Boolean = false,
)

data class NativeProxyConfig(
    val enabled: Boolean = false,
    val host: String = "127.0.0.1",
    val port: Int = 10808,
    val username: String = "",
    val password: String = "",
)

data class NativeTagColorToken(
    val id: String,
    val pillBg: Color,
    val pillFg: Color,
    val pillBorder: Color,
    val pillActiveBg: Color,
    val pillActiveFg: Color,
    val dot: Color,
)

data class NativeSyncResult(
    val workspaceCount: Int,
    val siteCount: Int,
    val historyCount: Int,
    val memoryCount: Int,
)

data class NativeReleaseCheckResult(
    val ok: Boolean,
    val hasUpdate: Boolean = false,
    val latestTag: String = "",
    val currentVersion: String = "",
    val releaseName: String = "",
    val body: String = "",
    val apkUrl: String = "",
    val htmlUrl: String = "",
    val message: String = "",
    val buildCode: Int = 0,
    val expectedSha256: String = "",
    val certSha256: String = "",
    val publishedAt: String = "",
)

data class NativeProbeResult(
    val ok: Boolean,
    val url: String = "",
    val finalUrl: String = "",
    val title: String = "",
    val httpCode: Int = 0,
    val latencyMs: Long = 0L,
    val detectedHints: List<String> = emptyList(),
    val sampleM3u8Url: String = "",
    val message: String = "",
)

data class NativeGitHubSyncConfig(
    val token: String = "",
    val repoSlug: String = "",
    val branch: String = "main",
    val lastCloudSyncMs: Long = 0L,
)

data class NativeGitHubSyncResult(
    val ok: Boolean,
    val message: String,
    val repoSlug: String = "",
    val updatedAtMs: Long = 0L,
)

data class NativeVodEpisode(
    val name: String,
    val url: String,
    val isHls: Boolean,
    val referer: String = "",
    val origin: String = "",
    val preferNoReferer: Boolean = false,
)

data class NativeResolvedEpisodeStream(
    val url: String,
    val referer: String = "",
    val origin: String = "",
    val preferNoReferer: Boolean = false,
)

data class NativeVodPlayLine(
    val lineName: String,
    val episodes: List<NativeVodEpisode>,
    val hasDirectStream: Boolean,
)

data class NativeVodSearchItem(
    val id: String,
    val title: String,
    val posterUrl: String,
    val remarks: String,
    val typeName: String,
    val year: String,
    val area: String,
    val playLines: List<NativeVodPlayLine>,
    val sourceSiteName: String,
    val sourceBaseUrl: String,
    val score: String = "",
    val director: String = "",
    val actors: String = "",
    val plot: String = "",
    val detailUrl: String = "",
    val engineTag: String = "CMS",
    val posterFallbacks: List<String> = emptyList(),
    val releaseDate: String = "",
    val extraMeta: List<NativeMetaField> = emptyList(),
    val metaEnrichedAtMs: Long = 0L,
)

data class NativeVodCategory(
    val id: String,
    val name: String,
    val url: String = "",
    val kind: String = "cms",
)

data class NativeDebugLogEntry(
    val id: Long,
    val tsMs: Long,
    val level: String,
    val tag: String,
    val message: String,
)

data class NativeVodSearchResult(
    val ok: Boolean,
    val message: String,
    val endpointUrl: String = "",
    val latencyMs: Long = 0L,
    val items: List<NativeVodSearchItem> = emptyList(),
    val categories: List<NativeVodCategory> = emptyList(),
    val page: Int = 1,
    val pageCount: Int = 1,
    val total: Int = 0,
    val searchTemplateUrl: String = "",
    val discoveredSearchTemplates: List<String> = emptyList(),
)

data class NativeSearchDirCandidate(
    val template: String,
    val method: String = "GET",
    val kind: String = "html", // "cms" | "json" | "html"
    val label: String = "",
    val source: String = "preset", // "cached" | "html-form" | "html-link" | "script" | "cms" | "preset"
    val ok: Boolean = false,
    val httpCode: Int = 0,
    val itemCount: Int = 0,
    val matchedCount: Int = 0,
    val latencyMs: Long = 0L,
    val engineTag: String = "",
    val error: String = "",
)

data class NativeSniffDirectoryResult(
    val ok: Boolean,
    val message: String,
    val bestCmsApiUrl: String = "",
    val bestSearchTemplate: String = "",
    val candidates: List<NativeSearchDirCandidate> = emptyList(),
    val items: List<NativeVodSearchItem> = emptyList(),
    val autoKeyword: String = "",
    val latencyMs: Long = 0L,
    val homepageReachable: Boolean = false,
    val homepageHttpCode: Int = 0,
    val needsBrowserAuth: Boolean = false,
    val trace: List<String> = emptyList(),
    val discoveredCatalogs: List<NativeVodCategory> = emptyList(),
)

data class NativePlayerPrefs(
    val subtitleEnabled: Boolean = false,
    val subtitleMode: String = "bilingual",
    val subtitleFontSize: String = "md",
    val karaokeEnabled: Boolean = true,
    val localModel: String = "",
    val asrLanguage: String = "ja",
    val vadMode: String = "standard",
    val syncOffsetMs: Int = 0,
    val playbackSpeed: Float = 1.0f,
    val aspectMode: String = "fit",
    val introSkipSec: Int = 85,
    val enginePref: String = "auto",
    val cloudProvider: String = "free_cloud",
    val cloudEndpoint: String = "",
    val tinyAsrDecodeMode: String = "accurate",
    val asrUseItn: Boolean = false,
    val asrThreads: Int = 0,
    val streamingChunkMs: Int = 900,
    val streamingOverlapMs: Int = 320,
    val precision: String = SherpaLocalRecognizer.PRECISION_INT8,
    val openAsrQuant: String = OpenAsrLocalRecognizer.QUANT_Q4_K,
    val syncStrategy: String = LiveSubtitleEngine.SYNC_STRATEGY_AUTO,
)

data class NativeFavoriteItem(
    val key: String,
    val title: String,
    val posterUrl: String,
    val siteName: String,
    val baseUrl: String,
    val vodId: String,
    val remarks: String,
    val typeName: String,
    val year: String,
    val streamUrl: String,
    val episodeLabel: String,
    val isHls: Boolean,
    val useProxy: Boolean,
    val playlistJson: String,
    val episodeCount: Int,
    val addedAtMs: Long,
    val searchBlob: String,
)

data class NativeSavedPlaylist(
    val playlistJson: String,
    val episodeIndex: Int = -1,
    val baseTitle: String = "",
    val episodeCount: Int = 0,
    val updatedAtMs: Long = 0L,
    val playLinesJson: String = "",
    val activeLineIndex: Int = 0,
)

data class NativeImportSitesResult(
    val ok: Boolean,
    val message: String,
    val addedCount: Int = 0,
    val skippedCount: Int = 0,
    val workspaceId: String = "",
    val snapshot: NativeAppSnapshot? = null,
)

data class NativeBatchProbeItem(
    val siteId: String,
    val siteName: String,
    val baseUrl: String,
    val ok: Boolean,
    val httpCode: Int = 0,
    val latencyMs: Long = 0L,
    val hasCmsHint: Boolean = false,
    val hasHlsHint: Boolean = false,
    val hasCloudflare: Boolean = false,
    val sampleM3u8Url: String = "",
    val message: String = "",
)

data class NativeBatchProbeResult(
    val ok: Boolean,
    val message: String,
    val probedCount: Int = 0,
    val reachableCount: Int = 0,
    val cmsHintCount: Int = 0,
    val items: List<NativeBatchProbeItem> = emptyList(),
)

data class NativeAutoExtractResult(
    val ok: Boolean,
    val url: String,
    val finalUrl: String = "",
    val siteName: String = "",
    val host: String = "",
    val cmsApiUrl: String = "",
    val cmsType: String = "",
    val listSelector: String = "",
    val detailSelector: String = "",
    val searchUrlTemplate: String = "",
    val detectedStreams: List<String> = emptyList(),
    val hints: List<String> = emptyList(),
    val hasCloudflare: Boolean = false,
    val latencyMs: Long = 0L,
    val ruleCount: Int = 0,
    val message: String = "",
    val siteJson: JSONObject? = null,
    val dynamicPlayer: JSONObject? = null,
)

data class NativeAutoPipelineSummary(
    val totalUrls: Int,
    val extractedCount: Int,
    val addedToWorkspaceCount: Int,
    val memorySavedCount: Int,
    val failedCount: Int,
    val items: List<NativeAutoExtractResult>,
    val snapshot: NativeAppSnapshot? = null,
)

data class NativeStreamVerifyResult(
    val ok: Boolean,
    val streamUrl: String,
    val finalUrl: String = "",
    val statusCode: Int = 0,
    val latencyMs: Long = 0L,
    val containerType: String = "",
    val isHls: Boolean = false,
    val isMasterPlaylist: Boolean = false,
    val variantCount: Int = 0,
    val segmentCount: Int = 0,
    val firstSegmentOk: Boolean = false,
    val firstSegmentBytes: Int = 0,
    val resolutionLabel: String = "",
    val codecHint: String = "",
    val estimatedDurationSec: Int = 0,
    val encrypted: Boolean = false,
    val message: String = "",
)

data class NativeSiteVerifyQueueItem(
    val siteId: String,
    val siteName: String,
    val baseUrl: String,
    val ok: Boolean,
    val statusLabel: String = "",
    val sampleTitle: String = "",
    val sampleStreamUrl: String = "",
    val streamVerify: NativeStreamVerifyResult? = null,
    val cmsApiUrl: String = "",
    val engineTag: String = "",
    val latencyMs: Long = 0L,
    val message: String = "",
)

data class NativeSiteVerifyQueueSummary(
    val totalSites: Int,
    val playableCount: Int,
    val cmsCount: Int,
    val htmlSsrCount: Int,
    val failedCount: Int,
    val latencyMs: Long = 0L,
    val items: List<NativeSiteVerifyQueueItem> = emptyList(),
    val snapshot: NativeAppSnapshot? = null,
)

data class NativeBackupModuleSelection(
    val workspaces: Boolean = true,
    val history: Boolean = true,
    val favorites: Boolean = true,
    val memory: Boolean = true,
    val proxy: Boolean = true,
    val playerPrefs: Boolean = true,
)

data class NativeKeystoreConfig(
    val alias: String = "streamforge_release",
    val storePassword: String = "",
    val keyPassword: String = "",
    val cn: String = "CloudStreamForge",
    val ou: String = "Mobile",
    val org: String = "StreamForge",
    val city: String = "Shanghai",
    val state: String = "Shanghai",
    val country: String = "CN",
    val validityDays: Int = 10000,
)

data class NativeGestureMemory(
    val swipeSeekSensitivity: Float = 1.0f,
    val volumeStep: Float = 1.0f,
    val brightnessStep: Float = 1.0f,
    val doubleTapSeekSec: Int = 10,
    val longPressSpeed: Float = 2.0f,
    val autoHideControlsSec: Int = 4,
    val rememberPerSiteSpeed: Boolean = true,
    val preferredSpeedByHost: Map<String, Float> = emptyMap(),
)

data class NativeSmartBrainRecommendation(
    val id: String,
    val title: String,
    val detail: String,
    val severity: String, // "good" | "warn" | "tip"
)

data class NativeSmartBrainReport(
    val healthScore: Int,
    val totalSites: Int,
    val enabledSites: Int,
    val verifiedPlayableSites: Int,
    val cmsCachedSites: Int,
    val memoryCount: Int,
    val memoryVerifiedCount: Int,
    val historyCount: Int,
    val completedHistoryCount: Int,
    val proxyEnabled: Boolean,
    val recommendations: List<NativeSmartBrainRecommendation>,
)

data class NativeAggregateSearchResult(
    val ok: Boolean,
    val message: String,
    val latencyMs: Long = 0L,
    val searchedSiteCount: Int = 0,
    val hitSiteCount: Int = 0,
    val items: List<NativeVodSearchItem> = emptyList(),
    val discoveredEndpoints: Map<String, String> = emptyMap(),
)

data class NativeAppSnapshot(
    val workspaces: List<NativeWorkspaceItem>,
    val activeWorkspaceId: String,
    val watchHistory: List<NativeWatchHistoryItem>,
    val tagColorMap: Map<String, Int>,
    val memoryRecords: List<NativeMemoryItem>,
    val proxyConfig: NativeProxyConfig,
    val updateRepo: String,
    val lastSyncedAtMs: Long = 0L,
) {
    val nonEmptyRepoCount: Int
        get() = workspaces.count { it.sites.isNotEmpty() }

    val totalSiteCount: Int
        get() = workspaces.sumOf { it.sites.size }

    val activeWorkspace: NativeWorkspaceItem?
        get() = workspaces.firstOrNull { it.id == activeWorkspaceId } ?: workspaces.firstOrNull()
}

object NativeStore {
    private const val STORE_DIR = "native_store_v1"
    private const val FILE_WORKSPACES = "cloudstream_forge_workspaces_v1.json"
    private const val FILE_HISTORY = "cloudstream_forge_watch_history_v1.json"
    private const val FILE_TAG_COLORS = "cloudstream_forge_watch_history_tag_colors_v1.json"
    private const val FILE_MEMORY = "cloudstream_forge_site_memory_v1.json"
    private const val FILE_PLAYLISTS = "native_history_playlists_v1.json"
    private const val FILE_FAVORITES = "native_favorites_v1.json"
    private const val PREFS_META = "streamforge_native_meta_v1"
    private const val KEY_ACTIVE_WS = "active_workspace_id"
    private const val KEY_UPDATE_REPO = "update_repo"
    private const val KEY_LAST_SYNC_MS = "last_synced_at_ms"
    private const val KEY_GH_TOKEN = "github_cloud_token"
    private const val KEY_GH_SYNC_REPO = "github_cloud_sync_repo"
    private const val KEY_GH_SYNC_BRANCH = "github_cloud_sync_branch"
    private const val KEY_GH_LAST_CLOUD_SYNC = "github_last_cloud_sync_ms"
    private const val KEY_PREFER_NATIVE_START = "prefer_native_start"
    private const val KEY_RECENT_SEARCHES = "recent_vod_searches"
    private const val KEY_PLAYER_SUBTITLE_PREFS = "native_player_subtitle_prefs_v1"
    private const val KEY_DISMISSED_UPDATE_TAG = "dismissed_update_tag_v1"
    private const val KEY_AUTO_UPDATE_CHECK = "auto_update_check_enabled_v1"
    private const val KEY_LAST_UPDATE_CHECK_MS = "last_update_check_at_ms_v1"
    private const val KEY_GESTURE_MEMORY = "native_gesture_memory_v1"
    private const val KEY_HISTORY_LAYOUT = "watch_history_layout_v1"
    private const val KEY_GH_SYNC_PRIVATE = "github_cloud_sync_private_v1"
    private const val KEY_SEARCH_PAGE_SIZE = "search_page_size_v1"
    private const val KEY_VOD_LAYOUT_MODE = "vod_layout_mode_v1"
    private const val MAX_RECENT_SEARCHES = 10
    private const val CLOUD_BACKUP_PATH = "cloudstream-forge-backup.json"
    private const val COMPLETE_THRESHOLD_RATIO = 0.95
    private const val MAX_TAGS_PER_ITEM = 8
    private const val MAX_HISTORY_ITEMS = 300
    private const val MAX_SAVED_PLAYLISTS = 24
    private const val MAX_FAVORITES = 120
    private const val MAX_PLAYLIST_JSON_CHARS = 256 * 1024
    private const val MAX_SITES_PER_WORKSPACE = 200
    private const val MAX_BATCH_PROBE_SITES = 20
    private const val MAX_IMPORT_BYTES = 1024 * 1024
    private const val MAX_DEBUG_LOGS = 200
    private val CMS_API_SUFFIXES = listOf(
        "/api.php/provide/vod/",
        "/api.php/provide/vod/at/json/",
        "/inc/apijson.php",
    )
    const val MOBILE_CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    val PRESET_TAGS: List<String> = listOf("电影", "剧集", "动漫", "综艺", "纪录", "收藏", "精彩", "待看")

    private val ioLock = Any()
    private val debugLogLock = Any()
    private val debugLogBuffer = ArrayDeque<NativeDebugLogEntry>(MAX_DEBUG_LOGS)
    private var debugLogSeq: Long = 0L
    private val debugTimeFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    }
    private val REPO_SLUG_REGEX = Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$")
    private val BRANCH_NAME_REGEX = Regex("^[A-Za-z0-9._/-]{1,80}$")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val VERSION_NUM_REGEX = Regex("\\d+")
    private val PLUGIN_NAME_REGEX = Regex("[^A-Za-z0-9\\u4e00-\\u9fa5_-]+")
    private val HTML_TITLE_REGEX = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val M3U8_URL_REGEX = Regex("https?://[^\\s\"'<>\\\\]+\\.m3u8(?:\\?[^\\s\"'<>\\\\]*)?", RegexOption.IGNORE_CASE)
    private val tagDefaultIndexCache = android.util.LruCache<String, Int>(256)

    @Volatile
    private var cachedSnapshot: NativeAppSnapshot? = null

    @Volatile
    private var cachedPlaylists: LinkedHashMap<String, NativeSavedPlaylist>? = null

    @Volatile
    private var cachedFavorites: List<NativeFavoriteItem>? = null

    /** Appends a bounded in-memory operational log entry (zero disk IO; never pass secrets/tokens). */
    fun appendLog(level: String, tag: String, message: String) {
        val cleanLevel = when (level.uppercase(Locale.US)) {
            "ERROR", "WARN", "INFO" -> level.uppercase(Locale.US)
            else -> "INFO"
        }
        val cleanTag = tag.trim().ifBlank { "APP" }.take(24)
        val cleanMsg = message.trim().replace('\n', ' ').take(320)
        if (cleanMsg.isEmpty()) return
        synchronized(debugLogLock) {
            if (debugLogBuffer.size >= MAX_DEBUG_LOGS) {
                debugLogBuffer.removeFirst()
            }
            debugLogSeq += 1L
            debugLogBuffer.addLast(
                NativeDebugLogEntry(
                    id = debugLogSeq,
                    tsMs = System.currentTimeMillis(),
                    level = cleanLevel,
                    tag = cleanTag,
                    message = cleanMsg,
                )
            )
        }
    }

    /** Returns operational debug logs ordered newest-first for UI inspection. */
    fun getDebugLogs(): List<NativeDebugLogEntry> {
        synchronized(debugLogLock) {
            if (debugLogBuffer.isEmpty()) return emptyList()
            val out = ArrayList<NativeDebugLogEntry>(debugLogBuffer.size)
            for (i in debugLogBuffer.size - 1 downTo 0) {
                out.add(debugLogBuffer[i])
            }
            return out
        }
    }

    fun getDebugLogCount(): Int {
        synchronized(debugLogLock) {
            return debugLogBuffer.size
        }
    }

    fun clearDebugLogs() {
        synchronized(debugLogLock) {
            debugLogBuffer.clear()
        }
    }

    fun formatDebugLogsText(): String {
        val entries = getDebugLogs()
        if (entries.isEmpty()) return "暂无运行日志"
        val fmt = debugTimeFmt.get() ?: SimpleDateFormat("HH:mm:ss", Locale.US)
        val sb = StringBuilder(entries.size * 72)
        for (e in entries) {
            sb.append('[')
                .append(fmt.format(Date(e.tsMs)))
                .append("] [")
                .append(e.level)
                .append("] [")
                .append(e.tag)
                .append("] ")
                .append(e.message)
                .append('\n')
        }
        return sb.toString().trimEnd()
    }

    fun formatDebugLogExportText(): String {
        val entries = getDebugLogs()
        val fullFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val header = buildString {
            appendLine("=== CloudStreamForge 运行日志导出 ===")
            appendLine("导出时间：${fullFmt.format(Date())}")
            appendLine("日志条数：${entries.size}")
            appendLine("统计：INFO=${entries.count { it.level == "INFO" }} | WARN=${entries.count { it.level == "WARN" }} | ERROR=${entries.count { it.level == "ERROR" }}")
            appendLine("======================================")
        }
        return if (entries.isEmpty()) {
            header + "暂无运行日志"
        } else {
            header + formatDebugLogsText()
        }
    }

    fun saveDebugLogsToFile(context: Context): File {
        val exportDir = File(context.applicationContext.cacheDir, "debug_logs")
        if (!exportDir.exists()) exportDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val out = File(exportDir, "streamforge_debug_$stamp.log")
        out.writeText(formatDebugLogExportText(), Charsets.UTF_8)
        return out
    }

    private val utcIsoMillisFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat {
            return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        }
    }

    private val utcIsoSecFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat {
            return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        }
    }

    private val utcPlainFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat {
            return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        }
    }

    private val shortMonthDayFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat {
            return SimpleDateFormat("MM-dd", Locale.US)
        }
    }

    /**
     * Exact 14-color Tailwind palette mirroring WATCH_HISTORY_TAG_PALETTE in src/lib/watchHistory.ts.
     */
    val TAG_PALETTE: List<NativeTagColorToken> = listOf(
        // 0: rose
        NativeTagColorToken("rose", Color(0xFFFFF1F2), Color(0xFFBE123C), Color(0xFFFECDD3), Color(0xFFE11D48), Color(0xFFFFFFFF), Color(0xFFF43F5E)),
        // 1: blue
        NativeTagColorToken("blue", Color(0xFFEFF6FF), Color(0xFF1D4ED8), Color(0xFFBFDBFE), Color(0xFF2563EB), Color(0xFFFFFFFF), Color(0xFF3B82F6)),
        // 2: emerald
        NativeTagColorToken("emerald", Color(0xFFECFDF5), Color(0xFF047857), Color(0xFFA7F3D0), Color(0xFF059669), Color(0xFFFFFFFF), Color(0xFF10B981)),
        // 3: amber
        NativeTagColorToken("amber", Color(0xFFFFFBEB), Color(0xFF92400E), Color(0xFFFDE68A), Color(0xFFF59E0B), Color(0xFF020617), Color(0xFFF59E0B)),
        // 4: violet
        NativeTagColorToken("violet", Color(0xFFF5F3FF), Color(0xFF6D28D9), Color(0xFFDDD6FE), Color(0xFF7C3AED), Color(0xFFFFFFFF), Color(0xFF8B5CF6)),
        // 5: cyan
        NativeTagColorToken("cyan", Color(0xFFECFEFF), Color(0xFF0E7490), Color(0xFFA5F3FC), Color(0xFF0891B2), Color(0xFFFFFFFF), Color(0xFF06B6D4)),
        // 6: orange
        NativeTagColorToken("orange", Color(0xFFFFF7ED), Color(0xFFC2410C), Color(0xFFFED7AA), Color(0xFFF97316), Color(0xFFFFFFFF), Color(0xFFF97316)),
        // 7: pink
        NativeTagColorToken("pink", Color(0xFFFDF2F8), Color(0xFFBE185D), Color(0xFFFBCFE8), Color(0xFFEC4899), Color(0xFFFFFFFF), Color(0xFFEC4899)),
        // 8: teal
        NativeTagColorToken("teal", Color(0xFFF0FDFA), Color(0xFF0F766E), Color(0xFF99F6E4), Color(0xFF0D9488), Color(0xFFFFFFFF), Color(0xFF14B8A6)),
        // 9: indigo
        NativeTagColorToken("indigo", Color(0xFFEEF2FF), Color(0xFF4338CA), Color(0xFFC7D2FE), Color(0xFF4F46E5), Color(0xFFFFFFFF), Color(0xFF6366F1)),
        // 10: lime
        NativeTagColorToken("lime", Color(0xFFF7FEE7), Color(0xFF3F6212), Color(0xFFD9F99D), Color(0xFF65A30D), Color(0xFFFFFFFF), Color(0xFF84CC16)),
        // 11: fuchsia
        NativeTagColorToken("fuchsia", Color(0xFFFDF4FF), Color(0xFFA21CAF), Color(0xFFF5D0FE), Color(0xFFC026D3), Color(0xFFFFFFFF), Color(0xFFD946EF)),
        // 12: sky
        NativeTagColorToken("sky", Color(0xFFF0F9FF), Color(0xFF0369A1), Color(0xFFBAE6FD), Color(0xFF0284C7), Color(0xFFFFFFFF), Color(0xFF0EA5E9)),
        // 13: slate
        NativeTagColorToken("slate", Color(0xFFF1F5F9), Color(0xFF334155), Color(0xFFE2E8F0), Color(0xFF334155), Color(0xFFFFFFFF), Color(0xFF64748B)),
    )

    fun resolveTagColorPalette(tag: String, colorMap: Map<String, Int>): NativeTagColorToken {
        val normalized = normalizeTagName(tag)
        var hasUpper = false
        for (i in normalized.indices) {
            val c = normalized[i]
            if (c in 'A'..'Z') {
                hasUpper = true
                break
            }
        }
        val key = if (hasUpper) normalized.lowercase(Locale.US) else normalized
        val mapped = colorMap[key]
        val idx = if (mapped != null && mapped in TAG_PALETTE.indices) {
            mapped
        } else {
            val cacheKey = if (key.isEmpty()) "tag" else key
            val cached = tagDefaultIndexCache.get(cacheKey)
            if (cached != null) {
                cached
            } else {
                val computed = (hashTagString(cacheKey) % TAG_PALETTE.size.toLong()).toInt()
                tagDefaultIndexCache.put(cacheKey, computed)
                computed
            }
        }
        return TAG_PALETTE[idx]
    }

    fun normalizeTagName(tag: String): String {
        val len = tag.length
        if (len in 1..16 && tag[0] > ' ' && tag[len - 1] > ' ') {
            var clean = true
            var prevSpace = false
            for (i in 0 until len) {
                val c = tag[i]
                if (c.isWhitespace()) {
                    if (c != ' ' || prevSpace) {
                        clean = false
                        break
                    }
                    prevSpace = true
                } else {
                    prevSpace = false
                }
            }
            if (clean) return tag
        }
        return tag.trim().replace(WHITESPACE_REGEX, " ").take(16)
    }

    /** Exact FNV-1a 32-bit unsigned hash matching hashTagString in src/lib/watchHistory.ts. */
    private fun hashTagString(input: String): Long {
        var h = 2166136261L
        for (i in input.indices) {
            h = (h xor (input[i].code.toLong() and 0xFFFFL)) and 0xFFFFFFFFL
            h = (h * 16777619L) and 0xFFFFFFFFL
        }
        return h
    }

    private fun dir(context: Context): File {
        val d = File(context.applicationContext.filesDir, STORE_DIR)
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun readText(file: File): String? {
        return try {
            if (!file.exists()) null else file.readText(Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    private fun writeText(file: File, text: String) {
        try {
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Throwable) {
            // Keep UI responsive on rare storage failures
        }
    }

    fun getCachedSnapshot(): NativeAppSnapshot? = cachedSnapshot

    fun loadSnapshot(context: Context, forceReload: Boolean = false): NativeAppSnapshot {
        if (!forceReload) {
            cachedSnapshot?.let { return it }
        }
        synchronized(ioLock) {
            if (!forceReload) {
                cachedSnapshot?.let { return it }
            }
            ProxyRouter.init(context)
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            val storeDir = dir(appCtx)

            val workspaces = parseWorkspaces(readText(File(storeDir, FILE_WORKSPACES)))
            val activeId = prefs.getString(KEY_ACTIVE_WS, "") ?: ""
            val resolvedActiveId = if (workspaces.any { it.id == activeId }) {
                activeId
            } else {
                workspaces.firstOrNull()?.id ?: ""
            }
            val history = parseWatchHistory(readText(File(storeDir, FILE_HISTORY)))
            val tagColors = parseTagColorMap(readText(File(storeDir, FILE_TAG_COLORS)))
            val memory = parseMemory(readText(File(storeDir, FILE_MEMORY)))
            val proxy = NativeProxyConfig(
                enabled = ProxyRouter.isEnabled(),
                host = ProxyRouter.getHost().ifBlank { "127.0.0.1" },
                port = ProxyRouter.getPort().takeIf { it in 1..65535 } ?: 10808,
                username = ProxyRouter.getUsername() ?: "",
                password = "",
            )
            val updateRepo = prefs.getString(KEY_UPDATE_REPO, "") ?: ""
            val lastSyncMs = prefs.getLong(KEY_LAST_SYNC_MS, 0L)

            val snap = NativeAppSnapshot(
                workspaces = workspaces,
                activeWorkspaceId = resolvedActiveId,
                watchHistory = history,
                tagColorMap = tagColors,
                memoryRecords = memory,
                proxyConfig = proxy,
                updateRepo = updateRepo,
                lastSyncedAtMs = lastSyncMs,
            )
            cachedSnapshot = snap
            return snap
        }
    }

    /** Extracts a site's normalized HTTP(S) base URL across Web (`mainUrl`) and Native (`baseUrl`/`url`) schemas. */
    fun readSiteUrlFromJson(s: JSONObject): String {
        val candidates = arrayOf(
            s.optString("mainUrl", ""),
            s.optString("baseUrl", ""),
            s.optString("url", ""),
            s.optString("api", ""),
            s.optString("siteUrl", ""),
            s.optString("homePageUrl", ""),
        )
        for (raw in candidates) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) continue
            val norm = normalizeHttpUrlInput(trimmed)
            if (norm.isNotEmpty() && extractHost(norm).isNotEmpty()) {
                return norm
            }
        }
        return ""
    }

    /** Writes mainUrl, baseUrl, and url consistently so Web and Native stay 100% lossless in both directions. */
    private fun ensureSiteUrlTriplet(s: JSONObject, explicitUrl: String = ""): String {
        val resolved = explicitUrl.trim().takeIf { it.isNotEmpty() }?.let { normalizeHttpUrlInput(it) }
            ?.takeIf { it.isNotEmpty() }
            ?: readSiteUrlFromJson(s)
        if (resolved.isNotEmpty()) {
            s.put("mainUrl", resolved)
            s.put("baseUrl", resolved)
            s.put("url", resolved)
        }
        return resolved
    }

    /** Normalizes all site objects inside a workspaces JSON array and recovers blank URLs from existing native sites by id/name. */
    private fun normalizeWorkspacesJsonArray(
        incoming: JSONArray,
        existingWorkspaces: List<NativeWorkspaceItem> = emptyList(),
    ): JSONArray {
        val existingById = HashMap<String, String>()
        val existingByName = HashMap<String, String>()
        for (ws in existingWorkspaces) {
            for (site in ws.sites) {
                val u = site.baseUrl.trim()
                if (u.isEmpty()) continue
                if (site.id.isNotBlank()) existingById[site.id] = u
                if (site.name.isNotBlank()) existingByName[site.name.lowercase(Locale.US)] = u
            }
        }
        val out = JSONArray()
        for (i in 0 until incoming.length()) {
            val wsObj = incoming.optJSONObject(i) ?: continue
            val wsCopy = copyJsonObject(wsObj)
            val sitesArr = wsCopy.optJSONArray("sites") ?: JSONArray()
            val fixedSites = JSONArray()
            for (j in 0 until sitesArr.length()) {
                val sObj = sitesArr.optJSONObject(j) ?: continue
                val sCopy = copyJsonObject(sObj)
                var url = ensureSiteUrlTriplet(sCopy)
                if (url.isEmpty()) {
                    val sid = sCopy.optString("id", "").trim()
                    val sName = sCopy.optString("name", "").trim().lowercase(Locale.US)
                    val recovered = existingById[sid] ?: existingByName[sName] ?: ""
                    if (recovered.isNotEmpty()) {
                        url = ensureSiteUrlTriplet(sCopy, recovered)
                    }
                }
                fixedSites.put(sCopy)
            }
            wsCopy.put("sites", fixedSites)
            out.put(wsCopy)
        }
        return out
    }

    /**
     * Lossless one-tap snapshot bridge invoked from WebView before opening NativeMainActivity.
     * Safe to call from Java via `NativeStore.syncFromWebJson(...)` on a background thread.
     */
    @JvmStatic
    @JvmOverloads
    fun syncFromWebJson(
        context: Context,
        workspacesJson: String?,
        activeWorkspaceId: String?,
        watchHistoryJson: String?,
        tagColorsJson: String?,
        siteMemoryJson: String?,
        updateRepo: String?,
        githubClientId: String? = null,
        githubToken: String? = null,
        githubRefreshToken: String? = null,
        githubUserLogin: String? = null,
        githubUserName: String? = null,
    ): NativeSyncResult {
        synchronized(ioLock) {
            val appCtx = context.applicationContext
            val storeDir = dir(appCtx)
            val prefs = appCtx.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            val prevSnap = loadSnapshot(appCtx, forceReload = false)

            if (!workspacesJson.isNullOrBlank()) {
                val valid = validateJsonArray(workspacesJson)
                if (valid != null) {
                    val normalized = normalizeWorkspacesJsonArray(valid, prevSnap.workspaces)
                    var incomingSiteCount = 0
                    for (i in 0 until normalized.length()) {
                        incomingSiteCount += normalized.optJSONObject(i)?.optJSONArray("sites")?.length() ?: 0
                    }
                    // Never wipe populated native workspaces with an empty Web shell snapshot
                    if (normalized.length() > 0 && (incomingSiteCount > 0 || prevSnap.totalSiteCount == 0)) {
                        writeText(File(storeDir, FILE_WORKSPACES), normalized.toString())
                    }
                }
            }
            if (!watchHistoryJson.isNullOrBlank()) {
                val valid = validateJsonArray(watchHistoryJson)
                if (valid != null && (valid.length() > 0 || prevSnap.watchHistory.isEmpty())) {
                    writeText(File(storeDir, FILE_HISTORY), valid.toString())
                }
            }
            if (!tagColorsJson.isNullOrBlank()) {
                val valid = validateJsonObject(tagColorsJson)
                if (valid != null && (valid.length() > 0 || prevSnap.tagColorMap.isEmpty())) {
                    writeText(File(storeDir, FILE_TAG_COLORS), valid.toString())
                }
            }
            if (!siteMemoryJson.isNullOrBlank()) {
                val extractedMem = extractMemoryArrayFromRaw(siteMemoryJson)
                if (extractedMem != null) {
                    val normalizedMem = normalizeMemoryJsonArray(extractedMem)
                    if (normalizedMem.length() > 0 || prevSnap.memoryRecords.isEmpty()) {
                        writeText(File(storeDir, FILE_MEMORY), normalizedMem.toString())
                    }
                }
            }
            if (!activeWorkspaceId.isNullOrBlank()) {
                editor.putString(KEY_ACTIVE_WS, activeWorkspaceId.trim())
            }
            if (!updateRepo.isNullOrBlank()) {
                editor.putString(KEY_UPDATE_REPO, updateRepo.trim())
            }
            // Carry over GitHub OAuth Client ID and login session from Web localStorage if present
            val cleanGhClientId = githubClientId?.trim().orEmpty()
            val cleanGhToken = githubToken?.trim().orEmpty()
            val cleanGhRefresh = githubRefreshToken?.trim().orEmpty()
            val cleanGhLogin = githubUserLogin?.trim().orEmpty()
            val cleanGhName = githubUserName?.trim().orEmpty()
            if (cleanGhClientId.isNotEmpty() || cleanGhToken.isNotEmpty() || cleanGhLogin.isNotEmpty()) {
                NativeGitHubDirectPublisherEngine.saveSession(
                    context = appCtx,
                    clientId = cleanGhClientId.takeIf { it.isNotEmpty() },
                    token = cleanGhToken.takeIf { it.isNotEmpty() },
                    refreshToken = cleanGhRefresh.takeIf { it.isNotEmpty() },
                    userLogin = cleanGhLogin.takeIf { it.isNotEmpty() },
                    userName = cleanGhName.takeIf { it.isNotEmpty() },
                )
                if (cleanGhToken.isNotEmpty()) {
                    val existingSyncCfg = getGitHubSyncConfig(appCtx)
                    if (existingSyncCfg.token.isBlank()) {
                        val fallbackSlug = existingSyncCfg.repoSlug.ifBlank {
                            if (cleanGhLogin.isNotEmpty()) "$cleanGhLogin/cloudstream-forge-cloud-sync" else ""
                        }
                        saveGitHubSyncConfig(
                            context = appCtx,
                            rawToken = cleanGhToken,
                            rawRepoSlug = fallbackSlug,
                            rawBranch = existingSyncCfg.branch.ifBlank { "main" },
                        )
                    }
                }
            }
            editor.putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
            editor.apply()

            cachedSnapshot = null
            val snap = loadSnapshot(appCtx, forceReload = true)
            return NativeSyncResult(
                workspaceCount = snap.workspaces.size,
                siteCount = snap.totalSiteCount,
                historyCount = snap.watchHistory.size,
                memoryCount = snap.memoryRecords.size,
            )
        }
    }

    /** Exports the latest native store snapshot (with mainUrl/baseUrl/url guaranteed) so WebView can stay in sync when returning. */
    @JvmStatic
    fun exportSnapshotForWebJson(context: Context): Map<String, String> {
        synchronized(ioLock) {
            val appCtx = context.applicationContext
            val snap = loadSnapshot(appCtx, forceReload = false)
            val wsArr = JSONArray()
            for (ws in snap.workspaces) {
                val wsCopy = copyJsonObject(ws.rawJson)
                val sitesArr = JSONArray()
                for (s in ws.sites) {
                    val sCopy = copyJsonObject(s.rawJson)
                    ensureSiteUrlTriplet(sCopy, s.baseUrl)
                    sitesArr.put(sCopy)
                }
                wsCopy.put("sites", sitesArr)
                wsArr.put(wsCopy)
            }
            val histArr = JSONArray()
            for (h in snap.watchHistory) histArr.put(h.rawJson)
            val memArr = JSONArray()
            for (m in snap.memoryRecords) {
                memArr.put(ensureMemoryDualKeys(copyJsonObject(m.rawJson), m.host))
            }
            val tagObj = JSONObject()
            for ((k, v) in snap.tagColorMap) tagObj.put(k, v)
            val ghSess = NativeGitHubDirectPublisherEngine.loadSavedSession(appCtx)
            return mapOf(
                "workspacesJson" to wsArr.toString(),
                "activeWorkspaceId" to snap.activeWorkspaceId,
                "watchHistoryJson" to histArr.toString(),
                "tagColorsJson" to tagObj.toString(),
                "siteMemoryJson" to memArr.toString(),
                "updateRepo" to snap.updateRepo,
                "githubClientId" to ghSess["clientId"].orEmpty(),
                "githubToken" to ghSess["token"].orEmpty(),
                "githubRefreshToken" to ghSess["refreshToken"].orEmpty(),
                "githubUserLogin" to ghSess["userLogin"].orEmpty(),
                "githubUserName" to ghSess["userName"].orEmpty(),
            )
        }
    }

    fun setActiveWorkspace(context: Context, workspaceId: String): NativeAppSnapshot {
        synchronized(ioLock) {
            context.applicationContext
                .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ACTIVE_WS, workspaceId)
                .apply()
            val cur = cachedSnapshot
            return if (cur != null) {
                val updated = cur.copy(activeWorkspaceId = workspaceId)
                cachedSnapshot = updated
                updated
            } else {
                loadSnapshot(context, forceReload = true)
            }
        }
    }

    /** Collects lowercase hosts of all direct (useProxy == false) sites, including homePageUrl and streamHints.iframeHosts. */
    fun collectDirectHostsFromWorkspaces(workspaces: List<NativeWorkspaceItem>): List<String> {
        val hosts = LinkedHashSet<String>()
        fun addHost(raw: String?) {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) return
            val h = extractHost(
                if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
                    clean
                } else {
                    "https://$clean"
                }
            ).lowercase(Locale.US)
            if (h.isNotEmpty() && h != "localhost" && h != "127.0.0.1") {
                hosts.add(h)
            }
        }
        for (ws in workspaces) {
            for (site in ws.sites) {
                if (site.useProxy) continue
                addHost(site.baseUrl)
                if (site.homePageUrl.isNotBlank()) addHost(site.homePageUrl)
                val ifrArr = site.rawJson.optJSONObject("streamHints")?.optJSONArray("iframeHosts")
                if (ifrArr != null) {
                    for (i in 0 until ifrArr.length()) {
                        addHost(ifrArr.optString(i, ""))
                    }
                }
            }
        }
        return hosts.toList()
    }

    private fun refreshProxyDirectHostsIfEnabled(context: Context, workspaces: List<NativeWorkspaceItem>) {
        if (!ProxyRouter.isEnabled()) return
        try {
            val directHosts = collectDirectHostsFromWorkspaces(workspaces)
            ProxyRouter.configure(
                context.applicationContext,
                true,
                ProxyRouter.getHost(),
                ProxyRouter.getPort(),
                ProxyRouter.getUsername() ?: "",
                "",
                directHosts,
            )
        } catch (_: Throwable) {
        }
    }

    fun saveProxyConfig(
        context: Context,
        config: NativeProxyConfig,
        directHosts: List<String> = emptyList(),
    ): NativeAppSnapshot {
        synchronized(ioLock) {
            val resolvedDirectHosts = if (directHosts.isNotEmpty()) {
                directHosts
            } else {
                val snapWorkspaces = cachedSnapshot?.workspaces ?: loadSnapshot(context).workspaces
                collectDirectHostsFromWorkspaces(snapWorkspaces)
            }
            ProxyRouter.configure(
                context.applicationContext,
                config.enabled,
                config.host.trim(),
                config.port,
                config.username.trim(),
                config.password,
                resolvedDirectHosts,
            )
            val cur = cachedSnapshot
            return if (cur != null) {
                val updated = cur.copy(
                    proxyConfig = NativeProxyConfig(
                        enabled = ProxyRouter.isEnabled(),
                        host = ProxyRouter.getHost().ifBlank { "127.0.0.1" },
                        port = ProxyRouter.getPort().takeIf { it in 1..65535 } ?: 10808,
                        username = ProxyRouter.getUsername() ?: "",
                        password = "",
                    )
                )
                cachedSnapshot = updated
                updated
            } else {
                loadSnapshot(context, forceReload = true)
            }
        }
    }

    fun saveUpdateRepo(context: Context, repo: String): NativeAppSnapshot {
        synchronized(ioLock) {
            val clean = repo.trim()
            context.applicationContext
                .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_UPDATE_REPO, clean)
                .apply()
            val cur = cachedSnapshot
            return if (cur != null) {
                val updated = cur.copy(updateRepo = clean)
                cachedSnapshot = updated
                updated
            } else {
                loadSnapshot(context, forceReload = true)
            }
        }
    }

    private fun copyJsonObject(src: JSONObject): JSONObject {
        val dst = JSONObject()
        val keys = src.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            dst.put(k, src.opt(k))
        }
        return dst
    }

    fun normalizeHttpUrlInput(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private fun patchWorkspacesSnapshot(
        context: Context,
        nextWorkspaces: List<NativeWorkspaceItem>,
        nextActiveId: String? = null,
    ): NativeAppSnapshot {
        val cur = cachedSnapshot
        return if (cur != null) {
            val resolvedActive = nextActiveId?.takeIf { id -> nextWorkspaces.any { it.id == id } }
                ?: if (nextWorkspaces.any { it.id == cur.activeWorkspaceId }) cur.activeWorkspaceId
                else nextWorkspaces.firstOrNull()?.id ?: ""
            val updated = cur.copy(workspaces = nextWorkspaces, activeWorkspaceId = resolvedActive)
            cachedSnapshot = updated
            updated
        } else {
            loadSnapshot(context, forceReload = true)
        }
    }

    private fun persistWorkspacesFromSnapshot(context: Context, workspaces: List<NativeWorkspaceItem>) {
        val arr = JSONArray()
        for (ws in workspaces) {
            val wsCopy = copyJsonObject(ws.rawJson)
            val sitesArr = JSONArray()
            for (s in ws.sites) {
                val sCopy = copyJsonObject(s.rawJson)
                ensureSiteUrlTriplet(sCopy, s.baseUrl)
                sitesArr.put(sCopy)
            }
            wsCopy.put("sites", sitesArr)
            arr.put(wsCopy)
        }
        writeText(File(dir(context), FILE_WORKSPACES), arr.toString())
        refreshProxyDirectHostsIfEnabled(context, workspaces)
    }

    private fun persistHistoryFromSnapshot(context: Context, history: List<NativeWatchHistoryItem>) {
        val arr = JSONArray()
        for (item in history) {
            arr.put(item.rawJson)
        }
        writeText(File(dir(context), FILE_HISTORY), arr.toString())
    }

    fun setTagColor(context: Context, rawTag: String, paletteIndex: Int): NativeAppSnapshot {
        val key = normalizeTagName(rawTag).lowercase(Locale.US)
        if (key.isEmpty() || paletteIndex !in TAG_PALETTE.indices) return loadSnapshot(context)
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val nextMap = HashMap<String, Int>(snap.tagColorMap.size + 1)
            nextMap.putAll(snap.tagColorMap)
            nextMap[key] = paletteIndex
            val obj = JSONObject()
            for ((k, v) in nextMap) {
                obj.put(k, v)
            }
            writeText(File(dir(context), FILE_TAG_COLORS), obj.toString())
            val updated = snap.copy(tagColorMap = nextMap)
            cachedSnapshot = updated
            return updated
        }
    }

    fun addWorkspace(
        context: Context,
        rawLabel: String,
        rawCategory: String = "综合影视",
    ): Result<NativeAppSnapshot> {
        val cleanLabel = rawLabel.trim().take(24)
        if (cleanLabel.isEmpty()) {
            return Result.failure(IllegalArgumentException("请输入仓库名称"))
        }
        val cleanCat = rawCategory.trim().ifBlank { "综合影视" }.take(16)
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val nowMs = System.currentTimeMillis()
            val id = "ws-$nowMs-${(cleanLabel.hashCode() and 0xFFFF)}"
            val slug = cleanLabel.replace(PLUGIN_NAME_REGEX, "-").trim('-').ifBlank { "custom-repo" }
            val wsJson = JSONObject().apply {
                put("id", id)
                put("label", cleanLabel)
                put("category", cleanCat)
                put("githubRepoName", "cloudstream-$slug")
                put("config", JSONObject().put("name", cleanLabel))
                put("sites", JSONArray())
            }
            val newWs = NativeWorkspaceItem(
                id = id,
                label = cleanLabel,
                category = cleanCat,
                githubRepoName = "cloudstream-$slug",
                config = JSONObject().put("name", cleanLabel),
                sites = emptyList(),
                rawJson = wsJson,
            )
            val nextWorkspaces = snap.workspaces + newWs
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            context.applicationContext
                .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ACTIVE_WS, id)
                .apply()
            return Result.success(patchWorkspacesSnapshot(context, nextWorkspaces, id))
        }
    }

    fun updateWorkspaceConfig(
        context: Context,
        workspaceId: String,
        rawLabel: String,
        rawCategory: String,
        rawGithubRepoName: String,
        rawDescription: String,
        rawAuthor: String,
        rawBaseRawUrl: String,
    ): Result<NativeAppSnapshot> {
        val cleanLabel = rawLabel.trim().take(24)
        if (cleanLabel.isEmpty()) {
            return Result.failure(IllegalArgumentException("仓库名称不能为空"))
        }
        val cleanCat = rawCategory.trim().ifBlank { "综合影视" }.take(16)
        val cleanRepoName = rawGithubRepoName.trim().replace(PLUGIN_NAME_REGEX, "-").trim('-').ifBlank { "cloudstream-custom-repo" }
        val cleanDesc = rawDescription.trim().take(200)
        val cleanAuthor = rawAuthor.trim().ifBlank { "CloudStreamForge" }.take(40)
        val cleanBaseRaw = rawBaseRawUrl.trim().trimEnd('/')
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            var found = false
            val nextWorkspaces = snap.workspaces.map { ws ->
                if (ws.id != workspaceId) return@map ws
                found = true
                val nextCfg = copyJsonObject(ws.config).apply {
                    put("name", cleanLabel)
                    if (cleanDesc.isNotEmpty()) put("description", cleanDesc) else remove("description")
                    put("author", cleanAuthor)
                    if (cleanBaseRaw.isNotEmpty()) put("baseRawUrl", cleanBaseRaw) else remove("baseRawUrl")
                }
                val nextRaw = copyJsonObject(ws.rawJson).apply {
                    put("label", cleanLabel)
                    put("category", cleanCat)
                    put("githubRepoName", cleanRepoName)
                    put("config", nextCfg)
                }
                ws.copy(
                    label = cleanLabel,
                    category = cleanCat,
                    githubRepoName = cleanRepoName,
                    config = nextCfg,
                    rawJson = nextRaw,
                )
            }
            if (!found) {
                return Result.failure(IllegalStateException("未找到对应仓库"))
            }
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            return Result.success(patchWorkspacesSnapshot(context, nextWorkspaces, snap.activeWorkspaceId))
        }
    }

    fun deleteWorkspace(context: Context, workspaceId: String): Result<NativeAppSnapshot> {
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val nextWorkspaces = snap.workspaces.filterNot { it.id == workspaceId }
            if (nextWorkspaces.size == snap.workspaces.size) {
                return Result.failure(IllegalStateException("未找到对应仓库"))
            }
            val nextActiveId = if (snap.activeWorkspaceId == workspaceId) {
                nextWorkspaces.firstOrNull()?.id ?: ""
            } else {
                snap.activeWorkspaceId
            }
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            context.applicationContext
                .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ACTIVE_WS, nextActiveId)
                .apply()
            return Result.success(patchWorkspacesSnapshot(context, nextWorkspaces, nextActiveId))
        }
    }

    fun applyImportedWorkspacePackage(
        context: Context,
        imported: NativeParsedRepoImport,
        selectedSiteIds: Set<String>,
        mode: String, // "new" | "merge" | "replace"
        overrideLabel: String,
        overrideRepoName: String,
        markUseProxy: Boolean = false,
        targetWorkspaceId: String = "",
    ): Result<Pair<NativeAppSnapshot, String>> {
        val chosenPreviews = imported.sites.filter { selectedSiteIds.isEmpty() || selectedSiteIds.contains(it.id) }
        if (chosenPreviews.isEmpty()) {
            return Result.failure(IllegalArgumentException("请至少勾选 1 个站点进行导入"))
        }
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val nowMs = System.currentTimeMillis()

            fun toSiteItem(p: NativeImportedSitePreview, idx: Int): NativeSiteItem {
                val raw = copyJsonObject(p.rawJson)
                if (markUseProxy) raw.put("useProxy", true)
                val siteId = raw.optString("id", "").ifBlank { "imp-$nowMs-$idx" }
                raw.put("id", siteId)
                raw.put("name", p.name)
                if (raw.optString("baseUrl", "").isBlank()) raw.put("baseUrl", p.mainUrl)
                if (raw.optString("url", "").isBlank()) raw.put("url", p.mainUrl)
                raw.put("enabled", p.enabled)
                if (p.playbackVerified) raw.put("playableVerified", true)
                return parseSingleSiteItem(raw, snap.workspaces.size, idx)
            }

            if (mode == "new") {
                val cleanLabel = overrideLabel.trim().ifBlank { imported.label }.take(32)
                val cleanRepo = overrideRepoName.trim().ifBlank { imported.githubRepoName }.take(80)
                val newId = "ws-$nowMs-${(cleanLabel.hashCode() and 0xFFFF)}"
                val newSites = chosenPreviews.mapIndexed { idx, p -> toSiteItem(p, idx) }
                val cfgObj = JSONObject().apply {
                    put("name", cleanLabel)
                    if (imported.description.isNotBlank()) put("description", imported.description)
                    put("author", imported.author.ifBlank { "CloudStreamForge" })
                    if (imported.repositoryUrl.isNotBlank()) put("repositoryUrl", imported.repositoryUrl)
                    if (imported.baseRawUrl.isNotBlank()) put("baseRawUrl", imported.baseRawUrl)
                    put("manifestVersion", 1)
                    put("apiVersion", 1)
                }
                val sitesArr = JSONArray().apply { newSites.forEach { put(it.rawJson) } }
                val wsRaw = JSONObject().apply {
                    put("id", newId)
                    put("label", cleanLabel)
                    put("category", imported.category.ifBlank { "综合影视" })
                    put("githubRepoName", cleanRepo)
                    put("config", cfgObj)
                    put("sites", sitesArr)
                }
                val newWs = NativeWorkspaceItem(
                    id = newId,
                    label = cleanLabel,
                    category = imported.category.ifBlank { "综合影视" },
                    githubRepoName = cleanRepo,
                    config = cfgObj,
                    sites = newSites,
                    rawJson = wsRaw,
                )
                val nextWorkspaces = snap.workspaces + newWs
                persistWorkspacesFromSnapshot(context, nextWorkspaces)
                context.applicationContext
                    .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_ACTIVE_WS, newId)
                    .apply()
                val nextSnap = patchWorkspacesSnapshot(context, nextWorkspaces, newId)
                return Result.success(nextSnap to "已新建仓库「$cleanLabel」并导入 ${newSites.size} 个站点")
            }

            val activeWs = (if (targetWorkspaceId.isNotBlank()) snap.workspaces.firstOrNull { it.id == targetWorkspaceId } else null)
                ?: snap.activeWorkspace
                ?: snap.workspaces.firstOrNull()
                ?: return Result.failure(IllegalStateException("当前没有可用仓库，请先选择「新建独立仓库」"))

            if (mode == "replace") {
                val newSites = chosenPreviews.mapIndexed { idx, p -> toSiteItem(p, idx) }
                val cleanLabel = overrideLabel.trim().ifBlank { imported.label.ifBlank { activeWs.label } }.take(32)
                val nextWorkspaces = snap.workspaces.map { ws ->
                    if (ws.id != activeWs.id) return@map ws
                    val nextCfg = copyJsonObject(ws.config).apply {
                        put("name", cleanLabel)
                        if (imported.description.isNotBlank()) put("description", imported.description)
                        if (imported.author.isNotBlank()) put("author", imported.author)
                        if (imported.baseRawUrl.isNotBlank()) put("baseRawUrl", imported.baseRawUrl)
                    }
                    val sitesArr = JSONArray().apply { newSites.forEach { put(it.rawJson) } }
                    val nextRaw = copyJsonObject(ws.rawJson).apply {
                        put("label", cleanLabel)
                        put("config", nextCfg)
                        put("sites", sitesArr)
                    }
                    ws.copy(label = cleanLabel, config = nextCfg, sites = newSites, rawJson = nextRaw)
                }
                persistWorkspacesFromSnapshot(context, nextWorkspaces)
                val nextSnap = patchWorkspacesSnapshot(context, nextWorkspaces, activeWs.id)
                return Result.success(nextSnap to "已用 ${newSites.size} 个站点覆盖仓库「$cleanLabel」")
            }

            // mode == "merge" (dedupe by normalized mainUrl)
            val byOrigin = LinkedHashMap<String, NativeSiteItem>()
            for (s in activeWs.sites) {
                byOrigin[s.baseUrl.trimEnd('/').lowercase(Locale.US)] = s
            }
            var replacedCount = 0
            var addedCount = 0
            chosenPreviews.forEachIndexed { idx, p ->
                val key = p.mainUrl.trimEnd('/').lowercase(Locale.US)
                val existing = byOrigin[key]
                val item = toSiteItem(p, idx)
                if (existing != null) {
                    replacedCount++
                    byOrigin[key] = item.copy(id = existing.id)
                } else {
                    addedCount++
                    byOrigin[key] = item
                }
            }
            val mergedSites = byOrigin.values.toList()
            val nextWorkspaces = snap.workspaces.map { ws ->
                if (ws.id != activeWs.id) return@map ws
                val sitesArr = JSONArray().apply { mergedSites.forEach { put(it.rawJson) } }
                val nextRaw = copyJsonObject(ws.rawJson).apply { put("sites", sitesArr) }
                ws.copy(sites = mergedSites, rawJson = nextRaw)
            }
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            val nextSnap = patchWorkspacesSnapshot(context, nextWorkspaces, activeWs.id)
            return Result.success(nextSnap to "已合并至「${activeWs.label}」：新增 $addedCount 站，更新 $replacedCount 站")
        }
    }

    fun addSite(
        context: Context,
        workspaceId: String,
        rawName: String,
        rawBaseUrl: String,
        useProxy: Boolean = false,
    ): Result<NativeAppSnapshot> {
        val baseUrl = normalizeHttpUrlInput(rawBaseUrl)
        val host = extractHost(baseUrl)
        if (baseUrl.isEmpty() || host.isEmpty()) {
            return Result.failure(IllegalArgumentException("请输入有效的 http/https 站点地址"))
        }
        val cleanName = rawName.trim().ifBlank { host }
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val nowMs = System.currentTimeMillis()
            val newSiteId = "native-$nowMs-${(cleanName.hashCode() and 0xFFFF)}"
            val siteJson = JSONObject().apply {
                put("id", newSiteId)
                put("name", cleanName)
                put("mainUrl", baseUrl)
                put("baseUrl", baseUrl)
                put("url", baseUrl)
                put("enabled", true)
                put("useProxy", useProxy)
                put("playableVerified", false)
                put("createdAt", formatIsoUtc(nowMs))
            }
            val newSiteItem = parseSingleSiteItem(siteJson, 0, 0)

            val targetWsId: String
            val nextWorkspaces: List<NativeWorkspaceItem>
            if (snap.workspaces.isEmpty()) {
                targetWsId = "ws-default"
                val wsJson = JSONObject().apply {
                    put("id", targetWsId)
                    put("label", "综合影视")
                    put("category", "综合影视")
                    put("githubRepoName", "cloudstream-custom-repo")
                    put("config", JSONObject())
                    put("sites", JSONArray().put(siteJson))
                }
                val newWs = NativeWorkspaceItem(
                    id = targetWsId,
                    label = "综合影视",
                    category = "综合影视",
                    githubRepoName = "cloudstream-custom-repo",
                    config = JSONObject(),
                    sites = listOf(newSiteItem),
                    rawJson = wsJson,
                )
                nextWorkspaces = listOf(newWs)
                context.applicationContext
                    .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_ACTIVE_WS, targetWsId)
                    .apply()
            } else {
                val chosenId = if (snap.workspaces.any { it.id == workspaceId }) workspaceId
                else snap.activeWorkspace?.id ?: snap.workspaces.first().id
                targetWsId = chosenId
                nextWorkspaces = snap.workspaces.map { ws ->
                    if (ws.id != chosenId) ws
                    else ws.copy(sites = listOf(newSiteItem) + ws.sites)
                }
            }

            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            return Result.success(patchWorkspacesSnapshot(context, nextWorkspaces, targetWsId))
        }
    }

    /** Promotes a site memory record into the active workspace while preserving proxy and verification flags. */
    fun addSiteFromMemory(
        context: Context,
        workspaceId: String,
        memory: NativeMemoryItem,
    ): Result<NativeAppSnapshot> {
        val rawHost = memory.host.trim()
        val baseUrl = normalizeHttpUrlInput(if (rawHost.startsWith("http", ignoreCase = true)) rawHost else "https://$rawHost")
        val host = extractHost(baseUrl)
        if (baseUrl.isEmpty() || host.isEmpty()) {
            return Result.failure(IllegalArgumentException("域名无效，无法加入仓库"))
        }
        val cleanName = memory.siteName.trim().ifBlank { host }
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val chosenId = if (snap.workspaces.any { it.id == workspaceId }) workspaceId
            else snap.activeWorkspace?.id ?: "ws-default"
            val existingWs = snap.workspaces.firstOrNull { it.id == chosenId }
            if (existingWs != null && existingWs.sites.any { it.host.equals(host, ignoreCase = true) }) {
                return Result.failure(IllegalStateException("当前仓库已包含该站点"))
            }
            if (existingWs != null && existingWs.sites.size >= MAX_SITES_PER_WORKSPACE) {
                return Result.failure(IllegalStateException("当前仓库已达站点上限 ($MAX_SITES_PER_WORKSPACE)"))
            }
            val nowMs = System.currentTimeMillis()
            val newSiteJson = JSONObject().apply {
                put("id", "mem-$nowMs-${(host.hashCode() and 0xFFFF)}")
                put("name", cleanName)
                put("mainUrl", baseUrl)
                put("baseUrl", baseUrl)
                put("url", baseUrl)
                put("enabled", true)
                put("useProxy", memory.useProxy)
                put("playableVerified", memory.playableVerified)
                put("searchVerified", memory.searchVerified)
                memory.homePageUrl.takeIf { it.isNotEmpty() }?.let { put("homePageUrl", it) }
                if (memory.searchTemplateLocked) put("searchTemplateLocked", true)
                memory.rawJson.optString("cmsApiUrl", "").trim().takeIf { it.isNotEmpty() }?.let { put("cmsApiUrl", it) }
                memory.searchUrlTemplate.takeIf { it.isNotEmpty() }?.let { put("searchUrlTemplate", it) }
                memory.rawJson.optJSONObject("dynamicPlayer")?.let { put("dynamicPlayer", JSONObject(it.toString())) }
                memory.rawJson.optJSONArray("ignoredStreamHosts")?.let { put("ignoredStreamHosts", JSONArray(it.toString())) }
                memory.rawJson.optJSONObject("rules")?.let { put("rules", JSONObject(it.toString())) }
                memory.rawJson.optJSONObject("streamLinkProfile")?.let { put("streamLinkProfile", JSONObject(it.toString())) }
                put("createdAt", formatIsoUtc(nowMs))
            }
            val newSiteItem = parseSingleSiteItem(newSiteJson, 0, 0)
            val nextWorkspaces = if (existingWs == null) {
                val wsJson = JSONObject().apply {
                    put("id", chosenId)
                    put("label", "综合影视")
                    put("category", "综合影视")
                    put("githubRepoName", "cloudstream-custom-repo")
                    put("config", JSONObject())
                    put("sites", JSONArray().put(newSiteJson))
                }
                context.applicationContext
                    .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_ACTIVE_WS, chosenId)
                    .apply()
                listOf(
                    NativeWorkspaceItem(
                        id = chosenId,
                        label = "综合影视",
                        category = "综合影视",
                        githubRepoName = "cloudstream-custom-repo",
                        config = JSONObject(),
                        sites = listOf(newSiteItem),
                        rawJson = wsJson,
                    ),
                )
            } else {
                snap.workspaces.map { ws ->
                    if (ws.id != chosenId) ws
                    else ws.copy(sites = listOf(newSiteItem) + ws.sites)
                }
            }
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            appendLog("INFO", "MEMORY", "站点入库：$cleanName ($host)")
            return Result.success(patchWorkspacesSnapshot(context, nextWorkspaces, chosenId))
        }
    }

    /**
     * Atomically promotes all playableVerified site memories not already in the workspace.
     * Single disk write with O(1) host deduplication and MAX_SITES_PER_WORKSPACE cap.
     */
    fun promotePlayableMemoriesToWorkspace(
        context: Context,
        workspaceId: String,
    ): Result<Pair<Int, NativeAppSnapshot>> {
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val chosenId = if (snap.workspaces.any { it.id == workspaceId }) workspaceId
            else snap.activeWorkspace?.id ?: "ws-default"
            val existingWs = snap.workspaces.firstOrNull { it.id == chosenId }
            val existingHosts = HashSet<String>((existingWs?.sites?.size ?: 0) + 16)
            existingWs?.sites?.forEach { s ->
                val h = s.host.lowercase(Locale.US)
                if (h.isNotEmpty()) existingHosts.add(h)
            }
            val currentCount = existingWs?.sites?.size ?: 0
            val capacityLeft = (MAX_SITES_PER_WORKSPACE - currentCount).coerceAtLeast(0)
            if (capacityLeft == 0) {
                return Result.failure(IllegalStateException("当前仓库已达站点上限 ($MAX_SITES_PER_WORKSPACE)"))
            }
            val nowMs = System.currentTimeMillis()
            val addedItems = ArrayList<NativeSiteItem>()
            val addedJsons = ArrayList<JSONObject>()
            for (memory in snap.memoryRecords) {
                if (!memory.playableVerified) continue
                if (addedItems.size >= capacityLeft) break
                val rawHost = memory.host.trim()
                val baseUrl = normalizeHttpUrlInput(if (rawHost.startsWith("http", ignoreCase = true)) rawHost else "https://$rawHost")
                val host = extractHost(baseUrl).lowercase(Locale.US)
                if (baseUrl.isEmpty() || host.isEmpty() || !existingHosts.add(host)) continue
                val cleanName = memory.siteName.trim().ifBlank { host }
                val idx = addedItems.size
                val newSiteJson = JSONObject().apply {
                    put("id", "mem-$nowMs-$idx-${(host.hashCode() and 0xFFFF)}")
                    put("name", cleanName)
                    put("mainUrl", baseUrl)
                    put("baseUrl", baseUrl)
                    put("url", baseUrl)
                    put("enabled", true)
                    put("useProxy", memory.useProxy)
                    put("playableVerified", true)
                    put("searchVerified", memory.searchVerified)
                    memory.homePageUrl.takeIf { it.isNotEmpty() }?.let { put("homePageUrl", it) }
                    if (memory.searchTemplateLocked) put("searchTemplateLocked", true)
                    memory.rawJson.optString("cmsApiUrl", "").trim().takeIf { it.isNotEmpty() }?.let { put("cmsApiUrl", it) }
                    memory.searchUrlTemplate.takeIf { it.isNotEmpty() }?.let { put("searchUrlTemplate", it) }
                    memory.rawJson.optJSONObject("dynamicPlayer")?.let { put("dynamicPlayer", JSONObject(it.toString())) }
                    memory.rawJson.optJSONArray("ignoredStreamHosts")?.let { put("ignoredStreamHosts", JSONArray(it.toString())) }
                    memory.rawJson.optJSONObject("rules")?.let { put("rules", JSONObject(it.toString())) }
                    memory.rawJson.optJSONObject("streamLinkProfile")?.let { put("streamLinkProfile", JSONObject(it.toString())) }
                    put("createdAt", formatIsoUtc(nowMs))
                }
                addedJsons.add(newSiteJson)
                addedItems.add(parseSingleSiteItem(newSiteJson, 0, idx))
            }
            if (addedItems.isEmpty()) {
                return Result.failure(IllegalStateException("没有新的可播站点记忆可入库"))
            }
            val nextWorkspaces = if (existingWs == null) {
                val sitesArr = JSONArray()
                for (j in addedJsons) sitesArr.put(j)
                val wsJson = JSONObject().apply {
                    put("id", chosenId)
                    put("label", "综合影视")
                    put("category", "综合影视")
                    put("githubRepoName", "cloudstream-custom-repo")
                    put("config", JSONObject())
                    put("sites", sitesArr)
                }
                context.applicationContext
                    .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_ACTIVE_WS, chosenId)
                    .apply()
                listOf(
                    NativeWorkspaceItem(
                        id = chosenId,
                        label = "综合影视",
                        category = "综合影视",
                        githubRepoName = "cloudstream-custom-repo",
                        config = JSONObject(),
                        sites = addedItems,
                        rawJson = wsJson,
                    ),
                )
            } else {
                snap.workspaces.map { ws ->
                    if (ws.id != chosenId) ws
                    else ws.copy(sites = addedItems + ws.sites)
                }
            }
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            val patched = patchWorkspacesSnapshot(context, nextWorkspaces, chosenId)
            appendLog("INFO", "MEMORY", "批量入库 ${addedItems.size} 个可播站点到仓库 $chosenId")
            return Result.success(addedItems.size to patched)
        }
    }

    /** Clones a site within the same workspace with a fresh id and "(副本)" suffix. */
    fun duplicateSite(
        context: Context,
        workspaceId: String,
        siteId: String,
    ): Result<NativeAppSnapshot> {
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val ws = snap.workspaces.firstOrNull { it.id == workspaceId }
                ?: return Result.failure(IllegalArgumentException("未找到源仓库"))
            if (ws.sites.size >= MAX_SITES_PER_WORKSPACE) {
                return Result.failure(IllegalStateException("当前仓库已达站点上限 ($MAX_SITES_PER_WORKSPACE)"))
            }
            val srcSite = ws.sites.firstOrNull { it.id == siteId }
                ?: return Result.failure(IllegalArgumentException("未找到要复制的站点"))
            val nowMs = System.currentTimeMillis()
            val copyJson = copyJsonObject(srcSite.rawJson).apply {
                put("id", "dup-$nowMs-${(srcSite.host.hashCode() and 0xFFFF)}")
                put("name", "${srcSite.name} (副本)")
                put("createdAt", formatIsoUtc(nowMs))
            }
            val clonedItem = parseSingleSiteItem(copyJson, 0, ws.sites.size)
            val nextWorkspaces = snap.workspaces.map { item ->
                if (item.id != workspaceId) item
                else {
                    val idx = item.sites.indexOfFirst { it.id == siteId }
                    val nextList = ArrayList<NativeSiteItem>(item.sites.size + 1)
                    if (idx >= 0) {
                        nextList.addAll(item.sites.subList(0, idx + 1))
                        nextList.add(clonedItem)
                        nextList.addAll(item.sites.subList(idx + 1, item.sites.size))
                    } else {
                        nextList.add(clonedItem)
                        nextList.addAll(item.sites)
                    }
                    item.copy(sites = nextList)
                }
            }
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            appendLog("INFO", "SITE", "复制站点：${srcSite.name}")
            return Result.success(patchWorkspacesSnapshot(context, nextWorkspaces, snap.activeWorkspaceId))
        }
    }

    /** Moves a site atomically from one workspace to another with O(1) host dedupe in target. */
    fun moveSiteToWorkspace(
        context: Context,
        fromWorkspaceId: String,
        siteId: String,
        toWorkspaceId: String,
    ): Result<NativeAppSnapshot> {
        if (fromWorkspaceId == toWorkspaceId) {
            return Result.failure(IllegalArgumentException("目标仓库与当前仓库相同"))
        }
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val srcWs = snap.workspaces.firstOrNull { it.id == fromWorkspaceId }
                ?: return Result.failure(IllegalArgumentException("未找到源仓库"))
            val dstWs = snap.workspaces.firstOrNull { it.id == toWorkspaceId }
                ?: return Result.failure(IllegalArgumentException("未找到目标仓库"))
            val moving = srcWs.sites.firstOrNull { it.id == siteId }
                ?: return Result.failure(IllegalArgumentException("未找到要移动的站点"))
            if (dstWs.sites.size >= MAX_SITES_PER_WORKSPACE) {
                return Result.failure(IllegalStateException("目标仓库已达站点上限 ($MAX_SITES_PER_WORKSPACE)"))
            }
            val movingHost = moving.host.lowercase(Locale.US)
            if (movingHost.isNotEmpty() && dstWs.sites.any { it.host.equals(movingHost, ignoreCase = true) }) {
                return Result.failure(IllegalStateException("目标仓库「${dstWs.label}」已包含相同域名站点"))
            }
            val nextWorkspaces = snap.workspaces.map { ws ->
                when (ws.id) {
                    fromWorkspaceId -> ws.copy(sites = ws.sites.filterNot { it.id == siteId })
                    toWorkspaceId -> ws.copy(sites = listOf(moving) + ws.sites)
                    else -> ws
                }
            }
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            appendLog("INFO", "SITE", "移动站点「${moving.name}」至仓库「${dstWs.label}」")
            return Result.success(patchWorkspacesSnapshot(context, nextWorkspaces, snap.activeWorkspaceId))
        }
    }

    /** Copies a site into another workspace (keeping the original site in source). */
    fun copySiteToWorkspace(
        context: Context,
        fromWorkspaceId: String,
        siteId: String,
        toWorkspaceId: String,
    ): Result<NativeAppSnapshot> {
        if (fromWorkspaceId == toWorkspaceId) {
            return Result.failure(IllegalArgumentException("目标仓库与当前仓库相同"))
        }
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val srcWs = snap.workspaces.firstOrNull { it.id == fromWorkspaceId }
                ?: return Result.failure(IllegalArgumentException("未找到源仓库"))
            val dstWs = snap.workspaces.firstOrNull { it.id == toWorkspaceId }
                ?: return Result.failure(IllegalArgumentException("未找到目标仓库"))
            val srcSite = srcWs.sites.firstOrNull { it.id == siteId }
                ?: return Result.failure(IllegalArgumentException("未找到要复制的站点"))
            if (dstWs.sites.size >= MAX_SITES_PER_WORKSPACE) {
                return Result.failure(IllegalStateException("目标仓库已达站点上限 ($MAX_SITES_PER_WORKSPACE)"))
            }
            val srcHost = srcSite.host.lowercase(Locale.US)
            if (srcHost.isNotEmpty() && dstWs.sites.any { it.host.equals(srcHost, ignoreCase = true) }) {
                return Result.failure(IllegalStateException("目标仓库「${dstWs.label}」已包含相同域名站点"))
            }
            val nowMs = System.currentTimeMillis()
            val copyJson = copyJsonObject(srcSite.rawJson).apply {
                put("id", "copy-$nowMs-${(srcSite.host.hashCode() and 0xFFFF)}")
                put("createdAt", formatIsoUtc(nowMs))
            }
            val copiedItem = parseSingleSiteItem(copyJson, 0, dstWs.sites.size)
            val nextWorkspaces = snap.workspaces.map { ws ->
                if (ws.id != toWorkspaceId) ws
                else ws.copy(sites = listOf(copiedItem) + ws.sites)
            }
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            appendLog("INFO", "SITE", "跨库复制「${srcSite.name}」至「${dstWs.label}」")
            return Result.success(patchWorkspacesSnapshot(context, nextWorkspaces, snap.activeWorkspaceId))
        }
    }

    /** Deduplicates sites in a workspace by normalized host, preferring verified & enabled entries. */
    fun deduplicateWorkspaceSites(
        context: Context,
        workspaceId: String,
    ): Pair<Int, NativeAppSnapshot> {
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val ws = snap.workspaces.firstOrNull { it.id == workspaceId } ?: return 0 to snap
            if (ws.sites.size <= 1) return 0 to snap
            val ranked = ws.sites.withIndex().sortedWith(
                compareByDescending<IndexedValue<NativeSiteItem>> { it.value.playableVerified }
                    .thenByDescending { it.value.cmsApiUrl.isNotBlank() }
                    .thenByDescending { it.value.enabled }
                    .thenBy { it.index }
            )
            val keepIds = HashSet<String>(ws.sites.size)
            val seenKeys = HashSet<String>(ws.sites.size)
            for (iv in ranked) {
                val s = iv.value
                val key = s.host.lowercase(Locale.US).ifBlank { s.baseUrl.trimEnd('/').lowercase(Locale.US) }
                if (key.isEmpty() || seenKeys.add(key)) {
                    keepIds.add(s.id)
                }
            }
            val removed = ws.sites.size - keepIds.size
            if (removed <= 0) return 0 to snap
            val nextWorkspaces = snap.workspaces.map { item ->
                if (item.id != workspaceId) item
                else item.copy(sites = item.sites.filter { keepIds.contains(it.id) })
            }
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            appendLog("INFO", "REPO", "仓库「${ws.label}」去重完成，清理 $removed 个重复站点")
            return removed to patchWorkspacesSnapshot(context, nextWorkspaces, snap.activeWorkspaceId)
        }
    }

    /** Pins a site to index 0 of its workspace so favorite sources stay at the top. */
    fun pinSiteToTop(
        context: Context,
        workspaceId: String,
        siteId: String,
    ): Result<NativeAppSnapshot> {
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val ws = snap.workspaces.firstOrNull { it.id == workspaceId }
                ?: return Result.failure(IllegalArgumentException("未找到目标仓库"))
            val idx = ws.sites.indexOfFirst { it.id == siteId }
            if (idx < 0) return Result.failure(IllegalArgumentException("未找到目标站点"))
            if (idx == 0) return Result.success(snap)
            val target = ws.sites[idx]
            val reordered = ArrayList<NativeSiteItem>(ws.sites.size)
            reordered.add(target)
            for (i in ws.sites.indices) {
                if (i != idx) reordered.add(ws.sites[i])
            }
            val nextWorkspaces = snap.workspaces.map { item ->
                if (item.id == workspaceId) item.copy(sites = reordered) else item
            }
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            appendLog("INFO", "SITE", "置顶站点：${target.name}")
            return Result.success(patchWorkspacesSnapshot(context, nextWorkspaces, snap.activeWorkspaceId))
        }
    }

    /** Normalizes a non-root custom site entry URL; returns empty when pointing at same-origin root "/". */
    fun normalizeHomePageUrl(raw: String?, mainUrl: String): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        if (Regex("^(?:javascript|data|vbscript|file):", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) return ""
        val baseSafe = if (mainUrl.startsWith("http://", ignoreCase = true) || mainUrl.startsWith("https://", ignoreCase = true)) {
            mainUrl
        } else {
            "https://$mainUrl"
        }
        val baseParsed = try {
            URL(baseSafe)
        } catch (_: Throwable) {
            return ""
        }
        val basePort = if (baseParsed.port > 0 && baseParsed.port != baseParsed.defaultPort) ":${baseParsed.port}" else ""
        val baseOrigin = "${baseParsed.protocol}://${baseParsed.host}$basePort"
        val candidate = when {
            trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("//") -> "${baseParsed.protocol}:$trimmed"
            trimmed.startsWith("/") -> "$baseOrigin$trimmed"
            else -> "$baseOrigin/$trimmed"
        }
        return try {
            val parsed = URL(candidate)
            if (!parsed.protocol.equals("http", ignoreCase = true) && !parsed.protocol.equals("https", ignoreCase = true)) return ""
            val pPort = if (parsed.port > 0 && parsed.port != parsed.defaultPort) ":${parsed.port}" else ""
            val pOrigin = "${parsed.protocol}://${parsed.host}$pPort"
            val pPath = parsed.path?.ifEmpty { "/" } ?: "/"
            val pQuery = parsed.query?.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
            val isSameOrigin = pOrigin.equals(baseOrigin, ignoreCase = true)
            val isRoot = (pPath == "/" || pPath.isEmpty()) && pQuery.isEmpty()
            if (isSameOrigin && isRoot) "" else "$pOrigin$pPath$pQuery"
        } catch (_: Throwable) {
            ""
        }
    }

    /** Returns the site's effective home URL (custom non-root homePageUrl if valid, otherwise baseUrl). */
    fun resolveSiteHomeUrl(site: NativeSiteItem): String {
        return normalizeHomePageUrl(site.homePageUrl, site.baseUrl).ifBlank { site.baseUrl }
    }

    /** Toggles or sets whether a site's search URL template is locked against auto-overwrite. */
    fun setSiteSearchTemplateLocked(
        context: Context,
        workspaceId: String,
        siteId: String,
        locked: Boolean,
    ): NativeAppSnapshot {
        return mutateWorkspaceSite(context, workspaceId, siteId) { site ->
            if (locked) {
                site.put("searchTemplateLocked", true)
            } else {
                site.remove("searchTemplateLocked")
            }
            site.put("updatedAt", formatIsoUtc(System.currentTimeMillis()))
            site
        }
    }

    /**
     * Detects AJAX/dynamic player endpoints (e.g. /ajax/player, /api/embed), rotating token/key variables,
     * XOR/Base64 encryption flags, and episode attributes from detail page HTML/JS.
     */
    fun detectDynamicPlayerConfig(detailHtml: String, extraScriptText: String = ""): JSONObject? {
        if (detailHtml.isEmpty() && extraScriptText.isEmpty()) return null
        val combined = "$detailHtml\n$extraScriptText"
        val endpointRe = Regex(
            "(?:url\\s*:\\s*|fetch\\s*\\(\\s*|\\$\\.?(?:post|ajax|get)\\s*\\(\\s*|(?:var|let|const)\\s+[a-zA-Z0-9_]*(?:url|api|endpoint)[a-zA-Z0-9_]*\\s*=\\s*|data-(?:url|api|endpoint)\\s*=\\s*)['\"](\\/(?:ajax|api|player)\\/(?:v\\d+\\/)?(?:(?:get|new|load|fetch|show|switch|v\\d+)[_-]?)?(?:player|play|episode|episodes|server|servers|source|sources|video|embed|stream|link|links)[a-z0-9/_-]*)['\"]",
            RegexOption.IGNORE_CASE,
        )
        val secondaryEndpointRe = Regex(
            "(?:url\\s*:\\s*|fetch\\s*\\(\\s*|\\$\\.?(?:post|ajax|get)\\s*\\(\\s*)['\"](\\/[^'\"\\s?#]*(?:ajax|player|server|source|embed|stream)[^'\"\\s?#]*)(?<!\\.js)(?<!\\.css)(?<!\\.png)['\"]",
            RegexOption.IGNORE_CASE,
        )
        val endpointMatch = endpointRe.find(combined) ?: secondaryEndpointRe.find(combined) ?: return null
        val endpoint = endpointMatch.groupValues[1]
        val start = (endpointMatch.range.first - 250).coerceAtLeast(0)
        val end = (endpointMatch.range.first + 1100).coerceAtMost(combined.length)
        val ctx = combined.substring(start, end)
        val method = if (Regex("\\b(?:type|method)\\s*:\\s*['\"]GET['\"]", RegexOption.IGNORE_CASE).containsMatchIn(ctx)) "GET" else "POST"
        val tokenParamMatch =
            Regex("([a-zA-Z0-9_]+)\\s*:\\s*window\\.([a-zA-Z0-9_]+)").find(ctx)
                ?: Regex("\\b(pt|token|csrf|_token|t)\\s*:\\s*([a-zA-Z_\$][a-zA-Z0-9_\$]*)", RegexOption.IGNORE_CASE).find(ctx)
        val htmlTokenVarMatch = Regex("(?:window\\.|var\\s+|let\\s+|const\\s+)(__[a-zA-Z0-9_]*pt|__token|__player_token|_pt)\\s*=\\s*['\"][^'\"]+['\"]").find(detailHtml)
        val tokenVar = tokenParamMatch?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }
            ?: htmlTokenVarMatch?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
        val tokenParam = tokenParamMatch?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
            ?: if (tokenVar != null) "pt" else null
        val needsCsrfHeader = Regex("X-CSRF-TOKEN", RegexOption.IGNORE_CASE).containsMatchIn(combined)
        val csrfMetaToken = Regex("<meta[^>]+name\\s*=\\s*['\"]csrf-token['\"][^>]+content\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
            .find(detailHtml)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val extraParamParts = LinkedHashSet<String>()
        Regex("\\b(ab|adblock)\\s*:\\s*(['\"]?[01]['\"]?)", RegexOption.IGNORE_CASE).findAll(ctx).take(3).forEach { m ->
            val k = m.groupValues[1]
            val v = m.groupValues[2].trim('"', '\'')
            extraParamParts.add("${Uri.encode(k)}=${Uri.encode(v)}")
        }
        val extraParams = extraParamParts.joinToString("&")
        val usesXor = Regex("xorDecrypt|charCodeAt\\s*\\([^)]+\\)\\s*\\^", RegexOption.IGNORE_CASE).containsMatchIn(combined) &&
            Regex("atob\\s*\\(", RegexOption.IGNORE_CASE).containsMatchIn(combined)
        val usesBase64 = !usesXor && Regex("atob\\s*\\(", RegexOption.IGNORE_CASE).containsMatchIn(ctx)
        val encField = Regex("\\b(?:item|res|data|resp|json)\\.([a-zA-Z0-9_]*enc[a-zA-Z0-9_]*|player_html|embed_html|iframe_url|player_url|embed_url|player|html|embed|iframe|video|src|url|link|source|content|result|data)\\b", RegexOption.IGNORE_CASE)
            .find(ctx)?.groupValues?.getOrNull(1)
            ?: if (usesXor) "player_enc" else "html"
        val keyVar = Regex("window\\.([a-zA-Z0-9_]*pk|__key|__player_key|_pk)\\b").find(ctx)?.groupValues?.getOrNull(1)
            ?: Regex("(?:window\\.|var\\s+|let\\s+|const\\s+)(__[a-zA-Z0-9_]*pk|__key|__player_key|_pk)\\s*=\\s*['\"][^'\"]+['\"]").find(detailHtml)?.groupValues?.getOrNull(1)
        val nextTokenField = Regex("\\b(?:item|res|data|resp|json)\\.(next_?pt|nextPt|next_?token|nextToken)\\b", RegexOption.IGNORE_CASE).find(ctx)?.groupValues?.getOrNull(1)
        val nextKeyField = Regex("\\b(?:item|res|data|resp|json)\\.(next_?pk|nextPk|next_?key|nextKey)\\b", RegexOption.IGNORE_CASE).find(ctx)?.groupValues?.getOrNull(1)
        val filmIdParam = Regex("\\b(filmId|film_id|videoId|video_id|movieId|movie_id|sourceId|id|key)\\s*:").find(ctx)?.groupValues?.getOrNull(1) ?: "filmId"
        val episodeParam = Regex("\\b(episode|ep|epId|episode_id|server|player)\\s*:").find(ctx)?.groupValues?.getOrNull(1) ?: "episode"
        val filmIdAttr = when {
            Regex("data-source\\s*=\\s*[\"'][^\"']+[\"']", RegexOption.IGNORE_CASE).containsMatchIn(detailHtml) -> "data-source"
            Regex("data-film\\s*=\\s*[\"'][^\"']+[\"']", RegexOption.IGNORE_CASE).containsMatchIn(detailHtml) -> "data-film"
            Regex("data-movie\\s*=\\s*[\"'][^\"']+[\"']", RegexOption.IGNORE_CASE).containsMatchIn(detailHtml) -> "data-movie"
            Regex("data-video\\s*=\\s*[\"'][^\"']+[\"']", RegexOption.IGNORE_CASE).containsMatchIn(detailHtml) -> "data-video"
            Regex("data-key\\s*=\\s*[\"']", RegexOption.IGNORE_CASE).containsMatchIn(detailHtml) -> "data-key"
            else -> "data-id"
        }
        val episodeAttr = when {
            Regex("data-episode\\s*=\\s*[\"']", RegexOption.IGNORE_CASE).containsMatchIn(detailHtml) -> "data-episode"
            Regex("data-ep\\s*=\\s*[\"']", RegexOption.IGNORE_CASE).containsMatchIn(detailHtml) -> "data-ep"
            Regex("data-server\\s*=\\s*[\"']", RegexOption.IGNORE_CASE).containsMatchIn(detailHtml) -> "data-server"
            Regex("data-player\\s*=\\s*[\"']", RegexOption.IGNORE_CASE).containsMatchIn(detailHtml) -> "data-player"
            else -> "data-id"
        }
        val encryption = when {
            usesXor -> "xor"
            usesBase64 -> "base64"
            else -> "plain"
        }
        return JSONObject().apply {
            put("endpoint", endpoint)
            put("method", method)
            put("encryption", encryption)
            put("encField", encField)
            put("filmIdParam", filmIdParam)
            put("episodeParam", episodeParam)
            put("filmIdAttr", filmIdAttr)
            put("episodeAttr", episodeAttr)
            if (needsCsrfHeader) put("needsCsrfHeader", true)
            if (csrfMetaToken.isNotEmpty()) put("csrfToken", csrfMetaToken)
            if (extraParams.isNotEmpty()) put("extraParams", extraParams)
            if (tokenVar != null) put("tokenVar", tokenVar)
            if (tokenParam != null) put("tokenParam", tokenParam)
            if (keyVar != null) put("keyVar", keyVar)
            if (nextTokenField != null) put("nextTokenField", nextTokenField)
            if (nextKeyField != null) put("nextKeyField", nextKeyField)
        }
    }

    /** Builds and persists a playback-verification suggestedSitePatch (dynamicPlayer, streamHints, autoCookie, requiresWebView). */
    fun buildAndApplySuggestedSitePatch(
        context: Context,
        workspaceId: String,
        siteId: String,
        detailHtml: String,
        bestStreamUrl: String = "",
        bestStreamType: String = "",
        usedBrowserSniff: Boolean = false,
        autoCookie: String = "",
    ): Pair<Int, NativeAppSnapshot> {
        val detectedDyn = detectDynamicPlayerConfig(detailHtml)
        var patchedFields = 0
        val nextSnap = mutateWorkspaceSite(context, workspaceId, siteId) { site ->
            val patchObj = JSONObject()
            val cleanCookie = stripEphemeralAntiBotCookies(autoCookie)
            if (cleanCookie.isNotEmpty()) {
                patchObj.put("autoCookie", cleanCookie)
                site.put("autoCookie", cleanCookie)
                patchedFields++
            }
            if (detectedDyn != null) {
                patchObj.put("dynamicPlayer", JSONObject(detectedDyn.toString()))
                site.put("dynamicPlayer", detectedDyn)
                patchedFields++
            }
            if (bestStreamUrl.isNotBlank() || bestStreamType.isNotBlank()) {
                val hints = site.optJSONObject("streamHints") ?: JSONObject()
                if (bestStreamType.isNotBlank()) hints.put("preferredType", bestStreamType.lowercase(Locale.US))
                if (bestStreamUrl.isNotBlank()) hints.put("sampleUrl", bestStreamUrl.take(400))
                patchObj.put("streamHints", JSONObject(hints.toString()))
                site.put("streamHints", hints)
                patchedFields++
            }
            val requiresWv = usedBrowserSniff && detectedDyn == null
            patchObj.put("requiresWebView", requiresWv)
            site.put("requiresWebView", requiresWv)
            site.put("suggestedSitePatch", patchObj)
            site.put("updatedAt", formatIsoUtc(System.currentTimeMillis()))
            site
        }
        return patchedFields to nextSnap
    }

    fun updateSiteDetails(
        context: Context,
        workspaceId: String,
        siteId: String,
        rawName: String,
        rawBaseUrl: String,
        language: String? = null,
        pluginStatus: Int? = null,
        homePageUrl: String? = null,
        searchUrlTemplate: String? = null,
        searchTemplateLocked: Boolean? = null,
    ): Result<NativeAppSnapshot> {
        val baseUrl = normalizeHttpUrlInput(rawBaseUrl)
        val host = extractHost(baseUrl)
        if (baseUrl.isEmpty() || host.isEmpty()) {
            return Result.failure(IllegalArgumentException("请输入有效的 http/https 站点地址"))
        }
        val cleanName = rawName.trim().ifBlank { host }
        val cleanLang = language?.trim()?.lowercase(Locale.US)?.takeIf { it in setOf("zh", "ja", "en", "multi") }
        val cleanStatus = pluginStatus?.coerceIn(0, 3)
        return Result.success(
            mutateWorkspaceSite(context, workspaceId, siteId) { site ->
                site.put("name", cleanName)
                site.put("mainUrl", baseUrl)
                site.put("baseUrl", baseUrl)
                site.put("url", baseUrl)
                if (cleanLang != null) site.put("language", cleanLang)
                if (cleanStatus != null) site.put("status", cleanStatus)
                if (homePageUrl != null) {
                    val normHome = normalizeHomePageUrl(homePageUrl, baseUrl)
                    if (normHome.isNotEmpty()) site.put("homePageUrl", normHome) else site.remove("homePageUrl")
                }
                if (searchTemplateLocked != null) {
                    if (searchTemplateLocked) site.put("searchTemplateLocked", true) else site.remove("searchTemplateLocked")
                }
                val isCurrentlyLocked = searchTemplateLocked ?: site.optBoolean("searchTemplateLocked", false)
                if (searchUrlTemplate != null && !(isCurrentlyLocked && site.optString("searchUrlTemplate", "").isNotBlank() && searchTemplateLocked == null)) {
                    val cleanTpl = searchUrlTemplate.trim()
                    if (cleanTpl.isNotEmpty()) {
                        site.put("searchUrlTemplate", cleanTpl)
                        val rules = site.optJSONObject("rules") ?: JSONObject()
                        rules.put("searchUrlTemplate", cleanTpl)
                        site.put("rules", rules)
                    } else if (!isCurrentlyLocked) {
                        site.remove("searchUrlTemplate")
                    }
                }
                site.put("updatedAt", formatIsoUtc(System.currentTimeMillis()))
                site
            }
        )
    }

    /** Persists a site's verified CMS JSON endpoint (stripped of wd/pg query params) for 3x faster repeat searches. */
    fun saveSiteCmsApi(
        context: Context,
        workspaceId: String,
        siteId: String,
        rawEndpointUrl: String,
    ): NativeAppSnapshot {
        val cleanApi = stripCmsQueryParam(rawEndpointUrl)
        if (cleanApi.isEmpty()) return loadSnapshot(context)
        return mutateWorkspaceSite(context, workspaceId, siteId) { site ->
            if (site.optString("cmsApiUrl", "") == cleanApi) return@mutateWorkspaceSite site
            site.put("cmsApiUrl", cleanApi)
            site.put("searchVerified", true)
            site
        }
    }

    /** Persists discovered directory sniff capabilities (CMS API, HTML/SSR search template, searchVerified, playableVerified). */
    fun saveSiteSniffResult(
        context: Context,
        workspaceId: String,
        siteId: String,
        cmsApiUrl: String = "",
        searchUrlTemplate: String = "",
        playableVerified: Boolean = false,
    ): NativeAppSnapshot {
        val cleanApi = stripCmsQueryParam(cmsApiUrl)
        val cleanTpl = searchUrlTemplate.trim()
        if (cleanApi.isEmpty() && cleanTpl.isEmpty() && !playableVerified) return loadSnapshot(context)
        return mutateWorkspaceSite(context, workspaceId, siteId) { site ->
            var changed = false
            if (cleanApi.isNotEmpty() && site.optString("cmsApiUrl", "") != cleanApi) {
                site.put("cmsApiUrl", cleanApi)
                changed = true
            }
            val isLocked = site.optBoolean("searchTemplateLocked", false)
            if (cleanTpl.isNotEmpty() && (!isLocked || site.optString("searchUrlTemplate", "").isBlank())) {
                if (site.optString("searchUrlTemplate", "") != cleanTpl) {
                    site.put("searchUrlTemplate", cleanTpl)
                    val rules = site.optJSONObject("rules") ?: JSONObject()
                    rules.put("searchUrlTemplate", cleanTpl)
                    site.put("rules", rules)
                    changed = true
                }
            }
            if (!site.optBoolean("searchVerified", false)) {
                site.put("searchVerified", true)
                changed = true
            }
            if (playableVerified && !site.optBoolean("playableVerified", false)) {
                site.put("playableVerified", true)
                site.put("playbackVerified", true)
                changed = true
            }
            if (changed) {
                site.put("updatedAt", formatIsoUtc(System.currentTimeMillis()))
            }
            site
        }
    }

    fun buildPlayLinesJson(playLines: List<NativeVodPlayLine>): String {
        if (playLines.isEmpty()) return ""
        return try {
            val arr = JSONArray()
            for (line in playLines.take(16)) {
                val epArr = JSONArray()
                for (ep in line.episodes.take(200)) {
                    epArr.put(
                        JSONObject().apply {
                            put("name", ep.name)
                            put("url", ep.url)
                            put("isHls", ep.isHls)
                            if (ep.referer.isNotBlank()) put("referer", ep.referer)
                            if (ep.origin.isNotBlank()) put("origin", ep.origin)
                            if (ep.preferNoReferer) put("preferNoReferer", true)
                        }
                    )
                }
                if (epArr.length() == 0) continue
                arr.put(
                    JSONObject().apply {
                        put("lineName", line.lineName)
                        put("hasDirectStream", line.hasDirectStream)
                        put("episodes", epArr)
                    }
                )
            }
            val out = if (arr.length() > 0) arr.toString() else ""
            if (out.length <= 160 * 1024) out else ""
        } catch (_: Throwable) {
            ""
        }
    }

    fun parseVodPlayLinesJson(json: String?): List<NativeVodPlayLine> {
        val raw = json?.trim().orEmpty()
        if (!raw.startsWith("[")) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val lines = ArrayList<NativeVodPlayLine>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val lineName = obj.optString("lineName", "").trim().ifBlank { "线路 ${i + 1}" }
                val hasDirect = obj.optBoolean("hasDirectStream", false)
                val epArr = obj.optJSONArray("episodes") ?: continue
                val eps = ArrayList<NativeVodEpisode>(epArr.length())
                for (j in 0 until epArr.length()) {
                    val eo = epArr.optJSONObject(j) ?: continue
                    val u = eo.optString("url", "").trim()
                    if (u.isEmpty()) continue
                    eps.add(
                        NativeVodEpisode(
                            name = eo.optString("name", "第${j + 1}集").ifBlank { "第${j + 1}集" },
                            url = u,
                            isHls = eo.optBoolean("isHls", isHlsStreamUrl(u)),
                            referer = eo.optString("referer", "").trim(),
                            origin = eo.optString("origin", "").trim(),
                            preferNoReferer = eo.optBoolean("preferNoReferer", false),
                        )
                    )
                }
                if (eps.isNotEmpty()) {
                    lines.add(NativeVodPlayLine(lineName, eps, hasDirect || eps.any { isDirectMediaUrl(it.url) }))
                }
            }
            lines
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** Atomically persists multiple discovered CMS JSON endpoints in one disk write. */
    fun saveDiscoveredCmsEndpointsBatch(
        context: Context,
        workspaceId: String,
        endpoints: Map<String, String>,
    ): NativeAppSnapshot {
        if (endpoints.isEmpty()) return loadSnapshot(context)
        val cleaned = HashMap<String, String>(endpoints.size)
        for ((siteId, rawUrl) in endpoints) {
            val api = stripCmsQueryParam(rawUrl)
            if (siteId.isNotBlank() && api.isNotEmpty()) {
                cleaned[siteId] = api
            }
        }
        if (cleaned.isEmpty()) return loadSnapshot(context)
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            var changed = false
            val nextWorkspaces = snap.workspaces.mapIndexed { wsIdx, ws ->
                if (ws.id != workspaceId) return@mapIndexed ws
                var wsChanged = false
                val nextSites = ws.sites.mapIndexed { siteIdx, site ->
                    val api = cleaned[site.id]
                    if (api != null && site.cmsApiUrl != api) {
                        val copy = copyJsonObject(site.rawJson)
                        copy.put("cmsApiUrl", api)
                        wsChanged = true
                        changed = true
                        parseSingleSiteItem(copy, wsIdx, siteIdx)
                    } else {
                        site
                    }
                }
                if (wsChanged) ws.copy(sites = nextSites) else ws
            }
            if (!changed) return snap
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            return patchWorkspacesSnapshot(context, nextWorkspaces)
        }
    }

    /** Atomically enables or disables all sites in a workspace with a single disk write. */
    fun batchSetWorkspaceSitesEnabled(
        context: Context,
        workspaceId: String,
        enabled: Boolean,
    ): NativeAppSnapshot {
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            var changed = false
            val nextWorkspaces = snap.workspaces.mapIndexed { wsIdx, ws ->
                if (ws.id != workspaceId) return@mapIndexed ws
                var wsChanged = false
                val nextSites = ws.sites.mapIndexed { siteIdx, site ->
                    if (site.enabled != enabled) {
                        val copy = copyJsonObject(site.rawJson)
                        copy.put("enabled", enabled)
                        wsChanged = true
                        changed = true
                        parseSingleSiteItem(copy, wsIdx, siteIdx)
                    } else {
                        site
                    }
                }
                if (wsChanged) ws.copy(sites = nextSites) else ws
            }
            if (!changed) return snap
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            return patchWorkspacesSnapshot(context, nextWorkspaces)
        }
    }

    /** Atomically updates useProxy on every site in a workspace in one disk write. */
    fun batchSetWorkspaceProxy(
        context: Context,
        workspaceId: String,
        useProxy: Boolean,
    ): NativeAppSnapshot {
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            var changed = false
            val nextWorkspaces = snap.workspaces.mapIndexed { wsIdx, ws ->
                if (ws.id != workspaceId) return@mapIndexed ws
                var wsChanged = false
                val nextSites = ws.sites.mapIndexed { siteIdx, site ->
                    if (site.useProxy != useProxy) {
                        val copy = copyJsonObject(site.rawJson)
                        copy.put("useProxy", useProxy)
                        wsChanged = true
                        changed = true
                        parseSingleSiteItem(copy, wsIdx, siteIdx)
                    } else {
                        site
                    }
                }
                if (wsChanged) ws.copy(sites = nextSites) else ws
            }
            if (!changed) return snap
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            return patchWorkspacesSnapshot(context, nextWorkspaces)
        }
    }

    /** Atomically deletes all disabled sites in a workspace and returns (removedCount, updatedSnapshot). */
    fun removeDisabledSites(
        context: Context,
        workspaceId: String,
    ): Pair<Int, NativeAppSnapshot> {
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            var removed = 0
            val nextWorkspaces = snap.workspaces.map { ws ->
                if (ws.id != workspaceId) return@map ws
                val kept = ws.sites.filter { it.enabled }
                val diff = ws.sites.size - kept.size
                if (diff > 0) {
                    removed += diff
                    ws.copy(sites = kept)
                } else {
                    ws
                }
            }
            if (removed == 0) return 0 to snap
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            return removed to patchWorkspacesSnapshot(context, nextWorkspaces)
        }
    }

    private fun readUtf8Bounded(stream: java.io.InputStream, maxBytes: Int): String {
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val buf = ByteArray(8192)
        var total = 0
        stream.use { input ->
            while (total < maxBytes) {
                val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
        }
        return out.toString("UTF-8")
    }

    private fun fetchUrlTextBounded(rawUrl: String, useProxy: Boolean, maxBytes: Int): Result<String> {
        var currentUrl = normalizeHttpUrlInput(rawUrl)
        if (currentUrl.isEmpty()) {
            return Result.failure(IllegalArgumentException("请输入有效的 http/https 地址"))
        }
        var redirects = 0
        while (redirects <= 3) {
            var conn: HttpURLConnection? = null
            try {
                conn = ProxyRouter.openConnection(URL(currentUrl), useProxy)
                conn.requestMethod = "GET"
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 8000
                conn.readTimeout = 10000
                conn.setRequestProperty("Accept", "application/json,text/plain,*/*;q=0.8")
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36")

                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                    code == HttpURLConnection.HTTP_MOVED_TEMP ||
                    code == HttpURLConnection.HTTP_SEE_OTHER ||
                    code == 307 ||
                    code == 308
                ) {
                    val loc = conn.getHeaderField("Location")?.trim() ?: ""
                    val resolved = if (loc.isNotEmpty()) normalizeHttpUrlInput(URL(URL(currentUrl), loc).toString()) else ""
                    if (resolved.isEmpty()) {
                        return Result.failure(IllegalStateException("重定向地址无效 (HTTP $code)"))
                    }
                    currentUrl = resolved
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    return Result.failure(IllegalStateException("远端返回 HTTP $code"))
                }
                val text = readUtf8Bounded(conn.inputStream, maxBytes)
                return Result.success(text)
            } catch (t: Throwable) {
                return Result.failure(t)
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
            }
        }
        return Result.failure(IllegalStateException("重定向次数过多"))
    }

    private fun extractSiteJsonObjects(rawJson: String): Result<List<JSONObject>> {
        val trimmed = rawJson.trim().removePrefix("\uFEFF")
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("JSON 内容为空"))
        }
        val out = ArrayList<JSONObject>()
        try {
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    out.add(obj)
                }
                return Result.success(out)
            }
            if (trimmed.startsWith("{")) {
                val obj = JSONObject(trimmed)
                val candidates = listOf("sites", "sources", "list", "data")
                for (key in candidates) {
                    val arr = obj.optJSONArray(key)
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            out.add(item)
                        }
                        if (out.isNotEmpty()) return Result.success(out)
                    }
                }
                if (obj.has("baseUrl") || obj.has("url") || obj.has("mainUrl")) {
                    out.add(obj)
                    return Result.success(out)
                }
                if (obj.has("pluginLists")) {
                    return Result.failure(
                        IllegalArgumentException("检测到 CloudStream repo.json 索引文件，请改用同仓库的 sources.json 地址或站点 JSON 数组"),
                    )
                }
                return Result.failure(IllegalArgumentException("未在 JSON 中找到 sites / sources 数组或站点 url 字段"))
            }
            return Result.failure(IllegalArgumentException("输入既不是有效 http/https 链接也不是 JSON"))
        } catch (e: Exception) {
            return Result.failure(IllegalArgumentException("JSON 解析失败：${e.message ?: "格式错误"}"))
        }
    }

    /**
     * Pure-native sources.json / site array importer (supports remote http/https URL or pasted JSON).
     * Deduplicates by normalized baseUrl with O(1) HashSet lookup and persists atomically in one write.
     */
    fun importSitesFromUrlOrJson(
        context: Context,
        targetWorkspaceId: String,
        rawInput: String,
        useProxy: Boolean,
    ): NativeImportSitesResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return NativeImportSitesResult(ok = false, message = "请输入 sources.json 链接或粘贴 JSON")
        }
        val isUrl = trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)
        val payload = if (isUrl) {
            val fetched = fetchUrlTextBounded(trimmed, useProxy, MAX_IMPORT_BYTES)
            if (fetched.isFailure) {
                val err = fetched.exceptionOrNull()
                return NativeImportSitesResult(
                    ok = false,
                    message = "拉取失败：${err?.message ?: err?.javaClass?.simpleName ?: "网络异常"}",
                )
            }
            fetched.getOrThrow()
        } else {
            trimmed
        }
        val parsedRes = extractSiteJsonObjects(payload)
        if (parsedRes.isFailure) {
            return NativeImportSitesResult(
                ok = false,
                message = parsedRes.exceptionOrNull()?.message ?: "解析失败",
            )
        }
        val rawObjects = parsedRes.getOrThrow()
        if (rawObjects.isEmpty()) {
            return NativeImportSitesResult(ok = false, message = "未检测到可导入的站点记录")
        }

        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val nowMs = System.currentTimeMillis()
            val chosenWsId = if (snap.workspaces.any { it.id == targetWorkspaceId }) {
                targetWorkspaceId
            } else {
                snap.activeWorkspace?.id ?: "ws-default"
            }
            val existingWs = snap.workspaces.firstOrNull { it.id == chosenWsId }
            val existingSites = existingWs?.sites ?: emptyList()
            val seenUrls = HashSet<String>(existingSites.size + rawObjects.size)
            for (s in existingSites) {
                val norm = normalizeHttpUrlInput(s.baseUrl).trimEnd('/').lowercase(Locale.US)
                if (norm.isNotEmpty()) seenUrls.add(norm)
            }

            val addedItems = ArrayList<NativeSiteItem>()
            var skipped = 0
            val capacityLeft = (MAX_SITES_PER_WORKSPACE - existingSites.size).coerceAtLeast(0)
            for ((idx, obj) in rawObjects.withIndex()) {
                if (addedItems.size >= capacityLeft) {
                    skipped += rawObjects.size - idx
                    break
                }
                val normUrl = readSiteUrlFromJson(obj)
                val dedupeKey = normUrl.trimEnd('/').lowercase(Locale.US)
                val host = extractHost(normUrl)
                if (normUrl.isEmpty() || host.isEmpty() || !seenUrls.add(dedupeKey)) {
                    skipped++
                    continue
                }
                val copy = copyJsonObject(obj)
                val cleanName = copy.optString("name", "").trim().ifBlank { host }
                if (copy.optString("id", "").isBlank()) {
                    copy.put("id", "imp-$nowMs-$idx-${(host.hashCode() and 0xFFFF)}")
                }
                copy.put("name", cleanName)
                copy.put("mainUrl", normUrl)
                copy.put("baseUrl", normUrl)
                copy.put("url", normUrl)
                if (!copy.has("enabled")) copy.put("enabled", true)
                if (!copy.has("useProxy")) copy.put("useProxy", useProxy)
                if (!copy.has("createdAt")) copy.put("createdAt", formatIsoUtc(nowMs))
                addedItems.add(parseSingleSiteItem(copy, 0, existingSites.size + addedItems.size))
            }

            if (addedItems.isEmpty()) {
                return NativeImportSitesResult(
                    ok = false,
                    message = "没有新增站点（跳过 $skipped 个重复/无效条目或已达上限 $MAX_SITES_PER_WORKSPACE）",
                    addedCount = 0,
                    skippedCount = skipped,
                    workspaceId = chosenWsId,
                )
            }

            val nextWorkspaces = if (existingWs == null) {
                val wsJson = JSONObject().apply {
                    put("id", chosenWsId)
                    put("label", "综合影视")
                    put("category", "综合影视")
                    put("githubRepoName", "cloudstream-custom-repo")
                    put("config", JSONObject())
                }
                context.applicationContext
                    .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_ACTIVE_WS, chosenWsId)
                    .apply()
                listOf(
                    NativeWorkspaceItem(
                        id = chosenWsId,
                        label = "综合影视",
                        category = "综合影视",
                        githubRepoName = "cloudstream-custom-repo",
                        config = JSONObject(),
                        sites = addedItems,
                        rawJson = wsJson,
                    ),
                )
            } else {
                snap.workspaces.map { ws ->
                    if (ws.id != chosenWsId) ws
                    else ws.copy(sites = addedItems + ws.sites)
                }
            }

            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            val updated = patchWorkspacesSnapshot(context, nextWorkspaces, chosenWsId)
            return NativeImportSitesResult(
                ok = true,
                message = "已导入 ${addedItems.size} 个站点" + if (skipped > 0) "，跳过 $skipped 个" else "",
                addedCount = addedItems.size,
                skippedCount = skipped,
                workspaceId = chosenWsId,
                snapshot = updated,
            )
        }
    }

    private fun probeSingleBatchItem(site: NativeSiteItem, globalProxyEnabled: Boolean): NativeBatchProbeItem {
        val useProxy = site.useProxy || globalProxyEnabled
        val res = probeSiteUrl(site.baseUrl, useProxy)
        return NativeBatchProbeItem(
            siteId = site.id,
            siteName = site.name,
            baseUrl = site.baseUrl,
            ok = res.ok,
            httpCode = res.httpCode,
            latencyMs = res.latencyMs,
            hasCmsHint = res.detectedHints.any { it.contains("CMS", ignoreCase = true) || it.contains("采集", ignoreCase = true) },
            hasHlsHint = res.detectedHints.any { it.contains("HLS", ignoreCase = true) || it.contains("m3u8", ignoreCase = true) },
            hasCloudflare = res.detectedHints.any { it.contains("Cloudflare", ignoreCase = true) },
            sampleM3u8Url = res.sampleM3u8Url,
            message = res.message,
        )
    }

    /**
     * Bounded 4-thread concurrent health check across up to 20 enabled sites in the active workspace.
     * Supports unverifiedOnly fast-path and skips thread-pool creation when probing a single site.
     */
    fun probeWorkspaceSitesBatch(
        sites: List<NativeSiteItem>,
        globalProxyEnabled: Boolean,
        unverifiedOnly: Boolean = false,
    ): NativeBatchProbeResult {
        val targets = sites
            .filter { it.enabled && it.baseUrl.isNotBlank() && (!unverifiedOnly || !it.playableVerified) }
            .take(MAX_BATCH_PROBE_SITES)
        if (targets.isEmpty()) {
            val msg = if (unverifiedOnly) "当前仓库所有启用站点均已验证" else "当前仓库没有可体检的启用站点"
            return NativeBatchProbeResult(ok = false, message = msg)
        }
        val items = ArrayList<NativeBatchProbeItem>(targets.size)
        if (targets.size == 1) {
            items.add(probeSingleBatchItem(targets[0], globalProxyEnabled))
        } else {
            val pool = Executors.newFixedThreadPool(minOf(4, targets.size))
            try {
                val futures = targets.map { site ->
                    site to pool.submit(Callable { probeSingleBatchItem(site, globalProxyEnabled) })
                }
                for ((site, fut) in futures) {
                    try {
                        items.add(fut.get(10L, TimeUnit.SECONDS))
                    } catch (e: Exception) {
                        fut.cancel(true)
                        items.add(
                            NativeBatchProbeItem(
                                siteId = site.id,
                                siteName = site.name,
                                baseUrl = site.baseUrl,
                                ok = false,
                                message = "体检超时或失败",
                            ),
                        )
                    }
                }
            } finally {
                pool.shutdownNow()
            }
        }
        val sorted = items.sortedWith(
            compareByDescending<NativeBatchProbeItem> { it.ok }
                .thenByDescending { it.hasCmsHint }
                .thenBy { if (it.latencyMs > 0L) it.latencyMs else Long.MAX_VALUE },
        )
        val reachable = sorted.count { it.ok }
        val cmsHits = sorted.count { it.hasCmsHint }
        return NativeBatchProbeResult(
            ok = reachable > 0,
            message = "体检完成：${sorted.size} 站 · 可达 $reachable 站 · CMS 提示 $cmsHits 站",
            probedCount = sorted.size,
            reachableCount = reachable,
            cmsHintCount = cmsHits,
            items = sorted,
        )
    }

    /** Atomically marks reachable probed sites as verified in one disk write. */
    fun applyBatchProbeResults(
        context: Context,
        workspaceId: String,
        items: List<NativeBatchProbeItem>,
    ): NativeAppSnapshot {
        val statusById = HashMap<String, Boolean>(items.size)
        for (item in items) {
            if (item.ok) statusById[item.siteId] = true
        }
        if (statusById.isEmpty()) return loadSnapshot(context)
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            var changed = false
            val nextWorkspaces = snap.workspaces.mapIndexed { wsIdx, ws ->
                if (ws.id != workspaceId) return@mapIndexed ws
                var wsChanged = false
                val nextSites = ws.sites.mapIndexed { siteIdx, site ->
                    val shouldVerify = statusById[site.id] == true
                    if (shouldVerify && !site.playableVerified) {
                        val copy = copyJsonObject(site.rawJson)
                        copy.put("playableVerified", true)
                        wsChanged = true
                        changed = true
                        parseSingleSiteItem(copy, wsIdx, siteIdx)
                    } else {
                        site
                    }
                }
                if (wsChanged) ws.copy(sites = nextSites) else ws
            }
            if (!changed) return snap
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            return patchWorkspacesSnapshot(context, nextWorkspaces)
        }
    }

    private fun mutateWorkspaceSite(
        context: Context,
        workspaceId: String,
        siteId: String,
        transform: (JSONObject) -> JSONObject?,
    ): NativeAppSnapshot {
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            var changed = false
            val nextWorkspaces = snap.workspaces.mapIndexed { wsIdx, ws ->
                if (ws.id != workspaceId) return@mapIndexed ws
                var wsChanged = false
                val nextSites = ArrayList<NativeSiteItem>(ws.sites.size)
                ws.sites.forEachIndexed { siteIdx, site ->
                    if (site.id == siteId) {
                        val updatedObj = transform(copyJsonObject(site.rawJson))
                        if (updatedObj != null) {
                            nextSites.add(parseSingleSiteItem(updatedObj, wsIdx, siteIdx))
                        }
                        wsChanged = true
                        changed = true
                    } else {
                        nextSites.add(site)
                    }
                }
                if (wsChanged) ws.copy(sites = nextSites) else ws
            }
            if (changed) {
                persistWorkspacesFromSnapshot(context, nextWorkspaces)
                return patchWorkspacesSnapshot(context, nextWorkspaces)
            }
            return snap
        }
    }

    /** Public atomic helper for patching a single site's rawJson (SmartBrain transfer learning, custom HTTP headers, search templates). */
    fun patchSiteRawJson(
        context: Context,
        workspaceId: String,
        siteId: String,
        mutator: (JSONObject) -> Unit,
    ): NativeAppSnapshot {
        return mutateWorkspaceSite(context, workspaceId, siteId) { obj ->
            mutator(obj)
            obj
        }
    }

    fun toggleSiteEnabled(context: Context, workspaceId: String, siteId: String): NativeAppSnapshot {
        return mutateWorkspaceSite(context, workspaceId, siteId) { site ->
            site.put("enabled", !site.optBoolean("enabled", true))
            site
        }
    }

    fun toggleSiteProxy(context: Context, workspaceId: String, siteId: String): NativeAppSnapshot {
        val snap = mutateWorkspaceSite(context, workspaceId, siteId) { site ->
            site.put("useProxy", !site.optBoolean("useProxy", false))
            site
        }
        refreshProxyDirectHostsIfEnabled(context, snap.workspaces)
        return snap
    }

    // In-memory-only ephemeral anti-bot cookie sessions (never persisted to JSON or GitHub backup).
    private data class EphemeralSessionEntry(
        val cookies: String,
        val userAgent: String,
        val solvedAtMs: Long,
        val expiresAtMs: Long,
        val isExactExpiry: Boolean,
    )
    private val ephemeralHostSessions = java.util.concurrent.ConcurrentHashMap<String, EphemeralSessionEntry>()
    private val expiredHostMarkers = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val EPHEMERAL_DEFAULT_TTL_MS = 25 * 60 * 1000L
    private val EPHEMERAL_ANTIBOT_NAME_RE = Regex("^(?:cf_clearance|__cf_bm|_cfuvid|cf_chl_|__ddg)", RegexOption.IGNORE_CASE)

    /** Strips short-lived Cloudflare / DDoS-Guard anti-bot cookie tokens before persisting or exporting JSON. */
    fun stripEphemeralAntiBotCookies(rawCookie: String?): String {
        val raw = rawCookie?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val kept = ArrayList<String>()
        for (part in raw.split(';')) {
            val trimmed = part.trim()
            if (trimmed.isEmpty()) continue
            val eq = trimmed.indexOf('=')
            val name = if (eq > 0) trimmed.substring(0, eq).trim() else trimmed
            if (EPHEMERAL_ANTIBOT_NAME_RE.containsMatchIn(name)) continue
            kept.add(trimmed)
        }
        return kept.joinToString("; ")
    }

    private fun sanitizeJsonCookiesForExport(src: JSONObject): JSONObject {
        val copy = copyJsonObject(src)
        for (field in listOf("autoCookie", "cookie", "cookies")) {
            val v = copy.optString(field, "")
            if (v.isNotEmpty()) {
                val stripped = stripEphemeralAntiBotCookies(v)
                if (stripped.isEmpty()) copy.remove(field) else copy.put(field, stripped)
            }
        }
        copy.optJSONObject("suggestedSitePatch")?.let { patch ->
            val pCopy = copyJsonObject(patch)
            val v = pCopy.optString("autoCookie", "")
            if (v.isNotEmpty()) {
                val stripped = stripEphemeralAntiBotCookies(v)
                if (stripped.isEmpty()) pCopy.remove("autoCookie") else pCopy.put("autoCookie", stripped)
            }
            copy.put("suggestedSitePatch", pCopy)
        }
        copy.optJSONObject("customHeaders")?.let { hdr ->
            val hCopy = copyJsonObject(hdr)
            val keys = hdr.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k.equals("cookie", ignoreCase = true)) {
                    val stripped = stripEphemeralAntiBotCookies(hdr.optString(k, ""))
                    if (stripped.isEmpty()) hCopy.remove(k) else hCopy.put(k, stripped)
                }
            }
            copy.put("customHeaders", hCopy)
        }
        return copy
    }

    /** Parses earliest expiration timestamp (ms) from Set-Cookie headers for anti-bot cookies. */
    fun parseAntiBotCookieExpiryMs(setCookies: List<String>?, nowMs: Long = System.currentTimeMillis()): Long? {
        if (setCookies.isNullOrEmpty()) return null
        var earliest: Long? = null
        val rfcFmt = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
        for (raw in setCookies) {
            val parts = raw.split(';')
            val first = parts.firstOrNull()?.trim().orEmpty()
            val eqIdx = first.indexOf('=')
            if (eqIdx <= 0) continue
            val name = first.substring(0, eqIdx).trim()
            if (!EPHEMERAL_ANTIBOT_NAME_RE.containsMatchIn(name)) continue
            var expMs: Long? = null
            for (attr in parts.drop(1)) {
                val trimmed = attr.trim()
                val maxAge = Regex("^max-age\\s*=\\s*(-?\\d+)", RegexOption.IGNORE_CASE).find(trimmed)?.groupValues?.getOrNull(1)
                if (maxAge != null) {
                    val secs = maxAge.toLongOrNull()
                    if (secs != null) {
                        expMs = if (secs <= 0L) nowMs else nowMs + secs * 1000L
                        break
                    }
                }
                val expStr = Regex("^expires\\s*=\\s*(.+)$", RegexOption.IGNORE_CASE).find(trimmed)?.groupValues?.getOrNull(1)?.trim()
                if (!expStr.isNullOrEmpty()) {
                    try {
                        val parsed = rfcFmt.parse(expStr.replace('-', ' '))
                        if (parsed != null) expMs = parsed.time
                    } catch (_: Throwable) {
                    }
                }
            }
            if (expMs != null && (earliest == null || expMs < earliest)) {
                earliest = expMs
            }
        }
        return earliest
    }

    /** Stores an ephemeral anti-bot cookie session in memory only. */
    fun saveEphemeralHostSession(
        rawUrl: String,
        cookieHeader: String,
        exactExpiresAtMs: Long? = null,
        userAgent: String = "",
    ) {
        val host = extractHost(rawUrl).lowercase(Locale.US)
        val cleanCookie = cookieHeader.replace(Regex("[\\r\\n]+"), " ").trim()
        if (host.isEmpty() || cleanCookie.isEmpty()) return
        val now = System.currentTimeMillis()
        val expMs = exactExpiresAtMs ?: (now + EPHEMERAL_DEFAULT_TTL_MS)
        ephemeralHostSessions[host] = EphemeralSessionEntry(
            cookies = cleanCookie,
            userAgent = userAgent.trim(),
            solvedAtMs = now,
            expiresAtMs = expMs,
            isExactExpiry = exactExpiresAtMs != null,
        )
        expiredHostMarkers.remove(host)
    }

    /** Returns valid anti-bot + WebView cookies for host/rootDomain, merged cleanly. */
    fun getEphemeralHostSessionCookie(rawUrl: String): String {
        val host = extractHost(rawUrl).lowercase(Locale.US)
        if (host.isEmpty()) return ""
        val rootParts = host.split('.')
        val rootDomain = if (rootParts.size >= 3) {
            "${rootParts[rootParts.size - 2]}.${rootParts[rootParts.size - 1]}"
        } else {
            ""
        }
        val merged = LinkedHashMap<String, String>()
        fun absorbCookieStr(rawCookie: String?) {
            val clean = rawCookie?.trim().orEmpty()
            if (clean.isEmpty()) return
            for (part in clean.split(';')) {
                val p = part.trim()
                val eq = p.indexOf('=')
                if (eq <= 0) continue
                val k = p.substring(0, eq).trim()
                if (k.isEmpty()) continue
                merged[k] = p
            }
        }
        try {
            val cm = android.webkit.CookieManager.getInstance()
            val scheme = try {
                android.net.Uri.parse(rawUrl).scheme?.takeIf { it.isNotBlank() } ?: "https"
            } catch (_: Throwable) {
                "https"
            }
            if (rootDomain.isNotEmpty()) {
                absorbCookieStr(cm.getCookie("$scheme://$rootDomain/"))
            }
            absorbCookieStr(cm.getCookie("$scheme://$host/"))
            absorbCookieStr(cm.getCookie("$scheme://www.$host/"))
            absorbCookieStr(cm.getCookie(rawUrl))
        } catch (_: Throwable) {
        }
        val now = System.currentTimeMillis()
        for (h in listOfNotNull(rootDomain.takeIf { it.isNotEmpty() }, host)) {
            val entry = ephemeralHostSessions[h] ?: continue
            if (now > entry.expiresAtMs) {
                ephemeralHostSessions.remove(h)
                expiredHostMarkers[h] = entry.expiresAtMs
            } else {
                absorbCookieStr(entry.cookies)
            }
        }
        return merged.values.joinToString("; ")
    }

    /** Returns recorded WebView User-Agent for host/rootDomain, falling back to modern Mobile Chrome UA. */
    fun getEphemeralHostSessionUserAgent(rawUrl: String): String {
        val host = extractHost(rawUrl).lowercase(Locale.US)
        if (host.isEmpty()) return MOBILE_CHROME_UA
        val now = System.currentTimeMillis()
        val rootParts = host.split('.')
        val rootDomain = if (rootParts.size >= 3) {
            "${rootParts[rootParts.size - 2]}.${rootParts[rootParts.size - 1]}"
        } else {
            ""
        }
        for (h in listOfNotNull(host, rootDomain.takeIf { it.isNotEmpty() })) {
            val entry = ephemeralHostSessions[h] ?: continue
            if (now <= entry.expiresAtMs && entry.userAgent.isNotBlank()) {
                return entry.userAgent
            }
        }
        return MOBILE_CHROME_UA
    }

    data class NativeSessionCookieStatus(
        val active: Boolean,
        val host: String = "",
        val expiresAtMs: Long = 0L,
        val remainingMs: Long = 0L,
        val isExactExpiry: Boolean = false,
        val cookieCount: Int = 0,
    )

    /** Returns live session/temporary cookie status for display above the search box. */
    fun getEphemeralHostSessionStatus(rawUrl: String): NativeSessionCookieStatus {
        val host = extractHost(rawUrl).lowercase(Locale.US)
        if (host.isEmpty()) return NativeSessionCookieStatus(active = false)
        val rootParts = host.split('.')
        val rootDomain = if (rootParts.size >= 3) {
            "${rootParts[rootParts.size - 2]}.${rootParts[rootParts.size - 1]}"
        } else {
            ""
        }
        val now = System.currentTimeMillis()
        var bestEntry: EphemeralSessionEntry? = null
        for (h in listOfNotNull(host, rootDomain.takeIf { it.isNotEmpty() })) {
            val entry = ephemeralHostSessions[h] ?: continue
            if (now > entry.expiresAtMs) {
                ephemeralHostSessions.remove(h)
                expiredHostMarkers[h] = entry.expiresAtMs
                continue
            }
            if (bestEntry == null || entry.expiresAtMs > bestEntry.expiresAtMs) {
                bestEntry = entry
            }
        }
        val mergedCookie = getEphemeralHostSessionCookie(rawUrl)
        val count = mergedCookie.split(';').count { it.contains('=') && it.trim().isNotEmpty() }
        if (bestEntry != null && count > 0) {
            return NativeSessionCookieStatus(
                active = true,
                host = host,
                expiresAtMs = bestEntry.expiresAtMs,
                remainingMs = (bestEntry.expiresAtMs - now).coerceAtLeast(0L),
                isExactExpiry = bestEntry.isExactExpiry,
                cookieCount = count,
            )
        }
        if (count > 0) {
            return NativeSessionCookieStatus(
                active = true,
                host = host,
                expiresAtMs = 0L,
                remainingMs = 0L,
                isExactExpiry = false,
                cookieCount = count,
            )
        }
        return NativeSessionCookieStatus(active = false, host = host)
    }

    /** Clears ephemeral session cookies and WebView CookieManager entries for the specified host. */
    fun clearEphemeralHostSession(rawUrl: String) {
        val host = extractHost(rawUrl).lowercase(Locale.US)
        if (host.isEmpty()) return
        val rootParts = host.split('.')
        val rootDomain = if (rootParts.size >= 3) {
            "${rootParts[rootParts.size - 2]}.${rootParts[rootParts.size - 1]}"
        } else {
            ""
        }
        val hosts = listOfNotNull(host, rootDomain.takeIf { it.isNotEmpty() }, "www.$host")
        val existingRaw = getEphemeralHostSessionCookie(rawUrl)
        for (h in hosts) {
            ephemeralHostSessions.remove(h)
            expiredHostMarkers.remove(h)
        }
        try {
            val cm = android.webkit.CookieManager.getInstance()
            val scheme = try {
                android.net.Uri.parse(rawUrl).scheme?.takeIf { it.isNotBlank() } ?: "https"
            } catch (_: Throwable) {
                "https"
            }
            val names = LinkedHashSet<String>()
            for (part in existingRaw.split(';')) {
                val eq = part.indexOf('=')
                if (eq > 0) {
                    val n = part.substring(0, eq).trim()
                    if (n.isNotEmpty()) names.add(n)
                }
            }
            for (h in hosts) {
                val originUrl = "$scheme://$h/"
                for (n in names) {
                    cm.setCookie(originUrl, "$n=; Max-Age=0; Path=/")
                    if (rootDomain.isNotEmpty()) {
                        cm.setCookie(originUrl, "$n=; Max-Age=0; Path=/; Domain=.$rootDomain")
                    }
                }
            }
            cm.flush()
        } catch (_: Throwable) {
        }
    }

    /** Explicitly marks a host's ephemeral anti-bot session expired so callers prompt re-verification. */
    fun markEphemeralHostSessionExpired(rawUrl: String) {
        val host = extractHost(rawUrl).lowercase(Locale.US)
        if (host.isEmpty()) return
        ephemeralHostSessions.remove(host)
        expiredHostMarkers[host] = System.currentTimeMillis()
    }

    fun isEphemeralHostSessionExpired(rawUrl: String): Boolean {
        val host = extractHost(rawUrl).lowercase(Locale.US)
        if (host.isEmpty()) return false
        val entry = ephemeralHostSessions[host]
        if (entry != null && System.currentTimeMillis() > entry.expiresAtMs) {
            ephemeralHostSessions.remove(host)
            expiredHostMarkers[host] = entry.expiresAtMs
            return true
        }
        return expiredHostMarkers.containsKey(host)
    }

    @Volatile
    private var appContextRef: android.content.Context? = null

    @Volatile
    private var searchWebViewRelay: WebViewStreamRelay? = null

    private val searchRelayLock = Any()

    /** Binds application context so non-CMS search can reuse Chromium WebViewStreamRelay on Cloudflare TLS blocks. */
    fun bindAppContext(context: android.content.Context) {
        appContextRef = context.applicationContext
        loadAdFilterConfig(context.applicationContext)
    }

    /**
     * Fetches HTML/JSON through Android's real Chromium WebView (shared CookieManager + BoringSSL TLS + HTTP/2)
     * so verified cf_clearance sessions work even when Cloudflare blocks Java HttpURLConnection TLS fingerprints.
     */
    fun fetchHtmlViaWebViewRelay(
        targetUrl: String,
        originUrl: String,
        timeoutMs: Int = 9_500,
    ): Triple<Int, String, String>? {
        val ctx = appContextRef ?: return null
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return null
        return try {
            val relay = synchronized(searchRelayLock) {
                searchWebViewRelay ?: WebViewStreamRelay(ctx).also { searchWebViewRelay = it }
            }
            val ua = getEphemeralHostSessionUserAgent(targetUrl)
            val res = relay.fetchHtml(
                relay.allocateRequestId(),
                targetUrl,
                originUrl,
                ua,
                timeoutMs,
            )
            if (res.error.isNotBlank() && res.status == 0) {
                appendLog("WARN", "WV_RELAY", "${extractHost(targetUrl)} relay error: ${res.error.take(60)}")
                return null
            }
            val bodyStr = if (res.body.isNotEmpty()) String(res.body, Charsets.UTF_8) else ""
            val finalUrl = res.finalUrl.ifBlank { targetUrl }
            Triple(res.status, bodyStr, finalUrl)
        } catch (t: Throwable) {
            appendLog("WARN", "WV_RELAY", "${extractHost(targetUrl)} relay fail: ${t.message?.take(50)}")
            null
        }
    }

    /**
     * Loads targetUrl inside a headless Chromium WebView with full JavaScript/DOM execution
     * (sharing CookieManager & User-Agent) so SPA/Nuxt/React/Vue/Cloudflare-gated sites return
     * their fully rendered video cards and navigation catalogs.
     */
    fun fetchRenderedHtmlViaWebViewRelay(
        targetUrl: String,
        timeoutMs: Int = 11_000,
    ): Triple<Int, String, String>? {
        val ctx = appContextRef ?: return null
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return null
        return try {
            val relay = synchronized(searchRelayLock) {
                searchWebViewRelay ?: WebViewStreamRelay(ctx).also { searchWebViewRelay = it }
            }
            val ua = getEphemeralHostSessionUserAgent(targetUrl)
            val res = relay.fetchRenderedHtml(targetUrl, ua, timeoutMs)
            if (res.error.isNotBlank() && res.status == 0) {
                appendLog("WARN", "WV_RENDER", "${extractHost(targetUrl)} render error: ${res.error.take(60)}")
                return null
            }
            val bodyStr = if (res.body.isNotEmpty()) String(res.body, Charsets.UTF_8) else ""
            val finalUrl = res.finalUrl.ifBlank { targetUrl }
            Triple(res.status, bodyStr, finalUrl)
        } catch (t: Throwable) {
            appendLog("WARN", "WV_RENDER", "${extractHost(targetUrl)} render fail: ${t.message?.take(50)}")
            null
        }
    }

    /** Clears learned player/script memory & ephemeral anti-bot session for a single site so it re-learns cleanly. */
    fun clearLearnedSitePlayerMemory(
        context: Context,
        workspaceId: String,
        siteId: String,
        rawBaseUrl: String,
    ): NativeAppSnapshot {
        val host = extractHost(rawBaseUrl).lowercase(Locale.US)
        if (host.isNotEmpty()) {
            ephemeralHostSessions.remove(host)
            expiredHostMarkers.remove(host)
        }
        NativePosterLoader.evictPosterUrl(context, rawBaseUrl)
        return mutateWorkspaceSite(context, workspaceId, siteId) { site ->
            site.remove("dynamicPlayer")
            site.remove("suggestedSitePatch")
            site.remove("learnedScripts")
            site.remove("autoCookie")
            site.remove("streamHints")
            site.put("playableVerified", false)
            site.put("updatedAt", formatIsoUtc(System.currentTimeMillis()))
            site
        }
    }

    fun removeSite(context: Context, workspaceId: String, siteId: String): NativeAppSnapshot {
        return mutateWorkspaceSite(context, workspaceId, siteId) { null }
    }

    private fun mutateWatchHistoryItem(
        context: Context,
        itemKey: String,
        moveToFront: Boolean = false,
        transform: (JSONObject) -> JSONObject?,
    ): NativeAppSnapshot {
        if (itemKey.isBlank()) return loadSnapshot(context)
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            var changed = false
            var frontItem: NativeWatchHistoryItem? = null
            val nextList = ArrayList<NativeWatchHistoryItem>(snap.watchHistory.size)
            snap.watchHistory.forEachIndexed { idx, item ->
                if (!changed && item.key == itemKey) {
                    val updatedObj = transform(copyJsonObject(item.rawJson))
                    changed = true
                    if (updatedObj != null) {
                        val parsed = parseSingleWatchHistoryItem(updatedObj, idx)
                        if (moveToFront) frontItem = parsed else nextList.add(parsed)
                    }
                } else {
                    nextList.add(item)
                }
            }
            if (changed) {
                val promotedHead = frontItem
                val finalList = if (promotedHead != null) {
                    val promoted = ArrayList<NativeWatchHistoryItem>(nextList.size + 1)
                    promoted.add(promotedHead)
                    promoted.addAll(nextList)
                    promoted
                } else {
                    nextList
                }
                persistHistoryFromSnapshot(context, finalList)
                val updatedSnap = snap.copy(watchHistory = finalList)
                cachedSnapshot = updatedSnap
                return updatedSnap
            }
            return snap
        }
    }

    /**
     * Writes back returned playback position from NativeComposePlayerActivity into watch history.
     * Guards against wiping saved progress (>3s) with transient <0.5s positions on fast close.
     */
    fun updateWatchProgress(
        context: Context,
        itemKey: String,
        positionMs: Long,
        durationMs: Long = 0L,
        episodeLabel: String = "",
        streamUrl: String = "",
        isHls: Boolean? = null,
    ): NativeAppSnapshot {
        val incomingCurSec = (positionMs / 1000.0).coerceAtLeast(0.0)
        val incomingDurSec = (durationMs / 1000.0).coerceAtLeast(0.0)
        val cleanEp = episodeLabel.trim()
        val cleanStream = streamUrl.trim()
        return mutateWatchHistoryItem(context, itemKey, moveToFront = true) { copy ->
            val prevStream = copy.optString("streamUrl", copy.optString("lastStreamUrl", "")).trim()
            val switchedEpisode = cleanStream.isNotEmpty() && cleanStream != prevStream
            val prevCur = copy.optDouble("currentTimeSeconds", 0.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0
            val prevDur = copy.optDouble("durationSeconds", 0.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0
            if (!switchedEpisode && incomingCurSec <= 0.5 && prevCur >= 3.0) {
                return@mutateWatchHistoryItem copy
            }
            val nextDur = if (incomingDurSec > 0.0) incomingDurSec else if (switchedEpisode) 0.0 else prevDur
            val clampedCur = if (nextDur > 0.0) incomingCurSec.coerceAtMost(nextDur) else incomingCurSec
            val ratio = if (nextDur > 0.0) (clampedCur / nextDur).coerceIn(0.0, 1.0) else 0.0
            val completed = nextDur >= 10.0 && ratio >= COMPLETE_THRESHOLD_RATIO
            val nowMs = System.currentTimeMillis()

            if (cleanEp.isNotEmpty()) copy.put("episodeLabel", cleanEp)
            if (cleanStream.isNotEmpty()) copy.put("streamUrl", cleanStream)
            if (isHls != null) copy.put("isHls", isHls)
            copy.put("currentTimeSeconds", Math.round(clampedCur * 100.0) / 100.0)
            copy.put("durationSeconds", Math.round(nextDur * 100.0) / 100.0)
            copy.put("progressRatio", Math.round(ratio * 10000.0) / 10000.0)
            copy.put("completed", completed)
            copy.put("lastWatchedAt", formatIsoUtc(nowMs))
            copy.put("updatedAtMs", nowMs)
            copy
        }
    }

    /** Serializes up to 200 episodes within ~96KB so Binder Intent extras never hit TransactionTooLargeException. */
    fun buildPlaylistJson(episodes: List<NativeVodEpisode>): String {
        if (episodes.size <= 1) return ""
        val arr = JSONArray()
        var approxBytes = 2
        val limit = minOf(episodes.size, 200)
        for (i in 0 until limit) {
            val ep = episodes[i]
            val obj = JSONObject()
                .put("name", ep.name)
                .put("url", ep.url)
                .put("isHls", ep.isHls)
            if (ep.referer.isNotBlank()) obj.put("referer", ep.referer)
            if (ep.origin.isNotBlank()) obj.put("origin", ep.origin)
            if (ep.preferNoReferer) obj.put("preferNoReferer", true)
            val entry = obj.toString()
            if (approxBytes + entry.length + 1 > 96_000) break
            arr.put(obj)
            approxBytes += entry.length + 1
        }
        return if (arr.length() > 1) arr.toString() else ""
    }

    fun toggleWatchHistoryCompleted(context: Context, itemKey: String): NativeAppSnapshot {
        return mutateWatchHistoryItem(context, itemKey) { copy ->
            val dur = copy.optDouble("durationSeconds", 0.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0
            val curCompleted = copy.optBoolean("completed", false)
            val nextCompleted = !curCompleted
            copy.put("completed", nextCompleted)
            if (nextCompleted) {
                copy.put("progressRatio", 1.0)
                if (dur > 0.0) copy.put("currentTimeSeconds", dur)
            } else {
                val cur = copy.optDouble("currentTimeSeconds", 0.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0
                if (dur > 0.0 && cur >= dur * COMPLETE_THRESHOLD_RATIO) {
                    copy.put("currentTimeSeconds", 0.0)
                    copy.put("progressRatio", 0.0)
                }
            }
            copy
        }
    }

    fun resetWatchHistoryProgress(context: Context, itemKey: String): NativeAppSnapshot {
        return mutateWatchHistoryItem(context, itemKey) { copy ->
            copy.put("currentTimeSeconds", 0.0)
            copy.put("progressRatio", 0.0)
            copy.put("completed", false)
            copy
        }
    }

    fun updateWatchHistoryTags(context: Context, itemKey: String, tags: List<String>): NativeAppSnapshot {
        val seen = HashSet<String>()
        val cleanArr = JSONArray()
        for (raw in tags) {
            val clean = normalizeTagName(raw)
            val lower = clean.lowercase(Locale.US)
            if (clean.isEmpty() || !seen.add(lower)) continue
            cleanArr.put(clean)
            if (cleanArr.length() >= MAX_TAGS_PER_ITEM) break
        }
        return mutateWatchHistoryItem(context, itemKey) { copy ->
            copy.put("tags", cleanArr)
            copy
        }
    }

    fun updateWatchHistoryNote(context: Context, itemKey: String, rawNote: String): NativeAppSnapshot {
        val clean = rawNote.trim().take(500)
        return mutateWatchHistoryItem(context, itemKey) { copy ->
            if (clean.isEmpty()) {
                copy.remove("note")
                copy.remove("notes")
            } else {
                copy.put("note", clean)
                val notesArr = JSONArray()
                for (line in clean.split('\n')) {
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) notesArr.put(trimmed)
                }
                copy.put("notes", notesArr)
            }
            copy
        }
    }

    /** Persists a recovered valid poster URL back to the watch history item so future loads avoid the dead URL. */
    fun updateWatchHistoryPoster(context: Context, itemKey: String, newPosterUrl: String): NativeAppSnapshot {
        val clean = normalizeHttpUrlInput(newPosterUrl)
        if (clean.isEmpty()) return loadSnapshot(context)
        return mutateWatchHistoryItem(context, itemKey) { copy ->
            if (copy.optString("posterUrl", "") == clean) return@mutateWatchHistoryItem copy
            copy.put("posterUrl", clean)
            copy
        }
    }

    /** Marks a matching watch history entry (by streamUrl or title) as sliced with saved frame count. */
    fun markWatchHistorySlicedByStreamOrTitle(
        context: Context,
        streamUrl: String,
        videoTitle: String,
        sliceCount: Int,
    ): Boolean {
        val cleanStream = streamUrl.trim()
        val cleanTitle = videoTitle.trim()
        if (cleanStream.isEmpty() && cleanTitle.isEmpty()) return false
        val safeCount = sliceCount.coerceAtLeast(1)
        val snap = loadSnapshot(context)
        val match = snap.watchHistory.firstOrNull { h ->
            (cleanStream.isNotEmpty() && h.streamUrl.trim() == cleanStream) ||
                (cleanTitle.isNotEmpty() && h.title.trim().equals(cleanTitle, ignoreCase = true))
        } ?: return false
        mutateWatchHistoryItem(context, match.key) { copy ->
            val prev = copy.optInt("sliceCount", 0)
            copy.put("hasSlices", true)
            copy.put("sliceCount", maxOf(prev, safeCount))
            copy.put("slicedAtMs", System.currentTimeMillis())
            copy
        }
        return true
    }

    fun updateWatchHistoryCapturedStream(
        context: Context,
        itemKey: String,
        streamUrl: String,
        isHls: Boolean,
        referer: String = "",
        userAgent: String = "",
        pageUrl: String = "",
        cookie: String = "",
        origin: String = "",
        preferNoReferer: Boolean = false,
    ): NativeAppSnapshot {
        val cleanStream = streamUrl.trim()
        if (cleanStream.isEmpty()) return loadSnapshot(context)
        val linkInfo = NativeVideoSpecsAndProfileEngine.analyzeStreamLink(
            streamUrl = cleanStream,
            referer = referer,
            cookie = cookie,
        )
        return mutateWatchHistoryItem(context, itemKey, moveToFront = true) { copy ->
            val nowMs = System.currentTimeMillis()
            copy.put("streamUrl", cleanStream)
            copy.put("lastStreamUrl", cleanStream)
            copy.put("isHls", isHls)
            copy.put("streamType", if (isHls) "hls" else "mp4")
            if (preferNoReferer) {
                copy.put("referer", "")
                copy.put("origin", "")
                copy.put("preferNoReferer", true)
            } else {
                copy.put("preferNoReferer", false)
                if (referer.isNotBlank()) copy.put("referer", referer.trim())
                if (origin.isNotBlank()) copy.put("origin", origin.trim())
            }
            if (userAgent.isNotBlank()) copy.put("userAgent", userAgent.trim())
            if (cookie.isNotBlank()) copy.put("cookie", cookie.trim())
            val cleanPage = pageUrl.trim()
            if (cleanPage.isNotBlank() && !isDirectMediaUrl(cleanPage)) {
                val existingPage = copy.optString("pageUrl", "").trim()
                val existingDetail = copy.optString("detailUrl", "").trim()
                // Never downgrade a deep play/detail page URL back to a bare site homepage
                if (!isBareHomepageUrl(cleanPage) || existingPage.isEmpty() || isBareHomepageUrl(existingPage)) {
                    copy.put("pageUrl", cleanPage)
                }
                if (!isBareHomepageUrl(cleanPage) && (existingDetail.isEmpty() || isBareHomepageUrl(existingDetail))) {
                    copy.put("detailUrl", cleanPage)
                }
            }
            copy.put("lastSource", "in_app_browser")
            copy.put("captureMethod", "silent_sniff")
            copy.put("streamLinkType", linkInfo.type)
            copy.put("streamLinkReason", linkInfo.reason)
            if (linkInfo.streamHost.isNotBlank()) copy.put("streamHost", linkInfo.streamHost)
            if (linkInfo.expiresAtMs != null && linkInfo.expiresAtMs > 0L) {
                copy.put("streamExpiresAt", linkInfo.expiresAtMs)
            } else {
                copy.remove("streamExpiresAt")
            }
            copy.put("updatedAtMs", nowMs)
            copy
        }
    }

    /**
     * Upserts a pure-native playback entry into watch history (zero WebView).
     * Promotes existing matching entry (by exact streamUrl, or pageUrl+episodeLabel)
     * while preserving saved progress, deep play/detail URLs, and tags, or inserts a new head entry.
     * Returns (historyKey, updatedSnapshot) so playerLauncher writes back resume position.
     */
    fun recordNativeWatchHistory(
        context: Context,
        title: String,
        siteName: String,
        pageUrl: String,
        streamUrl: String,
        posterUrl: String = "",
        episodeLabel: String = "",
        isHls: Boolean = isHlsStreamUrl(streamUrl),
        useProxy: Boolean = false,
        detailUrl: String = "",
        siteUrl: String = "",
        plot: String = "",
        releaseDate: String = "",
        score: String = "",
        lineName: String = "",
    ): Pair<String, NativeAppSnapshot> {
        val cleanStream = streamUrl.trim()
        val cleanPageRaw = pageUrl.trim()
        val cleanDetailRaw = detailUrl.trim()
        val cleanSiteUrl = siteUrl.trim()
        val cleanPage = cleanPageRaw.takeIf { it.isNotEmpty() && !isDirectMediaUrl(it) }
            ?: cleanDetailRaw.takeIf { it.isNotEmpty() && !isDirectMediaUrl(it) }
            ?: cleanSiteUrl
        val cleanDetail = cleanDetailRaw.takeIf { it.isNotEmpty() && !isDirectMediaUrl(it) }
            ?: cleanPage.takeIf { it.isNotEmpty() && !isBareHomepageUrl(it) }
            ?: cleanPage
        val cleanEpisode = episodeLabel.trim()
        val cleanTitle = title.trim().ifBlank { "未命名视频" }
        val cleanSite = siteName.trim().ifBlank { extractHost(cleanDetail.ifBlank { cleanPage.ifBlank { cleanSiteUrl.ifBlank { cleanStream } } }) }
        val cleanPoster = posterUrl.trim()
        val cleanPlot = plot.trim().take(600)
        val cleanRelease = releaseDate.trim().take(32)
        val cleanScore = score.trim().take(16)
        val cleanLineName = lineName.trim().take(48)
        val nowMs = System.currentTimeMillis()
        val nowIso = formatIsoUtc(nowMs)

        synchronized(ioLock) {
            val snap = loadSnapshot(context, forceReload = false)
            val prev = snap.watchHistory
            var matchIdx = -1
            for (i in prev.indices) {
                val item = prev[i]
                val streamMatch = cleanStream.isNotEmpty() && item.streamUrl == cleanStream
                val epMatch = cleanPage.isNotEmpty() && !isBareHomepageUrl(cleanPage) &&
                    item.pageUrl == cleanPage && item.episodeLabel == cleanEpisode
                val detailMatch = cleanDetail.isNotEmpty() && !isBareHomepageUrl(cleanDetail) &&
                    item.detailUrl == cleanDetail && item.episodeLabel == cleanEpisode
                if (streamMatch || epMatch || detailMatch) {
                    matchIdx = i
                    break
                }
            }

            val nextObj: JSONObject
            val resultKey: String
            if (matchIdx >= 0) {
                val existing = prev[matchIdx]
                nextObj = copyJsonObject(existing.rawJson)
                resultKey = existing.key
                nextObj.put("id", existing.key)
                nextObj.put("title", cleanTitle)
                nextObj.put("siteName", cleanSite)
                if (cleanPage.isNotEmpty() && (!isBareHomepageUrl(cleanPage) || existing.pageUrl.isBlank() || isBareHomepageUrl(existing.pageUrl))) {
                    nextObj.put("pageUrl", cleanPage)
                }
                if (cleanDetail.isNotEmpty() && (!isBareHomepageUrl(cleanDetail) || existing.detailUrl.isBlank() || isBareHomepageUrl(existing.detailUrl))) {
                    nextObj.put("detailUrl", cleanDetail)
                }
                if (cleanSiteUrl.isNotEmpty()) nextObj.put("siteUrl", cleanSiteUrl)
                if (cleanStream.isNotEmpty()) nextObj.put("streamUrl", cleanStream)
                if (cleanPoster.isNotEmpty()) nextObj.put("posterUrl", cleanPoster)
                if (cleanEpisode.isNotEmpty()) nextObj.put("episodeLabel", cleanEpisode)
                if (cleanPlot.isNotEmpty()) nextObj.put("plot", cleanPlot)
                if (cleanRelease.isNotEmpty()) nextObj.put("releaseDate", cleanRelease)
                if (cleanScore.isNotEmpty()) nextObj.put("score", cleanScore)
                if (cleanLineName.isNotEmpty()) nextObj.put("lineName", cleanLineName)
                nextObj.put("isHls", isHls)
                nextObj.put("useProxy", useProxy || existing.useProxy)
                nextObj.put("watchCount", existing.watchCount + 1)
                nextObj.put("lastWatchedAt", nowIso)
                nextObj.put("updatedAtMs", nowMs)
            } else {
                resultKey = "native_${nowMs}_${UUID.randomUUID().toString().take(8)}"
                nextObj = JSONObject().apply {
                    put("id", resultKey)
                    put("key", resultKey)
                    put("title", cleanTitle)
                    put("siteName", cleanSite)
                    put("pageUrl", cleanPage)
                    put("detailUrl", cleanDetail)
                    if (cleanSiteUrl.isNotEmpty()) put("siteUrl", cleanSiteUrl)
                    put("posterUrl", cleanPoster)
                    put("streamUrl", cleanStream)
                    put("episodeLabel", cleanEpisode)
                    if (cleanPlot.isNotEmpty()) put("plot", cleanPlot)
                    if (cleanRelease.isNotEmpty()) put("releaseDate", cleanRelease)
                    if (cleanScore.isNotEmpty()) put("score", cleanScore)
                    if (cleanLineName.isNotEmpty()) put("lineName", cleanLineName)
                    put("isHls", isHls)
                    put("useProxy", useProxy)
                    put("currentTimeSeconds", 0.0)
                    put("durationSeconds", 0.0)
                    put("progressRatio", 0.0)
                    put("completed", false)
                    put("watchCount", 1)
                    put("lastWatchedAt", nowIso)
                    put("updatedAtMs", nowMs)
                    put("tags", JSONArray())
                }
            }

            val updatedItem = parseSingleWatchHistoryItem(nextObj, 0)
            val cap = minOf(prev.size + (if (matchIdx >= 0) 0 else 1), MAX_HISTORY_ITEMS)
            val nextList = ArrayList<NativeWatchHistoryItem>(cap)
            nextList.add(updatedItem)
            for (i in prev.indices) {
                if (i == matchIdx) continue
                if (nextList.size >= MAX_HISTORY_ITEMS) break
                nextList.add(prev[i])
            }
            persistHistoryFromSnapshot(context, nextList)
            val updatedSnap = snap.copy(watchHistory = nextList)
            cachedSnapshot = updatedSnap
            return resultKey to updatedSnap
        }
    }

    fun removeWatchHistory(context: Context, key: String): NativeAppSnapshot {
        val posterToEvict = loadSnapshot(context).watchHistory.firstOrNull { it.key == key }?.posterUrl.orEmpty()
        val updated = mutateWatchHistoryItem(context, key) { null }
        removeHistoryPlaylist(context, key)
        if (posterToEvict.isNotBlank()) {
            NativePosterLoader.evictPosterUrl(context, posterToEvict)
        }
        return updated
    }

    fun clearWatchHistory(context: Context): NativeAppSnapshot {
        synchronized(ioLock) {
            writeText(File(dir(context), FILE_HISTORY), "[]")
            writeText(File(dir(context), FILE_PLAYLISTS), "{}")
            cachedPlaylists = LinkedHashMap()
            NativePosterLoader.clearAllCaches(context)
            val cur = cachedSnapshot
            return if (cur != null) {
                val updated = cur.copy(watchHistory = emptyList())
                cachedSnapshot = updated
                updated
            } else {
                loadSnapshot(context, forceReload = true)
            }
        }
    }

    /** Removes multiple watch history entries and their saved playlists atomically. */
    fun batchRemoveWatchHistory(context: Context, keys: Set<String>): NativeAppSnapshot {
        if (keys.isEmpty()) return loadSnapshot(context)
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val removedPosters = snap.watchHistory.filter { keys.contains(it.key) }.map { it.posterUrl }.filter { it.isNotBlank() }
            val nextHistory = snap.watchHistory.filterNot { keys.contains(it.key) }
            if (nextHistory.size == snap.watchHistory.size) return snap
            persistHistoryFromSnapshot(context, nextHistory)
            val pMap = loadPlaylistsLocked(context)
            var pChanged = false
            for (k in keys) {
                if (pMap.remove(k) != null) pChanged = true
            }
            if (pChanged) persistPlaylistsLocked(context, pMap)
            for (pUrl in removedPosters) {
                NativePosterLoader.evictPosterUrl(context, pUrl)
            }
            val updated = snap.copy(watchHistory = nextHistory)
            cachedSnapshot = updated
            appendLog("INFO", "HIST", "批量删除 ${snap.watchHistory.size - nextHistory.size} 条观看历史")
            return updated
        }
    }

    /** Marks multiple watch history entries as completed or in-progress atomically. */
    fun batchMarkWatchHistoryCompleted(
        context: Context,
        keys: Set<String>,
        completed: Boolean,
    ): NativeAppSnapshot {
        if (keys.isEmpty()) return loadSnapshot(context)
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val nextHistory = snap.watchHistory.mapIndexed { idx, item ->
                if (!keys.contains(item.key)) {
                    item
                } else {
                    val copy = copyJsonObject(item.rawJson)
                    copy.put("completed", completed)
                    if (completed && item.durationSeconds > 0.0) {
                        copy.put("progressRatio", 1.0)
                    }
                    parseSingleWatchHistoryItem(copy, idx) ?: item
                }
            }
            persistHistoryFromSnapshot(context, nextHistory)
            val updated = snap.copy(watchHistory = nextHistory)
            cachedSnapshot = updated
            return updated
        }
    }

    /** Appends a normalized tag to multiple watch history entries without duplicates. */
    fun batchAddTagToWatchHistory(
        context: Context,
        keys: Set<String>,
        rawTag: String,
    ): NativeAppSnapshot {
        val cleanTag = normalizeTagName(rawTag)
        if (keys.isEmpty() || cleanTag.isEmpty()) return loadSnapshot(context)
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val nextHistory = snap.watchHistory.mapIndexed { idx, item ->
                if (!keys.contains(item.key)) {
                    item
                } else {
                    val merged = LinkedHashSet<String>()
                    item.tags.forEach { t ->
                        val nt = normalizeTagName(t)
                        if (nt.isNotEmpty()) merged.add(nt)
                    }
                    if (merged.none { it.equals(cleanTag, ignoreCase = true) }) {
                        merged.add(cleanTag)
                    }
                    val copy = copyJsonObject(item.rawJson)
                    val arr = JSONArray()
                    merged.take(12).forEach { arr.put(it) }
                    copy.put("tags", arr)
                    parseSingleWatchHistoryItem(copy, idx) ?: item
                }
            }
            persistHistoryFromSnapshot(context, nextHistory)
            val updated = snap.copy(watchHistory = nextHistory)
            cachedSnapshot = updated
            appendLog("INFO", "HIST", "批量为 ${keys.size} 条历史添加标签「$cleanTag」")
            return updated
        }
    }

    /** Exports watch history standalone JSON fully compatible with importBackupJson(). */
    fun exportWatchHistoryOnlyJson(context: Context): String {
        val snap = loadSnapshot(context)
        val arr = JSONArray()
        for (h in snap.watchHistory) arr.put(h.rawJson)
        return JSONObject().apply {
            put("schemaVersion", 2)
            put("app", "CloudStreamForge")
            put("format", "watch-history")
            put("exportedAt", formatIsoUtc(System.currentTimeMillis()))
            put("count", arr.length())
            put("items", arr)
        }.toString(2)
    }

    private fun loadPlaylistsLocked(context: Context): LinkedHashMap<String, NativeSavedPlaylist> {
        cachedPlaylists?.let { return it }
        val map = LinkedHashMap<String, NativeSavedPlaylist>()
        try {
            val raw = readText(File(dir(context), FILE_PLAYLISTS))
            if (!raw.isNullOrBlank()) {
                val root = JSONObject(raw)
                val keys = root.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val obj = root.optJSONObject(k) ?: continue
                    val pJson = obj.optString("playlistJson", "").trim()
                    if (pJson.isEmpty() || pJson.length > MAX_PLAYLIST_JSON_CHARS) continue
                    map[k] = NativeSavedPlaylist(
                        playlistJson = pJson,
                        episodeIndex = obj.optInt("episodeIndex", -1),
                        baseTitle = obj.optString("baseTitle", ""),
                        episodeCount = obj.optInt("episodeCount", 0).coerceAtLeast(0),
                        updatedAtMs = obj.optLong("updatedAtMs", 0L).coerceAtLeast(0L),
                        playLinesJson = obj.optString("playLinesJson", ""),
                        activeLineIndex = obj.optInt("activeLineIndex", 0).coerceAtLeast(0),
                    )
                }
            }
        } catch (_: Exception) {
        }
        cachedPlaylists = map
        return map
    }

    private fun persistPlaylistsLocked(context: Context, map: LinkedHashMap<String, NativeSavedPlaylist>) {
        // Trim oldest entries beyond LRU cap
        while (map.size > MAX_SAVED_PLAYLISTS) {
            val oldestKey = map.entries.minByOrNull { it.value.updatedAtMs }?.key ?: break
            map.remove(oldestKey)
        }
        try {
            val root = JSONObject()
            for ((k, v) in map) {
                val itemObj = JSONObject()
                    .put("playlistJson", v.playlistJson)
                    .put("episodeIndex", v.episodeIndex)
                    .put("baseTitle", v.baseTitle)
                    .put("episodeCount", v.episodeCount)
                    .put("updatedAtMs", v.updatedAtMs)
                if (v.playLinesJson.isNotBlank()) {
                    itemObj.put("playLinesJson", v.playLinesJson)
                }
                itemObj.put("activeLineIndex", v.activeLineIndex)
                root.put(k, itemObj)
            }
            writeText(File(dir(context), FILE_PLAYLISTS), root.toString())
        } catch (_: Exception) {
        }
    }

    fun saveHistoryPlaylist(
        context: Context,
        historyKey: String,
        playlistJson: String,
        episodeIndex: Int,
        baseTitle: String,
        playLinesJson: String = "",
        activeLineIndex: Int = 0,
    ) {
        val cleanKey = historyKey.trim()
        val cleanJson = playlistJson.trim()
        val cleanPlayLines = playLinesJson.trim().takeIf { it.length <= MAX_PLAYLIST_JSON_CHARS }.orEmpty()
        if (cleanKey.isEmpty() || (cleanJson.isEmpty() && cleanPlayLines.isEmpty()) || cleanJson.length > MAX_PLAYLIST_JSON_CHARS) return
        val count = try {
            if (cleanJson.isNotEmpty()) JSONArray(cleanJson).length() else 0
        } catch (_: Exception) {
            0
        }
        if (count <= 1 && cleanPlayLines.isEmpty()) return
        synchronized(ioLock) {
            val map = loadPlaylistsLocked(context)
            map[cleanKey] = NativeSavedPlaylist(
                playlistJson = cleanJson,
                episodeIndex = if (count > 0) episodeIndex.coerceIn(-1, count - 1) else episodeIndex,
                baseTitle = baseTitle.trim(),
                episodeCount = count,
                updatedAtMs = System.currentTimeMillis(),
                playLinesJson = cleanPlayLines,
                activeLineIndex = activeLineIndex.coerceAtLeast(0),
            )
            persistPlaylistsLocked(context, map)
        }
    }

    fun updateHistoryPlaylistIndex(context: Context, historyKey: String, episodeIndex: Int, activeLineIndex: Int = -1) {
        val cleanKey = historyKey.trim()
        if (cleanKey.isEmpty() || episodeIndex < 0) return
        synchronized(ioLock) {
            val map = loadPlaylistsLocked(context)
            val existing = map[cleanKey] ?: return
            val bounded = if (existing.episodeCount > 0) episodeIndex.coerceIn(0, existing.episodeCount - 1) else episodeIndex
            val nextLineIdx = if (activeLineIndex >= 0) activeLineIndex else existing.activeLineIndex
            if (existing.episodeIndex == bounded && existing.activeLineIndex == nextLineIdx) return
            map[cleanKey] = existing.copy(
                episodeIndex = bounded,
                activeLineIndex = nextLineIdx,
                updatedAtMs = System.currentTimeMillis(),
            )
            persistPlaylistsLocked(context, map)
        }
    }

    fun getHistoryPlaylist(context: Context, historyKey: String): NativeSavedPlaylist? {
        val cleanKey = historyKey.trim()
        if (cleanKey.isEmpty()) return null
        synchronized(ioLock) {
            return loadPlaylistsLocked(context)[cleanKey]
        }
    }

    fun getSavedPlaylistSummaryMap(context: Context): Map<String, Pair<Int, Int>> {
        synchronized(ioLock) {
            val map = loadPlaylistsLocked(context)
            if (map.isEmpty()) return emptyMap()
            val out = HashMap<String, Pair<Int, Int>>(map.size)
            for ((k, v) in map) {
                if (v.episodeCount > 1) {
                    out[k] = v.episodeIndex to v.episodeCount
                }
            }
            return out
        }
    }

    fun resolveNextEpisodeFromPlaylist(saved: NativeSavedPlaylist): Triple<Int, String, String>? {
        val nextIdx = saved.episodeIndex + 1
        if (saved.episodeIndex < 0 || nextIdx <= 0 || saved.playlistJson.isBlank()) return null
        return try {
            val arr = JSONArray(saved.playlistJson)
            if (nextIdx >= arr.length()) return null
            val obj = arr.optJSONObject(nextIdx) ?: return null
            val url = obj.optString("url", "").trim()
            if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                return null
            }
            val name = obj.optString("name", "").trim().ifBlank { "第${nextIdx + 1}集" }
            Triple(nextIdx, name, url)
        } catch (_: Exception) {
            null
        }
    }

    private fun removeHistoryPlaylist(context: Context, historyKey: String) {
        val cleanKey = historyKey.trim()
        if (cleanKey.isEmpty()) return
        synchronized(ioLock) {
            val map = loadPlaylistsLocked(context)
            if (map.remove(cleanKey) != null) {
                persistPlaylistsLocked(context, map)
            }
        }
    }

    fun toggleMemoryProxy(context: Context, host: String): NativeAppSnapshot {
        synchronized(ioLock) {
            val target = host.lowercase(Locale.US)
            val snap = loadSnapshot(context)
            var changed = false
            val nextList = snap.memoryRecords.map { rec ->
                if (rec.host.lowercase(Locale.US) != target) rec
                else {
                    changed = true
                    val nextProxy = !rec.useProxy
                    val objCopy = copyJsonObject(rec.rawJson)
                    objCopy.put("useProxy", nextProxy)
                    rec.copy(useProxy = nextProxy, rawJson = objCopy)
                }
            }
            if (!changed) return snap
            val arr = JSONArray()
            for (rec in nextList) {
                arr.put(rec.rawJson)
            }
            writeText(File(dir(context), FILE_MEMORY), arr.toString())
            val updated = snap.copy(memoryRecords = nextList)
            cachedSnapshot = updated
            return updated
        }
    }

    fun removeMemoryRecord(context: Context, host: String): NativeAppSnapshot {
        synchronized(ioLock) {
            val target = host.lowercase(Locale.US)
            val snap = loadSnapshot(context)
            val nextList = snap.memoryRecords.filterNot { it.host.lowercase(Locale.US) == target }
            if (nextList.size == snap.memoryRecords.size) return snap
            val arr = JSONArray()
            for (rec in nextList) {
                arr.put(rec.rawJson)
            }
            writeText(File(dir(context), FILE_MEMORY), arr.toString())
            val updated = snap.copy(memoryRecords = nextList)
            cachedSnapshot = updated
            return updated
        }
    }

    fun clearMemoryRecords(context: Context): NativeAppSnapshot {
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            writeText(File(dir(context), FILE_MEMORY), "[]")
            val updated = snap.copy(memoryRecords = emptyList())
            cachedSnapshot = updated
            return updated
        }
    }

    fun buildHeadersJson(item: NativeWatchHistoryItem): String {
        val best = resolveBestBrowserStreamHeaders(
            streamUrl = item.streamUrl,
            rawReferer = item.referer,
            rawOrigin = item.origin,
            pageUrl = item.pageUrl.ifBlank { item.detailUrl },
            userAgent = item.userAgent,
        )
        val obj = JSONObject()
        best["Referer"]?.takeIf { it.isNotBlank() }?.let { obj.put("Referer", it) }
        best["Origin"]?.takeIf { it.isNotBlank() }?.let { obj.put("Origin", it) }
        best["User-Agent"]?.takeIf { it.isNotBlank() }?.let { obj.put("User-Agent", it) }
        return if (obj.length() > 0) obj.toString() else ""
    }

    fun exportFullBackupJson(context: Context): String {
        val snap = loadSnapshot(context)
        val wsArr = JSONArray()
        var siteCount = 0
        for (ws in snap.workspaces) {
            if (ws.sites.isEmpty()) continue
            siteCount += ws.sites.size
            val sitesArr = JSONArray()
            for (s in ws.sites) sitesArr.put(sanitizeJsonCookiesForExport(s.rawJson))
            wsArr.put(
                JSONObject().apply {
                    put("label", ws.label)
                    put("category", ws.category)
                    put("githubRepoName", ws.githubRepoName)
                    put("config", ws.config)
                    put("sites", sitesArr)
                }
            )
        }
        val memArr = JSONArray()
        for (m in snap.memoryRecords) memArr.put(sanitizeJsonCookiesForExport(m.rawJson))

        val favs = getFavorites(context)
        val favArr = JSONArray()
        for (f in favs) {
            favArr.put(
                JSONObject().apply {
                    put("key", f.key)
                    put("title", f.title)
                    put("posterUrl", f.posterUrl)
                    put("siteName", f.siteName)
                    put("baseUrl", f.baseUrl)
                    put("vodId", f.vodId)
                    put("remarks", f.remarks)
                    put("typeName", f.typeName)
                    put("year", f.year)
                    put("streamUrl", f.streamUrl)
                    put("episodeLabel", f.episodeLabel)
                    put("isHls", f.isHls)
                    put("useProxy", f.useProxy)
                    put("playlistJson", f.playlistJson)
                    put("episodeCount", f.episodeCount)
                    put("addedAtMs", f.addedAtMs)
                }
            )
        }
        val pPrefs = getPlayerPrefs(context)
        val prefsObj = JSONObject().apply {
            put("subtitleEnabled", pPrefs.subtitleEnabled)
            put("subtitleMode", pPrefs.subtitleMode)
            put("subtitleFontSize", pPrefs.subtitleFontSize)
            put("karaokeEnabled", pPrefs.karaokeEnabled)
            put("localModel", pPrefs.localModel)
            put("asrLanguage", pPrefs.asrLanguage)
            put("vadMode", pPrefs.vadMode)
            put("syncOffsetMs", pPrefs.syncOffsetMs)
            put("playbackSpeed", pPrefs.playbackSpeed.toDouble())
            put("aspectMode", pPrefs.aspectMode)
            put("introSkipSec", pPrefs.introSkipSec)
            put("enginePref", pPrefs.enginePref)
            put("cloudProvider", pPrefs.cloudProvider)
            put("cloudEndpoint", pPrefs.cloudEndpoint)
            put("tinyAsrDecodeMode", pPrefs.tinyAsrDecodeMode)
            put("asrUseItn", pPrefs.asrUseItn)
            put("asrThreads", pPrefs.asrThreads)
            put("streamingChunkMs", pPrefs.streamingChunkMs)
            put("streamingOverlapMs", pPrefs.streamingOverlapMs)
            put("precision", pPrefs.precision)
            put("openAsrQuant", pPrefs.openAsrQuant)
            put("syncStrategy", pPrefs.syncStrategy)
        }

        val histArr = JSONArray()
        for (h in snap.watchHistory) histArr.put(h.rawJson)
        val tagColorsObj = JSONObject()
        for ((k, v) in snap.tagColorMap) tagColorsObj.put(k, v)
        val defExtPlayer = NativeExternalPlayerEngine.loadDefaultExternalPlayer(context)

        val iso = formatIsoUtc(System.currentTimeMillis())

        return JSONObject().apply {
            put("schemaVersion", 2)
            put("app", "CloudStreamForge")
            put("format", "full-backup")
            put("exportedAt", iso)
            snap.activeWorkspace?.githubRepoName?.takeIf { it.isNotBlank() }?.let {
                put("activeWorkspaceGithubRepoName", it)
            }
            put(
                "summary",
                JSONObject().apply {
                    put("repoCount", wsArr.length())
                    put("siteCount", siteCount)
                    put("memoryCount", memArr.length())
                    put("historyCount", histArr.length())
                    put("favoritesCount", favArr.length())
                }
            )
            put("workspaces", wsArr)
            put("memoryRecords", memArr)
            put("watchHistory", histArr)
            if (tagColorsObj.length() > 0) put("watchHistoryTagColors", tagColorsObj)
            put("watchHistoryLayout", getWatchHistoryLayout(context))
            put("searchPageSize", getSearchPageSize(context))
            put("floatingPipWidthDp", FloatingPipService.getSavedPreferredWidthDp(context))
            if (defExtPlayer != null) {
                put(
                    "defaultExternalPlayer",
                    JSONObject().apply {
                        put("packageName", defExtPlayer.packageName)
                        put("label", defExtPlayer.label)
                        put("isChooser", defExtPlayer.isChooser)
                    }
                )
            }
            put("nativeFavorites", favArr)
            put("nativePlayerPrefs", prefsObj)
            val metaProfilesObj = NativeVodMetaEngine.exportProfilesJsonObject(context)
            if (metaProfilesObj.length() > 0) {
                put("siteMetaProfiles", metaProfilesObj)
            }
        }.toString(2)
    }

    private val DANGEROUS_JSON_KEYS = setOf("__proto__", "constructor", "prototype")

    /** Recursively removes prototype-pollution keys (__proto__, constructor, prototype) from imported JSON. */
    fun stripDangerousJsonKeys(value: Any?): Any? {
        return when (value) {
            is JSONObject -> {
                val out = JSONObject()
                val keys = value.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k in DANGEROUS_JSON_KEYS) continue
                    out.put(k, stripDangerousJsonKeys(value.opt(k)))
                }
                out
            }
            is JSONArray -> {
                val out = JSONArray()
                for (i in 0 until value.length()) {
                    out.put(stripDangerousJsonKeys(value.opt(i)))
                }
                out
            }
            else -> value
        }
    }

    fun importBackupJson(context: Context, rawText: String): Result<String> {
        synchronized(ioLock) {
            return try {
                val trimmedRaw = rawText.trim()
                val root: JSONObject = if (trimmedRaw.startsWith("[")) {
                    val rawArr = stripDangerousJsonKeys(JSONArray(trimmedRaw)) as JSONArray
                    val firstObj = rawArr.optJSONObject(0)
                    JSONObject().apply {
                        when {
                            firstObj != null && (firstObj.has("sites") || firstObj.has("githubRepoName")) ->
                                put("workspaces", rawArr)
                            firstObj != null && (firstObj.has("streamUrl") || firstObj.has("currentTime") || firstObj.has("currentTimeSeconds")) ->
                                put("watchHistory", rawArr)
                            else ->
                                put("memoryRecords", rawArr)
                        }
                    }
                } else {
                    stripDangerousJsonKeys(JSONObject(trimmedRaw)) as JSONObject
                }
                val storeDir = dir(context)
                var importedRepos = 0
                var importedSites = 0
                var importedMemories = 0
                var importedHistory = 0
                var importedFavorites = 0
                var importedPrefs = false

                val wsInput = root.optJSONArray("workspaces")
                if (wsInput != null && wsInput.length() > 0) {
                    val outWs = JSONArray()
                    for (i in 0 until wsInput.length()) {
                        val item = wsInput.optJSONObject(i) ?: continue
                        val id = item.optString("id", "").ifBlank {
                            "ws-" + UUID.randomUUID().toString().take(8)
                        }
                        val sitesRaw = item.optJSONArray("sites") ?: JSONArray()
                        val normalizedSites = JSONArray()
                        for (j in 0 until sitesRaw.length()) {
                            val sObj = sitesRaw.optJSONObject(j) ?: continue
                            val sCopy = copyJsonObject(sObj)
                            ensureSiteUrlTriplet(sCopy, readSiteUrlFromJson(sCopy))
                            normalizedSites.put(sCopy)
                        }
                        importedRepos++
                        importedSites += normalizedSites.length()
                        outWs.put(
                            JSONObject().apply {
                                put("id", id)
                                put("label", item.optString("label", "自定义仓库"))
                                put("category", item.optString("category", "综合影视"))
                                put("githubRepoName", item.optString("githubRepoName", "cloudstream-custom-repo"))
                                put("config", item.optJSONObject("config") ?: JSONObject())
                                put("sites", normalizedSites)
                            }
                        )
                    }
                    writeText(File(storeDir, FILE_WORKSPACES), outWs.toString())
                    val wantedActiveRepo = root.optString("activeWorkspaceGithubRepoName", "").trim()
                    var matchedActiveId = ""
                    if (wantedActiveRepo.isNotEmpty()) {
                        for (i in 0 until outWs.length()) {
                            val obj = outWs.optJSONObject(i) ?: continue
                            if (obj.optString("githubRepoName", "").trim().equals(wantedActiveRepo, ignoreCase = true)) {
                                matchedActiveId = obj.optString("id", "")
                                break
                            }
                        }
                    }
                    val activeIdToSave = matchedActiveId.ifBlank { outWs.optJSONObject(0)?.optString("id", "") ?: "" }
                    if (activeIdToSave.isNotBlank()) {
                        context.applicationContext
                            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                            .edit()
                            .putString(KEY_ACTIVE_WS, activeIdToSave)
                            .apply()
                    }
                }

                val memInput = extractMemoryArrayFromJsonObject(root)
                if (memInput != null) {
                    val existingMemFile = File(storeDir, FILE_MEMORY)
                    val existingMemArr = try {
                        if (existingMemFile.exists()) extractMemoryArrayFromRaw(existingMemFile.readText(Charsets.UTF_8)) else null
                    } catch (_: Throwable) {
                        null
                    }
                    val mergedMem = mergeMemoryRecordsWithStreamLinkProfiles(existingMemArr, memInput)
                    writeText(existingMemFile, mergedMem.toString())
                    importedMemories = memInput.length()
                }

                val historyInput = root.optJSONArray("items") ?: root.optJSONArray("watchHistory")
                if (historyInput != null) {
                    writeText(File(storeDir, FILE_HISTORY), historyInput.toString())
                    importedHistory = historyInput.length()
                    if (root.optString("format", "").contains("watch-history")) {
                        cachedSnapshot = null
                        return Result.success("已导入 $importedHistory 条观看历史")
                    }
                }

                val favInput = root.optJSONArray("nativeFavorites")
                if (favInput != null && favInput.length() > 0) {
                    val incoming = ArrayList<NativeFavoriteItem>(minOf(favInput.length(), MAX_FAVORITES))
                    val seen = HashSet<String>(favInput.length())
                    for (i in 0 until favInput.length()) {
                        if (incoming.size >= MAX_FAVORITES) break
                        val obj = favInput.optJSONObject(i) ?: continue
                        val parsed = parseFavoriteItem(obj) ?: continue
                        if (seen.add(parsed.key)) incoming.add(parsed)
                    }
                    if (incoming.isNotEmpty()) {
                        val existing = getFavorites(context)
                        val merged = ArrayList<NativeFavoriteItem>(minOf(incoming.size + existing.size, MAX_FAVORITES))
                        merged.addAll(incoming)
                        for (old in existing) {
                            if (merged.size >= MAX_FAVORITES) break
                            if (seen.add(old.key)) merged.add(old)
                        }
                        persistFavoritesLocked(context, merged)
                        importedFavorites = incoming.size
                    }
                }

                val prefInput = root.optJSONObject("nativePlayerPrefs")
                if (prefInput != null) {
                    val curPrefs = getPlayerPrefs(context)
                    savePlayerPrefs(
                        context,
                        NativePlayerPrefs(
                            subtitleEnabled = prefInput.optBoolean("subtitleEnabled", curPrefs.subtitleEnabled),
                            subtitleMode = prefInput.optString("subtitleMode", curPrefs.subtitleMode),
                            subtitleFontSize = prefInput.optString("subtitleFontSize", curPrefs.subtitleFontSize),
                            karaokeEnabled = prefInput.optBoolean("karaokeEnabled", curPrefs.karaokeEnabled),
                            localModel = prefInput.optString("localModel", curPrefs.localModel),
                            asrLanguage = prefInput.optString("asrLanguage", curPrefs.asrLanguage),
                            vadMode = prefInput.optString("vadMode", curPrefs.vadMode),
                            syncOffsetMs = prefInput.optInt("syncOffsetMs", curPrefs.syncOffsetMs),
                            playbackSpeed = prefInput.optDouble("playbackSpeed", curPrefs.playbackSpeed.toDouble()).toFloat(),
                            aspectMode = prefInput.optString("aspectMode", curPrefs.aspectMode),
                            introSkipSec = prefInput.optInt("introSkipSec", curPrefs.introSkipSec),
                            enginePref = prefInput.optString("enginePref", curPrefs.enginePref),
                            cloudProvider = prefInput.optString("cloudProvider", curPrefs.cloudProvider),
                            cloudEndpoint = prefInput.optString("cloudEndpoint", curPrefs.cloudEndpoint),
                            tinyAsrDecodeMode = prefInput.optString("tinyAsrDecodeMode", curPrefs.tinyAsrDecodeMode),
                            asrUseItn = prefInput.optBoolean("asrUseItn", curPrefs.asrUseItn),
                            asrThreads = prefInput.optInt("asrThreads", curPrefs.asrThreads),
                            streamingChunkMs = prefInput.optInt("streamingChunkMs", curPrefs.streamingChunkMs),
                            streamingOverlapMs = prefInput.optInt("streamingOverlapMs", curPrefs.streamingOverlapMs),
                            precision = prefInput.optString("precision", curPrefs.precision),
                            openAsrQuant = prefInput.optString("openAsrQuant", curPrefs.openAsrQuant),
                            syncStrategy = prefInput.optString("syncStrategy", curPrefs.syncStrategy),
                        ),
                    )
                    importedPrefs = true
                }

                val tagColorsInput = root.optJSONObject("watchHistoryTagColors")
                if (tagColorsInput != null && tagColorsInput.length() > 0) {
                    val tagFile = File(storeDir, FILE_TAG_COLORS)
                    val mergedColors = JSONObject()
                    try {
                        if (tagFile.exists()) {
                            val oldObj = JSONObject(tagFile.readText(Charsets.UTF_8))
                            val ok = oldObj.keys()
                            while (ok.hasNext()) {
                                val k = ok.next()
                                mergedColors.put(k, oldObj.optInt(k, 0))
                            }
                        }
                    } catch (_: Throwable) {
                    }
                    val nk = tagColorsInput.keys()
                    while (nk.hasNext()) {
                        val rawKey = nk.next()
                        val k = normalizeTagName(rawKey).lowercase(Locale.US)
                        val idx = tagColorsInput.optInt(rawKey, -1)
                        if (k.isNotEmpty() && idx in TAG_PALETTE.indices) {
                            mergedColors.put(k, idx)
                        }
                    }
                    if (mergedColors.length() > 0) {
                        writeText(tagFile, mergedColors.toString())
                    }
                }

                val layoutInput = root.optString("watchHistoryLayout", "").trim()
                if (layoutInput == "grid" || layoutInput == "large") {
                    setWatchHistoryLayout(context, layoutInput)
                }

                if (root.has("searchPageSize")) {
                    val sz = root.optInt("searchPageSize", 0)
                    if (sz > 0) {
                        saveSearchPageSize(context, sz)
                        importedPrefs = true
                    }
                }

                if (root.has("floatingPipWidthDp")) {
                    val wDp = root.optInt("floatingPipWidthDp", 0)
                    if (wDp >= 164) {
                        FloatingPipService.savePreferredWidthDp(context, wDp)
                        importedPrefs = true
                    }
                }

                val extPlayerObj = root.optJSONObject("defaultExternalPlayer")
                if (extPlayerObj != null) {
                    val pkg = extPlayerObj.optString("packageName", "").trim()
                    val lbl = extPlayerObj.optString("label", "").trim()
                    if (pkg.isNotEmpty() && lbl.isNotEmpty()) {
                        NativeExternalPlayerEngine.saveDefaultExternalPlayer(
                            context,
                            NativeExternalPlayerApp(
                                packageName = pkg,
                                label = lbl,
                                installed = true,
                                isChooser = extPlayerObj.optBoolean("isChooser", false),
                            ),
                        )
                        importedPrefs = true
                    }
                }

                var importedMetaProfiles = 0
                val metaProfilesObj = root.optJSONObject("siteMetaProfiles")
                if (metaProfilesObj != null && metaProfilesObj.length() > 0) {
                    importedMetaProfiles += NativeVodMetaEngine.importProfilesJsonObject(context, metaProfilesObj)
                }

                cachedSnapshot = null
                if (importedRepos > 0) {
                    refreshProxyDirectHostsIfEnabled(context, loadSnapshot(context, forceReload = true).workspaces)
                }
                if (importedRepos == 0 && importedMemories == 0 && importedHistory == 0 && importedFavorites == 0 && !importedPrefs && importedMetaProfiles == 0) {
                    return Result.failure(IllegalArgumentException("未在文件中识别到有效的仓库、记忆库、收藏或观看历史数据"))
                }
                val parts = mutableListOf<String>()
                if (importedRepos > 0) parts.add("$importedRepos 个仓库（$importedSites 站）")
                if (importedMemories > 0) parts.add("$importedMemories 条记忆")
                if (importedHistory > 0) parts.add("$importedHistory 条历史")
                if (importedFavorites > 0) parts.add("$importedFavorites 部收藏")
                if (importedMetaProfiles > 0) parts.add("$importedMetaProfiles 站分类记忆")
                if (importedPrefs) parts.add("播放偏好")
                Result.success("已导入 " + parts.joinToString("、"))
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }
    }

    fun buildRepoJson(workspace: NativeWorkspaceItem): String {
        val cfg = workspace.config
        val pluginList = JSONArray()
        val rawBase = cfg.optString(
            "baseRawUrl",
            "https://raw.githubusercontent.com/your-username/${workspace.githubRepoName}/builds"
        )
        pluginList.put("$rawBase/plugins.json")
        return JSONObject().apply {
            put("name", cfg.optString("name", workspace.label))
            put("description", cfg.optString("description", "通过云流源工坊自动提取并生成的自定义视频站点仓库"))
            put("manifestVersion", cfg.optInt("manifestVersion", 1))
            put("pluginLists", pluginList)
        }.toString(2)
    }

    fun buildPluginsJson(workspace: NativeWorkspaceItem): String {
        val cfg = workspace.config
        val rawBase = cfg.optString(
            "baseRawUrl",
            "https://raw.githubusercontent.com/your-username/${workspace.githubRepoName}/builds"
        ).trimEnd('/')
        val author = cfg.optString("author", "CloudStreamForge")
        val arr = JSONArray()
        for (site in workspace.sites) {
            if (!site.enabled) continue
            val safeName = site.name.replace(PLUGIN_NAME_REGEX, "")
            val internalName = site.rawJson.optString("internalName", safeName.ifBlank { site.id })
            arr.put(
                JSONObject().apply {
                    put("name", site.name)
                    put("internalName", internalName)
                    put("url", "$rawBase/$internalName.cs3")
                    put("version", site.rawJson.optInt("version", 1))
                    put("status", 1)
                    put("language", site.rawJson.optString("language", "zh"))
                    put("authors", JSONArray().put(author))
                }
            )
        }
        return arr.toString(2)
    }

    fun buildSourcesJson(workspace: NativeWorkspaceItem): String {
        val arr = JSONArray()
        for (site in workspace.sites) {
            arr.put(site.rawJson)
        }
        return arr.toString(2)
    }

    private fun toSafeKotlinClassName(rawName: String, fallbackId: String): String {
        val parts = rawName.replace(Regex("[^A-Za-z0-9]+"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        val camel = parts.joinToString("") { p ->
            p.replaceFirstChar { c -> c.uppercase(Locale.US) }
        }
        val base = camel.ifBlank {
            "Site" + fallbackId.replace(Regex("[^A-Za-z0-9]"), "").take(8).ifBlank { "Custom" }
        }
        return if (base.first().isDigit()) "S$base" else base
    }

    private fun escapeKtStr(s: String): String {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("\n", " ")
    }

    /** Generates a clean CloudStream 3 Kotlin MainAPI Provider source file for a site. */
    fun buildCloudStreamKotlinProvider(workspace: NativeWorkspaceItem, site: NativeSiteItem): String {
        val className = toSafeKotlinClassName(
            site.rawJson.optString("internalName", site.name),
            site.id,
        ) + "Provider"
        val cleanName = escapeKtStr(site.name)
        val cleanUrl = escapeKtStr(site.baseUrl.trimEnd('/'))
        val lang = escapeKtStr(site.rawJson.optString("language", "zh").ifBlank { "zh" })
        val pluginStatus = site.rawJson.optInt("status", 1).coerceIn(0, 3)
        val pkgSuffix = workspace.githubRepoName
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "")
            .ifBlank { "custom" }
        val rulesObj = site.rawJson.optJSONObject("rules")
        val listSel = escapeKtStr(rulesObj?.optString("listSelector", ".module-item, .stui-vodlist__box, .vod-item")?.ifBlank { ".module-item, .vod-item" } ?: ".module-item, .vod-item")
        val searchTpl = escapeKtStr(rulesObj?.optString("searchUrlTemplate", "") ?: "")
        val cmsUrl = escapeKtStr(site.cmsApiUrl.trim())
        val homeEntryUrl = escapeKtStr(resolveSiteHomeUrl(site).trimEnd('/'))
        val lockedFlag = if (site.searchTemplateLocked) "true" else "false"

        return if (cmsUrl.isNotEmpty()) {
            """
package com.cloudstream.forge.$pkgSuffix

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import org.json.JSONObject

class $className : MainAPI() {
    override var mainUrl = "$cleanUrl"
    override var name = "$cleanName"
    override val hasMainPage = true
    override var lang = "$lang"
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime)
    // CloudStream status: $pluginStatus (0=Down, 1=Ok, 2=Slow, 3=Beta)
    // homePageUrl: $homeEntryUrl | searchTemplateLocked: $lockedFlag

    private val cmsApi = "$cmsUrl"

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val sep = if (cmsApi.contains("?")) "&" else "?"
        val raw = app.get("${'$'}cmsApi${'$'}{sep}ac=videolist&pg=${'$'}page").text
        val list = JSONObject(raw).optJSONArray("list")
        val items = mutableListOf<SearchResponse>()
        if (list != null) {
            for (i in 0 until list.length()) {
                val obj = list.optJSONObject(i) ?: continue
                val id = obj.optString("vod_id", "")
                val title = obj.optString("vod_name", "").trim()
                if (id.isEmpty() || title.isEmpty()) continue
                items.add(newMovieSearchResponse(title, "${'$'}cmsApi${'$'}{sep}ac=detail&ids=${'$'}id", TvType.TvSeries) {
                    posterUrl = obj.optString("vod_pic", "")
                })
            }
        }
        return newHomePageResponse(HomePageList("最新更新", items), hasNext = items.size >= 12)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val sep = if (cmsApi.contains("?")) "&" else "?"
        val raw = app.get("${'$'}cmsApi${'$'}{sep}ac=detail&wd=${'$'}{java.net.URLEncoder.encode(query, "UTF-8")}").text
        val list = JSONObject(raw).optJSONArray("list") ?: return emptyList()
        val out = mutableListOf<SearchResponse>()
        for (i in 0 until list.length()) {
            val obj = list.optJSONObject(i) ?: continue
            val id = obj.optString("vod_id", "")
            val title = obj.optString("vod_name", "").trim()
            if (id.isEmpty() || title.isEmpty()) continue
            out.add(newMovieSearchResponse(title, "${'$'}cmsApi${'$'}{sep}ac=detail&ids=${'$'}id", TvType.TvSeries) {
                posterUrl = obj.optString("vod_pic", "")
            })
        }
        return out
    }

    override suspend fun load(url: String): LoadResponse? {
        val raw = app.get(url).text
        val obj = JSONObject(raw).optJSONArray("list")?.optJSONObject(0) ?: return null
        val title = obj.optString("vod_name", "未命名")
        val playUrl = obj.optString("vod_play_url", "")
        val episodes = playUrl.split("$$$").firstOrNull().orEmpty().split("#").mapIndexedNotNull { idx, seg ->
            val parts = seg.split("$")
            val epUrl = parts.getOrNull(1)?.trim() ?: parts.firstOrNull()?.trim() ?: return@mapIndexedNotNull null
            if (!epUrl.startsWith("http")) return@mapIndexedNotNull null
            newEpisode(epUrl) {
                this.name = parts.firstOrNull()?.takeIf { parts.size > 1 } ?: "第${'$'}{idx + 1}集"
                this.episode = idx + 1
            }
        }
        return newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
            posterUrl = obj.optString("vod_pic", "")
            plot = obj.optString("vod_content", "").replace(Regex("<[^>]+>"), "").trim()
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val isHls = data.contains(".m3u8", ignoreCase = true)
        callback.invoke(
            ExtractorLink(
                source = name,
                name = name,
                url = data,
                referer = mainUrl,
                quality = Qualities.Unknown.value,
                isM3u8 = isHls,
            )
        )
        return true
    }
}
            """.trimIndent()
        } else {
            val resolvedSearch = searchTpl.ifBlank { "$cleanUrl/index.php/vod/search.html?wd={query}" }
            """
package com.cloudstream.forge.$pkgSuffix

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*

class $className : MainAPI() {
    override var mainUrl = "$cleanUrl"
    override var name = "$cleanName"
    override val hasMainPage = true
    override var lang = "$lang"
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime)
    // CloudStream status: $pluginStatus (0=Down, 1=Ok, 2=Slow, 3=Beta)
    // homePageUrl: $homeEntryUrl | searchTemplateLocked: $lockedFlag

    private val homePageUrl = "$homeEntryUrl"
    private val listSelector = "$listSel"
    private val searchTemplate = "$resolvedSearch"

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = app.get(homePageUrl.ifBlank { mainUrl }).document
        val items = doc.select(listSelector).mapNotNull { el ->
            val a = el.selectFirst("a[href]") ?: return@mapNotNull null
            val href = fixUrlNull(a.attr("href")) ?: return@mapNotNull null
            val title = a.attr("title").ifBlank { el.text().trim() }.take(80)
            if (title.isBlank()) return@mapNotNull null
            val img = el.selectFirst("img")?.let { it.attr("data-original").ifBlank { it.attr("src") } }
            newMovieSearchResponse(title, href, TvType.TvSeries) {
                posterUrl = fixUrlNull(img)
            }
        }
        return newHomePageResponse(HomePageList("首页推荐", items), hasNext = false)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val url = searchTemplate.replace("{query}", java.net.URLEncoder.encode(query, "UTF-8"))
        val doc = app.get(url).document
        return doc.select(listSelector).mapNotNull { el ->
            val a = el.selectFirst("a[href]") ?: return@mapNotNull null
            val href = fixUrlNull(a.attr("href")) ?: return@mapNotNull null
            val title = a.attr("title").ifBlank { el.text().trim() }.take(80)
            if (title.isBlank()) return@mapNotNull null
            newMovieSearchResponse(title, href, TvType.TvSeries)
        }
    }

    override suspend fun load(url: String): LoadResponse? {
        val doc = app.get(url).document
        val title = doc.selectFirst("h1, title")?.text()?.trim().orEmpty().ifBlank { name }
        val streamMatch = Regex("https?://[^\"'\\s<>]+\\.(?:m3u8|mp4)(?:\\?[^\"'\\s<>]*)?", RegexOption.IGNORE_CASE)
            .find(doc.html())?.value ?: url
        return newMovieLoadResponse(title, url, TvType.Movie, streamMatch)
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        if (data.contains(".m3u8", ignoreCase = true) || data.contains(".mp4", ignoreCase = true)) {
            callback.invoke(
                ExtractorLink(
                    source = name,
                    name = name,
                    url = data,
                    referer = mainUrl,
                    quality = Qualities.Unknown.value,
                    isM3u8 = data.contains(".m3u8", ignoreCase = true),
                )
            )
            return true
        }
        loadExtractor(data, mainUrl, subtitleCallback, callback)
        return true
    }
}
            """.trimIndent()
        }
    }

    /** Bundles repo.json, plugins.json, sources.json, README.md, and generated Kotlin providers into a .zip archive. */
    fun exportWorkspaceZipBytes(workspace: NativeWorkspaceItem): ByteArray {
        val baos = ByteArrayOutputStream(32 * 1024)
        ZipOutputStream(baos).use { zos ->
            fun addUtf8Entry(path: String, text: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            addUtf8Entry("repo.json", buildRepoJson(workspace))
            addUtf8Entry("plugins.json", buildPluginsJson(workspace))
            addUtf8Entry("sources.json", buildSourcesJson(workspace))
            val readme = buildString {
                append("# ").append(workspace.label).append("\n\n")
                append("- 仓库标识：").append(workspace.githubRepoName).append('\n')
                append("- 分类：").append(workspace.category).append('\n')
                append("- 站点数：").append(workspace.sites.size)
                append("（启用 ").append(workspace.enabledSiteCount).append("）\n")
                append("- 导出时间：").append(formatIsoUtc(System.currentTimeMillis())).append("\n\n")
                append("## 包含文件\n")
                append("- `repo.json` / `plugins.json` / `sources.json`\n")
                append("- `providers/*.kt`（纯原生生成的 CloudStream 3 Provider 源码）\n")
            }
            addUtf8Entry("README.md", readme)
            val usedNames = HashSet<String>()
            for (site in workspace.sites) {
                if (!site.enabled) continue
                var base = toSafeKotlinClassName(site.rawJson.optString("internalName", site.name), site.id) + "Provider"
                var suffix = 2
                while (!usedNames.add(base)) {
                    base = toSafeKotlinClassName(site.name, site.id) + "Provider$suffix"
                    suffix++
                }
                addUtf8Entry("providers/$base.kt", buildCloudStreamKotlinProvider(workspace, site))
            }
        }
        return baos.toByteArray()
    }

    /**
     * Full Gradle + CloudStream .cs3 multi-module repository ZIP (matching Web exporter.ts),
     * containing Gradle settings/build scripts, gradle.properties, .github/workflows/build.yml,
     * repo.json, plugins.json, sources.json, and each enabled site's Kotlin Provider + Plugin entry.
     */
    fun exportFullGradleRepoZipBytes(
        workspace: NativeWorkspaceItem,
        authorOverride: String = "",
    ): ByteArray {
        val baos = ByteArrayOutputStream(64 * 1024)
        ZipOutputStream(baos).use { zos ->
            fun addUtf8Entry(path: String, text: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            val author = authorOverride.trim().ifBlank {
                workspace.config.optString("author", "CloudStreamForge").ifBlank { "CloudStreamForge" }
            }
            val enabledSites = workspace.sites.filter { it.enabled }
            val usedNames = HashSet<String>()
            val folders = ArrayList<String>(enabledSites.size)
            enabledSites.forEach { site ->
                var base = toSafeKotlinClassName(site.rawJson.optString("internalName", site.name), site.id)
                var suffix = 2
                while (!usedNames.add(base)) {
                    base = toSafeKotlinClassName(site.name, site.id) + suffix
                    suffix++
                }
                folders.add(base)
                val pkgSlug = base.lowercase(Locale.US)
                val ktProvider = buildCloudStreamKotlinProvider(workspace, site)
                    .replace(Regex("^package\\s+[^\\n]+", RegexOption.MULTILINE), "package com.cloudstream.custom.$pkgSlug")
                    .replace(Regex("\\bclass\\s+[A-Za-z0-9_]+Provider\\b"), "class ${base}Provider")
                val ktPlugin = NativeWorkflowTemplates.generateKotlinPluginEntry(pkgSlug, base)
                val buildKts = NativeWorkflowTemplates.generateProviderBuildGradle(site, author)
                addUtf8Entry("$base/build.gradle.kts", buildKts)
                addUtf8Entry("$base/src/main/AndroidManifest.xml", NativeWorkflowTemplates.generateProviderManifest())
                addUtf8Entry("$base/src/main/kotlin/com/cloudstream/custom/$pkgSlug/${base}.kt", ktProvider)
                addUtf8Entry("$base/src/main/kotlin/com/cloudstream/custom/$pkgSlug/${base}Plugin.kt", ktPlugin)
            }
            addUtf8Entry("settings.gradle.kts", NativeWorkflowTemplates.generateRootSettingsGradle(folders))
            addUtf8Entry("build.gradle.kts", NativeWorkflowTemplates.generateRootBuildGradle())
            addUtf8Entry("gradle.properties", NativeWorkflowTemplates.generateGradleProperties())
            addUtf8Entry(".github/workflows/build.yml", NativeWorkflowTemplates.generateCs3BuildWorkflowYaml())
            addUtf8Entry("repo.json", buildRepoJson(workspace))
            addUtf8Entry("plugins.json", buildPluginsJson(workspace))
            addUtf8Entry("sources.json", buildSourcesJson(workspace))
        }
        return baos.toByteArray()
    }

    /**
     * Resolves the CloudStream raw subscription URL (repo.json) for a workspace using
     * configured GitHub sync repo/branch or workspace config baseRawUrl.
     */
    fun buildPublishedRepoRawUrl(context: Context, workspace: NativeWorkspaceItem): String {
        val cfg = getGitHubSyncConfig(context)
        val slug = normalizeRepoSlug(cfg.repoSlug)
        val branch = cfg.branch.trim().ifBlank { "main" }
        if (slug.isNotEmpty() && BRANCH_NAME_REGEX.matches(branch)) {
            val wsSlug = workspace.githubRepoName
                .lowercase(Locale.US)
                .replace(WORKSPACE_SLUG_REGEX, "-")
                .trim('-')
                .ifBlank { "default" }
            return "https://raw.githubusercontent.com/$slug/$branch/workspaces/$wsSlug/repo.json"
        }
        val baseRaw = workspace.config.optString("baseRawUrl", "").trim().trimEnd('/')
        if (baseRaw.startsWith("http", ignoreCase = true) && !baseRaw.contains("your-username")) {
            return "$baseRaw/repo.json"
        }
        val directSlug = normalizeRepoSlug(workspace.githubRepoName)
        if (directSlug.isNotEmpty()) {
            return "https://raw.githubusercontent.com/$directSlug/main/repo.json"
        }
        return ""
    }

    /**
     * Pure-native GitHub latest Release check routed through ProxyRouter.
     * Never throws; always returns a structured NativeReleaseCheckResult.
     */
    fun isTrustedGitHubDownloadUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        return try {
            val u = URL(trimmed)
            if (!u.protocol.equals("https", ignoreCase = true)) return false
            val host = u.host.lowercase(Locale.US)
            host == "github.com" ||
                host.endsWith(".github.com") ||
                host.endsWith(".githubusercontent.com")
        } catch (_: Throwable) {
            false
        }
    }

    fun parseReleaseBuildCode(body: String): Int {
        if (body.isBlank()) return 0
        val m = Regex("build\\s*`?(\\d{2,})`?", RegexOption.IGNORE_CASE).find(body) ?: return 0
        return m.groupValues[1].toIntOrNull() ?: 0
    }

    fun extractReleaseSha256(body: String, assetName: String): String {
        if (body.isBlank()) return ""
        val escaped = Regex.escape(assetName.ifBlank { ".apk" })
        val m = Regex("$escaped[\\s\\S]{0,140}?SHA-256[:：]\\s*`?([a-f0-9]{64})`?", RegexOption.IGNORE_CASE).find(body)
            ?: Regex("SHA-256[:：]\\s*`?([a-f0-9]{64})`?", RegexOption.IGNORE_CASE).find(body)
        return m?.groupValues?.getOrNull(1)?.lowercase(Locale.US).orEmpty()
    }

    fun extractReleaseCertSha256(body: String): String {
        if (body.isBlank()) return ""
        val m = Regex("证书\\s*SHA-256[:：]\\s*`?([a-f0-9]{64})`?", RegexOption.IGNORE_CASE).find(body)
        return m?.groupValues?.getOrNull(1)?.lowercase(Locale.US).orEmpty()
    }

    fun getInstalledVersionCode(context: Context): Int {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                info.versionCode
            }
        } catch (_: Throwable) {
            0
        }
    }

    fun checkLatestGitHubRelease(
        rawRepo: String,
        currentVersion: String,
        useProxy: Boolean,
        currentVersionCode: Int = 0,
    ): NativeReleaseCheckResult {
        val slug = rawRepo.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .trim('/')
            .removeSuffix(".git")
        if (!REPO_SLUG_REGEX.matches(slug)) {
            return NativeReleaseCheckResult(
                ok = false,
                currentVersion = currentVersion,
                message = "请输入有效的 GitHub 仓库（格式 owner/repo）",
            )
        }
        var conn: HttpURLConnection? = null
        return try {
            val apiUrl = "https://api.github.com/repos/$slug/releases/latest"
            conn = ProxyRouter.openConnection(URL(apiUrl), useProxy)
            conn.requestMethod = "GET"
            conn.connectTimeout = 8000
            conn.readTimeout = 9000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "CloudStreamSourceForge-Native")

            val code = conn.responseCode
            if (code == 404) {
                return NativeReleaseCheckResult(
                    ok = false,
                    currentVersion = currentVersion,
                    message = "未找到该仓库的 Release 发布（HTTP 404）",
                )
            }
            if (code !in 200..299) {
                return NativeReleaseCheckResult(
                    ok = false,
                    currentVersion = currentVersion,
                    message = "检查更新失败（HTTP $code）",
                )
            }
            val bodyStr = conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val maxChars = 256 * 1024
                val buf = CharArray(8192)
                val sb = StringBuilder(4096)
                var total = 0
                while (total < maxChars) {
                    val n = reader.read(buf, 0, minOf(buf.size, maxChars - total))
                    if (n == -1) break
                    sb.append(buf, 0, n)
                    total += n
                }
                sb.toString()
            }
            val json = JSONObject(bodyStr)
            val tag = json.optString("tag_name", "").trim()
            val name = json.optString("name", tag).ifBlank { tag }
            val fullBody = json.optString("body", "").trim()
            val notes = fullBody.take(1200)
            val htmlUrl = json.optString("html_url", "https://github.com/$slug/releases").trim()
            val publishedAt = json.optString("published_at", "").trim()
            var apkUrl = ""
            var apkName = ""
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val dl = a.optString("browser_download_url", "")
                    if (dl.endsWith(".apk", ignoreCase = true) && isTrustedGitHubDownloadUrl(dl)) {
                        apkUrl = dl
                        apkName = a.optString("name", "")
                        break
                    }
                }
            }
            val buildCode = parseReleaseBuildCode(fullBody)
            val expectedSha = if (apkName.isNotBlank()) extractReleaseSha256(fullBody, apkName) else ""
            val certSha = extractReleaseCertSha256(fullBody)
            val hasUpdate = if (currentVersionCode > 0 && buildCode > 0) {
                buildCode > currentVersionCode
            } else {
                compareVersionTags(tag, currentVersion) > 0
            }
            NativeReleaseCheckResult(
                ok = true,
                hasUpdate = hasUpdate,
                latestTag = tag,
                currentVersion = currentVersion,
                releaseName = name,
                body = notes,
                apkUrl = apkUrl,
                htmlUrl = htmlUrl,
                message = if (hasUpdate) {
                    if (buildCode > 0) "发现新版本 $tag (build $buildCode)" else "发现新版本 $tag"
                } else {
                    "当前已是最新版本 ($tag)"
                },
                buildCode = buildCode,
                expectedSha256 = expectedSha,
                certSha256 = certSha,
                publishedAt = publishedAt,
            )
        } catch (t: Throwable) {
            NativeReleaseCheckResult(
                ok = false,
                currentVersion = currentVersion,
                message = "网络请求失败：${t.message ?: t.javaClass.simpleName}",
            )
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
                // ignore
            }
        }
    }

    data class NativeApkCacheSummary(
        val fileCount: Int = 0,
        val totalBytes: Long = 0L,
        val latestApkName: String = "",
        val latestApkBytes: Long = 0L,
    )

    private const val KEY_APK_RETENTION_POLICY = "apk_retention_policy_v1"
    private const val KEY_APK_LAST_SEEN_VERCODE = "apk_last_seen_vercode_v1"
    private const val KEY_APK_INSTALL_LAUNCHED_VERCODE = "apk_install_launched_vercode_v1"
    private const val KEY_APK_INSTALL_LAUNCHED_TAG = "apk_install_launched_tag_v1"

    fun getApkRetentionPolicy(context: Context): String {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .getString(KEY_APK_RETENTION_POLICY, "after_install")
            ?.trim()
            ?: "after_install"
        return when (raw) {
            "after_install", "1d", "3d", "7d", "30d" -> raw
            else -> "after_install"
        }
    }

    fun setApkRetentionPolicy(context: Context, policy: String) {
        val safe = when (policy.trim()) {
            "after_install", "1d", "3d", "7d", "30d" -> policy.trim()
            else -> "after_install"
        }
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_APK_RETENTION_POLICY, safe)
            .apply()
    }

    fun formatApkRetentionLabel(policy: String): String = when (policy) {
        "after_install" -> "安装完即删"
        "1d" -> "1 天"
        "3d" -> "3 天"
        "7d" -> "7 天"
        "30d" -> "1 个月"
        else -> "安装完即删"
    }

    private fun apkRetentionMaxAgeMs(policy: String): Long = when (policy) {
        "1d" -> 24L * 60L * 60L * 1000L
        "3d" -> 3L * 24L * 60L * 60L * 1000L
        "7d" -> 7L * 24L * 60L * 60L * 1000L
        "30d" -> 30L * 24L * 60L * 60L * 1000L
        else -> 0L
    }

    private fun getApkUpdateCacheDirs(context: Context): List<File> {
        val appCtx = context.applicationContext
        val dirs = ArrayList<File>(2)
        dirs.add(File(appCtx.cacheDir, "updates"))
        appCtx.externalCacheDir?.let { dirs.add(File(it, "updates")) }
        return dirs
    }

    private fun isApkOrTempName(name: String): Boolean {
        val low = name.lowercase(Locale.ROOT)
        return low.endsWith(".apk")
            || low.endsWith(".tmp")
            || low.endsWith(".part")
            || low.endsWith(".apk.bak")
            || low.endsWith(".odex")
            || low.endsWith(".vdex")
            || low.endsWith(".oat")
    }

    private fun measureDirRecursive(dir: File): Pair<Int, Long> {
        var count = 0
        var bytes = 0L
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                val (c, b) = measureDirRecursive(child)
                count += c
                bytes += b
            } else if (child.isFile) {
                count++
                bytes += child.length().coerceAtLeast(0L)
            }
        }
        return count to bytes
    }

    private fun deleteRecursivelyWithStats(target: File): Pair<Int, Long> {
        var count = 0
        var bytes = 0L
        if (target.isDirectory) {
            target.listFiles()?.forEach { child ->
                val (c, b) = deleteRecursivelyWithStats(child)
                count += c
                bytes += b
            }
            target.delete()
        } else if (target.isFile) {
            val len = target.length().coerceAtLeast(0L)
            if (target.delete()) {
                count = 1
                bytes = len
            }
        }
        return count to bytes
    }

    private fun extractApkArchiveVersionCode(context: Context, apkFile: File): Long {
        return try {
            val info = context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0) ?: return -1L
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        } catch (_: Throwable) {
            -1L
        }
    }

    private fun hasValidApkZipHeader(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 512L * 1024L) return false
        return try {
            FileInputStream(file).use { fis ->
                val header = ByteArray(4)
                fis.read(header) == 4 &&
                    header[0] == 0x50.toByte() &&
                    header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() &&
                    header[3] == 0x04.toByte()
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun computeFileSha256Hex(file: File): String {
        return try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = fis.read(buf)
                    if (n == -1) break
                    digest.update(buf, 0, n)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            ""
        }
    }

    /** Computes current disk usage of downloaded APKs, temp fragments, and extracted update caches. */
    fun getApkCacheSummary(context: Context): NativeApkCacheSummary {
        var totalFiles = 0
        var totalBytes = 0L
        var latestApk: File? = null
        try {
            val appCtx = context.applicationContext
            for (dir in getApkUpdateCacheDirs(appCtx)) {
                if (!dir.exists() || !dir.isDirectory) continue
                dir.listFiles()?.forEach { child ->
                    if (child.isDirectory) {
                        val (c, b) = measureDirRecursive(child)
                        totalFiles += c
                        totalBytes += b
                    } else if (child.isFile) {
                        totalFiles++
                        totalBytes += child.length().coerceAtLeast(0L)
                        if (child.name.endsWith(".apk", ignoreCase = true)) {
                            if (latestApk == null || child.lastModified() > (latestApk?.lastModified() ?: 0L)) {
                                latestApk = child
                            }
                        }
                    }
                }
            }
            val roots = listOfNotNull(appCtx.cacheDir, appCtx.externalCacheDir)
            for (root in roots) {
                root.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.startsWith("cloudstream-forge-", ignoreCase = true) && isApkOrTempName(f.name)) {
                        totalFiles++
                        totalBytes += f.length().coerceAtLeast(0L)
                        if (f.name.endsWith(".apk", ignoreCase = true)) {
                            if (latestApk == null || f.lastModified() > (latestApk?.lastModified() ?: 0L)) {
                                latestApk = f
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return NativeApkCacheSummary(
            fileCount = totalFiles,
            totalBytes = totalBytes,
            latestApkName = latestApk?.name.orEmpty(),
            latestApkBytes = latestApk?.length()?.coerceAtLeast(0L) ?: 0L,
        )
    }

    /** Removes all downloaded APK installers, temp downloads, and extracted subdirectories under update caches. */
    fun deleteAllApkCache(context: Context, keepFileName: String = ""): Pair<Int, Long> {
        var removed = 0
        var freed = 0L
        try {
            val appCtx = context.applicationContext
            for (dir in getApkUpdateCacheDirs(appCtx)) {
                if (!dir.exists() || !dir.isDirectory) continue
                dir.listFiles()?.forEach { child ->
                    if (keepFileName.isNotEmpty() && child.isFile && child.name == keepFileName) {
                        return@forEach
                    }
                    val (c, b) = deleteRecursivelyWithStats(child)
                    removed += c
                    freed += b
                }
            }
            val roots = listOfNotNull(appCtx.cacheDir, appCtx.externalCacheDir)
            for (root in roots) {
                root.listFiles()?.forEach { f ->
                    if (f.isFile && f.name != keepFileName &&
                        f.name.startsWith("cloudstream-forge-", ignoreCase = true) &&
                        isApkOrTempName(f.name)
                    ) {
                        val len = f.length().coerceAtLeast(0L)
                        if (f.delete()) {
                            removed++
                            freed += len
                        }
                    }
                }
            }
            if (keepFileName.isEmpty()) {
                appCtx.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                    .edit()
                    .remove(KEY_APK_INSTALL_LAUNCHED_VERCODE)
                    .remove(KEY_APK_INSTALL_LAUNCHED_TAG)
                    .apply()
            }
        } catch (_: Throwable) {
        }
        return removed to freed
    }

    /** Cleans cached APK installers in cacheDir/updates (aligned with FileProvider cache-path). */
    fun cleanupOldApkCache(context: Context, keepFileName: String = ""): Int {
        return deleteAllApkCache(context, keepFileName = keepFileName).first
    }

    /** Remembers that the user launched the system installer so next cold start cleans up installer artifacts. */
    fun recordApkInstallerLaunched(context: Context, versionTag: String = "") {
        try {
            val currentVer = getInstalledVersionCode(context).toLong()
            context.applicationContext
                .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_APK_INSTALL_LAUNCHED_VERCODE, currentVer)
                .putString(KEY_APK_INSTALL_LAUNCHED_TAG, versionTag.trim())
                .apply()
        } catch (_: Throwable) {
        }
    }

    /**
     * Runs on app cold start:
     * - Always clears leftover .tmp/.part/extracted update caches older than 30 min.
     * - Default policy ("after_install"): once upgraded OR after launching installer and reopening,
     *   deletes installed/older APKs immediately while preserving a single valid newer pending APK.
     * - Time-based policies (1d / 3d / 7d / 30d): removes any cached APK/cache file past expiration.
     */
    fun runStartupApkCleanup(context: Context): Pair<Int, Long> {
        var removed = 0
        var freed = 0L
        try {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            val policy = getApkRetentionPolicy(appCtx)
            val installedVer = getInstalledVersionCode(appCtx).toLong()
            val lastSeenVer = prefs.getLong(KEY_APK_LAST_SEEN_VERCODE, -1L)
            val launchedVer = prefs.getLong(KEY_APK_INSTALL_LAUNCHED_VERCODE, -1L)
            val upgraded = (lastSeenVer > 0L && installedVer > lastSeenVer)
                || (launchedVer > 0L && installedVer > launchedVer)
            val now = System.currentTimeMillis()

            val editor = prefs.edit().putLong(KEY_APK_LAST_SEEN_VERCODE, installedVer)
            if (upgraded) {
                editor.remove(KEY_APK_INSTALL_LAUNCHED_VERCODE).remove(KEY_APK_INSTALL_LAUNCHED_TAG)
            }
            editor.apply()

            if (policy == "after_install" && upgraded) {
                val res = deleteAllApkCache(appCtx)
                if (res.second > 0L) {
                    appendLog("INFO", "UPD", "升级后已自动清理安装包缓存：${res.first} 个文件（释放 ${formatBytes(res.second)}）")
                }
                return res
            }

            val maxAgeMs = apkRetentionMaxAgeMs(policy)
            for (dir in getApkUpdateCacheDirs(appCtx)) {
                if (!dir.exists() || !dir.isDirectory) continue
                dir.listFiles()?.forEach { child ->
                    val ageMs = (now - child.lastModified()).coerceAtLeast(0L)
                    val isApk = child.isFile && child.name.endsWith(".apk", ignoreCase = true)
                    val shouldDelete = when {
                        // Always purge extracted subdirectories and abandoned partial downloads
                        child.isDirectory -> true
                        !isApk -> ageMs >= 30L * 60L * 1000L
                        policy == "after_install" -> {
                            val apkVer = extractApkArchiveVersionCode(appCtx, child)
                            val isAlreadyInstalledOrOld = apkVer <= 0L || (installedVer > 0L && apkVer <= installedVer)
                            val staleAfterLaunch = launchedVer > 0L && installedVer >= launchedVer && isAlreadyInstalledOrOld
                            isAlreadyInstalledOrOld || staleAfterLaunch || !hasValidApkZipHeader(child)
                        }
                        maxAgeMs > 0L -> ageMs >= maxAgeMs
                        else -> false
                    }
                    if (shouldDelete) {
                        val (c, b) = deleteRecursivelyWithStats(child)
                        removed += c
                        freed += b
                    }
                }
            }
            val roots = listOfNotNull(appCtx.cacheDir, appCtx.externalCacheDir)
            for (root in roots) {
                root.listFiles()?.forEach { f ->
                    if (!f.isFile || !f.name.startsWith("cloudstream-forge-", ignoreCase = true) || !isApkOrTempName(f.name)) {
                        return@forEach
                    }
                    val ageMs = (now - f.lastModified()).coerceAtLeast(0L)
                    val shouldDelete = if (policy == "after_install") {
                        val apkVer = if (f.name.endsWith(".apk", ignoreCase = true)) extractApkArchiveVersionCode(appCtx, f) else -1L
                        apkVer <= 0L || (installedVer > 0L && apkVer <= installedVer) || ageMs >= 30L * 60L * 1000L
                    } else {
                        maxAgeMs > 0L && ageMs >= maxAgeMs
                    }
                    if (shouldDelete) {
                        val len = f.length().coerceAtLeast(0L)
                        if (f.delete()) {
                            removed++
                            freed += len
                        }
                    }
                }
            }
            if (freed > 0L) {
                appendLog("INFO", "UPD", "启动自动清理过期安装包：$removed 个文件（释放 ${formatBytes(freed)}）")
            }
        } catch (_: Throwable) {
        }
        return removed to freed
    }

    /** Returns an already-downloaded complete APK matching the target release so it is never re-downloaded. */
    fun findValidCachedApkForRelease(
        context: Context,
        versionTag: String,
        expectedSha256: String = "",
        expectedCertSha256: String = "",
    ): File? {
        if (versionTag.isBlank()) return null
        return try {
            val safeTag = versionTag.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifBlank { "latest" }
            val candidate = File(File(context.applicationContext.cacheDir, "updates"), "cloudstream-forge-$safeTag.apk")
            if (!candidate.exists() || !candidate.isFile) return null
            if (!hasValidApkZipHeader(candidate)) {
                candidate.delete()
                return null
            }
            val cleanExpectedSha = expectedSha256.trim().lowercase(Locale.US)
            if (cleanExpectedSha.length == 64) {
                val actualSha = computeFileSha256Hex(candidate)
                if (!actualSha.equals(cleanExpectedSha, ignoreCase = true)) {
                    candidate.delete()
                    return null
                }
            }
            val cleanExpectedCert = expectedCertSha256.trim().lowercase(Locale.US)
            if (cleanExpectedCert.length == 64) {
                val actualCert = extractApkCertSha256(context, candidate)
                if (actualCert.isEmpty() || !actualCert.equals(cleanExpectedCert, ignoreCase = true)) {
                    candidate.delete()
                    return null
                }
            }
            candidate
        } catch (_: Throwable) {
            null
        }
    }

    /** Extracts lowercase SHA-256 hex digest of an archive APK signing certificate (API 23+). */
    fun extractApkCertSha256(context: Context, apkFile: File): String {
        return try {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
            val pkgInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return ""
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pkgInfo.signingInfo
                val sigs = when {
                    info == null -> null
                    info.hasMultipleSigners() -> info.apkContentsSigners
                    else -> info.signingCertificateHistory
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.signatures?.firstOrNull()?.toByteArray()
            }
            if (certBytes == null || certBytes.isEmpty()) return ""
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(certBytes)
            digest.joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            ""
        }
    }

    /** Streams a Release APK into cacheDir/updates with redirect handling, progress updates, ZIP header, SHA-256, and cert SHA-256 check. */
    fun downloadApkWithProgress(
        context: Context,
        downloadUrl: String,
        versionTag: String,
        useProxy: Boolean,
        expectedSha256: String = "",
        expectedCertSha256: String = "",
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<File> {
        val startUrl = normalizeHttpUrlInput(downloadUrl)
        if (startUrl.isEmpty()) {
            return Result.failure(IllegalArgumentException("无效的 APK 下载地址"))
        }
        if (!isTrustedGitHubDownloadUrl(startUrl)) {
            return Result.failure(SecurityException("拒绝下载非 GitHub 可信域名的安装包：$startUrl"))
        }
        val cleanExpectedSha = expectedSha256.trim().lowercase(Locale.US)
        val updatesDir = File(context.applicationContext.cacheDir, "updates")
        if (!updatesDir.exists()) updatesDir.mkdirs()
        val safeTag = versionTag.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifBlank { "latest" }
        val finalFile = File(updatesDir, "cloudstream-forge-$safeTag.apk")
        val tmpFile = File(updatesDir, "cloudstream-forge-$safeTag.apk.tmp")

        var currentUrl = startUrl
        var redirects = 0
        while (redirects <= 5) {
            var conn: HttpURLConnection? = null
            try {
                val activeConn = ProxyRouter.openConnection(URL(currentUrl), useProxy)
                conn = activeConn
                activeConn.requestMethod = "GET"
                activeConn.instanceFollowRedirects = false
                activeConn.connectTimeout = 15000
                activeConn.readTimeout = 30000
                activeConn.setRequestProperty("Accept", "application/vnd.android.package-archive,application/octet-stream,*/*")
                activeConn.setRequestProperty("User-Agent", "CloudStreamSourceForge-Native")

                val code = activeConn.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                    code == HttpURLConnection.HTTP_MOVED_TEMP ||
                    code == HttpURLConnection.HTTP_SEE_OTHER ||
                    code == 307 ||
                    code == 308
                ) {
                    val loc = activeConn.getHeaderField("Location")?.trim() ?: ""
                    if (loc.isEmpty()) return Result.failure(IllegalStateException("下载重定向缺少目标地址"))
                    val resolved = normalizeHttpUrlInput(URL(URL(currentUrl), loc).toString())
                    if (resolved.isEmpty() || !isTrustedGitHubDownloadUrl(resolved)) {
                        return Result.failure(SecurityException("下载重定向到不受信任的域名，已拦截"))
                    }
                    currentUrl = resolved
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    return Result.failure(IllegalStateException("下载失败（HTTP $code）"))
                }

                val totalLen = activeConn.contentLengthLong
                var downloaded = 0L
                var lastReportMs = 0L
                val buf = ByteArray(16 * 1024)
                val header = ByteArray(4)
                var headerRead = 0
                val shaDigest = if (cleanExpectedSha.length == 64) {
                    java.security.MessageDigest.getInstance("SHA-256")
                } else null
                activeConn.inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            if (headerRead < 4) {
                                val take = minOf(4 - headerRead, n)
                                System.arraycopy(buf, 0, header, headerRead, take)
                                headerRead += take
                            }
                            shaDigest?.update(buf, 0, n)
                            output.write(buf, 0, n)
                            downloaded += n.toLong()
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 120L) {
                                lastReportMs = now
                                onProgress(downloaded, totalLen)
                            }
                        }
                        output.flush()
                    }
                }
                onProgress(downloaded, totalLen)

                val validZip = headerRead == 4 &&
                    header[0] == 0x50.toByte() &&
                    header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() &&
                    header[3] == 0x04.toByte()
                if (!validZip || downloaded < 512L * 1024L) {
                    tmpFile.delete()
                    return Result.failure(IllegalStateException("下载文件校验失败（不是有效的 APK 安装包）"))
                }
                if (shaDigest != null) {
                    val actualSha = shaDigest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualSha.equals(cleanExpectedSha, ignoreCase = true)) {
                        tmpFile.delete()
                        return Result.failure(SecurityException("安装包校验失败（SHA-256 不一致），已取消安装"))
                    }
                }
                val cleanExpectedCert = expectedCertSha256.trim().lowercase(Locale.US)
                if (cleanExpectedCert.length == 64) {
                    val actualCert = extractApkCertSha256(context, tmpFile)
                    if (actualCert.isEmpty() || !actualCert.equals(cleanExpectedCert, ignoreCase = true)) {
                        tmpFile.delete()
                        return Result.failure(SecurityException("安装包签名证书 SHA-256 校验未通过，已拦截安装"))
                    }
                }
                if (finalFile.exists()) finalFile.delete()
                if (!tmpFile.renameTo(finalFile)) {
                    tmpFile.copyTo(finalFile, overwrite = true)
                    tmpFile.delete()
                }
                cleanupOldApkCache(context, keepFileName = finalFile.name)
                val shaHint = buildList {
                    if (shaDigest != null) add("SHA-256 已通过")
                    if (cleanExpectedCert.length == 64) add("签名证书已通过")
                }.joinToString(" · ")
                val suffix = if (shaHint.isNotEmpty()) " · $shaHint" else ""
                appendLog("INFO", "UPD", "APK 下载完成：${finalFile.name} (${formatBytes(downloaded)}$suffix)")
                return Result.success(finalFile)
            } catch (t: Throwable) {
                try {
                    tmpFile.delete()
                } catch (_: Throwable) {
                }
                return Result.failure(t)
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
            }
        }
        return Result.failure(IllegalStateException("APK 下载重定向次数过多"))
    }

    /** Launches Android package installer via existing ${applicationId}.fileprovider root. */
    fun launchApkInstaller(context: Context, apkFile: File): Result<String> {
        if (!apkFile.exists() || !apkFile.isFile) {
            return Result.failure(IllegalStateException("安装包文件不存在，请重新下载"))
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(permIntent)
                return Result.success("NEED_PERMISSION")
            }
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            recordApkInstallerLaunched(context, apkFile.nameWithoutExtension.removePrefix("cloudstream-forge-"))
            Result.success("LAUNCHED")
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Pure-native HTTP site probe routed through ProxyRouter (zero WebView).
     * Extracts page title, stream hints (HLS/MP4/CMS/players), and sample .m3u8 URL.
     */
    fun probeSiteUrl(rawUrl: String, useProxy: Boolean): NativeProbeResult {
        val startUrl = normalizeHttpUrlInput(rawUrl)
        if (startUrl.isEmpty()) {
            return NativeProbeResult(
                ok = false,
                message = "请输入有效的 http/https 网址",
            )
        }
        val resp = NativeKeystoreAndBrainEngine.openGetWithProfileRetry(
            rawUrl = startUrl,
            useProxy = useProxy,
            preferredProfile = "mobile",
            acceptJsonOrXml = false,
            connectTimeoutMs = 6000,
            readTimeoutMs = 7000,
            maxBytes = 192 * 1024,
            maxRedirects = 3,
        )
        val html = resp.body
        val titleMatch = HTML_TITLE_REGEX.find(html)
        val rawTitle = titleMatch?.groupValues?.getOrNull(1) ?: ""
        val title = rawTitle
            .replace(WHITESPACE_REGEX, " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .trim()
            .take(80)

        val hints = ArrayList<String>(8)
        val m3u8Match = M3U8_URL_REGEX.find(html)?.value ?: ""
        if (m3u8Match.isNotEmpty() || html.contains(".m3u8", ignoreCase = true)) hints.add("HLS(.m3u8)")
        if (html.contains(".mp4", ignoreCase = true)) hints.add("MP4")
        if (html.contains("api.php/provide/vod", ignoreCase = true) || html.contains("vod_play_url", ignoreCase = true)) hints.add("苹果CMS/采集API")
        if (html.contains("hls.js", ignoreCase = true)) hints.add("hls.js")
        if (html.contains("dplayer", ignoreCase = true)) hints.add("DPlayer")
        if (html.contains("artplayer", ignoreCase = true)) hints.add("ArtPlayer")
        if (html.contains("plyr", ignoreCase = true)) hints.add("Plyr")
        if (resp.isWaf || resp.challengeDetected || html.contains("cf-chl-", ignoreCase = true) || html.contains("just a moment", ignoreCase = true)) {
            hints.add("WAF/人机验证")
        }
        if (isSpaShellHtml(html)) {
            hints.add("SPA空壳(建议WebView)")
        }
        if (resp.retriedProfiles.size > 1) {
            hints.add("指纹重试:${resp.usedProfile}")
        }

        val ok = resp.statusCode in 200..299 && !resp.challengeDetected
        val msg = when {
            ok && resp.retriedProfiles.size > 1 ->
                "探测成功 (HTTP ${resp.statusCode} · ${resp.latencyMsOr(resp.elapsedMs)}ms · 切换 ${resp.usedProfile} 放行)"
            ok ->
                "探测成功 (HTTP ${resp.statusCode} · ${resp.elapsedMs}ms)"
            resp.statusCode == 0 ->
                "探测失败：${resp.error.ifBlank { "网络连接异常" }}"
            resp.isWaf || resp.statusCode == 403 || resp.statusCode == 406 || resp.statusCode == 412 ->
                "${resp.error} (${resp.elapsedMs}ms)"
            else ->
                "站点返回异常状态 (HTTP ${resp.statusCode} · ${resp.elapsedMs}ms)"
        }
        return NativeProbeResult(
            ok = ok,
            url = startUrl,
            finalUrl = resp.finalUrl.ifBlank { startUrl },
            title = title,
            httpCode = resp.statusCode,
            latencyMs = resp.elapsedMs.coerceAtLeast(0L),
            detectedHints = hints,
            sampleM3u8Url = m3u8Match,
            message = msg,
        )
    }

    private fun NativeKeystoreAndBrainEngine.ProfiledHttpResponse.latencyMsOr(fallback: Long): Long =
        elapsedMs.coerceAtLeast(fallback).coerceAtLeast(0L)

    private val EXTRACT_URL_IN_TEXT_REGEX = Regex("https?://[^\\s<>\"'\\]\\)]+", RegexOption.IGNORE_CASE)
    private val MP4_URL_REGEX = Regex("https?://[^\"'\\s<>\\\\]+\\.mp4(?:\\?[^\"'\\s<>\\\\]*)?", RegexOption.IGNORE_CASE)
    private val PLAYER_AAAA_URL_REGEX = Regex("player_aaaa\\s*=\\s*\\{[^}]*?\"url\"\\s*:\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val OG_TITLE_REGEX = Regex("<meta[^>]+property=[\"']og:site_name[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

    /** Extracts and deduplicates up to 40 http/https URLs from arbitrary pasted lines or text. */
    fun extractHttpUrlsFromText(rawText: String): List<String> {
        val seen = LinkedHashSet<String>()
        for (m in EXTRACT_URL_IN_TEXT_REGEX.findAll(rawText)) {
            val cleaned = normalizeHttpUrlInput(m.value.trimEnd(',', '.', ';', ')', ']', '}'))
            if (cleaned.isNotEmpty()) {
                seen.add(cleaned)
                if (seen.size >= 40) break
            }
        }
        return seen.toList()
    }

    /**
     * Pure-native HTML/CMS rule auto-extractor (zero WebView):
     * 1) Fetches target page via ProxyRouter, detects site title/template/CSS selectors/search paths/streams
     * 2) Probes standard MacCMS JSON API endpoints to confirm instant zero-WebView VOD search support
     * 3) Builds a ready-to-save site JSONObject with rules & metadata
     */
    fun autoExtractSiteRules(rawUrl: String, useProxy: Boolean): NativeAutoExtractResult {
        val startUrl = normalizeHttpUrlInput(rawUrl)
        val initialHost = extractHost(startUrl)
        if (startUrl.isEmpty() || initialHost.isEmpty()) {
            return NativeAutoExtractResult(ok = false, url = rawUrl, message = "无效的 http/https 网址")
        }
        val t0 = System.currentTimeMillis()
        val ephCookie = getEphemeralHostSessionCookie(startUrl)
        val fetchResp = NativeKeystoreAndBrainEngine.openGetWithProfileRetry(
            rawUrl = startUrl,
            useProxy = useProxy,
            preferredProfile = "desktop",
            customCookie = ephCookie,
            acceptJsonOrXml = false,
            connectTimeoutMs = 6500,
            readTimeoutMs = 8000,
            maxBytes = 256 * 1024,
            maxRedirects = 3,
        )
        if (fetchResp.statusCode == 0 && fetchResp.body.isEmpty()) {
            return NativeAutoExtractResult(
                ok = false,
                url = startUrl,
                finalUrl = fetchResp.finalUrl.ifBlank { startUrl },
                host = initialHost,
                latencyMs = fetchResp.elapsedMs.coerceAtLeast(0L),
                message = "连接失败：${fetchResp.error.ifBlank { "网络异常" }}",
            )
        }
        val currentUrl = fetchResp.finalUrl.ifBlank { startUrl }
        val httpCode = fetchResp.statusCode
        val html = fetchResp.body

        val finalHost = extractHost(currentUrl).ifBlank { initialHost }
        val baseOrigin = try {
            val u = URL(currentUrl)
            val portPart = if (u.port > 0 && u.port != 80 && u.port != 443) ":${u.port}" else ""
            "${u.protocol}://${u.host}$portPart"
        } catch (_: Throwable) {
            currentUrl.trimEnd('/')
        }

        val hasCf = fetchResp.isWaf ||
            fetchResp.challengeDetected ||
            html.contains("cf-chl-", ignoreCase = true) ||
            html.contains("just a moment", ignoreCase = true) ||
            (httpCode == 403 && html.contains("cloudflare", ignoreCase = true))
        if (hasCf || httpCode == 403 || httpCode == 503) {
            markEphemeralHostSessionExpired(currentUrl)
        }
        val isSpaShell = isSpaShellHtml(html)

        val ogSiteName = OG_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val rawTitle = HTML_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty()
            .replace(WHITESPACE_REGEX, " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .trim()
        val cleanTitle = ogSiteName.ifBlank {
            rawTitle.substringBefore(" - ").substringBefore("_").substringBefore("|").trim()
        }.take(40).ifBlank { finalHost }

        // Detect inline/direct media streams (unescaped \/ from JSON blocks like player_aaaa)
        val unescapedHtml = decodeEscapedJsText(html)
        val streams = LinkedHashSet<String>()
        M3U8_URL_REGEX.findAll(unescapedHtml).take(4).forEach { streams.add(it.value) }
        MP4_URL_REGEX.findAll(unescapedHtml).take(3).forEach { streams.add(it.value) }
        PLAYER_AAAA_URL_REGEX.find(unescapedHtml)?.groupValues?.getOrNull(1)?.trim()?.let { rawP ->
            if (rawP.startsWith("http", ignoreCase = true)) streams.add(rawP)
        }
        if (isSpaShell && streams.isEmpty()) {
            appendLog("WARN", "SNIFF", "$finalHost 识别为 SPA 空壳页，建议升级内置浏览器抓取")
        }

        // Detect popular Chinese VOD CMS HTML templates & selectors
        val (cmsType, listSel, detailSel, searchTpl) = when {
            html.contains("module-item", ignoreCase = true) ->
                listOf("苹果CMS v10 (Module模板)", ".module-item", ".module-play-list-link", "$baseOrigin/vodsearch/-------------.html?wd={query}")
            html.contains("stui-vodlist", ignoreCase = true) ->
                listOf("苹果CMS (Stui模板)", ".stui-vodlist__box", ".stui-content__playlist a", "$baseOrigin/index.php/vod/search.html?wd={query}")
            html.contains("myui-vodlist", ignoreCase = true) ->
                listOf("苹果CMS (MyUI模板)", ".myui-vodlist__box", ".myui-content__list a", "$baseOrigin/index.php/vod/search.html?wd={query}")
            html.contains("hl-list-item", ignoreCase = true) ->
                listOf("苹果CMS (海螺模板)", ".hl-list-item", ".hl-plays-list a", "$baseOrigin/index.php/vod/search.html?wd={query}")
            html.contains("fed-list-item", ignoreCase = true) ->
                listOf("苹果CMS (大橙/Fed模板)", ".fed-list-item", ".fed-play-item a", "$baseOrigin/index.php/vod/search.html?wd={query}")
            html.contains("vod_play_url", ignoreCase = true) || html.contains("api.php/provide/vod", ignoreCase = true) ->
                listOf("标准采集站 JSON API", "json:list", "json:vod_play_url", "$baseOrigin/api.php/provide/vod/?ac=detail&wd={query}")
            html.contains("<article", ignoreCase = true) ->
                listOf("通用文章/影视模板", "article a[href]", "video source, iframe[src]", "$baseOrigin/?s={query}")
            else ->
                listOf("通用 HTML 影视站", "a[href*=/vod/], a[href*=/detail/], .video-item", "a[href*=/play/], video, iframe", "$baseOrigin/search?wd={query}")
        }

        // Fast CMS JSON API probe (checks /api.php/provide/vod and /api.php/provide/vod/at/json)
        var verifiedCmsUrl = ""
        val cmsCandidates = if (currentUrl.contains("api.php/provide/vod", ignoreCase = true)) {
            listOf(stripCmsQueryParam(currentUrl))
        } else {
            listOf(
                "$baseOrigin/api.php/provide/vod/",
                "$baseOrigin/api.php/provide/vod/at/json/",
            )
        }
        if (!hasCf) {
            for (cand in cmsCandidates) {
                var cConn: HttpURLConnection? = null
                try {
                    val probeUrl = if (cand.contains("?")) "$cand&ac=list&pg=1" else "$cand?ac=list&pg=1"
                    cConn = ProxyRouter.openConnection(URL(probeUrl), useProxy)
                    cConn.requestMethod = "GET"
                    cConn.connectTimeout = 3500
                    cConn.readTimeout = 4500
                    cConn.setRequestProperty("Accept", "application/json,*/*")
                    cConn.setRequestProperty("User-Agent", getEphemeralHostSessionUserAgent(probeUrl))
                    val cCookie = getEphemeralHostSessionCookie(probeUrl)
                    if (cCookie.isNotBlank()) cConn.setRequestProperty("Cookie", cCookie)
                    if (cConn.responseCode in 200..299) {
                        val txt = readBoundedUtf8(cConn.inputStream, 64 * 1024).trim()
                        if (txt.startsWith("{") && (txt.contains("\"list\"") || txt.contains("\"vod_name\""))) {
                            verifiedCmsUrl = cand
                            break
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    try {
                        cConn?.disconnect()
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        val detectedDynamicPlayer = detectDynamicPlayerConfig(html)
        val normHomeEntry = normalizeHomePageUrl(currentUrl, baseOrigin)
        val hints = ArrayList<String>(7)
        if (verifiedCmsUrl.isNotEmpty()) hints.add("CMS接口直连")
        if (detectedDynamicPlayer != null) hints.add("动态接口 ${detectedDynamicPlayer.optString("endpoint")}")
        if (streams.isNotEmpty()) hints.add("发现${streams.size}条媒体流")
        if (cmsType.isNotEmpty()) hints.add(cmsType)
        if (hasCf) hints.add("Cloudflare拦截")
        if (httpCode in 200..299) hints.add("HTTP $httpCode")
        val extractedOk = (httpCode in 200..299 && !hasCf) || verifiedCmsUrl.isNotEmpty() || streams.isNotEmpty()
        val ruleCount = (if (listSel.isNotBlank()) 1 else 0) +
            (if (detailSel.isNotBlank()) 1 else 0) +
            (if (searchTpl.isNotBlank()) 1 else 0) +
            (if (verifiedCmsUrl.isNotEmpty()) 1 else 0) +
            (if (streams.isNotEmpty()) 1 else 0) +
            (if (detectedDynamicPlayer != null) 1 else 0)
        val siteJson = if (extractedOk) {
            val rulesJson = JSONObject().apply {
                put("listSelector", listSel)
                put("detailSelector", detailSel)
                put("searchUrlTemplate", searchTpl)
                put("cmsType", cmsType)
                if (streams.isNotEmpty()) {
                    put("sampleStreamUrl", streams.first())
                }
            }
            val detectedLang = detectSiteLanguage(html)
            val suggestedKeywords = extractSuggestedKeywordsFromHtml(html, baseOrigin)
            JSONObject().apply {
                put("id", "site-" + UUID.randomUUID().toString().take(8))
                put("name", cleanTitle)
                put("baseUrl", baseOrigin)
                put("url", baseOrigin)
                if (normHomeEntry.isNotEmpty()) put("homePageUrl", normHomeEntry)
                put("language", detectedLang)
                put("enabled", true)
                put("useProxy", useProxy)
                put("playableVerified", verifiedCmsUrl.isNotEmpty() || streams.isNotEmpty())
                put("searchUrlTemplate", searchTpl)
                put("rules", rulesJson)
                put("ruleCount", ruleCount)
                if (verifiedCmsUrl.isNotEmpty()) {
                    put("cmsApiUrl", verifiedCmsUrl)
                }
                if (detectedDynamicPlayer != null) {
                    put("dynamicPlayer", detectedDynamicPlayer)
                }
                if (suggestedKeywords.isNotEmpty()) {
                    put("suggestedKeywords", JSONArray(suggestedKeywords))
                }
            }
        } else {
            null
        }
        val latency = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
        val profileSuffix = if (fetchResp.retriedProfiles.size > 1) {
            " · 指纹切换 ${fetchResp.usedProfile}"
        } else ""
        val msg = when {
            verifiedCmsUrl.isNotEmpty() -> "已识别 CMS 采集接口，可直接免 WebView 搜片 (${latency}ms$profileSuffix)"
            streams.isNotEmpty() -> "已提取规则并发现 ${streams.size} 条媒体流 (${latency}ms$profileSuffix)"
            detectedDynamicPlayer != null -> "已识别动态接口 ${detectedDynamicPlayer.optString("endpoint")} (${latency}ms$profileSuffix)"
            hasCf -> "${NativeKeystoreAndBrainEngine.formatHttpBlockError(httpCode.takeIf { it > 0 } ?: 403, true)} (${latency}ms)"
            extractedOk -> "已识别 $cmsType 规则模板 (${latency}ms$profileSuffix)"
            httpCode == 403 || httpCode == 406 || httpCode == 412 ->
                "${NativeKeystoreAndBrainEngine.formatHttpBlockError(httpCode, fetchResp.isWaf)} (${latency}ms)"
            else -> "提取失败 (HTTP $httpCode · ${latency}ms)"
        }
        return NativeAutoExtractResult(
            ok = extractedOk,
            url = startUrl,
            finalUrl = currentUrl,
            siteName = cleanTitle,
            host = finalHost,
            cmsApiUrl = verifiedCmsUrl,
            cmsType = cmsType,
            listSelector = listSel,
            detailSelector = detailSel,
            searchUrlTemplate = searchTpl,
            detectedStreams = streams.toList(),
            hints = hints,
            hasCloudflare = hasCf,
            latencyMs = latency,
            ruleCount = ruleCount,
            message = msg,
            siteJson = siteJson,
            dynamicPlayer = detectedDynamicPlayer,
        )
    }

    /**
     * Concurrent pure-native Auto-Pipeline: extracts rules across a batch of URLs (3 workers),
     * optionally saves new sites into the active workspace, and records extracted sites into memory.
     */
    fun runAutoPipelineBatch(
        context: Context,
        workspaceId: String,
        urls: List<String>,
        useProxy: Boolean,
        autoSaveToWorkspace: Boolean = true,
        cancelFlag: java.util.concurrent.atomic.AtomicBoolean? = null,
        onProgress: (done: Int, total: Int, latest: NativeAutoExtractResult) -> Unit = { _, _, _ -> },
    ): NativeAutoPipelineSummary {
        val cleanUrls = urls.mapNotNull { u -> normalizeHttpUrlInput(u).takeIf { it.isNotEmpty() } }
            .distinct()
            .take(30)
        if (cleanUrls.isEmpty()) {
            return NativeAutoPipelineSummary(0, 0, 0, 0, 0, emptyList(), null)
        }
        val pool = Executors.newFixedThreadPool(minOf(3, cleanUrls.size))
        val results = ArrayList<NativeAutoExtractResult>(cleanUrls.size)
        try {
            val futures = cleanUrls.map { u ->
                pool.submit(Callable {
                    if (cancelFlag?.get() == true) {
                        NativeAutoExtractResult(ok = false, url = u, host = extractHost(u), message = "已手动停止队列")
                    } else {
                        autoExtractSiteRules(u, useProxy)
                    }
                })
            }
            var done = 0
            for (i in futures.indices) {
                if (cancelFlag?.get() == true) {
                    for (j in i until futures.size) {
                        try { futures[j].cancel(true) } catch (_: Throwable) {}
                    }
                    break
                }
                val f = futures[i]
                val res = try {
                    f.get(18L, TimeUnit.SECONDS)
                } catch (t: Throwable) {
                    NativeAutoExtractResult(ok = false, url = cleanUrls[i], host = extractHost(cleanUrls[i]), message = if (cancelFlag?.get() == true) "已手动停止队列" else "任务超时：${t.message ?: "timeout"}")
                }
                results.add(res)
                done++
                try {
                    onProgress(done, cleanUrls.size, res)
                } catch (_: Throwable) {
                }
            }
        } finally {
            pool.shutdownNow()
        }

        val okItems = results.filter { it.ok && it.siteJson != null }
        var addedCount = 0
        var memorySaved = 0
        var updatedSnap: NativeAppSnapshot? = null

        if (okItems.isNotEmpty()) {
            synchronized(ioLock) {
                val snap = loadSnapshot(context)
                // 1) Upsert into Site Memory
                val memArr = JSONArray()
                val existingMemMap = LinkedHashMap<String, JSONObject>()
                for (m in snap.memoryRecords) {
                    existingMemMap[m.host.lowercase(Locale.US)] = copyJsonObject(m.rawJson)
                }
                val nowIso = formatIsoUtc(System.currentTimeMillis())
                for (r in okItems) {
                    val hKey = r.host.lowercase(Locale.US)
                    if (hKey.isEmpty()) continue
                    val recObj = existingMemMap[hKey] ?: JSONObject()
                    recObj.put("host", r.host)
                    recObj.put("domain", r.host)
                    recObj.put("siteName", r.siteName.ifBlank { r.host })
                    recObj.put("name", r.siteName.ifBlank { r.host })
                    recObj.put("category", r.cmsType.ifBlank { "自动提取" })
                    val playOk = r.cmsApiUrl.isNotEmpty() || r.detectedStreams.isNotEmpty()
                    recObj.put("playableVerified", playOk)
                    recObj.put("playbackVerified", playOk)
                    recObj.put("searchVerified", r.cmsApiUrl.isNotEmpty() || r.searchUrlTemplate.isNotEmpty())
                    recObj.put("useProxy", useProxy)
                    recObj.put("updatedAt", nowIso)
                    recObj.put("lastVerifiedAt", nowIso)
                    recObj.put("successCount", recObj.optInt("successCount", 0) + 1)
                    if (r.cmsApiUrl.isNotEmpty()) recObj.put("cmsApiUrl", r.cmsApiUrl)
                    val memLocked = recObj.optBoolean("searchTemplateLocked", false)
                    if (r.searchUrlTemplate.isNotEmpty() && !memLocked) {
                        recObj.put("searchUrlTemplate", r.searchUrlTemplate)
                    }
                    if (r.dynamicPlayer != null) {
                        recObj.put("dynamicPlayer", JSONObject(r.dynamicPlayer.toString()))
                    }
                    val homeFromSite = r.siteJson?.optString("homePageUrl", "").orEmpty().trim()
                    if (homeFromSite.isNotEmpty() && recObj.optString("homePageUrl", "").isBlank()) {
                        recObj.put("homePageUrl", homeFromSite)
                    }
                    ensureMemoryDualKeys(recObj, r.host)
                    existingMemMap[hKey] = recObj
                    memorySaved++
                }
                for (v in existingMemMap.values) memArr.put(v)
                writeText(File(dir(context), FILE_MEMORY), memArr.toString())

                // 2) Optionally save extracted sites into target workspace (host-deduped)
                if (autoSaveToWorkspace && workspaceId.isNotBlank()) {
                    val targetWsIdx = snap.workspaces.indexOfFirst { it.id == workspaceId }
                    val targetWs = if (targetWsIdx >= 0) snap.workspaces[targetWsIdx] else null
                    if (targetWs != null) {
                        val existingHosts = HashSet<String>(targetWs.sites.size)
                        targetWs.sites.forEach { s ->
                            val h = s.host.lowercase(Locale.US)
                            if (h.isNotEmpty()) existingHosts.add(h)
                        }
                        val addedItems = ArrayList<NativeSiteItem>()
                        for (r in okItems) {
                            val sj = r.siteJson ?: continue
                            val h = r.host.lowercase(Locale.US)
                            if (targetWs.sites.size + addedItems.size >= MAX_SITES_PER_WORKSPACE) break
                            if (h.isNotEmpty() && !existingHosts.add(h)) continue
                            addedItems.add(parseSingleSiteItem(sj, targetWsIdx, targetWs.sites.size + addedItems.size))
                            addedCount++
                        }
                        if (addedItems.isNotEmpty()) {
                            val nextWorkspaces = snap.workspaces.map { ws ->
                                if (ws.id == workspaceId) ws.copy(sites = addedItems + ws.sites) else ws
                            }
                            persistWorkspacesFromSnapshot(context, nextWorkspaces)
                        }
                    }
                }
                cachedSnapshot = null
                updatedSnap = loadSnapshot(context, forceReload = true)
            }
            appendLog("INFO", "PIPE", "自动提取流水线完成：成功 ${okItems.size}/${cleanUrls.size}，入库 $addedCount 站，写入记忆 $memorySaved 条")
        }

        return NativeAutoPipelineSummary(
            totalUrls = cleanUrls.size,
            extractedCount = okItems.size,
            addedToWorkspaceCount = addedCount,
            memorySavedCount = memorySaved,
            failedCount = cleanUrls.size - okItems.size,
            items = results,
            snapshot = updatedSnap,
        )
    }

    private fun urlPathEndIndex(raw: String): Int {
        val qIdx = raw.indexOf('?')
        val hIdx = raw.indexOf('#')
        return when {
            qIdx >= 0 && hIdx >= 0 -> minOf(qIdx, hIdx)
            qIdx >= 0 -> qIdx
            hIdx >= 0 -> hIdx
            else -> raw.length
        }
    }

    private fun hasUrlExtensionIgnoreCase(url: String, endIdx: Int, ext: String): Boolean {
        val start = endIdx - ext.length
        return start >= 0 && url.regionMatches(start, ext, 0, ext.length, ignoreCase = true)
    }

    /** Zero-alloc direct media stream extension check (.m3u8, .mp4, .mkv, .webm, .flv, .ts, .m3u, plus extensionless HLS). */
    fun isDirectMediaUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            return false
        }
        val end = urlPathEndIndex(trimmed)
        return hasUrlExtensionIgnoreCase(trimmed, end, ".m3u8") ||
            hasUrlExtensionIgnoreCase(trimmed, end, ".mp4") ||
            hasUrlExtensionIgnoreCase(trimmed, end, ".mkv") ||
            hasUrlExtensionIgnoreCase(trimmed, end, ".webm") ||
            hasUrlExtensionIgnoreCase(trimmed, end, ".flv") ||
            hasUrlExtensionIgnoreCase(trimmed, end, ".m3u") ||
            isHlsStreamUrl(trimmed)
    }

    /** Zero-alloc HLS playlist check (.m3u8, .m3u, disguised playlist.txt/index.txt/master.txt, and extensionless HLS hosts like f4splay/eyJ). */
    fun isHlsStreamUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        val end = urlPathEndIndex(trimmed)
        if (hasUrlExtensionIgnoreCase(trimmed, end, ".m3u8") ||
            hasUrlExtensionIgnoreCase(trimmed, end, ".m3u") ||
            trimmed.contains(".m3u8", ignoreCase = true)
        ) {
            return true
        }
        val low = trimmed.lowercase(Locale.US)
        val path = trimmed.substring(0, end).lowercase(Locale.US)
        return path.endsWith("/playlist.txt") ||
            path.endsWith("/index.txt") ||
            path.endsWith("/master.txt") ||
            path.endsWith("/mono.txt") ||
            path.endsWith("/chunklist.txt") ||
            (path.endsWith(".txt") && (path.contains("/hls") || path.contains("m3u8"))) ||
            low.contains("type=hls") ||
            low.contains("format=hls") ||
            path.contains("/v/eyj") ||
            (path.contains("f4splay.") && path.contains("/u/")) ||
            (path.contains("f4scdn.") && path.contains("/u/")) ||
            (path.contains("f4jav.") && path.contains("/u/")) ||
            Regex("/u/[a-z0-9_-]{6,}/\\d+(?:/|$)").containsMatchIn(path) ||
            Regex("/hls\\d*/").containsMatchIn(path)
    }

    /**
     * Parses AppleCMS / MacCMS vod_play_from & vod_play_url fields without regex allocations.
     * Prioritizes lines containing direct .m3u8 / .mp4 playable links first.
     */
    fun parseVodPlayLines(vodPlayFrom: String, vodPlayUrl: String): List<NativeVodPlayLine> {
        val rawUrl = vodPlayUrl.trim()
        if (rawUrl.isEmpty()) return emptyList()
        val fromParts = if (vodPlayFrom.isBlank()) emptyList() else vodPlayFrom.split("$$$")
        val urlGroups = rawUrl.split("$$$")
        val directLines = ArrayList<NativeVodPlayLine>(urlGroups.size)
        val otherLines = ArrayList<NativeVodPlayLine>(urlGroups.size)

        for (gIdx in urlGroups.indices) {
            val groupRaw = urlGroups[gIdx].trim()
            if (groupRaw.isEmpty()) continue
            val lineName = fromParts.getOrNull(gIdx)?.trim().takeUnless { it.isNullOrEmpty() } ?: "线路${gIdx + 1}"
            val episodes = ArrayList<NativeVodEpisode>()
            var hasDirect = false
            var pos = 0
            val len = groupRaw.length
            var epCounter = 1
            while (pos < len) {
                val nextHash = groupRaw.indexOf('#', pos)
                val segEnd = if (nextHash >= 0) nextHash else len
                if (segEnd > pos) {
                    val seg = groupRaw.substring(pos, segEnd).trim()
                    if (seg.isNotEmpty()) {
                        val dollar = seg.indexOf('$')
                        val epLabel: String
                        val epUrl: String
                        if (dollar >= 0) {
                            epLabel = seg.substring(0, dollar).trim().ifEmpty { "第${epCounter}集" }
                            epUrl = seg.substring(dollar + 1).trim()
                        } else {
                            epLabel = "第${epCounter}集"
                            epUrl = seg
                        }
                        if (epUrl.startsWith("http://", ignoreCase = true) || epUrl.startsWith("https://", ignoreCase = true)) {
                            val isDirect = isDirectMediaUrl(epUrl)
                            if (isDirect) hasDirect = true
                            episodes.add(
                                NativeVodEpisode(
                                    name = epLabel,
                                    url = epUrl,
                                    isHls = isHlsStreamUrl(epUrl),
                                )
                            )
                            epCounter++
                        }
                    }
                }
                pos = if (nextHash >= 0) nextHash + 1 else len
            }
            if (episodes.isNotEmpty()) {
                val line = NativeVodPlayLine(lineName = lineName, episodes = episodes, hasDirectStream = hasDirect)
                if (hasDirect) directLines.add(line) else otherLines.add(line)
            }
        }
        if (otherLines.isEmpty()) return directLines
        directLines.addAll(otherLines)
        return directLines
    }

    fun getRecentVodSearches(context: Context): List<String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_RECENT_SEARCHES, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<String>(minOf(arr.length(), MAX_RECENT_SEARCHES))
            for (i in 0 until arr.length()) {
                val kw = arr.optString(i, "").trim()
                if (kw.isNotEmpty() && !out.contains(kw)) {
                    out.add(kw)
                    if (out.size >= MAX_RECENT_SEARCHES) break
                }
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun addRecentVodSearch(context: Context, rawKeyword: String): List<String> {
        val clean = rawKeyword.trim()
        if (clean.isEmpty()) return getRecentVodSearches(context)
        val existing = getRecentVodSearches(context)
        val next = ArrayList<String>(MAX_RECENT_SEARCHES)
        next.add(clean)
        for (item in existing) {
            if (!item.equals(clean, ignoreCase = true)) {
                next.add(item)
                if (next.size >= MAX_RECENT_SEARCHES) break
            }
        }
        val arr = JSONArray()
        for (kw in next) arr.put(kw)
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_SEARCHES, arr.toString())
            .apply()
        return next
    }

    fun clearRecentVodSearches(context: Context): List<String> {
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_RECENT_SEARCHES)
            .apply()
        return emptyList()
    }

    /** Strips transient wd=, pg=, and t= query params from a discovered CMS JSON endpoint URL (zero regex). */
    private fun stripCmsQueryParam(rawEndpoint: String): String {
        val trimmed = rawEndpoint.trim()
        if (trimmed.isEmpty()) return ""
        val qIdx = trimmed.indexOf('?')
        if (qIdx < 0) return trimmed
        val base = trimmed.substring(0, qIdx)
        val query = trimmed.substring(qIdx + 1)
        val kept = ArrayList<String>(4)
        var pos = 0
        while (pos < query.length) {
            val amp = query.indexOf('&', pos)
            val end = if (amp >= 0) amp else query.length
            val part = query.substring(pos, end).trim()
            if (part.isNotEmpty()) {
                val eq = part.indexOf('=')
                val key = (if (eq >= 0) part.substring(0, eq) else part).lowercase(Locale.US)
                if (key != "wd" && key != "pg" && key != "t") {
                    kept.add(part)
                }
            }
            pos = if (amp >= 0) amp + 1 else query.length
        }
        return if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}"
    }

    private val CATEGORY_NOISE_CONTAINS_RE = Regex(
        "(?:登录|注册|退出|登出|个人中心|用户中心|会员中心|充值|开通会员|升级会员|扫码|二维码|关注我们|联系我们|关于我们|意见反馈|问题反馈|在线客服|人工客服|帮助中心|常见问题|使用帮助|求片|留言板|免责声明|隐私政策|隐私条款|服务条款|使用条款|用户协议|版权声明|侵权投诉|友情链接|网站地图|站点地图|永久域名|最新域名|发布页|防迷路|收藏本站|设为主页|返回顶部|回到顶部|分享给|复制链接|切换语言|简体中文|繁体中文|夜间模式|深色模式|浅色模式|广告合作|商务合作|投放广告|赞助|打赏|招聘|加入我们|投屏|倍速|清晰度|全屏|换一换|加载更多|展开全部|收起|清空|清除历史|重置|取消|确认|确定|提交|搜索|\\b(?:app|apk|ios|android|windows|macos|download|downloads|watch\\s*history|play\\s*history|continue\\s*watching|recently\\s*watched|login|sign\\s*in|sign\\s*up|register|logout|sign\\s*out|privacy|terms|dmca|copyright|disclaimer|sitemap|feedback|contact\\s*us|about\\s*us|qr\\s*code|vip\\s*upgrade|recharge)\\b)",
        RegexOption.IGNORE_CASE,
    )

    private val CATEGORY_NOISE_EXACT_RE = Regex(
        "^(?:首页|主页|网站首页|返回首页|推荐|今日推荐|精品推荐|全部|所有|全部影片|全部视频|全部剧集|更多|查看全部|查看更多|尾页|上一页|下一页|最新|最热|热门|排行|排行榜|热榜|榜单|评分|年份|地区|语言|类型|分类|排序|筛选|时间|人气|历史|记录|足迹|收藏|追剧|关注|订阅|消息|通知|设置|账户|账号|会员|充值|福利|活动|公告|资讯|新闻|动态|帮助|客服|关于|联系|反馈|版权|隐私|条款|协议|网址|分享|留言|首页推荐|正在热播|热播|更新|今日更新|本周更新|home|index|all|more|view\\s*all|see\\s*all|next|prev|previous|last|first|back|top|new|latest|hot|popular|trending|top\\s*rated|ranking|rank|history|favorites?|favourites?|watchlist|bookmarks?|saved|collections?|account|profile|settings|member|vip|search|filter|sort|reset|clear|submit|cancel|ok|help|faq|support|contact|about|news|blog|notice|rss|feed|app|apk|pc|mac|hd|bd|4k|1080p|720p|fhd|uhd|(?:fenlei|leixing|pindao|lanmu|biaoqian|quyu|nianfen|zhuanti|type|cat|cate|sort|list|menu|nav|tab|item|vod|channel|show|slug|id)[_-]?\\d*)$",
        RegexOption.IGNORE_CASE,
    )

    private val PROTECTED_CORE_CATEGORIES = setOf(
        "电影", "电视剧", "剧集", "综艺", "动漫", "动画", "番剧", "短剧", "纪录片", "直播",
        "国产剧", "美剧", "韩剧", "日剧", "港剧", "台剧", "港台剧", "泰剧", "英剧", "国漫", "日漫", "欧美",
    )

    /** Strips glued CMS slugs, counters, symbols, NEW/HOT badges, and invisible chars from category labels. */
    fun cleanCategoryLabel(raw: String): String {
        if (raw.isBlank()) return ""
        val noEmoji = buildString(raw.length) {
            var i = 0
            while (i < raw.length) {
                val cp = raw.codePointAt(i)
                val skip = cp in 0x200B..0x200F || cp == 0xFEFF || cp in 0x1F300..0x1FAFF || cp in 0x2600..0x27BF
                if (!skip) appendCodePoint(cp)
                i += Character.charCount(cp)
            }
        }
        var s = noEmoji.replace(Regex("\\s+"), " ").trim()
        s = s.replace(Regex("\\s*[(\\[（【]\\s*\\d+\\+?\\s*[)\\]）】]\\s*$"), "")
        s = s.replace(Regex("\\s+\\d+\\+\\s*$"), "")
        s = s.replace(Regex("^[\\s>›»▸▶►→·•|｜—–\\-+]+|[\\s>›»▸▶►→·•|｜—–\\-+]+$"), "")
        s = s.replace(Regex("\\s+(?:NEW|HOT)$", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("^\\s*(?:fenlei|leixing|pindao|lanmu|biaoqian|quyu|nianfen|zhuanti|vodtype|vodshow|type|cat|category|class|sort|list|menu|nav|tab|item|vod|channel|show|cate|slug|id)[_-]?\\d*\\s*([\\u4e00-\\u9fff])", RegexOption.IGNORE_CASE), "$1")
        s = s.replace(Regex("([\\u4e00-\\u9fff])\\s*(?:fenlei|leixing|pindao|lanmu|biaoqian|quyu|nianfen|zhuanti|vodtype|vodshow|type|cat|category|class|sort|list|menu|nav|tab|item|vod|channel|show|cate|slug|id|sec|box|btn|col)[_-]?\\d*\\s*$", RegexOption.IGNORE_CASE), "$1")
        s = s.replace(Regex("([\\u4e00-\\u9fff])\\s*[a-z]{3,}[_-]?\\d+\\s*$"), "$1")
        s = s.replace(Regex("([\\u4e00-\\u9fff])[_-]\\d+\\s*$"), "$1")
        s = s.replace(Regex("([\\u4e00-\\u9fff])\\s+\\d{1,3}\\s*$"), "$1")
        return s.trim()
    }

    private fun normalizeBrandToken(raw: String): String =
        raw.lowercase(Locale.US).replace(Regex("[\\s\\-_|｜·•.。,，!！?？:：()（）\\[\\]【】\"'`]"), "").trim()

    /** Filters noise/navigation/brand-token items and deduplicates cleaned VOD category entries. */
    fun proofreadCategories(
        categories: List<NativeVodCategory>,
        siteName: String = "",
        mainUrl: String = "",
    ): List<NativeVodCategory> {
        if (categories.isEmpty()) return emptyList()
        val brandTokens = HashSet<String>()
        fun addBrand(raw: String) {
            if (raw.isBlank()) return
            val norm = normalizeBrandToken(raw)
            if (norm.length >= 2) brandTokens.add(norm)
            val stripped = norm.replace(Regex("(?:官方网站|官网|首页|在线观看|高清在线|免费看|最新地址|主站|备用站)$"), "")
            if (stripped.length >= 2) brandTokens.add(stripped)
        }
        addBrand(siteName)
        if (mainUrl.isNotBlank()) {
            val h = extractHost(mainUrl).removePrefix("www.")
            addBrand(h)
            addBrand(h.substringBefore('.'))
        }
        brandTokens.removeAll(PROTECTED_CORE_CATEGORIES)

        val seenNames = HashSet<String>(categories.size)
        val out = ArrayList<NativeVodCategory>(categories.size)
        for (cat in categories) {
            val cleaned = cleanCategoryLabel(cat.name)
            if (cleaned.length < 2 || cleaned.length > 16) continue
            if (Regex("^\\d+$").matches(cleaned)) continue
            if (Regex("^(?:19|20)\\d{2}s?年?$").matches(cleaned)) continue
            if (Regex("^[a-zA-Z]$").matches(cleaned)) continue
            if (Regex("https?://|\\.(?:com|cn|net|org|tv|cc|io|xyz|vip|me|top|app)\\b", RegexOption.IGNORE_CASE).containsMatchIn(cleaned)) continue
            if (Regex("[|｜。！？?!]").containsMatchIn(cleaned)) continue
            if (cleaned !in PROTECTED_CORE_CATEGORIES) {
                if (CATEGORY_NOISE_CONTAINS_RE.containsMatchIn(cleaned)) continue
                if (CATEGORY_NOISE_EXACT_RE.containsMatchIn(cleaned)) continue
                val norm = normalizeBrandToken(cleaned)
                val isBrand = brandTokens.any { token ->
                    norm == token ||
                        (token.length >= 3 && (norm == "${token}app" || norm == "${token}tv" || norm == "${token}hd")) ||
                        (token.length >= 4 && norm.contains(token) && norm.length <= token.length + 4)
                }
                if (isBrand) continue
            }
            if (seenNames.add(cleaned.lowercase(Locale.US))) {
                out.add(NativeVodCategory(id = cat.id, name = cleaned))
            }
        }
        return out
    }

    private fun parseVodCategories(
        root: JSONObject,
        siteName: String = "",
        mainUrl: String = "",
    ): List<NativeVodCategory> {
        val arr = root.optJSONArray("class") ?: return emptyList()
        val limit = minOf(arr.length(), 40)
        val rawOut = ArrayList<NativeVodCategory>(limit)
        val seenIds = HashSet<String>(limit)
        for (i in 0 until limit) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("type_id", "").trim()
            val name = obj.optString("type_name", "").trim()
            if (id.isNotEmpty() && name.isNotEmpty() && seenIds.add(id)) {
                rawOut.add(NativeVodCategory(id = id, name = name))
            }
        }
        return proofreadCategories(rawOut, siteName = siteName, mainUrl = mainUrl)
    }

    private fun buildVodSearchCandidates(
        rawBaseUrl: String,
        keyword: String,
        cachedCmsApiUrl: String = "",
        page: Int = 1,
        typeId: String = "",
    ): List<String> {
        val base = normalizeHttpUrlInput(rawBaseUrl)
        val cached = normalizeHttpUrlInput(cachedCmsApiUrl)
        if (base.isEmpty() && cached.isEmpty()) return emptyList()
        val encodedWd = android.net.Uri.encode(keyword.trim())
        val safePage = page.coerceAtLeast(1)
        val cleanType = typeId.trim()
        val encodedType = if (cleanType.isNotEmpty()) android.net.Uri.encode(cleanType) else ""
        val candidates = ArrayList<String>(4)

        fun appendDirectQuery(rawTarget: String) {
            val target = stripCmsQueryParam(rawTarget)
            if (target.isEmpty()) return
            val lower = target.lowercase(Locale.US)
            val sb = StringBuilder(target.length + 48)
            sb.append(target)
            var hasQ = target.contains('?')
            fun addParam(k: String, v: String) {
                sb.append(if (hasQ) '&' else '?').append(k).append('=').append(v)
                hasQ = true
            }
            if (!lower.contains("ac=detail") && !lower.contains("ac=videolist")) {
                addParam("ac", "detail")
            }
            addParam("pg", safePage.toString())
            if (encodedType.isNotEmpty()) addParam("t", encodedType)
            if (encodedWd.isNotEmpty()) addParam("wd", encodedWd)
            val query = sb.toString()
            if (!candidates.contains(query)) candidates.add(query)
        }

        if (cached.isNotEmpty()) {
            appendDirectQuery(cached)
        }
        if (base.isNotEmpty()) {
            val lower = base.lowercase(Locale.US)
            if (lower.contains("/api.php/provide/vod") || lower.contains("apijson.php") || lower.contains("ac=videolist") || lower.contains("ac=detail")) {
                appendDirectQuery(base)
            } else {
                val origin = try {
                    val u = URL(base)
                    val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
                    "${u.protocol}://${u.host}$portPart"
                } catch (_: Throwable) {
                    base.trimEnd('/')
                }
                val suffixParams = buildString(48) {
                    append("?ac=detail&pg=").append(safePage)
                    if (encodedType.isNotEmpty()) append("&t=").append(encodedType)
                    if (encodedWd.isNotEmpty()) append("&wd=").append(encodedWd)
                }
                for (suffix in CMS_API_SUFFIXES) {
                    val url = "$origin$suffix$suffixParams"
                    if (!candidates.contains(url)) candidates.add(url)
                }
            }
        }
        return candidates
    }

    /**
     * Lightweight CMS category list fetcher (?ac=list&pg=1, capped at 128KB) used only
     * when ac=detail responses omit the `class` category array.
     */
    fun fetchVodCategories(
        rawBaseUrl: String,
        useProxy: Boolean,
        cachedCmsApiUrl: String = "",
    ): List<NativeVodCategory> {
        val base = normalizeHttpUrlInput(rawBaseUrl)
        val cached = normalizeHttpUrlInput(cachedCmsApiUrl)
        val candidates = ArrayList<String>(3)
        fun addListUrl(rawTarget: String) {
            val cleaned = stripCmsQueryParam(rawTarget)
            if (cleaned.isEmpty()) return
            val qIdx = cleaned.indexOf('?')
            val pathOnly = if (qIdx >= 0) cleaned.substring(0, qIdx) else cleaned
            val listUrl = "$pathOnly?ac=list&pg=1"
            if (!candidates.contains(listUrl)) candidates.add(listUrl)
        }
        if (cached.isNotEmpty()) addListUrl(cached)
        if (base.isNotEmpty()) {
            val lower = base.lowercase(Locale.US)
            if (lower.contains("/api.php/provide/vod") || lower.contains("apijson.php")) {
                addListUrl(base)
            } else {
                val origin = try {
                    val u = URL(base)
                    val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
                    "${u.protocol}://${u.host}$portPart"
                } catch (_: Throwable) {
                    base.trimEnd('/')
                }
                for (suffix in CMS_API_SUFFIXES) {
                    val url = "$origin$suffix?ac=list&pg=1"
                    if (!candidates.contains(url)) candidates.add(url)
                }
            }
        }
        for (endpoint in candidates) {
            var conn: HttpURLConnection? = null
            try {
                conn = ProxyRouter.openConnection(URL(endpoint), useProxy)
                conn.requestMethod = "GET"
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 3800
                conn.readTimeout = 5200
                conn.setRequestProperty("Accept", "application/json,text/plain,*/*")
                conn.setRequestProperty("User-Agent", getEphemeralHostSessionUserAgent(endpoint))
                val cCookie = getEphemeralHostSessionCookie(endpoint)
                if (cCookie.isNotBlank()) conn.setRequestProperty("Cookie", cCookie)
                if (conn.responseCode !in 200..299) continue
                val stream = conn.inputStream ?: continue
                val body = readBoundedDecoded(stream, 131_072, conn.contentType).trim()
                if (!body.startsWith("{")) continue
                val cats = parseVodCategories(JSONObject(body), mainUrl = endpoint)
                if (cats.isNotEmpty()) return cats
            } catch (_: Throwable) {
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
            }
        }
        return emptyList()
    }

    private data class SearchDirSpec(
        val template: String,
        val method: String = "GET",
        val kind: String = "html",
        val paramName: String = "wd",
        val label: String = "",
        val source: String = "preset",
    )

    fun safeOriginOf(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return try {
            val u = URL(trimmed)
            val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
            "${u.protocol}://${u.host}$portPart"
        } catch (_: Throwable) {
            trimmed.trimEnd('/')
        }
    }

    private fun looksLikeAntiBotBody(body: String, httpStatus: Int = 0): Boolean {
        if (body.isBlank()) return false
        val head = body.take(16_000).lowercase(Locale.US)
        val titleMatch = Regex("<title[^>]*>([\\s\\S]{0,160}?)</title>", RegexOption.IGNORE_CASE).find(head)
        val titleLower = titleMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val hasChallengeTitle = titleLower.contains("just a moment") ||
            titleLower.contains("attention required") ||
            titleLower.contains("security check") ||
            titleLower.contains("ddos-guard") ||
            titleLower.contains("人机验证") ||
            titleLower.contains("安全验证") ||
            titleLower.contains("正在检查")
        if (hasChallengeTitle) return true

        val hasStrongInterstitial = head.contains("cf-chl-opt") ||
            head.contains("cf-challenge-running") ||
            head.contains("id=\"challenge-form\"") ||
            head.contains("id='challenge-form'") ||
            head.contains("id=\"challenge-error-title\"") ||
            head.contains("id=\"challenge-running\"") ||
            head.contains("enable javascript and cookies to continue") ||
            head.contains("checking your browser") ||
            head.contains("防火墙正在检查") ||
            head.contains("id=\"bt-info\"") ||
            head.contains("id='bt-info'")

        // Normal HTTP 200 pages frequently embed Cloudflare Turnstile / beacon / challenge-platform scripts;
        // only flag 200 OK pages when they are real interstitial challenge shells.
        if (httpStatus in 200..299) {
            if (body.length > 45_000) return false
            return hasStrongInterstitial || (body.length < 18_000 && (head.contains("cf-chl-") || head.contains("safe_line") || head.contains("safeline")))
        }

        return hasStrongInterstitial ||
            head.contains("cf-chl-") ||
            head.contains("just a moment") ||
            head.contains("attention required") ||
            head.contains("challenge-platform") ||
            head.contains("challenges.cloudflare.com") ||
            head.contains("turnstile") ||
            head.contains("enable javascript and cookies") ||
            head.contains("人机验证") ||
            head.contains("safe_line") ||
            head.contains("safeline")
    }

    private fun readErrorBodyBounded(conn: HttpURLConnection, maxBytes: Int = 24_000): String {
        return try {
            val es = conn.errorStream ?: return ""
            readBoundedDecoded(es, maxBytes, conn.contentType)
        } catch (_: Throwable) {
            ""
        }
    }

    private fun applyBrowserSearchHeaders(
        conn: HttpURLConnection,
        targetUrl: String,
        referer: String,
        acceptHeader: String,
        cookieOverride: String = "",
        isAjax: Boolean = false,
    ) {
        conn.setRequestProperty("User-Agent", getEphemeralHostSessionUserAgent(targetUrl))
        conn.setRequestProperty("Accept", acceptHeader)
        conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en-US;q=0.8,en;q=0.7")
        val cleanRef = referer.trim()
        if (cleanRef.isNotEmpty()) {
            conn.setRequestProperty("Referer", cleanRef)
        }
        if (isAjax) {
            conn.setRequestProperty("X-Requested-With", "XMLHttpRequest")
            conn.setRequestProperty("Sec-Fetch-Dest", "empty")
            conn.setRequestProperty("Sec-Fetch-Mode", "cors")
            conn.setRequestProperty("Sec-Fetch-Site", "same-origin")
        } else {
            conn.setRequestProperty("Upgrade-Insecure-Requests", "1")
            conn.setRequestProperty("Sec-Fetch-Dest", "document")
            conn.setRequestProperty("Sec-Fetch-Mode", "navigate")
            conn.setRequestProperty("Sec-Fetch-Site", if (cleanRef.isNotEmpty() && extractHost(cleanRef).equals(extractHost(targetUrl), ignoreCase = true)) "same-origin" else "none")
            conn.setRequestProperty("Sec-Fetch-User", "?1")
        }
        val mergedCookie = buildString {
            val eph = getEphemeralHostSessionCookie(targetUrl)
            val ov = cookieOverride.trim()
            if (eph.isNotBlank()) append(eph)
            if (ov.isNotBlank()) {
                if (isNotEmpty()) append("; ")
                append(ov)
            }
        }
        if (mergedCookie.isNotBlank()) {
            conn.setRequestProperty("Cookie", mergedCookie)
        }
    }

    private fun extractHtmlSearchCandidatesWithScripts(
        html: String,
        baseUrl: String,
    ): Pair<List<SearchDirSpec>, List<String>> {
        val origin = safeOriginOf(baseUrl)
        if (html.isBlank() || origin.isBlank()) return emptyList<SearchDirSpec>() to emptyList()
        val specs = ArrayList<SearchDirSpec>()
        val seen = HashSet<String>()
        val scriptUrls = ArrayList<String>(2)

        fun pushSpec(spec: SearchDirSpec) {
            val cleanTpl = spec.template.trim()
            if (cleanTpl.isEmpty()) return
            val key = "${spec.method}:$cleanTpl"
            if (seen.add(key)) specs.add(spec.copy(template = cleanTpl))
        }

        fun toRelPath(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("javascript:", ignoreCase = true)) return null
            val abs = resolveRelativeHttpUrl(baseUrl, trimmed)
            if (abs.isEmpty() || !abs.startsWith(origin, ignoreCase = true)) return null
            return try {
                val u = URL(abs)
                val q = u.query?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
                "${u.path.ifBlank { "/" }}$q"
            } catch (_: Throwable) {
                null
            }
        }

        fun readAttr(attrs: String, name: String): String {
            return Regex("""\b$name\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)
                .find(attrs)
                ?.let { m -> m.groupValues[1].ifBlank { m.groupValues[2] }.ifBlank { m.groupValues[3] } }
                ?.trim()
                .orEmpty()
        }

        val searchHintRe = Regex("""search|vodsearch|vsearch|/so\b|\bso\b|find|query|搜索|搜片|片名|关键词""", RegexOption.IGNORE_CASE)
        val searchParamRe = Regex("""^(wd|q|s|kw|key|keyword|searchword|query|name|title)$""", RegexOption.IGNORE_CASE)
        val dashRe = Regex("""^(\/(?:vodsearch|vsearch|search|so)\/)[^/]*(-{5,}\.html?)$""", RegexOption.IGNORE_CASE)

        // 1. Inspect <form> elements (GET & POST + MacCMS dash rewrite)
        Regex("""<form\b([^>]*)>([\s\S]*?)</form>""", RegexOption.IGNORE_CASE).findAll(html).take(12).forEach { fm ->
            val attrs = fm.groupValues[1]
            val body = fm.groupValues[2]
            val rawAction = readAttr(attrs, "action")
                .ifBlank { readAttr(attrs, "data-action") }
                .ifBlank { readAttr(attrs, "data-url") }
            val formMeta = "$rawAction ${readAttr(attrs, "class")} ${readAttr(attrs, "id")} ${readAttr(attrs, "name")}"
            val method = if (readAttr(attrs, "method").equals("POST", ignoreCase = true)) "POST" else "GET"

            var paramName = ""
            var placeholder = ""
            var hasSearchInputType = false
            Regex("""<input\b([^>]*)>""", RegexOption.IGNORE_CASE).findAll(body).forEach { im ->
                val ia = im.groupValues[1]
                val itype = readAttr(ia, "type").lowercase(Locale.US)
                if (itype == "hidden" || itype == "submit" || itype == "button" || itype == "checkbox" || itype == "radio" || itype == "password") {
                    return@forEach
                }
                val name = readAttr(ia, "name")
                val ph = readAttr(ia, "placeholder")
                if (itype == "search" || searchParamRe.matches(name) || searchHintRe.containsMatchIn("$name $ph")) {
                    if (paramName.isEmpty()) {
                        paramName = name
                        placeholder = ph
                    }
                    if (itype == "search") hasSearchInputType = true
                } else if (paramName.isEmpty() && (itype.isEmpty() || itype == "text")) {
                    paramName = name
                    placeholder = ph
                }
            }
            val looksLikeSearch = hasSearchInputType ||
                searchHintRe.containsMatchIn("$formMeta $paramName $placeholder") ||
                (paramName.isNotEmpty() && searchParamRe.matches(paramName))
            if (!looksLikeSearch) return@forEach

            val relAction = if (rawAction.isNotEmpty()) toRelPath(rawAction) else "/"
            if (relAction.isNullOrBlank()) return@forEach
            val effParam = paramName.ifBlank { "wd" }
            val dashM = dashRe.find(relAction.substringBefore('?'))
            if (dashM != null) {
                pushSpec(SearchDirSpec("${dashM.groupValues[1]}{query}${dashM.groupValues[2]}", "GET", "html", effParam, "表单·伪静态", "html-form"))
            }
            val baseAction = relAction.substringBefore('?').ifBlank { "/" }
            val sep = if (relAction.contains('?')) '&' else '?'
            if (method == "POST") {
                pushSpec(SearchDirSpec(baseAction, "POST", "html", effParam, "表单·POST", "html-form"))
                pushSpec(SearchDirSpec("$relAction$sep$effParam={query}", "GET", "html", effParam, "表单·GET", "html-form"))
            } else {
                pushSpec(SearchDirSpec("$relAction$sep$effParam={query}", "GET", "html", effParam, "表单·$baseAction", "html-form"))
            }
        }

        // 2. Inspect <a href="..."> pointing to search directories
        val searchLinkPathRe = Regex("""^/(?:index\.php/)?(?:vod/|movie/|video/)?(?:vodsearch|vsearch|search|so)(?:/|\.html?|\.php|$)""", RegexOption.IGNORE_CASE)
        val qParamRe = Regex("""[?&](wd|q|s|kw|key|keyword|searchword|query)=""", RegexOption.IGNORE_CASE)
        Regex("""<a\b([^>]*href\s*=\s*['"][^'"]+['"][^>]*)>""", RegexOption.IGNORE_CASE).findAll(html).take(160).forEach { am ->
            val rawHref = readAttr(am.groupValues[1], "href")
            val rel = toRelPath(rawHref) ?: return@forEach
            if (rel == "/") return@forEach
            val pathOnly = rel.substringBefore('?')
            if (!searchLinkPathRe.containsMatchIn(pathOnly)) return@forEach
            val qp = qParamRe.find(rel)
            if (qp != null) {
                val p = qp.groupValues[1]
                val tpl = rel.replace(Regex("""([?&]$p=)[^&]*""", RegexOption.IGNORE_CASE), "$1{query}")
                pushSpec(SearchDirSpec(tpl, "GET", "html", p, "链接·$pathOnly", "html-link"))
                return@forEach
            }
            val dm = dashRe.find(pathOnly)
            if (dm != null) {
                pushSpec(SearchDirSpec("${dm.groupValues[1]}{query}${dm.groupValues[2]}", "GET", "html", "wd", "链接·伪静态", "html-link"))
                return@forEach
            }
            val normPath = pathOnly.trimEnd('/')
            when {
                normPath.endsWith(".php", ignoreCase = true) -> {
                    pushSpec(SearchDirSpec("$normPath?searchword={query}", "GET", "html", "searchword", "链接·$normPath", "html-link"))
                    pushSpec(SearchDirSpec("$normPath?wd={query}", "GET", "html", "wd", "链接·$normPath", "html-link"))
                }
                Regex("""\.html?$""", RegexOption.IGNORE_CASE).containsMatchIn(normPath) -> {
                    pushSpec(SearchDirSpec("$normPath?wd={query}", "GET", "html", "wd", "链接·$normPath", "html-link"))
                }
                normPath.isNotEmpty() -> {
                    pushSpec(SearchDirSpec("$normPath?wd={query}", "GET", "html", "wd", "链接·$normPath", "html-link"))
                    pushSpec(SearchDirSpec("$normPath?q={query}", "GET", "html", "q", "链接·$normPath", "html-link"))
                }
            }
        }

        // 3. Inline JS search routes & CMS API hints in homepage HTML
        extractJsSearchCandidates(html, origin).take(6).forEach { (method, tpl) ->
            val normTpl = tpl.replace("{q}", "{query}")
            val isJson = normTpl.contains("api.php/provide/vod", ignoreCase = true) ||
                normTpl.contains("ajax/suggest", ignoreCase = true) ||
                normTpl.contains("/api/", ignoreCase = true)
            pushSpec(SearchDirSpec(normTpl, method, if (isJson) "json" else "html", "wd", "脚本·$method", "script"))
        }
        Regex("""(/api\.php/provide/vod(?:/at/json)?/?|/inc/apijson\.php)""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .take(2)
            .forEach { cm ->
                pushSpec(SearchDirSpec("${cm.groupValues[1]}?ac=detail&pg=1&wd={query}", "GET", "cms", "wd", "页面CMS接口", "cms"))
            }

        // 4. Up to 2 same-origin external JS bundle URLs likely to contain search routes
        val jsHintRe = Regex("""(?:search|app|main|common|global|theme|stui|mxpro|conch|maccms|site|home|index)[^/]*\.js""", RegexOption.IGNORE_CASE)
        val jsSkipRe = Regex("""(?:jquery|bootstrap|swiper|layer|lazyload|analytics|gtag|adsbygoogle|hm\.js|cnzz|stat|video\.min|hls\.min|dplayer|artplayer)""", RegexOption.IGNORE_CASE)
        Regex("""<script\b([^>]*src\s*=\s*['"][^'"]+['"][^>]*)>""", RegexOption.IGNORE_CASE).findAll(html).take(30).forEach { sm ->
            if (scriptUrls.size >= 2) return@forEach
            val src = readAttr(sm.groupValues[1], "src")
            if (src.isEmpty() || jsSkipRe.containsMatchIn(src) || !jsHintRe.containsMatchIn(src)) return@forEach
            val abs = resolveRelativeHttpUrl(baseUrl, src)
            if (abs.isNotEmpty() && abs.startsWith(origin, ignoreCase = true) && !scriptUrls.contains(abs)) {
                scriptUrls.add(abs)
            }
        }
        return specs to scriptUrls
    }

    private fun pickSmartProbeKeywords(rawKeyword: String, siteName: String, homeHtml: String): List<String> {
        val out = LinkedHashSet<String>()
        val clean = rawKeyword.trim()
        if (clean.isNotEmpty()) out.add(clean)

        val safeHtml = if (homeHtml.isNotEmpty()) HTML_SCRIPT_STYLE_COMMENT_RE.replace(homeHtml, " ") else ""
        val hasCjkPage = Regex("""[\u4e00-\u9fff]{2,}""").containsMatchIn("$siteName ${safeHtml.take(8_000)}")

        if (safeHtml.isNotEmpty()) {
            val detailHintRe = Regex("""/(?:voddetail|detail|video|movie|vod|drama|anime|bangumi|play|watch)/""", RegexOption.IGNORE_CASE)
            HTML_ANCHOR_REGEX.findAll(safeHtml).take(120).forEach { m ->
                if (out.size >= 3) return@forEach
                val attrs = m.groupValues[1]
                val inner = m.groupValues[2]
                val href = ATTR_HREF_REGEX.find(attrs)?.groupValues?.getOrNull(1).orEmpty()
                if (!detailHintRe.containsMatchIn(href)) return@forEach
                val title = stripHtmlTagsCompact(
                    ATTR_TITLE_REGEX.find(attrs)?.groupValues?.getOrNull(1)
                        ?: ATTR_TITLE_REGEX.find(inner)?.groupValues?.getOrNull(1)
                        ?: inner,
                    40,
                )
                if (title.length < 2 || looksLikeCodeOrMarkupTitle(title) || isAdOrNoiseTitle(title)) return@forEach
                val cjk = Regex("""[\u4e00-\u9fff]{2,4}""").find(title)?.value
                if (!cjk.isNullOrBlank()) {
                    out.add(cjk)
                } else {
                    val en = Regex("""[A-Za-z]{4,10}""").find(title)?.value
                    if (!en.isNullOrBlank() && !en.equals("http", true) && !en.equals("html", true) && !en.equals("home", true)) {
                        out.add(en)
                    }
                }
            }
        }
        if (hasCjkPage) {
            out.add("爱")
            out.add("Love")
        } else {
            out.add("love")
            out.add("a")
        }
        return out.toList()
    }

    private fun buildSearchRequestUrl(spec: SearchDirSpec, origin: String, encodedKw: String): String {
        val rawTpl = if (spec.template.contains("{query}") || spec.template.contains("{q}") || spec.template.contains("{keyword}")) {
            spec.template
                .replace("{query}", encodedKw)
                .replace("{q}", encodedKw)
                .replace("{keyword}", encodedKw)
        } else if (spec.method == "POST") {
            spec.template
        } else {
            val sep = if (spec.template.contains('?')) '&' else '?'
            "${spec.template}$sep${spec.paramName}=$encodedKw"
        }
        return resolveRelativeHttpUrl(origin, rawTpl)
    }

    private fun evaluateSearchCandidateResponse(
        spec: SearchDirSpec,
        finalUrl: String,
        body: String,
        origin: String,
        siteName: String,
        keyword: String,
    ): Pair<List<NativeVodSearchItem>, String> {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return emptyList<NativeVodSearchItem>() to ""
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            try {
                if (trimmed.startsWith("{")) {
                    val root = JSONObject(trimmed)
                    val listArr = root.optJSONArray("list")
                    if (listArr != null && listArr.length() > 0) {
                        val items = ArrayList<NativeVodSearchItem>(minOf(listArr.length(), 30))
                        for (i in 0 until minOf(listArr.length(), 30)) {
                            val obj = listArr.optJSONObject(i) ?: continue
                            val vodName = obj.optString("vod_name", obj.optString("name", "")).trim()
                            if (vodName.isEmpty()) continue
                            val playLines = parseVodPlayLines(
                                obj.optString("vod_play_from", ""),
                                obj.optString("vod_play_url", ""),
                            )
                            val rawPlot = obj.optString("vod_content", "").ifBlank { obj.optString("vod_blurb", "") }
                            val scoreStr = obj.optString("vod_douban_score", "")
                                .ifBlank { obj.optString("vod_score", "") }
                                .trim()
                                .takeIf { it.isNotEmpty() && it != "0" && it != "0.0" } ?: ""
                            items.add(
                                NativeVodSearchItem(
                                    id = obj.optString("vod_id", obj.optString("id", "$i")),
                                    title = vodName,
                                    posterUrl = resolveRelativeHttpUrl(origin, obj.optString("vod_pic", obj.optString("pic", "")).trim()),
                                    remarks = obj.optString("vod_remarks", "").trim(),
                                    typeName = obj.optString("type_name", "").trim(),
                                    year = obj.optString("vod_year", "").trim(),
                                    area = obj.optString("vod_area", "").trim(),
                                    playLines = playLines,
                                    sourceSiteName = siteName.ifBlank { extractHost(origin) },
                                    sourceBaseUrl = origin,
                                    score = scoreStr,
                                    director = obj.optString("vod_director", "").trim(),
                                    actors = obj.optString("vod_actor", "").trim(),
                                    plot = stripHtmlTagsCompact(rawPlot, 600),
                                    detailUrl = "",
                                    engineTag = if (finalUrl.contains("ajax/suggest", ignoreCase = true)) "AJAX" else "CMS",
                                )
                            )
                        }
                        if (items.isNotEmpty()) {
                            return items to if (finalUrl.contains("ajax/suggest", ignoreCase = true)) "AJAX" else "CMS"
                        }
                    }
                    if (trimmed.contains("\"categories\"")) {
                        val proxyItems = extractProxyAggregatorItems(root, origin, siteName)
                        if (proxyItems.isNotEmpty()) return proxyItems to "PROXY"
                    }
                }
                val parsedAny: Any = if (trimmed.startsWith("{")) JSONObject(trimmed) else JSONArray(trimmed)
                val genItems = extractItemsFromGenericJson(parsedAny, origin, siteName, keyword)
                if (genItems.isNotEmpty()) return genItems to "JSON"
            } catch (_: Throwable) {
            }
        }
        if (trimmed.startsWith("<") && (trimmed.contains("<rss", ignoreCase = true) || trimmed.contains("<video>", ignoreCase = true) || trimmed.contains("<list", ignoreCase = true))) {
            val cmsXml = parseCmsXmlVodItems(trimmed, siteName, origin)
            if (cmsXml.isNotEmpty()) return cmsXml to "XML"
            val rssXml = extractItemsFromXmlFeed(trimmed, finalUrl, siteName, keyword)
            if (rssXml.isNotEmpty()) return rssXml to "RSS"
        }
        if (body.length < 120) return emptyList<NativeVodSearchItem>() to ""
        val ssrItems = extractSsrHydrationVodItems(body, siteName, finalUrl, keyword)
        if (ssrItems.isNotEmpty()) return ssrItems to "SSR"
        val htmlItems = parseHtmlVodCards(body, siteName, finalUrl, keyword)
        if (htmlItems.isNotEmpty()) return htmlItems to "HTML"
        val ldItems = extractStructuredVideoItems(body, finalUrl, siteName)
        if (ldItems.isNotEmpty()) return ldItems to "JSON-LD"
        return emptyList<NativeVodSearchItem>() to ""
    }

    /**
     * Web-parity fast parallel directory sniffing engine (1:1 port of Web `sniffAndVerifySearchDirectories`).
     * 1. Fetches homepage HTML (with JS cookie gate unlock) to sniff real <form>, <a>, inline <script>, and external JS search routes.
     * 2. Smartly picks probe keyword from actual site titles if user left keyword empty.
     * 3. Probes ranked candidates in a 4-thread parallel pool (stopping early once verified endpoints hit).
     */
    fun sniffSearchDirectories(
        siteName: String,
        rawBaseUrl: String,
        keyword: String = "",
        useProxy: Boolean = false,
        cachedCmsApiUrl: String = "",
        customSearchTemplate: String = "",
        homePageUrl: String = "",
        searchTemplateLocked: Boolean = false,
        maxItems: Int = 18,
    ): NativeSniffDirectoryResult {
        val base = normalizeHttpUrlInput(rawBaseUrl)
        if (base.isEmpty()) {
            return NativeSniffDirectoryResult(ok = false, message = "无效的站点网址")
        }
        val t0 = System.currentTimeMillis()
        val deadlineMs = t0 + 13_000L
        val origin = safeOriginOf(base)
        val effectiveHome = normalizeHomePageUrl(homePageUrl, origin).ifBlank { base }
        val trace = ArrayList<String>(8)
        var gateCookie = ""
        var homeHtml = ""
        var homeReachable = false
        var homeHttpCode = 0
        var needsBrowserAuth = false

        // Step 1: Fetch homepage HTML quickly to sniff real <form>, <a>, and <script> search directories
        run {
            var attempt = 0
            while (attempt < 2 && System.currentTimeMillis() < deadlineMs - 2_500L) {
                attempt++
                var conn: HttpURLConnection? = null
                try {
                    val c = ProxyRouter.openConnection(URL(effectiveHome), useProxy)
                    conn = c
                    c.requestMethod = "GET"
                    c.instanceFollowRedirects = true
                    c.connectTimeout = 3200
                    c.readTimeout = 4200
                    applyBrowserSearchHeaders(
                        conn = c,
                        targetUrl = effectiveHome,
                        referer = "$origin/",
                        acceptHeader = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                        cookieOverride = gateCookie,
                    )
                    homeHttpCode = c.responseCode
                    if (homeHttpCode in 200..299) {
                        homeReachable = true
                        val body = readBoundedDecoded(c.inputStream ?: break, 520_000, c.contentType)
                        if (looksLikeAntiBotBody(body, homeHttpCode)) {
                            needsBrowserAuth = true
                            trace.add("首页返回人机验证页（HTTP $homeHttpCode）")
                            break
                        }
                        if (attempt == 1 && gateCookie.isEmpty()) {
                            val gate = extractJsCookieGate(body)
                            if (!gate.isNullOrBlank()) {
                                gateCookie = gate
                                trace.add("检测到前端门禁，已自动获取 Cookie 重试")
                                continue
                            }
                        }
                        homeHtml = body
                        trace.add("首页抓取完成 (${homeHttpCode}, ${body.length / 1024}KB)")
                        break
                    } else if (homeHttpCode == 403 || homeHttpCode == 503) {
                        val errBody = readErrorBodyBounded(c)
                        if (looksLikeAntiBotBody(errBody, homeHttpCode) || homeHttpCode == 503) {
                            needsBrowserAuth = true
                        }
                        trace.add("首页返回 HTTP $homeHttpCode${if (needsBrowserAuth) "（需过验证）" else ""}")
                        break
                    } else {
                        trace.add("首页返回 HTTP $homeHttpCode")
                        break
                    }
                } catch (t: Throwable) {
                    trace.add("首页跳过：${t.message?.take(40) ?: t.javaClass.simpleName}")
                    break
                } finally {
                    try { conn?.disconnect() } catch (_: Throwable) {}
                }
            }
        }

        // Step 1b: If Java HTTP got blocked/empty or had very few links (JS-rendered / Cloudflare session), try WebView relay
        if ((homeHtml.isEmpty() || needsBrowserAuth || homeHtml.length < 3000) && System.currentTimeMillis() < deadlineMs - 2_000L) {
            val wvFast = fetchHtmlViaWebViewRelay(effectiveHome, origin, timeoutMs = 4_500)
            val wvFastStatus = wvFast?.first ?: 0
            val wvFastBody = wvFast?.second.orEmpty()
            if (wvFast != null && wvFastStatus in 200..299 && wvFastBody.length >= 600 && !looksLikeAntiBotBody(wvFastBody, wvFastStatus)) {
                homeHtml = wvFastBody
                homeReachable = true
                homeHttpCode = wvFastStatus
                needsBrowserAuth = false
                trace.add("WebView 会话拉取首页成功 (${wvFastBody.length / 1024}KB)")
            } else {
                val wvRendered = fetchRenderedHtmlViaWebViewRelay(effectiveHome, timeoutMs = 6_500)
                val wvDomStatus = wvRendered?.first ?: 0
                val wvDomBody = wvRendered?.second.orEmpty()
                if (wvRendered != null && wvDomStatus in 200..299 && wvDomBody.length >= 600 && !looksLikeAntiBotBody(wvDomBody, wvDomStatus)) {
                    homeHtml = wvDomBody
                    homeReachable = true
                    homeHttpCode = wvDomStatus
                    needsBrowserAuth = false
                    trace.add("WebView DOM 渲染首页成功 (${wvDomBody.length / 1024}KB)")
                }
            }
        }

        val discoveredCatalogs = if (homeHtml.isNotEmpty()) {
            extractHtmlNavigationCatalogs(homeHtml, effectiveHome, siteName)
        } else {
            emptyList()
        }
        if (discoveredCatalogs.isNotEmpty()) {
            trace.add("解析出 ${discoveredCatalogs.size} 个可切换浏览目录")
        }

        // Step 2: Sniff <form>, <a>, inline <script>, and up to 2 external theme/search JS bundles
        val (htmlSpecs, scriptUrls) = if (homeHtml.isNotEmpty()) {
            extractHtmlSearchCandidatesWithScripts(homeHtml, effectiveHome)
        } else {
            emptyList<SearchDirSpec>() to emptyList()
        }
        val extraScriptSpecs = ArrayList<SearchDirSpec>()
        if (scriptUrls.isNotEmpty() && System.currentTimeMillis() < deadlineMs - 4_000L) {
            val jsPool = Executors.newFixedThreadPool(minOf(2, scriptUrls.size))
            try {
                val jsFuts = scriptUrls.map { jsUrl ->
                    jsPool.submit(Callable {
                        var jc: HttpURLConnection? = null
                        try {
                            val c = ProxyRouter.openConnection(URL(jsUrl), useProxy)
                            jc = c
                            c.requestMethod = "GET"
                            c.instanceFollowRedirects = true
                            c.connectTimeout = 2200
                            c.readTimeout = 2800
                            applyBrowserSearchHeaders(c, jsUrl, "$origin/", "*/*", gateCookie)
                            if (c.responseCode in 200..299) {
                                readBoundedDecoded(c.inputStream ?: return@Callable "", 260_000, c.contentType)
                            } else {
                                ""
                            }
                        } catch (_: Throwable) {
                            ""
                        } finally {
                            try { jc?.disconnect() } catch (_: Throwable) {}
                        }
                    })
                }
                for (f in jsFuts) {
                    val left = (deadlineMs - System.currentTimeMillis() - 2500L).coerceAtLeast(300L)
                    val jsBody = try { f.get(left, TimeUnit.MILLISECONDS) } catch (_: Throwable) { "" }
                    if (jsBody.isNotBlank()) {
                        extractJsSearchCandidates(jsBody, origin).take(4).forEach { (m, tpl) ->
                            val nt = tpl.replace("{q}", "{query}")
                            val isJson = nt.contains("api.php/provide/vod", ignoreCase = true) || nt.contains("ajax/suggest", ignoreCase = true)
                            extraScriptSpecs.add(SearchDirSpec(nt, m, if (isJson) "json" else "html", "wd", "外链JS·$m", "script"))
                        }
                    }
                }
            } finally {
                jsPool.shutdownNow()
            }
            if (extraScriptSpecs.isNotEmpty()) {
                trace.add("外链 JS 嗅探到 ${extraScriptSpecs.size} 个目录")
            }
        }
        if (htmlSpecs.isNotEmpty()) {
            trace.add("从首页嗅探到 ${htmlSpecs.size} 个候选目录")
        }

        val probeKeywords = pickSmartProbeKeywords(keyword, siteName, homeHtml)
        val probeKw = probeKeywords.firstOrNull().orEmpty().ifBlank { "爱" }
        val encodedKw = Uri.encode(probeKw)

        // Step 3: Build prioritized candidate queue
        val queue = ArrayList<SearchDirSpec>(16)
        val seenSpec = HashSet<String>()
        fun addSpec(spec: SearchDirSpec) {
            val clean = spec.template.trim()
            if (clean.isEmpty() || clean.contains("{slug}")) return
            val key = "${spec.method}:$clean"
            if (seenSpec.add(key)) queue.add(spec.copy(template = clean))
        }

        val cleanCachedCms = stripCmsQueryParam(cachedCmsApiUrl)
        if (cleanCachedCms.isNotEmpty()) {
            addSpec(SearchDirSpec("$cleanCachedCms?ac=detail&pg=1&wd={query}", "GET", "cms", "wd", "已存CMS接口", "cached"))
        }
        val cleanCustomTpl = normalizeCustomSearchTemplate(customSearchTemplate)
        if (cleanCustomTpl.isNotEmpty()) {
            addSpec(SearchDirSpec(cleanCustomTpl, "GET", "html", "wd", if (searchTemplateLocked) "已锁定目录" else "已存搜索目录", "cached"))
        }
        htmlSpecs.forEach { addSpec(it) }
        extraScriptSpecs.forEach { addSpec(it) }
        for (suffix in CMS_API_SUFFIXES) {
            addSpec(SearchDirSpec("$origin$suffix?ac=detail&pg=1&wd={query}", "GET", "cms", "wd", "标准CMS·$suffix", "cms"))
        }
        // High-coverage non-CMS VOD search templates (matches Web buildSearchCandidates)
        addSpec(SearchDirSpec("/search/{query}", "GET", "html", "q", "路径/search/{q}", "preset"))
        addSpec(SearchDirSpec("/vodsearch/{query}-------------.html", "GET", "html", "wd", "MacCMS伪静态", "preset"))
        addSpec(SearchDirSpec("/index.php/vod/search.html?wd={query}", "GET", "html", "wd", "MacCMS动态", "preset"))
        addSpec(SearchDirSpec("/search.html?wd={query}", "GET", "html", "wd", "通用search.html", "preset"))
        addSpec(SearchDirSpec("/search?wd={query}", "GET", "html", "wd", "通用/search?wd", "preset"))
        addSpec(SearchDirSpec("/search?q={query}", "GET", "html", "q", "通用/search?q", "preset"))
        addSpec(SearchDirSpec("/search?keyword={query}", "GET", "html", "keyword", "通用/search?keyword", "preset"))
        addSpec(SearchDirSpec("/search.php?searchword={query}", "GET", "html", "searchword", "海洋CMS", "preset"))
        addSpec(SearchDirSpec("/?s={query}", "GET", "html", "s", "WP/?s=", "preset"))
        addSpec(SearchDirSpec("/index.php/ajax/suggest?mid=1&wd={query}", "GET", "json", "wd", "联想AJAX", "preset"))

        val activeQueue = queue.take(14)
        val kwLower = probeKw.lowercase(Locale.US)
        val poolSize = minOf(4, maxOf(1, activeQueue.size))
        val pool = Executors.newFixedThreadPool(poolSize)
        val verifiedCount = java.util.concurrent.atomic.AtomicInteger(0)
        val resultsLock = Any()
        val evaluated = ArrayList<Pair<NativeSearchDirCandidate, List<NativeVodSearchItem>>>(activeQueue.size)

        try {
            val futures = activeQueue.map { spec ->
                pool.submit(Callable {
                    if (verifiedCount.get() >= 3 || System.currentTimeMillis() > deadlineMs) return@Callable
                    val st = System.currentTimeMillis()
                    val targetUrl = buildSearchRequestUrl(spec, origin, encodedKw)
                    if (targetUrl.isEmpty()) return@Callable
                    var conn: HttpURLConnection? = null
                    try {
                        val c = ProxyRouter.openConnection(URL(targetUrl), useProxy)
                        conn = c
                        c.requestMethod = spec.method
                        c.instanceFollowRedirects = true
                        c.connectTimeout = 2800
                        c.readTimeout = 3800
                        applyBrowserSearchHeaders(
                            conn = c,
                            targetUrl = targetUrl,
                            referer = effectiveHome.ifBlank { "$origin/" },
                            acceptHeader = if (spec.kind == "cms" || spec.kind == "json") {
                                "application/json,text/plain,*/*"
                            } else {
                                "text/html,application/xhtml+xml,application/json,*/*"
                            },
                            cookieOverride = gateCookie,
                            isAjax = spec.template.contains("ajax/", ignoreCase = true),
                        )
                        if (spec.method == "POST") {
                            c.doOutput = true
                            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                            val bodyStr = "${spec.paramName}=$encodedKw&wd=$encodedKw&q=$encodedKw&keyword=$encodedKw"
                            c.outputStream.use { it.write(bodyStr.toByteArray(Charsets.UTF_8)) }
                        }
                        val code = c.responseCode
                        val latency = (System.currentTimeMillis() - st).coerceAtLeast(0L)
                        if (code !in 200..299) {
                            if (code == 403 || code == 503) {
                                val errBody = readErrorBodyBounded(c)
                                if (looksLikeAntiBotBody(errBody)) {
                                    needsBrowserAuth = true
                                    markEphemeralHostSessionExpired(targetUrl)
                                }
                            }
                            synchronized(resultsLock) {
                                evaluated.add(
                                    NativeSearchDirCandidate(
                                        template = spec.template,
                                        method = spec.method,
                                        kind = spec.kind,
                                        label = spec.label,
                                        source = spec.source,
                                        ok = false,
                                        httpCode = code,
                                        latencyMs = latency,
                                        error = "HTTP $code",
                                    ) to emptyList()
                                )
                            }
                            return@Callable
                        }
                        var body = readBoundedDecoded(c.inputStream ?: return@Callable, 520_000, c.contentType)
                        val finalUrl = c.url?.toString() ?: targetUrl
                        if (looksLikeAntiBotBody(body)) {
                            needsBrowserAuth = true
                            synchronized(resultsLock) {
                                evaluated.add(
                                    NativeSearchDirCandidate(
                                        template = spec.template,
                                        method = spec.method,
                                        kind = spec.kind,
                                        label = spec.label,
                                        source = spec.source,
                                        ok = false,
                                        httpCode = code,
                                        latencyMs = latency,
                                        error = "触发人机验证",
                                    ) to emptyList()
                                )
                            }
                            return@Callable
                        }
                        if (targetUrl.contains("proxy.php", ignoreCase = true)) {
                            val (retriedBody, solved) = retryProxySearchWithMathCaptcha(targetUrl, body, origin, useProxy, gateCookie)
                            if (solved) body = retriedBody
                        }
                        val (parsedItems, engineTag) = evaluateSearchCandidateResponse(
                            spec = spec,
                            finalUrl = finalUrl,
                            body = body,
                            origin = origin,
                            siteName = siteName,
                            keyword = probeKw,
                        )
                        val matched = if (kwLower.isNotEmpty()) {
                            parsedItems.count { it.title.lowercase(Locale.US).contains(kwLower) }
                        } else {
                            parsedItems.size
                        }
                        val ok = parsedItems.isNotEmpty()
                        if (ok) verifiedCount.incrementAndGet()
                        val fullTemplate = if (spec.template.startsWith("http", ignoreCase = true)) {
                            spec.template
                        } else {
                            "$origin${spec.template}"
                        }
                        synchronized(resultsLock) {
                            evaluated.add(
                                NativeSearchDirCandidate(
                                    template = if (spec.kind == "cms") stripCmsQueryParam(fullTemplate) else fullTemplate,
                                    method = spec.method,
                                    kind = if (engineTag == "CMS" || engineTag == "XML") "cms" else spec.kind,
                                    label = spec.label,
                                    source = spec.source,
                                    ok = ok,
                                    httpCode = code,
                                    itemCount = parsedItems.size,
                                    matchedCount = matched,
                                    latencyMs = latency,
                                    engineTag = engineTag,
                                    error = if (ok) "" else "未解析到影片",
                                ) to parsedItems.take(maxItems.coerceIn(6, 30))
                            )
                        }
                    } catch (t: Throwable) {
                        val latency = (System.currentTimeMillis() - st).coerceAtLeast(0L)
                        synchronized(resultsLock) {
                            evaluated.add(
                                NativeSearchDirCandidate(
                                    template = spec.template,
                                    method = spec.method,
                                    kind = spec.kind,
                                    label = spec.label,
                                    source = spec.source,
                                    ok = false,
                                    latencyMs = latency,
                                    error = t.message?.take(36) ?: t.javaClass.simpleName,
                                ) to emptyList()
                            )
                        }
                    } finally {
                        try { conn?.disconnect() } catch (_: Throwable) {}
                    }
                })
            }
            for (fut in futures) {
                val left = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(100L)
                try {
                    fut.get(left, TimeUnit.MILLISECONDS)
                } catch (_: Throwable) {
                }
            }
        } finally {
            pool.shutdownNow()
        }

        val totalLatency = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
        val ranked = evaluated.sortedWith(
            compareByDescending<Pair<NativeSearchDirCandidate, List<NativeVodSearchItem>>> { it.first.ok }
                .thenByDescending { it.first.matchedCount > 0 }
                .thenByDescending { it.first.engineTag == "CMS" || it.first.engineTag == "XML" }
                .thenByDescending { it.first.source == "html-form" || it.first.source == "cached" }
                .thenByDescending { it.first.itemCount }
                .thenBy { it.first.latencyMs }
        )

        val winner = ranked.firstOrNull { it.first.ok }
        if (winner != null) {
            val winCand = winner.first
            val bestCms = if (winCand.kind == "cms" || winCand.engineTag == "CMS" || winCand.engineTag == "XML") {
                stripCmsQueryParam(winCand.template)
            } else {
                ""
            }
            val bestTpl = if (bestCms.isEmpty()) winCand.template else ""
            val summary = "${winCand.engineTag.ifBlank { "DIR" }} · 命中 ${winCand.itemCount} 部（关键词「$probeKw」· ${totalLatency}ms）"
            appendLog("INFO", "SNIFF_DIR", "${siteName.ifBlank { extractHost(base) }} 嗅探成功: ${winCand.template} ($summary)")
            return NativeSniffDirectoryResult(
                ok = true,
                message = summary,
                bestCmsApiUrl = bestCms,
                bestSearchTemplate = bestTpl,
                candidates = ranked.map { it.first }.take(8),
                items = winner.second,
                autoKeyword = probeKw,
                latencyMs = totalLatency,
                homepageReachable = homeReachable,
                homepageHttpCode = homeHttpCode,
                needsBrowserAuth = needsBrowserAuth,
                trace = trace,
                discoveredCatalogs = discoveredCatalogs,
            )
        }

        // If homepage itself had working <form>/<a> search hints but returned 0 hits for probeKw, still surface them!
        val formHints = htmlSpecs.filter { it.source == "html-form" || it.source == "html-link" }.map { sp ->
            val fullTpl = if (sp.template.startsWith("http", ignoreCase = true)) sp.template else "$origin${sp.template}"
            NativeSearchDirCandidate(
                template = fullTpl,
                method = sp.method,
                kind = sp.kind,
                label = "${sp.label}（待验证）",
                source = sp.source,
                ok = false,
            )
        }
        val mergedCandidates = (ranked.map { it.first }.filter { it.httpCode in 200..299 || it.httpCode == 403 } + formHints)
            .distinctBy { "${it.method}:${it.template}" }
            .take(6)

        val failMsg = when {
            needsBrowserAuth -> "站点触发人机验证（需打开内置浏览器过验证以保存 Cookie）"
            !homeReachable && homeHttpCode > 0 -> "站点返回 HTTP $homeHttpCode，共探测 ${evaluated.size} 个目录均未命中 (${totalLatency}ms)"
            !homeReachable -> "网络不可达或超时，共探测 ${evaluated.size} 个目录 (${totalLatency}ms)"
            else -> "站点可达 (HTTP $homeHttpCode)，已并发探测 ${evaluated.size} 个目录均未返回影片 (${totalLatency}ms)"
        }
        appendLog("WARN", "SNIFF_DIR", "${siteName.ifBlank { extractHost(base) }} $failMsg")
        return NativeSniffDirectoryResult(
            ok = false,
            message = failMsg,
            candidates = mergedCandidates,
            autoKeyword = probeKw,
            latencyMs = totalLatency,
            homepageReachable = homeReachable,
            homepageHttpCode = homeHttpCode,
            needsBrowserAuth = needsBrowserAuth,
            trace = trace,
            discoveredCatalogs = discoveredCatalogs,
        )
    }

    /**
     * Pure-native fast parallel AppleCMS / MacCMS / SSR / HTML VOD search & category browse routed via ProxyRouter.
     * - If a non-CMS search template is already cached, skips CMS guesses for instant results.
     * - Probes CMS candidates in parallel (~3s) and preserves saved host cookies unless anti-bot HTML is confirmed.
     */
    fun searchVodCatalog(
        siteName: String,
        rawBaseUrl: String,
        keyword: String,
        useProxy: Boolean,
        cachedCmsApiUrl: String = "",
        page: Int = 1,
        typeId: String = "",
        customSearchTemplate: String = "",
        homePageUrl: String = "",
        searchTemplateLocked: Boolean = false,
        dynamicPlayerEndpoint: String? = null,
        maxItems: Int = 40,
        browseCatalogUrl: String = "",
    ): NativeVodSearchResult {
        val safePage = page.coerceAtLeast(1)
        val safeLimit = maxItems.coerceIn(6, 48)
        val t0 = System.currentTimeMillis()
        val deadlineMs = t0 + 18_000L
        val origin = safeOriginOf(normalizeHttpUrlInput(rawBaseUrl))
        val effectiveReferer = normalizeHomePageUrl(homePageUrl, origin).ifBlank { "$origin/" }

        val cleanBrowseUrl = browseCatalogUrl.trim()
        if (cleanBrowseUrl.isNotEmpty()) {
            val catRes = searchVodHtmlOrSsrFallback(
                siteName = siteName,
                rawBaseUrl = rawBaseUrl,
                keyword = "",
                useProxy = useProxy,
                customSearchTemplate = customSearchTemplate,
                homePageUrl = homePageUrl,
                searchTemplateLocked = searchTemplateLocked,
                dynamicPlayerEndpoint = dynamicPlayerEndpoint,
                deadlineMs = deadlineMs,
                browseCatalogUrl = cleanBrowseUrl,
                page = safePage,
            )
            if (catRes.ok) return catRes
            return NativeVodSearchResult(
                ok = false,
                message = "目录加载失败：${catRes.message}",
                latencyMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                categories = catRes.categories,
                discoveredSearchTemplates = catRes.discoveredSearchTemplates,
            )
        }

        val normCustomTpl = normalizeCustomSearchTemplate(customSearchTemplate)
        // Fast path: if site already sniffed a non-CMS HTML/SSR search template and has NO CMS endpoint, go straight to it!
        val hasDirectHtmlTemplate = cachedCmsApiUrl.isBlank() &&
            (normCustomTpl.contains("{q}") || normCustomTpl.contains("{query}") || normCustomTpl.contains("{keyword}"))
        var fastHtmlErr = ""
        var fastHtmlCats: List<NativeVodCategory> = emptyList()
        var fastHtmlDirs: List<String> = emptyList()
        if (hasDirectHtmlTemplate && typeId.isBlank()) {
            val fastHtml = searchVodHtmlOrSsrFallback(
                siteName = siteName,
                rawBaseUrl = rawBaseUrl,
                keyword = keyword,
                useProxy = useProxy,
                customSearchTemplate = normCustomTpl,
                homePageUrl = homePageUrl,
                searchTemplateLocked = searchTemplateLocked,
                dynamicPlayerEndpoint = dynamicPlayerEndpoint,
                deadlineMs = deadlineMs,
                page = safePage,
            )
            if (fastHtml.ok) return fastHtml
            fastHtmlErr = fastHtml.message
            fastHtmlCats = fastHtml.categories
            fastHtmlDirs = fastHtml.discoveredSearchTemplates
            // Respect locked non-CMS search template: do not overwrite with misleading CMS HTTP 404
            if (searchTemplateLocked && fastHtmlErr.isNotBlank()) {
                appendLog("WARN", "HTML_VOD", "${siteName.ifBlank { extractHost(rawBaseUrl) }} 搜片失败：$fastHtmlErr")
                return NativeVodSearchResult(
                    ok = false,
                    message = "搜片失败：$fastHtmlErr",
                    latencyMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                    categories = fastHtmlCats,
                    discoveredSearchTemplates = fastHtmlDirs,
                )
            }
        }

        val candidates = buildVodSearchCandidates(rawBaseUrl, keyword, cachedCmsApiUrl, safePage, typeId)
        if (candidates.isEmpty() && !hasDirectHtmlTemplate) {
            return NativeVodSearchResult(ok = false, message = "无效的站点地址")
        }
        var lastErr = "未检测到兼容的 CMS JSON 接口"

        // Probe CMS endpoints in parallel (max 3 threads, tight timeout so fallback starts within ~3.5s)
        if (candidates.isNotEmpty()) {
            val cmsPool = Executors.newFixedThreadPool(minOf(3, candidates.size))
            val cmsWinner = java.util.concurrent.atomic.AtomicReference<NativeVodSearchResult?>(null)
            val errLock = Any()
            try {
                val cmsFuts = candidates.map { endpoint ->
                    cmsPool.submit(Callable {
                        if (cmsWinner.get() != null || System.currentTimeMillis() > deadlineMs) return@Callable
                        var conn: HttpURLConnection? = null
                        try {
                            conn = ProxyRouter.openConnection(URL(endpoint), useProxy)
                            conn.requestMethod = "GET"
                            conn.instanceFollowRedirects = true
                            conn.connectTimeout = 2600
                            conn.readTimeout = 3600
                            applyBrowserSearchHeaders(
                                conn = conn,
                                targetUrl = endpoint,
                                referer = effectiveReferer,
                                acceptHeader = "application/json,text/plain,*/*",
                            )
                            val code = conn.responseCode
                            if (code !in 200..299) {
                                if (code == 403 || code == 503) {
                                    val errBody = readErrorBodyBounded(conn)
                                    if (looksLikeAntiBotBody(errBody)) {
                                        markEphemeralHostSessionExpired(endpoint)
                                        synchronized(errLock) { lastErr = "站点开启人机验证 (HTTP $code)" }
                                    } else {
                                        synchronized(errLock) { lastErr = "CMS 接口返回 HTTP $code" }
                                    }
                                } else {
                                    synchronized(errLock) { lastErr = "CMS 接口返回 HTTP $code" }
                                }
                                return@Callable
                            }
                            val stream = conn.inputStream ?: return@Callable
                            val body = readBoundedDecoded(stream, 1_500_000, conn.contentType).trim()
                            if (body.startsWith("<")) {
                                val xmlItems = parseCmsXmlVodItems(body, siteName, rawBaseUrl)
                                if (xmlItems.isNotEmpty()) {
                                    val latency = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                                    appendLog("INFO", "CMS_XML", "${siteName.ifBlank { extractHost(rawBaseUrl) }} XML 命中 ${xmlItems.size} 部 (${latency}ms)")
                                    cmsWinner.compareAndSet(
                                        null,
                                        NativeVodSearchResult(
                                            ok = true,
                                            message = "CMS-XML 找到 ${xmlItems.size} 部 · ${latency}ms",
                                            endpointUrl = endpoint,
                                            latencyMs = latency,
                                            items = xmlItems,
                                            page = safePage,
                                            pageCount = 1,
                                            total = xmlItems.size,
                                        )
                                    )
                                } else {
                                    synchronized(errLock) { lastErr = "接口返回非标准 XML/HTML" }
                                }
                                return@Callable
                            }
                            if (!body.startsWith("{")) {
                                synchronized(errLock) { lastErr = "接口未返回 JSON 数据" }
                                return@Callable
                            }
                            val root = JSONObject(body)
                            val categories = parseVodCategories(root, siteName = siteName, mainUrl = rawBaseUrl)
                            val resPage = root.optString("page", "$safePage").trim().toIntOrNull()?.coerceAtLeast(1) ?: safePage
                            val resPageCount = root.optString("pagecount", "1").trim().toIntOrNull()?.coerceAtLeast(1) ?: 1
                            val listArr = root.optJSONArray("list") ?: JSONArray()
                            val limit = minOf(listArr.length(), safeLimit)
                            val items = ArrayList<NativeVodSearchItem>(limit)
                            for (i in 0 until limit) {
                                val obj = listArr.optJSONObject(i) ?: continue
                                val vodName = obj.optString("vod_name", "").trim()
                                if (vodName.isEmpty()) continue
                                val playLines = parseVodPlayLines(
                                    obj.optString("vod_play_from", ""),
                                    obj.optString("vod_play_url", ""),
                                )
                                val rawPlot = obj.optString("vod_content", "").ifBlank { obj.optString("vod_blurb", "") }
                                val cleanPlot = stripHtmlTagsCompact(rawPlot, 600)
                                val scoreStr = obj.optString("vod_douban_score", "")
                                    .ifBlank { obj.optString("vod_score", "") }
                                    .trim()
                                    .takeIf { it.isNotEmpty() && it != "0" && it != "0.0" } ?: ""
                                items.add(
                                    NativeVodSearchItem(
                                        id = obj.optString("vod_id", "$i"),
                                        title = vodName,
                                        posterUrl = resolveRelativeHttpUrl(rawBaseUrl, obj.optString("vod_pic", "").trim()),
                                        remarks = obj.optString("vod_remarks", "").trim(),
                                        typeName = obj.optString("type_name", "").trim(),
                                        year = obj.optString("vod_year", "").trim(),
                                        area = obj.optString("vod_area", "").trim(),
                                        playLines = playLines,
                                        sourceSiteName = siteName.ifBlank { extractHost(rawBaseUrl) },
                                        sourceBaseUrl = rawBaseUrl,
                                        score = scoreStr,
                                        director = obj.optString("vod_director", "").trim(),
                                        actors = obj.optString("vod_actor", "").trim(),
                                        plot = cleanPlot,
                                        detailUrl = "",
                                        engineTag = "CMS",
                                    )
                                )
                            }
                            val resTotal = root.optString("total", "${items.size}").trim().toIntOrNull()?.coerceAtLeast(items.size) ?: items.size
                            val latency = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                            val msg = if (items.isEmpty()) {
                                "未找到匹配影片"
                            } else if (resPageCount > 1) {
                                "第 $resPage/$resPageCount 页 · 本页 ${items.size} 部 · ${latency}ms"
                            } else {
                                "找到 ${items.size} 部 · ${latency}ms"
                            }
                            appendLog("INFO", "CMS_VOD", "${siteName.ifBlank { extractHost(rawBaseUrl) }} p$resPage/${resPageCount} 命中 ${items.size} 部 (${latency}ms)")
                            cmsWinner.compareAndSet(
                                null,
                                NativeVodSearchResult(
                                    ok = true,
                                    message = msg,
                                    endpointUrl = endpoint,
                                    latencyMs = latency,
                                    items = items,
                                    categories = categories,
                                    page = resPage,
                                    pageCount = resPageCount,
                                    total = resTotal,
                                )
                            )
                        } catch (t: Throwable) {
                            synchronized(errLock) { lastErr = t.message?.take(60) ?: t.javaClass.simpleName }
                        } finally {
                            try { conn?.disconnect() } catch (_: Throwable) {}
                        }
                    })
                }
                val cmsBudget = minOf(4_500L, (deadlineMs - System.currentTimeMillis()).coerceAtLeast(800L))
                val cmsEnd = System.currentTimeMillis() + cmsBudget
                for (f in cmsFuts) {
                    if (cmsWinner.get() != null) break
                    val left = (cmsEnd - System.currentTimeMillis()).coerceAtLeast(100L)
                    try { f.get(left, TimeUnit.MILLISECONDS) } catch (_: Throwable) {}
                }
            } finally {
                cmsPool.shutdownNow()
            }
            val hit = cmsWinner.get()
            if (hit != null) return hit
        }

        // Fallback: Non-CMS SSR Hydration & HTML rule search engine (parallel + homepage form sniff + WebView render)
        var fallbackMsg = fastHtmlErr
        var fallbackCats = fastHtmlCats
        var fallbackDirs = fastHtmlDirs
        if (!hasDirectHtmlTemplate && typeId.isBlank() && System.currentTimeMillis() <= deadlineMs) {
            val htmlFallback = searchVodHtmlOrSsrFallback(
                siteName = siteName,
                rawBaseUrl = rawBaseUrl,
                keyword = keyword,
                useProxy = useProxy,
                customSearchTemplate = normCustomTpl,
                homePageUrl = homePageUrl,
                searchTemplateLocked = searchTemplateLocked,
                dynamicPlayerEndpoint = dynamicPlayerEndpoint,
                deadlineMs = deadlineMs,
                page = safePage,
            )
            if (htmlFallback.ok && (htmlFallback.items.isNotEmpty() || htmlFallback.searchTemplateUrl.isNotBlank() || htmlFallback.endpointUrl.isNotBlank())) {
                return htmlFallback
            }
            fallbackMsg = htmlFallback.message
            if (htmlFallback.categories.isNotEmpty()) fallbackCats = htmlFallback.categories
            if (htmlFallback.discoveredSearchTemplates.isNotEmpty()) fallbackDirs = htmlFallback.discoveredSearchTemplates
        }
        val finalReason = fallbackMsg.ifBlank { lastErr }
        appendLog("WARN", "CMS_VOD", "${siteName.ifBlank { extractHost(rawBaseUrl) }} 搜片失败：$finalReason")
        return NativeVodSearchResult(
            ok = false,
            message = "搜片失败：$finalReason",
            latencyMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
            categories = fallbackCats,
            discoveredSearchTemplates = fallbackDirs,
        )
    }

    /**
     * Searches up to 12 enabled sites in parallel using a bounded 4-thread pool.
     * Direct-stream hits are sorted first; returns newly discovered CMS API endpoints for auto-caching.
     */
    fun searchVodAcrossSites(
        sites: List<NativeSiteItem>,
        keyword: String,
        globalProxyEnabled: Boolean,
    ): NativeAggregateSearchResult {
        val targets = sites.filter { it.enabled && it.baseUrl.isNotBlank() }.take(12)
        if (targets.isEmpty()) {
            return NativeAggregateSearchResult(
                ok = false,
                message = "当前仓库没有可搜索的启用站点",
            )
        }
        val t0 = System.currentTimeMillis()
        val directItems = ArrayList<NativeVodSearchItem>()
        val otherItems = ArrayList<NativeVodSearchItem>()
        val discovered = LinkedHashMap<String, String>()
        var hitSites = 0

        fun collectResult(site: NativeSiteItem, res: NativeVodSearchResult) {
            if (!res.ok) return
            if (res.endpointUrl.isNotBlank() && res.endpointUrl != site.cmsApiUrl) {
                discovered[site.id] = res.endpointUrl
            }
            if (res.items.isNotEmpty()) {
                hitSites++
                val capPerSite = minOf(res.items.size, 8)
                for (i in 0 until capPerSite) {
                    val vod = res.items[i]
                    if (vod.playLines.any { it.hasDirectStream }) {
                        directItems.add(vod)
                    } else {
                        otherItems.add(vod)
                    }
                }
            }
        }

        if (targets.size == 1) {
            val site = targets[0]
            try {
                val res = searchVodCatalog(
                    siteName = site.name,
                    rawBaseUrl = site.baseUrl,
                    keyword = keyword,
                    useProxy = site.useProxy || globalProxyEnabled,
                    cachedCmsApiUrl = site.cmsApiUrl,
                    customSearchTemplate = site.searchUrlTemplate,
                    homePageUrl = site.homePageUrl,
                    searchTemplateLocked = site.searchTemplateLocked,
                    dynamicPlayerEndpoint = site.dynamicPlayerEndpoint,
                )
                collectResult(site, res)
            } catch (_: Throwable) {
            }
        } else {
            val poolSize = minOf(4, targets.size)
            val executor = Executors.newFixedThreadPool(poolSize)
            try {
                val futures = targets.map { site ->
                    site to executor.submit(Callable {
                        searchVodCatalog(
                            siteName = site.name,
                            rawBaseUrl = site.baseUrl,
                            keyword = keyword,
                            useProxy = site.useProxy || globalProxyEnabled,
                            cachedCmsApiUrl = site.cmsApiUrl,
                            customSearchTemplate = site.searchUrlTemplate,
                            homePageUrl = site.homePageUrl,
                            searchTemplateLocked = site.searchTemplateLocked,
                            dynamicPlayerEndpoint = site.dynamicPlayerEndpoint,
                        )
                    })
                }
                for ((site, future) in futures) {
                    try {
                        collectResult(site, future.get(12L, TimeUnit.SECONDS))
                    } catch (_: Throwable) {
                        // Skip timed-out or failing site cleanly without failing the whole batch.
                    }
                }
            } finally {
                executor.shutdownNow()
            }
        }

        val merged = ArrayList<NativeVodSearchItem>(directItems.size + otherItems.size)
        merged.addAll(directItems)
        merged.addAll(otherItems)
        val latency = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
        val ok = merged.isNotEmpty()
        val msg = if (ok) {
            "命中 ${merged.size} 部 · 来自 $hitSites/${targets.size} 站 · ${latency}ms"
        } else {
            "已并发检索 ${targets.size} 站（${latency}ms），未找到匹配影片"
        }
        appendLog(if (ok) "INFO" else "WARN", "AGG_SEARCH", msg)
        return NativeAggregateSearchResult(
            ok = ok,
            message = msg,
            latencyMs = latency,
            searchedSiteCount = targets.size,
            hitSiteCount = hitSites,
            items = merged,
            discoveredEndpoints = discovered,
        )
    }

    private fun readBoundedUtf8(stream: java.io.InputStream, maxChars: Int): String {
        return readBoundedDecoded(stream, maxChars * 3, "charset=utf-8")
    }

    private val HEADER_CHARSET_RE = Regex("charset\\s*=\\s*['\"]?([a-zA-Z0-9_\\-]+)", RegexOption.IGNORE_CASE)
    private val META_CHARSET_RE = Regex("<meta[^>]+(?:charset\\s*=\\s*['\"]?([a-zA-Z0-9_\\-]+)|content\\s*=\\s*['\"][^'\"]*charset=([a-zA-Z0-9_\\-]+))", RegexOption.IGNORE_CASE)

    /** Resolves supported legacy Asian/Unicode charsets safely, defaulting to UTF-8. */
    private fun resolveSupportedCharset(rawName: String?): java.nio.charset.Charset {
        val norm = rawName?.trim()?.lowercase(Locale.US).orEmpty()
        val mapped = when (norm) {
            "gbk", "gb2312", "gb18030", "x-gbk", "cp936" -> "GB18030"
            "big5", "big5-hkscs", "x-big5", "cp950" -> "Big5"
            "shift_jis", "shift-jis", "sjis", "ms932", "cp932", "windows-31j" -> "Shift_JIS"
            "euc-kr", "euc_kr", "ks_c_5601-1987", "cp949" -> "EUC-KR"
            "euc-jp", "euc_jp" -> "EUC-JP"
            "utf8", "utf-8" -> "UTF-8"
            else -> return Charsets.UTF_8
        }
        return try {
            java.nio.charset.Charset.forName(mapped)
        } catch (_: Throwable) {
            Charsets.UTF_8
        }
    }

    /**
     * Reads up to maxBytes and auto-decodes using HTTP Content-Type charset or HTML <meta charset>,
     * seamlessly supporting GBK/GB2312/Big5/Shift_JIS/EUC-KR/EUC-JP legacy sites with UTF-8 fallback.
     */
    fun readBoundedDecoded(
        stream: java.io.InputStream,
        maxBytes: Int,
        contentTypeHeader: String? = null,
    ): String {
        val safeMax = maxBytes.coerceIn(1024, 4 * 1024 * 1024)
        val rawBytes = stream.use { input ->
            val baos = java.io.ByteArrayOutputStream(minOf(16_384, safeMax))
            val buf = ByteArray(8192)
            var total = 0
            while (total < safeMax) {
                val n = input.read(buf, 0, minOf(buf.size, safeMax - total))
                if (n == -1) break
                baos.write(buf, 0, n)
                total += n
            }
            baos.toByteArray()
        }
        if (rawBytes.isEmpty()) return ""
        val headerCharset = contentTypeHeader?.let { HEADER_CHARSET_RE.find(it)?.groupValues?.getOrNull(1) }
        val sniffCharset = if (headerCharset.isNullOrBlank()) {
            val headLen = minOf(rawBytes.size, 2048)
            val asciiHead = String(rawBytes, 0, headLen, Charsets.ISO_8859_1)
            val m = META_CHARSET_RE.find(asciiHead)
            m?.groupValues?.getOrNull(1)?.ifBlank { m.groupValues.getOrNull(2).orEmpty() }
        } else {
            null
        }
        val chosen = resolveSupportedCharset(headerCharset ?: sniffCharset)
        return String(rawBytes, chosen)
    }

    /** Suggests a valid GitHub repository slug from a workspace label and category. */
    fun suggestGithubRepoName(label: String, category: String = ""): String {
        val combined = "$label $category".trim().lowercase(Locale.US)
        val mapped = when {
            combined.contains("动漫") || combined.contains("番剧") || combined.contains("anime") -> "anime"
            combined.contains("短剧") || combined.contains("short") -> "short-drama"
            combined.contains("综艺") || combined.contains("variety") -> "variety"
            combined.contains("纪录") || combined.contains("doc") -> "documentary"
            combined.contains("欧美") || combined.contains("美剧") -> "western"
            combined.contains("日剧") || combined.contains("韩剧") || combined.contains("亚太") -> "asia-drama"
            else -> ""
        }
        val asciiSlug = label.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(28)
        val core = asciiSlug.ifBlank { mapped }.ifBlank { "custom" }
        return "cloudstream-$core-repo"
    }

    /** Validates repo.json and enabled site entries before publishing to GitHub. */
    fun validateCloudStreamRepo(workspace: NativeWorkspaceItem): List<Pair<String, String>> {
        val issues = ArrayList<Pair<String, String>>()
        val cfg = workspace.config
        val repoName = cfg.optString("name", workspace.label).trim()
        if (repoName.isEmpty()) {
            issues.add("error" to "仓库名称不能为空")
        }
        val manifestVer = cfg.optInt("manifestVersion", 1)
        if (manifestVer != 1) {
            issues.add("error" to "CloudStream 要求 manifestVersion 必须为 1（当前：$manifestVer）")
        }
        val rawBase = cfg.optString(
            "baseRawUrl",
            "https://raw.githubusercontent.com/your-username/${workspace.githubRepoName}/builds",
        ).trim()
        if (!(rawBase.startsWith("http://", true) || rawBase.startsWith("https://", true))) {
            issues.add("error" to "pluginLists 基础地址无效：$rawBase")
        } else if (rawBase.contains("your-username")) {
            issues.add("warn" to "订阅地址仍使用占位用户名 your-username，发布后将自动替换为真实地址")
        }
        val enabledSites = workspace.sites.filter { it.enabled }
        if (enabledSites.isEmpty()) {
            issues.add("warn" to "当前仓库没有已启用的站点，plugins.json 将为空数组")
        }
        val invalidUrlCount = enabledSites.count { s ->
            val u = s.baseUrl.trim()
            !(u.startsWith("http://", true) || u.startsWith("https://", true))
        }
        if (invalidUrlCount > 0) {
            issues.add("error" to "有 $invalidUrlCount 个启用站点缺少有效的 http/https 基础地址")
        }
        val unverifiedCount = enabledSites.count { !it.playableVerified }
        if (unverifiedCount > 0) {
            issues.add("warn" to "有 $unverifiedCount 个启用站点尚未通过正片真播验证")
        }
        return issues
    }

    /** Splits batch URL input into valid deduplicated URLs, duplicate count, and invalid tokens. */
    fun parseUrlBatch(rawInput: String): Triple<List<String>, Int, List<String>> {
        val tokens = rawInput.split(Regex("[\\s,;，；\\n\\r]+"))
            .map { it.trim().trimEnd(')', ']', '>', '"', '\'') }
            .filter { it.isNotEmpty() }
        val valid = ArrayList<String>()
        val seen = HashSet<String>()
        val invalid = ArrayList<String>()
        var dupCount = 0
        for (tok in tokens) {
            val normalized = when {
                tok.startsWith("http://", true) || tok.startsWith("https://", true) -> tok
                Regex("^[a-zA-Z0-9-]+(?:\\.[a-zA-Z0-9-]+)+(?:/.*)?$").matches(tok) -> "https://$tok"
                else -> ""
            }
            if (normalized.isEmpty()) {
                invalid.add(tok.take(60))
                continue
            }
            val okUrl = try {
                val u = URL(normalized)
                u.host.isNotBlank() && u.host.contains('.')
            } catch (_: Throwable) {
                false
            }
            if (!okUrl) {
                invalid.add(tok.take(60))
                continue
            }
            val key = normalized.lowercase(Locale.US).trimEnd('/')
            if (seen.add(key)) {
                valid.add(normalized)
            } else {
                dupCount++
            }
        }
        return Triple(valid, dupCount, invalid)
    }

    /** Deduplicates watch-history entries belonging to the same series, keeping the newest entry. */
    fun dedupeSeriesHistoryItems(items: List<NativeWatchHistoryItem>): List<NativeWatchHistoryItem> {
        if (items.size <= 1) return items
        val bestBySeries = LinkedHashMap<String, NativeWatchHistoryItem>(items.size)
        for (item in items) {
            val host = extractHost(item.detailUrl.ifBlank { item.pageUrl }).lowercase(Locale.US)
            val cleanBase = item.title
                .replace(Regex("\\s*[·•\\-—|｜]\\s*(?:第\\s*\\d+\\s*[集话期卷]|EP?\\s*\\d+|OVA|SP|正片|HD|BD).*$", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s+第\\s*\\d+\\s*[集话期卷].*$"), "")
                .trim()
                .lowercase(Locale.US)
            val seriesKey = if (cleanBase.isNotEmpty()) "$host::$cleanBase" else item.key
            val prev = bestBySeries[seriesKey]
            if (prev == null || item.updatedAtMs > prev.updatedAtMs) {
                bestBySeries[seriesKey] = item
            }
        }
        return bestBySeries.values.toList()
    }

    /**
     * Picks recovery phase for resuming playback:
     * - "direct_reuse": healthy non-ad stream still fresh
     * - "detail_refetch": missing/stale URL with valid detail webpage
     * - "silent_sniff": ad/preview, challenge-gated, or expired browser-sniffed link
     */
    fun chooseFastRecoveryPhase(item: NativeWatchHistoryItem): String {
        val url = item.streamUrl.trim()
        if (item.rawJson.optBoolean("requiresChallenge", false)) return "silent_sniff"
        if (url.isNotEmpty() && isLikelyAdOrPreviewStreamUrl(url)) return "silent_sniff"
        val method = item.rawJson.optString("captureMethod", "")
        if (Regex("browser|sniff|webview", RegexOption.IGNORE_CASE).containsMatchIn(method)) {
            val ageMs = System.currentTimeMillis() - item.updatedAtMs
            if (item.updatedAtMs > 0L && ageMs > 25L * 60L * 1000L) return "silent_sniff"
        }
        if (url.isEmpty() || !(url.startsWith("http://", true) || url.startsWith("https://", true))) {
            return if (!getResumeTargetPageUrl(item).isNullOrBlank()) "detail_refetch" else "silent_sniff"
        }
        return "direct_reuse"
    }

    private fun normalizeRepoSlug(rawRepo: String): String {
        val slug = rawRepo.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .trim('/')
            .removeSuffix(".git")
        return if (REPO_SLUG_REGEX.matches(slug)) slug else ""
    }

    fun getGitHubSyncConfig(context: Context): NativeGitHubSyncConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
        val savedRepo = prefs.getString(KEY_GH_SYNC_REPO, "") ?: ""
        val fallbackRepo = if (savedRepo.isBlank()) (prefs.getString(KEY_UPDATE_REPO, "") ?: "") else savedRepo
        return NativeGitHubSyncConfig(
            token = prefs.getString(KEY_GH_TOKEN, "") ?: "",
            repoSlug = fallbackRepo,
            branch = (prefs.getString(KEY_GH_SYNC_BRANCH, "main") ?: "main").ifBlank { "main" },
            lastCloudSyncMs = prefs.getLong(KEY_GH_LAST_CLOUD_SYNC, 0L),
        )
    }

    fun saveGitHubSyncConfig(
        context: Context,
        rawToken: String,
        rawRepoSlug: String,
        rawBranch: String,
    ): NativeGitHubSyncConfig {
        val cleanToken = rawToken.trim()
        val cleanRepo = rawRepoSlug.trim()
        val cleanBranch = rawBranch.trim().ifBlank { "main" }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_GH_TOKEN, cleanToken)
            .putString(KEY_GH_SYNC_REPO, cleanRepo)
            .putString(KEY_GH_SYNC_BRANCH, cleanBranch)
            .apply()
        return NativeGitHubSyncConfig(
            token = cleanToken,
            repoSlug = cleanRepo,
            branch = cleanBranch,
            lastCloudSyncMs = prefs.getLong(KEY_GH_LAST_CLOUD_SYNC, 0L),
        )
    }

    fun clearGitHubToken(context: Context): NativeGitHubSyncConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_GH_TOKEN).apply()
        NativeGitHubDirectPublisherEngine.clearSessionToken(context)
        return getGitHubSyncConfig(context)
    }

    @JvmStatic
    fun isPreferNativeStart(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_PREFER_NATIVE_START, false)
    }

    @JvmStatic
    fun setPreferNativeStart(context: Context, enabled: Boolean): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_PREFER_NATIVE_START, enabled).apply()
        return enabled
    }

    fun getPlayerPrefs(context: Context): NativePlayerPrefs {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PLAYER_SUBTITLE_PREFS, "") ?: ""
        if (raw.isBlank()) return NativePlayerPrefs()
        return try {
            val obj = JSONObject(raw)
            val mode = obj.optString("subtitleMode", "bilingual").let {
                if (it == "bilingual" || it == "zh" || it == "ja") it else "bilingual"
            }
            val size = obj.optString("subtitleFontSize", "md").let {
                if (it == "sm" || it == "md" || it == "lg") it else "md"
            }
            val rawSpeed = obj.optDouble("playbackSpeed", 1.0).toFloat()
            val safeSpeed = if (rawSpeed.isFinite()) rawSpeed.coerceIn(0.5f, 2.0f) else 1.0f
            val safeAspect = obj.optString("aspectMode", "fit").let {
                if (it == "fit" || it == "fill" || it == "16:9" || it == "4:3") it else "fit"
            }
            val safeIntroSkip = obj.optInt("introSkipSec", 85).coerceIn(15, 300)
            val safeEnginePref = LiveSubtitleEngine.normalizeEnginePreference(
                obj.optString("enginePref", LiveSubtitleEngine.PREF_AUTO)
            )
            val safeCloudProvider = LiveSubtitleEngine.normalizeCloudProvider(
                obj.optString("cloudProvider", LiveSubtitleEngine.CLOUD_PROVIDER_FREE)
            )
            val safeCloudEndpoint = obj.optString("cloudEndpoint", "").trim().trimEnd('/')
            val safeTinyDecode = TinyAsrLocalRecognizer.normalizeDecodeMode(
                obj.optString("tinyAsrDecodeMode", TinyAsrLocalRecognizer.DECODE_ACCURATE)
            )
            val safeAsrUseItn = obj.optBoolean("asrUseItn", false)
            val safeAsrThreads = obj.optInt("asrThreads", 0).coerceIn(0, 6)
            val safeChunkMs = LiveSubtitleEngine.clampStreamingChunkMs(obj.optInt("streamingChunkMs", 900))
            val safeOverlapMs = LiveSubtitleEngine.clampStreamingOverlapMs(obj.optInt("streamingOverlapMs", 320))
            val safePrecision = SherpaLocalRecognizer.normalizePrecision(
                obj.optString("precision", SherpaLocalRecognizer.PRECISION_INT8)
            )
            val safeOpenAsrQuant = OpenAsrLocalRecognizer.normalizeQuant(
                obj.optString("openAsrQuant", OpenAsrLocalRecognizer.QUANT_Q4_K)
            )
            val safeSyncStrategy = LiveSubtitleEngine.normalizeSyncStrategy(
                obj.optString("syncStrategy", LiveSubtitleEngine.SYNC_STRATEGY_AUTO)
            )
            NativePlayerPrefs(
                subtitleEnabled = obj.optBoolean("subtitleEnabled", false),
                subtitleMode = mode,
                subtitleFontSize = size,
                karaokeEnabled = obj.optBoolean("karaokeEnabled", true),
                localModel = obj.optString("localModel", "").trim(),
                asrLanguage = obj.optString("asrLanguage", "ja").trim().ifBlank { "ja" },
                vadMode = obj.optString("vadMode", "standard").trim().ifBlank { "standard" },
                syncOffsetMs = obj.optInt("syncOffsetMs", 0).coerceIn(-2000, 2000),
                playbackSpeed = safeSpeed,
                aspectMode = safeAspect,
                introSkipSec = safeIntroSkip,
                enginePref = safeEnginePref,
                cloudProvider = safeCloudProvider,
                cloudEndpoint = safeCloudEndpoint,
                tinyAsrDecodeMode = safeTinyDecode,
                asrUseItn = safeAsrUseItn,
                asrThreads = safeAsrThreads,
                streamingChunkMs = safeChunkMs,
                streamingOverlapMs = safeOverlapMs,
                precision = safePrecision,
                openAsrQuant = safeOpenAsrQuant,
                syncStrategy = safeSyncStrategy,
            )
        } catch (_: Exception) {
            NativePlayerPrefs()
        }
    }

    fun savePlayerPrefs(context: Context, playerPrefs: NativePlayerPrefs): NativePlayerPrefs {
        val safeMode = if (playerPrefs.subtitleMode == "bilingual" || playerPrefs.subtitleMode == "zh" || playerPrefs.subtitleMode == "ja") {
            playerPrefs.subtitleMode
        } else {
            "bilingual"
        }
        val safeSize = if (playerPrefs.subtitleFontSize == "sm" || playerPrefs.subtitleFontSize == "md" || playerPrefs.subtitleFontSize == "lg") {
            playerPrefs.subtitleFontSize
        } else {
            "md"
        }
        val safeOffset = playerPrefs.syncOffsetMs.coerceIn(-2000, 2000)
        val safeSpeed = if (playerPrefs.playbackSpeed.isFinite()) {
            playerPrefs.playbackSpeed.coerceIn(0.5f, 2.0f)
        } else {
            1.0f
        }
        val safeAspect = if (playerPrefs.aspectMode == "fit" || playerPrefs.aspectMode == "fill" || playerPrefs.aspectMode == "16:9" || playerPrefs.aspectMode == "4:3") {
            playerPrefs.aspectMode
        } else {
            "fit"
        }
        val safeIntroSkip = playerPrefs.introSkipSec.coerceIn(15, 300)
        val safeEnginePref = LiveSubtitleEngine.normalizeEnginePreference(playerPrefs.enginePref)
        val safeCloudProvider = LiveSubtitleEngine.normalizeCloudProvider(playerPrefs.cloudProvider)
        val safeCloudEndpoint = playerPrefs.cloudEndpoint.trim().trimEnd('/')
        val safeTinyDecode = TinyAsrLocalRecognizer.normalizeDecodeMode(playerPrefs.tinyAsrDecodeMode)
        val safeAsrThreads = playerPrefs.asrThreads.coerceIn(0, 6)
        val safeChunkMs = LiveSubtitleEngine.clampStreamingChunkMs(playerPrefs.streamingChunkMs)
        val safeOverlapMs = LiveSubtitleEngine.clampStreamingOverlapMs(playerPrefs.streamingOverlapMs)
        val safePrecision = SherpaLocalRecognizer.normalizePrecision(playerPrefs.precision)
        val safeOpenAsrQuant = OpenAsrLocalRecognizer.normalizeQuant(playerPrefs.openAsrQuant)
        val safeSyncStrategy = LiveSubtitleEngine.normalizeSyncStrategy(playerPrefs.syncStrategy)
        val clean = NativePlayerPrefs(
            subtitleEnabled = playerPrefs.subtitleEnabled,
            subtitleMode = safeMode,
            subtitleFontSize = safeSize,
            karaokeEnabled = playerPrefs.karaokeEnabled,
            localModel = playerPrefs.localModel.trim(),
            asrLanguage = playerPrefs.asrLanguage.trim().ifBlank { "ja" },
            vadMode = playerPrefs.vadMode.trim().ifBlank { "standard" },
            syncOffsetMs = safeOffset,
            playbackSpeed = safeSpeed,
            aspectMode = safeAspect,
            introSkipSec = safeIntroSkip,
            enginePref = safeEnginePref,
            cloudProvider = safeCloudProvider,
            cloudEndpoint = safeCloudEndpoint,
            tinyAsrDecodeMode = safeTinyDecode,
            asrUseItn = playerPrefs.asrUseItn,
            asrThreads = safeAsrThreads,
            streamingChunkMs = safeChunkMs,
            streamingOverlapMs = safeOverlapMs,
            precision = safePrecision,
            openAsrQuant = safeOpenAsrQuant,
            syncStrategy = safeSyncStrategy,
        )
        try {
            val obj = JSONObject()
                .put("subtitleEnabled", clean.subtitleEnabled)
                .put("subtitleMode", clean.subtitleMode)
                .put("subtitleFontSize", clean.subtitleFontSize)
                .put("karaokeEnabled", clean.karaokeEnabled)
                .put("localModel", clean.localModel)
                .put("asrLanguage", clean.asrLanguage)
                .put("vadMode", clean.vadMode)
                .put("syncOffsetMs", clean.syncOffsetMs)
                .put("playbackSpeed", clean.playbackSpeed.toDouble())
                .put("aspectMode", clean.aspectMode)
                .put("introSkipSec", clean.introSkipSec)
                .put("enginePref", clean.enginePref)
                .put("cloudProvider", clean.cloudProvider)
                .put("cloudEndpoint", clean.cloudEndpoint)
                .put("tinyAsrDecodeMode", clean.tinyAsrDecodeMode)
                .put("asrUseItn", clean.asrUseItn)
                .put("asrThreads", clean.asrThreads)
                .put("streamingChunkMs", clean.streamingChunkMs)
                .put("streamingOverlapMs", clean.streamingOverlapMs)
                .put("precision", clean.precision)
                .put("openAsrQuant", clean.openAsrQuant)
                .put("syncStrategy", clean.syncStrategy)
            context.applicationContext
                .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PLAYER_SUBTITLE_PREFS, obj.toString())
                .apply()
        } catch (_: Exception) {
        }
        return clean
    }

    fun getSearchPageSize(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_SEARCH_PAGE_SIZE, 24).coerceIn(6, 48)
    }

    fun saveSearchPageSize(context: Context, rawSize: Int): Int {
        val safe = rawSize.coerceIn(6, 48)
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SEARCH_PAGE_SIZE, safe)
            .apply()
        return safe
    }

    /** Valid values: "single_wide" | "double_grid" | "compact_list". Default: "double_grid". */
    fun getVodLayoutMode(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_VOD_LAYOUT_MODE, "double_grid") ?: "double_grid"
        return when (raw) {
            "single_wide", "double_grid", "compact_list" -> raw
            else -> "double_grid"
        }
    }

    fun saveVodLayoutMode(context: Context, mode: String): String {
        val safe = when (mode) {
            "single_wide", "double_grid", "compact_list" -> mode
            else -> "double_grid"
        }
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_VOD_LAYOUT_MODE, safe)
            .apply()
        return safe
    }

    /** Stable normalized favorite key shared between VOD catalog and watch history entries. */
    fun resolveFavoriteKey(title: String, siteName: String, vodId: String = ""): String {
        val cleanTitle = title.trim().substringBefore(" · ").trim().lowercase(Locale.US)
        val cleanSite = siteName.trim().lowercase(Locale.US)
        val cleanId = vodId.trim()
        return if (cleanId.isNotEmpty() && cleanSite.isNotEmpty()) {
            "vod:$cleanSite:$cleanId"
        } else {
            "title:$cleanSite:$cleanTitle"
        }
    }

    private fun parseFavoriteItem(obj: JSONObject): NativeFavoriteItem? {
        val key = obj.optString("key", "").trim()
        val title = obj.optString("title", "").trim()
        if (key.isEmpty() || title.isEmpty()) return null
        val siteName = obj.optString("siteName", "").trim()
        val typeName = obj.optString("typeName", "").trim()
        val remarks = obj.optString("remarks", "").trim()
        val year = obj.optString("year", "").trim()
        return NativeFavoriteItem(
            key = key,
            title = title,
            posterUrl = obj.optString("posterUrl", "").trim(),
            siteName = siteName,
            baseUrl = obj.optString("baseUrl", "").trim(),
            vodId = obj.optString("vodId", "").trim(),
            remarks = remarks,
            typeName = typeName,
            year = year,
            streamUrl = obj.optString("streamUrl", "").trim(),
            episodeLabel = obj.optString("episodeLabel", "").trim(),
            isHls = obj.optBoolean("isHls", false),
            useProxy = obj.optBoolean("useProxy", false),
            playlistJson = obj.optString("playlistJson", ""),
            episodeCount = obj.optInt("episodeCount", 0).coerceAtLeast(0),
            addedAtMs = obj.optLong("addedAtMs", 0L).coerceAtLeast(0L),
            searchBlob = "$title $siteName $typeName $remarks $year".lowercase(Locale.US),
        )
    }

    private fun persistFavoritesLocked(context: Context, list: List<NativeFavoriteItem>) {
        val trimmed = if (list.size > MAX_FAVORITES) list.take(MAX_FAVORITES) else list
        val arr = JSONArray()
        for (f in trimmed) {
            arr.put(
                JSONObject().apply {
                    put("key", f.key)
                    put("title", f.title)
                    put("posterUrl", f.posterUrl)
                    put("siteName", f.siteName)
                    put("baseUrl", f.baseUrl)
                    put("vodId", f.vodId)
                    put("remarks", f.remarks)
                    put("typeName", f.typeName)
                    put("year", f.year)
                    put("streamUrl", f.streamUrl)
                    put("episodeLabel", f.episodeLabel)
                    put("isHls", f.isHls)
                    put("useProxy", f.useProxy)
                    put("playlistJson", f.playlistJson)
                    put("episodeCount", f.episodeCount)
                    put("addedAtMs", f.addedAtMs)
                }
            )
        }
        writeText(File(dir(context), FILE_FAVORITES), arr.toString())
        cachedFavorites = trimmed
    }

    fun getFavorites(context: Context): List<NativeFavoriteItem> {
        cachedFavorites?.let { return it }
        synchronized(ioLock) {
            cachedFavorites?.let { return it }
            val raw = readText(File(dir(context), FILE_FAVORITES))
            if (raw.isNullOrBlank()) {
                cachedFavorites = emptyList()
                return emptyList()
            }
            val parsed = try {
                val arr = JSONArray(raw)
                val out = ArrayList<NativeFavoriteItem>(minOf(arr.length(), MAX_FAVORITES))
                val seen = HashSet<String>(arr.length())
                for (i in 0 until arr.length()) {
                    if (out.size >= MAX_FAVORITES) break
                    val obj = arr.optJSONObject(i) ?: continue
                    val item = parseFavoriteItem(obj) ?: continue
                    if (seen.add(item.key)) out.add(item)
                }
                out
            } catch (_: Throwable) {
                emptyList()
            }
            cachedFavorites = parsed
            return parsed
        }
    }

    fun toggleFavoriteFromVod(
        context: Context,
        vod: NativeVodSearchItem,
        episodes: List<NativeVodEpisode>,
        useProxy: Boolean,
    ): Pair<Boolean, List<NativeFavoriteItem>> {
        val key = resolveFavoriteKey(vod.title, vod.sourceSiteName, vod.id)
        val altTitleKey = resolveFavoriteKey(vod.title, vod.sourceSiteName)
        synchronized(ioLock) {
            val cur = getFavorites(context)
            val exists = cur.any { it.key == key || it.key == altTitleKey }
            if (exists) {
                val next = cur.filterNot { it.key == key || it.key == altTitleKey }
                persistFavoritesLocked(context, next)
                appendLog("INFO", "FAV", "取消收藏：${vod.title}")
                return false to next
            }
            val firstEp = episodes.firstOrNull()
            val playlistJson = if (episodes.size > 1) buildPlaylistJson(episodes) else ""
            val item = NativeFavoriteItem(
                key = key,
                title = vod.title.trim(),
                posterUrl = vod.posterUrl.trim(),
                siteName = vod.sourceSiteName.trim(),
                baseUrl = vod.sourceBaseUrl.trim(),
                vodId = vod.id.trim(),
                remarks = vod.remarks.trim(),
                typeName = vod.typeName.trim(),
                year = vod.year.trim(),
                streamUrl = firstEp?.url?.trim().orEmpty(),
                episodeLabel = firstEp?.name?.trim().orEmpty(),
                isHls = firstEp?.isHls ?: false,
                useProxy = useProxy,
                playlistJson = playlistJson,
                episodeCount = episodes.size,
                addedAtMs = System.currentTimeMillis(),
                searchBlob = "${vod.title} ${vod.sourceSiteName} ${vod.typeName} ${vod.remarks} ${vod.year}".lowercase(Locale.US),
            )
            val next = (listOf(item) + cur).take(MAX_FAVORITES)
            persistFavoritesLocked(context, next)
            appendLog("INFO", "FAV", "已收藏影片：${vod.title}")
            return true to next
        }
    }

    fun toggleFavoriteFromHistory(
        context: Context,
        historyItem: NativeWatchHistoryItem,
        savedPlaylist: NativeSavedPlaylist? = null,
    ): Pair<Boolean, List<NativeFavoriteItem>> {
        val baseTitle = savedPlaylist?.baseTitle?.ifBlank { historyItem.title } ?: historyItem.title
        val key = resolveFavoriteKey(baseTitle, historyItem.siteName)
        synchronized(ioLock) {
            val cur = getFavorites(context)
            val exists = cur.any {
                it.key == key ||
                    (it.title.equals(baseTitle, ignoreCase = true) && it.siteName.equals(historyItem.siteName, ignoreCase = true))
            }
            if (exists) {
                val next = cur.filterNot {
                    it.key == key ||
                        (it.title.equals(baseTitle, ignoreCase = true) && it.siteName.equals(historyItem.siteName, ignoreCase = true))
                }
                persistFavoritesLocked(context, next)
                appendLog("INFO", "FAV", "取消收藏：$baseTitle")
                return false to next
            }
            val item = NativeFavoriteItem(
                key = key,
                title = baseTitle.trim(),
                posterUrl = historyItem.posterUrl.trim(),
                siteName = historyItem.siteName.trim(),
                baseUrl = historyItem.detailUrl.ifBlank { historyItem.pageUrl }.trim(),
                vodId = "",
                remarks = historyItem.episodeLabel.trim(),
                typeName = historyItem.tags.firstOrNull().orEmpty(),
                year = "",
                streamUrl = historyItem.streamUrl.trim(),
                episodeLabel = historyItem.episodeLabel.trim(),
                isHls = historyItem.isHls,
                useProxy = historyItem.useProxy,
                playlistJson = savedPlaylist?.playlistJson.orEmpty(),
                episodeCount = savedPlaylist?.episodeCount ?: if (historyItem.streamUrl.isNotBlank()) 1 else 0,
                addedAtMs = System.currentTimeMillis(),
                searchBlob = "$baseTitle ${historyItem.siteName} ${historyItem.episodeLabel}".lowercase(Locale.US),
            )
            val next = (listOf(item) + cur).take(MAX_FAVORITES)
            persistFavoritesLocked(context, next)
            appendLog("INFO", "FAV", "已从历史收藏：$baseTitle")
            return true to next
        }
    }

    fun removeFavorite(context: Context, favKey: String): List<NativeFavoriteItem> {
        synchronized(ioLock) {
            val next = getFavorites(context).filterNot { it.key == favKey }
            persistFavoritesLocked(context, next)
            return next
        }
    }

    fun clearFavorites(context: Context): List<NativeFavoriteItem> {
        synchronized(ioLock) {
            persistFavoritesLocked(context, emptyList())
            appendLog("INFO", "FAV", "已清空全部收藏")
            return emptyList()
        }
    }

    /** Formats favorites into a clean shareable plain-text list. */
    fun buildFavoritesShareText(favorites: List<NativeFavoriteItem>): String {
        if (favorites.isEmpty()) return ""
        return buildString {
            append("【云流源工坊 · 我的收藏片单（共 ")
            append(favorites.size)
            append(" 部）】\n")
            favorites.forEachIndexed { idx, fav ->
                append(idx + 1)
                append(". ")
                append(fav.title)
                val meta = listOfNotNull(
                    fav.siteName.takeIf { it.isNotBlank() },
                    fav.typeName.takeIf { it.isNotBlank() },
                    fav.year.takeIf { it.isNotBlank() },
                    if (fav.episodeCount > 1) "${fav.episodeCount}集" else null,
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    append(" [")
                    append(meta)
                    append("]")
                }
                val link = fav.streamUrl.ifBlank { fav.baseUrl }
                if (link.isNotBlank()) {
                    append("\n   ")
                    append(link)
                }
                append('\n')
            }
        }.trimEnd()
    }

    private val WORKSPACE_SLUG_REGEX = Regex("[^A-Za-z0-9._-]+")

    private fun putGitHubFile(
        token: String,
        slug: String,
        branch: String,
        repoPath: String,
        utf8Content: String,
        commitMessage: String,
        useProxy: Boolean,
    ): NativeGitHubSyncResult {
        val cleanPath = repoPath.trim('/').replace("..", "")
        if (cleanPath.isEmpty()) {
            return NativeGitHubSyncResult(ok = false, message = "目标文件路径无效")
        }
        val apiUrl = "https://api.github.com/repos/$slug/contents/$cleanPath"
        var existingSha = ""
        var getConn: HttpURLConnection? = null
        try {
            val encodedBranch = android.net.Uri.encode(branch)
            getConn = ProxyRouter.openConnection(URL("$apiUrl?ref=$encodedBranch"), useProxy)
            getConn.requestMethod = "GET"
            getConn.connectTimeout = 8000
            getConn.readTimeout = 10000
            getConn.setRequestProperty("Accept", "application/vnd.github+json")
            getConn.setRequestProperty("Authorization", "Bearer $token")
            getConn.setRequestProperty("User-Agent", "CloudStreamSourceForge-Native")
            val code = getConn.responseCode
            if (code in 200..299) {
                val body = readBoundedUtf8(getConn.inputStream, 2 * 1024 * 1024)
                existingSha = JSONObject(body).optString("sha", "")
            } else if (code == 401 || code == 403) {
                return NativeGitHubSyncResult(ok = false, message = "Token 无权限或已失效 (HTTP $code)")
            } else if (code != 404) {
                return NativeGitHubSyncResult(ok = false, message = "读取远端文件失败 (HTTP $code)")
            }
        } catch (t: Throwable) {
            return NativeGitHubSyncResult(ok = false, message = "连接 GitHub 失败：${t.javaClass.simpleName}")
        } finally {
            try { getConn?.disconnect() } catch (_: Throwable) {}
        }

        val b64 = android.util.Base64.encodeToString(
            utf8Content.toByteArray(Charsets.UTF_8),
            android.util.Base64.NO_WRAP,
        )
        val payload = JSONObject().apply {
            put("message", commitMessage)
            put("content", b64)
            put("branch", branch)
            if (existingSha.isNotEmpty()) put("sha", existingSha)
        }.toString()

        var putConn: HttpURLConnection? = null
        return try {
            putConn = ProxyRouter.openConnection(URL(apiUrl), useProxy)
            putConn.requestMethod = "PUT"
            putConn.doOutput = true
            putConn.connectTimeout = 10000
            putConn.readTimeout = 15000
            putConn.setRequestProperty("Accept", "application/vnd.github+json")
            putConn.setRequestProperty("Authorization", "Bearer $token")
            putConn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            putConn.setRequestProperty("User-Agent", "CloudStreamSourceForge-Native")
            putConn.outputStream.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
            }
            val code = putConn.responseCode
            if (code in 200..299) {
                NativeGitHubSyncResult(
                    ok = true,
                    message = "已推送 $cleanPath",
                    repoSlug = slug,
                    updatedAtMs = System.currentTimeMillis(),
                )
            } else {
                val errBody = (putConn.errorStream)?.let { readBoundedUtf8(it, 16 * 1024) } ?: ""
                val hint = try { JSONObject(errBody).optString("message", "") } catch (_: Throwable) { "" }
                NativeGitHubSyncResult(
                    ok = false,
                    message = if (hint.isNotBlank()) "推送 $cleanPath 失败 (HTTP $code): ${hint.take(80)}" else "推送 $cleanPath 失败 (HTTP $code)",
                )
            }
        } catch (t: Throwable) {
            NativeGitHubSyncResult(ok = false, message = "推送 $cleanPath 失败：${t.javaClass.simpleName}")
        } finally {
            try { putConn?.disconnect() } catch (_: Throwable) {}
        }
    }

    /**
     * Pure-native GitHub cloud backup push via REST Contents API routed through ProxyRouter.
     * Token is never logged or echoed in error messages.
     */
    fun pushCloudBackupToGitHub(
        context: Context,
        rawToken: String,
        rawRepoSlug: String,
        rawBranch: String,
        useProxy: Boolean,
    ): NativeGitHubSyncResult {
        val token = rawToken.trim()
        val slug = normalizeRepoSlug(rawRepoSlug)
        val branch = rawBranch.trim().ifBlank { "main" }
        if (token.isEmpty()) {
            return NativeGitHubSyncResult(ok = false, message = "请先填写 GitHub Personal Access Token")
        }
        if (slug.isEmpty()) {
            return NativeGitHubSyncResult(ok = false, message = "请输入有效的仓库地址（格式 owner/repo）")
        }
        if (!BRANCH_NAME_REGEX.matches(branch)) {
            return NativeGitHubSyncResult(ok = false, message = "分支名称格式无效")
        }
        val backupJson = exportFullBackupJson(context)
        val res = putGitHubFile(
            token = token,
            slug = slug,
            branch = branch,
            repoPath = CLOUD_BACKUP_PATH,
            utf8Content = backupJson,
            commitMessage = "chore(native): sync cloudstream-forge backup",
            useProxy = useProxy,
        )
        if (res.ok) {
            context.applicationContext
                .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_GH_TOKEN, token)
                .putString(KEY_GH_SYNC_REPO, slug)
                .putString(KEY_GH_SYNC_BRANCH, branch)
                .putLong(KEY_GH_LAST_CLOUD_SYNC, res.updatedAtMs)
                .apply()
            return res.copy(message = "已推送至 $slug ($branch)")
        }
        return res
    }

    /**
     * Pure-native one-tap publish of a workspace's repo.json, plugins.json, and sources.json
     * to GitHub under workspaces/<slug>/ using saved PAT & repo config.
     */
    fun publishWorkspaceToGitHub(
        context: Context,
        workspace: NativeWorkspaceItem,
        useProxy: Boolean,
    ): NativeGitHubSyncResult {
        val cfg = getGitHubSyncConfig(context)
        val token = cfg.token.trim()
        val slug = normalizeRepoSlug(cfg.repoSlug)
        val branch = cfg.branch.trim().ifBlank { "main" }
        if (token.isEmpty() || slug.isEmpty()) {
            return NativeGitHubSyncResult(
                ok = false,
                message = "请先在「GitHub」页配置云同步仓库与 PAT Token",
            )
        }
        if (!BRANCH_NAME_REGEX.matches(branch)) {
            return NativeGitHubSyncResult(ok = false, message = "分支名称格式无效")
        }
        val wsSlug = workspace.githubRepoName
            .lowercase(Locale.US)
            .replace(WORKSPACE_SLUG_REGEX, "-")
            .trim('-')
            .ifBlank { "default" }
        val baseDir = "workspaces/$wsSlug"
        val files = arrayOf(
            "$baseDir/repo.json" to buildRepoJson(workspace),
            "$baseDir/plugins.json" to buildPluginsJson(workspace),
            "$baseDir/sources.json" to buildSourcesJson(workspace),
        )
        for ((path, content) in files) {
            val res = putGitHubFile(
                token = token,
                slug = slug,
                branch = branch,
                repoPath = path,
                utf8Content = content,
                commitMessage = "chore(native): publish $path",
                useProxy = useProxy,
            )
            if (!res.ok) {
                appendLog("ERROR", "GH_PUBLISH", "发布失败 ($path)：${res.message}")
                return res
            }
        }
        val nowMs = System.currentTimeMillis()
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_GH_LAST_CLOUD_SYNC, nowMs)
            .apply()
        appendLog("INFO", "GH_PUBLISH", "已发布 3 文件至 $slug/$baseDir ($branch)")
        return NativeGitHubSyncResult(
            ok = true,
            message = "已发布 3 个文件至 $slug/$baseDir ($branch)",
            repoSlug = slug,
            updatedAtMs = nowMs,
        )
    }

    /**
     * Pure-native GitHub cloud backup pull & lossless restore via REST Contents API.
     */
    fun pullCloudBackupFromGitHub(
        context: Context,
        rawToken: String,
        rawRepoSlug: String,
        rawBranch: String,
        useProxy: Boolean,
    ): NativeGitHubSyncResult {
        val token = rawToken.trim()
        val slug = normalizeRepoSlug(rawRepoSlug)
        val branch = rawBranch.trim().ifBlank { "main" }
        if (slug.isEmpty()) {
            return NativeGitHubSyncResult(ok = false, message = "请输入有效的仓库地址（格式 owner/repo）")
        }
        if (!BRANCH_NAME_REGEX.matches(branch)) {
            return NativeGitHubSyncResult(ok = false, message = "分支名称格式无效")
        }

        val encodedBranch = android.net.Uri.encode(branch)
        val apiUrl = "https://api.github.com/repos/$slug/contents/$CLOUD_BACKUP_PATH?ref=$encodedBranch"
        var conn: HttpURLConnection? = null
        return try {
            conn = ProxyRouter.openConnection(URL(apiUrl), useProxy)
            conn.requestMethod = "GET"
            conn.connectTimeout = 8000
            conn.readTimeout = 15000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (token.isNotEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer $token")
            }
            conn.setRequestProperty("User-Agent", "CloudStreamSourceForge-Native")
            val code = conn.responseCode
            if (code == 404) {
                return NativeGitHubSyncResult(ok = false, message = "远端仓库尚未找到 $CLOUD_BACKUP_PATH (HTTP 404)")
            }
            if (code !in 200..299) {
                return NativeGitHubSyncResult(ok = false, message = "拉取失败 (HTTP $code)")
            }
            val body = readBoundedUtf8(conn.inputStream, 3 * 1024 * 1024)
            val obj = JSONObject(body)
            val encodedContent = obj.optString("content", "")
            if (encodedContent.isBlank()) {
                return NativeGitHubSyncResult(ok = false, message = "远端备份内容为空（或超过 GitHub API 1MB 限制）")
            }
            val decodedBytes = android.util.Base64.decode(encodedContent, android.util.Base64.DEFAULT)
            val jsonText = String(decodedBytes, Charsets.UTF_8)
            val importRes = importBackupJson(context, jsonText)
            if (importRes.isSuccess) {
                val nowMs = System.currentTimeMillis()
                val editor = context.applicationContext
                    .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_GH_SYNC_REPO, slug)
                    .putString(KEY_GH_SYNC_BRANCH, branch)
                    .putLong(KEY_GH_LAST_CLOUD_SYNC, nowMs)
                if (token.isNotEmpty()) editor.putString(KEY_GH_TOKEN, token)
                editor.apply()
                NativeGitHubSyncResult(
                    ok = true,
                    message = "拉取并恢复成功：${importRes.getOrDefault("")}",
                    repoSlug = slug,
                    updatedAtMs = nowMs,
                )
            } else {
                NativeGitHubSyncResult(
                    ok = false,
                    message = "备份解析失败：${importRes.exceptionOrNull()?.message ?: "格式无效"}",
                )
            }
        } catch (t: Throwable) {
            NativeGitHubSyncResult(ok = false, message = "拉取失败：${t.javaClass.simpleName}")
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun compareVersionTags(remoteTag: String, localVersion: String): Int {
        val localMain = localVersion.substringBefore(" (").trim()
        val rNums = VERSION_NUM_REGEX.findAll(remoteTag).mapNotNull { it.value.toIntOrNull() }.toList()
        val lNums = VERSION_NUM_REGEX.findAll(localMain).mapNotNull { it.value.toIntOrNull() }.toList()
        if (rNums.isEmpty() || lNums.isEmpty()) {
            return if (remoteTag.trim().equals(localMain, ignoreCase = true)) 0 else 0
        }
        val maxLen = maxOf(rNums.size, lNums.size)
        for (i in 0 until maxLen) {
            val rv = rNums.getOrElse(i) { 0 }
            val lv = lNums.getOrElse(i) { 0 }
            if (rv != lv) return rv.compareTo(lv)
        }
        return 0
    }

    private fun validateJsonArray(raw: String): JSONArray? {
        return try {
            JSONArray(raw)
        } catch (_: Throwable) {
            null
        }
    }

    private fun validateJsonObject(raw: String): JSONObject? {
        return try {
            JSONObject(raw)
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseTagColorMap(raw: String?): Map<String, Int> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val map = HashMap<String, Int>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val idx = obj.optInt(k, -1)
                if (idx in TAG_PALETTE.indices) {
                    map[k.trim().lowercase(Locale.US)] = idx
                }
            }
            map
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    private fun parseWorkspaces(raw: String?): List<NativeWorkspaceItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val result = ArrayList<NativeWorkspaceItem>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "ws-$i").ifBlank { "ws-$i" }
                val sitesArr = obj.optJSONArray("sites") ?: JSONArray()
                val sites = ArrayList<NativeSiteItem>(sitesArr.length())
                for (j in 0 until sitesArr.length()) {
                    val s = sitesArr.optJSONObject(j) ?: continue
                    sites.add(parseSingleSiteItem(s, i, j))
                }
                result.add(
                    NativeWorkspaceItem(
                        id = id,
                        label = obj.optString("label", "综合影视").ifBlank { "综合影视" },
                        category = obj.optString("category", "综合影视").ifBlank { "综合影视" },
                        githubRepoName = obj.optString("githubRepoName", "cloudstream-custom-repo").ifBlank { "cloudstream-custom-repo" },
                        config = obj.optJSONObject("config") ?: JSONObject(),
                        sites = sites,
                        rawJson = obj,
                    )
                )
            }
            result
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun parseSingleSiteItem(s: JSONObject, wsIndex: Int, siteIndex: Int): NativeSiteItem {
        val baseUrl = ensureSiteUrlTriplet(s)
        val host = extractHost(baseUrl)
        val name = s.optString("name", host.ifBlank { "未命名站点" }).ifBlank { host.ifBlank { "未命名站点" } }
        val selectors = s.optJSONObject("selectors")
        val ruleCount = selectors?.length() ?: 0
        val summaryLine = if (baseUrl.isNotBlank()) {
            "$baseUrl · $ruleCount 项规则"
        } else {
            "${host.ifBlank { "未配置网址" }} · $ruleCount 项规则"
        }
        val blob = "$name $host $baseUrl".lowercase(Locale.US)
        val cmsApiUrl = s.optString("cmsApiUrl", "").trim()
        val rulesObj = s.optJSONObject("rules")
        val searchTpl = rulesObj?.optString("searchUrlTemplate", "").orEmpty().trim()
        val searchCfgVerified = s.optJSONObject("searchConfig")?.optBoolean("verified", false) == true
        val playableVerified = s.optBoolean("playableVerified", false)
        val searchVerified = s.optBoolean("searchVerified", false) ||
            searchCfgVerified ||
            cmsApiUrl.isNotEmpty() ||
            searchTpl.isNotEmpty()
        val playbackNote = s.optString("playbackNote", "")
        val playbackTrailerOnly = !playableVerified && (
            s.optBoolean("playbackTrailerOnly", false) ||
                rulesObj?.optBoolean("trailerOnly", false) == true ||
                playbackNote.contains("样片")
            )
        val homePageUrl = normalizeHomePageUrl(s.optString("homePageUrl", ""), baseUrl)
        val searchTemplateLocked = s.optBoolean("searchTemplateLocked", false)
        val dynamicPlayerEndpoint = s.optJSONObject("dynamicPlayer")?.optString("endpoint", "").orEmpty().trim()
        val effectiveSearchTpl = s.optString("searchUrlTemplate", "").trim().ifBlank { searchTpl }
        return NativeSiteItem(
            id = s.optString("id", "site-$wsIndex-$siteIndex").ifBlank { "site-$wsIndex-$siteIndex" },
            name = name,
            baseUrl = baseUrl,
            host = host,
            enabled = s.optBoolean("enabled", true),
            useProxy = s.optBoolean("useProxy", false),
            ruleCount = ruleCount,
            playableVerified = playableVerified,
            summaryLine = summaryLine,
            searchBlob = blob,
            rawJson = s,
            cmsApiUrl = cmsApiUrl,
            searchVerified = searchVerified,
            playbackTrailerOnly = playbackTrailerOnly,
            homePageUrl = homePageUrl,
            searchTemplateLocked = searchTemplateLocked,
            dynamicPlayerEndpoint = dynamicPlayerEndpoint,
            searchUrlTemplate = effectiveSearchTpl,
        )
    }

    private fun resolveHistoryItemKey(obj: JSONObject, fallbackIndex: Int): String {
        val candidates = arrayOf(
            obj.optString("id", ""),
            obj.optString("key", ""),
            obj.optString("seriesKey", ""),
            obj.optString("detailUrl", ""),
            obj.optString("pageUrl", ""),
            obj.optString("streamUrl", ""),
        )
        for (c in candidates) {
            if (c.isNotBlank()) return c.trim()
        }
        return "hist-$fallbackIndex"
    }

    private fun parseWatchHistory(raw: String?): List<NativeWatchHistoryItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<NativeWatchHistoryItem>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(parseSingleWatchHistoryItem(obj, i))
            }
            list.sortedByDescending { it.updatedAtMs }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun parseSingleWatchHistoryItem(obj: JSONObject, index: Int): NativeWatchHistoryItem {
        val tagsArr = obj.optJSONArray("tags") ?: JSONArray()
        val tags = ArrayList<String>(tagsArr.length())
        for (t in 0 until tagsArr.length()) {
            val v = tagsArr.optString(t, "").trim()
            if (v.isNotEmpty()) tags.add(v)
        }
        val title = obj.optString("title", "未命名视频").ifBlank { "未命名视频" }
        val streamUrl = obj.optString("streamUrl", obj.optString("lastStreamUrl", "")).trim()
        val pageUrl = obj.optString("pageUrl", "").trim()
        val detailUrl = obj.optString("detailUrl", "").trim()
        val curSec = obj.optDouble("currentTimeSeconds", 0.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0
        val durSec = obj.optDouble("durationSeconds", 0.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0
        val rawRatio = obj.optDouble("progressRatio", Double.NaN)
        val ratio = if (!rawRatio.isNaN() && rawRatio in 0.0..1.0) {
            rawRatio
        } else if (durSec > 0.0) {
            (curSec / durSec).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val completed = obj.optBoolean("completed", durSec >= 10.0 && ratio >= COMPLETE_THRESHOLD_RATIO)
        val lastWatchedIso = obj.optString("lastWatchedAt", obj.optString("updatedAt", "")).trim()
        val rawUpdatedMs = obj.optLong("updatedAtMs", 0L)
        val updatedAtMs = if (rawUpdatedMs > 0L) rawUpdatedMs else parseIsoEpochMs(lastWatchedIso)
        val hostFallback = extractHost(detailUrl.ifBlank { pageUrl.ifBlank { streamUrl } })
        val siteName = obj.optString("siteName", hostFallback).ifBlank { hostFallback }
        val resLabel = obj.optString("resolutionLabel", "").trim()
        val epLabel = obj.optString("episodeLabel", "").trim()
        val vw = obj.optInt("videoWidth", 0)
        val vh = obj.optInt("videoHeight", 0)
        val searchBlob = buildString(96) {
            append(title).append(' ')
            append(siteName).append(' ')
            append(epLabel).append(' ')
            append(resLabel).append(' ')
            for (t in tags) {
                append(t).append(' ')
            }
        }.lowercase(Locale.US)

        return NativeWatchHistoryItem(
            key = resolveHistoryItemKey(obj, index),
            title = title,
            siteName = siteName,
            pageUrl = pageUrl,
            detailUrl = detailUrl,
            posterUrl = obj.optString("posterUrl", "").trim(),
            streamUrl = streamUrl,
            referer = obj.optString("referer", "").trim(),
            origin = obj.optString("origin", "").trim(),
            userAgent = obj.optString("userAgent", "").trim(),
            resolutionLabel = resLabel,
            episodeLabel = epLabel,
            isHls = obj.optString("streamType", "").equals("hls", ignoreCase = true) ||
                streamUrl.contains(".m3u8", ignoreCase = true),
            currentTimeSeconds = curSec,
            durationSeconds = durSec,
            progressRatio = ratio,
            completed = completed,
            watchCount = obj.optInt("watchCount", 1).coerceAtLeast(1),
            videoWidth = vw,
            videoHeight = vh,
            updatedAtMs = updatedAtMs,
            lastWatchedAt = lastWatchedIso,
            tags = tags,
            useProxy = obj.optBoolean("useProxy", false),
            searchBlob = searchBlob,
            rawJson = obj,
        )
    }

    /** Extracts the canonical lowercase host from either Web (domain/rootDomain/mainUrl) or Native (host) memory JSON. */
    private fun readMemoryHostFromJson(obj: JSONObject): String {
        val candidates = arrayOf(
            obj.optString("host", ""),
            obj.optString("domain", ""),
            obj.optString("rootDomain", ""),
            obj.optString("mainUrl", ""),
            obj.optString("homePageUrl", ""),
            obj.optString("testedDetailUrl", ""),
            obj.optString("baseUrl", ""),
            obj.optString("siteUrl", ""),
            obj.optString("url", ""),
            obj.optString("cmsApiUrl", ""),
            obj.optString("apiEndpoint", ""),
            obj.optString("searchUrlTemplate", ""),
            obj.optString("detailUrl", ""),
        )
        for (raw in candidates) {
            val clean = extractHost(raw)
            if (clean.isNotEmpty()) return clean.lowercase(Locale.US)
        }
        return ""
    }

    /** Ensures every site memory JSON carries both Web (domain/name/playbackVerified) and Native (host/siteName/playableVerified) keys. */
    private fun ensureMemoryDualKeys(obj: JSONObject, explicitHost: String = ""): JSONObject {
        val host = extractHost(explicitHost).ifBlank { readMemoryHostFromJson(obj) }.lowercase(Locale.US)
        if (host.isNotEmpty()) {
            obj.put("host", host)
            if (obj.optString("domain", "").isBlank()) obj.put("domain", host)
            if (obj.optString("rootDomain", "").isBlank()) obj.put("rootDomain", host)
            if (obj.optString("mainUrl", "").isBlank()) obj.put("mainUrl", "https://$host")
        }
        val resolvedName = obj.optString("siteName", "").trim()
            .ifBlank { obj.optString("name", "").trim() }
            .ifBlank { obj.optString("internalName", "").trim() }
            .ifBlank { host }
        if (resolvedName.isNotEmpty()) {
            obj.put("siteName", resolvedName)
            if (obj.optString("name", "").isBlank()) obj.put("name", resolvedName)
        }
        val isPlayable = obj.optBoolean("playableVerified", false) ||
            obj.optBoolean("playbackVerified", false) ||
            obj.optString("playbackStatus", "").equals("ok", ignoreCase = true) ||
            obj.optInt("playableCount", 0) > 0
        if (isPlayable) {
            obj.put("playableVerified", true)
            obj.put("playbackVerified", true)
        }
        val ts = obj.optString("updatedAt", "").trim()
            .ifBlank { obj.optString("lastVerifiedAt", "").trim() }
            .ifBlank { obj.optString("firstMemorizedAt", "").trim() }
        if (ts.isNotEmpty()) {
            if (obj.optString("updatedAt", "").isBlank()) obj.put("updatedAt", ts)
            if (obj.optString("lastVerifiedAt", "").isBlank()) obj.put("lastVerifiedAt", ts)
        }
        val apiEp = obj.optString("cmsApiUrl", "").trim().ifBlank { obj.optString("apiEndpoint", "").trim() }
        if (apiEp.isNotEmpty()) {
            if (obj.optString("cmsApiUrl", "").isBlank()) obj.put("cmsApiUrl", apiEp)
            if (obj.optString("apiEndpoint", "").isBlank()) obj.put("apiEndpoint", apiEp)
        }
        return obj
    }

    fun extractMemoryArrayFromJsonObject(root: JSONObject): JSONArray? {
        return root.optJSONArray("memoryRecords")
            ?: root.optJSONArray("records")
            ?: root.optJSONArray("memory")
            ?: root.optJSONArray("siteMemory")
            ?: root.optJSONArray("siteMemories")
            ?: root.optJSONArray("siteMemoryRecords")
            ?: root.optJSONObject("siteMemory")?.optJSONArray("records")
            ?: root.optJSONObject("siteMemory")?.optJSONArray("memoryRecords")
            ?: root.optJSONObject("memory")?.optJSONArray("records")
    }

    private fun extractMemoryArrayFromRaw(raw: String?): JSONArray? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return try {
            if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else if (trimmed.startsWith("{")) {
                extractMemoryArrayFromJsonObject(JSONObject(trimmed))
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun normalizeMemoryJsonArray(arr: JSONArray): JSONArray {
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val host = readMemoryHostFromJson(obj)
            if (host.isEmpty()) continue
            out.put(ensureMemoryDualKeys(copyJsonObject(obj), host))
        }
        return out
    }

    private fun parseMemory(raw: String?): List<NativeMemoryItem> {
        val arr = extractMemoryArrayFromRaw(raw) ?: return emptyList()
        return try {
            val list = ArrayList<NativeMemoryItem>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val host = readMemoryHostFromJson(obj)
                if (host.isBlank()) continue
                val normalizedObj = ensureMemoryDualKeys(copyJsonObject(obj), host)
                val siteName = normalizedObj.optString("siteName", "").trim()
                    .ifBlank { normalizedObj.optString("name", "").trim() }
                    .ifBlank { host }
                val tvTypesArr = normalizedObj.optJSONArray("tvTypes")
                val firstTvType = if (tvTypesArr != null && tvTypesArr.length() > 0) {
                    tvTypesArr.optString(0, "").trim()
                } else {
                    ""
                }
                val category = normalizedObj.optString("category", "").trim()
                    .ifBlank { normalizedObj.optString("cmsType", "").trim() }
                    .ifBlank { firstTvType }
                val dynObj = normalizedObj.optJSONObject("dynamicPlayer")
                val searchCfg = normalizedObj.optJSONObject("searchConfig")
                val memSearchTpl = normalizedObj.optString("searchUrlTemplate", "").trim()
                    .ifBlank { normalizedObj.optJSONObject("rules")?.optString("searchUrlTemplate", "").orEmpty().trim() }
                val memMethod = searchCfg?.optString("method", "GET").orEmpty().ifBlank { "GET" }.uppercase(Locale.US)
                val updatedAt = normalizedObj.optString("updatedAt", "").trim()
                    .ifBlank { normalizedObj.optString("lastVerifiedAt", "").trim() }
                    .ifBlank { normalizedObj.optString("firstMemorizedAt", "").trim() }
                val lastVerifiedAt = normalizedObj.optString("lastVerifiedAt", "").trim().ifBlank { updatedAt }
                val summaryHint = normalizedObj.optString("solutionSummary", "").trim()
                    .ifBlank { normalizedObj.optString("summaryText", "").trim() }
                list.add(
                    NativeMemoryItem(
                        host = host,
                        siteName = siteName,
                        category = category,
                        useProxy = normalizedObj.optBoolean("useProxy", false),
                        playableVerified = normalizedObj.optBoolean("playableVerified", false) ||
                            normalizedObj.optBoolean("playbackVerified", false) ||
                            normalizedObj.optString("playbackStatus", "").equals("ok", ignoreCase = true) ||
                            normalizedObj.optInt("playableCount", 0) > 0,
                        searchVerified = normalizedObj.optBoolean("searchVerified", false) ||
                            normalizedObj.optString("searchStatus", "").equals("ok", ignoreCase = true),
                        updatedAt = updatedAt,
                        searchBlob = "$siteName $host $category $memSearchTpl $summaryHint".lowercase(Locale.US),
                        rawJson = normalizedObj,
                        successCount = normalizedObj.optInt("successCount", 0).coerceAtLeast(0),
                        lastVerifiedAt = lastVerifiedAt,
                        searchUrlTemplate = memSearchTpl,
                        searchMethod = memMethod,
                        dynamicPlayerEndpoint = dynObj?.optString("endpoint", "").orEmpty().trim(),
                        dynamicPlayerMethod = dynObj?.optString("method", "POST").orEmpty().ifBlank { "POST" }.uppercase(Locale.US),
                        dynamicPlayerEncryption = dynObj?.optString("encryption", "").orEmpty().trim(),
                        homePageUrl = normalizedObj.optString("homePageUrl", "").trim(),
                        searchTemplateLocked = normalizedObj.optBoolean("searchTemplateLocked", false),
                    )
                )
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun extractHost(url: String): String {
        val clean = url.trim()
        if (clean.isEmpty()) return ""
        return try {
            val candidate = if (clean.contains("://")) clean else "https://$clean"
            val parsedHost = android.net.Uri.parse(candidate).host?.trim()?.lowercase(Locale.US)
            if (!parsedHost.isNullOrEmpty() && parsedHost.contains('.')) {
                parsedHost.removePrefix("www.")
            } else {
                val bare = clean
                    .substringAfter("://", clean)
                    .substringBefore('/')
                    .substringBefore('?')
                    .substringBefore('#')
                    .substringBefore(':')
                    .trim()
                    .lowercase(Locale.US)
                    .removePrefix("www.")
                if (bare.contains('.') && !bare.contains(' ')) bare else ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    fun formatIsoUtc(epochMs: Long): String {
        return (utcIsoMillisFmt.get() ?: SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)).format(Date(epochMs))
    }

    /** API-24-safe ISO-8601 UTC timestamp parser using ThreadLocal formatters (avoids java.time). */
    fun parseIsoEpochMs(iso: String): Long {
        val clean = iso.trim()
        if (clean.isEmpty()) return 0L
        clean.toLongOrNull()?.let { num ->
            return if (num > 0L) num else 0L
        }
        // Shape-dispatch straight to the matching ThreadLocal SimpleDateFormat (zero array alloc)
        val hasT = clean.indexOf('T') >= 0
        val hasDot = clean.indexOf('.') >= 0
        val hasZ = clean.endsWith('Z')
        val primaryFmt = when {
            hasT && hasDot && hasZ -> utcIsoMillisFmt.get()
            hasT && hasZ -> utcIsoSecFmt.get()
            else -> utcPlainFmt.get()
        }
        if (primaryFmt != null) {
            try {
                val parsed = primaryFmt.parse(clean)
                if (parsed != null) return parsed.time
            } catch (_: Throwable) {
                // fall through to backup formatters
            }
        }
        for (i in 0..2) {
            val fmt = when (i) {
                0 -> utcIsoMillisFmt.get()
                1 -> utcIsoSecFmt.get()
                else -> utcPlainFmt.get()
            }
            if (fmt == null || fmt === primaryFmt) continue
            try {
                val parsed = fmt.parse(clean)
                if (parsed != null) return parsed.time
            } catch (_: Throwable) {
                // try next formatter
            }
        }
        return 0L
    }

    fun formatDuration(seconds: Double): String {
        val total = seconds.toLong().coerceAtLeast(0L)
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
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

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "${safe} B"
            safe < 1024L * 1024L -> "${safe / 1024L} KB"
            else -> {
                val tenths = (safe * 10L) / (1024L * 1024L)
                "${tenths / 10L}.${tenths % 10L} MB"
            }
        }
    }

    fun formatRelativeTime(epochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (epochMs <= 0L) return ""
        val diffSec = ((nowMs - epochMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "刚刚"
            diffSec < 3600L -> "${diffSec / 60L} 分钟前"
            diffSec < 86400L -> "${diffSec / 3600L} 小时前"
            diffSec < 86400L * 30L -> "${diffSec / 86400L} 天前"
            else -> (shortMonthDayFmt.get() ?: SimpleDateFormat("MM-dd", Locale.US)).format(Date(epochMs))
        }
    }

    // =========================================================================
    // Phase 31: Pure-Native AutoDecrypt, SSR Hydration, HTML Rule Search,
    // Detail Resolver, Real Stream Playback Verifier & Concurrent Verify Queue
    // =========================================================================

    private val HTML_SCRIPT_STYLE_COMMENT_RE = Regex(
        "<(?:script|style|noscript|svg|template)\\b[^>]*>[\\s\\S]*?</(?:script|style|noscript|svg|template)>|<!--[\\s\\S]*?-->",
        RegexOption.IGNORE_CASE,
    )
    private val HTML_TAG_STRIP_REGEX = Regex("<[^>]+>")
    private val WHITESPACE_COLLAPSE_REGEX = Regex("\\s+")
    private val CODE_LEAK_RE = Regex(
        "(?:function\\s*\\(|=>|\\b(?:var|let|const|document|window|jQuery)\\b|\\$\\(|</|<div|<span|\\{\\s*[a-zA-Z0-9_-]+\\s*:|@media|rgba\\(|border-radius|px;|;\\s*var\\s)",
        RegexOption.IGNORE_CASE,
    )
    private val UNICODE_ESCAPE_REGEX = Regex("\\\\u([0-9a-fA-F]{4})")
    private val PERCENT_U_ESCAPE_REGEX = Regex("%u([0-9a-fA-F]{4})", RegexOption.IGNORE_CASE)
    private val PLAYER_AAAA_OBJ_REGEX = Regex("player_aaaa\\s*=\\s*(\\{[\\s\\S]{10,4000}?\\})\\s*[;<\\n]", RegexOption.IGNORE_CASE)
    private val MAC_URL_REGEX = Regex("(?:mac_url|MacPlayer\\.PlayUrl)\\s*=\\s*['\"]([^'\"]{8,1200})['\"]", RegexOption.IGNORE_CASE)
    private val IFRAME_SRC_REGEX = Regex("<iframe[^>]+src\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
    private val SOURCE_SRC_REGEX = Regex("<(?:source|video)[^>]+src\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
    private val INLINE_MEDIA_URL_REGEX = Regex("https?://[^\\s'\"<>\\\\]+\\.(?:m3u8|mp4|mkv|webm|flv)(?:\\?[^\\s'\"<>\\\\]*)?", RegexOption.IGNORE_CASE)
    private val NEXT_DATA_REGEX = Regex("<script[^>]+id\\s*=\\s*['\"]__NEXT_DATA__['\"][^>]*>([\\s\\S]*?)</script>", RegexOption.IGNORE_CASE)
    private val LD_JSON_REGEX = Regex("<script[^>]+type\\s*=\\s*['\"]application/ld\\+json['\"][^>]*>([\\s\\S]*?)</script>", RegexOption.IGNORE_CASE)
    private val WINDOW_STATE_REGEX = Regex("window\\.(?:__INITIAL_STATE__|__NUXT_DATA__|__PRELOADED_STATE__)\\s*=\\s*(\\{[\\s\\S]{20,200000}?\\})\\s*;?\\s*</script>", RegexOption.IGNORE_CASE)
    private val HTML_ANCHOR_REGEX = Regex("<a\\b([^>]{2,1400})>([\\s\\S]{0,4200}?)</a>", RegexOption.IGNORE_CASE)
    private val ATTR_HREF_REGEX = Regex("\\bhref\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
    private val ATTR_TITLE_REGEX = Regex("\\b(?:title|alt|aria-label)\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
    private val ATTR_IMG_SRC_REGEX = Regex("\\b(?:data-original|data-src|data-lazy-src|data-lazy|data-echo|data-thumb|data-bg|data-poster|src)\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
    private val CARD_IMG_ATTR_PRIORITY = listOf(
        Regex("\\bdata-original\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE),
        Regex("\\bdata-src\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE),
        Regex("\\bdata-lazy-src\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE),
        Regex("\\bdata-lazy\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE),
        Regex("\\bdata-echo\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE),
        Regex("\\bdata-thumb\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE),
        Regex("\\bdata-bg\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE),
        Regex("\\bdata-poster\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE),
        Regex("\\bdata-srcset\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE),
        Regex("\\bsrcset\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE),
        Regex("background-image\\s*:\\s*url\\(\\s*['\"]?([^'\")]+)['\"]?\\s*\\)", RegexOption.IGNORE_CASE),
        Regex("\\bsrc\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE),
    )
    private val TRAILING_WATCHING_NOISE_RE = Regex("\\s*[-–—·|•]\\s*\\d+[\\d,kKwW+]*\\s*(?:watching(?:\\s+now)?|views?|人正在看|人观看|观看)\\s*$", RegexOption.IGNORE_CASE)

    private fun extractBestCardPosterUrl(inner: String, attrs: String, baseUrl: String): String {
        val sources = listOf(inner, attrs)
        for (src in sources) {
            if (src.isBlank()) continue
            for (re in CARD_IMG_ATTR_PRIORITY) {
                for (m in re.findAll(src)) {
                    var candidate = m.groupValues.getOrNull(1)?.trim().orEmpty()
                    if (candidate.isEmpty()) continue
                    if (candidate.contains(',') && (candidate.contains("w") || candidate.contains("x"))) {
                        candidate = candidate.substringBefore(',').trim().substringBefore(' ').trim()
                    } else if (candidate.contains(' ') && Regex("\\s\\d+[wx]$", RegexOption.IGNORE_CASE).containsMatchIn(candidate)) {
                        candidate = candidate.substringBefore(' ').trim()
                    }
                    if (NativePosterLoader.isPlaceholderPosterUrl(candidate)) continue
                    val abs = resolveRelativeHttpUrl(baseUrl, candidate)
                    if (abs.isNotEmpty() && !NativePosterLoader.isPlaceholderPosterUrl(abs)) {
                        return abs
                    }
                }
            }
        }
        return ""
    }
    private val META_DESC_REGEX = Regex("<meta[^>]+(?:name\\s*=\\s*['\"]description['\"]|property\\s*=\\s*['\"]og:description['\"])[^>]+content\\s*=\\s*['\"]([^'\"]{8,800})['\"]", RegexOption.IGNORE_CASE)
    private val META_IMG_REGEX = Regex("<meta[^>]+property\\s*=\\s*['\"]og:image['\"][^>]+content\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
    private val AES_KEY_HINT_REGEX = Regex("(?:bt_token|le_token|_token|aesKey|secretKey|var\\s+key)\\s*[:=]\\s*['\"]([A-Za-z0-9+/=_-]{16,32})['\"]")
    private val AES_IV_HINT_REGEX = Regex("(?:aesIv|iv|var\\s+iv)\\s*[:=]\\s*['\"]([A-Za-z0-9+/=_-]{16})['\"]")
    private val HLS_RES_REGEX = Regex("RESOLUTION=(\\d+x\\d+)", RegexOption.IGNORE_CASE)
    private val HLS_CODECS_REGEX = Regex("CODECS=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val HLS_EXTINF_REGEX = Regex("#EXTINF:([0-9.]+)")
    private val XML_VIDEO_BLOCK_REGEX = Regex("<video>([\\s\\S]*?)</video>", RegexOption.IGNORE_CASE)
    private val XML_TAG_CACHE = HashMap<String, Regex>()

    private fun looksLikeCodeOrMarkupTitle(raw: String): Boolean {
        val t = raw.trim()
        if (t.isEmpty()) return true
        if (CODE_LEAK_RE.containsMatchIn(t)) return true
        if (t.count { it == '{' || it == '}' || it == '<' || it == '>' } >= 2) return true
        return false
    }

    private fun stripHtmlTagsCompact(raw: String, maxLen: Int = 500): String {
        if (raw.isBlank()) return ""
        val withoutBlocks = HTML_SCRIPT_STYLE_COMMENT_RE.replace(raw, " ")
        val noTags = HTML_TAG_STRIP_REGEX.replace(withoutBlocks, " ")
        val decoded = noTags
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
        return WHITESPACE_COLLAPSE_REGEX.replace(decoded, " ").trim().take(maxLen)
    }

    private fun resolveRelativeHttpUrl(baseUrl: String, candidate: String): String {
        val clean = candidate.trim().replace("\\/", "/")
        if (clean.isEmpty()) return ""
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            return clean
        }
        if (clean.startsWith("//")) return "https:$clean"
        if (clean.startsWith("javascript:", ignoreCase = true) || clean.startsWith("data:", ignoreCase = true) || clean.startsWith("#")) {
            return ""
        }
        return try {
            URL(URL(normalizeHttpUrlInput(baseUrl)), clean).toString()
        } catch (_: Throwable) {
            ""
        }
    }

    private fun decodeJsUnescape(input: String): String {
        var s = input
        if (s.contains("%u", ignoreCase = true)) {
            s = PERCENT_U_ESCAPE_REGEX.replace(s) { m ->
                val code = m.groupValues[1].toIntOrNull(16) ?: return@replace m.value
                code.toChar().toString()
            }
        }
        if (s.contains('%')) {
            try {
                s = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
            } catch (_: Throwable) {
            }
        }
        if (s.contains("\\u")) {
            s = UNICODE_ESCAPE_REGEX.replace(s) { m ->
                val code = m.groupValues[1].toIntOrNull(16) ?: return@replace m.value
                code.toChar().toString()
            }
        }
        return s.replace("\\/", "/").trim()
    }

    private fun tryDecodeBase64Utf8(raw: String): String? {
        val clean = raw.trim().replace('-', '+').replace('_', '/')
        if (clean.length < 8) return null
        val padded = when (clean.length % 4) {
            2 -> "$clean=="
            3 -> "$clean="
            else -> clean
        }
        return try {
            val bytes = Base64.decode(padded, Base64.DEFAULT)
            if (bytes.isEmpty()) null else String(bytes, Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    private fun tryDecodeHexUtf8(raw: String): String? {
        val clean = raw.trim()
        if (clean.length < 16 || clean.length % 2 != 0) return null
        for (ch in clean) {
            if (ch !in '0'..'9' && ch !in 'a'..'f' && ch !in 'A'..'F') return null
        }
        return try {
            val out = ByteArray(clean.length / 2)
            for (i in out.indices) {
                out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            String(out, Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    private fun tryAesCbcDecrypt(cipherB64: String, keyStr: String, ivStr: String): String? {
        return try {
            val keyBytes = keyStr.toByteArray(Charsets.UTF_8)
            val validKey = when {
                keyBytes.size >= 32 -> keyBytes.copyOf(32)
                keyBytes.size >= 24 -> keyBytes.copyOf(24)
                keyBytes.size >= 16 -> keyBytes.copyOf(16)
                else -> return null
            }
            val ivBytes = ivStr.toByteArray(Charsets.UTF_8).let {
                if (it.size >= 16) it.copyOf(16) else ByteArray(16).also { dst -> System.arraycopy(it, 0, dst, 0, it.size) }
            }
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(validKey, "AES"), IvParameterSpec(ivBytes))
            val rawBytes = Base64.decode(cipherB64.trim(), Base64.DEFAULT)
            val plain = String(cipher.doFinal(rawBytes), Charsets.UTF_8).trim()
            if (plain.startsWith("http://", ignoreCase = true) || plain.startsWith("https://", ignoreCase = true)) plain else null
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Pure-native playback URL auto-decrypter (Phase 31):
     * Supports MacCMS encrypt=1 (unescape), encrypt=2 (Base64 + unescape),
     * raw Base64 URLs, Hex URLs, reversed URLs, Unicode escapes, and AES-CBC hints.
     */
    fun autoDecryptPlayUrl(rawUrl: String, encryptMode: Int = 0, pageHtml: String = ""): String {
        val initial = rawUrl.trim().replace("\\/", "/")
        if (initial.isEmpty()) return ""
        if (initial.startsWith("http://", ignoreCase = true) || initial.startsWith("https://", ignoreCase = true)) {
            return initial
        }

        // 1. Explicit MacCMS encrypt modes
        if (encryptMode == 1) {
            val decoded = decodeJsUnescape(initial)
            if (decoded.startsWith("http://", ignoreCase = true) || decoded.startsWith("https://", ignoreCase = true)) {
                return decoded
            }
        } else if (encryptMode == 2) {
            tryDecodeBase64Utf8(initial)?.let { b64 ->
                val unesc = decodeJsUnescape(b64)
                if (unesc.startsWith("http://", ignoreCase = true) || unesc.startsWith("https://", ignoreCase = true)) {
                    return unesc
                }
            }
        }

        // 2. Auto-detect unescape / URL-encoded HTTP URL
        val unescaped = decodeJsUnescape(initial)
        if (unescaped.startsWith("http://", ignoreCase = true) || unescaped.startsWith("https://", ignoreCase = true)) {
            return unescaped
        }

        // 3. Auto-detect Base64 (plain or Base64 -> unescape)
        tryDecodeBase64Utf8(initial)?.let { b64 ->
            val cand = decodeJsUnescape(b64)
            if (cand.startsWith("http://", ignoreCase = true) || cand.startsWith("https://", ignoreCase = true)) {
                return cand
            }
            val rev = cand.reversed()
            if (rev.startsWith("http://", ignoreCase = true) || rev.startsWith("https://", ignoreCase = true)) {
                return rev
            }
        }

        // 4. Reversed string check
        val reversed = initial.reversed()
        if (reversed.startsWith("http://", ignoreCase = true) || reversed.startsWith("https://", ignoreCase = true)) {
            return reversed
        }

        // 5. Hex-encoded URL check
        tryDecodeHexUtf8(initial)?.let { hex ->
            val cand = decodeJsUnescape(hex)
            if (cand.startsWith("http://", ignoreCase = true) || cand.startsWith("https://", ignoreCase = true)) {
                return cand
            }
        }

        // 6. AES-CBC heuristic decryption when pageHtml contains key/iv token hints
        if (pageHtml.isNotBlank() && initial.length >= 24) {
            val keyMatch = AES_KEY_HINT_REGEX.find(pageHtml)?.groupValues?.getOrNull(1)
            if (!keyMatch.isNullOrBlank()) {
                val ivMatch = AES_IV_HINT_REGEX.find(pageHtml)?.groupValues?.getOrNull(1) ?: keyMatch.take(16)
                tryAesCbcDecrypt(initial, keyMatch, ivMatch)?.let { return it }
                tryAesCbcDecrypt(initial, keyMatch, "0000000000000000")?.let { return it }
            }
        }
        return ""
    }

    /** Extracts and auto-decrypts embedded stream URLs (player_aaaa, mac_url, video/source, raw m3u8/mp4) from HTML. */
    private const val BASE62_ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"

    private fun encodeBaseN(num: Int, radix: Int): String {
        if (radix <= 36) return num.toString(radix)
        if (num == 0) return "0"
        var value = num
        val sb = StringBuilder()
        while (value > 0) {
            sb.append(BASE62_ALPHABET[value % radix])
            value /= radix
        }
        return sb.reverse().toString()
    }

    /** Unpacks Dean Edwards eval(function(p,a,c,k,e,d|r)...) obfuscated JS blocks (base 2..62). */
    fun unpackDeanEdwardsPacker(code: String): List<String> {
        if (!code.contains("function(p,a,c,k,e,")) return emptyList()
        val results = ArrayList<String>()
        val packerRe = Regex(
            "eval\\s*\\(\\s*function\\s*\\(\\s*p\\s*,\\s*a\\s*,\\s*c\\s*,\\s*k\\s*,\\s*e\\s*,\\s*[dr]\\s*\\)\\s*\\{[\\s\\S]*?\\}\\s*\\(\\s*(['\"])([\\s\\S]*?)\\1\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(['\"])([\\s\\S]*?)\\5\\.split\\(\\s*['\"]\\|['\"]\\s*\\)",
        )
        val tokRe = Regex("\\b[0-9a-zA-Z]+\\b")
        packerRe.findAll(code).forEach { m ->
            try {
                val quote = m.groupValues[1]
                val rawPayload = m.groupValues[2]
                val radix = m.groupValues[3].toIntOrNull() ?: return@forEach
                val count = m.groupValues[4].toIntOrNull() ?: return@forEach
                if (radix !in 2..62 || count !in 1..20000) return@forEach
                val dict = m.groupValues[6].split('|')
                val unescaped = rawPayload.replace("\\$quote", quote).replace("\\\\", "\\")
                val lookup = HashMap<String, String>(count)
                for (i in 0 until count) {
                    val key = encodeBaseN(i, radix)
                    val v = dict.getOrNull(i)
                    lookup[key] = if (!v.isNullOrEmpty()) v else key
                }
                val unpacked = tokRe.replace(unescaped) { tm -> lookup[tm.value] ?: tm.value }
                if (unpacked.isNotBlank()) results.add(unpacked)
            } catch (_: Throwable) {
            }
        }
        return results
    }

    /** Decodes String.fromCharCode(104, 116, ...) obfuscated payloads. */
    fun decodeFromCharCodeBlocks(code: String): List<String> {
        if (!code.contains("fromCharCode")) return emptyList()
        val results = ArrayList<String>()
        val re = Regex("String\\.fromCharCode\\s*\\(\\s*([\\d\\s,]+)\\s*\\)", RegexOption.IGNORE_CASE)
        re.findAll(code).forEach { m ->
            val nums = m.groupValues[1].split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 9..0xFFFF }
            if (nums.size >= 8) {
                val chars = CharArray(nums.size) { nums[it].toChar() }
                results.add(String(chars))
            }
        }
        return results
    }

    /** Decodes WP-Rocket base64 lazy-loaded JS scripts. */
    fun decodeRocketLazyScripts(html: String): List<String> {
        if (!html.contains("rocketlazyloadscript")) return emptyList()
        val results = ArrayList<String>()
        val re = Regex(
            "data-rocketlazyloadscript\\s*=\\s*['\"]data:(?:text|application)/javascript(?:;[^'\"]*)?;base64,([A-Za-z0-9+/=_\\-\\s]+)['\"]",
            RegexOption.IGNORE_CASE,
        )
        re.findAll(html).forEach { m ->
            tryDecodeBase64Utf8(m.groupValues[1].replace(Regex("\\s+"), ""))?.takeIf { it.isNotBlank() }?.let {
                results.add(it)
            }
        }
        return results
    }

    /** Resolves StreamTape / strtape.cloud obfuscated robotlink substring concatenation URLs. */
    fun extractStreamTapeUrl(html: String): String? {
        if (html.isBlank()) return null
        val re = Regex(
            "getElementById\\s*\\(\\s*['\"](robotlink|norobotlink|botlink|ideoolink)['\"]\\s*\\)\\.innerHTML\\s*=\\s*['\"]([^'\"]+)['\"](?:\\s*\\+\\s*['\"]{2})*\\s*\\+\\s*\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)\\.substring\\(\\s*(\\d+)\\s*\\)(?:\\.substring\\(\\s*(\\d+)\\s*\\))?",
            RegexOption.IGNORE_CASE,
        )
        var bestUrl: String? = null
        var bestIsRobot = false
        re.findAll(html).forEach { m ->
            val idName = m.groupValues[1].lowercase(Locale.US)
            val prefix = m.groupValues[2]
            val rawSuffix = m.groupValues[3]
            val cut1 = m.groupValues[4].toIntOrNull() ?: return@forEach
            if (cut1 !in 0..rawSuffix.length) return@forEach
            var suffix = rawSuffix.substring(cut1)
            val cut2Str = m.groupValues[5]
            if (cut2Str.isNotEmpty()) {
                val cut2 = cut2Str.toIntOrNull()
                if (cut2 != null && cut2 in 0..suffix.length) suffix = suffix.substring(cut2)
            }
            val combined = (prefix + suffix).trim()
            if ((combined.contains("get_video") || combined.contains("token=")) &&
                (combined.startsWith("//") || combined.startsWith("http"))
            ) {
                val norm = if (combined.startsWith("//")) "https:$combined" else combined
                val withStream = if (norm.contains("stream=1")) norm else "$norm${if (norm.contains('?')) '&' else '?'}stream=1"
                val isRobot = idName == "robotlink" || idName == "norobotlink"
                if (bestUrl == null || isRobot || (!bestIsRobot && idName == "botlink")) {
                    bestUrl = withStream
                    bestIsRobot = isRobot
                }
            }
        }
        return bestUrl
    }

    /** Decrypts CryptoJS OpenSSL Salted__ AES-256-CBC payloads using MD5 EVP_BytesToKey. */
    private fun tryDecryptCryptoJsOpenSsl(cipherB64: String, passphrase: String): String? {
        return try {
            val full = Base64.decode(cipherB64.trim(), Base64.DEFAULT)
            if (full.size <= 16) return null
            val magic = String(full, 0, 8, Charsets.US_ASCII)
            if (magic != "Salted__") return null
            val salt = full.copyOfRange(8, 16)
            val ct = full.copyOfRange(16, full.size)
            val passBytes = passphrase.toByteArray(Charsets.UTF_8)
            val md5 = java.security.MessageDigest.getInstance("MD5")
            val derived = ByteArray(48)
            var offset = 0
            var prev = ByteArray(0)
            while (offset < derived.size) {
                md5.reset()
                if (prev.isNotEmpty()) md5.update(prev)
                md5.update(passBytes)
                md5.update(salt)
                prev = md5.digest()
                val copyLen = minOf(prev.size, derived.size - offset)
                System.arraycopy(prev, 0, derived, offset, copyLen)
                offset += copyLen
            }
            val key = derived.copyOfRange(0, 32)
            val iv = derived.copyOfRange(32, 48)
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            String(cipher.doFinal(ct), Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    /** Decrypts inline CryptoJS.AES.decrypt(...) blocks (UTF-8 key/IV and OpenSSL Salted__ passphrase modes). */
    fun decryptCryptoJsAesBlocks(html: String): List<String> {
        if (!html.contains("CryptoJS") || !html.contains("AES")) return emptyList()
        val out = ArrayList<String>()
        val directRe = Regex(
            "CryptoJS\\.AES\\.decrypt\\s*\\(\\s*['\"]([A-Za-z0-9+/=]{16,8000})['\"]\\s*,\\s*CryptoJS\\.enc\\.Utf8\\.parse\\s*\\(\\s*['\"]([^'\"]{16,32})['\"]\\s*\\)(?:[\\s\\S]{0,160}?iv\\s*:\\s*CryptoJS\\.enc\\.Utf8\\.parse\\s*\\(\\s*['\"]([^'\"]{16})['\"]\\s*\\))?",
            RegexOption.IGNORE_CASE,
        )
        directRe.findAll(html).forEach { m ->
            val key = m.groupValues[2]
            val iv = m.groupValues[3].ifEmpty { "\u0000".repeat(16) }
            tryAesCbcDecrypt(m.groupValues[1], key, iv)?.let { out.add(it) }
        }
        val passRe = Regex(
            "CryptoJS\\.AES\\.decrypt\\s*\\(\\s*['\"]([A-Za-z0-9+/=]{24,8000})['\"]\\s*,\\s*['\"]([^'\"]{1,128})['\"]\\s*\\)",
            RegexOption.IGNORE_CASE,
        )
        passRe.findAll(html).forEach { m ->
            tryDecryptCryptoJsOpenSsl(m.groupValues[1], m.groupValues[2])?.let { out.add(it) }
        }
        return out
    }

    /** Decodes URL-safe Base64 (auto-padded) with an optional cyclic XOR key. */
    fun decodeBase64Xor(encoded: String, key: String = ""): String {
        val cleaned = encoded.trim()
            .replace('-', '+')
            .replace('_', '/')
            .replace(Regex("\\s+"), "")
        if (cleaned.isEmpty()) return ""
        val pad = when (cleaned.length % 4) {
            2 -> "$cleaned=="
            3 -> "$cleaned="
            else -> cleaned
        }
        return try {
            val rawBytes = Base64.decode(pad, Base64.DEFAULT)
            if (key.isEmpty()) {
                String(rawBytes, Charsets.UTF_8)
            } else {
                val keyBytes = key.toByteArray(Charsets.ISO_8859_1)
                val out = ByteArray(rawBytes.size)
                for (i in rawBytes.indices) {
                    out[i] = ((rawBytes[i].toInt() and 0xFF) xor (keyBytes[i % keyBytes.size].toInt() and 0xFF)).toByte()
                }
                String(out, Charsets.UTF_8)
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private val KNOWN_SERVER_LINK_XOR_KEYS = listOf("KmzWa8awaallakclnu", "")

    /** Extracts reversed/forward URL-safe Base64 (+ optional cyclic XOR) embed URLs from datalink / data-server-urls. */
    fun extractEncodedServerLinks(html: String, baseUrl: String): List<String> {
        if (html.isBlank() || (!html.contains("datalink") && !html.contains("data-server-urls"))) {
            return emptyList()
        }
        val tokens = ArrayList<String>()
        val seenTokens = HashSet<String>()
        fun addToken(raw: String) {
            val t = raw.trim()
            if (t.length !in 16..512 || !seenTokens.add(t)) return
            if (Regex("^[A-Za-z0-9+/=_-]+$").matches(t)) tokens.add(t)
        }
        Regex("\\bdatalink\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
            addToken(m.groupValues[1])
        }
        Regex("data-server-urls\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
            val unescaped = m.groupValues[1].replace("&quot;", "\"").replace("&#34;", "\"")
            try {
                val arr = JSONArray(unescaped)
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i, "")
                    if (v.isNotEmpty()) addToken(v)
                }
            } catch (_: Throwable) {
            }
        }
        if (tokens.isEmpty()) return emptyList()
        val urls = ArrayList<String>()
        val seenUrls = HashSet<String>()
        val cleanUrlRe = Regex("^https?://[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?:/[\\x21-\\x7e]*)?$")
        val adHostRe = Regex("google|doubleclick|facebook|ads|analytics", RegexOption.IGNORE_CASE)
        for (tok in tokens.take(12)) {
            val rev = tok.reversed()
            var decodedUrl = ""
            for (key in KNOWN_SERVER_LINK_XOR_KEYS) {
                val candRev = decodeBase64Xor(rev, key).trim()
                if (cleanUrlRe.matches(candRev) && !adHostRe.containsMatchIn(candRev)) {
                    decodedUrl = candRev
                    break
                }
                val candFwd = decodeBase64Xor(tok, key).trim()
                if (cleanUrlRe.matches(candFwd) && !adHostRe.containsMatchIn(candFwd)) {
                    decodedUrl = candFwd
                    break
                }
            }
            if (decodedUrl.isNotEmpty()) {
                val resolved = resolveRelativeHttpUrl(baseUrl, decodedUrl)
                if (resolved.isNotEmpty() && seenUrls.add(resolved)) urls.add(resolved)
            }
        }
        return urls
    }

    private fun hexStringToBytes(hex: String): ByteArray? {
        val clean = hex.trim()
        if (clean.length % 2 != 0 || !Regex("^[0-9a-fA-F]+$").matches(clean)) return null
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    /** Decrypts CryptoJS JSON envelope payloads ({ct, iv, s} or Base64-wrapped eyJjdCI6...) using split-token passphrases. */
    fun decryptCryptoJsJsonEnvelope(html: String): List<String> {
        if (html.isBlank()) return emptyList()
        if (!html.contains("eyJjdCI6") && !(html.contains("\"ct\"") && html.contains("\"iv\"") && html.contains("\"s\""))) {
            return emptyList()
        }
        class Envelope(val ct: String, val iv: String, val s: String)
        val envelopes = ArrayList<Envelope>()
        fun pushObj(obj: JSONObject) {
            val ct = obj.optString("ct", "")
            val iv = obj.optString("iv", "")
            val s = obj.optString("s", "")
            if (ct.length >= 16 && iv.length == 32 && s.length == 16) {
                envelopes.add(Envelope(ct, iv, s))
            }
        }
        Regex("['\"](eyJjdCI6[A-Za-z0-9+/=]{24,8000})['\"]").findAll(html).forEach { m ->
            val jsonStr = decodeBase64Xor(m.groupValues[1], "")
            if (jsonStr.contains("\"ct\"")) {
                try { pushObj(JSONObject(jsonStr)) } catch (_: Throwable) {}
            }
        }
        Regex("\\{\\s*\"ct\"\\s*:\\s*\"[A-Za-z0-9+/=\\\\]{16,8000}\"\\s*,\\s*\"iv\"\\s*:\\s*\"[0-9a-fA-F]{32}\"\\s*,\\s*\"s\"\\s*:\\s*\"[0-9a-fA-F]{16}\"\\s*\\}").findAll(html).forEach { m ->
            try { pushObj(JSONObject(m.value)) } catch (_: Throwable) {}
        }
        if (envelopes.isEmpty()) return emptyList()

        val passCandidates = LinkedHashSet<String>()
        Regex("(?:let|const|var)\\s+[A-Za-z0-9_\$]{1,16}\\s*=\\s*['\"]([A-Za-z0-9+/=_-]{12,128})['\"]").findAll(html).forEach { m ->
            val v = m.groupValues[1]
            if (v.startsWith("eyJjdCI6")) return@forEach
            if (v.contains('+')) {
                val parts = v.split('+')
                if (parts.size > 1 && parts[1].length > 1) passCandidates.add(parts[1].substring(1))
                for (p in parts) {
                    if (p.length > 1) passCandidates.add(p.substring(1))
                    if (p.isNotEmpty()) passCandidates.add(p)
                }
            }
            passCandidates.add(v)
        }
        if (passCandidates.isEmpty()) return emptyList()

        val out = ArrayList<String>()
        val urlHitRe = Regex("https?://|\\.m3u8|\\.mp4|<iframe", RegexOption.IGNORE_CASE)
        for (env in envelopes.take(4)) {
            val salt = hexStringToBytes(env.s) ?: continue
            val iv = hexStringToBytes(env.iv) ?: continue
            val ctBytes = try {
                Base64.decode(env.ct.replace("\\/", "/").trim(), Base64.DEFAULT)
            } catch (_: Throwable) {
                continue
            }
            for (pass in passCandidates.take(20)) {
                try {
                    val passBytes = pass.toByteArray(Charsets.UTF_8)
                    val md5 = java.security.MessageDigest.getInstance("MD5")
                    val derived = ByteArray(32)
                    var offset = 0
                    var prev = ByteArray(0)
                    while (offset < derived.size) {
                        md5.reset()
                        if (prev.isNotEmpty()) md5.update(prev)
                        md5.update(passBytes)
                        md5.update(salt)
                        prev = md5.digest()
                        val take = minOf(prev.size, derived.size - offset)
                        System.arraycopy(prev, 0, derived, offset, take)
                        offset += take
                    }
                    val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(derived, "AES"), IvParameterSpec(iv))
                    val plain = String(cipher.doFinal(ctBytes), Charsets.UTF_8).trim()
                    if (plain.isEmpty()) continue
                    var unwrapped = plain
                    if (plain.startsWith("\"") && plain.endsWith("\"")) {
                        try {
                            unwrapped = JSONArray("[$plain]").optString(0, plain)
                        } catch (_: Throwable) {
                        }
                    }
                    unwrapped = unwrapped.replace("\\/", "/").trim()
                    if (urlHitRe.containsMatchIn(unwrapped)) {
                        out.add(unwrapped)
                        break
                    }
                } catch (_: Throwable) {
                }
            }
        }
        return out
    }

    /** Detects lightweight SPA app-shell HTML documents with minimal visible body text. */
    fun isSpaShellHtml(html: String): Boolean {
        if (html.isBlank()) return false
        val hasRootMount = Regex("id\\s*=\\s*['\"](?:root|app|__next|__nuxt)['\"]|<app-root\\b|window\\.__INITIAL_STATE__|__NEXT_DATA__|__NUXT__", RegexOption.IGNORE_CASE).containsMatchIn(html)
        if (!hasRootMount) return false
        val bodyMatch = Regex("<body[^>]*>([\\s\\S]*?)</body>", RegexOption.IGNORE_CASE).find(html)
        val bodyHtml = bodyMatch?.groupValues?.getOrNull(1) ?: html
        val textLen = bodyHtml
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<[^>]+>"), "")
            .replace(Regex("\\s+"), "")
            .length
        return textLen < 220
    }

    /** Extracts structured video items from JSON-LD (VideoObject/Movie/TVSeries/ItemList) and og:video/itemprop metadata. */
    fun extractStructuredVideoItems(html: String, baseUrl: String, siteName: String = ""): List<NativeVodSearchItem> {
        if (html.isBlank()) return emptyList()
        val items = ArrayList<NativeVodSearchItem>()
        val seenUrls = HashSet<String>()
        val origin = extractHost(baseUrl).let { h -> if (h.isNotEmpty() && baseUrl.startsWith("http://", true)) "http://$h" else if (h.isNotEmpty()) "https://$h" else baseUrl }

        fun pushStructured(titleRaw: String, rawUrl: String, rawPoster: String, badge: String, directStream: String = "") {
            if (items.size >= 15) return
            val title = stripHtmlTagsCompact(titleRaw, 90)
            if (title.isEmpty()) return
            val detail = resolveRelativeHttpUrl(baseUrl, rawUrl.ifBlank { baseUrl })
            val key = detail.ifBlank { title }.lowercase(Locale.US)
            if (!seenUrls.add(key)) return
            val poster = if (rawPoster.isNotBlank()) resolveRelativeHttpUrl(baseUrl, rawPoster) else ""
            val lines = if (directStream.isNotBlank() && isDirectMediaUrl(directStream)) {
                listOf(
                    NativeVodPlayLine(
                        lineName = "直链",
                        episodes = listOf(
                            NativeVodEpisode(
                                name = "播放",
                                url = directStream,
                                isHls = directStream.contains(".m3u8", ignoreCase = true),
                            )
                        ),
                        hasDirectStream = true,
                    )
                )
            } else emptyList()
            items.add(
                NativeVodSearchItem(
                    id = "ld_${items.size}_${kotlin.math.abs(key.hashCode()) % 99999}",
                    title = title,
                    posterUrl = poster,
                    remarks = badge,
                    typeName = badge,
                    year = "",
                    area = "",
                    playLines = lines,
                    sourceSiteName = siteName.ifBlank { extractHost(baseUrl) },
                    sourceBaseUrl = origin,
                    detailUrl = detail,
                    engineTag = "JSON-LD",
                )
            )
        }

        fun walkJson(node: Any?, depth: Int) {
            if (node == null || depth > 8 || items.size >= 15) return
            when (node) {
                is JSONArray -> {
                    for (i in 0 until minOf(node.length(), 40)) walkJson(node.opt(i), depth + 1)
                }
                is JSONObject -> {
                    val type = node.optString("@type", "")
                    if (Regex("VideoObject|Movie|TVSeries|TVEpisode", RegexOption.IGNORE_CASE).containsMatchIn(type)) {
                        val imgAny = node.opt("thumbnailUrl") ?: node.opt("image")
                        val img = when (imgAny) {
                            is String -> imgAny
                            is JSONArray -> imgAny.optString(0, "")
                            is JSONObject -> imgAny.optString("url", "")
                            else -> ""
                        }
                        val contentUrl = node.optString("contentUrl", "")
                        val targetUrl = node.optString("url", "").ifBlank { contentUrl.ifBlank { baseUrl } }
                        pushStructured(node.optString("name", ""), targetUrl, img, type, contentUrl)
                    }
                    val listArr = node.optJSONArray("itemListElement")
                    if (listArr != null) {
                        for (i in 0 until minOf(listArr.length(), 30)) {
                            val elem = listArr.optJSONObject(i) ?: continue
                            val nested = elem.optJSONObject("item") ?: elem
                            pushStructured(
                                nested.optString("name", ""),
                                nested.optString("url", elem.optString("url", "")),
                                nested.optString("image", ""),
                                "ItemList",
                            )
                        }
                    }
                    node.optJSONArray("@graph")?.let { walkJson(it, depth + 1) }
                }
            }
        }

        Regex("<script[^>]+type\\s*=\\s*['\"]application/ld\\+json['\"][^>]*>([\\s\\S]*?)</script>", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
            val raw = m.groupValues[1].trim()
            if (raw.isEmpty()) return@forEach
            try {
                if (raw.startsWith("[")) walkJson(JSONArray(raw), 0)
                else if (raw.startsWith("{")) walkJson(JSONObject(raw), 0)
            } catch (_: Throwable) {
            }
        }

        val ogVideo = Regex("<meta[^>]+(?:property|name)\\s*=\\s*['\"]og:video(?::url|:secure_url)?['\"][^>]+content\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val itempropContent = Regex("<(?:meta|link)[^>]+itemprop\\s*=\\s*['\"]contentUrl['\"][^>]+(?:content|href)\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val directMetaStream = ogVideo.ifBlank { itempropContent }
        if (directMetaStream.isNotBlank() && items.isEmpty()) {
            val ogTitle = Regex("<meta[^>]+property\\s*=\\s*['\"]og:title['\"][^>]+content\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.trim()
                ?: Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val ogImg = META_IMG_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty()
            if (ogTitle.isNotBlank()) {
                pushStructured(ogTitle, baseUrl, ogImg, "OG-Video", resolveRelativeHttpUrl(baseUrl, directMetaStream))
            }
        }
        return items
    }

    /** Parses RSS (<item>), Atom (<entry>), and Sitemap (<url><loc>) XML feeds into searchable VOD items. */
    fun extractItemsFromXmlFeed(xml: String, baseUrl: String, siteName: String = "", keyword: String = ""): List<NativeVodSearchItem> {
        val trimmed = xml.trim()
        if (trimmed.isEmpty()) return emptyList()
        val hasXml = trimmed.contains("<item", true) || trimmed.contains("<entry", true) || trimmed.contains("<loc>", true)
        if (!hasXml) return emptyList()
        val cleanKw = keyword.trim().lowercase(Locale.US)
        val origin = try {
            val u = URL(baseUrl)
            "${u.protocol}://${u.authority}"
        } catch (_: Throwable) {
            baseUrl.trimEnd('/')
        }
        fun decodeTag(raw: String): String = raw
            .replace(Regex("^<!\\[CDATA\\["), "")
            .replace(Regex("\\]\\]>$"), "")
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("\\s+"), " ")
            .trim()
        fun matchesKw(vararg fields: String): Boolean {
            if (cleanKw.isEmpty()) return true
            return fields.any { it.lowercase(Locale.US).contains(cleanKw) }
        }
        fun rewriteOrigin(rawLink: String): String {
            return try {
                val parsed = URL(URL(origin), rawLink)
                val q = if (parsed.query.isNullOrEmpty()) "" else "?${parsed.query}"
                "$origin${parsed.path}$q"
            } catch (_: Throwable) {
                resolveRelativeHttpUrl(origin, rawLink)
            }
        }
        val results = ArrayList<NativeVodSearchItem>()
        val seen = HashSet<String>()

        Regex("<(?:item|entry)\\b[^>]*>([\\s\\S]*?)</(?:item|entry)>", RegexOption.IGNORE_CASE).findAll(trimmed).forEach { m ->
            if (results.size >= 20) return@forEach
            val block = m.groupValues[1]
            val title = decodeTag(Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(block)?.groupValues?.getOrNull(1).orEmpty())
            val rawLink = decodeTag(
                Regex("<link[^>]*>([\\s\\S]*?)</link>", RegexOption.IGNORE_CASE).find(block)?.groupValues?.getOrNull(1)
                    ?: Regex("<link[^>]+href\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE).find(block)?.groupValues?.getOrNull(1).orEmpty()
            )
            val author = decodeTag(Regex("<author[^>]*>([\\s\\S]*?)</author>", RegexOption.IGNORE_CASE).find(block)?.groupValues?.getOrNull(1).orEmpty())
            val desc = decodeTag(Regex("<(?:description|summary)[^>]*>([\\s\\S]*?)</(?:description|summary)>", RegexOption.IGNORE_CASE).find(block)?.groupValues?.getOrNull(1).orEmpty())
            if (title.isEmpty() || rawLink.isEmpty()) return@forEach
            if (!matchesKw(title, author, desc.take(160))) return@forEach
            val normUrl = rewriteOrigin(rawLink)
            if (normUrl.isEmpty() || !seen.add(normUrl)) return@forEach
            results.add(
                NativeVodSearchItem(
                    id = "rss_${results.size}_${kotlin.math.abs(normUrl.hashCode()) % 99999}",
                    title = title.take(90),
                    posterUrl = "",
                    remarks = if (block.contains("<entry", true)) "Atom" else "RSS",
                    typeName = "RSS",
                    year = "",
                    area = "",
                    playLines = emptyList(),
                    sourceSiteName = siteName.ifBlank { extractHost(baseUrl) },
                    sourceBaseUrl = origin,
                    detailUrl = normUrl,
                    plot = desc.take(260),
                    engineTag = "RSS",
                )
            )
        }
        if (results.isNotEmpty()) return results

        val vodPathRe = Regex("/(vod|video|movie|watch|play|detail|anime|series|tv|drama)\\b", RegexOption.IGNORE_CASE)
        Regex("<url\\b[^>]*>[\\s\\S]*?<loc>([^<]+)</loc>[\\s\\S]*?</url>", RegexOption.IGNORE_CASE).findAll(trimmed).forEach { m ->
            if (results.size >= 15) return@forEach
            val loc = decodeTag(m.groupValues[1])
            if (loc.isEmpty() || !vodPathRe.containsMatchIn(loc)) return@forEach
            val slug = try {
                URLDecoder.decode(URL(loc).path.trimEnd('/').substringAfterLast('/'), "UTF-8")
            } catch (_: Throwable) {
                loc.substringAfterLast('/')
            }
            if (!matchesKw(slug, loc)) return@forEach
            val normUrl = rewriteOrigin(loc)
            if (!seen.add(normUrl)) return@forEach
            results.add(
                NativeVodSearchItem(
                    id = "sitemap_${results.size}",
                    title = slug.take(70),
                    posterUrl = "",
                    remarks = "Sitemap",
                    typeName = "Sitemap",
                    year = "",
                    area = "",
                    playLines = emptyList(),
                    sourceSiteName = siteName.ifBlank { extractHost(baseUrl) },
                    sourceBaseUrl = origin,
                    detailUrl = normUrl,
                    engineTag = "SITEMAP",
                )
            )
        }
        return results
    }

    /** Detects simple client-side JS password-gate cookies (`setCookie('k','v')` / `document.cookie='k=v'`). */
    fun extractJsCookieGate(rawHtml: String): String? {
        val html = rawHtml.trim()
        if (html.isEmpty() || html.length > 25_000 || html.startsWith("{") || html.startsWith("[")) return null
        val looksLikeGate = Regex("请输入密码访问|password-container|checkPassword|访问密码|密码验证|accessPassword", RegexOption.IGNORE_CASE)
            .containsMatchIn(html)
        if (!looksLikeGate) return null
        Regex("setCookie\\s*\\(\\s*['\"]([A-Za-z0-9_.-]{1,40})['\"]\\s*,\\s*['\"]([A-Za-z0-9_.-]{1,80})['\"]", RegexOption.IGNORE_CASE)
            .find(html)?.let { return "${it.groupValues[1]}=${it.groupValues[2]}" }
        Regex("document\\.cookie\\s*=\\s*['\"]([A-Za-z0-9_.-]{1,40}=[A-Za-z0-9_.-]{1,80})(?:[;\\s\"']|\$)", RegexOption.IGNORE_CASE)
            .find(html)?.let { return it.groupValues[1] }
        return null
    }

    /** Solves simple arithmetic CAPTCHA prompts (`a + b`, `a - b`, `a * b`, `a ÷ b`). */
    fun solveSimpleMathCaptcha(question: String): Int? {
        val m = Regex("(\\d+)\\s*([+\\-*×xX/÷])\\s*(\\d+)").find(question) ?: return null
        val a = m.groupValues[1].toIntOrNull() ?: return null
        val b = m.groupValues[3].toIntOrNull() ?: return null
        return when (m.groupValues[2]) {
            "+" -> a + b
            "-" -> a - b
            "*", "×", "x", "X" -> a * b
            "/", "÷" -> if (b == 0) null else a / b
            else -> null
        }
    }

    /** Infers an alphabetical slug detail URL template (e.g. `/video/{slug}.html`) from sample detail URLs. */
    fun inferSlugDetailPatternFromUrls(urls: List<String>, baseUrl: String): String? {
        val origin = try {
            val u = URL(baseUrl)
            "${u.protocol}://${u.authority}"
        } catch (_: Throwable) {
            return null
        }
        val pathRe = Regex("^(\\/(?:video|voddetail|detail|movie|movies|film|drama|tv|series|anime|bangumi|vod)\\/)([a-z][a-z0-9_-]{2,64})(\\.html?)?$", RegexOption.IGNORE_CASE)
        val counts = HashMap<String, Int>()
        for (raw in urls) {
            val pathname = try {
                val u = URL(URL(origin), raw.trim())
                if (!"${u.protocol}://${u.authority}".equals(origin, ignoreCase = true)) continue
                u.path
            } catch (_: Throwable) {
                continue
            }
            val m = pathRe.find(pathname) ?: continue
            val slug = m.groupValues[2]
            if (!Regex("[a-z]{2,}", RegexOption.IGNORE_CASE).containsMatchIn(slug)) continue
            val pat = "${m.groupValues[1]}{slug}${m.groupValues[3]}"
            counts[pat] = (counts[pat] ?: 0) + 1
        }
        return counts.maxByOrNull { it.value }?.key
    }

    /** Generates normalized alphanumeric/hyphenated slug candidates (plus sequel variants) for direct detail probing. */
    fun buildQuerySlugCandidates(rawQuery: String): List<String> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return emptyList()
        val slugs = ArrayList<String>()
        fun push(s: String) {
            val clean = s.lowercase(Locale.US)
                .replace(Regex("^[-_]+|[-_]+$"), "")
                .replace(Regex("-{2,}"), "-")
            if (clean.length >= 2 && Regex("^[a-z0-9][a-z0-9_-]{1,63}$").matches(clean) && !slugs.contains(clean)) {
                slugs.add(clean)
            }
        }
        val hasCjk = Regex("[\\u4e00-\\u9fff]").containsMatchIn(trimmed)
        if (hasCjk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val seasonNormalized = trimmed
                    .replace(Regex("第([一二三四五六七八九十])[季部辑]")) { m ->
                        when (m.groupValues[1]) {
                            "一" -> "1"; "二" -> "2"; "三" -> "3"; "四" -> "4"; "五" -> "5"
                            "六" -> "6"; "七" -> "7"; "八" -> "8"; "九" -> "9"; "十" -> "10"
                            else -> m.groupValues[1]
                        }
                    }
                    .replace(Regex("第(\\d+)[季部辑]"), "$1")
                val tr = android.icu.text.Transliterator.getInstance("Han-Latin; Latin-ASCII")
                val latin = tr.transliterate(seasonNormalized).lowercase(Locale.US)
                val cleanTokens = latin.replace(Regex("[^a-z0-9]+"), " ").trim()
                if (cleanTokens.isNotEmpty()) {
                    val joinedPy = cleanTokens.replace(Regex("\\s+"), "")
                    val hyphenPy = cleanTokens.replace(Regex("\\s+"), "-")
                    push(joinedPy)
                    push(hyphenPy)
                    if (!Regex("\\d$").containsMatchIn(joinedPy)) {
                        push("${joinedPy}2")
                    }
                }
            } catch (_: Throwable) {
            }
        }
        val asciiWords = trimmed.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), " ").trim()
        if (asciiWords.isNotEmpty()) {
            val hyphen = asciiWords.replace(Regex("\\s+"), "-")
            val joined = asciiWords.replace(Regex("\\s+"), "")
            push(hyphen)
            push(joined)
            if (!Regex("\\d$").containsMatchIn(joined)) {
                push("${hyphen}2")
                push("${joined}2")
            }
        }
        return slugs.take(6)
    }

    /** Probes inferred direct detail URLs (`/{prefix}/{slug}.html`) to bypass search CAPTCHAs. */
    fun probeDirectSlugSearch(
        slugPattern: String,
        rawQuery: String,
        baseUrl: String,
        siteName: String = "",
        useProxy: Boolean = false,
        cookie: String = "",
    ): List<NativeVodSearchItem> {
        val slugs = buildQuerySlugCandidates(rawQuery)
        if (slugs.isEmpty() || !slugPattern.contains("{slug}")) return emptyList()
        val origin = try {
            val u = URL(baseUrl)
            "${u.protocol}://${u.authority}"
        } catch (_: Throwable) {
            return emptyList()
        }
        val items = ArrayList<NativeVodSearchItem>()
        val seen = HashSet<String>()
        for (slug in slugs) {
            val rel = slugPattern.replace("{slug}", slug)
            val targetUrl = if (rel.startsWith("http://", true) || rel.startsWith("https://", true)) rel else "$origin${if (rel.startsWith("/")) rel else "/$rel"}"
            var conn: HttpURLConnection? = null
            try {
                val activeConn = ProxyRouter.openConnection(URL(targetUrl), useProxy)
                conn = activeConn
                activeConn.requestMethod = "GET"
                activeConn.instanceFollowRedirects = true
                activeConn.connectTimeout = 4500
                activeConn.readTimeout = 5500
                activeConn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36")
                activeConn.setRequestProperty("Referer", "$origin/")
                if (cookie.isNotBlank()) activeConn.setRequestProperty("Cookie", cookie)
                if (activeConn.responseCode !in 200..299) continue
                val html = readBoundedDecoded(activeConn.inputStream ?: continue, 450_000, activeConn.contentType)
                val finalUrl = activeConn.url?.toString() ?: targetUrl
                val parsedGuardItem = parseDetailPageAsSearchItem(html, finalUrl, origin, siteName)
                if (parsedGuardItem != null && seen.add(parsedGuardItem.detailUrl)) {
                    items.add(parsedGuardItem)
                }
            } catch (_: Throwable) {
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
        return items
    }

    private val DETAIL_TITLE_SUFFIX_RE = Regex("(?:详情介绍|剧情介绍|在线观看|免费观看|高清完整版|全集|迅雷下载|百度云|完整版).*$", RegexOption.IGNORE_CASE)
    private val DETAIL_TITLE_TAIL_RE = Regex("\\s*[-_|｜—–]\\s*[^-_|｜—–]{1,30}$")
    private val ERROR_PAGE_TITLE_RE = Regex("^(?:404|error|not found|页面不存在|找不到页面|系统发生错误|出错了)", RegexOption.IGNORE_CASE)
    private val DETAIL_SIGNAL_RE = Regex("/(?:player|vodplay|play|watch)/|stui-content__playlist|module-play-list|stui-content__detail|module-info-heading|详情介绍|主演|导演|立即播放|线路|选集|player_aaaa", RegexOption.IGNORE_CASE)

    /**
     * Parses a direct-slug detail HTML response with soft-404, captcha, cookie-gate,
     * and title-suffix guards mirroring Web parseDetailPageAsSearchItem.
     */
    fun parseDetailPageAsSearchItem(
        html: String,
        pageUrl: String,
        origin: String,
        siteName: String = "",
    ): NativeVodSearchItem? {
        val trimmed = html.trim()
        if (trimmed.length < 400) return null
        if (extractJsCookieGate(trimmed) != null) return null
        if (Regex("captcha|验证码|cf-chl-bypass|Just a moment", RegexOption.IGNORE_CASE).containsMatchIn(trimmed.take(20000))) {
            return null
        }
        val pageTitleRaw = Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE)
            .find(trimmed)?.groupValues?.getOrNull(1)?.let { stripHtmlTagsCompact(it, 120) }.orEmpty()
        if (pageTitleRaw.isNotEmpty() && ERROR_PAGE_TITLE_RE.containsMatchIn(pageTitleRaw)) {
            return null
        }
        if (!DETAIL_SIGNAL_RE.containsMatchIn(trimmed)) {
            return null
        }
        val ogTitle = Regex("<meta[^>]+property\\s*=\\s*['\"]og:title['\"][^>]+content\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
            .find(trimmed)?.groupValues?.getOrNull(1)?.let { stripHtmlTagsCompact(it, 120) }.orEmpty()
        val h1Title = Regex("<h1[^>]*>([\\s\\S]{1,220}?)</h1>", RegexOption.IGNORE_CASE)
            .find(trimmed)?.groupValues?.getOrNull(1)?.let { stripHtmlTagsCompact(it, 120) }.orEmpty()
        val cleanTitle = listOf(h1Title, ogTitle, pageTitleRaw)
            .map { raw ->
                raw.replace(Regex("\\s+"), " ")
                    .replace(DETAIL_TITLE_SUFFIX_RE, "")
                    .replace(DETAIL_TITLE_TAIL_RE, "")
                    .trim()
            }
            .firstOrNull { it.length in 1..120 && !ERROR_PAGE_TITLE_RE.containsMatchIn(it) }
            ?: return null

        val structured = extractStructuredVideoItems(trimmed, pageUrl, siteName).firstOrNull()
        if (structured != null) {
            return structured.copy(title = structured.title.ifBlank { cleanTitle })
        }
        val streams = extractEmbeddedStreamsFromHtml(trimmed, pageUrl)
        if (streams.isEmpty()) return null
        val poster = META_IMG_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
            ?.let { resolveRelativeHttpUrl(pageUrl, it) }.orEmpty()
        return NativeVodSearchItem(
            id = "slug_${pageUrl.hashCode() and 0xFFFF}",
            title = cleanTitle,
            posterUrl = poster,
            remarks = "Slug直达",
            typeName = "直达",
            year = "",
            area = "",
            playLines = listOf(
                NativeVodPlayLine(
                    lineName = "直达线路",
                    episodes = streams.take(10).mapIndexed { i, u ->
                        NativeVodEpisode(
                            name = "第${i + 1}源",
                            url = u,
                            isHls = u.contains(".m3u8", ignoreCase = true),
                        )
                    },
                    hasDirectStream = streams.any { isDirectMediaUrl(it) },
                ),
            ),
            sourceSiteName = siteName.ifBlank { extractHost(origin) },
            sourceBaseUrl = origin,
            detailUrl = pageUrl,
            engineTag = "SLUG",
        )
    }

    /** Discovers hidden $.ajax / $.get / $.post / fetch search endpoints embedded in inline JS scripts. */
    fun extractJsSearchCandidates(jsText: String, origin: String): List<Pair<String, String>> {
        if (jsText.isBlank() || origin.isBlank()) return emptyList()
        val results = ArrayList<Pair<String, String>>()
        val seen = HashSet<String>()
        fun push(method: String, template: String) {
            val cleanTpl = template.trim()
            if (cleanTpl.isEmpty() || !cleanTpl.startsWith("/")) return
            val key = "$method:$cleanTpl"
            if (seen.add(key)) results.add(method to cleanTpl)
        }

        // 1. $.ajax({ url: '/ajax/search', method/type: 'POST'|'GET', data: { q: ... } })
        val ajaxObjRe = Regex("\\$\\.ajax\\s*\\(\\s*\\{([\\s\\S]{0,600}?url\\s*:\\s*['\"](/[^'\"]*(?:search|suggest|lookup|find)[^'\"]*)['\"][\\s\\S]{0,400}?)\\}", RegexOption.IGNORE_CASE)
        ajaxObjRe.findAll(jsText).forEach { m ->
            val block = m.groupValues[1]
            val path = m.groupValues[2].substringBefore('?')
            if (path.isNotEmpty() && !Regex("\\.(?:css|js|png|jpg|svg)$", RegexOption.IGNORE_CASE).containsMatchIn(path)) {
                val isPost = Regex("\\b(?:method|type)\\s*:\\s*['\"]POST['\"]", RegexOption.IGNORE_CASE).containsMatchIn(block)
                val param = Regex("data\\s*:\\s*\\{\\s*['\"]?([a-zA-Z0-9_]+)['\"]?\\s*:").find(block)?.groupValues?.getOrNull(1) ?: "q"
                if (isPost) push("POST", "$path?$param={q}") else push("GET", "$path?$param={q}")
            }
        }

        // 2. $.post / $.get / $.getJSON('/ajax/search', { q: ... })
        val jqShortRe = Regex("\\$\\.(post|get|getJSON)\\s*\\(\\s*['\"](/[^'\"]*(?:search|suggest)[^'\"]*)['\"](?:\\s*,\\s*\\{\\s*['\"]?([a-zA-Z0-9_]+)['\"]?\\s*:)?", RegexOption.IGNORE_CASE)
        jqShortRe.findAll(jsText).forEach { m ->
            val fn = m.groupValues[1].lowercase(Locale.US)
            val path = m.groupValues[2].substringBefore('?')
            val param = m.groupValues[3].ifBlank { "q" }
            val method = if (fn == "post") "POST" else "GET"
            push(method, "$path?$param={q}")
        }

        // 3. fetch('/api/search?wd=' + encodeURIComponent(...))
        val fetchRe = Regex("fetch\\s*\\(\\s*['\"`](/[^'\"`]*(?:search|suggest)[^'\"`]*[?&][a-zA-Z0-9_]+=)", RegexOption.IGNORE_CASE)
        fetchRe.findAll(jsText).forEach { m ->
            push("GET", m.groupValues[1] + "{q}")
        }

        // 4. Inline string-concatenation search route templates
        for (tpl in extractInlineSearchTemplates(jsText)) {
            push("GET", tpl.replace("{query}", "{q}"))
        }
        return results
    }

    /** Extracts inline JS string-concatenated CMS search route templates (MacCMS / FeiFeiCMS / MXPro / Conch). */
    fun extractInlineSearchTemplates(html: String): List<String> {
        if (html.isBlank()) return emptyList()
        val found = LinkedHashSet<String>()
        Regex("['\"](\\/(?:vodsearch|vsearch|vod\\/search|search|so|s)\\/)['\"]\\s*\\+\\s*[^+;\\n]{1,60}\\+\\s*['\"]([-a-z0-9_]*\\.html?)['\"]", RegexOption.IGNORE_CASE)
            .findAll(html).forEach { m ->
                found.add("${m.groupValues[1]}{query}${m.groupValues[2]}")
            }
        Regex("['\"](\\/[a-z0-9/_-]*search[-_]?(?:wd|kw|q|key|name)[-_])['\"]\\s*\\+\\s*[^+;\\n]{1,60}(?:\\+\\s*['\"](\\.html?)['\"])?", RegexOption.IGNORE_CASE)
            .findAll(html).forEach { m ->
                found.add("${m.groupValues[1]}{query}${m.groupValues[2].ifBlank { ".html" }}")
            }
        Regex("(\\/(?:vodsearch|vsearch|search|so)\\/)(-{5,}\\.html?)", RegexOption.IGNORE_CASE)
            .findAll(html).forEach { m ->
                found.add("${m.groupValues[1]}{query}${m.groupValues[2]}")
                found.add("${m.groupValues[1]}${m.groupValues[2]}?wd={query}")
            }
        return found.toList()
    }

    /** Infers a numeric {id} detail URL template (e.g. /voddetail/{id}.html) from observed sample URLs. */
    fun inferDetailUrlPatternFromSamples(urls: List<String>, baseUrl: String): String? {
        val origin = try {
            val u = URL(baseUrl)
            "${u.protocol}://${u.authority}"
        } catch (_: Throwable) {
            ""
        }
        val pathRe = Regex("^(\\/[a-z0-9/_-]*?(?:voddetail|vod\\/detail\\/id|detail|video|movie|vod|v)\\/)(\\d+)(\\.html?)?$", RegexOption.IGNORE_CASE)
        for (raw in urls) {
            if (raw.isBlank()) continue
            val pathname = if (origin.isNotEmpty() && raw.startsWith(origin)) {
                raw.removePrefix(origin).substringBefore('?').substringBefore('#')
            } else {
                try { URL(raw).path } catch (_: Throwable) { continue }
            }
            val m = pathRe.find(pathname) ?: continue
            return "${m.groupValues[1]}{id}${m.groupValues[3]}"
        }
        return null
    }

    /** Generic nested JSON video item extractor (supports data/records/rows/items/results and WordPress title.rendered). */
    fun extractItemsFromGenericJson(
        payload: Any?,
        baseUrl: String,
        siteName: String,
        rawQuery: String = "",
    ): List<NativeVodSearchItem> {
        if (payload == null) return emptyList()
        val items = ArrayList<NativeVodSearchItem>(20)
        val seen = HashSet<String>()
        val qLow = rawQuery.trim().lowercase(Locale.US)

        fun tryAdd(obj: JSONObject) {
            if (items.size >= 30) return
            val rawTitleObj = obj.opt("title")
            val title = when {
                obj.optString("vod_name", "").isNotBlank() -> obj.optString("vod_name", "")
                rawTitleObj is JSONObject -> rawTitleObj.optString("rendered", "")
                rawTitleObj is String -> rawTitleObj
                obj.optString("name", "").isNotBlank() -> obj.optString("name", "")
                obj.optString("videoName", "").isNotBlank() -> obj.optString("videoName", "")
                else -> ""
            }.let { stripHtmlTagsCompact(it, 100) }.trim()
            if (title.isEmpty()) return
            if (qLow.isNotEmpty() && !title.lowercase(Locale.US).contains(qLow)) return

            val rawUrl = listOf("vod_play_url", "play_url", "playUrl", "url", "link", "href", "detailUrl")
                .firstNotNullOfOrNull { k -> obj.optString(k, "").trim().takeIf { it.isNotEmpty() } }
                ?: return
            val candidateUrl = rawUrl.substringAfter('$').substringBefore('#').trim()
            val absUrl = resolveRelativeHttpUrl(baseUrl, candidateUrl)
            if (absUrl.isEmpty() || !seen.add(absUrl)) return

            val posterRaw = listOf("vod_pic", "pic", "poster", "cover", "thumb", "thumbnail", "image")
                .firstNotNullOfOrNull { k -> obj.optString(k, "").trim().takeIf { it.isNotEmpty() } }.orEmpty()
            val poster = if (posterRaw.isNotEmpty()) resolveRelativeHttpUrl(baseUrl, posterRaw) else ""
            val isDirect = isDirectMediaUrl(absUrl)
            items.add(
                NativeVodSearchItem(
                    id = "gen_${items.size}_${absUrl.hashCode() and 0xFFFF}",
                    title = title,
                    posterUrl = poster,
                    remarks = obj.optString("vod_remarks", "").ifBlank { obj.optString("remarks", "") }.take(30),
                    typeName = obj.optString("type_name", "").ifBlank { obj.optString("category", "") }.take(20),
                    year = obj.optString("vod_year", "").ifBlank { obj.optString("year", "") }.take(12),
                    area = obj.optString("vod_area", "").ifBlank { obj.optString("area", "") }.take(16),
                    playLines = if (isDirect) {
                        listOf(
                            NativeVodPlayLine(
                                lineName = "JSON 直链",
                                episodes = listOf(NativeVodEpisode("正片", absUrl, isHlsStreamUrl(absUrl))),
                                hasDirectStream = true,
                            ),
                        )
                    } else emptyList(),
                    sourceSiteName = siteName.ifBlank { extractHost(baseUrl) },
                    sourceBaseUrl = baseUrl,
                    detailUrl = absUrl,
                    engineTag = "JSON",
                ),
            )
        }

        fun walk(node: Any?, depth: Int) {
            if (node == null || depth > 4 || items.size >= 30) return
            when (node) {
                is JSONArray -> {
                    for (i in 0 until minOf(node.length(), 60)) {
                        val el = node.opt(i)
                        if (el is JSONObject) tryAdd(el)
                        else walk(el, depth + 1)
                    }
                }
                is JSONObject -> {
                    tryAdd(node)
                    val priorityKeys = listOf("list", "data", "records", "rows", "items", "results", "videos", "vods")
                    for (k in priorityKeys) {
                        if (node.has(k)) walk(node.opt(k), depth + 1)
                    }
                }
            }
        }
        walk(payload, 0)
        return items
    }

    /** Extracts ad/broken stream hostnames that aren't already caught by built-in filters or used by playable streams. */
    fun extractNonUniversalIgnoredStreamHosts(
        badUrls: List<String>,
        goodUrls: List<String>,
        maxHosts: Int = 6,
    ): List<String> {
        val goodHosts = goodUrls.map { extractHost(it).lowercase(Locale.US) }.filter { it.isNotEmpty() }.toSet()
        val out = LinkedHashSet<String>()
        for (url in badUrls) {
            if (url.isBlank() || AD_OR_PREVIEW_STREAM_REGEX.containsMatchIn(url)) continue
            val host = extractHost(url).lowercase(Locale.US)
            if (host.isEmpty() || host in goodHosts) continue
            out.add(host)
            if (out.size >= maxHosts) break
        }
        return out.toList()
    }

    /** Picks optimal Referer/Origin headers, preventing cross-origin CDN self-referers from breaking playback. */
    fun resolveBestBrowserStreamHeaders(
        streamUrl: String,
        rawReferer: String,
        rawOrigin: String,
        pageUrl: String,
        userAgent: String = "",
    ): Map<String, String> {
        fun safeOrigin(u: String): String {
            if (u.isBlank()) return ""
            return try {
                val parsed = URL(u.trim())
                val portPart = if (parsed.port > 0 && parsed.port != parsed.defaultPort) ":${parsed.port}" else ""
                "${parsed.protocol}://${parsed.host}$portPart"
            } catch (_: Throwable) {
                ""
            }
        }
        val streamHost = extractHost(streamUrl).lowercase(Locale.US)
        val pageOrigin = safeOrigin(pageUrl)
        val pageHost = extractHost(pageUrl).lowercase(Locale.US)
        val refHost = extractHost(rawReferer).lowercase(Locale.US)
        val refOrigin = safeOrigin(rawReferer)
        val refPath = try { URL(rawReferer.trim()).path.lowercase(Locale.US) } catch (_: Throwable) { "" }
        val refHasEmbedPath = refPath.contains("/e/") || refPath.contains("/embed") || refPath.contains("/play") || refPath.contains("/v/")
        val originHost = extractHost(rawOrigin).lowercase(Locale.US)

        val isSelfRef = rawReferer.isNotBlank() && streamHost.isNotEmpty() && refHost == streamHost && !refHasEmbedPath && pageHost.isNotEmpty() && pageHost != streamHost
        val isSelfOrigin = rawOrigin.isNotBlank() && streamHost.isNotEmpty() && originHost == streamHost && !refHasEmbedPath && pageHost.isNotEmpty() && pageHost != streamHost

        val referer = when {
            isSelfRef -> if (pageOrigin.isNotEmpty()) "$pageOrigin/" else pageUrl
            rawReferer.isNotBlank() -> rawReferer.trim()
            pageOrigin.isNotEmpty() -> "$pageOrigin/"
            pageUrl.isNotBlank() -> pageUrl.trim()
            else -> ""
        }
        val origin = when {
            isSelfOrigin -> pageOrigin
            rawOrigin.isNotBlank() -> rawOrigin.trim()
            refOrigin.isNotEmpty() && streamHost.isNotEmpty() && (refHost != streamHost || refHasEmbedPath) -> refOrigin
            pageOrigin.isNotEmpty() && streamHost.isNotEmpty() && streamHost != pageHost -> pageOrigin
            else -> ""
        }
        val headers = LinkedHashMap<String, String>(3)
        if (referer.isNotBlank()) headers["Referer"] = referer
        if (origin.isNotBlank()) headers["Origin"] = origin
        if (userAgent.isNotBlank()) headers["User-Agent"] = userAgent.trim()
        return headers
    }

    /**
     * Returns true when a watch-history item should automatically re-sniff instead of
     * launching a dead, ad/preview, challenge-gated, or >25m expired browser-sniffed URL.
     */
    fun shouldAutoResumeViaSniff(item: NativeWatchHistoryItem): Boolean {
        val url = item.streamUrl.trim()
        if (url.isEmpty() || !(url.startsWith("http://", true) || url.startsWith("https://", true))) {
            return true
        }
        if (isLikelyAdOrPreviewStreamUrl(url)) return true
        if (item.rawJson.optBoolean("requiresChallenge", false)) return true
        val method = item.rawJson.optString("captureMethod", "")
        if (Regex("browser|sniff|webview", RegexOption.IGNORE_CASE).containsMatchIn(method)) {
            val ageMs = System.currentTimeMillis() - item.updatedAtMs
            if (item.updatedAtMs > 0L && ageMs > 25L * 60L * 1000L) {
                return true
            }
        }
        return false
    }

    /** Returns true if the URL is a bare site root/homepage (e.g. https://a.com/ or /index.html) rather than a play/detail page. */
    fun isBareHomepageUrl(rawUrl: String): Boolean {
        val t = rawUrl.trim()
        if (t.isEmpty()) return true
        return try {
            val u = URL(t)
            if (!u.query.isNullOrBlank()) return false
            val p = (u.path ?: "").trim().lowercase(Locale.US).trimEnd('/')
            p.isEmpty() || p == "/index.html" || p == "/index.htm" || p == "/index.php" || p == "/home"
        } catch (_: Throwable) {
            false
        }
    }

    /** Returns the best non-media webpage URL to re-sniff a watch-history entry from, strongly preferring play/detail pages over bare site homepages. */
    fun getResumeTargetPageUrl(item: NativeWatchHistoryItem): String? {
        val mediaRe = Regex("\\.(?:m3u8|mp4|mpd|flv|ts)(?:[?#]|$)", RegexOption.IGNORE_CASE)
        val playPathRe = Regex("/(?:vodplay|play|watch|video|movie|episode|ep|player|embed)/|[?&](?:play|ep|episode|v|id)=", RegexOption.IGNORE_CASE)
        val rawCandidates = listOf(
            item.pageUrl,
            item.detailUrl,
            item.rawJson.optString("embedUrl", ""),
            item.referer,
            item.rawJson.optString("siteUrl", ""),
        )
        val validWebUrls = rawCandidates.map { it.trim() }.filter { t ->
            (t.startsWith("http://", true) || t.startsWith("https://", true)) && !mediaRe.containsMatchIn(t)
        }.distinct()
        if (validWebUrls.isEmpty()) return null
        // 1) Prefer an explicit play/watch/episode URL
        validWebUrls.firstOrNull { !isBareHomepageUrl(it) && playPathRe.containsMatchIn(it) }?.let { return it }
        // 2) Next prefer any non-homepage detail/embed/referer page URL
        validWebUrls.firstOrNull { !isBareHomepageUrl(it) }?.let { return it }
        // 3) Final fallback: bare site homepage if that's the only webpage URL recorded
        return validWebUrls.first()
    }

    /** Persists newly detected non-universal ignored stream hosts into site memory (best effort). */
    fun recordIgnoredStreamHostsInMemory(context: Context?, siteHost: String, badUrls: List<String>, goodUrls: List<String>) {
        if (context == null || badUrls.isEmpty() || goodUrls.isEmpty()) return
        val hosts = extractNonUniversalIgnoredStreamHosts(badUrls, goodUrls)
        if (hosts.isEmpty()) return
        val cleanHost = siteHost.trim().lowercase(Locale.US)
        if (cleanHost.isEmpty()) return
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            var changed = false
            val outArr = JSONArray()
            for (rec in snap.memoryRecords) {
                if (rec.host.equals(cleanHost, ignoreCase = true)) {
                    val copy = copyJsonObject(rec.rawJson)
                    val existingArr = copy.optJSONArray("ignoredStreamHosts") ?: JSONArray()
                    val merged = LinkedHashSet<String>()
                    for (i in 0 until existingArr.length()) {
                        existingArr.optString(i, "").trim().lowercase(Locale.US).takeIf { it.isNotEmpty() }?.let { merged.add(it) }
                    }
                    val before = merged.size
                    hosts.forEach { merged.add(it) }
                    if (merged.size > before) {
                        val nextArr = JSONArray()
                        merged.take(10).forEach { nextArr.put(it) }
                        copy.put("ignoredStreamHosts", nextArr)
                        copy.put("updatedAt", formatIsoUtc(System.currentTimeMillis()))
                        changed = true
                    }
                    outArr.put(copy)
                } else {
                    outArr.put(rec.rawJson)
                }
            }
            if (changed) {
                writeText(File(dir(context), FILE_MEMORY), outArr.toString())
                cachedSnapshot = null
            }
        }
    }

    /** Applies a verified site memory recipe onto matching site(s) in the active workspace (or creates it if absent). */
    fun applyMemoryRecipeToWorkspaceSite(
        context: Context,
        workspaceId: String,
        memory: NativeMemoryItem,
    ): Result<Pair<String, NativeAppSnapshot>> {
        val cleanHost = memory.host.trim().lowercase(Locale.US)
        if (cleanHost.isEmpty()) return Result.failure(IllegalArgumentException("记忆域名无效"))
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val chosenId = if (snap.workspaces.any { it.id == workspaceId }) workspaceId
            else snap.activeWorkspace?.id ?: return addSiteFromMemory(context, workspaceId, memory).map { "已加入当前仓库并套用配方" to it }
            val targetWs = snap.workspaces.firstOrNull { it.id == chosenId }
                ?: return Result.failure(IllegalStateException("当前无可用仓库"))
            val matched = targetWs.sites.any { it.host.equals(cleanHost, ignoreCase = true) }
            if (!matched) {
                return addSiteFromMemory(context, chosenId, memory).map { "已加入当前仓库并套用配方" to it }
            }
            val nowIso = formatIsoUtc(System.currentTimeMillis())
            val nextWorkspaces = snap.workspaces.map { ws ->
                if (ws.id != chosenId) ws
                else ws.copy(
                    sites = ws.sites.map { site ->
                        if (!site.host.equals(cleanHost, ignoreCase = true)) site
                        else {
                            val copy = copyJsonObject(site.rawJson)
                            val siteLocked = copy.optBoolean("searchTemplateLocked", false)
                            copy.put("useProxy", memory.useProxy)
                            if (memory.playableVerified) copy.put("playableVerified", true)
                            if (memory.searchVerified) copy.put("searchVerified", true)
                            memory.rawJson.optString("cmsApiUrl", "").trim().takeIf { it.isNotEmpty() }?.let { copy.put("cmsApiUrl", it) }
                            if (!siteLocked) {
                                memory.rawJson.optString("searchUrlTemplate", "").trim().takeIf { it.isNotEmpty() }?.let { copy.put("searchUrlTemplate", it) }
                                if (memory.searchTemplateLocked) copy.put("searchTemplateLocked", true)
                            }
                            if (copy.optString("homePageUrl", "").isBlank()) {
                                memory.homePageUrl.takeIf { it.isNotEmpty() }?.let { copy.put("homePageUrl", it) }
                            }
                            memory.rawJson.optJSONObject("dynamicPlayer")?.let {
                                copy.put("dynamicPlayer", JSONObject(it.toString()))
                            }
                            memory.rawJson.optJSONArray("ignoredStreamHosts")?.let { copy.put("ignoredStreamHosts", it) }
                            memory.rawJson.optJSONObject("rules")?.let { memRules ->
                                if (siteLocked) {
                                    val existingRules = copy.optJSONObject("rules")
                                    val lockedTpl = existingRules?.optString("searchUrlTemplate", "").orEmpty().trim()
                                    val lockedMethod = existingRules?.optString("searchMethod", "").orEmpty().trim()
                                    val mergedRules = copyJsonObject(memRules)
                                    if (lockedTpl.isNotEmpty()) mergedRules.put("searchUrlTemplate", lockedTpl)
                                    if (lockedMethod.isNotEmpty()) mergedRules.put("searchMethod", lockedMethod)
                                    copy.put("rules", mergedRules)
                                } else {
                                    copy.put("rules", JSONObject(memRules.toString()))
                                }
                            }
                            copy.put("updatedAt", nowIso)
                            parseSingleSiteItem(copy, 0, 0)
                        }
                    },
                )
            }
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            appendLog("INFO", "MEMORY_RECIPE", "已将「${memory.siteName.ifBlank { cleanHost }}」配方套用到仓库「${targetWs.label}」")
            return Result.success("已将配方套用到仓库「${targetWs.label}」" to patchWorkspacesSnapshot(context, nextWorkspaces, chosenId))
        }
    }

    /** Decodes \xHH, \uHHHH, and \/ escaped sequences inside obfuscated JS strings. */
    fun decodeEscapedJsText(text: String): String {
        if (text.isEmpty()) return ""
        if (!text.contains('\\')) return text
        var s = Regex("\\\\x([0-9a-fA-F]{2})").replace(text) { m ->
            m.groupValues[1].toInt(16).toChar().toString()
        }
        s = Regex("\\\\u([0-9a-fA-F]{4})").replace(s) { m ->
            m.groupValues[1].toInt(16).toChar().toString()
        }
        return s.replace("\\/", "/")
    }

    /** Extracts and Base64-decodes inline atob('...') string payloads. */
    fun decodeInlineAtobBlocks(code: String): List<String> {
        if (!code.contains("atob", ignoreCase = true)) return emptyList()
        val out = ArrayList<String>()
        Regex("atob\\s*\\(\\s*['\"]([A-Za-z0-9+/=_\\-\\s]{12,8000})['\"]\\s*\\)", RegexOption.IGNORE_CASE)
            .findAll(code)
            .forEach { m ->
                val decoded = decodeBase64Xor(m.groupValues[1], "")
                if (decoded.isNotBlank()) out.add(decoded)
            }
        return out
    }

    private val AD_OR_PREVIEW_STREAM_REGEX = Regex(
        """(?:https?://(?:sample|preview|trailer|ads?)\.|(?:^|[./])(?:(?:tencc|cc|awscc)\d*\.(?:dmm\.co\.jp|r18\.com)|dmm\.co\.jp/(?:pv|litevideo|freepv)/|sample\.mgstage\.com|prestige-av\.com/sample)|(?:^|[./])(?:playhubconnect|chnsrv|exosrv|onclkds|a-ads|ad-maven|propellerads|galaksion|monetag|richads|kadam|evadav|pushub|adcash|bidvertiser|zeropark|plugrush|trafficstars|trafficfactory|adxpansion|adnium|popmyads|clickaine|syndication|saawsedge|stripcdn|doppiocdn|chaturbate|mmcdn|bongacams|livejasmin|camwhores|myfreecams|streamate|camsoda|flirt4free|imlive|xlovecam|xhamsterlive|exoclick|tsyndicate|juicyads|trafficjunky|popads|popcash|clickadu|adsterra|hilltopads|magsrv|realsrv|smartpop|adnxs|spotx|springserve|adservice|adsystem|doubleclick|googlesyndication)\.|/hls/\d{6,}/master/|preroll|pre-roll|midroll|postroll|vast|vpaid|adbreak|adserver|ad[-_]?video|video[-_]?ad|popunder|pop[-_]?video|commercial|bumper|teaser|banner[-_]?video|gif[-_]?video|floating[-_]?ad|autoplay[-_]?ad|promo[-_]?video|sample[-_]?(?:video|clip|mhb)|preview[-_]?video|short[-_]?clip|litevideo|freepv|/(?:ads?|promo|sponsors?|creatives?|campaigns?|samples?|previews?|trailers?|litevideo|freepv|pv|dmc|short|teaser|demo|clips?|banners?|floating|ssp|rtb|openrtb|adx|bid|prebid|ima3?)/|_(?:sm|dm|mhb|dmb)_(?:w|s)\.(?:mp4|m3u8)(?:[?#]|$)|[_-](?:preview|trailer|sample|teaser|demo|ad\d*|promo|banner)\.(?:mp4|m3u8|webm|ts)(?:[?#]|$)|[?&](?:ad|preroll|preview|trailer|sample)=1)""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Domain-agnostic behavioral/structural ad-tracker signatures.
     * Catches rotating/unknown ad-network domains (e.g. gzip-base64 H4sI click redirects,
     * generic php/cgi/asp redirectors, zone/banner/campaign/click tracking query keys).
     */
    private val SMART_BEHAVIOR_AD_REGEX = Regex(
        """(?:[?&](?:d|payload|data|enc|q)=H4sI[A-Za-z0-9_+/=%-]{12,}|/(?:click|go|out|redir|redirect|track|tracker|pop|popunder|jump|visit|hit|imp|impression|beacon|pixel|serve|ssp|rtb|bid|vast|vpaid)\.(?:php|cgi|aspx?)(?:[?#]|$)|/(?:click|popunder|redirect|track|beacon)(?:[/?#]|$)(?=.*[?&](?:d|cb|zoneid|zone_id|adid|ad_id|bannerid|banner_id|campaignid|campaign_id|clickid|click_id|aff_id|pub_id|placement_id|rnd|cachebuster)=)|[?&](?:zoneid|zone_id|bannerid|banner_id|campaignid|campaign_id|creativeid|clickid|click_id|aff_id|pub_id|placement_id|adzone|ad_unit_id)=)""",
        RegexOption.IGNORE_CASE,
    )

    data class NativeAdFilterConfig(
        val preset: String = "standard",
        val tinyAdMp4Mb: Int = 5,
        val realFeatureMp4Mb: Int = 25,
        val tinyAdDurationSec: Int = 75,
        val realFeatureDurationSec: Int = 180,
        val smartBehaviorEnabled: Boolean = true,
        val filterDynamicOverlays: Boolean = true,
        val customIgnoredHosts: String = "",
    )

    private const val KEY_AD_FILTER_PRESET = "ad_filter_preset_v1"
    private const val KEY_AD_FILTER_TINY_MB = "ad_filter_tiny_mp4_mb_v1"
    private const val KEY_AD_FILTER_REAL_MB = "ad_filter_real_mp4_mb_v1"
    private const val KEY_AD_FILTER_TINY_SEC = "ad_filter_tiny_sec_v1"
    private const val KEY_AD_FILTER_REAL_SEC = "ad_filter_real_sec_v1"
    private const val KEY_AD_FILTER_SMART_BEHAVIOR = "ad_filter_smart_behavior_v1"
    private const val KEY_AD_FILTER_DYNAMIC_OVERLAYS = "ad_filter_dynamic_overlays_v1"
    private const val KEY_AD_FILTER_CUSTOM_HOSTS = "ad_filter_custom_hosts_v1"

    @Volatile
    private var cachedAdFilterConfig: NativeAdFilterConfig = NativeAdFilterConfig()

    @Volatile
    private var cachedCustomAdHostList: List<String> = emptyList()

    fun presetAdFilterConfig(preset: String, keepHosts: String = ""): NativeAdFilterConfig = when (preset) {
        "loose" -> NativeAdFilterConfig(
            preset = "loose",
            tinyAdMp4Mb = 3,
            realFeatureMp4Mb = 12,
            tinyAdDurationSec = 25,
            realFeatureDurationSec = 60,
            smartBehaviorEnabled = true,
            filterDynamicOverlays = true,
            customIgnoredHosts = keepHosts,
        )
        "strict" -> NativeAdFilterConfig(
            preset = "strict",
            tinyAdMp4Mb = 12,
            realFeatureMp4Mb = 60,
            tinyAdDurationSec = 120,
            realFeatureDurationSec = 300,
            smartBehaviorEnabled = true,
            filterDynamicOverlays = true,
            customIgnoredHosts = keepHosts,
        )
        else -> NativeAdFilterConfig(
            preset = "standard",
            tinyAdMp4Mb = 5,
            realFeatureMp4Mb = 25,
            tinyAdDurationSec = 75,
            realFeatureDurationSec = 180,
            smartBehaviorEnabled = true,
            filterDynamicOverlays = true,
            customIgnoredHosts = keepHosts,
        )
    }

    fun parseAdHostList(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return raw.split(',', ';', '\n', '\r', ' ', '，', '；')
            .map { token ->
                token.trim()
                    .lowercase(Locale.US)
                    .removePrefix("https://")
                    .removePrefix("http://")
                    .substringBefore('/')
                    .substringBefore(':')
                    .trimStart('.')
            }
            .filter { it.length >= 4 && it.contains('.') && !it.endsWith('.') }
            .distinct()
    }

    fun isCustomIgnoredAdHost(url: String): Boolean {
        val customHosts = cachedCustomAdHostList
        if (customHosts.isEmpty() || url.isBlank()) return false
        val h = extractHost(url).lowercase(Locale.US)
        if (h.isEmpty()) return false
        for (ig in customHosts) {
            if (ig.isNotEmpty() && (h == ig || h.endsWith(".$ig"))) return true
        }
        return false
    }

    private fun normalizeAdFilterConfig(cfg: NativeAdFilterConfig): NativeAdFilterConfig {
        val tinyMb = cfg.tinyAdMp4Mb.coerceIn(0, 100)
        val realMb = cfg.realFeatureMp4Mb.coerceIn(maxOf(5, tinyMb), 300)
        val tinySec = cfg.tinyAdDurationSec.coerceIn(0, 600)
        val realSec = cfg.realFeatureDurationSec.coerceIn(maxOf(30, tinySec), 1200)
        val safePreset = when (cfg.preset) {
            "loose", "standard", "strict", "custom" -> cfg.preset
            else -> "custom"
        }
        return cfg.copy(
            preset = safePreset,
            tinyAdMp4Mb = tinyMb,
            realFeatureMp4Mb = realMb,
            tinyAdDurationSec = tinySec,
            realFeatureDurationSec = realSec,
            customIgnoredHosts = cfg.customIgnoredHosts.trim().take(2000),
        )
    }

    private fun syncAdFilterToRuntime(cfg: NativeAdFilterConfig) {
        cachedAdFilterConfig = cfg
        cachedCustomAdHostList = parseAdHostList(cfg.customIgnoredHosts)
        try {
            NativeBrowserPlugin.applyAdFilterConfig(
                cfg.tinyAdMp4Mb.toLong() * 1024L * 1024L,
                cfg.realFeatureMp4Mb.toLong() * 1024L * 1024L,
                cfg.tinyAdDurationSec.toDouble(),
                cfg.realFeatureDurationSec.toDouble(),
                cfg.smartBehaviorEnabled,
                cfg.filterDynamicOverlays,
            )
        } catch (_: Throwable) {
        }
    }

    fun getCachedAdFilterConfig(): NativeAdFilterConfig = cachedAdFilterConfig

    fun loadAdFilterConfig(context: Context): NativeAdFilterConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
        val cfg = normalizeAdFilterConfig(
            NativeAdFilterConfig(
                preset = prefs.getString(KEY_AD_FILTER_PRESET, "standard") ?: "standard",
                tinyAdMp4Mb = prefs.getInt(KEY_AD_FILTER_TINY_MB, 5),
                realFeatureMp4Mb = prefs.getInt(KEY_AD_FILTER_REAL_MB, 25),
                tinyAdDurationSec = prefs.getInt(KEY_AD_FILTER_TINY_SEC, 75),
                realFeatureDurationSec = prefs.getInt(KEY_AD_FILTER_REAL_SEC, 180),
                smartBehaviorEnabled = prefs.getBoolean(KEY_AD_FILTER_SMART_BEHAVIOR, true),
                filterDynamicOverlays = prefs.getBoolean(KEY_AD_FILTER_DYNAMIC_OVERLAYS, true),
                customIgnoredHosts = prefs.getString(KEY_AD_FILTER_CUSTOM_HOSTS, "") ?: "",
            ),
        )
        syncAdFilterToRuntime(cfg)
        return cfg
    }

    fun saveAdFilterConfig(context: Context, rawCfg: NativeAdFilterConfig): NativeAdFilterConfig {
        val cfg = normalizeAdFilterConfig(rawCfg)
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_AD_FILTER_PRESET, cfg.preset)
            .putInt(KEY_AD_FILTER_TINY_MB, cfg.tinyAdMp4Mb)
            .putInt(KEY_AD_FILTER_REAL_MB, cfg.realFeatureMp4Mb)
            .putInt(KEY_AD_FILTER_TINY_SEC, cfg.tinyAdDurationSec)
            .putInt(KEY_AD_FILTER_REAL_SEC, cfg.realFeatureDurationSec)
            .putBoolean(KEY_AD_FILTER_SMART_BEHAVIOR, cfg.smartBehaviorEnabled)
            .putBoolean(KEY_AD_FILTER_DYNAMIC_OVERLAYS, cfg.filterDynamicOverlays)
            .putString(KEY_AD_FILTER_CUSTOM_HOSTS, cfg.customIgnoredHosts)
            .apply()
        syncAdFilterToRuntime(cfg)
        return cfg
    }

    fun formatAdFilterSummary(cfg: NativeAdFilterConfig): String {
        val presetName = when (cfg.preset) {
            "loose" -> "宽松"
            "strict" -> "严格"
            "custom" -> "自定义"
            else -> "标准"
        }
        val sizePart = if (cfg.tinyAdMp4Mb <= 0) "不限大小" else "<${cfg.tinyAdMp4Mb}MB"
        val durPart = if (cfg.tinyAdDurationSec <= 0) "不限时长" else "<${cfg.tinyAdDurationSec}秒"
        val hostCount = parseAdHostList(cfg.customIgnoredHosts).size
        val extras = ArrayList<String>(2)
        if (cfg.smartBehaviorEnabled) extras.add("智能特征")
        if (hostCount > 0) extras.add("${hostCount}自定义域名")
        val extraPart = if (extras.isEmpty()) "" else " · ${extras.joinToString(" · ")}"
        return "$presetName · $sizePart / $durPart$extraPart"
    }

    /** Returns true if URL matches domain-agnostic ad-tracker/click-redirect behavior signatures. */
    fun isSmartBehaviorAdUrl(url: String): Boolean {
        if (url.isBlank()) return false
        return SMART_BEHAVIOR_AD_REGEX.containsMatchIn(url)
    }

    /** Returns true ONLY if the stream URL host matches a domain explicitly added by the user in custom ad hosts. */
    fun isCustomBlockedAdHost(url: String): Boolean {
        if (url.isBlank()) return false
        val customHosts = cachedCustomAdHostList
        if (customHosts.isEmpty()) return false
        val h = extractHost(url).lowercase(Locale.US)
        if (h.isEmpty()) return false
        for (ig in customHosts) {
            if (ig.isNotEmpty() && (h == ig || h.endsWith(".$ig"))) return true
        }
        return false
    }

    /** Flags likely ad, preroll, teaser, live-cam banner, unknown ad-tracker redirects, or preview stream URLs. */
    @JvmOverloads
    fun isLikelyAdOrPreviewStreamUrl(url: String, extraIgnoredHosts: List<String> = emptyList()): Boolean {
        if (url.isBlank()) return false
        if (AD_OR_PREVIEW_STREAM_REGEX.containsMatchIn(url)) return true
        if (cachedAdFilterConfig.smartBehaviorEnabled && SMART_BEHAVIOR_AD_REGEX.containsMatchIn(url)) return true
        val customHosts = cachedCustomAdHostList
        if (extraIgnoredHosts.isNotEmpty() || customHosts.isNotEmpty()) {
            val h = extractHost(url).lowercase(Locale.US)
            if (h.isNotEmpty()) {
                for (raw in extraIgnoredHosts) {
                    val ig = raw.trim().lowercase(Locale.US)
                    if (ig.isNotEmpty() && (h == ig || h.endsWith(".$ig"))) return true
                }
                for (ig in customHosts) {
                    if (ig.isNotEmpty() && (h == ig || h.endsWith(".$ig"))) return true
                }
            }
        }
        return false
    }

    /** Drops ad/preview streams when real media exists, drops redundant .txt / same-host /stream/ proxies, and ranks best streams first. */
    fun rankAndFilterExtractedStreams(urls: List<String>, baseUrl: String): List<String> {
        val pool = urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (pool.isEmpty()) return pool
        val nonAdPool = pool.filter { !isLikelyAdOrPreviewStreamUrl(it) }
        val effectivePool = if (nonAdPool.isNotEmpty()) nonAdPool else pool
        if (effectivePool.size <= 1) return effectivePool
        val embedHost = extractHost(baseUrl).lowercase(Locale.US)
        val hasStandardMedia = effectivePool.any { Regex("\\.(?:m3u8|mp4|mpd)(?:[/?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        val hasExternalM3u8 = effectivePool.any { u ->
            val h = extractHost(u).lowercase(Locale.US)
            Regex("\\.m3u8(?:[/?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(u) && h.isNotEmpty() && (embedHost.isEmpty() || h != embedHost)
        }
        val filtered = effectivePool.filter { u ->
            val low = u.lowercase(Locale.US)
            val h = extractHost(u).lowercase(Locale.US)
            val isTxt = low.substringBefore('?').endsWith(".txt")
            val isSameHostProxy = hasExternalM3u8 && low.contains(".m3u8") && ((embedHost.isNotEmpty() && h == embedHost) || low.contains("/stream/"))
            (!hasStandardMedia || !isTxt) && !isSameHostProxy
        }
        val target = if (filtered.isNotEmpty()) filtered else effectivePool
        return target.sortedBy { u ->
            val adPenalty = if (isLikelyAdOrPreviewStreamUrl(u)) 100 else 0
            val low = u.lowercase(Locale.US)
            val h = extractHost(u).lowercase(Locale.US)
            when {
                low.contains(".m3u8") && h.isNotEmpty() && (embedHost.isEmpty() || h != embedHost) && !low.contains("/stream/") -> adPenalty + 0
                low.contains(".m3u8") -> adPenalty + 1
                low.contains(".mp4") -> adPenalty + 2
                low.contains(".mpd") -> adPenalty + 3
                else -> adPenalty + 4
            }
        }
    }

    /**
     * Extracts a login/signin redirect or genuine login-wall URL from a response page.
     * Normal public video sites always have a navbar "login" link, so we only flag a login wall
     * when the response actually redirected to a login path OR renders a password-form login gate.
     */
    fun extractLoginUrlFromResponse(rawText: String, finalUrl: String, baseUrl: String): String? {
        val loginPathRe = Regex("/(?:account/|member/|user/|auth/)?(?:login|signin|sign-in)(?:[/?#.]|$)", RegexOption.IGNORE_CASE)
        if (finalUrl.isNotBlank()) {
            try {
                if (loginPathRe.containsMatchIn(URL(finalUrl).path)) return finalUrl
            } catch (_: Throwable) {
            }
        }
        val trimmed = rawText.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("{") || trimmed.startsWith("[")) return null

        val hasPasswordForm = Regex("<input\\b[^>]*\\btype\\s*=\\s*['\"]?password['\"]?", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
        val hasLoginGateText = Regex(
            "(?:please\\s+(?:log|sign)\\s*in\\s+to\\s+(?:continue|watch|view)|login\\s+required|sign\\s*in\\s+required|members?\\s+only|请先登录|登录后(?:观看|查看|继续)|需要登录|会员登录)",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(trimmed)
        val looksLikeLoginWall = (hasPasswordForm && (trimmed.length < 40_000 || hasLoginGateText)) ||
            (hasLoginGateText && trimmed.length < 18_000)
        if (!looksLikeLoginWall) return null

        val cleanHrefRe = Regex(
            """\bhref\s*=\s*["']([^"'<>\s]+?/(?:account/|member/|user/|auth/)?(?:login|signin|sign-in)(?:[/?#.][^"'<>\s]*)?)["']""",
            RegexOption.IGNORE_CASE,
        )
        cleanHrefRe.find(trimmed)?.groupValues?.getOrNull(1)?.let { href ->
            val abs = resolveRelativeHttpUrl(baseUrl, href.trim())
            if (abs.isNotEmpty() && !abs.contains('"') && !abs.contains('\'')) return abs
        }
        return null
    }

    /** Handles /api/proxy.php need_captcha JSON by fetching ?action=captcha, solving arithmetic, and retrying once. */
    fun retryProxySearchWithMathCaptcha(
        targetUrl: String,
        body: String,
        origin: String,
        useProxy: Boolean,
        cookie: String = "",
    ): Pair<String, Boolean> {
        if (!targetUrl.contains("proxy.php", ignoreCase = true) ||
            !Regex("\"need_captcha\"\\s*:\\s*true", RegexOption.IGNORE_CASE).containsMatchIn(body)
        ) {
            return body to false
        }
        var capConn: HttpURLConnection? = null
        var retryConn: HttpURLConnection? = null
        return try {
            val u = URL(targetUrl)
            val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
            val captchaUrl = "${u.protocol}://${u.host}$portPart${u.path}?action=captcha"
            val activeCap = ProxyRouter.openConnection(URL(captchaUrl), useProxy)
            capConn = activeCap
            activeCap.requestMethod = "GET"
            activeCap.connectTimeout = 5000
            activeCap.readTimeout = 6000
            activeCap.setRequestProperty("Accept", "application/json,*/*")
            activeCap.setRequestProperty("Referer", "$origin/")
            if (cookie.isNotBlank()) activeCap.setRequestProperty("Cookie", cookie)
            if (activeCap.responseCode !in 200..299) return body to false
            val capJson = JSONObject(readBoundedUtf8(activeCap.inputStream ?: return body to false, 16_000))
            val answer = solveSimpleMathCaptcha(capJson.optString("question", "")) ?: return body to false
            val token = capJson.optString("token", "").trim()
            if (token.isEmpty()) return body to false

            val sep = if (targetUrl.contains('?')) '&' else '?'
            val retryUrl = "$targetUrl${sep}captcha=${Uri.encode(token)}&captcha_answer=${Uri.encode(answer.toString())}"
            val activeRetry = ProxyRouter.openConnection(URL(retryUrl), useProxy)
            retryConn = activeRetry
            activeRetry.requestMethod = "GET"
            activeRetry.connectTimeout = 5500
            activeRetry.readTimeout = 7500
            activeRetry.setRequestProperty("Accept", "application/json,*/*")
            activeRetry.setRequestProperty("Referer", "$origin/")
            if (cookie.isNotBlank()) activeRetry.setRequestProperty("Cookie", cookie)
            if (activeRetry.responseCode !in 200..299) return body to false
            val retryBody = readBoundedUtf8(activeRetry.inputStream ?: return body to false, 450_000)
            retryBody to true
        } catch (_: Throwable) {
            body to false
        } finally {
            try { capConn?.disconnect() } catch (_: Throwable) {}
            try { retryConn?.disconnect() } catch (_: Throwable) {}
        }
    }

    /** Actively probes /rss.xml, MacCMS RSS page 2, and /feed/ as zero-CAPTCHA search fallbacks. */
    fun probeRssFeedSearch(
        rawQuery: String,
        baseUrl: String,
        siteName: String = "",
        useProxy: Boolean = false,
        cookie: String = "",
    ): List<NativeVodSearchItem> {
        val origin = try {
            val u = URL(baseUrl)
            val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
            "${u.protocol}://${u.host}$portPart"
        } catch (_: Throwable) {
            return emptyList()
        }
        val feedPaths = listOf("/rss.xml", "/index.php/rss/index/page/2.xml", "/feed/")
        val allItems = ArrayList<NativeVodSearchItem>()
        val seen = HashSet<String>()
        for (fp in feedPaths) {
            var conn: HttpURLConnection? = null
            try {
                val activeConn = ProxyRouter.openConnection(URL("$origin$fp"), useProxy)
                conn = activeConn
                activeConn.requestMethod = "GET"
                activeConn.instanceFollowRedirects = true
                activeConn.connectTimeout = 4000
                activeConn.readTimeout = 5000
                activeConn.setRequestProperty("Referer", "$origin/")
                if (cookie.isNotBlank()) activeConn.setRequestProperty("Cookie", cookie)
                if (activeConn.responseCode !in 200..299) continue
                val body = readBoundedUtf8(activeConn.inputStream ?: continue, 300_000)
                extractItemsFromXmlFeed(body, origin, siteName, rawQuery).forEach { it ->
                    val key = it.detailUrl.trimEnd('/')
                    if (seen.add(key)) allItems.add(it)
                }
                if (allItems.size >= 6) break
            } catch (_: Throwable) {
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
        return allItems
    }

    fun extractEmbeddedStreamsFromHtml(html: String, baseUrl: String): List<String> {
        if (html.isBlank()) return emptyList()
        val found = LinkedHashSet<String>()

        // Collect extra decoded script payloads (rocket-lazyload, Dean Edwards packer, fromCharCode, atob, CryptoJS AES & JSON envelope)
        val scanTargets = ArrayList<String>(12)
        scanTargets.add(html)
        scanTargets.addAll(decodeRocketLazyScripts(html))
        scanTargets.addAll(unpackDeanEdwardsPacker(html))
        scanTargets.addAll(decodeFromCharCodeBlocks(html))
        scanTargets.addAll(decodeInlineAtobBlocks(html))
        scanTargets.addAll(decryptCryptoJsAesBlocks(html))
        scanTargets.addAll(decryptCryptoJsJsonEnvelope(html))
        val combinedExtras = if (scanTargets.size > 1) scanTargets.subList(1, scanTargets.size).toList() else emptyList()
        combinedExtras.forEach { extra ->
            if (extra.contains("function(p,a,c,k,e,")) scanTargets.addAll(unpackDeanEdwardsPacker(extra))
        }

        // 0. StreamTape robotlink / norobotlink assembly & WP-Script/RetroTube encoded server links
        extractStreamTapeUrl(html)?.let { found.add(it) }
        extractEncodedServerLinks(html, baseUrl).forEach { found.add(it) }

        for (source in scanTargets) {
            val unescaped = decodeEscapedJsText(source)

            // 1. MacCMS player_aaaa JSON object
            PLAYER_AAAA_OBJ_REGEX.find(source)?.groupValues?.getOrNull(1)?.let { jsonStr ->
                try {
                    val obj = JSONObject(jsonStr)
                    val enc = obj.optInt("encrypt", 0)
                    val rawU = obj.optString("url", "")
                    val decrypted = autoDecryptPlayUrl(rawU, enc, source)
                    if (decrypted.isNotEmpty()) {
                        found.add(decrypted)
                    }
                } catch (_: Throwable) {
                }
            }

            // 2. mac_url / MacPlayer.PlayUrl
            MAC_URL_REGEX.findAll(unescaped).forEach { m ->
                val raw = m.groupValues[1]
                val decrypted = autoDecryptPlayUrl(raw, 0, unescaped)
                if (decrypted.isNotEmpty()) found.add(decrypted)
            }

            // 3. <video> / <source> tags
            SOURCE_SRC_REGEX.findAll(unescaped).forEach { m ->
                val u = resolveRelativeHttpUrl(baseUrl, m.groupValues[1])
                if (u.isNotEmpty() && isDirectMediaUrl(u)) found.add(u)
            }

            // 4. Inline m3u8/mp4/mkv/flv links
            INLINE_MEDIA_URL_REGEX.findAll(unescaped).take(12).forEach { m ->
                val u = m.value.trim().trimEnd('"', '\'', ',', ';', ')', '}')
                if (u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)) {
                    found.add(u)
                }
            }
        }
        return rankAndFilterExtractedStreams(found.toList(), baseUrl)
    }

    private fun extractXmlTag(block: String, tag: String): String {
        val regex = synchronized(XML_TAG_CACHE) {
            XML_TAG_CACHE.getOrPut(tag) {
                Regex("<$tag[^>]*>(?:<!\\[CDATA\\[)?([\\s\\S]*?)(?:\\]\\]>)?</$tag>", RegexOption.IGNORE_CASE)
            }
        }
        val m = regex.find(block) ?: return ""
        return stripHtmlTagsCompact(m.groupValues[1], 600)
    }

    private fun parseCmsXmlVodItems(xml: String, siteName: String, rawBaseUrl: String): List<NativeVodSearchItem> {
        val out = ArrayList<NativeVodSearchItem>()
        XML_VIDEO_BLOCK_REGEX.findAll(xml).take(40).forEachIndexed { idx, m ->
            val block = m.groupValues[1]
            val title = extractXmlTag(block, "name")
            if (title.isEmpty()) return@forEachIndexed
            val id = extractXmlTag(block, "id").ifBlank { "$idx" }
            val pic = resolveRelativeHttpUrl(rawBaseUrl, extractXmlTag(block, "pic"))
            val typeName = extractXmlTag(block, "type")
            val year = extractXmlTag(block, "year")
            val area = extractXmlTag(block, "area")
            val note = extractXmlTag(block, "note")
            val director = extractXmlTag(block, "director")
            val actor = extractXmlTag(block, "actor")
            val des = extractXmlTag(block, "des")
            val ddRegex = Regex("<dd[^>]*flag\\s*=\\s*['\"]([^'\"]*)['\"][^>]*>(?:<!\\[CDATA\\[)?([\\s\\S]*?)(?:\\]\\]>)?</dd>", RegexOption.IGNORE_CASE)
            val fromList = ArrayList<String>()
            val urlList = ArrayList<String>()
            ddRegex.findAll(block).forEach { dm ->
                fromList.add(dm.groupValues[1].ifBlank { "XML线路" })
                urlList.add(dm.groupValues[2].trim())
            }
            val lines = if (urlList.isNotEmpty()) {
                parseVodPlayLines(fromList.joinToString("$$$"), urlList.joinToString("$$$"))
            } else {
                emptyList()
            }
            out.add(
                NativeVodSearchItem(
                    id = id,
                    title = title,
                    posterUrl = pic,
                    remarks = note,
                    typeName = typeName,
                    year = year,
                    area = area,
                    playLines = lines,
                    sourceSiteName = siteName.ifBlank { extractHost(rawBaseUrl) },
                    sourceBaseUrl = rawBaseUrl,
                    director = director,
                    actors = actor,
                    plot = des,
                    engineTag = "CMS-XML",
                )
            )
        }
        return out
    }

    /**
     * Pure-native SSR Hydration extractor (Phase 31):
     * Parses __NEXT_DATA__, __INITIAL_STATE__, __NUXT__, and Schema.org JSON-LD blocks.
     */
    fun extractSsrHydrationVodItems(
        html: String,
        siteName: String,
        baseUrl: String,
        keyword: String = "",
    ): List<NativeVodSearchItem> {
        if (html.isBlank()) return emptyList()
        val results = ArrayList<NativeVodSearchItem>()
        val seenTitles = HashSet<String>()
        val kwLower = keyword.trim().lowercase(Locale.US)

        fun collectFromJsonNode(node: Any?, depth: Int) {
            if (node == null || depth > 7 || results.size >= 30) return
            when (node) {
                is JSONArray -> {
                    val limit = minOf(node.length(), 40)
                    for (i in 0 until limit) {
                        collectFromJsonNode(node.opt(i), depth + 1)
                    }
                }
                is JSONObject -> {
                    val rawTitle = node.optString("vod_name", "")
                        .ifBlank { node.optString("title", "") }
                        .ifBlank { node.optString("name", "") }
                        .trim()
                    val rawUrl = node.optString("url", "")
                        .ifBlank { node.optString("detailUrl", "") }
                        .ifBlank { node.optString("href", "") }
                        .ifBlank { node.optString("slug", "") }
                        .trim()
                    val rawPic = node.optString("vod_pic", "")
                        .ifBlank { node.optString("poster", "") }
                        .ifBlank { node.optString("cover", "") }
                        .ifBlank { node.optString("image", "") }
                        .ifBlank { node.optString("thumbnailUrl", "") }
                        .trim()
                    val rawStream = node.optString("contentUrl", "")
                        .ifBlank { node.optString("streamUrl", "") }
                        .ifBlank { node.optString("playUrl", "") }
                        .trim()
                    val typeTag = node.optString("@type", "")
                    val looksLikeMedia = typeTag.equals("Movie", ignoreCase = true) ||
                        typeTag.equals("TVSeries", ignoreCase = true) ||
                        typeTag.equals("VideoObject", ignoreCase = true) ||
                        node.has("vod_id") || node.has("vod_play_url") ||
                        (rawTitle.length in 2..80 && (rawPic.isNotBlank() || rawStream.isNotBlank()) && rawUrl.isNotBlank())

                    if (looksLikeMedia && rawTitle.isNotBlank()) {
                        val titleKey = rawTitle.lowercase(Locale.US)
                        val kwOk = kwLower.isEmpty() || titleKey.contains(kwLower)
                        if (kwOk && seenTitles.add(titleKey)) {
                            val playLines = if (node.has("vod_play_url")) {
                                parseVodPlayLines(node.optString("vod_play_from", "SSR"), node.optString("vod_play_url", ""))
                            } else if (rawStream.isNotBlank()) {
                                val dec = autoDecryptPlayUrl(rawStream, 0, html).ifBlank { resolveRelativeHttpUrl(baseUrl, rawStream) }
                                if (dec.isNotBlank()) {
                                    listOf(
                                        NativeVodPlayLine(
                                            lineName = "SSR直链",
                                            episodes = listOf(NativeVodEpisode("正片", dec, isHlsStreamUrl(dec))),
                                            hasDirectStream = isDirectMediaUrl(dec),
                                        )
                                    )
                                } else emptyList()
                            } else emptyList()
                            val detailAbs = resolveRelativeHttpUrl(baseUrl, rawUrl)
                            results.add(
                                NativeVodSearchItem(
                                    id = node.optString("vod_id", "").ifBlank { node.optString("id", "ssr_${results.size}") },
                                    title = stripHtmlTagsCompact(rawTitle, 90),
                                    posterUrl = resolveRelativeHttpUrl(baseUrl, rawPic),
                                    remarks = node.optString("vod_remarks", "").ifBlank { node.optString("remarks", "") }.trim(),
                                    typeName = node.optString("type_name", "").ifBlank { typeTag }.trim(),
                                    year = node.optString("vod_year", "").ifBlank { node.optString("year", "") }.trim(),
                                    area = node.optString("vod_area", "").ifBlank { node.optString("area", "") }.trim(),
                                    playLines = playLines,
                                    sourceSiteName = siteName.ifBlank { extractHost(baseUrl) },
                                    sourceBaseUrl = baseUrl,
                                    score = node.optString("vod_score", "").ifBlank { node.optString("ratingValue", "") }.trim(),
                                    director = node.optString("vod_director", "").trim(),
                                    actors = node.optString("vod_actor", "").trim(),
                                    plot = stripHtmlTagsCompact(
                                        node.optString("vod_content", "").ifBlank { node.optString("description", "") },
                                        500,
                                    ),
                                    detailUrl = detailAbs,
                                    engineTag = "SSR",
                                )
                            )
                        }
                    }
                    val keys = node.keys()
                    var keyCount = 0
                    while (keys.hasNext() && keyCount < 35 && results.size < 30) {
                        val k = keys.next()
                        keyCount++
                        val child = node.opt(k)
                        if (child is JSONObject || child is JSONArray) {
                            collectFromJsonNode(child, depth + 1)
                        }
                    }
                }
            }
        }

        NEXT_DATA_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()?.let { raw ->
            try { collectFromJsonNode(JSONObject(raw), 0) } catch (_: Throwable) {}
        }
        LD_JSON_REGEX.findAll(html).take(6).forEach { m ->
            val raw = m.groupValues[1].trim()
            try {
                if (raw.startsWith("[")) collectFromJsonNode(JSONArray(raw), 0)
                else if (raw.startsWith("{")) collectFromJsonNode(JSONObject(raw), 0)
            } catch (_: Throwable) {}
        }
        WINDOW_STATE_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()?.let { raw ->
            try { collectFromJsonNode(JSONObject(raw), 0) } catch (_: Throwable) {}
        }
        // Nuxt 3 <script id="__NUXT_DATA__">[...]</script> devalue reference array decoding
        val nuxtDataRe = Regex("<script[^>]+id\\s*=\\s*['\"]__NUXT_DATA__['\"][^>]*>([\\s\\S]*?)</script>", RegexOption.IGNORE_CASE)
        nuxtDataRe.find(html)?.groupValues?.getOrNull(1)?.trim()?.let { raw ->
            if (raw.startsWith("[")) {
                try {
                    val decoded = decodeNuxtDevaluePayload(JSONArray(raw))
                    collectFromJsonNode(decoded, 0)
                } catch (_: Throwable) {}
            }
        }
        return results
    }

    /** Decodes Nuxt 3 devalue reference-indexed JSON arrays (Reactive, ShallowReactive, Ref, Set, Map, Date). */
    fun decodeNuxtDevaluePayload(arr: JSONArray): Any? {
        if (arr.length() == 0) return arr
        val cache = HashMap<Int, Any?>()
        fun resolve(rawRef: Any?, depth: Int): Any? {
            if (rawRef !is Int) return rawRef
            if (rawRef < 0 || rawRef >= arr.length() || depth > 32) return null
            if (cache.containsKey(rawRef)) return cache[rawRef]
            val value = arr.opt(rawRef)
            if (value == null || value === JSONObject.NULL) return null
            return when (value) {
                is JSONArray -> {
                    if (value.length() >= 1 && value.opt(0) is String) {
                        val tag = value.optString(0)
                        if (tag == "Reactive" || tag == "ShallowReactive" || tag == "Ref" || tag == "ShallowRef") {
                            val inner = if (value.length() >= 2) resolve(value.opt(1), depth + 1) else null
                            cache[rawRef] = inner
                            return inner
                        }
                        if (tag == "EmptyRef" || tag == "EmptyShallowRef" || tag == "null") {
                            cache[rawRef] = null
                            return null
                        }
                        if (tag == "Date" && value.length() >= 2 && value.opt(1) is String) {
                            val d = value.optString(1)
                            cache[rawRef] = d
                            return d
                        }
                        if (tag == "Set") {
                            val out = JSONArray()
                            cache[rawRef] = out
                            for (i in 1 until value.length()) {
                                val el = resolve(value.opt(i), depth + 1)
                                if (el != null) out.put(el)
                            }
                            return out
                        }
                        if (tag == "Map") {
                            val out = JSONObject()
                            cache[rawRef] = out
                            var i = 1
                            while (i + 1 < value.length()) {
                                val k = resolve(value.opt(i), depth + 1)?.toString() ?: ""
                                if (k.isNotEmpty()) out.put(k, resolve(value.opt(i + 1), depth + 1) ?: JSONObject.NULL)
                                i += 2
                            }
                            return out
                        }
                    }
                    val out = JSONArray()
                    cache[rawRef] = out
                    for (i in 0 until value.length()) {
                        out.put(resolve(value.opt(i), depth + 1) ?: JSONObject.NULL)
                    }
                    out
                }
                is JSONObject -> {
                    val out = JSONObject()
                    cache[rawRef] = out
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        out.put(k, resolve(value.opt(k), depth + 1) ?: JSONObject.NULL)
                    }
                    out
                }
                else -> value
            }
        }
        return resolve(0, 0)
    }

    /** Parses multi-source Proxy Aggregator JSON payloads (/api/proxy.php?action=home). */
    fun extractProxyAggregatorItems(homePayload: JSONObject, origin: String, siteName: String = ""): List<NativeVodSearchItem> {
        val cats = homePayload.optJSONObject("categories") ?: return emptyList()
        val items = ArrayList<NativeVodSearchItem>()
        val seen = HashSet<String>()
        val keys = cats.keys()
        while (keys.hasNext() && items.size < 40) {
            val catName = keys.next()
            val arr = cats.optJSONArray(catName) ?: continue
            for (i in 0 until minOf(arr.length(), 20)) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("vod_name", obj.optString("title", obj.optString("name", ""))).trim()
                val rawUrl = obj.optString("url", obj.optString("detailUrl", "")).trim()
                if (title.isEmpty() || !seen.add(title.lowercase(Locale.US))) continue
                val pic = resolveRelativeHttpUrl(origin, obj.optString("vod_pic", obj.optString("poster", obj.optString("pic", ""))))
                val detail = if (rawUrl.isNotEmpty()) resolveRelativeHttpUrl(origin, rawUrl) else origin
                val playLines = if (obj.has("vod_play_url")) {
                    parseVodPlayLines(obj.optString("vod_play_from", catName), obj.optString("vod_play_url", ""))
                } else emptyList()
                items.add(
                    NativeVodSearchItem(
                        id = obj.optString("vod_id", obj.optString("id", "proxy_${items.size}")),
                        title = stripHtmlTagsCompact(title, 90),
                        posterUrl = pic,
                        remarks = obj.optString("vod_remarks", catName).trim(),
                        typeName = obj.optString("type_name", catName).trim(),
                        year = obj.optString("vod_year", "").trim(),
                        area = obj.optString("vod_area", "").trim(),
                        playLines = playLines,
                        sourceSiteName = siteName.ifBlank { extractHost(origin) },
                        sourceBaseUrl = origin,
                        detailUrl = detail,
                        engineTag = "PROXY",
                    )
                )
            }
        }
        return items
    }

    private val HTML_LANG_ATTR_RE = Regex("""<html\b[^>]*\blang\s*=\s*["']?([a-zA-Z_-]{2,12})""", RegexOption.IGNORE_CASE)
    private val NON_VIDEO_CARD_PATH_RE = Regex(
        """/(?:login|signin|sign-?in|signup|sign-?up|register|registration|logout|signout|sign-?out|auth|oauth|account|accounts|password|forgot-?password|reset-?password|change-?password|verify|verification|otp|2fa|age-?verify|privacy|terms|policy|legal|copyright|2257|dmca|disclaimer|takedown|sitemap|contact|about|help|faq|support|feedback|report|abuse|advertise|advertising|banner|sponsor|sponsored|affiliate|affiliates|partner|partners|careers|press|donate|donation|vip|pricing|subscribe|unsubscribe|upgrade|billing|checkout|cookie|cookies|gdpr|settings|preferences|profile|notifications?|messages?|inbox|bookmarks?|watchlist|history|rss|feed|download-?app|mobile-?app|cdn-cgi)(?:/|$|\?|[-_.]|\.html?)""",
        RegexOption.IGNORE_CASE,
    )
    private val NON_DETAIL_LINK_RE = Regex(
        """/(?:vodtype|vodshow|vodsearch|type|show|cat|category|categories|genre|genres|tag|tags|actor|actors|director|directors|star|stars|area|region|year|lang|login|signin|signup|register|logout|user|member|account|history|download|app|about|contact|privacy|terms|feedback|gbook|comment|search|advertise|advertising|banner|sponsor|promo|dmca|faq|support|donate|pricing|vip|upgrade|cdn-cgi|static|assets)(?:/|$|\?|[-_.])""",
        RegexOption.IGNORE_CASE,
    )
    private val DYNAMIC_CODE_SLUG_RE = Regex(
        """^/(?:[a-z0-9]{1,10}/){0,3}(?:fc2-?ppv-?\d{5,8}|[a-z]{2,8}-\d{2,6}|\d{6}[-_]\d{2,4})(?:-[a-z0-9-]+)?(?:\.html?)?/?$""",
        RegexOption.IGNORE_CASE,
    )
    private val ACTION_TITLE_NOISE_RE = Regex(
        """^(?:立即播放|在线播放|马上观看|开始播放|播放|正片|详情|查看详情|影片详情|剧情简介|更多|展开|收起|收藏|下载|分享|watch\s*now|play\s*now|play|watch|details?|view\s*details?|more|download|trailer)$""",
        RegexOption.IGNORE_CASE,
    )
    private val CARD_TITLE_NOISE_RE = Regex(
        """^(?:trailer|teaser|play|play\s*now|watch|watch\s*(?:now|the\s*trailer|online|free)|preview|more|read\s*more|load\s*more|show\s*more|show\s*less|view\s*all|see\s*all|details?|view\s*details?|download|upload|share|save|delete|edit|apply|reset|filter|sort|submit|cancel|confirm|dismiss|close|ok|okay|yes|no|retry|continue|back|go\s*back|next|prev|previous|next\s*page|previous\s*page|loading\.{0,3}|please\s*wait\.{0,3}|skip(?:\s*ad)?|advertisement|sponsored|promoted|register|registration|login|log\s*in|sign\s*in|sign\s*up|logout|log\s*out|sign\s*out|password|username|email|account|my\s*account|profile|settings|preferences|notifications?|inbox|messages?|bookmarks?|favorites?|favourites?|history|watchlist|subscribe|unsubscribe|premium|vip|upgrade|pricing|billing|checkout|donate|donation|home|menu|search|categories|tags?|actors?|models?|genres?|studios?|labels?|series|rankings?|popular|trending|latest|newest|featured|recommended|random|about|contact|help|faq|support|feedback|report|abuse|legal|privacy|terms|policy|cookies?|disclaimer|copyright|dmca|sitemap|rss|feed|blog|news|press|careers?|partners?|affiliates?|advertise|advertising|webmasters?|developers?|api|language|languages|english|japanese|chinese|korean|thai|vietnamese|indonesian|malay|german|french|spanish|portuguese|russian|日本語|한국어|中文|简体中文|繁體中文|英文|英语|日文|日语|韩文|韩语|字幕|中字|无码|有码|预告|预告片|播放|立即播放|观看|马上观看|详情|查看|查看详情|更多|加载更多|展开|收起|收藏|下载|分享|提交|取消|确定|确认|关闭|返回|重试|继续|上一页|下一页|跳过|跳过广告|广告|推广|登录|登入|登出|退出|注册|密码|账号|账户|设置|关于|联系|帮助|客服|反馈|举报|投诉|版权|声明|隐私|条款|协议|首页|菜单|搜索|分类|标签|排行|最新|热门|推荐|历史|订阅|会员|赞助|友链)$""",
        RegexOption.IGNORE_CASE,
    )
    private val UI_OR_ACCOUNT_NOISE_RE = Regex(
        """(?:\blogin\s+to\s+(?:your\s+)?account\b|\blog\s*in\s+to\b|\bsign\s*in\s+to\b|\bsign\s*up\s+(?:for|now|free)\b|\bcreate\s+(?:an?\s+)?account\b|\bregister\s+(?:an?\s+account|now|for\s+free)\b|\bforgot\s+(?:your\s+)?password\b|\breset\s+(?:your\s+)?password\b|\bremember\s+me\b|\bmy\s+account\b|\baccount\s+(?:settings?|verification|recovery|center)\b|\buser\s+(?:center|profile|panel|dashboard|agreement)\b|\bmember(?:s)?\s+(?:login|area|center|only|access)\b|\bcopyright\b|©|\ball\s+rights\s+reserved\b|\b2257\s+(?:compliance|statement)\b|\bprivacy\s+(?:policy|notice|statement)\b|\bterms\s+(?:of\s+(?:service|use)|and\s+conditions|&\s*conditions)\b|\bdisclaimer\b|\bdmca\b|\bcookie\s+(?:settings?|policy|consent|preferences?)\b|\baccept\s+(?:all\s+)?cookies?\b|\bcontact\s+us\b|\babout\s+us\b|\badvertise\s+(?:on|with\s+us)\b|\byour\s+banner\s+here\b|\bbuy\s+ads?\b|\bage\s+verification\b|\bverify\s+(?:your\s+age|you\s+are\s+(?:human|18))\b|\bare\s+you\s+(?:over\s+)?18\b|\benable\s+(?:javascript|cookies)\b|\bchecking\s+your\s+browser\b|\bjust\s+a\s+moment\b|\bpage\s+not\s+found\b|\b404\s+not\s+found\b|登录(?:账号|账户|您的账号|会员)?|立即登录|会员登录|免费注册|注册账号|忘记密码|找回密码|重置密码|退出登录|会员中心|个人中心|版权所有|版权声明|免责声明|隐私政策|隐私条款|服务条款|使用条款|法律声明|联系我们|关于我们|意见反馈|年龄验证|安全验证|人机验证|广告投放|广告合作|商务合作|广告位|友情链接|下载\s*app|客户端下载|ログイン|ログアウト|新規登録|会員登録|パスワード|プライバシーポリシー|利用規約|著作権)""",
        RegexOption.IGNORE_CASE,
    )
    private val AD_OR_NOISE_TITLE_RE = Regex(
        """(?:\badvertise\s+on\b|\byour\s+banner\s+here\b|\bbanner\s+ad\b|\bplace\s+your\s+ad\b|\bbuy\s+ads?\b|\badvertising\b|\bsponsored\b|\bsponsorship\b|\bcontact\s+us\b|\bdmca\b|\bprivacy\s+policy\b|\bterms\s+of\s+(?:service|use)\b|\blog\s*in\b|\bsign\s*in\b|\bsign\s*up\b|\blog\s*out\b|\bforgot\s+(?:your\s+)?password\b|\breset\s+password\b|\bmy\s+account\b|\bage\s+verification\b|\bcookie\s+(?:settings?|policy|consent)\b|\benable\s+javascript\b|广告投放|联系广告|商务合作|广告位|赞助商|登录账号|立即登录|免费注册|注册账号|忘记密码|找回密码|退出登录|会员中心|个人中心|年龄验证)""",
        RegexOption.IGNORE_CASE,
    )
    private val PURE_SYMBOL_TITLE_RE = Regex("""^[\s©®™℗\d.,:/\\|•·\-–—_()\[\]{}!?]+$""")
    private val KEYWORD_CJK_STOPWORDS_RE = Regex(
        """(?:中文字幕|无码破解|无码流出|无码|有码|高清|超清|蓝光|完整版|未删减|在线观看|免费观看|全集|正片|国语|粤语|日语|英语|中字|双语|熟肉|生肉|预告|花絮)""",
        RegexOption.IGNORE_CASE,
    )
    private val KEYWORD_GENERIC_CJK = setOf(
        "高清", "超清", "蓝光", "完整版", "正片", "预告", "花絮", "中文字幕", "无码", "有码",
        "电影", "电视剧", "动漫", "综艺", "短剧", "最新", "热门", "推荐", "全部", "视频", "详情", "播放",
    )
    private val KEYWORD_EN_STOPWORDS = setOf(
        "the", "and", "for", "with", "from", "that", "this", "into", "over", "under", "your", "our",
        "new", "hot", "free", "full", "video", "videos", "movie", "movies", "watch", "online", "stream",
        "uncensored", "leak", "leaked", "sub", "subs", "eng", "subbed", "english", "chinese", "japanese",
        "korean", "official", "episode", "season", "part", "hd", "fhd", "uhd", "raw", "rip",
    )

    /** Detects site language from html[lang] first, then kana/hangul/cjk character ratios. */
    fun detectSiteLanguage(html: String): String {
        val sample = html.take(32_000)
        val langAttr = HTML_LANG_ATTR_RE.find(sample)?.groupValues?.getOrNull(1)?.lowercase(Locale.US).orEmpty()
        when {
            langAttr.startsWith("zh") -> return "zh"
            langAttr.startsWith("ja") -> return "ja"
            langAttr.startsWith("ko") -> return "ko"
            langAttr.startsWith("en") -> return "en"
        }
        val text = stripHtmlTagsCompact(sample, 4000)
        var cjk = 0
        var kana = 0
        var hangul = 0
        for (ch in text) {
            val code = ch.code
            when {
                code in 0x3040..0x30FF -> kana++
                code in 0xAC00..0xD7AF -> hangul++
                code in 0x4E00..0x9FFF -> cjk++
            }
        }
        if (kana > 8) return "ja"
        if (hangul > 8) return "ko"
        if (cjk > 8) return "zh"
        return "en"
    }

    /** Returns true if a URL path clearly belongs to auth, legal, account, footer, or utility pages. */
    fun isNonVideoCardUrl(rawUrl: String): Boolean {
        if (rawUrl.isBlank()) return false
        val path = try {
            if (rawUrl.startsWith("http://", ignoreCase = true) || rawUrl.startsWith("https://", ignoreCase = true)) {
                URL(rawUrl).path
            } else {
                rawUrl
            }
        } catch (_: Throwable) {
            rawUrl
        }
        return NON_VIDEO_CARD_PATH_RE.containsMatchIn(path)
    }

    /** Returns true if a card title is UI chrome, action button, auth prompt, copyright/legal notice, or ad copy. */
    fun isUiOrAccountNoiseTitle(title: String): Boolean {
        val clean = title.replace(WHITESPACE_REGEX, " ").trim()
        if (clean.isEmpty()) return true
        if (PURE_SYMBOL_TITLE_RE.matches(clean)) return true
        return CARD_TITLE_NOISE_RE.matches(clean) || UI_OR_ACCOUNT_NOISE_RE.containsMatchIn(clean)
    }

    /** Returns true if a card/link title looks like an action button or site ad/banner/legal/auth entry. */
    fun isAdOrNoiseTitle(title: String): Boolean {
        val clean = title.replace(WHITESPACE_REGEX, " ").trim()
        if (clean.isEmpty()) return true
        return ACTION_TITLE_NOISE_RE.matches(clean) ||
            AD_OR_NOISE_TITLE_RE.containsMatchIn(clean) ||
            isUiOrAccountNoiseTitle(clean)
    }

    /** Matches dynamic locale/shard-prefixed code slug detail URLs (e.g. `/dm43/en/club-176`, `/abw-252-rm`). */
    fun isDynamicCodeSlugHref(rawHref: String): Boolean {
        if (rawHref.isBlank()) return false
        val rawPath = try {
            if (rawHref.startsWith("http://", ignoreCase = true) || rawHref.startsWith("https://", ignoreCase = true)) {
                URL(rawHref).path
            } else {
                rawHref
            }
        } catch (_: Throwable) {
            return false
        }
        val pathname = rawPath.substringBefore('?').substringBefore('#')
        if (pathname.isEmpty() || NON_DETAIL_LINK_RE.containsMatchIn(pathname) || isNonVideoCardUrl(pathname)) return false
        return DYNAMIC_CODE_SLUG_RE.matches(pathname)
    }

    /** Matches a query against a URL only when the URL is a real video detail page. */
    fun urlMatchesDetailQuery(url: String, query: String): Boolean {
        val cleanQ = query.trim().lowercase(Locale.US)
        if (url.isBlank() || cleanQ.isEmpty() || NON_DETAIL_LINK_RE.containsMatchIn(url) || isNonVideoCardUrl(url)) return false
        val normUrl = url.lowercase(Locale.US).replace(Regex("[^a-z0-9\\u4e00-\\u9fff]+"), "")
        val normQ = cleanQ.replace(Regex("[^a-z0-9\\u4e00-\\u9fff]+"), "")
        return normQ.isNotEmpty() && normUrl.contains(normQ)
    }

    /** Sanitizes a SiteStreamLinkProfile JSON object (safe keys, CDN hosts, bounded TTL). */
    fun sanitizeSiteStreamLinkProfile(raw: JSONObject?): JSONObject? {
        if (raw == null) return null
        val primaryType = raw.optString("primaryType", "").trim()
        if (primaryType !in setOf("static_direct", "header_or_cookie", "signed_expiring")) return null
        val rawStrategy = raw.optString("preferredStrategy", "").trim()
        val preferredStrategy = if (rawStrategy in setOf("direct", "direct_with_headers", "silent_sniff", "browser_verify")) {
            rawStrategy
        } else {
            when (primaryType) {
                "signed_expiring" -> "silent_sniff"
                "header_or_cookie" -> "direct_with_headers"
                else -> "direct"
            }
        }
        val keyRe = Regex("^[a-zA-Z0-9_.-]{1,40}$")
        val hostRe = Regex("^[a-zA-Z0-9.-]{3,120}$")
        val sigKeys = ArrayList<String>()
        raw.optJSONArray("signatureKeys")?.let { arr ->
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val k = arr.optString(i, "").trim()
                if (keyRe.matches(k) && seen.add(k) && sigKeys.size < 6) sigKeys.add(k)
            }
        }
        val cdnHosts = ArrayList<String>()
        raw.optJSONArray("sampleCdnHosts")?.let { arr ->
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val h = arr.optString(i, "").trim().lowercase(Locale.US)
                if (hostRe.matches(h) && seen.add(h) && cdnHosts.size < 4) cdnHosts.add(h)
            }
        }
        val ttlRaw = raw.optDouble("typicalTtlSeconds", 0.0)
        val ttl = if (ttlRaw.isFinite() && ttlRaw > 0 && ttlRaw <= 30.0 * 86400.0) ttlRaw.toInt() else 0
        val reason = raw.optString("reason", "").trim().take(140)
        val observed = raw.optInt("observedCount", 1).coerceAtLeast(1)
        val updated = raw.optString("lastUpdatedAt", "").trim().ifBlank { formatIsoUtc(System.currentTimeMillis()) }
        return JSONObject().apply {
            put("primaryType", primaryType)
            put("preferredStrategy", preferredStrategy)
            if (ttl > 0) put("typicalTtlSeconds", ttl)
            if (sigKeys.isNotEmpty()) put("signatureKeys", JSONArray(sigKeys))
            if (cdnHosts.isNotEmpty()) put("sampleCdnHosts", JSONArray(cdnHosts))
            if (raw.optBoolean("requiresReferer", false)) put("requiresReferer", true)
            if (raw.optBoolean("requiresCookie", false)) put("requiresCookie", true)
            if (reason.isNotEmpty()) put("reason", reason)
            put("observedCount", observed)
            put("lastUpdatedAt", updated)
        }
    }

    /** Merges two SiteStreamLinkProfile records keeping the stricter type and combined CDN/key hints. */
    fun mergeSyncedStreamLinkProfiles(aRaw: JSONObject?, bRaw: JSONObject?): JSONObject? {
        val a = sanitizeSiteStreamLinkProfile(aRaw)
        val b = sanitizeSiteStreamLinkProfile(bRaw)
        if (a == null) return b
        if (b == null) return a
        val aTs = parseIsoEpochMs(a.optString("lastUpdatedAt", ""))
        val bTs = parseIsoEpochMs(b.optString("lastUpdatedAt", ""))
        val newer = if (bTs >= aTs) b else a
        val older = if (bTs >= aTs) a else b
        fun rank(t: String): Int = when (t) {
            "signed_expiring" -> 3
            "header_or_cookie" -> 2
            else -> 1
        }
        val nType = newer.optString("primaryType", "static_direct")
        val oType = older.optString("primaryType", "static_direct")
        val primaryType = if (rank(nType) >= rank(oType)) nType else oType
        val mergedKeys = LinkedHashSet<String>()
        listOf(newer, older).forEach { src ->
            src.optJSONArray("signatureKeys")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val k = arr.optString(i, "").trim()
                    if (k.isNotEmpty() && mergedKeys.size < 6) mergedKeys.add(k)
                }
            }
        }
        val mergedHosts = LinkedHashSet<String>()
        listOf(newer, older).forEach { src ->
            src.optJSONArray("sampleCdnHosts")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val h = arr.optString(i, "").trim().lowercase(Locale.US)
                    if (h.isNotEmpty() && mergedHosts.size < 4) mergedHosts.add(h)
                }
            }
        }
        val reqRef = newer.optBoolean("requiresReferer", false) || older.optBoolean("requiresReferer", false)
        val reqCookie = newer.optBoolean("requiresCookie", false) || older.optBoolean("requiresCookie", false)
        val strategy = when {
            reqCookie -> "browser_verify"
            primaryType == "signed_expiring" -> "silent_sniff"
            primaryType == "header_or_cookie" || reqRef -> "direct_with_headers"
            else -> "direct"
        }
        val nTtl = newer.optInt("typicalTtlSeconds", 0)
        val oTtl = older.optInt("typicalTtlSeconds", 0)
        val mergedTtl = when {
            nTtl > 0 && oTtl > 0 -> ((nTtl + oTtl) / 2.0).toInt()
            nTtl > 0 -> nTtl
            else -> oTtl
        }
        val reason = newer.optString("reason", "").ifBlank { older.optString("reason", "") }
        return JSONObject().apply {
            put("primaryType", primaryType)
            put("preferredStrategy", strategy)
            if (mergedTtl > 0) put("typicalTtlSeconds", mergedTtl)
            if (mergedKeys.isNotEmpty()) put("signatureKeys", JSONArray(mergedKeys.toList()))
            if (mergedHosts.isNotEmpty()) put("sampleCdnHosts", JSONArray(mergedHosts.toList()))
            if (reqRef) put("requiresReferer", true)
            if (reqCookie) put("requiresCookie", true)
            if (reason.isNotEmpty()) put("reason", reason)
            put("observedCount", maxOf(a.optInt("observedCount", 1), b.optInt("observedCount", 1)))
            put("lastUpdatedAt", newer.optString("lastUpdatedAt", formatIsoUtc(System.currentTimeMillis())))
        }
    }

    /** Merges incoming memory records with existing ones, preserving and intelligently merging streamLinkProfile. */
    private fun mergeMemoryRecordsWithStreamLinkProfiles(existing: JSONArray?, incoming: JSONArray): JSONArray {
        val existingByHost = LinkedHashMap<String, JSONObject>()
        if (existing != null) {
            for (i in 0 until existing.length()) {
                val obj = existing.optJSONObject(i) ?: continue
                val h = readMemoryHostFromJson(obj)
                if (h.isNotEmpty()) existingByHost[h] = ensureMemoryDualKeys(copyJsonObject(obj), h)
            }
        }
        val mergedByHost = LinkedHashMap<String, JSONObject>(existingByHost)
        for (i in 0 until incoming.length()) {
            val inc = incoming.optJSONObject(i) ?: continue
            val h = readMemoryHostFromJson(inc)
            if (h.isEmpty()) continue
            val copy = ensureMemoryDualKeys(copyJsonObject(inc), h)
            val old = existingByHost[h]
            val mergedProfile = mergeSyncedStreamLinkProfiles(
                old?.optJSONObject("streamLinkProfile"),
                copy.optJSONObject("streamLinkProfile"),
            )
            if (mergedProfile != null) {
                copy.put("streamLinkProfile", mergedProfile)
            }
            mergedByHost[h] = copy
        }
        val out = JSONArray()
        mergedByHost.values.forEach { out.put(it) }
        return out
    }

    /** Extracts a deduplicated pool of search-worthy keywords from homepage sample cards (title, url). */
    fun extractSuggestedKeywordPool(samples: List<Pair<String, String>>): List<String> {
        val pool = ArrayList<String>()
        val seen = HashSet<String>()
        fun addUnique(raw: String?) {
            val clean = raw?.trim().orEmpty()
            if (clean.length < 2) return
            val key = clean.lowercase(Locale.US).replace(Regex("[\\s\\-_·•:：./]+"), "")
            if (key.isEmpty() || !seen.add(key)) return
            pool.add(clean)
        }
        val titleCodeRe = Regex("""\b([a-z]{2,6})[-_\s](\d{2,6})\b""", RegexOption.IGNORE_CASE)
        val urlCodeRe = Regex("""/(?:[a-z0-9]{1,10}/){0,3}([a-z]{2,6}-\d{2,6})(?:-[a-z0-9-]+)?(?:\.html?)?/?(?:[?#].*)?$""", RegexOption.IGNORE_CASE)
        val badCodePrefixes = setOf("EP", "CH", "HD", "NO", "VOL", "PT", "PART", "SEASON", "SS", "SE")
        val bracketsRe = Regex("""\s*(?:\[[^\]]{1,24}\]|【[^】]{1,24}】|\([^)]{1,18}\)|（[^）]{1,18}）)\s*""")
        val yearResRe = Regex("""\b(?:19|20)\d{2}\b|\b(?:2160p|1080p|720p|480p|4k|8k)\b""", RegexOption.IGNORE_CASE)
        val punctRe = Regex("""[《》「」『』【】()（）\[\]:：·•,，。!！?？"'“”‘’|\\/]+""")
        val cjkSegRe = Regex("""[\u4e00-\u9fff]{2,8}""")
        val alnumRe = Regex("""^[a-z0-9]+$""", RegexOption.IGNORE_CASE)
        val digitsRe = Regex("""^\d+$""")

        for ((title, url) in samples) {
            if (isAdOrNoiseTitle(title) || isNonVideoCardUrl(url)) continue
            val rawTitle = title.replace(bracketsRe, " ").replace(yearResRe, " ").replace(KEYWORD_CJK_STOPWORDS_RE, " ").replace(WHITESPACE_REGEX, " ").trim()
            val tc = titleCodeRe.find(rawTitle)
            if (tc != null) {
                val pref = tc.groupValues[1].uppercase(Locale.US)
                if (pref !in badCodePrefixes) {
                    addUnique("$pref-${tc.groupValues[2]}")
                    continue
                }
            }
            val uc = urlCodeRe.find(url)
            if (uc != null) {
                addUnique(uc.groupValues[1].uppercase(Locale.US))
                continue
            }
            val cleaned = rawTitle.replace(punctRe, " ").replace(WHITESPACE_REGEX, " ").trim()
            if (cleaned.isEmpty()) continue
            val cjkHit = cjkSegRe.findAll(cleaned).map { it.value.take(5) }.firstOrNull { it.length >= 2 && it !in KEYWORD_GENERIC_CJK }
            if (cjkHit != null) {
                addUnique(if (cjkHit.length > 4) cjkHit.take(4) else cjkHit)
                continue
            }
            val enWords = cleaned.split(Regex("[\\s\\-_]+")).map { it.trim() }.filter { w ->
                w.length in 3..14 && alnumRe.matches(w) && !digitsRe.matches(w) && w.lowercase(Locale.US) !in KEYWORD_EN_STOPWORDS
            }
            if (enWords.size >= 2 && enWords[0].length + 1 + enWords[1].length <= 16) {
                addUnique("${enWords[0]} ${enWords[1]}")
            } else if (enWords.isNotEmpty()) {
                addUnique(enWords[0])
            }
        }
        return pool.take(12)
    }

    /** Picks stable seeded keywords from a pool and rotates cleanly across batches. */
    fun pickSuggestedKeywords(
        pool: List<String>,
        seedKey: String,
        count: Int = 3,
        batchIndex: Int = 0,
    ): List<String> {
        if (pool.isEmpty()) return emptyList()
        val safeCount = count.coerceIn(1, 5)
        if (pool.size <= safeCount) return pool
        var h = 2166136261L
        for (ch in seedKey) {
            h = (h xor ch.code.toLong()) and 0xFFFFFFFFL
            h = (h * 16777619L) and 0xFFFFFFFFL
        }
        val arr = pool.toMutableList()
        var state = if (h == 0L) 1L else h
        for (i in arr.size - 1 downTo 1) {
            state = (state + 0x6d2b79f5L) and 0xFFFFFFFFL
            var t = ((state xor (state ushr 15)) * (1L or state)) and 0xFFFFFFFFL
            t = ((t + ((t xor (t ushr 7)) * (61L or t))) xor t) and 0xFFFFFFFFL
            val r = (t xor (t ushr 14)) and 0xFFFFFFFFL
            val j = (r % (i + 1).toLong()).toInt()
            val tmp = arr[i]
            arr[i] = arr[j]
            arr[j] = tmp
        }
        val start = (batchIndex.coerceAtLeast(0) * safeCount) % arr.size
        return (0 until safeCount).map { arr[(start + it) % arr.size] }
    }

    /** Scans homepage HTML anchors to extract and pick up to 6 clean suggested search keywords. */
    fun extractSuggestedKeywordsFromHtml(html: String, baseUrl: String): List<String> {
        if (html.isBlank()) return emptyList()
        val safeHtml = HTML_SCRIPT_STYLE_COMMENT_RE.replace(html, " ")
        val samples = ArrayList<Pair<String, String>>(40)
        for (m in HTML_ANCHOR_REGEX.findAll(safeHtml)) {
            if (samples.size >= 40) break
            val attrs = m.groupValues[1]
            val inner = m.groupValues[2]
            val href = ATTR_HREF_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.trim() ?: continue
            val absUrl = resolveRelativeHttpUrl(baseUrl, href)
            if (absUrl.isEmpty() || isNonVideoCardUrl(absUrl)) continue
            val hasMediaPath = isDynamicCodeSlugHref(absUrl) ||
                listOf("/voddetail/", "/detail/", "/video/", "/movie/", "/tv/", "/anime/", "/play/", "/watch/", "/film/").any { absUrl.lowercase(Locale.US).contains(it) }
            val hasImg = inner.contains("<img", ignoreCase = true) || attrs.contains("data-original", ignoreCase = true)
            if (!hasMediaPath && !hasImg) continue
            val rawTitle = ATTR_TITLE_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.trim()
                ?: ATTR_TITLE_REGEX.find(inner)?.groupValues?.getOrNull(1)?.trim()
                ?: stripHtmlTagsCompact(inner, 80)
            val cleanTitle = stripHtmlTagsCompact(rawTitle, 80)
            if (cleanTitle.length >= 2 && !looksLikeCodeOrMarkupTitle(cleanTitle) && !isAdOrNoiseTitle(cleanTitle)) {
                samples.add(cleanTitle to absUrl)
            }
        }
        val pool = extractSuggestedKeywordPool(samples)
        return pickSuggestedKeywords(pool, seedKey = extractHost(baseUrl), count = minOf(5, maxOf(1, pool.size)))
    }

    /**
     * Normalizes bare query-string templates such as `https://site/search?wd=` or `/search?q=`
     * into explicit `{query}` templates so both saved and user-edited templates work consistently.
     */
    fun normalizeCustomSearchTemplate(rawTemplate: String): String {
        val clean = rawTemplate.trim()
        if (clean.isEmpty()) return ""
        if (clean.contains("{query}") || clean.contains("{q}") || clean.contains("{keyword}") || clean.contains("{slug}")) {
            return clean
        }
        if (clean.endsWith("=")) return "$clean{query}"
        if (Regex("""/search/?$""", RegexOption.IGNORE_CASE).containsMatchIn(clean)) {
            return "${clean.trimEnd('/')}/{query}"
        }
        return clean
    }

    /**
     * Extracts switchable site browse directories / categories from `<nav>`, `<header>`, menu lists,
     * and category-pattern links on the same origin.
     */
    fun extractHtmlNavigationCatalogs(
        html: String,
        baseUrl: String,
        siteName: String = "",
    ): List<NativeVodCategory> {
        if (html.isBlank()) return emptyList()
        val origin = safeOriginOf(normalizeHttpUrlInput(baseUrl))
        if (origin.isBlank()) return emptyList()
        val safeHtml = HTML_SCRIPT_STYLE_COMMENT_RE.replace(html, " ")
        val normalizedRoot = origin.trimEnd('/').lowercase(Locale.US)
        val cleanSiteName = siteName.trim().lowercase(Locale.US)

        val navBlockRe = Regex("""<(?:nav|header)\b[^>]*>([\s\S]{10,40000}?)</(?:nav|header)>""", RegexOption.IGNORE_CASE)
        val categoryPathRe = Regex(
            """^/(?:[a-z]{2}(?:-[a-z]{2})?/)?(?:vodtype|vodshow|type|show|cat|category|categories|channel|channels|genre|genres|tag|tags|list|sort|rank|ranking|top|new|latest|recent|hot|popular|trending|most-?viewed|most-?liked|uncensored|censored|chinese|sub|subtitle|subtitles|amateur|mosaic|movies?|movie|tv|series|drama|anime|bangumi|variety|documentary|makers?|studios?|labels?|fc2|jav|av|shorts?|4k|hd)(?:/[^?#]*)?(?:\?[^#]*)?$""",
            RegexOption.IGNORE_CASE,
        )
        val skipPathRe = Regex(
            """/(?:login|signin|signup|register|logout|account|member|user|profile|settings|search|vodsearch|vsearch|privacy|terms|policy|dmca|about|contact|help|faq|support|feedback|advertise|sponsor|affiliate|vip|pricing|donate|download|app|rss|feed|sitemap|cdn-cgi|static|assets)(?:/|$|\?|[-_.])""",
            RegexOption.IGNORE_CASE,
        )
        val skipLabelRe = Regex(
            """^(?:home|首页|主页|返回首页|登录|登入|注册|退出|搜索|搜片|search|login|sign\s*in|sign\s*up|register|menu|菜单|更多|more|all|全部|language|语言|english|日本語|中文|简体中文|繁體中文|한국어|app|下载|vip|客服|联系|关于|声明|隐私|条款|dmca|广告|收藏|历史|观看历史|上一页|下一页|prev|next|\d+)$""",
            RegexOption.IGNORE_CASE,
        )
        val detailLikeRe = Regex(
            """/(?:voddetail|detail|video|videos|play|vodplay|watch|episode|ep|v)/""",
            RegexOption.IGNORE_CASE,
        )

        val out = ArrayList<NativeVodCategory>(18)
        val seenUrl = HashSet<String>()
        val seenName = HashSet<String>()

        fun absorbAnchors(chunk: String, requireCategoryPath: Boolean) {
            for (m in HTML_ANCHOR_REGEX.findAll(chunk)) {
                if (out.size >= 18) break
                val attrs = m.groupValues[1]
                val inner = m.groupValues[2]
                val rawHref = ATTR_HREF_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.trim() ?: continue
                if (rawHref.isEmpty() || rawHref.startsWith("#") || rawHref.startsWith("javascript:", true)) continue
                val absUrl = resolveRelativeHttpUrl(baseUrl, rawHref)
                if (absUrl.isEmpty() || !absUrl.startsWith(origin, ignoreCase = true)) continue
                val normAbs = absUrl.substringBefore('#').trimEnd('/')
                if (normAbs.lowercase(Locale.US) == normalizedRoot) continue
                val pathAndQuery = try {
                    val u = URL(absUrl)
                    val q = u.query?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
                    "${u.path.ifBlank { "/" }}$q"
                } catch (_: Throwable) {
                    continue
                }
                val pathOnly = pathAndQuery.substringBefore('?')
                if (skipPathRe.containsMatchIn(pathOnly) || isNonVideoCardUrl(absUrl)) continue
                if (detailLikeRe.containsMatchIn(pathOnly) || isDynamicCodeSlugHref(pathOnly)) continue
                val isCatPath = categoryPathRe.containsMatchIn(pathAndQuery)
                if (requireCategoryPath && !isCatPath) continue
                if (!requireCategoryPath && pathOnly.count { it == '/' } > 4) continue

                val rawLabel = stripHtmlTagsCompact(inner, 28)
                    .ifBlank { ATTR_TITLE_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.trim().orEmpty() }
                val label = stripHtmlTagsCompact(rawLabel, 24)
                if (label.length !in 2..18) continue
                if (skipLabelRe.matches(label) || isAdOrNoiseTitle(label) || looksLikeCodeOrMarkupTitle(label)) continue
                if (cleanSiteName.length >= 2 && label.equals(cleanSiteName, ignoreCase = true)) continue
                if (Regex("""^\d{1,2}:\d{2}""").containsMatchIn(label)) continue

                val urlKey = normAbs.lowercase(Locale.US)
                val nameKey = label.lowercase(Locale.US)
                if (seenUrl.add(urlKey) && seenName.add(nameKey)) {
                    out.add(
                        NativeVodCategory(
                            id = "cat_${kotlin.math.abs(urlKey.hashCode())}",
                            name = label,
                            url = normAbs,
                            kind = "html_cat",
                        )
                    )
                }
            }
        }

        // Priority 1: Navigation / Header blocks (clean top-level site channels & categories)
        navBlockRe.findAll(safeHtml).take(6).forEach { nm ->
            absorbAnchors(nm.groupValues[1], requireCategoryPath = false)
        }
        // Priority 2: Explicit category-pattern links anywhere in document
        if (out.size < 14) {
            absorbAnchors(safeHtml, requireCategoryPath = true)
        }
        return out
    }

    /**
     * Reads saved switchable browse catalogs (from `categories` / `discoveredCatalogs`) and
     * sniffed search directory templates (from `searchUrlTemplate` / `rules` / `discoveredSearchTemplates`)
     * directly from a site's stored JSON so NativeVodSearchDialog can show them immediately.
     */
    fun readSiteSwitchableCatalogsAndSearchDirs(site: NativeSiteItem): Pair<List<NativeVodCategory>, List<String>> {
        val origin = safeOriginOf(normalizeHttpUrlInput(site.baseUrl))
        val cats = ArrayList<NativeVodCategory>()
        val seenCatKeys = HashSet<String>()
        fun addCat(name: String, rawPath: String, idHint: String = "", kind: String = "html_cat") {
            val cleanName = name.trim()
            val cleanPath = rawPath.trim()
            if (cleanName.isEmpty() || cleanPath.isEmpty()) return
            val resolvedUrl = if (kind == "cms") "" else resolveRelativeHttpUrl(origin.ifBlank { site.baseUrl }, cleanPath)
            val key = if (resolvedUrl.isNotEmpty()) resolvedUrl.lowercase(Locale.US) else "${kind}:${idHint.ifBlank { cleanName.lowercase(Locale.US) }}"
            if (seenCatKeys.add(key)) {
                cats.add(
                    NativeVodCategory(
                        id = idHint.ifBlank { "cat_${kotlin.math.abs(key.hashCode())}" },
                        name = cleanName,
                        url = resolvedUrl,
                        kind = kind,
                    )
                )
            }
        }

        for (arrKey in listOf("categories", "discoveredCatalogs")) {
            val arr = site.rawJson.optJSONArray(arrKey) ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val n = o.optString("name", "").trim()
                val p = o.optString("url", o.optString("path", "")).trim()
                val id = o.optString("id", "").trim()
                val kind = o.optString("kind", if (p.isNotEmpty()) "html_cat" else "cms").trim().ifBlank { "html_cat" }
                if (n.isNotEmpty() && (p.isNotEmpty() || id.isNotEmpty())) {
                    addCat(n, p.ifBlank { id }, id, kind)
                }
            }
        }

        val dirs = ArrayList<String>()
        val seenDirs = HashSet<String>()
        fun addDir(raw: String?) {
            val norm = normalizeCustomSearchTemplate(raw.orEmpty())
            if (norm.isEmpty() || norm.contains("{slug}")) return
            val full = if (norm.startsWith("http://", true) || norm.startsWith("https://", true)) {
                norm
            } else if (origin.isNotEmpty()) {
                "$origin${if (norm.startsWith("/")) norm else "/$norm"}"
            } else {
                norm
            }
            val key = full.lowercase(Locale.US)
            if (seenDirs.add(key)) dirs.add(full)
        }

        addDir(site.searchUrlTemplate)
        site.rawJson.optJSONObject("rules")?.optString("searchUrlTemplate", "")?.let { addDir(it) }
        for (arrKey in listOf("discoveredSearchTemplates", "searchCandidates")) {
            val arr = site.rawJson.optJSONArray(arrKey) ?: continue
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty() && !s.startsWith("{")) {
                    addDir(s)
                } else {
                    arr.optJSONObject(i)?.optString("template", "")?.let { addDir(it) }
                }
            }
        }
        return cats to dirs
    }

    /** Persists newly sniffed browse catalogs & search directories onto a site for instant switching next time. */
    fun persistSiteDiscoveredCatalogs(
        context: Context,
        workspaceId: String,
        siteId: String,
        catalogs: List<NativeVodCategory>,
        searchTemplates: List<String>,
        activeSearchTemplate: String = "",
    ): NativeAppSnapshot {
        if (workspaceId.isBlank() || siteId.isBlank()) return loadSnapshot(context)
        val htmlCats = catalogs.filter { it.kind == "html_cat" && it.url.isNotBlank() }.take(20)
        val cleanDirs = searchTemplates.map { normalizeCustomSearchTemplate(it) }
            .filter { it.isNotBlank() && !it.contains("{slug}") }
            .distinctBy { it.lowercase(Locale.US) }
            .take(10)
        val cleanActiveTpl = normalizeCustomSearchTemplate(activeSearchTemplate)
        return patchSiteRawJson(context, workspaceId, siteId) { obj ->
            if (htmlCats.isNotEmpty()) {
                val arr = JSONArray()
                for (c in htmlCats) {
                    arr.put(
                        JSONObject()
                            .put("id", c.id)
                            .put("name", c.name)
                            .put("url", c.url)
                            .put("kind", "html_cat")
                    )
                }
                obj.put("discoveredCatalogs", arr)
            }
            if (cleanDirs.isNotEmpty()) {
                val dArr = JSONArray()
                for (d in cleanDirs) dArr.put(d)
                obj.put("discoveredSearchTemplates", dArr)
            }
            if (cleanActiveTpl.isNotEmpty()) {
                obj.put("searchUrlTemplate", cleanActiveTpl)
                val rules = obj.optJSONObject("rules") ?: JSONObject().also { obj.put("rules", it) }
                rules.put("searchUrlTemplate", cleanActiveTpl)
            }
        }
    }

    private fun parseHtmlVodCards(
        html: String,
        siteName: String,
        baseUrl: String,
        keyword: String,
    ): List<NativeVodSearchItem> {
        val safeHtml = HTML_SCRIPT_STYLE_COMMENT_RE.replace(html, " ")
        val kwLower = keyword.trim().lowercase(Locale.US)
        val detailHints = arrayOf(
            "/voddetail/", "/vod/detail/", "/detail/", "/video/", "/videos/", "/movie/", "/movies/",
            "/tv/", "/anime/", "/bangumi/", "/vod/", "/play/", "/vodplay/", "/vod/play/", "/watch/",
            "/watch?", "/play?", "/v?", "/film/", "/films/", "/v/", "/d/", "/view/", "/episode/",
            "/ep/", "/series/", "/jav/", "/av/", "/item/", "/post/", "/p/",
        )
        val ignoreWords = arrayOf("首页", "登录", "注册", "留言", "APP", "下载", "排行", "专题", "分类", "更多", "下一页", "上一页")
        val durationOnlyRe = Regex("""^(?:\d{1,2}:)?\d{1,2}:\d{2}$""")
        val qualityBadgeOnlyRe = Regex("""^(?:4k|8k|hd|fhd|uhd|1080p|720p|480p|sd|vr|uncensored|censored|sub|中字|无码|有码|高清|超清|新|热)$""", RegexOption.IGNORE_CASE)
        val normalizedRoot = baseUrl.substringBefore('?').substringBefore('#').trimEnd('/').lowercase(Locale.US)
        val isSearchResultPage = Regex("""/(?:search|vodsearch|vsearch|so)\b|[?&](?:wd|q|s|kw|key|keyword|searchword|query)=""", RegexOption.IGNORE_CASE)
            .containsMatchIn(baseUrl)

        data class CardAccumulator(
            val absUrl: String,
            val rawHref: String,
            var bestTitle: String = "",
            var posterUrl: String = "",
            var hasImg: Boolean = false,
            var hasMediaPath: Boolean = false,
        )

        val grouped = LinkedHashMap<String, CardAccumulator>(48)

        fun pickBetterTitle(current: String, candidate: String): String {
            val clean = TRAILING_WATCHING_NOISE_RE.replace(stripHtmlTagsCompact(candidate, 110), "").trim()
            if (clean.length < 2) return current
            if (looksLikeCodeOrMarkupTitle(clean) || ignoreWords.any { clean.equals(it, ignoreCase = true) } || isAdOrNoiseTitle(clean)) return current
            if (durationOnlyRe.matches(clean) || qualityBadgeOnlyRe.matches(clean)) return current
            if (current.isEmpty()) return clean
            // Prefer the richer/longer descriptive title over a short badge
            return if (clean.length > current.length + 2) clean else current
        }

        // Pass 1: Aggregate ALL <a> tags pointing to the same URL so thumbnail-only <a href=X><img/></a>
        // and title-only <a href=X>Title</a> merge cleanly instead of poisoning seenUrls!
        HTML_ANCHOR_REGEX.findAll(safeHtml).forEach { m ->
            val attrs = m.groupValues[1]
            val inner = m.groupValues[2]
            val rawHref = ATTR_HREF_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.trim() ?: return@forEach
            if (rawHref.isEmpty() || rawHref.startsWith("#") || rawHref.startsWith("javascript:", true)) return@forEach
            val absUrl = resolveRelativeHttpUrl(baseUrl, rawHref)
            if (absUrl.isEmpty() || isNonVideoCardUrl(absUrl)) return@forEach
            val normKey = absUrl.substringBefore('#').trimEnd('/').lowercase(Locale.US)
            if (normKey == normalizedRoot || normKey.substringBefore('?') == normalizedRoot) return@forEach

            val lowerHref = rawHref.lowercase(Locale.US)
            val lowerAbs = absUrl.lowercase(Locale.US)
            val hasMediaPath = detailHints.any { lowerHref.contains(it) || lowerAbs.contains(it) } || isDynamicCodeSlugHref(absUrl)
            val hasImg = inner.contains("<img", ignoreCase = true) ||
                inner.contains("<source", ignoreCase = true) ||
                attrs.contains("data-original", ignoreCase = true) ||
                attrs.contains("data-src", ignoreCase = true) ||
                attrs.contains("background-image", ignoreCase = true) ||
                inner.contains("background-image", ignoreCase = true)
            val poster = extractBestCardPosterUrl(inner, attrs, baseUrl)

            val acc = grouped[normKey] ?: if (grouped.size < 160) {
                CardAccumulator(absUrl = absUrl, rawHref = rawHref).also { grouped[normKey] = it }
            } else {
                return@forEach
            }
            if (hasImg || poster.isNotEmpty()) acc.hasImg = true
            if (hasMediaPath) acc.hasMediaPath = true
            if (acc.posterUrl.isEmpty() && poster.isNotEmpty()) acc.posterUrl = poster

            val attrTitle = ATTR_TITLE_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val innerAttrTitle = ATTR_TITLE_REGEX.find(inner)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val innerText = stripHtmlTagsCompact(inner, 110)
            if (attrTitle.isNotEmpty()) acc.bestTitle = pickBetterTitle(acc.bestTitle, attrTitle)
            if (innerAttrTitle.isNotEmpty()) acc.bestTitle = pickBetterTitle(acc.bestTitle, innerAttrTitle)
            if (innerText.isNotEmpty()) acc.bestTitle = pickBetterTitle(acc.bestTitle, innerText)
        }

        // Pass 1b: Card-container sibling title enrichment (handles <div><a href=X><img/></a><h3>Title</h3></div>)
        val missingTitleCount = grouped.values.count { (it.hasImg || it.hasMediaPath) && it.bestTitle.isEmpty() }
        if (missingTitleCount > 0) {
            val headingRe = Regex("""<(?:h[1-6]|p|div|span)\b[^>]*(?:title|name|caption|desc|text)?[^>]*>([^<]{2,120})</(?:h[1-6]|p|div|span)>""", RegexOption.IGNORE_CASE)
            val containerRe = Regex("""<(?:article|li|div)\b[^>]*class\s*=\s*['"][^'"]*(?:card|item|video|movie|vod|thumb|grid|col|post|box)[^'"]*['"][^>]*>([\s\S]{20,2400}?)</(?:article|li|div)>""", RegexOption.IGNORE_CASE)
            containerRe.findAll(safeHtml).take(120).forEach { cm ->
                val block = cm.groupValues[1]
                val firstHref = ATTR_HREF_REGEX.find(block)?.groupValues?.getOrNull(1)?.trim() ?: return@forEach
                val absUrl = resolveRelativeHttpUrl(baseUrl, firstHref)
                if (absUrl.isEmpty()) return@forEach
                val normKey = absUrl.substringBefore('#').trimEnd('/').lowercase(Locale.US)
                val acc = grouped[normKey] ?: return@forEach
                if (acc.posterUrl.isEmpty()) {
                    val p = extractBestCardPosterUrl(block, "", baseUrl)
                    if (p.isNotEmpty()) {
                        acc.posterUrl = p
                        acc.hasImg = true
                    }
                }
                if (acc.bestTitle.isEmpty()) {
                    headingRe.findAll(block).forEach { hm ->
                        if (acc.bestTitle.isEmpty()) {
                            acc.bestTitle = pickBetterTitle(acc.bestTitle, hm.groupValues[1])
                        }
                    }
                }
            }
        }

        val out = ArrayList<NativeVodSearchItem>(36)
        val codeFromUrlRe = Regex("""/([a-z]{2,8}-\d{2,6}|fc2-?ppv-?\d{5,8})(?:-[a-z0-9-]+)?(?:\.html?)?/?$""", RegexOption.IGNORE_CASE)
        for (acc in grouped.values) {
            if (out.size >= 40) break
            if (!acc.hasMediaPath && !acc.hasImg) continue
            // If we have both a media detail URL and a cover image, allow slug-code fallback title
            var finalTitle = acc.bestTitle
            if (finalTitle.isEmpty() && acc.hasMediaPath && acc.hasImg) {
                val slugCode = codeFromUrlRe.find(acc.absUrl.substringBefore('?'))?.groupValues?.getOrNull(1)
                if (!slugCode.isNullOrBlank()) {
                    finalTitle = slugCode.uppercase(Locale.US)
                }
            }
            if (finalTitle.length < 2) continue
            if (kwLower.isNotEmpty() &&
                !isSearchResultPage &&
                !finalTitle.lowercase(Locale.US).contains(kwLower) &&
                !urlMatchesDetailQuery(acc.absUrl, kwLower) &&
                !acc.hasMediaPath
            ) {
                continue
            }

            out.add(
                NativeVodSearchItem(
                    id = "html_${acc.absUrl.hashCode()}",
                    title = finalTitle,
                    posterUrl = acc.posterUrl,
                    remarks = if (acc.rawHref.lowercase(Locale.US).contains("/play/")) "直达播放页" else "点击查看详情与选集",
                    typeName = "HTML",
                    year = "",
                    area = "",
                    playLines = emptyList(),
                    sourceSiteName = siteName.ifBlank { extractHost(baseUrl) },
                    sourceBaseUrl = baseUrl,
                    detailUrl = acc.absUrl,
                    engineTag = "HTML",
                )
            )
        }
        return out
    }

    private fun buildPaginatedHtmlUrl(baseCatalogUrl: String, page: Int): String {
        val clean = baseCatalogUrl.trim()
        if (clean.isEmpty() || page <= 1) return clean
        return if (clean.contains("page=", ignoreCase = true)) {
            clean.replace(Regex("""([?&]page=)\d+""", RegexOption.IGNORE_CASE), "$1$page")
        } else if (clean.contains('?')) {
            "$clean&page=$page"
        } else {
            "$clean?page=$page"
        }
    }

    /**
     * Non-CMS fallback search & catalog browse engine (Web-parity fast parallel upgrade + Chromium rendered DOM relay):
     * - Supports direct HTML category/catalog browsing (`browseCatalogUrl`), homepage latest, and keyword search.
     * - Extracts switchable HTML navigation catalogs & sniffed search directory templates for NativeVodSearchDialog.
     * - Automatically escalates to headless Chromium WebView (fetchHtml + full JS/DOM fetchRenderedHtml) whenever
     *   Java HttpURLConnection is blocked, gets an SPA shell, OR returns HTTP 200 with 0 parsed cards.
     */
    fun searchVodHtmlOrSsrFallback(
        siteName: String,
        rawBaseUrl: String,
        keyword: String,
        useProxy: Boolean,
        customSearchTemplate: String = "",
        homePageUrl: String = "",
        searchTemplateLocked: Boolean = false,
        dynamicPlayerEndpoint: String? = null,
        deadlineMs: Long = System.currentTimeMillis() + 16_000L,
        browseCatalogUrl: String = "",
        page: Int = 1,
    ): NativeVodSearchResult {
        val base = normalizeHttpUrlInput(rawBaseUrl)
        if (base.isEmpty()) return NativeVodSearchResult(ok = false, message = "无效站点地址")
        val origin = safeOriginOf(base)
        val effectiveHome = normalizeHomePageUrl(homePageUrl, origin).ifBlank { base }
        val cleanBrowse = browseCatalogUrl.trim()
        val cleanKw = if (cleanBrowse.isNotEmpty()) "" else keyword.trim()
        val encoded = Uri.encode(cleanKw)
        val safePage = page.coerceAtLeast(1)
        val t0 = System.currentTimeMillis()
        var gateCookie = ""
        var sawSpaShell = false
        var sawAntiBot = false
        var sawHttp200 = false
        var lastHttpCode = 0
        var lastNetErr = ""
        var detectedLoginUrl: String? = null
        val discoveredDetailUrls = ArrayList<String>(16)
        val discoveredCatalogs = ArrayList<NativeVodCategory>(18)
        val seenCatalogUrls = HashSet<String>()
        val discoveredTemplates = ArrayList<String>(10)
        val seenTemplates = HashSet<String>()

        fun absorbCatalogs(html: String, url: String) {
            if (html.length < 150) return
            val found = extractHtmlNavigationCatalogs(html, url, siteName)
            synchronized(discoveredCatalogs) {
                for (c in found) {
                    val k = c.url.lowercase(Locale.US)
                    if (k.isNotEmpty() && seenCatalogUrls.add(k) && discoveredCatalogs.size < 20) {
                        discoveredCatalogs.add(c)
                    }
                }
            }
        }

        fun absorbTemplate(rawTpl: String) {
            val norm = normalizeCustomSearchTemplate(rawTpl)
            if (norm.isEmpty() || norm.contains("{slug}")) return
            val full = if (norm.startsWith("http://", true) || norm.startsWith("https://", true)) {
                norm
            } else {
                "$origin${if (norm.startsWith("/")) norm else "/$norm"}"
            }
            synchronized(discoveredTemplates) {
                if (seenTemplates.add(full.lowercase(Locale.US)) && discoveredTemplates.size < 10) {
                    discoveredTemplates.add(full)
                }
            }
        }

        val candidates = ArrayList<SearchDirSpec>(14)
        val seenSpecs = HashSet<String>()
        fun addSpec(spec: SearchDirSpec) {
            val clean = spec.template.trim()
            if (clean.isEmpty() || clean.contains("{slug}")) return
            val key = "${spec.method}:$clean"
            if (seenSpecs.add(key)) candidates.add(spec.copy(template = clean))
        }

        val normCustomTpl = normalizeCustomSearchTemplate(customSearchTemplate)
        val hasCustomTpl = normCustomTpl.contains("{q}") ||
            normCustomTpl.contains("{keyword}") ||
            normCustomTpl.contains("{query}")
        if (hasCustomTpl) {
            absorbTemplate(normCustomTpl)
        }
        if (cleanBrowse.isNotEmpty()) {
            val pagedBrowse = buildPaginatedHtmlUrl(resolveRelativeHttpUrl(origin, cleanBrowse), safePage)
            addSpec(SearchDirSpec(pagedBrowse, "GET", "html", "wd", "目录浏览", "catalog"))
        } else if (hasCustomTpl && cleanKw.isNotEmpty()) {
            addSpec(SearchDirSpec(normCustomTpl, "GET", "html", "wd", "已存目录", "cached"))
        }

        // Quickly sniff homepage HTML for real <form>/<a>/<script> search routes & navigation catalogs
        if (cleanBrowse.isEmpty() && cleanKw.isNotEmpty() && System.currentTimeMillis() < deadlineMs - 2_800L) {
            var hc: HttpURLConnection? = null
            try {
                val c = ProxyRouter.openConnection(URL(effectiveHome), useProxy)
                hc = c
                c.requestMethod = "GET"
                c.instanceFollowRedirects = true
                c.connectTimeout = 2600
                c.readTimeout = 3500
                applyBrowserSearchHeaders(c, effectiveHome, "$origin/", "text/html,application/xhtml+xml,*/*")
                if (c.responseCode in 200..299) {
                    val hBody = readBoundedDecoded(c.inputStream ?: throw RuntimeException("empty"), 420_000, c.contentType)
                    if (looksLikeAntiBotBody(hBody, c.responseCode)) {
                        sawAntiBot = true
                    } else {
                        val gate = extractJsCookieGate(hBody)
                        if (!gate.isNullOrBlank()) gateCookie = gate
                        if (isSpaShellHtml(hBody)) sawSpaShell = true
                        absorbCatalogs(hBody, effectiveHome)
                        val (sniffed, _) = extractHtmlSearchCandidatesWithScripts(hBody, effectiveHome)
                        sniffed.take(6).forEach { sp ->
                            absorbTemplate(sp.template)
                            if (!(searchTemplateLocked && hasCustomTpl)) addSpec(sp)
                        }
                    }
                } else if (c.responseCode == 403 || c.responseCode == 503) {
                    val eb = readErrorBodyBounded(c)
                    if (looksLikeAntiBotBody(eb, c.responseCode)) {
                        sawAntiBot = true
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try { hc?.disconnect() } catch (_: Throwable) {}
            }
        }

        if (cleanBrowse.isEmpty()) {
            if (cleanKw.isNotEmpty()) {
                if (!(searchTemplateLocked && hasCustomTpl)) {
                    addSpec(SearchDirSpec("/search/{query}", "GET", "html", "wd", "路径/search/", "preset"))
                    addSpec(SearchDirSpec("/search?wd={query}", "GET", "html", "wd", "search?wd", "preset"))
                    addSpec(SearchDirSpec("/search?q={query}", "GET", "html", "q", "search?q", "preset"))
                    addSpec(SearchDirSpec("/search?keyword={query}", "GET", "html", "keyword", "search?keyword", "preset"))
                    addSpec(SearchDirSpec("/vodsearch/{query}-------------.html", "GET", "html", "wd", "MacCMS伪静态", "preset"))
                    addSpec(SearchDirSpec("/index.php/vod/search.html?wd={query}", "GET", "html", "wd", "MacCMS动态", "preset"))
                    addSpec(SearchDirSpec("/search.html?wd={query}", "GET", "html", "wd", "search.html", "preset"))
                    addSpec(SearchDirSpec("/search.php?searchword={query}", "GET", "html", "searchword", "search.php", "preset"))
                    addSpec(SearchDirSpec("/?s={query}", "GET", "html", "s", "WP/?s=", "preset"))
                    addSpec(SearchDirSpec("/index.php/ajax/suggest?mid=1&wd={query}", "GET", "json", "wd", "联想AJAX", "preset"))
                }
            } else {
                addSpec(SearchDirSpec(buildPaginatedHtmlUrl(effectiveHome, safePage), "GET", "html", "wd", "首页", "preset"))
                if (base.trimEnd('/') != effectiveHome.trimEnd('/')) {
                    addSpec(SearchDirSpec(buildPaginatedHtmlUrl(base, safePage), "GET", "html", "wd", "站点首页", "preset"))
                }
            }
        }

        val activeQueue = candidates.take(12)
        val pool = Executors.newFixedThreadPool(minOf(4, maxOf(1, activeQueue.size)))
        val winner = java.util.concurrent.atomic.AtomicReference<NativeVodSearchResult?>(null)
        val hrefRe = Regex("""href\s*=\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)

        try {
            val futures = activeQueue.map { spec ->
                pool.submit(Callable {
                    if (winner.get() != null || System.currentTimeMillis() > deadlineMs) return@Callable
                    val targetUrl = if (cleanKw.isEmpty()) {
                        resolveRelativeHttpUrl(origin, spec.template)
                    } else {
                        buildPaginatedHtmlUrl(buildSearchRequestUrl(spec, origin, encoded), safePage)
                    }
                    if (targetUrl.isEmpty()) return@Callable
                    var attempt = 0
                    while (attempt < 2 && winner.get() == null && System.currentTimeMillis() <= deadlineMs) {
                        attempt++
                        var conn: HttpURLConnection? = null
                        try {
                            val activeConn = ProxyRouter.openConnection(URL(targetUrl), useProxy)
                            conn = activeConn
                            activeConn.requestMethod = spec.method
                            activeConn.instanceFollowRedirects = true
                            activeConn.connectTimeout = 2800
                            activeConn.readTimeout = 3800
                            applyBrowserSearchHeaders(
                                conn = activeConn,
                                targetUrl = targetUrl,
                                referer = effectiveHome.ifBlank { "$origin/" },
                                acceptHeader = "text/html,application/xhtml+xml,application/json,*/*",
                                cookieOverride = gateCookie,
                                isAjax = spec.template.contains("ajax/", ignoreCase = true),
                            )
                            if (spec.method == "POST") {
                                activeConn.doOutput = true
                                activeConn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                                val postBody = "${spec.paramName}=$encoded&wd=$encoded&q=$encoded&keyword=$encoded"
                                activeConn.outputStream.use { it.write(postBody.toByteArray(Charsets.UTF_8)) }
                            }
                            val respCode = activeConn.responseCode
                            if (respCode !in 200..299) {
                                lastHttpCode = respCode
                                if (respCode == 403 || respCode == 503) {
                                    val eb = readErrorBodyBounded(activeConn)
                                    if (looksLikeAntiBotBody(eb, respCode)) {
                                        sawAntiBot = true
                                    }
                                }
                                break
                            }
                            sawHttp200 = true
                            var body = readBoundedDecoded(activeConn.inputStream ?: break, 650_000, activeConn.contentType)
                            if (body.length < 20) break
                            val finalUrl = activeConn.url?.toString() ?: targetUrl
                            if (looksLikeAntiBotBody(body, respCode)) {
                                sawAntiBot = true
                                break
                            }
                            if (targetUrl.contains("proxy.php", ignoreCase = true)) {
                                val (retriedBody, solved) = retryProxySearchWithMathCaptcha(targetUrl, body, origin, useProxy, gateCookie)
                                if (solved) body = retriedBody
                            }
                            if (attempt == 1 && gateCookie.isEmpty()) {
                                val gate = extractJsCookieGate(body)
                                if (!gate.isNullOrBlank()) {
                                    gateCookie = gate
                                    continue
                                }
                            }
                            if (isSpaShellHtml(body)) sawSpaShell = true
                            if (detectedLoginUrl == null) {
                                detectedLoginUrl = extractLoginUrlFromResponse(body, finalUrl, origin)
                            }
                            absorbCatalogs(body, finalUrl)
                            if (cleanKw.isEmpty()) {
                                val (sniffed, _) = extractHtmlSearchCandidatesWithScripts(body, finalUrl)
                                sniffed.take(6).forEach { absorbTemplate(it.template) }
                            }
                            synchronized(discoveredDetailUrls) {
                                if (discoveredDetailUrls.size < 24) {
                                    hrefRe.findAll(body).take(30).forEach { hm ->
                                        val u = hm.groupValues[1]
                                        if (!isNonVideoCardUrl(u) && (
                                                u.contains("/vod") || u.contains("/video") || u.contains("/movie") ||
                                                u.contains("/detail") || u.contains("/drama") || isDynamicCodeSlugHref(u)
                                            )
                                        ) {
                                            discoveredDetailUrls.add(u)
                                        }
                                    }
                                }
                            }
                            val (items, engTag) = evaluateSearchCandidateResponse(
                                spec = spec,
                                finalUrl = finalUrl,
                                body = body,
                                origin = origin,
                                siteName = siteName,
                                keyword = cleanKw,
                            )
                            if (items.isNotEmpty()) {
                                val latency = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                                val fullTpl = if (cleanKw.isNotEmpty()) {
                                    if (spec.template.startsWith("http", ignoreCase = true)) spec.template else "$origin${spec.template}"
                                } else {
                                    ""
                                }
                                if (fullTpl.isNotEmpty()) absorbTemplate(fullTpl)
                                val hitMsg = when {
                                    cleanBrowse.isNotEmpty() -> "目录加载 ${items.size} 部 · ${latency}ms"
                                    cleanKw.isEmpty() -> "首页最新 ${items.size} 部 · ${latency}ms"
                                    else -> "$engTag 规则命中 ${items.size} 部 · ${latency}ms"
                                }
                                val catsCopy = synchronized(discoveredCatalogs) { discoveredCatalogs.toList() }
                                val dirsCopy = synchronized(discoveredTemplates) { discoveredTemplates.toList() }
                                appendLog("INFO", "${engTag}_VOD", "${siteName.ifBlank { extractHost(base) }} $engTag 命中 ${items.size} 部 (${latency}ms)")
                                winner.compareAndSet(
                                    null,
                                    NativeVodSearchResult(
                                        ok = true,
                                        message = hitMsg,
                                        endpointUrl = if (engTag == "CMS" || engTag == "PROXY") finalUrl else "",
                                        latencyMs = latency,
                                        items = items,
                                        categories = catsCopy,
                                        page = safePage,
                                        pageCount = if (items.size >= 10) safePage + 1 else safePage,
                                        total = items.size,
                                        searchTemplateUrl = fullTpl,
                                        discoveredSearchTemplates = dirsCopy,
                                    )
                                )
                            }
                            break
                        } catch (t: Throwable) {
                            lastNetErr = t.message?.take(50) ?: t.javaClass.simpleName
                            break
                        } finally {
                            try { conn?.disconnect() } catch (_: Throwable) {}
                        }
                    }
                })
            }
            for (f in futures) {
                if (winner.get() != null) break
                val left = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(100L)
                try { f.get(left, TimeUnit.MILLISECONDS) } catch (_: Throwable) {}
            }
        } finally {
            pool.shutdownNow()
        }

        val hit = winner.get()
        if (hit != null) return hit

        if (cleanBrowse.isEmpty() && cleanKw.isNotEmpty() && System.currentTimeMillis() <= deadlineMs - 500L) {
            // Active RSS feed probe fallback
            val rssItems = probeRssFeedSearch(cleanKw, origin, siteName, useProxy, gateCookie.ifBlank { getEphemeralHostSessionCookie(origin) })
            if (rssItems.isNotEmpty()) {
                val latency = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                return NativeVodSearchResult(
                    ok = true,
                    message = "RSS 源命中 ${rssItems.size} 部 · ${latency}ms",
                    endpointUrl = "$origin/rss.xml",
                    latencyMs = latency,
                    items = rssItems,
                    categories = synchronized(discoveredCatalogs) { discoveredCatalogs.toList() },
                    total = rssItems.size,
                    discoveredSearchTemplates = synchronized(discoveredTemplates) { discoveredTemplates.toList() },
                )
            }
            // Direct Slug probe fallback
            val slugPattern = inferSlugDetailPatternFromUrls(discoveredDetailUrls, origin) ?: "/video/{slug}.html"
            val slugItems = probeDirectSlugSearch(slugPattern, cleanKw, origin, siteName, useProxy, gateCookie.ifBlank { getEphemeralHostSessionCookie(origin) })
            if (slugItems.isNotEmpty()) {
                val latency = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                return NativeVodSearchResult(
                    ok = true,
                    message = "Slug 直达命中 ${slugItems.size} 部 · ${latency}ms",
                    endpointUrl = origin,
                    latencyMs = latency,
                    items = slugItems,
                    categories = synchronized(discoveredCatalogs) { discoveredCatalogs.toList() },
                    total = slugItems.size,
                    discoveredSearchTemplates = synchronized(discoveredTemplates) { discoveredTemplates.toList() },
                )
            }
        }

        // Chromium WebView relay escalation:
        // Runs not ONLY on 403/503/anti-bot/SPA shell, but ALSO whenever Java HTTP returned HTTP 200 with 0 parsed cards
        // (e.g. JS-rendered cards, Cloudflare TLS/cookie mismatch, or modern SPA sites like javct.net).
        if (appContextRef != null && activeQueue.isNotEmpty()) {
            val relayQueue = ArrayList<SearchDirSpec>(4)
            relayQueue.addAll(activeQueue.take(if (cleanKw.isEmpty()) 1 else 2))
            // If locked custom template failed on Java HTTP, also add common fallback search patterns for WebView retry
            if (cleanBrowse.isEmpty() && cleanKw.isNotEmpty() && relayQueue.size == 1) {
                val fallbackSpecs = listOf(
                    SearchDirSpec("/search/{query}", "GET", "html", "wd", "路径/search/", "preset"),
                    SearchDirSpec("/search?wd={query}", "GET", "html", "wd", "search?wd", "preset"),
                    SearchDirSpec("/search?q={query}", "GET", "html", "q", "search?q", "preset"),
                )
                for (fs in fallbackSpecs) {
                    if (relayQueue.none { it.template.equals(fs.template, ignoreCase = true) } && relayQueue.size < 3) {
                        relayQueue.add(fs)
                    }
                }
            }

            var relayAlsoBlocked = false
            for (spec in relayQueue) {
                val targetUrl = if (cleanKw.isEmpty()) {
                    resolveRelativeHttpUrl(origin, spec.template)
                } else {
                    buildPaginatedHtmlUrl(buildSearchRequestUrl(spec, origin, encoded), safePage)
                }
                if (targetUrl.isEmpty()) continue

                // Step A: Fast Chromium fetch() (shares CookieManager + BoringSSL TLS) when Java HTTP hit 403/503/anti-bot
                var evaluatedHtml = ""
                var evaluatedFinalUrl = targetUrl
                if (sawAntiBot || lastHttpCode == 403 || lastHttpCode == 503 || !sawHttp200) {
                    val fastRelay = fetchHtmlViaWebViewRelay(targetUrl, origin, timeoutMs = 8_500)
                    if (fastRelay != null) {
                        val (rStatus, rBody, rFinalUrl) = fastRelay
                        if (rStatus in 200..299 && rBody.length >= 120) {
                            if (looksLikeAntiBotBody(rBody, rStatus)) {
                                relayAlsoBlocked = true
                            } else {
                                sawHttp200 = true
                                sawAntiBot = false
                                evaluatedHtml = rBody
                                evaluatedFinalUrl = rFinalUrl.ifBlank { targetUrl }
                                absorbCatalogs(rBody, evaluatedFinalUrl)
                                if (cleanKw.isEmpty()) {
                                    val (sniffed, _) = extractHtmlSearchCandidatesWithScripts(rBody, evaluatedFinalUrl)
                                    sniffed.take(6).forEach { absorbTemplate(it.template) }
                                }
                                val (rItems, rEngTag) = evaluateSearchCandidateResponse(
                                    spec = spec,
                                    finalUrl = evaluatedFinalUrl,
                                    body = rBody,
                                    origin = origin,
                                    siteName = siteName,
                                    keyword = cleanKw,
                                )
                                if (rItems.isNotEmpty()) {
                                    val latency = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                                    val fullTpl = if (cleanKw.isNotEmpty()) {
                                        if (spec.template.startsWith("http", ignoreCase = true)) spec.template else "$origin${spec.template}"
                                    } else ""
                                    if (fullTpl.isNotEmpty()) absorbTemplate(fullTpl)
                                    val hitMsg = when {
                                        cleanBrowse.isNotEmpty() -> "目录加载 ${rItems.size} 部（WebView 直通）· ${latency}ms"
                                        cleanKw.isEmpty() -> "首页最新 ${rItems.size} 部（WebView 直通）· ${latency}ms"
                                        else -> "$rEngTag（WebView 直通）命中 ${rItems.size} 部 · ${latency}ms"
                                    }
                                    appendLog("INFO", "WV_VOD", "${siteName.ifBlank { extractHost(base) }} WebView 直通命中 ${rItems.size} 部 (${latency}ms)")
                                    return NativeVodSearchResult(
                                        ok = true,
                                        message = hitMsg,
                                        endpointUrl = if (rEngTag == "CMS" || rEngTag == "PROXY") evaluatedFinalUrl else "",
                                        latencyMs = latency,
                                        items = rItems,
                                        categories = synchronized(discoveredCatalogs) { discoveredCatalogs.toList() },
                                        page = safePage,
                                        pageCount = if (rItems.size >= 10) safePage + 1 else safePage,
                                        total = rItems.size,
                                        searchTemplateUrl = fullTpl,
                                        discoveredSearchTemplates = synchronized(discoveredTemplates) { discoveredTemplates.toList() },
                                    )
                                }
                            }
                        } else if (rStatus == 403 || rStatus == 503) {
                            lastHttpCode = rStatus
                            if (looksLikeAntiBotBody(rBody, rStatus)) {
                                relayAlsoBlocked = true
                            }
                        }
                    }
                }

                // Step B: Full JS/DOM rendered headless Chromium WebView (handles SPA/Vue/React/Nuxt/AJAX-rendered grids!)
                val renderRelay = fetchRenderedHtmlViaWebViewRelay(targetUrl, timeoutMs = 10_500)
                if (renderRelay != null) {
                    val (dStatus, dBody, dFinalUrl) = renderRelay
                    if (dStatus in 200..299 && dBody.length >= 160) {
                        if (looksLikeAntiBotBody(dBody, dStatus)) {
                            relayAlsoBlocked = true
                            continue
                        }
                        sawHttp200 = true
                        sawAntiBot = false
                        val resolvedFinal = dFinalUrl.ifBlank { evaluatedFinalUrl }
                        absorbCatalogs(dBody, resolvedFinal)
                        if (cleanKw.isEmpty()) {
                            val (sniffed, _) = extractHtmlSearchCandidatesWithScripts(dBody, resolvedFinal)
                            sniffed.take(6).forEach { absorbTemplate(it.template) }
                        }
                        val (dItems, dEngTag) = evaluateSearchCandidateResponse(
                            spec = spec,
                            finalUrl = resolvedFinal,
                            body = dBody,
                            origin = origin,
                            siteName = siteName,
                            keyword = cleanKw,
                        )
                        if (dItems.isNotEmpty()) {
                            val latency = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                            val fullTpl = if (cleanKw.isNotEmpty()) {
                                if (spec.template.startsWith("http", ignoreCase = true)) spec.template else "$origin${spec.template}"
                            } else ""
                            if (fullTpl.isNotEmpty()) absorbTemplate(fullTpl)
                            val hitMsg = when {
                                cleanBrowse.isNotEmpty() -> "目录加载 ${dItems.size} 部（DOM 渲染）· ${latency}ms"
                                cleanKw.isEmpty() -> "首页最新 ${dItems.size} 部（DOM 渲染）· ${latency}ms"
                                else -> "$dEngTag（DOM 渲染）命中 ${dItems.size} 部 · ${latency}ms"
                            }
                            appendLog("INFO", "WV_DOM", "${siteName.ifBlank { extractHost(base) }} DOM 渲染命中 ${dItems.size} 部 (${latency}ms)")
                            return NativeVodSearchResult(
                                ok = true,
                                message = hitMsg,
                                endpointUrl = if (dEngTag == "CMS" || dEngTag == "PROXY") resolvedFinal else "",
                                latencyMs = latency,
                                items = dItems,
                                categories = synchronized(discoveredCatalogs) { discoveredCatalogs.toList() },
                                page = safePage,
                                pageCount = if (dItems.size >= 10) safePage + 1 else safePage,
                                total = dItems.size,
                                searchTemplateUrl = fullTpl,
                                discoveredSearchTemplates = synchronized(discoveredTemplates) { discoveredTemplates.toList() },
                            )
                        }
                    }
                }
            }
            if (relayAlsoBlocked) {
                markEphemeralHostSessionExpired(effectiveHome)
                sawAntiBot = true
            }
        } else if (sawAntiBot) {
            markEphemeralHostSessionExpired(effectiveHome)
        }

        val preferSilentSniff = NativeSilentSniffAndAdblockEngine.shouldPreferDirectSilentSniff(
            requiresWebView = sawSpaShell,
            dynamicPlayerEndpoint = dynamicPlayerEndpoint,
        )
        val hint = when {
            sawAntiBot -> "站点触发人机验证，请点「浏览器嗅探」过验证保存 Cookie 后重试"
            preferSilentSniff -> "检测到 SPA 空壳页面，建议点「浏览器嗅探」抓取"
            lastHttpCode == 403 || lastHttpCode == 503 -> "站点返回 HTTP $lastHttpCode，可能 Cookie 已失效，请点「浏览器嗅探」过验证"
            !detectedLoginUrl.isNullOrBlank() -> "站点可能需要登录（登录页：$detectedLoginUrl）"
            sawHttp200 && cleanKw.isEmpty() -> "已访问页面但未解析到影片卡片，可切换目录或点「浏览器嗅探」"
            lastHttpCode in 400..599 -> "站点返回 HTTP $lastHttpCode，可点「浏览器嗅探」查看"
            System.currentTimeMillis() > deadlineMs -> "搜索超时，可点「浏览器嗅探」或切换目录重试"
            lastNetErr.isNotBlank() && !sawHttp200 -> "网络请求失败：$lastNetErr"
            else -> "已并发探测 ${activeQueue.size} 个目录均未命中结果，可切换目录或点「浏览器嗅探」"
        }
        return NativeVodSearchResult(
            ok = false,
            message = hint,
            categories = synchronized(discoveredCatalogs) { discoveredCatalogs.toList() },
            discoveredSearchTemplates = synchronized(discoveredTemplates) { discoveredTemplates.toList() },
        )
    }

    /**
     * Fast metadata & detail fetcher used by both streaming background prefetch and detail dialog.
     * When allowWebViewRelay=false, anti-bot pages return metaEnrichedAtMs=-1L so prefetcher backs off cleanly.
     */
    fun fetchVodItemDetailFast(
        item: NativeVodSearchItem,
        useProxy: Boolean,
        context: Context? = null,
        allowWebViewRelay: Boolean = false,
    ): NativeVodSearchItem {
        val target = item.detailUrl.trim()
        if (target.isEmpty() || (!target.startsWith("http://", ignoreCase = true) && !target.startsWith("https://", ignoreCase = true))) {
            return item
        }
        val origin = safeOriginOf(target)
        var conn: HttpURLConnection? = null
        return try {
            var html = ""
            var finalUrl = target
            var needRelay = false
            val maxRead = if (allowWebViewRelay) 600_000 else 200_000
            try {
                val activeConn = ProxyRouter.openConnection(URL(target), useProxy)
                conn = activeConn
                activeConn.requestMethod = "GET"
                activeConn.instanceFollowRedirects = true
                activeConn.connectTimeout = if (allowWebViewRelay) 4500 else 3200
                activeConn.readTimeout = if (allowWebViewRelay) 6000 else 4200
                applyBrowserSearchHeaders(
                    conn = activeConn,
                    targetUrl = target,
                    referer = item.sourceBaseUrl.ifBlank { "$origin/" },
                    acceptHeader = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                )
                val code = activeConn.responseCode
                if (code in 200..299) {
                    val body = readBoundedDecoded(activeConn.inputStream ?: return item, maxRead, activeConn.contentType)
                    if (looksLikeAntiBotBody(body, code) || isSpaShellHtml(body)) {
                        needRelay = true
                    } else {
                        html = body
                        finalUrl = activeConn.url?.toString() ?: target
                    }
                } else if (code == 403 || code == 503) {
                    needRelay = true
                } else {
                    return item
                }
            } catch (_: Throwable) {
                needRelay = true
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
                conn = null
            }

            if (needRelay) {
                if (!allowWebViewRelay) {
                    return item.copy(metaEnrichedAtMs = -1L)
                }
                val relayRes = fetchHtmlViaWebViewRelay(target, origin, timeoutMs = 9_500)
                if (relayRes != null && relayRes.first in 200..299 && relayRes.second.length >= 120) {
                    if (looksLikeAntiBotBody(relayRes.second, relayRes.first)) {
                        markEphemeralHostSessionExpired(target)
                        return item
                    }
                    html = relayRes.second
                    finalUrl = relayRes.third.ifBlank { target }
                } else {
                    if (relayRes != null && (relayRes.first == 403 || relayRes.first == 503)) {
                        markEphemeralHostSessionExpired(target)
                    }
                    return item
                }
            }
            if (html.isBlank()) return item

            val metaDesc = META_DESC_REGEX.find(html)?.groupValues?.getOrNull(1)?.let { stripHtmlTagsCompact(it, 500) } ?: ""
            val metaImg = META_IMG_REGEX.find(html)?.groupValues?.getOrNull(1)?.let { resolveRelativeHttpUrl(finalUrl, it) } ?: ""
            val ssrEnrich = extractSsrHydrationVodItems(html, item.sourceSiteName, finalUrl, "").firstOrNull()

            val newLines = ArrayList<NativeVodPlayLine>(item.playLines)
            val directStreams = extractEmbeddedStreamsFromHtml(html, finalUrl)
            if (directStreams.isNotEmpty() && newLines.none { it.lineName == "自动解密直链" }) {
                val eps = directStreams.mapIndexed { idx, u ->
                    NativeVodEpisode(
                        name = if (directStreams.size == 1) "直链播放" else "直链 ${idx + 1}",
                        url = u,
                        isHls = isHlsStreamUrl(u),
                    )
                }
                newLines.add(0, NativeVodPlayLine("自动解密直链", eps, hasDirectStream = true))
            } else if (allowWebViewRelay && newLines.none { it.hasDirectStream }) {
                val extraScriptText = fetchExternalPlayerScriptsForDetail(html, finalUrl, useProxy)
                val dynCfg = detectDynamicPlayerConfig(html, extraScriptText)
                if (dynCfg != null) {
                    val dynEps = executeDynamicPlayerConfig(
                        detailHtml = html,
                        pageUrl = finalUrl,
                        dynCfg = dynCfg,
                        useProxy = useProxy,
                        extraScriptText = extraScriptText,
                    )
                    if (dynEps.isNotEmpty()) {
                        newLines.add(0, NativeVodPlayLine("动态接口解密直链", dynEps, hasDirectStream = true))
                    }
                }
                if (newLines.none { it.hasDirectStream }) {
                    val embedUrls = extractCandidateEmbedUrlsFromHtml(html, finalUrl).take(3)
                    val embedEps = ArrayList<NativeVodEpisode>(3)
                    val seenEmbedStreams = HashSet<String>()
                    for ((eIdx, embUrl) in embedUrls.withIndex()) {
                        val resolved = resolveEmbedIframeToDirectStream(embUrl, finalUrl, useProxy, hop = 0)
                        if (resolved != null && resolved.url.isNotBlank() && seenEmbedStreams.add(resolved.url)) {
                            embedEps.add(
                                NativeVodEpisode(
                                    name = if (embedUrls.size == 1) "嵌入式直链" else "嵌入线路 ${eIdx + 1}",
                                    url = resolved.url,
                                    isHls = isHlsStreamUrl(resolved.url),
                                    referer = resolved.referer,
                                    origin = resolved.origin,
                                    preferNoReferer = resolved.preferNoReferer,
                                )
                            )
                        }
                    }
                    if (embedEps.isNotEmpty()) {
                        newLines.add(0, NativeVodPlayLine("嵌入式直链", embedEps, hasDirectStream = true))
                    }
                }
            }

            // Parse HTML episode links (/vodplay/, /play/, /watch/, 第N集)
            if (newLines.none { it.lineName.startsWith("网页选集") }) {
                val epLinks = ArrayList<NativeVodEpisode>()
                val seenEpUrls = HashSet<String>()
                HTML_ANCHOR_REGEX.findAll(html).forEach { m ->
                    if (epLinks.size >= 80) return@forEach
                    val attrs = m.groupValues[1]
                    val inner = m.groupValues[2]
                    val href = ATTR_HREF_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.trim() ?: return@forEach
                    val low = href.lowercase(Locale.US)
                    val label = stripHtmlTagsCompact(inner, 32)
                    val looksLikeEp = low.contains("/vodplay/") || low.contains("/play/") || low.contains("/watch/") ||
                        label.startsWith("第") || label.contains("集") || label.equals("HD", ignoreCase = true) || label.contains("正片")
                    if (!looksLikeEp || label.isEmpty()) return@forEach
                    val abs = resolveRelativeHttpUrl(finalUrl, href)
                    if (abs.isNotEmpty() && seenEpUrls.add(abs)) {
                        epLinks.add(NativeVodEpisode(label, abs, isHlsStreamUrl(abs)))
                    }
                }
                if (epLinks.isNotEmpty()) {
                    newLines.add(
                        NativeVodPlayLine(
                            lineName = "网页选集（点播自动解密）",
                            episodes = epLinks,
                            hasDirectStream = epLinks.any { isDirectMediaUrl(it.url) },
                        )
                    )
                }
            }

            val primaryPoster = item.posterUrl.ifBlank { ssrEnrich?.posterUrl ?: metaImg }
            val fallbackPosters = NativePosterLoader.extractPosterCandidatesFromHtml(html, finalUrl)
                .filter { it.isNotBlank() && !it.equals(primaryPoster, ignoreCase = true) }
                .take(4)
            val extractedReleaseDate =
                Regex("\"(?:datePublished|uploadDate|releaseDate)\"\\s*:\\s*\"([^\"]{4,32})\"", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.getOrNull(1)?.trim()
                    ?: Regex("<meta[^>]+(?:property|name)=['\"](?:article:published_time|video:release_date|og:video:release_date)['\"][^>]+content=['\"]([^'\"]{4,32})['\"]", RegexOption.IGNORE_CASE)
                        .find(html)?.groupValues?.getOrNull(1)?.trim()
                    ?: Regex("(?:发行(?:日期|时间)?|上映(?:日期|时间)?|配信開始日|配信日|Release\\s*Date)\\s*[:：]?\\s*(?:</[^>]+>\\s*)*([0-9]{4}[-/.年][0-9]{1,2}[-/.月][0-9]{1,2}日?)", RegexOption.IGNORE_CASE)
                        .find(html)?.groupValues?.getOrNull(1)?.trim()
                    ?: ""

            val siteProfile = context?.let {
                NativeVodMetaEngine.getProfile(it, finalUrl.ifBlank { item.sourceBaseUrl })
            }
            val mergedPlot = item.plot.ifBlank { ssrEnrich?.plot ?: metaDesc }
            val baseMerged = item.copy(
                posterUrl = primaryPoster,
                plot = mergedPlot,
                director = item.director.ifBlank { ssrEnrich?.director ?: "" },
                actors = item.actors.ifBlank { ssrEnrich?.actors ?: "" },
                score = item.score.ifBlank { ssrEnrich?.score ?: "" },
                year = item.year.ifBlank { ssrEnrich?.year ?: "" },
                playLines = newLines,
                posterFallbacks = if (fallbackPosters.isNotEmpty()) fallbackPosters else item.posterFallbacks,
                releaseDate = item.releaseDate.ifBlank { extractedReleaseDate.take(24) },
            )
            val extractedMeta = NativeVodMetaEngine.extractStructuredMetadata(
                html = html,
                pageUrl = finalUrl,
                profile = siteProfile,
                existingItem = baseMerged,
                metaDesc = metaDesc,
            )
            val enriched = baseMerged.copy(
                director = baseMerged.director.ifBlank { extractedMeta.firstOrNull { it.rawKey == "director" }?.value.orEmpty() },
                actors = baseMerged.actors.ifBlank { extractedMeta.firstOrNull { it.rawKey == "cast" }?.value.orEmpty() },
                area = baseMerged.area.ifBlank { extractedMeta.firstOrNull { it.rawKey == "area" }?.value.orEmpty() },
                score = baseMerged.score.ifBlank { extractedMeta.firstOrNull { it.rawKey == "score" }?.value.orEmpty() },
                releaseDate = baseMerged.releaseDate.ifBlank { extractedMeta.firstOrNull { it.rawKey == "release" }?.value.orEmpty() },
                extraMeta = extractedMeta,
                metaEnrichedAtMs = System.currentTimeMillis(),
            )
            if (context != null) {
                NativeMetaPrefetcher.putCachedItem(context, enriched)
            }
            enriched
        } catch (_: Throwable) {
            item
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    /**
     * Fetches detail page for HTML/SSR items (or enriches plot/metadata/episodes) and auto-decrypts embedded streams.
     */
    fun fetchVodItemDetail(
        item: NativeVodSearchItem,
        useProxy: Boolean,
        context: Context? = null,
    ): NativeVodSearchItem {
        return fetchVodItemDetailFast(
            item = item,
            useProxy = useProxy,
            context = context,
            allowWebViewRelay = true,
        )
    }

    private fun fetchExternalPlayerScriptsForDetail(html: String, baseUrl: String, useProxy: Boolean): String {
        if (html.isBlank()) return ""
        val baseHost = extractHost(baseUrl).lowercase(Locale.US)
        val scriptSrcRegex = Regex("<script[^>]+\\bsrc\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
        val skipVendorRe = Regex("jquery|bootstrap|swiper|slick|lazyload|analytics|gtag|googletagmanager|googlesyndication|doubleclick|cloudflare|turnstile|recaptcha|hcaptcha|adsbygoogle|popads|exoclick|chnsrv|fontawesome", RegexOption.IGNORE_CASE)
        val candidates = LinkedHashSet<String>()
        scriptSrcRegex.findAll(html).forEach { m ->
            if (candidates.size >= 4) return@forEach
            val rawSrc = m.groupValues[1].trim()
            if (rawSrc.isEmpty() || skipVendorRe.containsMatchIn(rawSrc)) return@forEach
            val abs = resolveRelativeHttpUrl(baseUrl, rawSrc)
            if (abs.isEmpty()) return@forEach
            val host = extractHost(abs).lowercase(Locale.US)
            val sameSite = host == baseHost ||
                (baseHost.isNotEmpty() && host.endsWith(".$baseHost")) ||
                (host.isNotEmpty() && baseHost.endsWith(".$host"))
            if (sameSite || rawSrc.startsWith("/") || Regex("player|app|main|custom|site|video|play", RegexOption.IGNORE_CASE).containsMatchIn(abs)) {
                candidates.add(abs)
            }
        }
        if (candidates.isEmpty()) return ""
        val sb = StringBuilder()
        val origin = safeOriginOf(baseUrl)
        for (jsUrl in candidates) {
            var conn: HttpURLConnection? = null
            try {
                conn = ProxyRouter.openConnection(URL(jsUrl), useProxy)
                conn.requestMethod = "GET"
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 3500
                conn.readTimeout = 4500
                applyBrowserSearchHeaders(
                    conn = conn,
                    targetUrl = jsUrl,
                    referer = baseUrl.ifBlank { "$origin/" },
                    acceptHeader = "*/*",
                )
                if (conn.responseCode in 200..299) {
                    val body = readBoundedDecoded(conn.inputStream ?: continue, 120_000, conn.contentType)
                    if (body.isNotBlank()) {
                        sb.append('\n').append(body)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
        return sb.toString()
    }

    private fun extractCandidateEmbedUrlsFromHtml(html: String, baseUrl: String): List<String> {
        if (html.isBlank()) return emptyList()
        val skipEmbedRe = Regex("doubleclick|googlesyndication|adservice|juicyads|exoclick|trafficjunky|popads|chnsrv|recaptcha|hcaptcha|turnstile|challenge|about:blank|facebook\\.com/plugins|platform\\.twitter", RegexOption.IGNORE_CASE)
        val out = LinkedHashSet<String>()
        val iframeAnySrcRegex = Regex("<iframe[^>]+\\b(?:src|data-src|data-lazy-src)\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
        iframeAnySrcRegex.findAll(html).forEach { m ->
            val raw = m.groupValues[1].trim()
            if (raw.isEmpty() || skipEmbedRe.containsMatchIn(raw)) return@forEach
            val abs = resolveRelativeHttpUrl(baseUrl, raw)
            if (abs.isNotEmpty() && !skipEmbedRe.containsMatchIn(abs)) out.add(abs)
        }
        Regex("https?://[^\\s'\"<>\\\\]+/(?:e|embed|player|v)/[a-zA-Z0-9_-]{4,}[^\\s'\"<>\\\\]*", RegexOption.IGNORE_CASE)
            .findAll(html).take(8).forEach { m ->
                val raw = m.value.trim().trimEnd('"', '\'', ',', ';', ')', '}')
                if (!skipEmbedRe.containsMatchIn(raw)) out.add(raw)
            }
        return out.toList()
    }

    private fun resolveEmbedIframeToDirectStream(
        embedUrl: String,
        refererUrl: String,
        useProxy: Boolean,
        hop: Int,
    ): NativeResolvedEpisodeStream? {
        val clean = embedUrl.trim()
        if (clean.isEmpty() || hop > 2) return null
        if (isDirectMediaUrl(clean) || isHlsStreamUrl(clean)) {
            return NativeResolvedEpisodeStream(
                url = clean,
                referer = refererUrl,
                origin = safeOriginOf(refererUrl),
            )
        }
        var html = ""
        var finalEmbedUrl = clean
        val targetOrigin = safeOriginOf(clean)
        var needRelay = false
        var conn: HttpURLConnection? = null
        try {
            val activeConn = ProxyRouter.openConnection(URL(clean), useProxy)
            conn = activeConn
            activeConn.requestMethod = "GET"
            activeConn.instanceFollowRedirects = true
            activeConn.connectTimeout = 4500
            activeConn.readTimeout = 6000
            applyBrowserSearchHeaders(
                conn = activeConn,
                targetUrl = clean,
                referer = refererUrl.ifBlank { "$targetOrigin/" },
                acceptHeader = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            )
            val code = activeConn.responseCode
            if (code in 200..299) {
                val body = readBoundedDecoded(activeConn.inputStream ?: return null, 360_000, activeConn.contentType)
                if (looksLikeAntiBotBody(body, code)) {
                    needRelay = true
                } else {
                    html = body
                    finalEmbedUrl = activeConn.url?.toString() ?: clean
                }
            } else if (code == 403 || code == 503) {
                needRelay = true
            }
        } catch (_: Throwable) {
            needRelay = true
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }

        if (needRelay) {
            val relayRes = fetchHtmlViaWebViewRelay(clean, refererUrl.ifBlank { targetOrigin }, timeoutMs = 8_500)
            if (relayRes != null && relayRes.first in 200..299 && relayRes.second.length >= 100 && !looksLikeAntiBotBody(relayRes.second, relayRes.first)) {
                html = relayRes.second
                finalEmbedUrl = relayRes.third.ifBlank { clean }
            }
        }
        if (html.isBlank()) return null

        val streams = extractEmbeddedStreamsFromHtml(html, finalEmbedUrl)
        val direct = streams.firstOrNull { isDirectMediaUrl(it) || isHlsStreamUrl(it) }
        if (direct != null) {
            return NativeResolvedEpisodeStream(
                url = direct,
                referer = finalEmbedUrl,
                origin = safeOriginOf(finalEmbedUrl),
            )
        }
        if (hop < 2) {
            val nestedEmbeds = extractCandidateEmbedUrlsFromHtml(html, finalEmbedUrl)
                .filter { it != finalEmbedUrl && it != clean }
                .take(2)
            for (nested in nestedEmbeds) {
                val res = resolveEmbedIframeToDirectStream(nested, finalEmbedUrl, useProxy, hop + 1)
                if (res != null && res.url.isNotBlank()) return res
            }
        }
        return null
    }

    /**
     * Executes a detected dynamicPlayer AJAX endpoint (POST/GET) with rotating token/key fields,
     * optional CSRF header/extra static flags, and XOR/Base64 response decryption + 2-hop iframe embed drill.
     */
    fun executeDynamicPlayerConfig(
        detailHtml: String,
        pageUrl: String,
        dynCfg: JSONObject,
        useProxy: Boolean,
        extraCookie: String = "",
        extraScriptText: String = "",
    ): List<NativeVodEpisode> {
        val endpoint = dynCfg.optString("endpoint", "").trim()
        if (endpoint.isEmpty()) return emptyList()
        val apiUrl = resolveRelativeHttpUrl(pageUrl, endpoint)
        if (apiUrl.isEmpty()) return emptyList()
        val method = dynCfg.optString("method", "POST").uppercase(Locale.US)
        val encryption = dynCfg.optString("encryption", "plain").lowercase(Locale.US)
        val encField = dynCfg.optString("encField", "html").ifBlank { "html" }
        val filmIdParam = dynCfg.optString("filmIdParam", "filmId").ifBlank { "filmId" }
        val episodeParam = dynCfg.optString("episodeParam", "episode").ifBlank { "episode" }
        val filmIdAttr = dynCfg.optString("filmIdAttr", "data-id").ifBlank { "data-id" }
        val episodeAttr = dynCfg.optString("episodeAttr", "data-id").ifBlank { "data-id" }
        val tokenVar = dynCfg.optString("tokenVar", "").trim()
        val tokenParam = dynCfg.optString("tokenParam", "pt").ifBlank { "pt" }
        val keyVar = dynCfg.optString("keyVar", "").trim()
        val nextTokenField = dynCfg.optString("nextTokenField", "").trim()
        val nextKeyField = dynCfg.optString("nextKeyField", "").trim()
        val extraParams = dynCfg.optString("extraParams", "").trim()
        val needsCsrfHeader = dynCfg.optBoolean("needsCsrfHeader", false)
        val csrfToken = dynCfg.optString("csrfToken", "").trim().ifBlank {
            Regex("<meta[^>]+name\\s*=\\s*['\"]csrf-token['\"][^>]+content\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
                .find(detailHtml)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        }

        val combinedJsSource = if (extraScriptText.isNotEmpty()) "$detailHtml\n$extraScriptText" else detailHtml
        fun extractJsVar(varName: String): String {
            if (varName.isEmpty()) return ""
            val re = Regex("(?:window\\.|var\\s+|let\\s+|const\\s+)" + Regex.escape(varName) + "\\s*=\\s*['\"]([^'\"]+)['\"]")
            return re.find(combinedJsSource)?.groupValues?.getOrNull(1).orEmpty()
        }

        var currentToken = extractJsVar(tokenVar)
        var currentKey = extractJsVar(keyVar)
        val filmRe = Regex(Regex.escape(filmIdAttr) + "\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
        val epRe = Regex(Regex.escape(episodeAttr) + "\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
        var filmIds = filmRe.findAll(detailHtml).map { it.groupValues[1] }.filter { it.isNotBlank() }.distinct().take(6).toList()
        if (filmIds.isEmpty()) {
            filmIds = Regex("data-(?:source|film|movie|video|id)\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
                .findAll(detailHtml).map { it.groupValues[1] }.filter { it.isNotBlank() }.distinct().take(6).toList()
        }
        val epIds = epRe.findAll(detailHtml).map { it.groupValues[1] }.filter { it.isNotBlank() }.distinct().take(6).toList()
        val pairs = ArrayList<Pair<String, String>>(6)
        if (filmIds.isNotEmpty()) {
            val count = maxOf(filmIds.size, epIds.size).coerceAtMost(6)
            for (i in 0 until count) {
                pairs.add((filmIds.getOrNull(i) ?: filmIds.first()) to (epIds.getOrNull(i) ?: (i + 1).toString()))
            }
        } else {
            return emptyList()
        }
        val origin = try {
            val u = URL(pageUrl)
            val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
            "${u.protocol}://${u.host}$portPart"
        } catch (_: Throwable) {
            ""
        }
        val resolvedCookie = extraCookie.ifBlank { getEphemeralHostSessionCookie(pageUrl) }
        val out = ArrayList<NativeVodEpisode>(pairs.size)
        val seenUrls = HashSet<String>()
        for ((idx, pair) in pairs.withIndex()) {
            var conn: HttpURLConnection? = null
            try {
                val queryParts = ArrayList<String>(4)
                queryParts.add("${Uri.encode(filmIdParam)}=${Uri.encode(pair.first)}")
                queryParts.add("${Uri.encode(episodeParam)}=${Uri.encode(pair.second)}")
                if (currentToken.isNotEmpty()) queryParts.add("${Uri.encode(tokenParam)}=${Uri.encode(currentToken)}")
                if (extraParams.isNotEmpty()) queryParts.add(extraParams)
                val payload = queryParts.joinToString("&")
                val reqUrl = if (method == "GET") {
                    if (apiUrl.contains("?")) "$apiUrl&$payload" else "$apiUrl?$payload"
                } else {
                    apiUrl
                }
                conn = ProxyRouter.openConnection(URL(reqUrl), useProxy)
                conn.requestMethod = if (method == "GET") "GET" else "POST"
                conn.connectTimeout = 5500
                conn.readTimeout = 7000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36")
                conn.setRequestProperty("Accept", "application/json,text/html,*/*")
                conn.setRequestProperty("X-Requested-With", "XMLHttpRequest")
                conn.setRequestProperty("Referer", pageUrl)
                if (origin.isNotEmpty()) conn.setRequestProperty("Origin", origin)
                if (resolvedCookie.isNotEmpty()) conn.setRequestProperty("Cookie", resolvedCookie)
                if ((needsCsrfHeader || csrfToken.isNotEmpty()) && csrfToken.isNotEmpty()) {
                    conn.setRequestProperty("X-CSRF-TOKEN", csrfToken)
                }
                if (method != "GET") {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    conn.outputStream.use { os -> os.write(payload.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val setCookies = conn.headerFields?.entries
                    ?.firstOrNull { it.key.equals("Set-Cookie", ignoreCase = true) }
                    ?.value
                val expMs = parseAntiBotCookieExpiryMs(setCookies)
                if (expMs != null && !setCookies.isNullOrEmpty()) {
                    val cookieLine = setCookies.mapNotNull { it.substringBefore(';').trim().takeIf { s -> s.contains('=') } }.joinToString("; ")
                    if (cookieLine.isNotEmpty()) saveEphemeralHostSession(pageUrl, cookieLine, expMs)
                }
                if (code == 403 || code == 503) {
                    markEphemeralHostSessionExpired(pageUrl)
                    continue
                }
                if (code !in 200..299) continue
                val body = readBoundedDecoded(conn.inputStream ?: continue, 200_000, conn.contentType).trim()
                val decodedText = if (body.startsWith("{")) {
                    val json = JSONObject(body)
                    if (nextTokenField.isNotEmpty()) {
                        json.optString(nextTokenField, "").takeIf { it.isNotBlank() }?.let { currentToken = it }
                    }
                    if (nextKeyField.isNotEmpty()) {
                        json.optString(nextKeyField, "").takeIf { it.isNotBlank() }?.let { currentKey = it }
                    }
                    val rawEnc = json.optString(encField, "").trim()
                        .ifBlank { json.optString("html", "").trim() }
                        .ifBlank { json.optString("url", "").trim() }
                        .ifBlank { json.optString("data", "").trim() }
                    when {
                        rawEnc.isEmpty() -> body
                        encryption == "xor" -> decodeBase64Xor(rawEnc, currentKey)
                        encryption == "base64" -> try {
                            String(Base64.decode(rawEnc, Base64.DEFAULT), Charsets.UTF_8)
                        } catch (_: Throwable) {
                            rawEnc
                        }
                        else -> rawEnc
                    }
                } else {
                    body
                }
                val streams = extractEmbeddedStreamsFromHtml(decodedText, pageUrl)
                val directStream = streams.firstOrNull { isDirectMediaUrl(it) || isHlsStreamUrl(it) }
                if (!directStream.isNullOrBlank()) {
                    if (seenUrls.add(directStream)) {
                        out.add(
                            NativeVodEpisode(
                                name = "动态线路 ${idx + 1}",
                                url = directStream,
                                isHls = isHlsStreamUrl(directStream),
                                referer = pageUrl,
                                origin = origin,
                            )
                        )
                    }
                } else {
                    val embedUrls = extractCandidateEmbedUrlsFromHtml(decodedText, pageUrl).take(2)
                    for (embUrl in embedUrls) {
                        val resolved = resolveEmbedIframeToDirectStream(embUrl, pageUrl, useProxy, hop = 0)
                        if (resolved != null && resolved.url.isNotBlank() && seenUrls.add(resolved.url)) {
                            out.add(
                                NativeVodEpisode(
                                    name = "动态线路 ${idx + 1}",
                                    url = resolved.url,
                                    isHls = isHlsStreamUrl(resolved.url),
                                    referer = resolved.referer,
                                    origin = resolved.origin,
                                    preferNoReferer = resolved.preferNoReferer,
                                )
                            )
                            break
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
        return out
    }

    fun resolveEpisodeStreamDetail(
        epUrl: String,
        referer: String = "",
        useProxy: Boolean = false,
    ): NativeResolvedEpisodeStream {
        val clean = epUrl.trim()
        if (clean.isEmpty()) return NativeResolvedEpisodeStream("")
        if (isDirectMediaUrl(clean) || isHlsStreamUrl(clean)) {
            return NativeResolvedEpisodeStream(
                url = clean,
                referer = referer,
                origin = safeOriginOf(referer),
            )
        }
        val decryptedDirect = autoDecryptPlayUrl(clean)
        if (decryptedDirect.isNotEmpty() && (isDirectMediaUrl(decryptedDirect) || isHlsStreamUrl(decryptedDirect))) {
            return NativeResolvedEpisodeStream(
                url = decryptedDirect,
                referer = clean,
                origin = safeOriginOf(clean),
            )
        }

        fun fetchAndExtract(targetUrl: String, ref: String, hop: Int): NativeResolvedEpisodeStream {
            val targetOrigin = safeOriginOf(targetUrl)
            var conn: HttpURLConnection? = null
            return try {
                var html = ""
                var finalU = targetUrl
                var ephCookie = getEphemeralHostSessionCookie(targetUrl)
                var needRelay = false
                try {
                    val activeConn = ProxyRouter.openConnection(URL(targetUrl), useProxy)
                    conn = activeConn
                    activeConn.requestMethod = "GET"
                    activeConn.instanceFollowRedirects = true
                    activeConn.connectTimeout = 4500
                    activeConn.readTimeout = 6000
                    applyBrowserSearchHeaders(
                        conn = activeConn,
                        targetUrl = targetUrl,
                        referer = ref.ifBlank { "$targetOrigin/" },
                        acceptHeader = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                    )
                    val respCode = activeConn.responseCode
                    if (respCode == 403 || respCode == 503) {
                        needRelay = true
                    } else if (respCode !in 200..299) {
                        return NativeResolvedEpisodeStream("")
                    } else {
                        val body = readBoundedDecoded(activeConn.inputStream ?: return NativeResolvedEpisodeStream(""), 360_000, activeConn.contentType)
                        if (looksLikeAntiBotBody(body, respCode) || isSpaShellHtml(body)) {
                            needRelay = true
                        } else {
                            html = body
                            finalU = activeConn.url?.toString() ?: targetUrl
                        }
                    }
                } catch (_: Throwable) {
                    needRelay = true
                } finally {
                    try { conn?.disconnect() } catch (_: Throwable) {}
                    conn = null
                }

                if (needRelay) {
                    val relayRes = fetchHtmlViaWebViewRelay(targetUrl, ref.ifBlank { targetOrigin }, timeoutMs = 9_500)
                    if (relayRes != null && relayRes.first in 200..299 && relayRes.second.length >= 120) {
                        if (looksLikeAntiBotBody(relayRes.second, relayRes.first)) {
                            markEphemeralHostSessionExpired(targetUrl)
                            return NativeResolvedEpisodeStream("")
                        }
                        html = relayRes.second
                        finalU = relayRes.third.ifBlank { targetUrl }
                        ephCookie = getEphemeralHostSessionCookie(targetUrl)
                    } else {
                        if (relayRes != null && (relayRes.first == 403 || relayRes.first == 503)) {
                            markEphemeralHostSessionExpired(targetUrl)
                        }
                        return NativeResolvedEpisodeStream("")
                    }
                }
                if (html.isBlank()) return NativeResolvedEpisodeStream("")

                val streams = extractEmbeddedStreamsFromHtml(html, finalU)
                val direct = streams.firstOrNull { isDirectMediaUrl(it) || isHlsStreamUrl(it) }
                if (direct != null) {
                    return NativeResolvedEpisodeStream(
                        url = direct,
                        referer = finalU,
                        origin = safeOriginOf(finalU),
                    )
                }
                val extraScripts = fetchExternalPlayerScriptsForDetail(html, finalU, useProxy)
                val dynCfg = detectDynamicPlayerConfig(html, extraScripts)
                if (dynCfg != null) {
                    val dynEps = executeDynamicPlayerConfig(html, finalU, dynCfg, useProxy, ephCookie, extraScripts)
                    val firstDyn = dynEps.firstOrNull { it.url.isNotBlank() }
                    if (firstDyn != null) {
                        return NativeResolvedEpisodeStream(
                            url = firstDyn.url,
                            referer = firstDyn.referer.ifBlank { finalU },
                            origin = firstDyn.origin.ifBlank { safeOriginOf(finalU) },
                            preferNoReferer = firstDyn.preferNoReferer,
                        )
                    }
                }
                if (hop < 2) {
                    val embedUrls = extractCandidateEmbedUrlsFromHtml(html, finalU)
                        .filter { it != finalU && it != targetUrl }
                        .take(3)
                    for (absIfr in embedUrls) {
                        val sub = fetchAndExtract(absIfr, finalU, hop + 1)
                        if (sub.url.isNotBlank()) return sub
                    }
                }
                val fallbackStream = streams.firstOrNull().orEmpty()
                if (fallbackStream.isNotBlank()) {
                    NativeResolvedEpisodeStream(
                        url = fallbackStream,
                        referer = finalU,
                        origin = safeOriginOf(finalU),
                    )
                } else {
                    NativeResolvedEpisodeStream("")
                }
            } catch (_: Throwable) {
                NativeResolvedEpisodeStream("")
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
        return fetchAndExtract(clean, referer, 0)
    }

    fun resolveEpisodeStreamUrl(epUrl: String, referer: String = "", useProxy: Boolean = false): String {
        return resolveEpisodeStreamDetail(epUrl, referer, useProxy).url
    }

    private fun sniffContainerMagic(bytes: ByteArray, length: Int, contentType: String, url: String): String {
        if (length >= 4) {
            // Check #EXTM3U
            if (length >= 7 && bytes[0] == '#'.code.toByte() && bytes[1] == 'E'.code.toByte() && bytes[2] == 'X'.code.toByte()) {
                return "HLS"
            }
            // MPEG-TS (0x47 sync byte at 0, and optionally 188)
            if ((bytes[0].toInt() and 0xFF) == 0x47 && (length < 189 || (bytes[188].toInt() and 0xFF) == 0x47)) {
                return "MPEG-TS"
            }
            // M2TS (192-byte packet, 0x47 at byte 4)
            if (length >= 197 && (bytes[4].toInt() and 0xFF) == 0x47 && (bytes[196].toInt() and 0xFF) == 0x47) {
                return "M2TS"
            }
            // MP4 / fMP4 ('ftyp', 'moof', 'styp')
            if (length >= 8) {
                val box = String(bytes, 4, 4, Charsets.ISO_8859_1)
                if (box == "ftyp" || box == "moof" || box == "styp" || box == "mdat") return "MP4/fMP4"
            }
            // MKV / WebM (EBML 0x1A 0x45 0xDF 0xA3)
            if ((bytes[0].toInt() and 0xFF) == 0x1A && (bytes[1].toInt() and 0xFF) == 0x45 &&
                (bytes[2].toInt() and 0xFF) == 0xDF && (bytes[3].toInt() and 0xFF) == 0xA3
            ) {
                return if (contentType.contains("webm", ignoreCase = true) || url.contains(".webm", ignoreCase = true)) "WebM" else "MKV"
            }
            // FLV ('FLV')
            if (bytes[0] == 'F'.code.toByte() && bytes[1] == 'L'.code.toByte() && bytes[2] == 'V'.code.toByte()) {
                return "FLV"
            }
            // PNG/JPEG/HTML masquerading check (common anti-hotlink fake TS segments)
            if ((bytes[0].toInt() and 0xFF) == 0x89 && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte()) {
                return "TS-PNG伪装"
            }
            if ((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8) {
                return "TS-JPG伪装"
            }
        }
        val lowCt = contentType.lowercase(Locale.US)
        return when {
            lowCt.contains("mpegurl") || isHlsStreamUrl(url) -> "HLS"
            lowCt.contains("mp2t") -> "MPEG-TS"
            lowCt.contains("mp4") -> "MP4"
            lowCt.contains("webm") -> "WebM"
            lowCt.contains("matroska") -> "MKV"
            else -> "BINARY"
        }
    }

    private fun formatResolutionTag(rawWxH: String): String {
        val parts = rawWxH.lowercase(Locale.US).split('x')
        if (parts.size != 2) return rawWxH
        val w = parts[0].toIntOrNull() ?: return rawWxH
        val h = parts[1].toIntOrNull() ?: return rawWxH
        val shortEdge = minOf(w, h)
        return when {
            shortEdge >= 2160 -> "4K"
            shortEdge >= 1440 -> "2K"
            shortEdge >= 1080 -> "1080p"
            shortEdge >= 720 -> "720p"
            shortEdge >= 480 -> "480p"
            else -> "${w}×${h}"
        }
    }

    /**
     * Real pure-native stream playback verifier (Phase 31):
     * - For HLS (.m3u8): parses master/variant playlists, extracts resolution/codecs/duration/encryption,
     *   resolves first media segment, and fetches ranged bytes (0..65535) to verify real TS/fMP4 playability.
     * - For direct streams (MP4/MKV/FLV/TS): fetches ranged bytes (0..65535) and sniffs binary container magic.
     */
    fun verifyMediaStreamReal(
        streamUrl: String,
        referer: String = "",
        useProxy: Boolean = false,
    ): NativeStreamVerifyResult {
        val cleanUrl = streamUrl.trim()
        if (!cleanUrl.startsWith("http://", ignoreCase = true) && !cleanUrl.startsWith("https://", ignoreCase = true)) {
            return NativeStreamVerifyResult(ok = false, streamUrl = cleanUrl, message = "无效流地址")
        }
        val t0 = System.currentTimeMillis()

        val defaultMobileUa =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun originOf(raw: String): String {
            return try {
                val u = URL(raw)
                val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
                "${u.protocol}://${u.host}$portPart"
            } catch (_: Throwable) {
                ""
            }
        }

        fun fetchBytes(url: String, ref: String, rangeHeader: String?, maxBytes: Int): Triple<Int, String, Pair<String, ByteArray>> {
            var conn: HttpURLConnection? = null
            return try {
                conn = ProxyRouter.openConnection(URL(url), useProxy)
                conn.requestMethod = "GET"
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 5000
                conn.readTimeout = 7000
                val urlUa = getEphemeralHostSessionUserAgent(url)
                val ua = if (urlUa.isNotBlank() && urlUa != MOBILE_CHROME_UA) {
                    urlUa
                } else if (ref.isNotBlank()) {
                    getEphemeralHostSessionUserAgent(ref).ifBlank { defaultMobileUa }
                } else {
                    urlUa.ifBlank { defaultMobileUa }
                }
                conn.setRequestProperty("User-Agent", ua)
                conn.setRequestProperty("Accept", "*/*")
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en-US;q=0.8,en;q=0.7")
                if (ref.isNotBlank()) {
                    conn.setRequestProperty("Referer", ref)
                    val refOrigin = originOf(ref)
                    if (refOrigin.isNotBlank()) conn.setRequestProperty("Origin", refOrigin)
                }
                val vCookie = getEphemeralHostSessionCookie(url)
                    .ifBlank {
                        val refHost = if (ref.isNotBlank()) extractHost(ref).lowercase(Locale.US) else ""
                        val uHost = extractHost(url).lowercase(Locale.US)
                        if (refHost.isNotEmpty() && refHost == uHost) getEphemeralHostSessionCookie(ref) else ""
                    }
                if (vCookie.isNotEmpty()) conn.setRequestProperty("Cookie", vCookie)
                if (!rangeHeader.isNullOrBlank()) conn.setRequestProperty("Range", rangeHeader)
                val code = conn.responseCode
                val finalU = conn.url?.toString() ?: url
                val ct = conn.contentType ?: ""
                if (code !in 200..299) {
                    Triple(code, finalU, ct to ByteArray(0))
                } else {
                    val out = ByteArrayOutputStream(minOf(maxBytes, 32768))
                    val buf = ByteArray(8192)
                    conn.inputStream?.use { ins ->
                        var total = 0
                        while (total < maxBytes) {
                            val n = ins.read(buf, 0, minOf(buf.size, maxBytes - total))
                            if (n == -1) break
                            out.write(buf, 0, n)
                            total += n
                        }
                    }
                    Triple(code, finalU, ct to out.toByteArray())
                }
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }

        return try {
            val looksHls = isHlsStreamUrl(cleanUrl)
            val initRange = if (looksHls) null else "bytes=0-65535"
            val initMax = if (looksHls) 262_144 else 65_536
            val refOriginSlash = originOf(referer).takeIf { it.isNotBlank() }?.let { "$it/" } ?: ""

            // Retry ladder matching Web verifyStreamPlayability:
            // 1) exact Referer+Origin  2) origin-only Referer  3) no Referer  4) no Range  5) WebView relay (HLS)
            val attempts = ArrayList<Pair<String, String?>>(4)
            attempts.add(referer to initRange)
            if (refOriginSlash.isNotBlank() && refOriginSlash != referer) {
                attempts.add(refOriginSlash to initRange)
            }
            if (referer.isNotBlank()) {
                attempts.add("" to initRange)
            }
            if (initRange != null) {
                attempts.add("" to null)
            }

            var code = 0
            var finalU = cleanUrl
            var ct = ""
            var bytes = ByteArray(0)
            for ((tryRef, tryRange) in attempts) {
                val res = fetchBytes(cleanUrl, tryRef, tryRange, initMax)
                code = res.first
                finalU = res.second
                ct = res.third.first
                bytes = res.third.second
                if (code in 200..299 && bytes.isNotEmpty()) break
                if (code !in setOf(403, 404, 405, 416, 501, 502, 503)) break
            }

            // Last-resort headless WebView relay for HLS playlists blocked by TLS/Cloudflare (403/503)
            if ((code == 403 || code == 503) && looksHls) {
                val relayOrigin = originOf(referer).ifBlank { originOf(cleanUrl) }
                val relayRes = fetchHtmlViaWebViewRelay(cleanUrl, relayOrigin, timeoutMs = 8_000)
                if (relayRes != null && relayRes.first in 200..299 && relayRes.second.trimStart().startsWith("#EXTM3U")) {
                    code = relayRes.first
                    finalU = relayRes.third.ifBlank { cleanUrl }
                    ct = "application/vnd.apple.mpegurl"
                    bytes = relayRes.second.toByteArray(Charsets.UTF_8)
                }
            }

            if (code !in 200..299 || bytes.isEmpty()) {
                return NativeStreamVerifyResult(
                    ok = false,
                    streamUrl = cleanUrl,
                    finalUrl = finalU,
                    statusCode = code,
                    latencyMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                    message = if (code > 0) "流接口返回 HTTP $code" else "流拉取失败或空响应",
                )
            }

            val headText = String(bytes, 0, minOf(bytes.size, 64), Charsets.UTF_8).trimStart()
            val isM3u8 = headText.startsWith("#EXTM3U") || (looksHls && ct.contains("mpegurl", ignoreCase = true))
            if (isM3u8) {
                var playlistText = String(bytes, Charsets.UTF_8)
                var playlistBase = finalU
                var isMaster = false
                var variantCount = 0
                var resolutionLabel = ""
                var codecHint = ""

                if (playlistText.contains("#EXT-X-STREAM-INF")) {
                    isMaster = true
                    val lines = playlistText.lineSequence().map { it.trim() }.toList()
                    var bestVariantUrl = ""
                    var bestPixels = -1
                    for (i in lines.indices) {
                        val ln = lines[i]
                        if (ln.startsWith("#EXT-X-STREAM-INF")) {
                            variantCount++
                            val resRaw = HLS_RES_REGEX.find(ln)?.groupValues?.getOrNull(1) ?: ""
                            val codecs = HLS_CODECS_REGEX.find(ln)?.groupValues?.getOrNull(1) ?: ""
                            var nextIdx = i + 1
                            while (nextIdx < lines.size && (lines[nextIdx].isEmpty() || lines[nextIdx].startsWith("#"))) {
                                nextIdx++
                            }
                            if (nextIdx < lines.size) {
                                val subUrl = resolveRelativeHttpUrl(playlistBase, lines[nextIdx])
                                val pixels = resRaw.lowercase(Locale.US).split('x').let {
                                    if (it.size == 2) (it[0].toIntOrNull() ?: 0) * (it[1].toIntOrNull() ?: 0) else 0
                                }
                                if (bestVariantUrl.isEmpty() || pixels > bestPixels) {
                                    bestPixels = pixels
                                    bestVariantUrl = subUrl
                                    if (resRaw.isNotEmpty()) resolutionLabel = formatResolutionTag(resRaw)
                                    if (codecs.isNotEmpty()) codecHint = codecs.substringBefore(',')
                                }
                            }
                        }
                    }
                    if (bestVariantUrl.isNotEmpty()) {
                        val (subCode, subFinal, subPair) = fetchBytes(bestVariantUrl, referer.ifBlank { playlistBase }, null, 262_144)
                        if (subCode in 200..299 && subPair.second.isNotEmpty()) {
                            playlistText = String(subPair.second, Charsets.UTF_8)
                            playlistBase = subFinal
                        }
                    }
                }

                val encrypted = playlistText.contains("#EXT-X-KEY", ignoreCase = true) && !playlistText.contains("METHOD=NONE", ignoreCase = true)
                var totalSec = 0.0
                HLS_EXTINF_REGEX.findAll(playlistText).forEach { m ->
                    totalSec += m.groupValues[1].toDoubleOrNull() ?: 0.0
                }
                val segUrls = playlistText.lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .toList()
                val segCount = segUrls.size
                val firstSegUrl = segUrls.firstOrNull()?.let { resolveRelativeHttpUrl(playlistBase, it) } ?: ""

                var firstSegOk = false
                var firstSegBytes = 0
                var segContainer = "HLS"
                if (firstSegUrl.isNotEmpty()) {
                    try {
                        val (sCode, _, sPair) = fetchBytes(firstSegUrl, referer.ifBlank { playlistBase }, "bytes=0-32767", 32_768)
                        firstSegBytes = sPair.second.size
                        if (sCode in 200..299 && firstSegBytes >= 188) {
                            val segHead = String(sPair.second, 0, minOf(firstSegBytes, 64), Charsets.UTF_8).trimStart()
                            val segIsHtml = segHead.startsWith("<!DOCTYPE", ignoreCase = true) ||
                                segHead.startsWith("<html", ignoreCase = true) ||
                                segHead.startsWith("<?xml", ignoreCase = true)
                            if (segIsHtml) {
                                segContainer = "HLS·HTML阻断"
                                firstSegOk = false
                            } else {
                                val magic = sniffContainerMagic(sPair.second, firstSegBytes, sPair.first, firstSegUrl)
                                segContainer = if (magic == "BINARY") "HLS" else "HLS·$magic"
                                firstSegOk = true
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }

                val latency = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                val ok = segCount > 0 && (firstSegOk || encrypted)
                val durStr = if (totalSec > 5.0) " · ${formatDuration(totalSec)}" else ""
                val resPart = if (resolutionLabel.isNotEmpty()) " · $resolutionLabel" else ""
                val encPart = if (encrypted) " · AES加密" else ""
                val msg = if (ok) {
                    "真播通过：$segContainer$resPart$durStr$encPart（${segCount}片 · ${latency}ms）"
                } else {
                    "清单可读但首分片不可达（${segCount}片 · ${latency}ms）"
                }
                NativeStreamVerifyResult(
                    ok = ok,
                    streamUrl = cleanUrl,
                    finalUrl = playlistBase,
                    statusCode = code,
                    latencyMs = latency,
                    containerType = segContainer,
                    isHls = true,
                    isMasterPlaylist = isMaster,
                    variantCount = variantCount,
                    segmentCount = segCount,
                    firstSegmentOk = firstSegOk,
                    firstSegmentBytes = firstSegBytes,
                    resolutionLabel = resolutionLabel,
                    codecHint = codecHint,
                    estimatedDurationSec = totalSec.toInt(),
                    encrypted = encrypted,
                    message = msg,
                )
            } else {
                val container = sniffContainerMagic(bytes, bytes.size, ct, finalU)
                val isHtmlError = headText.startsWith("<!DOCTYPE", ignoreCase = true) || headText.startsWith("<html", ignoreCase = true)
                val ok = !isHtmlError && bytes.size >= 512 && container != "BINARY"
                val latency = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                NativeStreamVerifyResult(
                    ok = ok,
                    streamUrl = cleanUrl,
                    finalUrl = finalU,
                    statusCode = code,
                    latencyMs = latency,
                    containerType = if (isHtmlError) "HTML(非流)" else container,
                    isHls = false,
                    firstSegmentOk = ok,
                    firstSegmentBytes = bytes.size,
                    message = if (ok) {
                        "真播通过：直链 $container（首包 ${formatBytes(bytes.size.toLong())} · ${latency}ms）"
                    } else {
                        "返回非媒体内容（${if (isHtmlError) "HTML 网页" else container} · ${latency}ms）"
                    },
                )
            }
        } catch (t: Throwable) {
            NativeStreamVerifyResult(
                ok = false,
                streamUrl = cleanUrl,
                latencyMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                message = "流校验异常：${t.message?.take(60) ?: t.javaClass.simpleName}",
            )
        }
    }

    /** Atomically writes back real playback verification results to workspace sites & memory records. */
    fun applyVerifyQueueResults(
        context: Context,
        workspaceId: String,
        items: List<NativeSiteVerifyQueueItem>,
    ): NativeAppSnapshot {
        val byId = HashMap<String, NativeSiteVerifyQueueItem>(items.size)
        for (it in items) byId[it.siteId] = it
        if (byId.isEmpty()) return loadSnapshot(context)
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            var changed = false
            val nextWorkspaces = snap.workspaces.mapIndexed { wsIdx, ws ->
                if (ws.id != workspaceId) return@mapIndexed ws
                var wsChanged = false
                val nextSites = ws.sites.mapIndexed { siteIdx, site ->
                    val res = byId[site.id] ?: return@mapIndexed site
                    if (res.ok || res.cmsApiUrl.isNotBlank()) {
                        val copy = copyJsonObject(site.rawJson)
                        if (res.ok) copy.put("playableVerified", true)
                        if (res.cmsApiUrl.isNotBlank()) copy.put("cmsApiUrl", res.cmsApiUrl)
                        wsChanged = true
                        changed = true
                        parseSingleSiteItem(copy, wsIdx, siteIdx)
                    } else {
                        site
                    }
                }
                if (wsChanged) ws.copy(sites = nextSites) else ws
            }
            if (!changed) return snap
            persistWorkspacesFromSnapshot(context, nextWorkspaces)
            return patchWorkspacesSnapshot(context, nextWorkspaces)
        }
    }

    /**
     * Pure-native concurrent Real Playback Verification Queue (Phase 31):
     * For each enabled site, fetches a live sample VOD item (CMS JSON/XML -> SSR -> HTML fallback),
     * resolves & auto-decrypts a sample stream URL, runs real HLS/segment/container verification,
     * and optionally writes verified playable status back into the workspace.
     */
    fun runRealPlaybackVerifyQueue(
        context: Context,
        workspaceId: String,
        sites: List<NativeSiteItem>,
        globalProxyEnabled: Boolean,
        autoWriteBack: Boolean = true,
        onProgress: (done: Int, total: Int, latest: NativeSiteVerifyQueueItem) -> Unit = { _, _, _ -> },
    ): NativeSiteVerifyQueueSummary {
        val targets = sites.filter { it.enabled && it.baseUrl.isNotBlank() }.take(20)
        if (targets.isEmpty()) {
            return NativeSiteVerifyQueueSummary(0, 0, 0, 0, 0)
        }
        val t0 = System.currentTimeMillis()
        val total = targets.size
        val results = Array<NativeSiteVerifyQueueItem?>(total) { null }
        val pool = Executors.newFixedThreadPool(minOf(4, total))
        val doneCounter = java.util.concurrent.atomic.AtomicInteger(0)

        fun verifyOneSite(site: NativeSiteItem): NativeSiteVerifyQueueItem {
            val st0 = System.currentTimeMillis()
            val useProxy = site.useProxy || globalProxyEnabled
            return try {
                val searchRes = searchVodCatalog(
                    siteName = site.name,
                    rawBaseUrl = site.baseUrl,
                    keyword = "",
                    useProxy = useProxy,
                    cachedCmsApiUrl = site.cmsApiUrl,
                    page = 1,
                )
                if (!searchRes.ok || searchRes.items.isEmpty()) {
                    return NativeSiteVerifyQueueItem(
                        siteId = site.id,
                        siteName = site.name,
                        baseUrl = site.baseUrl,
                        ok = false,
                        statusLabel = "片库无响应",
                        latencyMs = (System.currentTimeMillis() - st0).coerceAtLeast(0L),
                        message = searchRes.message.ifBlank { "未拉取到样本影片" },
                    )
                }
                var sample = searchRes.items.firstOrNull { vod -> vod.playLines.any { it.hasDirectStream } }
                    ?: searchRes.items.first()
                if (sample.playLines.isEmpty() && sample.detailUrl.isNotBlank()) {
                    sample = fetchVodItemDetail(sample, useProxy)
                }
                val firstEp = sample.playLines.firstOrNull { it.hasDirectStream }?.episodes?.firstOrNull()
                    ?: sample.playLines.firstOrNull()?.episodes?.firstOrNull()
                if (firstEp == null) {
                    return NativeSiteVerifyQueueItem(
                        siteId = site.id,
                        siteName = site.name,
                        baseUrl = site.baseUrl,
                        ok = false,
                        statusLabel = "无直链样本",
                        sampleTitle = sample.title,
                        cmsApiUrl = searchRes.endpointUrl,
                        engineTag = sample.engineTag,
                        latencyMs = (System.currentTimeMillis() - st0).coerceAtLeast(0L),
                        message = "获取到「${sample.title}」但无播放地址",
                    )
                }
                val resolvedStream = resolveEpisodeStreamUrl(firstEp.url, sample.detailUrl.ifBlank { site.baseUrl }, useProxy)
                    .ifBlank { firstEp.url }
                val verifyRes = verifyMediaStreamReal(
                    streamUrl = resolvedStream,
                    referer = sample.detailUrl.ifBlank { site.baseUrl },
                    useProxy = useProxy,
                )
                val badge = buildString {
                    if (verifyRes.ok) {
                        append(verifyRes.containerType.ifBlank { "可播" })
                        if (verifyRes.resolutionLabel.isNotBlank()) append("·").append(verifyRes.resolutionLabel)
                    } else {
                        append("流校验失败")
                    }
                }
                NativeSiteVerifyQueueItem(
                    siteId = site.id,
                    siteName = site.name,
                    baseUrl = site.baseUrl,
                    ok = verifyRes.ok,
                    statusLabel = badge,
                    sampleTitle = sample.title,
                    sampleStreamUrl = resolvedStream,
                    streamVerify = verifyRes,
                    cmsApiUrl = searchRes.endpointUrl,
                    engineTag = sample.engineTag,
                    latencyMs = (System.currentTimeMillis() - st0).coerceAtLeast(0L),
                    message = "${sample.title} · ${verifyRes.message}",
                )
            } catch (t: Throwable) {
                NativeSiteVerifyQueueItem(
                    siteId = site.id,
                    siteName = site.name,
                    baseUrl = site.baseUrl,
                    ok = false,
                    statusLabel = "异常",
                    latencyMs = (System.currentTimeMillis() - st0).coerceAtLeast(0L),
                    message = t.message?.take(60) ?: t.javaClass.simpleName,
                )
            }
        }

        try {
            val futures = targets.mapIndexed { idx, site ->
                idx to pool.submit(Callable {
                    val item = verifyOneSite(site)
                    results[idx] = item
                    val done = doneCounter.incrementAndGet()
                    try { onProgress(done, total, item) } catch (_: Throwable) {}
                    item
                })
            }
            for ((idx, future) in futures) {
                try {
                    future.get(22L, TimeUnit.SECONDS)
                } catch (_: Throwable) {
                    if (results[idx] == null) {
                        val s = targets[idx]
                        results[idx] = NativeSiteVerifyQueueItem(
                            siteId = s.id,
                            siteName = s.name,
                            baseUrl = s.baseUrl,
                            ok = false,
                            statusLabel = "超时",
                            message = "校验超时（22s）",
                        )
                    }
                }
            }
        } finally {
            pool.shutdownNow()
        }

        val finalList = results.filterNotNull()
        val playable = finalList.count { it.ok }
        val cmsCnt = finalList.count { it.engineTag.startsWith("CMS") }
        val htmlSsrCnt = finalList.count { it.engineTag == "SSR" || it.engineTag == "HTML" }
        val failed = finalList.size - playable
        val updatedSnap = if (autoWriteBack && workspaceId.isNotBlank() && finalList.any { it.ok || it.cmsApiUrl.isNotBlank() }) {
            applyVerifyQueueResults(context, workspaceId, finalList)
        } else {
            null
        }
        val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
        appendLog("INFO", "VERIFY_QUEUE", "真播队列完成：$playable/$total 可播（CMS $cmsCnt / SSR·HTML $htmlSsrCnt，${elapsed}ms）")
        return NativeSiteVerifyQueueSummary(
            totalSites = total,
            playableCount = playable,
            cmsCount = cmsCnt,
            htmlSsrCount = htmlSsrCnt,
            failedCount = failed,
            latencyMs = elapsed,
            items = finalList,
            snapshot = updatedSnap,
        )
    }

    // =========================================================================
    // Phase 32: CloudStream One-Tap Repo Import, Startup Auto-Update Modal,
    // Selective Backup/Restore, Memory Rule Editor, SRT Export,
    // Keystore Generator, Gesture Memory & Smart Brain Diagnostics
    // =========================================================================

    fun resolveWorkspaceRepoJsonUrl(workspace: NativeWorkspaceItem): String {
        val rawBase = workspace.config.optString(
            "baseRawUrl",
            "https://raw.githubusercontent.com/your-username/${workspace.githubRepoName}/builds",
        ).trim().trimEnd('/')
        return if (rawBase.endsWith("/repo.json", ignoreCase = true)) rawBase else "$rawBase/repo.json"
    }

    fun buildCloudStreamInstallUri(repoJsonUrl: String): String {
        val clean = repoJsonUrl.trim()
        val stripped = clean
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("cloudstreamrepo://")
        return if (stripped.isBlank()) "" else "cloudstreamrepo://$stripped"
    }

    fun launchCloudStreamRepoInstall(context: Context, repoJsonUrl: String): Boolean {
        val deepLink = buildCloudStreamInstallUri(repoJsonUrl)
        if (deepLink.isBlank()) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(deepLink)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            appendLog("INFO", "CS_REPO", "已唤起 CloudStream 订阅导入：$deepLink")
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun getDismissedUpdateTag(context: Context): String {
        return context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .getString(KEY_DISMISSED_UPDATE_TAG, "") ?: ""
    }

    fun setDismissedUpdateTag(context: Context, tag: String) {
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISMISSED_UPDATE_TAG, tag.trim())
            .apply()
    }

    fun isAutoUpdateCheckEnabled(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_UPDATE_CHECK, true)
    }

    fun setAutoUpdateCheckEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_UPDATE_CHECK, enabled)
            .apply()
    }

    fun getLastUpdateCheckAtMs(context: Context): Long {
        return context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_UPDATE_CHECK_MS, 0L)
    }

    fun recordLastUpdateCheckAtMs(context: Context, tsMs: Long = System.currentTimeMillis()) {
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_UPDATE_CHECK_MS, tsMs)
            .apply()
    }

    /** Strips APK download checksum sections and Markdown chrome from GitHub release notes. */
    fun extractCleanReleaseNoteLines(body: String): List<String> {
        if (body.isBlank()) return emptyList()
        val out = ArrayList<String>(12)
        var inDownloadSection = false
        for (rawLine in body.split(Regex("\\r?\\n"))) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (Regex("^###\\s*APK\\s*下载").containsMatchIn(line)) {
                inDownloadSection = true
                continue
            }
            if (inDownloadSection) continue
            if (Regex("^##\\s").containsMatchIn(line) || Regex("^>\\s*版本\\s").containsMatchIn(line)) continue
            if (Regex("^###\\s*").containsMatchIn(line)) {
                out.add(line.replace(Regex("^###\\s*"), ""))
                if (out.size >= 12) break
                continue
            }
            val cleaned = line
                .replace(Regex("^\\d+\\.\\s*"), "• ")
                .replace(Regex("^[-*]\\s*"), "• ")
                .replace("**", "")
                .replace("`", "")
                .trim()
            if (cleaned.isNotEmpty()) out.add(cleaned)
            if (out.size >= 12) break
        }
        return out
    }

    fun exportSelectiveBackupJson(context: Context, sel: NativeBackupModuleSelection): String {
        val snap = loadSnapshot(context)
        val root = JSONObject().apply {
            put("schemaVersion", 2)
            put("app", "CloudStreamForge")
            put("format", "selective-backup")
            put("exportedAt", formatIsoUtc(System.currentTimeMillis()))
        }
        if (sel.workspaces) {
            val wsArr = JSONArray()
            for (ws in snap.workspaces) {
                val sitesArr = JSONArray()
                for (s in ws.sites) sitesArr.put(sanitizeJsonCookiesForExport(s.rawJson))
                wsArr.put(
                    JSONObject().apply {
                        put("id", ws.id)
                        put("label", ws.label)
                        put("category", ws.category)
                        put("githubRepoName", ws.githubRepoName)
                        put("config", ws.config)
                        put("sites", sitesArr)
                    }
                )
            }
            root.put("workspaces", wsArr)
            snap.activeWorkspace?.githubRepoName?.takeIf { it.isNotBlank() }?.let {
                root.put("activeWorkspaceGithubRepoName", it)
            }
        }
        if (sel.history) {
            val histArr = JSONArray()
            for (h in snap.watchHistory) histArr.put(h.rawJson)
            root.put("watchHistory", histArr)
            if (snap.tagColorMap.isNotEmpty()) {
                val tc = JSONObject()
                for ((k, v) in snap.tagColorMap) tc.put(k, v)
                root.put("watchHistoryTagColors", tc)
            }
            root.put("watchHistoryLayout", getWatchHistoryLayout(context))
        }
        if (sel.memory) {
            val memArr = JSONArray()
            for (m in snap.memoryRecords) memArr.put(sanitizeJsonCookiesForExport(m.rawJson))
            root.put("memoryRecords", memArr)
        }
        if (sel.favorites) {
            val favs = getFavorites(context)
            val favArr = JSONArray()
            for (f in favs) {
                favArr.put(
                    JSONObject().apply {
                        put("key", f.key)
                        put("title", f.title)
                        put("posterUrl", f.posterUrl)
                        put("siteName", f.siteName)
                        put("baseUrl", f.baseUrl)
                        put("vodId", f.vodId)
                        put("remarks", f.remarks)
                        put("typeName", f.typeName)
                        put("year", f.year)
                        put("streamUrl", f.streamUrl)
                        put("episodeLabel", f.episodeLabel)
                        put("isHls", f.isHls)
                        put("useProxy", f.useProxy)
                        put("playlistJson", f.playlistJson)
                        put("episodeCount", f.episodeCount)
                        put("addedAtMs", f.addedAtMs)
                    }
                )
            }
            root.put("nativeFavorites", favArr)
        }
        if (sel.proxy) {
            val p = snap.proxyConfig
            root.put(
                "proxyConfig",
                JSONObject().apply {
                    put("enabled", p.enabled)
                    put("host", p.host)
                    put("port", p.port)
                    put("username", p.username)
                }
            )
        }
        if (sel.playerPrefs) {
            val pp = getPlayerPrefs(context)
            root.put(
                "nativePlayerPrefs",
                JSONObject().apply {
                    put("subtitleEnabled", pp.subtitleEnabled)
                    put("subtitleMode", pp.subtitleMode)
                    put("subtitleFontSize", pp.subtitleFontSize)
                    put("karaokeEnabled", pp.karaokeEnabled)
                    put("localModel", pp.localModel)
                    put("asrLanguage", pp.asrLanguage)
                    put("vadMode", pp.vadMode)
                    put("syncOffsetMs", pp.syncOffsetMs)
                    put("playbackSpeed", pp.playbackSpeed.toDouble())
                    put("aspectMode", pp.aspectMode)
                    put("introSkipSec", pp.introSkipSec)
                    put("enginePref", pp.enginePref)
                    put("cloudProvider", pp.cloudProvider)
                    put("cloudEndpoint", pp.cloudEndpoint)
                    put("tinyAsrDecodeMode", pp.tinyAsrDecodeMode)
                    put("asrUseItn", pp.asrUseItn)
                    put("asrThreads", pp.asrThreads)
                    put("streamingChunkMs", pp.streamingChunkMs)
                    put("streamingOverlapMs", pp.streamingOverlapMs)
                    put("precision", pp.precision)
                    put("openAsrQuant", pp.openAsrQuant)
                    put("syncStrategy", pp.syncStrategy)
                }
            )
            root.put("searchPageSize", getSearchPageSize(context))
            root.put("floatingPipWidthDp", FloatingPipService.getSavedPreferredWidthDp(context))
            NativeExternalPlayerEngine.loadDefaultExternalPlayer(context)?.let { ext ->
                root.put(
                    "defaultExternalPlayer",
                    JSONObject().apply {
                        put("packageName", ext.packageName)
                        put("label", ext.label)
                        put("isChooser", ext.isChooser)
                    }
                )
            }
        }
        if (sel.workspaces || sel.memory) {
            val mpObj = NativeVodMetaEngine.exportProfilesJsonObject(context)
            if (mpObj.length() > 0) root.put("siteMetaProfiles", mpObj)
        }
        return root.toString(2)
    }

    fun importSelectiveBackupJson(
        context: Context,
        rawText: String,
        sel: NativeBackupModuleSelection,
    ): Result<String> {
        return try {
            val src = stripDangerousJsonKeys(JSONObject(rawText)) as JSONObject
            val filtered = JSONObject().apply {
                put("schemaVersion", src.optInt("schemaVersion", 2))
                put("app", src.optString("app", "CloudStreamForge"))
                if (sel.workspaces) {
                    if (src.has("workspaces")) put("workspaces", src.opt("workspaces"))
                    if (src.has("activeWorkspaceGithubRepoName")) {
                        put("activeWorkspaceGithubRepoName", src.opt("activeWorkspaceGithubRepoName"))
                    }
                }
                if (sel.history) {
                    if (src.has("watchHistory")) put("watchHistory", src.opt("watchHistory"))
                    else if (src.has("items")) put("watchHistory", src.opt("items"))
                    if (src.has("watchHistoryTagColors")) put("watchHistoryTagColors", src.opt("watchHistoryTagColors"))
                    if (src.has("watchHistoryLayout")) put("watchHistoryLayout", src.opt("watchHistoryLayout"))
                }
                if (sel.memory) {
                    if (src.has("memoryRecords")) put("memoryRecords", src.opt("memoryRecords"))
                    else if (src.has("records")) put("memoryRecords", src.opt("records"))
                }
                if ((sel.workspaces || sel.memory) && src.has("siteMetaProfiles")) {
                    put("siteMetaProfiles", src.opt("siteMetaProfiles"))
                }
                if (sel.favorites && src.has("nativeFavorites")) put("nativeFavorites", src.opt("nativeFavorites"))
                if (sel.playerPrefs) {
                    if (src.has("nativePlayerPrefs")) put("nativePlayerPrefs", src.opt("nativePlayerPrefs"))
                    if (src.has("searchPageSize")) put("searchPageSize", src.opt("searchPageSize"))
                    if (src.has("floatingPipWidthDp")) put("floatingPipWidthDp", src.opt("floatingPipWidthDp"))
                    if (src.has("defaultExternalPlayer")) put("defaultExternalPlayer", src.opt("defaultExternalPlayer"))
                }
            }
            var proxyRestored = false
            if (sel.proxy) {
                val pObj = src.optJSONObject("proxyConfig")
                if (pObj != null) {
                    val cur = loadSnapshot(context).proxyConfig
                    saveProxyConfig(
                        context = context,
                        config = NativeProxyConfig(
                            enabled = pObj.optBoolean("enabled", cur.enabled),
                            host = pObj.optString("host", cur.host),
                            port = pObj.optInt("port", cur.port).coerceIn(1, 65535),
                            username = pObj.optString("username", cur.username),
                            password = cur.password,
                        ),
                    )
                    proxyRestored = true
                }
            }
            val baseRes = importBackupJson(context, filtered.toString())
            if (baseRes.isSuccess) {
                val msg = baseRes.getOrNull().orEmpty()
                Result.success(if (proxyRestored) "$msg、代理配置" else msg)
            } else if (proxyRestored) {
                Result.success("已恢复代理配置")
            } else {
                baseRes
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun updateMemoryRecord(
        context: Context,
        host: String,
        siteName: String,
        category: String,
        cmsApiUrl: String,
        searchTemplate: String,
        notes: String,
        rulesJson: String,
        useProxy: Boolean,
        playableVerified: Boolean,
        searchVerified: Boolean,
    ): Result<NativeAppSnapshot> {
        val cleanHost = host.trim().lowercase(Locale.US)
        if (cleanHost.isEmpty()) return Result.failure(IllegalArgumentException("无效域名"))
        val parsedRulesObj: Any? = if (rulesJson.isBlank()) {
            null
        } else {
            val trimmed = rulesJson.trim()
            try {
                if (trimmed.startsWith("[")) JSONArray(trimmed)
                else JSONObject(trimmed)
            } catch (t: Throwable) {
                return Result.failure(IllegalArgumentException("规则 JSON 语法有误：${t.message?.take(60) ?: "解析失败"}"))
            }
        }
        return synchronized(ioLock) {
            val snap = loadSnapshot(context)
            var found = false
            val outArr = JSONArray()
            for (rec in snap.memoryRecords) {
                if (rec.host.equals(cleanHost, ignoreCase = true)) {
                    found = true
                    val copy = copyJsonObject(rec.rawJson)
                    val nextName = siteName.trim().ifBlank { rec.siteName }
                    copy.put("siteName", nextName)
                    copy.put("name", nextName)
                    copy.put("category", category.trim().ifBlank { rec.category })
                    copy.put("useProxy", useProxy)
                    copy.put("playableVerified", playableVerified)
                    copy.put("playbackVerified", playableVerified)
                    copy.put("searchVerified", searchVerified)
                    copy.put("cmsApiUrl", cmsApiUrl.trim())
                    copy.put("apiEndpoint", cmsApiUrl.trim())
                    copy.put("searchUrlTemplate", searchTemplate.trim())
                    copy.put("notes", notes.trim())
                    if (parsedRulesObj != null) {
                        copy.put("rules", parsedRulesObj)
                    } else if (rulesJson.isBlank()) {
                        copy.remove("rules")
                    }
                    val nowTs = formatIsoUtc(System.currentTimeMillis())
                    copy.put("updatedAt", nowTs)
                    copy.put("lastVerifiedAt", nowTs)
                    ensureMemoryDualKeys(copy, rec.host)
                    outArr.put(copy)
                } else {
                    outArr.put(rec.rawJson)
                }
            }
            if (!found) {
                return@synchronized Result.failure(IllegalArgumentException("未找到该站点记忆记录"))
            }
            writeText(File(dir(context), FILE_MEMORY), outArr.toString())
            cachedSnapshot = null
            val updated = loadSnapshot(context, forceReload = true)
            appendLog("INFO", "MEM", "已更新记忆规则：$cleanHost")
            Result.success(updated)
        }
    }

    fun generateSecurePassword(length: Int = 20): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#%-_"
        val rng = SecureRandom()
        val sb = StringBuilder(length)
        for (i in 0 until length.coerceIn(12, 48)) {
            sb.append(alphabet[rng.nextInt(alphabet.length)])
        }
        return sb.toString()
    }

    fun buildKeystoreCommandsAndSecrets(cfg: NativeKeystoreConfig): Pair<String, String> {
        val alias = cfg.alias.trim().ifBlank { "streamforge_release" }
        val storePass = cfg.storePassword.trim().ifBlank { generateSecurePassword(20) }
        val keyPass = cfg.keyPassword.trim().ifBlank { storePass }
        val dname = "CN=${cfg.cn.ifBlank { "CloudStreamForge" }}, OU=${cfg.ou.ifBlank { "Mobile" }}, O=${cfg.org.ifBlank { "StreamForge" }}, L=${cfg.city.ifBlank { "Shanghai" }}, ST=${cfg.state.ifBlank { "Shanghai" }}, C=${cfg.country.ifBlank { "CN" }}"
        val cmd = buildString {
            append("# 1. 生成正式发布版 Android Keystore（有效期 ${cfg.validityDays} 天）\n")
            append("keytool -genkeypair -v -keystore release.keystore \\\n")
            append("  -storetype PKCS12 -keyalg RSA -keysize 2048 -validity ${cfg.validityDays} \\\n")
            append("  -alias \"$alias\" \\\n")
            append("  -storepass \"$storePass\" -keypass \"$keyPass\" \\\n")
            append("  -dname \"$dname\"\n\n")
            append("# 2. 导出单行 Base64（粘贴到 GitHub Secrets -> ANDROID_KEYSTORE_BASE64）\n")
            append("base64 -w 0 release.keystore > release.keystore.b64\n")
            append("# macOS 请使用：base64 -i release.keystore | tr -d '\\n' > release.keystore.b64")
        }
        val secrets = buildString {
            append("GitHub Repository Secrets 配置清单：\n")
            append("ANDROID_KEY_ALIAS = $alias\n")
            append("ANDROID_KEYSTORE_PASSWORD = $storePass\n")
            append("ANDROID_KEY_PASSWORD = $keyPass\n")
            append("ANDROID_KEYSTORE_BASE64 = <粘贴 release.keystore.b64 全文>")
        }
        return cmd to secrets
    }

    fun getGestureMemory(context: Context): NativeGestureMemory {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .getString(KEY_GESTURE_MEMORY, "") ?: ""
        if (raw.isBlank()) return NativeGestureMemory()
        return try {
            val obj = JSONObject(raw)
            val hostMap = LinkedHashMap<String, Float>()
            val speedObj = obj.optJSONObject("preferredSpeedByHost")
            if (speedObj != null) {
                val keys = speedObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = speedObj.optDouble(k, 1.0).toFloat()
                    if (v in 0.5f..3.0f) hostMap[k] = v
                }
            }
            NativeGestureMemory(
                swipeSeekSensitivity = obj.optDouble("swipeSeekSensitivity", 1.0).toFloat().coerceIn(0.5f, 2.0f),
                volumeStep = obj.optDouble("volumeStep", 1.0).toFloat().coerceIn(0.5f, 2.0f),
                brightnessStep = obj.optDouble("brightnessStep", 1.0).toFloat().coerceIn(0.5f, 2.0f),
                doubleTapSeekSec = obj.optInt("doubleTapSeekSec", 10).coerceIn(5, 30),
                longPressSpeed = obj.optDouble("longPressSpeed", 2.0).toFloat().coerceIn(1.5f, 3.0f),
                autoHideControlsSec = obj.optInt("autoHideControlsSec", 4).coerceIn(2, 10),
                rememberPerSiteSpeed = obj.optBoolean("rememberPerSiteSpeed", true),
                preferredSpeedByHost = hostMap,
            )
        } catch (_: Throwable) {
            NativeGestureMemory()
        }
    }

    fun saveGestureMemory(context: Context, mem: NativeGestureMemory) {
        val obj = JSONObject().apply {
            put("swipeSeekSensitivity", mem.swipeSeekSensitivity.coerceIn(0.5f, 2.0f).toDouble())
            put("volumeStep", mem.volumeStep.coerceIn(0.5f, 2.0f).toDouble())
            put("brightnessStep", mem.brightnessStep.coerceIn(0.5f, 2.0f).toDouble())
            put("doubleTapSeekSec", mem.doubleTapSeekSec.coerceIn(5, 30))
            put("longPressSpeed", mem.longPressSpeed.coerceIn(1.5f, 3.0f).toDouble())
            put("autoHideControlsSec", mem.autoHideControlsSec.coerceIn(2, 10))
            put("rememberPerSiteSpeed", mem.rememberPerSiteSpeed)
            val sm = JSONObject()
            mem.preferredSpeedByHost.entries.take(40).forEach { (k, v) ->
                sm.put(k, v.toDouble())
            }
            put("preferredSpeedByHost", sm)
        }
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GESTURE_MEMORY, obj.toString())
            .apply()
    }

    fun recordGestureHostSpeed(context: Context, host: String, speed: Float) {
        val cleanHost = host.trim().lowercase(Locale.US)
        if (cleanHost.isEmpty()) return
        val cur = getGestureMemory(context)
        if (!cur.rememberPerSiteSpeed) return
        val nextMap = LinkedHashMap(cur.preferredSpeedByHost)
        nextMap[cleanHost] = speed.coerceIn(0.5f, 2.5f)
        saveGestureMemory(context, cur.copy(preferredSpeedByHost = nextMap))
    }

    fun saveSubtitleTranscriptToFile(context: Context, baseTitle: String, content: String, ext: String = "srt"): File {
        val exportDir = File(context.applicationContext.cacheDir, "subtitle_exports")
        if (!exportDir.exists()) exportDir.mkdirs()
        val safeName = baseTitle.replace(Regex("[^A-Za-z0-9\\u4e00-\\u9fa5_-]+"), "_").take(36).ifBlank { "subtitles" }
        val safeExt = if (ext.equals("vtt", ignoreCase = true)) "vtt" else "srt"
        val out = File(exportDir, "${safeName}_${System.currentTimeMillis()}.$safeExt")
        out.writeText(content, Charsets.UTF_8)
        return out
    }

    fun saveSrtTranscriptToFile(context: Context, baseTitle: String, srtContent: String): File =
        saveSubtitleTranscriptToFile(context, baseTitle, srtContent, "srt")

    fun analyzeSmartBrain(context: Context): NativeSmartBrainReport {
        val snap = loadSnapshot(context)
        val allSites = snap.workspaces.flatMap { it.sites }
        val enabledSites = allSites.count { it.enabled }
        val verifiedSites = allSites.count { it.playableVerified }
        val cmsCached = allSites.count { it.cmsApiUrl.isNotBlank() }
        val memVerified = snap.memoryRecords.count { it.playableVerified || it.searchVerified }
        val completedHist = snap.watchHistory.count { it.completed }
        val recs = ArrayList<NativeSmartBrainRecommendation>()

        var score = 50
        if (allSites.isEmpty()) {
            recs.add(NativeSmartBrainRecommendation("no_sites", "尚未导入视频源站点", "可使用「自动提取」或「导入」快速批量入库，系统会自动探测 CMS/SSR/HTML 引擎。", "warn"))
        } else {
            val verifiedRatio = verifiedSites.toFloat() / allSites.size.toFloat()
            val cmsRatio = cmsCached.toFloat() / allSites.size.toFloat()
            score += (verifiedRatio * 30f).toInt() + (cmsRatio * 15f).toInt()
            if (verifiedSites == 0) {
                recs.add(NativeSmartBrainRecommendation("run_verify", "尚未运行真流播校验队列", "建议在提取工坊点击「真播验证」，自动实测 HLS 首分片与容器魔数并写回「实测可播」。", "warn"))
            } else {
                recs.add(NativeSmartBrainRecommendation("verified_ok", "已有 $verifiedSites/${allSites.size} 站实测可播", "CMS 缓存命中 $cmsCached 站，搜片可零探测毫秒级响应。", "good"))
            }
            val disabledCnt = allSites.size - enabledSites
            if (disabledCnt >= 5) {
                recs.add(NativeSmartBrainRecommendation("many_disabled", "发现 $disabledCnt 个已禁用站点", "可一键自动清理长期停用站点，减少聚合搜索和仓库构建耗时。", "tip"))
            }
        }
        if (snap.memoryRecords.isNotEmpty()) {
            score += 5
            recs.add(NativeSmartBrainRecommendation("mem_ready", "记忆库已沉淀 ${snap.memoryRecords.size} 条站点指纹", "其中 $memVerified 条带可播/可搜验证标记，支持在记忆库内直接编辑自定义规则。", "good"))
        }
        if (!snap.proxyConfig.enabled) {
            recs.add(NativeSmartBrainRecommendation("proxy_tip", "SOCKS5 全局代理当前关闭", "如需访问海外资源站或加速 GitHub Release 检查，可开启代理并按站单独勾选。", "tip"))
        }
        return NativeSmartBrainReport(
            healthScore = score.coerceIn(0, 100),
            totalSites = allSites.size,
            enabledSites = enabledSites,
            verifiedPlayableSites = verifiedSites,
            cmsCachedSites = cmsCached,
            memoryCount = snap.memoryRecords.size,
            memoryVerifiedCount = memVerified,
            historyCount = snap.watchHistory.size,
            completedHistoryCount = completedHist,
            proxyEnabled = snap.proxyConfig.enabled,
            recommendations = recs,
        )
    }

    fun applySmartBrainAutoOptimize(context: Context, workspaceId: String): Pair<String, NativeAppSnapshot> {
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val memByHost = HashMap<String, NativeMemoryItem>(snap.memoryRecords.size)
            for (m in snap.memoryRecords) memByHost[m.host.lowercase(Locale.US)] = m
            var enrichedCount = 0
            var dedupedCount = 0
            val nextWorkspaces = snap.workspaces.mapIndexed { wsIdx, ws ->
                if (workspaceId.isNotBlank() && ws.id != workspaceId) return@mapIndexed ws
                val seenHosts = HashSet<String>()
                val kept = ArrayList<NativeSiteItem>(ws.sites.size)
                for (site in ws.sites) {
                    val h = site.host.lowercase(Locale.US)
                    if (h.isNotEmpty() && !seenHosts.add(h)) {
                        dedupedCount++
                        continue
                    }
                    val mem = memByHost[h]
                    if (mem != null && (!site.playableVerified && mem.playableVerified || site.cmsApiUrl.isBlank() && mem.rawJson.optString("cmsApiUrl", "").isNotBlank())) {
                        val copy = copyJsonObject(site.rawJson)
                        if (mem.playableVerified) copy.put("playableVerified", true)
                        val memCms = mem.rawJson.optString("cmsApiUrl", "").trim()
                        if (site.cmsApiUrl.isBlank() && memCms.isNotBlank()) copy.put("cmsApiUrl", memCms)
                        enrichedCount++
                        kept.add(parseSingleSiteItem(copy, wsIdx, kept.size))
                    } else {
                        kept.add(site)
                    }
                }
                ws.copy(sites = kept)
            }
            if (enrichedCount > 0 || dedupedCount > 0) {
                persistWorkspacesFromSnapshot(context, nextWorkspaces)
                val updated = patchWorkspacesSnapshot(context, nextWorkspaces)
                val msg = "智能优化完成：记忆补全 $enrichedCount 站，自动去重 $dedupedCount 站"
                appendLog("INFO", "BRAIN", msg)
                return msg to updated
            }
            return "当前源库已处于最优状态，无需调整" to snap
        }
    }

    fun getWatchHistoryLayout(context: Context): String {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .getString(KEY_HISTORY_LAYOUT, "large") ?: "large"
        return if (raw == "grid") "grid" else "large"
    }

    fun setWatchHistoryLayout(context: Context, layout: String) {
        val safe = if (layout == "grid") "grid" else "large"
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HISTORY_LAYOUT, safe)
            .apply()
    }

    fun getCloudSyncPrivatePref(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .getBoolean(KEY_GH_SYNC_PRIVATE, true)
    }

    fun setCloudSyncPrivatePref(context: Context, isPrivate: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_GH_SYNC_PRIVATE, isPrivate)
            .apply()
    }

    fun updateCloudSyncSuccessMeta(context: Context, repoSlug: String, branch: String, nowMs: Long = System.currentTimeMillis()) {
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GH_SYNC_REPO, repoSlug.trim())
            .putString(KEY_GH_SYNC_BRANCH, branch.trim().ifBlank { "main" })
            .putLong(KEY_GH_LAST_CLOUD_SYNC, nowMs)
            .apply()
    }

    fun upsertAutoPipelineSiteAndMemory(
        context: Context,
        workspaceId: String,
        siteJson: JSONObject?,
        memoryJson: JSONObject?,
        autoSaveToWorkspace: Boolean,
    ): NativeAppSnapshot {
        synchronized(ioLock) {
            var snap = loadSnapshot(context)
            val nowIso = formatIsoUtc(System.currentTimeMillis())
            if (memoryJson != null) {
                val hKey = readMemoryHostFromJson(memoryJson)
                if (hKey.isNotEmpty()) {
                    val map = LinkedHashMap<String, JSONObject>(snap.memoryRecords.size + 1)
                    for (m in snap.memoryRecords) {
                        map[m.host.lowercase(Locale.US)] = ensureMemoryDualKeys(copyJsonObject(m.rawJson), m.host)
                    }
                    val prev = map[hKey]
                    val merged = if (prev != null) copyJsonObject(prev) else JSONObject()
                    val itKeys = memoryJson.keys()
                    while (itKeys.hasNext()) {
                        val k = itKeys.next()
                        val v = memoryJson.opt(k)
                        if (v != null && v != JSONObject.NULL) {
                            merged.put(k, v)
                        }
                    }
                    if (!merged.has("updatedAt")) merged.put("updatedAt", nowIso)
                    ensureMemoryDualKeys(merged, hKey)
                    map[hKey] = merged
                    val outMem = JSONArray()
                    map.values.forEach { outMem.put(it) }
                    writeText(File(dir(context), FILE_MEMORY), outMem.toString())
                }
            }
            if (autoSaveToWorkspace && workspaceId.isNotBlank() && siteJson != null) {
                val wsIdx = snap.workspaces.indexOfFirst { it.id == workspaceId }
                if (wsIdx >= 0) {
                    val ws = snap.workspaces[wsIdx]
                    val newUrl = readSiteUrlFromJson(siteJson)
                    val newHost = extractHost(newUrl).lowercase(Locale.US)
                    val existingIdx = ws.sites.indexOfFirst { s ->
                        (newUrl.isNotEmpty() && s.baseUrl.equals(newUrl, ignoreCase = true)) ||
                            (newHost.isNotEmpty() && s.host.equals(newHost, ignoreCase = true))
                    }
                    val nextSites = if (existingIdx >= 0) {
                        val old = ws.sites[existingIdx]
                        val mergedJson = copyJsonObject(old.rawJson)
                        val sKeys = siteJson.keys()
                        while (sKeys.hasNext()) {
                            val k = sKeys.next()
                            if (k == "id") continue
                            val v = siteJson.opt(k)
                            if (v != null && v != JSONObject.NULL) {
                                mergedJson.put(k, v)
                            }
                        }
                        ensureSiteUrlTriplet(mergedJson, newUrl.ifBlank { old.baseUrl })
                        val updatedItem = parseSingleSiteItem(mergedJson, wsIdx, existingIdx)
                        ws.sites.mapIndexed { idx, it -> if (idx == existingIdx) updatedItem else it }
                    } else if (ws.sites.size < MAX_SITES_PER_WORKSPACE) {
                        val copy = copyJsonObject(siteJson)
                        ensureSiteUrlTriplet(copy, newUrl)
                        val addedItem = parseSingleSiteItem(copy, wsIdx, 0)
                        listOf(addedItem) + ws.sites
                    } else {
                        ws.sites
                    }
                    val nextWorkspaces = snap.workspaces.mapIndexed { idx, item ->
                        if (idx == wsIdx) item.copy(sites = nextSites) else item
                    }
                    persistWorkspacesFromSnapshot(context, nextWorkspaces)
                }
            }
            cachedSnapshot = null
            snap = loadSnapshot(context, forceReload = true)
            return snap
        }
    }

    data class NativeUnifiedRestoreOutcome(
        val ok: Boolean,
        val message: String,
        val repoCount: Int = 0,
        val siteCount: Int = 0,
        val memoryCount: Int = 0,
        val historyCount: Int = 0,
        val favoritesCount: Int = 0,
        val snapshot: NativeAppSnapshot? = null,
    )

    fun applyUnifiedRestoreBundle(
        context: Context,
        mode: String, // "merge" | "replace"
        workspacesArray: JSONArray? = null,
        selectedRepoKeys: Set<String>? = null,
        activeWorkspaceGithubRepoName: String? = null,
        memoryArray: JSONArray? = null,
        historyArray: JSONArray? = null,
        tagColorObj: JSONObject? = null,
        favoritesArray: JSONArray? = null,
        proxyObj: JSONObject? = null,
        playerPrefsObj: JSONObject? = null,
    ): NativeUnifiedRestoreOutcome {
        val isReplace = mode == "replace"
        synchronized(ioLock) {
            return try {
                val snap = loadSnapshot(context)
                val storeDir = dir(context)
                var restoredRepos = 0
                var restoredSites = 0
                var restoredMemories = 0
                var restoredHistory = 0
                var restoredFavorites = 0
                var restoredProxy = false
                var restoredPrefs = false

                // 1) Workspaces (merge by githubRepoName/label or replace)
                if (workspacesArray != null) {
                    val incomingEntries = ArrayList<JSONObject>()
                    for (i in 0 until workspacesArray.length()) {
                        val obj = workspacesArray.optJSONObject(i) ?: continue
                        val ghName = obj.optString("githubRepoName", "").trim()
                        val wsId = obj.optString("id", "").trim()
                        val label = obj.optString("label", "").trim()
                        val keyMatch = selectedRepoKeys == null ||
                            (ghName.isNotEmpty() && selectedRepoKeys.contains(ghName)) ||
                            (wsId.isNotEmpty() && selectedRepoKeys.contains(wsId)) ||
                            (label.isNotEmpty() && selectedRepoKeys.contains(label))
                        if (!keyMatch) continue
                        val sitesArr = obj.optJSONArray("sites") ?: JSONArray()
                        val cleanObj = JSONObject().apply {
                            put("id", wsId.ifBlank { "ws-" + UUID.randomUUID().toString().take(8) })
                            put("label", label.ifBlank { "导入仓库 ${incomingEntries.size + 1}" })
                            put("category", obj.optString("category", "综合影视").ifBlank { "综合影视" })
                            put("githubRepoName", ghName.ifBlank { "cloudstream-custom-repo-${incomingEntries.size + 1}" })
                            put("config", obj.optJSONObject("config") ?: JSONObject())
                            put("sites", sitesArr)
                        }
                        incomingEntries.add(cleanObj)
                    }

                    if (incomingEntries.isNotEmpty() || isReplace) {
                        val outArr = JSONArray()
                        var nextActiveId = snap.activeWorkspaceId
                        if (isReplace) {
                            for (wsObj in incomingEntries) {
                                val sitesArr = wsObj.optJSONArray("sites") ?: JSONArray()
                                restoredRepos++
                                restoredSites += sitesArr.length()
                                outArr.put(wsObj)
                                val gh = wsObj.optString("githubRepoName", "")
                                if (!activeWorkspaceGithubRepoName.isNullOrBlank() && gh.equals(activeWorkspaceGithubRepoName, ignoreCase = true)) {
                                    nextActiveId = wsObj.optString("id", "")
                                }
                            }
                            if (outArr.length() > 0 && nextActiveId.isBlank()) {
                                nextActiveId = outArr.optJSONObject(0)?.optString("id", "") ?: ""
                            }
                        } else {
                            // Merge: start with existing workspaces cleanly
                            val mergedList = ArrayList<JSONObject>(snap.workspaces.size + incomingEntries.size)
                            for (existing in snap.workspaces) {
                                mergedList.add(
                                    copyJsonObject(existing.rawJson).apply {
                                        val sArr = JSONArray()
                                        existing.sites.forEach { sArr.put(it.rawJson) }
                                        put("sites", sArr)
                                    }
                                )
                            }
                            for (inc in incomingEntries) {
                                val incGh = inc.optString("githubRepoName", "").trim()
                                val incLabel = inc.optString("label", "").trim()
                                val incSites = inc.optJSONArray("sites") ?: JSONArray()
                                val matchIdx = mergedList.indexOfFirst { cur ->
                                    val cGh = cur.optString("githubRepoName", "").trim()
                                    val cLbl = cur.optString("label", "").trim()
                                    (incGh.isNotEmpty() && cGh.equals(incGh, ignoreCase = true)) ||
                                        (incLabel.isNotEmpty() && cLbl.equals(incLabel, ignoreCase = true))
                                }
                                if (matchIdx >= 0) {
                                    val targetObj = mergedList[matchIdx]
                                    val curSites = targetObj.optJSONArray("sites") ?: JSONArray()
                                    val seenUrls = HashSet<String>(curSites.length())
                                    val combinedSites = JSONArray()
                                    for (j in 0 until curSites.length()) {
                                        val s = curSites.optJSONObject(j) ?: continue
                                        val u = normalizeHttpUrlInput(s.optString("baseUrl", s.optString("url", ""))).lowercase(Locale.US)
                                        if (u.isNotEmpty()) seenUrls.add(u)
                                        combinedSites.put(s)
                                    }
                                    var addedHere = 0
                                    for (j in 0 until incSites.length()) {
                                        if (combinedSites.length() >= MAX_SITES_PER_WORKSPACE) break
                                        val s = incSites.optJSONObject(j) ?: continue
                                        val u = normalizeHttpUrlInput(s.optString("baseUrl", s.optString("url", ""))).lowercase(Locale.US)
                                        if (u.isNotEmpty() && !seenUrls.add(u)) continue
                                        combinedSites.put(s)
                                        addedHere++
                                    }
                                    targetObj.put("sites", combinedSites)
                                    restoredRepos++
                                    restoredSites += addedHere
                                } else {
                                    mergedList.add(inc)
                                    restoredRepos++
                                    restoredSites += incSites.length()
                                }
                            }
                            mergedList.forEach { outArr.put(it) }
                        }
                        if (outArr.length() > 0) {
                            writeText(File(storeDir, FILE_WORKSPACES), outArr.toString())
                            if (nextActiveId.isNotBlank()) {
                                context.applicationContext
                                    .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                                    .edit()
                                    .putString(KEY_ACTIVE_WS, nextActiveId)
                                    .apply()
                            }
                        }
                    }
                }

                // 2) Memory records (merge by lowercase host / domain or replace)
                if (memoryArray != null) {
                    val outMem = JSONArray()
                    if (isReplace) {
                        for (i in 0 until memoryArray.length()) {
                            val obj = memoryArray.optJSONObject(i) ?: continue
                            val host = readMemoryHostFromJson(obj)
                            if (host.isEmpty()) continue
                            val copy = ensureMemoryDualKeys(copyJsonObject(obj), host)
                            outMem.put(copy)
                            restoredMemories++
                        }
                    } else {
                        val map = LinkedHashMap<String, JSONObject>(snap.memoryRecords.size + memoryArray.length())
                        for (m in snap.memoryRecords) {
                            map[m.host.lowercase(Locale.US)] = ensureMemoryDualKeys(copyJsonObject(m.rawJson), m.host)
                        }
                        for (i in 0 until memoryArray.length()) {
                            val obj = memoryArray.optJSONObject(i) ?: continue
                            val host = readMemoryHostFromJson(obj)
                            if (host.isEmpty()) continue
                            val existing = map[host]
                            if (existing == null) {
                                map[host] = ensureMemoryDualKeys(copyJsonObject(obj), host)
                                restoredMemories++
                            } else {
                                val merged = copyJsonObject(existing)
                                val incPlay = obj.optBoolean("playableVerified", obj.optBoolean("playbackVerified", false))
                                val incSearch = obj.optBoolean("searchVerified", false)
                                if (incPlay) {
                                    merged.put("playableVerified", true)
                                    merged.put("playbackVerified", true)
                                }
                                if (incSearch) merged.put("searchVerified", true)
                                val incCms = obj.optString("cmsApiUrl", "").ifBlank { obj.optString("apiEndpoint", "") }
                                if (merged.optString("cmsApiUrl", "").isBlank() && incCms.isNotBlank()) {
                                    merged.put("cmsApiUrl", incCms)
                                    merged.put("apiEndpoint", incCms)
                                }
                                if (merged.optString("searchUrlTemplate", "").isBlank() && obj.optString("searchUrlTemplate", "").isNotBlank()) {
                                    merged.put("searchUrlTemplate", obj.optString("searchUrlTemplate", ""))
                                }
                                map[host] = ensureMemoryDualKeys(merged, host)
                                restoredMemories++
                            }
                        }
                        map.values.forEach { outMem.put(it) }
                    }
                    writeText(File(storeDir, FILE_MEMORY), outMem.toString())
                }

                // 3) Watch History (merge by key, preserving newer/longer progress + tag union)
                if (historyArray != null) {
                    val outHist = JSONArray()
                    if (isReplace) {
                        val cap = minOf(historyArray.length(), MAX_HISTORY_ITEMS)
                        for (i in 0 until cap) {
                            val obj = historyArray.optJSONObject(i) ?: continue
                            outHist.put(obj)
                            restoredHistory++
                        }
                    } else {
                        val map = LinkedHashMap<String, JSONObject>(snap.watchHistory.size + historyArray.length())
                        for (h in snap.watchHistory) {
                            map[h.key] = copyJsonObject(h.rawJson)
                        }
                        for (i in 0 until historyArray.length()) {
                            val obj = historyArray.optJSONObject(i) ?: continue
                            val k = obj.optString("key", "").ifBlank { obj.optString("id", "") }.trim()
                            if (k.isEmpty()) continue
                            val prev = map[k]
                            if (prev == null) {
                                map[k] = copyJsonObject(obj).put("key", k)
                                restoredHistory++
                            } else {
                                val prevTs = prev.optLong("updatedAtMs", 0L)
                                val incTs = obj.optLong("updatedAtMs", 0L)
                                val base = if (incTs >= prevTs) copyJsonObject(obj) else copyJsonObject(prev)
                                val tagSet = LinkedHashSet<String>()
                                prev.optJSONArray("tags")?.let { arr -> for (j in 0 until arr.length()) arr.optString(j, "").trim().takeIf { it.isNotEmpty() }?.let { tagSet.add(it) } }
                                obj.optJSONArray("tags")?.let { arr -> for (j in 0 until arr.length()) arr.optString(j, "").trim().takeIf { it.isNotEmpty() }?.let { tagSet.add(it) } }
                                if (tagSet.isNotEmpty()) {
                                    val tArr = JSONArray()
                                    tagSet.take(MAX_TAGS_PER_ITEM).forEach { tArr.put(it) }
                                    base.put("tags", tArr)
                                }
                                base.put("key", k)
                                map[k] = base
                                restoredHistory++
                            }
                        }
                        map.values
                            .sortedByDescending { it.optLong("updatedAtMs", 0L) }
                            .take(MAX_HISTORY_ITEMS)
                            .forEach { outHist.put(it) }
                    }
                    writeText(File(storeDir, FILE_HISTORY), outHist.toString())
                }

                // 4) Tag Color Map
                if (tagColorObj != null) {
                    val mergedColors = if (isReplace) JSONObject() else {
                        val existing = JSONObject()
                        snap.tagColorMap.forEach { (k, v) -> existing.put(k, v) }
                        existing
                    }
                    val keys = tagColorObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val idx = tagColorObj.optInt(k, -1)
                        if (idx in TAG_PALETTE.indices) {
                            mergedColors.put(k.trim().lowercase(Locale.US), idx)
                        }
                    }
                    writeText(File(storeDir, FILE_TAG_COLORS), mergedColors.toString())
                }

                // 5) Favorites
                if (favoritesArray != null) {
                    val incoming = ArrayList<NativeFavoriteItem>(minOf(favoritesArray.length(), MAX_FAVORITES))
                    val seen = HashSet<String>()
                    for (i in 0 until favoritesArray.length()) {
                        if (incoming.size >= MAX_FAVORITES) break
                        val obj = favoritesArray.optJSONObject(i) ?: continue
                        val parsed = parseFavoriteItem(obj) ?: continue
                        if (seen.add(parsed.key)) incoming.add(parsed)
                    }
                    if (isReplace) {
                        persistFavoritesLocked(context, incoming)
                        restoredFavorites = incoming.size
                    } else if (incoming.isNotEmpty()) {
                        val existing = getFavorites(context)
                        val merged = ArrayList<NativeFavoriteItem>(minOf(incoming.size + existing.size, MAX_FAVORITES))
                        merged.addAll(incoming)
                        for (old in existing) {
                            if (merged.size >= MAX_FAVORITES) break
                            if (seen.add(old.key)) merged.add(old)
                        }
                        persistFavoritesLocked(context, merged)
                        restoredFavorites = incoming.size
                    }
                }

                // 6) Proxy Config
                if (proxyObj != null) {
                    val cur = snap.proxyConfig
                    saveProxyConfig(
                        context = context,
                        config = NativeProxyConfig(
                            enabled = proxyObj.optBoolean("enabled", cur.enabled),
                            host = proxyObj.optString("host", cur.host),
                            port = proxyObj.optInt("port", cur.port).coerceIn(1, 65535),
                            username = proxyObj.optString("username", cur.username),
                            password = cur.password,
                        ),
                    )
                    restoredProxy = true
                }

                // 7) Player Prefs
                if (playerPrefsObj != null) {
                    val cur = getPlayerPrefs(context)
                    savePlayerPrefs(
                        context = context,
                        playerPrefs = NativePlayerPrefs(
                            subtitleEnabled = playerPrefsObj.optBoolean("subtitleEnabled", cur.subtitleEnabled),
                            subtitleMode = playerPrefsObj.optString("subtitleMode", cur.subtitleMode),
                            subtitleFontSize = playerPrefsObj.optString("subtitleFontSize", cur.subtitleFontSize),
                            karaokeEnabled = playerPrefsObj.optBoolean("karaokeEnabled", cur.karaokeEnabled),
                            localModel = playerPrefsObj.optString("localModel", cur.localModel),
                            asrLanguage = playerPrefsObj.optString("asrLanguage", cur.asrLanguage),
                            vadMode = playerPrefsObj.optString("vadMode", cur.vadMode),
                            syncOffsetMs = playerPrefsObj.optInt("syncOffsetMs", cur.syncOffsetMs),
                            playbackSpeed = playerPrefsObj.optDouble("playbackSpeed", cur.playbackSpeed.toDouble()).toFloat(),
                            aspectMode = playerPrefsObj.optString("aspectMode", cur.aspectMode),
                            introSkipSec = playerPrefsObj.optInt("introSkipSec", cur.introSkipSec),
                        ),
                    )
                    restoredPrefs = true
                }

                cachedSnapshot = null
                val updatedSnap = loadSnapshot(context, forceReload = true)
                val parts = mutableListOf<String>()
                if (restoredRepos > 0) parts.add("$restoredRepos 个仓库（${if (isReplace) "共" else "新增"}$restoredSites 站）")
                if (restoredMemories > 0) parts.add("$restoredMemories 条记忆")
                if (restoredHistory > 0) parts.add("$restoredHistory 条历史")
                if (restoredFavorites > 0) parts.add("$restoredFavorites 部收藏")
                if (restoredProxy) parts.add("代理设置")
                if (restoredPrefs) parts.add("播放偏好")
                val modePrefix = if (isReplace) "已覆盖恢复" else "已合并恢复"
                val finalMsg = if (parts.isEmpty()) "所选模块暂无可恢复的新增条目" else "$modePrefix：${parts.joinToString("、")}"
                appendLog("INFO", "RESTORE", finalMsg)
                NativeUnifiedRestoreOutcome(
                    ok = true,
                    message = finalMsg,
                    repoCount = restoredRepos,
                    siteCount = restoredSites,
                    memoryCount = restoredMemories,
                    historyCount = restoredHistory,
                    favoritesCount = restoredFavorites,
                    snapshot = updatedSnap,
                )
            } catch (t: Throwable) {
                NativeUnifiedRestoreOutcome(
                    ok = false,
                    message = "恢复失败：${t.message ?: t.javaClass.simpleName}",
                )
            }
        }
    }

    /**
     * Syncs all workspace sites with verified playable status into site memory
     * if their host is not yet present in memory records.
     */
    fun syncVerifiedWorkspaceSitesToMemory(context: Context): Pair<Int, NativeAppSnapshot> {
        synchronized(ioLock) {
            val snap = loadSnapshot(context)
            val existingHosts = HashSet<String>(snap.memoryRecords.size)
            val mergedArr = JSONArray()
            for (rec in snap.memoryRecords) {
                val h = rec.host.trim().lowercase(Locale.US)
                if (h.isNotEmpty()) existingHosts.add(h)
                mergedArr.put(rec.rawJson)
            }

            val nowIso = formatIsoUtc(System.currentTimeMillis())
            var addedCount = 0
            val seenNewHosts = HashSet<String>()
            for (ws in snap.workspaces) {
                for (site in ws.sites) {
                    if (!site.playableVerified || site.playbackTrailerOnly) continue
                    val host = site.host.trim().lowercase(Locale.US)
                    if (host.isEmpty() || existingHosts.contains(host) || !seenNewHosts.add(host)) continue
                    val rules = site.rawJson.optJSONObject("rules")
                    val cmsType = rules?.optString("cmsType", "").orEmpty().ifBlank {
                        if (site.cmsApiUrl.isNotEmpty()) "MacCMS JSON API" else ws.category.ifBlank { "已验证站点" }
                    }
                    val memObj = JSONObject().apply {
                        put("id", "mem-$host")
                        put("host", host)
                        put("domain", host)
                        put("rootDomain", host)
                        put("mainUrl", site.baseUrl)
                        put("siteName", site.name)
                        put("name", site.name)
                        put("category", ws.category.ifBlank { "综合影视" })
                        put("cmsType", cmsType)
                        put("cmsApiUrl", site.cmsApiUrl)
                        put("apiEndpoint", site.cmsApiUrl)
                        put("searchUrlTemplate", rules?.optString("searchUrlTemplate", "").orEmpty())
                        put("listSelector", rules?.optString("listSelector", "").orEmpty())
                        put("detailSelector", rules?.optString("detailSelector", "").orEmpty())
                        put("playableVerified", true)
                        put("playbackVerified", true)
                        put("searchVerified", site.searchVerified)
                        put("useProxy", site.useProxy)
                        put("requiresWebView", site.rawJson.optBoolean("requiresWebView", false))
                        put("solutionSummary", buildString {
                            append(cmsType)
                            if (site.cmsApiUrl.isNotEmpty()) append(" · CMS直连")
                            if (site.searchVerified) append(" · 目录已过")
                            append(" · 已验证可播")
                        })
                        put("updatedAt", nowIso)
                        put("lastVerifiedAt", nowIso)
                        if (rules != null) put("rules", copyJsonObject(rules))
                    }
                    mergedArr.put(memObj)
                    addedCount++
                }
            }

            if (addedCount > 0) {
                writeText(File(dir(context), FILE_MEMORY), mergedArr.toString())
                cachedSnapshot = null
                appendLog("INFO", "MEMORY", "已同步 $addedCount 个仓库已验站点到历史记忆库")
            }
            val updated = loadSnapshot(context, forceReload = true)
            return addedCount to updated
        }
    }

    private val posterOgRegex = Regex(
        """<meta[^>]+(?:property|name)=["'](?:og:image|twitter:image|og:image:url)["'][^>]+content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val posterOgRevRegex = Regex(
        """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["'](?:og:image|twitter:image|og:image:url)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val posterImgAttrRegex = Regex(
        """<img[^>]+(?:data-original|data-src|data-lazy-src|src)=["']([^"']+\.(?:jpg|jpeg|png|webp)(?:\?[^"']*)?)["']""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Fetches detail/page HTML when a WatchHistory item is missing posterUrl,
     * extracts og:image or cover img URL, persists it back into history JSON,
     * and returns (updatedSnapshot, resolvedPosterUrl) on success.
     */
    fun recoverAndPersistHistoryPoster(
        context: Context,
        itemKey: String,
    ): Pair<NativeAppSnapshot, String>? {
        val snap = loadSnapshot(context)
        val item = snap.watchHistory.firstOrNull { it.key == itemKey } ?: return null
        if (item.posterUrl.isNotBlank()) return null
        val targetPage = item.detailUrl.ifBlank { item.pageUrl }.trim()
        if (!targetPage.startsWith("http://", true) && !targetPage.startsWith("https://", true)) {
            return null
        }

        var conn: HttpURLConnection? = null
        val resolvedUrl = try {
            conn = ProxyRouter.openConnection(URL(targetPage), item.useProxy)
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 5000
            conn.readTimeout = 6000
            conn.setRequestProperty(
                "User-Agent",
                item.userAgent.ifBlank {
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"
                },
            )
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*")
            if (conn.responseCode !in 200..299) return null
            val html = readBoundedUtf8(conn.inputStream ?: return null, 320_000)
            if (html.length < 80) return null
            val finalBase = conn.url?.toString() ?: targetPage
            val rawCandidate = posterOgRegex.find(html)?.groupValues?.getOrNull(1)?.trim()
                ?: posterOgRevRegex.find(html)?.groupValues?.getOrNull(1)?.trim()
                ?: posterImgAttrRegex.findAll(html)
                    .map { it.groupValues[1].trim() }
                    .firstOrNull { cand ->
                        val low = cand.lowercase(Locale.US)
                        !low.contains("logo") && !low.contains("avatar") && !low.contains("icon") && !low.contains("placeholder")
                    }
                ?: ""
            if (rawCandidate.isBlank()) "" else resolveRelativeHttpUrl(finalBase, rawCandidate)
        } catch (_: Throwable) {
            ""
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }

        if (resolvedUrl.isBlank()) return null
        val updated = mutateWatchHistoryItem(context, itemKey) { copy ->
            if (copy.optString("posterUrl", "").isBlank()) {
                copy.put("posterUrl", resolvedUrl)
            }
            copy
        }
        return updated to resolvedUrl
    }
}


