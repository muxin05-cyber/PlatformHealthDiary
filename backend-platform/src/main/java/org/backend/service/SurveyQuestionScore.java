package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Балл одного вопроса и его максимум по настройкам конструктора.
 *
 * <h2>Почему из definition, а не из таблиц баллов</h2>
 *
 * <p>В схеме БД есть {@code surveys.survey_question_scoring},
 * {@code survey_option_scores}, {@code survey_score_scales/cutoffs} и
 * {@code survey_instance_score_values}, но приложение их не заполняет:
 * {@link SurveyProjectionWriter} прямо пишет, что проекция баллов ещё не
 * сделана, а серверного расчёта баллов (аналога {@code ScoreService}) в
 * проекте нет вовсе. Единственный источник, в котором баллы реально
 * заполнены, — {@code surveys.survey_template_versions.definition}, блок
 * {@code questions[]}: {@code optionWeights}, {@code optionReverse},
 * {@code scoreWeight}, {@code scaleMin/scaleMax}, {@code likertMin/Max},
 * {@code numberMin/Max}, {@code reverseScore}. Именно по ним считает
 * конструктор ({@code js/scoring-engine.js}), поэтому адаптивный режим
 * повторяет ту же арифметику, а не вводит второй, ни с чем не сверенный
 * расчёт.
 *
 * <h2>Что считается «баллом вопроса»</h2>
 *
 * <p>Тип вопроса определяет способ:
 * <ul>
 *   <li>{@code single}, {@code yesno} — балл выбранного варианта
 *       ({@code optionWeights[index]}), максимум — наибольший вес варианта;</li>
 *   <li>{@code multiple} — сумма баллов отмеченных вариантов (клиент склеивает
 *       их через {@code "; "}), максимум — сумма положительных весов: столько
 *       можно набрать, отметив всё;</li>
 *   <li>{@code scale}, {@code likert} — числовой ответ, максимум — верхняя
 *       граница шкалы ({@code scaleMax}, по умолчанию 10; {@code likertMax},
 *       по умолчанию 5);</li>
 *   <li>{@code number} — числовой ответ, максимум — {@code numberMax}; без
 *       заданного максимума вопрос не оценивается;</li>
 *   <li>{@code text}, {@code date}, {@code matrix}, {@code ranking} и всё
 *       остальное — вопросам этого типа балл не назначается, они никогда не
 *       попадают в короткое прохождение.</li>
 * </ul>
 *
 * <p>Обратное кодирование повторяет движок конструктора: {@code optionReverse[i]}
 * — «мин+макс−балл» внутри вариантов вопроса, {@code reverseScore} — то же для
 * шкалы.
 *
 * <p>Пробел (нет ответа), нечисловой ответ, вес варианта не задан, все веса
 * нулевые, ответ вне диапазона шкалы — «балла нет»: такой вопрос не считается
 * слабым и в короткое прохождение не попадает. Это осознанно консервативно:
 * включать в опрос вопрос по неизвестному баллу значило бы угадывать за
 * методику.
 */
public final class SurveyQuestionScore {

    private static final int DEFAULT_SCALE_MAX = 10;
    private static final int DEFAULT_LIKERT_MAX = 5;

    private static final String MULTIPLE_SEPARATOR = ";";

    private SurveyQuestionScore() {
    }

    /**
     * Балл и максимум вопроса.
     *
     * @param value набранный балл (после обратного кодирования);
     * @param max   максимум, относительно которого считается «низкий» балл;
     *              всегда {@code > 0} (иначе балл не возвращается)
     */
    public record Score(double value, double max) {

        /**
         * Доля максимума, 0..1: 0 — самый низкий возможный балл (или ниже),
         * 1 — максимум. Отрицательные значения (шкала с отрицательным
         * минимумом) и выход за максимум ограничиваются диапазоном.
         */
        public double fraction() {

            if (!(max > 0)) {
                return 0;
            }

            double fraction = value / max;

            if (fraction < 0) {
                return 0;
            }

            return Math.min(fraction, 1);
        }
    }

    /**
     * Балл вопроса по ответу или {@link Optional#empty()}, если балла нет
     * (тип без оценивания, ответ не найден, настройки неполные).
     *
     * @param question   узел {@code definition.questions[i]}
     * @param answerText ответ как его сохраняет сервер ({@code surveys.answers}):
     *                   подпись варианта, число или склейка подписей через
     *                   {@code "; "} для множественного выбора
     */
    public static Optional<Score> of(JsonNode question, String answerText) {

        if (question == null || !question.isObject()) {
            return Optional.empty();
        }

        String answer = answerText == null ? "" : answerText.trim();

        if (answer.isEmpty()) {
            return Optional.empty();
        }

        String type = text(question, "type");

        if (type == null) {
            return Optional.empty();
        }

        return switch (type) {
            case "single", "yesno" -> optionScore(question, type, answer, false);
            case "multiple" -> optionScore(question, type, answer, true);
            case "scale", "likert", "number" -> numericScore(question, type, answer);
            default -> Optional.empty();
        };
    }

    /**
     * Балл по весам вариантов. Для {@code multiple} ответ — список подписей
     * через {@code "; "} (клиент склеивает выбранные варианты именно так).
     */
    private static Optional<Score> optionScore(
            JsonNode question,
            String type,
            String answer,
            boolean multiple
    ) {

        List<String> options = labels(question);

        // У «Да/Нет» вариантов в definition может не быть вовсе: сервер
        // подставляет их в проекцию сам (SurveyProjectionWriter), и ответ
        // приходит подписью. Считаем по тем же двум подписям.
        if (options.isEmpty() && "yesno".equals(type)) {
            options = List.of("Да", "Нет");
        }

        if (options.isEmpty()) {
            return Optional.empty();
        }

        List<Double> weights = numbers(question.path("optionWeights"));
        List<Boolean> reverse = booleans(question.path("optionReverse"));

        List<Double> effective = effectiveWeights(weights, reverse, options.size());

        if (effective.isEmpty()) {
            return Optional.empty();
        }

        List<String> selected = multiple ? splitMultiple(answer) : List.of(answer);

        if (selected.isEmpty()) {
            return Optional.empty();
        }

        double sum = 0;

        for (String choice : selected) {
            int index = indexOf(options, choice, "yesno".equals(type));

            if (index < 0 || index >= effective.size() || effective.get(index) == null) {
                return Optional.empty();
            }

            sum += effective.get(index);
        }

        double max = multiple
                ? effective.stream().filter(v -> v != null && v > 0).mapToDouble(Double::doubleValue).sum()
                : effective.stream().filter(v -> v != null).mapToDouble(Double::doubleValue).max().orElse(0);

        if (!(max > 0)) {
            return Optional.empty();
        }

        return Optional.of(new Score(sum, max));
    }

    /**
     * Эффективные веса вариантов: {@code optionReverse[i]} заменяет вес на
     * {@code min+max−вес} внутри вопроса (как в движке конструктора).
     * Список той же длины, что вариантов; {@code null} — вес не задан или
     * вариант без настроенного веса.
     */
    private static List<Double> effectiveWeights(
            List<Double> weights,
            List<Boolean> reverse,
            int optionCount
    ) {

        if (weights.isEmpty()) {
            return List.of();
        }

        List<Double> configured = new ArrayList<>();
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;

        for (Double weight : weights) {
            if (weight != null) {
                configured.add(weight);
                min = Math.min(min, weight);
                max = Math.max(max, weight);
            }
        }

        if (configured.isEmpty() || !(max > 0)) {
            return List.of();
        }

        List<Double> effective = new ArrayList<>(optionCount);

        for (int i = 0; i < optionCount; i++) {
            Double weight = i < weights.size() ? weights.get(i) : null;

            if (weight == null) {
                effective.add(null);
                continue;
            }

            boolean reversed = i < reverse.size() && Boolean.TRUE.equals(reverse.get(i));
            effective.add(reversed ? min + max - weight : weight);
        }

        return effective;
    }

    /**
     * Балл по числовому ответу: {@code scale}/{@code likert} — границы шкалы
     * (по умолчанию 0..10 и 1..5), {@code number} — только явные границы.
     * Без верхней границы балла нет: «долю максимума» посчитать не из чего.
     */
    private static Optional<Score> numericScore(JsonNode question, String type, String answer) {

        Double raw = parseNumber(answer);

        if (raw == null) {
            return Optional.empty();
        }

        Double minGiven;
        Double maxGiven;
        double fallbackMax;

        switch (type) {
            case "scale" -> {
                minGiven = number(question, "scaleMin");
                maxGiven = number(question, "scaleMax");
                fallbackMax = DEFAULT_SCALE_MAX;
            }
            case "likert" -> {
                minGiven = number(question, "likertMin");
                maxGiven = number(question, "likertMax");
                fallbackMax = DEFAULT_LIKERT_MAX;
            }
            default -> {
                minGiven = number(question, "numberMin");
                maxGiven = number(question, "numberMax");
                fallbackMax = Double.NaN;
            }
        }

        boolean isNumber = "number".equals(type);

        double low;
        double high;

        if (isNumber) {
            if (maxGiven == null) {
                return Optional.empty();
            }
            double lower = minGiven == null ? 0 : minGiven;
            low = Math.min(lower, maxGiven);
            high = Math.max(lower, maxGiven);
        } else {
            double lower = minGiven == null ? 0 : minGiven;
            double upper = maxGiven == null ? fallbackMax : maxGiven;
            low = Math.min(lower, upper);
            high = Math.max(lower, upper);
        }

        if (!(high > 0)) {
            return Optional.empty();
        }

        if (raw < low || raw > high) {
            return Optional.empty();
        }

        boolean reverse = question.path("reverseScore").asBoolean(false);

        if (reverse && (!isNumber || (minGiven != null && maxGiven != null))) {
            raw = low + high - raw;
        }

        return Optional.of(new Score(raw, high));
    }

    /** Подписи вариантов: массив строк definition; пустые сохраняются как пустые. */
    private static List<String> labels(JsonNode question) {

        JsonNode options = question.path("options");

        if (!options.isArray()) {
            return List.of();
        }

        List<String> labels = new ArrayList<>(options.size());

        for (JsonNode option : options) {
            labels.add(option == null || option.isNull() ? "" : option.asText("").trim());
        }

        return labels;
    }

    /** Веса вариантов: массив чисел; пустая строка/null — «вес не задан». */
    private static List<Double> numbers(JsonNode node) {

        if (node == null || !node.isArray()) {
            return List.of();
        }

        List<Double> values = new ArrayList<>(node.size());

        for (JsonNode item : node) {
            values.add(parseNumber(item));
        }

        return values;
    }

    private static List<Boolean> booleans(JsonNode node) {

        if (node == null || !node.isArray()) {
            return List.of();
        }

        List<Boolean> values = new ArrayList<>(node.size());

        for (JsonNode item : node) {
            values.add(item != null && item.isBoolean() && item.asBoolean());
        }

        return values;
    }

    /** Ответ множественного выбора: клиент склеивает подписи через {@code "; "}. */
    private static List<String> splitMultiple(String answer) {

        List<String> selected = new ArrayList<>();

        for (String part : answer.split(MULTIPLE_SEPARATOR)) {
            String value = part.trim();

            if (!value.isEmpty()) {
                selected.add(value);
            }
        }

        return selected;
    }

    /**
     * Индекс варианта по подписи. Сравнение точное (после trim), для
     * {@code yesno} — ещё и по «да/нет» на любом регистре: варианты такого
     * вопроса конструктор может не присылать вовсе (сервер подставляет
     * «Да»/«Нет»), а ответ приходит подписью.
     */
    private static int indexOf(List<String> options, String choice, boolean yesno) {

        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).equals(choice)) {
                return i;
            }
        }

        if (!yesno) {
            return -1;
        }

        String normalized = choice.toLowerCase(Locale.ROOT);

        if ("да".equals(normalized) || "yes".equals(normalized)) {
            return 0;
        }

        if ("нет".equals(normalized) || "no".equals(normalized)) {
            return 1;
        }

        return -1;
    }

    /** Число из узла: число, числовая строка («4», «4,5»); иначе {@code null}. */
    private static Double parseNumber(JsonNode node) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }

        if (node.isNumber()) {
            double value = node.asDouble();
            return Double.isFinite(value) ? value : null;
        }

        return parseNumber(node.asText(""));
    }

    private static Double parseNumber(String raw) {

        if (raw == null) {
            return null;
        }

        String text = raw.trim().replace(',', '.');

        if (text.isEmpty()) {
            return null;
        }

        try {
            double value = Double.parseDouble(text);
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double number(JsonNode question, String field) {
        return parseNumber(question.path(field));
    }

    /** Строковое поле вопроса в нижнем регистре; пустое — {@code null}. */
    private static String text(JsonNode question, String field) {

        JsonNode value = question.path(field);

        if (value.isMissingNode() || value.isNull()) {
            return null;
        }

        String text = value.asText("").trim().toLowerCase(Locale.ROOT);
        return text.isEmpty() ? null : text;
    }
}
