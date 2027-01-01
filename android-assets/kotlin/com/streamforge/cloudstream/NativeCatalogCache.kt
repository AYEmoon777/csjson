package com.streamforge.cloudstream

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/**
 * Persistent local video catalog & metadata store in `filesDir/native_vod_catalog_cache_v1/`.
 * Videos are indexed by canonical playback/detail URL so searched lists and recovered cover URLs
 * load almost instantaneously across app restarts and remain persisted until manually cleared.
 */
object NativeCatalogCache {
    private const val ROOT_DIR_NAME = "native_vod_catalog_cache_v1"
    private const val QUERIES_DIR = "queries"
    private const val ITEMS_DIR = "items"

    data class CachedQueryEntry(
        val savedAtMs: Long,
        val endpointUrl: String,
        val message: String,
        val page: Int,
        val pageCount: Int,
        val total: Int,
        val categories: List<NativeVodCategory>,
        val items: List<NativeVodSearchItem>,
    )

    data class CatalogCacheStats(
        val queryCount: Int,
        val videoCount: Int,
        val diskBytes: Long,
    )

    private fun rootDir(context: Context): File = File(context.applicationContext.filesDir, ROOT_DIR_NAME)
    private fun queriesDir(context: Context): File = File(rootDir(context), QUERIES_DIR)
    private fun itemsDir(context: Context): File = File(rootDir(context), ITEMS_DIR)

    /** Normalizes a video detail/playback URL into a stable canonical cache key. */
    fun canonicalVideoKey(item: NativeVodSearchItem): String {
        val rawDetail = normalizeCanonicalUrl(item.detailUrl)
        if (rawDetail.isNotEmpty()) return "url:$rawDetail"
        val cleanBase = item.sourceBaseUrl.trim().trimEnd('/').lowercase(Locale.US)
        val cleanId = item.id.trim()
        if (cleanBase.isNotEmpty() && cleanId.isNotEmpty()) return "id:$cleanBase|$cleanId"
        return "title:${item.sourceSiteName.trim().lowercase(Locale.US)}|${item.title.trim().lowercase(Locale.US)}"
    }

    fun canonicalVideoKeyFromUrl(detailUrl: String): String {
        val norm = normalizeCanonicalUrl(detailUrl)
        return if (norm.isNotEmpty()) "url:$norm" else ""
    }

    private fun normalizeCanonicalUrl(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) return ""
        return try {
            val u = URI(trimmed)
            val host = (u.host ?: return trimmed.substringBefore('#')).lowercase(Locale.US)
            val path = (u.rawPath ?: "").trimEnd('/')
            val query = u.rawQuery?.takeIf { it.isNotBlank() }?.let { q ->
                val kept = q.split('&').filter { pair ->
                    val k = pair.substringBefore('=').lowercase(Locale.US)
                    k != "utm_source" && k != "utm_medium" && k != "utm_campaign" && k != "ref" && k != "from"
                }
                if (kept.isNotEmpty()) "?" + kept.joinToString("&") else ""
            } ?: ""
            "$host$path$query"
        } catch (_: Throwable) {
            trimmed.substringBefore('#').lowercase(Locale.US)
        }
    }

    private fun buildQueryHash(
        scopeKey: String,
        keyword: String,
        typeId: String,
        page: Int,
        pageSize: Int,
    ): String {
        val raw = "${scopeKey.trim().lowercase(Locale.US)}|${keyword.trim().lowercase(Locale.US)}|${typeId.trim()}|$page|$pageSize"
        return sha256Hex(raw)
    }

    fun loadCachedQuery(
        context: Context,
        scopeKey: String,
        keyword: String,
        typeId: String,
        page: Int,
        pageSize: Int,
    ): CachedQueryEntry? {
        if (!NativePosterLoader.getCodecPrefs(context).persistCatalog) return null
        return try {
            val qFile = File(queriesDir(context), "${buildQueryHash(scopeKey, keyword, typeId, page, pageSize)}.json")
            if (!qFile.isFile || qFile.length() < 8L) return null
            val root = JSONObject(qFile.readText(Charsets.UTF_8))
            val savedAtMs = root.optLong("savedAtMs", qFile.lastModified())
            val cats = ArrayList<NativeVodCategory>()
            root.optJSONArray("categories")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").trim()
                    val name = o.optString("name", "").trim()
                    val url = o.optString("url", "").trim()
                    val kind = o.optString("kind", "cms").trim().ifBlank { "cms" }
                    if (id.isNotEmpty() && name.isNotEmpty()) cats.add(NativeVodCategory(id = id, name = name, url = url, kind = kind))
                }
            }
            val items = ArrayList<NativeVodSearchItem>()
            val iDir = itemsDir(context)
            root.optJSONArray("itemKeys")?.let { keyArr ->
                for (i in 0 until keyArr.length()) {
                    val key = keyArr.optString(i, "").trim()
                    if (key.isEmpty()) continue
                    readVideoItem(iDir, key)?.let { items.add(it) }
                }
            }
            if (items.isEmpty()) return null
            CachedQueryEntry(
                savedAtMs = savedAtMs,
                endpointUrl = root.optString("endpointUrl", ""),
                message = root.optString("message", ""),
                page = root.optInt("page", page).coerceAtLeast(1),
                pageCount = root.optInt("pageCount", 1).coerceAtLeast(1),
                total = root.optInt("total", items.size).coerceAtLeast(items.size),
                categories = cats,
                items = items,
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun saveQueryResult(
        context: Context,
        scopeKey: String,
        keyword: String,
        typeId: String,
        page: Int,
        pageSize: Int,
        endpointUrl: String,
        message: String,
        pageCount: Int,
        total: Int,
        categories: List<NativeVodCategory>,
        items: List<NativeVodSearchItem>,
    ) {
        if (!NativePosterLoader.getCodecPrefs(context).persistCatalog || items.isEmpty()) return
        try {
            val qDir = queriesDir(context).apply { if (!exists()) mkdirs() }
            val iDir = itemsDir(context).apply { if (!exists()) mkdirs() }
            val keyArr = JSONArray()
            for (item in items) {
                val key = canonicalVideoKey(item)
                val keyHash = sha256Hex(key)
                writeVideoItem(iDir, keyHash, item)
                keyArr.put(keyHash)
            }
            val catArr = JSONArray()
            for (c in categories) {
                catArr.put(
                    JSONObject()
                        .put("id", c.id)
                        .put("name", c.name)
                        .put("url", c.url)
                        .put("kind", c.kind)
                )
            }
            val root = JSONObject().apply {
                put("savedAtMs", System.currentTimeMillis())
                put("scopeKey", scopeKey)
                put("keyword", keyword)
                put("typeId", typeId)
                put("endpointUrl", endpointUrl)
                put("message", message)
                put("page", page.coerceAtLeast(1))
                put("pageCount", pageCount.coerceAtLeast(1))
                put("total", total.coerceAtLeast(items.size))
                put("categories", catArr)
                put("itemKeys", keyArr)
            }
            val qFile = File(qDir, "${buildQueryHash(scopeKey, keyword, typeId, page, pageSize)}.json")
            writeTextAtomic(qFile, root.toString())
        } catch (_: Throwable) {
        }
    }

    /** Updates persisted poster URL when detail-page recovery discovers a working cover. */
    fun updateVideoPoster(context: Context, detailUrl: String, recoveredPosterUrl: String) {
        if (detailUrl.isBlank() || recoveredPosterUrl.isBlank()) return
        try {
            val key = canonicalVideoKeyFromUrl(detailUrl)
            if (key.isEmpty()) return
            val iDir = itemsDir(context)
            val f = File(iDir, "${sha256Hex(key)}.json")
            if (!f.isFile) return
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val cur = obj.optString("posterUrl", "")
            if (cur == recoveredPosterUrl) return
            obj.put("posterUrl", recoveredPosterUrl)
            obj.put("updatedAtMs", System.currentTimeMillis())
            writeTextAtomic(f, obj.toString())
        } catch (_: Throwable) {
        }
    }

    /** Reads a persisted video item by canonical detail URL for instant frame-1 detail rendering. */
    fun getVideoItemByUrl(context: Context, detailUrl: String): NativeVodSearchItem? {
        if (detailUrl.isBlank()) return null
        return try {
            val key = canonicalVideoKeyFromUrl(detailUrl)
            if (key.isEmpty()) return null
            readVideoItem(itemsDir(context), sha256Hex(key))
        } catch (_: Throwable) {
            null
        }
    }

    /** Persists enriched metadata (extraMeta, plot, director, actors, playLines, poster) bound to detailUrl. */
    fun updateVideoEnriched(context: Context, item: NativeVodSearchItem) {
        if (item.detailUrl.isBlank()) return
        try {
            val iDir = itemsDir(context).apply { if (!exists()) mkdirs() }
            val key = canonicalVideoKey(item)
            if (key.isEmpty()) return
            writeVideoItem(iDir, sha256Hex(key), item, forceReplaceMeta = true)
        } catch (_: Throwable) {
        }
    }

    fun getStats(context: Context): CatalogCacheStats {
        var qCount = 0
        var vCount = 0
        var bytes = 0L
        try {
            queriesDir(context).listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".json")) {
                    qCount++
                    bytes += f.length()
                }
            }
            itemsDir(context).listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".json")) {
                    vCount++
                    bytes += f.length()
                }
            }
        } catch (_: Throwable) {
        }
        return CatalogCacheStats(queryCount = qCount, videoCount = vCount, diskBytes = bytes)
    }

    fun clearAll(context: Context): Int {
        var deleted = 0
        try {
            NativeMetaPrefetcher.clearMemoryCache()
            listOf(queriesDir(context), itemsDir(context)).forEach { dir ->
                dir.listFiles()?.forEach { f ->
                    if (f.isFile && f.delete()) deleted++
                }
            }
        } catch (_: Throwable) {
        }
        return deleted
    }

    private fun readVideoItem(iDir: File, keyHash: String): NativeVodSearchItem? {
        return try {
            val f = File(iDir, "$keyHash.json")
            if (!f.isFile || f.length() < 8L) return null
            val o = JSONObject(f.readText(Charsets.UTF_8))
            val title = o.optString("title", "").trim()
            if (title.isEmpty()) return null
            val fallbacks = ArrayList<String>()
            o.optJSONArray("posterFallbacks")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val u = arr.optString(i, "").trim()
                    if (u.isNotEmpty()) fallbacks.add(u)
                }
            }
            NativeVodSearchItem(
                id = o.optString("id", ""),
                title = title,
                posterUrl = o.optString("posterUrl", ""),
                remarks = o.optString("remarks", ""),
                typeName = o.optString("typeName", ""),
                year = o.optString("year", ""),
                area = o.optString("area", ""),
                playLines = NativeStore.parseVodPlayLinesJson(o.optString("playLinesJson", "")),
                sourceSiteName = o.optString("sourceSiteName", ""),
                sourceBaseUrl = o.optString("sourceBaseUrl", ""),
                score = o.optString("score", ""),
                director = o.optString("director", ""),
                actors = o.optString("actors", ""),
                plot = o.optString("plot", ""),
                detailUrl = o.optString("detailUrl", ""),
                engineTag = o.optString("engineTag", "CMS"),
                posterFallbacks = fallbacks,
                releaseDate = o.optString("releaseDate", ""),
                extraMeta = NativeVodMetaEngine.parseFieldsJson(o.optString("extraMetaJson", "")),
                metaEnrichedAtMs = o.optLong("metaEnrichedAtMs", 0L),
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun writeVideoItem(
        iDir: File,
        keyHash: String,
        item: NativeVodSearchItem,
        forceReplaceMeta: Boolean = false,
    ) {
        val f = File(iDir, "$keyHash.json")
        val existingObj: JSONObject? = if (f.isFile) {
            try { JSONObject(f.readText(Charsets.UTF_8)) } catch (_: Throwable) { null }
        } else null
        val existingPoster = existingObj?.optString("posterUrl", "").orEmpty()
        val existingPlot = existingObj?.optString("plot", "").orEmpty()
        val existingDirector = existingObj?.optString("director", "").orEmpty()
        val existingActors = existingObj?.optString("actors", "").orEmpty()
        val existingRelease = existingObj?.optString("releaseDate", "").orEmpty()
        val existingExtraMetaJson = existingObj?.optString("extraMetaJson", "").orEmpty()
        val existingEnrichedAt = existingObj?.optLong("metaEnrichedAtMs", 0L) ?: 0L
        val existingPlayLinesJson = existingObj?.optString("playLinesJson", "").orEmpty()

        val incomingPlayLinesJson = NativeStore.buildPlayLinesJson(item.playLines)
        val mergedPlayLinesJson = if (!forceReplaceMeta && item.playLines.isEmpty() && existingPlayLinesJson.length > 4) {
            existingPlayLinesJson
        } else {
            incomingPlayLinesJson
        }
        val incomingExtraMetaJson = NativeVodMetaEngine.buildFieldsJson(item.extraMeta)
        val mergedExtraMetaJson = if (forceReplaceMeta || incomingExtraMetaJson.isNotEmpty()) {
            incomingExtraMetaJson
        } else {
            existingExtraMetaJson
        }
        val mergedEnrichedAt = if (forceReplaceMeta && item.metaEnrichedAtMs > 0L) {
            item.metaEnrichedAtMs
        } else {
            maxOf(item.metaEnrichedAtMs.coerceAtLeast(0L), existingEnrichedAt)
        }

        val fbArr = JSONArray()
        for (u in item.posterFallbacks.take(6)) fbArr.put(u)
        val obj = JSONObject().apply {
            put("id", item.id)
            put("title", item.title)
            put("posterUrl", item.posterUrl.ifBlank { existingPoster })
            put("remarks", item.remarks)
            put("typeName", item.typeName)
            put("year", item.year)
            put("area", item.area)
            put("playLinesJson", mergedPlayLinesJson)
            put("sourceSiteName", item.sourceSiteName)
            put("sourceBaseUrl", item.sourceBaseUrl)
            put("score", item.score)
            put("director", item.director.ifBlank { existingDirector })
            put("actors", item.actors.ifBlank { existingActors })
            put("plot", item.plot.ifBlank { existingPlot })
            put("detailUrl", item.detailUrl)
            put("engineTag", item.engineTag)
            put("posterFallbacks", fbArr)
            put("releaseDate", item.releaseDate.ifBlank { existingRelease })
            if (mergedExtraMetaJson.isNotEmpty()) put("extraMetaJson", mergedExtraMetaJson)
            if (mergedEnrichedAt > 0L) put("metaEnrichedAtMs", mergedEnrichedAt)
            put("updatedAtMs", System.currentTimeMillis())
        }
        writeTextAtomic(f, obj.toString())
    }

    private fun writeTextAtomic(target: File, text: String) {
        try {
            val parent = target.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            val tmp = File(parent, "${target.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private fun sha256Hex(input: String): String {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val digest = md.digest(input.toByteArray(Charsets.UTF_8))
            val hex = "0123456789abcdef"
            val chars = CharArray(digest.size * 2)
            for (i in digest.indices) {
                val b = digest[i].toInt() and 0xFF
                chars[i * 2] = hex[b ushr 4]
                chars[i * 2 + 1] = hex[b and 0x0F]
            }
            String(chars)
        } catch (_: Throwable) {
            input.hashCode().toUInt().toString(16)
        }
    }
}
