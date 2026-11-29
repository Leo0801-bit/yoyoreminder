package com.yoyo.reminder.core.data.ai

import com.yoyo.reminder.core.domain.importing.TextDecoder
import com.yoyo.reminder.core.domain.importing.edu.AiConfig
import com.yoyo.reminder.core.domain.importing.edu.HtmlText
import com.yoyo.reminder.core.domain.importing.edu.SchoolTimes
import com.yoyo.reminder.core.domain.importing.edu.SchoolTimetable
import com.yoyo.reminder.core.domain.importing.edu.WebHit
import com.yoyo.reminder.core.domain.importing.edu.WebPage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset

/** Where [SchoolTimesFinder.find] is, for the progress line of the page. */
enum class SchoolTimesStep { SEARCHING, READING, ASKING_AI }

/**
 * 按学校匹配上课时间: searches the web (Bing) for the school's 作息时间表, reads the most promising pages and lets the AI
 * service pick the section times out of them. Only the school name (and campus) leaves the device for the search; the
 * search results and page text go to the AI service the user chose for timetable recognition.
 */
class SchoolTimesFinder(private val ai: AiClient, private val io: CoroutineDispatcher) {
    suspend fun find(
        config: AiConfig,
        school: String,
        campus: String,
        progress: (SchoolTimesStep) -> Unit = {},
    ): SchoolTimetable =
        withContext(io) {
            progress(SchoolTimesStep.SEARCHING)
            val hits =
                SchoolTimes.queries(school, campus)
                    .map { q -> async { runCatching { SchoolTimes.parseBing(get(SchoolTimes.bingUrl(q))) }.getOrDefault(emptyList()) } }
                    .awaitAll().flatten().distinctBy { it.url }
            progress(SchoolTimesStep.READING)
            val pages = read(SchoolTimes.pick(hits))
            progress(SchoolTimesStep.ASKING_AI)
            val answer = ai.chat(config, SchoolTimes.SYSTEM, SchoolTimes.user(school, campus, hits.take(MAX_HITS), pages))
            SchoolTimes.parse(answer)
                ?: throw AiException(if (hits.isEmpty()) "没有搜索到「$school」的作息时间，请检查网络或学校名称后重试" else "没能从网上资料中找到「$school」的上课时间，请手动设置节次时间")
        }

    /** Pages fetched in parallel; one that fails or times out is left out. */
    private suspend fun read(hits: List<WebHit>): List<WebPage> =
        coroutineScope {
            hits.map { h -> async { runCatching { WebPage(h.url, HtmlText.compact(get(h.url), SchoolTimes.MAX_PAGE_CHARS)) }.getOrNull() } }
                .awaitAll().filterNotNull().filter { it.text.isNotBlank() }
        }

    /** A GET as a regular mobile browser (search engines serve no results to unknown clients); follows redirects. */
    private fun get(address: String): String {
        var url = URL(address)
        repeat(MAX_REDIRECTS) {
            val conn = url.openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = TIMEOUT_MS
                conn.readTimeout = TIMEOUT_MS
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
                val code = conn.responseCode
                if (code in REDIRECTS) {
                    url = URL(url, conn.getHeaderField("Location") ?: throw IOException("redirect without location"))
                    return@repeat
                }
                if (code !in HTTP_OK) throw IOException("HTTP $code")
                val bytes = conn.inputStream.use { it.readNBytesCompat(MAX_BYTES) }
                return decode(bytes, conn.contentType.orEmpty())
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("too many redirects")
    }

    /** GBK pages (common on school sites) by header or meta tag; otherwise the shared UTF-8 / GBK detection. */
    private fun decode(
        bytes: ByteArray,
        contentType: String,
    ): String {
        val head = String(bytes, 0, minOf(bytes.size, META_PEEK), Charsets.ISO_8859_1)
        val declared = charsetIn(contentType) ?: charsetIn(head)
        return declared?.let { runCatching { String(bytes, Charset.forName(it)) }.getOrNull() } ?: TextDecoder.decode(bytes).text
    }

    private fun charsetIn(s: String): String? = Regex("charset=[\"']?([A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(BUFFER)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000
        const val MAX_REDIRECTS = 4
        const val MAX_BYTES = 1_500_000
        const val META_PEEK = 2048
        const val BUFFER = 8192
        const val MAX_HITS = 12
        val HTTP_OK = 200..299
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    }
}
