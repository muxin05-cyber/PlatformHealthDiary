package org.backend.service;

import org.backend.dto.DataSufficiencyDto;

import java.util.ArrayList;
import java.util.List;

/**
 * Оценка достаточности данных для ИИ-разбора пациента
 * ({@code POST /api/analytics/patients/{patientId}/ai-analysis}).
 *
 * <h2>Зачем оценка</h2>
 *
 * <p>Разбор одинаковой формы приходит и по трём ответам, и по сорока. Врач
 * должен видеть, насколько выводам можно верить, <b>до</b> чтения текста:
 * поэтому сервер отдаёт {@link DataSufficiencyDto} — число 0–100, уровень
 * {@code low|medium|high}, участвовавшие в оценке показатели и список причин.
 * Кольцо на клиенте рисуется по {@code score}.
 *
 * <h2>Формула</h2>
 *
 * <p>Сто баллов складываются из пяти групп, каждая — линейно до своего
 * максимума. Показатели берутся из уже посчитанных фактов
 * ({@link PatientAllSurveysFacts.Facts}), второй раз в базу за ними не ходят:
 *
 * <table border="1">
 *   <caption>Вес показателей</caption>
 *   <tr><th>Показатель</th><th>Полный балл при</th><th>Максимум</th></tr>
 *   <tr><td>ответов ({@code answers})</td><td>≥ 40</td><td>45</td></tr>
 *   <tr><td>прохождений ({@code passages})</td><td>≥ 10</td><td>15</td></tr>
 *   <tr><td>опросов с ответами ({@code surveys})</td><td>≥ 3</td><td>15</td></tr>
 *   <tr><td>дней с данными ({@code daysWithData})</td><td>≥ 14</td><td>15</td></tr>
 *   <tr><td>профиль: возраст и заболевания</td><td>оба заполнены</td><td>10 (5 + 5)</td></tr>
 * </table>
 *
 * <p>Ответов весит больше всего: именно они — материал разбора, остальное
 * говорит о его охвате и надёжности. Показатели ниже полного порога дают
 * частичный вклад линейно: 20 ответов — это {@code round(20/40 × 45)} = 23
 * балла. Округление — до целого, каждое слагаемое отдельно, поэтому сумма
 * никогда не превышает 100.
 *
 * <p>Уровень — из {@link DataSufficiencyDto#levelFor(int, String)}:
 * {@code low} при {@code score < 40}, {@code medium} при
 * {@code 40 ≤ score < 70}, {@code high} при {@code score ≥ 70}. Пороги живут
 * в DTO, чтобы не разойтись с клиентом.
 *
 * <p>Ноль ответов — это всегда {@code score = 0}, {@code low} и одна причина
 * «ответов нет»: такой разбор собирается сервером без модели.
 *
 * <p>Класс без Spring и без состояния — покрыт unit-тестами
 * ({@code AiDataSufficiencyTest}).
 */
public final class AiDataSufficiency {

    /** Ответов, при котором начисляется полный балл за объём. */
    public static final int FULL_ANSWERS = 40;

    /** Прохождений для полного балла. */
    public static final int FULL_PASSAGES = 10;

    /** Опросов с ответами для полного балла. */
    public static final int FULL_SURVEYS = 3;

    /** Дней с данными для полного балла. */
    public static final int FULL_DAYS = 14;

    /** Баллы за объём ответов. */
    public static final int ANSWERS_POINTS = 45;

    /** Баллы за число прохождений. */
    public static final int PASSAGES_POINTS = 15;

    /** Баллы за число опросов с ответами. */
    public static final int SURVEYS_POINTS = 15;

    /** Баллы за число дней с данными. */
    public static final int DAYS_POINTS = 15;

    /** Баллы за возраст в профиле. */
    public static final int AGE_POINTS = 5;

    /** Баллы за заболевания в профиле. */
    public static final int DISEASES_POINTS = 5;

    /** Причина при нуле ответов — та же, что и в {@link DataSufficiencyDto#empty()}. */
    static final String NO_ANSWERS_REASON =
            "ответов нет: разбор появится после первого прохождения";

    /** Причина, когда ни одного замечания нет. */
    static final String ENOUGH_REASON =
            "данных достаточно: ответов и дней хватает, профиль заполнен";

    private AiDataSufficiency() {
    }

    /**
     * Оценка по фактам пациента.
     *
     * @param facts факты по всем опросам; {@code null} — данных нет
     * @return оценка 0–100, уровень и причины
     */
    public static DataSufficiencyDto of(PatientAllSurveysFacts.Facts facts) {

        if (facts == null || facts.isEmpty()) {
            return DataSufficiencyDto.empty();
        }

        int answers = Math.max(0, facts.answers());
        int passages = Math.max(0, facts.instances());
        int surveys = Math.max(0, facts.surveysCount());
        int days = Math.max(0, facts.daysWithData());
        int periodDays = facts.periodDays();

        PatientSurveyFacts.PatientProfile patient = facts.patient();

        int age = patient.ageYears() == null ? 0 : AGE_POINTS;
        int diseases = patient.diseases().isEmpty() ? 0 : DISEASES_POINTS;

        int score = points(answers, FULL_ANSWERS, ANSWERS_POINTS)
                + points(passages, FULL_PASSAGES, PASSAGES_POINTS)
                + points(surveys, FULL_SURVEYS, SURVEYS_POINTS)
                + points(days, FULL_DAYS, DAYS_POINTS)
                + age
                + diseases;

        List<String> reasons = reasons(
                answers, passages, surveys, days, periodDays,
                patient.ageYears(), patient.diseases());

        return new DataSufficiencyDto(
                score,
                DataSufficiencyDto.levelFor(score, null),
                answers,
                passages,
                surveys,
                days,
                periodDays,
                reasons
        );
    }

    /**
     * Вклад одного показателя: линейно от 0 до {@code max}, с округлением до
     * целого. Значение выше полного порога не добавляет баллов.
     */
    static int points(int value, int full, int max) {

        if (value <= 0 || full <= 0 || max <= 0) {
            return 0;
        }

        int capped = Math.min(value, full);

        return Math.round((float) capped / full * max);
    }

    /**
     * Причины: чего именно не хватает. Пустые замечания не печатаются; когда
     * замечаний нет, остаётся одна положительная причина — врач видит, что
     * оценка не «молча высокая», а обоснованная.
     */
    private static List<String> reasons(
            int answers,
            int passages,
            int surveys,
            int days,
            int periodDays,
            Integer age,
            List<String> diseases
    ) {

        if (answers == 0) {
            return List.of(NO_ANSWERS_REASON);
        }

        List<String> reasons = new ArrayList<>();

        if (answers < FULL_ANSWERS) {
            reasons.add("мало ответов: " + answers + " (для полной оценки нужно "
                    + FULL_ANSWERS + ")");
        }

        if (passages < FULL_PASSAGES) {
            reasons.add("мало прохождений: " + passages + " (нужно "
                    + FULL_PASSAGES + ")");
        }

        if (surveys < FULL_SURVEYS) {
            reasons.add("мало опросов с ответами: " + surveys + " (нужно "
                    + FULL_SURVEYS + ")");
        }

        if (days < FULL_DAYS) {
            reasons.add("мало дней с данными: " + days + " (нужно "
                    + FULL_DAYS + ")");
        }

        if (age == null) {
            reasons.add("в профиле не указан возраст");
        }

        if (diseases == null || diseases.isEmpty()) {
            reasons.add("в профиле не указаны заболевания");
        }

        if (periodDays <= 1) {
            reasons.add("все ответы за один день: динамику оценить нельзя");
        }

        return reasons.isEmpty() ? List.of(ENOUGH_REASON) : List.copyOf(reasons);
    }
}
