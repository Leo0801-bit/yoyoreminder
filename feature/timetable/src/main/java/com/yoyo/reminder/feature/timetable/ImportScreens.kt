package com.yoyo.reminder.feature.timetable

import com.yoyo.reminder.core.ui.nav.yoyoComposable
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.yoyo.reminder.core.data.actions.ImportActions
import com.yoyo.reminder.core.data.ai.AiClient
import com.yoyo.reminder.core.data.ai.AiSettings
import com.yoyo.reminder.core.data.ai.ImportConfigStore
import com.yoyo.reminder.core.domain.importing.edu.AiConfig
import com.yoyo.reminder.core.domain.importing.edu.AiPrompts
import com.yoyo.reminder.core.domain.importing.edu.EduSystem
import com.yoyo.reminder.core.data.actions.ImportOutcome
import com.yoyo.reminder.core.data.actions.ImportPreview
import com.yoyo.reminder.core.data.draft.DraftStore
import com.yoyo.reminder.core.data.model.INBOX_ID
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.importing.CourseCsvImporter
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.CardEmphasis
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoEmptyState
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoNavRow
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoStat
import com.yoyo.reminder.core.ui.component.YoyoSwitchRow
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.text.LocalChinaFeatures
import com.yoyo.reminder.core.ui.text.dateText
import com.yoyo.reminder.core.ui.theme.ColorToken
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import javax.inject.Inject

/** Shared by the three import pages; the picked file lives in the import-preview draft (R33). */
@HiltViewModel
class ImportViewModel @Inject constructor(
    private val repo: Repository,
    private val imports: ImportActions,
    private val drafts: DraftStore,
    private val config: ImportConfigStore,
    private val ai: AiClient,
) : ViewModel() {
    val pending = imports.pending
    val outcome = imports.outcome
    val data = repo.data
    private val _parsing = MutableStateFlow(false)
    val parsing = _parsing.asStateFlow()
    private var job: Job? = null

    /** Keeps the raw file in the (encrypted) draft, so the preview survives process death. */
    suspend fun stage(name: String, bytes: ByteArray) {
        drafts.save(repo.namespace, DraftStore.FORM_IMPORT_PREVIEW, JSONObject().put("name", name).put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)).toString())
        imports.clear()
    }

    /** Parses the staged file with a cancellable job. The same path restores the preview after process death (R33). */
    fun ensureParsed() {
        if (imports.pending.value != null || job?.isActive == true) return
        job = viewModelScope.launch {
            val raw = drafts.load(repo.namespace, DraftStore.FORM_IMPORT_PREVIEW) ?: return@launch
            _parsing.value = true
            try {
                val o = JSONObject(raw)
                val bytes = Base64.decode(o.getString("data"), Base64.NO_WRAP)
                withContext(Dispatchers.Default) { imports.preview(o.getString("name"), bytes) }
            } finally {
                _parsing.value = false
            }
        }
    }

    /** The built-in DeepSeek service (used unless the user chose their own). */
    val builtinAi: AiConfig = config.builtinAi

    suspend fun aiConfig(): AiConfig = config.ai()

    suspend fun aiSettings(): AiSettings = config.aiSettings()

    suspend fun saveAi(settings: AiSettings) = config.saveAi(settings)

    /** Sends content to the AI service in use; the answer is staged as "<label>.ai" for the preview. */
    suspend fun recognize(
        label: String,
        source: String,
        content: String,
        imagesJpegBase64: List<String> = emptyList(),
    ) {
        val answer = ai.chat(config.ai(), AiPrompts.COURSE_SYSTEM, AiPrompts.courseUser(source, content), imagesJpegBase64)
        stage(label + ImportActions.AI_SUFFIX, answer.toByteArray(Charsets.UTF_8))
    }

    /** Stages what the 教务 WebView captured as "<system>.edu". */
    suspend fun stageEdu(
        system: EduSystem,
        payload: String,
    ) = stage(system.id + ImportActions.EDU_SUFFIX, payload.toByteArray(Charsets.UTF_8))

    /** A one-line request to check the AI settings. */
    suspend fun testAi(cfg: AiConfig): String = ai.chat(cfg, "你是连通性测试助手。", "请只回复：OK")

    fun cancel() {
        job?.cancel()
        _parsing.value = false
        viewModelScope.launch { drafts.clear(repo.namespace, DraftStore.FORM_IMPORT_PREVIEW) }
    }

    fun commit(p: ImportPreview, listId: String, replace: Boolean = false, onDone: () -> Unit) {
        viewModelScope.launch {
            when (p) {
                is ImportPreview.Csv -> imports.commitCsv(p, ColorToken.PALETTE.map { it.toArgb() }, replace)
                is ImportPreview.Ics -> imports.commitIcs(p, listId)
            }
            drafts.clear(repo.namespace, DraftStore.FORM_IMPORT_PREVIEW)
            onDone()
        }
    }
}

internal fun displayName(ctx: Context, uri: Uri): String =
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: uri.lastPathSegment.orEmpty()

private val SUPPORTED = listOf(".csv", ".ics", ".txt")

/** Import entry (page 12): file picking goes through SAF only (R28.7). */
@Composable
fun ImportEntryScreen(vm: ImportViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val chinaFeatures = LocalChinaFeatures.current
    val scope = rememberCoroutineScope()
    var unsupported by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    var recognizing by remember { mutableStateOf(false) }
    val fileLabel = stringResource(R.string.ait_label_file)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val name = displayName(context, uri)
            val ext = name.substringAfterLast('.', "").lowercase()
            // PDF, Excel, Word, pictures …: recognised by AI instead of the CSV / ICS parsers.
            if (ext.isNotEmpty() && ".$ext" !in SUPPORTED) {
                recognizing = true
                unsupported = recognizeFile(vm, { readForAi(context, uri, name) }, fileLabel) { nav.open(Routes.IMPORT_PREVIEW) }
                recognizing = false
                return@launch
            }
            val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } } ?: return@launch
            vm.stage(name, bytes)
            nav.open(Routes.IMPORT_PREVIEW)
        }
    }
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.imp_title), onBack = nav::back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l)) {
            SmartImportCard(chinaFeatures, nav::open)
            YoyoCard {
                if (!chinaFeatures) {
                    YoyoNavRow(stringResource(R.string.imp_ics), subtitle = stringResource(R.string.imp_ics_desc), icon = Icons.Outlined.Event) {
                        unsupported = null
                        picker.launch(arrayOf("text/calendar", "text/*", "application/octet-stream"))
                    }
                    YoyoDivider()
                    YoyoNavRow(stringResource(R.string.imp_csv), subtitle = stringResource(R.string.imp_csv_desc), icon = Icons.Outlined.School) {
                        unsupported = null
                        picker.launch(AI_FILE_TYPES)
                    }
                } else {
                    YoyoNavRow(stringResource(R.string.imp_csv), subtitle = stringResource(R.string.imp_csv_desc), icon = Icons.Outlined.School) {
                        unsupported = null
                        picker.launch(AI_FILE_TYPES)
                    }
                    YoyoDivider()
                    YoyoNavRow(stringResource(R.string.imp_ics), subtitle = stringResource(R.string.imp_ics_desc), icon = Icons.Outlined.Event) {
                        unsupported = null
                        picker.launch(arrayOf("text/calendar", "text/*", "application/octet-stream"))
                    }
                }
                YoyoDivider()
                YoyoNavRow(stringResource(R.string.imp_manual)) { nav.open(Routes.courseEdit()) }
            }
            FileStatus(recognizing, unsupported)
            YoyoSectionHeader(stringResource(R.string.imp_template))
            YoyoCard {
                YoyoListRow(CourseCsvImporter.TEMPLATE_HEADER.joinToString(","), trailing = {
                    YoyoButton(stringResource(if (copied) R.string.imp_copied else R.string.imp_copy_template), {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("csv", CourseCsvImporter.TEMPLATE_HEADER.joinToString(",")))
                        copied = true
                    }, variant = ButtonVariant.TEXT)
                })
            }
            Text(stringResource(R.string.imp_later), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary, modifier = Modifier.padding(top = YoyoTheme.spacing.m))
        }
    }
}

/** Import preview (page 13): progress with cancel, conflicts and row errors, explicit confirmation of conflicts. */
@Composable
fun ImportPreviewScreen(vm: ImportViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val text = dateText()
    val p by vm.pending.collectAsStateWithLifecycle()
    val parsing by vm.parsing.collectAsStateWithLifecycle()
    val data by vm.data.collectAsStateWithLifecycle()
    var conflictsOk by remember { mutableStateOf(false) }
    // Re-importing a timetable replaces the semester's courses by default, so two imports never stack up.
    var replace by remember(p) { mutableStateOf((p as? ImportPreview.Csv)?.existingCourses?.let { it > 0 } ?: false) }
    var listId by remember { mutableStateOf(INBOX_ID) }
    remember { vm.ensureParsed() }
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.pre_title), subtitle = p?.fileName, onBack = { vm.cancel(); nav.back() })
        if (parsing) {
            Column(Modifier.padding(YoyoTheme.spacing.l), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
                Text(stringResource(R.string.pre_parsing), style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary)
                LinearProgressIndicator(Modifier.fillMaxWidth())
                YoyoButton(stringResource(R.string.pre_cancel), { vm.cancel(); nav.back() }, variant = ButtonVariant.OUTLINED)
            }
            return@Column
        }
        val preview = p
        if (preview == null) {
            YoyoEmptyState(stringResource(R.string.pre_empty)) { YoyoButton(stringResource(R.string.res_again), { nav.back() }) }
            return@Column
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l)) {
            when (preview) {
                is ImportPreview.Csv -> {
                    val r = preview.result
                    val fromFile = preview.sourceType == ImportActions.CSV
                    val summary = if (fromFile) R.string.pre_summary_csv else R.string.pre_summary_edu
                    Text(
                        stringResource(summary, r.charset, r.rows.size, r.errors.size),
                        style = YoyoTheme.type.body,
                        color = YoyoTheme.colors.textPrimary,
                    )
                    if (r.rows.isEmpty() && r.errors.isEmpty()) Text(stringResource(R.string.pre_empty), color = YoyoTheme.colors.textSecondary)
                    val conflicts = if (replace) preview.ownConflicts else preview.conflicts
                    if (preview.existingCourses > 0) {
                        YoyoCard(Modifier.padding(top = YoyoTheme.spacing.s), emphasis = if (replace) CardEmphasis.HIGHLIGHT else CardEmphasis.NORMAL) {
                            YoyoSwitchRow(
                                stringResource(R.string.pre_replace, preview.existingCourses),
                                replace,
                                { replace = it },
                                subtitle = stringResource(if (replace) R.string.pre_replace_on else R.string.pre_replace_off),
                            )
                        }
                    }
                    val conflictLines = conflicts.associate { it.first.line to it.second }
                    YoyoCard(Modifier.padding(top = YoyoTheme.spacing.s)) {
                        r.rows.forEachIndexed { i, row ->
                            if (i > 0) YoyoDivider()
                            val clash = conflictLines[row.line]
                            YoyoListRow(
                                stringResource(R.string.pre_course_line, row.name, text.weekday(row.weekday), row.startSection, row.endSection, row.weekPattern),
                                subtitle = listOfNotNull(clash?.let { stringResource(R.string.pre_conflict, it) }, if (row.weeksNeedConfirmation) stringResource(R.string.pre_weeks_unconfirmed) else null).joinToString(" · ").ifEmpty { null },
                            )
                        }
                    }
                    if (fromFile) Errors(r.errors.map { it.line to it.reason }) else SourceErrors(r.errors.map { it.reason })
                    if (conflicts.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(conflictsOk, { conflictsOk = it })
                            Text(stringResource(R.string.pre_confirm_conflicts), style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary)
                        }
                    }
                }
                is ImportPreview.Ics -> {
                    val r = preview.result
                    Text(stringResource(R.string.pre_summary_ics, r.events.size, r.errors.size), style = YoyoTheme.type.body, color = YoyoTheme.colors.textPrimary)
                    YoyoCard(Modifier.padding(top = YoyoTheme.spacing.s)) {
                        r.events.forEachIndexed { i, e ->
                            if (i > 0) YoyoDivider()
                            YoyoListRow(e.summary, subtitle = "${text.mdw(e.startLocal.toLocalDate())}" + if (e.rrule != null) " · ${e.rrule}" else "")
                        }
                    }
                    Errors(r.errors.map { it.line to it.reason })
                    if (r.ignored.isNotEmpty()) Text(stringResource(R.string.pre_ignored, r.ignored.entries.joinToString("，") { "${it.key}×${it.value}" }), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                    YoyoSectionHeader(stringResource(R.string.pre_list))
                    YoyoChipFlow { data?.visibleLists?.forEach { l -> YoyoChip(l.name, listId == l.id, { listId = l.id }, dot = Color(l.color)) } }
                }
            }
            Spacer(Modifier.height(YoyoTheme.spacing.xl))
        }
        val canImport = when (preview) {
            is ImportPreview.Csv -> preview.result.rows.isNotEmpty() && ((if (replace) preview.ownConflicts else preview.conflicts).isEmpty() || conflictsOk)
            is ImportPreview.Ics -> preview.result.events.isNotEmpty()
        }
        YoyoButton(stringResource(R.string.pre_import), { vm.commit(preview, listId, replace) { nav.open(Routes.IMPORT_RESULT) } }, Modifier.fillMaxWidth().padding(YoyoTheme.spacing.l), enabled = canImport)
    }
}

@Composable
private fun Errors(errors: List<Pair<Int, String>>) {
    if (errors.isEmpty()) return
    YoyoCard(Modifier.padding(top = YoyoTheme.spacing.s), emphasis = CardEmphasis.DANGER) {
        errors.forEach { (line, reason) -> YoyoListRow(stringResource(R.string.pre_line_error, line, reason)) }
    }
}

/** Import result (page 14): success / skipped / failed and the reasons; the error list can be shared. */
@Composable
fun ImportResultScreen(vm: ImportViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val o by vm.outcome.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.res_title), onBack = { nav.openTab(Routes.TIMETABLE) })
        val r: ImportOutcome = o ?: run {
            YoyoEmptyState(stringResource(R.string.pre_empty)) { YoyoButton(stringResource(R.string.res_again), { nav.open(Routes.IMPORT) }) }
            return@Column
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
            Row(horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
                YoyoStat(r.added.toString(), stringResource(R.string.res_added), Modifier.weight(1f), highlight = true)
                YoyoStat(r.skipped.toString(), stringResource(R.string.res_skipped), Modifier.weight(1f))
                YoyoStat(r.failed.toString(), stringResource(R.string.res_failed), Modifier.weight(1f))
            }
            if (!r.committed) {
                YoyoCard(emphasis = CardEmphasis.DANGER) {
                    YoyoListRow(stringResource(if (r.reasons.contains(ImportActions.NO_SEMESTER)) R.string.res_no_semester else R.string.res_rollback))
                }
            }
            if (r.committed && r.added > 0 && r.courses && LocalChinaFeatures.current) {
                YoyoCard(emphasis = CardEmphasis.HIGHLIGHT) {
                    YoyoNavRow(stringResource(R.string.sem_match_school), subtitle = stringResource(R.string.sem_match_school_desc), icon = Icons.Outlined.Schedule) { nav.open(Routes.SCHOOL_TIMES) }
                }
            }
            val reasons = r.reasons.filter { it != ImportActions.NO_SEMESTER }
            if (reasons.isNotEmpty()) {
                YoyoSectionHeader(stringResource(R.string.res_reasons))
                YoyoCard { reasons.forEach { YoyoListRow(it) } }
                YoyoButton(stringResource(R.string.res_export), {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, reasons.joinToString("\n")), null))
                }, variant = ButtonVariant.OUTLINED)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
                YoyoButton(stringResource(R.string.res_again), { nav.open(Routes.IMPORT) }, variant = ButtonVariant.OUTLINED)
                YoyoButton(stringResource(R.string.res_done), { nav.openTab(Routes.TIMETABLE) })
            }
        }
    }
}

fun NavGraphBuilder.timetableGraph() {
    yoyoComposable(Routes.TIMETABLE) { TimetableScreen() }
    yoyoComposable(
        Routes.COURSE_EDIT,
        arguments = listOf("slot", "weekday", "section").map { n -> navArgument(n) { type = NavType.StringType; nullable = true; defaultValue = null } },
    ) { CourseEditScreen() }
    yoyoComposable(Routes.SEMESTERS) { SemesterScreen() }
    yoyoComposable(Routes.IMPORT) { ImportEntryScreen() }
    yoyoComposable(Routes.IMPORT_PREVIEW) { ImportPreviewScreen() }
    yoyoComposable(Routes.IMPORT_RESULT) { ImportResultScreen() }
    yoyoComposable(Routes.IMPORT_EDU) { EduImportScreen() }
    yoyoComposable(
        Routes.IMPORT_WEB,
        arguments =
            listOf("mode", "system", "url").map { n ->
                navArgument(n) {
                    type = NavType.StringType
                    defaultValue = ""
                }
            },
    ) { entry ->
        val args = entry.arguments
        ImportWebScreen(args?.getString("mode").orEmpty(), args?.getString("system").orEmpty(), args?.getString("url").orEmpty())
    }
    yoyoComposable(Routes.IMPORT_AI) { AiImportScreen() }
    yoyoComposable(Routes.IMPORT_ICS_SUB) { IcsSubscriptionScreen() }
    yoyoComposable(Routes.AI_SETTINGS) { AiSettingsScreen() }
    yoyoComposable(Routes.SCHOOL_TIMES) { SchoolTimesScreen() }
}

/**
 * Region-aware smart import card:
 * - International mode (`!chinaFeatures`): puts `.ics` Subscription URL (Canvas / Google Calendar) and AI Screenshot/PDF/Text Scanner first, hiding Chinese 教务 systems.
 * - China mode (`chinaFeatures`): shows 教务导课, AI Web, AI Screenshot/Text, and `.ics` Subscription URL.
 */
@Composable
private fun SmartImportCard(chinaFeatures: Boolean, open: (String) -> Unit) {
    YoyoCard(Modifier.padding(bottom = YoyoTheme.spacing.m)) {
        if (!chinaFeatures) {
            YoyoNavRow(
                stringResource(R.string.sub_entry),
                subtitle = stringResource(R.string.sub_entry_desc),
                icon = Icons.Outlined.Link,
            ) {
                open(Routes.IMPORT_ICS_SUB)
            }
            YoyoDivider()
            YoyoNavRow(
                stringResource(R.string.ait_entry),
                subtitle = stringResource(R.string.ait_entry_desc),
                icon = Icons.Outlined.AutoAwesome,
            ) {
                open(Routes.IMPORT_AI)
            }
            YoyoDivider()
            YoyoNavRow(
                stringResource(R.string.aiw_entry),
                subtitle = stringResource(R.string.aiw_entry_desc),
                icon = Icons.Outlined.Language,
            ) {
                open(Routes.importWeb(MODE_AI, EduSystem.AUTO.id, ""))
            }
        } else {
            YoyoNavRow(
                stringResource(R.string.edu_entry),
                subtitle = stringResource(R.string.edu_entry_desc),
                icon = Icons.Outlined.AccountBalance,
            ) {
                open(Routes.IMPORT_EDU)
            }
            YoyoDivider()
            YoyoNavRow(
                stringResource(R.string.aiw_entry),
                subtitle = stringResource(R.string.aiw_entry_desc),
                icon = Icons.Outlined.Language,
            ) {
                open(Routes.importWeb(MODE_AI, EduSystem.AUTO.id, ""))
            }
            YoyoDivider()
            YoyoNavRow(
                stringResource(R.string.ait_entry),
                subtitle = stringResource(R.string.ait_entry_desc),
                icon = Icons.Outlined.AutoAwesome,
            ) {
                open(Routes.IMPORT_AI)
            }
            YoyoDivider()
            YoyoNavRow(
                stringResource(R.string.sub_entry),
                subtitle = stringResource(R.string.sub_entry_desc),
                icon = Icons.Outlined.Link,
            ) {
                open(Routes.IMPORT_ICS_SUB)
            }
        }
    }
}

/** Errors of a 教务 / AI import have no file line; they are listed as they are. */
@Composable
private fun SourceErrors(errors: List<String>) {
    if (errors.isEmpty()) return
    YoyoCard(Modifier.padding(top = YoyoTheme.spacing.s), emphasis = CardEmphasis.WARNING) {
        errors.forEach { YoyoListRow(it) }
    }
}

/** Progress of an AI file recognition started from the import page, or why it failed. */
@Composable
private fun FileStatus(
    recognizing: Boolean,
    error: String?,
) {
    val text = if (recognizing) stringResource(R.string.imp_recognizing) else error ?: return
    YoyoCard(Modifier.padding(top = YoyoTheme.spacing.m), emphasis = if (recognizing) CardEmphasis.HIGHLIGHT else CardEmphasis.DANGER) {
        YoyoListRow(text)
    }
}
