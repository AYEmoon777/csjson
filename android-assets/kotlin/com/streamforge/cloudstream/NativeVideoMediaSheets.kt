package com.streamforge.cloudstream

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-parity native Jetpack Compose UI for Item 6:
 * - Tab 1: VideoSliceStrip (real original-resolution lossless PNG frame extraction, 4 presets + custom range + 1..20 batch + thumbnail strip + SliceLightboxModal)
 * - Tab 2: VideoPreviewReel (smart RGBA highlight scoring vs uniform selection, 15s/30s/45s, thumbnail cards, audio-enabled multi-segment reel playback)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NativeVideoSlicesAndReelSheet(
    videoTitle: String,
    streamUrl: String,
    requestHeaders: Map<String, String>,
    durationMs: Long,
    positionMs: Long,
    slices: List<NativeVideoMediaTools.NativeVideoSliceItem>,
    onAppendSlice: (NativeVideoMediaTools.NativeVideoSliceItem) -> Unit,
    onClearSlices: () -> Unit,
    previewReel: NativeVideoMediaTools.NativeGeneratedPreviewReel?,
    onPreviewReelChange: (NativeVideoMediaTools.NativeGeneratedPreviewReel?) -> Unit,
    reelPlaying: Boolean,
    reelMuted: Boolean,
    reelSegmentIndex: Int,
    onStartReelPlayback: (Int) -> Unit,
    onToggleReelPause: () -> Unit,
    onToggleReelMute: () -> Unit,
    onStopReel: () -> Unit,
    onSeekToMs: (Long, String) -> Unit,
    onToggleOrientation: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val durationSec = max(0.0, durationMs / 1000.0)

    var activeTab by remember { mutableIntStateOf(0) } // 0 = Real Frame Slices, 1 = Smart Highlight Reel

    // Slice extraction controls (exact Web parity)
    var presetMode by remember { mutableStateOf(NativeVideoMediaTools.SlicePresetMode.RANDOM_FULL) }
    var batchCount by remember { mutableIntStateOf(NativeVideoMediaTools.SLICE_INITIAL_COUNT) }
    var customStartInput by remember { mutableStateOf("") }
    var customEndInput by remember { mutableStateOf("") }
    var slicingActive by remember { mutableStateOf(false) }
    var sliceDone by remember { mutableIntStateOf(0) }
    var sliceTotal by remember { mutableIntStateOf(0) }
    var sliceStatusText by remember { mutableStateOf("") }
    var sliceError by remember { mutableStateOf("") }
    var sliceJob by remember { mutableStateOf<Job?>(null) }
    var lightboxIndex by remember { mutableIntStateOf(-1) }

    // Preview Reel controls (exact Web parity)
    var reelMode by remember { mutableStateOf(NativeVideoMediaTools.PreviewMode.SMART) }
    var reelTargetSeconds by remember { mutableIntStateOf(30) }
    var reelGenerating by remember { mutableStateOf(false) }
    var reelProgress by remember { mutableStateOf<NativeVideoMediaTools.NativePreviewProgress?>(null) }
    var reelError by remember { mutableStateOf("") }
    var reelJob by remember { mutableStateOf<Job?>(null) }

    ModalBottomSheet(
        onDismissRequest = {
            if (!slicingActive && !reelGenerating) onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header + Mode Tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "无损切片 & 精华短片预览",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "总长 ${NativeVideoMediaTools.formatSliceTime(durationSec)} · 已抽 ${slices.size} 张无损原图",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = {
                        sliceJob?.cancel()
                        reelJob?.cancel()
                        onDismiss()
                    },
                ) {
                    Text("关闭")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    label = { Text("无损抽帧切片 (${slices.size})", fontSize = 12.sp) },
                    modifier = Modifier.weight(1f),
                )
                FilterChip(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    label = { Text("智能精华预览${if (previewReel != null) " (${previewReel.segments.size}段)" else ""}", fontSize = 12.sp) },
                    modifier = Modifier.weight(1f),
                )
            }

            HorizontalDivider()

            if (activeTab == 0) {
                // === TAB 1: REAL VIDEO FRAME SLICING (VideoSliceStrip) ===
                Text(
                    text = "抽帧模式与区间",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    NativeVideoMediaTools.SlicePresetMode.values().forEach { mode ->
                        FilterChip(
                            selected = presetMode == mode,
                            onClick = { presetMode = mode },
                            label = { Text(mode.label, fontSize = 11.5.sp) },
                        )
                    }
                }
                Text(
                    text = presetMode.desc,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (presetMode == NativeVideoMediaTools.SlicePresetMode.CUSTOM) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = customStartInput,
                            onValueChange = { customStartInput = it },
                            label = { Text("起始 (如 01:30)", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = customEndInput,
                            onValueChange = { customEndInput = it },
                            label = { Text("结束 (如 12:00)", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // Batch Count Selector (1..20)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "本次切片数量（1～20 张无损 PNG）",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { batchCount = NativeVideoMediaTools.clampSliceBatchCount(batchCount - 1) },
                            enabled = !slicingActive && batchCount > NativeVideoMediaTools.SLICE_MIN_BATCH,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text("-") }
                        Text(
                            text = "$batchCount 张",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        OutlinedButton(
                            onClick = { batchCount = NativeVideoMediaTools.clampSliceBatchCount(batchCount + 1) },
                            enabled = !slicingActive && batchCount < NativeVideoMediaTools.SLICE_MAX_BATCH,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text("+") }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(3, 5, 8, 12, 20).forEach { preset ->
                        FilterChip(
                            selected = batchCount == preset,
                            onClick = { if (!slicingActive) batchCount = preset },
                            label = { Text("${preset}张", fontSize = 11.sp) },
                        )
                    }
                }

                // Action buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (slicingActive) {
                        Button(
                            onClick = {
                                sliceJob?.cancel()
                                slicingActive = false
                                sliceStatusText = "已停止抽帧"
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("停止抽帧 ($sliceDone/$sliceTotal)")
                        }
                    } else {
                        Button(
                            onClick = {
                                sliceError = ""
                                var startSec: Double? = null
                                var endSec: Double? = null
                                if (presetMode == NativeVideoMediaTools.SlicePresetMode.CUSTOM) {
                                    startSec = NativeVideoMediaTools.parseSliceTimeInput(customStartInput)
                                    endSec = NativeVideoMediaTools.parseSliceTimeInput(customEndInput)
                                    if (startSec != null && endSec != null && endSec <= startSec) {
                                        sliceError = "结束时间必须大于起始时间"
                                        return@Button
                                    }
                                }
                                slicingActive = true
                                sliceDone = 0
                                sliceTotal = batchCount
                                sliceStatusText = "正在初始化无损解码器..."
                                sliceJob = scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        NativeVideoMediaTools.captureVideoFrameSlicesNative(
                                            context = context,
                                            streamUrl = streamUrl,
                                            headers = requestHeaders,
                                            count = batchCount,
                                            durationHintSeconds = durationSec,
                                            startIndex = slices.size,
                                            presetMode = presetMode,
                                            rangeStartSeconds = startSec,
                                            rangeEndSeconds = endSec,
                                            existingTimes = slices.map { it.timeSeconds },
                                            onProgress = { d, t, lbl ->
                                                scope.launch {
                                                    sliceDone = d
                                                    sliceTotal = t
                                                    sliceStatusText = "正在抽取无损帧 ${d + 1}/$t · $lbl"
                                                }
                                            },
                                            onSlice = { item, d, t ->
                                                scope.launch {
                                                    sliceDone = d
                                                    sliceTotal = t
                                                    onAppendSlice(item)
                                                }
                                            },
                                        )
                                    }
                                    slicingActive = false
                                    if (res.capturedCount > 0) {
                                        val totalSlicesNow = slices.size + res.capturedCount
                                        withContext(Dispatchers.IO) {
                                            NativeStore.markWatchHistorySlicedByStreamOrTitle(
                                                context = context,
                                                streamUrl = streamUrl,
                                                videoTitle = videoTitle,
                                                sliceCount = totalSlicesNow,
                                            )
                                        }
                                    }
                                    if (!res.error.isNullOrBlank()) {
                                        sliceError = res.error
                                        sliceStatusText = ""
                                    } else {
                                        sliceStatusText = "完成！新增 ${res.capturedCount} 张原始分辨率无损 PNG"
                                    }
                                }
                            },
                            enabled = streamUrl.isNotBlank() && durationSec > 1.0,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (slices.isEmpty()) "一键抽帧 ($batchCount 张)" else "继续追加 $batchCount 张")
                        }
                    }
                    if (slices.isNotEmpty() && !slicingActive) {
                        OutlinedButton(
                            onClick = {
                                onClearSlices()
                                NativeVideoMediaTools.clearVideoSliceCache(context)
                                sliceStatusText = "已清空当前切片缓存"
                            },
                        ) {
                            Text("清空")
                        }
                    }
                }

                if (slicingActive && sliceTotal > 0) {
                    LinearProgressIndicator(
                        progress = { (sliceDone.toFloat() / sliceTotal.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (sliceStatusText.isNotBlank()) {
                    Text(sliceStatusText, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary)
                }
                if (sliceError.isNotBlank()) {
                    Text(sliceError, fontSize = 11.5.sp, color = Color(0xFFDC2626))
                }

                // Real Thumbnail Strip (Horizontal scrollable cards)
                if (slices.isNotEmpty()) {
                    Text(
                        text = "左右滑动查看无损切片缩略图 · 点击打开原图灯箱（支持缩放/全屏/下载/从此播放）",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        itemsIndexed(slices, key = { _, it -> it.id }) { idx, item ->
                            SliceThumbCard(
                                item = item,
                                onClick = { lightboxIndex = idx },
                            )
                        }
                    }
                }

                // Quick 12-segment fallback time jumps (always available even for DRM/encrypted HLS)
                if (durationMs > 30_000L) {
                    HorizontalDivider()
                    val sliceCount = 12
                    val sliceStepMs = (durationMs / sliceCount).coerceAtLeast(1000L)
                    val activeIdx = ((positionMs / sliceStepMs).toInt()).coerceIn(0, sliceCount - 1)
                    Text(
                        text = "快速时间点直达（12 等分 · 点击立刻跳转）",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (idx in 0 until sliceCount) {
                            val ts = if (idx == 0) 0L else min(durationMs - 1000L, idx * sliceStepMs)
                            FilterChip(
                                selected = idx == activeIdx,
                                onClick = {
                                    onSeekToMs(ts, "已跳至分片 #${idx + 1} (${NativeVideoMediaTools.formatSliceTime(ts / 1000.0)})")
                                    onDismiss()
                                },
                                label = {
                                    Text(
                                        "#${idx + 1} ${NativeVideoMediaTools.formatSliceTime(ts / 1000.0)}",
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                },
                            )
                        }
                    }
                }
            } else {
                // === TAB 2: SMART HIGHLIGHT VIDEO PREVIEW REEL (VideoPreviewReel) ===
                Text(
                    text = "智能分析画面对比度/饱和度/清晰度/动态变化，自动识别高潮片段并连播（支持带音频）",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NativeVideoMediaTools.PreviewMode.values().forEach { m ->
                        FilterChip(
                            selected = reelMode == m,
                            onClick = { if (!reelGenerating) reelMode = m },
                            label = { Text(m.label, fontSize = 12.sp) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("预览总长：", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    listOf(15, 30, 45).forEach { sec ->
                        FilterChip(
                            selected = reelTargetSeconds == sec,
                            onClick = { if (!reelGenerating) reelTargetSeconds = sec },
                            label = { Text("${sec}秒", fontSize = 11.5.sp) },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (reelGenerating) {
                        Button(
                            onClick = {
                                reelJob?.cancel()
                                reelGenerating = false
                                reelProgress = null
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("取消生成")
                        }
                    } else {
                        Button(
                            onClick = {
                                reelError = ""
                                reelGenerating = true
                                reelJob = scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        NativeVideoMediaTools.generateVideoPreviewReelNative(
                                            context = context,
                                            streamUrl = streamUrl,
                                            headers = requestHeaders,
                                            mode = reelMode,
                                            targetTotalSeconds = reelTargetSeconds,
                                            durationHintSeconds = durationSec,
                                            onProgress = { prog ->
                                                scope.launch { reelProgress = prog }
                                            },
                                        )
                                    }
                                    reelGenerating = false
                                    res.onSuccess { reel ->
                                        onPreviewReelChange(reel)
                                    }.onFailure { err ->
                                        reelError = err.message ?: "生成精华预览失败"
                                    }
                                }
                            },
                            enabled = streamUrl.isNotBlank() && durationSec > 4.0,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (previewReel == null) "生成精华预览短片" else "重新生成")
                        }
                    }
                    if (previewReel != null && !reelGenerating) {
                        OutlinedButton(
                            onClick = {
                                onStopReel()
                                onPreviewReelChange(null)
                                reelProgress = null
                            },
                        ) {
                            Text("清除")
                        }
                    }
                }

                val prog = reelProgress
                if (reelGenerating && prog != null) {
                    LinearProgressIndicator(
                        progress = { (prog.percent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("${prog.percent}% · ${prog.text}", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary)
                }
                if (reelError.isNotBlank()) {
                    Text(reelError, fontSize = 11.5.sp, color = Color(0xFFDC2626))
                }

                if (previewReel != null) {
                    if (previewReel.notice.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = previewReel.notice,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(8.dp),
                            )
                        }
                    }

                    // Reel Playback Controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                if (reelPlaying) {
                                    onToggleReelPause()
                                } else {
                                    onStartReelPlayback(reelSegmentIndex.coerceIn(0, previewReel.segments.lastIndex))
                                    onDismiss()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (reelPlaying) "暂停连播预览" else "连播预览 (${previewReel.totalDurationSeconds}s)")
                        }
                        FilledTonalButton(
                            onClick = onToggleReelMute,
                        ) {
                            Text(if (reelMuted) "已静音" else "开启音频")
                        }
                    }

                    Text(
                        text = "共精选 ${previewReel.segments.size} 段（点击任意片段直接在主播放器从此起播）",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                    )

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        itemsIndexed(previewReel.segments) { idx, seg ->
                            ReelSegmentCard(
                                seg = seg,
                                isActive = reelPlaying && idx == reelSegmentIndex,
                                onPlaySegment = {
                                    onStartReelPlayback(idx)
                                    onDismiss()
                                },
                                onJumpMain = {
                                    onStopReel()
                                    onSeekToMs(
                                        (seg.startSeconds * 1000.0).toLong(),
                                        "已跳至「${seg.tag}」${seg.startLabel}",
                                    )
                                    onDismiss()
                                },
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
    }

    // Full-Screen Original-Resolution Slice Lightbox Modal (Exact Web SliceLightboxModal parity)
    if (lightboxIndex in slices.indices) {
        NativeSliceLightboxDialog(
            slices = slices,
            initialIndex = lightboxIndex,
            videoTitle = videoTitle,
            onToggleOrientation = onToggleOrientation,
            onPlayFromSlice = { slice ->
                lightboxIndex = -1
                onSeekToMs((slice.timeSeconds * 1000.0).toLong(), "从切片 #${slice.index} (${slice.timeLabel}) 起播")
                onDismiss()
            },
            onDismiss = { lightboxIndex = -1 },
        )
    }
}

@Composable
private fun rememberBitmapFromFile(filePath: String, maxSampleWidth: Int): ImageBitmap? {
    var bmp by remember(filePath, maxSampleWidth) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(filePath, maxSampleWidth) {
        if (filePath.isBlank()) {
            bmp = null
            return@LaunchedEffect
        }
        val decoded: Bitmap? = withContext(Dispatchers.IO) {
            try {
                val f = File(filePath)
                if (!f.exists()) return@withContext null
                if (maxSampleWidth > 0) {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(filePath, opts)
                    var sample = 1
                    while (opts.outWidth / sample > maxSampleWidth * 2) sample *= 2
                    BitmapFactory.decodeFile(filePath, BitmapFactory.Options().apply { inSampleSize = sample })
                } else {
                    BitmapFactory.decodeFile(filePath)
                }
            } catch (_: Throwable) {
                null
            }
        }
        bmp = decoded?.asImageBitmap()
    }
    return bmp
}

@Composable
private fun SliceThumbCard(
    item: NativeVideoMediaTools.NativeVideoSliceItem,
    onClick: () -> Unit,
) {
    val thumb = rememberBitmapFromFile(item.filePath, maxSampleWidth = 360)
    Surface(
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier
            .width(164.dp)
            .clickable(onClick = onClick),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color(0xFF0F172A)),
                contentAlignment = Alignment.Center,
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb,
                        contentDescription = "切片 #${item.index}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text("解码中...", fontSize = 10.sp, color = Color(0xFF94A3B8))
                }
                Surface(
                    color = Color(0xB3020617),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp),
                ) {
                    Text(
                        text = "#${item.index}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                Surface(
                    color = Color(0xB3020617),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp),
                ) {
                    Text(
                        text = item.timeLabel,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${item.width}×${item.height}",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = NativeVideoMediaTools.formatBlobSize(item.byteSize),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun ReelSegmentCard(
    seg: NativeVideoMediaTools.NativePreviewHighlightSegment,
    isActive: Boolean,
    onPlaySegment: () -> Unit,
    onJumpMain: () -> Unit,
) {
    val thumb = rememberBitmapFromFile(seg.thumbPath, maxSampleWidth = 320)
    Surface(
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(
            width = if (isActive) 2.dp else 1.dp,
            color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        color = if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier.width(156.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color(0xFF0F172A))
                    .clickable(onClick = onPlaySegment),
                contentAlignment = Alignment.Center,
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb,
                        contentDescription = seg.tag,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(seg.startLabel, color = Color.White, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                }
                Surface(
                    color = when (seg.tag) {
                        "高潮" -> Color(0xD9DC2626)
                        "开场" -> Color(0xD92563EB)
                        "精彩" -> Color(0xD9D97706)
                        else -> Color(0xB30F172A)
                    },
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp),
                ) {
                    Text(
                        text = "#${seg.index} ${seg.tag}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                Surface(
                    color = Color(0xB3020617),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp),
                ) {
                    Text(
                        text = "${seg.startLabel} · ${seg.durationSeconds}s",
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "评分 ${seg.score.roundToInt()}",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "从此播",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(onClick = onJumpMain)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/**
 * Full-screen lossless original-resolution Slice Lightbox (Exact Web SliceLightboxModal parity):
 * Pinch-to-zoom / +/- zoom (1x..4x), pan drag, Fit Screen reset, Landscape fullscreen toggle,
 * Prev/Next navigation, Save lossless PNG to Gallery, and "从此播放" instant seek.
 */
@Composable
fun NativeSliceLightboxDialog(
    slices: List<NativeVideoMediaTools.NativeVideoSliceItem>,
    initialIndex: Int,
    videoTitle: String,
    onToggleOrientation: () -> Unit,
    onPlayFromSlice: (NativeVideoMediaTools.NativeVideoSliceItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var currentIdx by remember(initialIndex) { mutableIntStateOf(initialIndex.coerceIn(0, slices.lastIndex)) }
    val cur = slices[currentIdx]
    val fullBmp = rememberBitmapFromFile(cur.filePath, maxSampleWidth = 0)

    var zoom by remember(currentIdx) { mutableFloatStateOf(1f) }
    var offsetX by remember(currentIdx) { mutableFloatStateOf(0f) }
    var offsetY by remember(currentIdx) { mutableFloatStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF5020617)),
        ) {
            // Zoomable / Pannable Lossless Original Frame
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(currentIdx) {
                        detectTransformGestures { _, pan, gestureZoom, _ ->
                            val nextZoom = (zoom * gestureZoom).coerceIn(1f, 4f)
                            zoom = nextZoom
                            if (nextZoom > 1.02f) {
                                offsetX += pan.x
                                offsetY += pan.y
                            } else {
                                offsetX = 0f
                                offsetY = 0f
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (fullBmp != null) {
                    Image(
                        bitmap = fullBmp,
                        contentDescription = "原图切片 #${cur.index}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = zoom,
                                scaleY = zoom,
                                translationX = offsetX,
                                translationY = offsetY,
                            ),
                    )
                } else {
                    Text("加载原始分辨率 PNG...", color = Color(0xFF94A3B8))
                }
            }

            // Top Chrome Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color(0xB8020617))
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "原图切片 #${cur.index} (${currentIdx + 1}/${slices.size}) · ${cur.timeLabel}",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${cur.width}×${cur.height} · 无损 PNG · ${NativeVideoMediaTools.formatBlobSize(cur.byteSize)} · ${(zoom * 100).roundToInt()}%",
                        color = Color(0xFFCBD5E1),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                TextButton(onClick = onToggleOrientation) {
                    Text("横屏/竖屏", color = Color(0xFF93C5FD), fontSize = 12.sp)
                }
                TextButton(onClick = onDismiss) {
                    Text("关闭", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Bottom Action Bar (Prev/Next + Zoom +/-/Fit + Save Lossless PNG + Play from here)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(Color(0xCC020617))
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = { if (currentIdx > 0) currentIdx-- },
                        enabled = currentIdx > 0,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) { Text("上一张", color = Color.White, fontSize = 11.5.sp) }
                    OutlinedButton(
                        onClick = { if (currentIdx < slices.lastIndex) currentIdx++ },
                        enabled = currentIdx < slices.lastIndex,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) { Text("下一张", color = Color.White, fontSize = 11.5.sp) }
                    OutlinedButton(
                        onClick = { zoom = (zoom - 0.5f).coerceAtLeast(1f); if (zoom <= 1.02f) { offsetX = 0f; offsetY = 0f } },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) { Text("缩小", color = Color.White, fontSize = 11.5.sp) }
                    OutlinedButton(
                        onClick = { zoom = (zoom + 0.5f).coerceAtMost(4f) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) { Text("放大", color = Color.White, fontSize = 11.5.sp) }
                    OutlinedButton(
                        onClick = { zoom = 1f; offsetX = 0f; offsetY = 0f },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) { Text("适应屏幕", color = Color.White, fontSize = 11.5.sp) }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    NativeVideoMediaTools.saveSlicePngToGallery(context, cur, videoTitle)
                                }
                                res.onSuccess { msg ->
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                }.onFailure { err ->
                                    Toast.makeText(context, "保存失败：${err.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("下载无损原图", color = Color.White, fontSize = 12.sp)
                    }
                    Button(
                        onClick = { onPlayFromSlice(cur) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("从此播放 (${cur.timeLabel})", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
