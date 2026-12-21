package com.lanchong.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lanchong.app.BuildConfig
import com.lanchong.app.data.DownloadState
import com.lanchong.app.data.ModelDownloader
import com.lanchong.app.data.ModelPack
import com.lanchong.app.data.ModelPackages
import com.lanchong.app.data.ModelStore
import com.lanchong.app.data.ResultCache
import com.lanchong.app.data.SettingsStore
import java.io.File
import kotlin.math.roundToInt

/** 设置二级页。 */
private enum class SettingsPage(val title: String) {
    Root("设置"), Models("模型管理"), SaveLocation("保存位置"),
    ResultCachePage("结果缓存"), Appearance("外观"),
    Retouch("调色"), Export("导出与存储"), About("关于"), Update("检查更新")
}

/**
 * 设置页（v2.3.4 多级目录）：一级分组入口行 + 状态摘要，二级页具体选项，
 * Push/Pop 视差转场。全部设置持久化并真实生效，不丢功能。
 */
@Composable
internal fun SettingsScreen(
    appTheme: AppTheme,
    onThemeChange: (AppTheme) -> Unit,
    missing: List<Triple<String, String, Long>>,
    retouchReady: Boolean,
    retouchIncompatible: Boolean,
    modelFiles: List<File>,
    importing: Boolean,
    onImportZip: () -> Unit,
    onImportSingle: () -> Unit,
    onManageModels: () -> Unit,
    onDeleteRetouchModel: () -> Unit,
    onModelDownloaded: (ModelPack) -> Unit,
    smartCropEnabled: Boolean,
    onSmartCropChange: (Boolean) -> Unit,
    frameliteReady: Boolean,
    frameliteBytes: Long,
    onImportFrameliteModel: () -> Unit,
    onDeleteFrameliteModel: () -> Unit,
    promptText: String,
    onSavePrompt: (String) -> Unit,
    onResetPrompt: () -> Unit,
    translateEnabled: Boolean,
    onTranslateChange: (Boolean) -> Unit,
    translateModelDesc: String,
    hasTranslateModel: Boolean,
    onImportTranslateModel: () -> Unit,
    onDeleteTranslateModel: () -> Unit,
    lutPreviewSize: Int,
    onLutPreviewChange: (Int) -> Unit,
    lutExportSize: Int,
    onLutExportChange: (Int) -> Unit,
    jpegQuality: Int,
    onQualityChange: (Int) -> Unit,
    onBack: () -> Unit
) {
    var page by remember { mutableStateOf(SettingsPage.Root) }
    BackHandler(enabled = page != SettingsPage.Root) { page = SettingsPage.Root }

    // retouchReady 由调用方走就绪唯一入口查清单传入（审计 P1-6），
    // 不再拿 missing.isEmpty() 当就绪绕过清单。
    // 卡片左右边距对齐参考图约屏宽 4%（15dp）：主容器 padding 20dp，此处外扩 5dp/侧
    PageHost(
        modifier = Modifier.layout { measurable, constraints ->
            val extra = 10.dp.roundToPx()
            val placeable = measurable.measure(
                constraints.copy(minWidth = constraints.maxWidth + extra,
                    maxWidth = constraints.maxWidth + extra))
            layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
        },
        target = page,
        order = { if (it == SettingsPage.Root) 0 else 1 },
        background = LocalPalette.current.bg
    ) { current ->
        // 不透明背景+裁剪：转场时旧页文字不透出重叠（残影修复）
        Column(
            Modifier.fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(0.dp))
                .background(LocalPalette.current.bg)
        ) {
            when (current) {
                SettingsPage.Root -> {
                    SettingsHeader("设置", onBack = onBack)
                    CardBox(contentPadding = 20.dp) {
                        Column {
                            SettingsEntryRow(
                                "模型管理",
                                listOf(
                                    "调色包" + if (retouchReady) "已就绪" else "未下载",
                                    "构图包" + if (frameliteReady) "已就绪" else "未下载",
                                    "翻译包" + if (hasTranslateModel) "已就绪" else "未下载"
                                ).joinToString(" · ")
                            , icon = "models") { page = SettingsPage.Models }
                            EntryDivider()
                            SettingsEntryRow("保存位置",
                                if (SettingsStore.saveTreeUri(LocalContext.current) != null)
                                    "自定义文件夹" else "相册 Pictures/懒虫调色",
                                icon = "export") { page = SettingsPage.SaveLocation }
                            EntryDivider()
                            SettingsEntryRow("结果缓存",
                                "上限 ${SettingsStore.cacheMaxEntries(LocalContext.current)} 条",
                                icon = "retouch") { page = SettingsPage.ResultCachePage }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    CardBox(contentPadding = 20.dp) {
                        Column {
                            SettingsEntryRow("外观", appTheme.label, icon = "appearance") { page = SettingsPage.Appearance }
                            EntryDivider()
                            SettingsEntryRow(
                                "调色",
                                "LUT 预览 ${lutPreviewSize}³ / 导出 ${lutExportSize}³ · 智能构图" +
                                    if (smartCropEnabled) "开" else "关"
                            , icon = "retouch") { page = SettingsPage.Retouch }
                            EntryDivider()
                            SettingsEntryRow("导出与存储", "JPEG 质量 $jpegQuality", icon = "export") { page = SettingsPage.Export }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    CardBox(contentPadding = 20.dp) {
                        Column {
                            SettingsEntryRow("关于", "版本 ${BuildConfig.VERSION_NAME} · Apache-2.0 开源", icon = "about") {
                                page = SettingsPage.About
                            }
                            EntryDivider()
                            SettingsEntryRow("检查更新", "当前 v${BuildConfig.VERSION_NAME}", icon = "about") {
                                page = SettingsPage.Update
                            }
                        }
                    }
                }
                SettingsPage.Models -> ModelsSettingsPage(
                    retouchReady = retouchReady,
                    retouchIncompatible = retouchIncompatible,
                    missing = missing,
                    modelFiles = modelFiles,
                    frameliteReady = frameliteReady,
                    frameliteBytes = frameliteBytes,
                    hasTranslateModel = hasTranslateModel,
                    translateModelDesc = translateModelDesc,
                    importing = importing,
                    onImportZip = onImportZip,
                    onImportSingle = onImportSingle,
                    onImportFrameliteModel = onImportFrameliteModel,
                    onImportTranslateModel = onImportTranslateModel,
                    onDeleteRetouchModel = onDeleteRetouchModel,
                    onDeleteFrameliteModel = onDeleteFrameliteModel,
                    onDeleteTranslateModel = onDeleteTranslateModel,
                    onManageModels = onManageModels,
                    onModelDownloaded = onModelDownloaded,
                    onBack = { page = SettingsPage.Root }
                )
                SettingsPage.Appearance -> {
                    SettingsHeader("外观", onBack = { page = SettingsPage.Root })
                    Text("选择界面主题，立即生效并保存。", color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))
                    CardBox(contentPadding = 20.dp) {
                        Column {
                            AppTheme.entries.forEachIndexed { index, theme ->
                                if (index > 0) Spacer(Modifier.height(8.dp))
                                val selected = theme == appTheme
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                        .background(if (selected) ChipBg else SegBg)
                                        .clickable { onThemeChange(theme) }
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(theme.label, color = if (selected) Primary else Ink,
                                        fontSize = 15.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                                    Spacer(Modifier.weight(1f))
                                    if (selected) Text("✓", color = Primary, fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
                SettingsPage.Retouch -> RetouchSettingsPage(
                    smartCropEnabled = smartCropEnabled,
                    onSmartCropChange = onSmartCropChange,
                    promptText = promptText,
                    onSavePrompt = onSavePrompt,
                    onResetPrompt = onResetPrompt,
                    translateEnabled = translateEnabled,
                    onTranslateChange = onTranslateChange,
                    lutPreviewSize = lutPreviewSize,
                    onLutPreviewChange = onLutPreviewChange,
                    lutExportSize = lutExportSize,
                    onLutExportChange = onLutExportChange,
                    onBack = { page = SettingsPage.Root }
                )
                SettingsPage.Export -> {
                    SettingsHeader("导出与存储", onBack = { page = SettingsPage.Root })
                    CardBox(contentPadding = 20.dp) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("JPEG 保存质量", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.weight(1f))
                                Text("$jpegQuality", color = Primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Slider(
                                value = jpegQuality.toFloat(),
                                onValueChange = { onQualityChange(it.roundToInt()) },
                                valueRange = 70f..100f,
                                steps = 29,
                                colors = SliderDefaults.colors(thumbColor = Primary, activeTrackColor = Primary)
                            )
                            Text(
                                "保存副本与分享图片的质量，越高文件越大。默认 95。",
                                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    CardBox(contentPadding = 20.dp) {
                        Column {
                            Text("权重占用", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "调色权重 ${ModelStore.formatSize(modelFiles.sumOf { it.length() })}" +
                                    " · 构图模型 ${ModelStore.formatSize(frameliteBytes)}。" +
                                    "权重存放在应用目录，卸载应用会一并删除；可在「模型管理」里逐个删除。",
                                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
                            )
                        }
                    }
                }
                SettingsPage.SaveLocation -> {
                    SettingsHeader("保存位置", onBack = { page = SettingsPage.Root })
                    SaveLocationCard()
                }
                SettingsPage.ResultCachePage -> {
                    SettingsHeader("结果缓存", onBack = { page = SettingsPage.Root })
                    ResultCacheCard()
                }
                SettingsPage.Update -> {
                    SettingsHeader("检查更新", onBack = { page = SettingsPage.Root })
                    UpdateCard()
                }
                SettingsPage.About -> AboutSettingsPage(onBack = { page = SettingsPage.Root })
            }
        }
    }
}

/**
 * 设置页头（规格第 17 节，参照视频）：返回箭头单独一行，
 * 其下大标题左对齐 28sp 粗体。一级/二级统一。
 */
@Composable
private fun SettingsHeader(title: String, onBack: () -> Unit) {
    // 参考图样式：圆形白底返回按钮左上、标题居中粗黑
    Box(Modifier.fillMaxWidth().height(52.dp)) {
        Box(
            Modifier.width(48.dp).height(48.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(LocalPalette.current.card)
                .border(1.dp, Line, RoundedCornerShape(999.dp))
                .clickable { onClickBack(onBack) },
            contentAlignment = Alignment.Center
        ) { Text("‹", color = Ink, fontSize = 26.sp) }
        Text(
            title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center)
        )
    }
    Spacer(Modifier.height(16.dp))
}

private fun onClickBack(onBack: () -> Unit) = onBack()

/** 分组小标题：13sp 灰色左对齐，卡片上方（规格第 17 节）。 */
@Composable
private fun GroupLabel(text: String) {
    Text(text, color = Muted, fontSize = 13.sp)
    Spacer(Modifier.height(8.dp))
}

/** 行内线性图标：36dp 浅灰圆底 + 主蓝线条图形（Canvas 自绘，不引图标库）。 */
@Composable
private fun SettingsRowIcon(kind: String) {
    Box(
        Modifier.width(28.dp).height(28.dp),
        contentAlignment = Alignment.Center
    ) {
        val c = Ink
        androidx.compose.foundation.Canvas(Modifier.width(26.dp).height(26.dp)) {
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.8f)
            when (kind) {
                "models" -> { // 立方体
                    drawRect(c, topLeft = androidx.compose.ui.geometry.Offset(size.width*0.2f, size.height*0.2f),
                        size = androidx.compose.ui.geometry.Size(size.width*0.6f, size.height*0.6f), style = stroke)
                    drawLine(c, androidx.compose.ui.geometry.Offset(size.width*0.2f, size.height*0.2f),
                        androidx.compose.ui.geometry.Offset(size.width*0.5f, size.height*0.5f), strokeWidth = 1.8f)
                    drawLine(c, androidx.compose.ui.geometry.Offset(size.width*0.8f, size.height*0.2f),
                        androidx.compose.ui.geometry.Offset(size.width*0.5f, size.height*0.5f), strokeWidth = 1.8f)
                }
                "appearance" -> { // 太阳
                    drawCircle(c, radius = size.minDimension*0.22f, style = stroke)
                    for (i in 0 until 8) {
                        val a = i * Math.PI / 4
                        drawLine(c,
                            androidx.compose.ui.geometry.Offset(
                                center.x + (size.minDimension*0.32f * kotlin.math.cos(a)).toFloat(),
                                center.y + (size.minDimension*0.32f * kotlin.math.sin(a)).toFloat()),
                            androidx.compose.ui.geometry.Offset(
                                center.x + (size.minDimension*0.44f * kotlin.math.cos(a)).toFloat(),
                                center.y + (size.minDimension*0.44f * kotlin.math.sin(a)).toFloat()),
                            strokeWidth = 1.8f)
                    }
                }
                "retouch" -> { // 滑杆
                    listOf(0.3f, 0.5f, 0.7f).forEachIndexed { i, y ->
                        drawLine(c, androidx.compose.ui.geometry.Offset(size.width*0.15f, size.height*y),
                            androidx.compose.ui.geometry.Offset(size.width*0.85f, size.height*y), strokeWidth = 1.8f)
                        drawCircle(c, radius = 3f,
                            center = androidx.compose.ui.geometry.Offset(size.width*(0.35f + i*0.15f), size.height*y))
                    }
                }
                "export" -> { // 文件夹
                    drawRect(c, topLeft = androidx.compose.ui.geometry.Offset(size.width*0.12f, size.height*0.28f),
                        size = androidx.compose.ui.geometry.Size(size.width*0.76f, size.height*0.5f), style = stroke)
                    drawLine(c, androidx.compose.ui.geometry.Offset(size.width*0.12f, size.height*0.28f),
                        androidx.compose.ui.geometry.Offset(size.width*0.4f, size.height*0.28f), strokeWidth = 1.8f)
                }
                else -> { // 信息 i
                    drawCircle(c, radius = size.minDimension*0.4f, style = stroke)
                    drawCircle(c, radius = 2f,
                        center = androidx.compose.ui.geometry.Offset(center.x, size.height*0.32f))
                    drawLine(c, androidx.compose.ui.geometry.Offset(center.x, size.height*0.45f),
                        androidx.compose.ui.geometry.Offset(center.x, size.height*0.68f), strokeWidth = 2f)
                }
            }
        }
    }
}

/** 一级入口行（规格第 17 节）：图标 + 标题/副标题 + 右侧 ›，行高约 64dp。 */
@Composable
private fun SettingsEntryRow(
    title: String, summary: String, icon: String = "info", onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(horizontal = 0.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SettingsRowIcon(icon)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(summary, color = Muted, fontSize = 12.sp)
        }
        Text("›", color = Muted, fontSize = 20.sp, fontWeight = FontWeight.Light)
    }
}

@Composable
private fun EntryDivider() {
    // 分割线内缩对齐标题起始（图标 36 + 间距 14 + 行 padding 4 ≈ 54dp）
    Box(
        Modifier.fillMaxWidth().padding(start = 44.dp, end = 0.dp)
            .height(1.dp).background(Line)
    )
}

/** 模型管理二级页：三包按需下载（断点续传+校验）+ 手动导入兜底。 */
@Composable
private fun ModelsSettingsPage(
    retouchReady: Boolean,
    retouchIncompatible: Boolean,
    missing: List<Triple<String, String, Long>>,
    modelFiles: List<File>,
    frameliteReady: Boolean,
    frameliteBytes: Long,
    hasTranslateModel: Boolean,
    translateModelDesc: String,
    importing: Boolean,
    onImportZip: () -> Unit,
    onImportSingle: () -> Unit,
    onImportFrameliteModel: () -> Unit,
    onImportTranslateModel: () -> Unit,
    onDeleteRetouchModel: () -> Unit,
    onDeleteFrameliteModel: () -> Unit,
    onDeleteTranslateModel: () -> Unit,
    onManageModels: () -> Unit,
    onModelDownloaded: (ModelPack) -> Unit,
    onBack: () -> Unit
) {
    SettingsHeader("模型管理", onBack = onBack)
    Text(
        "三个模型包分开下载、按需选择，全部本地离线运行，照片不出手机。" +
            "下载走 GitHub Release，支持断点续传与完整性校验；也可以手动导入 zip。",
        color = Muted, fontSize = 13.sp, lineHeight = 19.sp
    )
    Spacer(Modifier.height(12.dp))

    ModelPackCard(
        pack = ModelPackages.RETOUCH,
        ready = retouchReady,
        readyText = "5 个权重文件齐全，共 ${ModelStore.formatSize(modelFiles.sumOf { it.length() })}，可离线调色。",
        missingText = if (retouchIncompatible) {
            "权重文件齐全但版本不兼容，请删除调色包后重新下载或导入。"
        } else {
            "缺少：${missing.joinToString("、") { it.first }}。下载或导入后即可离线调色。"
        },
        importing = importing,
        onImport = onImportZip,
        importLabel = "手动导入权重包 zip",
        onDelete = onDeleteRetouchModel,
        onModelDownloaded = onModelDownloaded,
        extra = {
            Spacer(Modifier.height(6.dp))
            Row {
                TextButton(onClick = onImportSingle, enabled = !importing) {
                    Text("逐个导入单个文件", color = Primary, fontSize = 14.sp)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onManageModels) {
                    Text("管理文件 ›", color = Primary, fontSize = 14.sp)
                }
            }
        }
    )
    Spacer(Modifier.height(12.dp))
    ModelPackCard(
        pack = ModelPackages.FRAMELITE,
        ready = frameliteReady,
        readyText = "FrameLite 构图模型已就绪（${ModelStore.formatSize(frameliteBytes)}），与调色权重分开存放。",
        missingText = "下载或导入后即可先裁后调；未就绪时不裁剪、直接调色，不影响使用。",
        importing = importing,
        onImport = onImportFrameliteModel,
        importLabel = "手动导入构图模型包（.zip）",
        onDelete = onDeleteFrameliteModel,
        onModelDownloaded = onModelDownloaded
    )
    Spacer(Modifier.height(12.dp))
    ModelPackCard(
        pack = ModelPackages.TRANSLATE,
        ready = hasTranslateModel,
        readyText = translateModelDesc,
        missingText = translateModelDesc +
            " 下载或导入 OPUS-MT 翻译包后整段翻译约数秒；旧版 .gguf 翻译模型仍可手动导入兼容。",
        importing = importing,
        onImport = onImportTranslateModel,
        importLabel = "手动导入翻译模型包（.zip）",
        onDelete = onDeleteTranslateModel,
        onModelDownloaded = onModelDownloaded
    )
}

/** 单个模型包卡片：名称+大小+状态，下载/暂停/继续/重试/删除 + 手动导入兜底。 */
@Composable
private fun ModelPackCard(
    pack: ModelPack,
    ready: Boolean,
    readyText: String,
    missingText: String,
    importing: Boolean,
    onImport: () -> Unit,
    importLabel: String,
    onDelete: () -> Unit,
    onModelDownloaded: (ModelPack) -> Unit,
    extra: @Composable () -> Unit = {}
) {
    val context = LocalContext.current
    val progressMap by ModelDownloader.progress.collectAsState()
    val progress = progressMap[pack.id]
    val partial = remember(progress?.state, ready) {
        if (progress == null) ModelDownloader.partialBytes(context, pack) else progress.downloadedBytes
    }
    CardBox(contentPadding = 20.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(pack.title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(8.dp))
                if (ready) Chip("已就绪", ChipGreenBg, Green)
                else Chip("未下载", AmberBg, AmberInk)
                Spacer(Modifier.weight(1f))
                Text(ModelStore.formatSize(pack.sizeBytes), color = Muted, fontSize = 13.sp)
            }
            Spacer(Modifier.height(6.dp))
            Text(pack.desc, color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
            Text(if (ready) readyText else missingText,
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp)

            val state = progress?.state ?: DownloadState.Idle
            if (!ready && (state == DownloadState.Downloading || state == DownloadState.Paused ||
                    state == DownloadState.Verifying || state == DownloadState.Installing ||
                    state == DownloadState.Failed || partial > 0)
            ) {
                Spacer(Modifier.height(12.dp))
                val downloaded = progress?.downloadedBytes ?: partial
                LinearProgressIndicator(
                    progress = { (downloaded.toFloat() / pack.sizeBytes).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                    color = Primary, trackColor = SegBg
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    when (state) {
                        DownloadState.Downloading ->
                            "下载中 ${ModelStore.formatSize(downloaded)} / ${ModelStore.formatSize(pack.sizeBytes)}"
                        DownloadState.Paused ->
                            "已暂停 ${ModelStore.formatSize(downloaded)} / ${ModelStore.formatSize(pack.sizeBytes)}"
                        DownloadState.Verifying -> "下载完成，正在校验完整性…"
                        DownloadState.Installing -> "校验通过，正在安装…"
                        DownloadState.Failed -> progress?.error ?: "下载失败，可重试"
                        else -> "已有断点 ${ModelStore.formatSize(partial)}，可继续下载"
                    },
                    color = if (state == DownloadState.Failed) AmberInk else Muted,
                    fontSize = 13.sp, lineHeight = 19.sp
                )
            }

            Spacer(Modifier.height(14.dp))
            if (ready) {
                TextButton(onClick = onDelete, enabled = !importing) {
                    Text("删除${pack.title}", color = AmberInk, fontSize = 14.sp)
                }
            } else when (state) {
                DownloadState.Downloading -> SecondaryButton("暂停下载") {
                    ModelDownloader.pause(pack)
                }
                DownloadState.Verifying, DownloadState.Installing ->
                    PrimaryButton("处理中…", enabled = false) {}
                else -> PrimaryButton(
                    when {
                        state == DownloadState.Failed -> "重试下载（断点续传）"
                        partial > 0 -> "继续下载"
                        else -> "下载${pack.title}（${ModelStore.formatSize(pack.sizeBytes)}）"
                    },
                    enabled = !importing
                ) { ModelDownloader.start(context, pack, onModelDownloaded) }
            }
            if (!ready) {
                Spacer(Modifier.height(10.dp))
                SecondaryButton(
                    if (importing) "导入中…（大文件请稍候）" else importLabel,
                    enabled = !importing,
                    onClick = onImport
                )
            }
            extra()
        }
    }
}

/** 调色二级页：智能构图、Auto 提示词、翻译开关、LUT 精度。 */
@Composable
private fun RetouchSettingsPage(
    smartCropEnabled: Boolean,
    onSmartCropChange: (Boolean) -> Unit,
    promptText: String,
    onSavePrompt: (String) -> Unit,
    onResetPrompt: () -> Unit,
    translateEnabled: Boolean,
    onTranslateChange: (Boolean) -> Unit,
    lutPreviewSize: Int,
    onLutPreviewChange: (Int) -> Unit,
    lutExportSize: Int,
    onLutExportChange: (Int) -> Unit,
    onBack: () -> Unit
) {
    SettingsHeader("调色", onBack = onBack)
    Text("构图、提示词、分析翻译与导出精度。", color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
    Spacer(Modifier.height(12.dp))
    CardBox(contentPadding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("先智能构图再调色", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (smartCropEnabled) {
                        "选图后先由构图模型裁出最佳构图，再调色（三模式通用）。" +
                            "裁得太狠时结果页可一键不用裁剪重跑。"
                    } else {
                        "关闭后不裁剪，直接对原图调色。"
                    },
                    color = Muted, fontSize = 13.sp, lineHeight = 19.sp
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = smartCropEnabled,
                onCheckedChange = onSmartCropChange,
                colors = SwitchDefaults.colors(checkedTrackColor = Primary)
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    var draft by remember(promptText) { mutableStateOf(promptText) }
    CardBox(contentPadding = 20.dp) {
        Column {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                label = { Text("Auto 模式指令（英文效果最佳）") },
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { onResetPrompt() },
                    enabled = draft != SettingsStore.DEFAULT_PROMPT
                ) { Text("恢复默认", color = Primary, fontSize = 14.sp) }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { onSavePrompt(draft) },
                    enabled = draft.isNotBlank() && draft.trim() != promptText
                ) {
                    Text(
                        "保存提示词",
                        color = if (draft.isNotBlank() && draft.trim() != promptText) Primary else Muted,
                        fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    CardBox(bg = AmberBg, borderColor = AmberLine) {
        Text(
            "风险提示：模型靠这段指令输出三个调色 token 来生成调色方案。" +
                "大改指令（尤其删掉要求输出 retouch tokens、或改成中文指令）" +
                "可能导致模型不输出调色 token、调色直接失败，或效果变差。" +
                "改坏了点「恢复默认」即可。结构标签由程序自动拼接，不用自己写。",
            color = AmberInk, fontSize = 13.sp, lineHeight = 20.sp
        )
    }
    Spacer(Modifier.height(12.dp))
    CardBox(contentPadding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("完成后翻译成中文", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (translateEnabled) {
                        "英文分析生成完毕后，由翻译模型整段译成中文显示（不保留英文）。"
                    } else {
                        "关闭后分析说明保留英文原文。"
                    },
                    color = Muted, fontSize = 13.sp, lineHeight = 19.sp
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = translateEnabled,
                onCheckedChange = onTranslateChange,
                colors = SwitchDefaults.colors(checkedTrackColor = Primary)
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    CardBox(contentPadding = 20.dp) {
        Column {
            Text("LUT 精度", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "数值越大，色彩过渡越细腻，但渲染越慢。预览用低档更快出图；" +
                    "保存或分享时会按导出档重新渲染，不用重新调色。" +
                    "默认预览 33³、导出 65³。",
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
            Spacer(Modifier.height(14.dp))
            LutSizeRow("预览精度", lutPreviewSize, onLutPreviewChange)
            Spacer(Modifier.height(12.dp))
            LutSizeRow("导出精度", lutExportSize, onLutExportChange)
        }
    }
}

/** 关于二级页：后台运行权限、诊断日志、版本与许可。 */
@Composable
private fun AboutSettingsPage(onBack: () -> Unit) {
    SettingsHeader("关于懒虫调色", onBack = onBack)
    CardBox(contentPadding = 20.dp) {
        Column {
            val ctx = LocalContext.current
            var refresh by remember { mutableStateOf(0) }
            val notifOk = remember(refresh) {
                androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled()
            }
            val batteryOk = remember(refresh) {
                ctx.getSystemService(android.os.PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(ctx.packageName) == true
            }
            Text("后台运行", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "切后台/黑屏继续调色需要下面两项都打开。小米 HyperOS 在通知被关时" +
                    "会把处理中的进程冻结（计时走但不推进），电池策略非「无限制」也会冻结。",
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("通知权限", color = Ink, fontSize = 15.sp)
                Spacer(Modifier.width(8.dp))
                if (notifOk) Chip("已开启", ChipGreenBg, Green)
                else Chip("未开启", AmberBg, AmberInk)
                Spacer(Modifier.weight(1f))
                if (!notifOk) TextButton(onClick = {
                    runCatching {
                        ctx.startActivity(android.content.Intent(
                            android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
                        ).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                    }; refresh++
                }) { Text("去开启 ›", color = Primary, fontSize = 14.sp) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("电池无限制", color = Ink, fontSize = 15.sp)
                Spacer(Modifier.width(8.dp))
                if (batteryOk) Chip("已豁免", ChipGreenBg, Green)
                else Chip("未豁免", AmberBg, AmberInk)
                Spacer(Modifier.weight(1f))
                if (!batteryOk) TextButton(onClick = {
                    runCatching {
                        ctx.startActivity(android.content.Intent(
                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:" + ctx.packageName)
                        ))
                    }.onFailure {
                        runCatching { ctx.startActivity(android.content.Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + ctx.packageName))) }
                    }; refresh++
                }) { Text("去设置 ›", color = Primary, fontSize = 14.sp) }
            }
            Text(
                "另建议在系统设置里为懒虫调色开启「自启动」，并在最近任务里锁定卡片。" +
                    "若后台仍停滞，导出诊断日志发给开发者定位。",
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
            Spacer(Modifier.height(8.dp))
            var showLog by remember { mutableStateOf(false) }
            SecondaryButton(if (showLog) "收起诊断日志" else "查看诊断日志", onClick = { showLog = !showLog })
            if (showLog) {
                Spacer(Modifier.height(8.dp))
                val logText = remember(showLog) { com.lanchong.app.service.DiagLog.read(ctx) }
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(logText.takeLast(4000), color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Text(
        "懒虫调色 v${BuildConfig.VERSION_NAME} · Apache-2.0 开源 · 照片与调色全程本地处理，不出手机；" +
            "联网仅用于你在「模型管理」里主动下载权重包。权重存放在应用目录，卸载应用会一并删除。\n" +
            "模型许可：VeraRetouch 权重禁商用；FrameLite、OPUS-MT 以其各自开源许可为准。",
        color = Muted, fontSize = 12.sp, lineHeight = 18.sp
    )
}

/** LUT 精度三档选择行（17³ 快速 / 33³ 均衡 / 65³ 精细），选中态主蓝填充。 */
@Composable
private fun LutSizeRow(label: String, selected: Int, onSelect: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ink, fontSize = 15.sp)
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (size in SettingsStore.LUT_SIZES) {
                val isSelected = size == selected
                val hint = when (size) {
                    17 -> "快速"
                    65 -> "精细"
                    else -> "均衡"
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) Primary else CardColor)
                        .border(
                            1.dp,
                            if (isSelected) Primary else Line,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { onSelect(size) }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        "$size³ $hint",
                        color = if (isSelected) androidx.compose.ui.graphics.Color.White else Ink,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

/** 应用内更新卡片（规格第 13 节）：仅点击检查/下载时联网，不自动检查。 */
@Composable
private fun UpdateCard() {
    val ctx = LocalContext.current
    val state by com.lanchong.app.data.AppUpdater.state.collectAsState()
    CardBox(contentPadding = 20.dp) {
        Column {
            Text("检查更新", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "当前版本 v${BuildConfig.VERSION_NAME}。点检查才会联网查 GitHub 最新版，" +
                    "不自动检查、不后台推送。",
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
            Spacer(Modifier.height(10.dp))
            when (val s = state) {
                is com.lanchong.app.data.AppUpdater.State.Idle ->
                    PrimaryButton("检查更新") { com.lanchong.app.data.AppUpdater.check() }
                is com.lanchong.app.data.AppUpdater.State.Checking ->
                    PrimaryButton("正在检查…", enabled = false) {}
                is com.lanchong.app.data.AppUpdater.State.UpToDate -> {
                    Text("已是最新版本。", color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("再次检查") { com.lanchong.app.data.AppUpdater.check() }
                }
                is com.lanchong.app.data.AppUpdater.State.Available -> {
                    Text(
                        "发现新版 v${s.version}（${ModelStore.formatSize(s.asset.sizeBytes)}）",
                        color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                    if (s.notes.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(s.notes.take(600), color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton("下载更新") { com.lanchong.app.data.AppUpdater.download(ctx) }
                }
                is com.lanchong.app.data.AppUpdater.State.Downloading -> {
                    LinearProgressIndicator(
                        progress = {
                            if (s.total > 0) (s.downloaded.toFloat() / s.total).coerceIn(0f, 1f) else 0f
                        },
                        modifier = Modifier.fillMaxWidth().height(6.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = Primary, trackColor = SegBg
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "下载中 ${ModelStore.formatSize(s.downloaded)} / ${ModelStore.formatSize(s.total)}",
                        color = Muted, fontSize = 13.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("取消下载") { com.lanchong.app.data.AppUpdater.cancelDownload() }
                }
                is com.lanchong.app.data.AppUpdater.State.Downloaded -> {
                    Text("v${s.version} 已下载，点安装调系统安装器覆盖升级，权重与设置保留。",
                        color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton("安装更新") {
                        if (!com.lanchong.app.data.AppUpdater.install(ctx, s.file)) {
                            com.lanchong.app.data.AppUpdater.openInstallPermissionSettings(ctx)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("未授权？去设置允许安装") {
                        com.lanchong.app.data.AppUpdater.openInstallPermissionSettings(ctx)
                    }
                }
                is com.lanchong.app.data.AppUpdater.State.Failed -> {
                    val (msg, action) = com.lanchong.app.data.UpdatePolicy.errorText(s.error)
                    Text(msg, color = AmberInk, fontSize = 13.sp, lineHeight = 19.sp)
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(action) {
                        when (s.error) {
                            com.lanchong.app.data.UpdatePolicy.UpdateError.NoApkAsset ->
                                com.lanchong.app.data.AppUpdater.openReleasesPage(ctx)
                            com.lanchong.app.data.UpdatePolicy.UpdateError.InstallDenied ->
                                com.lanchong.app.data.AppUpdater.openInstallPermissionSettings(ctx)
                            else -> com.lanchong.app.data.AppUpdater.check()
                        }
                    }
                }
            }
        }
    }
}

/** 保存位置卡（规格第 14 节）：默认相册或 SAF 自定义目录，授权持久可清除。 */
@Composable
private fun SaveLocationCard() {
    val context = LocalContext.current
    var treeUri by remember { mutableStateOf(SettingsStore.saveTreeUri(context)) }
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            SettingsStore.setSaveTreeUri(context, uri.toString())
            treeUri = uri.toString()
        }
    }
    CardBox(contentPadding = 20.dp) {
        Column {
            Text("保存位置", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                if (treeUri == null) {
                    "当前：相册 Pictures/懒虫调色。调色结果保存为副本，永不覆盖原图。"
                } else {
                    "当前：自定义目录（${folderDisplayName(context, treeUri!!)}）。" +
                        "同名文件自动改名不覆盖；目录不可用时自动回退相册并提示。"
                },
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
            Spacer(Modifier.height(12.dp))
            PrimaryButton(if (treeUri == null) "选择保存文件夹" else "更换保存文件夹") {
                picker.launch(null)
            }
            if (treeUri != null) {
                Spacer(Modifier.height(8.dp))
                SecondaryButton("恢复默认（相册）") {
                    runCatching {
                        context.contentResolver.releasePersistableUriPermission(
                            Uri.parse(treeUri!!),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )
                    }
                    SettingsStore.setSaveTreeUri(context, null)
                    treeUri = null
                }
            }
        }
    }
}

private fun folderDisplayName(context: android.content.Context, treeUriText: String): String =
    runCatching {
        val uri = Uri.parse(treeUriText)
        val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
        val docUri = android.provider.DocumentsContract
            .buildDocumentUriUsingTree(uri, docId)
        context.contentResolver.query(
            docUri,
            arrayOf(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "已选文件夹"

/** 调色结果缓存卡（规格第 15 节）：占用展示 + 一键清除。 */
@Composable
private fun ResultCacheCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bytes by remember { mutableStateOf(0L) }
    var count by remember { mutableStateOf(0) }
    var cleared by remember { mutableStateOf(false) }
    var maxEntries by remember { mutableStateOf(SettingsStore.cacheMaxEntries(context)) }
    LaunchedEffect(cleared) {
        val (b, c) = withContext(Dispatchers.IO) {
            ResultCache.totalBytes(context) to ResultCache.entryCount(context)
        }
        bytes = b; count = c
    }
    CardBox(contentPadding = 20.dp) {
        Column {
            Text("调色结果缓存", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "同一张图同配置再次调色直接载入上次结果，不重跑模型。" +
                    "当前 $count 条 · ${ModelStore.formatSize(bytes)}" +
                    "（字节上限 500MB，超限自动清理最旧）。",
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("缓存条数上限", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Text(if (maxEntries == 0) "关闭" else "$maxEntries 条",
                    color = Primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Slider(
                value = maxEntries.toFloat(),
                onValueChange = { v ->
                    maxEntries = v.roundToInt()
                    SettingsStore.setCacheMaxEntries(context, maxEntries)
                },
                onValueChangeFinished = {
                    // 调小立即淘汰超额
                    scope.launch {
                        withContext(Dispatchers.IO) { ResultCache.prune(context) }
                        cleared = !cleared
                    }
                },
                valueRange = 0f..20f,
                steps = 19,
                colors = SliderDefaults.colors(thumbColor = Primary, activeTrackColor = Primary)
            )
            Text("最大 20 条，0 为关闭缓存（不读不写）。调小后立即清理超额的最旧结果。",
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
            Spacer(Modifier.height(12.dp))
            SecondaryButton("清除缓存", enabled = count > 0) {
                scope.launch {
                    withContext(Dispatchers.IO) { ResultCache.clear(context) }
                    cleared = !cleared
                }
            }
        }
    }
}
