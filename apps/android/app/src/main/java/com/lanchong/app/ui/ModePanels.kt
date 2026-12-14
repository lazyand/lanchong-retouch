package com.lanchong.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lanchong.app.engine.Modes

/** 风格面板：中文标签 chips（内部映射英文 prompt）+ 自定义输入。 */
@Composable
internal fun StylePanel(
    selectedTagZh: String?,
    onTagSelect: (String) -> Unit,
    customText: String,
    onCustomChange: (String) -> Unit
) {
    CardBox {
        Column {
            Text("选择风格", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text("点选一种风格，或在下方自己描述。", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            Modes.STYLE_TAGS.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (zh, _) ->
                        val selected = selectedTagZh == zh && customText.isBlank()
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (selected) Primary else Color(0xFFF1F5F9))
                                .clickable { onTagSelect(zh) }
                                .padding(horizontal = 8.dp, vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                zh,
                                color = if (selected) Color.White else Ink,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
                Spacer(Modifier.height(8.dp))
            }
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = customText,
                onValueChange = onCustomChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("自定义风格，如：清新日系、暖调夕阳…", fontSize = 14.sp) },
                minLines = 2,
                shape = RoundedCornerShape(14.dp)
            )
            if (customText.isNotBlank() && Modes.containsChinese(customText)) {
                Spacer(Modifier.height(8.dp))
                val converted = Modes.convertStyleInput(customText)
                Text(
                    if (Modes.containsChinese(converted))
                        "提示：模型对英文描述效果最佳，已自动转换常用词，未识别的中文将原样传入，可能影响效果。"
                    else
                        "已自动转换为英文指令喂给模型（界面中文不影响效果）。",
                    color = AmberInk, fontSize = 12.sp, lineHeight = 17.sp
                )
            }
        }
    }
}

/** 参数面板：官方 operator 滑杆，中文标签，-100..100。 */
@Composable
internal fun ParamPanel(
    values: Map<String, Float>,
    onValueChange: (String, Float) -> Unit,
    mixerExpanded: Boolean,
    onToggleMixer: () -> Unit,
    onReset: () -> Unit
) {
    CardBox {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("调色参数", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onReset) {
                    Text("全部归零", color = Primary, fontSize = 14.sp)
                }
            }
            Text(
                "拖动滑杆设定目标参数，模型据此生成调色方案。全部为 0 时不做调整。",
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp
            )
            Spacer(Modifier.height(8.dp))
            ParamGroup("光线", Modes.LIGHT_PARAMS, values, onValueChange)
            ParamGroup("色彩与色温", Modes.TEMP_PARAMS, values, onValueChange)
            Row(
                Modifier.fillMaxWidth().clickable { onToggleMixer() }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "特定色彩（红橙黄绿青蓝紫品红）",
                    color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.weight(1f))
                Text(if (mixerExpanded) "收起 ‹" else "展开 ›", color = Primary, fontSize = 14.sp)
            }
            if (mixerExpanded) {
                ParamGroup(null, Modes.MIXER_PARAMS, values, onValueChange)
            }
        }
    }
}

@Composable
private fun ParamGroup(
    title: String?,
    defs: List<Modes.ParamDef>,
    values: Map<String, Float>,
    onValueChange: (String, Float) -> Unit
) {
    if (title != null) {
        Spacer(Modifier.height(8.dp))
        Text(title, color = Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
    defs.forEach { def ->
        val value = values[def.key] ?: 0f
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(def.labelZh, color = Ink, fontSize = 14.sp, modifier = Modifier.width(96.dp))
            Slider(
                value = value,
                onValueChange = { onValueChange(def.key, it) },
                valueRange = -100f..100f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = Primary,
                    activeTrackColor = Primary,
                    inactiveTrackColor = Line
                )
            )
            Text(
                "%+d".format(value.toInt()),
                color = if (value == 0f) Muted else Primary,
                fontSize = 13.sp,
                modifier = Modifier.width(40.dp)
            )
        }
    }
}
