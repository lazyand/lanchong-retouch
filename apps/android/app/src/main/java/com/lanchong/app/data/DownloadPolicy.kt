package com.lanchong.app.data

import java.security.MessageDigest

/**
 * 下载器纯逻辑（规格清单「模型下载器」节）：断点决策、响应处置、SHA 校验。
 * 网络与文件 IO 在 ModelDownloader，这里只做可单测的判定。
 */
object DownloadPolicy {

    /** 本地断点文件相对预期大小的处置。 */
    enum class ResumeDecision {
        /** 无断点，从头下。 */
        Fresh,
        /** 有断点且小于预期，Range 续传。 */
        Resume,
        /** 断点恰等于预期，跳过下载直接校验。 */
        AlreadyComplete,
        /** 断点大于预期（坏文件），删掉从头下。 */
        DiscardAndRestart
    }

    fun resumeDecision(existingBytes: Long, totalBytes: Long): ResumeDecision = when {
        existingBytes <= 0L -> ResumeDecision.Fresh
        totalBytes > 0 && existingBytes == totalBytes -> ResumeDecision.AlreadyComplete
        totalBytes > 0 && existingBytes > totalBytes -> ResumeDecision.DiscardAndRestart
        else -> ResumeDecision.Resume
    }

    /** 服务器响应处置。 */
    enum class ResponseDecision {
        /** 206 且 Content-Range 起点与断点一致：追加写。 */
        Append,
        /** 200（不支持 Range）：截断后用本响应从头写。 */
        RestartWithBody,
        /** 206 起点不符或 416：本响应不可用，删断点重新发请求从头下。 */
        RetryFreshRequest,
        /** 其他状态码：失败，保留断点等用户重试。 */
        Fail
    }

    fun responseDecision(
        existingBytes: Long,
        httpCode: Int,
        contentRangeStart: Long?
    ): ResponseDecision = when {
        httpCode == 416 -> ResponseDecision.RetryFreshRequest
        httpCode == 206 ->
            if (existingBytes > 0 && contentRangeStart == existingBytes) {
                ResponseDecision.Append
            } else {
                // 起点不符（或无断点却回 206、或缺 Content-Range 头）：
                // 拼进去就是错位坏文件，宁可删断点重下。
                ResponseDecision.RetryFreshRequest
            }
        httpCode == 200 -> ResponseDecision.RestartWithBody
        else -> ResponseDecision.Fail
    }

    /** 是否追加写（responseDecision 的便捷投影）。 */
    fun shouldAppend(existingBytes: Long, httpCode: Int, contentRangeStart: Long?): Boolean =
        responseDecision(existingBytes, httpCode, contentRangeStart) == ResponseDecision.Append

    /** 解析 "bytes 123-456/789" 的起点；格式不符/缺失返回 null。 */
    fun parseContentRangeStart(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val match = Regex("""(?i)^bytes\s+(\d+)-""").find(header.trim()) ?: return null
        return match.groupValues[1].toLongOrNull()
    }

    /** 写入总量是否已超过预期（服务器给了比预期多的数据，立即中止）。 */
    fun exceedsExpected(downloadedBytes: Long, totalBytes: Long): Boolean =
        totalBytes > 0 && downloadedBytes > totalBytes

    /**
     * 断点失效（416/206 错位）后的下一次尝试位置（审查 P2-3）：
     * 先试下一个地址（镜像）从头下，全部地址都失效才进下一轮整轮重试；
     * 至多两轮，返回 null 表示不再重试。返回 (轮次, 地址下标)。
     */
    fun nextAfterRestart(urlIndex: Int, urlCount: Int, round: Int): Pair<Int, Int>? = when {
        urlCount <= 0 -> null
        urlIndex + 1 < urlCount -> round to (urlIndex + 1)
        round < 1 -> (round + 1) to 0
        else -> null
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun digestToHex(digest: ByteArray): String =
        digest.joinToString("") { "%02x".format(it) }

    /** SHA-256 比对大小写不敏感（预期值可能来自大写来源），首尾空白忽略。 */
    fun sha256Matches(actualHex: String, expectedHex: String): Boolean =
        actualHex.trim().equals(expectedHex.trim(), ignoreCase = true)
}
