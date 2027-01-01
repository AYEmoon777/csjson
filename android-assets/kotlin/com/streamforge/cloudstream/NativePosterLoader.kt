package com.streamforge.cloudstream

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import java.util.concurrent.atomic.AtomicLong

/**
 * High-speed two-tier streaming poster cache:
 * - Tier 1: 24 MB RAM LruCache (instant frame-1 display + cross-resolution preview when switching layouts)
 * - Tier 2: Persistent `filesDir/native_posters_jxl_v1/` (survives OS cache eviction; manual clear only)
 * - Background non-blocking JPEG XL (libjxl) transcoding with customizable quality (default 50%),
 *   Lightning/Thunder/Falcon effort presets, pre-downscaling, and graceful native WebP fallback.
 */
object NativePosterLoader {
    private const val PERSIST_DIR_NAME = "native_posters_jxl_v1"
    private const val LEGACY_DISK_DIR_NAME = "native_posters_v1"
    private const val PREFS_CODEC = "streamforge_poster_codec_v1"
    private const val MAX_RAM_BYTES = 24 * 1024 * 1024
    private const val MAX_DOWNLOAD_BYTES = 4 * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 5500
    private const val READ_TIMEOUT_MS = 6500
    private const val MAX_REDIRECTS = 2
    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private const val KEY_ENABLED = "enabled"
    private const val KEY_PREFER_JXL = "prefer_jxl"
    private const val KEY_QUALITY = "quality"
    private const val KEY_EFFORT = "effort"
    private const val KEY_MAX_DIM = "max_dim_px"
    private const val KEY_KEEP_SMALLER = "keep_smaller"
    private const val KEY_PRELOAD_COUNT = "preload_count"
    private const val KEY_PERSIST_CATALOG = "persist_catalog"
    private const val KEY_STAT_ORIG_BYTES = "stat_orig_bytes"
    private const val KEY_STAT_COMP_BYTES = "stat_comp_bytes"
    private const val KEY_STAT_ENCODE_MS = "stat_encode_ms"
    private const val KEY_STAT_ENCODE_COUNT = "stat_encode_count"

    private val PERSIST_EXTS = arrayOf(".jxl", ".webp", ".img")

    data class PosterCodecPrefs(
        val enabled: Boolean = true,
        val preferJxl: Boolean = true,
        val quality: Int = 50,        // Default 50%
        val effort: Int = 1,          // Default 1 = Lightning (ultra-fast)
        val maxDimPx: Int = 540,      // Crisp for widescreen/grid/list while tiny on disk
        val keepSmallerOnly: Boolean = true,
        val preloadCount: Int = 12,   // Streaming lookahead preload count
        val persistCatalog: Boolean = true,
    )

    data class CacheStats(
        val ramEntries: Int,
        val diskFiles: Int,
        val diskBytes: Long,
        val jxlFiles: Int = 0,
        val webpFiles: Int = 0,
        val origFiles: Int = 0,
        val totalOrigBytes: Long = 0L,
        val totalCompBytes: Long = 0L,
        val avgEncodeMs: Long = 0L,
        val jxlEngineAvailable: Boolean = false,
    ) {
        val savedRatioPct: Int
            get() = if (totalOrigBytes > 0L && totalCompBytes in 1L..totalOrigBytes) {
                (((totalOrigBytes - totalCompBytes).toDouble() / totalOrigBytes.toDouble()) * 100.0).toInt().coerceIn(0, 99)
            } else {
                0
            }
    }

    private val memoryCache = object : LruCache<String, ImageBitmap>(MAX_RAM_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int {
            return (value.width * value.height * 2).coerceAtLeast(1024)
        }
    }

    // Track highest cached size per URL so layout switches show an instant preview with zero flicker
    private val urlFallbackPreview = LruCache<String, Pair<Int, ImageBitmap>>(160)

    private const val FAILED_TTL_MS = 60_000L
    private const val RECOVERY_SUCCESS_TTL_MS = 15 * 60_000L
    private const val RECOVERY_EMPTY_TTL_MS = 90_000L
    private val failedCache = LruCache<String, Long>(240)
    private val recoveryCache = LruCache<String, Pair<Long, List<String>>>(120)
    private val recoverySemaphore = Semaphore(3)
    private val hashCache = LruCache<String, String>(1024)
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val PLACEHOLDER_POSTER_FILE_RE = Regex(
        """(?:blank|spacer|transparent|loading|spinner|placeholder|1x1|no[-_]?(?:image|cover|poster)|default[-_]?(?:cover|poster|thumb|image|img)|favicon|site[-_]?logo)\.(?:gif|png|jpe?g|webp|svg|ico|jxl)(?:[?#]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val PLACEHOLDER_POSTER_PATH_RE = Regex(
        """/(?:flag|flags|badge|badges|icon|icons|emoji|avatar|logo)/""",
        RegexOption.IGNORE_CASE,
    )
    private val STANDALONE_LOGO_RE = Regex(
        """/logo\.(?:png|jpe?g|webp|svg|gif|jxl)(?:[?#]|$)""",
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
    private val transcodeInFlight = HashSet<String>()
    private val transcodeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val transcodeConcurrency = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
    private val transcodeSemaphore = Semaphore(transcodeConcurrency)
    private val prefetchSemaphore = Semaphore(6)
    private val statOrigBytes = AtomicLong(0L)
    private val statCompBytes = AtomicLong(0L)
    private val statEncodeMs = AtomicLong(0L)
    private val statEncodeCount = AtomicLong(0L)
    private val statFlushCounter = AtomicInteger(0)

    @Volatile
    private var prefsCache: PosterCodecPrefs? = null
    @Volatile
    private var persistDirReady = false
    @Volatile
    private var statsLoaded = false

    fun getCodecPrefs(context: Context): PosterCodecPrefs {
        prefsCache?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_CODEC, Context.MODE_PRIVATE)
        val loaded = PosterCodecPrefs(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            preferJxl = prefs.getBoolean(KEY_PREFER_JXL, true),
            quality = prefs.getInt(KEY_QUALITY, 50).coerceIn(15, 95),
            effort = prefs.getInt(KEY_EFFORT, 1).coerceIn(1, 9),
            maxDimPx = prefs.getInt(KEY_MAX_DIM, 540).coerceIn(240, 1280),
            keepSmallerOnly = prefs.getBoolean(KEY_KEEP_SMALLER, true),
            preloadCount = prefs.getInt(KEY_PRELOAD_COUNT, 12).coerceIn(2, 32),
            persistCatalog = prefs.getBoolean(KEY_PERSIST_CATALOG, true),
        )
        ensureStatsLoaded(context)
        prefsCache = loaded
        return loaded
    }

    fun saveCodecPrefs(context: Context, next: PosterCodecPrefs): PosterCodecPrefs {
        val clean = next.copy(
            quality = next.quality.coerceIn(15, 95),
            effort = next.effort.coerceIn(1, 9),
            maxDimPx = next.maxDimPx.coerceIn(240, 1280),
            preloadCount = next.preloadCount.coerceIn(2, 32),
        )
        context.applicationContext.getSharedPreferences(PREFS_CODEC, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, clean.enabled)
            .putBoolean(KEY_PREFER_JXL, clean.preferJxl)
            .putInt(KEY_QUALITY, clean.quality)
            .putInt(KEY_EFFORT, clean.effort)
            .putInt(KEY_MAX_DIM, clean.maxDimPx)
            .putBoolean(KEY_KEEP_SMALLER, clean.keepSmallerOnly)
            .putInt(KEY_PRELOAD_COUNT, clean.preloadCount)
            .putBoolean(KEY_PERSIST_CATALOG, clean.persistCatalog)
            .apply()
        prefsCache = clean
        return clean
    }

    private fun ensureStatsLoaded(context: Context) {
        if (statsLoaded) return
        synchronized(this) {
            if (statsLoaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_CODEC, Context.MODE_PRIVATE)
            statOrigBytes.set(prefs.getLong(KEY_STAT_ORIG_BYTES, 0L))
            statCompBytes.set(prefs.getLong(KEY_STAT_COMP_BYTES, 0L))
            statEncodeMs.set(prefs.getLong(KEY_STAT_ENCODE_MS, 0L))
            statEncodeCount.set(prefs.getLong(KEY_STAT_ENCODE_COUNT, 0L))
            statsLoaded = true
        }
    }

    private fun recordTranscodeStats(context: Context, origSize: Int, compSize: Int, elapsedMs: Long) {
        if (origSize <= 0 || compSize <= 0) return
        ensureStatsLoaded(context)
        val o = statOrigBytes.addAndGet(origSize.toLong())
        val c = statCompBytes.addAndGet(compSize.toLong())
        val m = statEncodeMs.addAndGet(elapsedMs.coerceAtLeast(1L))
        val n = statEncodeCount.incrementAndGet()
        if (statFlushCounter.incrementAndGet() % 4 == 0) {
            flushStats(context, o, c, m, n)
        }
    }

    private fun flushStats(context: Context, orig: Long, comp: Long, ms: Long, count: Long) {
        try {
            context.applicationContext.getSharedPreferences(PREFS_CODEC, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_STAT_ORIG_BYTES, orig)
                .putLong(KEY_STAT_COMP_BYTES, comp)
                .putLong(KEY_STAT_ENCODE_MS, ms)
                .putLong(KEY_STAT_ENCODE_COUNT, count)
                .apply()
        } catch (_: Throwable) {
        }
    }

    private fun getPersistDir(appCtx: Context): File {
        val dir = File(appCtx.filesDir, PERSIST_DIR_NAME)
        if (!persistDirReady) {
            if (!dir.exists()) dir.mkdirs()
            persistDirReady = true
        }
        return dir
    }

    private fun buildCacheKey(url: String, maxDimPx: Int): String {
        return "$maxDimPx|$url"
    }

    fun getMemoryCached(url: String, maxDimPx: Int = 280): ImageBitmap? {
        val clean = url.trim()
        if (!isAllowedHttpUrl(clean)) return null
        memoryCache.get(buildCacheKey(clean, maxDimPx))?.let { return it }
        // Instant cross-resolution fallback so switching between list / grid / widescreen never flickers
        urlFallbackPreview.get(clean)?.let { return it.second }
        return null
    }

    private fun putMemoryCached(url: String, maxDimPx: Int, bitmap: ImageBitmap) {
        memoryCache.put(buildCacheKey(url, maxDimPx), bitmap)
        val existing = urlFallbackPreview.get(url)
        if (existing == null || maxDimPx >= existing.first) {
            urlFallbackPreview.put(url, maxDimPx to bitmap)
        }
    }

    fun clearMemoryCache() {
        memoryCache.evictAll()
        urlFallbackPreview.evictAll()
    }

    fun clearFailedCache() {
        failedCache.evictAll()
    }

    fun getCacheStats(context: Context): CacheStats {
        ensureStatsLoaded(context)
        val ramCount = memoryCache.snapshot().size
        var filesCount = 0
        var totalBytes = 0L
        var jxlCount = 0
        var webpCount = 0
        var origCount = 0
        try {
            val dirs = listOf(
                File(context.applicationContext.filesDir, PERSIST_DIR_NAME),
                File(context.applicationContext.cacheDir, LEGACY_DISK_DIR_NAME),
            )
            for (d in dirs) {
                val files = d.listFiles() ?: continue
                for (f in files) {
                    if (!f.isFile) continue
                    if (f.name.endsWith(".tmp")) continue
                    filesCount++
                    totalBytes += f.length()
                    when {
                        f.name.endsWith(".jxl") -> jxlCount++
                        f.name.endsWith(".webp") -> webpCount++
                        else -> origCount++
                    }
                }
            }
        } catch (_: Throwable) {
        }
        val encCount = statEncodeCount.get()
        val avgMs = if (encCount > 0L) (statEncodeMs.get() / encCount).coerceAtLeast(1L) else 0L
        return CacheStats(
            ramEntries = ramCount,
            diskFiles = filesCount,
            diskBytes = totalBytes,
            jxlFiles = jxlCount,
            webpFiles = webpCount,
            origFiles = origCount,
            totalOrigBytes = statOrigBytes.get(),
            totalCompBytes = statCompBytes.get(),
            avgEncodeMs = avgMs,
            jxlEngineAvailable = NativeJxlCodec.isJxlEncoderAvailable(),
        )
    }

    fun clearAllCaches(context: Context): Int {
        memoryCache.evictAll()
        urlFallbackPreview.evictAll()
        failedCache.evictAll()
        recoveryCache.evictAll()
        hashCache.evictAll()
        persistDirReady = false
        statOrigBytes.set(0L)
        statCompBytes.set(0L)
        statEncodeMs.set(0L)
        statEncodeCount.set(0L)
        flushStats(context, 0L, 0L, 0L, 0L)
        var deleted = 0
        try {
            val dirs = listOf(
                File(context.applicationContext.filesDir, PERSIST_DIR_NAME),
                File(context.applicationContext.cacheDir, LEGACY_DISK_DIR_NAME),
            )
            for (d in dirs) {
                val files = d.listFiles() ?: continue
                for (f in files) {
                    if (f.isFile && f.delete()) deleted++
                }
            }
        } catch (_: Throwable) {
        }
        return deleted
    }

    /** Evicts a single poster URL from RAM cache, negative cache, hash cache, and persistent disk cache. */
    fun evictPosterUrl(context: Context, rawUrl: String) {
        val url = rawUrl.trim()
        if (url.isEmpty()) return
        val isDataUrl = url.startsWith("data:", ignoreCase = true)
        val keySuffix = if (isDataUrl) "${url.take(128)}:${url.length}" else url
        failedCache.remove(url)
        urlFallbackPreview.remove(url)
        val ramKeys = memoryCache.snapshot().keys.filter { it.endsWith("|$keySuffix") }
        for (k in ramKeys) {
            memoryCache.remove(k)
        }
        if (isDataUrl) return
        try {
            val hash = sha256Hex(url)
            val persistDir = File(context.applicationContext.filesDir, PERSIST_DIR_NAME)
            for (ext in PERSIST_EXTS) {
                val f = File(persistDir, "$hash$ext")
                if (f.exists()) f.delete()
            }
            val legacyFile = File(File(context.applicationContext.cacheDir, LEGACY_DISK_DIR_NAME), "$hash.img")
            if (legacyFile.exists()) legacyFile.delete()
        } catch (_: Throwable) {
        }
        hashCache.remove(url)
    }

    /**
     * Batch-converts existing unoptimized `.img` / legacy cached covers into JPEG XL (or WebP fallback).
     * Returns pair of (convertedCount, savedBytes).
     */
    suspend fun transcodeExistingDiskCache(
        context: Context,
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): Pair<Int, Long> = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        val cfg = getCodecPrefs(appCtx)
        val persistDir = getPersistDir(appCtx)
        val legacyDir = File(appCtx.cacheDir, LEGACY_DISK_DIR_NAME)
        val candidates = ArrayList<File>()
        try {
            persistDir.listFiles()?.forEach { f ->
                if (f.isFile && (f.name.endsWith(".img") || (!cfg.preferJxl && f.name.endsWith(".jxl")))) {
                    candidates.add(f)
                }
            }
            legacyDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".img")) {
                    candidates.add(f)
                }
            }
        } catch (_: Throwable) {
        }
        if (candidates.isEmpty()) return@withContext (0 to 0L)
        var converted = 0
        var saved = 0L
        val total = candidates.size
        candidates.forEachIndexed { idx, srcFile ->
            try {
                val hash = srcFile.name.substringBeforeLast('.')
                val bytes = srcFile.readBytes()
                if (bytes.size >= 64) {
                    val res = NativeJxlCodec.encodeFast(
                        sourceBytes = bytes,
                        decodedBitmap = null,
                        preferJxl = cfg.preferJxl,
                        quality = cfg.quality,
                        effort = cfg.effort,
                        maxDimPx = cfg.maxDimPx,
                        keepSmallerOnly = cfg.keepSmallerOnly,
                    )
                    if (res.format == "jxl" || res.format == "webp") {
                        val dstFile = File(persistDir, "$hash.${res.format}")
                        writeFileAtomic(dstFile, res.bytes)
                        if (dstFile.absolutePath != srcFile.absolutePath) {
                            srcFile.delete()
                        }
                        if (bytes.size > res.bytes.size) {
                            saved += (bytes.size - res.bytes.size).toLong()
                        }
                        recordTranscodeStats(appCtx, bytes.size, res.bytes.size, res.elapsedMs)
                        converted++
                    }
                }
            } catch (_: Throwable) {
            }
            onProgress?.invoke(idx + 1, total)
        }
        flushStats(appCtx, statOrigBytes.get(), statCompBytes.get(), statEncodeMs.get(), statEncodeCount.get())
        converted to saved
    }

    /** Detects image MIME type from Base64 magic bytes (PNG/JPEG/GIF/WebP/JXL). */
    fun detectImageMimeFromBase64(base64Payload: String, contentTypeHint: String = ""): String {
        val hint = contentTypeHint.substringBefore(';').trim().lowercase(java.util.Locale.US)
        if (hint.startsWith("image/") && hint != "image/unknown") return hint
        val clean = base64Payload.trimStart()
        return when {
            clean.startsWith("iVBOR") -> "image/png"
            clean.startsWith("/9j/") -> "image/jpeg"
            clean.startsWith("R0lGOD") -> "image/gif"
            clean.startsWith("UklGR") -> "image/webp"
            clean.startsWith("/wo") || clean.startsWith("AAAA") -> "image/jxl"
            else -> if (hint.isNotEmpty() && hint != "application/octet-stream") hint else "image/jpeg"
        }
    }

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
            if (bytes.size < 32 || bytes.size > MAX_DOWNLOAD_BYTES) null
            else NativeJxlCodec.decodeBytes(bytes, maxDimPx)?.asImageBitmap()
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

        val posterAttrRe = Regex("""<(?:video|div|section)[^>]+(?:data-poster|poster)=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        for (m in posterAttrRe.findAll(html)) push(m.groupValues[1])

        val metaPatterns = listOf(
            Regex("""<meta[^>]+(?:property|name)=["'](?:og:image:secure_url|og:image|twitter:image|twitter:image:src)["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["'](?:og:image:secure_url|og:image|twitter:image|twitter:image:src)["']""", RegexOption.IGNORE_CASE),
        )
        for (re in metaPatterns) {
            for (m in re.findAll(html)) push(m.groupValues[1])
        }

        val jsonLdRe = Regex("\"(?:thumbnailUrl|poster|image)\"\\s*:\\s*\"(https?:[^\"]+)\"", RegexOption.IGNORE_CASE)
        for (m in jsonLdRe.findAll(html)) push(m.groupValues[1].replace("\\/", "/"))

        val bgRe = Regex("""background-image\s*:\s*url\(\s*["']?([^"')]+)["']?\s*\)""", RegexOption.IGNORE_CASE)
        val imgExtRe = Regex("""\.(?:jpe?g|png|webp|avif|jxl)(?:[?#]|$)""", RegexOption.IGNORE_CASE)
        for (m in bgRe.findAll(html)) {
            val url = resolve(m.groupValues[1])
            if (url != null && imgExtRe.containsMatchIn(url) && seen.add(url)) results.add(url)
            if (results.size >= 6) return results
        }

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
     * High-concurrency streaming preload for upcoming poster covers.
     * Displays cached covers seamlessly while warming RAM & persistent JXL disk cache ahead of scroll.
     */
    suspend fun prefetch(
        context: Context,
        items: List<Triple<String, String, Boolean>>,
        maxDimPx: Int = 540,
    ) {
        if (items.isEmpty()) return
        val appCtx = context.applicationContext
        val cfg = getCodecPrefs(appCtx)
        val targetDim = maxDimPx.coerceIn(64, maxOf(cfg.maxDimPx, 640))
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
            urlFallbackPreview.evictAll()
            hashCache.evictAll()
        } else if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            memoryCache.trimToSize(MAX_RAM_BYTES / 2)
            urlFallbackPreview.trimToSize(64)
            hashCache.trimToSize(512)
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
        maxDimPx: Int = 540,
        detailUrl: String = "",
        onPosterRecovered: ((String) -> Unit)? = null,
    ): ImageBitmap? {
        val url = rawUrl.trim()
        val targetDim = maxDimPx.coerceIn(64, 960)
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
                putMemoryCached(url, targetDim, result)
                failedCache.remove(url)
            } else {
                failedCache.put(url, System.currentTimeMillis())
                if (isAllowedHttpUrl(cleanDetail)) {
                    val recovered = tryRecoverPosterFromDetail(appCtx, url, cleanDetail, referer, useProxy, targetDim, onPosterRecovered)
                    if (recovered != null) {
                        putMemoryCached(url, targetDim, recovered)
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
                putMemoryCached(cand, targetDim, bmp)
                failedCache.remove(cand)
                onPosterRecovered?.invoke(cand)
                if (getCodecPrefs(appCtx).persistCatalog) {
                    NativeCatalogCache.updateVideoPoster(appCtx, detailUrl, cand)
                }
                return bmp
            } else {
                failedCache.put(cand, System.currentTimeMillis())
            }
        }
        return null
    }

    private fun findPersistentPosterFile(persistDir: File, hash: String): File? {
        for (ext in PERSIST_EXTS) {
            val f = File(persistDir, "$hash$ext")
            val len = f.length()
            if (len in 32..MAX_DOWNLOAD_BYTES.toLong()) return f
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
        val persistDir = getPersistDir(appCtx)
        val cfg = getCodecPrefs(appCtx)
        val hash = sha256Hex(url)

        // 1) Check persistent JPEG XL / WebP / raw disk cache (never evicted by OS!)
        val persistFile = findPersistentPosterFile(persistDir, hash)
        if (persistFile != null) {
            val bytes = try { persistFile.readBytes() } catch (_: Throwable) { null }
            if (bytes != null) {
                val decoded = NativeJxlCodec.decodeBytes(bytes, maxDimPx)
                if (decoded != null) {
                    // Opportunistically upgrade raw .img to JXL in background without delaying display
                    if (cfg.enabled && persistFile.name.endsWith(".img")) {
                        enqueueBackgroundTranscode(appCtx, hash, bytes, cfg, removeLegacyFile = null)
                    }
                    return decoded.asImageBitmap()
                }
                try { persistFile.delete() } catch (_: Throwable) {}
            }
        }

        // 2) Check legacy cacheDir/.img and migrate seamlessly to persistent JXL in background
        val legacyFile = File(File(appCtx.cacheDir, LEGACY_DISK_DIR_NAME), "$hash.img")
        if (legacyFile.length() in 64..MAX_DOWNLOAD_BYTES.toLong()) {
            val bytes = try { legacyFile.readBytes() } catch (_: Throwable) { null }
            if (bytes != null) {
                val decoded = NativeJxlCodec.decodeBytes(bytes, maxDimPx)
                if (decoded != null) {
                    if (cfg.enabled) {
                        enqueueBackgroundTranscode(appCtx, hash, bytes, cfg, removeLegacyFile = legacyFile)
                    }
                    return decoded.asImageBitmap()
                }
                try { legacyFile.delete() } catch (_: Throwable) {}
            }
        }

        // 3) Download from network over ProxyRouter
        val bytes = downloadBytes(url, referer, useProxy) ?: return null
        val decoded = NativeJxlCodec.decodeBytes(bytes, maxDimPx) ?: return null

        // 4) Render immediately (0ms transcode stall!), persist & transcode to JXL asynchronously
        if (cfg.enabled) {
            enqueueBackgroundTranscode(appCtx, hash, bytes, cfg, removeLegacyFile = null)
        } else {
            val rawOut = File(persistDir, "$hash.img")
            writeFileAtomic(rawOut, bytes)
        }

        return decoded.asImageBitmap()
    }

    /**
     * Non-blocking ultra-fast background transcoding to JPEG XL (or WebP fallback).
     * Deduplicated per image hash so concurrent requests never double-encode.
     */
    private fun enqueueBackgroundTranscode(
        appCtx: Context,
        hash: String,
        sourceBytes: ByteArray,
        cfg: PosterCodecPrefs,
        removeLegacyFile: File?,
    ) {
        synchronized(transcodeInFlight) {
            if (!transcodeInFlight.add(hash)) return
        }
        transcodeScope.launch {
            try {
                transcodeSemaphore.withPermit {
                    val persistDir = getPersistDir(appCtx)
                    val res = NativeJxlCodec.encodeFast(
                        sourceBytes = sourceBytes,
                        decodedBitmap = null,
                        preferJxl = cfg.preferJxl,
                        quality = cfg.quality,
                        effort = cfg.effort,
                        maxDimPx = cfg.maxDimPx,
                        keepSmallerOnly = cfg.keepSmallerOnly,
                    )
                    val ext = when (res.format) {
                        "jxl" -> ".jxl"
                        "webp" -> ".webp"
                        else -> ".img"
                    }
                    val targetFile = File(persistDir, "$hash$ext")
                    writeFileAtomic(targetFile, res.bytes)
                    // Clean up any other stale extension for the same hash
                    for (otherExt in PERSIST_EXTS) {
                        if (otherExt != ext) {
                            val stale = File(persistDir, "$hash$otherExt")
                            if (stale.exists()) stale.delete()
                        }
                    }
                    removeLegacyFile?.let { f ->
                        if (f.exists()) f.delete()
                    }
                    if (res.format == "jxl" || res.format == "webp") {
                        recordTranscodeStats(appCtx, sourceBytes.size, res.bytes.size, res.elapsedMs)
                    }
                }
            } catch (_: Throwable) {
                // Keep raw bytes safely if transcode encounters an unexpected error
                try {
                    val fallbackFile = File(getPersistDir(appCtx), "$hash.img")
                    if (!fallbackFile.exists()) writeFileAtomic(fallbackFile, sourceBytes)
                } catch (_: Throwable) {
                }
            } finally {
                synchronized(transcodeInFlight) {
                    transcodeInFlight.remove(hash)
                }
            }
        }
    }

    private fun writeFileAtomic(target: File, bytes: ByteArray) {
        try {
            val parent = target.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            val tmp = File(parent, "${target.name}.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
        } catch (_: Throwable) {
            persistDirReady = false
        }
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
                conn.setRequestProperty("Accept", "image/jxl,image/avif,image/webp,image/png,image/jpeg,image/*;q=0.8,*/*;q=0.5")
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
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
        return null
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
 * Returns any RAM-cached ImageBitmap (or instant cross-resolution preview) on frame 1.
 */
@Composable
fun rememberRemotePoster(
    url: String,
    referer: String = "",
    useProxy: Boolean = false,
    maxDimPx: Int = 540,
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
        } else {
            // Even if a lower-resolution preview was returned synchronously, fetch exact target dim if missing
            value = NativePosterLoader.load(
                context = context,
                rawUrl = cleanUrl,
                referer = referer,
                useProxy = useProxy,
                maxDimPx = maxDimPx,
                detailUrl = cleanDetail,
                onPosterRecovered = onPosterRecovered,
            ) ?: cached
        }
    }
    return state
}
