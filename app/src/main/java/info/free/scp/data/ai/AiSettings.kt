package info.free.scp.data.ai

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import info.free.scp.ScpApplication
import info.free.scp.data.settings.CREDENTIALS_FILE
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 三种接口协议。模型名不写在应用里，一律向服务商查询。 */
enum class AiProvider(val label: String, val host: String) {
    ANTHROPIC("Anthropic", "https://api.anthropic.com"),
    OPENAI("OpenAI", "https://api.openai.com/v1"),
    GEMINI("Gemini", "https://generativelanguage.googleapis.com")
}

/**
 * 分析的深浅完全由提示词决定，不规定读几篇：[picking] 告诉模型怎么挑相关文章，[writing] 告诉它怎么写。
 * [follow] 表示挑中的文章里提到的文章还可以接着挑，直到模型说够了。
 */
enum class Reach(val label: String, val hint: String, internal val follow: Boolean, internal val picking: String, internal val writing: String) {
    SHALLOW(
        "浅度", "以本文原文为主，不读就看不懂时才参考其他文章", false,
        "这次是浅度分析，要立足于正在读的这篇原文。只有不读某篇就看不懂本文的关键内容时才挑它；" +
            "本文自己说得清楚的，一篇都不要挑，多数时候应当回答“无”。只有任务本身在问文章之间的关系时，才挑关系最直接的。",
        "这次是浅度分析：仔细读 A 和本文的其他页，结论和引文都从那里来。其他资料只用来解释本文没有说明的名词或前情，不要展开讲别的文章；任务要求比较文章时除外。"
    ),
    DEEP(
        "深度", "全面分析，相关文章由 AI 一层层找下去，更慢也更费额度", true,
        "这次是深度分析，要全面。凡是对理解情节、设定、人物、伏笔或背景有实际帮助的都挑上，包括前因后果、同一系列、同一人物或组织的其他文章。" +
            "读完后，这些文章里提到的文章会再给你挑一轮，直到你回答“无”。和任务无关、只是顺带一提的不要挑；读过的资料已经足够全面时回答“无”。",
        "这次是深度分析：把全部资料通读之后再写，让它们互相印证，写清前因后果、设定来历、人物和伏笔，指出资料之间的出入。" +
            "条数不受前面给的数量限制，以全面为准，但不要重复，每条仍然要有引文。"
    )
}

/** 第二次核对用的模型，由用户单独选，可以来自另一家服务商。密钥和地址用那一家已经填好的。 */
@Serializable
data class CheckModel(val provider: AiProvider, val model: String, val info: ModelInfo? = null, val effort: String = Effort.LOW)

/** [info] 是这个模型查到的能力，换模型或地址后作废。 */
data class AiAccess(val key: String, val host: String, val model: String, val info: ModelInfo? = null) {
    /** 密钥不能随日志或崩溃报告带出去。 */
    override fun toString() = "AiAccess(host=$host, model=$model)"
}

data class AiConfig(
    val provider: AiProvider = AiProvider.ANTHROPIC,
    val access: Map<AiProvider, AiAccess> = AiProvider.entries.associateWith { AiAccess("", it.host, "") },
    /** 想要的强度。换模型后不改动，实际用哪一档由 [level] 决定。 */
    val analysisEffort: String = Effort.MEDIUM,
    val searchEffort: String = Effort.LOW,
    /** 写完后请 [check] 逐条检查引文是否支持结论。没有选模型时不核对，不拿分析用的模型代替。 */
    val recheck: Boolean = true,
    val check: CheckModel? = null,
    val reach: Reach = Reach.SHALLOW,
    val limits: AiLimits = AiLimits()
) {
    val current: AiAccess get() = access.getValue(provider)
    val ready: Boolean get() = current.key.isNotBlank() && current.model.isNotBlank()

    /** 换成核对用的模型之后的配置；没有选，或那一家的密钥已经删掉时为 null。 */
    fun checking(): AiConfig? = check?.let { chosen ->
        copy(provider = chosen.provider, access = access + (chosen.provider to access.getValue(chosen.provider).copy(model = chosen.model, info = chosen.info)))
    }?.takeIf { it.ready }

    /** 当前模型最接近 [wanted] 的一档；不能调节时为 null。还没查过的模型先按想要的试。 */
    fun level(wanted: String): String? = when (current.info?.style) {
        null -> wanted
        ThinkingStyle.FIXED -> null
        else -> Effort.nearest(current.info?.levels.orEmpty(), wanted)
    }
}

/**
 * AI 设置全部放在凭据文件里：不进应用内备份和系统备份。
 * 接口地址也算在内，否则一份改过地址的备份就能把密钥引到别处。
 */
object AiSettings {
    private val json = Json { ignoreUnknownKeys = true }

    private val prefs: SharedPreferences by lazy {
        ScpApplication.context.getSharedPreferences(CREDENTIALS_FILE, Context.MODE_PRIVATE)
    }

    internal var box: KeyBox = KeystoreBox

    private val mutableState by lazy { MutableStateFlow(load()) }
    val state by lazy { mutableState.asStateFlow() }

    private fun load() = AiConfig(
        provider = pick(prefs.getString("ai_provider", null), AiProvider.ANTHROPIC),
        access = AiProvider.entries.associateWith { provider ->
            val model = prefs.getString("ai_model_$provider", null).orEmpty()
            AiAccess(
                key = prefs.getString("ai_key_$provider", null)?.let(box::open).orEmpty(),
                host = prefs.getString("ai_host_$provider", null) ?: provider.host,
                model = model,
                info = prefs.getString("ai_info_$provider", null)?.let { read<ModelInfo>(it) }?.takeIf { it.id == model }
            )
        },
        // 上一版存的是大写的枚举名
        analysisEffort = prefs.getString("ai_effort", null)?.lowercase() ?: Effort.MEDIUM,
        searchEffort = prefs.getString("ai_search_effort", null)?.lowercase() ?: Effort.LOW,
        recheck = prefs.getBoolean("ai_recheck", true),
        check = prefs.getString("ai_check", null)?.let { read<CheckModel>(it) },
        reach = pick(prefs.getString("ai_reach", null), Reach.SHALLOW),
        limits = AiLimits(limit("articles"), limit("depth"), limit("requests"), limit("tokens"))
    )

    private fun limit(name: String): Int? = prefs.getInt("ai_limit_$name", 0).takeIf { it > 0 }

    private inline fun <reified T> read(text: String): T? = try {
        json.decodeFromString<T>(text)
    } catch (_: IllegalArgumentException) {
        null
    }

    private inline fun <reified T : Enum<T>> pick(name: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback

    fun update(change: AiConfig.() -> AiConfig) {
        val next = mutableState.value.change()
        mutableState.value = next
        prefs.edit {
            putString("ai_provider", next.provider.name)
            putString("ai_effort", next.analysisEffort)
            putString("ai_search_effort", next.searchEffort)
            putBoolean("ai_recheck", next.recheck)
            if (next.check == null) remove("ai_check") else putString("ai_check", json.encodeToString(next.check))
            putString("ai_reach", next.reach.name)
            next.limits.run { mapOf("articles" to articles, "depth" to depth, "requests" to requests, "tokens" to tokens) }
                .forEach { (name, value) -> if (value == null) remove("ai_limit_$name") else putInt("ai_limit_$name", value) }
        }
    }

    /** 空白的地址恢复成默认值。返回 false 表示密钥没能加密保存。 */
    fun setAccess(provider: AiProvider, access: AiAccess): Boolean {
        val model = access.model.trim().removePrefix("models/")
        val clean = AiAccess(access.key.trim(), cleanHost(provider, access.host), model, access.info?.takeIf { it.id == model })
        val sealed = if (clean.key.isEmpty()) "" else box.seal(clean.key) ?: return false
        val before = mutableState.value
        mutableState.value = before.copy(access = before.access + (provider to clean))
        prefs.edit {
            if (sealed.isEmpty()) remove("ai_key_$provider") else putString("ai_key_$provider", sealed)
            putString("ai_host_$provider", clean.host)
            putString("ai_model_$provider", clean.model)
            if (clean.info == null) remove("ai_info_$provider") else putString("ai_info_$provider", json.encodeToString(clean.info))
        }
        // 换了地址就是换了服务，那边不一定有原来选的核对模型
        if (before.check?.provider == provider && before.access.getValue(provider).host != clean.host) update { copy(check = null) }
        return true
    }

    /** 记下查到的能力。查询期间用户可能已经换了模型，这时丢弃。 */
    fun learn(provider: AiProvider, asked: AiAccess, info: ModelInfo) {
        val now = mutableState.value.access.getValue(provider)
        if (now.host == asked.host && now.model == info.id) setAccess(provider, now.copy(info = info))
    }

    fun learnCheck(asked: CheckModel, info: ModelInfo) {
        val now = mutableState.value.check ?: return
        if (now.provider == asked.provider && now.model == info.id) update { copy(check = now.copy(info = info)) }
    }
}

/** 去掉末尾斜杠；协议自己会补的版本路径不重复。 */
internal fun cleanHost(provider: AiProvider, host: String): String {
    val base = host.trim().trimEnd('/').ifEmpty { return provider.host }
    return when (provider) {
        AiProvider.ANTHROPIC -> base.removeSuffix("/v1")
        AiProvider.GEMINI -> base.removeSuffix("/v1beta")
        AiProvider.OPENAI -> base
    }
}

internal interface KeyBox {
    fun seal(text: String): String?
    fun open(sealed: String): String?
}

/** 用系统密钥库里不可导出的密钥加密，只拿到偏好文件还原不出 API 密钥。 */
private object KeystoreBox : KeyBox {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "ai_api_keys"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val IV_SIZE = 12

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    override fun seal(text: String): String? = guarded {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, secret()) }
        Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    override fun open(sealed: String): String? = guarded {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, bytes, 0, IV_SIZE))
        String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE))
    }

    /** 换机或清除锁屏后密钥可能失效，这时当作没有保存过，重新填写即可。 */
    private fun guarded(work: () -> String): String? = try {
        work()
    } catch (failure: GeneralSecurityException) {
        Log.w("ScpAi", "key store: ${failure.javaClass.simpleName}")
        null
    } catch (failure: IllegalArgumentException) {
        Log.w("ScpAi", "key store: ${failure.javaClass.simpleName}")
        null
    } catch (failure: ProviderException) { // 部分机型的密钥库出错时抛的是这个
        Log.w("ScpAi", "key store: ${failure.javaClass.simpleName}")
        null
    } catch (failure: java.io.IOException) {
        Log.w("ScpAi", "key store: ${failure.javaClass.simpleName}")
        null
    }
}
