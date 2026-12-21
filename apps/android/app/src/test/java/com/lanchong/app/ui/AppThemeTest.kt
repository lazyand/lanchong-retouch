package com.lanchong.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 主题持久化规格测试（MIT 6.104 实操第一处，2026-12-21）。
 *
 * 规格（见 规格清单.md）：
 * - 前置：存储中的主题值可能是合法值、历史已删值、垃圾值，或缺失。
 * - 后置：解析永不抛异常；合法值原样还原；其余一律回退浅色。
 *
 * 输入空间划分（按合法性切，不按颜色切）：
 * 合法类 / 历史类 / 垃圾类 / 缺失类，每类至少一条，边界（曾经合法现在非法）单列。
 */
class AppThemeTest {

    // ---- 合法类：存什么，读什么 ----
    @Test fun `合法值 light 应还原为浅色`() =
        assertEquals(AppTheme.Light, AppTheme.fromKey("light"))

    @Test fun `合法值 dark 应还原为深色`() =
        assertEquals(AppTheme.Dark, AppTheme.fromKey("dark"))

    @Test fun `合法值 system 应还原为跟随系统`() =
        assertEquals(AppTheme.System, AppTheme.fromKey("system"))

    /** 往返性质：每个主题存下的 key，读回必须是它自己。新增主题时此条自动覆盖。 */
    @Test fun `每个主题的 key 往返解析应还原自身`() {
        for (theme in AppTheme.entries) {
            assertEquals(theme, AppTheme.fromKey(theme.key))
        }
    }

    // ---- 历史类：曾经合法、现在已删（边界，最危险，老用户手机里真有）----
    @Test fun `历史已删主题 glass 应迁移为浅色且不崩溃`() =
        assertEquals(AppTheme.Light, AppTheme.fromKey("glass"))

    // ---- 垃圾类：任何不认识的值一律回退浅色 ----
    @Test fun `空字符串应回退浅色`() =
        assertEquals(AppTheme.Light, AppTheme.fromKey(""))

    @Test fun `大小写写错的 Light 应回退浅色`() =
        assertEquals(AppTheme.Light, AppTheme.fromKey("Light"))

    @Test fun `带空格的空格 light 应回退浅色`() =
        assertEquals(AppTheme.Light, AppTheme.fromKey(" light"))

    @Test fun `乱码值应回退浅色`() =
        assertEquals(AppTheme.Light, AppTheme.fromKey("@@乱码@@"))

    // ---- 缺失类：从没存过（新装 App）----
    @Test fun `缺失值 null 应回退浅色`() =
        assertEquals(AppTheme.Light, AppTheme.fromKey(null))
}
