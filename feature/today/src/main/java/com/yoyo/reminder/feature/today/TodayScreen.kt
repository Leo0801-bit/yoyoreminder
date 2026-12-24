package com.yoyo.reminder.feature.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import com.yoyo.reminder.core.ui.component.GlassDragPiece
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoyo.reminder.core.data.agenda.AgendaEntry
import com.yoyo.reminder.core.data.platform.PlatformHealth
import com.yoyo.reminder.core.domain.compliance.DegradationMatrix
import com.yoyo.reminder.core.domain.home.BannerIssue
import com.yoyo.reminder.core.domain.home.BannerSelector
import com.yoyo.reminder.core.domain.timetable.CourseStatus
import com.yoyo.reminder.core.domain.workday.DayKind
import com.yoyo.reminder.core.model.SaveState
import com.yoyo.reminder.core.model.SourceType
import com.yoyo.reminder.core.ui.component.LocalBottomBarInset
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.CardEmphasis
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.SourceMark
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoRowStack
import com.yoyo.reminder.core.ui.component.YoyoGlassRow
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoEmptyState
import com.yoyo.reminder.core.ui.component.YoyoEntryRow
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoSkeletonList
import com.yoyo.reminder.core.ui.component.YoyoStat
import com.yoyo.reminder.core.ui.component.rememberOnResume
import com.yoyo.reminder.core.ui.component.undoBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.LocalChinaFeatures
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import kotlinx.coroutines.launch
import java.time.Duration

/** Home / today plan (page 2, PRD 30.2). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(vm: TodayViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val health = rememberOnResume { PlatformHealth.read(context, null) }
    val forceStopped = remember { PlatformHealth.lastExitWasForceStop(context) }
    var actionsFor by remember { mutableStateOf<AgendaEntry?>(null) }
    var weekOpen by rememberSaveable { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val text = dateText()
    val deletedMsg = stringResource(R.string.today_deleted, "%s")
    val undoLabel = stringResource(com.yoyo.reminder.core.ui.R.string.ui_undo)
    val expiredMsg = stringResource(R.string.today_undo_expired)

    val issues = DegradationMatrix.evaluate(health.dependencies(s.holidayDataFresh, forceStopped)).banners.toMutableSet()
    if (s.saveState == SaveState.SAVE_FAILED) issues += BannerIssue.DATA_ERROR
    val banner = BannerSelector.select(issues)

    LaunchedEffect(refreshing) { if (refreshing) { vm.refresh(); refreshing = false } }

    fun delete(e: AgendaEntry) {
        val occ = e.event ?: return
        val undo = vm.delete(occ)
        scope.launch { if (snackbar.undoBar(deletedMsg.replace("%s", e.plan.title), undoLabel) && !vm.undo(undo)) snackbar.showSnackbar(expiredMsg) }
    }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refreshing = true }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = YoyoTheme.spacing.l, end = YoyoTheme.spacing.l, bottom = maxOf(YoyoTheme.spacing.xxl * 3, LocalBottomBarInset.current + YoyoTheme.spacing.l))) {
            banner.shown?.let { issue -> item { Banner(issue, banner.moreCount, onRetry = vm::retrySave) { nav.openTab(Routes.SETTINGS) } } }
            item { Header(s) }
            // Only misses not seen yet keep the banner up; opening 补课列表 or closing it folds it away (the stat stays).
            if (s.missedUnseen.isNotEmpty()) {
                item {
                    val untitled = stringResource(R.string.makeup_untitled)
                    YoyoCard(Modifier.padding(top = YoyoTheme.spacing.m), emphasis = CardEmphasis.WARNING, onClick = { nav.open(Routes.MAKEUP) }) {
                        YoyoListRow(
                            title = stringResource(R.string.today_missed_title, s.missedUnseen.size),
                            subtitle = s.missedUnseen.take(3).joinToString("、") { it.title.ifBlank { untitled } },
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.today_missed_action), style = YoyoTheme.type.caption, color = YoyoTheme.colors.primary)
                                    IconButton(onClick = vm::dismissMissedBanner) {
                                        Icon(Icons.Outlined.Close, contentDescription = stringResource(com.yoyo.reminder.core.ui.R.string.ui_close), tint = YoyoTheme.colors.textSecondary)
                                    }
                                }
                            },
                        )
                    }
                }
            }
            if (s.showOnboarding) item { Onboarding(onFirst = { nav.quickCreate(s.today) }, onImport = { nav.open(Routes.IMPORT) }, onHoliday = vm::enableHolidays, onSkip = { vm.dismissOnboarding() }) }
            val plan = s.plan
            if (plan == null) {
                item { YoyoSkeletonList(modifier = Modifier.padding(top = YoyoTheme.spacing.l)) }
            } else {
                item { Stats(s) }
                if (plan.all.isEmpty()) {
                    item {
                        YoyoCard(Modifier.padding(top = YoyoTheme.spacing.l)) {
                            YoyoEmptyState(stringResource(R.string.today_empty), icon = Icons.Outlined.Inbox) {
                                YoyoButton(stringResource(R.string.today_new), { nav.quickCreate(s.today) })
                            }
                        }
                    }
                }
                listOf(
                    R.string.today_section_all_day to plan.allDay,
                    R.string.today_section_untimed to plan.untimed,
                    R.string.today_section_timed to plan.timed,
                ).filter { it.second.isNotEmpty() }.forEach { (title, items) ->
                    item { YoyoSectionHeader(stringResource(title)) }
                    item {
                        // W9-01b: every entry its own capsule glass, 8 dp apart.
                        YoyoRowStack {
                            items.mapNotNull { s.entries[it] }.forEach { e ->
                                YoyoGlassRow {
                                    SwipeRow(e, onComplete = { e.event?.let(vm::toggleDone) }, onMore = { actionsFor = e }) {
                                        Entry(e, onToggle = e.event?.let { o -> { vm.toggleDone(o) } }) { open(e, nav) }
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    YoyoSectionHeader(stringResource(R.string.today_section_week)) {
                        IconButton(onClick = { weekOpen = !weekOpen }) { Icon(if (weekOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = stringResource(R.string.today_section_week)) }
                    }
                }
                item {
                    YoyoRowStack {
                        s.week.forEach { (date, entries) ->
                            YoyoGlassRow {
                                YoyoListRow(
                                    title = text.relativeDay(date, s.today), subtitle = if (weekOpen) null else entries.take(3).joinToString("、") { it.plan.title },
                                    trailing = { Text(stringResource(R.string.today_week_count, entries.size), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary) },
                                )
                            }
                            if (weekOpen) entries.forEach { e -> YoyoGlassRow { Entry(e, compact = true) { open(e, nav) } } }
                        }
                    }
                }
            }
        }
    }

    actionsFor?.let { e ->
        val occ = e.event
        YoyoDialog(
            title = stringResource(R.string.today_actions_title, e.plan.title), onDismiss = { actionsFor = null },
            confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_close), onConfirm = { actionsFor = null },
        ) {
            YoyoButton(stringResource(R.string.today_action_open), { actionsFor = null; open(e, nav) }, variant = ButtonVariant.TEXT)
            if (occ != null) {
                YoyoButton(stringResource(R.string.today_action_postpone_hour), { vm.postpone(occ, Duration.ofHours(1)); actionsFor = null }, variant = ButtonVariant.TEXT, icon = Icons.Outlined.Schedule)
                YoyoButton(stringResource(R.string.today_action_postpone_day), { vm.postpone(occ, Duration.ofDays(1)); actionsFor = null }, variant = ButtonVariant.TEXT)
                if (occ.event.ruleKind != com.yoyo.reminder.core.model.RuleKind.NONE) YoyoButton(stringResource(R.string.today_action_skip), { vm.skip(occ); actionsFor = null }, variant = ButtonVariant.TEXT)
                YoyoButton(stringResource(R.string.today_action_delete), { actionsFor = null; delete(e) }, variant = ButtonVariant.TEXT, icon = Icons.Outlined.Delete)
            }
            e.holiday?.let { h -> YoyoButton(stringResource(R.string.today_action_skip), { vm.muteHoliday(h.key); actionsFor = null }, variant = ButtonVariant.TEXT) }
        }
    }
}

private fun open(e: AgendaEntry, nav: com.yoyo.reminder.core.ui.nav.AppNavigator) {
    when {
        e.event != null -> nav.openEvent(e.event!!.event.id, e.event!!.originalLocal)
        e.course != null -> nav.open(Routes.courseEdit(e.course!!.slotId))
        e.holiday != null -> nav.open(Routes.holidaySettings(e.holiday!!.category.name))
    }
}

@Composable
private fun Header(s: TodayUiState) {
    val text = dateText()
    val chinaFeatures = LocalChinaFeatures.current
    val greet = stringResource(
        when (s.hour) { in 5..10 -> R.string.today_greet_morning; in 11..13 -> R.string.today_greet_noon; in 14..17 -> R.string.today_greet_afternoon; else -> R.string.today_greet_evening },
    )
    val kind = if (!chinaFeatures) {
        val weekend = s.today.dayOfWeek == java.time.DayOfWeek.SATURDAY || s.today.dayOfWeek == java.time.DayOfWeek.SUNDAY
        stringResource(if (weekend) R.string.today_kind_weekend else R.string.today_kind_workday)
    } else when (s.dayKind) {
        DayKind.LEGAL_HOLIDAY -> stringResource(R.string.today_kind_holiday, s.holidayName.orEmpty())
        DayKind.SHIFTED_WORKDAY -> stringResource(R.string.today_kind_shift)
        DayKind.WEEKEND -> stringResource(R.string.today_kind_weekend)
        DayKind.USER_DAY_OFF -> stringResource(R.string.today_kind_off)
        else -> stringResource(R.string.today_kind_workday)
    }
    Column(Modifier.padding(top = YoyoTheme.spacing.m)) {
        Text(greet, style = YoyoTheme.type.subtitle, color = YoyoTheme.colors.primary)
        Text(text.mdw(s.today), style = YoyoTheme.type.display, color = YoyoTheme.colors.textPrimary)
        val sub = if (chinaFeatures) stringResource(R.string.today_lunar_day, s.lunar, kind) else kind
        Text(sub, style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
    }
}

@Composable
private fun Stats(s: TodayUiState) {
    val events = s.entries.values.filter { it.event != null }
    Row(Modifier.fillMaxWidth().padding(top = YoyoTheme.spacing.m), horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
        YoyoStat(events.count { !it.done }.toString(), stringResource(R.string.today_stat_todo), Modifier.weight(1f), highlight = true)
        YoyoStat(events.count { it.done }.toString(), stringResource(R.string.today_stat_done), Modifier.weight(1f))
        YoyoStat(s.entries.values.count { it.course != null && !it.plan.cancelled }.toString(), stringResource(R.string.today_stat_courses), Modifier.weight(1f))
        YoyoStat(s.missed24h.size.toString(), stringResource(R.string.today_stat_missed), Modifier.weight(1f))
    }
}

@Composable
private fun Banner(issue: BannerIssue, more: Int, onRetry: () -> Unit, onFix: () -> Unit) {
    val message = stringResource(
        when (issue) {
            BannerIssue.NOTIFICATIONS_OFF -> R.string.banner_notifications_off
            BannerIssue.EXACT_ALARM_OFF -> R.string.banner_exact_off
            BannerIssue.FORCE_STOPPED -> R.string.banner_force_stopped
            BannerIssue.DATA_ERROR, BannerIssue.SYNC_ERROR -> R.string.banner_data_error
            BannerIssue.CLOCK_SKEW -> R.string.banner_clock
            BannerIssue.HOLIDAY_DATA_OUTDATED -> R.string.banner_holiday_outdated
            else -> R.string.banner_info
        },
    )
    val danger = issue.group == com.yoyo.reminder.core.domain.home.BannerGroup.UNREACHABLE || issue == BannerIssue.DATA_ERROR
    YoyoCard(Modifier.padding(top = YoyoTheme.spacing.s), emphasis = if (danger) CardEmphasis.DANGER else CardEmphasis.WARNING) {
        YoyoListRow(
            title = message,
            subtitle = if (more > 0) stringResource(com.yoyo.reminder.core.ui.R.string.ui_more_n, more) else null,
            leading = { Icon(Icons.Outlined.NotificationsOff, contentDescription = null, tint = YoyoTheme.colors.textPrimary) },
            trailing = {
                if (issue == BannerIssue.DATA_ERROR) YoyoButton(stringResource(R.string.banner_retry_save), onRetry, variant = ButtonVariant.TEXT)
                else YoyoButton(stringResource(R.string.banner_fix), onFix, variant = ButtonVariant.TEXT)
            },
        )
    }
}

@Composable
private fun Onboarding(onFirst: () -> Unit, onImport: () -> Unit, onHoliday: () -> Unit, onSkip: () -> Unit) {
    YoyoCard(Modifier.padding(top = YoyoTheme.spacing.m), emphasis = CardEmphasis.HIGHLIGHT) {
        Column(Modifier.padding(YoyoTheme.spacing.l), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
            Text(stringResource(R.string.today_onboard_title), style = YoyoTheme.type.subtitle, color = YoyoTheme.colors.onPrimaryContainer)
            Text(stringResource(R.string.today_onboard_body), style = YoyoTheme.type.caption, color = YoyoTheme.colors.onPrimaryContainer)
            YoyoButton(stringResource(R.string.today_onboard_first), onFirst, Modifier.fillMaxWidth())
            YoyoButton(stringResource(R.string.today_onboard_import), onImport, Modifier.fillMaxWidth(), variant = ButtonVariant.OUTLINED)
            if (LocalChinaFeatures.current) {
                YoyoButton(stringResource(R.string.today_onboard_holiday), onHoliday, Modifier.fillMaxWidth(), variant = ButtonVariant.OUTLINED)
            }
            YoyoButton(stringResource(R.string.today_onboard_skip), onSkip, variant = ButtonVariant.TEXT)
        }
    }
}

@Composable
fun Entry(e: AgendaEntry, compact: Boolean = false, onToggle: (() -> Unit)? = null, onClick: () -> Unit) {
    val text = dateText()
    val p = e.plan
    val leading = when {
        p.allDay -> stringResource(R.string.today_all_day)
        p.dateOnly -> stringResource(R.string.today_untimed)
        else -> text.time(p.startLocal)
    }
    val source = when (p.sourceType) { SourceType.EVENT -> SourceMark.EVENT; SourceType.COURSE -> SourceMark.COURSE; SourceType.HOLIDAY -> SourceMark.HOLIDAY }
    val sourceLabel = stringResource(
        when (source) {
            SourceMark.EVENT -> R.string.today_source_event
            SourceMark.COURSE -> if (p.cancelled) R.string.today_source_cancelled else R.string.today_source_course
            SourceMark.HOLIDAY -> R.string.today_source_holiday
        },
    )
    val subtitle = when {
        e.course != null -> listOfNotNull(
            e.course!!.location.takeIf { it.isNotBlank() },
            if (e.course!!.status != CourseStatus.SCHEDULED) stringResource(R.string.today_course_cancelled) else null,
        ).joinToString(" · ")
        e.event != null -> listOf(e.listName, e.note).filter { it.isNotBlank() }.joinToString(" · ")
        else -> ""
    }
    YoyoEntryRow(
        title = p.title, subtitle = if (compact) "" else subtitle, leading = leading, leadingSub = e.course?.let { text.time(it.endLocal) },
        color = androidx.compose.ui.graphics.Color(e.color), done = e.done, muted = p.cancelled,
        source = if (compact) null else source, sourceLabel = sourceLabel, onToggle = onToggle, onClick = onClick,
    )
}

/** Right swipe completes, left swipe opens the postpone/delete actions; both need 40% of the width (22.4). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeRow(e: AgendaEntry, onComplete: () -> Unit, onMore: () -> Unit, content: @Composable () -> Unit) {
    if (e.event == null) {
        content()
        return
    }
    val completeLabel = stringResource(com.yoyo.reminder.core.ui.R.string.ui_mark_done)
    val moreLabel = stringResource(R.string.today_action_postpone_hour)
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { v ->
            when (v) {
                SwipeToDismissBoxValue.StartToEnd -> onComplete()
                SwipeToDismissBoxValue.EndToStart -> onMore()
                SwipeToDismissBoxValue.Settled -> Unit
            }
            false // the row stays; the action happened
        },
        positionalThreshold = { total -> total * SWIPE_THRESHOLD },
    )
    SwipeToDismissBox(
        state = state,
        modifier = Modifier.semantics {
            customActions = listOf(CustomAccessibilityAction(completeLabel) { onComplete(); true }, CustomAccessibilityAction(moreLabel) { onMore(); true })
        },
        backgroundContent = {
            if (state.dismissDirection == SwipeToDismissBoxValue.Settled) return@SwipeToDismissBox
            val toEnd = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            Box(
                Modifier.fillMaxSize().background(if (toEnd) YoyoTheme.colors.primaryContainer else YoyoTheme.colors.warningContainer).padding(horizontal = YoyoTheme.spacing.l),
                contentAlignment = if (toEnd) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Text(if (toEnd) completeLabel else moreLabel, style = YoyoTheme.type.caption, color = YoyoTheme.colors.textPrimary)
            }
        },
    ) {
        GlassDragPiece(active = { state.dismissDirection != SwipeToDismissBoxValue.Settled }, offset = { runCatching { state.requireOffset() }.getOrDefault(0f) }) { content() }
    }
}

private const val SWIPE_THRESHOLD = 0.4f

