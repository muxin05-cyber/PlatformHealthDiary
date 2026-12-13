package com.example.healthdiary.data.remote.dto

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Контракт адаптивного повтора в `SurveyInstanceDto` (миграция 35).
 *
 * Сервер отдаёт `repeatType` (`full` | `focused`) и `isFocused`
 * (boolean). Поля аддитивные: ответ без них (старый сервер, строка
 * кэша прежней версии) не должен ронять разбор и не должен включать
 * бейдж «Короткое прохождение».
 */
class SurveyInstanceRepeatDtoTest {

    private val gson = Gson()

    private fun json(
        extra: String = ""
    ): String = """
        {
          "id": "i1",
          "date": "2026-11-11",
          "status": "PENDING",
          "questionsTotal": 3,
          "questionsAnswered": 0,
          "questions": [],
          "surveyType": "daily",
          "category": "Неврология",
          "templateId": "t1",
          "title": "Дневник"
          $extra
        }
    """.trimIndent()

    @Test
    fun focusedRepeat_mapsTypeAndFlag() {

        val dto = gson.fromJson(
            json(""","repeatType": "focused", "isFocused": true """.trim()),
            SurveyInstanceDto::class.java
        )

        assertEquals("focused", dto.repeatType)
        assertTrue(dto.isFocused)
        assertNull(dto.repeatCycleDays)
    }

    @Test
    fun fullRepeat_mapsFlagFalse() {

        val dto = gson.fromJson(
            json(""","repeatType": "full", "isFocused": false """.trim()),
            SurveyInstanceDto::class.java
        )

        assertEquals("full", dto.repeatType)
        assertFalse(dto.isFocused)
    }

    @Test
    fun oldResponse_withoutRepeatFields_doesNotFail() {

        val dto = gson.fromJson(json(), SurveyInstanceDto::class.java)

        assertNull(dto.repeatType)
        assertFalse(dto.isFocused)
        assertNull(dto.repeatCycleDays)
    }

    @Test
    fun nullIsFocused_readsAsFalse() {

        val dto = gson.fromJson(
            json(""","repeatType": null, "isFocused": null""".trim()),
            SurveyInstanceDto::class.java
        )

        assertNull(dto.repeatType)
        assertFalse(dto.isFocused)
    }

    @Test
    fun repeatCycleDays_isReadFromResponse() {

        val dto = gson.fromJson(
            json(""","repeatType": "focused", "repeatCycleDays": 14""".trim()),
            SurveyInstanceDto::class.java
        )

        assertEquals(14, dto.repeatCycleDays)
    }

    @Test
    fun cycleDaysAlternateName_isAccepted() {

        val dto = gson.fromJson(
            json(""","repeatType": "focused", "cycleDays": 21""".trim()),
            SurveyInstanceDto::class.java
        )

        assertEquals(21, dto.repeatCycleDays)
    }

    @Test
    fun serialization_usesIsFocusedNameWithoutDuplicate() {

        val dto = SurveyInstanceDto(
            id = "i1",
            date = "2026-11-11",
            status = "PENDING",
            questionsTotal = 3,
            questionsAnswered = 0,
            questions = emptyList(),
            surveyType = com.example.healthdiary.feature.home.domain.model
                .SurveyType.daily,
            category = "Неврология",
            repeatType = "focused",
            isFocused = true
        )

        val payload = gson.toJson(dto)

        assertTrue(payload.contains("\"isFocused\":true"))
        assertTrue(payload.contains("\"repeatType\":\"focused\""))
        assertFalse(payload.contains("\"focused\":"))
    }
}
