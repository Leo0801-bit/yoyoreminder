package com.yoyo.reminder.core.domain.account

/** A problem with one field of the login and registration forms, shown under that field before anything is sent. */
enum class FieldError {
    EMAIL_EMPTY,
    EMAIL_INVALID,
    CODE_EMPTY,
    CODE_INVALID,
    PASSWORD_EMPTY,
    PASSWORD_SHORT,
    PASSWORD_LONG,
    PASSWORD_MISMATCH,
}

/** The fields of the form with a problem; empty when the form may be sent. */
data class FormErrors(
    val email: FieldError? = null,
    val code: FieldError? = null,
    val password: FieldError? = null,
    val passwordAgain: FieldError? = null,
) {
    val ok: Boolean get() = email == null && code == null && password == null && passwordAgain == null
}

/**
 * Local checks of the account forms (PocketBase): a valid email, the code from the email — [CODE_LENGTH] digits,
 * PocketBase's default OTP length — and the password chosen at registration.
 */
object AuthForm {
    const val CODE_LENGTH = 8

    const val PASSWORD_MIN = 8

    /** In UTF-8 bytes: the server's bcrypt takes no more. */
    private const val PASSWORD_MAX_BYTES = 71

    /** Seconds before another code may be requested (guards against repeated taps and mail flooding). */
    const val RESEND_SECONDS = 60

    // local@domain.tld: no spaces, one "@", a dot in the domain, a TLD of at least two letters.
    private val EMAIL = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}$")

    /** The email as sent to the server: trimmed and lower-case, so one address is always one account. */
    fun normalize(email: String): String = email.trim().lowercase()

    fun email(value: String): FieldError? = when {
        value.isBlank() -> FieldError.EMAIL_EMPTY
        !EMAIL.matches(value.trim()) -> FieldError.EMAIL_INVALID
        else -> null
    }

    fun code(value: String): FieldError? = when {
        value.isEmpty() -> FieldError.CODE_EMPTY
        value.length != CODE_LENGTH || !value.all(Char::isDigit) -> FieldError.CODE_INVALID
        else -> null
    }

    /** What the code field accepts while typing: digits only, at most [CODE_LENGTH] (pasted text is cleaned up). */
    fun cleanCode(typed: String): String = typed.filter(Char::isDigit).take(CODE_LENGTH)

    /** A password being chosen; it is used exactly as typed. */
    fun newPassword(value: String): FieldError? = when {
        value.isEmpty() -> FieldError.PASSWORD_EMPTY
        value.length < PASSWORD_MIN -> FieldError.PASSWORD_SHORT
        value.toByteArray().size > PASSWORD_MAX_BYTES -> FieldError.PASSWORD_LONG
        else -> null
    }

    /** Signing in with a code. */
    fun codeLogin(email: String, code: String) = FormErrors(email = email(email), code = code(code))

    /** Signing in with a password: only the server knows whether it is right. */
    fun passwordLogin(email: String, password: String) =
        FormErrors(email = email(email), password = if (password.isEmpty()) FieldError.PASSWORD_EMPTY else null)

    /** Registering, or choosing a new password after forgetting it. */
    fun setPassword(email: String, code: String, password: String, again: String) = FormErrors(
        email = email(email),
        code = code(code),
        password = newPassword(password),
        passwordAgain = if (again != password) FieldError.PASSWORD_MISMATCH else null,
    )
}
