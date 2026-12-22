package info.free.scp

object SCPConstants {
    const val SCP_DB_NAME = "scp_category_v2.db"
    const val DETAIL_DB_NAME = "scp_detail_v2.db"
    const val INFO_DB_NAME = "scp_info.db"
    const val LEVEL_PREF_NAME = "level.xml"
    const val APP_PREF_NAME = "app.xml"

    object ScpType {
        const val SAVE_SERIES = 1
        const val SAVE_SERIES_CN = 2
        const val SAVE_JOKE = 3
        const val SAVE_JOKE_CN = 4
        const val SAVE_EX = 5
        const val SAVE_EX_CN = 6
        const val SAVE_TALES = 7
        const val SAVE_TALES_CN = 8
        const val SAVE_CANON = 9
        const val SAVE_CANON_CN = 10
        const val SAVE_STORY_SERIES = 11
        const val SAVE_STORY_SERIES_CN = 12
        const val SAVE_REPORT = 13
        const val SAVE_ANOMALOUS_CN = 14
        const val SAVE_SHORT_STORY = 15
        const val SAVE_LIBRARY_PAGE = 16
        const val SAVE_GOI = 17
        const val SAVE_ART = 18
        const val SAVE_CONTEST = 19
        const val SAVE_CONTEST_CN = 20
        const val SAVE_WANDER = 21
        const val SAVE_WANDER_CN = 22
        const val SAVE_INTERNATIONAL = 23
        const val SAVE_INFO_PAGE = 24
        const val SAVE_TALES_BY_TIME = 101
        const val SAVE_OFFSET = 100
    }

    const val SCP_SITE_URL = "https://scp-wiki-cn.wikidot.com"

    const val HISTORY_TYPE = 0
    const val LATER_TYPE = 1

    const val SIMPLE = 0
    const val TRADITIONAL = 1
}
