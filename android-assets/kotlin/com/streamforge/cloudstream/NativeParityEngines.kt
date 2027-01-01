package com.streamforge.cloudstream

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-parity native Android engines for the remaining 5 Web modules (Phase 34 · Items 1–5):
 * - Item 1: NativeSeriesCatalogEngine (exact port of seriesTemplate.ts + seriesCatalogCache.ts)
 * - Item 2: NativeVideoSpecsAndProfileEngine (exact port of videoSpecs.ts + streamLinkProfile.ts + streamContainer.ts)
 * - Item 3: NativeExternalPlayerEngine (exact port of externalPlayer.ts + NativeBrowserPlugin external launcher)
 * - Item 4: NativeRepoZipImporterEngine (exact port of repoImporter.ts + multi-format URL/JSON/M3U/ZIP parser)
 * - Item 5: NativeSilentSniffAndAdblockEngine (exact port of silentSniffTemplate.ts + adblockBypass.ts)
 *
 * Strict Kotlin 1.9.22 / API 24+ safe (no java.time, no java.util.Base64, zero extra Gradle deps).
 */

// =============================================================================
// ITEM 1: Series Episode Crawler, Multi-Template Extractor & 60-Series LRU Cache
// =============================================================================

data class NativeSeriesEpisodeItem(
    val label: String,
    val rawLabel: String = "",
    val url: String,
    val episodeNumber: Int? = null,
    val isSpecial: Boolean = false,
    val isPreview: Boolean = false,
)

data class NativeSeriesSourceGroup(
    val id: String,
    val label: String,
    val episodes: List<NativeSeriesEpisodeItem>,
)

data class NativeSeriesCatalog(
    val sourceCount: Int,
    val totalEpisodes: Int,
    val isSeries: Boolean,
    val template: String, // "maccms" | "dooplay" | "json-api" | "generic"
    val sources: List<NativeSeriesSourceGroup>,
    val activeSourceId: String,
    val activeEpisodeUrl: String,
)

object NativeSeriesCatalogEngine {
    private const val PREFS_SERIES = "streamforge_series_catalogs_v1"
    private const val KEY_ENTRIES = "entries_json"
    private const val MAX_CACHED_SERIES = 60
    private const val MAX_SOURCES = 16
    private const val MAX_EPISODES_PER_SOURCE = 240

    private val PREVIEW_RE = Regex("预告|花絮|抢先|先导|pv|teaser|trailer|promo|preview|特辑", RegexOption.IGNORE_CASE)
    private val SPECIAL_RE = Regex("\\b(?:ova|oad|sp|special|extra|nced|ncop|menu)\\b|番外|特别篇|彩蛋|特典", RegexOption.IGNORE_CASE)
    private val EPISODE_HINT_RE = Regex(
        "第\\s*\\d+\\s*[集话話期回部]|(?:^|[\\s_\\-\\[（(])(?:ep?|s\\d+e)\\s*0*\\d{1,4}(?:$|[\\s_\\-\\]）)])|^\\s*0*\\d{1,4}\\s*(?:集|话|話|期|回|完|全|end)?\\s*$",
        RegexOption.IGNORE_CASE,
    )
    private val SKIP_LINK_TEXT_RE = Regex("^(?:首页|主页|返回|上一页|下一页|展开|收起|更多|全部|播放|立即播放|下载|分享|收藏|报错|留言|评论|登录|注册|排序|正序|倒序|切换)$")
    private val SKIP_LINK_HREF_RE = Regex(
        "^(?:#|javascript:|mailto:|tel:|data:)|/(?:login|register|signup|download|comment|share|user|search|tag|actor|director)(?:/|\\?|$)",
        RegexOption.IGNORE_CASE,
    )
    private val PAGINATION_URL_RE = Regex("(?:[?&](?:page|paged|pg)=\\d+|/page/\\d+(?:/|$))", RegexOption.IGNORE_CASE)
    private val PAGINATION_TEXT_RE = Regex("^(?:上一页|下一页|首页|末页|尾页|prev|previous|next|first|last|\\.{2,}|…)$", RegexOption.IGNORE_CASE)
    private val PLAY_URL_RE = Regex("/(?:vodplay|vod/play|player|play|episode|ep|watch)/|\\?(?:.*&)?(?:ep|episode|e|p|num)=\\d+", RegexOption.IGNORE_CASE)

    private fun cleanText(raw: String?): String = (raw ?: "").replace(Regex("\\s+"), " ").trim()

    private fun stripHtmlTags(raw: String): String =
        cleanText(
            raw.replace(Regex("<[^>]+>"), " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
        )

    private fun resolveHttpUrl(href: String, baseUrl: String): String? {
        val trimmed = href.trim()
        if (trimmed.isEmpty() || SKIP_LINK_HREF_RE.containsMatchIn(trimmed)) return null
        return try {
            val resolved = URL(URL(baseUrl), trimmed)
            val proto = resolved.protocol.lowercase(Locale.US)
            if (proto != "http" && proto != "https") return null
            val full = resolved.toString()
            val hashIdx = full.indexOf('#')
            if (hashIdx >= 0) full.substring(0, hashIdx) else full
        } catch (_: Throwable) {
            null
        }
    }

    fun normalizeComparableEpisodeUrl(raw: String?): String {
        val t = (raw ?: "").trim()
        if (t.isEmpty()) return ""
        return try {
            val u = URL(t)
            val full = u.toString()
            val hashIdx = full.indexOf('#')
            val noHash = if (hashIdx >= 0) full.substring(0, hashIdx) else full
            noHash.trimEnd('/')
        } catch (_: Throwable) {
            t.trimEnd('/')
        }
    }

    fun isPreviewOrSpecialLabel(label: String): Pair<Boolean, Boolean> {
        val t = cleanText(label)
        return PREVIEW_RE.containsMatchIn(t) to SPECIAL_RE.containsMatchIn(t)
    }

    fun extractEpisodeNumber(label: String): Int? {
        val t = cleanText(label)
        if (t.isEmpty()) return null
        Regex("\\bs\\d{1,2}\\s*e0*(\\d{1,4})\\b", RegexOption.IGNORE_CASE).find(t)?.let {
            return it.groupValues[1].toIntOrNull()
        }
        Regex("第\\s*0*(\\d{1,4})\\s*[集话話期回]").find(t)?.let {
            return it.groupValues[1].toIntOrNull()
        }
        Regex("\\bep?\\.?\\s*0*(\\d{1,4})\\b", RegexOption.IGNORE_CASE).find(t)?.let {
            return it.groupValues[1].toIntOrNull()
        }
        Regex("^0*(\\d{1,4})(?:\\s*(?:集|话|話|期|回|完|end))?$", RegexOption.IGNORE_CASE).find(t)?.let {
            return it.groupValues[1].toIntOrNull()
        }
        return null
    }

    fun normalizeEpisodeLabel(raw: String, fallbackIndex: Int): String {
        val t = cleanText(raw)
            .replace(Regex("\\s*(?:更新至|已完结|新|热|VIP|HD|BD|4K)\\s*$", RegexOption.IGNORE_CASE), "")
            .trim()
        if (t.isEmpty()) return (fallbackIndex + 1).toString().padStart(2, '0')
        Regex("s(\\d{1,2})\\s*e0*(\\d{1,4})", RegexOption.IGNORE_CASE).find(t)?.let { m ->
            val s = m.groupValues[1].toIntOrNull() ?: 1
            val e = m.groupValues[2].toIntOrNull() ?: (fallbackIndex + 1)
            return "S${s}E${e.toString().padStart(2, '0')}"
        }
        Regex("^第\\s*0*(\\d{1,4})\\s*[集话話期回]$").find(t)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: (fallbackIndex + 1)
            return if (n < 10) "0$n" else n.toString()
        }
        Regex("^ep?\\.?\\s*0*(\\d{1,4})$", RegexOption.IGNORE_CASE).find(t)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: (fallbackIndex + 1)
            return if (n < 10) "0$n" else n.toString()
        }
        Regex("^0*(\\d{1,4})$").find(t)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: (fallbackIndex + 1)
            return if (n < 10) "0$n" else n.toString()
        }
        return if (t.length > 14) "${t.take(12)}…" else t
    }

    fun formatEpisodeBadgeLabel(label: String?): String {
        val t = cleanText(label)
        if (t.isEmpty()) return ""
        Regex("^s(\\d{1,2})\\s*e0*(\\d{1,4})$", RegexOption.IGNORE_CASE).find(t)?.let { m ->
            val s = m.groupValues[1].toIntOrNull() ?: 1
            val e = m.groupValues[2].toIntOrNull() ?: 1
            return "S${s}E${e.toString().padStart(2, '0')}"
        }
        Regex("^第\\s*0*(\\d{1,4})\\s*[集话話期回]$").find(t)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: 1
            return "EP${if (n < 10) "0$n" else n}"
        }
        Regex("^ep?\\.?\\s*0*(\\d{1,4})$", RegexOption.IGNORE_CASE).find(t)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: 1
            return "EP${if (n < 10) "0$n" else n}"
        }
        Regex("^0*(\\d{1,4})$").find(t)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: 1
            return "EP${if (n < 10) "0$n" else n}"
        }
        return t
    }

    private fun cleanSourceLabel(raw: String, fallbackIdx: Int): String {
        val t = cleanText(raw)
            .replace(Regex("[\\s(（]*\\d+\\s*[)）]*\\s*$"), "")
            .replace(Regex("^[•·\\-–—|]+\\s*"), "")
            .replace(Regex("\\s*(?:正序|倒序|切换|展开|全部).*$"), "")
            .trim()
        return if (t.isEmpty() || t.length > 26) "线路 ${fallbackIdx + 1}" else t
    }

    private fun makeSourceId(label: String, idx: Int): String {
        val slug = label.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9\\u4e00-\\u9fa5]+"), "-")
            .trim('-')
            .take(24)
        return "src-${idx + 1}${if (slug.isNotEmpty()) "-$slug" else ""}"
    }

    private fun dedupeEpisodes(raw: List<NativeSeriesEpisodeItem>): List<NativeSeriesEpisodeItem> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<NativeSeriesEpisodeItem>()
        for (ep in raw) {
            if (ep.url.isEmpty() || !seen.add(ep.url)) continue
            out.add(ep)
            if (out.size >= MAX_EPISODES_PER_SOURCE) break
        }
        return out
    }

    private fun parseAnchorsFromHtmlFragment(
        fragment: String,
        detailUrl: String,
        origin: String,
        requireSameOrigin: Boolean = true,
    ): List<NativeSeriesEpisodeItem> {
        val out = ArrayList<NativeSeriesEpisodeItem>()
        val anchorRe = Regex("<a\\b([^>]*)>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val hrefRe = Regex("\\bhref\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE)
        val titleRe = Regex("\\btitle\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE)
        for (m in anchorRe.findAll(fragment)) {
            if (out.size >= MAX_EPISODES_PER_SOURCE) break
            val attrs = m.groupValues[1]
            val innerText = stripHtmlTags(m.groupValues[2])
            val hrefM = hrefRe.find(attrs) ?: continue
            val href = (hrefM.groupValues[1].ifEmpty { hrefM.groupValues[2].ifEmpty { hrefM.groupValues[3] } }).trim()
            val resolved = resolveHttpUrl(href, detailUrl) ?: continue
            if (requireSameOrigin && !resolved.startsWith(origin, ignoreCase = true)) continue
            val titleAttr = titleRe.find(attrs)?.let { tm -> tm.groupValues[1].ifEmpty { tm.groupValues[2] } } ?: ""
            val rawLabel = cleanText(if (innerText.isEmpty() && titleAttr.isNotEmpty()) titleAttr else innerText)
            if (rawLabel.isEmpty() || SKIP_LINK_TEXT_RE.matches(rawLabel)) continue
            if (rawLabel.length > 36 && !EPISODE_HINT_RE.containsMatchIn(rawLabel)) continue
            val (isPreview, isSpecial) = isPreviewOrSpecialLabel(rawLabel)
            val norm = normalizeEpisodeLabel(rawLabel, out.size)
            out.add(
                NativeSeriesEpisodeItem(
                    label = norm,
                    rawLabel = if (rawLabel != norm) rawLabel else "",
                    url = resolved,
                    episodeNumber = extractEpisodeNumber(rawLabel),
                    isSpecial = isSpecial,
                    isPreview = isPreview,
                )
            )
        }
        return dedupeEpisodes(out)
    }

    private fun extractElementBlocksByClassOrId(html: String, classPatterns: List<String>): List<String> {
        val out = ArrayList<String>()
        val combined = classPatterns.joinToString("|") { Regex.escape(it) }
        val openRe = Regex(
            "<(ul|ol|div|section)\\b[^>]*(?:class|id)\\s*=\\s*[\"'][^\"']*(?:$combined)[^\"']*[\"'][^>]*>",
            RegexOption.IGNORE_CASE,
        )
        for (m in openRe.findAll(html)) {
            val tag = m.groupValues[1].lowercase(Locale.US)
            val start = m.range.first
            val end = findBalancedTagEnd(html, m.range.last + 1, tag)
            if (end > start) {
                out.add(html.substring(start, min(end, start + 65_000)))
                if (out.size >= 32) break
            }
        }
        return out
    }

    private fun findBalancedTagEnd(html: String, afterOpenIdx: Int, tag: String): Int {
        val tokenRe = Regex("<(/?)$tag\\b[^>]*>", RegexOption.IGNORE_CASE)
        var depth = 1
        val limit = min(html.length, afterOpenIdx + 80_000)
        for (m in tokenRe.findAll(html.substring(afterOpenIdx, limit))) {
            val isClose = m.groupValues[1] == "/"
            val full = m.value
            if (!isClose && full.endsWith("/>")) continue
            depth += if (isClose) -1 else 1
            if (depth <= 0) {
                return afterOpenIdx + m.range.last + 1
            }
        }
        return min(html.length, afterOpenIdx + 12_000)
    }

    private fun buildCatalog(
        rawSources: List<Pair<String, List<NativeSeriesEpisodeItem>>>,
        template: String,
        detailUrl: String,
    ): NativeSeriesCatalog? {
        val seenSig = HashSet<String>()
        val sources = ArrayList<NativeSeriesSourceGroup>()
        for ((rawLabel, rawEps) in rawSources) {
            val eps = dedupeEpisodes(rawEps)
            if (eps.isEmpty()) continue
            val sig = "${eps.first().url}|${eps.last().url}|${eps.size}"
            if (!seenSig.add(sig)) continue
            val label = cleanSourceLabel(rawLabel, sources.size)
            sources.add(NativeSeriesSourceGroup(makeSourceId(label, sources.size), label, eps))
            if (sources.size >= MAX_SOURCES) break
        }
        if (sources.isEmpty()) return null
        val maxEpInOne = sources.maxOf { it.episodes.size }
        val uniqueUrls = HashSet<String>()
        sources.forEach { s -> s.episodes.forEach { uniqueUrls.add(it.url) } }
        val isSeries = maxEpInOne >= 2 || (sources.size >= 2 && uniqueUrls.size >= 2)
        if (!isSeries) return null

        var activeSourceId = sources.first().id
        var activeEpisodeUrl = sources.first().episodes.first().url
        val target = normalizeComparableEpisodeUrl(detailUrl)
        outer@ for (src in sources) {
            for (ep in src.episodes) {
                if (normalizeComparableEpisodeUrl(ep.url) == target) {
                    activeSourceId = src.id
                    activeEpisodeUrl = ep.url
                    break@outer
                }
            }
        }
        return NativeSeriesCatalog(
            sourceCount = sources.size,
            totalEpisodes = maxEpInOne,
            isSeries = isSeries,
            template = template,
            sources = sources,
            activeSourceId = activeSourceId,
            activeEpisodeUrl = activeEpisodeUrl,
        )
    }

    private fun extractMacCmsPaired(html: String, detailUrl: String, origin: String): List<Pair<String, List<NativeSeriesEpisodeItem>>> {
        val tabLabels = ArrayList<String>()
        val tabRe = Regex(
            "<(?:div|a|li|span|button)\\b[^>]*class\\s*=\\s*[\"'][^\"']*(?:module-tab-item|hl-tabs|anthology-tab|fed-tabs-btn|playlist-tab|play-tab|source-tabs)[^\"']*[\"'][^>]*>(.*?)</(?:div|a|li|span|button)>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        for (m in tabRe.findAll(html)) {
            val txt = stripHtmlTags(m.groupValues[1])
            if (txt.isNotEmpty() && txt.length <= 28) tabLabels.add(txt)
            if (tabLabels.size >= MAX_SOURCES) break
        }
        val listBlocks = extractElementBlocksByClassOrId(
            html,
            listOf(
                "module-play-list-content",
                "hl-plays-list",
                "anthology-list-play",
                "stui-content__playlist",
                "myui-content__list",
                "fed-play-item",
                "playlist-content",
                "playlist-list",
                "play-list",
            ),
        )
        val out = ArrayList<Pair<String, List<NativeSeriesEpisodeItem>>>()
        listBlocks.forEachIndexed { idx, block ->
            val eps = parseAnchorsFromHtmlFragment(block, detailUrl, origin, requireSameOrigin = true)
            if (eps.isNotEmpty()) {
                val label = tabLabels.getOrNull(idx) ?: "线路 ${idx + 1}"
                out.add(label to eps)
            }
        }
        return out
    }

    private fun extractDooPlaySeries(html: String, detailUrl: String, origin: String): List<Pair<String, List<NativeSeriesEpisodeItem>>> {
        val blocks = extractElementBlocksByClassOrId(html, listOf("se-c", "episodios"))
        val out = ArrayList<Pair<String, List<NativeSeriesEpisodeItem>>>()
        blocks.forEachIndexed { idx, block ->
            val eps = parseAnchorsFromHtmlFragment(block, detailUrl, origin, requireSameOrigin = true)
            if (eps.isNotEmpty()) {
                val seasonNum = Regex("class\\s*=\\s*[\"'][^\"']*se-t[^\"']*[\"'][^>]*>(.*?)</", RegexOption.IGNORE_CASE)
                    .find(block)?.let { stripHtmlTags(it.groupValues[1]) } ?: ""
                val label = if (seasonNum.isNotEmpty()) "第${seasonNum}季" else "季 ${idx + 1}"
                out.add(label to eps)
            }
        }
        return out
    }

    private fun extractRawMacCmsPlayFields(html: String, detailUrl: String): List<Pair<String, List<NativeSeriesEpisodeItem>>> {
        val fromMatch = Regex("[\"']?vod_play_from[\"']?\\s*[:=]\\s*[\"']([^\"']{1,400})[\"']", RegexOption.IGNORE_CASE).find(html)
        val urlMatch = Regex("[\"']?vod_play_url[\"']?\\s*[:=]\\s*[\"']([^\"']{8,24000})[\"']", RegexOption.IGNORE_CASE).find(html)
            ?: return emptyList()
        val fromNames = (fromMatch?.groupValues?.get(1) ?: "").split("$$$").map { cleanText(it) }.filter { it.isNotEmpty() }
        val urlGroups = urlMatch.groupValues[1].split("$$$")
        val out = ArrayList<Pair<String, List<NativeSeriesEpisodeItem>>>()
        urlGroups.forEachIndexed { idx, rawGroup ->
            val eps = ArrayList<NativeSeriesEpisodeItem>()
            for (seg in rawGroup.split('#')) {
                val parts = seg.split('$')
                val rawLabel = if (parts.size >= 2) parts[0] else "第${eps.size + 1}集"
                val rawLink = (if (parts.size >= 2) parts.drop(1).joinToString("$") else parts[0]).trim()
                val resolved = resolveHttpUrl(rawLink, detailUrl) ?: continue
                val (isPreview, isSpecial) = isPreviewOrSpecialLabel(rawLabel)
                val norm = normalizeEpisodeLabel(rawLabel, eps.size)
                eps.add(
                    NativeSeriesEpisodeItem(
                        label = norm,
                        rawLabel = if (rawLabel != norm) cleanText(rawLabel) else "",
                        url = resolved,
                        episodeNumber = extractEpisodeNumber(rawLabel),
                        isSpecial = isSpecial,
                        isPreview = isPreview,
                    )
                )
            }
            if (eps.isNotEmpty()) {
                out.add((fromNames.getOrNull(idx) ?: "线路 ${idx + 1}") to eps)
            }
        }
        return out
    }

    private fun hasStrictlySequentialEpisodeNumbers(eps: List<NativeSeriesEpisodeItem>): Boolean {
        if (eps.size < 2) return false
        if (eps.any { PAGINATION_URL_RE.containsMatchIn(it.url) }) return false
        if (eps.any { PAGINATION_TEXT_RE.matches(cleanText(it.rawLabel.ifEmpty { it.label })) }) return false
        val nums = eps.map { it.episodeNumber ?: return false }
        var consecutive = 0
        for (i in 1 until nums.size) {
            if (abs(nums[i] - nums[i - 1]) == 1) consecutive++
        }
        return consecutive >= max(1, floor((nums.size - 1) * 0.8).toInt())
    }

    private fun extractGenericEpisodeGroups(html: String, detailUrl: String, origin: String): List<Pair<String, List<NativeSeriesEpisodeItem>>> {
        val candidates = ArrayList<Triple<String, List<NativeSeriesEpisodeItem>, Int>>()
        val listRe = Regex("<(ul|ol)\\b([^>]*)>(.*?)</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val badContainerRe = Regex("(?:nav|header|footer|breadcrumb|pagination|pager|comment|rating|stars|menu)", RegexOption.IGNORE_CASE)
        val macLineRe = Regex("/vodplay/[^/?#]+-(\\d+)-(\\d+)(?:\\.html?)?(?:[?#]|$)", RegexOption.IGNORE_CASE)

        var checked = 0
        for (m in listRe.findAll(html)) {
            if (checked++ >= 160) break
            val attrs = m.groupValues[2]
            if (badContainerRe.containsMatchIn(attrs)) continue
            val inner = m.groupValues[3]
            val eps = parseAnchorsFromHtmlFragment(inner, detailUrl, origin, requireSameOrigin = true)
            if (eps.size < 2) continue
            val isSeq = hasStrictlySequentialEpisodeNumbers(eps)
            val epHintHits = eps.count { e ->
                EPISODE_HINT_RE.containsMatchIn(e.rawLabel.ifEmpty { e.label }) ||
                    e.episodeNumber != null ||
                    PLAY_URL_RE.containsMatchIn(e.url)
            }
            val playPathHits = eps.count { PLAY_URL_RE.containsMatchIn(it.url) }
            val ratio = epHintHits.toDouble() / eps.size.toDouble()
            if (!isSeq && ratio < 0.6 && playPathHits < 2) continue
            if (playPathHits == 0 && eps.all { Regex("^\\d{1,4}$").matches(cleanText(it.rawLabel.ifEmpty { it.label })) } && !isSeq) {
                continue
            }
            if (eps.any { PAGINATION_URL_RE.containsMatchIn(it.url) } && playPathHits == 0) continue

            // Check MacCMS /vodplay/{id}-{line}-{ep} multi-line bucketing
            val lineBuckets = LinkedHashMap<String, MutableList<NativeSeriesEpisodeItem>>()
            var allMac = true
            for (ep in eps) {
                val lm = macLineRe.find(ep.url)
                if (lm == null) {
                    allMac = false
                    break
                }
                lineBuckets.getOrPut(lm.groupValues[1]) { ArrayList() }.add(ep)
            }
            if (allMac && lineBuckets.size >= 2) {
                var idx = 0
                for ((_, list) in lineBuckets) {
                    idx++
                    candidates.add(Triple("线路 $idx", list, list.size + 10))
                }
                continue
            }
            val score = (eps.size * (1.0 + ratio)).roundToInt()
            candidates.add(Triple("线路 ${candidates.size + 1}", eps, score))
        }
        return candidates.sortedByDescending { it.third }.take(MAX_SOURCES).map { it.first to it.second }
    }

    fun extractSeriesCatalogFromHtml(html: String, detailUrl: String): NativeSeriesCatalog? {
        if (html.isBlank() || detailUrl.isBlank()) return null
        val origin = try {
            val u = URL(detailUrl)
            val port = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
            "${u.protocol}://${u.host}$port"
        } catch (_: Throwable) {
            return null
        }
        val mac = extractMacCmsPaired(html, detailUrl, origin)
        if (mac.isNotEmpty()) buildCatalog(mac, "maccms", detailUrl)?.let { return it }

        val doo = extractDooPlaySeries(html, detailUrl, origin)
        if (doo.isNotEmpty()) buildCatalog(doo, "dooplay", detailUrl)?.let { return it }

        val rawMac = extractRawMacCmsPlayFields(html, detailUrl)
        if (rawMac.isNotEmpty()) buildCatalog(rawMac, "maccms", detailUrl)?.let { return it }

        val generic = extractGenericEpisodeGroups(html, detailUrl, origin)
        if (generic.isNotEmpty()) return buildCatalog(generic, "generic", detailUrl)
        return null
    }

    fun buildCatalogFromSimplePlaylist(
        episodes: List<Pair<String, String>>,
        sourceLabel: String = "默认线路",
        activeUrl: String = "",
    ): NativeSeriesCatalog? {
        if (episodes.isEmpty()) return null
        val items = episodes.mapIndexed { idx, (rawName, url) ->
            val clean = cleanText(rawName).ifEmpty { "第${idx + 1}集" }
            val (isPrev, isSpec) = isPreviewOrSpecialLabel(clean)
            val norm = normalizeEpisodeLabel(clean, idx)
            NativeSeriesEpisodeItem(
                label = norm,
                rawLabel = if (clean != norm) clean else "",
                url = url,
                episodeNumber = extractEpisodeNumber(clean),
                isSpecial = isSpec,
                isPreview = isPrev,
            )
        }
        val active = activeUrl.ifBlank { items.first().url }
        return NativeSeriesCatalog(
            sourceCount = 1,
            totalEpisodes = items.size,
            isSeries = items.size >= 2,
            template = "json-api",
            sources = listOf(NativeSeriesSourceGroup("src-1", sourceLabel, items)),
            activeSourceId = "src-1",
            activeEpisodeUrl = active,
        )
    }

    fun matchEpisodeLocation(catalog: NativeSeriesCatalog?, episodeUrl: String?): Pair<Int, Int>? {
        if (catalog == null || episodeUrl.isNullOrBlank()) return null
        val target = normalizeComparableEpisodeUrl(episodeUrl)
        catalog.sources.forEachIndexed { sIdx, src ->
            src.episodes.forEachIndexed { eIdx, ep ->
                if (normalizeComparableEpisodeUrl(ep.url) == target) return sIdx to eIdx
            }
        }
        return null
    }

    fun mergeSeriesCatalogs(
        existing: NativeSeriesCatalog?,
        incoming: NativeSeriesCatalog?,
        activeUrl: String? = null,
    ): NativeSeriesCatalog? {
        if (incoming == null) {
            if (existing == null) return null
            val hit = matchEpisodeLocation(existing, activeUrl)
            return if (hit != null) {
                existing.copy(
                    activeSourceId = existing.sources[hit.first].id,
                    activeEpisodeUrl = existing.sources[hit.first].episodes[hit.second].url,
                )
            } else existing
        }
        if (existing == null) return incoming
        val existingTotal = existing.sources.sumOf { it.episodes.size }
        val incomingTotal = incoming.sources.sumOf { it.episodes.size }
        val chosen = if (incomingTotal >= existingTotal) incoming else existing
        val hit = matchEpisodeLocation(chosen, activeUrl ?: incoming.activeEpisodeUrl) ?: return chosen
        return chosen.copy(
            activeSourceId = chosen.sources[hit.first].id,
            activeEpisodeUrl = chosen.sources[hit.first].episodes[hit.second].url,
        )
    }

    private fun catalogToJson(cat: NativeSeriesCatalog): JSONObject = JSONObject().apply {
        put("sourceCount", cat.sourceCount)
        put("totalEpisodes", cat.totalEpisodes)
        put("isSeries", cat.isSeries)
        put("template", cat.template)
        put("activeSourceId", cat.activeSourceId)
        put("activeEpisodeUrl", cat.activeEpisodeUrl)
        val arr = JSONArray()
        for (src in cat.sources) {
            val epsArr = JSONArray()
            for (ep in src.episodes) {
                epsArr.put(JSONObject().apply {
                    put("label", ep.label)
                    if (ep.rawLabel.isNotEmpty()) put("rawLabel", ep.rawLabel)
                    put("url", ep.url)
                    if (ep.episodeNumber != null) put("episodeNumber", ep.episodeNumber)
                    if (ep.isSpecial) put("isSpecial", true)
                    if (ep.isPreview) put("isPreview", true)
                })
            }
            arr.put(JSONObject().apply {
                put("id", src.id)
                put("label", src.label)
                put("episodes", epsArr)
            })
        }
        put("sources", arr)
    }

    private fun catalogFromJson(obj: JSONObject?): NativeSeriesCatalog? {
        if (obj == null) return null
        val srcArr = obj.optJSONArray("sources") ?: return null
        val sources = ArrayList<NativeSeriesSourceGroup>()
        for (i in 0 until srcArr.length()) {
            val sObj = srcArr.optJSONObject(i) ?: continue
            val epsArr = sObj.optJSONArray("episodes") ?: continue
            val eps = ArrayList<NativeSeriesEpisodeItem>()
            for (j in 0 until epsArr.length()) {
                val eObj = epsArr.optJSONObject(j) ?: continue
                val url = eObj.optString("url", "").trim()
                if (url.isEmpty()) continue
                eps.add(
                    NativeSeriesEpisodeItem(
                        label = eObj.optString("label", "${j + 1}"),
                        rawLabel = eObj.optString("rawLabel", ""),
                        url = url,
                        episodeNumber = if (eObj.has("episodeNumber")) eObj.optInt("episodeNumber") else null,
                        isSpecial = eObj.optBoolean("isSpecial", false),
                        isPreview = eObj.optBoolean("isPreview", false),
                    )
                )
            }
            if (eps.isNotEmpty()) {
                sources.add(
                    NativeSeriesSourceGroup(
                        id = sObj.optString("id", "src-${i + 1}"),
                        label = sObj.optString("label", "线路 ${i + 1}"),
                        episodes = eps,
                    )
                )
            }
        }
        if (sources.isEmpty()) return null
        return NativeSeriesCatalog(
            sourceCount = sources.size,
            totalEpisodes = sources.maxOf { it.episodes.size },
            isSeries = obj.optBoolean("isSeries", sources.maxOf { it.episodes.size } >= 2),
            template = obj.optString("template", "generic"),
            sources = sources,
            activeSourceId = obj.optString("activeSourceId", sources.first().id),
            activeEpisodeUrl = obj.optString("activeEpisodeUrl", sources.first().episodes.first().url),
        )
    }

    fun persistSeriesCatalogEntry(
        context: Context,
        seriesKey: String,
        catalog: NativeSeriesCatalog,
        extraUrls: List<String> = emptyList(),
    ) {
        if (seriesKey.isBlank() || !catalog.isSeries || catalog.sources.isEmpty()) return
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_SERIES, Context.MODE_PRIVATE)
            val existingArr = try {
                JSONArray(prefs.getString(KEY_ENTRIES, "[]") ?: "[]")
            } catch (_: Throwable) {
                JSONArray()
            }
            val urlSet = LinkedHashSet<String>()
            extraUrls.forEach { if (it.isNotBlank()) urlSet.add(normalizeComparableEpisodeUrl(it)) }
            catalog.sources.forEach { s -> s.episodes.forEach { urlSet.add(normalizeComparableEpisodeUrl(it.url)) } }

            val nextItem = JSONObject().apply {
                put("seriesKey", seriesKey)
                put("catalog", catalogToJson(catalog))
                put("urls", JSONArray(urlSet.take(600)))
                put("updatedAt", System.currentTimeMillis())
            }
            val kept = ArrayList<JSONObject>()
            kept.add(nextItem)
            for (i in 0 until existingArr.length()) {
                val it = existingArr.optJSONObject(i) ?: continue
                if (it.optString("seriesKey") != seriesKey) kept.add(it)
            }
            val trimmed = kept.sortedByDescending { it.optLong("updatedAt", 0L) }.take(MAX_CACHED_SERIES)
            val outArr = JSONArray()
            trimmed.forEach { outArr.put(it) }
            prefs.edit().putString(KEY_ENTRIES, outArr.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    fun lookupCachedSeriesCatalog(context: Context, urlOrKey: String): NativeSeriesCatalog? {
        if (urlOrKey.isBlank()) return null
        val norm = normalizeComparableEpisodeUrl(urlOrKey)
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_SERIES, Context.MODE_PRIVATE)
            val arr = JSONArray(prefs.getString(KEY_ENTRIES, "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                if (entry.optString("seriesKey") == urlOrKey) {
                    return catalogFromJson(entry.optJSONObject("catalog"))
                }
                val urls = entry.optJSONArray("urls") ?: continue
                for (uIdx in 0 until urls.length()) {
                    if (urls.optString(uIdx) == norm) {
                        return catalogFromJson(entry.optJSONObject("catalog"))
                    }
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    fun fetchAndExtractSeriesCatalog(
        context: Context,
        pageUrl: String,
        useProxy: Boolean,
        headers: Map<String, String> = emptyMap(),
    ): Pair<NativeSeriesCatalog?, String> {
        val clean = pageUrl.trim()
        if (!clean.startsWith("http://", true) && !clean.startsWith("https://", true)) {
            return null to "页面地址不是有效的 HTTP/HTTPS 链接"
        }
        var conn: HttpURLConnection? = null
        return try {
            val activeConn = ProxyRouter.openConnection(URL(clean), useProxy)
            conn = activeConn
            activeConn.requestMethod = "GET"
            activeConn.instanceFollowRedirects = true
            activeConn.connectTimeout = 9000
            activeConn.readTimeout = 12000
            activeConn.setRequestProperty(
                "User-Agent",
                headers["User-Agent"] ?: headers["user-agent"]
                    ?: "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            )
            headers["Referer"]?.takeIf { it.isNotBlank() }?.let { activeConn.setRequestProperty("Referer", it) }
            headers["Cookie"]?.takeIf { it.isNotBlank() }?.let { activeConn.setRequestProperty("Cookie", it) }
            val code = activeConn.responseCode
            if (code !in 200..399) return null to "页面返回 HTTP $code"
            val buf = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var total = 0
            activeConn.inputStream.use { ins ->
                while (total < 1_200_000) {
                    val n = ins.read(chunk)
                    if (n <= 0) break
                    buf.write(chunk, 0, n)
                    total += n
                }
            }
            val html = buf.toString("UTF-8")
            val catalog = extractSeriesCatalogFromHtml(html, clean)
            if (catalog != null) {
                persistSeriesCatalogEntry(context, clean, catalog, listOf(clean))
                catalog to "识别成功：${catalog.sourceCount} 条线路 · 共 ${catalog.totalEpisodes} 集（模板：${catalog.template}）"
            } else {
                null to "页面未检测到多集剧集列表（可能为单集电影或需动态加载）"
            }
        } catch (t: Throwable) {
            null to "拉取页面失败：${t.message ?: t.javaClass.simpleName}"
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }
}

// =============================================================================
// ITEM 2: Video Specs, StreamLinkProfile & StreamContainer Magic Prober
// =============================================================================

data class NativeVideoQualityVariant(
    val label: String,
    val width: Int = 0,
    val height: Int = 0,
    val bandwidthBps: Long = 0L,
    val frameRate: Float = 0f,
    val codecs: String = "",
    val codecLabel: String = "",
    val videoRange: String = "",
    val url: String = "",
)

data class NativeVideoSpecInfo(
    val qualityLabel: String,
    val width: Int = 0,
    val height: Int = 0,
    val bandwidthBps: Long = 0L,
    val frameRate: Float = 0f,
    val codecs: String = "",
    val codecLabel: String = "",
    val videoRange: String = "",
    val source: String = "hint", // "hls-master" | "dash-mpd" | "mp4-header" | "exoplayer" | "hint"
    val variants: List<NativeVideoQualityVariant> = emptyList(),
    val fileSizeBytes: Long = 0L,
)

data class NativeStreamLinkAnalysis(
    val type: String, // "static_direct" | "header_or_cookie" | "signed_expiring"
    val strategy: String, // "direct" | "direct_with_headers" | "silent_sniff" | "browser_verify"
    val label: String,
    val strategyLabel: String,
    val reason: String,
    val streamHost: String = "",
    val signatureKeys: List<String> = emptyList(),
    val expiresAtMs: Long? = null,
    val ttlSeconds: Long? = null,
    val requiresReferer: Boolean = false,
    val requiresCookie: Boolean = false,
)

data class NativeStreamContainerSniff(
    val container: String, // "mpegts" | "m2ts" | "mp4" | "mkv" | "webm" | "flv" | "avi" | "hls" | "dash" | "unknown"
    val label: String,
    val mimeType: String,
    val contentLengthBytes: Long = 0L,
    val isPikPakTranscoded: Boolean = false,
    val summary: String = "",
)

data class NativeLiveStreamDiagnostic(
    val ok: Boolean,
    val httpStatus: Int,
    val latencyMs: Long,
    val container: NativeStreamContainerSniff,
    val videoSpec: NativeVideoSpecInfo?,
    val linkAnalysis: NativeStreamLinkAnalysis,
    val error: String = "",
)

object NativeVideoSpecsAndProfileEngine {

    private val EXPIRY_PARAM_KEYS = setOf(
        "exp", "expire", "expires", "e", "validto", "deadline",
        "x-amz-expires", "x-goog-expires", "se",
    )
    private val SIGNATURE_PARAM_KEYS = setOf(
        "token", "sign", "sig", "signature", "md5", "hash", "hmac",
        "hdnts", "hdnea", "auth", "auth_key", "auth_token", "secure",
        "key", "policy", "key-pair-id", "x-amz-signature", "x-amz-credential",
        "x-amz-security-token", "x-goog-signature", "x-oss-signature",
        "wssecret", "wstime", "txsecret", "txtime", "t", "ts", "s", "st", "k",
        "v_sig", "m3u8_sig",
    )
    private val ANTI_BOT_COOKIE_HINT = Regex("cf_clearance|__cf_bm|_cfuvid|phpsessid|session|auth|token", RegexOption.IGNORE_CASE)

    fun mapDimensionsToQualityLabel(width: Int, height: Int): String {
        val w = if (width > 0) width else 0
        val h = if (height > 0) height else 0
        if (w == 0 && h == 0) return ""
        val shortSide = if (w > 0 && h > 0) min(w, h) else max(w, h)
        val longSide = if (w > 0 && h > 0) max(w, h) else max(w, h)
        return when {
            shortSide >= 2000 || longSide >= 3800 -> "4K"
            shortSide >= 1350 || longSide >= 2500 -> "1440p"
            shortSide >= 1000 || longSide >= 1800 -> "1080p"
            shortSide >= 680 || longSide >= 1200 -> "720p"
            shortSide >= 520 || longSide >= 920 -> "540p"
            shortSide >= 450 || longSide >= 800 -> "480p"
            shortSide >= 330 || longSide >= 600 -> "360p"
            shortSide >= 220 || longSide >= 400 -> "240p"
            else -> "${shortSide}p"
        }
    }

    fun formatCodecLabel(rawCodecs: String?): String {
        if (rawCodecs.isNullOrBlank()) return ""
        val mapped = ArrayList<String>()
        for (rawTok in rawCodecs.split(',')) {
            val tok = rawTok.trim().lowercase(Locale.US)
            if (tok.isEmpty()) continue
            val label = when {
                tok.startsWith("avc1") || tok.startsWith("avc3") || tok.startsWith("h264") || tok.contains("avc") -> "H.264"
                tok.startsWith("hev1") || tok.startsWith("hvc1") || tok.startsWith("hevc") || tok.startsWith("h265") -> "HEVC"
                tok.startsWith("av01") || tok.startsWith("av1") -> "AV1"
                tok.startsWith("vp09") || tok.startsWith("vp9") -> "VP9"
                tok.startsWith("vp08") || tok.startsWith("vp8") -> "VP8"
                tok.startsWith("mp4a") || tok.contains("aac") -> "AAC"
                tok.startsWith("ec-3") || tok.startsWith("eac3") -> "E-AC3"
                tok.startsWith("ac-3") || tok.startsWith("ac3") -> "AC3"
                tok.startsWith("opus") -> "Opus"
                tok.startsWith("flac") -> "FLAC"
                tok.startsWith("mp3") || tok.contains("mpeg") -> "MP3"
                else -> ""
            }
            if (label.isNotEmpty() && !mapped.contains(label)) mapped.add(label)
        }
        return mapped.joinToString("/")
    }

    fun formatBitrate(bps: Long): String {
        if (bps <= 0L) return ""
        if (bps >= 1_000_000L) {
            val mbps = bps.toDouble() / 1_000_000.0
            return if (mbps >= 10.0) String.format(Locale.US, "%.0f Mbps", mbps)
            else String.format(Locale.US, "%.1f Mbps", mbps)
        }
        return "${(bps / 1_000L).coerceAtLeast(1L)} kbps"
    }

    private fun mapBandwidthOnlyLabel(bps: Long): String = when {
        bps <= 0L -> ""
        bps >= 10_000_000L -> "4K"
        bps >= 2_500_000L -> "1080p"
        bps >= 1_200_000L -> "720p"
        bps >= 600_000L -> "480p"
        else -> "360p"
    }

    private fun qualityRankScore(v: NativeVideoQualityVariant): Long {
        val shortSide = if (v.width > 0 && v.height > 0) min(v.width, v.height) else max(v.width, v.height)
        if (shortSide > 0) return shortSide.toLong() * 100_000_000L + v.bandwidthBps
        val num = if (v.label == "4K") 2160 else v.label.replace(Regex("[^0-9]"), "").toIntOrNull() ?: 0
        return num.toLong() * 100_000_000L + v.bandwidthBps
    }

    private fun parseHlsAttributes(attrLine: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val re = Regex("([A-Z0-9-]+)=(\"([^\"]*)\"|[^,]*)", RegexOption.IGNORE_CASE)
        for (m in re.findAll(attrLine)) {
            val k = m.groupValues[1].uppercase(Locale.US)
            val v = (if (m.groupValues[3].isNotEmpty() || m.groupValues[2].startsWith("\"")) m.groupValues[3] else m.groupValues[2]).trim()
            out[k] = v
        }
        return out
    }

    fun parseHlsMasterSpecs(playlistText: String, baseUrl: String = ""): NativeVideoSpecInfo? {
        if (!playlistText.contains("#EXT-X-STREAM-INF")) return null
        val lines = playlistText.split(Regex("\\r?\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        val variants = ArrayList<NativeVideoQualityVariant>()
        for (i in lines.indices) {
            if (!lines[i].startsWith("#EXT-X-STREAM-INF:")) continue
            val attrs = parseHlsAttributes(lines[i].removePrefix("#EXT-X-STREAM-INF:"))
            val resM = attrs["RESOLUTION"]?.let { Regex("^(\\d{2,5})x(\\d{2,5})$", RegexOption.IGNORE_CASE).find(it) }
            val w = resM?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val h = resM?.groupValues?.get(2)?.toIntOrNull() ?: 0
            val bw = (attrs["AVERAGE-BANDWIDTH"] ?: attrs["BANDWIDTH"])?.toLongOrNull() ?: 0L
            val fps = attrs["FRAME-RATE"]?.toFloatOrNull()?.takeIf { it > 0f && it <= 240f } ?: 0f
            val codecs = attrs["CODECS"] ?: ""
            val codecLabel = formatCodecLabel(codecs)
            val vRange = attrs["VIDEO-RANGE"]?.uppercase(Locale.US)?.takeIf { it != "SDR" } ?: ""
            var varUrl = ""
            for (j in (i + 1) until lines.size) {
                if (!lines[j].startsWith("#")) {
                    varUrl = try {
                        if (baseUrl.isNotBlank()) URL(URL(baseUrl), lines[j]).toString() else lines[j]
                    } catch (_: Throwable) {
                        lines[j]
                    }
                    break
                }
            }
            val label = mapDimensionsToQualityLabel(w, h).ifEmpty { mapBandwidthOnlyLabel(bw) }
            if (label.isEmpty() && bw <= 0L) continue
            variants.add(
                NativeVideoQualityVariant(
                    label = label.ifEmpty { "未知" },
                    width = w,
                    height = h,
                    bandwidthBps = bw,
                    frameRate = fps,
                    codecs = codecs,
                    codecLabel = codecLabel,
                    videoRange = vRange,
                    url = varUrl,
                )
            )
        }
        if (variants.isEmpty()) return null
        val sorted = variants.sortedByDescending { qualityRankScore(it) }
        val deduped = ArrayList<NativeVideoQualityVariant>()
        val seen = HashSet<String>()
        for (v in sorted) {
            val key = if (v.width > 0 && v.height > 0) "${v.width}x${v.height}" else "${v.label}:${v.bandwidthBps / 100_000L}"
            if (seen.add(key)) deduped.add(v)
        }
        val best = deduped.first()
        return NativeVideoSpecInfo(
            qualityLabel = best.label,
            width = best.width,
            height = best.height,
            bandwidthBps = best.bandwidthBps,
            frameRate = best.frameRate,
            codecs = best.codecs,
            codecLabel = best.codecLabel,
            videoRange = best.videoRange,
            source = "hls-master",
            variants = deduped.take(8),
        )
    }

    fun parseDashMpdSpecs(mpdText: String): NativeVideoSpecInfo? {
        if (!mpdText.contains("<Representation")) return null
        val variants = ArrayList<NativeVideoQualityVariant>()
        for (m in Regex("<Representation\\b([^>]+)>", RegexOption.IGNORE_CASE).findAll(mpdText)) {
            val attrs = m.groupValues[1]
            if (Regex("mimeType\\s*=\\s*[\"']audio/", RegexOption.IGNORE_CASE).containsMatchIn(attrs)) continue
            val w = Regex("\\bwidth\\s*=\\s*[\"'](\\d{2,5})[\"']", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val h = Regex("\\bheight\\s*=\\s*[\"'](\\d{2,5})[\"']", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val bw = Regex("\\bbandwidth\\s*=\\s*[\"'](\\d+)[\"']", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val codecs = Regex("\\bcodecs\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.trim() ?: ""
            val fpsM = Regex("\\bframeRate\\s*=\\s*[\"'](\\d+(?:\\.\\d+)?)(?:/(\\d+(?:\\.\\d+)?))?[\"']", RegexOption.IGNORE_CASE).find(attrs)
            val fps = if (fpsM != null) {
                val num = fpsM.groupValues[1].toFloatOrNull() ?: 0f
                val den = fpsM.groupValues[2].toFloatOrNull() ?: 1f
                if (num > 0f && den > 0f) num / den else 0f
            } else 0f
            val label = mapDimensionsToQualityLabel(w, h)
            if (label.isEmpty() && w == 0 && h == 0) continue
            variants.add(
                NativeVideoQualityVariant(
                    label = label.ifEmpty { "未知" },
                    width = w,
                    height = h,
                    bandwidthBps = bw,
                    frameRate = fps,
                    codecs = codecs,
                    codecLabel = formatCodecLabel(codecs),
                )
            )
        }
        if (variants.isEmpty()) return null
        val sorted = variants.sortedByDescending { qualityRankScore(it) }
        val best = sorted.first()
        return NativeVideoSpecInfo(
            qualityLabel = best.label,
            width = best.width,
            height = best.height,
            bandwidthBps = best.bandwidthBps,
            frameRate = best.frameRate,
            codecs = best.codecs,
            codecLabel = best.codecLabel,
            source = "dash-mpd",
            variants = sorted.take(8),
        )
    }

    private fun readUint32BE(bytes: ByteArray, offset: Int): Long {
        if (offset < 0 || offset + 4 > bytes.size) return 0L
        return ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)
    }

    fun parseMp4Dimensions(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size < 128) return null
        var bestW = 0
        var bestH = 0
        for (i in 4..(bytes.size - 92)) {
            if (bytes[i] == 0x74.toByte() && bytes[i + 1] == 0x6b.toByte() && bytes[i + 2] == 0x68.toByte() && bytes[i + 3] == 0x64.toByte()) {
                val boxSize = readUint32BE(bytes, i - 4)
                if (boxSize < 84L || boxSize > 256L) continue
                val version = bytes[i + 4].toInt() and 0xFF
                val wOffset = if (version == 1) i + 4 + 88 else i + 4 + 76
                val hOffset = wOffset + 4
                if (hOffset + 4 > bytes.size) continue
                val width = (readUint32BE(bytes, wOffset) ushr 16).toInt()
                val height = (readUint32BE(bytes, hOffset) ushr 16).toInt()
                if (width in 160..8192 && height in 120..8192) {
                    if (width * height > bestW * bestH) {
                        bestW = width
                        bestH = height
                    }
                }
            }
        }
        return if (bestW > 0 && bestH > 0) bestW to bestH else null
    }

    fun inferQualityFromHints(streamUrl: String, serverLabel: String = ""): NativeVideoSpecInfo? {
        val combined = "$serverLabel $streamUrl"
        val patterns = listOf(
            Regex("(?:^|[^a-z0-9])(?:2160p|4k|uhd)(?:[^a-z0-9]|$)", RegexOption.IGNORE_CASE) to "4K",
            Regex("(?:^|[^a-z0-9])(?:1440p|2k|qhd)(?:[^a-z0-9]|$)", RegexOption.IGNORE_CASE) to "1440p",
            Regex("(?:^|[^a-z0-9])(?:1080p|fhd|full[-_]?hd)(?:[^a-z0-9]|$)|/1080(?:/|_|-|\\.|$)|[?&](?:q|res|quality)=1080", RegexOption.IGNORE_CASE) to "1080p",
            Regex("(?:^|[^a-z0-9])(?:720p|hd720)(?:[^a-z0-9]|$)|/720(?:/|_|-|\\.|$)|[?&](?:q|res|quality)=720", RegexOption.IGNORE_CASE) to "720p",
            Regex("(?:^|[^a-z0-9])540p(?:[^a-z0-9]|$)|/540(?:/|_|-|\\.|$)", RegexOption.IGNORE_CASE) to "540p",
            Regex("(?:^|[^a-z0-9])(?:480p|sd480)(?:[^a-z0-9]|$)|/480(?:/|_|-|\\.|$)|[?&](?:q|res|quality)=480", RegexOption.IGNORE_CASE) to "480p",
            Regex("(?:^|[^a-z0-9])360p(?:[^a-z0-9]|$)|/360(?:/|_|-|\\.|$)|[?&](?:q|res|quality)=360", RegexOption.IGNORE_CASE) to "360p",
            Regex("(?:^|[^a-z0-9])240p(?:[^a-z0-9]|$)", RegexOption.IGNORE_CASE) to "240p",
        )
        for ((re, label) in patterns) {
            if (re.containsMatchIn(combined)) return NativeVideoSpecInfo(qualityLabel = label, source = "hint")
        }
        return null
    }

    fun formatVideoSpecDetails(spec: NativeVideoSpecInfo?): String {
        if (spec == null) return ""
        val parts = ArrayList<String>()
        if (spec.width > 0 && spec.height > 0) parts.add("${spec.width}×${spec.height}")
        val br = formatBitrate(spec.bandwidthBps)
        if (br.isNotEmpty()) parts.add(br)
        if (spec.frameRate > 0f) {
            val fps = if (abs(spec.frameRate - spec.frameRate.roundToInt()) < 0.05f) "${spec.frameRate.roundToInt()}"
            else String.format(Locale.US, "%.2f", spec.frameRate).trimEnd('0').trimEnd('.')
            parts.add("${fps}fps")
        }
        if (spec.codecLabel.isNotEmpty()) parts.add(spec.codecLabel)
        if (spec.videoRange.isNotEmpty()) parts.add(spec.videoRange)
        return parts.joinToString(" · ")
    }

    fun extractSafeStreamHost(rawUrl: String?): String {
        if (rawUrl.isNullOrBlank()) return ""
        return try {
            val u = URL(rawUrl.trim())
            if (u.protocol.equals("http", true) || u.protocol.equals("https", true)) {
                u.host.lowercase(Locale.US).removePrefix("www.").take(120)
            } else ""
        } catch (_: Throwable) {
            ""
        }
    }

    fun formatTtlDuration(ttlSeconds: Long?): String {
        if (ttlSeconds == null || ttlSeconds <= 0L) return ""
        return when {
            ttlSeconds < 90L -> "约 ${max(1L, ttlSeconds)} 秒"
            ttlSeconds < 5400L -> "约 ${(ttlSeconds + 30L) / 60L} 分钟"
            ttlSeconds < 172_800L -> {
                val hrs = ttlSeconds.toDouble() / 3600.0
                if (ttlSeconds % 3600L == 0L) "约 ${ttlSeconds / 3600L} 小时"
                else String.format(Locale.US, "约 %.1f 小时", hrs)
            }
            else -> "约 ${ttlSeconds / 86_400L} 天"
        }
    }

    fun formatExpiryStatus(expiresAtMs: Long?, nowMs: Long = System.currentTimeMillis()): Pair<Boolean, String>? {
        if (expiresAtMs == null || expiresAtMs <= 0L) return null
        val diffSec = (expiresAtMs - nowMs) / 1000L
        if (diffSec <= 15L) {
            val ago = max(0L, (nowMs - expiresAtMs) / 1000L)
            val txt = when {
                ago < 60L -> "已过期"
                ago < 3600L -> "已过期 ${ago / 60L} 分钟"
                ago < 86400L -> "已过期 ${ago / 3600L} 小时"
                else -> "已过期 ${ago / 86400L} 天"
            }
            return true to txt
        }
        return false to "有效剩余 ${formatTtlDuration(diffSec)}"
    }

    private fun parseExpiryTimestampMs(rawValue: String, paramKey: String, nowMs: Long): Long? {
        val v = rawValue.trim()
        if (v.isEmpty()) return null
        if ((paramKey == "x-amz-expires" || paramKey == "x-goog-expires") && Regex("^\\d{2,7}$").matches(v)) {
            val secs = v.toLongOrNull() ?: return null
            if (secs in 1L..(30L * 86400L)) return nowMs + secs * 1000L
        }
        if (Regex("^[0-9a-f]{8}$", RegexOption.IGNORE_CASE).matches(v) && (paramKey == "wstime" || paramKey == "txtime")) {
            val parsedHex = v.toLongOrNull(16) ?: return null
            if (parsedHex in 1_500_000_001L..2_499_999_999L) return parsedHex * 1000L
        }
        if (Regex("^\\d{10}$").matches(v)) {
            val num = v.toLongOrNull() ?: return null
            if (num in 1_500_000_001L..4_102_444_799L) return num * 1000L
        }
        if (Regex("^\\d{13}$").matches(v)) {
            val num = v.toLongOrNull() ?: return null
            if (num in 1_500_000_000_001L..4_102_444_799_999L) return num
        }
        val compact = Regex("^(\\d{4})(\\d{2})(\\d{2})T(\\d{2})(\\d{2})(\\d{2})Z$", RegexOption.IGNORE_CASE).find(v)
        if (compact != null) {
            return try {
                val sdf = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                sdf.parse(v.uppercase(Locale.US))?.time
            } catch (_: Throwable) {
                null
            }
        }
        if (Regex("^\\d{4}-\\d{2}-\\d{2}T").containsMatchIn(v)) {
            return try {
                val cleaned = v.replace(Regex("\\.\\d+"), "").uppercase(Locale.US)
                val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                sdf.parse(cleaned)?.time
            } catch (_: Throwable) {
                null
            }
        }
        return null
    }

    fun analyzeStreamLink(
        streamUrl: String,
        referer: String = "",
        cookie: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): NativeStreamLinkAnalysis {
        val trimmed = streamUrl.trim()
        val host = extractSafeStreamHost(trimmed)
        val sigKeys = ArrayList<String>()
        val seenKeys = HashSet<String>()
        var detectedExpiryMs: Long? = null
        var hasLongTokenInPath = false
        var hasHdntsPathToken = false

        try {
            val parsed = URL(trimmed)
            val query = parsed.query ?: ""
            if (query.isNotEmpty()) {
                for (pair in query.split('&')) {
                    if (pair.isEmpty()) continue
                    val eq = pair.indexOf('=')
                    val rawKey = if (eq >= 0) pair.substring(0, eq) else pair
                    val rawVal = if (eq >= 0) pair.substring(eq + 1) else ""
                    val lower = rawKey.lowercase(Locale.US)
                    if (EXPIRY_PARAM_KEYS.contains(lower)) {
                        if (seenKeys.add(rawKey)) sigKeys.add(rawKey)
                        val exp = parseExpiryTimestampMs(rawVal, lower, nowMs)
                        if (exp != null && (detectedExpiryMs == null || exp < detectedExpiryMs)) detectedExpiryMs = exp
                    } else if (SIGNATURE_PARAM_KEYS.contains(lower)) {
                        if (seenKeys.add(rawKey)) sigKeys.add(rawKey)
                        val hexExp = parseExpiryTimestampMs(rawVal, lower, nowMs)
                        if (hexExp != null && (detectedExpiryMs == null || hexExp < detectedExpiryMs)) detectedExpiryMs = hexExp
                    } else if (rawVal.length >= 24 && Regex("^[A-Za-z0-9._~+/=%-]+$").matches(rawVal)) {
                        if (seenKeys.add(rawKey)) sigKeys.add(rawKey)
                    }
                }
            }
            val path = parsed.path ?: ""
            when {
                Regex("(?:~|/)(?:exp|hmac|acl|md5|token|sig|expires)=", RegexOption.IGNORE_CASE).containsMatchIn(path) -> {
                    hasHdntsPathToken = true
                    Regex("(?:exp|expires)=(\\d{10,13})", RegexOption.IGNORE_CASE).find(path)?.let { em ->
                        parseExpiryTimestampMs(em.groupValues[1], "exp", nowMs)?.let { detectedExpiryMs = it }
                    }
                    if (seenKeys.add("path-token")) sigKeys.add("path-token")
                }
                Regex("/[A-Za-z0-9_-]{32,}\\.(?:m3u8|mp4|mpd)$", RegexOption.IGNORE_CASE).containsMatchIn(path) -> {
                    hasLongTokenInPath = true
                }
                Regex("/[0-9a-f]{24,}/[0-9a-f]{10,}/", RegexOption.IGNORE_CASE).containsMatchIn(path) -> {
                    hasLongTokenInPath = true
                    if (seenKeys.add("path-hash")) sigKeys.add("path-hash")
                }
                Regex("/v/eyJ[A-Za-z0-9_-]{16,}", RegexOption.IGNORE_CASE).containsMatchIn(path) -> {
                    hasLongTokenInPath = true
                    if (seenKeys.add("jwt-path")) sigKeys.add("jwt-path")
                }
            }
        } catch (_: Throwable) {
        }

        val requiresReferer = referer.trim().startsWith("http://", true) || referer.trim().startsWith("https://", true)
        val requiresCookie = cookie.isNotBlank() && ANTI_BOT_COOKIE_HINT.containsMatchIn(cookie)
        val ttlSec = detectedExpiryMs?.let { exp ->
            val diff = (exp - nowMs) / 1000L
            if (diff in 1L..(30L * 86400L)) diff else null
        }
        val isSigned = sigKeys.isNotEmpty() || hasHdntsPathToken || hasLongTokenInPath || detectedExpiryMs != null

        if (isSigned) {
            val parts = ArrayList<String>()
            val keyHint = sigKeys.take(3).joinToString("/")
            parts.add(if (keyHint.isNotEmpty()) "含 $keyHint 签名参数" else "含动态加密路径令牌")
            formatTtlDuration(ttlSec).takeIf { it.isNotEmpty() }?.let { parts.add("预计${it}有效") }
            if (requiresCookie) parts.add("且依赖过盾 Cookie")
            val strategy = if (requiresCookie) "browser_verify" else "silent_sniff"
            return NativeStreamLinkAnalysis(
                type = "signed_expiring",
                strategy = strategy,
                label = "时效签名",
                strategyLabel = if (requiresCookie) "直跳验证续签" else "到期静默重抓",
                reason = parts.joinToString("，"),
                streamHost = host,
                signatureKeys = sigKeys.take(6),
                expiresAtMs = detectedExpiryMs,
                ttlSeconds = ttlSec,
                requiresReferer = requiresReferer,
                requiresCookie = requiresCookie,
            )
        }
        if (requiresCookie || requiresReferer) {
            val parts = ArrayList<String>()
            if (requiresCookie) parts.add("需站点验证/会话 Cookie")
            if (requiresReferer) parts.add("需来源 Referer 请求头")
            val strategy = if (requiresCookie) "browser_verify" else "direct_with_headers"
            return NativeStreamLinkAnalysis(
                type = "header_or_cookie",
                strategy = strategy,
                label = "需头/Cookie",
                strategyLabel = if (requiresCookie) "直跳验证续签" else "带头/Cookie 直播",
                reason = parts.joinToString(" + "),
                streamHost = host,
                requiresReferer = requiresReferer,
                requiresCookie = requiresCookie,
            )
        }
        return NativeStreamLinkAnalysis(
            type = "static_direct",
            strategy = "direct",
            label = "长期直链",
            strategyLabel = "直链秒播",
            reason = "未发现签名参数或验证依赖，可直接重播",
            streamHost = host,
        )
    }

    fun sniffContainerFromBytes(bytes: ByteArray, url: String = "", contentType: String = ""): NativeStreamContainerSniff {
        val isPikPak = Regex("category=transcoded|mypikpak|pikpak", RegexOption.IGNORE_CASE).containsMatchIn(url)
        val asciiPrefix = if (bytes.isNotEmpty()) String(bytes, 0, min(bytes.size, 256), Charsets.ISO_8859_1) else ""
        if (asciiPrefix.trimStart().startsWith("#EXTM3U")) {
            return NativeStreamContainerSniff("hls", "HLS (M3U8)", "application/vnd.apple.mpegurl", isPikPakTranscoded = isPikPak, summary = "HLS 分片播放列表")
        }
        if (asciiPrefix.contains("<MPD", ignoreCase = true)) {
            return NativeStreamContainerSniff("dash", "DASH (MPD)", "application/dash+xml", isPikPakTranscoded = isPikPak, summary = "MPEG-DASH 自适应流")
        }
        if (bytes.size >= 12 && bytes[4] == 0x66.toByte() && bytes[5] == 0x74.toByte() && bytes[6] == 0x79.toByte() && bytes[7] == 0x70.toByte()) {
            return NativeStreamContainerSniff("mp4", "MP4 (ISO BMFF)", "video/mp4", isPikPakTranscoded = isPikPak, summary = "标准 MP4 容器")
        }
        if (bytes.size >= 4 && bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() && bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte()) {
            val isWebm = asciiPrefix.contains("webm", ignoreCase = true)
            return if (isWebm) NativeStreamContainerSniff("webm", "WebM (EBML)", "video/webm", isPikPakTranscoded = isPikPak, summary = "WebM 容器")
            else NativeStreamContainerSniff("mkv", "MKV (Matroska)", "video/x-matroska", isPikPakTranscoded = isPikPak, summary = "Matroska MKV 容器")
        }
        if (bytes.size >= 3 && bytes[0] == 0x46.toByte() && bytes[1] == 0x4C.toByte() && bytes[2] == 0x56.toByte()) {
            return NativeStreamContainerSniff("flv", "FLV", "video/x-flv", isPikPakTranscoded = isPikPak, summary = "Flash Video 容器")
        }
        if (bytes.size >= 12 && bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x41.toByte() && bytes[9] == 0x56.toByte() && bytes[10] == 0x49.toByte()
        ) {
            return NativeStreamContainerSniff("avi", "AVI (RIFF)", "video/x-msvideo", isPikPakTranscoded = isPikPak, summary = "AVI 容器")
        }
        // MPEG-TS (188-byte sync byte 0x47)
        if (bytes.size >= 377 && bytes[0] == 0x47.toByte() && bytes[188] == 0x47.toByte() && bytes[376] == 0x47.toByte()) {
            return NativeStreamContainerSniff("mpegts", "MPEG-TS (188B)", "video/mp2t", isPikPakTranscoded = isPikPak, summary = if (isPikPak) "PikPak 转码 MPEG-TS 流（ExoPlayer 原生硬解）" else "MPEG-TS 传输流")
        }
        // M2TS (192-byte packet sync 0x47 at +4)
        if (bytes.size >= 390 && bytes[4] == 0x47.toByte() && bytes[196] == 0x47.toByte() && bytes[388] == 0x47.toByte()) {
            return NativeStreamContainerSniff("m2ts", "M2TS (192B)", "video/mp2t", isPikPakTranscoded = isPikPak, summary = "蓝光 M2TS 传输流")
        }
        return NativeStreamContainerSniff(
            container = if (url.contains(".m3u8", true)) "hls" else "unknown",
            label = contentType.substringBefore(';').ifBlank { "未知容器" },
            mimeType = contentType.substringBefore(';').ifBlank { "application/octet-stream" },
            isPikPakTranscoded = isPikPak,
            summary = if (isPikPak) "云盘转码直链" else "常规流媒体资源",
        )
    }

    fun probeLiveStreamSpecsAndContainer(
        streamUrl: String,
        headers: Map<String, String>,
        useProxy: Boolean,
    ): NativeLiveStreamDiagnostic {
        val started = System.currentTimeMillis()
        val referer = headers["Referer"] ?: headers["referer"] ?: ""
        val cookie = headers["Cookie"] ?: headers["cookie"] ?: ""
        val linkAnalysis = analyzeStreamLink(streamUrl, referer = referer, cookie = cookie)
        var conn: HttpURLConnection? = null
        return try {
            conn = ProxyRouter.openConnection(URL(streamUrl), useProxy)
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 8000
            conn.readTimeout = 10000
            conn.setRequestProperty("Range", "bytes=0-65535")
            conn.setRequestProperty(
                "User-Agent",
                headers["User-Agent"] ?: headers["user-agent"]
                    ?: "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36",
            )
            if (referer.isNotBlank()) conn.setRequestProperty("Referer", referer)
            if (cookie.isNotBlank()) conn.setRequestProperty("Cookie", cookie)

            val code = conn.responseCode
            val contentType = conn.contentType ?: ""
            val contentRange = conn.getHeaderField("Content-Range") ?: ""
            val totalBytes = Regex("/(\\d+)$").find(contentRange)?.groupValues?.get(1)?.toLongOrNull()
                ?: conn.getHeaderField("Content-Length")?.toLongOrNull()
                ?: 0L

            val buf = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var read = 0
            val ins = if (code in 200..399) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            ins?.use { s ->
                while (read < 65536) {
                    val n = s.read(chunk)
                    if (n <= 0) break
                    buf.write(chunk, 0, n)
                    read += n
                }
            }
            val bytes = buf.toByteArray()
            val container = sniffContainerFromBytes(bytes, streamUrl, contentType).copy(contentLengthBytes = totalBytes)
            val text = if (container.container == "hls" || container.container == "dash") String(bytes, Charsets.UTF_8) else ""
            val spec = when {
                container.container == "hls" -> parseHlsMasterSpecs(text, streamUrl)
                container.container == "dash" -> parseDashMpdSpecs(text)
                container.container == "mp4" -> parseMp4Dimensions(bytes)?.let { (w, h) ->
                    NativeVideoSpecInfo(
                        qualityLabel = mapDimensionsToQualityLabel(w, h),
                        width = w,
                        height = h,
                        source = "mp4-header",
                        fileSizeBytes = totalBytes,
                    )
                }
                else -> null
            } ?: inferQualityFromHints(streamUrl)?.copy(fileSizeBytes = totalBytes)

            NativeLiveStreamDiagnostic(
                ok = code in 200..399,
                httpStatus = code,
                latencyMs = max(1L, System.currentTimeMillis() - started),
                container = container,
                videoSpec = spec?.copy(fileSizeBytes = if (spec.fileSizeBytes > 0L) spec.fileSizeBytes else totalBytes),
                linkAnalysis = linkAnalysis,
            )
        } catch (t: Throwable) {
            NativeLiveStreamDiagnostic(
                ok = false,
                httpStatus = 0,
                latencyMs = max(1L, System.currentTimeMillis() - started),
                container = NativeStreamContainerSniff("unknown", "探测失败", ""),
                videoSpec = inferQualityFromHints(streamUrl),
                linkAnalysis = linkAnalysis,
                error = t.message ?: t.javaClass.simpleName,
            )
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }
}

// =============================================================================
// ITEM 3: Multi-External Player Launcher (MX / VLC / MPV / CloudStream / nPlayer / Tunnel)
// =============================================================================

data class NativeExternalPlayerApp(
    val packageName: String,
    val label: String,
    val installed: Boolean = false,
    val isChooser: Boolean = false,
)

object NativeExternalPlayerEngine {
    const val SYSTEM_PLAYER_CHOOSER_PKG = "__system_chooser__"
    private const val PREFS_EXT_PLAYER = "streamforge_ext_player_prefs"
    private const val KEY_DEFAULT_PKG = "default_pkg"
    private const val KEY_DEFAULT_LABEL = "default_label"
    private const val KEY_DEFAULT_CHOOSER = "default_chooser"

    val PRESET_PLAYERS = listOf(
        NativeExternalPlayerApp("com.lagradost.cloudstream3", "CloudStream"),
        NativeExternalPlayerApp("com.lagradost.cloudstream3.prerelease", "CloudStream Beta"),
        NativeExternalPlayerApp("com.mxtech.videoplayer.pro", "MX Player Pro"),
        NativeExternalPlayerApp("com.mxtech.videoplayer.ad", "MX Player"),
        NativeExternalPlayerApp("org.videolan.vlc", "VLC"),
        NativeExternalPlayerApp("is.xyz.mpv", "mpv-android"),
        NativeExternalPlayerApp("com.brouken.player", "Just Player"),
        NativeExternalPlayerApp("dev.anilbeesetti.nextplayer", "Next Player"),
        NativeExternalPlayerApp("com.newin.nplayer.pro", "nPlayer Pro"),
        NativeExternalPlayerApp("com.newin.nplayer.free", "nPlayer"),
        NativeExternalPlayerApp("org.xbmc.kodi", "Kodi"),
        NativeExternalPlayerApp(SYSTEM_PLAYER_CHOOSER_PKG, "系统弹窗选择播放器", installed = true, isChooser = true),
    )

    private val KNOWN_EXTRA_PACKAGES = listOf(
        "com.lagradost.cloudstream3",
        "com.lagradost.cloudstream3.prerelease",
        "com.lagradost.cloudstream3.beta",
        "com.mxtech.videoplayer.pro",
        "com.mxtech.videoplayer.ad",
        "com.mxtech.videoplayer.beta",
        "org.videolan.vlc",
        "is.xyz.mpv",
        "com.brouken.player",
        "dev.anilbeesetti.nextplayer",
        "com.newin.nplayer.pro",
        "com.newin.nplayer.free",
        "com.maras.nplayer",
        "org.xbmc.kodi",
        "com.kmplayer",
        "com.video.player.videoplayer",
        "com.huawei.himovie",
        "com.miui.video",
        "com.coloros.video",
    )

    @Suppress("DEPRECATION")
    fun discoverExternalPlayers(context: Context): List<NativeExternalPlayerApp> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val installedMap = LinkedHashMap<String, String>()

        try {
            val queryIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse("https://example.com/video.m3u8"), "video/*")
            }
            val resolved = pm.queryIntentActivities(queryIntent, PackageManager.MATCH_DEFAULT_ONLY)
                .ifEmpty { pm.queryIntentActivities(queryIntent, 0) }
            for (info in resolved) {
                val pkg = info.activityInfo?.packageName?.trim() ?: continue
                if (pkg.isEmpty() || pkg == selfPkg || installedMap.containsKey(pkg)) continue
                val label = info.loadLabel(pm)?.toString()?.trim()?.ifEmpty { pkg } ?: pkg
                installedMap[pkg] = label
            }
        } catch (_: Throwable) {
        }

        for (pkg in KNOWN_EXTRA_PACKAGES) {
            if (pkg == selfPkg || installedMap.containsKey(pkg)) continue
            try {
                val appInfo = pm.getApplicationInfo(pkg, 0)
                val label = pm.getApplicationLabel(appInfo)?.toString()?.trim()?.ifEmpty { pkg } ?: pkg
                installedMap[pkg] = label
            } catch (_: Throwable) {
            }
        }

        val out = ArrayList<NativeExternalPlayerApp>()
        val seen = HashSet<String>()
        for ((pkg, label) in installedMap) {
            if (seen.add(pkg)) out.add(NativeExternalPlayerApp(pkg, label, installed = true))
        }
        for (preset in PRESET_PLAYERS) {
            if (seen.add(preset.packageName)) out.add(preset)
        }
        return out
    }

    fun loadDefaultExternalPlayer(context: Context): NativeExternalPlayerApp? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_EXT_PLAYER, Context.MODE_PRIVATE)
        val pkg = prefs.getString(KEY_DEFAULT_PKG, "")?.trim() ?: ""
        val label = prefs.getString(KEY_DEFAULT_LABEL, "")?.trim() ?: ""
        if (pkg.isEmpty() || label.isEmpty()) return null
        return NativeExternalPlayerApp(pkg, label, installed = true, isChooser = prefs.getBoolean(KEY_DEFAULT_CHOOSER, false))
    }

    fun saveDefaultExternalPlayer(context: Context, player: NativeExternalPlayerApp) {
        context.applicationContext.getSharedPreferences(PREFS_EXT_PLAYER, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DEFAULT_PKG, player.packageName)
            .putString(KEY_DEFAULT_LABEL, player.label)
            .putBoolean(KEY_DEFAULT_CHOOSER, player.isChooser)
            .apply()
    }

    fun clearDefaultExternalPlayer(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_EXT_PLAYER, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    fun launchExternalPlayer(
        context: Context,
        streamUrl: String,
        title: String,
        isHls: Boolean,
        packageName: String,
        referer: String = "",
        origin: String = "",
        userAgent: String = "",
        cookie: String = "",
        positionMs: Long = 0L,
        useLocalProxyTunnel: Boolean = false,
        useProxy: Boolean = false,
    ): Pair<Boolean, String> {
        val cleanUrl = streamUrl.trim()
        if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) {
            return false to "仅支持 http/https 流地址"
        }
        val finalUrl = if (useLocalProxyTunnel) {
            try {
                val proxy = LocalMediaProxy.getInstance()
                val safeTitle = title.trim().ifBlank { "stream" }
                proxy.register(
                    cleanUrl,
                    referer.trim(),
                    origin.trim(),
                    userAgent.trim(),
                    cookie.trim(),
                    useProxy,
                    safeTitle,
                ) ?: cleanUrl
            } catch (_: Throwable) {
                cleanUrl
            }
        } else cleanUrl

        val streamUri = Uri.parse(finalUrl)
        val mime = if (isHls) "application/x-mpegURL" else "video/*"
        val headersList = ArrayList<String>()
        if (referer.isNotBlank()) { headersList.add("Referer"); headersList.add(referer.trim()) }
        if (origin.isNotBlank()) { headersList.add("Origin"); headersList.add(origin.trim()) }
        if (userAgent.isNotBlank()) { headersList.add("User-Agent"); headersList.add(userAgent.trim()) }
        if (cookie.isNotBlank()) { headersList.add("Cookie"); headersList.add(cookie.trim()) }
        val headersArr = if (headersList.isNotEmpty()) headersList.toTypedArray() else null

        val specificPkg = packageName.trim().takeIf { it.isNotEmpty() && it != SYSTEM_PLAYER_CHOOSER_PKG }

        // Special CloudStream routing (ACTION_SEND -> DownloadedPlayerActivity)
        if (specificPkg != null && specificPkg.startsWith("com.lagradost.cloudstream3")) {
            try {
                val csSend = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    setPackage(specificPkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(Intent.EXTRA_TEXT, finalUrl)
                    putExtra(Intent.EXTRA_STREAM, streamUri)
                    if (title.isNotBlank()) {
                        putExtra("title", title.trim())
                        putExtra(Intent.EXTRA_SUBJECT, title.trim())
                        putExtra(Intent.EXTRA_TITLE, title.trim())
                    }
                    if (headersArr != null) putExtra("headers", headersArr)
                }
                context.startActivity(csSend)
                return true to "已通过 CloudStream 调起播放"
            } catch (_: Throwable) {
                try {
                    val csDirect = Intent(Intent.ACTION_VIEW).apply {
                        setClassName(specificPkg, "com.lagradost.cloudstream3.ui.player.DownloadedPlayerActivity")
                        setDataAndType(streamUri, mime)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (title.isNotBlank()) {
                            putExtra("title", title.trim())
                            putExtra(Intent.EXTRA_TITLE, title.trim())
                        }
                        if (headersArr != null) putExtra("headers", headersArr)
                    }
                    context.startActivity(csDirect)
                    return true to "已通过 CloudStream 调起播放"
                } catch (_: Throwable) {
                }
            }
        }

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(streamUri, mime)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (title.isNotBlank()) {
                putExtra("title", title.trim())
                putExtra(Intent.EXTRA_TITLE, title.trim())
            }
            if (positionMs > 0L) {
                putExtra("position", positionMs.toInt())
                putExtra("from_start", false)
            }
            if (headersArr != null) {
                putExtra("headers", headersArr)
                putExtra("secure_uri", true)
            }
            // VLC-specific extras
            if (referer.isNotBlank()) putExtra("http-referrer", referer.trim())
            if (userAgent.isNotBlank()) putExtra("http-user-agent", userAgent.trim())
        }

        if (specificPkg != null) {
            try {
                intent.setPackage(specificPkg)
                context.startActivity(intent)
                return true to "已调起外部播放器"
            } catch (_: Throwable) {
                intent.setPackage(null)
            }
        }
        return try {
            val chooser = Intent.createChooser(intent, "选择外部播放器").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true to "已打开系统播放器选择弹窗"
        } catch (t: Throwable) {
            false to "调起失败：${t.message ?: "未找到可用视频播放器"}"
        }
    }
}

// =============================================================================
// ITEM 4: Full Repository ZIP / Multi-Format Importer (repoImporter.ts parity)
// =============================================================================

data class NativeImportedSitePreview(
    val id: String,
    val name: String,
    val mainUrl: String,
    val enabled: Boolean,
    val searchVerified: Boolean,
    val playbackVerified: Boolean,
    val cmsType: String,
    val rawJson: JSONObject,
)

data class NativeParsedRepoImport(
    val sourceFormat: String, // "backup" | "legacy" | "remote-repo" | "json-list" | "m3u"
    val label: String,
    val category: String,
    val githubRepoName: String,
    val author: String,
    val description: String,
    val repositoryUrl: String,
    val baseRawUrl: String,
    val sites: List<NativeImportedSitePreview>,
    val exportedAt: String = "",
    val warnings: List<String> = emptyList(),
)

object NativeRepoZipImporterEngine {
    const val MAX_REPO_ZIP_BYTES = 25 * 1024 * 1024
    const val MAX_REPO_ZIP_ENTRIES = 250
    const val MAX_REPO_JSON_BYTES = 5 * 1024 * 1024

    private fun safeHttpUrl(raw: String?): String {
        val t = (raw ?: "").trim()
        if (t.isEmpty()) return ""
        return try {
            val u = URL(t)
            if (u.protocol.equals("http", true) || u.protocol.equals("https", true)) u.toString() else ""
        } catch (_: Throwable) {
            ""
        }
    }

    private fun safeOriginUrl(raw: String?): String {
        val full = safeHttpUrl(raw)
        if (full.isEmpty()) return ""
        return try {
            val u = URL(full)
            val port = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
            "${u.protocol}://${u.host}$port"
        } catch (_: Throwable) {
            full
        }
    }

    private fun sanitizeSiteObject(obj: JSONObject, index: Int): NativeImportedSitePreview? {
        val rawUrl = obj.optString("mainUrl", "").ifBlank {
            obj.optString("baseUrl", "").ifBlank { obj.optString("url", "") }
        }
        val mainUrl = safeOriginUrl(rawUrl).ifEmpty { safeHttpUrl(rawUrl) }
        if (mainUrl.isEmpty()) return null
        val host = try {
            URL(mainUrl).host.removePrefix("www.")
        } catch (_: Throwable) {
            "site${index + 1}"
        }
        val name = obj.optString("name", "").trim().ifEmpty { host }.take(120)
        val id = obj.optString("id", "").trim().ifEmpty { "imp-${System.currentTimeMillis()}-$index" }
        val enabled = obj.optBoolean("enabled", true)
        val searchVerified = obj.optJSONObject("searchConfig")?.optBoolean("verified", false) == true
        val playbackObj = obj.optJSONObject("playbackVerification")
        val playbackVerified = playbackObj?.optString("status") == "playable" || obj.optBoolean("verifiedPlayable", false)
        val cmsType = obj.optString("cmsType", "Unknown").ifBlank { "Unknown" }

        // Deep clone and strip ephemeral cookies before import
        val clean = JSONObject(obj.toString())
        clean.put("id", id)
        clean.put("name", name)
        clean.put("mainUrl", mainUrl)
        clean.put("enabled", enabled)
        clean.optJSONObject("searchConfig")?.remove("autoCookie")
        clean.optJSONObject("savedSniffResult")?.remove("autoCookie")
        clean.optJSONObject("playbackVerification")?.remove("capturedCookies")

        return NativeImportedSitePreview(
            id = id,
            name = name,
            mainUrl = mainUrl,
            enabled = enabled,
            searchVerified = searchVerified,
            playbackVerified = playbackVerified,
            cmsType = cmsType,
            rawJson = clean,
        )
    }

    private fun suggestRepoSlug(label: String): String {
        val slug = label.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(36)
        return if (slug.isEmpty()) "cloudstream-imported-repo" else "cloudstream-$slug"
    }

    fun parseRepositoryZipBytes(bytes: ByteArray): Result<NativeParsedRepoImport> {
        if (bytes.isEmpty()) return Result.failure(IllegalArgumentException("所选文件为空，请选择导出的仓库 .zip 包"))
        if (bytes.size > MAX_REPO_ZIP_BYTES) return Result.failure(IllegalArgumentException("压缩包超过 25MB 大小限制，已拒绝解析"))

        val jsonFiles = LinkedHashMap<String, String>()
        var entryCount = 0
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > MAX_REPO_ZIP_ENTRIES) {
                        return Result.failure(IllegalArgumentException("压缩包内文件过多（>$MAX_REPO_ZIP_ENTRIES 项），超过安全上限"))
                    }
                    if (!entry.isDirectory) {
                        val normalized = entry.name.replace('\\', '/')
                        if (!normalized.contains("..") && !normalized.startsWith("/")) {
                            val parts = normalized.split('/').filter { it.isNotEmpty() }
                            if (parts.size <= 2) {
                                val base = parts.last().lowercase(Locale.US)
                                if (base in setOf("workspace-backup.json", "sources.json", "repo.json", "plugins.json")) {
                                    val baos = ByteArrayOutputStream()
                                    val buf = ByteArray(8192)
                                    var readTotal = 0
                                    while (true) {
                                        val n = zis.read(buf)
                                        if (n <= 0) break
                                        readTotal += n
                                        if (readTotal > MAX_REPO_JSON_BYTES) {
                                            return Result.failure(IllegalArgumentException("压缩包内的 $base 超过 5MB 限制"))
                                        }
                                        baos.write(buf, 0, n)
                                    }
                                    if (!jsonFiles.containsKey(base)) {
                                        jsonFiles[base] = baos.toString("UTF-8")
                                    }
                                }
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
        } catch (t: Throwable) {
            return Result.failure(IllegalArgumentException("无法读取压缩包，请确认选择的是有效的 .zip 仓库包"))
        }

        val warnings = ArrayList<String>()

        // 1. Prefer lossless workspace-backup.json
        val backupText = jsonFiles["workspace-backup.json"]
        if (backupText != null) {
            try {
                val backup = JSONObject(backupText)
                val ws = backup.optJSONObject("workspace")
                val sitesArr = ws?.optJSONArray("sites")
                if (ws != null && sitesArr != null) {
                    val cfg = ws.optJSONObject("config") ?: JSONObject()
                    val sites = ArrayList<NativeImportedSitePreview>()
                    for (i in 0 until sitesArr.length()) {
                        val sObj = sitesArr.optJSONObject(i) ?: continue
                        sanitizeSiteObject(sObj, i)?.let { sites.add(it) }
                    }
                    val skipped = sitesArr.length() - sites.size
                    if (skipped > 0) warnings.add("已跳过 $skipped 条网址无效或缺失的站点记录")
                    if (sites.isEmpty()) return Result.failure(IllegalArgumentException("备份包中没有找到有效的视频站点记录"))
                    val label = ws.optString("label", "").ifBlank { cfg.optString("name", "导入仓库") }
                    val category = ws.optString("category", "综合影视").ifBlank { "综合影视" }
                    val ghRepo = ws.optString("githubRepoName", "").ifBlank { suggestRepoSlug(label) }
                    return Result.success(
                        NativeParsedRepoImport(
                            sourceFormat = "backup",
                            label = label,
                            category = category,
                            githubRepoName = ghRepo,
                            author = cfg.optString("author", "CloudStreamForge"),
                            description = cfg.optString("description", ""),
                            repositoryUrl = safeHttpUrl(cfg.optString("repositoryUrl", "")),
                            baseRawUrl = safeHttpUrl(cfg.optString("baseRawUrl", "")),
                            sites = sites,
                            exportedAt = backup.optString("exportedAt", ""),
                            warnings = warnings,
                        )
                    )
                }
            } catch (t: Throwable) {
                warnings.add("无损备份文件读取失败（将改用 sources.json 解析）：${t.message}")
            }
        }

        // 2. Fallback: reconstruct from sources.json + repo.json + plugins.json
        val sourcesText = jsonFiles["sources.json"]
        val repoText = jsonFiles["repo.json"]
        val pluginsText = jsonFiles["plugins.json"]
        if (sourcesText == null && repoText == null && pluginsText == null) {
            return Result.failure(IllegalArgumentException("压缩包内未找到 workspace-backup.json、sources.json 或 repo.json"))
        }
        return try {
            val repoObj = repoText?.let { JSONObject(it) }
            val sourcesObj = sourcesText?.let { JSONObject(it) }
            val pluginsArr = pluginsText?.let { JSONArray(it) } ?: JSONArray()
            val rawSources = sourcesObj?.optJSONArray("sources") ?: JSONArray()
            if (rawSources.length() == 0) {
                return Result.failure(IllegalArgumentException("该压缩包未包含 sources.json 站点规则（仅含 repo.json 无法还原站点选择器）"))
            }
            val pluginMap = HashMap<String, JSONObject>()
            for (i in 0 until pluginsArr.length()) {
                val p = pluginsArr.optJSONObject(i) ?: continue
                val key = p.optString("internalName", "").trim().lowercase(Locale.US)
                if (key.isNotEmpty()) pluginMap[key] = p
            }
            val sites = ArrayList<NativeImportedSitePreview>()
            for (i in 0 until rawSources.length()) {
                val rule = rawSources.optJSONObject(i) ?: continue
                val merged = JSONObject(rule.toString())
                val key = rule.optString("internalName", "").trim().lowercase(Locale.US)
                pluginMap[key]?.let { plg ->
                    if (!merged.has("description")) merged.put("description", plg.optString("description", ""))
                    if (!merged.has("iconUrl")) merged.put("iconUrl", plg.optString("iconUrl", ""))
                }
                sanitizeSiteObject(merged, i)?.let { sites.add(it) }
            }
            if (sites.isEmpty()) return Result.failure(IllegalArgumentException("压缩包内未解析出任何有效站点"))
            val repoMeta = sourcesObj?.optJSONObject("repository")
            val label = repoMeta?.optString("name", "")?.ifBlank { null }
                ?: repoObj?.optString("name", "")?.ifBlank { null }
                ?: "导入仓库"
            val author = repoMeta?.optString("author", "")?.ifBlank { null } ?: "CloudStreamForge"
            val desc = repoMeta?.optString("description", "")?.ifBlank { null } ?: repoObj?.optString("description", "") ?: ""
            val firstList = repoObj?.optJSONArray("pluginLists")?.optString(0, "") ?: ""
            val baseRaw = safeHttpUrl(firstList).replace(Regex("/plugins\\.json(?:\\?.*)?$", RegexOption.IGNORE_CASE), "").trimEnd('/')
            warnings.add("当前为旧版导出包，已从 sources.json / repo.json / plugins.json 还原规则。")
            Result.success(
                NativeParsedRepoImport(
                    sourceFormat = "legacy",
                    label = label,
                    category = "综合影视",
                    githubRepoName = suggestRepoSlug(label),
                    author = author,
                    description = desc,
                    repositoryUrl = "",
                    baseRawUrl = baseRaw,
                    sites = sites,
                    exportedAt = sourcesObj?.optString("generatedAt", "") ?: "",
                    warnings = warnings,
                )
            )
        } catch (t: Throwable) {
            Result.failure(IllegalArgumentException("解析仓库 JSON 失败：${t.message}"))
        }
    }

    private fun fetchText(url: String, useProxy: Boolean): String {
        var conn: HttpURLConnection? = null
        return try {
            conn = ProxyRouter.openConnection(URL(url), useProxy)
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 9000
            conn.readTimeout = 12000
            conn.setRequestProperty("Accept", "application/json,text/plain,*/*")
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            if (conn.responseCode !in 200..399) throw IllegalStateException("HTTP ${conn.responseCode}")
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            conn.inputStream.use { ins ->
                while (total < MAX_REPO_JSON_BYTES) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
            }
            out.toString("UTF-8")
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    fun parseTextOrUrlImport(rawInput: String, useProxy: Boolean): Result<NativeParsedRepoImport> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("请输入订阅链接、JSON、M3U 或网址列表"))
        val warnings = ArrayList<String>()
        var payload = trimmed
        var fetchedBaseUrl = ""

        if ((trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) && !trimmed.contains('\n')) {
            return try {
                fetchedBaseUrl = trimmed
                payload = fetchText(trimmed, useProxy).trim()
                parsePayloadBody(payload, fetchedBaseUrl, useProxy, warnings)
            } catch (t: Throwable) {
                Result.failure(IllegalStateException("拉取远端订阅失败：${t.message ?: t.javaClass.simpleName}"))
            }
        }
        return parsePayloadBody(payload, fetchedBaseUrl, useProxy, warnings)
    }

    private fun parsePayloadBody(
        body: String,
        originUrl: String,
        useProxy: Boolean,
        warnings: MutableList<String>,
    ): Result<NativeParsedRepoImport> {
        // 1. JSON formats (workspace-backup, sources.json, repo.json, TVBox/CatVod, array of sites)
        if (body.startsWith("{") || body.startsWith("[")) {
            try {
                if (body.startsWith("[")) {
                    val arr = JSONArray(body)
                    val sites = ArrayList<NativeImportedSitePreview>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        sanitizeSiteObject(obj, i)?.let { sites.add(it) }
                    }
                    if (sites.isEmpty()) return Result.failure(IllegalArgumentException("JSON 数组中未找到有效站点"))
                    return Result.success(
                        NativeParsedRepoImport(
                            sourceFormat = "json-list",
                            label = "JSON 导入仓库",
                            category = "综合影视",
                            githubRepoName = suggestRepoSlug("json-import"),
                            author = "CloudStreamForge",
                            description = "由 JSON 站点数组解析导入",
                            repositoryUrl = "",
                            baseRawUrl = "",
                            sites = sites,
                            warnings = warnings,
                        )
                    )
                }
                val root = JSONObject(body)
                // workspace-backup.json
                root.optJSONObject("workspace")?.let { ws ->
                    val sitesArr = ws.optJSONArray("sites") ?: JSONArray()
                    val sites = (0 until sitesArr.length()).mapNotNull { i ->
                        sitesArr.optJSONObject(i)?.let { sanitizeSiteObject(it, i) }
                    }
                    if (sites.isNotEmpty()) {
                        val cfg = ws.optJSONObject("config") ?: JSONObject()
                        val label = ws.optString("label", cfg.optString("name", "备份仓库"))
                        return Result.success(
                            NativeParsedRepoImport(
                                sourceFormat = "backup",
                                label = label,
                                category = ws.optString("category", "综合影视"),
                                githubRepoName = ws.optString("githubRepoName", suggestRepoSlug(label)),
                                author = cfg.optString("author", "CloudStreamForge"),
                                description = cfg.optString("description", ""),
                                repositoryUrl = safeHttpUrl(cfg.optString("repositoryUrl", "")),
                                baseRawUrl = safeHttpUrl(cfg.optString("baseRawUrl", "")),
                                sites = sites,
                                exportedAt = root.optString("exportedAt", ""),
                                warnings = warnings,
                            )
                        )
                    }
                }
                // repo.json -> auto-follow sibling sources.json or pluginLists
                val pluginLists = root.optJSONArray("pluginLists")
                if (pluginLists != null && pluginLists.length() > 0 && root.optJSONArray("sources") == null) {
                    val firstList = pluginLists.optString(0, "").trim()
                    val baseRaw = safeHttpUrl(firstList).replace(Regex("/plugins\\.json(?:\\?.*)?$", RegexOption.IGNORE_CASE), "").trimEnd('/')
                    val trySourcesUrl = if (baseRaw.isNotEmpty()) "$baseRaw/sources.json" else ""
                    if (trySourcesUrl.isNotEmpty()) {
                        try {
                            val srcBody = fetchText(trySourcesUrl, useProxy).trim()
                            warnings.add("已自动从 repo.json 追踪关联 sources.json")
                            return parsePayloadBody(srcBody, trySourcesUrl, useProxy, warnings)
                        } catch (_: Throwable) {
                            warnings.add("repo.json 未找到同目录 sources.json，尝试解析 plugins.json")
                        }
                    }
                    if (firstList.startsWith("http", true)) {
                        try {
                            val plgBody = fetchText(firstList, useProxy).trim()
                            val plgArr = JSONArray(plgBody)
                            val sites = (0 until plgArr.length()).mapNotNull { i ->
                                val p = plgArr.optJSONObject(i) ?: return@mapNotNull null
                                val repo = safeHttpUrl(p.optString("repositoryUrl", ""))
                                val url = safeHttpUrl(p.optString("url", "")).ifEmpty { repo }
                                if (url.isEmpty()) return@mapNotNull null
                                val synthetic = JSONObject(p.toString()).put("mainUrl", url)
                                sanitizeSiteObject(synthetic, i)
                            }
                            if (sites.isNotEmpty()) {
                                val label = root.optString("name", "CloudStream 订阅库")
                                return Result.success(
                                    NativeParsedRepoImport(
                                        sourceFormat = "remote-repo",
                                        label = label,
                                        category = "综合影视",
                                        githubRepoName = suggestRepoSlug(label),
                                        author = "CloudStream",
                                        description = root.optString("description", ""),
                                        repositoryUrl = "",
                                        baseRawUrl = baseRaw,
                                        sites = sites,
                                        warnings = warnings,
                                    )
                                )
                            }
                        } catch (_: Throwable) {
                        }
                    }
                }
                // sources.json / TVBox sites
                val arr = root.optJSONArray("sources") ?: root.optJSONArray("sites")
                if (arr != null) {
                    val sites = ArrayList<NativeImportedSitePreview>()
                    for (i in 0 until arr.length()) {
                        val s = arr.optJSONObject(i) ?: continue
                        val normalized = JSONObject(s.toString())
                        // TVBox compatibility: api -> mainUrl / apiEndpoint
                        if (!normalized.has("mainUrl") && normalized.has("api")) {
                            val apiVal = normalized.optString("api", "")
                            if (apiVal.startsWith("http", true)) {
                                normalized.put("mainUrl", apiVal)
                                normalized.put("apiEndpoint", apiVal)
                            }
                        }
                        sanitizeSiteObject(normalized, i)?.let { sites.add(it) }
                    }
                    if (sites.isNotEmpty()) {
                        val meta = root.optJSONObject("repository")
                        val label = meta?.optString("name", "")?.ifBlank { null } ?: "导入源库"
                        return Result.success(
                            NativeParsedRepoImport(
                                sourceFormat = if (originUrl.isNotEmpty()) "remote-repo" else "json-list",
                                label = label,
                                category = "综合影视",
                                githubRepoName = suggestRepoSlug(label),
                                author = meta?.optString("author", "CloudStreamForge") ?: "CloudStreamForge",
                                description = meta?.optString("description", "") ?: "",
                                repositoryUrl = "",
                                baseRawUrl = originUrl.substringBeforeLast('/', ""),
                                sites = sites,
                                warnings = warnings,
                            )
                        )
                    }
                }
            } catch (t: Throwable) {
                return Result.failure(IllegalArgumentException("JSON 格式解析失败：${t.message}"))
            }
        }

        // 2. M3U / M3U8 playlist or plain URL lines
        val sites = ArrayList<NativeImportedSitePreview>()
        val lines = body.split(Regex("\\r?\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        var pendingName = ""
        for (line in lines) {
            if (line.startsWith("#EXTINF", ignoreCase = true)) {
                pendingName = line.substringAfterLast(',', "").trim()
                continue
            }
            if (line.startsWith("#")) continue
            val urlM = Regex("https?://[^\\s\"'<>]+", RegexOption.IGNORE_CASE).find(line) ?: continue
            val url = safeHttpUrl(urlM.value)
            if (url.isEmpty()) continue
            val host = try { URL(url).host.removePrefix("www.") } catch (_: Throwable) { "site-${sites.size + 1}" }
            val name = pendingName.ifEmpty { host }
            pendingName = ""
            val obj = JSONObject().apply {
                put("name", name)
                put("mainUrl", url)
                put("enabled", true)
            }
            sanitizeSiteObject(obj, sites.size)?.let { sites.add(it) }
        }
        if (sites.isEmpty()) {
            return Result.failure(IllegalArgumentException("未在输入内容中识别到有效的站点、JSON 或网址"))
        }
        return Result.success(
            NativeParsedRepoImport(
                sourceFormat = if (body.contains("#EXTM3U", true)) "m3u" else "json-list",
                label = if (body.contains("#EXTM3U", true)) "M3U 播放源库" else "网址批量导入",
                category = "综合影视",
                githubRepoName = suggestRepoSlug("url-batch"),
                author = "CloudStreamForge",
                description = "解析自文本/M3U 列表",
                repositoryUrl = "",
                baseRawUrl = "",
                sites = sites,
                warnings = warnings,
            )
        )
    }

    fun validateGitHubRepoName(raw: String): Pair<Boolean, String> {
        val clean = raw.trim()
        if (clean.isEmpty()) return false to "请填写 GitHub 仓库名"
        if (clean.length > 80) return false to "仓库名长度不能超过 80 字符"
        if (!Regex("^[A-Za-z0-9._-]+$").matches(clean)) return false to "仓库名仅允许字母、数字、点、下划线和短横线"
        return true to clean
    }
}

// =============================================================================
// ITEM 5: Silent Sniff Template & Adblock Bypass Engine
// =============================================================================

data class NativeAdblockBypassSignals(
    val cookies: List<String>,
    val beaconEndpoints: List<Pair<String, String>>, // url to method ("GET"|"POST")
)

data class NativeVerifiedSniffRoute(
    val serverLabel: String,
    val streamUrl: String,
    val streamType: String,
    val embedUrl: String = "",
    val referer: String = "",
    val userAgent: String = "",
    val cookie: String = "",
    val decryptionChain: List<String> = emptyList(),
    val playable: Boolean = true,
    val isAdSuspect: Boolean = false,
    val isShortClip: Boolean = false,
    val contentLengthBytes: Long = 0L,
    val durationSeconds: Int = 0,
    val latencyMs: Long = 0L,
    val statusText: String = "",
    val origin: String = "",
    val preferNoReferer: Boolean = false,
)

data class NativeSilentSniffReport(
    val targetUrl: String,
    val title: String,
    val status: String, // "playable" | "partial" | "failed"
    val playableCount: Int,
    val totalRoutesTested: Int,
    val bestRoute: NativeVerifiedSniffRoute?,
    val routes: List<NativeVerifiedSniffRoute>,
    val challengeDetected: Boolean,
    val shouldPromptBrowser: Boolean,
    val adblockBypassApplied: Boolean,
    val adblockSignals: NativeAdblockBypassSignals,
    val totalElapsedMs: Long,
    val summaryText: String,
    val logs: List<String>,
)

object NativeSilentSniffAndAdblockEngine {

    private const val TINY_AD_MP4_BYTES = 5L * 1024L * 1024L
    private const val REAL_FEATURE_MP4_BYTES = 25L * 1024L * 1024L
    private const val TINY_AD_DURATION_SEC = 60
    private const val REAL_FEATURE_DURATION_SEC = 180

    private val SAFE_ADBLOCK_COOKIE_RE = Regex(
        "^(?:ab|adb|adblock|ad_block|noad|no_ad|ads_ok|ad_ok|anti_?ad|ad_?check|player_?ok|ab_?pass|ab_?ok)$",
        RegexOption.IGNORE_CASE,
    )
    private val AD_URL_RE = Regex(
        "(?:^|[/_.-])(?:ads?|advert|preroll|midroll|sponsor|promo|teaser|banner|doubleclick|googlesyndication|adserver)(?:[/_.-]|$)",
        RegexOption.IGNORE_CASE,
    )
    private val warmedOrigins = ConcurrentHashMap<String, Long>()

    val ADBLOCK_PARAM_STAGES = listOf(
        "ab=0" to mapOf("ab" to "0"),
        "ab=0,adb=0,adblock=0,noad=1" to mapOf("ab" to "0", "adb" to "0", "adblock" to "0", "noad" to "1"),
    )

    private fun resolveActivity(ctx: Context?): Activity? {
        var cur: Context? = ctx
        var depth = 0
        while (cur != null && depth < 12) {
            if (cur is Activity) return cur
            cur = if (cur is ContextWrapper) cur.baseContext else null
            depth++
        }
        return null
    }

    private fun normalizeOrigin(rawUrl: String): String? = try {
        val u = URL(rawUrl.trim())
        if (!u.protocol.equals("http", true) && !u.protocol.equals("https", true)) null
        else {
            val port = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
            "${u.protocol.lowercase(Locale.US)}://${u.host.lowercase(Locale.US)}$port"
        }
    } catch (_: Throwable) {
        null
    }

    fun markAdblockWarmed(rawUrl: String) {
        normalizeOrigin(rawUrl)?.let { warmedOrigins[it] = System.currentTimeMillis() }
    }

    fun isAdblockWarmed(rawUrl: String): Boolean = normalizeOrigin(rawUrl)?.let { warmedOrigins.containsKey(it) } == true

    fun listWarmedOrigins(): List<Pair<String, Long>> =
        warmedOrigins.entries.map { it.key to it.value }.sortedByDescending { it.second }

    fun clearAllAdblockWarmed() {
        warmedOrigins.clear()
    }

    fun isAdblockErrorPayload(rawText: String): Boolean =
        Regex("e?_?adblock|\"adblock\"\\s*:\\s*true", RegexOption.IGNORE_CASE).containsMatchIn(rawText)

    fun extractAdblockBypassSignals(scriptSource: String, originUrl: String): NativeAdblockBypassSignals {
        if (scriptSource.isBlank()) return NativeAdblockBypassSignals(emptyList(), emptyList())
        val cookies = ArrayList<String>()
        val seenCookies = HashSet<String>()
        val cookieRe = Regex("document\\.cookie\\s*=\\s*[\"']([^\"';]+)(?:;[^\"']*)?[\"']", RegexOption.IGNORE_CASE)
        for (m in cookieRe.findAll(scriptSource)) {
            val pair = m.groupValues[1].trim()
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val name = pair.substring(0, eq).trim()
            val value = pair.substring(eq + 1).trim()
            if (name.isEmpty() || value.isEmpty() || value.length > 32) continue
            if (!SAFE_ADBLOCK_COOKIE_RE.matches(name)) continue
            if (Regex("[^\\w.-]").containsMatchIn(value)) continue
            if (seenCookies.add(name.lowercase(Locale.US))) {
                cookies.add("$name=$value")
            }
        }

        val beacons = ArrayList<Pair<String, String>>()
        val seenEp = HashSet<String>()
        val origin = normalizeOrigin(originUrl)
        if (origin != null) {
            val epRe = Regex(
                "(?:fetch\\s*\\(\\s*|\\$\\.(?:(post|get)|ajax)\\s*\\(\\s*(?:\\{[^}]{0,120}\\burl\\s*:\\s*)?)['\"](/(?:ajax|api)/[a-z0-9/_-]*(?:adblock|ad[_-]?check|ab[_-]?check|ab[_-]?pass|noad|anti[_-]?ad|\\bab\\b)[a-z0-9/_-]*)['\"]",
                RegexOption.IGNORE_CASE,
            )
            for (m in epRe.findAll(scriptSource)) {
                if (beacons.size >= 3) break
                val path = m.groupValues[2].trim()
                if (path.isEmpty() || Regex("player|search|login|logout|delete|remove", RegexOption.IGNORE_CASE).containsMatchIn(path)) continue
                val fullUrl = "$origin${if (path.startsWith("/")) "" else "/"}$path"
                val ctx = scriptSource.substring(max(0, m.range.first - 40), min(scriptSource.length, m.range.first + 240))
                val isPost = m.groupValues[1].equals("post", true) || Regex("\\b(?:method|type)\\s*:\\s*['\"]POST['\"]", RegexOption.IGNORE_CASE).containsMatchIn(ctx)
                val method = if (isPost) "POST" else "GET"
                if (seenEp.add("$method:$fullUrl")) {
                    beacons.add(fullUrl to method)
                }
            }
        }
        return NativeAdblockBypassSignals(cookies, beacons)
    }

    fun isLikelyAdStreamUrl(url: String): Boolean = AD_URL_RE.containsMatchIn(url)

    fun runNativeSilentSniffPipeline(
        context: Context,
        targetUrl: String,
        title: String,
        useProxy: Boolean,
        skipHttpStage: Boolean = false,
    ): NativeSilentSniffReport {
        val started = System.currentTimeMillis()
        val logs = ArrayList<String>()
        val cleanUrl = targetUrl.trim()
        NativeStore.loadAdFilterConfig(context)
        val liveTinyMp4Bytes = NativeBrowserPlugin.getTinyAdMp4MaxBytes()
        val liveRealMp4Bytes = NativeBrowserPlugin.getRealFeatureMp4MinBytes()
        val liveTinyDurSec = NativeBrowserPlugin.getTinyAdDurationSec().roundToInt().coerceAtLeast(0)
        val liveRealDurSec = NativeBrowserPlugin.getRealFeatureDurationSec().roundToInt().coerceAtLeast(30)
        if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) {
            return NativeSilentSniffReport(
                targetUrl = cleanUrl,
                title = title,
                status = "failed",
                playableCount = 0,
                totalRoutesTested = 0,
                bestRoute = null,
                routes = emptyList(),
                challengeDetected = false,
                shouldPromptBrowser = false,
                adblockBypassApplied = false,
                adblockSignals = NativeAdblockBypassSignals(emptyList(), emptyList()),
                totalElapsedMs = 1L,
                summaryText = "请输入有效的 http/https 播放页或详情页链接",
                logs = listOf("无效链接"),
            )
        }

        // 1. Fetch HTML & extract Adblock bypass signals (skipped when caller requests direct WebView sniff matching Web)
        var html = ""
        var challengeDetected = false
        var adSignals = NativeAdblockBypassSignals(emptyList(), emptyList())
        var adBypassApplied = false
        val candidates = ArrayList<NativeVerifiedSniffRoute>()
        val seenUrls = HashSet<String>()
        if (!skipHttpStage) {
            var conn: HttpURLConnection? = null
            try {
                conn = ProxyRouter.openConnection(URL(cleanUrl), useProxy)
                conn.requestMethod = "GET"
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 9000
                conn.readTimeout = 12000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                val code = conn.responseCode
                val stream = if (code in 200..399) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                html = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(900_000) } ?: ""
                logs.add("HTTP 抓页完成 (HTTP $code, ${html.length} 字符)")
                if (code == 403 || code == 503 || Regex("cf-browser-verification|challenges\\.cloudflare|just a moment|turnstile", RegexOption.IGNORE_CASE).containsMatchIn(html)) {
                    challengeDetected = true
                    logs.add("检测到人机验证/Cloudflare 护盾信号")
                }
                adSignals = extractAdblockBypassSignals(html, cleanUrl)
                if (adSignals.cookies.isNotEmpty() || adSignals.beaconEndpoints.isNotEmpty() || isAdblockErrorPayload(html)) {
                    adBypassApplied = true
                    markAdblockWarmed(cleanUrl)
                    logs.add("触发反屏蔽预热：Cookie ${adSignals.cookies.size} 项 · Beacon ${adSignals.beaconEndpoints.size} 个")
                    for ((bUrl, method) in adSignals.beaconEndpoints) {
                        try {
                            val bConn = ProxyRouter.openConnection(URL(bUrl), useProxy)
                            bConn.requestMethod = method
                            bConn.connectTimeout = 3500
                            bConn.readTimeout = 4500
                            bConn.setRequestProperty("Referer", cleanUrl)
                            if (adSignals.cookies.isNotEmpty()) bConn.setRequestProperty("Cookie", adSignals.cookies.joinToString("; "))
                            val bCode = bConn.responseCode
                            bConn.disconnect()
                            logs.add("反屏蔽信标 $method $bUrl -> HTTP $bCode")
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (t: Throwable) {
                logs.add("直连抓页异常：${t.message ?: t.javaClass.simpleName}")
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
            }

            // 2. Run 7-stage fast decrypt on fetched HTML + 1-hop iframe
            val parsedHost = try {
                URL(cleanUrl).host.orEmpty().lowercase(Locale.US)
            } catch (_: Throwable) {
                ""
            }
            val safeSiteName = title.ifBlank { "静默嗅探" }
            val dummySite = NativeSiteItem(
                id = "silent-sniff",
                name = safeSiteName,
                baseUrl = cleanUrl,
                host = parsedHost,
                enabled = true,
                useProxy = useProxy,
                ruleCount = 0,
                playableVerified = false,
                summaryLine = "$parsedHost · 静默嗅探",
                searchBlob = "$safeSiteName $parsedHost $cleanUrl".lowercase(Locale.US),
                rawJson = JSONObject().put("mainUrl", cleanUrl).put("useProxy", useProxy),
            )
            val fastReport = NativeKeystoreAndBrainEngine.runFastEpisodeDecryptPipeline(dummySite, cleanUrl)
            logs.addAll(fastReport.traceLogs)

            // 3. Probe each discovered stream for real length/latency & classify ad vs real feature
            val combinedCookieHttp = adSignals.cookies.joinToString("; ")
            val fallbackExtract = if (fastReport.streams.isEmpty() && html.isNotEmpty()) {
                NativeKeystoreAndBrainEngine.extractFastEpisodeStreamFromHtml(html, cleanUrl)
            } else {
                null
            }
            val rawStreamUrls = fastReport.streams.ifEmpty { fallbackExtract?.streams ?: emptyList() }
            val methodChain = (fastReport.methods + (fallbackExtract?.methods ?: emptyList()))
                .distinct()
                .ifEmpty { listOf("HTML/Iframe 解析") }

            for ((idx, streamUrl) in rawStreamUrls.take(8).withIndex()) {
                if (!seenUrls.add(streamUrl)) continue
                val streamType = when {
                    NativeStore.isHlsStreamUrl(streamUrl) -> "hls"
                    streamUrl.contains(".mpd", ignoreCase = true) -> "dash"
                    else -> "mp4"
                }
                val hdrs = LinkedHashMap<String, String>()
                hdrs["Referer"] = cleanUrl
                if (combinedCookieHttp.isNotBlank()) hdrs["Cookie"] = combinedCookieHttp
                val diag = NativeVideoSpecsAndProfileEngine.probeLiveStreamSpecsAndContainer(streamUrl, hdrs, useProxy)
                val bytesLen = diag.container.contentLengthBytes
                val isAd = isLikelyAdStreamUrl(streamUrl) ||
                    NativeStore.isLikelyAdOrPreviewStreamUrl(streamUrl) ||
                    (liveTinyMp4Bytes > 0L && bytesLen in 1L until liveTinyMp4Bytes && streamType == "mp4")
                val isReal = !isAd && (bytesLen >= liveRealMp4Bytes || (diag.ok && streamType == "hls"))
                val isShort = !isAd && !isReal && bytesLen in max(1L, liveTinyMp4Bytes) until liveRealMp4Bytes
                val sizeTag = if (bytesLen > 0L) " · ${NativeStore.formatBytes(bytesLen)}" else ""
                val statusTxt = when {
                    isAd -> "疑似动态广告/短片$sizeTag（已自动降权）"
                    isReal && diag.ok -> "已验证正片流$sizeTag · ${diag.latencyMs}ms"
                    isShort -> "疑似较短片段$sizeTag · ${diag.latencyMs}ms"
                    diag.ok -> "可连通流$sizeTag · ${diag.latencyMs}ms"
                    else -> "探测异常 (HTTP ${diag.httpStatus})：${diag.error}"
                }
                candidates.add(
                    NativeVerifiedSniffRoute(
                        serverLabel = "静默嗅探 ${idx + 1}",
                        streamUrl = streamUrl,
                        streamType = streamType,
                        referer = cleanUrl,
                        cookie = combinedCookieHttp,
                        decryptionChain = listOf("后台静默嗅探模板") + methodChain + if (adBypassApplied) listOf("反屏蔽预热") else emptyList(),
                        playable = diag.ok && !isAd,
                        isAdSuspect = isAd,
                        isShortClip = isShort,
                        contentLengthBytes = bytesLen,
                        latencyMs = diag.latencyMs,
                        statusText = statusTxt,
                    )
                )
            }
        }
        val combinedCookie = adSignals.cookies.joinToString("; ")

        // Stage 2B: Hidden Chromium WebView Silent Sniff (full Web-parity embed drill + JS/HLS interception)
        val hasVerifiedHttpFeature = candidates.any { it.playable && !it.isAdSuspect && !it.isShortClip }
        val hostActivity = resolveActivity(context)
        if (!hasVerifiedHttpFeature && hostActivity != null && !hostActivity.isFinishing && !hostActivity.isDestroyed) {
            val wvStart = System.currentTimeMillis()
            logs.add(
                if (skipHttpStage) "直进后台隐藏 WebView 静默嗅探（与 Web 版一致）..."
                else "HTTP 阶段未拿到可用正片，启动后台隐藏 WebView 静默嗅探..."
            )
            val siteOriginRef = normalizeOrigin(cleanUrl)?.let { "$it/" } ?: cleanUrl
            val latch = CountDownLatch(1)
            var sniffJson: JSONObject? = null
            try {
                NativeBrowserPlugin.sniffPlaybackForNative(
                    hostActivity,
                    cleanUrl,
                    siteOriginRef,
                    "mobile",
                    combinedCookie,
                    useProxy,
                    14500,
                ) { res ->
                    sniffJson = res
                    latch.countDown()
                }
                // Wait strictly longer than sniffPlaybackForNative's 24s max embed drill-in deadline so iframe capture never cuts off early
                latch.await(26L, TimeUnit.SECONDS)
            } catch (t: Throwable) {
                logs.add("隐藏 WebView 静默嗅探异常：${t.message ?: t.javaClass.simpleName}")
            }
            val wvElapsed = max(1L, System.currentTimeMillis() - wvStart)
            val res = sniffJson
            if (res != null) {
                if (res.optBoolean("challengeDetected", false)) {
                    challengeDetected = true
                }
                val wvLogs = res.optJSONArray("logs")
                if (wvLogs != null) {
                    for (i in 0 until min(wvLogs.length(), 16)) {
                        val line = wvLogs.optString(i, "").trim()
                        if (line.isNotEmpty()) logs.add("[WV] $line")
                    }
                }
                val wvCookies = res.optString("cookies", "").trim()
                val wvUa = res.optString("userAgent", "").trim()
                val wvStreams = res.optJSONArray("streams")
                if (wvStreams != null) {
                    var addedWv = 0
                    val probeFallbackCandidates = ArrayList<NativeVerifiedSniffRoute>()
                    for (i in 0 until wvStreams.length()) {
                        val sObj = wvStreams.optJSONObject(i) ?: continue
                        val sUrl = sObj.optString("streamUrl", "").trim()
                        if (sUrl.isEmpty() || !seenUrls.add(sUrl)) continue
                        val probeStatus = sObj.optString("probeStatus", "").trim()
                        val deadStream = sObj.optBoolean("deadStream", false) || probeStatus == "dead_stream"
                        val sTypeRaw = sObj.optString("streamType", "").trim().lowercase(Locale.US)
                        val sType = when {
                            sTypeRaw == "hls" || NativeStore.isHlsStreamUrl(sUrl) -> "hls"
                            sTypeRaw == "dash" || sUrl.contains(".mpd", ignoreCase = true) -> "dash"
                            else -> "mp4"
                        }
                        val bytesLen = sObj.optLong("contentLengthBytes", 0L)
                        val durSec = sObj.optDouble("durationSec", 0.0).roundToInt().coerceAtLeast(0)
                        val adSuspect = sObj.optBoolean("adSuspect", false) ||
                            probeStatus == "tiny_ad_clip" ||
                            isLikelyAdStreamUrl(sUrl) ||
                            NativeStore.isLikelyAdOrPreviewStreamUrl(sUrl) ||
                            (liveTinyMp4Bytes > 0L && sType == "mp4" && bytesLen in 1L until liveTinyMp4Bytes) ||
                            (liveTinyDurSec > 0 && durSec in 1 until liveTinyDurSec)
                        if (adSuspect) continue
                        val segReachable = sObj.optBoolean("segmentReachable", false)
                        val preferNoRef = sObj.optBoolean("preferNoReferer", false)
                        val sRef = if (preferNoRef) "" else sObj.optString("referer", cleanUrl).trim().ifBlank { cleanUrl }
                        val sOrigin = if (preferNoRef) "" else sObj.optString("origin", "").trim()
                        val sUa = sObj.optString("userAgent", wvUa).trim().ifBlank { wvUa }
                        val resLabel = sObj.optString("resolutionLabel", "").trim()
                        val srvLabel = sObj.optString("serverLabel", "").trim().ifBlank { "静默内核 ${addedWv + 1}" }
                        val isShort = probeStatus == "short_clip" ||
                            (sType == "mp4" && bytesLen in 1L until liveRealMp4Bytes) ||
                            (durSec in 1 until liveRealDurSec)
                        val playable = !deadStream && (segReachable || probeStatus == "verified_real" || sType == "hls" || bytesLen >= liveRealMp4Bytes || durSec >= liveRealDurSec)
                        val parts = ArrayList<String>()
                        parts.add(if (playable) "后台静默已验证正片" else if (deadStream) "需浏览器内核中继播放" else "后台静默捕获流")
                        if (resLabel.isNotEmpty()) parts.add(resLabel)
                        if (durSec > 0) parts.add("${durSec / 60}m${durSec % 60}s")
                        else if (bytesLen > 0L) parts.add(NativeStore.formatBytes(bytesLen))
                        parts.add(sType.uppercase(Locale.US))
                        val route = NativeVerifiedSniffRoute(
                            serverLabel = srvLabel,
                            streamUrl = sUrl,
                            streamType = sType,
                            embedUrl = sRef,
                            referer = sRef,
                            userAgent = sUa,
                            cookie = wvCookies.ifBlank { combinedCookie },
                            decryptionChain = listOf("隐藏WebView静默嗅探") + if (adBypassApplied) listOf("反屏蔽预热") else emptyList(),
                            playable = playable || (deadStream && (sType == "hls" || sType == "dash")),
                            isAdSuspect = false,
                            isShortClip = isShort,
                            contentLengthBytes = bytesLen,
                            durationSeconds = durSec,
                            latencyMs = wvElapsed,
                            statusText = parts.joinToString(" · "),
                            origin = sOrigin,
                            preferNoReferer = preferNoRef,
                        )
                        if (deadStream) {
                            // Keep non-ad HLS/DASH streams blocked only by Java HTTP probe (e.g. Cloudflare/f4splay TLS check)
                            // so Chromium WebViewStreamRelay in LocalMediaProxy can still play them cleanly (matching Web's pickBestStream)
                            if (sType == "hls" || sType == "dash") {
                                probeFallbackCandidates.add(route)
                            }
                        } else {
                            candidates.add(route)
                            addedWv++
                        }
                    }
                    if (addedWv == 0 && probeFallbackCandidates.isNotEmpty()) {
                        candidates.addAll(probeFallbackCandidates)
                        addedWv = probeFallbackCandidates.size
                        logs.add("隐藏 WebView 保留 ${probeFallbackCandidates.size} 条需内核中继的 HLS/DASH 候选流（防 TLS 探测误杀）")
                    }
                    logs.add("隐藏 WebView 静默嗅探完成 (${wvElapsed}ms)：筛选出 $addedWv 条非广告正片流")
                }
            }
        }

        // 4. Rank routes: verified playable non-ad fastest first, ad suspects filtered out when feature exists
        val nonAdCandidates = candidates.filter { !it.isAdSuspect }
        val ranked = nonAdCandidates.sortedWith(
            compareBy<NativeVerifiedSniffRoute>(
                { if (it.playable && !it.isShortClip) 0 else if (it.playable) 1 else 2 },
                { if (it.streamType == "hls") 0 else 1 },
                { -it.durationSeconds },
                { -it.contentLengthBytes },
                { if (it.latencyMs > 0L) it.latencyMs else 99_999L },
            )
        )
        val fullPlayable = ranked.filter { it.playable && !it.isShortClip }
        val best = fullPlayable.firstOrNull() ?: ranked.firstOrNull()
        val elapsed = max(1L, System.currentTimeMillis() - started)
        val shouldPrompt = shouldPromptVisibleChallengeBrowser(
            challengeExpired = challengeDetected,
            routes = ranked,
            skipAutoBrowserPrompt = false,
        )
        val summary = when {
            fullPlayable.isNotEmpty() -> "静默嗅探成功：${fullPlayable.size} 条可用正片 · 最佳 ${fullPlayable.first().latencyMs}ms"
            shouldPrompt -> "检测到人机验证，需打开内置浏览器过一次验证"
            ranked.isNotEmpty() -> "捕获 ${ranked.size} 条候选流（疑似短片/广告或需校验）"
            else -> "未捕获直链（该站可能需要内置浏览器执行前端 JS 渲染）"
        }
        return NativeSilentSniffReport(
            targetUrl = cleanUrl,
            title = title.ifBlank { "静默嗅探结果" },
            status = if (fullPlayable.isNotEmpty()) "playable" else if (ranked.isNotEmpty()) "partial" else "failed",
            playableCount = ranked.count { it.playable },
            totalRoutesTested = ranked.size,
            bestRoute = best,
            routes = ranked,
            challengeDetected = challengeDetected,
            shouldPromptBrowser = shouldPrompt,
            adblockBypassApplied = adBypassApplied,
            adblockSignals = adSignals,
            totalElapsedMs = elapsed,
            summaryText = summary,
            logs = logs,
        )
    }

    /**
     * Returns true when a site declares requiresWebView without a dedicated dynamic player API endpoint,
     * so callers should bypass redundant HTTP parsing and jump straight to silent WebView sniffing.
     */
    fun shouldPreferDirectSilentSniff(
        requiresWebView: Boolean,
        dynamicPlayerEndpoint: String?,
    ): Boolean {
        return requiresWebView && dynamicPlayerEndpoint.isNullOrBlank()
    }

    /**
     * Returns true only when an anti-bot challenge expired AND no verified full-length non-ad stream exists.
     */
    fun shouldPromptVisibleChallengeBrowser(
        challengeExpired: Boolean,
        routes: List<NativeVerifiedSniffRoute>,
        skipAutoBrowserPrompt: Boolean = false,
    ): Boolean {
        if (skipAutoBrowserPrompt || !challengeExpired) return false
        val fullLengthCount = routes.count { it.playable && !it.isAdSuspect && !it.isShortClip }
        return fullLengthCount == 0
    }
}
