package info.free.scp.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** 一问一答。追问时把前面几轮一起带上。 */
data class AiTurn(val question: String, val answer: String)

/**
 * [material] 是篇幅大、几次请求都相同的部分（文章、标签表），放在最前面，服务商可以按缓存计费。
 */
data class AiPrompt(val system: String, val material: String, val question: String, val history: List<AiTurn> = emptyList())

data class AiUsage(val input: Int = 0, val output: Int = 0, val cached: Int = 0) {
    operator fun plus(other: AiUsage) = AiUsage(input + other.input, output + other.output, cached + other.cached)
}

/** 流式响应读到哪里算哪里。 */
internal class AiStream {
    val text = StringBuilder()
    var usage = AiUsage()
    var truncated = false
    /** 服务端主动结束：拒答、安全过滤或流里的错误。 */
    var failure: String? = null
}

/**
 * 一家服务商的请求和响应格式。只做转换，不发请求。加一家服务时实现这个接口，再登记到 [AiProtocol.of]。
 */
internal interface ProviderProtocol {
    /** 提问的地址，接在接口地址后面。 */
    fun path(access: AiAccess): String
    val modelsPath: String

    /** 列表和流式输出需要的查询参数。 */
    val query: Map<String, String> get() = emptyMap()
    val modelsQuery: Map<String, String> get() = emptyMap()

    fun authorize(request: Request.Builder, key: String): Request.Builder
    fun body(ask: AiAsk): JsonObject

    /** 流里的一个事件。 */
    fun read(event: JsonObject, into: AiStream)

    /** 协议里有过的思考档位写法。具体模型支持哪些，要逐个试过才知道。 */
    val efforts: List<String>

    /** 模型列表在响应里的位置。 */
    val modelsKey: String get() = "data"
    fun order(models: List<JsonObject>): List<JsonObject> = models
    fun model(entry: JsonObject): ModelInfo?

    /** 一档都不接受的模型怎么调节。 */
    fun withoutLevels(info: ModelInfo): ModelInfo = info.copy(style = ThinkingStyle.FIXED)
}

/**
 * 一次提问。[fallback]：恐怖、武器等题材可能被安全分类器误拦，Anthropic 官方接口可以自动换一个模型回答。
 * 列表里查不到哪些模型支持，先带上，被拒绝再去掉。[limit] 只在试探档位时用，限制输出长度。[official]：用的是官方接口地址。
 */
internal class AiAsk(
    val access: AiAccess, val prompt: AiPrompt, val effort: String?, val fallback: Boolean, val limit: Int?, val official: Boolean
) {
    fun dialogue(): List<Pair<String, String>> =
        prompt.history.flatMap { listOf("user" to it.question, "assistant" to it.answer) } + ("user" to prompt.question)
}

/** 三种协议共用的部分：地址、密钥、错误信息，和按服务商分派。 */
internal object AiProtocol {
    private val jsonType = "application/json".toMediaType()

    private fun of(provider: AiProvider): ProviderProtocol = when (provider) {
        AiProvider.ANTHROPIC -> AnthropicProtocol
        AiProvider.OPENAI -> OpenAiProtocol
        AiProvider.GEMINI -> GeminiProtocol
    }

    fun request(
        provider: AiProvider, access: AiAccess, prompt: AiPrompt, effort: String?, fallback: Boolean = false, limit: Int? = null
    ): Request {
        val protocol = of(provider)
        val body = protocol.body(AiAsk(access, prompt, effort, fallback, limit, official = access.host == provider.host))
        return authorized(protocol, access, url(provider, access.host, protocol.path(access), protocol.query))
            .apply { if (fallback) header("anthropic-beta", "server-side-fallback-2026-07-01") }
            .post(body.toString().toRequestBody(jsonType)).build()
    }

    fun modelsRequest(provider: AiProvider, access: AiAccess): Request {
        val protocol = of(provider)
        return authorized(protocol, access, url(provider, access.host, protocol.modelsPath, protocol.modelsQuery)).build()
    }

    private fun url(provider: AiProvider, host: String, path: String, query: Map<String, String>): HttpUrl {
        val url = "${cleanHost(provider, host)}/$path".toHttpUrlOrNull() ?: throw AiException("接口地址不正确：$host")
        // 密钥跟着请求走，不能明文传输；本机调试除外
        if (!url.isHttps && url.host != "localhost" && url.host != "127.0.0.1") throw AiException("接口地址必须以 https:// 开头")
        return url.newBuilder().apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }.build()
    }

    private fun authorized(protocol: ProviderProtocol, access: AiAccess, url: HttpUrl): Request.Builder {
        // 请求头只能是可见的 ASCII，粘贴时混进来的字符在这里说清楚，否则 OkHttp 的异常会带上密钥原文
        if (access.key.any { it !in '!'..'~' }) throw AiException("密钥里有空格或中文字符，请重新粘贴")
        return protocol.authorize(Request.Builder().url(url), access.key)
    }

    /* ---------- 思考档位 ---------- */

    fun candidates(provider: AiProvider): List<String> = of(provider).efforts

    /** 查到的档位也可能过时，被拒绝就从 [effort] 往下试，最后一档是不带思考参数。 */
    fun ladder(effort: String?, info: ModelInfo?): List<String?> {
        if (effort == null) return listOf(null)
        val levels = info?.levels?.ifEmpty { null } ?: Effort.order.drop(2)
        return listOf(effort) + levels.filter { Effort.rank(it) < Effort.rank(effort) }.asReversed() + null
    }

    private val supportedList = Regex("supported (?:values|efforts|levels)[^:'\"`]*:?(.*)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val quotedWord = Regex("['\"`]([a-z_]{2,16})['\"`]")

    /** 报错里列出的可用档位，如 `Supported values are: 'low', 'medium', and 'high'.` */
    fun listed(body: String): List<String> {
        val message = parse(body)?.let(::errorMessage) ?: return emptyList()
        val list = supportedList.find(message)?.groupValues?.get(1) ?: return emptyList()
        return quotedWord.findAll(list).map { it.groupValues[1] }.toList()
    }

    /** 输出上限设得很小，因此没写完就结束；说明参数本身是被接受的。 */
    fun hitsLimit(status: Int, body: String) = status == 400 && Regex("max_tokens|max_completion_tokens|output limit").containsMatchIn(body)

    private val effortWords = Regex("effort|thinking|reasoning|budget", RegexOption.IGNORE_CASE)

    fun rejectsEffort(status: Int, body: String) = (status == 400 || status == 422) && effortWords.containsMatchIn(body)

    fun withoutLevels(provider: AiProvider, info: ModelInfo): ModelInfo = of(provider).withoutLevels(info)

    /* ---------- 响应 ---------- */

    fun read(provider: AiProvider, data: String, into: AiStream) {
        val event = parse(data) as? JsonObject ?: return
        errorMessage(event)?.let {
            into.failure = it
            return
        }
        of(provider).read(event, into)
    }

    /** 可用的模型，新的在前。接口说明了思考强度的一并带上。 */
    fun models(provider: AiProvider, body: String): List<ModelInfo> {
        val protocol = of(provider)
        val entries = (parse(body).obj?.get(protocol.modelsKey) as? JsonArray).orEmpty().mapNotNull { it.obj }
        return protocol.order(entries).mapNotNull(protocol::model).distinctBy { it.id }
    }

    fun failure(status: Int, body: String, key: String): String {
        val reason = when (status) {
            401, 403 -> "密钥无效，或没有使用这个模型的权限"
            402 -> "账户余额不足"
            404 -> "找不到这个模型，或接口地址不对"
            413 -> "内容太长，超出了接口的限制"
            429 -> "请求太频繁，或额度已经用完"
            in 500..599 -> "服务暂时不可用"
            in 300..399 -> "接口地址发生了跳转，请改填跳转后的地址"
            else -> "请求没有被接受"
        }
        val detail = parse(body)?.let { errorMessage((it as? JsonArray)?.firstOrNull() ?: it) }
        return "$reason（$status）" + detail?.let { "\n" + it.replace(key.ifEmpty { "\u0000" }, "…").take(200) }.orEmpty()
    }

    private fun errorMessage(root: JsonElement?): String? = when (val error = root.obj?.get("error")) {
        is JsonObject -> error["message"].text ?: error["type"].text ?: "未知错误"
        is JsonPrimitive -> error.contentOrNull
        else -> null
    }

    private fun parse(text: String): JsonElement? = try {
        Json.parseToJsonElement(text)
    } catch (_: IllegalArgumentException) {
        null
    }
}
