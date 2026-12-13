package org.backend.model;

import java.util.Optional;

/**
 * Публичный ID опроса: 6 цифр, первый опрос — 111111, дальше последовательно.
 *
 * Значение хранится в {@code surveys.survey_templates.public_id} (integer,
 * UNIQUE, NOT NULL, default nextval), выдаётся последовательностью
 * {@code surveys.survey_public_id_seq} и не меняется. Публичный — потому что
 * его диктуют голосом и переписывают вручную: код короче UUID и не содержит
 * букв, которые можно спутать.
 *
 * Закрытый опрос по ID находится **только точным совпадением** 6-значного
 * числа: поиск по подстроке («111») выдавал бы чужие закрытые опросы
 * перебором, поэтому такой запрос ID-запросом не считается вовсе.
 *
 * После 999999 нумерация продолжается 7 знаками (1000000, 1000001…):
 * integer вмещает до 2147483647, практически это недостижимо (счёт идёт на
 * сотни тысяч опросов). Поэтому точный ID-запрос принимает 6 или 7 цифр.
 */
public final class PublicSurveyId {

    /** Первый публичный ID: последовательность в БД начинается с него. */
    public static final int FIRST = 111111;

    /** Сколько знаков у «нормального» ID — столько показывает интерфейс. */
    public static final int DIGITS = 6;

    /** После 999999 нумерация продолжается семизначными ID. */
    public static final int MAX_DIGITS = 7;

    private PublicSurveyId() {
    }

    /**
     * Точный ID-запрос: только цифры, 6 или 7 знаков.
     *
     * @return значение для {@code public_id = ?} либо {@link Optional#empty()},
     *         если строка не является точным ID (в том числе «111» или «Иванов»)
     */
    public static Optional<Integer> parseExactQuery(String query) {
        if (query == null) {
            return Optional.empty();
        }

        String trimmed = query.trim();

        if (trimmed.length() < DIGITS || trimmed.length() > MAX_DIGITS) {
            return Optional.empty();
        }

        for (int i = 0; i < trimmed.length(); i++) {
            if (!Character.isDigit(trimmed.charAt(i))) {
                return Optional.empty();
            }
        }

        try {
            return Optional.of(Integer.parseInt(trimmed));
        } catch (NumberFormatException e) {
            // 7 знаков всегда влезают в int; сюда попадает только переполнение
            // (например, 99999999 — 8 знаков отсечены выше).
            return Optional.empty();
        }
    }

    /** Строковое представление для карточки: {@code 111111}, у 7-значных — как есть. */
    public static String format(int publicId) {
        String value = Integer.toString(publicId);
        return value.length() >= DIGITS ? value : "0".repeat(DIGITS - value.length()) + value;
    }
}
