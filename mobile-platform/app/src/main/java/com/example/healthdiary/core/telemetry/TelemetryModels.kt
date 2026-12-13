package com.example.healthdiary.core.telemetry

import com.example.healthdiary.core.security.Hashing

/**
 * Одно событие журнала в виде, который уходит на сервер.
 *
 * @property at момент события (ISO-8601 со смещением, как `answeredAt`)
 * @property name техническая метка
 * @property detail подробность или `null`
 */
data class BreadcrumbPayload(
    val at: String,
    val name: String,
    val detail: String? = null
) {

    companion object {

        fun of(breadcrumb: Breadcrumb): BreadcrumbPayload =
            BreadcrumbPayload(
                at = breadcrumb.isoAt(),
                name = breadcrumb.name,
                detail = breadcrumb.detail
            )
    }
}

/**
 * Тело запроса `POST /api/telemetry/errors`.
 *
 * Контракт (готовится параллельно):
 * ```json
 * {
 *   "clientId": "…sha256…",
 *   "appVersion": "1.27",
 *   "versionCode": 28,
 *   "platform": "android",
 *   "osVersion": "10 (API 29)",
 *   "device": "HUAWEI EML-L29",
 *   "kind": "crash" | "error" | "log",
 *   "errorType": "java.lang.IllegalStateException",
 *   "message": "…",
 *   "stack": "…",
 *   "occurredAt": "2026-11-22T12:20:50.123+03:00",
 *   "breadcrumbs": [{"at": "…", "name": "screen:home", "detail": null}]
 * }
 * ```
 *
 * Приватность. Серверный идентификатор — [clientId], анонимный хэш
 * (см. [AnonymousClientId]); ни телефона, ни почты, ни идентификатора
 * аккаунта в теле нет. IP приложение не передаёт отдельным полем —
 * сервер видит его только как адрес соединения, и на это в отчёте
 * опираться нельзя.
 *
 * @property occurredAt ISO-8601 того же вида, что `answeredAt` в
 *        ответах на опросы: сервер разбирает его как `OffsetDateTime`
 * @property message сообщение ошибки после [com.example.healthdiary.core.crash.CrashReport.sanitize]
 * @property stack стек вызовов (или текст лога) после sanitize
 */
data class ErrorReportPayload(
    val clientId: String,
    val appVersion: String,
    val versionCode: Int,
    val osVersion: String,
    val device: String,
    val kind: String,
    val errorType: String,
    val message: String,
    val stack: String,
    val occurredAt: String,
    val breadcrumbs: List<BreadcrumbPayload> = emptyList(),
    val platform: String = PLATFORM
) {

    /**
     * Отпечаток содержимого: по нему очередь не принимает один и тот
     * же отчёт дважды (например, ручной отчёт нажали два раза подряд
     * без сети).
     */
    fun id(): String = Hashing.sha256Hex(
        listOf(
            kind,
            errorType,
            message,
            stack,
            occurredAt,
            appVersion,
            versionCode.toString(),
            breadcrumbs.joinToString("|") { "${it.at}:${it.name}:${it.detail}" }
        ).joinToString(SEPARATOR)
    )

    companion object {

        const val PLATFORM = "android"

        const val KIND_CRASH = "crash"

        const val KIND_ERROR = "error"

        const val KIND_LOG = "log"

        private const val SEPARATOR = "\u0000"
    }
}

/**
 * Анонимный идентификатор установки для телеметрии.
 *
 * `SHA-256(ANDROID_ID + пакет + случайная соль установки)`. Телефон,
 * почта и аккаунт сюда не входят: по хэшу нельзя ни войти, ни связать
 * отчёт с пациентом, а соль уникальна для установки — два телефона с
 * одинаковым `ANDROID_ID` (бывает на клонах прошивок) получают разные
 * идентификаторы.
 *
 * Соль хранится в обычных prefs: это не секрет, но без неё хэш
 * `ANDROID_ID` можно было бы посчитать для любого устройства.
 */
object AnonymousClientId {

    /** Длина идентификатора: SHA-256 в hex. */
    const val LENGTH = 64

    fun compute(
        androidId: String?,
        packageName: String,
        salt: String
    ): String = Hashing.sha256Hex(
        "${androidId.orEmpty()}|$packageName|$salt"
    )

    /** Похоже ли значение на идентификатор установки. */
    fun looksValid(value: String): Boolean =
        value.length == LENGTH && value.all { it in '0'..'9' || it in 'a'..'f' }
}

/**
 * Правила автоматической отправки — без Android, чтобы их можно было
 * проверить обычным JUnit-тестом.
 */
object TelemetryPolicy {

    /** Сколько отчётов разрешено отправить за календарный день. */
    const val DAILY_LIMIT = 20

    /**
     * Отправлять ли автоматически.
     *
     * Два условия сразу: сборка должна быть тестовой
     * (`BuildConfig.TEST_BUILD`) и человек не должен выключить
     * переключатель «Отправлять отчёты об ошибках автоматически».
     * В обычной сборке автоматической отправки нет вовсе — даже если
     * переключатель включён.
     */
    fun isAutomaticSendAllowed(testBuild: Boolean, enabledByUser: Boolean): Boolean =
        testBuild && enabledByUser

    /** Есть ли ещё место в суточной квоте. */
    fun canSendToday(sentToday: Int): Boolean = sentToday < DAILY_LIMIT

    fun remainingToday(sentToday: Int): Int =
        (DAILY_LIMIT - sentToday).coerceAtLeast(0)
}
