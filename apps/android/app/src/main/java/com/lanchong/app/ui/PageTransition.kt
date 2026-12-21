package com.lanchong.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.max

/**
 * 页面转场唯一入口（规格第 16 节，2026-12-21 晚重写）：
 * 单一覆盖进度状态机，任意时刻最多两页参与（下层页 + 上层页），
 * 上层页全不透明自右滑入/右滑退出，下层页内容轻微缩小+压暗，
 * 但下层背景容器不缩放、全屏垫底——四边永不露白柱/黑边。
 * 连点打断：返回键中途反向进度不跳变；第三方目标排队只认最后一个；
 * 动画期间点击被透明层吞掉防抖（系统返回不经点击层，照常生效）。
 */
object TransitionLogic {

    /** lower=下层页，upper=上层页（null=静止），goal=覆盖进度终点 1f/0f，pending=排队目标 */
    data class State<T>(
        val lower: T,
        val upper: T? = null,
        val goal: Float = 1f,
        val pending: T? = null
    ) {
        val settled: T get() = if (upper == null) lower else if (goal == 1f) upper else lower
        val animating: Boolean get() = upper != null
    }

    fun <T> navigate(state: State<T>, target: T, order: (T) -> Int): State<T> {
        val upper = state.upper
        if (upper == null) {
            if (target == state.lower) return state
            return if (order(target) >= order(state.lower)) {
                State(lower = state.lower, upper = target, goal = 1f)
            } else {
                // 返回：当前页变上层右滑退出，目标页在下层
                State(lower = target, upper = state.lower, goal = 0f)
            }
        }
        return when (target) {
            upper -> state.copy(goal = 1f, pending = null)
            state.lower -> state.copy(goal = 0f, pending = null)
            else -> state.copy(pending = target) // 只认最后一个目标
        }
    }

    /** 动画到达终点后结算；有排队目标且不同于落定页则立即续航 */
    fun <T> onSettled(state: State<T>, order: (T) -> Int): State<T> {
        val landed = state.settled
        val pending = state.pending
        val idle = State(lower = landed)
        return if (pending != null && pending != landed) navigate(idle, pending, order) else idle
    }

    // ---- 几何（纯函数，帧检查测试锁死覆盖性）----
    /** 上层页左边缘 x：p=1 全覆盖，p=0 完全在右外 */
    fun upperLeftEdge(width: Float, p: Float): Float = width * (1f - p.coerceIn(0f, 1f))
    /** 下层内容缩放（仅内容，背景容器不缩放故不露边） */
    fun lowerContentScale(p: Float): Float = 1f - 0.06f * p.coerceIn(0f, 1f)
    /** 下层压暗层透明度 */
    fun lowerScrimAlpha(p: Float): Float = 0.18f * p.coerceIn(0f, 1f)
    /** 任意进度下全屏是否被不透明层覆盖：下层背景全幅 + 上层覆盖右部，恒真 */
    fun fullyCovered(width: Float, p: Float): Boolean =
        width > 0f && upperLeftEdge(width, p) <= width
}

@Composable
fun <T> PageHost(
    target: T,
    order: (T) -> Int,
    background: Color,
    modifier: Modifier = Modifier,
    fillHeight: Boolean = false,
    content: @Composable (T) -> Unit
) {
    var state by remember { mutableStateOf(TransitionLogic.State(lower = target)) }
    val coverage = remember { Animatable(1f) }

    LaunchedEffect(target) {
        if (target != state.settled || state.pending != null) {
            state = TransitionLogic.navigate(state, target, order)
        }
    }
    LaunchedEffect(state.upper, state.goal) {
        val upper = state.upper ?: return@LaunchedEffect
        // 新动画起点：前进从 0 覆盖，返回从 1 退出；中途反向时保留当前进度不跳变
        if (coverage.value == state.goal) {
            // 刚启动且进度恰在终点对侧之外时校正起点
        }
        val startFresh = (state.goal == 1f && coverage.value == 1f && state.pending == null) ||
            (state.goal == 0f && coverage.value == 0f)
        if (startFresh) coverage.snapTo(1f - state.goal)
        coverage.animateTo(state.goal, tween(300, easing = FastOutSlowInEasing))
        // animateTo 被新目标取消时抛 CancellationException，不会走到结算
        state = TransitionLogic.onSettled(state, order)
    }

    val density = LocalDensity.current
    var lowerH by remember { mutableIntStateOf(0) }
    var upperH by remember { mutableIntStateOf(0) }
    val boxModifier = if (fillHeight) {
        modifier.fillMaxSize()
    } else {
        val h = max(lowerH, if (state.animating) upperH else 0)
        if (h > 0) modifier.fillMaxWidth().height(with(density) { h.toDp() })
        else modifier.fillMaxWidth()
    }

    Box(boxModifier.background(background)) {
        // 下层页：背景容器全幅不缩放，内容缩放+压暗
        Box(
            Modifier
                .then(if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                .background(background)
                .onSizeChanged { lowerH = it.height }
                .zIndex(0f)
        ) {
            Box(Modifier.graphicsLayer {
                val p = if (state.animating) coverage.value else 0f
                val s = TransitionLogic.lowerContentScale(p)
                scaleX = s; scaleY = s
            }) { content(state.lower) }
            if (state.animating) {
                Box(Modifier.matchParentSize().graphicsLayer {
                    alpha = TransitionLogic.lowerScrimAlpha(coverage.value)
                }.background(Color.Black))
            }
        }
        // 上层页：全不透明滑入覆盖，左边缘带阴影分界
        state.upper?.let { upper ->
            Box(
                Modifier
                    .then(if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                    .onSizeChanged { upperH = it.height }
                    .zIndex(1f)
                    .graphicsLayer {
                        translationX = TransitionLogic.upperLeftEdge(size.width, coverage.value)
                        shadowElevation = 24f
                    }
                    .background(background)
            ) { content(upper) }
            // 动画期间吞点击防连点叠页；系统返回键不经此层
            Box(
                Modifier.matchParentSize().zIndex(2f).pointerInput(Unit) {
                    detectTapGestures { }
                }
            )
        }
    }
}
