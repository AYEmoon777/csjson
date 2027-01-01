package com.streamforge.cloudstream

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import java.net.URL
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Exact Compose port of Web `VideoTitleInfoCard.tsx`:
 * - Crisp white 52dp min-height strip flush beneath the top-docked player.
 * - Inline indigo episode badge + 2-line compact bold title + rotating chevron circle.
 * - Tapping opens the unified docked VideoDetailDrawer.
 * - Pulling down > 18dp vertically smoothly drives Portrait Fullscreen without stealing taps.
 */
@Composable
fun NativeVideoTitleInfoCard(
    title: String,
    episodeBadge: String,
    subtitleMeta: String = "",
    drawerOpen: Boolean,
    onToggleDrawer: () -> Unit,
    onPullDownStart: () -> Unit,
    onPullDownDeltaDp: (Float) -> Unit,
    onPullDownEnd: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val latestOnToggleDrawer by rememberUpdatedState(onToggleDrawer)
    val latestOnPullDownStart by rememberUpdatedState(onPullDownStart)
    val latestOnPullDownDeltaDp by rememberUpdatedState(onPullDownDeltaDp)
    val latestOnPullDownEnd by rememberUpdatedState(onPullDownEnd)
    val chevronRot by animateFloatAsState(
        targetValue = if (drawerOpen) 180f else 0f,
        animationSpec = tween(durationMillis = 260),
        label = "yt_title_chevron_rot",
    )

    Surface(
        color = StreamForgeLightColors.White,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startX = down.position.x
                    val startY = down.position.y
                    val startTime = System.currentTimeMillis()
                    var pulledDown = false
                    var lastY = startY
                    var totalDyDp = 0f

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (pulledDown) {
                                latestOnPullDownEnd(totalDyDp)
                            } else if (System.currentTimeMillis() - startTime < 750L) {
                                val distPx = abs(change.position.x - startX) + abs(change.position.y - startY)
                                if (distPx < with(density) { 18.dp.toPx() }) {
                                    latestOnToggleDrawer()
                                }
                            }
                            break
                        }
                        val dxPx = change.position.x - startX
                        val dyPx = change.position.y - startY
                        val dyDp = dyPx / density.density
                        if (!pulledDown) {
                            if (dyDp > 18f && abs(dyPx) >= abs(dxPx) * 1.15f) {
                                pulledDown = true
                                latestOnPullDownStart()
                                totalDyDp = dyDp
                                latestOnPullDownDeltaDp(dyDp)
                                change.consume()
                            }
                        } else {
                            val stepDp = (change.position.y - lastY) / density.density
                            totalDyDp = max(0f, totalDyDp + stepDp)
                            latestOnPullDownDeltaDp(totalDyDp)
                            change.consume()
                        }
                        lastY = change.position.y
                    }
                }
            },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (episodeBadge.isNotBlank()) {
                            Surface(
                                color = Color(0xFF4F46E5),
                                shape = RoundedCornerShape(4.dp),
                            ) {
                                Text(
                                    text = episodeBadge,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.White,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                )
                            }
                        }
                        Text(
                            text = title.ifBlank { "正在播放" },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 19.sp,
                            color = StreamForgeLightColors.Slate900,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (subtitleMeta.isNotBlank()) {
                        Text(
                            text = subtitleMeta,
                            fontSize = 10.5.sp,
                            color = StreamForgeLightColors.Slate500,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Surface(
                    color = StreamForgeLightColors.Slate100,
                    shape = CircleShape,
                    modifier = Modifier.size(28.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = StreamForgeIcons.ChevronDown,
                            contentDescription = if (drawerOpen) "收起详情" else "展开详情",
                            tint = StreamForgeLightColors.Slate600,
                            modifier = Modifier
                                .size(15.dp)
                                .graphicsLayer { rotationZ = chevronRot },
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = StreamForgeLightColors.Slate200)
        }
    }
}

private data class DrawerGroupedLink(
    val key: String,
    val label: String,
    val value: String,
    val canOpenBrowser: Boolean = false,
)

/**
 * Unified docked VideoDetailDrawer anchored flush to the top-docked player's bottom edge
 * (1:1 port of Web docked `VideoDetailDrawer.tsx` with 3-col metrics, multi-line 线路 switcher,
 * lossless slice/reel trigger, stream diagnostics, plot/tags, and grouped 连接 links).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NativeDockedVideoDetailDrawer(
    session: NativeYoutubePlayerSession,
    historyItem: NativeWatchHistoryItem?,
    tagColorMap: Map<String, Int>,
    positionMs: Long,
    durationMs: Long,
    videoWidth: Int,
    videoHeight: Int,
    regionHeightDp: Float,
    sliceCount: Int = 0,
    resolvingEpUrl: String = "",
    onClose: () -> Unit,
    onReplayFromStart: () -> Unit,
    onOpenLandscapeFullscreen: () -> Unit,
    onOpenSlicesSheet: () -> Unit,
    onMinimize: () -> Unit,
    onOpenExternalPlayer: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    onRecaptureStream: () -> Unit,
    onUpdateTags: (String, List<String>) -> Unit,
    onSelectLineEpisode: (lineIdx: Int, lineName: String, epIdx: Int, epName: String, epUrl: String, lineEpisodes: List<NativeVodEpisode>) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dragOffsetDp = remember { Animatable(0f) }
    var newTagInput by remember { mutableStateOf("") }
    var copiedLinkKey by remember { mutableStateOf<String?>(null) }

    val playLines = remember(session.playLinesJson, session.playlistJson, session.lineName) {
        val parsedLines = NativeStore.parseVodPlayLinesJson(session.playLinesJson)
        if (parsedLines.isNotEmpty()) {
            parsedLines
        } else {
            val fallbackEps = parseYoutubePlaylistFullEpisodes(session.playlistJson)
            if (fallbackEps.isNotEmpty()) {
                listOf(
                    NativeVodPlayLine(
                        lineName = session.lineName.ifBlank { "默认播放线" },
                        episodes = fallbackEps,
                        hasDirectStream = fallbackEps.any { NativeStore.isDirectMediaUrl(it.url) },
                    )
                )
            } else {
                emptyList()
            }
        }
    }

    var selectedLineIdx by remember(session.playLinesJson, session.activeLineIndex) {
        mutableIntStateOf(
            if (playLines.isEmpty()) 0 else session.activeLineIndex.coerceIn(0, playLines.lastIndex)
        )
    }

    val currentTags = remember(historyItem?.tags) { historyItem?.tags.orEmpty() }
    val linkAnalysis = remember(session.streamUrl, session.referer, session.cookie) {
        if (session.streamUrl.isNotBlank()) {
            NativeVideoSpecsAndProfileEngine.analyzeStreamLink(
                streamUrl = session.streamUrl,
                referer = session.referer,
                cookie = session.cookie,
            )
        } else null
    }
    val ratioText = remember(videoWidth, videoHeight) {
        NativeYoutubeGeometry.formatAspectRatioLabel(videoWidth, videoHeight)
    }
    val resLabel = remember(videoWidth, videoHeight, historyItem?.resolutionLabel) {
        when {
            videoWidth > 16 && videoHeight > 16 -> "${videoWidth}×${videoHeight}"
            !historyItem?.resolutionLabel.isNullOrBlank() -> historyItem?.resolutionLabel.orEmpty()
            else -> ""
        }
    }
    val pageTarget = remember(session.pageUrl, session.detailUrl) {
        session.pageUrl.trim().ifBlank { session.detailUrl.trim() }
    }
    val siteHost = remember(pageTarget, session.referer, session.streamUrl) {
        NativeStore.extractHost(pageTarget.ifBlank { session.referer }.ifBlank { session.streamUrl })
    }
    val pct = remember(positionMs, durationMs, historyItem?.completed) {
        when {
            historyItem?.completed == true -> 100
            durationMs > 0L -> ((positionMs.toFloat() / durationMs.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
            else -> ((historyItem?.progressRatio ?: 0.0) * 100.0).roundToInt().coerceIn(0, 100)
        }
    }
    val effectiveDurMs = remember(durationMs, historyItem?.durationSeconds) {
        if (durationMs > 0L) durationMs else ((historyItem?.durationSeconds ?: 0.0) * 1000.0).toLong()
    }
    val remainingMs = max(0L, effectiveDurMs - positionMs)

    val groupedLinks = remember(session.streamUrl, session.pageUrl, session.detailUrl, session.referer, session.origin) {
        val list = ArrayList<DrawerGroupedLink>(5)
        val cleanStream = session.streamUrl.trim()
        val cleanPage = session.pageUrl.trim()
        val cleanDetail = session.detailUrl.trim()
        val cleanRef = session.referer.trim()
        val refUrl = cleanPage.ifBlank { cleanDetail }.ifBlank { cleanRef }
        val originBase = session.origin.trim().ifBlank {
            if (refUrl.startsWith("http", ignoreCase = true)) {
                runCatching {
                    val u = URL(refUrl)
                    if (u.authority.isNullOrBlank()) "" else "${u.protocol}://${u.authority}"
                }.getOrDefault("")
            } else {
                ""
            }
        }
        if (cleanStream.isNotEmpty()) {
            list.add(DrawerGroupedLink("stream", "视频直链", cleanStream, canOpenBrowser = false))
        }
        if (cleanPage.isNotEmpty()) {
            list.add(DrawerGroupedLink("page", "播放页", cleanPage, canOpenBrowser = true))
        }
        if (cleanDetail.isNotEmpty() && cleanDetail != cleanPage) {
            list.add(DrawerGroupedLink("detail", "详情页", cleanDetail, canOpenBrowser = true))
        }
        if (cleanRef.isNotEmpty() && cleanRef != cleanPage && cleanRef != cleanDetail) {
            list.add(DrawerGroupedLink("referer", "Referer", cleanRef, canOpenBrowser = false))
        }
        if (originBase.isNotEmpty() && originBase != cleanPage && originBase != cleanDetail) {
            list.add(DrawerGroupedLink("origin", "源站主页", originBase, canOpenBrowser = true))
        }
        list
    }

    LaunchedEffect(Unit) {
        dragOffsetDp.snapTo(24f)
        dragOffsetDp.animateTo(
            targetValue = 0f,
            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        )
    }

    Surface(
        color = StreamForgeLightColors.White,
        shadowElevation = 6.dp,
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, (dragOffsetDp.value * density.density).roundToInt()) },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Drag-handle header: drag past half the docked region height to dismiss smoothly
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StreamForgeLightColors.White)
                    .pointerInput(regionHeightDp) {
                        detectVerticalDragGestures(
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                val deltaDp = dragAmount / density.density
                                scope.launch {
                                    dragOffsetDp.snapTo(max(0f, dragOffsetDp.value + deltaDp))
                                }
                            },
                            onDragEnd = {
                                scope.launch {
                                    if (NativeYoutubeGeometry.hasDrawerCrossedRegionCenter(dragOffsetDp.value, regionHeightDp)) {
                                        dragOffsetDp.animateTo(
                                            targetValue = regionHeightDp,
                                            animationSpec = tween(180),
                                        )
                                        onClose()
                                    } else {
                                        dragOffsetDp.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium),
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch { dragOffsetDp.animateTo(0f) }
                            },
                        )
                    }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(36.dp)
                        .height(3.5.dp)
                        .clip(CircleShape)
                        .background(StreamForgeLightColors.Slate300),
                )
                Spacer(Modifier.height(5.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "视频详情",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = StreamForgeLightColors.Slate900,
                    )
                    Icon(
                        imageVector = StreamForgeIcons.Close,
                        contentDescription = "关闭视频详情",
                        tint = StreamForgeLightColors.Slate500,
                        modifier = Modifier
                            .size(18.dp)
                            .clickable { onClose() },
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = StreamForgeLightColors.Slate200)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 1. Title Hero + Compact Pills (matching Web VideoDetailDrawer L920-987)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = session.title.ifBlank { session.baseTitle },
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 20.sp,
                        color = StreamForgeLightColors.Slate900,
                    )
                    val siteSubtitle = remember(session.siteName, siteHost, historyItem?.lastWatchedAt) {
                        buildList {
                            val siteTxt = when {
                                session.siteName.isNotBlank() && siteHost.isNotBlank() && !siteHost.contains(session.siteName, true) ->
                                    "${session.siteName} ($siteHost)"
                                session.siteName.isNotBlank() -> session.siteName
                                siteHost.isNotBlank() -> siteHost
                                else -> ""
                            }
                            if (siteTxt.isNotEmpty()) add(siteTxt)
                            val rel = historyItem?.lastWatchedAt?.trim().orEmpty()
                            if (rel.isNotEmpty()) add("最近 $rel")
                        }.joinToString(" · ")
                    }
                    if (siteSubtitle.isNotBlank()) {
                        Text(
                            text = siteSubtitle,
                            fontSize = 11.sp,
                            color = StreamForgeLightColors.Slate500,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        DetailMetaChip(
                            text = if (historyItem?.completed == true) "已看完" else if (effectiveDurMs > 0L) "进度 $pct%" else "播放中",
                            bg = if (historyItem?.completed == true) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Blue50,
                            fg = if (historyItem?.completed == true) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Blue700,
                        )
                        if (session.episodeLabel.isNotBlank()) {
                            DetailMetaChip(session.episodeLabel, Color(0xFFEEF2FF), Color(0xFF4338CA))
                        }
                        val activeLineBadge = session.lineName.ifBlank {
                            playLines.getOrNull(selectedLineIdx)?.lineName.orEmpty()
                        }
                        if (activeLineBadge.isNotBlank()) {
                            DetailMetaChip(activeLineBadge, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate700)
                        }
                        if (resLabel.isNotBlank()) {
                            DetailMetaChip(
                                text = if (ratioText.isNotBlank()) "$resLabel · $ratioText" else resLabel,
                                bg = StreamForgeLightColors.Slate100,
                                fg = StreamForgeLightColors.Slate700,
                            )
                        }
                        DetailMetaChip(
                            text = if (session.isHls) "HLS" else "MP4",
                            bg = StreamForgeLightColors.Slate100,
                            fg = StreamForgeLightColors.Slate700,
                        )
                        if (linkAnalysis != null) {
                            val linkBg = when (linkAnalysis.type) {
                                "static_direct" -> StreamForgeLightColors.Emerald50
                                "header_or_cookie" -> Color(0xFFF0F9FF)
                                else -> StreamForgeLightColors.Amber50
                            }
                            val linkFg = when (linkAnalysis.type) {
                                "static_direct" -> StreamForgeLightColors.Emerald700
                                "header_or_cookie" -> Color(0xFF0369A1)
                                else -> StreamForgeLightColors.Amber700
                            }
                            DetailMetaChip(linkAnalysis.label, linkBg, linkFg)
                        }
                        if (session.useProxy) {
                            DetailMetaChip("SOCKS5 代理", Color(0xFFF5F3FF), Color(0xFF6D28D9))
                        }
                        if (session.score.isNotBlank()) {
                            DetailMetaChip("★ ${session.score}", StreamForgeLightColors.Amber50, StreamForgeLightColors.Amber700)
                        }
                    }
                }

                // 2. Key 3-Column Metrics Strip (matching Web L990-1012)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    DetailMetricCard(
                        value = if (effectiveDurMs > 0L) "$pct%" else "--",
                        label = "观看进度",
                        modifier = Modifier.weight(1f),
                    )
                    DetailMetricCard(
                        value = "${max(1, historyItem?.watchCount ?: 1)}",
                        label = "累计观看",
                        modifier = Modifier.weight(1f),
                    )
                    DetailMetricCard(
                        value = resLabel.ifBlank {
                            when {
                                session.isHls || NativeStore.isHlsStreamUrl(session.streamUrl) -> "HLS"
                                session.streamUrl.contains(".mpd", ignoreCase = true) -> "DASH"
                                Regex("\\.(?:mp4|m4v|mov)(?:[?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(session.streamUrl) -> "MP4"
                                else -> "直链"
                            }
                        },
                        label = "视频规格",
                        modifier = Modifier.weight(1f),
                    )
                }

                // 3. Slim Progress Bar + Time Markers (matching Web L1016-1042)
                if (effectiveDurMs > 0L) {
                    val barRatio = (positionMs.toFloat() / effectiveDurMs.toFloat()).coerceIn(0f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(CircleShape)
                                .background(StreamForgeLightColors.Slate100),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(max(if (positionMs > 0L) 0.03f else 0f, barRatio))
                                    .fillMaxHeight()
                                    .background(
                                        if (historyItem?.completed == true) StreamForgeLightColors.Emerald600
                                        else StreamForgeLightColors.Blue600
                                    ),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = formatYtTime(positionMs),
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Slate800,
                            )
                            if (remainingMs > 1000L && historyItem?.completed != true) {
                                Text(
                                    text = "剩余 ${formatYtTime(remainingMs)}",
                                    fontSize = 10.sp,
                                    color = StreamForgeLightColors.Slate400,
                                )
                            }
                            Text(
                                text = formatYtTime(effectiveDurMs),
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = StreamForgeLightColors.Slate500,
                            )
                        }
                    }
                }

                // 4. Compact Quick Actions Row (incl. 无损切片 / 精华短片 preview!)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = onOpenLandscapeFullscreen,
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Icon(StreamForgeIcons.Maximize2, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("横屏全屏", fontSize = 11.sp)
                    }
                    OutlinedButton(
                        onClick = onOpenSlicesSheet,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color(0xFFC7D2FE)),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color(0xFFEEF2FF)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Icon(StreamForgeIcons.Layers, contentDescription = null, tint = Color(0xFF4338CA), modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (sliceCount > 0) "切片/高光 ($sliceCount)" else "无损切片/高光",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF4338CA),
                        )
                    }
                    OutlinedButton(
                        onClick = onReplayFromStart,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Icon(StreamForgeIcons.RefreshCw, contentDescription = null, tint = StreamForgeLightColors.Slate700, modifier = Modifier.size(12.5.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("从头播", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                    }
                    OutlinedButton(
                        onClick = onOpenExternalPlayer,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Icon(StreamForgeIcons.ExternalLink, contentDescription = null, tint = StreamForgeLightColors.Slate700, modifier = Modifier.size(12.5.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("外部播", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                    }
                    if (pageTarget.isNotBlank()) {
                        OutlinedButton(
                            onClick = { onOpenInBrowser(pageTarget) },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Icon(StreamForgeIcons.Globe, contentDescription = null, tint = StreamForgeLightColors.Slate700, modifier = Modifier.size(12.5.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("原网页", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                        }
                        OutlinedButton(
                            onClick = onRecaptureStream,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Amber200),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text("重抓直链", fontSize = 11.sp, color = StreamForgeLightColors.Amber700)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            onClose()
                            onMinimize()
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Icon(StreamForgeIcons.ChevronDown, contentDescription = null, tint = StreamForgeLightColors.Slate700, modifier = Modifier.size(12.5.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("收起小窗", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                    }
                }

                // 5. Multi-Line 线路 & Episode Switcher (exact parity with Web SeriesEpisodePanel inside Drawer)
                if (playLines.isNotEmpty()) {
                    val safeLineIdx = selectedLineIdx.coerceIn(0, playLines.lastIndex)
                    val activeLine = playLines[safeLineIdx]
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "播放线路与选集 (${playLines.size} 条线路 · ${activeLine.episodes.size} 集)",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Slate800,
                                )
                                if (resolvingEpUrl.isNotBlank()) {
                                    Text(
                                        text = "解析直链中...",
                                        fontSize = 10.5.sp,
                                        color = StreamForgeLightColors.Blue600,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }

                            if (playLines.size > 1 || activeLine.lineName.isNotBlank()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    playLines.forEachIndexed { lIdx, line ->
                                        val isLineSelected = lIdx == safeLineIdx
                                        Surface(
                                            color = if (isLineSelected) StreamForgeLightColors.Slate900 else StreamForgeLightColors.White,
                                            border = BorderStroke(
                                                1.dp,
                                                if (isLineSelected) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate200,
                                            ),
                                            shape = RoundedCornerShape(7.dp),
                                            modifier = Modifier.clickable { selectedLineIdx = lIdx },
                                        ) {
                                            Text(
                                                text = buildString {
                                                    append(line.lineName.ifBlank { "线路 ${lIdx + 1}" })
                                                    append(" (${line.episodes.size})")
                                                    if (line.hasDirectStream) append(" · 直链")
                                                },
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = if (isLineSelected) Color.White else StreamForgeLightColors.Slate700,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            if (activeLine.episodes.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    activeLine.episodes.forEachIndexed { epIdx, ep ->
                                        val isEpActive = (ep.url.isNotBlank() && ep.url == session.streamUrl) ||
                                            (ep.url.isNotBlank() && ep.url == session.pageUrl) ||
                                            (safeLineIdx == session.activeLineIndex && epIdx == session.episodeIndex)
                                        val isBusy = resolvingEpUrl.isNotBlank() && resolvingEpUrl == ep.url
                                        Surface(
                                            color = when {
                                                isEpActive -> StreamForgeLightColors.Blue600
                                                isBusy -> StreamForgeLightColors.Blue50
                                                else -> StreamForgeLightColors.White
                                            },
                                            border = BorderStroke(
                                                1.dp,
                                                if (isEpActive || isBusy) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
                                            ),
                                            shape = RoundedCornerShape(7.dp),
                                            modifier = Modifier.clickable(enabled = resolvingEpUrl.isBlank()) {
                                                onSelectLineEpisode(
                                                    safeLineIdx,
                                                    activeLine.lineName.ifBlank { "线路 ${safeLineIdx + 1}" },
                                                    epIdx,
                                                    ep.name,
                                                    ep.url,
                                                    activeLine.episodes,
                                                )
                                            },
                                        ) {
                                            Text(
                                                text = if (isBusy) "${ep.name}..." else ep.name,
                                                fontSize = 11.sp,
                                                fontWeight = if (isEpActive) FontWeight.SemiBold else FontWeight.Medium,
                                                color = if (isEpActive) Color.White else StreamForgeLightColors.Slate700,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 6. Colored Category Tags
                if (historyItem != null) {
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("分类标签", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate800)
                                Text("同名称自动同色", fontSize = 10.sp, color = StreamForgeLightColors.Slate400)
                            }
                            if (currentTags.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    currentTags.forEach { tag ->
                                        val palette = NativeStore.resolveTagColorPalette(tag, tagColorMap)
                                        Surface(
                                            color = palette.pillBg,
                                            border = BorderStroke(1.dp, palette.pillBorder),
                                            shape = RoundedCornerShape(999.dp),
                                            modifier = Modifier.clickable {
                                                val next = currentTags.filterNot { it.equals(tag, ignoreCase = true) }
                                                onUpdateTags(historyItem.key, next)
                                            },
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Text(tag, fontSize = 10.5.sp, color = palette.pillFg, fontWeight = FontWeight.Medium)
                                                Icon(
                                                    imageVector = StreamForgeIcons.Close,
                                                    contentDescription = "移除标签",
                                                    tint = palette.pillFg,
                                                    modifier = Modifier.size(10.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = newTagInput,
                                    onValueChange = { newTagInput = it },
                                    placeholder = { Text("输入自定义标签名...", fontSize = 11.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = {
                                        val clean = newTagInput.trim()
                                        if (clean.isNotEmpty() && currentTags.none { it.equals(clean, ignoreCase = true) }) {
                                            onUpdateTags(historyItem.key, currentTags + clean)
                                            newTagInput = ""
                                        }
                                    },
                                    enabled = newTagInput.trim().isNotEmpty(),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Text("添加", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }

                // 7. Structured Metadata & Synopsis Panel (matching Web L1138-1210)
                Surface(
                    color = StreamForgeLightColors.Slate50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val lineText = listOfNotNull(
                            session.episodeLabel.takeIf { it.isNotBlank() },
                            session.lineName.takeIf { it.isNotBlank() } ?: playLines.getOrNull(selectedLineIdx)?.lineName?.takeIf { it.isNotBlank() },
                        ).joinToString(" · ")
                        if (lineText.isNotBlank()) {
                            DetailMetaRow("剧集 / 线路", lineText)
                        }
                        val specText = listOfNotNull(
                            resLabel.takeIf { it.isNotBlank() },
                            when {
                                session.isHls || NativeStore.isHlsStreamUrl(session.streamUrl) -> "HLS"
                                session.streamUrl.contains(".mpd", ignoreCase = true) -> "DASH"
                                Regex("\\.(?:mp4|m4v|mov)(?:[?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(session.streamUrl) -> "MP4"
                                Regex("\\.webm(?:[?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(session.streamUrl) -> "WEBM"
                                else -> "直链"
                            },
                            if (session.useProxy) "代理通道" else "直连通道",
                        ).joinToString(" · ")
                        DetailMetaRow("画质与传输", specText)
                        if (linkAnalysis != null) {
                            val diagDetail = listOfNotNull(
                                linkAnalysis.streamHost.takeIf { it.isNotBlank() },
                                linkAnalysis.reason.takeIf { it.isNotBlank() },
                                linkAnalysis.strategyLabel.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            DetailMetaRow("直链类型", "${linkAnalysis.label} ($diagDetail)")
                        }
                        if (session.releaseDate.isNotBlank()) {
                            DetailMetaRow("发行日期", session.releaseDate)
                        }
                        if (!historyItem?.lastWatchedAt.isNullOrBlank()) {
                            DetailMetaRow("观看记录", historyItem!!.lastWatchedAt)
                        }
                        if (session.plot.isNotBlank()) {
                            HorizontalDivider(color = StreamForgeLightColors.Slate200)
                            Text("影片简介", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate500)
                            Text(
                                text = session.plot,
                                fontSize = 11.5.sp,
                                lineHeight = 16.5.sp,
                                color = StreamForgeLightColors.Slate700,
                            )
                        }
                    }
                }

                // 8. Grouped Links 连接 Card (matching Web L1212-1260)
                if (groupedLinks.isNotEmpty()) {
                    Surface(
                        color = StreamForgeLightColors.White,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(StreamForgeLightColors.Slate50)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "连接信息 (${groupedLinks.size})",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Slate700,
                                )
                                Text(
                                    text = "横向滑动查看完整地址",
                                    fontSize = 10.sp,
                                    color = StreamForgeLightColors.Slate400,
                                )
                            }
                            groupedLinks.forEachIndexed { idx, lk ->
                                if (idx > 0 || true) {
                                    HorizontalDivider(color = StreamForgeLightColors.Slate100)
                                }
                                val isCopied = copiedLinkKey == lk.key
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = lk.label,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = StreamForgeLightColors.Slate500,
                                        modifier = Modifier.width(50.dp),
                                    )
                                    Text(
                                        text = lk.value,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = StreamForgeLightColors.Slate700,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .weight(1f)
                                            .horizontalScroll(rememberScrollState()),
                                    )
                                    Surface(
                                        color = if (isCopied) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Blue50,
                                        shape = RoundedCornerShape(5.dp),
                                        modifier = Modifier.clickable {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            cm?.setPrimaryClip(ClipData.newPlainText(lk.label, lk.value))
                                            copiedLinkKey = lk.key
                                            Toast.makeText(context, "已复制${lk.label}", Toast.LENGTH_SHORT).show()
                                        },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (isCopied) StreamForgeIcons.Check else StreamForgeIcons.Copy,
                                                contentDescription = "复制${lk.label}",
                                                tint = if (isCopied) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Blue600,
                                                modifier = Modifier.size(11.dp),
                                            )
                                            Text(
                                                text = if (isCopied) "已复制" else "复制",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = if (isCopied) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Blue600,
                                            )
                                        }
                                    }
                                    if (lk.canOpenBrowser) {
                                        Icon(
                                            imageVector = StreamForgeIcons.ExternalLink,
                                            contentDescription = "在内置浏览器打开",
                                            tint = StreamForgeLightColors.Slate600,
                                            modifier = Modifier
                                                .size(15.dp)
                                                .clickable {
                                                    onClose()
                                                    onOpenInBrowser(lk.value)
                                                },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailMetricCard(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = StreamForgeLightColors.Slate50,
        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = StreamForgeLightColors.Slate900,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                text = label,
                fontSize = 10.sp,
                color = StreamForgeLightColors.Slate500,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DetailMetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = StreamForgeLightColors.Slate500,
            modifier = Modifier.width(68.dp),
        )
        Text(
            text = value,
            fontSize = 11.sp,
            color = StreamForgeLightColors.Slate800,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Companion Watch History list rendered directly underneath VideoTitleInfoCard
 * (1:1 port of Web `WatchHistoryView companionMode` excluding the active playing video).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NativeYoutubeCompanionHistoryList(
    items: List<NativeWatchHistoryItem>,
    excludeKey: String?,
    globalProxyEnabled: Boolean,
    onSelectItem: (NativeWatchHistoryItem) -> Unit,
    onOpenPlayPage: (NativeWatchHistoryItem) -> Unit = {},
    onOpenInBrowser: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val companionItems = remember(items, excludeKey) {
        if (excludeKey.isNullOrBlank()) items else items.filterNot { it.key == excludeKey }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(StreamForgeLightColors.Slate50),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "yt_companion_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "接下来播放 · 观看历史 (${companionItems.size})",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate600,
                )
                Text(
                    text = "单击/双击立即顶格切播",
                    fontSize = 10.5.sp,
                    color = StreamForgeLightColors.Slate400,
                )
            }
        }

        if (companionItems.isEmpty()) {
            item(key = "yt_companion_empty") {
                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "暂无更多观看记录，可下拉播放器收起为右下角小窗继续探索其他影片。",
                        fontSize = 12.sp,
                        color = StreamForgeLightColors.Slate500,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(
                items = companionItems,
                key = { it.key },
            ) { item ->
                val detailTarget = item.detailUrl.ifBlank { item.pageUrl }
                val poster = rememberRemotePoster(
                    url = item.posterUrl,
                    referer = item.referer.ifBlank { detailTarget },
                    useProxy = item.useProxy || globalProxyEnabled,
                    maxDimPx = 220,
                    detailUrl = detailTarget,
                )
                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(11.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { onSelectItem(item) },
                            onDoubleClick = { onSelectItem(item) },
                        ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(116.dp)
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(StreamForgeLightColors.Slate900),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (poster != null) {
                                Image(
                                    bitmap = poster,
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(
                                    imageVector = StreamForgeIcons.Play,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.7f),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            if (item.durationSeconds > 1.0) {
                                val pct = item.progressRatio.toFloat().coerceIn(0f, 1f)
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .height(2.5.dp)
                                        .background(Color.White.copy(alpha = 0.28f)),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(pct)
                                            .fillMaxHeight()
                                            .background(Color(0xFF38BDF8)),
                                    )
                                }
                            }
                            if (item.episodeLabel.isNotBlank()) {
                                Surface(
                                    color = Color(0xCC0F172A),
                                    shape = RoundedCornerShape(4.dp),
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(4.dp),
                                ) {
                                    Text(
                                        text = item.episodeLabel,
                                        fontSize = 9.sp,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                    )
                                }
                            }
                            if (item.durationSeconds > 1.0) {
                                Surface(
                                    color = Color(0xCC020617),
                                    shape = RoundedCornerShape(4.dp),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(end = 4.dp, bottom = 5.dp),
                                ) {
                                    Text(
                                        text = formatYtTime((item.durationSeconds * 1000.0).toLong()),
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Medium,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = item.title.ifBlank { "未命名影片" },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 17.sp,
                                color = StreamForgeLightColors.Slate900,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (item.siteName.isNotBlank()) {
                                    Text(
                                        text = item.siteName,
                                        fontSize = 10.5.sp,
                                        color = StreamForgeLightColors.Blue700,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (item.currentTimeSeconds > 1.0) {
                                    Text(
                                        text = "续播 ${formatYtTime((item.currentTimeSeconds * 1000.0).toLong())}",
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = StreamForgeLightColors.Slate500,
                                    )
                                }
                                if (detailTarget.isNotBlank()) {
                                    Surface(
                                        color = StreamForgeLightColors.Slate100,
                                        border = BorderStroke(0.8.dp, StreamForgeLightColors.Slate200),
                                        shape = RoundedCornerShape(5.dp),
                                        modifier = Modifier.clickable { onOpenPlayPage(item) },
                                    ) {
                                        Text(
                                            text = "播放页",
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = StreamForgeLightColors.Slate600,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                            if (item.streamUrl.isBlank() && detailTarget.isNotBlank()) {
                                Text(
                                    text = "点击将自动后台静默重抓直链",
                                    fontSize = 10.sp,
                                    color = StreamForgeLightColors.Blue700,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailMetaChip(text: String, bg: Color, fg: Color) {
    Surface(
        color = bg,
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = text,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

internal fun parseYoutubePlaylistFullEpisodes(playlistJson: String): List<NativeVodEpisode> {
    val trimmed = playlistJson.trim()
    if (trimmed.isEmpty()) return emptyList()
    return try {
        val arr = JSONArray(trimmed)
        val out = ArrayList<NativeVodEpisode>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val name = obj.optString("name", "").ifBlank { "第${i + 1}集" }
            val url = obj.optString("url", "").trim()
            if (url.isNotEmpty()) {
                out.add(
                    NativeVodEpisode(
                        name = name,
                        url = url,
                        isHls = obj.optBoolean("isHls", NativeStore.isHlsStreamUrl(url)),
                        referer = obj.optString("referer", "").trim(),
                        origin = obj.optString("origin", "").trim(),
                        preferNoReferer = obj.optBoolean("preferNoReferer", false),
                    )
                )
            }
        }
        out
    } catch (_: Throwable) {
        emptyList()
    }
}

internal fun parseYoutubePlaylistEpisodes(playlistJson: String): List<Pair<String, String>> {
    return parseYoutubePlaylistFullEpisodes(playlistJson).map { it.name to it.url }
}

internal fun formatYtTime(ms: Long): String {
    val totalSec = max(0L, ms / 1000L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}
