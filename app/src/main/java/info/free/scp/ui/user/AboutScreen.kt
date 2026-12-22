package info.free.scp.ui.user

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import info.free.scp.BuildConfig
import info.free.scp.SCPConstants.SCP_SITE_URL
import info.free.scp.ui.common.GroupCard
import info.free.scp.ui.common.GroupLabel
import info.free.scp.ui.common.ListScreen
import info.free.scp.ui.common.RowDivider
import info.free.scp.util.CrashLogStore
import info.free.scp.util.copyText
import info.free.scp.util.openInBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AboutScreen() {
    val context = LocalContext.current
    val crash by produceState<String?>(null) {
        value = withContext(Dispatchers.IO) { CrashLogStore.forContext(context).readLatest() }
    }
    ListScreen("关于", subtitle = "版本 ${BuildConfig.VERSION_NAME}") {
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GroupLabel("内容与版权")
                GroupCard {
                    Text(
                        "全部文档来自 SCP 基金会中文站，除特别注明外，以 CC BY-SA 3.0 协议授权。" +
                            "转载或改编请注明作者和出处，并以相同协议发布。",
                        Modifier.fillMaxWidth().padding(16.dp), style = MaterialTheme.typography.bodyMedium
                    )
                    RowDivider()
                    EntryRow(null, "SCP 基金会中文站", "scp-wiki-cn.wikidot.com") { context.openInBrowser(SCP_SITE_URL) }
                    RowDivider()
                    EntryRow(null, "授权指南") { context.openInBrowser("$SCP_SITE_URL/licensing-guide") }
                    RowDivider()
                    EntryRow(null, "CC BY-SA 3.0 协议") {
                        context.openInBrowser("https://creativecommons.org/licenses/by-sa/3.0/deed.zh")
                    }
                }
                GroupLabel("项目")
                GroupCard {
                    Text(
                        "自用版本，基于 zhufree 的开源项目 SCP-Android 重写界面与阅读页。",
                        Modifier.fillMaxWidth().padding(16.dp), style = MaterialTheme.typography.bodyMedium
                    )
                    RowDivider()
                    EntryRow(null, "原项目主页", "github.com/zhufree/SCP-Android") {
                        context.openInBrowser("https://github.com/zhufree/SCP-Android")
                    }
                }
                crash?.let { log ->
                    GroupLabel("诊断")
                    GroupCard {
                        EntryRow(null, "复制上次崩溃日志") { context.copyText(log) }
                        RowDivider()
                        EntryRow(null, "分享上次崩溃日志") {
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, log)
                            context.startActivity(Intent.createChooser(send, "分享崩溃日志"))
                        }
                    }
                }
            }
        }
    }
}
