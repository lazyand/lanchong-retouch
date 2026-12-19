package com.lanchong.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

/** 外观主题：浅色（默认）/ 深色 / 跟随系统。柔光玻璃已于 v2.3.4 删除。 */
enum class AppTheme(val key: String, val label: String) {
    Light("light", "浅色"),
    Dark("dark", "深色"),
    System("system", "跟随系统");

    companion object {
        /** 已存的柔光玻璃（glass）等未知值一律迁移为浅色。 */
        fun fromKey(key: String?): AppTheme =
            entries.firstOrNull { it.key == key } ?: Light
    }
}

/** 颜色令牌：全部界面走令牌切换，不写死。 */
data class Palette(
    val bg: Color,
    val card: Color,
    val primary: Color,
    val ink: Color,
    val muted: Color,
    val line: Color,
    val segBg: Color,
    val segIndicator: Color,
    val chipBg: Color,
    val chipGreenBg: Color,
    val amberBg: Color,
    val amberInk: Color,
    val amberLine: Color,
    /** 状态栏图标是否用深色（浅色底用深色图标，深色底用浅色图标）。 */
    val darkStatusIcons: Boolean
)

val LightPalette = Palette(
    bg = Color(0xFFF2F2F5), card = Color.White, primary = Color(0xFF3482FF),
    ink = Color(0xFF1A1A1E), muted = Color(0xFF8A8A93), line = Color(0xFFE8E8EC),
    segBg = Color(0xFFE8E8EC), segIndicator = Color.White,
    chipBg = Color(0xFFEAF2FF), chipGreenBg = Color(0xFFF0FDF4),
    amberBg = Color(0xFFFFF7ED), amberInk = Color(0xFF9A3412), amberLine = Color(0xFFFDBA74),
    darkStatusIcons = true
)

val DarkPalette = Palette(
    bg = Color(0xFF000000), card = Color(0xFF1C1C20), primary = Color(0xFF3482FF),
    ink = Color(0xFFFFFFFF), muted = Color(0xFF98989F), line = Color(0xFF2C2C30),
    segBg = Color(0xFF2C2C30), segIndicator = Color(0xFF48484E),
    chipBg = Color(0xFF1C2A44), chipGreenBg = Color(0xFF123524),
    amberBg = Color(0xFF3A2A12), amberInk = Color(0xFFFDBA74), amberLine = Color(0xFF7A5518),
    darkStatusIcons = false
)

val LocalPalette = compositionLocalOf { LightPalette }

@Composable
fun paletteFor(theme: AppTheme): Palette = when (theme) {
    AppTheme.Light -> LightPalette
    AppTheme.Dark -> DarkPalette
    AppTheme.System -> if (isSystemInDarkTheme()) DarkPalette else LightPalette
}

// 令牌访问器（保持原有 Bg/Primary/Ink 等调用点不变）
internal val Bg: Color @Composable get() = LocalPalette.current.bg
internal val CardColor: Color @Composable get() = LocalPalette.current.card
internal val Primary: Color @Composable get() = LocalPalette.current.primary
internal val Ink: Color @Composable get() = LocalPalette.current.ink
internal val Muted: Color @Composable get() = LocalPalette.current.muted
internal val Line: Color @Composable get() = LocalPalette.current.line
internal val SegBg: Color @Composable get() = LocalPalette.current.segBg
internal val SegIndicator: Color @Composable get() = LocalPalette.current.segIndicator
internal val ChipBg: Color @Composable get() = LocalPalette.current.chipBg
internal val ChipGreenBg: Color @Composable get() = LocalPalette.current.chipGreenBg
internal val AmberBg: Color @Composable get() = LocalPalette.current.amberBg
internal val AmberInk: Color @Composable get() = LocalPalette.current.amberInk
internal val AmberLine: Color @Composable get() = LocalPalette.current.amberLine
internal val Green = Color(0xFF16A34A)
internal val Red = Color(0xFFDC2626)
