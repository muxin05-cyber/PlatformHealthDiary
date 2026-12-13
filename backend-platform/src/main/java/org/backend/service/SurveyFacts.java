package org.backend.service;

import org.backend.repository.SurveyAnalyticsRepository.PatientAnswerRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientBirthdayRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientDiseaseRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientProfileRow;
import org.backend.repository.SurveyAnalyticsRepository.QuestionRow;
import org.backend.security.CryptoService;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Конкретные факты для ИИ-разбора опроса — то, из чего модели есть что
 * сказать.
 *
 * <h2>Зачем отдельный класс</h2>
 *
 * Аналитика использования даёт «сколько ответили» и распределения, динамика —
 * ряды по дням, агрегатор — возрастные группы и заболевания. Но модели не
 * хватало <b>связей и сравнений</b>: в промпте не было ни «было → стало», ни
 * «средний балл у пациентов 45–54 выше, чем у 18–24». Класс считает ровно это
 * и ничего не формулирует: он не пишет текст, он отдаёт числа
 * ({@link Facts}), которые {@link SurveyAiPromptBuilder} печатает, а модель
 * интерпретирует.
 *
 * <h2>Что считается</h2>
 *
 * <ul>
 *   <li><b>Объём:</b> число ответов, уникальных респондентов, вопросов с
 *       ответами и период данных (первый…последний день ответа);</li>
 *   <li><b>Полупериоды:</b> по каждому вопросу — первая и вторая половина
 *       периода данных: среднее для шкал и чисел, доля «Да» для вопросов с
 *       «Да/Нет», иначе число ответов. Сравнение попадает в факты только
 *       если в <b>обеих</b> половинах есть хотя бы
 *       {@value #MIN_GROUP_ANSWERS} ответа — разница по одному ответу ничего
 *       не значит;</li>
 *   <li><b>Связи с возрастом:</b> средний числовой ответ по возрастной группе
 *       (группы, где хотя бы {@value #MIN_GROUP_ANSWERS} ответа);</li>
 *   <li><b>Связи с заболеваниями:</b> средний числовой ответ у пациентов с
 *       хроническим заболеванием и без него, если в обеих группах хотя бы
 *       {@value #MIN_GROUP_ANSWERS} ответа.</li>
 * </ul>
 *
 * <h2>Персональных данных нет</h2>
 *
 * На вход приходят строки с пациентом (для перекрёстных таблиц), на выходе —
 * только подписи групп («45–54», «есть заболевание»), вопросы и числа.
 * Идентификаторы пациентов, имена, даты рождения и свободный текст ответов
 * наружу не попадают: {@link Facts} их просто не содержит.
 *
 * <p>Класс без Spring и без состояния — покрыт unit-тестами.
 */
public final class SurveyFacts {

    /** Сколько вопросов участвует в фактах — столько же печатает промпт. */
    public static final int MAX_QUESTIONS = SurveyAiPromptBuilder.MAX_QUESTIONS;

    /** В каждой половине (группе) должно быть минимум столько ответов. */
    public static final int MIN_GROUP_ANSWERS = 2;

    /** Предел объёма блока фактов в промпте, символов. */
    public static final int MAX_FACTS_LENGTH = 8_000;

    /** Направления динамики: слова, которые модель может переписать в тексте. */
    public static final String DIRECTION_UP = "рост";
    public static final String DIRECTION_DOWN = "снижение";
    public static final String DIRECTION_FLAT = "без изменений";

    /** Что сравнивается в полупериодах. */
    public static final String KIND_AVERAGE = "average";
    public static final String KIND_YES_SHARE = "yes_share";
    public static final String KIND_COUNTS = "counts";

    /** Подписи групп в связях с заболеваниями. */
    public static final String DISEASE_YES = "есть заболевание";
    public static final String DISEASE_NO = "без заболевания";

    /** Ответы, которые считаются «Да» (кириллица/латиница, регистр не важен). */
    private static final Set<String> YES_LABELS = Set.of("да", "yes");

    private SurveyFacts() {
    }

    /**
     * Факты по ответам опроса.
     *
     * @param questions вопросы последней опубликованной версии (в порядке анкеты);
     * @param answers   последние ответы с пациентом ({@code users.users.id});
     * @param birthdays даты рождения пациентов (может быть без даты);
     * @param profiles  строки профиля пациентов (возраст в зашифрованном виде);
     * @param diseases  заболевания пациентов (в зашифрованном виде);
     * @param today     сегодня в зоне расписания — для возрастных групп;
     * @param crypto    ключ приложения; {@code null} — значения без расшифровки
     */
    public static Facts build(
            List<QuestionRow> questions,
            List<PatientAnswerRow> answers,
            List<PatientBirthdayRow> birthdays,
            List<PatientProfileRow> profiles,
            List<PatientDiseaseRow> diseases,
            LocalDate today,
            CryptoService crypto
    ) {

        List<QuestionRow> ordered = questions(questions);
        Map<UUID, QuestionRow> byId = new LinkedHashMap<>();

        for (QuestionRow question : ordered) {
            byId.put(question.questionId(), question);
        }

        // Ответы старой версии шаблона в факты не входят: вопросов этой
        // версии у них нет, и их средние разошлись бы с блоком «ВОПРОСЫ».
        List<PatientAnswerRow> rows = new ArrayList<>();

        for (PatientAnswerRow row : answers == null ? List.<PatientAnswerRow>of() : answers) {

            if (row != null && row.questionId() != null && byId.containsKey(row.questionId())) {
                rows.add(row);
            }
        }

        rows.sort(Comparator.comparing(SurveyFacts::answeredAt, Comparator.nullsLast(Comparator.naturalOrder())));

        Map<UUID, List<PatientAnswerRow>> byQuestion = new LinkedHashMap<>();

        for (QuestionRow question : ordered) {
            byQuestion.put(question.questionId(), new ArrayList<>());
        }

        for (PatientAnswerRow row : rows) {
            byQuestion.get(row.questionId()).add(row);
        }

        LocalDate start = null;
        LocalDate end = null;

        for (PatientAnswerRow row : rows) {

            LocalDate day = day(row);

            if (day == null) {
                continue;
            }

            start = start == null || day.isBefore(start) ? day : start;
            end = end == null || day.isAfter(end) ? day : end;
        }

        int answeredQuestions = 0;
        List<Halves> halves = new ArrayList<>();

        for (QuestionRow question : ordered) {

            List<PatientAnswerRow> questionRows = byQuestion.get(question.questionId());

            if (questionRows.isEmpty()) {
                continue;
            }

            answeredQuestions++;

            Halves comparison = halves(question, questionRows, start, end, crypto);

            if (comparison != null) {
                halves.add(comparison);
            }
        }

        List<GroupStat> ageLinks = new ArrayList<>();
        List<GroupStat> diseaseLinks = new ArrayList<>();

        Map<UUID, String> ageGroups = PatientAggregator.ageGroupByPatient(birthdays, profiles, today, crypto);
        Map<UUID, Boolean> withDisease = withDisease(diseases, crypto);

        for (QuestionRow question : ordered) {

            List<PatientAnswerRow> questionRows = byQuestion.get(question.questionId());

            if (questionRows.isEmpty() || !isNumeric(question)) {
                continue;
            }

            ageLinks.addAll(ageLinks(question, questionRows, ageGroups, crypto));
            diseaseLinks.addAll(diseaseLinks(question, questionRows, withDisease, crypto));
        }

        return new Facts(
                rows.size(),
                respondents(rows),
                answeredQuestions,
                start,
                end,
                halves,
                ageLinks,
                diseaseLinks
        );
    }

    /** Вопросы версии: не больше {@value #MAX_QUESTIONS}, в порядке анкеты. */
    private static List<QuestionRow> questions(List<QuestionRow> questions) {

        if (questions == null || questions.isEmpty()) {
            return List.of();
        }

        // Сортируем по порядку в анкете: вход может прийти как угодно, а
        // нумерация в промпте должна совпадать с экраном врача.
        List<QuestionRow> ordered = new ArrayList<>();

        for (QuestionRow question : questions) {

            if (question != null && question.questionId() != null) {
                ordered.add(question);
            }
        }

        ordered.sort(Comparator.comparingInt(QuestionRow::orderNumber));

        return ordered.size() <= MAX_QUESTIONS
                ? ordered
                : ordered.subList(0, MAX_QUESTIONS);
    }

    /** Уникальные респонденты по ответам. */
    private static int respondents(List<PatientAnswerRow> rows) {

        Set<UUID> patients = new LinkedHashSet<>();

        for (PatientAnswerRow row : rows) {

            if (row.patientId() != null) {
                patients.add(row.patientId());
            }
        }

        return patients.size();
    }

    /**
     * Сравнение первой и второй половины периода по одному вопросу.
     *
     * Период — от первого до последнего дня с ответами; середина делится
     * пополам (при нечётном числе дней середина входит в первую половину).
     * Меньше {@value #MIN_GROUP_ANSWERS} в любой половине — сравнения нет.
     *
     * @return факт или {@code null}, если сравнивать нечего
     */
    private static Halves halves(
            QuestionRow question,
            List<PatientAnswerRow> rows,
            LocalDate start,
            LocalDate end,
            CryptoService crypto
    ) {

        if (start == null || end == null || !start.isBefore(end)) {
            return null;
        }

        LocalDate middle = start.plusDays(ChronoUnit.DAYS.between(start, end) / 2);

        List<PatientAnswerRow> first = new ArrayList<>();
        List<PatientAnswerRow> second = new ArrayList<>();

        for (PatientAnswerRow row : rows) {

            LocalDate day = day(row);

            if (day == null) {
                continue;
            }

            if (day.isAfter(middle)) {
                second.add(row);
            } else {
                first.add(row);
            }
        }

        if (first.size() < MIN_GROUP_ANSWERS || second.size() < MIN_GROUP_ANSWERS) {
            return null;
        }

        if (isNumeric(question)) {

            Double firstAverage = average(first, crypto);
            Double secondAverage = average(second, crypto);

            if (firstAverage == null || secondAverage == null) {
                return null;
            }

            return new Halves(question.questionCode(), KIND_AVERAGE,
                    first.size(), second.size(), firstAverage, secondAverage);
        }

        Double firstYes = yesShare(first, crypto);
        Double secondYes = yesShare(second, crypto);

        if (firstYes != null && secondYes != null) {
            return new Halves(question.questionCode(), KIND_YES_SHARE,
                    first.size(), second.size(), firstYes, secondYes);
        }

        // Ни шкалы, ни «Да/Нет»: сравнение по числу ответов тоже факт.
        return new Halves(question.questionCode(), KIND_COUNTS,
                first.size(), second.size(), null, null);
    }

    /**
     * Связи «возрастная группа → средний ответ».
     *
     * Группа «неизвестен» не участвует: это не возрастная группа, а
     * отсутствие данных. Группы с одним ответом тоже: среднее по одному
     * человеку — не закономерность.
     */
    private static List<GroupStat> ageLinks(
            QuestionRow question,
            List<PatientAnswerRow> rows,
            Map<UUID, String> ageGroups,
            CryptoService crypto
    ) {

        Map<String, List<Double>> values = new LinkedHashMap<>();

        for (PatientAnswerRow row : rows) {

            if (row.patientId() == null) {
                continue;
            }

            String group = ageGroups.get(row.patientId());

            if (group == null || PatientAggregator.UNKNOWN_AGE.equals(group)) {
                continue;
            }

            Double value = numericValue(row, crypto);

            if (value != null) {
                values.computeIfAbsent(group, ignored -> new ArrayList<>()).add(value);
            }
        }

        List<GroupStat> result = new ArrayList<>();

        for (String label : PatientAggregator.ageGroupLabels()) {

            List<Double> group = values.get(label);

            if (group == null || group.size() < MIN_GROUP_ANSWERS) {
                continue;
            }

            result.add(new GroupStat(
                    question.questionCode(), label, average(group), group.size()));
        }

        return result;
    }

    /** Связи «есть заболевание / без заболевания → средний ответ». */
    private static List<GroupStat> diseaseLinks(
            QuestionRow question,
            List<PatientAnswerRow> rows,
            Map<UUID, Boolean> withDisease,
            CryptoService crypto
    ) {

        List<Double> with = new ArrayList<>();
        List<Double> without = new ArrayList<>();

        for (PatientAnswerRow row : rows) {

            if (row.patientId() == null) {
                continue;
            }

            Double value = numericValue(row, crypto);

            if (value == null) {
                continue;
            }

            if (Boolean.TRUE.equals(withDisease.get(row.patientId()))) {
                with.add(value);
            } else {
                without.add(value);
            }
        }

        List<GroupStat> result = new ArrayList<>();

        if (with.size() >= MIN_GROUP_ANSWERS && without.size() >= MIN_GROUP_ANSWERS) {
            result.add(new GroupStat(question.questionCode(), DISEASE_YES, average(with), with.size()));
            result.add(new GroupStat(question.questionCode(), DISEASE_NO, average(without), without.size()));
        }

        return result;
    }

    /** Пациенты, у которых есть хотя бы одно читаемое заболевание. */
    private static Map<UUID, Boolean> withDisease(List<PatientDiseaseRow> diseases, CryptoService crypto) {

        Map<UUID, Boolean> result = new LinkedHashMap<>();

        for (PatientDiseaseRow row : diseases == null ? List.<PatientDiseaseRow>of() : diseases) {

            if (row == null || row.patientId() == null) {
                continue;
            }

            if (PatientAggregator.diseaseLabel(row, crypto) != null) {
                result.put(row.patientId(), Boolean.TRUE);
            }
        }

        return result;
    }

    /** Среднее числовых ответов; {@code null} — чисел нет. */
    private static Double average(List<PatientAnswerRow> rows, CryptoService crypto) {

        List<Double> values = new ArrayList<>();

        for (PatientAnswerRow row : rows) {

            Double value = numericValue(row, crypto);

            if (value != null) {
                values.add(value);
            }
        }

        return average(values);
    }

    private static Double average(List<Double> values) {

        if (values == null || values.isEmpty()) {
            return null;
        }

        double sum = 0;

        for (Double value : values) {
            sum += value;
        }

        return sum / values.size();
    }

    /**
     * Доля «Да» в ответах, процентов 0…100.
     *
     * {@code null} — ни одного ответа с текстом (например, вопрос-шкала или
     * пустые значения): тогда доля «Да» бессмысленна.
     */
    private static Double yesShare(List<PatientAnswerRow> rows, CryptoService crypto) {

        int answered = 0;
        int yes = 0;

        for (PatientAnswerRow row : rows) {

            List<String> labels = labels(row, crypto);

            if (labels.isEmpty()) {
                continue;
            }

            answered++;

            for (String label : labels) {

                if (YES_LABELS.contains(normalize(label))) {
                    yes++;
                    break;
                }
            }
        }

        if (answered == 0) {
            return null;
        }

        return yes * 100d / answered;
    }

    /** Подписи ответа: для множественного выбора — несколько через «;». */
    private static List<String> labels(PatientAnswerRow row, CryptoService crypto) {

        String plain = SurveyAnswerValues.plainText(row.valueText(), crypto);

        if (plain == null || plain.isBlank()) {
            return List.of();
        }

        return SurveyAnswerValues.splitMultiple(plain);
    }

    private static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    /** Числовое значение ответа: колонка числа, иначе разбор текста. */
    static Double numericValue(PatientAnswerRow row, CryptoService crypto) {

        if (row == null) {
            return null;
        }

        if (row.valueNumber() != null) {
            return row.valueNumber();
        }

        return SurveyAnswerValues.parseNumber(
                SurveyAnswerValues.plainText(row.valueText(), crypto));
    }

    /** День ответа; {@code null} — времени ответа нет. */
    private static LocalDate day(PatientAnswerRow row) {

        if (row == null || row.answeredAt() == null) {
            return null;
        }

        return row.answeredAt().toLocalDate();
    }

    private static OffsetDateTime answeredAt(PatientAnswerRow row) {
        return row == null ? null : row.answeredAt();
    }

    /** Числовой ли вопрос (шкала/число). */
    private static boolean isNumeric(QuestionRow question) {
        return SurveyAnswerValues.NUMERIC_TYPES.contains(question.normalizedType());
    }

    /**
     * Факты для промпта.
     *
     * @param answers           число ответов по вопросам версии;
     * @param respondents       уникальных респондентов;
     * @param answeredQuestions вопросов с ответами (из показанных);
     * @param periodStart       первый день с ответами; {@code null} — ответов нет;
     * @param periodEnd         последний день с ответами;
     * @param halves            сравнения полупериодов (по вопросам);
     * @param ageLinks          средние по возрастным группам;
     * @param diseaseLinks      средние «есть заболевание / без заболевания».
     */
    public record Facts(
            int answers,
            int respondents,
            int answeredQuestions,
            LocalDate periodStart,
            LocalDate periodEnd,
            List<Halves> halves,
            List<GroupStat> ageLinks,
            List<GroupStat> diseaseLinks
    ) {

        /** Ответов нет вовсе — вызывать модель не о чем. */
        public static Facts empty() {
            return new Facts(0, 0, 0, null, null, List.of(), List.of(), List.of());
        }

        /** true — в фактах нет ни одного числа, кроме нулей. */
        public boolean isEmpty() {
            return answers == 0;
        }

        /** Есть ли связи с возрастом или заболеваниями. */
        public boolean hasLinks() {
            return !ageLinks.isEmpty() || !diseaseLinks.isEmpty();
        }
    }

    /**
     * Сравнение первой и второй половины периода по вопросу.
     *
     * @param questionCode код вопроса ({@code Q3});
     * @param kind         average | yes_share | counts;
     * @param firstAnswers ответов в первой половине;
     * @param secondAnswers ответов во второй половине;
     * @param firstValue   среднее или доля «Да» в первой половине; {@code null}
     *                     для {@code counts};
     * @param secondValue  то же для второй половины.
     */
    public record Halves(
            String questionCode,
            String kind,
            int firstAnswers,
            int secondAnswers,
            Double firstValue,
            Double secondValue
    ) {

        /** Разница «стало − было»; для {@code counts} — разница числа ответов. */
        public Double delta() {

            if (KIND_COUNTS.equals(kind)) {
                return (double) (secondAnswers - firstAnswers);
            }

            if (firstValue == null || secondValue == null) {
                return null;
            }

            return secondValue - firstValue;
        }

        /** Направление изменения: рост / снижение / без изменений. */
        public String direction() {

            Double change = delta();

            if (change == null) {
                return DIRECTION_FLAT;
            }

            double rounded = Math.round(change * 10d) / 10d;

            if (rounded > 0) {
                return DIRECTION_UP;
            }

            if (rounded < 0) {
                return DIRECTION_DOWN;
            }

            return DIRECTION_FLAT;
        }
    }

    /**
     * Средний ответ в группе.
     *
     * @param questionCode код вопроса;
     * @param groupLabel   подпись группы («45–54», «есть заболевание»);
     * @param average      среднее значение;
     * @param answers      сколько ответов в группе.
     */
    public record GroupStat(String questionCode, String groupLabel, double average, int answers) {
    }
}
