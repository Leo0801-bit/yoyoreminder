package com.yoyo.reminder.core.domain.importing.files

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Compound File Binary (OLE2) reader: enough to pull one stream out of a legacy .xls (MS-CFB).
 * Sector chains are followed through the FAT (or the mini FAT for small streams), with loop guards.
 */
internal class Cfb(private val bytes: ByteArray) {
    private val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private val sectorSize =
        u16(SECTOR_SHIFT).let { if (it == SHIFT_V3 || it == SHIFT_V4) 1 shl it else throw FileTextException("Excel 文件已损坏（文件头无效）") }
    private val miniSectorSize = 1 shl u16(MINI_SHIFT)
    private val miniCutoff = i32(MINI_CUTOFF)
    private val fat: IntArray = readFat()
    private val entries: List<Entry> = readDirectory()

    data class Entry(val name: String, val type: Int, val start: Int, val size: Int)

    fun stream(vararg names: String): ByteArray? {
        val e = entries.firstOrNull { it.type == TYPE_STREAM && names.any { n -> n.equals(it.name, ignoreCase = true) } } ?: return null
        return if (e.size < miniCutoff) miniStream(e) else chain(e.start, fat, sectorSize, ::sector).copyOf(e.size)
    }

    private fun u16(at: Int) = buf.getShort(at).toInt() and U16

    private fun i32(at: Int) = buf.getInt(at)

    private fun sectorOffset(id: Int) = (id + 1) * sectorSize

    private fun sector(id: Int): ByteArray {
        val off = sectorOffset(id)
        if (id < 0 || off + sectorSize > bytes.size) throw FileTextException("Excel 文件已损坏（扇区越界）")
        return bytes.copyOfRange(off, off + sectorSize)
    }

    private fun readFat(): IntArray {
        val fatSectors = ArrayList<Int>()
        for (k in 0 until HEADER_DIFAT) i32(DIFAT_AT + k * INT).takeIf { it >= 0 }?.let(fatSectors::add)
        var difat = i32(DIFAT_START)
        var guard = 0
        while (difat >= 0 && guard++ < bytes.size / sectorSize) {
            val s = ByteBuffer.wrap(sector(difat)).order(ByteOrder.LITTLE_ENDIAN)
            val perSector = sectorSize / INT - 1
            for (k in 0 until perSector) s.getInt(k * INT).takeIf { it >= 0 }?.let(fatSectors::add)
            difat = s.getInt(perSector * INT)
        }
        val out = ByteBuffer.allocate(fatSectors.size * sectorSize).order(ByteOrder.LITTLE_ENDIAN)
        fatSectors.forEach { out.put(sector(it)) }
        out.flip()
        return IntArray(out.remaining() / INT) { out.getInt() }
    }

    private fun readDirectory(): List<Entry> {
        val dir = ByteBuffer.wrap(chain(i32(DIR_START), fat, sectorSize, ::sector)).order(ByteOrder.LITTLE_ENDIAN)
        return (0 until dir.capacity() / DIR_ENTRY).map { k ->
            val base = k * DIR_ENTRY
            val nameLen = (dir.getShort(base + NAME_LEN).toInt() and U16).coerceIn(0, NAME_BYTES)
            val name = String(dir.array(), base, (nameLen - 2).coerceAtLeast(0), Charsets.UTF_16LE)
            Entry(name, dir.get(base + ENTRY_TYPE).toInt(), dir.getInt(base + ENTRY_START), dir.getInt(base + ENTRY_SIZE))
        }
    }

    private fun miniStream(e: Entry): ByteArray {
        val root = entries.firstOrNull { it.type == TYPE_ROOT } ?: throw FileTextException("Excel 文件已损坏（无根目录）")
        val container = chain(root.start, fat, sectorSize, ::sector)
        val miniFatBytes = ByteBuffer.wrap(chain(i32(MINI_FAT_START), fat, sectorSize, ::sector)).order(ByteOrder.LITTLE_ENDIAN)
        val miniFat = IntArray(miniFatBytes.capacity() / INT) { miniFatBytes.getInt(it * INT) }
        return chain(e.start, miniFat, miniSectorSize) { id ->
            val off = id * miniSectorSize
            if (off + miniSectorSize > container.size) throw FileTextException("Excel 文件已损坏（迷你扇区越界）")
            container.copyOfRange(off, off + miniSectorSize)
        }.copyOf(e.size)
    }

    private fun chain(
        start: Int,
        table: IntArray,
        size: Int,
        read: (Int) -> ByteArray,
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var id = start
        var guard = 0
        while (id >= 0 && id < table.size && guard++ <= table.size) {
            out.write(read(id), 0, size)
            id = table[id]
        }
        return out.toByteArray()
    }

    companion object {
        val MAGIC = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        private const val SECTOR_SHIFT = 0x1E
        private const val SHIFT_V3 = 9
        private const val SHIFT_V4 = 12
        private const val MINI_SHIFT = 0x20
        private const val DIR_START = 0x30
        private const val MINI_CUTOFF = 0x38
        private const val MINI_FAT_START = 0x3C
        private const val DIFAT_START = 0x44
        private const val DIFAT_AT = 0x4C
        private const val HEADER_DIFAT = 109
        private const val DIR_ENTRY = 128
        private const val NAME_BYTES = 64
        private const val NAME_LEN = 0x40
        private const val ENTRY_TYPE = 0x42
        private const val ENTRY_START = 0x74
        private const val ENTRY_SIZE = 0x78
        private const val TYPE_STREAM = 2
        private const val TYPE_ROOT = 5
        private const val INT = 4
        private const val U16 = 0xFFFF
    }
}

/** Reads BIFF bytes that may continue in following CONTINUE records (the SST); see [chars]. */
private class SegmentReader(private val segments: List<ByteArray>) {
    private var seg = 0
    private var pos = 0

    val atEnd: Boolean get() = seg >= segments.size || (seg == segments.size - 1 && pos >= segments[seg].size)

    private fun ensure() {
        while (seg < segments.size && pos >= segments[seg].size) {
            seg++
            pos = 0
        }
        if (seg >= segments.size) throw FileTextException("Excel 文件已损坏（字符串表不完整）")
    }

    fun u8(): Int {
        ensure()
        return segments[seg][pos++].toInt() and BYTE
    }

    fun u16(): Int = u8() or (u8() shl BITS)

    fun u32(): Int = u16() or (u16() shl (2 * BITS))

    fun skip(n: Int) = repeat(n) { u8() }

    /** [count] characters; a CONTINUE boundary inside them restarts with a new option byte (compressed or not). */
    fun chars(
        count: Int,
        highByte: Boolean,
    ): String {
        val sb = StringBuilder(count)
        var wide = highByte
        while (sb.length < count) {
            if (pos >= segments[seg].size) {
                seg++
                pos = 0
                if (seg >= segments.size) break
                wide = (segments[seg][pos++].toInt() and 1) == 1
            }
            sb.append(if (wide) (u8() or (u8() shl BITS)).toChar() else u8().toChar())
        }
        return sb.toString()
    }

    companion object {
        private const val BYTE = 0xFF
        private const val BITS = 8
    }
}

/** One BIFF record: its type, its offset in the stream (BOUNDSHEET points at BOF offsets) and its body. */
private class Record(val type: Int, val offset: Int, val data: ByteBuffer) {
    fun u16(at: Int) = data.getShort(at).toInt() and BiffIds.U16

    val size: Int get() = data.capacity()

    fun bytesFrom(from: Int): ByteArray = ByteArray((size - from).coerceAtLeast(0)) { data.get(from + it) }

    /** XLUnicodeString at [at]: 16-bit length, option byte, then compressed or UTF-16 characters. */
    fun unicodeString(at: Int): String {
        if (size < at + BiffIds.STRING_HEADER) return ""
        return SegmentReader(listOf(bytesFrom(at + BiffIds.STRING_HEADER))).chars(u16(at), (data.get(at + 2).toInt() and 1) == 1)
    }
}

private object BiffIds {
    const val BOF = 0x0809
    const val EOF = 0x000A
    const val BOUNDSHEET = 0x0085
    const val SST = 0x00FC
    const val CONTINUE = 0x003C
    const val LABELSST = 0x00FD
    const val LABEL = 0x0204
    const val NUMBER = 0x0203
    const val RK = 0x027E
    const val MULRK = 0x00BD
    const val FORMULA = 0x0006
    const val STRING = 0x0207
    const val MERGEDCELLS = 0x00E5
    const val FILEPASS = 0x002F
    const val BIFF8 = 0x0600
    const val SHEET_SUBSTREAM = 0x0010
    const val U16 = 0xFFFF
    const val U8 = 0xFF
    const val HEADER = 4
    const val STRING_HEADER = 3
}

/**
 * Walks the records of one workbook: sheet substreams become [SheetGrid]s, embedded substreams (charts) are
 * skipped, and the string result of a formula is taken from the STRING record that follows it.
 */
private class SheetWalker(private val names: Map<Int, String>, private val sst: List<String>) {
    val out = StringBuilder()
    private var grid: SheetGrid? = null
    private var nested = 0
    private var pendingFormula: Pair<Int, Int>? = null

    fun accept(r: Record) {
        val current = grid
        when {
            r.type == BiffIds.BOF -> begin(r, current)
            r.type == BiffIds.EOF -> end(current)
            current == null || nested > 0 -> Unit
            r.type == BiffIds.STRING -> {
                pendingFormula?.let { (row, col) -> current.set(row, col, r.unicodeString(0)) }
                pendingFormula = null
            }
            else -> cell(current, r)?.let { pendingFormula = it }
        }
    }

    private fun begin(
        r: Record,
        current: SheetGrid?,
    ) {
        when {
            current != null -> nested++
            r.u16(2) == BiffIds.SHEET_SUBSTREAM -> grid = SheetGrid(names[r.offset] ?: "Sheet")
        }
    }

    private fun end(current: SheetGrid?) {
        if (nested > 0) {
            nested--
        } else {
            current?.render(out)
            grid = null
        }
    }

    /** Puts one cell record into [grid]; returns the position of a formula whose string result follows. */
    private fun cell(
        grid: SheetGrid,
        r: Record,
    ): Pair<Int, Int>? {
        if (r.size < VALUE) return null
        val row = r.u16(0)
        val col = r.u16(2)
        var formulaString: Pair<Int, Int>? = null
        when (r.type) {
            BiffIds.LABELSST -> grid.set(row, col, sst.getOrNull(r.data.getInt(VALUE)).orEmpty())
            BiffIds.LABEL -> grid.set(row, col, r.unicodeString(VALUE))
            BiffIds.NUMBER -> grid.set(row, col, number(r.data.getDouble(VALUE)))
            BiffIds.RK -> grid.set(row, col, number(rk(r.data.getInt(VALUE))))
            BiffIds.MULRK -> {
                // rw, colFirst, then (ixfe u16, RK u32) per column, then colLast.
                val count = (r.size - VALUE) / RK_CELL
                for (k in 0 until count) grid.set(row, col + k, number(rk(r.data.getInt(VALUE + k * RK_CELL))))
            }
            BiffIds.FORMULA -> formulaString = formula(grid, r, row, col)
            BiffIds.MERGEDCELLS -> merged(grid, r)
        }
        return formulaString
    }

    /** A cached number is shown; a string result (type byte 0 with the 0xFFFF marker) comes in the next record. */
    private fun formula(
        grid: SheetGrid,
        r: Record,
        row: Int,
        col: Int,
    ): Pair<Int, Int>? {
        val special = r.u16(VALUE + RESULT_MARKER) == BiffIds.U16
        if (!special) grid.set(row, col, number(r.data.getDouble(VALUE)))
        return if (special && r.data.get(VALUE).toInt() == 0) row to col else null
    }

    private fun merged(
        grid: SheetGrid,
        r: Record,
    ) {
        for (k in 0 until r.u16(0)) {
            val at = 2 + k * REF8
            if (at + REF8 > r.size) break
            grid.merge(r.u16(at), r.u16(at + 2), r.u16(at + REF_FIRST_COL), r.u16(at + REF_LAST_COL))
        }
    }

    private fun rk(v: Int): Double {
        val base = if (v and RK_INT != 0) (v shr RK_SHIFT).toDouble() else Double.fromBits((v and RK_MASK).toLong() shl HIGH_WORD)
        return if (v and 1 != 0) base / HUNDRED else base
    }

    private fun number(v: Double): String = if (v == Math.rint(v) && kotlin.math.abs(v) < MAX_EXACT) v.toLong().toString() else v.toString()

    private companion object {
        const val VALUE = 6
        const val RK_CELL = 6
        const val RESULT_MARKER = 6
        const val REF8 = 8
        const val REF_FIRST_COL = 4
        const val REF_LAST_COL = 6
        const val HUNDRED = 100.0
        const val RK_SHIFT = 2
        const val RK_INT = 2
        const val RK_MASK = -4
        const val HIGH_WORD = 32
        const val MAX_EXACT = 1e15
    }
}

/** Text of a legacy .xls (BIFF8) workbook: labels, shared strings, numbers, cached formula results, merges. */
object XlsText {
    private const val RICH = 0x08
    private const val EXT = 0x04
    private const val RUN = 4
    private const val SHEET_NAME = 6

    @Suppress("TooGenericExceptionCaught") // a truncated record surfaces as an index or buffer error
    fun extract(bytes: ByteArray): String =
        try {
            read(bytes)
        } catch (e: IndexOutOfBoundsException) {
            throw FileTextException("Excel 文件已损坏（${e.javaClass.simpleName}）", e)
        } catch (e: java.nio.BufferUnderflowException) {
            throw FileTextException("Excel 文件已损坏（${e.javaClass.simpleName}）", e)
        }

    private fun read(bytes: ByteArray): String =
        workbook(Cfb(bytes).stream("Workbook", "Book") ?: throw FileTextException("不是 Excel 表格（可能是旧版 Word 文档，请另存为 .docx）"))

    /** Text of a BIFF8 workbook stream (the "Workbook" stream of the compound file). */
    internal fun workbook(stream: ByteArray): String {
        val records = records(stream)
        if (records.any { it.type == BiffIds.FILEPASS }) throw FileTextException("Excel 文件已加密，请先取消密码再导入")
        val first = records.firstOrNull { it.type == BiffIds.BOF }
        if (first == null || first.u16(0) != BiffIds.BIFF8) {
            throw FileTextException("不支持 Excel 95 及更早格式，请用 Excel 或 WPS 另存为 .xlsx")
        }
        val walker = SheetWalker(sheetNames(records), sharedStrings(records))
        records.forEach(walker::accept)
        return walker.out.toString()
    }

    private fun records(stream: ByteArray): List<Record> {
        val buf = ByteBuffer.wrap(stream).order(ByteOrder.LITTLE_ENDIAN)
        val out = ArrayList<Record>()
        while (buf.remaining() >= BiffIds.HEADER) {
            val offset = buf.position()
            val type = buf.getShort().toInt() and BiffIds.U16
            val len = buf.getShort().toInt() and BiffIds.U16
            if (len > buf.remaining()) break
            out += Record(type, offset, ByteBuffer.wrap(stream, buf.position(), len).slice().order(ByteOrder.LITTLE_ENDIAN))
            buf.position(buf.position() + len)
        }
        return out
    }

    /** BOF stream offset → sheet name, from the BOUNDSHEET records of the workbook globals. */
    private fun sheetNames(records: List<Record>): Map<Int, String> =
        records.filter { it.type == BiffIds.BOUNDSHEET && it.size > SHEET_NAME + 2 }.associate { r ->
            val len = r.data.get(SHEET_NAME).toInt() and BiffIds.U8
            val wide = (r.data.get(SHEET_NAME + 1).toInt() and 1) == 1
            r.data.getInt(0) to SegmentReader(listOf(r.bytesFrom(SHEET_NAME + 2))).chars(len, wide)
        }

    /** The SST and its CONTINUE records, read as one segmented stream of rich / extended unicode strings. */
    private fun sharedStrings(records: List<Record>): List<String> {
        val at = records.indexOfFirst { it.type == BiffIds.SST }
        if (at < 0) return emptyList()
        val segments = arrayListOf(records[at].bytesFrom(0))
        var k = at + 1
        while (k < records.size && records[k].type == BiffIds.CONTINUE) segments += records[k++].bytesFrom(0)
        val reader = SegmentReader(segments)
        reader.u32()
        val unique = reader.u32()
        val out = ArrayList<String>(unique.coerceIn(0, BiffIds.U16))
        while (out.size < unique && !reader.atEnd) {
            val count = reader.u16()
            val flags = reader.u8()
            val runs = if (flags and RICH != 0) reader.u16() else 0
            val ext = if (flags and EXT != 0) reader.u32() else 0
            out += reader.chars(count, flags and 1 == 1)
            reader.skip(runs * RUN + ext)
        }
        return out
    }
}
