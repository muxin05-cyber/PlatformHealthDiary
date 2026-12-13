package com.example.healthdiary.core.crash

import com.example.healthdiary.core.telemetry.Breadcrumb
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Технические сведения о сборке и телефоне, которые попадают в отчёт
 * о сбое.
 *
 * @property versionName `BuildConfig.VERSION_NAME` — то, что человек
 *        видит в «О приложении»
 * @property versionCode `BuildConfig.VERSION_CODE` — номер сборки,
 *        по нему разработчик находит APK
 * @property manufacturer `Build.MANUFACTURER` («HUAWEI»), пустая
 *        строка заменяется на «unknown» ещё в [CrashReportCenter]
 * @property model `Build.MODEL` («EML-L29»)
 * @property androidRelease `Build.VERSION.RELEASE` («10»)
 * @property sdkInt `Build.VERSION.SDK_INT` (29)
 */
data class CrashEnvironment(
    val versionName: String,
    val versionCode: Int,
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int
)

/**
 * Готовое к записи описание одного падения.
 *
 * Отдельный от [Throwable] тип нужен, чтобы формат отчёта проверялся
 * обычным JUnit-тестом: здесь только строки, никаких `android.*`.
 *
 * @property occurredAtMillis время необработанного исключения
 * @property threadName имя потока («main», «OkHttp Dispatcher»)
 * @property exceptionType полное имя класса исключения
 * @property message сообщение исключения (может быть `null` — тогда
 *        в отчёте стоит «(нет)»)
 * @property stackTrace полный стек вызовов вместе с `Caused by`,
 *        построчно и с отступами, как в logcat
 * @property breadcrumbs последние события журнала действий
 *        (`core/telemetry/Breadcrumbs`): по ним видно, что пациент
 *        делал перед падением. Пустой список — журнал не установлен
 *        или событий ещё не было.
 */
data class CrashDetails(
    val occurredAtMillis: Long,
    val threadName: String,
    val exceptionType: String,
    val message: String?,
    val stackTrace: String,
    val breadcrumbs: List<Breadcrumb> = emptyList()
)

/**
 * Формат отчёта о сбое для отправки в мессенджер с телефона.
 *
 * Зачем это здесь. На телефоне тестировщика `logcat` недоступен: чтобы
 * узнать причину падения, нужен компьютер, кабель и `adb` — а у врача
 * и у тестирующей сборки обычно нет ни того, ни другого. Поэтому
 * приложение само собирает компактный текстовый отчёт, который можно
 * переслать в чат прямо с телефона (см. [CrashReportCenter]).
 *
 * Что попадает в отчёт:
 *  • время падения;
 *  • версия приложения и её номер (`VERSION_NAME`, `VERSION_CODE`);
 *  • производитель, модель и версия Android;
 *  • имя потока, тип и сообщение исключения;
 *  • полный стек вызовов (все кадры, включая `Caused by`).
 *
 * Чего в отчёте нет и почему. Здесь нет ни аккаунта, ни адреса почты,
 * ни ответов на опросы, ни имени, ни токенов, ни паролей. Текст
 * ошибки — единственное место, куда что-то из данных могло бы
 * случайно попасть (например, сервер вернул `token=…` или в
 * сообщении оказался адрес из формы). Поэтому любой фрагмент перед
 * записью проходит через [sanitize]: адреса заменяются на
 * «‹почта скрыта›», а значения похожих на секреты полей — на
 * «‹скрыто›». Это дешёвая страховка: отчёт уходит в мессенджер, где
 * ошибочно вложенный адрес останется навсегда.
 *
 * Стек не обрезается: диагностическая ценность именно в последних
 * кадрах. Никаких дампов массивов и коллекций отчёт не делает — в нём
 * только строки стека (они ограничены сотней кадров).
 */
object CrashReport {

    /** Первая строка отчёта о необработанном исключении. */
    const val TITLE_CRASH = "HealthDiary — отчёт о сбое"

    /** Первая строка отчёта, собранного вручную из настроек. */
    const val TITLE_BUILD = "HealthDiary — отчёт о сборке"

    /** Первая строка журнала действий для кнопки «Отправить лог». */
    const val TITLE_LOG = "HealthDiary — лог действий"

    /** Заголовок раздела журнала действий в отчёте. */
    const val BREADCRUMBS_HEADER = "Лог действий:"

    /** Заглушка, когда журнала действий ещё нет. */
    const val NO_BREADCRUMBS = "События журнала действий отсутствуют."

    /**
     * Сколько последних событий журнала попадает в один отчёт.
     *
     * Сто — компромисс: цепочка «открыл опрос → ответил → ушёл в фон →
     * синхронизация» укладывается в десяток строк, а длиннее отчёт
     * становится неудобно читать в мессенджере.
     */
    const val MAX_BREADCRUMBS = 100

    /**
     * Заглушка вместо значения, похожего на секрет.
     *
     * В самом тексте заглушки нет английских слов `token` и `password`:
     * отчёт открывают в чужих мессенджерах, и «password=‹скрыто›» на
     * экране выглядит как перепутанная разметка.
     */
    const val MASK_SECRET = "‹скрыто›"

    /** Заглушка вместо адреса электронной почты. */
    const val MASK_EMAIL = "‹почта скрыта›"

    /**
     * Предел цепочки `Caused by`.
     *
     * Циклические причины в теории возможны (исключение из
     * `ExceptionInInitializerError` и обратно), а отчёт пишется в
     * обработчике падения, где зависать нельзя. Восьми уровней заведомо
     * хватает: реальные цепочки короче.
     */
    private const val MAX_CAUSE_DEPTH = 8

    private const val RULE = "────────────────────────────"

    private const val STACK_HEADER = "Стек вызовов:"
    private const val NO_MESSAGE = "(нет)"

    /**
     * Время события журнала: только часы, минуты, секунды и
     * миллисекунды. Дата и часовой пояс уже стоят строкой «Время:» в
     * начале отчёта, а сотня полных дат сделала бы журнал нечитаемым.
     */
    private val BREADCRUMB_TIME = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    private const val NO_CRASH_NOTE =
        "Сведений о падении нет: за последнее время необработанных " +
                "исключений не было."

    /**
     * Адрес электронной почты: `user@mail.ru`, `a.b+c@d.example.org`.
     *
     * Ищем до маскировки `@`, иначе адрес превратится в бессмысленный
     * набор слов вокруг символа.
     */
    private val EMAIL = Regex(
        pattern = "[A-Za-z0-9._%+\\-]+@[A-Za-z0-9\\-]+(?:\\.[A-Za-z0-9\\-]+)+"
    )

    /**
     * Ключи, рядом с которыми стоит значение секрета.
     *
     * Маскируется и само слово, и значение после `=` или `:`:
     * `token=abc123` → `‹скрыто›`. Слова с продолжением
     * (`PasswordHasher`, `TokenBucket`) под шаблон не попадают: у них
     * нет границы слова после ключевого слова — это имена классов в
     * стеке, и они нужны для диагностики.
     */
    private val SECRET = Regex(
        pattern = "(?i)\\b(?:" +
                "access[_\\-\\s]?token|refresh[_\\-\\s]?token|id[_\\-\\s]?token|" +
                "token|password|passwd|pwd|secret|authorization|bearer|cookie" +
                ")\\b(?:\\s*[=:]\\s*\\S+)?"
    )

    /**
     * Собирает [CrashDetails] из необработанного исключения.
     *
     * Стек переводится в текст один раз, здесь же: в обработчике
     * падения нельзя ничего откладывать на потом — процесс завершится
     * сразу после записи файла.
     *
     * @param error исключение из `uncaughtException`
     * @param threadName имя потока, в котором оно случилось
     * @param occurredAtMillis момент падения
     */
    fun detailsOf(
        error: Throwable,
        threadName: String,
        occurredAtMillis: Long
    ): CrashDetails {

        val trace = StringBuilder()

        trace.append(error.toString())
        trace.append('\n')

        error.stackTrace.forEach { frame ->
            trace.append("\tat ").append(frame).append('\n')
        }

        var cause = error.cause
        var depth = 0
        val seen = mutableSetOf(error)

        while (cause != null && depth < MAX_CAUSE_DEPTH && seen.add(cause)) {

            trace.append("Caused by: ").append(cause).append('\n')

            cause.stackTrace.forEach { frame ->
                trace.append("\tat ").append(frame).append('\n')
            }

            cause = cause.cause
            depth++
        }

        return CrashDetails(
            occurredAtMillis = occurredAtMillis,
            threadName = threadName,
            exceptionType = error.javaClass.name,
            message = error.message,
            stackTrace = trace.toString()
        )
    }

    /**
     * Текст отчёта о падении — то, что уходит в share intent.
     *
     * Строки, по которым тестировщик правит отчёт руками, повторяют
     * формулировки «О приложении»: «Версия приложения», «Android».
     * Значения не переводятся — по ним ищут в коде.
     */
    fun format(details: CrashDetails, environment: CrashEnvironment): String =
        sanitize(
            buildString {
                appendLine(TITLE_CRASH)
                appendLine(RULE)
                appendLine("Время: ${timeText(details.occurredAtMillis)}")
                appendLine("Приложение: ${environment.versionName} (${environment.versionCode})")
                appendLine("Устройство: ${environment.manufacturer} ${environment.model}")
                appendLine("Android: ${environment.androidRelease} (API ${environment.sdkInt})")
                appendLine("Поток: ${details.threadName}")
                appendLine("Исключение: ${details.exceptionType}")
                appendLine("Сообщение: ${details.message ?: NO_MESSAGE}")
                appendBreadcrumbs(details.breadcrumbs)
                appendLine(STACK_HEADER)
                append(details.stackTrace.trimEnd())
            }
        )

    /**
     * Отчёт без падения: только сведения о сборке и телефоне.
     *
     * Нужен пункту «Отчёт об ошибке» в настройках — чтобы с телефона
     * можно было отправить хоть что-то, когда приложение не падало,
     * а просто «работает неправильно». С последними breadcrumbs отчёт
     * показывает, до чего пациент успел дойти.
     */
    fun formatBuildInfo(
        environment: CrashEnvironment,
        collectedAtMillis: Long,
        breadcrumbs: List<Breadcrumb> = emptyList()
    ): String = sanitize(
        buildString {
            appendLine(TITLE_BUILD)
            appendLine(RULE)
            appendLine("Время: ${timeText(collectedAtMillis)}")
            appendLine("Приложение: ${environment.versionName} (${environment.versionCode})")
            appendLine("Устройство: ${environment.manufacturer} ${environment.model}")
            appendLine("Android: ${environment.androidRelease} (API ${environment.sdkInt})")
            appendLine(NO_CRASH_NOTE)
            appendBreadcrumbs(breadcrumbs)
        }
    )

    /**
     * Только журнал действий — для кнопки «Отправить лог» в настройках.
     *
     * Отдельный заголовок, чтобы получатель не искал в тексте стек
     * падения, которого нет.
     */
    fun formatLog(
        environment: CrashEnvironment,
        collectedAtMillis: Long,
        breadcrumbs: List<Breadcrumb>
    ): String = sanitize(
        buildString {
            appendLine(TITLE_LOG)
            appendLine(RULE)
            appendLine("Время: ${timeText(collectedAtMillis)}")
            appendLine("Приложение: ${environment.versionName} (${environment.versionCode})")
            appendLine("Устройство: ${environment.manufacturer} ${environment.model}")
            appendLine("Android: ${environment.androidRelease} (API ${environment.sdkInt})")
            appendBreadcrumbs(breadcrumbs)
        }
    )

    /**
     * Раздел журнала действий: заголовок и последние [MAX_BREADCRUMBS]
     * событий. Пустой журнал — честная строка, а не пустое место:
     * иначе получатель отчёта гадает, не потерялись ли строки.
     */
    private fun StringBuilder.appendBreadcrumbs(breadcrumbs: List<Breadcrumb>) {

        appendLine(BREADCRUMBS_HEADER)

        if (breadcrumbs.isEmpty()) {
            appendLine(NO_BREADCRUMBS)
            return
        }

        breadcrumbs.takeLast(MAX_BREADCRUMBS).forEach { breadcrumb ->
            appendLine("${breadcrumbTime(breadcrumb.at)} ${breadcrumb.format()}")
        }
    }

    /**
     * Убирает из текста всё, что похоже на персональные данные или
     * секреты.
     *
     * Порядок важен: сначала адреса (пока в строке есть `@`), потом
     * значения секретов. Остатки `@` (например, в необычном имени
     * класса) заменяются на «(at)»: отчёт не должен содержать
     * символа, по которому почтовые клиенты делают ссылку.
     */
    fun sanitize(text: String): String = text
        .replace(EMAIL, MASK_EMAIL)
        .replace(SECRET, MASK_SECRET)
        .replace("@", "(at)")

    /**
     * Время в формате, который одинаково читается и в чате, и в
     * отчёте: `2026-11-22 12:20:50 (Europe/Moscow)`.
     *
     * Часовой пояс устройства остаётся в отчёте: по нему видно,
     * совпадает ли время падения с тем, когда тестировщик прислал
     * сообщение.
     */
    private fun timeText(millis: Long): String {

        val text = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            .format(Date(millis))

        return "$text (${TimeZone.getDefault().id})"
    }

    private fun breadcrumbTime(millis: Long): String =
        requireNotNull(BREADCRUMB_TIME.get()).format(Date(millis))
}
