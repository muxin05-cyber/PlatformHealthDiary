package com.example.healthdiary.feature.surveys.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Принятие и отклонение назначений (v259).
 *
 * Проверяется то, из-за чего список «Мои опросы» и Главная показывали
 * опрос, которого пациент ещё не принял: «Позже» больше не добавляет
 * опрос в список, «Принять» — добавляет, «Отклонить» — нет, а
 * существующие назначения не исчезают после обновления приложения
 * (миграция).
 */
class AssignmentAcceptanceTest {

    private fun item(
        id: String,
        active: Boolean = true,
        assignedAt: String? = "2026-11-20T09:00:00Z",
        assignedByKind: String? = MySurveyItem.ASSIGNED_BY_CLINICIAN,
        recommendedTime: String? = null
    ) = MySurveyItem(
        id = id,
        templateId = id,
        publicId = 100001,
        title = "Опрос $id",
        description = null,
        category = "Самочувствие",
        authorName = null,
        access = MySurveyItem.ACCESS_PUBLIC,
        active = active,
        status = if (active) "PENDING" else "COMPLETED",
        questions = 5,
        runs = 0,
        lastStartedAt = null,
        lastCompletedAt = null,
        assignedByKind = assignedByKind,
        assignedByDisplayName = "Петрова А.",
        assignedAt = assignedAt,
        recommendedTime = recommendedTime
    )

    private val empty: Map<String, String> = emptyMap()

    // ── Видимость в списке ──────────────────────────────────────────

    @Test
    fun `назначенный, но не принятый опрос не показывается в списке`() {

        val survey = item("a")

        assertTrue(AssignmentAcceptance.visible(empty, listOf(survey)).isEmpty())
        assertFalse(AssignmentAcceptance.isAccepted(empty, survey))
    }

    @Test
    fun `принять - опрос появляется в списке`() {

        val survey = item("a")

        val decisions = AssignmentAcceptance.accept(empty, survey)

        assertTrue(AssignmentAcceptance.isAccepted(decisions, survey))
        assertEquals(
            listOf("a"),
            AssignmentAcceptance.visible(decisions, listOf(survey)).map { it.id }
        )
    }

    @Test
    fun `отклонить - опрос скрыт, но решение записано`() {

        val survey = item("a")

        val decisions = AssignmentAcceptance.decline(empty, survey)

        assertTrue(AssignmentAcceptance.isDeclined(decisions, survey))
        assertFalse(AssignmentAcceptance.isAccepted(decisions, survey))
        assertTrue(AssignmentAcceptance.visible(decisions, listOf(survey)).isEmpty())
    }

    /**
     * Главное требование к «Позже» (v259): решение не принято, опрос
     * скрыт, а назначение продолжает ждать ответа — то есть окно
     * вернётся при следующей проверке, и напоминания о нём идут.
     */
    @Test
    fun `позже - опрос скрыт, а назначение остаётся в очереди окон`() {

        val survey = item("a")

        val effect = AssignmentAcceptance.effectOf(AssignmentAcceptance.Choice.LATER)

        /*
         * Решение не записывается: «отложить» — это не «принять» и не
         * «нет», поэтому карта решений остаётся пустой, а опрос скрыт.
         */
        assertNull(effect.decision)
        assertTrue(AssignmentAcceptance.visible(empty, listOf(survey)).isEmpty())

        /*
         * Окно не закрыто окончательно: ключ остался в очереди диалога,
         * значит оно всплывёт снова, а цепочка ежедневных напоминаний о
         * назначении (5 дней) этими кнопками не снимается.
         */
        assertFalse(effect.closeDialog)

        val pendingKeys = setOf(AssignmentWatch.key(survey))

        assertEquals(
            listOf("a"),
            AssignmentWatch.pending(pendingKeys, listOf(survey)).map { it.id }
        )
    }

    @Test
    fun `отклонить закрывает окно как и позже - с возможностью вернуться`() {

        val effect = AssignmentAcceptance.effectOf(AssignmentAcceptance.Choice.DECLINE)

        assertEquals(AssignmentAcceptance.DECLINED, effect.decision)
        assertFalse(effect.closeDialog)
    }

    @Test
    fun `принять закрывает окно окончательно`() {

        val effect = AssignmentAcceptance.effectOf(AssignmentAcceptance.Choice.ACCEPT)

        assertEquals(AssignmentAcceptance.ACCEPTED, effect.decision)
        assertTrue(effect.closeDialog)
    }

    @Test
    fun `свой опрос пациент видит сразу - спрашивать нечего`() {

        val survey = item("a", assignedByKind = MySurveyItem.ASSIGNED_BY_PATIENT)

        assertTrue(AssignmentAcceptance.isOwnSurvey(survey))
        assertEquals(
            listOf("a"),
            AssignmentAcceptance.visible(empty, listOf(survey)).map { it.id }
        )
    }

    @Test
    fun `завершённое прохождение не скрывается никогда`() {

        val passed = item("a", active = false)

        assertEquals(
            listOf("a"),
            AssignmentAcceptance.visible(empty, listOf(passed)).map { it.id }
        )
    }

    @Test
    fun `фильтр списка сохраняет порядок и отсекает только непринятые`() {

        val accepted = item("a")
        val pending = item("b")
        val own = item("c", assignedByKind = MySurveyItem.ASSIGNED_BY_PATIENT)

        val decisions = AssignmentAcceptance.accept(empty, accepted)

        assertEquals(
            listOf("a", "c"),
            AssignmentAcceptance.visible(decisions, listOf(accepted, pending, own))
                .map { it.id }
        )
    }

    /**
     * Скрытые назначения перечисляются отдельно: вкладка показывает о
     * них плашку «Ждёт вашего решения», иначе опрос, скрытый по «Позже»,
     * выглядел бы пропавшим.
     */
    @Test
    fun `непринятые назначения видны отдельным списком`() {

        val accepted = item("a")
        val pending = item("b")
        val passed = item("c", active = false)

        val decisions = AssignmentAcceptance.accept(empty, accepted)

        assertEquals(
            listOf("b"),
            AssignmentAcceptance.pending(
                decisions,
                listOf(accepted, pending, passed)
            ).map { it.id }
        )
    }

    // ── Миграция и повторное назначение ─────────────────────────────

    /**
     * Обновление приложения не должно прятать уже назначенные опросы:
     * всё, что было известно до него (набор «виденного»), считается
     * принятым.
     */
    @Test
    fun `миграция - всё известное до обновления считается принятым`() {

        val first = item("a")
        val second = item("b", assignedAt = "2026-11-21T08:00:00Z")

        val known = setOf(
            AssignmentWatch.key(first),
            AssignmentWatch.key(second)
        )

        val migrated = AssignmentAcceptance.decode(
            AssignmentAcceptance.encode(AssignmentAcceptance.acceptedFromKeys(known))
        )

        assertEquals(
            listOf("a", "b"),
            AssignmentAcceptance.visible(migrated, listOf(first, second)).map { it.id }
        )
    }

    @Test
    fun `повторное назначение того же опроса спрашивается заново`() {

        val old = item("a", assignedAt = "2026-11-01T09:00:00Z")
        val again = item("a", assignedAt = "2026-11-20T09:00:00Z")

        val decisions = AssignmentAcceptance.accept(empty, old)

        /* Прежнее принятие относится к прежнему назначению. */
        assertTrue(AssignmentAcceptance.visible(decisions, listOf(old)).isNotEmpty())
        assertTrue(AssignmentAcceptance.visible(decisions, listOf(again)).isEmpty())
    }

    // ── Хранение ────────────────────────────────────────────────────

    @Test
    fun `решения переживают запись в prefs`() {

        val decisions = mapOf(
            "template-1|2026-11-20T09:00:00Z" to AssignmentAcceptance.ACCEPTED,
            "template-2|" to AssignmentAcceptance.DECLINED
        )

        val entries = AssignmentAcceptance.encode(decisions)

        /* Ключ назначения сам содержит разделитель — разбор не путается. */
        assertEquals(decisions, AssignmentAcceptance.decode(entries))
        assertEquals(2, entries.size)
    }

    @Test
    fun `битая запись не прячет и не открывает остальные`() {

        val decisions = AssignmentAcceptance.decode(
            setOf(
                "accepted|template-1|2026-11-20T09:00:00Z",
                "неизвестное|template-2|",
                "declined|template-3|"
            )
        )

        assertEquals(
            mapOf(
                "template-1|2026-11-20T09:00:00Z" to AssignmentAcceptance.ACCEPTED,
                "template-3|" to AssignmentAcceptance.DECLINED
            ),
            decisions
        )
    }

    @Test
    fun `пустой набор решений - опросы не приняты`() {

        assertTrue(AssignmentAcceptance.decode(emptySet()).isEmpty())
        assertTrue(AssignmentAcceptance.decode(null).isEmpty())
        assertTrue(AssignmentAcceptance.encode(emptyMap()).isEmpty())
    }

    @Test
    fun `невалидное значение решения не записывается`() {

        val survey = item("a")

        assertEquals(
            empty,
            AssignmentAcceptance.set(empty, AssignmentAcceptance.key(survey), "maybe")
        )
    }

    // ── Главная ─────────────────────────────────────────────────────

    @Test
    fun `на главной скрыты прохождения непринятого шаблона`() {

        val survey = item("template-1")

        val keys = setOf(AssignmentWatch.key(survey))

        assertEquals(
            setOf("template-1"),
            AssignmentAcceptance.hiddenTemplates(keys, empty)
        )

        val accepted = AssignmentAcceptance.accept(empty, survey)

        assertTrue(AssignmentAcceptance.hiddenTemplates(keys, accepted).isEmpty())

        val declined = AssignmentAcceptance.decline(empty, survey)

        assertEquals(
            setOf("template-1"),
            AssignmentAcceptance.hiddenTemplates(keys, declined)
        )
    }

    @Test
    fun `на главной ничего не скрыто без списка назначений`() {
        assertTrue(AssignmentAcceptance.hiddenTemplates(emptySet(), empty).isEmpty())
    }

    /**
     * v288: правило скрытия прохождений на Главной отдельной функцией.
     *
     * Скрывается только незавершённое прохождение шаблона с непринятым
     * назначением. Завершённое — история пациента: повторное назначение
     * не должно убирать уже пройденную карточку с Главной.
     */
    @Test
    fun `завершённое прохождение не скрывается даже у непринятого шаблона`() {

        val hidden = setOf("template-1")

        assertTrue(
            AssignmentAcceptance.hidesProgress(
                hiddenTemplates = hidden,
                templateId = "template-1",
                completed = false
            )
        )

        assertTrue(
            !AssignmentAcceptance.hidesProgress(
                hiddenTemplates = hidden,
                templateId = "template-1",
                completed = true
            )
        )

        /* Шаблон принят — скрывать нечего. */
        assertTrue(
            !AssignmentAcceptance.hidesProgress(
                hiddenTemplates = emptySet(),
                templateId = "template-1",
                completed = false
            )
        )

        /* Старая строка кэша без шаблона: решение не проверить — не прячем. */
        assertTrue(
            !AssignmentAcceptance.hidesProgress(
                hiddenTemplates = hidden,
                templateId = null,
                completed = false
            )
        )
    }

    /**
     * Обновлённое приложение без сети: решений ещё нет, набор
     * «виденного» полон. Пока миграция не выполнена, скрывать нечего —
     * иначе Главная показала бы «На сегодня опросов нет».
     */
    @Test
    fun `до миграции на главной ничего не скрывается`() {

        val keys = setOf(AssignmentWatch.key(item("template-1")))

        assertEquals(
            emptySet<String>(),
            AssignmentAcceptance.hiddenTemplates(keys, empty, migrated = false)
        )

        assertEquals(
            setOf("template-1"),
            AssignmentAcceptance.hiddenTemplates(keys, empty, migrated = true)
        )
    }

    // ── Порядок окон ────────────────────────────────────────────────

    /**
     * Требование v259: пока назначение не принято, рекомендация времени
     * не показывается — и в очереди окон её нет, потому что вопроса по
     * скрытому опросу не существует.
     */
    @Test
    fun `вопрос о времени не появляется, пока назначение не принято`() {

        val survey = item("a", recommendedTime = "09:00")

        val hidden = AssignmentAcceptance.visible(empty, listOf(survey))

        assertNull(SurveyReminderPrompt.nextQuestion(hidden, empty))

        val accepted = AssignmentAcceptance.accept(empty, survey)

        val shown = AssignmentAcceptance.visible(accepted, listOf(survey))

        assertEquals(listOf("a"), shown.map { it.id })
        assertEquals("a", SurveyReminderPrompt.nextQuestion(shown, empty)?.id)
    }

    @Test
    fun `принятие снимает отметку отложено`() {

        val template = "template-1"

        /* «Позже» ставит отметку «не спрашивать про время». */
        val postponed = SurveyReminderPrompt.postpone(empty, template)

        assertTrue(SurveyReminderPrompt.isPostponed(postponed[template]))

        /* «Принять опрос» — вопрос о времени снова уместен. */
        val resumed = SurveyReminderPrompt.resumeAfterOpen(postponed, template)

        assertFalse(SurveyReminderPrompt.isPostponed(resumed[template]))
    }

    /**
     * Карточка «Подробнее» — тот же `SurveyDetailDialog`, что в «Моих
     * опросах»: он рисует данные `MySurveyItem`, поэтому проверяется, что
     * в окне назначения эти данные не подменяются заглушками — название,
     * врач, число вопросов и описание берутся из опроса, а кнопки
     * получают решение по тому же ключу.
     */
    @Test
    fun `карточка подробностей показывает данные опроса и возвращает решение`() {

        val survey = item("a").copy(
            title = "  Дневник самочувствия  ",
            description = "Отмечайте состояние утром и вечером",
            questions = 12,
            assignedByDisplayName = "Петрова А."
        )

        /* Данные карточки. */
        assertEquals("Дневник самочувствия", SurveyFormatting.titleLabel(survey.title))
        assertEquals("Врач: Петрова А.", SurveyFormatting.assignedByLabel(survey))
        assertEquals("12 вопросов", SurveyFormatting.questionsLabel(survey.questions))
        assertEquals(
            "Отмечайте состояние утром и вечером",
            survey.description
        )

        /* «Принять опрос» из карточки — решение по ключу назначения. */
        val accepted = AssignmentAcceptance.set(
            decisions = empty,
            key = AssignmentAcceptance.key(survey),
            decision = AssignmentAcceptance.effectOf(
                AssignmentAcceptance.Choice.ACCEPT
            ).decision!!
        )

        assertTrue(AssignmentAcceptance.isAccepted(accepted, survey))
        assertEquals(
            listOf("a"),
            AssignmentAcceptance.visible(accepted, listOf(survey)).map { it.id }
        )

        /* «Отклонить» из карточки — скрыт, в список не добавлен. */
        val declined = AssignmentAcceptance.set(
            decisions = accepted,
            key = AssignmentAcceptance.key(survey),
            decision = AssignmentAcceptance.effectOf(
                AssignmentAcceptance.Choice.DECLINE
            ).decision!!
        )

        assertTrue(AssignmentAcceptance.visible(declined, listOf(survey)).isEmpty())
    }
}
