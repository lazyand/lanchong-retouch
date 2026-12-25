package com.lanchong.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import com.lanchong.app.data.ExportSizePolicy
import com.lanchong.app.data.ImageStore
import com.lanchong.app.data.ModelStore
import com.lanchong.app.data.SettingsStore
import java.io.File
import android.util.Log

/**
 * 调色失败：[presentation] 携带 ErrorPolicy 中文文案+出口动作，
 * UI 直接渲染出口按钮，不再靠解析 message 猜下一步（审计 P1-5）。
 */
class RetouchException(
    message: String,
    val presentation: ErrorPolicy.Presentation? = null
) : Exception(message)
class RetouchCancelled : Exception("cancelled")

/**
 * 自动调色流水线（与云端 e2e 验证一致）：
 * 选图 -> 预处理(长边1024、黑边 pad 正方形、/255、无 mean/std 归一化)
 * -> FastViTHD + projector(MNN) -> LLM 生成分析并捕获 latent(llama.cpp)
 * -> retouch head(MNN) -> decoder 按预览档渲染 LUT(MNN) -> 三线性套图。
 * 保存/分享时用保留的 head latent 按导出档重新烘焙套图（[renderExport]）。
 * 阻塞执行，须在后台线程调用；[isCancelled] 在阶段间与 LLM 生成中检查。
 */
object RetouchPipeline {

    data class Result(
        val bitmap: Bitmap,
        /**
         * 与结果图同尺寸的未调色图（详情页分界线对比用；结果页本身不显示）。
         * 智能构图裁剪时为裁剪后未调色图，未裁时为原图。
         */
        val sourceBitmap: Bitmap,
        /**
         * 真原图（未裁剪未调色，详情页「按住看原图」用）。
         * 实际裁剪时为降采样到长边 ≤2048 的副本控内存；未裁剪时与
         * [sourceBitmap] 同一引用，不额外占内存。
         */
        val originalBitmap: Bitmap,
        val analysisEn: String,
        val stageSeconds: Map<String, Double>,
        /** 智能构图归一化框 [x1,y1,x2,y2]；未启用/未得到有效框为 null。 */
        val cropBox: FloatArray? = null,
        /** 构图框面积占原图比例 [0,1]；无有效框为 null。 */
        val cropAreaRatio: Float? = null,
        /** 未裁剪的降级/说明原因（结果页标注）；实际裁剪或未启用为 null。 */
        val cropNote: String? = null,
        /**
         * 调色方案 latent（retouch head 输出、已乘参数 mask，2688 个 float）。
         * 保留供保存/分享时按导出档重新烘焙 LUT，无需重跑视觉/LLM。
         */
        val headLatent: FloatArray,
        /** 本次预览结果实际使用的 LUT 精度（边长）；与导出档相同则保存免重烘。 */
        val previewLutSize: Int,
        /** 源图含透明像素：保存/分享按 PNG 导出保留透明通道。 */
        val exportAsPng: Boolean = false,
        /**
         * 源图长边超过导出上限 16384、已等比缩小（规格：不静默缩小，
         * 结果页小字+保存提示告知用户）。
         */
        val exportCapped: Boolean = false
    )

    /** 调色/导出长边上限：原图尺寸优先，仅超大图平滑缩到此上限控内存。 */
    private const val EXPORT_MAX_DIM = 16384
    /** 真原图保留上限（长边），详情全屏查看足够，控峰值内存。 */
    private const val ORIGINAL_MAX_DIM = 2048

    /**
     * 等比降采样到长边 ≤[maxDim]；已不超限时原样返回同一引用。
     * 尺寸走 ExportSizePolicy（全仓唯一取整规则）。
     */
    private fun scaleDownMaxDim(src: Bitmap, maxDim: Int): Bitmap {
        val target = ExportSizePolicy.cappedSize(
            src.width, src.height, maxDim
        )
        if (!target.capped) return src
        return Bitmap.createScaledBitmap(src, target.width, target.height, true)
    }

    /**
     * 阶段驻留登记（规格「模型调度」）：被拒只记日志不阻断（debug check），
     * 真正互斥靠 App 入口 job 锁；登记成功 finally 凭代次 token 释放。
     */
    private fun <T> withResidency(model: String, units: Int, block: () -> T): T =
        ModelResidencyRegistry.withResidency(model, units, { reason ->
            Log.w("ModelResidency", "驻留登记被拒（不阻断）：$reason")
        }, block)

    /** native 失败转中文文案+出口，native 原文只作详情（规格「错误状态」）。 */
    private fun nativeFailure(stage: ErrorPolicy.Stage, native: String?): RetouchException {
        val p = ErrorPolicy.present(stage, null, native)
        return RetouchException(ErrorPolicy.displayText(p), p)
    }

    private fun failure(p: ErrorPolicy.Presentation): RetouchException =
        RetouchException(ErrorPolicy.displayText(p), p)

    fun run(
        context: Context,
        uri: Uri,
        prompt: String,
        isCancelled: () -> Boolean,
        onStage: (String) -> Unit,
        onPiece: (String) -> Unit,
        mask: FloatArray? = null,
        cropEnabled: Boolean = false,
        previewLutSize: Int = SettingsStore.DEFAULT_LUT_PREVIEW
    ): Result {
        val lutSize = previewLutSize.takeIf { it in SettingsStore.LUT_SIZES }
            ?: SettingsStore.DEFAULT_LUT_PREVIEW
        val timings = linkedMapOf<String, Double>()
        fun <T> timed(name: String, block: () -> T): T {
            val t0 = System.nanoTime()
            val r = block()
            timings[name] = (System.nanoTime() - t0) / 1e9
            return r
        }
        fun checkCancel() {
            if (isCancelled()) throw RetouchCancelled()
        }

        // Prompt 预算检查前置（审计 P1-7）：在读图/构图/视觉之前拦截，
        // 超长指令不白跑几十秒视觉推理才失败。
        if (!PromptBudget.withinBudget(prompt)) {
            throw failure(ErrorPolicy.Presentation(
                "指令太长（估算超过模型上下文预算），请到设置页缩短自定义指令后重试。",
                ErrorPolicy.ExitAction.OpenSettings
            ))
        }
        // native 库加载失败不闪退（审计 P1-5）：中文文案+详情，不调 external
        if (!NativeEngine.isLoaded) {
            throw failure(ErrorPolicy.Presentation(
                "原生引擎加载失败，安装包可能已损坏，请重新安装应用后再试。",
                ErrorPolicy.ExitAction.Dismiss,
                NativeEngine.loadError
            ))
        }
        val missing = ModelStore.missingFiles(context)
        if (missing.isNotEmpty()) {
            throw failure(ErrorPolicy.present(
                ErrorPolicy.ErrorKind.WeightsMissing,
                "缺少：${missing.joinToString("、") { it.first }}"
            ))
        }
        // 清单不兼容不就绪（审计 P1-6）：文件齐全也不放行混版/未来版权重
        if (ModelStore.manifestIncompatible(context, "retouch")) {
            throw failure(ErrorPolicy.present(
                ErrorPolicy.ErrorKind.WeightsCorrupt,
                "权重清单与当前版本不兼容"
            ))
        }
        val dir = ModelStore.modelsDir(context)
        fun path(name: String) = File(dir, name).absolutePath
        val gguf = ModelStore.ggufFile(context)
            ?: throw failure(ErrorPolicy.present(
                ErrorPolicy.ErrorKind.WeightsMissing, "缺少 LLM 权重（.gguf）"
            ))

        onStage("正在读取照片…")
        val loaded = timed("读取") {
            ImageStore.loadPreview(context, uri, EXPORT_MAX_DIM, fullSize = true)
        } ?: throw failure(ErrorPolicy.present(ErrorPolicy.ErrorKind.DecodeFailed))
        var renderBitmap = loaded.bitmap
        val exportCapped = loaded.capped
        checkCancel()

        // 智能构图（FrameLite，先裁后调，三模式通用）：失败/未导入一律
        // 降级不裁继续调色，绝不挡住调色；取消照常抛 RetouchCancelled。
        var cropBox: FloatArray? = null
        var cropAreaRatio: Float? = null
        var cropNote: String? = null
        // 真原图引用（裁剪前）；实际裁剪后换成降采样副本并放掉全尺寸引用
        var originalBitmap: Bitmap = renderBitmap
        if (cropEnabled) {
            onStage("正在智能构图…")
            val outcome = timed("构图") {
                withResidency("framelite-crop", ModelResidencyRegistry.UNITS_CROP) {
                    FrameLiteCrop.crop(context, renderBitmap, isCancelled)
                }
            }
            checkCancel()
            cropBox = outcome.box
            cropAreaRatio = outcome.areaRatio
            cropNote = outcome.note
            if (outcome.cropped != null) {
                // 真原图降采样保留（长边 ≤2048），供详情「按住看原图」
                originalBitmap = scaleDownMaxDim(renderBitmap, ORIGINAL_MAX_DIM)
                // 下游视觉/LUT/分界线原图全部自动变为裁剪后语义
                renderBitmap = outcome.cropped
            }
        }

        onStage("正在理解画面（视觉模型）…")
        val input = preprocess(renderBitmap)
        val imageEmbd = timed("视觉") {
            withResidency("vision-projector", ModelResidencyRegistry.UNITS_VISION) {
                NativeEngine.visionProjector(
                    path(ModelStore.VISION), path(ModelStore.PROJECTOR), input
                )
            }
        } ?: throw nativeFailure(ErrorPolicy.Stage.Vision, NativeEngine.lastError())
        checkCancel()

        onStage("正在分析光线与色彩…")
        val analysis = StringBuilder()
        var llmError: String? = null
        com.lanchong.app.service.DiagLog.log(context, "线程策略[分析]: " + runCatching { NativeEngine.nativeInfo() }.getOrDefault("读取失败"))
        val latent = timed("分析") {
            withResidency("retouch-llm", ModelResidencyRegistry.UNITS_LLM) {
            NativeEngine.llmGenerate(gguf.absolutePath, imageEmbd, prompt, object : NativeEngine.Callback {
                override fun onPiece(piece: String) {
                    analysis.append(piece)
                    onPiece(piece)
                }

                override fun isCancelled(): Boolean = isCancelled()
                override fun onError(message: String) {
                    llmError = message
                }
            })
            }
        }
        if (latent == null) {
            if (isCancelled()) throw RetouchCancelled()
            throw nativeFailure(
                ErrorPolicy.Stage.Analysis, llmError ?: NativeEngine.lastError()
            )
        }
        checkCancel()

        onStage("正在生成调色方案…")
        val headLatent = timed("方案") {
            withResidency("retouch-head", ModelResidencyRegistry.UNITS_HEAD) {
                NativeEngine.retouchHead(path(ModelStore.HEAD), latent)
            }
        } ?: throw nativeFailure(ErrorPolicy.Stage.Head, NativeEngine.lastError())
        if (mask != null) applyMask(headLatent, mask)
        checkCancel()

        onStage("正在渲染调色结果…")
        val lut = timed("渲染") {
            withResidency("retouch-decoder", ModelResidencyRegistry.UNITS_DECODER) {
                NativeEngine.decoderLut(path(ModelStore.DECODER), headLatent, lutSize)
            }
        } ?: throw nativeFailure(ErrorPolicy.Stage.Render, NativeEngine.lastError())
        checkCancel()
        val resultBitmap = timed("套图") { applyLut(renderBitmap, lut, lutSize, isCancelled) }

        return Result(
            resultBitmap, renderBitmap, originalBitmap,
            cleanAnalysis(analysis.toString()), timings,
            cropBox = cropBox, cropAreaRatio = cropAreaRatio,
            cropNote = listOfNotNull(
                cropNote,
                if (ImageStore.hasTransparentPixels(renderBitmap))
                    "透明区域按 RGB 分析，导出保留透明通道" else null
            ).joinToString("；").ifBlank { null },
            headLatent = headLatent, previewLutSize = lutSize,
            exportAsPng = ImageStore.hasTransparentPixels(renderBitmap),
            exportCapped = exportCapped
        )
    }

    /**
     * 按导出档重新烘焙 LUT 并套到未调色图上（保存/分享用）。
     * 只跑 decoder + 套图，不重跑视觉/LLM/head；阻塞执行，须在后台线程调用。
     * 失败抛 [RetouchException]，调用方决定回退预览图或报错。
     */
    fun renderExport(
        context: Context,
        sourceBitmap: Bitmap,
        headLatent: FloatArray,
        exportLutSize: Int,
        isCancelled: () -> Boolean = { false }
    ): Bitmap {
        val lutSize = exportLutSize.takeIf { it in SettingsStore.LUT_SIZES }
            ?: SettingsStore.DEFAULT_LUT_EXPORT
        if (!NativeEngine.isLoaded) {
            throw failure(ErrorPolicy.Presentation(
                "原生引擎加载失败，安装包可能已损坏，请重新安装应用后再试。",
                ErrorPolicy.ExitAction.Dismiss,
                NativeEngine.loadError
            ))
        }
        val decoderPath = File(ModelStore.modelsDir(context), ModelStore.DECODER).absolutePath
        val lut = withResidency("retouch-decoder", ModelResidencyRegistry.UNITS_DECODER) {
            NativeEngine.decoderLut(decoderPath, headLatent, lutSize)
        } ?: throw nativeFailure(ErrorPolicy.Stage.Render, NativeEngine.lastError())
        if (isCancelled()) throw RetouchCancelled()
        return applyLut(sourceBitmap, lut, lutSize, isCancelled)
    }

    /** latent 三段（光线/全局色彩/特定色彩，各 896）乘 mask，与官方一致。 */
    private fun applyMask(latent: FloatArray, mask: FloatArray) {
        for (seg in 0 until 3) {
            val m = mask.getOrElse(seg) { 1f }
            if (m == 1f) continue
            for (i in seg * 896 until (seg + 1) * 896) latent[i] *= m
        }
    }

    /** 黑边 pad 成正方形后缩到 1024x1024（与 Python 路径一致，mean=0/std=1）。 */
    private fun preprocess(src: Bitmap): FloatArray {
        val size = 1024
        val canvasBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        canvas.drawColor(Color.BLACK)
        val scale = size.toFloat() / maxOf(src.width, src.height)
        val w = src.width * scale
        val h = src.height * scale
        val dst = RectF((size - w) / 2f, (size - h) / 2f, (size + w) / 2f, (size + h) / 2f)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(src, null, dst, paint)
        val pixels = IntArray(size * size)
        canvasBitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        canvasBitmap.recycle()
        val out = FloatArray(3 * size * size)
        val plane = size * size
        for (i in pixels.indices) {
            val p = pixels[i]
            out[i] = ((p shr 16) and 0xFF) / 255f
            out[plane + i] = ((p shr 8) and 0xFF) / 255f
            out[2 * plane + i] = (p and 0xFF) / 255f
        }
        return out
    }

    /** 三线性插值套用 LUT，逐行处理控制内存。 */
    private fun applyLut(
        src: Bitmap,
        lut: FloatArray,
        size: Int,
        isCancelled: () -> Boolean
    ): Bitmap {
        val w = src.width
        val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val row = IntArray(w)
        val maxIdx = size - 1
        val scale = maxIdx / 255f
        for (y in 0 until h) {
            if ((y and 0x3F) == 0 && isCancelled()) throw RetouchCancelled()
            src.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val p = row[x]
                val fr = ((p shr 16) and 0xFF) * scale
                val fg = ((p shr 8) and 0xFF) * scale
                val fb = (p and 0xFF) * scale
                val r0 = fr.toInt().coerceAtMost(maxIdx - 1)
                val g0 = fg.toInt().coerceAtMost(maxIdx - 1)
                val b0 = fb.toInt().coerceAtMost(maxIdx - 1)
                val dr = fr - r0
                val dg = fg - g0
                val db = fb - b0
                var rr = 0f
                var gg = 0f
                var bb = 0f
                for (i in 0..1) {
                    val wr = if (i == 0) 1f - dr else dr
                    for (j in 0..1) {
                        val wg = wr * (if (j == 0) 1f - dg else dg)
                        val base = (((r0 + i) * size + (g0 + j)) * size + b0) * 3
                        val w0 = wg * (1f - db)
                        val w1 = wg * db
                        rr += lut[base] * w0 + lut[base + 3] * w1
                        gg += lut[base + 1] * w0 + lut[base + 4] * w1
                        bb += lut[base + 2] * w0 + lut[base + 5] * w1
                    }
                }
                row[x] = (p and 0xFF000000.toInt()) or
                    ((rr.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 16) or
                    ((gg.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 8) or
                    (bb.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            }
            out.setPixels(row, 0, w, 0, y, w, 1)
        }
        return out
    }

    /** 去掉结构标签与 retouch token，只留可读分析文本。 */
    fun cleanAnalysis(raw: String): String {
        var text = raw
            .replace(Regex("""<problem_[a-z]+_(start|end)>"""), "")
            .replace(Regex("""<plan_[a-z]+_(start|end)>"""), "")
            .replace(Regex("""<retouch_[^>]*>"""), "")
            .replace("<|im_end|>", "")
        val idx = text.indexOf("Retouch Tokens")
        if (idx >= 0) text = text.substring(0, idx)
        return text.replace(Regex("""[ \t]+\n"""), "\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
    }
}
