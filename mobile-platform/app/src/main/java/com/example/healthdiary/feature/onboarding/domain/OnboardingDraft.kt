package com.example.healthdiary.feature.onboarding.domain

import com.example.healthdiary.feature.profile.domain.model.UserProfile

/**
 * Что пользователь заполняет на первом шаге онбординга — «О себе».
 *
 * Знакомство начинается с **двух** полей: «Имя» ([firstName]) и
 * «Фамилия» ([secondName]). Оба обязательны: врач в кабинете видит
 * пациента как «имя фамилия» (`GET /api/clinician/patients`, поле
 * `displayName`), и профиль без фамилии читался бы там как половина
 * имени. Возраст, город и хронические заболевания — по желанию;
 * аллергии, препараты и заметки остаются в профиле: с ними
 * разбираются позже, когда у пациента есть время.
 *
 * Значения храним строками, как в [UserProfile]: возраст пишется
 * руками и может быть нечисловым — решает [OnboardingValidation],
 * а не тип поля.
 */
data class OnboardingDraft(
    val firstName: String = "",
    val secondName: String = "",
    val age: String = "",
    val city: String = "",
    val diseases: List<String> = emptyList()
) {

    /** Есть ли что записывать: пустая форма профиль не переписывает. */
    val hasContent: Boolean
        get() = firstName.isNotBlank() ||
                secondName.isNotBlank() ||
                age.isNotBlank() ||
                city.isNotBlank() ||
                diseases.isNotEmpty()
}

/** Ошибки первого шага: подпись под полем, `null` — всё в порядке. */
data class OnboardingErrors(
    val firstName: String? = null,
    val secondName: String? = null,
    val age: String? = null
) {
    val hasErrors: Boolean
        get() = firstName != null || secondName != null || age != null
}

/**
 * Правила шага «О себе» — чистые функции без Android.
 *
 * Отсюда же берётся перенос заполненного в профиль: вынесено из
 * ViewModel, чтобы поведение («пустые имя и фамилия не пропускают»,
 * «возраст вне 1–120 — ошибка», «остальные поля профиля не теряются»)
 * проверялось обычными unit-тестами.
 */
object OnboardingValidation {

    const val MIN_AGE = 1

    const val MAX_AGE = 120

    /** Тёплый текст без медицинского жаргона и без «validation error». */
    const val FIRST_NAME_REQUIRED_MESSAGE = "Напишите имя"

    const val SECOND_NAME_REQUIRED_MESSAGE = "Напишите фамилию"

    /**
     * Зачем фамилия обязательна — подпись под полями шага.
     *
     * Без объяснения обязательное поле читалось бы как лишняя
     * формальность: фамилия нужна не приложению, а врачу.
     */
    const val NAME_HINT =
        "Врач увидит имя и фамилию в своём кабинете — заполните оба поля"

    const val AGE_RANGE_MESSAGE = "Возраст — число от 1 до 120"

    fun firstNameError(firstName: String): String? =
        if (firstName.isBlank()) FIRST_NAME_REQUIRED_MESSAGE else null

    fun secondNameError(secondName: String): String? =
        if (secondName.isBlank()) SECOND_NAME_REQUIRED_MESSAGE else null

    /**
     * Возраст **необязателен**: пустое поле — не ошибка.
     *
     * Дробные и огромные значения не уточняются по отдельности: одно
     * понятное сообщение про диапазон читается лучше, чем «только
     * цифры», а чинить всё равно одним действием.
     */
    fun ageError(age: String): String? {

        val trimmed = age.trim()

        if (trimmed.isEmpty()) return null

        val value = trimmed.toIntOrNull() ?: return AGE_RANGE_MESSAGE

        return if (value in MIN_AGE..MAX_AGE) null else AGE_RANGE_MESSAGE
    }

    fun errors(draft: OnboardingDraft): OnboardingErrors =
        OnboardingErrors(
            firstName = firstNameError(draft.firstName),
            secondName = secondNameError(draft.secondName),
            age = ageError(draft.age)
        )

    /**
     * Переносит заполненное на профиль, **не трогая остальные поля**:
     * аллергии, препараты, заметки и фото остаются как были.
     *
     * Список заболеваний берётся из формы целиком — иначе снятый чип
     * возвращался бы при каждом сохранении. По этой же причине шаг
     * «О себе» заранее заполняется тем, что уже есть в профиле.
     */
    fun applyTo(
        profile: UserProfile,
        draft: OnboardingDraft
    ): UserProfile = profile.copy(
        firstName = draft.firstName.trim(),
        secondName = draft.secondName.trim(),
        age = draft.age.trim(),
        placeOfInhabit = draft.city.trim(),
        chronicDiseases = draft.diseases
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    )
}
