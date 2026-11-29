package com.yoyo.reminder.core.domain.importing.files

import java.util.TreeMap

/**
 * One worksheet as sparse cells. Rendered for the AI as numbered rows whose cells are separated by " | " with
 * empty cells kept, so the column of a cell (which weekday) survives; merged ranges are listed after the rows.
 */
class SheetGrid(val name: String) {
    private val rows = TreeMap<Int, TreeMap<Int, String>>()
    private val merges = ArrayList<String>()

    val isEmpty: Boolean get() = rows.isEmpty()

    fun set(
        row: Int,
        col: Int,
        value: String,
    ) {
        val v = value.trim()
        if (v.isEmpty() || row !in 0 until MAX_ROWS || col !in 0 until MAX_COLS) return
        rows.getOrPut(row) { TreeMap() }[col] = v.replace(LINE_BREAKS, " / ")
    }

    fun merge(
        firstRow: Int,
        lastRow: Int,
        firstCol: Int,
        lastCol: Int,
    ) {
        if (firstRow == lastRow && firstCol == lastCol) return
        merges += ref(firstRow, firstCol) + ":" + ref(lastRow, lastCol)
    }

    fun render(out: StringBuilder) {
        if (isEmpty) return
        out.append("## 工作表：").append(name).append('\n')
        for ((r, cells) in rows) {
            out.append("第").append(r + 1).append("行: ")
            out.append((0..cells.lastKey()).joinToString(" | ") { cells[it].orEmpty() }).append('\n')
        }
        if (merges.isNotEmpty()) out.append("合并单元格：").append(merges.joinToString(", ")).append('\n')
        out.append('\n')
    }

    companion object {
        private const val MAX_ROWS = 5000
        private const val MAX_COLS = 128
        private const val LETTERS = 26
        private val LINE_BREAKS = Regex("\\s*[\\r\\n]+\\s*")

        /** "B12" → (11, 1); null when it is not an A1 reference. */
        fun parseRef(ref: String): Pair<Int, Int>? {
            val letters = ref.takeWhile { it in 'A'..'Z' }
            val row = ref.substring(letters.length).toIntOrNull()
            if (letters.isEmpty() || row == null) return null
            val col = letters.fold(0) { acc, ch -> acc * LETTERS + (ch - 'A' + 1) } - 1
            return row - 1 to col
        }

        fun ref(
            row: Int,
            col: Int,
        ): String {
            val name = StringBuilder()
            var c = col + 1
            while (c > 0) {
                val rem = (c - 1) % LETTERS
                name.insert(0, 'A' + rem)
                c = (c - 1) / LETTERS
            }
            return "$name${row + 1}"
        }
    }
}
