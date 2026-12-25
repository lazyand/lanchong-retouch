package com.lanchong.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt


/**
 * 全屏详情（HyperOS 浅色风格）：浅灰底、图片居中完整等比、顶部返回/分享、底部工具条。
 * - 调色完成先到本页，默认分界线对比前后：竖直分界线可左右拖动，
 *   线左未调色图、线右调色图；拖动只移线不缩放，单击图片本身进沉浸看图。
 * - 非分界线模式：双指缩放、拖动平移、双击放大/还原，单击图片进沉浸看图。
 * - 「按住看原图」：按住覆盖显示真原图（未裁剪未调色），松开恢复当前
 *   显示（结果图/分界线状态与缩放均不受影响）。与分界线左图「调色前」
 *   （裁剪后未调色）是两回事，文案分开标注。
 */
@Composable
fun DetailScreen(
    resultBitmap: Bitmap,
    sourceBitmap: Bitmap?,
    /** 真原图（未裁剪未调色，降采样保留）；null 时按住按钮禁用。 */
    originalBitmap: Bitmap? = null,
    /** 左图（未调色图）标签：统一「调色前」。 */
    sourceLabel: String = "原图",
    sharing: Boolean,
    onBack: () -> Unit,
    onShare: () -> Unit,
    /** 单击图片本身进沉浸看图（拖分界线不触发） */
    onImageClick: () -> Unit = {},
    onSave: () -> Unit = {},
    saving: Boolean = false,
    /** 重新调色：回已选图改配置再开始 */
    onRegrade: () -> Unit = {}
) {
    // 默认进分界线对比（调色完成先对比前后）；无调色前图时退回单图
    var dividerMode by remember { mutableStateOf(sourceBitmap != null) }
    var showOriginal by remember { mutableStateOf(false) }
    var dividerFraction by remember { mutableFloatStateOf(0.5f) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    val aspect = resultBitmap.width.toFloat() / resultBitmap.height.toFloat()
    // 图片在容器内的完整等比显示矩形（px）
    val rectW: Float
    val rectH: Float
    if (containerSize.width > 0 && containerSize.height > 0) {
        val cw = containerSize.width.toFloat()
        val ch = containerSize.height.toFloat()
        if (cw / ch > aspect) {
            rectH = ch; rectW = ch * aspect
        } else {
            rectW = cw; rectH = cw / aspect
        }
    } else {
        rectW = 0f; rectH = 0f
    }

    fun clampOffset(o: Offset, s: Float): Offset {
        val maxX = (rectW * (s - 1f) / 2f).coerceAtLeast(0f)
        val maxY = (rectH * (s - 1f) / 2f).coerceAtLeast(0f)
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Bg)) {
    // 横屏：顶/底栏压缩、隐藏操作提示，图片区最大化
    val landscape = maxWidth > maxHeight
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        // 顶部栏：返回 / 标题 / 分享
        // 顶栏固定高度、标题居中 overlay：标题文案长短不挤压两侧按钮（防 layout shift）
        Box(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp)) {
            TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart)) {
                Text("‹ 返回", color = Primary, fontSize = 16.sp, maxLines = 1)
            }
            Text(
                when {
                    showOriginal -> "原图（未裁剪未调色）"
                    dividerMode -> "$sourceLabel / 调色后"
                    else -> "调色结果"
                },
                color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 88.dp)
            )
            TextButton(
                onClick = onShare, enabled = !sharing,
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                Text(
                    if (sharing) "准备中…" else "分享",
                    color = if (sharing) Muted else Primary, fontSize = 16.sp, maxLines = 1
                )
            }
        }

        // 图片区
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .onSizeChanged { containerSize = it },
            contentAlignment = Alignment.Center
        ) {
            if (rectW > 0f) {
                val density = LocalDensity.current
                val rectWDp = with(density) { rectW.toDp() }
                val rectHDp = with(density) { rectH.toDp() }
                Box(
                    Modifier
                        .size(rectWDp, rectHDp)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        }
                        .then(
                            if (dividerMode) {
                                Modifier
                                    // 单击图片进沉浸；拖动移线时 tap 取消不误触
                                    .pointerInput(Unit) {
                                        detectTapGestures(onTap = { onImageClick() })
                                    }
                                    .pointerInput(rectW) {
                                    detectDragGestures(
                                        onDragStart = { pos ->
                                            dividerFraction =
                                                (pos.x / rectW).coerceIn(0f, 1f)
                                        },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            dividerFraction =
                                                (change.position.x / rectW).coerceIn(0f, 1f)
                                        }
                                    )
                                }
                            } else {
                                Modifier
                                    .pointerInput(rectW, rectH) {
                                        detectTransformGestures { centroid, pan, zoom, _ ->
                                            // 以双指中心为锚缩放（与沉浸页同逻辑）
                                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                                            val effZoom = newScale / scale
                                            val center = Offset(rectW / 2f, rectH / 2f)
                                            val anchored = (centroid - center) *
                                                (1f - effZoom) + offset * effZoom + pan
                                            scale = newScale
                                            offset = clampOffset(anchored, newScale)
                                        }
                                    }
                                    .pointerInput(Unit) {
                                        detectTapGestures(
                                            onTap = { onImageClick() },
                                            onDoubleTap = {
                                                if (scale > 1f) {
                                                    scale = 1f
                                                    offset = Offset.Zero
                                                } else {
                                                    scale = 2.5f
                                                }
                                            }
                                        )
                                    }
                            }
                        )
                ) {
                    // 底：调色结果（整幅）
                    Image(
                        bitmap = resultBitmap.asImageBitmap(),
                        contentDescription = "调色结果",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.FillBounds
                    )
                    if (dividerMode && sourceBitmap != null) {
                        // 两图完全重叠同位置同尺寸：上层原图整幅绘制，
                        // 用 clipRect 只露出分界线左侧，拖线即「刮开/揭示」对比。
                        // （v1.2 用窄 Box 裁切，子图被约束压扁成半张缩略图，已修正。）
                        Image(
                            bitmap = sourceBitmap.asImageBitmap(),
                            contentDescription = sourceLabel,
                            modifier = Modifier
                                .fillMaxSize()
                                .drawWithContent {
                                    clipRect(
                                        left = 0f,
                                        top = 0f,
                                        right = size.width * dividerFraction,
                                        bottom = size.height
                                    ) {
                                        this@drawWithContent.drawContent()
                                    }
                                },
                            contentScale = ContentScale.FillBounds
                        )
                        // 分界线 + 把手
                        Box(
                            Modifier
                                .offset {
                                    IntOffset(
                                        (rectW * dividerFraction).roundToInt() - 1, 0
                                    )
                                }
                                .width(2.dp)
                                .fillMaxHeight()
                                .background(Color.White)
                        )
                        Box(
                            Modifier
                                .offset {
                                    IntOffset(
                                        (rectW * dividerFraction).roundToInt() -
                                            with(density) { 18.dp.roundToPx() },
                                        (rectH / 2f).roundToInt() -
                                            with(density) { 18.dp.roundToPx() }
                                    )
                                }
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "‹›", color = Color.Black,
                                fontSize = 16.sp, fontWeight = FontWeight.Bold
                            )
                        }
                        // 左右标注
                        DetailTag(sourceLabel, Modifier.align(Alignment.TopStart))
                        DetailTag("调色后", Modifier.align(Alignment.TopEnd))
                    }
                }
            }
            // 按住看原图：覆盖层显示真原图（自身比例完整等比），
            // 不动下层结果图/分界线/缩放状态，松开即恢复。
            if (showOriginal && originalBitmap != null) {
                Box(
                    Modifier.fillMaxSize().background(Bg),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = originalBitmap.asImageBitmap(),
                        contentDescription = "原图（未裁剪未调色）",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                    DetailTag(
                        "原图 · 未裁剪未调色",
                        Modifier.align(Alignment.TopStart)
                    )
                }
            }
        }

        // 底部工具条：分界线开关 + 按住看原图 + 操作提示
        // 底栏固定总高：提示文案行数/按钮文案变化不改变图片区高度（防 layout shift）
        Column(
            Modifier.fillMaxWidth()
                .height(if (landscape) 112.dp else 168.dp)
                .padding(horizontal = 20.dp, vertical = if (landscape) 6.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val dividerAvailable = sourceBitmap != null
            val originalAvailable = originalBitmap != null
            Row(
                horizontalArrangement =
                    androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            when {
                                dividerMode -> Primary
                                dividerAvailable -> CardColor
                                else -> SegBg
                            }
                        )
                        .clickable(enabled = dividerAvailable) {
                            dividerMode = !dividerMode
                            if (dividerMode) {
                                // 进分界线模式先还原缩放，拖动只移线
                                scale = 1f
                                offset = Offset.Zero
                                dividerFraction = 0.5f
                            }
                        }
                        .width(150.dp).padding(vertical = 11.dp)
                ) {
                    Text(
                        if (dividerMode) "关闭分界线" else "分界线对比",
                        color = when { dividerMode -> Color.White; dividerAvailable -> Ink; else -> Muted },
                        fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center, maxLines = 1,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                // 按住看真原图（未裁剪未调色）：按下显示、松开恢复，
                // 不改变分界线/缩放状态。与分界线左图「调色前」区分。
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            when {
                                showOriginal -> Primary
                                originalAvailable -> CardColor
                                else -> SegBg
                            }
                        )
                        .then(
                            if (originalAvailable) {
                                Modifier.pointerInput(Unit) {
                                    detectTapGestures(
                                        onPress = {
                                            showOriginal = true
                                            try {
                                                tryAwaitRelease()
                                            } finally {
                                                showOriginal = false
                                            }
                                        }
                                    )
                                }
                            } else Modifier
                        )
                        .width(150.dp).padding(vertical = 11.dp)
                ) {
                    Text(
                        if (showOriginal) "原图显示中" else "按住看原图",
                        color = when { showOriginal -> Color.White; originalAvailable -> Ink; else -> Muted },
                        fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center, maxLines = 1,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement =
                    androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Primary)
                        .clickable(enabled = !saving) { onSave() }
                        .width(150.dp).padding(vertical = 11.dp)
                ) {
                    Text(
                        if (saving) "保存中…" else "保存副本",
                        color = Color.White, fontSize = 15.sp,
                        fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                        maxLines = 1, modifier = Modifier.fillMaxWidth()
                    )
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(CardColor)
                        .clickable { onRegrade() }
                        .width(150.dp).padding(vertical = 11.dp)
                ) {
                    Text(
                        "重新调色", color = Ink, fontSize = 15.sp,
                        fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                        maxLines = 1, modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            if (!landscape) {
            Spacer(Modifier.height(8.dp))
            // 固定两行高预留：文案 1/2 行切换不挤压上方图片与按钮
            Box(Modifier.fillMaxWidth().height(36.dp), contentAlignment = Alignment.TopCenter) {
            Text(
                when {
                    showOriginal -> "真原图：未裁剪、未调色；松开恢复"
                    !dividerAvailable -> "${sourceLabel}不可用，无法对比；双指缩放、双击还原"
                    dividerMode -> "左右拖动分界线对比前后 · 单击图片沉浸看图 · 按住看真原图"
                    else -> "单击图片沉浸看图 · 双指缩放 · 双击还原 · 按住看原图"
                },
                color = Muted, fontSize = 13.sp, lineHeight = 18.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
            )
            }
            }
        }
    }
    }
}

@Composable
private fun DetailTag(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(10.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(text, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
