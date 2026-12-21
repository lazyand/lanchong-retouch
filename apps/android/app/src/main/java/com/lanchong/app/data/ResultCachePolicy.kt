package com.lanchong.app.data

import java.security.MessageDigest

/**
 * 调色结果缓存纯逻辑（规格第 15 节）：键构成与容量淘汰。
 * 键只认完全相等；任一输入变化键必变，不做模糊匹配。
 */
object ResultCachePolicy {

    const val MAX_ENTRIES = 20
    const val MAX_BYTES = 500L * 1024 * 1024

    /** 用户可调条数上限钳制：0=关缓存，最大 20，坏值回默认。 */
    fun clampMaxEntries(value: Int?): Int =
        (value ?: MAX_ENTRIES).coerceIn(0, MAX_ENTRIES)

    data class KeyInputs(
        val sourceUri: String,
        val sourceSize: Long,
        val sourceModified: Long,
        val prompt: String,
        /** 参数 mask 值（非参数模式为空表）；顺序无关，内部排序。 */
        val maskValues: Map<String, Float>,
        val smartCrop: Boolean,
        val previewLutSize: Int,
        val translate: Boolean,
        /** 权重指纹：各权重文件 "名:大小:修改时间" 列表，顺序无关。 */
        val weightFingerprint: List<String>
    )

    fun cacheKey(inputs: KeyInputs): String {
        val canonical = buildString {
            append("v2\n")
            append(inputs.sourceUri).append('\n')
            append(inputs.sourceSize).append('\n')
            append(inputs.sourceModified).append('\n')
            append(inputs.prompt).append('\n')
            inputs.maskValues.entries.sortedBy { it.key }.forEach {
                append(it.key).append('=').append(it.value).append(';')
            }
            append('\n')
            append(inputs.smartCrop).append('\n')
            append(inputs.previewLutSize).append('\n')
            append(inputs.translate).append('\n')
            inputs.weightFingerprint.sorted().forEach { append(it).append(';') }
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    data class Entry(val key: String, val bytes: Long, val lastAccessMs: Long)

    /**
     * 超限淘汰名单：条数或总字节超限时，按最近最少使用（lastAccess
     * 最旧优先）逐个淘汰到达标；刚写入/刚命中的条目 lastAccess 最新，
     * 不会被先淘汰。达标时返回空。
     */
    fun evictions(
        entries: List<Entry>,
        maxEntries: Int = MAX_ENTRIES,
        maxBytes: Long = MAX_BYTES
    ): List<String> {
        var remaining = entries.sortedBy { it.lastAccessMs }
        var totalBytes = remaining.sumOf { it.bytes }
        val out = mutableListOf<String>()
        while (remaining.isNotEmpty() &&
            (remaining.size > maxEntries || totalBytes > maxBytes)
        ) {
            val victim = remaining.first()
            out += victim.key
            totalBytes -= victim.bytes
            remaining = remaining.drop(1)
        }
        return out
    }
}
