package com.yoyo.reminder.core.data.ai

import com.yoyo.reminder.core.data.actions.CourseActions
import com.yoyo.reminder.core.data.actions.EventActions
import com.yoyo.reminder.core.data.actions.ReminderDraft
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.model.INBOX_ID
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.agent.AgentDraft
import com.yoyo.reminder.core.domain.agent.AgentResult
import com.yoyo.reminder.core.domain.agent.ScheduleAgent
import com.yoyo.reminder.core.domain.agent.ToolCallRequest
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.RuleKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.LocalTime

/**
 * Drives the [ScheduleAgent] ReAct + Function-Calling loop against [AiClient] and local Room state via
 * [Repository] / [Agenda]. Writes happen ONLY when the user explicitly confirms a proposed [AgentDraft].
 */
class ScheduleAgentRunner(
    private val ai: AiClient,
    private val configStore: ImportConfigStore,
    private val repo: Repository,
    private val agenda: Agenda,
    private val events: EventActions,
    private val courses: CourseActions,
    private val io: CoroutineDispatcher,
) {
    suspend fun ask(userPrompt: String): AgentResult =
        withContext(io) {
            val prompt = userPrompt.trim()
            if (prompt.isEmpty()) throw AiException("请输入要创建的提醒或课表内容")
            val cfg = configStore.ai()
            val zone = repo.time.zone()
            val today = repo.time.now().atZone(zone).toLocalDate()
            val messages = ScheduleAgent.initialMessages(ScheduleAgent.systemPrompt(today, today.dayOfWeek.name), prompt)
            val trace = ArrayList<String>()
            val drafts = ArrayList<AgentDraft>()
            var lastReply = ""

            for (step in 0 until ScheduleAgent.MAX_STEPS) {
                val raw =
                    try {
                        ai.rawChat(cfg, ScheduleAgent.buildRequest(cfg.model.trim(), messages, includeTools = true))
                    } catch (e: AiException) {
                        if (step == 0 && (e.message?.contains("tool", ignoreCase = true) == true || e.message?.contains("400") == true)) {
                            ai.rawChat(cfg, ScheduleAgent.buildRequest(cfg.model.trim(), messages, includeTools = false))
                        } else {
                            throw e
                        }
                    }
                val turn = ScheduleAgent.parseTurn(raw) ?: throw AiException("AI 服务返回格式无法解析")
                messages += turn.assistantMessage
                if (turn.textContent.isNotBlank()) lastReply = turn.textContent
                if (turn.toolCalls.isEmpty()) {
                    return@withContext AgentResult(lastReply, trace, drafts)
                }
                for (call in turn.toolCalls) {
                    val toolJson = executeTool(call, today, trace, drafts)
                    messages += ScheduleAgent.toolResultMessage(call.id, toolJson)
                }
            }
            if (lastReply.isBlank()) {
                val finalRaw = runCatching {
                    ai.rawChat(cfg, ScheduleAgent.buildRequest(cfg.model.trim(), messages, includeTools = false))
                }.getOrNull()
                val finalTurn = finalRaw?.let(ScheduleAgent::parseTurn)
                if (finalTurn != null && finalTurn.textContent.isNotBlank()) {
                    lastReply = finalTurn.textContent
                }
            }
            AgentResult(lastReply, trace, drafts)
        }

    private suspend fun executeTool(
        call: ToolCallRequest,
        today: LocalDate,
        trace: MutableList<String>,
        drafts: MutableList<AgentDraft>,
    ): String {
        val data = repo.await()
        val zone = repo.time.zone()
        return when (call.name) {
            ScheduleAgent.TOOL_CHECK_TIMETABLE -> {
                val date = parseDateArg(call, today)
                trace += "check_timetable($date)"
                val coursesById = data.courses.associateBy { it.id }
                val occs = agenda.courseSchedule(data, date, 1).occurrences
                buildJsonObject {
                    put("date", date.toString())
                    put(
                        "classes",
                        buildJsonArray {
                            occs.forEach { c ->
                                val course = coursesById[c.courseId]
                                add(
                                    buildJsonObject {
                                        put("name", course?.name.orEmpty())
                                        put("start", c.startLocal.toLocalTime().toString())
                                        put("end", c.endLocal.toLocalTime().toString())
                                        put("location", c.location)
                                        put("status", c.status.name)
                                    },
                                )
                            }
                        },
                    )
                }.toString()
            }
            ScheduleAgent.TOOL_LIST_EVENTS -> {
                val date = parseDateArg(call, today)
                trace += "list_events($date)"
                val occs = agenda.eventOccurrences(data, date, date, zone)
                buildJsonObject {
                    put("date", date.toString())
                    put(
                        "events",
                        buildJsonArray {
                            occs.forEach { o ->
                                add(
                                    buildJsonObject {
                                        put("title", o.event.title)
                                        put("all_day", o.event.allDay)
                                        put("time", if (o.event.allDay) "all-day" else o.startLocal.toLocalTime().toString())
                                        put("done", o.done)
                                    },
                                )
                            }
                        },
                    )
                }.toString()
            }
            ScheduleAgent.TOOL_PROPOSE_EVENT, ScheduleAgent.TOOL_PROPOSE_COURSE -> {
                val draft = ScheduleAgent.parseDraftFromTool(call.name, call.arguments, today)
                if (draft != null) {
                    drafts += draft
                    val label = when (draft) {
                        is AgentDraft.EventProposal -> draft.title
                        is AgentDraft.CourseProposal -> draft.name
                    }
                    trace += "${call.name}($label)"
                    buildJsonObject {
                        put("status", "staged_for_user_confirmation")
                        put("title", label)
                    }.toString()
                } else {
                    buildJsonObject {
                        put("status", "error")
                        put("reason", "invalid_arguments")
                    }.toString()
                }
            }
            else -> buildJsonObject {
                put("status", "error")
                put("reason", "unknown_tool")
            }.toString()
        }
    }

    /** Commits a user-confirmed [AgentDraft] into Room; returns the saved item's title, or null if invalid. */
    fun applyDraft(draft: AgentDraft, defaultColor: Int): String? =
        when (draft) {
            is AgentDraft.EventProposal -> {
                val nowLocal = repo.time.now().atZone(repo.time.zone()).toLocalDateTime()
                val base = events.newDraft(repo.namespace, draft.date, nowLocal, INBOX_ID)
                val startLocal =
                    if (draft.allDay) draft.date.atStartOfDay()
                    else draft.date.atTime(draft.startTime ?: LocalTime.of(DEFAULT_EVENT_HOUR, 0))
                val endLocal =
                    if (!draft.allDay && draft.endTime != null && draft.endTime!!.isAfter(startLocal.toLocalTime())) {
                        draft.date.atTime(draft.endTime)
                    } else {
                        null
                    }
                val ev = base.copy(
                    title = draft.title.trim(),
                    note = draft.note.trim(),
                    startLocal = startLocal,
                    endLocal = endLocal,
                    allDay = draft.allDay,
                    ruleKind = if (draft.rrule != null) RuleKind.RRULE else RuleKind.NONE,
                    rrule = draft.rrule,
                )
                if (!events.validate(ev)) null
                else {
                    events.save(ev, listOf(ReminderDraft(offsetMinutes = draft.leadMinutes, mode = AlertMode.RING)))
                    ev.title
                }
            }
            is AgentDraft.CourseProposal -> {
                val ok = courses.saveByTime(
                    CourseActions.TimeCourseInput(
                        name = draft.name,
                        teacher = draft.teacher,
                        location = draft.location,
                        color = defaultColor,
                        weekdays = draft.weekdays.toSet(),
                        startTime = draft.startTime,
                        endTime = draft.endTime,
                        weeks = "",
                        leadMinutes = listOf(draft.leadMinutes),
                        alertMode = AlertMode.RING,
                    ),
                )
                if (ok) draft.name else null
            }
        }

    private fun parseDateArg(call: ToolCallRequest, fallback: LocalDate): LocalDate {
        val raw = (call.arguments["date"] as? JsonPrimitive)?.content?.trim().orEmpty()
        return runCatching { LocalDate.parse(raw) }.getOrDefault(fallback)
    }

    private companion object {
        const val DEFAULT_EVENT_HOUR = 9
    }
}
