package info.free.scp.ui.user

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.data.ai.AiSettings
import info.free.scp.data.settings.AppSettings
import info.free.scp.ui.common.GroupCard
import info.free.scp.ui.common.GroupLabel
import info.free.scp.ui.common.ListScreen
import info.free.scp.ui.common.RowDivider
import info.free.scp.ui.common.ScpConfirmDialog
import info.free.scp.ui.common.SwitchRow
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.Route
import info.free.scp.ui.reader.ReaderStyleControls
import info.free.scp.ui.reader.isLoggedIn
import info.free.scp.ui.reader.logOutWeb

@Composable
fun SettingsScreen() {
    val settings by AppSettings.state.collectAsStateWithLifecycle()
    val ai by AiSettings.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    var loggedIn by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        loggedIn = isLoggedIn(AppSettings.webCredentials.cookie)
        onPauseOrDispose { }
    }
    var loggingOut by remember { mutableStateOf(false) }

    ListScreen("设置") {
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GroupLabel("主题与排版")
                GroupCard {
                    ReaderStyleControls(settings, showWidth = true)
                    RowDivider()
                    SwitchRow("跟随壁纸取色", "关闭时使用基金会绿", settings.dynamicColor) { AppSettings.update { copy(dynamicColor = it) } }
                }
                GroupLabel("目录")
                GroupCard {
                    SwitchRow("隐藏已读文档", "目录列表里不再显示已读过的文档", settings.hideRead) {
                        AppSettings.update { copy(hideRead = it) }
                    }
                }
                GroupLabel("AI")
                GroupCard {
                    EntryRow(null, "AI 功能", if (ai.ready) "${ai.provider.label} · ${ai.current.model}" else "智能搜索和文章解读，需要自己的 API 密钥") {
                        navigator.push(Route.AiSettings)
                    }
                }
                GroupLabel("联网")
                GroupCard {
                    SwitchRow("移动网络下预加载下一篇", "读到一半时提前准备下一篇。省电、省流量模式下不会联网准备", settings.prefetchOnMobile) {
                        AppSettings.update { copy(prefetchOnMobile = it) }
                    }
                    RowDivider()
                    if (loggedIn) EntryRow(null, "退出 Wikidot 登录", "已登录，可以查看讨论区") { loggingOut = true }
                    else EntryRow(null, "登录 Wikidot", "查看文章评论需要登录") { navigator.push(Route.WebLogin) }
                }
            }
        }
    }
    if (loggingOut) {
        ScpConfirmDialog("退出登录", "会清除应用内保存的网页登录状态。", "退出", "取消", onConfirm = {
            logOutWeb(context)
            loggedIn = false
            loggingOut = false
        }, onDismiss = { loggingOut = false })
    }
}
