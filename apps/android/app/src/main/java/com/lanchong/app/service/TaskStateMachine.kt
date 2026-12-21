package com.lanchong.app.service

/**
 * 任务状态迁移纯逻辑（规格清单「后台保活」节）。
 *
 * 合法迁移：Idle-Start→Running；Running-CancelRequest→Cancelling；
 * Running-Complete→Done / -Fail→Failed；Cancelling-CancelConfirmed→Cancelled，
 * 取消竞态下 Cancelling 也可 Complete→Done / Fail→Failed（以实际结局为准）；
 * 终态（Done/Failed/Cancelled）-Reset→Idle 或 -Start→Running（直接再跑）。
 * 其余一律非法，transition 返回 null 且调用方不改状态。
 */
object TaskStateMachine {

    enum class State { Idle, Running, Cancelling, Done, Failed, Cancelled }

    enum class Event { Start, CancelRequest, Complete, Fail, CancelConfirmed, Reset }

    fun transition(state: State, event: Event): State? = when (state) {
        State.Idle -> when (event) {
            Event.Start -> State.Running
            Event.Reset -> State.Idle
            else -> null
        }
        State.Running -> when (event) {
            Event.CancelRequest -> State.Cancelling
            Event.Complete -> State.Done
            Event.Fail -> State.Failed
            else -> null
        }
        State.Cancelling -> when (event) {
            Event.CancelConfirmed -> State.Cancelled
            Event.Complete -> State.Done
            Event.Fail -> State.Failed
            else -> null
        }
        State.Done, State.Failed, State.Cancelled -> when (event) {
            Event.Reset -> State.Idle
            Event.Start -> State.Running
            else -> null
        }
    }

    fun isTerminal(state: State): Boolean =
        state == State.Done || state == State.Failed || state == State.Cancelled

    fun isActive(state: State): Boolean =
        state == State.Running || state == State.Cancelling

    /** 只有 Running 可请求取消；Cancelling 重复点取消是非法迁移（忽略）。 */
    fun canCancel(state: State): Boolean = state == State.Running
}

/**
 * 任务状态 holder（规格「后台保活」接入层）：状态只存一份在 holder 里，
 * 协程闭包捕获 holder 本身而非某一刻的 State 值，finally 里的
 * Complete/Fail/CancelConfirmed 读到的永远是最新状态，不会被陈旧闭包
 * 误拒（审查 P1-1：旧实现捕获组合时刻的 taskState 值，迁移静默失效）。
 * apply 同步化：主线程事件与协程收尾事件串行判定。
 */
class TaskStateHolder(initial: TaskStateMachine.State = TaskStateMachine.State.Idle) {

    @Volatile
    var state: TaskStateMachine.State = initial
        private set

    /** 合法迁移才改状态并返回 true；非法迁移不改状态返回 false。 */
    @Synchronized
    fun apply(event: TaskStateMachine.Event): Boolean {
        val next = TaskStateMachine.transition(state, event) ?: return false
        state = next
        return true
    }
}
