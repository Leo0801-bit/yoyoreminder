package com.yoyo.reminder.core.domain.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

class ScheduleAgentTest {
    @Test
    fun parsesOpenAiToolCallsAndProposesMwfCourseDraft() {
        val raw =
            """
            {
              "choices": [{
                "message": {
                  "role": "assistant",
                  "content": null,
                  "tool_calls": [{
                    "id": "call_1",
                    "type": "function",
                    "function": {
                      "name": "propose_course",
                      "arguments": "{\"name\":\"CS 101\",\"weekdays\":[1,3,5],\"start_time\":\"10:00 AM\",\"end_time\":\"10:50 AM\",\"location\":\"Gates 104\",\"lead_minutes\":15}"
                    }
                  }]
                }
              }]
            }
            """.trimIndent()
        val turn = ScheduleAgent.parseTurn(raw)
        assertNotNull(turn)
        assertEquals(1, turn!!.toolCalls.size)
        val call = turn.toolCalls.single()
        assertEquals(ScheduleAgent.TOOL_PROPOSE_COURSE, call.name)

        val draft = ScheduleAgent.parseDraftFromTool(call.name, call.arguments, LocalDate.of(2026, 9, 1))
        assertTrue(draft is AgentDraft.CourseProposal)
        val course = draft as AgentDraft.CourseProposal
        assertEquals("CS 101", course.name)
        assertEquals(listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), course.weekdays)
        assertEquals(LocalTime.of(10, 0), course.startTime)
        assertEquals(LocalTime.of(10, 50), course.endTime)
        assertEquals("Gates 104", course.location)
        assertEquals(15L, course.leadMinutes)
    }

    @Test
    fun parsesEventProposalWithTwelveHourClockAndRrule() {
        val raw =
            """
            {
              "choices": [{
                "message": {
                  "role": "assistant",
                  "content": "Drafted your group meeting.",
                  "tool_calls": [{
                    "id": "call_2",
                    "type": "function",
                    "function": {
                      "name": "propose_event",
                      "arguments": "{\"title\":\"Lab Group Meeting\",\"date\":\"2026-09-09\",\"start_time\":\"2:30 PM\",\"end_time\":\"3:45 PM\",\"all_day\":false,\"rrule\":\"FREQ=WEEKLY;BYDAY=WE\",\"lead_minutes\":10}"
                    }
                  }]
                }
              }]
            }
            """.trimIndent()
        val turn = ScheduleAgent.parseTurn(raw)!!
        assertEquals("Drafted your group meeting.", turn.textContent)
        val call = turn.toolCalls.single()
        val draft = ScheduleAgent.parseDraftFromTool(call.name, call.arguments, LocalDate.of(2026, 9, 1)) as AgentDraft.EventProposal
        assertEquals("Lab Group Meeting", draft.title)
        assertEquals(LocalDate.of(2026, 9, 9), draft.date)
        assertEquals(LocalTime.of(14, 30), draft.startTime)
        assertEquals(LocalTime.of(15, 45), draft.endTime)
        assertEquals("FREQ=WEEKLY;BYDAY=WE", draft.rrule)
        assertEquals(10L, draft.leadMinutes)
    }
}
