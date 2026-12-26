package info.free.scp.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisFormatTest {
    private val html = """<div id="page-content"><div class="page-rate-widget-box">评分: +25</div>
        <p><strong>项目编号：</strong> SCP-173</p>
        <p>当必须进入SCP-173的收容间时，人员数目不论何时都不得少于<em>三人</em>。<sup class="footnoteref"><a>1</a></sup></p>
        <div class="collapsible-block"><div class="collapsible-block-folded"><a>+ 附录</a></div>
        <div class="collapsible-block-unfolded" style="display:none"><div class="collapsible-block-unfolded-link"><a>- 收起</a></div>
        <div class="collapsible-block-content"><p>项目于1993年移至Site-19。</p></div></div></div>
        <div style="display: none">给脚本看的</div><table><tr><td>对象</td><td>D-9341</td></tr></table>
        <p>参见 <a href="/scp-096">羞涩的人</a>、<a href="http://scp-wiki-cn.wikidot.com/scp-096#toc1">SCP-096</a>、SCP-682 和 SCP-682-1，
        <a href="/forum/t-1">讨论</a>、<a href="https://example.com/x">外站</a>、<a href="/local--files/scp-173/a.png">图</a></p>
        <div class="licensebox"><p>著作信息</p></div></div>"""

    private val docs = listOf(
        SourceDoc("A", "/scp-173", "SCP-173 - 雕像", SourceText.paragraphs(html)),
        SourceDoc("B", "/scp-096", "SCP-096 - 羞涩的人", listOf("SCP-096是一个人形生物。", "任何看到其脸的人都会被追杀。"))
    )

    @Test fun readsParagraphs() {
        val lines = docs[0].paragraphs
        assertEquals("项目编号： SCP-173", lines[0])
        assertEquals("脚注序号不进正文", "当必须进入SCP-173的收容间时，人员数目不论何时都不得少于三人。", lines[1])
        assertTrue("折叠内容也要读", "项目于1993年移至Site-19。" in lines)
        assertTrue("对象 | D-9341" in lines)
        assertTrue("+ 附录" in lines)
        assertFalse(lines.any { "评分" in it || "给脚本" in it || "著作" in it || "收起" in it })
    }

    @Test fun findsRelatedPages() {
        val found = SourceText.mentions(html, "/scp-173")
        assertEquals("/scp-096", found[0].link)
        assertEquals("羞涩的人", found[0].label)
        assertEquals(listOf("/scp-096", "/scp-682"), found.map { it.link })
    }

    private fun parse(text: String) = AnalysisFormat.parse(text, docs)

    @Test fun acceptsRealQuotes() {
        val sections = parse("""
            ## 概况
            - 进入收容间至少要三个人。[[A2|人员数目不论何时都不得少于三人]]
            - 推测：两者都和视线有关。 [[A2|当必须进入 SCP-173 的收容间时]][[B2|任何看到其脸的人]]
            * 原文没有提到它的来历。
            1. **1993年**搬到了 Site-19。【A9｜项目于1993年移至Site-19】
        """.trimIndent())
        val claims = sections.single().claims
        assertEquals("概况", sections.single().title)
        assertTrue(claims.toString(), claims.all { it.problem == null })
        assertEquals("进入收容间至少要三个人。", claims[0].text)
        assertEquals(listOf(true, false), claims[1].citations.map { it.main })
        assertEquals(ClaimKind.GUESS, claims[1].kind)
        assertEquals("两者都和视线有关。", claims[1].text)
        assertEquals(ClaimKind.ABSENT, claims[2].kind)
        assertEquals("段号写错时按引文找回正确的段落", docs[0].paragraphs.indexOf("项目于1993年移至Site-19。") + 1, claims[3].citations.single().number)
        assertEquals("1993年搬到了 Site-19。", claims[3].text)
    }

    @Test fun rejectsInventions() {
        val claims = parse("""
            - 它由混凝土制成。[[A2|由混凝土和钢筋建造]]
            - 它很危险。
            - 它和 SCP-999 是朋友。[[A2|人员数目不论何时]]
            - 一共造成 4500 人死亡。[[A2|人员数目不论何时]]
            - 某资料说明了一切。[[C1|人员数目不论何时]]
            - 太短的引文对错了段。[[A1|三人]]
            原文没有提到 SCP-3000 的作用。
        """.trimIndent()).single().claims
        assertEquals(
            listOf("引文在原文里找不到", "没有给出引文", "提到了资料里没有的“SCP-999”", "提到了资料里没有的“4500”", "引文在原文里找不到", "引文在原文里找不到", "提到了资料里没有的“SCP-3000”"),
            claims.map { it.problem }
        )
    }

    @Test fun hidesTheUnfinishedLine() {
        assertEquals(1, AnalysisFormat.parse("- 甲乙。[[A2|人员数目]]\n- 还没写", docs, complete = false).single().claims.size)
    }

    /** 一个字一个字地收，每一步显示的都和从头解析一样。 */
    @Test fun readingAStreamGivesTheSameResultAtEveryStep() {
        val answer = "- 开头没有小标题。[[A2|不得少于三人]]\n## 甲\n- 需要三个人。[[A2|不得少于三人]]\n\n```\n- 编造。[[A2|没有这句话]]\r\n## 空的\n## 乙\n- 推测：它和 SCP-999 有关。[[A2|人员数目]]\n原文没有提到来历。"
        val reader = AnswerReader(SourceLibrary(docs))
        for (length in 0..answer.length) {
            val partial = answer.take(length)
            assertEquals("收到 $length 个字", AnalysisFormat.parse(partial, docs, complete = false), reader.read(partial))
        }
        assertEquals(AnalysisFormat.parse(answer, docs), reader.read(answer, complete = true))
        assertEquals("换了一份更短的回答时从头来", 1, reader.read("- 三人。[[A2|不得少于三人]]\n").single().claims.size)
    }

    @Test fun finishedLinesAreCheckedOnlyOnce() {
        val reader = AnswerReader(SourceLibrary(docs))
        val first = reader.read("- 需要三个人。[[A2|不得少于三人]]\n- 还").single().claims.single()
        val again = reader.read("- 需要三个人。[[A2|不得少于三人]]\n- 还没写完").single().claims.single()
        assertTrue(first === again)
    }

    @Test fun separatesUnsupportedClaims() {
        val sections = parse("## 甲\n- 需要三个人。[[A2|不得少于三人]]\n- 三个人都会死。[[A2|不得少于三人]]\n## 乙\n- 编造。[[A2|没有这句话]]")
        val pending = sections.flatMap { it.claims }.filter { it.problem == null }
        val verdicts = AnalysisFormat.verdicts("1|支持\n2｜不支持｜原文只说了人数\n多余的话", pending.size)
        assertEquals(mapOf(0 to null, 1 to "引文不足以支持：原文只说了人数"), verdicts)
        val (kept, rejected) = AnalysisFormat.split(sections, pending.withIndex().associate { (index, claim) -> claim to verdicts[index] })
        assertEquals(listOf("需要三个人。"), kept.single().claims.map { it.text })
        assertEquals(listOf("三个人都会死。", "编造。"), rejected.map { it.text })
        assertNull(kept.single().claims.single().problem)
    }

    @Test fun answersThatDoNotAddUpAreNotVerdicts() {
        assertEquals("编号越界、溢出的不算", mapOf(1 to null), AnalysisFormat.verdicts("0|支持\n2|支持\n3|支持\n99999999999|支持", 2))
        assertEquals("重复但一致的算一次", mapOf(0 to null), AnalysisFormat.verdicts("1|支持\n1|支持", 2))
        assertEquals("自相矛盾的当作没有结果", emptyMap<Int, String?>(), AnalysisFormat.verdicts("1|支持\n1|不支持|没写", 2))
        assertEquals("两次都不支持，取先说的理由", mapOf(0 to "引文不足以支持：甲"), AnalysisFormat.verdicts("1|不支持|甲\n1|不支持|乙", 2))
        assertEquals("写了一半的行不算", mapOf(0 to null), AnalysisFormat.verdicts("1|支持\n2|不", 2))
    }

    @Test fun marksShortenedSources() {
        val text = AnalysisFormat.material(listOf(docs[0], docs[1].copy(shortened = true)))
        assertTrue("A2 当必须进入SCP-173" in text)
        assertTrue("【B】《SCP-096 - 羞涩的人》，相关文章，只有开头部分" in text)
    }

    @Test fun checkerSeesTheParagraphNotTheModelsQuote() {
        val claim = parse("- 需要三个人。[[A2|不得少于三人]]").single().claims.single()
        assertTrue("当必须进入SCP-173的收容间时" in AnalysisFormat.checkMaterial(listOf(claim)))
    }

    @Test fun lettersDoNotRunOut() {
        assertEquals(listOf("A", "Z", "AA", "AB", "BA", "ZZ", "AAA"), listOf(0, 25, 26, 27, 52, 701, 702).map(AnalysisFormat::letter))
        val doc = SourceDoc("AB", "/x", "很后面的一篇", listOf("钥匙埋在院子里的树下。"))
        val claim = AnalysisFormat.parse("- 钥匙在树下。[[AB1|钥匙埋在院子里的树下]]", docs + doc).single().claims.single()
        assertEquals("/x", claim.citations.single().link)
    }
}
