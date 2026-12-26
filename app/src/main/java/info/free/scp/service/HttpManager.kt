package info.free.scp.service

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import info.free.scp.ScpApplication
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Response
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object HttpManager {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            // 网页最多等这么久。对方一直慢慢地吐数据时，只有读取时限是等不到头的
            .callTimeout(90, TimeUnit.SECONDS)
            .cache(Cache(File(ScpApplication.context.cacheDir, "http"), 64L * 1024 * 1024))
            .build()
    }

    fun isOnline(): Boolean {
        val connectivity = ScpApplication.context.getSystemService(ConnectivityManager::class.java) ?: return false
        return connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }
}

/** 协程取消时同时取消请求；失败和取消都会恢复协程，不会一直挂起。 */
/**
 * 发请求并读取响应，全程在 IO 线程。读取、提前关闭响应都会碰网络，在 Android 主线程上做会直接闪退，
 * 所以从界面发起的请求用这个，不要直接用 [await]。
 */
internal suspend fun <T> Call.fetch(read: (Response) -> T): T = withContext(Dispatchers.IO) { await().use(read) }

internal suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!continuation.isCancelled) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) =
            continuation.resume(response) { _, late, _ -> late.close() }
    })
}
