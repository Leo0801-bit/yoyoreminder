package com.yoyo.reminder.feature.timetable

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoyo.reminder.core.domain.timetable.CourseOccurrence
import com.yoyo.reminder.core.domain.timetable.CourseScheduler
import com.yoyo.reminder.core.domain.timetable.CourseStatus
import com.yoyo.reminder.core.domain.workday.DayKind
import com.yoyo.reminder.core.ui.component.LocalBottomBarInset
import com.yoyo.reminder.core.ui.component.BadgeTone
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.CardEmphasis
import com.yoyo.reminder.core.ui.component.YoyoBadge
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoEmptyState
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoSkeleton
import com.yoyo.reminder.core.ui.component.YoyoSwitchRow
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import java.time.DayOfWeek
import kotlin.math.roundToInt

private const val COURSE_LONG_PRESS_MS = 500L
private const val BLOCK_ALPHA = 0.18f

private data class CourseDrag(val occ: CourseOccurrence, val pos: Offset, val weekday: DayOfWeek?, val section: Int?)

/** Course timetable, week view (page 9). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimetableScreen(vm: TimetableViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val text = dateText()
    var menu by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<CourseOccurrence?>(null) }
    var drag by remember { mutableStateOf<CourseDrag?>(null) }
    var dropped by remember { mutableStateOf<CourseDrag?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(refreshing) { if (refreshing) { vm.refresh(); refreshing = false } }
    val d = s.data
    val semester = d?.semester

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refreshing = true }, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.m).padding(bottom = LocalBottomBarInset.current)) {
            Row(Modifier.fillMaxWidth().padding(top = YoyoTheme.spacing.s), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(semester?.name ?: stringResource(R.string.tt_empty), style = YoyoTheme.type.title, color = YoyoTheme.colors.textPrimary)
                    if (semester != null) {
                        Text(
                            (s.week?.let { stringResource(R.string.tt_week, it, semester.totalWeeks) } ?: stringResource(R.string.tt_out_of_term)) + " · " + stringResource(R.string.tt_from, text.md(s.monday)),
                            style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary,
                        )
                    }
                }
                if (semester != null) {
                    IconButton(onClick = { vm.shiftWeek(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.tt_prev)) }
                    YoyoButton(stringResource(R.string.tt_this_week), vm::thisWeek, variant = ButtonVariant.TEXT)
                    IconButton(onClick = { vm.shiftWeek(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.tt_next)) }
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.tt_menu)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.tt_menu_semesters)) }, onClick = { menu = false; nav.open(Routes.SEMESTERS) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.tt_menu_import)) }, onClick = { menu = false; nav.open(Routes.IMPORT) })
                    }
                }
            }
            when {
                s.loading -> YoyoSkeleton(Modifier.fillMaxWidth().height(YoyoTheme.spacing.xxl * 12))
                semester == null -> YoyoCard(Modifier.padding(top = YoyoTheme.spacing.l)) {
                    YoyoEmptyState(stringResource(R.string.tt_empty), icon = Icons.Outlined.School) {
                        YoyoButton(stringResource(R.string.tt_import), { nav.open(Routes.IMPORT) })
                        YoyoButton(stringResource(R.string.tt_manual), { nav.open(Routes.SEMESTERS) }, variant = ButtonVariant.OUTLINED)
                    }
                }
                d.semesterSections.isEmpty() -> YoyoCard(Modifier.padding(top = YoyoTheme.spacing.l)) {
                    YoyoEmptyState(stringResource(R.string.tt_no_sections)) { YoyoButton(stringResource(R.string.tt_config_sections), { nav.open(Routes.SEMESTERS) }) }
                }
                else -> {
                    s.schedule?.datesNeedingSelection?.forEach { date ->
                        YoyoCard(Modifier.padding(top = YoyoTheme.spacing.s), emphasis = CardEmphasis.WARNING) {
                            Column(Modifier.padding(YoyoTheme.spacing.m)) {
                                Text(stringResource(R.string.tt_follow_pick, text.mdw(date)), style = YoyoTheme.type.body, color = YoyoTheme.colors.onWarningContainer)
                                YoyoChipFlow { DayOfWeek.entries.take(WORK_DAYS).forEach { w -> YoyoChip(text.weekday(w), false, { vm.follow(date, w) }) } }
                            }
                        }
                    }
                    Grid(s, drag, onCell = { day, section -> nav.open(Routes.courseEdit(null, day.value, section)) }, onCourse = { selected = it },
                        onDragStart = { o, p -> drag = CourseDrag(o, p, null, null) },
                        onDragMove = { p, w, sec -> drag = drag?.copy(pos = p, weekday = w, section = sec) },
                        onDragEnd = { drag?.takeIf { it.weekday != null && it.section != null }?.let { dropped = it }; drag = null },
                    )
                    if (drag != null) Text(stringResource(R.string.tt_drag_hint), style = YoyoTheme.type.caption, color = YoyoTheme.colors.primary)
                    YoyoCard(Modifier.padding(top = YoyoTheme.spacing.m)) {
                        YoyoSwitchRow(stringResource(R.string.tt_follow), d.followShiftedWorkdays, vm::setFollow, subtitle = stringResource(R.string.tt_follow_desc))
                        if (s.conflicts.isNotEmpty()) {
                            val names = d.courses.associate { it.id to it.name }
                            YoyoListRow(
                                stringResource(R.string.tt_conflicts, s.conflicts.size),
                                subtitle = s.conflicts.take(MAX_CONFLICT_LINES).joinToString("；") { (a, b) -> "${names[a.courseId]} / ${names[b.courseId]}" },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(YoyoTheme.spacing.xxl * 3))
        }
    }

    selected?.let { o -> CourseDialog(o, s, onDismiss = { selected = null }, onCancel = { vm.toggleCancel(o.courseId, o.dateLocal); selected = null }, onEdit = { selected = null; nav.open(Routes.courseEdit(o.slotId)) }) }
    dropped?.let { dr ->
        val name = d?.courses?.firstOrNull { it.id == dr.occ.courseId }?.name.orEmpty()
        YoyoDialog(
            stringResource(R.string.tt_move_title, name, text.weekday(dr.weekday!!), dr.section!!), onDismiss = { dropped = null },
            confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel), onConfirm = { dropped = null },
        ) {
            YoyoButton(stringResource(R.string.tt_move_once), { vm.moveOnce(dr.occ, dr.weekday, dr.section); dropped = null }, Modifier.fillMaxWidth(), variant = ButtonVariant.OUTLINED)
            YoyoButton(stringResource(R.string.tt_move_forever), { vm.moveForever(dr.occ, dr.weekday, dr.section); dropped = null }, Modifier.fillMaxWidth(), variant = ButtonVariant.OUTLINED)
        }
    }
}

@Composable
private fun Grid(
    s: TimetableUiState,
    drag: CourseDrag?,
    onCell: (DayOfWeek, Int) -> Unit,
    onCourse: (CourseOccurrence) -> Unit,
    onDragStart: (CourseOccurrence, Offset) -> Unit,
    onDragMove: (Offset, DayOfWeek?, Int?) -> Unit,
    onDragEnd: () -> Unit,
) {
    val d = s.data ?: return
    val text = dateText()
    val sections = d.semesterSections
    val names = d.courses.associateBy { it.id }
    val base = LocalViewConfiguration.current
    val config = remember(base) { object : ViewConfiguration by base { override val longPressTimeoutMillis: Long = COURSE_LONG_PRESS_MS } }
    YoyoCard(Modifier.padding(top = YoyoTheme.spacing.s)) {
        Column(Modifier.padding(YoyoTheme.spacing.xs)) {
            Row(Modifier.fillMaxWidth()) {
                Spacer(Modifier.width(YoyoTheme.spacing.gridLabel))
                (0 until TimetableViewModel.DAYS_PER_WEEK).forEach { i ->
                    val day = s.monday.plusDays(i.toLong())
                    val kind = s.dayKinds[day]
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(YoyoTheme.radius.small)).background(if (day == s.today) YoyoTheme.colors.primaryContainer else Color.Transparent).padding(vertical = YoyoTheme.spacing.xs),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(text.weekdayShort(day.dayOfWeek), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textPrimary)
                        Text(day.dayOfMonth.toString(), style = YoyoTheme.type.label, color = YoyoTheme.colors.textSecondary)
                        when (kind) {
                            DayKind.LEGAL_HOLIDAY -> YoyoBadge(stringResource(R.string.tt_badge_off), BadgeTone.HOLIDAY)
                            DayKind.SHIFTED_WORKDAY -> YoyoBadge(stringResource(R.string.tt_badge_work), BadgeTone.WORKDAY)
                            else -> Unit
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val density = LocalDensity.current
                val colW = (maxWidth - YoyoTheme.spacing.gridLabel) / TimetableViewModel.DAYS_PER_WEEK
                val rowPx = with(density) { YoyoTheme.spacing.gridRow.toPx() }
                val colPx = with(density) { colW.toPx() }
                val timePx = with(density) { YoyoTheme.spacing.gridLabel.toPx() }
                fun cellAt(p: Offset): Pair<DayOfWeek?, Int?> {
                    val col = ((p.x - timePx) / colPx).toInt()
                    val row = (p.y / rowPx).toInt()
                    return DayOfWeek.entries.getOrNull(col) to sections.getOrNull(row)?.index
                }
                CompositionLocalProvider(LocalViewConfiguration provides config) {
                    Row(
                        Modifier.fillMaxWidth().height(YoyoTheme.spacing.gridRow * sections.size).pointerInput(s.placed) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { p ->
                                    val (w, sec) = cellAt(p)
                                    val day = w?.let { s.monday.plusDays((it.value - 1).toLong()) }
                                    s.placed[day].orEmpty().firstOrNull { sec != null && sec in it.occ.sections && it.occ.status == CourseStatus.SCHEDULED }?.let { onDragStart(it.occ, p) }
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    val p = (drag?.pos ?: change.position) + amount
                                    val (w, sec) = cellAt(p)
                                    onDragMove(p, w, sec)
                                },
                                onDragEnd = onDragEnd,
                                onDragCancel = onDragEnd,
                            )
                        },
                    ) {
                        Column(Modifier.width(YoyoTheme.spacing.gridLabel)) {
                            sections.forEach { sec ->
                                Column(Modifier.height(YoyoTheme.spacing.gridRow).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Text(sec.index.toString(), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textPrimary)
                                    Text(text.time(s.monday.atTime(sec.startLocal)), style = YoyoTheme.type.label, color = YoyoTheme.colors.textSecondary)
                                }
                            }
                        }
                        (0 until TimetableViewModel.DAYS_PER_WEEK).forEach { i ->
                            val day = s.monday.plusDays(i.toLong())
                            Box(Modifier.width(colW).fillMaxHeight()) {
                                val emptyLabel = text.weekday(day.dayOfWeek)
                                sections.forEach { sec ->
                                    val a11y = stringResource(R.string.tt_a11y_cell, emptyLabel, sec.index)
                                    Box(
                                        Modifier.offset(y = YoyoTheme.spacing.gridRow * (sec.index - 1)).height(YoyoTheme.spacing.gridRow).fillMaxWidth()
                                            .clickable { onCell(day.dayOfWeek, sec.index) }.semantics { contentDescription = a11y },
                                    )
                                }
                                s.placed[day].orEmpty().forEach { p -> CourseBlock(p, names[p.occ.courseId]?.name.orEmpty(), Color(names[p.occ.courseId]?.color ?: 0), colW, onCourse) }
                                if (drag != null && drag.weekday == day.dayOfWeek && drag.section != null) {
                                    Box(Modifier.offset(y = YoyoTheme.spacing.gridRow * (drag.section - 1)).height(YoyoTheme.spacing.gridRow).fillMaxWidth().clip(RoundedCornerShape(YoyoTheme.radius.small)).background(YoyoTheme.colors.accentContainer))
                                }
                            }
                        }
                    }
                }
                drag?.let { dr ->
                    Box(
                        Modifier.offset { IntOffset(dr.pos.x.roundToInt(), dr.pos.y.roundToInt()) }.clip(RoundedCornerShape(YoyoTheme.radius.small))
                            .background(YoyoTheme.colors.primary).padding(horizontal = YoyoTheme.spacing.s, vertical = YoyoTheme.spacing.xs),
                    ) { Text(names[dr.occ.courseId]?.name.orEmpty(), style = YoyoTheme.type.caption, color = YoyoTheme.colors.onPrimary, maxLines = 1) }
                }
            }
        }
    }
}

@Composable
private fun CourseBlock(p: Placed, name: String, color: Color, colW: androidx.compose.ui.unit.Dp, onClick: (CourseOccurrence) -> Unit) {
    val o = p.occ
    val cancelled = o.status != CourseStatus.SCHEDULED
    val laneW = colW / p.lanes
    Column(
        Modifier
            .offset(x = laneW * p.lane, y = YoyoTheme.spacing.gridRow * (o.sections.first - 1))
            .width(laneW)
            .height(YoyoTheme.spacing.gridRow * (o.sections.last - o.sections.first + 1))
            .padding(YoyoTheme.spacing.xs / 2)
            .clip(RoundedCornerShape(YoyoTheme.radius.small))
            .background(if (cancelled) YoyoTheme.colors.surfaceSunken else color.copy(alpha = BLOCK_ALPHA))
            .clickable { onClick(o) }
            .padding(YoyoTheme.spacing.xs),
    ) {
        Text(name, style = YoyoTheme.type.label, color = if (cancelled) YoyoTheme.colors.textSecondary else YoyoTheme.colors.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text(if (cancelled) stringResource(R.string.tt_cancelled) else o.location, style = YoyoTheme.type.label, color = YoyoTheme.colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CourseDialog(o: CourseOccurrence, s: TimetableUiState, onDismiss: () -> Unit, onCancel: () -> Unit, onEdit: () -> Unit) {
    val d = s.data ?: return
    val course = d.courses.firstOrNull { it.id == o.courseId } ?: return
    val text = dateText()
    YoyoDialog(course.name, onDismiss = onDismiss, confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_close), onConfirm = onDismiss) {
        Text(CourseScheduler.reminderText(course, o), style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary)
        if (course.teacher.isNotBlank()) Text(stringResource(R.string.tt_teacher, course.teacher), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
        Text(stringResource(R.string.tt_week_no, text.mdw(o.dateLocal), o.weekNo), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
        d.slots.firstOrNull { it.id == o.slotId }?.let { Text(stringResource(R.string.tt_weeks, it.weekPattern), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary) }
        Text(
            when (o.status) {
                CourseStatus.CANCELLED_HOLIDAY -> stringResource(R.string.tt_status_holiday)
                CourseStatus.CANCELLED_BY_USER -> stringResource(R.string.tt_status_cancelled)
                CourseStatus.MOVED_AWAY -> stringResource(R.string.tt_status_moved)
                CourseStatus.SCHEDULED -> if (o.remind) stringResource(R.string.tt_status_remind, course.leadMinutes.joinToString("/")) else stringResource(R.string.tt_status_back_to_back)
            },
            style = YoyoTheme.type.caption, color = YoyoTheme.colors.primary,
        )
        if (o.status != CourseStatus.CANCELLED_HOLIDAY) {
            YoyoButton(stringResource(if (o.status == CourseStatus.CANCELLED_BY_USER) R.string.tt_restore_once else R.string.tt_cancel_once), onCancel, Modifier.fillMaxWidth(), variant = ButtonVariant.OUTLINED)
        }
        if (!o.slotId.endsWith("-moved")) YoyoButton(stringResource(R.string.tt_edit), onEdit, Modifier.fillMaxWidth(), variant = ButtonVariant.OUTLINED)
    }
}

private const val WORK_DAYS = 5
private const val MAX_CONFLICT_LINES = 3
