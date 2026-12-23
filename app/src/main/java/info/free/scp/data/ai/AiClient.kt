package info.free.scp.data.ai

import info.free.scp.service.HttpManager
import info.free.scp.service.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** [message] 是可以直接给用户看的说明。 */
class AiException(message: String) : IOException(message)

/** [effort] 是实际用上的思考强度；模型不支持调节时为 null。 */
data class AiReply(val text: String, val usage: AiUsage, val effort: Effort?, val truncated: Boolean)

/** 向当前服务商发请求，流式接收。协程取消时请求立刻断开，不再继续计费。 */
class AiClient(private val http: OkHttpClient = shared, private val pause: suspend (Long) -> Unit = { delay(it) }) {

    /** [onText] 在网络线程上调用，参数是到目前为止的全部文字。 */
    suspend fun complete(config: AiConfig, effort: Effort, prompt: AiPrompt, onText: (String) -> Unit = {}): AiReply {
        val provider = config.provider
        val access = config.current
        if (access.key.isBlank()) throw AiException("还没有填写 ${provider.label} 的 API 密钥")
        val memory = "${access.host}|${access.model}|$effort"
        val steps = AiProtocol.ladder(effort)
        var step = accepted[memory] ?: 0
        var retries = 0
        while (true) {
            var started = false
            val request = AiProtocol.request(provider, access, prompt, steps[step])
            try {
                val stream = stream(http.newCall(request), provider) {
                    started = true
                    onText(it)
                }
                stream.failure?.let { throw AiException(it) }
                if (stream.text.isBlank()) {
                    throw AiException(if (stream.truncated) "思考用完了输出长度，没有写出内容，请调低思考强度" else "接口没有返回内容，请检查接口地址和模型")
                }
                accepted[memory] = step
                return AiReply(stream.text.toString(), stream.usage, steps[step], stream.truncated)
            } catch (rejected: Rejected) {
                if (step < steps.lastIndex && AiProtocol.rejectsEffort(rejected.status, rejected.body)) {
                    step++
                    continue
                }
                val busy = rejected.status == 429 || rejected.status >= 500
                val wait = rejected.retryAfter ?: (2L shl retries)
                if (busy && retries < RETRIES && wait <= LONGEST_WAIT) {
                    retries++
                    pause(wait * 1000)
                    continue
                }
                throw AiException(AiProtocol.failure(rejected.status, rejected.body, access.key))
            } catch (known: AiException) {
                throw known
            } catch (_: IOException) {
                if (!started && retries < RETRIES) {
                    retries++
                    pause(1000)
                    continue
                }
                throw AiException(if (started) "连接中断，回答没有写完" else "连接不上 ${request.url.host}，请检查网络")
            }
        }
    }

    suspend fun models(config: AiConfig): List<String> {
        val request = AiProtocol.modelsRequest(config.provider, config.current)
        try {
            return http.newCall(request).await().use { response ->
                val body = withContext(Dispatchers.IO) { response.body.string() }
                if (!response.isSuccessful) throw AiException(AiProtocol.failure(response.code, body, config.current.key))
                AiProtocol.models(config.provider, body)
            }
        } catch (known: AiException) {
            throw known
        } catch (_: IOException) {
            throw AiException("连接不上 ${request.url.host}，请检查网络")
        }
    }

    private class Rejected(val status: Int, val body: String, val retryAfter: Long?) : IOException()

    private suspend fun stream(call: Call, provider: AiProvider, onText: (String) -> Unit): AiStream =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        Result.success(response.use(::read))
                    } catch (failure: IOException) {
                        Result.failure(failure)
                    } catch (failure: RuntimeException) {
                        Result.failure(IOException(failure))
                    }
                    result.fold(continuation::resume, continuation::resumeWithException)
                }

                private fun read(response: Response): AiStream {
                    if (!response.isSuccessful) {
                        throw Rejected(response.code, response.body.string(), response.header("retry-after")?.toLongOrNull())
                    }
                    val stream = AiStream()
                    val source = response.body.source()
                    var shown = System.nanoTime() - SHOW_EVERY - 1
                    while (continuation.isActive && stream.failure == null) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val before = stream.text.length
                        AiProtocol.read(provider, line.substring(5).trim(), stream)
                        val now = System.nanoTime()
                        if (stream.text.length > before && now - shown > SHOW_EVERY && continuation.isActive) {
                            shown = now
                            onText(stream.text.toString())
                        }
                    }
                    return stream
                }
            })
        }

    companion object {
        private const val RETRIES = 2
        private const val LONGEST_WAIT = 20L
        private const val SHOW_EVERY = 80_000_000L

        /** 记住每个模型接受到哪一档，不必每次都先被拒绝一回。 */
        private val accepted = ConcurrentHashMap<String, Int>()

        /**
         * 思考时可能几分钟没有任何输出，读取时限要放长，断线由 ping 发现。
         * 不跟随跳转，密钥不会被带到别的地址；不用缓存，正文和回答不落盘。
         */
        private val shared by lazy {
            HttpManager.client.newBuilder()
                .readTimeout(10, TimeUnit.MINUTES).pingInterval(30, TimeUnit.SECONDS)
                .followRedirects(false).followSslRedirects(false).cache(null).build()
        }
    }
}
