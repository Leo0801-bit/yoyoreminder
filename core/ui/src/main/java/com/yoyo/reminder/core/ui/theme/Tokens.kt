package com.yoyo.reminder.core.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Design Tokens — the single source of every colour, type size, spacing, radius, elevation and motion value
 * (PRD 23.1). Business pages never use raw values or MaterialTheme.colorScheme directly (23.2); they read
 * YoyoTheme.colors / type / spacing / radius / elevation / motion. A future reskin changes only this file and
 * the base components.
 */

/** Semantic colours, light and dark sets built together (23.4). */
@Immutable
data class ColorToken(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val accent: Color,
    val onAccent: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val success: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val danger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
    val background: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val surfaceSunken: Color,
    val outline: Color,
    val divider: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textDisabled: Color,
    /** Calendar semantics: legal holiday / weekend red, shifted-workday blue. */
    val holiday: Color,
    val workday: Color,
    /** Source markers of the home plan (R43): event, course, holiday. */
    val sourceEvent: Color,
    val sourceCourse: Color,
    val sourceHoliday: Color,
    /** Full-screen alarm page. */
    val alarmBackground: Color,
    val onAlarm: Color,
    val scrim: Color,
    val isDark: Boolean,
) {
    /** Colours users pick for lists and courses; stored as ARGB ints in the data. */
    val palette: List<Color> get() = PALETTE

    companion object {
        val PALETTE = listOf(
            Color(0xFF3F6FD8), Color(0xFFE0823D), Color(0xFF2E7D6B), Color(0xFF8E5BD0),
            Color(0xFFD0506A), Color(0xFF5A8F3C), Color(0xFF2A9DB5), Color(0xFFB5852A),
        )
    }
}

val LightColors = ColorToken(
    primary = Color(0xFF2E7D6B), onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBE2), onPrimaryContainer = Color(0xFF0B3B30),
    accent = Color(0xFFF2B544), onAccent = Color(0xFF2A1E00),
    accentContainer = Color(0xFFFCE7B8), onAccentContainer = Color(0xFF3A2800),
    success = Color(0xFF2E7D32), warning = Color(0xFF9A6B12),
    warningContainer = Color(0xFFFCE7B8), onWarningContainer = Color(0xFF3A2800),
    danger = Color(0xFFB3261E), dangerContainer = Color(0xFFFFDAD6), onDangerContainer = Color(0xFF410E0B),
    background = Color(0xFFF8F6F1), surface = Color(0xFFFFFFFF), surfaceRaised = Color(0xFFF3F1EB), surfaceSunken = Color(0xFFE9E7E0),
    outline = Color(0xFF8A8F88), divider = Color(0xFFDCDDD5),
    textPrimary = Color(0xFF1B1C19), textSecondary = Color(0xFF55594F), textDisabled = Color(0xFF9A9D95),
    holiday = Color(0xFFC2415C), workday = Color(0xFF3F6FD8),
    sourceEvent = Color(0xFF2E7D6B), sourceCourse = Color(0xFF9A6B12), sourceHoliday = Color(0xFFC2415C),
    alarmBackground = Color(0xFF103A31), onAlarm = Color.White, scrim = Color(0x99000000),
    isDark = false,
)

val DarkColors = ColorToken(
    primary = Color(0xFF8DD5C1), onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF125244), onPrimaryContainer = Color(0xFFCDEBE2),
    accent = Color(0xFFF2C46B), onAccent = Color(0xFF2A1E00),
    accentContainer = Color(0xFF5A4300), onAccentContainer = Color(0xFFFCE7B8),
    success = Color(0xFF81C784), warning = Color(0xFFF2C46B),
    warningContainer = Color(0xFF5A4300), onWarningContainer = Color(0xFFFCE7B8),
    danger = Color(0xFFFFB4AB), dangerContainer = Color(0xFF93000A), onDangerContainer = Color(0xFFFFDAD6),
    background = Color(0xFF121412), surface = Color(0xFF1C1E1C), surfaceRaised = Color(0xFF242624), surfaceSunken = Color(0xFF0D0F0D),
    outline = Color(0xFF8C918A), divider = Color(0xFF3A3D39),
    textPrimary = Color(0xFFE3E3DE), textSecondary = Color(0xFFBEC2BA), textDisabled = Color(0xFF7D817A),
    holiday = Color(0xFFFFB1BF), workday = Color(0xFFAAC7FF),
    sourceEvent = Color(0xFF8DD5C1), sourceCourse = Color(0xFFF2C46B), sourceHoliday = Color(0xFFFFB1BF),
    alarmBackground = Color(0xFF0B2A23), onAlarm = Color.White, scrim = Color(0xCC000000),
    isDark = true,
)

/** Six type levels (23.1). */
@Immutable
data class TypeToken(
    val display: TextStyle = TextStyle(fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold),
    val title: TextStyle = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    val subtitle: TextStyle = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    val body: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    val caption: TextStyle = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
    val label: TextStyle = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
) {
    /** The alarm clock face is the one place a very large size is needed; it is still a token. */
    val clock: TextStyle get() = TextStyle(fontSize = 72.sp, lineHeight = 80.sp, fontWeight = FontWeight.Light)
}

/** 4dp base, six steps (23.1). */
@Immutable
data class SpacingToken(
    val xs: Dp = 4.dp,
    val s: Dp = 8.dp,
    val m: Dp = 12.dp,
    val l: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
) {
    /** Minimum touch target (R40). */
    val touch: Dp get() = 48.dp
    val none: Dp get() = 0.dp
    /** Grid metrics of the week timetable: one section row and the section label column. */
    val gridRow: Dp get() = 58.dp
    val gridLabel: Dp get() = 40.dp
    val hairline: Dp get() = 1.dp
}

/** Small 8 / medium 12 / large 16 / full (23.1). */
@Immutable
data class RadiusToken(val small: Dp = 8.dp, val medium: Dp = 12.dp, val large: Dp = 16.dp, val full: Dp = 999.dp)

/** Three shadow levels (23.1). */
@Immutable
data class ElevationToken(val none: Dp = 0.dp, val low: Dp = 0.5.dp, val medium: Dp = 2.dp, val high: Dp = 6.dp)

/**
 * W9-01d: the one drag motion of the app, shared by the bottom navigation indicator and the timetable's long-press
 * course drag — pick up (lift), follow the finger, settle with a little bounce on release.
 */
@Immutable
data class DragSpringToken(
    val liftDamping: Float = 0.8f,
    val liftStiffness: Float = 900f,
    val followDamping: Float = 0.85f,
    val followStiffness: Float = 1400f,
    val settleDamping: Float = 0.58f,
    val settleStiffness: Float = 520f,
    /** A lifted piece grows to this scale (and its shadow deepens). */
    val liftScale: Float = 1.05f,
) {
    fun <T> lift(): SpringSpec<T> = spring(dampingRatio = liftDamping, stiffness = liftStiffness)
    fun <T> follow(): SpringSpec<T> = spring(dampingRatio = followDamping, stiffness = followStiffness)
    fun <T> settle(): SpringSpec<T> = spring(dampingRatio = settleDamping, stiffness = settleStiffness)
}

/** 150 / 200 / 300 ms with one easing curve; collapsed to zero when "reduce motion" is on (23.5). */
@Immutable
data class MotionToken(
    val short: Int = 150,
    val medium: Int = 200,
    val long: Int = 300,
    val easing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f),
    val dragSpring: DragSpringToken = DragSpringToken(),
) {
    fun reduced() = copy(short = 0, medium = 0, long = 0)
}

/** iOS capsule heights (W9-01c): label / button / navigation indicator. Corner radius is always height / 2. */
@Suppress("MagicNumber") // a token: its values are the definition
@Immutable
data class CapsuleToken(val small: Dp = 28.dp, val medium: Dp = 36.dp, val large: Dp = 44.dp) {
    /** The 1 px inner highlight edge, and how far the highlight moves down while pressed. */
    val pressedScale: Float get() = 0.96f
    val highlightShift: Dp get() = 1.dp
}

val LocalColors = staticCompositionLocalOf { LightColors }
val LocalType = staticCompositionLocalOf { TypeToken() }
val LocalSpacing = staticCompositionLocalOf { SpacingToken() }
val LocalRadius = staticCompositionLocalOf { RadiusToken() }
val LocalElevation = staticCompositionLocalOf { ElevationToken() }
val LocalMotion = staticCompositionLocalOf { MotionToken() }
val LocalCapsule = staticCompositionLocalOf { CapsuleToken() }
