package com.yoyo.reminder.feature.timetable

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import com.yoyo.reminder.core.data.ai.AiException
import com.yoyo.reminder.core.domain.importing.edu.AiPrompts
import com.yoyo.reminder.core.domain.importing.edu.EduCaptureScript
import com.yoyo.reminder.core.domain.importing.edu.EduParsers
import com.yoyo.reminder.core.domain.importing.edu.EduSystem
import com.yoyo.reminder.core.domain.importing.edu.HtmlText
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.CardEmphasis
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoCard
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoNavRow
import com.yoyo.reminder.core.ui.component.YoyoSwitchRow
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.component.YoyoTopBar
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener

internal const val MODE_EDU = "edu"
internal const val MODE_AI = "ai"

/** Pages shorter than this after compaction have no timetable to recognise (a login page, an error page). */
private const val MIN_PAGE_TEXT = 20
private const val PROGRESS_DONE = 100
private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

/** "jw.example.edu.cn" → "http://jw.example.edu.cn"; many 教务 systems are plain http and redirect when not. */
internal fun normalizeUrl(raw: String): String {
    // Chinese keyboards type full-width punctuation: "jw。xx。edu。cn：8080／" must still work.
    val t =
        raw.trim()
            .replace('。', '.').replace('．', '.').replace('：', ':').replace('／', '/')
            .replace('？', '?').replace('＝', '=').replace('＆', '&').replace(" ", "")
    return if (t.isEmpty() || t.contains("://")) t else "http://$t"
}

/** evaluateJavascript hands back the script value JSON-encoded ("\"…\"" or "null"). */
private fun jsString(raw: String?): String = (raw?.let { runCatching { JSONTokener(it).nextValue() }.getOrNull() } as? String).orEmpty()

/** State of the import browser. Held across recompositions; the WebView is recreated with the screen. */
private class WebImportState(initialUrl: String) {
    var web by mutableStateOf<WebView?>(null)
    var address by mutableStateOf(initialUrl)
    var progress by mutableIntStateOf(PROGRESS_DONE)
    var canBack by mutableStateOf(false)
    var desktop by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var offerAi by mutableStateOf(false)
    var needSettings by mutableStateOf(false)

    fun go() {
        address = normalizeUrl(address)
        web?.loadUrl(address)
    }

    fun setDesktopMode(on: Boolean) {
        desktop = on
        web?.settings?.userAgentString = if (on) DESKTOP_UA else null
        web?.reload()
    }

    /** Runs [script] in the page; [block] gets the decoded value of the script. */
    fun capture(
        scope: CoroutineScope,
        script: String,
        block: suspend (String) -> Unit,
    ) {
        val w = web ?: return
        busy = true
        message = null
        offerAi = false
        w.evaluateJavascript(script) { raw ->
            scope.launch {
                try {
                    block(jsString(raw))
                } finally {
                    busy = false
                }
            }
        }
    }
}

private class WebTexts(val noData: String, val emptyPage: String, val aiLabel: String)

/** AI 网页识别: the page HTML (all frames) is reduced to text and sent to the AI service. */
private suspend fun recognizePage(
    s: WebImportState,
    vm: ImportViewModel,
    open: (String) -> Unit,
    texts: WebTexts,
    html: String,
) {
    val text = withContext(Dispatchers.Default) { HtmlText.compact(html, AiPrompts.MAX_PAGE_CHARS) }
    try {
        if (text.length < MIN_PAGE_TEXT) throw AiException(texts.emptyPage)
        vm.recognize(texts.aiLabel, "网页 ${s.address}", text)
        open(Routes.IMPORT_PREVIEW)
    } catch (e: AiException) {
        s.message = e.message
        s.needSettings = !vm.aiConfig().complete
    }
}

/** 一键导课: the capture script's {system, payload}; an unknown system offers AI recognition instead. */
private suspend fun importCaptured(
    s: WebImportState,
    vm: ImportViewModel,
    open: (String) -> Unit,
    texts: WebTexts,
    value: String,
) {
    val o = runCatching { JSONObject(value) }.getOrNull()
    val payload = o?.optString("payload").orEmpty()
    val reported = EduSystem.of(o?.optString("system").orEmpty()) ?: EduSystem.AUTO
    val found = if (reported == EduSystem.AUTO) EduParsers.detect(payload) else reported
    if (found == null) {
        s.message = texts.noData
        s.offerAi = true
    } else {
        vm.stageEdu(found, payload)
        open(Routes.IMPORT_PREVIEW)
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun importWebView(
    ctx: Context,
    s: WebImportState,
): WebView =
    WebView(ctx).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        // window.open (正方 opens the timetable in a new window) loads in this view.
        settings.setSupportMultipleWindows(false)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient =
            object : WebViewClient() {
                override fun onPageFinished(
                    view: WebView,
                    url: String?,
                ) {
                    s.canBack = view.canGoBack()
                    if (url != null && !url.startsWith("about:")) s.address = url
                }
            }
        webChromeClient =
            object : WebChromeClient() {
                override fun onProgressChanged(
                    view: WebView,
                    newProgress: Int,
                ) {
                    s.progress = newProgress
                }
            }
        if (s.address.isNotBlank()) loadUrl(normalizeUrl(s.address))
        s.web = this
    }

/**
 * In-app browser of the web imports. [mode] [MODE_EDU]: the user logs in to their 教务 system and taps 一键导课,
 * which runs [EduCaptureScript] in the page (session cookies included) and parses the result locally.
 * [mode] [MODE_AI]: AI 网页识别 — the visible page (and its frames) is reduced to text and sent to the user's AI service.
 */
@Composable
fun ImportWebScreen(
    mode: String,
    systemId: String,
    initialUrl: String,
    vm: ImportViewModel = hiltViewModel(),
) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val edu = mode == MODE_EDU
    val system = EduSystem.of(systemId) ?: EduSystem.AUTO
    val s = remember { WebImportState(initialUrl) }
    val texts =
        WebTexts(stringResource(R.string.web_no_system), stringResource(R.string.web_empty_page), stringResource(R.string.aiw_label))
    BackHandler(enabled = s.canBack) { s.web?.goBack() }
    DisposableEffect(Unit) { onDispose { s.web?.destroy() } }
    val recognize = { s.capture(scope, EduCaptureScript.PAGE_HTML) { recognizePage(s, vm, nav::open, texts, it) } }
    val oneTap = { s.capture(scope, EduCaptureScript.build(system)) { importCaptured(s, vm, nav::open, texts, it) } }
    Column(Modifier.fillMaxSize()) {
        YoyoTopBar(
            stringResource(if (edu) R.string.web_title_edu else R.string.web_title_ai),
            subtitle = if (edu) system.label else null,
            onBack = nav::back,
        )
        Row(Modifier.padding(horizontal = YoyoTheme.spacing.l), verticalAlignment = Alignment.CenterVertically) {
            YoyoTextField(
                s.address,
                { s.address = it },
                stringResource(R.string.edu_url_label),
                Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            )
            YoyoButton(stringResource(R.string.web_go), s::go, variant = ButtonVariant.TEXT, enabled = s.address.isNotBlank())
        }
        if (s.progress < PROGRESS_DONE) LinearProgressIndicator({ s.progress / PROGRESS_DONE.toFloat() }, Modifier.fillMaxWidth())
        AndroidView(factory = { ctx -> importWebView(ctx, s) }, modifier = Modifier.weight(1f).fillMaxWidth())
        WebImportBar(s, edu, recognize, oneTap) { nav.open(Routes.AI_SETTINGS) }
    }
}

@Composable
private fun WebImportBar(
    s: WebImportState,
    edu: Boolean,
    recognize: () -> Unit,
    oneTap: () -> Unit,
    openSettings: () -> Unit,
) {
    Column(Modifier.padding(YoyoTheme.spacing.m), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
        s.message?.let { m ->
            YoyoCard(emphasis = CardEmphasis.WARNING) {
                YoyoListRow(m)
                if (s.needSettings) {
                    YoyoNavRow(stringResource(R.string.ai_settings_title), icon = Icons.Outlined.Settings, onClick = openSettings)
                }
            }
        }
        YoyoSwitchRow(
            stringResource(R.string.web_desktop),
            s.desktop,
            s::setDesktopMode,
            subtitle = stringResource(R.string.web_desktop_desc),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
            val aiVariant = if (!edu || s.offerAi) ButtonVariant.FILLED else ButtonVariant.OUTLINED
            YoyoButton(
                stringResource(R.string.aiw_recognize),
                recognize,
                Modifier.weight(1f),
                variant = aiVariant,
                enabled = !s.busy,
                loading = s.busy && !edu,
            )
            if (edu) YoyoButton(stringResource(R.string.web_one_tap), oneTap, Modifier.weight(1f), enabled = !s.busy, loading = s.busy)
        }
        Text(
            stringResource(if (edu) R.string.web_hint_edu else R.string.web_hint_ai),
            style = YoyoTheme.type.caption,
            color = YoyoTheme.colors.textSecondary,
        )
    }
}
