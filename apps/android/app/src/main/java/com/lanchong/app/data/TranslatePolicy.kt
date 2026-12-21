package com.lanchong.app.data

/**
 * 分析翻译开关策略（设置可关翻译，默认开）。
 * 关则跳过 OPUS-MT/翻译模型，结果页显示英文原文（用户主动选择）；
 * 进度文案统一「翻译分析中…」，不暴露内部分块数。
 */
object TranslatePolicy {
    const val STAGE_TEXT = "翻译分析中…"
    const val DEFAULT_ENABLED = true

    /** 存值解析：只有布尔 false 才关；缺失/坏类型一律回退默认开。 */
    fun fromStored(value: Any?): Boolean = when (value) {
        is Boolean -> value
        else -> DEFAULT_ENABLED
    }

    /** 是否执行翻译：开关开且有英文分析才跑翻译模型。 */
    fun shouldTranslate(enabled: Boolean, analysisEn: String): Boolean =
        enabled && analysisEn.isNotBlank()
}
