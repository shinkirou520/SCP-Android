package info.free.scp.data.ai

import kotlin.math.ceil

/** 用户给一次分析设的上限，null 表示不限制。默认都不限制，读多少由模型和分析深度决定。 */
data class AiLimits(
    /** 最多参考几篇相关文章。 */
    val articles: Int? = null,
    /** 往下找几层：1 层是本文提到的，2 层是它们又提到的。只在深度分析时有意义。 */
    val depth: Int? = null,
    /** 一共向模型发几次请求，包括挑选、写作和第二次核对。 */
    val requests: Int? = null,
    /** 输入和输出一共用多少 token。按估算控制，实际用量会有出入。 */
    val tokens: Int? = null
)

/** 各家的分词器不同，只能按字估算；宁可估多，不能装不下。 */
internal object Tokens {
    private const val WIDE = 1.2
    private const val PLAIN = 0.35

    fun of(text: CharSequence): Int {
        val wide = text.count { it.code >= 0x80 }
        return ceil(wide * WIDE + (text.length - wide) * PLAIN).toInt()
    }

    /** 不超过 [tokens] 的开头部分。 */
    fun head(text: String, tokens: Int): String {
        var left = tokens.toDouble()
        val end = text.indexOfFirst { char ->
            left -= if (char.code >= 0x80) WIDE else PLAIN
            left < 0
        }
        return if (end < 0) text else text.take(end)
    }
}

/**
 * 一次分析的账。写作那次请求要装下提示词、要求、历史对话、资料，还要给回答留出地方；
 * 挑选资料花掉的也算在用户设的总量里。单位都是估算的 token。
 */
internal class AnalysisBudget(config: AiConfig, overhead: Int) {
    private val limits = config.limits
    private val maxInput = config.current.info?.maxInput

    /** 模型一次能读的资料。接口没有说明时为 null。 */
    private val window: Int? = maxInput?.let { ((it - minOf(ANSWER_SPACE, it / 5)) * MARGIN).toInt() - overhead }

    private val checks = config.recheck && config.checking() != null
    private val allowance: Int? = limits.tokens?.let { it - overhead - ANSWER_COST - if (checks) CHECK_COST else 0 }

    private var material = 0
    private var related = false
    private var spent = 0
    var requests = 0
        private set

    /** 还能放多少资料。 */
    val room: Int
        get() = minOf((window ?: if (related) UNKNOWN_RELATED else UNKNOWN_MAIN) - material, allowance?.let { it - spent - material } ?: Int.MAX_VALUE)

    /** 剩下的地方太小，再取一篇也放不下几段。 */
    val full: Boolean get() = room < SMALLEST

    /** 告诉用户是哪一种上限。 */
    val reason: String
        get() = if (allowance != null && allowance - spent <= (window ?: Int.MAX_VALUE)) "你设的 token 上限" else "模型一次能读的长度"

    fun add(tokens: Int) {
        material += tokens
    }

    /** 本文读完了，接下来是相关文章。不知道模型能读多长时，相关文章保守一些。 */
    fun startRelated() {
        related = true
        if (window != null) return
        spent += material
        material = 0
    }

    fun spend(usage: AiUsage) {
        requests++
        spent += usage.input + usage.output
    }

    /** 留出写作和核对的次数之后，还能不能再问一次。 */
    fun canAsk(): Boolean = limits.requests.let { it == null || requests < it - 1 - (if (checks) 1 else 0) }

    /** 候选名单最多用多少：限了总量时只用剩下的四分之一，其余留给文章。 */
    val pickSpace: Int get() = if (allowance == null) window ?: UNKNOWN_RELATED else room / 4

    fun articlesLeft(read: Int): Int = limits.articles?.let { (it - read).coerceAtLeast(0) } ?: Int.MAX_VALUE

    fun canGoDeeper(layer: Int): Boolean = limits.depth == null || layer < limits.depth

    companion object {
        /** 正文再长，本文也总要读一点。 */
        const val LEAST_MAIN = 2_000
        private const val SMALLEST = 200
        private const val MARGIN = 0.85
        private const val ANSWER_SPACE = 32_000
        private const val ANSWER_COST = 6_000
        private const val CHECK_COST = 5_000

        /** 正文再长也远在各家的上下文之内；这个上限只防异常页面。 */
        private const val UNKNOWN_MAIN = 480_000

        /** 接口没有说明能读多长时，相关文章合计最多这么多。 */
        private const val UNKNOWN_RELATED = 144_000
    }
}
