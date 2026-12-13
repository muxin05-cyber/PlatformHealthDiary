package com.example.healthdiary.feature.helper.presentation.helper

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.data.remote.RetrofitClient
import com.example.healthdiary.data.remote.dto.HelperRequestDto
import com.example.healthdiary.data.repository.ChatRepository
import com.example.healthdiary.data.repository.HelperHistoryRepository
import com.example.healthdiary.data.repository.StoredChatMessage
import com.example.healthdiary.feature.helper.domain.HelperContextBuilder
import com.example.healthdiary.feature.helper.domain.HelperHistory
import com.example.healthdiary.feature.helper.domain.model.ChatMessage
import com.example.healthdiary.feature.helper.domain.model.HelperPreset
import com.example.healthdiary.feature.helper.domain.model.MessageSender
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Советчик.
 *
 * Два режима работы:
 *  • свободный вопрос — модель получает сообщение и контекст диалога;
 *  • готовый запрос (пресет) — модель получает сводку о пользователе:
 *    ответы на опросы за период, хронические заболевания, аллергии
 *    и принимаемые препараты.
 *
 * История хранится в двух местах. Локальная БД (зашифрована) —
 * сообщения этого устройства: диалог не пропадает при перезапуске
 * и удаляется из настроек. Серверная история (`GET /api/helper/history`)
 * — то, что сервер запомнил за аккаунтом: она восстанавливает чат
 * после переустановки и подхватывает диалог с другого устройства.
 * На экране оба списка объединены без дублей ([HelperHistory.merge]),
 * показываются последние [HelperHistory.HISTORY_LIMIT] сообщений,
 * а серверный список кэшируется на устройстве — без сети чат
 * открывается с последней загруженной историей.
 *
 * Отправка в GigaChat возможна только после явного согласия:
 * пока [HelperUiState.consentAccepted] не выставлен, ни сообщение,
 * ни готовый запрос не уходят — открывается диалог с описанием того,
 * что именно передаётся. Согласие хранится для конкретного аккаунта
 * ([PreferencesStore.isHelperConsentAccepted]).
 */
class HelperViewModel(
    private val accountId: String,
    private val chatRepository: ChatRepository,
    private val historyRepository: HelperHistoryRepository,
    private val contextBuilder: HelperContextBuilder,
    private val preferences: PreferencesStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(HelperUiState())

    val uiState: StateFlow<HelperUiState> = _uiState.asStateFlow()

    /** Когда история последний раз запрашивалась с сервера. */
    private var lastHistoryRefreshAt = 0L

    /*
     * Что пользователь пытался отправить до согласия на GigaChat.
     * После «Согласен» это уходит автоматически — иначе первое
     * сообщение терялось: диалог закрывался, а запрос в модель так и
     * не отправлялся (ответа не было до повторного нажатия).
     */
    private var pendingMessage: String? = null
    private var pendingPreset: HelperPreset? = null

    init {

        /*
         * Флаг читается синхронно до первой отправки: иначе между
         * показом экрана и загрузкой истории кнопка «Отправить»
         * успела бы сработать без согласия.
         */
        _uiState.update {
            it.copy(
                consentAccepted = preferences.isHelperConsentAccepted(accountId)
            )
        }

        lastHistoryRefreshAt = System.currentTimeMillis()

        viewModelScope.launch {

            /*
             * Кэш серверной истории показываем сразу, вместе с
             * локальной: после переустановки локальная БД пуста,
             * и без кэша чат открывался бы пустым до ответа сети.
             */
            val cached = historyRepository.cached(accountId)

            chatRepository.load(accountId)

            /*
             * Первое открытие после переустановки: ни локальных
             * сообщений, ни кэша. Здесь ждём сервер до приветствия —
             * иначе «Здравствуйте! Я ваш персональный помощник…»
             * встало бы последним сообщением, после восстановленной
             * переписки. Если сети нет, приветствие появится после
             * таймаута запроса — один раз, зато диалог останется
             * в правильном порядке.
             */
            val bootstrap = chatRepository.messages.value.isEmpty() &&
                    cached.messages.isEmpty()

            val restored = if (bootstrap) {
                historyRepository.refresh(accountId)
            } else {
                null
            }

            if (chatRepository.messages.value.isEmpty() &&
                restored?.messages.isNullOrEmpty()
            ) {
                chatRepository.append(
                    accountId = accountId,
                    sender = MessageSender.ASSISTANT.name,
                    text = WELCOME_MESSAGE
                )
            }

            /*
             * В обычном случае сеть не задерживает показ: локальные
             * сообщения видны сразу, серверная история приходит
             * в фоне и сливается с ними без дублей.
             */
            if (!bootstrap) {

                launch {
                    historyRepository.refresh(accountId)
                }
            }

            combine(
                chatRepository.messages,
                historyRepository.messages(accountId)
            ) { stored, remote ->
                HelperHistory.merge(
                    local = stored.map { it.toChatMessage() },
                    remote = remote
                )
            }.collect { messages ->
                _uiState.update { it.copy(messages = messages) }
            }
        }
    }

    /**
     * Экран Советчика показан (в том числе повторно после других
     * вкладок).
     *
     * ViewModel живёт дольше экрана — вкладки переключаются, не
     * пересоздавая её. Без этого сообщения, отправленные с другого
     * устройства или с сервера, появлялись бы только после
     * перезапуска приложения. Повторные вызовы подряд (экран
     * компонуется при каждом свайпе) не должны долбить сервер:
     * чаще раза в [HISTORY_REFRESH_MIN_INTERVAL_MS] история
     * не перезапрашивается.
     */
    fun onScreenOpened() {

        val now = System.currentTimeMillis()

        if (now - lastHistoryRefreshAt < HISTORY_REFRESH_MIN_INTERVAL_MS) return

        lastHistoryRefreshAt = now

        viewModelScope.launch {
            historyRepository.refresh(accountId)
        }
    }

    /** Сообщение локальной БД → сообщение чата. */
    private fun StoredChatMessage.toChatMessage(): ChatMessage =
        ChatMessage(
            id = id,
            text = text,
            sender = runCatching {
                MessageSender.valueOf(sender)
            }.getOrDefault(MessageSender.ASSISTANT),
            timestamp = createdAt
        )

    fun onInputTextChanged(text: String) {
        _uiState.update { it.copy(inputText = text) }
    }

    /**
     * Пользователь разрешил передачу данных в GigaChat.
     *
     * Решение сохраняется для текущего аккаунта, поэтому диалог
     * показывается один раз, а не при каждом запуске.
     *
     * v233: если диалог открылся по попытке отправки, после согласия
     * отправляем отложенное сообщение (или готовый запрос) сразу.
     * Раньше согласие только закрывало диалог: сообщение оставалось
     * в поле, первый запрос в модель не уходил, и ответа не было,
     * пока пользователь не нажимал «Отправить» второй раз.
     */
    fun acceptConsent() {

        preferences.setHelperConsentAccepted(accountId, true)

        _uiState.update {
            it.copy(
                consentAccepted = true,
                consentDialogVisible = false
            )
        }

        val message = pendingMessage
        val preset = pendingPreset

        pendingMessage = null
        pendingPreset = null

        when {
            message != null -> sendMessage(message)
            preset != null -> sendPreset(preset)
        }
    }

    /** «Не сейчас»: закрыть диалог, ничего не сохраняя. */
    fun onConsentDialogDismiss() {

        pendingMessage = null
        pendingPreset = null

        _uiState.update { it.copy(consentDialogVisible = false) }
    }

    fun onSendMessage() {

        val text = _uiState.value.inputText.trim()

        if (text.isEmpty() || _uiState.value.isPrinting) return

        /*
         * Без согласия текст сообщения и история диалога в сеть
         * не уходят: вместо отправки открываем диалог и запоминаем,
         * что именно отправить после согласия. Введённый текст не
         * стираем — если передумают, он останется в поле.
         */
        if (!_uiState.value.consentAccepted) {
            pendingMessage = text
            pendingPreset = null
            _uiState.update { it.copy(consentDialogVisible = true) }
            return
        }

        sendMessage(text)
    }

    /**
     * Отправка свободного сообщения в модель.
     *
     * Вынесено из [onSendMessage], чтобы тем же путём шла отложенная
     * отправка после согласия (v233).
     */
    private fun sendMessage(text: String) {

        _uiState.update {
            it.copy(
                inputText = "",
                isPrinting = true
            )
        }

        viewModelScope.launch {
            chatRepository.append(
                accountId = accountId,
                sender = MessageSender.USER.name,
                text = text
            )
        }

        generateResponse(userMessage = text, displayText = text)
    }

    /**
     * Запуск готового запроса: в чат попадает короткая подпись,
     * а модель получает подробную сводку о пользователе.
     */
    fun onPresetSelected(preset: HelperPreset) {

        if (_uiState.value.isPrinting) return

        /*
         * Готовый запрос отправляет в модель даже больше, чем
         * свободное сообщение (сводку профиля и ответы), поэтому
         * согласие проверяется здесь так же, как в [onSendMessage].
         */
        if (!_uiState.value.consentAccepted) {
            pendingPreset = preset
            pendingMessage = null
            _uiState.update { it.copy(consentDialogVisible = true) }
            return
        }

        sendPreset(preset)
    }

    /**
     * Отправка готового запроса. Вынесено из [onPresetSelected],
     * чтобы после согласия запрос уходил автоматически (v233).
     */
    private fun sendPreset(preset: HelperPreset) {

        _uiState.update {
            it.copy(
                inputText = "",
                isPrinting = true
            )
        }

        viewModelScope.launch {

            chatRepository.append(
                accountId = accountId,
                sender = MessageSender.USER.name,
                text = preset.title
            )

            val context = runCatching { contextBuilder.build() }
                .getOrElse { "Данные недоступны: ${it.message}" }

            generateResponse(
                userMessage = preset.buildPrompt(context),
                displayText = preset.title
            )
        }
    }

    /**
     * @param userMessage то, что уходит в модель (может включать сводку)
     * @param displayText то, что уже показано в чате от лица пользователя
     */
    private fun generateResponse(
        userMessage: String,
        displayText: String
    ) {

        viewModelScope.launch {

            val responseText = runCatching {
                RetrofitClient.helperApi
                    .getAdvice(
                        HelperRequestDto(
                            userMessage = userMessage,
                            chatHistory = recentContext()
                        )
                    )
                    .string()
            }.getOrNull().orEmpty().ifBlank {
                "Функции Советчика на данный момент недоступны"
            }

            delay(MIN_PRINTING_DELAY_MS)

            chatRepository.append(
                accountId = accountId,
                sender = MessageSender.ASSISTANT.name,
                text = responseText
            )

            _uiState.update {
                it.copy(isPrinting = false)
            }
        }
    }

    /**
     * Контекст диалога для модели: только последние сообщения.
     * Отправлять всю историю — лишняя передача медицинских данных
     * на сервер и лишний объём.
     */
    private fun recentContext(): String =
        _uiState.value.messages
            .takeLast(CONTEXT_MESSAGES)
            .joinToString("\n") { message ->
                val role = if (message.sender == MessageSender.USER) {
                    "User"
                } else {
                    "Answer"
                }

                "$role: ${message.text}"
            }

    private companion object {

        const val WELCOME_MESSAGE =
            "Здравствуйте! Я ваш персональный помощник. Расскажите, " +
                    "как вы себя чувствуете, или выберите готовый разбор."

        const val MIN_PRINTING_DELAY_MS = 600L

        /** Сколько последних сообщений уходит в контекст. */
        const val CONTEXT_MESSAGES = 10

        /**
         * Не чаще какого интервала история перезапрашивается при
         * повторном показе экрана. Свайп по вкладкам не должен
         * превращаться в поток запросов, но и устаревшая на несколько
         * минут история — не беда.
         */
        const val HISTORY_REFRESH_MIN_INTERVAL_MS = 60_000L
    }
}
