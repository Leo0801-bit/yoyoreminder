package com.yoyo.reminder.core.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.yoyo.reminder.core.ui.glass.GlassTokens
import com.yoyo.reminder.core.ui.theme.CapsuleToken
import com.yoyo.reminder.core.ui.theme.YoyoTheme

/**
 * The one capsule of the app (W9-01c): height from [CapsuleSize], corner radius = height / 2, liquid glass (W9-01a)
 * with a 1 px inner highlight edge; when [onClick] is set it is a button that scales to 0.96 while pressed with its
 * highlight moving down slightly. [tone] tints the glass (status labels: saved / event / holiday / cancelled ...).
 */
@Suppress("LongParameterList") // a Compose component: size, modifier, tone, click, a11y label, content slot
@Composable
fun YoyoCapsule(
    size: CapsuleSize,
    modifier: Modifier = Modifier,
    tone: BadgeTone = BadgeTone.NEUTRAL,
    onClick: (() -> Unit)? = null,
    contentDescription: String? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val c = YoyoTheme.colors
    val token = YoyoTheme.capsule
    val h = token.height(size)
    val (bg, fg) =
        when (tone) {
            BadgeTone.NEUTRAL -> Color.Unspecified to c.textSecondary
            BadgeTone.PRIMARY -> c.primaryContainer to c.onPrimaryContainer
            BadgeTone.HOLIDAY -> c.holiday to c.onPrimary
            BadgeTone.WORKDAY -> c.workday to c.onPrimary
            BadgeTone.WARNING -> c.warningContainer to c.onWarningContainer
            BadgeTone.DANGER -> c.dangerContainer to c.onDangerContainer
        }
    val text =
        when (size) {
            CapsuleSize.SMALL -> YoyoTheme.type.label
            CapsuleSize.MEDIUM, CapsuleSize.LARGE -> YoyoTheme.type.caption
        }
    GlassSurface(
        modifier
            .then(if (onClick != null) Modifier.minimumInteractiveComponentSize() else Modifier)
            .height(h)
            .widthIn(min = h),
        radius = GlassCapsule,
        tint = if (bg == Color.Unspecified) Color.Unspecified else bg.copy(alpha = GlassOptics.TINT_COLORED),
        shadow = false,
        squish = onClick != null,
        squishScale = 1f - token.pressedScale,
        contentColor = fg,
        glass = GlassTokens.Small,
        capsuleEdge = true,
    ) {
        CompositionLocalProvider(LocalTextStyle provides text) {
            Row(
                Modifier
                    .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                    .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
                    .padding(horizontal = h / 2 - YoyoTheme.spacing.xs),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/**
 * The capsule edge (W9-01c): one 1 px inner highlight line following the capsule, bright on top and fading down.
 * [press] 0..1 moves the highlight down by [CapsuleToken.highlightShift]. Shared with the navigation indicator.
 */
fun DrawScope.drawCapsuleEdge(
    rect: Rect,
    dark: Boolean,
    press: Float,
    token: CapsuleToken = CapsuleToken(),
) {
    val w = 1f // 1 physical pixel
    val r = (rect.height / 2f - w / 2f).coerceAtLeast(0f)
    val shift = press.coerceIn(0f, 1f) * token.highlightShift.toPx()
    val top = Color.White.copy(alpha = if (dark) CAPSULE_EDGE_TOP_DARK else CAPSULE_EDGE_TOP)
    val mid = Color.White.copy(alpha = if (dark) CAPSULE_EDGE_MID_DARK else CAPSULE_EDGE_MID)
    val brush =
        Brush.verticalGradient(
            0f to top,
            CAPSULE_EDGE_FADE to mid,
            1f to mid,
            startY = rect.top + shift,
            endY = rect.bottom + shift,
        )
    drawRoundRect(
        brush,
        topLeft = rect.topLeft.copy(x = rect.left + w / 2f, y = rect.top + w / 2f),
        size = rect.size.copy(width = rect.width - w, height = rect.height - w),
        cornerRadius = CornerRadius(r, r),
        style = Stroke(w),
    )
}

private const val CAPSULE_EDGE_TOP = 0.85f
private const val CAPSULE_EDGE_FADE = 0.55f
private const val CAPSULE_EDGE_MID = 0.22f
private const val CAPSULE_EDGE_TOP_DARK = 0.40f
private const val CAPSULE_EDGE_MID_DARK = 0.08f
