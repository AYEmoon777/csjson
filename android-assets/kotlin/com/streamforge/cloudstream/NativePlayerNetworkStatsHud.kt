package com.streamforge.cloudstream

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

enum class NativeNetworkHealthLevel {
    EXCELLENT,
    GOOD,
    DEGRADED,
    POOR,
    PROBING,
}

private data class NativeNetProbeSnapshot(
    val rttMs: Int? = null,
    val jitterMs: Int = 0,
    val proxyPingMs: Int? = null,
    val proxyReachable: Boolean? = null,
    val httpStatus: Int? = null,
    val cdnVendor: String = "检测中...",
    val cdnPop: String = "",
    val cacheStatus: String = "",
    val resolvedIp: String = "",
    val errorText: String = "",
)

private data class NativePlayerEngineTelemetry(
    val bufferAheadSec: Float = 0f,
    val bufferedPct: Int = 0,
    val resolutionLabel: String = "--",
    val fpsLabel: String = "",
    val videoCodecLabel: String = "--",
    val audioCodecLabel: String = "--",
    val bitrateKbps: Int = 0,
    val droppedFrames: Int = 0,
    val renderedFrames: Int = 0,
    val playbackSpeed: Float = 1f,
    val volumePct: Int = 100,
    val stateLabel: String = "准备中",
)

private fun extractHostSafe(rawUrl: String): String {
    return try {
        Uri.parse(rawUrl).host.orEmpty().ifBlank { "local" }
    } catch (_: Throwable) {
        "local"
    }
}

private fun detectNativeCdnInfo(
    host: String,
    conn: HttpURLConnection?,
): Triple<String, String, String> {
    val h = host.lowercase(Locale.US)
    val cfRay = conn?.getHeaderField("CF-Ray").orEmpty()
    val cfCache = conn?.getHeaderField("CF-Cache-Status").orEmpty()
    val amzPop = conn?.getHeaderField("X-Amz-Cf-Pop").orEmpty()
    val xCache = conn?.getHeaderField("X-Cache").orEmpty().ifBlank { cfCache }
    val via = conn?.getHeaderField("Via").orEmpty()
    val server = conn?.getHeaderField("Server").orEmpty()
    val servedBy = conn?.getHeaderField("X-Served-By").orEmpty()

    var vendor = "源站直出"
    var pop = ""
    when {
        cfRay.isNotBlank() || server.contains("cloudflare", ignoreCase = true) || h.contains("cloudflare") -> {
            vendor = "Cloudflare"
            val parts = cfRay.split("-")
            if (parts.size >= 2) pop = parts.last().uppercase(Locale.US).take(6)
        }
        amzPop.isNotBlank() || h.contains("cloudfront.net") || via.contains("cloudfront", ignoreCase = true) -> {
            vendor = "AWS CloudFront"
            pop = amzPop.uppercase(Locale.US).take(6)
        }
        servedBy.isNotBlank() || h.contains("fastly") || via.contains("varnish", ignoreCase = true) -> {
            vendor = "Fastly"
            val match = Regex("cache-([A-Za-z0-9]+)", RegexOption.IGNORE_CASE).find(servedBy)
            if (match != null) pop = match.groupValues[1].uppercase(Locale.US).take(6)
        }
        h.contains("akamai") || server.contains("akamai", ignoreCase = true) -> vendor = "Akamai"
        h.contains("b-cdn.net") || server.contains("bunny", ignoreCase = true) -> vendor = "BunnyCDN"
        h.contains("alicdn") || h.contains("aliyuncs") || server.contains("tengine", ignoreCase = true) -> vendor = "阿里云 CDN"
        h.contains("myqcloud") || h.contains("qcloud") || h.contains("gtimg") -> vendor = "腾讯云 EdgeOne"
        h.contains("cdn") || h.contains("edge") || h.contains("hls") || h.contains("stream") -> vendor = "媒体边缘 CDN"
        server.isNotBlank() -> vendor = server.substringBefore('/').take(20)
    }

    val cacheTag = when {
        xCache.contains("hit", ignoreCase = true) -> "HIT"
        xCache.contains("miss", ignoreCase = true) -> "MISS"
        xCache.contains("bypass", ignoreCase = true) || xCache.contains("dynamic", ignoreCase = true) -> "BYPASS"
        xCache.isNotBlank() -> xCache.uppercase(Locale.US).take(10)
        else -> ""
    }
    return Triple(vendor, pop, cacheTag)
}

private fun executeNativeNodeProbe(
    streamUrl: String,
    referer: String,
    useProxy: Boolean,
): NativeNetProbeSnapshot {
    val cleanUrl = streamUrl.trim()
    val host = extractHostSafe(cleanUrl)
    val shouldUseProxy = ProxyRouter.shouldProxy(useProxy)

    // 1. Measure local SOCKS5 proxy port TCP handshake if proxy routing is active
    var proxyPingMs: Int? = null
    var proxyReachable: Boolean? = null
    if (shouldUseProxy) {
        val pHost = ProxyRouter.getHost().orEmpty().ifBlank { "127.0.0.1" }
        val pPort = ProxyRouter.getPort()
        if (pPort in 1..65535) {
            val pt0 = System.nanoTime()
            val sock = Socket()
            try {
                sock.connect(InetSocketAddress(pHost, pPort), 1600)
                proxyPingMs = max(1, ((System.nanoTime() - pt0) / 1_000_000L).toInt())
                proxyReachable = true
            } catch (_: Throwable) {
                proxyPingMs = null
                proxyReachable = false
            } finally {
                try { sock.close() } catch (_: Throwable) {}
            }
        }
    }

    // 2. Resolve edge IP when not going through remote SOCKS5 DNS
    val resolvedIp = if (!shouldUseProxy && host.isNotBlank() && host != "local") {
        try {
            InetAddress.getByName(host).hostAddress.orEmpty()
        } catch (_: Throwable) {
            ""
        }
    } else {
        ""
    }

    if (!cleanUrl.startsWith("http://", ignoreCase = true) && !cleanUrl.startsWith("https://", ignoreCase = true)) {
        return NativeNetProbeSnapshot(
            proxyPingMs = proxyPingMs,
            proxyReachable = proxyReachable,
            cdnVendor = "本地流",
            resolvedIp = resolvedIp,
        )
    }

    // 3. Lightweight HTTP HEAD (with Range GET fallback) through ProxyRouter to measure real TTFB RTT & CDN headers
    val t0 = System.nanoTime()
    var conn: HttpURLConnection? = null
    return try {
        val urlObj = URL(cleanUrl)
        conn = ProxyRouter.openConnection(urlObj, useProxy).apply {
            requestMethod = "HEAD"
            connectTimeout = 4500
            readTimeout = 4500
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
            if (referer.isNotBlank()) setRequestProperty("Referer", referer)
        }
        var code = conn.responseCode
        if (code == 405 || code == 501) {
            conn.disconnect()
            conn = ProxyRouter.openConnection(urlObj, useProxy).apply {
                requestMethod = "GET"
                connectTimeout = 4500
                readTimeout = 4500
                instanceFollowRedirects = true
                setRequestProperty("Range", "bytes=0-1023")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                if (referer.isNotBlank()) setRequestProperty("Referer", referer)
            }
            code = conn.responseCode
        }
        val rtt = max(1, ((System.nanoTime() - t0) / 1_000_000L).toInt())
        val (vendor, pop, cacheTag) = detectNativeCdnInfo(host, conn)
        NativeNetProbeSnapshot(
            rttMs = rtt,
            proxyPingMs = proxyPingMs,
            proxyReachable = proxyReachable,
            httpStatus = code,
            cdnVendor = vendor,
            cdnPop = pop,
            cacheStatus = cacheTag,
            resolvedIp = resolvedIp,
            errorText = if (code >= 400) "HTTP $code 受限" else "",
        )
    } catch (t: Throwable) {
        val elapsed = max(1, ((System.nanoTime() - t0) / 1_000_000L).toInt())
        val (vendor, pop, _) = detectNativeCdnInfo(host, null)
        NativeNetProbeSnapshot(
            rttMs = elapsed,
            proxyPingMs = proxyPingMs,
            proxyReachable = proxyReachable,
            cdnVendor = vendor,
            cdnPop = pop,
            resolvedIp = resolvedIp,
            errorText = when {
                proxyReachable == false -> "代理端口不可达"
                t is java.net.SocketTimeoutException -> "节点超时 (>4.5s)"
                else -> (t.message ?: t.javaClass.simpleName).take(22)
            },
        )
    } finally {
        try { conn?.disconnect() } catch (_: Throwable) {}
    }
}

private fun classifyNativeHealth(
    probe: NativeNetProbeSnapshot,
    bufferAheadSec: Float,
    playbackError: String,
): NativeNetworkHealthLevel {
    if (playbackError.isNotBlank() || probe.proxyReachable == false || probe.errorText.isNotBlank()) {
        return NativeNetworkHealthLevel.POOR
    }
    val rtt = probe.rttMs ?: return NativeNetworkHealthLevel.PROBING
    return when {
        rtt <= 180 && bufferAheadSec >= 3.0f -> NativeNetworkHealthLevel.EXCELLENT
        rtt <= 380 && bufferAheadSec >= 1.2f -> NativeNetworkHealthLevel.GOOD
        rtt <= 800 -> NativeNetworkHealthLevel.DEGRADED
        else -> NativeNetworkHealthLevel.POOR
    }
}

@Composable
private fun NativeMiniSparkline(
    values: List<Float>,
    color: Color,
    maxHint: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.width(74.dp).height(18.dp)) {
        val safe = if (values.isEmpty()) listOf(0f) else values
        val maxVal = max(maxHint, safe.maxOrNull() ?: 1f).coerceAtLeast(1f)
        val w = size.width
        val h = size.height
        val linePath = Path()
        val fillPath = Path()
        val step = if (safe.size > 1) w / (safe.size - 1).toFloat() else w
        safe.forEachIndexed { idx, v ->
            val x = if (safe.size > 1) idx * step else w
            val norm = (v.coerceIn(0f, maxVal) / maxVal)
            val y = h - 2f - norm * (h - 4f)
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(0f, h)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        if (safe.size == 1) {
            linePath.moveTo(0f, h - 2f)
            linePath.lineTo(w, h - 2f)
            fillPath.moveTo(0f, h)
            fillPath.lineTo(0f, h - 2f)
            fillPath.lineTo(w, h - 2f)
        }
        fillPath.lineTo(w, h)
        fillPath.close()
        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0.02f)),
            ),
        )
        drawPath(
            path = linePath,
            color = color,
            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
fun NativePlayerNetworkStatsHud(
    open: Boolean,
    onClose: () -> Unit,
    exoPlayer: ExoPlayer,
    streamUrl: String,
    referer: String,
    useProxy: Boolean,
    isHls: Boolean,
    usingLocalProxy: Boolean,
    playbackError: String = "",
    onHealthChanged: (NativeNetworkHealthLevel) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (!open) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val host = remember(streamUrl) { extractHostSafe(streamUrl) }
    var probe by remember(streamUrl) { mutableStateOf(NativeNetProbeSnapshot()) }
    var rttHistory by remember(streamUrl) { mutableStateOf<List<Float>>(emptyList()) }
    var bufferHistory by remember(streamUrl) { mutableStateOf<List<Float>>(emptyList()) }
    var isProbing by remember { mutableStateOf(false) }
    var manualProbeTick by remember { mutableIntStateOf(0) }
    var engine by remember { mutableStateOf(NativePlayerEngineTelemetry()) }

    // 1. Sample ExoPlayer real buffer, codecs, resolution, bitrate & dropped frames every 1s
    LaunchedEffect(open, exoPlayer) {
        while (open) {
            try {
                val cur = max(0L, exoPlayer.currentPosition)
                val bufPos = max(cur, exoPlayer.bufferedPosition)
                val aheadSec = ((bufPos - cur).toFloat() / 1000f).coerceAtLeast(0f)
                val vf = exoPlayer.videoFormat
                val af = exoPlayer.audioFormat
                val vdc = exoPlayer.videoDecoderCounters
                val res = if (vf != null && vf.width > 0 && vf.height > 0) "${vf.width}×${vf.height}" else "--"
                val fps = if (vf != null && vf.frameRate > 1f) "@${vf.frameRate.roundToInt()}fps" else ""
                val vCodec = vf?.codecs?.substringBefore('.')?.ifBlank { null }
                    ?: vf?.sampleMimeType?.substringAfter('/')?.uppercase(Locale.US)
                    ?: "--"
                val aCodec = af?.sampleMimeType?.substringAfter('/')?.uppercase(Locale.US) ?: "--"
                val bitrate = max(0, (vf?.bitrate ?: 0) / 1000)
                val stateStr = when (exoPlayer.playbackState) {
                    Player.STATE_BUFFERING -> "缓冲中"
                    Player.STATE_READY -> if (exoPlayer.isPlaying) "播放中" else "已暂停"
                    Player.STATE_ENDED -> "已播完"
                    else -> "空闲"
                }
                engine = NativePlayerEngineTelemetry(
                    bufferAheadSec = aheadSec,
                    bufferedPct = exoPlayer.bufferedPercentage.coerceIn(0, 100),
                    resolutionLabel = res,
                    fpsLabel = fps,
                    videoCodecLabel = vCodec,
                    audioCodecLabel = aCodec,
                    bitrateKbps = bitrate,
                    droppedFrames = vdc?.droppedBufferCount ?: 0,
                    renderedFrames = vdc?.renderedOutputBufferCount ?: 0,
                    playbackSpeed = exoPlayer.playbackParameters.speed,
                    volumePct = (exoPlayer.volume * 100f).roundToInt().coerceIn(0, 100),
                    stateLabel = stateStr,
                )
                bufferHistory = (bufferHistory + aheadSec).takeLast(18)
            } catch (_: Throwable) {
            }
            delay(1000L)
        }
    }

    // 2. Real background HTTP/Proxy/CDN node RTT probe every 4s (and immediately on open/manual refresh)
    LaunchedEffect(open, streamUrl, useProxy, manualProbeTick) {
        while (open) {
            isProbing = true
            val res = withContext(Dispatchers.IO) {
                executeNativeNodeProbe(streamUrl, referer, useProxy)
            }
            val nextHist = if (res.rttMs != null) (rttHistory + res.rttMs.toFloat()).takeLast(18) else rttHistory
            val jitter = if (nextHist.size >= 2) {
                var sum = 0f
                for (i in 1 until nextHist.size) {
                    sum += abs(nextHist[i] - nextHist[i - 1])
                }
                (sum / (nextHist.size - 1)).roundToInt()
            } else 0
            rttHistory = nextHist
            probe = res.copy(jitterMs = jitter)
            isProbing = false
            delay(4000L)
        }
    }

    val health = classifyNativeHealth(probe, engine.bufferAheadSec, playbackError)
    LaunchedEffect(health) {
        onHealthChanged(health)
    }

    val healthLabel = when (health) {
        NativeNetworkHealthLevel.EXCELLENT -> "极佳"
        NativeNetworkHealthLevel.GOOD -> "良好"
        NativeNetworkHealthLevel.DEGRADED -> "波动"
        NativeNetworkHealthLevel.POOR -> "受阻"
        NativeNetworkHealthLevel.PROBING -> "测速中"
    }
    val healthColor = when (health) {
        NativeNetworkHealthLevel.EXCELLENT -> Color(0xFF34D399)
        NativeNetworkHealthLevel.GOOD -> Color(0xFF38BDF8)
        NativeNetworkHealthLevel.DEGRADED -> Color(0xFFFBBF24)
        NativeNetworkHealthLevel.POOR -> Color(0xFFFB7185)
        NativeNetworkHealthLevel.PROBING -> Color(0xFF22D3EE)
    }

    val proxyRouteText = remember(useProxy, probe.proxyPingMs, probe.proxyReachable) {
        if (ProxyRouter.shouldProxy(useProxy)) {
            val ep = "${ProxyRouter.getHost()}:${ProxyRouter.getPort()}"
            when (probe.proxyReachable) {
                true -> "SOCKS5 $ep (${probe.proxyPingMs ?: 1}ms)"
                false -> "SOCKS5 $ep (不可达)"
                null -> "SOCKS5 $ep"
            }
        } else {
            "直连上游 CDN"
        }
    }

    Surface(
        color = Color(0xE8070C1A),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, healthColor.copy(alpha = 0.42f)),
        shadowElevation = 12.dp,
        modifier = modifier
            .widthIn(min = 248.dp, max = 320.dp)
            .heightIn(max = 260.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {},
    ) {
        Column {
            // Top luminous aurora accent bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.8.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color(0xFF38BDF8),
                                Color(0xFFA78BFA),
                                Color(0xFF34D399),
                            ),
                        ),
                    ),
            )

            Column(
                modifier = Modifier
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Header row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = StreamForgeIcons.Activity,
                            contentDescription = null,
                            tint = healthColor,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "网络与 CDN 详情",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Surface(
                            color = healthColor.copy(alpha = 0.18f),
                            border = BorderStroke(0.8.dp, healthColor.copy(alpha = 0.55f)),
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                text = healthLabel,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = healthColor,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Surface(
                            color = Color.White.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(5.dp),
                            modifier = Modifier.clickable(enabled = !isProbing) {
                                manualProbeTick++
                            },
                        ) {
                            Text(
                                text = if (isProbing) "测速..." else "重测",
                                fontSize = 9.5.sp,
                                color = Color(0xFF7DD3FC),
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                        Surface(
                            color = Color.White.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(5.dp),
                            modifier = Modifier.clickable {
                                scope.launch {
                                    val report = buildString {
                                        appendLine("[云流源工坊 · 播放器网络与节点诊断]")
                                        appendLine("健康状态: $healthLabel | 延迟: ${probe.rttMs?.let { "${it}ms" } ?: "--"} (抖动 ±${probe.jitterMs}ms)")
                                        appendLine("代理路由: $proxyRouteText${if (usingLocalProxy) " + LocalMediaProxy" else ""}")
                                        appendLine("CDN 节点: ${probe.cdnVendor}${if (probe.cdnPop.isNotBlank()) " · ${probe.cdnPop}" else ""}${if (probe.cacheStatus.isNotBlank()) " [${probe.cacheStatus}]" else ""}")
                                        appendLine("节点主机: $host${if (probe.resolvedIp.isNotBlank()) " (${probe.resolvedIp})" else ""}")
                                        appendLine("HTTP/协议: ${probe.httpStatus ?: "--"} · ${if (isHls) "HLS" else "MP4"}")
                                        appendLine("画质/编码: ${engine.resolutionLabel}${engine.fpsLabel} · ${engine.videoCodecLabel}/${engine.audioCodecLabel} · ${if (engine.bitrateKbps > 0) "${engine.bitrateKbps} kbps" else "--"}")
                                        appendLine("缓冲/丢帧: ${String.format(Locale.US, "%.1fs", engine.bufferAheadSec)} (${engine.bufferedPct}%) · 丢帧 ${engine.droppedFrames}/${engine.renderedFrames}")
                                        appendLine("直链: $streamUrl")
                                    }
                                    try {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("播放诊断", report))
                                        Toast.makeText(context, "已复制网络节点诊断信息", Toast.LENGTH_SHORT).show()
                                    } catch (_: Throwable) {
                                    }
                                }
                            },
                        ) {
                            Text(
                                text = "复制",
                                fontSize = 9.5.sp,
                                color = Color(0xFFE2E8F0),
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clickable { onClose() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Close,
                                contentDescription = "关闭网络详情",
                                tint = Color(0xFFCBD5E1),
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }

                // Dual Sparkline Cards (RTT + Buffer Health)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        color = Color.White.copy(alpha = 0.05f),
                        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.10f)),
                        shape = RoundedCornerShape(7.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("延迟 RTT", fontSize = 9.sp, color = Color(0xFF94A3B8))
                                Text(
                                    text = probe.rttMs?.let { "${it}ms" } ?: "--",
                                    fontSize = 9.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = healthColor,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                NativeMiniSparkline(
                                    values = rttHistory,
                                    color = healthColor,
                                    maxHint = 320f,
                                )
                                Text(
                                    text = "±${probe.jitterMs}",
                                    fontSize = 8.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFF94A3B8),
                                )
                            }
                        }
                    }

                    Surface(
                        color = Color.White.copy(alpha = 0.05f),
                        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.10f)),
                        shape = RoundedCornerShape(7.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("缓冲余量", fontSize = 9.sp, color = Color(0xFF94A3B8))
                                Text(
                                    text = String.format(Locale.US, "%.1fs", engine.bufferAheadSec),
                                    fontSize = 9.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF38BDF8),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                NativeMiniSparkline(
                                    values = bufferHistory,
                                    color = Color(0xFF38BDF8),
                                    maxHint = 20f,
                                )
                                Text(
                                    text = engine.stateLabel,
                                    fontSize = 8.5.sp,
                                    color = Color(0xFF94A3B8),
                                )
                            }
                        }
                    }
                }

                // Detailed Telemetry Rows
                NativeNetStatRow(
                    label = "代理通道",
                    value = proxyRouteText,
                    valueColor = when {
                        probe.proxyReachable == false -> Color(0xFFFB7185)
                        ProxyRouter.shouldProxy(useProxy) -> Color(0xFFC4B5FD)
                        else -> Color(0xFFE2E8F0)
                    },
                )
                NativeNetStatRow(
                    label = "CDN 节点",
                    value = buildString {
                        append(probe.cdnVendor)
                        if (probe.cdnPop.isNotBlank()) append(" · ${probe.cdnPop}")
                        if (probe.cacheStatus.isNotBlank()) append(" [${probe.cacheStatus}]")
                    },
                    valueColor = Color(0xFF7DD3FC),
                )
                NativeNetStatRow(
                    label = "节点主机",
                    value = if (probe.resolvedIp.isNotBlank()) "$host (${probe.resolvedIp})" else host,
                    valueColor = Color(0xFFE2E8F0),
                )
                NativeNetStatRow(
                    label = "HTTP / 协议",
                    value = buildString {
                        if (probe.errorText.isNotBlank()) {
                            append(probe.errorText)
                        } else {
                            append(probe.httpStatus?.toString() ?: "--")
                        }
                        append(" · ")
                        append(if (isHls) "HLS" else "MP4")
                        if (usingLocalProxy) append(" · 本地代理")
                    },
                    valueColor = if (probe.errorText.isNotBlank()) Color(0xFFFDA4AF) else Color(0xFFCBD5E1),
                )
                NativeNetStatRow(
                    label = "画质 / 编码",
                    value = buildString {
                        append(engine.resolutionLabel)
                        append(engine.fpsLabel)
                        append(" · ")
                        append(engine.videoCodecLabel)
                        append("/")
                        append(engine.audioCodecLabel)
                        if (engine.bitrateKbps > 0) append(" · ${engine.bitrateKbps}k")
                    },
                    valueColor = Color(0xFF6EE7B7),
                )
                NativeNetStatRow(
                    label = "丢帧 / 倍速",
                    value = "${engine.droppedFrames}/${engine.renderedFrames} · ${String.format(Locale.US, "%.2fx", engine.playbackSpeed)} · 音量 ${engine.volumePct}%",
                    valueColor = if (engine.droppedFrames > 15) Color(0xFFFDE047) else Color(0xFFCBD5E1),
                )
            }
        }
    }
}

@Composable
private fun NativeNetStatRow(
    label: String,
    value: String,
    valueColor: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 9.5.sp,
            color = Color(0xFF94A3B8),
            maxLines = 1,
        )
        Text(
            text = value,
            fontSize = 9.5.sp,
            fontFamily = FontFamily.Monospace,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
    }
}
