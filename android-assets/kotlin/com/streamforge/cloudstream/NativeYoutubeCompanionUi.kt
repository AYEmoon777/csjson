package com.streamforge.cloudstream

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
 * - Crisp white 54dp min-height strip flush beneath the top-docked player.
 * - Optional indigo episode badge + 2-line bold title + rotating chevron circle.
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
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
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
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = title.ifBlank { "正在播放" },
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 19.5.sp,
                        color = StreamForgeLightColors.Slate900,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitleMeta.isNotBlank()) {
                        Text(
                            text = subtitleMeta,
                            fontSize = 11.sp,
                            color = StreamForgeLightColors.Slate500,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Surface(
                    color = StreamForgeLightColors.Slate50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = CircleShape,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(28.dp),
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

/**
 * Unified docked VideoDetailDrawer anchored flush to the top-docked player's bottom edge
 * (1:1 port of Web docked `VideoDetailDrawer.tsx` with drag-halfway-to-dismiss).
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
    onClose: () -> Unit,
    onReplayFromStart: () -> Unit,
    onOpenLandscapeFullscreen: () -> Unit,
    onMinimize: () -> Unit,
    onOpenExternalPlayer: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onRecaptureStream: () -> Unit,
    onUpdateTags: (String, List<String>) -> Unit,
    onSelectPlaylistEpisode: (Int, String, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dragOffsetDp = remember { Animatable(0f) }
    var newTagInput by remember { mutableStateOf("") }

    val parsedEpisodes = remember(session.playlistJson) {
        parseYoutubePlaylistEpisodes(session.playlistJson)
    }
    val currentTags = remember(historyItem?.tags) {
        historyItem?.tags.orEmpty()
    }
    val ratioText = remember(videoWidth, videoHeight) {
        NativeYoutubeGeometry.formatAspectRatioLabel(videoWidth, videoHeight)
    }
    val resLabel = remember(videoWidth, videoHeight, historyItem?.resolutionLabel) {
        when {
            videoWidth > 0 && videoHeight > 0 -> "${videoWidth}×${videoHeight}"
            !historyItem?.resolutionLabel.isNullOrBlank() -> historyItem?.resolutionLabel.orEmpty()
            else -> ""
        }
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
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(38.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(StreamForgeLightColors.Slate300),
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "视频详情",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = StreamForgeLightColors.Slate900,
                    )
                    Icon(
                        imageVector = StreamForgeIcons.Close,
                        contentDescription = "关闭视频详情",
                        tint = StreamForgeLightColors.Slate500,
                        modifier = Modifier
                            .size(20.dp)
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
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Full title + metadata badges
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = session.title.ifBlank { session.baseTitle },
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 21.sp,
                        color = StreamForgeLightColors.Slate900,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (session.siteName.isNotBlank()) {
                            DetailMetaChip(session.siteName, StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700)
                        }
                        if (session.episodeLabel.isNotBlank()) {
                            DetailMetaChip(session.episodeLabel, Color(0xFFEEF2FF), Color(0xFF4338CA))
                        }
                        DetailMetaChip(
                            if (session.isHls) "HLS" else "MP4",
                            StreamForgeLightColors.Slate100,
                            StreamForgeLightColors.Slate700,
                        )
                        if (resLabel.isNotBlank()) {
                            DetailMetaChip(
                                if (ratioText.isNotBlank()) "$resLabel · $ratioText" else resLabel,
                                StreamForgeLightColors.Emerald50,
                                StreamForgeLightColors.Emerald700,
                            )
                        }
                        if (session.useProxy) {
                            DetailMetaChip("SOCKS5 代理", StreamForgeLightColors.Amber50, StreamForgeLightColors.Amber700)
                        }
                    }
                }

                // Live progress summary bar
                if (durationMs > 0L) {
                    val pct = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "播放进度 ${(pct * 100f).roundToInt()}%",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Slate700,
                                )
                                Text(
                                    text = "${formatYtTime(positionMs)} / ${formatYtTime(durationMs)}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = StreamForgeLightColors.Slate500,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(StreamForgeLightColors.Slate200),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(pct)
                                        .fillMaxHeight()
                                        .background(StreamForgeLightColors.Blue600),
                                )
                            }
                        }
                    }
                }

                // Quick Action Row (1:1 parity with Web VideoDetailDrawer)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onOpenLandscapeFullscreen,
                        shape = RoundedCornerShape(9.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Icon(StreamForgeIcons.Maximize2, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("横屏全屏", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onReplayFromStart,
                        shape = RoundedCornerShape(9.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp),
                    ) {
                        Icon(StreamForgeIcons.RefreshCw, contentDescription = null, tint = StreamForgeLightColors.Slate700, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("从头播放", fontSize = 12.sp, color = StreamForgeLightColors.Slate700)
                    }
                    OutlinedButton(
                        onClick = onOpenExternalPlayer,
                        shape = RoundedCornerShape(9.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp),
                    ) {
                        Icon(StreamForgeIcons.ExternalLink, contentDescription = null, tint = StreamForgeLightColors.Slate700, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("外部播放器", fontSize = 12.sp, color = StreamForgeLightColors.Slate700)
                    }
                    if (session.pageUrl.isNotBlank() || session.detailUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = onOpenInBrowser,
                            shape = RoundedCornerShape(9.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp),
                        ) {
                            Icon(StreamForgeIcons.Globe, contentDescription = null, tint = StreamForgeLightColors.Slate700, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("内置浏览器", fontSize = 12.sp, color = StreamForgeLightColors.Slate700)
                        }
                        OutlinedButton(
                            onClick = onRecaptureStream,
                            shape = RoundedCornerShape(9.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Amber200),
                            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp),
                        ) {
                            Text("重抓直链", fontSize = 12.sp, color = StreamForgeLightColors.Amber700)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("stream_url", session.streamUrl))
                            Toast.makeText(context, "已复制视频直链", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(9.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp),
                    ) {
                        Icon(StreamForgeIcons.Copy, contentDescription = null, tint = StreamForgeLightColors.Slate700, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("复制直链", fontSize = 12.sp, color = StreamForgeLightColors.Slate700)
                    }
                    OutlinedButton(
                        onClick = {
                            onClose()
                            onMinimize()
                        },
                        shape = RoundedCornerShape(9.dp),
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp),
                    ) {
                        Icon(StreamForgeIcons.ChevronDown, contentDescription = null, tint = StreamForgeLightColors.Slate700, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("收起小窗", fontSize = 12.sp, color = StreamForgeLightColors.Slate700)
                    }
                }

                // Multi-Episode Switcher (when playlist is available)
                if (parsedEpisodes.size > 1) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "选集切换 (${parsedEpisodes.size} 集)",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate800,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            parsedEpisodes.forEachIndexed { idx, ep ->
                                val active = idx == session.episodeIndex ||
                                    (session.episodeIndex < 0 && ep.second == session.streamUrl)
                                Surface(
                                    color = if (active) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate100,
                                    border = BorderStroke(
                                        1.dp,
                                        if (active) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
                                    ),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.clickable {
                                        onSelectPlaylistEpisode(idx, ep.first, ep.second)
                                    },
                                ) {
                                    Text(
                                        text = ep.first,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (active) Color.White else StreamForgeLightColors.Slate700,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Tag Management (when linked to a watch history item)
                if (historyItem != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "影片标签",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate800,
                        )
                        if (currentTags.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                currentTags.forEach { tag ->
                                    val palette = NativeStore.resolveTagColorPalette(tag, tagColorMap)
                                    Surface(
                                        color = palette.pillBg,
                                        border = BorderStroke(1.dp, palette.pillBorder),
                                        shape = RoundedCornerShape(7.dp),
                                        modifier = Modifier.clickable {
                                            val next = currentTags.filterNot { it.equals(tag, ignoreCase = true) }
                                            onUpdateTags(historyItem.key, next)
                                        },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(tag, fontSize = 11.sp, color = palette.pillFg, fontWeight = FontWeight.Medium)
                                            Icon(
                                                imageVector = StreamForgeIcons.Close,
                                                contentDescription = "移除标签",
                                                tint = palette.pillFg,
                                                modifier = Modifier.size(11.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = newTagInput,
                                onValueChange = { newTagInput = it },
                                placeholder = { Text("添加自定义标签...", fontSize = 12.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    val clean = newTagInput.trim()
                                    if (clean.isNotEmpty() && currentTags.none { it.equals(clean, ignoreCase = true) }) {
                                        onUpdateTags(historyItem.key, currentTags + clean)
                                        newTagInput = ""
                                    }
                                },
                            ) {
                                Text("添加", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                // Stream URL inspect block
                Surface(
                    color = StreamForgeLightColors.Slate50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(9.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text("当前播放直链", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate500)
                        Text(
                            text = session.streamUrl,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = StreamForgeLightColors.Slate700,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Companion Watch History list rendered directly underneath VideoTitleInfoCard
 * (1:1 port of Web `WatchHistoryView companionMode` excluding the active playing video).
 */
@Composable
fun NativeYoutubeCompanionHistoryList(
    items: List<NativeWatchHistoryItem>,
    excludeKey: String?,
    globalProxyEnabled: Boolean,
    onSelectItem: (NativeWatchHistoryItem) -> Unit,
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
                    text = "点击原地切换播放",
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
                        .clickable { onSelectItem(item) },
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
                            }
                            if (item.streamUrl.isBlank() && detailTarget.isNotBlank()) {
                                Text(
                                    text = "打开网页恢复 →",
                                    fontSize = 10.5.sp,
                                    color = StreamForgeLightColors.Amber700,
                                    modifier = Modifier.clickable { onOpenInBrowser(detailTarget) },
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

internal fun parseYoutubePlaylistEpisodes(playlistJson: String): List<Pair<String, String>> {
    val trimmed = playlistJson.trim()
    if (trimmed.isEmpty()) return emptyList()
    return try {
        val arr = JSONArray(trimmed)
        val out = ArrayList<Pair<String, String>>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val name = obj.optString("name", "").ifBlank { "第${i + 1}集" }
            val url = obj.optString("url", "").trim()
            if (url.isNotEmpty()) out.add(name to url)
        }
        out
    } catch (_: Throwable) {
        emptyList()
    }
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
