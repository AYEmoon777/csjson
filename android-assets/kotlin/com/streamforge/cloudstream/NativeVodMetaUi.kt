package com.streamforge.cloudstream

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

private val CHIP_LIKE_META_KEYS = setOf("genre", "cast", "tags", "category", "categories", "tag", "label", "studio")

/**
 * Compact 1-line metadata preview chips shown on search cards once background prefetch or
 * detail visit has cached structured fields (e.g. code, runtime, quality, studio).
 */
@Composable
fun NativeMetaCompactChips(
    item: NativeVodSearchItem,
    maxChips: Int = 3,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
) {
    val previewValues = remember(item.extraMeta) {
        if (item.extraMeta.isEmpty()) return@remember emptyList<String>()
        val priority = listOf("code", "quality", "runtime", "studio", "label")
        val picked = ArrayList<String>(maxChips)
        for (pk in priority) {
            if (picked.size >= maxChips) break
            val f = item.extraMeta.firstOrNull { NativeVodMetaEngine.normalizeKey(it.rawKey) == pk } ?: continue
            val shortVal = f.value.substringBefore(',').trim().take(18)
            if (shortVal.isNotEmpty() && picked.none { it.equals(shortVal, ignoreCase = true) }) {
                picked.add(shortVal)
            }
        }
        picked
    }
    if (previewValues.isEmpty()) return
    Row(
        modifier = if (scrollable) modifier.horizontalScroll(rememberScrollState()) else modifier,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (v in previewValues) {
            Surface(
                color = StreamForgeLightColors.Slate100,
                border = BorderStroke(0.5.dp, StreamForgeLightColors.Slate200),
                shape = RoundedCornerShape(4.dp),
            ) {
                Text(
                    text = v,
                    fontSize = 8.5.sp,
                    color = StreamForgeLightColors.Slate600,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
    }
}

/**
 * Displays all structured metadata fields outside plot (Director, Studio, Label, Cast, Genre,
 * Quality, Runtime, Code, Release, Series, Language, Area, Score, etc.) with an interactive
 * Edit Mode that binds rename/hide/custom-keyword rules to the current site permanently.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NativeVodExtraMetaSection(
    item: NativeVodSearchItem,
    onItemUpdated: (NativeVodSearchItem) -> Unit,
    onCopyText: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val siteUrl = item.detailUrl.ifBlank { item.sourceBaseUrl }
    val siteHost = remember(siteUrl) {
        NativeStore.extractHost(siteUrl).lowercase(Locale.US)
    }

    var profile by remember(siteHost) {
        mutableStateOf(NativeVodMetaEngine.getProfile(context, siteUrl))
    }
    var isEditMode by remember(item.id, item.detailUrl) { mutableStateOf(false) }
    var showIgnoredPanel by remember(item.id, siteHost) { mutableStateOf(false) }
    var newLabel by remember(item.id) { mutableStateOf("") }
    var newValue by remember(item.id) { mutableStateOf("") }
    var rememberKeywordForSite by remember(item.id) { mutableStateOf(true) }

    // Effective visible fields (always apply latest site profile rules)
    val visibleFields = remember(item.extraMeta, profile) {
        NativeVodMetaEngine.applyProfile(item.extraMeta, profile)
    }
    val ignoredKeys = profile?.ignoredKeys ?: emptyList()

    if (visibleFields.isEmpty() && !isEditMode && ignoredKeys.isEmpty()) {
        return
    }

    fun persistItemMeta(nextFields: List<NativeMetaField>) {
        val nextDirector = nextFields.firstOrNull { NativeVodMetaEngine.normalizeKey(it.rawKey) == "director" }?.value
            ?: item.director
        val nextActors = nextFields.firstOrNull { NativeVodMetaEngine.normalizeKey(it.rawKey) == "cast" }?.value
            ?: item.actors
        val updated = item.copy(
            director = nextDirector,
            actors = nextActors,
            extraMeta = nextFields,
            metaEnrichedAtMs = if (item.metaEnrichedAtMs > 0L) item.metaEnrichedAtMs else System.currentTimeMillis(),
        )
        NativeMetaPrefetcher.putCachedItem(context, updated)
        onItemUpdated(updated)
    }

    Surface(
        color = StreamForgeLightColors.Slate50,
        border = BorderStroke(
            1.dp,
            if (isEditMode) StreamForgeLightColors.Blue200 else StreamForgeLightColors.Slate200,
        ),
        shape = RoundedCornerShape(9.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "影片信息",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StreamForgeLightColors.Slate800,
                    )
                    if (visibleFields.isNotEmpty()) {
                        Surface(
                            color = StreamForgeLightColors.White,
                            border = BorderStroke(0.5.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                text = "${visibleFields.size} 项",
                                fontSize = 9.sp,
                                color = StreamForgeLightColors.Slate600,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                            )
                        }
                    }
                    if (item.metaEnrichedAtMs > 0L) {
                        Surface(
                            color = StreamForgeLightColors.Emerald50,
                            border = BorderStroke(0.5.dp, StreamForgeLightColors.Emerald200),
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                text = "已缓存",
                                fontSize = 8.5.sp,
                                color = StreamForgeLightColors.Emerald700,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (ignoredKeys.isNotEmpty()) {
                        Surface(
                            color = StreamForgeLightColors.Amber50,
                            border = BorderStroke(0.5.dp, StreamForgeLightColors.Amber200),
                            shape = RoundedCornerShape(5.dp),
                            modifier = Modifier.clickable { showIgnoredPanel = !showIgnoredPanel },
                        ) {
                            Text(
                                text = "已屏蔽(${ignoredKeys.size})",
                                fontSize = 9.sp,
                                color = StreamForgeLightColors.Amber700,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Surface(
                        color = if (isEditMode) StreamForgeLightColors.Blue600 else StreamForgeLightColors.White,
                        border = BorderStroke(
                            0.7.dp,
                            if (isEditMode) StreamForgeLightColors.Blue600 else StreamForgeLightColors.Slate300,
                        ),
                        shape = RoundedCornerShape(5.dp),
                        modifier = Modifier.clickable { isEditMode = !isEditMode },
                    ) {
                        Text(
                            text = if (isEditMode) "完成" else "编辑分类",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (isEditMode) StreamForgeLightColors.PureWhite else StreamForgeLightColors.Slate700,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            // Ignored labels restore panel
            if (showIgnoredPanel && ignoredKeys.isNotEmpty()) {
                Surface(
                    color = StreamForgeLightColors.White,
                    border = BorderStroke(0.5.dp, StreamForgeLightColors.Amber200),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "已屏蔽的站点错误标签（点击恢复）",
                                fontSize = 9.sp,
                                color = StreamForgeLightColors.Amber700,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "全部恢复",
                                fontSize = 9.sp,
                                color = StreamForgeLightColors.Blue700,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable {
                                    profile = NativeVodMetaEngine.restoreAllIgnoredForSite(context, siteUrl)
                                    showIgnoredPanel = false
                                },
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for (rk in ignoredKeys) {
                                Surface(
                                    color = StreamForgeLightColors.Amber50,
                                    border = BorderStroke(0.5.dp, StreamForgeLightColors.Amber200),
                                    shape = RoundedCornerShape(4.dp),
                                    modifier = Modifier.clickable {
                                        profile = NativeVodMetaEngine.restoreIgnoredKeyForSite(context, siteUrl, rk)
                                    },
                                ) {
                                    Text(
                                        text = "+ $rk",
                                        fontSize = 9.sp,
                                        color = StreamForgeLightColors.Amber700,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!isEditMode) {
                // Clean, scannable read-only structured metadata layout
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (field in visibleFields) {
                        val normKey = NativeVodMetaEngine.normalizeKey(field.rawKey)
                        val isChipList = normKey in CHIP_LIKE_META_KEYS &&
                            (field.value.contains(',') || field.value.contains('、') || field.value.contains('/'))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Surface(
                                color = if (field.isCustom) StreamForgeLightColors.Violet50 else StreamForgeLightColors.Slate100,
                                border = BorderStroke(
                                    0.5.dp,
                                    if (field.isCustom) StreamForgeLightColors.Violet300 else StreamForgeLightColors.Slate200,
                                ),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.widthIn(min = 48.dp, max = 82.dp),
                            ) {
                                Text(
                                    text = field.label,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (field.isCustom) StreamForgeLightColors.Violet700 else StreamForgeLightColors.Slate600,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                )
                            }
                            if (isChipList) {
                                val tokens = remember(field.value) {
                                    field.value.split(',', '、', '/')
                                        .map { it.trim() }
                                        .filter { it.isNotEmpty() }
                                        .distinct()
                                        .take(18)
                                }
                                FlowRow(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    for (tok in tokens) {
                                        Surface(
                                            color = StreamForgeLightColors.White,
                                            border = BorderStroke(0.5.dp, StreamForgeLightColors.Slate200),
                                            shape = RoundedCornerShape(4.dp),
                                            modifier = Modifier.clickable { onCopyText(tok) },
                                        ) {
                                            Text(
                                                text = tok,
                                                fontSize = 9.5.sp,
                                                color = StreamForgeLightColors.Slate700,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                                            )
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = field.value,
                                    fontSize = 10.5.sp,
                                    lineHeight = 14.5.sp,
                                    fontFamily = if (normKey == "code" || normKey == "runtime") FontFamily.Monospace else FontFamily.Default,
                                    color = StreamForgeLightColors.Slate800,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onCopyText(field.value) }
                                        .padding(top = 1.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                // Interactive edit mode: rename labels, edit values, ignore bad categories, add custom categories
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (field in visibleFields) {
                        var draftLabel by remember(field.rawKey, field.label) { mutableStateOf(field.label) }
                        var draftValue by remember(field.rawKey, field.value) { mutableStateOf(field.value) }
                        Surface(
                            color = StreamForgeLightColors.White,
                            border = BorderStroke(0.6.dp, StreamForgeLightColors.Slate200),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 5.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BasicTextField(
                                    value = draftLabel,
                                    onValueChange = { draftLabel = it },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = StreamForgeLightColors.Blue700,
                                    ),
                                    cursorBrush = SolidColor(StreamForgeLightColors.Blue700),
                                    modifier = Modifier
                                        .width(68.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(StreamForgeLightColors.Blue50)
                                        .border(0.5.dp, StreamForgeLightColors.Blue200, RoundedCornerShape(4.dp))
                                        .padding(horizontal = 5.dp, vertical = 4.dp),
                                )
                                BasicTextField(
                                    value = draftValue,
                                    onValueChange = { draftValue = it },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        fontSize = 10.sp,
                                        color = StreamForgeLightColors.Slate800,
                                    ),
                                    cursorBrush = SolidColor(StreamForgeLightColors.Slate800),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(StreamForgeLightColors.Slate50)
                                        .border(0.5.dp, StreamForgeLightColors.Slate200, RoundedCornerShape(4.dp))
                                        .padding(horizontal = 5.dp, vertical = 4.dp),
                                )
                                Surface(
                                    color = StreamForgeLightColors.Emerald50,
                                    border = BorderStroke(0.5.dp, StreamForgeLightColors.Emerald200),
                                    shape = RoundedCornerShape(4.dp),
                                    modifier = Modifier.clickable {
                                        val cleanLbl = draftLabel.trim().ifBlank { field.label }
                                        val cleanVal = draftValue.trim()
                                        if (cleanLbl != field.label) {
                                            profile = NativeVodMetaEngine.renameKeyForSite(
                                                context = context,
                                                urlOrHost = siteUrl,
                                                rawKey = field.rawKey,
                                                newLabel = cleanLbl,
                                                siteName = item.sourceSiteName,
                                            )
                                        }
                                        val nextList = item.extraMeta.map {
                                            if (NativeVodMetaEngine.normalizeKey(it.rawKey) == NativeVodMetaEngine.normalizeKey(field.rawKey)) {
                                                it.copy(label = cleanLbl, value = cleanVal.ifBlank { it.value })
                                            } else it
                                        }
                                        persistItemMeta(nextList)
                                    },
                                ) {
                                    Icon(
                                        imageVector = StreamForgeIcons.Check,
                                        contentDescription = "保存",
                                        tint = StreamForgeLightColors.Emerald700,
                                        modifier = Modifier
                                            .padding(4.dp)
                                            .size(12.dp),
                                    )
                                }
                                Surface(
                                    color = StreamForgeLightColors.Rose50,
                                    border = BorderStroke(0.5.dp, StreamForgeLightColors.Rose200),
                                    shape = RoundedCornerShape(4.dp),
                                    modifier = Modifier.clickable {
                                        profile = NativeVodMetaEngine.ignoreKeyForSite(
                                            context = context,
                                            urlOrHost = siteUrl,
                                            rawKey = field.rawKey,
                                            siteName = item.sourceSiteName,
                                        )
                                        val nextList = item.extraMeta.filterNot {
                                            NativeVodMetaEngine.normalizeKey(it.rawKey) == NativeVodMetaEngine.normalizeKey(field.rawKey)
                                        }
                                        persistItemMeta(nextList)
                                    },
                                ) {
                                    Icon(
                                        imageVector = StreamForgeIcons.Trash,
                                        contentDescription = "屏蔽此标签",
                                        tint = StreamForgeLightColors.Rose700,
                                        modifier = Modifier
                                            .padding(4.dp)
                                            .size(12.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Add new category row
                    Surface(
                        color = StreamForgeLightColors.White,
                        border = BorderStroke(0.7.dp, StreamForgeLightColors.Violet300),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "新增类别标签",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StreamForgeLightColors.Violet700,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(74.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(StreamForgeLightColors.Slate50)
                                        .border(0.5.dp, StreamForgeLightColors.Slate300, RoundedCornerShape(4.dp))
                                        .padding(horizontal = 5.dp, vertical = 5.dp),
                                ) {
                                    if (newLabel.isEmpty()) {
                                        Text("如 Label/片商", fontSize = 9.sp, color = StreamForgeLightColors.Slate400)
                                    }
                                    BasicTextField(
                                        value = newLabel,
                                        onValueChange = { newLabel = it },
                                        singleLine = true,
                                        textStyle = TextStyle(fontSize = 9.5.sp, color = StreamForgeLightColors.Slate900),
                                        cursorBrush = SolidColor(StreamForgeLightColors.Slate900),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(StreamForgeLightColors.Slate50)
                                        .border(0.5.dp, StreamForgeLightColors.Slate300, RoundedCornerShape(4.dp))
                                        .padding(horizontal = 5.dp, vertical = 5.dp),
                                ) {
                                    if (newValue.isEmpty()) {
                                        Text("填写值（可留空仅记关键词）", fontSize = 9.sp, color = StreamForgeLightColors.Slate400)
                                    }
                                    BasicTextField(
                                        value = newValue,
                                        onValueChange = { newValue = it },
                                        singleLine = true,
                                        textStyle = TextStyle(fontSize = 9.5.sp, color = StreamForgeLightColors.Slate900),
                                        cursorBrush = SolidColor(StreamForgeLightColors.Slate900),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                Surface(
                                    color = StreamForgeLightColors.Violet600,
                                    shape = RoundedCornerShape(5.dp),
                                    modifier = Modifier.clickable {
                                        val lbl = newLabel.trim()
                                        if (lbl.isEmpty()) return@clickable
                                        val valTxt = newValue.trim()
                                        if (rememberKeywordForSite) {
                                            profile = NativeVodMetaEngine.addCustomKeyForSite(
                                                context = context,
                                                urlOrHost = siteUrl,
                                                keyword = lbl,
                                                siteName = item.sourceSiteName,
                                            )
                                        }
                                        if (valTxt.isNotEmpty()) {
                                            val rk = NativeVodMetaEngine.normalizeKey(lbl)
                                            val filtered = item.extraMeta.filterNot {
                                                NativeVodMetaEngine.normalizeKey(it.rawKey) == rk
                                            }
                                            persistItemMeta(
                                                filtered + NativeMetaField(
                                                    rawKey = rk,
                                                    label = lbl,
                                                    value = valTxt,
                                                    isCustom = true,
                                                )
                                            )
                                        }
                                        newLabel = ""
                                        newValue = ""
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Icon(
                                            imageVector = StreamForgeIcons.Plus,
                                            contentDescription = null,
                                            tint = StreamForgeLightColors.PureWhite,
                                            modifier = Modifier.size(11.dp),
                                        )
                                        Text(
                                            text = "添加",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = StreamForgeLightColors.PureWhite,
                                        )
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Checkbox(
                                    checked = rememberKeywordForSite,
                                    onCheckedChange = { rememberKeywordForSite = it },
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "记住此类别关键词，以后同站自动识别不丢失",
                                    fontSize = 9.sp,
                                    color = StreamForgeLightColors.Slate600,
                                )
                            }
                        }
                    }

                    Text(
                        text = if (siteHost.isNotEmpty()) {
                            "已绑定站点 $siteHost · 增删改自动记忆，并随备份导入/导出同步"
                        } else {
                            "修改自动持久化，并随备份导入/导出同步"
                        },
                        fontSize = 8.5.sp,
                        color = StreamForgeLightColors.Slate500,
                    )
                }
            }
        }
    }
}
