package com.lanchong.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 导出尺寸规格测试：每条对应规格清单「导出尺寸」节一条保证。 */
class ExportSizePolicyTest {

    // ---- 合法 ----
    @Test fun `长边8191不超上限应全尺寸保留`() {
        val s = ExportSizePolicy.cappedSize(8191, 5461, 16384)
        assertEquals(8191, s.width); assertEquals(5461, s.height); assertFalse(s.capped)
    }

    @Test fun `长边8192不应减半应全尺寸保留`() {
        // 历史悬崖：8192 曾突然减半
        val s = ExportSizePolicy.cappedSize(8192, 5461, 16384)
        assertEquals(8192, s.width); assertFalse(s.capped)
    }

    @Test fun `长边恰为16384应原样保留且不标capped`() {
        val s = ExportSizePolicy.cappedSize(16384, 10923, 16384)
        assertEquals(16384, s.width); assertEquals(10923, s.height); assertFalse(s.capped)
    }

    @Test fun `竖图超限应高钉死上限宽四舍五入`() {
        val s = ExportSizePolicy.cappedSize(10000, 20000, 16384)
        assertEquals(16384, s.height); assertEquals(8192, s.width); assertTrue(s.capped)
    }

    @Test fun `正方形超限两边都应为上限`() {
        val s = ExportSizePolicy.cappedSize(20000, 20000, 16384)
        assertEquals(16384, s.width); assertEquals(16384, s.height)
    }

    // ---- 边界/历史 ----
    @Test fun `长边16385只超1px应缩到16384且短边四舍五入`() {
        val s = ExportSizePolicy.cappedSize(16385, 10000, 16384)
        assertEquals(16384, s.width)
        assertEquals(9999, s.height) // 10000*16384/16385=9999.39→9999
        assertTrue(s.capped)
    }

    @Test fun `长边16707不应被截成16383`() {
        // 历史 bug：浮点乘法截断 16707*(16384/16707)=16383.99→16383
        val s = ExportSizePolicy.cappedSize(16707, 11138, 16384)
        assertEquals(16384, s.width); assertTrue(s.capped)
    }

    @Test fun `长边32768应恰缩一半`() {
        val s = ExportSizePolicy.cappedSize(32768, 16384, 16384)
        assertEquals(16384, s.width); assertEquals(8192, s.height)
    }

    @Test fun `短边半像素应进位四舍五入`() {
        // 20000x10001 → 短边 10001*16384/20000=8192.82→8193（截断会给 8192）
        val s = ExportSizePolicy.cappedSize(20000, 10001, 16384)
        assertEquals(8193, s.height)
    }

    @Test fun `极端细长图短边应保底1px不归零`() {
        val s = ExportSizePolicy.cappedSize(100000, 3, 16384)
        assertEquals(16384, s.width); assertEquals(1, s.height)
    }

    @Test fun `预览上限1600超限应等比缩小`() {
        val s = ExportSizePolicy.cappedSize(6000, 4000, 1600)
        assertEquals(1600, s.width); assertEquals(1067, s.height); assertTrue(s.capped)
    }

    // ---- 垃圾输入 ----
    @Test fun `宽高为0或负应原样返回不崩溃`() {
        assertEquals(0, ExportSizePolicy.cappedSize(0, 100, 16384).width)
        assertFalse(ExportSizePolicy.cappedSize(-5, -5, 16384).capped)
    }

    @Test fun `maxDim为0或负表示不缩放`() {
        assertFalse(ExportSizePolicy.cappedSize(99999, 99999, 0).capped)
        assertEquals(99999, ExportSizePolicy.cappedSize(99999, 10, -1).width)
    }

    // ---- sampleSize ----
    @Test fun `采样率应取长边除以两倍仍达上限的最大幂次`() {
        assertEquals(1, ExportSizePolicy.sampleSize(1600, 1200, 1600))
        assertEquals(4, ExportSizePolicy.sampleSize(6400, 4800, 1600)) // 恰解到 1600
        assertEquals(8, ExportSizePolicy.sampleSize(12800, 9600, 1600))
    }

    @Test fun `采样率垃圾输入应返回1`() {
        assertEquals(1, ExportSizePolicy.sampleSize(0, 0, 1600))
        assertEquals(1, ExportSizePolicy.sampleSize(6000, 4000, 0))
    }

    // ---- orientedSize ----
    @Test fun `旋转90和270度应宽高互换`() {
        assertEquals(4000, ExportSizePolicy.orientedSize(6000, 4000, 90).width)
        assertEquals(6000, ExportSizePolicy.orientedSize(6000, 4000, 270).height)
    }

    @Test fun `旋转0和180度尺寸不变且负角按360取模`() {
        assertEquals(6000, ExportSizePolicy.orientedSize(6000, 4000, 180).width)
        assertEquals(4000, ExportSizePolicy.orientedSize(6000, 4000, -90).width)
        assertEquals(6000, ExportSizePolicy.orientedSize(6000, 4000, 360).width)
    }

    // ---- 透明判定 ----
    @Test fun `alpha254算透明255不算`() {
        assertTrue(ExportSizePolicy.hasTransparentAlpha(intArrayOf(255, 254)))
        assertFalse(ExportSizePolicy.hasTransparentAlpha(intArrayOf(255, 255)))
        assertFalse(ExportSizePolicy.hasTransparentAlpha(intArrayOf()))
    }

    @Test fun `ARGB像素alpha通道判定应一致`() {
        assertTrue(ExportSizePolicy.hasTransparentArgb(intArrayOf(0xFE112233.toInt())))
        assertFalse(ExportSizePolicy.hasTransparentArgb(intArrayOf(0xFF112233.toInt())))
    }
}
