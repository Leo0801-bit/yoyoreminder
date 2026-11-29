package com.yoyo.reminder.core.ui.nav

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDeepLink
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.yoyo.reminder.core.ui.component.LocalBottomBarInset
import com.yoyo.reminder.core.ui.component.glassAmbient
import com.yoyo.reminder.core.ui.theme.YoyoTheme

/*
 * Page transitions of the whole app (one rule, every destination):
 *  - into a full-screen page (push): the new page slides in from the right edge (100 % → 0) while the page under it
 *    drifts left by [NavMotion.PARALLAX] of the width under a soft dark scrim;
 *  - back (pop — the back button, the system back gesture, which follows the finger with predictive back): the page
 *    slides out to the right and the page under it drifts back from the left as the scrim fades;
 *  - between the four main tabs: the plain cross-fade, no slide.
 * Motion runs on each page's own graphics layer (hardware translation, nothing relaid out) and is attached to the
 * page's enter / exit transition, so the system back gesture can seek it frame by frame.
 */
object NavMotion {
    /** 280–320 ms with a decelerating curve (FastOutSlowIn). */
    const val DURATION_MS = 300

    /** How far the page underneath drifts left (fraction of the width). */
    const val PARALLAX = 0.28f

    /** The scrim over the page underneath at its deepest. */
    const val SCRIM = 0.22f

    val EASING = FastOutSlowInEasing
}

/** The kind of the navigation transition in progress. */
enum class NavMove { PUSH, POP, TAB }

/**
 * Written by the NavHost's transition lambdas (they run as a transition starts, before the pages read it), read by every
 * page while its own transition is set up. A plain field: it never drives recomposition.
 */
class NavMotionState {
    var move: NavMove = NavMove.TAB
}

val LocalNavMotion = staticCompositionLocalOf<NavMotionState?> { null }

/** The app's top bar of a main tab, drawn inside the tab page so it moves with it (title from the tab's route). */
val LocalTabTopBar = staticCompositionLocalOf<@Composable (String) -> Unit> { {} }

private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch() =
    initialState.destination.route in Routes.TABS && targetState.destination.route in Routes.TABS

/** For NavHost(enterTransition = ...). [fadeMs]: the tab cross-fade. */
fun AnimatedContentTransitionScope<NavBackStackEntry>.yoyoEnter(
    state: NavMotionState,
    fadeMs: Int,
): EnterTransition =
    if (isTabSwitch()) {
        state.move = NavMove.TAB
        fadeIn(tween(fadeMs))
    } else {
        state.move = NavMove.PUSH
        EnterTransition.None
    }

fun AnimatedContentTransitionScope<NavBackStackEntry>.yoyoExit(
    state: NavMotionState,
    fadeMs: Int,
): ExitTransition =
    if (isTabSwitch()) {
        state.move = NavMove.TAB
        fadeOut(tween(fadeMs))
    } else {
        state.move = NavMove.PUSH
        ExitTransition.KeepUntilTransitionsFinished
    }

fun AnimatedContentTransitionScope<NavBackStackEntry>.yoyoPopEnter(
    state: NavMotionState,
    fadeMs: Int,
): EnterTransition =
    if (isTabSwitch()) {
        state.move = NavMove.TAB
        fadeIn(tween(fadeMs))
    } else {
        state.move = NavMove.POP
        EnterTransition.None
    }

fun AnimatedContentTransitionScope<NavBackStackEntry>.yoyoPopExit(
    state: NavMotionState,
    fadeMs: Int,
): ExitTransition =
    if (isTabSwitch()) {
        state.move = NavMove.TAB
        fadeOut(tween(fadeMs))
    } else {
        state.move = NavMove.POP
        ExitTransition.KeepUntilTransitionsFinished
    }

/** Horizontal position (fraction of the width) of a page in [s] for the transition [move]. */
private fun shiftFor(
    s: EnterExitState,
    move: NavMove?,
): Float =
    when (s) {
        EnterExitState.Visible -> 0f
        EnterExitState.PreEnter ->
            when (move) {
                NavMove.PUSH -> 1f
                NavMove.POP -> -NavMotion.PARALLAX
                else -> 0f
            }
        EnterExitState.PostExit ->
            when (move) {
                NavMove.PUSH -> -NavMotion.PARALLAX
                NavMove.POP -> 1f
                else -> 0f
            }
    }

/** Scrim over a page in [s]: only the page underneath (left behind by a push, coming back on a pop) is dimmed. */
private fun scrimFor(
    s: EnterExitState,
    move: NavMove?,
): Float =
    when (s) {
        EnterExitState.Visible -> 0f
        EnterExitState.PreEnter -> if (move == NavMove.POP) NavMotion.SCRIM else 0f
        EnterExitState.PostExit -> if (move == NavMove.PUSH) NavMotion.SCRIM else 0f
    }

/**
 * Every destination of the app: [composable] plus the shared page shell — an opaque page background (pages never
 * show through each other while sliding), the parallax slide and scrim on a hardware layer, the tab top bar inside
 * the tab pages, and the floating bottom bar's inset only on the tabs.
 */
fun NavGraphBuilder.yoyoComposable(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    deepLinks: List<NavDeepLink> = emptyList(),
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) {
    composable(route, arguments, deepLinks) { entry -> YoyoPage(this, entry) { content(entry) } }
}

@Composable
private fun YoyoPage(
    scope: AnimatedContentScope,
    entry: NavBackStackEntry,
    content: @Composable AnimatedContentScope.() -> Unit,
) {
    val state = LocalNavMotion.current
    val c = YoyoTheme.colors
    val duration = if (YoyoTheme.motion.long == 0) 0 else NavMotion.DURATION_MS
    val shift by scope.transition.animateFloat({ tween(duration, easing = NavMotion.EASING) }, label = "navShift") {
        shiftFor(it, state?.move)
    }
    val scrim by scope.transition.animateFloat({ tween(duration, easing = NavMotion.EASING) }, label = "navScrim") {
        scrimFor(it, state?.move)
    }
    val route = entry.destination.route
    val tab = route in Routes.TABS
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { translationX = shift * size.width }
            .glassAmbient(c.background, c.isDark)
            .drawWithContent {
                drawContent()
                if (scrim > SCRIM_VISIBLE) drawRect(Color.Black, alpha = scrim)
            },
    ) {
        CompositionLocalProvider(LocalBottomBarInset provides if (tab) LocalBottomBarInset.current else 0.dp) {
            if (tab && route != null) {
                Column(Modifier.fillMaxSize()) {
                    LocalTabTopBar.current(route)
                    scope.content()
                }
            } else {
                scope.content()
            }
        }
    }
}

/** Below this the scrim is invisible and not drawn. */
private const val SCRIM_VISIBLE = 0.001f
