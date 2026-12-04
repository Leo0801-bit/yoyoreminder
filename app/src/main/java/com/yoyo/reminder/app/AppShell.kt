package com.yoyo.reminder.app

import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import com.yoyo.reminder.core.ui.nav.yoyoPopExit
import com.yoyo.reminder.core.ui.nav.yoyoPopEnter
import com.yoyo.reminder.core.ui.nav.yoyoExit
import com.yoyo.reminder.core.ui.nav.yoyoEnter
import com.yoyo.reminder.core.ui.nav.yoyoComposable
import com.yoyo.reminder.core.ui.nav.NavMotionState
import com.yoyo.reminder.core.ui.nav.NavMotion
import com.yoyo.reminder.core.ui.nav.LocalTabTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavMotion
import androidx.compose.ui.geometry.Offset
import android.content.Intent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.data.auth.AuthRepository
import com.yoyo.reminder.core.data.auth.AuthState
import com.yoyo.reminder.core.model.SaveState
import com.yoyo.reminder.core.ui.component.BadgeTone
import com.yoyo.reminder.core.ui.component.LocalAppScope
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoBadge
import com.yoyo.reminder.core.ui.component.YoyoEmptyState
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.component.GlassTab
import com.yoyo.reminder.core.ui.component.LiquidGlass
import com.yoyo.reminder.core.ui.component.LiquidGlassBar
import com.yoyo.reminder.core.ui.component.LiquidGlassBarReserve
import com.yoyo.reminder.core.ui.component.LocalBottomBarInset
import com.yoyo.reminder.core.ui.component.glassBackdropSource
import com.yoyo.reminder.core.ui.component.rememberGlassBackdrop
import com.yoyo.reminder.core.ui.component.LocalGlassMotion
import com.yoyo.reminder.core.ui.component.glassAmbient
import com.yoyo.reminder.core.ui.component.GlassBudget
import com.yoyo.reminder.core.ui.component.LocalGlassBudget
import com.yoyo.reminder.core.ui.component.YoyoThemeToggle
import com.yoyo.reminder.core.ui.component.CapsuleSize
import com.yoyo.reminder.core.ui.component.YoyoCapsule
import com.yoyo.reminder.core.ui.glass.LiquidGlassSource
import com.yoyo.reminder.core.ui.glass.LocalLiquidGlassBackdrop
import com.yoyo.reminder.core.ui.glass.rememberLiquidGlassBackdrop
import com.yoyo.reminder.core.ui.component.glassMotionSource
import com.yoyo.reminder.core.ui.component.rememberGlassMotion
import com.yoyo.reminder.core.ui.nav.AppNavigator
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import com.yoyo.reminder.feature.calendar.calendarGraph
import com.yoyo.reminder.feature.event.EventDetailScreen
import com.yoyo.reminder.feature.event.QuickCreateSheet
import com.yoyo.reminder.feature.event.eventGraph
import com.yoyo.reminder.feature.holiday.holidayGraph
import com.yoyo.reminder.feature.settings.settingsGraph
import com.yoyo.reminder.feature.timetable.timetableGraph
import com.yoyo.reminder.feature.today.todayGraph
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate
import java.time.LocalDateTime
import javax.inject.Inject

@HiltViewModel
class ShellViewModel @Inject constructor(private val repo: Repository, auth: AuthRepository) : ViewModel() {
    val saveState = repo.saveState
    val auth = auth.state
    val today: LocalDate get() = repo.time.now().atZone(repo.time.zone()).toLocalDate()
}

private data class Tab(val route: String, val label: Int, val icon: ImageVector, val selected: ImageVector)

private val TABS = listOf(
    Tab(Routes.TODAY, R.string.tab_today, Icons.Outlined.Home, Icons.Filled.Home),
    Tab(Routes.CALENDAR, R.string.tab_calendar, Icons.Outlined.CalendarMonth, Icons.Filled.CalendarMonth),
    Tab(Routes.TIMETABLE, R.string.tab_timetable, Icons.Outlined.School, Icons.Filled.School),
    Tab(Routes.SETTINGS, R.string.tab_settings, Icons.Outlined.Settings, Icons.Filled.Settings),
)

private const val PANE_EMPTY = "pane_empty"
private const val COMPACT_MAX_DP = 600
private const val EXPANDED_MIN_DP = 840

private class ShellNavigator(
    private val main: NavHostController,
    private val pane: NavHostController,
    private val expanded: () -> Boolean,
    private val onQuick: (LocalDate?) -> Unit,
) : AppNavigator {
    // Single-top: a repeated deep link or a double tap must not stack a second copy of the same page.
    override fun open(route: String) = main.navigate(route) { launchSingleTop = true }
    override fun back() { if (!main.popBackStack()) openTab(Routes.TODAY) }
    override fun openTab(route: String) = main.navigate(route) {
        popUpTo(main.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    /** ≥840dp: the detail opens in the right pane next to the workspace (R42); otherwise as a page. */
    override fun openEvent(id: String, occurrence: LocalDateTime?) {
        val route = Routes.eventDetail(id, occurrence)
        if (expanded() && main.currentDestination?.route in Routes.TABS) pane.navigate(route) { popUpTo(PANE_EMPTY) } else main.navigate(route)
    }

    override fun quickCreate(date: LocalDate?) = onQuick(date)
}

/** Navigation shell of PRD 22.3 / 30.1 with the four destinations, top bar, quick add and adaptive layouts. */
@Composable
fun AppShell(
    consented: Boolean,
    appScope: CoroutineScope,
    localOnly: Boolean = false,
    links: MutableStateFlow<Intent?>,
    onConsented: () -> Unit,
    dark: Boolean = false,
    onToggleTheme: (center: Offset) -> Unit = {},
    vm: ShellViewModel = hiltViewModel(),
) {
    val main = rememberNavController()
    val pane = rememberNavController()
    val width = LocalConfiguration.current.screenWidthDp
    val compact = width < COMPACT_MAX_DP
    val expanded = width >= EXPANDED_MIN_DP
    val snackbar = remember { SnackbarHostState() }
    var quick by remember { mutableStateOf<Pair<Int, LocalDate?>?>(null) }
    val navigator = remember(main, pane) { ShellNavigator(main, pane, { expanded }, { d -> quick = (quick?.first ?: 0) + 1 to d }) }
    val entry by main.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val chrome = route in Routes.TABS
    val save by vm.saveState.collectAsStateWithLifecycle()
    val auth by vm.auth.collectAsStateWithLifecycle()
    // An account is needed once the privacy policy is accepted, except in 本地基础模式 (no network at all).
    val accountRequired = consented && !localOnly
    val signedIn = auth is AuthState.SignedIn
    val pendingLink by links.collectAsStateWithLifecycle()
    val motion = YoyoTheme.motion
    val backdrop = rememberGlassBackdrop()
    // Page motion for the glass on the pages (cards, buttons): scrolling switches the aberration on.
    val glassMotion = rememberGlassMotion()
    // W9-01a: the page background under the liquid glass, recorded once and shared by every glass container.
    val liquidBackdrop = rememberLiquidGlassBackdrop()
    val dark = YoyoTheme.colors.isDark
    LaunchedEffect(dark) { liquidBackdrop.invalidate() }

    // Notification, widget and digest deep links (R26.10, R33): the back stack starts at home.
    LaunchedEffect(pendingLink, consented, accountRequired, signedIn) {
        val intent = pendingLink ?: return@LaunchedEffect
        if (!consented) return@LaunchedEffect
        // Held until login: the link is opened once the user is in.
        if (accountRequired && !signedIn) return@LaunchedEffect
        val uri = intent.data ?: return@LaunchedEffect
        when (uri.host) {
            "event" -> uri.lastPathSegment?.let { id -> navigator.openEvent(id, uri.getQueryParameter("occ")?.takeIf { it.isNotBlank() }?.let(LocalDateTime::parse)) }
            "today" -> navigator.openTab(Routes.TODAY)
            "new" -> navigator.quickCreate(vm.today)
            "makeup" -> navigator.open(Routes.MAKEUP)
        }
        links.value = null
    }

    // Account gate: losing the session (logout, account deleted, token rejected) goes to the login page with an empty
    // back stack; signing in (or no account being needed) leaves the account pages for home.
    LaunchedEffect(auth, accountRequired, route) {
        val r = route ?: return@LaunchedEffect
        val home = { main.navigate(Routes.TODAY) { popUpTo(main.graph.id) { inclusive = true }; launchSingleTop = true } }
        when {
            r == Routes.PRIVACY -> Unit
            accountRequired && auth is AuthState.SignedOut && r !in Routes.AUTH ->
                main.navigate(Routes.LOGIN) { popUpTo(main.graph.id) { inclusive = true }; launchSingleTop = true }
            r in Routes.AUTH && (signedIn || !accountRequired) -> home()
        }
    }

    // Page transitions (NavMotion.kt): one motion state per NavHost; the tab top bar is drawn inside each tab page.
    val navMotion = remember { NavMotionState() }
    val paneMotion = remember { NavMotionState() }
    val tabTopBar: @Composable (String) -> Unit = { r -> TopBar(r, save, vm.today, dark, onToggleTheme) { navigator.open(Routes.SEARCH) } }
    CompositionLocalProvider(
        LocalNavigator provides navigator,
        LocalSnackbar provides snackbar,
        LocalAppScope provides appScope,
        LocalLiquidGlassBackdrop provides liquidBackdrop,
        LocalTabTopBar provides tabTopBar,
    ) {
        Scaffold(
            containerColor = YoyoTheme.colors.background,
            snackbarHost = { SnackbarHost(snackbar) },
            // Phones get the floating liquid-glass bar (drawn over the content below) with "+" in its middle; tablets
            // keep the navigation rail and this button.
            floatingActionButton = {
                if (!compact && (route == Routes.TODAY || route == Routes.CALENDAR)) {
                    FloatingActionButton(onClick = { navigator.quickCreate(vm.today) }, containerColor = YoyoTheme.colors.primary, contentColor = YoyoTheme.colors.onPrimary) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.top_new))
                    }
                }
            },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                if (chrome && !compact) {
                    NavigationRail(containerColor = YoyoTheme.colors.surface) {
                        TABS.forEach { t ->
                            val on = route == t.route
                            NavigationRailItem(on, { navigator.openTab(t.route) }, icon = { Icon(if (on) t.selected else t.icon, contentDescription = null) }, label = { Text(stringResource(t.label)) })
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    val floating = chrome && compact
                    CompositionLocalProvider(LocalBottomBarInset provides if (compact) LiquidGlassBarReserve else 0.dp) {
                        Box(
                            Modifier.fillMaxSize().glassMotionSource(glassMotion).glassBackdropSource(backdrop),
                        ) {
                    // Under the glass: only the page background, never the pages' own content (W9-01a D-005).
                    LiquidGlassSource(liquidBackdrop, Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().glassAmbient(YoyoTheme.colors.background, YoyoTheme.colors.isDark))
                    }
                    // Page transitions do not kick the glass aberration: it would re-record a blurred layer for every
                    // glass piece of both pages on every frame of the slide / fade (the cause of dropped frames).
                    // W9-01b: one glass budget for the pages (≤ 12 containers, ≤ 6 at full refraction).
                    val glassBudget = remember { GlassBudget() }
                    CompositionLocalProvider(LocalGlassMotion provides glassMotion, LocalGlassBudget provides glassBudget, LocalNavMotion provides navMotion) {
                    // Full-screen pages slide in from the right over a parallax-shifted, dimmed page; back (button or
                    // the system gesture, which follows the finger) reverses it; the four tabs cross-fade.
                    // The stored session is read before the first page is chosen (a few ms; the page background shows).
                    if (accountRequired && auth == AuthState.Loading) return@CompositionLocalProvider
                    NavHost(
                        main,
                        startDestination = when {
                            !consented -> Routes.PRIVACY
                            accountRequired && !signedIn -> Routes.LOGIN
                            else -> Routes.TODAY
                        },
                        enterTransition = { yoyoEnter(navMotion, motion.short) },
                        exitTransition = { yoyoExit(navMotion, motion.short) },
                        popEnterTransition = { yoyoPopEnter(navMotion, motion.short) },
                        popExitTransition = { yoyoPopExit(navMotion, motion.short) },
                    ) {
                        todayGraph()
                        calendarGraph()
                        eventGraph()
                        holidayGraph()
                        timetableGraph()
                        settingsGraph(onPrivacyAccepted = {
                            onConsented()
                            main.navigate(Routes.TODAY) { popUpTo(Routes.PRIVACY) { inclusive = true } }
                        })
                    }
                    }
                        }
                    }
                    // Entering a full-screen page the floating bar slides down and fades; it comes back on the way out.
                    androidx.compose.animation.AnimatedVisibility(
                        visible = floating,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        enter = slideInVertically(tween(NavMotion.DURATION_MS, easing = NavMotion.EASING)) { it } + fadeIn(tween(NavMotion.DURATION_MS)),
                        exit = slideOutVertically(tween(NavMotion.DURATION_MS, easing = NavMotion.EASING)) { it } + fadeOut(tween(NavMotion.DURATION_MS)),
                    ) {
                        val labels = TABS.map { stringResource(it.label) }
                        val glassTabs = remember(labels) { TABS.mapIndexed { i, t -> GlassTab(labels[i], t.icon, t.selected) } }
                        LiquidGlassBar(
                            tabs = glassTabs,
                            selected = TABS.indexOfFirst { it.route == route }.coerceAtLeast(0),
                            onSelect = { navigator.openTab(TABS[it].route) },
                            actionIcon = Icons.Filled.Add,
                            actionLabel = stringResource(R.string.top_new),
                            onAction = { navigator.quickCreate(vm.today) },
                            backdrop = backdrop,
                            modifier = Modifier.padding(horizontal = YoyoTheme.spacing.l).padding(bottom = LiquidGlass.BOTTOM_MARGIN - LiquidGlass.LENS_OVERFLOW),
                        )
                    }
                }
                if (expanded && chrome) {
                    VerticalDivider(color = YoyoTheme.colors.divider)
                    Box(Modifier.width(YoyoTheme.spacing.xxl * DETAIL_PANE_STEPS).fillMaxHeight()) {
                        CompositionLocalProvider(LocalNavMotion provides paneMotion) {
                        NavHost(
                            pane, startDestination = PANE_EMPTY,
                            enterTransition = { yoyoEnter(paneMotion, motion.short) },
                            exitTransition = { yoyoExit(paneMotion, motion.short) },
                            popEnterTransition = { yoyoPopEnter(paneMotion, motion.short) },
                            popExitTransition = { yoyoPopExit(paneMotion, motion.short) },
                        ) {
                            yoyoComposable(PANE_EMPTY) { YoyoEmptyState(stringResource(R.string.pane_empty)) }
                            yoyoComposable(
                                Routes.EVENT_DETAIL,
                                arguments = listOf(navArgument("id") { type = NavType.StringType }, navArgument("occ") { type = NavType.StringType; nullable = true; defaultValue = null }),
                            ) { EventDetailScreen(onClose = { pane.popBackStack(PANE_EMPTY, false) }) }
                        }
                        }
                    }
                }
            }
        }
        quick?.let { (key, date) ->
            androidx.compose.runtime.key(key) { QuickCreateSheet(date, onDismiss = { quick = null }) }
        }
    }
}

private const val DETAIL_PANE_STEPS = 12

@Composable
private fun TopBar(route: String?, save: SaveState, today: LocalDate, dark: Boolean, onToggleTheme: (Offset) -> Unit, onSearch: () -> Unit) {
    val title = TABS.firstOrNull { it.route == route }?.label?.let { stringResource(it) }.orEmpty()
    YoyoTopBar(title, subtitle = dateText().mdw(today)) {
        when (save) {
            // W9-01c: the save state is a small capsule.
            SaveState.SAVING -> YoyoCapsule(CapsuleSize.SMALL) { Text(stringResource(R.string.save_saving), maxLines = 1) }
            SaveState.SAVED -> YoyoCapsule(CapsuleSize.SMALL, tone = BadgeTone.PRIMARY) { Text(stringResource(R.string.save_saved), maxLines = 1) }
            SaveState.SAVE_FAILED -> YoyoCapsule(CapsuleSize.SMALL, tone = BadgeTone.DANGER) { Text(stringResource(R.string.save_failed), maxLines = 1) }
        }
        // W9-01e: light / dark capsule on the home page's top bar.
        if (route == Routes.TODAY) {
            Spacer(Modifier.width(YoyoTheme.spacing.s))
            YoyoThemeToggle(dark, onToggleTheme)
        }
        IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.top_search)) }
    }
}
