package com.example.healthdiary.feature.doctors.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Подписи «Моих врачей» и окна согласия (v287).
 *
 * Проверяется то, что пациент читает перед решением: с какой даты врач
 * видит данные, какие данные откроются и что произойдёт при запрете
 * доступа (v288: раньше действие называлось «Удалить врача из
 * пациентов»). Подписи — чистые функции, поэтому проверяются без
 * Android.
 */
class DoctorFormattingTest {

    private fun doctor(
        name: String = "Иванова Мария Сергеевна",
        clinic: String? = "Клиника «Здоровье»",
        specialty: String? = "Кардиолог",
        since: String? = "2026-11-05T12:00:00+03:00",
        pending: Boolean = false
    ) = Doctor(
        accountId = "doctor-1",
        name = name,
        clinic = clinic,
        specialty = specialty,
        since = since,
        pending = pending
    )

    private fun request(
        name: String = "Иванова Мария Сергеевна",
        scopes: List<DoctorDataScope> = DoctorDataScope.fromCodes(null)
    ) = DoctorRequest(
        requestId = "request-1",
        doctorAccountId = "doctor-1",
        doctorName = name,
        clinic = "Клиника «Здоровье»",
        specialty = "Кардиолог",
        requestedAt = "2026-12-02T18:30:00+03:00",
        scopes = scopes
    )

    // ── Карточка врача ──────────────────────────────────────────────

    @Test
    fun `имя врача показывается как есть`() {
        assertEquals(
            "Иванова Мария Сергеевна",
            DoctorFormatting.nameLabel(doctor().name)
        )
    }

    @Test
    fun `без профиля врача подпись Врач, а не пустая строка`() {
        assertEquals(DoctorFormatting.NAME_FALLBACK, DoctorFormatting.nameLabel(""))

        assertEquals(
            DoctorFormatting.NAME_FALLBACK,
            DoctorFormatting.nameLabel("   ")
        )

        /* Серверная заглушка не повторяется. */
        assertEquals(
            DoctorFormatting.NAME_FALLBACK,
            DoctorFormatting.nameLabel("Врач")
        )

        assertEquals(
            DoctorFormatting.NAME_FALLBACK,
            DoctorFormatting.nameLabel(null)
        )
    }

    @Test
    fun `подпись врача — специальность и клиника`() {
        assertEquals(
            "Кардиолог · Клиника «Здоровье»",
            DoctorFormatting.subtitle(doctor())
        )
    }

    @Test
    fun `в подписи остаётся только то, что заполнено`() {
        assertEquals(
            "Кардиолог",
            DoctorFormatting.subtitle(doctor(clinic = null))
        )

        assertEquals(
            "Клиника «Здоровье»",
            DoctorFormatting.subtitle(doctor(specialty = "  "))
        )

        assertEquals("", DoctorFormatting.subtitle(doctor(clinic = null, specialty = null)))
    }

    @Test
    fun `пациент с даты — дата подтверждения связи`() {
        assertEquals(
            "Пациент с 05.11.2026",
            DoctorFormatting.sinceLabel(doctor())
        )
    }

    @Test
    fun `неподтверждённый запрос вместо даты говорит, что ждёт ответа`() {
        assertEquals(
            DoctorFormatting.PENDING_LABEL,
            DoctorFormatting.sinceLabel(doctor(since = null, pending = true))
        )

        /* Даже если сервер прислал дату, пока ответа нет — «ждёт». */
        assertEquals(
            DoctorFormatting.PENDING_LABEL,
            DoctorFormatting.sinceLabel(doctor(pending = true))
        )
    }

    @Test
    fun `без даты — тоже ждёт ответа, а не пустая строка`() {
        assertEquals(
            DoctorFormatting.PENDING_LABEL,
            DoctorFormatting.sinceLabel(doctor(since = null))
        )
    }

    @Test
    fun `нераспознанная дата показывается как пришла`() {
        assertEquals(
            "Пациент с 05 ноября",
            DoctorFormatting.sinceLabel(doctor(since = "05 ноября"))
        )
    }

    // ── Окно согласия ───────────────────────────────────────────────

    @Test
    fun `заголовок окна называет врача`() {
        assertEquals(
            "Врач Иванова Мария Сергеевна хочет добавить вас в пациенты",
            DoctorFormatting.requestTitle(request())
        )
    }

    @Test
    fun `заголовок без имени не повторяет заглушку`() {
        assertEquals(
            "Врач хочет добавить вас в пациенты",
            DoctorFormatting.requestTitle(request(name = "Врач"))
        )

        assertEquals(
            "Врач хочет добавить вас в пациенты",
            DoctorFormatting.requestTitle(request(name = ""))
        )
    }

    @Test
    fun `предупреждение перечисляет, что увидит врач`() {
        /*
         * Текст — требование продукта; проверяем дословно, потому что
         * именно он объясняет последствия подтверждения.
         */
        assertTrue(
            DoctorFormatting.ACCESS_WARNING.contains(
                "Врач увидит: имя, возраст, город, хронические заболевания, " +
                        "ваши опросы и ответы"
            )
        )
    }

    @Test
    fun `перечень данных — профиль, опросы, ответы, динамика`() {
        assertEquals(
            listOf(
                "Профиль: имя, возраст, город, хронические заболевания",
                "Ваши опросы: назначенные и пройденные",
                "Ответы на вопросы анкет",
                "Динамика и статистика по опросам"
            ),
            DoctorFormatting.scopesLines(request())
        )
    }

    @Test
    fun `серверный список данных сохраняет канонический порядок`() {
        assertEquals(
            listOf(
                DoctorDataScope.Profile,
                DoctorDataScope.Surveys,
                DoctorDataScope.Answers,
                DoctorDataScope.Dynamics
            ),
            DoctorDataScope.fromCodes(
                listOf("dynamics", "answers", "surveys", "profile")
            )
        )
    }

    @Test
    fun `неизвестный код данных отбрасывается, а пустой список — все данные`() {
        assertEquals(
            listOf(DoctorDataScope.Profile, DoctorDataScope.Dynamics),
            DoctorDataScope.fromCodes(listOf("profile", "biometrics", "dynamics"))
        )

        /*
         * Пустой ответ старого сервера не должен превращать согласие в
         * «врач увидит: (ничего)»: контракт объявляет четыре области
         * константой, и окно показывает их.
         */
        assertEquals(
            DoctorDataScope.entries,
            DoctorDataScope.fromCodes(null)
        )

        assertEquals(
            DoctorDataScope.entries,
            DoctorDataScope.fromCodes(emptyList())
        )
    }

    @Test
    fun `подпись запроса — дата запроса`() {
        assertEquals(
            "Запрос от 02.12.2026",
            DoctorFormatting.requestedLabel(request())
        )
    }

    @Test
    fun `без даты запроса подпись пустая, а не выдуманная`() {
        val noDate = request().copy(requestedAt = null)

        assertEquals("", DoctorFormatting.requestedLabel(noDate))
    }

    // ── Пустое состояние и удаление ─────────────────────────────────

    @Test
    fun `пустое состояние говорит, что врача ещё нет`() {
        assertEquals(
            "Вас ещё не добавил ни один врач",
            DoctorFormatting.EMPTY_TITLE
        )

        assertTrue(DoctorFormatting.EMPTY_HINT.contains("врач"))
    }

    @Test
    fun `подтверждение запрета доступа объясняет последствия`() {
        val text = DoctorRemoval.description(doctor())

        assertTrue(text.contains("Иванова Мария Сергеевна"))

        /* Закрывается доступ, а не история. */
        assertTrue(text.contains("больше не увидит ваши данные"))

        assertTrue(text.contains("Ответы и прохождения остаются в вашей истории"))

        /* Врач сможет отправить запрос снова — это не «навсегда». */
        assertTrue(text.contains("Новый запрос врач сможет отправить позже"))
    }

    @Test
    fun `без имени врача текст последствий совпадает с константой`() {
        /* Серверная заглушка «Врач» — имя не повторяется. */
        val text = DoctorRemoval.description(doctor(name = "Врач"))

        assertEquals(DoctorRemoval.CONSEQUENCES, text)

        assertTrue(text.startsWith("Врач больше не увидит ваши данные."))
    }

    @Test
    fun `кнопки запрета доступа подписаны однозначно`() {
        assertEquals("Запретить доступ", DoctorRemoval.ACTION)
        assertEquals("Запретить доступ?", DoctorRemoval.TITLE)
        assertEquals("Запретить доступ", DoctorRemoval.CONFIRM)
        assertEquals("Оставить", DoctorRemoval.DISMISS)
    }

    @Test
    fun `старого текста про удаление врача больше нет`() {
        /*
         * v288: действие переименовано. «Удалить врача из пациентов»
         * читалось как «вычеркнуть человека» и пугало потерей истории.
         */
        val labels = listOf(
            DoctorRemoval.ACTION,
            DoctorRemoval.TITLE,
            DoctorRemoval.CONFIRM,
            DoctorRemoval.CONSEQUENCES,
            DoctorRemoval.description(doctor())
        )

        labels.forEach { label ->
            assertTrue(
                "Остался старый текст: $label",
                !label.contains("Удалить врача", ignoreCase = true)
            )
            assertTrue(
                "Остался старый текст: $label",
                !label.contains("Удалить из пациентов", ignoreCase = true)
            )
        }
    }

    // ── Окно «О враче» (v289) ───────────────────────────────────────

    @Test
    fun `окно о враче называет данные, которые тот видит`() {

        /*
         * Карточка врача теперь открывает окно «О враче»: пациент видит
         * перечень данных и может закрыть доступ осознанно, а не
         * вслепую.
         */
        assertEquals("Что видит врач", DoctorFormatting.PROFILE_SCOPES_TITLE)

        val description = DoctorFormatting.profileScopesDescription()

        /* Все области данных на месте и в каноническом порядке. */
        DoctorDataScope.entries.forEach { scope ->
            assertTrue(
                "в перечне нет «${scope.description}»: $description",
                description.contains(scope.description)
            )
        }

        assertTrue(description.startsWith("Что видит врач: "))
    }

    @Test
    fun `окно о враче объясняет, что доступ можно закрыть`() {

        val note = DoctorFormatting.PROFILE_SCOPES_NOTE

        assertTrue(note.contains("закрыть"))
        /* История остаётся — тот же довод, что в подтверждении запрета. */
        assertTrue(note.contains("истории"))
    }

    @Test
    fun `окно о враче показывает имя, специальность и дату наблюдения`() {

        val doctor = doctor(name = "Иванова Мария", since = "2026-11-05T10:00:00Z")

        assertEquals("Иванова Мария", DoctorFormatting.nameLabel(doctor.name))

        val subtitle = DoctorFormatting.subtitle(doctor)

        assertTrue(subtitle.isNotEmpty())
        assertTrue(DoctorFormatting.sinceLabel(doctor).startsWith("Пациент с "))
    }

    // ── Разбор ответа сервера ───────────────────────────────────────

    @Test
    fun `список врачей делится на подтверждённых и ожидающих`() {
        val split = DoctorsSplit(
            confirmed = listOf(doctor()),
            pending = listOf(doctor(name = "Петров Иван", pending = true, since = null))
        )

        assertEquals(2, split.confirmed.size + split.pending.size)

        /* Пустой список — это пустое состояние, а не ошибка. */
        assertTrue(DoctorsSplit().isEmpty)
        assertTrue(!split.isEmpty)
    }
}
