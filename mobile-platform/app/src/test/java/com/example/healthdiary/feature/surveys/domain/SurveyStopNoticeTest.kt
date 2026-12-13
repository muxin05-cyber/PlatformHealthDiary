package com.example.healthdiary.feature.surveys.domain

import com.example.healthdiary.data.remote.dto.NotificationDto
import com.example.healthdiary.data.remote.dto.NotificationsResponse
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Маппинг и очередь уведомлений «врач остановил опрос» — без Android,
 * сети и базы.
 *
 * Здесь проверяется то, что легко сломать не заметив:
 *  • контракт сервера (`items[]` с id/kind/title/body/…);
 *  • старый или урезанный ответ, где полей нет вовсе, — не падает;
 *  • причина вырезается из текста, даже если слово «Причина» есть в
 *    названии опроса;
 *  • одно уведомление показывается один раз, а очередь идёт от
 *    свежих к старым.
 */
class SurveyStopNoticeTest {

    private val gson = Gson()

    private fun parse(json: String): NotificationsResponse =
        gson.fromJson(json, NotificationsResponse::class.java)

    @Test
    fun `ответ сервера по контракту разбирается целиком`() {

        val response = parse(
            """
            {
              "items": [
                {
                  "id": 123,
                  "kind": "survey_archived",
                  "title": "Опрос остановлен",
                  "body": "Врач остановил прохождение опроса «Тревожность». Причина: нет необходимости",
                  "createdAt": "2026-11-14T10:00:00Z",
                  "readAt": null,
                  "surveyTemplateId": "tmpl-1",
                  "surveyTitle": "Тревожность"
                }
              ],
              "unread": 1
            }
            """.trimIndent()
        )

        val notices = SurveyStops.ofAll(response.items)

        assertEquals(1, notices.size)
        assertEquals(1L, response.unread)

        val notice = notices.single()

        assertEquals(123L, notice.id)
        assertEquals("survey_archived", notice.kind)
        assertEquals("Опрос остановлен", notice.title)
        assertEquals("Тревожность", notice.surveyTitle)
        assertEquals("2026-11-14T10:00:00Z", notice.createdAt)
        assertEquals("нет необходимости", notice.reason)
        assertEquals("123", notice.key)
    }

    @Test
    fun `старый ответ без полей не падает`() {

        val response = parse("""{"items":[{"id":7}]}""")

        val notice = SurveyStops.ofAll(response.items).single()

        assertEquals(7L, notice.id)
        assertEquals(SurveyStops.DEFAULT_TITLE, notice.title)
        assertEquals("", notice.body)
        assertNull(notice.surveyTitle)
        assertNull(notice.createdAt)
        assertNull(notice.reason)
    }

    @Test
    fun `пустой ответ и ответ без items — пустой список`() {

        assertTrue(SurveyStops.ofAll(parse("""{"items":[]}""").items).isEmpty())
        assertTrue(SurveyStops.ofAll(parse("{}").items).isEmpty())
        assertTrue(SurveyStops.ofAll(null).isEmpty())
    }

    @Test
    fun `запись без id отбрасывается по одной`() {

        val response = parse(
            """{"items":[{},{"id":0},{"id":5,"title":"Опрос остановлен"}]}"""
        )

        val notices = SurveyStops.ofAll(response.items)

        assertEquals(1, notices.size)
        assertEquals(5L, notices.single().id)
    }

    @Test
    fun `причина вырезается из текста`() {

        val reason = SurveyStops.reason(
            "Врач остановил прохождение опроса «Сон». Причина: опрос устарел."
        )

        assertEquals("опрос устарел.", reason)
    }

    @Test
    fun `без маркера причины — null`() {

        assertNull(SurveyStops.reason("Врач остановил прохождение опроса"))
        assertNull(SurveyStops.reason(null))
        assertNull(SurveyStops.reason("   "))
    }

    @Test
    fun `пустая причина после маркера — null`() {

        assertNull(SurveyStops.reason("Врач остановил опрос. Причина:   "))
        assertNull(SurveyStops.reason("Причина:"))
    }

    @Test
    fun `берётся последнее вхождение маркера`() {

        /*
         * Название опроса само содержит «Причина:» — если брать первое
         * вхождение, в карточку попал бы обрывок названия.
         */
        val reason = SurveyStops.reason(
            "Врач остановил прохождение опроса «Причина: тест». " +
                    "Причина: врач ошибся в назначении"
        )

        assertEquals("врач ошибся в назначении", reason)
    }

    @Test
    fun `неизвестный вид уведомления не теряется`() {

        val notice = SurveyStops.of(
            NotificationDto(
                id = 9,
                kind = "survey_changed",
                title = "Опрос изменён",
                body = "Врач обновил вопросы"
            )
        )

        assertNotNull(notice)
        assertEquals("survey_changed", notice?.kind)
        assertEquals("Опрос изменён", notice?.title)
    }

    @Test
    fun `очередь скрывает показанное и ставит свежие первыми`() {

        val older = notice(id = 1, createdAt = "2026-11-13T09:00:00Z")
        val newer = notice(id = 2, createdAt = "2026-11-14T09:00:00Z")
        val unknownTime = notice(id = 3, createdAt = null)

        val queue = SurveyStops.queue(
            shownKeys = setOf(older.key),
            notices = listOf(older, unknownTime, newer)
        )

        assertEquals(listOf(2L, 3L), queue.map { it.id })
    }

    @Test
    fun `показанное уведомление не возвращается в очередь`() {

        val notice = notice(id = 42)

        val afterShown = SurveyStops.afterShown(emptySet(), notice)

        /* Повторное «показано» ничего не дублирует. */
        val again = SurveyStops.afterShown(afterShown, notice)

        assertEquals(setOf("42"), again)
        assertNull(SurveyStops.next(shownKeys = again, notices = listOf(notice)))
        assertEquals(
            notice,
            SurveyStops.next(shownKeys = emptySet(), notices = listOf(notice))
        )
    }

    @Test
    fun `отметки прочтения идемпотентны`() {

        val notice = notice(id = 5)

        val pending = SurveyStops.afterRead(emptySet(), notice)

        assertEquals(setOf("5"), pending)
        assertEquals(setOf("5"), SurveyStops.afterRead(pending, notice))
        assertTrue(
            SurveyStops.afterReadConfirmed(pending, notice).isEmpty()
        )
    }

    private fun notice(
        id: Long,
        createdAt: String? = "2026-11-14T10:00:00Z"
    ): SurveyStopNotice = SurveyStopNotice(
        id = id,
        kind = SurveyStops.KIND_SURVEY_ARCHIVED,
        title = SurveyStops.DEFAULT_TITLE,
        body = "Врач остановил прохождение опроса. Причина: нет необходимости",
        surveyTitle = "Опрос $id",
        createdAt = createdAt,
        reason = "нет необходимости"
    )
}
