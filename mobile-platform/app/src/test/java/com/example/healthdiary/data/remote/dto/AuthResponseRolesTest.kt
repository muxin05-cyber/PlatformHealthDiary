package com.example.healthdiary.data.remote.dto

import com.example.healthdiary.feature.auth.domain.AccountRoles
import com.example.healthdiary.feature.auth.domain.SignInPolicy
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Поле `roles` в ответе входа: имя поля и поведение при его отсутствии.
 *
 * Ответ разбирает Gson с настройками по умолчанию (`RetrofitClient`), поэтому
 * проверяется именно то, что придёт по сети: `roles` — массив кодов ролей, и
 * аккаунт специалиста после его разбора не блокируется.
 */
class AuthResponseRolesTest {

    private val gson = Gson()

    @Test
    fun `вход врача - роли читаются и не мешают пациентскому интерфейсу`() {

        val json = """
            {"accountId":"5f0c4a1e-0000-0000-0000-000000000001",
             "email":"constructor.doctor@healthdiary.local",
             "displayName":"Ирина Волкова",
             "token":"server-token",
             "roles":["clinician","patient"]}
        """.trimIndent()

        val response = gson.fromJson(json, AuthResponseDto::class.java)

        assertEquals("5f0c4a1e-0000-0000-0000-000000000001", response.accountId)
        assertEquals("server-token", response.token)

        val roles = AccountRoles.parse(response.roles)

        assertTrue("клиницист распознан", roles.isSpecialist)
        assertTrue("пациентская роль сохранена", roles.isPatient)
        assertTrue(
            "врач получает тот же пациентский интерфейс",
            SignInPolicy.showsPatientInterface(roles)
        )
    }

    @Test
    fun `старый сервер без поля roles - роли пустые, вход не блокируется`() {

        val json = """
            {"accountId":"a1","email":"anna@test.ru","displayName":"Анна","token":"tok"}
        """.trimIndent()

        val response = gson.fromJson(json, AuthResponseDto::class.java)

        assertNull(response.roles)

        val roles = AccountRoles.parse(response.roles)

        assertEquals(emptySet<String>(), roles.codes)
        assertTrue(SignInPolicy.showsPatientInterface(roles))
    }
}
