package com.yoyo.reminder.core.domain.home

import com.yoyo.reminder.core.model.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class HomeTest {
    private val day = LocalDate.of(2027, 2, 14)

    @Test
    fun todayPlanGroupsSortsAndDeduplicates() {
        val items = listOf(
            PlanItem(SourceType.EVENT, "e2", "开会", day.atTime(14, 0)),
            PlanItem(SourceType.COURSE, "c1", "高数", day.atTime(8, 0)),
            PlanItem(SourceType.EVENT, "e3", "交作业", day.atTime(8, 0)), // same minute, both kept
            PlanItem(SourceType.HOLIDAY, "h1", "调休上班日", day.atStartOfDay(), allDay = true),
            PlanItem(SourceType.EVENT, "e4", "买菜", day.atStartOfDay(), dateOnly = true),
            PlanItem(SourceType.EVENT, "e2", "开会", day.atTime(14, 0)), // the same occurrence again
            PlanItem(SourceType.EVENT, "e5", "明天", LocalDateTime.of(2027, 2, 15, 9, 0)),
        )
        val plan = TodayPlanBuilder.build(day, items)
        assertEquals(listOf("h1"), plan.allDay.map { it.sourceId })
        assertEquals(listOf("e4"), plan.untimed.map { it.sourceId })
        assertEquals(listOf("e3", "c1", "e2"), plan.timed.map { it.sourceId })
        assertEquals(5, plan.all.size)
    }

    @Test
    fun actionsDependOnSource() {
        assertTrue(ItemAction.COMPLETE in TodayPlanBuilder.actionsFor(SourceType.EVENT))
        assertEquals(setOf(ItemAction.OPEN, ItemAction.SKIP_THIS_CLASS), TodayPlanBuilder.actionsFor(SourceType.COURSE))
        assertEquals(setOf(ItemAction.OPEN, ItemAction.MUTE_THIS_HOLIDAY), TodayPlanBuilder.actionsFor(SourceType.HOLIDAY))
    }

    /** B10: four kinds of banner at once show only the highest one. */
    @Test
    fun bannerShowsOnlyTheHighestPriority() {
        val b = BannerSelector.select(setOf(BannerIssue.SYNC_ERROR, BannerIssue.CLOCK_SKEW, BannerIssue.HOLIDAY_DATA_OUTDATED, BannerIssue.FORCE_STOPPED))
        assertEquals(BannerIssue.FORCE_STOPPED, b.shown)
        assertEquals(3, b.moreCount)
        assertEquals(BannerIssue.SYNC_ERROR, BannerSelector.select(setOf(BannerIssue.CLOCK_SKEW, BannerIssue.SYNC_ERROR)).shown)
        assertEquals(BannerIssue.NOTIFICATIONS_OFF, BannerSelector.select(setOf(BannerIssue.EXACT_ALARM_OFF, BannerIssue.NOTIFICATIONS_OFF)).shown)
        val none = BannerSelector.select(emptySet())
        assertNull(none.shown)
        assertEquals(0, none.moreCount)
    }
}
