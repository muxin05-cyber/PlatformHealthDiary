package com.example.healthdiary.core.telemetry

import com.example.healthdiary.core.util.DateFormats
import com.google.gson.Gson
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

/**
 * Очередь отчётов об ошибках на диске.
 *
 * Зачем файл, а не память: сеть может пропасть в момент падения или
 * ручного отчёта, а приложение — закрыться сразу после. Отчёт лежит в
 * приватной папке `filesDir/telemetry/pending/<hash>.json` и уходит
 * при следующем запуске или появлении сети (WorkManager).
 *
 * Дублей нет: имя файла — хэш тела ([ErrorReportPayload.id]). Повторная
 * отправка того же падения или двойное нажатие «Отчёт об ошибке» просто
 * не создают второй файл.
 *
 * Размер очереди ограничен [capacity]: при переполнении удаляется самый
 * старый отчёт. Хранить сотни падений смысла нет — интересны последние,
 * а лишний вес в приватной папке никому не нужен.
 */
class ErrorReportQueue(
    private val directory: File,
    private val capacity: Int = DEFAULT_CAPACITY,
    private val gson: Gson = Gson()
) {

    /** Лежит ли в очереди отчёт с таким телом. */
    fun contains(payload: ErrorReportPayload): Boolean =
        fileOf(payload.id()).exists()

    /**
     * Кладёт отчёт в очередь.
     *
     * `@Synchronized`: падение и ручной отчёт могут прийти почти
     * одновременно, и без блокировки оба прошли бы проверку «такого
     * файла ещё нет».
     *
     * @return `false`, если такой отчёт уже ждёт отправки
     */
    @Synchronized
    fun enqueue(payload: ErrorReportPayload): Boolean {

        val id = payload.id()
        val target = fileOf(id)

        if (target.exists()) return false

        runCatching {
            directory.mkdirs()

            /*
             * Пишем через временный файл: оборванная запись (кончилось
             * место, процесс убит) не должна оставить «половину JSON»,
             * которую потом не разобрать.
             */
            val temp = File(directory, "$id.tmp")

            temp.writeText(gson.toJson(payload), Charsets.UTF_8)

            if (!temp.renameTo(target)) {
                target.writeText(gson.toJson(payload), Charsets.UTF_8)
                temp.delete()
            }
        }.onFailure { return false }

        trimOverflow()

        return true
    }

    /** Все ожидающие отчёты, старые первыми. */
    fun pending(): List<QueuedReport> =
        files()
            .mapNotNull { file -> read(file) }
            .sortedWith(compareBy({ it.sortKey }, { it.id }))

    fun size(): Int = files().count { it.extension == EXTENSION }

    /** Убирает отправленный отчёт. */
    fun remove(id: String) {
        runCatching { fileOf(id).delete() }
    }

    /** Стирает всю очередь. */
    fun clear() {
        files().forEach { file -> runCatching { file.delete() } }
    }

    private fun trimOverflow() {

        val ready = pending()

        if (ready.size <= capacity) return

        /*
         * Удаляем по моменту события, а не по времени записи файла:
         * пачка отчётов может лечь на диск в одну миллисекунду, и
         * порядок «кто раньше записан» тогда произволен.
         */
        ready.take(ready.size - capacity).forEach { queued -> remove(queued.id) }
    }

    private fun files(): List<File> =
        directory.listFiles()?.toList().orEmpty()

    private fun fileOf(id: String): File = File(directory, "$id.$EXTENSION")

    private fun read(file: File): QueuedReport? {

        if (file.extension != EXTENSION) return null

        val payload = runCatching {
            gson.fromJson(file.readText(Charsets.UTF_8), ErrorReportPayload::class.java)
        }.getOrNull() ?: run {
            /* Битый файл (старая версия, обрезанная запись) не должен
               держать очередь: отправлять из него нечего. */
            runCatching { file.delete() }
            return null
        }

        if (payload.clientId.isNullOrBlank()) {
            runCatching { file.delete() }
            return null
        }

        val sortKey = DateFormats.epochMillisOfIso(payload.occurredAt) ?: 0L

        return QueuedReport(
            id = file.nameWithoutExtension,
            payload = payload,
            sortKey = sortKey
        )
    }

    /** Отчёт в очереди: содержимое и момент (для порядка отправки). */
    data class QueuedReport(
        val id: String,
        val payload: ErrorReportPayload,
        val sortKey: Long
    )

    companion object {

        /** Сколько отчётов ждёт отправки одновременно. */
        const val DEFAULT_CAPACITY = 20

        const val EXTENSION = "json"
    }
}

/**
 * Суточная квота отправок: не больше [limit] отчётов за календарный
 * день. Защита сервера и канала тестировщика от лавины падений и от
 * «циклически падающего» приложения.
 */
class SendBudget(
    private val file: File,
    private val limit: Int = TelemetryPolicy.DAILY_LIMIT,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    fun sentToday(): Int = read().sent

    fun remaining(): Int = TelemetryPolicy.remainingToday(sentToday())

    fun canSend(): Boolean = TelemetryPolicy.canSendToday(sentToday())

    /** Отмечает одну отправку; после [limit]-й отправки день считается закрытым. */
    fun recordSend() {

        val current = read()
        val today = today()

        val updated = if (current.day == today) {
            Sent(day = today, sent = current.sent + 1)
        } else {
            Sent(day = today, sent = 1)
        }

        runCatching {
            file.parentFile?.mkdirs()
            val props = Properties().apply {
                setProperty(KEY_DAY, updated.day)
                setProperty(KEY_SENT, updated.sent.toString())
            }
            file.outputStream().use { stream -> props.store(stream, null) }
        }
    }

    private fun read(): Sent {

        if (!file.exists()) return Sent(day = today(), sent = 0)

        val props = runCatching {
            Properties().apply { file.inputStream().use { load(it) } }
        }.getOrNull() ?: return Sent(day = today(), sent = 0)

        val storedDay = props.getProperty(KEY_DAY).orEmpty()

        if (storedDay != today()) return Sent(day = today(), sent = 0)

        return Sent(
            day = storedDay,
            sent = props.getProperty(KEY_SENT)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        )
    }

    private fun today(): String =
        formatter.format(Date(clock()))

    private data class Sent(val day: String, val sent: Int)

    companion object {

        private const val KEY_DAY = "day"
        private const val KEY_SENT = "sent"

        private val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    }
}

/**
 * Отправка очереди: по одному отчёту, пока разрешает квота.
 *
 * Ошибка отправки не съедает отчёт: он остаётся в очереди до следующей
 * попытки (следующий запуск, появление сети, периодический воркер).
 * Остальные отчёты после ошибки тоже не трогаем — если сеть пропала,
 * долбить сервер бессмысленно.
 */
class ErrorReportSender(
    private val queue: ErrorReportQueue,
    private val budget: SendBudget,
    private val send: suspend (ErrorReportPayload) -> Unit
) {

    private val mutex = Mutex()

    /** Отправить всё, что помещается в квоту. */
    suspend fun flush(): FlushResult = mutex.withLock {

        var sent = 0
        var failed = false

        for (queued in queue.pending()) {

            if (!budget.canSend()) break

            val result = runCatching { send(queued.payload) }

            if (result.isFailure) {
                failed = true
                break
            }

            queue.remove(queued.id)
            budget.recordSend()
            sent++
        }

        FlushResult(
            sent = sent,
            failed = failed,
            remaining = queue.size(),
            limitReached = !budget.canSend()
        )
    }

    /**
     * @property sent сколько отчётов ушло сейчас
     * @property failed была ли ошибка отправки (очередь осталась)
     * @property remaining сколько отчётов ещё ждёт
     * @property limitReached упёрлись ли в суточную квоту
     */
    data class FlushResult(
        val sent: Int,
        val failed: Boolean,
        val remaining: Int,
        val limitReached: Boolean
    )
}
