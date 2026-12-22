package info.free.scp.util

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import info.free.scp.ScpApplication
import info.free.scp.data.settings.USER_SETTINGS_FILE
import info.free.scp.data.settings.WebCredentials
import info.free.scp.data.settings.stableUserCode
import info.free.scp.service.FeedApiEndpoint
import okhttp3.HttpUrl

/**
 * Created by zhufree on 2018/8/30.
 * SharedPreference工具类
 */

object PreferenceUtil {

    const val APP_SP = "app"

    private fun getPrivateSharedPreference(name: String): SharedPreferences? {
        return ScpApplication.context.getSharedPreferences(name, Context.MODE_PRIVATE)
    }

    fun setApiUrl(url: String) {
        setStringValue(APP_SP, "api_url", url)
    }

    fun getApiUrl(): HttpUrl {
        return FeedApiEndpoint.resolve(getStringValue(APP_SP, "api_url"), "")
    }

    /** 取出并清除旧版存在 app.xml 里的登录凭据，没有时返回 null。 */
    internal fun takeLegacyCookie(): WebCredentials? {
        val sp = getPrivateSharedPreference(APP_SP) ?: return null
        if (!sp.contains("cookie") && !sp.contains("agent")) return null
        val saved = WebCredentials(sp.getString("cookie", "").orEmpty(), sp.getString("agent", "").orEmpty())
        sp.edit(commit = true) {
            remove("cookie")
            remove("agent")
        }
        return saved
    }

    /**
     * 积分系统
     */
    fun addPoints(point: Int) {
        setIntValue("level", "point", (getPoint() + point).coerceAtLeast(0))
    }

    fun getPoint(): Int {
        return getIntValue("level", "point")
    }

    fun getNickname(): String {
        return getStringValue("level", "nickname")
    }

    fun saveNickname(name: String) {
        setStringValue("level", "nickname", name)
    }

    fun getJob(): String {
        return getStringValue("level", "job")
    }

    fun setJob(job: String) {
        setStringValue("level", "job", job)
    }

    /**
     * 职位头衔升级
     * 外勤特工
     * 机动特遣队作业员
     * 收容专家
     * 研究员
     * 安全人员
     * 战术反应人员
     */
    private val outer = arrayOf("实习外勤特工", "支援外勤特工", "辅助外勤特工", "外勤特工", "独立外勤特工", "特级外勤特工")
    private val specialWork = arrayOf("实习机动特遣队作业员", "支援机动特遣队作业员", "机动特遣队参谋",
            "机动特遣队队长", "机动特遣队指挥官", "机动特遣队主管")
    private val specialist = arrayOf("助理收容技师", "收容技师", "助理收容工程师", "收容工程师", "高级收容工程师", "收容研究员")
    private val researcher = arrayOf("见习研究员", "助理研究员", "副研究员", "研究员", "高级研究员", "研究员主管")
    private val safer = arrayOf("实习守卫", "一级守卫", "二级守卫", "守卫组长", "守卫参谋", "保安官")
    private val tactical = arrayOf("实习战术反应人员", "支援战术反应人员", "一级战术反应人员", "二级战术反应人员",
            "三级战术反应人员", " 战术小组组长")

    /** 设置页可选的职业，必须都能被 [jobNameForLevel] 识别（有单测守着）。 */
    val jobChoices = listOf("收容专家", "研究员", "安全人员", "战术反应人员", "外勤特工", "机动特遣队作业员")

    /** 积分对应的职级，如“C级研究员”；没选职业时为空串。 */
    fun rankTitle(job: String, points: Int): String {
        val level = rankThresholds.count { points >= it }
        val name = jobNameForLevel(job, level)
        val grade = when (level) { 3 -> "C级"; 4 -> "B级"; 5 -> "A级"; else -> "" }
        return if (name.isEmpty()) "" else grade + name.trim()
    }

    val rankThresholds = listOf(200, 700, 1500, 2500, 4000)

    /**
     * 按已保存的职业名取职级名；未知职业或越界的 level 返回空串。
     * 0.3.5 起设置页曾把“安全人员”“机动特遣队作业员”写成“安保人员”“机动特遣队成员”，
     * 部分用户已保存了这两个词，所以读取时一并认，保存的值不迁移。
     */
    fun jobNameForLevel(job: String, level: Int): String {
        val ranks = when (job) {
            "外勤特工" -> outer
            "机动特遣队作业员", "机动特遣队成员" -> specialWork
            "收容专家" -> specialist
            "研究员" -> researcher
            "安全人员", "安保人员" -> safer
            "战术反应人员" -> tactical
            else -> return ""
        }
        return ranks.getOrNull(level) ?: ""
    }

    /** 用户“编号”：首次读取时生成并持久化。 */
    fun getUserCode(): Int {
        return getPrivateSharedPreference(USER_SETTINGS_FILE)?.stableUserCode() ?: 0
    }

    /**
     * 工具方法
     */
    private fun getIntValue(spName: String, key: String): Int {
        return getPrivateSharedPreference(spName)?.getInt(key, 0) ?: 0
    }

    private fun setIntValue(spName: String, key: String, value: Int) {
        getPrivateSharedPreference(spName)?.edit {
            putInt(key, value)
        }
    }

    private fun getStringValue(spName: String, key: String, defaultValue: String = ""): String {
        return getPrivateSharedPreference(spName)?.getString(key, defaultValue) ?: defaultValue
    }

    private fun setStringValue(spName: String, key: String, value: String) {
        getPrivateSharedPreference(spName)?.edit {
            putString(key, value)
        }
    }
}
