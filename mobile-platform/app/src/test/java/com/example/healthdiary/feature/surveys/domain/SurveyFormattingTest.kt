package com.example.healthdiary.feature.surveys.domain

import com.example.healthdiary.data.remote.dto.MySurveyItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Подписи и порядок карточек «Моих опросов».
 *
 * Проверяется то, что видит пациент: склонение «вопросов», шестизначный
 * ID, уровень доступа, статус и группировка активных/завершённых.
 */
class SurveyFormattingTest {

    private fun item(
        id: String,
        templateId: String? = null,
        title: String = "Опрос",
        active: Boolean = true,
        publicId: Int = 111111,
        access: String? = "public",
        lastStartedAt: String? = null,
        lastCompletedAt: String? = null,
        runs: Int = 0,
        questions: Int = 3,
        assignedByKind: String? = null,
        assignedByDisplayName: String? = null,
        firstPassedAt: String? = null,
        assignedAt: String? = null
    ) = MySurveyItem(
        id = id,
        templateId = templateId,
        publicId = publicId,
        title = title,
        description = null,
        category = "Неврология",
        authorName = "Демо-врач",
        access = access,
        active = active,
        status = if (active) "PENDING" else "COMPLETED",
        questions = questions,
        runs = runs,
        lastStartedAt = lastStartedAt,
        lastCompletedAt = lastCompletedAt,
        assignedByKind = assignedByKind,
        assignedByDisplayName = assignedByDisplayName,
        firstPassedAt = firstPassedAt,
        assignedAt = assignedAt
    )

    @Test
    fun questionsWord_usesRussianPluralRules() {

        assertEquals("вопрос", SurveyFormatting.questionsWord(1))
        assertEquals("вопроса", SurveyFormatting.questionsWord(2))
        assertEquals("вопроса", SurveyFormatting.questionsWord(4))
        assertEquals("вопросов", SurveyFormatting.questionsWord(5))
        assertEquals("вопросов", SurveyFormatting.questionsWord(11))
        assertEquals("вопросов", SurveyFormatting.questionsWord(14))
        assertEquals("вопросов", SurveyFormatting.questionsWord(0))
        assertEquals("вопрос", SurveyFormatting.questionsWord(21))
        assertEquals("вопроса", SurveyFormatting.questionsWord(22))
        assertEquals("вопросов", SurveyFormatting.questionsWord(111))
    }

    @Test
    fun runsCountLabel_showsHowManyTimesTheSurveyWasPassed() {

        /*
         * v288: карточка «Моих опросов» показывала только последнее
         * прохождение (дата завершения) — пациент читал это как «старые
         * прохождения пропали». Счётчик возвращает их число.
         */
        assertEquals("", SurveyFormatting.runsCountLabel(item(id = "a", runs = 0)))
        assertEquals("", SurveyFormatting.runsCountLabel(item(id = "a", runs = 1)))

        assertEquals("Пройден 2 раза", SurveyFormatting.runsCountLabel(item(id = "a", runs = 2)))
        assertEquals("Пройден 3 раза", SurveyFormatting.runsCountLabel(item(id = "a", runs = 3)))
        assertEquals("Пройден 5 раз", SurveyFormatting.runsCountLabel(item(id = "a", runs = 5)))
        assertEquals("Пройден 11 раз", SurveyFormatting.runsCountLabel(item(id = "a", runs = 11)))
        assertEquals("Пройден 21 раз", SurveyFormatting.runsCountLabel(item(id = "a", runs = 21)))
        assertEquals("Пройден 22 раза", SurveyFormatting.runsCountLabel(item(id = "a", runs = 22)))
    }

    @Test
    fun questionsLabel_containsCountAndWord() {

        assertEquals("1 вопрос", SurveyFormatting.questionsLabel(1))
        assertEquals("3 вопроса", SurveyFormatting.questionsLabel(3))
        assertEquals("12 вопросов", SurveyFormatting.questionsLabel(12))
    }

    @Test
    fun publicIdLabel_isSixDigits() {

        assertEquals("ID 111111", SurveyFormatting.publicIdLabel(111111))
        assertEquals("ID 000042", SurveyFormatting.publicIdLabel(42))
        assertEquals("ID 000001", SurveyFormatting.publicIdLabel(1))
    }

    @Test
    fun publicIdDigits_goesToTheDetailDialogWithoutPrefix() {

        assertEquals("111111", SurveyFormatting.publicIdDigits(111111))
        assertEquals("000042", SurveyFormatting.publicIdDigits(42))
        assertEquals("", SurveyFormatting.publicIdDigits(0))
    }

    @Test
    fun publicIdLabel_hidesMissingId() {

        /* Старый сервер не присылал publicId — подпись не показываем. */
        assertEquals("", SurveyFormatting.publicIdLabel(0))
        assertEquals("", SurveyFormatting.publicIdLabel(-1))
    }

    @Test
    fun accessLabel_publicAndClosed() {

        assertEquals("Публичный", SurveyFormatting.accessLabel("public"))
        assertEquals("Закрытый", SurveyFormatting.accessLabel("closed"))
        assertEquals("", SurveyFormatting.accessLabel(null))
        assertEquals("", SurveyFormatting.accessLabel("whatever"))
    }

    @Test
    fun statusLabel_activeAndCompleted() {

        assertEquals("В работе", SurveyFormatting.statusLabel(active = true))
        assertEquals("Завершён", SurveyFormatting.statusLabel(active = false))
    }

    @Test
    fun authorLabel_skipsBlankName() {

        assertEquals("Автор: Демо-врач", SurveyFormatting.authorLabel("Демо-врач"))
        assertEquals("Автор: Демо-врач", SurveyFormatting.authorLabel("  Демо-врач "))
        assertEquals("", SurveyFormatting.authorLabel(null))
        assertEquals("", SurveyFormatting.authorLabel("   "))
    }

    @Test
    fun sortMySurveys_putsActiveFirstAndNewestOnTop() {

        val sorted = SurveyFormatting.sortMySurveys(
            listOf(
                item(
                    id = "old-completed",
                    title = "Старый",
                    active = false,
                    lastStartedAt = "2026-10-01T10:00:00Z",
                    lastCompletedAt = "2026-10-01T10:10:00Z"
                ),
                item(
                    id = "fresh-active",
                    title = "Свежий",
                    active = true,
                    lastStartedAt = "2026-10-25T17:00:00Z"
                ),
                item(
                    id = "new-completed",
                    title = "Новый",
                    active = false,
                    lastStartedAt = "2026-10-20T10:00:00Z",
                    lastCompletedAt = "2026-10-20T10:10:00Z"
                ),
                item(
                    id = "older-active",
                    title = "Раньше",
                    active = true,
                    lastStartedAt = "2026-10-10T10:00:00Z"
                )
            )
        )

        assertEquals(
            listOf("fresh-active", "older-active", "new-completed", "old-completed"),
            sorted.map { it.id }
        )
    }

    @Test
    fun sortMySurveys_neverRunActiveGoesAfterRunOnesButStaysAboveCompleted() {

        val sorted = SurveyFormatting.sortMySurveys(
            listOf(
                item(id = "completed", active = false, lastStartedAt = "2026-10-20T10:00:00Z"),
                item(id = "never-run", active = true),
                item(id = "started", active = true, lastStartedAt = "2026-10-19T10:00:00Z")
            )
        )

        assertEquals(listOf("started", "never-run", "completed"), sorted.map { it.id })
    }

    @Test
    fun splitMySurveys_buildsTwoGroupsAndReportsEmpty() {

        val sections = SurveyFormatting.splitMySurveys(
            listOf(
                item(id = "a", active = true),
                item(id = "c", active = false)
            )
        )

        assertEquals(listOf("a"), sections.active.map { it.id })
        assertEquals(listOf("c"), sections.completed.map { it.id })
        assertFalse(sections.isEmpty)

        assertTrue(SurveyFormatting.splitMySurveys(emptyList()).isEmpty)
    }

    @Test
    fun activityLabel_prefersCompletionAndFallsBackToStart() {

        val completed = item(
            id = "done",
            active = false,
            lastStartedAt = "2026-10-20T10:00:00Z",
            lastCompletedAt = "2026-10-20T10:10:00Z"
        )

        assertTrue(SurveyFormatting.activityLabel(completed).startsWith("Завершён "))

        val started = item(id = "run", lastStartedAt = "2026-10-20T10:00:00Z")

        assertTrue(SurveyFormatting.activityLabel(started).startsWith("Начат "))

        assertEquals("", SurveyFormatting.activityLabel(item(id = "new")))
    }

    @Test
    fun searchEmptyText_dependsOnQuery() {

        assertTrue(SurveyFormatting.searchEmptyText("").contains("Публичных опросов"))

        val notFound = SurveyFormatting.searchEmptyText("сон")
        assertTrue(notFound.contains("Ничего не нашлось"))
        assertFalse(notFound.contains("Публичных опросов"))
    }

    @Test
    fun mySurveyItem_isClosedOnlyForClosedAccess() {

        assertTrue(item(id = "1", access = "closed").isClosed)
        assertFalse(item(id = "2", access = "public").isClosed)
        assertFalse(item(id = "3", access = null).isClosed)
    }

    @Test
    fun toItem_keepsTemplateIdForExactInstanceLookup() {

        /* v179: сервер отдаёт templateId — модель экрана его сохраняет. */
        val fresh = MySurveyItemDto(
            id = "template-a",
            templateId = "template-a",
            publicId = 111111,
            title = "Демо: сон и самочувствие",
            questions = 3
        ).toItem()

        assertEquals("template-a", fresh.templateId)
        assertEquals(fresh.id, fresh.templateId)

        /* Старый сервер: поля нет — null, а не подставленный id. */
        val oldServer = MySurveyItemDto(
            id = "template-a",
            title = "Демо: сон и самочувствие"
        ).toItem()

        assertNull(oldServer.templateId)
    }

    @Test
    fun searchItem_needsCodeForClosedEvenWithoutFlag() {

        val closedWithoutFlag = SurveySearchItem(
            id = "x",
            publicId = 654321,
            title = "Закрытый",
            description = null,
            category = null,
            authorName = "Врач",
            access = "closed",
            codeRequired = false,
            alreadyAdded = false,
            questions = 0
        )

        /* Закрытый не должен попадать в «просто добавить» даже при
           забытом флаге: добавляется только кодом. */
        assertTrue(closedWithoutFlag.needsCode)
    }

    // ── Кто назначил ────────────────────────────────────────────────

    @Test
    fun assignedByLabel_saysWhoAssignedTheSurvey() {

        assertEquals(
            "Врач: Петрова А.",
            SurveyFormatting.assignedByLabel(
                item(
                    id = "1",
                    assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN,
                    assignedByDisplayName = "Петрова А."
                )
            )
        )

        assertEquals(
            "Вы сами",
            SurveyFormatting.assignedByLabel(
                item(id = "2", assignedByKind = MySurveyItem.ASSIGNED_BY_PATIENT)
            )
        )

        assertEquals(
            "Система",
            SurveyFormatting.assignedByLabel(
                item(id = "3", assignedByKind = MySurveyItem.ASSIGNED_BY_SYSTEM)
            )
        )
    }

    @Test
    fun assignedByLabel_withoutClinicianNameFallsBackToDoctor() {

        assertEquals(
            "Врач",
            SurveyFormatting.assignedByLabel(
                item(
                    id = "1",
                    assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN,
                    assignedByDisplayName = "   "
                )
            )
        )

        /* Сервер сам подставляет «Врач», когда у врача нет профиля. */
        assertEquals(
            "Врач",
            SurveyFormatting.assignedByLabel(
                item(
                    id = "2",
                    assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN,
                    assignedByDisplayName = "Врач"
                )
            )
        )
    }

    @Test
    fun assignedByLabel_oldServerShowsNothing() {

        /* Старый сервер поля не присылает — подпись не выдумываем. */
        assertEquals("", SurveyFormatting.assignedByLabel(item(id = "1")))

        /* Неизвестный вид назначения — тоже ничего. */
        assertEquals(
            "",
            SurveyFormatting.assignedByLabel(
                item(id = "2", assignedByKind = "unknown")
            )
        )
    }

    @Test
    fun assignedByAssignLabel_showsDoctorNameWithoutInnerColon() {

        /*
         * В диалоге строка уже начинается с «Назначил», поэтому
         * «Назначил: Врач: Петрова А.» читалось бы как ошибка, а слово
         * «Врач» рядом с подписью «Назначил» дублируется. Показывается
         * имя врача — и только оно.
         */
        assertEquals(
            "Петрова А.",
            SurveyFormatting.assignedByAssignLabel(
                item(
                    id = "1",
                    assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN,
                    assignedByDisplayName = "Петрова А."
                )
            )
        )

        assertEquals(
            "Вы сами",
            SurveyFormatting.assignedByAssignLabel(
                item(id = "2", assignedByKind = MySurveyItem.ASSIGNED_BY_PATIENT)
            )
        )
    }

    @Test
    fun assignedByAssignLabel_withoutNameFallsBackToYourDoctor() {

        /* Пустое имя: в диалоге «Ваш врач», а не пустая строка. */
        assertEquals(
            SurveyFormatting.DOCTOR_FALLBACK,
            SurveyFormatting.assignedByAssignLabel(
                item(
                    id = "1",
                    assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN,
                    assignedByDisplayName = "   "
                )
            )
        )

        /* Серверная заглушка «Врач» — тоже «Ваш врач». */
        assertEquals(
            "Ваш врач",
            SurveyFormatting.assignedByAssignLabel(
                item(
                    id = "2",
                    assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN,
                    assignedByDisplayName = "Врач"
                )
            )
        )
    }

    @Test
    fun doctorName_neverShowsEmail() {

        /*
         * Сервер, когда у врача не заполнен профиль, подставляет в
         * displayName почту аккаунта (AssignmentAuthorResolver на
         * сервере падает до users.accounts.email). Пациент не должен
         * видеть контакты врача — ни в диалоге, ни в карточке, ни в
         * уведомлении.
         */
        val withEmail = item(
            id = "1",
            assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN,
            assignedByDisplayName = "doctor@clinic.example"
        )

        assertNull(SurveyFormatting.doctorName(withEmail))

        assertEquals(
            "Ваш врач",
            SurveyFormatting.assignedByAssignLabel(withEmail)
        )

        /* В карточке список тоже не показывает почту. */
        assertEquals("Врач", SurveyFormatting.assignedByLabel(withEmail))

        /* И в уведомлении подписи нет вовсе. */
        assertEquals("", SurveyFormatting.assignmentSourceLabel(withEmail))
    }

    @Test
    fun doctorName_returnsOnlyClinicianName() {

        assertEquals(
            "Петрова А.",
            SurveyFormatting.doctorName(
                item(
                    id = "1",
                    assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN,
                    assignedByDisplayName = "  Петрова А. "
                )
            )
        )

        /* Не врач — имени нет, даже если поле заполнено. */
        assertNull(
            SurveyFormatting.doctorName(
                item(
                    id = "2",
                    assignedByKind = MySurveyItem.ASSIGNED_BY_PATIENT,
                    assignedByDisplayName = "Сам себе"
                )
            )
        )

        assertNull(SurveyFormatting.doctorName(item(id = "3")))
    }

    @Test
    fun assignmentSourceLabel_forNotification() {

        assertEquals(
            "Назначил врач Петрова А.",
            SurveyFormatting.assignmentSourceLabel(
                item(
                    id = "1",
                    assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN,
                    assignedByDisplayName = "Петрова А."
                )
            )
        )

        /* Без имени — лучше ничего, чем «Назначил врач» обрывком. */
        assertEquals(
            "",
            SurveyFormatting.assignmentSourceLabel(
                item(
                    id = "2",
                    assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN,
                    assignedByDisplayName = "Врач"
                )
            )
        )
    }

    @Test
    fun doctorInitials_fromDoctorName() {

        assertEquals("ПА", SurveyFormatting.doctorInitials("Петрова А."))
        assertEquals("ПА", SurveyFormatting.doctorInitials("Петрова Анна"))
        assertEquals("И", SurveyFormatting.doctorInitials("Иванов"))

        /* Почта и заглушка — не ФИО: инициалов нет, рисуется иконка. */
        assertEquals("", SurveyFormatting.doctorInitials("doctor@clinic.example"))
        assertEquals("", SurveyFormatting.doctorInitials("Врач"))
        assertEquals("", SurveyFormatting.doctorInitials(null))
        assertEquals("", SurveyFormatting.doctorInitials("   "))
    }

    // ── Первое прохождение ──────────────────────────────────────────

    @Test
    fun firstPassedLabel_showsDateOrNotYetPassed() {

        assertEquals(
            "Ещё не проходили",
            SurveyFormatting.firstPassedLabel(item(id = "1"))
        )

        val passed = SurveyFormatting.firstPassedLabel(
            item(id = "2", firstPassedAt = "2026-11-05T12:00:00Z")
        )

        /* Дата в зоне устройства: проверяем формат и префикс подписи. */
        assertTrue(
            "неожиданный вид: $passed",
            passed.startsWith("Первое прохождение: ")
        )
        assertTrue(
            "неожиданный вид: $passed",
            Regex("""Первое прохождение: \d{2}\.\d{2}\.\d{4}""").matches(passed)
        )
    }

    @Test
    fun firstPassedLabel_brokenDateReadsAsNotYetPassed() {

        assertEquals(
            "Ещё не проходили",
            SurveyFormatting.firstPassedLabel(item(id = "1", firstPassedAt = "не дата"))
        )
    }

    @Test
    fun assignedDateLabel_isEmptyWithoutAssignedAt() {

        assertEquals("", SurveyFormatting.assignedDateLabel(item(id = "1")))
        assertEquals(
            "",
            SurveyFormatting.assignedDateLabel(
                item(id = "2", assignedAt = "2026-11-05")
            )
        )

        assertTrue(
            Regex("""\d{2}\.\d{2}\.\d{4}""").matches(
                SurveyFormatting.assignedDateLabel(
                    item(id = "3", assignedAt = "2026-11-05T12:00:00Z")
                )
            )
        )
    }

    // ── Значения блока характеристик (диалог деталей) ───────────────

    /** В блоке «подпись — значение» подпись стоит слева, не в значении. */
    @Test
    fun firstPassedDateLabel_hasNoInnerPrefix() {

        assertEquals(
            "Ещё не проходили",
            SurveyFormatting.firstPassedDateLabel(item(id = "1"))
        )

        val value = SurveyFormatting.firstPassedDateLabel(
            item(id = "2", firstPassedAt = "2026-11-05T12:00:00Z")
        )

        assertTrue(
            "неожиданный вид: $value",
            Regex("""\d{2}\.\d{2}\.\d{4}""").matches(value)
        )
    }

    /** Дата активности без глагола: статус показывает плашка, не строка. */
    @Test
    fun lastActivityDateLabel_isValueWithoutVerb() {

        assertEquals(
            "",
            SurveyFormatting.lastActivityDateLabel(item(id = "new"))
        )

        val started = SurveyFormatting.lastActivityDateLabel(
            item(id = "run", lastStartedAt = "2026-10-20T10:00:00Z")
        )

        assertTrue(
            "неожиданный вид: $started",
            Regex("""\d{2}\.\d{2}, \d{2}:\d{2}""").matches(started)
        )

        /* Завершение важнее начала — как у activityLabel. */
        val completed = SurveyFormatting.lastActivityDateLabel(
            item(
                id = "done",
                active = false,
                lastStartedAt = "2026-10-20T10:00:00Z",
                lastCompletedAt = "2026-10-21T18:30:00Z"
            )
        )

        assertTrue(
            "неожиданный вид: $completed",
            Regex("""\d{2}\.\d{2}, \d{2}:\d{2}""").matches(completed)
        )
        assertFalse(completed == started)
    }

    // ── Возобновлённый опрос не показывается завершённым (v289) ─────

    /**
     * Сценарий дефекта: опрос пройден/остановлен, затем возобновлён.
     * В истории прохождений всё как раньше, а в «Моих опросах» карточка
     * не должна иметь статус «Пройден», пока прохождение не закрыто.
     */
    @Test
    fun resumedSurvey_isNotCompletedInMySurveys() {

        /*
         * Сервер: `active = false` и `status = COMPLETED` — у него есть
         * завершённое прохождение. Локально: последнее прохождение
         * возобновлено (`resumed = true`).
         */
        val resumed = item(
            id = "tpl-1",
            active = false,
            lastCompletedAt = "2026-11-21T18:30:00Z",
            runs = 1
        ).copy(resumed = true)

        assertTrue(resumed.isActive)

        val sections = SurveyFormatting.splitMySurveys(listOf(resumed))

        /* Карточка — в «Активных», а не в «Завершённых». */
        assertEquals(1, sections.active.size)
        assertEquals(0, sections.completed.size)

        /* Подпись карточки: «Начат», а не «К прохождению»: пациент уже
           ответил на часть вопросов. */
        assertEquals("Начат", statusLabelOf(resumed))
    }

    /** Провалившийся сценарий до правки: карточка «Пройден», группа — завершённые. */
    @Test
    fun plainCompletedSurvey_staysCompleted() {

        val completed = item(
            id = "tpl-2",
            active = false,
            lastCompletedAt = "2026-11-21T18:30:00Z",
            runs = 1
        )

        assertFalse(completed.isActive)
        assertEquals("Пройден", statusLabelOf(completed))

        val sections = SurveyFormatting.splitMySurveys(listOf(completed))

        assertEquals(0, sections.active.size)
        assertEquals(1, sections.completed.size)
    }

    /** Активный опрос сервера остаётся «К прохождению». */
    @Test
    fun activeSurvey_isPendingAndNotResumed() {

        val active = item(id = "tpl-3", active = true)

        assertTrue(active.isActive)
        assertFalse(active.resumed)
        assertEquals("К прохождению", statusLabelOf(active))
    }

    /** Подпись даты у возобновлённого опроса — начало нового прохождения. */
    @Test
    fun resumedSurvey_activityLabelShowsStartNotCompletion() {

        val resumed = item(
            id = "tpl-4",
            active = false,
            lastStartedAt = "2026-11-22T08:00:00Z",
            lastCompletedAt = "2026-11-21T18:30:00Z",
            runs = 1
        ).copy(resumed = true)

        val label = SurveyFormatting.activityLabel(resumed)

        assertTrue("неожиданный вид: $label", label.startsWith("Начат "))
        assertFalse(label.contains("Завершён"))
    }

    /**
     * Признак «возобновлён» ставится только опросу, который сервер
     * считает завершённым: активный опрос и без него «К прохождению».
     */
    @Test
    fun resumedProgress_isAppliedOnlyToServerCompletedSurvey() {

        val completed = item(id = "tpl-5", active = false, runs = 1)
        val active = item(id = "tpl-6", active = true)

        val marked = listOf(completed, active)
            .withResumedProgress(setOf("tpl-5", "tpl-6"))

        assertEquals(true, marked[0].resumed)
        assertEquals(false, marked[1].resumed)

        /* Завершённый остаётся в «Завершённых», возобновлённый — в «Активных». */
        val sections = SurveyFormatting.splitMySurveys(marked)

        assertEquals(listOf("tpl-5", "tpl-6"), sections.active.map { it.id })
        assertTrue(sections.completed.isEmpty())
    }

    /** Пустой набор шаблонов не меняет карточки. */
    @Test
    fun resumedProgress_withNoLocalRunsKeepsListAsIs() {

        val items = listOf(item(id = "tpl-7", active = false, runs = 1))

        assertEquals(items, items.withResumedProgress(emptySet()))
    }

    /**
     * Подпись плашки карточки: то же правило, что в `MySurveysList`
     * (`StatusChip`). Вынесено сюда, чтобы статус проверялся без Compose:
     * строка-статус — это текст, который видит пациент.
     */
    private fun statusLabelOf(item: MySurveyItem): String = when {
        !item.isActive -> "Пройден"
        item.resumed -> "Начат"
        else -> "К прохождению"
    }
}
