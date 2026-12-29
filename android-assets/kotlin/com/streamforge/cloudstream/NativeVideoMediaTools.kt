package com.streamforge.cloudstream

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Full-parity native Kotlin implementation of Web's VideoSliceStrip + SliceLightboxModal + VideoPreviewReel
 * (src/lib/videoSlices.ts & src/lib/videoPreview.ts).
 *
 * Uses Android MediaMetadataRetriever (zero extra Gradle deps, API 24+ safe) routed through
 * LocalMediaProxy or direct HTTP headers to extract real original-resolution lossless PNG frames
 * and compute 96x54 RGBA visual highlight scores (luma/contrast/saturation/sharpness/motion).
 */
object NativeVideoMediaTools {

    const val SLICE_INITIAL_COUNT = 5
    const val SLICE_MIN_BATCH = 1
    const val SLICE_MAX_BATCH = 20

    enum class SlicePresetMode(val id: String, val label: String, val desc: String) {
        RANDOM_FULL("random_full", "全片随机", "全片均匀随机抽帧"),
        INTRO_HIGHLIGHT("intro_highlight", "片头精彩", "开场前 18% 区间抽帧"),
        CLIMAX_EVEN("climax_even", "核心段等距", "18%～92% 核心高潮等距抽样"),
        CUSTOM("custom", "自定义区间", "按起止时间精准抽帧"),
    }

    enum class PreviewMode(val id: String, val label: String) {
        SMART("smart", "智能高潮"),
        EVEN("even", "均匀精选"),
    }

    data class NativeVideoSliceItem(
        val id: String,
        val index: Int,
        val timeSeconds: Double,
        val timeLabel: String,
        val width: Int,
        val height: Int,
        val filePath: String,
        val byteSize: Long,
        val capturedAt: Long,
    )

    data class NativeSliceCaptureResult(
        val capturedCount: Int,
        val durationSeconds: Double,
        val aborted: Boolean,
        val error: String? = null,
    )

    data class NativePreviewFrameScore(
        val timeSeconds: Double,
        val lumaMean: Double,
        val contrast: Double,
        val saturation: Double,
        val sharpness: Double,
        val motionDelta: Double,
        val score: Double,
    )

    data class NativePreviewHighlightSegment(
        val index: Int,
        val startSeconds: Double,
        val endSeconds: Double,
        val durationSeconds: Double,
        val startLabel: String,
        val tag: String,
        val score: Double,
        val thumbPath: String = "",
    )

    data class NativePreviewProgress(
        val stage: String,
        val percent: Int,
        val currentSegment: Int = 0,
        val totalSegments: Int = 0,
        val text: String,
    )

    data class NativeGeneratedPreviewReel(
        val mode: PreviewMode,
        val totalDurationSeconds: Double,
        val segments: List<NativePreviewHighlightSegment>,
        val notice: String = "",
        val createdAt: Long = System.currentTimeMillis(),
    )

    fun clampSliceBatchCount(raw: Int): Int {
        return raw.coerceIn(SLICE_MIN_BATCH, SLICE_MAX_BATCH)
    }

    fun formatSliceTime(rawSeconds: Double): String {
        if (!rawSeconds.isFinite() || rawSeconds < 0.0) return "00:00"
        val total = floor(rawSeconds).toLong()
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    fun formatBlobSize(bytes: Long): String {
        if (bytes <= 0L) return "—"
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes.toDouble() / (1024.0 * 1024.0))
        }
        if (bytes >= 1024L) {
            return "${(bytes.toDouble() / 1024.0).roundToInt()} KB"
        }
        return "$bytes B"
    }

    fun parseSliceTimeInput(raw: String): Double? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (Regex("^\\d+(?:\\.\\d+)?$").matches(trimmed)) {
            val v = trimmed.toDoubleOrNull() ?: return null
            return if (v.isFinite() && v >= 0.0) v else null
        }
        val parts = trimmed.split(':').map { it.trim() }
        if (parts.size !in 2..3) return null
        if (parts.any { !Regex("^\\d+(?:\\.\\d+)?$").matches(it) }) return null
        val nums = parts.map { it.toDoubleOrNull() ?: return null }
        if (nums.any { !it.isFinite() || it < 0.0 }) return null
        return if (nums.size == 2) {
            nums[0] * 60.0 + nums[1]
        } else {
            nums[0] * 3600.0 + nums[1] * 60.0 + nums[2]
        }
    }

    fun resolvePresetRange(durationSeconds: Double, presetMode: SlicePresetMode): Pair<Double, Double> {
        val safeDur = max(1.0, durationSeconds)
        val edgePad = if (safeDur > 40.0) min(8.0, safeDur * 0.02) else 0.5
        return when (presetMode) {
            SlicePresetMode.INTRO_HIGHLIGHT -> {
                val end = min(safeDur - 0.5, max(min(safeDur * 0.18, 420.0), min(safeDur * 0.25, 45.0)))
                Pair(min(edgePad, max(0.0, end - 1.0)), max(1.0, end))
            }
            SlicePresetMode.CLIMAX_EVEN -> {
                Pair(safeDur * 0.18, max(safeDur * 0.18 + 1.0, safeDur * 0.92))
            }
            SlicePresetMode.RANDOM_FULL, SlicePresetMode.CUSTOM -> {
                Pair(edgePad, max(edgePad + 0.5, safeDur - edgePad))
            }
        }
    }

    fun pickRandomSliceTimes(
        durationSeconds: Double,
        rawCount: Int,
        startSeconds: Double? = null,
        endSeconds: Double? = null,
        existingTimes: List<Double> = emptyList(),
    ): List<Double> {
        val count = clampSliceBatchCount(rawCount)
        if (!durationSeconds.isFinite() || durationSeconds <= 1.0) return emptyList()
        val defaultPad = if (durationSeconds > 40.0) min(8.0, durationSeconds * 0.02) else 0.5
        var start = if (startSeconds != null && startSeconds.isFinite()) {
            startSeconds.coerceIn(0.0, durationSeconds - 0.5)
        } else {
            defaultPad
        }
        var end = if (endSeconds != null && endSeconds.isFinite()) {
            endSeconds.coerceIn(start + 0.5, durationSeconds - 0.25)
        } else {
            max(start + 0.5, durationSeconds - defaultPad)
        }
        if (end <= start) {
            start = 0.0
            end = max(0.5, durationSeconds - 0.25)
        }
        val span = max(0.5, end - start)
        val existing = existingTimes.filter { it.isFinite() && it in 0.0..durationSeconds }
        val idealGap = max(1.0, span / max(count + existing.size + 2, 4).toDouble())
        val picked = ArrayList<Double>(count)
        for (i in 0 until count) {
            var chosen: Double? = null
            for (attempt in 0 until 28) {
                val gapScale = when {
                    attempt < 12 -> 0.65
                    attempt < 20 -> 0.30
                    else -> 0.08
                }
                val minGap = idealGap * gapScale
                val candidate = ((start + Random.nextDouble() * span) * 100.0).roundToInt() / 100.0
                val tooClose = picked.any { abs(it - candidate) < minGap } ||
                    existing.any { abs(it - candidate) < minGap }
                if (!tooClose) {
                    chosen = candidate
                    break
                }
            }
            val finalTs = (chosen ?: (((start + Random.nextDouble() * span) * 100.0).roundToInt() / 100.0))
                .coerceIn(start, end)
            picked.add(finalTs)
        }
        return picked
    }

    fun pickSliceTimes(
        durationSeconds: Double,
        rawCount: Int,
        presetMode: SlicePresetMode = SlicePresetMode.RANDOM_FULL,
        startSeconds: Double? = null,
        endSeconds: Double? = null,
        existingTimes: List<Double> = emptyList(),
    ): List<Double> {
        val count = clampSliceBatchCount(rawCount)
        if (!durationSeconds.isFinite() || durationSeconds <= 1.0) return emptyList()
        val hasExplicit = startSeconds != null || endSeconds != null
        val (presetStart, presetEnd) = resolvePresetRange(durationSeconds, presetMode)
        val start = if (hasExplicit && startSeconds != null) {
            startSeconds.coerceIn(0.0, durationSeconds - 0.5)
        } else {
            presetStart
        }
        val end = if (hasExplicit && endSeconds != null) {
            endSeconds.coerceIn(start + 0.5, durationSeconds - 0.25)
        } else {
            max(start + 0.5, presetEnd)
        }
        if (presetMode == SlicePresetMode.CLIMAX_EVEN) {
            val span = max(0.5, end - start)
            val step = span / count.toDouble()
            val out = ArrayList<Double>(count)
            for (i in 0 until count) {
                val slotStart = start + i * step
                var candidate = slotStart + step * (0.2 + Random.nextDouble() * 0.6)
                if (existingTimes.any { abs(it - candidate) < min(3.0, step * 0.2) }) {
                    candidate = slotStart + step * (0.1 + Random.nextDouble() * 0.8)
                }
                val rounded = (candidate.coerceIn(start, end) * 100.0).roundToInt() / 100.0
                out.add(rounded)
            }
            return out
        }
        return pickRandomSliceTimes(durationSeconds, count, start, end, existingTimes)
    }

    fun getSlicesDir(context: Context): File {
        val dir = File(context.applicationContext.cacheDir, "video_slices")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun clearVideoSliceCache(context: Context) {
        try {
            val dir = getSlicesDir(context)
            dir.listFiles()?.forEach { runCatching { it.delete() } }
        } catch (_: Throwable) {
        }
    }

    /**
     * Configures MediaMetadataRetriever against the stream URL (passing Referer/UA/Cookie headers,
     * or directly against the LocalMediaProxy loopback URL which handles SOCKS5/auth transparently).
     */
    private fun openRetriever(
        streamUrl: String,
        headers: Map<String, String>,
    ): MediaMetadataRetriever {
        val retriever = MediaMetadataRetriever()
        if (streamUrl.startsWith("http://", ignoreCase = true) || streamUrl.startsWith("https://", ignoreCase = true)) {
            val cleanHeaders = LinkedHashMap<String, String>()
            headers.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) cleanHeaders[k] = v
            }
            if (!cleanHeaders.containsKey("User-Agent")) {
                cleanHeaders["User-Agent"] = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"
            }
            retriever.setDataSource(streamUrl, cleanHeaders)
        } else {
            retriever.setDataSource(streamUrl)
        }
        return retriever
    }

    private fun extractFrameBitmap(retriever: MediaMetadataRetriever, timeSec: Double): Bitmap? {
        val timeUs = (timeSec * 1_000_000.0).toLong().coerceAtLeast(0L)
        return try {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
        } catch (_: Throwable) {
            try {
                retriever.getFrameAtTime(timeUs)
            } catch (_: Throwable) {
                null
            }
        }
    }

    /**
     * Extracts real original-resolution lossless PNG frame slices using chronological seek order
     * to minimize network seeks and keep device temperature low.
     */
    suspend fun captureVideoFrameSlicesNative(
        context: Context,
        streamUrl: String,
        headers: Map<String, String>,
        count: Int,
        durationHintSeconds: Double,
        startIndex: Int,
        presetMode: SlicePresetMode,
        rangeStartSeconds: Double? = null,
        rangeEndSeconds: Double? = null,
        existingTimes: List<Double> = emptyList(),
        onProgress: (done: Int, total: Int, timeLabel: String) -> Unit,
        onSlice: (slice: NativeVideoSliceItem, done: Int, total: Int) -> Unit,
    ): NativeSliceCaptureResult {
        val safeCount = clampSliceBatchCount(count)
        if (streamUrl.isBlank()) {
            return NativeSliceCaptureResult(0, durationHintSeconds, false, "无效的视频流地址")
        }
        var retriever: MediaMetadataRetriever? = null
        var captured = 0
        var resolvedDuration = durationHintSeconds
        return try {
            retriever = openRetriever(streamUrl, headers)
            val metaDurMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (metaDurMs > 1000L) {
                resolvedDuration = metaDurMs / 1000.0
            }
            if (!resolvedDuration.isFinite() || resolvedDuration <= 1.0) {
                return NativeSliceCaptureResult(0, 0.0, false, "无法读取视频总时长，暂不支持跳帧切片")
            }

            val targets = pickSliceTimes(
                durationSeconds = resolvedDuration,
                rawCount = safeCount,
                presetMode = presetMode,
                startSeconds = rangeStartSeconds,
                endSeconds = rangeEndSeconds,
                existingTimes = existingTimes,
            )
            if (targets.isEmpty()) {
                return NativeSliceCaptureResult(0, resolvedDuration, false, "选定时间区间过短，无法生成切片")
            }

            val decodeQueue = targets.sorted()
            val outDir = getSlicesDir(context)
            var consecutiveMisses = 0

            for (i in decodeQueue.indices) {
                if (!coroutineContext.isActive) {
                    return NativeSliceCaptureResult(captured, resolvedDuration, true)
                }
                val ts = decodeQueue[i]
                val label = formatSliceTime(ts)
                onProgress(i, decodeQueue.size, label)

                val bmp = extractFrameBitmap(retriever, ts)
                if (bmp == null || bmp.width <= 0 || bmp.height <= 0) {
                    consecutiveMisses++
                    if (consecutiveMisses >= 4) break
                    continue
                }
                consecutiveMisses = 0
                val w = bmp.width
                val h = bmp.height
                val outFile = File(outDir, "slice_${System.currentTimeMillis()}_${startIndex + captured + 1}.png")
                FileOutputStream(outFile).use { fos ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    fos.flush()
                }
                bmp.recycle()

                captured++
                val item = NativeVideoSliceItem(
                    id = "slice_${System.currentTimeMillis()}_${startIndex + captured}",
                    index = startIndex + captured,
                    timeSeconds = ts,
                    timeLabel = label,
                    width = w,
                    height = h,
                    filePath = outFile.absolutePath,
                    byteSize = outFile.length(),
                    capturedAt = System.currentTimeMillis(),
                )
                onSlice(item, i + 1, decodeQueue.size)
                if (i < decodeQueue.size - 1) {
                    delay(45L)
                }
            }

            NativeSliceCaptureResult(
                capturedCount = captured,
                durationSeconds = resolvedDuration,
                aborted = !coroutineContext.isActive,
                error = if (captured == 0) "该流媒体格式不支持后台直接解码单帧（常见于加密分片 HLS），可改用分片时间快览" else null,
            )
        } catch (t: Throwable) {
            NativeSliceCaptureResult(
                capturedCount = captured,
                durationSeconds = resolvedDuration,
                aborted = !coroutineContext.isActive,
                error = if (captured == 0) "抽帧失败：${t.message ?: "流不支持直接取帧"}" else null,
            )
        } finally {
            try {
                retriever?.release()
            } catch (_: Throwable) {
            }
        }
    }

    /** Saves a lossless PNG slice into device Pictures/StreamForgeSlices via MediaStore (API 29+) or shares via FileProvider. */
    fun saveSlicePngToGallery(context: Context, slice: NativeVideoSliceItem, videoTitle: String): Result<String> {
        return try {
            val srcFile = File(slice.filePath)
            if (!srcFile.exists()) return Result.failure(IllegalStateException("切片缓存文件已失效"))
            val safeTitle = videoTitle.replace(Regex("[^A-Za-z0-9\\u4e00-\\u9fa5_-]+"), "_").take(28).ifBlank { "video" }
            val displayName = "${safeTitle}_${slice.timeLabel.replace(':', '-')}_lossless.png"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/StreamForgeSlices")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return Result.failure(IllegalStateException("无法创建相册图片条目"))
                resolver.openOutputStream(uri)?.use { os ->
                    srcFile.inputStream().use { ins -> ins.copyTo(os) }
                    os.flush()
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Result.success("已保存无损原图到相册：$displayName")
            } else {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", srcFile)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, displayName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(share, "保存或分享无损切片原图"))
                Result.success("已打开系统保存/分享面板")
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Exact port of Web's `scoreImageRgba` visual quality & dynamism scorer over a 96x54 downscaled bitmap.
     * Weights: contrast 30% + saturation 28% + sharpness 24% + motionDelta 18%, multiplied by exposure curve.
     */
    fun scoreBitmapRgb(bitmap: Bitmap, prevPixels: IntArray?): Pair<NativePreviewFrameScore, IntArray> {
        val w = 96
        val h = 54
        val scaled = if (bitmap.width == w && bitmap.height == h) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, true)
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== bitmap) scaled.recycle()

        val pixelCount = max(1, w * h)
        val lumas = FloatArray(pixelCount)
        var lumaSum = 0.0
        var lumaSqSum = 0.0
        var satSum = 0.0
        var motionSum = 0.0

        for (i in 0 until pixelCount) {
            val px = pixels[i]
            val r = Color.red(px)
            val g = Color.green(px)
            val b = Color.blue(px)
            val luma = 0.299 * r + 0.587 * g + 0.114 * b
            lumas[i] = luma.toFloat()
            lumaSum += luma
            lumaSqSum += luma * luma

            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val sat = if (maxC > 8) (maxC - minC).toDouble() / maxC.toDouble() else 0.0
            satSum += sat

            if (prevPixels != null && prevPixels.size == pixels.size) {
                val ppx = prevPixels[i]
                val dr = abs(r - Color.red(ppx))
                val dg = abs(g - Color.green(ppx))
                val db = abs(b - Color.blue(ppx))
                motionSum += (dr + dg + db) / 3.0
            }
        }

        var edgeSum = 0.0
        var edgeCount = 0
        var y = 0
        while (y < h - 1) {
            val row = y * w
            var x = 0
            while (x < w - 1) {
                val idx = row + x
                val gx = abs(lumas[idx] - lumas[idx + 1]).toDouble()
                val gy = abs(lumas[idx] - lumas[idx + w]).toDouble()
                edgeSum += gx + gy
                edgeCount++
                x += 2
            }
            y += 2
        }

        val lumaMean = lumaSum / pixelCount
        val variance = max(0.0, lumaSqSum / pixelCount - lumaMean * lumaMean)
        val contrast = sqrt(variance)
        val saturation = satSum / pixelCount
        val sharpness = if (edgeCount > 0) edgeSum / edgeCount else 0.0
        val motionDelta = if (prevPixels != null) motionSum / pixelCount else 0.0

        val exposureFactor = when {
            lumaMean < 22.0 -> max(0.08, lumaMean / 22.0)
            lumaMean < 42.0 -> 0.55 + ((lumaMean - 22.0) / 20.0) * 0.45
            lumaMean > 235.0 -> max(0.15, (255.0 - lumaMean) / 20.0)
            lumaMean > 210.0 -> 0.65 + ((210.0 - lumaMean) / 25.0) * 0.35
            else -> 1.0
        }

        val normContrast = min(1.0, contrast / 62.0)
        val normSat = min(1.0, saturation / 0.55)
        val normSharp = min(1.0, sharpness / 28.0)
        val normMotion = min(1.0, motionDelta / 22.0)
        val rawScore = normContrast * 0.30 + normSat * 0.28 + normSharp * 0.24 + normMotion * 0.18
        val score = ((rawScore * exposureFactor * 100.0) * 100.0).roundToInt() / 100.0

        return Pair(
            NativePreviewFrameScore(
                timeSeconds = 0.0,
                lumaMean = (lumaMean * 10.0).roundToInt() / 10.0,
                contrast = (contrast * 10.0).roundToInt() / 10.0,
                saturation = (saturation * 1000.0).roundToInt() / 1000.0,
                sharpness = (sharpness * 10.0).roundToInt() / 10.0,
                motionDelta = (motionDelta * 10.0).roundToInt() / 10.0,
                score = score,
            ),
            pixels,
        )
    }

    private fun resolveSegmentTag(index: Int, total: Int, score: Double, maxScore: Double, mode: PreviewMode): String {
        if (mode == PreviewMode.EVEN) return "精选"
        if (index == 0) return "开场"
        if (index == total - 1 && total >= 4) return "尾声"
        if (score >= maxScore * 0.88) return "高潮"
        if (index <= floor(total * 0.35).toInt()) return "铺垫"
        return "精彩"
    }

    fun buildEvenSegments(
        durationSeconds: Double,
        targetTotalSeconds: Int,
        clipDurationSeconds: Double = 3.5,
    ): List<NativePreviewHighlightSegment> {
        if (!durationSeconds.isFinite() || durationSeconds <= 4.0) return emptyList()
        val safeClip = clipDurationSeconds.coerceIn(2.0, 6.0)
        val desiredCount = (targetTotalSeconds.toDouble() / safeClip).roundToInt().coerceIn(2, 12)
        val padStart = if (durationSeconds > 60.0) min(12.0, durationSeconds * 0.04) else 1.0
        val padEnd = if (durationSeconds > 60.0) min(15.0, durationSeconds * 0.05) else 1.0
        val usable = max(safeClip, durationSeconds - padStart - padEnd - safeClip)
        val count = min(desiredCount, max(2, floor(durationSeconds / safeClip).toInt()))
        val step = if (count > 1) usable / (count - 1).toDouble() else 0.0

        return (0 until count).map { idx ->
            val start = ((padStart + idx * step).coerceIn(0.0, durationSeconds - safeClip) * 100.0).roundToInt() / 100.0
            val end = (min(durationSeconds, start + safeClip) * 100.0).roundToInt() / 100.0
            NativePreviewHighlightSegment(
                index = idx + 1,
                startSeconds = start,
                endSeconds = end,
                durationSeconds = safeClip,
                startLabel = formatSliceTime(start),
                tag = "精选",
                score = 50.0,
            )
        }
    }

    fun selectHighlightSegments(
        scores: List<NativePreviewFrameScore>,
        durationSeconds: Double,
        targetTotalSeconds: Int,
        clipDurationSeconds: Double = 3.5,
    ): List<NativePreviewHighlightSegment> {
        if (!durationSeconds.isFinite() || durationSeconds <= 4.0) return emptyList()
        val safeClip = clipDurationSeconds.coerceIn(2.0, 6.0)
        val desiredCount = (targetTotalSeconds.toDouble() / safeClip).roundToInt().coerceIn(2, 12)
        if (scores.isEmpty()) return buildEvenSegments(durationSeconds, targetTotalSeconds, safeClip)

        val minGap = max(safeClip * 1.6, durationSeconds / max(desiredCount * 2.2, 4.0))
        val bucketCount = min(desiredCount, max(2, scores.size))
        val bucketSize = durationSeconds / bucketCount.toDouble()
        val chosen = ArrayList<NativePreviewFrameScore>(desiredCount)

        for (b in 0 until bucketCount) {
            val lo = b * bucketSize
            val hi = (b + 1) * bucketSize
            val pick = scores
                .filter { it.timeSeconds >= lo && it.timeSeconds < hi }
                .sortedByDescending { it.score }
                .firstOrNull { cand -> chosen.none { ex -> abs(ex.timeSeconds - cand.timeSeconds) < minGap } }
            if (pick != null) chosen.add(pick)
        }
        if (chosen.size < desiredCount) {
            for (cand in scores.sortedByDescending { it.score }) {
                if (chosen.size >= desiredCount) break
                if (chosen.any { ex -> abs(ex.timeSeconds - cand.timeSeconds) < minGap }) continue
                chosen.add(cand)
            }
        }
        chosen.sortBy { it.timeSeconds }
        val maxScore = max(1.0, chosen.maxOfOrNull { it.score } ?: 1.0)
        return chosen.mapIndexed { idx, c ->
            val start = (c.timeSeconds.coerceIn(0.0, max(0.0, durationSeconds - safeClip)) * 100.0).roundToInt() / 100.0
            val end = (min(durationSeconds, start + safeClip) * 100.0).roundToInt() / 100.0
            NativePreviewHighlightSegment(
                index = idx + 1,
                startSeconds = start,
                endSeconds = end,
                durationSeconds = ((end - start) * 100.0).roundToInt() / 100.0,
                startLabel = formatSliceTime(start),
                tag = resolveSegmentTag(idx, chosen.size, c.score, maxScore, PreviewMode.SMART),
                score = c.score,
            )
        }
    }

    /**
     * Generates a full smart-highlight or uniform preview reel with real frame visual scoring
     * and thumbnail capture for every selected segment, ready for audio-enabled native reel playback.
     */
    suspend fun generateVideoPreviewReelNative(
        context: Context,
        streamUrl: String,
        headers: Map<String, String>,
        mode: PreviewMode,
        targetTotalSeconds: Int,
        durationHintSeconds: Double,
        clipDurationSeconds: Double = 3.5,
        onProgress: (NativePreviewProgress) -> Unit,
    ): Result<NativeGeneratedPreviewReel> {
        val safeTarget = targetTotalSeconds.coerceIn(12, 60)
        val safeClip = clipDurationSeconds.coerceIn(2.5, 5.0)
        var retriever: MediaMetadataRetriever? = null
        return try {
            onProgress(NativePreviewProgress("analyzing", 5, 0, 0, "正在连接视频流并读取时长..."))
            var duration = durationHintSeconds
            var retrieverReady = false
            try {
                retriever = openRetriever(streamUrl, headers)
                val metaDurMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                if (metaDurMs > 2000L) duration = metaDurMs / 1000.0
                retrieverReady = true
            } catch (_: Throwable) {
                retrieverReady = false
            }

            if (!duration.isFinite() || duration <= 4.0) {
                return Result.failure(IllegalStateException("无法读取视频时长，暂不支持生成精华预览"))
            }

            val thumbDir = getSlicesDir(context)
            val thumbByTs = HashMap<Double, String>()
            val segments: List<NativePreviewHighlightSegment>
            var notice = ""

            if (mode == PreviewMode.SMART && retrieverReady && retriever != null) {
                val sampleCount = (safeTarget / 3).coerceIn(8, 12)
                val padStart = if (duration > 60.0) min(10.0, duration * 0.03) else 1.0
                val padEnd = if (duration > 60.0) min(12.0, duration * 0.04) else 1.0
                val usable = max(safeClip, duration - padStart - padEnd - safeClip)
                val step = usable / max(1, sampleCount - 1).toDouble()
                val scores = ArrayList<NativePreviewFrameScore>(sampleCount)
                var prevPixels: IntArray? = null

                for (i in 0 until sampleCount) {
                    if (!coroutineContext.isActive) {
                        return Result.failure(IllegalStateException("已取消生成"))
                    }
                    val ts = ((padStart + i * step).coerceIn(0.0, max(0.0, duration - safeClip)) * 100.0).roundToInt() / 100.0
                    onProgress(
                        NativePreviewProgress(
                            stage = "analyzing",
                            percent = (10 + (i * 78) / sampleCount).coerceIn(10, 88),
                            currentSegment = i + 1,
                            totalSegments = sampleCount,
                            text = "正在智能识别清晰高潮画面 (${i + 1}/$sampleCount) · ${formatSliceTime(ts)}",
                        )
                    )
                    val bmp = extractFrameBitmap(retriever, ts)
                    if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                        val (sc, pix) = scoreBitmapRgb(bmp, prevPixels)
                        prevPixels = pix
                        scores.add(sc.copy(timeSeconds = ts))
                        val thumbFile = File(thumbDir, "reel_thumb_${System.currentTimeMillis()}_$i.jpg")
                        val scaled = Bitmap.createScaledBitmap(bmp, min(320, bmp.width), max(1, (min(320, bmp.width) * bmp.height) / bmp.width), true)
                        FileOutputStream(thumbFile).use { fos ->
                            scaled.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                        }
                        if (scaled !== bmp) scaled.recycle()
                        bmp.recycle()
                        thumbByTs[ts] = thumbFile.absolutePath
                    }
                    delay(25L)
                }

                val picked = selectHighlightSegments(scores, duration, safeTarget, safeClip)
                segments = picked.map { seg ->
                    val bestThumb = thumbByTs.entries.minByOrNull { abs(it.key - seg.startSeconds) }?.value ?: ""
                    seg.copy(thumbPath = bestThumb)
                }
                if (scores.isEmpty()) {
                    notice = "当前加密流无法后台抽帧评分，已自动切换为全片结构化分段连播预览（支持带音频播放）"
                }
            } else {
                val baseSegs = buildEvenSegments(duration, safeTarget, safeClip)
                segments = baseSegs.mapIndexed { idx, seg ->
                    var thumbPath = ""
                    if (retrieverReady && retriever != null && coroutineContext.isActive) {
                        onProgress(
                            NativePreviewProgress(
                                stage = "analyzing",
                                percent = (15 + (idx * 75) / max(1, baseSegs.size)).coerceIn(15, 90),
                                currentSegment = idx + 1,
                                totalSegments = baseSegs.size,
                                text = "正在生成第 ${idx + 1}/${baseSegs.size} 段预览封面 · ${seg.startLabel}",
                            )
                        )
                        val bmp = extractFrameBitmap(retriever, seg.startSeconds)
                        if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                            val thumbFile = File(thumbDir, "reel_even_${System.currentTimeMillis()}_$idx.jpg")
                            val tw = min(320, bmp.width)
                            val th = max(1, (tw * bmp.height) / bmp.width)
                            val scaled = Bitmap.createScaledBitmap(bmp, tw, th, true)
                            FileOutputStream(thumbFile).use { fos ->
                                scaled.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                            }
                            if (scaled !== bmp) scaled.recycle()
                            bmp.recycle()
                            thumbPath = thumbFile.absolutePath
                        }
                    }
                    seg.copy(thumbPath = thumbPath)
                }
            }

            if (segments.isEmpty()) {
                return Result.failure(IllegalStateException("未能选出有效的预览片段"))
            }
            val totalDur = (segments.sumOf { it.durationSeconds } * 10.0).roundToInt() / 10.0
            onProgress(NativePreviewProgress("ready", 100, segments.size, segments.size, "精华预览已就绪（共 ${segments.size} 段 · ${totalDur}s）"))
            Result.success(
                NativeGeneratedPreviewReel(
                    mode = mode,
                    totalDurationSeconds = totalDur,
                    segments = segments,
                    notice = notice,
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            try {
                retriever?.release()
            } catch (_: Throwable) {
            }
        }
    }
}
