package com.lanchong.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 看图三态：未调色预览无对比，已调色（完成/缓存）才有对比 */
class ViewFlowPolicyTest {
    @Test fun `未调色图即使有旧结果也无分割线对比`() {
        assertFalse(ViewFlowPolicy.canCompare(0, hasResult = true))
        assertFalse(ViewFlowPolicy.showResult(0))
    }

    @Test fun `已调色图有分割线对比`() {
        assertTrue(ViewFlowPolicy.canCompare(1, hasResult = true))
        assertTrue(ViewFlowPolicy.showResult(1))
    }

    @Test fun `无结果时已调色态也不开对比`() {
        assertFalse(ViewFlowPolicy.canCompare(1, hasResult = false))
    }

    @Test fun `不在沉浸时无对比入口`() {
        assertFalse(ViewFlowPolicy.canCompare(null, hasResult = true))
        assertFalse(ViewFlowPolicy.showResult(null))
    }

    @Test fun `调色完成默认落分析结果页开开关才进对比线`() {
        assertFalse(ViewFlowPolicy.finishOpensCompare(compareOnFinish = false))
        assertTrue(ViewFlowPolicy.finishOpensCompare(compareOnFinish = true))
    }

    @Test fun `缓存预览落点是调色结果界面不是分割线`() {
        assertTrue(ViewFlowPolicy.cacheOpensResultScreen())
    }

    @Test fun `调色进行中不可发起新任务`() {
        assertFalse(ViewFlowPolicy.canStartRetouch(retouchRunning = true))
        assertTrue(ViewFlowPolicy.canStartRetouch(retouchRunning = false))
    }

    @Test fun `任务结束时不在任务页则暂存不抢屏`() {
        assertTrue(
            ViewFlowPolicy.taskEndDestination(watchingTask = true) ==
                ViewFlowPolicy.TaskEndDestination.ApplyNow
        )
        assertTrue(
            ViewFlowPolicy.taskEndDestination(watchingTask = false) ==
                ViewFlowPolicy.TaskEndDestination.HoldPending
        )
    }
}
