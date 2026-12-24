package com.yoyo.reminder.feature.calendar

import com.yoyo.reminder.core.ui.nav.yoyoComposable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import com.yoyo.reminder.core.data.agenda.AgendaEntry
import com.yoyo.reminder.core.data.agenda.EventOccurrence
import com.yoyo.reminder.core.domain.workday.DayKind
import com.yoyo.reminder.core.model.HolidayCategory
import com.yoyo.reminder.core.ui.component.LocalBottomBarInset
import com.yoyo.reminder.core.ui.component.BadgeTone
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.ColorDot
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoBadge
import com.yoyo.reminder.core.ui.component.CapsuleSize
import com.yoyo.reminder.core.ui.component.YoyoCapsule
import com.yoyo.reminder.core.ui.component.YoyoGlassRow
import com.yoyo.reminder.core.ui.component.YoyoRowStack
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoEmptyState
import com.yoyo.reminder.core.ui.component.YoyoEntryRow
import com.yoyo.reminder.core.ui.component.YoyoSheet
import com.yoyo.reminder.core.ui.component.YoyoSkeleton
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.LocalChinaFeatures
import com.yoyo.reminder.core.ui.text.LocalWeekStart
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.roundToInt

private const val LONG_PRESS_MS = 300L
private const val EDGE_FLIP_MS = 500L
private const val CELL_ASPECT = 0.72f
private const val MAX_MARKERS = 3
private const val SWIPE_FRACTION = 0.25f
private const val EDGE_FRACTION = 0.08f

private data class Drag(val occ: EventOccurrence, val pos: Offset, val over: LocalDate?)

/** Month calendar (page 3). */
@Composable
fun CalendarScreen(vm: CalendarViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val text = dateText()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var drag by remember { mutableStateOf<Drag?>(null) }
    var edge by remember { mutableStateOf(0) }
    var rescheduling by remember { mutableStateOf<EventOccurrence?>(null) }
    val movedMsg = stringResource(R.string.cal_moved, "%s")

    // Holding a drag at the left or right edge for 500 ms turns the month (22.4).
    LaunchedEffect(edge) {
        while (edge != 0) {
            delay(EDGE_FLIP_MS)
            if (edge != 0) vm.shift(edge.toLong())
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l).padding(bottom = LocalBottomBarInset.current)) {
        Row(Modifier.fillMaxWidth().padding(top = YoyoTheme.spacing.s), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(com.yoyo.reminder.core.ui.R.string.fmt_year_month, s.month.year, s.month.monthValue), style = YoyoTheme.type.title, color = YoyoTheme.colors.textPrimary)
                if (LocalChinaFeatures.current && s.lunarMonth.isNotBlank()) {
                    Text(stringResource(R.string.cal_lunar_month, s.lunarMonth), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                }
            }
            IconButton(onClick = { vm.shift(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.cal_prev)) }
            YoyoButton(stringResource(R.string.cal_today), vm::goToday, variant = ButtonVariant.TEXT)
            IconButton(onClick = { vm.shift(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.cal_next)) }
        }
        YoyoCard(Modifier.padding(top = YoyoTheme.spacing.s)) {
            Column(Modifier.padding(YoyoTheme.spacing.s)) {
                val startDow = LocalWeekStart.current
                Row(Modifier.fillMaxWidth()) {
                    (0 until 7).forEach { i ->
                        val dow = java.time.DayOfWeek.of(((startDow.value - 1 + i) % 7) + 1)
                        val isWeekend = dow == java.time.DayOfWeek.SATURDAY || dow == java.time.DayOfWeek.SUNDAY
                        Text(
                            text.weekdayShort(dow), Modifier.weight(1f), textAlign = TextAlign.Center, style = YoyoTheme.type.label,
                            color = if (isWeekend) YoyoTheme.colors.holiday else YoyoTheme.colors.textSecondary,
                        )
                    }
                }
                val cells = s.cells
                if (cells == null) {
                    YoyoSkeleton(Modifier.fillMaxWidth().height(YoyoTheme.spacing.xxl * 9))
                } else {
                    MonthGrid(
                        cells = cells, s = s, drag = drag,
                        onTap = { vm.select(it) },
                        onSwipe = { vm.shift(it) },
                        onDragStart = { d, pos -> cells.firstOrNull { it.date == d }?.movable?.firstOrNull()?.let { drag = Drag(it, pos, d) } },
                        onDragMove = { pos, over, width ->
                            drag = drag?.copy(pos = pos, over = over)
                            edge = when { pos.x < width * EDGE_FRACTION -> -1; pos.x > width * (1 - EDGE_FRACTION) -> 1; else -> 0 }
                        },
                        onDragEnd = {
                            val d = drag
                            drag = null
                            edge = 0
                            if (d?.over != null && d.over != d.occ.startLocal.toLocalDate()) {
                                vm.reschedule(d.occ, d.over)
                                scope.launch { snackbar.showSnackbar(movedMsg.replace("%s", text.mdw(d.over))) }
                            }
                        },
                    )
                }
                if (LocalChinaFeatures.current) {
                    Row(Modifier.padding(top = YoyoTheme.spacing.s), horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.m), verticalAlignment = Alignment.CenterVertically) {
                        YoyoBadge(stringResource(R.string.cal_badge_off), BadgeTone.HOLIDAY)
                        Text(stringResource(R.string.cal_legend_off), style = YoyoTheme.type.label, color = YoyoTheme.colors.textSecondary)
                        YoyoBadge(stringResource(R.string.cal_badge_work), BadgeTone.WORKDAY)
                        Text(stringResource(R.string.cal_legend_work), style = YoyoTheme.type.label, color = YoyoTheme.colors.textSecondary)
                    }
                }
                if (drag != null) Text(stringResource(R.string.cal_drag_hint), style = YoyoTheme.type.caption, color = YoyoTheme.colors.primary, modifier = Modifier.padding(top = YoyoTheme.spacing.xs))
            }
        }
        if (s.upcoming.isNotEmpty()) UpcomingHolidays(s.upcoming, onOpen = vm::focus)
        androidx.compose.foundation.layout.Spacer(Modifier.height(YoyoTheme.spacing.xxl * 3))
    }

    s.selected?.let { day ->
        DaySheet(day, s.dayEntries, onDismiss = { vm.select(null) }, onAdd = { vm.select(null); nav.quickCreate(day) }, onOpen = { e ->
            vm.select(null)
            when {
                e.event != null -> nav.openEvent(e.event!!.event.id, e.event!!.originalLocal)
                e.course != null -> nav.open(Routes.courseEdit(e.course!!.slotId))
                e.holiday != null -> nav.open(Routes.holidaySettings(e.holiday!!.category.name))
            }
        }, onReschedule = { rescheduling = it })
    }
    rescheduling?.let { occ -> RescheduleDialog(occ, onDismiss = { rescheduling = null }) { to -> vm.reschedule(occ, to); rescheduling = null; vm.select(null) } }
}

@Composable
private fun MonthGrid(
    cells: List<DayCell>,
    s: CalendarUiState,
    drag: Drag?,
    onTap: (LocalDate) -> Unit,
    onSwipe: (Long) -> Unit,
    onDragStart: (LocalDate, Offset) -> Unit,
    onDragMove: (Offset, LocalDate?, Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val base = LocalViewConfiguration.current
    val config = remember(base) {
        object : ViewConfiguration by base {
            override val longPressTimeoutMillis: Long = LONG_PRESS_MS
        }
    }
    val rows = cells.chunked(7).takeWhile { row -> row.any { it.inMonth } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val cellW = maxWidth / 7
        val cellH = cellW / CELL_ASPECT
        val cellHPx = with(density) { cellH.toPx() }
        fun dateAt(p: Offset): LocalDate? {
            val col = (p.x / (widthPx / 7)).toInt()
            val row = (p.y / cellHPx).toInt()
            return rows.getOrNull(row)?.getOrNull(col)?.date
        }
        CompositionLocalProvider(LocalViewConfiguration provides config) {
            Column(
                Modifier
                    .pointerInput(rows) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { p -> dateAt(p)?.let { onDragStart(it, p) } },
                            onDrag = { change, amount ->
                                change.consume()
                                val p = (drag?.pos ?: change.position) + amount
                                onDragMove(p, dateAt(p), widthPx)
                            },
                            onDragEnd = onDragEnd,
                            onDragCancel = onDragEnd,
                        )
                    }
                    .pointerInput(rows) {
                        var dx = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { dx = 0f },
                            onDragEnd = { if (abs(dx) > widthPx * SWIPE_FRACTION) onSwipe(if (dx < 0) 1 else -1) },
                            onHorizontalDrag = { _, d -> dx += d },
                        )
                    },
            ) {
                rows.forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { c -> Cell(c, c.date == s.today, c.date == drag?.over, Modifier.width(cellW).height(cellH)) { onTap(c.date) } }
                    }
                }
            }
        }
        drag?.let { d ->
            Box(
                Modifier.offset { IntOffset(d.pos.x.roundToInt(), d.pos.y.roundToInt()) }.clip(RoundedCornerShape(YoyoTheme.radius.small))
                    .background(YoyoTheme.colors.primary).padding(horizontal = YoyoTheme.spacing.s, vertical = YoyoTheme.spacing.xs),
            ) { Text(d.occ.event.title, style = YoyoTheme.type.caption, color = YoyoTheme.colors.onPrimary, maxLines = 1) }
        }
    }
}

@Composable
private fun Cell(c: DayCell, isToday: Boolean, hovered: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = YoyoTheme.colors
    val bg = when {
        hovered -> colors.accentContainer
        isToday -> colors.primaryContainer
        else -> Color.Transparent
    }
    val fg = when {
        !c.inMonth -> colors.textDisabled
        c.kind == DayKind.LEGAL_HOLIDAY || c.kind == DayKind.WEEKEND -> colors.holiday
        else -> colors.textPrimary
    }
    val a11y = stringResource(R.string.cal_a11y_day, dateText().mdw(c.date), c.markers.size)
    Box(modifier.padding(YoyoTheme.spacing.xs / 2).clip(RoundedCornerShape(YoyoTheme.radius.medium)).background(bg).clickable(onClick = onClick).semantics { contentDescription = a11y }) {
        Column(Modifier.fillMaxSize().padding(top = YoyoTheme.spacing.xs), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(c.date.dayOfMonth.toString(), style = YoyoTheme.type.subtitle, color = fg)
            Text(c.sub, style = YoyoTheme.type.label, color = if (c.festival && c.inMonth) colors.holiday else colors.textSecondary, maxLines = 1, overflow = TextOverflow.Clip)
            Row(horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.xs / 2), verticalAlignment = Alignment.CenterVertically) {
                // A narrow cell fits three dots, or two dots plus the overflow count; the count never wraps.
                val shown = if (c.markers.size > MAX_MARKERS) MAX_MARKERS - 1 else c.markers.size
                c.markers.take(shown).forEach { ColorDot(Color(it)) }
                if (c.markers.size > shown) Text(stringResource(R.string.cal_more, c.markers.size - shown), style = YoyoTheme.type.label, color = colors.textSecondary, maxLines = 1, softWrap = false)
            }
        }
        if (LocalChinaFeatures.current && c.inMonth && (c.kind == DayKind.LEGAL_HOLIDAY || c.kind == DayKind.SHIFTED_WORKDAY)) {
            YoyoBadge(
                stringResource(if (c.kind == DayKind.LEGAL_HOLIDAY) R.string.cal_badge_off else R.string.cal_badge_work),
                if (c.kind == DayKind.LEGAL_HOLIDAY) BadgeTone.HOLIDAY else BadgeTone.WORKDAY, Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

/** 近期节日: the next festivals as capsule glass rows (the same rows as the day list and home), tap opens the day. */
@Composable
private fun UpcomingHolidays(items: List<UpcomingHoliday>, onOpen: (LocalDate) -> Unit) {
    val text = dateText()
    YoyoSectionHeader(stringResource(R.string.cal_upcoming))
    YoyoRowStack {
        items.forEach { h ->
            val kind = stringResource(
                when {
                    h.legal -> R.string.cal_cat_legal
                    h.category == HolidayCategory.TRADITIONAL -> R.string.cal_cat_traditional
                    else -> R.string.cal_cat_solar
                },
            )
            val countdown = when (h.days) {
                0L -> stringResource(R.string.cal_upcoming_today)
                1L -> stringResource(R.string.cal_upcoming_tomorrow)
                else -> stringResource(R.string.cal_upcoming_days, h.days.toInt())
            }
            YoyoGlassRow {
                YoyoEntryRow(
                    title = h.name,
                    subtitle = stringResource(R.string.cal_upcoming_sub, kind, h.lunar),
                    leading = text.md(h.date),
                    leadingSub = text.weekday(h.date.dayOfWeek),
                    color = YoyoTheme.colors.holiday,
                    onClick = { onOpen(h.date) },
                    trailing = {
                        val tone = if (h.days == 0L) BadgeTone.HOLIDAY else BadgeTone.NEUTRAL
                        YoyoCapsule(CapsuleSize.SMALL, tone = tone) { Text(countdown, maxLines = 1) }
                    },
                )
            }
        }
    }
}

/** 当日列表 as a bottom sheet (22.2), with a non-gesture "改期" for each event (R40). */
@Composable
private fun DaySheet(day: LocalDate, entries: List<AgendaEntry>, onDismiss: () -> Unit, onAdd: () -> Unit, onOpen: (AgendaEntry) -> Unit, onReschedule: (EventOccurrence) -> Unit) {
    val text = dateText()
    val chinaFeatures = LocalChinaFeatures.current
    val dayTitle = if (chinaFeatures) {
        val lunar = com.yoyo.reminder.core.data.lunar.IcuLunarCalendar.fromSolar(day).let { com.yoyo.reminder.core.data.lunar.LunarText.full(it.month, it.day, it.leap) }
        stringResource(R.string.cal_day_title, text.mdw(day), lunar)
    } else {
        text.mdw(day)
    }
    YoyoSheet(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(dayTitle, style = YoyoTheme.type.subtitle, color = YoyoTheme.colors.textPrimary, modifier = Modifier.weight(1f))
            YoyoButton(stringResource(R.string.cal_add), onAdd, variant = ButtonVariant.TEXT, icon = Icons.Filled.Add)
        }
        if (entries.isEmpty()) YoyoEmptyState(stringResource(R.string.cal_day_empty))
        entries.forEach { e ->
            val p = e.plan
            YoyoEntryRow(
                title = p.title,
                subtitle = listOfNotNull(e.course?.location, e.listName.takeIf { it.isNotBlank() }, if (p.cancelled) stringResource(R.string.cal_course_cancelled) else null).joinToString(" · "),
                leading = when { p.allDay -> stringResource(R.string.cal_all_day); p.dateOnly -> stringResource(R.string.cal_untimed); else -> text.time(p.startLocal) },
                color = Color(e.color), done = e.done, muted = p.cancelled, onClick = { onOpen(e) },
                trailing = e.event?.let { o -> { YoyoButton(stringResource(R.string.cal_reschedule), { onReschedule(o) }, variant = ButtonVariant.TEXT) } },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RescheduleDialog(occ: EventOccurrence, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = occ.startLocal.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), { state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) } }, variant = ButtonVariant.TEXT)
        },
        dismissButton = { YoyoButton(stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel), onDismiss, variant = ButtonVariant.TEXT) },
    ) { DatePicker(state, title = { Text(stringResource(R.string.cal_pick_date), Modifier.padding(YoyoTheme.spacing.l)) }) }
}

fun NavGraphBuilder.calendarGraph() {
    yoyoComposable(Routes.CALENDAR) { CalendarScreen() }
}
