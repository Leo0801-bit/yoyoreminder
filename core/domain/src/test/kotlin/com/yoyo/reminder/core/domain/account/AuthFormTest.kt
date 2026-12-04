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
    fun loginChecksBothFields() {
        assertTrue(AuthForm.login("a@b.com", "12345678").ok)
        assertEquals(FormErrors(FieldError.EMAIL_INVALID, FieldError.CODE_EMPTY), AuthForm.login("bad", ""))
    }
}
