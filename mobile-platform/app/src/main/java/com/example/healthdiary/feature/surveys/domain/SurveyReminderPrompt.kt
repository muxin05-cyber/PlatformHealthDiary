package com.example.healthdiary.feature.surveys.domain

import com.example.healthdiary.core.notifications.SurveyReminderDecision

/**
 * Вопрос «присылать напоминание в рекомендованное время?» (v251).
 *
 * Сервер отдаёт `recommendedTime` у любого назначения — и когда опрос
 * назначил врач, и когда пациент добавил его себе сам. Приложение
 * спрашивает про **первое** такое время один раз и запоминает ответ.
 *
 * Здесь чистые правила без Android и без Compose:
 *  • [shouldAsk] — нужен ли вопрос по этой карточке;
 *  • [nextQuestion] — первый подходящий опрос для диалога;
 *  • [refreshTimes] — тихое обновление времени, если врач поменял его
 *    уже после решения пациента.
 *
 * Проверяются `SurveyReminderPromptTest`.
 */
object SurveyReminderPrompt {

    /**
     * Ответ «напоминать в рекомендованное время» — значение решения
     * для сохранения.
     *
     * @return `"HH:mm"` или null, если время невалидно (тогда решение
     *         не пишется и вопрос остаётся открытым)
     */
    fun agreeDecision(time: String): String? =
        SurveyReminderDecision.normalizeTime(time)

    /**
     * Ответ «оставить мои напоминания» — значение решения для
     * сохранения (v253).
     *
     * Отдельного правила не создаёт: пациент продолжает получать
     * напоминания из настроек приложения. Вопрос по этому опросу
     * закрывается.
     */
    fun keepDecision(): String = SurveyReminderDecision.KEEP

    /**
     * «Позже» / «Отклонить» в окне нового назначения — значение решения
     * «отложено» (v258).
     *
     * Вопрос о рекомендованном времени **не** задаётся, пока пациент
     * сам не откроет опрос: раньше «Позже» закрывало окно назначения и
     * тут же поверх всплывало «Врач рекомендует проходить в 09:00.
     * Присылать?» — пациент ещё не видел опрос, а его уже спрашивали
     * про время.
     */
    fun postponeDecision(): String = SurveyReminderDecision.LATER

    /** Решение по опросу означает «отложено» (вопрос ждёт открытия опроса). */
    fun isPostponed(decision: String?): Boolean =
        decision?.trim() == SurveyReminderDecision.LATER

    /**
     * Карта решений после того, как пациент **открыл** опрос: отметка
     * «отложено» снимается, и вопрос о времени снова может появиться.
     *
     * Снимается только [SurveyReminderDecision.LATER]: ответы «напоминать
     * в 09:00», «оставить как в настройках» и «не напоминать» остаются —
     * открытие опроса не отменяет решение пациента о напоминании.
     *
     * @return та же карта, если откладывать было нечего
     */
    fun resumeAfterOpen(
        decisions: Map<String, String>,
        templateId: String
    ): Map<String, String> {

        val key = templateId.trim()

        if (key.isEmpty() || !isPostponed(decisions[key])) return decisions

        return LinkedHashMap(decisions).apply { remove(key) }
    }

    /**
     * Карта решений с отметкой «отложено» по опросу.
     *
     * @return та же карта, если ключ пустой
     */
    fun postpone(
        decisions: Map<String, String>,
        templateId: String
    ): Map<String, String> {

        val key = templateId.trim()

        if (key.isEmpty()) return decisions

        if (isPostponed(decisions[key])) return decisions

        return LinkedHashMap(decisions).apply {
            put(key, SurveyReminderDecision.LATER)
        }
    }

    /**
     * Создаёт ли решение отдельный ежедневный будильник на время
     * опроса.
     *
     * `false` для «без напоминания» и «оставить как в настройках»:
     * в обоих случаях планировщик не ставит будильник по этому опросу.
     */
    fun createsOwnReminder(decision: String?): Boolean =
        SurveyReminderDecision.timeOf(decision) != null

    /**
     * Означает ли решение «оставить мои напоминания».
     *
     * Нужно экрану, чтобы после ответа показать корректный текст, и
     * планировщику — чтобы отличить «оставить общее расписание» от
     * «не напоминать вовсе».
     */
    fun keepsOwnReminder(decision: String?): Boolean =
        decision?.trim() == SurveyReminderDecision.KEEP

    /**
     * Новая карта решений после ответа пациента.
     *
     * Остальные записи не трогаются — «оставить свои напоминания» по
     * одному опросу не должно сбрасывать правила по другим, а
     * повторный ответ перезаписывает только своё значение.
     *
     * @return та же карта, если значение невалидно (решение не
     *         записывается)
     */
    fun applyDecision(
        decisions: Map<String, String>,
        templateId: String,
        decision: String
    ): Map<String, String> {

        val key = templateId.trim()

        if (key.isEmpty()) return decisions

        val value = if (decision == SurveyReminderDecision.KEEP) {
            SurveyReminderDecision.KEEP
        } else {
            SurveyReminderDecision.normalizeTime(decision) ?: return decisions
        }

        return LinkedHashMap(decisions).apply { put(key, value) }
    }

    /**
     * Сравнение рекомендации врача с тем, что уже стоит в настройках
     * приложения, — для окна «у вас 10:00, врач советует 09:00».
     *
     * @param recommendedTime рекомендованное время `"HH:mm"`
     * @param currentTimes времена из настроек пациента (в порядке
     *        показа на экране настроек)
     */
    fun comparison(
        recommendedTime: String,
        currentTimes: List<String>
    ): ReminderComparison {

        val recommended = SurveyReminderDecision.normalizeTime(recommendedTime)

        val current = currentTimes
            .mapNotNull { SurveyReminderDecision.normalizeTime(it) }
            .firstOrNull()

        return ReminderComparison(
            recommendedTime = recommended.orEmpty(),
            currentTime = current,
            same = recommended != null && recommended == current
        )
    }

    /**
     * Ключ решения — `survey_templates.id`.
     *
     * У старых ответов `templateId` может быть null: тогда ключом
     * служит `id` из «Моих опросов» (это тот же id шаблона — так же
     * устроен `AssignmentWatch.key`).
     */
    fun templateKey(item: MySurveyItem): String =
        item.templateId?.takeIf { it.isNotBlank() } ?: item.id

    /**
     * Рекомендованное время опроса `"HH:mm"` или null.
     *
     * Пустая строка, `"24:00"` и прочий мусор от сервера считаются
     * «времени нет»: спрашивать пациента про невалидное время нельзя,
     * и ставить будильник на него тоже.
     */
    fun recommendedTime(item: MySurveyItem): String? =
        SurveyReminderDecision.normalizeTime(item.recommendedTime)

    /**
     * Нужно ли спросить про напоминание.
     *
     * Только у активного опроса, у которого есть рекомендованное
     * время и по которому решения ещё нет. Завершённый опрос не
     * спрашиваем: напоминать не о чем, пока опрос не станет активным
     * снова.
     *
     * Отложенный опрос (`"later"`, см. [postpone]) тоже не спрашиваем:
     * пациент только что закрыл окно назначения кнопкой «Позже» и ещё
     * не открыл опрос. Отметка снимается при открытии
     * ([resumeAfterOpen]), и вопрос возвращается.
     */
    fun shouldAsk(
        item: MySurveyItem,
        decisions: Map<String, String>
    ): Boolean =
        /* v289: возобновлённый опрос — тоже «активный», независимо от сервера. */
        item.isActive &&
                recommendedTime(item) != null &&
                templateKey(item) !in decisions

    /**
     * Первый опрос, по которому нужен вопрос, — или null.
     *
     * Порядок исходного списка сохраняется (активные отсортированы по
     * последней активности), поэтому пациент отвечает на вопросы в том
     * же порядке, в каком видит карточки. Следующий опрос выбирается
     * заново после каждого ответа.
     */
    fun nextQuestion(
        items: List<MySurveyItem>,
        decisions: Map<String, String>
    ): MySurveyItem? = items.firstOrNull { shouldAsk(it, decisions) }

    /**
     * Тихо переносит время напоминания, если врач поменял
     * рекомендованное время, а пациент уже согласился напоминать.
     *
     * Повторно не спрашиваем: решение пациента главнее. Но и оставлять
     * будильник на старом времени неправильно — пациент согласился
     * напоминать «в рекомендованное время», а оно изменилось.
     * Решение `off` и опросы без валидного времени не трогаются: там
     * менять нечего.
     *
     * @return новая карта, если что-то поменялось, иначе исходная
     */
    fun refreshTimes(
        items: List<MySurveyItem>,
        decisions: Map<String, String>
    ): Map<String, String> {

        if (decisions.isEmpty()) return decisions

        var changed = false

        val updated = LinkedHashMap(decisions)

        items.forEach { item ->

            val key = templateKey(item)

            val stored = decisions[key] ?: return@forEach

            val agreedTime = SurveyReminderDecision.timeOf(stored)
                ?: return@forEach

            val recommended = recommendedTime(item) ?: return@forEach

            if (recommended != agreedTime) {
                updated[key] = recommended
                changed = true
            }
        }

        return if (changed) updated else decisions
    }
}

/**
 * Сравнение рекомендованного врачом времени и текущих напоминаний
 * пациента — данные для окна «присылать в 09:00 вместо 10:00?».
 *
 * @param recommendedTime рекомендация в виде `"HH:mm"` (пустая строка —
 *        время не разобралось)
 * @param currentTime первое время из настроек приложения; null — у
 *        пациента своих напоминаний нет
 * @param same время уже совпадает с рекомендацией: тогда выбор «оставить
 *        мои напоминания» ничего не меняет, и это стоит сказать прямо
 */
data class ReminderComparison(
    val recommendedTime: String,
    val currentTime: String?,
    val same: Boolean
)
