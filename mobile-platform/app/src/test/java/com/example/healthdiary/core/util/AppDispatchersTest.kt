package com.example.healthdiary.core.util

import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Подменяемые диспетчеры.
 *
 * Без них тест репозитория или ViewModel вынужден ходить в настоящий
 * ввод-вывод. Здесь проверяется сама подмена: по умолчанию —
 * стандартные диспетчеры, после [AppDispatchers.override] — заданные,
 * после [AppDispatchers.reset] — снова стандартные.
 */
class AppDispatchersTest {

    @After
    fun tearDown() {
        AppDispatchers.reset()
    }

    @Test
    fun `по умолчанию используются стандартные диспетчеры`() {
        assertSame(Dispatchers.IO, AppDispatchers.io)
        assertSame(Dispatchers.Default, AppDispatchers.default)
    }

    @Test
    fun `подмена действует на оба диспетчера`() {
        AppDispatchers.override(
            io = Dispatchers.Unconfined,
            default = Dispatchers.Unconfined
        )

        assertSame(Dispatchers.Unconfined, AppDispatchers.io)
        assertSame(Dispatchers.Unconfined, AppDispatchers.default)
    }

    @Test
    fun `подменять можно только один диспетчер`() {
        AppDispatchers.override(io = Dispatchers.Unconfined)

        assertSame(Dispatchers.Unconfined, AppDispatchers.io)
        assertSame(Dispatchers.Default, AppDispatchers.default)
    }

    @Test
    fun `сброс возвращает стандартные диспетчеры`() {
        AppDispatchers.override(
            io = Dispatchers.Unconfined,
            default = Dispatchers.Unconfined
        )

        AppDispatchers.reset()

        assertSame(Dispatchers.IO, AppDispatchers.io)
        assertSame(Dispatchers.Default, AppDispatchers.default)
    }
}
