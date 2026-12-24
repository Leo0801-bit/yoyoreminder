package com.yoyo.reminder.feature.timetable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.actions.ImportActions
import com.yoyo.reminder.core.data.actions.ImportOutcome
import com.yoyo.reminder.core.data.ai.IcsSubscription
import com.yoyo.reminder.core.data.ai.ImportConfigStore
import com.yoyo.reminder.core.data.model.INBOX_ID
import com.yoyo.reminder.core.data.platform.ReminderEngine
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.ui.component.ButtonEmphasis
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.CardEmphasis
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.URI
import java.time.Instant
import java.util.UUID
import javax.inject.Inject

data class IcsSubStatus(
    val ok: Boolean,
    val added: Int = 0,
    val skipped: Int = 0,
    val error: String = "",
)

@HiltViewModel
class IcsSubscriptionViewModel @Inject constructor(
    private val repo: Repository,
    private val imports: ImportActions,
    private val store: ImportConfigStore,
    private val engine: ReminderEngine,
) : ViewModel() {
    val subscriptions = store.subscriptions
    val data = repo.data
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _status = MutableStateFlow<IcsSubStatus?>(null)
    val status = _status.asStateFlow()

    val zone get() = repo.time.zone()

    fun addAndSync(rawName: String, rawUrl: String, listId: String, onSaved: () -> Unit) {
        val normalized = ImportActions.normalizeIcsUrl(rawUrl)
        if (normalized.isBlank() || _busy.value) return
        viewModelScope.launch {
            _busy.value = true
            _status.value = null
            try {
                val res = imports.syncIcsUrl(normalized, listId)
                if (res.committed) {
                    val fallbackName = runCatching { URI(normalized).host.orEmpty() }.getOrDefault("").ifBlank { "Calendar" }
                    val sub = IcsSubscription(
                        id = "sub-${UUID.randomUUID()}",
                        name = rawName.trim().ifBlank { fallbackName },
                        url = normalized,
                        listId = listId,
                        lastSyncedAt = repo.time.now().toEpochMilli(),
                        lastAdded = res.added,
                    )
                    store.upsertSubscription(sub)
                    engine.requestRebuild("ics subscription added")
                    _status.value = IcsSubStatus(ok = true, added = res.added, skipped = res.skipped)
                    onSaved()
                } else {
                    _status.value = IcsSubStatus(ok = false, error = res.reasons.firstOrNull().orEmpty())
                }
            } finally {
                _busy.value = false
            }
        }
    }

    fun syncOne(sub: IcsSubscription) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            _status.value = null
            try {
                val res: ImportOutcome = imports.syncIcsUrl(sub.url, sub.listId)
                if (res.committed) {
                    store.updateSubscriptionSync(sub.id, repo.time.now().toEpochMilli(), res.added)
                    if (res.added > 0) engine.requestRebuild("ics subscription sync")
                    _status.value = IcsSubStatus(ok = true, added = res.added, skipped = res.skipped)
                } else {
                    _status.value = IcsSubStatus(ok = false, error = res.reasons.firstOrNull().orEmpty())
                }
            } finally {
                _busy.value = false
            }
        }
    }

    fun syncAll() {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            _status.value = null
            try {
                val added = imports.syncAllSubscriptions(store)
                if (added > 0) engine.requestRebuild("ics subscription sync all")
                _status.value = IcsSubStatus(ok = true, added = added, skipped = 0)
            } finally {
                _busy.value = false
            }
        }
    }

    fun remove(id: String) {
        viewModelScope.launch { store.removeSubscription(id) }
    }
}

/** Remote `.ics` / `webcal://` calendar feed manager (Canvas, Blackboard, Moodle, Google Calendar). */
@Composable
fun IcsSubscriptionScreen(vm: IcsSubscriptionViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val text = dateText()
    val subs by vm.subscriptions.collectAsStateWithLifecycle(initialValue = emptyList())
    val data by vm.data.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()

    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var listId by remember { mutableStateOf(INBOX_ID) }

    Column(Modifier.fillMaxSize().imePadding()) {
        YoyoTopBar(stringResource(R.string.sub_title), onBack = nav::back) {
            if (subs.isNotEmpty()) {
                YoyoButton(
                    stringResource(R.string.sub_sync_all),
                    vm::syncAll,
                    enabled = !busy,
                    variant = ButtonVariant.TEXT,
                    modifier = Modifier.padding(end = YoyoTheme.spacing.s),
                )
            }
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l),
            verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s),
        ) {
            YoyoCard {
                Column(Modifier.padding(YoyoTheme.spacing.m), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
                    YoyoTextField(
                        url,
                        { url = it },
                        stringResource(R.string.sub_url_label),
                        supporting = stringResource(R.string.sub_url_hint),
                    )
                    YoyoTextField(
                        name,
                        { name = it },
                        stringResource(R.string.sub_name_label),
                    )
                    Text(stringResource(R.string.pre_list), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                    YoyoChipFlow {
                        data?.visibleLists?.forEach { l ->
                            YoyoChip(l.name, listId == l.id, { listId = l.id }, dot = Color(l.color))
                        }
                    }
                    YoyoButton(
                        stringResource(R.string.sub_add_sync),
                        {
                            vm.addAndSync(name, url, listId) {
                                url = ""
                                name = ""
                            }
                        },
                        Modifier.fillMaxWidth(),
                        enabled = !busy && url.isNotBlank(),
                    )
                }
            }

            if (busy) {
                YoyoCard(emphasis = CardEmphasis.HIGHLIGHT) {
                    Column(Modifier.padding(YoyoTheme.spacing.m), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.xs)) {
                        Text(stringResource(R.string.sub_syncing), style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }

            status?.let { st ->
                YoyoCard(emphasis = if (st.ok) CardEmphasis.HIGHLIGHT else CardEmphasis.DANGER) {
                    YoyoListRow(
                        if (st.ok) stringResource(R.string.sub_sync_ok, st.added, st.skipped)
                        else stringResource(R.string.sub_sync_fail, st.error.ifBlank { "Error" }),
                    )
                }
            }

            YoyoSectionHeader(stringResource(R.string.sub_active_list))
            if (subs.isEmpty()) {
                YoyoCard {
                    YoyoListRow(stringResource(R.string.sub_empty))
                }
            } else {
                YoyoCard {
                    subs.forEachIndexed { idx, sub ->
                        if (idx > 0) YoyoDivider()
                        val syncedLabel = if (sub.lastSyncedAt > 0L) {
                            val dt = Instant.ofEpochMilli(sub.lastSyncedAt).atZone(vm.zone).toLocalDateTime()
                            "${text.md(dt.toLocalDate())} ${text.time(dt.toLocalTime())}"
                        } else {
                            "—"
                        }
                        YoyoListRow(
                            sub.name,
                            subtitle = stringResource(R.string.sub_item_meta, syncedLabel, sub.lastAdded),
                            trailing = {
                                Row(horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.xs)) {
                                    YoyoButton(stringResource(R.string.sub_sync_now), { vm.syncOne(sub) }, enabled = !busy, variant = ButtonVariant.TEXT)
                                    YoyoButton(stringResource(R.string.sub_remove), { vm.remove(sub.id) }, enabled = !busy, variant = ButtonVariant.TEXT, emphasis = ButtonEmphasis.DANGER)
                                }
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }
}
