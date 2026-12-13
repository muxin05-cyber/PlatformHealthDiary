package com.example.healthdiary.core.security

import android.os.Build
import java.io.File

/**
 * Признаки изменённой среды: рут, эмулятор, отладочная прошивка.
 *
 * Назначение — **мягкое** ужесточение, а не блокировка. Приложение не
 * отказывается работать и не показывает «вас взломали»: на рутованном
 * телефоне живут обычные пациенты. Меняется одно поведение — льготное
 * окно блокировки. Обычно после возврата из фона код не спрашивается
 * минуту (`LOCK_TIMEOUT_MS`); на изменённой среде код спрашивается
 * каждый раз, потому что именно в этом окне мог бы «пролезть» другой
 * процесс с доступом к данным приложения.
 *
 * Собранные признаки передаются в чистую функцию [DeviceTrust], поэтому
 * распознавание проверяется JVM-тестами без устройства.
 */
object DeviceIntegrity {

    private val modified: Boolean by lazy { isModifiedNow() }

    /** Похоже ли устройство на рутованное/эмулятор/отладочную сборку. */
    fun isModified(): Boolean = modified

    /**
     * Льготное окно блокировки: на изменённой среде — ноль (код каждый
     * возврат в приложение), иначе настроенное значение.
     */
    fun effectiveLockTimeoutMs(configured: Long): Long =
        if (modified) 0L else configured

    internal fun isModifiedNow(): Boolean =
        DeviceTrust.isLikelyModified(
            DeviceSignals(
                tags = Build.TAGS,
                type = Build.TYPE,
                fingerprint = Build.FINGERPRINT,
                model = Build.MODEL,
                hardware = Build.HARDWARE,
                product = Build.PRODUCT,
                suBinaryFound = SU_PATHS.any { path ->
                    runCatching { File(path).exists() }.getOrDefault(false)
                }
            )
        )

    /**
     * Где обычно лежит `su`. Проверяется существование файла, а не
     * работоспособность: детект не должен ничего запускать.
     */
    private val SU_PATHS = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/system/sd/xbin/su",
        "/system/bin/failsafe/su",
        "/data/local/su",
        "/data/local/bin/su",
        "/data/local/xbin/su"
    )
}

/** Снимок свойств сборки, по которым решается, «обычная» ли среда. */
data class DeviceSignals(
    val tags: String? = null,
    val type: String? = null,
    val fingerprint: String? = null,
    val model: String? = null,
    val hardware: String? = null,
    val product: String? = null,
    val suBinaryFound: Boolean = false
)

/**
 * Чистое правило «среда изменена».
 *
 * Ничего не блокирует и не влияет на работу само по себе; результат
 * использует только [DeviceIntegrity.effectiveLockTimeoutMs].
 */
object DeviceTrust {

    private val EMULATOR_MODEL_MARKERS = listOf(
        "google_sdk",
        "emulator",
        "android sdk built for",
        "sdk_gphone",
        "goldfish",
        "ranchu"
    )

    private val EMULATOR_HARDWARE = setOf(
        "goldfish",
        "ranchu",
        "vbox86",
        "qemu"
    )

    fun isLikelyModified(signals: DeviceSignals): Boolean {

        if (signals.suBinaryFound) return true

        val tags = signals.tags.orEmpty().lowercase()

        // test-keys — самоподписанная сборка ОС (AOSP/кастомная прошивка).
        if (tags.contains("test-keys")) return true

        val type = signals.type.orEmpty().lowercase()

        // eng/userdebug — отладочная прошивка с root-доступом через adb.
        if (type == "eng" || type == "userdebug") return true

        val fingerprint = signals.fingerprint.orEmpty().lowercase()

        if (fingerprint.isBlank() || fingerprint == "unknown") return true
        if (fingerprint.startsWith("generic")) return true

        val model = signals.model.orEmpty().lowercase()

        if (EMULATOR_MODEL_MARKERS.any { model.contains(it) }) return true

        val hardware = signals.hardware.orEmpty().lowercase()

        if (hardware in EMULATOR_HARDWARE) return true

        val product = signals.product.orEmpty().lowercase()

        return product.startsWith("sdk") ||
                product.startsWith("google_sdk") ||
                product.startsWith("vbox86") ||
                product.startsWith("emulator")
    }
}
