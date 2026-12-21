package com.lanchong.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 规格第 11 节缺口 1/2 测试：构图异常输出划分 + prompt 预算保守化。 */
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
    @Test fun `参数模式最长prompt应在预算内不误杀`() {
        // 全部参数 -100 时 JSON 最长（-1.000），实测约 890 token
        val keys = Modes.LIGHT_PARAMS + Modes.TEMP_PARAMS + Modes.MIXER_PARAMS
        val prompt = Modes.paramPrompt(keys.associate { it.key to -100f })
        assertTrue(PromptBudget.withinBudget(prompt))
        // 估算须覆盖实测 890（保守），又不超指令上限
        assertTrue(PromptBudget.estimateTokens(prompt) >= 890)
        assertTrue(PromptBudget.estimateTokens(prompt) <=
            PromptBudget.INSTRUCTION_TOKEN_LIMIT)
    }
    @Test fun `自动与风格内置prompt应在预算内`() {
        assertTrue(PromptBudget.withinBudget(
            "Now, you are acting as a Retouch Agent. When I provide an image, " +
                "please state the problems found in the image (from 3 aspects: " +
                "lighting, global_color, specific color), and give the solution " +
                "and retouch tokens."))
        assertTrue(PromptBudget.withinBudget(
            Modes.stylePrompt("I want a Dreamy Pink style.")))
    }
    @Test fun `总位置保证模板加图像加指令加生成不超上下文`() {
        val prompt = "x".repeat(2000)
        assertEquals(
            PromptBudget.TEMPLATE_TOKENS + PromptBudget.IMAGE_TOKENS +
                PromptBudget.estimateTokens(prompt) +
                PromptBudget.GENERATION_TOKENS,
            PromptBudget.totalPositions(prompt))
        assertTrue(PromptBudget.totalPositions(prompt) <= PromptBudget.CONTEXT_TOKENS)
        assertFalse(PromptBudget.withinBudget("x".repeat(2100)))
    }
    @Test fun `英文估算保守字母两字符一token`() {
        // 旧估算 3 字符/token 会放行 3000 字母（估 1000），新估算须拦截
        assertFalse(PromptBudget.withinBudget("x".repeat(3000)))
        assertTrue(PromptBudget.estimateTokens("hello world") >= 5)
    }
    @Test fun `数字标点逐个成token不低估`() =
        assertEquals(10, PromptBudget.estimateTokens("0123.456,7"))
    @Test fun `超长指令应超预算被拦截`() =
        assertFalse(PromptBudget.withinBudget("x".repeat(10000)))
    @Test fun `中文指令估算不低估`() =
        assertTrue(PromptBudget.estimateTokens("调色".repeat(100)) >= 200)
}
