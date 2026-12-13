package com.example.healthdiary.core.diagnostics

import com.example.healthdiary.core.util.DateFormats

/**
 * Подписи экрана «Уведомления и фон».
 *
 * Экран отвечает на вопрос «почему уведомление не пришло», поэтому
 * каждая строка — не флаг, а объяснение: «разрешено», «запрещено —
 * уведомления не показываются», «включён · важность: высокая».
 *
 * Здесь только чистые функции: ни Android, ни сети. Их поведение
 * покрыто юнит-тестом (`NotificationDiagnosticsFormatTest`), а экран
 * настроек остаётся тонким.
 */
object NotificationDiagnosticsFormat {

    /** Android 13 (API 33) — первая версия, где спрашивают разрешение. */
    const val MIN_API_PERMISSION = 33

    /** Значения `NotificationManagerCompat.IMPORTANCE_*`. */
    const val IMPORTANCE_NONE = 0
    const val IMPORTANCE_MIN = 1
    const val IMPORTANCE_LOW = 2
    const val IMPORTANCE_DEFAULT = 3
    const val IMPORTANCE_HIGH = 4

    /** Сколько символов ключа назначения показывать: остальное — «…». */
    const val KEY_LABEL_LIMIT = 22

    /**
     * Строка «разрешены ли уведомления».
     *
     * До Android 13 разрешения нет вовсе, и честный ответ — «разрешено»:
     * иначе пациент на телефоне с Android 12 искал бы в настройках
     * несуществующий переключатель.
     */
    fun permissionLabel(sdkInt: Int, granted: Boolean): String = when {
        sdkInt < MIN_API_PERMISSION ->
            "разрешено · Android ${sdkInt - 10} и ниже не спрашивает разрешение"

        granted -> "разрешено"

        else -> "запрещено — телефон выбрасывает уведомления"
    }

    /** Строка о канале назначений: включён и насколько важен. */
    fun channelLabel(enabled: Boolean, importance: Int): String = when {
        !enabled || importance == IMPORTANCE_NONE ->
            "выключен — уведомления о назначениях не показываются"

        else -> "включён · важность: ${importanceLabel(importance)}"
    }

    /** Подпись важности канала. */
    fun importanceLabel(importance: Int): String = when (importance) {
        IMPORTANCE_HIGH -> "высокая (плашка и звук)"
        IMPORTANCE_DEFAULT -> "обычная"
        IMPORTANCE_LOW -> "низкая (только строка в шторке)"
        IMPORTANCE_MIN -> "минимальная"
        IMPORTANCE_NONE -> "уведомления выключены"
        else -> "неизвестная"
    }

    /**
     * Строка об оптимизации батареи.
     *
     * `isIgnoringBatteryOptimizations == true` — приложению разрешено
     * работать в фоне без ограничений; иначе система вправе заморозить
     * его и не запускать ни задачу WorkManager, ни будильник.
     */
    fun batteryLabel(ignoringOptimizations: Boolean): String =
        if (ignoringOptimizations) {
            "без ограничений — фоновая работа разрешена"
        } else {
            "система ограничивает фон — проверка может не запускаться"
        }

    /**
     * Предупреждение под строкой об оптимизации батареи.
     *
     * Показывается только когда оптимизация включена: именно так
     * выглядит самая частая причина «в некоторые дни уведомление не
     * приходит» — система не будит приложение, и ни одно уведомление не
     * показывается, потому что проверка не запускалась вовсе.
     * `null` — предупреждать не о чем.
     */
    fun batteryWarning(ignoringOptimizations: Boolean): String? =
        if (ignoringOptimizations) {
            null
        } else {
            "Оптимизация батареи включена: в некоторые дни система может " +
                    "не запускать ни фоновую проверку, ни будильник. " +
                    "Нажмите «Отключить оптимизацию», чтобы разрешить " +
                    "приложению работать в фоне."
        }

    /**
     * Huawei и Honor требуют отдельного разрешения на автозапуск: без
     * него приложение не получает ни будильников, ни задач WorkManager,
     * и никакая настройка внутри приложения этого не покажет.
     */
    fun isHuawei(manufacturer: String?, brand: String?): Boolean {

        val text = "${manufacturer.orEmpty()} ${brand.orEmpty()}".lowercase()

        return HUAWEI_VENDORS.any { vendor -> vendor in text }
    }

    /** Подсказка для Huawei/Honor: где включается автозапуск. */
    const val HUAWEI_HINT =
        "Huawei и Honor: Настройки → Батарея → Запуск приложений → " +
                "выберите приложение → вручную → включите все три пункта " +
                "(автозапуск, косвенный запуск, работа в фоне)."

    /** Общая подсказка, если производитель не Huawei. */
    const val BATTERY_HINT =
        "Если проверки не запускаются, разрешите приложению работать " +
                "в фоне в настройках телефона."

    /** Строка «последняя проверка назначений». */
    fun lastCheckLabel(record: AssignmentCheckRecord?, now: Long): String {

        if (record == null) {
            return "ещё не запускалась"
        }

        val source = record.source?.label ?: "источник неизвестен"

        val whenText = "${pointLabel(record.at)} · ${elapsedLabel(record.at, now)}"

        return if (record.ok) {
            "$whenText · успешно · проверял: $source · новых: ${record.freshCount}"
        } else {
            val reason = record.error?.takeIf { it.isNotBlank() }
                ?: "неизвестная ошибка"

            "$whenText · ошибка: $reason · проверял: $source"
        }
    }

    /**
     * Строка «следующий запуск фоновой проверки».
     *
     * Три независимых механизма показываются отдельно: WorkManager может
     * «стоять» (`ENQUEUED` без сети) или быть отменён производителем,
     * 15-минутный будильник — потеряться в глубоком Doze, а утренний —
     * сработать. Одна строка «через 15 минут» скрывала бы, что один из
     * механизмов не работает вовсе.
     *
     * @param workState `WorkInfo.State.name` или `null`, если данных нет
     * @param workNextAt `nextScheduleTimeMillis` (0 — не запланировано)
     * @param alarmAt когда поставлен 15-минутный будильник (0 — не поставлен)
     * @param morningAt когда поставлен ежедневный утренний (0 — не поставлен)
     */
    fun nextRunLabel(
        workState: String?,
        workNextAt: Long,
        alarmAt: Long,
        morningAt: Long,
        now: Long
    ): String {

        val work = if (workState.isNullOrBlank()) {
            "WorkManager: нет задачи"
        } else {
            "WorkManager: ${workStateLabel(workState)}" +
                    " · " + scheduleMomentLabel(workNextAt, now)
        }

        val alarm = if (alarmAt <= 0L) {
            "будильник: не поставлен"
        } else {
            "будильник: " + scheduleMomentLabel(alarmAt, now)
        }

        val morning = if (morningAt <= 0L) {
            "утренний: не поставлен"
        } else {
            "утренний: " + scheduleMomentLabel(morningAt, now)
        }

        return "$work\n$alarm\n$morning"
    }

    /** Состояние задачи WorkManager по-русски. */
    fun workStateLabel(state: String): String = when (state.uppercase()) {
        "ENQUEUED" -> "в очереди"
        "RUNNING" -> "выполняется"
        "SUCCEEDED" -> "выполнена, ждёт следующего периода"
        "FAILED" -> "провалена"
        "BLOCKED" -> "заблокирована"
        "CANCELLED" -> "отменена"
        else -> state.lowercase()
    }

    /**
     * Когда наступит момент [at]: «через 12 мин» либо «просрочено на 3 мин».
     * Прошедший момент тоже показываем — иначе «просрочено» выглядело бы
     * как исправное расписание.
     */
    fun scheduleMomentLabel(at: Long, now: Long): String {

        if (at <= 0L) return "время неизвестно"

        val delta = at - now

        return when {
            delta <= 0L -> "просрочено на ${durationLabel(-delta)}"
            else -> "через ${durationLabel(delta)}"
        }
    }

    /** Строка «последнее уведомление о назначении». */
    fun lastNotificationLabel(
        record: AssignmentNotificationRecord?,
        now: Long
    ): String {

        if (record == null) {
            return "ещё не показывалось"
        }

        return "${pointLabel(record.at)} · ${elapsedLabel(record.at, now)}" +
                " · ключ: ${shortKeyLabel(record.key)}"
    }

    /** Сколько назначений ждёт показа. */
    fun pendingLabel(count: Int): String =
        if (count <= 0) {
            "нет"
        } else {
            "$count — показаны будут при открытии «Моих опросов»"
        }

    /** Итог кнопки «Проверить сейчас». */
    fun manualResultLabel(result: ManualCheckResult): String = when (result) {
        is ManualCheckResult.FoundNew -> if (result.shown) {
            "Новых назначений: ${result.count} — уведомление показано"
        } else {
            "Новых назначений: ${result.count}, но уведомление не показано: " +
                    "запрещены уведомления или выключен канал. Назначение не " +
                    "потеряно — оно появится, когда разрешение выдадут."
        }

        ManualCheckResult.NothingNew -> "Новых назначений нет"

        ManualCheckResult.NoSession ->
            "Нет серверной сессии — войдите заново, чтобы проверить назначения"

        ManualCheckResult.Offline -> "Нет интернета — проверка не выполнялась"

        is ManualCheckResult.Failed -> "Ошибка проверки: ${result.message}"
    }

    /**
     * Ключ назначения для показа: `шаблон|assignedAt` обрезается.
     *
     * Полный ключ длинный и в строке не читается, а главное в нём —
     * момент назначения. Название опроса не выводится: это медицинские
     * данные, а строка нужна для сверки с logcat.
     */
    fun shortKeyLabel(key: String): String {

        val value = key.trim()

        if (value.isEmpty()) return "нет"

        return if (value.length <= KEY_LABEL_LIMIT) {
            value
        } else {
            value.take(KEY_LABEL_LIMIT) + "…"
        }
    }

    /** Точка во времени: «24.11, 21:40». */
    fun pointLabel(at: Long): String =
        if (at <= 0L) "—" else DateFormats.shortDateTime(at)

    /** «только что», «5 мин назад», «2 ч назад», «3 дн назад». */
    fun elapsedLabel(at: Long, now: Long): String =
        if (at <= 0L) {
            "неизвестно"
        } else {
            "${durationLabel((now - at).coerceAtLeast(0L))} назад"
        }

    /** Длительность по-русски: «меньше минуты», «5 мин», «2 ч 10 мин». */
    fun durationLabel(millis: Long): String {

        val totalMillis = millis.coerceAtLeast(0L)

        val minutes = totalMillis / 60_000L

        if (minutes < 1L) return "меньше минуты"

        if (minutes < 60L) return "$minutes мин"

        val hours = minutes / 60L

        if (hours < 24L) {
            val restMinutes = minutes % 60L

            return if (restMinutes == 0L) "$hours ч" else "$hours ч $restMinutes мин"
        }

        val days = hours / 24L

        return "$days дн"
    }

    /** Производители, у которых нужен «Запуск приложений». */
    private val HUAWEI_VENDORS = listOf("huawei", "honor")
}
