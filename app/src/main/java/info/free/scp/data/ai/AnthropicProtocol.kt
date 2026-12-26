package info.free.scp.data.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request

/** Anthropic 的 Messages 接口。 */
internal object AnthropicProtocol : ProviderProtocol {
    private const val VERSION = "2026-10-21"
    private const val DEFAULT_OUTPUT = 32_000
    private const val MOST_OUTPUT = 64_000

    override val modelsPath = "v1/models"
    override val modelsQuery = mapOf("limit" to "1000")
    override val efforts = Effort.order.drop(2)

    override fun path(access: AiAccess) = "v1/messages"

    override fun authorize(request: Request.Builder, key: String): Request.Builder =
        request.header("x-api-key", key).header("anthropic-version", VERSION)

    override fun body(ask: AiAsk) = buildJsonObject {
        val effort = ask.effort
        val limit = ask.limit
        val output = limit ?: (ask.access.info?.maxOutput ?: DEFAULT_OUTPUT).coerceAtMost(MOST_OUTPUT)
        put("model", ask.access.model)
        put("max_tokens", output)
        put("stream", true)
        put("system", ask.prompt.system)
        if (effort != null) {
            if (ask.access.info?.style == ThinkingStyle.BUDGET) putJsonObject("thinking") {
                put("type", "enabled")
                put("budget_tokens", budget(effort).coerceAtMost(output / 2))
            } else {
                putJsonObject("thinking") { put("type", "adaptive") }
                putJsonObject("output_config") { put("effort", effort) }
            }
        }
        if (ask.fallback) put("fallbacks", "default")
        putJsonArray("messages") {
            ask.dialogue().forEachIndexed { index, (role, text) ->
                addJsonObject {
                    put("role", role)
                    if (index == 0) putJsonArray("content") {
                        addJsonObject {
                            put("type", "text")
                            put("text", ask.prompt.material)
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

    override fun read(event: JsonObject, into: AiStream) {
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

    override fun model(entry: JsonObject): ModelInfo? {
        val id = entry["id"].text ?: return null
        val known = ModelInfo(id, entry["display_name"].text ?: id, entry["max_tokens"].int.takeIf { it > 0 },
            maxInput = entry["max_input_tokens"].int.takeIf { it > 0 }, retiring = entry["lifecycle"].text == "deprecated")
        val abilities = entry["capabilities"].obj ?: return known
        val effort = abilities["effort"].obj
        val levels = Effort.sorted(effort.orEmpty().keys.filter { effort?.get(it).supported })
        val types = abilities["thinking"].obj?.get("types").obj
        return when {
            types?.get("adaptive").supported && levels.isNotEmpty() -> known.copy(style = ThinkingStyle.LEVELS, levels = levels)
            types?.get("enabled").supported -> known.copy(style = ThinkingStyle.BUDGET, levels = budgetLevels)
            else -> known.copy(style = ThinkingStyle.FIXED)
        }
    }
}
