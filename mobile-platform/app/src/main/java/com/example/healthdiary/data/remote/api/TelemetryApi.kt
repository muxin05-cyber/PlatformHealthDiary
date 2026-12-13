package com.example.healthdiary.data.remote.api

import com.example.healthdiary.core.telemetry.ErrorReportPayload
import retrofit2.http.Body
import retrofit2.http.POST

/**
 * Телеметрия ошибок — `POST /api/telemetry/errors`.
 *
 * Отдельный интерфейс, а не общий [SurveysApi]: телеметрия не имеет
 * отношения к опросам, и её отключение не должно задевать остальной
 * клиент. Авторизация не нужна — отчёт анонимный (clientId — хэш
 * установки), поэтому и токен сервера к запросу не обязателен.
 */
interface TelemetryApi {

    /**
     * Отправляет один отчёт (падение, ручная ошибка или лог).
     *
     * Ответ сервера приложению не нужен: тело `Unit`, а любые ошибки
     * перехватывает вызывающий код и оставляет отчёт в очереди.
     */
    @POST("api/telemetry/errors")
    suspend fun sendError(@Body report: ErrorReportPayload)
}
