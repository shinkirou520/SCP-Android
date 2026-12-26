package info.free.scp.ui

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.children
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.sun.net.httpserver.HttpServer
import info.free.scp.MainActivity
import info.free.scp.SCPConstants.HISTORY_TYPE
import info.free.scp.SCPConstants.LATER_TYPE
import info.free.scp.Startup
import info.free.scp.bean.ScpRecordModel
import info.free.scp.data.ai.AiAccess
import info.free.scp.data.ai.AiProvider
import info.free.scp.data.ai.AiSettings
import info.free.scp.data.ai.KeyBox
import info.free.scp.db.AppInfoDatabase
import info.free.scp.db.DetailDatabase
import info.free.scp.db.ReadRecordDao
import info.free.scp.ui.reader.ReaderWebView
import info.free.scp.util.PreferenceUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.InetSocketAddress

/**
 * 用真实的应用和内置目录库走一遍主要页面，加 `-Pscreenshots` 时截图。
 * WebView 在 JVM 上没有内容，阅读页只能检查应用自己的栏和面板。
 * 数据库等是进程内单例，所以几种屏幕放在同一个测试里依次启动。
 */
@OptIn(ExperimentalRoborazziApi::class, ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    /** 所有请求都连到一个不通的代理，测试不依赖网络。应用启动前就要生效。 */
    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        private val saved = PROXY.keys.associateWith(System::getProperty)
        override fun before() = PROXY.forEach { (key, value) -> System.setProperty(key, value) }
        override fun after() = saved.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) }
    }).around(createEmptyComposeRule().also { rule = it })

    private lateinit var rule: ComposeTestRule

    private var prefix = ""

    private fun shot(name: String) {
        rule.waitForIdle()
        captureScreenRoboImage("build/screenshots/$prefix-$name.png")
    }

    private fun find(matcher: SemanticsMatcher) = rule.waitUntilAtLeastOneExists(matcher, 20_000)

    private fun tap(matcher: SemanticsMatcher, last: Boolean = false) {
        find(matcher)
        rule.onAllNodes(matcher).let { if (last) it.onLast() else it.onFirst() }.performClick()
        rule.waitForIdle()
    }

    private fun tab(name: String) = tap(hasText(name), last = true)
    private fun back() = tap(hasContentDescription("返回"))

    @Test
    fun walkThroughEveryLayout() {
        runBlocking { withTimeout(60_000) { Startup.awaitAll() } }
        seedArticle()
        AiSettings.box = object : KeyBox {
            override fun seal(text: String) = "sealed:$text"
            override fun open(sealed: String) = sealed.removePrefix("sealed:")
        }
        launch("phone", "w411dp-h891dp-notnight-xhdpi") { phone("SCP-CN-002") }
        records { save(ScpRecordModel("/scp-cn-003", "SCP-CN-003", LATER_TYPE)) }
        launch("night", "w411dp-h891dp-night-xhdpi") { phone("SCP-CN-003") }
        launch("tablet", "w1280dp-h800dp-notnight-xhdpi", ::tablet)
        launch("tablet-night", "w800dp-h1280dp-night-xhdpi", ::tablet)
        launch("landscape", "w891dp-h411dp-land-night-xhdpi", ::landscape)
    }

    /** 只有 SCP-CN-002 和它链接的 SCP-173 有离线正文，其余文档走“加载失败”。 */
    private fun seedArticle() {
        DetailDatabase.ready = true
        checkNotNull(DetailDatabase.getInstance()).openHelper.writableDatabase.execSQL(
            "INSERT INTO scp_detail (link, detail, not_found, tags) VALUES ('/scp-cn-002', ?, 0, 'safe'), ('/scp-173', ?, 0, 'euclid')",
            arrayOf(ARTICLE, "<div id=\"page-content\"><p>雕像的收容记录。</p></div>"))
    }

    /** 冒充服务商的本地服务器，按提示词里的标记决定回什么。请求走的是应用真正的网络代码。 */
    private val service = HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
        createContext("/") { exchange ->
            val prompt = exchange.requestBody.readBytes().decodeToString()
            fun answer(status: Int, body: String) {
                val bytes = body.toByteArray()
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            if (exchange.requestURI.path == "/models") {
                return@createContext answer(200, """{"data":[{"id":"demo-large","created":3},{"id":"demo-small","created":2},{"id":"demo-embedding","created":1}]}""")
            }
            if ("\"reasoning_effort\":\"unknown\"" in prompt && "demo-small" in prompt) return@createContext answer(400, """{"error":{"message":"Unsupported value:
                reasoning_effort 'unknown' with demo-small. Supported values are: 'none', 'minimal', 'low', 'medium', 'high', 'xhigh', and 'max'."}}""".replace(Regex("\\s+"), " "))
            if ("\"reasoning_effort\":\"unknown\"" in prompt) return@createContext answer(400, """{"error":{"message":"Unsupported value: 'reasoning_effort'
                does not support 'unknown' with demo-large. Supported values are: 'low', 'medium', 'high', and 'xhigh'."}}""".replace(Regex("\\s+"), " "))
            val text = when {
                "<待核对>" in prompt -> "1|支持\n2|支持\n3|支持\n4|不支持|原文没有写是谁做的\n5|支持"
                "<标签表>" in prompt -> "标签：逆模因\n关键词：遗忘、记不住\n编号：SCP-055"
                "提到它的原句" in prompt -> "1|文中直接链接到它，说明两者的关系"
                "<候选>" in prompt -> "1|标签是逆模因，摘要提到没有人能记住它的样子\n2|标签和“看过就忘”相符\n3|同样属于逆模因，摘要里提到记忆消失"
                else -> ANSWER
            }
            answer(200, """data: {"choices":[{"delta":{"content":${JSONObject.quote(text)}}}],"usage":{"prompt_tokens":12840,"completion_tokens":932}}""")
        }
        start()
    }

    @After fun stopService() = service.stop(0)

    private fun connectAi() {
        AiSettings.update { copy(provider = AiProvider.OPENAI) }
        assertTrue(AiSettings.setAccess(AiProvider.OPENAI, AiAccess("test-key-for-screens", "http://localhost:${service.address.port}", "")))
    }

    private fun analyse(entry: SemanticsMatcher) {
        tap(entry)
        find(hasText("要点速览"))
        shot("analysis-start")
        tap(hasText("要点速览"))
        find(hasText("这段文字会让读到它的人相信自己无罪。"))
        find(hasText("4 条都找到了原文", substring = true))
        rule.onAllNodes(hasText("AI 挑选了 1 篇相关文章")).onFirst().performScrollTo()
        tap(hasText("AI 挑选了 1 篇相关文章"))
        find(hasText("文中直接链接到它，说明两者的关系"))
        shot("analysis-picked")
        tap(hasText("AI 挑选了 1 篇相关文章"))
        rule.onAllNodes(hasText("2 条没有通过核对", substring = true)).onFirst().performScrollTo()
        tap(hasText("2 条没有通过核对", substring = true))
        find(hasText("引文在原文里找不到"))
        find(hasText("引文不足以支持：原文没有写是谁做的"))
        shot("analysis-rejected")
        rule.onAllNodes(hasText("这段文字会让读到它的人相信自己无罪。")).onFirst().performScrollTo()
        tap(hasText("这段文字会让读到它的人相信自己无罪。"))
        find(hasText("在文中查看"))
        shot("analysis")
    }

    private fun smartSearch() {
        tap(hasText("智能"))
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("看过就会忘掉它的怪物")
        shot("smart-start")
        rule.onAllNodes(hasSetTextAction()).onFirst().performImeAction()
        find(hasText("标签是逆模因", substring = true))
        shot("smart")
    }

    /** JVM 上的 WebView 不执行脚本，由测试替页面发消息。 */
    private fun readerPage(): ReaderWebView {
        lateinit var page: ReaderWebView
        rule.waitUntil(20_000) {
            activity.window.decorView.descendants().filterIsInstance<ReaderWebView>().firstOrNull { shadowOf(it).lastLoadDataWithBaseURL != null }
                ?.also { page = it } != null
        }
        rule.runOnUiThread { page.onMessage?.invoke(JSONObject().put("t", "ready")) }
        rule.waitForIdle()
        return page
    }

    private fun checkArticle() {
        val loaded = shadowOf(readerPage()).lastLoadDataWithBaseURL
        assertEquals("https://scp-wiki-cn.wikidot.com/scp-cn-002", loaded.baseUrl)
        listOf(">SCP-CN-002</span>无罪论", ">Safe</span>", "https://scp-wiki.wdfiles.com/a.png", "scp-reader://next", "scp-reader://previous", "scp-reader://tag/")
            .forEach { assertTrue(it, it in loaded.data) }
        if (System.getProperty("roborazzi.test.record") == "true") File("build/screenshots/$prefix-reader.html").writeText(loaded.data)
    }

    private fun <T> records(work: ReadRecordDao.() -> T): T = runBlocking(Dispatchers.IO) { AppInfoDatabase.getInstance().readRecordDao().work() }
    private fun shelfOf(link: String) = records { getInfoByLink(link)?.viewListType }

    /** 正文显示出来才写历史；之后刷新、换繁简、换样式都会再次收到 ready，不能重复加分。 */
    private fun checkOpenedOnce() {
        rule.waitUntil(10_000) { shelfOf("/scp-cn-002") == HISTORY_TYPE }
        rule.waitUntil(10_000) { PreferenceUtil.getPoint() == 4 } // 启动 +1，收藏 +2，打开 +1
        repeat(3) { readerPage() }
        Thread.sleep(300)
        assertEquals(4, PreferenceUtil.getPoint())
    }

    /** 滚动中上下栏收起又出现、在面板里打字，都不该让整个阅读页或已有的结果重组。 */
    private fun checkRecompositions() {
        val page = readerPage()
        val bars = RecompositionCounter.count {
            repeat(4) {
                rule.runOnUiThread { page.onMessage?.invoke(JSONObject().put("t", "tap")) }
                rule.waitForIdle()
            }
        }
        val typing = RecompositionCounter.count {
            "谁写的".forEach {
                rule.onNode(hasSetTextAction()).performTextInput(it.toString())
                rule.waitForIdle()
            }
        }
        println("重组次数 上下栏：$bars\n重组次数 打字：$typing")
        listOf(bars, typing).forEach { counts ->
            listOf("ReaderScreen", "AnalysisContent", "AnalysisCard").forEach { assertEquals("$it $counts", null, counts[it]) }
        }
        rule.onNode(hasSetTextAction()).performTextReplacement("")
    }

    private lateinit var activity: MainActivity

    private fun launch(name: String, qualifiers: String, steps: () -> Unit) {
        prefix = name
        RuntimeEnvironment.setQualifiers(qualifiers)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity = it }
            steps()
        }
    }

    private fun phone(document: String) {
        find(hasText("最近更新"))
        shot("home")
        tab("目录")
        find(hasText("SCP-CN 系列"))
        shot("browse")
        tap(hasText("SCP-CN 系列"))
        find(hasText(document))
        shot("list")
        tap(hasText(document))
        tap(hasText("收藏"))
        find(hasText("已收藏"))
        shot("reader")
        if (document == "SCP-CN-002") {
            checkArticle()
            checkOpenedOnce()
            tap(hasText("解读"))
            find(hasText("还没有设置 AI"))
            shot("analysis-setup")
            tap(hasText("去设置"))
            find(hasText("还没有填写"))
            shot("ai-settings-empty")
            connectAi()
            tap(hasText("还没有选择"))
            find(hasText("demo-small"))
            shot("ai-models")
            assertTrue(rule.onAllNodes(hasText("demo-embedding")).fetchSemanticsNodes().isEmpty())
            tap(hasText("demo-large"))
            find(hasText("低、中、高、很高"))
            find(hasText("还没有选择，选好后才会核对"))
            rule.onNode(hasText("核对用的模型")).performScrollTo()
            tap(hasText("核对用的模型"))
            shot("ai-check-models")
            tap(hasText("demo-small"))
            find(hasText("核对时的思考强度"))
            rule.onNode(hasText("核对时的思考强度")).performScrollTo()
            shot("ai-check")
            tap(hasText("测试"))
            find(hasText("连接正常", substring = true))
            shot("ai-settings")
            rule.onAllNodes(hasText("清除分析记录")).onFirst().performScrollTo()
            shot("ai-settings-more")
            back()
            val page = shadowOf(readerPage())
            analyse(hasText("解读"))
            tap(hasText("在文中查看"))
            assertEquals("Reader.quote(\"读过这段文字的人都会相信自己没有犯过任何错误\")", page.lastEvaluatedJavascript)
            rule.runOnUiThread { page.lastEvaluatedJavascriptCallback.onReceiveValue("true") }
            find(hasText("回到解读"))
            shot("analysis-jump")
            tap(hasText("排版"))
            find(hasText("衬线字体"))
            shot("reader-style")
            return
        }
        assertEquals("没打开成功的文章留在待读里", LATER_TYPE, shelfOf("/scp-cn-003"))
        assertEquals("也不加积分，只有启动 +1、收藏 +2", 7, PreferenceUtil.getPoint())
        tap(hasText("评论"))
        find(hasText("评论加载失败"))
        shot("comments")
        back()
        back()
        tab("首页")
        tap(hasText("编号、标题或正文"))
        smartSearch()
    }

    /** 手机横过来够宽，会用双栏，但只有四百多 dp 高；读到一半转回竖屏，网页不能重建。 */
    private fun landscape() {
        find(hasText("最近更新"))
        shot("home")
        tab("目录")
        tap(hasText("SCP-CN 系列"))
        tap(hasText("SCP-CN-002"))
        find(hasContentDescription("加入待读"))
        checkArticle()
        shot("reader")
        val page = readerPage()
        val loads = shadowOf(page).lastLoadDataWithBaseURL
        rotate("w411dp-h891dp-port-night-xhdpi")
        find(hasText("解读"))
        assertSame("旋转后还是同一个网页", page, readerPage())
        assertSame("而且没有重新加载", loads, shadowOf(page).lastLoadDataWithBaseURL)
        shot("rotated")
        rotate("w891dp-h411dp-land-notnight-xhdpi")
        tap(hasContentDescription("全屏阅读"))
        tap(hasContentDescription("AI 解读"))
        find(hasSetTextAction())
        shot("analysis")
    }

    private fun rotate(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        rule.runOnUiThread { activity.onConfigurationChanged(activity.resources.configuration) }
        rule.waitForIdle()
    }

    private fun tablet() {
        find(hasText("最近更新"))
        shot("home")
        tab("目录")
        tap(hasText("SCP-CN 系列"))
        tap(hasText("SCP-CN-002"))
        find(hasContentDescription("加入待读"))
        checkArticle()
        if (prefix == "tablet") {
            // 全屏阅读时有地方把解读放在文章旁边
            tap(hasContentDescription("全屏阅读"))
            analyse(hasContentDescription("AI 解读"))
            checkRecompositions()
            tap(hasContentDescription("关闭解读"))
            tap(hasContentDescription("恢复双栏"))
        }
        tap(hasContentDescription("评论"))
        shot("reader")
        tab("书架")
        tap(hasText("历史"))
        shot("history")
        tab("首页")
        tap(hasText("标签"))
        find(hasText("1000 篇以上"))
        shot("tags")
        back()
        tap(hasText("编号、标题或正文"))
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("173")
        find(hasText("SCP-173"))
        shot("search")
        smartSearch()
        back()
        tab("我的")
        find(hasText("本地数据"))
        shot("me")
        tap(hasText("设置"))
        find(hasText("主题与排版"))
        shot("settings")
        back()
        tap(hasText("本地数据"))
        shot("data")
    }
}

private val PROXY = mapOf("https.proxyHost" to "localhost", "https.proxyPort" to "1", "http.proxyHost" to "localhost", "http.proxyPort" to "1")

private const val ARTICLE = """<div id="page-content"><p><strong>项目编号：</strong> SCP-CN-002</p>
<h1><span>描述</span></h1><p>SCP-CN-002是一段文字。<a href="/scp-173">SCP-173</a></p><img src="http://scp-wiki.wdfiles.com/a.png">
<h2><span>附录</span></h2><p>记录。</p><p>读过这段文字的人都会相信自己没有犯过任何错误。效果在三天后消失，部分受试者事后表示后悔。</p>
<p>原件存放在一间没有窗户的房间里，只有戴着特制眼镜的人员可以进入。</p></div>"""

private const val ANSWER = """## 概况
- 这段文字会让读到它的人相信自己无罪。[[A5|读过这段文字的人都会相信自己没有犯过任何错误]]
- 效果只持续三天。[[A5|效果在三天后消失]]
## 收容
- 原件放在没有窗户的房间里，进入时要戴特制眼镜。[[A6|只有戴着特制眼镜的人员可以进入]]
- 眼镜由站点的工程师制作。[[A6|只有戴着特制眼镜的人员可以进入]]
- 推测：后悔的人想起了自己做过的事。[[A5|部分受试者事后表示后悔]]
- 原件已经被烧毁。[[A6|原件在火灾中烧毁]]
- 原文没有提到这段文字的来历。"""

private fun View.descendants(): Sequence<View> = sequence {
    yield(this@descendants)
    if (this@descendants is ViewGroup) children.forEach { yieldAll(it.descendants()) }
}
