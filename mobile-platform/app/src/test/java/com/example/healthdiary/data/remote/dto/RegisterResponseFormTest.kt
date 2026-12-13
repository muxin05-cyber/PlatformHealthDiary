package com.example.healthdiary.data.remote.dto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Разбор ответа `POST api/auth/register`.
 *
 * Сервер (commit 27b8136) отвечает одной из двух форм: `{"message":…}`
 * для нового и уже занятого адреса (без токена) и полный `AuthResponseDto`
 * для resume того же клиентского id (с токеном).
 */
class RegisterResponseFormTest {

    private val fallback = "Готово. Войдите под созданной учётной записью."

    @Test
    fun `message-ответ распознаётся как Message`() {

        val form = RegisterResponseDto(message = "Готово. Войдите.")
            .toForm(fallback)

        assertTrue(form is RegisterResponseForm.Message)
        assertEquals(
            "Готово. Войдите.",
            (form as RegisterResponseForm.Message).message
        )
    }

    @Test
    fun `полный ответ с токеном распознаётся как WithToken`() {

        val form = RegisterResponseDto(
            accountId = "id-1",
            email = "a@b.c",
            displayName = "Имя",
            token = "tok"
        ).toForm(fallback)

        assertTrue(form is RegisterResponseForm.WithToken)

        val response = (form as RegisterResponseForm.WithToken).response

        assertEquals("id-1", response.accountId)
        assertEquals("a@b.c", response.email)
        assertEquals("Имя", response.displayName)
        assertEquals("tok", response.token)
    }

    @Test
    fun `пустой ответ подменяется fallback-текстом`() {

        val form = RegisterResponseDto().toForm(fallback)

        assertTrue(form is RegisterResponseForm.Message)
        assertEquals(fallback, (form as RegisterResponseForm.Message).message)
    }

    @Test
    fun `message из пробелов подменяется fallback-текстом`() {

        val form = RegisterResponseDto(message = "   ").toForm(fallback)

        assertTrue(form is RegisterResponseForm.Message)
        assertEquals(fallback, (form as RegisterResponseForm.Message).message)
    }

    @Test
    fun `пустой токен при наличии message - это Message, а не WithToken`() {

        val form = RegisterResponseDto(message = "Готово.", token = "").toForm(fallback)

        assertTrue(form is RegisterResponseForm.Message)
        assertEquals(
            "Готово.",
            (form as RegisterResponseForm.Message).message
        )
    }
}
