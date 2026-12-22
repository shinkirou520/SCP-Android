package info.free.scp.ui.user

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.data.settings.AppSettings
import info.free.scp.service.FeedApiEndpoint
import info.free.scp.ui.LocalSnackbar
import info.free.scp.ui.common.GroupCard
import info.free.scp.ui.common.GroupLabel
import info.free.scp.ui.common.ListScreen
import info.free.scp.ui.common.RowDivider
import info.free.scp.ui.common.ScpConfirmDialog
import info.free.scp.ui.common.ScpInputDialog
import info.free.scp.ui.common.SwitchRow
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.Route
import info.free.scp.ui.reader.ReaderStyleControls
import info.free.scp.ui.reader.isLoggedIn
import info.free.scp.ui.reader.logOutWeb
import info.free.scp.util.PreferenceUtil
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen() {
    val settings by AppSettings.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var loggedIn by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        loggedIn = isLoggedIn(AppSettings.webCredentials.cookie)
        onPauseOrDispose { }
    }
    var apiUrl by remember { mutableStateOf(PreferenceUtil.getApiUrl().toString()) }
    var editingApi by remember { mutableStateOf(false) }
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
                GroupLabel("联网")
                GroupCard {
                    if (loggedIn) EntryRow(null, "退出 Wikidot 登录", "已登录，可以查看讨论区") { loggingOut = true }
                    else EntryRow(null, "登录 Wikidot", "查看文章评论需要登录") { navigator.push(Route.WebLogin) }
                    RowDivider()
                    EntryRow(null, "接口地址", apiUrl) { editingApi = true }
                }
            }
        }
    }
    if (editingApi) {
        ScpInputDialog("接口地址", "留空恢复默认", apiUrl, "保存", "取消", onConfirm = { input ->
            editingApi = false
            val text = input.trim()
            if (text.isEmpty() || FeedApiEndpoint.parse(text) != null) {
                PreferenceUtil.setApiUrl(text)
                apiUrl = PreferenceUtil.getApiUrl().toString()
            } else scope.launch { snackbar.showSnackbar("地址格式不对，需要以 https:// 开头") }
        }, onDismiss = { editingApi = false })
    }
    if (loggingOut) {
        ScpConfirmDialog("退出登录", "会清除应用内保存的网页登录状态。", "退出", "取消", onConfirm = {
            logOutWeb(context)
            loggedIn = false
            loggingOut = false
        }, onDismiss = { loggingOut = false })
    }
}
