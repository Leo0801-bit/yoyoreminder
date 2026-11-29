package com.yoyo.reminder.feature.today

import com.yoyo.reminder.core.ui.nav.yoyoComposable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import com.yoyo.reminder.core.model.FailReason
import com.yoyo.reminder.core.model.SourceType
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoEmptyState
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import androidx.compose.foundation.layout.Row

/** 补课列表: every missed reminder, paged (R34: all records kept, shown in pages). */
@Composable
fun MakeupScreen(vm: MakeupViewModel = hiltViewModel()) {
    val missed by vm.missed.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val text = dateText()
    var shown by rememberSaveable { mutableIntStateOf(vm.pageSize) }
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.makeup_title), subtitle = stringResource(R.string.makeup_subtitle), onBack = nav::back)
        if (missed.isEmpty()) {
            YoyoEmptyState(stringResource(R.string.makeup_empty), icon = Icons.Outlined.TaskAlt)
            return@Column
        }
        LazyColumn(contentPadding = PaddingValues(YoyoTheme.spacing.l)) {
            item {
                YoyoCard {
                    missed.take(shown).forEachIndexed { i, m ->
                        if (i > 0) YoyoDivider()
                        val at = m.log.scheduledAt.atZone(vm.zone).toLocalDateTime()
                        val reason = stringResource(
                            when {
                                m.log.firedAt == null -> R.string.makeup_reason_not_fired
                                m.log.failReason == FailReason.PERMISSION_MISSING -> R.string.makeup_reason_permission
                                else -> R.string.makeup_reason_unhandled
                            },
                        )
                        YoyoListRow(
                            title = m.title.ifBlank { stringResource(R.string.makeup_untitled) },
                            subtitle = "${text.mdw(at.toLocalDate())} ${text.time(at)} · $reason",
                            trailing = {
                                Row {
                                    if (m.sourceType == SourceType.EVENT && m.sourceId != null) {
                                        YoyoButton(stringResource(R.string.makeup_open), { nav.openEvent(m.sourceId!!, m.occurrenceLocal) }, variant = ButtonVariant.TEXT)
                                        YoyoButton(stringResource(R.string.makeup_done), { vm.complete(m) }, variant = ButtonVariant.TEXT)
                                    }
                                }
                            },
                        )
                    }
                }
            }
            if (shown < missed.size) item { YoyoButton(stringResource(R.string.makeup_load_more), { shown += vm.pageSize }, variant = ButtonVariant.TEXT) }
        }
    }
}

/** Routes owned by this feature; the graph is assembled in :app. */
fun NavGraphBuilder.todayGraph() {
    yoyoComposable(Routes.TODAY) { TodayScreen() }
    yoyoComposable(Routes.MAKEUP) { MakeupScreen() }
}
