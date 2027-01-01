package com.streamforge.cloudstream

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

/**
 * High-performance two-tier async poster cache (12 MB RAM LruCache + disk cache)
 * with downsampled RGB_565 decoding, ProxyRouter routing, and in-flight deduplication.
 * Zero third-party dependencies (no Coil/Glide needed).
 */
object NativePosterLoader {
    private const val DISK_DIR_NAME = "native_posters_v1"
    private const val MAX_RAM_BYTES = 12 * 1024 * 1024
    private const val MAX_DOWNLOAD_BYTES = 2 * 1024 * 1024
    private const val MAX_DISK_FILES = 180
    private const val CONNECT_TIMEOUT_MS = 5500
    private const val READ_TIMEOUT_MS = 6500
    private const val MAX_REDIRECTS = 2
    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val memoryCache = object : LruCache<String, ImageBitmap>(MAX_RAM_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int {
            // Decoded with RGB_565 (~2 bytes/pixel)
            return (value.width * value.height * 2).coerceAtLeast(1024)
        }
    }

    // Negative cache for broken/404 poster URLs so scrolling never re-fetches dead links
    private const val FAILED_TTL_MS = 60_000L
    private const val RECOVERY_SUCCESS_TTL_MS = 15 * 60_000L
    private const val RECOVERY_EMPTY_TTL_MS = 90_000L
    private val failedCache = LruCache<String, Long>(240)
    private val recoveryCache = LruCache<String, Pair<Long, List<String>>>(120)
    private val recoverySemaphore = Semaphore(2)
    private val hashCache = LruCache<String, String>(512)
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val PLACEHOLDER_POSTER_FILE_RE = Regex(
        """(?:blank|spacer|transparent|loading|spinner|placeholder|1x1|no[-_]?(?:image|cover|poster)|default[-_]?(?:cover|poster|thumb|image|img)|favicon|site[-_]?logo)\.(?:gif|png|jpe?g|webp|svg|ico)(?:[?#]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val PLACEHOLDER_POSTER_PATH_RE = Regex(
        """/(?:flag|flags|badge|badges|icon|icons|emoji|avatar|logo)/""",
        RegexOption.IGNORE_CASE,
    )
    private val STANDALONE_LOGO_RE = Regex(
        """/logo\.(?:png|jpe?g|webp|svg|gif)(?:[?#]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val sha256Local = object : ThreadLocal<MessageDigest?>() {
        override fun initialValue(): MessageDigest? {
            return try {
                MessageDigest.getInstance("SHA-256")
            } catch (_: Throwable) {
                null
            }
        }
    }

    private val inFlightLock = Any()
    private val inFlight = HashMap<String, CompletableDeferred<ImageBitmap?>>()
    private val writeCounter = AtomicInteger(0)
    private val prefetchSemaphore = Semaphore(2)
    @Volatile
    private var diskDirReady = false

    data class CacheStats(
        val ramEntries: Int,
        val diskFiles: Int,
        val diskBytes: Long,
    )

    private fun buildCacheKey(url: String, maxDimPx: Int): String {
        return "$maxDimPx|$url"
    }

    fun getMemoryCached(url: String, maxDimPx: Int = 280): ImageBitmap? {
        if (!isAllowedHttpUrl(url)) return null
        return memoryCache.get(buildCacheKey(url.trim(), maxDimPx))
    }

    fun clearMemoryCache() {
        memoryCache.evictAll()
    }

    fun clearFailedCache() {
        failedCache.evictAll()
    }

    fun getCacheStats(context: Context): CacheStats {
        val ramCount = memoryCache.snapshot().size
        var filesCount = 0
        var totalBytes = 0L
        try {
            val diskDir = File(context.applicationContext.cacheDir, DISK_DIR_NAME)
            val files = diskDir.listFiles()
            if (files != null) {
                for (f in files) {
                    if (f.isFile) {
                        filesCount++
                        totalBytes += f.length()
                    }
                }
            }
        } catch (_: Throwable) {
            // ignore stat error
        }
        return CacheStats(ramEntries = ramCount, diskFiles = filesCount, diskBytes = totalBytes)
    }

    fun clearAllCaches(context: Context): Int {
        memoryCache.evictAll()
        failedCache.evictAll()
        recoveryCache.evictAll()
        hashCache.evictAll()
        diskDirReady = false
        var deleted = 0
        try {
            val diskDir = File(context.applicationContext.cacheDir, DISK_DIR_NAME)
            val files = diskDir.listFiles()
            if (files != null) {
                for (f in files) {
                    if (f.isFile && f.delete()) deleted++
                }
            }
        } catch (_: Throwable) {
            // ignore cleanup error
        }
        return deleted
    }

    /** Evicts a single poster URL from RAM cache, negative cache, hash cache, and disk cache. */
    fun evictPosterUrl(context: Context, rawUrl: String) {
        val url = rawUrl.trim()
        if (url.isEmpty()) return
        val isDataUrl = url.startsWith("data:", ignoreCase = true)
        val keySuffix = if (isDataUrl) "${url.take(128)}:${url.length}" else url
        failedCache.remove(url)
        val ramKeys = memoryCache.snapshot().keys.filter { it.endsWith("|$keySuffix") }
        for (k in ramKeys) {
            memoryCache.remove(k)
        }
        if (isDataUrl) return
        try {
            val hash = sha256Hex(url)
            val diskFile = File(File(context.applicationContext.cacheDir, DISK_DIR_NAME), "$hash.img")
            if (diskFile.exists()) diskFile.delete()
        } catch (_: Throwable) {
            // ignore delete failure
        }
        hashCache.remove(url)
    }

    /** Detects image MIME type from Base64 magic bytes (PNG/JPEG/GIF/WebP), overriding generic octet-stream hints. */
    fun detectImageMimeFromBase64(base64Payload: String, contentTypeHint: String = ""): String {
        val hint = contentTypeHint.substringBefore(';').trim().lowercase(java.util.Locale.US)
        if (hint.startsWith("image/") && hint != "image/unknown") return hint
        val clean = base64Payload.trimStart()
        return when {
            clean.startsWith("iVBOR") -> "image/png"
            clean.startsWith("/9j/") -> "image/jpeg"
            clean.startsWith("R0lGOD") -> "image/gif"
            clean.startsWith("UklGR") -> "image/webp"
            else -> if (hint.isNotEmpty() && hint != "application/octet-stream") hint else "image/jpeg"
        }
    }

    /** Decodes a data:image Base64 or octet-stream data URL into a downsampled ImageBitmap using magic-byte sniffing. */
    private fun decodeDataImageUrl(dataUrl: String, maxDimPx: Int): ImageBitmap? {
        val trimmed = dataUrl.trim()
        if (!trimmed.startsWith("data:", ignoreCase = true)) return null
        val commaIdx = trimmed.indexOf(',')
        if (commaIdx <= 5 || commaIdx >= trimmed.length - 1) return null
        val meta = trimmed.substring(5, commaIdx)
        if (!meta.contains(";base64", ignoreCase = true)) return null
        val hintMime = meta.substringBefore(';').trim()
        val b64 = trimmed.substring(commaIdx + 1)
        val detectedMime = detectImageMimeFromBase64(b64, hintMime)
        if (!detectedMime.startsWith("image/")) return null
        return try {
            val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            if (bytes.size < 32 || bytes.size > MAX_DOWNLOAD_BYTES) null else decodeDownsampled(bytes, maxDimPx)?.asImageBitmap()
        } catch (_: Throwable) {
            null
        }
    }

    /** Unified placeholder, logo, icon, and lazy-stub filter matching Web posterResolver rules. */
    fun isPlaceholderPosterUrl(raw: String?): Boolean {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.isEmpty()) return true
        val low = cleaned.lowercase(java.util.Locale.US)
        if (low.startsWith("data:") || low.startsWith("javascript:") || low.startsWith("blob:")) return true
        if (PLACEHOLDER_POSTER_FILE_RE.containsMatchIn(low)) return true
        if (STANDALONE_LOGO_RE.containsMatchIn(low)) return true
        if (PLACEHOLDER_POSTER_PATH_RE.containsMatchIn(low)) return true
        return false
    }

    /** Extracts prioritized remote cover candidates from a detail page HTML snippet. */
    fun extractPosterCandidatesFromHtml(html: String, baseUrl: String): List<String> {
        if (html.isEmpty()) return emptyList()
        val results = ArrayList<String>(6)
        val seen = HashSet<String>()
        val baseParsed = try { URL(baseUrl) } catch (_: Throwable) { null }

        fun resolve(raw: String?): String? {
            val cleaned = raw?.trim()?.replace("&amp;", "&").orEmpty()
            if (isPlaceholderPosterUrl(cleaned)) return null
            val abs = try {
                if (baseParsed != null) URL(baseParsed, cleaned).toString() else cleaned
            } catch (_: Throwable) {
                return null
            }
            return if (isAllowedHttpUrl(abs)) abs else null
        }

        fun push(raw: String?) {
            if (results.size >= 6) return
            val url = resolve(raw) ?: return
            if (seen.add(url)) results.add(url)
        }

        val attrOrder = listOf(
            Regex("""\bdata-original=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""\bdata-src=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""\bdata-lazy-src=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""\bdata-lazy=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""\bdata-echo=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""\bdata-thumb=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""\bdata-bg=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""\bsrc=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
        )

        // 1) High-confidence rendered DOM covers
        val coverImgRe = Regex(
            """<img\b[^>]*\bclass=["'][^"']*\b(?:cover|poster|vod-?poster|movie-?poster|detail-?poster)\b[^"']*["'][^>]*>""",
            RegexOption.IGNORE_CASE,
        )
        for (m in coverImgRe.findAll(html)) {
            for (ar in attrOrder) {
                ar.find(m.value)?.groupValues?.getOrNull(1)?.let { push(it) }
            }
        }
        val coverWrapRe = Regex(
            """<div\b[^>]*\bclass=["'][^"']*(?:card__cover|movie-poster|detail-poster|video-poster|player-poster|stui-content__thumb|module-info-poster)[^"']*["'][^>]*>[\s\S]{0,600}?<img\b[^>]*>""",
            RegexOption.IGNORE_CASE,
        )
        val innerImgRe = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
        for (m in coverWrapRe.findAll(html)) {
            val imgTag = innerImgRe.find(m.value)?.value ?: continue
            for (ar in attrOrder) {
                ar.find(imgTag)?.groupValues?.getOrNull(1)?.let { push(it) }
            }
        }

        // 2) <video/div/section poster="..." or data-poster="...">
        val posterAttrRe = Regex("""<(?:video|div|section)[^>]+(?:data-poster|poster)=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        for (m in posterAttrRe.findAll(html)) push(m.groupValues[1])

        // 3) Meta tags (og:image / twitter:image)
        val metaPatterns = listOf(
            Regex("""<meta[^>]+(?:property|name)=["'](?:og:image:secure_url|og:image|twitter:image|twitter:image:src)["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["'](?:og:image:secure_url|og:image|twitter:image|twitter:image:src)["']""", RegexOption.IGNORE_CASE),
        )
        for (re in metaPatterns) {
            for (m in re.findAll(html)) push(m.groupValues[1])
        }

        // 4) JSON-LD thumbnailUrl / poster / image
        val jsonLdRe = Regex("\"(?:thumbnailUrl|poster|image)\"\\s*:\\s*\"(https?:[^\"]+)\"", RegexOption.IGNORE_CASE)
        for (m in jsonLdRe.findAll(html)) push(m.groupValues[1].replace("\\/", "/"))

        // 5) CSS background-image
        val bgRe = Regex("""background-image\s*:\s*url\(\s*["']?([^"')]+)["']?\s*\)""", RegexOption.IGNORE_CASE)
        val imgExtRe = Regex("""\.(?:jpe?g|png|webp|avif)(?:[?#]|$)""", RegexOption.IGNORE_CASE)
        for (m in bgRe.findAll(html)) {
            val url = resolve(m.groupValues[1])
            if (url != null && imgExtRe.containsMatchIn(url) && seen.add(url)) results.add(url)
            if (results.size >= 6) return results
        }

        // 6) Fallback plausible poster <img> tags (check lazy attrs strictly before src)
        val anyImgRe = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
        for (m in anyImgRe.findAll(html)) {
            val tag = m.value
            for (ar in attrOrder) {
                val raw = ar.find(tag)?.groupValues?.getOrNull(1) ?: continue
                val url = resolve(raw)
                if (url != null && imgExtRe.containsMatchIn(url) && seen.add(url)) {
                    results.add(url)
                    break
                }
            }
            if (results.size >= 6) break
        }
        return results
    }

    /** Fetches a detail page (cached with bounded TTL) and returns prioritized cover candidates. */
    suspend fun recoverPosterCandidatesFromDetailPage(
        detailUrl: String,
        useProxy: Boolean = false,
    ): List<String> {
        val cleanDetail = detailUrl.trim()
        if (!isAllowedHttpUrl(cleanDetail)) return emptyList()
        val now = System.currentTimeMillis()
        recoveryCache.get(cleanDetail)?.let { (exp, list) ->
            if (now < exp) return list
            recoveryCache.remove(cleanDetail)
        }
        return recoverySemaphore.withPermit {
            val now2 = System.currentTimeMillis()
            recoveryCache.get(cleanDetail)?.let { (exp, list) ->
                if (now2 < exp) return@withPermit list
            }
            val candidates = withContext(Dispatchers.IO) {
                var conn: HttpURLConnection? = null
                val origin = try {
                    val u = URL(cleanDetail)
                    val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
                    "${u.protocol}://${u.host}$portPart"
                } catch (_: Throwable) {
                    cleanDetail
                }
                try {
                    val activeConn = ProxyRouter.openConnection(URL(cleanDetail), useProxy)
                    conn = activeConn
                    activeConn.connectTimeout = 5000
                    activeConn.readTimeout = 6000
                    activeConn.instanceFollowRedirects = true
                    val ua = NativeStore.getEphemeralHostSessionUserAgent(cleanDetail).ifBlank { DEFAULT_USER_AGENT }
                    activeConn.setRequestProperty("User-Agent", ua)
                    activeConn.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
                    activeConn.setRequestProperty("Referer", "$origin/")
                    val cookie = NativeStore.getEphemeralHostSessionCookie(cleanDetail)
                    if (cookie.isNotBlank()) activeConn.setRequestProperty("Cookie", cookie)
                    val code = activeConn.responseCode
                    if (code in 200..299) {
                        val html = NativeStore.readBoundedDecoded(
                            stream = activeConn.inputStream,
                            maxBytes = 320 * 1024,
                            contentTypeHeader = activeConn.contentType,
                        )
                        val direct = extractPosterCandidatesFromHtml(html, activeConn.url?.toString() ?: cleanDetail)
                        if (direct.isNotEmpty()) {
                            direct
                        } else {
                            val relayRes = NativeStore.fetchHtmlViaWebViewRelay(cleanDetail, origin, 7_500)
                            if (relayRes != null && relayRes.first in 200..299 && relayRes.second.isNotBlank()) {
                                extractPosterCandidatesFromHtml(relayRes.second, relayRes.third.ifBlank { cleanDetail })
                            } else {
                                emptyList()
                            }
                        }
                    } else if (code == 403 || code == 503) {
                        val relayRes = NativeStore.fetchHtmlViaWebViewRelay(cleanDetail, origin, 7_500)
                        if (relayRes != null && relayRes.first in 200..299 && relayRes.second.isNotBlank()) {
                            extractPosterCandidatesFromHtml(relayRes.second, relayRes.third.ifBlank { cleanDetail })
                        } else {
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }
                } catch (_: Throwable) {
                    val relayRes = NativeStore.fetchHtmlViaWebViewRelay(cleanDetail, origin, 7_500)
                    if (relayRes != null && relayRes.first in 200..299 && relayRes.second.isNotBlank()) {
                        extractPosterCandidatesFromHtml(relayRes.second, relayRes.third.ifBlank { cleanDetail })
                    } else {
                        emptyList()
                    }
                } finally {
                    try { conn?.disconnect() } catch (_: Throwable) {}
                }
            }
            val ttl = if (candidates.isNotEmpty()) RECOVERY_SUCCESS_TTL_MS else RECOVERY_EMPTY_TTL_MS
            recoveryCache.put(cleanDetail, (System.currentTimeMillis() + ttl) to candidates)
            candidates
        }
    }

    /**
     * Bounded low-concurrency background prefetch for upcoming poster thumbnails.
     * Skips URLs already in RAM or recently failed so scroll stays silky smooth.
     */
    suspend fun prefetch(
        context: Context,
        items: List<Triple<String, String, Boolean>>,
        maxDimPx: Int = 280,
    ) {
        if (items.isEmpty()) return
        val appCtx = context.applicationContext
        val targetDim = maxDimPx.coerceIn(64, 640)
        coroutineScope {
            for ((rawUrl, referer, useProxy) in items) {
                val url = rawUrl.trim()
                if (!isAllowedHttpUrl(url) || isPlaceholderPosterUrl(url)) continue
                if (memoryCache.get(buildCacheKey(url, targetDim)) != null) continue
                if (isRecentlyFailed(url)) continue
                launch(Dispatchers.IO) {
                    prefetchSemaphore.withPermit {
                        if (memoryCache.get(buildCacheKey(url, targetDim)) == null && !isRecentlyFailed(url)) {
                            load(
                                context = appCtx,
                                rawUrl = url,
                                referer = referer,
                                useProxy = useProxy,
                                maxDimPx = targetDim,
                            )
                        }
                    }
                }
            }
        }
    }

    fun trimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE
        ) {
            memoryCache.evictAll()
            hashCache.evictAll()
        } else if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            memoryCache.trimToSize(MAX_RAM_BYTES / 2)
            hashCache.trimToSize(256)
        }
    }

    private fun isRecentlyFailed(url: String): Boolean {
        val ts = failedCache.get(url) ?: return false
        if (System.currentTimeMillis() - ts < FAILED_TTL_MS) {
            return true
        }
        failedCache.remove(url)
        return false
    }

    suspend fun load(
        context: Context,
        rawUrl: String,
        referer: String = "",
        useProxy: Boolean = false,
        maxDimPx: Int = 280,
        detailUrl: String = "",
        onPosterRecovered: ((String) -> Unit)? = null,
    ): ImageBitmap? {
        val url = rawUrl.trim()
        val targetDim = maxDimPx.coerceIn(64, 640)
        if (url.startsWith("data:", ignoreCase = true)) {
            val cacheKey = buildCacheKey(url.take(128) + ":" + url.length, targetDim)
            memoryCache.get(cacheKey)?.let { return it }
            val decoded = decodeDataImageUrl(url, targetDim)
            if (decoded != null) {
                memoryCache.put(cacheKey, decoded)
                return decoded
            }
            if (detailUrl.isNotBlank()) {
                return tryRecoverPosterFromDetail(context, "", detailUrl, referer, useProxy, targetDim, onPosterRecovered)
            }
            return null
        }
        val cleanDetail = detailUrl.trim()
        if (!isAllowedHttpUrl(url) || isPlaceholderPosterUrl(url)) {
            if (isAllowedHttpUrl(cleanDetail)) {
                return tryRecoverPosterFromDetail(context, url, cleanDetail, referer, useProxy, targetDim, onPosterRecovered)
            }
            return null
        }
        val cacheKey = buildCacheKey(url, targetDim)

        memoryCache.get(cacheKey)?.let { return it }
        if (isRecentlyFailed(url)) {
            if (isAllowedHttpUrl(cleanDetail)) {
                return tryRecoverPosterFromDetail(context, url, cleanDetail, referer, useProxy, targetDim, onPosterRecovered)
            }
            return null
        }

        var isOwner = false
        val deferred: CompletableDeferred<ImageBitmap?>
        synchronized(inFlightLock) {
            val existing = inFlight[cacheKey]
            if (existing != null) {
                deferred = existing
            } else {
                deferred = CompletableDeferred()
                inFlight[cacheKey] = deferred
                isOwner = true
            }
        }

        if (!isOwner) {
            return deferred.await()
        }

        val appCtx = context.applicationContext
        var result: ImageBitmap? = null
        try {
            result = withContext(Dispatchers.IO) {
                fetchOrReadPoster(appCtx, url, referer.trim(), useProxy, targetDim)
            }
            if (result != null) {
                memoryCache.put(cacheKey, result)
                failedCache.remove(url)
            } else {
                failedCache.put(url, System.currentTimeMillis())
                if (isAllowedHttpUrl(cleanDetail)) {
                    val recovered = tryRecoverPosterFromDetail(appCtx, url, cleanDetail, referer, useProxy, targetDim, onPosterRecovered)
                    if (recovered != null) {
                        memoryCache.put(cacheKey, recovered)
                        result = recovered
                    }
                }
            }
            return result
        } finally {
            synchronized(inFlightLock) {
                inFlight.remove(cacheKey)
            }
            deferred.complete(result)
        }
    }

    private suspend fun tryRecoverPosterFromDetail(
        context: Context,
        failedUrl: String,
        detailUrl: String,
        referer: String,
        useProxy: Boolean,
        targetDim: Int,
        onPosterRecovered: ((String) -> Unit)? = null,
    ): ImageBitmap? {
        val candidates = recoverPosterCandidatesFromDetailPage(detailUrl, useProxy)
        if (candidates.isEmpty()) return null
        val appCtx = context.applicationContext
        val effectiveReferer = referer.ifBlank { detailUrl }.trim()
        for (cand in candidates) {
            if (cand == failedUrl || isRecentlyFailed(cand)) continue
            val candKey = buildCacheKey(cand, targetDim)
            memoryCache.get(candKey)?.let {
                onPosterRecovered?.invoke(cand)
                return it
            }
            val bmp = withContext(Dispatchers.IO) {
                fetchOrReadPoster(appCtx, cand, effectiveReferer, useProxy, targetDim)
            }
            if (bmp != null) {
                memoryCache.put(candKey, bmp)
                failedCache.remove(cand)
                onPosterRecovered?.invoke(cand)
                return bmp
            } else {
                failedCache.put(cand, System.currentTimeMillis())
            }
        }
        return null
    }

    private fun fetchOrReadPoster(
        appCtx: Context,
        url: String,
        referer: String,
        useProxy: Boolean,
        maxDimPx: Int,
    ): ImageBitmap? {
        val diskDir = File(appCtx.cacheDir, DISK_DIR_NAME)
        if (!diskDirReady) {
            if (!diskDir.exists()) {
                diskDir.mkdirs()
            }
            diskDirReady = true
        }
        val fileName = sha256Hex(url) + ".img"
        val diskFile = File(diskDir, fileName)

        // 1) Try disk cache first (single stat syscall via length())
        val diskLen = diskFile.length()
        if (diskLen in 64..MAX_DOWNLOAD_BYTES.toLong()) {
            val bytes = try {
                diskFile.readBytes()
            } catch (_: Throwable) {
                null
            }
            if (bytes != null) {
                val decoded = decodeDownsampled(bytes, maxDimPx)
                if (decoded != null) {
                    try {
                        diskFile.setLastModified(System.currentTimeMillis())
                    } catch (_: Throwable) {
                        // ignore mtime update failure
                    }
                    return decoded.asImageBitmap()
                }
                // Corrupt cached bytes: delete so we can refetch cleanly
                try {
                    diskFile.delete()
                } catch (_: Throwable) {
                    // ignore delete failure
                }
            }
        }

        // 2) Fetch over ProxyRouter with short timeouts & redirect cap
        val bytes = downloadBytes(url, referer, useProxy) ?: return null
        val decoded = decodeDownsampled(bytes, maxDimPx) ?: return null

        // Write validated image bytes to disk atomically
        try {
            val tmp = File(diskDir, "$fileName.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(diskFile)) {
                diskFile.writeBytes(bytes)
                tmp.delete()
            }
            if (writeCounter.incrementAndGet() % 24 == 0) {
                trimDiskCacheIfNeeded(diskDir)
            }
        } catch (_: Throwable) {
            diskDirReady = false
            // Disk cache failure should never block rendering
        }

        return decoded.asImageBitmap()
    }

    private fun downloadBytes(startUrl: String, referer: String, useProxy: Boolean): ByteArray? {
        var currentUrl = startUrl
        var redirects = 0
        while (redirects <= MAX_REDIRECTS) {
            if (!isAllowedHttpUrl(currentUrl)) return null
            var conn: HttpURLConnection? = null
            try {
                conn = ProxyRouter.openConnection(URL(currentUrl), useProxy)
                conn.requestMethod = "GET"
                conn.instanceFollowRedirects = false
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                conn.setRequestProperty("Accept", "image/avif,image/webp,image/png,image/jpeg,image/*;q=0.8,*/*;q=0.5")
                val ua = NativeStore.getEphemeralHostSessionUserAgent(currentUrl).ifBlank { DEFAULT_USER_AGENT }
                conn.setRequestProperty("User-Agent", ua)
                conn.setRequestProperty("Sec-Fetch-Dest", "image")
                conn.setRequestProperty("Sec-Fetch-Mode", "no-cors")
                val cookie = NativeStore.getEphemeralHostSessionCookie(currentUrl)
                    .ifBlank { if (referer.isNotBlank()) NativeStore.getEphemeralHostSessionCookie(referer) else "" }
                if (cookie.isNotBlank()) {
                    conn.setRequestProperty("Cookie", cookie)
                }
                if (referer.isNotEmpty() && isAllowedHttpUrl(referer)) {
                    conn.setRequestProperty("Referer", referer)
                }

                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                    code == HttpURLConnection.HTTP_MOVED_TEMP ||
                    code == HttpURLConnection.HTTP_SEE_OTHER ||
                    code == 307 ||
                    code == 308
                ) {
                    val loc = conn.getHeaderField("Location")?.trim() ?: return null
                    if (loc.isEmpty()) return null
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) return null

                val declaredLen = conn.getHeaderField("Content-Length")?.trim()?.toLongOrNull() ?: -1L
                if (declaredLen > MAX_DOWNLOAD_BYTES.toLong()) return null

                val ct = conn.getHeaderField("Content-Type") ?: ""
                if (ct.startsWith("text/", ignoreCase = true) ||
                    ct.contains("json", ignoreCase = true) ||
                    ct.contains("html", ignoreCase = true)
                ) {
                    return null
                }

                conn.inputStream.use { input ->
                    val initialCap = if (declaredLen > 0L) {
                        minOf(256 * 1024, declaredLen.toInt()).coerceAtLeast(4096)
                    } else {
                        16384
                    }
                    val bos = ByteArrayOutputStream(initialCap)
                    val buf = ByteArray(16384)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        total += n
                        if (total > MAX_DOWNLOAD_BYTES) {
                            return null
                        }
                        bos.write(buf, 0, n)
                    }
                    return if (total >= 64) bos.toByteArray() else null
                }
            } catch (_: Throwable) {
                return null
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                    // ignore
                }
            }
        }
        return null
    }

    private fun decodeDownsampled(bytes: ByteArray, maxDimPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return null

            var sampleSize = 1
            while ((srcW / sampleSize) > maxDimPx * 2 || (srcH / sampleSize) > maxDimPx * 2) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun trimDiskCacheIfNeeded(diskDir: File) {
        try {
            val files = diskDir.listFiles()?.filter { it.isFile && it.name.endsWith(".img") } ?: return
            if (files.size <= MAX_DISK_FILES) return
            // Snapshot mtime once per file (O(N) stat syscalls instead of O(N log N))
            val sorted = files.map { it to it.lastModified() }.sortedBy { it.second }
            val toDelete = sorted.size - MAX_DISK_FILES
            for (i in 0 until toDelete) {
                sorted[i].first.delete()
            }
        } catch (_: Throwable) {
            // ignore cleanup failures
        }
    }

    private fun isAllowedHttpUrl(url: String): Boolean {
        val len = url.length
        var start = 0
        while (start < len && url[start] <= ' ') start++
        if (len - start < 8) return false
        return url.regionMatches(start, "https://", 0, 8, ignoreCase = true) ||
            url.regionMatches(start, "http://", 0, 7, ignoreCase = true)
    }

    private fun sha256Hex(input: String): String {
        hashCache.get(input)?.let { return it }
        val result = try {
            val md = sha256Local.get() ?: MessageDigest.getInstance("SHA-256")
            md.reset()
            val digest = md.digest(input.toByteArray(Charsets.UTF_8))
            val chars = CharArray(digest.size * 2)
            for (i in digest.indices) {
                val hex = digest[i].toInt() and 0xFF
                chars[i * 2] = HEX_CHARS[hex ushr 4]
                chars[i * 2 + 1] = HEX_CHARS[hex and 0x0F]
            }
            String(chars)
        } catch (_: Throwable) {
            input.hashCode().toUInt().toString(16)
        }
        hashCache.put(input, result)
        return result
    }
}

/**
 * Remembers an asynchronously loaded, downsampled poster thumbnail.
 * Returns any RAM-cached ImageBitmap synchronously on frame 1 to avoid scroll flicker.
 */
@Composable
fun rememberRemotePoster(
    url: String,
    referer: String = "",
    useProxy: Boolean = false,
    maxDimPx: Int = 280,
    detailUrl: String = "",
    onPosterRecovered: ((String) -> Unit)? = null,
): ImageBitmap? {
    val context = LocalContext.current
    val cleanUrl = remember(url) { url.trim() }
    val cleanDetail = remember(detailUrl) { detailUrl.trim() }
    val cached = remember(cleanUrl, maxDimPx) { NativePosterLoader.getMemoryCached(cleanUrl, maxDimPx) }
    val state by produceState<ImageBitmap?>(
        initialValue = cached,
        key1 = cleanUrl,
        key2 = "$useProxy|$cleanDetail",
        key3 = maxDimPx,
    ) {
        if (cleanUrl.isEmpty() && cleanDetail.isEmpty()) {
            value = null
        } else if (cached != null) {
            value = cached
        } else {
            value = NativePosterLoader.load(
                context = context,
                rawUrl = cleanUrl,
                referer = referer,
                useProxy = useProxy,
                maxDimPx = maxDimPx,
                detailUrl = cleanDetail,
                onPosterRecovered = onPosterRecovered,
            )
        }
    }
    return state
}
