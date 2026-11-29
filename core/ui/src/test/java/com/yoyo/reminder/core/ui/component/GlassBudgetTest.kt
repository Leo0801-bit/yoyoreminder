package com.yoyo.reminder.core.ui.component

import com.yoyo.reminder.core.ui.glass.GlassLevel
import org.junit.Assert.assertEquals
import org.junit.Test

/** W9-01b: ≤ 12 glass containers per screen, of which ≤ 6 at the full refraction tier. */
class GlassBudgetTest {
    @Test
    fun atMostSixLens_restSimplified() {
        val budget = GlassBudget()
        val slots = List(10) { Any() }.onEach(budget::register)
        val levels = slots.map { budget.limit(it, GlassLevel.LENS) }
        assertEquals(6, levels.count { it == GlassLevel.LENS })
        assertEquals(4, levels.count { it == GlassLevel.BLUR })
    }

    @Test
    fun beyondTwelve_isCheapTier() {
        val budget = GlassBudget()
        val slots = List(14) { Any() }.onEach(budget::register)
        val levels = slots.map { budget.limit(it, GlassLevel.BLUR) }
        assertEquals(12, levels.count { it == GlassLevel.BLUR })
        assertEquals(GlassLevel.FAKE, levels[12])
        assertEquals(GlassLevel.FAKE, levels[13])
    }

    @Test
    fun releasedSlot_freesALensPlace() {
        val budget = GlassBudget()
        val slots = List(7) { Any() }.onEach(budget::register)
        slots.forEach { budget.limit(it, GlassLevel.LENS) }
        assertEquals(GlassLevel.BLUR, budget.limit(slots[6], GlassLevel.LENS))
        budget.unregister(slots[0])
        assertEquals(GlassLevel.LENS, budget.limit(slots[6], GlassLevel.LENS))
        assertEquals(6, budget.lensCount)
    }

    @Test
    fun aLensHolderKeepsItsPlace() {
        val budget = GlassBudget()
        val a = Any().also(budget::register)
        repeat(3) { assertEquals(GlassLevel.LENS, budget.limit(a, GlassLevel.LENS)) }
        assertEquals(1, budget.lensCount)
    }

    @Test
    fun containersBeyondTwelve_neverTakeALensPlace() {
        val budget = GlassBudget()
        val slots = List(13) { Any() }.onEach(budget::register)
        assertEquals(GlassLevel.FAKE, budget.limit(slots[12], GlassLevel.LENS))
        assertEquals(0, budget.lensCount)
    }
}
