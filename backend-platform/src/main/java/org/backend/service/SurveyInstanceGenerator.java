package org.backend.service;

import org.backend.time.ScheduleTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Array;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Генератор прохождений на сегодняшний день.
 *
 * Раньше прохождения создавал только клиент (POST /api/surveys/create)
 * или они не создавались вовсе: назначение лежало в
 * survey_assignments/survey_assignment_schedules, но приложение
 * показывало пустой список. Теперь сервер сам разворачивает расписание
 * назначения в конкретные прохождения.
 *
 * <p><b>Создаётся только сегодняшний день</b> (в зоне расписания
 * назначения) и только те слоты этого дня, время которых уже наступило —
 * см. {@link #dueStarts}. Окно запроса может быть шире (клиент просит
 * {@code from=сегодня&to=сегодня+3} ради офлайн-кэша), но строка
 * {@code survey_instances} — это факт прохождения, а не план: прохождение
 * с {@code started_at} будущего дня попадало в кабинет врача и историю
 * как «прохождение из будущего». Будущие слоты в БД не пишутся; расписание
 * на будущее читается из назначения.
 *
 * Правила (для сегодняшнего дня):
 * <ul>
 *   <li>{@code daily} — одно прохождение, время из {@code time_of_day};</li>
 *   <li>{@code times} — прохождение на каждое наступившее время из
 *       {@code survey_schedule_times} (09:00, 14:00, 20:00 — до трёх
 *       карточек в день, каждая появляется со своим временем);</li>
 *   <li>{@code weekly} — ISO-день недели даты входит в {@code weekdays}
 *       (в БД ISO: Пн=1 … Вс=7);</li>
 *   <li>{@code weekdays} — историческое значение реестра
 *       {@code surveys.schedule_modes}: то же, что {@code weekly}, а при
 *       пустом массиве дней — будни Пн–Пт (подпись режима в реестре —
 *       «По будням»). Раньше этот режим молча не срабатывал никогда;</li>
 *   <li>{@code monthly} — {@code dayOfMonth == month_day};</li>
 *   <li>{@code custom} — не срабатывает: машинного правила для текстового
 *       «как сказал врач» нет, и придумывать его в медицинских опросах
 *       опаснее, чем не сгенерировать (осознанное ограничение). Новые
 *       назначения этот режим не получают, читаются только старые.</li>
 * </ul>
 *
 * Неизвестный режим не срабатывает, но и не молчит: о нём пишется
 * {@code WARN} один раз на пару «назначение + режим».
 *
 * Идемпотентность держится на уникальном индексе
 * {@code one_instance_per_patient_template_start} (миграция 21):
 * ключ — {@code (user_id, template_id, started_at)}, то есть точное
 * время начала, а не календарная дата. Поэтому несколько прохождений
 * в одни сутки возможны, а повторный запрос того же времени дубля не
 * создаёт. Вставка идёт через {@code ON CONFLICT DO NOTHING}, и снимки
 * вопросов создаются только для реально вставленной строки.
 *
 * Время суток берётся из расписания ({@code time_of_day} либо времена
 * {@code survey_schedule_times}) и часового пояса {@code timezone_name}.
 * Конструктор пишет туда {@code Europe/Moscow}. В зоне расписания считаются
 * и «сегодня», и сам момент слота: ни дата, ни время начала не бывают в
 * будущем.
 *
 * Зона расписания одного назначения — его {@code timezone_name}; пустое
 * или битое значение заменяется зоной по умолчанию из
 * {@link ScheduleTime} с {@code WARN} (раньше молча подставлялся UTC,
 * и «09:00» сдвигалось на три часа, а ночное прохождение получало
 * вчерашнюю дату). «Сегодня» считается через {@link ScheduleTime}
 * (бин {@code Clock}), поэтому в тестах оно управляемое.
 *
 * Диапазон ограничен {@link #MAX_RANGE_DAYS} днями включительно —
 * генератор вызывается на каждый запрос клиента, и защита от
 * «сгенерируй мне десять лет» должна быть на сервере, а не только в UI.
 */
@Service
public class SurveyInstanceGenerator {

    /** Максимум дней в одном вызове, включая первый и последний. */
    public static final int MAX_RANGE_DAYS = 31;

    private static final LocalTime DEFAULT_TIME = LocalTime.of(9, 0);

    /** Дни режима «по будням» (исторический {@code weekdays} без массива дней). */
    static final List<Integer> BUSINESS_DAYS = List.of(1, 2, 3, 4, 5);

    /** Режимы, которые генератор понимает (остальные — WARN и «не срабатывает»). */
    private static final Set<String> KNOWN_MODES = Set.of(
            "daily", "times", "weekly", "weekdays", "monthly", "custom"
    );

    private static final Logger log = LoggerFactory.getLogger(SurveyInstanceGenerator.class);

    /** Уже предупреждали про этот режим: незачем писать по строке на каждый запрос. */
    private static final Set<String> WARNED_MODES = ConcurrentHashMap.newKeySet();

    private final JdbcTemplate jdbc;
    private final ScheduleTime scheduleTime;
    private final SurveyRepeatSelector repeatSelector;

    public SurveyInstanceGenerator(
            JdbcTemplate jdbc,
            ScheduleTime scheduleTime,
            SurveyRepeatSelector repeatSelector
    ) {
        this.jdbc = jdbc;
        this.scheduleTime = scheduleTime;
        this.repeatSelector = repeatSelector;
    }

    /**
     * Создаёт недостающие прохождения пациента за диапазон дат.
     *
     * <p>Состав вопросов выбирает {@link SurveyRepeatSelector} (миграция 35):
     * в режиме {@code adaptive} после полного прохождения создаются короткие
     * прохождения из «слабых» вопросов, а раз в
     * {@code survey_templates.repeat_cycle_days} дней — снова полное. Режим
     * {@code standard} (по умолчанию) — прежнее поведение: все вопросы.
     *
     * <p>Если в определении версии есть план таймлайна
     * ({@code definition.meta.repeatPlan}, {@link RepeatPlan}), состав и тип
     * прохождения определяет блок, в который попадает день:
     * {@code full/focused/review}, блок {@code kind = test} — однодневное
     * тестирование (тип {@code review}, v257), а блок {@code pause} вообще не
     * создаёт прохождение (тогда счётчик не растёт). Прежние правила периода в
     * этом случае не применяются. id выпавшего блока записывается в
     * {@code survey_instances.plan_block_id} — по нему блок периода с
     * {@code sourceTestId} находит ответы тестирования (миграция 40).
     *
     * @return сколько прохождений реально создано этим вызовом
     */
    @Transactional
    public int generate(UUID patientId, LocalDate from, LocalDate to) {

        if (patientId == null || from == null || to == null || to.isBefore(from)) {
            return 0;
        }

        List<AssignmentSchedule> assignments = loadAssignments(patientId);

        int created = 0;

        /*
         * Число вопросов считается один раз на версию шаблона, а не на
         * каждую пару «дата × время»: назначение «ежедневно» на месяц иначе
         * выполняло бы 31 одинаковый SELECT count(*) по одной версии.
         */
        Map<UUID, Integer> questionCounts = new HashMap<>();

        /*
         * Один момент «сейчас» на весь вызов: план слотов (см.
         * {@link #dueStarts}) сравнивает с ним время слота, и «сейчас» не
         * должно уезжать вперёд посреди цикла по назначениям.
         */
        OffsetDateTime now = scheduleTime.now();

        for (AssignmentSchedule assignment : assignments) {

            warnIfUnknownMode(assignment);

            for (OffsetDateTime startedAt :
                    dueStarts(assignment, from, to, now)) {

                if (createInstance(patientId, assignment, startedAt, questionCounts)) {
                    created++;
                }
            }
        }

        return created;
    }

    /**
     * Времена начала прохождений, которые этому вызову разрешено создать.
     *
     * <h2>Только сегодняшняя дата</h2>
     *
     * Окно запроса клиента шире: мобильное приложение просит
     * {@code from=сегодня&to=сегодня+3}, чтобы заранее положить опросы в
     * офлайн-кэш. Но {@code surveys.survey_instances} — это <b>факт</b>
     * прохождения, а не план: строка с {@code started_at} будущего дня
     * попадала в кабинет врача, историю и статистику как «прохождение из
     * будущего» (первое прохождение датировано 25 ноября при сегодняшнем
     * 22-м). Поэтому будущие даты окна строк не порождают вовсе: будущие
     * слоты — это расписание назначения ({@code survey_assignments} +
     * {@code survey_assignment_schedules}, подсказка
     * {@code recommendedTime} в «Моих опросах»), и его читают, не создавая
     * прохождений.
     *
     * <p>Даты раньше сегодняшней не генерируются и раньше: прохождение за
     * прошедший день уже нельзя пройти, а созданное задним числом — ложная
     * «просроченная» карточка.
     *
     * <h2>Только наступившие слоты</h2>
     *
     * {@code started_at} не может быть в будущем — ни датой, ни временем.
     * У сегодняшнего дня время берётся из расписания (09:00, 20:00), но
     * слот, время которого ещё не наступило, пропускается: иначе карточка
     * «на 20:00», открытая в 11:00, записывала бы прохождение и завершение
     * будущим временем. Карточка появится при первом запросе списка после
     * наступления слота.
     *
     * <p>Время слота в зоне расписания назначения детерминировано, поэтому
     * идемпотентность не страдает: уникальный индекс
     * {@code (user_id, template_id, started_at)} (миграция 21) по-прежнему
     * не даёт создать второй экземпляр того же слота.
     *
     * <p>День {@code pause} плана таймлайна сюда не входит специально:
     * решение «в этот день прохождения нет» принимает
     * {@link SurveyRepeatSelector} при вставке (см. {@code createInstance}),
     * и его ответ «пауза» обязан дойти до {@code generate} как «создано 0».
     *
     * @param assignment назначение с расписанием
     * @param from       первый день окна запроса
     * @param to         последний день окна запроса (может быть будущим)
     * @param now        текущий момент; сравниваются мгновения, поэтому зона
     *                   этого значения на результат не влияет
     * @return времена начала в порядке даты и времени слота; пусто, если
     *         создавать нечего
     */
    static List<OffsetDateTime> dueStarts(
            AssignmentSchedule assignment,
            LocalDate from,
            LocalDate to,
            OffsetDateTime now
    ) {

        if (assignment == null || from == null || to == null || now == null
                || to.isBefore(from)) {
            return List.of();
        }

        ZoneId zone = assignment.zone();

        /*
         * «Сегодня» — в зоне этого назначения: у назначения с зоной
         * Pacific/Kiritimati сутки свои, и граница «не дальше сегодня» у него
         * своя.
         */
        LocalDate today = now.atZoneSameInstant(zone).toLocalDate();
        LocalDate end = clampEnd(from, to);

        if (end.isAfter(today)) {
            end = today;
        }

        LocalDate start = from.isBefore(today) ? today : from;

        if (start.isAfter(end)) {
            return List.of();
        }

        List<OffsetDateTime> starts = new ArrayList<>();

        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {

            if (!assignment.firesOn(date) || !assignment.covers(date)) {
                continue;
            }

            /*
             * Режим times даёт прохождение на каждое время дня,
             * остальные режимы — одно, из time_of_day.
             */
            for (LocalTime timeOfDay : assignment.timesOfDay()) {

                OffsetDateTime startedAt =
                        ZonedDateTime.of(date, timeOfDay, zone).toOffsetDateTime();

                if (startedAt.isAfter(now)) {
                    continue;
                }

                starts.add(startedAt);
            }
        }

        return starts;
    }

    // ── Ожидаемые по расписанию дни ─────────────────────────────────

    /**
     * День, который ожидался по расписанию, и категория шаблона
     * назначения. Нужно статистике: пропуск считается по категории,
     * а не по конкретному опросу. Подпись категории тоже отдаём здесь,
     * иначе категория, известная только по назначению (прохождений ещё
     * не было), показывалась бы пациенту кодом `neuro`.
     */
    public record ExpectedDay(LocalDate date, String categoryCode, String categoryLabel) {
    }

    /**
     * Даты, когда хотя бы одно активное назначение пациента срабатывает
     * по расписанию — <b>включая прошедшие</b>.
     *
     * Отличие от {@link #generate}: там даты раньше сегодняшней
     * сознательно отбрасываются (прохождение за прошлый день создать
     * нельзя), а статистике нужны как раз они — чтобы посчитать
     * пропуски. Правило «срабатывает ли расписание» то же самое:
     * {@code firesOn} + {@code covers}, поэтому календарь и генератор
     * не могут разойтись.
     *
     * Диапазон ограничивает вызывающий код: генератор его не обрезает
     * (иначе пропуски за пределами окна молча исчезали бы).
     *
     * @return по одному элементу на «дата + категория»; одна дата
     *         может встретиться несколько раз, если в ней сработали
     *         назначения разных категорий
     */
    @Transactional(readOnly = true)
    public List<ExpectedDay> expectedDays(UUID patientId, LocalDate from, LocalDate to) {

        if (patientId == null || from == null || to == null || to.isBefore(from)) {
            return List.of();
        }

        List<AssignmentSchedule> assignments = loadAssignments(patientId);

        List<ExpectedDay> days = new ArrayList<>();

        for (AssignmentSchedule assignment : assignments) {

            for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {

                if (!assignment.firesOn(date) || !assignment.covers(date)) {
                    continue;
                }

                days.add(new ExpectedDay(
                        date,
                        assignment.categoryCode(),
                        assignment.categoryLabel()
                ));
            }
        }

        return days;
    }

    /**
     * Те же ожидаемые дни, но без повторов и без категорий: множество
     * дат, когда пациенту что-то назначено.
     */
    @Transactional(readOnly = true)
    public SortedSet<LocalDate> expectedDates(UUID patientId, LocalDate from, LocalDate to) {

        SortedSet<LocalDate> dates = new TreeSet<>();

        for (ExpectedDay day : expectedDays(patientId, from, to)) {
            dates.add(day.date());
        }

        return dates;
    }

    // ── Создание одной строки прохождения ───────────────────────────

    private boolean createInstance(
            UUID patientId,
            AssignmentSchedule assignment,
            OffsetDateTime startedAt,
            Map<UUID, Integer> questionCounts
    ) {

        /*
         * План таймлайна (v256): день считается по дате создаваемого
         * прохождения в зоне расписания (генератор создаёт прохождения только
         * на сегодня, поэтому это и есть сегодняшний день), а для привязки
         * cycle — от даты starts_at назначения. «LocalDate.now()» здесь не
         * годится: день должен считаться в зоне расписания назначения, а не
         * машины.
         */
        LocalDate instanceDate = startedAt.atZoneSameInstant(assignment.zone()).toLocalDate();
        LocalDate assignmentStart = assignment.startsAt() == null
                ? null
                : assignment.startsAt().atZoneSameInstant(assignment.zone()).toLocalDate();

        /*
         * Полный или короткий набор: в адаптивном режиме после полного
         * прохождения создаются только «слабые» вопросы, а при плане
         * таймлайна — вопросы блока этого дня. Решение принимается здесь,
         * потому что состав вопросов фиксируется снимком
         * survey_instance_questions в момент создания — иначе пациент,
         * открыв прохождение позже, увидел бы другой набор.
         */
        SurveyRepeatSelector.Selection selection = repeatSelector.select(
                patientId,
                assignment.templateId(),
                assignment.versionId(),
                assignment.repeatSettings(),
                startedAt,
                new SurveyRepeatSelector.PlanContext(instanceDate, assignmentStart)
        );

        if (selection.skipped()) {
            /*
             * Блок pause плана таймлайна: в этот день пациенту ничего не
             * назначается. Возвращаем «создано 0» — как и в любой другой
             * ситуации, когда создавать нечего; строка прохождения не
             * появляется вовсе, поэтому и repeat_type для неё не нужен.
             */
            log.debug(
                    "План таймлайна {}: день {} — пауза, прохождение не создаётся",
                    assignment.templateId(), instanceDate
            );

            return false;
        }

        int questionsTotal = selection.full()
                ? questionCounts.computeIfAbsent(assignment.versionId(), this::countQuestions)
                : selection.questionIds().size();

        /*
         * ON CONFLICT DO NOTHING опирается на уникальный индекс
         * (user_id, template_id, started_at): повторный вызов с тем же
         * временем начала вернёт пустой RETURNING, а другое время того
         * же дня — создаст отдельное прохождение.
         *
         * plan_block_id (v257) — id блока плана, по которому выбрано
         * прохождение: по нему блок периода с sourceTestId находит ответы
         * тест-блока (миграция 40). Без плана и у прохождения «на приёме»
         * значение NULL — прежнее поведение.
         */
        List<UUID> inserted = jdbc.query("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id,
                             started_at, status, historical_fidelity_status,
                             questions_total, questions_answered, repeat_type,
                             plan_block_id)
                        VALUES (?, ?, ?, ?, ?, 'active', 'complete', ?, 0, ?, ?)
                        ON CONFLICT DO NOTHING
                        RETURNING id
                        """,
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                patientId,
                assignment.templateId(),
                assignment.versionId(),
                assignment.assignmentId(),
                startedAt,
                questionsTotal,
                selection.repeatType(),
                selection.planBlockId()
        );

        if (inserted.isEmpty()) {
            return false;
        }

        insertQuestionSnapshots(inserted.get(0), assignment.versionId(), selection.questionIds());

        return true;
    }

    /**
     * Прохождение «на приёме»: врач заполняет опрос за пациента в кабинете,
     * поэтому назначения нет (assignment_id = NULL), а время начала задаёт
     * вызывающий код. Логика вставки и снимков вопросов та же, что у
     * генератора, — иначе форма врача и пациентское прохождение разошлись
     * бы по составу вопросов.
     *
     * Идемпотентность держится на том же уникальном индексе
     * (user_id, template_id, started_at): повторный вызов с тем же временем
     * возвращает уже существующее прохождение, а не создаёт дубль.
     *
     * <p>Прохождение «на приёме» всегда полное ({@code repeat_type = 'full'}):
     * адаптивный режим (миграция 35) укорачивает только автоматические
     * прохождения по расписанию, а форму врача сервер не сокращает.
     *
     * @return id существующего или только что созданного прохождения
     */
    @Transactional
    public UUID ensureInstance(
            UUID patientId,
            UUID templateId,
            UUID versionId,
            OffsetDateTime startedAt
    ) {

        int questionsTotal = countQuestions(versionId);

        List<UUID> inserted = jdbc.query("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id,
                             started_at, status, historical_fidelity_status,
                             questions_total, questions_answered, repeat_type)
                        VALUES (?, ?, ?, ?, 'active', 'complete', ?, 0, 'full')
                        ON CONFLICT DO NOTHING
                        RETURNING id
                        """,
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                patientId,
                templateId,
                versionId,
                startedAt,
                questionsTotal
        );

        if (!inserted.isEmpty()) {
            insertQuestionSnapshots(inserted.get(0), versionId, List.of());
            return inserted.get(0);
        }

        /*
         * Конфликт есть, но RETURNING пуст: строку мог создать параллельный
         * запрос. Читаем её по тому же ключу, по которому сработал индекс.
         */
        List<UUID> existing = jdbc.query("""
                        SELECT id
                          FROM surveys.survey_instances
                         WHERE user_id = ? AND template_id = ? AND started_at = ?
                         LIMIT 1
                        """,
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                patientId,
                templateId,
                startedAt
        );

        if (existing.isEmpty()) {
            throw new IllegalStateException("Не удалось создать прохождение");
        }

        return existing.get(0);
    }

    /**
     * Снимки вопросов: прохождение должно читаться и через год, даже если
     * шаблон успели отредактировать или переопубликовать.
     *
     * <p>Короткое прохождение адаптивного режима снимает только выбранные
     * вопросы ({@code questionIds}), сохраняя их {@code order_number}:
     * порядок и адресация ветвления (код вопроса = позиция в definition)
     * остаются теми же, а пропущенные вопросы просто отсутствуют в наборе.
     * Пустой список — полный набор (прежнее поведение).
     */
    private void insertQuestionSnapshots(UUID instanceId, UUID versionId, List<UUID> questionIds) {

        String filter = questionIds == null || questionIds.isEmpty()
                ? ""
                : " AND q.id IN (" + placeholders(questionIds.size()) + ")";

        List<Object> params = new ArrayList<>(questionIds == null ? 2 : questionIds.size() + 2);
        params.add(instanceId);
        params.add(versionId);

        if (questionIds != null) {
            params.addAll(questionIds);
        }

        jdbc.update("""
                        INSERT INTO surveys.survey_instance_questions
                            (instance_id, template_version_id, template_question_id,
                             occurrence_number, order_number, question_text_snapshot,
                             question_type_snapshot, question_config_snapshot,
                             display_status)
                        SELECT ?, q.template_version_id, q.id, 1, q.order_number,
                               q.question_text_snapshot, q.question_type_code,
                               coalesce(q.config_jsonb, '{}'::jsonb), 'unknown'
                          FROM surveys.survey_template_questions q
                         WHERE q.template_version_id = ?
                        """ + filter + """
                         ORDER BY q.order_number
                        ON CONFLICT DO NOTHING
                        """,
                params.toArray()
        );
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    private int countQuestions(UUID versionId) {
        Integer total = jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_template_questions " +
                        "WHERE template_version_id = ?",
                Integer.class,
                versionId
        );

        return total == null ? 0 : total;
    }

    // ── Чтение назначений ───────────────────────────────────────────

    /**
     * Активные назначения пациента с активным расписанием и
     * опубликованной версией.
     *
     * Версия: {@code pinned_version_id}, если назначение закреплено,
     * иначе последняя published-версия шаблона. Архивные шаблоны и
     * версии в статусе draft сюда не попадают вовсе — прохождение
     * по неопубликованному опросу создать нельзя.
     */
    private List<AssignmentSchedule> loadAssignments(UUID patientId) {

        return jdbc.query("""
                        SELECT a.id AS assignment_id,
                               a.survey_template_id,
                               t.category_code,
                               t.category_label,
                               t.repeat_mode,
                               t.repeat_cycle_days,
                               t.repeat_low_score_percent,
                               t.repeat_low_score_absolute,
                               a.starts_at,
                               a.ends_at,
                               s.frequency_type,
                               s.time_of_day,
                               s.timezone_name,
                               s.weekdays,
                               s.month_day,
                               st.times AS times,
                               v.id AS version_id
                          FROM surveys.survey_assignments a
                          JOIN surveys.survey_templates t
                            ON t.id = a.survey_template_id
                          JOIN surveys.survey_assignment_schedules s
                            ON s.assignment_id = a.id AND s.is_active = true
                          LEFT JOIN LATERAL (
                               SELECT array_agg(x.time_of_day::text
                                                ORDER BY x.order_number, x.time_of_day) AS times
                                 FROM surveys.survey_schedule_times x
                                WHERE x.schedule_id = s.id
                          ) st ON true
                          JOIN LATERAL (
                               SELECT vv.id, vv.status
                                 FROM surveys.survey_template_versions vv
                                WHERE vv.survey_template_id = a.survey_template_id
                                  AND ((a.pinned_version_id IS NOT NULL
                                        AND vv.id = a.pinned_version_id)
                                       OR (a.pinned_version_id IS NULL
                                           AND vv.status = 'published'))
                                ORDER BY vv.version_number DESC
                                LIMIT 1
                          ) v ON true
                         WHERE a.patient_id = ?
                           AND a.is_active = true
                           AND t.is_archived = false
                           AND v.status = 'published'
                         ORDER BY a.created_at, s.created_at
                        """,
                (rs, rowNum) -> new AssignmentSchedule(
                        rs.getObject("assignment_id", UUID.class),
                        rs.getObject("survey_template_id", UUID.class),
                        rs.getObject("version_id", UUID.class),
                        normalizeCategory(rs.getString("category_code")),
                        rs.getString("category_label"),
                        SurveyRepeatSettings.of(
                                rs.getString("repeat_mode"),
                                rs.getObject("repeat_cycle_days", Integer.class),
                                rs.getObject("repeat_low_score_percent", Integer.class),
                                rs.getObject("repeat_low_score_absolute", Integer.class)
                        ),
                        rs.getString("frequency_type"),
                        readTime(rs.getObject("time_of_day", LocalTime.class)),
                        readZone(rs.getString("timezone_name")),
                        readTimes(rs.getArray("times")),
                        readWeekdays(rs.getArray("weekdays")),
                        rs.getObject("month_day", Integer.class),
                        rs.getObject("starts_at", OffsetDateTime.class),
                        rs.getObject("ends_at", OffsetDateTime.class)
                ),
                patientId
        );
    }

    /**
     * category_code в БД nullable (по умолчанию 'other'). Статистика
     * ждёт строку, поэтому пустое значение приводим к 'other' здесь,
     * а не в каждом потребителе.
     */
    private static String normalizeCategory(String categoryCode) {
        return categoryCode == null || categoryCode.isBlank()
                ? "other"
                : categoryCode;
    }

    private static LocalDate clampEnd(LocalDate from, LocalDate to) {
        LocalDate last = from.plusDays(MAX_RANGE_DAYS - 1L);
        return to.isAfter(last) ? last : to;
    }

    private static LocalTime readTime(LocalTime value) {
        return value != null ? value : DEFAULT_TIME;
    }

    /**
     * Зона назначения из {@code timezone_name}. Пустое или неизвестное
     * значение — зона расписания по умолчанию с {@code WARN}
     * ({@link ScheduleTime#zoneOrDefault}), а не молчаливый UTC.
     */
    private ZoneId readZone(String name) {
        return scheduleTime.zoneOrDefault(name);
    }
    /**
     * Времена режима times из survey_schedule_times. Значения приходят
     * строкой вида «09:00:00» (агрегат собирается как ::text), чтобы не
     * зависеть от того, во что драйвер отобразит колонку TIME.
     */
    private static List<LocalTime> readTimes(Array array) {
        if (array == null) {
            return List.of();
        }

        try {
            Object raw = array.getArray();

            if (!(raw instanceof Object[] values)) {
                return List.of();
            }

            List<LocalTime> times = new ArrayList<>();

            for (Object value : values) {
                if (value == null) {
                    continue;
                }

                try {
                    times.add(LocalTime.parse(String.valueOf(value).trim()));
                } catch (RuntimeException e) {
                    // Одно битое время не отменяет остальные.
                }
            }

            return times;
        } catch (java.sql.SQLException | RuntimeException e) {
            return List.of();
        }
    }

    private static List<Integer> readWeekdays(Array array) {
        if (array == null) {
            return List.of();
        }

        try {
            Object raw = array.getArray();

            if (!(raw instanceof Object[] values)) {
                return List.of();
            }

            List<Integer> days = new ArrayList<>();
            for (Object value : values) {
                if (value instanceof Number number) {
                    days.add(number.intValue());
                }
            }
            return days;
        } catch (java.sql.SQLException | RuntimeException e) {
            return List.of();
        }
    }

    /**
     * Назначение и его расписание в том виде, в каком они нужны
     * генератору. Записи неизменяемые — читаются один раз на вызов.
     *
     * <p>Видимость — пакетная, а не приватная: правило
     * {@link SurveyInstanceGenerator#dueStarts} проверяется unit-тестом без
     * БД, и тесту нужна эта запись как вход.
     */
    record AssignmentSchedule(
            UUID assignmentId,
            UUID templateId,
            UUID versionId,
            // Категория шаблона: по ней статистика считает пропуски.
            // Для создания прохождений не используется.
            String categoryCode,
            // Подпись категории для показа (может быть null).
            String categoryLabel,
            // Режим повторных прохождений шаблона (миграция 35): в адаптивном
            // прохождение может стать коротким.
            SurveyRepeatSettings repeatSettings,
            String frequencyType,
            LocalTime time,
            ZoneId zone,
            List<LocalTime> times,
            List<Integer> weekdays,
            Integer monthDay,
            OffsetDateTime startsAt,
            OffsetDateTime endsAt
    ) {

        /** Времена суток, на которые создаётся прохождение. */
        List<LocalTime> timesOfDay() {

            if ("times".equalsIgnoreCase(String.valueOf(frequencyType).trim())
                    && !times.isEmpty()) {
                return times;
            }

            return List.of(time);
        }

        /** Срабатывает ли расписание в эту дату. */
        boolean firesOn(LocalDate date) {
            return SurveyInstanceGenerator.firesOn(frequencyType, weekdays, monthDay, date);
        }

        /**
         * Действует ли назначение в эту дату. Границы сравниваются по
         * дате в зоне расписания: назначение, выданное в 15:00,
         * действует с этого дня, даже если время опроса было утром.
         */
        boolean covers(LocalDate date) {

            if (startsAt != null
                    && date.isBefore(startsAt.atZoneSameInstant(zone).toLocalDate())) {
                return false;
            }

            return endsAt == null
                    || !date.isAfter(endsAt.atZoneSameInstant(zone).toLocalDate());
        }
    }

    /**
     * Правило «срабатывает ли расписание в дату» без БД — то же, что
     * использует генератор и (через {@link #expectedDays}) статистика.
     *
     * Режим {@code weekdays} — историческое значение реестра
     * {@code surveys.schedule_modes} («По будням»): это {@code weekly},
     * а если массив дней пуст — будни Пн–Пт. Раньше он попадал в
     * {@code default -> false} и назначение молча не срабатывало никогда.
     */
    static boolean firesOn(
            String frequencyType,
            List<Integer> weekdays,
            Integer monthDay,
            LocalDate date
    ) {

        String mode = frequencyType == null
                ? ""
                : frequencyType.toLowerCase(Locale.ROOT).trim();

        return switch (mode) {
            case "daily", "times" -> true;
            case "weekly" -> weekdays.contains(date.getDayOfWeek().getValue());
            case "weekdays" -> {
                List<Integer> days = weekdays.isEmpty() ? BUSINESS_DAYS : weekdays;
                yield days.contains(date.getDayOfWeek().getValue());
            }
            case "monthly" -> monthDay != null && monthDay == date.getDayOfMonth();
            // custom — правило задано текстом, машинного нет.
            default -> false;
        };
    }

    /**
     * Громко сообщает о режиме, который генератор не понимает: раньше
     * такое назначение просто никогда не срабатывало. Пишем один раз на
     * пару «назначение + режим», иначе каждый запрос списка давал бы
     * строку в логе.
     */
    private static void warnIfUnknownMode(AssignmentSchedule assignment) {

        String mode = assignment.frequencyType() == null
                ? ""
                : assignment.frequencyType().toLowerCase(Locale.ROOT).trim();

        if (KNOWN_MODES.contains(mode)) {
            return;
        }

        if (WARNED_MODES.add(assignment.assignmentId() + ":" + mode)) {
            log.warn(
                    "Назначение {}: неизвестный режим расписания frequency_type={} — "
                            + "прохождения по нему не создаются",
                    assignment.assignmentId(),
                    mode.isEmpty() ? "(пусто)" : mode
            );
        }
    }
}
