package com.example.healthdiary.data.remote

import com.example.healthdiary.BuildConfig
import com.example.healthdiary.core.network.HttpClients
import com.example.healthdiary.data.remote.api.AuthApi
import com.example.healthdiary.data.remote.api.HelperApi
import com.example.healthdiary.data.remote.api.NotificationsApi
import com.example.healthdiary.data.remote.api.PatientsApi
import com.example.healthdiary.data.remote.api.ProfileApi
import com.example.healthdiary.data.remote.api.SurveysApi
import com.example.healthdiary.data.remote.api.TelemetryApi
import okhttp3.Interceptor
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/**
 * HTTP-клиент к серверу.
 *
 * Важно для приватности: тела запросов содержат ответы на
 * медицинские опросы. В release-сборке их нельзя писать в logcat,
 * поэтому BODY-логирование включается только для debuggable-сборки
 * (флаг выставляет HealthDiaryApp).
 *
 * Токен сервера подставляет интерцептор: он берёт его из
 * зашифрованных prefs, поэтому после выхода из профиля запросы
 * уходят без авторизации и не могут ничего изменить на сервере.
 */
object RetrofitClient {

    /**
     * Адрес сервера приходит из сборки: debug — локальный
     * эмулятор по HTTP (10.0.2.2 = хост-машина), release —
     * боевой HTTPS-домен. Никаких http-адресов в release.
     */
    private val BASE_URL: String = BuildConfig.API_BASE_URL

    @Volatile
    private var logBodies: Boolean = false

    @Volatile
    private var tokenProvider: () -> String? = { null }

    fun setVerboseLogging(enabled: Boolean) {
        logBodies = enabled
    }

    fun setTokenProvider(provider: () -> String?) {
        tokenProvider = provider
    }

    private val retrofit: Retrofit by lazy {

        val logging = HttpLoggingInterceptor().apply {
            /*
             * В release не логируем даже URL: в путях есть
             * идентификаторы аккаунтов, а logcat читают и другие
             * приложения с доступом к журналу. Тела запросов
             * (медицинские ответы) — только в debug.
             */
            level = if (logBodies) {
                HttpLoggingInterceptor.Level.BODY
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }

        val authorization = Interceptor { chain ->

            val token = tokenProvider()
            val request = chain.request()

            val authorized = if (token.isNullOrBlank()) {
                request
            } else {
                request.newBuilder()
                    .header("Authorization", "Bearer $token")
                    .build()
            }

            chain.proceed(authorized)
        }

        val client = HttpClients.shared.newBuilder()
            // Короткий connect-таймаут: если сервер недоступен, приложение
            // не должно «висеть» на экране — локальные данные важнее.
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .addInterceptor(authorization)
            .addInterceptor(logging)
            .build()

        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    val api: SurveysApi by lazy {
        retrofit.create(SurveysApi::class.java)
    }

    val authApi: AuthApi by lazy {
        retrofit.create(AuthApi::class.java)
    }

    val profileApi: ProfileApi by lazy {
        retrofit.create(ProfileApi::class.java)
    }

    val helperApi: HelperApi by lazy {
        retrofit.create(HelperApi::class.java)
    }

    /**
     * Уведомления пациенту («врач остановил опрос»).
     *
     * Отдельный интерфейс от [api]: уведомления — своя сущность
     * сервера, и токен им нужен тот же самый (Bearer подставляет
     * интерцептор выше).
     */
    val notificationsApi: NotificationsApi by lazy {
        retrofit.create(NotificationsApi::class.java)
    }

    /**
     * Сторона пациента в согласии на добавление врача (v287):
     * запросы врачей, «Мои врачи», подтверждение, отказ и удаление.
     *
     * Отдельный интерфейс от [api]: у сущности свой префикс
     * (`/api/patients/…`), хотя экран у неё общий — вкладка «Опросы».
     */
    val patientsApi: PatientsApi by lazy {
        retrofit.create(PatientsApi::class.java)
    }

    /**
     * Телеметрия ошибок (`POST api/telemetry/errors`).
     *
     * Отправляется только из тестовой сборки и только по разрешению
     * пользователя (см. `core/telemetry/ErrorReporter`). Ошибки этого
     * запроса никуда не показываются.
     */
    val telemetryApi: TelemetryApi by lazy {
        retrofit.create(TelemetryApi::class.java)
    }
}
