package info.free.scp.bean

/** “最近更新”和榜单里的一行。 */
data class FeedModel(
    val title: String,
    val link: String,
    val createdTime: String? = null,
    val author: String? = null,
    val rating: Int? = null,
    val comments: Int? = null
)
