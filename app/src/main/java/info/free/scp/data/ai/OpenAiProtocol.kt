package info.free.scp.data.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request

/** OpenAI 的 Chat Completions 接口，以及兼容它的各种服务。 */
internal object OpenAiProtocol : ProviderProtocol {
    override val modelsPath = "models"
    override val efforts = Effort.order

    override fun path(access: AiAccess) = "chat/completions"

    override fun authorize(request: Request.Builder, key: String): Request.Builder = request.header("Authorization", "Bearer $key")

    override fun body(ask: AiAsk) = buildJsonObject {
        val effort = ask.effort
        val limit = ask.limit
        put("model", ask.access.model)
        put("stream", true)
        putJsonObject("stream_options") { put("include_usage", true) }
        if (ask.official) put("store", false) // 兼容服务不一定认识这个字段
        if (limit != null) put(if (ask.official) "max_completion_tokens" else "max_tokens", limit)
        if (effort != null) put("reasoning_effort", effort)
        putJsonArray("messages") {
            addJsonObject {
                put("role", "system")
                put("content", ask.prompt.system)
            }
            ask.dialogue().forEachIndexed { index, (role, text) ->
                addJsonObject {
                    put("role", role)
                    put("content", if (index == 0) "${ask.prompt.material}\n\n$text" else text)
                }
            }
        }
    }

    override fun read(event: JsonObject, into: AiStream) {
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

    override fun order(models: List<JsonObject>) = models.sortedByDescending { it["created"].long }

    /** 官方只给名字；OpenRouter 一类的服务会多给几项，用得上就用。 */
    override fun model(entry: JsonObject): ModelInfo? {
        val id = entry["id"].text ?: return null
        val outputs = entry["architecture"].obj?.get("output_modalities") as? JsonArray
        if (if (outputs != null) outputs.none { it.text == "text" } else otherModels.containsMatchIn(id)) return null
        val known = ModelInfo(id, entry["name"].text ?: id, maxInput = entry["context_length"].int.takeIf { it > 0 },
            retiring = entry["shutdown_date"].text != null || entry["expiration_date"].text != null)
        val levels = (entry["reasoning"].obj?.get("supported_efforts") as? JsonArray).orEmpty().mapNotNull { it.text }
        val parameters = (entry["supported_parameters"] as? JsonArray)?.mapNotNull { it.text }
        return when {
            levels.isNotEmpty() -> known.copy(style = ThinkingStyle.LEVELS, levels = Effort.sorted(levels))
            parameters != null && parameters.none { "reasoning" in it } -> known.copy(style = ThinkingStyle.FIXED)
            else -> known
        }
    }
}
