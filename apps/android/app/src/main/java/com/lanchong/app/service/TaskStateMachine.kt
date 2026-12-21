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
