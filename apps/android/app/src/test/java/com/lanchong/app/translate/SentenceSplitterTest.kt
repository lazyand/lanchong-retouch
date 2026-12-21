package com.lanchong.app.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 规格第 11 节缺口 4 测试：长句再切不丢内容。 */
class SentenceSplitterTest {
    @Test fun `短句不切`() =
        assertEquals(listOf("Hello world."), SentenceSplitter.split("Hello world."))
    @Test fun `长句应在逗号处切且每段不超限`() {
        val s = ("The light is soft, " .repeat(12)) + "and colors are rich."
        val parts = SentenceSplitter.split(s)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= SentenceSplitter.MAX_CHARS + 20 })
    }
    @Test fun `无标点长句应在空格切不丢词`() {
        val s = (1..80).joinToString(" ") { "word$it" }
        val parts = SentenceSplitter.split(s)
        assertEquals(s.split(" ").size, parts.joinToString(" ").split(" ").size)
    }
    @Test fun `单长词不切不崩`() {
        val s = "x".repeat(500)
        assertEquals(listOf(s), SentenceSplitter.split(s))
    }
}
