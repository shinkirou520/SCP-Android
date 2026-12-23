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
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.security.KeyStore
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

/** 分析时挑选相关文章的范围。 */
enum class Reach(val label: String, val hint: String, internal val direct: Int, internal val further: Int) {
    SHALLOW("浅度", "从文中提到的文章里挑，最多 3 篇", 3, 0),
    DEEP("深度", "多挑几篇，再从挑中的文章里往下找一层，最多 10 篇，更慢也更费额度", 6, 4)
}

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
    /** 写完后再发一次请求，逐条检查引文是否支持结论。 */
    val recheck: Boolean = true,
    val reach: Reach = Reach.SHALLOW
) {
    val current: AiAccess get() = access.getValue(provider)
    val ready: Boolean get() = current.key.isNotBlank() && current.model.isNotBlank()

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
                info = prefs.getString("ai_info_$provider", null)?.let(::readInfo)?.takeIf { it.id == model }
            )
        },
        // 上一版存的是大写的枚举名
        analysisEffort = prefs.getString("ai_effort", null)?.lowercase() ?: Effort.MEDIUM,
        searchEffort = prefs.getString("ai_search_effort", null)?.lowercase() ?: Effort.LOW,
        recheck = prefs.getBoolean("ai_recheck", true),
        reach = pick(prefs.getString("ai_reach", null), Reach.SHALLOW)
    )

    private fun readInfo(text: String): ModelInfo? = try {
        json.decodeFromString<ModelInfo>(text)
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
            putString("ai_reach", next.reach.name)
        }
    }

    /** 空白的地址恢复成默认值。返回 false 表示密钥没能加密保存。 */
    fun setAccess(provider: AiProvider, access: AiAccess): Boolean {
        val model = access.model.trim().removePrefix("models/")
        val clean = AiAccess(access.key.trim(), cleanHost(provider, access.host), model, access.info?.takeIf { it.id == model })
        val sealed = if (clean.key.isEmpty()) "" else box.seal(clean.key) ?: return false
        mutableState.value = mutableState.value.let { it.copy(access = it.access + (provider to clean)) }
        prefs.edit {
            if (sealed.isEmpty()) remove("ai_key_$provider") else putString("ai_key_$provider", sealed)
            putString("ai_host_$provider", clean.host)
            putString("ai_model_$provider", clean.model)
            if (clean.info == null) remove("ai_info_$provider") else putString("ai_info_$provider", json.encodeToString(clean.info))
        }
        return true
    }

    /** 记下查到的能力。查询期间用户可能已经换了模型，这时丢弃。 */
    fun learn(provider: AiProvider, asked: AiAccess, info: ModelInfo) {
        val now = mutableState.value.access.getValue(provider)
        if (now.host == asked.host && now.model == info.id) setAccess(provider, now.copy(info = info))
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
    } catch (failure: java.io.IOException) {
        Log.w("ScpAi", "key store: ${failure.javaClass.simpleName}")
        null
    }
}
