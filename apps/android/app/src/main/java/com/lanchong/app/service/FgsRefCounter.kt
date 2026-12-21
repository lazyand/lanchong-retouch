package com.lanchong.app.service

/**
 * FGS 引用计数纯逻辑（规格「后台保活」，审查 P2-1）：start 成功才发
 * token 并计数，stop 必须凭同一 token 释放——启动失败者的 stop、
 * 重复 stop、伪造 token 都不得减掉他人计数。全部同步化，
 * 最后一个 token 释放才返回 true（调用方据此真正停服务）。
 */
class FgsRefCounter {
    private var nextToken = 0
    private val active = mutableSetOf<Int>()

    @Synchronized
    fun acquire(): Int {
        val token = ++nextToken
        active += token
        return token
    }

    /** 释放 token；返回 true 表示计数归零、应停服务。未知 token 返回 false 且不改计数。 */
    @Synchronized
    fun release(token: Int): Boolean {
        if (!active.remove(token)) return false
        return active.isEmpty()
    }

    @Synchronized
    fun activeCount(): Int = active.size
}
