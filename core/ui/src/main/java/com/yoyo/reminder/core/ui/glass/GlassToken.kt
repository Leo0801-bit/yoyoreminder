package com.yoyo.reminder.core.ui.glass

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Liquid-glass parameters (W9-01a §5.2; docs/DESIGN-TOKENS.md §7). */
@Immutable
data class GlassToken(
    val blurRadius: Dp,
    val refractionBand: Dp,
    val refraction: Dp,
    val specular: Float,
    val chroma: Float,
    val tintAlpha: Float,
    val bezelWidth: Dp,
    /** Maximum amplification of refraction and dispersion in motion; 1.0 = none. Capped at 1.6. */
    val motionScale: Float = 1.0f,
)

object GlassTokens {
    val Small =
        GlassToken(
            blurRadius = 12.dp,
            refractionBand = 10.dp,
            refraction = 5.dp,
            specular = 0.50f,
            chroma = 0.010f,
            tintAlpha = 0.06f,
            bezelWidth = 0.8.dp,
            motionScale = 1.0f,
        )
    val Medium =
        GlassToken(
            blurRadius = 18.dp,
            refractionBand = 20.dp,
            refraction = 9.dp,
            specular = 0.60f,
            chroma = 0.012f,
            tintAlpha = 0.08f,
            bezelWidth = 1.0.dp,
            motionScale = 1.3f,
        )
    val Large =
        GlassToken(
            blurRadius = 24.dp,
            refractionBand = 30.dp,
            refraction = 13.dp,
            specular = 0.70f,
            chroma = 0.014f,
            tintAlpha = 0.10f,
            bezelWidth = 1.2.dp,
            motionScale = 1.6f,
        )

    /** Blur radii baked into the backdrop snapshot, one per token above. */
    val SNAPSHOT_BLUR_DP = listOf(12.dp, 18.dp, 24.dp)

    /** Upper bound of the motion-scaled dispersion (decision D-002). */
    const val MAX_CHROMA = 0.02f

    /** Dark theme: specular lowered so the glass does not read as a plastic sticker (DESIGN-TOKENS §7). */
    const val DARK_SPECULAR = 0.35f

    /** Cheap tier: the tint gets this much extra opacity (§5.5). BLUR tier: this much. */
    const val FAKE_EXTRA_ALPHA = 0.62f
    const val BLUR_EXTRA_ALPHA = 0.18f
}
