package com.yoyo.reminder.core.domain.importing.edu

import com.yoyo.reminder.core.domain.importing.CourseRows
import com.yoyo.reminder.core.domain.importing.edu.EduParsers.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.LocalTime

/** One web search hit: title, address and the snippet the search engine showed. */
data class WebHit(val title: String, val url: String, val snippet: String)

/** A fetched page: its address and readable text. */
data class WebPage(val url: String, val text: String)

/** A school's class times as found: one start / end per section, plus where they came from. */
data class SchoolTimetable(
    val school: String,
    val sections: List<Pair<LocalTime, LocalTime>>,
    /** Addresses the times were read from; empty when the model answered from its own knowledge. */
    val sources: List<String>,
    /** The model's own remark (campus, summer / winter schedule, uncertainty). */
    val note: String,
    /** True when the times came from the fetched pages, false when they are a guess the user must check. */
    val fromWeb: Boolean,
)

/**
 * 按学校匹配上课时间: search the web for the school's 作息时间表, hand the result pages to the AI service and read the
 * section times out of its answer. The HTTP calls live in :core-data; this object holds the queries, the HTML parsing
 * of the search page, the prompt and the validation of the answer.
 */
object SchoolTimes {
    const val MAX_PAGES = 4
    const val MAX_PAGE_CHARS = 6_000

    /** A few phrasings, because schools title the page differently (作息时间表 / 上课时间 / 课节时间). */
    fun queries(
        school: String,
        campus: String,
    ): List<String> {
        val who = listOf(school.trim(), campus.trim()).filter { it.isNotEmpty() }.joinToString(" ")
        return listOf("$who 作息时间表 上课时间", "$who 课节时间 第一节 第二节")
    }

    fun bingUrl(query: String): String = "https://cn.bing.com/search?q=" + URLEncoder.encode(query, "UTF-8") + "&setlang=zh-Hans"

    private val bingResult = Regex("<li class=\"b_algo\"[^>]*>(.*?)</li>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val anchor = Regex("<h2[^>]*>\\s*<a[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val para = Regex("<p[^>]*>(.*?)</p>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    /** The organic results of a Bing result page, in order. */
    fun parseBing(html: String): List<WebHit> =
        bingResult.findAll(html).mapNotNull { m ->
            val block = m.groupValues[1]
            val a = anchor.find(block) ?: return@mapNotNull null
            val url = unwrapBing(HtmlText.decodeEntities(a.groupValues[1]))
            if (!url.startsWith("http")) return@mapNotNull null
            val snippet = para.find(block)?.groupValues?.get(1)?.let(HtmlText::text).orEmpty()
            WebHit(HtmlText.text(a.groupValues[2]), url, snippet)
        }.distinctBy { it.url }.toList()

    /** Bing sometimes links through "bing.com/ck/a?…&u=a1<base64 url>"; the target is decoded when possible. */
    private fun unwrapBing(url: String): String {
        if (!url.contains("bing.com/ck/")) return url
        val u = Regex("[?&]u=a1([^&]+)").find(url)?.groupValues?.get(1) ?: return url
        return runCatching {
            val b64 = URLDecoder.decode(u, "UTF-8").replace('-', '+').replace('_', '/')
            String(java.util.Base64.getDecoder().decode(b64 + "=".repeat((4 - b64.length % 4) % 4)), Charsets.UTF_8)
        }.getOrDefault(url)
    }

    /**
     * Results worth opening: pages of the school itself (edu.cn) first, then the rest; at most [MAX_PAGES].
     * Video and shopping sites never hold a usable table.
     */
    fun pick(hits: List<WebHit>): List<WebHit> {
        val usable = hits.filterNot { h -> SKIP_HOSTS.any { h.url.contains(it) } }
        return (usable.filter { it.url.contains(".edu.cn") } + usable.filterNot { it.url.contains(".edu.cn") }).take(MAX_PAGES)
    }

    private val SKIP_HOSTS = listOf("bilibili.com", "douyin.com", "youtube.com", "taobao.com", "jd.com", "zhihu.com/zvideo")

    val SYSTEM =
        """
        你是高校作息时间整理助手。用户给出学校名称和网络搜索到的资料（搜索摘要与网页正文），请找出该校每一节课的开始和结束时间。
        严格只输出一个 JSON 对象，第一个字符必须是 {，不要代码块围栏，不要任何说明：
        {"school":"学校全称","fromWeb":true,"sources":["资料网址"],"note":"简短备注","sections":[{"index":1,"start":"08:00","end":"08:45"}]}

        规则：
        1) sections 按节次从 1 开始连续编号，时间用 24 小时制 HH:mm；上午、下午、晚上的节次连续编号（如下午第一节是第 5 节）。
        2) 只采用资料里属于该校的数据；资料中的学校与用户所问不同（同名不同校、中学、其他城市）时不要采用。
        3) 该校有多个校区或夏季 / 冬季作息时：优先用户指定的校区；未指定时选主校区、当前季节（12-4 月冬季，5-9 月夏季，10-11 月按资料说明），并在 note 里说明还有哪些版本。
        4) 资料中找到了时间：fromWeb=true，sources 填你实际采用的网址。
        5) 资料中没有找到可靠时间：可以按你所知给出该校的常见作息，但必须 fromWeb=false、sources=[]，并在 note 里写明「未在网上找到，请核对」。完全不知道时 sections 输出 []。
        6) 最多 12 节，每节开始早于结束，后一节不早于前一节结束。
        """.trimIndent()

    fun user(
        school: String,
        campus: String,
        hits: List<WebHit>,
        pages: List<WebPage>,
    ): String =
        buildString {
            append("学校：").append(school.trim())
            if (campus.isNotBlank()) append("\n校区 / 说明：").append(campus.trim())
            append("\n\n## 搜索结果摘要\n")
            if (hits.isEmpty()) append("（没有搜索结果）\n")
            hits.forEachIndexed { i, h -> append(i + 1).append(". ").append(h.title).append(" — ").append(h.url).append('\n').append(h.snippet).append('\n') }
            pages.forEach { p -> append("\n## 网页 ").append(p.url).append('\n').append(p.text.take(MAX_PAGE_CHARS)).append('\n') }
        }

    /** Reads and checks the model's answer; null when it holds no usable times. */
    fun parse(answer: String): SchoolTimetable? {
        val root = extract(answer) as? JsonObject ?: return null
        val list = root["sections"] as? JsonArray ?: return null
        val sections =
            list.filterIsInstance<JsonObject>()
                .mapNotNull { o -> time(o["start"].str())?.let { s -> time(o["end"].str())?.let { e -> s to e } } }
                .take(CourseRows.MAX_SECTION)
        if (sections.isEmpty() || !valid(sections)) return null
        val sources = (root["sources"] as? JsonArray)?.map { it.str() }?.filter { it.startsWith("http") }.orEmpty()
        val fromWeb = root["fromWeb"].str() != "false" && sources.isNotEmpty()
        return SchoolTimetable(root["school"].str(), sections, sources, root["note"].str(), fromWeb)
    }

    /** Each section starts before it ends and not before the previous one ended. */
    fun valid(sections: List<Pair<LocalTime, LocalTime>>): Boolean =
        sections.all { (s, e) -> s < e } && sections.zipWithNext().all { (a, b) -> !b.first.isBefore(a.second) }

    private val clock = Regex("^(\\d{1,2})[:：.](\\d{2})$")

    private fun time(s: String): LocalTime? {
        val m = clock.matchEntire(s.trim()) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) LocalTime.of(h, min) else null
    }

    private fun extract(answer: String): JsonElement? {
        val text = answer.replace("```json", "").replace("```", "")
        EduParsers.json(text)?.let { return it }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        return if (start in 0 until end) EduParsers.json(text.substring(start, end + 1)) else null
    }
}
