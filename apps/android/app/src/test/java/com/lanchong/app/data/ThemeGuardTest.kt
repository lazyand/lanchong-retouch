package com.lanchong.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 主题持久化规格测试：每条对应规格清单主题节一条保证。 */
class ThemeGuardTest {
    @Test fun `合法主题值应原样保留`() {
        for (k in listOf("light", "dark", "system")) assertEquals(k, ThemeGuard.normalize(k))
    }

    @Test fun `历史已删主题 glass 应自愈为浅色`() {
        val (action, count) = ThemeGuard.decideLaunch("glass", 0)
        assertEquals(ThemeGuard.LaunchAction.HEAL_TO_LIGHT, action)
        assertEquals(0, count)
    }

    @Test fun `垃圾值与缺失应自愈为浅色且不落守卫计数`() {
        for (k in listOf(null, "", "Light", " light", "乱码")) {
            val (action, count) = ThemeGuard.decideLaunch(k, 5)
            assertEquals(ThemeGuard.LaunchAction.HEAL_TO_LIGHT, action)
            assertEquals(0, count)
        }
    }

    @Test fun `单次启动未确认不应重置深色主题`() {
        // 被杀进程/强停一次：保留主题，计数递增
        val (action, count) = ThemeGuard.decideLaunch("dark", 1)
        assertEquals(ThemeGuard.LaunchAction.KEEP, action)
        assertEquals(2, count)
    }

    @Test fun `连续两次启动未确认应回退浅色解锁`() {
        val (action, count) = ThemeGuard.decideLaunch("dark", 2)
        assertEquals(ThemeGuard.LaunchAction.RESET_TO_LIGHT, action)
        assertEquals(0, count)
    }

    @Test fun `浅色主题启动不应落守卫计数`() {
        val (action, count) = ThemeGuard.decideLaunch("light", 3)
        assertEquals(ThemeGuard.LaunchAction.KEEP, action)
        assertEquals(0, count)
    }

    @Test fun `启动未确认期崩溃应重置主题`() =
        assertTrue(ThemeGuard.shouldResetOnCrash(launchConfirmed = false))

    @Test fun `启动稳定后崩溃不应丢主题偏好`() =
        assertFalse(ThemeGuard.shouldResetOnCrash(launchConfirmed = true))

    // ---- prefs 类型损坏（审计 P1-8）----
    @Test fun `prefs类型损坏抛ClassCast应回退默认值`() {
        val value = ThemeGuard.safePref<String?>(null) {
            throw ClassCastException("Integer cannot be cast to String")
        }
        assertEquals(null, value)
        assertEquals(ThemeGuard.FALLBACK, ThemeGuard.normalize(value))
        assertEquals(-1, ThemeGuard.safePref(-1) {
            throw ClassCastException("Boolean cannot be cast to Integer")
        })
    }

    @Test fun `prefs正常值应原样返回且其他异常不吞`() {
        assertEquals("dark", ThemeGuard.safePref("light") { "dark" })
        var propagated = false
        try {
            ThemeGuard.safePref("light") { throw IllegalStateException("真bug") }
        } catch (e: IllegalStateException) {
            propagated = true
        }
        assertTrue(propagated)
    }
}
