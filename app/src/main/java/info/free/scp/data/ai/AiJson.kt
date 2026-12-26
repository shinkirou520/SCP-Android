package info.free.scp.data.ai

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/* 三种协议共用的小工具：宽松地读 JSON，缺了哪一项都不报错。 */

internal val JsonElement?.obj: JsonObject? get() = this as? JsonObject
internal val JsonElement?.text: String? get() = (this as? JsonPrimitive)?.contentOrNull
internal val JsonElement?.supported: Boolean get() = (obj?.get("supported") as? JsonPrimitive)?.booleanOrNull == true
internal val JsonElement?.long: Long get() = (this as? JsonPrimitive)?.longOrNull ?: 0
internal val JsonElement?.int: Int get() = (this as? JsonPrimitive)?.intOrNull ?: 0

/** 只认 token 数的模型用这三档换算。 */
internal val budgetLevels = listOf(Effort.LOW, Effort.MEDIUM, Effort.HIGH)

internal fun budget(effort: String) = when {
    Effort.rank(effort) <= Effort.rank(Effort.LOW) -> 2_048
    effort == Effort.MEDIUM -> 8_192
    else -> 24_576
}

internal const val REFUSED = "模型拒绝回答这篇内容，可以换个问法，或在设置里换一个模型"

// 列表不标明用途时，只能按名字排除不是聊天用的
internal val otherModels = Regex("embed|whisper|tts|image|audio|dall|moderation|realtime|transcribe|sora|live|veo|imagen|babbage|davinci", RegexOption.IGNORE_CASE)
