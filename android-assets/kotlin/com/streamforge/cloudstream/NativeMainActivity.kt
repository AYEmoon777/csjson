package com.streamforge.cloudstream

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class NativeTab(val label: String) {
    EXTRACTOR("提取工坊"),
    MEMORY("记忆库"),
    REPO("仓库"),
    GITHUB("GitHub"),
}

/**
 * Pure Kotlin + Jetpack Compose zero-WebView main shell (Phase 1).
 * Mirrors the exact original TopBar, icon mark, light Slate/Blue/Violet palette,
 * 4-tab navigation, and Lucide vector icons with zero Chromium WebView memory overhead.
 */
class NativeMainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyLightSystemBars(this)
        CrashLogManager.install(this)
        ProxyRouter.init(this)

        setContent {
            StreamForgeLightTheme {
                NativeMainShell(
                    onOpenNativePlayer = { title, url, isHls, startSec, _ ->
                        if (url.isBlank()) {
                            Toast.makeText(this, "当前记录暂无可直连视频流地址", Toast.LENGTH_SHORT).show()
                        } else {
                            val intent = Intent(this, NativeComposePlayerActivity::class.java).apply {
                                putExtra(NativeComposePlayerActivity.EXTRA_URL, url)
                                putExtra(NativeComposePlayerActivity.EXTRA_TITLE, title)
                                putExtra(NativeComposePlayerActivity.EXTRA_IS_HLS, isHls)
                                putExtra(
                                    NativeComposePlayerActivity.EXTRA_START_POSITION_MS,
                                    (startSec * 1000.0).toLong().coerceAtLeast(0L),
                                )
                                putExtra(NativeComposePlayerActivity.EXTRA_SUBTITLE_ENABLED, false)
                            }
                            startActivity(intent)
                        }
                    },
                    onOpenInAppBrowser = { url ->
                        val target = url.trim().ifBlank { "https://example.com" }
                        val intent = Intent(this, InAppBrowserActivity::class.java).apply {
                            putExtra("url", target)
                        }
                        startActivity(intent)
                    },
                    onOpenNativeAsrPanel = {
                        val intent = Intent(this, NativeAsrControlActivity::class.java)
                        startActivity(intent)
                    },
                    onBackToWebShell = {
                        finish()
                    },
                )
            }
        }
    }
}

@Composable
private fun NativeMainShell(
    onOpenNativePlayer: (title: String, url: String, isHls: Boolean, startSec: Double, useProxy: Boolean) -> Unit,
    onOpenInAppBrowser: (url: String) -> Unit,
    onOpenNativeAsrPanel: () -> Unit,
    onBackToWebShell: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var snapshot by remember { mutableStateOf(NativeStore.loadSnapshot(context)) }
    var activeTab by remember { mutableStateOf(NativeTab.EXTRACTOR) }
    var showProxyDialog by remember { mutableStateOf(false) }
    var jsonPreviewTitle by remember { mutableStateOf<String?>(null) }
    var jsonPreviewBody by remember { mutableStateOf("") }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    try {
                        val text = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                            it.readText()
                        }
                        if (text == null) {
                            Result.failure(IllegalStateException("无法读取所选文件"))
                        } else {
                            NativeStore.importBackupJson(context, text)
                        }
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                }
                result.onSuccess { msg ->
                    snapshot = NativeStore.loadSnapshot(context)
                    statusBanner = msg
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(context, "恢复失败：${err.message ?: "格式无效"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val backupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        val json = NativeStore.exportFullBackupJson(context)
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                        }
                        true
                    } catch (_: Throwable) {
                        false
                    }
                }
                Toast.makeText(
                    context,
                    if (ok) "已导出统一备份 JSON" else "备份导出失败",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    val canBackup = snapshot.nonEmptyRepoCount > 0 || snapshot.memoryRecords.isNotEmpty()

    Scaffold(
        containerColor = StreamForgeLightColors.Slate50,
        topBar = {
            NativeTopBar(
                activeTab = activeTab,
                onSelectTab = { activeTab = it },
                proxyConfig = snapshot.proxyConfig,
                historyCount = snapshot.watchHistory.size,
                canBackup = canBackup,
                onOpenProxy = { showProxyDialog = true },
                onOpenRestore = { restoreLauncher.launch(arrayOf("application/json", "*/*")) },
                onExportBackup = { backupLauncher.launch("cloudstream-forge-backup.json") },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (!statusBanner.isNullOrBlank()) {
                Surface(
                    color = StreamForgeLightColors.Emerald50,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = statusBanner ?: "",
                            fontSize = 11.5.sp,
                            color = StreamForgeLightColors.Emerald700,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = StreamForgeIcons.Close,
                            contentDescription = "关闭提示",
                            tint = StreamForgeLightColors.Emerald700,
                            modifier = Modifier
                                .size(15.dp)
                                .clickable { statusBanner = null },
                        )
                    }
                }
            }

            when (activeTab) {
                NativeTab.EXTRACTOR -> NativeExtractorScreen(
                    snapshot = snapshot,
                    onSelectWorkspace = { wsId ->
                        NativeStore.setActiveWorkspace(context, wsId)
                        snapshot = NativeStore.loadSnapshot(context)
                    },
                    onOpenBrowser = onOpenInAppBrowser,
                    onOpenAsrPanel = onOpenNativeAsrPanel,
                    onOpenRestore = { restoreLauncher.launch(arrayOf("application/json", "*/*")) },
                    onOpenRepoTab = { activeTab = NativeTab.REPO },
                )

                NativeTab.MEMORY -> NativeMemoryAndHistoryScreen(
                    snapshot = snapshot,
                    onResumeHistory = { item ->
                        if (item.streamUrl.isNotBlank()) {
                            onOpenNativePlayer(
                                item.title,
                                item.streamUrl,
                                item.isHls,
                                item.currentTimeSeconds,
                                item.useProxy,
                            )
                        } else if (item.pageUrl.isNotBlank()) {
                            onOpenInAppBrowser(item.pageUrl)
                        }
                    },
                    onDeleteHistory = { key ->
                        snapshot = NativeStore.removeWatchHistory(context, key)
                    },
                    onOpenMemorySite = { host ->
                        onOpenInAppBrowser("https://$host")
                    },
                    onDeleteMemory = { host ->
                        snapshot = NativeStore.removeMemoryRecord(context, host)
                    },
                )

                NativeTab.REPO -> NativeRepoStudioScreen(
                    snapshot = snapshot,
                    onPreviewJson = { title, json ->
                        jsonPreviewTitle = title
                        jsonPreviewBody = json
                    },
                    onShareText = { title, body ->
                        sharePlainText(context, title, body)
                    },
                    onCopyText = { label, body ->
                        copyPlainText(context, label, body)
                    },
                )

                NativeTab.GITHUB -> NativeGitHubAndSystemScreen(
                    snapshot = snapshot,
                    onOpenProxy = { showProxyDialog = true },
                    onOpenAsrPanel = onOpenNativeAsrPanel,
                    onExportBackup = { backupLauncher.launch("cloudstream-forge-backup.json") },
                    onOpenRestore = { restoreLauncher.launch(arrayOf("application/json", "*/*")) },
                    onBackToWebShell = onBackToWebShell,
                    onSaveUpdateRepo = { repo ->
                        NativeStore.saveUpdateRepo(context, repo)
                        snapshot = NativeStore.loadSnapshot(context)
                        Toast.makeText(context, "已保存更新仓库", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }

    if (showProxyDialog) {
        NativeProxySettingsDialog(
            initial = snapshot.proxyConfig,
            onDismiss = { showProxyDialog = false },
            onSave = { updated ->
                NativeStore.saveProxyConfig(context, updated)
                snapshot = NativeStore.loadSnapshot(context)
                showProxyDialog = false
                Toast.makeText(
                    context,
                    if (updated.enabled) "SOCKS5 代理已开启 (:${updated.port})" else "SOCKS5 代理已关闭",
                    Toast.LENGTH_SHORT,
                ).show()
            },
        )
    }

    if (jsonPreviewTitle != null) {
        AlertDialog(
            onDismissRequest = { jsonPreviewTitle = null },
            containerColor = StreamForgeLightColors.White,
            title = {
                Text(
                    text = jsonPreviewTitle ?: "",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
            },
            text = {
                Surface(
                    color = StreamForgeLightColors.Slate900,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                ) {
                    Text(
                        text = jsonPreviewBody,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = Color(0xFFE2E8F0),
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        copyPlainText(context, jsonPreviewTitle ?: "JSON", jsonPreviewBody)
                        jsonPreviewTitle = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                ) {
                    Text("复制", fontSize = 12.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { jsonPreviewTitle = null }) {
                    Text("关闭", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
                }
            },
        )
    }
}

/**
 * 1:1 replica of TopBar.tsx (white sticky header + original app icon + proxy/restore/backup + 4 mobile tabs).
 */
@Composable
private fun NativeTopBar(
    activeTab: NativeTab,
    onSelectTab: (NativeTab) -> Unit,
    proxyConfig: NativeProxyConfig,
    historyCount: Int,
    canBackup: Boolean,
    onOpenProxy: () -> Unit,
    onOpenRestore: () -> Unit,
    onExportBackup: () -> Unit,
) {
    Surface(color = StreamForgeLightColors.White) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.clickable { onSelectTab(NativeTab.EXTRACTOR) },
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.app_icon_mark),
                        contentDescription = "云流源工坊",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(6.dp)),
                    )
                    Text(
                        text = "云流源工坊",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = StreamForgeLightColors.Slate900,
                        letterSpacing = (-0.2).sp,
                        maxLines = 1,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    // Proxy pill matching TopBar.tsx
                    Surface(
                        color = if (proxyConfig.enabled) StreamForgeLightColors.Violet50 else StreamForgeLightColors.White,
                        border = BorderStroke(
                            1.dp,
                            if (proxyConfig.enabled) StreamForgeLightColors.Violet300 else StreamForgeLightColors.Slate300,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onOpenProxy() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (proxyConfig.enabled) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(StreamForgeLightColors.Violet600)
                                )
                            } else {
                                Icon(
                                    imageVector = StreamForgeIcons.Network,
                                    contentDescription = "代理",
                                    tint = StreamForgeLightColors.Slate500,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            Text(
                                text = "代理",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (proxyConfig.enabled) StreamForgeLightColors.Violet800 else StreamForgeLightColors.Slate700,
                                maxLines = 1,
                            )
                        }
                    }

                    // Restore button matching TopBar.tsx
                    Surface(
                        color = StreamForgeLightColors.White,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onOpenRestore() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Upload,
                                contentDescription = "恢复",
                                tint = StreamForgeLightColors.Slate700,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "恢复",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = StreamForgeLightColors.Slate700,
                                maxLines = 1,
                            )
                        }
                    }

                    // Backup button matching TopBar.tsx
                    Surface(
                        color = if (canBackup) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable(enabled = canBackup) { onExportBackup() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Download,
                                contentDescription = "备份",
                                tint = if (canBackup) StreamForgeLightColors.White else StreamForgeLightColors.Slate500,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "备份",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (canBackup) StreamForgeLightColors.White else StreamForgeLightColors.Slate500,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = StreamForgeLightColors.Slate100)

            // Exact 4-tab mobile navigation row matching TopBar.tsx
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StreamForgeLightColors.White)
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NativeTab.values().forEach { tab ->
                    val active = activeTab == tab
                    Box(
                        modifier = Modifier
                            .height(44.dp)
                            .clickable { onSelectTab(tab) }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = tab.label,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (active) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate600,
                                maxLines = 1,
                            )
                            if (tab == NativeTab.MEMORY && historyCount > 0) {
                                Text(
                                    text = if (historyCount > 99) "99+" else historyCount.toString(),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = StreamForgeLightColors.Slate400,
                                )
                            }
                            if (proxyConfig.enabled) {
                                Surface(
                                    color = StreamForgeLightColors.Violet100,
                                    border = BorderStroke(0.5.dp, StreamForgeLightColors.Violet300),
                                    shape = RoundedCornerShape(4.dp),
                                ) {
                                    Text(
                                        text = "代",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = StreamForgeLightColors.Violet800,
                                        modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                        if (active) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .width(44.dp)
                                    .height(2.dp)
                                    .background(StreamForgeLightColors.Blue600)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = StreamForgeLightColors.Slate200)
        }
    }
}

@Composable
private fun NativeExtractorScreen(
    snapshot: NativeAppSnapshot,
    onSelectWorkspace: (String) -> Unit,
    onOpenBrowser: (String) -> Unit,
    onOpenAsrPanel: () -> Unit,
    onOpenRestore: () -> Unit,
    onOpenRepoTab: () -> Unit,
) {
    var quickUrl by remember { mutableStateOf("") }
    val activeWs = snapshot.activeWorkspace

    LazyColumn(
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        // Workspace switcher strip matching RepoSwitcherBar.tsx
        if (snapshot.workspaces.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    snapshot.workspaces.forEach { ws ->
                        val selected = activeWs?.id == ws.id
                        Surface(
                            color = if (selected) StreamForgeLightColors.Slate900 else StreamForgeLightColors.White,
                            border = BorderStroke(
                                1.dp,
                                if (selected) StreamForgeLightColors.Slate900 else StreamForgeLightColors.Slate200,
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.clickable { onSelectWorkspace(ws.id) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                }
            }
        }

        // Quick URL browser / sniff entry card
        item {
            Surface(
                color = StreamForgeLightColors.White,
                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "规则提取工坊（纯原生外壳）",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = StreamForgeLightColors.Slate900,
                            )
                            Text(
                                text = "零 WebView 主界面 · 直接调用原生代理、嗅探与 Compose 播放器",
                                fontSize = 11.sp,
                                color = StreamForgeLightColors.Slate500,
                            )
                        }
                        Surface(
                            color = StreamForgeLightColors.Emerald50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = "无 WebView",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Emerald700,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = quickUrl,
                            onValueChange = { quickUrl = it },
                            placeholder = { Text("输入视频网页地址打开嗅探...", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                        )
                        Button(
                            onClick = { onOpenBrowser(quickUrl) },
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text("打开", fontSize = 12.sp)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onOpenAsrPanel,
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate300),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Languages,
                                contentDescription = null,
                                tint = StreamForgeLightColors.Slate700,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text("离线翻译引擎", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                        }
                        Button(
                            onClick = onOpenRepoTab,
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Slate900),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Layers,
                                contentDescription = null,
                                tint = StreamForgeLightColors.White,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text("仓库 JSON", fontSize = 11.5.sp, color = StreamForgeLightColors.White)
                        }
                    }
                }
            }
        }

        if (activeWs == null || activeWs.sites.isEmpty()) {
            item {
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
                        Icon(
                            imageVector = StreamForgeIcons.Database,
                            contentDescription = null,
                            tint = StreamForgeLightColors.Slate400,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = "尚未导入站点规则数据",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate800,
                        )
                        Text(
                            text = "点击顶部「恢复」导入旧版统一备份 JSON，即可将所有仓库、站点与记忆库无缝迁入纯原生架构。",
                            fontSize = 11.5.sp,
                            color = StreamForgeLightColors.Slate500,
                        )
                        Spacer(Modifier.height(2.dp))
                        Button(
                            onClick = onOpenRestore,
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(36.dp),
                        ) {
                            Icon(
                                imageVector = StreamForgeIcons.Upload,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("导入统一备份 JSON", fontSize = 12.sp)
                        }
                    }
                }
            }
        } else {
            items(activeWs.sites, key = { it.id }) { site ->
                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenBrowser(site.baseUrl) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = site.name,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Slate900,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (site.useProxy) {
                                    SmallTag("代理", StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                                }
                                if (site.playableVerified) {
                                    SmallTag("已验证", StreamForgeLightColors.Emerald50, StreamForgeLightColors.Emerald700, StreamForgeLightColors.Emerald200)
                                }
                            }
                            Text(
                                text = "${site.host.ifBlank { site.baseUrl }} · ${site.ruleCount} 项规则",
                                fontSize = 11.sp,
                                color = StreamForgeLightColors.Slate500,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = StreamForgeIcons.ChevronRight,
                            contentDescription = "打开",
                            tint = StreamForgeLightColors.Slate400,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeMemoryAndHistoryScreen(
    snapshot: NativeAppSnapshot,
    onResumeHistory: (NativeWatchHistoryItem) -> Unit,
    onDeleteHistory: (String) -> Unit,
    onOpenMemorySite: (String) -> Unit,
    onDeleteMemory: (String) -> Unit,
) {
    var mode by remember { mutableStateOf(0) } // 0=history, 1=memory

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SegmentButton(
                label = "观看历史 (${snapshot.watchHistory.size})",
                selected = mode == 0,
                onClick = { mode = 0 },
                modifier = Modifier.weight(1f),
            )
            SegmentButton(
                label = "站点记忆 (${snapshot.memoryRecords.size})",
                selected = mode == 1,
                onClick = { mode = 1 },
                modifier = Modifier.weight(1f),
            )
        }

        LazyColumn(
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (mode == 0) {
                if (snapshot.watchHistory.isEmpty()) {
                    item { EmptyCard("暂无观看历史记录", "通过统一备份导入或使用原生播放器观看后自动保存。") }
                } else {
                    items(snapshot.watchHistory, key = { it.key }) { item ->
                        val pct = if (item.durationSeconds > 0.0) {
                            ((item.currentTimeSeconds / item.durationSeconds) * 100.0).toInt().coerceIn(0, 100)
                        } else 0
                        Surface(
                            color = StreamForgeLightColors.White,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onResumeHistory(item) },
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = item.title,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = StreamForgeLightColors.Slate900,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        imageVector = StreamForgeIcons.Trash,
                                        contentDescription = "删除",
                                        tint = StreamForgeLightColors.Slate400,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable { onDeleteHistory(item.key) },
                                    )
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = item.siteName.ifBlank { "未知站点" },
                                        fontSize = 11.sp,
                                        color = StreamForgeLightColors.Slate500,
                                    )
                                    if (item.videoWidth > 0 && item.videoHeight > 0) {
                                        SmallTag("${item.videoWidth}×${item.videoHeight}", StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate700, StreamForgeLightColors.Slate200)
                                    }
                                    if (item.isHls) {
                                        SmallTag("HLS", StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                                    }
                                    if (item.useProxy) {
                                        SmallTag("代理", StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                                    }
                                }
                                // Thin progress track
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(CircleShape)
                                        .background(StreamForgeLightColors.Slate100)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth((pct / 100f).coerceIn(0f, 1f))
                                            .height(4.dp)
                                            .clip(CircleShape)
                                            .background(StreamForgeLightColors.Blue600)
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "${NativeStore.formatDuration(item.currentTimeSeconds)} / ${NativeStore.formatDuration(item.durationSeconds)} · $pct%",
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = StreamForgeLightColors.Slate500,
                                    )
                                    Text(
                                        text = if (item.streamUrl.isNotBlank()) "原生续播 ›" else "打开原页 ›",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = StreamForgeLightColors.Blue600,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                if (snapshot.memoryRecords.isEmpty()) {
                    item { EmptyCard("暂无站点记忆", "导入统一备份 JSON 后会在这里展示全部站点提取与验证记忆。") }
                } else {
                    items(snapshot.memoryRecords, key = { it.host }) { rec ->
                        Surface(
                            color = StreamForgeLightColors.White,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenMemorySite(rec.host) },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = rec.siteName,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = StreamForgeLightColors.Slate900,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        SmallTag(rec.host, StreamForgeLightColors.Slate100, StreamForgeLightColors.Slate600, StreamForgeLightColors.Slate200)
                                        if (rec.playableVerified) {
                                            SmallTag("可播", StreamForgeLightColors.Emerald50, StreamForgeLightColors.Emerald700, StreamForgeLightColors.Emerald200)
                                        }
                                        if (rec.useProxy) {
                                            SmallTag("代理", StreamForgeLightColors.Violet50, StreamForgeLightColors.Violet700, StreamForgeLightColors.Violet300)
                                        }
                                    }
                                }
                                Icon(
                                    imageVector = StreamForgeIcons.Trash,
                                    contentDescription = "删除",
                                    tint = StreamForgeLightColors.Slate400,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { onDeleteMemory(rec.host) },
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
private fun NativeRepoStudioScreen(
    snapshot: NativeAppSnapshot,
    onPreviewJson: (String, String) -> Unit,
    onShareText: (String, String) -> Unit,
    onCopyText: (String, String) -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (snapshot.workspaces.isEmpty()) {
            item { EmptyCard("暂无仓库数据", "请先从顶部「恢复」导入备份 JSON。") }
        } else {
            items(snapshot.workspaces, key = { it.id }) { ws ->
                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ws.label,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StreamForgeLightColors.Slate900,
                                )
                                Text(
                                    text = "${ws.githubRepoName} · ${ws.sites.size} 站点",
                                    fontSize = 11.sp,
                                    color = StreamForgeLightColors.Slate500,
                                )
                            }
                            SmallTag(ws.category, StreamForgeLightColors.Blue50, StreamForgeLightColors.Blue700, StreamForgeLightColors.Blue200)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onPreviewJson("${ws.label} - repo.json", NativeStore.buildRepoJson(ws))
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("预览 repo.json", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                            }
                            Button(
                                onClick = {
                                    onCopyText("sources.json", NativeStore.buildSourcesJson(ws))
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            ) {
                                Text("复制 sources", fontSize = 11.5.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    onShareText("${ws.label} sources.json", NativeStore.buildSourcesJson(ws))
                                },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Icon(
                                    imageVector = StreamForgeIcons.Share,
                                    contentDescription = "分享",
                                    tint = StreamForgeLightColors.Slate700,
                                    modifier = Modifier.size(14.dp),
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
private fun NativeGitHubAndSystemScreen(
    snapshot: NativeAppSnapshot,
    onOpenProxy: () -> Unit,
    onOpenAsrPanel: () -> Unit,
    onExportBackup: () -> Unit,
    onOpenRestore: () -> Unit,
    onBackToWebShell: () -> Unit,
    onSaveUpdateRepo: (String) -> Unit,
) {
    val context = LocalContext.current
    var repoText by remember(snapshot.updateRepo) { mutableStateOf(snapshot.updateRepo) }
    val versionStr = remember { CrashLogManager.getAppVersion(context).ifBlank { "未知版本" } }
    val crashCount = remember { CrashLogManager.getLogs(context).length() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Pure-native migration status card
        Surface(
            color = StreamForgeLightColors.Blue50,
            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "纯原生无 WebView 架构（Phase 1）",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.Blue700,
                )
                Text(
                    text = "当前界面完全由 Jetpack Compose 原生渲染，零 WebView 实例。已完成：顶栏与四栏导航、原始图标与配色、代理设置、备份恢复、原生播放器流光骨架屏、离线翻译设置页。",
                    fontSize = 11.5.sp,
                    lineHeight = 16.5.sp,
                    color = StreamForgeLightColors.Slate700,
                )
                OutlinedButton(
                    onClick = onBackToWebShell,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                ) {
                    Icon(
                        imageVector = StreamForgeIcons.ArrowLeft,
                        contentDescription = null,
                        tint = StreamForgeLightColors.Blue700,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("切回完整 Web 版界面", fontSize = 11.5.sp, color = StreamForgeLightColors.Blue700)
                }
            }
        }

        // System info & quick controls
        Surface(
            color = StreamForgeLightColors.White,
            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "应用与网络",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
                Text(
                    text = "当前版本：$versionStr · 异常日志：$crashCount 条",
                    fontSize = 11.5.sp,
                    color = StreamForgeLightColors.Slate500,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onOpenProxy,
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            text = if (snapshot.proxyConfig.enabled) "代理已开 :${snapshot.proxyConfig.port}" else "配置 SOCKS5 代理",
                            fontSize = 11.5.sp,
                            color = if (snapshot.proxyConfig.enabled) StreamForgeLightColors.Violet700 else StreamForgeLightColors.Slate700,
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenAsrPanel,
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("离线翻译设置", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                    }
                }
            }
        }

        // Update repo card
        Surface(
            color = StreamForgeLightColors.White,
            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "GitHub 更新仓库",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
                OutlinedTextField(
                    value = repoText,
                    onValueChange = { repoText = it },
                    placeholder = { Text("例如 owner/repo", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onSaveUpdateRepo(repoText) },
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("保存仓库", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onOpenRestore,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("导入备份", fontSize = 12.sp, color = StreamForgeLightColors.Slate700)
                    }
                    OutlinedButton(
                        onClick = onExportBackup,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("导出备份", fontSize = 12.sp, color = StreamForgeLightColors.Slate700)
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeProxySettingsDialog(
    initial: NativeProxyConfig,
    onDismiss: () -> Unit,
    onSave: (NativeProxyConfig) -> Unit,
) {
    var enabled by remember { mutableStateOf(initial.enabled) }
    var host by remember { mutableStateOf(initial.host) }
    var portStr by remember { mutableStateOf(initial.port.toString()) }
    var username by remember { mutableStateOf(initial.username) }
    var password by remember { mutableStateOf(initial.password) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "SOCKS5 代理设置",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StreamForgeLightColors.Slate900,
                )
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("代理主机", fontSize = 11.5.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = portStr,
                    onValueChange = { portStr = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("端口", fontSize = 11.5.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(10808, 7890, 1080, 2080).forEach { preset ->
                        Surface(
                            color = if (portStr == preset.toString()) StreamForgeLightColors.Violet50 else StreamForgeLightColors.Slate100,
                            border = BorderStroke(
                                1.dp,
                                if (portStr == preset.toString()) StreamForgeLightColors.Violet300 else StreamForgeLightColors.Slate200,
                            ),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { portStr = preset.toString() },
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(vertical = 5.dp),
                            ) {
                                Text(
                                    text = preset.toString(),
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (portStr == preset.toString()) StreamForgeLightColors.Violet800 else StreamForgeLightColors.Slate700,
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("用户名（可选）", fontSize = 11.5.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码（可选）", fontSize = 11.5.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val p = portStr.toIntOrNull()?.coerceIn(1, 65535) ?: 10808
                    onSave(
                        NativeProxyConfig(
                            enabled = enabled,
                            host = host.trim().ifBlank { "127.0.0.1" },
                            port = p,
                            username = username.trim(),
                            password = password,
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Violet600),
            ) {
                Text("保存并应用", fontSize = 12.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", fontSize = 12.sp, color = StreamForgeLightColors.Slate600)
            }
        },
    )
}

@Composable
private fun SegmentButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = if (selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.White,
        border = BorderStroke(
            1.dp,
            if (selected) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate200,
        ),
        shape = RoundedCornerShape(9.dp),
        modifier = modifier
            .height(36.dp)
            .clickable { onClick() },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (selected) StreamForgeLightColors.White else StreamForgeLightColors.Slate700,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SmallTag(
    text: String,
    bg: Color,
    fg: Color,
    border: Color,
) {
    Surface(
        color = bg,
        border = BorderStroke(0.5.dp, border),
        shape = RoundedCornerShape(5.dp),
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun EmptyCard(title: String, desc: String) {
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
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = StreamForgeLightColors.Slate800,
            )
            Text(
                text = desc,
                fontSize = 11.5.sp,
                color = StreamForgeLightColors.Slate500,
            )
        }
    }
}

private fun copyPlainText(context: Context, label: String, body: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, body))
    Toast.makeText(context, "已复制 $label", Toast.LENGTH_SHORT).show()
}

private fun sharePlainText(context: Context, title: String, body: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, body)
    }
    context.startActivity(Intent.createChooser(intent, title))
}
