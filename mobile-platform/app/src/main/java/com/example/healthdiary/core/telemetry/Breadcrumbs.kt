package com.example.healthdiary.core.telemetry

import com.example.healthdiary.core.crash.CrashReport
import com.example.healthdiary.core.util.DateFormats
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * Одно событие журнала действий: короткая техническая метка.
 *
 * @property at момент события (миллисекунды эпохи)
 * @property name техническая метка вида `screen:home`, `sync:ok`,
 *        `http:401:api/surveys/catalog`
 * @property detail короткая подробность (код, число, тип ошибки) или
 *        `null`; **никаких** ответов, имён, адресов и идентификаторов
 */
data class Breadcrumb(
    val at: Long,
    val name: String,
    val detail: String? = null
) {

    /** Строка для файла и отчёта: `screen:home` или `sync:ok sent=3`. */
    fun format(): String = if (detail.isNullOrBlank()) {
        name
    } else {
        "$name $detail"
    }

    /** Момент в формате контракта телеметрии. */
    fun isoAt(): String = DateFormats.isoInstant(at)
}

/**
 * Журнал действий (breadcrumbs) для разбора проблем на телефоне.
 *
 * Зачем. Тестировщик присылает «не работает», а `logcat` без
 * компьютера не посмотреть. Короткая цепочка «открыл Главную → начал
 * опрос → ответил → завершил → синхронизация вернула 401» объясняет
 * проблему лучше, чем одно сообщение об ошибке, и при этом не содержит
 * медицинских данных.
 *
 * Устроено в двух слоях:
 *  • **память** — кольцевой буфер на [capacity] последних событий
 *    (по умолчанию 200). Читается обработчиком падения, экраном
 *    «отправить лог» и очередью телеметрии;
 *  • **файл** `filesDir/logs/breadcrumbs.log` — переживает перезапуск
 *    и смерть процесса. Размер ограничен [maxFileBytes] (512 КБ):
 *    при переполнении старая половина отрезается по границе строки.
 *
 * Запись на диск идёт в **одном рабочем потоке** через очередь
 * ([writer]); вызывающий код (UI, синхронизация) не ждёт диска. Если
 * файл не задан (`filesDir == null`) журнал живёт только в памяти —
 * так его проверяют unit-тесты.
 *
 * Приватность. В журнал попадают только технические метки. Любая
 * подробность проходит через [CrashReport.sanitize]: адреса, токены и
 * значения похожих на секреты полей маскируются. Имена событий
 * нормализуются до `[a-z0-9_.:/-]`, поэтому вставить в метку строку с
 * пробелами или кириллицей нельзя.
 */
class BreadcrumbLog(
    filesDir: File?,
    private val capacity: Int = MAX_EVENTS,
    private val maxFileBytes: Long = MAX_FILE_BYTES,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val writer: ExecutorService = newWriter()
) {

    /** Файл журнала: `filesDir/logs/breadcrumbs.log`; `null` — только память. */
    val file: File? = filesDir?.let {
        File(File(it, DIRECTORY_NAME), FILE_NAME)
    }

    private val lock = Any()

    private val buffer = ArrayDeque<Breadcrumb>(capacity)

    /**
     * Записывает событие.
     *
     * @param name метка (`screen:home`, `action:start_survey`, …);
     *        нормализуется и обрезается до [MAX_NAME_LENGTH]
     * @param detail короткая подробность; чистится [CrashReport.sanitize]
     */
    fun event(name: String, detail: String? = null) {

        val cleanName = normalizeName(name)

        if (cleanName.isEmpty()) return

        val breadcrumb = Breadcrumb(
            at = clock(),
            name = cleanName,
            detail = normalizeDetail(detail)
        )

        synchronized(lock) {
            buffer.addLast(breadcrumb)
            while (buffer.size > capacity) buffer.removeFirst()
        }

        val target = file ?: return

        runCatching {
            writer.execute {
                runCatching { append(target, breadcrumb) }
            }
        }.onFailure { rejected ->
            /* Очередь закрыта (выход из приложения) — журнал в памяти уже есть. */
            if (rejected !is RejectedExecutionException) throw rejected
        }
    }

    /** Последние [limit] событий в порядке «старые → новые». */
    fun snapshot(limit: Int = CRASH_SNAPSHOT): List<Breadcrumb> =
        synchronized(lock) {
            if (limit <= 0) return emptyList()
            buffer.takeLast(limit.coerceAtMost(buffer.size))
        }

    /**
     * Текст журнала: по строке на событие, для «Поделиться» и отчёта.
     */
    fun text(limit: Int = CRASH_SNAPSHOT): String =
        snapshot(limit).joinToString("\n") { breadcrumb ->
            "${localTime(breadcrumb.at)} ${breadcrumb.format()}"
        }

    /** Стирает журнал из памяти и с диска. */
    fun clear() {

        synchronized(lock) {
            buffer.clear()
        }

        val target = file ?: return

        runCatching {
            writer.execute { runCatching { target.delete() } }
        }
    }

    /**
     * Дожидается, пока рабочий поток допишет уже поставленные события.
     *
     * Нужен обработчику падения и тестам: процесс завершается сразу
     * после записи файла, и «записать в фоне» без ожидания потеряло бы
     * последние события.
     */
    fun flush() {
        val idle = runCatching { writer.submit {} }.getOrNull() ?: return
        runCatching { idle.get(FLUSH_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
    }

    /** Останавливает рабочий поток (тесты и завершение процесса). */
    fun shutdown() {
        writer.shutdownNow()
    }

    private fun append(target: File, breadcrumb: Breadcrumb) {

        target.parentFile?.mkdirs()

        target.appendText(breadcrumb.format() + "\n", Charsets.UTF_8)

        trim(target)
    }

    /**
     * Обрезает файл, если он перерос [maxFileBytes].
     *
     * Оставляем последнюю половину лимита и отбрасываем неполную первую
     * строку: журнал — последовательность строк, и «половина события»
     * в начале файла читалась бы как битая запись.
     */
    private fun trim(target: File) {

        if (!target.exists() || target.length() <= maxFileBytes) return

        val keepBytes = (maxFileBytes / 2).coerceAtLeast(MIN_KEEP_BYTES)

        runCatching {
            RandomAccessFile(target, "rw").use { raf ->

                val length = raf.length()
                val start = (length - keepBytes).coerceAtLeast(0L)
                val bytes = ByteArray((length - start).toInt())

                raf.seek(start)
                raf.readFully(bytes)

                val tail = String(bytes, Charsets.UTF_8)
                val newline = tail.indexOf('\n')

                val kept = if (newline >= 0) tail.substring(newline + 1) else tail

                raf.setLength(0L)
                raf.seek(0L)
                raf.write(kept.toByteArray(Charsets.UTF_8))
            }
        }
    }

    companion object {

        /** Сколько последних событий попадает в отчёт о сбое и в лог. */
        const val CRASH_SNAPSHOT = 100

        /** Размер кольцевого буфера в памяти. */
        const val MAX_EVENTS = 200

        /** Предел файла журнала: 512 КБ. */
        const val MAX_FILE_BYTES = 512L * 1024L

        /** Папка журнала внутри `filesDir`. */
        const val DIRECTORY_NAME = "logs"

        const val FILE_NAME = "breadcrumbs.log"

        private const val MAX_NAME_LENGTH = 80
        private const val MAX_DETAIL_LENGTH = 200
        private const val MIN_KEEP_BYTES = 256L
        private const val FLUSH_TIMEOUT_MS = 2000L

        /**
         * Разрешённые символы метки: технические (`screen:home`,
         * `http:401:api/surveys/catalog`). Слэш нужен путям API,
         * двоеточие — префиксам и коду ответа.
         */
        private val nameAllowed = Regex("[a-z0-9_.:/\\-]")

        private val timeFormat = ThreadLocal.withInitial {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        }

        internal fun normalizeName(raw: String): String =
            raw.trim()
                .lowercase(Locale.US)
                .map { char -> if (nameAllowed.matches(char.toString())) char else '_' }
                .joinToString("")
                .trim('_', ':', '.', '-')
                .take(MAX_NAME_LENGTH)

        internal fun normalizeDetail(raw: String?): String? {

            val value = raw?.takeIf { it.isNotBlank() } ?: return null

            return CrashReport.sanitize(value)
                .replace('\n', ' ')
                .replace('\r', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(MAX_DETAIL_LENGTH)
                .ifBlank { null }
        }

        private fun localTime(millis: Long): String =
            requireNotNull(timeFormat.get()).format(Date(millis))

        private fun newWriter(): ExecutorService =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "breadcrumbs-writer").apply {
                    isDaemon = true
                    priority = Thread.MIN_PRIORITY
                }
            }
    }
}

/**
 * Глобальный журнал действий приложения.
 *
 * Один экземпляр на процесс: его читает обработчик падения
 * (`CrashReportCenter`), из него берут события очередь телеметрии и
 * окно «отправить лог». Пока [install] не вызван (unit-тесты других
 * модулей), все методы — безопасный no-op.
 */
object Breadcrumbs {

    @Volatile
    private var log: BreadcrumbLog? = null

    /** Ставит журнал в `filesDir`. Повторный вызов возвращает прежний. */
    fun install(
        filesDir: File,
        capacity: Int = BreadcrumbLog.MAX_EVENTS,
        maxFileBytes: Long = BreadcrumbLog.MAX_FILE_BYTES,
        clock: () -> Long = { System.currentTimeMillis() }
    ): BreadcrumbLog {

        log?.let { return it }

        val created = BreadcrumbLog(
            filesDir = filesDir,
            capacity = capacity,
            maxFileBytes = maxFileBytes,
            clock = clock
        )

        log = created

        return created
    }

    /** Записать короткое техническое событие. */
    fun event(name: String, detail: String? = null) {
        log?.event(name, detail)
    }

    /** Последние события (по умолчанию — 100, как в отчёте о сбое). */
    fun snapshot(limit: Int = BreadcrumbLog.CRASH_SNAPSHOT): List<Breadcrumb> =
        log?.snapshot(limit) ?: emptyList()

    /** Текст журнала для «Поделиться» и отчёта. */
    fun text(limit: Int = BreadcrumbLog.CRASH_SNAPSHOT): String =
        log?.text(limit) ?: ""

    fun clear() {
        log?.clear()
    }

    fun flush() {
        log?.flush()
    }

    /** Установлен ли журнал (в приложении — всегда после старта). */
    fun isInstalled(): Boolean = log != null
}
