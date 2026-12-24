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
    fun emailIsNormalized() = assertEquals("leo@163.com", AuthForm.normalize("  Leo@163.COM "))

    @Test
    fun codeIsEightDigits() {
        assertEquals(FieldError.CODE_EMPTY, AuthForm.code(""))
        assertEquals(FieldError.CODE_INVALID, AuthForm.code("1234567"))
        assertEquals(FieldError.CODE_INVALID, AuthForm.code("1234567a"))
        assertNull(AuthForm.code("01234567"))
    }

    @Test
    fun typedCodeKeepsDigitsOnly() {
        assertEquals("12345678", AuthForm.cleanCode("1234 5678 9"))
        assertEquals("0123", AuthForm.cleanCode("验证码：0123"))
    }

    @Test
    fun codeLoginChecksBothFields() {
        assertTrue(AuthForm.codeLogin("a@b.com", "12345678").ok)
        assertEquals(FormErrors(FieldError.EMAIL_INVALID, FieldError.CODE_EMPTY), AuthForm.codeLogin("bad", ""))
    }

    @Test
    fun newPasswords() {
        assertEquals(FieldError.PASSWORD_EMPTY, AuthForm.newPassword(""))
        assertEquals(FieldError.PASSWORD_SHORT, AuthForm.newPassword("1234567"))
        assertNull(AuthForm.newPassword("12345678"))
        assertNull(AuthForm.newPassword("a".repeat(71)))
        assertEquals(FieldError.PASSWORD_LONG, AuthForm.newPassword("a".repeat(72)))
        // 3 bytes each in UTF-8.
        assertEquals(FieldError.PASSWORD_LONG, AuthForm.newPassword("密".repeat(24)))
    }

    @Test
    fun passwordLoginOnlyNeedsSomePassword() {
        assertTrue(AuthForm.passwordLogin("a@b.com", "short").ok)
        assertEquals(FormErrors(password = FieldError.PASSWORD_EMPTY), AuthForm.passwordLogin("a@b.com", ""))
    }

    @Test
    fun settingAPasswordNeedsItTwice() {
        assertTrue(AuthForm.setPassword("a@b.com", "12345678", "secret123", "secret123").ok)
        assertEquals(
            FormErrors(passwordAgain = FieldError.PASSWORD_MISMATCH),
            AuthForm.setPassword("a@b.com", "12345678", "secret123", "secret124"),
        )
    }
}
