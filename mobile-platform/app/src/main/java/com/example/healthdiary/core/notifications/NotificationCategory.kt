package com.example.healthdiary.core.notifications

/**
 * Категории уведомлений приложения — по образцу VK и MAX.
 *
 * <h2>Что взято у крупных российских сервисов</h2>
 *
 *  • **Отдельные категории вместо одного переключателя.** В VK
 *    «Настройки → Уведомления» разбиты на разделы (сообщения,
 *    обратная связь, события, сообщества), и у каждого пункта свой
 *    выбор: «все», «только важные», «никакие»
 *    ([ppc.world](https://ppc.world/articles/ne-prihodyat-uvedomleniya-v-vk-chto-delat-i-kak-vse-nastroit-instrukcii-dlya-10-tipov-uvedomleniy/)).
 *    MAX настраивает уведомления отдельно по чатам и категориям и
 *    советует выключать шумные категории, оставляя важные
 *    ([help.max.ru](https://help.max.ru/help/account/nastroiki_prophilya/kak_nastroit_uvedomleniya_dlya_vazhnyh_zvonkov_i_soobshshenii_v_max)).
 *  • **Режим «только важные».** У VK он есть в каждой категории и
 *    означает «не присылай всё подряд, только то, что сервис считает
 *    важным». У нас важное — назначение опроса врачом: это
 *    единственное событие, о котором пациент должен узнать сразу.
 *  • **«Не беспокоить» уважается.** Ни VK, ни MAX не пытаются звучать
 *    поверх системного «Не беспокоить»: категории и важность отданы
 *    системе. Так же сделано здесь — см. `NotificationChannels`.
 *
 * <h2>Что не взято и почему</h2>
 *
 *  • Чаты/папки каналов — у нас нет переписки, категорий ровно три.
 *  • «Напоминания о непрочитанных» отдельным пунктом — у нас это
 *    ежедневная цепочка напоминаний о не пройденном опросе.
 *
 * Категория — это **канал** уведомлений плюс пользовательская настройка.
 * Соответствие «категория → канал» проверяется юнит-тестом
 * (`NotificationCategoryTest`), чтобы новая категория не осталась без
 * канала (иначе Android 8+ молча выбросит уведомление).
 */
enum class NotificationCategory(
    /** Ключ для журналов и тестов: латиницей, без пробелов. */
    val key: String,
    /** Название категории в настройках приложения. */
    val title: String,
    /** Пояснение: что именно придёт. */
    val description: String
) {

    /**
     * Новые назначения опросов. Важная категория: о назначении врачом
     * пациент должен узнать, даже если всё остальное выключено.
     */
    Surveys(
        key = "surveys",
        title = "Опросы",
        description = "Новые назначения от врача и не пройденные опросы"
    ),

    /**
     * Ежедневные напоминания пройти опрос. Не важная: это привычка,
     * а не событие, и в режиме «только важные» они не приходят.
     */
    Reminders(
        key = "reminders",
        title = "Напоминания",
        description = "Ежедневные напоминания пройти опрос в выбранное время"
    ),

    /**
     * Служебные сообщения: отправка сохранённых ответов, состояние
     * синхронизации и запросы врача на добавление (v287). Тихие, без
     * звука и без плашки.
     */
    System(
        key = "system",
        title = "Системные",
        description = "Служебные сообщения — отправка сохранённых ответов " +
                "и запросы врача на добавление"
    );

    /**
     * Важная категория — та, что остаётся в режиме «только важные».
     *
     * Важность не «настраивается»: иначе пациент включил бы «только
     * важные» и потерял назначение врача.
     */
    val important: Boolean
        get() = this == Surveys

    /** Канал Android, в который уходит уведомление этой категории. */
    val channelId: String
        get() = when (this) {
            Surveys -> NotificationChannels.CHANNEL_SURVEY_ASSIGNMENT
            Reminders -> NotificationChannels.CHANNEL_SURVEY_REMINDER
            System -> NotificationChannels.CHANNEL_SYNC_STATUS
        }
}

/**
 * Какие уведомления разрешены — чистая модель настроек.
 *
 * Отдельный тип, а не четыре булевых параметра: решений два (три
 * категории плюс «только важные»), и правило «строгий режим отменяет
 * всё неважное» должно считаться в одном месте. Поэтому его можно
 * проверить юнит-тестом без Android и без prefs.
 *
 * Умолчания — «всё включено»: приложение, которое молчит после
 * установки, пациент считает сломанным (ровно та жалоба, из-за которой
 * появились каналы v2/v3).
 */
data class NotificationPreferences(
    /** Новые назначения («Опросы»). */
    val surveys: Boolean = true,
    /** Напоминания («Напоминания»). */
    val reminders: Boolean = true,
    /** Служебные сообщения («Системные»). */
    val system: Boolean = true,
    /** «Только важные»: неважные категории не приходят вовсе. */
    val importantOnly: Boolean = false
) {

    /** Придёт ли уведомление категории [category]. */
    fun allows(category: NotificationCategory): Boolean {

        /*
         * «Только важные» сильнее отдельного переключателя: в этом
         * режиме неважные категории не приходят, даже если их
         * переключатель включён. Ровно так ведёт себя «только важные»
         * в VK.
         */
        if (importantOnly && !category.important) return false

        return when (category) {
            NotificationCategory.Surveys -> surveys
            NotificationCategory.Reminders -> reminders
            NotificationCategory.System -> system
        }
    }

    /**
     * Категория включена по настройке. Отличается от [allows]: при
     * включённом «только важные» переключатель «Напоминания» остаётся
     * включённым, но напоминания не приходят.
     */
    fun enabled(category: NotificationCategory): Boolean = when (category) {
        NotificationCategory.Surveys -> surveys
        NotificationCategory.Reminders -> reminders
        NotificationCategory.System -> system
    }

    /** Новое значение с включённой/выключенной категорией. */
    fun withCategory(
        category: NotificationCategory,
        enabled: Boolean
    ): NotificationPreferences = when (category) {
        NotificationCategory.Surveys -> copy(surveys = enabled)
        NotificationCategory.Reminders -> copy(reminders = enabled)
        NotificationCategory.System -> copy(system = enabled)
    }
}
