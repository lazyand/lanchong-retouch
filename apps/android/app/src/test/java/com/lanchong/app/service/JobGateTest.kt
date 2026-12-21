package com.lanchong.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 统一 job 互斥门规格测试（审计 P1-2）：调色与权重变更共用一把门。 */
class JobGateTest {

    @Test fun `空门申请应批准并记持有者`() {
        val gate = JobGate()
        assertTrue(gate.tryAcquire("调色"))
        assertEquals("调色", gate.currentHolder())
    }

    @Test fun `调色进行中下载导入删除应被拒`() {
        val gate = JobGate()
        assertTrue(gate.tryAcquire("调色"))
        assertFalse(gate.tryAcquire("下载调色包"))
        assertFalse(gate.tryAcquire("导入权重"))
        assertFalse(gate.tryAcquire("删除权重"))
        assertEquals("调色", gate.currentHolder())
    }

    @Test fun `下载进行中调色应被拒防混版`() {
        val gate = JobGate()
        assertTrue(gate.tryAcquire("下载构图包"))
        assertFalse(gate.tryAcquire("调色"))
    }

    @Test fun `非持有者释放不得误放他人的门`() {
        val gate = JobGate()
        assertTrue(gate.tryAcquire("调色"))
        assertFalse(gate.release("导入权重"))
        assertEquals("调色", gate.currentHolder())
        assertTrue(gate.release("调色"))
        assertNull(gate.currentHolder())
        // 重复释放无害，随后可再申请
        assertFalse(gate.release("调色"))
        assertTrue(gate.tryAcquire("导入权重"))
    }
}
