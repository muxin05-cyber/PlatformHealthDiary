package org.backend.service;

import org.backend.repository.SurveyUsageRepository.AnswerRow;
import org.backend.security.CryptoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Значение ответа опроса в удобном для аналитики виде.
 *
 * <h2>Почему отдельный класс</h2>
 *
 * Читать {@code surveys.answers} нужно двум сервисам: аналитике
 * использования ({@link SurveyUsageAnalyticsService}) и динамике ответов по
 * вопросу ({@link SurveyUsageDynamicsService}). Значение пишется в одну из
 * трёх колонок (число, дата, зашифрованный текст), а типы вопросов в реестре
 * называются по-разному — копия этого разбора во втором сервисе разошлась бы
 * с первой при первой же правке. Поэтому разбор вынесен сюда, а оба сервиса
 * зовут одни и те же функции.
 *
 * <h2>Шифрование</h2>
 *
 * {@code value_text} пишется через {@link CryptoService} (AES-GCM), поэтому
 * значения расшифровываются здесь. Строки, которые не похожи на шифротекст
 * (старые/ручные данные, тестовые вставки), принимаются как есть. Значение,
 * которое похоже на шифротекст, но не расшифровывается (нет ключа после
 * ротации), считается отсутствующим: показывать в распределении сам
 * шифротекст бессмысленно.
 *
 * <p>Класс без состояния и без Spring — покрыт обычными unit-тестами.
 */
public final class SurveyAnswerValues {

    private static final Logger log = LoggerFactory.getLogger(SurveyAnswerValues.class);

    /** Типы с распределением по вариантам (синонимы реестра включены). */
    public static final Set<String> DISTRIBUTION_TYPES = Set.of(
            "choice", "single_choice", "single", "multiple_choice", "multiple",
            "yes_no", "likert"
    );

    /** Множественный выбор: значение — варианты через точку с запятой. */
    public static final Set<String> MULTIPLE_TYPES = Set.of("multiple_choice", "multiple");

    /** Числовые типы: среднее по дням и по вопросу. */
    public static final Set<String> NUMERIC_TYPES = Set.of("scale", "number");

    /** Подписи для «Да/Нет» без вариантов в БД — как в рантайме пациента. */
    public static final List<String> YES_NO_LABELS = List.of("Да", "Нет");

    /** Ответ, сохранённый ключом, которого больше нет: считаем пустым. */
    private static final Pattern CIPHERTEXT_SHAPE =
            Pattern.compile("[0-9a-f]{16}:[A-Za-z0-9+/]+={0,2}:[A-Za-z0-9+/]+={0,2}");

    private SurveyAnswerValues() {
    }

    /**
     * Значение ответа строкой: число и дата берутся из своих колонок (они не
     * шифруются), текст — из {@code value_text} с расшифровкой.
     *
     * @param row    строка ответа из {@code SurveyUsageRepository}
     * @param crypto ключ приложения; {@code null} — текст не расшифровывается
     * @return значение; пустая строка — ответа нет или он нечитаем
     */
    public static String value(AnswerRow row, CryptoService crypto) {

        if (row == null) {
            return "";
        }

        if (row.valueNumber() != null) {
            return formatNumber(row.valueNumber());
        }

        if (row.valueDate() != null) {
            return row.valueDate().toString();
        }

        String text = plainText(row.valueText(), crypto);

        return text == null ? "" : text.trim();
    }

    /**
     * Открытое значение {@code value_text}.
     *
     * Формат шифротекста проверяется до вызова decrypt: у открытых значений
     * {@code CryptoService.decrypt} вернул бы {@code null} и записал WARN на
     * каждую строку. Нечитаемый шифротекст даёт {@code null} — «ответа нет».
     */
    static String plainText(String stored, CryptoService crypto) {

        if (stored == null) {
            return null;
        }

        if (crypto == null || !CIPHERTEXT_SHAPE.matcher(stored).matches()) {
            return stored;
        }

        String plain = crypto.decrypt(stored);

        if (plain == null) {
            log.warn("Ответ не расшифрован (нет подходящего ключа) — не учитывается в аналитике");
        }

        return plain;
    }

    /** Число из значения; {@code null} — значение не число. */
    public static Double parseNumber(String value) {

        if (value == null) {
            return null;
        }

        String normalized = value.trim().replace(',', '.');

        if (normalized.isEmpty()) {
            return null;
        }

        try {
            return Double.valueOf(normalized);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Варианты множественного выбора: значение через точку с запятой. */
    public static List<String> splitMultiple(String value) {

        List<String> chosen = new ArrayList<>();

        if (value == null) {
            return chosen;
        }

        for (String part : value.split(";")) {

            String label = part.trim();

            if (!label.isEmpty()) {
                chosen.add(label);
            }
        }

        return chosen;
    }

    /** 7.0 → «7», 7.5 → «7,5»: ответ сравним с подписью варианта как есть. */
    public static String formatNumber(double value) {

        if (value == Math.rint(value)) {
            return Long.toString((long) value);
        }

        return String.format(Locale.ROOT, "%.2f", value).replace('.', ',');
    }

    /** Тип вопроса из реестра в нижнем регистре; {@code null} — пустая строка. */
    public static String normalizeType(String type) {
        return type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
    }
}
