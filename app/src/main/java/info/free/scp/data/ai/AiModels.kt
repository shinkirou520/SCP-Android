package info.free.scp.data.ai

import kotlinx.serialization.Serializable

/**
 * 思考强度直接用接口里的写法（`low`、`xhigh`……），服务商新增档位时不用改应用。
 * 一个模型有哪些档位由 [AiClient.inspect] 查出来，存在 [ModelInfo.levels]。
 */
object Effort {
    const val LOW = "low"
    const val MEDIUM = "medium"
    const val HIGH = "high"

    /** 已知写法从低到高。没见过的写法排在最后，照原样显示。 */
    internal val order = listOf("none", "minimal", LOW, MEDIUM, HIGH, "xhigh", "max")
    private val labels = listOf("不思考", "极低", "低", "中", "高", "很高", "最高")

    fun label(level: String): String = labels.getOrNull(order.indexOf(level)) ?: level

    internal fun rank(level: String): Int = order.indexOf(level).let { if (it < 0) order.size else it }

    internal fun sorted(levels: Collection<String>): List<String> = levels.distinct().sortedBy(::rank)

    /** 模型没有 [wanted] 这一档时，取不超过它的最高一档；都比它高时取最低一档。 */
    fun nearest(levels: List<String>, wanted: String): String? =
        wanted.takeIf { it in levels } ?: levels.lastOrNull { rank(it) <= rank(wanted) } ?: levels.firstOrNull()
}

enum class ThinkingStyle {
    /** 按档位调节。 */
    LEVELS,

    /** 较早的模型，只认思考用的 token 数，由应用按档位换算。 */
    BUDGET,

    /** 不能调节，请求里不带思考参数。 */
    FIXED,

    /** 服务对写错的档位也照收不误，无从知道是否生效。 */
    UNCHECKED
}

/** 服务商那里查到的模型。[style] 为 null 表示还不知道思考强度怎么调。 */
@Serializable
data class ModelInfo(
    val id: String,
    val name: String = id,
    val maxOutput: Int? = null,
    /** 一次最多能读多少 token；接口没有说明时为 null。 */
    val maxInput: Int? = null,
    val retiring: Boolean = false,
    val style: ThinkingStyle? = null,
    val levels: List<String> = emptyList()
)
