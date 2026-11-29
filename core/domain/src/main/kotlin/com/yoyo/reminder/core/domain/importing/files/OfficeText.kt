package com.yoyo.reminder.core.domain.importing.files

import com.yoyo.reminder.core.domain.importing.edu.HtmlText
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.zip.ZipInputStream

/** A file that cannot be turned into text for recognition; the message is shown to the user as is. */
class FileTextException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

/** An element found by [XmlScan]: its attribute text and inner XML (null when self-closing). */
internal data class XmlElement(val attrs: String, val inner: String?)

/**
 * Minimal scanner for the machine-written XML parts of OOXML files (indexOf based, no recursion, so large
 * sheets cannot overflow the regex stack). Only what xlsx/docx text extraction needs.
 */
internal object XmlScan {
    private val attr = Regex("([\\w:]+)\\s*=\\s*\"([^\"]*)\"")

    fun elements(
        xml: String,
        tag: String,
    ): Sequence<XmlElement> =
        sequence {
            val open = "<$tag"
            val close = "</$tag>"
            var i = find(xml, open, 0)
            while (i >= 0) {
                val end = xml.indexOf('>', i)
                if (end < 0) break
                val selfClosing = xml[end - 1] == '/'
                val attrs = xml.substring(i + open.length, if (selfClosing) end - 1 else end)
                val stop = if (selfClosing) end else xml.indexOf(close, end).let { if (it < 0) xml.length else it }
                yield(XmlElement(attrs, if (selfClosing) null else xml.substring(end + 1, stop)))
                i = find(xml, open, stop)
            }
        }

    /** Next "<tag" whose name ends there (so "<c" does not match "<col"). */
    private fun find(
        xml: String,
        open: String,
        from: Int,
    ): Int {
        var i = xml.indexOf(open, from)
        while (i >= 0 && !boundary(xml.getOrNull(i + open.length))) i = xml.indexOf(open, i + 1)
        return i
    }

    private fun boundary(c: Char?) = c == null || c == '>' || c == '/' || c.isWhitespace()

    fun attr(
        attrs: String,
        name: String,
    ): String? = attr.findAll(attrs).firstOrNull { it.groupValues[1] == name }?.groupValues?.get(2)?.let(HtmlText::decodeEntities)

    /** Decoded text of every `<t>`-like element in [xml], concatenated. */
    fun texts(
        xml: String,
        tag: String,
    ): String = elements(xml, tag).joinToString("") { HtmlText.decodeEntities(it.inner.orEmpty()) }
}

/** Reads selected entries of a ZIP container, refusing archives that inflate beyond [MAX_TOTAL] bytes. */
internal object ZipEntries {
    private const val MAX_TOTAL = 64L * 1024 * 1024

    fun names(bytes: ByteArray): List<String> = read(bytes) { false }.keys.toList()

    /** Entry name → content for entries accepted by [wanted]; every name is listed, unwanted ones empty. */
    fun read(
        bytes: ByteArray,
        wanted: (String) -> Boolean,
    ): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip -> collect(zip, wanted, out) }
        } catch (e: IOException) {
            throw FileTextException("文件已损坏，无法读取（${e.message}）", e)
        }
        return out
    }

    private fun collect(
        zip: ZipInputStream,
        wanted: (String) -> Boolean,
        out: MutableMap<String, ByteArray>,
    ) {
        var total = 0L
        var entry = zip.nextEntry
        while (entry != null) {
            val content = if (wanted(entry.name)) zip.readBytes() else ByteArray(0)
            total += content.size
            if (total > MAX_TOTAL) throw FileTextException("文件解压后太大，无法识别")
            out[entry.name] = content
            entry = zip.nextEntry
        }
    }
}

/** Text of an .xlsx workbook: every sheet as a [SheetGrid], shared and inline strings resolved. */
object XlsxText {
    fun extract(bytes: ByteArray): String {
        val parts = ZipEntries.read(bytes) { it.startsWith("xl/") }.mapValues { it.value.toString(Charsets.UTF_8) }
        val shared =
            parts["xl/sharedStrings.xml"]?.let { xml ->
                XmlScan.elements(xml, "si").map { si -> XmlScan.texts(stripPhonetic(si.inner.orEmpty()), "t") }.toList()
            }.orEmpty()
        val out = StringBuilder()
        for ((name, path) in sheets(parts)) {
            val xml = parts[path] ?: continue
            val grid = SheetGrid(name)
            XmlScan.elements(xml, "c").forEach { c -> cell(grid, c, shared) }
            XmlScan.elements(xml, "mergeCell").forEach { m ->
                val range = XmlScan.attr(m.attrs, "ref")?.split(':')?.mapNotNull(SheetGrid::parseRef)
                if (range != null && range.size == 2) grid.merge(range[0].first, range[1].first, range[0].second, range[1].second)
            }
            grid.render(out)
        }
        return out.toString()
    }

    private fun cell(
        grid: SheetGrid,
        c: XmlElement,
        shared: List<String>,
    ) {
        val (row, col) = XmlScan.attr(c.attrs, "r")?.let(SheetGrid::parseRef) ?: return
        val inner = c.inner ?: return
        val raw = XmlScan.texts(inner, "v")
        val value =
            when (XmlScan.attr(c.attrs, "t")) {
                "s" -> raw.trim().toIntOrNull()?.let(shared::getOrNull).orEmpty()
                "inlineStr" -> XmlScan.texts(inner, "t")
                "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
                else -> raw
            }
        grid.set(row, col, value)
    }

    /** (sheet name, part path) in workbook order, resolved through the workbook relationships. */
    private fun sheets(parts: Map<String, String>): List<Pair<String, String>> {
        val targets =
            parts["xl/_rels/workbook.xml.rels"]?.let { rels ->
                XmlScan.elements(rels, "Relationship").mapNotNull { r ->
                    val id = XmlScan.attr(r.attrs, "Id") ?: return@mapNotNull null
                    val target = XmlScan.attr(r.attrs, "Target") ?: return@mapNotNull null
                    id to (if (target.startsWith("/")) target.drop(1) else "xl/$target")
                }.toMap()
            }.orEmpty()
        val declared =
            parts["xl/workbook.xml"]?.let { wb ->
                XmlScan.elements(wb, "sheet").mapNotNull { s ->
                    val path = XmlScan.attr(s.attrs, "r:id")?.let(targets::get) ?: return@mapNotNull null
                    (XmlScan.attr(s.attrs, "name") ?: path) to path
                }.toList()
            }.orEmpty()
        return declared.ifEmpty {
            parts.keys.filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }.sorted().map { it.substringAfterLast('/') to it }
        }
    }

    private fun stripPhonetic(si: String): String = si.replace(Regex("<rPh\\b.*?</rPh>", RegexOption.DOT_MATCHES_ALL), "")
}

/** Text of a .docx document: paragraphs as lines, table cells separated by " | " and rows by line breaks. */
object DocxText {
    private val token = Regex("<(/?)w:(t|p|tc|tr|tab|br|cr)\\b[^>]*?(/?)>")

    fun extract(bytes: ByteArray): String {
        val xml =
            ZipEntries.read(bytes) { it == "word/document.xml" }["word/document.xml"]?.toString(Charsets.UTF_8)
                ?: throw FileTextException("不是有效的 Word 文档")
        val out = StringBuilder()
        var textStart = -1
        for (m in token.findAll(xml)) {
            val (slash, tag, selfSlash) = m.destructured
            val closing = slash == "/"
            val selfClosing = selfSlash == "/"
            when (tag) {
                "t" ->
                    if (closing && textStart >= 0) {
                        out.append(HtmlText.decodeEntities(xml.substring(textStart, m.range.first)))
                        textStart = -1
                    } else if (!closing && !selfClosing) {
                        textStart = m.range.last + 1
                    }
                "p", "tr" -> if (closing) out.append('\n')
                "tc" -> if (closing) out.append(" | ")
                "tab" -> out.append('\t')
                else -> out.append('\n')
            }
        }
        return out.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }
}
