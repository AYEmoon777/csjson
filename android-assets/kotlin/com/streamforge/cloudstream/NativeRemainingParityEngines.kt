package com.streamforge.cloudstream

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaScannerConnection
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Remaining web parity engines for native Android (Items 1-4):
 *
 * Pure-Kotlin, zero-external-dependency engines completing 100% Web parity for remaining items 1-4:
 * - Item 1: NativeGitHubDirectPublisherEngine (Device Flow OAuth, Atomic Git Data API commit,
 *           Gradle + Kotlin @CloudstreamPlugin + incremental module-hashes generator, Actions build monitor)
 * - Item 2: NativePureQrEncoder (ISO/IEC 18004 Byte-mode v1..v15 QR + RS + Canvas renderer) +
 *           NativeWorkflowTemplates (full build.yml & build-apk.yml + Gradle templates)
 * - Item 3: NativeManualExtractorLabEngine (3 built-in SampleSiteFixtures, parseCurlCommand,
 *           BOOKMARKLET, HTML sandbox sanitizer/rewriter, manual HTML/JSON/cURL extractor)
 * - Item 4: NativeProxyFullTester (SOCKS5 draft handshake + real HTTPS egress probe without mutating global proxy),
 *           NativePlayerAudioController (LoudnessEnhancer + 5-band Equalizer),
 *           savePlayerScreenshotToGallery, NativeBookmarkStore
 */

// =============================================================================
// ITEM 2A: Pure-Kotlin ISO/IEC 18004 QR Code Encoder (Zero ZXing Dependency)
// =============================================================================

object NativePureQrEncoder {
    private val bmpCache = object : LruCache<String, ImageBitmap>(18) {}

    // Version 1..15 ECC Level M: [ver, totalCodewords, ecPerBlock, g1Blocks, g1Data, g2Blocks, g2Data]
    private val RS_TABLE_M = arrayOf(
        intArrayOf(1, 26, 10, 1, 16, 0, 0),
        intArrayOf(2, 44, 16, 1, 28, 0, 0),
        intArrayOf(3, 70, 26, 1, 44, 0, 0),
        intArrayOf(4, 100, 18, 2, 32, 0, 0),
        intArrayOf(5, 134, 24, 2, 43, 0, 0),
        intArrayOf(6, 172, 16, 4, 27, 0, 0),
        intArrayOf(7, 196, 18, 4, 31, 0, 0),
        intArrayOf(8, 242, 22, 2, 38, 2, 39),
        intArrayOf(9, 292, 22, 3, 36, 2, 37),
        intArrayOf(10, 346, 26, 4, 43, 1, 44),
        intArrayOf(11, 404, 30, 1, 50, 4, 51),
        intArrayOf(12, 466, 22, 6, 36, 2, 37),
        intArrayOf(13, 532, 22, 8, 37, 1, 38),
        intArrayOf(14, 581, 24, 4, 40, 5, 41),
        intArrayOf(15, 655, 24, 5, 41, 5, 42),
    )

    // Version 15 ECC Level L fallback for longer URLs (up to 520 bytes)
    private val RS_TABLE_L_15 = intArrayOf(15, 655, 22, 5, 87, 1, 88)

    private val ALIGNMENT_POSITIONS = arrayOf(
        intArrayOf(),                    // v1
        intArrayOf(6, 18),               // v2
        intArrayOf(6, 22),               // v3
        intArrayOf(6, 26),               // v4
        intArrayOf(6, 30),               // v5
        intArrayOf(6, 34),               // v6
        intArrayOf(6, 22, 38),           // v7
        intArrayOf(6, 24, 42),           // v8
        intArrayOf(6, 26, 46),           // v9
        intArrayOf(6, 28, 50),           // v10
        intArrayOf(6, 30, 54),           // v11
        intArrayOf(6, 32, 58),           // v12
        intArrayOf(6, 34, 62),           // v13
        intArrayOf(6, 26, 46, 66),       // v14
        intArrayOf(6, 26, 48, 70),       // v15
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return GF_EXP[GF_LOG[a] + GF_LOG[b]]
    }

    private fun buildRsGenerator(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val factor = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], factor)
            }
            poly = next
        }
        return poly
    }

    private fun computeRsEcc(data: IntArray, ecLen: Int): IntArray {
        val gen = buildRsGenerator(ecLen)
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = b xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            if (factor != 0) {
                for (i in 0 until ecLen) {
                    rem[i] = rem[i] xor gfMul(gen[i + 1], factor)
                }
            }
        }
        return rem
    }

    private fun encodeFormatBits(eccLevelBits: Int, mask: Int): Int {
        val data = ((eccLevelBits and 3) shl 3) or (mask and 7)
        var d = data shl 10
        val poly = 0x537
        for (i in 14 downTo 10) {
            if (((d ushr i) and 1) != 0) d = d xor (poly shl (i - 10))
        }
        return ((data shl 10) or d) xor 0x5412
    }

    private fun encodeVersionBits(version: Int): Int {
        var d = version shl 12
        val poly = 0x1F25
        for (i in 17 downTo 12) {
            if (((d ushr i) and 1) != 0) d = d xor (poly shl (i - 12))
        }
        return (version shl 12) or d
    }

    fun encodeMatrix(rawText: String): Array<BooleanArray>? {
        val bytes = rawText.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty() || bytes.size > 520) return null

        var chosenParams: IntArray? = null
        var eccBits = 0 // M=0 (00), L=1 (01)
        for (row in RS_TABLE_M) {
            val ver = row[0]
            val dataCap = row[3] * row[4] + row[5] * row[6]
            val headerBytes = if (ver < 10) 2 else 3
            if (bytes.size + headerBytes <= dataCap) {
                chosenParams = row
                eccBits = 0
                break
            }
        }
        if (chosenParams == null) {
            val capL = RS_TABLE_L_15[3] * RS_TABLE_L_15[4] + RS_TABLE_L_15[5] * RS_TABLE_L_15[6]
            if (bytes.size + 3 <= capL) {
                chosenParams = RS_TABLE_L_15
                eccBits = 1
            } else {
                return null
            }
        }

        val version = chosenParams[0]
        val ecPerBlock = chosenParams[2]
        val g1Blocks = chosenParams[3]
        val g1Data = chosenParams[4]
        val g2Blocks = chosenParams[5]
        val g2Data = chosenParams[6]
        val totalDataCodewords = g1Blocks * g1Data + g2Blocks * g2Data

        // Build bit buffer
        val bits = ArrayList<Int>(totalDataCodewords * 8)
        fun pushBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bits.add((value ushr i) and 1)
            }
        }
        pushBits(0b0100, 4) // Byte mode
        pushBits(bytes.size, if (version < 10) 8 else 16)
        for (b in bytes) pushBits(b.toInt() and 0xFF, 8)
        val totalDataBits = totalDataCodewords * 8
        val termBits = min(4, totalDataBits - bits.size)
        pushBits(0, termBits)
        while (bits.size % 8 != 0) bits.add(0)
        var padToggle = 0
        while (bits.size < totalDataBits) {
            pushBits(if (padToggle == 0) 0xEC else 0x11, 8)
            padToggle = padToggle xor 1
        }

        val dataCodewords = IntArray(totalDataCodewords)
        for (i in 0 until totalDataCodewords) {
            var v = 0
            for (b in 0 until 8) {
                v = (v shl 1) or bits[i * 8 + b]
            }
            dataCodewords[i] = v
        }

        // Split into RS blocks
        val totalBlocks = g1Blocks + g2Blocks
        val dataBlocks = Array(totalBlocks) { IntArray(0) }
        val ecBlocks = Array(totalBlocks) { IntArray(0) }
        var offset = 0
        for (b in 0 until totalBlocks) {
            val len = if (b < g1Blocks) g1Data else g2Data
            val slice = dataCodewords.copyOfRange(offset, offset + len)
            offset += len
            dataBlocks[b] = slice
            ecBlocks[b] = computeRsEcc(slice, ecPerBlock)
        }

        // Interleave data + ec codewords
        val maxDataLen = max(g1Data, g2Data)
        val allCodewords = ArrayList<Int>(chosenParams[1])
        for (i in 0 until maxDataLen) {
            for (b in 0 until totalBlocks) {
                if (i < dataBlocks[b].size) allCodewords.add(dataBlocks[b][i])
            }
        }
        for (i in 0 until ecPerBlock) {
            for (b in 0 until totalBlocks) {
                allCodewords.add(ecBlocks[b][i])
            }
        }

        val size = version * 4 + 17
        val modules = Array(size) { BooleanArray(size) }
        val isFunction = Array(size) { BooleanArray(size) }

        fun setFn(r: Int, c: Int, dark: Boolean) {
            if (r in 0 until size && c in 0 until size) {
                modules[r][c] = dark
                isFunction[r][c] = true
            }
        }

        fun drawFinder(top: Int, left: Int) {
            for (dr in -1..7) {
                for (dc in -1..7) {
                    val rr = top + dr
                    val cc = left + dc
                    if (rr !in 0 until size || cc !in 0 until size) continue
                    val dark = dr in 0..6 && dc in 0..6 && (
                        dr == 0 || dr == 6 || dc == 0 || dc == 6 ||
                            (dr in 2..4 && dc in 2..4)
                        )
                    setFn(rr, cc, dark)
                }
            }
        }

        fun drawAlignment(centerR: Int, centerC: Int) {
            for (dr in -2..2) {
                for (dc in -2..2) {
                    val dark = abs(dr) == 2 || abs(dc) == 2 || (dr == 0 && dc == 0)
                    setFn(centerR + dr, centerC + dc, dark)
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(0, size - 7)
        drawFinder(size - 7, 0)

        // Alignment patterns (place independently of timing row/col 6, skipping only 3 finder corners)
        val alignCoords = ALIGNMENT_POSITIONS[version - 1]
        for (ar in alignCoords) {
            for (ac in alignCoords) {
                val hitsTopLeft = ar <= 8 && ac <= 8
                val hitsTopRight = ar <= 8 && ac >= size - 8
                val hitsBottomLeft = ar >= size - 8 && ac <= 8
                if (!hitsTopLeft && !hitsTopRight && !hitsBottomLeft) {
                    drawAlignment(ar, ac)
                }
            }
        }

        // Timing patterns
        for (i in 8 until size - 8) {
            val dark = (i % 2 == 0)
            setFn(6, i, dark)
            setFn(i, 6, dark)
        }

        // Dark module
        setFn(4 * version + 9, 8, true)

        // Reserve format areas
        for (i in 0..8) {
            if (!isFunction[8][i]) setFn(8, i, false)
            if (!isFunction[i][8]) setFn(i, 8, false)
        }
        for (i in size - 8 until size) {
            if (!isFunction[8][i]) setFn(8, i, false)
            if (!isFunction[i][8]) setFn(i, 8, false)
        }

        // Version info (v >= 7)
        if (version >= 7) {
            val vBits = encodeVersionBits(version)
            for (i in 0 until 18) {
                val dark = ((vBits ushr i) and 1) != 0
                val a = size - 11 + (i % 3)
                val b = i / 3
                setFn(a, b, dark)
                setFn(b, a, dark)
            }
        }

        // Place data bits in zigzag
        val bitStream = ArrayList<Boolean>(allCodewords.size * 8 + 7)
        for (cw in allCodewords) {
            for (b in 7 downTo 0) {
                bitStream.add(((cw ushr b) and 1) != 0)
            }
        }
        var bitIdx = 0
        var upward = true
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right--
            for (step in 0 until size) {
                val r = if (upward) (size - 1 - step) else step
                for (dx in 0..1) {
                    val c = right - dx
                    if (!isFunction[r][c]) {
                        val bit = if (bitIdx < bitStream.size) bitStream[bitIdx++] else false
                        modules[r][c] = bit
                    }
                }
            }
            upward = !upward
            right -= 2
        }

        fun maskBit(mask: Int, r: Int, c: Int): Boolean = when (mask) {
            0 -> (r + c) % 2 == 0
            1 -> r % 2 == 0
            2 -> c % 3 == 0
            3 -> (r + c) % 3 == 0
            4 -> ((r / 2) + (c / 3)) % 2 == 0
            5 -> ((r * c) % 2 + (r * c) % 3) == 0
            6 -> (((r * c) % 2 + (r * c) % 3) % 2) == 0
            else -> (((r + c) % 2 + (r * c) % 3) % 2) == 0
        }

        fun applyFormat(mat: Array<BooleanArray>, mask: Int) {
            val fmt = encodeFormatBits(eccBits, mask)
            // Top-left around finder: (8,0)..(8,5),(8,7),(8,8),(7,8),(5,8)..(0,8) receiving bit 14..0
            val tlCoords = arrayOf(
                8 to 0, 8 to 1, 8 to 2, 8 to 3, 8 to 4, 8 to 5, 8 to 7, 8 to 8,
                7 to 8, 5 to 8, 4 to 8, 3 to 8, 2 to 8, 1 to 8, 0 to 8,
            )
            // Split bottom-left & top-right: (s-1,8)..(s-7,8) + (8,s-8)..(8,s-1) receiving bit 14..0
            val splitCoords = arrayOf(
                (size - 1) to 8, (size - 2) to 8, (size - 3) to 8, (size - 4) to 8,
                (size - 5) to 8, (size - 6) to 8, (size - 7) to 8,
                8 to (size - 8), 8 to (size - 7), 8 to (size - 6), 8 to (size - 5),
                8 to (size - 4), 8 to (size - 3), 8 to (size - 2), 8 to (size - 1),
            )
            for (k in 0..14) {
                val bit = ((fmt ushr (14 - k)) and 1) != 0
                val (r1, c1) = tlCoords[k]
                val (r2, c2) = splitCoords[k]
                mat[r1][c1] = bit
                mat[r2][c2] = bit
            }
        }

        fun evaluatePenalty(mat: Array<BooleanArray>): Int {
            var penalty = 0
            // N1 + N3 rows/cols
            for (r in 0 until size) {
                var runLen = 1
                for (c in 1 until size) {
                    if (mat[r][c] == mat[r][c - 1]) {
                        runLen++
                    } else {
                        if (runLen >= 5) penalty += 3 + (runLen - 5)
                        runLen = 1
                    }
                }
                if (runLen >= 5) penalty += 3 + (runLen - 5)
            }
            for (c in 0 until size) {
                var runLen = 1
                for (r in 1 until size) {
                    if (mat[r][c] == mat[r - 1][c]) {
                        runLen++
                    } else {
                        if (runLen >= 5) penalty += 3 + (runLen - 5)
                        runLen = 1
                    }
                }
                if (runLen >= 5) penalty += 3 + (runLen - 5)
            }
            // N2 2x2 blocks
            var darkCount = 0
            for (r in 0 until size) {
                for (c in 0 until size) {
                    if (mat[r][c]) darkCount++
                    if (r < size - 1 && c < size - 1) {
                        val b = mat[r][c]
                        if (mat[r][c + 1] == b && mat[r + 1][c] == b && mat[r + 1][c + 1] == b) {
                            penalty += 3
                        }
                    }
                }
            }
            // N3 finder-like 1011101 with 4 lights
            for (r in 0 until size) {
                for (c in 0..size - 11) {
                    if (mat[r][c] && !mat[r][c + 1] && mat[r][c + 2] && mat[r][c + 3] && mat[r][c + 4] && !mat[r][c + 5] && mat[r][c + 6] &&
                        !mat[r][c + 7] && !mat[r][c + 8] && !mat[r][c + 9] && !mat[r][c + 10]
                    ) penalty += 40
                    if (!mat[r][c] && !mat[r][c + 1] && !mat[r][c + 2] && !mat[r][c + 3] &&
                        mat[r][c + 4] && !mat[r][c + 5] && mat[r][c + 6] && mat[r][c + 7] && mat[r][c + 8] && !mat[r][c + 9] && mat[r][c + 10]
                    ) penalty += 40
                }
            }
            for (c in 0 until size) {
                for (r in 0..size - 11) {
                    if (mat[r][c] && !mat[r + 1][c] && mat[r + 2][c] && mat[r + 3][c] && mat[r + 4][c] && !mat[r + 5][c] && mat[r + 6][c] &&
                        !mat[r + 7][c] && !mat[r + 8][c] && !mat[r + 9][c] && !mat[r + 10][c]
                    ) penalty += 40
                    if (!mat[r][c] && !mat[r + 1][c] && !mat[r + 2][c] && !mat[r + 3][c] &&
                        mat[r + 4][c] && !mat[r + 5][c] && mat[r + 6][c] && mat[r + 7][c] && mat[r + 8][c] && !mat[r + 9][c] && mat[r + 10][c]
                    ) penalty += 40
                }
            }
            val pct = (darkCount * 100) / (size * size)
            val prev5 = (pct / 5) * 5
            val next5 = prev5 + 5
            penalty += min(abs(prev5 - 50) / 5, abs(next5 - 50) / 5) * 10
            return penalty
        }

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestMatrix: Array<BooleanArray>? = null

        for (mask in 0..7) {
            val cand = Array(size) { r ->
                BooleanArray(size) { c ->
                    if (isFunction[r][c]) modules[r][c] else (modules[r][c] xor maskBit(mask, r, c))
                }
            }
            applyFormat(cand, mask)
            val p = evaluatePenalty(cand)
            if (p < bestPenalty) {
                bestPenalty = p
                bestMask = mask
                bestMatrix = cand
            }
        }
        return bestMatrix
    }

    fun renderBitmap(rawText: String, targetPx: Int = 520): Bitmap? {
        val mat = encodeMatrix(rawText) ?: return null
        val n = mat.size
        val quiet = 4
        val totalModules = n + quiet * 2
        val scale = max(4, targetPx / totalModules)
        val outPx = totalModules * scale
        val bmp = Bitmap.createBitmap(outPx, outPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(android.graphics.Color.WHITE)
        val paint = Paint().apply {
            color = 0xFF0F172A.toInt()
            style = Paint.Style.FILL
            isAntiAlias = false
        }
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (mat[r][c]) {
                    val left = ((c + quiet) * scale).toFloat()
                    val top = ((r + quiet) * scale).toFloat()
                    canvas.drawRect(left, top, left + scale, top + scale, paint)
                }
            }
        }
        return bmp
    }

    fun renderImageBitmapCached(rawText: String, targetPx: Int = 520): ImageBitmap? {
        val key = "$targetPx:${rawText.hashCode()}:${rawText.take(64)}"
        bmpCache.get(key)?.let { return it }
        val bmp = renderBitmap(rawText, targetPx) ?: return null
        val img = bmp.asImageBitmap()
        bmpCache.put(key, img)
        return img
    }
}

// =============================================================================
// ITEM 2B: Workflow & Gradle Template Generators (Full RepoStudio Parity)
// =============================================================================

object NativeWorkflowTemplates {
    fun generateRootSettingsGradle(activeModules: List<String>): String {
        val includes = if (activeModules.isEmpty()) {
            "// No enabled site modules"
        } else {
            activeModules.joinToString("\n") { "include(\":$it\")" }
        }
        return buildString {
            append("rootProject.name = \"CloudStreamExtensions\"\n\n")
            append("// This file sets what projects are included. Every time you add a new project, you must include it here.\n\n")
            append(includes)
            append("\n")
        }
    }

    fun generateRootBuildGradle(): String = """
import com.android.build.gradle.BaseExtension
import com.lagradost.cloudstream3.gradle.CloudstreamExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

buildscript {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }

    dependencies {
        classpath("com.android.tools.build:gradle:8.7.3")
        classpath("com.github.recloudstream:gradle:-SNAPSHOT")
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.0")
    }
}

allprojects {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

fun Project.cloudstream(configuration: CloudstreamExtension.() -> Unit) =
    extensions.getByName<CloudstreamExtension>("cloudstream").configuration()

fun Project.android(configuration: BaseExtension.() -> Unit) =
    extensions.getByName<BaseExtension>("android").configuration()

subprojects {
    apply(plugin = "com.android.library")
    apply(plugin = "kotlin-android")
    apply(plugin = "com.lagradost.cloudstream3.gradle")

    cloudstream {
        setRepo(System.getenv("GITHUB_REPOSITORY") ?: "user/repo")
    }

    android {
        namespace = "com.cloudstream.custom.${'$'}{project.name.lowercase()}"

        defaultConfig {
            minSdk = 23
            compileSdkVersion(35)
            targetSdk = 35
        }

        compileOptions {
            sourceCompatibility = JavaVersion.VERSION_11
            targetCompatibility = JavaVersion.VERSION_11
        }

        tasks.withType<KotlinJvmCompile> {
            compilerOptions {
                jvmTarget.set(JvmTarget.JVM_11)
                freeCompilerArgs.addAll(
                    "-Xno-call-assertions",
                    "-Xno-param-assertions",
                    "-Xno-receiver-assertions"
                )
            }
        }
    }

    dependencies {
        val cloudstream by configurations
        val implementation by configurations

        cloudstream("com.lagradost:cloudstream3:pre-release")

        implementation(kotlin("stdlib"))
        implementation("com.github.Blatzar:NiceHttp:0.4.18")
        implementation("org.jsoup:jsoup:1.22.1")
        implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.13.1")
    }
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
""".trimIndent() + "\n"

    fun generateGradleProperties(): String = """
org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
android.useAndroidX=true
android.enableJetifier=true
android.suppressUnsupportedCompileSdk=35
""".trimIndent() + "\n"

    fun generateProviderManifest(): String = """
<?xml version="1.0" encoding="utf-8"?>
<manifest />
""".trimIndent() + "\n"

    fun generateProviderBuildGradle(site: NativeSiteItem, author: String): String {
        val version = site.rawJson.optInt("version", 1).coerceAtLeast(1)
        val lang = site.rawJson.optString("language", "zh").ifBlank { "zh" }.replace("\"", "\\\"")
        val desc = site.rawJson.optString("description", site.name).ifBlank { site.name }.replace("\"", "\\\"")
        val cleanAuthor = author.ifBlank { "StreamForge" }.replace("\"", "\\\"")
        val iconUrl = site.rawJson.optString("iconUrl", "${site.baseUrl.trimEnd('/')}/favicon.ico").replace("\"", "\\\"")
        val tvArr = site.rawJson.optJSONArray("tvTypes")
        val tvList = buildList {
            if (tvArr != null) {
                for (i in 0 until tvArr.length()) {
                    val v = tvArr.optString(i, "").trim()
                    if (v.isNotEmpty()) add("\"$v\"")
                }
            }
        }.ifEmpty { listOf("\"Movie\"", "\"TvSeries\"") }.joinToString(", ")

        return """
version = $version

cloudstream {
    language = "$lang"
    description = "$desc"
    authors = listOf("$cleanAuthor")
    status = ${if (site.enabled) 1 else 0}
    tvTypes = listOf($tvList)
    requiresResources = false
    iconUrl = "$iconUrl"
}
""".trimIndent() + "\n"
    }

    fun generateKotlinPluginEntry(packageSlug: String, folderName: String): String {
        val safeClass = folderName.replace(Regex("[^A-Za-z0-9_]"), "") + "Provider"
        return """
package com.cloudstream.custom.${packageSlug.lowercase(Locale.US)}

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class ${folderName}Plugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI($safeClass())
    }
}
""".trimIndent() + "\n"
    }

    fun generateCs3BuildWorkflowYaml(): String = """
name: Build CloudStream Extensions

concurrency:
  group: "build-cs3"
  cancel-in-progress: true

on:
  push:
    branches: [ main, master ]
    paths-ignore:
      - '*.md'
  workflow_dispatch:
    inputs:
      force_rebuild:
        description: '强制全量重新编译所有站点（忽略增量缓存）'
        required: false
        default: false
        type: boolean

permissions:
  contents: write

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - name: Checkout repository
        uses: actions/checkout@v5

      - name: Compute incremental build plan
        id: plan
        env:
          FORCE_REBUILD: ${'$'}{{ inputs.force_rebuild == true }}
        run: |
          set -euo pipefail
          mkdir -p ./prev-builds ./builds
          if git fetch --depth=1 origin builds:refs/remotes/origin/builds 2>/dev/null; then
            git archive refs/remotes/origin/builds | tar -x -C ./prev-builds 2>/dev/null || true
          fi
          gradle_tasks="makePluginsJson"
          modules_found=0
          for d in */; do
            mod="${'$'}{d%/}"
            if [ -f "${'$'}mod/build.gradle.kts" ]; then
              gradle_tasks="${'$'}gradle_tasks :${'$'}mod:make"
              modules_found=1
            fi
          done
          echo "gradle_tasks=${'$'}gradle_tasks" >> "${'$'}GITHUB_OUTPUT"
          echo "has_changes=${'$'}modules_found" >> "${'$'}GITHUB_OUTPUT"

      - name: Setup Java 17
        if: steps.plan.outputs.has_changes == '1'
        uses: actions/setup-java@v5
        with:
          distribution: 'temurin'
          java-version: '17'

      - name: Setup Android SDK
        if: steps.plan.outputs.has_changes == '1'
        uses: android-actions/setup-android@v4

      - name: Install Gradle & Cache Dependencies
        if: steps.plan.outputs.has_changes == '1'
        uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.11.1'

      - name: Build .cs3 Plugins & plugins.json
        if: steps.plan.outputs.has_changes == '1'
        run: |
          gradle ${'$'}{{ steps.plan.outputs.gradle_tasks }} --no-daemon --stacktrace

      - name: Stage artifacts into ./builds
        run: |
          mkdir -p ./builds
          cp -f module-hashes.json ./builds/ 2>/dev/null || true
          find . -path "*/build/*.cs3" -exec cp -f {} ./builds/ \;
          if [ -f ./build/plugins.json ]; then
            cp -f ./build/plugins.json ./builds/plugins.json
          elif [ -f plugins.json ]; then
            cp -f plugins.json ./builds/plugins.json
          fi

      - name: Publish builds branch
        uses: peaceiris/actions-gh-pages@v4
        with:
          github_token: ${'$'}{{ secrets.GITHUB_TOKEN }}
          publish_branch: builds
          publish_dir: ./builds
          force_orphan: true
          keep_files: false
""".trimIndent() + "\n"

    fun generateApkBuildWorkflowSummaryYaml(): String = """
name: Build Android APK

on:
  push:
    branches: [ '**' ]
    tags: [ 'v*' ]
  workflow_dispatch:
    inputs:
      build_type:
        description: 'APK 构建类型 (release / debug)'
        required: true
        default: 'release'
        type: choice
        options: [ release, debug ]
      publish_release:
        description: '构建完成后自动发布 GitHub Release'
        required: false
        default: true
        type: boolean

permissions:
  contents: write

jobs:
  build-apk:
    name: Build Android APK
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v5
        with:
          fetch-depth: 0
      - uses: actions/setup-node@v5
        with:
          node-version: '22'
      - uses: actions/setup-java@v5
        with:
          distribution: 'temurin'
          java-version: '17'
      - uses: android-actions/setup-android@v4
        with:
          accept-android-sdk-licenses: true
      - name: Install & Build Web + Capacitor Android
        run: |
          npm install --legacy-peer-deps
          npm run build
          npx cap sync android
          cp -r android-assets/kotlin/* android/app/src/main/java/
          cp -r android-assets/java/* android/app/src/main/java/
          cd android && ./gradlew assembleRelease
""".trimIndent() + "\n"
}

// =============================================================================
// ITEM 1: GitHub Direct Publisher & Actions .cs3 Build Monitor
// =============================================================================

data class NativeGitHubUser(
    val login: String,
    val name: String,
    val avatarUrl: String,
    val htmlUrl: String,
)

data class NativeDeviceFlowStart(
    val deviceCode: String,
    val userCode: String,
    val formattedCode: String,
    val cleanCode: String,
    val verificationUri: String,
    val prefillUri: String,
    val expiresIn: Int,
    val interval: Int,
)

sealed class NativeDeviceFlowPollResult {
    data object Pending : NativeDeviceFlowPollResult()
    data class SlowDown(val nextIntervalSec: Int) : NativeDeviceFlowPollResult()
    data class Authorized(
        val accessToken: String,
        val refreshToken: String,
        val expiresInSec: Int,
        val user: NativeGitHubUser,
    ) : NativeDeviceFlowPollResult()
    data class Failed(val error: String, val expired: Boolean = false) : NativeDeviceFlowPollResult()
}

data class NativeGitHubPublishOutput(
    val ok: Boolean,
    val owner: String = "",
    val repoName: String = "",
    val branch: String = "main",
    val createdNewRepo: Boolean = false,
    val skippedNoChanges: Boolean = false,
    val repoUrl: String = "",
    val actionsUrl: String = "",
    val repoJsonUrl: String = "",
    val pluginsJsonUrl: String = "",
    val sourcesJsonUrl: String = "",
    val deepLink: String = "",
    val syncedFileCount: Int = 0,
    val changedModules: List<String> = emptyList(),
    val unchangedModules: List<String> = emptyList(),
    val syncedAtIso: String = "",
    val syncedAtMs: Long = 0L,
    val message: String = "",
)

data class NativeGitHubBuildStatus(
    val found: Boolean,
    val runId: Long = 0L,
    val runNumber: Int = 0,
    val status: String = "none", // none | queued | in_progress | completed
    val conclusion: String = "", // success | failure | cancelled | skipped | timed_out | action_required
    val htmlUrl: String = "",
    val createdAtIso: String = "",
    val createdAtMs: Long = 0L,
    val startedAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val durationSec: Int? = null,
    val stepName: String = "",
    val commitMessage: String = "",
    val error: String = "",
)

object NativeGitHubDirectPublisherEngine {
    private const val PREFS_GH_DIRECT = "csf_github_direct_v1"
    private const val KEY_CLIENT_ID = "client_id"
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_TOKEN_EXPIRES_MS = "token_expires_ms"
    private const val KEY_USER_LOGIN = "user_login"
    private const val KEY_USER_NAME = "user_name"
    private const val KEY_REPO_NAME = "repo_name"

    const val DEFAULT_REPO_NAME = "cloudstream-custom-repo"
    const val CREATE_TOKEN_URL = "https://github.com/settings/tokens/new?scopes=repo,workflow&description=CloudStreamForge"
    const val DEVICE_VERIFY_URL = "https://github.com/login/device"
    const val OAUTH_APPS_URL = "https://github.com/settings/developers"

    fun getBuildTimeClientId(context: Context): String {
        return try {
            val appCtx = context.applicationContext
            val resId = appCtx.resources.getIdentifier("sf_github_client_id", "string", appCtx.packageName)
            if (resId != 0) appCtx.getString(resId).trim() else ""
        } catch (_: Throwable) {
            ""
        }
    }

    fun loadSavedSession(context: Context): Map<String, String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_GH_DIRECT, Context.MODE_PRIVATE)
        val legacyCfg = NativeStore.getGitHubSyncConfig(context)
        val savedTok = prefs.getString(KEY_ACCESS_TOKEN, "")?.trim().orEmpty().ifBlank { legacyCfg.token }
        val savedClientId = prefs.getString(KEY_CLIENT_ID, "")?.trim().orEmpty()
            .ifBlank { getBuildTimeClientId(context) }
        val legacyOwner = legacyCfg.repoSlug.substringBefore('/', "").trim()
        val savedLogin = prefs.getString(KEY_USER_LOGIN, "")?.trim().orEmpty().ifBlank { legacyOwner }
        return mapOf(
            "clientId" to savedClientId,
            "token" to savedTok,
            "refreshToken" to prefs.getString(KEY_REFRESH_TOKEN, "")?.trim().orEmpty(),
            "expiresAtMs" to prefs.getLong(KEY_TOKEN_EXPIRES_MS, 0L).toString(),
            "userLogin" to savedLogin,
            "userName" to prefs.getString(KEY_USER_NAME, "")?.trim().orEmpty(),
            "repoName" to (prefs.getString(KEY_REPO_NAME, "")?.trim().orEmpty().ifBlank { DEFAULT_REPO_NAME }),
        )
    }

    fun saveSession(
        context: Context,
        clientId: String? = null,
        token: String? = null,
        refreshToken: String? = null,
        expiresInSec: Int = 0,
        userLogin: String? = null,
        userName: String? = null,
        repoName: String? = null,
        clearExpiryAndRefresh: Boolean = false,
    ) {
        val ed = context.applicationContext.getSharedPreferences(PREFS_GH_DIRECT, Context.MODE_PRIVATE).edit()
        clientId?.let { ed.putString(KEY_CLIENT_ID, it.trim()) }
        token?.let { ed.putString(KEY_ACCESS_TOKEN, normalizeGitHubToken(it)) }
        if (clearExpiryAndRefresh) {
            ed.remove(KEY_REFRESH_TOKEN)
            ed.remove(KEY_TOKEN_EXPIRES_MS)
        } else {
            refreshToken?.let { ed.putString(KEY_REFRESH_TOKEN, normalizeGitHubToken(it)) }
            if (expiresInSec > 0) {
                ed.putLong(KEY_TOKEN_EXPIRES_MS, System.currentTimeMillis() + expiresInSec.toLong() * 1000L)
            }
        }
        userLogin?.let { ed.putString(KEY_USER_LOGIN, it.trim()) }
        userName?.let { ed.putString(KEY_USER_NAME, it.trim()) }
        repoName?.let { ed.putString(KEY_REPO_NAME, it.trim()) }
        ed.apply()
    }

    fun isSessionTokenExpiringSoon(context: Context, bufferMs: Long = 5L * 60L * 1000L): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_GH_DIRECT, Context.MODE_PRIVATE)
        val expiresAtMs = prefs.getLong(KEY_TOKEN_EXPIRES_MS, 0L)
        if (expiresAtMs <= 0L) return false
        return System.currentTimeMillis() >= expiresAtMs - bufferMs
    }

    fun hasRefreshCredentials(context: Context, rawToken: String = ""): Boolean {
        val sess = loadSavedSession(context)
        val refreshTok = sess["refreshToken"].orEmpty().trim()
        val cid = sess["clientId"].orEmpty().trim()
        if (refreshTok.isEmpty() || cid.isEmpty()) return false
        val target = normalizeGitHubToken(rawToken)
        val savedTok = normalizeGitHubToken(sess["token"].orEmpty())
        return target.isEmpty() || savedTok.isEmpty() || target == savedTok
    }

    fun formatTokenKindLabel(context: Context, rawToken: String = ""): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_GH_DIRECT, Context.MODE_PRIVATE)
        val clean = normalizeGitHubToken(rawToken.ifBlank { prefs.getString(KEY_ACCESS_TOKEN, "").orEmpty() })
        val refreshTok = prefs.getString(KEY_REFRESH_TOKEN, "")?.trim().orEmpty()
        val expiresAtMs = prefs.getLong(KEY_TOKEN_EXPIRES_MS, 0L)
        val isPat = clean.startsWith("ghp_") || clean.startsWith("github_pat_")
        if (isPat && refreshTok.isEmpty()) return "PAT 长期令牌"
        if (expiresAtMs > 0L) {
            val remMs = expiresAtMs - System.currentTimeMillis()
            val canAutoRenew = refreshTok.isNotEmpty()
            return when {
                remMs <= 0L -> if (canAutoRenew) "OAuth 临时令牌 · 待自动续期" else "OAuth 临时令牌已过期"
                remMs < 60L * 60L * 1000L -> {
                    val mins = max(1L, remMs / (60L * 1000L))
                    if (canAutoRenew) "OAuth 临时令牌 · 约 ${mins} 分钟后自动续期" else "OAuth 临时令牌 · 约 ${mins} 分钟后过期"
                }
                else -> {
                    val hrs = max(1L, remMs / (60L * 60L * 1000L))
                    if (canAutoRenew) "OAuth 临时令牌 · 约 ${hrs} 小时后自动续期" else "OAuth 临时令牌 · 约 ${hrs} 小时后过期"
                }
            }
        }
        return if (clean.startsWith("ghu_")) {
            if (refreshTok.isNotEmpty()) "OAuth 临时令牌 · 支持自动续期" else "OAuth 临时令牌"
        } else {
            "GitHub 授权令牌已就绪"
        }
    }

    fun clearSessionToken(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_GH_DIRECT, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_TOKEN_EXPIRES_MS)
            .remove(KEY_USER_LOGIN)
            .remove(KEY_USER_NAME)
            .apply()
    }

    fun normalizeGitHubToken(raw: String): String =
        raw.replace(Regex("[\\u200B-\\u200D\\uFEFF]"), "")
            .trim()
            .replace(Regex("^(?:Bearer|token)\\s+", RegexOption.IGNORE_CASE), "")
            .trim()

    fun getTokenFormatHint(raw: String): String? {
        val t = normalizeGitHubToken(raw)
        if (t.isEmpty()) return null
        if (Regex("^(?:Ov23|Iv1\\.)[A-Za-z0-9]{10,}$").matches(t)) {
            return "检测到这像是 GitHub OAuth App 的 Client ID，不是访问令牌（PAT）。请点击上方「8 位授权码快捷登录」，或生成以 ghp_ / github_pat_ 开头的个人访问令牌。"
        }
        if (Regex("^[a-f0-9]{40}$", RegexOption.IGNORE_CASE).matches(t) && !Regex("^gh[pousr]_", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
            return "检测到 40 位十六进制字符串：这很可能是 OAuth App 的 Client Secret（密钥），不能当作访问令牌填入。请改用「8 位授权码快捷登录」或填写 ghp_ / github_pat_ 令牌。"
        }
        if (t.length < 16) {
            return "令牌长度过短，请完整复制 GitHub 生成的 ghp_... 或 github_pat_... 访问令牌。"
        }
        return null
    }

    fun validateRepoName(raw: String): Pair<Boolean, String> {
        val t = raw.trim()
        if (t.isEmpty()) return false to "请输入 GitHub 公开仓库名称"
        if (t.length > 100) return false to "仓库名称长度不能超过 100 个字符"
        if (t == "." || t == ".." || t.endsWith(".git") || t.startsWith(".")) {
            return false to "仓库名称不能以点开头或以 .git 结尾"
        }
        if (!Regex("^[A-Za-z0-9._-]+$").matches(t) || !Regex("[A-Za-z0-9]").containsMatchIn(t)) {
            return false to "仓库名称仅支持英文字母、数字、连字符 (-)、下划线 (_) 和点 (.)"
        }
        return true to t
    }

    fun normalizeDeviceUserCode(raw: String): Triple<String, String, String> {
        val clean = raw.replace(Regex("[\\u200B-\\u200D\\uFEFF]"), "")
            .replace(Regex("[^A-Za-z0-9]"), "")
            .uppercase(Locale.US)
        return if (clean.length == 8) {
            Triple(clean, "${clean.substring(0, 4)}-${clean.substring(4)}", clean)
        } else {
            val fb = raw.replace(Regex("[\\u200B-\\u200D\\uFEFF]"), "").trim().uppercase(Locale.US)
            Triple(clean.ifBlank { fb }, fb, fb)
        }
    }

    fun buildDeviceVerificationUrl(verificationUri: String, userCode: String): String {
        val base = verificationUri.trim().ifBlank { DEVICE_VERIFY_URL }
        val (_, formatted, _) = normalizeDeviceUserCode(userCode)
        if (formatted.isBlank()) return base
        return try {
            Uri.parse(base).buildUpon().appendQueryParameter("user_code", formatted).build().toString()
        } catch (_: Throwable) {
            val sep = if (base.contains("?")) "&" else "?"
            "$base${sep}user_code=${URLEncoder.encode(formatted, "UTF-8")}"
        }
    }

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(64)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append(Character.forDigit(v ushr 4, 16))
            sb.append(Character.forDigit(v and 0xF, 16))
        }
        return sb.toString()
    }

    fun formatBuildDuration(totalSeconds: Int): String {
        val sec = max(0, totalSeconds)
        if (sec < 60) return "${sec} 秒"
        val mins = sec / 60
        val rem = sec % 60
        if (mins < 60) return "$mins 分 ${rem.toString().padStart(2, '0')} 秒"
        val hours = mins / 60
        val remMins = mins % 60
        return "$hours 小时 ${remMins.toString().padStart(2, '0')} 分 ${rem.toString().padStart(2, '0')} 秒"
    }

    private fun readStreamUtf8(stream: InputStream?, maxBytes: Int = 2 * 1024 * 1024): String {
        if (stream == null) return ""
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val n = stream.read(buf, 0, min(buf.size, maxBytes - total))
            if (n <= 0) break
            baos.write(buf, 0, n)
            total += n
        }
        return baos.toString("UTF-8")
    }

    private data class HttpReply(val code: Int, val body: String)

    private fun httpRequest(
        urlStr: String,
        method: String,
        headers: Map<String, String>,
        body: String? = null,
        useProxy: Boolean = false,
        timeoutMs: Int = 15000,
    ): HttpReply {
        var conn: HttpURLConnection? = null
        return try {
            val activeConn = ProxyRouter.openConnection(URL(urlStr), useProxy)
            conn = activeConn
            activeConn.requestMethod = method
            activeConn.connectTimeout = 10000
            activeConn.readTimeout = timeoutMs
            activeConn.instanceFollowRedirects = true
            headers.forEach { (k, v) -> activeConn.setRequestProperty(k, v) }
            if (body != null) {
                activeConn.doOutput = true
                activeConn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = activeConn.responseCode
            val stream = if (code in 200..299) activeConn.inputStream else (activeConn.errorStream ?: activeConn.inputStream)
            HttpReply(code, readStreamUtf8(stream))
        } catch (t: Throwable) {
            HttpReply(-1, t.message ?: t.javaClass.simpleName)
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun githubHeaders(token: String?): Map<String, String> {
        val m = linkedMapOf(
            "Accept" to "application/vnd.github+json",
            "X-GitHub-Api-Version" to "2022-11-28",
            "User-Agent" to "CloudStreamSourceForge-Native",
        )
        val clean = normalizeGitHubToken(token.orEmpty())
        if (clean.isNotEmpty()) m["Authorization"] = "Bearer $clean"
        return m
    }

    fun verifyGitHubToken(rawToken: String, useProxy: Boolean): Result<NativeGitHubUser> {
        val token = normalizeGitHubToken(rawToken)
        if (token.isEmpty()) return Result.failure(IllegalArgumentException("请粘贴 GitHub Personal Access Token"))
        val hint = getTokenFormatHint(token)
        if (hint != null && (Regex("^(?:Ov23|Iv1\\.)").containsMatchIn(token) || Regex("^[a-f0-9]{40}$", RegexOption.IGNORE_CASE).matches(token))) {
            return Result.failure(IllegalArgumentException(hint))
        }
        val rep = httpRequest("https://api.github.com/user", "GET", githubHeaders(token), useProxy = useProxy)
        if (rep.code == 401) {
            return Result.failure(IllegalStateException("GitHub 令牌无效或已过期 (HTTP 401)"))
        }
        if (rep.code !in 200..299) {
            val msg = try { JSONObject(rep.body).optString("message", rep.body) } catch (_: Throwable) { rep.body }
            return Result.failure(IllegalStateException("验证 GitHub 账号失败 (HTTP ${rep.code})：${msg.take(120)}"))
        }
        val obj = JSONObject(rep.body)
        val login = obj.optString("login", "").trim()
        if (login.isEmpty()) return Result.failure(IllegalStateException("GitHub 返回缺少用户名"))
        return Result.success(
            NativeGitHubUser(
                login = login,
                name = obj.optString("name", "").trim().takeIf { it != "null" }.orEmpty(),
                avatarUrl = obj.optString("avatar_url", ""),
                htmlUrl = obj.optString("html_url", "https://github.com/$login"),
            )
        )
    }

    fun startGitHubDeviceFlow(rawClientId: String, useProxy: Boolean): Result<NativeDeviceFlowStart> {
        val clientId = rawClientId.trim()
        if (clientId.isEmpty()) return Result.failure(IllegalArgumentException("请输入 GitHub OAuth App 的 Client ID（例如 Ov23...）"))
        val formBody = "client_id=${URLEncoder.encode(clientId, "UTF-8")}&scope=${URLEncoder.encode("repo workflow", "UTF-8")}"
        val rep = httpRequest(
            urlStr = "https://github.com/login/device/code",
            method = "POST",
            headers = mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/x-www-form-urlencoded",
                "User-Agent" to "CloudStreamSourceForge-Native",
            ),
            body = formBody,
            useProxy = useProxy,
        )
        val data = try { JSONObject(rep.body) } catch (_: Throwable) { JSONObject() }
        if (data.optString("error") == "device_flow_disabled") {
            return Result.failure(IllegalStateException("该 OAuth App 未开启 Device Flow，请在 GitHub Developer settings 中勾选「Enable Device Flow」"))
        }
        val deviceCode = data.optString("device_code", "")
        val userCode = data.optString("user_code", "")
        if (rep.code !in 200..299 || deviceCode.isBlank() || userCode.isBlank()) {
            val err = data.optString("error_description", data.optString("error", "HTTP ${rep.code}"))
            return Result.failure(IllegalStateException("启动快捷授权失败：$err"))
        }
        val verifyUri = data.optString("verification_uri", DEVICE_VERIFY_URL).ifBlank { DEVICE_VERIFY_URL }
        val (clean, formatted, _) = normalizeDeviceUserCode(userCode)
        return Result.success(
            NativeDeviceFlowStart(
                deviceCode = deviceCode,
                userCode = userCode,
                formattedCode = formatted,
                cleanCode = clean,
                verificationUri = verifyUri,
                prefillUri = buildDeviceVerificationUrl(verifyUri, userCode),
                expiresIn = data.optInt("expires_in", 900),
                interval = data.optInt("interval", 5).coerceAtLeast(5),
            )
        )
    }

    fun pollGitHubDeviceFlow(clientId: String, deviceCode: String, useProxy: Boolean): NativeDeviceFlowPollResult {
        val formBody = "client_id=${URLEncoder.encode(clientId.trim(), "UTF-8")}" +
            "&device_code=${URLEncoder.encode(deviceCode, "UTF-8")}" +
            "&grant_type=${URLEncoder.encode("urn:ietf:params:oauth:grant-type:device_code", "UTF-8")}"
        val rep = httpRequest(
            urlStr = "https://github.com/login/oauth/access_token",
            method = "POST",
            headers = mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/x-www-form-urlencoded",
                "User-Agent" to "CloudStreamSourceForge-Native",
            ),
            body = formBody,
            useProxy = useProxy,
        )
        val data = try { JSONObject(rep.body) } catch (_: Throwable) { JSONObject() }
        val accessToken = data.optString("access_token", "").trim()
        if (accessToken.isNotEmpty()) {
            val userRes = verifyGitHubToken(accessToken, useProxy)
            val user = userRes.getOrElse {
                return NativeDeviceFlowPollResult.Failed(it.message ?: "验证令牌失败")
            }
            return NativeDeviceFlowPollResult.Authorized(
                accessToken = accessToken,
                refreshToken = data.optString("refresh_token", "").trim(),
                expiresInSec = data.optInt("expires_in", 0),
                user = user,
            )
        }
        return when (data.optString("error", "")) {
            "authorization_pending" -> NativeDeviceFlowPollResult.Pending
            "slow_down" -> NativeDeviceFlowPollResult.SlowDown(data.optInt("interval", 10).coerceAtLeast(8))
            "expired_token" -> NativeDeviceFlowPollResult.Failed("授权码已过期，请重新点击获取", expired = true)
            "access_denied" -> NativeDeviceFlowPollResult.Failed("你已在 GitHub 取消了本次授权")
            else -> NativeDeviceFlowPollResult.Failed(
                data.optString("error_description", data.optString("error", "轮询授权异常 (HTTP ${rep.code})"))
            )
        }
    }

    /**
     * Exchanges a GitHub OAuth / App refresh_token (`ghr_...`) for a fresh access_token (`ghu_...`),
     * matching Web `src/lib/githubDirectSync.ts#refreshGitHubOAuthToken`.
     */
    fun refreshGitHubAccessToken(
        clientId: String,
        refreshToken: String,
        useProxy: Boolean,
    ): Result<NativeDeviceFlowPollResult.Authorized> {
        val cleanClientId = clientId.trim()
        val cleanRefresh = normalizeGitHubToken(refreshToken)
        if (cleanClientId.isEmpty() || cleanRefresh.isEmpty()) {
            return Result.failure(IllegalStateException("缺少 refresh_token 或 Client ID，无法自动续期 GitHub 登录"))
        }
        val formBody = "client_id=${URLEncoder.encode(cleanClientId, "UTF-8")}" +
            "&grant_type=refresh_token" +
            "&refresh_token=${URLEncoder.encode(cleanRefresh, "UTF-8")}"
        val rep = httpRequest(
            urlStr = "https://github.com/login/oauth/access_token",
            method = "POST",
            headers = mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/x-www-form-urlencoded",
                "User-Agent" to "CloudStreamSourceForge-Native",
            ),
            body = formBody,
            useProxy = useProxy,
        )
        val data = try { JSONObject(rep.body) } catch (_: Throwable) { JSONObject() }
        val accessToken = data.optString("access_token", "").trim()
        if (rep.code !in 200..299 || accessToken.isEmpty()) {
            val errCode = data.optString("error", "")
            val errDesc = data.optString("error_description", "")
            val msg = when {
                errCode == "bad_refresh_token" || errCode == "invalid_grant" || rep.code == 401 ->
                    "GitHub 续期凭证已失效，请重新获取 8 位授权码或改用 PAT"
                errDesc.isNotBlank() -> "自动续期失败：$errDesc"
                errCode.isNotBlank() -> "自动续期失败：$errCode"
                else -> "自动续期 GitHub 登录失败 (HTTP ${rep.code})"
            }
            return Result.failure(IllegalStateException(msg))
        }
        val nextRefresh = data.optString("refresh_token", "").trim().ifBlank { cleanRefresh }
        val expiresIn = data.optInt("expires_in", 0)
        val user = verifyGitHubToken(accessToken, useProxy).getOrElse {
            return Result.failure(it)
        }
        return Result.success(
            NativeDeviceFlowPollResult.Authorized(
                accessToken = accessToken,
                refreshToken = nextRefresh,
                expiresInSec = expiresIn,
                user = user,
            )
        )
    }

    /**
     * Proactively exchanges `refresh_token` if the saved OAuth access token is expiring soon
     * (within 5 minutes) or when `forceRefresh == true` after an HTTP 401.
     * Persists the renewed token into BOTH `PREFS_GH_DIRECT` and `PREFS_META`.
     */
    fun ensureFreshSessionToken(
        context: Context,
        rawToken: String,
        useProxy: Boolean,
        forceRefresh: Boolean = false,
    ): String {
        val sess = loadSavedSession(context)
        val savedTok = normalizeGitHubToken(sess["token"].orEmpty())
        val requestedTok = normalizeGitHubToken(rawToken).ifBlank { savedTok }
        val refreshTok = sess["refreshToken"].orEmpty().trim()
        val clientId = sess["clientId"].orEmpty().trim()

        // Do not override a manually entered different PAT with an old OAuth refresh token
        if (refreshTok.isEmpty() || clientId.isEmpty()) return requestedTok
        if (savedTok.isNotEmpty() && requestedTok != savedTok) return requestedTok

        val needsRefresh = forceRefresh || isSessionTokenExpiringSoon(context)
        if (!needsRefresh) return requestedTok

        val renewed = refreshGitHubAccessToken(clientId, refreshTok, useProxy).getOrNull() ?: return requestedTok
        saveSession(
            context = context,
            clientId = clientId,
            token = renewed.accessToken,
            refreshToken = renewed.refreshToken,
            expiresInSec = renewed.expiresInSec,
            userLogin = renewed.user.login,
            userName = renewed.user.name,
        )
        val syncCfg = NativeStore.getGitHubSyncConfig(context)
        val slug = syncCfg.repoSlug.ifBlank { "${renewed.user.login}/cloudstream-forge-cloud-sync" }
        NativeStore.saveGitHubSyncConfig(
            context = context,
            rawToken = renewed.accessToken,
            rawRepoSlug = slug,
            rawBranch = syncCfg.branch.ifBlank { "main" },
        )
        return renewed.accessToken
    }

    private fun safeFolderName(raw: String, fallbackIdx: Int): String {
        val parts = raw.replace(Regex("[^A-Za-z0-9]+"), " ").trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val camel = parts.joinToString("") { p -> p.replaceFirstChar { it.uppercase(Locale.US) } }
        val base = camel.ifBlank { "Site$fallbackIdx" }
        return if (base.first().isDigit()) "S$base" else base
    }

    private fun fetchRemotePluginsVersions(token: String, owner: String, repoName: String, branch: String, useProxy: Boolean): Map<String, Int> {
        val out = HashMap<String, Int>()
        val hdrs = githubHeaders(token)
        for (ref in linkedSetOf("builds", branch)) {
            val rep = httpRequest(
                "https://api.github.com/repos/${URLEncoder.encode(owner, "UTF-8")}/${URLEncoder.encode(repoName, "UTF-8")}/contents/plugins.json?ref=${URLEncoder.encode(ref, "UTF-8")}",
                "GET",
                hdrs,
                useProxy = useProxy,
            )
            if (rep.code !in 200..299) continue
            try {
                val b64 = JSONObject(rep.body).optString("content", "").replace(Regex("\\s+"), "")
                if (b64.isEmpty()) continue
                val arr = JSONArray(String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8))
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val internal = obj.optString("internalName", "").trim()
                    val v = obj.optInt("version", 0)
                    if (internal.isNotEmpty() && v > (out[internal] ?: 0)) out[internal] = v
                }
            } catch (_: Throwable) {}
        }
        return out
    }

    private fun fetchRemoteModuleHashes(token: String, owner: String, repoName: String, ref: String, useProxy: Boolean): Pair<String, Map<String, String>>? {
        val rep = httpRequest(
            "https://api.github.com/repos/${URLEncoder.encode(owner, "UTF-8")}/${URLEncoder.encode(repoName, "UTF-8")}/contents/module-hashes.json?ref=${URLEncoder.encode(ref, "UTF-8")}",
            "GET",
            githubHeaders(token),
            useProxy = useProxy,
        )
        if (rep.code !in 200..299) return null
        return try {
            val b64 = JSONObject(rep.body).optString("content", "").replace(Regex("\\s+"), "")
            val json = JSONObject(String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8))
            val syncHash = json.optString("syncHash", "")
            val modsObj = json.optJSONObject("modules") ?: JSONObject()
            val map = HashMap<String, String>()
            val keys = modsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = modsObj.optString(k, "")
            }
            syncHash to map
        } catch (_: Throwable) {
            null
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
        onProgress: (Int, Int, String) -> Unit,
    ): String {
        val hdrs = githubHeaders(token)
        val jsonHdrs = hdrs + ("Content-Type" to "application/json; charset=utf-8")
        val baseApi = "https://api.github.com/repos/${URLEncoder.encode(owner, "UTF-8")}/${URLEncoder.encode(repoName, "UTF-8")}"

        val refRep = httpRequest("$baseApi/git/ref/heads/${URLEncoder.encode(branch, "UTF-8")}", "GET", hdrs, useProxy = useProxy)
        if (refRep.code !in 200..299) return "failed"
        val headSha = JSONObject(refRep.body).optJSONObject("object")?.optString("sha", "").orEmpty()
        if (headSha.isEmpty()) return "failed"

        val cmtRep = httpRequest("$baseApi/git/commits/$headSha", "GET", hdrs, useProxy = useProxy)
        if (cmtRep.code !in 200..299) return "failed"
        val baseTreeSha = JSONObject(cmtRep.body).optJSONObject("tree")?.optString("sha", "").orEmpty()
        if (baseTreeSha.isEmpty()) return "failed"

        onProgress(max(1, (files.size * 0.4).toInt()), files.size, "打包单次原子提交树...")
        val treeArr = JSONArray()
        for ((p, content) in files) {
            treeArr.put(
                JSONObject().apply {
                    put("path", p)
                    put("mode", "100644")
                    put("type", "blob")
                    put("content", content)
                }
            )
        }
        val treePayload = JSONObject().apply {
            put("base_tree", baseTreeSha)
            put("tree", treeArr)
        }.toString()
        val treeRep = httpRequest("$baseApi/git/trees", "POST", jsonHdrs, treePayload, useProxy = useProxy, timeoutMs = 25000)
        if (treeRep.code !in 200..299) return "failed"
        val newTreeSha = JSONObject(treeRep.body).optString("sha", "")
        if (newTreeSha.isEmpty()) return "failed"
        if (newTreeSha == baseTreeSha) return "unchanged"

        onProgress(max(1, (files.size * 0.75).toInt()), files.size, "创建 Git 原子提交...")
        val newCmtPayload = JSONObject().apply {
            put("message", message)
            put("tree", newTreeSha)
            put("parents", JSONArray().put(headSha))
        }.toString()
        val newCmtRep = httpRequest("$baseApi/git/commits", "POST", jsonHdrs, newCmtPayload, useProxy = useProxy)
        if (newCmtRep.code !in 200..299) return "failed"
        val newCmtSha = JSONObject(newCmtRep.body).optString("sha", "")
        if (newCmtSha.isEmpty()) return "failed"

        val patchRep = httpRequest(
            "$baseApi/git/refs/heads/${URLEncoder.encode(branch, "UTF-8")}",
            "PATCH",
            jsonHdrs,
            JSONObject().apply { put("sha", newCmtSha); put("force", false) }.toString(),
            useProxy = useProxy,
        )
        return if (patchRep.code in 200..299) "committed" else "failed"
    }

    fun syncToGitHubDirect(
        context: Context,
        rawToken: String,
        rawOwner: String,
        rawRepoName: String,
        workspace: NativeWorkspaceItem,
        includeKotlinProviders: Boolean,
        useProxy: Boolean,
        onProgress: (Int, Int, String) -> Unit = { _, _, _ -> },
    ): NativeGitHubPublishOutput {
        val token = normalizeGitHubToken(rawToken)
        if (token.isEmpty()) return NativeGitHubPublishOutput(ok = false, message = "请先登录或输入 GitHub 访问令牌")
        val (okRepo, repoOrErr) = validateRepoName(rawRepoName)
        if (!okRepo) return NativeGitHubPublishOutput(ok = false, message = repoOrErr)
        val repoName = repoOrErr

        val enabledSites = workspace.sites.filter { it.enabled }
        if (enabledSites.isEmpty()) {
            return NativeGitHubPublishOutput(ok = false, message = "当前仓库没有已启用的站点，请先启用至少 1 个站点")
        }

        val owner = rawOwner.trim().ifBlank {
            verifyGitHubToken(token, useProxy).getOrElse {
                return NativeGitHubPublishOutput(ok = false, message = it.message ?: "验证 GitHub 用户失败")
            }.login
        }

        val hdrs = githubHeaders(token)
        val jsonHdrs = hdrs + ("Content-Type" to "application/json; charset=utf-8")
        val baseRepoApi = "https://api.github.com/repos/${URLEncoder.encode(owner, "UTF-8")}/${URLEncoder.encode(repoName, "UTF-8")}"

        var branch = "main"
        var createdNewRepo = false
        val checkRep = httpRequest(baseRepoApi, "GET", hdrs, useProxy = useProxy)
        when (checkRep.code) {
            401 -> return NativeGitHubPublishOutput(ok = false, message = "GitHub 令牌已失效，请重新授权")
            in 200..299 -> {
                val obj = JSONObject(checkRep.body)
                if (obj.optBoolean("private", false)) {
                    return NativeGitHubPublishOutput(ok = false, message = "仓库 $repoName 为私有仓库，CloudStream 无法读取私有库，请更换仓库名")
                }
                branch = obj.optString("default_branch", "main").ifBlank { "main" }
            }
            404 -> {
                val createBody = JSONObject().apply {
                    put("name", repoName)
                    put("description", workspace.config.optString("description", "CloudStream custom video source repository"))
                    put("private", false)
                    put("auto_init", true)
                }.toString()
                val crRep = httpRequest("https://api.github.com/user/repos", "POST", jsonHdrs, createBody, useProxy = useProxy)
                if (crRep.code !in 200..299) {
                    return NativeGitHubPublishOutput(ok = false, message = "自动创建公开仓库失败 (HTTP ${crRep.code})：请确认令牌勾选 repo 权限")
                }
                branch = JSONObject(crRep.body).optString("default_branch", "main").ifBlank { "main" }
                createdNewRepo = true
                for (attempt in 0 until 6) {
                    val bRep = httpRequest("$baseRepoApi/branches/${URLEncoder.encode(branch, "UTF-8")}", "GET", hdrs, useProxy = useProxy)
                    if (bRep.code in 200..299) break
                    try { Thread.sleep(600L) } catch (_: Throwable) {}
                }
            }
            else -> return NativeGitHubPublishOutput(ok = false, message = "检查仓库失败 (HTTP ${checkRep.code})")
        }

        val repoUrl = "https://github.com/$owner/$repoName"
        val actionsUrl = "$repoUrl/actions"
        val rawBaseUrl = "https://raw.githubusercontent.com/$owner/$repoName/$branch"
        val buildsRawUrl = "https://raw.githubusercontent.com/$owner/$repoName/builds"
        val targetBase = if (includeKotlinProviders) buildsRawUrl else rawBaseUrl
        val repoJsonUrl = "$rawBaseUrl/repo.json"
        val pluginsJsonUrl = "$targetBase/plugins.json"
        val sourcesJsonUrl = "$rawBaseUrl/sources.json"
        val deepLink = "cloudstreamrepo://$repoJsonUrl"

        val existingVersions = if (createdNewRepo) emptyMap() else fetchRemotePluginsVersions(token, owner, repoName, branch, useProxy)
        val existingMainHashes = if (!createdNewRepo && includeKotlinProviders) fetchRemoteModuleHashes(token, owner, repoName, branch, useProxy) else null

        val rootBuildGradle = NativeWorkflowTemplates.generateRootBuildGradle()
        val gradleProperties = NativeWorkflowTemplates.generateGradleProperties()
        val rootHash = sha256Hex("$rootBuildGradle\n---\n$gradleProperties")

        val usedNames = HashSet<String>()
        val changedModules = ArrayList<String>()
        val unchangedModules = ArrayList<String>()
        val moduleHashJson = JSONObject()
        val files = ArrayList<Pair<String, String>>()

        val author = workspace.config.optString("author", owner).let {
            if (it.isBlank() || it == "StreamForge" || it == "CloudStreamForge") owner else it
        }
        val repoJsonObj = JSONObject().apply {
            put("name", workspace.config.optString("name", workspace.label).ifBlank { workspace.label })
            put("description", workspace.config.optString("description", "通过云流源工坊自动提取并生成的自定义视频站点仓库"))
            put("manifestVersion", 1)
            put("pluginLists", JSONArray().put(pluginsJsonUrl))
        }
        val pluginsArr = JSONArray()
        val moduleFolders = ArrayList<String>()
        val moduleEntries = ArrayList<Pair<String, String>>()

        enabledSites.forEachIndexed { idx, site ->
            var folder = safeFolderName(site.rawJson.optString("internalName", site.name), idx + 1)
            var suffix = 2
            while (!usedNames.add(folder)) {
                folder = "${folder}$suffix"
                suffix++
            }
            moduleFolders.add(folder)

            val manifest = NativeWorkflowTemplates.generateProviderManifest()
            val ktProvider = NativeStore.buildCloudStreamKotlinProvider(workspace, site)
                .replace(Regex("^package\\s+[^\\n]+", RegexOption.MULTILINE), "package com.cloudstream.custom.${folder.lowercase(Locale.US)}")
                .replace(Regex("\\bclass\\s+[A-Za-z0-9_]+Provider\\b"), "class ${folder}Provider")
            val ktPlugin = NativeWorkflowTemplates.generateKotlinPluginEntry(folder, folder)
            val normBuildGradle = NativeWorkflowTemplates.generateProviderBuildGradle(site, author)
                .replace(Regex("^version\\s*=\\s*\\d+", RegexOption.MULTILINE), "version = 0")
            val mHash = sha256Hex("$manifest\n===\n$ktProvider\n===\n$ktPlugin\n===\n$normBuildGradle")
            moduleHashJson.put(folder, mHash)

            val prevVer = existingVersions[folder] ?: 0
            val baseVer = site.rawJson.optInt("version", 1).coerceAtLeast(1)
            val prevHash = existingMainHashes?.second?.get(folder)
            val unchanged = includeKotlinProviders && prevVer > 0 && prevHash == mHash
            val nextVer = if (unchanged) max(baseVer, prevVer) else if (prevVer > 0) max(baseVer, prevVer + 1) else baseVer
            if (unchanged) unchangedModules.add(folder) else changedModules.add(folder)

            pluginsArr.put(
                JSONObject().apply {
                    put("name", site.name)
                    put("internalName", folder)
                    put("url", "$targetBase/$folder.cs3")
                    put("version", nextVer)
                    put("status", 1)
                    put("language", site.rawJson.optString("language", "zh").ifBlank { "zh" })
                    put("authors", JSONArray().put(author))
                }
            )

            if (includeKotlinProviders) {
                val pkgSlug = folder.lowercase(Locale.US)
                val finalSiteJson = JSONObject(site.rawJson.toString()).put("version", nextVer)
                val finalSite = site.copy(rawJson = finalSiteJson)
                val finalBuildGradle = NativeWorkflowTemplates.generateProviderBuildGradle(finalSite, author)
                moduleEntries.add("$folder/build.gradle.kts" to finalBuildGradle)
                moduleEntries.add("$folder/src/main/AndroidManifest.xml" to manifest)
                moduleEntries.add("$folder/src/main/kotlin/com/cloudstream/custom/$pkgSlug/${folder}.kt" to ktProvider)
                moduleEntries.add("$folder/src/main/kotlin/com/cloudstream/custom/$pkgSlug/${folder}Plugin.kt" to ktPlugin)
            }
        }

        val syncHashInput = repoJsonObj.toString() + "|" + moduleHashJson.toString() + "|" + includeKotlinProviders
        val syncHash = sha256Hex(syncHashInput)

        val nowMs = System.currentTimeMillis()
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val nowIso = isoFmt.format(Date(nowMs))

        if (!createdNewRepo && includeKotlinProviders && existingMainHashes?.first == syncHash) {
            onProgress(1, 1, "远端内容与本地完全一致，已跳过重复提交")
            return NativeGitHubPublishOutput(
                ok = true,
                owner = owner,
                repoName = repoName,
                branch = branch,
                skippedNoChanges = true,
                repoUrl = repoUrl,
                actionsUrl = actionsUrl,
                repoJsonUrl = repoJsonUrl,
                pluginsJsonUrl = pluginsJsonUrl,
                sourcesJsonUrl = sourcesJsonUrl,
                deepLink = deepLink,
                unchangedModules = unchangedModules,
                syncedAtIso = nowIso,
                syncedAtMs = nowMs,
                message = "内容与上次同步一致，已跳过重复提交",
            )
        }

        val readme = buildString {
            append("# ${repoJsonObj.optString("name")}\n\n${repoJsonObj.optString("description")}\n\n")
            append("## CloudStream 导入地址\n")
            append("- **repo.json**: `$repoJsonUrl`\n")
            append("- **一键深链**: `$deepLink`\n")
            append("- **Actions 编译**: $actionsUrl\n\n")
            append("## 站点列表 (${enabledSites.size})\n")
            enabledSites.forEach { s -> append("- ${s.name} — ${s.baseUrl}\n") }
        }

        files.add("repo.json" to repoJsonObj.toString(2) + "\n")
        files.add("plugins.json" to pluginsArr.toString(2) + "\n")
        files.add("sources.json" to NativeStore.buildSourcesJson(workspace) + "\n")
        files.add("README.md" to readme)

        if (includeKotlinProviders) {
            val mhWrapper = JSONObject().apply {
                put("schemaVersion", 1)
                put("rootHash", rootHash)
                put("modules", moduleHashJson)
                put("syncHash", syncHash)
            }.toString(2) + "\n"
            files.add("module-hashes.json" to mhWrapper)
            files.add("settings.gradle.kts" to NativeWorkflowTemplates.generateRootSettingsGradle(moduleFolders))
            files.add("build.gradle.kts" to rootBuildGradle)
            files.add("gradle.properties" to gradleProperties)
            files.add(".github/workflows/build.yml" to NativeWorkflowTemplates.generateCs3BuildWorkflowYaml())
            files.addAll(moduleEntries)
        }

        val commitMsg = "Sync ${enabledSites.size} CloudStream provider(s) via CloudStream Source Forge ($nowIso)"
        val atomicRes = commitFilesAtomically(token, owner, repoName, branch, files, commitMsg, useProxy, onProgress)
        if (atomicRes == "unchanged") {
            return NativeGitHubPublishOutput(
                ok = true,
                owner = owner,
                repoName = repoName,
                branch = branch,
                skippedNoChanges = true,
                repoUrl = repoUrl,
                actionsUrl = actionsUrl,
                repoJsonUrl = repoJsonUrl,
                pluginsJsonUrl = pluginsJsonUrl,
                sourcesJsonUrl = sourcesJsonUrl,
                deepLink = deepLink,
                unchangedModules = unchangedModules,
                syncedAtIso = nowIso,
                syncedAtMs = nowMs,
                message = "文件树未变化，已跳过重复提交",
            )
        }

        if (atomicRes != "committed") {
            // Sequential fallback via Contents API
            files.forEachIndexed { idx, (path, content) ->
                onProgress(idx + 1, files.size, path)
                val encodedPath = path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8") }
                val endpoint = "$baseRepoApi/contents/$encodedPath"
                val curGet = httpRequest("$endpoint?ref=${URLEncoder.encode(branch, "UTF-8")}", "GET", hdrs, useProxy = useProxy)
                val sha = if (curGet.code in 200..299) JSONObject(curGet.body).optString("sha", "") else ""
                val putPayload = JSONObject().apply {
                    put("message", "Sync $path ($nowIso)")
                    put("content", Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                    put("branch", branch)
                    if (sha.isNotEmpty()) put("sha", sha)
                }.toString()
                val putRep = httpRequest(endpoint, "PUT", jsonHdrs, putPayload, useProxy = useProxy)
                if (putRep.code !in 200..299) {
                    return NativeGitHubPublishOutput(
                        ok = false,
                        message = "写入 $path 失败 (HTTP ${putRep.code})${if (putRep.code == 403 && path.startsWith(".github/workflows/")) "（请确认令牌勾选 workflow 权限）" else ""}",
                    )
                }
            }
        }

        saveSession(context, token = token, userLogin = owner, repoName = repoName)
        NativeStore.saveGitHubSyncConfig(context, token, "$owner/$repoName", branch)
        return NativeGitHubPublishOutput(
            ok = true,
            owner = owner,
            repoName = repoName,
            branch = branch,
            createdNewRepo = createdNewRepo,
            repoUrl = repoUrl,
            actionsUrl = actionsUrl,
            repoJsonUrl = repoJsonUrl,
            pluginsJsonUrl = pluginsJsonUrl,
            sourcesJsonUrl = sourcesJsonUrl,
            deepLink = deepLink,
            syncedFileCount = files.size,
            changedModules = changedModules,
            unchangedModules = unchangedModules,
            syncedAtIso = nowIso,
            syncedAtMs = nowMs,
            message = "已原子提交 ${files.size} 个文件到 $owner/$repoName ($branch)",
        )
    }

    private fun parseIsoTimeMs(iso: String): Long {
        if (iso.isBlank()) return 0L
        return try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.parse(iso.replace(Regex("\\.\\d+"), ""))?.time ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    fun fetchGitHubBuildStatus(owner: String, repoName: String, token: String, useProxy: Boolean): NativeGitHubBuildStatus {
        val hdrs = githubHeaders(token)
        val baseRepoApi = "https://api.github.com/repos/${URLEncoder.encode(owner, "UTF-8")}/${URLEncoder.encode(repoName, "UTF-8")}"
        var wfRep = httpRequest("$baseRepoApi/actions/workflows/build.yml/runs?per_page=3", "GET", hdrs, useProxy = useProxy)
        if (wfRep.code == 404) {
            wfRep = httpRequest("$baseRepoApi/actions/runs?per_page=5", "GET", hdrs, useProxy = useProxy)
        }
        if (wfRep.code !in 200..299) {
            return NativeGitHubBuildStatus(found = false, error = "查询编译状态失败 (HTTP ${wfRep.code})")
        }
        val arr = try { JSONObject(wfRep.body).optJSONArray("workflow_runs") } catch (_: Throwable) { null }
        val latest = arr?.optJSONObject(0) ?: return NativeGitHubBuildStatus(found = false)
        val runId = latest.optLong("id", 0L)
        if (runId <= 0L) return NativeGitHubBuildStatus(found = false)

        val rawStatus = latest.optString("status", "").lowercase(Locale.US)
        val normStatus = when (rawStatus) {
            "completed" -> "completed"
            "in_progress" -> "in_progress"
            else -> "queued"
        }
        val conclusion = latest.optString("conclusion", "").let { if (it == "null") "" else it }
        val createdIso = latest.optString("created_at", "")
        val createdMs = parseIsoTimeMs(createdIso)
        val startedMs = parseIsoTimeMs(latest.optString("run_started_at", ""))
        val updatedMs = parseIsoTimeMs(latest.optString("updated_at", ""))
        val startRef = if (startedMs > 0L) startedMs else createdMs
        val endRef = if (normStatus == "completed" && updatedMs > 0L) updatedMs else System.currentTimeMillis()
        val durationSec = if (startRef > 0L) max(0, ((endRef - startRef) / 1000L).toInt()) else null

        var stepName = ""
        if (normStatus == "in_progress" || conclusion == "failure") {
            try {
                val jobsRep = httpRequest("$baseRepoApi/actions/runs/$runId/jobs?per_page=1", "GET", hdrs, useProxy = useProxy)
                if (jobsRep.code in 200..299) {
                    val steps = JSONObject(jobsRep.body).optJSONArray("jobs")?.optJSONObject(0)?.optJSONArray("steps")
                    if (steps != null) {
                        for (i in 0 until steps.length()) {
                            val st = steps.optJSONObject(i) ?: continue
                            if (conclusion == "failure" && st.optString("conclusion") == "failure") {
                                stepName = st.optString("name", "")
                                break
                            }
                            if (normStatus == "in_progress" && st.optString("status") == "in_progress") {
                                stepName = st.optString("name", "")
                                break
                            }
                        }
                    }
                }
            } catch (_: Throwable) {}
        }

        val commitMsg = latest.optJSONObject("head_commit")?.optString("message", "").orEmpty().lineSequence().firstOrNull().orEmpty()
        return NativeGitHubBuildStatus(
            found = true,
            runId = runId,
            runNumber = latest.optInt("run_number", 0),
            status = normStatus,
            conclusion = conclusion,
            htmlUrl = latest.optString("html_url", ""),
            createdAtIso = createdIso,
            createdAtMs = createdMs,
            startedAtMs = startedMs,
            updatedAtMs = updatedMs,
            durationSec = durationSec,
            stepName = stepName,
            commitMessage = commitMsg,
        )
    }
}

// =============================================================================
// ITEM 3: Manual Extractor Lab Engine (Sample Fixtures, cURL, Bookmarklet, Sandbox HTML Preview)
// =============================================================================

data class NativeSampleFixture(
    val url: String,
    val label: String,
    val html: String,
    val detailHtml: String,
)

data class NativeParsedCurl(
    val url: String,
    val referer: String,
    val userAgent: String,
    val cookie: String,
)

data class NativeManualExtractOutcome(
    val ok: Boolean,
    val snapshot: NativeAppSnapshot? = null,
    val siteName: String = "",
    val matchedCardCount: Int = 0,
    val detectedCms: String = "",
    val strategy: String = "",
    val warning: String = "",
    val error: String = "",
    val updatedSourceText: String? = null,
)

object NativeManualExtractorLabEngine {
    const val COPY_SOURCE_BOOKMARKLET =
        "javascript:(function(){var h=document.documentElement.outerHTML;if(navigator.clipboard&&navigator.clipboard.writeText){navigator.clipboard.writeText(h).then(function(){alert('已复制当前网页完整源码，请切回云流源工坊粘贴');}).catch(function(){prompt('请全选复制网页源码：',h);});}else{prompt('请全选复制网页源码：',h);}})();"

    val SAMPLE_FIXTURES: List<NativeSampleFixture> = listOf(
        NativeSampleFixture(
            url = "https://cinehub-demo.example.org",
            label = "星辰影院 (MacCMS 影视站示例)",
            html = """
<!doctype html>
<html lang="zh-CN">
<head>
  <title>星辰影院 - 在线高清电影与热播剧集</title>
  <meta property="og:site_name" content="星辰影院" />
  <meta name="description" content="聚合院线电影、国产剧集、日韩剧与热门动漫的免费高清影院示例站点。" />
</head>
<body>
  <header>
    <nav class="head-nav">
      <a href="/">首页</a>
      <a href="/vodtype/1.html">电影</a>
      <a href="/vodtype/2.html">电视剧</a>
      <a href="/vodtype/4.html">动漫</a>
    </nav>
    <form action="/index.php/vod/search.html" method="get">
      <input type="search" name="wd" placeholder="搜索电影或剧集" />
    </form>
  </header>
  <main>
    <div class="module-items">
      <div class="module-item"><a href="/voddetail/1042.html" title="深海回响"><img data-original="https://cinehub-demo.example.org/posters/deep-echo.jpg" alt="深海回响" /><div class="module-item-note">HD中字</div><div class="module-poster-item-title">深海回响</div></a></div>
      <div class="module-item"><a href="/voddetail/1043.html" title="长安夜行录"><img data-original="https://cinehub-demo.example.org/posters/changan.jpg" alt="长安夜行录" /><div class="module-item-note">更新至24集</div><div class="module-poster-item-title">长安夜行录</div></a></div>
      <div class="module-item"><a href="/voddetail/1044.html" title="北纬三十度"><img data-original="https://cinehub-demo.example.org/posters/lat30.jpg" alt="北纬三十度" /><div class="module-item-note">全8集</div><div class="module-poster-item-title">北纬三十度</div></a></div>
      <div class="module-item"><a href="/voddetail/1045.html" title="银翼列车 2049"><img data-original="https://cinehub-demo.example.org/posters/silver-train.jpg" alt="银翼列车 2049" /><div class="module-item-note">4K修复</div><div class="module-poster-item-title">银翼列车 2049</div></a></div>
    </div>
  </main>
  <script>var player_aaaa={"flag":"play","url":"https://cdn.cinehub-demo.example.org/hls/1042/index.m3u8"};</script>
</body>
</html>
""".trimIndent(),
            detailHtml = """<div class="module-play-list"><a class="module-play-list-link" href="/vodplay/1042-1-1.html">第01集</a><a class="module-play-list-link" href="/vodplay/1042-1-2.html">第02集</a></div>""",
        ),
        NativeSampleFixture(
            url = "https://anipulse-demo.example.org",
            label = "番剧次元社 (动漫番剧站示例)",
            html = """
<!doctype html>
<html lang="zh-CN">
<head>
  <title>番剧次元社 - 新番连载与剧场版动漫</title>
  <meta property="og:site_name" content="番剧次元社" />
</head>
<body>
  <header><form action="/search" method="get"><input type="search" name="keyword" placeholder="搜索番剧名称" /></form></header>
  <main>
    <section class="anime-grid">
      <div class="anime-card"><a href="/anime/wind-chronicle" title="风之编年史"><img data-src="https://anipulse-demo.example.org/covers/wind.jpg" alt="风之编年史" /><span class="ep-badge">第12话</span><h3 class="anime-title">风之编年史</h3></a></div>
      <div class="anime-card"><a href="/anime/star-alchemist" title="星轨炼金师"><img data-src="https://anipulse-demo.example.org/covers/star.jpg" alt="星轨炼金师" /><span class="ep-badge">完结</span><h3 class="anime-title">星轨炼金师</h3></a></div>
      <div class="anime-card"><a href="/anime/cyber-harbor" title="霓虹港湾物语"><img data-src="https://anipulse-demo.example.org/covers/harbor.jpg" alt="霓虹港湾物语" /><span class="ep-badge">OVA</span><h3 class="anime-title">霓虹港湾物语</h3></a></div>
    </section>
  </main>
  <iframe src="https://embed.anipulse-cdn.example.org/player/9901"></iframe>
</body>
</html>
""".trimIndent(),
            detailHtml = """<div class="ep-list"><a href="/watch/wind-chronicle-1">第1话</a><a href="/watch/wind-chronicle-2">第2话</a></div>""",
        ),
        NativeSampleFixture(
            url = "https://nordicfilm-demo.example.org",
            label = "NordicFilm Archive (WordPress DooPlay 示例)",
            html = """
<!doctype html>
<html lang="en">
<head>
  <title>NordicFilm Archive - Independent Movies & Documentaries</title>
  <meta property="og:site_name" content="NordicFilm Archive" />
</head>
<body>
  <header><form action="/" method="get"><input type="search" name="s" placeholder="Search films..." /></form></header>
  <main class="items">
    <article class="item"><a href="/movies/winter-fjord/"><img data-src="https://nordicfilm-demo.example.org/img/fjord.jpg" alt="Winter Fjord" /><span class="quality">1080p</span></a><div class="data"><h3><a href="/movies/winter-fjord/">Winter Fjord</a></h3></div></article>
    <article class="item"><a href="/movies/northern-signal/"><img data-src="https://nordicfilm-demo.example.org/img/signal.jpg" alt="Northern Signal" /><span class="quality">4K</span></a><div class="data"><h3><a href="/movies/northern-signal/">Northern Signal</a></h3></div></article>
    <article class="item"><a href="/tvshows/oslo-harbor/"><img data-src="https://nordicfilm-demo.example.org/img/oslo.jpg" alt="Oslo Harbor" /><span class="quality">S02E06</span></a><div class="data"><h3><a href="/tvshows/oslo-harbor/">Oslo Harbor</a></h3></div></article>
  </main>
  <video><source src="https://media.nordicfilm-demo.example.org/streams/winter-fjord.mp4" type="video/mp4" /></video>
</body>
</html>
""".trimIndent(),
            detailHtml = """<ul class="episodios"><li><a href="/episodes/oslo-harbor-1x1/">Episode 1</a></li></ul>""",
        ),
    )

    fun parseCurlCommand(raw: String): NativeParsedCurl? {
        val trimmed = raw.trim()
        if (!Regex("^curl\\s+", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) return null
        val urlMatch = Regex("['\"](https?://[^'\"]+)['\"]", RegexOption.IGNORE_CASE).find(trimmed)
            ?: Regex("\\s(https?://\\S+)", RegexOption.IGNORE_CASE).find(trimmed)
        val url = urlMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (url.isEmpty()) return null
        fun findHeader(name: String): String {
            val re = Regex("(?:-H|--header)\\s+['\"]$name\\s*:\\s*([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
            return re.find(trimmed)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        }
        return NativeParsedCurl(
            url = url,
            referer = findHeader("referer"),
            userAgent = findHeader("user-agent"),
            cookie = findHeader("cookie"),
        )
    }

    fun isAntiBotChallengeHtml(html: String): Boolean {
        val low = html.lowercase(Locale.US)
        return low.contains("cf-chl-") ||
            low.contains("just a moment") ||
            low.contains("checking your browser") ||
            (low.contains("cloudflare") && (low.contains("challenge") || low.contains("turnstile"))) ||
            low.contains("_tspd_")
    }

    fun buildSanitizedPreviewHtml(
        rawHtml: String,
        baseUrl: String,
        mobileProfile: Boolean = true,
        antiBotBanner: Boolean = false,
    ): String {
        var html = rawHtml.trim()
        if (html.isEmpty()) return "<html><body><p>暂无 HTML 内容</p></body></html>"
        // Strip X-Frame-Options and CSP meta tags
        html = html.replace(
            Regex("<meta[^>]+http-equiv\\s*=\\s*['\"]?(?:X-Frame-Options|Content-Security-Policy)['\"]?[^>]*>", RegexOption.IGNORE_CASE),
            "",
        )
        // Remove target="_blank" from <base>
        html = html.replace(
            Regex("(<base\\b[^>]*?)target\\s*=\\s*['\"][^'\"]*['\"]([^>]*>)", RegexOption.IGNORE_CASE),
            "$1$2",
        )
        val escapedBase = baseUrl.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
        val injectHead = buildString {
            if (!html.contains("<base", ignoreCase = true) && escapedBase.isNotEmpty()) {
                append("<base href=\"$escapedBase\" />")
            }
            if (!html.contains("name=\"viewport\"", ignoreCase = true)) {
                append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, maximum-scale=5.0\" />")
            }
            if (mobileProfile) {
                append("<style>html,body{max-width:100%!important;overflow-x:hidden!important;}img,video,iframe{max-width:100%!important;height:auto;}</style>")
            }
        }
        val bridgeJs = """
<script>(function(){
  document.addEventListener('click',function(ev){
    var a=ev.target&&ev.target.closest?ev.target.closest('a[href]'):null;
    if(!a)return;
    var h=a.getAttribute('href')||'';
    if(!h||h.charAt(0)==='#'||/^javascript:/i.test(h))return;
    try{var u=new URL(h,document.baseURI).href;if(window.StreamForgePreview){ev.preventDefault();window.StreamForgePreview.onNavigate(u);}}catch(e){}
  },true);
})();</script>
""".trimIndent()
        val bannerHtml = if (antiBotBanner || isAntiBotChallengeHtml(html)) {
            "<div style=\"position:sticky;top:0;z-index:99999;background:#fef3c7;color:#92400e;border-bottom:1px solid #fcd34d;padding:10px 14px;font-family:system-ui,sans-serif;font-size:12px;\">检测到人机验证特征（Cloudflare/F5）。请点击「内置浏览器过验证」完成放行或提取渲染 DOM。</div>"
        } else ""

        html = if (html.contains("<head", ignoreCase = true)) {
            html.replaceFirst(Regex("<head[^>]*>", RegexOption.IGNORE_CASE), "$0$injectHead")
        } else {
            "<head>$injectHead</head>$html"
        }
        html = if (html.contains("<body", ignoreCase = true)) {
            html.replaceFirst(Regex("<body[^>]*>", RegexOption.IGNORE_CASE), "$0$bannerHtml")
        } else {
            "$bannerHtml$html"
        }
        return if (html.contains("</body>", ignoreCase = true)) {
            html.replaceFirst(Regex("</body>", RegexOption.IGNORE_CASE), "$bridgeJs</body>")
        } else {
            html + bridgeJs
        }
    }

    fun extractAndAddSiteFromContent(
        context: Context,
        workspaceId: String,
        rawUrl: String,
        rawContent: String,
        customCookie: String = "",
        customUa: String = "",
        customReferer: String = "",
        useProxy: Boolean = false,
    ): NativeManualExtractOutcome {
        val trimmed = rawContent.trim()
        if (trimmed.isEmpty()) {
            return NativeManualExtractOutcome(ok = false, error = "请粘贴网页 HTML、JSON API 响应或 cURL 命令")
        }

        // 1. Handle pasted cURL
        val parsedCurl = parseCurlCommand(trimmed)
        if (parsedCurl != null) {
            val effCookie = parsedCurl.cookie.ifBlank { customCookie }
            val effUa = parsedCurl.userAgent.ifBlank { customUa }
            val effRef = parsedCurl.referer.ifBlank { customReferer }
            val fetched = NativeKeystoreAndBrainEngine.fetchSiteHtmlForDebug(
                site = NativeSiteItem(
                    id = "curl-probe",
                    name = "cURLProbe",
                    baseUrl = parsedCurl.url,
                    host = try { URL(parsedCurl.url).host } catch (_: Throwable) { "" },
                    enabled = true,
                    useProxy = useProxy,
                    ruleCount = 0,
                    playableVerified = false,
                    summaryLine = "",
                    searchBlob = "",
                    rawJson = JSONObject().apply {
                        if (effCookie.isNotBlank()) put("cookie", effCookie)
                        if (effUa.isNotBlank()) put("userAgent", effUa)
                        if (effRef.isNotBlank()) put("referer", effRef)
                    },
                ),
                targetUrl = parsedCurl.url,
            )
            if (!fetched.ok || fetched.html.isBlank()) {
                return NativeManualExtractOutcome(ok = false, error = fetched.error.ifBlank { "使用 cURL 请求目标地址失败 (HTTP ${fetched.statusCode})" })
            }
            val nested = extractAndAddSiteFromContent(
                context = context,
                workspaceId = workspaceId,
                rawUrl = fetched.finalUrl.ifBlank { parsedCurl.url },
                rawContent = fetched.html,
                customCookie = effCookie,
                customUa = effUa,
                customReferer = effRef,
                useProxy = useProxy,
            )
            return nested.copy(
                strategy = "cURL 自动解析 + ${nested.strategy}",
                updatedSourceText = fetched.html,
                warning = if (fetched.challengeDetected) "目标仍返回人机验证页，已保留源码" else nested.warning,
            )
        }

        val effectiveUrl = rawUrl.trim().let { u ->
            if (u.startsWith("http://", true) || u.startsWith("https://", true)) u else if (u.isNotEmpty()) "https://$u" else ""
        }
        val parsedUri = try { URL(effectiveUrl) } catch (_: Throwable) { null }
        if (parsedUri == null || parsedUri.host.isNullOrBlank()) {
            return NativeManualExtractOutcome(ok = false, error = "请输入有效的对应网站 URL（例如 https://example.com）")
        }
        val origin = "${parsedUri.protocol}://${parsedUri.host}${if (parsedUri.port > 0 && parsedUri.port != parsedUri.defaultPort) ":${parsedUri.port}" else ""}"
        val host = parsedUri.host.removePrefix("www.")

        // 2. JSON API response
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val cardsCount = try {
                if (trimmed.startsWith("[")) JSONArray(trimmed).length()
                else {
                    val obj = JSONObject(trimmed)
                    obj.optJSONArray("list")?.length()
                        ?: obj.optJSONArray("data")?.length()
                        ?: obj.optJSONArray("results")?.length()
                        ?: obj.optJSONArray("items")?.length()
                        ?: 0
                }
            } catch (_: Throwable) {
                return NativeManualExtractOutcome(ok = false, error = "粘贴内容看似 JSON 但语法解析失败")
            }
            val apiPath = parsedUri.path + (parsedUri.query?.let { "?$it" } ?: "")
            val cmsApiUrl = if (apiPath.contains("api.php/provide/vod", true)) "$origin${parsedUri.path}" else ""
            val siteJson = JSONObject().apply {
                put("id", "manual_${System.currentTimeMillis()}_${abs(host.hashCode()) % 9999}")
                put("name", host)
                put("baseUrl", origin)
                put("url", origin)
                put("enabled", true)
                put("useProxy", useProxy)
                put("cmsType", if (cmsApiUrl.isNotBlank()) "MacCMS JSON API" else "JSON API 接口源")
                if (cmsApiUrl.isNotBlank()) put("cmsApiUrl", cmsApiUrl)
                put("searchTemplate", if (apiPath.contains("provide/vod", true)) "$cmsApiUrl?ac=detail&wd={query}" else "$origin/search?wd={query}")
                put("matchedCardCount", cardsCount)
                put("playableVerified", cardsCount > 0)
                if (customUa.isNotBlank()) put("userAgent", customUa)
                if (customReferer.isNotBlank()) put("referer", customReferer)
                put("selectors", JSONObject().put("listSelector", "json:list").put("detailSelector", "json:vod_play_url"))
            }
            val siteId = siteJson.optString("id")
            val parsedImport = NativeParsedRepoImport(
                sourceFormat = "json-list",
                label = host,
                category = "综合影视",
                githubRepoName = "",
                author = "ManualExtractor",
                description = "手动提取 JSON API 源",
                repositoryUrl = origin,
                baseRawUrl = origin,
                sites = listOf(
                    NativeImportedSitePreview(
                        id = siteId,
                        name = host,
                        mainUrl = origin,
                        enabled = true,
                        searchVerified = cardsCount > 0,
                        playbackVerified = cardsCount > 0,
                        cmsType = siteJson.optString("cmsType"),
                        rawJson = siteJson,
                    )
                ),
            )
            val res = NativeStore.applyImportedWorkspacePackage(
                context = context,
                imported = parsedImport,
                selectedSiteIds = setOf(siteId),
                mode = "merge",
                overrideLabel = "",
                overrideRepoName = "",
                markUseProxy = useProxy,
                targetWorkspaceId = workspaceId,
            )
            return res.fold(
                onSuccess = { (snap, _) ->
                    NativeManualExtractOutcome(
                        ok = true,
                        snapshot = snap,
                        siteName = host,
                        matchedCardCount = cardsCount,
                        detectedCms = siteJson.optString("cmsType"),
                        strategy = "JSON API 响应直解映射",
                    )
                },
                onFailure = { NativeManualExtractOutcome(ok = false, error = it.message ?: "导入失败") },
            )
        }

        // 3. HTML extraction + embedded structured data
        val titleMatch = Regex("<meta[^>]+property=['\"]og:site_name['\"][^>]+content=['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE).find(trimmed)?.groupValues?.getOrNull(1)?.trim()
            ?: Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE).find(trimmed)?.groupValues?.getOrNull(1)?.substringBefore(" - ")?.substringBefore("|")?.trim()
        val siteName = titleMatch?.ifBlank { host } ?: host

        val (cmsType, listSel, detailSel, searchTpl) = when {
            trimmed.contains("module-item", true) -> listOf("苹果CMS v10 (Module模板)", ".module-item", ".module-play-list-link", "$origin/vodsearch/-------------.html?wd={query}")
            trimmed.contains("stui-vodlist", true) -> listOf("苹果CMS (Stui模板)", ".stui-vodlist__box", ".stui-content__playlist a", "$origin/index.php/vod/search.html?wd={query}")
            trimmed.contains("anime-card", true) -> listOf("动漫番剧模板", ".anime-card", ".ep-list a", "$origin/search?keyword={query}")
            trimmed.contains("dooplay", true) || trimmed.contains("<article class=\"item\"", true) -> listOf("WordPress DooPlay", "article.item", ".episodios a", "$origin/?s={query}")
            else -> listOf("通用 HTML 影视站", "a[href*=/vod/], a[href*=/movies/], .module-item", "a[href*=/play/], video source, iframe[src]", "$origin/search?wd={query}")
        }

        val cardLinks = Regex("<a\\b[^>]+href\\s*=\\s*['\"]([^'\"]*(?:vod|detail|movie|anime|tvshow|play|watch)[^'\"]*)['\"]", RegexOption.IGNORE_CASE)
            .findAll(trimmed).map { it.groupValues[1] }.distinct().take(60).toList()
        val hasNextData = trimmed.contains("__NEXT_DATA__") || trimmed.contains("__NUXT__")
        val hasPlayerAaaa = trimmed.contains("player_aaaa")
        val m3u8Count = Regex("https?://[^\"'\\s<>]+\\.m3u8", RegexOption.IGNORE_CASE).findAll(trimmed.replace("\\/", "/")).count()
        val mp4Count = Regex("https?://[^\"'\\s<>]+\\.mp4", RegexOption.IGNORE_CASE).findAll(trimmed.replace("\\/", "/")).count()
        val challenge = isAntiBotChallengeHtml(trimmed)
        val strategy = when {
            cardLinks.isNotEmpty() -> "HTML DOM 卡片提取（匹配 ${cardLinks.size} 条）"
            hasNextData -> "SSR Hydration 状态树兜底提取"
            hasPlayerAaaa -> "player_aaaa 内联配置提取"
            else -> "HTML + WebView 嗅探备用链"
        }

        val siteJson = JSONObject().apply {
            put("id", "manual_${System.currentTimeMillis()}_${abs(host.hashCode()) % 9999}")
            put("name", siteName)
            put("baseUrl", origin)
            put("url", origin)
            put("enabled", true)
            put("useProxy", useProxy)
            put("cmsType", cmsType)
            put("searchTemplate", searchTpl)
            put("matchedCardCount", cardLinks.size)
            put("playableVerified", m3u8Count > 0 || mp4Count > 0 || hasPlayerAaaa)
            put("hasM3u8", m3u8Count > 0)
            put("hasMp4", mp4Count > 0)
            if (customUa.isNotBlank()) put("userAgent", customUa)
            if (customReferer.isNotBlank()) put("referer", customReferer)
            put("selectors", JSONObject().apply {
                put("listSelector", listSel)
                put("detailSelector", detailSel)
                put("searchTemplate", searchTpl)
            })
        }

        val siteId = siteJson.optString("id")
        val parsedImport = NativeParsedRepoImport(
            sourceFormat = "json-list",
            label = siteName,
            category = "综合影视",
            githubRepoName = "",
            author = "ManualExtractor",
            description = "手动提取 HTML 站点源",
            repositoryUrl = origin,
            baseRawUrl = origin,
            sites = listOf(
                NativeImportedSitePreview(
                    id = siteId,
                    name = siteName,
                    mainUrl = origin,
                    enabled = true,
                    searchVerified = cardLinks.isNotEmpty(),
                    playbackVerified = m3u8Count > 0 || mp4Count > 0 || hasPlayerAaaa,
                    cmsType = cmsType,
                    rawJson = siteJson,
                )
            ),
        )
        val res = NativeStore.applyImportedWorkspacePackage(
            context = context,
            imported = parsedImport,
            selectedSiteIds = setOf(siteId),
            mode = "merge",
            overrideLabel = "",
            overrideRepoName = "",
            markUseProxy = useProxy,
            targetWorkspaceId = workspaceId,
        )
        return res.fold(
            onSuccess = { (snap, _) ->
                NativeManualExtractOutcome(
                    ok = true,
                    snapshot = snap,
                    siteName = siteName,
                    matchedCardCount = cardLinks.size,
                    detectedCms = cmsType,
                    strategy = strategy,
                    warning = if (challenge) "检测到人机验证特征，建议切入内置浏览器过验证后提取" else "",
                )
            },
            onFailure = { NativeManualExtractOutcome(ok = false, error = it.message ?: "导入失败") },
        )
    }
}

// =============================================================================
// ITEM 4: Proxy Full Egress Tester, Player Audio/Transform/Bookmark/Screenshot Engine
// =============================================================================

data class NativeProxyFullTestReport(
    val ok: Boolean,
    val handshakeMs: Int = 0,
    val httpsEgressMs: Int = 0,
    val exitLocation: String = "",
    val exitIp: String = "",
    val message: String = "",
)

object NativeProxyFullTester {
    /**
     * Tests draft host:port SOCKS5 RFC 1928 handshake AND real HTTPS egress through
     * a temporary java.net.Proxy socket without mutating active global ProxyRouter state.
     */
    fun testDraftSocks5AndHttps(
        rawHost: String,
        port: Int,
        username: String,
        password: String,
        timeoutMs: Int = 5500,
    ): NativeProxyFullTestReport {
        val host = rawHost.trim().ifBlank { "127.0.0.1" }
        val hs = ProxyRouter.testSocks5Handshake(host, port, username, password, timeoutMs)
        if (!hs.ok) {
            return NativeProxyFullTestReport(ok = false, message = hs.message)
        }
        val t0 = System.currentTimeMillis()
        var conn: HttpURLConnection? = null
        return try {
            val socksProxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(host, port))
            conn = URL("https://www.cloudflare.com/cdn-cgi/trace").openConnection(socksProxy) as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("User-Agent", "CloudStreamSourceForge-Native")
            val code = conn.responseCode
            val rtt = (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
            if (code in 200..299) {
                val trace = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val ip = Regex("^ip=(.+)$", RegexOption.MULTILINE).find(trace)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val loc = Regex("^loc=(.+)$", RegexOption.MULTILINE).find(trace)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val colo = Regex("^colo=(.+)$", RegexOption.MULTILINE).find(trace)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val exitDesc = listOfNotNull(loc.takeIf { it.isNotBlank() }, colo.takeIf { it.isNotBlank() }).joinToString("/")
                NativeProxyFullTestReport(
                    ok = true,
                    handshakeMs = hs.latencyMs,
                    httpsEgressMs = rtt,
                    exitLocation = exitDesc,
                    exitIp = ip,
                    message = "握手 ${hs.latencyMs}ms · HTTPS 实测 ${rtt}ms" +
                        if (exitDesc.isNotBlank()) " · 出口 $exitDesc" else "",
                )
            } else {
                NativeProxyFullTestReport(
                    ok = true,
                    handshakeMs = hs.latencyMs,
                    httpsEgressMs = rtt,
                    message = "SOCKS5 握手成功 (${hs.latencyMs}ms)，HTTPS 探测返回 HTTP $code",
                )
            }
        } catch (t: Throwable) {
            NativeProxyFullTestReport(
                ok = true,
                handshakeMs = hs.latencyMs,
                message = "SOCKS5 握手成功 (${hs.latencyMs}ms)，外网 HTTPS 连通异常：${t.javaClass.simpleName}",
            )
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }
}

class NativePlayerAudioController {
    private var boundSessionId: Int = 0
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var equalizer: Equalizer? = null
    private var currentBoostPercent: Int = 100 // 100..200
    private var currentEqPreset: String = "default" // default | vocal | cinema | night | crisp

    fun bindSession(audioSessionId: Int) {
        if (audioSessionId <= 0 || audioSessionId == boundSessionId) return
        release()
        boundSessionId = audioSessionId
        try {
            loudnessEnhancer = LoudnessEnhancer(audioSessionId).apply {
                setTargetGain(((currentBoostPercent - 100).coerceIn(0, 100) * 15))
                enabled = currentBoostPercent > 100
            }
        } catch (_: Throwable) {
            loudnessEnhancer = null
        }
        try {
            equalizer = Equalizer(0, audioSessionId).apply {
                enabled = currentEqPreset != "default"
            }
            applyEqualizerPreset(currentEqPreset)
        } catch (_: Throwable) {
            equalizer = null
        }
    }

    fun setLoudnessPercent(percent: Int) {
        val clamped = percent.coerceIn(100, 200)
        currentBoostPercent = clamped
        val gainMb = (clamped - 100) * 15 // 0 .. 1500 mB (+15dB max)
        try {
            loudnessEnhancer?.apply {
                setTargetGain(gainMb)
                enabled = clamped > 100
            }
        } catch (_: Throwable) {}
    }

    fun applyEqualizerPreset(presetId: String) {
        currentEqPreset = presetId
        val eq = equalizer ?: return
        try {
            if (presetId == "default") {
                eq.enabled = false
                return
            }
            val bands = eq.numberOfBands.toInt().coerceAtLeast(0)
            if (bands == 0) return
            val range = eq.bandLevelRange
            val minLv = range[0].toInt()
            val maxLv = range[1].toInt()
            val span = (maxLv - minLv).coerceAtLeast(200)
            val normCurve = when (presetId) {
                "vocal" -> listOf(-0.15f, 0.10f, 0.45f, 0.40f, 0.15f)
                "cinema" -> listOf(0.45f, 0.25f, 0.05f, 0.25f, 0.35f)
                "night" -> listOf(-0.30f, 0.10f, 0.35f, 0.20f, -0.25f)
                "crisp" -> listOf(-0.05f, 0.05f, 0.20f, 0.40f, 0.50f)
                else -> listOf(0f, 0f, 0f, 0f, 0f)
            }
            for (b in 0 until bands) {
                val cIdx = (b * (normCurve.size - 1)) / max(1, bands - 1)
                val targetMb = (normCurve[cIdx] * (span * 0.45f)).toInt().coerceIn(minLv, maxLv)
                eq.setBandLevel(b.toShort(), targetMb.toShort())
            }
            eq.enabled = true
        } catch (_: Throwable) {}
    }

    fun release() {
        try { loudnessEnhancer?.release() } catch (_: Throwable) {}
        try { equalizer?.release() } catch (_: Throwable) {}
        loudnessEnhancer = null
        equalizer = null
        boundSessionId = 0
    }
}

data class NativePlayerBookmark(
    val id: String,
    val positionMs: Long,
    val label: String,
    val createdAtMs: Long,
)

object NativeBookmarkAndScreenshotEngine {
    private const val PREFS_BOOKMARKS = "csf_player_bookmarks_v1"

    private fun keyForVideo(videoKey: String): String {
        val clean = videoKey.trim().substringBefore("?").take(140)
        return "bm_${clean.hashCode()}"
    }

    fun listBookmarks(context: Context, videoKey: String): List<NativePlayerBookmark> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_BOOKMARKS, Context.MODE_PRIVATE)
            .getString(keyForVideo(videoKey), "")
            .orEmpty()
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<NativePlayerBookmark>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").ifBlank { "b$i" }
                val pos = obj.optLong("positionMs", 0L).coerceAtLeast(0L)
                val lbl = obj.optString("label", "书签").ifBlank { "书签" }
                val created = obj.optLong("createdAtMs", 0L)
                list.add(NativePlayerBookmark(id = id, positionMs = pos, label = lbl, createdAtMs = created))
            }
            list.sortedBy { it.positionMs }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun addBookmark(context: Context, videoKey: String, positionMs: Long, label: String): List<NativePlayerBookmark> {
        val cur = listBookmarks(context, videoKey).toMutableList()
        val cleanLabel = label.trim().ifBlank { "时间戳笔记" }.take(32)
        val item = NativePlayerBookmark(
            id = "bm_${System.currentTimeMillis()}_${abs(positionMs.hashCode()) % 999}",
            positionMs = positionMs.coerceAtLeast(0L),
            label = cleanLabel,
            createdAtMs = System.currentTimeMillis(),
        )
        cur.add(item)
        val sorted = cur.sortedBy { it.positionMs }.take(50)
        persistBookmarks(context, videoKey, sorted)
        return sorted
    }

    fun removeBookmark(context: Context, videoKey: String, bookmarkId: String): List<NativePlayerBookmark> {
        val next = listBookmarks(context, videoKey).filterNot { it.id == bookmarkId }
        persistBookmarks(context, videoKey, next)
        return next
    }

    private fun persistBookmarks(context: Context, videoKey: String, items: List<NativePlayerBookmark>) {
        val arr = JSONArray()
        for (it in items) {
            arr.put(
                JSONObject().apply {
                    put("id", it.id)
                    put("positionMs", it.positionMs)
                    put("label", it.label)
                    put("createdAtMs", it.createdAtMs)
                }
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS_BOOKMARKS, Context.MODE_PRIVATE)
            .edit()
            .putString(keyForVideo(videoKey), arr.toString())
            .apply()
    }

    fun savePlayerBitmapToGallery(context: Context, bitmap: Bitmap, title: String): Result<String> {
        val safeTitle = title.replace(Regex("[^A-Za-z0-9\\u4e00-\\u9fa5_-]+"), "_").take(30).ifBlank { "StreamForge" }
        val fileName = "SF_${safeTitle}_${System.currentTimeMillis()}.jpg"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/StreamForge")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return Result.failure(IllegalStateException("无法创建相册图片条目"))
                resolver.openOutputStream(uri)?.use { os ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 92, os)
                } ?: return Result.failure(IllegalStateException("无法写入相册输出流"))
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Result.success("已保存截图到相册 Pictures/StreamForge/$fileName")
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "StreamForge")
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, fileName)
                FileOutputStream(outFile).use { os ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 92, os)
                }
                try {
                    MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf("image/jpeg"), null)
                } catch (_: Throwable) {}
                Result.success("已保存截图：${outFile.name}")
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}
