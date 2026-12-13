package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.backend.dto.AnswerDto;
import org.backend.dto.SurveyCompletionDto;
import org.backend.dto.SurveyInstanceDto;
import org.backend.dto.SurveyQuestionDto;
import org.backend.dto.SurveyRuleDto;
import org.backend.exception.ApiErrors;
import org.backend.model.*;
import org.backend.model.enums.Status;
import org.backend.model.enums.SurveyType;
import org.backend.repository.*;
import org.backend.security.CryptoService;
import org.backend.time.ScheduleTime;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class SurveyService {

    /** Сколько дней вперёд отдаём по умолчанию (GET /api/surveys без параметров). */
    public static final int DEFAULT_RANGE_DAYS = 3;

    /** Единственный формат ответа, который сервер пока умеет писать (см. TODO(api-v2)). */
    private static final String SUPPORTED_ANSWER_KIND = "text";

    /**
     * Варианты yes_no для клиента: индекс 0 — «Да», 1 — «Нет».
     *
     * <p>Подставляются, если в проекции нет вариантов или все подписи пустые
     * (см. {@link SurveyProjectionWriter} и миграцию
     * {@code 42_yesno_projection_repair.sql}): правило перехода ссылается на
     * {@code optionIndex}, а мобильное приложение выбирает вариант по индексу,
     * поэтому у yes_no их всегда должно быть два.
     */
    private static final List<String> YES_NO_OPTIONS = List.of("Да", "Нет");

    /**
     * Вставка ответа: конфликт по уникальному индексу
     * {@code idx_answers_client_id} гасится самим INSERT, поэтому пустой
     * {@code RETURNING} означает «этот client_id уже сохранён».
     */
    private static final String ANSWER_INSERT_SQL = """
            INSERT INTO surveys.answers
                (instance_question_id, template_question_id, answer_kind, value_text,
                 answered_at, client_id, author_account_id, source)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT DO NOTHING
            RETURNING id
            """;

    private final SurveyQuestionOptionRepository surveyQuestionOptionRepository;
    private final SurveyInstanceQuestionRepository surveyInstanceQuestionRepository;
    private final SurveyInstanceRepository surveyInstanceRepository;
    private final AnswerRepository answerRepository;
    private final CryptoService crypto;
    private final JdbcTemplate jdbc;
    private final SurveyInstanceGenerator instanceGenerator;
    private final ScheduleTime scheduleTime;
    private final SurveyRoutingRules routingRules;
    private final ClinicianHistoryService clinicianHistory;

    public SurveyService(
            SurveyQuestionOptionRepository surveyQuestionOptionRepository,
            SurveyInstanceQuestionRepository surveyInstanceQuestionRepository,
            SurveyInstanceRepository surveyInstanceRepository,
            AnswerRepository answerRepository,
            CryptoService crypto,
            JdbcTemplate jdbc,
            SurveyInstanceGenerator instanceGenerator,
            ScheduleTime scheduleTime,
            SurveyRoutingRules routingRules,
            ClinicianHistoryService clinicianHistory
    ) {
        this.answerRepository = answerRepository;
        this.surveyInstanceQuestionRepository = surveyInstanceQuestionRepository;
        this.surveyQuestionOptionRepository = surveyQuestionOptionRepository;
        this.surveyInstanceRepository = surveyInstanceRepository;
        this.crypto = crypto;
        this.jdbc = jdbc;
        this.instanceGenerator = instanceGenerator;
        this.scheduleTime = scheduleTime;
        this.routingRules = routingRules;
        this.clinicianHistory = clinicianHistory;
    }

    @Transactional
    public SurveyInstanceDto getSurvey(UUID id, UUID patientId) {
        SurveyInstance surveyInstance = surveyInstanceRepository.findById(id)
                .orElseThrow(() -> ApiErrors.notFound(ApiErrors.SURVEY_NOT_FOUND));

        requireOwnership(surveyInstance, patientId);

        List<SurveyInstanceQuestion> questionsInSurvey =
                surveyInstanceQuestionRepository.findByInstanceIdOrderByOrderNumber(id);

        List<SurveyQuestionDto> questionDtos = toQuestionDtos(questionsInSurvey);

        Map<UUID, JsonNode> definitions = readDefinitions(List.of(surveyInstance));

        SurveyInstanceDto dto = toInstanceDto(surveyInstance, questionDtos);
        dto.setRules(rulesOf(definitions, surveyInstance, questionDtos));
        return dto;
    }

    /**
     * Сохраняет пакет ответов одного прохождения (мобильный клиент
     * присылает массив). Повтор с тем же clientId безопасен: такой
     * ответ пропускается (идемпотентность).
     * <p>
     * Коды ошибок: нет прохождения — {@code 404}; прохождение чужое —
     * {@code 403}; пустой пакет, ответ без идентификатора вопроса и
     * вопрос другого прохождения — {@code 400}: это данные запроса,
     * а не права доступа (владение прохождением уже проверено).
     * <p>
     * TODO(api-v2): сейчас любой ответ пишется как answer_kind='text'
     * в value_text. Для single_choice/multiple_choice нужен маппинг
     * в value_jsonb + surveys.survey_answer_option_selections,
     * для number/date/boolean — соответствующие колонки value_*.
     */
    @Transactional
    public void saveAnswers(UUID surveyInstanceId, List<AnswerDto> answerDtos, UUID patientId, UUID accountId) {
        SurveyInstance surveyInstance = surveyInstanceRepository.findById(surveyInstanceId)
                .orElseThrow(() -> ApiErrors.notFound(ApiErrors.SURVEY_INSTANCE_NOT_FOUND));

        requireOwnership(surveyInstance, patientId);
        requireAnswers(answerDtos);

        writeAnswers(surveyInstance, answerDtos, accountId, "patient");
    }

    /**
     * Ответы врача за пациента из кабинета. Запись та же, что у пациента
     * (шифрование value_text, display_status='answered', пересчёт прогресса),
     * но проверки «пациент = текущий аккаунт» нет: доступ проверяет
     * ClinicianAccess по роли, а прохождение может принадлежать любому
     * пациенту (все пациенты видны всем врачам).
     *
     * Отсутствующее прохождение — 404, а не 500: кабинет работает по
     * идентификатору из интерфейса, и «не найдено» — нормальный ответ.
     * Пустой пакет — 400, как и у пациента.
     */
    @Transactional
    public void saveAnswersAsClinician(UUID surveyInstanceId, List<AnswerDto> answerDtos, UUID accountId) {
        SurveyInstance surveyInstance = surveyInstanceRepository.findById(surveyInstanceId)
                .orElseThrow(() -> ApiErrors.notFound(ApiErrors.SURVEY_INSTANCE_NOT_FOUND));

        requireAnswers(answerDtos);

        writeAnswers(surveyInstance, answerDtos, accountId, "clinician");
    }

    /**
     * Пакет ответов не должен быть пустым: пустой {@code POST} — ошибка
     * клиента, а не «успех без записи». Оба клиента репозитория пустой
     * массив не отправляют (мобильный {@code RemoteAnswerUploader} выходит
     * при пустом списке, конструктор проверяет длину до запроса).
     */
    private static void requireAnswers(List<AnswerDto> answerDtos) {
        if (answerDtos == null || answerDtos.isEmpty()) {
            throw ApiErrors.badRequest("Список ответов пуст");
        }
    }

    /**
     * Общая запись пакета ответов: используется пациентом и врачом.
     *
     * @param authorAccountId аккаунт, от чьего имени пишется ответ
     *                        (пациент — из токена пациента, врач — из токена
     *                        врача). Пишется в surveys.answers.author_account_id.
     * @param source          {@code "patient"} или {@code "clinician"} — кто
     *                        сохранил (surveys.answers.source).
     */
    private void writeAnswers(
            SurveyInstance surveyInstance,
            List<AnswerDto> answerDtos,
            UUID authorAccountId,
            String source
    ) {
        for (AnswerDto answerDto : answerDtos) {
            /*
             * Ответ без номера вопроса раньше молча пропускался: пациент
             * видел «сохранено», а ответа в БД не было. Теперь это 400 —
             * клиент узнаёт, что данные не приняты.
             */
            if (answerDto == null || answerDto.getSurveyInstanceQuestionId() == null) {
                throw ApiErrors.badRequest("Ответ без идентификатора вопроса");
            }

            // Формат проверяем до любых записей: это данные запроса (400).
            String answerKind = resolveAnswerKind(answerDto);

            // Идемпотентность: ответ уже сохранён (повтор после обрыва).
            if (answerDto.getClientId() != null && !answerDto.getClientId().isBlank()
                    && answerRepository.existsByClientId(answerDto.getClientId())) {
                continue;
            }

            SurveyInstanceQuestion surveyInstanceQuestion = surveyInstanceQuestionRepository
                    .findById(answerDto.getSurveyInstanceQuestionId())
                    .orElseThrow(() -> ApiErrors.notFound("Вопрос не найден"));

            if (!surveyInstanceQuestion.getInstance().getId().equals(surveyInstance.getId())) {
                /*
                 * Вопрос существует, но из другого прохождения: это данные
                 * запроса (400), а не права доступа — к самому прохождению
                 * доступ уже проверен (requireOwnership / роль врача).
                 */
                throw ApiErrors.badRequest("Вопрос не принадлежит этому опросу");
            }

            Answer answer = new Answer();
            answer.setClientId(answerDto.getClientId());
            answer.setInstanceQuestion(surveyInstanceQuestion);
            answer.setTemplateQuestion(surveyInstanceQuestion.getTemplateQuestion());
            answer.setAnswerKind(answerKind);
            answer.setValueText(crypto.encrypt(resolveValueText(answerDto)));
            answer.setAnsweredAt(resolveAnsweredAt(surveyInstance, answerDto));
            answer.setAuthorAccountId(authorAccountId);
            answer.setSource(source);

            if (!insertAnswer(answer)) {
                /*
                 * Тот же client_id уже записан (гонка повторного пакета).
                 * Пакет продолжаем: раньше уникальный индекс давал 500 и
                 * откатывал все ответы клиента.
                 */
                continue;
            }

            surveyInstanceQuestion.setDisplayStatus("answered");
            surveyInstanceQuestionRepository.save(surveyInstanceQuestion);
        }

        recomputeProgress(surveyInstance);
    }

    /**
     * Запись строки ответа с {@code ON CONFLICT DO NOTHING} по уникальному
     * индексу {@code idx_answers_client_id}.
     *
     * Ловить ошибку вместо ON CONFLICT нельзя: в PostgreSQL сбой оператора
     * переводит транзакцию в состояние «aborted», и продолжение пакета всё
     * равно упало бы на следующем запросе. Поэтому конфликт гасит INSERT,
     * а {@code DuplicateKeyException} остаётся страховкой на случай других
     * уникальных ограничений — трактуется так же: «уже сохранён».
     *
     * @return {@code true}, если ответ действительно записан
     */
    private boolean insertAnswer(Answer answer) {
        try {
            List<UUID> inserted = jdbc.query(
                    ANSWER_INSERT_SQL,
                    (rs, rowNum) -> rs.getObject(1, UUID.class),
                    answer.getInstanceQuestion().getId(),
                    answer.getTemplateQuestion().getId(),
                    answer.getAnswerKind(),
                    answer.getValueText(),
                    answer.getAnsweredAt(),
                    answer.getClientId(),
                    answer.getAuthorAccountId(),
                    answer.getSource()
            );

            return !inserted.isEmpty();
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /**
     * Формат ответа. Пишем только {@code answer_kind='text'} (см. TODO(api-v2)):
     * раньше kind из запроса попадал в БД как есть, и клиент с
     * {@code kind='number'} без {@code value_number} валил CHECK в БД —
     * это ошибка клиента, отданная как 500 с откатом всего пакета.
     */
    private String resolveAnswerKind(AnswerDto answerDto) {
        String kind = answerDto.getAnswerKind();

        if (kind == null || kind.isBlank()) {
            return SUPPORTED_ANSWER_KIND;
        }

        if (!SUPPORTED_ANSWER_KIND.equalsIgnoreCase(kind.trim())) {
            throw ApiErrors.badRequest("Формат ответа пока поддерживается только text");
        }

        return SUPPORTED_ANSWER_KIND;
    }

    /**
     * Время ответа. Клиентское — только подсказка: из будущего не
     * принимаем (иначе медотметку можно сдвинуть вперёд), и раньше начала
     * прохождения тоже (иначе ответ датируется задним числом) — в этих
     * случаях пишем серверное «сейчас».
     */
    private OffsetDateTime resolveAnsweredAt(SurveyInstance surveyInstance, AnswerDto answerDto) {
        OffsetDateTime now = scheduleTime.now();
        OffsetDateTime client = answerDto.getAnsweredAt();

        if (client == null || client.isAfter(now)) {
            return now;
        }

        OffsetDateTime startedAt = surveyInstance.getStartedAt();

        if (startedAt != null && client.isBefore(startedAt)) {
            return now;
        }

        return client;
    }

    /**
     * Для answer_kind='text' CHECK в БД требует непустой value_text,
     * поэтому null заменяем пустой строкой.
     */
    private String resolveValueText(AnswerDto answerDto) {
        String value = answerDto.getAnswerValue();
        return value != null ? value : "";
    }

    /**
     * Пересчитывает прогресс по фактическим ответам, а не инкрементом:
     * так повторный/изменённый ответ не выводит questions_answered за
     * questions_total (CHECK в БД) и не завышает счётчик.
     *
     * <p><b>Завершённое прохождение не откатывается.</b> Переход в
     * {@code completed} — только вперёд: статус {@code active}/{@code partial}
     * ставится генератором, а не сохранением ответов, и у завершённого опроса
     * он не возвращается ни при дописывании ответа, ни при ветвлении, где
     * {@code answered < questions_total} (пациент не может ответить на
     * пропущенные ветками вопросы). Явное завершение
     * ({@link #completeSurvey}) тем более не должно «открываться» следующим
     * сохранением ответа.
     *
     * <p>Переход в {@code completed} пишет событие {@code survey_completed} в
     * ленту кабинета (миграция 31) — только при этом переходе, а не на каждом
     * сохранении пакета: {@link ClinicianHistoryService} разошлёт его врачам, у
     * кого пациент в «моих». Сбой ленты не отменяет сохранение ответов.
     */
    private void recomputeProgress(SurveyInstance surveyInstance) {
        long answered = surveyInstanceQuestionRepository
                .countByInstanceIdAndDisplayStatus(surveyInstance.getId(), "answered");

        surveyInstance.setQuestionsAnswered(
                (int) Math.min(answered, surveyInstance.getQuestionsTotal())
        );

        boolean wasCompleted = surveyInstance.getStatus() == Status.completed;

        /*
         * Условие «!wasCompleted» — не оптимизация, а инвариант: счётчик
         * ответов может уменьшиться (пересчёт по строкам), а завершённость —
         * нет. Ветка не переводит completed обратно в active/partial.
         */
        if (!wasCompleted
                && surveyInstance.getQuestionsTotal() > 0
                && answered >= surveyInstance.getQuestionsTotal()) {
            surveyInstance.setStatus(Status.completed);
            if (surveyInstance.getCompletedAt() == null) {
                surveyInstance.setCompletedAt(resolveCompletedAt(surveyInstance));
            }
        }

        surveyInstanceRepository.save(surveyInstance);

        if (!wasCompleted && surveyInstance.getStatus() == Status.completed) {
            clinicianHistory.recordSurveyCompleted(surveyInstance.getId());
        }
    }

    /**
     * Явное завершение прохождения пациентом
     * ({@code POST /api/surveys/{instanceId}/complete}).
     *
     * <h2>Зачем отдельный вызов</h2>
     *
     * <p>{@link #recomputeProgress} ставит {@code completed} только когда
     * отвечены <b>все</b> вопросы ({@code answered >= questions_total}). В
     * опросе с ветвлением часть вопросов пациенту не показывается, поэтому
     * «отвечено всё, что показывали» никогда не дотягивает до
     * {@code questions_total}, и пройти опрос до конца было нельзя. Теперь
     * завершение — решение пациента: сервер ставит {@code completed},
     * {@code completed_at} и пишет событие {@code survey_completed} в ленту
     * кабинета — ровно так же, как при автоматическом завершении.
     *
     * <h2>Правила</h2>
     *
     * <ul>
     *   <li>нет прохождения или оно чужое — {@code 404}. Чужое неотличимо от
     *       несуществующего намеренно: иначе по коду ответа можно перебрать
     *       идентификаторы чужих прохождений (в отличие от
     *       {@link #saveAnswers}, где владение проверено раньше и чужое —
     *       {@code 403});</li>
     *   <li>прохождение отменено ({@code abandoned}) — {@code 409}:
     *       отменённое прохождение не «дозавершается»;</li>
     *   <li><b>идемпотентно</b>: повторный вызов по завершённому прохождению
     *       отвечает {@code 200} с прежним мгновением {@code completedAt},
     *       ничего не записывая и не дублируя событие ленты;</li>
     *   <li>{@code questions_answered} — фактически отвеченные вопросы
     *       (при ветвлении меньше {@code questions_total});</li>
     *   <li>{@code completed_at} — не раньше {@code started_at} (CHECK
     *       {@code survey_instances_check}): прохождение «на сегодня, 20:00»,
     *       завершённое днём, получает время начала.</li>
     * </ul>
     *
     * @param surveyInstanceId {@code surveys.survey_instances.id}
     * @param patientId        {@code users.users.id} из токена пациента
     * @return {@code status = completed} и время завершения
     */
    @Transactional
    public SurveyCompletionDto completeSurvey(UUID surveyInstanceId, UUID patientId) {
        SurveyInstance surveyInstance = surveyInstanceRepository.findById(surveyInstanceId)
                .orElseThrow(() -> ApiErrors.notFound(ApiErrors.SURVEY_INSTANCE_NOT_FOUND));

        // Чужое прохождение — тот же 404: существование чужой строки не раскрываем.
        if (surveyInstance.getUser() == null
                || !surveyInstance.getUser().getId().equals(patientId)) {
            throw ApiErrors.notFound(ApiErrors.SURVEY_INSTANCE_NOT_FOUND);
        }

        if (surveyInstance.getStatus() == Status.abandoned) {
            throw ApiErrors.conflict("Прохождение отменено: завершить нельзя");
        }

        boolean wasCompleted = surveyInstance.getStatus() == Status.completed;

        // Идемпотентность: завершённое прохождение не трогаем — время завершения
        // остаётся тем, что записано при первом вызове (или при автоматическом
        // завершении), событие повторно не пишется.
        if (wasCompleted && surveyInstance.getCompletedAt() != null) {
            return completionDto(surveyInstance);
        }

        long answered = surveyInstanceQuestionRepository
                .countByInstanceIdAndDisplayStatus(surveyInstance.getId(), "answered");

        surveyInstance.setQuestionsAnswered(
                (int) Math.min(answered, surveyInstance.getQuestionsTotal())
        );
        surveyInstance.setStatus(Status.completed);

        if (surveyInstance.getCompletedAt() == null) {
            surveyInstance.setCompletedAt(resolveCompletedAt(surveyInstance));
        }

        surveyInstanceRepository.save(surveyInstance);

        if (!wasCompleted) {
            clinicianHistory.recordSurveyCompleted(surveyInstance.getId());
        }

        return completionDto(surveyInstance);
    }

    /**
     * Ответ завершения: время в зоне расписания ({@link ScheduleTime}), а не
     * в той, в какой его вернул драйвер.
     *
     * <p>Свежее завершение держит {@code completed_at} в памяти процесса
     * (смещение {@code +03:00}), а повторный вызов читает строку из БД, и
     * PostgreSQL отдаёт то же мгновение с {@code Z}. Одна и та же операция
     * отвечала бы разными строками: клиент, сравнивающий ISO-строки (или
     * кэширующий ответ), видел бы «время изменилось». Зона расписания даёт
     * одинаковое представление для обоих случаев; само мгновение в БД не
     * меняется.
     */
    private SurveyCompletionDto completionDto(SurveyInstance surveyInstance) {
        OffsetDateTime completedAt = surveyInstance.getCompletedAt();

        return new SurveyCompletionDto(
                "completed",
                completedAt == null
                        ? null
                        : completedAt.atZoneSameInstant(scheduleTime.zone()).toOffsetDateTime()
        );
    }

    /**
     * Время завершения не может быть раньше времени начала: CHECK
     * `survey_instances_check` в БД это запрещает.
     *
     * Генератор ставит начало прохождения на время из расписания,
     * а оно может быть ещё не наступившим (опрос «на сегодня, 20:00»,
     * а пациент ответил днём). Завершать такой опрос раньше нельзя —
     * иначе прохождение нельзя ни пройти, ни сохранить.
     */
    private OffsetDateTime resolveCompletedAt(SurveyInstance surveyInstance) {
        OffsetDateTime now = scheduleTime.now();
        OffsetDateTime startedAt = surveyInstance.getStartedAt();

        return startedAt != null && now.isBefore(startedAt) ? startedAt : now;
    }

    /**
     * Прохождения на диапазон дат: сначала генератор разворачивает
     * расписания назначений в конкретные прохождения, потом читаем
     * то, что реально лежит в БД за этот диапазон.
     *
     * Диапазон уже проверен контроллером (from ≤ to), а ограничение
     * в 31 день держит сам генератор.
     *
     * Читается фиксированным числом запросов, а не «на каждое
     * прохождение» (волна 2c, §2.4 плана):
     * <ol>
     *   <li>прохождения за окно (шаблон и версия — тем же запросом,
     *       см. {@link SurveyInstanceRepository});</li>
     *   <li>вопросы всех этих прохождений по {@code IN (instanceIds)};</li>
     *   <li>варианты ответа всех этих вопросов по {@code IN (questionIds)};</li>
     *   <li>расписания всех назначений по {@code IN (assignmentIds)}.</li>
     * </ol>
     * Сборка DTO идёт из {@code Map}, поэтому выдача та же: порядок
     * прохождений — {@code startedAt}, порядок вопросов — {@code order_number},
     * подписи вариантов — {@code order_number}, {@code date} — в зоне
     * расписания назначения (ночное прохождение не съезжает на вчера),
     * {@code surveyType} — по {@code frequency_type}.
     *
     * <p>Прохождения удалённых пациентом опросов отбрасываются после чтения:
     * актуально прохождение, если {@code assignment_id IS NULL} либо его
     * назначение активно (см. {@link #isCurrent}). История этих прохождений
     * не затрагивается.
     */
    @Transactional
    public List<SurveyInstanceDto> getSurveys(UUID patientId, LocalDate from, LocalDate to) {

        if (from == null || to == null || from.isAfter(to)) {
            return List.of();
        }

        instanceGenerator.generate(patientId, from, to);

        /*
         * Окно чтения шире диапазона на день с каждой стороны:
         * прохождение за дату в часовом поясе расписания может лежать
         * в UTC по соседним суткам. Границы окна считаются в той же зоне
         * расписания, что и дата в DTO, иначе ночные прохождения
         * выпадали бы из диапазона. Точную границу задаёт фильтр по
         * дате прохождения ниже.
         */
        ZoneId zone = scheduleTime.zone();

        OffsetDateTime windowStart =
                from.minusDays(1).atStartOfDay(zone).toOffsetDateTime();
        OffsetDateTime windowEnd =
                to.plusDays(2).atStartOfDay(zone).toOffsetDateTime();

        List<SurveyInstance> instances = new ArrayList<>(surveyInstanceRepository
                .findByUserIdAndStartedAtBetween(patientId, windowStart, windowEnd));
        instances.sort(Comparator.comparing(SurveyInstance::getStartedAt));

        if (instances.isEmpty()) {
            return List.of();
        }

        /*
         * Прохождения удалённых пациентом опросов в список не попадают:
         * DELETE /api/surveys/{templateId}/assignment гасит назначение
         * (is_active = false), но прохождения и ответы остаются в БД (на них
         * ссылаются FK и статистика врача). Семантика — как в StatisticsService:
         * прохождение актуально, если assignment_id IS NULL (публичный/старый
         * сценарий и запись врача «на приёме») либо его назначение активно.
         * Историю это не трогает — её отдаёт StatisticsService.getHistory.
         */
        Set<UUID> activeAssignments = activeAssignmentIds(patientId);
        instances.removeIf(instance -> !isCurrent(instance, activeAssignments));

        if (instances.isEmpty()) {
            return List.of();
        }

        Map<UUID, List<SurveyInstanceQuestion>> questionsByInstance =
                loadInstanceQuestions(instances);

        Map<UUID, List<String>> optionLabels = loadOptionLabels(
                questionsByInstance.values().stream()
                        .flatMap(Collection::stream)
                        .toList()
        );

        Map<UUID, AssignmentScheduleInfo> schedules = readAssignmentSchedules(instances);

        Map<UUID, JsonNode> definitions = readDefinitions(instances);

        List<SurveyInstanceDto> result = new ArrayList<>(instances.size());

        for (SurveyInstance instance : instances) {

            List<SurveyQuestionDto> questionDtos = questionsByInstance
                    .getOrDefault(instance.getId(), List.of())
                    .stream()
                    .map(question -> toDto(
                            question,
                            optionLabels.getOrDefault(
                                    question.getTemplateQuestion().getId(),
                                    List.of()
                            )
                    ))
                    .toList();

            SurveyInstanceDto dto = toInstanceDto(
                    instance,
                    questionDtos,
                    scheduleOf(schedules, instance.getAssignmentId())
            );

            dto.setRules(rulesOf(definitions, instance, questionDtos));

            if (withinRange(dto.getDate(), from, to)) {
                result.add(dto);
            }
        }

        return result;
    }

    /** Прохождения → их вопросы: один запрос на весь список. */
    private Map<UUID, List<SurveyInstanceQuestion>> loadInstanceQuestions(
            List<SurveyInstance> instances
    ) {

        Map<UUID, List<SurveyInstanceQuestion>> byInstance = new LinkedHashMap<>();

        List<UUID> instanceIds = instances.stream()
                .map(SurveyInstance::getId)
                .toList();

        for (SurveyInstanceQuestion question
                : surveyInstanceQuestionRepository.findAllByInstanceIds(instanceIds)) {

            byInstance
                    .computeIfAbsent(question.getInstance().getId(), id -> new ArrayList<>())
                    .add(question);
        }

        return byInstance;
    }

    /**
     * Подписи вариантов ответа для пачки вопросов: один запрос вместо
     * запроса на каждый вопрос. Внутри вопроса порядок — {@code order_number},
     * как у прежнего {@code findByTemplateQuestionIdOrderByOrderNumber}.
     */
    private Map<UUID, List<String>> loadOptionLabels(
            Collection<SurveyInstanceQuestion> instanceQuestions
    ) {

        if (instanceQuestions.isEmpty()) {
            return Map.of();
        }

        List<UUID> templateQuestionIds = instanceQuestions.stream()
                .map(question -> question.getTemplateQuestion().getId())
                .distinct()
                .toList();

        Map<UUID, List<String>> labels = new LinkedHashMap<>();

        for (SurveyQuestionOption option
                : surveyQuestionOptionRepository.findAllByTemplateQuestionIds(templateQuestionIds)) {

            labels
                    .computeIfAbsent(option.getTemplateQuestion().getId(), id -> new ArrayList<>())
                    .add(option.getLabel());
        }

        return labels;
    }

    /** Вопросы прохождения → DTO, с вариантами ответа из одной пачки. */
    private List<SurveyQuestionDto> toQuestionDtos(List<SurveyInstanceQuestion> instanceQuestions) {

        Map<UUID, List<String>> optionLabels = loadOptionLabels(instanceQuestions);

        return instanceQuestions.stream()
                .map(question -> toDto(
                        question,
                        optionLabels.getOrDefault(question.getTemplateQuestion().getId(), List.of())
                ))
                .toList();
    }

    private static boolean withinRange(String isoDate, LocalDate from, LocalDate to) {

        if (isoDate == null) {
            return false;
        }

        LocalDate date = LocalDate.parse(isoDate);
        return !date.isBefore(from) && !date.isAfter(to);
    }

    /**
     * Совместимость со старым клиентом: те же прохождения, что и
     * GET /api/surveys?from&to, но только за сегодня.
     *
     * «Сегодня» — в зоне расписания ({@link ScheduleTime}), той же, что
     * у списка, статистики и кабинета: иначе ночью 00:00–03:00 MSK
     * {@code /api/surveys} и {@code /api/surveys/today} отвечали за
     * разные дни.
     */
    @Transactional
    public List<SurveyInstanceDto> getTodaySurveys(UUID userId) {
        LocalDate today = scheduleTime.today();
        return getSurveys(userId, today, today);
    }

    /** Прохождение принадлежит пациенту, иначе — 403. */
    private void requireOwnership(SurveyInstance surveyInstance, UUID patientId) {
        if (surveyInstance.getUser() == null
                || !surveyInstance.getUser().getId().equals(patientId)) {
            throw ApiErrors.forbidden("Чужое прохождение опроса");
        }
    }

    /**
     * Активные назначения пациента — одно чтение на запрос списка (а не
     * запрос на каждое прохождение). То же множество, что у
     * {@link StatisticsService}: прохождение «актуально», если его
     * назначение не погашено.
     */
    private Set<UUID> activeAssignmentIds(UUID patientId) {
        List<UUID> ids = surveyInstanceRepository.findActiveAssignmentIds(patientId);
        return ids == null || ids.isEmpty() ? Set.of() : new HashSet<>(ids);
    }

    /**
     * Актуально ли прохождение для списка опросов.
     *
     * <p>{@code assignment_id IS NULL} — назначения нет: публичный/старый
     * сценарий и прохождение «на приёме» у врача
     * ({@link SurveyInstanceGenerator#ensureInstance}). Такое прохождение
     * остаётся в списке: пациент не мог его «удалить», а запись врача на
     * приёме — клинически значимые данные. Удалённым считается только
     * прохождение с погашенным (или неизвестным) назначением.
     */
    private static boolean isCurrent(SurveyInstance instance, Set<UUID> activeAssignments) {
        return instance.getAssignmentId() == null
                || activeAssignments.contains(instance.getAssignmentId());
    }

    private SurveyInstanceDto toInstanceDto(SurveyInstance instance, List<SurveyQuestionDto> questions) {
        return toInstanceDto(instance, questions, readAssignmentSchedule(instance));
    }

    /**
     * DTO прохождения из заранее прочитанного расписания: список
     * прохождений берёт расписания одной пачкой и отдаёт сюда готовое
     * значение (для прохождения без назначения — {@link AssignmentScheduleInfo#NONE}).
     */
    private SurveyInstanceDto toInstanceDto(
            SurveyInstance instance,
            List<SurveyQuestionDto> questions,
            AssignmentScheduleInfo schedule
    ) {
        SurveyInstanceDto dto = SurveyInstanceDto.fromEntity(
                instance,
                questions,
                resolveScheduleZone(schedule.timezoneName())
        );
        dto.setSurveyType(resolveSurveyType(schedule.frequencyType()));
        return dto;
    }

    /**
     * Периодичность и зона расписания прохождения: из назначения
     * (survey_assignments → survey_assignment_schedules). Один запрос
     * на прохождение вместо двух: и тип опроса, и зона нужны вместе.
     * Пачечный вариант — {@link #readAssignmentSchedules(List)}.
     */
    private AssignmentScheduleInfo readAssignmentSchedule(SurveyInstance instance) {
        UUID assignmentId = instance.getAssignmentId();

        if (assignmentId == null) {
            return AssignmentScheduleInfo.NONE;
        }

        List<AssignmentScheduleInfo> rows = jdbc.query(
                "SELECT frequency_type, timezone_name " +
                        "FROM surveys.survey_assignment_schedules " +
                        "WHERE assignment_id = ? AND is_active = true " +
                        "ORDER BY created_at LIMIT 1",
                (rs, rowNum) -> new AssignmentScheduleInfo(
                        rs.getString("frequency_type"),
                        rs.getString("timezone_name")
                ),
                assignmentId
        );

        return rows.isEmpty() ? AssignmentScheduleInfo.NONE : rows.get(0);
    }

    /**
     * Расписания всех назначений списка прохождений: один запрос по
     * {@code IN (assignmentIds)} вместо запроса на каждое прохождение.
     *
     * Семантика прежняя: берётся активное расписание, и при нескольких
     * активных — самое раннее по {@code created_at} (как {@code LIMIT 1}
     * в одиночном запросе). У прохождения без назначения или без
     * активного расписания в Map записи нет — вызывающий берёт
     * {@link AssignmentScheduleInfo#NONE}.
     */
    private Map<UUID, AssignmentScheduleInfo> readAssignmentSchedules(
            List<SurveyInstance> instances
    ) {

        List<UUID> assignmentIds = instances.stream()
                .map(SurveyInstance::getAssignmentId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        if (assignmentIds.isEmpty()) {
            return Map.of();
        }

        String sql = "SELECT assignment_id, frequency_type, timezone_name "
                + "FROM surveys.survey_assignment_schedules "
                + "WHERE assignment_id IN (" + placeholders(assignmentIds.size()) + ") "
                + "AND is_active = true "
                + "ORDER BY assignment_id, created_at";

        return jdbc.query(
                sql,
                (ResultSetExtractor<Map<UUID, AssignmentScheduleInfo>>) rs -> {
                    Map<UUID, AssignmentScheduleInfo> schedules = new LinkedHashMap<>();

                    while (rs.next()) {
                        schedules.putIfAbsent(
                                rs.getObject("assignment_id", UUID.class),
                                new AssignmentScheduleInfo(
                                        rs.getString("frequency_type"),
                                        rs.getString("timezone_name")
                                )
                        );
                    }

                    return schedules;
                },
                assignmentIds.toArray()
        );
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    /**
     * Расписание прохождения из пачки. Отдельный метод, а не
     * {@code getOrDefault} на месте: когда назначений нет вовсе,
     * {@link #readAssignmentSchedules} отдаёт неизменяемый {@code Map.of()},
     * и {@code getOrDefault(null, …)} падал с NPE на прохождениях без
     * назначения (опрос, выданный без расписания).
     */
    private static AssignmentScheduleInfo scheduleOf(
            Map<UUID, AssignmentScheduleInfo> schedules,
            UUID assignmentId
    ) {
        if (assignmentId == null) {
            return AssignmentScheduleInfo.NONE;
        }

        return schedules.getOrDefault(assignmentId, AssignmentScheduleInfo.NONE);
    }

    /**
     * Зона расписания для расчёта даты прохождения. Пустая или
     * неизвестная зона назначения не ломает выдачу: берётся зона
     * расписания по умолчанию ({@link ScheduleTime}) с {@code WARN},
     * а не системная зона сервера — та на проде обычно UTC.
     */
    private ZoneId resolveScheduleZone(String timezoneName) {
        return scheduleTime.zoneOrDefault(timezoneName);
    }

    /**
     * Периодичность опроса по frequency_type расписания. Режим times
     * в клиенте не различается (там daily/weekly/monthly), поэтому
     * отдаётся как daily: карточки различаются по startedAt.
     */
    private static SurveyType resolveSurveyType(String frequencyType) {
        if (frequencyType == null) {
            return SurveyType.daily;
        }

        return switch (frequencyType) {
            case "weekly", "weekdays" -> SurveyType.weekly;
            case "monthly" -> SurveyType.monthly;
            default -> SurveyType.daily;
        };
    }

    /**
     * Расписание прохождения в том виде, в каком оно нужно DTO:
     * периодичность и зона. {@link #NONE} — назначения нет, активного
     * расписания нет или назначение не читалось: зона по умолчанию,
     * тип {@code daily}, как и раньше.
     */
    private record AssignmentScheduleInfo(String frequencyType, String timezoneName) {

        private static final AssignmentScheduleInfo NONE = new AssignmentScheduleInfo(null, null);
    }

    /**
     * definition версий всех прохождений пачки — один запрос вместо
     * запроса на прохождение (снимок секций и рёбер не хранит, а
     * правила переходов живут только в определении версии шаблона).
     */
    private Map<UUID, JsonNode> readDefinitions(List<SurveyInstance> instances) {

        List<UUID> versionIds = instances.stream()
                .map(SurveyService::templateVersionId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<UUID, JsonNode> definitions = routingRules.readDefinitions(versionIds);

        // Мок/сбой чтения не должен превращать пустые правила в NPE.
        return definitions != null ? definitions : Map.of();
    }

    /**
     * Правила переходов прохождения в терминах кодов вопросов. Нет версии
     * шаблона или definition — пустой список: прохождение остаётся
     * проходимым линейно, а не падает с 500.
     */
    private List<SurveyRuleDto> rulesOf(
            Map<UUID, JsonNode> definitions,
            SurveyInstance instance,
            List<SurveyQuestionDto> questions
    ) {

        UUID versionId = templateVersionId(instance);

        if (versionId == null) {
            return List.of();
        }

        return routingRules.rulesFor(definitions.get(versionId), questions);
    }

    /** id версии шаблона прохождения; {@code null} — версии нет (старые строки). */
    private static UUID templateVersionId(SurveyInstance instance) {

        SurveyTemplateVersion version = instance.getTemplateVersion();

        return version != null ? version.getId() : null;
    }

    private SurveyQuestionDto toDto(SurveyInstanceQuestion siq, List<String> optionLabels) {
        SurveyTemplateQuestion templateQuestion = siq.getTemplateQuestion();

        SurveyQuestionDto dto = new SurveyQuestionDto();
        dto.setSurveyInstanceQuestionId(siq.getId());
        dto.setTemplateQuestionId(templateQuestion.getId());
        dto.setQuestionId(resolveSourceQuestionId(templateQuestion));
        dto.setQuestionCode(templateQuestion.getQuestionCode());
        dto.setText(siq.getQuestionTextSnapshot());
        dto.setType(siq.getQuestionTypeSnapshot());
        dto.setOrderNumber(siq.getOrderNumber());
        dto.setDisplayStatus(siq.getDisplayStatus());
        dto.setOptions(optionsOf(siq.getQuestionTypeSnapshot(), optionLabels));
        return dto;
    }

    /**
     * Варианты ответа вопроса для клиента.
     *
     * <p>У {@code yes_no} всегда «Да»/«Нет»: если в проекции вариантов нет
     * или все подписи пустые (опубликованные до исправления опросы — см.
     * миграцию {@code 42_yesno_projection_repair.sql}), отдаём две подписи по
     * умолчанию. Иначе клиент видел пустой список и показывал текстовое поле
     * вместо Да/Нет, а правило перехода по {@code optionIndex} не срабатывало.
     *
     * <p>Присланные подписи не копируются и не переупорядочиваются: у
     * остальных типов вопросов (и у yes_no со своими подписями) ответ ровно
     * такой, каким он лежит в проекции.
     */
    static List<String> optionsOf(String typeCode, List<String> optionLabels) {

        if (!"yes_no".equals(typeCode) || !allBlank(optionLabels)) {
            return optionLabels;
        }

        return YES_NO_OPTIONS;
    }

    /** Все подписи пустые после trim (пустой или {@code null}-список — тоже). */
    private static boolean allBlank(List<String> labels) {

        if (labels == null) {
            return true;
        }

        for (String label : labels) {
            if (label != null && !label.trim().isEmpty()) {
                return false;
            }
        }

        return true;
    }

    /** id библиотечного вопроса, если он есть; иначе id вопроса версии. */
    private UUID resolveSourceQuestionId(SurveyTemplateQuestion templateQuestion) {
        Question sourceQuestion = templateQuestion.getSourceQuestion();
        return sourceQuestion != null ? sourceQuestion.getId() : templateQuestion.getId();
    }
}
