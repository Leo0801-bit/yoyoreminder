package com.yoyo.reminder.feature.timetable

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.navigation.compose.hiltViewModel
import com.yoyo.reminder.core.data.ai.AiException
import com.yoyo.reminder.core.data.ai.AiSettings
import com.yoyo.reminder.core.domain.importing.edu.AiConfig
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.CardEmphasis
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoChip
import com.yoyo.reminder.core.ui.component.YoyoChipFlow
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoNavRow
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import kotlinx.coroutines.launch

/** AI 识别课表 from a file (PDF, Excel, Word, CSV …), a screenshot / photo or pasted text (any layout). */
@Composable
fun AiImportScreen(vm: ImportViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var configured by remember { mutableStateOf(true) }
    val imageLabel = stringResource(R.string.ait_label_image)
    val textLabel = stringResource(R.string.ait_label_text)
    val fileLabel = stringResource(R.string.ait_label_file)
    LaunchedEffect(Unit) { configured = vm.aiConfig().complete }

    fun launchRecognition(block: suspend () -> Unit) {
        busy = true
        message = null
        scope.launch {
            try {
                block()
                nav.open(Routes.IMPORT_PREVIEW)
            } catch (e: AiException) {
                message = e.message
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.ait_title), onBack = nav::back)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l),
            verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s),
        ) {
            if (!configured) {
                YoyoCard(emphasis = CardEmphasis.WARNING) {
                    YoyoNavRow(stringResource(R.string.ai_not_configured), icon = Icons.Outlined.Settings) { nav.open(Routes.AI_SETTINGS) }
                }
            }
            AiPickers(
                busy,
                onFile = { uri ->
                    launchRecognition {
                        val input = readForAi(context, uri, displayName(context, uri))
                        vm.recognize(fileLabel, input.source, input.text, input.images)
                    }
                },
                onImage = { uri ->
                    launchRecognition {
                        val input = readForAi(context, uri, "")
                        vm.recognize(imageLabel, "课表截图", input.text, input.images)
                    }
                },
            )
            YoyoTextField(text, { text = it }, stringResource(R.string.ait_text_label), singleLine = false, minLines = 6)
            YoyoButton(
                stringResource(R.string.ait_recognize_text),
                { launchRecognition { vm.recognize(textLabel, "粘贴的文本", text) } },
                Modifier.fillMaxWidth(),
                variant = ButtonVariant.OUTLINED,
                enabled = !busy && text.isNotBlank(),
                loading = busy,
            )
            message?.let { YoyoCard(emphasis = CardEmphasis.DANGER) { YoyoListRow(it) } }
            YoyoNavRow(stringResource(R.string.ai_settings_title), icon = Icons.Outlined.Settings) { nav.open(Routes.AI_SETTINGS) }
            Text(stringResource(R.string.ai_privacy), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
        }
    }
}

/** 选择课表文件 (PDF, Excel, Word …) and 选择课表截图或照片. */
@Composable
private fun AiPickers(
    busy: Boolean,
    onFile: (Uri) -> Unit,
    onImage: (Uri) -> Unit,
) {
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> uri?.let(onFile) }
    val images = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? -> uri?.let(onImage) }
    YoyoButton(
        stringResource(R.string.ait_pick_file),
        { files.launch(AI_FILE_TYPES) },
        Modifier.fillMaxWidth(),
        enabled = !busy,
        loading = busy,
        icon = Icons.Outlined.Description,
    )
    Text(stringResource(R.string.ait_file_hint), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
    YoyoButton(
        stringResource(R.string.ait_pick_image),
        { images.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        Modifier.fillMaxWidth(),
        variant = ButtonVariant.OUTLINED,
        enabled = !busy,
        icon = Icons.Outlined.Image,
    )
}

/** AI 识别设置: the built-in DeepSeek service (default) or any OpenAI-compatible service; keys are stored encrypted. */
@Composable
fun AiSettingsScreen(vm: ImportViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    var custom by remember { mutableStateOf(false) }
    var base by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val s = vm.aiSettings()
        custom = s.custom
        base = s.own.baseUrl
        model = s.own.model
        key = s.own.apiKey
        loaded = true
    }
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(stringResource(R.string.ai_settings_title), onBack = nav::back)
        if (!loaded) return@Column
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l),
            verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s),
        ) {
            YoyoChipFlow {
                YoyoChip(stringResource(R.string.ai_builtin), !custom, { custom = false })
                YoyoChip(stringResource(R.string.ai_custom), custom, { custom = true })
            }
            if (custom) {
                YoyoTextField(
                    base,
                    { base = it },
                    stringResource(R.string.ai_base),
                    supporting = stringResource(R.string.ai_base_hint),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                YoyoTextField(model, { model = it }, stringResource(R.string.ai_model), supporting = stringResource(R.string.ai_model_hint))
                YoyoTextField(key, { key = it }, stringResource(R.string.ai_key), password = true)
            } else {
                val ready = vm.builtinAi.complete
                YoyoCard(emphasis = if (ready) CardEmphasis.HIGHLIGHT else CardEmphasis.WARNING) {
                    YoyoListRow(
                        stringResource(if (ready) R.string.ai_builtin_ready else R.string.ai_builtin_missing),
                        subtitle = stringResource(R.string.ai_builtin_desc, vm.builtinAi.model),
                    )
                }
            }
            AiSettingsActions(vm) { AiSettings(custom, AiConfig(base, model, key)) }
            Text(stringResource(R.string.ai_privacy), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
        }
    }
}

/** 测试连接 / 保存 and their result. */
@Composable
private fun AiSettingsActions(
    vm: ImportViewModel,
    current: () -> AiSettings,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val saved = stringResource(R.string.ai_saved)
    val ok = stringResource(R.string.ai_test_ok)
    Row(horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
        YoyoButton(stringResource(R.string.ai_test), {
            busy = true
            scope.launch {
                result =
                    try {
                        vm.testAi(current().let { if (it.custom) it.own else vm.builtinAi })
                        true to ok
                    } catch (e: AiException) {
                        false to e.message.orEmpty()
                    }
                busy = false
            }
        }, Modifier.weight(1f), variant = ButtonVariant.OUTLINED, enabled = !busy, loading = busy)
        YoyoButton(stringResource(R.string.ai_save), {
            scope.launch {
                vm.saveAi(current())
                result = true to saved
            }
        }, Modifier.weight(1f))
    }
    result?.let { (good, text) ->
        YoyoCard(emphasis = if (good) CardEmphasis.HIGHLIGHT else CardEmphasis.DANGER) { YoyoListRow(text) }
    }
}
