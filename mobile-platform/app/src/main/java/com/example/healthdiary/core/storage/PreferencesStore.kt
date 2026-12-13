package com.example.healthdiary.core.storage

import android.content.Context
import com.example.healthdiary.core.security.AppLockStateStore
import com.example.healthdiary.core.security.CryptoManager
import com.example.healthdiary.core.settings.ReminderTimeDefaults

/**
 * Лёгкие настройки и состояние сессии (SharedPreferences).
 *
 * Здесь лежит только то, что нужно прочитать синхронно
 * на старте: тема, масштаб шрифта, параметры напоминаний,
 * идентификатор аккаунта и токен сессии.
 *
 * Токен ходит через AES-GCM, чтобы его нельзя было
 * прочитать из prefs-файла на рутованном устройстве.
 */
class PreferencesStore(
    context: Context,
    private val crypto: CryptoManager,
    /**
     * Умолчание переключателя «Отправлять отчёты об ошибках
     * автоматически». В тестовой сборке — включено, иначе — нет;
     * передаётся из `AppContainer` (`BuildConfig.TEST_BUILD`), чтобы
     * `core/telemetry` и настройки читали одно и то же значение.
     */
    private val defaultAutoSendErrors: Boolean = false
) : AppLockStateStore, NotificationsStateStore, OnboardingFlagStorage {

    private val prefs = context.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    // ── Сессия ──────────────────────────────────────────────────────

    var accountId: String?
        get() = prefs.getString(KEY_ACCOUNT_ID, null)
        set(value) {
            prefs.edit().putString(KEY_ACCOUNT_ID, value).apply()
        }

    var sessionToken: String?
        get() = crypto.decrypt(prefs.getString(KEY_SESSION_TOKEN, null))
        set(value) {
            prefs.edit()
                .putString(
                    KEY_SESSION_TOKEN,
                    value?.let(crypto::encrypt)
                )
                .apply()
        }

    fun clearSession() {
        prefs.edit()
            .remove(KEY_ACCOUNT_ID)
            .remove(KEY_SESSION_TOKEN)
            .remove(KEY_SERVER_TOKEN)
            .remove(KEY_SERVER_ACCOUNT_ID)
            .apply()
    }

    /**
     * Токен сервера для Authorization. Хранится зашифрованным:
     * это учётные данные, а не просто идентификатор.
     */
    var serverToken: String?
        get() = crypto.decrypt(prefs.getString(KEY_SERVER_TOKEN, null))
        set(value) {
            prefs.edit()
                .putString(
                    KEY_SERVER_TOKEN,
                    value?.let(crypto::encrypt)
                )
                .apply()
        }

    /**
     * Идентификатор аккаунта на сервере. Обычно совпадает с
     * локальным (клиент присылает его при регистрации), но
     * храним отдельно — на случай, если сервер выдал свой.
     */
    var serverAccountId: String?
        get() = prefs.getString(KEY_SERVER_ACCOUNT_ID, null)
        set(value) {
            prefs.edit().putString(KEY_SERVER_ACCOUNT_ID, value).apply()
        }

    /**
     * Аккаунт, который сервер уже подтвердил (в том числе после
     * выхода из приложения).
     *
     * `serverAccountId` стирается вместе с сессией при выходе, а этот
     * ключ остаётся: по нему вход понимает, что локальный аккаунт
     * ещё НЕ уезжал на сервер (офлайн-регистрация), и можно попробовать
     * зарегистрировать его заново, а не показывать «неверный пароль».
     */
    var knownServerAccountId: String?
        get() = prefs.getString(KEY_KNOWN_SERVER_ACCOUNT_ID, null)
        set(value) {
            prefs.edit().putString(KEY_KNOWN_SERVER_ACCOUNT_ID, value).apply()
        }

    // ── Надёжность серверных операций ───────────────────────────────

    /**
     * «Серверная сессия истекла»: последний ответ на отправку — 401.
     *
     * Флаг нужен, чтобы Главная показала баннер и после перезапуска
     * приложения: молча стереть сессию нельзя, иначе очередь ответов
     * останется без объяснения.
     */
    var serverSessionExpired: Boolean
        get() = prefs.getBoolean(KEY_SERVER_SESSION_EXPIRED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SERVER_SESSION_EXPIRED, value).apply()
        }

    /**
     * Активные предупреждения об аккаунте (имена [AccountAlert]).
     *
     * Обычный набор строк в prefs: это не секрет, а состояние —
     * «пароль на сервере не изменён», «удаление не подтверждено».
     */
    var alertKeys: Set<String>
        get() = prefs.getStringSet(KEY_ALERTS, emptySet())
            ?.toSet()
            ?: emptySet()
        set(value) {
            prefs.edit().putStringSet(KEY_ALERTS, value).apply()
        }

    /**
     * Зашифрованная запись очереди смены пароля:
     * `{accountId, currentPassword, newPassword}` (см. ServerJobCodec).
     *
     * Пароли в открытом виде в prefs не пишутся — только AES-GCM
     * с ключом Keystore.
     */
    var pendingPasswordChange: String?
        get() = prefs.getString(KEY_PENDING_PASSWORD_CHANGE, null)
        set(value) {
            prefs.edit().putString(KEY_PENDING_PASSWORD_CHANGE, value).apply()
        }

    /**
     * Зашифрованная запись очереди удаления аккаунта:
     * `{accountId, token, needsAttention}`.
     */
    var pendingAccountDeletion: String?
        get() = prefs.getString(KEY_PENDING_ACCOUNT_DELETION, null)
        set(value) {
            prefs.edit().putString(KEY_PENDING_ACCOUNT_DELETION, value).apply()
        }

    /**
     * Тип отложенной операции, запись которой потеряна: [LOST_PASSWORD_CHANGE]
     * или [LOST_ACCOUNT_DELETION]; `null` — потерь нет.
     *
     * Запись очереди не расшифровалась (сменился ключ Keystore, повреждены
     * данные) — отправить её уже нельзя, но и стирать молча нельзя:
     * сервер о смене пароля или удалении не узнал. Флаг переживает
     * перезапуск, чтобы пользователь увидел плашку и повторил действие
     * (см. [AccountAlert.PENDING_ACTION_NOT_COMPLETED]).
     */
    var pendingActionLost: String?
        get() = prefs.getString(KEY_PENDING_ACTION_LOST, null)
        set(value) {
            prefs.edit().putString(KEY_PENDING_ACTION_LOST, value).apply()
        }

    // ── Онбординг ───────────────────────────────────────────────────

    /*
     * Флаги «онбординг пройден» (по аккаунту) и «старые аккаунты
     * размечены» хранятся обычными булевыми ключами. Имена ключей и
     * правила живут в `OnboardingFlags` — здесь только чтение и
     * запись: так правила проверяются unit-тестами без Android, а
     * SharedPreferences остаётся тонким хранилищем.
     */
    override fun readFlag(key: String): Boolean =
        prefs.getBoolean(key, false)

    override fun writeFlag(key: String, value: Boolean) {
        prefs.edit()
            .putBoolean(key, value)
            .apply()
    }

    // ── Телеметрия ошибок ───────────────────────────────────────────

    /*
     * Переключатель «Отправлять отчёты об ошибках автоматически»
     * (core/telemetry). Ключ лежит в общих prefs, потому что его
     * читают двое: экран настроек (через SettingsRepository) и
     * ErrorReporter, которому нужен ответ ещё до создания контейнера.
     * Умолчание зависит от сборки: в тестовой отправка включена.
     */
    var autoSendErrors: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SEND_ERRORS, defaultAutoSendErrors)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_SEND_ERRORS, value).apply()
        }

    // ── Оформление ──────────────────────────────────────────────────

    var isDarkTheme: Boolean
        get() = prefs.getBoolean(KEY_DARK_THEME, false)
        set(value) {
            prefs.edit().putBoolean(KEY_DARK_THEME, value).apply()
        }

    var fontSizeScale: Float
        get() = prefs.getFloat(KEY_FONT_SCALE, 1.0f)
        set(value) {
            prefs.edit().putFloat(KEY_FONT_SCALE, value).apply()
        }

    // ── Напоминания ─────────────────────────────────────────────────

    var remindersEnabled: Boolean
        get() = prefs.getBoolean(KEY_REMINDERS_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_REMINDERS_ENABLED, value).apply()
        }

    var reminderTime: String
        get() = prefs.getString(KEY_REMINDER_TIME, DEFAULT_REMINDER_TIME)
            ?: DEFAULT_REMINDER_TIME
        set(value) {
            prefs.edit().putString(KEY_REMINDER_TIME, value).apply()
        }

    var reminderFrequency: String
        get() = prefs.getString(KEY_REMINDER_FREQUENCY, FREQUENCY_DAILY)
            ?: FREQUENCY_DAILY
        set(value) {
            prefs.edit().putString(KEY_REMINDER_FREQUENCY, value).apply()
        }

    /** Режим напоминаний: со звуком или тихо (имя ReminderMode). */
    var reminderMode: String
        get() = prefs.getString(KEY_REMINDER_MODE, MODE_SOUND)
            ?: MODE_SOUND
        set(value) {
            prefs.edit().putString(KEY_REMINDER_MODE, value).apply()
        }

    /**
     * Показывали ли предложение поставить защиту приложения.
     *
     * Флаг **на аккаунт**: на одном устройстве может быть несколько
     * профилей, и предложение, показанное одному, не должно лишать
     * его другого — раньше здесь был один глобальный флаг, и новый
     * пользователь на том же телефоне не видел окно установки кода
     * вообще.
     *
     * Старый глобальный ключ ([KEY_SECURITY_PROMPT_SHOWN]) оставлен
     * только для миграции: он больше не влияет на показ, иначе одна
     * отметка, поставленная до v175, навсегда скрыла бы предложение
     * у всех последующих входов.
     */
    fun isSecurityPromptShown(accountId: String): Boolean =
        prefs.getBoolean(securityPromptKey(accountId), false)

    fun setSecurityPromptShown(accountId: String, shown: Boolean) {
        prefs.edit()
            .putBoolean(securityPromptKey(accountId), shown)
            .apply()
    }

    /**
     * Сбрасывает отметку «предложение показано» для аккаунта —
     * вместе со старым глобальным ключом.
     *
     * Нужен, когда код отключили или защиту сбросили: после этого
     * предложение должно появиться снова, а не остаться скрытым
     * навсегда.
     */
    fun resetSecurityPromptShown(accountId: String?) {
        prefs.edit()
            .remove(KEY_SECURITY_PROMPT_SHOWN)
            .apply {
                accountId?.let { remove(securityPromptKey(it)) }
            }
            .apply()
    }

    private fun securityPromptKey(accountId: String): String =
        "$KEY_SECURITY_PROMPT_PREFIX$accountId"

    /**
     * Разрешён ли вход по отпечатку.
     *
     * Отпечаток — только ДОПОЛНИТЕЛЬНЫЙ способ к коду: сам по себе
     * он защиту не включает. По умолчанию — нет, нужно согласие
     * пользователя.
     */
    var biometricUnlockEnabled: Boolean
        get() = prefs.getBoolean(KEY_BIOMETRIC_UNLOCK, false)
        set(value) {
            prefs.edit().putBoolean(KEY_BIOMETRIC_UNLOCK, value).apply()
        }

    /**
     * Несколько времён напоминания за день, формат CSV: "08:00,14:00,20:00".
     * Пустой список означает «пользователь ещё не настраивал»
     * (тогда SettingsRepository переносит старую одиночную настройку).
     */
    var reminderTimes: List<String>
        get() = prefs.getString(KEY_REMINDER_TIMES, null)
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()
        set(value) {
            prefs.edit()
                .putString(KEY_REMINDER_TIMES, value.joinToString(","))
                .apply()
        }

    /**
     * Дни недели для напоминаний в ISO-нумерации (1 — понедельник).
     * Пустой набор — «не настраивалось», мигрируется из старой частоты.
     */
    var reminderDays: Set<Int>
        get() = prefs.getString(KEY_REMINDER_DAYS, null)
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.filter { it in 1..7 }
            ?.toSet()
            ?: emptySet()
        set(value) {
            prefs.edit()
                .putString(KEY_REMINDER_DAYS, value.sorted().joinToString(","))
                .apply()
        }

    var notificationsPermissionRequested: Boolean
        get() = prefs.getBoolean(KEY_PERMISSION_ASKED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PERMISSION_ASKED, value).apply()
        }

    // ── Категории уведомлений (v262) ────────────────────────────────
    //
    // Три категории и один «строгий» режим — как в настройках VK/MAX:
    // «все», «только важные», «никакие» на каждую категорию. Ключи
    // публичные: их читает `NotificationGate` из фоновых процессов
    // (воркер, будильник, приёмник уведомлений), где нет ни контейнера,
    // ни `PreferencesStore` с шифрованием.

    /** Уведомления о новых назначениях опросов («Опросы»). */
    var notifySurveysEnabled: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_SURVEYS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_NOTIFY_SURVEYS, value).apply()
        }

    /** Напоминания «пора пройти опрос» («Напоминания»). */
    var notifyRemindersEnabled: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_REMINDERS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_NOTIFY_REMINDERS, value).apply()
        }

    /** Служебные сообщения («Системные»). */
    var notifySystemEnabled: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_SYSTEM, true)
        set(value) {
            prefs.edit().putBoolean(KEY_NOTIFY_SYSTEM, value).apply()
        }

    /**
     * «Только важные»: важное — это новые назначения от врача.
     *
     * Напоминания и служебные сообщения в этом режиме не приходят вовсе
     * (а не «приходят тихо»): именно так работает «только важные» в
     * настройках VK, и именно это ожидает пациент, который устал от
     * ежедневных пушей.
     */
    var notifyImportantOnly: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_IMPORTANT_ONLY, false)
        set(value) {
            prefs.edit().putBoolean(KEY_NOTIFY_IMPORTANT_ONLY, value).apply()
        }

    /**
     * Сколько уведомлений о назначениях не просмотрено.
     *
     * Счётчик для индикатора на вкладке «Мои опросы»: растёт, когда
     * фон показывает уведомление, и обнуляется, когда пациент открывает
     * вкладку. Хранится в prefs, потому что уведомление показывается в
     * отдельном процессе/подъёме, а вкладка читает значение позже.
     */
    var unreadAssignments: Int
        get() = prefs.getInt(KEY_UNREAD_ASSIGNMENTS, 0).coerceAtLeast(0)
        set(value) {
            prefs.edit().putInt(KEY_UNREAD_ASSIGNMENTS, value.coerceAtLeast(0)).apply()
        }

    /**
     * Когда последний раз показывали системный запрос разрешения на
     * уведомления (v253).
     *
     * Нужен, чтобы отказ не отключал уведомления навсегда: раньше
     * отметка «спрашивали» ставилась один раз, и пациент, случайно
     * нажавший «Не разрешать», больше не видел ни уведомления о новом
     * назначении, ни предложения выдать разрешение — со стороны это
     * выглядело как «уведомления не приходят». Теперь запрос
     * повторяется не чаще раза в неделю, как у точных будильников.
     */
    var notificationsPermissionAskedAt: Long
        get() = prefs.getLong(KEY_PERMISSION_ASKED_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_PERMISSION_ASKED_AT, value).apply()
        }

    /**
     * Спрашивали ли уже про точные будильники.
     *
     * На Android 12+ без `SCHEDULE_EXACT_ALARM` напоминание ставится
     * неточно и может опоздать на часы, но системный экран разрешения
     * сам не откроется. Одно окно с объяснением — и больше не
     * навязываем: решение пользователь может поменять в настройках.
     */
    var exactAlarmPromptShown: Boolean
        get() = prefs.getBoolean(KEY_EXACT_ALARM_PROMPT_SHOWN, false)
        set(value) {
            prefs.edit().putBoolean(KEY_EXACT_ALARM_PROMPT_SHOWN, value).apply()
        }

    /**
     * Когда последний раз показывали предложение точных будильников.
     *
     * «Позже» больше не отключает предложение навсегда: если
     * разрешение так и не выдали, через неделю приложение напомнит
     * снова. Иначе одно случайное закрытие окна оставляло пациента
     * с неточными напоминаниями навсегда.
     */
    var exactAlarmPromptShownAt: Long
        get() = prefs.getLong(KEY_EXACT_ALARM_PROMPT_SHOWN_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_EXACT_ALARM_PROMPT_SHOWN_AT, value).apply()
        }

    /**
     * Времена напоминаний, уже показанные сегодня.
     *
     * Нужны, чтобы напоминание не приходило дважды: будильник
     * показывает уведомление, а резервная периодическая проверка
     * (`ReminderDeliveryWorker`) может сработать следом. Хранится
     * дата и набор времён: при смене даты набор автоматически
     * считается пустым, чистить старые ключи не нужно.
     */
    fun reminderShownTimes(dateIso: String): Set<String> {

        if (prefs.getString(KEY_REMINDER_SHOWN_DATE, null) != dateIso) {
            return emptySet()
        }

        return prefs.getStringSet(KEY_REMINDER_SHOWN_TIMES, emptySet())
            ?.toSet()
            ?: emptySet()
    }

    fun markReminderShown(dateIso: String, time: String) {

        val shown = reminderShownTimes(dateIso)

        prefs.edit()
            .putString(KEY_REMINDER_SHOWN_DATE, dateIso)
            .putStringSet(KEY_REMINDER_SHOWN_TIMES, shown + time)
            .apply()
    }

    /**
     * Флаг-маркер одноразовой миграции времени напоминания
     * (прежнее умолчание 20:00 → 10:00, см. [ReminderTimeDefaults]).
     *
     * Ставится один раз при первом чтении настроек и после этого
     * никогда не снимается: иначе выбранное пациентом время
     * перезаписывалось бы при каждом запуске.
     */
    var reminderDefaultTimeMigrated: Boolean
        get() = prefs.getBoolean(KEY_REMINDER_TIME_MIGRATED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_REMINDER_TIME_MIGRATED, value).apply()
        }

    /**
     * Решения пациента о напоминании по отдельным опросам (v251).
     *
     * Одна строка: `{"template-id":"09:00","другой":"off"}` —
     * `SurveyReminderDecision.encode` собирает её, `.parse` разбирает.
     * Храним строкой, а не через `StringSet`: набор ключей и значений
     * врозь не даёт понять, какое время к какому опросу относится, а
     * отдельный ключ prefs на каждый опрос нечем чистить — опросов
     * может быть много, и их id меняются.
     *
     * Пустая строка — решений нет. Ключ версионирован: если формат
     * придётся поменять, старые решения можно будет прочитать
     * отдельно, а не молча потерять.
     */
    var surveyReminderDecisions: String
        get() = prefs.getString(KEY_SURVEY_REMINDER_TIMES, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_SURVEY_REMINDER_TIMES, value).apply()
        }

    // ── Новые назначения опросов ────────────────────────────────────

    /**
     * Ключи уже виденных назначений (`шаблон|assignedAt`) — по ним
     * «Мои опросы» отличают новое назначение от прежнего.
     *
     * Флаг **на аккаунт**: у каждого пациента свой набор назначений,
     * и после выхода/входа другим пользователем чужие ключи не должны
     * подавлять его уведомления. Значение — только id и моменты
     * времени, названий опросов здесь нет.
     */
    fun assignmentSeenKeys(accountId: String): Set<String> =
        prefs.getStringSet(assignmentSeenKey(accountId), emptySet())
            ?.toSet()
            ?: emptySet()

    fun setAssignmentSeenKeys(accountId: String, keys: Set<String>) {
        prefs.edit()
            .putStringSet(assignmentSeenKey(accountId), keys)
            .apply()
    }

    /**
     * Отмечался ли уже «исходный» набор назначений.
     *
     * При первом запуске у пациента может быть сразу несколько опросов
     * (врач назначил их до установки приложения). Уведомлять о них как
     * о новых нельзя — иначе первый запуск завалил бы шторку. Поэтому
     * самый первый успешный ответ запоминается молча.
     */
    fun isAssignmentBaselineSet(accountId: String): Boolean =
        prefs.getBoolean(assignmentBaselineKey(accountId), false)

    fun setAssignmentBaselineSet(accountId: String) {
        prefs.edit().putBoolean(assignmentBaselineKey(accountId), true).apply()
    }

    /**
     * Ключи назначений, для которых диалог «Вам назначен опрос» ещё
     * не показан. Фоновый воркер может обнаружить назначение при
     * закрытом приложении — очередь переживает закрытие, и диалог
     * появится при следующем открытии.
     */
    fun pendingAssignmentDialogKeys(accountId: String): Set<String> =
        prefs.getStringSet(pendingAssignmentKey(accountId), emptySet())
            ?.toSet()
            ?: emptySet()

    fun setPendingAssignmentDialogKeys(accountId: String, keys: Set<String>) {
        prefs.edit()
            .putStringSet(pendingAssignmentKey(accountId), keys)
            .apply()
    }

    private fun assignmentSeenKey(accountId: String): String =
        "$KEY_ASSIGNMENT_SEEN_PREFIX$accountId"

    private fun assignmentBaselineKey(accountId: String): String =
        "$KEY_ASSIGNMENT_BASELINE_PREFIX$accountId"

    private fun pendingAssignmentKey(accountId: String): String =
        "$KEY_PENDING_ASSIGNMENT_PREFIX$accountId"

    /**
     * Принятие и отклонение назначений пациентом (v259).
     *
     * Набор строк `решение|ключ`: `"accepted|шаблон|assignedAt"` и
     * `"declined|шаблон|assignedAt"`. Ключ назначения — тот же, что у
     * окна и уведомления ([com.example.healthdiary.feature.surveys.domain.AssignmentWatch.key]),
     * поэтому повторное назначение того же опроса (`assignedAt` другой)
     * спрашивается заново.
     *
     * Отсутствие ключа — «решение не принято»: пациент нажал «Позже»
     * либо ещё не видел окно. Именно поэтому хранится не флаг «принято»,
     * а оба решения: по набору без записи нельзя отличить «ещё не
     * спрашивали» от «отклонил».
     *
     * На аккаунт: у каждого пациента на устройстве свои назначения.
     */
    fun assignmentDecisions(accountId: String): Set<String> =
        prefs.getStringSet(assignmentDecisionKey(accountId), emptySet())
            ?.toSet()
            ?: emptySet()

    fun setAssignmentDecisions(accountId: String, entries: Set<String>) {
        prefs.edit()
            .putStringSet(assignmentDecisionKey(accountId), entries)
            .apply()
    }

    /**
     * Одноразовая миграция v259: «всё, что было до обновления, —
     * принято».
     *
     * Флаг, а не вычисление при каждом чтении: набор «виденного»
     * пополняется новыми назначениями постоянно, и «принять всё
     * известное» без флага означало бы принимать каждое новое
     * назначение автоматически — то есть не спрашивать пациента вовсе.
     */
    fun isAssignmentAcceptanceMigrated(accountId: String): Boolean =
        prefs.getBoolean(assignmentAcceptanceKey(accountId), false)

    fun setAssignmentAcceptanceMigrated(accountId: String) {
        prefs.edit()
            .putBoolean(assignmentAcceptanceKey(accountId), true)
            .apply()
    }

    private fun assignmentDecisionKey(accountId: String): String =
        "$KEY_ASSIGNMENT_DECISION_PREFIX$accountId"

    private fun assignmentAcceptanceKey(accountId: String): String =
        "$KEY_ASSIGNMENT_ACCEPTANCE_PREFIX$accountId"

    // ── Состояние фоновой проверки назначений (диагностика) ─────────

    /*
     * Зачем это в prefs. Экран «Уведомления и фон» должен показывать
     * **реальные** значения: когда проверка была в последний раз, чем
     * закончилась и когда будет следующая. Вычислить это задним числом
     * нельзя — запрос уже прошёл, а WorkManager и AlarmManager хранят
     * только будущее расписание. Поэтому каждая проверка оставляет
     * короткую запись здесь.
     *
     * Персональных данных нет: время, признак успеха, источник
     * (`экран`/`воркер`/`будильник`), число новых назначений и ключ
     * последнего уведомления (`шаблон|assignedAt`, без названия опроса).
     * Записи общие на устройство, а не на аккаунт: они про механизм
     * доставки, а не про пациента.
     */

    /** Когда последняя проверка назначений закончилась (мс, 0 — не было). */
    var assignmentCheckAt: Long
        get() = prefs.getLong(KEY_ASSIGNMENT_CHECK_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_ASSIGNMENT_CHECK_AT, value).apply()
        }

    /** Закончилась ли последняя проверка успешно. */
    var assignmentCheckOk: Boolean
        get() = prefs.getBoolean(KEY_ASSIGNMENT_CHECK_OK, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ASSIGNMENT_CHECK_OK, value).apply()
        }

    /** Источник последней проверки (`AssignmentCheckSource.storageValue`). */
    var assignmentCheckSource: String
        get() = prefs.getString(KEY_ASSIGNMENT_CHECK_SOURCE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_ASSIGNMENT_CHECK_SOURCE, value).apply()
        }

    /** Сколько новых назначений нашла последняя проверка. */
    var assignmentCheckFresh: Int
        get() = prefs.getInt(KEY_ASSIGNMENT_CHECK_FRESH, 0)
        set(value) {
            prefs.edit().putInt(KEY_ASSIGNMENT_CHECK_FRESH, value).apply()
        }

    /** Текст ошибки последней проверки (пустой — ошибки не было). */
    var assignmentCheckError: String
        get() = prefs.getString(KEY_ASSIGNMENT_CHECK_ERROR, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_ASSIGNMENT_CHECK_ERROR, value).apply()
        }

    /** Когда последний раз ушло уведомление о назначении (мс, 0 — не было). */
    var assignmentNotificationAt: Long
        get() = prefs.getLong(KEY_ASSIGNMENT_NOTIFICATION_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_ASSIGNMENT_NOTIFICATION_AT, value).apply()
        }

    /** Ключ назначения, о котором пришло последнее уведомление. */
    var assignmentNotificationKey: String
        get() = prefs.getString(KEY_ASSIGNMENT_NOTIFICATION_KEY, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_ASSIGNMENT_NOTIFICATION_KEY, value).apply()
        }

    /**
     * Когда последний раз запускали немедленную проверку при старте.
     *
     * Нужна, чтобы частые перезапуски приложения не превращались в
     * поток запросов (`AssignmentStartCheck`).
     */
    var assignmentImmediateCheckAt: Long
        get() = prefs.getLong(KEY_ASSIGNMENT_IMMEDIATE_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_ASSIGNMENT_IMMEDIATE_AT, value).apply()
        }

    /**
     * Когда поставлен будильник проверки (мс, 0 — не поставлен).
     *
     * AlarmManager не умеет отдавать время уже поставленного будильника,
     * поэтому момент запоминаем сами — иначе диагностика не смогла бы
     * показать «следующий запуск из будильника».
     */
    var assignmentAlarmAt: Long
        get() = prefs.getLong(KEY_ASSIGNMENT_ALARM_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_ASSIGNMENT_ALARM_AT, value).apply()
        }

    /**
     * Когда поставлен ежедневный утренний будильник (мс, 0 — не поставлен).
     *
     * Хранится отдельно от [assignmentAlarmAt]: это два независимых
     * механизма, и диагностика показывает их отдельными строками —
     * иначе «следующий запуск через 15 минут» скрывал бы, что утренний
     * будильник потерян.
     */
    var assignmentMorningAt: Long
        get() = prefs.getLong(KEY_ASSIGNMENT_MORNING_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_ASSIGNMENT_MORNING_AT, value).apply()
        }

    // ── Уведомления пациенту (врач остановил опрос) ─────────────────

    /*
     * Два набора ключей на аккаунт:
     *  • «показано» — сообщение уже всплывало, второй раз не показываем;
     *  • «ждёт отметки» — пациент нажал «Понятно», а сервер не
     *    подтвердил прочтение (нет сети). Хранится, чтобы повторить
     *    POST при следующем запуске, а не потерять отметку.
     *
     * Ключ — числовой id уведомления строкой. Текстов сообщений здесь
     * нет: только идентификаторы, как и у «виденных назначений».
     */
    override fun notificationsShownIds(accountId: String): Set<String> =
        prefs.getStringSet(notificationsShownKey(accountId), emptySet())
            ?.toSet()
            ?: emptySet()

    override fun setNotificationsShownIds(accountId: String, ids: Set<String>) {
        prefs.edit()
            .putStringSet(notificationsShownKey(accountId), ids)
            .apply()
    }

    override fun notificationsPendingReadIds(accountId: String): Set<String> =
        prefs.getStringSet(notificationsPendingReadKey(accountId), emptySet())
            ?.toSet()
            ?: emptySet()

    override fun setNotificationsPendingReadIds(
        accountId: String,
        ids: Set<String>
    ) {
        prefs.edit()
            .putStringSet(notificationsPendingReadKey(accountId), ids)
            .apply()
    }

    private fun notificationsShownKey(accountId: String): String =
        "$KEY_NOTIFICATIONS_SHOWN_PREFIX$accountId"

    private fun notificationsPendingReadKey(accountId: String): String =
        "$KEY_NOTIFICATIONS_PENDING_READ_PREFIX$accountId"

    // ── Блокировка приложения ───────────────────────────────────────

    /**
     * Включена ли защита. По умолчанию — ВЫКЛЮЧЕНА: вход по коду
     * или отпечатку не должен появляться сам, только по выбору
     * пользователя.
     */
    var appLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_LOCK, false)
        set(value) {
            prefs.edit().putBoolean(KEY_APP_LOCK, value).apply()
        }

    /**
     * Состояние защиты от перебора пароля при разблокировке.
     */
    override var appLockFailedAttempts: Int
        get() = prefs.getInt(KEY_APP_LOCK_FAILED, 0)
        set(value) {
            prefs.edit().putInt(KEY_APP_LOCK_FAILED, value).apply()
        }

    override var appLockBlockedUntil: Long
        get() = prefs.getLong(KEY_APP_LOCK_BLOCKED_UNTIL, 0L)
        set(value) {
            prefs.edit().putLong(KEY_APP_LOCK_BLOCKED_UNTIL, value).apply()
        }

    /**
     * Момент последнего ухода приложения в фон (или входа/разблокировки).
     *
     * Единственный «часовой механизм» блокировки: если с этого момента
     * прошло больше LOCK_TIMEOUT, при возврате или холодном старте
     * спрашиваем код. Пока приложение на переднем плане — время
     * не тикает в сторону блокировки.
     */
    var backgroundedAt: Long
        get() = prefs.getLong(KEY_BACKGROUNDED_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_BACKGROUNDED_AT, value).apply()
        }

    /**
     * Хеш четырёхзначного кода-пароля, зашифрованный ключом Keystore.
     * Пароль аккаунта больше не используется для разблокировки:
     * четырёхзначный код вводить на экране блокировки быстрее.
     */
    var appLockPinHash: String?
        get() = crypto.decrypt(prefs.getString(KEY_APP_LOCK_PIN, null))
        set(value) {
            prefs.edit()
                .putString(KEY_APP_LOCK_PIN, value?.let(crypto::encrypt))
                .apply()
        }

    // ── Синхронизация ───────────────────────────────────────────────

    var lastSyncAt: Long
        get() = prefs.getLong(KEY_LAST_SYNC_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_SYNC_AT, value).apply()
        }

    // ── Кэш статистики ──────────────────────────────────────────────

    /**
     * Последний успешный снимок статистики аккаунта (JSON, расшифрован).
     *
     * Статистика — медицинские данные (сколько и каких опросов пройдено,
     * какие дни пропущены), поэтому в prefs лежит только AES-GCM
     * шифротекст с ключом аккаунта. Ключ prefs содержит accountId:
     * снимок одного профиля физически не читается другим.
     *
     * @return расшифрованный JSON либо null, если снимка нет или он
     *         не расшифровался (сменился ключ Keystore)
     */
    fun statisticsCacheJson(accountId: String): String? =
        readEncryptedJson(statisticsCacheKey(accountId), accountId)

    fun setStatisticsCacheJson(accountId: String, json: String?) {
        writeEncryptedJson(statisticsCacheKey(accountId), accountId, json)
    }

    private fun statisticsCacheKey(accountId: String): String =
        "$KEY_STATISTICS_CACHE_PREFIX$accountId"

    // ── Кэш истории прохождений ─────────────────────────────────────

    /**
     * Последняя история прохождений, полученная с сервера
     * (`GET /api/statistics/history`), в виде JSON
     * (`StatisticsHistoryCodec`).
     *
     * Как и сводка статистики, это медицинские данные: какие опросы и
     * когда проходил пациент. Поэтому в prefs лежит только AES-GCM
     * шифротекст с ключом аккаунта — история одного профиля
     * физически не читается ключом другого.
     *
     * @return расшифрованный JSON либо null, если кэша нет или он
     *         не расшифровался (сменился ключ Keystore)
     */
    fun statisticsHistoryCacheJson(accountId: String): String? =
        readEncryptedJson(statisticsHistoryCacheKey(accountId), accountId)

    fun setStatisticsHistoryCacheJson(accountId: String, json: String?) {
        writeEncryptedJson(statisticsHistoryCacheKey(accountId), accountId, json)
    }

    private fun statisticsHistoryCacheKey(accountId: String): String =
        "$KEY_STATISTICS_HISTORY_CACHE_PREFIX$accountId"

    // ── Кэш серверной истории Советчика ─────────────────────────────

    /**
     * Последняя история диалога Советчика, полученная с сервера
     * (`GET /api/helper/history`), в виде JSON.
     *
     * Нужна, когда сети нет: локальная БД хранит только сообщения
     * этого устройства, а серверная история — ещё и диалог,
     * начатый на другом телефоне или до переустановки.
     *
     * Диалог — медицинские данные, поэтому в prefs лежит AES-GCM
     * шифротекст с ключом аккаунта (как у кэша статистики): текст
     * одного профиля физически не читается ключом другого.
     *
     * @return расшифрованный JSON либо null, если кэша нет или он
     *         не расшифровался (сменился ключ Keystore)
     */
    fun helperHistoryCacheJson(accountId: String): String? =
        readEncryptedJson(helperHistoryCacheKey(accountId), accountId)

    fun setHelperHistoryCacheJson(accountId: String, json: String?) {
        writeEncryptedJson(helperHistoryCacheKey(accountId), accountId, json)
    }

    private fun helperHistoryCacheKey(accountId: String): String =
        "$KEY_HELPER_HISTORY_CACHE_PREFIX$accountId"

    // ── Общее для JSON-кэшей ────────────────────────────────────────

    /**
     * Читает зашифрованный JSON-кэш аккаунта.
     *
     * Раньше чтение и запись трёх кэшей (статистика, история
     * статистики, история Советчика) были тремя копиями одного кода —
     * с одинаковыми правилами: шифр ключом аккаунта, пустая строка
     * равна «нет кэша», нерасшифрованное значение считается
     * отсутствующим.
     */
    private fun readEncryptedJson(key: String, accountId: String): String? =
        crypto.decryptFor(accountId, prefs.getString(key, null))

    /**
     * Пишет зашифрованный JSON-кэш аккаунта; `null` и пустая строка
     * стирают запись (иначе после «кэша нет» остался бы пустой
     * шифротекст, который каждый раз расшифровывался бы впустую).
     */
    private fun writeEncryptedJson(key: String, accountId: String, json: String?) {

        val encrypted = json
            ?.takeIf { it.isNotEmpty() }
            ?.let { crypto.encryptFor(accountId, it) }

        val editor = prefs.edit()

        if (encrypted == null) {
            editor.remove(key)
        } else {
            editor.putString(key, encrypted)
        }

        editor.apply()
    }

    // ── Согласие на GigaChat ────────────────────────────────────────

    /**
     * Разрешил ли пользователь отправлять данные Советчика в GigaChat.
     *
     * Флаг хранится **для каждого аккаунта отдельно**: на одном
     * устройстве может быть несколько профилей, и согласие одного
     * не должно открывать отправку за другого. По умолчанию — нет:
     * передача медицинских данных внешнему сервису возможна только
     * после явного «Согласен».
     *
     * Флаг переживает выход из аккаунта (`clearSession` его не
     * трогает): повторно спрашивать согласие при каждом входе
     * было бы навязчиво, а решение пользователь уже принял.
     */
    fun isHelperConsentAccepted(accountId: String): Boolean =
        prefs.getBoolean(helperConsentKey(accountId), false)

    fun setHelperConsentAccepted(accountId: String, accepted: Boolean) {
        prefs.edit()
            .putBoolean(helperConsentKey(accountId), accepted)
            .apply()
    }

    /**
     * Ключ согласия в SharedPreferences: префикс + accountId.
     *
     * Аккаунты в приложении — UUID, но префикс намеренно отделяет
     * согласие от других флагов и не даёт двум аккаунтам случайно
     * прочитать один ключ.
     */
    private fun helperConsentKey(accountId: String): String =
        "$KEY_HELPER_CONSENT_PREFIX$accountId"

    companion object {
        /**
         * Имя файла prefs. Публичное, потому что телеметрия читает
         * переключатель авто-отправки напрямую (`ErrorReporter`), без
         * создания контейнера — это происходит до `Application.onCreate`
         * полностью, в том числе в обработчике падения.
         */
        const val PREFERENCES_NAME = "health_diary_prefs"

        private const val KEY_ACCOUNT_ID = "account_id"
        private const val KEY_SESSION_TOKEN = "session_token"
        private const val KEY_SERVER_TOKEN = "server_token"
        private const val KEY_SERVER_ACCOUNT_ID = "server_account_id"
        private const val KEY_KNOWN_SERVER_ACCOUNT_ID = "known_server_account_id"
        private const val KEY_SERVER_SESSION_EXPIRED = "server_session_expired"
        private const val KEY_ALERTS = "account_alerts"
        private const val KEY_PENDING_PASSWORD_CHANGE = "pending_password_change"
        private const val KEY_PENDING_ACCOUNT_DELETION = "pending_account_deletion"
        private const val KEY_PENDING_ACTION_LOST = "pending_action_lost"

        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_FONT_SCALE = "font_scale"

        private const val KEY_REMINDERS_ENABLED = "reminders_enabled"
        private const val KEY_REMINDER_TIME = "reminder_time"
        private const val KEY_REMINDER_FREQUENCY = "reminder_frequency"
        private const val KEY_REMINDER_TIMES = "reminder_times"
        private const val KEY_REMINDER_DAYS = "reminder_days"
        private const val KEY_REMINDER_MODE = "reminder_mode"
        private const val KEY_SECURITY_PROMPT_SHOWN = "security_prompt_shown"

        /**
         * Префикс ключа «предложение защиты показано»: суффикс — accountId.
         * Как и согласие Советчика, флаг привязан к аккаунту, а не
         * к устройству.
         */
        private const val KEY_SECURITY_PROMPT_PREFIX = "security_prompt_shown_acct_"
        private const val KEY_APP_LOCK_MODE = "app_lock_mode"
        private const val KEY_BIOMETRIC_UNLOCK = "biometric_unlock_enabled"
        private const val KEY_PERMISSION_ASKED = "notifications_permission_asked"

        /** Когда последний раз спрашивали разрешение на уведомления. */
        private const val KEY_PERMISSION_ASKED_AT = "notifications_permission_asked_at"
        private const val KEY_EXACT_ALARM_PROMPT_SHOWN = "exact_alarm_prompt_shown"
        private const val KEY_EXACT_ALARM_PROMPT_SHOWN_AT = "exact_alarm_prompt_shown_at"
        private const val KEY_REMINDER_SHOWN_DATE = "reminder_shown_date"
        private const val KEY_REMINDER_SHOWN_TIMES = "reminder_shown_times"
        private const val KEY_REMINDER_TIME_MIGRATED = "reminder_time_migrated_v2"

        /**
         * Решения о напоминании по опросам (v251), JSON-строка.
         * Суффикс версии — в имени ключа: формат можно поменять, не
         * перезаписывая старые решения.
         */
        private const val KEY_SURVEY_REMINDER_TIMES = "survey_reminder_times_v1"

        private const val KEY_APP_LOCK = "app_lock_enabled"
        private const val KEY_APP_LOCK_FAILED = "app_lock_failed_attempts"
        private const val KEY_APP_LOCK_BLOCKED_UNTIL = "app_lock_blocked_until"
        private const val KEY_APP_LOCK_PIN = "app_lock_pin_hash"
        private const val KEY_BACKGROUNDED_AT = "backgrounded_at"

        private const val KEY_LAST_SYNC_AT = "last_sync_at"

        /**
         * Ключ переключателя авто-отправки отчётов об ошибках.
         * Общий с `core/telemetry/ErrorReporter` — значения должны
         * совпадать, иначе переключатель и отправитель разойдутся.
         */
        const val KEY_AUTO_SEND_ERRORS = "auto_send_errors"

        /**
         * Префикс ключа кэша статистики: суффикс — accountId.
         * Значение — шифротекст AES-GCM (`iv:payload`), не JSON.
         */
        private const val KEY_STATISTICS_CACHE_PREFIX = "statistics_cache_acct_"

        /**
         * Префикс ключа кэша истории прохождений: суффикс — accountId.
         * Значение — AES-GCM шифротекст JSON (`StatisticsHistoryCodec`).
         */
        private const val KEY_STATISTICS_HISTORY_CACHE_PREFIX =
            "statistics_history_cache_acct_"

        /** Префикс ключа согласия на GigaChat: суффикс — accountId. */
        private const val KEY_HELPER_CONSENT_PREFIX = "helper_consent_accepted_"

        /**
         * Префикс ключа кэша серверной истории Советчика: суффикс —
         * accountId, значение — AES-GCM шифротекст JSON
         * (`HelperHistoryCacheCodec`).
         */
        private const val KEY_HELPER_HISTORY_CACHE_PREFIX = "helper_history_cache_acct_"

        /**
         * Префиксы состояния «новых назначений»: суффикс — accountId.
         *
         * [KEY_ASSIGNMENT_SEEN_PREFIX] — набор ключей `шаблон|assignedAt`;
         * [KEY_ASSIGNMENT_BASELINE_PREFIX] — «исходный набор уже
         * запомнен» (первый запуск не должен уведомлять обо всём);
         * [KEY_PENDING_ASSIGNMENT_PREFIX] — назначения, для которых
         * диалог ещё не показан.
         */
        private const val KEY_ASSIGNMENT_SEEN_PREFIX = "assignment_seen_acct_"
        private const val KEY_ASSIGNMENT_BASELINE_PREFIX = "assignment_baseline_acct_"
        private const val KEY_PENDING_ASSIGNMENT_PREFIX = "assignment_pending_acct_"

        /**
         * Префиксы принятия/отклонения назначений (v259): суффикс —
         * accountId.
         *
         * [KEY_ASSIGNMENT_DECISION_PREFIX] — набор строк
         * `решение|шаблон|assignedAt`; [KEY_ASSIGNMENT_ACCEPTANCE_PREFIX] —
         * «миграция „всё до обновления принято“ уже выполнена».
         */
        private const val KEY_ASSIGNMENT_DECISION_PREFIX =
            "assignment_decision_acct_"
        private const val KEY_ASSIGNMENT_ACCEPTANCE_PREFIX =
            "assignment_acceptance_acct_"

        /**
         * Состояние фоновой проверки назначений для диагностики
         * («Уведомления и фон»): время, признак успеха, источник, число
         * новых, текст ошибки, последнее уведомление и расписание
         * будильника. Префиксов нет: состояние про механизм доставки,
         * а не про пациента.
         */
        private const val KEY_ASSIGNMENT_CHECK_AT = "assignment_check_at"
        private const val KEY_ASSIGNMENT_CHECK_OK = "assignment_check_ok"
        private const val KEY_ASSIGNMENT_CHECK_SOURCE = "assignment_check_source"
        private const val KEY_ASSIGNMENT_CHECK_FRESH = "assignment_check_fresh"
        private const val KEY_ASSIGNMENT_CHECK_ERROR = "assignment_check_error"
        private const val KEY_ASSIGNMENT_NOTIFICATION_AT = "assignment_notification_at"
        private const val KEY_ASSIGNMENT_NOTIFICATION_KEY = "assignment_notification_key"
        private const val KEY_ASSIGNMENT_IMMEDIATE_AT = "assignment_immediate_at"
        private const val KEY_ASSIGNMENT_ALARM_AT = "assignment_alarm_at"
        private const val KEY_ASSIGNMENT_MORNING_AT = "assignment_morning_at"

        /**
         * Префиксы состояния уведомлений: суффикс — accountId.
         *
         * [KEY_NOTIFICATIONS_SHOWN_PREFIX] — id уведомлений, уже
         * показанных пациенту; [KEY_NOTIFICATIONS_PENDING_READ_PREFIX] —
         * id, по которым «Понятно» нажато, а сервер прочтение ещё не
         * подтвердил.
         */
        private const val KEY_NOTIFICATIONS_SHOWN_PREFIX =
            "notification_shown_acct_"
        private const val KEY_NOTIFICATIONS_PENDING_READ_PREFIX =
            "notification_pending_read_acct_"

        /**
         * Умолчание для старых ключей напоминания — 10:00.
         * Прежнее умолчание (20:00) переносится миграцией
         * [com.example.healthdiary.core.settings.ReminderTimeDefaults].
         */
        const val DEFAULT_REMINDER_TIME = ReminderTimeDefaults.DEFAULT

        /**
         * Ключи категорий уведомлений (v262).
         *
         * Публичные, потому что их читает `NotificationGate` — из
         * фоновых процессов, где нет ни контейнера, ни этого класса:
         * создавать `PreferencesStore` там пришлось бы вместе с
         * `CryptoManager` ради четырёх булевых значений.
         */
        const val KEY_NOTIFY_SURVEYS = "notify_surveys_enabled"
        const val KEY_NOTIFY_REMINDERS = "notify_reminders_enabled"
        const val KEY_NOTIFY_SYSTEM = "notify_system_enabled"
        const val KEY_NOTIFY_IMPORTANT_ONLY = "notify_important_only"
        const val KEY_UNREAD_ASSIGNMENTS = "unread_assignments_count"

        /** Значения [pendingActionLost]: какая операция потеряна. */
        const val LOST_PASSWORD_CHANGE = "PASSWORD"
        const val LOST_ACCOUNT_DELETION = "DELETION"


        const val MODE_SOUND = "SOUND"
        const val MODE_SILENT = "SILENT"

        const val FREQUENCY_DAILY = "DAILY"
        const val FREQUENCY_WEEKDAYS = "WEEKDAYS"
        const val FREQUENCY_WEEKLY = "WEEKLY"
    }
}
