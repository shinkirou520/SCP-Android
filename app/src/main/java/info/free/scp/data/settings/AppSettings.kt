package info.free.scp.data.settings

import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import info.free.scp.SCPConstants
import info.free.scp.ScpApplication
import info.free.scp.util.PreferenceUtil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode(val label: String, internal val nightMode: Int) {
    SYSTEM("跟随系统", UiModeManager.MODE_NIGHT_AUTO),
    LIGHT("日间", UiModeManager.MODE_NIGHT_NO),
    DARK("夜间", UiModeManager.MODE_NIGHT_YES)
}

/** 阅读页排版。字号、繁简沿用旧键，其余为新增键。 */
data class ReaderStyle(
    val fontSize: Int = DEFAULT_DETAIL_TEXT_SIZE,
    val lineHeight: Float = 1.8f,
    val serif: Boolean = false,
    /** 正文最大行宽（px，等同 dp）。平板上避免一行过长。 */
    val maxWidth: Int = 720,
    val traditional: Boolean = false,
    /** 作者设计了主题的文章，默认用原版样式打开。 */
    val authorTheme: Boolean = true
)

data class UiSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val hideRead: Boolean = false,
    /** 用移动网络时也预先下载下一篇。 */
    val prefetchOnMobile: Boolean = true,
    val reader: ReaderStyle = ReaderStyle()
)

/** 登录凭据和 AI 密钥单独存放，不进入应用内备份，也被系统备份规则排除。 */
internal const val CREDENTIALS_FILE = "credentials"

data class WebCredentials(val cookie: String, val userAgent: String)

/** 界面与阅读设置。[state] 是唯一数据源，改动立即生效并写回偏好。 */
object AppSettings {
    private const val KEY_THEME = "theme_mode"
    private const val KEY_DYNAMIC = "dynamic_color"
    private const val KEY_PREFETCH_MOBILE = "prefetch_on_mobile"
    private const val KEY_LINE_HEIGHT = "detail_line_height"
    private const val KEY_SERIF = "detail_serif"
    private const val KEY_MAX_WIDTH = "detail_max_width"
    private const val KEY_AUTHOR_THEME = "detail_author_theme"

    val FONT_SIZES = 12..28
    val LINE_HEIGHTS = 1.4f..2.4f
    val WIDTHS = 560..1200

    private val prefs: SharedPreferences by lazy {
        ScpApplication.context.getSharedPreferences(READ_SETTINGS_FILE, Context.MODE_PRIVATE)
    }

    private val credentials: SharedPreferences by lazy {
        ScpApplication.context.getSharedPreferences(CREDENTIALS_FILE, Context.MODE_PRIVATE)
    }

    private val mutableState by lazy { MutableStateFlow(load(prefs)) }
    val state by lazy { mutableState.asStateFlow() }

    internal fun load(prefs: SharedPreferences) = UiSettings(
        theme = ThemeMode.entries.getOrElse(prefs.getInt(KEY_THEME, 0)) { ThemeMode.SYSTEM },
        dynamicColor = prefs.getBoolean(KEY_DYNAMIC, false),
        hideRead = prefs.getBoolean(KEY_HIDE_FINISHED, false),
        prefetchOnMobile = prefs.getBoolean(KEY_PREFETCH_MOBILE, true),
        reader = ReaderStyle(
            fontSize = storedFontSize(prefs.getString(KEY_DETAIL_TEXT_SIZE, null)),
            lineHeight = prefs.getFloat(KEY_LINE_HEIGHT, 1.8f).coerceIn(LINE_HEIGHTS),
            serif = prefs.getBoolean(KEY_SERIF, false),
            maxWidth = prefs.getInt(KEY_MAX_WIDTH, 720).coerceIn(WIDTHS),
            traditional = prefs.readHanzType() == SCPConstants.TRADITIONAL,
            authorTheme = prefs.getBoolean(KEY_AUTHOR_THEME, true)
        )
    )

    fun update(change: UiSettings.() -> UiSettings) {
        val next = mutableState.value.change()
        mutableState.value = next
        prefs.edit {
            putInt(KEY_THEME, next.theme.ordinal)
            putBoolean(KEY_DYNAMIC, next.dynamicColor)
            putBoolean(KEY_HIDE_FINISHED, next.hideRead)
            putBoolean(KEY_PREFETCH_MOBILE, next.prefetchOnMobile)
            putString(KEY_DETAIL_TEXT_SIZE, textSizeToStored(next.reader.fontSize))
            putFloat(KEY_LINE_HEIGHT, next.reader.lineHeight)
            putBoolean(KEY_SERIF, next.reader.serif)
            putInt(KEY_MAX_WIDTH, next.reader.maxWidth)
            putBoolean(KEY_AUTHOR_THEME, next.reader.authorTheme)
            putHanzType(if (next.reader.traditional) SCPConstants.TRADITIONAL else SCPConstants.SIMPLE)
        }
    }

    fun updateReader(change: ReaderStyle.() -> ReaderStyle) = update { copy(reader = reader.change()) }

    fun setTheme(context: Context, mode: ThemeMode) {
        update { copy(theme = mode) }
        applyNightMode(context)
    }

    /** 系统记住每个应用的夜间模式：启动画面、WebView 和资源限定符都会跟着切换。 */
    fun applyNightMode(context: Context) {
        context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(state.value.theme.nightMode)
    }

    var webCredentials: WebCredentials
        get() = WebCredentials(credentials.getString("cookie", "").orEmpty(), credentials.getString("agent", "").orEmpty())
        set(value) = credentials.edit {
            putString("cookie", value.cookie)
            putString("agent", value.userAgent)
        }

    /** 旧版把 Cookie 存在会被导出的 app.xml 里；启动时（含恢复旧备份后）移出来。 */
    internal fun migrateCredentials() {
        val cookie = PreferenceUtil.takeLegacyCookie() ?: return
        if (webCredentials.cookie.isEmpty()) webCredentials = cookie
    }
}

internal fun storedFontSize(stored: String?): Int =
    stored?.trim()?.removeSuffix("px")?.toIntOrNull()?.coerceIn(AppSettings.FONT_SIZES) ?: DEFAULT_DETAIL_TEXT_SIZE
