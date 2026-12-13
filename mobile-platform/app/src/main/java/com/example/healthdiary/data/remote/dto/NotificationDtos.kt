package com.example.healthdiary.data.remote.dto

/**
 * Уведомление пациенту от сервера (`GET api/notifications`).
 *
 * Сейчас сервер присылает один вид — `survey_archived`: врач остановил
 * опрос, и пациенту нужно объяснить, почему прохождения больше не
 * приходят. Текст уже собран сервером (`title`/`body`), а
 * `surveyTitle` и `surveyTemplateId` продублированы отдельными полями:
 * по ним клиент рисует заголовок карточки, не разбирая текст.
 *
 * <h2>Почему все поля nullable и с умолчаниями</h2>
 *
 * Gson создаёт объект без вызова конструктора, а endpoint появился
 * позже остальных: старый сервер (или тест с урезанным ответом) может
 * не прислать ни одного поля. Тогда разбор не должен падать — карточка
 * просто окажется пустой и будет отброшена при маппинге
 * ([com.example.healthdiary.feature.surveys.domain.SurveyStops.of]).
 * `id = 0` — признак записи, которую нельзя отметить прочитанной
 * (`POST api/notifications/0/read` бессмысленен).
 */
data class NotificationDto(
    /** Числовой id уведомления: по нему отправляется «прочитано». */
    val id: Long = 0,
    /**
     * Вид уведомления. Сейчас `survey_archived`; поле строкой, а не
     * enum, чтобы новый вид с сервера не ломал разбор старого клиента.
     */
    val kind: String? = null,
    /** Заголовок, собранный сервером («Опрос остановлен»). */
    val title: String? = null,
    /**
     * Текст уведомления: «Врач остановил прохождение опроса
     * «Название». Причина: …». Причина приходит внутри текста, а не
     * отдельным полем — клиент вырезает её
     * ([com.example.healthdiary.feature.surveys.domain.SurveyStops.reason]).
     */
    val body: String? = null,
    /** Когда уведомление создано (ISO-8601); null — старый сервер. */
    val createdAt: String? = null,
    /** Когда прочитано (ISO-8601); null — ещё не прочитано. */
    val readAt: String? = null,
    /** `survey_templates.id` опроса, о котором уведомление. */
    val surveyTemplateId: String? = null,
    /** Название опроса на момент остановки. */
    val surveyTitle: String? = null
)

/**
 * Ответ `GET api/notifications?limit=20&unreadOnly=true`.
 *
 * `items` nullable: у старого сервера поля может не быть вовсе, и это
 * не ошибка — просто уведомлений нет. `unread` — число непрочитанных
 * на сервере (в контракте `long`, поэтому и здесь `Long`): клиент на
 * него не опирается (показывает по списку), но поле объявлено, чтобы
 * формат ответа был задокументирован целиком.
 */
data class NotificationsResponse(
    val items: List<NotificationDto>? = null,
    val unread: Long = 0L
)
