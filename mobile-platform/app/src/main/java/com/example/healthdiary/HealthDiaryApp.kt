package com.example.healthdiary

import android.app.Application
import android.content.pm.ApplicationInfo
import com.example.healthdiary.core.crash.CrashReportCenter
import com.example.healthdiary.core.notifications.NotificationChannels
import com.example.healthdiary.core.notifications.ReminderSchedulerRefresher
import com.example.healthdiary.core.telemetry.Breadcrumbs
import com.example.healthdiary.core.telemetry.ErrorReporter
import com.example.healthdiary.data.remote.RetrofitClient
import com.example.healthdiary.di.AppContainer
import kotlinx.coroutines.launch

/**
 * Точка входа приложения: держит контейнер зависимостей
 * и глобальные подсистемы (синхронизация, напоминания).
 */
class HealthDiaryApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()

        /*
         * Журнал действий — раньше отчёта о сбое: обработчик падения
         * читает из него последние события, а установка должна успеть
         * до того, как что-нибудь сломается на старте.
         */
        Breadcrumbs.install(filesDir)

        /*
         * Отправка отчётов об ошибках — тоже до перехватчика падений:
         * падение при создании контейнера уже должно попадать в
         * приватную очередь (filesDir/telemetry). Сама отправка
         * разрешена только тестовой сборке и включённому переключателю.
         */
        ErrorReporter.install(this)

        /*
         * Отчёт о сбое — раньше всего остального: если что-то упадёт
         * при создании контейнера или каналов уведомлений, файл отчёта
         * уже должен уметь записаться. Ставит
         * `Thread.setDefaultUncaughtExceptionHandler`, который пишет
         * `filesDir/crash/last_crash.txt` (версия, устройство, стек) и
         * затем передаёт падение прежнему обработчику.
         *
         * Дальше отчёт показывает само приложение: окно на Главной
         * «Приложение закрылось в прошлый раз» и пункт «Отчёт об
         * ошибке» в настройках (см. `core/crash`).
         */
        CrashReportCenter.install(this)

        Breadcrumbs.event("app:start")

        /*
         * Тела HTTP-запросов содержат ответы на медицинские опросы.
         * Полное логирование разрешаем только в debuggable-сборке:
         * в release logcat не должен накапливать эти данные.
         */
        RetrofitClient.setVerboseLogging(isDebuggable())

        container = AppContainer(this)

        // Каналы уведомлений обязаны существовать до первой отправки.
        NotificationChannels.ensure(this)

        /*
         * Расписание напоминаний восстанавливаем в фоне.
         *
         * `refresh` — это снятие и постановка будильников: запросы к
         * AlarmManager и NotificationManager через binder, по одному на
         * слот и на каждое опросное напоминание. На главном потоке в
         * `onCreate` это десятки обращений до первого кадра, хотя
         * напоминание всё равно не может сработать раньше, чем через
         * несколько минут. Первый же вызов в `MainActivity`
         * (`LaunchedEffect` на смену сессии) повторит refresh, так что
         * пропустить постановку будильников нельзя.
         */
        container.appScope.launch {
            ReminderSchedulerRefresher.refresh(container)
        }
    }

    private fun isDebuggable(): Boolean =
        applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
}
