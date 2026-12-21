package com.lanchong.app.data

/**
 * 应用内更新的纯逻辑策略（规格第 13 节）。
 *
 * 只做决策、不碰网络与文件：版本解析/比较、APK 资产选择、错误文案映射。
 * 任意垃圾输入不抛异常、不误报有更新。
 */
object UpdatePolicy {

    /** 解析后的版本号：点分数字段 + 可选预发布后缀。 */
    data class Version(val parts: List<Int>, val prerelease: String?) : Comparable<Version> {
        override fun compareTo(other: Version): Int {
            val n = maxOf(parts.size, other.parts.size)
            for (i in 0 until n) {
                val a = parts.getOrElse(i) { 0 }
                val b = other.parts.getOrElse(i) { 0 }
                if (a != b) return a.compareTo(b)
            }
            // 同号：正式版 > 预发布版；两个预发布按字典序
            return when {
                prerelease == null && other.prerelease == null -> 0
                prerelease == null -> 1
                other.prerelease == null -> -1
                else -> prerelease.compareTo(other.prerelease)
            }
        }
    }

    /**
     * 解析 "v2.3.11" / "2.3" / "2.3.11-beta.1"。
     * 空、非数字段、负数、纯后缀一律返回 null（无效，不误报）。
     */
    fun parseVersion(raw: String?): Version? {
        val s = raw?.trim()?.removePrefix("v")?.removePrefix("V")?.trim().orEmpty()
        if (s.isEmpty()) return null
        val dash = s.indexOf('-')
        val core = if (dash >= 0) s.substring(0, dash) else s
        val pre = if (dash >= 0) s.substring(dash + 1).trim().ifEmpty { null } else null
        if (core.isEmpty()) return null
        val parts = core.split('.').map { seg ->
            if (seg.isEmpty() || !seg.all { it.isDigit() }) return null
            seg.toIntOrNull() ?: return null
        }
        if (parts.isEmpty()) return null
        return Version(parts, pre)
    }

    enum class Decision { UpdateAvailable, UpToDate, InvalidRemote }

    /** 远端严格大于当前才报有更新；相等/更旧=已最新；远端垃圾=无效。 */
    fun decide(currentVersionName: String, remoteTag: String?): Decision {
        val remote = parseVersion(remoteTag) ?: return Decision.InvalidRemote
        val current = parseVersion(currentVersionName) ?: return Decision.InvalidRemote
        return if (remote > current) Decision.UpdateAvailable else Decision.UpToDate
    }

    /** Release 列表中的一条候选（只带决策所需字段，index 指回原始 JSON）。 */
    data class ReleaseCandidate(
        val tag: String?,
        val draft: Boolean,
        val prerelease: Boolean,
        val index: Int
    )

    /**
     * 从 Release 列表挑最新正式版：只认 tag 可解析为正式版本号、非 draft、非 prerelease 者，
     * 取版本号最大（不按发布时间/列表顺序）。models-v1 等非版本 tag 排除；无合格者返回 null。
     * 禁止用 releases/latest：权重包 Release 发布时间更晚时会冒充最新版（规格第 13 节）。
     */
    fun pickLatestVersionRelease(candidates: List<ReleaseCandidate>): ReleaseCandidate? =
        candidates
            .filter { !it.draft && !it.prerelease }
            .mapNotNull { c -> parseVersion(c.tag)?.takeIf { it.prerelease == null }?.let { c to it } }
            .maxByOrNull { it.second }
            ?.first

    data class Asset(val name: String, val sizeBytes: Long, val downloadUrl: String, val sha256: String?)

    /** 只认 .apk（大小写不敏感），多个取体积最大；无则 null。 */
    fun pickApkAsset(assets: List<Asset>): Asset? =
        assets.filter { it.name.endsWith(".apk", ignoreCase = true) && it.downloadUrl.isNotBlank() }
            .maxByOrNull { it.sizeBytes }

    enum class UpdateError { NoNetwork, RateLimited, NoVersionRelease, NoApkAsset, SizeMismatch, ShaMismatch, InstallDenied, Unknown }

    /** 错误→中文文案+出口，界面照此渲染，不许只有文案没有出口。 */
    fun errorText(error: UpdateError): Pair<String, String> = when (error) {
        UpdateError.NoNetwork -> "网络连接失败，请检查网络后重试。" to "重试"
        UpdateError.RateLimited -> "GitHub 接口限流，稍后再试。" to "稍后重试"
        UpdateError.NoVersionRelease -> "暂无正式版本发布，可去 GitHub 查看。" to "去 GitHub"
        UpdateError.NoApkAsset -> "最新版本没有提供安装包，可去 GitHub 查看。" to "去 GitHub"
        UpdateError.SizeMismatch -> "下载文件大小不对，已删除，请重新下载。" to "重新下载"
        UpdateError.ShaMismatch -> "下载文件校验失败，已删除，请重新下载。" to "重新下载"
        UpdateError.InstallDenied -> "未获得安装权限，请在系统设置里允许懒虫调色安装应用后重试。" to "去设置"
        UpdateError.Unknown -> "检查更新失败，请稍后重试。" to "重试"
    }

    /** HTTP 状态码→错误分类（检查更新接口）。 */
    fun errorForHttp(code: Int): UpdateError = when (code) {
        403, 429 -> UpdateError.RateLimited
        else -> UpdateError.Unknown
    }
}
