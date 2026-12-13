package com.example.healthdiary.data.repository

import retrofit2.HttpException

/**
 * Запись очереди на смену пароля.
 *
 * Пароли в открытом виде никуда не пишутся: запись целиком шифруется
 * AES-GCM (ключ Keystore) и лежит в настройках до подтверждения
 * сервером. Значения восстанавливаются в [ServerJobCodec].
 */
data class PendingPasswordChange(
    val accountId: String,
    val currentPassword: String,
    val newPassword: String
)

/**
 * Запись очереди на удаление аккаунта.
 *
 * `token` и `password` нужны серверу: с v173 удаление подтверждается
 * паролем аккаунта (`{"password":"…"}` в теле запроса), без него сервер
 * отвечает `400`. Оба значения лежат только внутри зашифрованной
 * записи (AES-GCM, ключ Keystore) и исчезают вместе с ней.
 *
 * `password` пустой в двух случаях: запись перешла из версии до v173
 * (пароля в ней не было) или сервер уже отверг пароль — тогда повторять
 * бессмысленно, запись помечается `needsAttention` и очищается от
 * пароля.
 *
 * `needsAttention = true` — сервер отверг пароль или токен (401/400):
 * повторять бессмысленно, но и забывать запись нельзя. Пользователь
 * увидит предупреждение «удаление на сервере не подтверждено».
 */
data class PendingAccountDeletion(
    val accountId: String,
    val token: String,
    val password: String,
    val needsAttention: Boolean = false
)

/**
 * Кодирование записей очередей в одну строку для SharedPreferences.
 *
 * Формат: поля через символ-разделитель, обратная косая черта
 * и сам разделитель экранируются. Это не «сериализация JSON»:
 * разбирать её умеет только [ServerJobCodec], а наружу (в файл,
 * на сервер) запись не уходит — она зашифрована.
 *
 * Чистый Kotlin без Android: покрыт JVM-тестами.
 */
object ServerJobCodec {

    /** Разделитель полей: управляющий символ, которого нет в паролях. */
    private const val SEPARATOR = '\u0001'

    private const val ESCAPE = '\\'
    private const val ESCAPED_SEPARATOR = 's'

    fun encodePasswordChange(job: PendingPasswordChange): String =
        encode(listOf(job.accountId, job.currentPassword, job.newPassword))

    fun decodePasswordChange(raw: String): PendingPasswordChange? {

        val fields = decode(raw, expectedCount = 3) ?: return null

        return PendingPasswordChange(
            accountId = fields[0],
            currentPassword = fields[1],
            newPassword = fields[2]
        )
    }

    fun encodeAccountDeletion(job: PendingAccountDeletion): String =
        encode(
            listOf(
                job.accountId,
                job.token,
                job.password,
                if (job.needsAttention) "1" else "0"
            )
        )

    /**
     * Разбор записи удаления. Два формата:
     *  • текущий (v173+) — `{accountId, token, password, флаг}`;
     *  • старый (до v173) — `{accountId, token, флаг}`, пароля в нём не
     *    было. Она читается с пустым паролем: отправить её нельзя, и
     *    [AccountQueueProcessor] сразу помечает запись «требует
     *    внимания» и показывает плашку вместо запроса с пустым паролем.
     */
    fun decodeAccountDeletion(raw: String): PendingAccountDeletion? {

        decode(raw, expectedCount = 4)?.let { fields ->
            return PendingAccountDeletion(
                accountId = fields[0],
                token = fields[1],
                password = fields[2],
                needsAttention = fields[3] == "1"
            )
        }

        val legacy = decode(raw, expectedCount = 3) ?: return null

        return PendingAccountDeletion(
            accountId = legacy[0],
            token = legacy[1],
            password = "",
            needsAttention = legacy[2] == "1"
        )
    }

    /** Служебные функции открыты для тестов кодека. */
    fun encode(fields: List<String>): String =
        fields.joinToString(SEPARATOR.toString()) { escape(it) }

    /**
     * Разбор строки. Возвращает null, если запись повреждена —
     * тогда вызывающий код выбрасывает её, а не пытается угадать.
     */
    fun decode(raw: String, expectedCount: Int): List<String>? {

        if (raw.isEmpty()) return null

        val fields = mutableListOf<String>()
        val current = StringBuilder()

        var index = 0

        while (index < raw.length) {

            val symbol = raw[index]

            when {
                symbol == ESCAPE -> {
                    val next = raw.getOrNull(index + 1) ?: return null

                    when (next) {
                        ESCAPE -> current.append(ESCAPE)
                        ESCAPED_SEPARATOR -> current.append(SEPARATOR)
                        else -> return null
                    }

                    index += 2
                }

                symbol == SEPARATOR -> {
                    fields += current.toString()
                    current.clear()
                    index += 1
                }

                else -> {
                    current.append(symbol)
                    index += 1
                }
            }
        }

        fields += current.toString()

        return fields.takeIf { it.size == expectedCount }
    }

    private fun escape(value: String): String {

        val out = StringBuilder(value.length)

        value.forEach { symbol ->
            when (symbol) {
                ESCAPE -> out.append(ESCAPE).append(ESCAPE)
                SEPARATOR -> out.append(ESCAPE).append(ESCAPED_SEPARATOR)
                else -> out.append(symbol)
            }
        }

        return out.toString()
    }
}

/**
 * Итог одной серверной операции из очереди.
 *
 * Чистая классификация ошибок — покрыта JVM-тестами.
 */
enum class ServerJobOutcome {

    /** Операция выполнена (или сервер уже считает её выполненной). */
    OK,

    /** Сервер уже не знает аккаунт: для удаления это успех. */
    ALREADY_GONE,

    /** Сервер отверг запрос навсегда: 401/403, 400, 422 и прочие 4xx. */
    REJECTED,

    /** Сеть, 5xx, 408/429 (таймаут и ограничение частоты): попробуем позже. */
    RETRY;

    companion object {

        fun classify(error: Throwable?): ServerJobOutcome {

            if (error == null) return OK

            if (error !is HttpException) return RETRY

            return classify(error.code())
        }

        fun classify(httpCode: Int): ServerJobOutcome = when {
            httpCode == 404 -> ALREADY_GONE
            /*
             * 408 (таймаут запроса) и 429 (слишком много запросов) — не
             * приговор: сервер не разобрал или отложил запрос. Раньше они
             * попадали в REJECTED, и обработчик очереди стирал пароль
             * и токен, после чего удаление аккаунта и смена пароля
             * считались окончательно потерянными (MOB-03).
             */
            httpCode == 408 || httpCode == 429 -> RETRY
            httpCode in 400..499 -> REJECTED
            else -> RETRY
        }
    }
}
