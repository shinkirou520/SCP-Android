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
import kotlinx.serialization.json.longOrNull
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

    /**
     * [fallback]：恐怖、武器等题材可能被安全分类器误拦，Anthropic 官方接口可以自动换一个模型回答。
     * 列表里查不到哪些模型支持，先带上，被拒绝再去掉。[limit] 只在试探档位时用，限制输出长度。
     */
    fun request(
        provider: AiProvider, access: AiAccess, prompt: AiPrompt, effort: String?, fallback: Boolean = false, limit: Int? = null
    ): Request {
        val body = when (provider) {
            AiProvider.ANTHROPIC -> anthropic(access, prompt, effort, fallback, limit)
            AiProvider.OPENAI -> openAi(access, prompt, effort, access.host == provider.host, limit)
            AiProvider.GEMINI -> gemini(access, prompt, effort, limit)
        }
        val url = url(provider, access.host, when (provider) {
            AiProvider.ANTHROPIC -> "v1/messages"
            AiProvider.OPENAI -> "chat/completions"
            AiProvider.GEMINI -> "v1beta/models/${access.model}:streamGenerateContent"
        }).newBuilder().apply { if (provider == AiProvider.GEMINI) addQueryParameter("alt", "sse") }.build()
        return authorized(provider, access, url)
            .apply { if (fallback) header("anthropic-beta", "server-side-fallback-2026-07-01") }
            .post(body.toString().toRequestBody(jsonType)).build()
    }

    fun modelsRequest(provider: AiProvider, access: AiAccess): Request {
        val url = url(provider, access.host, when (provider) {
            AiProvider.ANTHROPIC -> "v1/models"
            AiProvider.OPENAI -> "models"
            AiProvider.GEMINI -> "v1beta/models"
        }).newBuilder().apply {
            if (provider == AiProvider.ANTHROPIC) addQueryParameter("limit", "1000")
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

    private const val DEFAULT_OUTPUT = 32_000
    private const val MOST_OUTPUT = 64_000

    private fun anthropic(access: AiAccess, prompt: AiPrompt, effort: String?, fallback: Boolean, limit: Int?) = buildJsonObject {
        val output = limit ?: (access.info?.maxOutput ?: DEFAULT_OUTPUT).coerceAtMost(MOST_OUTPUT)
        put("model", access.model)
        put("max_tokens", output)
        put("stream", true)
        put("system", prompt.system)
        if (effort != null) {
            if (access.info?.style == ThinkingStyle.BUDGET) putJsonObject("thinking") {
                put("type", "enabled")
                put("budget_tokens", budget(effort).coerceAtMost(output / 2))
            } else {
                putJsonObject("thinking") { put("type", "adaptive") }
                putJsonObject("output_config") { put("effort", effort) }
            }
        }
        if (fallback) put("fallbacks", "default")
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

    private fun openAi(access: AiAccess, prompt: AiPrompt, effort: String?, official: Boolean, limit: Int?) = buildJsonObject {
        put("model", access.model)
        put("stream", true)
        putJsonObject("stream_options") { put("include_usage", true) }
        if (official) put("store", false) // 兼容服务不一定认识这个字段
        if (limit != null) put(if (official) "max_completion_tokens" else "max_tokens", limit)
        if (effort != null) put("reasoning_effort", effort)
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

    private fun gemini(access: AiAccess, prompt: AiPrompt, effort: String?, limit: Int?) = buildJsonObject {
        putJsonObject("systemInstruction") { parts(prompt.system) }
        putJsonArray("contents") {
            dialogue(prompt).forEachIndexed { index, (role, text) ->
                addJsonObject {
                    put("role", if (role == "user") "user" else "model")
                    if (index == 0) parts(prompt.material, text) else parts(text)
                }
            }
        }
        if (effort != null || limit != null) putJsonObject("generationConfig") {
            if (limit != null) put("maxOutputTokens", limit)
            if (effort != null) putJsonObject("thinkingConfig") {
                if (access.info?.style == ThinkingStyle.BUDGET) put("thinkingBudget", budget(effort))
                else put("thinkingLevel", effort.uppercase())
            }
        }
    }

    private fun JsonObjectBuilder.parts(vararg texts: String) = putJsonArray("parts") {
        texts.forEach { text -> addJsonObject { put("text", text) } }
    }

    /** 只认 token 数的模型用这三档换算。 */
    private val budgetLevels = listOf(Effort.LOW, Effort.MEDIUM, Effort.HIGH)

    private fun budget(effort: String) = when {
        Effort.rank(effort) <= Effort.rank(Effort.LOW) -> 2_048
        effort == Effort.MEDIUM -> 8_192
        else -> 24_576
    }

    private fun dialogue(prompt: AiPrompt): List<Pair<String, String>> =
        prompt.history.flatMap { listOf("user" to it.question, "assistant" to it.answer) } + ("user" to prompt.question)

    /** 查到的档位也可能过时，被拒绝就从 [effort] 往下试，最后一档是不带思考参数。 */
    fun ladder(effort: String?, info: ModelInfo?): List<String?> {
        if (effort == null) return listOf(null)
        val levels = info?.levels?.ifEmpty { null } ?: Effort.order.drop(2)
        return listOf(effort) + levels.filter { Effort.rank(it) < Effort.rank(effort) }.asReversed() + null
    }

    /* ---------- 思考档位 ---------- */

    /** 协议里有过的写法。具体模型支持哪些，要逐个试过才知道。 */
    fun candidates(provider: AiProvider): List<String> = when (provider) {
        AiProvider.ANTHROPIC -> Effort.order.drop(2)
        AiProvider.OPENAI -> Effort.order
        AiProvider.GEMINI -> Effort.order.drop(1).dropLast(1)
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

    // 列表不标明用途时，只能按名字排除不是聊天用的
    private val otherModels = Regex("embed|whisper|tts|image|audio|dall|moderation|realtime|transcribe|sora|live|veo|imagen|babbage|davinci", RegexOption.IGNORE_CASE)

    /** 可用的模型，新的在前。接口说明了思考强度的一并带上。 */
    fun models(provider: AiProvider, body: String): List<ModelInfo> {
        val root = parse(body).obj ?: return emptyList()
        val entries = (root[if (provider == AiProvider.GEMINI) "models" else "data"] as? JsonArray).orEmpty().mapNotNull { it.obj }
        return when (provider) {
            AiProvider.ANTHROPIC -> entries.mapNotNull(::anthropicModel)
            AiProvider.OPENAI -> entries.sortedByDescending { it["created"].long }.mapNotNull(::openAiModel)
            AiProvider.GEMINI -> entries.mapNotNull(::geminiModel)
        }.distinctBy { it.id }
    }

    private fun anthropicModel(model: JsonObject): ModelInfo? {
        val id = model["id"].text ?: return null
        val known = ModelInfo(id, model["display_name"].text ?: id, model["max_tokens"].int.takeIf { it > 0 },
            maxInput = model["max_input_tokens"].int.takeIf { it > 0 }, retiring = model["lifecycle"].text == "deprecated")
        val abilities = model["capabilities"].obj ?: return known
        val effort = abilities["effort"].obj
        val levels = Effort.sorted(effort.orEmpty().keys.filter { effort?.get(it).supported })
        val types = abilities["thinking"].obj?.get("types").obj
        return when {
            types?.get("adaptive").supported && levels.isNotEmpty() -> known.copy(style = ThinkingStyle.LEVELS, levels = levels)
            types?.get("enabled").supported -> known.copy(style = ThinkingStyle.BUDGET, levels = budgetLevels)
            else -> known.copy(style = ThinkingStyle.FIXED)
        }
    }

    /** 官方只给名字；OpenRouter 一类的服务会多给几项，用得上就用。 */
    private fun openAiModel(model: JsonObject): ModelInfo? {
        val id = model["id"].text ?: return null
        val outputs = model["architecture"].obj?.get("output_modalities") as? JsonArray
        if (if (outputs != null) outputs.none { it.text == "text" } else otherModels.containsMatchIn(id)) return null
        val known = ModelInfo(id, model["name"].text ?: id, maxInput = model["context_length"].int.takeIf { it > 0 },
            retiring = model["shutdown_date"].text != null || model["expiration_date"].text != null)
        val levels = (model["reasoning"].obj?.get("supported_efforts") as? JsonArray).orEmpty().mapNotNull { it.text }
        val parameters = (model["supported_parameters"] as? JsonArray)?.mapNotNull { it.text }
        return when {
            levels.isNotEmpty() -> known.copy(style = ThinkingStyle.LEVELS, levels = Effort.sorted(levels))
            parameters != null && parameters.none { "reasoning" in it } -> known.copy(style = ThinkingStyle.FIXED)
            else -> known
        }
    }

    private fun geminiModel(model: JsonObject): ModelInfo? {
        val id = model["name"].text?.removePrefix("models/") ?: return null
        val methods = model["supportedGenerationMethods"] as? JsonArray
        if (methods?.none { it.text == "generateContent" } == true || otherModels.containsMatchIn(id)) return null
        val known = ModelInfo(id, model["displayName"].text ?: id, model["outputTokenLimit"].int.takeIf { it > 0 }, model["inputTokenLimit"].int.takeIf { it > 0 })
        // 只说明能不能思考，不说明有哪些档位
        return if ((model["thinking"] as? JsonPrimitive)?.booleanOrNull == true) known else known.copy(style = ThinkingStyle.FIXED)
    }

    /** 一档都不接受的模型：Gemini 较早的思考模型只认 token 数，其余当作不能调节。 */
    fun withoutLevels(provider: AiProvider, info: ModelInfo): ModelInfo =
        if (provider == AiProvider.GEMINI) info.copy(style = ThinkingStyle.BUDGET, levels = budgetLevels) else info.copy(style = ThinkingStyle.FIXED)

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
    private val JsonElement?.supported: Boolean get() = (obj?.get("supported") as? JsonPrimitive)?.booleanOrNull == true
    private val JsonElement?.long: Long get() = (this as? JsonPrimitive)?.longOrNull ?: 0
    private val JsonElement?.int: Int get() = (this as? JsonPrimitive)?.intOrNull ?: 0
}
