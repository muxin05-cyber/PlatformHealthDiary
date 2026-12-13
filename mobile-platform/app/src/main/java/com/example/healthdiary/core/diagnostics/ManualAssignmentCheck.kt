package com.example.healthdiary.core.diagnostics

import com.example.healthdiary.data.repository.AssignmentCheck
import com.example.healthdiary.feature.surveys.domain.AssignmentAlert
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import java.io.IOException

/**
 * Итог кнопки «Проверить сейчас» на экране «Уведомления и фон».
 *
 * Результат показывается текстом под кнопкой: пациенту нужно понять, что
 * именно произошло. «Ничего не произошло» здесь — плохой ответ: без сети
 * и при истёкшей сессии нужны разные слова и разные действия.
 */
sealed interface ManualCheckResult {

    /**
     * Проверка нашла новые назначения.
     *
     * @param count сколько новых
     * @param shown удалось ли показать системное уведомление; `false` —
     *        нет разрешения `POST_NOTIFICATIONS` или выключен канал, и
     *        назначение **не** помечено «виденным» (будет показано,
     *        когда разрешение появится)
     */
    data class FoundNew(val count: Int, val shown: Boolean) : ManualCheckResult

    /** Новых назначений нет — список совпал с «виденным». */
    data object NothingNew : ManualCheckResult

    /** Нет локального аккаунта или серверной сессии: запрос вернул бы 401. */
    data object NoSession : ManualCheckResult

    /** Нет интернета — запрос даже не начинали. */
    data object Offline : ManualCheckResult

    /** Сервер ответил ошибкой или произошёл разбор ответа. */
    data class Failed(val message: String) : ManualCheckResult
}

/**
 * Немедленная проверка назначений по кнопке «Проверить сейчас».
 *
 * Отличается от фоновой тем, что её запускает пациент, и он **ждёт**
 * ответа: поэтому результат возвращается наружу и показывается текстом,
 * а не уходит только в logcat. Отсюда два правила:
 *
 *  - без сети запрос не отправляем вовсе — ответ «нет интернета»
 *    мгновенный, а не через таймаут Retrofit;
 *  - ошибка не пробрасывается исключением: `401`, обрыв сети и «сервер
 *    недоступен» — это нормальные исходы проверки, а не падение.
 *
 * Показ уведомления и отметка «виденного» — через [AssignmentAlert]: то
 * же правило, что у воркера и экрана. Если разрешения на уведомления
 * нет, назначение не помечается виденным и будет показано позже.
 *
 * Класс чистый (без Android), поэтому проверяется юнит-тестом
 * (`ManualAssignmentCheckTest`): «Проверить сейчас» возвращает результат
 * и не падает без сети/401.
 */
class ManualAssignmentCheck(
    /** Есть ли аккаунт и серверный токен. */
    private val hasSession: () -> Boolean,
    /** Есть ли сеть прямо сейчас. */
    private val isOnline: () -> Boolean,
    /** Чтение `GET api/surveys/mine` без изменения состояния «виденного». */
    private val check: suspend () -> Result<AssignmentCheck>,
    /** Показ системных уведомлений; возвращает те, что реально ушли. */
    private val notify: (List<MySurveyItem>) -> List<MySurveyItem>,
    /** Отметка «виденного» — только после реального показа. */
    private val markSeen: (List<MySurveyItem>) -> Unit
) {

    /** Выполнить проверку и вернуть итог для экрана. */
    suspend fun run(): ManualCheckResult {

        if (!isOnline()) return ManualCheckResult.Offline

        if (!hasSession()) return ManualCheckResult.NoSession

        val result = try {
            check()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            return classify(error)
        }

        val assignment = result.getOrElse { error ->
            return classify(error)
        }

        val outcome = AssignmentAlert(
            notify = notify,
            markSeen = markSeen
        ).onEmission(fresh = assignment.fresh, all = assignment.items)

        /*
         * Показ не удался (нет разрешения или канал выключен) —
         * назначение не помечено «виденным», но пациент всё равно должен
         * узнать, что оно есть: цифру показываем, а рядом объясняем,
         * почему уведомление не появилось.
         */
        if (outcome.shown.isNotEmpty()) {
            return ManualCheckResult.FoundNew(outcome.shown.size, shown = true)
        }

        if (outcome.failed.isNotEmpty()) {
            return ManualCheckResult.FoundNew(outcome.failed.size, shown = false)
        }

        return ManualCheckResult.NothingNew
    }

    /**
     * Разбор ошибки запроса в понятный итог.
     *
     * `remoteResult` кладёт исходную ошибку в `cause`, поэтому причину
     * ищем по цепочке: `IOException` — нет сети, `401` — сессия.
     */
    private fun classify(error: Throwable): ManualCheckResult {

        var current: Throwable? = error
        var depth = 0

        while (current != null && depth < MAX_CAUSE_DEPTH) {

            when (current) {
                is IOException -> return ManualCheckResult.Offline

                is HttpException -> return when (current.code()) {
                    HTTP_UNAUTHORIZED -> ManualCheckResult.NoSession
                    else -> ManualCheckResult.Failed(
                        error.message ?: FALLBACK_ERROR
                    )
                }
            }

            if (current.cause === current) break

            current = current.cause
            depth++
        }

        return ManualCheckResult.Failed(error.message ?: FALLBACK_ERROR)
    }

    private companion object {

        const val HTTP_UNAUTHORIZED = 401

        /** Глубина разбора `cause`: больше не нужно, но и не зациклится. */
        const val MAX_CAUSE_DEPTH = 8

        const val FALLBACK_ERROR = "Не удалось проверить назначения"
    }
}
