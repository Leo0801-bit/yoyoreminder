package com.yoyo.reminder.core.ui.theme

import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** W9-01d: 8 schemes × 8 colours; dark values come from the table, and the fallback rule is the table's rule. */
class CourseSchemesTest {
    @Test
    fun eightSchemesOfEightDistinctColours() {
        assertEquals(8, CourseSchemes.all.size)
        CourseSchemes.all.forEach { s ->
            assertEquals(8, s.light.size)
            assertEquals(8, s.dark.size)
            assertEquals(8, s.light.map { it.toArgb() }.toSet().size)
        }
        assertEquals(8, CourseSchemes.all.map { it.key }.toSet().size)
    }

    @Test
    fun darkThemeDrawsTheSchemesDarkValue() {
        CourseSchemes.all.forEach { s ->
            s.light.forEachIndexed { i, c ->
                assertEquals(s.dark[i], CourseSchemes.display(c.toArgb(), dark = true))
                assertEquals(c, CourseSchemes.display(c.toArgb(), dark = false))
            }
        }
    }

    @Test
    fun fallbackRuleMatchesTheTableWithinRounding() {
        CourseSchemes.all.forEach { s ->
            s.light.forEachIndexed { i, c ->
                val derived = CourseSchemes.deriveDark(c)
                val expected = s.dark[i]
                listOf(derived.red - expected.red, derived.green - expected.green, derived.blue - expected.blue)
                    .forEach { assertTrue("${s.key}[$i]", abs(it) <= 2f / 255f) }
            }
        }
    }

    @Test
    fun unsetColourFallsBackToTheFirstClassicColour() {
        assertEquals(CourseSchemes.all.first().light.first(), CourseSchemes.display(0, dark = false))
    }
}
