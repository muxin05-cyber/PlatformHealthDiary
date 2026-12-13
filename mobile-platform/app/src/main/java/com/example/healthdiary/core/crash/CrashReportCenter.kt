package com.example.healthdiary.core.crash

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.healthdiary.BuildConfig
import com.example.healthdiary.core.telemetry.Breadcrumbs
import com.example.healthdiary.core.telemetry.ErrorReporter
import kotlin.system.exitProcess

/**
 * Центр отчётов о сбое: перехват падения, файл отчёта и отправка.
 *
 * Зачем. Тестировщик и врач работают с APK на телефоне, без
 * компьютера: `adb logcat` и `run-as` им недоступны. Раскладка «упало →
 * приложение само сохранило отчёт → при следующем запуске предложило
 * отправить его в мессенджер» убирает компьютер из процесса целиком.
 *
 * Три точки входа (все — через этот объект):
 *  1. [install] в `HealthDiaryApp.onCreate` — ставит
 *     `Thread.setDefaultUncaughtExceptionHandler`;
 *  2. [pendingReport] / [postpone] / [markSent] — окно «Приложение
 *     закрылось в прошлый раз» на Главной;
 *  3. [manualReport] / [logReport] + [share] — пункты «Отчёт об ошибке»
 *     и «Отправить лог» в «Настройки → О приложении».
 *
 * Приватность. Отчёт содержит только технические сведения (см.
 * [CrashReport]). Ни аккаунта, ни почты, ни ответов, ни имени в него
 * не попадает by design; текст ошибки и события журнала действий
 * дополнительно чистятся [CrashReport.sanitize]. Отправка в мессенджер —
 * обычный `ACTION_SEND` с текстом: пользователь сам выбирает
 * получателя в системном «Поделиться». В тестовой сборке тот же отчёт
 * может уйти на сервер автоматически (см. `core/telemetry/ErrorReporter`)
 * — только по включённому переключателю и без персональных данных.
 */
object CrashReportCenter {

    /** Заголовок письма/сообщения в share intent. */
    private const val SHARE_SUBJECT = "HealthDiary — отчёт о сбое"

    /** Подпись системного окна выбора приложения. */
    private const val SHARE_CHOOSER_TITLE = "Отправить отчёт"

    private var store: CrashReportStore? = null

    private var prompt: CrashReportPrompt? = null

    private var environment: CrashEnvironment? = null

    /**
     * Ставит перехватчик необработанных исключений.
     *
     * Вызывается из `Application.onCreate` ровно один раз; повторный
     * вызов ничего не меняет (обработчик не должен «оборачиваться»
     * сам в себя).
     *
     * Падение не глотается: после записи файла управление переходит
     * прежнему обработчику, поэтому приложение падает и закрывается
     * как обычно — «Android обнаружил проблему», — а не зависает на
     * чёрном экране. Если прежнего обработчика нет (теоретический
     * случай), процесс завершается так же, как это делает система.
     */
    fun install(application: Application) {

        if (store != null) return

        val crashStore = CrashReportStore.inFilesDir(application.filesDir)
        val reportEnvironment = environment()
        val appContext = application.applicationContext

        store = crashStore
        prompt = CrashReportPrompt(crashStore)
        environment = reportEnvironment

        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, error ->

            /*
             * Всё под runCatching: ошибка записи (нет места, отозван
             * доступ) не должна превращать одно падение в другое.
             */
            runCatching {
                val details = CrashReport.detailsOf(
                    error = error,
                    threadName = thread.name,
                    occurredAtMillis = System.currentTimeMillis()
                ).copy(
                    /*
                     * Что пациент делал перед падением. Снимок берётся
                     * из памяти сразу: после записи файла процесс
                     * завершится, и события будут недоступны.
                     */
                    breadcrumbs = Breadcrumbs.snapshot(
                        CrashReport.MAX_BREADCRUMBS
                    )
                )

                val reportText = CrashReport.format(details, reportEnvironment)

                crashStore.write(reportText)
                /* v286: копия в «Загрузки» телефона. Если приложение падает на
                   старте, окно «отправить отчёт» показать некому — а файл в
                   Загрузках видно через «Файлы» без компьютера. */
                writeToDownloads(appContext, reportText)

                /*
                 * Автоматическая отправка (только тестовая сборка и
                 * включённый переключатель): отчёт кладётся в приватную
                 * очередь, и делается одна попытка отправки. Не
                 * ушлётся — очередь дошлёт при следующем запуске.
                 */
                ErrorReporter.captureCrash(details)
            }

            if (previousHandler != null) {
                previousHandler.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                exitProcess(10)
            }
        }
    }

    /**
     * Отчёт о прошлом падении, если его ещё не показывали в этом
     * запуске. `null` — показывать нечего.
     */
    fun pendingReport(): String? = prompt?.pendingReport()

    /** «Не сейчас»: файл остаётся до следующего запуска. */
    fun postpone() {
        prompt?.postpone()
    }

    /**
     * «Отправить отчёт»: файл удаляется — это и есть отметка
     * «отправлен».
     */
    fun markSent() {
        prompt?.reportSent()
    }

    /**
     * Текст для ручного отчёта из настроек.
     *
     * Если в папке лежит последнее падение — отдаём его (в нём уже есть
     * версия, устройство и стек). Если падений не было — краткие
     * сведения о сборке, чтобы тестировщик всё равно мог прислать
     * «что за APK и какой телефон».
     */
    fun manualReport(): String {

        val stored = store?.read()

        if (stored != null) return stored

        return CrashReport.formatBuildInfo(
            environment = environment ?: environment(),
            collectedAtMillis = System.currentTimeMillis(),
            breadcrumbs = Breadcrumbs.snapshot(CrashReport.MAX_BREADCRUMBS)
        )
    }

    /**
     * Только журнал действий — для кнопки «Отправить лог» в настройках.
     *
     * Падение в текст не включается: у него есть отдельная кнопка, а
     * здесь нужен именно след действий («открыл Главную → начал
     * опрос → …»). Хвост последнего падения остаётся в
     * `filesDir/crash/last_crash.txt` и в отчёте об ошибке.
     */
    fun logReport(): String = CrashReport.formatLog(
        environment = environment ?: environment(),
        collectedAtMillis = System.currentTimeMillis(),
        breadcrumbs = Breadcrumbs.snapshot(CrashReport.MAX_BREADCRUMBS)
    )

    /**
     * Текст последнего падения, если он ещё лежит на устройстве.
     *
     * Нужен кнопке «Отправить лог»: к журналу действий полезно
     * приложить хвост последнего падения, но удалять файл она не
     * должна — это делает окно на Главной после отправки.
     */
    fun lastCrashReport(): String? = store?.read()

    /**
     * Открывает системное окно «Поделиться» с текстом отчёта.
     *
     * Именно текст, а не файл: так отчёт можно переслать в любой
     * мессенджер одной кнопкой, без файлового менеджера и без
     * разрешений на чтение из чужого приложения. Вложение-файл
     * потребовало бы `FileProvider` и отдельного `content://`-URI, а
     * текст читается везде, включая SMS и почту на старых прошивках.
     *
     * @return `true`, если окно выбора открылось
     */
    fun share(context: Context, text: String): Boolean {

        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, SHARE_SUBJECT)
            putExtra(Intent.EXTRA_TEXT, text)
        }

        val chooser = Intent.createChooser(send, SHARE_CHOOSER_TITLE)

        /*
         * Контекст из Compose — обычно Activity. Если он окажется
         * обёрткой приложения (так бывает из не-Activity-контекста),
         * системный запуск потребует флаг NEW_TASK: без него
         * startActivity бросает исключение, а отчёт отправлять некуда.
         */
        if (context !is Activity) {
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    /**
     * Копия отчёта в общедоступные «Загрузки» (v286).
     *
     * Зачем: если приложение падает ещё до первого экрана, окно «Отправить
     * отчёт» показать некому. Файл в Загрузках тестировщик открывает через
     * «Файлы» на телефоне и присылает текст — компьютер не нужен.
     *
     * Реализация — MediaStore (Android 10+), без разрешений: `insert` в
     * `Downloads` доступен приложению, файл остаётся после падения. На
     * Android 7–9 (minSdk 24) публичная запись требует
     * WRITE_EXTERNAL_STORAGE, которого у приложения нет, поэтому там
     * ограничиваемся приватным файлом и окном отчёта.
     */
    private fun writeToDownloads(context: Context, text: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val values = android.content.ContentValues().apply {
                put(
                    android.provider.MediaStore.Downloads.DISPLAY_NAME,
                    "healthdiary-crash-${System.currentTimeMillis()}.txt"
                )
                put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(
                    android.provider.MediaStore.Downloads.RELATIVE_PATH,
                    android.os.Environment.DIRECTORY_DOWNLOADS
                )
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                values
            ) ?: return@runCatching
            resolver.openOutputStream(uri)?.use { stream ->
                stream.write(text.toByteArray(Charsets.UTF_8))
            }
        }
    }

    /**
     * Сведения о сборке и телефоне.
     *
     * Пустые `MANUFACTURER`/`MODEL` (бывает у самосборных прошивок)
     * заменяются на «unknown»: строка отчёта не должна выглядеть
     * обрезанной.
     */
    private fun environment(): CrashEnvironment = CrashEnvironment(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        manufacturer = Build.MANUFACTURER.orUnknown(),
        model = Build.MODEL.orUnknown(),
        androidRelease = Build.VERSION.RELEASE?.ifBlank { "unknown" } ?: "unknown",
        sdkInt = Build.VERSION.SDK_INT
    )

    private fun String?.orUnknown(): String =
        this?.trim()?.ifBlank { null } ?: "unknown"
}
