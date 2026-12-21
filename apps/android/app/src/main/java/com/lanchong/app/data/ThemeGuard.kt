package com.lanchong.app.data

/**
 * 主题持久化规格的纯逻辑（MIT 课程实操，规格见 docs/规格清单）：
 * - 坏值回退浅色并自愈改写；
 * - 单次启动未确认（被杀/强停）不重置，连续两次未确认（崩溃循环）才回退；
 * - 崩溃兜底仅限启动未确认期，稳定后崩溃不丢主题偏好。
 */
object ThemeGuard {
    val VALID_KEYS = setOf("light", "dark", "system")
    const val FALLBACK = "light"
    /** 连续未确认达到此次数判定崩溃循环，回退浅色解锁。 */
    const val MAX_UNCONFIRMED = 2

    fun isValid(key: String?): Boolean = key in VALID_KEYS

    /** 归一化：合法原样，坏值（含 null/历史 glass）回退浅色。 */
    fun normalize(key: String?): String = if (isValid(key)) key!! else FALLBACK

    enum class LaunchAction { KEEP, HEAL_TO_LIGHT, RESET_TO_LIGHT }

    /**
     * 启动决策。rawKey 为存储原值，unconfirmed 为此前连续未确认次数。
     * 返回动作与本次应落盘的未确认计数。
     */
    fun decideLaunch(rawKey: String?, unconfirmed: Int): Pair<LaunchAction, Int> {
        if (!isValid(rawKey)) return LaunchAction.HEAL_TO_LIGHT to 0
        if (rawKey == FALLBACK) return LaunchAction.KEEP to 0
        if (unconfirmed >= MAX_UNCONFIRMED) return LaunchAction.RESET_TO_LIGHT to 0
        return LaunchAction.KEEP to unconfirmed + 1
    }

    /** 崩溃兜底范围：仅启动未确认期重置主题。 */
    fun shouldResetOnCrash(launchConfirmed: Boolean): Boolean = !launchConfirmed
}
