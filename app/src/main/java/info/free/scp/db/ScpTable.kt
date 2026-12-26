package info.free.scp.db

/** 用户库里的表名，以及删除旧版两张表的语句（只在迁移时用）。 */
object ScpTable {
    const val LIKE_AND_READ_TABLE_NAME = "LikeAndReadTable" // 收藏和读过表
    const val VIEW_LIST_TABLE_NAME = "LaterAndHistoryTable" // 待读列表和历史阅读记录表

    const val dropScpTableSQL = "DROP TABLE IF EXISTS ScpTable"
    const val dropDetailTableSQL = "DROP TABLE IF EXISTS DetailTable"
}
