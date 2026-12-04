package com.yoyo.reminder.feature.settings

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.yoyo.reminder.core.data.auth.AuthError
import com.yoyo.reminder.core.data.auth.AuthRepository
import com.yoyo.reminder.core.data.auth.AuthResult
import com.yoyo.reminder.core.data.auth.AuthState
import com.yoyo.reminder.core.domain.account.AuthForm
import com.yoyo.reminder.core.domain.account.FieldError
import com.yoyo.reminder.core.ui.component.LocalAppScope
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoGlassRow
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoRowStack
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the account pages are waiting for. */
enum class Busy { NONE, SENDING, SIGNING_IN, DELETING }

/** A code was emailed to [email]; [otpId] signs in with it. */
data class SentCode(val email: String, val otpId: String)

/**
 * Email-code sign-in (a new email becomes an account), logout and account deletion. Where the app goes afterwards is
 * decided by the shell, which follows [AuthRepository.state]: signed in → home, signed out → login.
 */
@HiltViewModel
class AccountViewModel @Inject constructor(private val auth: AuthRepository) : ViewModel() {
    val state: StateFlow<AuthState> = auth.state

    private val _busy = MutableStateFlow(Busy.NONE)
    val busy: StateFlow<Busy> = _busy.asStateFlow()

    private val _error = MutableStateFlow<AuthResult.Failed?>(null)
    val error: StateFlow<AuthResult.Failed?> = _error.asStateFlow()

    private val _sent = MutableStateFlow<SentCode?>(null)
    val sent: StateFlow<SentCode?> = _sent.asStateFlow()

    /** Seconds until another code may be requested; 0 = now. */
    private val _cooldown = MutableStateFlow(0)
    val cooldown: StateFlow<Int> = _cooldown.asStateFlow()
    private var timer: Job? = null

    fun clearError() {
        _error.value = null
    }

    /** A code is only good for the address it was sent to: another address needs a new one. */
    fun emailChanged(email: String) {
        if (_sent.value != null && _sent.value?.email != AuthForm.normalize(email)) _sent.value = null
    }

    fun sendCode(email: String) {
        if (_cooldown.value > 0) return
        val mail = AuthForm.normalize(email)
        run(Busy.SENDING) {
            auth.requestCode(mail).also {
                if (it is AuthResult.CodeSent) {
                    _sent.value = SentCode(mail, it.otpId)
                    startCooldown()
                }
            }
        }
    }

    fun login(code: String) {
        val sent = _sent.value ?: return
        run(Busy.SIGNING_IN) { auth.loginWithCode(sent.otpId, code) }
    }

    fun logout() = viewModelScope.launch { auth.logout() }

    fun deleteAccount(onDone: (AuthResult) -> Unit) = run(Busy.DELETING) { auth.deleteAccount().also(onDone) }

    private fun startCooldown() {
        timer?.cancel()
        timer = viewModelScope.launch {
            for (left in AuthForm.RESEND_SECONDS downTo 1) {
                _cooldown.value = left
                delay(SECOND_MS)
            }
            _cooldown.value = 0
        }
    }

    private fun run(what: Busy, block: suspend () -> AuthResult) {
        if (_busy.value != Busy.NONE) return
        _busy.value = what
        _error.value = null
        viewModelScope.launch {
            try {
                _error.value = block() as? AuthResult.Failed
            } finally {
                _busy.value = Busy.NONE
            }
        }
    }

    private companion object {
        const val SECOND_MS = 1_000L
    }
}

@Composable
private fun fieldMessage(e: FieldError?): String? = e?.let {
    stringResource(
        when (it) {
            FieldError.EMAIL_EMPTY -> R.string.auth_err_email_empty
            FieldError.EMAIL_INVALID -> R.string.auth_err_email_invalid
            FieldError.CODE_EMPTY -> R.string.auth_err_code_empty
            FieldError.CODE_INVALID -> R.string.auth_err_code_length
        },
    )
}

@Composable
private fun errorMessage(f: AuthResult.Failed): String {
    val res = when (f.error) {
        AuthError.NETWORK -> R.string.auth_err_network
        AuthError.INVALID_CODE -> R.string.auth_err_code_wrong
        AuthError.EMAIL_INVALID -> R.string.auth_err_email_rejected
        AuthError.TOO_MANY_REQUESTS -> R.string.auth_err_too_many
        AuthError.FORBIDDEN -> R.string.auth_err_forbidden
        AuthError.SESSION_EXPIRED -> R.string.auth_err_session
        AuthError.SERVER -> R.string.auth_err_server
        AuthError.UNKNOWN -> R.string.auth_err_unknown
    }
    return stringResource(res)
}

/**
 * 登录页 (also sign-up): email → 发送验证码 (then a 60 s countdown) → the 8-digit code from the email → 登录. A new
 * email becomes an account once its code is accepted. Back leaves the app (there is nothing behind it).
 */
@Composable
fun LoginScreen(vm: AccountViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    BackHandler { (context as? Activity)?.finish() }
    val state by vm.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val sent by vm.sent.collectAsStateWithLifecycle()
    val cooldown by vm.cooldown.collectAsStateWithLifecycle()
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    // Field errors appear once the user has tried to send / log in, then follow the typing.
    var triedSend by rememberSaveable { mutableStateOf(false) }
    var triedLogin by rememberSaveable { mutableStateOf(false) }
    val emailError = if (triedSend || triedLogin) AuthForm.email(email) else null
    val codeError = if (triedLogin) AuthForm.code(code) else null

    val send = {
        triedSend = true
        if (AuthForm.email(email) == null) vm.sendCode(email)
    }
    val login = {
        triedLogin = true
        if (sent != null && AuthForm.login(email, code).ok) {
            focus.clearFocus()
            vm.login(code)
        }
    }
    // The whole code typed (or pasted): log in straight away.
    LaunchedEffect(code, sent) {
        if (sent != null && code.length == AuthForm.CODE_LENGTH && busy == Busy.NONE && error == null) login()
    }

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = FORM_MAX_WIDTH.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
            Spacer(Modifier.height(YoyoTheme.spacing.xxl * 2))
            Text(stringResource(R.string.auth_title), style = YoyoTheme.type.title, color = YoyoTheme.colors.textPrimary)
            Text(stringResource(R.string.auth_sub), style = YoyoTheme.type.body, color = YoyoTheme.colors.textSecondary)
            Spacer(Modifier.height(YoyoTheme.spacing.m))
            if ((state as? AuthState.SignedOut)?.expired == true && error == null) {
                Text(stringResource(R.string.auth_expired), style = YoyoTheme.type.body, color = YoyoTheme.colors.danger)
            }
            YoyoTextField(
                email,
                {
                    email = it
                    vm.emailChanged(it)
                    vm.clearError()
                },
                stringResource(R.string.auth_email),
                supporting = fieldMessage(emailError),
                isError = emailError != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send),
                trailing = {
                    TextButton(onClick = send, enabled = cooldown == 0 && busy == Busy.NONE) {
                        Text(
                            when {
                                busy == Busy.SENDING -> stringResource(R.string.auth_sending)
                                cooldown > 0 -> stringResource(R.string.auth_resend_in, cooldown)
                                sent != null -> stringResource(R.string.auth_resend)
                                else -> stringResource(R.string.auth_send_code)
                            },
                        )
                    }
                },
            )
            YoyoTextField(
                code,
                {
                    code = AuthForm.cleanCode(it)
                    vm.clearError()
                },
                stringResource(R.string.auth_code),
                supporting = fieldMessage(codeError)
                    ?: sent?.let { stringResource(R.string.auth_code_sent, it.email) }
                    ?: stringResource(R.string.auth_code_hint),
                isError = codeError != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            )
            if (error != null) Text(errorMessage(error!!), style = YoyoTheme.type.body, color = YoyoTheme.colors.danger)
            Spacer(Modifier.height(YoyoTheme.spacing.s))
            YoyoButton(
                stringResource(R.string.auth_login),
                login,
                Modifier.fillMaxWidth(),
                enabled = sent != null && busy == Busy.NONE,
                loading = busy == Busy.SIGNING_IN,
            )
            Text(stringResource(R.string.auth_new_account_note), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }
}

/** 账号 section at the top of the settings page: who is signed in, 退出登录 and 注销账号 (with confirmation). */
@Composable
fun AccountSection(vm: AccountViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val user = (state as? AuthState.SignedIn)?.user ?: return
    val snackbar = LocalSnackbar.current
    val appScope = LocalAppScope.current
    var confirmDelete by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<AuthResult.Failed?>(null) }
    val deleted = stringResource(R.string.acc_deleted)
    val failureText = failure?.let { errorMessage(it) }
    val idle = busy == Busy.NONE
    YoyoSectionHeader(stringResource(R.string.acc_section))
    YoyoRowStack {
        YoyoGlassRow {
            YoyoListRow(user.name.ifBlank { user.email }, subtitle = stringResource(R.string.acc_signed_in_as, user.email))
        }
        YoyoGlassRow {
            YoyoListRow(stringResource(R.string.acc_logout), subtitle = stringResource(R.string.acc_logout_desc), onClick = { vm.logout() })
        }
        YoyoGlassRow {
            YoyoListRow(
                stringResource(R.string.acc_delete),
                subtitle = failureText ?: stringResource(R.string.acc_delete_desc),
                onClick = { if (idle) confirmDelete = true },
            )
        }
    }
    if (confirmDelete) {
        YoyoDialog(
            title = stringResource(R.string.acc_delete_title),
            onDismiss = { if (idle) confirmDelete = false },
            confirmText = stringResource(R.string.acc_delete_confirm),
            onConfirm = {
                failure = null
                vm.deleteAccount { result ->
                    confirmDelete = false
                    if (result == AuthResult.Ok) appScope.launch { snackbar.showSnackbar(deleted) } else failure = result as? AuthResult.Failed
                }
            },
            dismissText = stringResource(R.string.acc_cancel),
            danger = true,
            confirmEnabled = idle,
        ) {
            Text(stringResource(R.string.acc_delete_body, user.email), style = YoyoTheme.type.body, color = YoyoTheme.colors.textSecondary)
        }
    }
}

private const val FORM_MAX_WIDTH = 480
