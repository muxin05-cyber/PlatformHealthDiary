package org.backend.service;

import org.backend.dto.CategoryStatsDto;
import org.backend.dto.DayStatsDto;
import org.backend.dto.StatisticsHistoryItemDto;
import org.backend.model.SurveyInstance;
import org.backend.model.SurveyProgressRules;
import org.backend.model.SurveyTemplate;
import org.backend.model.enums.Status;
import org.backend.repository.StatisticsHistoryRepository;
import org.backend.repository.SurveyInstanceRepository;
import org.backend.time.ScheduleTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Статистика пациента: категории опросов и календарь по дням.
 *
 * <h2>Что считается «днём»</h2>
 *
 * Даты прохождений группируются в зоне расписания
 * ({@link ScheduleTime}, {@code app.schedule.timezone}, по умолчанию
 * {@code Europe/Moscow}) — той же, в которой генератор создаёт
 * прохождения и в которой {@code GET /api/surveys} и кабинет врача
 * считают «сегодня». Иначе опрос, пройденный в 00:30 по Москве, попадал
 * бы во «вчера» при серверном UTC, и календарь расходился бы со списком.
 *
 * <h2>Откуда берутся пропуски</h2>
 *
 * Пропуск — это не статус прохождения {@code abandoned}: такого
 * прохождения просто нет. Пропущенным считается день, когда назначение
 * действовало и расписание срабатывало, но ни завершённого, ни
 * начатого прохождения за этот день нет. Дни расписания отдаёт
 * {@link SurveyInstanceGenerator#expectedDays} — та же логика
 * {@code firesOn}/{@code covers}, что создаёт прохождения, поэтому
 * календарь и генератор не расходятся.
 *
 * Окно пропусков ограничено: не дальше {@link #MISSED_WINDOW_DAYS} дней
 * назад (пациент с назначением «ежедневно» через год имел бы тысячу
 * пропущенных дней и нулевую мотивацию смотреть статистику). Сегодня
 * в пропуски не входит: опрос ещё можно пройти.
 *
 * <h2>Какие прохождения считаются «актуальными»</h2>
 *
 * Удаление опроса пациентом ({@code DELETE /api/surveys/{templateId}/assignment})
 * не удаляет историю: назначение и расписание гасятся
 * ({@code is_active = false}), а прохождения, снимки вопросов и ответы
 * остаются в БД (на них ссылаются FK и статистика врача). Поэтому основной
 * статистике ({@link #getCategoriesStats}, {@link #getDaysStats}) нужно
 * явно отбросить прохождения удалённых опросов — иначе удалённый опрос
 * продолжал бы давать дни в категориях и календаре.
 *
 * Правило: прохождение актуально, если
 * <ul>
 *   <li>{@code assignment_id IS NULL} — назначения нет: публичный/старый
 *       сценарий и прохождение «на приёме» у врача
 *       ({@link SurveyInstanceGenerator#ensureInstance}). Такие прохождения
 *       остаются в статистике: удалять их пациент не мог, а врач заполнял
 *       опрос на приёме, и это — клинически значимые данные;</li>
 *   <li>либо {@code assignment_id} указывает на назначение пациента с
 *       {@code is_active = true}.</li>
 * </ul>
 * Прохождение с погашенным (или неизвестным) назначением в категории, дни и
 * пропуски не попадает вовсе — ни как завершённое, ни как начатое. Пропуски
 * согласованы автоматически: {@link SurveyInstanceGenerator#expectedDays}
 * читает только активные назначения и активные расписания.
 *
 * А сама история пройденного никуда не пропадает: её отдаёт
 * {@link #getHistory} — но только про неактуальные опросы: удалённые
 * пациентом (флаг {@code removed}) и с истёкшим сроком назначения
 * (флаг {@code expired}). Действующие опросы в историю не попадают.
 */
@Service
public class StatisticsService {

    /**
     * Насколько глубоко считаем пропуски. Назначение, выданное полгода
     * назад, иначе давало бы десятки «пропущенных» дней, которых уже
     * не исправить.
     */
    private static final int MISSED_WINDOW_DAYS = 90;

    private static final String OTHER_CATEGORY = "other";

    /** Сколько строк истории отдаём, если {@code limit} не передан. */
    public static final int HISTORY_DEFAULT_LIMIT = 50;

    /**
     * Потолок истории за один запрос: лента «пройденные опросы» рисуется
     * списком без виртуализации, и отдавать тысячи строк незачем.
     */
    public static final int HISTORY_MAX_LIMIT = 200;

    /** Время завершения в ответе — ISO-8601 со смещением, как в БД. */
    private static final DateTimeFormatter HISTORY_TIME = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private static final Logger log = LoggerFactory.getLogger(StatisticsService.class);

    private final SurveyInstanceRepository surveyInstanceRepository;
    private final StatisticsHistoryRepository historyRepository;
    private final SurveyInstanceGenerator generator;
    private final ScheduleTime scheduleTime;

    public StatisticsService(
            SurveyInstanceRepository surveyInstanceRepository,
            StatisticsHistoryRepository historyRepository,
            SurveyInstanceGenerator generator,
            ScheduleTime scheduleTime
    ) {
        this.surveyInstanceRepository = surveyInstanceRepository;
        this.historyRepository = historyRepository;
        this.generator = generator;
        this.scheduleTime = scheduleTime;
    }

    // ── Категории ───────────────────────────────────────────────────

    /**
     * Статистика по категориям шаблонов пациента.
     *
     * Категория без данных в ответ не попадает. Данные — это либо
     * прохождения, либо пропущенные дни расписания: категория,
     * по которой назначение есть, а прохождений нет, показывает
     * пропуски, а не исчезает.
     *
     * {@code completedDays} и {@code partialDays} — это <b>дни</b>
     * (distinct-дата), а не количество прохождений: несколько опросов
     * одной категории за день дают один день, иначе сумма дней в
     * {@code totalDays} сравнивала бы прохождения с днями пропусков.
     * Окно подсчёта — то же, что у пропусков (последние
     * {@link #MISSED_WINDOW_DAYS} дней), иначе «пройдено» и «пропущено»
     * считались бы за разные периоды.
     */
    @Transactional
    public List<CategoryStatsDto> getCategoriesStats(UUID patientId) {

        LocalDate today = scheduleTime.today();
        LocalDate windowFrom = missedWindowFrom(today);

        List<SurveyInstance> instances = loadInstancesInWindow(patientId, windowFrom, today);
        Set<UUID> activeAssignments = activeAssignmentIds(patientId);

        Map<String, CategoryStatsDto> byCategory = new LinkedHashMap<>();
        Map<String, Set<LocalDate>> completedDays = new HashMap<>();
        Map<String, Set<LocalDate>> partialDays = new HashMap<>();
        Map<String, Set<LocalDate>> answeredDays = new HashMap<>();

        for (SurveyInstance instance : instances) {

            /*
             * Удалённый пациентом опрос: назначение погашено, прохождение
             * осталось. В статистику такое прохождение не попадает — ни в
             * завершённые, ни в начатые, ни (через answeredDays) в пропуски.
             */
            if (!isCurrent(instance, activeAssignments)) {
                continue;
            }

            /*
             * Прохождение с началом в будущем — ещё не факт, а план: такое
             * календарь не считает (см. {@link #isFutureInstance}).
             */
            if (isFutureInstance(instance)) {
                continue;
            }

            SurveyTemplate template = instance.getSurveyTemplate();
            String code = normalizeCategory(
                    template == null ? null : template.getCategoryCode()
            );

            LocalDate day = instanceDay(instance);

            /*
             * Сегодняшний день входит в окно: пропуском он стать не может,
             * а уже пройденный сегодня опрос должен быть виден. Прохождения
             * старше окна не учитываются — иначе completedDays копился бы
             * за всё время, а missedDays — за 90 дней.
             */
            if (day == null || day.isBefore(windowFrom) || day.isAfter(today)) {
                continue;
            }

            CategoryStatsDto dto = byCategory.computeIfAbsent(
                    code,
                    key -> newCategory(key)
            );

            applyLabel(dto, template);

            if (instance.getStatus() == Status.completed) {
                completedDays.computeIfAbsent(code, key -> new HashSet<>()).add(day);
                markAnswered(answeredDays, code, day);
            } else if (isPartial(instance)) {
                partialDays.computeIfAbsent(code, key -> new HashSet<>()).add(day);
                markAnswered(answeredDays, code, day);
            }
        }

        /*
         * Один день — один раз: завершённое прохождение важнее начатого
         * (как в календаре). Иначе день с завершённым и начатым опросом
         * попадал бы и в completedDays, и в partialDays, и totalDays
         * считал бы его дважды.
         */
        partialDays.forEach((code, days) ->
                days.removeAll(completedDays.getOrDefault(code, Set.of())));

        completedDays.forEach((code, days) ->
                byCategory.get(code).setCompletedDays(days.size()));

        partialDays.forEach((code, days) ->
                byCategory.get(code).setPartialDays(days.size()));

        applyMissedDays(patientId, today, byCategory, answeredDays);

        byCategory.values().forEach(dto -> dto.setTotalDays(
                dto.getCompletedDays() + dto.getPartialDays() + dto.getMissedDays()
        ));

        return new ArrayList<>(byCategory.values());
    }

    // ── Календарь ───────────────────────────────────────────────────

    /**
     * Состояние каждого дня диапазона.
     *
     * Перед чтением вызывается генератор: прохождения на ожидаемые дни
     * должны существовать, иначе календарь показывал бы «нет данных»
     * на сегодня, где опрос ещё не открыли.
     *
     * @param from первый день (включительно)
     * @param to   последний день (включительно)
     */
    @Transactional
    public List<DayStatsDto> getDaysStats(UUID patientId, LocalDate from, LocalDate to) {

        LocalDate today = scheduleTime.today();

        /*
         * Генератор создаёт прохождение только на сегодняшний день (и только
         * на наступившие слоты), прошедшие и будущие дни он пропускает — на
         * календарь это не влияет: «план» на завтра даёт expectedDates ниже,
         * а не строка прохождения.
         */
        generator.generate(patientId, from, to);

        Map<LocalDate, DayCounter> counters = new HashMap<>();
        Set<UUID> activeAssignments = activeAssignmentIds(patientId);

        for (SurveyInstance instance : loadInstancesInWindow(patientId, from, to)) {

            // Удалённые опросы в календарь не попадают (см. javadoc класса).
            if (!isCurrent(instance, activeAssignments)) {
                continue;
            }

            /*
             * Прохождение с началом в будущем — ещё не состоявшийся факт
             * (например, строка прежнего генератора на завтра): календарь
             * показывает фактическую дату прохождения и такие строки не
             * считает, как и кабинет врача.
             */
            if (isFutureInstance(instance)) {
                continue;
            }

            LocalDate day = instanceDay(instance);

            if (day == null || day.isBefore(from) || day.isAfter(to)) {
                continue;
            }

            DayCounter counter = counters.computeIfAbsent(day, key -> new DayCounter());

            counter.total++;

            if (instance.getStatus() == Status.completed) {
                counter.completed++;
            } else if (isPartial(instance)) {
                counter.partial++;
            }
        }

        /*
         * Ожидаемые дни: пропуском может стать только прошедший день,
         * поэтому диапазон ожиданий обрезан вчерашним числом.
         */
        LocalDate expectedTo = to.isAfter(today.minusDays(1)) ? today.minusDays(1) : to;
        Set<LocalDate> expected = new HashSet<>();

        if (!expectedTo.isBefore(from)) {
            expected.addAll(generator.expectedDates(patientId, from, expectedTo));
        }

        List<DayStatsDto> days = new ArrayList<>();

        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {

            DayCounter counter = counters.get(date);

            int completed = counter == null ? 0 : counter.completed;
            int partial = counter == null ? 0 : counter.partial;
            int total = counter == null ? 0 : counter.total;

            /*
             * Пропуск — только если за день нет ни завершённого, ни
             * начатого прохождения. Сегодня в пропуски не попадает:
             * день ещё не закончился.
             */
            boolean missing = completed == 0
                    && partial == 0
                    && expected.contains(date);

            DayStatsDto dto = new DayStatsDto();
            dto.setDate(date.toString());
            dto.setCompleted(completed);
            dto.setPartial(partial);
            dto.setMissed(missing ? 1 : 0);
            dto.setTotal(missing ? 0 : total);
            dto.setStatus(dayStatus(completed, partial, missing));
            days.add(dto);
        }

        return days;
    }

    // ── История прохождений ─────────────────────────────────────────

    /**
     * История завершённых прохождений, которые больше не актуальны, новые
     * сверху.
     *
     * <p>В истории — только то, что уже не видно в «Моих опросах»:
     * прохождение, чьё назначение погашено пациентом ({@code removed}) или
     * срок которого истёк ({@code expired}). Действующие опросы в историю
     * <b>не попадают</b>: они актуальны, и лента прошедшего ими не
     * засоряется. Прохождения без назначения ({@code assignment_id IS NULL}:
     * публичный/старый сценарий и опрос «на приёме» у врача) тоже не
     * попадают — они не были «сняты» с пациента.
     *
     * <p>Фильтр, сортировка и лимит выполняются одним SQL-запросом
     * ({@link StatisticsHistoryRepository#findHistory}), поэтому на строку
     * нет ни дополнительных запросов, ни N+1: {@code removed} и
     * {@code expired} читаются из того же {@code JOIN} по
     * {@code survey_assignments}, а {@code LIMIT} применяется уже после
     * отбора неактуальных прохождений.
     *
     * <p>Только {@code status = completed}: начатые прохождения — не история,
     * а «в работе», их показывает список опросов. Строка «completed без
     * completed_at» — битые данные: в историю не попадает (поле времени —
     * часть контракта), о ней пишется WARN.
     *
     * @param limit сколько строк вернуть; {@code null} или меньше 1 —
     *              {@value #HISTORY_DEFAULT_LIMIT}, больше
     *              {@value #HISTORY_MAX_LIMIT} — потолок
     */
    @Transactional(readOnly = true)
    public List<StatisticsHistoryItemDto> getHistory(UUID patientId, Integer limit) {

        if (patientId == null) {
            return List.of();
        }

        int size = historyLimit(limit);

        List<StatisticsHistoryRepository.HistoryRow> rows =
                historyRepository.findHistory(patientId, size);

        List<StatisticsHistoryItemDto> history = new ArrayList<>(rows.size());

        for (StatisticsHistoryRepository.HistoryRow row : rows) {

            if (row.completedAt() == null) {
                log.warn(
                        "Прохождение {} со статусом completed без completed_at: "
                                + "в историю не попадает",
                        row.instanceId()
                );
                continue;
            }

            history.add(new StatisticsHistoryItemDto(
                    row.templateId(),
                    title(row.versionTitle(), row.templateTitle()),
                    category(row.categoryCode(), row.categoryLabel()),
                    HISTORY_TIME.format(row.completedAt()),
                    row.questionsAnswered(),
                    row.questionsTotal(),
                    row.status(),
                    row.removed(),
                    row.expired(),
                    row.repeatType(),
                    // В этой ленте только completed, поэтому 100 — даже когда
                    // ветвление не дало ответить на все вопросы.
                    SurveyProgressRules.percent(
                            row.status(), row.questionsAnswered(), row.questionsTotal())
            ));
        }

        return history;
    }

    // ── Внутреннее ──────────────────────────────────────────────────

    /**
     * Статус дня для календаря. Порядок важен: завершённое прохождение
     * важнее начатого, а пропуск — только когда нет ни того, ни другого.
     */
    private static String dayStatus(int completed, int partial, boolean missing) {

        if (completed > 0) {
            return "completed";
        }
        if (partial > 0) {
            return "partial";
        }
        if (missing) {
            return "missed";
        }
        return "none";
    }

    /** Пропущенные дни: ожидалось по расписанию, а прохождения нет. */
    private void applyMissedDays(
            UUID patientId,
            LocalDate today,
            Map<String, CategoryStatsDto> byCategory,
            Map<String, Set<LocalDate>> answeredDays
    ) {

        LocalDate windowFrom = missedWindowFrom(today);
        LocalDate windowTo = today.minusDays(1);

        if (windowTo.isBefore(windowFrom)) {
            return;
        }

        Map<String, Set<LocalDate>> expectedByCategory = new HashMap<>();
        Map<String, String> labels = new HashMap<>();

        for (SurveyInstanceGenerator.ExpectedDay day
                : generator.expectedDays(patientId, windowFrom, windowTo)) {

            expectedByCategory
                    .computeIfAbsent(day.categoryCode(), key -> new HashSet<>())
                    .add(day.date());

            if (day.categoryLabel() != null && !day.categoryLabel().isBlank()) {
                labels.putIfAbsent(day.categoryCode(), day.categoryLabel());
            }
        }

        for (Map.Entry<String, Set<LocalDate>> entry : expectedByCategory.entrySet()) {

            String code = entry.getKey();
            Set<LocalDate> answered = answeredDays.getOrDefault(code, Set.of());

            int missed = 0;
            for (LocalDate date : entry.getValue()) {
                if (!answered.contains(date)) {
                    missed++;
                }
            }

            if (missed == 0) {
                continue;
            }

            CategoryStatsDto dto = byCategory.computeIfAbsent(code, key -> {
                CategoryStatsDto created = newCategory(key);
                created.setCategory(labels.getOrDefault(key, key));
                return created;
            });

            dto.setMissedDays(dto.getMissedDays() + missed);
        }
    }

    /**
     * Начало окна пропусков: последние {@link #MISSED_WINDOW_DAYS} дней,
     * включая сегодняшний. Тем же окном считаются пройденные дни, чтобы
     * «пройдено» и «пропущено» относились к одному периоду.
     */
    private static LocalDate missedWindowFrom(LocalDate today) {
        return today.minusDays(MISSED_WINDOW_DAYS - 1L);
    }

    private static CategoryStatsDto newCategory(String code) {
        CategoryStatsDto dto = new CategoryStatsDto();
        dto.setCategoryCode(code);
        dto.setCategory(code);
        return dto;
    }

    /** Подпись категории: category_label, иначе код. */
    private static void applyLabel(CategoryStatsDto dto, SurveyTemplate template) {

        if (template == null) {
            return;
        }

        String label = template.getCategoryLabel();

        if (label == null || label.isBlank()) {
            return;
        }

        /*
         * Одна категория — несколько шаблонов. Подпись берём у первого
         * шаблона, у которого она есть, и больше не перезаписываем.
         */
        if (dto.getCategory() == null || dto.getCategory().equals(dto.getCategoryCode())) {
            dto.setCategory(label);
        }
    }

    private static void markAnswered(
            Map<String, Set<LocalDate>> answeredDays,
            String code,
            LocalDate day
    ) {
        if (day == null) {
            return;
        }

        answeredDays.computeIfAbsent(code, key -> new HashSet<>()).add(day);
    }

    /**
     * Дата прохождения в зоне расписания. День считается в той же зоне,
     * что «сегодня» выше, иначе одна и та же ночь попадала бы в разные
     * дни списка и календаря.
     */
    private LocalDate instanceDay(SurveyInstance instance) {

        if (instance.getStartedAt() == null) {
            return null;
        }

        return scheduleTime.dateOf(instance.getStartedAt());
    }

    /**
     * Начало прохождения в будущем.
     *
     * <p>Строка {@code survey_instances} — факт прохождения, а не план:
     * прежний генератор создавал карточки «на несколько дней вперёд», и такое
     * прохождение (например, завтрашнее) попадало в календарь и категории
     * раньше, чем наступал день, — статистика показывала будущее как
     * состоявшееся. Генератор исправлен (только сегодня), уже созданные
     * строки чистит миграция 43, а этот фильтр закрывает остаток: кабинет
     * врача отбрасывает такие строки тем же правилом
     * ({@code started_at <= now()}, см. {@code ClinicianService}).
     *
     * @return {@code true}, если {@code started_at} ещё не наступил
     */
    private boolean isFutureInstance(SurveyInstance instance) {

        OffsetDateTime startedAt = instance.getStartedAt();

        return startedAt != null && startedAt.isAfter(scheduleTime.now());
    }

    /**
     * Начатое, но не завершённое прохождение: `partial` либо `active`
     * с хотя бы одним ответом. `active` без ответов — просто открытый
     * опрос, он не считается начатым.
     */
    private static boolean isPartial(SurveyInstance instance) {

        if (instance.getStatus() == Status.partial) {
            return true;
        }

        return instance.getStatus() == Status.active
                && instance.getQuestionsAnswered() > 0;
    }

    private static String normalizeCategory(String categoryCode) {
        return categoryCode == null || categoryCode.isBlank()
                ? OTHER_CATEGORY
                : categoryCode;
    }

    /**
     * Прохождения пациента за окно дат — одним датовым запросом вместо
     * выгрузки всех прохождений пациента.
     *
     * <p>Окно чтения шире диапазона на день с каждой стороны, как в
     * {@link SurveyService#getSurveys}: прохождение за дату в зоне
     * расписания может лежать в UTC по соседним суткам. Границы считаются
     * в той же зоне, что и дата прохождения ({@link #instanceDay}), а
     * точную границу держит фильтр по дате в вызывающем коде.
     *
     * <p>{@link SurveyInstanceRepository#findByUserIdAndStartedAtBetween}
     * тянет шаблон и версию {@code @EntityGraph} тем же запросом — прежний
     * {@code findAllByUserId} грузил их лениво, по запросу на строку (N+1),
     * и без ограничения окна.
     */
    private List<SurveyInstance> loadInstancesInWindow(
            UUID patientId,
            LocalDate from,
            LocalDate to
    ) {
        ZoneId zone = scheduleTime.zone();

        OffsetDateTime windowStart =
                from.minusDays(1).atStartOfDay(zone).toOffsetDateTime();
        OffsetDateTime windowEnd =
                to.plusDays(2).atStartOfDay(zone).toOffsetDateTime();

        return surveyInstanceRepository.findByUserIdAndStartedAtBetween(
                patientId,
                windowStart,
                windowEnd
        );
    }

    // ── Актуальность прохождения ────────────────────────────────────

    /**
     * Активные назначения пациента — одно чтение на запрос статистики
     * (а не запрос на каждое прохождение).
     */
    private Set<UUID> activeAssignmentIds(UUID patientId) {

        List<UUID> ids = surveyInstanceRepository.findActiveAssignmentIds(patientId);

        return ids == null || ids.isEmpty() ? Set.of() : new HashSet<>(ids);
    }

    /**
     * Актуально ли прохождение для основной статистики.
     *
     * <p>{@code assignment_id IS NULL} — назначения нет: публичный/старый
     * сценарий и прохождение «на приёме» у врача
     * ({@link SurveyInstanceGenerator#ensureInstance}). Такое прохождение
     * остаётся в статистике: пациент не мог его «удалить», а запись врача
     * на приёме — клинически значимые данные. Удалённым считается только
     * прохождение с погашенным (или неизвестным) назначением.
     */
    private static boolean isCurrent(SurveyInstance instance, Set<UUID> activeAssignments) {
        return instance.getAssignmentId() == null
                || activeAssignments.contains(instance.getAssignmentId());
    }

    /** Лимит истории: по умолчанию {@value #HISTORY_DEFAULT_LIMIT}, потолок {@value #HISTORY_MAX_LIMIT}. */
    private static int historyLimit(Integer requested) {

        if (requested == null || requested < 1) {
            return HISTORY_DEFAULT_LIMIT;
        }

        return Math.min(requested, HISTORY_MAX_LIMIT);
    }

    /**
     * Название опроса для истории: снимок версии, по которой проходили,
     * иначе название шаблона. Снимок важнее — шаблон могли переименовать
     * уже после прохождения.
     */
    private static String title(String versionTitle, String templateTitle) {

        if (versionTitle != null && !versionTitle.isBlank()) {
            return versionTitle;
        }

        return templateTitle;
    }

    /** Подпись категории: {@code category_label}, иначе код, иначе {@code other}. */
    private static String category(String categoryCode, String categoryLabel) {

        String code = normalizeCategory(categoryCode);

        return categoryLabel == null || categoryLabel.isBlank() ? code : categoryLabel;
    }

    /** Счётчики прохождений за один день. */
    private static final class DayCounter {
        private int completed;
        private int partial;
        private int total;
    }
}
