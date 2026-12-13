package com.example.healthdiary.feature.onboarding.domain

import com.example.healthdiary.feature.profile.domain.model.UserProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Нужен ли пациенту шаг «О себе».
 *
 * [Completed] — знакомство уже состоялось (по отметке на устройстве или
 * по заполненному профилю с сервера), шаг не показывается.
 * [Required] — профиль пуст, онбординг показывается как новому
 * пользователю.
 */
enum class OnboardingStart {

    Completed,

    Required
}

/**
 * Решение «показывать ли онбординг» с учётом профиля с сервера.
 *
 * Отметка «онбординг пройден» живёт в prefs и после переустановки
 * приложения пропадает — а данные профиля остаются на сервере. Если
 * загруженный профиль уже содержит имя **и** фамилию, знакомство
 * считается пройденным: отметка ставится задним числом, шаг «О себе»
 * не показывается. Пустой профиль — новый пациент, онбординг нужен.
 *
 * Профиль с сервера приходит **асинхронно** (вход подтягивает его в
 * фоне), поэтому [resolve] сначала ждёт восстановления: экран всё это
 * время показывает индикатор, а не форму. Ошибка сети не запирает
 * вход — восстановление ограничено по времени, исключения глотаются, и
 * решение принимается по тому профилю, что есть на устройстве. В этом
 * случае поля шага заполняются тем, что уже известно, и пациент
 * вписывает недостающее.
 *
 * Класс чистый (без Android): сеть, хранилище и таймаут подставлены
 * функциями. Поэтому «пропуск при заполненном профиле», «показ при
 * пустом» и «ошибка сети не мешает» проверяются обычными
 * unit-тестами.
 */
class OnboardingStartup(
    private val profiles: OnboardingProfileStore,
    private val flags: OnboardingFlags,
    /** Подтягивание профиля с сервера; ошибки не пробрасываются. */
    private val restoreProfile: suspend (accountId: String) -> Unit,
    private val isOnline: () -> Boolean = { true },
    /**
     * Сколько ждать профиль. Дольше ждать незачем: лучше показать
     * шаг «О себе» с тем, что известно, чем держать индикатор.
     */
    private val restoreTimeoutMs: Long = RESTORE_TIMEOUT_MS
) {

    /**
     * Решение для конкретного аккаунта.
     *
     * Отметка «пройден» ставится здесь же, если профиль уже заполнен:
     * следующий запуск приложения не будет перечитывать сервер.
     */
    suspend fun resolve(accountId: String): OnboardingStart {

        /* Пройденное знакомство — сразу, без чтения профиля. */
        if (flags.isCompleted(accountId)) return OnboardingStart.Completed

        /*
         * Профиль мог быть подтянут при прошлом запуске или входе:
         * если имя и фамилия уже есть, спрашивать их заново не за чем.
         */
        if (loadProfile(accountId).isIntroduced) {
            return complete(accountId)
        }

        /*
         * Сразу после входа профиль с сервера ещё в пути: дождёмся
         * его, иначе онбординг «мигнёт» и спросит то, что уже есть.
         * Без сети запрос не начинаем — незачем ждать таймаут.
         */
        if (isOnline()) {

            try {
                withTimeoutOrNull(restoreTimeoutMs) {
                    restoreProfile(accountId)
                }
            } catch (cancelled: CancellationException) {
                /* Экран закрыли — это не ошибка сети, отмену не глотаем. */
                throw cancelled
            } catch (_: Exception) {
                /*
                 * Профиль не подтянулся (нет сети, сервер недоступен,
                 * ответ не разобрался) — решение принимаем по тому,
                 * что есть на устройстве. Вход из-за этого не
                 * блокируется.
                 */
            }
        }

        return if (loadProfile(accountId).isIntroduced) {
            complete(accountId)
        } else {
            OnboardingStart.Required
        }
    }

    private fun complete(accountId: String): OnboardingStart {
        flags.markCompleted(accountId)
        return OnboardingStart.Completed
    }

    /**
     * Профиль для решения. Ошибка чтения — пустой профиль: лучше
     * показать знакомство, чем застрять на индикаторе.
     */
    private suspend fun loadProfile(accountId: String): UserProfile =
        try {
            profiles.load(accountId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            UserProfile()
        }

    private companion object {

        /**
         * Равен connect-таймауту OkHttp (6 с): мёртвый сервер
         * успевает отказать, а индикатор не висит дольше. Не
         * дождались — шаг «О себе» показывается с тем, что известно.
         */
        const val RESTORE_TIMEOUT_MS = 6_000L
    }
}

/**
 * Заполнено ли знакомство: «Имя» и «Фамилия» — оба поля.
 *
 * Одного имени мало: врач видит пациента как «имя фамилия», а
 * профиль без фамилии — это знакомство, пройденное до появления
 * второго поля. Именно его и просят дозаполнить.
 */
private val UserProfile.isIntroduced: Boolean
    get() = firstName.isNotBlank() && secondName.isNotBlank()
