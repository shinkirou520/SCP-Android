package info.free.scp

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.SCPConstants.SCP_SITE_URL
import info.free.scp.data.settings.AppSettings
import info.free.scp.ui.ScpApp
import info.free.scp.ui.reader.WebViewPool
import info.free.scp.ui.theme.AppTheme
import info.free.scp.util.PreferenceUtil
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** 小组件、浏览器或分享传进来、还没打开的文章链接。 */
    private val pendingLink = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val opened = SystemClock.uptimeMillis()
        // 用户数据通常几十毫秒就绪，这段时间留在启动画面，不闪一下占位页；恢复备份时间长，换成有说明的页面
        installSplashScreen().setKeepOnScreenCondition { !Startup.ready.value && SystemClock.uptimeMillis() - opened < 600 }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            pendingLink.value = linkFrom(intent)
            Startup.scope.launch {
                Startup.awaitUserData()
                PreferenceUtil.addPoints(1) // 每次启动 +1，沿用原版规则
                Startup.awaitAll()
                delay(UPDATE_CHECK_DELAY) // 先让首页的内容加载完
                ScpApplication.dataUpdates.check()
            }
        }
        setContent {
            val settings by AppSettings.state.collectAsStateWithLifecycle()
            // 日夜切换不重建 Activity，状态栏图标的深浅要跟着改一次
            val dark = isSystemInDarkTheme()
            LaunchedEffect(dark) { enableEdgeToEdge() }
            AppTheme(dark, settings.dynamicColor) {
                ScpApp(pendingLink) { pendingLink.value = null }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // 在后台时可能因为内存紧张交还了，回来再备一个
        window.decorView.post(WebViewPool::prewarmWhenIdle)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        linkFrom(intent)?.let { pendingLink.value = it }
    }

    companion object {
        const val EXTRA_LINK = "link"
        private const val UPDATE_CHECK_DELAY = 3_000L

        private val sharedLink = Regex("https?://scp-wiki-cn\\.wikidot\\.com/[^\\s#?]+", RegexOption.IGNORE_CASE)

        internal fun linkFrom(intent: Intent?): String? = when (intent?.action) {
            Intent.ACTION_VIEW -> findLink(intent.dataString)
            Intent.ACTION_SEND -> findLink(intent.getStringExtra(Intent.EXTRA_TEXT))
            else -> intent?.getStringExtra(EXTRA_LINK)
        }

        internal fun findLink(text: String?): String? =
            text?.let { sharedLink.find(it)?.value }?.drop(SCP_SITE_URL.length)?.let { "/" + it.trimStart('/') }
                ?.takeIf { it.length > 1 }
    }
}
