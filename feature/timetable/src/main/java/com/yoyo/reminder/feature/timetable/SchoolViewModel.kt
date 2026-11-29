package com.yoyo.reminder.feature.timetable

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoyo.reminder.core.data.ai.EduEntry
import com.yoyo.reminder.core.data.ai.ImportConfigStore
import com.yoyo.reminder.core.domain.importing.edu.EduSystem
import com.yoyo.reminder.core.domain.importing.edu.School
import com.yoyo.reminder.core.domain.importing.edu.SchoolCatalog
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.CardEmphasis
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoNavRow
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

/** School list and last opened 教务 address of the 教务导课 page. */
@HiltViewModel
class SchoolViewModel
    @Inject
    constructor(
        private val config: ImportConfigStore,
    ) : ViewModel() {
        val edu = config.edu
        val schools = config.schools

        suspend fun saveEdu(entry: EduEntry) = config.saveEdu(entry)

        suspend fun saveSchool(school: School) = config.saveSchool(school)

        suspend fun removeSchool(name: String) = config.removeSchool(name)
    }

/**
 * 教务导课 (entry): search the school list (bundled + the user's own) and tap a school to jump straight to its
 * 教务 login page; the last school is one tap away. Schools not in the list can be added by address.
 */
@Composable
fun EduImportScreen(vm: SchoolViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val last by vm.edu.collectAsStateWithLifecycle(EduEntry("", EduSystem.AUTO))
    val schools by vm.schools.collectAsStateWithLifecycle(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(schools, query) { SchoolCatalog.search(schools, query) }

    fun open(entry: EduEntry) {
        scope.launch { vm.saveEdu(entry) }
        nav.open(Routes.importWeb(MODE_EDU, entry.system.id, entry.url))
    }

    fun openSchool(s: School) = open(EduEntry(s.url, s.system, s.name))

    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.edu_title), onBack = nav::back)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = YoyoTheme.spacing.l)) {
            item {
                YoyoTextField(
                    query,
                    { query = it },
                    stringResource(R.string.school_search),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                )
            }
            if (query.isBlank() && last.url.isNotBlank()) {
                item { LastSchoolCard(last) { open(last) } }
            }
            item {
                val header = if (query.isBlank()) R.string.school_all else R.string.school_found
                YoyoSectionHeader(stringResource(header, results.size))
            }
            if (results.isEmpty()) {
                item { YoyoCard(emphasis = CardEmphasis.WARNING) { YoyoListRow(stringResource(R.string.school_none)) } }
            }
            items(results, key = { (if (it.custom) "my:" else "") + it.name }) { s ->
                SchoolRow(s, onOpen = { openSchool(s) }, onRemove = { scope.launch { vm.removeSchool(s.name) } })
                YoyoDivider()
            }
            item {
                AddSchoolSection(initialName = query.trim()) { school, save ->
                    if (save) scope.launch { vm.saveSchool(school) }
                    openSchool(school)
                }
            }
            item { EduSteps() }
        }
    }
}

@Composable
private fun LastSchoolCard(
    last: EduEntry,
    onOpen: () -> Unit,
) {
    YoyoCard(Modifier.padding(top = YoyoTheme.spacing.m), emphasis = CardEmphasis.HIGHLIGHT) {
        YoyoNavRow(
            stringResource(R.string.school_last, last.schoolName.ifBlank { Uri.parse(last.url).host ?: last.url }),
            subtitle = stringResource(R.string.school_last_desc, last.system.label),
            icon = Icons.Outlined.History,
            onClick = onOpen,
        )
    }
}

@Composable
private fun SchoolRow(
    s: School,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    val subtitle =
        listOfNotNull(
            s.system.label,
            s.province.ifBlank { null },
            if (s.custom) stringResource(R.string.school_mine) else null,
        ).joinToString(" · ")
    YoyoListRow(
        s.name,
        subtitle = subtitle,
        trailing =
            if (s.custom) {
                { YoyoButton(stringResource(R.string.school_remove), onRemove, variant = ButtonVariant.TEXT) }
            } else {
                null
            },
        onClick = onOpen,
        onClickLabel = stringResource(R.string.school_open),
    )
}

/** 找不到学校: name (optional), system and address; with a name the school is kept in 我的学校. */
@Composable
private fun AddSchoolSection(
    initialName: String,
    onOpen: (School, Boolean) -> Unit,
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    var url by rememberSaveable { mutableStateOf("") }
    var system by rememberSaveable { mutableStateOf(EduSystem.AUTO.id) }
    Column {
        YoyoSectionHeader(stringResource(R.string.school_add_title))
        YoyoTextField(
            name,
            { name = it },
            stringResource(R.string.school_add_name),
            supporting = stringResource(R.string.school_add_name_hint),
        )
        YoyoTextField(
            url,
            { url = it },
            stringResource(R.string.edu_url_label),
            supporting = stringResource(R.string.edu_url_hint),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        )
        YoyoChipFlow {
            EduSystem.entries.forEach { s -> YoyoChip(s.label, s.id == system, { system = s.id }) }
        }
        YoyoButton(
            stringResource(if (name.isBlank()) R.string.edu_open else R.string.school_add_save),
            {
                val address = normalizeUrl(url)
                val school = School(name.trim().ifBlank { address }, address, EduSystem.of(system) ?: EduSystem.AUTO)
                onOpen(school, name.isNotBlank())
            },
            Modifier.fillMaxWidth().padding(top = YoyoTheme.spacing.m),
            enabled = url.isNotBlank(),
        )
    }
}

@Composable
private fun EduSteps() {
    Column {
        YoyoSectionHeader(stringResource(R.string.edu_steps_title))
        YoyoCard {
            YoyoListRow(stringResource(R.string.edu_step1))
            YoyoListRow(stringResource(R.string.edu_step2))
            YoyoListRow(stringResource(R.string.edu_step3))
        }
        Text(
            stringResource(R.string.edu_privacy),
            style = YoyoTheme.type.caption,
            color = YoyoTheme.colors.textSecondary,
            modifier = Modifier.padding(vertical = YoyoTheme.spacing.m),
        )
    }
}
