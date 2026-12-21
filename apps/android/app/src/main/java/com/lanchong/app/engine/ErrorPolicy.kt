package com.lanchong.app.engine

/**
 * 错误分类与呈现纯逻辑（规格清单「错误状态」节）。
 *
 * classify(阶段, 异常类名, native 文案) → ErrorKind；
 * present(kind) → 中文主文案 + 出口动作。native 报错原文只作详情，
 * 不作主文案（用户看不懂英文 native 错误，也不该靠它猜下一步）。
 * 权重缺失与权重损坏分开：缺失去导入/下载，损坏删除后重下。
 */
object ErrorPolicy {

    enum class Stage {
        Decode, Crop, Vision, Analysis, Head, Render, Translate, Save, Share, Preview, Download
    }

    enum class ErrorKind {
        OutOfMemory, WeightsMissing, WeightsCorrupt, DecodeFailed,
        Cancelled, Network, Storage, ModelFailed, Unknown
    }

    enum class ExitAction {
        Retry, RepickPhoto, OpenSettings, DeleteAndRedownload, FallbackPreview, Dismiss
    }

    data class Presentation(
        val message: String,
        val action: ExitAction,
        val detail: String? = null
    )

    private val MISSING_HINTS = listOf(
        "权重不完整", "缺少", "不存在", "no such file", "not found",
        "file not exist", "cannot open file", "failed to open"
    )
    private val CORRUPT_HINTS = listOf(
        "load failed", "failed to load", "invalid", "corrupt", "损坏",
        "parse", "magic", "truncated", "unexpected end", "mmap",
        "create session", "session creation", "unsupported model",
        "version mismatch", "checksum", "解析失败", "加载失败"
    )
    private val NETWORK_HINTS = listOf(
        "unknownhost", "socket", "connect", "timeout", "timed out",
        "http", "网络", "连接"
    )
    private val STORAGE_HINTS = listOf(
        "no space", "空间不足", "read-only", "permission denied", "权限"
    )

    /**
     * 子串匹配分类：native 报错无结构化错误码，只能靠关键词。误分类
     * （如路径含 "timeout"）后果仅是文案/出口不准，不影响功能与数据；
     * 阶段与异常类名优先于文案关键词，已尽量压低误判。
     */
    fun classify(stage: Stage, exceptionClassName: String?, nativeMessage: String?): ErrorKind {
        val cls = (exceptionClassName ?: "").lowercase()
        val msg = (nativeMessage ?: "").lowercase()
        return when {
            cls.contains("outofmemoryerror") || msg.contains("out of memory") ->
                ErrorKind.OutOfMemory
            cls.contains("cancel") || msg == "cancelled" || msg.contains("已取消") ->
                ErrorKind.Cancelled
            MISSING_HINTS.any { msg.contains(it) } -> ErrorKind.WeightsMissing
            CORRUPT_HINTS.any { msg.contains(it) } -> ErrorKind.WeightsCorrupt
            stage == Stage.Decode || stage == Stage.Preview ||
                cls.contains("decode") -> ErrorKind.DecodeFailed
            cls.contains("unknownhost") || cls.contains("socket") ||
                cls.contains("connectexception") ||
                (stage == Stage.Download && NETWORK_HINTS.any { msg.contains(it) }) ->
                ErrorKind.Network
            STORAGE_HINTS.any { msg.contains(it) } ||
                (stage == Stage.Save && cls.contains("ioexception")) ->
                ErrorKind.Storage
            // 模型阶段未知 native 报错：默认 ModelFailed（重试/换图），
            // 不默认权重损坏——未完整输出 token 等与权重无关，
            // 误导删包代价大（规格第 11 节缺口 3）。
            stage in MODEL_STAGES && msg.isNotBlank() -> ErrorKind.ModelFailed
            else -> ErrorKind.Unknown
        }
    }

    private val MODEL_STAGES = setOf(
        Stage.Crop, Stage.Vision, Stage.Analysis, Stage.Head, Stage.Render, Stage.Translate
    )

    fun present(kind: ErrorKind, detail: String? = null): Presentation {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        return when (kind) {
            ErrorKind.OutOfMemory -> Presentation(
                "内存不足，这张照片太大或后台占用太多。请关闭其他应用后重试，" +
                    "或换一张尺寸小一点的照片。",
                ExitAction.Retry, cleanDetail
            )
            ErrorKind.WeightsMissing -> Presentation(
                "模型权重不完整，请到设置页下载或导入权重包后再试。",
                ExitAction.OpenSettings, cleanDetail
            )
            ErrorKind.WeightsCorrupt -> Presentation(
                "模型权重可能已损坏（加载失败）。请到设置页删除对应模型包，" +
                    "重新下载或导入后再试。",
                ExitAction.DeleteAndRedownload, cleanDetail
            )
            ErrorKind.DecodeFailed -> Presentation(
                "这张照片无法解码（格式不受支持或文件损坏），请换一张试试。",
                ExitAction.RepickPhoto, cleanDetail
            )
            ErrorKind.Cancelled -> Presentation("已取消", ExitAction.Dismiss, cleanDetail)
            ErrorKind.Network -> Presentation(
                "网络连接失败，断点已保留，请检查网络后重试续传。",
                ExitAction.Retry, cleanDetail
            )
            ErrorKind.Storage -> Presentation(
                "保存失败：存储空间不足或无写入权限，请清理空间后重试。",
                ExitAction.Retry, cleanDetail
            )
            ErrorKind.ModelFailed -> Presentation(
                "模型处理失败，请重试或换一张照片；若反复失败，再到设置页检查模型包。",
                ExitAction.Retry, cleanDetail
            )
            ErrorKind.Unknown -> Presentation(
                "处理失败，请重试；若反复失败，可换一张照片或到设置页检查模型包。",
                ExitAction.Retry, cleanDetail
            )
        }
    }

    /** 一步到位：分类+呈现，native 文案进详情。 */
    fun present(
        stage: Stage,
        exceptionClassName: String?,
        nativeMessage: String?
    ): Presentation = present(classify(stage, exceptionClassName, nativeMessage), nativeMessage)

    /** 主文案+详情拼成界面文本（详情单独一行，不冒充主文案）。 */
    fun displayText(p: Presentation): String =
        if (p.detail == null) p.message else "${p.message}\n详情：${p.detail}"
}
