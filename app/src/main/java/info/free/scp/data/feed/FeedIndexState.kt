package info.free.scp.data.feed

import info.free.scp.bean.FeedModel

/** 首页“最近原创/最近翻译”单个区块的加载状态。 */
sealed interface FeedSectionState {
    data object Loading : FeedSectionState
    data class Content(val items: List<FeedModel>) : FeedSectionState
    data object Empty : FeedSectionState
    data object Failed : FeedSectionState

    /** 重新请求开始时：已有内容保持显示，其余（失败/空/加载中）显示加载骨架。 */
    fun beginLoad(): FeedSectionState = if (this is Content) this else Loading

    /** 请求失败时已有内容保持显示，否则进入失败态。 */
    fun finish(result: Result<List<FeedModel>>): FeedSectionState = result.fold(
        onSuccess = { if (it.isEmpty()) Empty else Content(it) },
        onFailure = { if (this is Content) this else Failed }
    )
}

/** 两个区块各取各的，一个失败不影响另一个。 */
data class FeedIndexUiState(
    val create: FeedSectionState = FeedSectionState.Loading,
    val translate: FeedSectionState = FeedSectionState.Loading
) {
    fun beginLoad() = FeedIndexUiState(create.beginLoad(), translate.beginLoad())
}
