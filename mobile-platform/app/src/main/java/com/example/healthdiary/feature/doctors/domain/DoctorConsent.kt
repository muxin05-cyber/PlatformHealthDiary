package com.example.healthdiary.feature.doctors.domain

/**
 * Окно «Врач <Имя> хочет добавить вас в пациенты» (v287).
 *
 * Окно двухшаговое:
 *  1. **вопрос** — кто просит, какие данные откроются, кнопки
 *     «Разрешить» и «Не разрешать»;
 *  2. **предупреждение** — «Врач увидит: имя, возраст, город,
 *     хронические заболевания, ваши опросы и ответы» и кнопка
 *     «Подтвердить»: одно нажатие в шторке или на карточке не должно
 *     молча открывать врачу медицинские данные.
 *
 * Шаги и очередь запросов живут в одном неизменяемом значении, а не в
 * двух флагах экрана: открыть предупреждение и потерять очередь — это
 * ровно тот баг, из-за которого следующий запрос уже не показывается
 * (так же устроено окно назначения, см. `AssignmentDialogState`).
 *
 * Правила переходов чистые и покрыты юнит-тестами
 * (`DoctorConsentTest`).
 *
 * @property queue запросы, на которые пациент ещё не ответил: первым
 *         идёт самый свежий (порядок задаёт [DoctorRequests.showable])
 * @property warning открыт второй шаг — предупреждение
 */
data class DoctorConsentDialogState(
    val queue: List<DoctorRequest> = emptyList(),
    val warning: Boolean = false
) {

    /** Запрос, который показывает окно; null — окна нет. */
    val request: DoctorRequest? get() = queue.firstOrNull()

    val isOpen: Boolean get() = request != null

    /** Показывать ли предупреждение (второй шаг). */
    val showsWarning: Boolean get() = isOpen && warning

    /** Пришли запросы — очередь заменяется целиком, шаг — со вопроса. */
    fun open(requests: List<DoctorRequest>): DoctorConsentDialogState =
        copy(queue = requests, warning = false)

    /**
     * Тихая проверка (раз в минуту, возврат на вкладку) принесла новый
     * список: шаг окна не сбрасывается, пока пациент читает
     * предупреждение по тому же запросу.
     *
     * Если текущий запрос исчез (пациент ответил на другом устройстве
     * или врач отозвал запрос), окно переходит на следующий — снова со
     * вопроса.
     */
    fun sync(requests: List<DoctorRequest>): DoctorConsentDialogState {

        if (requests.isEmpty()) return closeAll()

        val current = request

        val sameHead = current != null && requests.any { candidate ->
            DoctorRequests.key(candidate) == DoctorRequests.key(current)
        }

        return if (sameHead) copy(queue = requests) else open(requests)
    }

    /** «Разрешить»: второй шаг — предупреждение о том, что увидит врач. */
    fun showWarning(): DoctorConsentDialogState =
        if (isOpen) copy(warning = true) else this

    /** Возврат из предупреждения к вопросу (тап мимо, «Назад»). */
    fun backToAsk(): DoctorConsentDialogState =
        if (warning) copy(warning = false) else this

    /**
     * Текущий запрос обработан («Подтвердить» или «Не разрешать»): он
     * уходит из очереди, на экране остаётся следующий, если он есть.
     * Шаг предупреждения сбрасывается.
     */
    fun closeCurrent(): DoctorConsentDialogState =
        if (queue.isEmpty()) this else copy(queue = queue.drop(1), warning = false)

    /** Убрать конкретный запрос (его отозвали на сервере). */
    fun remove(key: String): DoctorConsentDialogState =
        copy(queue = queue.filterNot { DoctorRequests.key(it) == key })

    /** Окно закрыто целиком (ответили на всё, запросов нет). */
    fun closeAll(): DoctorConsentDialogState = DoctorConsentDialogState()
}

/**
 * Правила «какой запрос показывать» (v287).
 *
 * PDF-контракт сервера уже не отдаёт отклонённые запросы, поэтому
 * «не показывать отклонённое» — свойство сервера. Но у экрана есть
 * собственное состояние сессии:
 *
 *  - пациент мог закрыть окно кнопкой «Назад» или тапом мимо — тогда
 *    вопрос откладывается до следующего запуска приложения, а не
 *    всплывает снова через минуту тихой проверки (иначе окно было бы
 *    навязчивым);
 *  - ответ уже отправлен, а тихая проверка успела принести старый
 *    список — отклонённый запрос не должен появиться второй раз.
 *
 * Оба случая — «ответили в этой сессии» ([answered]): набор ключей,
 * который экран очищает только при явном запросе (уведомление
 * «Разрешить», кнопка «Ответить» на карточке ожидающего врача).
 */
object DoctorRequests {

    /** Ключ запроса: `requestId` сервера. */
    fun key(request: DoctorRequest): String = request.requestId

    /** Ключи списка — для сохранения «уже ответили». */
    fun keys(requests: List<DoctorRequest>): Set<String> =
        requests.map(::key).toSet()

    /**
     * Запросы, о которых окно ещё не спрашивало: свежие сверху.
     *
     * Порядок — по `requestedAt` (ISO-8601 сравнивается
     * лексикографически, разбирать дату не нужно): новый запрос важнее.
     * Совсем без даты — в конце, но показывается: лучше без даты, чем
     * никогда.
     */
    fun showable(
        answered: Set<String>,
        requests: List<DoctorRequest>
    ): List<DoctorRequest> = requests
        .filterNot { key(it) in answered }
        .sortedByDescending { it.requestedAt.orEmpty() }
}
