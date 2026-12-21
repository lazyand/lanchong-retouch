package com.lanchong.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.lanchong.app.MainActivity
import com.lanchong.app.R

/**
 * 调色+翻译全程的前台服务（v2.1 后台空转修复）。
 *
 * 此前推理跑在 rememberCoroutineScope 里、无前台服务：小米 HyperOS 切后台
 * 会冻结 cached 进程，推理停滞无进展，回来才继续。FGS 让进程保持前台
 * 重要性，切后台（甚至息屏）也能继续跑完；通知显示当前阶段，点击回 app。
 *
 * 类型 specialUse（本地 AI 图片处理，manifest property 已说明用途）。
 * 从前台点击「开始调色」时启动，符合 Android 14+ FGS 启动限制。
 * 通知权限由 App 在开始调色前申请（POST_NOTIFICATIONS）；无权限时
 * 通知不显示，但服务照常运行。保证边界见规格清单「后台保活」节：
 * 进程存活期间切后台/息屏跑完，划掉任务/进程被杀不保证恢复。
 *
 * 服务期间另持 partial WakeLock：黑屏/息屏也保 CPU 推理推进（用户实测
 * 无 FGS 时切后台或黑屏即被 HyperOS 冻结/限流、计时走但无进展）；
 * 完成/失败/取消停服务时立即释放，另设超时兜底防泄漏。
 */
class ProcessingService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "lanchong:processing"
        ).apply {
            setReferenceCounted(false)
            // 超时兜底：正常路径停服务即释放；异常泄漏最多持 30 分钟
            acquire(WAKE_LOCK_TIMEOUT_MS)
            DiagLog.log(this@ProcessingService, "WakeLock 已获取 held=$isHeld")
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val stage = intent?.getStringExtra(EXTRA_STAGE) ?: DEFAULT_STAGE
        ensureChannel(this)
        val notification = buildNotification(this, stage)
        // targetSdk 35：Android 14+ 必须带类型启动，且与 manifest 声明一致
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        DiagLog.log(this, "FGS onStartCommand startForeground 完成 stage=$stage")
        acquireWakeLock()
        // 被系统杀掉后不自动重启空服务（推理协程随进程一起没了）
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "lanchong-fgs"
        private const val CHANNEL_ID = "processing"
        private const val NOTIFICATION_ID = 1001
        private const val DONE_NOTIFICATION_ID = 1002
        private const val WAKE_LOCK_TIMEOUT_MS = 30 * 60 * 1000L
        private const val EXTRA_STAGE = "stage"
        private const val DEFAULT_STAGE = "正在准备…"
        // 阶段更新节流：同文案不重复发，间隔内只保留最新一条延迟补发；
        // 流式 piece 不进通知，这里只收阶段文案（本身就稀疏）。
        private const val MIN_UPDATE_INTERVAL_MS = 1000L

        @Volatile
        private var running = false
        // 引用计数：多个任务共用一个 FGS，先结束者不得停掉他人的保活；
        // start 成功发 token、stop 凭 token 释放，归零才真正停服务。
        // 完成通知文案攒到最后一次 stop 再发。
        private val refCounter = FgsRefCounter()
        private var pendingDoneText: String? = null
        private var lastStage: String? = null
        private var lastUpdateElapsed = 0L
        private var pendingStage: String? = null
        private val handler = Handler(Looper.getMainLooper())

        /**
         * 前台点击开始时调用。成功返回引用 token（stop 时凭此释放），
         * 失败返回 null 不计数、不挡推理（退回旧行为），仅记日志。
         */
        @Synchronized
        fun start(context: Context, stage: String): Int? {
            val app = context.applicationContext
            ensureChannel(app)
            running = true
            lastStage = stage
            pendingStage = null
            lastUpdateElapsed = SystemClock.elapsedRealtime()
            val intent = Intent(app, ProcessingService::class.java)
                .putExtra(EXTRA_STAGE, stage)
            val notifGranted = androidx.core.app.NotificationManagerCompat.from(app)
                .areNotificationsEnabled()
            val pm = app.getSystemService(PowerManager::class.java)
            val batteryFree = pm?.isIgnoringBatteryOptimizations(app.packageName) == true
            DiagLog.log(app, "FGS start 请求 stage=$stage 通知权限=$notifGranted 电池优化豁免=$batteryFree")
            return try {
                ContextCompat.startForegroundService(app, intent)
                val token = refCounter.acquire()
                DiagLog.log(app, "FGS startForegroundService 调用成功 refCount=${refCounter.activeCount()}")
                token
            } catch (t: Throwable) {
                if (refCounter.activeCount() == 0) running = false
                DiagLog.log(app, "FGS 启动失败: ${t.javaClass.simpleName} ${t.message}")
                Log.w(TAG, "前台服务启动失败", t)
                null
            }
        }

        /** 阶段文案同步到通知（节流+去重）。服务未运行时忽略。 */
        @Synchronized
        fun update(context: Context, stage: String) {
            DiagLog.log(context, "阶段: $stage running=$running")
            if (!running || stage == lastStage) return
            val now = SystemClock.elapsedRealtime()
            val wait = MIN_UPDATE_INTERVAL_MS - (now - lastUpdateElapsed)
            if (wait > 0) {
                // 节流窗口内：只留最新一条，到点补发（不丢最终阶段）
                val firstPending = pendingStage == null
                pendingStage = stage
                if (firstPending) {
                    val app = context.applicationContext
                    handler.postDelayed({ flushPending(app) }, wait)
                }
                return
            }
            notifyStage(context.applicationContext, stage, now)
        }

        @Synchronized
        private fun flushPending(app: Context) {
            val stage = pendingStage ?: return
            pendingStage = null
            if (!running || stage == lastStage) return
            notifyStage(app, stage, SystemClock.elapsedRealtime())
        }

        private fun notifyStage(app: Context, stage: String, now: Long) {
            lastStage = stage
            lastUpdateElapsed = now
            val nm = app.getSystemService(NotificationManager::class.java)
            // 无通知权限时 notify 静默不显示，服务不受影响
            nm?.notify(NOTIFICATION_ID, buildNotification(app, stage))
        }

        /**
         * 完成/失败/取消后调用：停服务（WakeLock 随 onDestroy 释放）、
         * 移除进度通知不常驻。doneText 非空时另发一条低重要性完成通知
         * （点击回 app、可滑动消除；无通知权限时静默不显示）。
         */
        @Synchronized
        fun stop(context: Context, doneText: String? = null, token: Int? = null) {
            // 无 token（start 失败）或 token 已释放：不减他人计数、不停服务
            if (token == null) {
                DiagLog.log(context, "FGS stop 无 token（启动未成功），忽略")
                return
            }
            if (doneText != null) pendingDoneText = doneText
            val shouldStop = refCounter.release(token)
            if (!shouldStop) {
                // 还有任务在用 FGS（或重复 stop）：只减自己的计数，不停服务
                DiagLog.log(context, "FGS stop 减计数 refCount=${refCounter.activeCount()}，服务继续")
                return
            }
            val wasRunning = running
            running = false
            pendingStage = null
            lastStage = null
            handler.removeCallbacksAndMessages(null)
            val done = pendingDoneText
            pendingDoneText = null
            if (wasRunning && done != null) {
                val app = context.applicationContext
                ensureChannel(app)
                app.getSystemService(NotificationManager::class.java)
                    ?.notify(DONE_NOTIFICATION_ID, buildDoneNotification(app, done))
            }
            runCatching {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, ProcessingService::class.java)
                )
            }
        }

        private fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID, "调色进度", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "调色与翻译处理中时显示当前阶段，切后台继续运行"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        private fun buildNotification(context: Context, stage: String): Notification {
            val openApp = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_processing)
                .setContentTitle("懒虫调色正在处理")
                .setContentText(stage)
                .setContentIntent(openApp)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(
                    NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE
                )
                .build()
        }

        private fun buildDoneNotification(context: Context, text: String): Notification {
            val openApp = PendingIntent.getActivity(
                context, 1,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_processing)
                .setContentTitle("懒虫调色")
                .setContentText(text)
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build()
        }
    }
}

