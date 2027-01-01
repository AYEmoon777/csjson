package com.streamforge.cloudstream

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Three crisp icon buttons to switch VOD catalog layout: Single Widescreen, Double Grid, Compact List. */
@Composable
fun NativeVodLayoutToggleBar(
    currentMode: String,
    onSelectMode: (String) -> Unit,
) {
    Surface(
        color = StreamForgeLightColors.Slate100,
        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
        shape = RoundedCornerShape(7.dp),
    ) {
        Row(
            modifier = Modifier.padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LayoutIconBtn(
                icon = StreamForgeIcons.LayoutSingleWide,
                desc = "单列宽屏",
                active = currentMode == "single_wide",
                onClick = { onSelectMode("single_wide") },
            )
            LayoutIconBtn(
                icon = StreamForgeIcons.LayoutDoubleGrid,
                desc = "双列",
                active = currentMode == "double_grid",
                onClick = { onSelectMode("double_grid") },
            )
            LayoutIconBtn(
                icon = StreamForgeIcons.LayoutCompactList,
                desc = "列表小图",
                active = currentMode == "compact_list",
                onClick = { onSelectMode("compact_list") },
            )
        }
    }
}

@Composable
private fun LayoutIconBtn(
    icon: ImageVector,
    desc: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        color = if (active) StreamForgeLightColors.White else Color.Transparent,
        border = if (active) BorderStroke(1.dp, StreamForgeLightColors.Blue200) else null,
        shape = RoundedCornerShape(5.dp),
        modifier = Modifier
            .size(26.dp)
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = desc,
                tint = if (active) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate500,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/** Shared widescreen cover box with soft bottom gradient scrim, floating favorite badge, and subtle meta pill. */
@Composable
private fun VodCoverFrame(
    item: NativeVodSearchItem,
    posterBmp: androidx.compose.ui.graphics.ImageBitmap?,
    aspectRatioValue: Float,
    isFavorite: Boolean,
    showSiteBadge: Boolean,
    compactBadge: Boolean,
    onToggleFav: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatioValue)
            .clip(RoundedCornerShape(8.dp))
            .background(StreamForgeLightColors.Slate200),
    ) {
        if (posterBmp != null) {
            Image(
                bitmap = posterBmp,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = StreamForgeIcons.Play,
                    contentDescription = null,
                    tint = StreamForgeLightColors.Slate400,
                    modifier = Modifier.size(if (compactBadge) 18.dp else 24.dp),
                )
            }
        }
        // Subtle bottom scrim for legibility
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(if (compactBadge) 30.dp else 44.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color(0xAA0F172A)),
                    )
                ),
        )
        // Top-left site/score/remarks chip
        val topLeftLabel = when {
            showSiteBadge && item.sourceSiteName.isNotEmpty() -> item.sourceSiteName
            item.score.isNotEmpty() -> "★ ${item.score}"
            item.year.isNotEmpty() && item.year != "0" -> item.year
            else -> ""
        }
        if (topLeftLabel.isNotEmpty()) {
            Surface(
                color = Color(0xB30F172A),
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp),
            ) {
                Text(
                    text = topLeftLabel,
                    fontSize = if (compactBadge) 8.5.sp else 9.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                )
            }
        }
        // Top-right favorite toggle
        Surface(
            color = if (isFavorite) Color(0xE6FEF3C7) else Color(0xB30F172A),
            shape = RoundedCornerShape(5.dp),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(5.dp)
                .clickable(onClick = onToggleFav),
        ) {
            Text(
                text = if (isFavorite) "★" else "☆",
                fontSize = if (compactBadge) 10.sp else 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (isFavorite) StreamForgeLightColors.Amber700 else Color.White,
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
        // Bottom-left remarks / engine chip
        val bottomLabel = item.remarks.takeIf { it.isNotBlank() && it != "点击查看详情与选集" }
            ?: item.typeName.takeIf { it.isNotBlank() }
            ?: ""
        if (bottomLabel.isNotEmpty()) {
            Text(
                text = bottomLabel,
                fontSize = if (compactBadge) 8.5.sp else 10.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

/** Single-column widescreen card (16:9 cover + full metadata + expandable episodes). */
@Composable
fun NativeVodSingleWideCard(
    item: NativeVodSearchItem,
    isExpanded: Boolean,
    isAggregate: Boolean,
    itemProxy: Boolean,
    isFavorite: Boolean,
    selectedLineIndex: Int,
    showAllEpisodesForKey: String?,
    onSelectLine: (Int) -> Unit,
    onToggleShowAll: (String?) -> Unit,
    onToggleExpand: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenDetail: () -> Unit,
    onPlayEpisode: (NativeVodEpisode, List<NativeVodEpisode>, Int) -> Unit,
) {
    val posterBmp = rememberRemotePoster(
        url = item.posterUrl,
        referer = item.detailUrl.ifBlank { item.sourceBaseUrl },
        useProxy = itemProxy,
        maxDimPx = 640,
        detailUrl = item.detailUrl,
    )
    Surface(
        color = StreamForgeLightColors.Slate50,
        border = BorderStroke(1.dp, if (isExpanded) StreamForgeLightColors.Blue200 else StreamForgeLightColors.Slate200),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            VodCoverFrame(
                item = item,
                posterBmp = posterBmp,
                aspectRatioValue = 16f / 9f,
                isFavorite = isFavorite,
                showSiteBadge = isAggregate,
                compactBadge = false,
                onToggleFav = onToggleFavorite,
                modifier = Modifier.clickable(onClick = onToggleExpand),
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = item.title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(onClick = onToggleExpand),
                )
                NativeMetaCompactChips(item = item, maxChips = 4)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.engineTag.isNotEmpty() && item.engineTag != "CMS") {
                            SmallTag(item.engineTag, StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                        }
                        if (item.typeName.isNotEmpty() && !item.typeName.equals(item.engineTag, ignoreCase = true)) {
                            SmallTag(item.typeName, StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                        }
                        if (item.year.isNotEmpty() && item.year != "0") {
                            SmallTag(item.year, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate600, StreamForgeLightColors.Slate200)
                        }
                        Text(
                            text = if (item.playLines.isEmpty()) "点「详情」选集" else "${item.playLines.size} 条线路",
                            fontSize = 10.sp,
                            color = StreamForgeLightColors.Slate500,
                            modifier = Modifier.padding(start = 2.dp),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        color = StreamForgeLightColors.Blue50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.clickable(onClick = onOpenDetail),
                    ) {
                        Text(
                            text = "详情 ›",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Blue700,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
            if (isExpanded && item.playLines.isNotEmpty()) {
                NativeVodExpandedEpisodePanel(
                    item = item,
                    selectedLineIndex = selectedLineIndex,
                    showAllEpisodesForKey = showAllEpisodesForKey,
                    onSelectLine = onSelectLine,
                    onToggleShowAll = onToggleShowAll,
                    onPlayEpisode = onPlayEpisode,
                )
            }
        }
    }
}

/** Double-column balanced grid card (16:10 cover + clean title + compact detail action). */
@Composable
fun NativeVodDoubleGridCard(
    item: NativeVodSearchItem,
    isExpanded: Boolean,
    isAggregate: Boolean,
    itemProxy: Boolean,
    isFavorite: Boolean,
    onToggleExpand: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val posterBmp = rememberRemotePoster(
        url = item.posterUrl,
        referer = item.detailUrl.ifBlank { item.sourceBaseUrl },
        useProxy = itemProxy,
        maxDimPx = 420,
        detailUrl = item.detailUrl,
    )
    Surface(
        color = StreamForgeLightColors.Slate50,
        border = BorderStroke(1.dp, if (isExpanded) StreamForgeLightColors.Blue200 else StreamForgeLightColors.Slate200),
        shape = RoundedCornerShape(9.dp),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(5.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            VodCoverFrame(
                item = item,
                posterBmp = posterBmp,
                aspectRatioValue = 16f / 10f,
                isFavorite = isFavorite,
                showSiteBadge = isAggregate,
                compactBadge = true,
                onToggleFav = onToggleFavorite,
                modifier = Modifier.clickable(onClick = onToggleExpand),
            )
            Text(
                text = item.title,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 14.sp,
                color = StreamForgeLightColors.Slate900,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .height(28.dp)
                    .clickable(onClick = onToggleExpand),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (item.playLines.isEmpty()) {
                        if (item.engineTag.isNotEmpty() && item.engineTag != "CMS") item.engineTag else "HTML"
                    } else {
                        "${item.playLines.size}线路"
                    },
                    fontSize = 9.5.sp,
                    color = StreamForgeLightColors.Slate500,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    color = StreamForgeLightColors.Blue50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                    shape = RoundedCornerShape(5.dp),
                    modifier = Modifier.clickable(onClick = onOpenDetail),
                ) {
                    Text(
                        text = "详情",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Blue700,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                    )
                }
            }
        }
    }
}

/** Upgraded compact horizontal list card (crisp 86×60 thumbnail + clean metadata hierarchy). */
@Composable
fun NativeVodCompactListCard(
    item: NativeVodSearchItem,
    isExpanded: Boolean,
    isAggregate: Boolean,
    itemProxy: Boolean,
    isFavorite: Boolean,
    selectedLineIndex: Int,
    showAllEpisodesForKey: String?,
    onSelectLine: (Int) -> Unit,
    onToggleShowAll: (String?) -> Unit,
    onToggleExpand: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenDetail: () -> Unit,
    onPlayEpisode: (NativeVodEpisode, List<NativeVodEpisode>, Int) -> Unit,
) {
    val posterBmp = rememberRemotePoster(
        url = item.posterUrl,
        referer = item.detailUrl.ifBlank { item.sourceBaseUrl },
        useProxy = itemProxy,
        maxDimPx = 280,
        detailUrl = item.detailUrl,
    )
    Surface(
        color = StreamForgeLightColors.Slate50,
        border = BorderStroke(1.dp, if (isExpanded) StreamForgeLightColors.Blue200 else StreamForgeLightColors.Slate200),
        shape = RoundedCornerShape(9.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 86.dp, height = 58.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(StreamForgeLightColors.Slate200),
                    contentAlignment = Alignment.Center,
                ) {
                    if (posterBmp != null) {
                        Image(
                            bitmap = posterBmp,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            imageVector = StreamForgeIcons.Play,
                            contentDescription = null,
                            tint = StreamForgeLightColors.Slate400,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = item.title,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate900,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(5.dp))
                        Surface(
                            color = if (isFavorite) StreamForgeLightColors.Amber50 else StreamForgeLightColors.White,
                            border = BorderStroke(
                                1.dp,
                                if (isFavorite) StreamForgeLightColors.Amber200 else StreamForgeLightColors.Slate200,
                            ),
                            shape = RoundedCornerShape(5.dp),
                            modifier = Modifier.clickable(onClick = onToggleFavorite),
                        ) {
                            Text(
                                text = if (isFavorite) "★ 已藏" else "☆ 收藏",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (isFavorite) StreamForgeLightColors.Amber700 else StreamForgeLightColors.Slate600,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (isAggregate && item.sourceSiteName.isNotEmpty()) {
                            SmallTag(item.sourceSiteName, StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                        }
                        if (item.engineTag.isNotEmpty() && item.engineTag != "CMS") {
                            SmallTag(item.engineTag, StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                        }
                        if (item.score.isNotEmpty()) {
                            SmallTag("★ ${item.score}", StreamForgeLightColors.Amber50, StreamForgeLightColors.Amber700, StreamForgeLightColors.Amber200)
                        }
                        if (item.typeName.isNotEmpty() && !item.typeName.equals(item.engineTag, ignoreCase = true)) {
                            SmallTag(item.typeName, StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                        }
                        if (item.year.isNotEmpty() && item.year != "0") {
                            SmallTag(item.year, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate600, StreamForgeLightColors.Slate200)
                        }
                        NativeMetaCompactChips(item = item, maxChips = 2, scrollable = false)
                        if (item.remarks.isNotEmpty() && item.remarks != "点击查看详情与选集") {
                            SmallTag(item.remarks, StreamForgeLightColors.Emerald50, StreamForgeLightColors.Emerald700, StreamForgeLightColors.Emerald200)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (item.playLines.isEmpty()) {
                                if (item.detailUrl.isNotBlank()) "点击「详情」解析选集" else "暂无可解析线路"
                            } else {
                                "${item.playLines.size} 条线路 · 点击${if (isExpanded) "收起" else "选集"}"
                            },
                            fontSize = 10.sp,
                            color = StreamForgeLightColors.Slate500,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            color = StreamForgeLightColors.Blue50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.clickable(onClick = onOpenDetail),
                        ) {
                            Text(
                                text = "详情 ›",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Blue700,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            if (isExpanded && item.playLines.isNotEmpty()) {
                NativeVodExpandedEpisodePanel(
                    item = item,
                    selectedLineIndex = selectedLineIndex,
                    showAllEpisodesForKey = showAllEpisodesForKey,
                    onSelectLine = onSelectLine,
                    onToggleShowAll = onToggleShowAll,
                    onPlayEpisode = onPlayEpisode,
                )
            }
        }
    }
}

/** Shared expandable play-line and episode chip picker. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NativeVodExpandedEpisodePanel(
    item: NativeVodSearchItem,
    selectedLineIndex: Int,
    showAllEpisodesForKey: String?,
    onSelectLine: (Int) -> Unit,
    onToggleShowAll: (String?) -> Unit,
    onPlayEpisode: (NativeVodEpisode, List<NativeVodEpisode>, Int) -> Unit,
) {
    if (item.playLines.isEmpty()) return
    val itemKey = "${item.sourceSiteName}_${item.id}"
    val safeIdx = selectedLineIndex.coerceIn(0, item.playLines.lastIndex)
    val activeLine = item.playLines[safeIdx]
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (item.playLines.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                item.playLines.forEachIndexed { idx, line ->
                    val active = idx == safeIdx
                    Surface(
                        color = if (active) StreamForgeLightColors.Slate900 else StreamForgeLightColors.White,
                        border = BorderStroke(
                            1.dp,
                            if (active) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate200,
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.clickable { onSelectLine(idx) },
                    ) {
                        Text(
                            text = if (line.hasDirectStream) "${line.lineName} · 直链" else line.lineName,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (active) StreamForgeLightColors.White else StreamForgeLightColors.Slate700,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
        val lineKey = "${itemKey}_$safeIdx"
        val isShowingAll = showAllEpisodesForKey == lineKey
        val visibleEpisodes = if (!isShowingAll && activeLine.episodes.size > 48) {
            activeLine.episodes.take(48)
        } else {
            activeLine.episodes
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            visibleEpisodes.forEachIndexed { epIdx, ep ->
                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.clickable {
                        onPlayEpisode(ep, activeLine.episodes, epIdx)
                    },
                ) {
                    Text(
                        text = ep.name,
                        fontSize = 10.5.sp,
                        color = StreamForgeLightColors.Blue700,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                }
            }
        }
        if (activeLine.episodes.size > 48) {
            Text(
                text = if (isShowingAll) "收起（共 ${activeLine.episodes.size} 集）" else "展开全部 ${activeLine.episodes.size} 集",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = StreamForgeLightColors.Blue600,
                modifier = Modifier
                    .clickable { onToggleShowAll(if (isShowingAll) null else lineKey) }
                    .padding(vertical = 2.dp),
            )
        }
    }
}

/**
 * Full settings modal for JPEG XL cover transcoding, quality tiers (default 50%),
 * speed/effort preset, resolution cap, streaming preload count, persistent catalog cache,
 * batch transcode, and manual clear.
 */
@Composable
fun NativePosterCodecDialog(
    onDismiss: () -> Unit,
    onCacheChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var prefs by remember { mutableStateOf(NativePosterLoader.getCodecPrefs(context)) }
    var stats by remember { mutableStateOf<NativePosterLoader.CacheStats?>(null) }
    var catStats by remember { mutableStateOf<NativeCatalogCache.CatalogCacheStats?>(null) }
    var statsTick by remember { mutableStateOf(0) }
    var isBatching by remember { mutableStateOf(false) }
    var batchProgressText by remember { mutableStateOf("") }

    LaunchedEffect(statsTick) {
        val loaded = withContext(Dispatchers.IO) {
            NativePosterLoader.getCacheStats(context) to NativeCatalogCache.getStats(context)
        }
        stats = loaded.first
        catStats = loaded.second
    }

    fun applyPrefs(next: NativePosterLoader.PosterCodecPrefs) {
        prefs = NativePosterLoader.saveCodecPrefs(context, next)
    }

    AlertDialog(
        onDismissRequest = { if (!isBatching) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "JPEG XL 封面压缩与持久化缓存",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
                val engineLabel = if (stats?.jxlEngineAvailable == true) {
                    "原生 libjxl 已就绪 · 后台零阻塞极速转码"
                } else {
                    "当前环境自动启用极速 WebP 压缩（JXL 依赖编入 APK 后自动切换）"
                }
                Text(
                    text = engineLabel,
                    fontSize = 10.sp,
                    color = StreamForgeLightColors.Slate500,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Live stats card
                Surface(
                    color = StreamForgeLightColors.Blue50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(9.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val s = stats
                        val c = catStats
                        if (s != null) {
                            val savedPart = if (s.savedRatioPct > 0) " · 省 ${s.savedRatioPct}%" else ""
                            val msPart = if (s.avgEncodeMs > 0L) " · 均 ${s.avgEncodeMs}ms" else ""
                            Text(
                                text = "持久封面：${s.diskFiles} 张（JXL ${s.jxlFiles} / WebP ${s.webpFiles}）· ${NativeStore.formatBytes(s.diskBytes)}$savedPart$msPart",
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = StreamForgeLightColors.Blue700,
                            )
                        }
                        if (c != null) {
                            Text(
                                text = "持久片单：${c.queryCount} 组列表 · ${c.videoCount} 部视频 · ${NativeStore.formatBytes(c.diskBytes)}",
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = StreamForgeLightColors.Slate700,
                            )
                        }
                    }
                }

                // Auto convert switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("自动转码压缩新封面", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate900)
                        Text("先秒显后异步转码，不卡列表滑动", fontSize = 10.sp, color = StreamForgeLightColors.Slate500)
                    }
                    Switch(
                        checked = prefs.enabled,
                        onCheckedChange = { applyPrefs(prefs.copy(enabled = it)) },
                    )
                }

                // Format toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("首选格式", fontSize = 11.sp, color = StreamForgeLightColors.Slate600)
                    FilterChipPill("JPEG XL（推荐）", active = prefs.preferJxl, onClick = { applyPrefs(prefs.copy(preferJxl = true)) })
                    FilterChipPill("WebP（极速）", active = !prefs.preferJxl, onClick = { applyPrefs(prefs.copy(preferJxl = false)) })
                }

                HorizontalDivider(color = StreamForgeLightColors.Slate100)

                // Quality tiers + slider (default 50%)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("转换质量", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate900)
                        Text(
                            text = "${prefs.quality}%",
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Blue700,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        listOf(
                            30 to "30% 极省",
                            50 to "50% 默认",
                            65 to "65% 清晰",
                            80 to "80% 高清",
                            95 to "95% 近无损",
                        ).forEach { (q, label) ->
                            FilterChipPill(label, active = prefs.quality == q, onClick = { applyPrefs(prefs.copy(quality = q)) })
                        }
                    }
                    Slider(
                        value = prefs.quality.toFloat(),
                        onValueChange = { applyPrefs(prefs.copy(quality = it.roundToInt().coerceIn(15, 95))) },
                        valueRange = 15f..95f,
                        colors = SliderDefaults.colors(
                            thumbColor = StreamForgeLightColors.Blue600,
                            activeTrackColor = StreamForgeLightColors.Blue600,
                        ),
                    )
                }

                // Speed / Effort preset
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("编码速度档位（越快越省电）", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate900)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        listOf(
                            1 to "极速闪电",
                            2 to "飞驰",
                            3 to "疾风",
                            5 to "均衡",
                            7 to "极致压缩",
                        ).forEach { (eff, label) ->
                            FilterChipPill(label, active = prefs.effort == eff, onClick = { applyPrefs(prefs.copy(effort = eff)) })
                        }
                    }
                }

                // Resolution cap
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("封面最大边长（预缩放提速关键）", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate900)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        listOf(360, 540, 720, 960).forEach { dim ->
                            val lbl = if (dim == 540) "${dim}px 默认" else "${dim}px"
                            FilterChipPill(lbl, active = prefs.maxDimPx == dim, onClick = { applyPrefs(prefs.copy(maxDimPx = dim)) })
                        }
                    }
                }

                // Preload count
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("流式滑动预加载数量", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate900)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        listOf(4, 8, 12, 20).forEach { cnt ->
                            val lbl = if (cnt == 12) "$cnt 张 默认" else "$cnt 张"
                            FilterChipPill(lbl, active = prefs.preloadCount == cnt, onClick = { applyPrefs(prefs.copy(preloadCount = cnt)) })
                        }
                    }
                }

                HorizontalDivider(color = StreamForgeLightColors.Slate100)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("仅保留体积更小的转换结果", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate800)
                    Switch(
                        checked = prefs.keepSmallerOnly,
                        onCheckedChange = { applyPrefs(prefs.copy(keepSmallerOnly = it)) },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("持久化视频列表与封面", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate800)
                        Text("存入私有持久目录，除非手动清除", fontSize = 9.5.sp, color = StreamForgeLightColors.Slate500)
                    }
                    Switch(
                        checked = prefs.persistCatalog,
                        onCheckedChange = { applyPrefs(prefs.copy(persistCatalog = it)) },
                    )
                }

                if (batchProgressText.isNotEmpty()) {
                    Text(
                        text = batchProgressText,
                        fontSize = 10.5.sp,
                        color = StreamForgeLightColors.Emerald700,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        enabled = !isBatching,
                        onClick = {
                            isBatching = true
                            batchProgressText = "正在扫描并批量转码..."
                            scope.launch {
                                val (converted, saved) = NativePosterLoader.transcodeExistingDiskCache(context) { done, total ->
                                    batchProgressText = "批量转码中 $done / $total"
                                }
                                isBatching = false
                                batchProgressText = if (converted > 0) {
                                    "已完成 $converted 张 · 额外节省 ${NativeStore.formatBytes(saved)}"
                                } else {
                                    "当前所有封面均已为最新压缩格式"
                                }
                                statsTick++
                                onCacheChanged()
                            }
                        },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp),
                    ) {
                        Text(if (isBatching) "转码中..." else "批量转码已有", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                    }
                    OutlinedButton(
                        enabled = !isBatching,
                        onClick = {
                            scope.launch {
                                val (pDel, cDel) = withContext(Dispatchers.IO) {
                                    NativePosterLoader.clearAllCaches(context) to NativeCatalogCache.clearAll(context)
                                }
                                statsTick++
                                onCacheChanged()
                                Toast.makeText(context, "已手动清除封面 $pDel 项、片单 $cDel 项", Toast.LENGTH_SHORT).show()
                            }
                        },
                        border = BorderStroke(1.dp, StreamForgeLightColors.Rose200),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp),
                    ) {
                        Text("手动全部清除", fontSize = 11.sp, color = StreamForgeLightColors.Rose600)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isBatching,
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("完成", fontSize = 12.sp)
            }
        },
    )
}
