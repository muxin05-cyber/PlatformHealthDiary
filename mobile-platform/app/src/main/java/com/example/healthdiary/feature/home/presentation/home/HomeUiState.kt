package com.example.healthdiary.feature.home.presentation.home


import com.example.healthdiary.data.remote.dto.SurveyInstanceDto
import com.example.healthdiary.feature.surveys.domain.SurveyStopNotice

data class HomeUiState(
    val todaySurveys: List<SurveyInstanceDto> = emptyList(),
    val missedSurveys: List<SurveyInstanceDto> = emptyList(),
    /**
     * Пройденные сегодня опросы — отдельная категория Главной (v228).
     *
     * Раньше завершённый опрос оставался в «Сегодня» до конца срока:
     * пациент видел уже сделанную анкету среди тех, что ещё нужно
     * пройти. Теперь завершённые за сегодня уходят сюда, в том числе
     * прохождения с других устройств (если известно время завершения).
     */
    val completedSurveys: List<SurveyInstanceDto> = emptyList(),
    /**
     * Сколько дней подряд пациент завершал хотя бы один опрос.
     * Считается по локальному кэшу (`completed_at`), см.
     * [com.example.healthdiary.feature.home.domain.CompletionStreak].
     */
    val streakDays: Int = 0,
    val allSurveys: List<SurveyInstanceDto> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,

    /** Есть ли сейчас интернет: показываем состояние честно. */
    val isOnline: Boolean = true,

    /** Сколько ответов лежит на устройстве и ждёт отправки. */
    val pendingAnswers: Int = 0,

    /** Сколько ответов сервер отклонил окончательно. */
    val rejectedAnswers: Int = 0,

    /** Идёт ручная отправка по кнопке. */
    val isSyncing: Boolean = false,

    /** Короткое сообщение о результате синхронизации. */
    val statusMessage: String? = null,

    /**
     * Серверная сессия истекла (401): ответы не теряются и не
     * помечаются ошибочными, но отправка ждёт повторного входа.
     */
    val sessionExpired: Boolean = false,

    /** Пароль на сервере остался прежним — сервер отверг текущий. */
    val serverPasswordUnconfirmed: Boolean = false,

    /** Удаление аккаунта на сервере не подтверждено (истёк токен). */
    val serverDeletionUnconfirmed: Boolean = false,

    /**
     * Отложенное действие (смена пароля или удаление) не применилось:
     * запись очереди не расшифровалась. Пользователь должен повторить
     * действие — плашка с кнопкой «Понятно».
     */
    val pendingActionLost: Boolean = false,

    /**
     * Профиль менялся с другого устройства и серверная версия
     * оказалась новее: локальные правки заменены серверными.
     */
    val profileUpdatedElsewhere: Boolean = false,

    /**
     * Сообщение «врач остановил опрос» — показывается диалогом поверх
     * Главной. Одно за раз: остальные уведомления ждут в очереди
     * репозитория и появляются после «Понятно».
     *
     * null — показывать нечего. Ошибка сети сюда не попадает: экран
     * не должен ругаться из-за уведомления, попытка повторится при
     * следующем открытии.
     */
    val surveyStopNotice: SurveyStopNotice? = null
)
