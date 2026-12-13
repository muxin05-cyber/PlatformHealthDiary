package org.backend.security;

import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Blind index имени и фамилии пациента (§2.6 плана рефакторинга).
 *
 * В базе имя и фамилия лежат шифротекстом ({@link CryptoService}, AES-256-GCM),
 * поэтому SQL не может ни сравнить, ни найти их: поиск врача расшифровывал
 * всех пациентов и фильтровал строки в памяти. Хэш решает именно эту задачу:
 * {@code users.users.name_hash} / {@code surname_hash} — HMAC-SHA256 от
 * <b>нормализованного</b> значения, и точное совпадение ищется индексом.
 *
 * <p><b>Ключ не новый.</b> Хэш считается тем же стабильным ключом
 * {@code app.crypto.email-hash-key} и тем же механизмом, что
 * {@code users.accounts.email_hash} (вход по почте, миграция 18). Отдельный
 * ключ заводить нельзя: ротация {@code APP_CRYPTO_KEY} тогда меняла бы
 * хэши имён, и поиск ломался бы у всех существующих пациентов — ровно та
 * причина, по которой email_hash вынесен на отдельный ключ. Практическое
 * следствие одного механизма: хэш запроса можно один раз сравнить и с
 * {@code name_hash}, и с {@code surname_hash}, и с {@code email_hash} —
 * в SQL он подставляется одним и тем же параметром.
 *
 * <p><b>Нормализация</b> — trim, lower и схлопывание внутренних пробелов
 * («  Анна   Мария » → «анна мария»), поэтому регистр и лишние пробелы в
 * запросе не мешают. Нормализация обязана быть одинаковой при записи и при
 * поиске: иначе строка, найденная по хэшу, не найдётся после сохранения.
 *
 * <p><b>Ограничение (документировано):</b> HMAC не сохраняет префиксы и
 * подстроки, поэтому поиск по хэшу — только точный по целому имени или
 * целой фамилии. «Анн» больше не находит «Анна», если индекс заполнен.
 * Пока индекс не заполнен (backfill не выполнен), {@code ClinicianService}
 * работает по-старому — перебором расшифрованных строк.
 */
@Component
public class NameHasher {

    /**
     * Любая последовательность пробельных символов (пробел, табуляция,
     * перевод строки) — в один пробел. Typographic spaces (NBSP) тоже
     * считаются пробельными, если JVM классифицирует их как whitespace.
     */
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private final CryptoService crypto;

    public NameHasher(CryptoService crypto) {
        this.crypto = crypto;
    }

    /**
     * Значение для хэша: trim, схлопнутые пробелы, нижний регистр.
     * {@code null} — пустая строка: «нет значения», а не строка «null».
     */
    public static String normalize(String value) {
        if (value == null) {
            return "";
        }

        return WHITESPACE.matcher(value.strip()).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    /**
     * Хэш нормализованного значения либо {@code null}, если нормализованная
     * строка пуста. Пустая строка фамилии — не значение, и в индексе ей
     * нечего делать: {@code NULL} означает «искать нечего» и отличим от
     * «хэш ещё не посчитан» только вместе со значением колонки.
     */
    public String hashOrNull(String value) {
        String normalized = normalize(value);

        return normalized.isEmpty() ? null : crypto.emailHash(normalized);
    }
}
