package com.lanchong.app.engine

/**
 * Prompt 预算纯逻辑（规格第 11 节缺口 2，审计 P1-7 保守化）。
 *
 * native 上下文 2048 个位置要同时装下：chat 模板结构标签（prefix/
 * suffix，实测约 25 token，预留 [TEMPLATE_TOKENS]=64）+ 图像
 * embedding 256 + 指令 + 生成至多 700。[withinBudget] 保证估算
 * 总位置不超上下文，超限在 Kotlin 侧、视觉推理之前拦截，不进 native
 * （native 分块喂入 batch=512 只防单批越界，不防总位置溢出）。
 *
 * 估算取保守上界（宁可误拦超长自定义指令，不可放行溢出）：
 * - ASCII 字母与空白按 2 字符/token（英文散文实测约 4 字符/token，
 *   生词/缩写更碎，2 是保守值）；
 * - ASCII 数字与标点按 1 字符/token（Qwen BPE 数字逐位成 token、
 *   JSON 标点基本逐个成 token；参数模式 prompt 实测约 890 token，
 *   本估算约 996，覆盖实测且仍在预算内，见单测）；
 * - 非 ASCII 按 1 字符/token（常用汉字 1 token，代理对计 2）。
 */
object PromptBudget {
    const val CONTEXT_TOKENS = 2048
    const val IMAGE_TOKENS = 256
    const val GENERATION_TOKENS = 700
    const val TEMPLATE_TOKENS = 64
    const val INSTRUCTION_TOKEN_LIMIT =
        CONTEXT_TOKENS - IMAGE_TOKENS - GENERATION_TOKENS - TEMPLATE_TOKENS

    fun estimateTokens(text: String): Int {
        var letters = 0
        var singles = 0
        for (c in text) {
            when {
                // 非 ASCII、数字、标点逐个成 token
                c.code >= 128 -> singles++
                c.isLetter() || c.isWhitespace() -> letters++
                else -> singles++
            }
        }
        // 字母/空白总量按 2 字符/token 向上取整（不逐段取整，
        // 否则 JSON 键名碎段累积会误杀参数模式内置 prompt）
        return (letters + 1) / 2 + singles
    }

    /** 指令进 native 后的估算总位置：模板 + 图像 + 指令 + 生成上限。 */
    fun totalPositions(instruction: String): Int =
        TEMPLATE_TOKENS + IMAGE_TOKENS +
            estimateTokens(instruction) + GENERATION_TOKENS

    fun withinBudget(instruction: String): Boolean =
        totalPositions(instruction) <= CONTEXT_TOKENS
}
