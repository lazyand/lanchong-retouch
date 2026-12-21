package com.lanchong.app.engine

import com.lanchong.app.engine.ErrorPolicy.ErrorKind
import com.lanchong.app.engine.ErrorPolicy.ExitAction
import com.lanchong.app.engine.ErrorPolicy.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 错误状态规格测试：classify 全表与 present 出口动作。 */
class ErrorPolicyTest {

    @Test fun `OOM异常类名应分类为内存不足`() {
        assertEquals(ErrorKind.OutOfMemory, ErrorPolicy.classify(
            Stage.Render, "java.lang.OutOfMemoryError", "Failed to allocate"))
        assertEquals(ErrorKind.OutOfMemory, ErrorPolicy.classify(
            Stage.Preview, null, "out of memory"))
    }

    @Test fun `取消应分类为Cancelled不是错误`() {
        assertEquals(ErrorKind.Cancelled, ErrorPolicy.classify(
            Stage.Analysis, "com.lanchong.app.engine.RetouchCancelled", "cancelled"))
    }

    @Test fun `权重缺失文案应分类为缺失`() {
        assertEquals(ErrorKind.WeightsMissing, ErrorPolicy.classify(
            Stage.Vision, null, "权重不完整，缺少：vision.mnn"))
        assertEquals(ErrorKind.WeightsMissing, ErrorPolicy.classify(
            Stage.Analysis, null, "No such file or directory"))
    }

    @Test fun `native加载失败应分类为权重损坏与缺失区分`() {
        assertEquals(ErrorKind.WeightsCorrupt, ErrorPolicy.classify(
            Stage.Vision, null, "MNN load failed: invalid model"))
        assertEquals(ErrorKind.WeightsCorrupt, ErrorPolicy.classify(
            Stage.Translate, null, "failed to load onnx session"))
        assertEquals(ErrorKind.WeightsCorrupt, ErrorPolicy.classify(
            Stage.Head, null, "权重损坏"))
    }

    @Test fun `模型阶段未知native报错应归ModelFailed不误导删包`() =
        assertEquals(ErrorKind.ModelFailed, ErrorPolicy.classify(
            Stage.Render, null, "decoder exploded mysteriously"))

    @Test fun `未完整输出调色token应归ModelFailed`() =
        assertEquals(ErrorKind.ModelFailed, ErrorPolicy.classify(
            Stage.Analysis, null, "模型未完整输出调色 token（light=true）"))

    @Test fun `ModelFailed出口应是重试不是删包`() {
        val p = ErrorPolicy.present(ErrorKind.ModelFailed)
        assertEquals(ExitAction.Retry, p.action)
        assertTrue(!p.message.contains("删除"))
    }

    @Test fun `解码与预览阶段失败应分类为解码失败`() {
        assertEquals(ErrorKind.DecodeFailed, ErrorPolicy.classify(
            Stage.Decode, "java.lang.IllegalArgumentException", null))
        assertEquals(ErrorKind.DecodeFailed, ErrorPolicy.classify(
            Stage.Preview, null, null))
    }

    @Test fun `下载网络异常应分类为网络`() {
        assertEquals(ErrorKind.Network, ErrorPolicy.classify(
            Stage.Download, "java.net.UnknownHostException", "Unable to resolve host"))
        assertEquals(ErrorKind.Network, ErrorPolicy.classify(
            Stage.Download, "java.net.SocketTimeoutException", "timeout"))
    }

    @Test fun `保存IO异常与空间不足应分类为存储`() {
        assertEquals(ErrorKind.Storage, ErrorPolicy.classify(
            Stage.Save, "java.io.IOException", "No space left on device"))
        assertEquals(ErrorKind.Storage, ErrorPolicy.classify(
            Stage.Save, "java.io.IOException", null))
    }

    @Test fun `无信息未知失败应分类为Unknown`() =
        assertEquals(ErrorKind.Unknown, ErrorPolicy.classify(Stage.Save, null, null))

    // ---- present 出口 ----
    @Test fun `权重损坏文案应提示删除重下`() {
        val p = ErrorPolicy.present(ErrorKind.WeightsCorrupt, "load failed")
        assertEquals(ExitAction.DeleteAndRedownload, p.action)
        assertTrue(p.message.contains("删除"))
        assertTrue(p.message.contains("重新下载"))
    }

    @Test fun `权重缺失文案应引导去设置导入`() {
        val p = ErrorPolicy.present(ErrorKind.WeightsMissing)
        assertEquals(ExitAction.OpenSettings, p.action)
        assertTrue(p.message.contains("设置"))
    }

    @Test fun `OOM文案应给重试出口且说清内存`() {
        val p = ErrorPolicy.present(ErrorKind.OutOfMemory)
        assertEquals(ExitAction.Retry, p.action)
        assertTrue(p.message.contains("内存不足"))
    }

    @Test fun `解码失败出口应是换一张照片`() =
        assertEquals(ExitAction.RepickPhoto,
            ErrorPolicy.present(ErrorKind.DecodeFailed).action)

    @Test fun `native原文只作详情不作主文案`() {
        val p = ErrorPolicy.present(Stage.Vision, null, "MNN load failed xyz")
        assertTrue(!p.message.contains("MNN"))
        assertEquals("MNN load failed xyz", p.detail)
        val text = ErrorPolicy.displayText(p)
        assertTrue(text.contains("详情：MNN load failed xyz"))
        assertTrue(text.indexOf("详情") > 0)
    }

    @Test fun `无详情时展示文本就是主文案`() {
        val p = ErrorPolicy.present(ErrorKind.Unknown, "  ")
        assertEquals(p.message, ErrorPolicy.displayText(p))
    }

    @Test fun `每种错误都有中文文案和出口`() {
        for (kind in ErrorKind.values()) {
            val p = ErrorPolicy.present(kind)
            assertTrue(p.message.isNotBlank())
            assertTrue(p.message.any { it in '一'..'鿿' })
        }
    }
}
