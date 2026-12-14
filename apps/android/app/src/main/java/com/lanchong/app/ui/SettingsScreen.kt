package com.lanchong.app.ui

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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lanchong.app.data.ModelStore
import com.lanchong.app.data.SettingsStore
import java.io.File
import kotlin.math.roundToInt

/**
 * 设置页：模型配置导入/状态、Auto 提示词、是否翻译、LUT 精度、保存质量。
 * 全部持久化（SettingsStore / 权重目录）并真实生效。
 */
@Composable
internal fun SettingsScreen(
    missing: List<Triple<String, String, Long>>,
    modelFiles: List<File>,
    importing: Boolean,
    onImportZip: () -> Unit,
    onImportSingle: () -> Unit,
    onManageModels: () -> Unit,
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
    TopBar("设置", onBack = onBack)
    Spacer(Modifier.height(16.dp))

    // ---- 模型配置 ----
    Text("模型配置", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    CardBox {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("权重状态", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(8.dp))
                if (missing.isEmpty()) Chip("全部就绪", androidx.compose.ui.graphics.Color(0xFFF0FDF4), Green)
                else Chip("缺 ${missing.size} 个文件", AmberBg, AmberInk)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onManageModels) {
                    Text("管理文件 ›", color = Primary, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (missing.isEmpty()) {
                    "5 个权重文件齐全，共 ${ModelStore.formatSize(modelFiles.sumOf { it.length() })}，可离线调色。"
                } else {
                    "缺少：${missing.joinToString("、") { it.first }}。" +
                        "权重包约 807 MB，不进 APK，导入 zip 后即可离线调色。"
                },
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton(
                if (importing) "导入中…（大文件请稍候）" else "导入权重包 zip（一键）",
                enabled = !importing,
                onClick = onImportZip
            )
            Spacer(Modifier.height(10.dp))
            SecondaryButton("逐个导入单个文件", enabled = !importing, onClick = onImportSingle)
        }
    }

    Spacer(Modifier.height(24.dp))

    // ---- 智能构图（FrameLite 先裁后调）----
    Text("智能构图", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    CardBox {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("先智能构图再调色", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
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
    CardBox {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("构图模型", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(8.dp))
                if (frameliteReady) {
                    Chip("已导入", androidx.compose.ui.graphics.Color(0xFFF0FDF4), Green)
                } else {
                    Chip("未导入", AmberBg, AmberInk)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (frameliteReady) {
                    "FrameLite 构图模型已就绪（${ModelStore.formatSize(frameliteBytes)}），" +
                        "与调色权重分开存放。关闭上方开关则不裁剪。"
                } else {
                    "导入 FrameLite 构图模型包 zip 后即可先裁后调；" +
                        "未导入时不裁剪、直接调色，不影响使用。"
                },
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
            Spacer(Modifier.height(14.dp))
            SecondaryButton(
                if (importing) "导入中…（大文件请稍候）" else "导入构图模型包（.zip）",
                enabled = !importing,
                onClick = onImportFrameliteModel
            )
            if (frameliteReady) {
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onDeleteFrameliteModel, enabled = !importing) {
                    Text("删除构图模型", color = AmberInk, fontSize = 14.sp)
                }
            }
        }
    }
    Spacer(Modifier.height(24.dp))

    // ---- 提示词 ----
    Text("自动调色提示词", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    var draft by remember(promptText) { mutableStateOf(promptText) }
    CardBox {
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
                ) {
                    Text("恢复默认", color = Primary, fontSize = 14.sp)
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { onSavePrompt(draft) },
                    enabled = draft.isNotBlank() && draft.trim() != promptText
                ) {
                    Text(
                        "保存提示词",
                        color = if (draft.isNotBlank() && draft.trim() != promptText) {
                            Primary
                        } else {
                            Muted
                        },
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

    Spacer(Modifier.height(24.dp))

    // ---- 分析翻译 ----
    Text("分析说明", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    CardBox {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("完成后翻译成中文", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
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
    CardBox {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("翻译模型", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(8.dp))
                if (hasTranslateModel) {
                    Chip("专用模型", androidx.compose.ui.graphics.Color(0xFFF0FDF4), Green)
                } else {
                    Chip("复用调色大脑", AmberBg, AmberInk)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                translateModelDesc +
                    " 导入 OPUS-MT 翻译包 zip（约 150 MB）即可，整段翻译约数秒，" +
                    "与调色权重分开存放，不影响调色。旧版 .gguf 翻译模型仍可导入兼容。",
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
            Spacer(Modifier.height(14.dp))
            SecondaryButton(
                if (importing) "导入中…（大文件请稍候）" else "导入翻译模型包（.zip）",
                enabled = !importing,
                onClick = onImportTranslateModel
            )
            if (hasTranslateModel) {
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onDeleteTranslateModel, enabled = !importing) {
                    Text("删除专用翻译模型", color = AmberInk, fontSize = 14.sp)
                }
            }
        }
    }

    Spacer(Modifier.height(24.dp))

    // ---- 后台运行 (v2.2 HyperOS 冻结修复引导) ----
    Text("后台运行", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    CardBox {
        Column {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            var refresh by remember { mutableStateOf(0) }
            val notifOk = remember(refresh) {
                androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled()
            }
            val batteryOk = remember(refresh) {
                ctx.getSystemService(android.os.PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(ctx.packageName) == true
            }
            Text(
                "切后台/黑屏继续调色需要下面两项都打开。小米 HyperOS 在通知被关时" +
                    "会把处理中的进程冻结（计时走但不推进），电池策略非「无限制」也会冻结。",
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("通知权限", color = Ink, fontSize = 15.sp)
                Spacer(Modifier.width(8.dp))
                if (notifOk) Chip("已开启", androidx.compose.ui.graphics.Color(0xFFF0FDF4), Green)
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
                if (batteryOk) Chip("已豁免", androidx.compose.ui.graphics.Color(0xFFF0FDF4), Green)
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

    Spacer(Modifier.height(24.dp))

    // ---- LUT 精度（预览/导出分档）----
    Text("调色精度", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    CardBox {
        Column {
            Text("LUT 精度", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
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

    Spacer(Modifier.height(24.dp))

    // ---- 保存质量 ----
    Text("保存", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    CardBox {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("JPEG 保存质量", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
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

    Spacer(Modifier.height(24.dp))
    Text(
        "懒虫调色 v2.2 · 纯离线运行，照片不出手机。权重存放在应用目录，卸载应用会一并删除。\n" +
            "调色时切到后台会继续处理，进度显示在通知栏；通知权限与电池无限制需开启，否则小米系统会冻结后台处理（见上方「后台运行」）。",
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
                        .background(if (isSelected) Primary else androidx.compose.ui.graphics.Color.White)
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
