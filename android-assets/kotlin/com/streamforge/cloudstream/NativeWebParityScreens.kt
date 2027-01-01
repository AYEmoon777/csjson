package com.streamforge.cloudstream

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max

/**
 * Faithful Jetpack Compose redraw of Web `AndroidImportGuide.tsx` GitHub 8-digit Device Flow
 * authorization card (8 digit boxes, 1-tap clean copy + prefilled browser jump, auto-polling,
 * collapsible PAT fallback, and unified session sync with Cloud Sync & Repo Publish).
 */
@Composable
internal fun NativeGitHubDeviceAuthCard(
    useProxy: Boolean,
    authTick: Int,
    onAuthStateChanged: () -> Unit,
    reauthTriggerTick: Int = 0,
    invalidatedTick: Int = 0,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val saved = remember(authTick) { NativeGitHubDirectPublisherEngine.loadSavedSession(context) }
    var clientId by remember(authTick) { mutableStateOf(saved["clientId"].orEmpty()) }
    var showClientIdEditor by remember(authTick) { mutableStateOf(saved["clientId"].orEmpty().isBlank()) }
    var tokenInput by remember { mutableStateOf("") }
    var showPatFallback by remember { mutableStateOf(false) }
    var showTokenPlain by remember { mutableStateOf(false) }

    var verifiedUser by remember(authTick) {
        val login = saved["userLogin"].orEmpty()
        val tok = saved["token"].orEmpty()
        mutableStateOf(
            if (tok.isNotBlank() && login.isNotBlank()) {
                NativeGitHubUser(login, saved["userName"].orEmpty(), "", "https://github.com/$login")
            } else {
                null
            }
        )
    }
    var tokenInvalidated by remember(authTick) { mutableStateOf(false) }
    var tokenKindLabel by remember(authTick) {
        val tok = saved["token"].orEmpty()
        mutableStateOf(if (tok.isNotBlank()) NativeGitHubDirectPublisherEngine.formatTokenKindLabel(context, tok) else "")
    }

    var authBusy by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    var deviceSession by remember { mutableStateOf<NativeDeviceFlowStart?>(null) }
    var devicePollMsg by remember { mutableStateOf<String?>(null) }
    var deviceRemainingSec by remember { mutableIntStateOf(0) }
    var deviceIntervalSec by remember { mutableIntStateOf(5) }
    var copiedCleanCode by remember { mutableStateOf(false) }

    fun persistAuthorizedSession(
        accessToken: String,
        refreshToken: String,
        expiresInSec: Int,
        user: NativeGitHubUser,
        clearExpiryAndRefresh: Boolean = false,
    ) {
        val cleanClient = clientId.trim()
        NativeGitHubDirectPublisherEngine.saveSession(
            context = context,
            clientId = cleanClient.takeIf { it.isNotEmpty() },
            token = accessToken,
            refreshToken = refreshToken.takeIf { it.isNotEmpty() },
            expiresInSec = expiresInSec,
            userLogin = user.login,
            userName = user.name,
            clearExpiryAndRefresh = clearExpiryAndRefresh,
        )
        val existingSync = NativeStore.getGitHubSyncConfig(context)
        val defaultSlug = existingSync.repoSlug.ifBlank { "${user.login}/cloudstream-forge-cloud-sync" }
        NativeStore.saveGitHubSyncConfig(
            context = context,
            rawToken = accessToken,
            rawRepoSlug = defaultSlug,
            rawBranch = existingSync.branch.ifBlank { "main" },
        )
    }

    fun openExternalUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(context, "无法拉起系统浏览器，请手动访问 $url", Toast.LENGTH_LONG).show()
        }
    }

    fun startDeviceFlowAction() {
        val cleanId = clientId.trim()
        if (cleanId.isEmpty()) {
            showClientIdEditor = true
            showPatFallback = true
            authError = "请先填写 GitHub OAuth App Client ID（例如 Ov23...）以获取 8 位授权码，或直接点击「一键去 GitHub 生成 PAT 令牌」。"
            Toast.makeText(context, "未配置 Client ID，可填写后获取 8 位码或直接生成 PAT", Toast.LENGTH_SHORT).show()
            return
        }
        if (authBusy) return
        authBusy = true
        authError = null
        copiedCleanCode = false
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                NativeGitHubDirectPublisherEngine.saveSession(context, clientId = cleanId)
                NativeGitHubDirectPublisherEngine.startGitHubDeviceFlow(cleanId, useProxy)
            }
            authBusy = false
            res.onSuccess { sess ->
                verifiedUser = null
                deviceSession = sess
                devicePollMsg = "已生成 8 位授权码，请点击「打开 GitHub 自动填码」完成确认"
                copyPlainText(context, "8位授权码", sess.cleanCode)
                copiedCleanCode = true
            }.onFailure { err ->
                authError = err.message ?: "获取 8 位授权码失败"
            }
        }
    }

    // Quietly refresh expiring OAuth token & verify token validity (never wipe session on transient network error)
    LaunchedEffect(authTick) {
        val existingTok = saved["token"].orEmpty()
        if (existingTok.isBlank()) {
            tokenInvalidated = false
            tokenKindLabel = ""
            return@LaunchedEffect
        }
        val activeTok = withContext(Dispatchers.IO) {
            NativeGitHubDirectPublisherEngine.ensureFreshSessionToken(context, existingTok, useProxy, forceRefresh = false)
        }
        val res = withContext(Dispatchers.IO) {
            NativeGitHubDirectPublisherEngine.verifyGitHubToken(activeTok, useProxy)
        }
        res.onSuccess { user ->
            verifiedUser = user
            tokenInvalidated = false
            if (authError?.contains("401") == true || authError?.contains("失效") == true) {
                authError = null
            }
            withContext(Dispatchers.IO) {
                NativeGitHubDirectPublisherEngine.saveSession(
                    context = context,
                    userLogin = user.login,
                    userName = user.name,
                )
            }
            tokenKindLabel = NativeGitHubDirectPublisherEngine.formatTokenKindLabel(context, activeTok)
        }.onFailure { err ->
            val msg = err.message.orEmpty()
            if (msg.contains("401") || msg.contains("无效") || msg.contains("过期")) {
                var recovered = false
                if (withContext(Dispatchers.IO) { NativeGitHubDirectPublisherEngine.hasRefreshCredentials(context, activeTok) }) {
                    val refreshedTok = withContext(Dispatchers.IO) {
                        NativeGitHubDirectPublisherEngine.ensureFreshSessionToken(context, activeTok, useProxy, forceRefresh = true)
                    }
                    if (refreshedTok.isNotBlank() && refreshedTok != activeTok) {
                        val retryRes = withContext(Dispatchers.IO) {
                            NativeGitHubDirectPublisherEngine.verifyGitHubToken(refreshedTok, useProxy)
                        }
                        retryRes.onSuccess { u ->
                            verifiedUser = u
                            tokenInvalidated = false
                            authError = null
                            tokenKindLabel = NativeGitHubDirectPublisherEngine.formatTokenKindLabel(context, refreshedTok)
                            onAuthStateChanged()
                            recovered = true
                        }
                    }
                }
                if (!recovered) {
                    verifiedUser = null
                    tokenInvalidated = true
                    showPatFallback = true
                    tokenKindLabel = ""
                    authError = "当前 GitHub 登录令牌已失效 (HTTP 401)。请直接点击下方「获取 8 位授权码登录」，或一键生成并粘贴新的 PAT 令牌。"
                }
            }
        }
    }

    // Immediate invalidation signal from Cloud Sync V2 when it hits HTTP 401
    LaunchedEffect(invalidatedTick) {
        if (invalidatedTick <= 0) return@LaunchedEffect
        verifiedUser = null
        tokenInvalidated = true
        showPatFallback = true
        tokenKindLabel = ""
        authError = "云同步检测到当前 GitHub 令牌已失效 (HTTP 401)。请重新获取 8 位授权码登录，或一键生成 PAT 令牌替换。"
    }

    // One-tap jump from Cloud Sync V2 card: immediately generate fresh 8-digit code when clientId exists
    LaunchedEffect(reauthTriggerTick) {
        if (reauthTriggerTick <= 0) return@LaunchedEffect
        verifiedUser = null
        authError = null
        startDeviceFlowAction()
    }

    // Live 8-digit Device Flow countdown & auto-poll loop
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
                        verifiedUser = res.user
                        tokenInvalidated = false
                        deviceSession = null
                        devicePollMsg = null
                        authError = null
                        withContext(Dispatchers.IO) {
                            persistAuthorizedSession(
                                accessToken = res.accessToken,
                                refreshToken = res.refreshToken,
                                expiresInSec = res.expiresInSec,
                                user = res.user,
                                clearExpiryAndRefresh = false,
                            )
                        }
                        tokenKindLabel = NativeGitHubDirectPublisherEngine.formatTokenKindLabel(context, res.accessToken)
                        onAuthStateChanged()
                        Toast.makeText(context, "GitHub 授权登录成功：@${res.user.login}", Toast.LENGTH_SHORT).show()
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

    Surface(
        color = StreamForgeLightColors.White,
        border = BorderStroke(
            1.dp,
            when {
                verifiedUser != null -> StreamForgeLightColors.Emerald200
                tokenInvalidated -> StreamForgeLightColors.Rose200
                else -> StreamForgeLightColors.Blue200
            },
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = when {
                            verifiedUser != null -> StreamForgeIcons.CheckCircle
                            tokenInvalidated -> StreamForgeIcons.AlertTriangle
                            else -> StreamForgeIcons.Globe
                        },
                        contentDescription = null,
                        tint = when {
                            verifiedUser != null -> StreamForgeLightColors.Emerald600
                            tokenInvalidated -> StreamForgeLightColors.Rose600
                            else -> StreamForgeLightColors.Blue600
                        },
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "GitHub 账号授权",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = StreamForgeLightColors.Slate900,
                    )
                    SmallTag(
                        text = when {
                            verifiedUser != null -> "已连接"
                            tokenInvalidated -> "已失效需重登"
                            else -> "8 位码免密"
                        },
                        bg = when {
                            verifiedUser != null -> StreamForgeLightColors.Emerald50
                            tokenInvalidated -> StreamForgeLightColors.Rose50
                            else -> StreamForgeLightColors.Blue50
                        },
                        fg = when {
                            verifiedUser != null -> StreamForgeLightColors.Emerald700
                            tokenInvalidated -> StreamForgeLightColors.Rose700
                            else -> StreamForgeLightColors.Blue700
                        },
                        border = when {
                            verifiedUser != null -> StreamForgeLightColors.Emerald200
                            tokenInvalidated -> StreamForgeLightColors.Rose200
                            else -> StreamForgeLightColors.Blue200
                        },
                    )
                }
                if (verifiedUser != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "重新授权",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Blue700,
                            modifier = Modifier.clickable {
                                startDeviceFlowAction()
                            },
                        )
                        Text(
                            text = "断开登录",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Rose600,
                            modifier = Modifier.clickable {
                                verifiedUser = null
                                tokenInvalidated = false
                                tokenKindLabel = ""
                                deviceSession = null
                                devicePollMsg = null
                                authError = null
                                NativeStore.clearGitHubToken(context)
                                onAuthStateChanged()
                                Toast.makeText(context, "已断开 GitHub 登录", Toast.LENGTH_SHORT).show()
                            },
                        )
                    }
                }
            }

            val user = verifiedUser
            if (user != null) {
                Surface(
                    color = StreamForgeLightColors.Emerald50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                    shape = RoundedCornerShape(9.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                            Text(
                                text = "@${user.login}" + if (user.name.isNotBlank() && user.name != user.login) " (${user.name})" else "",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Emerald700,
                            )
                            if (tokenKindLabel.isNotBlank()) {
                                Text(
                                    text = tokenKindLabel,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = StreamForgeLightColors.Emerald700,
                                )
                            }
                            Text(
                                text = "已自动同步至云同步与插件源仓发布，点击下方卡片即可一键推送/拉取。",
                                fontSize = 10.5.sp,
                                color = StreamForgeLightColors.Slate600,
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = "与 Web 版一致的 GitHub 8 位设备授权码登录：获取 8 位码后一键复制并跳转 GitHub 确认，即可免密开启云同步与插件仓发布。",
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = StreamForgeLightColors.Slate600,
                )

                val quickDevice = deviceSession
                val hasClientIdNow = clientId.trim().isNotEmpty()
                val quickWay1Href = when {
                    quickDevice != null -> quickDevice.prefillUri
                    hasClientIdNow -> NativeGitHubDirectPublisherEngine.DEVICE_VERIFY_URL
                    else -> NativeGitHubDirectPublisherEngine.OAUTH_APPS_URL
                }
                val quickWay1Label = when {
                    quickDevice != null -> "方式 1：打开 GitHub 填码授权"
                    hasClientIdNow -> "方式 1：一键获取 8 位授权码"
                    else -> "方式 1：去 GitHub 获取 Client ID"
                }
                Surface(
                    color = StreamForgeLightColors.Slate50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                    shape = RoundedCornerShape(9.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(9.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "一键跳转（授权完成后自动隐藏）",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = StreamForgeLightColors.Slate700,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    when {
                                        quickDevice != null -> {
                                            copyPlainText(context, "8位授权码", quickDevice.cleanCode)
                                            copiedCleanCode = true
                                            openExternalUrl(quickWay1Href)
                                        }
                                        hasClientIdNow -> {
                                            startDeviceFlowAction()
                                        }
                                        else -> {
                                            openExternalUrl(quickWay1Href)
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                colors = ButtonDefaults.outlinedButtonColors(containerColor = StreamForgeLightColors.Blue50),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp),
                            ) {
                                Text(
                                    text = quickWay1Label,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = StreamForgeLightColors.Blue700,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Spacer(Modifier.width(3.dp))
                                Icon(StreamForgeIcons.ExternalLink, contentDescription = null, tint = StreamForgeLightColors.Blue700, modifier = Modifier.size(12.dp))
                            }
                            OutlinedButton(
                                onClick = {
                                    showPatFallback = true
                                    openExternalUrl(NativeGitHubDirectPublisherEngine.CREATE_TOKEN_URL)
                                },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                colors = ButtonDefaults.outlinedButtonColors(containerColor = StreamForgeLightColors.White),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp),
                            ) {
                                Text(
                                    text = "方式 2：一键去 GitHub 生成 PAT 令牌",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = StreamForgeLightColors.Slate800,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Spacer(Modifier.width(3.dp))
                                Icon(StreamForgeIcons.ExternalLink, contentDescription = null, tint = StreamForgeLightColors.Slate700, modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                }

                val activeDevice = deviceSession
                if (activeDevice != null) {
                    val clean8 = activeDevice.cleanCode
                    val firstHalf = clean8.take(4)
                    val secondHalf = if (clean8.length > 4) clean8.substring(4) else ""
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "8 位授权码 · 剩余 ${deviceRemainingSec}s",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Blue700,
                                )
                                Text(
                                    text = "取消",
                                    fontSize = 11.5.sp,
                                    color = StreamForgeLightColors.Slate500,
                                    modifier = Modifier.clickable {
                                        deviceSession = null
                                        devicePollMsg = null
                                    },
                                )
                            }

                            // 8 crisp individual dark digit boxes matching Web AndroidImportGuide.tsx
                            Surface(
                                color = Color(0xFF0F172A),
                                shape = RoundedCornerShape(9.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    firstHalf.forEach { ch ->
                                        Surface(
                                            color = Color(0xFF1E293B),
                                            border = BorderStroke(1.dp, Color(0xFF334155)),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier
                                                .padding(horizontal = 2.dp)
                                                .size(width = 28.dp, height = 34.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = ch.toString(),
                                                    fontSize = 17.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = Color.White,
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = "-",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF94A3B8),
                                        modifier = Modifier.padding(horizontal = 4.dp),
                                    )
                                    secondHalf.forEach { ch ->
                                        Surface(
                                            color = Color(0xFF1E293B),
                                            border = BorderStroke(1.dp, Color(0xFF334155)),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier
                                                .padding(horizontal = 2.dp)
                                                .size(width = 28.dp, height = 34.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = ch.toString(),
                                                    fontSize = 17.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = Color.White,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        copyPlainText(context, "8位授权码", clean8)
                                        copiedCleanCode = true
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(38.dp),
                                ) {
                                    Icon(
                                        imageVector = if (copiedCleanCode) StreamForgeIcons.Check else StreamForgeIcons.Copy,
                                        contentDescription = null,
                                        tint = if (copiedCleanCode) StreamForgeLightColors.Emerald600 else StreamForgeLightColors.Slate700,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = if (copiedCleanCode) "已复制" else "复制纯 8 位码",
                                        fontSize = 11.5.sp,
                                        color = StreamForgeLightColors.Slate800,
                                        maxLines = 1,
                                    )
                                }
                                Button(
                                    onClick = {
                                        copyPlainText(context, "8位授权码", clean8)
                                        copiedCleanCode = true
                                        Toast.makeText(
                                            context,
                                            "已复制 $clean8，正在打开 GitHub 自动填码授权页...",
                                            Toast.LENGTH_LONG,
                                        ).show()
                                        openExternalUrl(activeDevice.prefillUri)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier
                                        .weight(1.35f)
                                        .height(38.dp),
                                ) {
                                    Text("打开 GitHub 自动填码", fontSize = 11.5.sp, maxLines = 1)
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        imageVector = StreamForgeIcons.ExternalLink,
                                        contentDescription = null,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }

                            Text(
                                text = "已按无横线纯 8 位格式（$clean8）复制，点击蓝色按钮会尽量自动带入。若 GitHub 需要手动粘贴，请长按第 1 个方框点「粘贴」。",
                                fontSize = 10.5.sp,
                                lineHeight = 15.sp,
                                color = StreamForgeLightColors.Slate500,
                            )

                            if (!devicePollMsg.isNullOrBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        color = StreamForgeLightColors.Blue600,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = devicePollMsg.orEmpty(),
                                        fontSize = 11.sp,
                                        color = StreamForgeLightColors.Blue700,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    if (showClientIdEditor || clientId.isBlank()) {
                        OutlinedTextField(
                            value = clientId,
                            onValueChange = { clientId = it; authError = null },
                            label = { Text("GitHub OAuth App Client ID（例如 Ov23...，非 Secret）", fontSize = 10.5.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            enabled = !authBusy,
                            onClick = { startDeviceFlowAction() },
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.height(40.dp),
                        ) {
                            if (authBusy) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = Color.White,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("获取授权码中...", fontSize = 12.sp)
                            } else {
                                Text("获取 8 位授权码登录", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (!showClientIdEditor && clientId.isNotBlank()) {
                            TextButton(
                                onClick = { showClientIdEditor = true },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) {
                                Text("更换 Client ID", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate600)
                            }
                        }
                    }
                }

                if (!authError.isNullOrBlank()) {
                    Surface(
                        color = StreamForgeLightColors.Rose50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Rose200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = authError.orEmpty(),
                            fontSize = 11.sp,
                            color = StreamForgeLightColors.Rose600,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                        )
                    }
                }

                HorizontalDivider(color = StreamForgeLightColors.Slate100)

                // Collapsible PAT fallback matching Web AndroidImportGuide.tsx
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showPatFallback = !showPatFallback }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = if (showPatFallback) StreamForgeIcons.ChevronDown else StreamForgeIcons.ChevronRight,
                        contentDescription = null,
                        tint = StreamForgeLightColors.Slate500,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "备用方式：粘贴个人访问令牌 PAT（ghp_ / github_pat_）",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = StreamForgeLightColors.Slate600,
                    )
                }

                if (showPatFallback) {
                    val patHint = remember(tokenInput) {
                        NativeGitHubDirectPublisherEngine.getTokenFormatHint(tokenInput)
                    }
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            OutlinedButton(
                                onClick = { openExternalUrl(NativeGitHubDirectPublisherEngine.CREATE_TOKEN_URL) },
                                shape = RoundedCornerShape(7.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Text("去 GitHub 生成令牌（预选 repo + workflow）", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                                Spacer(Modifier.width(4.dp))
                                Icon(StreamForgeIcons.ExternalLink, contentDescription = null, tint = StreamForgeLightColors.Blue700, modifier = Modifier.size(12.dp))
                            }
                            OutlinedTextField(
                                value = tokenInput,
                                onValueChange = { tokenInput = it; authError = null },
                                label = { Text("粘贴 ghp_ 或 github_pat_ 令牌", fontSize = 10.5.sp) },
                                visualTransformation = if (showTokenPlain) VisualTransformation.None else PasswordVisualTransformation(),
                                singleLine = true,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (!patHint.isNullOrBlank()) {
                                Text(
                                    text = patHint,
                                    fontSize = 10.5.sp,
                                    color = StreamForgeLightColors.Amber700,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (showTokenPlain) "隐藏令牌" else "显示明文",
                                    fontSize = 11.sp,
                                    color = StreamForgeLightColors.Slate500,
                                    modifier = Modifier.clickable { showTokenPlain = !showTokenPlain },
                                )
                                Button(
                                    enabled = !authBusy && tokenInput.isNotBlank(),
                                    onClick = {
                                        val cleanTok = NativeGitHubDirectPublisherEngine.normalizeGitHubToken(tokenInput)
                                        authBusy = true
                                        authError = null
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                NativeGitHubDirectPublisherEngine.verifyGitHubToken(cleanTok, useProxy)
                                            }
                                            authBusy = false
                                            res.onSuccess { u ->
                                                verifiedUser = u
                                                tokenInvalidated = false
                                                tokenInput = ""
                                                withContext(Dispatchers.IO) {
                                                    persistAuthorizedSession(
                                                        accessToken = cleanTok,
                                                        refreshToken = "",
                                                        expiresInSec = 0,
                                                        user = u,
                                                        clearExpiryAndRefresh = true,
                                                    )
                                                }
                                                tokenKindLabel = NativeGitHubDirectPublisherEngine.formatTokenKindLabel(context, cleanTok)
                                                onAuthStateChanged()
                                                Toast.makeText(context, "GitHub 令牌验证成功：@${u.login}", Toast.LENGTH_SHORT).show()
                                            }.onFailure { err ->
                                                authError = err.message ?: "令牌验证失败"
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Slate900),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Text("验证并连接", fontSize = 11.5.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Faithful Jetpack Compose redraw of Web `ExtractorWorkbench.tsx`:
 * Clean sequential workflow:
 * 1) Workspace switcher bar -> 2) Site extraction input -> 3) Site selector cards (with real URLs)
 * -> 4) Active site directory sniffing & inline search -> 5) Inline search results & episodes -> 6) Docked YouTube player.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NativeWebParityExtractorScreen(
    snapshot: NativeAppSnapshot,
    playlistSummaryMap: Map<String, Pair<Int, Int>>,
    prefilledQuickUrl: Pair<Long, String>?,
    onConsumePrefilledUrl: () -> Unit,
    isProbingUrl: Boolean,
    onResumeHistory: (NativeWatchHistoryItem) -> Unit,
    onOpenHistoryPlayPage: (NativeWatchHistoryItem) -> Unit = {},
    onPlayNextHistoryEpisode: (NativeWatchHistoryItem) -> Unit,
    onSelectWorkspace: (String) -> Unit,
    onOpenBrowser: (String) -> Unit,
    onPlayDirectUrl: (String) -> Unit,
    onPlayVodEpisode: (item: NativeVodSearchItem, episode: NativeVodEpisode, lineEpisodes: List<NativeVodEpisode>, epIndex: Int, useProxy: Boolean) -> Unit,
    onOpenVodDetail: (item: NativeVodSearchItem, useProxy: Boolean) -> Unit,
    onSearchVodModal: (NativeSiteItem) -> Unit,
    onOpenAggregateSearch: () -> Unit,
    onOpenImportSources: () -> Unit,
    onOpenBatchProbe: () -> Unit,
    onOpenVerifyQueue: () -> Unit,
    onOpenAutoPipeline: (String) -> Unit,
    onOpenManualLab: () -> Unit,
    onOpenDeepDebug: (String, NativeSiteItem) -> Unit,
    onEnableAllSites: (String) -> Unit,
    onRequestPruneDisabled: () -> Unit,
    onProbeUrl: (String) -> Unit,
    onOpenAsrPanel: () -> Unit,
    onOpenRestore: () -> Unit,
    onOpenRepoTab: () -> Unit,
    onAddWorkspace: () -> Unit,
    onAddSite: () -> Unit,
    onManageSite: (String, NativeSiteItem) -> Unit,
    onToggleSiteProxy: (String, String) -> Unit,
    onSnapshotMutated: (NativeAppSnapshot) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var quickUrl by remember { mutableStateOf("") }
    LaunchedEffect(prefilledQuickUrl?.first) {
        val incoming = prefilledQuickUrl ?: return@LaunchedEffect
        quickUrl = incoming.second
        onConsumePrefilledUrl()
    }
    val isQuickUrlDirectMedia = remember(quickUrl) { NativeStore.isDirectMediaUrl(quickUrl) }

    var siteQuery by remember { mutableStateOf("") }
    var siteFilter by remember { mutableIntStateOf(0) } // 0=all, 1=verified, 2=proxy, 3=disabled, 4=cms
    var selectedSiteId by remember { mutableStateOf("") }

    // Inline Directory Sniff + Search Workbench state (mirrors Web ExtractorWorkbench.tsx)
    var searchKeyword by remember { mutableStateOf("") }
    var isSniffingDir by remember { mutableStateOf(false) }
    var sniffStatusMsg by remember { mutableStateOf<String?>(null) }
    var sniffTone by remember { mutableStateOf("idle") } // "idle" | "loading" | "ok" | "warn" | "error"
    var sniffNeedsAuth by remember { mutableStateOf(false) }
    var sniffCandidates by remember { mutableStateOf<List<NativeSearchDirCandidate>>(emptyList()) }
    var isSearchingInline by remember { mutableStateOf(false) }
    var inlineSearchStatus by remember { mutableStateOf<String?>(null) }
    var inlineSearchResults by remember { mutableStateOf<List<NativeVodSearchItem>>(emptyList()) }
    var inlineSearchMode by remember { mutableStateOf("site") } // "site" | "all"
    var expandedResultKey by remember { mutableStateOf<String?>(null) }

    val quickResumeItem = remember(snapshot.watchHistory) {
        snapshot.watchHistory.firstOrNull { !it.completed && it.streamUrl.isNotBlank() }
            ?: snapshot.watchHistory.firstOrNull { it.streamUrl.isNotBlank() }
    }

    val activeWs = snapshot.activeWorkspace
    val allSites = activeWs?.sites ?: emptyList()

    // Keep selectedSite synced with active workspace
    val selectedSite = remember(allSites, selectedSiteId) {
        allSites.firstOrNull { it.id == selectedSiteId }
            ?: allSites.firstOrNull { it.enabled && it.baseUrl.isNotBlank() }
            ?: allSites.firstOrNull()
    }

    LaunchedEffect(activeWs?.id, allSites.size) {
        if (selectedSite != null && selectedSite.id != selectedSiteId) {
            selectedSiteId = selectedSite.id
        }
    }

    val filteredSites by remember(allSites, siteQuery, siteFilter) {
        derivedStateOf {
            val q = siteQuery.trim().lowercase(Locale.US)
            if (q.isEmpty() && siteFilter == 0) {
                allSites
            } else {
                allSites.filter { site ->
                    val filterOk = when (siteFilter) {
                        1 -> site.playableVerified
                        2 -> site.useProxy
                        3 -> !site.enabled
                        4 -> site.cmsApiUrl.isNotBlank()
                        else -> true
                    }
                    if (!filterOk) return@filter false
                    q.isEmpty() || site.searchBlob.contains(q)
                }
            }
        }
    }

    fun runInlineSniffDirectory(site: NativeSiteItem) {
        if (isSniffingDir || site.baseUrl.isBlank()) {
            if (site.baseUrl.isBlank()) {
                Toast.makeText(context, "该站点缺少网址，请先点「规则」补全地址", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val wsId = activeWs?.id ?: return
        val useProxy = site.useProxy || snapshot.proxyConfig.enabled
        val rawKw = searchKeyword.trim()
        isSniffingDir = true
        sniffTone = "loading"
        sniffNeedsAuth = false
        sniffCandidates = emptyList()
        sniffStatusMsg = "正在并发嗅探 ${site.name} 首页表单、脚本与 CMS 接口..."
        scope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    NativeStore.sniffSearchDirectories(
                        siteName = site.name,
                        rawBaseUrl = site.baseUrl,
                        keyword = rawKw,
                        useProxy = useProxy,
                        cachedCmsApiUrl = site.cmsApiUrl,
                        customSearchTemplate = site.searchUrlTemplate,
                        homePageUrl = site.homePageUrl,
                        searchTemplateLocked = site.searchTemplateLocked,
                        maxItems = 18,
                    )
                }
                sniffCandidates = res.candidates
                sniffNeedsAuth = res.needsBrowserAuth
                val discoveredPlayable = res.items.any { item ->
                    item.playLines.any { line -> line.hasDirectStream }
                }
                if (res.ok && (res.bestCmsApiUrl.isNotBlank() || res.bestSearchTemplate.isNotBlank() || res.items.isNotEmpty())) {
                    val updated = withContext(Dispatchers.IO) {
                        NativeStore.saveSiteSniffResult(
                            context = context,
                            workspaceId = wsId,
                            siteId = site.id,
                            cmsApiUrl = res.bestCmsApiUrl,
                            searchUrlTemplate = res.bestSearchTemplate,
                            playableVerified = discoveredPlayable,
                        )
                    }
                    onSnapshotMutated(updated)
                    val savedWhat = when {
                        res.bestCmsApiUrl.isNotBlank() -> "CMS 接口已保存"
                        res.bestSearchTemplate.isNotBlank() -> "搜索目录模板已保存"
                        else -> "目录已验证"
                    }
                    sniffTone = "ok"
                    sniffStatusMsg = "嗅探成功：${res.message} · $savedWhat"
                    if (res.items.isNotEmpty()) {
                        inlineSearchResults = res.items
                        inlineSearchStatus = "${site.name} · ${res.message}"
                    }
                } else {
                    sniffTone = if (res.needsBrowserAuth || res.homepageReachable) "warn" else "error"
                    sniffStatusMsg = res.message
                }
            } finally {
                isSniffingDir = false
            }
        }
    }

    fun applySniffedCandidate(site: NativeSiteItem, cand: NativeSearchDirCandidate) {
        val wsId = activeWs?.id ?: return
        val isCms = cand.kind == "cms" || cand.engineTag == "CMS" || cand.engineTag == "XML"
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                NativeStore.saveSiteSniffResult(
                    context = context,
                    workspaceId = wsId,
                    siteId = site.id,
                    cmsApiUrl = if (isCms) cand.template else "",
                    searchUrlTemplate = if (isCms) "" else cand.template,
                    playableVerified = false,
                )
            }
            onSnapshotMutated(updated)
            sniffTone = "ok"
            sniffStatusMsg = "已切换目录：${cand.label.ifBlank { cand.engineTag }} · ${cand.template}"
            Toast.makeText(context, "已保存选中的搜索目录", Toast.LENGTH_SHORT).show()
        }
    }

    fun runInlineSearch(mode: String) {
        val kw = searchKeyword.trim()
        if (kw.isEmpty()) {
            Toast.makeText(context, "请输入要搜索的片名或关键词", Toast.LENGTH_SHORT).show()
            return
        }
        val ws = activeWs ?: return
        inlineSearchMode = mode
        isSearchingInline = true
        expandedResultKey = null
        if (mode == "all") {
            inlineSearchStatus = "正在全站聚合搜索「$kw」..."
            scope.launch {
                try {
                    val agg = withContext(Dispatchers.IO) {
                        NativeStore.searchVodAcrossSites(ws.sites, kw, snapshot.proxyConfig.enabled)
                    }
                    if (agg.discoveredEndpoints.isNotEmpty()) {
                        val latest = withContext(Dispatchers.IO) {
                            NativeStore.saveDiscoveredCmsEndpointsBatch(context, ws.id, agg.discoveredEndpoints)
                        }
                        onSnapshotMutated(latest)
                    }
                    inlineSearchResults = agg.items
                    inlineSearchStatus = if (agg.items.isNotEmpty()) {
                        "全站命中 ${agg.items.size} 条（${agg.hitSiteCount}/${agg.searchedSiteCount} 站 · ${agg.latencyMs}ms）"
                    } else {
                        agg.message.ifBlank { "全站暂未搜到「$kw」" }
                    }
                } finally {
                    isSearchingInline = false
                }
            }
        } else {
            val target = selectedSite
            if (target == null || target.baseUrl.isBlank()) {
                isSearchingInline = false
                Toast.makeText(context, "请先选择带有有效网址的站点", Toast.LENGTH_SHORT).show()
                return
            }
            val useProxy = target.useProxy || snapshot.proxyConfig.enabled
            inlineSearchStatus = "正在「${target.name}」搜索「$kw」..."
            scope.launch {
                try {
                    val res = withContext(Dispatchers.IO) {
                        NativeStore.searchVodCatalog(
                            siteName = target.name,
                            rawBaseUrl = target.baseUrl,
                            keyword = kw,
                            useProxy = useProxy,
                            cachedCmsApiUrl = target.cmsApiUrl,
                            customSearchTemplate = target.searchUrlTemplate,
                            homePageUrl = target.homePageUrl,
                            searchTemplateLocked = target.searchTemplateLocked,
                            dynamicPlayerEndpoint = target.dynamicPlayerEndpoint.ifBlank { null },
                            maxItems = 24,
                        )
                    }
                    val discoveredPlayable = res.items.any { item ->
                        item.playLines.any { line -> line.hasDirectStream }
                    }
                    if (res.ok && (res.endpointUrl.isNotBlank() || res.searchTemplateUrl.isNotBlank() || res.items.isNotEmpty())) {
                        val updated = withContext(Dispatchers.IO) {
                            NativeStore.saveSiteSniffResult(
                                context = context,
                                workspaceId = ws.id,
                                siteId = target.id,
                                cmsApiUrl = res.endpointUrl,
                                searchUrlTemplate = res.searchTemplateUrl,
                                playableVerified = discoveredPlayable,
                            )
                        }
                        onSnapshotMutated(updated)
                    }
                    inlineSearchResults = res.items
                    inlineSearchStatus = if (res.items.isNotEmpty()) {
                        "${target.name} 找到 ${res.items.size} 部 · ${res.latencyMs}ms"
                    } else {
                        "${target.name} 未搜到「$kw」：${res.message}"
                    }
                } finally {
                    isSearchingInline = false
                }
            }
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        // 0. Workspace Switcher Strip (mirrors Web RepoSwitcherBar.tsx)
        if (snapshot.workspaces.isNotEmpty()) {
            item(key = "ws-strip", contentType = "ws-strip") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    snapshot.workspaces.forEach { ws ->
                        val selected = activeWs?.id == ws.id
                        Surface(
                            color = if (selected) StreamForgeLightColors.Slate900 else StreamForgeLightColors.White,
                            border = BorderStroke(
                                1.dp,
                                if (selected) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate200,
                            ),
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.clickable { onSelectWorkspace(ws.id) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = ws.label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) StreamForgeLightColors.White else StreamForgeLightColors.Slate800,
                                )
                                Text(
                                    text = "${ws.sites.size}",
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (selected) Color(0xFF93C5FD) else StreamForgeLightColors.Slate500,
                                )
                            }
                        }
                    }
                    Surface(
                        color = StreamForgeLightColors.White,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier.clickable { onAddWorkspace() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(StreamForgeIcons.Plus, contentDescription = "新建仓库", tint = StreamForgeLightColors.Slate600, modifier = Modifier.size(13.dp))
                            Text("新建", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                        }
                    }
                }
            }
        }

        // Compact Continue Watching bar (quick 1-tap resume into YouTube docked player)
        if (quickResumeItem != null) {
            item(key = "quick-resume-card", contentType = "quick-resume") {
                val resumePoster = rememberRemotePoster(
                    url = quickResumeItem.posterUrl,
                    referer = quickResumeItem.referer.ifBlank { quickResumeItem.detailUrl.ifBlank { quickResumeItem.pageUrl } },
                    useProxy = quickResumeItem.useProxy,
                    maxDimPx = 140,
                    detailUrl = quickResumeItem.detailUrl.ifBlank { quickResumeItem.pageUrl },
                )
                val pInfo = playlistSummaryMap[quickResumeItem.key]
                val hasNextEp = pInfo != null && pInfo.second > 1 && pInfo.first >= 0 && pInfo.first + 1 < pInfo.second
                val pct = (quickResumeItem.progressRatio * 100.0).toInt().coerceIn(0, 100)
                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                    shape = RoundedCornerShape(11.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { onResumeHistory(quickResumeItem) },
                            onDoubleClick = { onOpenHistoryPlayPage(quickResumeItem) },
                        ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(9.dp),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 38.dp, height = 50.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(StreamForgeLightColors.Slate100),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (resumePoster != null) {
                                Image(
                                    bitmap = resumePoster,
                                    contentDescription = quickResumeItem.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(StreamForgeIcons.Play, contentDescription = null, tint = StreamForgeLightColors.Blue600, modifier = Modifier.size(16.dp))
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                SmallTag("继续观看", StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                                if (quickResumeItem.episodeLabel.isNotBlank()) {
                                    Text(quickResumeItem.episodeLabel, fontSize = 10.sp, color = StreamForgeLightColors.Slate500, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Text(quickResumeItem.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate900, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${quickResumeItem.siteName.ifBlank { "直连" }} · ${NativeStore.formatDuration(quickResumeItem.currentTimeSeconds)} ($pct%)",
                                fontSize = 10.sp,
                                color = StreamForgeLightColors.Slate500,
                                maxLines = 1,
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(StreamForgeLightColors.Slate200),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(fraction = quickResumeItem.progressRatio.toFloat().coerceIn(0.02f, 1f))
                                        .fillMaxHeight()
                                        .background(StreamForgeLightColors.Blue600),
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Button(
                                onClick = { onResumeHistory(quickResumeItem) },
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                shape = RoundedCornerShape(7.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text("续播", fontSize = 11.sp)
                            }
                            if (hasNextEp) {
                                OutlinedButton(
                                    onClick = { onPlayNextHistoryEpisode(quickResumeItem) },
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                    shape = RoundedCornerShape(7.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(30.dp),
                                ) {
                                    Text("下集", fontSize = 10.5.sp, color = StreamForgeLightColors.Blue700)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { onOpenHistoryPlayPage(quickResumeItem) },
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                    shape = RoundedCornerShape(7.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(30.dp),
                                ) {
                                    Text("播放页", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate700)
                                }
                            }
                        }
                    }
                }
            }
        }

        // STEP 1: Site Extraction Card (clean redraw of Web ExtractorWorkbench top card)
        item(key = "step1-extract", contentType = "card-header") {
            Surface(
                color = StreamForgeLightColors.White,
                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "① 提取网站规则",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = StreamForgeLightColors.Slate900,
                            )
                            Text(
                                text = "输入影视站网址自动探测分类、搜索目录与直链，或直接粘贴 .m3u8/.mp4 播放",
                                fontSize = 11.sp,
                                color = StreamForgeLightColors.Slate500,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CompactTextField(
                            value = quickUrl,
                            onValueChange = { quickUrl = it },
                            placeholder = "输入网站地址 https://...",
                            leadingIcon = StreamForgeIcons.Globe,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val u = quickUrl.trim()
                                if (u.isEmpty()) {
                                    onOpenAutoPipeline("")
                                } else {
                                    onProbeUrl(u)
                                }
                            },
                            enabled = !isProbingUrl,
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
                            modifier = Modifier.height(38.dp),
                        ) {
                            Text(if (isProbingUrl) "提取中..." else "提取网站", fontSize = 11.5.sp, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { onOpenBrowser(quickUrl) },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                            modifier = Modifier.height(38.dp),
                        ) {
                            Text("打开", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700, maxLines = 1)
                        }
                    }

                    if (isQuickUrlDirectMedia) {
                        Button(
                            onClick = { onPlayDirectUrl(quickUrl) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Icon(StreamForgeIcons.Play, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("检测到直链 · 立即在播放器打开", fontSize = 11.5.sp)
                        }
                    }

                    // Clean compact utility bar matching Web top workbench actions
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(
                            onClick = { onOpenAutoPipeline(quickUrl.trim()) },
                            modifier = Modifier.height(32.dp),
                            shape = RoundedCornerShape(7.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Violet300),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Text("批量自动提取", fontSize = 11.sp, color = StreamForgeLightColors.Violet700)
                        }
                        OutlinedButton(
                            onClick = onAddSite,
                            modifier = Modifier.height(32.dp),
                            shape = RoundedCornerShape(7.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Text("+ 新增站点", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                        }
                        OutlinedButton(
                            onClick = onOpenImportSources,
                            modifier = Modifier.height(32.dp),
                            shape = RoundedCornerShape(7.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Text("导入源", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                        }
                        OutlinedButton(
                            onClick = onOpenBatchProbe,
                            enabled = activeWs != null && activeWs.sites.any { it.enabled },
                            modifier = Modifier.height(32.dp),
                            shape = RoundedCornerShape(7.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Text("体检", fontSize = 11.sp, color = StreamForgeLightColors.Emerald700)
                        }
                        OutlinedButton(
                            onClick = onOpenVerifyQueue,
                            enabled = activeWs != null && activeWs.sites.any { it.enabled },
                            modifier = Modifier.height(32.dp),
                            shape = RoundedCornerShape(7.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Text("真播验证", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                        }
                        OutlinedButton(
                            onClick = onOpenManualLab,
                            modifier = Modifier.height(32.dp),
                            shape = RoundedCornerShape(7.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Text("HTML/JSON实验台", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                        }
                        OutlinedButton(
                            onClick = onOpenAsrPanel,
                            modifier = Modifier.height(32.dp),
                            shape = RoundedCornerShape(7.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                        ) {
                            Text("离线字幕", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                        }
                    }
                }
            }
        }

        // STEP 2 & 3: Active Site Directory Sniffing + Inline Search & Search Results Zone (mirrors Web ExtractorWorkbench!)
        if (selectedSite != null && activeWs != null) {
            item(key = "step2-inline-workbench", contentType = "inline-workbench") {
                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Text(
                                        text = "② 目录嗅探与搜片 · ${selectedSite.name}",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = StreamForgeLightColors.Slate900,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (selectedSite.searchTemplateLocked) {
                                        SmallTag("目录已锁", StreamForgeLightColors.Amber50, StreamForgeLightColors.Amber700, StreamForgeLightColors.Amber200)
                                    }
                                }
                                Text(
                                    text = selectedSite.baseUrl.ifBlank { "未配置站点网址 · 请点击右侧「规则」补充" },
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (selectedSite.baseUrl.isNotBlank()) StreamForgeLightColors.Blue700 else StreamForgeLightColors.Rose600,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = "规则 ›",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Blue600,
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .clickable { onManageSite(activeWs.id, selectedSite) },
                            )
                        }

                        // Directory template / CMS endpoint summary line + Cookie readiness badge
                        val hasSiteCookie = remember(selectedSite.baseUrl, selectedSite.homePageUrl, snapshot.workspaces) {
                            val probeTarget = selectedSite.homePageUrl.ifBlank { selectedSite.baseUrl }
                            probeTarget.isNotBlank() && NativeStore.getEphemeralHostSessionCookie(probeTarget).isNotBlank()
                        }
                        val dirSummary = when {
                            selectedSite.cmsApiUrl.isNotBlank() -> "CMS 接口：${selectedSite.cmsApiUrl}"
                            selectedSite.searchUrlTemplate.isNotBlank() -> "搜索目录：${selectedSite.searchUrlTemplate}"
                            else -> "搜索目录：待嗅探（点下方「自动嗅探目录」并发检测）"
                        }
                        Surface(
                            color = StreamForgeLightColors.Slate50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 9.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = dirSummary,
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = StreamForgeLightColors.Slate700,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (hasSiteCookie) {
                                    SmallTag(
                                        text = "已存Cookie",
                                        bg = StreamForgeLightColors.Emerald50,
                                        fg = StreamForgeLightColors.Emerald700,
                                        border = StreamForgeLightColors.Emerald200,
                                    )
                                }
                            }
                        }

                        // Workbench action row: Sniff Directory, Open Site, Deep Debug, Modal Search
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Button(
                                enabled = !isSniffingDir && selectedSite.baseUrl.isNotBlank(),
                                onClick = { runInlineSniffDirectory(selectedSite) },
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Slate900),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                if (isSniffingDir) {
                                    CircularProgressIndicator(
                                        strokeWidth = 1.8.dp,
                                        color = StreamForgeLightColors.White,
                                        modifier = Modifier.size(12.dp),
                                    )
                                    Spacer(Modifier.width(5.dp))
                                } else {
                                    Icon(StreamForgeIcons.Search, contentDescription = null, modifier = Modifier.size(12.5.dp))
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(if (isSniffingDir) "并发嗅探中..." else "自动嗅探目录", fontSize = 11.sp)
                            }
                            OutlinedButton(
                                enabled = selectedSite.baseUrl.isNotBlank(),
                                onClick = { onOpenBrowser(selectedSite.homePageUrl.ifBlank { selectedSite.baseUrl }) },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Icon(StreamForgeIcons.Globe, contentDescription = null, tint = StreamForgeLightColors.Blue700, modifier = Modifier.size(12.5.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("内置浏览器", fontSize = 11.sp, color = StreamForgeLightColors.Blue700)
                            }
                            OutlinedButton(
                                onClick = { onOpenDeepDebug(activeWs.id, selectedSite) },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Icon(StreamForgeIcons.Wrench, contentDescription = null, tint = StreamForgeLightColors.Slate700, modifier = Modifier.size(12.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("深度调试", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                            }
                            OutlinedButton(
                                onClick = { onSearchVodModal(selectedSite) },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Text("分类/分页搜", fontSize = 11.sp, color = StreamForgeLightColors.Slate700)
                            }
                        }

                        // Color-coded Sniff Status Banner + optional 1-tap browser verification CTA
                        if (!sniffStatusMsg.isNullOrBlank()) {
                            val bannerBg = when (sniffTone) {
                                "ok" -> StreamForgeLightColors.Emerald50
                                "warn" -> StreamForgeLightColors.Amber50
                                "error" -> StreamForgeLightColors.Rose50
                                else -> StreamForgeLightColors.Blue50
                            }
                            val bannerBorder = when (sniffTone) {
                                "ok" -> StreamForgeLightColors.Emerald200
                                "warn" -> StreamForgeLightColors.Amber200
                                "error" -> StreamForgeLightColors.Rose200
                                else -> StreamForgeLightColors.Blue200
                            }
                            val bannerFg = when (sniffTone) {
                                "ok" -> StreamForgeLightColors.Emerald700
                                "warn" -> StreamForgeLightColors.Amber700
                                "error" -> StreamForgeLightColors.Rose700
                                else -> StreamForgeLightColors.Blue700
                            }
                            Surface(
                                color = bannerBg,
                                border = BorderStroke(1.dp, bannerBorder),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 9.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (sniffTone == "loading") {
                                        CircularProgressIndicator(
                                            strokeWidth = 1.8.dp,
                                            color = bannerFg,
                                            modifier = Modifier.size(12.dp),
                                        )
                                    } else if (sniffTone == "ok") {
                                        Icon(StreamForgeIcons.CheckCircle, contentDescription = null, tint = bannerFg, modifier = Modifier.size(13.dp))
                                    }
                                    Text(
                                        text = sniffStatusMsg.orEmpty(),
                                        fontSize = 10.5.sp,
                                        lineHeight = 14.sp,
                                        color = bannerFg,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (sniffNeedsAuth && selectedSite.baseUrl.isNotBlank()) {
                                        Surface(
                                            color = StreamForgeLightColors.White,
                                            border = BorderStroke(1.dp, bannerBorder),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.clickable {
                                                onOpenBrowser(selectedSite.homePageUrl.ifBlank { selectedSite.baseUrl })
                                            },
                                        ) {
                                            Text(
                                                text = "去验证",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = bannerFg,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Clickable Candidate Directory Pills (1-tap switch & persist)
                        if (sniffCandidates.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "候选目录（点击切换并保存）",
                                    fontSize = 10.sp,
                                    color = StreamForgeLightColors.Slate500,
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    sniffCandidates.take(6).forEach { cand ->
                                        val activeTpl = selectedSite.cmsApiUrl == cand.template || selectedSite.searchUrlTemplate == cand.template
                                        val chipBg = when {
                                            activeTpl -> StreamForgeLightColors.Blue50
                                            cand.ok -> StreamForgeLightColors.Emerald50
                                            else -> StreamForgeLightColors.Slate50
                                        }
                                        val chipBorder = when {
                                            activeTpl -> StreamForgeLightColors.Blue600
                                            cand.ok -> StreamForgeLightColors.Emerald200
                                            else -> StreamForgeLightColors.Slate200
                                        }
                                        val chipFg = when {
                                            activeTpl -> StreamForgeLightColors.Blue700
                                            cand.ok -> StreamForgeLightColors.Emerald700
                                            else -> StreamForgeLightColors.Slate600
                                        }
                                        val shortTag = buildString {
                                            append(cand.engineTag.ifBlank { cand.label.ifBlank { "DIR" } }.take(8))
                                            if (cand.ok) {
                                                append(" · ").append(cand.itemCount).append("部")
                                                if (cand.latencyMs > 0L) append(" ").append(cand.latencyMs).append("ms")
                                            } else if (cand.httpCode > 0) {
                                                append(" · ").append(cand.httpCode)
                                            }
                                        }
                                        Surface(
                                            color = chipBg,
                                            border = BorderStroke(if (activeTpl) 1.2.dp else 1.dp, chipBorder),
                                            shape = RoundedCornerShape(7.dp),
                                            modifier = Modifier.clickable {
                                                applySniffedCandidate(selectedSite, cand)
                                            },
                                        ) {
                                            Text(
                                                text = shortTag,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = if (activeTpl || cand.ok) FontWeight.SemiBold else FontWeight.Normal,
                                                color = chipFg,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = StreamForgeLightColors.Slate100)

                        // Inline Search Input Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CompactTextField(
                                value = searchKeyword,
                                onValueChange = { searchKeyword = it },
                                placeholder = "输入片名搜本站或全站...",
                                leadingIcon = StreamForgeIcons.Search,
                                onSearch = {
                                    if (!isSearchingInline && searchKeyword.isNotBlank()) {
                                        runInlineSearch("site")
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                enabled = !isSearchingInline && searchKeyword.isNotBlank(),
                                onClick = { runInlineSearch("site") },
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(38.dp),
                            ) {
                                Text(if (isSearchingInline && inlineSearchMode == "site") "搜索中" else "搜本站", fontSize = 11.5.sp, maxLines = 1)
                            }
                            OutlinedButton(
                                enabled = !isSearchingInline && searchKeyword.isNotBlank(),
                                onClick = { runInlineSearch("all") },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                                modifier = Modifier.height(38.dp),
                            ) {
                                Text(if (isSearchingInline && inlineSearchMode == "all") "聚合中" else "全站搜", fontSize = 11.5.sp, color = StreamForgeLightColors.Blue700, maxLines = 1)
                            }
                        }

                        if (!inlineSearchStatus.isNullOrBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    if (isSearchingInline) {
                                        CircularProgressIndicator(
                                            strokeWidth = 2.dp,
                                            color = StreamForgeLightColors.Blue600,
                                            modifier = Modifier.size(13.dp),
                                        )
                                    }
                                    Text(
                                        text = inlineSearchStatus.orEmpty(),
                                        fontSize = 11.sp,
                                        color = StreamForgeLightColors.Slate700,
                                    )
                                }
                                if (inlineSearchResults.isNotEmpty()) {
                                    Text(
                                        text = "清空结果",
                                        fontSize = 11.sp,
                                        color = StreamForgeLightColors.Slate500,
                                        modifier = Modifier.clickable {
                                            inlineSearchResults = emptyList()
                                            inlineSearchStatus = null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // STEP 4: Inline Search Results Zone (right below search bar, with direct episode playback!)
        if (inlineSearchResults.isNotEmpty()) {
            item(key = "step4-results-header", contentType = "results-header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "③ 搜索结果区（${inlineSearchResults.size} 部 · 点剧集直接播放）",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = StreamForgeLightColors.Slate800,
                    )
                    Text(
                        text = "全屏搜片弹窗 ›",
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Blue600,
                        modifier = Modifier.clickable { onOpenAggregateSearch() },
                    )
                }
            }
            itemsIndexed(
                items = inlineSearchResults.take(20),
                key = { idx, item -> "res-${item.sourceBaseUrl}-${item.id}-$idx" },
                contentType = { _, _ -> "inline-vod-item" },
            ) { idx, vod ->
                val resultKey = "${vod.sourceBaseUrl}#${vod.id}#$idx"
                val isExpanded = expandedResultKey == resultKey
                val proxyForVod = allSites.firstOrNull { it.baseUrl == vod.sourceBaseUrl }?.useProxy == true || snapshot.proxyConfig.enabled
                val posterBmp = rememberRemotePoster(
                    url = vod.posterUrl,
                    referer = vod.detailUrl.ifBlank { vod.sourceBaseUrl },
                    useProxy = proxyForVod,
                    maxDimPx = 180,
                    detailUrl = vod.detailUrl.ifBlank { vod.sourceBaseUrl },
                )
                val primaryLine = vod.playLines.firstOrNull { it.hasDirectStream } ?: vod.playLines.firstOrNull()
                val episodes = primaryLine?.episodes ?: emptyList()

                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(1.dp, if (isExpanded) StreamForgeLightColors.Blue200 else StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(11.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (episodes.isNotEmpty()) {
                                expandedResultKey = if (isExpanded) null else resultKey
                            } else {
                                onOpenVodDetail(vod, proxyForVod)
                            }
                        },
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 48.dp, height = 64.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(StreamForgeLightColors.Slate100),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (posterBmp != null) {
                                    Image(
                                        bitmap = posterBmp,
                                        contentDescription = vod.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(StreamForgeIcons.Play, contentDescription = null, tint = StreamForgeLightColors.Slate400, modifier = Modifier.size(18.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = vod.title,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Slate900,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                ) {
                                    if (vod.sourceSiteName.isNotBlank()) {
                                        SmallTag(vod.sourceSiteName, StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                                    }
                                    if (vod.remarks.isNotBlank()) {
                                        SmallTag(vod.remarks.take(14), StreamForgeLightColors.Emerald50, StreamForgeLightColors.Emerald700, StreamForgeLightColors.Emerald200)
                                    }
                                    if (vod.year.isNotBlank()) {
                                        Text(vod.year, fontSize = 10.sp, color = StreamForgeLightColors.Slate500)
                                    }
                                }
                                Text(
                                    text = if (episodes.isNotEmpty()) {
                                        "${vod.playLines.size} 条线路 · ${episodes.size} 集（点击展开选集）"
                                    } else {
                                        "点击打开详情页加载剧集"
                                    },
                                    fontSize = 10.5.sp,
                                    color = StreamForgeLightColors.Slate500,
                                )
                            }
                            Column(
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                                horizontalAlignment = Alignment.End,
                            ) {
                                if (episodes.isNotEmpty()) {
                                    Button(
                                        onClick = { onPlayVodEpisode(vod, episodes.first(), episodes, 0, proxyForVod) },
                                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                        shape = RoundedCornerShape(7.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.height(29.dp),
                                    ) {
                                        Text("播放", fontSize = 11.sp)
                                    }
                                }
                                OutlinedButton(
                                    onClick = { onOpenVodDetail(vod, proxyForVod) },
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                    shape = RoundedCornerShape(7.dp),
                                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                                    modifier = Modifier.height(27.dp),
                                ) {
                                    Text("详情", fontSize = 10.5.sp, color = StreamForgeLightColors.Slate700)
                                }
                            }
                        }

                        if (isExpanded && episodes.isNotEmpty()) {
                            HorizontalDivider(color = StreamForgeLightColors.Slate100)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                episodes.take(30).forEachIndexed { epIdx, ep ->
                                    Surface(
                                        color = StreamForgeLightColors.Blue50,
                                        border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                                        shape = RoundedCornerShape(7.dp),
                                        modifier = Modifier.clickable {
                                            onPlayVodEpisode(vod, ep, episodes, epIdx, proxyForVod)
                                        },
                                    ) {
                                        Text(
                                            text = ep.name.ifBlank { "第${epIdx + 1}集" },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = StreamForgeLightColors.Blue700,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // STEP 5: Workspace Site List (Clean cards showing real mainUrl/baseUrl; tap selects into Workbench above!)
        if (activeWs == null || activeWs.sites.isEmpty()) {
            item(key = "extractor-empty", contentType = "empty") {
                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(StreamForgeIcons.Database, contentDescription = null, tint = StreamForgeLightColors.Slate400, modifier = Modifier.size(28.dp))
                        Text("当前仓库还没有站点", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate800)
                        Text(
                            "在上方输入网站地址提取，或导入备份 / sources.json。",
                            fontSize = 11.5.sp,
                            color = StreamForgeLightColors.Slate500,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onOpenImportSources,
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.height(36.dp),
                            ) {
                                Text("导入源 JSON", fontSize = 11.5.sp)
                            }
                            OutlinedButton(
                                onClick = onOpenRestore,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.height(36.dp),
                            ) {
                                Text("恢复备份", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                            }
                        }
                    }
                }
            }
        } else {
            item(key = "site-filter-bar", contentType = "filter-bar") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "已提取站点（${activeWs.sites.size} · 点击选中进入上方工作台）",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate700,
                        )
                        Text(
                            text = "仓库交付 ›",
                            fontSize = 11.sp,
                            color = StreamForgeLightColors.Blue600,
                            modifier = Modifier.clickable { onOpenRepoTab() },
                        )
                    }
                    CompactTextField(
                        value = siteQuery,
                        onValueChange = { siteQuery = it },
                        placeholder = "筛选站点名称或网址...",
                        leadingIcon = StreamForgeIcons.Search,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val disabledCount = remember(allSites) { allSites.count { !it.enabled } }
                    val cmsCount = remember(allSites) { allSites.count { it.cmsApiUrl.isNotBlank() } }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChipPill("全部(${allSites.size})", active = siteFilter == 0, onClick = { siteFilter = 0 })
                        if (cmsCount > 0 || siteFilter == 4) {
                            FilterChipPill("CMS($cmsCount)", active = siteFilter == 4, onClick = { siteFilter = 4 })
                        }
                        FilterChipPill("已验证", active = siteFilter == 1, onClick = { siteFilter = 1 })
                        FilterChipPill("需代理", active = siteFilter == 2, onClick = { siteFilter = 2 })
                        if (disabledCount > 0 || siteFilter == 3) {
                            FilterChipPill("已禁用($disabledCount)", active = siteFilter == 3, onClick = { siteFilter = 3 })
                            FilterChipPill("全启用", active = false, onClick = { onEnableAllSites(activeWs.id) })
                            FilterChipPill("清禁用", active = false, onClick = onRequestPruneDisabled)
                        }
                    }
                }
            }

            if (filteredSites.isEmpty()) {
                item(key = "site-no-match", contentType = "empty") {
                    EmptyCard("没有匹配的站点", "尝试清空筛选词或切换筛选条件。")
                }
            } else {
                itemsIndexed(
                    items = filteredSites,
                    key = { idx, site -> "${site.id}#$idx" },
                    contentType = { _, _ -> "site-row" },
                ) { _, site ->
                    val isSelected = selectedSite?.id == site.id
                    Surface(
                        color = when {
                            isSelected -> StreamForgeLightColors.Blue50
                            site.enabled -> StreamForgeLightColors.White
                            else -> StreamForgeLightColors.Slate50
                        },
                        border = BorderStroke(
                            if (isSelected) 1.5.dp else 1.dp,
                            if (isSelected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
                        ),
                        shape = RoundedCornerShape(11.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedSiteId = site.id
                                sniffStatusMsg = null
                                sniffTone = "idle"
                                sniffNeedsAuth = false
                                sniffCandidates = emptyList()
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                ) {
                                    Text(
                                        text = site.name,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (site.enabled) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate500,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (isSelected) {
                                        SmallTag("当前选中", StreamForgeLightColors.Blue600, Color.White, StreamForgeLightColors.Blue600)
                                    }
                                    if (!site.enabled) {
                                        SmallTag("禁用", StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate500, StreamForgeLightColors.Slate200)
                                    }
                                    if (site.cmsApiUrl.isNotBlank()) {
                                        SmallTag("CMS", StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                                    }
                                }
                                Text(
                                    text = site.baseUrl.ifBlank { "未配置网址（点右侧齿轮补充）" },
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (site.baseUrl.isNotBlank()) StreamForgeLightColors.Slate600 else StreamForgeLightColors.Rose600,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                SiteCheckBadgesPillRow(
                                    searchVerified = site.searchVerified,
                                    playbackVerified = site.playableVerified,
                                    playbackTrailerOnly = site.playbackTrailerOnly,
                                    globalProxyEnabled = snapshot.proxyConfig.enabled,
                                    useProxy = site.useProxy,
                                    onToggleProxy = { onToggleSiteProxy(activeWs.id, site.id) },
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(11.dp),
                                modifier = Modifier.padding(start = 8.dp),
                            ) {
                                Icon(
                                    imageVector = StreamForgeIcons.Search,
                                    contentDescription = "搜片",
                                    tint = StreamForgeLightColors.Blue600,
                                    modifier = Modifier
                                        .size(17.dp)
                                        .clickable { onSearchVodModal(site) },
                                )
                                Icon(
                                    imageVector = StreamForgeIcons.Wrench,
                                    contentDescription = "管理站点",
                                    tint = StreamForgeLightColors.Slate500,
                                    modifier = Modifier
                                        .size(17.dp)
                                        .clickable { onManageSite(activeWs.id, site) },
                                )
                                Icon(
                                    imageVector = StreamForgeIcons.ExternalLink,
                                    contentDescription = "打开原站",
                                    tint = StreamForgeLightColors.Slate500,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable {
                                            if (site.baseUrl.isNotBlank()) {
                                                onOpenBrowser(site.homePageUrl.ifBlank { site.baseUrl })
                                            } else {
                                                onManageSite(activeWs.id, site)
                                            }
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
