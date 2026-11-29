package com.yoyo.reminder.feature.event

import com.yoyo.reminder.core.ui.nav.yoyoComposable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.yoyo.reminder.core.data.actions.ListActions
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.lists.ListDeletion
import com.yoyo.reminder.core.domain.lists.ListOps
import com.yoyo.reminder.core.model.ListType
import com.yoyo.reminder.core.ui.component.ColorDot
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoSkeletonList
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.component.undoBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.theme.ColorToken
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ListsViewModel @Inject constructor(private val repo: Repository, private val lists: ListActions) : ViewModel() {
    val data = repo.data
    fun add(name: String, color: Int) = lists.add(name, color)
    fun delete(id: String): ListDeletion? = lists.delete(id)
    fun undo(d: ListDeletion) = lists.undoDelete(d)
}

/** Custom lists: the inbox is built in; deleting moves events to the inbox with a 5-second undo (R34). */
@Composable
fun ListsScreen(vm: ListsViewModel = hiltViewModel()) {
    val d by vm.data.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<String?>(null) }
    val deletedMsg = stringResource(R.string.lists_deleted, "%s")
    val undoLabel = stringResource(com.yoyo.reminder.core.ui.R.string.ui_undo)
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.lists_title), onBack = nav::back) {
            IconButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.lists_new)) }
        }
        val data = d
        if (data == null) {
            YoyoSkeletonList(modifier = Modifier.padding(YoyoTheme.spacing.l))
            return@Column
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(YoyoTheme.spacing.l)) {
            YoyoCard {
                data.visibleLists.forEachIndexed { i, l ->
                    if (i > 0) YoyoDivider()
                    val count = data.activeEvents.count { it.listId == l.id }
                    YoyoListRow(
                        l.name, subtitle = if (l.type == ListType.INBOX) stringResource(R.string.lists_inbox_fixed) else stringResource(R.string.lists_count, count),
                        leading = { ColorDot(Color(l.color), large = true) },
                        trailing = if (l.type == ListType.NORMAL) ({ IconButton(onClick = { confirm = l.id }) { Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(com.yoyo.reminder.core.ui.R.string.ui_delete)) } }) else null,
                    )
                }
            }
        }
        val pendingDelete = confirm?.let { id -> data.visibleLists.firstOrNull { it.id == id } }
        if (pendingDelete != null) {
            val preview = ListOps.preview(pendingDelete, data.events)
            YoyoDialog(
                stringResource(R.string.lists_delete_title, preview.listName), onDismiss = { confirm = null }, danger = true,
                confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_delete), dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
                onConfirm = {
                    confirm = null
                    vm.delete(pendingDelete.id)?.let { del -> scope.launch { if (snackbar.undoBar(deletedMsg.replace("%s", preview.listName), undoLabel)) vm.undo(del) } }
                },
            ) { Text(stringResource(R.string.lists_delete_body, preview.eventCount), style = YoyoTheme.type.body) }
        }
        if (adding) {
            YoyoDialog(
                stringResource(R.string.lists_new), onDismiss = { adding = false }, confirmEnabled = name.isNotBlank(),
                confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_confirm), dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
                onConfirm = { vm.add(name, ColorToken.PALETTE[data.lists.size % ColorToken.PALETTE.size].toArgb()); name = ""; adding = false },
            ) { YoyoTextField(name, { name = it }, stringResource(R.string.lists_name)) }
        }
    }
}

/**
 * Routes owned by :feature-event. Notification deep links (R26.10) are routed by the app shell; the edit page
 * takes an optional occurrence so a series edit can ask for its scope (R2.5).
 */
fun NavGraphBuilder.eventGraph() {
    yoyoComposable(
        Routes.EVENT_DETAIL,
        arguments = listOf(navArgument("id") { type = NavType.StringType }, navArgument("occ") { type = NavType.StringType; nullable = true; defaultValue = null }),
    ) { EventDetailScreen() }
    yoyoComposable(
        Routes.EVENT_EDIT,
        arguments = listOf("id", "date", "occ").map { n -> navArgument(n) { type = NavType.StringType; nullable = true; defaultValue = null } },
    ) { EventEditScreen() }
    yoyoComposable(Routes.SEARCH) { SearchScreen() }
    yoyoComposable(Routes.BATCH) { BatchScreen() }
    yoyoComposable(Routes.LISTS) { ListsScreen() }
}
