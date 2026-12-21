package com.lanchong.app.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.TransformOrigin

/**
 * 页面转场唯一入口（规格第 16 节，参照用户视频的设置层级切换）：
 * 前进时新页自右滑入覆盖，旧页同步缩小约 0.92、左移视差、变暗淡出；
 * 返回反向。主流程/设置目录/沉浸详情图层共用，不引第三方库。
 * 已知差异：不做预测返回手势跟随（见规格）。
 */
object PageTransition {

    private val spec = spring<Float>(dampingRatio = 0.9f, stiffness = 380f)
    private val intSpec = spring<androidx.compose.ui.unit.IntOffset>(
        dampingRatio = 0.9f, stiffness = 380f
    )

    fun transform(forward: Boolean): ContentTransform =
        if (forward) {
            (slideInHorizontally(animationSpec = intSpec) { it } +
                fadeIn(animationSpec = spec)) togetherWith
                (scaleOut(
                    animationSpec = spec,
                    targetScale = 0.92f,
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                ) + slideOutHorizontally(animationSpec = intSpec) { -it / 8 } +
                    fadeOut(animationSpec = spec, targetAlpha = 0.55f))
        } else {
            (scaleIn(
                animationSpec = spec,
                initialScale = 0.92f,
                transformOrigin = TransformOrigin(0.5f, 0.5f)
            ) + slideInHorizontally(animationSpec = intSpec) { -it / 8 } +
                fadeIn(animationSpec = spec, initialAlpha = 0.55f)) togetherWith
                (slideOutHorizontally(animationSpec = intSpec) { it } +
                    fadeOut(animationSpec = spec))
        }
}
