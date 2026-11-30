package com.yoyo.reminder.core.data

import com.yoyo.reminder.core.data.diag.CrashRecorder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

/** The crash record must name the exception chain and its frames, and stay bounded for deep or cyclic causes. */
class CrashRecorderTest {
    @Test
    fun describesTheExceptionChainWithFrames() {
        val root = IllegalStateException("库存数据异常")
        val error = RuntimeException("load failed", root)
        val text = CrashRecorder.describe("main", error)
        assertTrue(text.startsWith("thread=main"))
        assertTrue("java.lang.RuntimeException: load failed" in text)
        assertTrue("Caused by: java.lang.IllegalStateException: 库存数据异常" in text)
        assertTrue("\n  at " in text)
    }

    @Test
    fun capsFramesAndCauseDepth() {
        var error: Throwable = IllegalArgumentException("leaf")
        repeat(10) { error = RuntimeException("level $it", error) }
        val text = CrashRecorder.describe("worker", error)
        assertEquals(3, Regex("Caused by: ").findAll(text).count())
        assertFalse("leaf" in text)
        val framesOfFirst = text.substringAfter("level 9").substringBefore("Caused by").lines().count { it.startsWith("  at ") }
        assertTrue(framesOfFirst in 1..12)
    }

    @Test
    fun nothingRecordedBeforeInstall() {
        assertTrue(CrashRecorder.recent(Instant.EPOCH).isEmpty())
    }
}
