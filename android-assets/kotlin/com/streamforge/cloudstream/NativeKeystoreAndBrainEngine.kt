package com.streamforge.cloudstream

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-parity native Android engines for Items 7, 8, 9, 10, and 11:
 * - Item 7: Website Click Gesture Memory Manager (direct bridge to NativeBrowserPlugin SharedPreferences)
 * - Item 8: Real On-Device RSA-2048 X.509v3 + PKCS#12 (.p12) Binary Keystore Generator (pure java.security, zero deps)
 * - Item 9: Full SmartBrain Engine (HostTransportPolicy 30-min TTL + SiteStructuralDna + TransferLearningMatch)
 * - Item 10: Deep Extractor Workbench Engine (Custom Headers/Cookies, Live HTML Fetch, CSS/Regex Tester, Multi-Search Prober, Fast Episode Decrypt)
 * - Item 11: Live Subtitle Style & Cloud Translation Preferences
 */
object NativeKeystoreAndBrainEngine {

    private const val PREFS_ADVANCED = "streamforge_native_advanced_prefs"
    private const val KEY_SUBTITLE_STYLE = "subtitle_style_prefs_v1"
    private const val HOST_POLICY_TTL_MS = 30L * 60L * 1000L

    // =========================================================================
    // ITEM 7: Website Click Gesture Memory (Exact parity with GestureMemoryPanel.tsx)
    // =========================================================================

    data class NativeSavedWebsiteGesture(
        val domain: String,
        val kind: String,
        val nx: Double,
        val ny: Double,
        val relX: Double,
        val relY: Double,
        val iframeIdx: Int,
        val srcHost: String,
        val selector: String,
        val pathSelector: String,
        val updatedAt: Long,
    )

    fun listSavedWebsiteGestures(context: Context): List<NativeSavedWebsiteGesture> {
        val arr = NativeBrowserPlugin.listAllPlayerGestureHints(context)
        val out = ArrayList<NativeSavedWebsiteGesture>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val domain = obj.optString("domain", "").trim()
            if (domain.isEmpty()) continue
            out.add(
                NativeSavedWebsiteGesture(
                    domain = domain,
                    kind = obj.optString("kind", "viewport"),
                    nx = obj.optDouble("nx", 0.5),
                    ny = obj.optDouble("ny", 0.5),
                    relX = obj.optDouble("relX", -1.0),
                    relY = obj.optDouble("relY", -1.0),
                    iframeIdx = obj.optInt("iframeIdx", -1),
                    srcHost = obj.optString("srcHost", ""),
                    selector = obj.optString("selector", ""),
                    pathSelector = obj.optString("pathSelector", ""),
                    updatedAt = obj.optLong("updatedAt", 0L),
                )
            )
        }
        return out
    }

    fun clearWebsiteGesture(context: Context, domain: String): Boolean {
        return NativeBrowserPlugin.clearPlayerGestureHint(context, domain)
    }

    fun clearAllWebsiteGestures(context: Context): Int {
        return NativeBrowserPlugin.clearAllPlayerGestureHints(context)
    }

    fun formatSavedWebsiteGestureLabel(g: NativeSavedWebsiteGesture): String {
        val pctX = (g.nx * 100.0).roundToInt().coerceIn(0, 100)
        val pctY = (g.ny * 100.0).roundToInt().coerceIn(0, 100)
        return when (g.kind) {
            "iframe" -> {
                val hostLabel = if (g.srcHost.isNotBlank()) g.srcHost else if (g.iframeIdx >= 0) "iframe#${g.iframeIdx}" else "iframe"
                "内嵌播放器 ($hostLabel · $pctX%, $pctY%)"
            }
            "selector" -> {
                val sel = g.selector.take(36).ifBlank { "DOM 元素" }
                "节点 $sel ($pctX%, $pctY%)"
            }
            else -> "视口坐标 ($pctX%, $pctY%)"
        }
    }

    fun formatGestureTime(ts: Long): String {
        if (ts <= 0L) return ""
        return try {
            val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.US)
            fmt.format(Date(ts))
        } catch (_: Throwable) {
            ""
        }
    }

    // =========================================================================
    // ITEM 8: Real On-Device RSA-2048 X.509v3 + PKCS#12 Binary Keystore Generator
    // Exact parity with src/lib/keystoreGenerator.ts (zero external deps, API 24+)
    // =========================================================================

    data class NativeGeneratedKeystore(
        val filename: String,
        val alias: String,
        val password: String,
        val base64: String,
        val file: File,
        val byteSize: Int,
        val sha256Fingerprint: String,
        val validFrom: String,
        val validTo: String,
        val subjectDn: String,
    )

    private fun derLength(len: Int): ByteArray {
        return when {
            len < 128 -> byteArrayOf(len.toByte())
            len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
            len < 65536 -> byteArrayOf(0x82.toByte(), (len shr 8).toByte(), (len and 0xFF).toByte())
            else -> byteArrayOf(
                0x83.toByte(),
                (len shr 16).toByte(),
                ((len shr 8) and 0xFF).toByte(),
                (len and 0xFF).toByte(),
            )
        }
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val lenBytes = derLength(content.size)
        val out = ByteArray(1 + lenBytes.size + content.size)
        out[0] = tag.toByte()
        System.arraycopy(lenBytes, 0, out, 1, lenBytes.size)
        System.arraycopy(content, 0, out, 1 + lenBytes.size, content.size)
        return out
    }

    private fun derConcat(vararg parts: ByteArray): ByteArray {
        val total = parts.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (p in parts) {
            System.arraycopy(p, 0, out, pos, p.size)
            pos += p.size
        }
        return out
    }

    private fun derSequence(vararg parts: ByteArray): ByteArray = derTlv(0x30, derConcat(*parts))
    private fun derSet(vararg parts: ByteArray): ByteArray = derTlv(0x31, derConcat(*parts))
    private fun derInteger(value: BigInteger): ByteArray = derTlv(0x02, value.toByteArray())
    private fun derBitString(bytes: ByteArray, unusedBits: Int = 0): ByteArray {
        val body = ByteArray(bytes.size + 1)
        body[0] = unusedBits.toByte()
        System.arraycopy(bytes, 0, body, 1, bytes.size)
        return derTlv(0x03, body)
    }

    private fun derOctetString(bytes: ByteArray): ByteArray = derTlv(0x04, bytes)
    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)
    private fun derUtf8String(text: String): ByteArray = derTlv(0x0C, text.toByteArray(Charsets.UTF_8))
    private fun derPrintableString(text: String): ByteArray = derTlv(0x13, text.toByteArray(Charsets.US_ASCII))

    private fun derOid(vararg arcs: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        bos.write(arcs[0] * 40 + arcs[1])
        for (i in 2 until arcs.size) {
            var v = arcs[i]
            val tmp = IntArray(5)
            var idx = 0
            tmp[idx++] = v and 0x7F
            v = v ushr 7
            while (v > 0) {
                tmp[idx++] = (v and 0x7F) or 0x80
                v = v ushr 7
            }
            for (k in idx - 1 downTo 0) {
                bos.write(tmp[k])
            }
        }
        return derTlv(0x06, bos.toByteArray())
    }

    private fun derTime(date: Date): ByteArray {
        val cal = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.time = date
        val year = cal.get(java.util.Calendar.YEAR)
        return if (year in 1950..2049) {
            val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            derTlv(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
        } else {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            derTlv(0x18, fmt.format(date).toByteArray(Charsets.US_ASCII))
        }
    }

    private fun derRdn(oid: ByteArray, value: String, printableOnly: Boolean = false): ByteArray {
        val strDer = if (printableOnly) derPrintableString(value) else derUtf8String(value)
        return derSet(derSequence(oid, strDer))
    }

    /**
     * Generates a REAL RSA-2048 self-signed X.509v3 certificate packaged into a real PKCS#12 (.p12)
     * keystore 100% locally on the Android device (zero server upload, zero extra Gradle deps).
     * Round-trip verified via KeyStore.getInstance("PKCS12") before returning.
     */
    fun generateRealAndroidKeystore(
        context: Context,
        config: NativeKeystoreConfig,
    ): Result<NativeGeneratedKeystore> {
        return try {
            val cleanAlias = config.alias.trim().lowercase(Locale.US)
                .replace(Regex("[^a-z0-9_-]"), "")
                .ifBlank { "cloudstream_forge" }
            val password = config.storePassword.trim().ifBlank { NativeStore.generateSecurePassword(20) }
            if (password.length < 6) {
                return Result.failure(IllegalArgumentException("签名密码至少需要 6 位字符（Android 规范要求）"))
            }
            val cn = config.cn.trim().ifBlank { "CloudStreamForge" }
            val org = config.org.trim().ifBlank { "Personal" }
            val ou = config.ou.trim().ifBlank { "Mobile" }
            val city = config.city.trim().ifBlank { "Shanghai" }
            val state = config.state.trim().ifBlank { "Shanghai" }
            val country = config.country.trim().uppercase(Locale.US)
                .replace(Regex("[^A-Z]"), "")
                .take(2)
                .ifBlank { "CN" }
            val validityDays = config.validityDays.coerceIn(365, 25000)

            // 1. Generate real RSA-2048 keypair
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048, SecureRandom())
            val keyPair = kpg.generateKeyPair()

            // 2. Positive 16-byte serial number
            val serialBytes = ByteArray(16)
            SecureRandom().nextBytes(serialBytes)
            serialBytes[0] = (serialBytes[0].toInt() and 0x7F).toByte()
            if (serialBytes[0].toInt() == 0) serialBytes[0] = 0x01
            val serial = BigInteger(1, serialBytes)

            val nowMs = System.currentTimeMillis()
            val notBefore = Date(nowMs - 60_000L)
            val notAfter = Date(nowMs + validityDays.toLong() * 24L * 60L * 60L * 1000L)

            // 3. Build RFC 5280 TBSCertificate (v3)
            val sha256WithRsaAlgId = derSequence(
                derOid(1, 2, 840, 113549, 1, 1, 11),
                derNull(),
            )
            val nameDer = derSequence(
                derRdn(derOid(2, 5, 4, 6), country, printableOnly = true),
                derRdn(derOid(2, 5, 4, 8), state),
                derRdn(derOid(2, 5, 4, 7), city),
                derRdn(derOid(2, 5, 4, 10), org),
                derRdn(derOid(2, 5, 4, 11), ou),
                derRdn(derOid(2, 5, 4, 3), cn),
            )
            val validityDer = derSequence(derTime(notBefore), derTime(notAfter))
            val spkiDer = keyPair.public.encoded

            // X.509v3 Extensions: basicConstraints (CA=true), keyUsage (digitalSignature + keyEncipherment + keyCertSign), subjectKeyIdentifier
            val basicConstraintsExt = derSequence(
                derOid(2, 5, 29, 19),
                derTlv(0x01, byteArrayOf(0xFF.toByte())), // critical = TRUE
                derOctetString(derSequence(derTlv(0x01, byteArrayOf(0xFF.toByte())))),
            )
            // keyUsage bits: digitalSignature (bit 0 = 0x80), keyEncipherment (bit 2 = 0x20), keyCertSign (bit 5 = 0x04) => 0xA4, 2 unused bits
            val keyUsageExt = derSequence(
                derOid(2, 5, 29, 15),
                derTlv(0x01, byteArrayOf(0xFF.toByte())),
                derOctetString(derBitString(byteArrayOf(0xA4.toByte()), unusedBits = 2)),
            )
            val skiDigest = MessageDigest.getInstance("SHA-1").digest(spkiDer)
            val skiExt = derSequence(
                derOid(2, 5, 29, 14),
                derOctetString(derOctetString(skiDigest)),
            )
            val extensionsWrapped = derTlv(0xA3, derSequence(basicConstraintsExt, keyUsageExt, skiExt))

            val versionV3 = derTlv(0xA0, derInteger(BigInteger.valueOf(2)))
            val tbsCertDer = derSequence(
                versionV3,
                derInteger(serial),
                sha256WithRsaAlgId,
                nameDer,
                validityDer,
                nameDer,
                spkiDer,
                extensionsWrapped,
            )

            // 4. Sign TBSCertificate with SHA256withRSA
            val signer = Signature.getInstance("SHA256withRSA")
            signer.initSign(keyPair.private)
            signer.update(tbsCertDer)
            val sigBytes = signer.sign()

            val fullCertDer = derSequence(
                tbsCertDer,
                sha256WithRsaAlgId,
                derBitString(sigBytes, unusedBits = 0),
            )

            // 5. Self-verify X.509 certificate with Android's CertificateFactory
            val cf = CertificateFactory.getInstance("X.509")
            val x509Cert = cf.generateCertificate(ByteArrayInputStream(fullCertDer)) as X509Certificate
            x509Cert.verify(keyPair.public)

            // 6. Package into real PKCS#12 keystore & round-trip verify
            val ks = KeyStore.getInstance("PKCS12")
            ks.load(null, null)
            val pwChars = password.toCharArray()
            ks.setKeyEntry(cleanAlias, keyPair.private, pwChars, arrayOf(x509Cert))
            val ksBaos = ByteArrayOutputStream()
            ks.store(ksBaos, pwChars)
            val p12Bytes = ksBaos.toByteArray()

            // Round-trip reload verification
            val verifyKs = KeyStore.getInstance("PKCS12")
            verifyKs.load(ByteArrayInputStream(p12Bytes), pwChars)
            val verifyCert = verifyKs.getCertificate(cleanAlias)
            val verifyKey = verifyKs.getKey(cleanAlias, pwChars)
            if (verifyCert == null || verifyKey == null) {
                return Result.failure(IllegalStateException("PKCS12 证书回读校验失败"))
            }

            // 7. Compute SHA-256 fingerprint & Base64 & save .p12 file
            val sha256Bytes = MessageDigest.getInstance("SHA-256").digest(x509Cert.encoded)
            val fingerprint = sha256Bytes.joinToString(":") { b ->
                String.format(Locale.US, "%02X", b.toInt() and 0xFF)
            }
            val b64 = Base64.encodeToString(p12Bytes, Base64.NO_WRAP)

            val exportDir = File(context.applicationContext.cacheDir, "keystore_exports")
            if (!exportDir.exists()) exportDir.mkdirs()
            val filename = "$cleanAlias-release.p12"
            val outFile = File(exportDir, filename)
            FileOutputStream(outFile).use { fos ->
                fos.write(p12Bytes)
                fos.flush()
            }

            val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            Result.success(
                NativeGeneratedKeystore(
                    filename = filename,
                    alias = cleanAlias,
                    password = password,
                    base64 = b64,
                    file = outFile,
                    byteSize = p12Bytes.size,
                    sha256Fingerprint = fingerprint,
                    validFrom = dayFmt.format(notBefore),
                    validTo = dayFmt.format(notAfter),
                    subjectDn = "CN=$cn, OU=$ou, O=$org, L=$city, ST=$state, C=$country",
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun exportKeystoreFile(context: Context, generated: NativeGeneratedKeystore): Result<String> {
        return try {
            if (!generated.file.exists()) return Result.failure(IllegalStateException("证书文件不存在，请重新生成"))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, generated.filename)
                    put(MediaStore.Downloads.MIME_TYPE, "application/x-pkcs12")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/StreamForgeKeystores")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { os ->
                        generated.file.inputStream().use { ins -> ins.copyTo(os) }
                        os.flush()
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    return Result.success("已保存到「下载/StreamForgeKeystores/${generated.filename}」")
                }
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", generated.file)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "application/x-pkcs12"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, generated.filename)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(share, "保存或分享 Android 签名证书 (.p12)"))
            Result.success("已打开系统保存/分享面板")
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    // =========================================================================
    // ITEM 9: Full SmartBrain Engine (Exact parity with src/lib/smartBrain.ts)
    // HostTransportPolicy + SiteStructuralDna + TransferLearningMatch
    // =========================================================================

    data class HostTransportRecord(
        val domain: String,
        val policy: String, // "http-race" | "webview-first"
        val reason: String,
        val updatedAt: Long,
    )

    data class SiteStructuralDna(
        val cmsFamily: String,
        val playerSignatures: List<String>,
        val iframeHosts: List<String>,
        val searchFamily: String,
        val selectorTokens: List<String>,
    )

    data class TransferLearningMatch(
        val donor: NativeMemoryItem,
        val score: Int,
        val matchedTraits: List<String>,
        val targetDna: SiteStructuralDna,
    )

    private val hostTransportMap = ConcurrentHashMap<String, HostTransportRecord>()

    private fun extractHostDomain(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return try {
            val u = if (trimmed.contains("://")) URI(trimmed) else URI("https://$trimmed")
            (u.host ?: "").lowercase(Locale.US).removePrefix("www.")
        } catch (_: Throwable) {
            trimmed.lowercase(Locale.US).substringBefore('/').substringBefore(':').removePrefix("www.")
        }
    }

    fun recordHostHttpFailure(rawUrl: String, reason: String) {
        val domain = extractHostDomain(rawUrl)
        if (domain.isEmpty()) return
        hostTransportMap[domain] = HostTransportRecord(
            domain = domain,
            policy = "webview-first",
            reason = reason.ifBlank { "HTTP请求受阻" },
            updatedAt = System.currentTimeMillis(),
        )
    }

    fun recordHostHttpSuccess(rawUrl: String) {
        val domain = extractHostDomain(rawUrl)
        if (domain.isEmpty()) return
        hostTransportMap[domain] = HostTransportRecord(
            domain = domain,
            policy = "http-race",
            reason = "HTTP直连正常",
            updatedAt = System.currentTimeMillis(),
        )
    }

    fun getHostTransportPolicy(rawUrl: String): HostTransportRecord {
        val domain = extractHostDomain(rawUrl)
        if (domain.isEmpty()) return HostTransportRecord("", "http-race", "", 0L)
        val rec = hostTransportMap[domain] ?: return HostTransportRecord(domain, "http-race", "", 0L)
        if (System.currentTimeMillis() - rec.updatedAt > HOST_POLICY_TTL_MS) {
            hostTransportMap.remove(domain)
            return HostTransportRecord(domain, "http-race", "", 0L)
        }
        return rec
    }

    fun listHostTransportPolicies(): List<HostTransportRecord> {
        val now = System.currentTimeMillis()
        val out = ArrayList<HostTransportRecord>()
        hostTransportMap.entries.forEach { (k, v) ->
            if (now - v.updatedAt > HOST_POLICY_TTL_MS) {
                hostTransportMap.remove(k)
            } else {
                out.add(v)
            }
        }
        return out.sortedByDescending { it.updatedAt }
    }

    fun clearHostTransportPolicies(): Int {
        val count = hostTransportMap.size
        hostTransportMap.clear()
        return count
    }

    private fun classifyCmsFamily(cmsType: String?, html: String? = null): String {
        val hay = "${cmsType.orEmpty()} ${(html ?: "").take(12000)}".lowercase(Locale.US)
        return when {
            Regex("dooplay|toroflix|halim|wordpress|wp-content|wp-json").containsMatchIn(hay) -> "wordpress"
            Regex("maccms|applecms|vodsearch|player_aaaa|mac_url").containsMatchIn(hay) -> "maccms"
            Regex("__next_data__|next\\.js|_next/static").containsMatchIn(hay) -> "nextjs"
            Regex("__nuxt__|nuxt").containsMatchIn(hay) -> "nuxt"
            Regex("dplayer|video\\.js|videojs|plyr|artplayer").containsMatchIn(hay) -> "html5-player"
            else -> cmsType?.lowercase(Locale.US)?.trim()?.ifBlank { "custom" } ?: "custom"
        }
    }

    private fun classifySearchFamily(template: String?, method: String? = null): String {
        val t = template.orEmpty().lowercase(Locale.US)
        if (t.isBlank()) return "unknown"
        return when {
            Regex("api\\.php/provide/vod").containsMatchIn(t) -> "maccms-api"
            Regex("vodsearch|/search/-+").containsMatchIn(t) -> "maccms-vodsearch"
            Regex("[?&]s=\\{(?:query|q)\\}").containsMatchIn(t) -> "wp-s"
            Regex("admin-ajax\\.php").containsMatchIn(t) ||
                (method.equals("POST", ignoreCase = true) && Regex("ajax|search").containsMatchIn(t)) -> "post-ajax"
            Regex("[?&](?:q|wd|keyword|key)=\\{(?:query|q)\\}").containsMatchIn(t) -> "query-param"
            Regex("/search/").containsMatchIn(t) -> "search-path"
            else -> "custom"
        }
    }

    private val playerSigRules = listOf(
        Regex("dooplay|doo_player|admin-ajax\\.php") to "dooplay",
        Regex("/ajax/player") to "ajax-player",
        Regex("/api/stream|mirror") to "api-stream-mirror",
        Regex("player_aaaa|maccms") to "player-aaaa",
        Regex("jwplayer") to "jwplayer",
        Regex("videojs|video-js|data-setup") to "videojs",
        Regex("hls\\.js|hls\\.min\\.js") to "hlsjs",
        Regex("plyr") to "plyr",
        Regex("dplayer") to "dplayer",
        Regex("artplayer") to "artplayer",
        Regex("streamtape|strtape") to "streamtape",
        Regex("dood|ds2play|d000d") to "doodstream",
        Regex("f4scdn|f4splay") to "f4scdn",
        Regex("filemoon|mixdrop|vidhide|streamwish") to "embed-host-packer",
        Regex("packer|eval\\(function\\(p,a,c,k,e") to "packer",
    )

    private fun extractPlayerSignatures(
        dynamicEndpoint: String?,
        playerPattern: String?,
        decryptionMethods: List<String>,
        iframeHosts: List<String>,
        rawHtml: String? = null,
    ): List<String> {
        val hay = buildString {
            append(dynamicEndpoint.orEmpty()).append(' ')
            append(playerPattern.orEmpty()).append(' ')
            decryptionMethods.forEach { append(it).append(' ') }
            iframeHosts.forEach { append(it).append(' ') }
            if (!rawHtml.isNullOrBlank()) append(rawHtml.take(25000))
        }.lowercase(Locale.US)
        val out = LinkedHashSet<String>()
        for ((re, name) in playerSigRules) {
            if (re.containsMatchIn(hay)) out.add(name)
        }
        return out.toList()
    }

    private fun tokenizeSelectors(listItem: String?, playerIframe: String?): List<String> {
        val raw = "${listItem.orEmpty()} ${playerIframe.orEmpty()}".lowercase(Locale.US)
        val out = LinkedHashSet<String>()
        for (m in Regex("[.#]?[a-z][a-z0-9_-]{2,}").findAll(raw)) {
            out.add(m.value)
            if (out.size >= 16) break
        }
        return out.toList()
    }

    private fun jsonStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    fun extractDnaFromJson(rawJson: JSONObject, rawHtml: String? = null): SiteStructuralDna {
        val cmsType = rawJson.optString("cmsType", "").ifBlank { rawJson.optString("cms", "") }
        val searchTpl = rawJson.optString("searchUrlTemplate", "").ifBlank { rawJson.optString("searchTemplate", "") }
        val searchCfg = rawJson.optJSONObject("searchConfig")
        val method = searchCfg?.optString("method", "GET") ?: "GET"
        val selectors = rawJson.optJSONObject("selectors") ?: rawJson.optJSONObject("rules")
        val streamHints = rawJson.optJSONObject("streamHints")
        val dynPlayer = rawJson.optJSONObject("dynamicPlayer")
        val iframeHosts = jsonStringList(streamHints?.optJSONArray("iframeHosts")).map { it.lowercase(Locale.US) }
        val decryptMethods = jsonStringList(rawJson.optJSONArray("decryptionMethods"))
        return SiteStructuralDna(
            cmsFamily = classifyCmsFamily(cmsType, rawHtml),
            playerSignatures = extractPlayerSignatures(
                dynamicEndpoint = dynPlayer?.optString("endpoint", ""),
                playerPattern = streamHints?.optString("playerPattern", ""),
                decryptionMethods = decryptMethods,
                iframeHosts = iframeHosts,
                rawHtml = rawHtml,
            ),
            iframeHosts = iframeHosts,
            searchFamily = classifySearchFamily(searchTpl, method),
            selectorTokens = tokenizeSelectors(
                selectors?.optString("listItem", ""),
                selectors?.optString("playerIframe", ""),
            ),
        )
    }

    /**
     * Exact port of `findSimilarSiteMemory`: scores every memorized site against target site DNA
     * (+38 CMS, +18..35 player signatures Jaccard, +14..22 iframe hosts, +16 search family, +4..14 DOM skeleton).
     * Returns best donor with score >= 60 (or null if none).
     */
    fun findSimilarSiteMemory(
        records: List<NativeMemoryItem>,
        site: NativeSiteItem,
        rawHtml: String? = null,
    ): TransferLearningMatch? {
        if (records.isEmpty()) return null
        val targetDomain = extractHostDomain(site.baseUrl.ifBlank { site.host })
        val targetDna = extractDnaFromJson(site.rawJson, rawHtml)
        var best: TransferLearningMatch? = null

        for (rec in records) {
            val donorDomain = extractHostDomain(rec.host)
            if (targetDomain.isNotEmpty() && donorDomain == targetDomain) continue
            val memDna = extractDnaFromJson(rec.rawJson, null)
            var score = 0
            val traits = ArrayList<String>()

            if (targetDna.cmsFamily != "custom" && targetDna.cmsFamily != "generic" &&
                targetDna.cmsFamily == memDna.cmsFamily
            ) {
                score += 38
                traits.add("同构CMS(${targetDna.cmsFamily})")
            }

            val sharedPlayers = targetDna.playerSignatures.filter { memDna.playerSignatures.contains(it) }
            if (sharedPlayers.isNotEmpty()) {
                val unionSize = (targetDna.playerSignatures + memDna.playerSignatures).toSet().size.coerceAtLeast(1)
                score += min(35, (18.0 + (sharedPlayers.size.toDouble() / unionSize.toDouble()) * 22.0).roundToInt())
                traits.add("播放器指纹(${sharedPlayers.take(2).joinToString("+")})")
            }

            val sharedEmbeds = targetDna.iframeHosts.filter { memDna.iframeHosts.contains(it) }
            if (sharedEmbeds.isNotEmpty()) {
                score += min(22, sharedEmbeds.size * 14)
                traits.add("同源外链(${sharedEmbeds.first()})")
            }

            if (targetDna.searchFamily != "unknown" && targetDna.searchFamily != "custom" &&
                targetDna.searchFamily == memDna.searchFamily
            ) {
                score += 16
                traits.add("搜索结构(${targetDna.searchFamily})")
            }

            val sharedSelectors = targetDna.selectorTokens.filter { memDna.selectorTokens.contains(it) }
            if (sharedSelectors.size >= 2) {
                score += min(14, sharedSelectors.size * 4)
                traits.add("相似DOM骨架")
            }

            val clamped = min(99, score)
            if (clamped >= 60 && (best == null || clamped > best.score)) {
                best = TransferLearningMatch(
                    donor = rec,
                    score = clamped,
                    matchedTraits = traits,
                    targetDna = targetDna,
                )
            }
        }
        return best
    }

    /**
     * Safely transfers proven search/player/iframe recipes from a similar verified memory site onto a target site
     * without overwriting the target site's name, domain, or categories.
     */
    fun applyTransferLearningRecipe(
        context: Context,
        workspaceId: String,
        site: NativeSiteItem,
        match: TransferLearningMatch,
    ): NativeAppSnapshot {
        val donorJson = match.donor.rawJson
        return NativeStore.patchSiteRawJson(context, workspaceId, site.id) { obj ->
            val donorSearch = donorJson.optString("searchUrlTemplate", "").ifBlank { donorJson.optString("searchTemplate", "") }
            val currentSearchVerified = obj.optJSONObject("searchConfig")?.optBoolean("verified", false) == true
            if (donorSearch.isNotBlank() && match.donor.searchVerified && !currentSearchVerified) {
                obj.put("searchUrlTemplate", donorSearch)
                val donorCfg = donorJson.optJSONObject("searchConfig")
                if (donorCfg != null) {
                    val cloned = JSONObject(donorCfg.toString())
                    cloned.put("verified", false)
                    cloned.remove("autoCookie")
                    obj.put("searchConfig", cloned)
                }
            }
            val donorDyn = donorJson.optJSONObject("dynamicPlayer")
            if (donorDyn != null && obj.optJSONObject("dynamicPlayer") == null) {
                obj.put("dynamicPlayer", JSONObject(donorDyn.toString()))
            }
            val donorHints = donorJson.optJSONObject("streamHints")
            if (donorHints != null) {
                val curHints = obj.optJSONObject("streamHints") ?: JSONObject()
                if (curHints.optString("playerPattern", "").isBlank() && donorHints.optString("playerPattern", "").isNotBlank()) {
                    curHints.put("playerPattern", donorHints.optString("playerPattern", ""))
                }
                val mergedHosts = LinkedHashSet<String>()
                jsonStringList(curHints.optJSONArray("iframeHosts")).forEach { mergedHosts.add(it) }
                jsonStringList(donorHints.optJSONArray("iframeHosts")).forEach { mergedHosts.add(it) }
                if (mergedHosts.isNotEmpty()) {
                    curHints.put("iframeHosts", JSONArray(mergedHosts.take(12)))
                }
                obj.put("streamHints", curHints)
            }
            val donorRules = donorJson.optJSONObject("selectors") ?: donorJson.optJSONObject("rules")
            if (donorRules != null && obj.optJSONObject("selectors") == null) {
                obj.put("selectors", JSONObject(donorRules.toString()))
            }
            val trace = obj.optJSONArray("fallbackTrace") ?: JSONArray()
            val nextTrace = JSONArray()
            nextTrace.put("跨站基因迁移：参考 ${match.donor.host}（相似度 ${match.score}% · ${match.matchedTraits.joinToString(" / ")}）")
            for (i in 0 until min(trace.length(), 15)) {
                nextTrace.put(trace.optString(i, ""))
            }
            obj.put("fallbackTrace", nextTrace)
        }
    }

    data class SearchUrlCandidate(
        val template: String,
        val url: String,
        val label: String,
    )

    fun buildWebViewSearchCandidates(site: NativeSiteItem, query: String): List<SearchUrlCandidate> {
        val cleanQ = query.trim()
        if (cleanQ.isEmpty()) return emptyList()
        val encoded = URLEncoder.encode(cleanQ, "UTF-8")
        val origin = try {
            val u = URL(site.baseUrl)
            val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
            "${u.protocol}://${u.host}$portPart"
        } catch (_: Throwable) {
            site.baseUrl.trimEnd('/')
        }
        val rawTemplates = ArrayList<Pair<String, String>>()
        val curTpl = site.rawJson.optString("searchUrlTemplate", "").ifBlank { site.rawJson.optString("searchTemplate", "") }
        if (curTpl.contains("{query}") || curTpl.contains("{q}")) {
            rawTemplates.add(curTpl to "本站已识别搜索目录")
        }
        if (site.cmsApiUrl.isNotBlank()) {
            rawTemplates.add("${site.cmsApiUrl.trimEnd('?', '&')}?ac=list&wd={query}" to "MacCMS JSON API")
        }
        val cms = classifyCmsFamily(site.rawJson.optString("cmsType", ""))
        when (cms) {
            "wordpress" -> {
                rawTemplates.add("/?s={query}" to "WordPress 标准搜索")
                rawTemplates.add("/search/{query}/" to "WordPress 路径搜索")
            }
            "maccms" -> {
                rawTemplates.add("/vodsearch/-------------.html?wd={query}" to "MacCMS 静态搜索")
                rawTemplates.add("/index.php/vod/search.html?wd={query}" to "MacCMS 标准搜索")
                rawTemplates.add("/api.php/provide/vod/?ac=list&wd={query}" to "MacCMS JSON 接口")
            }
            else -> {
                rawTemplates.add("/?s={query}" to "通用 ?s= 搜索")
                rawTemplates.add("/search?q={query}" to "通用 /search?q= 搜索")
                rawTemplates.add("/search/{query}" to "通用 /search/ 路径搜索")
                rawTemplates.add("/vodsearch/-------------.html?wd={query}" to "MacCMS 静态搜索")
                rawTemplates.add("/api.php/provide/vod/?ac=list&wd={query}" to "MacCMS JSON 接口")
            }
        }
        val seen = HashSet<String>()
        val out = ArrayList<SearchUrlCandidate>()
        for ((tpl, label) in rawTemplates) {
            val cleanTpl = tpl.trim()
            if (cleanTpl.isEmpty() || !seen.add(cleanTpl)) continue
            val replaced = cleanTpl.replace("{query}", encoded).replace("{q}", encoded)
            val resolved = if (replaced.startsWith("http://", true) || replaced.startsWith("https://", true)) {
                replaced
            } else {
                "$origin${if (replaced.startsWith('/')) replaced else "/$replaced"}"
            }
            out.add(SearchUrlCandidate(cleanTpl, resolved, label))
        }
        return out
    }

    // =========================================================================
    // ITEM 10: Deep Extractor Workbench Engine
    // Custom Headers/Cookies + Live HTML Fetch + CSS/Regex Tester + Search Prober + Fast Episode Decrypt
    // =========================================================================

    data class SiteCustomHttpConfig(
        val cookie: String = "",
        val userAgent: String = "",
        val referer: String = "",
        val headersJson: String = "",
        val headersMap: Map<String, String> = emptyMap(),
    )

    fun getSiteCustomHttpConfig(site: NativeSiteItem): SiteCustomHttpConfig {
        val raw = site.rawJson
        val map = LinkedHashMap<String, String>()
        val hdrObj = raw.optJSONObject("customHeaders")
        if (hdrObj != null) {
            val it = hdrObj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = hdrObj.optString(k, "").trim()
                if (k.isNotBlank() && v.isNotBlank()) map[k] = v
            }
        }
        return SiteCustomHttpConfig(
            cookie = raw.optString("customCookie", ""),
            userAgent = raw.optString("customUserAgent", ""),
            referer = raw.optString("customReferer", ""),
            headersJson = if (map.isEmpty()) "" else JSONObject(map as Map<*, *>).toString(2),
            headersMap = map,
        )
    }

    fun saveSiteCustomHttpConfig(
        context: Context,
        workspaceId: String,
        siteId: String,
        cookie: String,
        userAgent: String,
        referer: String,
        headersJson: String,
    ): Result<NativeAppSnapshot> {
        return try {
            val parsedHeaders = JSONObject()
            val trimmedJson = headersJson.trim()
            if (trimmedJson.isNotEmpty()) {
                val obj = JSONObject(trimmedJson)
                val it = obj.keys()
                while (it.hasNext()) {
                    val k = it.next().trim()
                    val v = obj.optString(k, "").trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) parsedHeaders.put(k, v)
                }
            }
            val snap = NativeStore.patchSiteRawJson(context, workspaceId, siteId) { obj ->
                if (cookie.trim().isNotEmpty()) obj.put("customCookie", cookie.trim()) else obj.remove("customCookie")
                if (userAgent.trim().isNotEmpty()) obj.put("customUserAgent", userAgent.trim()) else obj.remove("customUserAgent")
                if (referer.trim().isNotEmpty()) obj.put("customReferer", referer.trim()) else obj.remove("customReferer")
                if (parsedHeaders.length() > 0) obj.put("customHeaders", parsedHeaders) else obj.remove("customHeaders")
            }
            Result.success(snap)
        } catch (t: Throwable) {
            Result.failure(IllegalArgumentException("自定义 Headers JSON 格式错误：${t.message}"))
        }
    }

    data class NativeHtmlFetchResult(
        val ok: Boolean,
        val statusCode: Int,
        val finalUrl: String,
        val html: String,
        val elapsedMs: Long,
        val challengeDetected: Boolean,
        val error: String = "",
    )

    fun isAutoPassableJsWafHtml(html: String): Boolean {
        if (html.isBlank()) return false
        val cleaned = html.replace(Regex("cf-turnstile-lazy", RegexOption.IGNORE_CASE), "")
        val hasInteractiveCaptcha = Regex(
            "(?:(?<![a-z0-9_-])(?:cf-turnstile|h-captcha|g-recaptcha)(?![a-z0-9_-])|challenges\\.cloudflare\\.com/turnstile|js\\.hcaptcha\\.com|google\\.com/recaptcha)",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(cleaned)
        if (hasInteractiveCaptcha) return false
        val hasBaotaCheck = Regex(
            "防火墙正在检查您的访问|正在进行人机识别|id=[\"']bt-info[\"']|action=[\"'][^\"']*/robot\\.php|fetch\\(\\s*['\"][^'\"]*/robot\\.php",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(html) || (
            Regex("<title>[^<]*人机验证[^<]*</title>", RegexOption.IGNORE_CASE).containsMatchIn(html) &&
                html.contains("/robot.php", ignoreCase = true)
        )
        if (!hasBaotaCheck) return false
        val visibleTextLen = html
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<[^>]+>"), "")
            .replace(Regex("\\s+"), "")
            .length
        return visibleTextLen < 1200
    }

    private fun isAntiBotChallengeHtml(html: String): Boolean {
        if (isAutoPassableJsWafHtml(html)) return true
        val low = html.take(8000).lowercase(Locale.US)
        return low.contains("cf-browser-verification") ||
            low.contains("challenges.cloudflare.com") ||
            low.contains("just a moment...") ||
            low.contains("checking your browser before accessing") ||
            low.contains("ddos-guard") ||
            low.contains("verify you are human") ||
            low.contains("imperva") ||
            low.contains("attention required")
    }

    const val HEADER_PROFILE_CHROME_NAV = "chrome-nav"
    const val HEADER_PROFILE_MOBILE_NAV = "mobile-nav"
    const val HEADER_PROFILE_DESKTOP_CLEAN = "desktop-clean"
    const val HEADER_PROFILE_MINIMAL_COMPAT = "minimal-compat"

    private const val DESKTOP_CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val MOBILE_CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val SAFARI_MOBILE_UA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1"

    data class ProfiledHttpResponse(
        val ok: Boolean,
        val statusCode: Int,
        val finalUrl: String,
        val body: String,
        val elapsedMs: Long,
        val usedProfile: String,
        val retriedProfiles: List<String>,
        val isWaf: Boolean,
        val challengeDetected: Boolean,
        val error: String = "",
        val serverHeader: String = "",
        val cfMitigatedHeader: String = "",
    )

    fun getHeaderProfileOrder(preferred: String = "desktop"): List<String> {
        return if (preferred.equals("mobile", ignoreCase = true)) {
            listOf(
                HEADER_PROFILE_MOBILE_NAV,
                HEADER_PROFILE_CHROME_NAV,
                HEADER_PROFILE_DESKTOP_CLEAN,
                HEADER_PROFILE_MINIMAL_COMPAT,
            )
        } else {
            listOf(
                HEADER_PROFILE_CHROME_NAV,
                HEADER_PROFILE_MOBILE_NAV,
                HEADER_PROFILE_DESKTOP_CLEAN,
                HEADER_PROFILE_MINIMAL_COMPAT,
            )
        }
    }

    fun buildRetryHeaders(
        url: URL,
        strategy: String,
        customCookie: String = "",
        customReferer: String = "",
        customUserAgent: String = "",
        acceptJsonOrXml: Boolean = false,
    ): LinkedHashMap<String, String> {
        val htmlAccept =
            "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.7"
        val accept = if (acceptJsonOrXml) {
            "application/json, application/xml, text/xml, text/html;q=0.8, */*;q=0.5"
        } else {
            htmlAccept
        }
        val customUa = customUserAgent.trim()
        val customRef = customReferer.trim()
        val customCk = customCookie.trim()
        val portPart = if (url.port > 0 && url.port != url.defaultPort) ":${url.port}" else ""
        val origin = "${url.protocol}://${url.host}$portPart"

        val headers = LinkedHashMap<String, String>(12)
        when (strategy) {
            HEADER_PROFILE_CHROME_NAV -> {
                headers["User-Agent"] = (if (customUa.isNotEmpty()) customUa else DESKTOP_CHROME_UA).take(300)
                headers["Accept"] = accept
                headers["Accept-Language"] = "zh-CN,zh;q=0.9,en;q=0.8"
                headers["Cache-Control"] = "max-age=0"
                headers["Upgrade-Insecure-Requests"] = "1"
                headers["Sec-Fetch-Dest"] = "document"
                headers["Sec-Fetch-Mode"] = "navigate"
                headers["Sec-Fetch-Site"] = if (customRef.isNotEmpty()) "same-origin" else "none"
                headers["Sec-Fetch-User"] = "?1"
                headers["sec-ch-ua"] = "\"Google Chrome\";v=\"131\", \"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\""
                headers["sec-ch-ua-mobile"] = "?0"
                headers["sec-ch-ua-platform"] = "\"Windows\""
                if (customRef.isNotEmpty()) headers["Referer"] = customRef
            }
            HEADER_PROFILE_MOBILE_NAV -> {
                headers["User-Agent"] = (if (customUa.isNotEmpty()) customUa else MOBILE_CHROME_UA).take(300)
                headers["Accept"] = accept
                headers["Accept-Language"] = "zh-CN,zh;q=0.9,en;q=0.8"
                headers["Upgrade-Insecure-Requests"] = "1"
                headers["Sec-Fetch-Dest"] = "document"
                headers["Sec-Fetch-Mode"] = "navigate"
                headers["Sec-Fetch-Site"] = if (customRef.isNotEmpty()) "same-origin" else "none"
                headers["Sec-Fetch-User"] = "?1"
                headers["sec-ch-ua"] = "\"Google Chrome\";v=\"131\", \"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\""
                headers["sec-ch-ua-mobile"] = "?1"
                headers["sec-ch-ua-platform"] = "\"Android\""
                if (customRef.isNotEmpty()) headers["Referer"] = customRef
            }
            HEADER_PROFILE_DESKTOP_CLEAN -> {
                headers["User-Agent"] = (if (customUa.isNotEmpty()) customUa else DESKTOP_CHROME_UA).take(300)
                headers["Accept"] = if (acceptJsonOrXml) {
                    "application/json, text/plain, */*"
                } else {
                    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
                }
                headers["Accept-Language"] = "zh-CN,zh;q=0.9,en;q=0.8"
                headers["Referer"] = if (customRef.isNotEmpty()) customRef else "$origin/"
            }
            else -> {
                // minimal-compat: iOS Safari UA without Chromium Client Hints
                headers["User-Agent"] = (if (customUa.isNotEmpty()) customUa else SAFARI_MOBILE_UA).take(300)
                headers["Accept"] = if (acceptJsonOrXml) {
                    "application/json, */*"
                } else {
                    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
                }
                headers["Accept-Language"] = "zh-CN,zh-Hans;q=0.9,en;q=0.7"
                if (customRef.isNotEmpty()) headers["Referer"] = customRef
            }
        }
        if (customCk.isNotEmpty()) {
            headers["Cookie"] = customCk.take(4096)
        }
        return headers
    }

    fun isWafOrBotBlock(
        status: Int,
        bodySnippet: String,
        serverHeader: String = "",
        cfMitigatedHeader: String = "",
    ): Boolean {
        if (status != 403 && status != 503 && status != 429) return false
        val srv = serverHeader.lowercase(Locale.US)
        val cfMit = cfMitigatedHeader.lowercase(Locale.US)
        if (cfMit.contains("challenge")) return true
        if (srv.contains("cloudflare") || srv.contains("ddos-guard") || srv.contains("imperva")) return true
        val lower = bodySnippet.lowercase(Locale.US)
        return lower.contains("just a moment") ||
            lower.contains("cf-browser-verification") ||
            lower.contains("cf-chl-") ||
            lower.contains("attention required") ||
            lower.contains("access denied") ||
            lower.contains("verify you are human") ||
            lower.contains("enable javascript and cookies") ||
            lower.contains("tspd") ||
            lower.contains("captcha")
    }

    fun formatHttpBlockError(status: Int, isWaf: Boolean): String {
        if (status == 403) {
            return if (isWaf) {
                "目标网站返回 HTTP 403（触发 Cloudflare / DDoS-Guard / Imperva 防护验证）。已自动切换 4 档请求头重试仍被拦截，请使用内置浏览器过验证或粘贴 cURL 源码。"
            } else {
                "目标网站返回 HTTP 403（拒绝直接访问，可能开启了防盗链、地区限制或登录校验）。已自动尝试 4 档请求头，请尝试填写 Cookie/Referer、切换代理或改用内置浏览器。"
            }
        }
        if (status == 406 || status == 412) {
            return "目标网站返回 HTTP $status（请求头校验拒绝），已自动完成 4 档浏览器指纹重试仍未放行。"
        }
        return if (isWaf) {
            "目标网站返回 HTTP $status（疑似人机验证拦截），请改用内置浏览器过盾后抓取。"
        } else {
            "目标网站返回状态码 HTTP $status"
        }
    }

    fun openGetWithProfileRetry(
        rawUrl: String,
        useProxy: Boolean,
        preferredProfile: String = "desktop",
        customCookie: String = "",
        customReferer: String = "",
        customUserAgent: String = "",
        extraHeaders: Map<String, String> = emptyMap(),
        acceptJsonOrXml: Boolean = false,
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 11_000,
        maxBytes: Int = 384_000,
        maxRedirects: Int = 3,
    ): ProfiledHttpResponse {
        val started = System.currentTimeMillis()
        val startUrl = rawUrl.trim()
        if (!startUrl.startsWith("http://", true) && !startUrl.startsWith("https://", true)) {
            return ProfiledHttpResponse(
                ok = false,
                statusCode = 0,
                finalUrl = startUrl,
                body = "",
                elapsedMs = 0L,
                usedProfile = "",
                retriedProfiles = emptyList(),
                isWaf = false,
                challengeDetected = false,
                error = "无效的 HTTP/HTTPS 网址",
            )
        }

        val order = getHeaderProfileOrder(preferredProfile)
        val attempted = ArrayList<String>(order.size)
        var lastResp: ProfiledHttpResponse? = null

        for (profileId in order) {
            attempted.add(profileId)
            var currentUrl = startUrl
            var redirects = 0
            var conn: HttpURLConnection? = null
            var profileOutcome: ProfiledHttpResponse? = null
            try {
                while (redirects <= maxRedirects) {
                    val parsedUrl = URL(currentUrl)
                    val activeConn = ProxyRouter.openConnection(parsedUrl, useProxy)
                    conn = activeConn
                    activeConn.requestMethod = "GET"
                    activeConn.instanceFollowRedirects = false
                    activeConn.connectTimeout = connectTimeoutMs
                    activeConn.readTimeout = readTimeoutMs
                    val hdrs = buildRetryHeaders(
                        url = parsedUrl,
                        strategy = profileId,
                        customCookie = customCookie,
                        customReferer = customReferer,
                        customUserAgent = customUserAgent,
                        acceptJsonOrXml = acceptJsonOrXml,
                    )
                    hdrs.forEach { (k, v) -> activeConn.setRequestProperty(k, v) }
                    extraHeaders.forEach { (k, v) ->
                        if (k.isNotBlank() && v.isNotBlank()) activeConn.setRequestProperty(k, v)
                    }

                    val code = activeConn.responseCode
                    if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                        code == HttpURLConnection.HTTP_MOVED_TEMP ||
                        code == HttpURLConnection.HTTP_SEE_OTHER ||
                        code == 307 ||
                        code == 308
                    ) {
                        val loc = activeConn.getHeaderField("Location")?.trim().orEmpty()
                        try { activeConn.disconnect() } catch (_: Throwable) {}
                        conn = null
                        if (loc.isEmpty()) {
                            profileOutcome = ProfiledHttpResponse(
                                ok = false,
                                statusCode = code,
                                finalUrl = currentUrl,
                                body = "",
                                elapsedMs = System.currentTimeMillis() - started,
                                usedProfile = profileId,
                                retriedProfiles = attempted.toList(),
                                isWaf = false,
                                challengeDetected = false,
                                error = "重定向缺少目标地址 (HTTP $code)",
                            )
                            break
                        }
                        val nextUrl = try {
                            URL(parsedUrl, loc).toString()
                        } catch (_: Throwable) {
                            ""
                        }
                        if (!nextUrl.startsWith("http://", true) && !nextUrl.startsWith("https://", true)) {
                            profileOutcome = ProfiledHttpResponse(
                                ok = false,
                                statusCode = code,
                                finalUrl = currentUrl,
                                body = "",
                                elapsedMs = System.currentTimeMillis() - started,
                                usedProfile = profileId,
                                retriedProfiles = attempted.toList(),
                                isWaf = false,
                                challengeDetected = false,
                                error = "重定向目标协议不受支持",
                            )
                            break
                        }
                        currentUrl = nextUrl
                        redirects++
                        continue
                    }

                    val serverHdr = activeConn.getHeaderField("Server").orEmpty()
                    val cfMitHdr = activeConn.getHeaderField("cf-mitigated").orEmpty()
                    val stream = if (code in 200..399) activeConn.inputStream else (activeConn.errorStream ?: activeConn.inputStream)
                    val bodyBytes = if (stream != null) {
                        stream.use { ins ->
                            val bos = ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            var total = 0
                            while (total < maxBytes) {
                                val n = ins.read(buf, 0, min(buf.size, maxBytes - total))
                                if (n <= 0) break
                                bos.write(buf, 0, n)
                                total += n
                            }
                            bos.toByteArray()
                        }
                    } else {
                        ByteArray(0)
                    }
                    val body = String(bodyBytes, Charsets.UTF_8)
                    val snippet = body.take(8192)
                    val isWaf = isWafOrBotBlock(code, snippet, serverHdr, cfMitHdr)
                    val challenge = isWaf || isAntiBotChallengeHtml(snippet)
                    val finalResolved = activeConn.url?.toString() ?: currentUrl
                    val ok = code in 200..299 && !challenge
                    val errText = when {
                        ok -> ""
                        code == 403 || code == 406 || code == 412 || isWaf -> formatHttpBlockError(code, isWaf)
                        challenge -> "触发反爬人机校验（已自动记录 webview-first 策略）"
                        else -> "HTTP $code"
                    }
                    profileOutcome = ProfiledHttpResponse(
                        ok = ok,
                        statusCode = code,
                        finalUrl = finalResolved,
                        body = body,
                        elapsedMs = System.currentTimeMillis() - started,
                        usedProfile = profileId,
                        retriedProfiles = attempted.toList(),
                        isWaf = isWaf,
                        challengeDetected = challenge,
                        error = errText,
                        serverHeader = serverHdr,
                        cfMitigatedHeader = cfMitHdr,
                    )
                    break
                }
                if (profileOutcome == null) {
                    profileOutcome = ProfiledHttpResponse(
                        ok = false,
                        statusCode = 0,
                        finalUrl = currentUrl,
                        body = "",
                        elapsedMs = System.currentTimeMillis() - started,
                        usedProfile = profileId,
                        retriedProfiles = attempted.toList(),
                        isWaf = false,
                        challengeDetected = false,
                        error = "重定向次数过多",
                    )
                }
            } catch (t: Throwable) {
                profileOutcome = ProfiledHttpResponse(
                    ok = false,
                    statusCode = 0,
                    finalUrl = currentUrl,
                    body = "",
                    elapsedMs = System.currentTimeMillis() - started,
                    usedProfile = profileId,
                    retriedProfiles = attempted.toList(),
                    isWaf = false,
                    challengeDetected = false,
                    error = t.message ?: t.javaClass.simpleName,
                )
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }

            val outcome = profileOutcome ?: ProfiledHttpResponse(
                ok = false,
                statusCode = 0,
                finalUrl = currentUrl,
                body = "",
                elapsedMs = System.currentTimeMillis() - started,
                usedProfile = profileId,
                retriedProfiles = attempted.toList(),
                isWaf = false,
                challengeDetected = false,
                error = "请求未返回结果",
            )
            lastResp = outcome
            if (outcome.ok) {
                return outcome
            }
            val retryableStatus = outcome.statusCode == 403 ||
                outcome.statusCode == 406 ||
                outcome.statusCode == 412
            if (!retryableStatus) {
                // Non-fingerprint failure (timeout, 404, 500, etc.) — no need to retry other UA profiles
                return outcome
            }
            // If hard Cloudflare/DDoS-Guard/Imperva JS challenge is returned, still let minimal-compat/desktop-clean try once
            // but stop right away if we've already attempted all 4 profiles.
        }

        return lastResp ?: ProfiledHttpResponse(
            ok = false,
            statusCode = 0,
            finalUrl = startUrl,
            body = "",
            elapsedMs = System.currentTimeMillis() - started,
            usedProfile = "",
            retriedProfiles = attempted.toList(),
            isWaf = false,
            challengeDetected = false,
            error = "请求失败",
        )
    }

    fun fetchSiteHtmlForDebug(
        site: NativeSiteItem,
        targetUrl: String,
    ): NativeHtmlFetchResult {
        val cfg = getSiteCustomHttpConfig(site)
        val effRef = cfg.referer.ifBlank { site.baseUrl }
        val res = openGetWithProfileRetry(
            rawUrl = targetUrl,
            useProxy = site.useProxy,
            preferredProfile = "mobile",
            customCookie = cfg.cookie,
            customReferer = effRef,
            customUserAgent = cfg.userAgent,
            extraHeaders = cfg.headersMap,
            acceptJsonOrXml = false,
            connectTimeoutMs = 10_000,
            readTimeoutMs = 14_000,
            maxBytes = 600_000,
        )
        if (res.ok) {
            recordHostHttpSuccess(targetUrl)
        } else {
            recordHostHttpFailure(
                targetUrl,
                if (res.challengeDetected) "人机验证拦截" else res.error.ifBlank { "HTTP ${res.statusCode}" },
            )
        }
        val profileTag = if (res.retriedProfiles.size > 1) {
            " [已自动重试 ${res.retriedProfiles.joinToString("→")}]"
        } else if (res.usedProfile.isNotBlank()) {
            " [${res.usedProfile}]"
        } else ""
        return NativeHtmlFetchResult(
            ok = res.ok,
            statusCode = res.statusCode,
            finalUrl = res.finalUrl,
            html = res.body,
            elapsedMs = res.elapsedMs,
            challengeDetected = res.challengeDetected,
            error = if (res.ok) "" else res.error + profileTag,
        )
    }

    data class RuleTestMatchItem(
        val index: Int,
        val text: String,
        val attrValue: String,
        val rawSnippet: String,
    )

    data class RuleTestResult(
        val ok: Boolean,
        val mode: String,
        val matchCount: Int,
        val items: List<RuleTestMatchItem>,
        val error: String = "",
    )

    private fun stripHtmlTags(raw: String): String {
        return raw.replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Online CSS-Selector & Regex tester against live fetched HTML.
     * Supports CSS selectors (`tag`, `.class`, `#id`, `tag.class`, `[attr]`, `a[href*=vod]`)
     * AND standard Regex patterns (extracting group 1 or full match).
     */
    fun testRuleOnHtml(
        html: String,
        baseUrl: String,
        pattern: String,
        mode: String, // "css" | "regex"
    ): RuleTestResult {
        val pat = pattern.trim()
        if (pat.isEmpty()) return RuleTestResult(false, mode, 0, emptyList(), "请输入选择器或正则表达式")
        if (html.isBlank()) return RuleTestResult(false, mode, 0, emptyList(), "请先抓取页面源码 HTML")
        return try {
            val items = ArrayList<RuleTestMatchItem>()
            if (mode == "regex") {
                val re = Regex(pat, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                for (m in re.findAll(html).take(40)) {
                    val g1 = if (m.groupValues.size > 1 && m.groupValues[1].isNotBlank()) m.groupValues[1] else m.value
                    items.add(
                        RuleTestMatchItem(
                            index = items.size + 1,
                            text = stripHtmlTags(g1).take(140),
                            attrValue = g1.trim().take(200),
                            rawSnippet = m.value.replace(Regex("\\s+"), " ").trim().take(160),
                        )
                    )
                }
                RuleTestResult(true, "regex", items.size, items)
            } else {
                // Parse compound CSS selector segment (take rightmost selector token for tag/class/id/attr matching)
                val seg = pat.split(Regex("\\s+|>")).lastOrNull { it.isNotBlank() } ?: pat
                val tagMatch = Regex("^([a-zA-Z][a-zA-Z0-9]*)").find(seg)?.groupValues?.get(1)
                val idMatch = Regex("#([a-zA-Z0-9_-]+)").find(seg)?.groupValues?.get(1)
                val classMatches = Regex("\\.([a-zA-Z0-9_-]+)").findAll(seg).map { it.groupValues[1] }.toList()
                val attrMatch = Regex("\\[([a-zA-Z0-9_-]+)(?:([*^$]?=)['\"]?([^'\"\\]]+)['\"]?)?\\]").find(seg)
                val attrName = attrMatch?.groupValues?.get(1)
                val attrVal = attrMatch?.groupValues?.get(3)

                val tagRegexPart = tagMatch ?: "[a-zA-Z][a-zA-Z0-9]*"
                val elemRegex = Regex(
                    "<($tagRegexPart)\\b([^>]*)>(?:([\\s\\S]{0,600}?)</\\1>)?",
                    setOf(RegexOption.IGNORE_CASE)
                )
                for (m in elemRegex.findAll(html)) {
                    if (items.size >= 40) break
                    val attrs = m.groupValues[2]
                    val inner = m.groupValues[3]
                    if (idMatch != null && !Regex("\\bid\\s*=\\s*['\"]?[^'\"\\s>]*\\b${Regex.escape(idMatch)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(attrs)) {
                        continue
                    }
                    if (classMatches.isNotEmpty()) {
                        val clsStr = Regex("\\bclass\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1) ?: ""
                        if (classMatches.any { c -> !clsStr.split(Regex("\\s+")).contains(c) }) continue
                    }
                    if (attrName != null) {
                        val foundAttr = Regex("\\b${Regex.escape(attrName)}\\s*=\\s*['\"]([^'\"]*)['\"]", RegexOption.IGNORE_CASE)
                            .find(attrs)?.groupValues?.get(1) ?: continue
                        if (!attrVal.isNullOrBlank() && !foundAttr.contains(attrVal, ignoreCase = true)) continue
                    }
                    val hrefOrSrc = Regex("\\b(?:href|data-src|data-original|src)\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
                        .find(attrs)?.groupValues?.get(1)?.trim() ?: ""
                    val resolvedAttr = if (hrefOrSrc.isNotEmpty() && !hrefOrSrc.startsWith("http", true) && !hrefOrSrc.startsWith("javascript:", true)) {
                        try { URL(URL(baseUrl), hrefOrSrc).toString() } catch (_: Throwable) { hrefOrSrc }
                    } else {
                        hrefOrSrc
                    }
                    val cleanText = stripHtmlTags(inner).ifBlank {
                        Regex("\\b(?:title|alt)\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1) ?: ""
                    }
                    items.add(
                        RuleTestMatchItem(
                            index = items.size + 1,
                            text = cleanText.take(120).ifBlank { "<${m.groupValues[1]}>" },
                            attrValue = resolvedAttr.take(200),
                            rawSnippet = m.value.replace(Regex("\\s+"), " ").trim().take(160),
                        )
                    )
                }
                RuleTestResult(true, "css", items.size, items)
            }
        } catch (t: Throwable) {
            RuleTestResult(false, mode, 0, emptyList(), "规则语法错误：${t.message}")
        }
    }

    data class SearchCandidateProbeResult(
        val template: String,
        val label: String,
        val url: String,
        val ok: Boolean,
        val statusCode: Int,
        val hitCount: Int,
        val elapsedMs: Long,
        val sampleTitles: List<String>,
        val error: String = "",
    )

    fun probeSearchCatalogCandidates(
        site: NativeSiteItem,
        keyword: String,
    ): List<SearchCandidateProbeResult> {
        val candidates = buildWebViewSearchCandidates(site, keyword)
        val out = ArrayList<SearchCandidateProbeResult>(candidates.size)
        for (cand in candidates) {
            val res = fetchSiteHtmlForDebug(site, cand.url)
            if (!res.ok) {
                out.add(SearchCandidateProbeResult(cand.template, cand.label, cand.url, false, res.statusCode, 0, res.elapsedMs, emptyList(), res.error))
                continue
            }
            val body = res.html.trim()
            val titles = LinkedHashSet<String>()
            if (body.startsWith("{")) {
                try {
                    val j = JSONObject(body)
                    val list = j.optJSONArray("list")
                    if (list != null) {
                        for (i in 0 until min(list.length(), 15)) {
                            val t = list.optJSONObject(i)?.optString("vod_name", "")?.trim().orEmpty()
                            if (t.isNotEmpty()) titles.add(t)
                        }
                    }
                } catch (_: Throwable) {
                }
            } else {
                val linkRe = Regex("<a\\b[^>]+href=['\"]([^'\"]+(?:vod|video|watch|detail|play|movie|anime|tv)[^'\"]*)['\"][^>]*>([\\s\\S]{1,200}?)</a>", RegexOption.IGNORE_CASE)
                for (m in linkRe.findAll(body)) {
                    val t = stripHtmlTags(m.groupValues[2])
                    if (t.length in 2..60 && !t.contains("登录") && !t.contains("首页")) {
                        titles.add(t)
                        if (titles.size >= 15) break
                    }
                }
            }
            out.add(
                SearchCandidateProbeResult(
                    template = cand.template,
                    label = cand.label,
                    url = cand.url,
                    ok = titles.isNotEmpty(),
                    statusCode = res.statusCode,
                    hitCount = titles.size,
                    elapsedMs = res.elapsedMs,
                    sampleTitles = titles.take(4),
                    error = if (titles.isEmpty()) "页面可达但未匹配到片目" else "",
                )
            )
        }
        return out.sortedByDescending { it.hitCount }
    }

    // --- Fast Episode Direct Decrypt (Exact parity with src/lib/fastEpisodeDecrypt.ts) ---

    data class FastEpisodeExtractResult(
        val blockedByChallenge: Boolean,
        val streams: List<String>,
        val embeds: List<String>,
        val methods: List<String>,
    )

    data class FastEpisodePipelineReport(
        val ok: Boolean,
        val blockedByChallenge: Boolean,
        val streams: List<String>,
        val embeds: List<String>,
        val methods: List<String>,
        val elapsedMs: Long,
        val traceLogs: List<String>,
    )

    private val STREAM_EXT_RE = Regex(
        "(?:\\.m3u8|\\.mp4|\\.mpd|/hls\\d*/|/v/eyJ|(?:playlist|master|index|chunklist)[^/?#]*\\.txt)(?:[/?#]|$)",
        RegexOption.IGNORE_CASE,
    )
    private val EMBED_SKIP_RE = Regex(
        "(?:google|doubleclick|facebook|twitter|disqus|analytics|recaptcha|challenges\\.cloudflare|t\\.me/|telegram\\.|discord\\.|exoclick|tsyndicate|juicyads|trafficjunky|popads|adsterra|hilltopads|magsrv|realsrv)",
        RegexOption.IGNORE_CASE,
    )
    private val AD_STREAM_RE = Regex(
        "(?:doubleclick|googlesyndication|adserver|adsystem|/ads?/|preroll|promo_ad|advert)",
        RegexOption.IGNORE_CASE,
    )

    private fun safeResolveHttpUrl(raw: String, baseUrl: String): String? {
        val cleaned = raw.replace("\\/", "/").replace("&amp;", "&", ignoreCase = true).trim()
        if (cleaned.isEmpty() || Regex("^(?:about:|javascript:|data:|blob:)", RegexOption.IGNORE_CASE).containsMatchIn(cleaned)) {
            return null
        }
        return try {
            val abs = URL(URL(baseUrl), cleaned).toString()
            if (abs.startsWith("http://", true) || abs.startsWith("https://", true)) abs else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun scanQueryParamsForStreams(rawUrl: String, baseUrl: String): List<String> {
        val found = ArrayList<String>()
        try {
            val u = URL(URL(baseUrl), rawUrl)
            val query = u.query ?: return found
            val keys = setOf("url", "v", "src", "m3u8", "mp4", "play", "file", "stream")
            for (pair in query.split('&')) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val k = pair.substring(0, eq).lowercase(Locale.US)
                if (k !in keys) continue
                var cur = pair.substring(eq + 1)
                for (pass in 0 until 2) {
                    if ((cur.startsWith("http://", true) || cur.startsWith("https://", true)) &&
                        STREAM_EXT_RE.containsMatchIn(cur) && !AD_STREAM_RE.containsMatchIn(cur)
                    ) {
                        found.add(cur)
                        break
                    }
                    val dec = try { URLDecoder.decode(cur, "UTF-8") } catch (_: Throwable) { break }
                    if (dec == cur) break
                    cur = dec
                }
            }
        } catch (_: Throwable) {
        }
        return found
    }

    private fun extractPlayerAaaa(html: String): Pair<String, Int>? {
        val m = Regex("(?:player_aaaa|player_data|MacPlayer)\\s*=\\s*(\\{[\\s\\S]{0,4000}?\\})\\s*(?:;|</script>)", RegexOption.IGNORE_CASE)
            .find(html) ?: return null
        val block = m.groupValues[1]
        val urlVal = Regex("[\"']?(?:url|PlayUrl|Url)[\"']?\\s*:\\s*[\"']([^\"']{8,2000})[\"']", RegexOption.IGNORE_CASE)
            .find(block)?.groupValues?.get(1) ?: return null
        val encrypt = Regex("[\"']?encrypt[\"']?\\s*:\\s*[\"']?(\\d+)[\"']?", RegexOption.IGNORE_CASE)
            .find(block)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        var decoded = urlVal.replace("\\/", "/").trim()
        if (encrypt == 1) {
            decoded = try { URLDecoder.decode(decoded, "UTF-8") } catch (_: Throwable) { decoded }
        } else if (encrypt == 2) {
            decoded = try {
                val b64 = String(Base64.decode(decoded, Base64.DEFAULT), Charsets.UTF_8)
                try { URLDecoder.decode(b64, "UTF-8") } catch (_: Throwable) { b64 }
            } catch (_: Throwable) {
                decoded
            }
        }
        decoded = decoded.replace("\\/", "/").trim()
        return if (decoded.startsWith("http://", true) || decoded.startsWith("https://", true)) Pair(decoded, encrypt) else null
    }

    fun extractFastEpisodeStreamFromHtml(html: String, pageUrl: String): FastEpisodeExtractResult {
        if (html.trim().length < 80) {
            return FastEpisodeExtractResult(false, emptyList(), emptyList(), emptyList())
        }
        if (isAntiBotChallengeHtml(html)) {
            return FastEpisodeExtractResult(true, emptyList(), emptyList(), emptyList())
        }
        val streams = LinkedHashSet<String>()
        val embeds = LinkedHashSet<String>()
        val methods = LinkedHashSet<String>()

        fun pushStream(raw: String, method: String) {
            val abs = safeResolveHttpUrl(raw, pageUrl) ?: return
            if (AD_STREAM_RE.containsMatchIn(abs)) return
            if (!STREAM_EXT_RE.containsMatchIn(abs)) return
            streams.add(abs)
            methods.add(method)
        }

        fun pushEmbed(raw: String) {
            val abs = safeResolveHttpUrl(raw, pageUrl) ?: return
            if (EMBED_SKIP_RE.containsMatchIn(abs) || abs == pageUrl) return
            scanQueryParamsForStreams(abs, pageUrl).forEach { pushStream(it, "iframe-param-fast") }
            embeds.add(abs)
        }

        // 0. Query params on episode URL
        scanQueryParamsForStreams(pageUrl, pageUrl).forEach { pushStream(it, "url-param-fast") }

        // 1. MacCMS player_aaaa / player_data / MacPlayer (encrypt 0/1/2)
        val pAaaa = extractPlayerAaaa(html)
        if (pAaaa != null) {
            val (u, enc) = pAaaa
            val label = if (enc > 0) "player_aaaa-enc$enc-fast" else "player_aaaa-fast"
            if (STREAM_EXT_RE.containsMatchIn(u)) pushStream(u, label) else pushEmbed(u)
        }

        // 2. MacPlayer.PlayUrl / MacPlayer.Url assignment
        for (m in Regex("MacPlayer\\.(?:PlayUrl|Url)\\s*=\\s*[\"']([^\"']{8,2000})[\"']", RegexOption.IGNORE_CASE).findAll(html)) {
            val v = m.groupValues[1].replace("\\/", "/").trim()
            if (STREAM_EXT_RE.containsMatchIn(v)) pushStream(v, "macplayer-fast")
            else if (v.startsWith("http://", true) || v.startsWith("https://", true)) pushEmbed(v)
        }

        // 3. JSON player configs (file/src/url/m3u8 keys)
        for (m in Regex("[\"'](?:file|src|url|play_url|playUrl|videoUrl|hlsUrl)[\"']\\s*:\\s*[\"'](https?:\\\\?/\\\\?/[^\"']{8,1500})[\"']", RegexOption.IGNORE_CASE).findAll(html)) {
            val v = m.groupValues[1].replace("\\/", "/").trim()
            if (STREAM_EXT_RE.containsMatchIn(v)) pushStream(v, "json-player-fast")
        }

        // 4. <iframe src / data-src>
        for (m in Regex("<iframe[^>]+(?:src|data-src|data-lazy-src)=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(html)) {
            pushEmbed(m.groupValues[1])
        }

        // 5. Inline atob(...) Base64 blocks
        if (html.contains("atob", ignoreCase = true)) {
            for (m in Regex("atob\\(\\s*[\"']([A-Za-z0-9+/=]{16,4000})[\"']\\s*\\)").findAll(html)) {
                try {
                    val decoded = String(Base64.decode(m.groupValues[1], Base64.DEFAULT), Charsets.UTF_8)
                    for (um in Regex("https?://[^\"'\\s<>\\\\]+?(?:\\.m3u8|\\.mp4|\\.mpd)(?:[^\"'\\s<>\\\\]*)", RegexOption.IGNORE_CASE).findAll(decoded)) {
                        pushStream(um.value, "inline-atob-fast")
                    }
                } catch (_: Throwable) {
                }
            }
        }

        // 6. Direct .m3u8 / .mpd / .mp4 links in HTML/JS
        for (m in Regex("https?:\\\\?/\\\\?/[^\"'\\s<>]+?(?:\\.m3u8|\\.mpd)(?:[^\"'\\s<>]*)", RegexOption.IGNORE_CASE).findAll(html).take(16)) {
            pushStream(m.value, "http-fast-direct")
        }
        for (m in Regex("https?:\\\\?/\\\\?/[^\"'\\s<>]+?\\.mp4(?:\\?[^\"'\\s<>]*)?", RegexOption.IGNORE_CASE).findAll(html).take(10)) {
            pushStream(m.value, "http-fast-direct")
        }

        // Rank HLS master/index first, then MP4
        val ordered = streams.sortedByDescending { u ->
            val low = u.lowercase(Locale.US)
            when {
                low.contains(".m3u8") && (low.contains("master") || low.contains("index") || low.contains("playlist")) -> 100
                low.contains(".m3u8") -> 85
                low.contains(".mpd") -> 75
                low.contains(".mp4") -> 65
                else -> 40
            }
        }
        return FastEpisodeExtractResult(
            blockedByChallenge = false,
            streams = ordered,
            embeds = embeds.take(6),
            methods = methods.toList(),
        )
    }

    fun runFastEpisodeDecryptPipeline(
        site: NativeSiteItem,
        episodeUrl: String,
    ): FastEpisodePipelineReport {
        val started = System.currentTimeMillis()
        val logs = ArrayList<String>()
        val policy = getHostTransportPolicy(episodeUrl)
        logs.add("[1/3] 传输策略检查：${policy.policy}${if (policy.reason.isNotBlank()) "（${policy.reason}）" else ""}")
        logs.add("[2/3] 正在极速 HTTP 拉取剧集页：$episodeUrl")
        val pageRes = fetchSiteHtmlForDebug(site, episodeUrl)
        if (!pageRes.ok) {
            logs.add("× 拉取失败：${pageRes.error}（${pageRes.elapsedMs}ms）")
            return FastEpisodePipelineReport(
                ok = false,
                blockedByChallenge = pageRes.challengeDetected,
                streams = emptyList(),
                embeds = emptyList(),
                methods = emptyList(),
                elapsedMs = System.currentTimeMillis() - started,
                traceLogs = logs,
            )
        }
        logs.add("✓ 剧集页获取成功（HTTP ${pageRes.statusCode} · ${pageRes.html.length} 字符 · ${pageRes.elapsedMs}ms）")
        val firstPass = extractFastEpisodeStreamFromHtml(pageRes.html, pageRes.finalUrl)
        val allStreams = LinkedHashSet<String>(firstPass.streams)
        val allMethods = LinkedHashSet<String>(firstPass.methods)
        if (allStreams.isNotEmpty()) {
            logs.add("✓ 极速直解直接命中 ${allStreams.size} 条正片流（${allMethods.joinToString("+")}）")
        } else if (firstPass.embeds.isNotEmpty()) {
            logs.add("[3/3] 主页未直出视频流，发现 ${firstPass.embeds.size} 个播放器 iframe，开始 1 跳下钻解析...")
            for (emb in firstPass.embeds.take(2)) {
                val embRes = fetchSiteHtmlForDebug(site, emb)
                if (embRes.ok) {
                    val sub = extractFastEpisodeStreamFromHtml(embRes.html, embRes.finalUrl)
                    allStreams.addAll(sub.streams)
                    allMethods.addAll(sub.methods)
                    if (sub.streams.isNotEmpty()) {
                        logs.add("✓ iframe 下钻命中 ${sub.streams.size} 条流（$emb）")
                        break
                    } else {
                        logs.add("· iframe 未命中直链（$emb）")
                    }
                } else {
                    logs.add("· iframe 请求失败（${embRes.error}）")
                }
            }
        } else {
            logs.add("[3/3] 未发现内联直链或 iframe，建议切入内置浏览器抓流")
        }
        val elapsed = System.currentTimeMillis() - started
        return FastEpisodePipelineReport(
            ok = allStreams.isNotEmpty(),
            blockedByChallenge = firstPass.blockedByChallenge,
            streams = allStreams.toList(),
            embeds = firstPass.embeds,
            methods = allMethods.toList(),
            elapsedMs = elapsed,
            traceLogs = logs,
        )
    }

    // =========================================================================
    // ITEM 10B: Site Categories Editor & Proofreading (ExtractorWorkbench parity)
    // =========================================================================

    data class NativeSiteCategory(
        val name: String,
        val path: String,
        val tvType: String,
    )

    fun classifyTvType(name: String, path: String = ""): String {
        val text = "$name $path".lowercase(Locale.US)
        return when {
            listOf("动漫", "番剧", "anime", "cartoon", "donghua", "comic").any { text.contains(it) } -> "Anime"
            listOf("电影", "影片", "movie", "film", "dianying", "大片").any { text.contains(it) } -> "Movie"
            listOf("剧集", "连续剧", "电视剧", "美剧", "韩剧", "日剧", "国产剧", "series", "drama").any { text.contains(it) } -> "TvSeries"
            listOf("纪录", "documentary", "jilu").any { text.contains(it) } -> "Documentary"
            listOf("综艺", "variety", "zongyi").any { text.contains(it) } -> "Variety"
            else -> "Others"
        }
    }

    fun readSiteCategories(site: NativeSiteItem): List<NativeSiteCategory> {
        val arr = site.rawJson.optJSONArray("categories") ?: return emptyList()
        val out = ArrayList<NativeSiteCategory>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name", "").trim()
            val path = o.optString("path", "").trim()
            if (name.isEmpty() || path.isEmpty()) continue
            val tvType = o.optString("tvType", "").trim().ifBlank { classifyTvType(name, path) }
            out.add(NativeSiteCategory(name = name, path = path, tvType = tvType))
        }
        return out
    }

    fun proofreadSiteCategories(
        categories: List<NativeSiteCategory>,
        siteName: String = "",
    ): Pair<List<NativeSiteCategory>, Int> {
        val noiseKeywords = setOf(
            "首页", "登录", "注册", "会员", "充值", "vip", "下载", "app", "历史", "观看历史",
            "收藏", "留言", "求片", "专题", "排行榜", "排行", "热搜", "搜索", "联系", "声明",
            "关于", "rss", "sitemap", "home", "login", "register", "history", "search",
        )
        val cleanSiteName = siteName.trim().lowercase(Locale.US)
        val seenPaths = HashSet<String>()
        val seenNames = HashSet<String>()
        val kept = ArrayList<NativeSiteCategory>(categories.size)
        for (cat in categories) {
            val name = cat.name.trim()
            val path = cat.path.trim()
            if (name.isEmpty() || path.isEmpty() || name.length > 24) continue
            val lowerName = name.lowercase(Locale.US)
            val lowerPath = path.lowercase(Locale.US)
            if (cleanSiteName.length >= 2 && lowerName == cleanSiteName) continue
            if (noiseKeywords.any { lowerName == it || lowerName.contains("登录") || lowerName.contains("观看历史") }) continue
            if (lowerPath == "/" || lowerPath.contains("login") || lowerPath.contains("register") || lowerPath.contains("javascript:")) continue
            if (!seenPaths.add(lowerPath) || !seenNames.add(lowerName)) continue
            kept.add(cat.copy(tvType = cat.tvType.ifBlank { classifyTvType(name, path) }))
        }
        val removed = (categories.size - kept.size).coerceAtLeast(0)
        return kept to removed
    }

    fun saveSiteCategories(
        context: Context,
        workspaceId: String,
        siteId: String,
        categories: List<NativeSiteCategory>,
    ): NativeAppSnapshot {
        return NativeStore.patchSiteRawJson(context, workspaceId, siteId) { obj ->
            val catArr = JSONArray()
            val tvSet = LinkedHashSet<String>()
            for (c in categories) {
                val n = c.name.trim()
                val p = c.path.trim()
                if (n.isEmpty() || p.isEmpty()) continue
                val tv = c.tvType.ifBlank { classifyTvType(n, p) }
                catArr.put(
                    JSONObject().apply {
                        put("name", n)
                        put("path", p)
                        put("tvType", tv)
                    }
                )
                if (tv != "Others") tvSet.add(tv)
            }
            obj.put("categories", catArr)
            val tvArr = JSONArray()
            for (tv in tvSet) tvArr.put(tv)
            if (tvArr.length() > 0) obj.put("tvTypes", tvArr)
        }
    }

    // =========================================================================
    // ITEM 10C: Linked Single-VOD Title / Explicit Detail Line Verification
    // =========================================================================

    data class LinkedLineStreamResult(
        val lineName: String,
        val episodeTitle: String,
        val episodeUrl: String,
        val ok: Boolean,
        val streams: List<String>,
        val methods: List<String>,
        val error: String = "",
    )

    data class LinkedVodTestReport(
        val ok: Boolean,
        val matchedTitle: String,
        val detailUrl: String,
        val lineResults: List<LinkedLineStreamResult>,
        val elapsedMs: Long,
        val summary: String,
    )

    fun runLinkedVodLineVerification(
        site: NativeSiteItem,
        titleQuery: String,
        explicitDetailUrl: String,
    ): LinkedVodTestReport {
        val t0 = System.currentTimeMillis()
        val cleanDetail = explicitDetailUrl.trim()
        val cleanQuery = titleQuery.trim()
        val searchTpl = site.rawJson.optJSONObject("rules")?.optString("searchUrlTemplate", "")
            ?.ifBlank { site.rawJson.optString("searchUrlTemplate", "") }.orEmpty()

        val targetItem: NativeVodSearchItem? = if (cleanDetail.isNotEmpty()) {
            NativeVodSearchItem(
                id = "linked_${cleanDetail.hashCode()}",
                title = cleanQuery.ifBlank { cleanDetail.substringAfterLast('/').ifBlank { site.name } },
                posterUrl = "",
                remarks = "",
                typeName = "联动单部",
                year = "",
                area = "",
                playLines = emptyList(),
                sourceSiteName = site.name,
                sourceBaseUrl = site.baseUrl,
                detailUrl = cleanDetail,
                engineTag = "联动指定",
            )
        } else {
            val kw = cleanQuery.ifBlank {
                // fallback to first sample item or common keyword
                val samples = site.rawJson.optJSONArray("sampleItems")
                val sampleTitle = samples?.optJSONObject(0)?.optString("title", "").orEmpty().trim()
                sampleTitle.ifBlank { "斗罗" }
            }
            val cmsRes = if (site.cmsApiUrl.isNotBlank() || cleanQuery.isNotEmpty()) {
                NativeStore.searchVodCatalog(
                    siteName = site.name,
                    rawBaseUrl = site.baseUrl,
                    keyword = kw,
                    useProxy = site.useProxy,
                    cachedCmsApiUrl = site.cmsApiUrl,
                    customSearchTemplate = searchTpl,
                    homePageUrl = site.homePageUrl,
                    searchTemplateLocked = site.searchTemplateLocked,
                    dynamicPlayerEndpoint = site.dynamicPlayerEndpoint,
                )
            } else {
                NativeVodSearchResult(ok = false, message = "")
            }
            if (cmsRes.ok && cmsRes.items.isNotEmpty()) {
                cmsRes.items.firstOrNull { it.title.contains(kw, ignoreCase = true) } ?: cmsRes.items.first()
            } else {
                val fb = NativeStore.searchVodHtmlOrSsrFallback(
                    siteName = site.name,
                    rawBaseUrl = site.baseUrl,
                    keyword = kw,
                    useProxy = site.useProxy,
                    customSearchTemplate = searchTpl,
                    homePageUrl = site.homePageUrl,
                    searchTemplateLocked = site.searchTemplateLocked,
                    dynamicPlayerEndpoint = site.dynamicPlayerEndpoint,
                )
                if (fb.ok && fb.items.isNotEmpty()) {
                    fb.items.firstOrNull { it.title.contains(kw, ignoreCase = true) } ?: fb.items.first()
                } else {
                    null
                }
            }
        }

        if (targetItem == null) {
            return LinkedVodTestReport(
                ok = false,
                matchedTitle = cleanQuery.ifBlank { site.name },
                detailUrl = "",
                lineResults = emptyList(),
                elapsedMs = System.currentTimeMillis() - t0,
                summary = "未检索到匹配片目（可尝试指定详情页 URL 或更换联动片名）",
            )
        }

        val enriched = if (targetItem.playLines.isEmpty() && targetItem.detailUrl.isNotBlank()) {
            NativeStore.fetchVodItemDetail(targetItem, site.useProxy)
        } else {
            targetItem
        }

        val results = ArrayList<LinkedLineStreamResult>()
        val lines = enriched.playLines.take(5)
        if (lines.isNotEmpty()) {
            for (line in lines) {
                val ep = line.episodes.firstOrNull() ?: continue
                if (NativeStore.isDirectMediaUrl(ep.url)) {
                    results.add(
                        LinkedLineStreamResult(
                            lineName = line.lineName,
                            episodeTitle = ep.name,
                            episodeUrl = ep.url,
                            ok = true,
                            streams = listOf(ep.url),
                            methods = listOf("直接直链"),
                        )
                    )
                } else {
                    val rep = runFastEpisodeDecryptPipeline(site, ep.url)
                    results.add(
                        LinkedLineStreamResult(
                            lineName = line.lineName,
                            episodeTitle = ep.name,
                            episodeUrl = ep.url,
                            ok = rep.ok,
                            streams = rep.streams,
                            methods = rep.methods,
                            error = if (rep.blockedByChallenge) "遇到人机验证拦截" else if (!rep.ok) "未检测到有效媒体流" else "",
                        )
                    )
                }
            }
        } else {
            val probeUrl = enriched.detailUrl.ifBlank { cleanDetail }
            if (probeUrl.isNotBlank()) {
                val rep = runFastEpisodeDecryptPipeline(site, probeUrl)
                results.add(
                    LinkedLineStreamResult(
                        lineName = "默认线路",
                        episodeTitle = enriched.title,
                        episodeUrl = probeUrl,
                        ok = rep.ok,
                        streams = rep.streams,
                        methods = rep.methods,
                        error = if (rep.blockedByChallenge) "遇到人机验证拦截" else if (!rep.ok) "详情页暂未直出流媒体" else "",
                    )
                )
            }
        }

        val elapsed = System.currentTimeMillis() - t0
        val okCount = results.count { it.ok }
        return LinkedVodTestReport(
            ok = okCount > 0,
            matchedTitle = enriched.title.ifBlank { targetItem.title },
            detailUrl = enriched.detailUrl.ifBlank { targetItem.detailUrl },
            lineResults = results,
            elapsedMs = elapsed,
            summary = if (results.isEmpty()) {
                "已命中「${enriched.title}」，但未解析到播放线路"
            } else {
                "「${enriched.title}」共测 ${results.size} 条线路，$okCount 条直解可播 · ${elapsed}ms"
            },
        )
    }

    // =========================================================================
    // ITEM 11: Live Subtitle Style & Cloud Translation Preferences
    // =========================================================================

    data class NativeSubtitleStylePrefs(
        val fontSizeSp: Float = 16f, // 12..28sp
        val bottomMarginDp: Int = 26, // 4..140dp
        val bgOpacity: Float = 0.72f, // 0.0..0.95
        val translateProviderMode: String = LiveSubtitleEngine.TRANSLATE_MODE_AUTO,
        val customTranslateEndpoint: String = "",
        val customTranslateApiKey: String = "",
    )

    fun getSubtitleStylePrefs(context: Context): NativeSubtitleStylePrefs {
        return try {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS_ADVANCED, Context.MODE_PRIVATE)
                .getString(KEY_SUBTITLE_STYLE, null)
            if (raw.isNullOrBlank()) return NativeSubtitleStylePrefs()
            val o = JSONObject(raw)
            NativeSubtitleStylePrefs(
                fontSizeSp = o.optDouble("fontSizeSp", 16.0).toFloat().coerceIn(12f, 28f),
                bottomMarginDp = o.optInt("bottomMarginDp", 26).coerceIn(4, 140),
                bgOpacity = o.optDouble("bgOpacity", 0.72).toFloat().coerceIn(0f, 0.95f),
                translateProviderMode = o.optString("translateProviderMode", LiveSubtitleEngine.TRANSLATE_MODE_AUTO),
                customTranslateEndpoint = o.optString("customTranslateEndpoint", ""),
                customTranslateApiKey = o.optString("customTranslateApiKey", ""),
            )
        } catch (_: Throwable) {
            NativeSubtitleStylePrefs()
        }
    }

    fun saveSubtitleStylePrefs(context: Context, prefs: NativeSubtitleStylePrefs) {
        val obj = JSONObject().apply {
            put("fontSizeSp", prefs.fontSizeSp.coerceIn(12f, 28f).toDouble())
            put("bottomMarginDp", prefs.bottomMarginDp.coerceIn(4, 140))
            put("bgOpacity", prefs.bgOpacity.coerceIn(0f, 0.95f).toDouble())
            put("translateProviderMode", prefs.translateProviderMode)
            put("customTranslateEndpoint", prefs.customTranslateEndpoint.trim())
            put("customTranslateApiKey", prefs.customTranslateApiKey.trim())
        }
        context.applicationContext
            .getSharedPreferences(PREFS_ADVANCED, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SUBTITLE_STYLE, obj.toString())
            .apply()
        LiveSubtitleEngine.setTranslationConfig(
            prefs.translateProviderMode,
            prefs.customTranslateEndpoint,
            prefs.customTranslateApiKey,
        )
    }

    fun applySubtitleTranslationConfig(context: Context) {
        val p = getSubtitleStylePrefs(context)
        LiveSubtitleEngine.setTranslationConfig(
            p.translateProviderMode,
            p.customTranslateEndpoint,
            p.customTranslateApiKey,
        )
    }
}
