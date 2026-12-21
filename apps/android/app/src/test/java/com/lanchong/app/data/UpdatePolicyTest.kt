package com.lanchong.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 应用内更新纯逻辑划分测试（规格第 13 节）：相等/新/旧/预发布/垃圾输入。 */
class UpdatePolicyTest {

    @Test fun `相等版本判已最新`() {
        assertEquals(UpdatePolicy.Decision.UpToDate, UpdatePolicy.decide("2.3.11", "v2.3.11"))
    }

    @Test fun `远端更新判有更新`() {
        assertEquals(UpdatePolicy.Decision.UpdateAvailable, UpdatePolicy.decide("2.3.11", "v2.3.12"))
        assertEquals(UpdatePolicy.Decision.UpdateAvailable, UpdatePolicy.decide("2.3.9", "v2.4.0"))
        assertEquals(UpdatePolicy.Decision.UpdateAvailable, UpdatePolicy.decide("2.9.9", "v3.0.0"))
    }

    @Test fun `远端更旧判已最新不降级`() {
        assertEquals(UpdatePolicy.Decision.UpToDate, UpdatePolicy.decide("2.3.11", "v2.3.6"))
    }

    @Test fun `缺段补零比较`() {
        assertEquals(UpdatePolicy.Decision.UpToDate, UpdatePolicy.decide("2.3.0", "v2.3"))
        assertEquals(UpdatePolicy.Decision.UpdateAvailable, UpdatePolicy.decide("2.3", "v2.3.1"))
    }

    @Test fun `预发布低于同号正式版`() {
        assertEquals(UpdatePolicy.Decision.UpToDate, UpdatePolicy.decide("2.3.12", "v2.3.12-beta.1"))
        assertEquals(UpdatePolicy.Decision.UpdateAvailable, UpdatePolicy.decide("2.3.12-beta.1", "v2.3.12"))
        assertEquals(UpdatePolicy.Decision.UpdateAvailable, UpdatePolicy.decide("2.3.11", "v2.3.12-beta.1"))
    }

    @Test fun `垃圾输入判无效不误报`() {
        for (bad in listOf(null, "", "  ", "v", "abc", "v2.x.1", "2..3", "-1.2", "v-1", "models-v1")) {
            assertEquals("输入=$bad", UpdatePolicy.Decision.InvalidRemote,
                UpdatePolicy.decide("2.3.11", bad))
        }
    }

    @Test fun `解析容忍空格与大写V`() {
        assertEquals(UpdatePolicy.Decision.UpToDate, UpdatePolicy.decide("2.3.11", " V2.3.11 "))
    }

    @Test fun `资产只认apk且取最大`() {
        val assets = listOf(
            UpdatePolicy.Asset("lanchong-weights-q8.zip", 800_000_000, "https://x/z.zip", null),
            UpdatePolicy.Asset("lanchong-v2-3-12.apk", 41_000_000, "https://x/a.apk", null),
            UpdatePolicy.Asset("small.APK", 1_000, "https://x/s.apk", null)
        )
        assertEquals("lanchong-v2-3-12.apk", UpdatePolicy.pickApkAsset(assets)?.name)
    }

    @Test fun `无apk资产返回空`() {
        assertNull(UpdatePolicy.pickApkAsset(emptyList()))
        assertNull(UpdatePolicy.pickApkAsset(
            listOf(UpdatePolicy.Asset("a.zip", 10, "https://x/a.zip", null))))
        assertNull(UpdatePolicy.pickApkAsset(
            listOf(UpdatePolicy.Asset("a.apk", 10, "", null))))
    }

    @Test fun `错误全映射文案与出口`() {
        for (e in UpdatePolicy.UpdateError.entries) {
            val (msg, action) = UpdatePolicy.errorText(e)
            assertTrue(msg.isNotBlank() && action.isNotBlank())
        }
    }

    @Test fun `限流状态码分类`() {
        assertEquals(UpdatePolicy.UpdateError.RateLimited, UpdatePolicy.errorForHttp(403))
        assertEquals(UpdatePolicy.UpdateError.RateLimited, UpdatePolicy.errorForHttp(429))
        assertEquals(UpdatePolicy.UpdateError.Unknown, UpdatePolicy.errorForHttp(500))
    }
}
