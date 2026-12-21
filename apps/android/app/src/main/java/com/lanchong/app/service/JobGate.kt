package com.lanchong.app.service

/**
 * 全局任务互斥门（审计 P1-2）：调色/翻译/导出与权重变更
 * （下载安装/手动导入/删除）共用同一把门，任一时刻至多一个在跑，
 * 防止推理读权重途中文件被替换成另一版本（混版）、或删除正在
 * mmap 的权重。门是进程级单例，不随 Activity 重建丢失——旧实现
 * jobBusy 是 remember 状态，重建后新界面误以为无任务可再开一个。
 *
 * acquire 成功返回 true 并记持有者名；release 必须凭持有者名，
 * 非持有者的 release 是 no-op，不误放他人的门。
 */
class JobGate {
    private var holder: String? = null

    @Synchronized
    fun tryAcquire(name: String): Boolean {
        if (holder != null) return false
        holder = name
        return true
    }

    /** 凭持有者名释放；名字不符（陈旧/重复释放）返回 false 且不改状态。 */
    @Synchronized
    fun release(name: String): Boolean {
        if (holder != name) return false
        holder = null
        return true
    }

    @Synchronized
    fun currentHolder(): String? = holder
}

/** 进程级单例：App 界面任务与 ModelDownloader 下载共用。 */
object GlobalJobGate {
    val gate = JobGate()
}
