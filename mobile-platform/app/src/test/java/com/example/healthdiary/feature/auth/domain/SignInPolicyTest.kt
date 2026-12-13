package com.example.healthdiary.feature.auth.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Разбор ролей из ответа входа и правило «кого пускаем».
 *
 * Главное, что здесь зафиксировано: аккаунт специалиста **не блокируется** и
 * получает тот же пациентский интерфейс, что и пациент. Раньше вход врача
 * тем же логином воспринимался как отдельный сценарий («это аккаунт для
 * специалиста»); теперь один логин годится и для кабинета на сайте, и для
 * прохождения опросов.
 */
class SignInPolicyTest {

    // ── Разбор ролей ────────────────────────────────────────────────

    @Test
    fun `роли из ответа сервера разбираются в набор кодов`() {
        val roles = AccountRoles.parse(listOf("patient", "clinician"))

        assertEquals(setOf("patient", "clinician"), roles.codes)
        assertTrue(roles.isPatient)
        assertTrue(roles.isSpecialist)
    }

    @Test
    fun `старый сервер без ролей не ломает разбор`() {
        val roles = AccountRoles.parse(null)

        assertEquals(emptySet<String>(), roles.codes)
        assertFalse(roles.isPatient)
        assertFalse(roles.isSpecialist)
    }

    @Test
    fun `регистр и пробелы в кодах ролей не важны`() {
        val roles = AccountRoles.parse(listOf("  CLINICIAN ", "Patient", "", "   "))

        assertEquals(setOf("clinician", "patient"), roles.codes)
        assertTrue(roles.isSpecialist)
        assertTrue(roles.isPatient)
    }

    @Test
    fun `неизвестная роль остаётся в наборе и ничего не запрещает`() {
        val roles = AccountRoles.parse(listOf("doctor", "analytics_viewer"))

        assertEquals(setOf("doctor", "analytics_viewer"), roles.codes)
        assertTrue(roles.isSpecialist)
        assertFalse(roles.isPatient)
    }

    // ── Вход не блокируется ─────────────────────────────────────────

    @Test
    fun `врач входит и видит пациентский интерфейс`() {
        val roles = AccountRoles.parse(listOf("patient", "clinician"))

        assertTrue(SignInPolicy.showsPatientInterface(roles))
    }

    @Test
    fun `архитектор опросов входит и видит пациентский интерфейс`() {
        val roles = AccountRoles.parse(listOf("patient", "survey_architect"))

        assertTrue(SignInPolicy.showsPatientInterface(roles))
    }

    @Test
    fun `администратор входит как пациент`() {
        val roles = AccountRoles.parse(listOf("admin"))

        assertTrue(SignInPolicy.showsPatientInterface(roles))
    }

    @Test
    fun `обычный пациент видит тот же интерфейс`() {
        assertTrue(SignInPolicy.showsPatientInterface(AccountRoles.parse(listOf("patient"))))
    }

    @Test
    fun `пустые роли тоже не блокируют вход`() {
        assertTrue(SignInPolicy.showsPatientInterface(AccountRoles()))
        assertTrue(SignInPolicy.showsPatientInterface(AccountRoles.parse(null)))
    }
}
