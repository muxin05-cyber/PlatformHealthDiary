package org.backend.util;

import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * Разбор дат из query-параметров ({@code YYYY-MM-DD}) с текстами ошибок API.
 *
 * Раньше в контроллерах было две почти одинаковые копии {@code parseDate} с
 * разными текстами и разным поведением на пустом значении. Тексты — часть
 * контракта клиента, поэтому они сохранены дословно, а не «приведены к
 * одному»: панель опросов и статистика показывают пользователю то, что
 * прислал сервер, и менять эти фразы в рамках рефакторинга нельзя.
 *
 * <ul>
 *   <li>{@link #parseOptional} — {@code GET /api/surveys}: пустая строка и
 *       отсутствие параметра — норма ({@code null}, дальше подставляется
 *       «сегодня»); битая дата — 400 «Некорректная дата from: …».</li>
 *   <li>{@link #parseRequired} — {@code GET /api/statistics/days}: параметр
 *       обязателен, пустая строка — такой же 400, как битая
 *       («Дата должна быть в формате YYYY-MM-DD: from»).</li>
 * </ul>
 */
public final class DateParams {

    private DateParams() {
    }

    /**
     * Необязательная дата: {@code null} и пустая строка дают {@code null}.
     *
     * @param raw   значение параметра как пришло
     * @param field имя параметра для текста ошибки ({@code from} / {@code to})
     * @throws ApiException 400 «Некорректная дата {field}: ожидается YYYY-MM-DD»
     */
    public static LocalDate parseOptional(String raw, String field) {

        if (raw == null || raw.isBlank()) {
            return null;
        }

        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw ApiErrors.badRequest("Некорректная дата " + field + ": ожидается YYYY-MM-DD");
        }
    }

    /**
     * Обязательная дата: {@code null} и пустая строка — 400, как и мусор.
     *
     * @param value     значение параметра как пришло
     * @param parameter имя параметра для текста ошибки ({@code from} / {@code to})
     * @throws ApiException 400 «Дата должна быть в формате YYYY-MM-DD: {parameter}»
     */
    public static LocalDate parseRequired(String value, String parameter) {
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException | NullPointerException e) {
            throw ApiErrors.badRequest("Дата должна быть в формате YYYY-MM-DD: " + parameter);
        }
    }
}
