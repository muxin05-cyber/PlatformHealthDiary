package com.example.healthdiary.data.remote.dto

/**
 * Запрос к Советчику.
 *
 * Передаётся телом (POST), а не в query-параметрах: текст про
 * самочувствие — медицинские данные, и он не должен попадать
 * в URL, логи веб-сервера, прокси и кэши.
 */
data class HelperRequestDto(
    val userMessage: String,
    val chatHistory: String
)

/**
 * Одно сообщение из `GET /api/helper/history` (серверный `MessageDto`).
 *
 * Сервер отдаёт историю по одному сообщению, а не парами
 * «вопрос — ответ»: в `helper.messages` одна строка = одно сообщение.
 * `timeCreation` — момент сохранения на сервере (ISO-8601
 * с долями секунды и смещением), поэтому здесь он `String`:
 * тип разбирается через `DateFormats.epochMillisOfIso`, потому что
 * java.time на API 24 недоступен, а Gson не умеет `OffsetDateTime`
 * без отдельного адаптера.
 *
 * Поля допускают `null`: это ответ чужого сервера, а не наш тип.
 * Битые сообщения отбрасываются при преобразовании, а не роняют
 * весь экран.
 */
data class HelperMessageDto(
    val id: String? = null,
    val conversationId: String? = null,
    val sender: String? = null,
    val text: String? = null,
    val timeCreation: String? = null
)
