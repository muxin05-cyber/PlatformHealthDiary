package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.data.remote.dto.CategoryStatsDto
import com.example.healthdiary.data.remote.dto.DayStatsDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Сериализация снимка статистики.
 *
 * Кэш лежит в prefs, поэтому формат обязан переживать перезапуск и
 * не превращать испорченные данные в «валидный пустой снимок»:
 * пустая статистика на экране читалась бы как «у пациента ничего
 * не было».
 */
class StatisticsSnapshotCodecTest {

    private val snapshot = StatisticsSnapshot(
        accountId = "acc-1",
        monthFromIso = "2026-10-01",
        categories = listOf(
            CategoryStatsDto(
                category = "Неврология",
                categoryCode = "neuro",
                completedDays = 3,
                partialDays = 1,
                missedDays = 2,
                totalDays = 6
            )
        ),
        days = listOf(
            DayStatsDto(
                date = "2026-10-01",
                status = "completed",
                completed = 1,
                total = 1
            ),
            DayStatsDto(date = "2026-10-02", status = "missed", missed = 1)
        ),
        cachedAt = 1_700_000_000_000L
    )

    @Test
    fun `roundtrip keeps all fields`() {

        val decoded = StatisticsSnapshotCodec.decode(
            StatisticsSnapshotCodec.encode(snapshot)
        )

        assertEquals(snapshot, decoded)
    }

    @Test
    fun `empty string is not a snapshot`() {
        assertNull(StatisticsSnapshotCodec.decode(""))
        assertNull(StatisticsSnapshotCodec.decode(null))
        assertNull(StatisticsSnapshotCodec.decode("   "))
    }

    @Test
    fun `broken json is not a snapshot`() {
        assertNull(StatisticsSnapshotCodec.decode("{not json"))
        assertNull(StatisticsSnapshotCodec.decode("[]"))
        assertNull(StatisticsSnapshotCodec.decode("null"))
    }

    @Test
    fun `json without required fields is rejected`() {

        /* Нет месяца — снимок нельзя сопоставить текущему экрану. */
        assertNull(
            StatisticsSnapshotCodec.decode(
                """{"accountId":"acc-1","cachedAt":1700000000000,"version":1}"""
            )
        )

        /* Нет времени сохранения — нечего написать в баннере. */
        assertNull(
            StatisticsSnapshotCodec.decode(
                """{"accountId":"acc-1","monthFromIso":"2026-10-01","version":1}"""
            )
        )

        /* Нет аккаунта — снимок нельзя привязать к профилю. */
        assertNull(
            StatisticsSnapshotCodec.decode(
                """{"monthFromIso":"2026-10-01","cachedAt":1,"version":1}"""
            )
        )
    }

    @Test
    fun `json of another format version is rejected`() {

        assertNull(
            StatisticsSnapshotCodec.decode(
                """{"version":99,"accountId":"acc-1","monthFromIso":"2026-10-01","cachedAt":1}"""
            )
        )
    }

    @Test
    fun `matchesMonth compares only the month`() {

        assertTrue(snapshot.matchesMonth("2026-10-01"))
        assertTrue(!snapshot.matchesMonth("2026-09-01"))
    }

    @Test
    fun `hasData is false for an empty snapshot`() {

        assertTrue(snapshot.hasData)

        val empty = snapshot.copy(categories = emptyList(), days = emptyList())

        assertTrue(!empty.hasData)
    }
}
