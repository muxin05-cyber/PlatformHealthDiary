package com.example.healthdiary.feature.auth.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Политика регистрации.
 *
 * Главное правило: без живой связи с сервером аккаунт не создаётся —
 * ни на сервере, ни локально. Пока офлайн-регистрация была разрешена,
 * приложение создавало локальный аккаунт, не зная, что на этот логин
 * на сервере уже есть аккаунт, и конфликт всплывал позже (или не
 * всплывал вовсе).
 */
class RegistrationPolicyTest {

    @Test
    fun `без сети регистрация запрещена`() {

        assertEquals(
            RegistrationDecision.RequiresNetwork,
            RegistrationPolicy.decide(isOnline = false)
        )

        assertEquals(
            RegistrationDecision.RequiresNetwork,
            RegistrationPolicy.decide(
                isOnline = false,
                serverAvailable = true
            )
        )
    }

    @Test
    fun `сеть есть, но сервер не ответил - тоже запрещена`() {

        assertEquals(
            RegistrationDecision.RequiresNetwork,
            RegistrationPolicy.decide(
                isOnline = true,
                serverAvailable = false
            )
        )
    }

    @Test
    fun `нет ни сети, ни сервера - запрещена`() {

        assertEquals(
            RegistrationDecision.RequiresNetwork,
            RegistrationPolicy.decide(
                isOnline = false,
                serverAvailable = false
            )
        )
    }

    @Test
    fun `сеть и живой сервер - регистрация разрешена`() {

        assertEquals(
            RegistrationDecision.Allowed,
            RegistrationPolicy.decide(isOnline = true)
        )

        assertEquals(
            RegistrationDecision.Allowed,
            RegistrationPolicy.decide(
                isOnline = true,
                serverAvailable = true
            )
        )
    }

    @Test
    fun `текст отказа говорит про интернет и повтор`() {

        val message = RegistrationPolicy.OFFLINE_MESSAGE

        assertTrue(message.contains("только при подключении к интернету"))
        assertTrue(message.contains("Проверьте сеть"))
        assertTrue(message.contains("попробуйте снова"))

        /* Офлайн-сценарий не должен обещать «создадим аккаунт позже». */
        assertTrue(!message.contains("позже"))
        assertTrue(!message.contains("офлайн"))
    }
}
