package com.example.healthdiary.core.security

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.util.Log
import com.example.healthdiary.BuildConfig
import java.security.MessageDigest

/**
 * Проверка целостности установленного приложения.
 *
 * Что проверяется:
 *  • release-сборка не должна оказаться `debuggable`: пересобранный
 *    APK с включённой отладкой открывает данные через `run-as` и
 *    `adb`, а Play Protect такой вариант и так помечает как небезопасный;
 *  • сертификат подписи должен совпадать с тем, которым приложение
 *    было выпущено ([BuildConfig.EXPECTED_SIGNING_CERT_SHA256]).
 *    Отпечаток вычисляет сборка из того же `keystore.properties`, что
 *    и подпись, поэтому разойтись они не могут. Если ключа при сборке
 *    не было (unsigned APK), поле пустое и проверка подписи просто не
 *    выполняется — иначе сборка без ключа падала бы на запуске.
 *
 * Реакция — как у [DeviceIntegrity]: никакой блокировки и никаких
 * «вас взломали». Код-пароль спрашивается при каждом возврате в
 * приложение, а факт пишется в logcat без персональных данных.
 *
 * Сравнение отпечатков вынесено в чистую функцию [matchesSignature] и
 * покрыто JVM-тестами: на устройстве с подменённой подписью тест не
 * поставишь, а правило проверить нужно.
 */
object AppIntegrity {

    private const val TAG = "AppIntegrity"

    /** APK собран как отладочный, хотя это release-сборка. */
    const val SIGNAL_DEBUGGABLE = "debuggable"

    /** Сертификат подписи не совпал с ожидаемым. */
    const val SIGNAL_SIGNATURE = "signature"

    /**
     * Совпадает ли фактический отпечаток сертификата с ожидаемым.
     *
     * @param expectedHex отпечаток из сборки; пустой — проверка выключена
     * @param actualHex отпечатки сертификатов установленного APK
     */
    fun matchesSignature(expectedHex: String, actualHex: List<String>): Boolean {

        val expected = expectedHex.trim().lowercase()

        if (expected.isEmpty()) return true

        return actualHex.any { it.trim().lowercase() == expected }
    }

    /**
     * Первая найденная проблема целостности либо `null`.
     *
     * @param expectedSha256 ожидаемый отпечаток (по умолчанию — из сборки)
     */
    fun problem(
        context: Context,
        expectedSha256: String = BuildConfig.EXPECTED_SIGNING_CERT_SHA256,
        isDebuggableBuild: Boolean = BuildConfig.DEBUG
    ): String? {

        if (!isDebuggableBuild && isDebuggable(context)) return SIGNAL_DEBUGGABLE

        if (!matchesSignature(expectedSha256, signatureDigests(context))) {
            return SIGNAL_SIGNATURE
        }

        return null
    }

    /**
     * То же, что [problem], но с записью в logcat. Персональных данных
     * в сообщении нет — только имя сигнала.
     */
    fun problemOrNull(context: Context): String? =
        runCatching { problem(context) }
            .onSuccess { signal ->
                if (signal != null) {
                    Log.w(TAG, "Приложение считает среду изменённой: $signal")
                }
            }
            .getOrNull()

    private fun isDebuggable(context: Context): Boolean =
        context.applicationInfo.flags and
                android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0

    /**
     * Отпечатки SHA-256 сертификатов подписи установленного APK.
     *
     * До API 28 доступен только `signatures`, на 28+ — `signingInfo`
     * (он учитывает ротацию ключа). Оба пути считают хеш от тех же
     * DER-байтов сертификата, что и сборка, поэтому отпечатки
     * сравнимы.
     */
    private fun signatureDigests(context: Context): List<String> = runCatching {

        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            context.packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION")
            context.packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        }

        val signatures: List<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.signingInfo?.apkContentsSigners?.toList().orEmpty()
        } else {
            @Suppress("DEPRECATION")
            packageInfo.signatures?.toList().orEmpty()
        }

        signatures.mapNotNull { signature -> digest(signature.toByteArray()) }
    }.getOrDefault(emptyList())

    private fun digest(encoded: ByteArray): String? = runCatching {
        MessageDigest.getInstance("SHA-256")
            .digest(encoded)
            .joinToString("") { byte -> "%02x".format(byte) }
    }.getOrNull()
}
