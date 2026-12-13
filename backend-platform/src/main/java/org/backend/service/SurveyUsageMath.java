package org.backend.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Чистые расчёты аналитики использования опроса.
 *
 * <p>Вынесено из {@link SurveyUsageAnalyticsService} намеренно: заполненность,
 * проценты и медиана — арифметика, которую нужно покрыть unit-тестом без
 * базы и без Spring. Поэтому здесь нет ни JDBC, ни {@code ScheduleTime}, ни
 * шифрования: только числа в числа.
 *
 * <p>Правила округления зафиксированы и проверяются тестом:
 * <ul>
 *   <li>доля {@code fillFraction}, рейтинг завершения {@code completionRate}
 *       и средняя заполненность — 4 знака после запятой: на экране они
 *       показываются процентами с одним знаком, а запас нужен, чтобы
 *       «33,3 %» не получалось из уже округлённого 0,33;</li>
 *   <li>проценты в распределении и статистики (среднее, медиана) — один
 *       знак после запятой.</li>
 * </ul>
 */
public final class SurveyUsageMath {

    private SurveyUsageMath() {
    }

    /**
     * Доля отвеченных вопросов одного прохождения, 0..1.
     *
     * {@code total <= 0} — 0: у прохождения без вопросов доли нет, и такие
     * прохождения в среднюю заполненность не входят (см.
     * {@link #averageFill(Collection)}).
     */
    public static double fillFraction(int answered, int total) {

        if (total <= 0) {
            return 0;
        }

        return round4(clamp01((double) answered / total));
    }

    /**
     * Средняя доля отвеченных вопросов по прохождениям, 0..1.
     *
     * Пустая коллекция — 0: «нет прохождений» на экране показывается как 0 %,
     * а не как отсутствие значения.
     */
    public static double averageFill(Collection<Double> fractions) {

        if (fractions == null || fractions.isEmpty()) {
            return 0;
        }

        double sum = 0;
        int count = 0;

        for (Double value : fractions) {
            if (value == null) {
                continue;
            }

            sum += clamp01(value);
            count++;
        }

        return count == 0 ? 0 : round4(sum / count);
    }

    /**
     * Доля варианта от числа ответивших, 0..100 с одним знаком.
     *
     * {@code answered <= 0} — 0, значение не «делим на ноль».
     */
    public static double percent(int count, int answered) {

        if (answered <= 0 || count <= 0) {
            return 0;
        }

        return round1(Math.min(100.0, 100.0 * count / answered));
    }

    /**
     * Медиана: для чётного количества — среднее двух центральных значений.
     * Пустой список — 0 (вызывающий в этом случае статистику не отдаёт).
     */
    public static double median(List<Double> values) {

        if (values == null || values.isEmpty()) {
            return 0;
        }

        List<Double> sorted = new ArrayList<>(values.size());

        for (Double value : values) {
            if (value != null) {
                sorted.add(value);
            }
        }

        if (sorted.isEmpty()) {
            return 0;
        }

        sorted.sort(Double::compareTo);

        int size = sorted.size();
        int middle = size / 2;

        if (size % 2 == 1) {
            return round1(sorted.get(middle));
        }

        return round1((sorted.get(middle - 1) + sorted.get(middle)) / 2.0);
    }

    /** Среднее арифметическое; пустой список — 0. */
    public static double average(List<Double> values) {

        if (values == null || values.isEmpty()) {
            return 0;
        }

        double sum = 0;
        int count = 0;

        for (Double value : values) {
            if (value == null) {
                continue;
            }

            sum += value;
            count++;
        }

        return count == 0 ? 0 : round1(sum / count);
    }

    /** Минимум; пустой список — 0. */
    public static double min(List<Double> values) {

        double result = Double.NaN;

        if (values != null) {
            for (Double value : values) {
                if (value != null && (Double.isNaN(result) || value < result)) {
                    result = value;
                }
            }
        }

        return Double.isNaN(result) ? 0 : round1(result);
    }

    /** Максимум; пустой список — 0. */
    public static double max(List<Double> values) {

        double result = Double.NaN;

        if (values != null) {
            for (Double value : values) {
                if (value != null && (Double.isNaN(result) || value > result)) {
                    result = value;
                }
            }
        }

        return Double.isNaN(result) ? 0 : round1(result);
    }

    /** Округление до одного знака (проценты, средние, медиана). */
    public static double round1(double value) {
        return Math.round(value * 10d) / 10d;
    }

    /** Округление до четырёх знаков (доли 0..1). */
    public static double round4(double value) {
        return Math.round(value * 10_000d) / 10_000d;
    }

    private static double clamp01(double value) {

        if (value < 0) {
            return 0;
        }

        return Math.min(value, 1.0);
    }
}
