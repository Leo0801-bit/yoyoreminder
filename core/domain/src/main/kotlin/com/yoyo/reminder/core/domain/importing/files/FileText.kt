package com.yoyo.reminder.core.domain.importing.files

import com.yoyo.reminder.core.domain.importing.TextDecoder
import com.yoyo.reminder.core.domain.importing.edu.HtmlText

/** How a picked file reaches the AI: PDF pages and pictures as images, everything else as text. */
enum class FileKind { PDF, IMAGE, XLSX, XLS, DOCX, TEXT, UNSUPPORTED }

/**
 * File recognition (AI 识别文件): sniffs the file type from its bytes (the name is only a fallback, since
 * content providers often report none) and turns spreadsheets, Word documents, CSV, HTML and text into the
 * plain text the model reads. PDF and image rendering is platform work and happens in the app.
 */
object FileText {
    private const val SNIFF = 4096
    private const val NUL = 0.toByte()
    private val PDF = "%PDF".toByteArray()
    private val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
    private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val GIF = "GIF8".toByteArray()
    private val RIFF = "RIFF".toByteArray()
    private val WEBP = "WEBP".toByteArray()
    private val FTYP = "ftyp".toByteArray()
    private val ZIP = "PK\u0003\u0004".toByteArray()
    private const val WEBP_AT = 8
    private const val FTYP_AT = 4
    private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif")

    fun kind(
        name: String,
        bytes: ByteArray,
    ): FileKind {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            bytes.startsWith(PDF) -> FileKind.PDF
            isImage(bytes) || (ext in IMAGE_EXT && bytes.isNotEmpty() && NUL in bytes.take(SNIFF)) -> FileKind.IMAGE
            bytes.startsWith(ZIP) -> zipKind(bytes)
            bytes.startsWith(Cfb.MAGIC) -> FileKind.XLS
            bytes.isEmpty() || NUL in bytes.take(SNIFF) -> FileKind.UNSUPPORTED
            else -> FileKind.TEXT
        }
    }

    /** Text of a [FileKind.XLSX], [FileKind.XLS], [FileKind.DOCX] or [FileKind.TEXT] file, cut to [maxChars]. */
    fun extract(
        kind: FileKind,
        bytes: ByteArray,
        maxChars: Int,
    ): String {
        val text =
            when (kind) {
                FileKind.XLSX -> XlsxText.extract(bytes)
                FileKind.XLS -> XlsText.extract(bytes)
                FileKind.DOCX -> DocxText.extract(bytes)
                FileKind.TEXT -> plainText(bytes, maxChars)
                else -> throw FileTextException("这个文件需要按图片识别")
            }
        if (text.isBlank()) throw FileTextException("文件里没有读到文字内容")
        return text.take(maxChars)
    }

    private fun plainText(
        bytes: ByteArray,
        maxChars: Int,
    ): String {
        val text = TextDecoder.decode(bytes).text
        val looksHtml = text.contains("<table", ignoreCase = true) || text.contains("<html", ignoreCase = true)
        return if (looksHtml) HtmlText.compact(text, maxChars) else text
    }

    private fun zipKind(bytes: ByteArray): FileKind {
        val names = ZipEntries.names(bytes)
        return when {
            "xl/workbook.xml" in names -> FileKind.XLSX
            "word/document.xml" in names -> FileKind.DOCX
            else -> FileKind.UNSUPPORTED
        }
    }

    private fun isImage(b: ByteArray): Boolean =
        b.startsWith(PNG) || b.startsWith(JPEG) || b.startsWith(GIF) ||
            (b.startsWith(RIFF) && b.startsWith(WEBP, WEBP_AT)) || b.startsWith(FTYP, FTYP_AT)

    private fun ByteArray.startsWith(
        prefix: ByteArray,
        at: Int = 0,
    ): Boolean = size >= at + prefix.size && prefix.indices.all { this[at + it] == prefix[it] }
}
