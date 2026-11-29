package com.yoyo.reminder.core.ui.component

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.yoyo.reminder.core.ui.R
import com.yoyo.reminder.core.ui.theme.THEME_CROSSFADE_MS
import com.yoyo.reminder.core.ui.theme.YoyoTheme

/**
 * Light / dark capsule for the top bar (W9-01e): one tap switches directly, no menu. Shows the current mode
 * (moon = dark, sun = light); the label says what a tap does.
 */
@Composable
fun YoyoThemeToggle(
    dark: Boolean,
    onToggle: (center: Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(if (dark) R.string.ui_theme_to_light else R.string.ui_theme_to_dark)
    // The new theme spreads out as a circle from this button's centre (root coordinates).
    var center by remember { mutableStateOf(Offset.Zero) }
    // W9-01c: a medium capsule button.
    YoyoCapsule(
        CapsuleSize.MEDIUM,
        modifier.onGloballyPositioned { center = it.boundsInRoot().center },
        onClick = { onToggle(center) },
        contentDescription = label,
    ) {
        Crossfade(dark, animationSpec = tween(THEME_CROSSFADE_MS), label = "themeIcon") { d ->
            Icon(
                if (d) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                contentDescription = null,
                tint = YoyoTheme.colors.textPrimary,
                modifier = Modifier.size(TOGGLE_ICON),
            )
        }
    }
}

private val TOGGLE_ICON = 20.dp
