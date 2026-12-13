package com.example.healthdiary.feature.surveys.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Нужно ли догружать определения опросов после чтения назначений.
 *
 * От этого зависит офлайн-сценарий: если определение (вопросы) не
 * закэшировано, пациент, открывший приложение без интернета, видит
 * «Прохождение не готово» вместо анкеты.
 */
class SurveyPrefetchTest {

    private fun item(
        templateId: String? = "tpl-1",
        category: String = "Сон",
        questions: Int = 5,
        active: Boolean = true,
        lastStartedAt: String? = null
    ) = MySurveyItem(
        id = templateId ?: "item-1",
        templateId = templateId,
        publicId = 1,
        title = "Опрос",
        description = null,
        category = category,
        authorName = null,
        access = MySurveyItem.ACCESS_PUBLIC,
        active = active,
        status = if (active) "PENDING" else "COMPLETED",
        questions = questions,
        runs = 0,
        lastStartedAt = lastStartedAt,
        lastCompletedAt = null
    )

    private fun cached(
        id: String = "instance-1",
        templateId: String? = "tpl-1",
        category: String = "Сон",
        questionsTotal: Int = 5,
        statusCode: String? = "active",
        status: String = "PENDING",
        startedAt: String? = null
    ) = SurveyInstanceCandidate(
        id = id,
        templateId = templateId,
        category = category,
        questionsTotal = questionsTotal,
        statusCode = statusCode,
        status = status,
        date = "2026-11-20",
        startedAt = startedAt
    )

    @Test
    fun `пустой кэш требует загрузки`() {

        assertTrue(SurveyPrefetch.needsRefresh(listOf(item()), emptyList()))
    }

    @Test
    fun `незавершённое прохождение в кэше - загрузка не нужна`() {

        assertFalse(SurveyPrefetch.needsRefresh(listOf(item()), listOf(cached())))
    }

    @Test
    fun `только завершённое прохождение в кэше - нужна загрузка`() {

        val completed = cached(statusCode = "completed", status = "COMPLETED")

        assertTrue(
            "активный опрос не может опираться на завершённое прохождение",
            SurveyPrefetch.needsRefresh(listOf(item()), listOf(completed))
        )
    }

    @Test
    fun `заброшенное прохождение не считается готовым`() {

        val abandoned = cached(statusCode = "abandoned")

        assertTrue(SurveyPrefetch.needsRefresh(listOf(item()), listOf(abandoned)))
    }

    @Test
    fun `нет активных опросов - загрузка не нужна`() {

        assertFalse(
            SurveyPrefetch.needsRefresh(
                items = listOf(item(active = false)),
                cached = emptyList()
            )
        )
    }

    @Test
    fun `чужой шаблон в кэше не закрывает потребность`() {

        val otherTemplate = cached(id = "instance-2", templateId = "tpl-2", category = "Сон")

        assertTrue(
            SurveyPrefetch.needsRefresh(listOf(item(templateId = "tpl-1")), listOf(otherTemplate))
        )
    }

    @Test
    fun `старый сервер без templateId подбирается по категории и числу вопросов`() {

        val legacyCache = cached(templateId = null, category = "Сон", questionsTotal = 5)

        assertFalse(
            SurveyPrefetch.needsRefresh(
                items = listOf(item(templateId = null)),
                cached = listOf(legacyCache)
            )
        )
    }

    @Test
    fun `несколько опросов - достаточно одного без прохождения`() {

        val first = item(templateId = "tpl-1")
        val second = item(templateId = "tpl-2", category = "Активность")

        assertTrue(
            SurveyPrefetch.needsRefresh(
                items = listOf(first, second),
                cached = listOf(cached(templateId = "tpl-1"))
            )
        )
    }
}
