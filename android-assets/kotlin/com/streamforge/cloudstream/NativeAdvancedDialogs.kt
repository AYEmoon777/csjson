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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import java.util.Locale
import kotlin.math.roundToInt

private fun copyTextWithToast(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "已复制：$label", Toast.LENGTH_SHORT).show()
}

// =============================================================================
// ITEM 7: Full Website Click Gesture Memory + Player Gesture Preferences Dialog
// =============================================================================

@Composable
fun NativeFullGestureMemoryDialog(
    snapshot: NativeAppSnapshot,
    currentDomain: String = "",
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var activeTab by remember { mutableIntStateOf(0) } // 0 = Website Click Gestures, 1 = Player Gesture Prefs

    // Tab 0 state: real website click gestures stored by InAppBrowserActivity / NativeBrowserPlugin
    var gestures by remember { mutableStateOf(NativeKeystoreAndBrainEngine.listSavedWebsiteGestures(context)) }
    var searchQuery by remember { mutableStateOf("") }
    var confirmClearAll by remember { mutableStateOf(false) }

    val domainNameMap = remember(snapshot) {
        val map = LinkedHashMap<String, String>()
        snapshot.workspaces.forEach { ws ->
            ws.sites.forEach { s ->
                val h = s.host.lowercase(Locale.US).removePrefix("www.")
                if (h.isNotBlank() && s.name.isNotBlank()) map[h] = s.name
            }
        }
        snapshot.memoryRecords.forEach { m ->
            val h = m.host.lowercase(Locale.US).removePrefix("www.")
            if (h.isNotBlank() && m.siteName.isNotBlank() && !map.containsKey(h)) map[h] = m.siteName
        }
        map
    }

    val filteredGestures = remember(gestures, searchQuery, currentDomain, domainNameMap) {
        val q = searchQuery.trim().lowercase(Locale.US)
        val base = if (q.isEmpty()) {
            gestures
        } else {
            gestures.filter { g ->
                val sName = (domainNameMap[g.domain] ?: "").lowercase(Locale.US)
                g.domain.lowercase(Locale.US).contains(q) ||
                    sName.contains(q) ||
                    g.srcHost.lowercase(Locale.US).contains(q) ||
                    g.selector.lowercase(Locale.US).contains(q)
            }
        }
        if (currentDomain.isBlank()) base
        else base.sortedWith(compareByDescending<NativeKeystoreAndBrainEngine.NativeSavedWebsiteGesture> { it.domain == currentDomain }
            .thenByDescending { it.updatedAt })
    }

    // Tab 1 state: player gesture preferences
    var mem by remember { mutableStateOf(NativeStore.getGestureMemory(context)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "手势行为记忆中心",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.Slate900,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = activeTab == 0,
                        onClick = {
                            activeTab = 0
                            gestures = NativeKeystoreAndBrainEngine.listSavedWebsiteGestures(context)
                        },
                        label = { Text("网页点击手势 (${gestures.size})", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        label = { Text("播放器手势偏好", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (activeTab == 0) {
                    Text(
                        text = "在内置浏览器中点击正片播放并捕获流后会自动记录坐标/元素手势，误触后可按网站单独清除，下次点播重新记录。",
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Slate500,
                        lineHeight = 15.sp,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "各网站记忆点击手势 (${gestures.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StreamForgeLightColors.Slate800,
                        )
                        if (gestures.size > 1) {
                            if (confirmClearAll) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Button(
                                        onClick = {
                                            confirmClearAll = false
                                            val removed = NativeKeystoreAndBrainEngine.clearAllWebsiteGestures(context)
                                            gestures = NativeKeystoreAndBrainEngine.listSavedWebsiteGestures(context)
                                            Toast.makeText(context, "已清空全部 $removed 个网站手势", Toast.LENGTH_SHORT).show()
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Rose600),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.height(28.dp),
                                    ) { Text("确认清空全部", fontSize = 10.5.sp) }
                                    OutlinedButton(
                                        onClick = { confirmClearAll = false },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.height(28.dp),
                                    ) { Text("取消", fontSize = 10.5.sp) }
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { confirmClearAll = true },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(28.dp),
                                ) { Text("清空全部", fontSize = 10.5.sp, color = StreamForgeLightColors.Rose600) }
                            }
                        }
                    }

                    if (gestures.size > 2) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            label = { Text("按站名、域名或选择器筛选...", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (gestures.isEmpty()) {
                        Surface(
                            color = StreamForgeLightColors.Slate50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "当前还没有任何已记住的网站点击手势。在内置浏览器中点击正片播放并捕获流后会自动记录。",
                                fontSize = 11.sp,
                                color = StreamForgeLightColors.Slate500,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    } else if (filteredGestures.isEmpty()) {
                        Text(
                            text = "未找到匹配「$searchQuery」的网站手势",
                            fontSize = 11.sp,
                            color = StreamForgeLightColors.Slate500,
                        )
                    } else {
                        filteredGestures.forEach { g ->
                            val siteName = domainNameMap[g.domain]
                            val isCurrent = currentDomain.isNotBlank() && g.domain == currentDomain
                            val timeText = NativeKeystoreAndBrainEngine.formatGestureTime(g.updatedAt)
                            Surface(
                                color = if (isCurrent) StreamForgeLightColors.Blue50 else StreamForgeLightColors.Slate50,
                                border = BorderStroke(1.dp, if (isCurrent) StreamForgeLightColors.Blue200 else StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 9.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = g.domain,
                                                fontSize = 11.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                color = StreamForgeLightColors.Slate900,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (!siteName.isNullOrBlank()) {
                                                Text(
                                                    text = siteName,
                                                    fontSize = 10.5.sp,
                                                    color = StreamForgeLightColors.Slate600,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (isCurrent) {
                                                Surface(
                                                    color = StreamForgeLightColors.Blue100,
                                                    shape = RoundedCornerShape(4.dp),
                                                ) {
                                                    Text(
                                                        text = "当前站",
                                                        fontSize = 9.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = StreamForgeLightColors.Blue700,
                                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = buildString {
                                                append(NativeKeystoreAndBrainEngine.formatSavedWebsiteGestureLabel(g))
                                                if (timeText.isNotBlank()) append(" · $timeText")
                                            },
                                            fontSize = 10.5.sp,
                                            color = StreamForgeLightColors.Slate500,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            NativeKeystoreAndBrainEngine.clearWebsiteGesture(context, g.domain)
                                            gestures = NativeKeystoreAndBrainEngine.listSavedWebsiteGestures(context)
                                            Toast.makeText(context, "已清除 ${g.domain} 的手势记忆", Toast.LENGTH_SHORT).show()
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.height(28.dp),
                                    ) {
                                        Text("清除", fontSize = 10.5.sp, color = StreamForgeLightColors.Rose600)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Tab 1: Player Gesture Preferences & Per-Host Speed Memory
                    Text(
                        text = "双击快进/后退步长：${mem.doubleTapSeekSec} 秒",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Slate800,
                    )
                    Slider(
                        value = mem.doubleTapSeekSec.toFloat(),
                        onValueChange = { mem = mem.copy(doubleTapSeekSec = it.roundToInt().coerceIn(5, 30)) },
                        valueRange = 5f..30f,
                        steps = 4,
                    )

                    Text(
                        text = "长按临时加速倍速：${String.format(Locale.US, "%.2f", mem.longPressSpeed)}x",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Slate800,
                    )
                    Slider(
                        value = mem.longPressSpeed,
                        onValueChange = { mem = mem.copy(longPressSpeed = (it * 4f).roundToInt() / 4f) },
                        valueRange = 1.5f..3.0f,
                        steps = 5,
                    )

                    Text(
                        text = "横向滑动进度灵敏度：${String.format(Locale.US, "%.2f", mem.swipeSeekSensitivity)}x",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Slate800,
                    )
                    Slider(
                        value = mem.swipeSeekSensitivity,
                        onValueChange = { mem = mem.copy(swipeSeekSensitivity = (it * 10f).roundToInt() / 10f) },
                        valueRange = 0.5f..2.0f,
                    )

                    Text(
                        text = "亮度/音量步进：亮度 ${String.format(Locale.US, "%.1f", mem.brightnessStep)}x · 音量 ${String.format(Locale.US, "%.1f", mem.volumeStep)}x",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Slate800,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Slider(
                            value = mem.brightnessStep,
                            onValueChange = { mem = mem.copy(brightnessStep = (it * 10f).roundToInt() / 10f) },
                            valueRange = 0.5f..2.0f,
                            modifier = Modifier.weight(1f),
                        )
                        Slider(
                            value = mem.volumeStep,
                            onValueChange = { mem = mem.copy(volumeStep = (it * 10f).roundToInt() / 10f) },
                            valueRange = 0.5f..2.0f,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Text(
                        text = "控制栏自动隐藏：${mem.autoHideControlsSec} 秒",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Slate800,
                    )
                    Slider(
                        value = mem.autoHideControlsSec.toFloat(),
                        onValueChange = { mem = mem.copy(autoHideControlsSec = it.roundToInt().coerceIn(2, 10)) },
                        valueRange = 2f..10f,
                        steps = 7,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("按站点记住常用播放倍速", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate800)
                        Switch(
                            checked = mem.rememberPerSiteSpeed,
                            onCheckedChange = { mem = mem.copy(rememberPerSiteSpeed = it) },
                        )
                    }

                    if (mem.preferredSpeedByHost.isNotEmpty()) {
                        Surface(
                            color = StreamForgeLightColors.Slate50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("已记忆 ${mem.preferredSpeedByHost.size} 个站点倍速", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                                    TextButton(
                                        onClick = { mem = mem.copy(preferredSpeedByHost = emptyMap()) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    ) { Text("清空倍速", fontSize = 10.5.sp, color = StreamForgeLightColors.Rose600) }
                                }
                                mem.preferredSpeedByHost.entries.take(8).forEach { (h, spd) ->
                                    Text("· $h -> ${spd}x", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = StreamForgeLightColors.Slate600)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (activeTab == 1) {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    shape = RoundedCornerShape(8.dp),
                    onClick = {
                        NativeStore.saveGestureMemory(context, mem)
                        Toast.makeText(context, "播放器手势记忆已保存并生效", Toast.LENGTH_SHORT).show()
                        onDismiss()
                    },
                ) {
                    Text("保存手势偏好", fontSize = 11.5.sp)
                }
            } else {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    shape = RoundedCornerShape(8.dp),
                    onClick = onDismiss,
                ) {
                    Text("完成", fontSize = 11.5.sp)
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (activeTab == 1) {
                    TextButton(
                        onClick = {
                            mem = NativeGestureMemory()
                            NativeStore.saveGestureMemory(context, mem)
                            Toast.makeText(context, "已恢复默认手势配置", Toast.LENGTH_SHORT).show()
                        },
                    ) { Text("恢复默认", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate500) }
                }
                TextButton(onClick = onDismiss) {
                    Text("关闭", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
                }
            }
        },
    )
}

// =============================================================================
// ITEM 8: Real On-Device RSA-2048 X.509v3 + PKCS#12 Binary Keystore Generator
// =============================================================================

@Composable
fun NativeFullKeystoreGeneratorDialog(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var alias by remember { mutableStateOf("cloudstream_forge") }
    var password by remember { mutableStateOf(NativeStore.generateSecurePassword(20)) }
    var cn by remember { mutableStateOf("CloudStreamForge") }
    var org by remember { mutableStateOf("Personal") }
    var validityDays by remember { mutableStateOf("10000") }
    var generating by remember { mutableStateOf(false) }
    var generated by remember { mutableStateOf<NativeKeystoreAndBrainEngine.NativeGeneratedKeystore?>(null) }
    var errorMsg by remember { mutableStateOf("") }
    var showCliReference by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!generating) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Android 永久签名证书生成器 (.p12)",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.Slate900,
                )
                Text(
                    text = "100% 在手机本地签发真 RSA-2048 PKCS#12 证书（不上传任何服务器），彻底解决覆盖安装冲突",
                    fontSize = 10.5.sp,
                    color = StreamForgeLightColors.Slate500,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = alias,
                        onValueChange = { alias = it },
                        label = { Text("别名 Alias", fontSize = 10.5.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = validityDays,
                        onValueChange = { validityDays = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("有效期(天)", fontSize = 10.5.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(0.75f),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("签名密码 (Store & Key, >=6位)", fontSize = 10.5.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        enabled = !generating,
                        onClick = { password = NativeStore.generateSecurePassword(20) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(40.dp),
                    ) { Text("随机", fontSize = 11.sp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = cn,
                        onValueChange = { cn = it },
                        label = { Text("通用名 CN", fontSize = 10.5.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = org,
                        onValueChange = { org = it },
                        label = { Text("组织 O", fontSize = 10.5.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }

                Button(
                    enabled = !generating,
                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        errorMsg = ""
                        generating = true
                        val cfg = NativeKeystoreConfig(
                            alias = alias.trim(),
                            storePassword = password.trim(),
                            keyPassword = password.trim(),
                            cn = cn.trim(),
                            org = org.trim(),
                            validityDays = validityDays.toIntOrNull() ?: 10000,
                        )
                        scope.launch {
                            val res = withContext(Dispatchers.Default) {
                                NativeKeystoreAndBrainEngine.generateRealAndroidKeystore(context, cfg)
                            }
                            generating = false
                            res.onSuccess { ks ->
                                generated = ks
                                Toast.makeText(context, "已在本机生成真 .p12 证书（已回读验签通过）", Toast.LENGTH_LONG).show()
                            }.onFailure { err ->
                                errorMsg = err.message ?: "生成失败"
                            }
                        }
                    },
                ) {
                    Text(
                        text = if (generating) "本机生成 RSA-2048 证书中..." else if (generated == null) "在手机本地一键生成真 .p12 证书" else "重新生成新证书",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (errorMsg.isNotBlank()) {
                    Text(errorMsg, fontSize = 11.sp, color = StreamForgeLightColors.Rose600)
                }

                val ks = generated
                if (ks != null) {
                    Surface(
                        color = StreamForgeLightColors.Emerald50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = "✓ 已在本机生成完毕：${ks.filename} (${NativeStore.formatBytes(ks.byteSize.toLong())})",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = StreamForgeLightColors.Emerald700,
                            )
                            Text(
                                text = "有效期：${ks.validFrom} ～ ${ks.validTo}",
                                fontSize = 10.5.sp,
                                color = StreamForgeLightColors.Slate700,
                            )
                            Text(
                                text = "SHA-256 指纹：${ks.sha256Fingerprint}",
                                fontSize = 9.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = StreamForgeLightColors.Slate600,
                            )
                            Button(
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    NativeKeystoreAndBrainEngine.exportKeystoreFile(context, ks).onSuccess { msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    }.onFailure { err ->
                                        Toast.makeText(context, "保存失败：${err.message}", Toast.LENGTH_LONG).show()
                                    }
                                },
                            ) {
                                Text("下载/保存 .p12 证书文件备份", fontSize = 11.5.sp)
                            }
                        }
                    }

                    Text(
                        text = "依次粘贴下面 4 个 GitHub Repository Secrets（之后即可永久覆盖安装）：",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Slate800,
                    )

                    listOf(
                        Triple("ANDROID_KEYSTORE_BASE64", ks.base64, "${ks.base64.take(40)}... (${ks.base64.length} 字符)"),
                        Triple("ANDROID_KEYSTORE_PASSWORD", ks.password, ks.password),
                        Triple("ANDROID_KEY_ALIAS", ks.alias, ks.alias),
                        Triple("ANDROID_KEY_PASSWORD", ks.password, ks.password),
                    ).forEach { (secretName, secretVal, preview) ->
                        Surface(
                            color = StreamForgeLightColors.Slate50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(secretName, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = StreamForgeLightColors.Blue700)
                                    Text(preview, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = StreamForgeLightColors.Slate600, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = { copyTextWithToast(context, secretName, secretVal) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(28.dp),
                                ) { Text("复制值", fontSize = 10.5.sp) }
                            }
                        }
                    }
                }

                TextButton(
                    onClick = { showCliReference = !showCliReference },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = if (showCliReference) "收起 keytool 命令行参考" else "展开 keytool 命令行参考（电脑端备用）",
                        fontSize = 11.sp,
                        color = StreamForgeLightColors.Slate500,
                    )
                }
                if (showCliReference) {
                    val (cmdText, _) = remember(alias, password, cn, org, validityDays) {
                        NativeStore.buildKeystoreCommandsAndSecrets(
                            NativeKeystoreConfig(
                                alias = alias.trim().ifBlank { "cloudstream_forge" },
                                storePassword = password.trim().ifBlank { "ChangeMe123456" },
                                keyPassword = password.trim().ifBlank { "ChangeMe123456" },
                                cn = cn.trim().ifBlank { "CloudStreamForge" },
                                org = org.trim().ifBlank { "Personal" },
                                validityDays = validityDays.toIntOrNull() ?: 10000,
                            )
                        )
                    }
                    Surface(
                        color = StreamForgeLightColors.Slate50,
                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = cmdText,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = StreamForgeLightColors.Slate700,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                shape = RoundedCornerShape(8.dp),
                enabled = !generating,
                onClick = onDismiss,
            ) { Text("完成", fontSize = 11.5.sp) }
        },
    )
}

// =============================================================================
// ITEM 9: Full SmartBrain Dialog (Health + DNA Transfer Learning + HostTransportPolicy)
// =============================================================================

@Composable
fun NativeFullSmartBrainDialog(
    snapshot: NativeAppSnapshot,
    activeWorkspaceId: String,
    onDismiss: () -> Unit,
    onOptimized: (NativeAppSnapshot, String) -> Unit,
    onJumpToVerifyQueue: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableIntStateOf(0) } // 0 = Health, 1 = DNA Transfer Learning, 2 = Host Transport Policies
    var report by remember(snapshot) { mutableStateOf(NativeStore.analyzeSmartBrain(context)) }
    var policies by remember { mutableStateOf(NativeKeystoreAndBrainEngine.listHostTransportPolicies()) }
    var running by remember { mutableStateOf(false) }
    var probingSiteId by remember { mutableStateOf("") }
    var liveHtmlCache by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    val activeWs = remember(snapshot, activeWorkspaceId) {
        snapshot.workspaces.firstOrNull { it.id == activeWorkspaceId } ?: snapshot.workspaces.firstOrNull()
    }
    val transferMatches = remember(activeWs, snapshot.memoryRecords, liveHtmlCache) {
        val sites = activeWs?.sites.orEmpty()
        sites.map { site ->
            val html = liveHtmlCache[site.id]
            val dna = NativeKeystoreAndBrainEngine.extractDnaFromJson(site.rawJson, html)
            val match = NativeKeystoreAndBrainEngine.findSimilarSiteMemory(snapshot.memoryRecords, site, html)
            Triple(site, dna, match)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "智能大脑引擎中心 (SmartBrain)",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.Slate900,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    FilterChip(
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        label = { Text("健康 (${report.healthScore})", fontSize = 10.5.sp) },
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        label = { Text("基因迁移", fontSize = 10.5.sp) },
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = activeTab == 2,
                        onClick = {
                            activeTab = 2
                            policies = NativeKeystoreAndBrainEngine.listHostTransportPolicies()
                        },
                        label = { Text("传输策略 (${policies.size})", fontSize = 10.5.sp) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (activeTab) {
                    0 -> {
                        Surface(
                            color = StreamForgeLightColors.Blue50,
                            border = BorderStroke(1.dp, StreamForgeLightColors.Blue200),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "站点健康指数：${report.healthScore} / 100",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = StreamForgeLightColors.Blue700,
                                )
                                Text(
                                    text = "启用站点 ${report.enabledSites}/${report.totalSites} · 可播已验 ${report.verifiedPlayableSites} · CMS 缓存 ${report.cmsCachedSites}",
                                    fontSize = 11.sp,
                                    color = StreamForgeLightColors.Slate700,
                                )
                                Text(
                                    text = "记忆库已验 ${report.memoryVerifiedCount}/${report.memoryCount} · 观看历史 ${report.historyCount}（已完播 ${report.completedHistoryCount}）",
                                    fontSize = 10.5.sp,
                                    color = StreamForgeLightColors.Slate600,
                                )
                            }
                        }
                        report.recommendations.forEach { rec ->
                            val bg = when (rec.severity) {
                                "warn" -> StreamForgeLightColors.Amber50
                                "ok" -> StreamForgeLightColors.Emerald50
                                else -> StreamForgeLightColors.Slate50
                            }
                            val border = when (rec.severity) {
                                "warn" -> StreamForgeLightColors.Amber200
                                "ok" -> StreamForgeLightColors.Emerald200
                                else -> StreamForgeLightColors.Slate200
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
                                    Text(rec.title, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate900)
                                    Text(rec.detail, fontSize = 10.5.sp, color = StreamForgeLightColors.Slate600, lineHeight = 14.sp)
                                }
                            }
                        }
                    }

                    1 -> {
                        Text(
                            text = "提取各站点结构 DNA（CMS 家族 / 播放器指纹 / iframe 外链 / 搜索结构 / DOM 骨架），与历史记忆库比对相似度（>=60%）并安全迁移已验规则。",
                            fontSize = 10.5.sp,
                            color = StreamForgeLightColors.Slate500,
                            lineHeight = 14.sp,
                        )
                        val matchCount = transferMatches.count { it.third != null }
                        if (activeWs != null && matchCount > 0) {
                            Button(
                                enabled = !running,
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    running = true
                                    scope.launch {
                                        var latest = snapshot
                                        var applied = 0
                                        withContext(Dispatchers.IO) {
                                            transferMatches.forEach { (site, _, match) ->
                                                if (match != null) {
                                                    latest = NativeKeystoreAndBrainEngine.applyTransferLearningRecipe(context, activeWs.id, site, match)
                                                    applied++
                                                }
                                            }
                                        }
                                        running = false
                                        report = NativeStore.analyzeSmartBrain(context)
                                        onOptimized(latest, "跨站基因迁移完成：已为 $applied 个站点注入同构规则")
                                    }
                                },
                            ) {
                                Text("一键批量迁移全部 $matchCount 个匹配站点", fontSize = 11.5.sp)
                            }
                        }

                        if (transferMatches.isEmpty()) {
                            Text("当前仓库暂无站点", fontSize = 11.sp, color = StreamForgeLightColors.Slate500)
                        } else {
                            transferMatches.forEach { (site, dna, match) ->
                                Surface(
                                    color = if (match != null) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Slate50,
                                    border = BorderStroke(1.dp, if (match != null) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Slate200),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "${site.name} (${site.host})",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = StreamForgeLightColors.Slate900,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            OutlinedButton(
                                                enabled = probingSiteId.isEmpty() && !running,
                                                onClick = {
                                                    probingSiteId = site.id
                                                    scope.launch {
                                                        val res = withContext(Dispatchers.IO) {
                                                            NativeKeystoreAndBrainEngine.fetchSiteHtmlForDebug(site, site.baseUrl)
                                                        }
                                                        probingSiteId = ""
                                                        if (res.ok && res.html.isNotBlank()) {
                                                            liveHtmlCache = liveHtmlCache + (site.id to res.html)
                                                            Toast.makeText(context, "已抓取 ${site.name} 实时源码并更新 DNA", Toast.LENGTH_SHORT).show()
                                                        } else {
                                                            Toast.makeText(context, "抓取失败：${res.error}", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                                modifier = Modifier.height(26.dp),
                                            ) {
                                                Text(if (probingSiteId == site.id) "提取中" else "实时DNA", fontSize = 10.sp)
                                            }
                                        }
                                        Text(
                                            text = "DNA：CMS=${dna.cmsFamily} · 搜索=${dna.searchFamily}${if (dna.playerSignatures.isNotEmpty()) " · 播放器=${dna.playerSignatures.joinToString(",")}" else ""}",
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = StreamForgeLightColors.Slate600,
                                        )
                                        if (match != null && activeWs != null) {
                                            Text(
                                                text = "匹配供体：${match.donor.host}（相似度 ${match.score}% · ${match.matchedTraits.joinToString(" / ")}）",
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = StreamForgeLightColors.Emerald700,
                                            )
                                            Button(
                                                enabled = !running,
                                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                                modifier = Modifier.height(28.dp),
                                                onClick = {
                                                    running = true
                                                    scope.launch {
                                                        val updated = withContext(Dispatchers.IO) {
                                                            NativeKeystoreAndBrainEngine.applyTransferLearningRecipe(context, activeWs.id, site, match)
                                                        }
                                                        running = false
                                                        onOptimized(updated, "已将 ${match.donor.host} 的基因规则迁移至 ${site.name}")
                                                    }
                                                },
                                            ) { Text("迁移此站基因规则", fontSize = 10.5.sp) }
                                        } else {
                                            Text(
                                                text = "暂无相似度 >=60% 的历史供体（可点右上「实时DNA」抓取源码增强匹配）",
                                                fontSize = 10.sp,
                                                color = StreamForgeLightColors.Slate500,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Text(
                            text = "当站点 HTTP 直连受阻或触发人机验证时，智能大脑会自动在 30 分钟内将该域名标记为 webview-first，避免重复超时。",
                            fontSize = 10.5.sp,
                            color = StreamForgeLightColors.Slate500,
                            lineHeight = 14.sp,
                        )
                        if (policies.isNotEmpty()) {
                            OutlinedButton(
                                onClick = {
                                    val cleared = NativeKeystoreAndBrainEngine.clearHostTransportPolicies()
                                    policies = emptyList()
                                    Toast.makeText(context, "已清空 $cleared 条域名传输策略", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("清空全部传输策略缓存", fontSize = 11.sp, color = StreamForgeLightColors.Rose600) }
                        }
                        if (policies.isEmpty()) {
                            Surface(
                                color = StreamForgeLightColors.Slate50,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "当前暂无已记录的域名传输策略。使用深度调试台抓源码或剧集直解后将自动学习各站传输策略。",
                                    fontSize = 11.sp,
                                    color = StreamForgeLightColors.Slate500,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        } else {
                            policies.forEach { p ->
                                val isWv = p.policy == "webview-first"
                                Surface(
                                    color = if (isWv) StreamForgeLightColors.Amber50 else StreamForgeLightColors.Emerald50,
                                    border = BorderStroke(1.dp, if (isWv) StreamForgeLightColors.Amber200 else StreamForgeLightColors.Emerald200),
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
                                        ) {
                                            Text(p.domain, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                            Text(
                                                text = if (isWv) "webview-first" else "http-race",
                                                fontSize = 10.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (isWv) StreamForgeLightColors.Amber700 else StreamForgeLightColors.Emerald700,
                                            )
                                        }
                                        Text(
                                            text = "${p.reason} · ${NativeKeystoreAndBrainEngine.formatGestureTime(p.updatedAt)}",
                                            fontSize = 10.sp,
                                            color = StreamForgeLightColors.Slate600,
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
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (activeTab == 0) {
                    OutlinedButton(
                        enabled = !running,
                        shape = RoundedCornerShape(8.dp),
                        onClick = {
                            onDismiss()
                            onJumpToVerifyQueue()
                        },
                    ) { Text("去批量验播", fontSize = 11.sp) }
                    Button(
                        enabled = !running,
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        onClick = {
                            running = true
                            scope.launch {
                                val (msg, updatedSnap) = withContext(Dispatchers.IO) {
                                    NativeStore.applySmartBrainAutoOptimize(context, activeWorkspaceId)
                                }
                                running = false
                                report = NativeStore.analyzeSmartBrain(context)
                                onOptimized(updatedSnap, msg)
                            }
                        },
                    ) { Text(if (running) "优化中..." else "一键智能优化", fontSize = 11.5.sp) }
                } else {
                    Button(
                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                        shape = RoundedCornerShape(8.dp),
                        onClick = onDismiss,
                    ) { Text("完成", fontSize = 11.5.sp) }
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !running, onClick = onDismiss) {
                Text("关闭", fontSize = 11.5.sp, color = StreamForgeLightColors.Slate700)
            }
        },
    )
}

// =============================================================================
// ITEM 10: Deep Extractor Workbench Studio Dialog
// Custom Headers/Cookie + Live HTML Preview + CSS/Regex Tester + Multi-Search Prober + Fast Episode Decrypt
// =============================================================================

@Composable
fun NativeDeepExtractorWorkbenchDialog(
    workspaceId: String,
    initialSite: NativeSiteItem,
    allSitesInWorkspace: List<NativeSiteItem>,
    onSiteUpdated: (NativeAppSnapshot, String) -> Unit,
    onPlayDirectStream: (streamUrl: String, title: String, referer: String, useProxy: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedSiteId by remember(initialSite.id) { mutableStateOf(initialSite.id) }
    val site = allSitesInWorkspace.firstOrNull { it.id == selectedSiteId } ?: initialSite
    var activeTab by remember { mutableIntStateOf(0) } // 0=Headers, 1=HTML+Selector, 2=Categories, 3=SearchProbe, 4=Linked+FastDecrypt

    // Tab 0: Custom Headers / Cookie
    val initHttpCfg = remember(site.id, site.rawJson) { NativeKeystoreAndBrainEngine.getSiteCustomHttpConfig(site) }
    var cookieInput by remember(site.id) { mutableStateOf(initHttpCfg.cookie) }
    var uaInput by remember(site.id) { mutableStateOf(initHttpCfg.userAgent) }
    var refererInput by remember(site.id) { mutableStateOf(initHttpCfg.referer) }
    var headersJsonInput by remember(site.id) { mutableStateOf(initHttpCfg.headersJson) }
    var headerError by remember { mutableStateOf("") }

    // Tab 1: Live HTML Preview & Online CSS/Regex Tester
    var debugUrlInput by remember(site.id) { mutableStateOf(site.baseUrl) }
    var fetchingHtml by remember { mutableStateOf(false) }
    var htmlResult by remember(site.id) { mutableStateOf<NativeKeystoreAndBrainEngine.NativeHtmlFetchResult?>(null) }
    var htmlFilterQuery by remember { mutableStateOf("") }
    var ruleMode by remember { mutableStateOf("css") } // "css" | "regex"
    var rulePattern by remember { mutableStateOf("a[href]") }
    var ruleResult by remember { mutableStateOf<NativeKeystoreAndBrainEngine.RuleTestResult?>(null) }

    // Tab 2: Site Categories Editor & Proofreading
    var siteCategories by remember(site.id, site.rawJson) {
        mutableStateOf(NativeKeystoreAndBrainEngine.readSiteCategories(site))
    }
    var newCatName by remember(site.id) { mutableStateOf("") }
    var newCatPath by remember(site.id) { mutableStateOf("") }
    var catStatusNote by remember(site.id) { mutableStateOf("") }

    // Tab 3: Multi-Search-Catalog Candidate Prober
    var searchKeyword by remember { mutableStateOf("斗罗") }
    var probingSearch by remember { mutableStateOf(false) }
    var searchProbes by remember(site.id) { mutableStateOf<List<NativeKeystoreAndBrainEngine.SearchCandidateProbeResult>>(emptyList()) }

    // Tab 4: Linked Single-VOD Multi-Line Verifier + Fast Episode Direct Decrypt Pipeline
    var linkedVodTitle by remember(site.id) { mutableStateOf("") }
    var linkedDetailUrl by remember(site.id) { mutableStateOf("") }
    var testingLinkedVod by remember { mutableStateOf(false) }
    var linkedVodReport by remember(site.id) { mutableStateOf<NativeKeystoreAndBrainEngine.LinkedVodTestReport?>(null) }
    var selectedLinkedLineIdx by remember(site.id) { mutableIntStateOf(0) }
    var episodeUrlInput by remember(site.id) { mutableStateOf(site.baseUrl) }
    var decrypting by remember { mutableStateOf(false) }
    var decryptReport by remember(site.id) { mutableStateOf<NativeKeystoreAndBrainEngine.FastEpisodePipelineReport?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StreamForgeLightColors.White,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "提取工坊深度调试台 · ${site.name}",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = StreamForgeLightColors.Slate900,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (allSitesInWorkspace.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        allSitesInWorkspace.take(12).forEach { s ->
                            FilterChip(
                                selected = s.id == site.id,
                                onClick = { selectedSiteId = s.id },
                                label = { Text(s.name.take(10), fontSize = 10.sp) },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(
                        0 to "Headers/Cookie",
                        1 to "源码&规则测试",
                        2 to "分类管理(${siteCategories.size})",
                        3 to "多搜索嗅探",
                        4 to "单部联测&直解",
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (activeTab) {
                    0 -> {
                        Text(
                            text = "为「${site.name}」配置专属请求头与 Cookie，后续源码抓取、搜索探测与极速直解均自动携带。",
                            fontSize = 10.5.sp,
                            color = StreamForgeLightColors.Slate500,
                        )
                        OutlinedTextField(
                            value = cookieInput,
                            onValueChange = { cookieInput = it },
                            label = { Text("自定义 Cookie", fontSize = 10.5.sp) },
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = uaInput,
                            onValueChange = { uaInput = it },
                            label = { Text("自定义 User-Agent（留空使用移动端 Chrome）", fontSize = 10.5.sp) },
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = refererInput,
                            onValueChange = { refererInput = it },
                            label = { Text("自定义 Referer（留空默认站点主域名）", fontSize = 10.5.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = headersJsonInput,
                            onValueChange = { headersJsonInput = it },
                            label = { Text("扩展 Headers JSON（如 {\"X-Requested-With\":\"XMLHttpRequest\"}）", fontSize = 10.5.sp) },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (headerError.isNotBlank()) {
                            Text(headerError, fontSize = 11.sp, color = StreamForgeLightColors.Rose600)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    headerError = ""
                                    val res = NativeKeystoreAndBrainEngine.saveSiteCustomHttpConfig(
                                        context = context,
                                        workspaceId = workspaceId,
                                        siteId = site.id,
                                        cookie = cookieInput,
                                        userAgent = uaInput,
                                        referer = refererInput,
                                        headersJson = headersJsonInput,
                                    )
                                    res.onSuccess { updated ->
                                        onSiteUpdated(updated, "已保存 ${site.name} 的自定义 Headers/Cookie")
                                    }.onFailure { err ->
                                        headerError = err.message ?: "保存失败"
                                    }
                                },
                            ) { Text("保存请求头配置", fontSize = 11.5.sp) }
                            OutlinedButton(
                                onClick = {
                                    cookieInput = ""
                                    uaInput = ""
                                    refererInput = ""
                                    headersJsonInput = ""
                                    NativeKeystoreAndBrainEngine.saveSiteCustomHttpConfig(context, workspaceId, site.id, "", "", "", "")
                                        .onSuccess { updated -> onSiteUpdated(updated, "已清空自定义请求头") }
                                },
                            ) { Text("清空", fontSize = 11.sp) }
                        }
                    }

                    1 -> {
                        OutlinedTextField(
                            value = debugUrlInput,
                            onValueChange = { debugUrlInput = it },
                            label = { Text("目标页面 URL（首页/详情页/分类页）", fontSize = 10.5.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                enabled = !fetchingHtml,
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    fetchingHtml = true
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            NativeKeystoreAndBrainEngine.fetchSiteHtmlForDebug(site, debugUrlInput)
                                        }
                                        fetchingHtml = false
                                        htmlResult = res
                                        if (res.ok && rulePattern.isNotBlank()) {
                                            ruleResult = NativeKeystoreAndBrainEngine.testRuleOnHtml(res.html, res.finalUrl, rulePattern, ruleMode)
                                        }
                                    }
                                },
                            ) { Text(if (fetchingHtml) "抓取中..." else "抓取源码 HTML", fontSize = 11.5.sp) }
                            if (htmlResult != null && htmlResult!!.html.isNotBlank()) {
                                OutlinedButton(
                                    onClick = { copyTextWithToast(context, "页面源码 HTML", htmlResult!!.html.take(60_000)) },
                                ) { Text("复制源码", fontSize = 11.sp) }
                            }
                        }

                        val hRes = htmlResult
                        if (hRes != null) {
                            Surface(
                                color = if (hRes.ok) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Amber50,
                                border = BorderStroke(1.dp, if (hRes.ok) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Amber200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "HTTP ${hRes.statusCode} · ${hRes.html.length} 字符 · ${hRes.elapsedMs}ms${if (hRes.challengeDetected) " · 疑似人机验证" else ""}",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (hRes.error.isNotBlank()) {
                                        Text(hRes.error, fontSize = 10.sp, color = StreamForgeLightColors.Rose600)
                                    }
                                }
                            }

                            if (hRes.html.isNotBlank()) {
                                OutlinedTextField(
                                    value = htmlFilterQuery,
                                    onValueChange = { htmlFilterQuery = it },
                                    label = { Text("源码关键词定位（可选，如 player_aaaa / m3u8）", fontSize = 10.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                val previewSnippet = remember(hRes.html, htmlFilterQuery) {
                                    val q = htmlFilterQuery.trim()
                                    if (q.isEmpty()) {
                                        hRes.html.take(2200)
                                    } else {
                                        val idx = hRes.html.indexOf(q, ignoreCase = true)
                                        if (idx < 0) "未在源码中找到「$q」"
                                        else {
                                            val start = (idx - 200).coerceAtLeast(0)
                                            val end = (idx + 1400).coerceAtMost(hRes.html.length)
                                            "...${hRes.html.substring(start, end)}..."
                                        }
                                    }
                                }
                                Surface(
                                    color = StreamForgeLightColors.Slate50,
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = previewSnippet,
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = StreamForgeLightColors.Slate700,
                                        maxLines = 10,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(7.dp),
                                    )
                                }
                            }
                        }

                        HorizontalDivider()
                        Text("在线 CSS 选择器 / 正则表达式规则验证器", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = ruleMode == "css", onClick = { ruleMode = "css" }, label = { Text("CSS 选择器", fontSize = 10.5.sp) })
                            FilterChip(selected = ruleMode == "regex", onClick = { ruleMode = "regex" }, label = { Text("正则表达式", fontSize = 10.5.sp) })
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf(
                                Triple("片目链接", "css", "a[href*=vod]"),
                                Triple("Iframe", "css", "iframe[src]"),
                                Triple("图片封面", "css", "img[data-original]"),
                                Triple("M3U8正则", "regex", "(https?:\\\\?/\\\\?/[^\"'\\s<>]+?\\.m3u8[^\"'\\s<>]*)"),
                                Triple("player_aaaa", "regex", "player_aaaa\\s*=\\s*(\\{[\\s\\S]{0,600}?\\})"),
                            ).forEach { (lbl, m, p) ->
                                OutlinedButton(
                                    onClick = {
                                        ruleMode = m
                                        rulePattern = p
                                    },
                                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp),
                                ) { Text(lbl, fontSize = 10.sp) }
                            }
                        }
                        OutlinedTextField(
                            value = rulePattern,
                            onValueChange = { rulePattern = it },
                            label = { Text(if (ruleMode == "css") "CSS 选择器（如 a.title / div.item）" else "正则表达式（支持捕获组 1）", fontSize = 10.5.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            enabled = htmlResult != null && htmlResult!!.html.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val hr = htmlResult ?: return@Button
                                ruleResult = NativeKeystoreAndBrainEngine.testRuleOnHtml(hr.html, hr.finalUrl, rulePattern, ruleMode)
                            },
                        ) { Text("立即在线验证规则", fontSize = 11.5.sp) }

                        val rRes = ruleResult
                        if (rRes != null) {
                            if (!rRes.ok) {
                                Text(rRes.error, fontSize = 11.sp, color = StreamForgeLightColors.Rose600)
                            } else {
                                Text("命中 ${rRes.matchCount} 条结果（展示前 15 条）：", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Emerald700)
                                rRes.items.take(15).forEach { item ->
                                    Surface(
                                        color = StreamForgeLightColors.Slate50,
                                        border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(modifier = Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text("#${item.index} ${item.text}", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                                            if (item.attrValue.isNotBlank()) {
                                                Text(item.attrValue, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace, color = StreamForgeLightColors.Blue700, maxLines = 2)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    2 -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "已提取片库分类 (${siteCategories.size})",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = StreamForgeLightColors.Slate900,
                            )
                            OutlinedButton(
                                border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp),
                                onClick = {
                                    val (cleaned, removed) = NativeKeystoreAndBrainEngine.proofreadSiteCategories(siteCategories, site.name)
                                    siteCategories = cleaned
                                    val updated = NativeKeystoreAndBrainEngine.saveSiteCategories(context, workspaceId, site.id, cleaned)
                                    catStatusNote = if (removed > 0) {
                                        "已除错校对：剔除 $removed 个干扰或重复项，保留 ${cleaned.size} 个有效分类"
                                    } else {
                                        "校对完成：当前 ${cleaned.size} 个分类均为有效栏目"
                                    }
                                    onSiteUpdated(updated, catStatusNote)
                                },
                            ) {
                                Text("除错校对", fontSize = 10.5.sp, color = StreamForgeLightColors.Emerald700)
                            }
                        }

                        if (catStatusNote.isNotBlank()) {
                            Surface(
                                color = StreamForgeLightColors.Emerald50,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = catStatusNote,
                                    fontSize = 10.5.sp,
                                    color = StreamForgeLightColors.Emerald700,
                                    modifier = Modifier.padding(8.dp),
                                )
                            }
                        }

                        if (siteCategories.isEmpty()) {
                            Surface(
                                color = StreamForgeLightColors.Slate50,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "当前站点暂无分类规则，可在下方手动添加（如「国产剧」 + 「/vodtype/13.html」）。",
                                    fontSize = 10.5.sp,
                                    color = StreamForgeLightColors.Slate500,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        } else {
                            siteCategories.forEachIndexed { idx, cat ->
                                Surface(
                                    color = StreamForgeLightColors.White,
                                    border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 9.dp, vertical = 7.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(cat.name, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate900)
                                                Surface(
                                                    color = StreamForgeLightColors.Blue50,
                                                    shape = RoundedCornerShape(4.dp),
                                                ) {
                                                    Text(
                                                        text = cat.tvType,
                                                        fontSize = 9.5.sp,
                                                        color = StreamForgeLightColors.Blue700,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                    )
                                                }
                                            }
                                            Text(
                                                text = cat.path,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = StreamForgeLightColors.Slate500,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = "移除",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = StreamForgeLightColors.Rose600,
                                            modifier = Modifier
                                                .clickable {
                                                    val next = siteCategories.filterIndexed { i, _ -> i != idx }
                                                    siteCategories = next
                                                    val updated = NativeKeystoreAndBrainEngine.saveSiteCategories(context, workspaceId, site.id, next)
                                                    catStatusNote = "已移除分类「${cat.name}」"
                                                    onSiteUpdated(updated, catStatusNote)
                                                }
                                                .padding(horizontal = 6.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider()
                        Text("新增自定义分类", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = StreamForgeLightColors.Slate700)
                        OutlinedTextField(
                            value = newCatName,
                            onValueChange = { newCatName = it },
                            label = { Text("分类名（如 国产剧、美剧）", fontSize = 10.5.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = newCatPath,
                            onValueChange = { newCatPath = it },
                            label = { Text("路径（如 /vodtype/13.html）", fontSize = 10.5.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            enabled = newCatName.isNotBlank() && newCatPath.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val cleanName = newCatName.trim()
                                val rawPath = newCatPath.trim()
                                val normPath = if (rawPath.startsWith("http", ignoreCase = true) || rawPath.startsWith("/")) rawPath else "/$rawPath"
                                val tv = NativeKeystoreAndBrainEngine.classifyTvType(cleanName, normPath)
                                val next = siteCategories + NativeKeystoreAndBrainEngine.NativeSiteCategory(cleanName, normPath, tv)
                                siteCategories = next
                                newCatName = ""
                                newCatPath = ""
                                val updated = NativeKeystoreAndBrainEngine.saveSiteCategories(context, workspaceId, site.id, next)
                                catStatusNote = "已添加分类「$cleanName」($tv)"
                                onSiteUpdated(updated, catStatusNote)
                            },
                        ) {
                            Text("添加分类并保存", fontSize = 11.5.sp)
                        }
                    }

                    3 -> {
                        Text(
                            text = "按当前站点 CMS 家族自动生成多套搜索目录候选，批量探测并对比真实命中片目数，一键切换最优模板。",
                            fontSize = 10.5.sp,
                            color = StreamForgeLightColors.Slate500,
                        )
                        OutlinedTextField(
                            value = searchKeyword,
                            onValueChange = { searchKeyword = it },
                            label = { Text("搜索验证关键词（如 斗罗 / 海贼 / 进击）", fontSize = 10.5.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            enabled = !probingSearch && searchKeyword.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                probingSearch = true
                                scope.launch {
                                    val results = withContext(Dispatchers.IO) {
                                        NativeKeystoreAndBrainEngine.probeSearchCatalogCandidates(site, searchKeyword)
                                    }
                                    probingSearch = false
                                    searchProbes = results
                                }
                            },
                        ) { Text(if (probingSearch) "批量嗅探探测中..." else "一键批量嗅探可用搜索目录", fontSize = 11.5.sp) }

                        searchProbes.forEach { cand ->
                            Surface(
                                color = if (cand.ok) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Slate50,
                                border = BorderStroke(1.dp, if (cand.ok) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("${cand.label} · 命中 ${cand.hitCount} 条", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                        Text("HTTP ${cand.statusCode} · ${cand.elapsedMs}ms", fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                    }
                                    Text(cand.template, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = StreamForgeLightColors.Blue700)
                                    if (cand.sampleTitles.isNotEmpty()) {
                                        Text("样本：${cand.sampleTitles.joinToString(" / ")}", fontSize = 10.sp, color = StreamForgeLightColors.Slate600)
                                    } else if (cand.error.isNotBlank()) {
                                        Text(cand.error, fontSize = 10.sp, color = StreamForgeLightColors.Rose600)
                                    }
                                    if (cand.ok) {
                                        Button(
                                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Emerald600),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                            modifier = Modifier.height(28.dp),
                                            onClick = {
                                                val updated = NativeStore.patchSiteRawJson(context, workspaceId, site.id) { obj ->
                                                    obj.put("searchUrlTemplate", cand.template)
                                                    obj.put("searchTemplate", cand.template)
                                                }
                                                onSiteUpdated(updated, "已切换 ${site.name} 搜索模板为：${cand.template}")
                                            },
                                        ) { Text("应用此搜索模板", fontSize = 10.5.sp) }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Text(
                            text = "联动片名或指定单部详情页 URL，并发实测单部正片的全部播放线路（最多 5 条）并直接抓流。",
                            fontSize = 10.5.sp,
                            color = StreamForgeLightColors.Slate500,
                        )
                        OutlinedTextField(
                            value = linkedVodTitle,
                            onValueChange = { linkedVodTitle = it },
                            label = { Text("联动片名：测单部正片与线路（留空测样本）", fontSize = 10.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = linkedDetailUrl,
                            onValueChange = { linkedDetailUrl = it },
                            label = { Text("可选：指定单部详情页 URL（会覆盖片名）", fontSize = 10.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (linkedDetailUrl.isNotBlank() && linkedVodTitle.isNotBlank()) {
                            Text(
                                text = "已指定单部详情页 URL，将仅测试该影片的播放线路（忽略片名「${linkedVodTitle.trim()}」）。",
                                fontSize = 10.sp,
                                color = StreamForgeLightColors.Amber700,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                enabled = !testingLinkedVod,
                                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Violet600),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    testingLinkedVod = true
                                    scope.launch {
                                        val rep = withContext(Dispatchers.IO) {
                                            NativeKeystoreAndBrainEngine.runLinkedVodLineVerification(
                                                site = site,
                                                titleQuery = linkedVodTitle,
                                                explicitDetailUrl = linkedDetailUrl,
                                            )
                                        }
                                        testingLinkedVod = false
                                        linkedVodReport = rep
                                        selectedLinkedLineIdx = 0
                                        if (rep.detailUrl.isNotBlank() && episodeUrlInput == site.baseUrl) {
                                            episodeUrlInput = rep.detailUrl
                                        }
                                    }
                                },
                            ) {
                                Text(if (testingLinkedVod) "联测多线路中..." else "一键联动测单部线路", fontSize = 11.5.sp)
                            }
                            if (linkedDetailUrl.isNotBlank()) {
                                OutlinedButton(
                                    onClick = { copyTextWithToast(context, "详情页 URL", linkedDetailUrl) },
                                ) { Text("复制", fontSize = 11.sp) }
                            }
                        }

                        val lv = linkedVodReport
                        if (lv != null) {
                            Surface(
                                color = if (lv.ok) StreamForgeLightColors.Emerald50 else StreamForgeLightColors.Amber50,
                                border = BorderStroke(1.dp, if (lv.ok) StreamForgeLightColors.Emerald200 else StreamForgeLightColors.Amber200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(lv.summary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    if (lv.detailUrl.isNotBlank()) {
                                        Text(
                                            text = lv.detailUrl,
                                            fontSize = 9.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = StreamForgeLightColors.Blue700,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (lv.lineResults.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            lv.lineResults.forEachIndexed { i, lr ->
                                                FilterChip(
                                                    selected = selectedLinkedLineIdx == i,
                                                    onClick = { selectedLinkedLineIdx = i },
                                                    label = {
                                                        Text(
                                                            text = "${lr.lineName}${if (lr.ok) "✓" else ""}",
                                                            fontSize = 10.sp,
                                                        )
                                                    },
                                                )
                                            }
                                        }
                                        val activeLineRes = lv.lineResults.getOrNull(selectedLinkedLineIdx.coerceIn(0, lv.lineResults.lastIndex))
                                        if (activeLineRes != null) {
                                            Text(
                                                text = "样片集数：${activeLineRes.episodeTitle}${if (activeLineRes.methods.isNotEmpty()) " · ${activeLineRes.methods.joinToString("+")}" else ""}",
                                                fontSize = 10.sp,
                                                color = StreamForgeLightColors.Slate700,
                                            )
                                            if (activeLineRes.streams.isNotEmpty()) {
                                                val s0 = activeLineRes.streams.first()
                                                Text(
                                                    text = s0,
                                                    fontSize = 9.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = StreamForgeLightColors.Emerald700,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Button(
                                                        colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                                        modifier = Modifier.height(28.dp),
                                                        onClick = {
                                                            onPlayDirectStream(s0, "${lv.matchedTitle} · ${activeLineRes.lineName}", activeLineRes.episodeUrl, site.useProxy)
                                                        },
                                                    ) { Text("立即播此线路", fontSize = 10.5.sp) }
                                                    OutlinedButton(
                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                        modifier = Modifier.height(28.dp),
                                                        onClick = { copyTextWithToast(context, "线路直链", s0) },
                                                    ) { Text("复制直链", fontSize = 10.5.sp) }
                                                }
                                            } else if (activeLineRes.error.isNotBlank()) {
                                                Text(activeLineRes.error, fontSize = 10.sp, color = StreamForgeLightColors.Rose600)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider()
                        Text(
                            text = "单剧集播放页 7 阶段极速直解（player_aaaa / MacPlayer / JSON播放器 / atob / 1跳 iframe）",
                            fontSize = 10.5.sp,
                            color = StreamForgeLightColors.Slate500,
                        )
                        OutlinedTextField(
                            value = episodeUrlInput,
                            onValueChange = { episodeUrlInput = it },
                            label = { Text("剧集播放页 URL", fontSize = 10.5.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            enabled = !decrypting && episodeUrlInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                decrypting = true
                                scope.launch {
                                    val rep = withContext(Dispatchers.IO) {
                                        NativeKeystoreAndBrainEngine.runFastEpisodeDecryptPipeline(site, episodeUrlInput)
                                    }
                                    decrypting = false
                                    decryptReport = rep
                                }
                            },
                        ) { Text(if (decrypting) "极速直解执行中..." else "执行极速直解流水线", fontSize = 11.5.sp) }

                        val rep = decryptReport
                        if (rep != null) {
                            Surface(
                                color = StreamForgeLightColors.Slate50,
                                border = BorderStroke(1.dp, StreamForgeLightColors.Slate200),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "流水线日志（耗时 ${rep.elapsedMs}ms${if (rep.methods.isNotEmpty()) " · ${rep.methods.joinToString("+")}" else ""}）",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    rep.traceLogs.forEach { logLine ->
                                        Text(logLine, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace, color = StreamForgeLightColors.Slate700)
                                    }
                                }
                            }
                            if (rep.streams.isNotEmpty()) {
                                Text("命中的可播放直链 (${rep.streams.size})：", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = StreamForgeLightColors.Emerald700)
                                rep.streams.forEachIndexed { idx, stream ->
                                    Surface(
                                        color = StreamForgeLightColors.Emerald50,
                                        border = BorderStroke(1.dp, StreamForgeLightColors.Emerald200),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                text = "#${idx + 1} $stream",
                                                fontSize = 9.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Button(
                                                    colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                                    modifier = Modifier.height(28.dp),
                                                    onClick = {
                                                        onPlayDirectStream(stream, "${site.name} 极速直解 #${idx + 1}", episodeUrlInput, site.useProxy)
                                                    },
                                                ) { Text("立即原生播放", fontSize = 10.5.sp) }
                                                OutlinedButton(
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                    modifier = Modifier.height(28.dp),
                                                    onClick = { copyTextWithToast(context, "视频直链", stream) },
                                                ) { Text("复制直链", fontSize = 10.5.sp) }
                                            }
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
            Button(
                colors = ButtonDefaults.buttonColors(containerColor = StreamForgeLightColors.Blue600),
                shape = RoundedCornerShape(8.dp),
                onClick = onDismiss,
            ) { Text("关闭调试台", fontSize = 11.5.sp) }
        },
    )
}
