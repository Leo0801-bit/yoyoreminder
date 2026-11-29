package com.yoyo.reminder.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yoyo.reminder.core.ui.R
import com.yoyo.reminder.core.ui.theme.CourseScheme
import com.yoyo.reminder.core.ui.theme.CourseSchemes
import com.yoyo.reminder.core.ui.theme.YoyoTheme

/**
 * W9-01d: pick one course colour from the 8 schemes. [selected] / the value passed to [onPick] are the stored (light)
 * ARGB values; on the dark theme the swatches show the dark values the course will be drawn with.
 */
@Composable
fun YoyoSchemePicker(
    selected: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = YoyoTheme.colors.isDark
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.xs)) {
        CourseSchemes.all.forEach { scheme ->
            val name = stringResource(scheme.name)
            Text(name, style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                scheme.light.forEachIndexed { i, c ->
                    val value = c.toArgb()
                    val a11y = stringResource(R.string.scheme_color_a11y, name, i + 1)
                    Box(
                        Modifier
                            .weight(1f)
                            .height(SWATCH_CELL)
                            .selectable(selected = value == selected, role = Role.RadioButton, onClick = { onPick(value) })
                            .semantics { contentDescription = a11y },
                        contentAlignment = Alignment.Center,
                    ) {
                        Swatch(CourseSchemes.display(value, dark), value == selected)
                    }
                }
            }
        }
    }
}

/** W9-01d: the 8 schemes as glass rows (name + its 8 colours); tapping one applies the whole scheme. */
@Composable
fun YoyoSchemeList(
    onApply: (CourseScheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = YoyoTheme.colors.isDark
    YoyoRowStack(modifier) {
        CourseSchemes.all.forEach { scheme ->
            YoyoGlassRow(onClick = { onApply(scheme) }) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = YoyoTheme.spacing.l, vertical = YoyoTheme.spacing.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(scheme.name),
                        style = YoyoTheme.type.body,
                        color = YoyoTheme.colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.xs)) {
                        scheme.light.forEach { c ->
                            Box(Modifier.size(DOT).clip(CircleShape).background(CourseSchemes.display(c.toArgb(), dark)))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Swatch(
    color: androidx.compose.ui.graphics.Color,
    selected: Boolean,
) {
    Box(
        Modifier
            .size(SWATCH)
            .then(if (selected) Modifier.border(SWATCH_RING, YoyoTheme.colors.textPrimary, CircleShape) else Modifier)
            .padding(if (selected) SWATCH_RING * 2 else SWATCH_RING * 0)
            .clip(CircleShape)
            .background(color),
    )
}

private val SWATCH = 28.dp
private val SWATCH_CELL = 40.dp
private val SWATCH_RING = 2.dp
private val DOT = 14.dp
