package com.yoyo.reminder.core.domain.reminder

import com.yoyo.reminder.core.domain.lunar.LunarCalendarPort
import com.yoyo.reminder.core.domain.lunar.LunarDate
import com.yoyo.reminder.core.domain.lunar.LunarResolution
import com.yoyo.reminder.core.domain.lunar.LunarYearlyRule
import com.yoyo.reminder.core.domain.rule.RRuleParser
import com.yoyo.reminder.core.domain.rule.RecurrenceSeries
import com.yoyo.reminder.core.domain.rule.TimeResolution
import com.yoyo.reminder.core.domain.scheduling.DedupeKey
import com.yoyo.reminder.core.domain.scheduling.TierSelector
import com.yoyo.reminder.core.domain.workday.WorkdayEngine
import com.yoyo.reminder.core.domain.workday.WorkdayRules
import com.yoyo.reminder.core.model.Event
import com.yoyo.reminder.core.model.EventStatus
import com.yoyo.reminder.core.model.OccurrenceOverride
import com.yoyo.reminder.core.model.OverrideAction
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.model.ReminderSpec
import com.yoyo.reminder.core.model.RuleKind
import com.yoyo.reminder.core.model.WallClockMode
import com.yoyo.reminder.core.model.time.TimeConstants
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** PRD R2.1 (v2.4): at most five reminders per event. */
const val MAX_REMINDERS_PER_EVENT = 5

data class PlanContext(
    val now: Instant,
    val deviceZone: ZoneId,
    val canScheduleExact: Boolean,
    val sdkInt: Int,
    val horizonDays: Long = 30,
    /** Anchor of all-day reminders, 09:00 unless the user changed it (PRD 29.2). */
    val allDayAnchor: LocalTime = LocalTime.of(TimeConstants.ALL_DAY_DEFAULT_HOUR, 0),
)

data class ReminderPlan(
    val instances: List<ReminderInstance>,
    /** Triggers already in the past when planned: not rung, shown as missed (PRD 29.2). */
    val passedWithoutRing: List<LocalDateTime>,
    /** Occurrences that fell into a DST gap and were moved; each gets a diagnostic (PRD 3.2). */
    val gapShifted: List<LocalDateTime>,
)

/**
 * Turns an event, its reminder specs and its per-occurrence overrides into future instances
 * (PRD 3.6, R2, R34). Completing, skipping or postponing touches one occurrence only; the series
 * anchor never moves (A12). All-day reminders fire at the local anchor, never at UTC midnight (A11).
 */
class ReminderPlanner(
    private val workdays: WorkdayEngine? = null,
    private val lunar: LunarCalendarPort? = null,
) {
    fun plan(event: Event, specs: List<ReminderSpec>, overrides: List<OccurrenceOverride>, ctx: PlanContext): ReminderPlan {
        require(specs.size <= MAX_REMINDERS_PER_EVENT) { "at most $MAX_REMINDERS_PER_EVENT reminders per event" }
        if (event.deleted || event.status != EventStatus.ACTIVE) return ReminderPlan(emptyList(), emptyList(), emptyList())
        val zone = TimeResolution.zoneFor(event, ctx.deviceZone)
        val horizonEnd = ctx.now.plusSeconds(ctx.horizonDays * TimeConstants.HOURS_PER_DAY * 3600)
        val maxOffsetMinutes = specs.mapNotNull { it.offsetMinutes }.maxOrNull() ?: 0
        val fromLocal = ctx.now.atZone(zone).toLocalDateTime().minusMinutes(maxOffsetMinutes).minusDays(1)
        val toLocal = horizonEnd.atZone(zone).toLocalDateTime().plusMinutes(maxOffsetMinutes).plusDays(1)

        val byOccurrence = overrides.filter { !it.deleted && it.eventId == event.id }.associateBy { it.occurrenceLocal }
        val occurrences = occurrencesOf(event, zone, fromLocal, toLocal).mapNotNull { occ ->
            when (byOccurrence[occ]?.action) {
                OverrideAction.SKIP, OverrideAction.COMPLETE -> null
                OverrideAction.MODIFY, OverrideAction.POSTPONE -> occ to (byOccurrence.getValue(occ).newStartLocal ?: occ)
                null -> occ to occ
            }
        }

        val instances = ArrayList<ReminderInstance>()
        val passed = ArrayList<LocalDateTime>()
        val gaps = ArrayList<LocalDateTime>()
        for (spec in specs.filter { !it.deleted }) {
            val tier = TierSelector.select(spec.alertMode, ctx.canScheduleExact, ctx.sdkInt)
            val absolute = spec.absoluteAt
            if (absolute != null) {
                val anchorLocal = event.startLocal ?: absolute.atZone(zone).toLocalDateTime()
                addIfFuture(instances, passed, event, spec, tier, anchorLocal, absolute, absolute.atZone(zone).toLocalDateTime(), ctx.now, horizonEnd)
                continue
            }
            val offset = requireNotNull(spec.offsetMinutes)
            for ((originalLocal, actualLocal) in occurrences) {
                val base = if (event.allDay) actualLocal.toLocalDate().atTime(ctx.allDayAnchor) else actualLocal
                val triggerLocal = base.minusMinutes(offset)
                val resolved = if (event.wallClockMode == WallClockMode.ABSOLUTE && !event.allDay) {
                    null
                } else {
                    TimeResolution.resolve(triggerLocal, zone)
                }
                if (resolved?.gapShifted == true) gaps += triggerLocal
                val triggerAt = resolved?.instant ?: requireNotNull(event.startAt).minusSeconds(offset * TimeConstants.SECONDS_PER_MINUTE)
                addIfFuture(instances, passed, event, spec, tier, originalLocal, triggerAt, triggerLocal, ctx.now, horizonEnd)
            }
        }
        instances.sortBy { it.scheduledAt }
        return ReminderPlan(instances, passed, gaps)
    }

    private fun addIfFuture(
        out: MutableList<ReminderInstance>,
        passed: MutableList<LocalDateTime>,
        event: Event,
        spec: ReminderSpec,
        tier: com.yoyo.reminder.core.model.ScheduleTier,
        occurrenceLocal: LocalDateTime,
        triggerAt: Instant,
        triggerLocal: LocalDateTime,
        now: Instant,
        horizonEnd: Instant,
    ) {
        if (!triggerAt.isAfter(now)) {
            // Only report triggers of the last day; older ones belong to the delivery history.
            if (triggerAt.isAfter(now.minusSeconds(TimeConstants.HOURS_PER_DAY * 3600))) passed += triggerLocal
            return
        }
        if (triggerAt.isAfter(horizonEnd)) return
        val key = DedupeKey.of(event.sourceType, event.id, spec.id, occurrenceLocal)
        out += ReminderInstance(
            id = key, namespace = event.namespace, specId = spec.id, sourceType = event.sourceType, sourceId = event.id,
            dedupeKey = key, occurrenceLocal = occurrenceLocal, scheduledAt = triggerAt, alertMode = spec.alertMode, scheduleTier = tier,
        )
    }

    /** Wall-clock occurrence starts in [from, to]; all-day events use the start of the day. */
    fun occurrencesOf(event: Event, zone: ZoneId, from: LocalDateTime, to: LocalDateTime): List<LocalDateTime> {
        val start = event.startLocal ?: event.dueDateLocal?.atStartOfDay()
            ?: event.startAt?.atZone(zone)?.toLocalDateTime()
            ?: return emptyList() // undated inbox task: no reminders
        val seq: Sequence<LocalDateTime> = when (event.ruleKind) {
            RuleKind.NONE -> sequenceOf(start)
            RuleKind.RRULE -> {
                val series = RecurrenceSeries(RRuleParser.parse(requireNotNull(event.rrule)), start, zone, event.exDatesLocal)
                val firstPeriod = if (series.rule.count == null) maxOf(0L, series.periodIndexFor(from.toLocalDate()) - 1) else 0L
                series.sequenceFrom(firstPeriod)
            }
            RuleKind.LAST_WORKDAY_OF_MONTH -> WorkdayRules(requireNotNull(workdays) { "workday engine required" })
                .lastWorkdayOfEachMonth(start).filter { it !in event.exDatesLocal }
            RuleKind.WORKDAYS_ONLY -> WorkdayRules(requireNotNull(workdays) { "workday engine required" })
                .workdaysOnly(maxOf(start, from.toLocalDate().atTime(start.toLocalTime()))).filter { it !in event.exDatesLocal }
            RuleKind.LUNAR_YEARLY -> lunarOccurrences(event, start, from, to).asSequence()
        }
        return seq.dropWhile { it.isBefore(from) }.takeWhile { !it.isAfter(to) }.toList()
    }

    private fun lunarOccurrences(event: Event, start: LocalDateTime, from: LocalDateTime, to: LocalDateTime): List<LocalDateTime> {
        val anchor = requireNotNull(event.lunarAnchor) { "LUNAR_YEARLY event needs a lunar anchor" }
        val rule = LunarYearlyRule(requireNotNull(lunar) { "lunar calendar required" })
        val target = LunarDate(anchor.month, anchor.day, anchor.isLeapMonth)
        // Lunar year y always ends before 21 February of y + 1, so earlier lunar years cannot reach [from].
        val firstYear = if (from.toLocalDate().isBefore(java.time.LocalDate.of(from.year, 2, 21))) from.year - 1 else from.year
        return (firstYear..to.year).mapNotNull { y ->
            (rule.resolve(y, target, anchor.leapPolicy) as? LunarResolution.Date)?.date?.atTime(start.toLocalTime())
        }.filter { !it.isBefore(start) }.sorted()
    }
}
