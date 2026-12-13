package com.example.healthdiary.data.remote.api

import com.example.healthdiary.data.remote.dto.HelperMessageDto
import com.example.healthdiary.data.remote.dto.HelperRequestDto
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

/**
 * Советчик.
 *
 * POST с телом вместо GET с query: сообщение пользователя и
 * контекст диалога — медицинские данные, им не место в URL.
 *
 * Ответ читается как сырое тело: сервер может вернуть и JSON,
 * и обычный текст.
 */
interface HelperApi {

    @POST("api/helper/advice")
    suspend fun getAdvice(
        @Body request: HelperRequestDto
    ): ResponseBody

    /**
     * История диалога, сохранённая сервером.
     *
     * Пациент определяется токеном сессии (`Authorization: Bearer …`),
     * поэтому `userId` не передаётся. Сервер отдаёт последние
     * сообщения, новые сверху; порядок и лимит приводит клиент
     * (`HelperHistory`).
     *
     * История нужна не только для «после переустановки»: она
     * восстанавливает диалог, начатый на другом устройстве.
     */
    @GET("api/helper/history")
    suspend fun getHistory(): List<HelperMessageDto>
}
