package com.yoyo.reminder.feature.event

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.data.search.Search
import com.yoyo.reminder.core.model.EventStatus
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoEmptyState
import com.yoyo.reminder.core.ui.component.YoyoEntryRow
import com.yoyo.reminder.core.ui.component.YoyoSkeletonList
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDateTime
import javax.inject.Inject

data class SearchUiState(
    val loading: Boolean = true,
    val query: String = "",
    val filters: Search.Filters = Search.Filters(),
    val hits: List<Search.Hit> = emptyList(),
    val data: AppData? = null,
    val next: Map<String, LocalDateTime> = emptyMap(),
)

@HiltViewModel
class SearchViewModel @Inject constructor(private val repo: Repository, private val agenda: Agenda) : ViewModel() {
    private val query = MutableStateFlow("")
    private val filters = MutableStateFlow(Search.Filters())

    val state: StateFlow<SearchUiState> = combine(repo.data, query, filters) { d, q, f ->
        if (d == null) return@combine SearchUiState(query = q, filters = f)
        val hits = Search.query(d, q, f)
        val zone = repo.time.zone()
        val now = repo.time.now().atZone(zone).toLocalDateTime()
        val next = hits.filterIsInstance<Search.Hit.EventHit>().take(MAX_NEXT).mapNotNull { h -> agenda.nextOccurrence(d, h.event, now, zone)?.let { h.event.id to it.startLocal } }.toMap()
        SearchUiState(false, q, f, hits, d, next)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), SearchUiState())

    fun setQuery(q: String) { query.value = q }
    fun setFilters(f: Search.Filters) { filters.value = f }

    companion object {
        private const val MAX_NEXT = 50
        private const val STOP_MS = 5_000L
    }
}

/** Global search (page 23): local results only; there is no cloud index in this build. */
@Composable
fun SearchScreen(vm: SearchViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val text = dateText()
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.search_hint), subtitle = stringResource(R.string.search_saved_local), onBack = nav::back)
        Column(Modifier.padding(horizontal = YoyoTheme.spacing.l)) {
            YoyoTextField(s.query, vm::setQuery, stringResource(R.string.search_hint))
            val d = s.data
            YoyoChipFlow {
                d?.visibleLists?.forEach { l -> YoyoChip(l.name, s.filters.listId == l.id, { vm.setFilters(s.filters.copy(listId = if (s.filters.listId == l.id) null else l.id)) }, dot = Color(l.color)) }
                d?.tags?.forEach { t -> YoyoChip("#${t.name}", s.filters.tagId == t.id, { vm.setFilters(s.filters.copy(tagId = if (s.filters.tagId == t.id) null else t.id)) }) }
                YoyoChip(stringResource(R.string.search_include_done), s.filters.includeCompleted, { vm.setFilters(s.filters.copy(includeCompleted = !s.filters.includeCompleted)) })
                YoyoChip(stringResource(R.string.search_courses), s.filters.includeCourses, { vm.setFilters(s.filters.copy(includeCourses = !s.filters.includeCourses)) })
            }
        }
        when {
            s.loading -> YoyoSkeletonList(modifier = Modifier.padding(YoyoTheme.spacing.l))
            s.query.isBlank() && s.filters.listId == null && s.filters.tagId == null -> YoyoEmptyState(stringResource(R.string.search_empty_query), icon = Icons.Outlined.Search)
            s.hits.isEmpty() -> YoyoEmptyState(stringResource(R.string.search_no_result), icon = Icons.Outlined.Search) {
                YoyoButton(stringResource(R.string.search_clear), { vm.setFilters(Search.Filters()); vm.setQuery("") }, variant = ButtonVariant.OUTLINED)
            }
            else -> LazyColumn(contentPadding = PaddingValues(bottom = YoyoTheme.spacing.xxl)) {
                items(s.hits) { h ->
                    when (h) {
                        is Search.Hit.EventHit -> {
                            val e = h.event
                            val next = s.next[e.id]
                            val why = when (h.matchedIn) {
                                Search.Field.NOTE -> stringResource(R.string.search_in_note)
                                Search.Field.TAG -> stringResource(R.string.search_in_tag)
                                Search.Field.LIST -> stringResource(R.string.search_in_list)
                                else -> ""
                            }
                            YoyoEntryRow(
                                title = e.title, subtitle = listOf(s.data?.listName(e.listId).orEmpty(), why, e.note.take(NOTE_PREVIEW)).filter { it.isNotBlank() }.joinToString(" · "),
                                leading = next?.let { text.md(it.toLocalDate()) } ?: "—", leadingSub = next?.let { text.time(it) },
                                color = Color(s.data?.listColor(e.listId) ?: 0), done = e.status == EventStatus.COMPLETED,
                                onClick = { nav.openEvent(e.id) },
                            )
                        }
                        is Search.Hit.CourseHit -> {
                            val c = h.course
                            val slot = s.data?.slots?.firstOrNull { it.courseId == c.id }
                            YoyoEntryRow(
                                title = c.name, subtitle = stringResource(R.string.search_course_line, c.teacher, c.location),
                                leading = slot?.let { text.weekday(it.weekday) } ?: "—", color = Color(c.color),
                                onClick = { nav.open(Routes.courseEdit(slot?.id)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val NOTE_PREVIEW = 40
