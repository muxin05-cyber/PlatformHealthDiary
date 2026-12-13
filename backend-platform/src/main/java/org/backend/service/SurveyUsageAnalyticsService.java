package org.backend.service;

import org.backend.dto.SurveyUsageAnalyticsDto;
import org.backend.exception.ApiErrors;
import org.backend.repository.SurveyUsageRepository;
import org.backend.repository.SurveyUsageRepository.AnswerRow;
import org.backend.repository.SurveyUsageRepository.InstanceRow;
import org.backend.repository.SurveyUsageRepository.QuestionRow;
import org.backend.repository.SurveyUsageRepository.RespondentRow;
import org.backend.repository.SurveyUsageRepository.SurveyRow;
import org.backend.security.CryptoService;
import org.backend.time.ScheduleTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
 * Аналитика использования опроса: создатель видит, сколько врачей и
 * пациентов реально проходят его опрос и как отвечают
 * (GET /api/constructor/surveys/{templateId}/analytics).
 *
 * <h2>Доступ</h2>
 *
 * Тот же, что у остального кабинета архитектора: владение шаблоном через
 * {@link SurveyAccessGuard#requireSurveyOwner}. Коды и тексты не меняются —
 * 404 «Опрос не найден», 403 «Чужой опрос» (и 403 «У опроса нет владельца…»
 * для шаблона с обнулённым создателем).
 *
 * <h2>Чьи прохождения считаются</h2>
 *
 * <p>{@link #analytics} считает аналитику АВТОРА — по всем респондентам
 * опроса, без фильтра «моих пациентов»: владелец опроса
 * ({@code survey_architect}) обычно никого не добавлял в «мои», и фильтр
 * сделал бы его отчёт пустым. {@link #cabinetAnalytics} считает аналитику
 * КАБИНЕТА врача — только по «моим» пациентам из
 * {@code users.clinician_patients} (миграция 31) и без скрытых этим врачом
 * (миграция 30, deprecated): иначе чужие пациенты портили бы статистику
 * кабинета, а цифры расходились бы со списком «моих».
 *
 * <h2>Почему ответы расшифровываются здесь</h2>
 *
 * {@code surveys.answers.value_text} пишется через {@link CryptoService}
 * (AES-GCM), поэтому агрегировать распределения в SQL нельзя. Строки ответов
 * читаются пачкой ({@link SurveyUsageRepository#findLatestAnswers}),
 * расшифровываются и считаются в памяти: объём — ответы одного опроса, а
 * «последний ответ на вопрос прохождения» уже схлопнут в SQL.
 *
 * <p>Значения, которые не являются шифротекстом (старые/ручные данные,
 * тестовые вставки), принимаются как есть. Если значение похоже на
 * шифротекст, но не расшифровывается (нет ключа после ротации), оно считается
 * отсутствующим: показывать в распределении сам шифротекст бессмысленно.
 *
 * <h2>Даты</h2>
 *
 * График строится в зоне расписания ({@link ScheduleTime}) — той же, в которой
 * генератор создаёт прохождения и в которой кабинет считает «сегодня».
 * Поэтому прохождение, начатое в 00:30 по Москве, не уезжает во «вчера».
 *
 * <p>Зона конкретного назначения ({@code survey_assignment_schedules.timezone_name},
 * её разрешает {@link ScheduleTime#zoneOrDefault}) здесь намеренно не
 * используется: график один на весь опрос, и считать дни в разных зонах
 * значило бы разложить один день по двум столбцам. Зона назначения остаётся
 * там, где она нужна, — в карточке прохождения ({@link SurveyService}).
 */
@Service
public class SurveyUsageAnalyticsService {

    /** Длина графика: последние 30 дней, включая сегодняшний. */
    public static final int TIMELINE_DAYS = 30;

    /** Сколько последних значений показывать для текстовых вопросов. */
    public static final int LAST_VALUES_LIMIT = 3;

    /** Предел длины одного значения: свободный текст не должен раздувать ответ. */
    public static final int LAST_VALUE_MAX_LENGTH = 200;

    private final SurveyUsageRepository repository;
    private final SurveyAccessGuard accessGuard;
    private final ScheduleTime scheduleTime;
    private final CryptoService crypto;

    public SurveyUsageAnalyticsService(
            SurveyUsageRepository repository,
            SurveyAccessGuard accessGuard,
            ScheduleTime scheduleTime,
            CryptoService crypto
    ) {
        this.repository = repository;
        this.accessGuard = accessGuard;
        this.scheduleTime = scheduleTime;
        this.crypto = crypto;
    }

    /**
     * Полный отчёт по опросу для его владельца — аналитика АВТОРА: все
     * респонденты, без фильтра «моих пациентов».
     *
     * @param accountId  аккаунт из токена;
     * @param templateId опрос из пути;
     * @throws org.backend.exception.ApiException 404 «Опрос не найден» /
     *                                            403 «Чужой опрос»
     */
    @Transactional(readOnly = true)
    public SurveyUsageAnalyticsDto analytics(UUID accountId, UUID templateId) {

        // Проверка владения — до любых выборок аналитики: чужой опрос не
        // должен даже частично раскрываться через агрегаты.
        accessGuard.requireSurveyOwner(accountId, templateId);

        return report(accountId, templateId, false);
    }

    /**
     * Аналитика использования опроса для кабинета врача: только «мои»
     * пациенты (миграция 31) и без скрытых этим врачом (пункт 10).
     */
    @Transactional(readOnly = true)
    public SurveyUsageAnalyticsDto cabinetAnalytics(UUID accountId, UUID templateId) {

        accessGuard.requireSurveyOwner(accountId, templateId);

        return report(accountId, templateId, true);
    }

    /**
     * Та же аналитика АВТОРА (все респонденты), но <b>без проверки
     * владения</b> — для эндпоинтов {@code /api/analytics/**}, где доступ уже
     * закрыт ролью кабинета ({@link SurveyAccessGuard#requireAnalyticsRole}).
     *
     * <p>Зачем отдельная точка входа: ИИ-разбор опроса
     * ({@link SurveyAiAnalysisService}) собирает статистику и для
     * врача-аналитика, который опрос не создавал (публичный опрос из
     * библиотеки). Если бы он звал {@link #analytics}, то получал бы
     * {@code 403 «Чужой опрос»} на собственный экран. Проверку владения
     * здесь не дублируем: она есть у {@link #analytics}, а вызывающий обязан
     * сначала проверить роль.
     *
     * <p>Данные — только агрегаты (счётчики, средние, доли), персональных
     * данных в отчёте нет ни в одном поле.
     *
     * @param templateId опрос из пути; существование проверяется здесь
     * @throws org.backend.exception.ApiException 404 «Опрос не найден»
     */
    @Transactional(readOnly = true)
    public SurveyUsageAnalyticsDto staffAnalytics(UUID templateId) {
        return report(null, templateId, false);
    }

    /**
     * Сборка отчёта без проверки доступа: её сделал вызывающий.
     *
     * @param accountId          аккаунт-наблюдатель (нужен только фильтру
     *                           «мои пациенты»); {@code null} допустим при
     *                           {@code onlyViewerPatients = false}
     * @param onlyViewerPatients {@code true} — только «мои» пациенты врача
     */
    private SurveyUsageAnalyticsDto report(UUID accountId, UUID templateId, boolean onlyViewerPatients) {

        SurveyRow survey = repository.findSurvey(templateId)
                .orElseThrow(() -> ApiErrors.notFound(ApiErrors.SURVEY_NOT_FOUND));

        List<InstanceRow> instances = repository.findInstances(templateId, accountId, onlyViewerPatients);
        int assignments = repository.countActiveAssignments(templateId, accountId, onlyViewerPatients);

        return new SurveyUsageAnalyticsDto(
                surveyHeader(survey),
                totals(accountId, templateId, assignments, instances, onlyViewerPatients),
                byRespondent(repository.findRespondentBreakdown(templateId, accountId, onlyViewerPatients)),
                timeline(instances),
                questions(survey, accountId, onlyViewerPatients)
        );
    }

    // ── Шапка ───────────────────────────────────────────────────────

    /**
     * Статус опроса: архив важнее публикации — архивный опрос не действует,
     * и экран не должен выглядеть как «опубликован».
     */
    private static SurveyUsageAnalyticsDto.Survey surveyHeader(SurveyRow survey) {
        String status = survey.archived()
                ? "archived"
                : (survey.versionId() != null ? "published" : "draft");

        return new SurveyUsageAnalyticsDto.Survey(
                survey.templateId(),
                survey.title(),
                survey.publicId(),
                survey.accessLevel(),
                status,
                normalizeRespondent(survey.respondent()),
                survey.versionNumber()
        );
    }

    /** Неизвестное значение respondent_code не должно ломать экран. */
    private static String normalizeRespondent(String respondent) {

        String value = respondent == null ? "" : respondent.trim().toLowerCase(Locale.ROOT);

        return switch (value) {
            case "patient", "clinician", "mixed" -> value;
            default -> "patient";
        };
    }

    // ── Сводка ──────────────────────────────────────────────────────

    private SurveyUsageAnalyticsDto.Totals totals(
            UUID viewerAccountId,
            UUID templateId,
            int assignments,
            List<InstanceRow> instances,
            boolean onlyViewerPatients
    ) {

        Set<UUID> patients = new LinkedHashSet<>();
        List<Double> fills = new ArrayList<>();
        int completed = 0;
        OffsetDateTime last = null;

        for (InstanceRow instance : instances) {

            if (instance.patientId() != null) {
                patients.add(instance.patientId());
            }

            if ("completed".equals(instance.status())) {
                completed++;
            }

            // Прохождения без вопросов в среднюю заполненность не входят:
            // иначе опрос, у которого вопросы ещё не добавлены, показывал бы 0 %.
            if (instance.questionsTotal() > 0) {
                fills.add(SurveyUsageMath.fillFraction(
                        instance.questionsAnswered(),
                        instance.questionsTotal()
                ));
            }

            last = latest(last, instance.startedAt());
            last = latest(last, instance.completedAt());
        }

        // Последний ответ может быть и в незавершённом прохождении, поэтому
        // время ответа спрашивается отдельно, а не берётся из completed_at.
        // Набор респондентов — тот же, что у прохождений выше: либо все
        // (аналитика автора), либо только «мои» пациенты кабинета (миграция 31)
        // без скрытых этим врачом (пункт 10).
        last = latest(last, repository.findLastAnsweredAt(templateId, viewerAccountId, onlyViewerPatients).orElse(null));

        int total = instances.size();

        double completionRate = total == 0
                ? 0
                : SurveyUsageMath.round4((double) completed / total);

        return new SurveyUsageAnalyticsDto.Totals(
                assignments,
                patients.size(),
                total,
                completed,
                completionRate,
                SurveyUsageMath.averageFill(fills),
                last
        );
    }

    private static OffsetDateTime latest(OffsetDateTime current, OffsetDateTime candidate) {

        if (candidate == null) {
            return current;
        }

        if (current == null || candidate.isAfter(current)) {
            return candidate;
        }

        return current;
    }

    // ── Респонденты ─────────────────────────────────────────────────

    private static List<SurveyUsageAnalyticsDto.RespondentUsage> byRespondent(
            List<RespondentRow> rows
    ) {

        if (rows == null || rows.isEmpty()) {
            return List.of();
        }

        List<SurveyUsageAnalyticsDto.RespondentUsage> result = new ArrayList<>(rows.size());

        for (RespondentRow row : rows) {
            result.add(new SurveyUsageAnalyticsDto.RespondentUsage(
                    normalizeRespondent(row.respondent()),
                    row.instances(),
                    row.completed()
            ));
        }

        return result;
    }

    // ── График ──────────────────────────────────────────────────────

    /**
     * Последние {@link #TIMELINE_DAYS} дней с нулями на пустых днях.
     *
     * Решение: пустые дни присутствуют. Иначе график одного опроса начинался
     * бы с его первого прохождения и «последние 30 дней» у разных опросов
     * означали бы разную ось дат, а сравнить их глазами было бы нельзя.
     */
    private List<SurveyUsageAnalyticsDto.TimelinePoint> timeline(List<InstanceRow> instances) {

        LocalDate today = scheduleTime.today();
        LocalDate from = today.minusDays(TIMELINE_DAYS - 1L);

        int[] started = new int[TIMELINE_DAYS];
        int[] completed = new int[TIMELINE_DAYS];

        for (InstanceRow instance : instances) {

            int startedIndex = dayIndex(scheduleTime.dateOf(instance.startedAt()), from);

            if (startedIndex >= 0) {
                started[startedIndex]++;
            }

            int completedIndex = dayIndex(scheduleTime.dateOf(instance.completedAt()), from);

            if (completedIndex >= 0) {
                completed[completedIndex]++;
            }
        }

        List<SurveyUsageAnalyticsDto.TimelinePoint> points = new ArrayList<>(TIMELINE_DAYS);

        for (int index = 0; index < TIMELINE_DAYS; index++) {
            points.add(new SurveyUsageAnalyticsDto.TimelinePoint(
                    from.plusDays(index).toString(),
                    started[index],
                    completed[index]
            ));
        }

        return points;
    }

    /** Индекс дня в окне графика; -1 — вне окна или даты нет. */
    private static int dayIndex(LocalDate date, LocalDate from) {

        if (date == null || date.isBefore(from)) {
            return -1;
        }

        long index = ChronoUnit.DAYS.between(from, date);

        return index >= TIMELINE_DAYS ? -1 : (int) index;
    }

    // ── Вопросы ─────────────────────────────────────────────────────

    /**
     * Вопросы последней опубликованной версии с готовыми распределениями.
     *
     * У черновика опубликованной версии нет: список пуст, а не «все вопросы
     * черновика с нулями» — проходить черновик нельзя, и ответов у него быть
     * не может.
     */
    private List<SurveyUsageAnalyticsDto.QuestionUsage> questions(
            SurveyRow survey,
            UUID viewerAccountId,
            boolean onlyViewerPatients
    ) {

        if (survey.versionId() == null) {
            return List.of();
        }

        List<QuestionRow> questions = repository.findQuestions(survey.versionId());

        if (questions.isEmpty()) {
            return List.of();
        }

        List<UUID> questionIds = questions.stream().map(QuestionRow::questionId).toList();

        Map<UUID, List<String>> options = repository.findOptionLabels(questionIds);
        Map<UUID, List<AnswerRow>> answers = answersByQuestion(
                repository.findLatestAnswers(questionIds, viewerAccountId, onlyViewerPatients)
        );

        List<SurveyUsageAnalyticsDto.QuestionUsage> result = new ArrayList<>(questions.size());

        for (QuestionRow question : questions) {

            List<AnswerRow> rows = answers.getOrDefault(question.questionId(), List.of());
            String type = normalizeType(question.type());

            List<String> values = new ArrayList<>(rows.size());

            for (AnswerRow row : rows) {
                String value = answerValue(row);

                if (!value.isEmpty()) {
                    values.add(value);
                }
            }

            if (SurveyAnswerValues.NUMERIC_TYPES.contains(type)) {
                result.add(numericQuestion(question, values));
                continue;
            }

            if (SurveyAnswerValues.DISTRIBUTION_TYPES.contains(type)) {
                result.add(distributionQuestion(
                        question,
                        type,
                        values,
                        options.getOrDefault(question.questionId(), List.of())
                ));
                continue;
            }

            // text / date / matrix / ranking и всё неизвестное: без догадок о
            // статистике, только «ответили N» и несколько последних значений.
            result.add(new SurveyUsageAnalyticsDto.QuestionUsage(
                    question.questionId(),
                    question.orderNumber(),
                    question.text(),
                    question.type(),
                    values.size(),
                    null,
                    null,
                    lastValues(rows)
            ));
        }

        return result;
    }

    /** scale / number: среднее, медиана, минимум-максимум по числовым ответам. */
    private static SurveyUsageAnalyticsDto.QuestionUsage numericQuestion(
            QuestionRow question,
            List<String> values
    ) {

        List<Double> numbers = new ArrayList<>(values.size());

        for (String value : values) {

            Double number = parseNumber(value);

            if (number != null) {
                numbers.add(number);
            }
        }

        SurveyUsageAnalyticsDto.QuestionStats stats = numbers.isEmpty()
                ? null
                : new SurveyUsageAnalyticsDto.QuestionStats(
                        SurveyUsageMath.average(numbers),
                        SurveyUsageMath.median(numbers),
                        SurveyUsageMath.min(numbers),
                        SurveyUsageMath.max(numbers),
                        numbers.size()
                );

        return new SurveyUsageAnalyticsDto.QuestionUsage(
                question.questionId(),
                question.orderNumber(),
                question.text(),
                question.type(),
                numbers.size(),
                null,
                stats,
                null
        );
    }

    /** choice / multiple_choice / yes_no / likert: полосы с count и процентом. */
    private static SurveyUsageAnalyticsDto.QuestionUsage distributionQuestion(
            QuestionRow question,
            String type,
            List<String> values,
            List<String> optionLabels
    ) {

        boolean multiple = SurveyAnswerValues.MULTIPLE_TYPES.contains(type);

        List<String> labels = new ArrayList<>(optionLabels);

        if (labels.isEmpty() && "yes_no".equals(type)) {
            labels.addAll(SurveyAnswerValues.YES_NO_LABELS);
        }

        Map<String, Integer> counts = new LinkedHashMap<>();

        for (String label : labels) {
            counts.putIfAbsent(label, 0);
        }

        int answered = 0;

        for (String value : values) {

            List<String> chosen = multiple ? splitMultiple(value) : List.of(value);

            if (chosen.isEmpty()) {
                continue;
            }

            answered++;

            for (String label : chosen) {
                counts.merge(label, 1, Integer::sum);
            }
        }

        List<SurveyUsageAnalyticsDto.DistributionEntry> distribution =
                new ArrayList<>(counts.size());

        final int answeredTotal = answered;

        counts.forEach((label, count) -> distribution.add(
                new SurveyUsageAnalyticsDto.DistributionEntry(
                        label,
                        count,
                        SurveyUsageMath.percent(count, answeredTotal)
                )
        ));

        return new SurveyUsageAnalyticsDto.QuestionUsage(
                question.questionId(),
                question.orderNumber(),
                question.text(),
                question.type(),
                answered,
                distribution,
                null,
                null
        );
    }

    private static Map<UUID, List<AnswerRow>> answersByQuestion(List<AnswerRow> rows) {

        Map<UUID, List<AnswerRow>> byQuestion = new LinkedHashMap<>();

        for (AnswerRow row : rows) {
            byQuestion
                    .computeIfAbsent(row.templateQuestionId(), key -> new ArrayList<>())
                    .add(row);
        }

        return byQuestion;
    }

    /**
     * До {@link #LAST_VALUES_LIMIT} последних непустых значений, без повторов.
     *
     * Повторы убираются: три одинаковых «нет» ничего не добавляют к экрану,
     * а третье уникальное значение полезнее. Порядок — от свежего к старому.
     */
    private List<String> lastValues(List<AnswerRow> rows) {

        if (rows.isEmpty()) {
            return List.of();
        }

        List<AnswerRow> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator.comparing(
                AnswerRow::answeredAt,
                Comparator.nullsLast(Comparator.reverseOrder())
        ));

        Set<String> unique = new LinkedHashSet<>();

        for (AnswerRow row : sorted) {

            String value = answerValue(row);

            if (!value.isEmpty()) {
                unique.add(truncate(value));
            }

            if (unique.size() >= LAST_VALUES_LIMIT) {
                break;
            }
        }

        return new ArrayList<>(unique);
    }

    private static String truncate(String value) {

        return value.length() <= LAST_VALUE_MAX_LENGTH
                ? value
                : value.substring(0, LAST_VALUE_MAX_LENGTH);
    }

    /*
     * Разбор значения ответа (число/дата/расшифрованный текст), парсинг
     * числа, разбор множественного выбора и нормализация типа вынесены в
     * SurveyAnswerValues: те же функции нужны динамике ответов по вопросу
     * (SurveyUsageDynamicsService), и вторая копия разошлась бы с первой.
     * Поведение не изменилось.
     */

    private String answerValue(AnswerRow row) {
        return SurveyAnswerValues.value(row, crypto);
    }

    private static Double parseNumber(String value) {
        return SurveyAnswerValues.parseNumber(value);
    }

    private static List<String> splitMultiple(String value) {
        return SurveyAnswerValues.splitMultiple(value);
    }

    private static String formatNumber(double value) {
        return SurveyAnswerValues.formatNumber(value);
    }

    private static String normalizeType(String type) {
        return SurveyAnswerValues.normalizeType(type);
    }
}
