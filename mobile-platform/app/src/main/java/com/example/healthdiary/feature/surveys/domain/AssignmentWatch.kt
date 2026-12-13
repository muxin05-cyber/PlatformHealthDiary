package com.example.healthdiary.feature.surveys.domain

/**
 * «Новые назначения» для «Моих опросов»: ключи, сравнение со
 * «виденным» и очередь на диалог.
 *
 * Отдельного потока новых назначений у сервера нет: приложение
 * периодически читает `GET api/surveys/mine` и сравнивает `assignedAt`
 * с сохранённым набором. Поэтому вся арифметика — чистые функции без
 * Android и без сети: их поведение покрыто юнит-тестами
 * (`AssignmentWatchTest`), а фоновый воркер и экран остаются тонкими.
 *
 * <h2>Почему ключ — «шаблон + assignedAt»</h2>
 *
 * Одно назначение = один шаблон + один момент назначения. Пациент может
 * удалить опрос и получить его снова — тогда `assignedAt` другой, и
 * уведомление должно прийти ещё раз. Момент назначения к тому же
 * строкой ISO-8601 сравнивается лексикографически: разбирать даты не
 * нужно (и нельзя — java.time на API 24 недоступен).
 */
object AssignmentWatch {

    /**
     * Ключ видимости назначения.
     *
     * `templateId` у сервера есть с v179; у старого сервера поле `null`,
     * и ключом служит `id` (в «Моих опросах» это тот же id шаблона).
     * Нет и `assignedAt` — ключ всё равно стабилен: второе поле пустое,
     * поэтому старый сервер даёт одно «назначение» на опрос, а не
     * поток ложных новых на каждый опрос списка.
     */
    fun key(item: MySurveyItem): String {

        val id = item.templateId?.takeIf { it.isNotBlank() } ?: item.id

        return "$id|${item.assignedAt.orEmpty()}"
    }

    /** Набор ключей текущего списка: его сохраняем как «виденное». */
    fun keys(items: List<MySurveyItem>): Set<String> =
        items.map(::key).toSet()

    /**
     * Назначения, которых не было в «виденном», — по ним показываются
     * уведомление и диалог. Порядок исходного списка сохраняется:
     * сервер отдаёт активные первыми.
     */
    fun fresh(
        seen: Set<String>,
        items: List<MySurveyItem>
    ): List<MySurveyItem> = items.filter { key(it) !in seen }

    /**
     * Стоит ли сообщать пациенту о назначении.
     *
     * «Вам назначен опрос» — про врача или систему. Опрос, который
     * пациент добавил себе сам (поиск, «добавить себе», ввод кода),
     * тоже создаёт назначение, но уведомлять его о собственном действии
     * бессмысленно: он только что видел подтверждение на экране.
     *
     * `assignedByKind == null` — старый сервер, автора не отдаёт:
     * считаем назначение внешним, иначе на нём функция не работала бы
     * вовсе.
     */
    fun shouldNotify(item: MySurveyItem): Boolean =
        item.assignedByKind != MySurveyItem.ASSIGNED_BY_PATIENT

    /**
     * Назначения, для которых диалог ещё не показан: их ключи лежали
     * в очереди (обнаружены фоном, а приложение было закрыто).
     * Список — по убыванию момента назначения: свежее назначение
     * важнее.
     *
     * Повторы по шаблону схлопываются ([distinctByTemplate]): окно
     * «Вам назначен опрос» показывает **опрос**, а не событие, и два
     * окна об одном опросе пациент читает как «назначили дважды».
     */
    fun pending(
        pendingKeys: Set<String>,
        items: List<MySurveyItem>
    ): List<MySurveyItem> = distinctByTemplate(
        items
            .filter { key(it) in pendingKeys }
            .sortedByDescending { it.assignedAt.orEmpty() }
    )

    /**
     * Один опрос — одно окно (v258).
     *
     * Ключ очереди — «шаблон + `assignedAt`», поэтому переотправка
     * назначения или разные назначения одного шаблона давали два окна
     * подряд об одном и том же опросе. Здесь остаётся первое (в
     * исходном порядке — то есть самое свежее, если список уже
     * отсортирован): остальные того же шаблона ждут следующего
     * назначения.
     *
     * `templateId` у старого сервера пустой — ключом служит `id`, как и
     * в [key] (в «Моих опросах» это тот же id шаблона).
     */
    fun distinctByTemplate(items: List<MySurveyItem>): List<MySurveyItem> {

        val seen = HashSet<String>()

        return items.filter { item -> seen.add(templateKey(item)) }
    }

    /** Шаблон опроса для дедупликации: `templateId`, иначе `id`. */
    fun templateKey(item: MySurveyItem): String =
        item.templateId?.takeIf { it.isNotBlank() } ?: item.id

    /** Свежее назначение первым — для диалога «Вам назначен опрос». */
    fun newestFirst(items: List<MySurveyItem>): List<MySurveyItem> =
        items.sortedByDescending { it.assignedAt.orEmpty() }
}
