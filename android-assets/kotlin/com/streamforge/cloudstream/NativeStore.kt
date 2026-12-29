package com.streamforge.cloudstream

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Pure-native, zero-WebView JSON persistence store aligned 1:1 with the Web app's
 * localStorage keys and full-backup v2 schema so records migrate losslessly.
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
    val rawJson: JSONObject,
)

data class NativeWorkspaceItem(
    val id: String,
    val label: String,
    val category: String,
    val githubRepoName: String,
    val config: JSONObject,
    val sites: List<NativeSiteItem>,
    val rawJson: JSONObject,
)

data class NativeWatchHistoryItem(
    val key: String,
    val title: String,
    val siteName: String,
    val pageUrl: String,
    val streamUrl: String,
    val isHls: Boolean,
    val currentTimeSeconds: Double,
    val durationSeconds: Double,
    val videoWidth: Int,
    val videoHeight: Int,
    val updatedAtMs: Long,
    val tags: List<String>,
    val useProxy: Boolean,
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
    val rawJson: JSONObject,
)

data class NativeProxyConfig(
    val enabled: Boolean = false,
    val host: String = "127.0.0.1",
    val port: Int = 10808,
    val username: String = "",
    val password: String = "",
)

data class NativeAppSnapshot(
    val workspaces: List<NativeWorkspaceItem>,
    val activeWorkspaceId: String,
    val watchHistory: List<NativeWatchHistoryItem>,
    val memoryRecords: List<NativeMemoryItem>,
    val proxyConfig: NativeProxyConfig,
    val updateRepo: String,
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
    private const val FILE_MEMORY = "cloudstream_forge_site_memory_v1.json"
    private const val PREFS_META = "streamforge_native_meta_v1"
    private const val KEY_ACTIVE_WS = "active_workspace_id"
    private const val KEY_UPDATE_REPO = "update_repo"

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

    fun loadSnapshot(context: Context): NativeAppSnapshot {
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
        val memory = parseMemory(readText(File(storeDir, FILE_MEMORY)))
        val proxy = NativeProxyConfig(
            enabled = ProxyRouter.isEnabled(),
            host = ProxyRouter.getHost().ifBlank { "127.0.0.1" },
            port = ProxyRouter.getPort().takeIf { it in 1..65535 } ?: 10808,
            username = ProxyRouter.getUsername() ?: "",
            password = "",
        )
        val updateRepo = prefs.getString(KEY_UPDATE_REPO, "") ?: ""

        return NativeAppSnapshot(
            workspaces = workspaces,
            activeWorkspaceId = resolvedActiveId,
            watchHistory = history,
            memoryRecords = memory,
            proxyConfig = proxy,
            updateRepo = updateRepo,
        )
    }

    fun setActiveWorkspace(context: Context, workspaceId: String) {
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_WS, workspaceId)
            .apply()
    }

    fun saveProxyConfig(context: Context, config: NativeProxyConfig, directHosts: List<String> = emptyList()) {
        ProxyRouter.configure(
            context.applicationContext,
            config.enabled,
            config.host.trim(),
            config.port,
            config.username.trim(),
            config.password,
            directHosts,
        )
    }

    fun saveUpdateRepo(context: Context, repo: String) {
        context.applicationContext
            .getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UPDATE_REPO, repo.trim())
            .apply()
    }

    fun removeWatchHistory(context: Context, key: String): NativeAppSnapshot {
        val storeDir = dir(context)
        val arr = try {
            JSONArray(readText(File(storeDir, FILE_HISTORY)) ?: "[]")
        } catch (_: Throwable) {
            JSONArray()
        }
        val next = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val itemKey = obj.optString("key", obj.optString("pageUrl", ""))
            if (itemKey != key) next.put(obj)
        }
        writeText(File(storeDir, FILE_HISTORY), next.toString())
        return loadSnapshot(context)
    }

    fun removeMemoryRecord(context: Context, host: String): NativeAppSnapshot {
        val storeDir = dir(context)
        val arr = try {
            JSONArray(readText(File(storeDir, FILE_MEMORY)) ?: "[]")
        } catch (_: Throwable) {
            JSONArray()
        }
        val next = JSONArray()
        val target = host.lowercase(Locale.US)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val h = obj.optString("host", "").lowercase(Locale.US)
            if (h != target) next.put(obj)
        }
        writeText(File(storeDir, FILE_MEMORY), next.toString())
        return loadSnapshot(context)
    }

    fun exportFullBackupJson(context: Context): String {
        val snap = loadSnapshot(context)
        val wsArr = JSONArray()
        var siteCount = 0
        for (ws in snap.workspaces) {
            if (ws.sites.isEmpty()) continue
            siteCount += ws.sites.size
            val sitesArr = JSONArray()
            for (s in ws.sites) sitesArr.put(s.rawJson)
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
        for (m in snap.memoryRecords) memArr.put(m.rawJson)

        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())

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
                }
            )
            put("workspaces", wsArr)
            put("memoryRecords", memArr)
        }.toString(2)
    }

    fun importBackupJson(context: Context, rawText: String): Result<String> {
        return try {
            val root = JSONObject(rawText)
            val storeDir = dir(context)
            var importedRepos = 0
            var importedSites = 0
            var importedMemories = 0

            val wsInput = root.optJSONArray("workspaces")
            if (wsInput != null && wsInput.length() > 0) {
                val outWs = JSONArray()
                for (i in 0 until wsInput.length()) {
                    val item = wsInput.optJSONObject(i) ?: continue
                    val id = item.optString("id", "").ifBlank {
                        "ws-" + UUID.randomUUID().toString().take(8)
                    }
                    val sites = item.optJSONArray("sites") ?: JSONArray()
                    importedRepos++
                    importedSites += sites.length()
                    outWs.put(
                        JSONObject().apply {
                            put("id", id)
                            put("label", item.optString("label", "自定义仓库"))
                            put("category", item.optString("category", "综合影视"))
                            put("githubRepoName", item.optString("githubRepoName", "cloudstream-custom-repo"))
                            put("config", item.optJSONObject("config") ?: JSONObject())
                            put("sites", sites)
                        }
                    )
                }
                writeText(File(storeDir, FILE_WORKSPACES), outWs.toString())
                val firstId = outWs.optJSONObject(0)?.optString("id", "") ?: ""
                if (firstId.isNotBlank()) {
                    setActiveWorkspace(context, firstId)
                }
            }

            val memInput = root.optJSONArray("memoryRecords") ?: root.optJSONArray("records")
            if (memInput != null) {
                writeText(File(storeDir, FILE_MEMORY), memInput.toString())
                importedMemories = memInput.length()
            }

            val historyInput = root.optJSONArray("items") ?: root.optJSONArray("watchHistory")
            if (historyInput != null && root.optString("format", "").contains("watch-history")) {
                writeText(File(storeDir, FILE_HISTORY), historyInput.toString())
                return Result.success("已导入 ${historyInput.length()} 条观看历史")
            }

            if (importedRepos == 0 && importedMemories == 0) {
                return Result.failure(IllegalArgumentException("未在文件中识别到有效的仓库、记忆库或观看历史数据"))
            }
            Result.success("已导入 $importedRepos 个仓库（$importedSites 站）与 $importedMemories 条记忆")
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun buildRepoJson(workspace: NativeWorkspaceItem): String {
        val cfg = workspace.config
        val pluginList = JSONArray()
        val rawBase = cfg.optString("baseRawUrl", "https://raw.githubusercontent.com/your-username/${workspace.githubRepoName}/builds")
        pluginList.put("$rawBase/plugins.json")
        return JSONObject().apply {
            put("name", cfg.optString("name", workspace.label))
            put("description", cfg.optString("description", "通过云流源工坊自动提取并生成的自定义视频站点仓库"))
            put("manifestVersion", cfg.optInt("manifestVersion", 1))
            put("pluginLists", pluginList)
        }.toString(2)
    }

    fun buildSourcesJson(workspace: NativeWorkspaceItem): String {
        val arr = JSONArray()
        for (site in workspace.sites) {
            arr.put(site.rawJson)
        }
        return arr.toString(2)
    }

    private fun parseWorkspaces(raw: String?): List<NativeWorkspaceItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val result = mutableListOf<NativeWorkspaceItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "ws-$i")
                val sitesArr = obj.optJSONArray("sites") ?: JSONArray()
                val sites = mutableListOf<NativeSiteItem>()
                for (j in 0 until sitesArr.length()) {
                    val s = sitesArr.optJSONObject(j) ?: continue
                    val baseUrl = s.optString("baseUrl", s.optString("url", ""))
                    val host = extractHost(baseUrl)
                    val selectors = s.optJSONObject("selectors")
                    val ruleCount = selectors?.length() ?: 0
                    sites.add(
                        NativeSiteItem(
                            id = s.optString("id", "site-$i-$j"),
                            name = s.optString("name", host.ifBlank { "未命名站点" }),
                            baseUrl = baseUrl,
                            host = host,
                            enabled = s.optBoolean("enabled", true),
                            useProxy = s.optBoolean("useProxy", false),
                            ruleCount = ruleCount,
                            playableVerified = s.optBoolean("playableVerified", false),
                            rawJson = s,
                        )
                    )
                }
                result.add(
                    NativeWorkspaceItem(
                        id = id,
                        label = obj.optString("label", "综合影视"),
                        category = obj.optString("category", "综合影视"),
                        githubRepoName = obj.optString("githubRepoName", "cloudstream-custom-repo"),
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

    private fun parseWatchHistory(raw: String?): List<NativeWatchHistoryItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<NativeWatchHistoryItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val tagsArr = obj.optJSONArray("tags") ?: JSONArray()
                val tags = mutableListOf<String>()
                for (t in 0 until tagsArr.length()) {
                    val v = tagsArr.optString(t, "").trim()
                    if (v.isNotEmpty()) tags.add(v)
                }
                val streamUrl = obj.optString("streamUrl", obj.optString("lastStreamUrl", ""))
                list.add(
                    NativeWatchHistoryItem(
                        key = obj.optString("key", obj.optString("pageUrl", "hist-$i")),
                        title = obj.optString("title", "未命名视频"),
                        siteName = obj.optString("siteName", extractHost(obj.optString("pageUrl", ""))),
                        pageUrl = obj.optString("pageUrl", ""),
                        streamUrl = streamUrl,
                        isHls = obj.optString("streamType", "").equals("hls", ignoreCase = true) ||
                            streamUrl.contains(".m3u8", ignoreCase = true),
                        currentTimeSeconds = obj.optDouble("currentTimeSeconds", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                        durationSeconds = obj.optDouble("durationSeconds", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                        videoWidth = obj.optInt("videoWidth", 0),
                        videoHeight = obj.optInt("videoHeight", 0),
                        updatedAtMs = obj.optLong("updatedAtMs", obj.optLong("updatedAt", 0L)),
                        tags = tags,
                        useProxy = obj.optBoolean("useProxy", false),
                        rawJson = obj,
                    )
                )
            }
            list.sortedByDescending { it.updatedAtMs }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun parseMemory(raw: String?): List<NativeMemoryItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<NativeMemoryItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val host = obj.optString("host", "")
                if (host.isBlank()) continue
                list.add(
                    NativeMemoryItem(
                        host = host,
                        siteName = obj.optString("siteName", host),
                        category = obj.optString("category", ""),
                        useProxy = obj.optBoolean("useProxy", false),
                        playableVerified = obj.optBoolean("playableVerified", false) ||
                            obj.optString("playbackStatus", "").equals("ok", ignoreCase = true),
                        searchVerified = obj.optBoolean("searchVerified", false) ||
                            obj.optString("searchStatus", "").equals("ok", ignoreCase = true),
                        updatedAt = obj.optString("updatedAt", ""),
                        rawJson = obj,
                    )
                )
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun extractHost(url: String): String {
        return try {
            android.net.Uri.parse(url).host?.removePrefix("www.") ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    fun formatDuration(seconds: Double): String {
        val total = seconds.toLong().coerceAtLeast(0L)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }
}
