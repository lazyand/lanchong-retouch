package com.lanchong.app.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * 沉浸看图（相册式）：黑底全屏、双指缩放+拖动、双击放大/还原、
 * 单击切换顶/底 UI 显隐。调色进行中打开时底层任务不中断，
 * 结果出来后图片自动换成调色结果（bitmap 由调用方派生传入）。
 */
@Composable
internal fun ImmersiveScreen(
    bitmap: Bitmap,
    title: String,
    subtitle: String,
    canCompare: Boolean,
    onCompare: () -> Unit,
    onBack: () -> Unit
) {
    var showUi by remember { mutableStateOf(true) }
    val scale = remember { Animatable(1f) }
    val offset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val view = LocalView.current

    // 真全屏：隐藏系统状态栏与手势条，边缘滑动可临时唤出；退出沉浸恢复。
    DisposableEffect(view) {
        val window = (view.context as? android.app.Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }

    // 图片切换（如调色完成原图→结果图）时还原缩放
    LaunchedEffect(bitmap) {
        scale.snapTo(1f)
        offset.snapTo(Offset.Zero)
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val aspect = bitmap.width.toFloat() / bitmap.height.toFloat()
        val cwPx = constraints.maxWidth.toFloat()
        val chPx = constraints.maxHeight.toFloat()
        val rectWPx: Float
        val rectHPx: Float
        if (cwPx / chPx > aspect) {
            rectHPx = chPx; rectWPx = chPx * aspect
        } else {
            rectWPx = cwPx; rectHPx = cwPx / aspect
        }
        val rectWDp = with(density) { rectWPx.toDp() }
        val rectHDp = with(density) { rectHPx.toDp() }

        fun clampOffset(o: Offset, s: Float): Offset {
            val maxX = ((rectWPx * s - cwPx) / 2f).coerceAtLeast(0f)
            val maxY = ((rectHPx * s - chPx) / 2f).coerceAtLeast(0f)
            return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
        }

        // 旋转/尺寸变化后重新钳制偏移，放大状态不留黑边
        LaunchedEffect(cwPx, chPx) {
            val clamped = clampOffset(offset.value, scale.value)
            if (clamped != offset.value) offset.snapTo(clamped)
        }

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(bitmap) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val oldScale = scale.value
                        val newScale = (oldScale * zoom).coerceIn(1f, 5f)
                        val effZoom = newScale / oldScale
                        // 以两指中心为锚点：中心下方的图片点缩放前后不移位，
                        // 画面跟手指中心走、不漂。
                        val center = Offset(cwPx / 2f, chPx / 2f)
                        val anchored = (centroid - center) * (1f - effZoom) +
                            offset.value * effZoom + pan
                        scope.launch {
                            scale.snapTo(newScale)
                            offset.snapTo(
                                if (newScale == 1f) Offset.Zero
                                else clampOffset(anchored, newScale)
                            )
                        }
                    }
                }
                .pointerInput(bitmap) {
                    detectTapGestures(
                        onTap = { showUi = !showUi },
                        onDoubleTap = { tap ->
                            scope.launch {
                                if (scale.value > 1.01f) {
                                    launch {
                                        scale.animateTo(
                                            1f,
                                            spring(dampingRatio = 0.8f, stiffness = 380f)
                                        )
                                    }
                                    offset.animateTo(
                                        Offset.Zero,
                                        spring(dampingRatio = 0.8f, stiffness = 380f)
                                    )
                                } else {
                                    // 朝双击点放大：该点缩放前后留在原地
                                    val center = Offset(cwPx / 2f, chPx / 2f)
                                    val target = clampOffset(
                                        (tap - center) * (1f - 2.5f), 2.5f
                                    )
                                    launch {
                                        scale.animateTo(
                                            2.5f,
                                            spring(dampingRatio = 0.8f, stiffness = 380f)
                                        )
                                    }
                                    offset.animateTo(
                                        target,
                                        spring(dampingRatio = 0.8f, stiffness = 380f)
                                    )
                                }
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = title,
                modifier = Modifier
                    .size(rectWDp, rectHDp)
                    .graphicsLayer {
                        scaleX = scale.value
                        scaleY = scale.value
                        translationX = offset.value.x
                        translationY = offset.value.y
                    },
                contentScale = ContentScale.FillBounds
            )
        }

        // 顶部栏：返回 + 标题（单击图片切换显隐）
        AnimatedVisibility(
            visible = showUi,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) {
                    Text("‹ 返回", color = Color.White, fontSize = 16.sp)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    title, color = Color.White, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.weight(1f))
                // 右侧占位与返回等宽，标题居中
                Spacer(Modifier.size(width = 76.dp, height = 1.dp))
            }
        }

        // 底部信息：状态说明 + 尺寸 + 分界线对比入口（有结果时）
        AnimatedVisibility(
            visible = showUi,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(subtitle, color = Color.White, fontSize = 14.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "${bitmap.width}×${bitmap.height} · 双指缩放 · 双击放大/还原 · 单击隐藏界面",
                    color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp
                )
                if (canCompare) {
                    Spacer(Modifier.height(12.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.18f))
                            .clickable { onCompare() }
                            .padding(horizontal = 22.dp, vertical = 11.dp)
                    ) {
                        Text(
                            "分界线对比调色前后",
                            color = Color.White, fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}
