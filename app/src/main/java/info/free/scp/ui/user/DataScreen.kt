package info.free.scp.ui.user

import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.ScpApplication
import info.free.scp.Startup
import info.free.scp.data.backup.AndroidAppDataBackupRepository
import info.free.scp.data.backup.BackupInfo
import info.free.scp.ui.common.Centered
import info.free.scp.ui.common.ScpActionSheet
import info.free.scp.ui.common.ScpConfirmDialog
import info.free.scp.ui.common.ScpTopBar
import info.free.scp.ui.common.SheetAction
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun DataScreen() {
    val updates = ScpApplication.dataUpdates
    val state by updates.state.collectAsStateWithLifecycle()
    var wifiOnly by remember { mutableStateOf(updates.wifiOnly) }
    var confirming by remember { mutableStateOf(false) }
    val navigator = LocalNavigator.current
    val context = LocalContext.current.applicationContext
    val backups = remember { AndroidAppDataBackupRepository(context) }

    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<List<BackupInfo>>(emptyList()) }
    var chosen by remember { mutableStateOf<BackupInfo?>(null) }
    var undoing by remember { mutableStateOf(false) }
    val previousAt by produceState<Long?>(null) { value = withContext(Dispatchers.IO) { backups.previousDataAt() } }

    // 用户离开这一页也要把文件写完，因此不用页面的协程作用域
    fun <T> fileOperation(success: (T) -> String, failure: String, operation: () -> Result<T>) {
        Startup.scope.launch {
            val message = withContext(Dispatchers.IO) { operation() }.fold(success) { "$failure：${it.message ?: "文件读写失败"}" }
            withContext(Dispatchers.Main) { context.toast(message) }
        }
    }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let { fileOperation<String>({ name -> "备份完成：$name" }, "备份失败") { backups.backupAppData(it) } }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) scope.launch {
            withContext(Dispatchers.IO) { backups.findBackups(uri) }.fold(
                { list -> if (list.size == 1) chosen = list.single() else found = list },
                { context.toast("没有找到备份：${it.message ?: "文件读取失败"}") }
            )
        }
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
                previousData = previousAt?.let { "换回 ${timeLabel(it)} 恢复备份之前的数据" },
                onUndoRestore = { undoing = true },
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
    if (found.isNotEmpty()) {
        ScpActionSheet("选择一份备份", found.map { info ->
            SheetAction(backupLabel(info), { chosen = info }, Icons.Outlined.Restore)
        }, onDismiss = { found = emptyList() })
    }
    chosen?.let { info ->
        ScpConfirmDialog("恢复备份", "${backupLabel(info)}\n\n$RESTORE_SCOPE\n\n校验通过后，下次启动应用时生效。现在的数据会留一份，之后可以撤销。",
            "恢复", "取消", onConfirm = {
                chosen = null
                fileOperation<Unit>({ "备份已通过校验，请关闭应用后重新打开" }, "恢复准备失败") { backups.restoreAppData(info) }
            }, onDismiss = { chosen = null }, destructive = true)
    }
    if (undoing) {
        ScpConfirmDialog("撤销上次恢复", "换回恢复备份之前的数据。\n\n$RESTORE_SCOPE\n\n下次启动应用时生效，换回之后还能再撤销一次。",
            "换回", "取消", onConfirm = {
                undoing = false
                fileOperation<Unit>({ "已准备好，请关闭应用后重新打开" }, "没能换回") { backups.restorePrevious() }
            }, onDismiss = { undoing = false }, destructive = true)
    }
}

private const val RESTORE_SCOPE = "会整个换掉：收藏和收藏夹、已读标记、待读、阅读历史、草稿、代号、职业和积分。\n不会改动：阅读设置、阅读位置、登录信息、AI 的密钥和解读记录、离线正文。"

private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

private fun timeLabel(time: Long): String = timeFormat.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))

private fun backupLabel(info: BackupInfo): String = when {
    !info.legacy -> "${timeLabel(info.createdAt)} 的备份"
    info.createdAt > 0 -> "旧版备份，${timeLabel(info.createdAt)}"
    else -> "旧版备份"
}
