package com.yoyo.reminder.feature.settings

import com.yoyo.reminder.core.ui.nav.yoyoComposable
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import com.yoyo.reminder.core.data.actions.BackupActions
import com.yoyo.reminder.core.data.diag.ActivityLog
import com.yoyo.reminder.core.data.platform.PlatformHealth
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.backup.BackupCodec
import com.yoyo.reminder.core.domain.backup.BackupError
import com.yoyo.reminder.core.domain.backup.BackupException
import com.yoyo.reminder.core.domain.backup.RestoreMode
import com.yoyo.reminder.core.domain.compliance.DiagnosticsExporter
import com.yoyo.reminder.core.domain.compliance.DiagnosticsPackage
import com.yoyo.reminder.core.domain.compliance.LogLine
import com.yoyo.reminder.core.domain.importing.IcsExportResult
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoDivider
import com.yoyo.reminder.core.ui.component.YoyoNavRow
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class BackupViewModel @Inject constructor(private val repo: Repository, private val backup: BackupActions) : ViewModel() {
    val zone get() = repo.time.zone()
    val today get() = repo.time.now().atZone(zone).toLocalDate()
    fun export(password: CharArray) = backup.export(password)
    fun summary(bytes: ByteArray) = backup.summary(bytes)
    suspend fun restore(bytes: ByteArray, password: CharArray, mode: RestoreMode) = backup.restore(bytes, password, mode)
    fun ics(): IcsExportResult = backup.exportIcs()
}

private sealed interface BackupStep {
    data object Password : BackupStep
    data class Restore(val bytes: ByteArray, val created: String, val schema: Int, val counts: String) : BackupStep
    data class Ics(val result: IcsExportResult) : BackupStep
    data class Message(val text: String) : BackupStep
}

@Composable
private fun backupError(e: BackupException) = stringResource(
    when (e.error) {
        BackupError.WRONG_PASSWORD_OR_TAMPERED -> R.string.bk_err_password
        BackupError.UNKNOWN_FORMAT -> R.string.bk_err_format
        BackupError.UNSUPPORTED_FORMAT_VERSION, BackupError.UNSUPPORTED_SCHEMA -> R.string.bk_err_version
        BackupError.CORRUPTED -> R.string.bk_err_corrupt
    },
)

/** Backup & restore (R45) and ICS export (R27.5); files go through SAF to places the user picks. */
@Composable
fun BackupScreen(vm: BackupViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<BackupStep?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var pendingBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingIcs by remember { mutableStateOf<String?>(null) }
    var restoreError by remember { mutableStateOf<BackupException?>(null) }
    val encrypting = stringResource(R.string.bk_encrypting)
    val decrypting = stringResource(R.string.bk_decrypting)

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pendingBytes
        pendingBytes = null
        if (uri != null && bytes != null) {
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            scope.launch { snackbar.showSnackbar(context.getString(R.string.bk_saved, bytes.size / KB + 1)) }
        }
    }
    val createIcs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri ->
        val t = pendingIcs
        pendingIcs = null
        if (uri != null && t != null) context.contentResolver.openOutputStream(uri)?.use { it.write(t.toByteArray()) }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } } ?: return@launch
            try {
                val s = vm.summary(bytes)
                val counts = s.counts.filterValues { it > 0 }.entries.joinToString("，") { (k, v) -> "$k $v" }
                step = BackupStep.Restore(bytes, s.createdAt.atZone(vm.zone).toLocalDate().toString(), s.schemaVersion, counts)
            } catch (e: BackupException) {
                restoreError = e
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.bk_title), onBack = nav::back)
        Column(Modifier.padding(horizontal = YoyoTheme.spacing.l)) {
            YoyoCard {
                YoyoNavRow(stringResource(R.string.bk_export), subtitle = stringResource(R.string.bk_export_desc), icon = Icons.Outlined.Backup) { step = BackupStep.Password }
                YoyoDivider()
                YoyoNavRow(stringResource(R.string.bk_restore), subtitle = stringResource(R.string.bk_restore_desc), icon = Icons.Outlined.Restore) { open.launch(arrayOf("*/*")) }
                YoyoDivider()
                YoyoNavRow(stringResource(R.string.bk_ics), subtitle = stringResource(R.string.bk_ics_desc), icon = Icons.Outlined.Event) { step = BackupStep.Ics(vm.ics()) }
            }
            Text(stringResource(R.string.bk_sensitive), Modifier.padding(top = YoyoTheme.spacing.m), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
        }
    }
    busy?.let { t ->
        YoyoDialog(t, onDismiss = {}, confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel), onConfirm = {}, confirmEnabled = false) {
            Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(); Spacer(Modifier.width(YoyoTheme.spacing.l)); Text(t, style = YoyoTheme.type.body) }
        }
    }
    restoreError?.let { e -> YoyoDialog(stringResource(R.string.bk_failed, backupError(e)), onDismiss = { restoreError = null }, confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_close), onConfirm = { restoreError = null }) }
    when (val s = step) {
        null -> Unit
        is BackupStep.Message -> YoyoDialog(s.text, onDismiss = { step = null }, confirmText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_close), onConfirm = { step = null })
        BackupStep.Password -> {
            var pw by remember { mutableStateOf("") }
            var again by remember { mutableStateOf("") }
            YoyoDialog(
                stringResource(R.string.bk_password), onDismiss = { step = null }, confirmText = stringResource(R.string.bk_export),
                confirmEnabled = pw.length >= BackupCodec.MIN_PASSWORD_LENGTH && pw == again, dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
                onConfirm = {
                    val chars = pw.toCharArray()
                    step = null
                    busy = encrypting
                    scope.launch {
                        val bytes = withContext(Dispatchers.Default) { runCatching { vm.export(chars) } }
                        busy = null
                        bytes.onSuccess { pendingBytes = it; create.launch("yoyo-${vm.today}.yoyobackup") }
                            .onFailure { step = BackupStep.Message(it.message.orEmpty()) }
                    }
                },
            ) {
                Text(stringResource(R.string.bk_password_hint, BackupCodec.MIN_PASSWORD_LENGTH), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                YoyoTextField(pw, { pw = it }, stringResource(R.string.bk_password), password = true)
                YoyoTextField(again, { again = it }, stringResource(R.string.bk_password_again), password = true, isError = again.isNotEmpty() && again != pw)
            }
        }
        is BackupStep.Restore -> {
            var pw by remember { mutableStateOf("") }
            var mode by remember { mutableStateOf(RestoreMode.MERGE) }
            var confirmReplace by remember { mutableStateOf(false) }
            YoyoDialog(
                stringResource(R.string.bk_restore), onDismiss = { step = null }, dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
                confirmText = stringResource(if (mode == RestoreMode.REPLACE && confirmReplace) R.string.bk_confirm_replace else R.string.bk_continue),
                confirmEnabled = pw.length >= BackupCodec.MIN_PASSWORD_LENGTH,
                onConfirm = {
                    if (mode == RestoreMode.REPLACE && !confirmReplace) { confirmReplace = true; return@YoyoDialog }
                    val chars = pw.toCharArray()
                    val bytes = s.bytes
                    step = null
                    busy = decrypting
                    scope.launch {
                        val r = withContext(Dispatchers.Default) { runCatching { vm.restore(bytes, chars, mode) } }
                        busy = null
                        step = BackupStep.Message(
                            r.fold(
                                { res -> if (res.replaced) context.getString(R.string.bk_replace_done, res.added) else context.getString(R.string.bk_restore_done, res.added, res.unchanged, res.conflictsKeptBoth) },
                                { e -> if (e is BackupException) context.getString(R.string.bk_err_password) else context.getString(R.string.bk_failed, e.message.orEmpty()) },
                            ),
                        )
                    }
                },
            ) {
                Text(stringResource(R.string.bk_summary, s.created, s.schema, s.counts), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                YoyoTextField(pw, { pw = it }, stringResource(R.string.bk_password), password = true)
                listOf(RestoreMode.MERGE to R.string.bk_merge, RestoreMode.REPLACE to R.string.bk_replace).forEach { (m, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(mode == m, { mode = m; confirmReplace = false })
                        Text(stringResource(label), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textPrimary)
                    }
                }
                if (mode == RestoreMode.REPLACE && confirmReplace) Text(stringResource(R.string.bk_replace_confirm), style = YoyoTheme.type.caption, color = YoyoTheme.colors.danger)
            }
        }
        is BackupStep.Ics -> {
            val r = s.result
            val skipped = if (r.skippedUnsupportedRule.isEmpty()) "" else stringResource(R.string.bk_ics_skipped, r.skippedUnsupportedRule.joinToString("、"))
            YoyoDialog(
                stringResource(R.string.bk_ics), onDismiss = { step = null }, dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
                confirmText = stringResource(R.string.bk_continue), confirmEnabled = r.exported > 0,
                onConfirm = { pendingIcs = r.text; step = null; createIcs.launch("yoyo-${vm.today}.ics") },
            ) { Text(stringResource(R.string.bk_ics_confirm, r.exported, skipped), style = YoyoTheme.type.body) }
        }
    }
}

private const val KB = 1024

@HiltViewModel
class FeedbackViewModel @Inject constructor(private val repo: Repository, private val log: ActivityLog) : ViewModel() {
    /** Builds the 7-day redacted package; titles and notes of this namespace are masked as secrets (R39). */
    suspend fun build(description: String, type: String, health: PlatformHealth, appVersion: String): DiagnosticsPackage {
        val d = repo.await()
        val now = repo.time.now()
        val lines = log.recent(d.namespace, now) + LogLine(now, d.namespace, "feedback[$type]: $description")
        val secrets = d.activeEvents.flatMap { listOf(it.title, it.note) } + d.courses.flatMap { listOf(it.name, it.location, it.teacher) }
        return DiagnosticsExporter.build(
            lines, d.namespace, now, secrets, appVersion, Build.VERSION.SDK_INT, Build.MANUFACTURER.lowercase(),
            mapOf("notifications" to health.notifications, "exactAlarm" to health.exactAlarm, "fullScreen" to health.fullScreen, "battery" to health.batteryUnrestricted),
        )
    }
}

/** Feedback & diagnostics (R39): the package is shown first and shared only after confirmation; nothing uploads. */
@Composable
fun FeedbackScreen(vm: FeedbackViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(R.string.fb_type_missed) }
    var desc by remember { mutableStateOf("") }
    var pkg by remember { mutableStateOf<DiagnosticsPackage?>(null) }
    val typeLabel = stringResource(type)
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
    val header = stringResource(R.string.fb_header, "%1", "%2")
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.fb_title), onBack = nav::back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
            YoyoSectionHeader(stringResource(R.string.fb_type))
            YoyoChipFlow { listOf(R.string.fb_type_missed, R.string.fb_type_late, R.string.fb_type_data, R.string.fb_type_other).forEach { t -> YoyoChip(stringResource(t), type == t, { type = t }) } }
            YoyoTextField(desc, { desc = it }, stringResource(R.string.fb_desc), singleLine = false, minLines = 3)
            Text(stringResource(R.string.fb_scope), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
            YoyoButton(stringResource(R.string.fb_build), { scope.launch { pkg = vm.build(desc, typeLabel, PlatformHealth.read(context, null), version) } }, Modifier.fillMaxWidth())
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }
    pkg?.let { p ->
        YoyoDialog(
            stringResource(R.string.fb_preview), onDismiss = { pkg = null }, dismissText = stringResource(com.yoyo.reminder.core.ui.R.string.ui_cancel),
            confirmText = stringResource(R.string.fb_share),
            onConfirm = {
                val shared = DiagnosticsExporter.share(p, userConfirmed = true)
                pkg = null
                val body = (listOf(header.replace("%1", shared.from.toString()).replace("%2", shared.to.toString()), "sdk=${shared.sdkInt} oem=${shared.oemCategory} app=${shared.appVersion}", "permissions=${shared.permissions}") + shared.lines).joinToString("\n")
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body), null))
            },
        ) {
            Column(Modifier.heightIn(max = YoyoTheme.spacing.xxl * PREVIEW_HEIGHT_STEPS).verticalScroll(rememberScrollState())) {
                Text("sdk=${p.sdkInt} · ${p.oemCategory} · ${p.appVersion}", style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
                p.lines.forEach { Text(it, style = YoyoTheme.type.label, color = YoyoTheme.colors.textPrimary) }
            }
        }
    }
}

private const val PREVIEW_HEIGHT_STEPS = 12

fun NavGraphBuilder.settingsGraph(onPrivacyAccepted: () -> Unit) {
    yoyoComposable(Routes.SETTINGS) { SettingsScreen() }
    yoyoComposable(Routes.PRIVACY) { PrivacyScreen(onAccepted = onPrivacyAccepted) }
    yoyoComposable(Routes.LOGIN) { LoginScreen() }
    yoyoComposable(Routes.REGISTER) { RegisterScreen() }
    yoyoComposable(Routes.SELF_CHECK) { SelfCheckScreen() }
    yoyoComposable(Routes.PERMISSIONS) { PermissionScreen() }
    yoyoComposable(Routes.OEM_GUIDE) { OemGuideScreen() }
    yoyoComposable(Routes.SNOOZE_INFO) { SnoozeScreen() }
    yoyoComposable(Routes.RECOVERY) { RecoveryScreen() }
    yoyoComposable(Routes.APPEARANCE) { AppearanceScreen() }
    yoyoComposable(Routes.ABOUT) { AboutScreen() }
    yoyoComposable(Routes.WIDGET_CONFIG) { WidgetConfigScreen() }
    yoyoComposable(Routes.FEEDBACK) { FeedbackScreen() }
    yoyoComposable(Routes.BACKUP) { BackupScreen() }
}
