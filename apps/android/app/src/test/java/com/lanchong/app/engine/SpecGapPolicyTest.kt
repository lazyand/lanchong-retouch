package com.lanchong.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 规格第 11 节缺口 1/2 测试：构图异常输出划分 + prompt 分块预算。 */
class SpecGapPolicyTest {
    @Test fun `标准归一化框应解析`() {
        val b = CropBoxParser.parse("""{"crop":[0.1,0.2,0.8,0.9]}""")!!
        assertEquals(0.1f, b[0], 0.001f); assertEquals(0.9f, b[3], 0.001f)
    }
    @Test fun `千分刻度框应归一化`() {
        val b = CropBoxParser.parse("[100,200,800,900]")!!
        assertEquals(0.8f, b[2], 0.001f)
    }
    @Test fun `空文本与无数组应判无效不抛异常`() {
        assertNull(CropBoxParser.parse(""))
        assertNull(CropBoxParser.parse("I cannot crop this"))
        assertNull(CropBoxParser.parse("[0.1,0.2,0.8]"))
    }
    @Test fun `五数数组不应误取前四`() =
        assertNull(CropBoxParser.parse("[0.1,0.2,0.8,0.9,0.5]"))
    @Test fun `反向与退化框应判无效`() {
        assertNull(CropBoxParser.parse("[0.8,0.2,0.1,0.9]"))
        assertNull(CropBoxParser.parse("[0.5,0.5,0.52,0.9]"))
    }
    @Test fun `超千与NaN文本应判无效`() {
        assertNull(CropBoxParser.parse("[0,0,2000,900]"))
        assertNull(CropBoxParser.parse("[NaN,0,1,1]"))
    }
    @Test fun `负值应钳制到零`() {
        val b = CropBoxParser.parse("[-0.2,0,0.8,1]")!!
        assertEquals(0f, b[0], 0.001f)
    }
    @Test fun `crop后数组优先于前文数组`() {
        val b = CropBoxParser.parse("""note [0,0,0.1,0.1] {"crop":[0.2,0.2,0.9,0.9]}""")!!
        assertEquals(0.2f, b[0], 0.001f)
    }
    @Test fun `分块大小划分边界`() {
        assertEquals(emptyList<Int>(), PromptBudget.chunkSizes(0))
        assertEquals(listOf(512), PromptBudget.chunkSizes(512))
        assertEquals(listOf(512, 1), PromptBudget.chunkSizes(513))
        assertEquals(listOf(512, 378), PromptBudget.chunkSizes(890))
    }
    @Test fun `参数模式量级指令应在预算内`() =
        assertTrue(PromptBudget.withinBudget("x".repeat(1500)))
    @Test fun `超长指令应超预算被拦截`() =
        assertFalse(PromptBudget.withinBudget("x".repeat(10000)))
    @Test fun `中文指令估算不低估`() =
        assertTrue(PromptBudget.estimateTokens("调色".repeat(100)) >= 200)
}
