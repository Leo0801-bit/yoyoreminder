package com.yoyo.reminder.core.ui.component

import android.graphics.Paint
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yoyo.reminder.core.ui.glass.GlassLevel
import com.yoyo.reminder.core.ui.glass.GlassSwitch
import com.yoyo.reminder.core.ui.glass.GlassTokens
import com.yoyo.reminder.core.ui.glass.LiquidGlassPainter
import com.yoyo.reminder.core.ui.glass.LiquidGlassTier
import com.yoyo.reminder.core.ui.glass.drawGlassBezel
import com.yoyo.reminder.core.ui.glass.liquidGlassRenderEffect
import com.yoyo.reminder.core.ui.glass.resolveGlassLevel
import com.yoyo.reminder.core.ui.theme.CapsuleToken
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Space a screen leaves at its bottom so its last item can scroll clear of the floating tab bar
 * (zero where no bar floats over it).
 */
val LocalBottomBarInset = staticCompositionLocalOf { 0.dp }

/** Height the floating bar and its margin take above the content's bottom edge. */
val LiquidGlassBarReserve: Dp = LiquidGlass.BAR_HEIGHT + LiquidGlass.BOTTOM_MARGIN + LiquidGlass.CLEARANCE

/**
 * The page content recorded once per frame into a [GraphicsLayer] so the bar can blur what lies behind it.
 * The bar only redraws its own small window of the layer, so the blur never runs over the whole screen.
 */
@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var sourceOffset by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberGlassBackdrop(): GlassBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

/** Marks the content the glass bar shows through. It draws normally; it is also kept as a layer for the bar. */
fun Modifier.glassBackdropSource(backdrop: GlassBackdrop): Modifier = this
    .onGloballyPositioned { backdrop.sourceOffset = it.positionInRoot() }
    .drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

data class GlassTab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

/**
 * "Liquid glass" bottom navigation, tuned against the reference recordings in D:\claude (values measured from their
 * pixels, see docs/liquid-glass-nav/SPEC.md): a thin cool-white frosted capsule floating on a soft shadow; the selected
 * tab rests on a neutral grey pill. Pressing / dragging lifts the pill into a soap-bubble magnifier that rises a little,
 * follows the finger, magnifies what is under it, carries a diagonal highlight and a diffuse low-saturation rainbow rim,
 * stretches with speed and settles back into the pill with a small squash.
 *
 * Cost control: lens geometry is read only in the draw phase of its own layer (no recomposition per frame; only the lit
 * tab index recomposes a few times per gesture). The capsule (blur, shadow) sits in another layer and is not redrawn
 * while the lens moves. Blur needs Android 12+; soft painted shadows need Android 9+; older systems fall back.
 */
@Composable
fun LiquidGlassBar(
    tabs: List<GlassTab>,
    selected: Int,
    onSelect: (Int) -> Unit,
    actionIcon: ImageVector,
    actionLabel: String,
    onAction: () -> Unit,
    backdrop: GlassBackdrop?,
    modifier: Modifier = Modifier,
) {
    require(tabs.size % 2 == 0) { "the action sits in the middle of an even number of tabs" }
    val half = tabs.size / 2
    LiquidGlassTrack(
        count = tabs.size,
        selected = selected,
        onSelect = onSelect,
        backdrop = backdrop,
        modifier = modifier,
        gapSlot = half,
        pillWidth = LiquidGlass.PILL_WIDTH,
        gap = { m -> ActionPill(actionIcon, actionLabel, onAction, m) },
    ) { i, lit, m -> TabItem(tabs[i], lit = lit, selected = i == selected, m) { onSelect(i) } }
}

/**
 * The same liquid-glass dock as the bottom navigation, for choosing one of a few text options inside a page (date mode,
 * alert mode, theme …): the same capsule, resting pill, lifting soap-bubble lens, drag-to-slide, magnification, sheen,
 * motion-only aberration and settle squash. Only the pill width follows the option width.
 */
@Composable
fun <T> LiquidGlassSegmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val currentOptions by rememberUpdatedState(options)
    LiquidGlassTrack(
        count = options.size,
        selected = index,
        onSelect = { currentOptions.getOrNull(it)?.let { o -> onSelect(o.first) } },
        backdrop = null,
        modifier = modifier.selectableGroup(),
    ) { i, lit, m -> SegmentItem(options[i].second, lit = lit, selected = i == index, m) { onSelect(options[i].first) } }
}

/**
 * The engine shared by [LiquidGlassBar] and [LiquidGlassSegmented]: a glass capsule split into equal slots, one of which
 * ([gapSlot]) may hold a non-selectable control, with the lens that lifts, follows a drag and settles on the chosen item.
 * [pillWidth] null → the resting pill fills its slot (less a small inset).
 */
@Composable
private fun LiquidGlassTrack(
    count: Int,
    selected: Int,
    onSelect: (Int) -> Unit,
    backdrop: GlassBackdrop?,
    modifier: Modifier,
    gapSlot: Int = -1,
    pillWidth: Dp? = null,
    gap: @Composable (Modifier) -> Unit = {},
    item: @Composable (index: Int, lit: Boolean, modifier: Modifier) -> Unit,
) {
    val c = YoyoTheme.colors
    // W9-01d: the drag motion (pick up / follow / settle) shared with the timetable course drag.
    val dragSpring = YoyoTheme.motion.dragSpring
    val reduceMotion = YoyoTheme.motion.long == 0
    val density = LocalDensity.current
    val hasGap = gapSlot in 0..count
    val slots = count + if (hasGap) 1 else 0
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentSelected by rememberUpdatedState(selected)

    // Outer box leaves room for the lens to rise above the capsule and for the capsule's shadow.
    Box(modifier.fillMaxWidth().height(LiquidGlass.BAR_HEIGHT + LiquidGlass.LENS_OVERFLOW * 2), contentAlignment = Alignment.Center) {
        GlassCapsule(backdrop, Modifier.fillMaxWidth().height(LiquidGlass.BAR_HEIGHT))

        BoxWithConstraints(Modifier.fillMaxWidth().height(LiquidGlass.BAR_HEIGHT)) {
            val slotPx = constraints.maxWidth.toFloat() / slots
            val slotDp = maxWidth / slots
            fun slotOfTab(i: Int) = if (!hasGap || i < gapSlot) i else i + 1
            fun tabOfSlot(s: Int) = if (!hasGap || s < gapSlot) s else s - 1
            fun centerOf(i: Int) = (slotOfTab(i) + 0.5f) * slotPx
            fun nearestTab(x: Float): Int = (0 until count).minBy { abs(centerOf(it) - x) }
            // Resting pill and lifted bubble widths: the bar's fixed 76 / 96 dp, or the option slot (bubble 20 dp wider).
            val restWPx = pillWidth?.let { with(density) { it.toPx() } } ?: (slotPx - with(density) { SEGMENT_PILL_INSET.toPx() } * 2)
            val liftWPx = restWPx + with(density) { (LiquidGlass.BUBBLE_WIDTH - LiquidGlass.PILL_WIDTH).toPx() }

            val lensX = remember { Animatable(centerOf(selected)) }
            val lift = remember { Animatable(0f) }
            var dragging by remember { mutableStateOf(false) }
            var settleTick by remember { mutableIntStateOf(0) }
            val scope = rememberCoroutineScope()
            val highlighted by remember { derivedStateOf { nearestTab(lensX.value) } }
            // Where the lens is going. It moves first; the page switch follows once it has arrived, because composing the
            // new page blocks the main thread for a moment and would freeze the lens at the start of its glide.
            var goal by remember { mutableIntStateOf(selected) }
            LaunchedEffect(selected) { goal = selected } // back press, deep links
            fun choose(tab: Int) {
                if (tab == goal && tab == currentSelected) { settleTick++; return }
                goal = tab
                scope.launch {
                    // Switch the page once the lens has (nearly) arrived, so any hitch lands on the settle, not the glide.
                    if (!reduceMotion) withTimeoutOrNull(NAV_MAX_DELAY_MS) { snapshotFlow { abs(lensX.value - centerOf(tab)) < slotPx * ARRIVED }.first { it } }
                    if (goal == tab && tab != currentSelected) currentOnSelect(tab)
                }
            }

            // Travel to the goal: lift into a bubble, glide, then sink back into the resting pill with a squash.
            LaunchedEffect(goal, slotPx, settleTick) {
                if (dragging) return@LaunchedEffect
                val target = centerOf(goal)
                if (reduceMotion) {
                    lensX.snapTo(target); lift.snapTo(0f); return@LaunchedEffect
                }
                if (abs(lensX.value - target) > 1f) {
                    coroutineScope {
                        val up = launch { lift.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = LIFT_STIFFNESS)) }
                        val move = launch { lensX.animateTo(target, spring(dampingRatio = 0.78f, stiffness = TRAVEL_STIFFNESS)) }
                        // Start sinking back while still gliding in, as the reference does: no pause at full size.
                        snapshotFlow { abs(lensX.value - target) < slotPx * SETTLE_AT }.first { it }
                        up.cancel()
                        lift.animateTo(0f, dragSpring.settle())
                        move.join()
                    }
                } else {
                    lift.animateTo(0f, dragSpring.settle())
                }
            }

            val look = remember(c.isDark, c.background) { BubbleLook(c.isDark, c.background) }
            val px = remember(density) { BubblePx(density.density) }
            val lensPath = remember { Path() }
            val shadowPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK } }
            // The capsule is the same frosted material as the bar: its own blurred window onto the page (Android 12+).
            val lensLayer = rememberGraphicsLayer()
            var rowOffset by remember { mutableStateOf(Offset.Zero) }
            // W9-01a D-001: with the glass switch off the indicator does not sample the page either (opaque frosted base).
            val lensBlur = backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && GlassSwitch.effective
            val lensBlurPx = with(density) { LiquidGlass.PILL_BLUR.toPx() }

            // Motion-only chromatic-aberration layer of the indicator, blurred as a whole so the colour is a soft glow
            // (no hard coloured lines). Not drawn at all at rest.
            val aberrationLayer = rememberGraphicsLayer()
            val softAberration = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

            Row(
                Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { rowOffset = it.positionInRoot() }
                    .pointerInput(slotPx, reduceMotion) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startSlot = (down.position.x / slotPx).toInt().coerceIn(0, slots - 1)
                            if (hasGap && startSlot == gapSlot) return@awaitEachGesture // the "+" pill handles its own clicks
                            var drag = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!drag && !reduceMotion && abs(change.position.x - down.position.x) > viewConfiguration.touchSlop) {
                                    drag = true
                                    dragging = true
                                    scope.launch { lift.animateTo(1f, dragSpring.lift()) }
                                }
                                if (drag) {
                                    change.consume()
                                    val x = change.position.x.coerceIn(slotPx * 0.5f, size.width - slotPx * 0.5f)
                                    // A stiff spring rather than a snap: the bubble glides to where the drag began and trails
                                    // the finger slightly, like a drop being pulled.
                                    scope.launch { lensX.animateTo(x, dragSpring.follow()) }
                                }
                                if (!change.pressed) break
                            }
                            if (drag) {
                                dragging = false
                                choose(nearestTab(lensX.value))
                            } else {
                                choose(tabOfSlot(startSlot))
                            }
                        }
                    }
                    // Own render layer: the per-frame bubble redraw re-records only this row, never the capsule and its blur.
                    .graphicsLayer()
                    .drawWithContent {
                        val p = lift.value.coerceIn(0f, 1.2f)
                        val clear = sqrt(p.coerceIn(0f, 1f)) // the glass clears quickly as it lifts
                        // Fixed-size indicator: 76 × 44 at rest; lifted 96 × 72, taller than the 60 dp bar so it overflows
                        // its top and bottom edges. Squash & stretch: faster travel stretches it and flattens it a little.
                        val stretch = (abs(lensX.velocity) / STRETCH_VELOCITY).coerceAtMost(MAX_STRETCH)
                        val w = (restWPx + (liftWPx - restWPx) * p) * (1f + stretch)
                        val h = (px.restH + (px.liftH - px.restH) * p) / (1f + stretch * 0.35f)
                        // Keep the capsule inside the bar's rounded ends: on the first / last tab it is wider than its slot,
                        // and poking past the bar's end made two outlines cross. (Top / bottom overflow is intended.)
                        val minCx = w / 2 + px.endInset
                        val maxCx = size.width - w / 2 - px.endInset
                        val cx = if (minCx < maxCx) lensX.value.coerceIn(minCx, maxCx) else size.width / 2
                        val cy = size.height / 2
                        val rect = Rect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
                        // One continuous pill, fully rounded at every size: no corner radius that lags behind the height.
                        val radius = CornerRadius(h / 2, h / 2)
                        val v = lensX.velocity
                        // Dispersion is driven by motion only: 0 at rest (clean glass), up to 1 while travelling fast.
                        val moving = (abs(v) / FRINGE_VELOCITY).coerceAtMost(1f)
                        val dir = if (v >= 0f) 1f else -1f
                        lensPath.reset()
                        lensPath.addRoundRect(RoundRect(rect, radius))
                        clipPath(lensPath, ClipOp.Difference) {
                            // A faint, wide drop shadow outside the capsule only (no heavy shadow, nothing inside the glass).
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                softShadow(shadowPaint, rect, h / 2, look.bubbleShadow, px.bubbleShadowBlur, px.bubbleShadowDy)
                            }
                            this@drawWithContent.drawContent()
                        }
                        // ---- Base glass capsule: ONE shape, everything inside is a fill (no inner strokes, no steps). ----
                        clipPath(lensPath) {
                            // Opaque frosted base — page colour plus the page behind, blurred. It hides the bar's own edge
                            // and shadow underneath, so where the capsule overflows the bar there is no visible boundary.
                            drawRect(look.base)
                            if (lensBlur) {
                                if (lensLayer.renderEffect == null) lensLayer.renderEffect = BlurEffect(lensBlurPx, lensBlurPx, TileMode.Clamp)
                                val shift = rowOffset + rect.topLeft - backdrop!!.sourceOffset
                                lensLayer.record(size = IntSize(rect.width.toInt() + 1, rect.height.toInt() + 1)) {
                                    translate(-shift.x, -shift.y) { drawLayer(backdrop.layer) }
                                }
                                translate(rect.left, rect.top) { drawLayer(lensLayer) }
                            }
                            drawRect(lerp(look.restFill, look.lensFill, clear))
                            // Refraction: what is under the capsule, magnified around its centre (only when lifted).
                            scale(1f + MAGNIFY * p, Offset(cx, cy)) { this@drawWithContent.drawContent() }
                            // Soft top highlight and, while lifted, a diagonal liquid sheen that slides a little against the
                            // motion (the light "lags" in the glass). Gradient fills only.
                            drawRect(look.topSheen, rect.topLeft, Size(rect.width, rect.height * 0.6f))
                            val lag = -dir * moving * px.sheenLag
                            drawRect(
                                Brush.linearGradient(
                                    0f to Color.Transparent, 0.2f to look.sheen, 0.38f to Color.Transparent,
                                    start = Offset(rect.left + lag, rect.top), end = Offset(rect.right + lag, rect.bottom),
                                ),
                                alpha = clear,
                            )
                            // Gentle brightening toward the lower edge (light gathering in the glass), also a fill.
                            drawRect(look.bottomGlow, Offset(rect.left, rect.top + rect.height * 0.55f), Size(rect.width, rect.height * 0.45f))
                        }
                        // A single, hairline-soft rim: one edge, bright on top, fading toward the bottom.
                        // W9-01c: the capsule edge (1 px inner highlight; moves down while the indicator is lifted).
                        drawCapsuleEdge(rect, look.dark, p)
                        // ---- Motion-only chromatic-aberration layer: left / right edges only, blurred into a glow. ----
                        if (moving > 0.02f) {
                            val split = moving * px.maxSplit
                            val left = Brush.horizontalGradient(0f to look.fringeA, 0.3f to Color.Transparent, 1f to Color.Transparent, startX = rect.left, endX = rect.right)
                            val right = Brush.horizontalGradient(0f to Color.Transparent, 0.7f to Color.Transparent, 1f to look.fringeB, startX = rect.left, endX = rect.right)
                            val ghost = Brush.horizontalGradient(
                                0f to (if (dir > 0f) look.ghost else Color.Transparent), 0.35f to Color.Transparent,
                                0.65f to Color.Transparent, 1f to (if (dir < 0f) look.ghost else Color.Transparent),
                                startX = rect.left, endX = rect.right,
                            )
                            if (softAberration && aberrationLayer.renderEffect == null) {
                                aberrationLayer.renderEffect = BlurEffect(px.aberrationBlur, px.aberrationBlur, TileMode.Decal)
                            }
                            // Recorded at the capsule's size plus a margin (not the bar's): a blur only renders inside its
                            // layer's bounds, so a bar-sized layer would cut the glow flat where the capsule overflows.
                            val m = px.trail + px.maxSplit + px.aberrationBlur * 3
                            aberrationLayer.record(size = IntSize((rect.width + 2 * m).toInt(), (rect.height + 2 * m).toInt())) {
                                translate(m - rect.left, m - rect.top) {
                                    // RGB split: cyan and pink edges pulled apart along the travel direction.
                                    translate(left = -split * dir) { drawRoundRect(left, rect.topLeft, rect.size, radius, style = Stroke(px.aberration), alpha = 0.55f * moving) }
                                    translate(left = split * dir) { drawRoundRect(right, rect.topLeft, rect.size, radius, style = Stroke(px.aberration), alpha = 0.50f * moving) }
                                    // Refraction trail: a faint light smear behind the moving capsule.
                                    translate(left = -dir * moving * px.trail) { drawRoundRect(ghost, rect.topLeft, rect.size, radius, style = Stroke(px.aberration), alpha = 0.35f * moving) }
                                }
                            }
                            translate(rect.left - m, rect.top - m) { drawLayer(aberrationLayer) }
                        }
                    },
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (i in 0 until count) {
                    if (hasGap && i == gapSlot) gap(Modifier.width(slotDp))
                    item(i, i == highlighted, Modifier.width(slotDp).fillMaxHeight())
                }
                if (hasGap && gapSlot == count) gap(Modifier.width(slotDp))
            }
        }
    }
}

/** Soft painted shadow of a rounded rect (hardware-accelerated from Android 9). The caller clips the shape out. */
private fun DrawScope.softShadow(paint: Paint, rect: Rect, radius: Float, color: Color, blur: Float, dy: Float) {
    paint.setShadowLayer(blur, 0f, dy, color.toArgb())
    drawIntoCanvas { it.nativeCanvas.drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, radius, radius, paint) }
}

/** Colours of capsule, pill and bubble; light values sampled from the reference screenshots. */
private class BubbleLook(val dark: Boolean, background: Color) {
    /** Opaque base under the capsule's blurred window (the page colour), so nothing of the bar shows through it. */
    val base = background
    /** Resting capsule veil: clean frosted white. */
    val restFill = if (dark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.62f)
    /** Lifted capsule veil: clearer, still frosted. */
    val lensFill = Color.White.copy(alpha = if (dark) 0.08f else 0.42f)
    /** Top highlight: a faint white gradient in the upper part. */
    val topSheen = Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.10f else 0.32f), Color.White.copy(alpha = 0f)))
    val bottomGlow = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = if (dark) 0.05f else 0.22f)))
    val sheen = Color.White.copy(alpha = if (dark) 0.20f else 0.50f)
    /** Chromatic-aberration tints (low saturation): pale cyan on one edge, pale pink on the other. */
    val fringeA = Color(0xFF8FE3FF)
    val fringeB = Color(0xFFFFA8D8)
    val ghost = Color.White.copy(alpha = if (dark) 0.35f else 0.9f)
    val rim = Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.35f else 0.85f), Color.White.copy(alpha = if (dark) 0.05f else 0.15f)))
    val bubbleShadow = Color.Black.copy(alpha = if (dark) 0.22f else 0.08f)
}

/** Bubble geometry in pixels, computed once per density. */
private class BubblePx(d: Float) {
    val restH = LiquidGlass.PILL_HEIGHT.value * d
    val liftH = LiquidGlass.BUBBLE_HEIGHT.value * d
    val radius = LiquidGlass.PILL_RADIUS.value * d
    val rim = 0.75.dp.value * d
    val endInset = 3.dp.value * d
    val sheenLag = 6.dp.value * d
    /** RGB split: how far the cyan / pink edges part at full speed; stroke width; blur that softens them into a glow. */
    val maxSplit = 3.dp.value * d
    val aberration = 3.dp.value * d
    val aberrationBlur = 3.dp.value * d
    /** Refraction trail behind the moving capsule at full speed. */
    val trail = 8.dp.value * d
    val bubbleShadowBlur = 12.dp.value * d
    val bubbleShadowDy = 4.dp.value * d
}

/**
 * The bar itself, at rest: clean liquid glass in the same material as the indicator — a light veil over a real backdrop
 * blur (the page shows through as soft shapes), a faint top highlight, a colourless brighter inner edge, one specular
 * top rim and a soft floating shadow painted outside the shape only. No colour fringes at rest.
 */
@Composable
private fun GlassCapsule(backdrop: GlassBackdrop?, modifier: Modifier) {
    val c = YoyoTheme.colors
    val density = LocalDensity.current
    val shape = RoundedCornerShape(LiquidGlass.BAR_RADIUS)
    val barRadiusPx = with(density) { LiquidGlass.BAR_RADIUS.toPx() }
    val blurPx = with(density) { LiquidGlass.BLUR.toPx() }
    val barLayer = rememberGraphicsLayer()
    var barOffset by remember { mutableStateOf(Offset.Zero) }
    val canBlur = backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val softShadows = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
    val veil = if (c.isDark) c.surface.copy(alpha = if (canBlur) LiquidGlass.TINT_BLURRED_DARK else LiquidGlass.TINT_OPAQUE)
    else Color(0xFFFCFBFF).copy(alpha = if (canBlur) LiquidGlass.TINT_BLURRED else LiquidGlass.TINT_OPAQUE)
    val topSheen = Brush.verticalGradient(0f to Color.White.copy(alpha = if (c.isDark) 0.08f else LiquidGlass.TOP_HIGHLIGHT), 0.5f to Color.White.copy(alpha = 0f))
    val edgeGlow = Brush.verticalGradient(listOf(Color.White.copy(alpha = if (c.isDark) 0.10f else 0.45f), Color.White.copy(alpha = if (c.isDark) 0.04f else 0.20f)))
    val topRim = Brush.verticalGradient(0f to Color.White.copy(alpha = if (c.isDark) 0.30f else 0.85f), 0.6f to Color.White.copy(alpha = 0.08f))
    val ambient = Color.Black.copy(alpha = if (c.isDark) 0.30f else 0.05f)
    val drop = Color.Black.copy(alpha = if (c.isDark) 0.40f else LiquidGlass.SHADOW_ALPHA)
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK } }
    val path = remember { Path() }
    val rimPx = with(density) { 1.dp.toPx() }
    val glowPx = with(density) { 6.dp.toPx() }
    val ambientBlur = with(density) { LiquidGlass.SHADOW_AMBIENT_BLUR.toPx() }
    val dropBlur = with(density) { LiquidGlass.SHADOW_DROP_BLUR.toPx() }
    val dropDy = with(density) { LiquidGlass.SHADOW_DROP_DY.toPx() }
    // W9-01a: the navigation island is GlassTokens.Large. LENS → the AGSL lens chained after the live blur; switch off
    // (or a FAKE / NONE device) → the cheap tier, no backdrop sampling at all; BLUR → the blur as before.
    val context = LocalContext.current
    val device = remember { LiquidGlassTier.device(context) }
    val level = resolveGlassLevel(device, enabled = true, live = true, switchOn = GlassSwitch.effective)
    val token = GlassTokens.Large
    val sampling = canBlur && (level == GlassLevel.LENS || level == GlassLevel.BLUR)
    val fake = remember { LiquidGlassPainter() }
    val effectKey = remember { arrayOfNulls<Any>(2) }
    val bezelPx = with(density) { token.bezelWidth.toPx() }

    Box(
        modifier
            .then(if (softShadows) Modifier else Modifier.shadow(12.dp, shape, clip = false, ambientColor = ambient, spotColor = drop))
            .drawBehind {
                if (!softShadows) return@drawBehind
                val r = barRadiusPx
                path.reset(); path.addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(r, r)))
                clipPath(path, ClipOp.Difference) {
                    softShadow(paint, Rect(Offset.Zero, size), r, ambient, ambientBlur, 0f)
                    softShadow(paint, Rect(Offset.Zero, size), r, drop, dropBlur, dropDy)
                }
            }
            .onGloballyPositioned { barOffset = it.positionInRoot() }
            .clip(shape)
            .drawBehind {
                val r = barRadiusPx
                val rect = Rect(Offset.Zero, size)
                path.reset(); path.addRoundRect(RoundRect(rect, CornerRadius(r, r)))
                if (sampling) {
                    val shift = barOffset - backdrop!!.sourceOffset
                    val key = level to size
                    if (effectKey[0] != key) {
                        barLayer.renderEffect = if (level == GlassLevel.LENS) {
                            liquidGlassRenderEffect(size, r, token, density.density, c.surface, c.isDark, blurPx) ?: BlurEffect(blurPx, blurPx, TileMode.Clamp)
                        } else {
                            BlurEffect(blurPx, blurPx, TileMode.Clamp)
                        }
                        effectKey[0] = key
                    }
                    barLayer.record { translate(-shift.x, -shift.y) { drawLayer(backdrop.layer) } }
                    drawLayer(barLayer)
                    drawRect(veil)
                    drawRect(topSheen)
                } else {
                    with(fake) { drawLiquidGlassBody(path, rect, r, GlassLevel.FAKE, null, token, c.surface, Offset.Zero, 0f, c.isDark) }
                }
                // One edge, shared by all tiers: the W9-01a bezel (bright upper-left, dark lower-right).
                drawGlassBezel(path, rect, c.surface, bezelPx)
            },
    )
}

@Composable
private fun ActionPill(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier) {
    val c = YoyoTheme.colors
    Box(modifier, contentAlignment = Alignment.Center) {
        // Coloured liquid glass like every filled button (Glass.kt). No shadow: drawn again magnified under the
        // indicator it would double the pill's edge.
        GlassSurface(
            Modifier.fillMaxWidth(ACTION_WIDTH_FRACTION).height(LiquidGlass.ACTION_HEIGHT),
            radius = GlassCapsule, tint = c.primary.copy(alpha = ACTION_TINT), shadow = false, squish = true, contentColor = c.onPrimary,
        ) {
            Box(Modifier.clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = c.onPrimary, modifier = Modifier.size(LiquidGlass.ACTION_ICON))
            }
        }
    }
}

@Composable
private fun TabItem(tab: GlassTab, lit: Boolean, selected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val c = YoyoTheme.colors
    val color by animateColorAsState(if (lit) c.primary else c.textPrimary, tween(YoyoTheme.motion.short), label = "tab")
    Column(
        // Taps and drags are handled by the bar; semantics keep each tab reachable for TalkBack.
        modifier.semantics(mergeDescendants = true) {
            role = Role.Tab
            this.selected = selected
            onClick(tab.label) { onSelect(); true }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(if (lit) tab.selectedIcon else tab.icon, contentDescription = null, tint = color, modifier = Modifier.size(LiquidGlass.ICON))
        Text(tab.label, color = color, style = YoyoTheme.type.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
    }
}

/** One option of [LiquidGlassSegmented]: text only, lit like a tab while the lens is over it. */
@Composable
private fun SegmentItem(label: String, lit: Boolean, selected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val c = YoyoTheme.colors
    val color by animateColorAsState(if (lit) c.primary else c.textPrimary, tween(YoyoTheme.motion.short), label = "segment")
    Box(
        // Taps and drags are handled by the track; semantics keep each option reachable for TalkBack.
        modifier.semantics(mergeDescendants = true) {
            role = Role.RadioButton
            this.selected = selected
            onClick(label) { onSelect(); true }
        },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = color, style = YoyoTheme.type.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

/** Geometry of the bar, kept together so the shell and screens agree on how much room it takes. */
object LiquidGlass {
    // Bar
    val BAR_HEIGHT = 60.dp
    val BAR_RADIUS = 30.dp
    /** Gap between the bar and the bottom of the content area. */
    val BOTTOM_MARGIN = 12.dp
    val CLEARANCE = 12.dp
    /** Room around the bar for the rising bubble. */
    val LENS_OVERFLOW = 10.dp
    val BLUR = 24.dp
    const val TINT_BLURRED = 0.50f
    const val TINT_BLURRED_DARK = 0.50f
    const val TINT_OPAQUE = 0.94f
    const val TOP_HIGHLIGHT = 0.14f
    val SHADOW_DROP_BLUR = 28.dp
    val SHADOW_DROP_DY = 10.dp
    const val SHADOW_ALPHA = 0.10f
    val SHADOW_AMBIENT_BLUR = 8.dp
    // Selected capsule (fixed size, not slot-wide). A 360 dp bar has 72 dp slots, so 74 stays clear of the "+".
    val PILL_WIDTH = 76.dp
    /** W9-01c: the Large capsule (44 dp), radius = height / 2. */
    val PILL_HEIGHT = CapsuleToken().large
    val PILL_RADIUS = PILL_HEIGHT / 2
    val PILL_BLUR = 18.dp
    // Lifted bubble (press / drag / switch).
    val BUBBLE_WIDTH = 96.dp
    /** Taller than the 60 dp bar: the moving indicator overflows its top and bottom by 6 dp. */
    val BUBBLE_HEIGHT = 72.dp
    // "+" action pill and icons.
    val ACTION_HEIGHT = 40.dp
    val ACTION_ICON = 24.dp
    val ICON = 24.dp
}


/** Gap between a segment pill and its slot edges. */
private val SEGMENT_PILL_INSET = 3.dp
private const val ACTION_TINT = 0.94f
private const val ACTION_WIDTH_FRACTION = 0.84f
private const val MAGNIFY = 0.10f
private const val STRETCH_VELOCITY = 9000f
private const val MAX_STRETCH = 0.18f
private const val FRINGE_VELOCITY = 3000f
private const val LIFT_STIFFNESS = 900f
private const val TRAVEL_STIFFNESS = 420f
/** Under-damped but mild: one light squash on landing, no wobble. */
private const val NAV_MAX_DELAY_MS = 300L
/** Fractions of a tab width: when the lens counts as arrived (page switch) and when it starts to settle. */
private const val ARRIVED = 0.15f
private const val SETTLE_AT = 0.25f
