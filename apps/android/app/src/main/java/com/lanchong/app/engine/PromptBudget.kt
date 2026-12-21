package com.lanchong.app.engine

/**
 * Prompt 预算纯逻辑（规格第 11 节缺口 2）。
 * native batch=512 分块喂入防越界；上下文 2048 预留图像 embedding 256
 * 与生成 700，指令 token 估算超限在 Kotlin 侧拦截，不进 native。
 * 估算取保守上界：英文约 3 字符/token、中文约 1 字符/token。
 */
object PromptBudget {
    const val BATCH_SIZE = 512
    const val CONTEXT_TOKENS = 2048
    const val IMAGE_TOKENS = 256
    const val GENERATION_TOKENS = 700
    const val INSTRUCTION_TOKEN_LIMIT =
        CONTEXT_TOKENS - IMAGE_TOKENS - GENERATION_TOKENS - 64

    /** 把 token 总数切成每块 ≤512 的分块大小表（native 分块同规则）。 */
    fun chunkSizes(totalTokens: Int): List<Int> {
        if (totalTokens <= 0) return emptyList()
        val chunks = ArrayList<Int>()
        var remaining = totalTokens
        while (remaining > 0) {
            val take = minOf(BATCH_SIZE, remaining)
            chunks += take
            remaining -= take
        }
        return chunks
    }

    fun estimateTokens(text: String): Int {
        var tokens = 0
        var asciiRun = 0
        for (c in text) {
            if (c.code < 128) {
                asciiRun++
            } else {
                tokens += (asciiRun + 2) / 3
                asciiRun = 0
                tokens += 1
            }
        }
        tokens += (asciiRun + 2) / 3
        return tokens
    }

    fun withinBudget(instruction: String): Boolean =
        estimateTokens(instruction) <= INSTRUCTION_TOKEN_LIMIT
}
