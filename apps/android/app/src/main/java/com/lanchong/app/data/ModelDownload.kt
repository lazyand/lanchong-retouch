package com.lanchong.app.data

import android.content.Context
import android.net.Uri
import com.lanchong.app.BuildConfig
import com.lanchong.app.service.GlobalJobGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 模型包按需下载（v2.3.4）。
 *
 * 权重托管在 GitHub Release（lazyand/lanchong-retouch），App 内点下载：
 * HTTP Range 断点续传 -> SHA-256 校验 -> 复用现有 zip 导入逻辑安装 -> 删 zip 省空间。
 * 这是 App 唯一的联网行为（用户主动点击触发）；照片与调色全程本地，不出手机。
 *
 * 下载地址集中配置在此：[ModelPack.url] 为主地址，[ModelPack.mirrorUrl] 预留镜像
 * （主地址连接失败时自动切镜像；镜像为空则只用主地址）。国内直连 GitHub 慢时，
 * 把镜像直链填进 mirrorUrl 即可，不用改下载逻辑。
 */
data class ModelPack(
    val id: String,
    val title: String,
    val desc: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val url: String,
    val mirrorUrl: String = ""
)

object ModelPackages {
    private const val RELEASE_BASE =
        "https://github.com/lazyand/lanchong-retouch/releases/download/models-v1"

    val RETOUCH = ModelPack(
        id = "retouch",
        title = "调色包",
        desc = "VeraRetouch 调色模型（必需）",
        fileName = "lanchong-weights-q8.zip",
        sizeBytes = 807_125_070L,
        sha256 = "277d206fb5dffe5335d3536c4508bf390095db828659afc351a800a476ebde5f",
        url = "$RELEASE_BASE/lanchong-weights-q8.zip"
    )
    val FRAMELITE = ModelPack(
        id = "framelite",
        title = "构图包",
        desc = "FrameLite 智能构图模型（可选）",
        fileName = "lanchong-framelite-q8.zip",
        sizeBytes = 1_038_576_708L,
        sha256 = "6e4ae0356d4a460ea5030f2b860954e27a9ed3f466aa6b033487859bbe233b6d",
        url = "$RELEASE_BASE/lanchong-framelite-q8.zip"
    )
    val TRANSLATE = ModelPack(
        id = "translate",
        title = "翻译包",
        desc = "OPUS-MT 英文分析译中文（可选）",
        fileName = "lanchong-translate-opus.zip",
        sizeBytes = 116_910_707L,
        sha256 = "b0a5815b9dacf0f32ba4bc5d8c37d13688e270ac5b10f56f0be8c3a28415d06f",
        url = "$RELEASE_BASE/lanchong-translate-opus.zip"
    )
    val ALL = listOf(RETOUCH, FRAMELITE, TRANSLATE)
}

enum class DownloadState { Idle, Downloading, Paused, Verifying, Installing, Failed, Done }

data class DownloadProgress(
    val state: DownloadState = DownloadState.Idle,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null
) {
    val fraction: Float
        get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

/**
 * 下载管理器：进程内单例，离开设置页下载不中断。
 * 暂停保留 .part 文件，继续时用 Range 从断点续传；失败保留断点可重试。
 */
object ModelDownloader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<String, Job>()
    private val pauseRequested = mutableSetOf<String>()

    private val _progress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<String, DownloadProgress>> = _progress

    private fun update(id: String, p: DownloadProgress) {
        _progress.value = _progress.value + (id to p)
    }

    private fun partFile(context: Context, pack: ModelPack): File =
        File(ModelStore.modelsDir(context), "downloads/${pack.fileName}.part")
            .apply { parentFile?.mkdirs() }

    /** 已下载的断点字节数（无断点为 0），设置页初始进度用。 */
    fun partialBytes(context: Context, pack: ModelPack): Long =
        partFile(context, pack).let { if (it.isFile) it.length() else 0L }

    fun start(context: Context, pack: ModelPack, onInstalled: (ModelPack) -> Unit) {
        if (jobs[pack.id]?.isActive == true) return
        // 统一 job 互斥（审计 P1-2）：下载/安装与调色/导入/删除共用
        // GlobalJobGate，防安装替换权重途中推理读到混版文件。
        val gateName = "下载${pack.title}"
        if (!GlobalJobGate.gate.tryAcquire(gateName)) {
            val holder = GlobalJobGate.gate.currentHolder() ?: "其他任务"
            update(pack.id, DownloadProgress(
                DownloadState.Failed, partialBytes(context, pack), pack.sizeBytes,
                "已有任务进行中（$holder），请等它完成再下载"))
            return
        }
        pauseRequested.remove(pack.id)
        val appContext = context.applicationContext
        jobs[pack.id] = scope.launch {
            try {
                download(appContext, pack)
                update(pack.id, DownloadProgress(DownloadState.Verifying, pack.sizeBytes, pack.sizeBytes))
                val part = partFile(appContext, pack)
                if (!verifySha256(part, pack.sha256)) {
                    part.delete()
                    update(pack.id, DownloadProgress(
                        DownloadState.Failed, 0L, pack.sizeBytes,
                        "文件校验失败（可能下载损坏），已清除，请重新下载"))
                    return@launch
                }
                update(pack.id, DownloadProgress(DownloadState.Installing, pack.sizeBytes, pack.sizeBytes))
                val ok = install(appContext, pack, part)
                if (ok) {
                    part.delete()
                    update(pack.id, DownloadProgress(DownloadState.Done, pack.sizeBytes, pack.sizeBytes))
                    onInstalled(pack)
                } else {
                    update(pack.id, DownloadProgress(
                        DownloadState.Failed, pack.sizeBytes, pack.sizeBytes,
                        "安装失败，下载文件已保留，可点重试安装"))
                }
            } catch (e: CancellationException) {
                val done = partialBytes(appContext, pack)
                if (pack.id in pauseRequested) {
                    update(pack.id, DownloadProgress(DownloadState.Paused, done, pack.sizeBytes))
                }
                throw e
            } catch (e: Exception) {
                val done = partialBytes(appContext, pack)
                update(pack.id, DownloadProgress(
                    DownloadState.Failed, done, pack.sizeBytes,
                    "下载失败：${e.message ?: e.javaClass.simpleName}。断点已保留，可重试续传"))
            } finally {
                // 完成/失败/暂停取消都释放互斥门，凭持有者名不误放他人
                GlobalJobGate.gate.release(gateName)
            }
        }
    }

    fun pause(pack: ModelPack) {
        pauseRequested += pack.id
        jobs[pack.id]?.cancel()
    }

    /** 断点失效（416 或 206 起点不符）：删断点从头重试一次的信号。 */
    private class RestartFromZeroException : Exception("断点失效，从头重试")

    private fun download(context: Context, pack: ModelPack) {
        val part = partFile(context, pack)
        var existing = if (part.isFile) part.length() else 0L
        when (DownloadPolicy.resumeDecision(existing, pack.sizeBytes)) {
            DownloadPolicy.ResumeDecision.DiscardAndRestart -> {
                part.delete(); existing = 0L
            }
            DownloadPolicy.ResumeDecision.AlreadyComplete -> return
            else -> Unit
        }

        val urls = listOf(pack.url, pack.mirrorUrl).filter { it.isNotBlank() }
        var lastError: Exception? = null
        // 至多两轮：断点失效（416/206 错位）删断点后先试下一个地址（镜像）
        // 从头下，全部地址失效才进下一轮整轮重试，给出口不卡死（审查 P2-3）
        var round = 0
        var urlIndex = 0
        while (urlIndex < urls.size) {
            try {
                downloadFrom(urls[urlIndex], pack, part, existing)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: RestartFromZeroException) {
                part.delete()
                existing = 0L
                lastError = e
                val next = DownloadPolicy.nextAfterRestart(urlIndex, urls.size, round)
                    ?: break
                round = next.first
                urlIndex = next.second
            } catch (e: Exception) {
                lastError = e
                existing = if (part.isFile) part.length() else 0L
                urlIndex++
            }
        }
        if (lastError is RestartFromZeroException) {
            throw IllegalStateException("服务器拒绝断点续传，已清除断点，请重新下载")
        }
        throw lastError ?: IllegalStateException("无可用下载地址")
    }

    private fun downloadFrom(url: String, pack: ModelPack, part: File, existing: Long) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "LanChongRetouch-Android")
            if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
        }
        try {
            val code = conn.responseCode
            // 206 必须校验 Content-Range 起点与断点一致，错位拼文件必坏；
            // 416/错位删断点从头重试一次；200 不支持 Range 截断从头写。
            val rangeStart = DownloadPolicy.parseContentRangeStart(
                conn.getHeaderField("Content-Range")
            )
            val decision = DownloadPolicy.responseDecision(existing, code, rangeStart)
            when (decision) {
                DownloadPolicy.ResponseDecision.RetryFreshRequest ->
                    throw RestartFromZeroException()
                DownloadPolicy.ResponseDecision.Fail ->
                    throw IllegalStateException("服务器返回 HTTP $code")
                else -> Unit
            }
            val append = decision == DownloadPolicy.ResponseDecision.Append
            var downloaded = if (append) existing else 0L
            update(pack.id, DownloadProgress(DownloadState.Downloading, downloaded, pack.sizeBytes))
            RandomAccessFile(part, "rw").use { raf ->
                if (append) raf.seek(existing) else raf.setLength(0)
                conn.inputStream.use { input ->
                    val buffer = ByteArray(256 * 1024)
                    var lastReport = downloaded
                    while (true) {
                        if (pack.id in pauseRequested) throw CancellationException("paused")
                        val n = input.read(buffer)
                        if (n < 0) break
                        // 写入上限：服务器给多于预期的数据立即中止并清坏文件，
                        // 不让超大 .part 占空间或拼出校验必失败的文件。
                        if (DownloadPolicy.exceedsExpected(downloaded + n, pack.sizeBytes)) {
                            raf.setLength(0)
                            throw IllegalStateException(
                                "下载数据超过预期大小，已中止并清除，请重新下载"
                            )
                        }
                        raf.write(buffer, 0, n)
                        downloaded += n
                        if (downloaded - lastReport >= 1024 * 1024) {
                            lastReport = downloaded
                            update(pack.id, DownloadProgress(
                                DownloadState.Downloading, downloaded, pack.sizeBytes))
                        }
                    }
                }
            }
            if (downloaded < pack.sizeBytes) {
                throw IllegalStateException("连接中断（已下 ${ModelStore.formatSize(downloaded)}）")
            }
            update(pack.id, DownloadProgress(DownloadState.Downloading, downloaded, pack.sizeBytes))
        } finally {
            conn.disconnect()
        }
    }

    private fun verifySha256(file: File, expected: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return DownloadPolicy.sha256Matches(
            DownloadPolicy.digestToHex(digest.digest()), expected
        )
    }

    /** 复用手动导入的 zip 解压逻辑安装，成功与否以就绪唯一入口为准。 */
    private fun install(context: Context, pack: ModelPack, zip: File): Boolean {
        val uri = Uri.fromFile(zip)
        val dir = when (pack.id) {
            ModelPackages.FRAMELITE.id -> ModelStore.frameliteDir(context)
            ModelPackages.TRANSLATE.id -> ModelStore.translateDir(context)
            else -> ModelStore.modelsDir(context)
        }
        val result = when (pack.id) {
            ModelPackages.RETOUCH.id -> ModelStore.importWeightsZip(context, uri)
            ModelPackages.FRAMELITE.id -> ModelStore.importFrameliteZip(context, uri)
            ModelPackages.TRANSLATE.id -> ModelStore.importOpusTranslateZip(context, uri)
            else -> return false
        }
        // 导入报错（zip 损坏等）不写清单、不判就绪，保留 zip 可重试安装
        if (result.error != null) return false
        // appVersion 取构建版本，不硬编码（审计 P1-6）
        ModelStore.writeManifest(dir, pack.id, "models-v1", BuildConfig.VERSION_NAME)
        return ModelStore.packReady(context, pack.id)
    }
}
