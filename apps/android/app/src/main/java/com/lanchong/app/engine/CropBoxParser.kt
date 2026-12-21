package com.lanchong.app.engine

/**
 * FrameLite 输出解析纯逻辑（规格第 11 节缺口 1）。
 * prompt 不写输出格式、靠 LoRA 微调学得，是与权重的显式耦合；
 * 本解析器是耦合的防线：任意文本不抛异常，无效一律返回 null 降级不裁。
 */
object CropBoxParser {
    private const val MIN_SIDE = 0.05f
    private val NUMBER = """-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?"""
    private val ARRAY_REGEX =
        Regex("""\[\s*($NUMBER)\s*,\s*($NUMBER)\s*,\s*($NUMBER)\s*,\s*($NUMBER)\s*]""")

    fun parse(text: String): FloatArray? {
        val cropIdx = text.indexOf("crop")
        val match = (if (cropIdx >= 0) ARRAY_REGEX.find(text, cropIdx) else null)
            ?: ARRAY_REGEX.find(text)
            ?: return null
        var values = (1..4).map { match.groupValues[it].toFloatOrNull() ?: return null }
        if (values.any { it.isNaN() || it.isInfinite() }) return null
        if (values.any { it > 1.5f }) {
            if (values.any { it > 1000f }) return null
            values = values.map { it / 1000f }
        }
        val x1 = values[0].coerceIn(0f, 1f)
        val y1 = values[1].coerceIn(0f, 1f)
        val x2 = values[2].coerceIn(0f, 1f)
        val y2 = values[3].coerceIn(0f, 1f)
        if (x2 - x1 < MIN_SIDE || y2 - y1 < MIN_SIDE) return null
        return floatArrayOf(x1, y1, x2, y2)
    }
}
