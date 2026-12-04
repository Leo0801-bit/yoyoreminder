package com.yoyo.reminder.core.ui.glass

import android.app.ActivityManager
import android.content.Context
import android.os.Build

enum class GlassLevel { NONE, FAKE, BLUR, LENS }

/**
 * Device capability tiers (W9-01a §5.1; PRD 23.5 + 31.2 T10).
 *  · SDK < 31            → NONE (no RenderEffect)
 *  · RAM < 4 GB          → FAKE (low end)
 *  · SDK ≥ 33            → LENS (RuntimeShader: refraction)
 *  · SDK 31 / 32         → BLUR (blur only, no refraction)
 */
object LiquidGlassTier {
    private const val HIGH_END_RAM_BYTES = 4L * 1024 * 1024 * 1024

    @Volatile
    private var cached: GlassLevel? = null

    /**
     * The device's tier, detected once per process. Every glass piece asks for it while it is first composed, and
     * [detect] makes a binder call (ActivityManager.getMemoryInfo): asked per piece it ran a dozen times on the main
     * thread in the first frame of every page transition.
     */
    fun device(context: Context): GlassLevel = cached ?: detect(context).also { cached = it }

    fun detect(context: Context): GlassLevel =
        when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> GlassLevel.NONE
            !isHighEnd(context) -> GlassLevel.FAKE
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> GlassLevel.LENS
            else -> GlassLevel.BLUR
        }

    private fun isHighEnd(context: Context): Boolean {
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        val info = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        return info.totalMem >= HIGH_END_RAM_BYTES
    }
}

/**
 * The level a glass container actually renders at. A container that is disabled, not live, or whose switch is off
 * is FAKE and never samples the backdrop (W9-01a cases 2 / 3; decision D-001).
 */
fun resolveGlassLevel(
    device: GlassLevel,
    enabled: Boolean,
    live: Boolean,
    switchOn: Boolean,
): GlassLevel = if (!enabled || !live || !switchOn) GlassLevel.FAKE else device
