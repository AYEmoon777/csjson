package com.streamforge.cloudstream

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared 1:1 parity engines for the final 4 Web-to-Native alignments:
 * 1) InAppBrowser capture result parser + Single-Site 5-Stage Turbo AutoPipeline
 * 2) GitHub Cloud Sync v2 (5-file atomic commit, FNV-1a diff hash, private/public repo create, selective merge/replace pull)
 * 3) Unified Backup & Restore parser (.json full/selective/memory/history/single-ws + .zip legacy repo)
 */

// =============================================================================
// 1. InAppBrowser Capture Result & Single-Site 5-Stage Turbo AutoPipeline
// =============================================================================

data class NativeCapturedStream(
    val url: String,
    val streamType: String = "hls",
    val headers: Map<String, String> = emptyMap(),
    val probeStatus: String = "",
    val segmentReachable: Boolean = false,
    val deadStream: Boolean = false,
    val resolutionLabel: String = "",
    val durationSec: Double = 0.0,
    val contentLengthBytes: Long = 0L,
    val errorHint: String = "",
    val probeHttpCode: Int = 0,
    val adSuspect: Boolean = false,
    val preferNoReferer: Boolean = false,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val bitrateBps: Long = 0L,
    val isEstimatedSize: Boolean = false,
    val reliabilityScore: Int = 0,
    val probeDimensions: Int = 0,
)

private fun isVerifiedRealCapturedStream(s: NativeCapturedStream, realBytes: Long, realDur: Double, tinyDur: Double): Boolean {
    if (s.url.isBlank() || s.adSuspect || s.deadStream) return false
    if (s.probeStatus == "dead_stream" || s.probeStatus == "tiny_ad_clip") return false
    if (NativeStore.isCustomBlockedAdHost(s.url)) return false
    if (tinyDur > 0.0 && s.durationSec > 0.0 && s.durationSec < tinyDur) return false
    return s.probeStatus == "verified_real" ||
        s.durationSec >= realDur ||
        (s.contentLengthBytes >= realBytes && (s.durationSec <= 0.0 || s.durationSec >= tinyDur))
}

fun isNonFeatureCapturedStream(s: NativeCapturedStream, hasVerifiedReal: Boolean): Boolean {
    if (s.url.isBlank()) return true
    if (s.adSuspect) return true
    if (s.deadStream || s.probeStatus == "dead_stream" || s.probeStatus == "tiny_ad_clip") return true
    val tinyBytes = NativeBrowserPlugin.getTinyAdMp4MaxBytes()
    val realBytes = NativeBrowserPlugin.getRealFeatureMp4MinBytes()
    val tinyDur = NativeBrowserPlugin.getTinyAdDurationSec()
    val realDur = NativeBrowserPlugin.getRealFeatureDurationSec()
    if (isVerifiedRealCapturedStream(s, realBytes, realDur, tinyDur)) return false
    if (NativeStore.isLikelyAdOrPreviewStreamUrl(s.url)) return true
    if (tinyDur > 0.0 && s.durationSec > 0.0 && s.durationSec < tinyDur) return true
    val isTinyBannerDim = s.videoWidth > 0 && s.videoHeight > 0 &&
        maxOf(s.videoWidth, s.videoHeight) < 280 &&
        (s.durationSec <= 0.0 || s.durationSec < realDur)
    if (isTinyBannerDim) return true
    if (tinyBytes > 0L && s.contentLengthBytes in 1L until tinyBytes) return true
    if (hasVerifiedReal) {
        if (s.probeStatus == "short_clip") return true
        val isHlsOrDash = s.streamType.equals("hls", true) ||
            s.streamType.equals("dash", true) ||
            NativeStore.isHlsStreamUrl(s.url) ||
            s.url.contains(".mpd", ignoreCase = true)
        if (!isHlsOrDash && s.contentLengthBytes in 1L until realBytes) return true
        if (s.durationSec > 0.0 && s.durationSec < realDur) return true
    }
    return false
}

fun filterFeatureCapturedStreams(streams: List<NativeCapturedStream>): List<NativeCapturedStream> {
    val nonEmpty = streams.filter { it.url.isNotBlank() }
    if (nonEmpty.isEmpty()) return emptyList()
    val tinyBytes = NativeBrowserPlugin.getTinyAdMp4MaxBytes()
    val realBytes = NativeBrowserPlugin.getRealFeatureMp4MinBytes()
    val tinyDur = NativeBrowserPlugin.getTinyAdDurationSec()
    val realDur = NativeBrowserPlugin.getRealFeatureDurationSec()
    val hasVerifiedReal = nonEmpty.any { isVerifiedRealCapturedStream(it, realBytes, realDur, tinyDur) }
    val strict = nonEmpty.filterNot { isNonFeatureCapturedStream(it, hasVerifiedReal) }
    if (strict.isNotEmpty()) return strict
    // Fallback only to non-ad, non-dead streams; never emit confirmed ads/tiny clips
    return nonEmpty.filterNot {
        if (isVerifiedRealCapturedStream(it, realBytes, realDur, tinyDur)) {
            false
        } else {
            it.adSuspect || it.deadStream ||
                it.probeStatus == "dead_stream" || it.probeStatus == "tiny_ad_clip" ||
                NativeStore.isLikelyAdOrPreviewStreamUrl(it.url) ||
                (tinyBytes > 0L && it.contentLengthBytes in 1L until tinyBytes) ||
                (tinyDur > 0.0 && it.durationSec > 0.0 && it.durationSec < tinyDur)
        }
    }
}

data class NativeBrowserCaptureResult(
    val url: String,
    val title: String,
    val action: String,
    val html: String,
    val cookies: String,
    val userAgent: String,
    val streams: List<NativeCapturedStream>,
)

object NativeBrowserCaptureParser {
    fun fromActivityResultIntent(data: Intent?): NativeBrowserCaptureResult? {
        if (data == null) return null
        val url = data.getStringExtra(InAppBrowserActivity.RESULT_URL)?.trim().orEmpty()
        val title = data.getStringExtra(InAppBrowserActivity.RESULT_TITLE)?.trim().orEmpty()
        val action = data.getStringExtra(InAppBrowserActivity.RESULT_ACTION)?.trim().orEmpty()
        val cookies = data.getStringExtra(InAppBrowserActivity.RESULT_COOKIES)?.trim().orEmpty()
        val userAgent = data.getStringExtra(InAppBrowserActivity.RESULT_USER_AGENT)?.trim().orEmpty()
        val filePath = data.getStringExtra(InAppBrowserActivity.RESULT_FILE_PATH)?.trim().orEmpty()
        val streamsJson = data.getStringExtra(InAppBrowserActivity.RESULT_STREAMS_JSON)?.trim().orEmpty()

        val html = if (filePath.isNotEmpty()) {
            try {
                val f = File(filePath)
                if (f.exists() && f.isFile) {
                    f.bufferedReader(Charsets.UTF_8).use { reader ->
                        val cap = 2 * 1024 * 1024
                        val sb = StringBuilder()
                        val buf = CharArray(8192)
                        var remaining = cap
                        while (remaining > 0) {
                            val read = reader.read(buf, 0, minOf(buf.size, remaining))
                            if (read <= 0) break
                            sb.append(buf, 0, read)
                            remaining -= read
                        }
                        sb.toString()
                    }
                } else ""
            } catch (_: Throwable) {
                ""
            }
        } else ""

        val streams = ArrayList<NativeCapturedStream>()
        if (streamsJson.startsWith("[")) {
            try {
                val arr = JSONArray(streamsJson)
                val seen = HashSet<String>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val su = obj.optString("url", "").trim()
                    if (su.isEmpty() || !su.startsWith("http", ignoreCase = true) || !seen.add(su)) continue
                    val st = obj.optString("streamType", "").ifBlank {
                        when {
                            NativeStore.isHlsStreamUrl(su) -> "hls"
                            su.contains(".mpd", ignoreCase = true) -> "dash"
                            Regex("\\.(?:mp4|m4v|mov)(?:[?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(su) -> "mp4"
                            Regex("\\.webm(?:[?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(su) -> "webm"
                            else -> "unknown"
                        }
                    }
                    val hdrMap = LinkedHashMap<String, String>()
                    obj.optJSONObject("headers")?.let { hObj ->
                        val keys = hObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = hObj.optString(k, "").trim()
                            if (v.isNotEmpty()) hdrMap[k] = v
                        }
                    }
                    streams.add(
                        NativeCapturedStream(
                            url = su,
                            streamType = st,
                            headers = hdrMap,
                            probeStatus = obj.optString("probeStatus", ""),
                            segmentReachable = obj.optBoolean("segmentReachable", false),
                            deadStream = obj.optBoolean("deadStream", false) ||
                                obj.optString("probeStatus", "") == "dead_stream",
                            resolutionLabel = obj.optString("resolutionLabel", ""),
                            durationSec = obj.optDouble("durationSec", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
                            contentLengthBytes = obj.optLong("contentLengthBytes", 0L).coerceAtLeast(0L),
                            errorHint = obj.optString("errorHint", ""),
                            probeHttpCode = obj.optInt("probeHttpCode", 0),
                            adSuspect = obj.optBoolean("adSuspect", false),
                            preferNoReferer = obj.optBoolean("preferNoReferer", false),
                            videoWidth = obj.optInt("videoWidth", 0).coerceAtLeast(0),
                            videoHeight = obj.optInt("videoHeight", 0).coerceAtLeast(0),
                            bitrateBps = obj.optLong("bitrateBps", 0L).coerceAtLeast(0L),
                            isEstimatedSize = obj.optBoolean("isEstimatedSize", false),
                            reliabilityScore = obj.optInt("reliabilityScore", 0).coerceIn(0, 100),
                            probeDimensions = obj.optInt("probeDimensions", 0).coerceAtLeast(0),
                        )
                    )
                }
            } catch (_: Throwable) {
            }
        }

        return NativeBrowserCaptureResult(
            url = url,
            title = title,
            action = action,
            html = html,
            cookies = cookies,
            userAgent = userAgent,
            streams = streams,
        )
    }
}

data class NativePipelineStepState(
    val id: String,
    val label: String,
    val status: String, // "pending" | "running" | "success" | "warning" | "needs_human" | "failed"
    val detail: String,
    val durationMs: Long? = null,
)

data class NativePipelineHumanAction(
    val kind: String, // "verify_site" | "verify_playback"
    val url: String,
    val title: String,
    val reason: String,
    val autoTriggerBrowser: Boolean = true,
)

data class NativePipelineBrainProfile(
    val cmsFamily: String = "探测中",
    val transportPolicy: String = "race",
    val winningChannel: String = "",
    val transferMatchName: String = "",
    val transferScore: Int = 0,
    val decisions: List<String> = emptyList(),
)

data class NativeSinglePipelineSnapshot(
    val status: String = "idle", // "idle" | "running" | "needs_human" | "partial" | "success" | "failed"
    val targetUrl: String = "",
    val query: String = "",
    val steps: List<NativePipelineStepState> = createDefaultSteps(),
    val siteName: String = "",
    val finalUrl: String = "",
    val host: String = "",
    val cmsApiUrl: String = "",
    val searchUrlTemplate: String = "",
    val detectedStreams: List<String> = emptyList(),
    val matchedMemoryNote: String = "",
    val transferNote: String = "",
    val humanAction: NativePipelineHumanAction? = null,
    val brainProfile: NativePipelineBrainProfile = NativePipelineBrainProfile(),
    val logs: List<String> = emptyList(),
    val siteJson: JSONObject? = null,
    val detailTargetUrl: String = "",
    val detailTitle: String = "",
    val startedAtMs: Long = 0L,
    val finishedAtMs: Long = 0L,
) {
    companion object {
        fun createDefaultSteps(): List<NativePipelineStepState> = listOf(
            NativePipelineStepState("memory", "1. 记忆库与基因检索", "pending", "等待检索精确记忆与跨站相似模板"),
            NativePipelineStepState("extract", "2. 页面骨架与结构画像", "pending", "等待获取页面结构、CMS 与 DNA 画像"),
            NativePipelineStepState("search", "3. 搜索目录探测与实测", "pending", "等待探测并实测站内搜索目录"),
            NativePipelineStepState("decrypt", "4. 动态解密与真流校验", "pending", "等待解密视频直链并校验真实可用性"),
            NativePipelineStepState("memorize", "5. 自动沉淀记忆库", "pending", "验证可播后自动保存完整方案组合供复用"),
        )
    }
}

object NativeAutoPipelineSingleEngine {

    private val hostHttpFailures = ConcurrentHashMap<String, String>()
    private val challengeErrRegex = Regex(
        "反爬|人机验证|cloudflare|turnstile|captcha|403|503|challenge|attention required|just a moment|tls|ssl|handshake|reset|socket|eof|timeout",
        RegexOption.IGNORE_CASE,
    )
    private val adUrlRegex = Regex(
        "(ad[_-]?server|pre[_-]?roll|advert|doubleclick|googlesyndication|/ads?/|promo\\.(mp4|m3u8))",
        RegexOption.IGNORE_CASE,
    )
    private val m3u8ExtractRegex = Regex("""https?://[^\s"'<>\\]+\.m3u8(?:[^\s"'<>\\]*)""", RegexOption.IGNORE_CASE)
    private val mp4ExtractRegex = Regex("""https?://[^\s"'<>\\]+\.mp4(?:[^\s"'<>\\]*)""", RegexOption.IGNORE_CASE)
    private val htmlTitleRegex = Regex("""<title[^>]*>([\s\S]*?)</title>""", RegexOption.IGNORE_CASE)
    private val ogTitleRegex = Regex("""<meta[^>]+property=["']og:site_name["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val playerUrlRegex = Regex("""player_aaaa\s*=\s*\{[\s\S]{0,600}?"url"\s*:\s*"([^"]+)${'"'}""", RegexOption.IGNORE_CASE)

    fun extractHostFromUrl(rawUrl: String): String {
        return try {
            URL(rawUrl.trim()).host.lowercase(Locale.US)
        } catch (_: Throwable) {
            ""
        }
    }

    private fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        val withScheme = if (t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true)) {
            t
        } else {
            "https://$t"
        }
        return try {
            val u = URL(withScheme)
            if (u.host.isNullOrBlank()) "" else u.toString()
        } catch (_: Throwable) {
            ""
        }
    }

    private fun originOf(urlStr: String): String {
        return try {
            val u = URL(urlStr)
            val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
            "${u.protocol}://${u.host}$portPart"
        } catch (_: Throwable) {
            urlStr.trimEnd('/')
        }
    }

    private fun rootDomainOf(host: String): String {
        val parts = host.lowercase(Locale.US).split('.').filter { it.isNotBlank() }
        return if (parts.size >= 2) "${parts[parts.size - 2]}.${parts.last()}" else host.lowercase(Locale.US)
    }

    private fun extractStreamsFromHtml(html: String): List<String> {
        val cleanHtml = html.replace("\\/", "/")
        val found = LinkedHashSet<String>()
        m3u8ExtractRegex.findAll(cleanHtml).take(8).forEach { found.add(it.value.trim()) }
        mp4ExtractRegex.findAll(cleanHtml).take(5).forEach { found.add(it.value.trim()) }
        playerUrlRegex.find(cleanHtml)?.groupValues?.getOrNull(1)?.trim()?.let { p ->
            if (p.startsWith("http", ignoreCase = true)) found.add(p)
        }
        return found.toList()
    }

    private fun detectHtmlSkeleton(
        url: String,
        html: String,
        cookies: String,
        useProxy: Boolean,
    ): JSONObject {
        val origin = originOf(url)
        val host = extractHostFromUrl(url)
        val ogSite = ogTitleRegex.find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val rawTitle = htmlTitleRegex.find(html)?.groupValues?.getOrNull(1).orEmpty()
            .replace(Regex("\\s+"), " ")
            .replace("&amp;", "&")
            .trim()
        val cleanTitle = ogSite.ifBlank {
            rawTitle.substringBefore(" - ").substringBefore("_").substringBefore("|").trim()
        }.take(40).ifBlank { host }

        val streams = extractStreamsFromHtml(html)
        val (cmsType, listSel, detailSel, searchTpl) = when {
            html.contains("module-item", ignoreCase = true) ->
                listOf("苹果CMS v10 (Module模板)", ".module-item", ".module-play-list-link", "$origin/vodsearch/-------------.html?wd={query}")
            html.contains("stui-vodlist", ignoreCase = true) ->
                listOf("苹果CMS (Stui模板)", ".stui-vodlist__box", ".stui-content__playlist a", "$origin/index.php/vod/search.html?wd={query}")
            html.contains("myui-vodlist", ignoreCase = true) ->
                listOf("苹果CMS (MyUI模板)", ".myui-vodlist__box", ".myui-content__list a", "$origin/index.php/vod/search.html?wd={query}")
            html.contains("hl-list-item", ignoreCase = true) ->
                listOf("苹果CMS (海螺模板)", ".hl-list-item", ".hl-plays-list a", "$origin/index.php/vod/search.html?wd={query}")
            html.contains("fed-list-item", ignoreCase = true) ->
                listOf("苹果CMS (大橙/Fed模板)", ".fed-list-item", ".fed-play-item a", "$origin/index.php/vod/search.html?wd={query}")
            html.contains("vod_play_url", ignoreCase = true) || html.contains("api.php/provide/vod", ignoreCase = true) ->
                listOf("标准采集站 JSON API", "json:list", "json:vod_play_url", "$origin/api.php/provide/vod/?ac=detail&wd={query}")
            html.contains("<article", ignoreCase = true) ->
                listOf("通用文章/影视模板", "article a[href]", "video source, iframe[src]", "$origin/?s={query}")
            else ->
                listOf("通用 HTML 影视站", "a[href*=/vod/], a[href*=/detail/], .video-item", "a[href*=/play/], video, iframe", "$origin/search?wd={query}")
        }

        val rulesJson = JSONObject().apply {
            put("listSelector", listSel)
            put("detailSelector", detailSel)
            put("searchUrlTemplate", searchTpl)
            put("cmsType", cmsType)
            if (streams.isNotEmpty()) put("sampleStreamUrl", streams.first())
            if (cookies.isNotBlank()) put("autoCookie", cookies.take(1024))
        }
        val ruleCount = 3 + if (streams.isNotEmpty()) 1 else 0
        return JSONObject().apply {
            put("id", "site-" + UUID.randomUUID().toString().take(8))
            put("name", cleanTitle)
            put("baseUrl", origin)
            put("url", origin)
            put("enabled", true)
            put("useProxy", useProxy)
            put("playableVerified", streams.isNotEmpty())
            put("rules", rulesJson)
            put("ruleCount", ruleCount)
        }
    }

    private fun verifyPlayableStreamUrl(
        streamUrl: String,
        referer: String,
        cookies: String,
        userAgent: String,
        useProxy: Boolean,
    ): Boolean {
        val clean = streamUrl.trim()
        if (!clean.startsWith("http", ignoreCase = true)) return false
        var conn: HttpURLConnection? = null
        return try {
            conn = ProxyRouter.openConnection(URL(clean), useProxy)
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 5000
            conn.readTimeout = 6000
            conn.setRequestProperty(
                "User-Agent",
                userAgent.ifBlank { "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36" },
            )
            if (referer.isNotBlank()) conn.setRequestProperty("Referer", referer)
            if (cookies.isNotBlank()) conn.setRequestProperty("Cookie", cookies)
            conn.setRequestProperty("Range", "bytes=0-2047")
            val code = conn.responseCode
            if (code !in 200..299 && code != 206) return false
            val ct = conn.contentType?.lowercase(Locale.US).orEmpty()
            val buf = ByteArray(1024)
            val n = try {
                conn.inputStream?.read(buf) ?: 0
            } catch (_: Throwable) {
                0
            }
            if (n <= 0) return code in 200..299 || code == 206
            val preview = String(buf, 0, n, Charsets.UTF_8)
            val isM3u8 = preview.trimStart().startsWith("#EXTM3U") || ct.contains("mpegurl") || clean.contains(".m3u8", ignoreCase = true)
            val isMedia = ct.contains("video/") || ct.contains("audio/") || ct.contains("octet-stream") ||
                clean.contains(".mp4", ignoreCase = true)
            val notHtmlError = !preview.trimStart().startsWith("<!DOCTYPE", ignoreCase = true) &&
                !preview.trimStart().startsWith("<html", ignoreCase = true)
            (isM3u8 || isMedia) && notHtmlError
        } catch (_: Throwable) {
            false
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun extractFirstDetailLinkFromHtml(html: String, baseUrl: String): Pair<String, String>? {
        val anchorRx = Regex("""<a\s+([^>]*href=["']([^"']+)["'][^>]*)>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
        val detailHints = listOf("/voddetail/", "/vod/detail", "/detail/", "/vodplay/", "/play/", "/video/", "/movie/", "/v/")
        anchorRx.findAll(html).forEach { m ->
            val href = m.groupValues[2].trim()
            val low = href.lowercase(Locale.US)
            if (detailHints.none { low.contains(it) }) return@forEach
            val titleRaw = Regex("""title=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(m.groupValues[1])?.groupValues?.getOrNull(1)
                ?: m.groupValues[3].replace(Regex("<[^>]+>"), " ")
            val cleanTitle = titleRaw.replace(Regex("\\s+"), " ").trim().take(50)
            if (cleanTitle.length < 2) return@forEach
            val abs = try {
                URL(URL(baseUrl), href).toString()
            } catch (_: Throwable) {
                ""
            }
            if (abs.startsWith("http", ignoreCase = true)) {
                return abs to cleanTitle
            }
        }
        return null
    }

    private fun pickAutoQueryFromSite(userQuery: String, titleHint: String): String {
        val clean = userQuery.trim()
        if (clean.isNotEmpty()) return clean
        val compact = titleHint.replace(Regex("[【】\\[\\]()（）《》]"), " ").trim()
        if (compact.isNotEmpty()) {
            val seg = compact.split(Regex("\\s+")).firstOrNull()?.trim().orEmpty()
            if (seg.length >= 2) return seg.take(12)
        }
        return "流浪地球"
    }

    fun runSingleSitePipeline(
        context: Context,
        workspaceId: String,
        targetUrl: String,
        query: String,
        useProxy: Boolean,
        preferWebView: Boolean,
        autoSaveToWorkspace: Boolean,
        humanCapture: NativeBrowserCaptureResult? = null,
        resumeSiteJson: JSONObject? = null,
        resumeStage: String? = null, // null | "extract" | "decrypt"
        resumeDetailUrl: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (NativeSinglePipelineSnapshot) -> Unit = {},
        onSitePersisted: () -> Unit = {},
    ): NativeSinglePipelineSnapshot {
        val startedAt = System.currentTimeMillis()
        val normalizedUrl = normalizeUrl(targetUrl)
        val steps = NativeSinglePipelineSnapshot.createDefaultSteps().toMutableList()
        val logs = ArrayList<String>(16)
        val decisions = ArrayList<String>(10)
        var brainProfile = NativePipelineBrainProfile(
            transportPolicy = if (preferWebView) "webview-first" else "race",
        )
        var state = NativeSinglePipelineSnapshot(
            status = "running",
            targetUrl = normalizedUrl.ifBlank { targetUrl.trim() },
            query = query.trim(),
            steps = steps.toList(),
            brainProfile = brainProfile,
            startedAtMs = startedAt,
        )

        fun emit() {
            state = state.copy(
                steps = steps.toList(),
                brainProfile = brainProfile.copy(decisions = decisions.toList()),
                logs = logs.toList(),
            )
            onProgress(state)
        }

        fun setStep(id: String, status: String, detail: String, durationMs: Long? = null) {
            val idx = steps.indexOfFirst { it.id == id }
            if (idx >= 0) {
                steps[idx] = steps[idx].copy(status = status, detail = detail, durationMs = durationMs)
            }
            emit()
        }

        fun addDecision(msg: String) {
            decisions.add(msg)
            logs.add("[大脑决策] $msg")
            emit()
        }

        if (normalizedUrl.isEmpty()) {
            setStep("memory", "failed", "网站地址格式不正确，请输入 http/https 网址")
            return state.copy(
                status = "failed",
                steps = steps.toList(),
                logs = logs.toList(),
                finishedAtMs = System.currentTimeMillis(),
            ).also { onProgress(it) }
        }

        val initialHost = extractHostFromUrl(normalizedUrl)
        val initialRoot = rootDomainOf(initialHost)
        val snap = NativeStore.loadSnapshot(context)

        // ── STAGE 1: Memory Recall & Policy Pre-warm ──
        val t1 = System.currentTimeMillis()
        setStep("memory", "running", "正在检索历史网站记忆库与通道画像...")
        val exactMem = snap.memoryRecords.firstOrNull {
            it.host.equals(initialHost, ignoreCase = true)
        }
        val rootMem = exactMem ?: snap.memoryRecords.firstOrNull {
            rootDomainOf(it.host) == initialRoot
        }
        if (rootMem != null) {
            val matchTag = if (rootMem.host.equals(initialHost, ignoreCase = true)) "本站记忆" else "同根域名(${rootMem.host})"
            val memCmsApi = rootMem.rawJson.optString("cmsApiUrl", "")
            val note = "命中$matchTag：${rootMem.category.ifBlank { "已验证模板" }}" +
                if (memCmsApi.isNotBlank()) " · CMS 直连" else ""
            state = state.copy(matchedMemoryNote = note)
            val memNeedsWebView = rootMem.rawJson.optBoolean("requiresWebView", false) ||
                rootMem.rawJson.optBoolean("usedBrowserSniff", false)
            if (memNeedsWebView || hostHttpFailures.containsKey(initialHost)) {
                brainProfile = brainProfile.copy(transportPolicy = "webview-first")
                addDecision("记忆命中 ${rootMem.host}，历史标记建议内置浏览器/WebView 接管，跳过低效直连重试")
            } else {
                addDecision("记忆命中 ${rootMem.host}，预加载历史搜索与解密策略")
            }
            setStep("memory", "success", note, System.currentTimeMillis() - t1)
        } else {
            if (hostHttpFailures.containsKey(initialHost)) {
                brainProfile = brainProfile.copy(transportPolicy = "webview-first")
                addDecision("当前会话已记录 $initialHost HTTP 拦截，自动切换内置浏览器协作模式")
            }
            setStep("memory", "warning", "未精确命中，抓取页面后将匹配跨站相似基因", System.currentTimeMillis() - t1)
        }

        if (cancelFlag.get()) {
            logs.add("用户已取消当前流水线")
            return state.copy(status = "failed", finishedAtMs = System.currentTimeMillis(), logs = logs.toList())
        }

        // ── STAGE 2: Structure & Rules Extraction (Human HTML / HTTP Extract) ──
        val t2 = System.currentTimeMillis()
        var siteJson: JSONObject? = resumeSiteJson?.let { JSONObject(it.toString()) }
        var effectiveUrl = normalizedUrl
        var effectiveHost = initialHost
        var cmsApiUrl = siteJson?.optString("cmsApiUrl", "").orEmpty()
        var searchTpl = siteJson?.optJSONObject("rules")?.optString("searchUrlTemplate", "").orEmpty()
        var listSel = siteJson?.optJSONObject("rules")?.optString("listSelector", "").orEmpty()
        var detailSel = siteJson?.optJSONObject("rules")?.optString("detailSelector", "").orEmpty()
        var cmsType = siteJson?.optJSONObject("rules")?.optString("cmsType", "").orEmpty()
        val collectedStreams = LinkedHashSet<String>()
        var capturedHtml = ""
        var sampleTitleHint = ""
        var firstDetailPair: Pair<String, String>? = null

        if (siteJson != null && resumeStage == "decrypt") {
            brainProfile = brainProfile.copy(
                cmsFamily = cmsType.ifBlank { "已提取站点" },
                winningChannel = "复用已提取站点",
            )
            setStep("extract", "success", "复用已提取站点「${siteJson.optString("name", initialHost)}」", 0L)
        } else if (humanCapture != null && humanCapture.html.length > 80) {
            setStep("extract", "running", "正在解析内置浏览器回传 DOM 源码...")
            capturedHtml = humanCapture.html
            effectiveUrl = humanCapture.url.ifBlank { normalizedUrl }
            effectiveHost = extractHostFromUrl(effectiveUrl).ifBlank { initialHost }
            siteJson = detectHtmlSkeleton(effectiveUrl, capturedHtml, humanCapture.cookies, useProxy)
            if (humanCapture.title.isNotBlank() && humanCapture.title.length <= 36) {
                siteJson.put("name", humanCapture.title.substringBefore(" - ").substringBefore("_").trim().ifBlank { effectiveHost })
            }
            val rules = siteJson.optJSONObject("rules")
            cmsType = rules?.optString("cmsType", "").orEmpty()
            listSel = rules?.optString("listSelector", "").orEmpty()
            detailSel = rules?.optString("detailSelector", "").orEmpty()
            searchTpl = rules?.optString("searchUrlTemplate", "").orEmpty()
            extractStreamsFromHtml(capturedHtml).forEach { collectedStreams.add(it) }
            humanCapture.streams.forEach { collectedStreams.add(it.url) }
            firstDetailPair = extractFirstDetailLinkFromHtml(capturedHtml, effectiveUrl)
            sampleTitleHint = firstDetailPair?.second.orEmpty()
            brainProfile = brainProfile.copy(
                cmsFamily = cmsType.ifBlank { "DOM 模板" },
                winningChannel = "内置浏览器 DOM 接管",
            )
            addDecision("秒级接管内置浏览器回传源码（${capturedHtml.length} 字符），识别模板「$cmsType」")
            setStep(
                "extract",
                "success",
                "${siteJson.optString("name", effectiveHost)} · $cmsType · 浏览器 DOM 提取完成",
                System.currentTimeMillis() - t2,
            )
        } else if (preferWebView && humanCapture == null) {
            setStep("extract", "needs_human", "已勾选「优先 WebView」，等待内置浏览器抓取首页", System.currentTimeMillis() - t2)
            addDecision("用户开启优先 WebView 模式，暂停等待内置浏览器过验证并回传 DOM")
            return state.copy(
                status = "needs_human",
                steps = steps.toList(),
                brainProfile = brainProfile.copy(decisions = decisions.toList()),
                logs = logs.toList(),
                humanAction = NativePipelineHumanAction(
                    kind = "verify_site",
                    url = normalizedUrl,
                    title = "正在使用内置浏览器抓取目标站",
                    reason = "已开启「优先内置浏览器」开关。如出现 Cloudflare / 滑块，过一次验证后立即接管并自动完成后续全部阶段。",
                    autoTriggerBrowser = true,
                ),
                finishedAtMs = System.currentTimeMillis(),
            ).also { onProgress(it) }
        } else {
            setStep("extract", "running", "正在高速探测站点首页、CMS 接口与媒体规则...")
            val ext = NativeStore.autoExtractSiteRules(normalizedUrl, useProxy)
            effectiveUrl = ext.finalUrl.ifBlank { normalizedUrl }
            effectiveHost = ext.host.ifBlank { initialHost }
            if (ext.ok && ext.siteJson != null && !ext.hasCloudflare) {
                siteJson = JSONObject(ext.siteJson.toString())
                cmsApiUrl = ext.cmsApiUrl
                cmsType = ext.cmsType
                listSel = ext.listSelector
                detailSel = ext.detailSelector
                searchTpl = ext.searchUrlTemplate
                ext.detectedStreams.forEach { collectedStreams.add(it) }
                brainProfile = brainProfile.copy(
                    cmsFamily = cmsType.ifBlank { "HTML 模板" },
                    winningChannel = if (cmsApiUrl.isNotEmpty()) "CMS JSON API 直通" else "高速 HTTP 提取",
                )
                addDecision("HTTP 提取成功（${ext.latencyMs}ms）：${ext.message}")
                setStep(
                    "extract",
                    "success",
                    "${ext.siteName.ifBlank { effectiveHost }} · ${cmsType.ifBlank { "已提取" }} (${ext.latencyMs}ms)",
                    System.currentTimeMillis() - t2,
                )
            } else {
                val errMsg = ext.message.ifBlank { "未能直连目标站" }
                val isChallenge = ext.hasCloudflare || challengeErrRegex.containsMatchIn(errMsg)
                if (isChallenge) {
                    hostHttpFailures[initialHost] = errMsg
                    brainProfile = brainProfile.copy(transportPolicy = "webview-first")
                    val title = if (ext.hasCloudflare) "检测到 Cloudflare / 人机验证，需点击过盾" else "HTTP 抓取受阻，需内置浏览器接管"
                    val reason = if (ext.hasCloudflare) {
                        "目标站返回 Cloudflare 验证页，点击「打开内置浏览器」过验证后，软件将自动继续搜片与解密。"
                    } else {
                        "直连 HTTP 受限（$errMsg）。使用内置浏览器加载页面即可绕过网络或反爬拦截并自动继续。"
                    }
                    addDecision("抓取遇阻（$errMsg），自动切换人机协作模式并弹出内置浏览器")
                    setStep("extract", "needs_human", title, System.currentTimeMillis() - t2)
                    return state.copy(
                        status = "needs_human",
                        steps = steps.toList(),
                        brainProfile = brainProfile.copy(decisions = decisions.toList()),
                        logs = logs.toList(),
                        humanAction = NativePipelineHumanAction(
                            kind = "verify_site",
                            url = normalizedUrl,
                            title = title,
                            reason = reason,
                            autoTriggerBrowser = true,
                        ),
                        finishedAtMs = System.currentTimeMillis(),
                    ).also { onProgress(it) }
                } else {
                    setStep("extract", "failed", errMsg, System.currentTimeMillis() - t2)
                    logs.add("[提取] 失败：$errMsg")
                    return state.copy(
                        status = "failed",
                        steps = steps.toList(),
                        brainProfile = brainProfile.copy(decisions = decisions.toList()),
                        logs = logs.toList(),
                        finishedAtMs = System.currentTimeMillis(),
                    ).also { onProgress(it) }
                }
            }
        }

        // Cross-site Transfer Learning check if no exact memory match
        if (rootMem == null && siteJson != null && snap.memoryRecords.isNotEmpty()) {
            val famKey = cmsType.lowercase(Locale.US)
            val transferHit = snap.memoryRecords.firstOrNull { rec ->
                val recCmsApi = rec.rawJson.optString("cmsApiUrl", "")
                (famKey.isNotEmpty() && rec.category.lowercase(Locale.US).contains(famKey.take(6))) ||
                    (cmsApiUrl.isNotEmpty() && recCmsApi.isNotEmpty())
            }
            if (transferHit != null) {
                val transferText = "跨站迁移命中「${transferHit.siteName}」(${transferHit.host}) · 复用同类模板策略"
                brainProfile = brainProfile.copy(
                    transferMatchName = transferHit.siteName.ifBlank { transferHit.host },
                    transferScore = 82,
                )
                state = state.copy(transferNote = transferText)
                setStep("memory", "success", transferText, System.currentTimeMillis() - t1)
                addDecision(transferText)
            }
        }

        if (siteJson != null) {
            // Immediately upsert Stage 2 site into workspace
            NativeStore.upsertAutoPipelineSiteAndMemory(
                context = context,
                workspaceId = workspaceId,
                siteJson = siteJson,
                memoryJson = null,
                autoSaveToWorkspace = autoSaveToWorkspace,
            )
            onSitePersisted()
            state = state.copy(
                siteName = siteJson.optString("name", effectiveHost),
                finalUrl = effectiveUrl,
                host = effectiveHost,
                cmsApiUrl = cmsApiUrl,
                searchUrlTemplate = searchTpl,
                detectedStreams = collectedStreams.toList(),
                siteJson = siteJson,
            )
            emit()
        }

        if (cancelFlag.get()) {
            logs.add("用户已取消当前流水线")
            return state.copy(status = "failed", finishedAtMs = System.currentTimeMillis())
        }

        // ── STAGE 3: Adaptive Search Directory Discovery & Live Test ──
        val t3 = System.currentTimeMillis()
        val effectiveQuery = pickAutoQueryFromSite(query, sampleTitleHint)
        var targetDetailUrl = resumeDetailUrl?.trim().orEmpty().ifBlank { firstDetailPair?.first.orEmpty() }
        var targetTitle = sampleTitleHint.ifBlank { siteJson?.optString("name", effectiveHost).orEmpty() }
        var searchVerified = false
        var directVodItem: NativeVodSearchItem? = null

        if (resumeStage == "decrypt" && targetDetailUrl.isNotEmpty()) {
            setStep("search", "success", "复用已定位影片详情页，直接进入解密实测", 0L)
        } else {
            setStep("search", "running", "正在实测搜片目录与采集接口（关键词「$effectiveQuery」）...")
            val sName = siteJson?.optString("name", effectiveHost).orEmpty()
            val cmsSearch = NativeStore.searchVodCatalog(
                siteName = sName,
                rawBaseUrl = effectiveUrl,
                keyword = effectiveQuery,
                useProxy = useProxy,
                cachedCmsApiUrl = cmsApiUrl,
            )
            if (cmsSearch.ok && cmsSearch.items.isNotEmpty()) {
                searchVerified = true
                if (cmsSearch.endpointUrl.isNotBlank() && cmsApiUrl.isBlank()) {
                    cmsApiUrl = cmsSearch.endpointUrl
                    siteJson?.put("cmsApiUrl", cmsApiUrl)
                }
                val pickedVod = cmsSearch.items.firstOrNull { it.playLines.any { l -> l.hasDirectStream } }
                    ?: cmsSearch.items.first()
                directVodItem = pickedVod
                targetTitle = pickedVod.title
                targetDetailUrl = targetDetailUrl.ifBlank { pickedVod.detailUrl.ifBlank { effectiveUrl } }
                val firstEpStream = pickedVod.playLines.firstOrNull { it.hasDirectStream }?.episodes?.firstOrNull()?.url
                if (!firstEpStream.isNullOrBlank()) collectedStreams.add(firstEpStream)
                addDecision("搜片实测通过：命中 ${cmsSearch.items.size} 条结果（示例「$targetTitle」）")
                setStep(
                    "search",
                    "success",
                    "搜索目录可用：命中「$effectiveQuery」${cmsSearch.items.size} 条（${cmsSearch.latencyMs}ms）",
                    System.currentTimeMillis() - t3,
                )
            } else {
                val htmlSearch = NativeStore.searchVodHtmlOrSsrFallback(
                    siteName = sName,
                    rawBaseUrl = effectiveUrl,
                    keyword = effectiveQuery,
                    useProxy = useProxy,
                    customSearchTemplate = searchTpl,
                    homePageUrl = siteJson?.optString("homePageUrl", "").orEmpty(),
                    searchTemplateLocked = siteJson?.optBoolean("searchTemplateLocked", false) == true,
                    dynamicPlayerEndpoint = siteJson?.optJSONObject("dynamicPlayer")?.optString("endpoint", ""),
                )
                if (htmlSearch.ok && htmlSearch.items.isNotEmpty()) {
                    searchVerified = true
                    val pickedHtmlVod = htmlSearch.items.first()
                    directVodItem = pickedHtmlVod
                    targetTitle = pickedHtmlVod.title
                    targetDetailUrl = targetDetailUrl.ifBlank { pickedHtmlVod.detailUrl }
                    addDecision("HTML/SSR 搜索命中 ${htmlSearch.items.size} 部影片")
                    setStep(
                        "search",
                        "success",
                        "HTML 目录搜索命中「$effectiveQuery」${htmlSearch.items.size} 部",
                        System.currentTimeMillis() - t3,
                    )
                } else if (targetDetailUrl.isNotEmpty()) {
                    setStep("search", "warning", "搜索目录暂未直接命中，已切用首页影片「$targetTitle」直通解密", System.currentTimeMillis() - t3)
                    addDecision("搜索目录未命中关键词，智能选取首页样本详情页 $targetDetailUrl")
                } else {
                    setStep("search", "warning", "未发现现成详情页链接，将尝试直接分析当前页媒体流", System.currentTimeMillis() - t3)
                    targetDetailUrl = effectiveUrl
                }
            }
        }

        state = state.copy(
            cmsApiUrl = cmsApiUrl,
            searchUrlTemplate = searchTpl,
            detailTargetUrl = targetDetailUrl,
            detailTitle = targetTitle,
            detectedStreams = collectedStreams.toList(),
        )
        emit()

        if (cancelFlag.get()) {
            logs.add("用户已取消当前流水线")
            return state.copy(status = "failed", finishedAtMs = System.currentTimeMillis())
        }

        // ── STAGE 4: Decryption & Real Stream Verification ──
        val t4 = System.currentTimeMillis()
        setStep("decrypt", "running", "正在解密视频直链并实测媒体分片可用性...")
        val verifiedPlayableStreams = ArrayList<String>()

        // 4A. Use humanCapturedStreams immediately if user came back from InAppBrowser
        if (humanCapture != null && humanCapture.streams.isNotEmpty()) {
            val ranked = humanCapture.streams.map { it.url }
                .filter { !adUrlRegex.containsMatchIn(it) }
                .ifEmpty { humanCapture.streams.map { it.url } }
            for (cand in ranked.take(3)) {
                val ok = verifyPlayableStreamUrl(
                    streamUrl = cand,
                    referer = humanCapture.url.ifBlank { targetDetailUrl },
                    cookies = humanCapture.cookies,
                    userAgent = humanCapture.userAgent,
                    useProxy = useProxy,
                )
                if (ok) verifiedPlayableStreams.add(cand) else collectedStreams.add(cand)
            }
            if (verifiedPlayableStreams.isEmpty() && ranked.isNotEmpty()) {
                // Trust direct Chromium media intercept even if HEAD/Range returned anti-hotlink status
                verifiedPlayableStreams.add(ranked.first())
                logs.add("[内核捕流] 已接管内置浏览器实时拦截的播放流：${ranked.first()}")
            }
        }

        // 4B. Resolve VOD detail episodes / inline streams via pure-native AutoDecrypt
        if (verifiedPlayableStreams.isEmpty()) {
            val capturedDirectVod = directVodItem
            val detailItem = if (capturedDirectVod != null && capturedDirectVod.playLines.isEmpty() && targetDetailUrl.isNotEmpty()) {
                NativeStore.fetchVodItemDetail(capturedDirectVod, useProxy)
            } else if (capturedDirectVod != null) {
                capturedDirectVod
            } else if (targetDetailUrl.isNotEmpty()) {
                NativeStore.fetchVodItemDetail(
                    NativeVodSearchItem(
                        id = "pipeline",
                        title = targetTitle.ifBlank { effectiveHost },
                        posterUrl = "",
                        remarks = "",
                        typeName = "",
                        year = "",
                        area = "",
                        playLines = emptyList(),
                        sourceSiteName = siteJson?.optString("name", effectiveHost).orEmpty(),
                        sourceBaseUrl = effectiveUrl,
                        detailUrl = targetDetailUrl,
                    ),
                    useProxy,
                )
            } else null

            val candidateEps = detailItem?.playLines?.flatMap { it.episodes }?.take(6).orEmpty()
            for (ep in candidateEps) {
                if (cancelFlag.get()) break
                val resolved = NativeStore.resolveEpisodeStreamUrl(ep.url, targetDetailUrl.ifBlank { effectiveUrl }, useProxy)
                if (resolved.isNotBlank() && !adUrlRegex.containsMatchIn(resolved)) {
                    collectedStreams.add(resolved)
                    if (NativeStore.isDirectMediaUrl(resolved) &&
                        verifyPlayableStreamUrl(resolved, targetDetailUrl.ifBlank { effectiveUrl }, humanCapture?.cookies.orEmpty(), humanCapture?.userAgent.orEmpty(), useProxy)
                    ) {
                        verifiedPlayableStreams.add(resolved)
                        break
                    }
                }
            }
        }

        // 4C. Also check any streams found directly during extraction
        if (verifiedPlayableStreams.isEmpty()) {
            for (cand in collectedStreams.take(4)) {
                if (adUrlRegex.containsMatchIn(cand)) continue
                if (verifyPlayableStreamUrl(cand, targetDetailUrl.ifBlank { effectiveUrl }, humanCapture?.cookies.orEmpty(), humanCapture?.userAgent.orEmpty(), useProxy)) {
                    verifiedPlayableStreams.add(cand)
                    break
                }
            }
        }

        if (verifiedPlayableStreams.isEmpty()) {
            val detailGoal = targetDetailUrl.ifBlank { effectiveUrl }
            val hasPassiveCandidate = collectedStreams.isNotEmpty()
            val humanNeeded = !hasPassiveCandidate || (humanCapture?.streams.isNullOrEmpty())
            if (humanNeeded) {
                setStep("decrypt", "needs_human", "后台未捕获直链（可能需点击播放或过验证），等待内置浏览器抓流", System.currentTimeMillis() - t4)
                addDecision("后台静态解密未命中直链，进入内置浏览器点击播放抓流协助模式")
                return state.copy(
                    status = "needs_human",
                    steps = steps.toList(),
                    detectedStreams = collectedStreams.toList(),
                    detailTargetUrl = detailGoal,
                    detailTitle = targetTitle,
                    brainProfile = brainProfile.copy(decisions = decisions.toList()),
                    logs = logs.toList(),
                    humanAction = NativePipelineHumanAction(
                        kind = "verify_playback",
                        url = detailGoal,
                        title = "需要人工协助解锁播放流",
                        reason = "后台未直接解出正片流（常见于动态加密 iframe 或需点击播放按钮触发），在内置浏览器点一次播放后捕获流即自动完成。",
                        autoTriggerBrowser = true,
                    ),
                    finishedAtMs = System.currentTimeMillis(),
                ).also { onProgress(it) }
            }
        }

        val allStreams = (verifiedPlayableStreams + collectedStreams).distinct()
        siteJson?.put("playableVerified", verifiedPlayableStreams.isNotEmpty())
        siteJson?.optJSONObject("rules")?.let { r ->
            if (allStreams.isNotEmpty()) r.put("sampleStreamUrl", allStreams.first())
            if (cmsApiUrl.isNotBlank()) siteJson.put("cmsApiUrl", cmsApiUrl)
        }
        if (brainProfile.transportPolicy == "webview-first") {
            siteJson?.put("requiresWebView", true)
        }

        if (verifiedPlayableStreams.isEmpty()) {
            setStep("decrypt", "warning", "已保留 ${allStreams.size} 条候选链接，建议点击「浏览器抓流」实测正片", System.currentTimeMillis() - t4)
            setStep("memorize", "failed", "仅自动记忆已实测可播的完整组合方案")
            NativeStore.upsertAutoPipelineSiteAndMemory(context, workspaceId, siteJson, null, autoSaveToWorkspace)
            onSitePersisted()
            return state.copy(
                status = "partial",
                steps = steps.toList(),
                detectedStreams = allStreams,
                siteJson = siteJson,
                brainProfile = brainProfile.copy(decisions = decisions.toList()),
                logs = logs.toList(),
                finishedAtMs = System.currentTimeMillis(),
            ).also { onProgress(it) }
        }

        setStep(
            "decrypt",
            "success",
            "实测可播 ${verifiedPlayableStreams.size} 条正片直链（${brainProfile.winningChannel.ifBlank { "Native" }}）",
            System.currentTimeMillis() - t4,
        )

        // ── STAGE 5: Persist Complete Winning Solution into Memory Library ──
        val t5 = System.currentTimeMillis()
        setStep("memorize", "running", "正在沉淀本站完整解决方案与基因画像至历史记忆库...")
        val summaryDesc = buildString {
            append(cmsType.ifBlank { "通用站" })
            if (cmsApiUrl.isNotBlank()) append(" · CMS直连")
            if (searchVerified) append(" · 搜片已测")
            if (humanCapture?.streams?.isNotEmpty() == true) append(" · 浏览器捕流")
            append(" · 可播直链")
        }
        val memoryJson = JSONObject().apply {
            put("host", effectiveHost)
            put("siteName", siteJson?.optString("name", effectiveHost).orEmpty())
            put("category", cmsType.ifBlank { "自动流水线" })
            put("cmsApiUrl", cmsApiUrl)
            put("searchUrlTemplate", searchTpl)
            put("listSelector", listSel)
            put("detailSelector", detailSel)
            put("playableVerified", true)
            put("searchVerified", searchVerified)
            put("useProxy", useProxy)
            put("requiresWebView", brainProfile.transportPolicy == "webview-first")
            put("usedBrowserSniff", humanCapture?.streams?.isNotEmpty() == true)
            put("solutionSummary", summaryDesc)
            put("updatedAt", NativeStore.formatIsoUtc(System.currentTimeMillis()))
        }
        NativeStore.upsertAutoPipelineSiteAndMemory(
            context = context,
            workspaceId = workspaceId,
            siteJson = siteJson,
            memoryJson = memoryJson,
            autoSaveToWorkspace = autoSaveToWorkspace,
        )
        onSitePersisted()
        setStep("memorize", "success", "已自动保存完整方案组合：$summaryDesc", System.currentTimeMillis() - t5)
        logs.add("[记忆库] 已沉淀 $effectiveHost ($summaryDesc)")

        return state.copy(
            status = "success",
            steps = steps.toList(),
            detectedStreams = allStreams,
            siteJson = siteJson,
            brainProfile = brainProfile.copy(decisions = decisions.toList()),
            logs = logs.toList(),
            finishedAtMs = System.currentTimeMillis(),
        ).also { onProgress(it) }
    }
}

// =============================================================================
// 2. GitHub Cloud Sync v2 Engine (5-file Atomic Commit + Hash Diff + Private/Public)
// =============================================================================

data class NativeCloudLocalSummary(
    val dataHash: String,
    val repoCount: Int,
    val siteCount: Int,
    val memoryCount: Int,
    val historyCount: Int,
    val workspacesJson: String,
    val memoryJson: String,
    val historyJson: String,
    val tagColorJson: JSONObject,
)

data class NativeCloudInspectResult(
    val ok: Boolean,
    val exists: Boolean = false,
    val hasManifest: Boolean = false,
    val hasLegacyBackup: Boolean = false,
    val owner: String = "",
    val repoName: String = "",
    val branch: String = "main",
    val isPrivate: Boolean = true,
    val repoUrl: String = "",
    val syncedAt: String = "",
    val deviceLabel: String = "",
    val remoteHash: String = "",
    val localHash: String = "",
    val isUpToDate: Boolean = false,
    val remoteRepoCount: Int = 0,
    val remoteSiteCount: Int = 0,
    val remoteMemoryCount: Int = 0,
    val remoteHistoryCount: Int = 0,
    val errorMessage: String = "",
)

data class NativeCloudPushOutcome(
    val ok: Boolean,
    val message: String,
    val repoUrl: String = "",
    val owner: String = "",
    val repoName: String = "",
    val branch: String = "main",
    val isPrivate: Boolean = true,
    val createdNewRepo: Boolean = false,
    val skippedNoChanges: Boolean = false,
    val dataHash: String = "",
)

data class NativeCloudPullOutcome(
    val ok: Boolean,
    val message: String,
    val repoUrl: String = "",
    val owner: String = "",
    val repoName: String = "",
    val branch: String = "main",
    val deviceLabel: String = "",
    val syncedAt: String = "",
    val snapshot: NativeAppSnapshot? = null,
)

object NativeCloudSyncV2Engine {
    const val DEFAULT_REPO_NAME = "cloudstream-forge-sync"
    const val PATH_MANIFEST = "sync-manifest.json"
    const val PATH_WORKSPACES = "workspaces.json"
    const val PATH_MEMORY = "site-memory.json"
    const val PATH_HISTORY = "watch-history.json"
    const val PATH_README = "README.md"
    const val LEGACY_BACKUP_PATH = "cloudstream-forge-backup.json"
    private const val API_BASE = "https://api.github.com"

    fun detectDeviceLabel(): String {
        val model = (Build.MODEL ?: "").trim()
        return if (model.isNotEmpty()) "Android ($model)" else "Android 设备"
    }

    /** Exact unsigned 32-bit FNV-1a returning 8-char lowercase hex (matches Web fnv1aHex). */
    fun fnv1aHex(input: String): String {
        var hash: Long = 0x811c9dc5L
        for (i in input.indices) {
            hash = hash xor (input[i].code.toLong() and 0xFFFFL)
            hash = (hash * 0x01000193L) and 0xFFFFFFFFL
        }
        return hash.toString(16).padStart(8, '0')
    }

    private fun stripSensitiveSiteFields(siteObj: JSONObject): JSONObject {
        val clean = JSONObject(siteObj.toString())
        clean.remove("cookie")
        clean.remove("cookies")
        clean.optJSONObject("rules")?.let { r ->
            r.remove("autoCookie")
            r.remove("cookie")
        }
        clean.optJSONObject("searchConfig")?.let { sc ->
            sc.remove("autoCookie")
        }
        return clean
    }

    fun computeLocalSummary(snap: NativeAppSnapshot): NativeCloudLocalSummary {
        val wsOutArr = JSONArray()
        var siteCount = 0
        val canonicalWsArr = JSONArray()

        for (ws in snap.workspaces) {
            if (ws.sites.isEmpty()) continue
            val cleanSites = JSONArray()
            val canSites = JSONArray()
            for (s in ws.sites) {
                cleanSites.put(stripSensitiveSiteFields(s.rawJson))
                siteCount++
                val rulesTpl = s.rawJson.optJSONObject("rules")?.optString("searchUrlTemplate", "").orEmpty()
                canSites.put(
                    JSONArray().apply {
                        put(s.baseUrl)
                        put(s.name)
                        put(s.enabled)
                        put(rulesTpl)
                    }
                )
            }
            val wsObj = JSONObject().apply {
                put("label", ws.label)
                put("category", ws.category)
                put("githubRepoName", ws.githubRepoName)
                put("config", ws.rawJson.optJSONObject("config") ?: JSONObject())
                put("sites", cleanSites)
            }
            wsOutArr.put(wsObj)

            canonicalWsArr.put(
                JSONObject().apply {
                    put("label", ws.label)
                    put("category", ws.category)
                    put("githubRepoName", ws.githubRepoName)
                    put("sites", canSites)
                }
            )
        }

        val memOutArr = JSONArray()
        val canMemArr = JSONArray()
        for (m in snap.memoryRecords) {
            val cleanMem = JSONObject(m.rawJson.toString()).apply {
                remove("autoCookie")
                remove("cookie")
                remove("cookies")
                put("domain", m.host)
                put("host", m.host)
            }
            memOutArr.put(cleanMem)
            canMemArr.put(
                JSONArray().apply {
                    put(m.host)
                    put(cleanMem.optString("updatedAt", ""))
                    put(m.searchVerified)
                    put(m.playableVerified)
                    put(cleanMem.optString("cmsApiUrl", ""))
                }
            )
        }

        val histOutArr = JSONArray()
        val canHistArr = JSONArray()
        for (h in snap.watchHistory) {
            val cleanHist = JSONObject(h.rawJson.toString()).apply {
                remove("posterDataUrl")
            }
            histOutArr.put(cleanHist)
            canHistArr.put(
                JSONArray().apply {
                    put(h.key)
                    put(h.currentTimeSeconds.toInt())
                    put(h.updatedAtMs)
                    val tArr = JSONArray()
                    h.tags.forEach { tArr.put(it) }
                    put(tArr)
                }
            )
        }

        val tagObj = JSONObject()
        snap.tagColorMap.toSortedMap().forEach { (k, v) -> tagObj.put(k, v) }

        val canonical = JSONObject().apply {
            put("workspaces", canonicalWsArr)
            put("memory", canMemArr)
            put("history", canHistArr)
            put("tagColorMap", tagObj)
        }.toString()

        val nowIso = NativeStore.formatIsoUtc(System.currentTimeMillis())
        val activeGh = snap.activeWorkspace?.githubRepoName.orEmpty()
        val wsWrapper = JSONObject().apply {
            put("schemaVersion", 2)
            put("app", "CloudStreamForge")
            put("format", "full-backup")
            put("exportedAt", nowIso)
            if (activeGh.isNotBlank()) put("activeWorkspaceGithubRepoName", activeGh)
            put(
                "summary",
                JSONObject().apply {
                    put("repoCount", wsOutArr.length())
                    put("siteCount", siteCount)
                    put("memoryCount", 0)
                },
            )
            put("workspaces", wsOutArr)
            put("memoryRecords", JSONArray())
        }
        val memWrapper = JSONObject().apply {
            put("schemaVersion", 1)
            put("exportedAt", nowIso)
            put("records", memOutArr)
        }
        val histWrapper = JSONObject().apply {
            put("schemaVersion", 1)
            put("exportedAt", nowIso)
            put("items", histOutArr)
        }

        return NativeCloudLocalSummary(
            dataHash = fnv1aHex(canonical),
            repoCount = wsOutArr.length(),
            siteCount = siteCount,
            memoryCount = memOutArr.length(),
            historyCount = histOutArr.length(),
            workspacesJson = wsWrapper.toString(2) + "\n",
            memoryJson = memWrapper.toString(2) + "\n",
            historyJson = histWrapper.toString(2) + "\n",
            tagColorJson = tagObj,
        )
    }

    private fun githubHeaders(token: String): Map<String, String> = mapOf(
        "Authorization" to "Bearer $token",
        "Accept" to "application/vnd.github+json",
        "X-GitHub-Api-Version" to "2022-11-28",
        "User-Agent" to "CloudStreamSourceForge-Native",
    )

    private data class HttpRes(val code: Int, val body: String)

    private fun httpReq(
        urlStr: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        jsonBody: String? = null,
        useProxy: Boolean = false,
    ): HttpRes {
        var conn: HttpURLConnection? = null
        return try {
            val activeConn = ProxyRouter.openConnection(URL(urlStr), useProxy)
            conn = activeConn
            activeConn.requestMethod = method
            activeConn.instanceFollowRedirects = true
            activeConn.connectTimeout = 10000
            activeConn.readTimeout = 15000
            headers.forEach { (k, v) -> activeConn.setRequestProperty(k, v) }
            if (jsonBody != null) {
                activeConn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                activeConn.doOutput = true
                val bytes = jsonBody.toByteArray(Charsets.UTF_8)
                activeConn.outputStream.use { it.write(bytes) }
            }
            val code = activeConn.responseCode
            val stream = if (code in 200..299) activeConn.inputStream else (activeConn.errorStream ?: activeConn.inputStream)
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            HttpRes(code, body)
        } catch (t: Throwable) {
            HttpRes(-1, t.message ?: t.javaClass.simpleName)
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun encodePathSegments(path: String): String {
        return path.split('/').filter { it.isNotBlank() }.joinToString("/") { seg ->
            URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }
    }

    private fun readRepoFileUtf8(
        token: String,
        owner: String,
        repoName: String,
        branch: String,
        filePath: String,
        useProxy: Boolean,
    ): String? {
        val base = "$API_BASE/repos/${URLEncoder.encode(owner, "UTF-8")}/${URLEncoder.encode(repoName, "UTF-8")}"
        val url = "$base/contents/${encodePathSegments(filePath)}?ref=${URLEncoder.encode(branch, "UTF-8")}"
        val res = httpReq(url, "GET", githubHeaders(token), null, useProxy)
        if (res.code == 404) return null
        if (res.code == 401) throw IllegalStateException("GitHub 令牌已失效 (HTTP 401)")
        if (res.code !in 200..299) return null
        return try {
            val meta = JSONObject(res.body)
            val contentB64 = meta.optString("content", "")
            if (contentB64.isNotBlank() && meta.optString("encoding", "") == "base64") {
                String(Base64.decode(contentB64.replace("\n", "").replace("\r", ""), Base64.DEFAULT), Charsets.UTF_8)
            } else {
                val sha = meta.optString("sha", "")
                if (sha.isBlank()) return null
                val blobRes = httpReq("$base/git/blobs/${URLEncoder.encode(sha, "UTF-8")}", "GET", githubHeaders(token), null, useProxy)
                if (blobRes.code !in 200..299) return null
                val blobJson = JSONObject(blobRes.body)
                val b64 = blobJson.optString("content", "")
                if (b64.isBlank()) null else String(Base64.decode(b64.replace("\n", "").replace("\r", ""), Base64.DEFAULT), Charsets.UTF_8)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveEffectiveToken(
        context: Context,
        rawToken: String,
        useProxy: Boolean,
        forceRefresh: Boolean = false,
    ): String {
        val candidate = rawToken.trim().ifBlank {
            NativeGitHubDirectPublisherEngine.loadSavedSession(context)["token"].orEmpty()
        }
        if (candidate.isEmpty()) return ""
        return NativeGitHubDirectPublisherEngine.ensureFreshSessionToken(
            context = context,
            rawToken = candidate,
            useProxy = useProxy,
            forceRefresh = forceRefresh,
        )
    }

    private fun tokenInvalidMessage(attemptedRefresh: Boolean): String {
        return if (attemptedRefresh) {
            "GitHub 令牌已失效且自动续期失败 (HTTP 401)，请重新获取 8 位授权码或改用 PAT"
        } else {
            "GitHub 令牌已失效 (HTTP 401)，请重新获取 8 位授权码或改用 PAT"
        }
    }

    private fun resolveOwnerAndRepo(
        context: Context,
        token: String,
        rawRepoInput: String,
        useProxy: Boolean,
    ): Result<Pair<String, String>> {
        val clean = rawRepoInput.trim().ifBlank { DEFAULT_REPO_NAME }
        val parts = clean.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size >= 2) {
            val check = NativeRepoZipImporterEngine.validateGitHubRepoName(parts[1])
            return if (check.first) Result.success(parts[0] to parts[1])
            else Result.failure(IllegalArgumentException(check.second.ifBlank { "仓库名称不合法" }))
        }
        val repoName = parts.firstOrNull() ?: DEFAULT_REPO_NAME
        val check = NativeRepoZipImporterEngine.validateGitHubRepoName(repoName)
        if (!check.first) {
            return Result.failure(IllegalArgumentException(check.second.ifBlank { "仓库名称不合法" }))
        }
        val savedSession = NativeGitHubDirectPublisherEngine.loadSavedSession(context)
        val cachedOwner = savedSession["userLogin"].orEmpty().trim()
        val cachedToken = savedSession["token"].orEmpty().trim()
        if (cachedOwner.isNotBlank() && cachedToken == token) {
            return Result.success(cachedOwner to repoName)
        }
        var activeToken = token
        var userRes = httpReq("$API_BASE/user", "GET", githubHeaders(activeToken), null, useProxy)
        var attemptedRefresh = false
        if (userRes.code == 401 && NativeGitHubDirectPublisherEngine.hasRefreshCredentials(context, activeToken)) {
            attemptedRefresh = true
            val refreshed = resolveEffectiveToken(context, activeToken, useProxy, forceRefresh = true)
            if (refreshed.isNotBlank() && refreshed != activeToken) {
                activeToken = refreshed
                userRes = httpReq("$API_BASE/user", "GET", githubHeaders(activeToken), null, useProxy)
            }
        }
        if (userRes.code == 401) {
            return Result.failure(IllegalStateException(tokenInvalidMessage(attemptedRefresh)))
        }
        if (userRes.code !in 200..299) {
            return Result.failure(IllegalStateException("读取 GitHub 账号信息失败 (HTTP ${userRes.code})，请改填 owner/repo"))
        }
        val login = try {
            JSONObject(userRes.body).optString("login", "").trim()
        } catch (_: Throwable) {
            ""
        }
        return if (login.isNotEmpty()) Result.success(login to repoName)
        else Result.failure(IllegalStateException("未读取到 GitHub 用户名，请填写 owner/repo"))
    }

    fun inspectCloudSync(
        context: Context,
        rawToken: String,
        rawRepoInput: String,
        rawBranch: String,
        useProxy: Boolean,
    ): NativeCloudInspectResult {
        val snap = NativeStore.loadSnapshot(context)
        val local = computeLocalSummary(snap)
        var effectiveToken = resolveEffectiveToken(context, rawToken, useProxy, forceRefresh = false)
        if (effectiveToken.isEmpty()) {
            return NativeCloudInspectResult(
                ok = false,
                localHash = local.dataHash,
                errorMessage = "请先填写 GitHub Token 或完成 8 位授权码登录",
            )
        }
        val resolved = resolveOwnerAndRepo(context, effectiveToken, rawRepoInput, useProxy)
        val (owner, repoName) = resolved.getOrElse {
            return NativeCloudInspectResult(
                ok = false,
                localHash = local.dataHash,
                errorMessage = it.message ?: "仓库名解析失败",
            )
        }
        // Pick up any token silently refreshed by resolveOwnerAndRepo
        effectiveToken = resolveEffectiveToken(context, effectiveToken, useProxy, forceRefresh = false)
        val repoUrl = "https://github.com/$owner/$repoName"
        val repoApiUrl = "$API_BASE/repos/${URLEncoder.encode(owner, "UTF-8")}/${URLEncoder.encode(repoName, "UTF-8")}"
        var repoRes = httpReq(repoApiUrl, "GET", githubHeaders(effectiveToken), null, useProxy)
        var attemptedRefresh = false
        if (repoRes.code == 401 && NativeGitHubDirectPublisherEngine.hasRefreshCredentials(context, effectiveToken)) {
            attemptedRefresh = true
            val refreshed = resolveEffectiveToken(context, effectiveToken, useProxy, forceRefresh = true)
            if (refreshed.isNotBlank() && refreshed != effectiveToken) {
                effectiveToken = refreshed
                repoRes = httpReq(repoApiUrl, "GET", githubHeaders(effectiveToken), null, useProxy)
            }
        }
        if (repoRes.code == 401) {
            return NativeCloudInspectResult(ok = false, owner = owner, repoName = repoName, repoUrl = repoUrl, localHash = local.dataHash, errorMessage = tokenInvalidMessage(attemptedRefresh))
        }
        if (repoRes.code == 404) {
            return NativeCloudInspectResult(
                ok = true,
                exists = false,
                hasManifest = false,
                owner = owner,
                repoName = repoName,
                branch = rawBranch.trim().ifBlank { "main" },
                isPrivate = true,
                repoUrl = repoUrl,
                localHash = local.dataHash,
            )
        }
        if (repoRes.code !in 200..299) {
            return NativeCloudInspectResult(
                ok = false,
                owner = owner,
                repoName = repoName,
                repoUrl = repoUrl,
                localHash = local.dataHash,
                errorMessage = "检查仓库失败 (HTTP ${repoRes.code})",
            )
        }

        val repoMeta = JSONObject(repoRes.body)
        val branch = rawBranch.trim().ifBlank { repoMeta.optString("default_branch", "main") }
        val isPrivate = repoMeta.optBoolean("private", true)
        val manifestRaw = readRepoFileUtf8(effectiveToken, owner, repoName, branch, PATH_MANIFEST, useProxy)
        if (manifestRaw.isNullOrBlank()) {
            val legacyRaw = readRepoFileUtf8(effectiveToken, owner, repoName, branch, LEGACY_BACKUP_PATH, useProxy)
            return NativeCloudInspectResult(
                ok = true,
                exists = true,
                hasManifest = false,
                hasLegacyBackup = !legacyRaw.isNullOrBlank(),
                owner = owner,
                repoName = repoName,
                branch = branch,
                isPrivate = isPrivate,
                repoUrl = repoUrl,
                localHash = local.dataHash,
            )
        }
        return try {
            val m = JSONObject(manifestRaw)
            val remoteHash = m.optString("dataHash", "")
            val counts = m.optJSONObject("counts")
            NativeCloudInspectResult(
                ok = true,
                exists = true,
                hasManifest = true,
                owner = owner,
                repoName = repoName,
                branch = branch,
                isPrivate = isPrivate,
                repoUrl = repoUrl,
                syncedAt = m.optString("syncedAt", ""),
                deviceLabel = m.optString("deviceLabel", ""),
                remoteHash = remoteHash,
                localHash = local.dataHash,
                isUpToDate = remoteHash.isNotEmpty() && remoteHash == local.dataHash,
                remoteRepoCount = counts?.optInt("repoCount", 0) ?: 0,
                remoteSiteCount = counts?.optInt("siteCount", 0) ?: 0,
                remoteMemoryCount = counts?.optInt("memoryCount", 0) ?: 0,
                remoteHistoryCount = counts?.optInt("historyCount", 0) ?: 0,
            )
        } catch (_: Throwable) {
            NativeCloudInspectResult(
                ok = true,
                exists = true,
                hasManifest = false,
                owner = owner,
                repoName = repoName,
                branch = branch,
                isPrivate = isPrivate,
                repoUrl = repoUrl,
                localHash = local.dataHash,
            )
        }
    }

    private fun waitForBranchReady(
        token: String,
        owner: String,
        repoName: String,
        branch: String,
        useProxy: Boolean,
    ) {
        val url = "$API_BASE/repos/${URLEncoder.encode(owner, "UTF-8")}/${URLEncoder.encode(repoName, "UTF-8")}/git/ref/heads/${URLEncoder.encode(branch, "UTF-8")}"
        for (i in 0 until 8) {
            val r = httpReq(url, "GET", githubHeaders(token), null, useProxy)
            if (r.code in 200..299) return
            try { Thread.sleep(600) } catch (_: Throwable) { return }
        }
    }

    private fun commitFilesAtomically(
        token: String,
        owner: String,
        repoName: String,
        branch: String,
        files: List<Pair<String, String>>,
        message: String,
        useProxy: Boolean,
    ): Boolean {
        val base = "$API_BASE/repos/${URLEncoder.encode(owner, "UTF-8")}/${URLEncoder.encode(repoName, "UTF-8")}"
        val encBranch = URLEncoder.encode(branch, "UTF-8")
        val hdrs = githubHeaders(token)
        val refRes = httpReq("$base/git/ref/heads/$encBranch", "GET", hdrs, null, useProxy)
        if (refRes.code !in 200..299) return false
        val baseCommitSha = JSONObject(refRes.body).optJSONObject("object")?.optString("sha", "").orEmpty()
        if (baseCommitSha.isEmpty()) return false
        val commitRes = httpReq("$base/git/commits/$baseCommitSha", "GET", hdrs, null, useProxy)
        if (commitRes.code !in 200..299) return false
        val baseTreeSha = JSONObject(commitRes.body).optJSONObject("tree")?.optString("sha", "").orEmpty()
        if (baseTreeSha.isEmpty()) return false

        val treeItems = JSONArray()
        for ((path, content) in files) {
            val blobBody = JSONObject().apply {
                put("content", content)
                put("encoding", "utf-8")
            }.toString()
            val blobRes = httpReq("$base/git/blobs", "POST", hdrs, blobBody, useProxy)
            if (blobRes.code !in 200..299) return false
            val blobSha = JSONObject(blobRes.body).optString("sha", "")
            if (blobSha.isEmpty()) return false
            treeItems.put(
                JSONObject().apply {
                    put("path", path)
                    put("mode", "100644")
                    put("type", "blob")
                    put("sha", blobSha)
                }
            )
        }

        val newTreeBody = JSONObject().apply {
            put("base_tree", baseTreeSha)
            put("tree", treeItems)
        }.toString()
        val newTreeRes = httpReq("$base/git/trees", "POST", hdrs, newTreeBody, useProxy)
        if (newTreeRes.code !in 200..299) return false
        val newTreeSha = JSONObject(newTreeRes.body).optString("sha", "")
        if (newTreeSha.isEmpty()) return false

        val newCommitBody = JSONObject().apply {
            put("message", message)
            put("tree", newTreeSha)
            put("parents", JSONArray().apply { put(baseCommitSha) })
        }.toString()
        val newCommitRes = httpReq("$base/git/commits", "POST", hdrs, newCommitBody, useProxy)
        if (newCommitRes.code !in 200..299) return false
        val newCommitSha = JSONObject(newCommitRes.body).optString("sha", "")
        if (newCommitSha.isEmpty()) return false

        val patchBody = JSONObject().apply {
            put("sha", newCommitSha)
            put("force", false)
        }.toString()
        val patchRes = httpReq("$base/git/refs/heads/$encBranch", "PATCH", hdrs, patchBody, useProxy)
        return patchRes.code in 200..299
    }

    private fun upsertFileContentsFallback(
        token: String,
        owner: String,
        repoName: String,
        branch: String,
        filePath: String,
        content: String,
        message: String,
        useProxy: Boolean,
    ): Boolean {
        val base = "$API_BASE/repos/${URLEncoder.encode(owner, "UTF-8")}/${URLEncoder.encode(repoName, "UTF-8")}"
        val apiUrl = "$base/contents/${encodePathSegments(filePath)}"
        val getRes = httpReq("$apiUrl?ref=${URLEncoder.encode(branch, "UTF-8")}", "GET", githubHeaders(token), null, useProxy)
        val existingSha = if (getRes.code in 200..299) {
            try { JSONObject(getRes.body).optString("sha", "") } catch (_: Throwable) { "" }
        } else ""
        val b64 = Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val body = JSONObject().apply {
            put("message", message)
            put("content", b64)
            put("branch", branch)
            if (existingSha.isNotEmpty()) put("sha", existingSha)
        }.toString()
        val putRes = httpReq(apiUrl, "PUT", githubHeaders(token), body, useProxy)
        return putRes.code in 200..299
    }

    fun pushCloudSyncV2(
        context: Context,
        rawToken: String,
        rawRepoInput: String,
        rawBranch: String,
        isPrivateDesired: Boolean,
        useProxy: Boolean,
        onStep: (String) -> Unit = {},
    ): NativeCloudPushOutcome {
        var effectiveToken = resolveEffectiveToken(context, rawToken, useProxy, forceRefresh = false)
        if (effectiveToken.isEmpty()) {
            return NativeCloudPushOutcome(false, "请先输入 GitHub Token 或通过 8 位授权码登录后再推送")
        }
        val (owner, repoName) = resolveOwnerAndRepo(context, effectiveToken, rawRepoInput, useProxy).getOrElse {
            return NativeCloudPushOutcome(false, it.message ?: "仓库名称无效")
        }
        effectiveToken = resolveEffectiveToken(context, effectiveToken, useProxy, forceRefresh = false)
        val repoUrl = "https://github.com/$owner/$repoName"
        var branch = rawBranch.trim().ifBlank { "main" }
        var actualPrivate = isPrivateDesired
        var createdNewRepo = false

        onStep("正在检查云同步仓库 $owner/$repoName ...")
        val repoApiUrl = "$API_BASE/repos/${URLEncoder.encode(owner, "UTF-8")}/${URLEncoder.encode(repoName, "UTF-8")}"
        var repoRes = httpReq(repoApiUrl, "GET", githubHeaders(effectiveToken), null, useProxy)
        var attemptedRefresh = false
        if (repoRes.code == 401 && NativeGitHubDirectPublisherEngine.hasRefreshCredentials(context, effectiveToken)) {
            attemptedRefresh = true
            onStep("检测到令牌过期，正在自动续期 GitHub 登录...")
            val refreshed = resolveEffectiveToken(context, effectiveToken, useProxy, forceRefresh = true)
            if (refreshed.isNotBlank() && refreshed != effectiveToken) {
                effectiveToken = refreshed
                repoRes = httpReq(repoApiUrl, "GET", githubHeaders(effectiveToken), null, useProxy)
            }
        }
        if (repoRes.code == 401) {
            return NativeCloudPushOutcome(false, tokenInvalidMessage(attemptedRefresh))
        } else if (repoRes.code in 200..299) {
            val meta = JSONObject(repoRes.body)
            branch = rawBranch.trim().ifBlank { meta.optString("default_branch", "main") }
            actualPrivate = meta.optBoolean("private", isPrivateDesired)
        } else if (repoRes.code == 404) {
            onStep(if (isPrivateDesired) "正在自动创建私有同步仓库..." else "正在自动创建公开同步仓库...")
            val createBody = JSONObject().apply {
                put("name", repoName)
                put("description", "CloudStream Source Forge 多端云同步库（仓库 / 站点 / 记忆库 / 观看历史）")
                put("private", isPrivateDesired)
                put("auto_init", true)
            }.toString()
            val cRes = httpReq("$API_BASE/user/repos", "POST", githubHeaders(effectiveToken), createBody, useProxy)
            if (cRes.code !in 200..299) {
                val msg = try { JSONObject(cRes.body).optString("message", "") } catch (_: Throwable) { "" }
                val hint = if ((cRes.code == 403 || cRes.code == 404) && isPrivateDesired) {
                    "：经典令牌需勾选完整 repo 权限，或改用「公开库」"
                } else ""
                return NativeCloudPushOutcome(false, "自动创建同步仓库失败 (HTTP ${cRes.code}) $msg$hint")
            }
            val createdMeta = JSONObject(cRes.body)
            branch = createdMeta.optString("default_branch", branch.ifBlank { "main" })
            actualPrivate = createdMeta.optBoolean("private", isPrivateDesired)
            createdNewRepo = true
            waitForBranchReady(effectiveToken, owner, repoName, branch, useProxy)
        } else {
            return NativeCloudPushOutcome(false, "检查云同步仓库失败 (HTTP ${repoRes.code})")
        }

        onStep("正在打包仓库、站点、记忆库与观看历史...")
        val snap = NativeStore.loadSnapshot(context)
        val local = computeLocalSummary(snap)
        val syncedAt = NativeStore.formatIsoUtc(System.currentTimeMillis())
        val deviceLabel = detectDeviceLabel()

        if (!createdNewRepo) {
            val remoteManifestRaw = readRepoFileUtf8(effectiveToken, owner, repoName, branch, PATH_MANIFEST, useProxy)
            if (!remoteManifestRaw.isNullOrBlank()) {
                try {
                    val rm = JSONObject(remoteManifestRaw)
                    if (rm.optString("dataHash", "") == local.dataHash) {
                        NativeStore.saveGitHubSyncConfig(context, effectiveToken, "$owner/$repoName", branch)
                        NativeStore.setCloudSyncPrivatePref(context, actualPrivate)
                        NativeStore.updateCloudSyncSuccessMeta(context, "$owner/$repoName", branch)
                        return NativeCloudPushOutcome(
                            ok = true,
                            message = "✓ 云端已与本机完全一致（Hash ${local.dataHash}），已跳过重复提交",
                            repoUrl = repoUrl,
                            owner = owner,
                            repoName = repoName,
                            branch = branch,
                            isPrivate = actualPrivate,
                            createdNewRepo = false,
                            skippedNoChanges = true,
                            dataHash = local.dataHash,
                        )
                    }
                } catch (_: Throwable) {
                }
            }
        }

        val manifestJson = JSONObject().apply {
            put("schemaVersion", 1)
            put("app", "CloudStreamForge")
            put("format", "github-cloud-sync")
            put("syncedAt", syncedAt)
            put("deviceLabel", deviceLabel)
            snap.activeWorkspace?.githubRepoName?.takeIf { it.isNotBlank() }?.let {
                put("activeWorkspaceGithubRepoName", it)
            }
            put("dataHash", local.dataHash)
            put(
                "counts",
                JSONObject().apply {
                    put("repoCount", local.repoCount)
                    put("siteCount", local.siteCount)
                    put("memoryCount", local.memoryCount)
                    put("historyCount", local.historyCount)
                },
            )
            if (local.tagColorJson.length() > 0) {
                put("tagColorMap", local.tagColorJson)
            }
        }.toString(2) + "\n"

        val readme = """
            # 云流源工坊 · GitHub 多端云同步库

            本仓库由 **云流源工坊 (CloudStream Source Forge)** 自动维护，用于跨设备同步仓库、站点配置、记忆库与观看历史。

            | 数据模块 | 数量 | 文件 |
            | --- | ---: | --- |
            | 分类仓库 | ${local.repoCount} | `$PATH_WORKSPACES` |
            | 已提取站点 | ${local.siteCount} | `$PATH_WORKSPACES` |
            | 网站记忆库 | ${local.memoryCount} | `$PATH_MEMORY` |
            | 观看历史 | ${local.historyCount} | `$PATH_HISTORY` |

            - 最近同步时间：`$syncedAt`
            - 最近推送设备：`$deviceLabel`
            - 校验指纹：`#${local.dataHash}`
        """.trimIndent() + "\n"

        val files = listOf(
            PATH_MANIFEST to manifestJson,
            PATH_WORKSPACES to local.workspacesJson,
            PATH_MEMORY to local.memoryJson,
            PATH_HISTORY to local.historyJson,
            PATH_README to readme,
        )
        val commitMsg = "CloudSync ($deviceLabel): ${local.repoCount} repos, ${local.siteCount} sites, ${local.memoryCount} memories, ${local.historyCount} history ($syncedAt)"

        onStep("正在原子提交 5 个同步文件到 GitHub...")
        var ok = commitFilesAtomically(effectiveToken, owner, repoName, branch, files, commitMsg, useProxy)
        if (!ok) {
            onStep("改用逐文件 Contents API 写入...")
            ok = true
            for ((path, content) in files) {
                if (!upsertFileContentsFallback(effectiveToken, owner, repoName, branch, path, content, commitMsg, useProxy)) {
                    ok = false
                    break
                }
            }
        }
        if (!ok) {
            return NativeCloudPushOutcome(false, "推送同步文件失败，请确认令牌具备 Contents 写权限与网络连通")
        }

        NativeStore.saveGitHubSyncConfig(context, effectiveToken, "$owner/$repoName", branch)
        NativeStore.setCloudSyncPrivatePref(context, actualPrivate)
        NativeStore.updateCloudSyncSuccessMeta(context, "$owner/$repoName", branch)

        val privText = if (actualPrivate) "私有库" else "公开库"
        val createdNote = if (createdNewRepo) "（已自动创建${privText}）" else ""
        return NativeCloudPushOutcome(
            ok = true,
            message = "云同步推送成功$createdNote · ${local.repoCount}库/${local.siteCount}站/${local.memoryCount}记忆/${local.historyCount}历史",
            repoUrl = repoUrl,
            owner = owner,
            repoName = repoName,
            branch = branch,
            isPrivate = actualPrivate,
            createdNewRepo = createdNewRepo,
            skippedNoChanges = false,
            dataHash = local.dataHash,
        )
    }

    fun pullCloudSyncV2(
        context: Context,
        rawToken: String,
        rawRepoInput: String,
        rawBranch: String,
        mode: String, // "merge" | "replace"
        includeWorkspaces: Boolean,
        includeMemory: Boolean,
        includeHistory: Boolean,
        useProxy: Boolean,
        onStep: (String) -> Unit = {},
    ): NativeCloudPullOutcome {
        var effectiveToken = resolveEffectiveToken(context, rawToken, useProxy, forceRefresh = false)
        if (effectiveToken.isEmpty()) {
            return NativeCloudPullOutcome(false, "请先填写 GitHub Token 或通过 8 位授权码登录")
        }
        val (owner, repoName) = resolveOwnerAndRepo(context, effectiveToken, rawRepoInput, useProxy).getOrElse {
            return NativeCloudPullOutcome(false, it.message ?: "仓库名无效")
        }
        effectiveToken = resolveEffectiveToken(context, effectiveToken, useProxy, forceRefresh = false)
        val repoUrl = "https://github.com/$owner/$repoName"

        onStep("正在连接云同步仓库 $owner/$repoName ...")
        val repoApiUrl = "$API_BASE/repos/${URLEncoder.encode(owner, "UTF-8")}/${URLEncoder.encode(repoName, "UTF-8")}"
        var repoRes = httpReq(repoApiUrl, "GET", githubHeaders(effectiveToken), null, useProxy)
        var attemptedRefresh = false
        if (repoRes.code == 401 && NativeGitHubDirectPublisherEngine.hasRefreshCredentials(context, effectiveToken)) {
            attemptedRefresh = true
            onStep("检测到令牌过期，正在自动续期 GitHub 登录...")
            val refreshed = resolveEffectiveToken(context, effectiveToken, useProxy, forceRefresh = true)
            if (refreshed.isNotBlank() && refreshed != effectiveToken) {
                effectiveToken = refreshed
                repoRes = httpReq(repoApiUrl, "GET", githubHeaders(effectiveToken), null, useProxy)
            }
        }
        if (repoRes.code == 401) {
            return NativeCloudPullOutcome(false, tokenInvalidMessage(attemptedRefresh))
        }
        if (repoRes.code == 404) {
            return NativeCloudPullOutcome(false, "未找到云同步仓库 $owner/$repoName，请先在已有设备执行一次推送")
        }
        if (repoRes.code !in 200..299) {
            return NativeCloudPullOutcome(false, "读取仓库失败 (HTTP ${repoRes.code})")
        }
        val repoMeta = JSONObject(repoRes.body)
        val branch = rawBranch.trim().ifBlank { repoMeta.optString("default_branch", "main") }

        onStep("正在下载云端同步文件...")
        val manifestRaw = readRepoFileUtf8(effectiveToken, owner, repoName, branch, PATH_MANIFEST, useProxy)
        val wsRaw = readRepoFileUtf8(effectiveToken, owner, repoName, branch, PATH_WORKSPACES, useProxy)
        val memRaw = readRepoFileUtf8(effectiveToken, owner, repoName, branch, PATH_MEMORY, useProxy)
        val histRaw = readRepoFileUtf8(effectiveToken, owner, repoName, branch, PATH_HISTORY, useProxy)

        // Fallback for legacy single-file cloudstream-forge-backup.json
        if (manifestRaw.isNullOrBlank() && wsRaw.isNullOrBlank() && memRaw.isNullOrBlank() && histRaw.isNullOrBlank()) {
            val legacyRaw = readRepoFileUtf8(effectiveToken, owner, repoName, branch, LEGACY_BACKUP_PATH, useProxy)
            if (legacyRaw.isNullOrBlank()) {
                return NativeCloudPullOutcome(false, "仓库 $owner/$repoName 中未找到同步文件，请先推送备份")
            }
            val parsedLegacy = JSONObject(legacyRaw)
            val outcome = NativeStore.applyUnifiedRestoreBundle(
                context = context,
                mode = mode,
                workspacesArray = if (includeWorkspaces) parsedLegacy.optJSONArray("workspaces") else null,
                memoryArray = if (includeMemory) NativeStore.extractMemoryArrayFromJsonObject(parsedLegacy) else null,
                historyArray = if (includeHistory) parsedLegacy.optJSONArray("watchHistory") else null,
                tagColorObj = if (includeHistory) parsedLegacy.optJSONObject("tagColorMap") else null,
            )
            if (!outcome.ok) return NativeCloudPullOutcome(false, outcome.message)
            NativeStore.saveGitHubSyncConfig(context, effectiveToken, "$owner/$repoName", branch)
            NativeStore.updateCloudSyncSuccessMeta(context, "$owner/$repoName", branch)
            return NativeCloudPullOutcome(
                ok = true,
                message = "已从兼容旧版云备份恢复：${outcome.message}",
                repoUrl = repoUrl,
                owner = owner,
                repoName = repoName,
                branch = branch,
                snapshot = outcome.snapshot,
            )
        }

        val manifest = try {
            if (!manifestRaw.isNullOrBlank()) JSONObject(manifestRaw) else JSONObject()
        } catch (_: Throwable) {
            JSONObject()
        }
        val activeGhName = manifest.optString("activeWorkspaceGithubRepoName", "").trim().ifBlank {
            try {
                if (!wsRaw.isNullOrBlank()) JSONObject(wsRaw).optString("activeWorkspaceGithubRepoName", "") else ""
            } catch (_: Throwable) {
                ""
            }
        }
        val wsArr = if (includeWorkspaces && !wsRaw.isNullOrBlank()) {
            try {
                val obj = JSONObject(wsRaw)
                obj.optJSONArray("workspaces") ?: JSONArray()
            } catch (_: Throwable) {
                null
            }
        } else null
        val memArr = if (includeMemory && !memRaw.isNullOrBlank()) {
            try {
                val t = memRaw.trim()
                if (t.startsWith("[")) JSONArray(t) else NativeStore.extractMemoryArrayFromJsonObject(JSONObject(t))
            } catch (_: Throwable) {
                null
            }
        } else null
        val histArr = if (includeHistory && !histRaw.isNullOrBlank()) {
            try {
                val t = histRaw.trim()
                if (t.startsWith("[")) JSONArray(t) else (JSONObject(t).optJSONArray("items") ?: JSONObject(t).optJSONArray("history"))
            } catch (_: Throwable) {
                null
            }
        } else null
        val tagColorObj = if (includeHistory) manifest.optJSONObject("tagColorMap") else null

        onStep("正在按${if (mode == "replace") "完全覆盖" else "智能合并"}模式写入本机数据...")
        val outcome = NativeStore.applyUnifiedRestoreBundle(
            context = context,
            mode = mode,
            workspacesArray = wsArr,
            activeWorkspaceGithubRepoName = activeGhName,
            memoryArray = memArr,
            historyArray = histArr,
            tagColorObj = tagColorObj,
        )
        if (!outcome.ok) {
            return NativeCloudPullOutcome(false, outcome.message)
        }
        NativeStore.saveGitHubSyncConfig(context, effectiveToken, "$owner/$repoName", branch)
        NativeStore.setCloudSyncPrivatePref(context, repoMeta.optBoolean("private", true))
        NativeStore.updateCloudSyncSuccessMeta(context, "$owner/$repoName", branch)
        return NativeCloudPullOutcome(
            ok = true,
            message = outcome.message,
            repoUrl = repoUrl,
            owner = owner,
            repoName = repoName,
            branch = branch,
            deviceLabel = manifest.optString("deviceLabel", ""),
            syncedAt = manifest.optString("syncedAt", ""),
            snapshot = outcome.snapshot,
        )
    }
}

// =============================================================================
// 3. Unified Backup & Restore Parser (JSON Full / Memory / History / Single-WS + Legacy ZIP)
// =============================================================================

data class NativeBackupRepoPreview(
    val key: String,
    val label: String,
    val category: String,
    val githubRepoName: String,
    val siteCount: Int,
)

sealed class NativeParsedBackupState {
    data class FullOrSelective(
        val formatLabel: String,
        val exportedAt: String,
        val activeWorkspaceGithubRepoName: String,
        val repoPreviews: List<NativeBackupRepoPreview>,
        val workspacesArray: JSONArray,
        val memoryArray: JSONArray?,
        val historyArray: JSONArray?,
        val tagColorObj: JSONObject?,
        val favoritesArray: JSONArray?,
        val proxyObj: JSONObject?,
        val playerPrefsObj: JSONObject?,
        val warnings: List<String>,
    ) : NativeParsedBackupState()

    data class MemoryOnly(
        val exportedAt: String,
        val memoryArray: JSONArray,
        val warnings: List<String>,
    ) : NativeParsedBackupState()

    data class HistoryOnly(
        val exportedAt: String,
        val historyArray: JSONArray,
        val tagColorObj: JSONObject?,
        val warnings: List<String>,
    ) : NativeParsedBackupState()

    data class LegacyRepoZip(
        val fileName: String,
        val parsedRepo: NativeParsedRepoImport,
    ) : NativeParsedBackupState()
}

object NativeUnifiedBackupParserEngine {

    fun parseBytes(fileName: String, bytes: ByteArray): Result<NativeParsedBackupState> {
        if (bytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("所选备份文件内容为空"))
        }
        val isZip = fileName.lowercase(Locale.US).endsWith(".zip") ||
            (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte())
        if (isZip) {
            if (bytes.size > 25 * 1024 * 1024) {
                return Result.failure(IllegalArgumentException("压缩包超过 25MB 大小限制"))
            }
            val parsedZip = NativeRepoZipImporterEngine.parseRepositoryZipBytes(bytes)
            return parsedZip.map { NativeParsedBackupState.LegacyRepoZip(fileName, it) }
        }
        if (bytes.size > 15 * 1024 * 1024) {
            return Result.failure(IllegalArgumentException("JSON 备份超过 15MB 大小限制"))
        }
        val text = String(bytes, Charsets.UTF_8)
        return parseJsonText(text)
    }

    fun parseJsonText(rawText: String): Result<NativeParsedBackupState> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("备份内容为空"))
        }
        return try {
            val warnings = ArrayList<String>()
            // Case A: Raw Array -> memory-only or history-only
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                if (arr.length() == 0) {
                    return Result.failure(IllegalArgumentException("JSON 数组为空"))
                }
                val first = arr.optJSONObject(0) ?: return Result.failure(IllegalArgumentException("无效的备份数组格式"))
                return if (first.has("title") && (first.has("currentTimeSeconds") || first.has("progressRatio") || first.has("streamUrl"))) {
                    warnings.add("已识别为观看历史数组备份，仅恢复观看历史。")
                    Result.success(NativeParsedBackupState.HistoryOnly("", arr, null, warnings))
                } else {
                    warnings.add("已识别为站点记忆库备份，仅恢复记忆规则。")
                    Result.success(NativeParsedBackupState.MemoryOnly("", arr, warnings))
                }
            }

            if (!trimmed.startsWith("{")) {
                return Result.failure(IllegalArgumentException("文件内容不是有效的 JSON 备份格式（仓库包请选 .zip）"))
            }
            val root = JSONObject(trimmed)
            val exportedAt = root.optString("exportedAt", "")

            // Case B: Full / Selective Backup / Snapshot (workspaces array)
            if (root.has("workspaces") && root.optJSONArray("workspaces") != null) {
                val rawWs = root.optJSONArray("workspaces") ?: JSONArray()
                val validWsArr = JSONArray()
                val previews = ArrayList<NativeBackupRepoPreview>()
                var skippedEmpty = 0
                for (i in 0 until rawWs.length()) {
                    val wsObj = rawWs.optJSONObject(i) ?: continue
                    val sites = wsObj.optJSONArray("sites") ?: JSONArray()
                    if (sites.length() == 0) {
                        skippedEmpty++
                        continue
                    }
                    val gh = wsObj.optString("githubRepoName", "").trim()
                    val wsId = wsObj.optString("id", "").trim()
                    val lbl = wsObj.optString("label", "仓库 ${validWsArr.length() + 1}").trim()
                    val cat = wsObj.optString("category", "综合影视").ifBlank { "综合影视" }
                    val key = gh.ifBlank { wsId.ifBlank { lbl } }
                    validWsArr.put(wsObj)
                    previews.add(NativeBackupRepoPreview(key, lbl, cat, gh, sites.length()))
                }
                if (skippedEmpty > 0) {
                    warnings.add("已跳过 $skippedEmpty 个空仓库条目")
                }
                val memArr = NativeStore.extractMemoryArrayFromJsonObject(root)
                val histArr = root.optJSONArray("watchHistory") ?: root.optJSONArray("history") ?: root.optJSONArray("items")
                val tagObj = root.optJSONObject("tagColorMap") ?: root.optJSONObject("watchHistoryTagColors")
                val favArr = root.optJSONArray("favorites") ?: root.optJSONArray("nativeFavorites")
                val proxyObj = root.optJSONObject("proxyConfig") ?: root.optJSONObject("proxy")
                val prefsObj = root.optJSONObject("playerPrefs") ?: root.optJSONObject("nativePlayerPrefs")

                if (validWsArr.length() == 0 && (memArr?.length() ?: 0) == 0 && (histArr?.length() ?: 0) == 0 && (favArr?.length() ?: 0) == 0 && proxyObj == null && prefsObj == null) {
                    return Result.failure(IllegalArgumentException("备份中未包含有效仓库或数据模块"))
                }
                val formatLabel = when (root.optString("format", "")) {
                    "selective-backup" -> "模块化选择备份"
                    "full-backup" -> "完整统一备份 (v2)"
                    else -> "工作区备份 JSON"
                }
                return Result.success(
                    NativeParsedBackupState.FullOrSelective(
                        formatLabel = formatLabel,
                        exportedAt = exportedAt,
                        activeWorkspaceGithubRepoName = root.optString("activeWorkspaceGithubRepoName", ""),
                        repoPreviews = previews,
                        workspacesArray = validWsArr,
                        memoryArray = memArr,
                        historyArray = histArr,
                        tagColorObj = tagObj,
                        favoritesArray = favArr,
                        proxyObj = proxyObj,
                        playerPrefsObj = prefsObj,
                        warnings = warnings,
                    )
                )
            }

            // Case C: Legacy single workspace-backup.json
            if (root.optJSONObject("workspace") != null) {
                val wsObj = root.optJSONObject("workspace")!!
                val sites = wsObj.optJSONArray("sites") ?: JSONArray()
                if (sites.length() == 0) {
                    return Result.failure(IllegalArgumentException("单仓库备份中未包含有效站点"))
                }
                val gh = wsObj.optString("githubRepoName", "").trim()
                val lbl = wsObj.optString("label", "单库备份").trim()
                val cat = wsObj.optString("category", "综合影视").ifBlank { "综合影视" }
                val key = gh.ifBlank { lbl }
                warnings.add("已识别为旧版单仓库备份文件。")
                return Result.success(
                    NativeParsedBackupState.FullOrSelective(
                        formatLabel = "单仓库备份 (Legacy)",
                        exportedAt = exportedAt,
                        activeWorkspaceGithubRepoName = gh,
                        repoPreviews = listOf(NativeBackupRepoPreview(key, lbl, cat, gh, sites.length())),
                        workspacesArray = JSONArray().apply { put(wsObj) },
                        memoryArray = null,
                        historyArray = null,
                        tagColorObj = null,
                        favoritesArray = null,
                        proxyObj = null,
                        playerPrefsObj = null,
                        warnings = warnings,
                    )
                )
            }

            val memArr = NativeStore.extractMemoryArrayFromJsonObject(root)
            val histArr = root.optJSONArray("watchHistory") ?: root.optJSONArray("history") ?: root.optJSONArray("items")
            val favArr = root.optJSONArray("favorites") ?: root.optJSONArray("nativeFavorites")
            val proxyObj = root.optJSONObject("proxyConfig") ?: root.optJSONObject("proxy")
            val prefsObj = root.optJSONObject("playerPrefs") ?: root.optJSONObject("nativePlayerPrefs")
            val tagObj = root.optJSONObject("tagColorMap") ?: root.optJSONObject("watchHistoryTagColors")

            // Case D: Pure memory-only bundle (no history/favorites/proxy/prefs alongside it)
            if (memArr != null && memArr.length() > 0 && (histArr?.length() ?: 0) == 0 && (favArr?.length() ?: 0) == 0 && proxyObj == null && prefsObj == null) {
                warnings.add("已识别为网站记忆库备份，仅恢复记忆规则（不影响仓库）。")
                return Result.success(NativeParsedBackupState.MemoryOnly(exportedAt, memArr, warnings))
            }

            // Case E: Pure watch history bundle
            if (histArr != null && histArr.length() > 0 && (memArr?.length() ?: 0) == 0 && (favArr?.length() ?: 0) == 0 && proxyObj == null && prefsObj == null) {
                warnings.add("已识别为观看历史独立备份。")
                return Result.success(
                    NativeParsedBackupState.HistoryOnly(
                        exportedAt = exportedAt,
                        historyArray = histArr,
                        tagColorObj = tagObj,
                        warnings = warnings,
                    )
                )
            }

            // Case F: Selective backup without workspaces array (memory + history/favorites/proxy/prefs)
            if ((memArr?.length() ?: 0) > 0 || (histArr?.length() ?: 0) > 0 || (favArr?.length() ?: 0) > 0 || proxyObj != null || prefsObj != null) {
                return Result.success(
                    NativeParsedBackupState.FullOrSelective(
                        formatLabel = "模块化选择备份",
                        exportedAt = exportedAt,
                        activeWorkspaceGithubRepoName = "",
                        repoPreviews = emptyList(),
                        workspacesArray = JSONArray(),
                        memoryArray = memArr,
                        historyArray = histArr,
                        tagColorObj = tagObj,
                        favoritesArray = favArr,
                        proxyObj = proxyObj,
                        playerPrefsObj = prefsObj,
                        warnings = warnings,
                    )
                )
            }

            Result.failure(IllegalArgumentException("未识别的备份格式，请选择统一备份 .json 或旧版仓库 .zip"))
        } catch (t: Throwable) {
            Result.failure(IllegalArgumentException("解析备份失败：${t.message ?: t.javaClass.simpleName}"))
        }
    }
}
