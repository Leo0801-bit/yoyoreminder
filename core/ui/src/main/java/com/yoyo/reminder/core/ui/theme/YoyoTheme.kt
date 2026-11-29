package com.yoyo.reminder.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.LocalIndication
import com.yoyo.reminder.core.ui.component.GlassIndication
import androidx.compose.runtime.ReadOnlyComposable

/** Appearance chosen in 外观与主题 (page 26). */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * Root theme. Material components underneath still get a matching colour scheme, but business code reads the
 * tokens through [YoyoTheme] only (PRD 23.2).
 */
@Composable
fun YoyoTheme(mode: ThemeMode = ThemeMode.SYSTEM, reduceMotion: Boolean = false, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val c = if (dark) DarkColors else LightColors
    val type = TypeToken()
    val material = if (dark) {
        darkColorScheme(
            primary = c.primary, onPrimary = c.onPrimary, primaryContainer = c.primaryContainer, onPrimaryContainer = c.onPrimaryContainer,
            secondary = c.accent, onSecondary = c.onAccent, secondaryContainer = c.accentContainer, onSecondaryContainer = c.onAccentContainer,
            tertiary = c.holiday, error = c.danger, errorContainer = c.dangerContainer, onErrorContainer = c.onDangerContainer,
            background = c.background, onBackground = c.textPrimary, surface = c.background, onSurface = c.textPrimary,
            surfaceVariant = c.surfaceSunken, onSurfaceVariant = c.textSecondary, outline = c.outline, outlineVariant = c.divider,
            surfaceContainerLowest = c.surface, surfaceContainerLow = c.surfaceRaised, surfaceContainer = c.surfaceRaised,
            surfaceContainerHigh = c.surfaceSunken, surfaceContainerHighest = c.surfaceSunken, scrim = c.scrim,
        )
    } else {
        lightColorScheme(
            primary = c.primary, onPrimary = c.onPrimary, primaryContainer = c.primaryContainer, onPrimaryContainer = c.onPrimaryContainer,
            secondary = c.accent, onSecondary = c.onAccent, secondaryContainer = c.accentContainer, onSecondaryContainer = c.onAccentContainer,
            tertiary = c.holiday, error = c.danger, errorContainer = c.dangerContainer, onErrorContainer = c.onDangerContainer,
            background = c.background, onBackground = c.textPrimary, surface = c.background, onSurface = c.textPrimary,
            surfaceVariant = c.surfaceSunken, onSurfaceVariant = c.textSecondary, outline = c.outline, outlineVariant = c.divider,
            surfaceContainerLowest = c.surface, surfaceContainerLow = c.surfaceRaised, surfaceContainer = c.surfaceRaised,
            surfaceContainerHigh = c.surfaceSunken, surfaceContainerHighest = c.surfaceSunken, scrim = c.scrim,
        )
    }
    val typography = Typography(
        displaySmall = type.display, headlineMedium = type.title, titleLarge = type.title, titleMedium = type.subtitle,
        titleSmall = type.caption, bodyLarge = type.body, bodyMedium = type.body, bodySmall = type.caption,
        labelLarge = type.caption, labelMedium = type.label, labelSmall = type.label,
    )
    CompositionLocalProvider(
        LocalColors provides c,
        LocalType provides type,
        LocalMotion provides if (reduceMotion) MotionToken().reduced() else MotionToken(),
    ) {
        MaterialTheme(colorScheme = material, typography = typography) {
            // Press feedback is the glass light (Glass.kt), not the grey ripple, for every plain clickable.
            CompositionLocalProvider(LocalIndication provides GlassIndication(dark), content = content)
        }
    }
}

/** Token accessors for business code: YoyoTheme.colors.primary, YoyoTheme.spacing.l, ... */
object YoyoTheme {
    val colors: ColorToken @Composable @ReadOnlyComposable get() = LocalColors.current
    val type: TypeToken @Composable @ReadOnlyComposable get() = LocalType.current
    val spacing: SpacingToken @Composable @ReadOnlyComposable get() = LocalSpacing.current
    val radius: RadiusToken @Composable @ReadOnlyComposable get() = LocalRadius.current
    val elevation: ElevationToken @Composable @ReadOnlyComposable get() = LocalElevation.current
    val motion: MotionToken @Composable @ReadOnlyComposable get() = LocalMotion.current
    val capsule: CapsuleToken @Composable @ReadOnlyComposable get() = LocalCapsule.current
}
