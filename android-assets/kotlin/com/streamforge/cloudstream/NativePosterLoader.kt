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
    private val failedCache = LruCache<String, Long>(240)
    private val hashCache = LruCache<String, String>(512)
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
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

    /** Decodes a data:image/* or octet-stream Base64 data URL into a downsampled ImageBitmap using magic-byte sniffing. */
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
            if (bytes.size < 32 || bytes.size > MAX_DOWNLOAD_BYTES) null else decodeDownsampled(bytes, maxDimPx)
        } catch (_: Throwable) {
            null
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
                if (!isAllowedHttpUrl(url)) continue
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
    ): ImageBitmap? {
        val url = rawUrl.trim()
        if (url.startsWith("data:", ignoreCase = true)) {
            val targetDim = maxDimPx.coerceIn(64, 640)
            val cacheKey = buildCacheKey(url.take(128) + ":" + url.length, targetDim)
            memoryCache.get(cacheKey)?.let { return it }
            val decoded = decodeDataImageUrl(url, targetDim)
            if (decoded != null) memoryCache.put(cacheKey, decoded)
            return decoded
        }
        if (!isAllowedHttpUrl(url)) return null
        val targetDim = maxDimPx.coerceIn(64, 640)
        val cacheKey = buildCacheKey(url, targetDim)

        memoryCache.get(cacheKey)?.let { return it }
        if (isRecentlyFailed(url)) return null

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
            }
            return result
        } finally {
            synchronized(inFlightLock) {
                inFlight.remove(cacheKey)
            }
            deferred.complete(result)
        }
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
                conn.setRequestProperty("User-Agent", DEFAULT_USER_AGENT)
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
): ImageBitmap? {
    val context = LocalContext.current
    val cleanUrl = remember(url) { url.trim() }
    val cached = remember(cleanUrl, maxDimPx) { NativePosterLoader.getMemoryCached(cleanUrl, maxDimPx) }
    val state by produceState<ImageBitmap?>(
        initialValue = cached,
        key1 = cleanUrl,
        key2 = useProxy,
        key3 = maxDimPx,
    ) {
        if (cleanUrl.isEmpty()) {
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
            )
        }
    }
    return state
}
