package com.example.healthdiary.core.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.healthdiary.HealthDiaryApp
import com.example.healthdiary.core.diagnostics.AssignmentCheckPlan
import com.example.healthdiary.core.diagnostics.AssignmentCheckSource
import com.example.healthdiary.feature.surveys.domain.AssignmentAlert
import java.util.concurrent.TimeUnit

/**
 * Фоновая проверка новых назначений опросов.
 *
 * Пока приложение закрыто, узнать о назначении врача больше неоткуда:
 * `GET api/surveys/mine` — обычный запрос, push-уведомлений у проекта
 * нет. Проверку запускают три механизма (см.
 * [com.example.healthdiary.core.diagnostics.AssignmentCheckPlan]):
 *
 *  - **эта периодическая задача** — каждые [INTERVAL_MINUTES] минут
 *    (минимум платформы), сохраняется на диск и ждёт сети;
 *  - **будильник AlarmManager** ([com.example.healthdiary.core
 *    .notifications.AssignmentCheckAlarm]) — ставит одноразовую задачу
 *    через [enqueueNow], когда процесс уже поднят;
 *  - **старт приложения** — немедленная проверка
 *    (`AppContainer.requestStartAssignmentCheck`), чтобы не ждать
 *    первого срабатывания фона.
 *
 * Требуется сеть (`NetworkType.CONNECTED`) — без неё запрос заведомо
 * упадёт, а задача просто дождётся подключения. Задачи уникальны по
 * имени: повторная постановка не плодит дубликаты
 * ([ExistingPeriodicWorkPolicy.UPDATE] и [ExistingWorkPolicy.KEEP]).
 *
 * Найденные назначения:
 *  - показываются локальным уведомлением «Вам назначен опрос «…»»
 *    (разрешение на уведомления спрашивается при первом запуске,
 *    см. MainActivity);
 *  - кладутся в очередь диалога, поэтому при следующем открытии
 *    приложения пациент увидит и диалог «Вам назначен опрос»;
 *  - ставят цепочку ежедневных напоминаний на 5 дней (v253): пациент
 *    может смахнуть уведомление или нажать «Позже», но опрос не должен
 *    из-за этого потеряться (см.
 *    [com.example.healthdiary.core.notifications.AssignmentReminderPlan]).
 *    Ставит её `SurveyAssignmentWatcher.check`, то есть этот же запуск:
 *    экран «Мои опросы» получает её тем же путём, когда приложение
 *    открыто.
 *
 * Кроме самой проверки задача записывает её итог в журнал диагностики
 * (`AssignmentCheckLog`): экран «Уведомления и фон» показывает время,
 * источник и результат. Источник приходит во входных данных
 * ([KEY_SOURCE]): будильник ставит задачу с `alarm`, старт приложения —
 * с `worker`.
 */
class MySurveysWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {

        val app = applicationContext as? HealthDiaryApp
            ?: return Result.failure()

        val container = app.container

        val preferences = container.preferences

        val source = AssignmentCheckSource.fromStorage(
            inputData.getString(KEY_SOURCE)
        ) ?: AssignmentCheckSource.WORKER

        /*
         * Нет локального аккаунта или серверной сессии — проверять
         * нечего: `mine` требует токен, а без него сервер ответит 401.
         */
        val accountId = preferences.accountId ?: return Result.success()

        if (preferences.serverToken.isNullOrBlank()) return Result.success()

        val check = container.assignmentWatcher
            /*
             * Ошибка сети/сервера: следующая проверка всё равно будет по
             * расписанию, поэтому `retry` не нужен — он только добавил
             * бы экспоненциальную паузу поверх периода.
             */
            .check(accountId = accountId, markSeen = false, source = source)
            .getOrNull() ?: return Result.success()

        /*
         * Показ уведомлений и отметка «виденного» — одно правило
         * (v258, `AssignmentAlert`): «виденным» назначение становится
         * только после реального показа. Если нет разрешения на
         * уведомления или канал назначений выключен, следующая попытка
         * снова увидит назначение новым, а не потеряет его навсегда.
         *
         * Через `announceAssignments`, а не напрямую через нотификатор:
         * контейнер заодно записывает время последнего уведомления для
         * диагностики.
         */
        AssignmentAlert(
            notify = { fresh -> container.announceAssignments(fresh) },
            markSeen = { items ->
                container.assignmentWatcher.markSeen(accountId, items)
            }
        ).onEmission(fresh = check.fresh, all = check.items)

        /*
         * Проверка отработала — сразу ставим следующий будильник. Он
         * ставится и в получателе будильника, и здесь: если получатель
         * не смог (нет разрешения на точные будильники, прошивка
         * отказала), повторная постановка после реального запроса
         * вернёт расписание.
         */
        container.scheduleAssignmentAlarm()

        return Result.success()
    }

    companion object {

        /**
         * Имя периодической задачи. Публичное: по нему диагностика
         * читает состояние и время следующего запуска
         * (`WorkManager.getWorkInfosForUniqueWork`).
         */
        const val UNIQUE_PERIODIC_NAME = "health_diary_new_assignments"

        /**
         * Имя одноразовой проверки (будильник, старт приложения).
         * Отдельное от периодической: `enqueueUniqueWork` и
         * `enqueueUniquePeriodicWork` живут в разных пространствах имён
         * только формально, а перепутать их — получить отмену периода.
         */
        private const val UNIQUE_NOW_NAME = "health_diary_new_assignments_now"

        /** Кто поставил одноразовую проверку (`AssignmentCheckSource`). */
        const val KEY_SOURCE = "source"

        /**
         * 15 минут — минимум периодических задач WorkManager. До этой
         * версии стояло 20, и назначение врача могло «не приходить» до
         * получаса.
         */
        private val INTERVAL_MINUTES = AssignmentCheckPlan.INTERVAL_MINUTES

        /** Ставит периодическую проверку; дубликат не создаётся. */
        fun schedule(context: Context) {

            runCatching {

                val request = PeriodicWorkRequestBuilder<MySurveysWorker>(
                    INTERVAL_MINUTES, TimeUnit.MINUTES
                )
                    .setConstraints(networkConstraints())
                    .build()

                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    UNIQUE_PERIODIC_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request
                )
            }
        }

        /**
         * Поставить одноразовую проверку «как можно скорее».
         *
         * Используется будильником и стартом приложения.
         * `ExistingWorkPolicy.KEEP`: пока поставленная ранее проверка
         * ещё не выполнена (например, ждёт сети), вторая не создаётся —
         * иначе будильник каждые 15 минут добавлял бы в очередь новую
         * задачу, и после появления сети они выполнились бы подряд.
         */
        fun enqueueNow(
            context: Context,
            source: AssignmentCheckSource
        ) {

            runCatching {

                val request = OneTimeWorkRequestBuilder<MySurveysWorker>()
                    .setConstraints(networkConstraints())
                    .setInputData(workDataOf(KEY_SOURCE to source.storageValue))
                    .build()

                WorkManager.getInstance(context).enqueueUniqueWork(
                    UNIQUE_NOW_NAME,
                    ExistingWorkPolicy.KEEP,
                    request
                )
            }
        }

        /** Без сети запрос `mine` заведомо упадёт — задача ждёт сети. */
        private fun networkConstraints(): Constraints =
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
    }
}
