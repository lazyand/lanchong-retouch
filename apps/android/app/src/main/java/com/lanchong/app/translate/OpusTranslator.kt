package com.lanchong.app.translate

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * OPUS-MT en-zh 专用 NMT 翻译（v1.4）：Helsinki-NLP Marian 模型 int8 ONNX，
 * encoder + merged decoder（KV cache）贪心解码，ONNX Runtime CPU 推理。
 * 模型包约 150MB，整段分析翻译目标数秒量级（真机待验证）。
 *
 * 分词：SentencePiece unigram 自行实现——解析 source.spm（protobuf wire
 * 格式，只取 piece/score/type）做 Viterbi 最优切分，piece 经 vocab.json
 * 映射 id（与 MarianTokenizer 一致：目标语言 token >>cmn_Hans<< 在最前，
 * 末尾加 eos；spm 未收录字符以字符本身查 vocab，查不到用 unk=1）。
 * 解码：输出 id 经 vocab.json 反查 piece，拼接后 ▁ 还原为空格。
 * 云端已验证此切分与官方 SentencePiece 在典型分析文本上逐 piece 一致。
 */
object OpusTranslator {

    const val ENCODER = "encoder_model.int8.onnx"
    const val DECODER = "decoder_model_merged.int8.onnx"
    const val SOURCE_SPM = "source.spm"
    const val VOCAB = "vocab.json"
    val FILES = listOf(ENCODER, DECODER, SOURCE_SPM, VOCAB)

    private const val TARGET_TOKEN_ID = 5L // >>cmn_Hans<<
    private const val EOS_ID = 0L
    private const val UNK_ID = 1L
    private const val PAD_ID = 65000L // decoder_start == pad，生成时必须屏蔽
    private const val LAYERS = 6
    private const val HEADS = 8
    private const val HEAD_DIM = 64

    private class Engine(
        val key: String,
        val env: OrtEnvironment,
        val encoder: OrtSession,
        val decoder: OrtSession,
        val tokenizer: SpmTokenizer,
        val idToPiece: Array<String?>,
        val pieceToId: Map<String, Long>
    )

    @Volatile
    private var engine: Engine? = null

    /** 模型包四件套齐全且大小合理才算已导入。 */
    fun isReady(dir: File): Boolean =
        FILES.all { name ->
            val f = File(dir, name)
            f.isFile && f.length() > when (name) {
                ENCODER -> 40_000_000L
                DECODER -> 70_000_000L
                else -> 100_000L
            }
        }

    fun totalBytes(dir: File): Long = FILES.sumOf { File(dir, it).length() }

    /** 整段翻译结束后释放 ORT session，不与下一张调色阶段共存。 */
    @Synchronized
    fun release() {
        engine?.let {
            runCatching { it.encoder.close() }
            runCatching { it.decoder.close() }
        }
        engine = null
    }

    @Synchronized
    private fun load(dir: File): Engine {
        val key = dir.absolutePath + "|" + FILES.joinToString(",") {
            val f = File(dir, it); "${f.length()}:${f.lastModified()}"
        }
        engine?.let { if (it.key == key) return it }
        // 换 key（模型文件变了）：先关旧引擎再建新，不双驻留泄漏 session
        release()
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(4)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            // 降峰值：关 CPU arena 预分配与 memory pattern 保留、关自旋
            // （简卡内存治理经验：arena 只涨不还，与调色阶段残留叠加）
            setCPUArenaAllocator(false)
            setMemoryPatternOptimization(false)
            addConfigEntry("session.intra_op.allow_spinning", "0")
            addConfigEntry("session.inter_op.allow_spinning", "0")
        }
        // 部分加载失败（decoder/vocab/spm 任一抛错）必须关已建 session，
        // 否则权重损坏时每次重试都泄漏一个 encoder session 占内存。
        var encoder: OrtSession? = null
        var decoder: OrtSession? = null
        try {
            val enc = env.createSession(File(dir, ENCODER).absolutePath, options)
            encoder = enc
            val dec = env.createSession(File(dir, DECODER).absolutePath, options)
            decoder = dec
            val vocabJson = JSONObject(File(dir, VOCAB).readText())
            val pieceToId = HashMap<String, Long>(vocabJson.length() * 2)
            val idToPiece = arrayOfNulls<String>(vocabJson.length() + 2)
            val keys = vocabJson.keys()
            while (keys.hasNext()) {
                val piece = keys.next()
                val id = vocabJson.getLong(piece)
                pieceToId[piece] = id
                if (id >= 0 && id < idToPiece.size) idToPiece[id.toInt()] = piece
            }
            val tokenizer = SpmTokenizer(File(dir, SOURCE_SPM).readBytes())
            val created = Engine(key, env, enc, dec, tokenizer, idToPiece, pieceToId)
            engine = created
            return created
        } catch (t: Throwable) {
            runCatching { encoder?.close() }
            runCatching { decoder?.close() }
            engine = null
            throw t
        }
    }

    /**
     * 翻译单句/短段英文为中文。阻塞执行，须在后台线程调用。
     * 失败抛异常由上层走「翻译失败+重试」，不返回半成品。
     */
    data class SentenceResult(val text: String, val truncated: Boolean)

    fun translateSentence(dir: File, english: String, isCancelled: () -> Boolean): String =
        translateSentenceDetailed(dir, english, isCancelled).text

    fun translateSentenceDetailed(
        dir: File, english: String, isCancelled: () -> Boolean
    ): SentenceResult =
        // 与 load/release 同一把锁：不许边译边关 session（use-after-free）
        synchronized(this) { translateSentenceLocked(dir, english, isCancelled) }

    private fun translateSentenceLocked(
        dir: File, english: String, isCancelled: () -> Boolean
    ): SentenceResult {
        val e = load(dir)
        val pieces = e.tokenizer.encode(english)
        val ids = LongArray(pieces.size + 2)
        ids[0] = TARGET_TOKEN_ID
        pieces.forEachIndexed { i, piece -> ids[i + 1] = e.pieceToId[piece] ?: UNK_ID }
        ids[ids.size - 1] = EOS_ID
        val mask = LongArray(ids.size) { 1L }

        val inputTensor = OnnxTensor.createTensor(
            e.env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong())
        )
        val maskTensor = OnnxTensor.createTensor(
            e.env, LongBuffer.wrap(mask), longArrayOf(1, mask.size.toLong())
        )
        val encResult = e.encoder.run(
            mapOf("input_ids" to inputTensor, "attention_mask" to maskTensor)
        )
        val hidden = encResult.get("last_hidden_state").get() as OnnxTensor

        var past = HashMap<String, OnnxTensor>()
        for (i in 0 until LAYERS) {
            for (kind in arrayOf("decoder", "encoder")) {
                for (kv in arrayOf("key", "value")) {
                    past["past_key_values.$i.$kind.$kv"] = OnnxTensor.createTensor(
                        e.env, FloatBuffer.allocate(0),
                        longArrayOf(1, HEADS.toLong(), 0, HEAD_DIM.toLong())
                    )
                }
            }
        }
        val outIds = ArrayList<Long>()
        var sawEos = false
        // 所有 decoder Result 必须活到整句结束：encoder KV 是第 0 步
        // Result 里的 present 张量，后续每步都要复用。v1.4 在第 1 步后
        // close 上一步 Result 把 encoder KV 一并释放，第 2 步喂已释放的
        // native 张量 -> use-after-free 闪退（真机「调用翻译后闪退」根因）。
        val results = ArrayList<OrtSession.Result>()
        var current = PAD_ID
        try {
            for (step in 0 until 256) {
                if (isCancelled()) throw TranslateCancelled()
                val curTensor = OnnxTensor.createTensor(
                    e.env, LongBuffer.wrap(longArrayOf(current)), longArrayOf(1, 1)
                )
                val branchTensor = OnnxTensor.createTensor(
                    e.env,
                    ByteBuffer.wrap(byteArrayOf(if (step > 0) 1 else 0)),
                    longArrayOf(1),
                    OnnxJavaType.BOOL
                )
                val feeds = HashMap<String, OnnxTensor>(past)
                feeds["input_ids"] = curTensor
                feeds["encoder_hidden_states"] = hidden
                feeds["encoder_attention_mask"] = maskTensor
                feeds["use_cache_branch"] = branchTensor
                val result = e.decoder.run(feeds)
                results += result
                curTensor.close()
                branchTensor.close()
                if (step == 0) past.values.forEach { it.close() }

                @Suppress("UNCHECKED_CAST")
                val logits = (result.get("logits").get() as OnnxTensor).value
                    as Array<Array<FloatArray>>
                val row = logits[0][logits[0].size - 1]
                var bestId = 0
                var bestVal = Float.NEGATIVE_INFINITY
                for (i in row.indices) {
                    if (i.toLong() == PAD_ID) continue
                    if (row[i] > bestVal) { bestVal = row[i]; bestId = i }
                }
                val newPast = HashMap<String, OnnxTensor>()
                for (i in 0 until LAYERS) {
                    for (kind in arrayOf("decoder", "encoder")) {
                        for (kv in arrayOf("key", "value")) {
                            val name = "past_key_values.$i.$kind.$kv"
                            newPast[name] = if (kind == "encoder" && step > 0) {
                                past[name]!!
                            } else {
                                result.get("present.$i.$kind.$kv").get() as OnnxTensor
                            }
                        }
                    }
                }
                past = newPast
                if (bestId.toLong() == EOS_ID) { sawEos = true; break }
                outIds.add(bestId.toLong())
                current = bestId.toLong()
            }
        } finally {
            // 整句结束统一释放（每步 Result 只关一次，避免双重 close）
            results.forEach { runCatching { it.close() } }
            runCatching { encResult.close() }
            runCatching { inputTensor.close() }
            runCatching { maskTensor.close() }
        }
        val sb = StringBuilder()
        for (id in outIds) {
            val piece = e.idToPiece.getOrNull(id.toInt()) ?: continue
            if (piece.startsWith(">>") && piece.endsWith("<<")) continue
            if (piece == "</s>" || piece == "<unk>" || piece == "<pad>") continue
            sb.append(piece)
        }
        // 256 步未出 EOS 即截断，标记上抛不静默（规格缺口 4）
        return SentenceResult(sb.toString().replace('▁', ' ').trim(), truncated = !sawEos)
    }

    /**
     * SentencePiece unigram 分词：解析 .spm protobuf（field1=pieces，
     * 每条 field1=piece/field2=score/field3=type，只收 type=1 普通 piece），
     * 归一化为空格折叠+▁ 前缀，Viterbi 按总分最优切分；
     * 未收录字符以字符本身成 piece（供 vocab.json 查 id）。
     */
    class SpmTokenizer(modelBytes: ByteArray) {
        private val byFirstChar: Map<Char, List<Pair<String, Float>>>
        private val maxPieceLen: Int

        init {
            val pieces = ArrayList<Pair<String, Float>>()
            var maxLen = 1
            forEachField(modelBytes) { field, wire, bytes, _ ->
                if (field == 1 && wire == 2 && bytes != null) {
                    var piece: String? = null
                    var score = 0f
                    var type = 1L
                    forEachField(bytes) { f2, w2, b2, v2 ->
                        when {
                            f2 == 1 && w2 == 2 && b2 != null -> piece = String(b2, Charsets.UTF_8)
                            f2 == 2 && w2 == 5 && b2 != null ->
                                score = java.lang.Float.intBitsToFloat(
                                    (b2[0].toInt() and 0xFF) or
                                        ((b2[1].toInt() and 0xFF) shl 8) or
                                        ((b2[2].toInt() and 0xFF) shl 16) or
                                        ((b2[3].toInt() and 0xFF) shl 24)
                                )
                            f2 == 3 && w2 == 0 -> type = v2
                        }
                    }
                    val p = piece
                    if (p != null && type == 1L) {
                        pieces += p to score
                        if (p.length > maxLen) maxLen = p.length
                    }
                }
            }
            maxPieceLen = maxLen
            byFirstChar = pieces.groupBy { it.first[0] }
                .mapValues { (_, list) -> list.sortedByDescending { it.first.length } }
        }

        fun encode(text: String): List<String> {
            val normalized = text.trim()
                .replace(Regex("""\s+"""), " ")
                .replace('“', '"').replace('”', '"')
                .replace('‘', '\'').replace('’', '\'')
            if (normalized.isEmpty()) return emptyList()
            val s = "▁" + normalized.replace(' ', '▁')
            val n = s.length
            val best = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
            val backFrom = IntArray(n + 1) { -1 }
            val backPiece = arrayOfNulls<String>(n + 1)
            best[0] = 0f
            for (i in 0 until n) {
                if (best[i] == Float.NEGATIVE_INFINITY) continue
                val candidates = byFirstChar[s[i]]
                if (candidates != null) {
                    for ((piece, score) in candidates) {
                        val j = i + piece.length
                        if (j > n) continue
                        if (s.regionMatches(i, piece, 0, piece.length)) {
                            val total = best[i] + score
                            if (total > best[j]) {
                                best[j] = total; backFrom[j] = i; backPiece[j] = piece
                            }
                        }
                    }
                }
                // 未收录单字符：重罚保底，piece 为字符本身
                val unkTotal = best[i] - 20f
                if (unkTotal > best[i + 1]) {
                    best[i + 1] = unkTotal; backFrom[i + 1] = i
                    backPiece[i + 1] = s.substring(i, i + 1)
                }
            }
            val out = ArrayList<String>()
            var j = n
            while (j > 0) {
                val piece = backPiece[j] ?: break
                out += piece
                j = backFrom[j]
            }
            return out.asReversed()
        }

        private fun forEachField(
            bytes: ByteArray,
            action: (field: Int, wire: Int, bytesValue: ByteArray?, varintValue: Long) -> Unit
        ) {
            var i = 0
            fun varint(): Long {
                var result = 0L
                var shift = 0
                while (i < bytes.size) {
                    val b = bytes[i].toInt() and 0xFF; i++
                    result = result or ((b and 0x7F).toLong() shl shift)
                    if (b and 0x80 == 0) break
                    shift += 7
                }
                return result
            }
            while (i < bytes.size) {
                val key = varint()
                val field = (key shr 3).toInt()
                val wire = (key and 7).toInt()
                when (wire) {
                    0 -> action(field, wire, null, varint())
                    2 -> {
                        val len = varint().toInt()
                        val slice = bytes.copyOfRange(i, i + len); i += len
                        action(field, wire, slice, 0)
                    }
                    5 -> {
                        val slice = bytes.copyOfRange(i, i + 4); i += 4
                        action(field, wire, slice, 0)
                    }
                    1 -> {
                        val slice = bytes.copyOfRange(i, i + 8); i += 8
                        action(field, wire, slice, 0)
                    }
                    else -> return
                }
            }
        }
    }
}
