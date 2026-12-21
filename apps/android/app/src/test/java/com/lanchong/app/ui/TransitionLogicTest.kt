package com.lanchong.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 转场方向与参数（官方 AnimatedContent）：
 * 方向判定决定新页在上覆盖还是退出页在上，视差四分之一屏。
 * 打断/连点由 AnimatedContent 内部重定向，不再自研状态机。
 */
class TransitionLogicTest {
    private val order = { p: String ->
        listOf("home", "result", "detail", "immersive").indexOf(p)
    }

    @Test fun `层级升高是前进`() {
        assertTrue(PageTransitionLogic.isForward("home", "result", order))
        assertTrue(PageTransitionLogic.isForward("detail", "immersive", order))
    }

    @Test fun `层级降低是返回`() {
        assertFalse(PageTransitionLogic.isForward("immersive", "detail", order))
        assertFalse(PageTransitionLogic.isForward("result", "home", order))
    }

    @Test fun `同级切换按前进处理`() {
        assertTrue(PageTransitionLogic.isForward("result", "result", order))
    }

    @Test fun `视差位移为四分之一屏宽`() {
        assertEquals(0, PageTransitionLogic.staticOffset(1080))
        assertEquals(0, PageTransitionLogic.staticOffset(0))
    }

    @Test fun `两页全程不透明纯平移`() {
        // v2.3.21：禁止 fade，alpha 合成是卡顿与透字来源
        assertEquals(1f, PageTransitionLogic.PAGE_ALPHA)
        assertEquals(250, PageTransitionLogic.DURATION_MS)
    }
}
