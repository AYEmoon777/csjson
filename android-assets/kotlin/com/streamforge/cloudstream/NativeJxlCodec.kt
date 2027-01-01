package com.streamforge.cloudstream

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import java.io.ByteArrayOutputStream
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * High-speed JPEG XL (JXL) codec bridge with reflection-safe binding to
 * `com.awxkee.jxlcoder.JxlCoder` (backed by native libjxl on arm64-v8a / armeabi-v7a)
 * and automatic graceful fallback to native WebP lossy compression when JXL is unavailable.
 */
object NativeJxlCodec {

    data class EncodeResult(
        val bytes: ByteArray,
        val format: String, // "jxl" | "webp" | "orig"
        val elapsedMs: Long,
    )

    private data class JxlBinding(
        val coderInstance: Any?,
        val encodeMethod: Method?,
        val encodeParamMode: String, // "full" | "quality_effort" | "quality" | "bitmap"
        val decodeMethod: Method?,
        val decodeSampledMethod: Method?,
        val channelsDefault: Any?,
        val compressionLossy: Any?,
        val effortByLevel: Map<Int, Any>,
        val decodingSpeedFast: Any?,
    )

    @Volatile
    private var bindingInitialized = false
    @Volatile
    private var binding: JxlBinding? = null
    @Volatile
    var lastError: String = ""
        private set

    /** True when native libjxl JxlCoder class & encoder/decoder are usable at runtime. */
    fun isJxlAvailable(): Boolean {
        val b = ensureBinding()
        return b != null && (b.encodeMethod != null || b.decodeMethod != null || b.decodeSampledMethod != null)
    }

    fun isJxlEncoderAvailable(): Boolean {
        return ensureBinding()?.encodeMethod != null
    }

    /** Fast magic-byte check for both raw JXL codestream (FF 0A) and ISOBMFF JXL container. */
    fun isJxlBytes(bytes: ByteArray): Boolean {
        if (bytes.size >= 2 &&
            (bytes[0].toInt() and 0xFF) == 0xFF &&
            (bytes[1].toInt() and 0xFF) == 0x0A
        ) {
            return true
        }
        return bytes.size >= 12 &&
            bytes[0] == 0x00.toByte() &&
            bytes[1] == 0x00.toByte() &&
            bytes[2] == 0x00.toByte() &&
            bytes[3] == 0x0C.toByte() &&
            bytes[4] == 0x4A.toByte() && // 'J'
            bytes[5] == 0x58.toByte() && // 'X'
            bytes[6] == 0x4C.toByte() && // 'L'
            bytes[7] == 0x20.toByte() && // ' '
            bytes[8] == 0x0D.toByte() &&
            bytes[9] == 0x0A.toByte() &&
            bytes[10] == 0x87.toByte() &&
            bytes[11] == 0x0A.toByte()
    }

    fun isWebpBytes(bytes: ByteArray): Boolean {
        return bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
    }

    /**
     * Decodes JXL / WebP / JPEG / PNG bytes into a downsampled Bitmap.
     * Uses `JxlCoder.decodeSampled` when available for minimal RAM & peak speed.
     */
    fun decodeBytes(bytes: ByteArray, maxDimPx: Int, preferRgb565: Boolean = true): Bitmap? {
        if (bytes.size < 16) return null
        val target = maxDimPx.coerceIn(64, 1280)
        if (isJxlBytes(bytes)) {
            val b = ensureBinding()
            if (b != null) {
                try {
                    val bmp = invokeJxlDecode(b, bytes, target)
                    if (bmp != null) return bmp
                } catch (t: Throwable) {
                    lastError = "JXL 解码失败: ${t.message ?: t.javaClass.simpleName}"
                }
            }
            // Android 14+/15+ OEM builds may expose BitmapFactory JXL decoding as a fallback
            return decodeWithBitmapFactory(bytes, target, preferRgb565)
        }
        return decodeWithBitmapFactory(bytes, target, preferRgb565)
    }

    /**
     * Ultra-fast cover encoder:
     * 1. Pre-downscales to `maxDimPx` (often 12x fewer pixels than raw web covers)
     * 2. Encodes via `libjxl` at chosen `quality` (default 50%) & `effort` (default 1 = Lightning)
     * 3. Falls back seamlessly to native C++ WebP lossy if JXL is unavailable
     * 4. Optionally keeps original bytes when `keepSmallerOnly` is true
     */
    fun encodeFast(
        sourceBytes: ByteArray,
        decodedBitmap: Bitmap?,
        preferJxl: Boolean,
        quality: Int,
        effort: Int,
        maxDimPx: Int,
        keepSmallerOnly: Boolean,
    ): EncodeResult {
        val startNs = System.nanoTime()
        val safeQuality = quality.coerceIn(15, 95)
        val safeEffort = effort.coerceIn(1, 9)
        val safeMaxDim = maxDimPx.coerceIn(240, 1280)

        // Already JPEG XL and reasonably small: skip re-encode to save CPU
        if (isJxlBytes(sourceBytes) && sourceBytes.size <= 160 * 1024) {
            return EncodeResult(sourceBytes, "jxl", 0L)
        }

        // Decode at target encoding resolution (never encode full 2K/4K hero covers!)
        val workBmp = try {
            val base = decodedBitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
                ?: decodeBytes(sourceBytes, safeMaxDim, preferRgb565 = false)
            base?.let { downscaleIfNeeded(it, safeMaxDim) }
        } catch (_: Throwable) {
            null
        } ?: return EncodeResult(sourceBytes, "orig", elapsedMs(startNs))

        val ownsWorkBmp = workBmp !== decodedBitmap
        try {
            // Prepare ARGB_8888 copy only if encoder requires it
            var encoded: ByteArray? = null
            var fmt = "orig"

            if (preferJxl) {
                val b = ensureBinding()
                if (b?.encodeMethod != null) {
                    val jxlInput = if (workBmp.config == Bitmap.Config.ARGB_8888) {
                        workBmp
                    } else {
                        try {
                            workBmp.copy(Bitmap.Config.ARGB_8888, false)
                        } catch (_: Throwable) {
                            workBmp
                        }
                    }
                    try {
                        val jxlOut = invokeJxlEncode(b, jxlInput, safeQuality, safeEffort)
                        if (jxlOut != null && jxlOut.size >= 32) {
                            encoded = jxlOut
                            fmt = "jxl"
                        }
                    } catch (t: Throwable) {
                        lastError = "JXL 编码回退: ${t.message ?: t.javaClass.simpleName}"
                    } finally {
                        if (jxlInput !== workBmp) {
                            try { jxlInput.recycle() } catch (_: Throwable) {}
                        }
                    }
                }
            }

            // Native WebP lossy fallback (or explicit WebP mode)
            if (encoded == null) {
                val webpOut = encodeWebpLossy(workBmp, safeQuality)
                if (webpOut != null && webpOut.size >= 32) {
                    encoded = webpOut
                    fmt = "webp"
                }
            }

            val finalMs = elapsedMs(startNs)
            if (encoded == null) {
                return EncodeResult(sourceBytes, "orig", finalMs)
            }
            if (keepSmallerOnly && sourceBytes.size in 64..encoded.size && !isJxlBytes(sourceBytes)) {
                return EncodeResult(sourceBytes, "orig", finalMs)
            }
            return EncodeResult(encoded, fmt, finalMs)
        } finally {
            if (ownsWorkBmp) {
                try { workBmp.recycle() } catch (_: Throwable) {}
            }
        }
    }

    private fun elapsedMs(startNs: Long): Long {
        return ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
    }

    private fun downscaleIfNeeded(src: Bitmap, maxDimPx: Int): Bitmap {
        val w = src.width
        val h = src.height
        val longest = maxOf(w, h)
        if (longest <= maxDimPx) return src
        val ratio = maxDimPx.toFloat() / longest.toFloat()
        val dstW = (w * ratio).toInt().coerceAtLeast(1)
        val dstH = (h * ratio).toInt().coerceAtLeast(1)
        return try {
            Bitmap.createScaledBitmap(src, dstW, dstH, true)
        } catch (_: Throwable) {
            src
        }
    }

    private fun encodeWebpLossy(bitmap: Bitmap, quality: Int): ByteArray? {
        return try {
            val bos = ByteArrayOutputStream(12 * 1024)
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            val ok = bitmap.compress(format, quality.coerceIn(15, 95), bos)
            if (ok) bos.toByteArray() else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeWithBitmapFactory(bytes: ByteArray, maxDimPx: Int, preferRgb565: Boolean): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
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
                inPreferredConfig = if (preferRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun invokeJxlDecode(b: JxlBinding, bytes: ByteArray, targetDim: Int): Bitmap? {
        b.decodeSampledMethod?.let { m ->
            val target = if (Modifier.isStatic(m.modifiers)) null else b.coderInstance
            val args = arrayOfNulls<Any?>(m.parameterTypes.size)
            val types = m.parameterTypes
            for (i in types.indices) {
                val t = types[i]
                args[i] = when {
                    t == ByteArray::class.java -> bytes
                    t == Int::class.javaPrimitiveType || t == Int::class.javaObjectType -> targetDim
                    t.name.endsWith("JxlDecodingSpeed") -> b.decodingSpeedFast ?: firstEnumValue(t)
                    t.name.endsWith("PreferredColorConfig") -> findEnumByName(t, "RGB_565")
                        ?: findEnumByName(t, "RGBA_8888")
                        ?: firstEnumValue(t)
                    t.isEnum -> firstEnumValue(t)
                    t == Boolean::class.javaPrimitiveType -> false
                    else -> null
                }
            }
            val res = m.invoke(target, *args)
            if (res is Bitmap) return res
        }
        b.decodeMethod?.let { m ->
            val target = if (Modifier.isStatic(m.modifiers)) null else b.coderInstance
            val types = m.parameterTypes
            val args = arrayOfNulls<Any?>(types.size)
            for (i in types.indices) {
                val t = types[i]
                args[i] = when {
                    t == ByteArray::class.java -> bytes
                    t.name.endsWith("PreferredColorConfig") -> findEnumByName(t, "RGB_565")
                        ?: findEnumByName(t, "RGBA_8888")
                        ?: firstEnumValue(t)
                    t.name.endsWith("JxlDecodingSpeed") -> b.decodingSpeedFast ?: firstEnumValue(t)
                    t.isEnum -> firstEnumValue(t)
                    t == Boolean::class.javaPrimitiveType -> false
                    else -> null
                }
            }
            val res = m.invoke(target, *args)
            if (res is Bitmap) return res
        }
        return null
    }

    private fun invokeJxlEncode(b: JxlBinding, bitmap: Bitmap, quality: Int, effort: Int): ByteArray? {
        val m = b.encodeMethod ?: return null
        val target = if (Modifier.isStatic(m.modifiers)) null else b.coderInstance
        val types = m.parameterTypes
        val effortEnum = pickEffortEnum(b.effortByLevel, effort)
        val args = when (b.encodeParamMode) {
            "full" -> arrayOfNulls<Any?>(types.size).also { arr ->
                var intSeen = 0
                for (i in types.indices) {
                    val t = types[i]
                    arr[i] = when {
                        t == Bitmap::class.java -> bitmap
                        t.name.endsWith("JxlChannelsConfiguration") -> b.channelsDefault ?: firstEnumValue(t)
                        t.name.endsWith("JxlCompressionOption") -> b.compressionLossy ?: firstEnumValue(t)
                        t.name.endsWith("JxlEffort") -> effortEnum ?: firstEnumValue(t)
                        t.name.endsWith("JxlDecodingSpeed") -> b.decodingSpeedFast ?: firstEnumValue(t)
                        t == Int::class.javaPrimitiveType || t == Int::class.javaObjectType -> {
                            intSeen++
                            if (intSeen == 1) quality else effort
                        }
                        t == Float::class.javaPrimitiveType || t == Float::class.javaObjectType -> quality.toFloat()
                        t == Boolean::class.javaPrimitiveType -> false
                        t.isEnum -> firstEnumValue(t)
                        else -> null
                    }
                }
            }
            "quality_effort" -> arrayOf(bitmap, quality, effort)
            "quality" -> arrayOf(bitmap, quality)
            else -> arrayOf(bitmap)
        }
        val res = m.invoke(target, *args)
        return res as? ByteArray
    }

    private fun pickEffortEnum(map: Map<Int, Any>, desired: Int): Any? {
        if (map.isEmpty()) return null
        map[desired]?.let { return it }
        return map.entries.minByOrNull { kotlin.math.abs(it.key - desired) }?.value
    }

    private fun firstEnumValue(cls: Class<*>): Any? {
        return try { cls.enumConstants?.firstOrNull() } catch (_: Throwable) { null }
    }

    private fun findEnumByName(cls: Class<*>, name: String): Any? {
        return try {
            cls.enumConstants?.firstOrNull { (it as? Enum<*>)?.name.equals(name, ignoreCase = true) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun ensureBinding(): JxlBinding? {
        if (bindingInitialized) return binding
        synchronized(this) {
            if (bindingInitialized) return binding
            binding = tryDiscoverBinding()
            bindingInitialized = true
            return binding
        }
    }

    private fun tryDiscoverBinding(): JxlBinding? {
        return try {
            val coderCls = Class.forName("com.awxkee.jxlcoder.JxlCoder")
            val instance = try {
                coderCls.getField("INSTANCE").get(null)
            } catch (_: Throwable) {
                try {
                    val ctor = coderCls.getDeclaredConstructor()
                    ctor.isAccessible = true
                    ctor.newInstance()
                } catch (_: Throwable) {
                    null
                }
            }

            val channelsCls = tryLoadClass("com.awxkee.jxlcoder.JxlChannelsConfiguration")
            val compCls = tryLoadClass("com.awxkee.jxlcoder.JxlCompressionOption")
            val effortCls = tryLoadClass("com.awxkee.jxlcoder.JxlEffort")
            val speedCls = tryLoadClass("com.awxkee.jxlcoder.JxlDecodingSpeed")

            val channelsDefault = channelsCls?.let {
                findEnumByName(it, "RGB") ?: findEnumByName(it, "RGBA") ?: firstEnumValue(it)
            }
            val compressionLossy = compCls?.let {
                findEnumByName(it, "LOSSY") ?: firstEnumValue(it)
            }
            val decodingSpeedFast = speedCls?.let {
                findEnumByName(it, "FASTEST") ?: findEnumByName(it, "FAST") ?: firstEnumValue(it)
            }

            val effortMap = HashMap<Int, Any>()
            if (effortCls != null && effortCls.isEnum) {
                val constants = effortCls.enumConstants ?: emptyArray()
                for (c in constants) {
                    val name = (c as? Enum<*>)?.name?.uppercase() ?: continue
                    val lvl = when {
                        name.contains("LIGHTNING") -> 1
                        name.contains("THUNDER") -> 2
                        name.contains("FALCON") -> 3
                        name.contains("CHEETAH") -> 4
                        name.contains("HARE") -> 5
                        name.contains("WOMBAT") -> 6
                        name.contains("SQUIRREL") -> 7
                        name.contains("KITTEN") -> 8
                        name.contains("TORTOISE") -> 9
                        else -> continue
                    }
                    effortMap[lvl] = c
                }
            }

            val allMethods = coderCls.methods.filter { !it.isBridge && !it.isSynthetic }
            val encodeCandidates = allMethods.filter {
                it.name == "encode" &&
                    it.returnType == ByteArray::class.java &&
                    it.parameterTypes.firstOrNull() == Bitmap::class.java
            }
            val bestEncode = encodeCandidates.firstOrNull { m ->
                m.parameterTypes.any { it.name.endsWith("JxlEffort") || it.name.endsWith("JxlCompressionOption") }
            } ?: encodeCandidates.maxByOrNull { it.parameterTypes.size }

            val encodeMode = when {
                bestEncode == null -> "bitmap"
                bestEncode.parameterTypes.any { it.isEnum } -> "full"
                bestEncode.parameterTypes.size >= 3 &&
                    (bestEncode.parameterTypes[1] == Int::class.javaPrimitiveType || bestEncode.parameterTypes[1] == Int::class.javaObjectType) &&
                    (bestEncode.parameterTypes[2] == Int::class.javaPrimitiveType || bestEncode.parameterTypes[2] == Int::class.javaObjectType) -> "quality_effort"
                bestEncode.parameterTypes.size == 2 &&
                    (bestEncode.parameterTypes[1] == Int::class.javaPrimitiveType || bestEncode.parameterTypes[1] == Int::class.javaObjectType) -> "quality"
                else -> "bitmap"
            }

            val decodeSampledCandidates = allMethods.filter {
                it.name == "decodeSampled" &&
                    it.returnType == Bitmap::class.java &&
                    it.parameterTypes.firstOrNull() == ByteArray::class.java
            }
            val bestDecodeSampled = decodeSampledCandidates.firstOrNull { m ->
                val t = m.parameterTypes
                t.size >= 3 &&
                    (t[1] == Int::class.javaPrimitiveType || t[1] == Int::class.javaObjectType) &&
                    (t[2] == Int::class.javaPrimitiveType || t[2] == Int::class.javaObjectType)
            }

            val decodeCandidates = allMethods.filter {
                it.name == "decode" &&
                    it.returnType == Bitmap::class.java &&
                    it.parameterTypes.firstOrNull() == ByteArray::class.java
            }
            val bestDecode = decodeCandidates.minByOrNull { m ->
                if (m.parameterTypes.any { it.isEnum }) 0 else 1
            }

            JxlBinding(
                coderInstance = instance,
                encodeMethod = bestEncode,
                encodeParamMode = encodeMode,
                decodeMethod = bestDecode,
                decodeSampledMethod = bestDecodeSampled,
                channelsDefault = channelsDefault,
                compressionLossy = compressionLossy,
                effortByLevel = effortMap,
                decodingSpeedFast = decodingSpeedFast,
            )
        } catch (t: Throwable) {
            lastError = "未加载 jxl-coder 原生库：${t.message ?: t.javaClass.simpleName}（已自动启用极速 WebP 回退）"
            null
        }
    }

    private fun tryLoadClass(name: String): Class<*>? {
        return try {
            Class.forName(name)
        } catch (_: Throwable) {
            null
        }
    }
}
