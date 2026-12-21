package com.lanchong.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer

/**
 * 页面转场唯一入口（官方 AnimatedContent）：
 *
 * 用官方 AnimatedContent，铁律：内容 lambda 只按传入的 page 参数渲染，
 * 绝不读外层状态变量——转场中新旧两页同时在屏，读外层会让两页都
 * 渲染成新页，文字重叠成残影。打断/连点由 AnimatedContent 内部处理：新目标到达
 * 时从当前动画位置重定向，不叠第三页。
 *
 * 视觉：前进时新页自右全宽滑入覆盖（zIndex 在上），旧页静止；
 * 返回当前页右滑退出在上层，上一页静止露出。旧页/上一页绝不
 * 平移——此前左移四分之一屏视差使左侧露出容器背景成白柱
 * 静止页全幅垫底，任意时刻不露边。
 *
 * 性能：
 * - 纯不透明滑入覆盖：两页全程 alpha=1，旧页只平移视差不淡出。
 *   此前旧页 fadeOut 至 0.85 使双页同屏走 alpha 合成，GPU 每帧对
 *   两张全屏图层做混合，且半透明旧页文字透出显脏。压暗如需恢复，
 *   用独立遮罩层，不动页面 alpha。
 * - 去掉 CompositingStrategy.Offscreen：全屏离屏缓冲每帧多一次
 *   全屏写+读；平移走 slide 过渡的 graphicsLayer 硬件层即可。
 * - 转场容器与每页 clipToBounds：滑出部分不参与绘制。
 * - 250ms 强调减速：帧数少、收尾干脆。
 */
object PageTransitionLogic {
    /** 前进为 true（目标层级 >= 当前），返回为 false */
    fun <T> isForward(initial: T, target: T, order: (T) -> Int): Boolean =
        order(target) >= order(initial)

    /** 静止页位移恒为 0：平移必露边成白柱，禁止视差 */
    fun staticOffset(width: Int): Int = 0

    /** 两页全程不透明：禁止 fade，alpha 合成是卡顿与透字来源 */
    const val PAGE_ALPHA = 1f
    /** 250ms + 强调减速曲线：起步快、收尾干脆（v2.3.21） */
    const val DURATION_MS = 250
}

/** 转场进行中为 true：页面内 Haze 模糊/卡片阴影据此临时关闭，
 *  避免逐帧重算 backdrop blur 与阴影离屏渲染（v2.3.20）。 */
val LocalPageTransitionRunning = compositionLocalOf { false }

@Composable
fun <T> PageHost(
    target: T,
    order: (T) -> Int,
    background: Color,
    modifier: Modifier = Modifier,
    fillHeight: Boolean = false,
    content: @Composable (T) -> Unit
) {
    val slideSpec = tween<androidx.compose.ui.unit.IntOffset>(
        PageTransitionLogic.DURATION_MS, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    )
    AnimatedContent(
        targetState = target,
        transitionSpec = {
            val forward = PageTransitionLogic.isForward(initialState, targetState, order)
            // 纯平移、无 fade：两页 alpha 恒为 1，只做硬件层平移合成
            val transform: ContentTransform = if (forward) {
                // 新页滑入覆盖，旧页静止全幅垫底
                slideInHorizontally(slideSpec) { it } togetherWith ExitTransition.None
            } else {
                // 上一页静止露出，退出页右滑
                EnterTransition.None togetherWith slideOutHorizontally(slideSpec) { it }
            }
            transform.apply {
                // 前进新页在上覆盖；返回退出页在上，上一页在下露出
                targetContentZIndex = if (forward) 1f else -1f
            }.using(SizeTransform(clip = true) { _, _ -> snap() })
        },
        modifier = modifier.clipToBounds().background(background),
        label = "pageTransition"
    ) { page ->
        // 只按 page 参数渲染（官方铁律），不读外层 target
        CompositionLocalProvider(
            LocalPageTransitionRunning provides transition.isRunning
        ) {
            Box(
                Modifier
                    .then(if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                    .clipToBounds()
                    // 全屏层提升为硬件层（默认 Auto 合成，非 Offscreen）：
                    // 转场平移只移动已栅格化图层。内层滚动页高度可能超
                    // 纹理上限，不提升，靠 slide 过渡自身的图层平移。
                    .then(if (fillHeight) Modifier.graphicsLayer { } else Modifier)
                    .background(background)
            ) { content(page) }
        }
    }
}
