package com.lanchong.app.data

/** 自定义保存位置纯逻辑（规格第 14 节）：同名冲突改名，永不覆盖。 */
object SaveLocationPolicy {

    /**
     * 在已有文件名集合中为 [desired] 找不冲突的名字：
     * 无冲突原样返回；冲突依次加 " (1)"、" (2)"…（扩展名前）。
     * 比较大小写不敏感（部分文件系统不区分）。
     */
    fun uniqueName(desired: String, existing: Set<String>): String {
        val taken = existing.map { it.lowercase() }.toSet()
        if (desired.lowercase() !in taken) return desired
        val dot = desired.lastIndexOf('.')
        val base = if (dot > 0) desired.substring(0, dot) else desired
        val ext = if (dot > 0) desired.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = "$base ($i)$ext"
            if (candidate.lowercase() !in taken) return candidate
            i++
        }
    }

    /** 存值是否像合法的 SAF tree Uri（损坏存值按未设置处理）。 */
    fun isPlausibleTreeUri(value: String?): Boolean =
        !value.isNullOrBlank() && value.startsWith("content://") &&
            value.contains("/tree/")
}
