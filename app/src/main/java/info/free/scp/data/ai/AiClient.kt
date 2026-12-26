package info.free.scp.data.ai

import info.free.scp.service.HttpManager
import info.free.scp.service.fetch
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
data class AiReply(val text: String, val usage: AiUsage, val effort: String?, val truncated: Boolean)

/** 向当前服务商发请求，流式接收。协程取消时请求立刻断开，不再继续计费。 */
class AiClient(private val http: OkHttpClient = shared, private val pause: suspend (Long) -> Unit = { delay(it) }) {

    /** [effort] 是想要的强度，按当前模型支持的档位折算。[onText] 在网络线程上调用，参数是到目前为止的全部文字。 */
    suspend fun complete(config: AiConfig, effort: String, prompt: AiPrompt, onText: (String) -> Unit = {}): AiReply {
        val provider = config.provider
        val access = config.current
        if (access.key.isBlank()) throw AiException("还没有填写 ${provider.label} 的 API 密钥")
        if (access.model.isBlank()) throw AiException("还没有选择模型")
        val model = "${access.host}|${access.model}"
        val memory = "$model|$effort"
        val steps = AiProtocol.ladder(config.level(effort), access.info)
        var fallback = provider == AiProvider.ANTHROPIC && access.host == provider.host && model !in withoutFallback
        var step = (accepted[memory] ?: 0).coerceAtMost(steps.lastIndex)
        var retries = 0
        while (true) {
            var started = false
            // 资料可能有几十万字，拼成 JSON 不能占着界面线程
            val request = withContext(Dispatchers.Default) { AiProtocol.request(provider, access, prompt, steps[step], fallback) }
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
                if (provider == AiProvider.ANTHROPIC && !fallback) withoutFallback += model
                return AiReply(stream.text.toString(), stream.usage, steps[step], stream.truncated)
            } catch (rejected: Rejected) {
                if (step < steps.lastIndex && AiProtocol.rejectsEffort(rejected.status, rejected.body)) {
                    step++
                    continue
                }
                if (fallback && rejected.status == 400) {
                    fallback = false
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

    suspend fun models(config: AiConfig): List<ModelInfo> {
        val request = AiProtocol.modelsRequest(config.provider, config.current)
        try {
            return http.newCall(request).fetch { response ->
                val body = response.body.string()
                if (!response.isSuccessful) throw AiException(AiProtocol.failure(response.code, body, config.current.key))
                AiProtocol.models(config.provider, body)
            }
        } catch (known: AiException) {
            throw known
        } catch (_: IOException) {
            throw AiException("连接不上 ${request.url.host}，请检查网络")
        }
    }

    /**
     * 查出当前模型支持哪些思考强度。接口有说明时直接用；没有说明时逐档发一条极短的请求，
     * 看哪些被接受。被拒绝的不收费，被接受的最多输出十几个 token。
     */
    suspend fun inspect(config: AiConfig): ModelInfo {
        val provider = config.provider
        val access = config.current
        val info = access.info ?: try {
            models(config).firstOrNull { it.id == access.model }
        } catch (_: AiException) {
            null // 有的兼容服务没有模型列表，不影响往下试
        } ?: ModelInfo(access.model)
        if (info.style != null) return info
        var names = AiProtocol.candidates(provider)
        if (provider == AiProvider.OPENAI) {
            // 先故意写错：能校验的服务会报错，往往还会列出可用的写法；照收不误的，试了也说明不了什么
            val answer = probe(provider, access, "unknown")
                ?: return info.copy(style = ThinkingStyle.UNCHECKED, levels = listOf(Effort.LOW, Effort.MEDIUM, Effort.HIGH))
            val listed = AiProtocol.listed(answer)
            if (listed.isNotEmpty()) {
                if (access.model in answer) return info.copy(style = ThinkingStyle.LEVELS, levels = Effort.sorted(listed))
                names = listed
            }
        }
        val accepted = ArrayList<String>()
        for (name in Effort.sorted(names).asReversed()) {
            val answer = probe(provider, access, name)
            if (answer == null) accepted += name
            else {
                // 报错里点名了这个模型，列出的就是它的全部档位，不用再试
                val listed = AiProtocol.listed(answer)
                if (listed.isNotEmpty() && access.model in answer) return info.copy(style = ThinkingStyle.LEVELS, levels = Effort.sorted(listed))
            }
        }
        return if (accepted.isEmpty()) AiProtocol.withoutLevels(provider, info)
        else info.copy(style = ThinkingStyle.LEVELS, levels = Effort.sorted(accepted))
    }

    /** 试一个档位：接受时为 null，不支持时是报错的原文，其他问题抛出异常。 */
    private suspend fun probe(provider: AiProvider, access: AiAccess, effort: String): String? {
        val request = AiProtocol.request(provider, access.copy(info = null), AiPrompt("只回复一个字。", "测试", "好"), effort, limit = PROBE_OUTPUT)
        var retries = 0
        while (true) {
            val (status, body, wait) = try {
                http.newCall(request).fetch { response ->
                    if (response.isSuccessful) null
                    else Triple(response.code, response.body.string(), response.header("retry-after")?.toLongOrNull())
                } ?: return null
            } catch (_: IOException) {
                throw AiException("连接不上 ${request.url.host}，请检查网络")
            }
            if (AiProtocol.hitsLimit(status, body)) return null
            if (AiProtocol.rejectsEffort(status, body)) return body
            val seconds = wait ?: (4L shl retries)
            if ((status != 429 && status < 500) || retries == PROBE_RETRIES || seconds > LONGEST_WAIT) {
                throw AiException(AiProtocol.failure(status, body, access.key))
            }
            retries++
            pause(seconds * 1000)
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
        private const val PROBE_OUTPUT = 16

        /** 免费额度每分钟只能发几条，要多等几次。 */
        private const val PROBE_RETRIES = 3
        private const val SHOW_EVERY = 80_000_000L

        /** 记住每个模型接受到哪一档，不必每次都先被拒绝一回。 */
        private val accepted = ConcurrentHashMap<String, Int>()

        /** 不支持自动换模型回答的模型。 */
        private val withoutFallback: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /**
         * 思考时可能几分钟没有任何输出，读取时限要放长，断线由 ping 发现。
         * 不跟随跳转，密钥不会被带到别的地址；不用缓存，正文和回答不落盘。
         */
        private val shared by lazy {
            HttpManager.client.newBuilder()
                .readTimeout(10, TimeUnit.MINUTES).callTimeout(0, TimeUnit.SECONDS).pingInterval(30, TimeUnit.SECONDS)
                .followRedirects(false).followSslRedirects(false).cache(null).build()
        }
    }
}
