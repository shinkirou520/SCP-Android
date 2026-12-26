package info.free.scp.data.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request

/** Google 的 Gemini 接口。 */
internal object GeminiProtocol : ProviderProtocol {
    override val query = mapOf("alt" to "sse")
    override val modelsPath = "v1beta/models"
    override val modelsQuery = mapOf("pageSize" to "1000")
    override val modelsKey = "models"
    override val efforts = Effort.order.drop(1).dropLast(1)

    override fun path(access: AiAccess) = "v1beta/models/${access.model}:streamGenerateContent"

    override fun authorize(request: Request.Builder, key: String): Request.Builder = request.header("x-goog-api-key", key)

    override fun body(ask: AiAsk) = buildJsonObject {
        val effort = ask.effort
        val limit = ask.limit
        putJsonObject("systemInstruction") { parts(ask.prompt.system) }
        putJsonArray("contents") {
            ask.dialogue().forEachIndexed { index, (role, text) ->
                addJsonObject {
                    put("role", if (role == "user") "user" else "model")
                    if (index == 0) parts(ask.prompt.material, text) else parts(text)
                }
            }
        }
        if (effort != null || limit != null) putJsonObject("generationConfig") {
            if (limit != null) put("maxOutputTokens", limit)
            if (effort != null) putJsonObject("thinkingConfig") {
                if (ask.access.info?.style == ThinkingStyle.BUDGET) put("thinkingBudget", budget(effort))
                else put("thinkingLevel", effort.uppercase())
            }
        }
    }

    private fun JsonObjectBuilder.parts(vararg texts: String) = putJsonArray("parts") {
        texts.forEach { text -> addJsonObject { put("text", text) } }
    }

    override fun read(event: JsonObject, into: AiStream) {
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

    override fun model(entry: JsonObject): ModelInfo? {
        val id = entry["name"].text?.removePrefix("models/") ?: return null
        val methods = entry["supportedGenerationMethods"] as? JsonArray
        if (methods?.none { it.text == "generateContent" } == true || otherModels.containsMatchIn(id)) return null
        val known = ModelInfo(id, entry["displayName"].text ?: id, entry["outputTokenLimit"].int.takeIf { it > 0 }, entry["inputTokenLimit"].int.takeIf { it > 0 })
        // 只说明能不能思考，不说明有哪些档位
        return if ((entry["thinking"] as? JsonPrimitive)?.booleanOrNull == true) known else known.copy(style = ThinkingStyle.FIXED)
    }

    /** 较早的思考模型只认 token 数。 */
    override fun withoutLevels(info: ModelInfo) = info.copy(style = ThinkingStyle.BUDGET, levels = budgetLevels)
}
