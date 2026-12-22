package info.free.scp.data.catalog

import info.free.scp.SCPConstants.ScpType
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** 目录里的一篇文档。评分、等级来自目录库附带的 scp_page 表，旧目录库没有时为 null。 */
data class CatalogEntry(
    val id: Int,
    val number: Int,
    val title: String,
    val link: String,
    val type: Int,
    val sub: String? = null,
    val author: String? = null,
    val created: String? = null,
    val rating: Int? = null,
    val objectClass: String? = null,
    /** 只有搜索、随机等少量结果的查询才取摘要。 */
    val snippet: String? = null
) {
    /** 目录里的时间是 wikidot 的英文写法，如 `13 Dec 2025 16:55`；解析不了时为 null。 */
    val createdAt: LocalDateTime? get() = created?.let {
        try {
            LocalDateTime.parse(it.trim(), wikidotTime)
        } catch (_: DateTimeParseException) {
            null
        }
    }
}

private val wikidotTime = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.ENGLISH)

enum class ObjectClass(val key: String, val label: String) {
    SAFE("safe", "Safe"),
    EUCLID("euclid", "Euclid"),
    KETER("keter", "Keter"),
    THAUMIEL("thaumiel", "Thaumiel"),
    APOLLYON("apollyon", "Apollyon"),
    TICONDEROGA("ticonderoga", "Ticonderoga"),
    ARCHON("archon", "Archon");

    companion object {
        fun of(key: String?): ObjectClass? = entries.firstOrNull { it.key == key }
    }
}

/** 分类内如何分组。分组由目录库的实际内容生成，新增系列、分部时不需要改代码。 */
enum class Grouping { NUMBER, SUB_TYPE, REGION, DOC_TYPE, NONE }

enum class CategorySection(val title: String) {
    MAIN("项目档案"), STORY("故事与设定"), COMMUNITY("社区与分部"), REFERENCE("资料库")
}

enum class Category(
    val title: String,
    val subtitle: String,
    val section: CategorySection,
    val grouping: Grouping,
    vararg types: Int
) {
    SERIES("SCP 系列", "主站原创项目", CategorySection.MAIN, Grouping.NUMBER, ScpType.SAVE_SERIES),
    SERIES_CN("SCP-CN 系列", "中国分部项目", CategorySection.MAIN, Grouping.NUMBER, ScpType.SAVE_SERIES_CN),
    JOKE("搞笑作品", "-J 与提案", CategorySection.MAIN, Grouping.DOC_TYPE, ScpType.SAVE_JOKE, ScpType.SAVE_JOKE_CN),
    EXPLAINED("已解明项目", "-EX", CategorySection.MAIN, Grouping.DOC_TYPE, ScpType.SAVE_EX, ScpType.SAVE_EX_CN),

    TALES("基金会故事", "译作", CategorySection.STORY, Grouping.SUB_TYPE, ScpType.SAVE_TALES),
    TALES_CN("中分故事", "中国分部原创", CategorySection.STORY, Grouping.SUB_TYPE, ScpType.SAVE_TALES_CN),
    CANON("设定中心", "共享世界观", CategorySection.STORY, Grouping.DOC_TYPE, ScpType.SAVE_CANON, ScpType.SAVE_CANON_CN),
    STORY_SERIES("故事系列", "连载与合集", CategorySection.STORY, Grouping.DOC_TYPE, ScpType.SAVE_STORY_SERIES, ScpType.SAVE_STORY_SERIES_CN),
    CONTEST("征文竞赛", "历届竞赛", CategorySection.STORY, Grouping.DOC_TYPE, ScpType.SAVE_CONTEST, ScpType.SAVE_CONTEST_CN),

    INTERNATIONAL("国际分部", "各语言分部译作", CategorySection.COMMUNITY, Grouping.REGION, ScpType.SAVE_INTERNATIONAL),
    WANDER("放逐者图书馆", "译作", CategorySection.COMMUNITY, Grouping.SUB_TYPE, ScpType.SAVE_WANDER),
    WANDER_CN("图书馆中分", "中国分部原创", CategorySection.COMMUNITY, Grouping.SUB_TYPE, ScpType.SAVE_WANDER_CN),
    GOI("GOI 格式", "相关组织文档", CategorySection.COMMUNITY, Grouping.NONE, ScpType.SAVE_GOI),
    ART("艺术作品", "插画与视听", CategorySection.COMMUNITY, Grouping.NONE, ScpType.SAVE_ART),

    REPORT("补充材料", "实验记录与报告", CategorySection.REFERENCE, Grouping.SUB_TYPE, ScpType.SAVE_REPORT),
    LIBRARY("异常记录", "项目、事件与地点", CategorySection.REFERENCE, Grouping.DOC_TYPE,
        ScpType.SAVE_LIBRARY_PAGE, ScpType.SAVE_SHORT_STORY, ScpType.SAVE_ANOMALOUS_CN),
    INFORMATION("背景资料", "指南与设定说明", CategorySection.REFERENCE, Grouping.NONE, ScpType.SAVE_INFO_PAGE),
    OFFSET("附录分页", "长文的分页内容", CategorySection.REFERENCE, Grouping.NONE, ScpType.SAVE_OFFSET);

    val types: List<Int> = types.toList()

    companion object {
        fun ofType(type: Int): Category? = entries.firstOrNull { type in it.types }
    }
}

/** [Category] 下的一组。[key] 的含义取决于 [Grouping]：千位、子类型、分部名或文档类型。 */
data class CatalogGroup(val key: String, val label: String, val count: Int)

internal fun docTypeLabel(type: Int): String = when (type) {
    ScpType.SAVE_JOKE, ScpType.SAVE_EX, ScpType.SAVE_CANON, ScpType.SAVE_STORY_SERIES, ScpType.SAVE_CONTEST -> "主站"
    ScpType.SAVE_JOKE_CN, ScpType.SAVE_EX_CN, ScpType.SAVE_CANON_CN, ScpType.SAVE_STORY_SERIES_CN,
    ScpType.SAVE_CONTEST_CN -> "中国分部"
    ScpType.SAVE_LIBRARY_PAGE -> "记录"
    ScpType.SAVE_SHORT_STORY -> "三句话外围"
    ScpType.SAVE_ANOMALOUS_CN -> "中分异常项目"
    else -> "其他"
}

/** 正式系列编号止于 9999，其后的占位编号（100000 起）归入“特殊编号”。 */
internal const val MAX_SERIES_BLOCK = 10

/** 千位编号组，如 `001–999`、`8000–8999`。 */
internal fun numberGroupLabel(block: Int): String = when {
    block >= MAX_SERIES_BLOCK -> "特殊编号"
    block == 0 -> "001–999"
    else -> "${block * 1000}–${block * 1000 + 999}"
}

private val subTypeLabels = mapOf(
    "lab_record" to "实验记录", "discovery_report" to "发现报告", "event_report" to "事件报告",
    "interview" to "采访", "addon" to "附录",
    "series" to "项目", "joke" to "搞笑", "tale" to "故事", "arc" to "归档", "other" to "其他"
)

internal fun subTypeLabel(sub: String): String = subTypeLabels[sub] ?: sub.ifEmpty { "其他" }
