package com.yoyo.reminder.core.domain.holiday

import com.yoyo.reminder.core.domain.lunar.LunarCalendarPort
import com.yoyo.reminder.core.domain.lunar.LunarDate
import com.yoyo.reminder.core.domain.lunar.LunarResolution
import com.yoyo.reminder.core.domain.lunar.LunarYearlyRule
import com.yoyo.reminder.core.domain.rule.TimeResolution
import com.yoyo.reminder.core.domain.scheduling.DedupeKey
import com.yoyo.reminder.core.domain.scheduling.TierSelector
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.HolidayCategory
import com.yoyo.reminder.core.model.HolidayRule
import com.yoyo.reminder.core.model.LeapPolicy
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.model.SourceType
import com.yoyo.reminder.core.model.time.TimeConstants
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Per-category settings of the holiday centre (PRD 7.2, 7.3). */
data class CategorySetting(
    val category: HolidayCategory,
    val enabled: Boolean,
    val leadDays: List<Int>,
    val fireTimeLocal: LocalTime,
    val alertMode: AlertMode = AlertMode.RING,
) {
    init {
        require(leadDays.isNotEmpty()) { "at least one reminder" }
        require(leadDays.all { it in 0..30 }) { "lead days must be within 0..30 (PRD 7.3)" }
    }
}

object HolidayDefaults {
    /** 07:00 for legal holidays and shifted workdays; the all-day default (09:00) elsewhere (C7). */
    fun initial(allDayDefault: LocalTime = LocalTime.of(TimeConstants.ALL_DAY_DEFAULT_HOUR, 0)): Map<HolidayCategory, CategorySetting> {
        val seven = LocalTime.of(7, 0)
        return mapOf(
            HolidayCategory.LEGAL to CategorySetting(HolidayCategory.LEGAL, false, listOf(1, 0), seven),
            HolidayCategory.WORKDAY_SHIFT to CategorySetting(HolidayCategory.WORKDAY_SHIFT, false, listOf(0), seven),
            HolidayCategory.TRADITIONAL to CategorySetting(HolidayCategory.TRADITIONAL, false, listOf(0), allDayDefault),
            HolidayCategory.SOLAR to CategorySetting(HolidayCategory.SOLAR, false, listOf(0), allDayDefault),
            HolidayCategory.SOLAR_TERM to CategorySetting(HolidayCategory.SOLAR_TERM, false, listOf(0), allDayDefault),
        )
    }

    /** "一键开启": everything except solar terms (C8). */
    fun oneClickEnable(current: Map<HolidayCategory, CategorySetting>): Map<HolidayCategory, CategorySetting> =
        current.mapValues { (cat, s) -> if (cat == HolidayCategory.SOLAR_TERM) s else s.copy(enabled = true) }
}

/** One dated holiday item that may get reminders. [key] is stable across re-imports. */
data class HolidayOccurrence(val category: HolidayCategory, val name: String, val dateLocal: LocalDate) {
    val key: String get() = "${category.name}:$name"
}

data class HolidayYearItems(val occurrences: List<HolidayOccurrence>, val solarTermsAvailable: Boolean, val traditionalAvailable: Boolean)

/**
 * Builds the dated holiday items of one Gregorian year (PRD 7.1, 7.2). Legal holidays remind on the
 * first day of the period only (C7); shifted workdays are their own category (C6). Traditional festivals
 * need the lunar calendar; solar terms come from [solarTermsOf] (normally [SolarTerms.datesOf]); a year it has no
 * dates for is reported as unavailable instead of being guessed.
 */
class HolidayCalendarSource(
    private val pkg: HolidayPackage,
    private val lunar: LunarCalendarPort?,
    private val solarTermsOf: (Int) -> List<Pair<String, LocalDate>>? = { null },
) {
    constructor(pkg: HolidayPackage, lunar: LunarCalendarPort?, solarTerms: Map<Int, List<Pair<String, LocalDate>>>) : this(pkg, lunar, { solarTerms[it] })

    fun itemsOf(year: Int): HolidayYearItems {
        val out = ArrayList<HolidayOccurrence>()
        pkg.year(year)?.let { y ->
            y.periods.forEach { out += HolidayOccurrence(HolidayCategory.LEGAL, it.name, it.startLocal) }
            y.shiftedWorkdaysLocal.sorted().forEach { out += HolidayOccurrence(HolidayCategory.WORKDAY_SHIFT, "调休上班日", it) }
        }
        SOLAR_FESTIVALS.forEach { (name, md) -> out += HolidayOccurrence(HolidayCategory.SOLAR, name, md.atYear(year)) }
        WEEKDAY_FESTIVALS.forEach { f -> out += HolidayOccurrence(HolidayCategory.SOLAR, f.name, f.dateIn(year)) }
        if (lunar != null) {
            val rule = LunarYearlyRule(lunar)
            for (lunarYear in (year - 1)..year) {
                for ((name, date) in TRADITIONAL_FESTIVALS) {
                    val r = rule.resolve(lunarYear, date, LeapPolicy.SKIP)
                    if (r is LunarResolution.Date && r.date.year == year) out += HolidayOccurrence(HolidayCategory.TRADITIONAL, name, r.date)
                }
            }
        }
        val terms = solarTermsOf(year)
        terms?.forEach { (name, d) -> out += HolidayOccurrence(HolidayCategory.SOLAR_TERM, name, d) }
        // 寒食节 is the day before the 清明 term, so it exists exactly when the term dates do.
        terms?.firstOrNull { it.first == "清明" }?.let { out += HolidayOccurrence(HolidayCategory.TRADITIONAL, "寒食节", it.second.minusDays(1)) }
        // A solar festival that is also the first day of a legal holiday is announced once, as the legal holiday.
        val legal = out.filter { it.category == HolidayCategory.LEGAL }.map { it.name to it.dateLocal }.toSet()
        val deduped = out.filterNot { it.category == HolidayCategory.SOLAR && (it.name to it.dateLocal) in legal }
        return HolidayYearItems(deduped.sortedWith(compareBy({ it.dateLocal }, { it.category })), terms != null, lunar != null)
    }

    companion object {
        /** Fixed-date festivals and observances, the set common Chinese calendar apps show (PRD 7.1). */
        val SOLAR_FESTIVALS: List<Pair<String, MonthDay>> = listOf(
            "元旦" to MonthDay.of(1, 1), "情人节" to MonthDay.of(2, 14), "妇女节" to MonthDay.of(3, 8), "植树节" to MonthDay.of(3, 12),
            "消费者权益日" to MonthDay.of(3, 15), "愚人节" to MonthDay.of(4, 1), "世界地球日" to MonthDay.of(4, 22),
            "劳动节" to MonthDay.of(5, 1), "青年节" to MonthDay.of(5, 4), "护士节" to MonthDay.of(5, 12), "儿童节" to MonthDay.of(6, 1),
            "建党节" to MonthDay.of(7, 1), "建军节" to MonthDay.of(8, 1), "抗战胜利纪念日" to MonthDay.of(9, 3), "教师节" to MonthDay.of(9, 10),
            "国庆节" to MonthDay.of(10, 1), "万圣节" to MonthDay.of(10, 31), "平安夜" to MonthDay.of(12, 24), "圣诞节" to MonthDay.of(12, 25),
            "国家公祭日" to MonthDay.of(12, 13),
        )

        /** Festivals on the n-th weekday of a month. */
        val WEEKDAY_FESTIVALS: List<WeekdayFestival> = listOf(
            WeekdayFestival("母亲节", 5, DayOfWeek.SUNDAY, 2),
            WeekdayFestival("父亲节", 6, DayOfWeek.SUNDAY, 3),
            WeekdayFestival("感恩节", 11, DayOfWeek.THURSDAY, 4),
        )

        /** 除夕 is the last day of the 12th month: day 30 clamped to 29 in a short month. */
        val TRADITIONAL_FESTIVALS: List<Pair<String, LunarDate>> = listOf(
            "春节" to LunarDate(1, 1), "元宵节" to LunarDate(1, 15), "龙抬头" to LunarDate(2, 2), "上巳节" to LunarDate(3, 3),
            "端午节" to LunarDate(5, 5), "七夕" to LunarDate(7, 7), "中元节" to LunarDate(7, 15), "中秋节" to LunarDate(8, 15),
            "重阳节" to LunarDate(9, 9), "寒衣节" to LunarDate(10, 1), "下元节" to LunarDate(10, 15), "腊八节" to LunarDate(12, 8),
            "北方小年" to LunarDate(12, 23), "南方小年" to LunarDate(12, 24), "除夕" to LunarDate(12, 30),
        )
    }
}

/** A festival on the [ordinal]-th [dayOfWeek] of [month] (母亲节: 2nd Sunday of May). */
data class WeekdayFestival(val name: String, val month: Int, val dayOfWeek: DayOfWeek, val ordinal: Int) {
    fun dateIn(year: Int): LocalDate = LocalDate.of(year, month, 1).with(TemporalAdjusters.dayOfWeekInMonth(ordinal, dayOfWeek))
}

/** Turns enabled holiday items into reminder instances. Items the user switched off stay off. */
object HolidayReminderPlanner {
    fun plan(
        items: List<HolidayOccurrence>,
        namespace: String,
        settings: Map<HolidayCategory, CategorySetting>,
        userDisabledKeys: Set<String>,
        now: Instant,
        zone: ZoneId,
        canScheduleExact: Boolean,
        sdkInt: Int,
        horizonDays: Long = 400,
    ): List<ReminderInstance> {
        val horizonEnd = now.plusSeconds(horizonDays * TimeConstants.HOURS_PER_DAY * 3600)
        val out = ArrayList<ReminderInstance>()
        for (item in items) {
            val s = settings[item.category] ?: continue
            if (!s.enabled || item.key in userDisabledKeys) continue
            val tier = TierSelector.select(s.alertMode, canScheduleExact, sdkInt)
            for (lead in s.leadDays.distinct()) {
                val triggerLocal = item.dateLocal.minusDays(lead.toLong()).atTime(s.fireTimeLocal)
                val at = TimeResolution.resolve(triggerLocal, zone).instant
                if (!at.isAfter(now) || at.isAfter(horizonEnd)) continue
                val sourceId = "${item.key}:${item.dateLocal}"
                val key = DedupeKey.of(SourceType.HOLIDAY, sourceId, "lead$lead", item.dateLocal.atStartOfDay())
                out += ReminderInstance(key, namespace, "lead$lead", SourceType.HOLIDAY, sourceId, key, item.dateLocal.atStartOfDay(), at, s.alertMode, tier)
            }
        }
        return out.sortedBy { it.scheduledAt }
    }
}

/**
 * Yearly re-import must not switch back on what the user turned off (PRD 7.3 userDisabled), and keeps
 * the user's own lead times, time and alert mode for every item it already knows.
 */
object HolidayRuleMerger {
    fun merge(existing: List<HolidayRule>, imported: List<HolidayRule>, now: Instant): List<HolidayRule> {
        val known = existing.associateBy { it.category to it.name }
        val merged = imported.map { new ->
            val old = known[new.category to new.name] ?: return@map new
            new.copy(
                id = old.id, namespace = old.namespace, enabled = old.enabled && !old.userDisabled, userDisabled = old.userDisabled,
                leadDays = old.leadDays, fireTimeLocal = old.fireTimeLocal, alertMode = old.alertMode,
                createdAt = old.createdAt, updatedAt = now, version = old.version + 1,
            )
        }
        val importedKeys = imported.map { it.category to it.name }.toSet()
        return merged + existing.filter { (it.category to it.name) !in importedKeys }
    }
}
