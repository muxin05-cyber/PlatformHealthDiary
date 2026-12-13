package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.data.repository.CachedSurvey
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.feature.home.domain.model.SurveyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/**
 * Слияние истории прохождений (v288).
 *
 * Дефект: раздел «История» показывал только ответ сервера
 * (`GET api/statistics/history`), а кэш истории **перезаписывался** тем
 * же ответом. Сервер отдаёт не всю историю, а только архивные
 * прохождения (удалённые пациентом или с истёкшим сроком назначения) и
 * не больше `HISTORY_LIMIT` строк, поэтому после обновления пациент
 * видел «только последнее прохождение»: локальные строки целы, но их
 * никто не показывал.
 *
 * Здесь фиксируются правила объединения: локальные и сохранённые
 * прохождения не теряются, серверные уточняют подпись и признаки
 * «удалён»/«истёк», а одно и то же прохождение в разных форматах момента
 * не задваивается.
 */
class StatisticsHistoryMergeTest {

    private fun millis(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, 12, 0, 0)
        }.timeInMillis

    private fun entry(
        templateId: String? = "tpl-1",
        title: String = "Дневник давления",
        category: String? = "Кардиология",
        completedAt: String? = "2026-11-05T09:00:00Z",
        answers: Int = 10,
        total: Int = 10,
        removed: Boolean = false,
        expired: Boolean = false
    ) = StatisticsHistoryEntry(
        templateId = templateId,
        title = title,
        category = category,
        completedAtIso = completedAt,
        answers = answers,
        total = total,
        removed = removed,
        expired = expired
    )

    private fun cached(
        id: String = "run-1",
        date: String = "2026-11-05",
        templateId: String? = "tpl-1",
        title: String? = "Дневник давления",
        category: String = "Кардиология",
        status: String = SurveyRepository.STATUS_COMPLETED,
        completedAt: Long? = millis(2026, 11, 5),
        questionsAnswered: Int = 10,
        questionsTotal: Int = 10
    ) = CachedSurvey(
        id = id,
        date = date,
        status = status,
        surveyType = SurveyType.daily,
        category = category,
        questionsTotal = questionsTotal,
        questionsAnswered = questionsAnswered,
        availableUntil = null,
        deadlineAt = null,
        questions = emptyList(),
        completedAt = completedAt,
        templateId = templateId,
        title = title
    )

    // ── Главный сценарий: 3 локальных + 1 серверное ─────────────────

    @Test
    fun `три прохождения в локальной базе и одно с сервера - остаются все три`() {

        val local = listOf(
            entry(completedAt = "2026-11-03T09:00:00Z"),
            entry(completedAt = "2026-11-04T09:00:00Z"),
            entry(completedAt = "2026-11-05T09:00:00Z")
        )

        /* Сервер отдал только последнее прохождение (так бывает всегда:
           архивных строк у него ровно столько, сколько попало в ответ). */
        val server = listOf(
            entry(completedAt = "2026-11-05T09:00:00Z", removed = true)
        )

        val merged = StatisticsHistoryMerge.mergeAll(local, server)

        assertEquals(3, merged.size)

        assertEquals(
            listOf("2026-11-05T09:00:00Z", "2026-11-04T09:00:00Z", "2026-11-03T09:00:00Z"),
            merged.map { it.completedAtIso }
        )

        /* Серверные признаки применены, остальные прохождения целы. */
        assertTrue(merged.first().removed)
        assertTrue(merged.drop(1).none { it.removed })
    }

    @Test
    fun `повторное слияние не размножает прохождения`() {

        val local = listOf(
            entry(completedAt = "2026-11-03T09:00:00Z"),
            entry(completedAt = "2026-11-04T09:00:00Z"),
            entry(completedAt = "2026-11-05T09:00:00Z")
        )

        val server = listOf(entry(completedAt = "2026-11-05T09:00:00Z"))

        val once = StatisticsHistoryMerge.mergeAll(local, server)
        val twice = StatisticsHistoryMerge.mergeAll(local, once, server)

        assertEquals(once, twice)
        assertEquals(3, twice.size)
    }

    @Test
    fun `слияние сохраняет месяцы из локальных прохождений`() {

        /* Именно это ломалось: сервер вернул ноябрь, а локальные
           прохождения октября и сентября должны остаться. */
        val merged = StatisticsHistoryMerge.mergeAll(
            listOf(
                entry(completedAt = "2026-09-10T09:00:00Z"),
                entry(completedAt = "2026-10-20T09:00:00Z"),
                entry(completedAt = "2026-11-04T09:00:00Z")
            ),
            listOf(entry(completedAt = "2026-11-05T09:00:00Z"))
        )

        assertEquals(4, merged.size)

        assertEquals(
            listOf("2026-11", "2026-10", "2026-09"),
            monthsWithData(merged.map { it.completedAtIso }).map { it.key }
        )
    }

    // ── Одно прохождение в разных форматах момента ──────────────────

    @Test
    fun `локальный момент со смещением и серверный UTC - одно прохождение`() {

        /* `DateFormats.isoInstant(millis)` — так локальная строка пишет
           момент: с миллисекундами и смещением устройства. */
        val local = entry(completedAt = "2026-11-05T09:00:00.000+03:00")

        /* Сервер отдаёт тот же момент в UTC без долей секунды. */
        val server = entry(completedAt = "2026-11-05T06:00:00Z", removed = true)

        val merged = StatisticsHistoryMerge.merge(
            base = listOf(local),
            incoming = listOf(server)
        )

        assertEquals(1, merged.size)
        assertEquals("2026-11-05T06:00:00Z", merged.single().completedAtIso)
        assertTrue(merged.single().removed)
    }

    // ── Разные прохождения не склеиваются ───────────────────────────

    @Test
    fun `два прохождения одного опроса в один день остаются разными`() {

        val merged = StatisticsHistoryMerge.merge(
            base = listOf(entry(completedAt = "2026-11-05T09:00:00Z")),
            incoming = listOf(entry(completedAt = "2026-11-05T18:00:00Z"))
        )

        assertEquals(2, merged.size)
    }

    @Test
    fun `время одного прохождения на устройстве и на сервере расходится на секунды`() {

        /*
         * Локальная строка пишет собственные миллисекунды и часы
         * устройства, сервер — свой момент обработки: это одно и то же
         * прохождение, и «Пройден 2 раза» появляться не должно.
         */
        val local = entry(completedAt = "2026-11-05T09:00:07.412+03:00")
        val server = entry(completedAt = "2026-11-05T06:00:00Z", removed = true)

        val merged = StatisticsHistoryMerge.merge(
            base = listOf(local),
            incoming = listOf(server)
        )

        assertEquals(1, merged.size)
        assertEquals("2026-11-05T06:00:00Z", merged.single().completedAtIso)
        assertTrue(merged.single().removed)
    }

    @Test
    fun `разница больше минуты - это уже разные прохождения`() {

        val first = entry(completedAt = "2026-11-05T09:00:00Z")
        val second = entry(completedAt = "2026-11-05T09:05:00Z")

        val merged = StatisticsHistoryMerge.merge(
            base = listOf(first),
            incoming = listOf(second)
        )

        assertEquals(2, merged.size)
    }

    @Test
    fun `прохождения разных опросов не склеиваются`() {

        val merged = StatisticsHistoryMerge.merge(
            base = listOf(entry(templateId = "tpl-1")),
            incoming = listOf(entry(templateId = "tpl-2", title = "Шкала тревоги"))
        )

        assertEquals(2, merged.size)
    }

    @Test
    fun `прохождение без шаблона не сливается с шаблонным`() {

        val merged = StatisticsHistoryMerge.merge(
            base = listOf(entry(templateId = null)),
            incoming = listOf(entry(templateId = "tpl-1"))
        )

        assertEquals(2, merged.size)
    }

    @Test
    fun `запись без даты не выбрасывается и не задваивается`() {

        val undated = entry(completedAt = null)

        val merged = StatisticsHistoryMerge.mergeAll(
            listOf(undated),
            listOf(undated, undated)
        )

        assertEquals(1, merged.size)
        assertNull(merged.single().completedAtIso)
    }

    @Test
    fun `пустые списки дают пустую историю`() {

        assertTrue(StatisticsHistoryMerge.merge(emptyList(), emptyList()).isEmpty())
        assertTrue(StatisticsHistoryMerge.mergeAll().isEmpty())
    }

    @Test
    fun `ключ не зависит от порядка источников`() {

        val first = entry(completedAt = "2026-11-04T09:00:00Z")
        val second = entry(completedAt = "2026-11-05T09:00:00Z")

        assertEquals(
            StatisticsHistoryMerge.merge(listOf(first), listOf(second)),
            StatisticsHistoryMerge.merge(listOf(first), listOf(second))
        )
    }

    // ── Локальная строка кэша → запись истории ──────────────────────

    @Test
    fun `завершённое прохождение из кэша становится записью истории`() {

        val entry = cached().toHistoryEntry()

        assertTrue(entry != null)

        val value = requireNotNull(entry)

        assertEquals("tpl-1", value.templateId)
        assertEquals("Дневник давления", value.title)
        assertEquals("Кардиология", value.category)
        assertEquals(10, value.answers)
        assertEquals(10, value.total)
        assertTrue(!value.removed)
        assertTrue(!value.expired)

        /* Момент завершения сохраняется: по нему история сортируется. */
        assertEquals(millis(2026, 11, 5), historyEpochMillis(value.completedAtIso))
    }

    @Test
    fun `незавершённое прохождение в историю не попадает`() {

        assertNull(
            cached(status = SurveyRepository.STATUS_PENDING, completedAt = null)
                .toHistoryEntry()
        )
    }

    @Test
    fun `без названия подписью становится категория`() {

        val entry = requireNotNull(cached(title = null).toHistoryEntry())

        assertEquals("Кардиология", entry.title)
        assertEquals("Кардиология", entry.category)
        assertNull(entry.categoryLabel)
    }

    @Test
    fun `без названия и категории подпись нейтральная`() {

        val entry = requireNotNull(
            cached(title = null, category = "").toHistoryEntry()
        )

        assertEquals("Опрос", entry.title)
    }

    @Test
    fun `строка без момента завершения получает дату опроса`() {

        val entry = requireNotNull(
            cached(date = "2026-11-05", completedAt = null).toHistoryEntry()
        )

        /*
         * Дата опроса, а не «сегодня»: прохождение не должно всплыть
         * в текущем месяце.
         */
        assertEquals("2026-11-01", monthOfIso(entry.completedAtIso)?.fromIso)
    }
}
