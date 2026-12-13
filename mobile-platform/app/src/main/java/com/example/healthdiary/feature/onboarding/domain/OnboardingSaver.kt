package com.example.healthdiary.feature.onboarding.domain

import com.example.healthdiary.feature.profile.domain.model.UserProfile

/**
 * Профиль, каким его видит онбординг: прочитать и записать.
 *
 * Узкий порт вместо `ProfileRepository` целиком — чтобы правила шага
 * «О себе» проверялись unit-тестами без Android и без SQLite
 * (реализация — `ProfileRepositoryOnboardingStore`).
 */
interface OnboardingProfileStore {

    suspend fun load(accountId: String): UserProfile

    suspend fun save(accountId: String, profile: UserProfile)
}

/**
 * Запись данных онбординга в профиль и отметка «пройден».
 *
 * Здесь собрано всё, что онбординг делает с данными, и ничего больше:
 *
 *  • «Продолжить» (он же единственный шаг онбординга) — заполненное
 *    переносится в профиль поверх того, что уже есть
 *    ([OnboardingValidation.applyTo]); неизменённый профиль не
 *    переписывается, чтобы не поднимать лишнюю синхронизацию, а затем
 *    ставится отметка в [OnboardingFlags];
 *  • «Пропустить» — ставит только отметку. «Пропустить» профиль
 *    **не трогает вовсе**: пациент ничего не заполнял, записывать
 *    пустоту нельзя.
 */
class OnboardingSaver(
    private val profiles: OnboardingProfileStore,
    private val flags: OnboardingFlags
) {

    /**
     * Чем заполнить шаг «О себе»: то, что уже известно о пользователе.
     *
     * Имя берётся из профиля, а если его там ещё нет — из аккаунта
     * (см. `fallbackDisplayName` в ViewModel): только что
     * зарегистрировавшийся пользователь имя уже вводил. Фамилии в
     * аккаунте нет — её пациент вписывает на шаге «О себе».
     */
    suspend fun aboutMeDraft(accountId: String): OnboardingDraft {

        val profile = profiles.load(accountId)

        return OnboardingDraft(
            firstName = profile.firstName,
            secondName = profile.secondName,
            age = profile.age,
            city = profile.placeOfInhabit,
            diseases = profile.chronicDiseases
        )
    }

    /**
     * Сохраняет шаг «О себе».
     *
     * @return `true`, если профиль действительно изменился
     */
    suspend fun saveAboutMe(
        accountId: String,
        draft: OnboardingDraft
    ): Boolean {

        /*
         * Невалидную форму не пишем: имя и фамилия обязательны,
         * возраст вне 1–120 — ошибка. Кнопка «Далее» и так не пускает
         * дальше, проверка здесь — вторая линия (вызов из кода).
         */
        if (OnboardingValidation.errors(draft).hasErrors) return false

        val current = profiles.load(accountId)

        val updated = OnboardingValidation.applyTo(current, draft)

        if (updated == current) return false

        profiles.save(accountId, updated)

        return true
    }

    /** «Продолжить»: онбординг пройден, данные записаны шагом «О себе». */
    fun markFinished(accountId: String) {
        flags.markCompleted(accountId)
    }

    /**
     * «Пропустить»: только отметка.
     *
     * Профиль не читается и не пишется — иначе «Пропустить» на первом
     * шаге записало бы пустые имя и возраст и стёрло бы то, что уже
     * было в профиле.
     */
    fun skip(accountId: String) {
        flags.markCompleted(accountId)
    }
}
