package info.free.scp.data.ai

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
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
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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

    private fun config(provider: AiProvider, model: String, info: ModelInfo? = null) =
        AiConfig(provider, AiProvider.entries.associateWith { AiAccess("secret-key-1234", host, model, info) })

    private fun levels(model: String, vararg levels: String) = ModelInfo(model, style = ThinkingStyle.LEVELS, levels = levels.toList())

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
        val reply = client.complete(config(AiProvider.ANTHROPIC, "claude-opus-5-6"), "xhigh", prompt) { partial += it }
        assertEquals(AiReply("你好", AiUsage(105, 7, 90), "xhigh", false), reply)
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
        val info = ModelInfo("old", maxOutput = 20_000, style = ThinkingStyle.BUDGET, levels = listOf("low", "medium", "high"))
        client.complete(config(AiProvider.ANTHROPIC, "old", info), Effort.MEDIUM, prompt)
        val body = seen.single().body
        assertEquals("8192", body["thinking"]!!.jsonObject["budget_tokens"]!!.jsonPrimitive.content)
        assertEquals("20000", body["max_tokens"]!!.jsonPrimitive.content)
        assertFalse("output_config" in body)
    }

    @Test fun modelsWithoutThinkingGetNoParameters() = runBlocking {
        replies += 200 to sse("""{"choices":[{"delta":{"content":"好"}}]}""")
        val reply = client.complete(config(AiProvider.OPENAI, "plain", ModelInfo("plain", style = ThinkingStyle.FIXED)), Effort.HIGH, prompt)
        assertNull(reply.effort)
        assertFalse("reasoning_effort" in seen.single().body)
    }

    @Test fun fallbackIsRequestedWithItsBetaHeader() {
        val access = AiAccess("k", AiProvider.ANTHROPIC.host, "any")
        assertEquals("server-side-fallback-2026-07-01", AiProtocol.request(AiProvider.ANTHROPIC, access, prompt, null, fallback = true).header("anthropic-beta"))
        assertNull(AiProtocol.request(AiProvider.ANTHROPIC, access, prompt, null).header("anthropic-beta"))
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
        val reply = client.complete(config(AiProvider.GEMINI, "gemini-helium", levels("gemini-helium", "low", "high", "xhigh")), "max", prompt)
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
        assertEquals("xhigh", client.complete(config, "max", prompt).effort)
        assertEquals("xhigh", client.complete(config, "max", prompt).effort)
        assertEquals("第二次直接用已知可行的档位", listOf("max", "xhigh", "xhigh"), efforts())
    }

    private fun efforts() = seen.mapNotNull { it.body["reasoning_effort"]?.jsonPrimitive?.content }

    /* ---------- 查询模型和思考档位 ---------- */

    @Test fun anthropicDescribesItsModels() = runBlocking {
        fun on(value: Boolean) = """{"supported":$value}"""
        replies += 200 to """{"data":[
            {"id":"new","display_name":"New","max_tokens":128000,"max_input_tokens":1000000,"lifecycle":"active","capabilities":{
              "effort":{"supported":true,"low":${on(true)},"medium":${on(true)},"high":${on(true)},"max":${on(true)},"xhigh":null},
              "thinking":{"supported":true,"types":{"adaptive":${on(true)},"enabled":${on(false)}}}}},
            {"id":"old","display_name":"Old","max_tokens":64000,"lifecycle":"deprecated","capabilities":{
              "effort":{"supported":false,"low":${on(false)}},"thinking":{"supported":true,"types":{"adaptive":${on(false)},"enabled":${on(true)}}}}},
            {"id":"plain","capabilities":{"effort":{"supported":false},"thinking":{"supported":false,"types":{}}}}]}"""
        val models = client.models(config(AiProvider.ANTHROPIC, ""))
        assertEquals(ModelInfo("new", "New", 128_000, 1_000_000, false, ThinkingStyle.LEVELS, listOf("low", "medium", "high", "max")), models[0])
        assertEquals(ThinkingStyle.BUDGET, models[1].style)
        assertTrue(models[1].retiring)
        assertEquals(ThinkingStyle.FIXED, models[2].style)
        assertEquals("说明齐全时不再发请求", models[0], client.inspect(config(AiProvider.ANTHROPIC, "new", models[0])))
        assertEquals(1, seen.size)
    }

    @Test fun probesOpenAiLevels() = runBlocking {
        replies += 200 to """{"data":[{"id":"older","created":1},{"id":"m-1","created":2,"shutdown_date":null}]}"""
        replies += 400 to """{"error":{"message":"Invalid value: 'unknown'. Supported values are: 'none', 'low', 'high', and 'ultra'.","param":"reasoning_effort"}}"""
        replies += 200 to "" // ultra
        replies += 400 to """{"error":{"message":"Could not finish the message because max_tokens or model output limit was reached."}}""" // high
        replies += 200 to "" // low
        replies += 400 to """{"error":{"message":"reasoning_effort does not support this value"}}""" // none
        val info = client.inspect(config(AiProvider.OPENAI, "m-1"))
        assertEquals("服务商新增的写法也能认出来", listOf("low", "high", "ultra"), info.levels)
        assertEquals(listOf("unknown", "ultra", "high", "low", "none"), efforts())
        assertTrue("试探要限制输出", seen.drop(1).all { it.body["max_tokens"]!!.jsonPrimitive.content == "16" })
    }

    @Test fun usesTheListInTheErrorWhenItNamesTheModel() = runBlocking {
        replies += 200 to """{"data":[]}"""
        replies += 400 to """{"error":{"message":"Invalid value for reasoning_effort"}}"""
        replies += 400 to """{"error":{"message":"Unsupported value: 'max' is not supported with the 'm-2' model for reasoning_effort. Supported values are: 'medium', 'low', and 'high'."}}"""
        assertEquals(levels("m-2", "low", "medium", "high"), client.inspect(config(AiProvider.OPENAI, "m-2")))
    }

    @Test fun admitsWhenTheServiceDoesNotValidate() = runBlocking {
        replies += 404 to "{}"
        replies += 200 to ""
        assertEquals(ThinkingStyle.UNCHECKED, client.inspect(config(AiProvider.OPENAI, "m-3")).style)
    }

    @Test fun probesGeminiLevels() = runBlocking {
        val refused = 400 to """{"error":{"message":"Thinking level is not supported for this model."}}"""
        val list = 200 to """{"models":[{"name":"models/g","displayName":"G","outputTokenLimit":65536,"inputTokenLimit":1048576,"thinking":true,"supportedGenerationMethods":["generateContent"]},
            {"name":"models/plain","supportedGenerationMethods":["generateContent"]}]}"""
        replies += list
        replies += refused
        repeat(3) { replies += 200 to "" }
        replies += refused
        assertEquals(ModelInfo("g", "G", 65_536, 1_048_576, false, ThinkingStyle.LEVELS, listOf("low", "medium", "high")), client.inspect(config(AiProvider.GEMINI, "g")))
        assertEquals("XHIGH", seen[1].body["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject["thinkingLevel"]!!.jsonPrimitive.content)
        replies += list
        repeat(5) { replies += refused }
        assertEquals("一档都不认的思考模型改用 token 数", ThinkingStyle.BUDGET, client.inspect(config(AiProvider.GEMINI, "g")).style)
        replies += list
        assertEquals(ThinkingStyle.FIXED, client.inspect(config(AiProvider.GEMINI, "plain")).style)
    }

    @Test fun probingStopsOnRealProblems() = runBlocking {
        replies += 200 to """{"data":[]}"""
        replies += 401 to "{}"
        try {
            client.inspect(config(AiProvider.OPENAI, "m-4"))
            fail("密钥无效时不能当成不支持")
        } catch (expected: AiException) {
            assertTrue(expected.message!!.startsWith("密钥无效"))
        }
    }

    /** Android 上主线程碰网络会直接闪退，读取和关闭响应都算。JVM 不检查，这里在响应体上自己检查。 */
    @Test fun neverTouchesTheNetworkOnTheCallingThread() {
        val caller = Executors.newSingleThreadExecutor { Thread(it, "caller") }.asCoroutineDispatcher()
        val touched = java.util.Collections.synchronizedList(ArrayList<String>())
        fun check(what: String) {
            if (Thread.currentThread().name.startsWith("caller")) touched += what
        }
        val guarded = AiClient(OkHttpClient.Builder().addInterceptor { chain ->
            val response = chain.proceed(chain.request())
            val source = object : okio.ForwardingSource(response.body.source()) {
                override fun read(sink: okio.Buffer, byteCount: Long): Long = super.read(sink, byteCount).also { check("read") }
                override fun close() = super.close().also { check("close") }
            }
            response.newBuilder().body(source.buffer().asResponseBody(response.body.contentType(), response.body.contentLength())).build()
        }.build()) { }
        replies += 200 to """{"data":[{"id":"m-5"}]}"""
        replies += 400 to """{"error":{"message":"bad reasoning_effort"}}"""
        repeat(7) { replies += 200 to sse("{}") }
        replies += 200 to sse("""{"choices":[{"delta":{"content":"好"}}]}""")
        runBlocking(caller) {
            guarded.inspect(config(AiProvider.OPENAI, "m-5"))
            guarded.complete(config(AiProvider.OPENAI, "m-5"), Effort.LOW, prompt)
        }
        caller.close()
        assertEquals(emptyList<String>(), touched)
    }

    @Test fun picksTheNearestLevel() {
        assertEquals("high", Effort.nearest(listOf("low", "high"), "max"))
        assertEquals("low", Effort.nearest(listOf("low", "high"), "medium"))
        assertEquals("medium", Effort.nearest(listOf("medium", "high"), "low"))
        assertNull(Effort.nearest(emptyList(), "low"))
        assertEquals("ultra", Effort.label("ultra"))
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
        assertEquals(listOf("gemini-helium"), client.models(config(AiProvider.GEMINI, "")).map { it.id })
        replies += 200 to """{"data":[{"id":"gpt-6-luna"},{"id":"whisper-1"}]}"""
        assertEquals(listOf("gpt-6-luna"), client.models(config(AiProvider.OPENAI, "")).map { it.id })
        // OpenRouter 的写法
        replies += 200 to """{"data":[{"id":"x/a","name":"A","architecture":{"output_modalities":["text"]},"supported_parameters":["reasoning"],"reasoning":{"supported_efforts":["high","low"]}},
            {"id":"x/b","architecture":{"output_modalities":["text","image"]},"supported_parameters":["seed"]},{"id":"x/c","architecture":{"output_modalities":["image"]}}]}"""
        val routed = client.models(config(AiProvider.OPENAI, ""))
        assertEquals(listOf("x/a", "x/b"), routed.map { it.id })
        assertEquals(listOf("low", "high"), routed[0].levels)
        assertEquals(ThinkingStyle.FIXED, routed[1].style)
    }

    @Test fun aBrokenStreamIsNotTakenForAnAnswer() {
        val broken = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        broken.createContext("/") { exchange ->
            // 说好有 9999 个字节，写了一半就断开
            exchange.sendResponseHeaders(200, 9_999)
            exchange.responseBody.write("data: {\"choices\":[{\"delta\":{\"content\":\"写了一半\"}}]}\n\n".toByteArray())
            exchange.responseBody.flush()
            Thread.sleep(200)
            exchange.close()
        }
        broken.start()
        try {
            val seen = ArrayList<String>()
            val access = AiAccess("key", "http://localhost:${broken.address.port}", "m")
            val config = AiConfig(AiProvider.OPENAI, AiProvider.entries.associateWith { access })
            val failure = assertThrows(AiException::class.java) { runBlocking { AiClient(OkHttpClient()) { }.complete(config, Effort.LOW, AiPrompt("", "", "")) { seen += it } } }
            assertEquals("连接中断，回答没有写完", failure.message)
            assertEquals(listOf("写了一半"), seen)
        } finally {
            broken.stop(0)
        }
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
