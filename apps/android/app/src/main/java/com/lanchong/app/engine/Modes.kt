package com.lanchong.app.engine

/**
 * 三模式的官方 prompt 与参数定义（对齐 iOS ContentView.swift 原文）。
 * 界面全中文，喂模型的 prompt 保持英文不变（模型英文训练，改中文掉效果）。
 */
object Modes {

    enum class Mode(val label: String, val desc: String) {
        Auto("自动", "一键智能调色"),
        Style("风格", "选一种风格套用"),
        Param("参数", "滑杆微调参数")
    }

    // ---------- 风格 ----------
    /** 中文标签 -> 英文风格名（官方 9 个预置 + 常用补充）。 */
    val STYLE_TAGS: List<Pair<String, String>> = listOf(
        "梦幻粉" to "Dreamy Pink",
        "暗黑电影" to "Dark Movie",
        "秋日" to "Autumn",
        "电影感" to "Cinematic",
        "青橙" to "Green Orange",
        "复古" to "Retro",
        "胶片" to "Vintage Film",
        "纪录片" to "Documentary Cinematic",
        "高级灰" to "High-End Grey",
        "清新日系" to "Fresh Japanese",
        "暖阳" to "Warm Sunshine",
        "冷调夜景" to "Cool Night",
        "森系" to "Forest Green",
        "港风" to "Hong Kong Retro",
        "奶油肌" to "Creamy Skin Tone"
    )

    fun styleInstructionForTag(englishTag: String) = "I want a $englishTag style."

    /** 常用中文风格词 -> 英文，自定义输入自动转换。 */
    private val ZH_STYLE_WORDS: List<Pair<String, String>> = listOf(
        "清新日系" to "fresh Japanese style",
        "电影感" to "cinematic style",
        "胶片感" to "vintage film style",
        "胶片" to "vintage film",
        "复古" to "retro style",
        "梦幻" to "dreamy",
        "粉色" to "pink",
        "高级灰" to "high-end grey",
        "青橙" to "teal and orange",
        "秋日" to "autumn",
        "秋天" to "autumn",
        "暖色调" to "warm tones",
        "暖调" to "warm tones",
        "冷色调" to "cool tones",
        "冷调" to "cool tones",
        "夜景" to "night scene",
        "森系" to "forest green",
        "港风" to "Hong Kong retro style",
        "奶油肌" to "creamy skin tone",
        "小清新" to "fresh and clean",
        "清新" to "fresh",
        "日系" to "Japanese style",
        "韩系" to "Korean style",
        "欧美" to "western style",
        "暗黑" to "dark moody",
        "明亮" to "bright",
        "通透" to "clear and transparent",
        "柔和" to "soft",
        "浓郁" to "rich and saturated",
        "低饱和" to "low saturation",
        "高饱和" to "high saturation",
        "黑白" to "black and white",
        "夕阳" to "sunset",
        "海边" to "seaside",
        "人像" to "portrait",
        "风光" to "landscape",
        "街景" to "street scene",
        "氛围感" to "atmospheric",
        "治愈" to "healing",
        "忧郁" to "melancholic",
        "浪漫" to "romantic",
        "我想要" to "I want",
        "我要" to "I want",
        "风格" to "style",
        "感觉" to "feeling",
        "一点" to "a little",
        "更" to "more "
    )

    fun containsChinese(text: String): Boolean = text.any { it in '一'..'鿿' }

    /**
     * 自定义风格输入转英文指令：已知中文词逐个替换，未知中文保留原样
     * （界面会提示英文效果更佳）。纯英文输入原样返回。
     */
    fun convertStyleInput(raw: String): String {
        var text = raw.trim()
        if (text.isEmpty()) return text
        for ((zh, en) in ZH_STYLE_WORDS) {
            if (text.contains(zh)) text = text.replace(zh, " $en ")
        }
        text = text.replace(Regex("\\s+"), " ").trim()
            .replace("。", ".").replace("，", ",")
        return text
    }

    fun stylePrompt(instruction: String): String =
        "<Style_Retouch_Task>\n" +
            "Now, you are acting as a Retouch Agent. I will provide an image and an " +
            "instruction, please give me a retouch plan and retouch tokens.\n" +
            "Instruction:\n" + instruction

    // ---------- 参数（官方 Professional，Lightroom 式 operator） ----------
    data class ParamDef(val key: String, val labelZh: String)

    val LIGHT_PARAMS = listOf(
        ParamDef("Exposure2012", "曝光"),
        ParamDef("Contrast2012", "对比度"),
        ParamDef("Highlights2012", "高光"),
        ParamDef("Shadows2012", "阴影"),
        ParamDef("Whites2012", "白色色阶"),
        ParamDef("Blacks2012", "黑色色阶"),
        ParamDef("ParametricShadows", "曲线·阴影"),
        ParamDef("ParametricDarks", "曲线·暗部"),
        ParamDef("ParametricLights", "曲线·亮部"),
        ParamDef("ParametricHighlights", "曲线·高光")
    )
    val TEMP_PARAMS = listOf(
        ParamDef("IncrementalTemperature", "色温"),
        ParamDef("IncrementalTint", "色调"),
        ParamDef("Vibrance", "自然饱和度"),
        ParamDef("Saturation", "饱和度")
    )
    private val MIXER_COLORS = listOf(
        "Red" to "红", "Orange" to "橙", "Yellow" to "黄", "Green" to "绿",
        "Aqua" to "青", "Blue" to "蓝", "Purple" to "紫", "Magenta" to "品红"
    )
    val MIXER_PARAMS: List<ParamDef> =
        MIXER_COLORS.map { ParamDef("HueAdjustment${it.first}", "${it.second}·色相") } +
            MIXER_COLORS.map { ParamDef("SaturationAdjustment${it.first}", "${it.second}·饱和") } +
            MIXER_COLORS.map { ParamDef("LuminanceAdjustment${it.first}", "${it.second}·明亮") }

    /** 参数值 UI 用 -100..100，喂模型归一化 -1..1（三位小数，与官方一致）。 */
    fun paramPrompt(values: Map<String, Float>): String {
        fun block(title: String, defs: List<ParamDef>): String {
            val body = defs.joinToString(", ") { def ->
                val v = (values[def.key] ?: 0f) / 100f
                "\"${def.key}\": ${"%.3f".format(java.util.Locale.US, v)}"
            }
            return "\"$title\": { $body }"
        }
        val json = "{ " + listOf(
            block("Light Adjustment", LIGHT_PARAMS),
            block("Color and Temperature Adjustment", TEMP_PARAMS),
            block("Specific Color Adjustment", MIXER_PARAMS)
        ).joinToString(", ") + " }"
        return "<Professional_Retouch_Task>\n" +
            "Now, you are acting as a Retouch Agent. I will provide an image and an " +
            "professional instruction (plain text description or retouch operator " +
            "parameters range from -1.0 to 1.0), please give me a retouch plan and " +
            "retouch tokens.\nInstruction: " + json
    }

    /** 官方 mask：某组参数全零则该 latent 段乘 0（光线/全局色彩/特定色彩）。 */
    fun paramMask(values: Map<String, Float>): FloatArray {
        fun groupMask(defs: List<ParamDef>): Float =
            if (defs.all { kotlin.math.abs(values[it.key] ?: 0f) < 0.01f }) 0f else 1f
        return floatArrayOf(
            groupMask(LIGHT_PARAMS), groupMask(TEMP_PARAMS), groupMask(MIXER_PARAMS)
        )
    }
}
