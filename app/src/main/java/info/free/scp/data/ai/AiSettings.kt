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
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 三种接口协议。换服务商但协议相同时，只改地址和模型。 */
enum class AiProvider(val label: String, val host: String, val models: List<String>, val defaultModel: String) {
    ANTHROPIC(
        "Anthropic", "https://api.anthropic.com",
        listOf("claude-opus-5-6", "claude-sonnet-5-6", "claude-haiku-5-5", "claude-fable-5-2"), "claude-opus-5-6"
    ),
    OPENAI(
        "OpenAI", "https://api.openai.com/v1",
        listOf("gpt-6.3-astra", "gpt-6.2-sol", "gpt-6.1-terra", "gpt-6-luna"), "gpt-6.2-sol"
    ),
    GEMINI(
        "Gemini", "https://generativelanguage.googleapis.com",
        listOf("gemini-4-carbon", "gemini-4-neon", "gemini-helium", "gemini-4-hydrogen"), "gemini-helium"
    )
}

/** 思考强度。各家的取值由 [AiProtocol] 对应；模型不支持的档位会自动降一档。 */
enum class Effort(val label: String, internal val wire: String) {
    LOW("低", "low"), MEDIUM("中", "medium"), HIGH("高", "high"), XHIGH("很高", "xhigh"), MAX("最高", "max")
}

data class AiAccess(val key: String, val host: String, val model: String) {
    /** 密钥不能随日志或崩溃报告带出去。 */
    override fun toString() = "AiAccess(host=$host, model=$model)"
}

data class AiConfig(
    val provider: AiProvider = AiProvider.ANTHROPIC,
    val access: Map<AiProvider, AiAccess> = AiProvider.entries.associateWith { AiAccess("", it.host, it.defaultModel) },
    val analysisEffort: Effort = Effort.MEDIUM,
    val searchEffort: Effort = Effort.LOW,
    /** 写完后再发一次请求，逐条检查引文是否支持结论。 */
    val recheck: Boolean = true,
    /** 分析时默认附上几篇相关文章。 */
    val linkedDocs: Int = 3
) {
    val current: AiAccess get() = access.getValue(provider)
    val ready: Boolean get() = current.key.isNotBlank()
}

/**
 * AI 设置全部放在凭据文件里：不进应用内备份和系统备份。
 * 接口地址也算在内，否则一份改过地址的备份就能把密钥引到别处。
 */
object AiSettings {
    val LINKED_DOCS = listOf(0, 3, 5, 8)

    private val prefs: SharedPreferences by lazy {
        ScpApplication.context.getSharedPreferences(CREDENTIALS_FILE, Context.MODE_PRIVATE)
    }

    internal var box: KeyBox = KeystoreBox

    private val mutableState by lazy { MutableStateFlow(load()) }
    val state by lazy { mutableState.asStateFlow() }

    private fun load() = AiConfig(
        provider = pick(prefs.getString("ai_provider", null), AiProvider.ANTHROPIC),
        access = AiProvider.entries.associateWith { provider ->
            AiAccess(
                key = prefs.getString("ai_key_$provider", null)?.let(box::open).orEmpty(),
                host = prefs.getString("ai_host_$provider", null) ?: provider.host,
                model = prefs.getString("ai_model_$provider", null) ?: provider.defaultModel
            )
        },
        analysisEffort = pick(prefs.getString("ai_effort", null), Effort.MEDIUM),
        searchEffort = pick(prefs.getString("ai_search_effort", null), Effort.LOW),
        recheck = prefs.getBoolean("ai_recheck", true),
        linkedDocs = prefs.getInt("ai_linked", 3)
    )

    private inline fun <reified T : Enum<T>> pick(name: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback

    fun update(change: AiConfig.() -> AiConfig) {
        val next = mutableState.value.change()
        mutableState.value = next
        prefs.edit {
            putString("ai_provider", next.provider.name)
            putString("ai_effort", next.analysisEffort.name)
            putString("ai_search_effort", next.searchEffort.name)
            putBoolean("ai_recheck", next.recheck)
            putInt("ai_linked", next.linkedDocs)
        }
    }

    /** 空白的地址和模型恢复成默认值。返回 false 表示密钥没能加密保存。 */
    fun setAccess(provider: AiProvider, access: AiAccess): Boolean {
        val clean = AiAccess(
            access.key.trim(), cleanHost(provider, access.host), access.model.trim().removePrefix("models/").ifEmpty { provider.defaultModel })
        val sealed = if (clean.key.isEmpty()) "" else box.seal(clean.key) ?: return false
        mutableState.value = mutableState.value.let { it.copy(access = it.access + (provider to clean)) }
        prefs.edit {
            if (sealed.isEmpty()) remove("ai_key_$provider") else putString("ai_key_$provider", sealed)
            putString("ai_host_$provider", clean.host)
            putString("ai_model_$provider", clean.model)
        }
        return true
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
