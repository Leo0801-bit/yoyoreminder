package com.yoyo.reminder.feature.settings

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.yoyo.reminder.core.data.auth.CodePurpose
import com.yoyo.reminder.core.domain.account.AuthForm
import com.yoyo.reminder.core.domain.account.FieldError
import com.yoyo.reminder.core.domain.account.FormErrors
import com.yoyo.reminder.core.ui.component.LocalAppScope
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoGlassRow
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoRowStack
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoSegmented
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

/** A code was emailed to [email] for [purpose]; [otpId] signs in with it. */
data class SentCode(val email: String, val otpId: String, val purpose: CodePurpose)

/** The forms of the login page. 登录 is [PASSWORD] or [CODE]; [RESET] (forgotten password) is reached from there. */
enum class AuthMode(val purpose: CodePurpose, val usesCode: Boolean, val setsPassword: Boolean) {
    PASSWORD(CodePurpose.LOGIN, usesCode = false, setsPassword = false),
    CODE(CodePurpose.LOGIN, usesCode = true, setsPassword = false),
    REGISTER(CodePurpose.REGISTER, usesCode = true, setsPassword = true),
    RESET(CodePurpose.LOGIN, usesCode = true, setsPassword = true),
}

/**
 * Registration, sign-in by password or code, logout and account deletion. Where the app goes afterwards is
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

    /**
     * Another form: a code asked for to log in may never have been mailed (the email has no account), so it does not
     * carry over to registering, nor does the wait for the next one.
     */
    fun modeChanged(mode: AuthMode) {
        clearError()
        if (_sent.value != null && _sent.value?.purpose != mode.purpose) {
            _sent.value = null
            timer?.cancel()
            _cooldown.value = 0
        }
    }

    fun sendCode(email: String, purpose: CodePurpose) {
        if (_cooldown.value > 0) return
        val mail = AuthForm.normalize(email)
        run(Busy.SENDING) {
            auth.requestCode(mail, purpose).also {
                if (it is AuthResult.CodeSent) {
                    _sent.value = SentCode(mail, it.otpId, purpose)
                    startCooldown()
                }
            }
        }
    }

    /** With the emailed code; [newPassword] is also set as the account's password. */
    fun loginWithCode(code: String, newPassword: String? = null) {
        val sent = _sent.value ?: return
        run(Busy.SIGNING_IN) { auth.loginWithCode(sent.otpId, code, newPassword) }
    }

    fun loginWithPassword(email: String, password: String) =
        run(Busy.SIGNING_IN) { auth.loginWithPassword(AuthForm.normalize(email), password) }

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
            FieldError.PASSWORD_EMPTY -> R.string.auth_err_password_empty
            FieldError.PASSWORD_SHORT -> R.string.auth_err_password_short
            FieldError.PASSWORD_LONG -> R.string.auth_err_password_long
            FieldError.PASSWORD_MISMATCH -> R.string.auth_err_password_mismatch
        },
    )
}

@Composable
private fun errorMessage(f: AuthResult.Failed): String {
    val res = when (f.error) {
        AuthError.NETWORK -> R.string.auth_err_network
        AuthError.INVALID_CODE -> R.string.auth_err_code_wrong
        AuthError.INVALID_CREDENTIALS -> R.string.auth_err_credentials
        AuthError.PASSWORD_REJECTED -> R.string.auth_err_password_rejected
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
 * 登录页 with two tabs. 登录: email + password, or an emailed code, or a new password by code (忘记密码). 注册: email →
 * 发送验证码 (then a 60 s countdown) → the 8-digit code → a password, typed twice. Back returns from the code and
 * forgotten-password forms, otherwise it leaves the app (there is nothing behind it).
 */
@Composable
fun LoginScreen(vm: AccountViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val state by vm.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val sent by vm.sent.collectAsStateWithLifecycle()
    val cooldown by vm.cooldown.collectAsStateWithLifecycle()
    var mode by rememberSaveable { mutableStateOf(AuthMode.PASSWORD) }
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    // Not saveable: a password must not end up in the saved instance state.
    var password by remember { mutableStateOf("") }
    var passwordAgain by remember { mutableStateOf("") }
    // Field errors appear once the user has tried to send / submit, then follow the typing.
    var triedSend by rememberSaveable { mutableStateOf(false) }
    var triedSubmit by rememberSaveable { mutableStateOf(false) }
    val check = when (mode) {
        AuthMode.PASSWORD -> AuthForm.passwordLogin(email, password)
        AuthMode.CODE -> AuthForm.codeLogin(email, code)
        AuthMode.REGISTER, AuthMode.RESET -> AuthForm.setPassword(email, code, password, passwordAgain)
    }
    val shown = if (triedSubmit) check else FormErrors(email = if (triedSend) check.email else null)

    val switchTo = { to: AuthMode ->
        if (to != mode && busy == Busy.NONE) {
            // The email stays; the rest belongs to the form being left.
            mode = to
            code = ""
            password = ""
            passwordAgain = ""
            triedSend = false
            triedSubmit = false
            vm.modeChanged(to)
        }
    }
    val submit = {
        triedSubmit = true
        if (check.ok && (!mode.usesCode || sent != null)) {
            focus.clearFocus()
            when (mode) {
                AuthMode.PASSWORD -> vm.loginWithPassword(email, password)
                AuthMode.CODE -> vm.loginWithCode(code)
                AuthMode.REGISTER, AuthMode.RESET -> vm.loginWithCode(code, password)
            }
        }
    }
    BackHandler {
        if (mode == AuthMode.CODE || mode == AuthMode.RESET) switchTo(AuthMode.PASSWORD) else (context as? Activity)?.finish()
    }
    // The whole code typed (or pasted) and nothing else to fill in: log in straight away.
    LaunchedEffect(code, sent, mode) {
        if (mode == AuthMode.CODE && sent != null && code.length == AuthForm.CODE_LENGTH && busy == Busy.NONE && error == null) submit()
    }

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = FORM_MAX_WIDTH.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
            Spacer(Modifier.height(YoyoTheme.spacing.xxl * 2))
            Text(
                stringResource(if (mode == AuthMode.RESET) R.string.auth_reset_title else R.string.auth_title),
                style = YoyoTheme.type.title,
                color = YoyoTheme.colors.textPrimary,
            )
            Text(stringResource(R.string.auth_sub), style = YoyoTheme.type.body, color = YoyoTheme.colors.textSecondary)
            Spacer(Modifier.height(YoyoTheme.spacing.m))
            if (mode != AuthMode.RESET) {
                YoyoSegmented(
                    listOf(false to stringResource(R.string.auth_tab_login), true to stringResource(R.string.auth_tab_register)),
                    selected = mode == AuthMode.REGISTER,
                    onSelect = { register ->
                        if (register != (mode == AuthMode.REGISTER)) switchTo(if (register) AuthMode.REGISTER else AuthMode.PASSWORD)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(YoyoTheme.spacing.s))
            }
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
                supporting = fieldMessage(shown.email),
                isError = shown.email != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                trailing = if (!mode.usesCode) {
                    null
                } else {
                    {
                        SendCodeButton(busy, cooldown, resend = sent != null) {
                            triedSend = true
                            if (check.email == null) vm.sendCode(email, mode.purpose)
                        }
                    }
                },
            )
            if (mode.usesCode) {
                YoyoTextField(
                    code,
                    {
                        code = AuthForm.cleanCode(it)
                        vm.clearError()
                    },
                    stringResource(R.string.auth_code),
                    supporting = fieldMessage(shown.code) ?: codeHint(sent),
                    isError = shown.code != null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = if (mode.setsPassword) ImeAction.Next else ImeAction.Done,
                    ),
                )
            }
            if (mode != AuthMode.CODE) {
                PasswordFields(
                    password,
                    {
                        password = it
                        vm.clearError()
                    },
                    passwordAgain,
                    { passwordAgain = it },
                    mode,
                    shown,
                )
            }
            if (error != null) Text(errorMessage(error!!), style = YoyoTheme.type.body, color = YoyoTheme.colors.danger)
            Spacer(Modifier.height(YoyoTheme.spacing.s))
            YoyoButton(
                stringResource(
                    when (mode) {
                        AuthMode.PASSWORD, AuthMode.CODE -> R.string.auth_login
                        AuthMode.REGISTER -> R.string.auth_register
                        AuthMode.RESET -> R.string.auth_reset_submit
                    },
                ),
                submit,
                Modifier.fillMaxWidth(),
                enabled = (!mode.usesCode || sent != null) && busy == Busy.NONE,
                loading = busy == Busy.SIGNING_IN,
            )
            ModeLinks(mode, switchTo)
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }
}

/** What to expect after asking for a code. When logging in, the server does not tell whether the email has an account. */
@Composable
private fun codeHint(sent: SentCode?): String = when (sent?.purpose) {
    null -> stringResource(R.string.auth_code_hint)
    CodePurpose.REGISTER -> stringResource(R.string.auth_code_sent, sent.email)
    CodePurpose.LOGIN -> stringResource(R.string.auth_code_sent_if_registered, sent.email)
}

@Composable
private fun SendCodeButton(busy: Busy, cooldown: Int, resend: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = cooldown == 0 && busy == Busy.NONE) {
        Text(
            when {
                busy == Busy.SENDING -> stringResource(R.string.auth_sending)
                cooldown > 0 -> stringResource(R.string.auth_resend_in, cooldown)
                resend -> stringResource(R.string.auth_resend)
                else -> stringResource(R.string.auth_send_code)
            },
        )
    }
}

/** The password, and when one is being chosen the same again. The eye shows or hides both. */
@Composable
private fun PasswordFields(
    password: String,
    onPassword: (String) -> Unit,
    again: String,
    onAgain: (String) -> Unit,
    mode: AuthMode,
    errors: FormErrors,
) {
    var visible by remember(mode) { mutableStateOf(false) }
    YoyoTextField(
        password,
        onPassword,
        stringResource(if (mode == AuthMode.RESET) R.string.auth_password_new else R.string.auth_password),
        supporting = fieldMessage(errors.password) ?: if (mode.setsPassword) stringResource(R.string.auth_password_hint) else null,
        isError = errors.password != null,
        password = !visible,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = if (mode.setsPassword) ImeAction.Next else ImeAction.Done,
        ),
        trailing = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = stringResource(if (visible) R.string.auth_password_hide else R.string.auth_password_show),
                )
            }
        },
    )
    if (mode.setsPassword) {
        YoyoTextField(
            again,
            onAgain,
            stringResource(R.string.auth_password_again),
            supporting = fieldMessage(errors.passwordAgain),
            isError = errors.passwordAgain != null,
            password = !visible,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        )
    }
}

/** Under the button: the other ways to log in, or what registering an email that already has an account does. */
@Composable
private fun ModeLinks(mode: AuthMode, switchTo: (AuthMode) -> Unit) {
    if (mode == AuthMode.REGISTER) {
        Text(stringResource(R.string.auth_register_note), style = YoyoTheme.type.caption, color = YoyoTheme.colors.textSecondary)
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        when (mode) {
            AuthMode.PASSWORD -> {
                TextButton(onClick = { switchTo(AuthMode.CODE) }) { Text(stringResource(R.string.auth_use_code)) }
                TextButton(onClick = { switchTo(AuthMode.RESET) }) { Text(stringResource(R.string.auth_forgot)) }
            }
            else -> TextButton(onClick = { switchTo(AuthMode.PASSWORD) }) { Text(stringResource(R.string.auth_use_password)) }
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
