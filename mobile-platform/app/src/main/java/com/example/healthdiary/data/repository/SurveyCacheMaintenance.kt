package com.example.healthdiary.data.repository

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto

/**
 * Правила чистки локального кэша прохождений после обновления с сервера.
 *
 * `GET api/surveys` — источник правды: сервер сам разворачивает
 * расписания назначений в прохождения и **не отдаёт** прохождения
 * удалённых или архивированных опросов. Клиент же писал строки кэша
 * «только вперёд»: назначение снимали, а карточка «к прохождению»
 * висела на Главной до истечения срока. Список, который сервер больше
 * не подтверждает, нужно убирать — но осторожно:
 *
 *  • **не трогаем завершённые** прохождения: это история, «Пройденные»
 *    и серия дней считаются по ним;
 *  • **не трогаем прохождения с работой пациента**: неотправленные
 *    ответы в очереди (`answer_outbox`) и черновики — иначе удаление
 *    опроса врачом уносило бы уже введённые ответы;
 *  • **не трогаем даты вне окна обновления**: опросы прошлых дней
 *    показываются в «Пропущенных», и окончание окна предзагрузки —
 *    не повод их стирать;
 *  • вызывающий код применяет чистку, только если сервер вернул
 *    **непустой** список: пустой ответ при испорченной проекции не
 *    должен выглядеть как «у пациента больше нет опросов».
 *
 * Модуль чистый (без Android и БД) — поэтому проверяется JVM-тестами.
 */
object SurveyCachePrune {

    /**
     * Строка кэша, которой достаточно для решения.
     *
     * @param date дата прохождения `yyyy-MM-dd`
     * @param isCompleted прохождение завершено (история)
     * @param hasLocalWork у прохождения есть неотправленные ответы или
     *        черновики: пациент ввёл данные, которые ещё не уехали
     */
    data class Entry(
        val id: String,
        val date: String,
        val isCompleted: Boolean,
        val hasLocalWork: Boolean = false
    )

    /**
     * Идентификаторы строк, которых сервер в окне `[fromIso, toIso]`
     * больше не отдаёт.
     *
     * @param entries строки локального кэша
     * @param remoteIds идентификаторы прохождений из ответа сервера
     * @param fromIso начало окна обновления (`yyyy-MM-dd`)
     * @param toIso конец окна обновления (`yyyy-MM-dd`)
     */
    fun staleIds(
        entries: List<Entry>,
        remoteIds: Set<String>,
        fromIso: String,
        toIso: String
    ): List<String> = entries
        .filter { entry ->
            entry.id.isNotBlank() &&
                    entry.id !in remoteIds &&
                    !entry.isCompleted &&
                    !entry.hasLocalWork &&
                    entry.date.isNotBlank() &&
                    inWindow(entry.date, fromIso, toIso)
        }
        .map { it.id }

    /**
     * Дата внутри окна. Формат `yyyy-MM-dd` сравнивается как строка —
     * он фиксированной длины, и лексикографический порядок совпадает
     * с календарным.
     */
    private fun inWindow(date: String, fromIso: String, toIso: String): Boolean =
        date.length >= 10 &&
                (fromIso.isBlank() || date >= fromIso) &&
                (toIso.isBlank() || date <= toIso)
}

/**
 * Слияние определения прохождения из кэша с только что полученным
 * с сервера.
 *
 * Ответ `GET api/surveys` перезаписывает `payload_json` целиком. Если
 * сервер по какой-то причине отдал прохождение **без вопросов**
 * (пустая проекция версии, обрыв между `clearProjections` и
 * `writeProjections`, старая сборка бэкенда), прежняя — рабочая —
 * анкета стиралась: пациент видел «Вопросов нет», хотя ещё минуту
 * назад мог пройти опрос. Пустой список вопросов не бывает
 * легитимным состоянием прохождения (`questions_total > 0`), поэтому
 * в этом случае остаются закэшированные вопросы.
 *
 * Правила (`rules`) сливаются наоборот — «как пришло»: их отсутствие
 * законно, это опрос без ветвления, и держать прежние переходы значило
 * бы вести пациента по старому маршруту.
 */
object SurveyPayloadMerge {

    /** Вопросы для записи в кэш. */
    fun questions(
        existing: List<SurveyQuestionDto>,
        incoming: List<SurveyQuestionDto>
    ): List<SurveyQuestionDto> = if (incoming.isEmpty() && existing.isNotEmpty()) {
        existing
    } else {
        incoming
    }
}
