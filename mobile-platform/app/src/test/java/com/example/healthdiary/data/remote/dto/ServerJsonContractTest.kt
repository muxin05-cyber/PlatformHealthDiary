package com.example.healthdiary.data.remote.dto

import com.example.healthdiary.data.remote.serverErrorText
import com.example.healthdiary.feature.home.domain.model.SurveyType
import com.google.gson.Gson
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/**
 * Контракт JSON сервера (`https://survey-hub.ru/`) с настоящими DTO
 * приложения (v254).
 *
 * Зачем этот тест рядом с включённым R8. В release-сборке DTO читаются
 * рефлексией Gson: если имя класса или поля переименовано/вырезано,
 * ответ сервера молча превращается в набор `null` — экран пустой, но
 * исключения нет. Такие ошибки ловятся только на телефоне, поэтому
 * здесь зафиксирован контракт на репрезентативном ответе: каждое
 * важное поле JSON проверяется по значению, которое видит код
 * приложения.
 *
 * Важное ограничение: unit-тест проверяет **модель и правила Gson**,
 * но не сам R8 — тесты исполняются на неминифицированных классах JVM.
 * Что R8 не вырезал DTO в release-APK, проверяется отдельно: сборка
 * `assembleRelease`, `mapping.txt` и поиск имён/полей в `classes.dex`
 * (см. README, раздел «R8 в release»).
 */
class ServerJsonContractTest {

    private val gson = Gson()

    @Test
    fun surveyInstance_parsesFullServerResponse() {

        /*
         * Ответ `GET api/surveys` (одно прохождение) в том виде, в
         * каком его отдаёт боевой сервер: с вопросами, картинкой,
         * кодом вопроса, правилами ветвления и повтором.
         */
        val json = """
            {
              "id": "3f1a6c1e-77a5-4f2c-9a2e-1d6e2b8c4f10",
              "date": "2026-11-21",
              "status": "PENDING",
              "statusCode": "active",
              "questionsTotal": 2,
              "questionsAnswered": 0,
              "surveyType": "daily",
              "category": "Неврология",
              "templateId": "template-42",
              "title": "Опросник тревожности",
              "startedAt": "2026-11-21T06:00:00Z",
              "completedAt": null,
              "repeatType": "focused",
              "isFocused": true,
              "repeatCycleDays": 14,
              "questions": [
                {
                  "surveyInstanceQuestionId": "q-1",
                  "questionId": "question-1",
                  "text": "Как вы спали?",
                  "options": ["Хорошо", "Плохо"],
                  "type": "single",
                  "imageUrl": "https://survey-hub.ru/media/questions/sleep.png",
                  "questionCode": "Q1"
                },
                {
                  "surveyInstanceQuestionId": "q-2",
                  "questionId": "question-2",
                  "text": "Есть ли тревога?",
                  "options": [],
                  "type": "text",
                  "imageUrl": null,
                  "questionCode": "Q2"
                }
              ],
              "rules": [
                {
                  "fromQuestionCode": "Q1",
                  "toQuestionCode": "Q2",
                  "answer": "Плохо",
                  "optionIndex": 1,
                  "isFromTop": false,
                  "kind": "normal"
                }
              ]
            }
        """.trimIndent()

        val dto = gson.fromJson(json, SurveyInstanceDto::class.java)

        assertEquals("3f1a6c1e-77a5-4f2c-9a2e-1d6e2b8c4f10", dto.id)
        assertEquals("2026-11-21", dto.date)
        assertEquals("PENDING", dto.status)
        assertEquals("active", dto.statusCode)
        assertEquals(2, dto.questionsTotal)
        assertEquals(SurveyType.daily, dto.surveyType)
        assertEquals("template-42", dto.templateId)
        assertEquals("Опросник тревожности", dto.title)
        assertEquals("2026-11-21T06:00:00Z", dto.startedAt)

        /* Поля повтора: focused + флаг + цикл. */
        assertEquals("focused", dto.repeatType)
        assertTrue(dto.isFocused)
        assertEquals(14, dto.repeatCycleDays)

        /* Вопросы: текст, варианты, иллюстрация и код для правил. */
        assertEquals(2, dto.questions.size)
        assertEquals("Как вы спали?", dto.questions[0].text)
        assertEquals(listOf("Хорошо", "Плохо"), dto.questions[0].options)
        assertEquals(
            "https://survey-hub.ru/media/questions/sleep.png",
            dto.questions[0].imageUrl
        )
        assertEquals("Q1", dto.questions[0].questionCode)
        assertNull(dto.questions[1].imageUrl)

        /* Правило ветвления: концы ребра и привязка к варианту. */
        assertEquals(1, dto.rules.size)
        assertEquals("Q1", dto.rules[0].fromQuestionCode)
        assertEquals("Q2", dto.rules[0].toQuestionCode)
        assertEquals("Плохо", dto.rules[0].answer)
        assertEquals(1, dto.rules[0].optionIndex)
        assertFalse(dto.rules[0].isFromTop)
    }

    @Test
    fun surveyInstance_roundTrip_keepsJsonFieldNames() {

        /*
         * Кэш опросов — это `gson.toJson(SurveyInstanceDto)` в
         * зашифрованном payload. Если Gson начнёт писать другие имена
         * полей (переименование при обфускации), старый кэш перестанет
         * читаться, а новый — не совпадёт с ожиданиями сервера.
         */
        val original = SurveyInstanceDto(
            id = "id-1",
            date = "2026-11-21",
            status = "PENDING",
            questionsTotal = 1,
            questionsAnswered = 0,
            questions = listOf(
                SurveyQuestionDto(
                    surveyInstanceQuestionId = "q-1",
                    questionId = "question-1",
                    text = "Вопрос",
                    options = emptyList(),
                    type = "text"
                )
            ),
            surveyType = SurveyType.weekly,
            category = "Сон",
            statusCode = "active",
            startedAt = "2026-11-21T06:00:00Z",
            templateId = "template-7",
            title = "Дневник сна",
            repeatType = "full",
            isFocused = false,
            repeatCycleDays = 7
        )

        val payload = gson.toJson(original)

        /* Имена полей — те же, что и в JSON сервера. */
        assertTrue(payload.contains("\"questionsTotal\":1"))
        assertTrue(payload.contains("\"statusCode\":\"active\""))
        assertTrue(payload.contains("\"startedAt\":\"2026-11-21T06:00:00Z\""))
        assertTrue(payload.contains("\"templateId\":\"template-7\""))
        assertTrue(payload.contains("\"repeatCycleDays\":7"))
        assertTrue(payload.contains("\"surveyType\":\"weekly\""))
        /* null-поля Gson не пишет: кэш не разрастается на пустые ключи. */
        assertFalse(payload.contains("\"questionCode\""))

        val restored = gson.fromJson(payload, SurveyInstanceDto::class.java)

        assertEquals(original, restored)
    }

    @Test
    fun mySurveyItem_parsesAssignedByAndRecommendedTime() {

        /*
         * Ответ `GET api/surveys/mine`: вложенный `assignedBy`,
         * рекомендованное время и несколько nullable-полей.
         */
        val json = """
            {
              "id": "survey-1",
              "templateId": "template-42",
              "assignmentId": "assignment-1",
              "publicId": 123456,
              "title": "Опросник тревожности",
              "description": "Короткий опрос",
              "category": "Неврология",
              "authorName": "Иванов И.И.",
              "access": "public",
              "active": true,
              "status": "PENDING",
              "questions": 12,
              "runs": 3,
              "lastStartedAt": "2026-11-20T06:00:00Z",
              "lastCompletedAt": "2026-11-20T06:10:00Z",
              "assignedBy": { "kind": "clinician", "displayName": "Иванов И.И." },
              "assignedAt": "2026-11-19T08:00:00Z",
              "recommendedTime": "09:00"
            }
        """.trimIndent()

        val dto = gson.fromJson(json, MySurveyItemDto::class.java)

        assertEquals("template-42", dto.templateId)
        assertEquals("assignment-1", dto.assignmentId)
        assertEquals(123456, dto.publicId)
        assertEquals("Иванов И.И.", dto.authorName)
        assertTrue(dto.active)
        assertEquals(12, dto.questions)
        assertEquals(3, dto.runs)
        assertEquals("clinician", dto.assignedBy?.kind)
        assertEquals("Иванов И.И.", dto.assignedBy?.displayName)
        assertEquals("09:00", dto.recommendedTime)
        assertNull(dto.instruction)
    }

    @Test
    fun mySurveyItem_oldServerWithoutOptionalFields_doesNotFail() {

        val dto = gson.fromJson(
            """{ "id": "survey-1", "title": "Опросник" }""",
            MySurveyItemDto::class.java
        )

        assertEquals("survey-1", dto.id)
        assertEquals("Опросник", dto.title)
        assertNull(dto.templateId)
        assertNull(dto.assignedBy)
        assertNull(dto.recommendedTime)
        assertFalse(dto.active)
        assertEquals(0, dto.publicId)
    }

    @Test
    fun errorBody_parsesServerErrorText() {

        /*
         * `ApiErrors` разбирает `{"error":"…"}` в приватный `ServerError`
         * через Gson. В release у этого класса не должно остаться
         * переименованных полей, иначе пациент вместо «Код доступа не
         * найден» увидит «HTTP 404».
         */
        val body = """{ "error": "Код доступа не найден" }"""
            .toResponseBody("application/json".toMediaType())

        val error = HttpException(Response.error<Any>(404, body))

        assertEquals("Код доступа не найден", error.serverErrorText())
    }
}
