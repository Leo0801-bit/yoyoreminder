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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.yoyo.reminder.core.domain.account.FormErrors
import com.yoyo.reminder.core.ui.component.ButtonVariant
import com.yoyo.reminder.core.ui.component.LocalAppScope
import com.yoyo.reminder.core.ui.component.LocalSnackbar
import com.yoyo.reminder.core.ui.component.YoyoButton
import com.yoyo.reminder.core.ui.component.YoyoDialog
import com.yoyo.reminder.core.ui.component.YoyoGlassRow
import com.yoyo.reminder.core.ui.component.YoyoListRow
import com.yoyo.reminder.core.ui.component.YoyoRowStack
import com.yoyo.reminder.core.ui.component.YoyoSectionHeader
import com.yoyo.reminder.core.ui.component.YoyoTextField
import com.yoyo.reminder.core.ui.nav.LocalNavigator
import com.yoyo.reminder.core.ui.nav.Routes
import com.yoyo.reminder.core.ui.theme.YoyoTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Login, register, logout and account deletion. Where the app goes afterwards is decided by the shell, which follows
 * [AuthRepository.state]: signed in → home, signed out → login.
 */
@HiltViewModel
class AccountViewModel @Inject constructor(private val auth: AuthRepository) : ViewModel() {
    val state: StateFlow<AuthState> = auth.state

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _error = MutableStateFlow<AuthResult.Failed?>(null)
    val error: StateFlow<AuthResult.Failed?> = _error.asStateFlow()

    fun clearError() {
        _error.value = null
    }

    fun login(email: String, password: String) = run { auth.login(email, password) }

    fun register(email: String, password: String, confirm: String, name: String) = run { auth.register(email, password, confirm, name) }

    fun logout() = viewModelScope.launch { auth.logout() }

    fun deleteAccount(onDone: (AuthResult) -> Unit) = run { auth.deleteAccount().also(onDone) }

    private fun run(block: suspend () -> AuthResult) {
        if (_busy.value) return
        _busy.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                _error.value = block() as? AuthResult.Failed
            } finally {
                _busy.value = false
            }
        }
    }
}

@Composable
private fun fieldMessage(e: FieldError?): String? = e?.let {
    stringResource(
        when (it) {
            FieldError.EMAIL_EMPTY -> R.string.auth_err_email_empty
            FieldError.EMAIL_INVALID -> R.string.auth_err_email_invalid
            FieldError.PASSWORD_EMPTY -> R.string.auth_err_password_empty
            FieldError.PASSWORD_SHORT -> R.string.auth_err_password_short
            FieldError.PASSWORD_LONG -> R.string.auth_err_password_long
            FieldError.CONFIRM_MISMATCH -> R.string.auth_err_confirm
            FieldError.NAME_LONG -> R.string.auth_err_name_long
        },
    )
}

@Composable
private fun errorMessage(f: AuthResult.Failed): String {
    val res = when (f.error) {
        AuthError.NETWORK -> R.string.auth_err_network
        AuthError.INVALID_CREDENTIALS -> R.string.auth_err_credentials
        AuthError.EMAIL_TAKEN -> R.string.auth_err_email_taken
        AuthError.EMAIL_INVALID -> R.string.auth_err_email_rejected
        AuthError.PASSWORD_INVALID -> R.string.auth_err_password_rejected
        AuthError.CONFIRM_MISMATCH -> R.string.auth_err_confirm
        AuthError.NAME_INVALID -> R.string.auth_err_name_rejected
        AuthError.TOO_MANY_REQUESTS -> R.string.auth_err_too_many
        AuthError.FORBIDDEN -> R.string.auth_err_forbidden
        AuthError.SESSION_EXPIRED -> R.string.auth_err_session
        AuthError.SERVER -> R.string.auth_err_server
        AuthError.UNKNOWN -> R.string.auth_err_unknown
    }
    return stringResource(res)
}

/** Page frame of the two account pages: title, subtitle, a scrolling column that stays above the keyboard. */
@Composable
private fun AuthPage(title: String, subtitle: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = YoyoTheme.spacing.l),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = FORM_MAX_WIDTH.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(YoyoTheme.spacing.s)) {
            Spacer(Modifier.height(YoyoTheme.spacing.xxl * 2))
            Text(title, style = YoyoTheme.type.title, color = YoyoTheme.colors.textPrimary)
            Text(subtitle, style = YoyoTheme.type.body, color = YoyoTheme.colors.textSecondary)
            Spacer(Modifier.height(YoyoTheme.spacing.m))
            content()
            Spacer(Modifier.height(YoyoTheme.spacing.xxl))
        }
    }
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String, error: String?, supporting: String? = null, last: Boolean) {
    var visible by rememberSaveable { mutableStateOf(false) }
    YoyoTextField(
        value, onChange, label,
        supporting = error ?: supporting,
        isError = error != null,
        password = !visible,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        trailing = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = stringResource(if (visible) R.string.auth_hide_password else R.string.auth_show_password),
                )
            }
        },
    )
}

@Composable
private fun ServerError(error: AuthResult.Failed?) {
    if (error != null) Text(errorMessage(error), style = YoyoTheme.type.body, color = YoyoTheme.colors.danger)
}

/** 登录页: the start page without a session. Back leaves the app (there is nothing behind it). */
@Composable
fun LoginScreen(vm: AccountViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val nav = LocalNavigator.current
    val focus = LocalFocusManager.current
    BackHandler { (context as? Activity)?.finish() }
    val state by vm.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    // Field errors appear once the user has tried to log in, then follow the typing.
    var tried by rememberSaveable { mutableStateOf(false) }
    val errors = if (tried) AuthForm.login(email, password) else FormErrors()
    val submit = {
        tried = true
        if (AuthForm.login(email, password).ok) {
            focus.clearFocus()
            vm.login(email, password)
        }
    }
    AuthPage(stringResource(R.string.auth_login_title), stringResource(R.string.auth_login_sub)) {
        if ((state as? AuthState.SignedOut)?.expired == true && error == null) {
            Text(stringResource(R.string.auth_expired), style = YoyoTheme.type.body, color = YoyoTheme.colors.danger)
        }
        YoyoTextField(
            email, { email = it; vm.clearError() }, stringResource(R.string.auth_email),
            supporting = fieldMessage(errors.email), isError = errors.email != null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        )
        PasswordField(password, { password = it; vm.clearError() }, stringResource(R.string.auth_password), fieldMessage(errors.password), last = true)
        ServerError(error)
        Spacer(Modifier.height(YoyoTheme.spacing.s))
        YoyoButton(stringResource(R.string.auth_login), submit, Modifier.fillMaxWidth(), enabled = !busy, loading = busy)
        YoyoButton(stringResource(R.string.auth_to_register), { vm.clearError(); nav.open(Routes.REGISTER) }, Modifier.fillMaxWidth(), variant = ButtonVariant.TEXT, enabled = !busy)
    }
}

/** 注册页: after the account is created the app signs in with it and the shell opens the home page. */
@Composable
fun RegisterScreen(vm: AccountViewModel = hiltViewModel()) {
    val nav = LocalNavigator.current
    val focus = LocalFocusManager.current
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf("") }
    var tried by rememberSaveable { mutableStateOf(false) }
    val errors = if (tried) AuthForm.register(email, password, confirm, name) else FormErrors()
    val edit: (String, (String) -> Unit) -> Unit = { v, set -> set(v); vm.clearError() }
    val submit = {
        tried = true
        if (AuthForm.register(email, password, confirm, name).ok) {
            focus.clearFocus()
            vm.register(email, password, confirm, name)
        }
    }
    AuthPage(stringResource(R.string.auth_register_title), stringResource(R.string.auth_register_sub)) {
        YoyoTextField(
            name, { edit(it) { v -> name = v } }, stringResource(R.string.auth_name),
            supporting = fieldMessage(errors.name), isError = errors.name != null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
        YoyoTextField(
            email, { edit(it) { v -> email = v } }, stringResource(R.string.auth_email),
            supporting = fieldMessage(errors.email), isError = errors.email != null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        )
        PasswordField(
            password, { edit(it) { v -> password = v } }, stringResource(R.string.auth_password),
            fieldMessage(errors.password), supporting = stringResource(R.string.auth_password_hint), last = false,
        )
        PasswordField(confirm, { edit(it) { v -> confirm = v } }, stringResource(R.string.auth_confirm), fieldMessage(errors.confirm), last = true)
        ServerError(error)
        Spacer(Modifier.height(YoyoTheme.spacing.s))
        YoyoButton(stringResource(R.string.auth_register), submit, Modifier.fillMaxWidth(), enabled = !busy, loading = busy)
        YoyoButton(stringResource(R.string.auth_to_login), { nav.back() }, Modifier.fillMaxWidth(), variant = ButtonVariant.TEXT, enabled = !busy)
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
                onClick = { if (!busy) confirmDelete = true },
            )
        }
    }
    if (confirmDelete) {
        YoyoDialog(
            title = stringResource(R.string.acc_delete_title),
            onDismiss = { if (!busy) confirmDelete = false },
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
            confirmEnabled = !busy,
        ) {
            Text(stringResource(R.string.acc_delete_body, user.email), style = YoyoTheme.type.body, color = YoyoTheme.colors.textSecondary)
        }
    }
}

private const val FORM_MAX_WIDTH = 480
