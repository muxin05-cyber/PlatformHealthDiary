package com.example.healthdiary.core.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Диспетчеры приложения в одном месте.
 *
 * Репозитории обращались к `Dispatchers.IO` напрямую в пятидесяти
 * девяти местах: подменить их в тесте нельзя, поэтому любой тест
 * репозитория (даже на чистую логику) требовал настоящего ввода-вывода
 * и настоящих корутинных задержек.
 *
 * Здесь те же значения по умолчанию, но их можно подменить — так же,
 * как часы ([AppClock]). Подмена глобальная и нужна только тестам:
 * боевой код значения не меняет.
 *
 * `Dispatchers.Main` здесь намеренно нет: обращение к нему в обычном
 * JVM-тесте падает, а явно указанных главных диспетчеров в коде нет.
 */
object AppDispatchers {

    /** Ввод-вывод: сеть, диск, SQLite. */
    @Volatile
    var io: CoroutineDispatcher = Dispatchers.IO

    /** Работа на процессоре: хеширование, разбор JSON, шифрование. */
    @Volatile
    var default: CoroutineDispatcher = Dispatchers.Default

    /** Подмена диспетчеров (только тесты). */
    fun override(
        io: CoroutineDispatcher? = null,
        default: CoroutineDispatcher? = null
    ) {
        io?.let { this.io = it }
        default?.let { this.default = it }
    }

    /** Возвращает стандартные диспетчеры. */
    fun reset() {
        io = Dispatchers.IO
        default = Dispatchers.Default
    }
}
