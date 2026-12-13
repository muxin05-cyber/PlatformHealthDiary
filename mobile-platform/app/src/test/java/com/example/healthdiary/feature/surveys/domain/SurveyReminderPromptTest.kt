package com.example.healthdiary.feature.surveys.domain

import com.example.healthdiary.core.notifications.SurveyReminderDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Выбор опроса для вопроса о напоминании (v251).
 *
 * Вопрос задаётся только по активному опросу, у которого есть
 * рекомендованное время и ещё нет решения. Здесь проверяется выбор
 * «первого подходящего» и тихое обновление времени, когда врач
 * поменял его уже после ответа пациента.
 */
class SurveyReminderPromptTest {

    private fun item(
        id: String,
        templateId: String? = id,
        title: String = "Опрос $id",
        active: Boolean = true,
        recommendedTime: String? = "09:00",
        assignedByKind: String? = MySurveyItem.ASSIGNED_BY_CLINICIAN
    ) = MySurveyItem(
        id = id,
        templateId = templateId,
        publicId = 100001,
        title = title,
        description = null,
        category = "Самочувствие",
        authorName = null,
        access = MySurveyItem.ACCESS_PUBLIC,
        active = active,
        status = "PENDING",
        questions = 5,
        runs = 0,
        lastStartedAt = null,
        lastCompletedAt = null,
        assignedByKind = assignedByKind,
        recommendedTime = recommendedTime
    )

    @Test
    fun `ключ решения — id шаблона`() {
        assertEquals("template-a", SurveyReminderPrompt.templateKey(item("survey-1", "template-a")))

        // Старый сервер: templateId нет — ключом служит id из списка.
        assertEquals("survey-1", SurveyReminderPrompt.templateKey(item("survey-1", null)))
    }

    @Test
    fun `мусор вместо времени считается отсутствием времени`() {
        assertNull(SurveyReminderPrompt.recommendedTime(item("a", recommendedTime = "25:00")))
        assertNull(SurveyReminderPrompt.recommendedTime(item("a", recommendedTime = "")))
        assertNull(SurveyReminderPrompt.recommendedTime(item("a", recommendedTime = null)))
        assertEquals("09:00", SurveyReminderPrompt.recommendedTime(item("a")))
    }

    @Test
    fun `вопрос задаётся по активному опросу с временем и без решения`() {
        assertTrue(SurveyReminderPrompt.shouldAsk(item("a"), emptyMap()))
    }

    @Test
    fun `завершённый опрос не спрашивается`() {
        assertFalse(
            SurveyReminderPrompt.shouldAsk(item("a", active = false), emptyMap())
        )
    }

    @Test
    fun `опрос без времени не спрашивается`() {
        assertFalse(
            SurveyReminderPrompt.shouldAsk(
                item("a", recommendedTime = null),
                emptyMap()
            )
        )
    }

    @Test
    fun `по решённому опросу вопрос повторно не задаётся`() {
        assertFalse(
            SurveyReminderPrompt.shouldAsk(item("a"), mapOf("a" to "09:00"))
        )

        // Отказ тоже считается решением.
        assertFalse(
            SurveyReminderPrompt.shouldAsk(
                item("a"),
                mapOf("a" to SurveyReminderDecision.OFF)
            )
        )
    }

    @Test
    fun `выбирается первый подходящий опрос в порядке списка`() {
        val items = listOf(
            item("done", templateId = "t-done", recommendedTime = null),
            item("decided", templateId = "t-decided"),
            item("first", templateId = "t-first"),
            item("second", templateId = "t-second")
        )

        val decisions = mapOf("t-decided" to "08:00")

        assertEquals("first", SurveyReminderPrompt.nextQuestion(items, decisions)?.id)
    }

    @Test
    fun `если подходящих опросов нет — вопроса нет`() {
        val items = listOf(
            item("a", recommendedTime = null),
            item("b", active = false)
        )

        assertNull(SurveyReminderPrompt.nextQuestion(items, emptyMap()))
    }

    @Test
    fun `согласованное время переносится за врачом`() {
        val items = listOf(item("a", templateId = "t-a", recommendedTime = "15:00"))

        val updated = SurveyReminderPrompt.refreshTimes(
            items = items,
            decisions = mapOf("t-a" to "09:00")
        )

        assertEquals(mapOf("t-a" to "15:00"), updated)
    }

    @Test
    fun `отказ и совпадающее время не меняются`() {
        val decisions = mapOf(
            "t-off" to SurveyReminderDecision.OFF,
            "t-same" to "09:00"
        )

        val items = listOf(
            item("off", templateId = "t-off", recommendedTime = "15:00"),
            item("same", templateId = "t-same", recommendedTime = "09:00")
        )

        // Ничего не поменялось — возвращается та же карта.
        assertSame(decisions, SurveyReminderPrompt.refreshTimes(items, decisions))
    }

    @Test
    fun `невалидное новое время не стирает решение`() {
        val decisions = mapOf("t-a" to "09:00")

        val updated = SurveyReminderPrompt.refreshTimes(
            items = listOf(item("a", templateId = "t-a", recommendedTime = "25:00")),
            decisions = decisions
        )

        assertSame(decisions, updated)
    }

    @Test
    fun `новые опросы без решения не добавляются при обновлении времени`() {
        val decisions = mapOf("t-a" to "09:00")

        val updated = SurveyReminderPrompt.refreshTimes(
            items = listOf(
                item("a", templateId = "t-a", recommendedTime = "09:00"),
                item("b", templateId = "t-b", recommendedTime = "12:00")
            ),
            decisions = decisions
        )

        assertSame(decisions, updated)
    }

    // ── Окно «рекомендация 09:00 против моих 10:00» (v253) ──────────

    @Test
    fun `оставить мои напоминания не создаёт правило`() {
        val keep = SurveyReminderPrompt.keepDecision()

        assertEquals(SurveyReminderDecision.KEEP, keep)

        /* Времени нет — значит, отдельного будильника не будет. */
        assertFalse(SurveyReminderPrompt.createsOwnReminder(keep))
        assertTrue(SurveyReminderPrompt.keepsOwnReminder(keep))
    }

    @Test
    fun `напоминать в рекомендованное время создаёт правило`() {
        val agree = SurveyReminderPrompt.agreeDecision("9:00")

        assertEquals("09:00", agree)
        assertTrue(SurveyReminderPrompt.createsOwnReminder(agree))
        assertFalse(SurveyReminderPrompt.keepsOwnReminder(agree))
    }

    @Test
    fun `оставить как в настройках не ломает правила по другим опросам`() {
        val before = mapOf(
            "t-a" to "08:00",
            "t-b" to "20:00",
            "t-c" to SurveyReminderDecision.OFF
        )

        val after = SurveyReminderPrompt.applyDecision(
            decisions = before,
            templateId = "t-new",
            decision = SurveyReminderPrompt.keepDecision()
        )

        /* Остальные решения на месте и не тронуты. */
        assertEquals("08:00", after["t-a"])
        assertEquals("20:00", after["t-b"])
        assertEquals(SurveyReminderDecision.OFF, after["t-c"])

        /* Появилось ровно одно новое — «оставить как в настройках». */
        assertEquals(before.size + 1, after.size)
        assertEquals(SurveyReminderDecision.KEEP, after["t-new"])

        /* И вопрос по этому опросу больше не задаётся. */
        assertFalse(
            SurveyReminderPrompt.shouldAsk(
                item("new", templateId = "t-new"),
                after
            )
        )
    }

    @Test
    fun `невалидное время не пишется решением`() {
        val before = mapOf("t-a" to "08:00")

        val after = SurveyReminderPrompt.applyDecision(
            decisions = before,
            templateId = "t-b",
            decision = "25:00"
        )

        assertSame(before, after)
    }

    @Test
    fun `пустой ключ не создаёт решение`() {
        val before = emptyMap<String, String>()

        val after = SurveyReminderPrompt.applyDecision(
            decisions = before,
            templateId = "  ",
            decision = "09:00"
        )

        assertSame(before, after)
    }

    @Test
    fun `сравнение показывает оба времени`() {
        val comparison = SurveyReminderPrompt.comparison(
            recommendedTime = "9:00",
            currentTimes = listOf("10:00", "20:00")
        )

        assertEquals("09:00", comparison.recommendedTime)
        assertEquals("10:00", comparison.currentTime)
        assertFalse(comparison.same)
    }

    @Test
    fun `сравнение без своих напоминаний`() {
        val comparison = SurveyReminderPrompt.comparison(
            recommendedTime = "09:00",
            currentTimes = emptyList()
        )

        assertNull(comparison.currentTime)
        assertFalse(comparison.same)
    }

    @Test
    fun `совпадающее время помечается как same`() {
        val comparison = SurveyReminderPrompt.comparison(
            recommendedTime = "10:00",
            currentTimes = listOf("10:00")
        )

        assertTrue(comparison.same)
        assertEquals("10:00", comparison.currentTime)
    }

    @Test
    fun `оставить как в настройках не трогает время в решении`() {
        /*
         * Пациент согласился на 09:00 по одному опросу, а по другому
         * выбрал «оставить мои напоминания»: тихое обновление времени
         * врача не должно ни стирать его 09:00, ни превращать «keep» в
         * время.
         */
        val decisions = mapOf(
            "t-agreed" to "09:00",
            "t-keep" to SurveyReminderDecision.KEEP
        )

        val items = listOf(
            item("agreed", templateId = "t-agreed", recommendedTime = "11:00"),
            item("keep", templateId = "t-keep", recommendedTime = "11:00")
        )

        val updated = SurveyReminderPrompt.refreshTimes(items, decisions)

        assertEquals("11:00", updated["t-agreed"])
        assertEquals(SurveyReminderDecision.KEEP, updated["t-keep"])
    }

    // ── «Позже» подавляет вопрос о времени (v258) ───────────────────

    @Test
    fun `позже откладывает вопрос о рекомендованном времени`() {
        /*
         * Жалоба: нажали «Позже» в окне назначения — и тут же поверх
         * всплыло «Врач рекомендует проходить в 09:00». Отметка
         * «отложено» убирает вопрос до открытия опроса.
         */
        val decisions = SurveyReminderPrompt.postpone(emptyMap(), "template-a")

        assertFalse(
            SurveyReminderPrompt.shouldAsk(item("a", templateId = "template-a"), decisions)
        )

        assertTrue(SurveyReminderPrompt.isPostponed(decisions["template-a"]))
    }

    @Test
    fun `отложенный опрос не выбирается следующим вопросом`() {
        val decisions = mapOf("t-later" to SurveyReminderPrompt.postponeDecision())

        val next = SurveyReminderPrompt.nextQuestion(
            items = listOf(
                item("later", templateId = "t-later"),
                item("fresh", templateId = "t-fresh")
            ),
            decisions = decisions
        )

        assertEquals("fresh", next?.id)
    }

    @Test
    fun `открытие опроса снимает отметку отложено`() {
        val decisions = mapOf(
            "t-later" to SurveyReminderPrompt.postponeDecision(),
            "t-agreed" to "09:00"
        )

        val resumed = SurveyReminderPrompt.resumeAfterOpen(decisions, "t-later")

        assertFalse(SurveyReminderPrompt.isPostponed(resumed["t-later"]))
        assertTrue(
            SurveyReminderPrompt.shouldAsk(item("later", templateId = "t-later"), resumed)
        )

        /* Ответы по другим опросам открытие чужого опроса не отменяет. */
        assertEquals("09:00", resumed["t-agreed"])
    }

    @Test
    fun `открытие опроса не отменяет решения напоминать`() {
        val decisions = mapOf("t" to "09:00")

        val resumed = SurveyReminderPrompt.resumeAfterOpen(decisions, "t")

        assertEquals("09:00", resumed["t"])
        assertFalse(
            SurveyReminderPrompt.shouldAsk(item("t", templateId = "t"), resumed)
        )
    }

    @Test
    fun `открытие опроса без отметки отложено ничего не меняет`() {
        val before = emptyMap<String, String>()

        assertSame(before, SurveyReminderPrompt.resumeAfterOpen(before, "t"))
        assertSame(before, SurveyReminderPrompt.resumeAfterOpen(before, "  "))
    }

    @Test
    fun `повторное позже не переписывает карту решений`() {
        val decisions = SurveyReminderPrompt.postpone(emptyMap(), "t")

        assertSame(decisions, SurveyReminderPrompt.postpone(decisions, "t"))
    }

    @Test
    fun `отложенный опрос не получает будильник`() {

        /* `"later"` — не время: отдельного напоминания по опросу нет. */
        assertFalse(
            SurveyReminderPrompt.createsOwnReminder(SurveyReminderPrompt.postponeDecision())
        )
        assertNull(
            SurveyReminderDecision.timeOf(SurveyReminderPrompt.postponeDecision())
        )
    }

    @Test
    fun `отложенное время не перетирается сменой рекомендации врача`() {
        val decisions = mapOf("t" to SurveyReminderPrompt.postponeDecision())

        val updated = SurveyReminderPrompt.refreshTimes(
            items = listOf(item("t", templateId = "t", recommendedTime = "11:00")),
            decisions = decisions
        )

        assertEquals(SurveyReminderPrompt.postponeDecision(), updated["t"])
    }
}
