package info.free.scp.ui.reader

import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.detail.AuthorStyle
import info.free.scp.data.settings.ReaderStyle
import info.free.scp.ui.theme.DayColors
import info.free.scp.ui.theme.NightColors
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** 给 tools/reader-bench 用：把接口返回的正文样本拼成应用实际加载的 HTML。没有 `-PreaderSamples=目录` 时跳过。
 * 目录里是 `文章名.json`（接口原样返回）和可选的 `pages/文章名.html`（原站页面，用来取作者样式）。 */
@RunWith(RobolectricTestRunner::class)
class ReaderExportTest {
    @Test
    fun exportSamples() {
        val source = System.getProperty("reader.samples").orEmpty()
        assumeTrue(source.isNotEmpty())
        val target = File(source, "html").apply { mkdirs() }
        val timing = StringBuilder()
        val files = File(source).listFiles { file -> file.extension == "json" }.orEmpty().sorted()
        repeat(2) { files.forEach { compose(it, false) } } // 先让 JIT 热起来，再计时
        files.forEach { file ->
            val name = file.nameWithoutExtension
            for (night in listOf(false, true)) File(target, "$name-${if (night) "night" else "day"}.html").writeText(compose(file, night))
            val page = File(source, "pages/$name.html")
            if (page.isFile) File(target, "$name-original.html").writeText(compose(file, false, AuthorStyle.parse(page.readText())))
            val body = body(file)
            val start = System.nanoTime()
            ReaderHtml.toTraditional(body)
            val converted = System.nanoTime()
            compose(file, false)
            timing.append("$name,${body.length},${(converted - start) / 1000},${(System.nanoTime() - converted) / 1000}\n")
        }
        File(target, "timing.csv").writeText("name,chars,s2t_us,compose_us\n$timing")
    }

    private fun body(file: File) = JSONObject(file.readText()).getJSONArray("results").optString(0)

    private fun compose(file: File, night: Boolean, author: AuthorStyle? = null): String {
        val name = file.nameWithoutExtension
        val frame = ReaderFrame("${name.uppercase()} - 示例标题", null, listOf("safe", "原创"), entry(1), entry(2))
        val look = readerLook(if (night) NightColors else DayColors, ReaderStyle(), night, 56f, 64f)
        return ReaderHtml.compose(ReaderHtml.prepare(body(file), false), frame, look, false, author = author)
    }

    private fun entry(id: Int) = CatalogEntry(id, id, "SCP-$id - 相邻文章", "/scp-$id", 1)
}
