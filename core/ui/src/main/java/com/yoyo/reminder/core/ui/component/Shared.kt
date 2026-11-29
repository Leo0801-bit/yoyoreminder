package com.yoyo.reminder.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.yoyo.reminder.core.ui.R
import com.yoyo.reminder.core.ui.theme.YoyoTheme

/** Scope that outlives single pages (the activity), for undo bars shown after a page has closed. */
val LocalAppScope = staticCompositionLocalOf<kotlinx.coroutines.CoroutineScope> { error("LocalAppScope not provided") }

/** Snackbar host of the main scaffold; pages use it for the 5-second undo bar (R1.3, 22.4). */
val LocalSnackbar = staticCompositionLocalOf { SnackbarHostState() }

/** Shows an undo bar; returns true when the user tapped "撤销" (the caller then applies the undo). */
suspend fun SnackbarHostState.undoBar(message: String, undoLabel: String): Boolean =
    showSnackbar(message, actionLabel = undoLabel, duration = SnackbarDuration.Short, withDismissAction = false) == SnackbarResult.ActionPerformed

/** Re-reads [read] whenever the screen resumes, e.g. permission state after returning from system settings (R29.6). */
@Composable
fun <T> rememberOnResume(read: () -> T): T {
    var value by remember { mutableStateOf(read()) }
    LifecycleResumeEffect(Unit) {
        value = read()
        onPauseOrDispose { }
    }
    return value
}

/** Source marker of the home plan (R43): event, course or holiday. */
enum class SourceMark { EVENT, COURSE, HOLIDAY }

/**
 * One timeline row used by home, calendar and search: time column, colour bar, title (max two lines), subtitle,
 * optional done toggle. Toggle and click are also exposed as accessibility actions (R40).
 */
@Composable
fun YoyoEntryRow(
    title: String,
    subtitle: String,
    leading: String,
    color: Color,
    modifier: Modifier = Modifier,
    leadingSub: String? = null,
    done: Boolean = false,
    muted: Boolean = false,
    source: SourceMark? = null,
    sourceLabel: String? = null,
    onToggle: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = YoyoTheme.colors
    val faded = done || muted
    val toggleLabel = stringResource(if (done) R.string.ui_mark_undone else R.string.ui_mark_done)
    Row(
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = YoyoTheme.spacing.touch)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .semantics {
                if (onToggle != null) customActions = listOf(CustomAccessibilityAction(toggleLabel) { onToggle(); true })
            }
            .padding(horizontal = YoyoTheme.spacing.l, vertical = YoyoTheme.spacing.s + YoyoTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.widthIn(min = YoyoTheme.spacing.xxl * 2 - YoyoTheme.spacing.s)) {
            Text(leading, style = YoyoTheme.type.caption, color = c.textPrimary, maxLines = 1)
            if (leadingSub != null) Text(leadingSub, style = YoyoTheme.type.label, color = c.textSecondary, maxLines = 1)
        }
        Spacer(Modifier.width(YoyoTheme.spacing.s))
        Box(Modifier.width(YoyoTheme.spacing.xs).height(YoyoTheme.spacing.xxl + YoyoTheme.spacing.xs).clip(RoundedCornerShape(YoyoTheme.radius.small)).background(if (faded) color.copy(alpha = FADED_ALPHA) else color))
        Spacer(Modifier.width(YoyoTheme.spacing.m))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, style = YoyoTheme.type.body, color = if (faded) c.textSecondary else c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textDecoration = if (done) TextDecoration.LineThrough else null, modifier = Modifier.weight(1f, fill = false),
                )
                if (source != null && sourceLabel != null) {
                    Spacer(Modifier.width(YoyoTheme.spacing.s))
                    // W9-01c: type label capsule; a cancelled course reads as a neutral grey 停课 capsule.
                    val tone = when (source) {
                        SourceMark.EVENT -> BadgeTone.PRIMARY
                        SourceMark.COURSE -> if (muted) BadgeTone.NEUTRAL else BadgeTone.WARNING
                        SourceMark.HOLIDAY -> BadgeTone.HOLIDAY
                    }
                    YoyoCapsule(CapsuleSize.SMALL, tone = tone) { Text(sourceLabel, maxLines = 1) }
                }
            }
            if (subtitle.isNotBlank()) Text(subtitle, style = YoyoTheme.type.caption, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
        if (onToggle != null) {
            IconButton(onClick = onToggle) {
                Icon(if (done) Icons.Filled.CheckCircle else Icons.Outlined.Circle, contentDescription = toggleLabel, tint = if (done) c.primary else c.outline)
            }
        }
    }
}

private const val FADED_ALPHA = 0.35f

/** A card of rows with inset dividers in between. */
@Composable
fun <T> YoyoRowsCard(items: List<T>, modifier: Modifier = Modifier, row: @Composable (T) -> Unit) {
    // W9-01b: every row its own capsule glass, 8 dp apart, no dividers.
    YoyoRowStack(modifier) {
        items.forEach { item -> YoyoGlassRow { row(item) } }
    }
}

/** A tappable settings-style row with a chevron. */
@Composable
fun YoyoNavRow(title: String, modifier: Modifier = Modifier, subtitle: String? = null, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, status: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    YoyoListRow(
        title = title, subtitle = subtitle, modifier = modifier, onClick = onClick,
        leading = icon?.let { ic -> { Icon(ic, contentDescription = null, tint = YoyoTheme.colors.primary) } },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                status?.invoke()
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = YoyoTheme.colors.outline)
            }
        },
    )
}

/** Horizontal wrap of chips (time / repeat / reminder choices). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun YoyoChipFlow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(YoyoTheme.spacing.s),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(YoyoTheme.spacing.xs),
    ) { content() }
}

