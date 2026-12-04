package com.yoyo.reminder.core.domain.account

/** A problem with one field of the email-code login form, shown under that field before anything is sent. */
enum class FieldError { EMAIL_EMPTY, EMAIL_INVALID, CODE_EMPTY, CODE_INVALID }

/** The fields of the form with a problem; empty when the form may be sent. */
data class FormErrors(val email: FieldError? = null, val code: FieldError? = null) {
    val ok: Boolean get() = email == null && code == null
}

/**
 * Local checks of the email-code login (PocketBase OTP): a valid email to send the code to, and the code from the
 * email — [CODE_LENGTH] digits, PocketBase's default OTP length.
 */
object AuthForm {
    const val CODE_LENGTH = 8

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

    fun login(email: String, code: String) = FormErrors(email = email(email), code = code(code))
}
