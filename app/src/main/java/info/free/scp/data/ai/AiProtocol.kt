package info.free.scp.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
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

/** 三种协议的请求和响应格式。只做转换，不发请求。 */
internal object AiProtocol {
    private const val ANTHROPIC_VERSION = "2026-10-21"
    private val jsonType = "application/json".toMediaType()

    fun request(provider: AiProvider, access: AiAccess, prompt: AiPrompt, effort: Effort?): Request {
        val official = access.host == provider.host
        val body = when (provider) {
            AiProvider.ANTHROPIC -> anthropic(access.model, prompt, effort, official)
            AiProvider.OPENAI -> openAi(access.model, prompt, effort, official)
            AiProvider.GEMINI -> gemini(access.model, prompt, effort)
        }
        val url = url(provider, access.host, when (provider) {
            AiProvider.ANTHROPIC -> "v1/messages"
            AiProvider.OPENAI -> "chat/completions"
            AiProvider.GEMINI -> "v1beta/models/${access.model}:streamGenerateContent"
        }).newBuilder().apply { if (provider == AiProvider.GEMINI) addQueryParameter("alt", "sse") }.build()
        return authorized(provider, access, url)
            .apply { if (official && refusalFallback(provider, access.model)) header("anthropic-beta", "server-side-fallback-2026-07-01") }
            .post(body.toString().toRequestBody(jsonType)).build()
    }

    fun modelsRequest(provider: AiProvider, access: AiAccess): Request {
        val url = url(provider, access.host, when (provider) {
            AiProvider.ANTHROPIC -> "v1/models"
            AiProvider.OPENAI -> "models"
            AiProvider.GEMINI -> "v1beta/models"
        }).newBuilder().apply {
            if (provider == AiProvider.ANTHROPIC) addQueryParameter("limit", "100")
            if (provider == AiProvider.GEMINI) addQueryParameter("pageSize", "1000")
        }.build()
        return authorized(provider, access, url).build()
    }

    private fun url(provider: AiProvider, host: String, path: String): HttpUrl {
        val url = "${cleanHost(provider, host)}/$path".toHttpUrlOrNull() ?: throw AiException("接口地址不正确：$host")
        // 密钥跟着请求走，不能明文传输；本机调试除外
        if (!url.isHttps && url.host != "localhost" && url.host != "127.0.0.1") throw AiException("接口地址必须以 https:// 开头")
        return url
    }

    private fun authorized(provider: AiProvider, access: AiAccess, url: HttpUrl): Request.Builder {
        // 请求头只能是可见的 ASCII，粘贴时混进来的字符在这里说清楚，否则 OkHttp 的异常会带上密钥原文
        if (access.key.any { it !in '!'..'~' }) throw AiException("密钥里有空格或中文字符，请重新粘贴")
        val request = Request.Builder().url(url)
        return when (provider) {
            AiProvider.ANTHROPIC -> request.header("x-api-key", access.key).header("anthropic-version", ANTHROPIC_VERSION)
            AiProvider.OPENAI -> request.header("Authorization", "Bearer ${access.key}")
            AiProvider.GEMINI -> request.header("x-goog-api-key", access.key)
        }
    }

    /* ---------- 请求 ---------- */

    private val budgetModels = Regex("claude-(3|haiku-4|sonnet-4-5|sonnet-4-2|sonnet-4-0|opus-4-[012])")
    private val fallbackModels = Regex("claude-(fable-5|opus-5|sonnet-5-[56])")

    /** 恐怖、武器等题材可能被安全分类器误拦，官方接口可以自动换一个模型回答。 */
    private fun refusalFallback(provider: AiProvider, model: String) =
        provider == AiProvider.ANTHROPIC && fallbackModels.containsMatchIn(model)

    private fun anthropic(model: String, prompt: AiPrompt, effort: Effort?, official: Boolean) = buildJsonObject {
        put("model", model)
        put("max_tokens", if (budgetModels.containsMatchIn(model)) 32_000 else 64_000)
        put("stream", true)
        put("system", prompt.system)
        if (effort != null) {
            if (budgetModels.containsMatchIn(model)) putJsonObject("thinking") {
                put("type", "enabled")
                put("budget_tokens", budget(effort))
            } else {
                putJsonObject("thinking") { put("type", "adaptive") }
                putJsonObject("output_config") { put("effort", effort.wire) }
            }
        }
        if (official && refusalFallback(AiProvider.ANTHROPIC, model)) put("fallbacks", "default")
        putJsonArray("messages") {
            dialogue(prompt).forEachIndexed { index, (role, text) ->
                addJsonObject {
                    put("role", role)
                    if (index == 0) putJsonArray("content") {
                        addJsonObject {
                            put("type", "text")
                            put("text", prompt.material)
                            putJsonObject("cache_control") { put("type", "ephemeral") }
                        }
                        addJsonObject {
                            put("type", "text")
                            put("text", text)
                        }
                    } else put("content", text)
                }
            }
        }
    }

    private fun openAi(model: String, prompt: AiPrompt, effort: Effort?, official: Boolean) = buildJsonObject {
        put("model", model)
        put("stream", true)
        putJsonObject("stream_options") { put("include_usage", true) }
        if (official) put("store", false) // 兼容服务不一定认识这个字段
        if (effort != null) put("reasoning_effort", effort.wire)
        putJsonArray("messages") {
            addJsonObject {
                put("role", "system")
                put("content", prompt.system)
            }
            dialogue(prompt).forEachIndexed { index, (role, text) ->
                addJsonObject {
                    put("role", role)
                    put("content", if (index == 0) "${prompt.material}\n\n$text" else text)
                }
            }
        }
    }

    private fun gemini(model: String, prompt: AiPrompt, effort: Effort?) = buildJsonObject {
        putJsonObject("systemInstruction") { parts(prompt.system) }
        putJsonArray("contents") {
            dialogue(prompt).forEachIndexed { index, (role, text) ->
                addJsonObject {
                    put("role", if (role == "user") "user" else "model")
                    if (index == 0) parts(prompt.material, text) else parts(text)
                }
            }
        }
        if (effort != null) putJsonObject("generationConfig") {
            putJsonObject("thinkingConfig") {
                // 2.5 系列只认 token 数，3 系列起用档位，最高一档是 XHIGH
                if (model.startsWith("gemini-2.5")) put("thinkingBudget", budget(effort).coerceAtMost(24_576))
                else put("thinkingLevel", effort.coerceAtMost(Effort.XHIGH).name)
            }
        }
    }

    private fun JsonObjectBuilder.parts(vararg texts: String) = putJsonArray("parts") {
        texts.forEach { text -> addJsonObject { put("text", text) } }
    }

    private fun budget(effort: Effort) = when (effort) {
        Effort.LOW -> 2_048
        Effort.MEDIUM -> 8_192
        Effort.HIGH -> 16_384
        Effort.XHIGH -> 24_576
        Effort.MAX -> 30_000
    }

    private fun dialogue(prompt: AiPrompt): List<Pair<String, String>> =
        prompt.history.flatMap { listOf("user" to it.question, "assistant" to it.answer) } + ("user" to prompt.question)

    /** 从要求的档位往下试，最后一档是不带思考参数。 */
    fun ladder(effort: Effort): List<Effort?> = when (effort) {
        Effort.MAX -> listOf(Effort.MAX, Effort.XHIGH, Effort.HIGH, null)
        Effort.XHIGH -> listOf(Effort.XHIGH, Effort.HIGH, null)
        else -> listOf(effort, null)
    }

    private val effortWords = Regex("effort|thinking|reasoning|budget", RegexOption.IGNORE_CASE)

    fun rejectsEffort(status: Int, body: String) = (status == 400 || status == 422) && effortWords.containsMatchIn(body)

    /* ---------- 响应 ---------- */

    fun read(provider: AiProvider, data: String, into: AiStream) {
        val event = parse(data) as? JsonObject ?: return
        errorMessage(event)?.let {
            into.failure = it
            return
        }
        when (provider) {
            AiProvider.ANTHROPIC -> readAnthropic(event, into)
            AiProvider.OPENAI -> readOpenAi(event, into)
            AiProvider.GEMINI -> readGemini(event, into)
        }
    }

    private fun readAnthropic(event: JsonObject, into: AiStream) {
        val delta = event["delta"].obj
        when (event["type"].text) {
            "message_start" -> event["message"].obj?.get("usage").obj?.let { usage ->
                val cached = usage["cache_read_input_tokens"].int
                into.usage = AiUsage(usage["input_tokens"].int + usage["cache_creation_input_tokens"].int + cached, 0, cached)
            }
            "content_block_delta" -> if (delta?.get("type").text == "text_delta") into.text.append(delta?.get("text").text.orEmpty())
            "message_delta" -> {
                into.usage = into.usage.copy(output = event["usage"].obj?.get("output_tokens").int)
                when (delta?.get("stop_reason").text) {
                    "refusal" -> into.failure = REFUSED
                    "max_tokens", "model_context_window_exceeded" -> into.truncated = true
                }
            }
        }
    }

    private fun readOpenAi(event: JsonObject, into: AiStream) {
        event["usage"].obj?.let { usage ->
            into.usage = AiUsage(usage["prompt_tokens"].int, usage["completion_tokens"].int,
                usage["prompt_tokens_details"].obj?.get("cached_tokens").int)
        }
        val choice = (event["choices"] as? JsonArray)?.firstOrNull().obj ?: return
        val delta = choice["delta"].obj
        delta?.get("content").text?.let(into.text::append)
        if (!delta?.get("refusal").text.isNullOrEmpty()) into.failure = REFUSED
        when (choice["finish_reason"].text) {
            "content_filter" -> into.failure = REFUSED
            "length" -> into.truncated = true
        }
    }

    private fun readGemini(event: JsonObject, into: AiStream) {
        event["usageMetadata"].obj?.let { usage ->
            into.usage = AiUsage(usage["promptTokenCount"].int, usage["candidatesTokenCount"].int + usage["thoughtsTokenCount"].int,
                usage["cachedContentTokenCount"].int)
        }
        if (event["promptFeedback"].obj?.get("blockReason").text != null) into.failure = REFUSED
        val candidate = (event["candidates"] as? JsonArray)?.firstOrNull().obj ?: return
        (candidate["content"].obj?.get("parts") as? JsonArray)?.forEach { part ->
            if ((part.obj?.get("thought") as? JsonPrimitive)?.booleanOrNull != true) part.obj?.get("text").text?.let(into.text::append)
        }
        when (candidate["finishReason"].text) {
            null, "STOP", "FINISH_REASON_UNSPECIFIED" -> Unit
            "MAX_TOKENS", "CONTINUATION" -> into.truncated = true
            "SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "ESCALATION" -> into.failure = REFUSED
            "RECITATION" -> into.failure = "模型因为复述原文过多而中止，可以换个问法或模型"
            else -> into.failure = "模型异常结束（${candidate["finishReason"].text}）"
        }
    }

    private const val REFUSED = "模型拒绝回答这篇内容，可以换个问法，或在设置里换一个模型"

    private val otherModels = Regex("embed|whisper|tts|image|audio|dall|moderation|realtime|transcribe|sora|live|veo|imagen|babbage|davinci", RegexOption.IGNORE_CASE)

    fun models(provider: AiProvider, body: String): List<String> {
        val root = parse(body).obj ?: return emptyList()
        return if (provider == AiProvider.GEMINI) (root["models"] as? JsonArray).orEmpty().mapNotNull { it.obj }
            .filter { model -> (model["supportedGenerationMethods"] as? JsonArray)?.any { it.text == "generateContent" } != false }
            .mapNotNull { it["name"].text?.removePrefix("models/") }.filterNot(otherModels::containsMatchIn)
        else (root["data"] as? JsonArray).orEmpty().mapNotNull { it.obj?.get("id").text }.filterNot(otherModels::containsMatchIn)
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

    private val JsonElement?.obj: JsonObject? get() = this as? JsonObject
    private val JsonElement?.text: String? get() = (this as? JsonPrimitive)?.contentOrNull
    private val JsonElement?.int: Int get() = (this as? JsonPrimitive)?.intOrNull ?: 0
}
