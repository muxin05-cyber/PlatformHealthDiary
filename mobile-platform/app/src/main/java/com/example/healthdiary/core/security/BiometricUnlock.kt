package com.example.healthdiary.core.security

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.hardware.fingerprint.FingerprintManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Вход по отпечатку пальца.
 *
 * Используется системный `BiometricPrompt` (API 28+): отдельной
 * библиотеки `androidx.biometric` в наборе зависимостей нет, а для
 * «просто разблокировать приложение» хватает платформенного API.
 * На старых версиях (24–27) доступен только код-пароль.
 *
 * Наличие датчика проверяется отдельно: на API 29+ через
 * `BiometricManager`, на API 28 — через устаревший `FingerprintManager`.
 */
object BiometricUnlock {

    /**
     * Есть ли в устройстве сканер отпечатка вообще.
     *
     * Нужно, чтобы показывать предложение «добавить отпечаток» на
     * телефонах с датчиком даже до того, как пользователь записал
     * палец в системных настройках.
     */
    fun hasHardware(context: Context): Boolean {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {

            val manager = context.getSystemService(BiometricManager::class.java)
                ?: return false

            val result = manager.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_WEAK
            )

            return result != BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE &&
                    result != BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE
        }

        @Suppress("DEPRECATION")
        val fingerprint = context.getSystemService(FingerprintManager::class.java)
            ?: return false

        @Suppress("DEPRECATION")
        return fingerprint.isHardwareDetected
    }

    /**
     * Датчик есть и в нём записан хотя бы один палец: биометрию
     * можно реально использовать для входа.
     */
    fun canUse(context: Context): Boolean {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {

            val manager = context.getSystemService(BiometricManager::class.java)
                ?: return false

            return manager.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_WEAK
            ) == BiometricManager.BIOMETRIC_SUCCESS
        }

        @Suppress("DEPRECATION")
        val fingerprint = context.getSystemService(FingerprintManager::class.java)
            ?: return false

        @Suppress("DEPRECATION")
        return fingerprint.isHardwareDetected && fingerprint.hasEnrolledFingerprints()
    }

    /**
     * Показывает системный диалог отпечатка.
     * @return false, если показать диалог нельзя (нет датчика/старый API)
     */
    fun authenticate(
        activity: Activity,
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit = {}
    ): Boolean {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!canUse(activity)) return false

        val executor = ContextCompat.getMainExecutor(activity)

        val prompt = BiometricPrompt.Builder(activity)
            .setTitle("Вход по отпечатку")
            .setSubtitle("Приложите палец к датчику")
            .setNegativeButton("Ввести код", executor) { _, _ -> }
            .build()

        prompt.authenticate(
            android.os.CancellationSignal(),
            executor,
            object : BiometricPrompt.AuthenticationCallback() {

                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult?
                ) {
                    onSuccess()
                }

                override fun onAuthenticationError(
                    errorCode: Int,
                    errString: CharSequence?
                ) {
                    onFailure(errString?.toString().orEmpty())
                }
            }
        )

        return true
    }
}
