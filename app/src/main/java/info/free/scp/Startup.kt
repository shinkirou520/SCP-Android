package info.free.scp

import android.content.Context
import android.util.Log
import info.free.scp.data.backup.AndroidAppDataBackupRepository
import info.free.scp.data.settings.AppSettings
import info.free.scp.data.update.UpdateDatabases
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 冷启动工作：恢复待导入的备份、安装或更新目录库。放在 IO 线程，界面先显示。
 * 数据仓库在 [await] 之后才打开数据库，因此不会和文件替换抢时间。
 */
object Startup {
    /** 不随界面结束的工作用的作用域。漏接的异常记下来并告诉用户，不让整个应用退出；内存不足一类的错误照常崩溃。 */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, failure ->
        if (failure !is Exception) throw failure
        Log.e("ScpStartup", "Unhandled background failure", failure)
        report("有一项操作没有完成：${failure.message ?: failure.javaClass.simpleName}")
    })
    private val finished = CompletableDeferred<Unit>()
    private val mutableReady = MutableStateFlow(false)
    val ready = mutableReady.asStateFlow()

    /** 恢复、更新过程中需要告诉用户的事，界面显示后清空。 */
    private val mutableMessages = MutableStateFlow<List<String>>(emptyList())
    val messages = mutableMessages.asStateFlow()

    suspend fun await() = finished.await()

    internal fun run(context: Context) {
        scope.launch(Dispatchers.IO) {
            try {
                // 备份会替换 app.xml / level.xml，必须先于任何偏好读取
                AndroidAppDataBackupRepository(context).restoreAtColdStart(::report)
            } catch (failure: Exception) {
                Log.w("ScpBackup", "Cold-start restore recovery failed", failure)
                report("用户数据恢复未完成，请重启应用以重试回滚")
            }
            try {
                UpdateDatabases(context).installAtColdStart(::report)
                AppSettings.migrateCredentials()
            } catch (failure: Exception) {
                Log.w("ScpStartup", "Cold-start preparation failed", failure)
                report("启动准备未完成，请检查可用空间后重启应用")
            } finally {
                mutableReady.value = true
                finished.complete(Unit)
            }
        }
    }

    /** 在底部提示一次。页面已经离开、但结果仍要告诉用户时用。 */
    fun report(message: String) = mutableMessages.update { if (message in it) it else it + message }

    fun clearMessages() {
        mutableMessages.value = emptyList()
    }
}
