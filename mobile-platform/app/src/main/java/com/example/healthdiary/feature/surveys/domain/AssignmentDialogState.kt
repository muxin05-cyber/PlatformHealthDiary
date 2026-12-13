package com.example.healthdiary.feature.surveys.domain

/**
 * Состояние окна «Вам назначен опрос» (v258).
 *
 * Окно двухшаговое:
 *  1. **сводка** — hero-плашка с врачом и названием, кнопки «Позже» и
 *     «Подробнее»;
 *  2. **подробности** — та же карточка опроса плюс описание и
 *     инструкция, сверху два действия: «Добавить в Мои опросы» и
 *     «Отклонить».
 *
 * Шаги и очередь назначений живут в одном неизменяемом значении, а не
 * в двух флагах экрана: открыть подробности и потерять очередь — это
 * ровно тот баг, из-за которого после «Подробнее» следующее назначение
 * уже не показывалось. Правила переходов чистые и покрыты юнит-тестами
 * (`AssignmentDialogStateTest`).
 *
 * @property queue назначения, о которых окно ещё не ответило: первым
 *         идёт самое свежее ([AssignmentWatch.pending] уже сортирует)
 * @property details открыт второй шаг — «Подробнее»
 */
data class AssignmentDialogState(
    val queue: List<MySurveyItem> = emptyList(),
    val details: Boolean = false
) {

    /** Назначение, которое показывает окно; null — окна нет. */
    val item: MySurveyItem? get() = queue.firstOrNull()

    val isOpen: Boolean get() = item != null

    /** Показывать ли окно подробностей (второй шаг). */
    val showsDetails: Boolean get() = isOpen && details

    /** Новые назначения пришли — очередь заменяется целиком. */
    fun open(items: List<MySurveyItem>): AssignmentDialogState =
        copy(queue = items, details = false)

    /**
     * Обновить очередь после тихой проверки списка (v258), не сбрасывая
     * шаг окна.
     *
     * Проверка идёт раз в минуту, и если пациент в этот момент читает
     * «Подробнее», окно не должно закрыться или вернуться к сводке.
     * Шаг сохраняется, когда показываемое назначение осталось тем же;
     * если оно исчезло из новых (его обработали на другом устройстве),
     * окно переходит на следующее назначение — снова со сводки.
     */
    fun sync(items: List<MySurveyItem>): AssignmentDialogState {

        if (items.isEmpty()) return closeAll()

        val current = item

        val sameHead = current != null && items.any { candidate ->
            AssignmentWatch.key(candidate) == AssignmentWatch.key(current)
        }

        return if (sameHead) copy(queue = items) else open(items)
    }

    /** «Подробнее»: второй шаг по текущему назначению. */
    fun showDetails(): AssignmentDialogState =
        if (isOpen) copy(details = true) else this

    /** Возврат из подробностей к сводке (системная «Назад»). */
    fun backToSummary(): AssignmentDialogState =
        if (details) copy(details = false) else this

    /**
     * Текущее назначение обработано («Позже», «Отклонить», «Добавить в
     * Мои опросы», открытие опроса): оно уходит из очереди, а на экране
     * остаётся следующее, если оно есть. Шаг подробностей сбрасывается:
     * новое назначение начинается со сводки.
     */
    fun closeCurrent(): AssignmentDialogState =
        if (queue.isEmpty()) this else copy(queue = queue.drop(1), details = false)

    /**
     * Убрать конкретное назначение (его могли удалить или оно уже
     * показано): порядок остальных сохраняется.
     */
    fun remove(key: String): AssignmentDialogState =
        copy(queue = queue.filterNot { AssignmentWatch.key(it) == key })

    /** Окно закрыто целиком (нет сети, экран ушёл). */
    fun closeAll(): AssignmentDialogState = AssignmentDialogState()
}
