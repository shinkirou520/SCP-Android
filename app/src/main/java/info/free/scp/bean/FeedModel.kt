package info.free.scp.bean

import com.google.gson.annotations.SerializedName

data class FeedModel(
    var title: String = "",
    var link: String = "",
    @SerializedName("created_time") var createdTime: String? = "",
    /** 最近列表是“发布者：X\n评分：10\n评论数：1”，榜单是单个数字。 */
    var rank: String? = "",
    @SerializedName("comment_count") var commentCount: String? = null
)
