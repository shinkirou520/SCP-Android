package info.free.scp.ui.user

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.runtime.Composable
import info.free.scp.data.ai.AiLimits
import info.free.scp.data.ai.AiSettings
import info.free.scp.ui.common.RowDivider
import info.free.scp.ui.common.ScpActionSheet
import info.free.scp.ui.common.SheetAction

/** 用量上限里的一项。选项里没有的旧值照样显示。 */
internal enum class Limit(
    val title: String, val summary: String, val choices: List<Int>, val label: (Int) -> String,
    val get: (AiLimits) -> Int?, val set: AiLimits.(Int?) -> AiLimits
) {
    ARTICLES("相关文章", "最多参考几篇", listOf(3, 5, 10, 20, 40), { "$it 篇" }, { it.articles }, { copy(articles = it) }),
    DEPTH("往下找几层", "深度分析时，从相关文章里继续找", listOf(1, 2, 3, 5), { "$it 层" }, { it.depth }, { copy(depth = it) }),
    REQUESTS("请求次数", "一次分析里向模型发几次请求，包括挑选、写作和核对", listOf(3, 5, 8, 12, 20), { "$it 次" }, { it.requests }, { copy(requests = it) }),
    TOKENS("token 总量", "输入和输出合计，按字数估算", listOf(30_000, 60_000, 120_000, 300_000, 600_000), { "${it / 10_000} 万" }, { it.tokens }, { copy(tokens = it) })
}

@Composable
internal fun LimitRows(limits: AiLimits, onPick: (Limit) -> Unit) = Limit.entries.forEachIndexed { index, limit ->
    if (index > 0) RowDivider()
    EntryRow(null, limit.title, "${limit.get(limits)?.let { "最多 ${limit.label(it)}" } ?: "不限制"} · ${limit.summary}") { onPick(limit) }
}

@Composable
internal fun LimitSheet(limit: Limit, limits: AiLimits, onDismiss: () -> Unit) {
    val chosen = limit.get(limits)
    ScpActionSheet("${limit.title}：${limit.summary}", (listOf<Int?>(null) + limit.choices).map { value ->
        SheetAction(
            value?.let(limit.label) ?: "不限制", { AiSettings.update { copy(limits = limit.set(this.limits, value)) } },
            if (value == chosen) Icons.Outlined.RadioButtonChecked else Icons.Outlined.RadioButtonUnchecked
        )
    }, onDismiss = onDismiss)
}
