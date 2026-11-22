package com.yoyo.reminder.core.domain.home

import com.yoyo.reminder.core.model.SourceType
import java.time.LocalDate
import java.time.LocalDateTime

/** A read-only row of the home page; the record itself stays in its source module (PRD R43). */
data class PlanItem(
    val sourceType: SourceType,
    val sourceId: String,
    val title: String,
    /** Wall-clock start for timed items; for all-day and date-only items the start of the day. */
    val startLocal: LocalDateTime,
    val allDay: Boolean = false,
    val dateOnly: Boolean = false,
    val cancelled: Boolean = false,
)

data class TodayPlan(val allDay: List<PlanItem>, val untimed: List<PlanItem>, val timed: List<PlanItem>) {
    val all: List<PlanItem> get() = allDay + untimed + timed
}

enum class ItemAction { OPEN, COMPLETE, POSTPONE, DELETE, SKIP_THIS_CLASS, MUTE_THIS_HOLIDAY }

/**
 * Today's plan (PRD 30.2): all-day items, date-only items, then timed items by start. It aggregates
 * event, course and holiday occurrences without storing a second copy; duplicates of one occurrence
 * are collapsed (B15) while different items at the same minute are all kept.
 */
object TodayPlanBuilder {
    fun build(date: LocalDate, items: Collection<PlanItem>): TodayPlan {
        val today = items.filter { it.startLocal.toLocalDate() == date }
            .distinctBy { Triple(it.sourceType, it.sourceId, it.startLocal) }
        val allDay = today.filter { it.allDay }.sortedWith(compareBy({ it.sourceType }, { it.title }))
        val untimed = today.filter { !it.allDay && it.dateOnly }.sortedBy { it.title }
        val timed = today.filter { !it.allDay && !it.dateOnly }.sortedWith(compareBy({ it.startLocal }, { it.sourceType }, { it.title }))
        return TodayPlan(allDay, untimed, timed)
    }

    /** What each source allows from the home page (PRD 31.4.5). */
    fun actionsFor(sourceType: SourceType): Set<ItemAction> = when (sourceType) {
        SourceType.EVENT -> setOf(ItemAction.OPEN, ItemAction.COMPLETE, ItemAction.POSTPONE, ItemAction.DELETE)
        SourceType.COURSE -> setOf(ItemAction.OPEN, ItemAction.SKIP_THIS_CLASS)
        SourceType.HOLIDAY -> setOf(ItemAction.OPEN, ItemAction.MUTE_THIS_HOLIDAY)
    }
}

enum class BannerGroup { UNREACHABLE, DATA_OR_SYNC, CLOCK, INFO }

/** Home-page banners in priority order (PRD 29.1). */
enum class BannerIssue(val group: BannerGroup) {
    NOTIFICATIONS_OFF(BannerGroup.UNREACHABLE),
    EXACT_ALARM_OFF(BannerGroup.UNREACHABLE),
    FORCE_STOPPED(BannerGroup.UNREACHABLE),
    DATA_ERROR(BannerGroup.DATA_OR_SYNC),
    SYNC_ERROR(BannerGroup.DATA_OR_SYNC),
    CLOCK_SKEW(BannerGroup.CLOCK),
    HOLIDAY_DATA_OUTDATED(BannerGroup.INFO),
    APP_UPDATE_AVAILABLE(BannerGroup.INFO),
    GUEST_BACKUP_SUGGESTED(BannerGroup.INFO),
}

data class Banner(val shown: BannerIssue?, val moreCount: Int)

/** At most one banner at a time; the rest fold into "还有 N 项" (PRD 29.1, B10). */
object BannerSelector {
    fun select(issues: Set<BannerIssue>): Banner {
        val ordered = issues.sortedWith(compareBy({ it.group.ordinal }, { it.ordinal }))
        return Banner(ordered.firstOrNull(), (ordered.size - 1).coerceAtLeast(0))
    }
}
