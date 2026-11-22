package com.yoyo.reminder.app

import android.content.Intent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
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
class ShellViewModel @Inject constructor(private val repo: Repository) : ViewModel() {
    val saveState = repo.saveState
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
fun AppShell(consented: Boolean, appScope: CoroutineScope, links: MutableStateFlow<Intent?>, onConsented: () -> Unit, vm: ShellViewModel = hiltViewModel()) {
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
    val pendingLink by links.collectAsStateWithLifecycle()
    val motion = YoyoTheme.motion
    val backdrop = rememberGlassBackdrop()
    // Page motion for the glass on the pages (cards, buttons): scroll and page transitions switch the aberration on.
    val glassMotion = rememberGlassMotion()

    // Notification, widget and digest deep links (R26.10, R33): the back stack starts at home.
    LaunchedEffect(pendingLink, consented) {
        val intent = pendingLink ?: return@LaunchedEffect
        if (!consented) return@LaunchedEffect
        val uri = intent.data ?: return@LaunchedEffect
        when (uri.host) {
            "event" -> uri.lastPathSegment?.let { id -> navigator.openEvent(id, uri.getQueryParameter("occ")?.takeIf { it.isNotBlank() }?.let(LocalDateTime::parse)) }
            "today" -> navigator.openTab(Routes.TODAY)
            "new" -> navigator.quickCreate(vm.today)
            "makeup" -> navigator.open(Routes.MAKEUP)
        }
        links.value = null
    }

    CompositionLocalProvider(LocalNavigator provides navigator, LocalSnackbar provides snackbar, LocalAppScope provides appScope) {
        Scaffold(
            containerColor = YoyoTheme.colors.background,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = { if (chrome) TopBar(route, save, vm.today) { navigator.open(Routes.SEARCH) } },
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
                    CompositionLocalProvider(LocalBottomBarInset provides if (floating) LiquidGlassBarReserve else 0.dp) {
                        Box(
                            Modifier.fillMaxSize().glassMotionSource(glassMotion).glassBackdropSource(backdrop)
                                .glassAmbient(YoyoTheme.colors.background, YoyoTheme.colors.isDark),
                        ) {
                    val transition = remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(route) {
                        // A page transition is motion too: aberration while it runs, off when it ends.
                        if (transition.value != null && transition.value != route) glassMotion.kick(TRANSITION_ENERGY, vertical = false, dir = 1f, holdMs = motion.short.toLong())
                        transition.value = route
                    }
                    CompositionLocalProvider(LocalGlassMotion provides glassMotion) {
                    NavHost(
                        main, startDestination = if (consented) Routes.TODAY else Routes.PRIVACY,
                        enterTransition = { fadeIn(tween(motion.short, easing = motion.easing)) },
                        exitTransition = { fadeOut(tween(motion.short, easing = motion.easing)) },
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
                    if (floating) {
                        LiquidGlassBar(
                            tabs = TABS.map { GlassTab(stringResource(it.label), it.icon, it.selected) },
                            selected = TABS.indexOfFirst { it.route == route }.coerceAtLeast(0),
                            onSelect = { navigator.openTab(TABS[it].route) },
                            actionIcon = Icons.Filled.Add,
                            actionLabel = stringResource(R.string.top_new),
                            onAction = { navigator.quickCreate(vm.today) },
                            backdrop = backdrop,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = YoyoTheme.spacing.l).padding(bottom = LiquidGlass.BOTTOM_MARGIN - LiquidGlass.LENS_OVERFLOW),
                        )
                    }
                }
                if (expanded && chrome) {
                    VerticalDivider(color = YoyoTheme.colors.divider)
                    Box(Modifier.width(YoyoTheme.spacing.xxl * DETAIL_PANE_STEPS).fillMaxHeight()) {
                        NavHost(pane, startDestination = PANE_EMPTY) {
                            composable(PANE_EMPTY) { YoyoEmptyState(stringResource(R.string.pane_empty)) }
                            composable(
                                Routes.EVENT_DETAIL,
                                arguments = listOf(navArgument("id") { type = NavType.StringType }, navArgument("occ") { type = NavType.StringType; nullable = true; defaultValue = null }),
                            ) { EventDetailScreen(onClose = { pane.popBackStack(PANE_EMPTY, false) }) }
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
private const val TRANSITION_ENERGY = 0.7f

@Composable
private fun TopBar(route: String?, save: SaveState, today: LocalDate, onSearch: () -> Unit) {
    val title = TABS.firstOrNull { it.route == route }?.label?.let { stringResource(it) }.orEmpty()
    YoyoTopBar(title, subtitle = dateText().mdw(today)) {
        when (save) {
            SaveState.SAVING -> YoyoBadge(stringResource(R.string.save_saving))
            SaveState.SAVED -> YoyoBadge(stringResource(R.string.save_saved), BadgeTone.PRIMARY)
            SaveState.SAVE_FAILED -> YoyoBadge(stringResource(R.string.save_failed), BadgeTone.DANGER)
        }
        IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.top_search)) }
    }
}
