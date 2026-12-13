import java.security.KeyStore
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/*
 * Адрес API для debug-сборки. По умолчанию — эмулятор (10.0.2.2).
 * Для реального телефона в той же Wi-Fi сети:
 *   .\gradlew.bat :app:assembleDebug --no-watch-fs -PapiBaseUrl=http://192.168.x.x:8080/
 * Release-адрес этим свойством не меняется: для него есть отдельный
 * параметр -PreleaseApiBaseUrl (см. ниже).
 */
val debugApiBaseUrl = (project.findProperty("apiBaseUrl") as String?)
    ?: "http://10.0.2.2:8080/"

/*
 * Адрес API для release-сборки. По умолчанию — боевой домен
 * https://survey-hub.ru/ (тот же, что обслуживает веб-конструктор).
 * Другой домен задаётся сборкой:
 *   .\gradlew.bat :app:assembleRelease -PreleaseApiBaseUrl=https://api.example.org/
 * Release рассчитан на HTTPS: для боевых доменов cleartext в
 * res/xml/network_security_config.xml запрещён (исключения — только
 * 10.0.2.2/localhost/127.0.0.1 для локальной отладки), поэтому http://
 * боевого адреса приведёт к сетевой ошибке на устройстве.
 */
val releaseApiBaseUrl = (project.findProperty("releaseApiBaseUrl") as String?)
    ?: "https://survey-hub.ru/"

/*
 * Отметка тестовой сборки (v254).
 *
 * Флаг попадает в BuildConfig.TEST_BUILD. Когда он включён, приложение
 * само подписывает себя «Тестовая сборка · vX»: маленький чип на экране
 * приветствия и строка в «О приложении». Так тестировщик, врач и автор
 * не путают APK из переписки с магазинной сборкой, и по скриншоту
 * сразу видно версию.
 *
 * По умолчанию включено и в debug, и в release: APK, который отдают на
 * проверку, обязан быть помечен. Для «чистой» сборки флаг снимается:
 *   .\gradlew.bat :app:assembleRelease -PtestBuild=false
 *
 * В пометке нет ни аккаунта, ни устройства — только слова и номер
 * версии из `versionName`.
 */
val testBuildFlag: Boolean =
    when ((project.findProperty("testBuild") as String?)?.trim()?.lowercase()) {
        null, "" -> true
        "true", "1", "yes", "y" -> true
        "false", "0", "no", "n" -> false
        else -> {
            logger.warn(
                "health-diary: -PtestBuild=${project.findProperty("testBuild")} " +
                        "не распознан, используется true"
            )
            true
        }
    }

/*
 * Подпись release-сборки (v238).
 *
 * Раньше в репозитории не было `signingConfig`, и `assembleRelease`
 * давал **unsigned** APK: такой файл нельзя установить, а если
 * ставить debug-APK (подписанный отладочным ключом и с флагом
 * `debuggable`), Play Protect предупреждает «приложение может быть
 * небезопасным».
 *
 * Реквизиты ключа лежат ВНЕ git и читаются в таком порядке:
 *   1. `mobile-platform/keystore.properties` (правило в `.gitignore`);
 *   2. переменные окружения — для CI:
 *      HD_KEYSTORE_FILE, HD_KEYSTORE_PASSWORD, HD_KEY_ALIAS,
 *      HD_KEY_PASSWORD.
 *
 * Если ни файла, ни переменных нет, сборка не ломается: конфигурация
 * подписи просто не создаётся, и `assembleRelease` по-прежнему
 * выпускает `app-release-unsigned.apk`.
 */
val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun signingValue(name: String, envName: String): String? =
    keystoreProps.getProperty(name)?.takeIf { it.isNotBlank() }
        ?: System.getenv(envName)?.takeIf { it.isNotBlank() }

val releaseKeystoreFile = signingValue("storeFile", "HD_KEYSTORE_FILE")
val releaseKeystorePassword = signingValue("storePassword", "HD_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "HD_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "HD_KEY_PASSWORD")
    ?: releaseKeystorePassword

/** Подпись подключается только если ключ действительно существует. */
val hasReleaseKeystore = releaseKeystoreFile != null &&
        releaseKeystorePassword != null &&
        releaseKeyAlias != null &&
        file(releaseKeystoreFile).exists()

/**
 * Отпечаток сертификата release-подписи (SHA-256, hex).
 *
 * Вычисляется из того же ключа, которым подписывается APK, поэтому
 * разойтись с фактической подписью не может. На устройстве
 * `AppIntegrity` сравнивает с ним сертификат установленного APK:
 * перепакованный и подписанный другим ключом APK (типичный способ
 * внедрить изменения в приложение) получает вместо приложения
 * требование вводить код при каждом возврате.
 *
 * Пустая строка — ключа нет (unsigned-сборка) либо его не удалось
 * прочитать: тогда проверка подписи выключена, а сборка не падает.
 */
fun readSigningCertSha256(path: String, password: String, alias: String): String {

    val keystoreFile = file(path)
    if (!keystoreFile.exists()) return ""

    for (type in listOf("PKCS12", "JKS")) {

        val keyStore: KeyStore = runCatching {
            KeyStore.getInstance(type).also { store ->
                keystoreFile.inputStream().use { stream ->
                    store.load(stream, password.toCharArray())
                }
            }
        }.getOrNull() ?: continue

        val certificate = runCatching { keyStore.getCertificate(alias) }
            .getOrNull() ?: continue

        return MessageDigest.getInstance("SHA-256")
            .digest(certificate.encoded)
            .joinToString("") { byte -> "%02x".format(byte) }
    }

    return ""
}

val releaseCertSha256: String = runCatching {
    if (!hasReleaseKeystore) {
        ""
    } else {
        readSigningCertSha256(
            path = releaseKeystoreFile!!,
            password = releaseKeystorePassword!!,
            alias = releaseKeyAlias!!
        )
    }
}.getOrDefault("")

if (hasReleaseKeystore && releaseCertSha256.isBlank()) {
    logger.warn(
        "health-diary: отпечаток сертификата подписи не вычислен — " +
                "проверка подписи в release работать не будет"
    )
}


android {
    namespace = "com.example.healthdiary"

    /*
     * compileSdk = 36 (Android 16). Блоки compileSdk { version = release(37)
     * { minorApiLevel = ... } } появились в AGP 9.2, а проект собран на 9.1.
     * targetSdk остаётся 36, minSdk 24 — поведение приложения не меняется.
     */
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.healthdiary"
        minSdk = 24
        targetSdk = 36
        versionCode = 41
        versionName = "1.40"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        /*
         * Адрес API задаётся сборкой: в release только HTTPS,
         * в debug — локальный сервер разработчика.
         */
        buildConfigField(
            "String",
            "API_BASE_URL",
            "\"$releaseApiBaseUrl\""
        )

        /*
         * Отпечаток сертификата release-подписи: проверяется на
         * устройстве (AppIntegrity). Пустая строка — ключа при сборке
         * не было, проверка выключена.
         */
        buildConfigField(
            "String",
            "EXPECTED_SIGNING_CERT_SHA256",
            "\"$releaseCertSha256\""
        )

        /*
         * Отметка тестовой сборки: see `testBuildFlag` выше. Поле есть
         * в обоих типах сборки, чтобы один и тот же код интерфейса
         * (`TestBuildBadge`) не требовал условий по типу сборки.
         */
        buildConfigField(
            "boolean",
            "TEST_BUILD",
            "$testBuildFlag"
        )
    }

    signingConfigs {
        /*
         * v238: конфигурация создаётся только при наличии ключа, иначе
         * `assembleRelease` упал бы с «Keystore file not set».
         *
         * Схемы подписи включены явно:
         *  • v1 (JAR) — Android 6 и ниже плюс старые установщики;
         *  • v2 (APK Signature Scheme v2) — Android 7+;
         *  • v3 (key rotation) — Android 9+; нужен, чтобы позже можно
         *    было сменить ключ, не потеряв обновления.
         *
         * `apksigner verify` на таком APK пишет «v1 scheme: true,
         * v2 scheme: true, v3 scheme: true».
         */
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = file(releaseKeystoreFile!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField(
                "String",
                "API_BASE_URL",
                "\"$debugApiBaseUrl\""
            )
        }
        release {
            /*
             * Перекрывает значение из defaultConfig тем же параметром
             * -PreleaseApiBaseUrl; вынесено явно, чтобы адрес release было
             * видно там же, где остальные настройки боевой сборки.
             */
            buildConfigField(
                "String",
                "API_BASE_URL",
                "\"$releaseApiBaseUrl\""
            )
            /*
             * v238: release-сборка не отлаживаемая. Флаг из AGP выключен
             * и так, но теперь он зафиксирован явно: `debuggable=true` в
             * манифесте — одна из причин предупреждения Play Protect
             * «приложение может быть небезопасным», и случайная правка
             * DSL не должна его включить.
             */
            isDebuggable = false
            // Отладочные компоненты (`compose ui-test-manifest`, tooling)
            // подключены через `debugImplementation` и в release не попадают.
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
            /*
             * R8: минификация и shrink ресурсов (v254).
             *
             * Почему не `optimization { enable = true }`. В AGP 9.1 этот
             * блок включает экспериментальный «постепенный» R8 и без
             * `android.r8.gradual.support=true` падает на конфигурации:
             *   Cannot use optimization.enable=true without setting
             *   android.r8.gradual.support flag.
             * Рабочий, документированный путь в AGP 9 — привычные
             * `isMinifyEnabled`/`isShrinkResources` плюс `proguardFiles`.
             * Проверено сборкой: R8 выполняется, mapping.txt пишется.
             *
             * Правила собираются из двух источников:
             *  1) `proguard-android-optimize.txt` — стандартный набор AGP
             *     (нативные методы, View-сеттеры, Parcelable, @Keep,
             *     `-allowaccessmodification`): без него R8 работает
             *     «голым» и часть AndroidX-контрактов может поехать;
             *  2) `src/main/keepRules/rules.keep` — правила проекта
             *     (Gson/DTO, Retrofit, JSON-кодеки кэшей, enum, BuildConfig).
             *
             * Файл лежит в каталоге `keepRules` по соглашению AGP 9 —
             * остальные файлы оттуда AGP подключает сам, а этот ещё и
             * указан явно, чтобы release не зависел от версии AGP.
             */
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                file("src/main/keepRules/rules.keep")
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    // Retrofit
    implementation("com.squareup.retrofit2:retrofit:2.9.0")
    implementation("com.squareup.retrofit2:converter-gson:2.9.0")

    // Gson
    implementation("com.google.code.gson:gson:2.10.1")

    // OkHttp (логирование запросов)
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    // WorkManager: фоновая отправка очереди ответов (переживает смерть процесса)
    implementation(libs.androidx.work.runtime.ktx)
}
