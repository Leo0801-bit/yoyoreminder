package com.yoyo.reminder.core.ui.glass

import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private class GlassShaderBrush(private val s: Shader) : ShaderBrush() {
    override fun createShader(size: Size): Shader = s
}

/**
 * Per-container drawing state. The RuntimeShader is built once and only its uniforms change while the container
 * moves (§5.5 rebuilt it whenever the offset changed — one shader compile per container per scroll frame).
 */
class LiquidGlassPainter {
    private var shader: Any? = null
    private var brush: ShaderBrush? = null
    private var inputFor: ImageBitmap? = null

    /** Draws the glass body (LENS / BLUR / FAKE) inside [outline]; [rect] is the body's box in local coordinates. */
    @Suppress("LongParameterList") // one drawing primitive shared by every glass surface
    fun DrawScope.drawLiquidGlassBody(
        outline: Path,
        rect: Rect,
        radiusPx: Float,
        level: GlassLevel,
        bitmap: ImageBitmap?,
        token: GlassToken,
        tint: Color,
        offset: Offset,
        motion: Float,
        dark: Boolean,
    ) {
        val m = motion.coerceIn(0f, 1f)
        clipPath(outline) {
            if (level == GlassLevel.LENS && bitmap != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val rs =
                    (shader as? RuntimeShader) ?: RuntimeShader(AGSL_LIQUID_GLASS).also {
                        shader = it
                        brush = GlassShaderBrush(it)
                    }
                if (inputFor !== bitmap) {
                    val input = BitmapShader(bitmap.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    rs.setInputShader("uBackdrop", input)
                    inputFor = bitmap
                }
                val mul = 1f + (token.motionScale - 1f) * m
                rs.setFloatUniform("uSize", rect.width, rect.height)
                rs.setFloatUniform("uBackdropOffset", offset.x + rect.left, offset.y + rect.top)
                rs.setFloatUniform("uCornerRadius", radiusPx)
                rs.setFloatUniform("uBand", token.refractionBand.toPx())
                rs.setFloatUniform("uRefraction", token.refraction.toPx() * mul)
                rs.setFloatUniform("uSpecular", if (dark) GlassTokens.DARK_SPECULAR else token.specular)
                rs.setFloatUniform("uChroma", (token.chroma * mul).coerceAtMost(GlassTokens.MAX_CHROMA))
                rs.setFloatUniform("uMotion", m)
                rs.setFloatUniform("uTint", tint.red, tint.green, tint.blue, token.tintAlpha)
                // The shader works in the body's own coordinates.
                drawContext.transform.translate(rect.left, rect.top)
                drawRect(brush!!, Offset.Zero, rect.size)
                drawContext.transform.translate(-rect.left, -rect.top)
            } else if (level == GlassLevel.BLUR && bitmap != null) {
                val src = IntOffset((offset.x + rect.left).roundToInt(), (offset.y + rect.top).roundToInt())
                val x0 = src.x.coerceIn(0, bitmap.width)
                val y0 = src.y.coerceIn(0, bitmap.height)
                val w = min(bitmap.width - x0, (rect.width.roundToInt() - (x0 - src.x)).coerceAtLeast(0))
                val h = min(bitmap.height - y0, (rect.height.roundToInt() - (y0 - src.y)).coerceAtLeast(0))
                if (w > 0 && h > 0) {
                    drawImage(
                        bitmap,
                        srcOffset = IntOffset(x0, y0),
                        srcSize = IntSize(w, h),
                        dstOffset =
                            IntOffset(
                                (rect.left + x0 - src.x).roundToInt(),
                                (rect.top + y0 - src.y).roundToInt(),
                            ),
                        dstSize = IntSize(w, h),
                    )
                }
                drawRect(tint.copy(alpha = token.tintAlpha + GlassTokens.BLUR_EXTRA_ALPHA), rect.topLeft, rect.size)
            } else {
                // NONE / FAKE / not ready / switch off / live = false.
                drawRect(tint.copy(alpha = token.tintAlpha + GlassTokens.FAKE_EXTRA_ALPHA), rect.topLeft, rect.size)
            }
        }
    }
}

/** The bezel shared by all three tiers: bright upper-left, dark lower-right (§5.5). */
fun DrawScope.drawGlassBezel(
    outline: Path,
    rect: Rect,
    tint: Color,
    widthPx: Float,
) {
    clipPath(outline) { drawPath(outline, bezelBrush(tint, rect), style = Stroke(width = widthPx * 2f)) }
}

private fun bezelBrush(
    tint: Color,
    rect: Rect,
): Brush =
    Brush.linearGradient(
        colors =
            listOf(
                tint.copy(alpha = 0.75f),
                tint.copy(alpha = 0.14f),
                tint.copy(alpha = 0.05f),
                tint.copy(alpha = 0.30f),
            ),
        start = rect.topLeft,
        end = rect.bottomRight,
    )

/**
 * LENS on a live, already recorded backdrop (the bottom bar records the page under it every frame): the same AGSL
 * lens as a RenderEffect chained after the blur, so the refraction bends the live content. Null below API 33.
 */
@Suppress("LongParameterList") // the shader's uniforms
fun liquidGlassRenderEffect(
    size: Size,
    radiusPx: Float,
    token: GlassToken,
    density: Float,
    tint: Color,
    dark: Boolean,
    blurPx: Float,
): androidx.compose.ui.graphics.RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    val rs = RuntimeShader(AGSL_LIQUID_GLASS)
    rs.setFloatUniform("uSize", size.width, size.height)
    rs.setFloatUniform("uBackdropOffset", 0f, 0f)
    rs.setFloatUniform("uCornerRadius", radiusPx)
    rs.setFloatUniform("uBand", token.refractionBand.value * density)
    rs.setFloatUniform("uRefraction", token.refraction.value * density)
    rs.setFloatUniform("uSpecular", if (dark) GlassTokens.DARK_SPECULAR else token.specular)
    rs.setFloatUniform("uChroma", token.chroma)
    rs.setFloatUniform("uMotion", 0f)
    rs.setFloatUniform("uTint", tint.red, tint.green, tint.blue, token.tintAlpha)
    val lens = android.graphics.RenderEffect.createRuntimeShaderEffect(rs, "uBackdrop")
    val blur = android.graphics.RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
    return android.graphics.RenderEffect.createChainEffect(lens, blur).asComposeRenderEffect()
}

/** The bitmap a container may sample: none (and no cache read at all) unless it renders LENS / BLUR. */
fun sampleBackdrop(
    backdrop: LiquidGlassBackdrop?,
    level: GlassLevel,
    blurPx: Float,
): ImageBitmap? = if (level == GlassLevel.LENS || level == GlassLevel.BLUR) backdrop?.peek(blurPx) else null

/**
 * A bottom panel (sheet): top corners rounded by [topRadius], bottom square at the screen edge. The glass body is
 * laid out [topRadius] taller than the panel so its own rounded lower corners fall below the screen (§6.2: one
 * corner radius for the shader, the panel shape by clipping).
 */
@Composable
fun Modifier.liquidGlassPanel(
    token: GlassToken = GlassTokens.Large,
    tint: Color = Color.White,
    topRadius: Dp = 28.dp,
    backdrop: LiquidGlassBackdrop? = LocalLiquidGlassBackdrop.current,
    dark: Boolean = false,
): Modifier {
    val context = LocalContext.current
    val density = LocalDensity.current
    val device = remember { LiquidGlassTier.device(context) }
    val level = resolveGlassLevel(device, enabled = true, live = true, switchOn = GlassSwitch.effective)
    var anchor by remember { mutableStateOf(Offset.Zero) }
    val painter = remember { LiquidGlassPainter() }
    val path = remember { Path() }
    val radiusPx = with(density) { topRadius.toPx() }
    val blurPx = with(density) { token.blurRadius.toPx() }
    return this
        .onGloballyPositioned { anchor = it.positionInRoot() }
        .drawBehind {
            val body = Rect(0f, 0f, size.width, size.height + radiusPx)
            path.reset()
            path.addRoundRect(RoundRect(body, CornerRadius(radiusPx, radiusPx)))
            val bitmap = sampleBackdrop(backdrop, level, blurPx)
            val offset = anchor - (backdrop?.sourceOrigin ?: Offset.Zero)
            clipRect(0f, 0f, size.width, size.height) {
                with(painter) {
                    drawLiquidGlassBody(path, body, radiusPx, level, bitmap, token, tint, offset, 0f, dark)
                }
                drawGlassBezel(path, body, tint, max(1f, token.bezelWidth.toPx()))
            }
        }
}

/**
 * The liquid-glass modifier of W9-01a §5.5, for any container.
 *
 * @param live    whether real-time sampling is allowed; false → cheap tier, the cache is never read.
 * @param motion  0..1 while scrolling / dragging; 0 at rest.
 */
@Suppress("LongParameterList") // the public signature of W9-01a §5.5
@Composable
fun Modifier.liquidGlass(
    token: GlassToken = GlassTokens.Medium,
    tint: Color = Color.White,
    enabled: Boolean = true,
    live: Boolean = true,
    motion: Float = 0f,
    cornerRadius: Dp = 24.dp,
    backdrop: LiquidGlassBackdrop? = LocalLiquidGlassBackdrop.current,
    dark: Boolean = false,
): Modifier {
    val context = LocalContext.current
    val density = LocalDensity.current
    val device = remember { LiquidGlassTier.device(context) }
    val level = resolveGlassLevel(device, enabled, live, GlassSwitch.effective)
    var anchor by remember { mutableStateOf(Offset.Zero) }
    val painter = remember { LiquidGlassPainter() }
    val path = remember { Path() }
    val radiusPx = with(density) { cornerRadius.toPx() }
    val blurPx = with(density) { token.blurRadius.toPx() }
    return this
        .onGloballyPositioned { anchor = it.positionInRoot() }
        .drawBehind {
            val rect = size.toRect()
            val r = min(radiusPx, min(size.width, size.height) / 2f)
            path.reset()
            path.addRoundRect(RoundRect(rect, CornerRadius(r, r)))
            val bitmap = sampleBackdrop(backdrop, level, blurPx)
            val offset = anchor - (backdrop?.sourceOrigin ?: Offset.Zero)
            with(painter) { drawLiquidGlassBody(path, rect, r, level, bitmap, token, tint, offset, motion, dark) }
            drawGlassBezel(path, rect, tint, max(1f, token.bezelWidth.toPx()))
        }
}
