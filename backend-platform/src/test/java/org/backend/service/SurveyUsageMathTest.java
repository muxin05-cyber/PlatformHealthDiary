package org.backend.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit-тесты арифметики аналитики использования
 * ({@link SurveyUsageMath}).
 *
 * Зачем отдельно: числа экрана «Аналитика использования» — заполненность,
 * проценты вариантов и медиана — считаются чистыми функциями, поэтому их
 * можно проверить без базы и без Spring. Здесь зафиксированы и сами значения,
 * и правила округления: экран показывает проценты с одним знаком, а доли
 * хранит с четырьмя, чтобы «33,3 %» не получалось из уже округлённого 0,33.
 */
class SurveyUsageMathTest {

    // ── Заполненность ───────────────────────────────────────────────

    @Test
    void fillFractionIsAnsweredOverTotal() {
        assertThat(SurveyUsageMath.fillFraction(3, 4)).isEqualTo(0.75);
        assertThat(SurveyUsageMath.fillFraction(0, 5)).isEqualTo(0.0);
        assertThat(SurveyUsageMath.fillFraction(5, 5)).isEqualTo(1.0);
    }

    /** Дробь округляется до четырёх знаков, а не режется до целого. */
    @Test
    void fillFractionKeepsFourDecimals() {
        assertThat(SurveyUsageMath.fillFraction(1, 3)).isEqualTo(0.3333);
        assertThat(SurveyUsageMath.fillFraction(2, 3)).isEqualTo(0.6667);
    }

    /** Прохождение без вопросов доли не имеет — 0, а не деление на ноль. */
    @Test
    void fillFractionOfEmptySurveyIsZero() {
        assertThat(SurveyUsageMath.fillFraction(0, 0)).isZero();
        assertThat(SurveyUsageMath.fillFraction(3, 0)).isZero();
        assertThat(SurveyUsageMath.fillFraction(-1, 4)).isZero();
    }

    /** Больше вопросов, чем было, дать не может: доля ограничена единицей. */
    @Test
    void fillFractionIsClampedToUnit() {
        assertThat(SurveyUsageMath.fillFraction(6, 4)).isEqualTo(1.0);
    }

    /** Средняя заполненность — среднее по прохождениям, а не отношение сумм. */
    @Test
    void averageFillIsMeanOfFractions() {
        assertThat(SurveyUsageMath.averageFill(List.of(1.0, 0.0, 1.0))).isEqualTo(0.6667);
        assertThat(SurveyUsageMath.averageFill(List.of(0.5, 1.0))).isEqualTo(0.75);
    }

    @Test
    void averageFillOfNothingIsZero() {
        assertThat(SurveyUsageMath.averageFill(List.of())).isZero();
        assertThat(SurveyUsageMath.averageFill(null)).isZero();
    }

    // ── Проценты распределения ──────────────────────────────────────

    @Test
    void percentIsShareOfAnswered() {
        assertThat(SurveyUsageMath.percent(1, 4)).isEqualTo(25.0);
        assertThat(SurveyUsageMath.percent(3, 3)).isEqualTo(100.0);
        assertThat(SurveyUsageMath.percent(1, 3)).isEqualTo(33.3);
        assertThat(SurveyUsageMath.percent(2, 3)).isEqualTo(66.7);
    }

    /** Нет ответивших — 0 %, а не деление на ноль и не NaN. */
    @Test
    void percentWithoutAnswersIsZero() {
        assertThat(SurveyUsageMath.percent(0, 0)).isZero();
        assertThat(SurveyUsageMath.percent(5, 0)).isZero();
    }

    /** Множественный выбор: каждая доля не превышает 100 %. */
    @Test
    void percentIsClampedToHundred() {
        assertThat(SurveyUsageMath.percent(7, 3)).isEqualTo(100.0);
        assertThat(SurveyUsageMath.percent(-2, 3)).isZero();
    }

    // ── Медиана и статистики ────────────────────────────────────────

    @Test
    void medianOfOddCountIsMiddleValue() {
        assertThat(SurveyUsageMath.median(List.of(3.0, 1.0, 2.0))).isEqualTo(2.0);
        assertThat(SurveyUsageMath.median(List.of(7.0))).isEqualTo(7.0);
    }

    @Test
    void medianOfEvenCountIsMeanOfTwoMiddle() {
        assertThat(SurveyUsageMath.median(List.of(4.0, 1.0, 3.0, 2.0))).isEqualTo(2.5);
        assertThat(SurveyUsageMath.median(List.of(1.0, 2.0))).isEqualTo(1.5);
    }

    @Test
    void medianOfNothingIsZero() {
        assertThat(SurveyUsageMath.median(List.of())).isZero();
        assertThat(SurveyUsageMath.median(null)).isZero();
    }

    @Test
    void averageMinMaxAreRoundedToOneDecimal() {
        List<Double> values = List.of(2.0, 3.0, 10.0);

        assertThat(SurveyUsageMath.average(values)).isEqualTo(5.0);
        assertThat(SurveyUsageMath.min(values)).isEqualTo(2.0);
        assertThat(SurveyUsageMath.max(values)).isEqualTo(10.0);

        assertThat(SurveyUsageMath.average(List.of(1.0, 2.0))).isEqualTo(1.5);
        assertThat(SurveyUsageMath.average(List.of())).isZero();
        assertThat(SurveyUsageMath.min(List.of())).isZero();
        assertThat(SurveyUsageMath.max(List.of())).isZero();
    }

    @Test
    void roundingIsStable() {
        assertThat(SurveyUsageMath.round1(1.0 / 3.0)).isEqualTo(0.3);
        assertThat(SurveyUsageMath.round1(2.0 / 3.0)).isEqualTo(0.7);
        assertThat(SurveyUsageMath.round4(2.0 / 3.0)).isEqualTo(0.6667);
        assertThat(SurveyUsageMath.round4(0.5)).isEqualTo(0.5);
    }
}
