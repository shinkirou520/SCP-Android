package info.free.scp.bean

data class CommentModel(
    val comment: String,
    val title: String,
    val username: String,
    val time: String,
    val reply: List<CommentModel>
)
