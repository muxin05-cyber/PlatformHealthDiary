package com.example.healthdiary.core.network

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * HTTP-клиент приложения — один на процесс.
 *
 * В проекте было два независимых `OkHttpClient`: объект `RetrofitClient`
 * для API и свой в `QuestionImageLoader` для иллюстраций вопросов. Каждый
 * клиент держит собственный пул соединений и собственный пул потоков
 * диспетчера, поэтому картинки и запросы к API не переиспользовали
 * соединения и занимали лишние потоки — на слабом устройстве это
 * заметно при одновременной синхронизации и подгрузке иллюстраций.
 *
 * Здесь базовый клиент; отличающиеся настройки получаются производным
 * через `newBuilder()`: производный клиент делит с базовым пул
 * соединений и пул потоков.
 */
object HttpClients {

    /** Соединение: короткое — недоступный сервер не должен «вешать» экран. */
    private const val CONNECT_TIMEOUT_SECONDS = 6L

    /** Чтение ответа: дольше сервер всё равно не нужен. */
    private const val READ_TIMEOUT_SECONDS = 20L

    private const val WRITE_TIMEOUT_SECONDS = 20L

    /** Базовый клиент без интерцепторов: их добавляют вызывающие. */
    val shared: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }
}
