package com.lanchong.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 模型调度规格测试：对应规格清单「模型调度」节登记表划分。 */
class ModelResidencyTest {

    private fun granted(d: ModelResidency.Decision): ModelResidency.Token {
        assertTrue(d is ModelResidency.Decision.Granted)
        return (d as ModelResidency.Decision.Granted).token
    }

    @Test fun `空表申请应批准并登记驻留`() {
        val r = ModelResidency(100)
        granted(r.acquire("llm", 80))
        assertEquals("llm", r.residentModel())
        assertEquals(80, r.residentUnits())
        assertFalse(r.isIdle())
    }

    @Test fun `已有驻留时第二个模型申请应被拒`() {
        val r = ModelResidency(100)
        granted(r.acquire("llm", 80))
        assertTrue(r.acquire("opus", 30) is ModelResidency.Decision.Denied)
        assertEquals("llm", r.residentModel())
    }

    @Test fun `同模型重复申请也应被拒不双驻留`() {
        val r = ModelResidency(100)
        granted(r.acquire("llm", 80))
        assertTrue(r.acquire("llm", 80) is ModelResidency.Decision.Denied)
    }

    @Test fun `释放后再申请应批准`() {
        val r = ModelResidency(100)
        val t = granted(r.acquire("llm", 80))
        assertTrue(r.release(t))
        assertTrue(r.isIdle())
        granted(r.acquire("opus", 30))
        assertEquals("opus", r.residentModel())
    }

    @Test fun `陈旧token释放不应误清当前驻留`() {
        val r = ModelResidency(100)
        val stale = granted(r.acquire("llm", 80))
        assertTrue(r.release(stale))
        granted(r.acquire("opus", 30))
        assertFalse(r.release(stale)) // 上一代次 token
        assertEquals("opus", r.residentModel())
    }

    @Test fun `伪造token释放应无效`() {
        val r = ModelResidency(100)
        granted(r.acquire("llm", 80))
        assertFalse(r.release(ModelResidency.Token("llm", 9999)))
        assertEquals("llm", r.residentModel())
    }

    @Test fun `占用超预算应被拒且不登记`() {
        val r = ModelResidency(100)
        assertTrue(r.acquire("huge", 101) is ModelResidency.Decision.Denied)
        assertTrue(r.isIdle())
        assertNull(r.residentModel())
    }

    @Test fun `占用恰等于预算应批准`() {
        val r = ModelResidency(100)
        granted(r.acquire("full", 100))
        assertEquals(100, r.residentUnits())
    }

    @Test fun `负占用声明是垃圾输入应被拒`() {
        val r = ModelResidency(100)
        assertTrue(r.acquire("bad", -1) is ModelResidency.Decision.Denied)
        assertTrue(r.isIdle())
    }

    @Test fun `预算求和两个大阶段叠加应超预算`() {
        // 全局表相对占用：任意两大阶段之和 > 预算，与互斥互为双保险
        assertTrue(ModelResidencyRegistry.UNITS_CROP +
            ModelResidencyRegistry.UNITS_OPUS > ModelResidencyRegistry.BUDGET_UNITS)
        assertTrue(ModelResidencyRegistry.UNITS_LLM +
            ModelResidencyRegistry.UNITS_VISION > ModelResidencyRegistry.BUDGET_UNITS)
    }

    @Test fun `withResidency异常时也应释放登记`() {
        var denied: String? = null
        try {
            ModelResidencyRegistry.withResidency("test-model", 10, { denied = it }) {
                throw RuntimeException("boom")
            }
        } catch (e: RuntimeException) {
            // 预期
        }
        assertNull(denied)
        assertTrue(ModelResidencyRegistry.residency.isIdle())
    }

    @Test fun `withResidency被拒时只回调不阻断执行`() {
        val r = ModelResidencyRegistry.residency
        val held = granted(r.acquire("holder", 90))
        try {
            var ran = false
            var deniedReason: String? = null
            ModelResidencyRegistry.withResidency("other", 30, { deniedReason = it }) {
                ran = true
            }
            assertTrue(ran)
            assertTrue(deniedReason != null)
        } finally {
            r.release(held)
        }
    }
}
