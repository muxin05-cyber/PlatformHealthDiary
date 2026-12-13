package com.example.healthdiary.data.repository

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Чистка кэша прохождений и слияние определений.
 *
 * Дефект: кэш пополнялся «только вперёд». Опрос, который врач убрал
 * или архивировал, исчезал из ответа сервера, но оставался в кэше — и
 * карточка «к прохождению» висела на Главной до истечения срока, а
 * пациент мог открыть анкету, которой больше нет. Обратная ошибка тоже
 * опасна: чистка, задевающая завершённые прохождения или уже введённые
 * ответы, теряет данные пациента.
 */
class SurveyCacheMaintenanceTest {

    private fun entry(
        id: String,
        date: String = "2026-11-20",
        isCompleted: Boolean = false,
        hasLocalWork: Boolean = false
    ) = SurveyCachePrune.Entry(
        id = id,
        date = date,
        isCompleted = isCompleted,
        hasLocalWork = hasLocalWork
    )

    // ── SurveyCachePrune ───────────────────────────────────────────

    @Test
    fun `опрос, которого сервер больше не отдаёт, убирается из кэша`() {

        val stale = SurveyCachePrune.staleIds(
            entries = listOf(entry("gone")),
            remoteIds = setOf("kept"),
            fromIso = "2026-11-20",
            toIso = "2026-11-23"
        )

        assertEquals(listOf("gone"), stale)
    }

    @Test
    fun `подтверждённое сервером прохождение остаётся`() {

        assertTrue(
            SurveyCachePrune.staleIds(
                entries = listOf(entry("kept")),
                remoteIds = setOf("kept"),
                fromIso = "2026-11-20",
                toIso = "2026-11-23"
            ).isEmpty()
        )
    }

    @Test
    fun `завершённое прохождение не удаляется никогда`() {

        assertTrue(
            SurveyCachePrune.staleIds(
                entries = listOf(entry("done", isCompleted = true)),
                remoteIds = emptySet(),
                fromIso = "2026-11-20",
                toIso = "2026-11-23"
            ).isEmpty()
        )
    }

    @Test
    fun `прохождение с ответами пациента не удаляется`() {

        assertTrue(
            SurveyCachePrune.staleIds(
                entries = listOf(entry("worked", hasLocalWork = true)),
                remoteIds = emptySet(),
                fromIso = "2026-11-20",
                toIso = "2026-11-23"
            ).isEmpty()
        )
    }

    @Test
    fun `даты вне окна обновления не трогаются`() {

        val stale = SurveyCachePrune.staleIds(
            entries = listOf(
                entry("past", date = "2026-11-10"),
                entry("future", date = "2026-12-10"),
                entry("today", date = "2026-11-20")
            ),
            remoteIds = emptySet(),
            fromIso = "2026-11-20",
            toIso = "2026-11-23"
        )

        assertEquals(listOf("today"), stale)
    }

    @Test
    fun `пустые идентификаторы и даты пропускаются`() {

        val stale = SurveyCachePrune.staleIds(
            entries = listOf(
                entry(""),
                entry("no-date", date = "")
            ),
            remoteIds = emptySet(),
            fromIso = "2026-11-20",
            toIso = "2026-11-23"
        )

        assertTrue(stale.isEmpty())
    }

    @Test
    fun `смешанный кэш - удаляется только то, что сервер не подтвердил`() {

        val stale = SurveyCachePrune.staleIds(
            entries = listOf(
                entry("active-gone"),
                entry("active-kept"),
                entry("done-gone", isCompleted = true),
                entry("worked-gone", hasLocalWork = true),
                entry("yesterday-gone", date = "2026-11-19")
            ),
            remoteIds = setOf("active-kept"),
            fromIso = "2026-11-20",
            toIso = "2026-11-23"
        )

        assertEquals(listOf("active-gone"), stale)
    }

    @Test
    fun `три прохождения в кэше и одно с сервера - чистка не теряет ни одного`() {

        /*
         * Воспроизведение жалобы «после обновления вижу только последнее
         * прохождение»: в локальной таблице три завершённых прохождения,
         * а сервер в окне предзагрузки отдаёт только последнее.
         * Завершённые строки — история пациента, чистка их не трогает,
         * поэтому после синхронизации остаются все три.
         */
        val stale = SurveyCachePrune.staleIds(
            entries = listOf(
                entry("run-1", date = "2026-11-10", isCompleted = true),
                entry("run-2", date = "2026-11-11", isCompleted = true),
                entry("run-3", date = "2026-11-20", isCompleted = true)
            ),
            remoteIds = setOf("run-3"),
            fromIso = "2026-11-20",
            toIso = "2026-11-23"
        )

        assertTrue(stale.isEmpty())
    }

    // ── SurveyPayloadMerge ─────────────────────────────────────────

    private fun question(id: String) = SurveyQuestionDto(
        surveyInstanceQuestionId = id,
        questionId = "q-$id",
        text = "Вопрос $id",
        options = listOf("Да", "Нет"),
        type = "choice"
    )

    @Test
    fun `пустой список вопросов от сервера не стирает кэш`() {

        val existing = listOf(question("q1"), question("q2"))

        assertEquals(
            existing,
            SurveyPayloadMerge.questions(existing = existing, incoming = emptyList())
        )
    }

    @Test
    fun `новая версия определения заменяет вопросы`() {

        val existing = listOf(question("old"))
        val incoming = listOf(question("new-1"), question("new-2"), question("new-3"))

        assertEquals(
            incoming,
            SurveyPayloadMerge.questions(existing = existing, incoming = incoming)
        )
    }

    @Test
    fun `кэш без вопросов и ответ без вопросов - остаётся пусто`() {

        assertTrue(
            SurveyPayloadMerge.questions(existing = emptyList(), incoming = emptyList()).isEmpty()
        )
    }

    // ── CompletionGuard ───────────────────────────────────────────

    @Test
    fun `завершённое прохождение второй раз не отвечается`() {

        assertTrue(
            CompletionGuard.isDuplicate(
                localStatus = SurveyRepository.STATUS_COMPLETED,
                queuedAnswers = 0
            )
        )
    }

    @Test
    fun `ответы в очереди - признак уже завершённого прохождения`() {

        // Строка кэша потеряла статус, но ответы уже стоят в очереди:
        // второй комплект с новыми client_id создавать нельзя.
        assertTrue(
            CompletionGuard.isDuplicate(
                localStatus = SurveyRepository.STATUS_PENDING,
                queuedAnswers = 6
            )
        )
    }

    @Test
    fun `новое прохождение не считается дубликатом`() {

        assertFalse(
            CompletionGuard.isDuplicate(
                localStatus = SurveyRepository.STATUS_PENDING,
                queuedAnswers = 0
            )
        )

        assertFalse(CompletionGuard.isDuplicate(localStatus = null, queuedAnswers = 0))
    }
}
