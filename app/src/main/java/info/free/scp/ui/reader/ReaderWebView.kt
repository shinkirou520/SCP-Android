package info.free.scp.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import info.free.scp.SCPConstants.SCP_SITE_URL
import info.free.scp.ScpApplication
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** 整屏滚动的 WebView。外层只读取滚动位置，不参与布局，长文滚动时 Compose 不重组正文。 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class ReaderWebView(context: Context) : WebView(context) {
    /** (当前位置, 可滚动距离)，单位 px。 */
    var onScroll: ((Int, Int) -> Unit)? = null
    var onMessage: ((JSONObject) -> Unit)? = null
    var onLink: ((Uri) -> Unit)? = null
    var onWebPage: ((url: String, loading: Boolean) -> Unit)? = null
    var onRendererGone: (() -> Unit)? = null

    /** 网页模式：直接浏览原站，页面内跳转不拦截。 */
    var webMode = false
        private set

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

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScroll?.invoke(t, scrollRange)
    }

    private inner class Client : WebViewClient() {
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
                WebResourceResponse(type, "utf-8", context.assets.open("reader/$name"))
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
            if (webMode) onWebPage?.invoke(url, true)
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (webMode) onWebPage?.invoke(url, false)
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

/** 始终备着一个建好的 WebView，打开文章时省掉一两百毫秒的初始化。 */
object WebViewPool {
    private var spare: ReaderWebView? = null

    /** 等首帧或转场动画过后、主线程空闲时再建。 */
    fun prewarmWhenIdle() {
        Looper.myQueue().addIdleHandler {
            if (spare == null) spare = ReaderWebView(MutableContextWrapper(ScpApplication.context))
            false
        }
    }

    fun obtain(context: Context): ReaderWebView {
        val view = spare?.also { spare = null } ?: ReaderWebView(MutableContextWrapper(context))
        (view.context as MutableContextWrapper).baseContext = context
        prewarmWhenIdle()
        return view
    }

    fun release(view: ReaderWebView) {
        view.onScroll = null
        view.onMessage = null
        view.onLink = null
        view.onWebPage = null
        view.onRendererGone = null
        view.stopLoading()
        view.destroy()
    }

    /** 所有 WebView 共用一个渲染进程，它没了，备用的那个也不能再用。 */
    internal fun discard(view: ReaderWebView) {
        if (spare === view) {
            spare = null
            view.destroy()
        }
    }
}
