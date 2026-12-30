package com.streamforge.cloudstream

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Full-parity Jetpack Compose UI sheets & modals for Phase 34 (Items 1–5):
 * - Item 1: NativeSeriesEpisodeSheet (SeriesEpisodePanel.tsx full parity)
 * - Item 2: NativeVideoInfoAndSpecsSheet (VideoTitleInfoCard + videoSpecs + streamLinkProfile + streamContainer)
 * - Item 3: NativeExternalPlayerPickerSheet (externalPlayer.ts full picker & default manager)
 * - Item 4: NativeRepoImportModal (RepoImportModal.tsx + repoImporter.ts ZIP/URL/JSON/M3U)
 * - Item 5A: NativePlayerHistoryBottomSheet (HistoryBottomSheet.tsx inside player)
 * - Item 5B: NativeSilentSniffAndAdblockDialog (silentSniffTemplate.ts + adblockBypass.ts)
 */

// =============================================================================
// ITEM 1 UI: Full Series Episode Crawler & Multi-Line Paginated Drawer
// =============================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NativeSeriesEpisodeSheet(
    initialCatalog: NativeSeriesCatalog?,
    pageUrl: String,
    activeEpisodeUrl: String,
    streamHeaders: Map<String, String>,
    useProxy: Boolean,
    cachedUrls: Set<String> = emptySet(),
    onSelectEpisode: (episode: NativeSeriesEpisodeItem, sourceLabel: String) -> Unit,
    onCatalogDiscovered: (NativeSeriesCatalog) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var catalog by remember(initialCatalog) { mutableStateOf(initialCatalog) }
    var crawling by remember { mutableStateOf(false) }
    var crawlStatus by remember { mutableStateOf("") }
    var crawlUrlInput by remember(pageUrl) { mutableStateOf(pageUrl) }
    var selectedSourceIdx by remember { mutableIntStateOf(0) }
    var reverseOrder by remember { mutableStateOf(false) }
    var rangePage by remember { mutableIntStateOf(0) }
    var filterText by remember { mutableStateOf("") }
    var busyEpisodeUrl by remember { mutableStateOf("") }

    // Auto-hydrate from 60-series LRU cache if no initial catalog passed
    LaunchedEffect(pageUrl, activeEpisodeUrl) {
        if (catalog == null) {
            val cached = withContext(Dispatchers.IO) {
                NativeSeriesCatalogEngine.lookupCachedSeriesCatalog(context, pageUrl.ifBlank { activeEpisodeUrl })
            }
            if (cached != null) {
                catalog = cached
                onCatalogDiscovered(cached)
            }
        }
    }

    val matchedLoc = remember(catalog, activeEpisodeUrl) {
        NativeSeriesCatalogEngine.matchEpisodeLocation(catalog, activeEpisodeUrl.ifBlank { catalog?.activeEpisodeUrl })
    }
    LaunchedEffect(matchedLoc) {
        if (matchedLoc != null) selectedSourceIdx = matchedLoc.first
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StreamForgeColors.SurfaceCard,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "多线路选集与剧集目录",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                    val c = catalog
                    if (c != null) {
                        val tplLabel = when (c.template) {
                            "maccms" -> "CMS 剧集"
                            "dooplay" -> "多季剧集"
                            "json-api" -> "API 剧集"
                            else -> "通用剧集"
                        }
                        Text(
                            text = "$tplLabel · ${c.sourceCount} 条线路 · 共 ${c.totalEpisodes} 集",
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8),
                        )
                    } else {
                        Text(
                            text = "可自动爬取播放页/详情页的完整多线路与多季选集目录",
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8),
                        )
                    }
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }

            // Auto-crawl bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = crawlUrlInput,
                    onValueChange = { crawlUrlInput = it },
                    placeholder = { Text("输入详情页/播放页 URL 自动嗅探剧集...", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    enabled = !crawling && crawlUrlInput.isNotBlank(),
                    onClick = {
                        crawling = true
                        crawlStatus = "正在抓取并匹配多模板选集..."
                        scope.launch {
                            val (found, msg) = withContext(Dispatchers.IO) {
                                NativeSeriesCatalogEngine.fetchAndExtractSeriesCatalog(
                                    context = context,
                                    pageUrl = crawlUrlInput,
                                    useProxy = useProxy,
                                    headers = streamHeaders,
                                )
                            }
                            crawling = false
                            crawlStatus = msg
                            if (found != null) {
                                val merged = NativeSeriesCatalogEngine.mergeSeriesCatalogs(catalog, found, activeEpisodeUrl)
                                catalog = merged ?: found
                                onCatalogDiscovered(merged ?: found)
                            }
                        }
                    },
                ) {
                    Text(if (crawling) "爬取中..." else "嗅探选集", fontSize = 11.sp)
                }
            }

            if (crawlStatus.isNotBlank()) {
                Text(
                    text = crawlStatus,
                    fontSize = 11.sp,
                    color = if (catalog != null) StreamForgeColors.ReadyGreen else StreamForgeColors.WarnAmber,
                )
            }

            val cat = catalog
            if (cat != null && cat.sources.isNotEmpty()) {
                val safeSrcIdx = selectedSourceIdx.coerceIn(0, cat.sources.lastIndex)
                val currentSource = cat.sources[safeSrcIdx]
                val activeEpIdx = if (matchedLoc != null && matchedLoc.first == safeSrcIdx) matchedLoc.second else -1
                val activeEp = currentSource.episodes.getOrNull(activeEpIdx)
                val prevEp = if (activeEpIdx > 0) currentSource.episodes[activeEpIdx - 1] else null
                val nextEp = if (activeEpIdx in 0 until currentSource.episodes.lastIndex) currentSource.episodes[activeEpIdx + 1] else null

                // Quick actions row: Active Badge + Prev/Next + Reverse Order
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (activeEp != null) {
                        Surface(
                            color = Color(0xFF1D4ED8),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = "当前 ${NativeSeriesCatalogEngine.formatEpisodeBadgeLabel(activeEp.label)}",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (prevEp != null) {
                        OutlinedButton(
                            enabled = busyEpisodeUrl.isEmpty(),
                            onClick = {
                                busyEpisodeUrl = prevEp.url
                                onSelectEpisode(prevEp, currentSource.label)
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(30.dp),
                        ) { Text("‹ 上一集", fontSize = 11.sp, color = Color.White) }
                    }
                    if (nextEp != null) {
                        OutlinedButton(
                            enabled = busyEpisodeUrl.isEmpty(),
                            onClick = {
                                busyEpisodeUrl = nextEp.url
                                onSelectEpisode(nextEp, currentSource.label)
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(30.dp),
                        ) { Text("下一集 ›", fontSize = 11.sp, color = Color.White) }
                    }
                    FilterChip(
                        selected = reverseOrder,
                        onClick = {
                            reverseOrder = !reverseOrder
                            rangePage = 0
                        },
                        label = { Text(if (reverseOrder) "倒序" else "正序", fontSize = 11.sp) },
                    )
                }

                // Section 1: Source / Line Tabs
                Text("片源线路", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF94A3B8))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    cat.sources.forEachIndexed { idx, src ->
                        val selected = idx == safeSrcIdx
                        val hasCached = src.episodes.any { cachedUrls.contains(it.url) }
                        Surface(
                            color = if (selected) Color(0xFF4F46E5) else StreamForgeColors.SurfaceElevated,
                            border = BorderStroke(1.dp, if (selected) Color(0xFF818CF8) else Color(0xFF334155)),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.clickable {
                                selectedSourceIdx = idx
                                rangePage = 0
                            },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (hasCached) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(StreamForgeColors.ReadyGreen),
                                    )
                                }
                                Text(src.label, fontSize = 11.5.sp, color = Color.White, fontWeight = FontWeight.Medium)
                                Text(
                                    text = "${src.episodes.size}",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (selected) Color(0xFFE0E7FF) else Color(0xFF94A3B8),
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = Color(0xFF1E293B))

                // Section 2: Filter + 24/page Range Tabs
                val pageSize = 24
                val filteredEps = remember(currentSource, filterText, reverseOrder) {
                    val q = filterText.trim().lowercase()
                    val base = if (q.isEmpty()) currentSource.episodes else currentSource.episodes.filter { ep ->
                        "${ep.label} ${ep.rawLabel} ${ep.episodeNumber ?: ""}".lowercase().contains(q)
                    }
                    if (reverseOrder) base.reversed() else base
                }
                if (currentSource.episodes.size > 30) {
                    OutlinedTextField(
                        value = filterText,
                        onValueChange = {
                            filterText = it
                            rangePage = 0
                        },
                        placeholder = { Text("跳至集数 / 关键词筛选...", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                val showRangeTabs = filteredEps.size > pageSize && filterText.isBlank()
                val totalPages = if (showRangeTabs) ceil(filteredEps.size.toDouble() / pageSize.toDouble()).toInt() else 1
                val safePage = rangePage.coerceIn(0, max(0, totalPages - 1))
                if (showRangeTabs) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (pIdx in 0 until totalPages) {
                            val start = pIdx * pageSize + 1
                            val end = min(filteredEps.size, (pIdx + 1) * pageSize)
                            FilterChip(
                                selected = pIdx == safePage,
                                onClick = { rangePage = pIdx },
                                label = { Text("$start–$end", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace) },
                            )
                        }
                    }
                }

                val visibleEps = if (showRangeTabs) {
                    filteredEps.subList(safePage * pageSize, min(filteredEps.size, (safePage + 1) * pageSize))
                } else filteredEps

                // 5-column episode grid
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    visibleEps.chunked(5).forEach { rowEps ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            rowEps.forEach { ep ->
                                val isActive = NativeSeriesCatalogEngine.normalizeComparableEpisodeUrl(ep.url) ==
                                    NativeSeriesCatalogEngine.normalizeComparableEpisodeUrl(activeEpisodeUrl.ifBlank { cat.activeEpisodeUrl })
                                val isCached = cachedUrls.contains(ep.url)
                                val isBusy = busyEpisodeUrl == ep.url
                                val bg = when {
                                    isActive -> Color(0xFF2563EB)
                                    isBusy -> Color(0xFF1E3A8A)
                                    isCached -> Color(0xFF064E3B)
                                    ep.isPreview -> Color(0xFF451A03)
                                    ep.isSpecial -> Color(0xFF3B0764)
                                    else -> StreamForgeColors.SurfaceElevated
                                }
                                val border = when {
                                    isActive -> Color(0xFF60A5FA)
                                    isCached -> StreamForgeColors.ReadyGreen
                                    ep.isPreview -> StreamForgeColors.WarnAmber
                                    ep.isSpecial -> Color(0xFFA855F7)
                                    else -> Color(0xFF334155)
                                }
                                Surface(
                                    color = bg,
                                    border = BorderStroke(1.dp, border),
                                    shape = RoundedCornerShape(7.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(34.dp)
                                        .clickable(enabled = busyEpisodeUrl.isEmpty()) {
                                            busyEpisodeUrl = ep.url
                                            onSelectEpisode(ep, currentSource.label)
                                        },
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 3.dp)) {
                                        Text(
                                            text = if (isBusy) "解密..." else ep.label,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            repeat(5 - rowEps.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    if (visibleEps.isEmpty()) {
                        Text("未找到匹配的集数", fontSize = 11.5.sp, color = Color(0xFF94A3B8))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

// =============================================================================
// ITEM 2 UI: Full VideoTitleInfoCard + Specs + StreamLinkProfile + Container Sheet
// =============================================================================

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NativeVideoInfoAndSpecsSheet(
    title: String,
    episodeLabel: String,
    streamUrl: String,
    isHls: Boolean,
    videoWidth: Int,
    videoHeight: Int,
    videoCodec: String,
    videoFps: Float,
    videoBitrateBps: Long,
    durationMs: Long,
    streamHeaders: Map<String, String>,
    useProxy: Boolean,
    onSwitchVariantUrl: (variantUrl: String, qualityLabel: String) -> Unit,
    onCopyStreamUrl: () -> Boolean,
    onReloadStream: () -> Unit,
    onOpenExternalPicker: () -> Unit,
    onLaunchFloatingOverlay: () -> Boolean,
    onToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val liveExoSpec = remember(videoWidth, videoHeight, videoCodec, videoFps, videoBitrateBps, streamUrl) {
        if (videoWidth > 0 && videoHeight > 0) {
            NativeVideoSpecInfo(
                qualityLabel = NativeVideoSpecsAndProfileEngine.mapDimensionsToQualityLabel(videoWidth, videoHeight),
                width = videoWidth,
                height = videoHeight,
                bandwidthBps = videoBitrateBps,
                frameRate = videoFps,
                codecs = videoCodec,
                codecLabel = NativeVideoSpecsAndProfileEngine.formatCodecLabel(videoCodec),
                source = "exoplayer",
            )
        } else {
            NativeVideoSpecsAndProfileEngine.inferQualityFromHints(streamUrl)
        }
    }
    val linkAnalysis = remember(streamUrl, streamHeaders) {
        NativeVideoSpecsAndProfileEngine.analyzeStreamLink(
            streamUrl = streamUrl,
            referer = streamHeaders["Referer"] ?: streamHeaders["referer"] ?: "",
            cookie = streamHeaders["Cookie"] ?: streamHeaders["cookie"] ?: "",
        )
    }
    val expiryStatus = remember(linkAnalysis.expiresAtMs) {
        NativeVideoSpecsAndProfileEngine.formatExpiryStatus(linkAnalysis.expiresAtMs)
    }

    var probing by remember { mutableStateOf(false) }
    var liveDiag by remember { mutableStateOf<NativeLiveStreamDiagnostic?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StreamForgeColors.SurfaceCard,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(max = 620.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // VideoTitleInfoCard Header (2-line title + EP badge)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val epBadge = NativeSeriesCatalogEngine.formatEpisodeBadgeLabel(episodeLabel)
                        if (epBadge.isNotEmpty()) {
                            Surface(color = Color(0xFF4F46E5), shape = RoundedCornerShape(4.dp)) {
                                Text(
                                    text = epBadge,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        val qLabel = liveDiag?.videoSpec?.qualityLabel?.ifEmpty { null } ?: liveExoSpec?.qualityLabel ?: ""
                        if (qLabel.isNotEmpty()) {
                            Surface(color = Color(0xFF065F46), shape = RoundedCornerShape(4.dp)) {
                                Text(
                                    text = qLabel,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFD1FAE5),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = title.ifBlank { "当前视频" },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val specLine = NativeVideoSpecsAndProfileEngine.formatVideoSpecDetails(liveExoSpec ?: liveDiag?.videoSpec)
                    if (specLine.isNotEmpty()) {
                        Text(specLine, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = StreamForgeColors.ReadyGreen)
                    }
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }

            // StreamLinkProfile Card
            Surface(
                color = StreamForgeColors.SurfaceElevated,
                border = BorderStroke(1.dp, Color(0xFF334155)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("直链画像（StreamLinkProfile）", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Surface(
                            color = when (linkAnalysis.type) {
                                "static_direct" -> Color(0xFF064E3B)
                                "signed_expiring" -> Color(0xFF78350F)
                                else -> Color(0xFF1E3A8A)
                            },
                            shape = RoundedCornerShape(5.dp),
                        ) {
                            Text(
                                text = "${linkAnalysis.label} · ${linkAnalysis.strategyLabel}",
                                fontSize = 10.sp,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(linkAnalysis.reason, fontSize = 11.sp, color = Color(0xFFCBD5E1))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (linkAnalysis.streamHost.isNotEmpty()) {
                            Text("CDN: ${linkAnalysis.streamHost}", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF94A3B8))
                        }
                        if (linkAnalysis.signatureKeys.isNotEmpty()) {
                            Text("签名键: ${linkAnalysis.signatureKeys.joinToString(",")}", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = StreamForgeColors.WarnAmber)
                        }
                        if (expiryStatus != null) {
                            Text(
                                text = expiryStatus.second,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (expiryStatus.first) Color(0xFFFB7185) else StreamForgeColors.ReadyGreen,
                            )
                        }
                        if (linkAnalysis.requiresReferer) Text("需 Referer", fontSize = 10.sp, color = Color(0xFF38BDF8))
                        if (linkAnalysis.requiresCookie) Text("需 Cookie", fontSize = 10.sp, color = Color(0xFFF472B6))
                    }
                }
            }

            // Live Stream Container & Quality Ladder Prober
            Surface(
                color = StreamForgeColors.SurfaceElevated,
                border = BorderStroke(1.dp, Color(0xFF334155)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("容器魔数与画质阶梯探测", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                            Text(
                                text = if (liveDiag != null) {
                                    "HTTP ${liveDiag!!.httpStatus} · ${liveDiag!!.latencyMs}ms · ${liveDiag!!.container.label}" +
                                        if (liveDiag!!.container.contentLengthBytes > 0L) " · ${NativeStore.formatBytes(liveDiag!!.container.contentLengthBytes)}" else ""
                                } else "Range 探测前 64KB 识别 MPEG-TS/MP4/HLS/DASH 与多码率分流",
                                fontSize = 10.5.sp,
                                color = Color(0xFF94A3B8),
                            )
                        }
                        FilledTonalButton(
                            enabled = !probing && streamUrl.isNotBlank(),
                            onClick = {
                                probing = true
                                scope.launch {
                                    liveDiag = withContext(Dispatchers.IO) {
                                        NativeVideoSpecsAndProfileEngine.probeLiveStreamSpecsAndContainer(streamUrl, streamHeaders, useProxy)
                                    }
                                    probing = false
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text(if (probing) "探测中..." else "深度探测", fontSize = 11.sp)
                        }
                    }

                    liveDiag?.let { d ->
                        if (d.container.summary.isNotEmpty()) {
                            Text(d.container.summary, fontSize = 10.5.sp, color = StreamForgeColors.ReadyGreen)
                        }
                        if (d.error.isNotEmpty()) {
                            Text("探测错误：${d.error}", fontSize = 10.5.sp, color = Color(0xFFFB7185))
                        }
                        val variants = d.videoSpec?.variants ?: emptyList()
                        if (variants.isNotEmpty()) {
                            Text("多清晰度分流（点击一键切换）：", fontSize = 10.5.sp, color = Color(0xFF94A3B8))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                variants.forEach { v ->
                                    val desc = buildString {
                                        append(v.label)
                                        val br = NativeVideoSpecsAndProfileEngine.formatBitrate(v.bandwidthBps)
                                        if (br.isNotEmpty()) append(" · $br")
                                        if (v.codecLabel.isNotEmpty()) append(" · ${v.codecLabel}")
                                    }
                                    OutlinedButton(
                                        enabled = v.url.isNotBlank(),
                                        onClick = {
                                            onDismiss()
                                            onSwitchVariantUrl(v.url, v.label)
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.height(30.dp),
                                    ) { Text(desc, fontSize = 10.5.sp, color = Color.White) }
                                }
                            }
                        }
                    }
                }
            }

            // Stream URL box
            Surface(
                color = Color(0xFF0F172A),
                border = BorderStroke(1.dp, Color(0xFF1E293B)),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = streamUrl,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFF94A3B8),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(8.dp),
                )
            }

            // Action Buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(onClick = {
                    onToast(if (onCopyStreamUrl()) "已复制流地址" else "复制失败")
                    onDismiss()
                }) { Text("复制流地址") }
                OutlinedButton(onClick = {
                    onDismiss()
                    onReloadStream()
                }) { Text("重连刷新", color = Color.White) }
                OutlinedButton(onClick = {
                    onDismiss()
                    onOpenExternalPicker()
                }) { Text("外部播放器", color = Color.White) }
                OutlinedButton(onClick = {
                    onDismiss()
                    if (!onLaunchFloatingOverlay()) onToast("请先授予悬浮窗权限")
                }) { Text("悬浮小窗", color = Color.White) }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

// =============================================================================
// ITEM 3 UI: Full Multi-External Player Picker Sheet (MX/VLC/MPV/CloudStream/Tunnel)
// =============================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NativeExternalPlayerPickerSheet(
    streamUrl: String,
    title: String,
    isHls: Boolean,
    referer: String,
    userAgent: String,
    cookie: String,
    positionMs: Long,
    useProxy: Boolean = false,
    onLaunched: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val players = remember { NativeExternalPlayerEngine.discoverExternalPlayers(context) }
    var defaultPlayer by remember { mutableStateOf(NativeExternalPlayerEngine.loadDefaultExternalPlayer(context)) }
    var setAsDefault by remember { mutableStateOf(false) }
    var useLocalProxyTunnel by remember { mutableStateOf(cookie.isNotBlank() || referer.isNotBlank()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StreamForgeColors.SurfaceCard,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("选择外部播放器", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(
                        text = "自动携带标题、进度与 Referer/UA/Cookie 请求头",
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8),
                    )
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }

            defaultPlayer?.let { def ->
                Surface(
                    color = Color(0xFF1E3A8A),
                    border = BorderStroke(1.dp, Color(0xFF3B82F6)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("当前默认：${def.label}", fontSize = 11.5.sp, color = Color.White, fontWeight = FontWeight.Medium)
                        TextButton(
                            onClick = {
                                NativeExternalPlayerEngine.clearDefaultExternalPlayer(context)
                                defaultPlayer = null
                                Toast.makeText(context, "已清除默认外部播放器", Toast.LENGTH_SHORT).show()
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        ) { Text("清除默认", fontSize = 11.sp, color = Color(0xFFBFDBFE)) }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("本机代理隧道转发", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Medium)
                    Text("解决 VLC/系统播放器不识别 Cookie/Referer/SOCKS5 的问题", fontSize = 10.5.sp, color = Color(0xFF94A3B8))
                }
                Switch(checked = useLocalProxyTunnel, onCheckedChange = { useLocalProxyTunnel = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("将本次选择设为默认播放器", fontSize = 12.sp, color = Color(0xFFCBD5E1))
                Switch(checked = setAsDefault, onCheckedChange = { setAsDefault = it })
            }

            HorizontalDivider(color = Color(0xFF1E293B))

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                players.forEach { app ->
                    Surface(
                        color = StreamForgeColors.SurfaceElevated,
                        border = BorderStroke(1.dp, if (app.installed) Color(0xFF059669) else Color(0xFF334155)),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (setAsDefault) {
                                    NativeExternalPlayerEngine.saveDefaultExternalPlayer(context, app)
                                    defaultPlayer = app
                                }
                                val (ok, msg) = NativeExternalPlayerEngine.launchExternalPlayer(
                                    context = context,
                                    streamUrl = streamUrl,
                                    title = title,
                                    isHls = isHls,
                                    packageName = app.packageName,
                                    referer = referer,
                                    userAgent = userAgent,
                                    cookie = cookie,
                                    positionMs = positionMs,
                                    useLocalProxyTunnel = useLocalProxyTunnel,
                                    useProxy = useProxy,
                                )
                                onLaunched(if (ok) "${app.label}：$msg" else msg)
                                if (ok) onDismiss()
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                if (!app.isChooser) {
                                    Text(app.packageName, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF94A3B8))
                                }
                            }
                            Surface(
                                color = if (app.installed) Color(0xFF065F46) else Color(0xFF1E293B),
                                shape = RoundedCornerShape(5.dp),
                            ) {
                                Text(
                                    text = if (app.isChooser) "系统路由" else if (app.installed) "已安装" else "预设",
                                    fontSize = 10.sp,
                                    color = if (app.installed) Color(0xFFD1FAE5) else Color(0xFF94A3B8),
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

// =============================================================================
// ITEM 4 UI: Full RepoImportModal (ZIP + URL + JSON/M3U + Preview + 3 Modes)
// =============================================================================

@Composable
fun NativeRepoImportModal(
    workspaces: List<NativeWorkspaceItem>,
    activeWorkspaceLabel: String,
    globalProxyEnabled: Boolean,
    preloadedZipBytes: Pair<String, ByteArray>? = null,
    onRequestPickZipFile: () -> Unit,
    onImported: (NativeAppSnapshot, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var inputMode by remember { mutableIntStateOf(0) } // 0 = URL/Text/JSON/M3U, 1 = Local ZIP
    var rawText by remember { mutableStateOf("") }
    var useProxy by remember { mutableStateOf(globalProxyEnabled) }
    var parsing by remember { mutableStateOf(false) }
    var parseError by remember { mutableStateOf("") }

    var parsed by remember { mutableStateOf<NativeParsedRepoImport?>(null) }
    var sourceFileName by remember { mutableStateOf("") }
    var selectedSiteIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var importMode by remember { mutableStateOf("new") } // "new" | "merge" | "replace"
    var labelInput by remember { mutableStateOf("") }
    var repoNameInput by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf("") }
    var applying by remember { mutableStateOf(false) }

    LaunchedEffect(preloadedZipBytes) {
        if (preloadedZipBytes != null) {
            inputMode = 1
            sourceFileName = preloadedZipBytes.first
            parsing = true
            parseError = ""
            val res = withContext(Dispatchers.IO) {
                NativeRepoZipImporterEngine.parseRepositoryZipBytes(preloadedZipBytes.second)
            }
            parsing = false
            res.onSuccess { data ->
                parsed = data
                selectedSiteIds = data.sites.map { it.id }.toSet()
                labelInput = data.label
                repoNameInput = data.githubRepoName
            }.onFailure { err ->
                parseError = err.message ?: "解析压缩包失败"
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!parsing && !applying) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (parsed == null) "多格式仓库包与订阅源导入" else "确认导入仓库包",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.Slate900,
                )
                Text(
                    text = if (parsed == null) {
                        "支持 .zip 备份包 / repo.json / sources.json / TVBox / M3U / 网址列表"
                    } else {
                        sourceFileName.ifBlank { parsed!!.configSummary() }
                    },
                    fontSize = 10.5.sp,
                    color = StreamForgeLightColors.Slate500,
                )
            }
        },
        text = {
            val data = parsed
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (data == null) {
                    // Input Stage
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = inputMode == 0,
                            onClick = { inputMode = 0 },
                            label = { Text("订阅链接 / JSON / M3U", fontSize = 11.sp) },
                        )
                        FilterChip(
                            selected = inputMode == 1,
                            onClick = { inputMode = 1 },
                            label = { Text("本地 .zip 仓库包", fontSize = 11.sp) },
                        )
                    }

                    if (inputMode == 0) {
                        OutlinedTextField(
                            value = rawText,
                            onValueChange = { rawText = it },
                            placeholder = { Text("粘贴 repo.json / sources.json 链接、TVBox JSON、M3U 或多行网址...", fontSize = 11.sp) },
                            minLines = 4,
                            maxLines = 7,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("走代理拉取并标记导入站点走代理", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                            Switch(checked = useProxy, onCheckedChange = { useProxy = it })
                        }
                        Button(
                            enabled = !parsing && rawText.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                parsing = true
                                parseError = ""
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        NativeRepoZipImporterEngine.parseTextOrUrlImport(rawText, useProxy)
                                    }
                                    parsing = false
                                    res.onSuccess { d ->
                                        parsed = d
                                        sourceFileName = if (rawText.trim().startsWith("http", true)) rawText.trim() else "粘贴内容解析"
                                        selectedSiteIds = d.sites.map { it.id }.toSet()
                                        labelInput = d.label
                                        repoNameInput = d.githubRepoName
                                    }.onFailure { err ->
                                        parseError = err.message ?: "解析失败"
                                    }
                                }
                            },
                        ) {
                            Text(if (parsing) "正在解析预检..." else "解析并预览站点", fontSize = 12.sp)
                        }
                    } else {
                        Surface(
                            color = StreamForgeLightColors.Blue50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "支持导入导出的 CloudStreamForge .zip 仓库包（优先读取 workspace-backup.json 无损还原，兼容旧版 sources.json / repo.json / plugins.json）。",
                                    fontSize = 11.sp,
                                    color = StreamForgeLightColors.Slate700,
                                )
                                Button(
                                    enabled = !parsing,
                                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = onRequestPickZipFile,
                                ) {
                                    Text(if (parsing) "正在解析 ZIP..." else "选择本地 .zip 仓库包", fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    if (parseError.isNotBlank()) {
                        Text(parseError, fontSize = 11.sp, color = StreamForgeLightColors.Rose600)
                    }
                } else {
                    // Preview & Merge Mode Confirmation Stage (exact RepoImportModal.tsx parity)
                    val enabledCount = data.sites.count { it.enabled }
                    val dualCheckedCount = data.sites.count { it.searchVerified && it.playbackVerified }
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(data.label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = StreamForgeLightColors.Slate900)
                                Surface(
                                    color = StreamForgeLightColors.White,
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                    shape = RoundedCornerShape(5.dp),
                                ) {
                                    val fmtLabel = when (data.sourceFormat) {
                                        "backup" -> "无损备份包"
                                        "legacy" -> "规则还原包"
                                        "m3u" -> "M3U 源"
                                        else -> "多格式解析"
                                    }
                                    Text(fmtLabel, fontSize = 10.sp, color = StreamForgeLightColors.Slate700, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                }
                            }
                            Text(
                                text = "共 ${data.sites.size} 站（已选 ${selectedSiteIds.size} · 启用 $enabledCount）· 双✓全通 $dualCheckedCount · 作者：${data.author}",
                                fontSize = 11.sp,
                                color = StreamForgeLightColors.Slate600,
                            )
                        }
                    }

                    if (data.warnings.isNotEmpty()) {
                        Surface(
                            color = StreamForgeLightColors.Amber50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Amber200),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                data.warnings.forEach { w ->
                                    Text("⚠ $w", fontSize = 10.5.sp, color = StreamForgeLightColors.Amber700)
                                }
                            }
                        }
                    }

                    // Site preview checkboxes
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("包内站点预览（勾选要导入的站点）", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate600)
                        TextButton(
                            onClick = {
                                selectedSiteIds = if (selectedSiteIds.size == data.sites.size) emptySet()
                                else data.sites.map { it.id }.toSet()
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        ) {
                            Text(if (selectedSiteIds.size == data.sites.size) "全不选" else "全选", fontSize = 11.sp)
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        data.sites.take(24).forEach { s ->
                            val checked = selectedSiteIds.contains(s.id)
                            Surface(
                                color = StreamForgeLightColors.White,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedSiteIds = if (checked) selectedSiteIds - s.id else selectedSiteIds + s.id
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { c ->
                                            selectedSiteIds = if (c) selectedSiteIds + s.id else selectedSiteIds - s.id
                                        },
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(s.name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate900, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(s.mainUrl, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = StreamForgeLightColors.Slate500, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (s.searchVerified && s.playbackVerified) {
                                        Surface(color = StreamForgeLightColors.Emerald50, shape = RoundedCornerShape(4.dp)) {
                                            Text("双✓", fontSize = 9.5.sp, color = StreamForgeLightColors.Emerald700, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                                        }
                                    }
                                }
                            }
                        }
                        if (data.sites.size > 24) {
                            Text("另有 ${data.sites.size - 24} 个站点（已默认勾选）", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate500)
                        }
                    }

                    // 3 Import Modes
                    Text("导入方式（当前库：$activeWorkspaceLabel）", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate600)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            Triple("new", "新建独立仓库", "不改现有库"),
                            Triple("merge", "合并到当前", "按网址去重"),
                            Triple("replace", "覆盖当前仓库", "替换全部站点"),
                        ).forEach { (id, title, sub) ->
                            val active = importMode == id
                            Surface(
                                color = if (active) StreamForgeLightColors.Slate900 else StreamForgeLightColors.White,
                                border = BorderStroke(1.dp, if (active) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        importMode = id
                                        formError = ""
                                    },
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (active) Color.White else StreamForgeLightColors.Slate900)
                                    Text(sub, fontSize = 9.5.sp, color = if (active) StreamForgeLightColors.Slate300 else StreamForgeLightColors.Slate500)
                                }
                            }
                        }
                    }

                    if (importMode == "new") {
                        OutlinedTextField(
                            value = labelInput,
                            onValueChange = { labelInput = it },
                            label = { Text("新仓库名称", fontSize = 10.5.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = repoNameInput,
                            onValueChange = { repoNameInput = it },
                            label = { Text("GitHub 仓库名", fontSize = 10.5.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (formError.isNotBlank()) {
                        Text(formError, fontSize = 11.sp, color = StreamForgeLightColors.Rose600)
                    }
                }
            }
        },
        confirmButton = {
            val data = parsed
            if (data != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        enabled = !applying,
                        onClick = { parsed = null; formError = "" },
                    ) { Text("重新选择", fontSize = 11.5.sp) }
                    Button(
                        enabled = !applying && selectedSiteIds.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        onClick = {
                            if (importMode == "new") {
                                if (labelInput.trim().isEmpty()) {
                                    formError = "请填写新仓库显示名称"
                                    return@Button
                                }
                                val (okRepo, msgOrName) = NativeRepoZipImporterEngine.validateGitHubRepoName(repoNameInput)
                                if (!okRepo) {
                                    formError = msgOrName
                                    return@Button
                                }
                                val dup = workspaces.firstOrNull { it.githubRepoName.equals(msgOrName, ignoreCase = true) }
                                if (dup != null) {
                                    formError = "GitHub 仓库名已被「${dup.label}」使用，请换一个名称"
                                    return@Button
                                }
                            }
                            applying = true
                            formError = ""
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    NativeStore.applyImportedWorkspacePackage(
                                        context = context,
                                        imported = data,
                                        selectedSiteIds = selectedSiteIds,
                                        mode = importMode,
                                        overrideLabel = labelInput,
                                        overrideRepoName = repoNameInput,
                                        markUseProxy = useProxy,
                                    )
                                }
                                applying = false
                                res.onSuccess { (updated, msg) ->
                                    onImported(updated, msg)
                                }.onFailure { err ->
                                    formError = err.message ?: "导入失败"
                                }
                            }
                        },
                    ) {
                        val btnText = when {
                            applying -> "导入中..."
                            importMode == "new" -> "导入为新仓库"
                            importMode == "merge" -> "合并到当前仓库"
                            else -> "覆盖当前仓库"
                        }
                        Text(btnText, fontSize = 11.5.sp)
                    }
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !parsing && !applying, onClick = onDismiss) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

private fun NativeParsedRepoImport.configSummary(): String =
    "$label · ${sites.size} 个站点 · $author"

// =============================================================================
// ITEM 5A UI: In-Player HistoryBottomSheet (Quick Switch Without Leaving Player)
// =============================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NativePlayerHistoryBottomSheet(
    currentTitle: String,
    currentSiteHost: String,
    onSelectHistoryItem: (NativeWatchHistoryItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var items by remember { mutableStateOf<List<NativeWatchHistoryItem>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var filterTab by remember { mutableIntStateOf(0) } // 0=全部, 1=未看完, 2=已看完, 3=同站点

    LaunchedEffect(Unit) {
        items = withContext(Dispatchers.IO) {
            NativeStore.loadSnapshot(context).watchHistory
        }
    }

    val filtered = remember(items, search, filterTab, currentSiteHost) {
        val q = search.trim().lowercase()
        items.filter { h ->
            val tabMatch = when (filterTab) {
                1 -> !h.completed
                2 -> h.completed
                3 -> currentSiteHost.isNotBlank() && (h.pageUrl.contains(currentSiteHost, true) || h.streamUrl.contains(currentSiteHost, true))
                else -> true
            }
            val textMatch = q.isEmpty() || h.title.lowercase().contains(q) || h.siteName.lowercase().contains(q) || h.episodeLabel.lowercase().contains(q)
            tabMatch && textMatch
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StreamForgeColors.SurfaceCard,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(max = 580.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("观看历史（播放器内快切）", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Surface(color = StreamForgeColors.SurfaceElevated, shape = RoundedCornerShape(5.dp)) {
                        Text("${filtered.size} 条", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF94A3B8), modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("搜索影片名 / 站点 / 集数...", fontSize = 11.5.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("全部", "未看完", "已看完", "同站点").forEachIndexed { idx, label ->
                    FilterChip(
                        selected = filterTab == idx,
                        onClick = { filterTab = idx },
                        label = { Text(label, fontSize = 11.sp) },
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(filtered, key = { it.key }) { item ->
                    val isCurrent = item.title == currentTitle
                    val progress = when {
                        item.progressRatio > 0.0 -> item.progressRatio.toFloat().coerceIn(0f, 1f)
                        item.durationSeconds > 0.0 -> (item.currentTimeSeconds / item.durationSeconds).toFloat().coerceIn(0f, 1f)
                        else -> 0f
                    }
                    val playableUrl = item.streamUrl.ifBlank { "" }
                    Surface(
                        color = if (isCurrent) Color(0xFF1E3A8A) else StreamForgeColors.SurfaceElevated,
                        border = BorderStroke(1.dp, if (isCurrent) Color(0xFF60A5FA) else Color(0xFF334155)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = playableUrl.isNotBlank()) {
                                onSelectHistoryItem(item)
                                onDismiss()
                            },
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = item.title,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (item.episodeLabel.isNotBlank()) {
                                    Surface(color = Color(0xFF4F46E5), shape = RoundedCornerShape(4.dp)) {
                                        Text(
                                            text = NativeSeriesCatalogEngine.formatEpisodeBadgeLabel(item.episodeLabel),
                                            fontSize = 9.5.sp,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "${item.siteName.ifBlank { "直链" }} · ${if (item.completed) "已看完" else "${(progress * 100).toInt()}%"}",
                                    fontSize = 10.5.sp,
                                    color = Color(0xFF94A3B8),
                                )
                                Text(
                                    text = if (playableUrl.isNotBlank()) "点击秒切播放 ›" else "无直链缓存",
                                    fontSize = 10.5.sp,
                                    color = if (playableUrl.isNotBlank()) StreamForgeColors.ReadyGreen else Color(0xFF64748B),
                                )
                            }
                            if (progress > 0f) {
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(2.dp)),
                                    color = StreamForgeColors.ReadyGreen,
                                    trackColor = Color(0xFF1E293B),
                                )
                            }
                        }
                    }
                }
                if (filtered.isEmpty()) {
                    item {
                        Text(
                            text = "暂无匹配的观看历史记录",
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8),
                            modifier = Modifier.padding(vertical = 18.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

// =============================================================================
// ITEM 5B UI: Silent Sniff Template & Adblock Bypass Workbench Dialog
// =============================================================================

@Composable
fun NativeSilentSniffAndAdblockDialog(
    initialUrl: String = "",
    globalProxyEnabled: Boolean,
    onPlayStream: (streamUrl: String, title: String, referer: String, cookie: String, isHls: Boolean, useProxy: Boolean) -> Unit,
    onOpenInAppBrowser: (url: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var urlInput by remember(initialUrl) { mutableStateOf(initialUrl) }
    var useProxy by remember { mutableStateOf(globalProxyEnabled) }
    var running by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<NativeSilentSniffReport?>(null) }
    var warmedList by remember { mutableStateOf(NativeSilentSniffAndAdblockEngine.listWarmedOrigins()) }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("后台静默嗅探模板 & 反广告屏蔽引擎", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = StreamForgeLightColors.Slate900)
                Text("自动提取反屏蔽 Cookie/Beacon 预热、过滤广告短片、按速度与画质排序直链", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate500)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("视频播放页 / 详情页 URL", fontSize = 10.5.sp) },
                    placeholder = { Text("https://example.com/vodplay/12345-1-1.html", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("启用本机 SOCKS5 代理探测", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    Switch(checked = useProxy, onCheckedChange = { useProxy = it })
                }
                Button(
                    enabled = !running && urlInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        running = true
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                NativeSilentSniffAndAdblockEngine.runNativeSilentSniffPipeline(
                                    context = context,
                                    targetUrl = urlInput,
                                    title = "静默嗅探直链",
                                    useProxy = useProxy,
                                )
                            }
                            report = res
                            warmedList = NativeSilentSniffAndAdblockEngine.listWarmedOrigins()
                            running = false
                        }
                    },
                ) {
                    Text(if (running) "正在静默抓流 + 反屏蔽预热..." else "开始静默嗅探与广告过滤", fontSize = 12.sp)
                }

                // Warmed origins status
                Surface(
                    color = StreamForgeLightColors.Slate50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "已反屏蔽预热域名：${warmedList.size} 个",
                            fontSize = 11.sp,
                            color = StreamForgeLightColors.Slate700,
                        )
                        if (warmedList.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    NativeSilentSniffAndAdblockEngine.clearAllAdblockWarmed()
                                    warmedList = emptyList()
                                    Toast.makeText(context, "已清空预热缓存", Toast.LENGTH_SHORT).show()
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) { Text("清空", fontSize = 11.sp, color = StreamForgeLightColors.Rose600) }
                        }
                    }
                }

                report?.let { r ->
                    Surface(
                        color = if (r.playableCount > 0) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Amber50,
                        border = BorderStroke(1.dp, if (r.playableCount > 0) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Amber200),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = r.summaryText,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (r.playableCount > 0) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Amber700,
                            )
                            Text(
                                text = "总耗时 ${r.totalElapsedMs}ms · 测试 ${r.totalRoutesTested} 路 · 反屏蔽预热 ${if (r.adblockBypassApplied) "已触发" else "未触发"}",
                                fontSize = 10.5.sp,
                                color = StreamForgeLightColors.Slate600,
                            )
                            if (r.shouldPromptBrowser) {
                                OutlinedButton(
                                    onClick = {
                                        onDismiss()
                                        onOpenInAppBrowser(r.targetUrl)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("打开内置浏览器过一次人机验证 ›", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                                }
                            }
                        }
                    }

                    r.routes.forEach { route ->
                        Surface(
                            color = StreamForgeLightColors.White,
                            border = BorderStroke(
                                1.dp,
                                when {
                                    route.isAdSuspect -> StreamForgeLightColors.Rose200
                                    route.playable -> StreamForgeLightColors.Emerald200
                                    else -> StreamForgeLightColors.Slate200
                                },
                            ),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("${route.serverLabel} (${route.streamType.uppercase()})", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = StreamForgeLightColors.Slate900)
                                    Text(
                                        text = if (route.isAdSuspect) "广告已降权" else if (route.playable) "正片可用" else "待确认",
                                        fontSize = 10.sp,
                                        color = if (route.isAdSuspect) StreamForgeLightColors.Rose600 else if (route.playable) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Amber700,
                                    )
                                }
                                Text(route.statusText, fontSize = 10.5.sp, color = StreamForgeLightColors.Slate600)
                                Text(
                                    text = route.streamUrl,
                                    fontSize = 9.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = StreamForgeLightColors.Slate500,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(
                                        onClick = {
                                            onDismiss()
                                            onPlayStream(route.streamUrl, r.title, route.referer, route.cookie, route.streamType == "hls", useProxy)
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.height(30.dp),
                                    ) { Text("原生播放", fontSize = 11.sp) }
                                    OutlinedButton(
                                        onClick = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            cm?.setPrimaryClip(ClipData.newPlainText("stream", route.streamUrl))
                                            Toast.makeText(context, "已复制直链", Toast.LENGTH_SHORT).show()
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.height(30.dp),
                                    ) { Text("复制直链", fontSize = 11.sp) }
                                }
                            }
                        }
                    }

                    if (r.logs.isNotEmpty()) {
                        Surface(
                            color = StreamForgeLightColors.Slate900,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = r.logs.joinToString("\n"),
                                fontSize = 9.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFF94A3B8),
                                modifier = Modifier.padding(8.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(enabled = !running, onClick = onDismiss) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}
