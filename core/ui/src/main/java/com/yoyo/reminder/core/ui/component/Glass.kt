package com.yoyo.reminder.core.ui.component

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.yoyo.reminder.core.ui.glass.GlassLevel
import com.yoyo.reminder.core.ui.glass.GlassSwitch
import androidx.compose.runtime.DisposableEffect
import com.yoyo.reminder.core.ui.glass.GlassToken
import com.yoyo.reminder.core.ui.glass.LiquidGlassPainter
import com.yoyo.reminder.core.ui.glass.LiquidGlassTier
import com.yoyo.reminder.core.ui.glass.LocalLiquidGlassBackdrop
import com.yoyo.reminder.core.ui.glass.drawGlassBezel
import com.yoyo.reminder.core.ui.glass.resolveGlassLevel
import com.yoyo.reminder.core.ui.glass.sampleBackdrop
import com.yoyo.reminder.core.ui.nav.LocalPageFrame
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

// ---------------------------------------------------------------------------------------------
// Liquid glass: ONE optical model for every glass surface in the app — cards, stat blocks, entry rows' cards,
// buttons, chips, the segmented choice, the bottom bar's action pill (the bar and its indicator follow the same rules
// in LiquidGlassBar.kt). Modelled on liquid-dom (github.com/AndrewPrifer/liquid-dom, packages/core/src/shaders.ts,
// scene.ts, corner-smoothing.ts):
//  - shape: rounded rect with superellipse corners, cornerSmoothing 0.6 → exponent 2 + 0.6·(4−2)/0.6 = 4, reduced to
//    what fits (a capsule stays circular). One continuous outline: no stacked strokes, no inner/outer edge.
//  - body: the backdrop through a white tint mixed on top (liquid-dom `mix(refracted, tint.rgb, tint.a)`).
//  - rim specular: a band just inside the edge, intensity = specularOpacity · max(n·L, 0)^sharpness on the lit side and
//    the same on the opposite side (light from the upper left, sharpness 2, opacity 0.45) → brightest at the upper-left
//    and lower-right corners, half along the straight edges, none at the other two corners.
//  - shadow: soft and low (liquid-dom default black 0.12 / y 10 / blur 24; lighter here).
//  - chromatic aberration: liquid-dom splits R/G/B by index of refraction (ior ± dispersion) and keeps it static
//    (dispersion defaults to 0). Here it is a motion-only layer — on while something moves (press, page scroll, page
//    transition, drag), not drawn at all once the motion has ended.
// ---------------------------------------------------------------------------------------------

object GlassOptics {
    /** liquid-dom DEFAULT_CORNER_SMOOTHING. */
    const val CORNER_SMOOTHING = 0.6f
    /** Frosted body: white tint over the page (light / dark), and the alpha of a coloured tint (emphasis, buttons). */
    const val TINT = 0.58f
    const val TINT_DARK = 0.07f
    const val TINT_COLORED = 0.72f
    /** Small pieces that often sit on a white sheet / card (chips, segmented track): faint smoky glass, so the outline reads. */
    const val SMOKE = 0.06f
    /** Rim specular (liquid-dom specularOpacity 0.45, specularWidth 1 px, sharpness 2), light from the upper left. */
    const val SPECULAR_OPACITY = 0.45f
    val RIM = 1.dp
    /** Single-side highlight: a soft white gradient from the upper-left corner; it lags a little against motion. */
    const val SHEEN = 0.30f
    const val SHEEN_DARK = 0.10f
    val SHEEN_LAG = 6.dp
    /** Soft low shadow, outside the glass only. */
    const val SHADOW = 0.07f
    const val SHADOW_DARK = 0.28f
    val SHADOW_BLUR = 16.dp
    val SHADOW_DY = 5.dp
    /** Motion-only chromatic aberration: pale cyan / pale pink edges split along the motion, blurred into a glow. */
    val FRINGE_A = Color(0xFF8FE3FF)
    val FRINGE_B = Color(0xFFFFA8D8)
    val SPLIT = 3.dp
    val ABERRATION_STROKE = 3.dp
    val ABERRATION_BLUR = 3.dp
    val TRAIL = 6.dp
    /** The coloured part of an edge, measured from the leading / trailing end along the motion. */
    val ABERRATION_BAND = 48.dp
    /** Press: how fast the glass reacts, how much a button squishes, the soft light at the touch point. */
    const val PRESS_IN_MS = 90
    const val FADE_MS = 200
    const val SQUISH = 0.03f
    const val PRESS_LIGHT = 0.30f
    const val PRESS_LIGHT_DARK = 0.10f
    /** W9-01b: glass lower than this renders the simplified tier (blur + bezel, no refraction). */
    val SIMPLIFIED_BELOW = 48.dp

    /** W9-01b: per-screen limits — glass containers, and of those at the full refraction tier. */
    const val MAX_CONTAINERS = 12
    const val MAX_LENS = 6

    /** Page scroll per input frame (px) that brings the aberration to full strength (≈ 2900 px/s at 120 Hz). */
    const val SCROLL_KICK_PX = 24f
    /** The aberration layer is recorded at this scale and drawn scaled back up: it is blurred anyway, a quarter of the pixels. */
    const val ABERRATION_SCALE = 0.5f
    /** Speed (px/s) of a sliding indicator at which its aberration is at full strength. */
    const val SLIDE_VELOCITY = 3000f
}

/** Capsule radius: any radius larger than half the height. */
val GlassCapsule: Dp = 999.dp

// ---- shape ----------------------------------------------------------------------------------------------------------

private const val CORNER_STEPS = 12

/** Adds liquid-dom's rounded rect with superellipse corners; [smoothing] is reduced until it fits (capsules stay round). */
fun Path.addSquircle(rect: Rect, radius: Float, smoothing: Float = GlassOptics.CORNER_SMOOTHING) {
    val limit = min(rect.width, rect.height) / 2f
    val r = radius.coerceIn(0f, limit)
    if (r <= 0f) { addRect(rect); return }
    val s = min(smoothing, max(limit / r - 1f, 0f))
    val n = 2f + s * (4f - 2f) / GlassOptics.CORNER_SMOOTHING
    if (n < 2.02f) { addRoundRect(RoundRect(rect, CornerRadius(r, r))); return }
    val e = 2f / n
    moveTo(rect.left + r, rect.top)
    lineTo(rect.right - r, rect.top)
    corner(rect.right - r, rect.top + r, r, e, 270f)
    lineTo(rect.right, rect.bottom - r)
    corner(rect.right - r, rect.bottom - r, r, e, 0f)
    lineTo(rect.left + r, rect.bottom)
    corner(rect.left + r, rect.bottom - r, r, e, 90f)
    lineTo(rect.left, rect.top + r)
    corner(rect.left + r, rect.top + r, r, e, 180f)
    close()
}

private fun Path.corner(cx: Float, cy: Float, r: Float, e: Float, fromDeg: Float) {
    for (i in 1..CORNER_STEPS) {
        val a = (fromDeg + 90f * i / CORNER_STEPS) * PI.toFloat() / 180f
        val c = cos(a)
        val s = sin(a)
        lineTo(cx + r * sign(c) * abs(c).pow(e), cy + r * sign(s) * abs(s).pow(e))
    }
}

/** The glass outline as a [Shape] (for clips and hit shapes). */
class SquircleShape(private val radius: Dp, private val smoothing: Float = GlassOptics.CORNER_SMOOTHING) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(Path().apply { addSquircle(size.toRect(), with(density) { radius.toPx() }, smoothing) })
    override fun equals(other: Any?) = other is SquircleShape && other.radius == radius && other.smoothing == smoothing
    override fun hashCode() = radius.hashCode() * 31 + smoothing.hashCode()
}

// ---- look -----------------------------------------------------------------------------------------------------------

@Stable
class GlassLook(val dark: Boolean) {
    val neutral = Color.White.copy(alpha = if (dark) GlassOptics.TINT_DARK else GlassOptics.TINT)
    val sheen = Color.White.copy(alpha = if (dark) GlassOptics.SHEEN_DARK else GlassOptics.SHEEN)
    val rim = Color.White.copy(alpha = GlassOptics.SPECULAR_OPACITY * if (dark) 0.6f else 1f)
    val shadow = Color.Black.copy(alpha = if (dark) GlassOptics.SHADOW_DARK else GlassOptics.SHADOW)
    val pressLight = Color.White.copy(alpha = if (dark) GlassOptics.PRESS_LIGHT_DARK else GlassOptics.PRESS_LIGHT)
    val ghost = Color.White.copy(alpha = if (dark) 0.35f else 0.9f)
}

@Composable
fun rememberGlassLook(): GlassLook {
    val dark = YoyoTheme.colors.isDark
    return remember(dark) { GlassLook(dark) }
}

// ---- motion ---------------------------------------------------------------------------------------------------------

/**
 * Motion energy 0..1 with a direction, for the motion-only aberration. [kick] raises it while something moves; when the
 * kicks stop it fades out over [GlassOptics.FADE_MS] and is then exactly 0 (the aberration layer is not drawn).
 */
@Stable
class GlassMotion internal constructor(private val scope: CoroutineScope, private val enabled: Boolean) {
    private val energy = Animatable(0f)
    private var job: Job? = null
    val value: Float get() = energy.value
    var vertical: Boolean = true
        private set
    var dir: Float = 1f
        private set

    fun kick(strength: Float, vertical: Boolean, dir: Float, holdMs: Long = 40) {
        if (!enabled) return
        val s = strength.coerceIn(0f, 1f)
        if (s < 0.02f) return
        this.vertical = vertical
        this.dir = if (dir >= 0f) 1f else -1f
        job?.cancel()
        job = scope.launch {
            energy.animateTo(s, tween(70))
            delay(holdMs)
            energy.animateTo(0f, tween(GlassOptics.FADE_MS))
        }
    }

    /** Page scroll as a motion source: content moving up / down (or sideways) by the consumed delta. */
    val scrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (abs(consumed.y) >= abs(consumed.x)) {
                if (consumed.y != 0f) kick(abs(consumed.y) / GlassOptics.SCROLL_KICK_PX, vertical = true, dir = consumed.y)
            } else {
                kick(abs(consumed.x) / GlassOptics.SCROLL_KICK_PX, vertical = false, dir = consumed.x)
            }
            return Offset.Zero
        }
    }
}

@Composable
fun rememberGlassMotion(): GlassMotion {
    val scope = rememberCoroutineScope()
    val enabled = YoyoTheme.motion.short > 0 // "reduce motion": no aberration at all
    return remember(scope, enabled) { GlassMotion(scope, enabled) }
}

/** Page-level motion (scroll) read by every glass surface on the page. */
val LocalGlassMotion = staticCompositionLocalOf<GlassMotion?> { null }

/** Feeds the page's scroll into [motion]; put it on the container of the pages. */
fun Modifier.glassMotionSource(motion: GlassMotion): Modifier = nestedScroll(motion.scrollConnection)

/** Turns a moving value (a drag offset, an animated position) into motion energy while it changes. */
@Composable
fun TrackGlassMotion(motion: GlassMotion, kickPx: Float, vertical: Boolean = false, value: () -> Float) {
    LaunchedEffect(motion) {
        var last = Float.NaN
        snapshotFlow(value).collect { v ->
            if (!last.isNaN() && v != last) motion.kick(abs(v - last) / kickPx, vertical, v - last)
            last = v
        }
    }
}

/** A press anywhere inside a glass surface (a row in a card, the button itself) makes that surface react. */
@Stable
class GlassPress internal constructor(private val scope: CoroutineScope) {
    internal val energy = Animatable(0f)
    internal var point = Offset.Unspecified
    fun press(at: Offset = Offset.Unspecified) {
        point = at
        scope.launch { energy.animateTo(1f, tween(GlassOptics.PRESS_IN_MS)) }
    }
    fun release() {
        scope.launch { energy.animateTo(0f, tween(GlassOptics.FADE_MS)) }
    }
}

val LocalGlassPress = staticCompositionLocalOf<GlassPress?> { null }

// ---- painting -------------------------------------------------------------------------------------------------------

/** Paints glass pieces; one per surface (it caches the outline and owns the aberration layer). */
class GlassPainter internal constructor(private val layer: GraphicsLayer) {
    private val path = Path()
    private var pathRect = Rect.Zero
    private var pathRadius = -1f
    private var rimBrush: Brush? = null
    private var rimColor = Color.Unspecified
    private val shadowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    fun outline(rect: Rect, radius: Float): Path {
        if (rect != pathRect || radius != pathRadius) {
            path.reset()
            path.addSquircle(rect, radius)
            pathRect = rect
            pathRadius = radius
            rimBrush = null
        }
        return path
    }

    /** Shadow (outside only), frosted body and the single-side highlight. */
    @Suppress("LongParameterList") // geometry, look, motion and shadow of one piece; defaults cover the common case
    fun DrawScope.drawGlassBody(
        rect: Rect, radius: Float, fill: Color, look: GlassLook,
        energy: Float = 0f, vertical: Boolean = false, dir: Float = 1f,
        shadowBlur: Float = GlassOptics.SHADOW_BLUR.toPx(), shadowDy: Float = GlassOptics.SHADOW_DY.toPx(),
        body: Boolean = true,
        shadowAlphaScale: Float = 1f,
    ) {
        val p = outline(rect, radius)
        if (shadowBlur > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            clipPath(p, ClipOp.Difference) {
                drawIntoCanvas { canvas ->
                    val argb = look.shadow.copy(alpha = (look.shadow.alpha * shadowAlphaScale).coerceAtMost(1f)).toArgb()
                    shadowPaint.color = argb
                    shadowPaint.setShadowLayer(shadowBlur, 0f, shadowDy, argb)
                    val r = min(radius, min(rect.width, rect.height) / 2f)
                    canvas.nativeCanvas.drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, r, r, shadowPaint)
                }
            }
        }
        if (!body) return
        clipPath(p) {
            drawRect(fill, rect.topLeft, rect.size)
            val lag = -dir * energy * GlassOptics.SHEEN_LAG.toPx()
            val start = Offset(rect.left + if (vertical) 0f else lag, rect.top + if (vertical) lag else 0f)
            val reach = Offset(min(rect.width, rect.height * 2.2f), rect.height)
            drawRect(Brush.linearGradient(0f to look.sheen, 0.45f to Color.Transparent, start = start, end = start + reach), rect.topLeft, rect.size)
        }
    }

    /** The one rim: a band just inside the edge, lit by the light from the upper left and its mirror (liquid-dom). */
    fun DrawScope.drawGlassRim(rect: Rect, radius: Float, look: GlassLook) {
        val p = outline(rect, radius)
        val brush = rimBrush?.takeIf { rimColor == look.rim } ?: rimBrush(rect, min(radius, min(rect.width, rect.height) / 2f), look.rim).also {
            rimBrush = it
            rimColor = look.rim
        }
        clipPath(p) { drawPath(p, brush, style = Stroke(GlassOptics.RIM.toPx() * 2f)) }
    }

    /** Motion-only chromatic aberration; draws nothing at rest. */
    fun DrawScope.drawAberration(rect: Rect, radius: Float, look: GlassLook, energy: Float, vertical: Boolean, dir: Float) {
        if (energy < 0.02f) return
        val p = outline(rect, radius)
        val split = energy * GlassOptics.SPLIT.toPx()
        val trail = energy * GlassOptics.TRAIL.toPx()
        val band = min(GlassOptics.ABERRATION_BAND.toPx(), (if (vertical) rect.height else rect.width) / 2f)
        val stroke = Stroke(GlassOptics.ABERRATION_STROKE.toPx())
        val lo = if (vertical) rect.top else rect.left
        val hi = if (vertical) rect.bottom else rect.right
        fun along(a: Float, b: Float, from: Color, to: Color) =
            if (vertical) Brush.verticalGradient(listOf(from, to), startY = a, endY = b) else Brush.horizontalGradient(listOf(from, to), startX = a, endX = b)
        val lead = along(lo, lo + band, GlassOptics.FRINGE_A, Color.Transparent)
        val tail = along(hi - band, hi, Color.Transparent, GlassOptics.FRINGE_B)
        val ghost = if (dir > 0f) along(lo, lo + band, look.ghost, Color.Transparent) else along(hi - band, hi, Color.Transparent, look.ghost)
        fun shift(d: Float) = if (vertical) Offset(0f, d) else Offset(d, 0f)
        val q = GlassOptics.ABERRATION_SCALE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && layer.renderEffect == null) {
            val b = GlassOptics.ABERRATION_BLUR.toPx() * q
            layer.renderEffect = BlurEffect(b, b, TileMode.Decal)
        }
        // Recorded at the piece's size plus a margin: a blur renders only inside its layer, so the glow is not cut flat.
        val m = GlassOptics.TRAIL.toPx() + GlassOptics.SPLIT.toPx() + GlassOptics.ABERRATION_BLUR.toPx() * 3
        layer.record(size = IntSize(((rect.width + 2 * m) * q).toInt() + 1, ((rect.height + 2 * m) * q).toInt() + 1)) {
            drawContext.transform.scale(q, q, Offset.Zero)
            translate(m - rect.left, m - rect.top) {
                // RGB split: cyan and pink edges pulled apart along the motion.
                translate(shift(-split * dir).x, shift(-split * dir).y) { drawPath(p, lead, alpha = 0.55f * energy, style = stroke) }
                translate(shift(split * dir).x, shift(split * dir).y) { drawPath(p, tail, alpha = 0.50f * energy, style = stroke) }
                // Refraction trail: a faint light smear behind the moving piece.
                translate(shift(-dir * trail).x, shift(-dir * trail).y) { drawPath(p, ghost, alpha = 0.35f * energy, style = stroke) }
            }
        }
        translate(rect.left - m, rect.top - m) { scale(1f / q, 1f / q, Offset.Zero) { drawLayer(layer) } }
    }
}

@Composable
fun rememberGlassPainter(): GlassPainter {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassPainter(layer) }
}

/** Rim colour around the outline: peak at the upper-left / lower-right corners, half on straight edges, 0 elsewhere. */
private fun rimBrush(rect: Rect, r: Float, peak: Color): Brush {
    val c = rect.center
    val edge = peak.copy(alpha = peak.alpha * 0.5f)
    val off = peak.copy(alpha = 0f)
    val k = r * (1f - 0.70710677f) // the 45° point of a corner arc, from its corner
    fun at(x: Float, y: Float): Float {
        val a = atan2(y - c.y, x - c.x) / (2f * PI.toFloat())
        return if (a < 0f) a + 1f else a
    }
    val stops = listOf(
        at(rect.right, rect.bottom - r) to edge, at(rect.right - k, rect.bottom - k) to peak, at(rect.right - r, rect.bottom) to edge,
        at(rect.left + r, rect.bottom) to edge, at(rect.left + k, rect.bottom - k) to off, at(rect.left, rect.bottom - r) to edge,
        at(rect.left, rect.top + r) to edge, at(rect.left + k, rect.top + k) to peak, at(rect.left + r, rect.top) to edge,
        at(rect.right - r, rect.top) to edge, at(rect.right - k, rect.top + k) to off, at(rect.right, rect.top + r) to edge,
    ).sortedBy { it.first }
    return Brush.sweepGradient(*(listOf(0f to edge) + stops + listOf(1f to edge)).toTypedArray(), center = c)
}

// ---- the glass surface ----------------------------------------------------------------------------------------------

/**
 * A liquid-glass piece hosting [content]: frosted body over the page, one rim, a single-side highlight, a soft low
 * shadow; reacts to presses inside it and to page motion with the motion-only aberration. [tint] colours the glass
 * (unspecified = neutral frosted white). [squish] makes a button-sized piece give a little under the finger.
 * [interactionSource]: presses of a component that handles its own clicks (they also get the soft press light).
 */
@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod") // the one glass host; tiers, motion, press, edges
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    radius: Dp = YoyoTheme.radius.large,
    tint: Color = Color.Unspecified,
    shadow: Boolean = true,
    squish: Boolean = false,
    interactionSource: InteractionSource? = null,
    contentColor: Color = LocalContentColor.current,
    glass: GlassToken? = null,
    squishScale: Float = GlassOptics.SQUISH,
    capsuleEdge: Boolean = false,
    /** Read while drawing: > 1 deepens and widens the shadow (a lifted, dragged piece). */
    shadowScale: () -> Float = { 1f },
    content: @Composable BoxScope.() -> Unit,
) {
    val look = rememberGlassLook()
    val scope = rememberCoroutineScope()
    // W9-01a: with a glass token the body is the tiered liquid glass (LENS / BLUR / FAKE) sampling the page backdrop.
    val context = LocalContext.current
    val device = remember { LiquidGlassTier.device(context) }
    val backdrop = LocalLiquidGlassBackdrop.current
    val lens = remember { LiquidGlassPainter() }
    // W9-01b: per-screen glass budget (≤ 12 containers, of which ≤ 6 at the full refraction tier).
    val budget = LocalGlassBudget.current
    val slot = remember { Any() }
    if (glass != null && budget != null) {
        DisposableEffect(budget, slot) {
            budget.register(slot)
            onDispose { budget.unregister(slot) }
        }
    }
    val surfaceTint = YoyoTheme.colors.surface
    var anchor by remember { mutableStateOf(Offset.Zero) }
    val pageFrame = LocalPageFrame.current
    val press = remember(scope) { GlassPress(scope) }
    val page = LocalGlassMotion.current
    val painter = rememberGlassPainter()
    val motionOn = YoyoTheme.motion.short > 0
    if (interactionSource != null) {
        LaunchedEffect(interactionSource) {
            interactionSource.interactions.collect { i ->
                when (i) {
                    is PressInteraction.Press -> press.press(i.pressPosition)
                    is PressInteraction.Release, is PressInteraction.Cancel -> press.release()
                }
            }
        }
    }
    val fill = if (tint.isSpecified) tint else look.neutral
    Box(
        modifier
            .then(if (squish) Modifier.graphicsLayer { val s = 1f - squishScale * press.energy.value; scaleX = s; scaleY = s } else Modifier)
            // The position with the page's slide taken out: a page transition does not redraw its glass every frame.
            .then(if (glass != null) Modifier.onGloballyPositioned { anchor = pageFrame?.rest(it) ?: it.positionInRoot() } else Modifier)
            .drawWithContent {
                val rect = size.toRect()
                val r = radius.toPx()
                val pe = if (motionOn) press.energy.value else 0f
                val me = page?.value ?: 0f
                val byPress = pe >= me
                val e = max(pe, me)
                val vertical = if (byPress || page == null) false else page.vertical
                val dir = if (byPress || page == null) 1f else page.dir
                with(painter) {
                    val path = outline(rect, r)
                    val lifted = shadowScale()
                    drawGlassBody(
                        rect, r, fill, look, e, vertical, dir,
                        shadowBlur = if (shadow) GlassOptics.SHADOW_BLUR.toPx() * lifted else 0f,
                        shadowDy = GlassOptics.SHADOW_DY.toPx() * lifted,
                        body = glass == null,
                        shadowAlphaScale = lifted,
                    )
                    if (glass != null) {
                        var level = resolveGlassLevel(device, enabled = true, live = true, switchOn = GlassSwitch.effective)
                        // W9-01b: glass lower than 48 dp is the simplified tier (blur + bezel, no edge refraction).
                        if (level == GlassLevel.LENS && rect.height < GlassOptics.SIMPLIFIED_BELOW.toPx()) level = GlassLevel.BLUR
                        if (budget != null) level = budget.limit(slot, level)
                        val bitmap = sampleBackdrop(backdrop, level, glass.blurRadius.toPx())
                        val offset = anchor - (backdrop?.sourceOrigin ?: Offset.Zero)
                        val rr = min(r, min(rect.width, rect.height) / 2f)
                        with(lens) { drawLiquidGlassBody(path, rect, rr, level, bitmap, glass, surfaceTint, offset, e, look.dark) }
                        // An emphasis colour (highlight / warning / danger card) stays readable on top of the glass.
                        if (tint.isSpecified) clipPath(path) { drawRect(tint, rect.topLeft, rect.size) }
                    }
                    clipPath(path) {
                        this@drawWithContent.drawContent()
                        val glow = press.energy.value
                        if (interactionSource != null && glow > 0.01f) drawPressLight(press.point, look, glow)
                    }
                    // One edge only: the W9-01a bezel replaces the rim when the tiered glass is on (no double edge).
                    when {
                        // W9-01c capsules: the 1 px inner highlight edge, moving down a little while pressed.
                        capsuleEdge -> drawCapsuleEdge(rect, look.dark, press.energy.value)
                        glass != null -> drawGlassBezel(path, rect, surfaceTint, max(1f, glass.bezelWidth.toPx()))
                        else -> drawGlassRim(rect, r, look)
                    }
                    drawAberration(rect, r, look, e, vertical, dir)
                }
            },
        propagateMinConstraints = true,
    ) {
        CompositionLocalProvider(LocalGlassPress provides press, LocalContentColor provides contentColor) { content() }
    }
}

/**
 * A piece that is part of its card at rest (draws nothing of its own) and becomes a glass piece while it is dragged
 * ([active]): opaque enough to cover what the drag reveals, with the aberration following the drag ([offset]).
 */
@Composable
fun GlassDragPiece(active: () -> Boolean, offset: () -> Float, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val look = rememberGlassLook()
    val painter = rememberGlassPainter()
    val motion = rememberGlassMotion()
    val base = YoyoTheme.colors.surface.copy(alpha = DRAG_BASE)
    val radius = GlassCapsule // W9-01b: rows are capsules, so is a dragged row
    TrackGlassMotion(motion, kickPx = DRAG_KICK_PX, vertical = false, value = offset)
    Box(
        modifier.drawWithContent {
            if (!active()) {
                drawContent()
                return@drawWithContent
            }
            val rect = size.toRect()
            val r = radius.toPx()
            with(painter) {
                drawGlassBody(rect, r, base, look, motion.value, false, motion.dir)
                clipPath(outline(rect, r)) { this@drawWithContent.drawContent() }
                drawGlassRim(rect, r, look)
                drawAberration(rect, r, look, motion.value, false, motion.dir)
            }
        },
        propagateMinConstraints = true,
    ) { content() }
}

private const val DRAG_BASE = 0.96f
private const val DRAG_KICK_PX = 24f

private fun DrawScope.drawPressLight(point: Offset, look: GlassLook, amount: Float) {
    val at = if (point.isSpecified) point else center
    drawRect(
        Brush.radialGradient(listOf(look.pressLight.copy(alpha = look.pressLight.alpha * amount), Color.Transparent), center = at, radius = max(size.width, size.height) * 0.65f),
    )
}

// ---- press indication -----------------------------------------------------------------------------------------------

/**
 * The app-wide press feedback (instead of the grey ripple): a soft light at the touch point, and the enclosing glass
 * surface reacts (aberration while pressed). Keyboard focus shows the same light, steady.
 */
data class GlassIndication(val dark: Boolean) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = GlassIndicationNode(interactionSource, GlassLook(dark))
}

private class GlassIndicationNode(private val source: InteractionSource, private val look: GlassLook) :
    Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private val light = Animatable(0f)
    private var point = Offset.Unspecified
    private var focused = false
    private var pressed: GlassPress? = null

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect { i ->
                when (i) {
                    is PressInteraction.Press -> {
                        point = i.pressPosition
                        pressed = currentValueOf(LocalGlassPress)?.also { it.press() }
                        launch { light.animateTo(1f, tween(GlassOptics.PRESS_IN_MS)) }
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        pressed?.release()
                        pressed = null
                        launch { light.animateTo(if (focused) FOCUS_LIGHT else 0f, tween(GlassOptics.FADE_MS)) }
                    }
                    is FocusInteraction.Focus -> { focused = true; point = Offset.Unspecified; launch { light.animateTo(FOCUS_LIGHT, tween(GlassOptics.FADE_MS)) } }
                    is FocusInteraction.Unfocus -> { focused = false; launch { light.animateTo(0f, tween(GlassOptics.FADE_MS)) } }
                }
            }
        }
    }

    override fun onDetach() {
        pressed?.release()
        pressed = null
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val a = light.value
        if (a > 0.01f) drawPressLight(point, look, a)
    }
}

private const val FOCUS_LIGHT = 0.6f

// ---- ambient page backdrop ------------------------------------------------------------------------------------------

/**
 * The page behind the glass: the background colour with a few very soft, large colour fields, fixed to the window,
 * so the frosted glass has something to let through (on a flat colour, translucent glass reads as a plain panel).
 */
fun Modifier.glassAmbient(background: Color, dark: Boolean): Modifier = drawWithCache {
    val w = size.width
    val h = size.height
    val fields = if (dark) {
        listOf(Triple(Offset(0f, h * 0.08f), Color(0xFF173A31), 0.85f), Triple(Offset(w, h * 0.48f), Color(0xFF221F38), 0.9f), Triple(Offset(w * 0.1f, h), Color(0xFF15302A), 0.8f))
    } else {
        listOf(Triple(Offset(0f, h * 0.08f), Color(0xFFDDF0E8), 0.85f), Triple(Offset(w, h * 0.48f), Color(0xFFE9E4F6), 0.9f), Triple(Offset(w * 0.1f, h), Color(0xFFFBE7DA), 0.8f))
    }
    val brushes = fields.map { (at, color, reach) -> Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center = at, radius = w * reach + 1f) }
    onDrawBehind {
        drawRect(background)
        brushes.forEach { drawRect(it) }
    }
}
