package com.lanchong.app.service

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 后台冻结诊断日志：阶段/FGS/WakeLock/权限状态带时间戳落盘，用户可导出回传。 */
object DiagLog {
    private const val MAX_BYTES = 256 * 1024L
    @Synchronized
    fun log(context: Context, msg: String) {
        runCatching {
            val f = File(context.filesDir, "diag.log")
            if (f.exists() && f.length() > MAX_BYTES) f.writeText("")
            val ts = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            f.appendText("$ts elapsed=${SystemClock.elapsedRealtime()/1000}s $msg\n")
        }
    }
    /** 清除日志：删文件，后续 log() 会重新创建。 */
    @Synchronized
    fun clear(context: Context) {
        runCatching { File(context.filesDir, "diag.log").delete() }
    }
    fun read(context: Context): String =
        runCatching { File(context.filesDir, "diag.log").readText() }.getOrDefault("")

    /** 日志文件大小（字节），不存在为 0。供关于页入口副标题。 */
    fun sizeBytes(context: Context): Long =
        runCatching { File(context.filesDir, "diag.log").let { if (it.exists()) it.length() else 0L } }
            .getOrDefault(0L)

    /** 日志最近写入时间（epoch ms），不存在为 0。 */
    fun lastModified(context: Context): Long =
        runCatching { File(context.filesDir, "diag.log").let { if (it.exists()) it.lastModified() else 0L } }
            .getOrDefault(0L)
}
