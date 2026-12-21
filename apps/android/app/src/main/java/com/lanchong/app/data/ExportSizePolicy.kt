package com.lanchong.app.data

import kotlin.math.roundToInt

/**
 * 导出尺寸纯逻辑（规格清单「导出尺寸」节的唯一实现）。
 *
 * 全仓三处缩放（普通解码 smoothScaleDown / RAW 显影 / 流水线原图保留）
 * 共用本对象，不许各自取整：历史上截断与四舍五入并存，16385 长边
 * 短边差 1px、16707 长边被截成 16383。
 *
 * 规则：maxDim<=0 不缩放；长边不超限原样返回（capped=false）；
 * 超限时长边恰为 maxDim，短边按比例四舍五入（半进位）且至少 1px，
 * capped=true 供上层告知用户（不静默缩小）。
 * 宽高<=0 的垃圾输入原样返回不崩溃，拦截无图是调用方的事。
 */
object ExportSizePolicy {

    data class Size(val width: Int, val height: Int, val capped: Boolean)

    fun cappedSize(width: Int, height: Int, maxDim: Int): Size {
        if (width <= 0 || height <= 0) return Size(width, height, capped = false)
        val longEdge = maxOf(width, height)
        if (maxDim <= 0 || longEdge <= maxDim) return Size(width, height, capped = false)
        // 长边直接钉死 maxDim（不用浮点乘法，避免 16707*16384/16707 截成 16383）；
        // 短边用 Double 比例四舍五入，像素量级远小于 2^53 精度无忧。
        return if (width >= height) {
            Size(maxDim, scaledShort(height, longEdge, maxDim), capped = true)
        } else {
            Size(scaledShort(width, longEdge, maxDim), maxDim, capped = true)
        }
    }

    private fun scaledShort(short: Int, longEdge: Int, maxDim: Int): Int =
        (short.toDouble() * maxDim / longEdge).roundToInt().coerceIn(1, maxDim)

    /**
     * 预览解码的 2 的幂次采样率：取最大 sample 使长边/(sample*2) 仍 >= maxDim，
     * 之后再平滑缩到 maxDim（避免 8191 全尺寸、8192 突然减半的悬崖）。
     * 垃圾输入（宽高<=0 或 maxDim<=0）返回 1 不采样。
     */
    fun sampleSize(width: Int, height: Int, maxDim: Int): Int {
        if (width <= 0 || height <= 0 || maxDim <= 0) return 1
        val longEdge = maxOf(width, height)
        var sample = 1
        // 用除法比较防 sample*2 溢出；长边为 Int 上限时也安全
        while (longEdge / sample / 2 >= maxDim) sample *= 2
        return sample
    }

    /** EXIF 旋转后的尺寸：90/270 度宽高互换，其余不变；角度按 360 取模（含负角）。 */
    fun orientedSize(width: Int, height: Int, rotationDeg: Int): Size {
        val normalized = ((rotationDeg % 360) + 360) % 360
        return if (normalized == 90 || normalized == 270) {
            Size(height, width, capped = false)
        } else {
            Size(width, height, capped = false)
        }
    }

    /** 任一 alpha<255 即含透明像素（254 算透明、255 不算）；空数组为 false。 */
    fun hasTransparentAlpha(alphas: IntArray): Boolean = alphas.any { it < 0xFF }

    /** ARGB 像素行版本：取高 8 位 alpha 后同上判定。 */
    fun hasTransparentArgb(pixels: IntArray): Boolean =
        pixels.any { (it ushr 24) < 0xFF }
}
