package com.yoyo.reminder.core.ui.component

import androidx.compose.runtime.staticCompositionLocalOf
import com.yoyo.reminder.core.ui.glass.GlassLevel

/**
 * Per-screen glass budget (W9-01b): at most [GlassOptics.MAX_CONTAINERS] glass containers sample the backdrop, and at
 * most [GlassOptics.MAX_LENS] of them render the full refraction tier; the rest drop to the simplified tier (blur +
 * bezel), and containers beyond the limit to the cheap tier (no sampling). First come, first served; a slot is
 * released when its container leaves the composition (scrolled away, page closed).
 *
 * Plain lists, not snapshot state: the budget is consulted while drawing and must not trigger recomposition.
 */
class GlassBudget {
    private val all = ArrayList<Any>()
    private val lens = ArrayList<Any>()

    fun register(slot: Any) {
        if (slot !in all) all.add(slot)
    }

    fun unregister(slot: Any) {
        all.remove(slot)
        lens.remove(slot)
    }

    /** The level [slot] may render at, given the [wanted] one. */
    fun limit(
        slot: Any,
        wanted: GlassLevel,
    ): GlassLevel {
        val index = all.indexOf(slot)
        val withinScreen = index >= 0 && index < GlassOptics.MAX_CONTAINERS
        if (!withinScreen || wanted != GlassLevel.LENS) lens.remove(slot)
        val wantsLens = withinScreen && wanted == GlassLevel.LENS
        val lensAllowed = wantsLens && (slot in lens || (lens.size < GlassOptics.MAX_LENS && lens.add(slot)))
        return when {
            !withinScreen -> GlassLevel.FAKE
            wanted != GlassLevel.LENS -> wanted
            lensAllowed -> GlassLevel.LENS
            else -> GlassLevel.BLUR
        }
    }

    /** For tests and diagnostics. */
    val containers: Int get() = all.size
    val lensCount: Int get() = lens.size
}

val LocalGlassBudget = staticCompositionLocalOf<GlassBudget?> { null }
