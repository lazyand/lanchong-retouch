package com.lanchong.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 转场状态机帧检查（规格 16 修订）：连点序列下最多两页、只认最后目标、几何恒覆盖 */
class TransitionLogicTest {
    private val order = { p: String -> listOf("home", "settings", "models", "about").indexOf(p) }
    private fun idle(p: String) = TransitionLogic.State(lower = p)

    @Test fun `前进两页参与且终点为新页`() {
        val s = TransitionLogic.navigate(idle("home"), "settings", order)
        assertEquals("home", s.lower); assertEquals("settings", s.upper)
        assertEquals(1f, s.goal); assertEquals("settings", s.settled)
    }

    @Test fun `返回当前页变上层退出`() {
        val s = TransitionLogic.navigate(idle("settings"), "home", order)
        assertEquals("home", s.lower); assertEquals("settings", s.upper)
        assertEquals(0f, s.goal); assertEquals("home", s.settled)
    }

    @Test fun `前进中途按返回只反向不换页`() {
        var s = TransitionLogic.navigate(idle("home"), "settings", order)
        s = TransitionLogic.navigate(s, "home", order)
        assertEquals("home", s.lower); assertEquals("settings", s.upper)
        assertEquals(0f, s.goal); assertNull(s.pending)
    }

    @Test fun `返回中途再前进只反向`() {
        var s = TransitionLogic.navigate(idle("settings"), "home", order)
        s = TransitionLogic.navigate(s, "settings", order)
        assertEquals(1f, s.goal); assertEquals("settings", s.upper)
    }

    @Test fun `连点第三方只认最后一个排队目标`() {
        var s = TransitionLogic.navigate(idle("home"), "settings", order)
        s = TransitionLogic.navigate(s, "models", order)
        s = TransitionLogic.navigate(s, "about", order)
        assertEquals("about", s.pending)
        assertEquals("settings", s.upper) // 仍只有两页参与，无第三页残留
        s = TransitionLogic.onSettled(s, order)
        assertEquals("settings", s.lower); assertEquals("about", s.upper)
        s = TransitionLogic.onSettled(s, order)
        assertEquals("about", s.lower); assertNull(s.upper)
    }

    @Test fun `快速进出序列最终落定最后目标`() {
        var s = idle("home")
        listOf("settings", "home", "settings", "models", "home", "about").forEach { t ->
            s = TransitionLogic.navigate(s, t, order)
            assertTrue(s.upper == null || s.upper != s.lower)
        }
        repeat(4) { s = TransitionLogic.onSettled(s, order) }
        assertEquals("about", s.lower); assertNull(s.upper); assertNull(s.pending)
    }

    @Test fun `同页导航是空操作`() {
        assertEquals(idle("home"), TransitionLogic.navigate(idle("home"), "home", order))
    }

    @Test fun `任意进度几何恒全覆盖不露边`() {
        var p = 0f
        while (p <= 1f) {
            assertTrue(TransitionLogic.fullyCovered(1080f, p))
            assertTrue(TransitionLogic.upperLeftEdge(1080f, p) in 0f..1080f)
            assertTrue(TransitionLogic.lowerContentScale(p) in 0.94f..1f)
            assertTrue(TransitionLogic.lowerScrimAlpha(p) in 0f..0.18f)
            p += 0.05f
        }
        assertEquals(0f, TransitionLogic.upperLeftEdge(1080f, 1f))
        assertEquals(1080f, TransitionLogic.upperLeftEdge(1080f, 0f))
    }
}
