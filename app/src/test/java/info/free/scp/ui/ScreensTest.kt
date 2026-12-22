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
import androidx.compose.ui.test.performTextInput
import androidx.core.view.children
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import info.free.scp.MainActivity
import info.free.scp.Startup
import info.free.scp.db.DetailDatabase
import info.free.scp.ui.reader.ReaderWebView
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
        rule.waitUntil(30_000) { Startup.ready.value }
        seedArticle()
        launch("phone", "w411dp-h891dp-notnight-xhdpi") { phone("SCP-CN-002") }
        launch("night", "w411dp-h891dp-night-xhdpi") { phone("SCP-CN-003") }
        launch("tablet", "w1280dp-h800dp-notnight-xhdpi", ::tablet)
        launch("tablet-night", "w800dp-h1280dp-night-xhdpi", ::tablet)
    }

    /** 只有 SCP-CN-002 有离线正文，其余文档走“加载失败”。 */
    private fun seedArticle() {
        DetailDatabase.ready = true
        checkNotNull(DetailDatabase.getInstance()).openHelper.writableDatabase.execSQL(
            "INSERT INTO scp_detail (link, detail, not_found, tags) VALUES ('/scp-cn-002', ?, 0, 'safe')", arrayOf(ARTICLE))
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
            tap(hasText("排版"))
            find(hasText("衬线字体"))
            shot("reader-style")
            return
        }
        tap(hasText("评论"))
        find(hasText("评论加载失败"))
        shot("comments")
    }

    private fun tablet() {
        find(hasText("最近更新"))
        shot("home")
        tab("目录")
        tap(hasText("SCP-CN 系列"))
        tap(hasText("SCP-CN-002"))
        find(hasContentDescription("加入待读"))
        checkArticle()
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
<h2><span>附录</span></h2><p>记录。</p></div>"""

private fun View.descendants(): Sequence<View> = sequence {
    yield(this@descendants)
    if (this@descendants is ViewGroup) children.forEach { yieldAll(it.descendants()) }
}
