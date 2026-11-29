package com.yoyo.reminder.core.domain.importing.files

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Fixtures in src/test/resources/files were written by SheetJS (biff8 and xlsx writers). */
class FileTextTest {
    private fun resource(name: String) = javaClass.getResourceAsStream("/files/$name")!!.use { it.readBytes() }

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            entries.forEach { (name, text) ->
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun assertTimetable(text: String) {
        assertTrue(text.contains("## 工作表：课表"), text)
        assertTrue(text.contains("第2行: 节次 | 星期一 | 星期二 | 星期三 | 星期四 | 星期五"), text)
        assertTrue(text.contains("第3行: 1-2节 | 高等数学 / 张三 / A101 / 1-16周 |  | 大学英语 李四 B203 1-8周 |  |  | 体育"), text)
        assertTrue(text.contains("第4行: 3-4节 |  | 线性代数 王五 C305 2-16周(双)"), text)
        assertTrue(text.contains("第5行: 5-6节 | 12.5"), text)
        assertTrue(text.contains("合并单元格：A1:F1"), text)
        assertTrue(text.contains("## 工作表：说明") && text.contains("第2行: 第二页"), text)
    }

    @Test
    fun `xlsx and xls give the same grid`() {
        val xlsx = resource("timetable.xlsx")
        val xls = resource("timetable.xls")
        assertEquals(FileKind.XLSX, FileText.kind("", xlsx))
        assertEquals(FileKind.XLS, FileText.kind("课表.xls", xls))
        assertTimetable(FileText.extract(FileKind.XLSX, xlsx, 100_000))
        assertTimetable(FileText.extract(FileKind.XLS, xls, 100_000))
    }

    @Test
    fun `xls with a large string table`() {
        val text = FileText.extract(FileKind.XLS, resource("big.xls"), 1_000_000)
        assertTrue(text.contains("第1行: 课程名称第0号：号：号：中文长字符串测试0 | Course 0"), text.take(300))
        assertTrue(text.contains("第400行: 课程名称第399号：号：号：中文长字符串测试399 | Course 399"))
        assertEquals(400, Regex("中文长字符串测试\\d+ \\| Course").findAll(text).count())
        assertEquals(50, FileText.extract(FileKind.XLS, resource("big.xls"), 50).length)
    }

    @Test
    fun `docx paragraphs and tables`() {
        val doc =
            """<?xml version="1.0"?><w:document xmlns:w="w"><w:body>
            <w:p><w:pPr/><w:r><w:t>课表</w:t></w:r><w:r><w:t xml:space="preserve"> 2025 &amp; 秋</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc><w:p><w:r><w:t>周一</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>高数</w:t><w:tab/><w:t>A101</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
            </w:body></w:document>"""
        val bytes = zip("[Content_Types].xml" to "<Types/>", "word/document.xml" to doc)
        assertEquals(FileKind.DOCX, FileText.kind("x.docx", bytes))
        val text = FileText.extract(FileKind.DOCX, bytes, 10_000)
        assertTrue(text.startsWith("课表 2025 & 秋"), text)
        assertTrue(text.contains("周一") && text.contains("高数\tA101"), text)
    }

    @Test
    fun `kinds by content`() {
        assertEquals(FileKind.PDF, FileText.kind("a.bin", "%PDF-1.7\n".toByteArray()))
        assertEquals(FileKind.IMAGE, FileText.kind("", byteArrayOf(0x89.toByte()) + "PNG".toByteArray() + 0))
        assertEquals(FileKind.IMAGE, FileText.kind("", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)))
        assertEquals(FileKind.IMAGE, FileText.kind("p.heic", byteArrayOf(0, 0, 0, 0x18) + "ftypheic".toByteArray()))
        assertEquals(FileKind.TEXT, FileText.kind("a.csv", "课程名,星期\n高数,1\n".toByteArray()))
        assertEquals(FileKind.UNSUPPORTED, FileText.kind("a.zip", zip("readme.txt" to "hi")))
        assertEquals(FileKind.UNSUPPORTED, FileText.kind("a.bin", byteArrayOf(1, 0, 2)))
        assertEquals(FileKind.UNSUPPORTED, FileText.kind("a.txt", ByteArray(0)))
    }

    @Test
    fun `text html and errors`() {
        val html = "<html><body><table><tr><td>周一</td><td>高数</td></tr></table></body></html>".toByteArray()
        assertEquals("周一 | 高数", FileText.extract(FileKind.TEXT, html, 1000))
        assertEquals("a,b", FileText.extract(FileKind.TEXT, "a,b".toByteArray(), 1000))
        assertThrows<FileTextException> { FileText.extract(FileKind.TEXT, "  \n ".toByteArray(), 1000) }
        assertThrows<FileTextException> { FileText.extract(FileKind.PDF, "%PDF".toByteArray(), 1000) }
        assertThrows<FileTextException> { FileText.extract(FileKind.DOCX, zip("a.txt" to "x"), 1000) }
        assertThrows<FileTextException> { FileText.extract(FileKind.XLSX, "PK\u0003\u0004broken".toByteArray(), 1000) }
        assertThrows<FileTextException> { FileText.extract(FileKind.XLS, Cfb.MAGIC + ByteArray(600), 1000) }
    }

    @Test
    fun `cell references`() {
        assertEquals(0 to 0, SheetGrid.parseRef("A1"))
        assertEquals(9 to 26, SheetGrid.parseRef("AA10"))
        assertEquals(null, SheetGrid.parseRef("12"))
        assertEquals(null, SheetGrid.parseRef("B"))
        assertEquals("AA10", SheetGrid.ref(9, 26))
        assertEquals("Z1", SheetGrid.ref(0, 25))
    }
}

/** A hand-built BIFF8 stream covering what Excel and WPS write but SheetJS does not (SST, RK, formulas …). */
class BiffStreamTest {
    private val out = ByteArrayOutputStream()

    private fun u16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())

    private fun u32(v: Int) = u16(v) + u16(v ushr 16)

    private fun record(
        type: Int,
        vararg parts: ByteArray,
    ) {
        val data = parts.fold(ByteArray(0)) { a, b -> a + b }
        out.write(u16(type) + u16(data.size) + data)
    }

    private fun double(v: Double) = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putDouble(v).array()

    private fun wide(s: String) = s.toByteArray(Charsets.UTF_16LE)

    private fun cell(
        row: Int,
        col: Int,
    ) = u16(row) + u16(col) + u16(0)

    @Test
    fun `shared strings across CONTINUE, RK, MULRK, formulas and nested substreams`() {
        fun globals(sheetPos: Int) {
            record(0x0809, u16(0x0600), u16(0x0005), ByteArray(12))
            record(0x0085, u32(sheetPos), byteArrayOf(0, 0), byteArrayOf(4, 1), wide("课表一二"))
            // SST of 3 strings: "ABC周一" starts compressed and continues wide after the CONTINUE flag byte;
            // "X" follows in the same CONTINUE; "高数" is a rich string whose runs spill into the next CONTINUE.
            record(0x00FC, u32(3), u32(3), u16(5), byteArrayOf(0), "ABC".toByteArray())
            record(0x003C, byteArrayOf(1), wide("周一"), u16(1), byteArrayOf(0), "X".toByteArray())
            record(0x003C, u16(2), byteArrayOf(0x09), u16(1), wide("高数"))
            record(0x003C, ByteArray(4))
            record(0x000A)
        }
        globals(0)
        val sheetPos = out.size()
        out.reset()
        globals(sheetPos)
        record(0x0809, u16(0x0600), u16(0x0010), ByteArray(12))
        record(0x00FD, cell(0, 0), u32(1))
        record(0x00FD, cell(0, 1), u32(2))
        record(0x027E, cell(1, 0), u32((5 shl 2) or 2))
        record(0x027E, cell(1, 1), u32((1234 shl 2) or 3))
        record(0x00BD, u16(2), u16(0), u16(0), u32((7 shl 2) or 2), u16(0), u32((8 shl 2) or 2), u16(1))
        record(0x0006, cell(3, 0), byteArrayOf(0, 0, 0, 0, 0, 0, -1, -1), ByteArray(6))
        record(0x04BC, ByteArray(8))
        record(0x0207, u16(2), byteArrayOf(1), wide("体育"))
        record(0x0006, cell(3, 1), double(2.5), ByteArray(6))
        record(0x0203, cell(3, 2), double(16.0))
        record(0x0809, u16(0x0600), u16(0x0020), ByteArray(12))
        record(0x00FD, cell(9, 9), u32(0))
        record(0x000A)
        record(0x00E5, u16(1), u16(0), u16(1), u16(0), u16(0))
        record(0x0204, cell(4, 0), u16(3), byteArrayOf(0), "end".toByteArray())
        record(0x00FD, cell(4, 1), u32(0))
        record(0x000A)

        val text = XlsText.workbook(out.toByteArray())
        assertTrue(text.startsWith("## 工作表：课表一二\n"), text)
        assertTrue(text.contains("第1行: X | 高数\n"), text)
        assertTrue(text.contains("第2行: 5 | 12.34\n"), text)
        assertTrue(text.contains("第3行: 7 | 8\n"), text)
        assertTrue(text.contains("第4行: 体育 | 2.5 | 16\n"), text)
        assertTrue(text.contains("第5行: end | ABC周一\n"), text)
        assertTrue(text.contains("合并单元格：A1:A2"), text)
        assertTrue(!text.contains("第10行"), "chart substream cells leaked: $text")
    }

    @Test
    fun `encrypted and old workbooks are refused`() {
        record(0x0809, u16(0x0600), u16(0x0005))
        record(0x002F, ByteArray(4))
        assertThrows<FileTextException> { XlsText.workbook(out.toByteArray()) }.also { assertTrue(it.message!!.contains("加密")) }
        out.reset()
        record(0x0809, u16(0x0500), u16(0x0005))
        assertThrows<FileTextException> { XlsText.workbook(out.toByteArray()) }.also { assertTrue(it.message!!.contains("95")) }
    }
}
