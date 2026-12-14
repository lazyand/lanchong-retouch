package com.lanchong.app.engine

import android.content.Context
import android.graphics.Bitmap
import com.lanchong.app.data.ModelStore
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * FrameLite 智能构图编排（v1.9）：降采样喂图 -> JNI（mtmd 双 GGUF）->
 * 解析 {"crop":[x1,y1,x2,y2]} 归一化坐标 -> 校验 -> 裁剪 Bitmap。
 * 任何失败都不抛异常（取消除外，由调用方查 isCancelled），返回带
 * [Outcome.note] 降级原因的结果，流水线据此不裁继续调色。
 */
object FrameLiteCrop {

    /** 喂图长边上限（mtmd 内部再按 64–576 图像 token 预算缩放）。 */
    private const val FEED_MAX_DIM = 1024

    /** 框边长下限（归一化）：小于此视为退化框，不裁。 */
    private const val MIN_SIDE = 0.05f

    /** 面积比 >= 此值视为「不用裁」（全图框），不实际裁剪。 */
    private const val FULL_FRAME_RATIO = 0.995f

    data class Outcome(
        /** 裁剪后 Bitmap；null 表示本次未裁剪（降级或全图框）。 */
        val cropped: Bitmap?,
        /** 归一化框 [x1,y1,x2,y2]；未得到有效框时为 null。 */
        val box: FloatArray?,
        /** 框面积占原图比例 [0,1]；无有效框时为 null。 */
        val areaRatio: Float?,
        /** 降级/说明原因（结果页标注用）；实际裁剪成功时为 null。 */
        val note: String?
    )

    /**
     * 对 [src]（EXIF 校正后的渲染图）跑智能构图。阻塞调用，须在后台线程。
     * 模型未导入、推理失败、输出无效、框退化、全图框一律降级返回，
     * [Outcome.cropped] 为 null 且 note 说明原因；只有成功裁剪才非空。
     */
    fun crop(context: Context, src: Bitmap, isCancelled: () -> Boolean): Outcome {
        val llm = ModelStore.frameliteLlmFile(context)
        val mmproj = ModelStore.frameliteMmprojFile(context)
        if (llm == null || mmproj == null) {
            return Outcome(null, null, null, "构图模型未导入，本次未裁剪，可到设置导入")
        }
        val feed = downscale(src, FEED_MAX_DIM)
        val feedW = feed.width
        val feedH = feed.height
        val rgb = toRgbBytes(feed)
        if (feed !== src) feed.recycle()
        var error: String? = null
        val text = try {
            NativeEngine.frameliteCrop(
                llm.absolutePath, mmproj.absolutePath, rgb, feedW, feedH,
                object : NativeEngine.Callback {
                    override fun onPiece(piece: String) = Unit
                    override fun isCancelled(): Boolean = isCancelled()
                    override fun onError(message: String) {
                        error = message
                    }
                }
            )
        } catch (t: Throwable) {
            error = t.message ?: t.javaClass.simpleName
            null
        }
        if (text == null) {
            // 取消时 note 不会被展示（流水线随即抛 RetouchCancelled）
            return Outcome(
                null, null, null,
                "智能构图失败，本次未裁剪" +
                    (error?.takeIf { it.isNotBlank() && it != "cancelled" }
                        ?.let { "（$it）" } ?: "")
            )
        }
        val box = parseBox(text)
            ?: return Outcome(null, null, null, "智能构图失败，本次未裁剪（模型输出无法解析：${text.take(60)}）")
        val areaRatio = (box[2] - box[0]) * (box[3] - box[1])
        if (areaRatio >= FULL_FRAME_RATIO) {
            return Outcome(null, box, areaRatio, "智能构图：原图构图已完整，未裁剪")
        }
        val left = (box[0] * src.width).roundToInt().coerceIn(0, src.width - 1)
        val top = (box[1] * src.height).roundToInt().coerceIn(0, src.height - 1)
        val right = (box[2] * src.width).roundToInt().coerceIn(left + 1, src.width)
        val bottom = (box[3] * src.height).roundToInt().coerceIn(top + 1, src.height)
        val cropped = try {
            Bitmap.createBitmap(src, left, top, right - left, bottom - top)
        } catch (t: Throwable) {
            return Outcome(null, box, areaRatio, "智能构图失败，本次未裁剪（裁剪执行失败）")
        }
        return Outcome(cropped, box, areaRatio, null)
    }

    // 降采样后的宽高（与 downscale 同一计算，避免回收后读 feed 尺寸）
    private fun feedScale(src: Bitmap): Float =
        min(1f, FEED_MAX_DIM.toFloat() / max(src.width, src.height))

    private fun feedWidth(src: Bitmap): Int =
        max(1, (src.width * feedScale(src)).roundToInt())

    private fun feedHeight(src: Bitmap): Int =
        max(1, (src.height * feedScale(src)).roundToInt())

    private fun downscale(src: Bitmap, maxDim: Int): Bitmap {
        val longSide = max(src.width, src.height)
        if (longSide <= maxDim) return src
        return Bitmap.createScaledBitmap(src, feedWidth(src), feedHeight(src), true)
    }

    /** ARGB Bitmap -> RGBRGB… 字节（mtmd bitmap 输入格式）。 */
    private fun toRgbBytes(bmp: Bitmap): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = ByteArray(w * h * 3)
        var j = 0
        for (p in pixels) {
            out[j++] = ((p shr 16) and 0xFF).toByte()
            out[j++] = ((p shr 8) and 0xFF).toByte()
            out[j++] = (p and 0xFF).toByte()
        }
        return out
    }

    /**
     * 容错解析四元坐标：提取文本中首个含 4 个数的数组（优先 "crop" 后的），
     * 钳制到 [0,1] 后校验 x2>x1、y2>y1、边长 >= [MIN_SIDE]。
     * 坐标若像 0–1000 整数刻度（任一值 >1.5 且 <=1000）则按 /1000 归一化。
     * 无效返回 null。
     */
    internal fun parseBox(text: String): FloatArray? {
        val number = """-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?"""
        val arrayRegex = Regex("""\[\s*($number)\s*,\s*($number)\s*,\s*($number)\s*,\s*($number)\s*]""")
        val cropIdx = text.indexOf("crop")
        val match = (if (cropIdx >= 0) arrayRegex.find(text, cropIdx) else null)
            ?: arrayRegex.find(text)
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
