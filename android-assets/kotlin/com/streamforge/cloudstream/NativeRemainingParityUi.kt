package com.streamforge.cloudstream

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

private fun uiCopyText(context: Context, label: String, text: String) {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "已复制 $label", Toast.LENGTH_SHORT).show()
    } catch (_: Throwable) {
        Toast.makeText(context, "复制失败", Toast.LENGTH_SHORT).show()
    }
}

private fun uiOpenBrowserUrl(context: Context, url: String) {
    val clean = url.trim()
    if (!clean.startsWith("http://", true) && !clean.startsWith("https://", true)) {
        Toast.makeText(context, "链接格式无效", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(clean)))
    } catch (_: Throwable) {
        Toast.makeText(context, "未找到可打开此链接的应用", Toast.LENGTH_SHORT).show()
    }
}

// =============================================================================
// ITEM 1: GitHub Direct Publisher & Actions .cs3 Build Status Monitor Dialog
// =============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NativeGitHubPublishAndMonitorDialog(
    workspaces: List<NativeWorkspaceItem>,
    initialWorkspace: NativeWorkspaceItem?,
    useProxy: Boolean,
    onOpenQr: (repoJsonUrl: String, title: String) -> Unit,
    onPublishedSuccess: (NativeGitHubPublishOutput) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val saved = remember { NativeGitHubDirectPublisherEngine.loadSavedSession(context) }
    var selectedWsId by remember { mutableStateOf(initialWorkspace?.id ?: workspaces.firstOrNull()?.id.orEmpty()) }
    val selectedWs = remember(workspaces, selectedWsId) {
        workspaces.firstOrNull { it.id == selectedWsId } ?: initialWorkspace ?: workspaces.firstOrNull()
    }

    var clientId by remember { mutableStateOf(saved["clientId"].orEmpty()) }
    var token by remember { mutableStateOf(saved["token"].orEmpty()) }
    var showTokenPlain by remember { mutableStateOf(false) }
    var repoName by remember {
        val defaultRepo = selectedWs?.githubRepoName?.takeIf { it.isNotBlank() }
            ?: saved["repoName"].orEmpty().ifBlank { NativeGitHubDirectPublisherEngine.DEFAULT_REPO_NAME }
        mutableStateOf(defaultRepo)
    }
    var verifiedUser by remember {
        val login = saved["userLogin"].orEmpty()
        mutableStateOf(
            if (login.isNotBlank()) NativeGitHubUser(login, saved["userName"].orEmpty(), "", "https://github.com/$login")
            else null
        )
    }
    var authBusy by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    // Device Flow state
    var deviceSession by remember { mutableStateOf<NativeDeviceFlowStart?>(null) }
    var devicePollMsg by remember { mutableStateOf<String?>(null) }
    var deviceRemainingSec by remember { mutableIntStateOf(0) }
    var deviceIntervalSec by remember { mutableIntStateOf(5) }

    // Sync / Publish state
    var includeKotlinProviders by remember { mutableStateOf(true) }
    var publishing by remember { mutableStateOf(false) }
    var progressCur by remember { mutableIntStateOf(0) }
    var progressTot by remember { mutableIntStateOf(0) }
    var progressMsg by remember { mutableStateOf("") }
    var publishResult by remember { mutableStateOf<NativeGitHubPublishOutput?>(null) }

    // Live Actions .cs3 Build Monitor
    var buildStatus by remember { mutableStateOf<NativeGitHubBuildStatus?>(null) }
    var pollingBuild by remember { mutableStateOf(false) }
    var tickerNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val tokenHint = remember(token) { NativeGitHubDirectPublisherEngine.getTokenFormatHint(token) }
    val repoValidation = remember(repoName) { NativeGitHubDirectPublisherEngine.validateRepoName(repoName) }

    // Device Flow Countdown + Poll Loop
    LaunchedEffect(deviceSession?.deviceCode) {
        val sess = deviceSession ?: return@LaunchedEffect
        deviceRemainingSec = sess.expiresIn.coerceAtLeast(30)
        deviceIntervalSec = sess.interval.coerceAtLeast(5)
        var elapsedSincePoll = 0
        while (deviceSession?.deviceCode == sess.deviceCode && deviceRemainingSec > 0) {
            delay(1000L)
            deviceRemainingSec = max(0, deviceRemainingSec - 1)
            elapsedSincePoll++
            if (elapsedSincePoll >= deviceIntervalSec) {
                elapsedSincePoll = 0
                val res = withContext(Dispatchers.IO) {
                    NativeGitHubDirectPublisherEngine.pollGitHubDeviceFlow(clientId, sess.deviceCode, useProxy)
                }
                when (res) {
                    NativeDeviceFlowPollResult.Pending -> {
                        devicePollMsg = "等待你在 GitHub 页面输入并确认 8 位授权码..."
                    }
                    is NativeDeviceFlowPollResult.SlowDown -> {
                        deviceIntervalSec = res.nextIntervalSec
                        devicePollMsg = "GitHub 限频，已自动调整轮询间隔为 ${deviceIntervalSec}s"
                    }
                    is NativeDeviceFlowPollResult.Authorized -> {
                        token = res.accessToken
                        verifiedUser = res.user
                        deviceSession = null
                        devicePollMsg = null
                        authError = null
                        withContext(Dispatchers.IO) {
                            NativeGitHubDirectPublisherEngine.saveSession(
                                context = context,
                                clientId = clientId,
                                token = res.accessToken,
                                refreshToken = res.refreshToken,
                                expiresInSec = res.expiresInSec,
                                userLogin = res.user.login,
                                userName = res.user.name,
                            )
                        }
                        Toast.makeText(context, "GitHub 快捷登录成功：@${res.user.login}", Toast.LENGTH_SHORT).show()
                        break
                    }
                    is NativeDeviceFlowPollResult.Failed -> {
                        authError = res.error
                        devicePollMsg = null
                        deviceSession = null
                        break
                    }
                }
            }
        }
    }

    // Live Actions Build Poll Loop (auto-polls every 6s until completed)
    LaunchedEffect(publishResult?.owner, publishResult?.repoName, publishResult?.syncedAtMs) {
        val out = publishResult ?: return@LaunchedEffect
        if (!out.ok || out.owner.isBlank() || out.repoName.isBlank() || !includeKotlinProviders) return@LaunchedEffect
        while (true) {
            pollingBuild = true
            val latest = withContext(Dispatchers.IO) {
                NativeGitHubDirectPublisherEngine.fetchGitHubBuildStatus(out.owner, out.repoName, token, useProxy)
            }
            pollingBuild = false
            buildStatus = latest
            if (latest.found && latest.status == "completed") break
            delay(6000L)
        }
    }

    // 1s live elapsed clock while Actions is queued / in_progress
    LaunchedEffect(buildStatus?.status) {
        val st = buildStatus
        if (st != null && st.found && st.status != "completed") {
            while (true) {
                tickerNowMs = System.currentTimeMillis()
                delay(1000L)
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!publishing) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "GitHub 插件源仓发布与 .cs3 编译监控",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.Slate900,
                )
                Text(
                    text = "原子提交源码 + Gradle + Actions 自动编译 .cs3 到 builds 分支",
                    fontSize = 10.5.sp,
                    color = StreamForgeLightColors.Slate500,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Workspace selector
                if (workspaces.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        workspaces.forEach { ws ->
                            val active = ws.id == selectedWs?.id
                            FilterChip(
                                selected = active,
                                onClick = {
                                    selectedWsId = ws.id
                                    if (ws.githubRepoName.isNotBlank()) repoName = ws.githubRepoName
                                },
                                label = { Text("${ws.label} (${ws.enabledSiteCount})", fontSize = 10.5.sp) },
                            )
                        }
                    }
                }

                // Auth section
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
                                text = if (verifiedUser != null) "已授权：@${verifiedUser!!.login}" else "GitHub 账号授权",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (verifiedUser != null) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Slate900,
                            )
                            if (verifiedUser != null || token.isNotBlank()) {
                                Text(
                                    text = "退出/清除",
                                    fontSize = 11.sp,
                                    color = StreamForgeLightColors.Rose600,
                                    modifier = Modifier.clickable {
                                        token = ""
                                        verifiedUser = null
                                        deviceSession = null
                                        NativeGitHubDirectPublisherEngine.clearSessionToken(context)
                                    },
                                )
                            }
                        }

                        if (verifiedUser == null) {
                            val quickWay1Href = when {
                                deviceSession != null -> deviceSession!!.prefillUri
                                clientId.trim().isNotEmpty() -> NativeGitHubDirectPublisherEngine.DEVICE_VERIFY_URL
                                else -> NativeGitHubDirectPublisherEngine.OAUTH_APPS_URL
                            }
                            val quickWay1Text = when {
                                deviceSession != null -> "方式 1：打开 GitHub 填码"
                                clientId.trim().isNotEmpty() -> "方式 1：打开 GitHub 授权页"
                                else -> "方式 1：获取 Client ID"
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        deviceSession?.let { uiCopyText(context, "8位授权码", it.cleanCode) }
                                        uiOpenBrowserUrl(context, quickWay1Href)
                                    },
                                    shape = RoundedCornerShape(7.dp),
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.weight(1f).height(32.dp),
                                ) {
                                    Text(quickWay1Text, fontSize = 10.sp, color = StreamForgeLightColors.Blue700, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = { uiOpenBrowserUrl(context, NativeGitHubDirectPublisherEngine.CREATE_TOKEN_URL) },
                                    shape = RoundedCornerShape(7.dp),
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.weight(1f).height(32.dp),
                                ) {
                                    Text("方式 2：一键生成 PAT", fontSize = 10.sp, color = StreamForgeLightColors.Slate800, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }

                        // Device flow quick login
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = clientId,
                                onValueChange = { clientId = it },
                                label = { Text("OAuth App Client ID（Ov23... 可选）", fontSize = 10.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                enabled = !authBusy && clientId.isNotBlank(),
                                onClick = {
                                    authBusy = true
                                    authError = null
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            NativeGitHubDirectPublisherEngine.saveSession(context, clientId = clientId)
                                            NativeGitHubDirectPublisherEngine.startGitHubDeviceFlow(clientId, useProxy)
                                        }
                                        authBusy = false
                                        res.onSuccess { sess ->
                                            deviceSession = sess
                                            devicePollMsg = "已生成 8 位授权码，请复制并在 GitHub 确认"
                                            uiCopyText(context, "8位授权码", sess.formattedCode)
                                        }.onFailure { err ->
                                            authError = err.message ?: "启动快捷登录失败"
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(40.dp),
                            ) {
                                Text("8位码登录", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                            }
                        }

                        val activeDevice = deviceSession
                        if (activeDevice != null) {
                            Surface(
                                color = StreamForgeLightColors.Blue50,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = activeDevice.formattedCode,
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            color = StreamForgeLightColors.Blue700,
                                        )
                                        Text(
                                            text = "剩余 ${deviceRemainingSec}s",
                                            fontSize = 10.5.sp,
                                            color = StreamForgeLightColors.Slate600,
                                        )
                                    }
                                    if (!devicePollMsg.isNullOrBlank()) {
                                        Text(devicePollMsg.orEmpty(), fontSize = 10.5.sp, color = StreamForgeLightColors.Slate700)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedButton(
                                            onClick = { uiCopyText(context, "授权码", activeDevice.formattedCode) },
                                            modifier = Modifier.height(32.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        ) {
                                            Text("复制码", fontSize = 10.5.sp)
                                        }
                                        Button(
                                            onClick = { uiOpenBrowserUrl(context, activeDevice.prefillUri) },
                                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                            modifier = Modifier.height(32.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        ) {
                                            Text("打开 GitHub 授权页", fontSize = 10.5.sp)
                                        }
                                    }
                                }
                            }
                        }

                        // PAT input
                        OutlinedTextField(
                            value = token,
                            onValueChange = { token = it; authError = null },
                            label = { Text("GitHub PAT (ghp_ / github_pat_)", fontSize = 10.5.sp) },
                            visualTransformation = if (showTokenPlain) VisualTransformation.None else PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (tokenHint != null) {
                            Surface(
                                color = StreamForgeLightColors.Amber50,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Amber200),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = tokenHint,
                                    fontSize = 10.5.sp,
                                    color = StreamForgeLightColors.Amber700,
                                    modifier = Modifier.padding(8.dp),
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(
                                onClick = { showTokenPlain = !showTokenPlain },
                                modifier = Modifier.height(32.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(if (showTokenPlain) "隐藏" else "显码", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate700)
                            }
                            OutlinedButton(
                                onClick = { uiOpenBrowserUrl(context, NativeGitHubDirectPublisherEngine.CREATE_TOKEN_URL) },
                                modifier = Modifier.height(32.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text("申请令牌", fontSize = 10.5.sp, color = StreamForgeLightColors.Blue700)
                            }
                            OutlinedButton(
                                enabled = !authBusy && token.isNotBlank(),
                                onClick = {
                                    authBusy = true
                                    authError = null
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            NativeGitHubDirectPublisherEngine.verifyGitHubToken(token, useProxy)
                                        }
                                        authBusy = false
                                        res.onSuccess { user ->
                                            verifiedUser = user
                                            withContext(Dispatchers.IO) {
                                                NativeGitHubDirectPublisherEngine.saveSession(
                                                    context = context,
                                                    token = token,
                                                    userLogin = user.login,
                                                    userName = user.name,
                                                )
                                            }
                                            Toast.makeText(context, "验证通过：@${user.login}", Toast.LENGTH_SHORT).show()
                                        }.onFailure { err ->
                                            authError = err.message ?: "令牌验证失败"
                                        }
                                    }
                                },
                                modifier = Modifier.height(32.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(if (authBusy) "验证中..." else "验证连接", fontSize = 10.5.sp, color = StreamForgeLightColors.Emerald700)
                            }
                        }
                        if (!authError.isNullOrBlank()) {
                            Text(authError.orEmpty(), fontSize = 10.5.sp, color = StreamForgeLightColors.Rose600)
                        }
                    }
                }

                // Target repo + options
                OutlinedTextField(
                    value = repoName,
                    onValueChange = { repoName = it },
                    label = { Text("GitHub 公开仓库名称", fontSize = 10.5.sp) },
                    isError = !repoValidation.first,
                    supportingText = if (!repoValidation.first) {
                        { Text(repoValidation.second, fontSize = 10.sp) }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "生成 Kotlin 插件源码并触发 .cs3 自动编译",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate900,
                        )
                        Text(
                            text = "关闭则仅上传 repo.json / plugins.json / sources.json",
                            fontSize = 10.sp,
                            color = StreamForgeLightColors.Slate500,
                        )
                    }
                    Switch(checked = includeKotlinProviders, onCheckedChange = { includeKotlinProviders = it })
                }

                // Publish CTA & Progress
                if (publishing) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val frac = if (progressTot > 0) (progressCur.toFloat() / progressTot.toFloat()).coerceIn(0f, 1f) else 0.3f
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        Text(
                            text = progressMsg.ifBlank { "正在推送到 GitHub..." },
                            fontSize = 10.5.sp,
                            color = StreamForgeLightColors.Blue700,
                        )
                    }
                }
                Button(
                    enabled = !publishing && selectedWs != null && token.isNotBlank() && repoValidation.first,
                    onClick = {
                        val ws = selectedWs ?: return@Button
                        publishing = true
                        progressCur = 0
                        progressTot = 0
                        progressMsg = "准备文件清单..."
                        scope.launch {
                            NativeGitHubDirectPublisherEngine.saveSession(
                                context = context,
                                clientId = clientId,
                                token = token,
                                repoName = repoName,
                            )
                            val out = withContext(Dispatchers.IO) {
                                NativeGitHubDirectPublisherEngine.syncToGitHubDirect(
                                    context = context,
                                    rawToken = token,
                                    rawOwner = verifiedUser?.login.orEmpty(),
                                    rawRepoName = repoName,
                                    workspace = ws,
                                    includeKotlinProviders = includeKotlinProviders,
                                    useProxy = useProxy,
                                    onProgress = { cur, tot, msg ->
                                        progressCur = cur
                                        progressTot = tot
                                        progressMsg = msg
                                    },
                                )
                            }
                            publishing = false
                            publishResult = out
                            if (out.ok) {
                                onPublishedSuccess(out)
                                Toast.makeText(context, out.message, Toast.LENGTH_SHORT).show()
                            } else {
                                authError = out.message
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp),
                ) {
                    Icon(StreamForgeIcons.Upload, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (publishing) "正在发布..." else "一键推送并触发 GitHub Actions 编译",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                // Publish result + Live Actions Build Monitor
                val pub = publishResult
                if (pub != null && pub.ok) {
                    Surface(
                        color = StreamForgeLightColors.Emerald50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = pub.message,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Emerald700,
                            )
                            Text(
                                text = "repo.json: ${pub.repoJsonUrl}",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = StreamForgeLightColors.Slate700,
                            )
                            if (pub.changedModules.isNotEmpty() || pub.unchangedModules.isNotEmpty()) {
                                Text(
                                    text = "变更模块 ${pub.changedModules.size} 个 · 缓存复用 ${pub.unchangedModules.size} 个",
                                    fontSize = 10.sp,
                                    color = StreamForgeLightColors.Slate600,
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        if (!NativeStore.launchCloudStreamRepoInstall(context, pub.repoJsonUrl)) {
                                            uiCopyText(context, "CloudStream 深链", pub.deepLink)
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    Text("导入 CloudStream", fontSize = 10.5.sp)
                                }
                                OutlinedButton(
                                    onClick = { uiCopyText(context, "repo.json 地址", pub.repoJsonUrl) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    Text("复制 repo.json", fontSize = 10.5.sp)
                                }
                                OutlinedButton(
                                    onClick = { onOpenQr(pub.repoJsonUrl, "${pub.owner}/${pub.repoName}") },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    Text("二维码", fontSize = 10.5.sp)
                                }
                                OutlinedButton(
                                    onClick = { uiOpenBrowserUrl(context, pub.actionsUrl) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    Text("Actions 页面", fontSize = 10.5.sp)
                                }
                            }
                        }
                    }

                    // Live .cs3 build monitor card
                    val st = buildStatus
                    if (includeKotlinProviders) {
                        Surface(
                            color = when {
                                st?.conclusion == "success" -> StreamForgeLightColors.Emerald50
                                st?.conclusion == "failure" -> StreamForgeLightColors.Rose50
                                else -> StreamForgeLightColors.Blue50
                            },
                            border = BorderStroke(
                                1.dp,
                                when {
                                    st?.conclusion == "success" -> StreamForgeLightColors.Emerald200
                                    st?.conclusion == "failure" -> StreamForgeLightColors.Rose200
                                    else -> StreamForgeLightColors.Blue200
                                },
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val statusLabel = when {
                                        st == null || !st.found -> if (pollingBuild) "查询 Actions 构建队列..." else "等待 Actions 触发..."
                                        st.status == "completed" && st.conclusion == "success" -> "编译成功 (.cs3 已发布至 builds 分支) · #${st.runNumber}"
                                        st.status == "completed" -> "编译结束 (${st.conclusion}) · #${st.runNumber}"
                                        st.status == "in_progress" -> "正在编译 .cs3 · #${st.runNumber}"
                                        else -> "排队等待运行器 · #${st.runNumber}"
                                    }
                                    Text(
                                        text = statusLabel,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = StreamForgeLightColors.Slate900,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "刷新",
                                        fontSize = 10.5.sp,
                                        color = StreamForgeLightColors.Blue700,
                                        modifier = Modifier.clickable {
                                            scope.launch {
                                                pollingBuild = true
                                                buildStatus = withContext(Dispatchers.IO) {
                                                    NativeGitHubDirectPublisherEngine.fetchGitHubBuildStatus(pub.owner, pub.repoName, token, useProxy)
                                                }
                                                pollingBuild = false
                                            }
                                        },
                                    )
                                }
                                if (st != null && st.found) {
                                    val liveSec = if (st.status != "completed" && st.startedAtMs > 0L) {
                                        max(0, ((tickerNowMs - st.startedAtMs) / 1000L).toInt())
                                    } else {
                                        st.durationSec ?: 0
                                    }
                                    val metaParts = buildList {
                                        if (st.stepName.isNotBlank()) add("步骤：${st.stepName}")
                                        if (liveSec > 0) add("耗时：${NativeGitHubDirectPublisherEngine.formatBuildDuration(liveSec)}")
                                    }
                                    if (metaParts.isNotEmpty()) {
                                        Text(
                                            text = metaParts.joinToString(" · "),
                                            fontSize = 10.sp,
                                            color = StreamForgeLightColors.Slate600,
                                        )
                                    }
                                    if (st.htmlUrl.isNotBlank()) {
                                        Text(
                                            text = "查看实时编译日志 ›",
                                            fontSize = 10.5.sp,
                                            color = StreamForgeLightColors.Blue700,
                                            modifier = Modifier.clickable { uiOpenBrowserUrl(context, st.htmlUrl) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !publishing, onClick = onDismiss) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate700)
            }
        },
    )
}

// =============================================================================
// ITEM 2A: Pure-Kotlin Offline QR Code Generator & Gallery Save Dialog
// =============================================================================

@Composable
fun NativeQrCodeDialog(
    initialRepoJsonUrl: String,
    workspaceTitle: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableIntStateOf(0) } // 0=deepLink, 1=repoUrl, 2=custom
    var customText by remember { mutableStateOf(initialRepoJsonUrl.ifBlank { "cloudstreamrepo://" }) }

    val deepLink = remember(initialRepoJsonUrl) {
        NativeStore.buildCloudStreamInstallUri(initialRepoJsonUrl).ifBlank { initialRepoJsonUrl }
    }
    val payload = when (mode) {
        0 -> deepLink
        1 -> initialRepoJsonUrl.ifBlank { deepLink }
        else -> customText
    }
    val qrImage = remember(payload) {
        if (payload.isBlank()) null else NativePureQrEncoder.renderImageBitmapCached(payload, 520)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "仓库二维码 · $workspaceTitle",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
                Text(
                    text = "纯原生离线生成 · 手机端 CloudStream 扫码直达订阅",
                    fontSize = 10.5.sp,
                    color = StreamForgeLightColors.Slate500,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(0 to "CS 深链", 1 to "repo.json", 2 to "自定义").forEach { (idx, label) ->
                        FilterChip(
                            selected = mode == idx,
                            onClick = { mode = idx },
                            label = { Text(label, fontSize = 10.5.sp) },
                        )
                    }
                }
                if (mode == 2) {
                    OutlinedTextField(
                        value = customText,
                        onValueChange = { customText = it },
                        label = { Text("二维码文本 / 订阅地址", fontSize = 10.5.sp) },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Surface(
                    color = Color.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(220.dp)
                            .padding(10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (qrImage != null) {
                            Image(
                                bitmap = qrImage,
                                contentDescription = payload,
                                contentScale = ContentScale.Fit,
                                filterQuality = FilterQuality.None,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Text(
                                text = "内容为空或超出 v15 容量上限（520 字节）",
                                fontSize = 11.sp,
                                color = StreamForgeLightColors.Rose600,
                            )
                        }
                    }
                }
                Text(
                    text = payload,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = StreamForgeLightColors.Slate600,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    enabled = payload.isNotBlank(),
                    onClick = {
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                val bmp = NativePureQrEncoder.renderBitmap(payload, 720)
                                    ?: return@withContext Result.failure<String>(IllegalStateException("无法生成二维码"))
                                NativeBookmarkAndScreenshotEngine.savePlayerBitmapToGallery(context, bmp, "QR_$workspaceTitle")
                            }
                            Toast.makeText(
                                context,
                                res.getOrElse { "保存失败：${it.message}" },
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("存相册", fontSize = 11.sp, color = StreamForgeLightColors.Emerald700)
                }
                Button(
                    enabled = payload.isNotBlank(),
                    onClick = { uiCopyText(context, "二维码链接", payload) },
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("复制链接", fontSize = 11.sp)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

// =============================================================================
// ITEM 2B: Full 6-Tab Repo Deliverables Studio Dialog (RepoStudio Web Parity)
// =============================================================================

@Composable
fun NativeFullRepoStudioDeliverablesDialog(
    workspace: NativeWorkspaceItem,
    onCopyCode: (fileName: String, code: String) -> Unit,
    onSaveFile: (fileName: String, code: String) -> Unit,
    onExportFullGradleZip: (NativeWorkspaceItem) -> Unit,
    onOpenQr: (repoJsonUrl: String, title: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var activeTab by remember(workspace.id) { mutableIntStateOf(3) } // default on Kotlin + Gradle
    var selectedSiteId by remember(workspace.id) { mutableStateOf(workspace.sites.firstOrNull()?.id.orEmpty()) }
    var ktSubView by remember(workspace.id) { mutableIntStateOf(0) } // 0=Provider source, 1=Plugin source, 2=module build gradle, 3=root build gradle, 4=settings gradle

    val selectedSite = remember(workspace.sites, selectedSiteId) {
        workspace.sites.firstOrNull { it.id == selectedSiteId } ?: workspace.sites.firstOrNull()
    }
    val author = remember(workspace) {
        workspace.config.optString("author", "CloudStreamForge").ifBlank { "CloudStreamForge" }
    }

    val folderName = remember(selectedSite) {
        val raw = selectedSite?.rawJson?.optString("internalName", selectedSite.name) ?: selectedSite?.name ?: "Site1"
        val parts = raw.replace(Regex("[^A-Za-z0-9]+"), " ").trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val camel = parts.joinToString("") { p -> p.replaceFirstChar { it.uppercase(Locale.US) } }.ifBlank { "SiteCustom" }
        if (camel.first().isDigit()) "S$camel" else camel
    }

    val (fileName, previewBody) = remember(activeTab, ktSubView, workspace, selectedSite, folderName) {
        when (activeTab) {
            0 -> "repo.json" to NativeStore.buildRepoJson(workspace)
            1 -> "plugins.json" to NativeStore.buildPluginsJson(workspace)
            2 -> "sources.json" to NativeStore.buildSourcesJson(workspace)
            3 -> when (ktSubView) {
                1 -> "${folderName}Plugin.kt" to NativeWorkflowTemplates.generateKotlinPluginEntry(folderName, folderName)
                2 -> "build.gradle.kts" to (selectedSite?.let { NativeWorkflowTemplates.generateProviderBuildGradle(it, author) } ?: "// 无站点")
                3 -> "root-build.gradle.kts" to NativeWorkflowTemplates.generateRootBuildGradle()
                4 -> "settings.gradle.kts" to NativeWorkflowTemplates.generateRootSettingsGradle(
                    workspace.sites.filter { it.enabled }.mapIndexed { i, s ->
                        val p = s.rawJson.optString("internalName", s.name).replace(Regex("[^A-Za-z0-9]+"), "")
                        p.ifBlank { "Site${i + 1}" }
                    }
                )
                else -> "${folderName}Provider.kt" to (selectedSite?.let { NativeStore.buildCloudStreamKotlinProvider(workspace, it) } ?: "// 暂无站点")
            }
            4 -> "build.yml" to NativeWorkflowTemplates.generateCs3BuildWorkflowYaml()
            else -> "build-apk.yml" to NativeWorkflowTemplates.generateApkBuildWorkflowSummaryYaml()
        }
    }

    val repoUrl = remember(workspace) { NativeStore.buildPublishedRepoRawUrl(context, workspace) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "仓库工程全套交付 · ${workspace.label}",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.Slate900,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(
                        0 to "repo.json",
                        1 to "plugins.json",
                        2 to "sources.json",
                        3 to ".kt + Gradle",
                        4 to "CS3 build.yml",
                        5 to "APK build-apk.yml",
                    ).forEach { (idx, lbl) ->
                        FilterChip(
                            selected = activeTab == idx,
                            onClick = { activeTab = idx },
                            label = { Text(lbl, fontSize = 10.5.sp) },
                        )
                    }
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (activeTab == 3) {
                    if (workspace.sites.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            workspace.sites.forEach { s ->
                                val active = s.id == selectedSite?.id
                                Surface(
                                    color = if (active) StreamForgeLightColors.Violet600 else StreamForgeLightColors.Slate100,
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.clickable { selectedSiteId = s.id },
                                ) {
                                    Text(
                                        text = s.name.ifBlank { s.host },
                                        fontSize = 10.sp,
                                        color = if (active) Color.White else StreamForgeLightColors.Slate700,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        listOf(
                            0 to "Provider.kt",
                            1 to "Plugin.kt",
                            2 to "模块 Gradle",
                            3 to "根 Gradle",
                            4 to "settings.gradle",
                        ).forEach { (idx, lbl) ->
                            FilterChip(
                                selected = ktSubView == idx,
                                onClick = { ktSubView = idx },
                                label = { Text(lbl, fontSize = 10.sp) },
                            )
                        }
                    }
                }
                Surface(
                    color = StreamForgeLightColors.Slate900,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(270.dp),
                ) {
                    Text(
                        text = previewBody,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.5.sp,
                        lineHeight = 13.5.sp,
                        color = Color(0xFFE2E8F0),
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                    )
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (repoUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = { onOpenQr(repoUrl, workspace.label) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("二维码", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                    }
                }
                OutlinedButton(
                    onClick = { onExportFullGradleZip(workspace) },
                    border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("整库 Gradle ZIP", fontSize = 11.sp, color = StreamForgeLightColors.Emerald700)
                }
                OutlinedButton(
                    onClick = { onSaveFile(fileName, previewBody) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("保存", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                }
                Button(
                    onClick = { onCopyCode(fileName, previewBody) },
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("复制", fontSize = 11.sp)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

// =============================================================================
// ITEM 3: Manual Sniffing & HTML/JSON/cURL Sandbox Extractor Lab Dialog
// =============================================================================

private class StreamForgePreviewBridge(
    private val onNavCallback: (String) -> Unit,
) {
    @JavascriptInterface
    fun onNavigate(nextUrl: String) {
        onNavCallback(nextUrl)
    }
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NativeManualExtractorLabDialog(
    workspaceId: String,
    useProxy: Boolean,
    onOpenInAppBrowser: (String) -> Unit,
    onWorkspaceUpdated: (NativeAppSnapshot, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var targetUrl by remember { mutableStateOf("") }
    var sourceText by remember { mutableStateOf("") }
    var viewMode by remember { mutableIntStateOf(0) } // 0=Editor, 1=Sandboxed WebView Preview
    var mobileProfile by remember { mutableStateOf(true) }
    var showHeadersBox by remember { mutableStateOf(false) }
    var customCookie by remember { mutableStateOf("") }
    var customUa by remember { mutableStateOf("") }
    var customReferer by remember { mutableStateOf("") }
    var requestProxy by remember { mutableStateOf(useProxy) }

    var busy by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val challengeHit = remember(sourceText) {
        sourceText.isNotBlank() && NativeManualExtractorLabEngine.isAntiBotChallengeHtml(sourceText)
    }
    val previewHtml = remember(sourceText, targetUrl, mobileProfile) {
        NativeManualExtractorLabEngine.buildSanitizedPreviewHtml(
            rawHtml = sourceText,
            baseUrl = targetUrl,
            mobileProfile = mobileProfile,
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
            } catch (_: Throwable) {}
            webViewRef = null
        }
    }

    fun triggerFetch(urlToLoad: String) {
        val u = urlToLoad.trim()
        if (u.isEmpty()) {
            statusBanner = false to "请输入要抓取源码的目标网站 URL"
            return
        }
        busy = true
        statusBanner = null
        scope.launch {
            val dummySite = NativeSiteItem(
                id = "lab-fetch",
                name = "LabFetch",
                baseUrl = u,
                host = try { java.net.URL(u).host } catch (_: Throwable) { "" },
                enabled = true,
                useProxy = requestProxy,
                ruleCount = 0,
                playableVerified = false,
                summaryLine = "",
                searchBlob = "",
                rawJson = org.json.JSONObject().apply {
                    if (customCookie.isNotBlank()) put("cookie", customCookie)
                    if (customUa.isNotBlank()) put("userAgent", customUa)
                    if (customReferer.isNotBlank()) put("referer", customReferer)
                },
            )
            val rep = withContext(Dispatchers.IO) {
                NativeKeystoreAndBrainEngine.fetchSiteHtmlForDebug(dummySite, u)
            }
            busy = false
            if (rep.ok && rep.html.isNotBlank()) {
                targetUrl = rep.finalUrl.ifBlank { u }
                sourceText = rep.html
                statusBanner = true to "已抓取源码 ${rep.html.length} 字符 (${rep.elapsedMs}ms · HTTP ${rep.statusCode})"
            } else {
                statusBanner = false to (rep.error.ifBlank { "抓取失败 (HTTP ${rep.statusCode})" })
            }
        }
    }

    val defaultMobileUa = remember {
        try {
            WebSettings.getDefaultUserAgent(context)
        } catch (_: Throwable) {
            ""
        }
    }
    val currentTriggerFetch by rememberUpdatedState(newValue = { clicked: String ->
        targetUrl = clicked
        triggerFetch(clicked)
    })

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "手工嗅探与规则调试实验台",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.Slate900,
                )
                Text(
                    text = "3 套示例固件 · cURL 自动解析 · Bookmarklet · 沙箱网页预览",
                    fontSize = 10.5.sp,
                    color = StreamForgeLightColors.Slate500,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Quick action chips (matching ExtractorWorkbench.tsx)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    NativeManualExtractorLabEngine.SAMPLE_FIXTURES.forEach { fix ->
                        OutlinedButton(
                            onClick = {
                                targetUrl = fix.url
                                sourceText = fix.html
                                statusBanner = true to "已载入示例「${fix.label}」，可直接点下方解析入库或切沙箱预览"
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text(fix.label.substringBefore(" ("), fontSize = 10.sp, color = StreamForgeLightColors.Blue700)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                            if (clip.isBlank()) {
                                statusBanner = false to "剪贴板为空"
                            } else {
                                val curl = NativeManualExtractorLabEngine.parseCurlCommand(clip)
                                if (curl != null) {
                                    targetUrl = curl.url
                                    if (curl.cookie.isNotBlank()) customCookie = curl.cookie
                                    if (curl.userAgent.isNotBlank()) customUa = curl.userAgent
                                    if (curl.referer.isNotBlank()) customReferer = curl.referer
                                    showHeadersBox = true
                                    sourceText = clip
                                    statusBanner = true to "已自动识别 cURL 参数并回填请求头，点击「抓取源码」或直接「解析并入库」"
                                } else {
                                    sourceText = clip
                                    statusBanner = true to "已从剪贴板粘贴 ${clip.length} 字符"
                                }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Text("粘贴剪贴板 / cURL", fontSize = 10.sp, color = StreamForgeLightColors.Violet700)
                    }
                    OutlinedButton(
                        onClick = {
                            uiCopyText(context, "Bookmarklet 书签脚本", NativeManualExtractorLabEngine.COPY_SOURCE_BOOKMARKLET)
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Text("复制 Bookmarklet", fontSize = 10.sp, color = StreamForgeLightColors.Emerald700)
                    }
                }

                // URL + Fetch row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = targetUrl,
                        onValueChange = { targetUrl = it },
                        label = { Text("目标站点 URL", fontSize = 10.5.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = !busy && targetUrl.isNotBlank(),
                        onClick = { triggerFetch(targetUrl) },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(42.dp),
                    ) {
                        Text(if (busy) "抓取中" else "抓取", fontSize = 11.sp)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = viewMode == 0,
                            onClick = { viewMode = 0 },
                            label = { Text("源码 (${sourceText.length})", fontSize = 10.sp) },
                        )
                        FilterChip(
                            selected = viewMode == 1,
                            onClick = { viewMode = 1 },
                            label = { Text("沙箱预览", fontSize = 10.sp) },
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (showHeadersBox) "收起Headers" else "请求头/Proxy",
                            fontSize = 10.5.sp,
                            color = StreamForgeLightColors.Blue700,
                            modifier = Modifier.clickable { showHeadersBox = !showHeadersBox },
                        )
                    }
                }

                if (showHeadersBox) {
                    OutlinedTextField(
                        value = customCookie,
                        onValueChange = { customCookie = it },
                        label = { Text("Cookie", fontSize = 10.sp) },
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = customReferer,
                            onValueChange = { customReferer = it },
                            label = { Text("Referer", fontSize = 10.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("代理", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate700)
                            Switch(checked = requestProxy, onCheckedChange = { requestProxy = it })
                        }
                    }
                    OutlinedTextField(
                        value = customUa,
                        onValueChange = { customUa = it },
                        label = { Text("User-Agent（可选）", fontSize = 10.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (challengeHit) {
                    Surface(
                        color = StreamForgeLightColors.Amber50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Amber200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "检测到 Cloudflare/F5 验证特征",
                                fontSize = 10.5.sp,
                                color = StreamForgeLightColors.Amber700,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "内置浏览器过验证 ›",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Blue700,
                                modifier = Modifier.clickable {
                                    if (targetUrl.isNotBlank()) onOpenInAppBrowser(targetUrl)
                                },
                            )
                        }
                    }
                }

                if (viewMode == 0) {
                    OutlinedTextField(
                        value = sourceText,
                        onValueChange = { sourceText = it },
                        label = { Text("粘贴 HTML / JSON API / cURL 命令", fontSize = 10.5.sp) },
                        minLines = 7,
                        maxLines = 12,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = mobileProfile,
                                onClick = { mobileProfile = true },
                                label = { Text("手机视口", fontSize = 10.sp) },
                            )
                            FilterChip(
                                selected = !mobileProfile,
                                onClick = { mobileProfile = false },
                                label = { Text("桌面视口", fontSize = 10.sp) },
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val wv = webViewRef
                                if (wv != null) {
                                    wv.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                                        val unquoted = try {
                                            org.json.JSONArray("[$raw]").optString(0, "")
                                        } catch (_: Throwable) {
                                            raw.orEmpty()
                                        }
                                        if (unquoted.isNotBlank()) {
                                            sourceText = unquoted
                                            viewMode = 0
                                            statusBanner = true to "已提取渲染后 DOM（${unquoted.length} 字符）"
                                        }
                                    }
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text("抓取当前 DOM", fontSize = 10.sp, color = StreamForgeLightColors.Emerald700)
                        }
                    }
                    Surface(
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.loadWithOverviewMode = true
                                    settings.useWideViewPort = true
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                            val clicked = request?.url?.toString().orEmpty()
                                            if (clicked.startsWith("http://", true) || clicked.startsWith("https://", true)) {
                                                currentTriggerFetch(clicked)
                                                return true
                                            }
                                            return true
                                        }
                                    }
                                    addJavascriptInterface(
                                        StreamForgePreviewBridge { clickedUrl ->
                                            post { currentTriggerFetch(clickedUrl) }
                                        },
                                        "StreamForgePreview",
                                    )
                                    webViewRef = this
                                    loadDataWithBaseURL(
                                        targetUrl.ifBlank { "https://example.org" },
                                        previewHtml,
                                        "text/html",
                                        "UTF-8",
                                        null,
                                    )
                                }
                            },
                            update = { wv ->
                                val wantUa = if (mobileProfile) {
                                    defaultMobileUa.ifBlank { null }
                                } else {
                                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0.0.0 Safari/537.36"
                                }
                                if (!wantUa.isNullOrBlank() && wv.settings.userAgentString != wantUa) {
                                    wv.settings.userAgentString = wantUa
                                }
                                if (wv.tag != previewHtml.hashCode()) {
                                    wv.tag = previewHtml.hashCode()
                                    wv.loadDataWithBaseURL(
                                        targetUrl.ifBlank { "https://example.org" },
                                        previewHtml,
                                        "text/html",
                                        "UTF-8",
                                        null,
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                val st = statusBanner
                if (st != null) {
                    Surface(
                        color = if (st.first) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Rose50,
                        border = BorderStroke(1.dp, if (st.first) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Rose200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = st.second,
                            fontSize = 10.5.sp,
                            color = if (st.first) StreamForgeLightColors.Emerald700 else StreamForgeLightColors.Rose700,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            val outcomeSnapshot = withContext(Dispatchers.IO) {
                                var latestSnap: NativeAppSnapshot? = null
                                var okCount = 0
                                for (fix in NativeManualExtractorLabEngine.SAMPLE_FIXTURES) {
                                    val r = NativeManualExtractorLabEngine.extractAndAddSiteFromContent(
                                        context = context,
                                        workspaceId = workspaceId,
                                        rawUrl = fix.url,
                                        rawContent = fix.html,
                                        useProxy = requestProxy,
                                    )
                                    if (r.ok && r.snapshot != null) {
                                        latestSnap = r.snapshot
                                        okCount++
                                    }
                                }
                                okCount to latestSnap
                            }
                            busy = false
                            val snap = outcomeSnapshot.second
                            if (snap != null) {
                                statusBanner = true to "已批量生成并入库 ${outcomeSnapshot.first} 个示例站点"
                                onWorkspaceUpdated(snap, "已入库 ${outcomeSnapshot.first} 个示例站点")
                            } else {
                                statusBanner = false to "批量入库示例失败"
                            }
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text("全入3示例", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate700)
                }
                Button(
                    enabled = !busy && sourceText.isNotBlank(),
                    onClick = {
                        busy = true
                        scope.launch {
                            val outcome = withContext(Dispatchers.IO) {
                                NativeManualExtractorLabEngine.extractAndAddSiteFromContent(
                                    context = context,
                                    workspaceId = workspaceId,
                                    rawUrl = targetUrl,
                                    rawContent = sourceText,
                                    customCookie = customCookie,
                                    customUa = customUa,
                                    customReferer = customReferer,
                                    useProxy = requestProxy,
                                )
                            }
                            busy = false
                            if (outcome.updatedSourceText != null) {
                                sourceText = outcome.updatedSourceText
                            }
                            if (outcome.ok && outcome.snapshot != null) {
                                val msg = "已提取「${outcome.siteName}」(${outcome.detectedCms} · ${outcome.strategy})"
                                statusBanner = true to msg
                                onWorkspaceUpdated(outcome.snapshot, msg)
                            } else {
                                statusBanner = false to outcome.error.ifBlank { "提取失败" }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text(if (busy) "提取中..." else "解析并入库", fontSize = 11.sp)
                }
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
// ITEM 4: In-Player Audio Boost & EQ + Multi-Track + Mirror/Zoom/Rotate + Screenshot + Bookmarks
// =============================================================================

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NativePlayerAudioVideoAndBookmarkSheet(
    player: ExoPlayer,
    videoKey: String,
    currentPositionMs: Long,
    boostPercent: Int,
    onBoostPercentChange: (Int) -> Unit,
    eqPreset: String,
    onEqPresetChange: (String) -> Unit,
    mirrorH: Boolean,
    onToggleMirrorH: () -> Unit,
    flipV: Boolean,
    onToggleFlipV: () -> Unit,
    rotateDeg: Int,
    onRotate90: () -> Unit,
    videoZoom: Float,
    onResetTransform: () -> Unit,
    onTakeScreenshot: () -> Unit,
    onSeekToMs: (Long) -> Unit,
    onToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var bookmarks by remember(videoKey) { mutableStateOf(NativeBookmarkAndScreenshotEngine.listBookmarks(context, videoKey)) }
    var bookmarkNote by remember { mutableStateOf("") }

    val currentTracks = player.currentTracks
    val audioGroups = currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.length > 0 }
    val textGroups = currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.length > 0 }
    val textDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)

    fun formatPos(ms: Long): String {
        val total = (max(0L, ms) / 1000L).toInt()
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "音画增强 · 截图 · 书签",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                FilledTonalButton(
                    onClick = {
                        onTakeScreenshot()
                        onDismiss()
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("截取当前画面", fontSize = 12.sp)
                }
            }

            // Video geometry transforms
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "画面变换（缩放 ${String.format(Locale.US, "%.1fx", videoZoom)} · 支持双指捏合）",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = mirrorH,
                        onClick = onToggleMirrorH,
                        label = { Text("左右镜像", fontSize = 11.sp) },
                    )
                    FilterChip(
                        selected = flipV,
                        onClick = onToggleFlipV,
                        label = { Text("上下翻转", fontSize = 11.sp) },
                    )
                    FilterChip(
                        selected = rotateDeg != 0,
                        onClick = onRotate90,
                        label = { Text("旋转 ${rotateDeg}°", fontSize = 11.sp) },
                    )
                    OutlinedButton(
                        onClick = onResetTransform,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text("重置画面", fontSize = 11.sp)
                    }
                }
            }

            HorizontalDivider()

            // Software Audio Gain (LoudnessEnhancer) & 5-Band EQ
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "软件音量增益：${boostPercent}%${if (boostPercent > 100) " (+${((boostPercent - 100) * 0.15f).roundToInt()}dB)" else " (原声)"}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Slider(
                    value = boostPercent.toFloat(),
                    onValueChange = { v -> onBoostPercentChange(v.roundToInt().coerceIn(100, 200)) },
                    valueRange = 100f..200f,
                )
                Text(
                    text = "5 段均衡器预设",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        "default" to "标准直通",
                        "vocal" to "人声清晰",
                        "cinema" to "影院重低音",
                        "night" to "夜间柔和",
                        "crisp" to "通透高音",
                    ).forEach { (id, lbl) ->
                        FilterChip(
                            selected = eqPreset == id,
                            onClick = {
                                onEqPresetChange(id)
                                onToast("均衡器：$lbl")
                            },
                            label = { Text(lbl, fontSize = 11.sp) },
                        )
                    }
                }
            }

            // Embedded Audio & Subtitle Tracks
            if (audioGroups.isNotEmpty() || textGroups.isNotEmpty()) {
                HorizontalDivider()
            }
            if (audioGroups.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "多音轨切换",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        var n = 0
                        audioGroups.forEach { grp ->
                            for (i in 0 until grp.length) {
                                n++
                                val fmt = grp.getTrackFormat(i)
                                val lbl = fmt.label?.takeIf { it.isNotBlank() }
                                    ?: fmt.language?.takeIf { it.isNotBlank() }
                                    ?: "音轨 $n"
                                val selected = grp.isTrackSelected(i)
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        try {
                                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                                                .setOverrideForType(TrackSelectionOverride(grp.mediaTrackGroup, i))
                                                .build()
                                            onToast("已切换音轨：$lbl")
                                        } catch (_: Throwable) {}
                                    },
                                    label = { Text(lbl, fontSize = 11.sp) },
                                )
                            }
                        }
                    }
                }
            }
            if (textGroups.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "内嵌字幕轨",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = textDisabled,
                            onClick = {
                                try {
                                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                        .build()
                                    onToast("已关闭内嵌字幕")
                                } catch (_: Throwable) {}
                            },
                            label = { Text("关闭", fontSize = 11.sp) },
                        )
                        var n = 0
                        textGroups.forEach { grp ->
                            for (i in 0 until grp.length) {
                                n++
                                val fmt = grp.getTrackFormat(i)
                                val lbl = fmt.label?.takeIf { it.isNotBlank() }
                                    ?: fmt.language?.takeIf { it.isNotBlank() }
                                    ?: "字幕 $n"
                                FilterChip(
                                    selected = !textDisabled && grp.isTrackSelected(i),
                                    onClick = {
                                        try {
                                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                                .setOverrideForType(TrackSelectionOverride(grp.mediaTrackGroup, i))
                                                .build()
                                            onToast("已切换字幕：$lbl")
                                        } catch (_: Throwable) {}
                                    },
                                    label = { Text(lbl, fontSize = 11.sp) },
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            // Timestamp Bookmarks
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "时间戳书签 (${bookmarks.size})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = bookmarkNote,
                        onValueChange = { bookmarkNote = it },
                        label = { Text("书签备注（当前 ${formatPos(currentPositionMs)}）", fontSize = 10.5.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            bookmarks = NativeBookmarkAndScreenshotEngine.addBookmark(
                                context = context,
                                videoKey = videoKey,
                                positionMs = currentPositionMs,
                                label = bookmarkNote,
                            )
                            bookmarkNote = ""
                            onToast("已记录书签 ${formatPos(currentPositionMs)}")
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(42.dp),
                    ) {
                        Text("打标", fontSize = 12.sp)
                    }
                }
                if (bookmarks.isEmpty()) {
                    Text(
                        text = "暂无时间戳书签，可在精彩桥段或学习台词处一键记录位置。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    bookmarks.forEach { bm ->
                        Surface(
                            color = StreamForgeColors.SurfaceElevated,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSeekToMs(bm.positionMs)
                                    onToast("跳转至书签 ${formatPos(bm.positionMs)}")
                                    onDismiss()
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = formatPos(bm.positionMs),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = StreamForgeColors.ReadyGreen,
                                    )
                                    Text(
                                        text = bm.label,
                                        fontSize = 12.sp,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = "删除",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.clickable {
                                        bookmarks = NativeBookmarkAndScreenshotEngine.removeBookmark(context, videoKey, bm.id)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}
