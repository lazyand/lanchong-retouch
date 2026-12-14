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
    fun read(context: Context): String =
        runCatching { File(context.filesDir, "diag.log").readText() }.getOrDefault("（暂无日志）")
}
