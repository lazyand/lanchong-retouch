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
}
