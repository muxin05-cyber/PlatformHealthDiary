package com.example.healthdiary.data.sync

/**
 * Пустые реализации новых портов синхронизации (v270).
 *
 * Нужны тестам, которые проверяют только ответы: очередь завершений
 * там не участвует, но конструктор `SyncCoordinator` требует порты
 * явно — «по умолчанию ничего не отправлять» должно быть видно в
 * тесте, а не спрятано в значениях по умолчанию продакшн-класса.
 */
internal class NoCompletions : SurveyCompletionGateway {

    override suspend fun nextPending(
        accountId: String,
        limit: Int,
        now: Long
    ): List<PendingCompletion> = emptyList()

    override suspend fun markSent(accountId: String, surveyId: String) = Unit

    override suspend fun markRetry(
        accountId: String,
        surveyId: String,
        retryCount: Int,
        nextAttemptAt: Long,
        error: String
    ) = Unit

    override suspend fun markDropped(
        accountId: String,
        surveyId: String,
        error: String
    ) = Unit

    override suspend fun markFailed(
        accountId: String,
        surveyId: String,
        error: String
    ) = Unit

    override suspend fun countPending(accountId: String): Int = 0
}

/** Завершение, которое никуда не уходит и никогда не падает. */
internal class NoCompleter : SurveyCompleter {
    override suspend fun complete(surveyId: String) = Unit
}
