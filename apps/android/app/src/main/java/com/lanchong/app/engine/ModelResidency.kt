package com.lanchong.app.engine

/**
 * 模型驻留登记表（规格清单「模型调度」节的纯逻辑载体）。
 *
 * 任一时刻至多一个大模型阶段驻留：acquire 成功发代次 token，
 * release 必须凭当前代次 token，陈旧 token（上一代次）释放是 no-op，
 * 不误清后来者的驻留。预算用相对单位求和（非实测字节）：各阶段
 * 声明占用，合计超预算拒绝——登记被拒只记日志不阻断流水线
 * （debug check），真正的互斥靠 App 入口 job 锁。
 */
class ModelResidency(private val budgetUnits: Int) {

    data class Token(val model: String, val generation: Long)

    sealed class Decision {
        data class Granted(val token: Token) : Decision()
        data class Denied(val reason: String) : Decision()
    }

    private var generation = 0L
    private var resident: Token? = null
    private var residentUnits = 0

    @Synchronized
    fun acquire(model: String, units: Int): Decision {
        if (units < 0) return Decision.Denied("非法占用声明 $units")
        resident?.let {
            return Decision.Denied("已有模型驻留：${it.model}（申请 $model 被拒）")
        }
        if (units > budgetUnits) {
            return Decision.Denied("$model 占用 $units 超预算 $budgetUnits")
        }
        val token = Token(model, ++generation)
        resident = token
        residentUnits = units
        return Decision.Granted(token)
    }

    /** 凭 token 释放；陈旧/伪造 token 返回 false 且不改登记。 */
    @Synchronized
    fun release(token: Token): Boolean {
        if (resident != token) return false
        resident = null
        residentUnits = 0
        return true
    }

    @Synchronized
    fun residentModel(): String? = resident?.model

    @Synchronized
    fun residentUnits(): Int = residentUnits

    @Synchronized
    fun isIdle(): Boolean = resident == null
}

/**
 * 全局登记表与各阶段相对占用。预算 100：任一阶段单独都放得下，
 * 任意两个大阶段叠加（构图 90+翻译 30、分析 80+视觉 60）都超预算被拒，
 * 与「至多一个驻留」互为双保险。
 */
object ModelResidencyRegistry {
    const val BUDGET_UNITS = 100
    const val UNITS_CROP = 90
    const val UNITS_VISION = 60
    const val UNITS_LLM = 80
    const val UNITS_HEAD = 20
    const val UNITS_DECODER = 20
    const val UNITS_OPUS = 30
    const val UNITS_TRANSLATE_GGUF = 80

    val residency = ModelResidency(BUDGET_UNITS)

    /**
     * 登记并执行；被拒只回调 [onDenied] 记日志、照常执行（不阻断），
     * 成功登记的在 finally 凭 token 释放（异常/取消也释放）。
     */
    fun <T> withResidency(
        model: String,
        units: Int,
        onDenied: (String) -> Unit,
        block: () -> T
    ): T {
        val token = when (val d = residency.acquire(model, units)) {
            is ModelResidency.Decision.Granted -> d.token
            is ModelResidency.Decision.Denied -> {
                onDenied(d.reason)
                null
            }
        }
        try {
            return block()
        } finally {
            if (token != null) residency.release(token)
        }
    }
}
