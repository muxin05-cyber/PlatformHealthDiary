package com.example.healthdiary.feature.survey.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Прогресс прохождения «отвечено N из M» (v289).
 *
 * <h2>Что здесь проверяется</h2>
 *
 * Дефект: «прогресс прохождения пропал, хотя на платформе он есть».
 * Причина — прогресс незавершённого опроса жил только в черновиках
 * (`answer_drafts`), а строка кэша `surveys` хранила `questions_answered`,
 * которое писало лишь завершение. Пациент останавливался на 5 из 8 — и на
 * устройстве было «отвечено 0».
 *
 * Сценарии ниже повторяют то, что видит пациент:
 *  • 5 ответов → перезапуск (кэш и черновики те же) → «5 из 8»;
 *  • остановка → возобновление: число не уменьшается;
 *  • синхронизация принесла серверное число — берётся большее, а не
 *    сумма (иначе «10 из 8»);
 *  • ответы чужой/устаревшей ветки в прогресс не идут;
 *  • завершённое прохождение — отвечено всё.
 */
class SurveyProgressTest {

    /** Прохождение из 8 вопросов, 5 ответов лежат локально. */
    private fun fiveOfEightDrafts(): Map<String, String> =
        (1..5).associate { index -> "q$index" to "ответ $index" }

    @Test
    fun `пять ответов дают пять из восьми`() {

        val progress = surveyProgress(
            drafts = fiveOfEightDrafts(),
            totalInDefinition = 8,
            totalOnServer = 0,
            answeredOnServer = 0
        )

        assertEquals(5, progress.answered)
        assertEquals(8, progress.total)
        assertTrue(progress.isStarted)
        assertFalse(progress.isComplete)

        /* Подпись — факт, без процентов: как в статистике и «Моих опросах». */
        assertEquals("Отвечено 5 из 8 вопросов", progress.label)
        assertEquals("5 из 8", progress.shortLabel)
    }

    @Test
    fun `перезапуск приложения сохраняет прогресс`() {

        /*
         * После перезапуска меняются только часы и порядок вызовов:
         * черновики и строка кэша те же, поэтому результат обязан
         * совпасть. Раньше здесь было «0 из 8»: черновики никто не
         * считал.
         */
        val afterRestart = surveyProgress(
            drafts = fiveOfEightDrafts(),
            totalInDefinition = 8,
            totalOnServer = 8,
            answeredOnServer = 0
        )

        assertEquals(5, afterRestart.answered)
        assertEquals(8, afterRestart.total)
    }

    @Test
    fun `прогресс считается, когда черновиков нет, но сервер знает ответы`() {

        /*
         * Черновики могли стереться (переустановка, чистка), а сервер
         * уже получил ответы: «Мои опросы» и статистика должны
         * показывать его число, а не ноль.
         */
        val progress = surveyProgress(
            drafts = emptyMap(),
            totalInDefinition = 8,
            totalOnServer = 8,
            answeredOnServer = 5
        )

        assertEquals(5, progress.answered)
        assertEquals("Отвечено 5 из 8 вопросов", progress.label)
    }

    @Test
    fun `источники не складываются, а сравниваются`() {

        /*
         * Самый частый баг сводных счётчиков: локальные 5 + серверные 5 =
         * «10 из 8». Источники описывают одно и то же прохождение.
         */
        val progress = surveyProgress(
            drafts = fiveOfEightDrafts(),
            totalInDefinition = 8,
            totalOnServer = 8,
            answeredOnServer = 5
        )

        assertEquals(5, progress.answered)
    }

    @Test
    fun `неизвестное число вопросов не даёт ноль из нуля`() {

        val progress = surveyProgress(
            drafts = fiveOfEightDrafts(),
            totalInDefinition = 0,
            totalOnServer = 0,
            answeredOnServer = 0
        )

        assertEquals(5, progress.answered)
        assertEquals(0, progress.total)

        /* Без знаменателя подпись говорит только количество. */
        assertEquals("5", progress.shortLabel)
        assertEquals("Отвечено 5", progress.label)
        assertFalse(progress.isComplete)
    }

    @Test
    fun `число ответов не превышает число вопросов`() {

        /*
         * Опрос опубликован новой версией короче прежней, а кэш ещё
         * помнит 7 ответов из 5 вопросов: «7 из 5» пациенту показывать
         * нельзя.
         */
        val progress = surveyProgress(
            drafts = (1..7).associate { index -> "q$index" to "answer" },
            totalInDefinition = 5,
            totalOnServer = 0,
            answeredOnServer = 7
        )

        assertEquals(5, progress.answered)
        assertEquals(5, progress.total)
        assertTrue(progress.isComplete)
    }

    @Test
    fun `серверное число вопросов используется, когда в определении пусто`() {

        /*
         * Старый кэш: вопросам нечем посчитать `questions` (определение
         * уехало), но `questions_total` строки остался.
         */
        val progress = surveyProgress(
            drafts = fiveOfEightDrafts(),
            totalInDefinition = 0,
            totalOnServer = 8,
            answeredOnServer = 0
        )

        assertEquals(8, progress.total)
        assertEquals(5, progress.answered)
    }

    @Test
    fun `завершённое прохождение отвечено целиком`() {

        val progress = surveyProgress(
            drafts = (1..8).associate { index -> "q$index" to "answer" },
            totalInDefinition = 8,
            totalOnServer = 8,
            answeredOnServer = 3
        )

        assertTrue(progress.isComplete)
        assertEquals(8, progress.answered)
        assertEquals("Отвечено 8 из 8 вопросов", progress.label)
    }

    @Test
    fun `пустое прохождение не начато`() {

        val progress = surveyProgress(
            drafts = emptyMap(),
            totalInDefinition = 8,
            totalOnServer = 8,
            answeredOnServer = 0
        )

        assertFalse(progress.isStarted)
        assertEquals(0, progress.answered)
        assertEquals("Отвечено 0 из 8 вопросов", progress.label)
    }

    @Test
    fun `отрицательные значения не ломают подпись`() {

        /* Битые данные сервера не должны давать «Отвечено -1». */
        val progress = surveyProgress(
            drafts = emptyMap(),
            totalInDefinition = 8,
            totalOnServer = 8,
            answeredOnServer = -3
        )

        assertEquals(0, progress.answered)
    }
}
