package com.lanchong.app.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.lanchong.app.MainActivity
import com.lanchong.app.R
import com.lanchong.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 应用内更新（规格第 13 节）：设置→关于→检查更新。
 *
 * 仅用户点击检查/下载时联网；不自动检查、不后台推送。
 * 查 GitHub Release 最新版 → 下载 APK（进度/可取消/大小+SHA 校验）→ 系统安装器。
 */
object AppUpdater {

    // 查列表筛版本号 tag，禁止 releases/latest：models-v1 权重包发布时间更晚会冒充最新版。
    private const val RELEASES_API =
        "https://api.github.com/repos/lazyand/lanchong-retouch/releases?per_page=30"
    const val RELEASES_PAGE = "https://github.com/lazyand/lanchong-retouch/releases"

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(
            val version: String,
            val notes: String,
            val asset: UpdatePolicy.Asset
        ) : State
        data class Downloading(val downloaded: Long, val total: Long) : State
        data class Downloaded(val file: File, val version: String) : State
        data class Failed(val error: UpdatePolicy.UpdateError) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var pending: State.Available? = null

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    fun check() {
        if (job?.isActive == true) return
        _state.value = State.Checking
        job = scope.launch {
            try {
                val arr = fetchJsonArray(RELEASES_API)
                val candidates = (0 until arr.length()).mapNotNull { i ->
                    val r = arr.optJSONObject(i) ?: return@mapNotNull null
                    UpdatePolicy.ReleaseCandidate(
                        tag = r.optString("tag_name"),
                        draft = r.optBoolean("draft"),
                        prerelease = r.optBoolean("prerelease"),
                        index = i
                    )
                }
                val picked = UpdatePolicy.pickLatestVersionRelease(candidates)
                if (picked == null) {
                    _state.value = State.Failed(UpdatePolicy.UpdateError.NoVersionRelease)
                    return@launch
                }
                val json = arr.getJSONObject(picked.index)
                val tag = json.optString("tag_name")
                when (UpdatePolicy.decide(BuildConfig.VERSION_NAME, tag)) {
                    UpdatePolicy.Decision.UpToDate -> _state.value = State.UpToDate
                    UpdatePolicy.Decision.InvalidRemote ->
                        _state.value = State.Failed(UpdatePolicy.UpdateError.Unknown)
                    UpdatePolicy.Decision.UpdateAvailable -> {
                        val assets = mutableListOf<UpdatePolicy.Asset>()
                        val arr = json.optJSONArray("assets")
                        if (arr != null) for (i in 0 until arr.length()) {
                            val a = arr.optJSONObject(i) ?: continue
                            assets += UpdatePolicy.Asset(
                                name = a.optString("name"),
                                sizeBytes = a.optLong("size"),
                                downloadUrl = a.optString("browser_download_url"),
                                sha256 = a.optString("digest")
                                    .removePrefix("sha256:").takeIf { it.length == 64 }
                            )
                        }
                        val apk = UpdatePolicy.pickApkAsset(assets)
                        if (apk == null) {
                            _state.value = State.Failed(UpdatePolicy.UpdateError.NoApkAsset)
                        } else {
                            val avail = State.Available(
                                version = tag.removePrefix("v"),
                                notes = json.optString("body").take(2000),
                                asset = apk
                            )
                            pending = avail
                            _state.value = avail
                        }
                    }
                }
            } catch (e: CancellationException) {
                _state.value = State.Idle
                throw e
            } catch (e: HttpError) {
                _state.value = State.Failed(UpdatePolicy.errorForHttp(e.code))
            } catch (e: Exception) {
                _state.value = State.Failed(UpdatePolicy.UpdateError.NoNetwork)
            }
        }
    }

    fun download(context: Context) {
        val avail = pending ?: return
        if (job?.isActive == true) return
        val appCtx = context.applicationContext
        job = scope.launch {
            val dir = File(appCtx.cacheDir, "updates").apply { mkdirs() }
            val part = File(dir, avail.asset.name + ".part")
            val dest = File(dir, avail.asset.name)
            try {
                val existing = if (part.exists()) part.length() else 0L
                _state.value = State.Downloading(existing, avail.asset.sizeBytes)
                notifyProgress(appCtx, avail.version, existing, avail.asset.sizeBytes)
                downloadTo(avail.asset.downloadUrl, part, avail.asset.sizeBytes) { done ->
                    _state.value = State.Downloading(done, avail.asset.sizeBytes)
                    notifyProgress(appCtx, avail.version, done, avail.asset.sizeBytes)
                }
                if (avail.asset.sizeBytes > 0 && part.length() != avail.asset.sizeBytes) {
                    part.delete()
                    _state.value = State.Failed(UpdatePolicy.UpdateError.SizeMismatch)
                    return@launch
                }
                val expectedSha = avail.asset.sha256
                if (expectedSha != null && !sha256Hex(part).equals(expectedSha, ignoreCase = true)) {
                    part.delete()
                    _state.value = State.Failed(UpdatePolicy.UpdateError.ShaMismatch)
                    return@launch
                }
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true); part.delete()
                }
                _state.value = State.Downloaded(dest, avail.version)
                notifyDone(appCtx, avail.version)
            } catch (e: CancellationException) {
                // 取消保留 .part 断点，下次 Range 续传
                cancelProgressNotification(appCtx)
                _state.value = avail
                throw e
            } catch (e: HttpError) {
                cancelProgressNotification(appCtx)
                _state.value = State.Failed(UpdatePolicy.errorForHttp(e.code))
            } catch (e: Exception) {
                cancelProgressNotification(appCtx)
                _state.value = State.Failed(UpdatePolicy.UpdateError.NoNetwork)
            }
        }
    }

    fun cancelDownload() {
        job?.cancel()
    }

    /** 调系统安装器；未授权返回 false，界面引导去设置。 */
    fun install(context: Context, file: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) return false
        val uri = FileProvider.getUriForFile(
            context, context.packageName + ".fileprovider", file
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:" + context.packageName)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openReleasesPage(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_PAGE))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private class HttpError(val code: Int) : Exception("HTTP $code")

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "lanchong-retouch/${BuildConfig.VERSION_NAME}")
            setRequestProperty("Accept", "application/vnd.github+json")
        }

    private suspend fun fetchJsonArray(url: String): JSONArray = withContext(Dispatchers.IO) {
        val conn = open(url)
        try {
            if (conn.responseCode !in 200..299) throw HttpError(conn.responseCode)
            JSONArray(conn.inputStream.bufferedReader().readText())
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Range 断点续传（复用 DownloadPolicy，与模型下载器同一策略）：
     * 206 起点一致追加写，200 不支持 Range 截断重写，416/206 错位删断点重发一次。
     * 取消/失败保留 .part。
     */
    private fun downloadTo(
        url: String, dest: File, totalBytes: Long, onProgress: (Long) -> Unit
    ) {
        var retriedFresh = false
        while (true) {
            when (DownloadPolicy.resumeDecision(
                if (dest.exists()) dest.length() else 0L, totalBytes
            )) {
                DownloadPolicy.ResumeDecision.AlreadyComplete -> {
                    onProgress(dest.length()); return
                }
                DownloadPolicy.ResumeDecision.DiscardAndRestart -> dest.delete()
                else -> Unit
            }
            val existing = if (dest.exists()) dest.length() else 0L
            var current = url
            var restartFresh = false
            redirectLoop@ for (hop in 0 until 6) {
                val conn = open(current)
                if (existing > 0) {
                    conn.setRequestProperty("Range", "bytes=$existing-")
                }
                try {
                    val code = conn.responseCode
                    if (code in intArrayOf(301, 302, 303, 307, 308)) {
                        current = conn.getHeaderField("Location")
                            ?: throw HttpError(code)
                        continue@redirectLoop
                    }
                    when (DownloadPolicy.responseDecision(
                        existing, code,
                        DownloadPolicy.parseContentRangeStart(
                            conn.getHeaderField("Content-Range")
                        )
                    )) {
                        DownloadPolicy.ResponseDecision.Append,
                        DownloadPolicy.ResponseDecision.RestartWithBody -> {
                            val append = code == 206
                            var done = if (append) existing else 0L
                            conn.inputStream.use { input ->
                                java.io.FileOutputStream(dest, append).use { out ->
                                    val buf = ByteArray(64 * 1024)
                                    while (true) {
                                        if (job?.isActive == false) {
                                            throw CancellationException()
                                        }
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        out.write(buf, 0, n)
                                        done += n
                                        if (DownloadPolicy.exceedsExpected(done, totalBytes)) {
                                            throw HttpError(-2)
                                        }
                                        onProgress(done)
                                    }
                                }
                            }
                            return
                        }
                        DownloadPolicy.ResponseDecision.RetryFreshRequest -> {
                            restartFresh = true
                            break@redirectLoop
                        }
                        DownloadPolicy.ResponseDecision.Fail -> throw HttpError(code)
                    }
                } finally {
                    conn.disconnect()
                }
            }
            if (restartFresh && !retriedFresh) {
                retriedFresh = true
                dest.delete()
                continue
            }
            throw HttpError(-1)
        }
    }

    // ---- 更新下载通知（复用处理进度渠道与通知权限） ----
    private const val CHANNEL_ID = "processing"
    private const val PROGRESS_NOTIFICATION_ID = 1003
    private const val DONE_NOTIFICATION_ID = 1004
    @Volatile private var lastNotifyPercent = -1
    @Volatile private var lastNotifyAt = 0L

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, "调色进度", NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) }
        )
    }

    private fun openAppIntent(context: Context, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context, requestCode,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun notifyProgress(context: Context, version: String, done: Long, total: Long) {
        val percent = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
        val now = System.currentTimeMillis()
        if (percent == lastNotifyPercent && now - lastNotifyAt < 1000) return
        if (now - lastNotifyAt < 500 && percent < 100) return
        lastNotifyPercent = percent; lastNotifyAt = now
        ensureChannel(context)
        val mb = { b: Long -> "%.1f".format(b / 1048576.0) }
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_processing)
            .setContentTitle("正在下载更新 v$version")
            .setContentText("$percent% · ${mb(done)} / ${mb(total)} MB")
            .setProgress(100, percent, total <= 0)
            .setContentIntent(openAppIntent(context, 3))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.notify(PROGRESS_NOTIFICATION_ID, notif)
        }
    }

    private fun cancelProgressNotification(context: Context) {
        lastNotifyPercent = -1
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(PROGRESS_NOTIFICATION_ID)
        }
    }

    private fun notifyDone(context: Context, version: String) {
        cancelProgressNotification(context)
        ensureChannel(context)
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_processing)
            .setContentTitle("更新下载完成")
            .setContentText("v$version 已下载，点开安装")
            .setContentIntent(openAppIntent(context, 4))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.notify(DONE_NOTIFICATION_ID, notif)
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
