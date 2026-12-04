package com.yoyo.reminder.core.domain.account

/** A problem with one field of the login / register form, shown under that field before anything is sent. */
enum class FieldError { EMAIL_EMPTY, EMAIL_INVALID, PASSWORD_EMPTY, PASSWORD_SHORT, PASSWORD_LONG, CONFIRM_MISMATCH, NAME_LONG }

/** The fields of the form with a problem; empty when the form may be sent. */
data class FormErrors(
    val email: FieldError? = null,
    val password: FieldError? = null,
    val confirm: FieldError? = null,
    val name: FieldError? = null,
) {
    val ok: Boolean get() = email == null && password == null && confirm == null && name == null
}

/**
 * Local checks of the account forms, the same limits as the PocketBase users collection: a valid email, a password
 * of 8 to 72 characters (bcrypt's limit), a display name of at most 100 characters.
 */
object AuthForm {
    const val PASSWORD_MIN = 8
    const val PASSWORD_MAX = 72
    const val NAME_MAX = 100

    // local@domain.tld: no spaces, one "@", a dot in the domain, a TLD of at least two letters.
    private val EMAIL = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}$")

    fun email(value: String): FieldError? = when {
        value.isBlank() -> FieldError.EMAIL_EMPTY
        !EMAIL.matches(value.trim()) -> FieldError.EMAIL_INVALID
        else -> null
    }

    fun password(value: String): FieldError? = when {
        value.isEmpty() -> FieldError.PASSWORD_EMPTY
        value.length < PASSWORD_MIN -> FieldError.PASSWORD_SHORT
        value.length > PASSWORD_MAX -> FieldError.PASSWORD_LONG
        else -> null
    }

    /** Login only needs something in both fields: the server says whether they match an account. */
    fun login(email: String, password: String) = FormErrors(
        email = email(email),
        password = if (password.isEmpty()) FieldError.PASSWORD_EMPTY else null,
    )

    fun register(email: String, password: String, confirm: String, name: String) = FormErrors(
        email = email(email),
        password = password(password),
        confirm = if (confirm != password) FieldError.CONFIRM_MISMATCH else null,
        name = if (name.trim().length > NAME_MAX) FieldError.NAME_LONG else null,
    )
}
