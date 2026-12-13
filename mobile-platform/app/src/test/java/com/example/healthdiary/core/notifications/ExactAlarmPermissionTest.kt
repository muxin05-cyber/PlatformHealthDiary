package com.example.healthdiary.core.notifications

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Правило «пора ли просить разрешение на точные будильники».
 *
 * Сама проверка живёт в [ExactAlarmPermission] и не зависит
 * от Android, поэтому проверяется на JVM: без разрешения напоминание
 * может опоздать, и экран настроек должен предложить его выдать.
 */
class ExactAlarmPermissionTest {

    @Test
    fun `до Android 12 разрешение не нужно`() {
        assertFalse(
            ExactAlarmPermission.isRequestRequired(
                sdkInt = 30,
                allowed = false
            )
        )

        assertFalse(
            ExactAlarmPermission.isRequestRequired(
                sdkInt = 24,
                allowed = false
            )
        )
    }

    @Test
    fun `на Android 12 без разрешения напоминаем о кнопке`() {
        assertTrue(
            ExactAlarmPermission.isRequestRequired(
                sdkInt = 31,
                allowed = false
            )
        )
    }

    @Test
    fun `с выданным разрешением кнопка не нужна`() {
        assertFalse(
            ExactAlarmPermission.isRequestRequired(
                sdkInt = 31,
                allowed = true
            )
        )

        assertFalse(
            ExactAlarmPermission.isRequestRequired(
                sdkInt = 36,
                allowed = true
            )
        )
    }

    @Test
    fun `на новых версиях правило то же`() {
        assertTrue(
            ExactAlarmPermission.isRequestRequired(
                sdkInt = 36,
                allowed = false
            )
        )
    }
}
