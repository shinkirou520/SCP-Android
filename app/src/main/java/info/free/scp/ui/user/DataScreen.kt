package info.free.scp.ui.user

import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.ScpApplication
import info.free.scp.Startup
import info.free.scp.data.backup.AndroidAppDataBackupRepository
import info.free.scp.ui.common.Centered
import info.free.scp.ui.common.ScpConfirmDialog
import info.free.scp.ui.common.ScpTopBar
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DataScreen() {
    val updates = ScpApplication.dataUpdates
    val state by updates.state.collectAsStateWithLifecycle()
    var wifiOnly by remember { mutableStateOf(updates.wifiOnly) }
    var confirming by remember { mutableStateOf(false) }
    val navigator = LocalNavigator.current
    val context = LocalContext.current.applicationContext
    val backups = remember { AndroidAppDataBackupRepository(context) }

    // 用户离开这一页也要把文件写完，因此不用页面的协程作用域
    fun fileOperation(success: String, failure: String, operation: () -> Result<Unit>) {
        Startup.scope.launch {
            val error = withContext(Dispatchers.IO) { operation() }.exceptionOrNull()
            withContext(Dispatchers.Main) { context.toast(if (error == null) success else "$failure：${error.message ?: "文件读写失败"}") }
        }
    }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let { fileOperation("备份完成", "备份失败") { backups.backupAppData(it) } }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let { fileOperation("备份已通过校验，下次冷启动时恢复", "恢复准备失败") { backups.restoreAppData(it) } }
    }

    LifecycleStartEffect(Unit) {
        updates.refresh()
        onStopOrDispose { }
    }
    val window = LocalActivity.current?.window
    DisposableEffect(state.transfer != null) {
        if (state.transfer != null) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    Scaffold(
        topBar = { ScpTopBar("本地数据", navigator::back) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Centered(padding) {
            DownloadScreen(
                updateState = state,
                onCheckUpdate = { if (updates.canConfirmCachedCatalog()) confirming = true else updates.check(manual = true) },
                wifiOnly = wifiOnly,
                onWifiOnlyChange = {
                    wifiOnly = it
                    updates.wifiOnly = it
                },
                onInstallPart = { updates.installPart(it) },
                onInstallAllParts = { updates.installAllParts() },
                onCancelDownload = { updates.cancelDownload() },
                onBackup = { backup.launch(null) },
                onRestore = { restore.launch(null) },
                modifier = Modifier.padding(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding())
            )
        }
    }
    if (confirming) {
        ScpConfirmDialog("使用计费网络下载", "目录版本 ${state.catalogOffer}，现在下载吗？", "下载", "取消", onConfirm = {
            confirming = false
            updates.downloadCatalog()
        }, onDismiss = { confirming = false })
    }
}
