package com.lanchong.app.ui

/**
 * 看图与调色任务状态机：
 * - 未调色预览：首页/调色中点图，只看原图沉浸，无分割线对比入口；
 * - 调色完成：默认落分析结果页；设置「完成默认显示对比线」开时直进分界线对比页；
 * - 缓存预览：落点是调色结果界面（分析/保存/重新调色），
 *   分割线对比只是结果界面内点图片进入的子视图；
 * - 调色进行中：可返回主页、浏览缓存，但不可发起新调色任务；
 *   完成时若用户不在任务页，不抢屏，结果暂存待查看。
 */
object ViewFlowPolicy {
    /** immersiveKind：0=未调色原图，1=已调色结果，null=不在沉浸 */
    fun showResult(immersiveKind: Int?): Boolean = immersiveKind == 1

    fun canCompare(immersiveKind: Int?, hasResult: Boolean): Boolean =
        immersiveKind == 1 && hasResult

    /** 调色完成落点：true=分界线对比页，false=分析结果页（默认）。 */
    fun finishOpensCompare(compareOnFinish: Boolean): Boolean = compareOnFinish

    /** 缓存预览落点：true=调色结果界面，false=分割线对比界面。 */
    fun cacheOpensResultScreen(): Boolean = true

    /** 调色任务互斥：进行中不可发起新任务，取消/完成/失败后才可。 */
    fun canStartRetouch(retouchRunning: Boolean): Boolean = !retouchRunning

    enum class TaskEndDestination { ApplyNow, HoldPending }

    /**
     * 任务结束落点：用户正盯着任务页时直接应用并跳转；
     * 正在主页/浏览缓存等其他界面时暂存待查看，不抢屏、不覆盖
     * 当前浏览的结果。
     */
    fun taskEndDestination(watchingTask: Boolean): TaskEndDestination =
        if (watchingTask) TaskEndDestination.ApplyNow
        else TaskEndDestination.HoldPending
}
