package info.free.scp.data.ai

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/** 用本地服务器按三家公开文档的格式应答，检查请求和流式解析。 */
class AiClientTest {
    private class Seen(val path: String, val headers: Map<String, String>, val body: JsonObject)

    private val seen = ArrayList<Seen>()
    private val replies = ArrayDeque<Pair<Int, String>>()
    private val pool = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
        executor = pool
        createContext("/") { exchange ->
            val body = exchange.requestBody.readBytes().decodeToString()
            seen += Seen(exchange.requestURI.toString(), exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() },
                if (body.isEmpty()) JsonObject(emptyMap()) else Json.parseToJsonElement(body).jsonObject)
            val (status, text) = replies.removeFirst()
            val bytes = text.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }
    private val host = "http://localhost:${server.address.port}"
    private val client = AiClient(OkHttpClient.Builder().build()) { }
    private val prompt = AiPrompt("系统", "资料", "问题", listOf(AiTurn("前一问", "前一答")))

    @After fun stop() {
        server.stop(0)
        pool.shutdownNow()
    }

    private fun config(provider: AiProvider, model: String) =
        AiConfig(provider, AiProvider.entries.associateWith { AiAccess("secret-key-1234", host, model) })

    private fun sse(vararg events: String) = events.joinToString("") { "data: $it\n\n" }

    @Test fun anthropic() = runBlocking {
        replies += 200 to "event: message_start\n" + sse(
            """{"type":"message_start","message":{"usage":{"input_tokens":10,"cache_read_input_tokens":90,"cache_creation_input_tokens":5}}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"想"}}""",
            """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"你"}}""",
            """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"好"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":7}}""", """{"type":"message_stop"}"""
        )
        val partial = ArrayList<String>()
        val reply = client.complete(config(AiProvider.ANTHROPIC, "claude-opus-5-6"), Effort.XHIGH, prompt) { partial += it }
        assertEquals(AiReply("你好", AiUsage(105, 7, 90), Effort.XHIGH, false), reply)
        assertEquals("你", partial.first())
        val request = seen.single()
        assertEquals("/v1/messages", request.path)
        assertEquals("secret-key-1234", request.headers["x-api-key"])
        assertEquals("xhigh", request.body["output_config"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
        assertEquals("adaptive", request.body["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertFalse("采样参数会被拒绝", "temperature" in request.body)
        assertFalse("自定义地址不带官方的测试功能", "fallbacks" in request.body || "anthropic-beta" in request.headers)
        val messages = request.body["messages"]!!.jsonArray
        assertEquals(listOf("user", "assistant", "user"), messages.map { it.jsonObject["role"]!!.jsonPrimitive.content })
        val first = messages[0].jsonObject["content"]!!.jsonArray
        assertEquals("资料", first[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertTrue("cache_control" in first[0].jsonObject)
    }

    @Test fun olderClaudeUsesBudget() = runBlocking {
        replies += 200 to sse("""{"type":"content_block_delta","delta":{"type":"text_delta","text":"好"}}""")
        client.complete(config(AiProvider.ANTHROPIC, "claude-haiku-4-5"), Effort.HIGH, prompt)
        assertEquals("16384", seen.single().body["thinking"]!!.jsonObject["budget_tokens"]!!.jsonPrimitive.content)
        assertFalse("output_config" in seen.single().body)
    }

    @Test fun officialHostEnablesFallback() {
        val request = AiProtocol.request(AiProvider.ANTHROPIC, AiAccess("k", AiProvider.ANTHROPIC.host, "claude-opus-5-6"), prompt, Effort.LOW)
        assertEquals("server-side-fallback-2026-07-01", request.header("anthropic-beta"))
        assertNull(AiProtocol.request(AiProvider.ANTHROPIC, AiAccess("k", AiProvider.ANTHROPIC.host, "claude-haiku-5-5"), prompt, Effort.LOW).header("anthropic-beta"))
    }

    @Test fun openAi() = runBlocking {
        replies += 200 to sse(
            """{"choices":[{"delta":{"role":"assistant","content":""},"finish_reason":null}],"usage":null}""",
            """{"choices":[{"delta":{"content":"你好"},"finish_reason":null}]}""", """{"choices":[{"delta":{},"finish_reason":"length"}]}""",
            """{"choices":[],"usage":{"prompt_tokens":20,"completion_tokens":5,"prompt_tokens_details":{"cached_tokens":8}}}""", "[DONE]"
        )
        val reply = client.complete(config(AiProvider.OPENAI, "gpt-6.2-sol"), Effort.HIGH, prompt)
        assertEquals(AiReply("你好", AiUsage(20, 5, 8), Effort.HIGH, true), reply)
        val request = seen.single()
        assertEquals("/chat/completions", request.path)
        assertEquals("Bearer secret-key-1234", request.headers["authorization"])
        assertEquals("high", request.body["reasoning_effort"]!!.jsonPrimitive.content)
        assertEquals("资料\n\n前一问", request.body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test fun gemini() = runBlocking {
        replies += 200 to sse(
            """{"candidates":[{"content":{"parts":[{"text":"思考","thought":true},{"text":"你好"}]}}]}""",
            """{"candidates":[{"content":{"parts":[{"text":"。"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":30,"candidatesTokenCount":4,"thoughtsTokenCount":6}}"""
        )
        val reply = client.complete(config(AiProvider.GEMINI, "gemini-helium"), Effort.MAX, prompt)
        assertEquals("你好。", reply.text)
        assertEquals(AiUsage(30, 10, 0), reply.usage)
        val request = seen.single()
        assertEquals("/v1beta/models/gemini-helium:streamGenerateContent?alt=sse", request.path)
        assertEquals("secret-key-1234", request.headers["x-goog-api-key"])
        assertFalse("密钥不能出现在网址里", "secret" in request.path)
        assertEquals("XHIGH", request.body["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject["thinkingLevel"]!!.jsonPrimitive.content)
        assertEquals(listOf("user", "model", "user"), request.body["contents"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content })
    }

    @Test fun stepsDownWhenEffortIsNotSupported() = runBlocking {
        val good = sse("""{"choices":[{"delta":{"content":"好"}}]}""")
        replies += 400 to """{"error":{"message":"Unsupported value: 'reasoning_effort' does not support 'max'"}}"""
        replies += 200 to good
        replies += 200 to good
        val config = config(AiProvider.OPENAI, "steps-${server.address.port}")
        assertEquals(Effort.XHIGH, client.complete(config, Effort.MAX, prompt).effort)
        assertEquals(Effort.XHIGH, client.complete(config, Effort.MAX, prompt).effort)
        assertEquals("第二次直接用已知可行的档位", listOf("max", "xhigh", "xhigh"), seen.map { it.body["reasoning_effort"]!!.jsonPrimitive.content })
    }

    private fun failure(provider: AiProvider = AiProvider.OPENAI): String = runBlocking {
        try {
            client.complete(config(provider, "m"), Effort.LOW, prompt)
            fail("应当失败")
            ""
        } catch (expected: AiException) {
            expected.message.orEmpty()
        }
    }

    @Test fun explainsFailures() {
        replies += 401 to """{"error":{"message":"Incorrect API key provided: secret-key-1234."}}"""
        failure().let {
            assertTrue(it, it.startsWith("密钥无效"))
            assertFalse("报错里不能带出密钥", "secret-key-1234" in it)
        }
        repeat(3) { replies += 429 to "{}" }
        assertTrue(failure().startsWith("请求太频繁"))
        assertEquals("限流时重试两次", 4, seen.size)
        replies += 200 to sse("""{"type":"message_delta","delta":{"stop_reason":"refusal"}}""")
        assertTrue(failure(AiProvider.ANTHROPIC).startsWith("模型拒绝回答"))
        replies += 200 to sse("""{"promptFeedback":{"blockReason":"SAFETY"}}""")
        assertTrue(failure(AiProvider.GEMINI).startsWith("模型拒绝回答"))
        replies += 200 to "<html>登录</html>"
        assertTrue(failure().startsWith("接口没有返回内容"))
    }

    @Test fun refusesPlainHttpAndBrokenKeys() {
        listOf(AiAccess("k", "http://example.com", "m"), AiAccess("密钥", "https://example.com", "m"), AiAccess("k", "随便写的", "m")).forEach {
            try {
                AiProtocol.request(AiProvider.OPENAI, it, prompt, null)
                fail(it.toString())
            } catch (expected: AiException) {
                assertFalse("k" == expected.message)
            }
        }
        assertFalse("secret" in AiAccess("secret", "h", "m").toString())
    }

    @Test fun listsModels() = runBlocking {
        replies += 200 to """{"models":[{"name":"models/gemini-helium","supportedGenerationMethods":["generateContent"]},{"name":"models/gemini-embedding-2","supportedGenerationMethods":["embedContent"]}]}"""
        assertEquals(listOf("gemini-helium"), client.models(config(AiProvider.GEMINI, "")))
        replies += 200 to """{"data":[{"id":"gpt-6-luna"},{"id":"whisper-1"}]}"""
        assertEquals(listOf("gpt-6-luna"), client.models(config(AiProvider.OPENAI, "")))
    }

    @Test fun cancellingClosesTheConnection() = runBlocking {
        val dropped = CountDownLatch(1)
        val streaming = CompletableDeferred<Unit>()
        server.removeContext("/")
        server.createContext("/") { exchange ->
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(200, 0)
            try {
                while (true) {
                    exchange.responseBody.write(sse("""{"choices":[{"delta":{"content":"字"}}]}""").toByteArray())
                    exchange.responseBody.flush()
                    Thread.sleep(20)
                }
            } catch (_: Exception) {
                dropped.countDown()
            }
        }
        val job = launch(Dispatchers.IO) { client.complete(config(AiProvider.OPENAI, "m"), Effort.LOW, prompt) { streaming.complete(Unit) } }
        withTimeout(10_000) { streaming.await() }
        withTimeout(5_000) { job.cancelAndJoin() }
        assertTrue("取消后服务端应当发现连接已断开", dropped.await(5, java.util.concurrent.TimeUnit.SECONDS))
    }

    @Test fun cleansHosts() {
        assertEquals("https://a.com", cleanHost(AiProvider.ANTHROPIC, " https://a.com/v1/ "))
        assertEquals("https://a.com/v1", cleanHost(AiProvider.OPENAI, "https://a.com/v1/"))
        assertEquals(AiProvider.GEMINI.host, cleanHost(AiProvider.GEMINI, " "))
    }
}
