package com.example.healthdiary.feature.surveys.domain

/**
 * Прохождение одного опроса из локального кэша.
 *
 * С v179 сервер отдаёт `templateId` и в «Моих опросах»
 * (`GET api/surveys/mine`), и в прохождениях (`GET api/surveys`), поэтому
 * связь «опрос из «Моих опросов» → его прохождение» восстанавливается
 * точным совпадением шаблона, а не совпадением характеристик.
 *
 * [templateId] = `null` — ответ старого сервера (v176–v178) или строка
 * кэша, сохранённая до обновления приложения: тогда [pickSurveyInstance]
 * откатывается на прежние эвристики (момент начала, категория, число
 * вопросов). Это совместимость, а не основной путь.
 */
data class SurveyInstanceCandidate(
    /** `GET api/surveys` → `id`: именно он открывает экран опроса. */
    val id: String,
    /**
     * `surveys.survey_templates.id`: опрос, по которому создано
     * прохождение. `null` — старый сервер/кэш.
     */
    val templateId: String? = null,
    val category: String,
    val questionsTotal: Int,
    /** active | partial | completed | abandoned (null — старый сервер). */
    val statusCode: String?,
    /** PENDING | COMPLETED. */
    val status: String,
    val date: String,
    val startedAt: String?
) {

    val isCompleted: Boolean
        get() = statusCode == "completed" || status == "COMPLETED"

    val isAbandoned: Boolean
        get() = statusCode == "abandoned"
}

/**
 * Подобрать прохождение для опроса из «Моих опросов».
 *
 * Правила по убыванию надёжности:
 *  1. **точное совпадение `templateId`** — один опрос, одно прохождение.
 *     Категория и число вопросов при этом не проверяются: у двух опросов
 *     одной категории бывает одинаковое число вопросов, а перепубликация
 *     версии вообще меняет число вопросов (v179);
 *  2. если `templateId` нет ни у опроса, ни у прохождений (старый сервер)
 *     или прохождение ещё не перезаписано новым ответом (старая строка
 *     кэша) — прежние фильтры: категория + число вопросов;
 *  3. внутри набора — точное совпадение момента начала (`lastStartedAt`):
 *     это то же прохождение, о котором говорит сервер;
 *  4. иначе для активного опроса — последнее незавершённое, для
 *     завершённого — последнее завершённое; заброшенные не берутся.
 *
 * Прохождение с известным **другим** `templateId` не подставляется никогда:
 * это другой опрос. Поэтому «нет прохождения» (`null`) — честный ответ,
 * а не открытие чужого опроса с той же категорией. Функция чистая —
 * покрыта тестами.
 *
 * <h2>Будущие даты (v258)</h2>
 *
 * Кэш держит прохождения на несколько дней вперёд
 * (`SurveyRepository.PRELOAD_DAYS`), поэтому у одного опроса бывают и
 * сегодняшнее прохождение, и карточка на 25 ноября, когда сегодня
 * 22-е. Поиск «самого свежего по дате» вело в будущее прохождение — и
 * пациент видел опрос «назначенным дважды».
 *
 * Поэтому при заданном [todayIso] из набора сначала берутся только
 * наступившие дни ([SurveyOccurrence.available]): сегодняшняя карточка
 * важнее будущей. Если наступивших нет вовсе (опрос назначен на
 * завтра, врач выписал опрос вперёд), откат идёт на полный набор —
 * показать «прохождение не готово» при единственной будущей карточке
 * было бы хуже, чем открыть её.
 */
fun pickSurveyInstance(
    candidates: List<SurveyInstanceCandidate>,
    /** Категория опроса (может быть пустой — тогда фильтр не нужен). */
    category: String?,
    /** Число вопросов; 0 — сервер его не прислал, фильтр не нужен. */
    questionsTotal: Int,
    /** `mine.lastStartedAt` — момент последнего прохождения. */
    lastStartedAt: String?,
    /** true — нужен просмотр завершённого прохождения. */
    preferCompleted: Boolean,
    /**
     * `mine.templateId` — опрос, прохождение которого ищем (v179).
     * `null` — старый сервер: работают только эвристики ниже.
     */
    templateId: String? = null,
    /**
     * Сегодняшняя дата ISO (`2026-11-22`) — отсекает прохождения
     * будущих дней (v258). `null`/пусто — фильтр выключен (прежнее
     * поведение).
     */
    todayIso: String? = null
): SurveyInstanceCandidate? {

    val wantedTemplate = templateId?.trim().orEmpty()
    val templateIsKnown = wantedTemplate.isNotEmpty()

    // 1. Точное совпадение шаблона: характеристики прохождения не важны.
    val sameTemplate = if (templateIsKnown) {
        candidates.filter { candidate ->
            candidate.templateId?.trim().equals(wantedTemplate, ignoreCase = true)
        }
    } else {
        emptyList()
    }

    /*
     * 2. Совместимость со старым сервером и старым кэшем: шаблон неизвестен
     *    хотя бы с одной стороны — фильтруем по категории и числу вопросов.
     *    Если шаблон опроса известен, прохождение с другим известным
     *    шаблоном отбрасывается (это другой опрос), а прохождение без
     *    `templateId` остаётся кандидатом — оно могло быть закэшировано
     *    до обновления.
     */
    val normalizedCategory = category?.trim().orEmpty()

    val scoped = if (sameTemplate.isNotEmpty()) {
        sameTemplate
    } else {
        candidates.filter { candidate ->
            val sameCategory = normalizedCategory.isEmpty() ||
                    candidate.category.trim().equals(normalizedCategory, ignoreCase = true)

            val sameSize = questionsTotal <= 0 ||
                    candidate.questionsTotal == questionsTotal

            val templateAllows = !templateIsKnown || candidate.templateId.isNullOrBlank()

            sameCategory && sameSize && templateAllows
        }
    }

    if (scoped.isEmpty()) return null

    /*
     * 2а. Будущие дни не подменяют сегодняшний: прохождения на 25 ноября
     *     лежат в кэше заранее, и «самое свежее по дате» открывало именно
     *     их. Если наступивших дней нет вовсе, остаётся полный набор.
     */
    val inTime = if (todayIso.isNullOrBlank()) {
        scoped
    } else {
        SurveyOccurrence.available(scoped, todayIso).ifEmpty { scoped }
    }

    // 3. То же прохождение по моменту начала — даже если статус уже сменился.
    inTime.firstOrNull { candidate ->
        sameMoment(candidate.startedAt, lastStartedAt)
    }?.let { return it }

    // Последнее по дате и времени начала: свежие прохождения выше.
    fun latest(instances: List<SurveyInstanceCandidate>): SurveyInstanceCandidate? =
        instances.maxWithOrNull(
            compareBy<SurveyInstanceCandidate> { it.date }
                .thenBy { it.startedAt.orEmpty() }
        )

    val usable = inTime.filterNot { it.isAbandoned }

    if (preferCompleted) {
        return latest(usable.filter { it.isCompleted })
            ?: latest(usable)
    }

    return latest(usable.filterNot { it.isCompleted })
        ?: latest(usable)
}

/**
 * Совпадают ли два ISO-момента с точностью до секунды.
 *
 * Сервер иногда присылает доли секунды (`…T17:00:00.000Z`), поэтому
 * сравнивать строки напрямую нельзя, а разбирать дату незачем:
 * формат у сервера стабильный.
 */
internal fun sameMoment(first: String?, second: String?): Boolean {

    val left = momentKey(first)
    val right = momentKey(second)

    return left.isNotEmpty() && left == right
}

private fun momentKey(iso: String?): String {

    val trimmed = iso?.trim().orEmpty()
    if (trimmed.length < 10) return ""

    val withoutFraction = trimmed.replace(Regex("\\.\\d+"), "")

    return if (withoutFraction.length >= 19) {
        withoutFraction.substring(0, 19)
    } else {
        withoutFraction
    }
}
