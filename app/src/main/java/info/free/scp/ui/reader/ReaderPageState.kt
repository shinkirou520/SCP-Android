package info.free.scp.ui.reader

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import info.free.scp.util.toast
import kotlinx.coroutines.Job
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal val ReaderTopBarHeight = 56.dp
internal val ReaderBottomBarHeight = 64.dp

internal enum class ReaderSheet { NONE, CONTENTS, STYLE, BOXES }

/** 评论和 AI 解读共用一个位置：手机上是底部面板，平板上是右侧一栏。 */
internal enum class SidePanel { NONE, COMMENTS, ANALYSIS }

data class TocItem(val index: Int, val level: Int, val text: String, val current: Boolean)

/** 阅读页界面上的状态：页面排好没有、开着哪个面板。文章本身的状态在 [ReaderViewModel]。 */
@Stable
internal class ReaderPageState(
    val web: ReaderWebView,
    side: MutableState<SidePanel>,
    /** 提问框里的草稿。只有输入框读它，打字时不牵动整个页面。 */
    val draft: MutableState<String>,
    pendingQuote: MutableState<String>
) {
    val scroll = ReaderScrollState()
    var ready by mutableStateOf(false)
    var webCanGoBack by mutableStateOf(false)

    var side by side
    var sheet by mutableStateOf(ReaderSheet.NONE)
    var toc by mutableStateOf<List<TocItem>>(emptyList())
    var finding by mutableStateOf(false)
    var image by mutableStateOf<String?>(null)

    /** 从别的文章的引文跳过来时，排好后要找的那句话。 */
    var pendingQuote by pendingQuote

    var capturing by mutableStateOf(false)
    var capture by mutableStateOf<Job?>(null)
    val captured = mutableFloatStateOf(0f)

    /** 在正文里标出 [text]。正文转成繁体显示时，引文也要转过去才找得到。 */
    fun showQuote(context: Context, text: String, traditional: Boolean, onFound: () -> Unit = {}) {
        val shown = if (traditional) ReaderHtml.toTraditional(text) else text
        web.evaluateJavascript("Reader.quote(${JSONObject.quote(shown)})") { found ->
            if (found == "true") onFound() else context.toast("页面上没有找到这句话，可能在作者嵌入的框架里")
        }
    }

    fun openContents() = web.evaluateJavascript("Reader.toc()") { result ->
        toc = parseToc(result)
        sheet = ReaderSheet.CONTENTS
    }
}

@Composable
internal fun rememberReaderPageState(quote: String): ReaderPageState {
    val context = LocalContext.current
    val side = rememberSaveable { mutableStateOf(SidePanel.NONE) }
    val draft = rememberSaveable { mutableStateOf("") }
    val pendingQuote = rememberSaveable { mutableStateOf(quote) }
    return remember { ReaderPageState(WebViewPool.obtain(context), side, draft, pendingQuote) }
}

private fun parseToc(result: String?): List<TocItem> = try {
    val array = JSONArray(JSONTokener(result).nextValue() as String)
    List(array.length()) {
        val item = array.getJSONObject(it)
        TocItem(item.getInt("i"), item.getInt("level"), item.getString("text"), item.getBoolean("current"))
    }
} catch (_: Exception) {
    emptyList()
}

/** 滚动状态。进度只在绘制阶段读取，滚动时不触发重组。 */
class ReaderScrollState {
    var y = 0
        private set
    var range by mutableIntStateOf(0)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var barsVisible by mutableStateOf(true)
    var dragging by mutableStateOf(false)

    /** 每次滚动 +1，供快速滚动条决定显示多久。 */
    var ticks by mutableIntStateOf(0)
        private set

    fun update(y: Int, range: Int) {
        this.y = y
        this.range = range
        progress = ReadingScroll.progress(y, range)
        ticks++
    }
}
