package com.lanchong.app.service

import com.lanchong.app.service.TaskStateMachine.Event
import com.lanchong.app.service.TaskStateMachine.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 后台保活任务状态机规格测试：合法/非法迁移全表。 */
class TaskStateMachineTest {

    @Test fun `Idle启动应进入Running`() =
        assertEquals(State.Running, TaskStateMachine.transition(State.Idle, Event.Start))

    @Test fun `Running完成应进入Done`() =
        assertEquals(State.Done, TaskStateMachine.transition(State.Running, Event.Complete))

    @Test fun `Running失败应进入Failed`() =
        assertEquals(State.Failed, TaskStateMachine.transition(State.Running, Event.Fail))

    @Test fun `Running请求取消应进入Cancelling`() =
        assertEquals(State.Cancelling,
            TaskStateMachine.transition(State.Running, Event.CancelRequest))

    @Test fun `Cancelling确认取消应进入Cancelled`() =
        assertEquals(State.Cancelled,
            TaskStateMachine.transition(State.Cancelling, Event.CancelConfirmed))

    @Test fun `取消竞态下Cancelling完成应以实际结局Done为准`() =
        assertEquals(State.Done,
            TaskStateMachine.transition(State.Cancelling, Event.Complete))

    @Test fun `终态Reset应回Idle且可直接Start再跑`() {
        for (s in listOf(State.Done, State.Failed, State.Cancelled)) {
            assertEquals(State.Idle, TaskStateMachine.transition(s, Event.Reset))
            assertEquals(State.Running, TaskStateMachine.transition(s, Event.Start))
        }
    }

    @Test fun `Idle直接完成或取消是非法迁移`() {
        assertNull(TaskStateMachine.transition(State.Idle, Event.Complete))
        assertNull(TaskStateMachine.transition(State.Idle, Event.CancelRequest))
        assertNull(TaskStateMachine.transition(State.Idle, Event.Fail))
    }

    @Test fun `Running重复Start是非法迁移防双任务`() =
        assertNull(TaskStateMachine.transition(State.Running, Event.Start))

    @Test fun `Cancelling重复请求取消是非法迁移`() =
        assertNull(TaskStateMachine.transition(State.Cancelling, Event.CancelRequest))

    @Test fun `终态再取消或完成是非法迁移`() {
        for (s in listOf(State.Done, State.Failed, State.Cancelled)) {
            assertNull(TaskStateMachine.transition(s, Event.CancelRequest))
            assertNull(TaskStateMachine.transition(s, Event.Complete))
        }
    }

    @Test fun `终态与活跃态判定应正确`() {
        assertTrue(TaskStateMachine.isTerminal(State.Done))
        assertTrue(TaskStateMachine.isTerminal(State.Cancelled))
        assertFalse(TaskStateMachine.isTerminal(State.Running))
        assertTrue(TaskStateMachine.isActive(State.Cancelling))
        assertFalse(TaskStateMachine.isActive(State.Idle))
    }

    @Test fun `只有Running可请求取消`() {
        assertTrue(TaskStateMachine.canCancel(State.Running))
        assertFalse(TaskStateMachine.canCancel(State.Cancelling))
        assertFalse(TaskStateMachine.canCancel(State.Idle))
        assertFalse(TaskStateMachine.canCancel(State.Done))
    }

    @Test fun `完整生命周期启动取消确认重置应走通`() {
        var s = State.Idle
        s = TaskStateMachine.transition(s, Event.Start)!!
        s = TaskStateMachine.transition(s, Event.CancelRequest)!!
        s = TaskStateMachine.transition(s, Event.CancelConfirmed)!!
        s = TaskStateMachine.transition(s, Event.Reset)!!
        assertEquals(State.Idle, s)
    }
    // ---- 接入层 holder（审查 P1-1）：闭包捕获 holder 不捕获旧值 ----
    @Test fun `holder协程收尾迁移应读最新状态不被陈旧闭包误拒`() {
        val holder = TaskStateHolder()
        val captured = holder // 模拟协程启动时捕获的引用
        assertTrue(holder.apply(Event.Start))
        // finally 里用启动时捕获的引用发 Complete：旧实现捕获 Idle 值会被误拒
        assertTrue(captured.apply(Event.Complete))
        assertEquals(State.Done, holder.state)
    }

    @Test fun `holder完成后再启动再取消应走通`() {
        val holder = TaskStateHolder()
        assertTrue(holder.apply(Event.Start))
        assertTrue(holder.apply(Event.Complete))
        assertTrue(holder.apply(Event.Start))
        assertTrue(holder.apply(Event.CancelRequest))
        assertTrue(holder.apply(Event.CancelConfirmed))
        assertEquals(State.Cancelled, holder.state)
    }

    @Test fun `holder非法迁移应拒绝且不改状态`() {
        val holder = TaskStateHolder()
        assertFalse(holder.apply(Event.Complete))
        assertEquals(State.Idle, holder.state)
    }
}

/** FGS 引用计数规格测试（审查 P2-1）：token 配对释放。 */
class FgsRefCounterTest {

    @Test fun `最后一个token释放才应停服务`() {
        val counter = FgsRefCounter()
        val a = counter.acquire()
        val b = counter.acquire()
        assertFalse(counter.release(a))
        assertEquals(1, counter.activeCount())
        assertTrue(counter.release(b))
        assertEquals(0, counter.activeCount())
    }

    @Test fun `重复释放同一token不得减他人计数`() {
        val counter = FgsRefCounter()
        val a = counter.acquire()
        val b = counter.acquire()
        assertFalse(counter.release(a))
        assertFalse(counter.release(a))
        assertEquals(1, counter.activeCount())
        assertTrue(counter.release(b))
    }

    @Test fun `未知token释放应忽略不归零`() {
        val counter = FgsRefCounter()
        counter.acquire()
        assertFalse(counter.release(9999))
        assertEquals(1, counter.activeCount())
    }
}
