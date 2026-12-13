package com.example.healthdiary.feature.auth.domain

/**
 * Роли аккаунта из ответа сервера (`roles` в `POST api/auth/login`).
 *
 * Сервер отдаёт роли необязательным полем: старый backend его не знает, и
 * тогда список пустой. Набор ролей — **информация**, а не разрешение:
 * мобильное приложение показывает пациентский интерфейс любому аккаунту,
 * потому что владелец просил один логин и для работы в кабинете на сайте, и
 * для прохождения опросов. Поэтому здесь нет и не должно появиться метода
 * вида «пускать ли этого пользователя» — такой вопрос решает только
 * `SignInPolicy`, и ответ у него всегда «да».
 *
 * Коды — те же, что в `users.account_roles`: `patient`, `clinician`,
 * `survey_architect`, `analytics_viewer`, `admin`, `superadmin`.
 */
data class AccountRoles(val codes: Set<String> = emptySet()) {

    /** Аккаунт — пациент (так регистрируются и сайт, и приложение). */
    val isPatient: Boolean
        get() = PATIENT in codes

    /**
     * У аккаунта есть роль кабинета: он работает на сайте как специалист.
     * В мобильном приложении это ничего не меняет — интерфейс пациентский.
     */
    val isSpecialist: Boolean
        get() = codes.any { it in CABINET }

    companion object {

        const val PATIENT = "patient"
        const val CLINICIAN = "clinician"
        const val SURVEY_ARCHITECT = "survey_architect"
        const val ANALYTICS_VIEWER = "analytics_viewer"
        const val ADMIN = "admin"
        const val SUPERADMIN = "superadmin"

        /** Роли, открывающие кабинет на сайте (не в приложении). */
        private val CABINET = setOf(CLINICIAN, SURVEY_ARCHITECT, ANALYTICS_VIEWER, ADMIN, SUPERADMIN)

        /**
         * Разбор поля `roles` из ответа сервера.
         *
         * Терпим к мусору: `null` (старый сервер), пустые строки и регистр не
         * ломают вход — неизвестный код просто остаётся в наборе и ничего не
         * запрещает.
         */
        fun parse(raw: List<String>?): AccountRoles = AccountRoles(
            raw.orEmpty()
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .toSet()
        )
    }
}
