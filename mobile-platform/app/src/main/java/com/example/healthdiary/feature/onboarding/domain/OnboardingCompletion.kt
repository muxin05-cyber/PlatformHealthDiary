package com.example.healthdiary.feature.onboarding.domain

/**
 * Итог шага «О себе» — единственного шага онбординга.
 *
 * [Completed] — профиль записан (или менять было нечего), отметка
 * «онбординг пройден» поставлена; [Invalid] — форма не прошла
 * проверку, и онбординг **не** закрывается: пациент исправляет поля.
 */
sealed interface OnboardingSubmitResult {

    /** @property profileSaved `true`, если профиль действительно изменился. */
    data class Completed(val profileSaved: Boolean) : OnboardingSubmitResult

    data class Invalid(val errors: OnboardingErrors) : OnboardingSubmitResult
}

/**
 * Завершение онбординга одним действием.
 *
 * Раньше «О себе» и кнопка «Начать» были разнесены по двум шагам: между
 * ними была инструкция, и флаг «пройден» ставился только на втором
 * шаге. Теперь инструкция показывается из настроек, а здесь собрано
 * ровно то, что должно произойти после заполнения «О себе»:
 *
 *  1. проверить форму ([OnboardingValidation]);
 *  2. записать заполненное в профиль ([OnboardingSaver.saveAboutMe]);
 *  3. поставить отметку «онбординг пройден» ([OnboardingSaver.markFinished]).
 *
 * Отметка ставится и при ошибке записи профиля: профиль — не
 * единственные данные приложения, а выход с экрана всегда доступен
 * через «Пропустить»; запирать пациента в онбординге из-за сбоя
 * хранилища нельзя. Ошибка записи не пробрасывается наружу: экран
 * закрывается, а журнал действий фиксирует `onboarding:done`.
 *
 * Класс чистый (без Android и Compose), поэтому правило «флаг после
 * «О себе»» проверяется обычным JUnit-тестом.
 */
class OnboardingCompletion(
    private val saver: OnboardingSaver
) {

    suspend fun submitAboutMe(
        accountId: String,
        draft: OnboardingDraft
    ): OnboardingSubmitResult {

        val errors = OnboardingValidation.errors(draft)

        if (errors.hasErrors) {
            return OnboardingSubmitResult.Invalid(errors)
        }

        val saved = runCatching {
            saver.saveAboutMe(accountId, draft)
        }.getOrDefault(false)

        saver.markFinished(accountId)

        return OnboardingSubmitResult.Completed(profileSaved = saved)
    }
}
