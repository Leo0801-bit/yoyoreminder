package com.yoyo.reminder.core.domain.account

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AuthFormTest {
    @Test
    fun emails() {
        assertNull(AuthForm.email("name@example.com"))
        assertNull(AuthForm.email(" a.b+c@mail.example.cn "))
        assertEquals(FieldError.EMAIL_EMPTY, AuthForm.email("  "))
        listOf("name", "name@", "@example.com", "name@example", "na me@example.com", "a@b.c").forEach {
            assertEquals(FieldError.EMAIL_INVALID, AuthForm.email(it), it)
        }
    }

    @Test
    fun passwordNeedsEightCharacters() {
        assertEquals(FieldError.PASSWORD_EMPTY, AuthForm.password(""))
        assertEquals(FieldError.PASSWORD_SHORT, AuthForm.password("1234567"))
        assertNull(AuthForm.password("12345678"))
        assertEquals(FieldError.PASSWORD_LONG, AuthForm.password("x".repeat(73)))
    }

    @Test
    fun registerChecksEveryField() {
        assertTrue(AuthForm.register("a@b.com", "password1", "password1", "").ok)
        val e = AuthForm.register("bad", "short", "other", "n".repeat(101))
        assertEquals(FormErrors(FieldError.EMAIL_INVALID, FieldError.PASSWORD_SHORT, FieldError.CONFIRM_MISMATCH, FieldError.NAME_LONG), e)
    }

    @Test
    fun loginOnlyNeedsAPassword() {
        // A short password may still be an old account's: the server decides.
        assertTrue(AuthForm.login("a@b.com", "x").ok)
        assertEquals(FieldError.PASSWORD_EMPTY, AuthForm.login("a@b.com", "").password)
    }
}
