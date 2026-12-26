package info.free.scp.ui.common

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import info.free.scp.Startup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * 界面发起的工作。取消照常向上传递；读写数据库、文件时意料之外的异常交给 [onFailure]，不让应用闪退。
 */
internal fun ViewModel.launchGuarded(
    onFailure: (Exception) -> Unit = { Startup.report("没有读取成功：${it.message ?: it.javaClass.simpleName}") },
    block: suspend CoroutineScope.() -> Unit
): Job = viewModelScope.launch { guarded(onFailure) { coroutineScope(block) } }

internal suspend fun guarded(onFailure: (Exception) -> Unit, block: suspend () -> Unit) {
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Log.w("ScpUi", "Unexpected failure", failure)
        onFailure(failure)
    }
}
