package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.data.remote.dto.StatisticsHistoryItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * История прохождений: разбор ответа сервера, подписи и порядок.
 *
 * Самое дорогое здесь — подписи. «4 из 10 ответов» и дата
 * прохождения попадают на экран без дальнейшей проверки, поэтому
 * чистые функции проверяются отдельно от Compose
 * ([StatisticsHistoryEntry] и её помощники).
 */
class StatisticsHistoryTest {

    // ── Разбор ответа сервера ───────────────────────────────────────

    @Test
    fun `все поля ответа сервера попадают в запись`() {

        val entry = StatisticsHistoryItemDto(
            templateId = " t-1 ",
            title = "  Дневник головной боли  ",
            category = "Неврология",
            completedAt = "2026-11-05T17:00:00Z",
            answers = 4,
            total = 10,
            status = "COMPLETED",
            removed = false,
            expired = true
        ).toHistoryEntry()

        assertEquals("t-1", entry.templateId)
        assertEquals("Дневник головной боли", entry.title)
        assertEquals("Неврология", entry.categoryLabel)
        assertEquals("2026-11-05T17:00:00Z", entry.completedAtIso)
        assertEquals(4, entry.answers)
        assertEquals(10, entry.total)
        assertFalse(entry.removed)
        assertTrue(entry.expired)
    }

    @Test
    fun `без названия подписью становится категория`() {

        val entry = StatisticsHistoryItemDto(
            title = "   ",
            category = " Кардиология "
        ).toHistoryEntry()

        assertEquals("Кардиология", entry.title)

        /* Категория уже стоит заголовком — второй раз её не печатаем. */
        assertNull(entry.categoryLabel)
    }

    @Test
    fun `без названия и категории остаётся нейтральная подпись`() {

        val entry = StatisticsHistoryItemDto().toHistoryEntry()

        assertEquals("Опрос", entry.title)
        assertNull(entry.templateId)
        assertNull(entry.category)
        assertNull(entry.completedAtIso)
        assertEquals(0, entry.answers)
        assertEquals(0, entry.total)

        /* Поле не пришло — это «не удалён», а не «удалён». */
        assertFalse(entry.removed)

        /* И «не просрочен»: старый сервер не знал поля `expired`. */
        assertFalse(entry.expired)
    }

    @Test
    fun `удалённый опрос помечается`() {

        val entry = StatisticsHistoryItemDto(
            title = "Сон",
            removed = true
        ).toHistoryEntry()

        assertTrue(entry.removed)
    }

    @Test
    fun `просроченный опрос помечается`() {

        val entry = StatisticsHistoryItemDto(
            title = "Сон",
            expired = true
        ).toHistoryEntry()

        assertTrue(entry.expired)
        assertFalse(entry.removed)
    }

    @Test
    fun `опрос может быть и удалён и просрочен`() {

        val entry = StatisticsHistoryItemDto(
            title = "Сон",
            removed = true,
            expired = true
        ).toHistoryEntry()

        assertTrue(entry.removed)
        assertTrue(entry.expired)
    }

    @Test
    fun `отрицательные числа не превращаются в минус на экране`() {

        val entry = StatisticsHistoryItemDto(
            answers = -3,
            total = -10
        ).toHistoryEntry()

        assertEquals(0, entry.answers)
        assertEquals(0, entry.total)
        assertEquals("0 из 0 ответов", entry.answersLabel)
    }

    // ── Подпись «N из M ответов» ────────────────────────────────────

    @Test
    fun `подпись ответов согласует слово с числом вопросов`() {

        assertEquals("4 из 10 ответов", historyAnswersLabel(4, 10))
        assertEquals("1 из 1 ответа", historyAnswersLabel(1, 1))
        assertEquals("3 из 21 ответа", historyAnswersLabel(3, 21))
        assertEquals("5 из 12 ответов", historyAnswersLabel(5, 12))
        assertEquals("0 из 0 ответов", historyAnswersLabel(0, 0))
    }

    @Test
    fun `подпись ответов переживает отрицательные значения`() {

        assertEquals("0 из 0 ответов", historyAnswersLabel(-1, -1))
    }

    @Test
    fun `форма слова для числа вопросов`() {

        assertEquals("ответа", historyAnswersWord(1))
        assertEquals("ответа", historyAnswersWord(21))
        assertEquals("ответов", historyAnswersWord(2))
        assertEquals("ответов", historyAnswersWord(11))
        assertEquals("ответов", historyAnswersWord(14))
        assertEquals("ответов", historyAnswersWord(0))
    }

    // ── Заполненность убрана (v261) ─────────────────────────────────

    @Test
    fun `процента заполненности в истории больше нет`() {

        /*
         * v261: метрика «заполнено на N%» убрана из статистики и
         * истории — в карточке остаётся факт «4 из 10 ответов». Тест
         * фиксирует, что подпись считается по ответам и вопросам, а
         * процента в модели нет вовсе (он бы снова появился в UI).
         */
        val half = StatisticsHistoryItemDto(answers = 5, total = 10).toHistoryEntry()
        assertEquals("5 из 10 ответов", half.answersLabel)

        val full = StatisticsHistoryItemDto(answers = 10, total = 10).toHistoryEntry()
        assertEquals("10 из 10 ответов", full.answersLabel)

        val noQuestions = StatisticsHistoryItemDto(answers = 0, total = 0).toHistoryEntry()
        assertEquals("0 из 0 ответов", noQuestions.answersLabel)
    }

    @Test
    fun `больше ответов чем вопросов не ломает подпись`() {

        val broken = StatisticsHistoryItemDto(answers = 12, total = 10).toHistoryEntry()

        /* В подписи — как пришло с сервера: цифры не переписываем. */
        assertEquals("12 из 10 ответов", broken.answersLabel)
    }

    // ── Дата прохождения ────────────────────────────────────────────

    @Test
    fun `дата прохождения выводится без времени`() {

        /*
         * Пояс устройства в тестах неизвестен, поэтому ожидаемое
         * значение считается тем же способом: UTC-момент в зоне
         * устройства (как в DateFormatsTest).
         */
        val expected = SimpleDateFormat("dd.MM.yyyy", Locale.US)
            .format(
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse("2026-11-05T12:00:00Z")!!
            )

        assertEquals(expected, historyDateLabel("2026-11-05T12:00:00Z"))
        assertEquals(expected, historyDateLabel("2026-11-05T12:00:00.123456Z"))
    }

    @Test
    fun `дата без времени уже готова к показу`() {

        assertEquals("05.11.2026", historyDateLabel("2026-11-05"))
        assertEquals("05.11.2026", historyDateLabel(" 2026-11-05 "))
    }

    @Test
    fun `момент без секунд разбирается как полный`() {

        /*
         * Так историю форматирует сервер: `ISO_OFFSET_DATE_TIME`
         * опускает нулевые секунды и доли. Без достройки «ss» дата
         * пропала бы из карточки целиком.
         */
        assertEquals(
            historyDateLabel("2026-10-24T09:00:00+03:00"),
            historyDateLabel("2026-10-24T09:00+03:00")
        )

        assertEquals(
            historyDateLabel("2026-10-24T09:00:00+03:00"),
            historyDateLabel("2026-10-24T09:00:07+03:00")
        )

        assertEquals(
            historyDateLabel("2026-10-24T09:00:00+03:00"),
            historyDateLabel("2026-10-24T09:00:07.123456+03:00")
        )

        assertEquals(
            historyDateLabel("2026-11-05T12:00:00Z"),
            historyDateLabel("2026-11-05T12:00Z")
        )
    }

    @Test
    fun `смещение момента не портится достройкой секунд`() {

        /*
         * «+03:00» тоже похоже на «минуты:секунды»: шаблон без якоря
         * дописал бы смещению лишние «:00» и дата уехала бы.
         */
        val expected = historyDateLabel("2026-10-24T09:00:00+03:00")

        assertEquals(expected, historyDateLabel("2026-10-24T09:00+03:00"))
        assertEquals(expected, historyDateLabel("2026-10-24T09:00+0300"))
        assertEquals(expected, historyDateLabel("2026-10-24T06:00:00Z"))
    }

    @Test
    fun `нераспознанная дата не печатается`() {

        assertEquals("", historyDateLabel(null))
        assertEquals("", historyDateLabel(""))
        assertEquals("", historyDateLabel("   "))
        assertEquals("", historyDateLabel("не дата"))
    }

    // ── Период прохождения ──────────────────────────────────────────

    @Test
    fun `период считается по минимальной и максимальной дате`() {

        assertEquals(
            "Период: ${historyDateLabel("2026-10-01T12:00:00Z")} — " +
                    historyDateLabel("2026-11-05T12:00:00Z"),
            historyPeriodLabel(
                listOf(
                    "2026-11-05T12:00:00Z",
                    "2026-10-01T12:00:00Z",
                    "2026-10-20T12:00:00Z"
                )
            )
        )
    }

    @Test
    fun `период одной даты печатается без тире`() {

        assertEquals("Период: 05.11.2026", historyPeriodLabel(listOf("2026-11-05")))

        /*
         * Две записи одного дня — одна дата: вторая строка «— 05.11.2026»
         * только дублировала бы первую.
         */
        assertEquals(
            "Период: 05.11.2026",
            historyPeriodLabel(listOf("2026-11-05", "2026-11-05"))
        )
    }

    @Test
    fun `период пропускает пустые и нераспознанные даты`() {

        assertEquals(
            "Период: 05.11.2026",
            historyPeriodLabel(listOf(null, "", "   ", "не дата", "2026-11-05"))
        )
    }

    @Test
    fun `без разобранных дат период пустой`() {

        assertEquals("", historyPeriodLabel(emptyList()))
        assertEquals("", historyPeriodLabel(listOf(null, "", "не дата")))
    }

    // ── Порядок ─────────────────────────────────────────────────────

    @Test
    fun `свежие прохождения выше`() {

        val old = StatisticsHistoryItemDto(
            templateId = "t-1",
            title = "Сон",
            completedAt = "2026-10-01T12:00:00Z"
        ).toHistoryEntry()

        val fresh = StatisticsHistoryItemDto(
            templateId = "t-1",
            title = "Сон",
            completedAt = "2026-11-05T12:00:00Z"
        ).toHistoryEntry()

        assertEquals(listOf(fresh, old), sortHistory(listOf(old, fresh)))
    }

    @Test
    fun `записи без даты уходят вниз`() {

        val dated = StatisticsHistoryItemDto(
            templateId = "t-1",
            title = "Сон",
            completedAt = "2026-10-01T12:00:00Z"
        ).toHistoryEntry()

        val undated = StatisticsHistoryItemDto(
            templateId = "t-2",
            title = "Питание"
        ).toHistoryEntry()

        assertEquals(listOf(dated, undated), sortHistory(listOf(undated, dated)))
    }

    @Test
    fun `одинаковая дата упорядочивается по названию`() {

        val sleep = StatisticsHistoryItemDto(
            templateId = "t-1",
            title = "Сон",
            completedAt = "2026-10-01T12:00:00Z"
        ).toHistoryEntry()

        val nutrition = StatisticsHistoryItemDto(
            templateId = "t-2",
            title = "Питание",
            completedAt = "2026-10-01T12:00:00Z"
        ).toHistoryEntry()

        assertEquals(
            listOf(nutrition, sleep),
            sortHistory(listOf(sleep, nutrition))
        )
    }

    @Test
    fun `порядок считается по моменту а не по строке`() {

        /*
         * Ночь перевода часов: 00:30+03:00 — это 21:30Z, а
         * 01:00+04:00 — 21:00Z. По строке вторая «позже», по времени —
         * раньше. Сверху должно быть то, что проходили позже.
         */
        val later = StatisticsHistoryItemDto(
            templateId = "t-1",
            title = "Сон",
            completedAt = "2026-10-25T00:30+03:00"
        ).toHistoryEntry()

        val earlier = StatisticsHistoryItemDto(
            templateId = "t-2",
            title = "Сон",
            completedAt = "2026-10-25T01:00+04:00"
        ).toHistoryEntry()

        assertEquals(listOf(later, earlier), sortHistory(listOf(earlier, later)))
    }

    @Test
    fun `момент прохождения считается по смещению`() {

        assertEquals(
            historyEpochMillis("2026-10-25T00:30+03:00"),
            historyEpochMillis("2026-10-24T21:30Z")
        )

        /* Дата без времени — конец дня: день уже прошёл. */
        assertNotNull(historyEpochMillis("2026-11-05"))

        assertNull(historyEpochMillis(null))
        assertNull(historyEpochMillis(""))
        assertNull(historyEpochMillis("не дата"))
    }

    // ── Кэш ─────────────────────────────────────────────────────────

    @Test
    fun `кэш истории переживает кодирование и декодирование`() {

        val cache = StatisticsHistoryCache(
            entries = listOf(
                StatisticsHistoryItemDto(
                    templateId = "t-1",
                    title = "Сон",
                    category = "Неврология",
                    completedAt = "2026-11-05T17:00:00Z",
                    answers = 4,
                    total = 10,
                    removed = true,
                    expired = true
                ).toHistoryEntry()
            )
        )

        assertEquals(
            cache,
            StatisticsHistoryCodec.decode(StatisticsHistoryCodec.encode(cache))
        )
    }

    @Test
    fun `повреждённая запись кэша не роняет раздел`() {

        assertNull(StatisticsHistoryCodec.decode(null))
        assertNull(StatisticsHistoryCodec.decode(""))
        assertNull(StatisticsHistoryCodec.decode("   "))
        assertNull(StatisticsHistoryCodec.decode("не json"))
        assertNull(StatisticsHistoryCodec.decode("[]"))
        assertNull(StatisticsHistoryCodec.decode("null"))
    }

    @Test
    fun `запись другой версии формата отбрасывается`() {

        assertNull(
            StatisticsHistoryCodec.decode(
                """{"version":99,"entries":[]}"""
            )
        )
    }

    @Test
    fun `запись без списка прохождений отбрасывается`() {

        assertNull(
            StatisticsHistoryCodec.decode("""{"version":1}""")
        )
    }

    @Test
    fun `пустая история — валидный кэш`() {

        assertEquals(
            StatisticsHistoryCache(),
            StatisticsHistoryCodec.decode(
                StatisticsHistoryCodec.encode(StatisticsHistoryCache())
            )
        )
    }

    @Test
    fun `битые поля записи кэша заменяются безопасными`() {

        val json = """
            {
              "version": 1,
              "entries": [
                {
                  "templateId": null,
                  "title": "",
                  "category": "Неврология",
                  "completedAt": null,
                  "answers": -2,
                  "total": 0,
                  "removed": true
                }
              ]
            }
        """.trimIndent()

        val entry = StatisticsHistoryCodec.decode(json)?.entries?.single()

        assertEquals("Неврология", entry?.title)
        assertEquals(0, entry?.answers)
        assertEquals("", entry?.dateLabel)
        assertTrue(entry?.removed == true)

        /* Поля `expired` в старой записи нет — значит «не просрочен». */
        assertFalse(entry?.expired == true)
    }

    @Test
    fun `старая запись кэша без expired разбирается как непросроченная`() {

        val json = """
            {
              "version": 1,
              "entries": [
                {
                  "templateId": "t-1",
                  "title": "Сон",
                  "completedAt": "2026-11-05T17:00:00Z",
                  "answers": 2,
                  "total": 2,
                  "removed": true
                }
              ]
            }
        """.trimIndent()

        val entry = StatisticsHistoryCodec.decode(json)?.entries?.single()

        assertTrue(entry?.removed == true)
        assertFalse(entry?.expired == true)
    }
}
