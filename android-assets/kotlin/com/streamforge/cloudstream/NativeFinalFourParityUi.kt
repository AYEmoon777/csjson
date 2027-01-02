package com.streamforge.cloudstream

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full 1:1 Compose UI implementations for the final 4 Web-to-Native alignments:
 * 1) NativeAutoPipelineFullDialog (Turbo Single 5-Stage + Human-Assist InAppBrowser Resume & Silent Batch Queue)
 * 2) NativeCloudSyncV2Card (5-File Atomic Push/Pull + Private/Public Toggle + Live Hash Diff + Merge/Replace)
 * 3) NativeFullBackupRestoreDialog (6-Module Export + File Picker .json/.zip + Repo Checkboxes + Merge/Replace + Legacy ZIP)
 * 4) WatchHistoryGridCard (2-Column Grid Card with Poster, Progress Bar, Episode/Proxy/Tag Badges & Quick Actions)
 */

// =============================================================================
// 1. AutoPipeline Full Dialog (Turbo Single + Silent Batch)
// =============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NativeAutoPipelineFullDialog(
    initialUrl: String,
    workspaceId: String,
    workspaceLabel: String,
    globalProxyEnabled: Boolean,
    onDismiss: () -> Unit,
    onSnapshotChanged: () -> Unit,
    onPipelineCompleted: (NativeAutoPipelineSummary) -> Unit,
    onPlayDetectedStream: (streamUrl: String, title: String, pageUrl: String) -> Unit,
    onLaunchBrowserCapture: (
        url: String,
        autoCloseOnPass: Boolean,
        autoCaptureHtml: Boolean,
        verifyOnly: Boolean,
        onResult: (NativeBrowserCaptureResult?) -> Unit,
    ) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var modeTab by remember { mutableStateOf(0) } // 0 = 极速单站, 1 = 批量静默

    // ── Single-Site Turbo State ──
    var singleUrl by remember(initialUrl) {
        mutableStateOf(
            NativeStore.extractHttpUrlsFromText(initialUrl).firstOrNull() ?: initialUrl.trim()
        )
    }
    var singleQuery by remember { mutableStateOf("") }
    var preferWebView by remember { mutableStateOf(false) }
    var autoPopBrowser by remember { mutableStateOf(true) }
    var useProxySingle by remember(globalProxyEnabled) { mutableStateOf(globalProxyEnabled) }
    var autoSaveSingle by remember { mutableStateOf(true) }
    var singleRunning by remember { mutableStateOf(false) }
    var singleSnap by remember { mutableStateOf(NativeSinglePipelineSnapshot()) }
    var showDecisionLogs by remember { mutableStateOf(false) }
    var autoTriggeredActionKey by remember { mutableStateOf("") }
    var singleCancelRef by remember { mutableStateOf<AtomicBoolean?>(null) }

    fun startSinglePipeline(
        humanCapture: NativeBrowserCaptureResult? = null,
        resumeSiteJson: JSONObject? = null,
        resumeStage: String? = null,
        resumeDetailUrl: String? = null,
    ) {
        val target = singleUrl.trim()
        if (target.isEmpty() || singleRunning) return
        val cancelFlag = AtomicBoolean(false)
        singleCancelRef = cancelFlag
        singleRunning = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                NativeAutoPipelineSingleEngine.runSingleSitePipeline(
                    context = context,
                    workspaceId = workspaceId,
                    targetUrl = target,
                    query = singleQuery,
                    useProxy = useProxySingle,
                    preferWebView = preferWebView,
                    autoSaveToWorkspace = autoSaveSingle,
                    humanCapture = humanCapture,
                    resumeSiteJson = resumeSiteJson,
                    resumeStage = resumeStage,
                    resumeDetailUrl = resumeDetailUrl,
                    cancelFlag = cancelFlag,
                    onProgress = { progressSnap ->
                        scope.launch(Dispatchers.Main.immediate) {
                            singleSnap = progressSnap
                        }
                    },
                    onSitePersisted = {
                        scope.launch(Dispatchers.Main.immediate) {
                            onSnapshotChanged()
                        }
                    },
                )
            }
            singleSnap = result
            singleRunning = false
            onSnapshotChanged()
        }
    }

    fun triggerHumanBrowserForAction(action: NativePipelineHumanAction) {
        val isPlayback = action.kind == "verify_playback"
        onLaunchBrowserCapture(
            action.url,
            !isPlayback, // autoCloseOnPass for verify_site
            true,        // autoCaptureHtml
            false,       // full sniff enabled for capture
        ) { capture ->
            if (capture != null && (capture.html.length > 80 || capture.streams.isNotEmpty())) {
                val resumeStage = if (isPlayback) "decrypt" else "extract"
                val curSite = singleSnap.siteJson
                val curDetail = singleSnap.detailTargetUrl.ifBlank { capture.url }
                startSinglePipeline(
                    humanCapture = capture,
                    resumeSiteJson = if (isPlayback) curSite else null,
                    resumeStage = resumeStage,
                    resumeDetailUrl = if (isPlayback) curDetail else null,
                )
            } else {
                Toast.makeText(context, "未从内置浏览器捕获到新源码或视频流，可重试或切换代理", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Auto-pop InAppBrowser when single mode hits needs_human with autoTriggerBrowser
    val activeHuman = singleSnap.humanAction
    LaunchedEffect(singleSnap.status, activeHuman?.url, activeHuman?.kind, autoPopBrowser) {
        if (modeTab == 0 && singleSnap.status == "needs_human" && activeHuman != null && autoPopBrowser && activeHuman.autoTriggerBrowser) {
            val key = "${activeHuman.kind}|${activeHuman.url}|${singleSnap.startedAtMs}"
            if (autoTriggeredActionKey != key) {
                autoTriggeredActionKey = key
                triggerHumanBrowserForAction(activeHuman)
            }
        }
    }

    // ── Batch Silent State ──
    var rawUrlsText by remember(initialUrl) { mutableStateOf(initialUrl) }
    var useProxyBatch by remember(globalProxyEnabled) { mutableStateOf(globalProxyEnabled) }
    var autoSaveBatch by remember { mutableStateOf(true) }
    var batchRunning by remember { mutableStateOf(false) }
    var batchCancelRef by remember { mutableStateOf<AtomicBoolean?>(null) }
    var progressDone by remember { mutableStateOf(0) }
    var progressTotal by remember { mutableStateOf(0) }
    var liveResults by remember { mutableStateOf<List<NativeAutoExtractResult>>(emptyList()) }
    var finalSummary by remember { mutableStateOf<NativeAutoPipelineSummary?>(null) }
    var batchPassQueue by remember { mutableStateOf<List<String>>(emptyList()) }

    val batchPreflight = remember(rawUrlsText) { NativeStore.parseUrlBatch(rawUrlsText) }
    val parsedUrls = batchPreflight.first
    val batchDupCount = batchPreflight.second
    val batchInvalidUrls = batchPreflight.third
    val anyBusy = singleRunning || batchRunning

    fun launchNextBatchHumanUrl(queue: List<String>) {
        val next = queue.firstOrNull() ?: return
        val tail = queue.drop(1)
        onLaunchBrowserCapture(next, true, true, false) { capture ->
            if (capture != null && capture.html.length > 80) {
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        NativeAutoPipelineSingleEngine.runSingleSitePipeline(
                            context = context,
                            workspaceId = workspaceId,
                            targetUrl = next,
                            query = "",
                            useProxy = useProxyBatch,
                            preferWebView = false,
                            autoSaveToWorkspace = autoSaveBatch,
                            humanCapture = capture,
                        )
                    }
                    onSnapshotChanged()
                    Toast.makeText(
                        context,
                        "已过验证并保存：${res.siteName.ifBlank { next }}",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            batchPassQueue = tail
            if (tail.isNotEmpty()) {
                launchNextBatchHumanUrl(tail)
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!anyBusy) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = StreamForgeIcons.Layers,
                    contentDescription = null,
                    tint = StreamForgeLightColors.Violet700,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "纯原生全自动流水线",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SegmentButton(
                        label = "极速单站 (5步实测)",
                        selected = modeTab == 0,
                        onClick = { if (!anyBusy) modeTab = 0 },
                        modifier = Modifier.weight(1f),
                    )
                    SegmentButton(
                        label = "批量静默 (${parsedUrls.size})",
                        selected = modeTab == 1,
                        onClick = { if (!anyBusy) modeTab = 1 },
                        modifier = Modifier.weight(1f),
                    )
                }

                if (modeTab == 0) {
                    // ── Mode 0: Turbo Single-Site 5-Stage Pipeline ──
                    Text(
                        text = "输入单个影视站 URL，自动依次执行「记忆检索 → 结构画像 → 搜片实测 → 解密验流 → 沉淀记忆库」，写入「$workspaceLabel」。遇 Cloudflare/无直链支持一键调起内置浏览器过验证并无缝接管续跑。",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = StreamForgeLightColors.Slate600,
                    )
                    OutlinedTextField(
                        value = singleUrl,
                        onValueChange = { singleUrl = it },
                        enabled = !singleRunning,
                        label = { Text("目标影视网站 URL", fontSize = 11.sp) },
                        placeholder = { Text("https://example.com", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                    )
                    OutlinedTextField(
                        value = singleQuery,
                        onValueChange = { singleQuery = it },
                        enabled = !singleRunning,
                        label = { Text("测试搜索关键词（可留空自动采样）", fontSize = 11.sp) },
                        placeholder = { Text("如：流浪地球 / 庆余年", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChipPill("优先 WebView", active = preferWebView, onClick = { if (!singleRunning) preferWebView = !preferWebView })
                        FilterChipPill("遇盾自动弹窗", active = autoPopBrowser, onClick = { if (!singleRunning) autoPopBrowser = !autoPopBrowser })
                        FilterChipPill("自动入库", active = autoSaveSingle, onClick = { if (!singleRunning) autoSaveSingle = !autoSaveSingle })
                        FilterChipPill("走代理", active = useProxySingle, onClick = { if (!singleRunning) useProxySingle = !useProxySingle })
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Button(
                            enabled = singleUrl.isNotBlank() && !singleRunning,
                            onClick = {
                                autoTriggeredActionKey = ""
                                startSinglePipeline()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Violet600),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(36.dp),
                        ) {
                            Text(if (singleRunning) "全流程执行中..." else "开始极速全流程", fontSize = 11.5.sp)
                        }
                        if (singleRunning) {
                            OutlinedButton(
                                onClick = { singleCancelRef?.set(true) },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp),
                            ) {
                                Text("中止", fontSize = 11.5.sp, color = StreamForgeLightColors.Rose700)
                            }
                        } else {
                            OutlinedButton(
                                enabled = singleUrl.isNotBlank(),
                                onClick = {
                                    val clean = NativeStore.extractHttpUrlsFromText(singleUrl).firstOrNull() ?: singleUrl.trim()
                                    if (clean.isNotEmpty()) {
                                        onLaunchBrowserCapture(clean, false, true, false) { capture ->
                                            if (capture != null && (capture.html.length > 80 || capture.streams.isNotEmpty())) {
                                                startSinglePipeline(humanCapture = capture, resumeStage = "extract")
                                            }
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp),
                            ) {
                                Text("内置浏览器抓取", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                            }
                        }
                    }

                    // Interactive needs_human assistance banner
                    if (singleSnap.status == "needs_human" && activeHuman != null) {
                        Surface(
                            color = StreamForgeLightColors.Amber50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Amber200),
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = "人机协作接管：${activeHuman.title}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Amber700,
                                )
                                Text(
                                    text = activeHuman.reason,
                                    fontSize = 10.5.sp,
                                    lineHeight = 14.5.sp,
                                    color = StreamForgeLightColors.Slate700,
                                )
                                Button(
                                    onClick = { triggerHumanBrowserForAction(activeHuman) },
                                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Amber500),
                                    shape = RoundedCornerShape(7.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier.fillMaxWidth().height(34.dp),
                                ) {
                                    Text(
                                        text = if (activeHuman.kind == "verify_playback") "打开内置浏览器点播放抓流并继续" else "打开内置浏览器过验证并继续",
                                        fontSize = 11.sp,
                                        color = StreamForgeLightColors.White,
                                    )
                                }
                            }
                        }
                    }

                    // 5-Step Live Stepper
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        singleSnap.steps.forEach { st ->
                            val badgeText = when (st.status) {
                                "success" -> "完成"
                                "running" -> "执行中"
                                "needs_human" -> "待协助"
                                "warning" -> "降级"
                                "failed" -> "失败"
                                else -> "等待"
                            }
                            val bg = when (st.status) {
                                "success" -> StreamForgeLightColors.Emerald50
                                "running" -> StreamForgeLightColors.Blue50
                                "needs_human", "warning" -> StreamForgeLightColors.Amber50
                                "failed" -> StreamForgeLightColors.Rose50
                                else -> StreamForgeLightColors.Slate50
                            }
                            val border = when (st.status) {
                                "success" -> StreamForgeLightColors.Emerald200
                                "running" -> StreamForgeLightColors.Blue200
                                "needs_human", "warning" -> StreamForgeLightColors.Amber200
                                "failed" -> StreamForgeLightColors.Rose200
                                else -> StreamForgeLightColors.Slate200
                            }
                            val badgeFg = when (st.status) {
                                "success" -> StreamForgeLightColors.Emerald700
                                "running" -> StreamForgeLightColors.Blue700
                                "needs_human", "warning" -> StreamForgeLightColors.Amber700
                                "failed" -> StreamForgeLightColors.Rose700
                                else -> StreamForgeLightColors.Slate500
                            }
                            Surface(
                                color = bg,
                                border = BorderStroke(1.dp, border),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = st.label,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = StreamForgeLightColors.Slate900,
                                        )
                                        val durText = st.durationMs?.let { if (it >= 1000) String.format(Locale.US, "%.1fs", it / 1000.0) else "${it}ms" } ?: ""
                                        Text(
                                            text = if (durText.isNotEmpty()) "$badgeText · $durText" else badgeText,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = badgeFg,
                                        )
                                    }
                                    Text(
                                        text = st.detail,
                                        fontSize = 10.5.sp,
                                        lineHeight = 14.sp,
                                        color = StreamForgeLightColors.Slate600,
                                    )
                                }
                            }
                        }
                    }

                    // Brain Profile + Matched Memory / Detected Streams
                    if (singleSnap.detectedStreams.isNotEmpty() || singleSnap.brainProfile.decisions.isNotEmpty()) {
                        Surface(
                            color = StreamForgeLightColors.Slate50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = "站点画像：${singleSnap.siteName.ifBlank { singleSnap.host.ifBlank { "待定" } }} · ${singleSnap.brainProfile.cmsFamily}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Slate800,
                                )
                                if (singleSnap.detectedStreams.isNotEmpty()) {
                                    Button(
                                        onClick = {
                                            onPlayDetectedStream(
                                                singleSnap.detectedStreams.first(),
                                                singleSnap.detailTitle.ifBlank { singleSnap.siteName.ifBlank { "流水线直链" } },
                                                singleSnap.detailTargetUrl.ifBlank { singleSnap.finalUrl },
                                            )
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                                        shape = RoundedCornerShape(7.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.fillMaxWidth().height(34.dp),
                                    ) {
                                        Text("试播验证直链 (${singleSnap.detectedStreams.size} 条)", fontSize = 11.sp)
                                    }
                                }
                                if (singleSnap.brainProfile.decisions.isNotEmpty()) {
                                    Text(
                                        text = if (showDecisionLogs) "收起大脑决策日志 ▲" else "查看大脑决策日志 (${singleSnap.brainProfile.decisions.size} 条) ▼",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = StreamForgeLightColors.Blue700,
                                        modifier = Modifier.clickable { showDecisionLogs = !showDecisionLogs },
                                    )
                                    if (showDecisionLogs) {
                                        singleSnap.brainProfile.decisions.forEach { d ->
                                            Text(
                                                text = "• $d",
                                                fontSize = 10.sp,
                                                lineHeight = 13.5.sp,
                                                color = StreamForgeLightColors.Slate600,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // ── Mode 1: Silent Batch Queue ──
                    Text(
                        text = "粘贴多个影视网址（每行或空格分隔），原生 3 线程静默并发提取并入库到「$workspaceLabel」。遇 Cloudflare 拦截的站点可一键逐个调起内置浏览器过验证。",
                        fontSize = 11.sp,
                        lineHeight = 15.5.sp,
                        color = StreamForgeLightColors.Slate600,
                    )
                    OutlinedTextField(
                        value = rawUrlsText,
                        onValueChange = { rawUrlsText = it },
                        enabled = !batchRunning,
                        label = {
                            val extra = buildString {
                                if (batchDupCount > 0) append(" · 去重 $batchDupCount")
                                if (batchInvalidUrls.isNotEmpty()) append(" · 无效 ${batchInvalidUrls.size}")
                            }
                            Text("目标网址列表（有效 ${parsedUrls.size}$extra）", fontSize = 11.sp)
                        },
                        placeholder = { Text("https://example1.com\nhttps://example2.com", fontSize = 11.sp) },
                        minLines = 3,
                        maxLines = 5,
                        textStyle = TextStyle(fontSize = 11.sp, fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("自动入库", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                            Switch(checked = autoSaveBatch, onCheckedChange = { autoSaveBatch = it }, enabled = !batchRunning)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("走代理", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                            Switch(checked = useProxyBatch, onCheckedChange = { useProxyBatch = it }, enabled = !batchRunning)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Button(
                            enabled = !batchRunning && parsedUrls.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Violet600),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f).height(36.dp),
                            onClick = {
                                val cancelFlag = AtomicBoolean(false)
                                batchCancelRef = cancelFlag
                                batchRunning = true
                                progressDone = 0
                                progressTotal = parsedUrls.size
                                liveResults = emptyList()
                                finalSummary = null
                                scope.launch {
                                    val summary = withContext(Dispatchers.IO) {
                                        NativeStore.runAutoPipelineBatch(
                                            context = context,
                                            workspaceId = workspaceId,
                                            urls = parsedUrls,
                                            useProxy = useProxyBatch,
                                            autoSaveToWorkspace = autoSaveBatch,
                                            cancelFlag = cancelFlag,
                                            onProgress = { done, total, latest ->
                                                scope.launch(Dispatchers.Main.immediate) {
                                                    progressDone = done
                                                    progressTotal = total
                                                    liveResults = liveResults + latest
                                                }
                                            },
                                        )
                                    }
                                    batchRunning = false
                                    batchCancelRef = null
                                    finalSummary = summary
                                    liveResults = summary.items
                                    onPipelineCompleted(summary)
                                }
                            },
                        ) {
                            Text(if (batchRunning) "并发提取中 ($progressDone/$progressTotal)..." else "开始批量静默提取 (${parsedUrls.size})", fontSize = 11.5.sp)
                        }
                        if (batchRunning) {
                            OutlinedButton(
                                onClick = { batchCancelRef?.set(true) },
                                border = BorderStroke(1.dp, StreamForgeLightColors.Rose200),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp),
                            ) {
                                Text("停止队列", fontSize = 11.5.sp, color = StreamForgeLightColors.Rose700)
                            }
                        }
                    }

                    if (batchRunning || progressTotal > 0) {
                        val fraction = if (progressTotal > 0) (progressDone.toFloat() / progressTotal.toFloat()).coerceIn(0.03f, 1f) else 0.03f
                        val sum = finalSummary
                        Surface(
                            color = StreamForgeLightColors.Violet50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Violet300),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(
                                    text = if (batchRunning) "并发提取：$progressDone / $progressTotal"
                                    else if (sum != null) "完成：成功 ${sum.extractedCount}/${sum.totalUrls} · 入库 ${sum.addedToWorkspaceCount} · 记忆 ${sum.memorySavedCount}"
                                    else "已处理 $progressDone / $progressTotal",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = StreamForgeLightColors.Violet800,
                                )
                                Box(
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(StreamForgeLightColors.Slate200),
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth(fraction).fillMaxHeight().background(
                                            if (batchRunning) StreamForgeLightColors.Violet600 else StreamForgeLightColors.Emerald600
                                        ),
                                    )
                                }
                            }
                        }
                    }

                    val cfFailedUrls = remember(liveResults) {
                        liveResults.filter { !it.ok || it.hasCloudflare }.mapNotNull { it.finalUrl.ifBlank { it.url }.takeIf { u -> u.isNotEmpty() } }
                    }
                    if (!batchRunning && cfFailedUrls.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val cancelFlag = AtomicBoolean(false)
                                    batchCancelRef = cancelFlag
                                    batchRunning = true
                                    progressDone = 0
                                    progressTotal = cfFailedUrls.size
                                    val failedSet = cfFailedUrls.toSet()
                                    val keptSuccess = liveResults.filterNot { failedSet.contains(it.finalUrl.ifBlank { it.url }) }
                                    liveResults = keptSuccess
                                    finalSummary = null
                                    scope.launch {
                                        val summary = withContext(Dispatchers.IO) {
                                            NativeStore.runAutoPipelineBatch(
                                                context = context,
                                                workspaceId = workspaceId,
                                                urls = cfFailedUrls,
                                                useProxy = useProxyBatch,
                                                autoSaveToWorkspace = autoSaveBatch,
                                                cancelFlag = cancelFlag,
                                                onProgress = { done, total, latest ->
                                                    scope.launch(Dispatchers.Main.immediate) {
                                                        progressDone = done
                                                        progressTotal = total
                                                        liveResults = liveResults + latest
                                                    }
                                                },
                                            )
                                        }
                                        batchRunning = false
                                        batchCancelRef = null
                                        finalSummary = summary
                                        liveResults = keptSuccess + summary.items
                                        onPipelineCompleted(summary)
                                    }
                                },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.weight(1f).height(34.dp),
                            ) {
                                Text("仅重试失败项 (${cfFailedUrls.size})", fontSize = 11.sp, color = StreamForgeLightColors.Blue700, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    batchPassQueue = cfFailedUrls
                                    launchNextBatchHumanUrl(cfFailedUrls)
                                },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Amber200),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.weight(1f).height(34.dp),
                            ) {
                                Text("逐个过验证 (${cfFailedUrls.size})", fontSize = 11.sp, color = StreamForgeLightColors.Amber700, maxLines = 1)
                            }
                        }
                    }

                    liveResults.forEach { item ->
                        Surface(
                            color = if (item.ok) StreamForgeLightColors.Slate50 else StreamForgeLightColors.Rose50,
                            border = BorderStroke(1.dp, if (item.ok) StreamForgeLightColors.Slate200 else StreamForgeLightColors.Rose200),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(item.siteName.ifBlank { item.host.ifBlank { item.url } }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate900, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text(if (item.ok) "${item.latencyMs}ms" else "需过验证/失败", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = if (item.ok) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose700)
                                }
                                Text(item.message, fontSize = 10.5.sp, color = StreamForgeLightColors.Slate600, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    val firstStream = item.detectedStreams.firstOrNull()
                                    if (!firstStream.isNullOrBlank()) {
                                        Button(
                                            onClick = { onPlayDetectedStream(firstStream, item.siteName.ifBlank { item.host }, item.finalUrl.ifBlank { item.url }) },
                                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                                            shape = RoundedCornerShape(6.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                            modifier = Modifier.height(26.dp),
                                        ) {
                                            Text("直链试播", fontSize = 10.sp)
                                        }
                                    }
                                    val tp = item.finalUrl.ifBlank { item.url }
                                    if (tp.isNotBlank()) {
                                        OutlinedButton(
                                            onClick = { launchNextBatchHumanUrl(listOf(tp)) },
                                            shape = RoundedCornerShape(6.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                            modifier = Modifier.height(26.dp),
                                        ) {
                                            Text("浏览器抓流/过盾", fontSize = 10.sp, color = StreamForgeLightColors.Slate700)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !anyBusy, onClick = onDismiss) {
                Text("完成并关闭", fontSize = 12.sp, color = StreamForgeLightColors.Blue700)
            }
        },
    )
}

// =============================================================================
// 2. GitHub Cloud Sync v2 Card (5-File Atomic Commit, Hash Diff, Private/Public, Pull Modules)
// =============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NativeCloudSyncV2Card(
    snapshot: NativeAppSnapshot,
    cloudSyncTick: Int,
    onSnapshotReloaded: () -> Unit,
    onConfigSaved: () -> Unit,
    onJumpToGithubAuth: (() -> Unit)? = null,
    onAuthInvalidated: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var token by remember { mutableStateOf("") }
    var repoInput by remember { mutableStateOf(NativeCloudSyncV2Engine.DEFAULT_REPO_NAME) }
    var branch by remember { mutableStateOf("main") }
    var isPrivateRepo by remember { mutableStateOf(true) }
    var lastSyncMs by remember { mutableStateOf(0L) }

    var busy by remember { mutableStateOf(false) }
    var stepMessage by remember { mutableStateOf("") }
    var statusBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var inspectRes by remember { mutableStateOf<NativeCloudInspectResult?>(null) }
    var lastNotifiedInvalidToken by remember { mutableStateOf("") }
    var localSummary by remember(snapshot) { mutableStateOf(NativeCloudSyncV2Engine.computeLocalSummary(snapshot)) }

    // Pull Options
    var pullMode by remember { mutableStateOf("merge") } // "merge" | "replace"
    var includeWorkspaces by remember { mutableStateOf(true) }
    var includeMemory by remember { mutableStateOf(true) }
    var includeHistory by remember { mutableStateOf(true) }

    fun openExternalSafe(url: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure {
            Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
        }
    }

    fun isAuthInvalidMsg(msg: String): Boolean =
        msg.contains("401") || msg.contains("失效") || msg.contains("未授权")

    fun notifyInvalidOnceIfNeeded(badToken: String, msg: String) {
        if (isAuthInvalidMsg(msg) && badToken.isNotBlank() && lastNotifiedInvalidToken != badToken) {
            lastNotifiedInvalidToken = badToken
            onAuthInvalidated()
        }
    }

    LaunchedEffect(cloudSyncTick) {
        val (cfg, priv, oauthSession) = withContext(Dispatchers.IO) {
            Triple(
                NativeStore.getGitHubSyncConfig(context),
                NativeStore.getCloudSyncPrivatePref(context),
                NativeGitHubDirectPublisherEngine.loadSavedSession(context),
            )
        }
        val oauthTok = oauthSession["token"].orEmpty()
        token = cfg.token.ifBlank { oauthTok }
        repoInput = cfg.repoSlug.ifBlank { NativeCloudSyncV2Engine.DEFAULT_REPO_NAME }
        branch = cfg.branch.ifBlank { "main" }
        lastSyncMs = cfg.lastCloudSyncMs
        isPrivateRepo = priv

        if (token.isNotBlank() && repoInput.isNotBlank()) {
            val ins = withContext(Dispatchers.IO) {
                NativeCloudSyncV2Engine.inspectCloudSync(context, token, repoInput, branch, snapshot.proxyConfig.enabled)
            }
            inspectRes = ins
            if (ins.ok) {
                lastNotifiedInvalidToken = ""
                val refreshed = withContext(Dispatchers.IO) { NativeStore.getGitHubSyncConfig(context).token }
                if (refreshed.isNotBlank()) token = refreshed
            } else if (ins.errorMessage.isNotBlank()) {
                if (isAuthInvalidMsg(ins.errorMessage)) {
                    statusBanner = false to ins.errorMessage
                    notifyInvalidOnceIfNeeded(token, ins.errorMessage)
                }
            }
        } else {
            inspectRes = null
            lastNotifiedInvalidToken = ""
        }
    }

    val isTokenInvalid = remember(inspectRes, statusBanner) {
        (inspectRes?.ok == false && isAuthInvalidMsg(inspectRes?.errorMessage.orEmpty())) ||
            (statusBanner?.first == false && isAuthInvalidMsg(statusBanner?.second.orEmpty()))
    }

    Surface(
        color = StreamForgeLightColors.White,
        border = BorderStroke(
            1.dp,
            if (isTokenInvalid) StreamForgeLightColors.Rose200 else StreamForgeLightColors.Slate200,
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "GitHub 多端云同步 (5 文件原子提交)",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                    modifier = Modifier.weight(1f),
                )
                val ins = inspectRes
                val badgeText = when {
                    isTokenInvalid -> "! 令牌已失效"
                    ins != null && ins.ok && ins.isUpToDate -> "✓ 云端已最新"
                    ins != null && ins.ok && ins.hasManifest -> "● 有更新可同步"
                    ins != null && ins.ok && !ins.exists -> "首次将自动建库"
                    else -> "#${localSummary.dataHash}"
                }
                val badgeBg = when {
                    isTokenInvalid -> StreamForgeLightColors.Rose50
                    ins != null && ins.ok && ins.isUpToDate -> StreamForgeLightColors.Emerald50
                    ins != null && ins.ok && ins.hasManifest -> StreamForgeLightColors.Amber50
                    ins != null && ins.ok && !ins.exists -> StreamForgeLightColors.Blue50
                    else -> StreamForgeLightColors.Slate100
                }
                val badgeFg = when {
                    isTokenInvalid -> StreamForgeLightColors.Rose700
                    ins != null && ins.ok && ins.isUpToDate -> StreamForgeLightColors.Emerald700
                    ins != null && ins.ok && ins.hasManifest -> StreamForgeLightColors.Amber700
                    ins != null && ins.ok && !ins.exists -> StreamForgeLightColors.Blue700
                    else -> StreamForgeLightColors.Slate600
                }
                val badgeBorder = when {
                    isTokenInvalid -> StreamForgeLightColors.Rose200
                    ins != null && ins.ok && ins.isUpToDate -> StreamForgeLightColors.Emerald200
                    ins != null && ins.ok && ins.hasManifest -> StreamForgeLightColors.Amber200
                    ins != null && ins.ok && !ins.exists -> StreamForgeLightColors.Blue200
                    else -> StreamForgeLightColors.Slate200
                }
                SmallTag(
                    text = badgeText,
                    bg = badgeBg,
                    fg = badgeFg,
                    border = badgeBorder,
                )
            }

            Text(
                text = "本机快照：${localSummary.repoCount} 仓库 · ${localSummary.siteCount} 站 · ${localSummary.memoryCount} 记忆 · ${localSummary.historyCount} 历史" +
                    (if (lastSyncMs > 0L) " · 上次同步 ${NativeStore.formatRelativeTime(lastSyncMs)}" else ""),
                fontSize = 11.sp,
                color = StreamForgeLightColors.Slate500,
            )

            if (token.isBlank() || isTokenInvalid) {
                Surface(
                    color = if (isTokenInvalid) StreamForgeLightColors.Rose50 else StreamForgeLightColors.Slate50,
                    border = BorderStroke(1.dp, if (isTokenInvalid) StreamForgeLightColors.Rose200 else StreamForgeLightColors.Blue200),
                    shape = RoundedCornerShape(9.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(9.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (isTokenInvalid) {
                                "令牌已失效 (HTTP 401) · 一键重新获取 8 位授权码或生成 PAT"
                            } else {
                                "尚未检测到 GitHub 凭证 · 一键跳转授权"
                            },
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isTokenInvalid) StreamForgeLightColors.Rose700 else StreamForgeLightColors.Slate700,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (onJumpToGithubAuth != null) {
                                        onJumpToGithubAuth()
                                    } else {
                                        openExternalSafe(NativeGitHubDirectPublisherEngine.DEVICE_VERIFY_URL)
                                    }
                                },
                                shape = RoundedCornerShape(7.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                colors = ButtonDefaults.outlinedButtonColors(containerColor = StreamForgeLightColors.White),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.weight(1f).height(34.dp),
                            ) {
                                Text(
                                    text = if (isTokenInvalid) "重新获取 8 位码" else "方式 1：8 位授权码",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = StreamForgeLightColors.Blue700,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    openExternalSafe(NativeGitHubDirectPublisherEngine.CREATE_TOKEN_URL)
                                },
                                shape = RoundedCornerShape(7.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                colors = ButtonDefaults.outlinedButtonColors(containerColor = StreamForgeLightColors.White),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.weight(1f).height(34.dp),
                            ) {
                                Text(
                                    text = "一键生成 PAT",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = StreamForgeLightColors.Slate800,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.width(3.dp))
                                Icon(StreamForgeIcons.ExternalLink, contentDescription = null, tint = StreamForgeLightColors.Slate700, modifier = Modifier.size(11.dp))
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = repoInput,
                onValueChange = { repoInput = it },
                enabled = !busy,
                label = { Text("同步仓库 (repoName 或 owner/repo)", fontSize = 11.sp) },
                placeholder = { Text(NativeCloudSyncV2Engine.DEFAULT_REPO_NAME, fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    enabled = !busy,
                    label = { Text("GitHub Token (或复用 OAuth 授权)", fontSize = 11.sp) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    value = branch,
                    onValueChange = { branch = it },
                    enabled = !busy,
                    label = { Text("分支", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.width(82.dp),
                    shape = RoundedCornerShape(8.dp),
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChipPill(
                    label = if (isPrivateRepo) "私有仓库 (推荐)" else "公开仓库",
                    active = isPrivateRepo,
                    onClick = { if (!busy) isPrivateRepo = !isPrivateRepo },
                )
                Surface(
                    color = StreamForgeLightColors.Blue50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                    shape = RoundedCornerShape(7.dp),
                    modifier = Modifier.clickable(enabled = !busy) {
                        busy = true
                        stepMessage = "正在比对云端 sync-manifest.json..."
                        scope.launch {
                            val ins = withContext(Dispatchers.IO) {
                                NativeCloudSyncV2Engine.inspectCloudSync(context, token, repoInput, branch, snapshot.proxyConfig.enabled)
                            }
                            inspectRes = ins
                            busy = false
                            stepMessage = ""
                            if (!ins.ok && ins.errorMessage.isNotBlank()) {
                                statusBanner = false to ins.errorMessage
                                notifyInvalidOnceIfNeeded(token, ins.errorMessage)
                            } else if (ins.ok) {
                                lastNotifiedInvalidToken = ""
                                val refreshed = withContext(Dispatchers.IO) { NativeStore.getGitHubSyncConfig(context).token }
                                if (refreshed.isNotBlank()) token = refreshed
                                if (ins.hasManifest) {
                                    val diffMsg = if (ins.isUpToDate) "✓ 云端与本机 Hash 一致（#${ins.remoteHash}），无需重复推送"
                                    else "检测到差异：云端 ${ins.remoteRepoCount}库/${ins.remoteSiteCount}站/${ins.remoteMemoryCount}记忆/${ins.remoteHistoryCount}历史 (#${ins.remoteHash})"
                                    statusBanner = true to diffMsg
                                } else if (ins.hasLegacyBackup) {
                                    statusBanner = true to "检测到兼容旧版单文件 cloudstream-forge-backup.json，可直接拉取或 Push 升级为 5 文件结构"
                                } else if (!ins.exists) {
                                    statusBanner = true to "云同步库 ${ins.owner}/${ins.repoName} 尚未创建，点击推送将自动创建${if (isPrivateRepo) "私有库" else "公开库"}"
                                }
                            }
                        }
                    },
                ) {
                    Text("刷新比对", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Blue700, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                }
                if (token.isNotBlank()) {
                    Surface(
                        color = StreamForgeLightColors.Rose50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Rose200),
                        shape = RoundedCornerShape(7.dp),
                        modifier = Modifier.clickable(enabled = !busy) {
                            scope.launch {
                                withContext(Dispatchers.IO) { NativeStore.clearGitHubToken(context) }
                                token = ""
                                inspectRes = null
                                lastNotifiedInvalidToken = ""
                                statusBanner = true to "已清除本地保存的 Token，请点击上方按钮重新获取 8 位码或生成 PAT"
                                onConfigSaved()
                            }
                        },
                    ) {
                        Text("清除 Token", fontSize = 11.sp, color = StreamForgeLightColors.Rose700, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                }
            }

            // Remote snapshot info card if available
            val ins = inspectRes
            if (ins != null && ins.ok && ins.hasManifest) {
                Surface(
                    color = StreamForgeLightColors.Slate50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "云端仓库：${ins.owner}/${ins.repoName} (${if (ins.isPrivate) "私有" else "公开"} · ${ins.branch})",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate800,
                        )
                        Text(
                            text = "${ins.remoteRepoCount} 库 · ${ins.remoteSiteCount} 站 · ${ins.remoteMemoryCount} 记忆 · ${ins.remoteHistoryCount} 历史 · Hash #${ins.remoteHash}",
                            fontSize = 10.5.sp,
                            color = StreamForgeLightColors.Slate600,
                        )
                        if (ins.deviceLabel.isNotBlank() || ins.syncedAt.isNotBlank()) {
                            Text(
                                text = "上次推送：${ins.deviceLabel.ifBlank { "未知设备" }} · ${ins.syncedAt.take(19).replace('T', ' ')}",
                                fontSize = 10.sp,
                                color = StreamForgeLightColors.Slate500,
                            )
                        }
                    }
                }
            }

            // Selective pull modules + merge/replace mode
            Surface(
                color = StreamForgeLightColors.Slate50,
                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("拉取恢复选项：", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate700)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChipPill("工作区与站点", active = includeWorkspaces, onClick = { if (!busy) includeWorkspaces = !includeWorkspaces })
                        FilterChipPill("站点记忆库", active = includeMemory, onClick = { if (!busy) includeMemory = !includeMemory })
                        FilterChipPill("观看历史与标签色", active = includeHistory, onClick = { if (!busy) includeHistory = !includeHistory })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChipPill("智能合并 (Merge)", active = pullMode == "merge", onClick = { if (!busy) pullMode = "merge" })
                        FilterChipPill("完全覆盖 (Replace)", active = pullMode == "replace", onClick = { if (!busy) pullMode = "replace" })
                    }
                }
            }

            if (stepMessage.isNotBlank()) {
                Text(stepMessage, fontSize = 10.5.sp, color = StreamForgeLightColors.Blue700)
            }
            statusBanner?.let { (ok, msg) ->
                Surface(
                    color = if (ok) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Rose50,
                    border = BorderStroke(1.dp, if (ok) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Rose200),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = msg,
                        fontSize = 11.sp,
                        color = if (ok) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose700,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                NativeStore.saveGitHubSyncConfig(context, token, repoInput, branch)
                                NativeStore.setCloudSyncPrivatePref(context, isPrivateRepo)
                            }
                            statusBanner = true to "已保存配置"
                            onConfigSaved()
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text("保存配置", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                }
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        statusBanner = null
                        stepMessage = "正在准备推送..."
                        scope.launch {
                            val outcome = withContext(Dispatchers.IO) {
                                NativeCloudSyncV2Engine.pushCloudSyncV2(
                                    context = context,
                                    rawToken = token,
                                    rawRepoInput = repoInput,
                                    rawBranch = branch,
                                    isPrivateDesired = isPrivateRepo,
                                    useProxy = snapshot.proxyConfig.enabled,
                                    onStep = { s ->
                                        scope.launch(Dispatchers.Main.immediate) { stepMessage = s }
                                    },
                                )
                            }
                            if (outcome.ok) {
                                lastNotifiedInvalidToken = ""
                                val refreshedTok = withContext(Dispatchers.IO) { NativeStore.getGitHubSyncConfig(context).token }
                                if (refreshedTok.isNotBlank()) token = refreshedTok
                                if (outcome.owner.isNotEmpty() && outcome.repoName.isNotEmpty()) {
                                    repoInput = "${outcome.owner}/${outcome.repoName}"
                                    branch = outcome.branch
                                    isPrivateRepo = outcome.isPrivate
                                }
                                val refreshedIns = withContext(Dispatchers.IO) {
                                    NativeCloudSyncV2Engine.inspectCloudSync(context, token, repoInput, branch, snapshot.proxyConfig.enabled)
                                }
                                inspectRes = refreshedIns
                                onConfigSaved()
                            } else {
                                notifyInvalidOnceIfNeeded(token, outcome.message)
                            }
                            busy = false
                            stepMessage = ""
                            statusBanner = outcome.ok to outcome.message
                            Toast.makeText(context, outcome.message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.weight(1f).height(36.dp),
                ) {
                    Text(if (busy) "同步中..." else "推送云端", fontSize = 11.5.sp)
                }
                OutlinedButton(
                    enabled = !busy && (includeWorkspaces || includeMemory || includeHistory),
                    onClick = {
                        busy = true
                        statusBanner = null
                        stepMessage = "正在连接云端拉取..."
                        scope.launch {
                            val outcome = withContext(Dispatchers.IO) {
                                NativeCloudSyncV2Engine.pullCloudSyncV2(
                                    context = context,
                                    rawToken = token,
                                    rawRepoInput = repoInput,
                                    rawBranch = branch,
                                    mode = pullMode,
                                    includeWorkspaces = includeWorkspaces,
                                    includeMemory = includeMemory,
                                    includeHistory = includeHistory,
                                    useProxy = snapshot.proxyConfig.enabled,
                                    onStep = { s ->
                                        scope.launch(Dispatchers.Main.immediate) { stepMessage = s }
                                    },
                                )
                            }
                            busy = false
                            stepMessage = ""
                            statusBanner = outcome.ok to outcome.message
                            if (outcome.ok) {
                                lastNotifiedInvalidToken = ""
                                val refreshedTok = withContext(Dispatchers.IO) { NativeStore.getGitHubSyncConfig(context).token }
                                if (refreshedTok.isNotBlank()) token = refreshedTok
                                onSnapshotReloaded()
                                onConfigSaved()
                            } else {
                                notifyInvalidOnceIfNeeded(token, outcome.message)
                            }
                            Toast.makeText(context, outcome.message, Toast.LENGTH_LONG).show()
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.weight(1f).height(36.dp),
                ) {
                    Text("拉取恢复", fontSize = 11.5.sp, color = if (busy) StreamForgeLightColors.Slate400 else StreamForgeLightColors.Emerald700)
                }
            }
        }
    }
}

// =============================================================================
// 3. Selective Backup & Unified Restore Dialog (.json / .zip File Picker + Checkboxes + Merge/Replace)
// =============================================================================

@Composable
private fun BackupModuleSwitchRow(
    label: String,
    sub: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate900)
            Text(sub, fontSize = 10.sp, color = StreamForgeLightColors.Slate500)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
fun NativeFullBackupRestoreDialog(
    snapshot: NativeAppSnapshot,
    favoritesCount: Int,
    onDismiss: () -> Unit,
    onRestored: (String) -> Unit,
    onExportTextToFile: (String, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var sel by remember { mutableStateOf(NativeBackupModuleSelection()) }
    var pasteJson by remember { mutableStateOf("") }
    var selectedFileName by remember { mutableStateOf("") }
    var parsedState by remember { mutableStateOf<NativeParsedBackupState?>(null) }
    var parseError by remember { mutableStateOf("") }
    var restoreMode by remember { mutableStateOf("merge") } // "merge" | "replace"
    var selectedRepoKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    // Legacy ZIP specific state
    var zipMode by remember { mutableStateOf("new") } // "new" | "merge" | "replace"
    var zipLabelInput by remember { mutableStateOf("") }
    var zipRepoInput by remember { mutableStateOf("") }
    var zipSelectedSiteIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }

    val totalSites = remember(snapshot.workspaces) { snapshot.workspaces.sumOf { it.sites.size } }

    fun applyParsedPreview(res: Result<NativeParsedBackupState>, sourceLabel: String) {
        res.onSuccess { state ->
            parsedState = state
            parseError = ""
            selectedFileName = sourceLabel
            when (state) {
                is NativeParsedBackupState.FullOrSelective -> {
                    selectedRepoKeys = state.repoPreviews.map { it.key }.toSet()
                }
                is NativeParsedBackupState.LegacyRepoZip -> {
                    zipLabelInput = state.parsedRepo.label
                    zipRepoInput = state.parsedRepo.githubRepoName
                    zipSelectedSiteIds = state.parsedRepo.sites.map { it.id }.toSet()
                    zipMode = "new"
                }
                else -> {}
            }
        }.onFailure { err ->
            parsedState = null
            parseError = err.message ?: "解析失败"
        }
    }

    val openBackupDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "backup-file" } ?: "backup-file"
            val parsedRes = withContext(Dispatchers.IO) {
                try {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes == null || bytes.isEmpty()) {
                        Result.failure(IllegalStateException("无法读取所选文件内容"))
                    } else {
                        NativeUnifiedBackupParserEngine.parseBytes(name, bytes)
                    }
                } catch (t: Throwable) {
                    Result.failure(t)
                }
            }
            busy = false
            applyParsedPreview(parsedRes, name)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("模块化备份与统一恢复", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate900)
                Text("支持 6 模块独立导出、选择手机 .json/.zip 文件、勾选子仓库与合并/覆盖", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate500)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BackupModuleSwitchRow("工作区与视频源", "${snapshot.workspaces.size} 个仓库 · $totalSites 站", sel.workspaces, !busy) { sel = sel.copy(workspaces = it) }
                BackupModuleSwitchRow("观看历史与进度", "${snapshot.watchHistory.size} 条记录", sel.history, !busy) { sel = sel.copy(history = it) }
                BackupModuleSwitchRow("我的影片收藏", "$favoritesCount 部收藏", sel.favorites, !busy) { sel = sel.copy(favorites = it) }
                BackupModuleSwitchRow("站点指纹记忆库", "${snapshot.memoryRecords.size} 条记忆规则", sel.memory, !busy) { sel = sel.copy(memory = it) }
                BackupModuleSwitchRow("SOCKS5 代理配置", if (snapshot.proxyConfig.enabled) "已开启 :${snapshot.proxyConfig.port}" else "未开启", sel.proxy, !busy) { sel = sel.copy(proxy = it) }
                BackupModuleSwitchRow("播放器与字幕偏好", "倍速/画面/离线字幕参数", sel.playerPrefs, !busy) { sel = sel.copy(playerPrefs = it) }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                val json = withContext(Dispatchers.IO) { NativeStore.exportSelectiveBackupJson(context, sel) }
                                copyPlainText(context, "模块化备份 JSON", json)
                            }
                        },
                        modifier = Modifier.weight(1f).height(34.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("复制导出", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                    }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                val json = withContext(Dispatchers.IO) { NativeStore.exportSelectiveBackupJson(context, sel) }
                                onExportTextToFile(json, "cloudstream-selective-backup.json")
                            }
                        },
                        modifier = Modifier.weight(1f).height(34.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("导出存为文件", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                    }
                }

                HorizontalDivider(color = StreamForgeLightColors.Slate200)

                // File Picker + JSON Paste Input
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        enabled = !busy,
                        onClick = { openBackupDocLauncher.launch(arrayOf("application/json", "application/zip", "text/plain", "*/*")) },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Slate900),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.weight(1f).height(36.dp),
                    ) {
                        Text("从手机选择文件 (.json / .zip)", fontSize = 11.sp)
                    }
                }

                OutlinedTextField(
                    value = pasteJson,
                    onValueChange = { pasteJson = it },
                    enabled = !busy,
                    label = { Text("或粘贴 JSON 备份后点解析预览", fontSize = 10.5.sp) },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                if (pasteJson.isNotBlank()) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { applyParsedPreview(NativeUnifiedBackupParserEngine.parseJsonText(pasteJson), "粘贴的 JSON") },
                        shape = RoundedCornerShape(7.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text("解析粘贴文本并预览", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                    }
                }

                if (parseError.isNotBlank()) {
                    Surface(
                        color = StreamForgeLightColors.Rose50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Rose200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(parseError, fontSize = 10.5.sp, color = StreamForgeLightColors.Rose700, modifier = Modifier.padding(8.dp))
                    }
                }

                // Parsed Preview Panel
                when (val ps = parsedState) {
                    is NativeParsedBackupState.FullOrSelective -> {
                        Surface(
                            color = StreamForgeLightColors.Blue50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(ps.formatLabel, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Blue700)
                                    if (ps.exportedAt.isNotBlank()) {
                                        Text(ps.exportedAt.take(16).replace('T', ' '), fontSize = 9.5.sp, fontFamily = FontFamily.Monospace, color = StreamForgeLightColors.Slate500)
                                    }
                                }
                                if (selectedFileName.isNotBlank()) {
                                    Text("来源：$selectedFileName", fontSize = 10.sp, color = StreamForgeLightColors.Slate600)
                                }
                                ps.warnings.forEach { w ->
                                    Text("提示：$w", fontSize = 10.sp, color = StreamForgeLightColors.Amber700)
                                }

                                if (ps.repoPreviews.isNotEmpty() && sel.workspaces) {
                                    val allSelected = selectedRepoKeys.size == ps.repoPreviews.size
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("勾选恢复仓库 (${selectedRepoKeys.size}/${ps.repoPreviews.size})", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate800)
                                        Text(
                                            text = if (allSelected) "全不选" else "全选",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = StreamForgeLightColors.Blue700,
                                            modifier = Modifier.clickable {
                                                selectedRepoKeys = if (allSelected) emptySet() else ps.repoPreviews.map { it.key }.toSet()
                                            },
                                        )
                                    }
                                    ps.repoPreviews.forEach { rp ->
                                        val checked = selectedRepoKeys.contains(rp.key)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    selectedRepoKeys = if (checked) selectedRepoKeys - rp.key else selectedRepoKeys + rp.key
                                                },
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Checkbox(
                                                checked = checked,
                                                onCheckedChange = { on ->
                                                    selectedRepoKeys = if (on) selectedRepoKeys + rp.key else selectedRepoKeys - rp.key
                                                },
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("${rp.label} (${rp.siteCount} 站)", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = StreamForgeLightColors.Slate900, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("${rp.category} · ${rp.githubRepoName.ifBlank { rp.key }}", fontSize = 9.5.sp, color = StreamForgeLightColors.Slate500, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChipPill("智能合并 (Merge)", active = restoreMode == "merge", onClick = { restoreMode = "merge" })
                                    FilterChipPill("完全覆盖 (Replace)", active = restoreMode == "replace", onClick = { restoreMode = "replace" })
                                }
                            }
                        }
                    }

                    is NativeParsedBackupState.MemoryOnly -> {
                        Surface(
                            color = StreamForgeLightColors.Emerald50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("网站记忆库独立备份 · ${ps.memoryArray.length()} 条规则", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Emerald700)
                                ps.warnings.forEach { Text(it, fontSize = 10.sp, color = StreamForgeLightColors.Slate600) }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChipPill("智能合并", active = restoreMode == "merge", onClick = { restoreMode = "merge" })
                                    FilterChipPill("完全覆盖", active = restoreMode == "replace", onClick = { restoreMode = "replace" })
                                }
                            }
                        }
                    }

                    is NativeParsedBackupState.HistoryOnly -> {
                        Surface(
                            color = StreamForgeLightColors.Violet50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Violet300),
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("观看历史独立备份 · ${ps.historyArray.length()} 条记录", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Violet800)
                                ps.warnings.forEach { Text(it, fontSize = 10.sp, color = StreamForgeLightColors.Slate600) }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChipPill("智能合并", active = restoreMode == "merge", onClick = { restoreMode = "merge" })
                                    FilterChipPill("完全覆盖", active = restoreMode == "replace", onClick = { restoreMode = "replace" })
                                }
                            }
                        }
                    }

                    is NativeParsedBackupState.LegacyRepoZip -> {
                        val repo = ps.parsedRepo
                        Surface(
                            color = StreamForgeLightColors.Amber50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Amber200),
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("旧版仓库压缩包 (${ps.fileName}) · 共 ${repo.sites.size} 站", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Amber700)
                                OutlinedTextField(
                                    value = zipLabelInput,
                                    onValueChange = { zipLabelInput = it },
                                    label = { Text("仓库名称", fontSize = 10.5.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = zipRepoInput,
                                    onValueChange = { zipRepoInput = it },
                                    label = { Text("GitHub 仓库 Slug", fontSize = 10.5.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChipPill("新建仓库", active = zipMode == "new", onClick = { zipMode = "new" })
                                    FilterChipPill("合并到当前", active = zipMode == "merge", onClick = { zipMode = "merge" })
                                    FilterChipPill("覆盖当前", active = zipMode == "replace", onClick = { zipMode = "replace" })
                                }
                                val allSitesSel = zipSelectedSiteIds.size == repo.sites.size
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("站点 (${zipSelectedSiteIds.size}/${repo.sites.size})", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate800)
                                    Text(
                                        text = if (allSitesSel) "全不选" else "全选",
                                        fontSize = 10.5.sp,
                                        color = StreamForgeLightColors.Blue700,
                                        modifier = Modifier.clickable {
                                            zipSelectedSiteIds = if (allSitesSel) emptySet() else repo.sites.map { it.id }.toSet()
                                        },
                                    )
                                }
                                repo.sites.take(24).forEach { s ->
                                    val c = zipSelectedSiteIds.contains(s.id)
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            zipSelectedSiteIds = if (c) zipSelectedSiteIds - s.id else zipSelectedSiteIds + s.id
                                        },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(checked = c, onCheckedChange = { on -> zipSelectedSiteIds = if (on) zipSelectedSiteIds + s.id else zipSelectedSiteIds - s.id })
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(s.name, fontSize = 11.sp, color = StreamForgeLightColors.Slate900, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(s.mainUrl, fontSize = 9.5.sp, color = StreamForgeLightColors.Slate500, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    null -> {}
                }
            }
        },
        confirmButton = {
            val ps = parsedState
            val canRestore = !busy && when (ps) {
                is NativeParsedBackupState.FullOrSelective -> true
                is NativeParsedBackupState.MemoryOnly -> true
                is NativeParsedBackupState.HistoryOnly -> true
                is NativeParsedBackupState.LegacyRepoZip -> zipSelectedSiteIds.isNotEmpty()
                null -> false
            }
            Button(
                enabled = canRestore,
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                shape = RoundedCornerShape(8.dp),
                onClick = {
                    val curParsed = parsedState ?: return@Button
                    busy = true
                    scope.launch {
                        val msgResult = withContext(Dispatchers.IO) {
                            when (curParsed) {
                                is NativeParsedBackupState.FullOrSelective -> {
                                    val outcome = NativeStore.applyUnifiedRestoreBundle(
                                        context = context,
                                        mode = restoreMode,
                                        workspacesArray = if (sel.workspaces) curParsed.workspacesArray else null,
                                        selectedRepoKeys = if (sel.workspaces) selectedRepoKeys else null,
                                        activeWorkspaceGithubRepoName = curParsed.activeWorkspaceGithubRepoName,
                                        memoryArray = if (sel.memory) curParsed.memoryArray else null,
                                        historyArray = if (sel.history) curParsed.historyArray else null,
                                        tagColorObj = if (sel.history) curParsed.tagColorObj else null,
                                        favoritesArray = if (sel.favorites) curParsed.favoritesArray else null,
                                        proxyObj = if (sel.proxy) curParsed.proxyObj else null,
                                        playerPrefsObj = if (sel.playerPrefs) curParsed.playerPrefsObj else null,
                                    )
                                    if (outcome.ok) Result.success(outcome.message) else Result.failure(IllegalStateException(outcome.message))
                                }
                                is NativeParsedBackupState.MemoryOnly -> {
                                    val outcome = NativeStore.applyUnifiedRestoreBundle(
                                        context = context,
                                        mode = restoreMode,
                                        memoryArray = curParsed.memoryArray,
                                    )
                                    if (outcome.ok) Result.success(outcome.message) else Result.failure(IllegalStateException(outcome.message))
                                }
                                is NativeParsedBackupState.HistoryOnly -> {
                                    val outcome = NativeStore.applyUnifiedRestoreBundle(
                                        context = context,
                                        mode = restoreMode,
                                        historyArray = curParsed.historyArray,
                                        tagColorObj = curParsed.tagColorObj,
                                    )
                                    if (outcome.ok) Result.success(outcome.message) else Result.failure(IllegalStateException(outcome.message))
                                }
                                is NativeParsedBackupState.LegacyRepoZip -> {
                                    val applied = NativeStore.applyImportedWorkspacePackage(
                                        context = context,
                                        imported = curParsed.parsedRepo,
                                        selectedSiteIds = zipSelectedSiteIds,
                                        mode = zipMode,
                                        overrideLabel = zipLabelInput,
                                        overrideRepoName = zipRepoInput,
                                        markUseProxy = snapshot.proxyConfig.enabled,
                                    )
                                    applied.map { it.second }
                                }
                            }
                        }
                        busy = false
                        msgResult.onSuccess { msg ->
                            onRestored(msg)
                            onDismiss()
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: "恢复失败", Toast.LENGTH_LONG).show()
                        }
                    }
                },
            ) {
                Text(if (busy) "恢复中..." else "确认按所选恢复", fontSize = 11.5.sp)
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

// =============================================================================
// 4. WatchHistory 2-Column Grid Card (for "双列" View Parity)
// =============================================================================

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun WatchHistoryGridCard(
    item: NativeWatchHistoryItem,
    tagColorMap: Map<String, Int>,
    playlistInfo: Pair<Int, Int>? = null,
    isFavorite: Boolean = false,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onResume: () -> Unit,
    onOpenPlayPage: () -> Unit = {},
    onPlayNextEpisode: () -> Unit = {},
    onToggleFavorite: () -> Unit = {},
    onManage: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardContext = LocalContext.current
    val cardScope = rememberCoroutineScope()
    val pct = remember(item.progressRatio) { ((item.progressRatio.coerceIn(0.0, 1.0)) * 100.0).toInt() }
    val relTime = remember(item.updatedAtMs) { NativeStore.formatRelativeTime(item.updatedAtMs) }
    val detailTarget = item.detailUrl.ifBlank { item.pageUrl }
    val poster = rememberRemotePoster(
        url = item.posterUrl,
        referer = item.referer.ifBlank { detailTarget },
        useProxy = item.useProxy,
        maxDimPx = 320,
        detailUrl = detailTarget,
        onPosterRecovered = { recoveredUrl ->
            if (recoveredUrl.isNotBlank() && recoveredUrl != item.posterUrl) {
                cardScope.launch(Dispatchers.IO) {
                    NativeStore.updateWatchHistoryPoster(cardContext, item.key, recoveredUrl)
                }
            }
        },
    )
    val durationLabel = remember(item.currentTimeSeconds, item.durationSeconds, item.completed) {
        when {
            item.completed -> "已看完"
            item.durationSeconds > 0 -> "${NativeStore.formatDuration(item.currentTimeSeconds)}/${NativeStore.formatDuration(item.durationSeconds)}"
            item.currentTimeSeconds > 0 -> "已看 ${NativeStore.formatDuration(item.currentTimeSeconds)}"
            else -> "待观看"
        }
    }

    var showDoubleTapHint by remember(item.key) { mutableStateOf(false) }
    LaunchedEffect(showDoubleTapHint) {
        if (showDoubleTapHint) {
            delay(1300L)
            showDoubleTapHint = false
        }
    }

    Surface(
        color = if (selectionMode && selected) StreamForgeLightColors.Blue50 else StreamForgeLightColors.White,
        border = BorderStroke(
            if (selectionMode && selected) 1.5.dp else 1.dp,
            if (selectionMode && selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
        ),
        shape = RoundedCornerShape(11.dp),
        modifier = modifier.combinedClickable(
            onClick = {
                if (selectionMode) {
                    onToggleSelect()
                } else {
                    showDoubleTapHint = true
                }
            },
            onDoubleClick = {
                if (selectionMode) {
                    onToggleSelect()
                } else {
                    showDoubleTapHint = false
                    onResume()
                }
            },
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.42f)
                    .background(StreamForgeLightColors.Slate900),
            ) {
                if (poster != null) {
                    Image(
                        bitmap = poster,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = StreamForgeIcons.Play,
                            contentDescription = null,
                            tint = StreamForgeLightColors.Slate400,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    StreamForgeLightColors.Slate900.copy(alpha = 0.25f),
                                    StreamForgeLightColors.Slate900.copy(alpha = 0.05f),
                                    StreamForgeLightColors.Slate900.copy(alpha = 0.65f),
                                )
                            )
                        )
                )

                // Top-left episode/proxy/select overlay
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selectionMode) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(if (selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.White.copy(alpha = 0.9f))
                                .border(1.2.dp, if (selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate400, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(StreamForgeIcons.Check, null, tint = StreamForgeLightColors.PureWhite, modifier = Modifier.size(11.dp))
                            }
                        }
                    }
                    if (item.episodeLabel.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(StreamForgeLightColors.Blue600.copy(alpha = 0.9f))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            Text(item.episodeLabel, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.PureWhite, maxLines = 1)
                        }
                    }
                    if (item.useProxy) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(StreamForgeLightColors.Violet600.copy(alpha = 0.9f))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            Text("代理", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.PureWhite)
                        }
                    }
                }

                val slicedCount = item.rawJson.optInt("sliceCount", 0)
                if (item.rawJson.optBoolean("hasSlices", false) || slicedCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(StreamForgeLightColors.Violet600.copy(alpha = 0.9f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = if (slicedCount > 0) "已切${slicedCount}" else "已切片",
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.PureWhite,
                        )
                    }
                }

                if (showDoubleTapHint && !selectionMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xD9020617))
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "双击立即顶格播",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.PureWhite,
                        )
                    }
                }

                // Bottom-right duration badge
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 5.dp, bottom = 6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (item.completed) StreamForgeLightColors.Emerald600.copy(alpha = 0.92f)
                            else Color(0xC7020617)
                        )
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = durationLabel,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        color = StreamForgeLightColors.PureWhite,
                    )
                }

                // Slim bottom progress bar
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(StreamForgeLightColors.PureWhite.copy(alpha = 0.25f)),
                ) {
                    val fillFrac = if (item.currentTimeSeconds > 0) (pct.coerceIn(4, 100) / 100f) else 0f
                    if (fillFrac > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fillFrac)
                                .fillMaxHeight()
                                .background(if (item.completed) StreamForgeLightColors.Emerald600 else StreamForgeLightColors.Blue600),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.title,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 15.5.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val hostDisplay = remember(item.siteName, item.detailUrl, item.pageUrl) {
                        item.siteName.ifBlank {
                            NativeAutoPipelineSingleEngine.extractHostFromUrl(item.detailUrl.ifBlank { item.pageUrl }).ifBlank { "直链" }
                        }
                    }
                    Text(
                        text = hostDisplay,
                        fontSize = 10.sp,
                        color = StreamForgeLightColors.Slate500,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (relTime.isNotEmpty()) {
                        Text(relTime, fontSize = 9.5.sp, color = StreamForgeLightColors.Slate400)
                    }
                }

                if (item.tags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        item.tags.take(2).forEach { tg ->
                            val pal = remember(tg, tagColorMap) { NativeStore.resolveTagColorPalette(tg, tagColorMap) }
                            SmallTag(tg, pal.pillBg, pal.pillFg, pal.pillBorder)
                        }
                        if (item.tags.size > 2) {
                            SmallTag("+${item.tags.size - 2}", StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate600, StreamForgeLightColors.Slate200)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (playlistInfo != null && playlistInfo.second > 1) {
                            Text(
                                text = "下集 (${playlistInfo.first + 1}/${playlistInfo.second})",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Blue700,
                                modifier = Modifier.clickable { onPlayNextEpisode() },
                            )
                        } else {
                            Text(
                                text = if (item.completed) "重播" else "续播",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Blue700,
                                modifier = Modifier.clickable { onResume() },
                            )
                        }
                        Text(
                            text = "播放页",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Slate500,
                            modifier = Modifier.clickable { onOpenPlayPage() },
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (isFavorite) "★" else "☆",
                            fontSize = 13.5.sp,
                            color = if (isFavorite) StreamForgeLightColors.Amber700 else StreamForgeLightColors.Slate400,
                            modifier = Modifier.clickable { onToggleFavorite() },
                        )
                        Icon(
                            imageVector = StreamForgeIcons.Wrench,
                            contentDescription = "管理",
                            tint = StreamForgeLightColors.Slate400,
                            modifier = Modifier.size(13.dp).clickable { onManage() },
                        )
                        Icon(
                            imageVector = StreamForgeIcons.Trash,
                            contentDescription = "删除",
                            tint = StreamForgeLightColors.Slate400,
                            modifier = Modifier.size(13.5.dp).clickable { onDelete() },
                        )
                    }
                }
            }
        }
    }
}
