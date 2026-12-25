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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontFamily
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
    Root("设置"), Models("模型管理"), Permissions("权限"),
    Appearance("外观"), Retouch("调色"), Export("导出与存储"), About("关于"), DiagLog("诊断日志")
}

/**
 * 设置页（v2.3.4 多级目录）：一级分组入口行 + 状态摘要，二级页具体选项，
 * Push/Pop 视差转场。全部设置持久化并真实生效，不丢功能。
 */
@Composable
internal fun SettingsScreen(
    openModelsInitially: Boolean = false,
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
    compareOnFinish: Boolean,
    onCompareOnFinishChange: (Boolean) -> Unit,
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
    var page by remember(openModelsInitially) { mutableStateOf(if (openModelsInitially) SettingsPage.Models else SettingsPage.Root) }
    BackHandler(enabled = page != SettingsPage.Root) {
        page = if (page == SettingsPage.DiagLog) SettingsPage.About else SettingsPage.Root
    }

    // retouchReady 由调用方走就绪唯一入口查清单传入（审计 P1-6），
    // 不再拿 missing.isEmpty() 当就绪绕过清单。
    // 卡片边距 15dp 由调用方页面 padding 给定，转场容器全幅不内缩（白柱根因修复 v2.3.23）
    PageHost(
        target = page,
        order = { when (it) { SettingsPage.Root -> 0; SettingsPage.DiagLog -> 2; else -> 1 } },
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
                    SettingsCard() {
                        Column {
                            SettingsEntryRow(
                                "模型管理",
"${listOf(retouchReady, frameliteReady, hasTranslateModel).count { it }}/3 已就绪"
                            , icon = "models") { page = SettingsPage.Models }
                            EntryDivider()
                            run {
                                val ctx = LocalContext.current
                                val notifOk = androidx.core.app.NotificationManagerCompat
                                    .from(ctx).areNotificationsEnabled()
                                val batteryOk = ctx.getSystemService(
                                    android.os.PowerManager::class.java
                                )?.isIgnoringBatteryOptimizations(ctx.packageName) == true
                                SettingsEntryRow(
                                    "权限",
                                    when {
                                        notifOk && batteryOk -> "通知与电池已就绪"
                                        !notifOk && !batteryOk -> "通知、电池未开启"
                                        !notifOk -> "通知未开启"
                                        else -> "电池未豁免"
                                    },
                                    icon = "permissions"
                                ) { page = SettingsPage.Permissions }
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    SettingsCard() {
                        Column {
                            SettingsEntryRow("外观", appTheme.label, icon = "appearance") { page = SettingsPage.Appearance }
                            EntryDivider()
                            SettingsEntryRow(
                                "调色",
                                if (smartCropEnabled) "智能构图开" else "智能构图关"
                            , icon = "retouch") { page = SettingsPage.Retouch }
                            EntryDivider()
                            SettingsEntryRow("导出与存储",
                                "JPEG $jpegQuality · " +
                                    if (SettingsStore.saveTreeUri(LocalContext.current) != null)
                                        "自定义目录" else "相册",
                                icon = "export") { page = SettingsPage.Export }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    SettingsCard() {
                        Column {
                            SettingsEntryRow("关于", "v${BuildConfig.VERSION_NAME}", icon = "about") {
                                page = SettingsPage.About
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
                    SettingsCard() {
                        Column {
                            AppTheme.entries.forEachIndexed { index, theme ->
                                if (index > 0) Box(
                                    Modifier.fillMaxWidth().height(1.dp).background(Line))
                                val selected = theme == appTheme
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable { onThemeChange(theme) }
                                        .height(64.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(theme.label, color = Ink,
                                        fontSize = 17.sp)
                                    Spacer(Modifier.weight(1f))
                                    if (selected) Icon(SettingsIcons.Check,
                                        contentDescription = null, tint = Primary,
                                        modifier = Modifier.width(22.dp).height(22.dp))
                                }
                            }
                        }
                    }
                }
                SettingsPage.Retouch -> RetouchSettingsPage(
                    smartCropEnabled = smartCropEnabled,
                    onSmartCropChange = onSmartCropChange,
                    compareOnFinish = compareOnFinish,
                    onCompareOnFinishChange = onCompareOnFinishChange,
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
                    SettingsCard(verticalPadding = 18.dp) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("JPEG 保存质量", color = Ink, fontSize = 17.sp)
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
                    SettingsCard(verticalPadding = 18.dp) {
                        Column {
                            Text("权重占用", color = Ink, fontSize = 17.sp)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "调色权重 ${ModelStore.formatSize(modelFiles.sumOf { it.length() })}" +
                                    " · 构图模型 ${ModelStore.formatSize(frameliteBytes)}。" +
                                    "权重存放在应用目录，卸载应用会一并删除；可在「模型管理」里逐个删除。",
                                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    SaveLocationCard()
                    Spacer(Modifier.height(12.dp))
                    ResultCacheCard()
                }
                SettingsPage.Permissions -> PermissionsSettingsPage(
                    onBack = { page = SettingsPage.Root }
                )
                SettingsPage.About -> AboutSettingsPage(
                    onBack = { page = SettingsPage.Root },
                    onOpenDiagLog = { page = SettingsPage.DiagLog }
                )
                SettingsPage.DiagLog -> DiagLogSettingsPage(
                    onBack = { page = SettingsPage.About }
                )
            }
        }
    }
}

/**
 * 设置页头：一级/二级统一，圆形返回按钮左上、标题居中。
 */
@Composable
private fun SettingsHeader(title: String, onBack: () -> Unit) {
    // 圆形白底返回按钮左上、标题居中粗黑
    Box(Modifier.fillMaxWidth().height(52.dp)) {
        Box(
            Modifier.width(48.dp).height(48.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(LocalPalette.current.card)
                .border(1.dp, Line, RoundedCornerShape(999.dp))
                .clickable { onClickBack(onBack) },
            contentAlignment = Alignment.Center
        ) {
            Icon(SettingsIcons.Back,
                contentDescription = "返回", tint = Ink,
                modifier = Modifier.width(26.dp).height(26.dp))
        }
        Text(
            title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center)
        )
    }
    Spacer(Modifier.height(16.dp))
}

private fun onClickBack(onBack: () -> Unit) = onBack()

/** 分组小标题：13sp 灰色左对齐，卡片上方。 */
@Composable
private fun GroupLabel(text: String) {
    Text(text, color = Muted, fontSize = 13.sp)
    Spacer(Modifier.height(8.dp))
}

/**
 * 行内图标：自研手绘矢量图标（24 视口、线宽 2、圆角端点），28dp 显示，
 * 黑色方正整齐。
 */
@Composable
private fun SettingsRowIcon(kind: String) {
    Icon(SettingsIcons.byKind(kind), contentDescription = null, tint = Ink,
        modifier = Modifier.width(28.dp).height(28.dp))
}

/**
 * 设置分组卡：扁平白卡、无阴影、圆角 28dp，
 * 内边距横 16dp 竖 6dp。行内为左图标单行标题加右侧状态值，
 * 图标为自研手绘矢量（ui/SettingsIcons.kt）。
 */
@Composable
private fun SettingsCard(
    bg: androidx.compose.ui.graphics.Color? = null,
    verticalPadding: androidx.compose.ui.unit.Dp = 6.dp,
    content: @Composable () -> Unit
) {
    Box(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(bg ?: LocalPalette.current.card)
            .padding(horizontal = 16.dp, vertical = verticalPadding)
    ) { content() }
}

/** 一级入口行：28dp 图标 + 17sp 单行标题 + 右侧 15sp 灰状态值 + ›，行高 64dp。 */
@Composable
private fun SettingsEntryRow(
    title: String, summary: String, icon: String = "info", onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .clickable { onClick() }
            .height(64.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SettingsRowIcon(icon)
        Spacer(Modifier.width(16.dp))
        Text(title, color = Ink, fontSize = 17.sp, maxLines = 1)
        Spacer(Modifier.weight(1f))
        Text(summary, color = Muted, fontSize = 15.sp, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Icon(SettingsIcons.Chevron,
            contentDescription = null, tint = Muted,
            modifier = Modifier.width(20.dp).height(20.dp))
    }
}

@Composable
private fun EntryDivider() {
    // 分割线几乎贯穿卡片：左起图标左缘、右至 chevron 前
    Box(
        Modifier.fillMaxWidth().padding(start = 0.dp, end = 26.dp)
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
    SettingsCard(verticalPadding = 18.dp) {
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
    compareOnFinish: Boolean,
    onCompareOnFinishChange: (Boolean) -> Unit,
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
    SettingsCard(verticalPadding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("先智能构图再调色", color = Ink, fontSize = 17.sp)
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
    SettingsCard(verticalPadding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("调色完成默认显示对比线", color = Ink, fontSize = 17.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (compareOnFinish) {
                        "调色完成直接进入分界线对比页，拖动对比线看调色前后。"
                    } else {
                        "关闭时调色完成先看分析结果，点图片再进分界线对比。"
                    },
                    color = Muted, fontSize = 13.sp, lineHeight = 19.sp
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = compareOnFinish,
                onCheckedChange = onCompareOnFinishChange,
                colors = SwitchDefaults.colors(checkedTrackColor = Primary)
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    var draft by remember(promptText) { mutableStateOf(promptText) }
    SettingsCard(verticalPadding = 18.dp) {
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
    SettingsCard(bg = AmberBg) {
        Text(
            "风险提示：模型靠这段指令输出三个调色 token 来生成调色方案。" +
                "大改指令（尤其删掉要求输出 retouch tokens、或改成中文指令）" +
                "可能导致模型不输出调色 token、调色直接失败，或效果变差。" +
                "改坏了点「恢复默认」即可。结构标签由程序自动拼接，不用自己写。",
            color = AmberInk, fontSize = 13.sp, lineHeight = 20.sp
        )
    }
    Spacer(Modifier.height(12.dp))
    SettingsCard(verticalPadding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("完成后翻译成中文", color = Ink, fontSize = 17.sp)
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
    SettingsCard(verticalPadding = 18.dp) {
        Column {
            Text("LUT 精度", color = Ink, fontSize = 17.sp)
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

/** 关于页诊断日志入口行：标题+副标题（大小/最近时间）+箭头，动作收进详情页。 */
@Composable
private fun DiagLogEntryRow(onClick: () -> Unit) {
    val ctx = LocalContext.current
    val size = remember { com.lanchong.app.service.DiagLog.sizeBytes(ctx) }
    val modified = remember { com.lanchong.app.service.DiagLog.lastModified(ctx) }
    val subtitle = if (size <= 0L) "暂无日志" else {
        val time = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
            .format(java.util.Date(modified))
        "${ModelStore.formatSize(size)} · 最近 $time"
    }
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.height(64.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SettingsRowIcon("log")
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text("诊断日志", color = Ink, fontSize = 17.sp, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = Muted, fontSize = 13.sp, maxLines = 1)
        }
        Icon(SettingsIcons.Chevron, contentDescription = null, tint = Muted,
            modifier = Modifier.width(20.dp).height(20.dp))
    }
}

/** 顶栏圆形图标按钮（与返回按钮同形制），tint 区分普通/破坏性动作。 */
@Composable
private fun HeaderIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Box(
        Modifier.width(48.dp).height(48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(LocalPalette.current.card)
            .border(1.dp, Line, RoundedCornerShape(999.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = desc, tint = tint,
            modifier = Modifier.width(24.dp).height(24.dp))
    }
}

/**
 * 诊断日志详情页：顶栏标题+复制/清除图标（清除红色、确认弹窗），
 * 推理线程信息置顶，正文等宽字体可选中、随页面滚动；空状态文案。
 */
@Composable
private fun DiagLogSettingsPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var logVersion by remember { mutableStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val logText = remember(logVersion) { com.lanchong.app.service.DiagLog.read(ctx) }
    val threadInfo = remember {
        runCatching { com.lanchong.app.engine.NativeEngine.nativeInfo() }
            .getOrDefault("线程信息读取失败")
    }
    LaunchedEffect(Unit) {
        com.lanchong.app.service.DiagLog.log(ctx, "线程策略: $threadInfo")
    }
    // 顶栏：返回左、标题居中、复制/清除右（次要动作收进顶栏，不堆按钮）
    Box(Modifier.fillMaxWidth().height(52.dp)) {
        Box(
            Modifier.width(48.dp).height(48.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(LocalPalette.current.card)
                .border(1.dp, Line, RoundedCornerShape(999.dp))
                .clickable { onBack() },
            contentAlignment = Alignment.Center
        ) {
            Icon(SettingsIcons.Back, contentDescription = "返回", tint = Ink,
                modifier = Modifier.width(26.dp).height(26.dp))
        }
        Text("诊断日志", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center))
        Row(
            Modifier.align(Alignment.CenterEnd),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HeaderIconButton(SettingsIcons.Copy, "复制日志", if (copied) Green else Ink) {
                val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText(
                    "懒虫调色诊断日志", logText))
                copied = true
            }
            HeaderIconButton(SettingsIcons.Delete, "清除日志", Red) { confirmClear = true }
        }
    }
    Spacer(Modifier.height(16.dp))
    Text("推理线程：$threadInfo", color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
    Spacer(Modifier.height(12.dp))
    SettingsCard(verticalPadding = 16.dp) {
        if (logText.isBlank()) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(SettingsIcons.Log, contentDescription = null, tint = Muted,
                    modifier = Modifier.width(36.dp).height(36.dp))
                Spacer(Modifier.height(10.dp))
                Text("暂无诊断日志", color = Ink, fontSize = 15.sp)
                Spacer(Modifier.height(4.dp))
                Text("调色处理时会自动记录阶段与后台状态。",
                    color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
            }
        } else {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(
                    logText, color = Ink, fontSize = 11.sp, lineHeight = 16.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清除诊断日志？") },
            text = { Text("清除后无法恢复。排查问题时可能需要这份日志，建议先复制保存。") },
            confirmButton = {
                TextButton(onClick = {
                    com.lanchong.app.service.DiagLog.clear(ctx)
                    confirmClear = false; copied = false; logVersion++
                }) { Text("清除", color = Red) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            }
        )
    }
}

/** 权限二级页：通知权限、电池无限制（后台运行保活）。诊断日志只在关于页。 */
@Composable
private fun PermissionsSettingsPage(onBack: () -> Unit) {
    SettingsHeader("权限", onBack = onBack)
    SettingsCard(verticalPadding = 18.dp) {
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
            Text("后台运行", color = Ink, fontSize = 17.sp)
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
                    "若后台仍停滞，在「关于」页导出诊断日志发给开发者定位。",
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
        }
    }
}

/** 关于二级页：检查更新、版本与许可。 */
@Composable
private fun AboutSettingsPage(onBack: () -> Unit, onOpenDiagLog: () -> Unit) {
    SettingsHeader("关于懒虫调色", onBack = onBack)
    UpdateCard()
    Spacer(Modifier.height(12.dp))
    SettingsCard() {
        DiagLogEntryRow(onClick = onOpenDiagLog)
    }
    Spacer(Modifier.height(12.dp))
    Text(
        "懒虫调色 v${BuildConfig.VERSION_NAME} · GPL-3.0 开源 · 照片与调色全程本地处理，不出手机；" +
            "联网仅用于你在「模型管理」里主动下载权重包、以及在上方主动检查更新。" +
            "权重存放在应用目录，卸载应用会一并删除。\n" +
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
    SettingsCard(verticalPadding = 18.dp) {
        Column {
            Text("检查更新", color = Ink, fontSize = 17.sp)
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
    SettingsCard(verticalPadding = 18.dp) {
        Column {
            Text("保存位置", color = Ink, fontSize = 17.sp)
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
    SettingsCard(verticalPadding = 18.dp) {
        Column {
            Text("调色结果缓存", color = Ink, fontSize = 17.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                "同一张图同配置再次调色直接载入上次结果，不重跑模型。" +
                    "当前 $count 条 · ${ModelStore.formatSize(bytes)}" +
                    "（字节上限 500MB，超限自动清理最旧）。",
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("缓存条数上限", color = Ink, fontSize = 17.sp)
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
