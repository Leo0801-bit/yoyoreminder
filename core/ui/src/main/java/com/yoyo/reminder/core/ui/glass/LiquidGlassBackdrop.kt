package com.yoyo.reminder.core.ui.glass

import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize

/**
 * The page backdrop behind the glass, recorded once and snapshotted blurred (W9-01a §4 / §5.3).
 *
 * Invariants (§4):
 *  1. The glass' own content never enters the source.
 *  2. The snapshot blur never sits on the display path: it is applied on a separate, never-displayed snapshot layer
 *     that draws the source layer, not on the source layer itself (a property set on the displayed layer can be shown
 *     by the render thread for a frame before any draw code resets it).
 *  3. One bitmap per blur radius for the whole page, cached by (version, blurPx), shared by every glass container.
 */
@Stable
class LiquidGlassBackdrop {
    internal var layer: GraphicsLayer? by mutableStateOf(null)
    internal var snapshotLayer: GraphicsLayer? = null
    internal var sourceOrigin: Offset by mutableStateOf(Offset.Zero)
    internal var sourceSize: IntSize = IntSize.Zero

    private val cache = mutableStateMapOf<Float, ImageBitmap>()

    var version by mutableIntStateOf(0)
        private set

    /** Reads of the cache (test cases 2 / 3: must stay 0 when the switch is off or the container is not live). */
    @VisibleForTesting
    var peekCount = 0
        private set

    /** toImageBitmap() calls (test cases 2 / 4). */
    @VisibleForTesting
    var snapshotCount = 0
        private set

    fun invalidate() {
        version++
    }

    /** Synchronous cache read; null → the caller renders the cheap tier for this frame (decision A). */
    fun peek(blurPx: Float): ImageBitmap? {
        peekCount++
        return cache[blurPx]
    }

    /** Drops every snapshot (switch turned off: nothing stays in memory). */
    fun clear() {
        cache.clear()
    }

    /** Suspending refresh on Main; runs only when [version] changes, independent of the number of glass containers. */
    suspend fun refresh(blurPxs: List<Float>) {
        val snap = snapshotLayer
        val ready = layer != null && snap != null && sourceSize.width > 0 && sourceSize.height > 0
        if (!ready) return
        val v = version
        // A version change while snapshotting makes this round obsolete: stop, the next round is already scheduled.
        for (px in blurPxs.filter { it > 0f }) {
            if (version != v) break
            snap!!.renderEffect = BlurEffect(px, px, TileMode.Clamp)
            snapshotCount++
            val bmp = snap.toImageBitmap()
            if (version == v) cache[px] = bmp
        }
        if (GlassDebug.enabled) Log.d(TAG, "snapshot v$v: ${blurPxs.size} radii, total $snapshotCount")
    }

    private companion object {
        const val TAG = "YoyoGlass"
    }
}

/** Debug logging switch, set by the app from its debuggable flag. */
object GlassDebug {
    @Volatile
    var enabled = false
}

val LocalLiquidGlassBackdrop = staticCompositionLocalOf<LiquidGlassBackdrop?> { null }

@Composable
fun rememberLiquidGlassBackdrop(): LiquidGlassBackdrop = remember { LiquidGlassBackdrop() }

/**
 * Wraps only what lies *under* the glass: the page background (and top bar). Never the cards' own content
 * (decision D-005). Must sit at the root origin and cover the window.
 */
@Composable
fun LiquidGlassSource(
    backdrop: LiquidGlassBackdrop,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val layer = rememberGraphicsLayer()
    val snapshotLayer = rememberGraphicsLayer()
    val density = LocalDensity.current
    SideEffect {
        backdrop.layer = layer
        backdrop.snapshotLayer = snapshotLayer
    }

    val on = GlassSwitch.effective
    val version = backdrop.version
    LaunchedEffect(version, density.density, on) {
        if (!on) {
            backdrop.clear()
            return@LaunchedEffect
        }
        withFrameNanos { } // the source has been drawn at least once
        backdrop.refresh(GlassTokens.SNAPSHOT_BLUR_DP.map { it.value * density.density })
    }

    Box(
        modifier
            .onGloballyPositioned { backdrop.sourceOrigin = it.positionInRoot() }
            .onSizeChanged {
                backdrop.sourceSize = it
                backdrop.invalidate()
            }
            .drawWithContent {
                layer.renderEffect = null
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
                // The snapshot layer only references the source layer; it is never drawn on screen (invariant 2).
                snapshotLayer.record { drawLayer(layer) }
            },
    ) {
        content()
    }
}
