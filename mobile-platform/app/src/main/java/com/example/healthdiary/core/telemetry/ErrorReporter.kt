package com.example.healthdiary.core.telemetry

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.example.healthdiary.BuildConfig
import com.example.healthdiary.core.crash.CrashDetails
import com.example.healthdiary.core.crash.CrashReport
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.remote.RetrofitClient
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

/**
 * Автоматическая отправка отчётов об ошибках на сервер.
 *
 * Работает **только в тестовой сборке** (`BuildConfig.TEST_BUILD`) и
 * только если в настройках включён переключатель «Отправлять отчёты об
 * ошибках автоматически». В обычной сборке метода отправки не
 * вызывает никто: [flushNow] сразу возвращает 0.
 *
 * Что отправляется: [ErrorReportPayload] — версия, устройство, версия
 * Android, тип/сообщение/стек ошибки и последние 100 breadcrumbs.
 * ClientId — анонимный хэш установки ([AnonymousClientId]); телефона,
 * почты, аккаунта и ответов на опросы в теле нет. Ошибки отправки
 * никуда не показываются: телеметрия не должна мешать пациенту.
 *
 * Сеть есть — отчёт уходит сразу; сети нет — остаётся в
 * [ErrorReportQueue] (`filesDir/telemetry/pending`) и отправляется при
 * следующем запуске или появлении сети ([ErrorReportWorker]).
 */
object ErrorReporter {

    /** Название prefs с солью установки. Не секрет, но и не настройка UI. */
    private const val INSTALL_PREFS = "health_diary_telemetry"

    private const val KEY_INSTALL_SALT = "install_salt"

    /** Сколько ждать попытки отправки в обработчике падения. */
    private const val CRASH_SEND_WAIT_MS = 2000L

    /**
     * Предел тела запроса: сервер принимает не больше 64 КБ и отвечает
     * 400 на превышение. Держим запас, потому что оценка размера —
     * посимвольная (UTF-8), без точной сериализации.
     */
    private const val MAX_PAYLOAD_BYTES = 60_000

    @Volatile
    private var context: Context? = null

    @Volatile
    private var queue: ErrorReportQueue? = null

    @Volatile
    private var budget: SendBudget? = null

    @Volatile
    private var clientId: String? = null

    /**
     * Одна отправка за раз.
     *
     * Очередь может дёрнуть сразу несколько источников: появление сети,
     * WorkManager и ручная кнопка. Без общей блокировки два прохода
     * прочитали бы одни и те же файлы и отправили дубли.
     */
    private val sendMutex = Mutex()

    /**
     * Готовит отправку: папку очереди, квоту и анонимный идентификатор.
     *
     * Вызывается на старте приложения, до установки перехватчика
     * падений: иначе первое же падение при создании контейнера нельзя
     * было бы даже положить в очередь.
     */
    fun install(applicationContext: Context) {

        if (queue != null) return

        val app = applicationContext.applicationContext
        val directory = File(app.filesDir, TELEMETRY_DIR)

        queue = ErrorReportQueue(File(directory, PENDING_DIR))
        budget = SendBudget(File(directory, BUDGET_FILE))
        clientId = AnonymousClientId.compute(
            androidId = androidId(app),
            packageName = app.packageName,
            salt = installSalt(app)
        )
        context = app
    }

    /**
     * Отчёт о падении: кладём в очередь и сразу пробуем отправить.
     *
     * Падение завершает процесс, поэтому попытка отправки ограничена
     * по времени ([CRASH_SEND_WAIT_MS]); не успели — отчёт останется в
     * очереди и уйдёт при следующем запуске.
     */
    fun captureCrash(details: CrashDetails) {

        /* Вне тестовой сборки автоматической отправки нет вовсе. */
        if (!BuildConfig.TEST_BUILD) return

        if (!isInstalled()) return

        val payload = crashPayload(details)

        enqueue(payload)

        attemptInBackground(waitForIt = true)
    }

    /**
     * Ручной отчёт: «Отчёт об ошибке» и «Отправить лог» в настройках.
     *
     * @param kind [ErrorReportPayload.KIND_ERROR] или
     *        [ErrorReportPayload.KIND_LOG]
     * @param errorType короткая техническая метка источника
     * @param stackText текст отчёта (уже без персональных данных)
     */
    fun reportManual(
        kind: String,
        errorType: String,
        message: String,
        stackText: String
    ) {

        /* Вне тестовой сборки автоматической отправки нет вовсе. */
        if (!BuildConfig.TEST_BUILD) return

        if (!isInstalled()) return

        enqueue(
            payload(
                kind = kind,
                errorType = errorType,
                message = message,
                stack = stackText,
                occurredAtMillis = System.currentTimeMillis(),
                breadcrumbs = Breadcrumbs.snapshot(BreadcrumbLog.CRASH_SNAPSHOT)
            )
        )

        /*
         * Разбудить WorkManager здесь безопасно: вызов идёт из UI
         * настроек, а не из обработчика падения.
         */
        if (isAutomaticSendAllowed()) {
            context?.let { app -> ErrorReportWorker.enqueueNow(app) }
        }

        attemptInBackground(waitForIt = false)
    }

    /**
     * Отправляет очередь, если это разрешено политикой.
     *
     * @return сколько отчётов ушло сейчас (0 — выключено, нет сети,
     *         упёрлись в квоту или нечего отправлять)
     */
    suspend fun flushNow(): Int {

        if (!isAutomaticSendAllowed()) return 0

        val currentQueue = queue ?: return 0
        val currentBudget = budget ?: return 0

        return sendMutex.withLock {

            val sender = ErrorReportSender(
                queue = currentQueue,
                budget = currentBudget,
                send = { payload ->
                    RetrofitClient.telemetryApi.sendError(payload)
                }
            )

            runCatching { sender.flush().sent }.getOrDefault(0)
        }
    }

    /**
     * Разрешена ли автоматическая отправка прямо сейчас.
     *
     * Смотрит на `BuildConfig.TEST_BUILD` и на переключатель в
     * настройках (тот же ключ, что пишет `PreferencesStore`).
     */
    fun isAutomaticSendAllowed(): Boolean {

        val app = context ?: return false

        val enabled = app.getSharedPreferences(
            PreferencesStore.PREFERENCES_NAME,
            Context.MODE_PRIVATE
        ).getBoolean(
            PreferencesStore.KEY_AUTO_SEND_ERRORS,
            BuildConfig.TEST_BUILD
        )

        return TelemetryPolicy.isAutomaticSendAllowed(
            testBuild = BuildConfig.TEST_BUILD,
            enabledByUser = enabled
        )
    }

    /** Сколько отчётов ждёт отправки. */
    fun pendingCount(): Int = queue?.size() ?: 0

    /** Стирает очередь (настройки → диагностика). */
    fun clearQueue() {
        queue?.clear()
    }

    /** Установлена ли подсистема (после [install]). */
    fun isInstalled(): Boolean = queue != null

    private fun enqueue(payload: ErrorReportPayload) {

        queue?.enqueue(payload)
    }

    private fun attemptInBackground(waitForIt: Boolean) {

        val worker = Thread(
            {
                runCatching { runBlocking { flushNow() } }
            },
            "error-report-send"
        ).apply { isDaemon = true }

        worker.start()

        if (!waitForIt) return

        runCatching { worker.join(CRASH_SEND_WAIT_MS) }
    }

    private fun crashPayload(details: CrashDetails): ErrorReportPayload =
        payload(
            kind = ErrorReportPayload.KIND_CRASH,
            errorType = details.exceptionType,
            message = details.message.orEmpty(),
            stack = details.stackTrace,
            occurredAtMillis = details.occurredAtMillis,
            breadcrumbs = details.breadcrumbs.ifEmpty {
                Breadcrumbs.snapshot(BreadcrumbLog.CRASH_SNAPSHOT)
            }
        )

    private fun payload(
        kind: String,
        errorType: String,
        message: String,
        stack: String,
        occurredAtMillis: Long,
        breadcrumbs: List<Breadcrumb>
    ): ErrorReportPayload = fitServerLimit(
        ErrorReportPayload(
            clientId = clientId ?: UNKNOWN_CLIENT_ID,
            appVersion = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            osVersion = osVersion(),
            device = device(),
            kind = kind,
            errorType = sanitize(errorType),
            message = sanitize(message),
            stack = sanitize(stack),
            occurredAt = DateFormats.isoInstant(occurredAtMillis),
            breadcrumbs = breadcrumbs
                .takeLast(BreadcrumbLog.CRASH_SNAPSHOT)
                .map(BreadcrumbPayload::of)
        )
    )

    /**
     * Ужимает отчёт под лимит сервера (64 КБ).
     *
     * Обычный отчёт — единицы килобайт. Ужимать приходится долгий стек с
     * `Caused by` и сотню подробных breadcrumbs: сервер ответил бы 400,
     * а очередь бесконечно повторяла бы заведомо отвергаемый отчёт.
     * Порядок: сначала режем журнал (20 последних событий важнее
     * давних), потом стек, потом сообщение.
     */
    private fun fitServerLimit(report: ErrorReportPayload): ErrorReportPayload {

        if (report.estimatedBytes() <= MAX_PAYLOAD_BYTES) return report

        var trimmed = report.copy(breadcrumbs = report.breadcrumbs.takeLast(50))
        if (trimmed.estimatedBytes() <= MAX_PAYLOAD_BYTES) return trimmed

        trimmed = trimmed.copy(breadcrumbs = trimmed.breadcrumbs.takeLast(20))
        if (trimmed.estimatedBytes() <= MAX_PAYLOAD_BYTES) return trimmed

        trimmed = trimmed.copy(stack = trimmed.stack.take(24_000))
        if (trimmed.estimatedBytes() <= MAX_PAYLOAD_BYTES) return trimmed

        return trimmed.copy(
            stack = trimmed.stack.take(8_000),
            message = trimmed.message.take(1_000)
        )
    }

    /** Оценка размера JSON в байтах: запас перед лимитом сервера. */
    private fun ErrorReportPayload.estimatedBytes(): Int {

        var bytes = 500

        bytes += clientId.length + appVersion.length + platform.length
        bytes += osVersion.toByteArray(Charsets.UTF_8).size
        bytes += device.toByteArray(Charsets.UTF_8).size
        bytes += errorType.toByteArray(Charsets.UTF_8).size
        bytes += message.toByteArray(Charsets.UTF_8).size
        bytes += stack.toByteArray(Charsets.UTF_8).size

        breadcrumbs.forEach { breadcrumb ->
            bytes += 64
            bytes += breadcrumb.at.length
            bytes += breadcrumb.name.toByteArray(Charsets.UTF_8).size
            bytes += breadcrumb.detail?.toByteArray(Charsets.UTF_8)?.size ?: 0
        }

        return bytes
    }

    private fun sanitize(value: String): String = CrashReport.sanitize(value)

    private fun osVersion(): String {
        val release = Build.VERSION.RELEASE?.trim().orEmpty()
        val readable = release.ifBlank { "unknown" }
        return "$readable (API ${Build.VERSION.SDK_INT})"
    }

    private fun device(): String =
        listOf(Build.MANUFACTURER, Build.MODEL)
            .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
            .joinToString(" ")
            .ifBlank { "unknown" }

    private fun androidId(app: Context): String? =
        runCatching {
            Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()

    /**
     * Соль установки: случайный UUID, один раз записанный в prefs.
     *
     * Именно она делает хэш уникальным для установки и не даёт
     * сопоставить отчёты двух разных телефонов с одинаковым
     * `ANDROID_ID`.
     */
    private fun installSalt(app: Context): String {

        val prefs = app.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)

        prefs.getString(KEY_INSTALL_SALT, null)?.takeIf { it.isNotBlank() }?.let {
            return it
        }

        val salt = UUID.randomUUID().toString()

        prefs.edit().putString(KEY_INSTALL_SALT, salt).apply()

        return salt
    }

    private const val TELEMETRY_DIR = "telemetry"
    private const val PENDING_DIR = "pending"
    private const val BUDGET_FILE = "budget.properties"

    /** Идентификатор, если установка не завершилась (теоретический случай). */
    private const val UNKNOWN_CLIENT_ID =
        "0000000000000000000000000000000000000000000000000000000000000000"
}
