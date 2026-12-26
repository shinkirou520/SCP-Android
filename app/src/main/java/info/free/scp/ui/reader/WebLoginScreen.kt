package info.free.scp.ui.reader

import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import info.free.scp.SCPConstants.SCP_SITE_URL
import info.free.scp.data.settings.AppSettings
import info.free.scp.data.settings.WebCredentials
import info.free.scp.ui.common.ScpTopBar
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.util.toast

/** 在中文站页面里登录 Wikidot，登录后的 Cookie 只存在本机，用来读讨论区。 */
@Composable
fun WebLoginScreen() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var loggedIn by remember { mutableStateOf(false) }
    val web = remember { WebViewPool.obtain(context) }
    DisposableEffect(web) {
        web.onWebPage = { url, busy, _ ->
            loading = busy
            // 登录过程会经过 www.wikidot.com，只认中文站自己的 Cookie
            if (!busy && url.startsWith("$SCP_SITE_URL/")) {
                val cookie = CookieManager.getInstance().getCookie(SCP_SITE_URL).orEmpty()
                if (isLoggedIn(cookie)) {
                    AppSettings.webCredentials = WebCredentials(cookie, web.settings.userAgentString)
                    loggedIn = true
                }
            }
        }
        web.showSite("$SCP_SITE_URL/forum/start")
        onDispose { }
    }
    BackHandler(enabled = web.canGoBack() && !loggedIn) { web.goBack() }
    Scaffold(topBar = {
        ScpTopBar(if (loggedIn) "已登录" else "登录 Wikidot", navigator::back,
            subtitle = if (loggedIn) "可以返回文章查看评论" else "点页面右上角的“登录”") {
            if (loggedIn) TextButton(onClick = navigator::back) { Text("完成") }
        }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            AndroidView(factory = { web }, onRelease = WebViewPool::release, modifier = Modifier.weight(1f).fillMaxWidth())
        }
    }
}

internal fun isLoggedIn(cookie: String): Boolean =
    cookie.split(';').any { it.trim().substringBefore('=') == "WIKIDOT_SESSION_ID" && it.substringAfter('=', "").isNotBlank() }

fun logOutWeb(context: android.content.Context) {
    CookieManager.getInstance().removeAllCookies(null)
    WebStorage.getInstance().deleteAllData()
    AppSettings.webCredentials = WebCredentials("", "")
    context.toast("已退出登录")
}
