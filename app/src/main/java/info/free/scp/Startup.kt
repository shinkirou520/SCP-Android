package info.free.scp

import android.content.Context
import android.os.SystemClock
import android.util.Log
import info.free.scp.data.backup.AndroidAppDataBackupRepository
import info.free.scp.data.settings.AppSettings
import info.free.scp.data.update.UpdateDatabases
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 冷启动工作，全部在 IO 线程，分三步，各自就绪：
 * 1. 用户数据：恢复待导入的备份，迁移旧设置。只有这一步要让界面等，备份会替换偏好和用户数据库，必须先于任何读取。
 * 2. 目录库：安装更新或内置目录。首次安装要几秒，界面先显示，目录相关的内容等 [awaitCatalog]。
 * 3. 正文库：安装整库、检查能否打开，和目录库同时进行，等 [awaitDetail]。
 *
 * 数据仓库在对应的一步完成之后才打开数据库，因此不会碰到正在替换的文件。
 */
object Startup {
    /** 不随界面结束的工作用的作用域。漏接的异常记下来并告诉用户，不让整个应用退出；内存不足一类的错误照常崩溃。 */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, failure ->
        if (failure !is Exception) throw failure
        Log.e(LOG, "Unhandled background failure", failure)
        report("有一项操作没有完成：${failure.message ?: failure.javaClass.simpleName}")
    })

    private class Step(val name: String) {
        val ready = MutableStateFlow(false)
        suspend fun await() {
            ready.first { it }
        }
    }

    private val userData = Step("user data")
    private val catalog = Step("catalog")
    private val detail = Step("detail")

    /** 用户数据已经就位，界面可以显示和操作。 */
    val ready = userData.ready.asStateFlow()
    val catalogReady = catalog.ready.asStateFlow()

    /** 恢复、更新过程中需要告诉用户的事，界面显示后清空。 */
    private val mutableMessages = MutableStateFlow<List<String>>(emptyList())
    val messages = mutableMessages.asStateFlow()

    suspend fun awaitUserData() = userData.await()
    suspend fun awaitCatalog() = catalog.await()
    suspend fun awaitDetail() = detail.await()
    suspend fun awaitAll() = listOf(userData, catalog, detail).forEach { it.await() }

    internal fun run(context: Context) {
        val started = SystemClock.elapsedRealtime()

        /** 出错也算就绪：后面的读取会拿到空结果或联网，不能让界面一直等。 */
        fun finish(step: Step, onFailure: String, work: () -> Unit) = try {
            work()
        } catch (failure: Exception) {
            Log.w(LOG, "Cold start failed: ${step.name}", failure)
            report(onFailure)
        } finally {
            Log.i(LOG, "${step.name} ready after ${SystemClock.elapsedRealtime() - started} ms")
            step.ready.value = true
        }

        scope.launch(Dispatchers.IO) {
            finish(userData, "用户数据恢复未完成，请重启应用以重试回滚") {
                try {
                    AndroidAppDataBackupRepository(context).restoreAtColdStart(::report)
                } finally {
                    AppSettings.migrateCredentials()
                }
            }
            val databases = UpdateDatabases(context)
            databases.clearLeftovers()
            launch { finish(detail, DATABASE_FAILURE) { databases.installDetailAtColdStart(::report) } }
            finish(catalog, DATABASE_FAILURE) { databases.installCatalogAtColdStart(::report) }
        }
    }

    /** 在底部提示一次。页面已经离开、但结果仍要告诉用户时用。 */
    fun report(message: String) = mutableMessages.update { if (message in it) it else it + message }

    fun clearMessages() {
        mutableMessages.value = emptyList()
    }

    private const val LOG = "ScpStartup"
    private const val DATABASE_FAILURE = "启动准备未完成，请检查可用空间后重启应用"
}
