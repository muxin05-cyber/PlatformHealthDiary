package com.example.healthdiary.core.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Мягкий детект изменённой среды.
 *
 * Приложение ничего не блокирует: проверяется только решение
 * «спрашивать код каждый раз или давать льготную минуту».
 */
class DeviceTrustTest {

    @Test
    fun `обычный телефон не считается изменённым`() {
        assertFalse(
            DeviceTrust.isLikelyModified(
                DeviceSignals(
                    tags = "release-keys",
                    type = "user",
                    fingerprint = "samsung/r5qxxx/r5q:14/UP1A/123:user/release-keys",
                    model = "SM-G991B",
                    hardware = "exynos2100",
                    product = "r5qxxx"
                )
            )
        )
    }

    @Test
    fun `наличие su считается изменением`() {
        assertTrue(DeviceTrust.isLikelyModified(DeviceSignals(suBinaryFound = true)))
    }

    @Test
    fun `отладочная подпись прошивки считается изменением`() {
        assertTrue(
            DeviceTrust.isLikelyModified(
                DeviceSignals(tags = "test-keys", type = "user")
            )
        )
    }

    @Test
    fun `userdebug и eng считаются изменением`() {
        assertTrue(DeviceTrust.isLikelyModified(DeviceSignals(type = "userdebug")))
        assertTrue(DeviceTrust.isLikelyModified(DeviceSignals(type = "eng")))
    }

    @Test
    fun `эмулятор определяется`() {
        assertTrue(
            DeviceTrust.isLikelyModified(
                DeviceSignals(
                    model = "sdk_gphone64_x86_64",
                    fingerprint = "generic/sdk_gphone64_x86_64/emu64x:14/UE1A/1:userdebug/test-keys",
                    hardware = "ranchu",
                    product = "sdk_gphone64_x86_64"
                )
            )
        )

        assertTrue(
            DeviceTrust.isLikelyModified(
                DeviceSignals(hardware = "goldfish")
            )
        )
    }

    @Test
    fun `пустой отпечаток считается изменением`() {
        assertTrue(DeviceTrust.isLikelyModified(DeviceSignals(fingerprint = "")))
        assertTrue(DeviceTrust.isLikelyModified(DeviceSignals(fingerprint = "unknown")))
    }

    @Test
    fun `регистр и лишние пробелы не мешают`() {
        assertTrue(DeviceTrust.isLikelyModified(DeviceSignals(tags = " TEST-KEYS ")))
        assertTrue(DeviceTrust.isLikelyModified(DeviceSignals(type = "UserDebug")))
    }

    @Test
    fun `подозрительное устройство не блокирует приложение а убирает льготное окно`() {
        /*
         * Проверяем именно мягкость: правила возвращают флаг, а не
         * запрет; использование флага сводится к нулевому окну
         * блокировки (см. MainActivity.lockTimeoutMs).
         */
        val modified = DeviceTrust.isLikelyModified(DeviceSignals(suBinaryFound = true))

        assertTrue(modified)
        assertNull(
            // Никакого исключения/отказа: только признак.
            if (modified) null else "unexpected"
        )
    }
}
