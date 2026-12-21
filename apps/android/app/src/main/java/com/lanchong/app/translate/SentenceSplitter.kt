package com.lanchong.app.translate

/**
 * 长句再切纯逻辑（规格第 11 节缺口 4）：
 * 单句超 180 字符在逗号/分号/连接词处切成子句，逐段翻译，
 * 避免单段解码撞 256 token 上限被截断。切分不丢内容（标点保留）。
 */
object SentenceSplitter {
    const val MAX_CHARS = 180
    private val BREAK_AFTER = charArrayOf(',', ';', ':', '，', '；')
    private val CONJUNCTIONS = listOf(" and ", " but ", " while ", " whereas ", " with ")

    fun split(sentence: String): List<String> {
        val text = sentence.trim()
        if (text.length <= MAX_CHARS) return listOf(text)
        val parts = ArrayList<String>()
        var rest = text
        while (rest.length > MAX_CHARS) {
            val cut = findCut(rest)
            if (cut <= 0) break
            parts += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotBlank()) parts += rest
        return parts.filter { it.isNotBlank() }
    }

    private fun findCut(text: String): Int {
        val window = text.substring(0, MAX_CHARS)
        var best = -1
        for (i in window.indices) {
            if (window[i] in BREAK_AFTER && i > MAX_CHARS / 3) best = i + 1
        }
        if (best > 0) return best
        for (conj in CONJUNCTIONS) {
            val idx = window.lastIndexOf(conj)
            if (idx > MAX_CHARS / 3 && idx > best) best = idx
        }
        if (best > 0) return best
        val space = window.lastIndexOf(' ')
        return if (space > MAX_CHARS / 3) space else -1
    }
}
