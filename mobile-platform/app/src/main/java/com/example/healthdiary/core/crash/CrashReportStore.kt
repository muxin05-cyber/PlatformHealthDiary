package com.example.healthdiary.core.crash

import java.io.File

/**
 * Файл с последним отчётом о сбое в приватной папке приложения.
 *
 * Путь: `filesDir/crash/last_crash.txt`. Отдельная папка, а не корень
 * `files/`, потому что теперь там лежит не «дамп на всякий случай», а
 * готовый к отправке отчёт: его видно в «Диспетчере файлов» через
 * `run-as`, и он не мешает остальным файлам приложения.
 *
 * Класс намеренно ничего не знает про Android, кроме пути: так его
 * поведение (запись, чтение, удаление) проверяется обычным JUnit-тестом
 * на временной папке, без эмулятора.
 *
 * Все операции «мягкие»: запись в обработчике падения не должна сама
 * бросить исключение и замаскировать исходную причину. Ошибки ввода-
 * вывода возвращаются как `false`/`null`.
 *
 * @param directory папка, в которой лежит файл (`filesDir/crash`)
 */
class CrashReportStore(private val directory: File) {

    /** Файл отчёта: `crash/last_crash.txt`. */
    val file: File
        get() = File(directory, REPORT_FILE_NAME)

    /**
     * Есть ли готовый отчёт.
     *
     * Пустой файл отчётом не считается: нулевая длина означает, что
     * запись прервалась (память кончилась, процесс убили), и
     * показывать «Приложение закрылось» с пустым текстом нельзя.
     */
    fun hasReport(): Boolean = runCatching {
        file.isFile && file.length() > 0L
    }.getOrDefault(false)

    /**
     * Записывает отчёт, создавая папку при необходимости.
     *
     * @return `true`, если файл записан
     */
    fun write(report: String): Boolean = runCatching {

        if (!directory.isDirectory) {
            directory.mkdirs()
        }

        file.writeText(report)

        true
    }.getOrDefault(false)

    /**
     * Читает отчёт или `null`, если файла нет либо он пуст.
     *
     * Файл намеренно **не** удаляется: «Не сейчас» в диалоге оставляет
     * его до следующего запуска, а ручной отчёт из настроек читает тот
     * же файл повторно.
     */
    fun read(): String? = runCatching {

        if (!file.isFile) {
            null
        } else {
            file.readText().takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    /**
     * Удаляет отчёт.
     *
     * Удаление — единственная отметка «отчёт отправлен»: отдельного
     * флага в настройках нет, чтобы состояние не могло разойтись с
     * самим файлом.
     *
     * @return `true`, если файла больше нет
     */
    fun delete(): Boolean = runCatching {
        !file.exists() || file.delete()
    }.getOrDefault(false)

    companion object {

        /** Папка отчётов внутри `filesDir`. */
        const val DIRECTORY_NAME = "crash"

        /** Имя файла с последним отчётом. */
        const val REPORT_FILE_NAME = "last_crash.txt"

        /** Хранилище в приватной папке приложения: `filesDir/crash`. */
        fun inFilesDir(filesDir: File): CrashReportStore =
            CrashReportStore(File(filesDir, DIRECTORY_NAME))
    }
}
