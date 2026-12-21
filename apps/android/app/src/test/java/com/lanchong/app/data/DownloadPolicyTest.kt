package com.lanchong.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 下载器规格测试：对应规格清单「模型下载器」节。 */
class DownloadPolicyTest {

    // ---- resumeDecision 划分：0/小于/等于/大于 ----
    @Test fun `无断点应从头下`() =
        assertEquals(DownloadPolicy.ResumeDecision.Fresh,
            DownloadPolicy.resumeDecision(0, 1000))

    @Test fun `断点小于预期应续传`() =
        assertEquals(DownloadPolicy.ResumeDecision.Resume,
            DownloadPolicy.resumeDecision(999, 1000))

    @Test fun `断点等于预期应跳过下载直接校验`() =
        assertEquals(DownloadPolicy.ResumeDecision.AlreadyComplete,
            DownloadPolicy.resumeDecision(1000, 1000))

    @Test fun `断点大于预期是坏文件应删掉重下`() =
        assertEquals(DownloadPolicy.ResumeDecision.DiscardAndRestart,
            DownloadPolicy.resumeDecision(1001, 1000))

    @Test fun `预期大小未知时有断点仍续传`() =
        assertEquals(DownloadPolicy.ResumeDecision.Resume,
            DownloadPolicy.resumeDecision(500, 0))

    // ---- responseDecision 矩阵：200/206/416/其他 ----
    @Test fun `206且ContentRange起点与断点一致应追加`() {
        assertEquals(DownloadPolicy.ResponseDecision.Append,
            DownloadPolicy.responseDecision(500, 206, 500))
    }

    @Test fun `206起点与断点不符应删断点重下不拼错位数据`() {
        assertEquals(DownloadPolicy.ResponseDecision.RetryFreshRequest,
            DownloadPolicy.responseDecision(500, 206, 0))
        assertEquals(DownloadPolicy.ResponseDecision.RetryFreshRequest,
            DownloadPolicy.responseDecision(500, 206, 499))
    }

    @Test fun `206缺ContentRange头应重下`() =
        assertEquals(DownloadPolicy.ResponseDecision.RetryFreshRequest,
            DownloadPolicy.responseDecision(500, 206, null))

    @Test fun `无断点却回206应重下`() =
        assertEquals(DownloadPolicy.ResponseDecision.RetryFreshRequest,
            DownloadPolicy.responseDecision(0, 206, 0))

    @Test fun `200不支持Range应截断用本响应从头写`() =
        assertEquals(DownloadPolicy.ResponseDecision.RestartWithBody,
            DownloadPolicy.responseDecision(500, 200, null))

    @Test fun `416断点失效应删断点从头重试给出口`() =
        assertEquals(DownloadPolicy.ResponseDecision.RetryFreshRequest,
            DownloadPolicy.responseDecision(1000, 416, null))

    @Test fun `其他状态码应失败保留断点`() {
        assertEquals(DownloadPolicy.ResponseDecision.Fail,
            DownloadPolicy.responseDecision(500, 404, null))
        assertEquals(DownloadPolicy.ResponseDecision.Fail,
            DownloadPolicy.responseDecision(0, 500, null))
    }

    // ---- Content-Range 解析 ----
    @Test fun `ContentRange起点应正确解析`() {
        assertEquals(500L, DownloadPolicy.parseContentRangeStart("bytes 500-999/1000"))
        assertEquals(0L, DownloadPolicy.parseContentRangeStart("bytes 0-999/1000"))
    }

    @Test fun `ContentRange垃圾值应返回null`() {
        assertNull(DownloadPolicy.parseContentRangeStart(null))
        assertNull(DownloadPolicy.parseContentRangeStart(""))
        assertNull(DownloadPolicy.parseContentRangeStart("bytes */1000"))
        assertNull(DownloadPolicy.parseContentRangeStart("乱码"))
    }

    // ---- 写入上限 ----
    @Test fun `写入超过预期大小应判定中止`() {
        assertTrue(DownloadPolicy.exceedsExpected(1001, 1000))
        assertFalse(DownloadPolicy.exceedsExpected(1000, 1000))
        assertFalse(DownloadPolicy.exceedsExpected(999, 1000))
    }

    // ---- 流式摘要转 hex 已知向量 + 大小写（生产校验走流式 digest）----
    @Test fun `空串流式摘要转hex应等于已知向量`() =
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            DownloadPolicy.digestToHex(
                java.security.MessageDigest.getInstance("SHA-256")
                    .digest(ByteArray(0))))

    @Test fun `abc流式摘要转hex应等于已知向量`() =
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            DownloadPolicy.digestToHex(
                java.security.MessageDigest.getInstance("SHA-256")
                    .digest("abc".toByteArray())))

    @Test fun `SHA比对大小写不敏感且忽略首尾空白`() {
        assertTrue(DownloadPolicy.sha256Matches("ABCDEF", "abcdef"))
        assertTrue(DownloadPolicy.sha256Matches(" abc ", "ABC"))
        assertFalse(DownloadPolicy.sha256Matches("abc", "abd"))
    }
    // ---- nextAfterRestart 划分（审查 P2-3）：镜像优先于整轮重试 ----
    @Test fun `主地址断点失效应先试镜像地址`() =
        assertEquals(0 to 1, DownloadPolicy.nextAfterRestart(0, 2, 0))

    @Test fun `全部地址失效才应进下一轮整轮重试`() =
        assertEquals(1 to 0, DownloadPolicy.nextAfterRestart(1, 2, 0))

    @Test fun `第二轮全部失效不应再重试`() =
        assertNull(DownloadPolicy.nextAfterRestart(1, 2, 1))

    @Test fun `只有一个地址失效后应整轮重试一次`() =
        assertEquals(1 to 0, DownloadPolicy.nextAfterRestart(0, 1, 0))
}
