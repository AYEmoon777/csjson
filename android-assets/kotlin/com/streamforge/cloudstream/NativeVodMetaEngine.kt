package com.streamforge.cloudstream

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Single structured metadata field extracted from a video detail page (Director, Studio, Label, etc.). */
data class NativeMetaField(
    val rawKey: String,
    val label: String,
    val value: String,
    val isCustom: Boolean = false,
)

/** Per-site smart category memory profile bound to a normalized host / site domain. */
data class NativeSiteMetaProfile(
    val host: String,
    val siteName: String = "",
    val siteId: String = "",
    val labelAliases: Map<String, String> = emptyMap(),
    val ignoredKeys: List<String> = emptyList(),
    val customKeys: List<String> = emptyList(),
    val updatedAtMs: Long = 0L,
)

/**
 * Intelligent multilingual (EN / ZH / JA) metadata extraction engine with:
 * 1. JSON-LD, <dl>/<dt>/<dd>, <table>/<th>/<td>, and contiguous Key:Value block recognition
 * 2. Inline multi-field summary splitting (e.g. "Actress: ... Studio: ... Runtime: ... Genres: ...")
 * 3. Per-site persistent category memory (rename, ignore, custom keys) bound to site host & backup JSON
 */
object NativeVodMetaEngine {
    private const val FILE_SITE_META_PROFILES = "site_meta_profiles_v1.json"
    private const val MAX_SCAN_CHARS = 300_000
    private val lock = Any()

    @Volatile
    private var loadedProfiles: MutableMap<String, NativeSiteMetaProfile>? = null

    private data class CanonicalSpec(
        val canonicalKey: String,
        val defaultLabel: String,
        val order: Int,
        val aliases: Set<String>,
    )

    private val CANONICAL_SPECS = listOf(
        CanonicalSpec(
            canonicalKey = "code",
            defaultLabel = "番号",
            order = 10,
            aliases = setOf(
                "code", "id", "dvd id", "jav id", "video id", "number", "no", "no.", "catalog", "catalog no",
                "番号", "编号", "识别码", "品番", "作品番号", "識別番号", "商品番号", "メーカー品番",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "quality",
            defaultLabel = "画质",
            order = 20,
            aliases = setOf(
                "quality", "resolution", "definition", "video quality", "format",
                "画质", "清晰度", "分辨率", "格式", "画質", "解像度", "映像",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "runtime",
            defaultLabel = "时长",
            order = 30,
            aliases = setOf(
                "runtime", "runtimes", "duration", "length", "running time", "play time", "time",
                "时长", "片长", "时间", "播放时长", "再生時間", "収録時間", "上映時間", "時間",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "release",
            defaultLabel = "发行日期",
            order = 40,
            aliases = setOf(
                "release", "release date", "released", "date", "air date", "published", "publish date",
                "upload date", "added", "premiere", "year",
                "发行日期", "发行时间", "发布日期", "上映日期", "上映", "首播", "更新日期", "年代", "年份",
                "発売日", "配信開始日", "配信日", "公開日", "リリース日", "公開年",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "director",
            defaultLabel = "导演",
            order = 50,
            aliases = setOf(
                "director", "directors", "directed by", "filmmaker",
                "导演", "執導", "监督", "監督", "演出", "ディレクター",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "studio",
            defaultLabel = "片商",
            order = 60,
            aliases = setOf(
                "studio", "studios", "maker", "makers", "production", "production company", "company",
                "producer", "produced by",
                "片商", "制作商", "制作公司", "出品", "出品方", "製作",
                "メーカー", "制作会社", "スタジオ", "プロダクション", "製作会社",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "label",
            defaultLabel = "厂牌",
            order = 70,
            aliases = setOf(
                "label", "labels", "publisher", "distributor", "brand", "imprint", "network",
                "厂牌", "发行商", "发行方", "发行", "品牌", "频道",
                "レーベル", "ブランド", "発売元", "配信元", "配給",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "series",
            defaultLabel = "系列",
            order = 80,
            aliases = setOf(
                "series", "collection", "franchise", "set",
                "系列", "合集", "シリーズ", "コレクション",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "cast",
            defaultLabel = "演员",
            order = 90,
            aliases = setOf(
                "cast", "casts", "actress", "actresses", "jav actress", "actor", "actors",
                "star", "stars", "starring", "performer", "performers", "model", "models", "idol",
                "主演", "演员", "艺人", "女优", "男优", "参演", "声优", "配音",
                "出演", "出演者", "女優", "男優", "キャスト", "モデル", "タレント",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "genre",
            defaultLabel = "分类标签",
            order = 100,
            aliases = setOf(
                "genre", "genres", "category", "categories", "tag", "tags", "type", "movies genres", "movie genres",
                "theme", "themes", "keywords",
                "类型", "分类", "类别", "标签", "题材", "风格", "剧情类型", "关键词",
                "ジャンル", "カテゴリー", "カテゴリ", "タグ", "テーマ", "キーワード",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "language",
            defaultLabel = "语言/字幕",
            order = 110,
            aliases = setOf(
                "language", "languages", "lang", "sub", "subtitle", "subtitles", "audio", "voice",
                "语言", "字幕", "配音", "对白", "语种", "言語", "音声",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "area",
            defaultLabel = "地区",
            order = 120,
            aliases = setOf(
                "country", "area", "region", "origin", "nationality",
                "地区", "国家", "制片国家", "制片地区", "产地", "国", "地域", "制作国", "製作国",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "score",
            defaultLabel = "评分",
            order = 130,
            aliases = setOf(
                "score", "rating", "ratings", "imdb", "user rating", "average rating",
                "评分", "得分", "豆瓣评分", "評価", "レート", "スコア",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "views",
            defaultLabel = "播放量",
            order = 140,
            aliases = setOf(
                "views", "view", "view count", "watches", "hits", "plays", "likes", "favorites",
                "播放量", "播放", "浏览", "观看", "热度", "人气", "点赞",
                "視聴回数", "閲覧数", "再生回数", "お気に入り",
            ),
        ),
        CanonicalSpec(
            canonicalKey = "status",
            defaultLabel = "状态",
            order = 150,
            aliases = setOf(
                "status", "state", "episodes", "episode", "total episodes", "update",
                "状态", "连载", "集数", "更新", "話数", "ステータス",
            ),
        ),
    )

    private val ALIAS_TO_SPEC: Map<String, CanonicalSpec> by lazy {
        val m = HashMap<String, CanonicalSpec>()
        for (spec in CANONICAL_SPECS) {
            m[normalizeKey(spec.canonicalKey)] = spec
            m[normalizeKey(spec.defaultLabel)] = spec
            for (a in spec.aliases) m[normalizeKey(a)] = spec
        }
        m
    }

    private val ORDER_BY_CANONICAL: Map<String, Int> by lazy {
        CANONICAL_SPECS.associate { it.canonicalKey to it.order }
    }

    private val NOISE_KEYS = setOf(
        "http", "https", "href", "src", "share", "comment", "comments", "reply", "login", "register",
        "menu", "home", "search", "close", "open", "download", "report", "advertisement", "ad", "ads",
        "sponsor", "cookie", "privacy", "terms", "copyright", "email", "contact", "movies details",
        "movie details", "details", "description", "synopsis", "summary", "plot", "overview",
        "剧情", "剧情简介", "简介", "内容简介", "あらすじ", "ストーリー", "解説", "紹介",
        "watch online", "free streaming", "streaming", "related", "recommended", "tags cloud",
    )

    private val JSON_LD_REGEX = Regex(
        "<script[^>]*type=['\"]application/ld\\+json['\"][^>]*>([\\s\\S]*?)</script>",
        RegexOption.IGNORE_CASE,
    )
    private val DL_BLOCK_REGEX = Regex("<dl[^>]*>([\\s\\S]{10,24000}?)</dl>", RegexOption.IGNORE_CASE)
    private val DT_DD_REGEX = Regex(
        "<dt[^>]*>([\\s\\S]{1,180}?)</dt>\\s*<dd[^>]*>([\\s\\S]{1,1600}?)</dd>",
        RegexOption.IGNORE_CASE,
    )
    private val TABLE_TR_REGEX = Regex(
        "<tr[^>]*>\\s*<(?:th|td)[^>]*>([\\s\\S]{1,200}?)</(?:th|td)>\\s*<td[^>]*>([\\s\\S]{1,1600}?)</td>\\s*</tr>",
        RegexOption.IGNORE_CASE,
    )
    private val BLOCK_ITEM_REGEX = Regex(
        "<(li|p|div|tr)[^>]*>([\\s\\S]{4,1400}?)</\\1>",
        RegexOption.IGNORE_CASE,
    )
    private val LABEL_VALUE_TAG_REGEX = Regex(
        "^\\s*(?:<(?:strong|b|span|em|label|i|h[3-6])[^>]*>([\\s\\S]{1,90}?)</(?:strong|b|span|em|label|i|h[3-6])>\\s*[:：]?\\s*|([^:<：]{1,42})\\s*[:：]\\s*)([\\s\\S]{1,1000})$",
        RegexOption.IGNORE_CASE,
    )
    private val ANCHOR_TEXT_REGEX = Regex("<a\\b[^>]*>([\\s\\S]{1,100}?)</a>", RegexOption.IGNORE_CASE)
    private val BR_TAG_REGEX = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val SCRIPT_STYLE_REGEX = Regex("<(?:script|style|noscript|svg)[^>]*>[\\s\\S]*?</(?:script|style|noscript|svg)>", RegexOption.IGNORE_CASE)
    private val ISO_DURATION_REGEX = Regex("^PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?$", RegexOption.IGNORE_CASE)

    /** Normalizes any label/key for canonical comparison and per-site memory lookup. */
    fun normalizeKey(raw: String): String {
        return raw.trim()
            .lowercase(Locale.US)
            .replace(Regex("[\\s\\u00A0\\u3000]+"), " ")
            .replace(Regex("^[:：\\-•·|*]+|[:：\\-•·|*]+$"), "")
            .replace("(s)", "s")
            .replace("（s）", "s")
            .trim()
    }

    /** Formats ISO-8601 duration (e.g. PT2H15M0S) into compact HH:MM:SS or MM:SS. */
    fun formatDurationIso(raw: String): String {
        val m = ISO_DURATION_REGEX.find(raw.trim()) ?: return raw.trim()
        val h = m.groupValues[1].toIntOrNull() ?: 0
        val min = m.groupValues[2].toIntOrNull() ?: 0
        val s = m.groupValues[3].toIntOrNull() ?: 0
        return if (h > 0) {
            String.format(Locale.US, "%02d:%02d:%02d", h, min, s)
        } else if (min > 0 || s > 0) {
            String.format(Locale.US, "%02d:%02d", min, s)
        } else {
            raw.trim()
        }
    }

    private fun resolveHostKey(rawUrl: String): String {
        return NativeStore.extractHost(rawUrl).trim().lowercase(Locale.US)
    }

    private fun cleanInlineText(raw: String, maxLen: Int = 280): String {
        if (raw.isBlank()) return ""
        val text = raw
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace(Regex("&#(\\d+);")) { mr ->
                mr.groupValues[1].toIntOrNull()?.let { runCatching { it.toChar().toString() }.getOrNull() } ?: " "
            }
            .replace(Regex("&#x([0-9a-fA-F]+);")) { mr ->
                mr.groupValues[1].toIntOrNull(16)?.let { runCatching { it.toChar().toString() }.getOrNull() } ?: " "
            }
            .replace(Regex("[\\r\\n\\t\\u00A0\\u3000]+"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
        return if (text.length > maxLen) text.take(maxLen).trimEnd() + "…" else text
    }

    private fun extractValuePreferLinks(rawHtmlValue: String, isListLike: Boolean): String {
        if (isListLike && rawHtmlValue.contains("<a ", ignoreCase = true)) {
            val parts = ArrayList<String>()
            val seen = LinkedHashSet<String>()
            ANCHOR_TEXT_REGEX.findAll(rawHtmlValue).take(32).forEach { m ->
                val t = cleanInlineText(m.groupValues[1], 60)
                if (t.isNotEmpty() && !t.equals("more", true) && seen.add(t)) {
                    parts.add(t)
                }
            }
            if (parts.isNotEmpty()) return parts.joinToString(", ")
        }
        return cleanInlineText(rawHtmlValue, 300)
    }

    private fun isValidCandidateKey(rawKey: String, customKeySet: Set<String>): Boolean {
        val norm = normalizeKey(rawKey)
        if (norm.isEmpty() || norm.length > 34) return false
        if (norm in customKeySet) return true
        if (norm in NOISE_KEYS) return false
        if (norm.startsWith("http") || norm.contains("/") && norm.length > 14) return false
        if (norm.all { it.isDigit() || it == '.' || it == ':' || it == '-' }) return false
        if (norm.count { it == ' ' } > 3) return false
        // Avoid accidental sentence fragments
        if (rawKey.contains('。') || rawKey.contains('，') || rawKey.contains(';') || rawKey.contains('?')) return false
        return true
    }

    private fun isValidCandidateValue(rawVal: String): Boolean {
        val v = rawVal.trim()
        if (v.isEmpty() || v.length > 320) return false
        if (v.equals("n/a", true) || v.equals("none", true) || v.equals("unknown", true) || v == "-" || v == "—") return false
        if (v.startsWith("http://", true) || v.startsWith("https://", true)) return false
        return true
    }

    private fun canonicalizeKey(rawKey: String): CanonicalSpec? {
        val norm = normalizeKey(rawKey)
        ALIAS_TO_SPEC[norm]?.let { return it }
        // Try singular/plural tweaks like "genres" -> "genre", "cast(s)" -> "cast"
        val stripped = norm.removeSuffix("s")
        ALIAS_TO_SPEC[stripped]?.let { return it }
        return null
    }

    /**
     * Parses HTML detail page (plus optional existing item fields / plot text) into clean,
     * deduplicated, site-profile-aware structured metadata fields.
     */
    fun extractStructuredMetadata(
        html: String,
        pageUrl: String,
        profile: NativeSiteMetaProfile? = null,
        existingItem: NativeVodSearchItem? = null,
        metaDesc: String = "",
    ): List<NativeMetaField> {
        val customKeyNorms = profile?.customKeys
            ?.map { normalizeKey(it) }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?: emptySet()

        val rawBuckets = LinkedHashMap<String, Pair<String, LinkedHashSet<String>>>()
        fun addField(rawKey: String, rawVal: String, allowAnyKey: Boolean = false) {
            val cleanKey = cleanInlineText(rawKey, 40).trim(':', '：', '-', '•', '·', ' ')
            if (cleanKey.isEmpty()) return
            val normKey = normalizeKey(cleanKey)
            val spec = canonicalizeKey(cleanKey)
            val isCustomMatch = normKey in customKeyNorms
            if (!allowAnyKey && spec == null && !isCustomMatch && !isValidCandidateKey(cleanKey, customKeyNorms)) return
            if (normKey in NOISE_KEYS && !isCustomMatch) return
            val cleanVal = cleanInlineText(rawVal, 300)
                .let { if (spec?.canonicalKey == "runtime") formatDurationIso(it) else it }
                .let {
                    if (spec?.canonicalKey == "release" && Regex("^\\d{4}-\\d{2}-\\d{2}T").containsMatchIn(it)) {
                        it.take(10)
                    } else it
                }
            if (!isValidCandidateValue(cleanVal)) return
            val bucketKey = spec?.canonicalKey ?: normKey
            val existing = rawBuckets[bucketKey]
            if (existing == null) {
                val set = LinkedHashSet<String>()
                set.add(cleanVal)
                rawBuckets[bucketKey] = (if (spec != null) cleanKey else cleanKey) to set
            } else {
                // Keep richer value or merge list-like items
                val curFirst = existing.second.firstOrNull().orEmpty()
                if (spec?.canonicalKey in setOf("genre", "cast", "director", "label", "studio")) {
                    if (cleanVal.length > curFirst.length && cleanVal.contains(curFirst, ignoreCase = true)) {
                        existing.second.clear()
                        existing.second.add(cleanVal)
                    } else if (!existing.second.any { it.equals(cleanVal, ignoreCase = true) || it.contains(cleanVal, ignoreCase = true) }) {
                        if (existing.second.size < 4) existing.second.add(cleanVal)
                    }
                } else if (curFirst.length < cleanVal.length && cleanVal.length <= 80 && spec?.canonicalKey != "release") {
                    existing.second.clear()
                    existing.second.add(cleanVal)
                }
            }
        }

        val scanSlice = if (html.length > MAX_SCAN_CHARS) html.substring(0, MAX_SCAN_CHARS) else html

        // 1) JSON-LD structured metadata (fastest & highest accuracy!)
        JSON_LD_REGEX.findAll(scanSlice).take(4).forEach { m ->
            val rawJson = m.groupValues[1].trim()
            if (rawJson.isEmpty()) return@forEach
            try {
                if (rawJson.startsWith("[")) {
                    val arr = JSONArray(rawJson)
                    for (i in 0 until minOf(arr.length(), 4)) {
                        arr.optJSONObject(i)?.let { extractFromJsonLdObject(it, ::addField) }
                    }
                } else {
                    extractFromJsonLdObject(JSONObject(rawJson), ::addField)
                }
            } catch (_: Throwable) {
            }
        }

        // Remove scripts/styles for HTML structural scan
        val bodyHtml = SCRIPT_STYLE_REGEX.replace(scanSlice, " ")

        // 2) <dl><dt>Key</dt><dd>Value</dd></dl> contiguous blocks
        DL_BLOCK_REGEX.findAll(bodyHtml).take(12).forEach { dm ->
            DT_DD_REGEX.findAll(dm.groupValues[1]).take(30).forEach { pm ->
                val k = cleanInlineText(pm.groupValues[1], 40)
                val spec = canonicalizeKey(k)
                val isList = spec?.canonicalKey in setOf("genre", "cast", "director", "studio", "label")
                val v = extractValuePreferLinks(pm.groupValues[2], isListLike = isList)
                if (spec != null || normalizeKey(k) in customKeyNorms || isValidCandidateKey(k, customKeyNorms)) {
                    addField(k, v)
                }
            }
        }

        // 3) <table><tr><th>/<td>Key</td><td>Value</td></tr></table> blocks
        TABLE_TR_REGEX.findAll(bodyHtml).take(40).forEach { tm ->
            val k = cleanInlineText(tm.groupValues[1], 40)
            if (k.isEmpty()) return@forEach
            val spec = canonicalizeKey(k)
            val isList = spec?.canonicalKey in setOf("genre", "cast", "director", "studio", "label")
            val v = extractValuePreferLinks(tm.groupValues[2], isListLike = isList)
            if (spec != null || normalizeKey(k) in customKeyNorms) {
                addField(k, v)
            }
        }

        // 4) Contiguous <li> / <p> / <div> key:value rows
        val contiguousCandidates = ArrayList<Pair<String, String>>()
        BLOCK_ITEM_REGEX.findAll(bodyHtml).take(260).forEach { bm ->
            val inner = bm.groupValues[2]
            if (inner.contains("<div", ignoreCase = true) || inner.contains("<li", ignoreCase = true) || inner.contains("<table", ignoreCase = true)) {
                return@forEach
            }
            // Handle <br>-separated multi-line info panels inside a single <p>/<div>
            val segments = if (inner.contains("<br", ignoreCase = true)) {
                BR_TAG_REGEX.split(inner).filter { it.isNotBlank() }.take(16)
            } else {
                listOf(inner)
            }
            var matchedInBlock = 0
            for (seg in segments) {
                val m = LABEL_VALUE_TAG_REGEX.find(seg) ?: continue
                val rawK = cleanInlineText(m.groupValues[1].ifBlank { m.groupValues[2] }, 40)
                if (rawK.isEmpty()) continue
                val spec = canonicalizeKey(rawK)
                val normK = normalizeKey(rawK)
                val isList = spec?.canonicalKey in setOf("genre", "cast", "director", "studio", "label")
                val v = extractValuePreferLinks(m.groupValues[3], isListLike = isList)
                if (v.isEmpty()) continue
                if (spec != null || normK in customKeyNorms) {
                    addField(rawK, v)
                    matchedInBlock++
                } else if (isValidCandidateKey(rawK, customKeyNorms) && v.length <= 120) {
                    contiguousCandidates.add(rawK to v)
                    matchedInBlock++
                }
            }
            if (matchedInBlock >= 2 && contiguousCandidates.isNotEmpty()) {
                contiguousCandidates.forEach { (ck, cv) -> addField(ck, cv) }
                contiguousCandidates.clear()
            }
        }
        // Commit extra contiguous candidates only when multiple structured pairs exist (reduces false positives!)
        if (contiguousCandidates.size >= 2) {
            for ((ck, cv) in contiguousCandidates.take(18)) {
                addField(ck, cv)
            }
        }

        // 5) Inline multi-field summary splitter (handles "Movies Details: ... Jav Actress: X Studio: Y Runtime: 02:15:00 Genres: A, B")
        val summaryTexts = listOfNotNull(
            metaDesc.takeIf { it.isNotBlank() },
            existingItem?.plot?.takeIf { it.isNotBlank() },
        )
        for (txt in summaryTexts) {
            parseInlineSummaryBlock(txt, customKeyNorms, ::addField)
        }

        // 6) Explicitly search user-defined custom keys in plain text if still missing
        if (customKeyNorms.isNotEmpty()) {
            val plainBody = cleanInlineText(bodyHtml.take(80_000), 20_000)
            for (ck in profile!!.customKeys) {
                val n = normalizeKey(ck)
                if (n.isEmpty() || rawBuckets.containsKey(n)) continue
                val re = Regex("(?:^|[\\s|;,])" + Regex.escape(ck.trim()) + "\\s*[:：]\\s*([^\\n\\r|;]{1,90})", RegexOption.IGNORE_CASE)
                val mv = re.find(plainBody)?.groupValues?.getOrNull(1)?.trim() ?: continue
                addField(ck, mv, allowAnyKey = true)
            }
        }

        // 7) Merge any structured fields already present on the existing search item
        if (existingItem != null) {
            if (existingItem.director.isNotBlank() && !rawBuckets.containsKey("director")) {
                addField("director", existingItem.director)
            }
            if (existingItem.actors.isNotBlank() && !rawBuckets.containsKey("cast")) {
                addField("cast", existingItem.actors)
            }
            if (existingItem.area.isNotBlank() && !rawBuckets.containsKey("area")) {
                addField("area", existingItem.area)
            }
            if (existingItem.score.isNotBlank() && !rawBuckets.containsKey("score")) {
                addField("score", existingItem.score)
            }
            if (existingItem.releaseDate.isNotBlank() && !rawBuckets.containsKey("release")) {
                addField("release", existingItem.releaseDate)
            }
            for (prev in existingItem.extraMeta) {
                val norm = normalizeKey(prev.rawKey)
                val spec = canonicalizeKey(prev.rawKey)
                val key = spec?.canonicalKey ?: norm
                if (prev.isCustom || !rawBuckets.containsKey(key)) {
                    rawBuckets[key] = prev.rawKey to linkedSetOf(prev.value)
                }
            }
        }

        // 8) Convert buckets to display list and apply site smart memory profile
        val extracted = rawBuckets.entries.map { (bucketKey, pair) ->
            val spec = CANONICAL_SPECS.firstOrNull { it.canonicalKey == bucketKey }
            val defaultLbl = spec?.defaultLabel ?: pair.first
            val rawKey = spec?.canonicalKey ?: normalizeKey(pair.first)
            val isCustom = existingItem?.extraMeta?.any { it.isCustom && normalizeKey(it.rawKey) == normalizeKey(rawKey) } == true
            val mergedVal = pair.second.joinToString(", ")
            NativeMetaField(
                rawKey = rawKey,
                label = defaultLbl,
                value = mergedVal,
                isCustom = isCustom,
            )
        }

        return applyProfile(extracted, profile)
    }

    private fun extractFromJsonLdObject(obj: JSONObject, addField: (String, String, Boolean) -> Unit) {
        fun readPersonOrOrg(raw: Any?): String {
            return when (raw) {
                is String -> raw
                is JSONObject -> raw.optString("name", "").trim()
                is JSONArray -> {
                    val list = ArrayList<String>()
                    for (i in 0 until minOf(raw.length(), 20)) {
                        val el = raw.opt(i)
                        val name = when (el) {
                            is String -> el.trim()
                            is JSONObject -> el.optString("name", "").trim()
                            else -> ""
                        }
                        if (name.isNotEmpty()) list.add(name)
                    }
                    list.joinToString(", ")
                }
                else -> ""
            }
        }
        val fields = listOf(
            "director" to readPersonOrOrg(obj.opt("director")),
            "cast" to readPersonOrOrg(obj.opt("actor")),
            "studio" to readPersonOrOrg(obj.opt("productionCompany")),
            "label" to readPersonOrOrg(obj.opt("publisher")),
            "genre" to readPersonOrOrg(obj.opt("genre")),
            "runtime" to obj.optString("duration", ""),
            "release" to obj.optString("datePublished", "").ifBlank { obj.optString("uploadDate", "") },
            "language" to readPersonOrOrg(obj.opt("inLanguage")),
            "area" to readPersonOrOrg(obj.opt("countryOfOrigin")),
            "code" to obj.optString("identifier", "").ifBlank { obj.optString("sku", "") },
        )
        for ((k, v) in fields) {
            if (v.isNotBlank()) addField(k, v, true)
        }
        obj.optJSONObject("aggregateRating")?.opt("ratingValue")?.toString()?.takeIf { it.isNotBlank() }?.let {
            addField("score", it, true)
        }
        val graph = obj.optJSONArray("@graph")
        if (graph != null) {
            for (i in 0 until minOf(graph.length(), 4)) {
                graph.optJSONObject(i)?.let { extractFromJsonLdObject(it, addField) }
            }
        }
    }

    private fun parseInlineSummaryBlock(
        text: String,
        customKeyNorms: Set<String>,
        addField: (String, String, Boolean) -> Unit,
    ) {
        if (text.length < 18 || !text.contains(':') && !text.contains('：')) return
        // Collect all known keywords + custom keys to slice contiguous inline metadata lines
        val allKeywords = LinkedHashSet<String>()
        for (spec in CANONICAL_SPECS) {
            allKeywords.add(spec.defaultLabel)
            for (a in spec.aliases) {
                if (a.length >= 2) allKeywords.add(a)
            }
        }
        allKeywords.addAll(customKeyNorms)
        // Sort longest first so "Jav Actress" matches before "Actress", "Release Date" before "Date"
        val sortedKw = allKeywords.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
        val markerRe = Regex("(?:^|[\\s/|,;·•])($sortedKw)\\s*[:：]\\s*", RegexOption.IGNORE_CASE)
        val matches = markerRe.findAll(text).toList()
        if (matches.isEmpty()) return
        for (idx in matches.indices) {
            val cur = matches[idx]
            val key = cur.groupValues[1].trim()
            val valStart = cur.range.last + 1
            val valEnd = if (idx + 1 < matches.size) matches[idx + 1].range.first else text.length
            if (valStart >= valEnd) continue
            var rawVal = text.substring(valStart, valEnd).trim().trimEnd(',', ';', '|', '/', '·', '•')
            // Trim common trailing site slogans (e.g. "Free Censored JAV Streaming ...")
            val stopIdx = rawVal.indexOf("Free ", ignoreCase = false)
            if (stopIdx > 4) rawVal = rawVal.substring(0, stopIdx).trim()
            if (rawVal.isNotEmpty() && rawVal.length <= 240) {
                addField(key, rawVal, false)
            }
        }
    }

    /** Applies per-site aliases, ignored keys, and canonical ordering to extracted fields. */
    fun applyProfile(fields: List<NativeMetaField>, profile: NativeSiteMetaProfile?): List<NativeMetaField> {
        val ignored = profile?.ignoredKeys?.map { normalizeKey(it) }?.toSet() ?: emptySet()
        val aliases = profile?.labelAliases ?: emptyMap()
        val out = ArrayList<NativeMetaField>(fields.size)
        val seenKeys = LinkedHashSet<String>()
        for (f in fields) {
            val normRaw = normalizeKey(f.rawKey)
            val normLbl = normalizeKey(f.label)
            if (normRaw in ignored || normLbl in ignored) continue
            if (!seenKeys.add(normRaw)) continue
            val customLabel = aliases[normRaw] ?: aliases[normLbl] ?: f.label
            out.add(f.copy(label = customLabel))
        }
        return out.sortedBy { f ->
            val spec = canonicalizeKey(f.rawKey)
            when {
                f.isCustom -> 500
                spec != null -> spec.order
                else -> 300
            }
        }
    }

    // ---------- JSON serialization for NativeCatalogCache ----------

    fun buildFieldsJson(fields: List<NativeMetaField>): String {
        if (fields.isEmpty()) return ""
        val arr = JSONArray()
        for (f in fields.take(40)) {
            arr.put(
                JSONObject().apply {
                    put("rawKey", f.rawKey)
                    put("label", f.label)
                    put("value", f.value)
                    if (f.isCustom) put("isCustom", true)
                }
            )
        }
        return arr.toString()
    }

    fun parseFieldsJson(raw: String): List<NativeMetaField> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<NativeMetaField>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val rk = o.optString("rawKey", "").trim()
                val lbl = o.optString("label", "").trim().ifBlank { rk }
                val v = o.optString("value", "").trim()
                if (rk.isNotEmpty() && v.isNotEmpty()) {
                    out.add(NativeMetaField(rk, lbl, v, o.optBoolean("isCustom", false)))
                }
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    // ---------- Persistent per-site smart category memory ----------

    private fun storeFile(context: Context): File = File(context.applicationContext.filesDir, FILE_SITE_META_PROFILES)

    private fun ensureLoadedLocked(context: Context): MutableMap<String, NativeSiteMetaProfile> {
        loadedProfiles?.let { return it }
        val map = LinkedHashMap<String, NativeSiteMetaProfile>()
        try {
            val f = storeFile(context)
            if (f.isFile && f.length() > 2L) {
                val root = JSONObject(f.readText(Charsets.UTF_8))
                val keys = root.keys()
                while (keys.hasNext()) {
                    val host = keys.next().trim().lowercase(Locale.US)
                    val obj = root.optJSONObject(host) ?: continue
                    parseProfileJson(host, obj)?.let { map[host] = it }
                }
            }
        } catch (_: Throwable) {
        }
        loadedProfiles = map
        return map
    }

    private fun persistLocked(context: Context, map: Map<String, NativeSiteMetaProfile>) {
        try {
            val root = JSONObject()
            for ((host, p) in map) {
                root.put(host, profileToJson(p))
            }
            val target = storeFile(context)
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private fun profileToJson(p: NativeSiteMetaProfile): JSONObject {
        val aliasObj = JSONObject()
        for ((k, v) in p.labelAliases) {
            if (k.isNotBlank() && v.isNotBlank()) aliasObj.put(k, v)
        }
        val ignoredArr = JSONArray()
        for (k in p.ignoredKeys.distinct()) if (k.isNotBlank()) ignoredArr.put(k)
        val customArr = JSONArray()
        for (k in p.customKeys.distinct()) if (k.isNotBlank()) customArr.put(k)
        return JSONObject().apply {
            put("host", p.host)
            if (p.siteName.isNotBlank()) put("siteName", p.siteName)
            if (p.siteId.isNotBlank()) put("siteId", p.siteId)
            put("labelAliases", aliasObj)
            put("ignoredKeys", ignoredArr)
            put("customKeys", customArr)
            put("updatedAtMs", p.updatedAtMs)
        }
    }

    private fun parseProfileJson(fallbackHost: String, obj: JSONObject): NativeSiteMetaProfile? {
        val host = obj.optString("host", fallbackHost).trim().lowercase(Locale.US)
        if (host.isEmpty()) return null
        val aliases = LinkedHashMap<String, String>()
        obj.optJSONObject("labelAliases")?.let { a ->
            val ks = a.keys()
            while (ks.hasNext()) {
                val rawK = ks.next()
                val k = normalizeKey(rawK)
                val v = a.optString(rawK, "").trim()
                if (k.isNotEmpty() && v.isNotEmpty()) aliases[k] = v
            }
        }
        val ignored = ArrayList<String>()
        obj.optJSONArray("ignoredKeys")?.let { arr ->
            for (i in 0 until arr.length()) {
                val k = normalizeKey(arr.optString(i, ""))
                if (k.isNotEmpty() && !ignored.contains(k)) ignored.add(k)
            }
        }
        val custom = ArrayList<String>()
        obj.optJSONArray("customKeys")?.let { arr ->
            for (i in 0 until arr.length()) {
                val k = arr.optString(i, "").trim()
                if (k.isNotEmpty() && custom.none { it.equals(k, ignoreCase = true) }) custom.add(k)
            }
        }
        return NativeSiteMetaProfile(
            host = host,
            siteName = obj.optString("siteName", "").trim(),
            siteId = obj.optString("siteId", "").trim(),
            labelAliases = aliases,
            ignoredKeys = ignored,
            customKeys = custom,
            updatedAtMs = obj.optLong("updatedAtMs", 0L),
        )
    }

    fun getProfile(context: Context, urlOrHost: String): NativeSiteMetaProfile? {
        val host = resolveHostKey(urlOrHost).ifBlank { urlOrHost.trim().lowercase(Locale.US) }
        if (host.isEmpty()) return null
        synchronized(lock) {
            return ensureLoadedLocked(context)[host]
        }
    }

    fun getProfileCount(context: Context): Int {
        synchronized(lock) {
            return ensureLoadedLocked(context).size
        }
    }

    fun updateProfile(
        context: Context,
        urlOrHost: String,
        siteName: String = "",
        siteId: String = "",
        transform: (NativeSiteMetaProfile) -> NativeSiteMetaProfile,
    ): NativeSiteMetaProfile? {
        val host = resolveHostKey(urlOrHost).ifBlank { urlOrHost.trim().lowercase(Locale.US) }
        if (host.isEmpty()) return null
        synchronized(lock) {
            val map = ensureLoadedLocked(context)
            val base = map[host] ?: NativeSiteMetaProfile(host = host, siteName = siteName, siteId = siteId)
            val next = transform(base).copy(
                host = host,
                siteName = siteName.ifBlank { base.siteName },
                siteId = siteId.ifBlank { base.siteId },
                updatedAtMs = System.currentTimeMillis(),
            )
            map[host] = next
            persistLocked(context, map)
            return next
        }
    }

    fun ignoreKeyForSite(context: Context, urlOrHost: String, rawKey: String, siteName: String = ""): NativeSiteMetaProfile? {
        val norm = normalizeKey(rawKey)
        if (norm.isEmpty()) return getProfile(context, urlOrHost)
        return updateProfile(context, urlOrHost, siteName = siteName) { cur ->
            val nextIgnored = (cur.ignoredKeys + norm).distinct()
            cur.copy(ignoredKeys = nextIgnored)
        }
    }

    fun restoreIgnoredKeyForSite(context: Context, urlOrHost: String, rawKey: String): NativeSiteMetaProfile? {
        val norm = normalizeKey(rawKey)
        return updateProfile(context, urlOrHost) { cur ->
            cur.copy(ignoredKeys = cur.ignoredKeys.filter { normalizeKey(it) != norm })
        }
    }

    fun restoreAllIgnoredForSite(context: Context, urlOrHost: String): NativeSiteMetaProfile? {
        return updateProfile(context, urlOrHost) { cur ->
            cur.copy(ignoredKeys = emptyList())
        }
    }

    fun renameKeyForSite(context: Context, urlOrHost: String, rawKey: String, newLabel: String, siteName: String = ""): NativeSiteMetaProfile? {
        val norm = normalizeKey(rawKey)
        val clean = newLabel.trim()
        if (norm.isEmpty() || clean.isEmpty()) return getProfile(context, urlOrHost)
        return updateProfile(context, urlOrHost, siteName = siteName) { cur ->
            val nextAliases = LinkedHashMap(cur.labelAliases)
            nextAliases[norm] = clean
            cur.copy(labelAliases = nextAliases)
        }
    }

    fun addCustomKeyForSite(context: Context, urlOrHost: String, keyword: String, siteName: String = ""): NativeSiteMetaProfile? {
        val clean = keyword.trim()
        if (clean.isEmpty()) return getProfile(context, urlOrHost)
        val norm = normalizeKey(clean)
        return updateProfile(context, urlOrHost, siteName = siteName) { cur ->
            val nextCustom = if (cur.customKeys.any { normalizeKey(it) == norm }) cur.customKeys else cur.customKeys + clean
            val nextIgnored = cur.ignoredKeys.filter { normalizeKey(it) != norm }
            cur.copy(customKeys = nextCustom, ignoredKeys = nextIgnored)
        }
    }

    fun exportProfilesJsonObject(context: Context): JSONObject {
        val out = JSONObject()
        synchronized(lock) {
            val map = ensureLoadedLocked(context)
            for ((host, p) in map) {
                if (p.labelAliases.isEmpty() && p.ignoredKeys.isEmpty() && p.customKeys.isEmpty()) continue
                out.put(host, profileToJson(p))
            }
        }
        return out
    }

    fun importProfilesJsonObject(context: Context, src: JSONObject?): Int {
        if (src == null || src.length() == 0) return 0
        var imported = 0
        synchronized(lock) {
            val map = ensureLoadedLocked(context)
            val ks = src.keys()
            while (ks.hasNext()) {
                val rawHost = ks.next().trim().lowercase(Locale.US)
                val obj = src.optJSONObject(rawHost) ?: continue
                val incoming = parseProfileJson(rawHost, obj) ?: continue
                val existing = map[incoming.host]
                val merged = if (existing == null) {
                    incoming
                } else {
                    val aliases = LinkedHashMap(existing.labelAliases)
                    aliases.putAll(incoming.labelAliases)
                    NativeSiteMetaProfile(
                        host = incoming.host,
                        siteName = incoming.siteName.ifBlank { existing.siteName },
                        siteId = incoming.siteId.ifBlank { existing.siteId },
                        labelAliases = aliases,
                        ignoredKeys = (existing.ignoredKeys + incoming.ignoredKeys).distinct(),
                        customKeys = (existing.customKeys + incoming.customKeys).distinctBy { normalizeKey(it) },
                        updatedAtMs = maxOf(existing.updatedAtMs, incoming.updatedAtMs),
                    )
                }
                map[incoming.host] = merged
                imported++
            }
            if (imported > 0) persistLocked(context, map)
        }
        return imported
    }

    fun clearProfiles(context: Context) {
        synchronized(lock) {
            loadedProfiles = LinkedHashMap()
            try { storeFile(context).delete() } catch (_: Throwable) {}
        }
    }
}

/**
 * High-speed streaming background prefetcher for video detail metadata (Director, Studio, Label,
 * Cast, Genre, Quality, Runtime, plot, poster fallback, etc.).
 * Uses bounded concurrency (4 workers), in-flight dedup, anti-bot host backoff, and writes straight
 * to NativeCatalogCache so opening any video card renders instantaneously on frame 1.
 */
object NativeMetaPrefetcher {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(4)
    private val inFlight = ConcurrentHashMap<String, Boolean>()
    private val blockedHosts = ConcurrentHashMap<String, Long>()
    private const val HOST_BACKOFF_MS = 3 * 60 * 1000L

    private val memoryCache: MutableMap<String, NativeVodSearchItem> =
        Collections.synchronizedMap(
            object : LinkedHashMap<String, NativeVodSearchItem>(128, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, NativeVodSearchItem>?): Boolean {
                    return size > 240
                }
            }
        )

    fun getCachedItem(context: Context, detailUrl: String): NativeVodSearchItem? {
        val key = NativeCatalogCache.canonicalVideoKeyFromUrl(detailUrl)
        if (key.isEmpty()) return null
        memoryCache[key]?.let { return it }
        val disk = NativeCatalogCache.getVideoItemByUrl(context, detailUrl)
        if (disk != null && (disk.metaEnrichedAtMs > 0L || disk.extraMeta.isNotEmpty())) {
            memoryCache[key] = disk
            return disk
        }
        return null
    }

    fun putCachedItem(context: Context, item: NativeVodSearchItem) {
        val key = NativeCatalogCache.canonicalVideoKey(item)
        if (key.isNotEmpty()) memoryCache[key] = item
        NativeCatalogCache.updateVideoEnriched(context, item)
    }

    fun clearMemoryCache() {
        memoryCache.clear()
        blockedHosts.clear()
    }

    fun prefetch(
        context: Context,
        items: List<Pair<NativeVodSearchItem, Boolean>>,
        onItemEnriched: (NativeVodSearchItem) -> Unit,
    ) {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        for ((item, useProxy) in items) {
            val detailUrl = item.detailUrl.trim()
            if (detailUrl.isEmpty() || (!detailUrl.startsWith("http://", true) && !detailUrl.startsWith("https://", true))) {
                continue
            }
            val key = NativeCatalogCache.canonicalVideoKey(item)
            if (key.isEmpty()) continue
            val host = NativeStore.extractHost(detailUrl).lowercase(Locale.US)
            val blockedUntil = blockedHosts[host] ?: 0L
            if (blockedUntil > now) continue

            // Instant hit from memory or persistent disk cache
            val already = memoryCache[key] ?: NativeCatalogCache.getVideoItemByUrl(appCtx, detailUrl)
            if (already != null && (already.metaEnrichedAtMs > 0L || already.extraMeta.isNotEmpty())) {
                memoryCache[key] = already
                if (item.extraMeta.isEmpty() && already.extraMeta.isNotEmpty()) {
                    onItemEnriched(already)
                }
                continue
            }

            if (inFlight.putIfAbsent(key, true) != null) continue
            scope.launch {
                try {
                    semaphore.withPermit {
                        val enriched = NativeStore.fetchVodItemDetailFast(
                            item = item,
                            useProxy = useProxy,
                            context = appCtx,
                            allowWebViewRelay = false,
                        )
                        if (enriched.metaEnrichedAtMs == -1L) {
                            // Anti-bot challenge encountered in background -> back off host cleanly
                            blockedHosts[host] = System.currentTimeMillis() + HOST_BACKOFF_MS
                        } else if (enriched.metaEnrichedAtMs > 0L) {
                            memoryCache[key] = enriched
                            NativeCatalogCache.updateVideoEnriched(appCtx, enriched)
                            onItemEnriched(enriched)
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    inFlight.remove(key)
                }
            }
        }
    }
}
