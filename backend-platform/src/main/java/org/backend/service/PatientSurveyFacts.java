package org.backend.service;

import org.backend.repository.SurveyAnalyticsRepository.PatientAnswerRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientBirthdayRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientDiseaseRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientInstanceRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientProfileRow;
import org.backend.repository.SurveyAnalyticsRepository.QuestionRow;
import org.backend.security.CryptoService;

import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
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
 * Факты по <b>одному пациенту</b> для ИИ-разбора «этого опроса этого
 * пациента» ({@code POST /api/analytics/surveys/{id}/ai-analysis?patientId=…}).
 *
 * <h2>Чем отличается от {@link SurveyFacts}</h2>
 *
 * <p>{@link SurveyFacts} описывает <b>опрос</b>: объём по всем респондентам,
 * полупериоды, связи «возраст/заболевание → среднее» между пациентами. Здесь
 * всё наоборот: на вход приходят ответы, прохождения и профиль <b>одного</b>
 * человека, а связей «между пациентами» не существует по определению. Поэтому
 * вместо возрастных и «заболевание/без заболевания» групп считаются:
 *
 * <ul>
 *   <li><b>объём по пациенту:</b> прохождений, завершённых, ответов, вопросов
 *       с ответами, период ответов (первый…последний день);</li>
 *   <li><b>динамика по каждому вопросу:</b> значения по дням (среднее для
 *       шкал/чисел, доля «Да» для «Да/Нет», распределение по вариантам),
 *       сравнение первой и второй половины периода «было → стало», пропуски
 *       (вопрос не отвечен в прохождении — обычно из-за ветвления или
 *       адаптивного набора) и тренд (наклон по дням);</li>
 *   <li><b>совпадения по дням:</b> «в дни, когда головная боль = «Да»,
 *       усталость в среднем выше на 1,2 балла» — уже посчитанная разница
 *       средних числового вопроса между днями с «Да» и днями с «Нет»;</li>
 *   <li><b>связь с заболеваниями пациента:</b> «у пациента гипертония;
 *       средняя интенсивность боли 5,1» — средние числовых вопросов вместе с
 *       ярлыками заболеваний из профиля;</li>
 *   <li><b>профиль пациента:</b> возраст (расшифровка), хронические
 *       заболевания, факт заполнения аллергий (без текста), пол (в схеме его
 *       нет — см. {@link PatientAggregator}), город.</li>
 * </ul>
 *
 * <h2>Что уходит в промпт из профиля (и что нет)</h2>
 *
 * Пациент — свой для врача, поэтому его собственные медицинские данные
 * передаются: возраст, заболевания, «аллергии указаны/не указаны». ФИО,
 * e-mail, телефон и идентификаторы не читаются вовсе — в {@link Facts} их нет
 * и быть не может.
 *
 * <p><b>Город — решение этого класса:</b> {@code place_of_inhabit} —
 * свободное текстовое поле, пациент мог написать там полный адрес, поэтому
 * строкой в промпт уходит только правдоподобное название населённого пункта
 * (без цифр и адресных разделителей, короче
 * {@value #MAX_PLACE_LENGTH} символов). Иначе передаётся только факт «город
 * указан» — по той же причине, по которой {@link PatientAggregator} вообще не
 * передаёт содержимое свободных полей профиля агрегата.
 *
 * <h2>Только числа</h2>
 *
 * Класс ничего не формулирует: он считает и отдаёт {@link Facts}, а печатает
 * их {@link PatientAiPromptBuilder}. Пороги ({@value #MIN_GROUP_ANSWERS}
 * ответа в каждой половине, оба дня для совпадения) зафиксированы здесь и
 * проверяются unit-тестами: разница по одному ответу — шум, а не вывод.
 *
 * <p>Класс без Spring и без состояния — покрыт unit-тестами
 * ({@code PatientSurveyFactsTest}).
 */
public final class PatientSurveyFacts {

    /** Сколько вопросов участвует в фактах — столько же печатает промпт. */
    public static final int MAX_QUESTIONS = SurveyAiPromptBuilder.MAX_QUESTIONS;

    /** В каждой половине периода должно быть минимум столько ответов. */
    public static final int MIN_GROUP_ANSWERS = SurveyFacts.MIN_GROUP_ANSWERS;

    /** Сколько совпадений «Да → среднее» печатается; остальные не попадают в промпт. */
    public static final int MAX_COINCIDENCES = 6;

    /** Сколько связей «заболевание → среднее» печатается. */
    public static final int MAX_DISEASE_LINKS = 10;

    /** Сколько ярлыков заболеваний берётся из профиля. */
    public static final int MAX_DISEASES = PatientAggregator.MAX_DISEASES;

    /** Предел длины строки города: свободный текст не должен дуть промпт. */
    public static final int MAX_PLACE_LENGTH = 60;

    /** Тренд: точек с данными меньше двух — направление не считается. */
    public static final String TREND_UNKNOWN = "недостаточно точек";

    /** Тренд по числу ответов не считается: у одного пациента это 0/1 в день. */
    public static final String TREND_NOT_APPLICABLE = "не считается";

    /** Ответы, которые считаются «Да» (кириллица/латиница, регистр не важен). */
    private static final Set<String> YES_LABELS = Set.of("да", "yes");

    /**
     * Символы, из-за которых «город» похож на адрес, а не на населённый пункт:
     * цифры (дом, квартира) и адресные разделители. Такое значение в промпт
     * строкой не уходит — только факт «указан».
     */
    private static final String ADDRESS_CHARS = ",;/\\|";

    private PatientSurveyFacts() {
    }

    /**
     * Факты по одному пациенту.
     *
     * @param questions           вопросы последней опубликованной версии
     *                            (в порядке анкеты);
     * @param answers             последние ответы <b>этого</b> пациента
     *                            ({@code findPatientAnswers(template, patient)});
     * @param instances           прохождения <b>этого</b> пациента по опросу;
     * @param publishedVersionId  версия, по которой строится разбор; {@code null}
     *                            — опубликованной версии нет (черновик);
     * @param birthday            дата рождения пациента; {@code null} — нет;
     * @param profile             строка профиля (значения как в БД); {@code null}
     *                            — профиля нет;
     * @param diseases            заболевания пациента (значения как в БД);
     * @param today               сегодня в зоне расписания;
     * @param zone                зона расписания — по ней считается день ответа;
     * @param crypto              ключ приложения; {@code null} — без расшифровки
     */
    public static Facts build(
            List<QuestionRow> questions,
            List<PatientAnswerRow> answers,
            List<PatientInstanceRow> instances,
            UUID publishedVersionId,
            PatientBirthdayRow birthday,
            PatientProfileRow profile,
            List<PatientDiseaseRow> diseases,
            LocalDate today,
            ZoneId zone,
            CryptoService crypto
    ) {

        List<QuestionRow> ordered = questions(questions);

        Map<UUID, QuestionRow> byId = new LinkedHashMap<>();

        for (QuestionRow question : ordered) {
            byId.put(question.questionId(), question);
        }

        /*
         * Ответы вопросов другой версии шаблона в факты не входят: вопросов
         * этой версии у них нет, и их средние не с чем сравнить.
         */
        List<PatientAnswerRow> rows = new ArrayList<>();

        for (PatientAnswerRow row : answers == null ? List.<PatientAnswerRow>of() : answers) {

            if (row != null && row.questionId() != null && byId.containsKey(row.questionId())) {
                rows.add(row);
            }
        }

        rows.sort(Comparator.comparing(
                PatientSurveyFacts::answeredAt, Comparator.nullsLast(Comparator.naturalOrder())));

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

            LocalDate day = day(row, zone);

            if (day == null) {
                continue;
            }

            start = start == null || day.isBefore(start) ? day : start;
            end = end == null || day.isAfter(end) ? day : end;
        }

        List<PatientInstanceRow> allInstances = instances == null ? List.of() : instances;

        int completed = 0;
        int versionInstances = 0;

        for (PatientInstanceRow instance : allInstances) {

            if (instance == null) {
                continue;
            }

            if ("completed".equalsIgnoreCase(instance.status())) {
                completed++;
            }

            if (publishedVersionId != null && publishedVersionId.equals(instance.versionId())) {
                versionInstances++;
            }
        }

        int answeredQuestions = 0;
        List<QuestionTrend> trends = new ArrayList<>();

        for (QuestionRow question : ordered) {

            List<PatientAnswerRow> questionRows = byQuestion.get(question.questionId());

            if (questionRows.isEmpty()) {
                continue;
            }

            answeredQuestions++;

            trends.add(trend(question, questionRows, start, end, versionInstances, zone, crypto));
        }

        List<Coincidence> coincidences = coincidences(ordered, byQuestion, trends, zone, crypto);

        PatientProfile patient = profile(birthday, profile, diseases, today, crypto);

        List<DiseaseLink> diseaseLinks = diseaseLinks(patient, trends);

        return new Facts(
                patient,
                allInstances.size(),
                completed,
                rows.size(),
                answeredQuestions,
                ordered.size(),
                start,
                end,
                trends,
                coincidences,
                diseaseLinks
        );
    }

    /** Вопросы версии: не больше {@value #MAX_QUESTIONS}, в порядке анкеты. */
    private static List<QuestionRow> questions(List<QuestionRow> questions) {

        if (questions == null || questions.isEmpty()) {
            return List.of();
        }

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

    // ── Профиль пациента ────────────────────────────────────────────

    /**
     * Профиль: возраст, заболевания, факт аллергий, город.
     *
     * Возраст берётся из даты рождения (точнее), иначе из ручного поля
     * {@code users.patient_profiles.age} (оно зашифровано — расшифровка тем же
     * хелпером, что у ответов), иначе «неизвестен».
     *
     * <p>Метод package-private: тот же профиль нужен общему разбору пациента
     * по всем опросам ({@link PatientAllSurveysFacts}) — второй копии
     * расшифровки возраста и правил «что из профиля не ПДн» быть не должно.
     */
    static PatientProfile profile(
            PatientBirthdayRow birthday,
            PatientProfileRow profile,
            List<PatientDiseaseRow> diseases,
            LocalDate today,
            CryptoService crypto
    ) {

        Integer age = null;

        if (birthday != null && birthday.birthday() != null && today != null
                && !birthday.birthday().isAfter(today)) {

            int years = Period.between(birthday.birthday(), today).getYears();

            if (years >= 0 && years <= PatientAggregator.MAX_AGE_YEARS) {
                age = years;
            }
        }

        if (age == null && profile != null) {
            age = PatientAggregator.ageYears(profile.age(), crypto);
        }

        Set<String> labels = new LinkedHashSet<>();

        for (PatientDiseaseRow row : diseases == null ? List.<PatientDiseaseRow>of() : diseases) {

            String label = PatientAggregator.diseaseLabel(row, crypto);

            if (label != null) {
                labels.add(label);
            }
        }

        List<String> normalized = new ArrayList<>(labels);

        if (normalized.size() > MAX_DISEASES) {
            normalized = normalized.subList(0, MAX_DISEASES);
        }

        boolean allergies = profile != null
                && notBlank(SurveyAnswerValues.plainText(profile.allergies(), crypto));

        String place = profile == null
                ? null
                : SurveyAnswerValues.plainText(profile.placeOfInhabit(), crypto);

        boolean placeFilled = notBlank(place);

        return new PatientProfile(
                age,
                List.copyOf(normalized),
                allergies,
                placeFilled,
                placeFilled ? placeLabel(place) : null
        );
    }

    /**
     * Строка города, пригодная для промпта: {@code null} — значение не похоже
     * на название населённого пункта (адрес, цифры, слишком длинное), и
     * передаётся только факт «указан».
     */
    private static String placeLabel(String value) {

        String cleaned = value.trim().replaceAll("\\s+", " ");

        if (cleaned.isEmpty() || cleaned.length() > MAX_PLACE_LENGTH) {
            return null;
        }

        if (cleaned.codePoints().anyMatch(Character::isDigit)) {
            return null;
        }

        for (int index = 0; index < ADDRESS_CHARS.length(); index++) {

            if (cleaned.indexOf(ADDRESS_CHARS.charAt(index)) >= 0) {
                return null;
            }
        }

        return cleaned;
    }

    // ── Динамика по вопросу ─────────────────────────────────────────

    /**
     * Один вопрос: вид (среднее / доля «Да» / число ответов), значения по
     * дням, «было → стало», пропуски, тренд.
     *
     * <p>Вид считается здесь, а не по типу вопроса: «Да/Нет» — это и
     * {@code yes_no}, и обычный выбор с вариантом «Да» (так рисует конструктор).
     * Поэтому {@code yes_share} появляется ровно тогда, когда среди ответов
     * есть подпись «Да» (или вопрос помечен как {@code yes_no}).
     */
    private static QuestionTrend trend(
            QuestionRow question,
            List<PatientAnswerRow> rows,
            LocalDate start,
            LocalDate end,
            int versionInstances,
            ZoneId zone,
            CryptoService crypto
    ) {

        String kind = kind(question, rows, crypto);
        List<DayValue> days = days(question, rows, kind, zone, crypto);

        List<Double> numeric = new ArrayList<>();
        int numericAnswers = 0;
        int labelAnswers = 0;
        int yes = 0;

        for (PatientAnswerRow row : rows) {

            if (SurveyFacts.KIND_AVERAGE.equals(kind)) {

                Double value = SurveyFacts.numericValue(row, crypto);

                if (value != null) {
                    numeric.add(value);
                    numericAnswers++;
                }
            }

            if (SurveyFacts.KIND_YES_SHARE.equals(kind)) {

                List<String> labels = labels(row, crypto);

                if (!labels.isEmpty()) {
                    labelAnswers++;

                    if (hasYes(labels)) {
                        yes++;
                    }
                }
            }
        }

        Double average = numericAnswers == 0 ? null : round1(average(numeric));
        Double yesShare = labelAnswers == 0 ? null : round1(yes * 100d / labelAnswers);

        SurveyFacts.Halves halves = halves(question, kind, rows, start, end, zone, crypto);

        Trend trend = slope(kind, days);

        return new QuestionTrend(
                question.questionCode(),
                question.text(),
                question.normalizedType(),
                kind,
                rows.size(),
                Math.max(0, versionInstances - rows.size()),
                average,
                yesShare,
                List.copyOf(days),
                halves,
                trend.direction(),
                trend.perDay()
        );
    }

    /**
     * Вид вопроса для фактов: average | yes_share | counts.
     *
     * <p>«Да/Нет» — это и {@code yes_no}, и обычный выбор с вариантом «Да» (так
     * рисует конструктор), поэтому {@code yes_share} появляется по подписи
     * «Да» среди ответов — но только у вопросов с вариантами
     * ({@link SurveyAnswerValues#DISTRIBUTION_TYPES}). У свободного текста
     * подписи нет: он не может стать «долей «Да»», а его содержимое в факты не
     * попадает вовсе.
     */
    private static String kind(QuestionRow question, List<PatientAnswerRow> rows, CryptoService crypto) {

        if (isNumeric(question)) {
            return SurveyFacts.KIND_AVERAGE;
        }

        if ("yes_no".equals(question.normalizedType())) {
            return SurveyFacts.KIND_YES_SHARE;
        }

        if (!isDistribution(question)) {
            return SurveyFacts.KIND_COUNTS;
        }

        for (PatientAnswerRow row : rows) {

            if (hasYes(labels(row, crypto))) {
                return SurveyFacts.KIND_YES_SHARE;
            }
        }

        return SurveyFacts.KIND_COUNTS;
    }

    /** Значения по дням (только дни с ответами, по возрастанию даты). */
    private static List<DayValue> days(
            QuestionRow question,
            List<PatientAnswerRow> rows,
            String kind,
            ZoneId zone,
            CryptoService crypto
    ) {

        Map<LocalDate, List<PatientAnswerRow>> byDay = new LinkedHashMap<>();

        for (PatientAnswerRow row : rows) {

            LocalDate day = day(row, zone);

            if (day != null) {
                byDay.computeIfAbsent(day, ignored -> new ArrayList<>()).add(row);
            }
        }

        List<LocalDate> dates = new ArrayList<>(byDay.keySet());
        dates.sort(Comparator.naturalOrder());

        List<DayValue> result = new ArrayList<>(dates.size());

        for (LocalDate date : dates) {

            List<PatientAnswerRow> dayRows = byDay.get(date);

            Double average = null;
            Double yesShare = null;

            if (SurveyFacts.KIND_AVERAGE.equals(kind)) {

                List<Double> values = new ArrayList<>();

                for (PatientAnswerRow row : dayRows) {

                    Double value = SurveyFacts.numericValue(row, crypto);

                    if (value != null) {
                        values.add(value);
                    }
                }

                average = values.isEmpty() ? null : round1(average(values));
            }

            if (SurveyFacts.KIND_YES_SHARE.equals(kind)) {

                int answered = 0;
                int yes = 0;

                for (PatientAnswerRow row : dayRows) {

                    List<String> labels = labels(row, crypto);

                    if (labels.isEmpty()) {
                        continue;
                    }

                    answered++;

                    if (hasYes(labels)) {
                        yes++;
                    }
                }

                yesShare = answered == 0 ? null : round1(yes * 100d / answered);
            }

            result.add(new DayValue(
                    date,
                    dayRows.size(),
                    average,
                    yesShare,
                    isDistribution(question)
                            ? distribution(dayRows, crypto)
                            : List.of()
            ));
        }

        return result;
    }

    /** Распределение подписей за день: в порядке первого появления. */
    private static List<LabelCount> distribution(List<PatientAnswerRow> rows, CryptoService crypto) {

        Map<String, Integer> counts = new LinkedHashMap<>();

        for (PatientAnswerRow row : rows) {
            for (String label : labels(row, crypto)) {
                counts.merge(label, 1, Integer::sum);
            }
        }

        List<LabelCount> result = new ArrayList<>(counts.size());

        counts.forEach((label, count) -> result.add(new LabelCount(label, count)));

        return result;
    }

    /**
     * Сравнение первой и второй половины периода — «было → стало».
     *
     * Период — от первого до последнего дня с ответами (по всем вопросам),
     * середина делится пополам; при нечётном числе дней середина входит в
     * первую половину. Меньше {@value #MIN_GROUP_ANSWERS} в любой половине —
     * сравнения нет: разница по одному ответу ничего не значит.
     */
    private static SurveyFacts.Halves halves(
            QuestionRow question,
            String kind,
            List<PatientAnswerRow> rows,
            LocalDate start,
            LocalDate end,
            ZoneId zone,
            CryptoService crypto
    ) {

        if (start == null || end == null || !start.isBefore(end)) {
            return null;
        }

        LocalDate middle = start.plusDays(ChronoUnit.DAYS.between(start, end) / 2);

        List<PatientAnswerRow> first = new ArrayList<>();
        List<PatientAnswerRow> second = new ArrayList<>();

        for (PatientAnswerRow row : rows) {

            LocalDate day = day(row, zone);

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

        if (SurveyFacts.KIND_AVERAGE.equals(kind)) {

            Double firstAverage = averageOf(first, crypto);
            Double secondAverage = averageOf(second, crypto);

            if (firstAverage == null || secondAverage == null) {
                return null;
            }

            return new SurveyFacts.Halves(question.questionCode(), kind,
                    first.size(), second.size(), firstAverage, secondAverage);
        }

        if (SurveyFacts.KIND_YES_SHARE.equals(kind)) {

            Double firstShare = yesShare(first, crypto);
            Double secondShare = yesShare(second, crypto);

            if (firstShare != null && secondShare != null) {
                return new SurveyFacts.Halves(question.questionCode(), kind,
                        first.size(), second.size(), firstShare, secondShare);
            }
        }

        return new SurveyFacts.Halves(question.questionCode(), SurveyFacts.KIND_COUNTS,
                first.size(), second.size(), null, null);
    }

    // ── Тренд ───────────────────────────────────────────────────────

    /**
     * Наклон по дням: метод наименьших квадратов по точкам «день с ответами →
     * значение дня». Считается только для среднего и доли «Да»: у одного
     * пациента число ответов в день — это 0/1, «тренд» по нему бессмыслен.
     *
     * <p>Направление определяется по полному изменению за период
     * ({@code наклон × длина периода}), округлённому до одного знака: наклон
     * 0,04 в день при двух неделях — это +0,6 за период, то есть рост, а не
     * «без изменений».
     */
    private static Trend slope(String kind, List<DayValue> days) {

        if (SurveyFacts.KIND_COUNTS.equals(kind)) {
            return new Trend(null, TREND_NOT_APPLICABLE);
        }

        boolean numeric = SurveyFacts.KIND_AVERAGE.equals(kind);

        List<LocalDate> dates = new ArrayList<>();
        List<Double> values = new ArrayList<>();

        for (DayValue day : days) {

            Double value = numeric ? day.average() : day.yesShare();

            if (value != null) {
                dates.add(day.date());
                values.add(value);
            }
        }

        if (dates.size() < 2) {
            return new Trend(null, TREND_UNKNOWN);
        }

        LocalDate first = dates.get(0);

        double meanX = 0;
        double meanY = 0;

        for (int index = 0; index < dates.size(); index++) {
            meanX += ChronoUnit.DAYS.between(first, dates.get(index));
            meanY += values.get(index);
        }

        meanX /= dates.size();
        meanY /= dates.size();

        double numerator = 0;
        double denominator = 0;

        for (int index = 0; index < dates.size(); index++) {

            double x = ChronoUnit.DAYS.between(first, dates.get(index));
            numerator += (x - meanX) * (values.get(index) - meanY);
            denominator += (x - meanX) * (x - meanX);
        }

        if (denominator == 0) {
            return new Trend(null, TREND_UNKNOWN);
        }

        double perDay = numerator / denominator;

        double span = ChronoUnit.DAYS.between(first, dates.get(dates.size() - 1));
        double total = round1(perDay * span);

        String direction;

        if (total > 0) {
            direction = SurveyFacts.DIRECTION_UP;
        } else if (total < 0) {
            direction = SurveyFacts.DIRECTION_DOWN;
        } else {
            direction = SurveyFacts.DIRECTION_FLAT;
        }

        return new Trend(round2(perDay), direction);
    }

    // ── Совпадения по дням ──────────────────────────────────────────

    /**
     * «В дни, когда головная боль = «Да», усталость в среднем выше на 1,2
     * балла».
     *
     * <p>Для каждой пары «вопрос с «Да» × числовой вопрос» дни делятся на две
     * группы: в дни с «Да» и в дни, когда на вопрос ответили «не Да» (например,
     * «Нет»). Дни, когда вопрос с «Да» не отвечен, не входят <b>ни в одну</b>
     * группу: «не отвечено» — это не «Нет», и приписывать его второй группе
     * значило бы выдумывать данные. В обеих группах должен быть хотя бы один
     * ответ — при одном пациенте двух ответов часто не набирается, а числа
     * реальные, и число ответов печатается рядом.
     */
    private static List<Coincidence> coincidences(
            List<QuestionRow> questions,
            Map<UUID, List<PatientAnswerRow>> byQuestion,
            List<QuestionTrend> trends,
            ZoneId zone,
            CryptoService crypto
    ) {

        Map<String, List<PatientAnswerRow>> rowsByCode = new LinkedHashMap<>();

        for (QuestionRow question : questions) {
            rowsByCode.put(question.questionCode(), byQuestion.get(question.questionId()));
        }

        List<String> yesQuestions = new ArrayList<>();
        List<String> numericQuestions = new ArrayList<>();

        for (QuestionTrend trend : trends) {

            if (SurveyFacts.KIND_YES_SHARE.equals(trend.kind())) {
                yesQuestions.add(trend.questionCode());
            } else if (SurveyFacts.KIND_AVERAGE.equals(trend.kind())) {
                numericQuestions.add(trend.questionCode());
            }
        }

        List<Coincidence> result = new ArrayList<>();

        for (String yesCode : yesQuestions) {

            Map<LocalDate, Boolean> yesDays = yesDays(rowsByCode.get(yesCode), zone, crypto);

            if (yesDays.isEmpty()) {
                continue;
            }

            for (String numericCode : numericQuestions) {

                if (result.size() >= MAX_COINCIDENCES) {
                    return result;
                }

                Coincidence coincidence = coincidence(
                        yesCode, numericCode, yesDays, rowsByCode.get(numericCode), zone, crypto);

                if (coincidence != null) {
                    result.add(coincidence);
                }
            }
        }

        return result;
    }

    /** День → был ли в этот день ответ «Да». */
    private static Map<LocalDate, Boolean> yesDays(
            List<PatientAnswerRow> rows,
            ZoneId zone,
            CryptoService crypto
    ) {

        Map<LocalDate, Boolean> result = new LinkedHashMap<>();

        if (rows == null) {
            return result;
        }

        for (PatientAnswerRow row : rows) {

            LocalDate day = day(row, zone);

            if (day == null) {
                continue;
            }

            boolean yes = hasYes(labels(row, crypto));

            result.merge(day, yes, (before, current) -> before || current);
        }

        return result;
    }

    /**
     * Одна пара «вопрос с «Да» × числовой вопрос»: средние в дни с «Да» и в
     * остальные отвеченные дни. {@code null} — одной из групп нет.
     */
    private static Coincidence coincidence(
            String yesCode,
            String numericCode,
            Map<LocalDate, Boolean> yesDays,
            List<PatientAnswerRow> numericRows,
            ZoneId zone,
            CryptoService crypto
    ) {

        if (numericRows == null) {
            return null;
        }

        List<Double> with = new ArrayList<>();
        List<Double> without = new ArrayList<>();

        for (PatientAnswerRow row : numericRows) {

            LocalDate day = day(row, zone);

            if (day == null) {
                continue;
            }

            Boolean yes = yesDays.get(day);

            if (yes == null) {
                continue;
            }

            Double value = SurveyFacts.numericValue(row, crypto);

            if (value == null) {
                continue;
            }

            if (yes) {
                with.add(value);
            } else {
                without.add(value);
            }
        }

        if (with.isEmpty() || without.isEmpty()) {
            return null;
        }

        return new Coincidence(
                yesCode,
                numericCode,
                round1(average(with)),
                with.size(),
                round1(average(without)),
                without.size()
        );
    }

    // ── Заболевания пациента ────────────────────────────────────────

    /**
     * «У пациента гипертония; средняя интенсивность боли 5,1» — средние
     * числовых вопросов рядом с ярлыками заболеваний из профиля.
     *
     * <p>Связь односторонняя: заболевания берутся из профиля пациента, а не
     * вычисляются по ответам — выводить диагноз из опроса нельзя.
     */
    private static List<DiseaseLink> diseaseLinks(PatientProfile patient, List<QuestionTrend> trends) {

        if (patient == null || patient.diseases().isEmpty()) {
            return List.of();
        }

        List<DiseaseLink> result = new ArrayList<>();

        for (QuestionTrend trend : trends) {

            if (!SurveyFacts.KIND_AVERAGE.equals(trend.kind()) || trend.average() == null) {
                continue;
            }

            for (String disease : patient.diseases()) {

                if (result.size() >= MAX_DISEASE_LINKS) {
                    return result;
                }

                result.add(new DiseaseLink(
                        disease, trend.questionCode(), trend.average(), trend.answers()));
            }
        }

        return result;
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** Подписи ответа: для множественного выбора — несколько через «;». */
    private static List<String> labels(PatientAnswerRow row, CryptoService crypto) {

        String plain = SurveyAnswerValues.plainText(row.valueText(), crypto);

        if (plain == null || plain.isBlank()) {
            return List.of();
        }

        return SurveyAnswerValues.splitMultiple(plain);
    }

    /** Есть ли среди подписей «Да» (регистр, «ё» и пробелы не важны). */
    private static boolean hasYes(List<String> labels) {

        for (String label : labels) {
            if (YES_LABELS.contains(normalize(label))) {
                return true;
            }
        }

        return false;
    }

    private static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    /** Среднее числовых ответов; {@code null} — чисел нет. */
    private static Double averageOf(List<PatientAnswerRow> rows, CryptoService crypto) {

        List<Double> values = new ArrayList<>();

        for (PatientAnswerRow row : rows) {

            Double value = SurveyFacts.numericValue(row, crypto);

            if (value != null) {
                values.add(value);
            }
        }

        return values.isEmpty() ? null : round1(average(values));
    }

    /** Доля «Да» в ответах, процентов 0…100; {@code null} — подписей нет. */
    private static Double yesShare(List<PatientAnswerRow> rows, CryptoService crypto) {

        int answered = 0;
        int yes = 0;

        for (PatientAnswerRow row : rows) {

            List<String> labels = labels(row, crypto);

            if (labels.isEmpty()) {
                continue;
            }

            answered++;

            if (hasYes(labels)) {
                yes++;
            }
        }

        return answered == 0 ? null : round1(yes * 100d / answered);
    }

    private static double average(List<Double> values) {

        double sum = 0;

        for (Double value : values) {
            sum += value;
        }

        return sum / values.size();
    }

    private static boolean isNumeric(QuestionRow question) {
        return SurveyAnswerValues.NUMERIC_TYPES.contains(question.normalizedType());
    }

    /**
     * Вопрос с вариантами: только для них подписи ответа — это варианты, а не
     * свободный текст пациента ({@link SurveyAnswerValues#DISTRIBUTION_TYPES}).
     */
    private static boolean isDistribution(QuestionRow question) {
        return SurveyAnswerValues.DISTRIBUTION_TYPES.contains(question.normalizedType());
    }

    /** День ответа в зоне расписания; {@code null} — времени ответа нет. */
    private static LocalDate day(PatientAnswerRow row, ZoneId zone) {

        if (row == null || row.answeredAt() == null) {
            return null;
        }

        return zone == null
                ? row.answeredAt().toLocalDate()
                : row.answeredAt().atZoneSameInstant(zone).toLocalDate();
    }

    private static java.time.OffsetDateTime answeredAt(PatientAnswerRow row) {
        return row == null ? null : row.answeredAt();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static double round1(double value) {
        return SurveyUsageMath.round1(value);
    }

    private static double round2(double value) {
        return Math.round(value * 100d) / 100d;
    }

    /**
     * Факты по одному пациенту.
     *
     * @param patient          профиль пациента (возраст, заболевания, факты
     *                         профиля);
     * @param instances        прохождений опроса этим пациентом (состоявшихся);
     * @param completed        из них завершено;
     * @param answers          ответов на вопросы последней опубликованной версии;
     * @param answeredQuestions вопросов с ответами (из показанных);
     * @param totalQuestions   вопросов в последней опубликованной версии
     *                         (в пределах {@value #MAX_QUESTIONS});
     * @param periodStart      первый день с ответами; {@code null} — ответов нет;
     * @param periodEnd        последний день с ответами;
     * @param questions        динамика по вопросам (только вопросы с ответами;
     *                         вопросы, на которые пациент не ответил ни разу, в
     *                         динамику не попадают — их видно по
     *                         {@code answeredQuestions} из {@code totalQuestions});
     * @param coincidences     совпадения «день с «Да» → среднее числового вопроса»;
     * @param diseaseLinks     «заболевание пациента → среднее вопроса».
     */
    public record Facts(
            PatientProfile patient,
            int instances,
            int completed,
            int answers,
            int answeredQuestions,
            int totalQuestions,
            LocalDate periodStart,
            LocalDate periodEnd,
            List<QuestionTrend> questions,
            List<Coincidence> coincidences,
            List<DiseaseLink> diseaseLinks
    ) {

        public Facts {
            patient = patient == null ? PatientProfile.empty() : patient;
            questions = questions == null ? List.of() : List.copyOf(questions);
            coincidences = coincidences == null ? List.of() : List.copyOf(coincidences);
            diseaseLinks = diseaseLinks == null ? List.of() : List.copyOf(diseaseLinks);
        }

        /** Данных нет вовсе: разбирать нечего, модель не вызывается. */
        public static Facts empty() {
            return new Facts(
                    PatientProfile.empty(), 0, 0, 0, 0, 0, null, null,
                    List.of(), List.of(), List.of());
        }

        /** true — у пациента нет ни одного ответа по актуальной версии. */
        public boolean isEmpty() {
            return answers == 0;
        }

        /** Есть ли посчитанные совпадения или связи с заболеваниями. */
        public boolean hasLinks() {
            return !coincidences.isEmpty() || !diseaseLinks.isEmpty();
        }
    }

    /**
     * Профиль пациента в объёме, допустимом для промпта.
     *
     * @param ageYears        возраст в годах; {@code null} — нет данных;
     * @param diseases        нормализованные ярлыки заболеваний (без дублей);
     * @param allergiesFilled заполнено ли поле аллергий (текст не передаётся);
     * @param placeFilled     заполнено ли поле места проживания;
     * @param place           название населённого пункта, если оно похоже на
     *                        город; {@code null} — только факт «указан».
     */
    public record PatientProfile(
            Integer ageYears,
            List<String> diseases,
            boolean allergiesFilled,
            boolean placeFilled,
            String place
    ) {

        public PatientProfile {
            diseases = diseases == null ? List.of() : List.copyOf(diseases);
        }

        /** Профиля нет: все поля пусты. */
        public static PatientProfile empty() {
            return new PatientProfile(null, List.of(), false, false, null);
        }

        /** Возраст для заголовка: «45» или «неизвестен». */
        public String ageLabel() {
            return ageYears == null ? "неизвестен" : Integer.toString(ageYears);
        }
    }

    /**
     * Динамика одного вопроса у одного пациента.
     *
     * @param questionCode код вопроса ({@code Q3});
     * @param questionText текст вопроса;
     * @param type         тип из реестра;
     * @param kind         average | yes_share | counts ({@link SurveyFacts});
     * @param answers      сколько ответов на вопрос;
     * @param missed       в скольких прохождениях последней версии вопрос не
     *                     отвечен (ветвление, адаптивный набор, пропуск);
     * @param average      среднее числовых ответов; {@code null} — не числовой;
     * @param yesShare     доля «Да», %; {@code null} — подписей «Да» нет;
     * @param days         значения по дням (только дни с ответами);
     * @param halves       сравнение полупериодов; {@code null} — сравнивать
     *                     нечего;
     * @param trend        направление тренда: рост / снижение / без изменений /
     *                     недостаточно точек / не считается;
     * @param trendPerDay  наклон, единиц в день; {@code null} — не считается.
     */
    public record QuestionTrend(
            String questionCode,
            String questionText,
            String type,
            String kind,
            int answers,
            int missed,
            Double average,
            Double yesShare,
            List<DayValue> days,
            SurveyFacts.Halves halves,
            String trend,
            Double trendPerDay
    ) {

        public QuestionTrend {
            days = days == null ? List.of() : List.copyOf(days);
        }
    }

    /**
     * Значения одного дня.
     *
     * @param date         день (в зоне расписания);
     * @param answers      ответов в этот день;
     * @param average      среднее числовых ответов; {@code null} — чисел нет;
     * @param yesShare     доля «Да», %; {@code null} — подписей «Да» нет;
     * @param distribution распределение по подписям за день (для вариантов).
     */
    public record DayValue(
            LocalDate date,
            int answers,
            Double average,
            Double yesShare,
            List<LabelCount> distribution
    ) {

        public DayValue {
            distribution = distribution == null ? List.of() : List.copyOf(distribution);
        }
    }

    /**
     * Подпись варианта и сколько раз выбрана за день.
     *
     * @param label подпись варианта;
     * @param count сколько ответов выбрали её.
     */
    public record LabelCount(String label, int count) {
    }

    /**
     * Совпадение по дням: вопрос с «Да» и числовой вопрос.
     *
     * @param yesQuestionCode     код вопроса с «Да»;
     * @param numericQuestionCode код числового вопроса;
     * @param withAverage         среднее числового вопроса в дни с «Да»;
     * @param withAnswers         ответов в дни с «Да»;
     * @param otherAverage        среднее в отвеченные дни без «Да»;
     * @param otherAnswers        ответов в этих днях.
     */
    public record Coincidence(
            String yesQuestionCode,
            String numericQuestionCode,
            double withAverage,
            int withAnswers,
            double otherAverage,
            int otherAnswers
    ) {

        /** Разница «в дни с Да» − «в остальные дни»; «+» — в дни с «Да» выше. */
        public double delta() {
            return round1(withAverage - otherAverage);
        }
    }

    /**
     * «Заболевание пациента → среднее числового вопроса».
     *
     * @param disease      ярлык заболевания из профиля;
     * @param questionCode код числового вопроса;
     * @param average      среднее ответов пациента по этому вопросу;
     * @param answers      сколько ответов.
     */
    public record DiseaseLink(String disease, String questionCode, double average, int answers) {
    }

    /** Тренд: наклон в день и направление словами. */
    private record Trend(Double perDay, String direction) {
    }
}
