package com.yoyo.reminder.core.domain.importing.edu

/** Small HTML helpers for the 教务 parsers; the pages are machine generated, so regexes are enough. */
object HtmlText {
    private val entities =
        mapOf(
            "&nbsp;" to " ",
            "&lt;" to "<",
            "&gt;" to ">",
            "&quot;" to "\"",
            "&#39;" to "'",
            "&apos;" to "'",
            "&amp;" to "&",
        )
    private val numeric = Regex("&#(x?)([0-9a-fA-F]+);")
    private val dropBlocks =
        Regex(
            "<(script|style|noscript|svg|head)\\b[^>]*>.*?</\\1\\s*>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
    private val comments = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val breaks = Regex("<(br|/p|/div|/tr|/li|/h[1-6])\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val cells = Regex("</t[dh]\\s*>", RegexOption.IGNORE_CASE)
    private val tags = Regex("<[^>]+>")
    private const val HEX = 16
    private const val DECIMAL = 10

    fun decodeEntities(s: String): String {
        var out =
            numeric.replace(s) { m ->
                val code = m.groupValues[2].toIntOrNull(if (m.groupValues[1].isEmpty()) DECIMAL else HEX)
                code?.let { String(Character.toChars(it)) } ?: m.value
            }
        for ((k, v) in entities) out = out.replace(k, v)
        return out
    }

    /** Plain text of an HTML fragment; `<br>` and block ends become line breaks. */
    fun text(html: String): String =
        decodeEntities(tags.replace(breaks.replace(comments.replace(html, ""), "\n"), ""))
            .lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    /**
     * Readable text of a whole page for AI recognition: scripts and styles removed, table cells separated by
     * " | " and rows by line breaks, blank runs collapsed, cut to [maxChars]. Keeps the layout the model needs
     * (which column is which weekday) at a fraction of the HTML size.
     */
    fun compact(
        html: String,
        maxChars: Int,
    ): String {
        val noBlocks = dropBlocks.replace(comments.replace(html, ""), " ")
        val withCells = cells.replace(noBlocks, " | ")
        val text = decodeEntities(tags.replace(breaks.replace(withCells, "\n"), " "))
        return text.lines()
            .map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim().trim('|').trim() }
            .filter { it.isNotEmpty() && it.any(Char::isLetterOrDigit) }
            .joinToString("\n")
            .take(maxChars)
    }
}
