package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.data.remote.dto.StatisticsHistoryItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Группировка истории по опросу и карточка раздела.
 *
 * Новая версия сервера присылает в историю только опросы, которые
 * больше не актуальны: удалённые пациентом или с истёкшим сроком.
 * Проверяется всё, что видно на карточке: сколько раз пройден, период
 * прохождения, плашка статуса и отбор в раздел — активные опросы в
 * историю не попадают, даже если старый сервер их всё же прислал.
 */
class StatisticsHistoryGroupTest {

    private fun entry(
        templateId: String?,
        title: String,
        category: String? = null,
        completedAt: String? = null,
        removed: Boolean = false,
        expired: Boolean = false
    ): StatisticsHistoryEntry = StatisticsHistoryItemDto(
        templateId = templateId,
        title = title,
        category = category,
        completedAt = completedAt,
        removed = removed,
        expired = expired
    ).toHistoryEntry()

    // ── Группировка ─────────────────────────────────────────────────

    @Test
    fun `несколько прохождений одного опроса собираются в одну карточку`() {

        val older = entry("t-1", "Сон", completedAt = "2026-10-01T12:00:00Z")
        val newer = entry("t-1", "Сон", completedAt = "2026-11-05T12:00:00Z")

        val groups = groupHistory(listOf(older, newer))

        assertEquals(1, groups.size)
        assertEquals("t-1", groups.single().templateId)
        assertEquals(2, groups.single().runCount)
        assertEquals(listOf(newer, older), groups.single().runs)
    }

    @Test
    fun `разные опросы дают разные карточки`() {

        val sleep = entry("t-1", "Сон", completedAt = "2026-11-05T12:00:00Z")
        val food = entry("t-2", "Питание", completedAt = "2026-11-04T12:00:00Z")

        val groups = groupHistory(listOf(sleep, food))

        assertEquals(2, groups.size)
        assertEquals(listOf("t-1", "t-2"), groups.map { it.templateId })
    }

    @Test
    fun `карточки идут по последнему прохождению - новые сверху`() {

        val sleepOld = entry("t-1", "Сон", completedAt = "2026-10-01T12:00:00Z")
        val sleepNew = entry("t-1", "Сон", completedAt = "2026-11-06T12:00:00Z")
        val food = entry("t-2", "Питание", completedAt = "2026-11-05T12:00:00Z")

        val groups = groupHistory(listOf(sleepOld, food, sleepNew))

        assertEquals(listOf("t-1", "t-2"), groups.map { it.templateId })
        assertEquals("2026-11-06T12:00:00Z", groups.first().lastCompletedAtIso)
    }

    @Test
    fun `удалённый и текущий опрос не смешиваются в одну карточку`() {

        val current = entry("t-1", "Сон", completedAt = "2026-11-05T12:00:00Z", removed = false)
        val removed = entry("t-1", "Сон", completedAt = "2026-11-06T12:00:00Z", removed = true)

        val groups = groupHistory(listOf(current, removed))

        assertEquals(2, groups.size)
        assertEquals(listOf(true, false), groups.map { it.removed })
    }

    @Test
    fun `прохождения просроченного опроса собираются в одну карточку`() {

        val older = entry("t-1", "Сон", completedAt = "2026-10-01T12:00:00Z", expired = true)
        val newer = entry("t-1", "Сон", completedAt = "2026-11-05T12:00:00Z", expired = true)

        val group = groupHistory(listOf(older, newer)).single()

        assertEquals(2, group.runCount)
        assertTrue(group.expired)
        assertFalse(group.removed)
    }

    @Test
    fun `если просрочено хотя бы одно прохождение - просрочен весь опрос`() {

        /*
         * Один и тот же опрос не может быть и активным, и просроченным
         * — так ответить может только несогласованный сервер. Тогда
         * карточка показывает статус «просрочен», а не теряет признак.
         */
        val active = entry("t-1", "Сон", completedAt = "2026-10-01T12:00:00Z")
        val expired = entry("t-1", "Сон", completedAt = "2026-11-05T12:00:00Z", expired = true)

        val group = groupHistory(listOf(active, expired)).single()

        assertEquals(2, group.runCount)
        assertTrue(group.expired)
    }

    @Test
    fun `записи без шаблона не группируются`() {

        val first = entry(null, "Сон", completedAt = "2026-11-05T12:00:00Z", expired = true)
        val second = entry(null, "Сон", completedAt = "2026-11-06T12:00:00Z", expired = true)

        val groups = groupHistory(listOf(first, second))

        assertEquals(2, groups.size)
    }

    // ── Плашка статуса ──────────────────────────────────────────────

    @Test
    fun `у удалённого опроса плашка удаления`() {

        val group = groupHistory(
            listOf(entry("t-1", "Сон", removed = true))
        ).single()

        assertEquals("Удалён из «Моих опросов»", group.statusLabel)
        assertTrue(group.isInactive)
    }

    @Test
    fun `у просроченного опроса плашка срока`() {

        val group = groupHistory(
            listOf(entry("t-1", "Сон", expired = true))
        ).single()

        assertEquals("Срок прохождения истёк", group.statusLabel)
        assertTrue(group.isInactive)
    }

    @Test
    fun `удаление важнее просрочки в подписи`() {

        /*
         * Опрос может быть и удалён, и просрочен. Приоритет у действия
         * пациента: «Удалён из «Моих опросов»».
         */
        assertEquals(
            "Удалён из «Моих опросов»",
            historyStatusLabel(removed = true, expired = true)
        )
        assertEquals(
            "Срок прохождения истёк",
            historyStatusLabel(removed = false, expired = true)
        )
        assertEquals(
            "Удалён из «Моих опросов»",
            historyStatusLabel(removed = true, expired = false)
        )
        assertNull(historyStatusLabel(removed = false, expired = false))
    }

    @Test
    fun `у активного опроса плашки нет`() {

        val group = groupHistory(
            listOf(entry("t-1", "Сон", completedAt = "2026-11-05T12:00:00Z"))
        ).single()

        assertNull(group.statusLabel)
        assertFalse(group.isInactive)
    }

    // ── Период прохождения ──────────────────────────────────────────

    @Test
    fun `период считается от самой ранней до самой поздней даты`() {

        val earliest = entry("t-1", "Сон", completedAt = "2026-10-01T12:00:00Z", expired = true)
        val latest = entry("t-1", "Сон", completedAt = "2026-11-05T12:00:00Z", expired = true)

        val group = groupHistory(listOf(latest, earliest)).single()

        assertEquals(
            "Период: ${historyDateLabel("2026-10-01T12:00:00Z")} — " +
                    historyDateLabel("2026-11-05T12:00:00Z"),
            group.periodLabel
        )
    }

    @Test
    fun `одно прохождение показывает одну дату без тире`() {

        val group = groupHistory(
            listOf(
                entry(
                    "t-1",
                    "Сон",
                    completedAt = "2026-11-05T12:00:00Z",
                    expired = true
                )
            )
        ).single()

        assertEquals(
            "Период: ${historyDateLabel("2026-11-05T12:00:00Z")}",
            group.periodLabel
        )

        /* Одинаковые даты в разных моментах — тоже одна дата. */
        val sameDay = groupHistory(
            listOf(
                entry("t-2", "Сон", completedAt = "2026-11-05T08:00:00Z", expired = true),
                entry("t-2", "Сон", completedAt = "2026-11-05T19:00:00Z", expired = true)
            )
        ).single()

        assertEquals(
            "Период: ${historyDateLabel("2026-11-05T08:00:00Z")}",
            sameDay.periodLabel
        )
    }

    @Test
    fun `период без дат не печатается`() {

        val group = groupHistory(
            listOf(entry("t-1", "Сон", completedAt = null, removed = true))
        ).single()

        assertEquals("", group.periodLabel)
    }

    @Test
    fun `нераспознанная дата не мешает периоду`() {

        val group = groupHistory(
            listOf(
                entry("t-1", "Сон", completedAt = "не дата", expired = true),
                entry("t-1", "Сон", completedAt = "2026-11-05T12:00:00Z", expired = true)
            )
        ).single()

        assertEquals(
            "Период: ${historyDateLabel("2026-11-05T12:00:00Z")}",
            group.periodLabel
        )
    }

    // ── Отбор в раздел «История» ────────────────────────────────────

    @Test
    fun `в историю не попадают активные опросы`() {

        val active = entry("t-1", "Сон", completedAt = "2026-11-05T12:00:00Z")
        val removed = entry("t-2", "Питание", completedAt = "2026-11-04T12:00:00Z", removed = true)

        val groups = inactiveHistoryGroups(listOf(active, removed))

        assertEquals(listOf("t-2"), groups.map { it.templateId })
    }

    @Test
    fun `в историю попадают и удалённые и просроченные опросы`() {

        val removed = entry("t-1", "Сон", completedAt = "2026-11-05T12:00:00Z", removed = true)
        val expired = entry("t-2", "Питание", completedAt = "2026-11-04T12:00:00Z", expired = true)

        val groups = inactiveHistoryGroups(listOf(removed, expired))

        assertEquals(listOf("t-1", "t-2"), groups.map { it.templateId })
    }

    @Test
    fun `старый сервер без expired оставляет только удалённые опросы`() {

        /*
         * Старый сервер отдавал всю историю и поля `expired` не знал:
         * в разделе остаются только карточки с `removed = true`.
         */
        val active = entry("t-1", "Сон", completedAt = "2026-11-05T12:00:00Z")
        val removed = entry("t-2", "Питание", completedAt = "2026-11-04T12:00:00Z", removed = true)
        val unknown = entry("t-3", "Давление", completedAt = "2026-11-03T12:00:00Z")

        val groups = inactiveHistoryGroups(listOf(active, removed, unknown))

        assertEquals(listOf("t-2"), groups.map { it.templateId })
    }

    @Test
    fun `отбор сохраняет порядок карточек`() {

        val newerRemoved = entry("t-1", "Сон", completedAt = "2026-11-06T12:00:00Z", removed = true)
        val active = entry("t-2", "Питание", completedAt = "2026-11-07T12:00:00Z")
        val olderExpired = entry("t-3", "Давление", completedAt = "2026-11-01T12:00:00Z", expired = true)

        val groups = inactiveHistoryGroups(listOf(active, olderExpired, newerRemoved))

        assertEquals(listOf("t-1", "t-3"), groups.map { it.templateId })
    }

    @Test
    fun `пустой список даёт пустую историю`() {

        assertTrue(inactiveHistoryGroups(emptyList()).isEmpty())
    }

    // ── Подписи карточки ────────────────────────────────────────────

    @Test
    fun `подпись числа прохождений склоняет слово раз`() {

        assertEquals("Пройден 1 раз", historyRunsLabel(1))
        assertEquals("Пройден 2 раза", historyRunsLabel(2))
        assertEquals("Пройден 5 раз", historyRunsLabel(5))
        assertEquals("Пройден 11 раз", historyRunsLabel(11))
        assertEquals("Пройден 21 раз", historyRunsLabel(21))
        assertEquals("Пройден 0 раз", historyRunsLabel(0))
    }

    @Test
    fun `подпись числа прохождений переживает отрицательные значения`() {

        assertEquals("Пройден 0 раз", historyRunsLabel(-1))
    }

    @Test
    fun `категория не повторяет название`() {

        val group = groupHistory(
            listOf(entry("t-1", "Сон", category = "Сон", completedAt = "2026-11-05T12:00:00Z"))
        ).single()

        assertEquals(null, group.categoryLabel)
    }
}
