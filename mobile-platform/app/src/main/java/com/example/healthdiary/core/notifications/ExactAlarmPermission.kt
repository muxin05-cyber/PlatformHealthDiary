package com.example.healthdiary.core.notifications

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * Разрешение на точные будильники (Android 12+).
 *
 * До Android 12 приложение ставило точные будильники без спроса.
 * Начиная с Android 12 (`API 31`) для этого нужно отдельное
 * разрешение `SCHEDULE_EXACT_ALARM`: без него `setExact*` бросает
 * `SecurityException`, а `setAndAllowWhileIdle` (неточный будильник)
 * может сработать с опозданием на час и больше. Именно из-за этого
 * напоминания «иногда не приходили».
 *
 * Здесь собраны три вещи: проверка «можно ли», правило «пора ли
 * просить разрешение» и интент системного экрана, где оно выдаётся.
 *
 * `USE_EXACT_ALARM` намеренно не объявлен: по политике Google Play он
 * разрешён только будильникам и календарям, а дневнику здоровья
 * нужен только `SCHEDULE_EXACT_ALARM`.
 */
object ExactAlarmPermission {

    /** Android 12 (API 31) — первая версия с отдельным разрешением. */
    const val MIN_API = 31

    /**
     * Чистое правило «надо показать кнопку разрешения».
     *
     * Не зависит от Android, поэтому проверяется JVM-тестом:
     * до Android 12 разрешение не нужно вообще, а начиная с него —
     * ровно тогда, когда система его не дала.
     */
    fun isRequestRequired(sdkInt: Int, allowed: Boolean): Boolean =
        sdkInt >= MIN_API && !allowed

    /**
     * Разрешены ли точные будильники на этом устройстве.
     * На Android 11 и ниже ограничения нет — там всегда `true`.
     */
    fun isAllowed(context: Context): Boolean {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true

        val manager =
            context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

        return manager?.canScheduleExactAlarms() ?: false
    }

    /**
     * Системный экран «Будильники и напоминания» для этого приложения.
     *
     * Вызывать только на Android 12+: на старых версиях такого экрана
     * нет. Если производитель его не показал, экран откроется
     * с ошибкой — тогда UI переходит на [appSettingsIntent].
     */
    fun requestIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            Uri.fromParts("package", context.packageName, null)
        )

    /**
     * Резервный вариант: карточка приложения в системных настройках.
     * Здесь тоже есть переключатель точных будильников (Android 12+),
     * и он точно существует на любом устройстве.
     */
    fun appSettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
}
