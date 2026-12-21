package com.lanchong.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 规格第 14/15 节划分测试：同名改名、缓存键敏感性、LRU 淘汰。 */
class SaveAndCachePolicyTest {

    @Test fun `无冲突原样返回`() {
        assertEquals(
            "lanchong_1.jpg",
            SaveLocationPolicy.uniqueName("lanchong_1.jpg", setOf("other.jpg"))
        )
    }

    @Test fun `冲突加序号后缀且跳过已占序号`() {
        assertEquals(
            "a (2).jpg",
            SaveLocationPolicy.uniqueName("a.jpg", setOf("a.jpg", "a (1).jpg"))
        )
    }

    @Test fun `冲突比较大小写不敏感`() {
        assertEquals(
            "A (1).JPG",
            SaveLocationPolicy.uniqueName("A.JPG", setOf("a.jpg"))
        )
    }

    @Test fun `无扩展名冲突也改名`() {
        assertEquals("a (1)", SaveLocationPolicy.uniqueName("a", setOf("a")))
    }

    @Test fun `损坏存值不算合法treeUri`() {
        assertFalse(SaveLocationPolicy.isPlausibleTreeUri(null))
        assertFalse(SaveLocationPolicy.isPlausibleTreeUri(""))
        assertFalse(SaveLocationPolicy.isPlausibleTreeUri("file:///sdcard/x"))
        assertFalse(SaveLocationPolicy.isPlausibleTreeUri("content://media/external/images/1"))
        assertTrue(
            SaveLocationPolicy.isPlausibleTreeUri(
                "content://com.android.externalstorage.documents/tree/primary%3APictures"
            )
        )
    }

    private fun inputs(
        uri: String = "content://media/1",
        prompt: String = "p",
        mask: Map<String, Float> = mapOf("a" to 1f),
        weights: List<String> = listOf("w:100:1")
    ) = ResultCachePolicy.KeyInputs(
        sourceUri = uri, sourceSize = 10, sourceModified = 20,
        prompt = prompt, maskValues = mask, smartCrop = true,
        previewLutSize = 33, translate = true, weightFingerprint = weights
    )

    @Test fun `同输入同键且顺序无关`() {
        assertEquals(
            ResultCachePolicy.cacheKey(inputs(mask = mapOf("a" to 1f, "b" to 2f))),
            ResultCachePolicy.cacheKey(inputs(mask = mapOf("b" to 2f, "a" to 1f)))
        )
    }

    @Test fun `换图改prompt改参数换权重键都变`() {
        val base = ResultCachePolicy.cacheKey(inputs())
        assertNotEquals(base, ResultCachePolicy.cacheKey(inputs(uri = "content://media/2")))
        assertNotEquals(base, ResultCachePolicy.cacheKey(inputs(prompt = "q")))
        assertNotEquals(base, ResultCachePolicy.cacheKey(inputs(mask = mapOf("a" to 2f))))
        assertNotEquals(base, ResultCachePolicy.cacheKey(inputs(weights = listOf("w:200:1"))))
    }

    @Test fun `未超限不淘汰`() {
        val entries = listOf(ResultCachePolicy.Entry("a", 100, 1))
        assertTrue(ResultCachePolicy.evictions(entries).isEmpty())
    }

    @Test fun `条数超限淘汰最旧`() {
        val entries = (1..25).map {
            ResultCachePolicy.Entry("k$it", 10, it.toLong())
        }
        assertEquals(
            listOf("k1", "k2", "k3", "k4", "k5"),
            ResultCachePolicy.evictions(entries)
        )
    }

    @Test fun `字节超限淘汰到达标且不杀最新`() {
        val mb = 1024L * 1024
        val entries = listOf(
            ResultCachePolicy.Entry("old", 300 * mb, 1),
            ResultCachePolicy.Entry("mid", 300 * mb, 2),
            ResultCachePolicy.Entry("new", 100 * mb, 3)
        )
        assertEquals(listOf("old"), ResultCachePolicy.evictions(entries))
    }
}

class CacheLimitTest {
    @org.junit.Test fun `上限钳制0到20坏值回默认`() {
        org.junit.Assert.assertEquals(0, ResultCachePolicy.clampMaxEntries(0))
        org.junit.Assert.assertEquals(20, ResultCachePolicy.clampMaxEntries(99))
        org.junit.Assert.assertEquals(0, ResultCachePolicy.clampMaxEntries(-3))
        org.junit.Assert.assertEquals(20, ResultCachePolicy.clampMaxEntries(null))
        org.junit.Assert.assertEquals(5, ResultCachePolicy.clampMaxEntries(5))
    }
    @org.junit.Test fun `调小上限立即淘汰超额最旧`() {
        val entries = (1..5).map { ResultCachePolicy.Entry("k$it", 10L, it.toLong()) }
        org.junit.Assert.assertEquals(listOf("k1","k2","k3"),
            ResultCachePolicy.evictions(entries, maxEntries = 2))
        org.junit.Assert.assertEquals(5,
            ResultCachePolicy.evictions(entries, maxEntries = 0).size)
    }
}
