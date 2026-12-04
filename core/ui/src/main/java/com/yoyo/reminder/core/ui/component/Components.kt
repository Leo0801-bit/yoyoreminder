package com.yoyo.reminder.core.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.yoyo.reminder.core.ui.R
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import com.yoyo.reminder.core.ui.glass.GlassToken
import com.yoyo.reminder.core.ui.glass.GlassTokens
import com.yoyo.reminder.core.ui.glass.liquidGlassPanel
import com.yoyo.reminder.core.ui.theme.YoyoTheme

// ---------------------------------------------------------------------------------------------
// The 11 base components of PRD 23.3, plus small extensions of them (text field, switch row, segmented
// choice, section header, colour dot). Business pages build only from these; the components read tokens.
// ---------------------------------------------------------------------------------------------

enum class CardEmphasis { NORMAL, HIGHLIGHT, WARNING, DANGER }

/** Unified card container: background and corner radius live only here, the single reskin entry point. */
@Composable
fun YoyoCard(
    modifier: Modifier = Modifier,
    emphasis: CardEmphasis = CardEmphasis.NORMAL,
    onClick: (() -> Unit)? = null,
    glass: GlassToken = GlassTokens.Medium,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlassContainer(modifier, emphasis, onClick, glass, YoyoTheme.radius.large, content)
}

/**
 * W9-01b: one row = one independent capsule glass (own radius, own bezel, no divider). Put rows in a [YoyoRowStack]
 * for the 8 dp gaps; the stack's emphasis tints every row.
 */
@Composable
fun YoyoGlassRow(
    modifier: Modifier = Modifier,
    emphasis: CardEmphasis = LocalRowEmphasis.current,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlassContainer(modifier, emphasis, onClick, GlassTokens.Medium, GlassCapsule, content)
}

/** W9-01b: a group of [YoyoGlassRow]s, 8 dp apart. Section titles stay plain text outside it. */
@Composable
fun YoyoRowStack(modifier: Modifier = Modifier, emphasis: CardEmphasis = CardEmphasis.NORMAL, content: @Composable ColumnScope.() -> Unit) {
    CompositionLocalProvider(LocalRowEmphasis provides emphasis) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s), content = content)
    }
}

private val LocalRowEmphasis = staticCompositionLocalOf { CardEmphasis.NORMAL }

@Suppress("LongParameterList") // shared body of YoyoCard and YoyoGlassRow
@Composable
private fun GlassContainer(
    modifier: Modifier,
    emphasis: CardEmphasis,
    onClick: (() -> Unit)?,
    glass: GlassToken,
    radius: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = YoyoTheme.colors
    val bg = when (emphasis) {
        CardEmphasis.NORMAL -> c.surface
        CardEmphasis.HIGHLIGHT -> c.primaryContainer
        CardEmphasis.WARNING -> c.warningContainer
        CardEmphasis.DANGER -> c.dangerContainer
    }
    // Liquid glass (Glass.kt): frosted, see-through, one rim; emphasis colours tint the glass.
    GlassSurface(
        modifier = modifier.fillMaxWidth(),
        radius = radius,
        tint = if (emphasis == CardEmphasis.NORMAL) Color.Unspecified else bg.copy(alpha = GlassOptics.TINT_COLORED),
        contentColor = contentColorFor(bg),
        glass = glass,
    ) {
        Column(
            Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(vertical = YoyoTheme.spacing.xs),
            content = content,
        )
    }
}

/** Bottom sheet container used for quick create and every picker (PRD 22.3). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YoyoSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    // W9-01a §6.2: the sheet is a large liquid-glass panel (top corners rounded, square at the screen edge).
    val c = YoyoTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.liquidGlassPanel(GlassTokens.Large, tint = c.surface, topRadius = SHEET_RADIUS, dark = c.isDark),
        containerColor = Color.Transparent,
        tonalElevation = YoyoTheme.elevation.none,
        shape = RoundedCornerShape(topStart = SHEET_RADIUS, topEnd = SHEET_RADIUS),
    ) {
        Column(Modifier.padding(horizontal = YoyoTheme.spacing.l).padding(bottom = YoyoTheme.spacing.xl), content = content)
    }
}

/** Top bar with an optional back button and trailing action slots. */
@Composable
fun YoyoTopBar(title: String, modifier: Modifier = Modifier, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).heightIn(min = YoyoTheme.spacing.touch + YoyoTheme.spacing.s).padding(horizontal = YoyoTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.ui_back), tint = YoyoTheme.colors.textPrimary) }
        } else {
            Spacer(Modifier.width(YoyoTheme.spacing.m))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = YoyoTheme.type.title, color = YoyoTheme.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

/** List row: leading slot, title (max two lines, R35), subtitle, trailing action. */
@Composable
fun YoyoListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    muted: Boolean = false,
    struck: Boolean = false,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
) {
    val c = YoyoTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = YoyoTheme.spacing.touch)
            .let { if (onClick != null) it.clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick) else it }
            .padding(horizontal = YoyoTheme.spacing.l, vertical = YoyoTheme.spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(YoyoTheme.spacing.m))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title, style = YoyoTheme.type.body, color = if (muted || struck) c.textSecondary else c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textDecoration = if (struck) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
            )
            if (!subtitle.isNullOrBlank()) Text(subtitle, style = YoyoTheme.type.caption, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) {
            Spacer(Modifier.width(YoyoTheme.spacing.s))
            trailing()
        }
    }
}

enum class ButtonVariant { FILLED, OUTLINED, TEXT }
private const val BUTTON_TINT = 0.92f
private const val ALARM_GLASS = 0.14f
private const val DISABLED_ALPHA = 0.38f
/** [ON_ALARM] is for the dark full-screen alarm page, where primary-coloured text would not be readable. */
enum class ButtonEmphasis { NORMAL, ACCENT, DANGER, ON_ALARM }

@Composable
fun YoyoButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ButtonVariant = ButtonVariant.FILLED,
    emphasis: ButtonEmphasis = ButtonEmphasis.NORMAL,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null,
) {
    val c = YoyoTheme.colors
    val (bg, fg) = when (emphasis) {
        ButtonEmphasis.NORMAL -> c.primary to c.onPrimary
        ButtonEmphasis.ACCENT -> c.accent to c.onAccent
        ButtonEmphasis.DANGER -> c.danger to c.onPrimary
        ButtonEmphasis.ON_ALARM -> c.onAlarm to c.alarmBackground
    }
    val content: @Composable RowScope.() -> Unit = {
        if (loading) {
            YoyoSkeleton(Modifier.size(YoyoTheme.spacing.l).clip(CircleShape))
            Spacer(Modifier.width(YoyoTheme.spacing.s))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(YoyoTheme.spacing.l + YoyoTheme.spacing.xs))
            Spacer(Modifier.width(YoyoTheme.spacing.s))
        }
        Text(text, style = YoyoTheme.type.body, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
    val lineColor = when (emphasis) { ButtonEmphasis.DANGER -> c.danger; ButtonEmphasis.ON_ALARM -> c.onAlarm; else -> c.primary }
    val m = modifier.heightIn(min = YoyoTheme.spacing.touch)
    val on = enabled && !loading
    if (variant == ButtonVariant.TEXT) {
        TextButton(onClick, m, enabled = on, colors = ButtonDefaults.textButtonColors(contentColor = lineColor), content = content)
        return
    }
    // Filled / outlined: a liquid-glass capsule (coloured glass / clear glass); same size, semantics and click as before.
    val filled = variant == ButtonVariant.FILLED
    val tint = when {
        !on -> Color.Unspecified
        filled -> bg.copy(alpha = BUTTON_TINT)
        emphasis == ButtonEmphasis.ON_ALARM -> c.onAlarm.copy(alpha = ALARM_GLASS)
        else -> Color.Unspecified
    }
    val fgColor = when {
        !on -> (if (emphasis == ButtonEmphasis.ON_ALARM) c.onAlarm else c.textPrimary).copy(alpha = DISABLED_ALPHA)
        filled -> fg
        else -> lineColor
    }
    GlassSurface(m.minimumInteractiveComponentSize(), radius = GlassCapsule, tint = tint, squish = on, contentColor = fgColor) {
        Row(
            Modifier
                .clickable(enabled = on, role = Role.Button, onClick = onClick)
                .defaultMinSize(minWidth = ButtonDefaults.MinWidth, minHeight = ButtonDefaults.MinHeight)
                .padding(ButtonDefaults.ContentPadding),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** Tag / filter chip; [dot] shows a list or course colour. */
@Composable
fun YoyoChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, dot: Color? = null, icon: ImageVector? = null) {
    // A small liquid-glass capsule; selected = accent-tinted glass. Same toggle semantics as the Material filter chip.
    val c = YoyoTheme.colors
    val fg = when {
        !enabled -> c.textPrimary.copy(alpha = DISABLED_ALPHA)
        selected -> c.onAccentContainer
        else -> c.textSecondary
    }
    val lead = dot != null || icon != null
    GlassSurface(
        modifier.minimumInteractiveComponentSize().height(CHIP_HEIGHT),
        radius = GlassCapsule,
        tint = if (selected) c.accentContainer.copy(alpha = GlassOptics.TINT_COLORED) else c.textPrimary.copy(alpha = GlassOptics.SMOKE),
        shadow = false,
        squish = enabled,
        contentColor = fg,
    ) {
        Row(
            Modifier
                .selectable(selected = selected, enabled = enabled, role = Role.Checkbox, onClick = onClick)
                .padding(start = if (lead) YoyoTheme.spacing.s else YoyoTheme.spacing.m, end = YoyoTheme.spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                dot != null -> ColorDot(dot)
                icon != null -> Icon(icon, null, Modifier.size(YoyoTheme.spacing.l + YoyoTheme.spacing.xs))
            }
            if (lead) Spacer(Modifier.width(YoyoTheme.spacing.s))
            Text(text, style = YoyoTheme.type.caption, maxLines = 1)
        }
    }
}

/** Confirmation / information dialog. */
@Composable
fun YoyoDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmText: String,
    onConfirm: () -> Unit,
    dismissText: String? = null,
    danger: Boolean = false,
    confirmEnabled: Boolean = true,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = YoyoTheme.type.subtitle) },
        text = content?.let { c -> { Column(verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s), content = c) } },
        confirmButton = { YoyoButton(confirmText, onConfirm, variant = ButtonVariant.TEXT, emphasis = if (danger) ButtonEmphasis.DANGER else ButtonEmphasis.NORMAL, enabled = confirmEnabled) },
        dismissButton = dismissText?.let { t -> { YoyoButton(t, onDismiss, variant = ButtonVariant.TEXT) } },
        containerColor = YoyoTheme.colors.surface,
        shape = RoundedCornerShape(YoyoTheme.radius.large),
    )
}

/** Empty state with illustration slot and actions (PRD 22.5: never a blank page). */
@Composable
fun YoyoEmptyState(message: String, modifier: Modifier = Modifier, icon: ImageVector = Icons.Outlined.Inbox, actions: @Composable RowScope.() -> Unit = {}) {
    Column(modifier.fillMaxWidth().padding(YoyoTheme.spacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, contentDescription = null, tint = YoyoTheme.colors.textDisabled, modifier = Modifier.size(YoyoTheme.spacing.xxl + YoyoTheme.spacing.l))
        Spacer(Modifier.height(YoyoTheme.spacing.m))
        Text(message, style = YoyoTheme.type.body, color = YoyoTheme.colors.textSecondary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(YoyoTheme.spacing.m))
        Row(horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s), content = actions)
    }
}

/** Error state: a reason and an executable action, never a bare error code (22.5). */
@Composable
fun YoyoErrorState(reason: String, actionText: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    YoyoCard(modifier, emphasis = CardEmphasis.DANGER) {
        Row(Modifier.padding(YoyoTheme.spacing.l), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = YoyoTheme.colors.onDangerContainer)
            Spacer(Modifier.width(YoyoTheme.spacing.m))
            Text(reason, style = YoyoTheme.type.body, color = YoyoTheme.colors.onDangerContainer, modifier = Modifier.weight(1f))
            YoyoButton(actionText, onAction, variant = ButtonVariant.TEXT)
        }
    }
}

/** Skeleton placeholder (loading > 500 ms must show skeletons, not spinners; 22.5). */
@Composable
fun YoyoSkeleton(modifier: Modifier = Modifier) {
    val pulse by rememberInfiniteTransition(label = "skeleton").animateFloat(
        initialValue = 0.45f, targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(YoyoTheme.motion.long.coerceAtLeast(1) * 3), RepeatMode.Reverse), label = "alpha",
    )
    Box(modifier.alpha(pulse).clip(RoundedCornerShape(YoyoTheme.radius.small)).background(YoyoTheme.colors.surfaceSunken))
}

/** Three skeleton rows, the loading state of list pages. */
@Composable
fun YoyoSkeletonList(rows: Int = 3, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.ui_loading)
    Column(modifier.fillMaxWidth().semantics { contentDescription = label }, verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.m)) {
        repeat(rows) { YoyoSkeleton(Modifier.fillMaxWidth().height(YoyoTheme.spacing.xxl * 2)) }
    }
}

enum class BadgeTone { NEUTRAL, PRIMARY, HOLIDAY, WORKDAY, WARNING, DANGER }

/** Corner badge and status marker (休 / 班 / 可能延迟 / 已静音 ...). */
@Composable
fun YoyoBadge(text: String, tone: BadgeTone = BadgeTone.NEUTRAL, modifier: Modifier = Modifier) {
    val c = YoyoTheme.colors
    val (bg, fg) = when (tone) {
        BadgeTone.NEUTRAL -> c.surfaceSunken to c.textSecondary
        BadgeTone.PRIMARY -> c.primaryContainer to c.onPrimaryContainer
        BadgeTone.HOLIDAY -> c.holiday to c.onPrimary
        BadgeTone.WORKDAY -> c.workday to c.onPrimary
        BadgeTone.WARNING -> c.warningContainer to c.onWarningContainer
        BadgeTone.DANGER -> c.dangerContainer to c.onDangerContainer
    }
    Box(modifier.clip(RoundedCornerShape(YoyoTheme.radius.small)).background(bg).padding(horizontal = YoyoTheme.spacing.s, vertical = YoyoTheme.spacing.xs / 2)) {
        Text(text, style = YoyoTheme.type.label, color = fg, maxLines = 1)
    }
}

// ---- extensions of the base set ----------------------------------------------------------------

@Composable
fun ColorDot(color: Color, modifier: Modifier = Modifier, large: Boolean = false) {
    Box(modifier.size(if (large) YoyoTheme.spacing.m else YoyoTheme.spacing.s).clip(CircleShape).background(color))
}

@Composable
fun YoyoSectionHeader(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = YoyoTheme.spacing.l, bottom = YoyoTheme.spacing.s), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
fun YoyoTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    isError: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    password: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value, onValueChange = onValueChange, modifier = modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = singleLine, minLines = minLines, isError = isError,
        trailingIcon = trailing,
        supportingText = supporting?.let { s -> { Text(s) } },
        keyboardOptions = keyboardOptions,
        visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        shape = RoundedCornerShape(YoyoTheme.radius.medium),
    )
}

@Composable
fun YoyoSwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, subtitle: String? = null, enabled: Boolean = true) {
    YoyoListRow(
        title = title, subtitle = subtitle, modifier = modifier, muted = !enabled,
        trailing = { Switch(checked = checked, onCheckedChange = if (enabled) onChange else null, enabled = enabled) },
        onClick = if (enabled) ({ onChange(!checked) }) else null,
    )
}

/** Single choice among a few options (date mode, alert mode, theme ...). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> YoyoSegmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    // The same liquid-glass dock as the bottom navigation (LiquidGlassBar.kt): lift, drag, magnify, aberration, settle.
    LiquidGlassSegmented(options, selected, onSelect, modifier)
}

private val CHIP_HEIGHT = 32.dp
private val SHEET_RADIUS = 28.dp

/** A small statistic block (home summary, delivery self-check). */
@Composable
fun YoyoStat(value: String, label: String, modifier: Modifier = Modifier, highlight: Boolean = false) {
    YoyoCard(modifier, emphasis = if (highlight) CardEmphasis.HIGHLIGHT else CardEmphasis.NORMAL, glass = GlassTokens.Small) {
        Column(Modifier.padding(horizontal = YoyoTheme.spacing.m, vertical = YoyoTheme.spacing.s)) {
            Text(value, style = YoyoTheme.type.title, color = YoyoTheme.colors.textPrimary, maxLines = 1)
            Text(label, style = YoyoTheme.type.label, color = YoyoTheme.colors.textSecondary, maxLines = 1)
        }
    }
}

/** Divider between rows inside a card. */
@Composable
fun YoyoDivider(modifier: Modifier = Modifier, inset: Boolean = false) {
    Box(
        modifier.fillMaxWidth().padding(start = if (inset) YoyoTheme.spacing.xxl * 2 else YoyoTheme.spacing.none).height(YoyoTheme.spacing.hairline)
            .background(YoyoTheme.colors.divider),
    )
}
