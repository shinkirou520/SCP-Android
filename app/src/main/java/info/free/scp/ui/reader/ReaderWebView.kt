package info.free.scp.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import info.free.scp.R
import info.free.scp.SCPConstants.SCP_SITE_URL
import info.free.scp.ScpApplication
import info.free.scp.data.settings.AppSettings
import java.io.ByteArrayInputStream
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** 整屏滚动的 WebView。外层只读取滚动位置，不参与布局，长文滚动时 Compose 不重组正文。 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class ReaderWebView(context: Context) : WebView(context) {
    /** (当前位置, 可滚动距离)，单位 px。 */
    var onScroll: ((Int, Int) -> Unit)? = null
    var onMessage: ((JSONObject) -> Unit)? = null
    var onLink: ((Uri) -> Unit)? = null
    /** 网页模式的加载进度；[failed] 表示这一页没有打开成功（断网、404 等）。 */
    var onWebPage: ((url: String, loading: Boolean, failed: Boolean) -> Unit)? = null
    var onRendererGone: (() -> Unit)? = null

    /** 选中正文后菜单里的“问 AI”，参数是选中的文字。 */
    var onAsk: ((String) -> Unit)? = null

    /** 网页模式：直接浏览原站，页面内跳转不拦截。 */
    var webMode = false
        private set

    /** 历史里的第一页是预热用的，打开真正的页面后要去掉，否则能“返回”到它。 */
    private var warming = false

    val scrollRange: Int get() = (computeVerticalScrollRange() - height).coerceAtLeast(0)

    init {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            setSupportMultipleWindows(false)
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            textZoom = 100 // 字号由阅读设置控制，不叠加系统字体缩放
        }
        overScrollMode = OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        setBackgroundColor(Color.TRANSPARENT)
        webViewClient = Client()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(this, "scpReader", setOf(SCP_SITE_URL)) { _, message, _, isMainFrame, _ ->
                if (isMainFrame && !webMode) message.data?.let(::dispatch)
            }
        }
    }

    private fun dispatch(data: String) {
        try {
            onMessage?.invoke(JSONObject(data))
        } catch (_: JSONException) {
            // 页面里的其他脚本也可能发消息，忽略不认识的内容
        }
    }

    /** [darken]：原版样式没有夜间配色，交给 WebView 自动加深。 */
    fun showArticle(html: String, link: String, darken: Boolean = false) {
        webMode = false
        setAlgorithmicDarkening(darken)
        settings.useWideViewPort = false
        val base = ReaderHtml.baseUrl(link)
        loadDataWithBaseURL(base, html, "text/html", "utf-8", base)
    }

    /** 只给备用的 WebView 用，见 [ReaderHtml.warmUp]。 */
    internal fun warmUp(serif: Boolean) {
        warming = true
        val base = SCP_SITE_URL + ReaderHtml.ASSET_PATH.trimEnd('/')
        loadDataWithBaseURL(base, ReaderHtml.warmUp(serif), "text/html", "utf-8", base)
    }

    /** 滚动停下一会儿才会发来位置，离开时可能还有一次没发：主动问一下。没有时回答 null。 */
    fun askPosition(onAnswer: (JSONObject?) -> Unit) {
        if (webMode) return onAnswer(null)
        evaluateJavascript("window.Reader&&Reader.where?Reader.where():''") { result ->
            onAnswer((JSONTokener(result).nextValue() as? String)?.takeIf { it.isNotEmpty() }?.let(::JSONObject))
        }
    }

    fun showSite(url: String) {
        webMode = true
        // 原站没有夜间样式，交给 WebView 自动加深；是否生效跟随应用的日夜主题
        setAlgorithmicDarkening(true)
        settings.useWideViewPort = true
        loadUrl(url)
    }

    private fun setAlgorithmicDarkening(allowed: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            settings.isAlgorithmicDarkeningAllowed = allowed
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, allowed)
        }
    }

    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? =
        super.startActionMode(if (webMode || onAsk == null) callback else AskCallback(callback), type)

    /** 在系统的选字菜单里加一项，其余都交还给 WebView 自己处理。 */
    private inner class AskCallback(private val inner: ActionMode.Callback) : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean = inner.onCreateActionMode(mode, menu).also { addTo(menu) }

        // WebView 每次选区变化都会重建菜单
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = inner.onPrepareActionMode(mode, menu).also { addTo(menu) }

        private fun addTo(menu: Menu) {
            if (menu.findItem(R.id.reader_ask) == null) menu.add(Menu.NONE, R.id.reader_ask, 1, "问 AI")
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId != R.id.reader_ask) return inner.onActionItemClicked(mode, item)
            evaluateJavascript("String(window.getSelection())") { result ->
                val text = JSONTokener(result).nextValue() as? String
                if (!text.isNullOrBlank()) onAsk?.invoke(text.trim())
                mode.finish()
            }
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) = inner.onDestroyActionMode(mode)

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            if (inner is ActionMode.Callback2) inner.onGetContentRect(mode, view, outRect) else super.onGetContentRect(mode, view, outRect)
        }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScroll?.invoke(t, scrollRange)
    }

    private inner class Client : WebViewClient() {
        private var pageFailed = false

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val path = request.url.path ?: return null
            if (request.url.host == SITE_HOST && path.startsWith(ReaderHtml.ASSET_PATH)) return asset(path.removePrefix(ReaderHtml.ASSET_PATH))
            return if (webMode || request.isForMainFrame) null else ReaderResources.open(request)
        }

        private fun asset(name: String): WebResourceResponse? {
            val type = when (name) {
                "frame.css", "reader.css" -> "text/css"
                "reader.js" -> "text/javascript"
                else -> return null
            }
            return try {
                val content = if (name == "reader.js") ByteArrayInputStream(ReaderScript.bytes(context.assets)) else context.assets.open("reader/$name")
                WebResourceResponse(type, "utf-8", content)
            } catch (_: IOException) {
                null
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            val http = request.url.scheme == "http" || request.url.scheme == "https"
            if (webMode && http) return false
            onLink?.invoke(request.url)
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            pageFailed = false
            if (webMode) onWebPage?.invoke(url, true, false)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (warming && ReaderHtml.ASSET_PATH.trimEnd('/') !in url) {
                warming = false
                view.clearHistory()
            }
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (webMode) onWebPage?.invoke(url, false, pageFailed)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) pageFailed = true
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
            if (request.isForMainFrame) pageFailed = true
        }

        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            WebViewPool.discard(this@ReaderWebView)
            onRendererGone?.invoke()
            return true // 内存不足时系统会杀掉渲染进程，重新加载即可，不能让应用跟着崩
        }
    }

    private companion object {
        val SITE_HOST: String? = Uri.parse(SCP_SITE_URL).host
    }
}

/** 始终备着一个建好的 WebView，打开文章时省掉一两百毫秒的初始化。只在主线程使用。 */
object WebViewPool {
    private var spare: ReaderWebView? = null

    /** 渲染进程已经用过中文字体；所有 WebView 共用一个渲染进程，做一次就够。 */
    private var warmed = false
    private const val LAST_WORDS = 500L

    /** 等首帧或转场动画过后、主线程空闲时再建。 */
    fun prewarmWhenIdle() {
        Looper.myQueue().addIdleHandler {
            if (spare == null) spare = ReaderWebView(MutableContextWrapper(ScpApplication.context)).also {
                if (!warmed) it.warmUp(AppSettings.state.value.reader.serif)
                warmed = true
            }
            false
        }
    }

    fun obtain(context: Context): ReaderWebView {
        val view = spare?.also { spare = null } ?: ReaderWebView(MutableContextWrapper(context))
        (view.context as MutableContextWrapper).baseContext = context
        prewarmWhenIdle()
        return view
    }

    /** 离开阅读页：先问页面最后读到哪里，得到回答再销毁；页面没有回应也不会一直留着。 */
    fun release(view: ReaderWebView, onPosition: (JSONObject) -> Unit) {
        detach(view)
        var alive = true
        val finish = Runnable {
            if (alive) destroy(view)
            alive = false
        }
        view.askPosition { position ->
            if (alive && position != null) onPosition(position)
            finish.run()
        }
        // View.postDelayed 在视图移出窗口后不会执行
        Handler(Looper.getMainLooper()).postDelayed(finish, LAST_WORDS)
    }

    /** 登录页等没有阅读位置的地方，直接销毁。 */
    fun release(view: ReaderWebView) {
        detach(view)
        destroy(view)
    }

    private fun detach(view: ReaderWebView) {
        view.onScroll = null
        view.onMessage = null
        view.onLink = null
        view.onWebPage = null
        view.onRendererGone = null
        view.onAsk = null
    }

    private fun destroy(view: ReaderWebView) {
        view.stopLoading()
        view.destroy()
        // 渲染进程里的回调可能晚一点才放开这个 WebView，先让它不再牵着 Activity
        (view.context as? MutableContextWrapper)?.baseContext = ScpApplication.context
    }

    /** 内存紧张时交出备用的那个，下次回到应用或打开文章后再备。 */
    internal fun releaseSpare() {
        spare?.destroy()
        spare = null
    }

    /** 所有 WebView 共用一个渲染进程，它没了，备用的那个也不能再用。 */
    internal fun discard(view: ReaderWebView) {
        warmed = false
        if (spare === view) {
            spare = null
            view.destroy()
        }
    }
}
