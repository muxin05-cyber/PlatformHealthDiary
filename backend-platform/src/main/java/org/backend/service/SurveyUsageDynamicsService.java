package org.backend.service;

import org.backend.dto.QuestionDynamicsDto;
import org.backend.exception.ApiErrors;
import org.backend.repository.SurveyAnalyticsRepository;
import org.backend.repository.SurveyAnalyticsRepository.QuestionRow;
import org.backend.repository.SurveyUsageRepository;
import org.backend.repository.SurveyUsageRepository.AnswerRow;
import org.backend.repository.SurveyUsageRepository.SurveyRow;
import org.backend.security.CryptoService;
import org.backend.time.ScheduleTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Динамика ответов на один вопрос опроса — данные для графика
 * ({@code GET /api/analytics/surveys/{templateId}/questions/{questionCode}/dynamics}).
 *
 * <h2>Доступ</h2>
 *
 * Закрыт ролью кабинета ({@link SurveyAccessGuard#requireAnalyticsRole}:
 * clinician / survey_architect / admin или superadmin). Владение шаблоном не
 * требуется: экран аналитики — это кабинет, а не карточка автора, и цифры в
 * нём те же, что в «Аналитике использования» (её отчёт для владельца
 * строится по всем респондентам). Персональных данных в ответе нет: только
 * количество и средние.
 *
 * <h2>Какие ответы и за какие дни</h2>
 *
 * <p><b>Те же правила, что у {@link SurveyUsageAnalyticsService}:</b>
 *
 * <ul>
 *   <li>учитываются только состоявшиеся прохождения —
 *       {@code started_at <= now()} (запланированные на будущее экземпляры
 *       невидимы);</li>
 *   <li>на вопрос каждого прохождения берётся последний ответ
 *       ({@code DISTINCT ON (instance_question_id)}), поэтому перезаписанный
 *       ответ не считается дважды;</li>
 *   <li>статус {@code completed} <b>не</b> обязателен: та же аналитика
 *       считает и ответы из незавершённых прохождений, и скрывать их в
 *       графике значило бы расходиться с блоком распределений на том же
 *       экране;</li>
 *   <li>день ответа — дата в зоне расписания ({@link ScheduleTime}): ответ в
 *       00:30 по Москве не уезжает во «вчера».</li>
 * </ul>
 *
 * <p><b>Окно.</b> Ровно {@code days} точек, включая сегодняшнюю: дни без
 * ответов приходят с нулями (и {@code average = null}), ось дат не «дырявая».
 * Ответ за пределами окна в сумму не входит — окно считается по времени
 * ответа, а не по времени начала прохождения.
 *
 * <p><b>Типы.</b> {@code choice}/{@code yesno}/{@code multiple} — серии по
 * вариантам (для yesno без вариантов в БД подписи «Да»/«Нет», как в
 * рантайме пациента); {@code scale}/{@code number} — среднее по дням;
 * {@code text} и всё неизвестное — только количество ответов, без серий и
 * без статистики.
 */
@Service
public class SurveyUsageDynamicsService {

    /** Минимальное окно: меньше недели — не ряд, а точки. */
    public static final int MIN_DAYS = 7;

    /** Максимальное окно: больше квартала — уже «вся история», а не динамика. */
    public static final int MAX_DAYS = 90;

    /** Окно по умолчанию, как в графике «Аналитики использования». */
    public static final int DEFAULT_DAYS = 30;

    /** Нормализованные виды вопроса для клиента. */
    public static final String KIND_CHOICE = "choice";
    public static final String KIND_MULTIPLE = "multiple";
    public static final String KIND_SCALE = "scale";
    public static final String KIND_NUMBER = "number";
    public static final String KIND_TEXT = "text";
    public static final String KIND_YES_NO = "yesno";

    private final SurveyUsageRepository usageRepository;
    private final SurveyAnalyticsRepository analyticsRepository;
    private final SurveyAccessGuard accessGuard;
    private final ScheduleTime scheduleTime;
    private final CryptoService crypto;

    public SurveyUsageDynamicsService(
            SurveyUsageRepository usageRepository,
            SurveyAnalyticsRepository analyticsRepository,
            SurveyAccessGuard accessGuard,
            ScheduleTime scheduleTime,
            CryptoService crypto
    ) {
        this.usageRepository = usageRepository;
        this.analyticsRepository = analyticsRepository;
        this.accessGuard = accessGuard;
        this.scheduleTime = scheduleTime;
        this.crypto = crypto;
    }

    /**
     * Динамика ответов на вопрос за последние {@code days} дней.
     *
     * @param accountId    аккаунт из токена (роль кабинета обязательна);
     * @param templateId   опрос из пути;
     * @param questionCode код вопроса ({@code Q3}), UUID вопроса версии
     *                     ({@code survey_template_questions.id}) <b>или</b>
     *                     UUID вопроса прохождения
     *                     ({@code survey_instance_questions.id}): кабинет
     *                     присылает то, что знает его экран;
     * @param days         окно 7…90; {@code null} — {@value #DEFAULT_DAYS}
     * @throws org.backend.exception.ApiException 403 — нет роли кабинета,
     *                                            404 — опроса или вопроса
     *                                            нет, 400 — окно вне 7…90
     */
    @Transactional(readOnly = true)
    public QuestionDynamicsDto dynamics(
            UUID accountId,
            UUID templateId,
            String questionCode,
            Integer days
    ) {

        accessGuard.requireAnalyticsRole(accountId);

        int window = resolveDays(days);

        SurveyRow survey = usageRepository.findSurvey(templateId)
                .orElseThrow(() -> ApiErrors.notFound(ApiErrors.SURVEY_NOT_FOUND));

        // У черновика опубликованной версии нет: проходить его нельзя, и
        // ответов у него быть не может. Это 404, а не пустой график — «вопроса
        // нет» точнее, чем «вопрос есть, ответов ноль».
        QuestionRow question = findQuestion(templateId, survey.versionId(), questionCode)
                .orElseThrow(() -> ApiErrors.notFound(ApiErrors.QUESTION_NOT_FOUND));

        return build(question, window);
    }

    /**
     * Вопрос по ключу из пути — три способа адресации по порядку:
     * код ({@code Q3}) → {@code template_question_id} →
     * {@code survey_instance_questions.id}.
     *
     * <p>Порядок именно такой, потому что он от самого узкого к самому
     * широкому:
     *
     * <ol>
     *   <li><b>код</b> — штатный способ конструктора; коды внутри версии
     *       уникальны, сравнение без учёта регистра;</li>
     *   <li><b>UUID вопроса версии</b> — его знает часть экранов
     *       веб-аналитики; поиск ограничен опубликованной версией, чтобы
     *       чужой идентификатор не открывал ответы другого шаблона;</li>
     *   <li><b>UUID вопроса прохождения</b> — его присылает кабинет
     *       (это {@code answers.instance_question_id}). Строка вопроса
     *       прохождения хранит {@code template_question_id}, поэтому дальше
     *       работа идёт по вопросу версии; проверка — по шаблону, а не по
     *       версии: прохождение остаётся с вопросами той версии, на которой
     *       началось.</li>
     * </ol>
     *
     * <p>Варианты различаются последовательными запросами, а не «угадыванием»
     * по формату: все три идентификатора — обычные UUID, и отличить их можно
     * только по таблице, где они нашлись. 404 — лишь если не нашлось ни
     * одного.
     */
    private Optional<QuestionRow> findQuestion(UUID templateId, UUID versionId, String key) {

        if (key == null || key.isBlank()) {
            return Optional.empty();
        }

        Optional<QuestionRow> byCode = analyticsRepository.findQuestionByCode(versionId, key);

        if (byCode.isPresent()) {
            return byCode;
        }

        Optional<UUID> questionId = parseUuid(key.trim());

        if (questionId.isEmpty()) {
            return Optional.empty();
        }

        Optional<QuestionRow> byTemplateQuestion =
                analyticsRepository.findQuestionById(versionId, questionId.get());

        if (byTemplateQuestion.isPresent()) {
            return byTemplateQuestion;
        }

        return analyticsRepository.findQuestionByInstanceQuestionId(templateId, questionId.get());
    }

    /** UUID из строки пути; {@code null} — это не UUID (то есть код). */
    static Optional<UUID> parseUuid(String value) {

        try {
            return Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Проверка и нормализация окна: 7…90, по умолчанию 30. */
    static int resolveDays(Integer days) {

        if (days == null) {
            return DEFAULT_DAYS;
        }

        if (days < MIN_DAYS || days > MAX_DAYS) {
            throw ApiErrors.badRequest(
                    "Параметр days должен быть от " + MIN_DAYS + " до " + MAX_DAYS
            );
        }

        return days;
    }

    /**
     * Сборка графика: точки дней и серии вариантов.
     *
     * <p>Вынесено отдельным методом, чтобы ИИ-разбор
     * ({@link SurveyAiAnalysisService}) получал тот же ряд, не повторяя
     * проверки доступа и не заводя второй вариант «как считать день»:
     * график и промпт модели считают одинаково.
     */
    QuestionDynamicsDto build(QuestionRow question, int days) {

        LocalDate from = scheduleTime.today().minusDays(days - 1L);

        OffsetDateTime fromMoment = from.atStartOfDay(scheduleTime.zone()).toOffsetDateTime();
        OffsetDateTime toMoment = from.plusDays(days)
                .atStartOfDay(scheduleTime.zone())
                .toOffsetDateTime();

        List<AnswerRow> answers = analyticsRepository.findQuestionAnswers(
                question.questionId(),
                fromMoment,
                toMoment
        );

        String kind = kindOf(question.type());
        List<String> dates = dates(from, days);

        if (KIND_SCALE.equals(kind) || KIND_NUMBER.equals(kind)) {
            return new QuestionDynamicsDto(
                    question.questionCode(),
                    days,
                    numericBuckets(answers, from, dates),
                    kind,
                    List.of()
            );
        }

        if (KIND_CHOICE.equals(kind) || KIND_MULTIPLE.equals(kind) || KIND_YES_NO.equals(kind)) {
            return new QuestionDynamicsDto(
                    question.questionCode(),
                    days,
                    answerBuckets(answers, from, dates),
                    kind,
                    distributionSeries(question.questionId(), kind, answers, from, dates)
            );
        }

        // text / date / matrix / ranking и всё неизвестное: только «сколько
        // ответов в день», без серий и средних.
        return new QuestionDynamicsDto(
                question.questionCode(),
                days,
                answerBuckets(answers, from, dates),
                KIND_TEXT,
                List.of()
        );
    }

    /** Дни окна по порядку — ось дат, одинаковая у всех опросов. */
    private static List<String> dates(LocalDate from, int days) {

        List<String> dates = new ArrayList<>(days);

        for (int index = 0; index < days; index++) {
            dates.add(from.plusDays(index).toString());
        }

        return dates;
    }

    /** День ответа в зоне расписания → индекс в окне; -1 — вне окна. */
    private int dayIndex(OffsetDateTime answeredAt, LocalDate from, int days) {

        LocalDate date = scheduleTime.dateOf(answeredAt);

        if (date == null || date.isBefore(from)) {
            return -1;
        }

        long index = ChronoUnit.DAYS.between(from, date);

        return index >= days ? -1 : (int) index;
    }

    /** Только количество ответов в день (choice / yesno / multiple / text). */
    private List<QuestionDynamicsDto.Bucket> answerBuckets(
            List<AnswerRow> answers,
            LocalDate from,
            List<String> dates
    ) {

        int[] counts = new int[dates.size()];

        for (AnswerRow answer : answers) {

            int index = dayIndex(answer.answeredAt(), from, dates.size());

            if (index >= 0) {
                counts[index]++;
            }
        }

        List<QuestionDynamicsDto.Bucket> buckets = new ArrayList<>(dates.size());

        for (int index = 0; index < dates.size(); index++) {
            buckets.add(new QuestionDynamicsDto.Bucket(dates.get(index), counts[index], null));
        }

        return buckets;
    }

    /**
     * Количество и среднее по дням для scale / number.
     *
     * <p>{@code answers} — число <b>числовых</b> ответов дня: нераспознанное
     * значение (текст вместо числа) в среднее не входит и счётчик не
     * увеличивает, как и в статистике вопроса у аналитики использования.
     */
    private List<QuestionDynamicsDto.Bucket> numericBuckets(
            List<AnswerRow> answers,
            LocalDate from,
            List<String> dates
    ) {

        double[] sums = new double[dates.size()];
        int[] counts = new int[dates.size()];

        for (AnswerRow answer : answers) {

            Double number = SurveyAnswerValues.parseNumber(SurveyAnswerValues.value(answer, crypto));

            if (number == null) {
                continue;
            }

            int index = dayIndex(answer.answeredAt(), from, dates.size());

            if (index < 0) {
                continue;
            }

            sums[index] += number;
            counts[index]++;
        }

        List<QuestionDynamicsDto.Bucket> buckets = new ArrayList<>(dates.size());

        for (int index = 0; index < dates.size(); index++) {
            Double average = counts[index] == 0
                    ? null
                    : SurveyUsageMath.round1(sums[index] / counts[index]);

            buckets.add(new QuestionDynamicsDto.Bucket(dates.get(index), counts[index], average));
        }

        return buckets;
    }

    /**
     * Серии по вариантам: подписи в порядке анкеты, затем значения, которых
     * среди вариантов нет (их мог прислать клиент).
     *
     * В каждой серии — полный набор дней: нулевые дни не выбрасываются,
     * иначе графики разных вариантов стояли бы на разных осях.
     */
    private List<QuestionDynamicsDto.Series> distributionSeries(
            UUID questionId,
            String kind,
            List<AnswerRow> answers,
            LocalDate from,
            List<String> dates
    ) {

        boolean multiple = KIND_MULTIPLE.equals(kind);

        List<String> labels = new ArrayList<>(
                usageRepository.findOptionLabels(List.of(questionId))
                        .getOrDefault(questionId, List.of())
        );

        if (labels.isEmpty() && KIND_YES_NO.equals(kind)) {
            labels.addAll(SurveyAnswerValues.YES_NO_LABELS);
        }

        Map<String, int[]> counts = new LinkedHashMap<>();

        for (String label : labels) {
            counts.put(label, new int[dates.size()]);
        }

        for (AnswerRow answer : answers) {

            int index = dayIndex(answer.answeredAt(), from, dates.size());

            if (index < 0) {
                continue;
            }

            String value = SurveyAnswerValues.value(answer, crypto);

            List<String> chosen = multiple
                    ? SurveyAnswerValues.splitMultiple(value)
                    : List.of(value);

            for (String label : chosen) {

                if (label.isEmpty()) {
                    continue;
                }

                counts.computeIfAbsent(label, key -> new int[dates.size()])[index]++;
            }
        }

        List<QuestionDynamicsDto.Series> series = new ArrayList<>(counts.size());

        counts.forEach((label, perDay) ->
                series.add(new QuestionDynamicsDto.Series(label, points(dates, perDay)))
        );

        return series;
    }

    private static List<QuestionDynamicsDto.Point> points(List<String> dates, int[] counts) {

        List<QuestionDynamicsDto.Point> points = new ArrayList<>(dates.size());

        for (int index = 0; index < dates.size(); index++) {
            points.add(new QuestionDynamicsDto.Point(dates.get(index), counts[index]));
        }

        return points;
    }

    /** Тип вопроса из реестра → один из шести видов для клиента. */
    static String kindOf(String type) {

        String normalized = SurveyAnswerValues.normalizeType(type);

        return switch (normalized) {
            case "multiple_choice", "multiple" -> KIND_MULTIPLE;
            case "yes_no" -> KIND_YES_NO;
            case "scale" -> KIND_SCALE;
            case "number" -> KIND_NUMBER;
            case "choice", "single_choice", "single", "likert" -> KIND_CHOICE;
            default -> KIND_TEXT;
        };
    }
}
