package com.lanchong.app.data

/**
 * 权重版本清单纯逻辑（规格第 11 节缺口 5）。
 * manifest.json 随下载安装写入；手动导入无清单按 Legacy 旧规则兼容；
 * 清单 pack 不符或 formatVersion 高于支持上限判不兼容；
 * 清单损坏按 Legacy 不误杀（推理形状断言仍兜底）。
 */
object WeightManifestPolicy {
    const val MANIFEST_NAME = "manifest.json"
    const val SUPPORTED_FORMAT_VERSION = 1

    enum class Status { Legacy, Ok, Incompatible }

    data class Manifest(
        val pack: String,
        val formatVersion: Int,
        val packVersion: String,
        val appVersion: String
    )

    fun build(pack: String, packVersion: String, appVersion: String): String =
        """{"pack":"$pack","formatVersion":$SUPPORTED_FORMAT_VERSION,""" +
            """"packVersion":"$packVersion","appVersion":"$appVersion"}"""

    fun parse(text: String?): Manifest? {
        if (text.isNullOrBlank()) return null
        fun strField(name: String): String? =
            Regex(""""$name"\s*:\s*"([^"]*)"""").find(text)?.groupValues?.get(1)
        val pack = strField("pack") ?: return null
        val format = Regex(""""formatVersion"\s*:\s*(\d+)""")
            .find(text)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return Manifest(
            pack, format,
            strField("packVersion") ?: "",
            strField("appVersion") ?: ""
        )
    }

    fun status(manifestText: String?, expectedPack: String): Status {
        val manifest = parse(manifestText) ?: return Status.Legacy
        if (manifest.pack != expectedPack) return Status.Incompatible
        if (manifest.formatVersion > SUPPORTED_FORMAT_VERSION) return Status.Incompatible
        if (manifest.formatVersion < 1) return Status.Legacy
        return Status.Ok
    }
}
