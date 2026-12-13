package com.example.healthdiary.feature.home.domain

import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.repository.CachedSurvey
import com.example.healthdiary.feature.home.domain.model.SurveyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/**
 * Раскладка кэша по блокам Главной.
 *
 * Логика вынесена из `HomeViewModel` без изменения поведения — тест
 * фиксирует её правила, потому что по ним пациент видит, что уже
 * сделано и что пропущено.
 */
class HomeSurveyBucketsTest {

    private val today = "2026-11-05"

    init {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Moscow"))
    }

    @Test
    fun `сегодня — незавершённые опросы с наступившей датой`() {
        val buckets = HomeSurveyBuckets.of(
            surveys = listOf(
                survey(id = "today", date = today),
                survey(id = "future", date = "2026-11-09")
            ),
            now = nowAt(today, hour = 10),
            todayIso = today
        )

        assertEquals(listOf("today"), buckets.today.map { it.id })
    }

    @Test
    fun `пройденные уходят из сегодня и попадают в завершённые`() {
        val completedAt = nowAt(today, hour = 9)

        val buckets = HomeSurveyBuckets.of(
            surveys = listOf(
                survey(id = "done", date = today, status = "COMPLETED", completedAt = completedAt)
            ),
            now = nowAt(today, hour = 10),
            todayIso = today
        )

        assertTrue(buckets.today.isEmpty())
        assertEquals(listOf("done"), buckets.completed.map { it.id })
    }

    @Test
    fun `пройденное вчера не висит в завершённых`() {
        val yesterday = "2026-11-04"

        val buckets = HomeSurveyBuckets.of(
            surveys = listOf(
                survey(
                    id = "yesterday",
                    date = yesterday,
                    status = "COMPLETED",
                    completedAt = nowAt(yesterday, hour = 12)
                )
            ),
            now = nowAt(today, hour = 10),
            todayIso = today
        )

        assertTrue(buckets.completed.isEmpty())
    }

    @Test
    fun `истёкший срок и заброшенный опрос попадают в пропущенные`() {
        val buckets = HomeSurveyBuckets.of(
            surveys = listOf(
                // Срок истёк: опрос вчерашний и не завершён.
                survey(id = "expired", date = "2026-11-03"),
                // Заброшен сервером.
                survey(id = "abandoned", date = today, statusCode = "abandoned")
            ),
            now = nowAt(today, hour = 10),
            todayIso = today
        )

        assertEquals(listOf("expired", "abandoned"), buckets.missed.map { it.id })
        assertTrue(buckets.today.isEmpty())
    }

    @Test
    fun `порядок — дата, затем время начала`() {
        val buckets = HomeSurveyBuckets.of(
            surveys = listOf(
                survey(id = "b", date = today, startedAt = "2026-11-05T11:00:00Z"),
                survey(id = "a", date = today, startedAt = "2026-11-05T06:00:00Z"),
                survey(id = "no-time", date = today)
            ),
            now = nowAt(today, hour = 12),
            todayIso = today
        )

        assertEquals(
            listOf("no-time", "a", "b"),
            buckets.ordered.map { it.id }
        )
    }

    @Test
    fun `серия дней считается по всему кэшу, а не только по сегодняшним`() {
        val buckets = HomeSurveyBuckets.of(
            surveys = listOf(
                survey(id = "d1", date = "2026-11-03", status = "COMPLETED",
                    completedAt = nowAt("2026-11-03", hour = 8)),
                survey(id = "d2", date = "2026-11-04", status = "COMPLETED",
                    completedAt = nowAt("2026-11-04", hour = 8)),
                survey(id = "d3", date = today, status = "COMPLETED",
                    completedAt = nowAt(today, hour = 8))
            ),
            now = nowAt(today, hour = 10),
            todayIso = today
        )

        assertEquals(3, buckets.streakDays)
    }

    @Test
    fun `завершённые отсортированы свежими вверх`() {
        val buckets = HomeSurveyBuckets.of(
            surveys = listOf(
                survey(id = "early", date = today, status = "COMPLETED",
                    completedAt = nowAt(today, hour = 8)),
                survey(id = "late", date = today, status = "COMPLETED",
                    completedAt = nowAt(today, hour = 11))
            ),
            now = nowAt(today, hour = 12),
            todayIso = today
        )

        assertEquals(listOf("late", "early"), buckets.completed.map { it.id })
    }

    private fun nowAt(iso: String, hour: Int): Long =
        java.util.Calendar.getInstance().apply {
            time = parseIsoDate(iso)
            set(java.util.Calendar.HOUR_OF_DAY, hour)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun parseIsoDate(iso: String): java.util.Date =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(iso)!!

    private fun survey(
        id: String,
        date: String,
        status: String = "PENDING",
        completedAt: Long? = null,
        statusCode: String? = null,
        startedAt: String? = null
    ) = CachedSurvey(
        id = id,
        date = date,
        status = status,
        surveyType = SurveyType.daily,
        category = "Неврология",
        questionsTotal = 5,
        questionsAnswered = 0,
        availableUntil = null,
        deadlineAt = null,
        questions = emptyList(),
        completedAt = completedAt,
        statusCode = statusCode,
        startedAt = startedAt
    )
}
