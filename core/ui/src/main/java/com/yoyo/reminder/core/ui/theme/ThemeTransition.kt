package com.yoyo.reminder.core.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot
import kotlin.math.max

/**
 * Light / dark switch without a flash. The current screen is captured and laid over the app, the theme is switched
 * underneath, and once the new theme has been drawn the captured (old) frame goes away:
 *  - from a tap point (the home top-bar capsule, W9-01e follow-up): a circle of the new theme opens at the tap and
 *    grows quickly until it covers the whole screen — the circular reveal of the reference video;
 *  - without one (Settings → 外观与主题): a [THEME_CROSSFADE_MS] cross-fade.
 * The app is never composed twice side by side (a Crossfade of the whole app would run two navigation hosts at once).
 */
@Stable
class ThemeTransition internal constructor(
    private val scope: CoroutineScope,
    private val layer: GraphicsLayer,
    private val animate: () -> Boolean,
) {
    internal var overlay by mutableStateOf<ImageBitmap?>(null)
    internal val alpha = Animatable(0f)
    internal val reveal = Animatable(0f)
    internal var origin: Offset? = null
    internal var dark by mutableStateOf(false)
    internal val hole = Path()
    private var running = false

    /**
     * Runs [apply] (which changes the theme preference) behind the transition: a circular reveal growing from [origin]
     * (root coordinates), or a cross-fade when [origin] is null.
     */
    fun switch(
        apply: () -> Unit,
        origin: Offset? = null,
    ) {
        if (running || !animate()) {
            apply()
            return
        }
        running = true
        scope.launch {
            try {
                val before = dark
                this@ThemeTransition.origin = origin
                reveal.snapTo(0f)
                alpha.snapTo(1f)
                overlay = runCatching { layer.toImageBitmap() }.getOrNull()
                apply()
                // The preference is written asynchronously: wait for the new theme, then for it to be drawn.
                withTimeoutOrNull(THEME_WAIT_MS) { snapshotFlow { dark }.first { it != before } }
                withFrameNanos { }
                withFrameNanos { }
                if (origin != null) {
                    reveal.animateTo(1f, tween(THEME_REVEAL_MS, easing = REVEAL_EASING))
                } else {
                    alpha.animateTo(0f, tween(THEME_CROSSFADE_MS))
                }
            } finally {
                overlay = null
                this@ThemeTransition.origin = null
                running = false
            }
        }
    }

    /** Draws what is left of the old frame. */
    internal fun DrawScope.drawOverlay(image: ImageBitmap) {
        val o = origin
        if (o == null) {
            drawImage(image, alpha = alpha.value)
            return
        }
        // The circle must end beyond the farthest screen corner.
        val right = size.width - o.x
        val bottom = size.height - o.y
        val far = max(max(hypot(o.x, o.y), hypot(right, o.y)), max(hypot(o.x, bottom), hypot(right, bottom)))
        val r = far * reveal.value
        hole.reset()
        hole.addOval(Rect(o, r))
        clipPath(hole, ClipOp.Difference) { drawImage(image) }
    }
}

const val THEME_CROSSFADE_MS = 200

/** Circular reveal: the reference video covers the screen in ~0.2–0.27 s; fast start, soft landing. */
const val THEME_REVEAL_MS = 280

@Suppress("MagicNumber") // the curve's control points
private val REVEAL_EASING = CubicBezierEasing(0.3f, 0f, 0.2f, 1f)
private const val THEME_WAIT_MS = 600L

val LocalThemeTransition = staticCompositionLocalOf<ThemeTransition?> { null }

/** Hosts the whole app; [dark] is the effective theme of the content. */
@Composable
fun ThemeTransitionHost(
    dark: Boolean,
    animate: Boolean,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    val animateNow by rememberUpdatedState(animate)
    val transition = remember(scope, layer) { ThemeTransition(scope, layer) { animateNow } }
    SideEffect { transition.dark = dark }
    Box(
        Modifier.fillMaxSize().drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
            transition.overlay?.let { with(transition) { drawOverlay(it) } }
        },
    ) {
        CompositionLocalProvider(LocalThemeTransition provides transition) { content() }
    }
}
