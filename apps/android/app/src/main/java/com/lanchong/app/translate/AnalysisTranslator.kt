package com.lanchong.app.translate

import android.content.Context
import com.lanchong.app.data.ModelStore
import com.lanchong.app.engine.ModelResidencyRegistry
import com.lanchong.app.engine.NativeEngine
import com.lanchong.app.service.DiagLog

class TranslateException(message: String) : Exception(message)
class TranslateCancelled : Exception("cancelled")

/**
 * 分析文本英译中（v1.3 重做词典翻译被否；v1.4 换专用 NMT 小模型）：
 * - 优先 OPUS-MT en-zh int8 ONNX（约 150MB，整段数秒量级）；
 *   未导入时兼容旧专用翻译 GGUF，再没有则复用调色大脑 GGUF 第二遍翻译。
 * - 分段翻译：标题（问题分析/调色方案等）本地确定性映射，不喂模型；
 *   正文按段落/编号拆小段逐段译，降低小模型漏译与打转。
 * - 零英文校验：译文含拉丁字母即重试一次（更强提示），仍残留则剔除英文词；
 *   中文占比过低视为失败，抛错由 UI 显示「翻译失败+重试」，绝不展示半英半中乱译。
 * - 排版规范化：编号逐条换行、全角标点、去中文间空格、分段空行。
 * 阻塞执行，须在后台线程调用。
 */
object AnalysisTranslator {

    /** 当前实际使用的翻译模型描述（设置页展示）。 */
    fun activeModelDesc(context: Context): String {
        if (ModelStore.packReady(context, "translate")) {
            val bytes = OpusTranslator.totalBytes(ModelStore.translateDir(context))
            return "专用翻译模型：OPUS-MT 英译中（${ModelStore.formatSize(bytes)}），" +
                "整段翻译约数秒。"
        }
        val dedicated = ModelStore.translateFile(context)
        return if (dedicated != null) {
            "旧版翻译模型：${ModelStore.translateModelName(context)}" +
                "（${ModelStore.formatSize(dedicated.length())}），速度较慢；" +
                "建议导入 OPUS-MT 翻译包（约 150 MB）替代。"
        } else {
            "未导入专用翻译模型，暂用调色大脑第二遍翻译（慢且不稳）；" +
                "请导入 OPUS-MT 翻译包（约 150 MB，整段约数秒）。"
        }
    }

    /** 是否已导入任一专用翻译模型（设置页状态）。 */
    fun hasDedicatedModel(context: Context): Boolean =
        ModelStore.packReady(context, "translate") || ModelStore.translateFile(context) != null

    fun translate(
        context: Context,
        analysisEn: String,
        isCancelled: () -> Boolean,
        onStage: (String) -> Unit = {}
    ): String {
        val useOpus = ModelStore.packReady(context, "translate")
        // 复用调色大脑翻译时清单不兼容不放行（审计 P1-6）；专用旧版
        // 翻译 GGUF 不属于调色包，不受调色清单约束。
        val dedicated = if (useOpus) null else ModelStore.translateFile(context)
        if (!useOpus && dedicated == null &&
            ModelStore.manifestIncompatible(context, "retouch")
        ) {
            throw TranslateException("调色权重版本不兼容，无法用调色大脑翻译")
        }
        val gguf = if (useOpus) null
        else dedicated ?: ModelStore.ggufFile(context)
            ?: throw TranslateException("没有可用的翻译模型权重")
        if (!useOpus && !com.lanchong.app.engine.NativeEngine.isLoaded) {
            throw TranslateException("原生引擎加载失败，安装包可能已损坏")
        }
        try {
            // 翻译整段驻留登记（与调色阶段互斥登记；被拒只记日志不阻断）
            return ModelResidencyRegistry.withResidency(
                if (useOpus) "opus-translate" else "translate-gguf",
                if (useOpus) ModelResidencyRegistry.UNITS_OPUS
                else ModelResidencyRegistry.UNITS_TRANSLATE_GGUF,
                { reason -> DiagLog.log(context, "驻留登记被拒（不阻断）：$reason") }
            ) {
                translateInner(context, analysisEn, useOpus, gguf, isCancelled, onStage)
            }
        } catch (e: TranslateCancelled) {
            throw e
        } catch (e: TranslateException) {
            throw e
        } catch (t: Throwable) {
            // OOM 等 Error 也降级为翻译失败重试，不闪退（native 崩溃靠降峰值预防）
            throw TranslateException("翻译失败（${t.javaClass.simpleName}），可重试")
        } finally {
            if (useOpus) OpusTranslator.release()
        }
    }

    private fun translateInner(
        context: Context,
        analysisEn: String,
        useOpus: Boolean,
        gguf: java.io.File?,
        isCancelled: () -> Boolean,
        onStage: (String) -> Unit
    ): String {
        val cleanedEn = analysisEn
            .replace(Regex("""<[^>]{1,60}>"""), " ")
            .replace(Regex("""[ \t]{2,}"""), " ")
        val sections = splitSections(cleanedEn)
        if (sections.isEmpty()) throw TranslateException("分析文本为空")
        val out = StringBuilder()
        val failures = mutableListOf<String>()
        var chunkIndex = 0
        sections.forEachIndexed { index, section ->
            if (isCancelled()) throw TranslateCancelled()
            onStage(com.lanchong.app.data.TranslatePolicy.STAGE_TEXT)
            if (section.headingZh != null) {
                if (out.isNotEmpty()) out.append("\n\n")
                out.append(section.headingZh)
            }
            for (chunk in section.chunks) {
                if (isCancelled()) throw TranslateCancelled()
                chunkIndex++
                // 单段失败只跳过该段，不整段误杀（v1.6：真机短句译文
                // 汉字不足旧阈值 8 个即整段判失败，是本次根因）
                val zh = try {
                    if (useOpus) translateChunkOpus(context, chunk, isCancelled)
                    else translateChunk(gguf!!.absolutePath, chunk, isCancelled)
                } catch (e: TranslateCancelled) {
                    throw e
                } catch (t: Throwable) {
                    failures += "第${chunkIndex}段：" + sanitizeReason(t.message)
                    null
                }
                if (zh != null) {
                    if (out.isNotEmpty() && !out.endsWith("\n")) out.append("\n")
                    out.append(zh)
                }
            }
        }
        val result = formatChinese(out.toString())
        if (!isMostlyChinese(result)) {
            throw TranslateException(
                if (failures.isEmpty()) "译文质量不达标（中文占比过低）"
                else failures.joinToString("；")
            )
        }
        return if (failures.isEmpty()) result
        else result + "\n\n（注：" + failures.joinToString("；") + "，已省略该段）"
    }

    private data class Section(val headingZh: String?, val chunks: List<String>)

    /** 已知英文标题 -> 中文标题（本地映射，保证排版与零英文）。 */
    private val HEADINGS = listOf(
        Regex("""(?i)^the main content[^:]*:\s*""") to "画面内容",
        Regex("""(?i)^problem analysis:?\s*""") to "问题分析",
        Regex("""(?i)^solutions?:?\s*""") to "调色方案",
        Regex("""(?i)^retouch plan:?\s*""") to "调色方案"
    )

    private fun splitSections(raw: String): List<Section> {
        val text = raw.replace("\r\n", "\n").trim()
        if (text.isBlank()) return emptyList()
        val sections = mutableListOf<Section>()
        var heading: String? = null
        var body = StringBuilder()
        fun flush() {
            val chunks = chunkBody(body.toString())
            if (heading != null || chunks.isNotEmpty()) {
                sections += Section(heading, chunks)
            }
            heading = null
            body = StringBuilder()
        }
        for (line in text.lines()) {
            val trimmed = line.trim().trim('*', '#', ' ')
            // 标题可能与正文同行：如 "Problem Analysis: 1. The overall..."
            var matched = false
            for ((regex, zh) in HEADINGS) {
                val m = regex.find(trimmed)
                if (m != null && m.range.first == 0) {
                    flush()
                    heading = zh
                    val rest = trimmed.substring(m.range.last + 1).trim()
                    if (rest.isNotEmpty()) body.append(rest).append('\n')
                    matched = true
                    break
                }
            }
            if (!matched) body.append(line).append('\n')
        }
        flush()
        return sections.filter { it.headingZh != null || it.chunks.isNotEmpty() }
    }

    /** 正文拆小段：编号条目逐条成段；长段按句号切，单段不超过约 500 字符。 */
    private fun chunkBody(body: String): List<String> {
        val text = body.trim()
        if (text.isBlank()) return emptyList()
        // 编号条目：1. ...; 2. ... -> 逐条
        val numbered = Regex("""(?=(?:^|\s)\d{1,2}\.\s)""").split(text)
            .map { it.trim().trim(';', '；') }
            .filter { it.isNotBlank() }
        val pieces = if (numbered.size >= 2 && numbered.all { it.length < 700 }) {
            numbered
        } else {
            text.split(Regex("""\n{2,}""")).map { it.trim() }.filter { it.isNotBlank() }
        }
        val chunks = mutableListOf<String>()
        for (piece in pieces.filter { pc -> pc.any { it.isLetter() } }) {
            if (piece.length <= 550) {
                chunks += piece
            } else {
                var rest = piece
                while (rest.length > 550) {
                    val cut = rest.lastIndexOf(". ", 550).takeIf { it > 200 } ?: 550
                    chunks += rest.substring(0, cut + 1).trim()
                    rest = rest.substring(cut + 1).trim()
                }
                if (rest.isNotBlank()) chunks += rest
            }
        }
        return chunks
    }

    /**
     * OPUS-MT 逐句翻译：保留编号前缀，正文按句号拆句逐句译再拼接；
     * 译后做摄影术语修正（通用 NMT 直译 exposure/highlights/color cast
     * 等词不合摄影语境，云端实测后定表）与零英文校验。
     */
    private fun translateChunkOpus(
        context: Context,
        chunk: String,
        isCancelled: () -> Boolean
    ): String {
        val dir = ModelStore.translateDir(context)
        val numberMatch = Regex("""^(\d{1,2})[、.．]\s*""").find(chunk.trim())
        val prefix = if (numberMatch != null) "${numberMatch.groupValues[1]}. " else ""
        val body = if (numberMatch != null) {
            chunk.trim().substring(numberMatch.range.last + 1)
        } else {
            chunk.trim()
        }
        val sentences = body.split(Regex("""(?<=[.!?])\s+(?=[A-Z])"""))
            .map { it.trim() }.filter { it.isNotBlank() }
            .flatMap { SentenceSplitter.split(it) }
        if (sentences.isEmpty()) throw TranslateException("待译文本为空")
        val parts = ArrayList<String>()
        var firstError: String? = null
        for (sentence in sentences) {
            if (isCancelled()) throw TranslateCancelled()
            // 单句失败重试一次，仍失败跳过该句，不拖垮整段
            var zh: String? = null
            repeat(2) {
                if (zh == null) {
                    try {
                        val detailed =
                            OpusTranslator.translateSentenceDetailed(dir, sentence, isCancelled)
                        val raw = if (detailed.truncated && detailed.text.isNotBlank())
                            detailed.text + "（译文可能截断）" else detailed.text
                        if (raw.isNotBlank()) zh = raw
                        else if (firstError == null) firstError = "译文为空"
                    } catch (e: TranslateCancelled) {
                        throw e
                    } catch (e: Exception) {
                        if (firstError == null) {
                            firstError = "翻译模型运行失败：" + (e.message ?: e.javaClass.simpleName)
                        }
                    }
                }
            }
            if (zh != null) parts += fixTerms(zh!!)
        }
        if (parts.isEmpty()) {
            throw TranslateException(firstError ?: "译文为空")
        }
        var joined = parts.joinToString("")
        if (containsLatin(joined)) {
            joined = stripLatin(joined)
        }
        if (!isMostlyChinese(joined)) {
            throw TranslateException("译文质量不达标（中文占比过低）")
        }
        return formatChinese(prefix + joined)
    }

    /** 摄影术语修正（OPUS-MT 通用语料直译的已知错译，云端实测样本）。 */
    private fun fixTerms(zh: String): String {
        var text = zh
        val fixes = listOf(
            "整个接触" to "整体曝光",
            "接触太" to "曝光太",
            "暴露范围" to "曝光",
            "暴露于光亮的场景" to "曝光以提亮画面",
            "增加暴露" to "增加曝光",
            "暴露" to "曝光",
            "蓝色的石膏" to "蓝色偏色",
            "石膏" to "偏色",
            "白平衡太酷" to "白平衡偏冷",
            "太酷了" to "偏冷",
            "亮点被吹散" to "高光溢出",
            "被略微吹散" to "略有溢出",
            "吹散" to "溢出",
            "减少亮点" to "压低高光",
            "亮点" to "高光",
            "黑人被压碎" to "黑位被压死",
            "黑人" to "黑位",
            "颜色看起来平坦,饱和" to "颜色平淡、不饱和",
            "颜色看起来平坦，饱和" to "颜色平淡、不饱和",
            "黑暗地区的细度" to "暗部细节",
            "背景比主题更亮" to "背景比主体更亮",
            "天空的质地" to "天空的层次",
            "绿橙的饱和度" to "绿色和橙色的饱和度",
            "颜色温度" to "色温",
            "看起来很枯燥" to "看起来发灰",
            "皮肤的色调是绿色的" to "肤色偏绿"
        )
        for ((from, to) in fixes) text = text.replace(from, to)
        return text
    }

    private fun translateChunk(
        ggufPath: String,
        chunk: String,
        isCancelled: () -> Boolean
    ): String {
        var lastError: String? = null
        repeat(2) { attempt ->
            if (isCancelled()) throw TranslateCancelled()
            val prompt = buildPrompt(chunk, strict = attempt > 0)
            var nativeError: String? = null
            val raw = NativeEngine.llmTranslate(
                ggufPath, prompt, 640,
                object : NativeEngine.Callback {
                    override fun onPiece(piece: String) {}
                    override fun isCancelled(): Boolean = isCancelled()
                    override fun onError(message: String) { nativeError = message }
                }
            )
            if (raw == null) {
                if (isCancelled()) throw TranslateCancelled()
                lastError = nativeError ?: NativeEngine.lastError()
                return@repeat
            }
            val cleaned = cleanModelOutput(raw)
            if (cleaned.isBlank()) {
                lastError = "译文为空"
                return@repeat
            }
            if (!containsLatin(cleaned)) return formatChinese(cleaned)
            // 有英文残留：第一遍重试，第二遍剔除英文词后看中文占比
            if (attempt == 1) {
                val stripped = stripLatin(cleaned)
                if (isMostlyChinese(stripped)) return formatChinese(stripped)
                lastError = "译文含英文残留"
            }
        }
        throw TranslateException(lastError ?: "翻译失败")
    }

    private fun buildPrompt(chunk: String, strict: Boolean): String {
        val system = if (strict) {
            "你是专业翻译。把用户给出的英文照片调色分析翻译成简体中文。" +
                "只输出中文译文，绝对不要出现任何英文字母、拼音或解释。" +
                "保留编号与分段，标点用中文全角标点。"
        } else {
            "你是专业翻译。把用户给出的英文照片调色分析翻译成简体中文，" +
                "只输出译文，不要解释，不要保留英文。保留编号与分段。"
        }
        // /no_think + 预填空 think 块：关 Qwen3 思考模式（实测思考会吃光
        // token 预算导致译文截断）；对调色大脑等非思考模型无害。
        return "<|im_start|>system\n$system<|im_end|>\n" +
            "<|im_start|>user\n请翻译：\n$chunk /no_think<|im_end|>\n" +
            "<|im_start|>assistant\n<think>\n\n</think>\n\n"
    }

    /** 去掉模型可能带出的思考块/标签/前后缀说明。 */
    private fun cleanModelOutput(raw: String): String {
        var text = raw
            .replace(Regex("""(?s)<think>.*?</think>"""), "")
            .replace("<|im_end|>", "")
            .replace(Regex("""<[^>]{1,40}>"""), "")
            .trim()
        // 去掉「译文：」之类前缀
        text = text.replace(Regex("""^(译文|翻译|中文译文)\s*[:：]\s*"""), "")
        return text.trim()
    }

    private fun containsLatin(text: String): Boolean =
        text.any { it in 'a'..'z' || it in 'A'..'Z' }

    private fun stripLatin(text: String): String = text
        .replace(Regex("""[A-Za-z][A-Za-z\-']*"""), "")
        .replace(Regex("""[ \t]{2,}"""), " ")
        .replace(Regex("""\s+([，。；：、！？])"""), "$1")
        .trim()

    private fun isMostlyChinese(text: String): Boolean {
        val han = text.count { it in '\u4e00'..'\u9fff' }
        val latin = text.count { it in 'a'..'z' || it in 'A'..'Z' }
        // v1.6 放宽：短句译文（如「颜色是平的」5 字）是正常译文，
        // 旧阈值 han>=8 会整段误杀。目标是零英文+可读，不是字数。
        return han >= 2 && latin == 0
    }


    /** 失败原因展示前剔除英文（异常类名/文件名），保持零英文。 */
    private fun sanitizeReason(message: String?): String {
        val cleaned = stripLatin(message ?: "未知原因")
            .trim(' ', '：', ':', '，', ',', '。', '；', ';', '、', '（', '）', '(', ')')
        return cleaned.ifBlank { "未知原因" }
    }

    /** 排版规范化：全角标点、编号换行、去中文间空格、空行收敛。 */
    fun formatChinese(raw: String): String {
        var text = raw.replace("\r\n", "\n").trim()
        // 编号条目前换行（行首或句号后）
        text = text.replace(Regex("""([。；])\s*(\d{1,2})[、.．]\s*"""), "$1\n$2. ")
        // 半角标点转全角（数字小数点除外：前面是数字且后面是数字时保留）
        text = text.replace(Regex("""(?<=[\u4e00-\u9fff）】」]),"""), "，")
            .replace(Regex("""(?<=[\u4e00-\u9fff）】」]);"""), "；")
            .replace(Regex("""(?<=[\u4e00-\u9fff）】」]):"""), "：")
            .replace(Regex("""(?<=[\u4e00-\u9fff）】」])\."""), "。")
            .replace("(", "（").replace(")", "）")
        // 中文之间空格去除
        text = text.replace(Regex("""(?<=[\u4e00-\u9fff])\s+(?=[\u4e00-\u9fff])"""), "")
        // 行尾空格与多余空行
        text = text.replace(Regex("""[ \t]+\n"""), "\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
        return text.trim()
    }
}
