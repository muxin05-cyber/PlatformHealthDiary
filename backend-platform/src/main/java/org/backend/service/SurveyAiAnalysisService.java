package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.backend.dto.DataSufficiencyDto;
import org.backend.dto.PatientAiAnalysisDto;
import org.backend.dto.QuestionDynamicsDto;
import org.backend.dto.SurveyAiAnalysisDto;
import org.backend.dto.SurveyDataSourceDto;
import org.backend.dto.SurveyUsageAnalyticsDto;
import org.backend.exception.ApiErrors;
import org.backend.exception.LlmException;
import org.backend.exception.LlmNotConfiguredException;
import org.backend.repository.SurveyAnalyticsRepository;
import org.backend.repository.SurveyAnalyticsRepository.KbDocumentTitleRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientBirthdayRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientDiseaseRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientProfileRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientSurveyAnswerRow;
import org.backend.repository.SurveyAnalyticsRepository.QuestionRow;
import org.backend.repository.SurveyUsageRepository;
import org.backend.repository.SurveyUsageRepository.SurveyRow;
import org.backend.security.CryptoService;
import org.backend.time.ScheduleTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * ИИ-разбор опроса
 * ({@code POST /api/analytics/surveys/{templateId}/ai-analysis}).
 *
 * <h2>Два режима</h2>
 *
 * <p><b>Общий разбор</b> ({@code patientId} не передан) собирает агрегаты по
 * всем респондентам: аналитику использования, факты {@link SurveyFacts},
 * динамику и агрегаты {@link PatientAggregator}.
 *
 * <p><b>Разбор по одному пациенту</b> ({@code ?patientId=…}) — этот же
 * эндпоинт с параметром: факты считает {@link PatientSurveyFacts} только по
 * его прохождениям, ответам и профилю, промпт — {@link PatientAiPromptBuilder}.
 * Чужих чисел в нём нет по построению: выборки ограничены {@code patient_id}
 * в SQL, а не фильтром в памяти. Доступ к пациенту проверяет
 * {@link SurveyAccessGuard#requirePatientAccess}. Кэш различает режимы:
 * {@link CacheKey} содержит {@code patientId}.
 *
 * <h2>Что собирается перед запросом к модели</h2>
 *
 * <ol>
 *   <li>название, описание и инструкция опроса (шаблон);</li>
 *   <li>вопросы последней опубликованной версии со статистикой ответов —
 *       существующая аналитика использования
 *       ({@link SurveyUsageAnalyticsService#staffAnalytics});</li>
 *   <li>конкретные факты — {@link SurveyFacts}: объём (период, ответы,
 *       респонденты), сравнение первой и второй половины периода, связи
 *       «возраст → среднее» и «заболевание → среднее»;</li>
 *   <li>динамика за {@value #DYNAMICS_DAYS} дней по первым
 *       {@value SurveyAiPromptBuilder#MAX_DYNAMIC_QUESTIONS} вопросам
 *       ({@link SurveyUsageDynamicsService});</li>
 *   <li>агрегаты о пациентах — возрастные группы, частоты хронических
 *       заболеваний и заполненность профиля ({@link PatientAggregator}).</li>
 * </ol>
 *
 * <p>Факты решают и вопрос «а есть ли что разбирать»: при нуле ответов
 * сервис отвечает {@link #NO_ANSWERS_SUMMARY} <b>без вызова модели</b>.
 * Это следствие разбора реального случая: модель получала агрегаты, но
 * отвечала общими фразами вроде «Недостаточно данных для разбора», потому
 * что конкретных чисел (возраст из зашифрованного профиля, дельта
 * полупериодов, средние по группам) в промпте не было.
 *
 * <p>Всё это складывается в {@link SurveyAiPromptBuilder} и уходит в
 * {@link LLMService}. Персональные данные не уходят: только агрегаты и
 * счётчики (см. javadoc построителя), а свободные текстовые ответы и
 * содержимое профиля в промпт не попадают вовсе. Дополнительно готовый
 * промпт обезличивается {@link PromptRedactor} — на случай, если контакты
 * остались в описании опроса.
 *
 * <p><b>Исключение — разбор по пациенту:</b> там в промпт уходят собственные
 * медицинские данные этого пациента (возраст, хронические заболевания, факт
 * аллергий, город, если он похож на название населённого пункта) — врач
 * анализирует своего пациента. ФИО, e-mail, телефон, идентификаторы и даты
 * рождения не передаются и в этом режиме.
 *
 * <h2>Доступ</h2>
 *
 * {@link SurveyAccessGuard#requireAnalyticsRole}: роли кабинета или
 * {@code superadmin}, иначе 403. Владение шаблоном не требуется по той же
 * причине, что и у динамики: это витрина кабинета, а не карточка автора, и
 * данные в ней — только агрегаты.
 *
 * <h2>Повторные вызовы</h2>
 *
 * <ul>
 *   <li><b>Кэш:</b> результат живёт {@value #CACHE_TTL_MINUTES} минут по паре
 *       «опрос + сегодняшний день (зона расписания)»; повторное открытие
 *       экрана не тратит платный вызов. Кэшированный ответ сохраняет
 *       исходные {@code generatedAt} и {@code model}; истёкшая запись
 *       удаляется при следующей вставке;</li>
 *   <li><b>Один запрос за раз:</b> одновременные вызовы того же опроса
 *       ждут один вызов модели (single-flight) и получают один результат;</li>
 *   <li><b>Rate limit:</b> отдельное правило в {@code RateLimitFilter}
 *       (запрос к платной модели), плюс общие лимиты API;</li>
 *   <li><b>LLM не настроена:</b> {@link org.backend.exception.LlmNotConfiguredException}
 *       не перехватывается — клиент получает прежний
 *       503 «GigaChat не настроен» ({@code GlobalExceptionHandler}), а
 *       результат в кэш не попадает.</li>
 * </ul>
 *
 * <h2>Ответ модели может быть не JSON</h2>
 *
 * Разбор не падает: {@link LlmJson} разбирает ответ целиком, а если не
 * выходит — ищет первый сбалансированный JSON-объект в тексте. Если JSON
 * найден строкой внутри {@code summary} или {@code markdown} (частая ошибка
 * модели), он разбирается вторым проходом, а не показывается на экране как
 * сырые символы. Совсем без JSON — очищенный текст ответа становится
 * {@code summary} и {@code markdown}, списки остаются пустыми, в
 * {@code caveats} добавляется пометка «ответ модели неструктурирован».
 * Отдавать 500 из-за формы ответа модели нельзя — это не ошибка
 * пользователя.
 *
 * <p><b>Текст проверяется на осмысленность.</b> Модель иногда отвечает не
 * предложениями, а скелетом разбора из одних разделителей
 * ({@code ", · : · , · :[ · , · ]"}) — такое на экран врача не уходит:
 * свежие текстовые поля требуют букв (Unicode {@code \p{L}}), доли букв не
 * меньше {@value #MIN_LETTER_RATIO} и длины не меньше
 * {@value #MIN_MEANINGFUL_LENGTH} символов. Кириллица, {@code ё}, тире и
 * кавычки при этом не вырезаются: фильтров по не-ASCII в разборе нет, и это
 * закреплено тестами.
 *
 * <h2>Пустой ответ модели: бюджет, повтор, разбор из фактов</h2>
 *
 * <p>Раньше ответ модели, из которого не получалось текста, превращался в
 * {@link #EMPTY_ANSWER_CAVEAT} — «Модель вернула пустой ответ — попробуйте ещё
 * раз». Чаще всего это был не «пустой» ответ, а <b>обрезанный</b>: длинный
 * промпт, ответ не поместился в лимит модели, JSON пришёл недописанным, а
 * вырезать из него текст нельзя — на экране пусто. Теперь три ступени:
 *
 * <ol>
 *   <li><b>бюджет промпта</b> ({@value #PROMPT_BUDGET_CHARS} символов): больше
 *       не отправляется, данные пересобираются сжатыми
 *       ({@code SurveyAiPromptBuilder#buildCompact});</li>
 *   <li><b>один повтор</b> с {@link #SIMPLIFIED_INSTRUCTION}: только
 *       {@code summary}, {@code patterns} и {@code caveats}, коротко и по
 *       числам. Повтор ровно один — дальше третий платный вызов ничего не
 *       изменит;</li>
 *   <li><b>детерминированный разбор</b> ({@link SurveyAiFallbackBuilder}) из
 *       уже посчитанных фактов: объём, средние, «было → стало», связи.
 *       Форма ответа та же, {@code caveats} начинается с «Сформировано
 *       автоматически по данным опроса — модель ИИ недоступна».</li>
 * </ol>
 *
 * <p>Диагностика — в {@code debug}: длина промпта, длина и первые
 * {@value #DEBUG_HEAD_LENGTH} символов ответа без контактов, причина пустоты
 * (пустой {@code content}, невалидный или обрезанный JSON, JSON без полей,
 * всё отфильтровано).
 */
@Service
public class SurveyAiAnalysisService {

    /**
     * Сколько живёт кэш разбора. Десять минут — компромисс: экран открывают
     * повторно сразу, а данные за это время почти не меняются.
     */
    public static final Duration CACHE_TTL = Duration.ofMinutes(10);

    /** Значение {@link #CACHE_TTL} в минутах — для javadoc/документации. */
    public static final long CACHE_TTL_MINUTES = 10;

    /** Окно динамики, которое попадает в промпт. */
    public static final int DYNAMICS_DAYS = 30;

    /** Предел длины одного текстового поля ответа модели. */
    static final int MAX_TEXT_FIELD_LENGTH = 4000;

    /** Предел длины элемента списка ответа модели. */
    static final int MAX_LIST_ITEM_LENGTH = 400;

    /**
     * Минимальная длина осмысленного текста разбора, символов.
     *
     * <p>Короче порога текст разбором не считается: «Кратко» или «...»
     * врачу ничего не дают, а экран с ними выглядит сломанным.
     */
    static final int MIN_MEANINGFUL_LENGTH = 20;

    /**
     * Минимальная доля букв в осмысленном тексте.
     *
     * <p>Скелет разбора из одних разделителей
     * ({@code ", · : · , · :[ · , · ]"}) даёт долю, близкую к нулю, и
     * отсекается: без слов это не вывод, а мусор.
     */
    static final double MIN_LETTER_RATIO = 0.30;

    /** Сколько символов очищенного ответа модели попадает в debug-лог. */
    static final int DEBUG_HEAD_LENGTH = 200;

    /**
     * Бюджет промпта: выше него данные сокращаются
     * ({@link SurveyAiPromptBuilder#buildCompact}).
     *
     * <p>Длинный вход модель обрывает на середине — ответ приходит
     * недописанным JSON, и разбор оказывается пустым. Поэтому промпт больше
     * бюджета в модель не уходит: он пересобирается сжатым.
     */
    static final int PROMPT_BUDGET_CHARS = SurveyAiPromptBuilder.MAX_PROMPT_BUDGET;

    /** Маркер конца инструкции в промпте: по нему повтор берёт только данные. */
    static final String INSTRUCTION_END = "[КОНЕЦ ИНСТРУКЦИИ]";

    /** Сколько данных из промпта попадает в повторный (упрощённый) запрос. */
    static final int SIMPLIFIED_DATA_LIMIT = 4_000;

    /**
     * Упрощённая инструкция для <b>одного</b> повторного запроса.
     *
     * <p>Повтор нужен, когда первый ответ пришёл пустым или неразборчивым.
     * Тогда меняется не только объём, но и задача: вместо полного JSON на
     * шесть полей модель просят короткую сводку с числами, тезисы и
     * ограничения. Остальные поля собирает сервер
     * ({@link #markdown}), поэтому терять их не страшно.
     */
    static final String SIMPLIFIED_INSTRUCTION = """
            [СИСТЕМНАЯ ИНСТРУКЦИЯ]
            Ты — врач-аналитик. Ниже — факты медицинского опроса. Ответь КОРОТКО и только по числам.
            Верни ТОЛЬКО JSON-объект: без markdown-ограждений, без текста до и после него, ровно с полями:
            {"summary":"2–3 предложения с числами","patterns":["2–3 пункта"],"caveats":["ограничения"]}
            summary — связный текст с числами из фактов; patterns — короткие тезисы по связям;
            caveats — чего именно не хватает в данных. Поля dynamics, correlations и markdown не нужны.
            Не пиши «недостаточно данных», если в фактах есть хотя бы одно число. Не выдумывай числа,
            не ставь диагнозы и не упоминай персональные данные.
            [КОНЕЦ ИНСТРУКЦИИ]
            """;

    /** Поля, которые обязана вернуть модель (порядок — как в DTO). */
    private static final List<String> ANALYSIS_FIELDS = List.of(
            "summary", "dynamics", "patterns", "correlations", "caveats", "markdown",
            "overview", "facts", "hypotheses"
    );

    /** Маркер пункта списка в одной строке: {@code - }, {@code • }, {@code 1. }. */
    private static final Pattern LIST_MARKER = Pattern.compile("^\\s*(?:[-*•–—]|\\d+[.)])\\s+");

    /** Caveat для ответа без структуры: клиент должен видеть причину. */
    static final String UNSTRUCTURED_CAVEAT =
            "Модель вернула ответ без структуры: показан текст как есть (ответ модели неструктурирован)";

    /**
     * Caveat для ответа без текста: пустой ответ модели, только знаки или
     * символы-разделители. Экран показывает это сообщение вместо мусора.
     */
    static final String EMPTY_ANSWER_CAVEAT = "Модель вернула пустой ответ — попробуйте ещё раз";

    /**
     * Сводка, которую сервис отдаёт <b>без вызова модели</b>, если ответов нет
     * вовсе.
     *
     * <p>Раньше такой случай уходил в LLM, и модель отвечала «Недостаточно
     * данных для разбора» — общими словами, за платный вызов. При нуле
     * ответов разбирать нечего, и правильный ответ известен заранее.
     */
    public static final String NO_ANSWERS_SUMMARY = "Пока нет ответов для анализа";

    /**
     * Сводка для разбора по одному пациенту, у которого ответов по этому
     * опросу нет: модель не вызывается, ответ известен заранее.
     *
     * <p>Текст отличается от {@link #NO_ANSWERS_SUMMARY} намеренно: там
     * «ответов нет ни у кого», здесь — «у этого пациента», хотя у опроса в
     * целом ответы могут быть. Врач должен понимать, что разбор появится
     * после его прохождения, а не что опрос никто не проходил.
     */
    public static final String NO_PATIENT_ANSWERS_SUMMARY =
            "Пока нет ответов этого пациента по опросу";

    /**
     * Сводка общего разбора пациента по <b>всем</b> опросам, если пациент не
     * проходил ни одного: модель не вызывается, ответ известен заранее.
     */
    public static final String NO_PATIENT_SURVEYS_ANSWERS_SUMMARY =
            "Пока нет ответов этого пациента";

    /**
     * Ограничение к {@link #NO_PATIENT_SURVEYS_ANSWERS_SUMMARY}: когда разбор
     * появится. Тот же {@link #NO_ANSWERS_CAVEAT} не подходит — там «ответов нет
     * у пациентов», а здесь «пациент ещё ничего не проходил».
     */
    public static final String NO_PATIENT_SURVEYS_ANSWERS_CAVEAT =
            "Ответов пока нет: разбор появится, когда пациент начнёт проходить опросы";

    /** Ограничение в ответе без ответов: объясняет, когда разбор появится. */
    public static final String NO_ANSWERS_CAVEAT =
            "Ответов пока нет: разбор появится, когда пациенты начнут отвечать";

    private static final Logger log = LoggerFactory.getLogger(SurveyAiAnalysisService.class);

    /** Предел числа записей кэша: один разбор на опрос в день. */
    private static final int MAX_CACHE_ENTRIES = 256;

    private final SurveyAccessGuard accessGuard;
    private final SurveyUsageRepository usageRepository;
    private final SurveyUsageAnalyticsService usageAnalytics;
    private final SurveyUsageDynamicsService dynamicsService;
    private final SurveyAnalyticsRepository analyticsRepository;
    private final LLMService llmService;
    private final CryptoService crypto;
    private final ScheduleTime scheduleTime;
    private final Clock clock;

    /** Кэш результатов: ключ — опрос и день, значение — разбор и его срок. */
    private final Map<CacheKey, CachedAnalysis> cache = new ConcurrentHashMap<>();

    /** Замки «один вызов модели на опрос» (single-flight). */
    private final Map<CacheKey, Object> locks = new ConcurrentHashMap<>();

    public SurveyAiAnalysisService(
            SurveyAccessGuard accessGuard,
            SurveyUsageRepository usageRepository,
            SurveyUsageAnalyticsService usageAnalytics,
            SurveyUsageDynamicsService dynamicsService,
            SurveyAnalyticsRepository analyticsRepository,
            LLMService llmService,
            CryptoService crypto,
            ScheduleTime scheduleTime,
            Clock clock
    ) {
        this.accessGuard = accessGuard;
        this.usageRepository = usageRepository;
        this.usageAnalytics = usageAnalytics;
        this.dynamicsService = dynamicsService;
        this.analyticsRepository = analyticsRepository;
        this.llmService = llmService;
        this.crypto = crypto;
        this.scheduleTime = scheduleTime;
        this.clock = clock;
    }

    /**
     * Разбор опроса по всем пациентам: из кэша или новый (один вызов модели).
     *
     * @param accountId  аккаунт из токена (роль кабинета обязательна);
     * @param templateId опрос из пути (UUID шаблона)
     * @throws org.backend.exception.ApiException 403 — нет роли кабинета,
     *                                            404 — опроса нет,
     *                                            503 — LLM не настроена
     */
    public SurveyAiAnalysisDto analyse(UUID accountId, UUID templateId) {
        return analyse(accountId, templateId, null);
    }

    /**
     * Разбор опроса: по всем пациентам ({@code patientId == null}) или по
     * <b>одному конкретному пациенту</b>.
     *
     * <h2>Что меняется при {@code patientId}</h2>
     *
     * <ul>
     *   <li><b>доступ:</b> кроме роли кабинета проверяется, что пациент
     *       доступен этому врачу ({@link SurveyAccessGuard#requirePatientAccess}:
     *       «мои пациенты», назначения/прохождения этого врача или
     *       {@code superadmin}) — иначе 403 «Чужой пациент», 404 «Пациент не
     *       найден»;</li>
     *   <li><b>факты:</b> только его прохождения, его ответы и его профиль —
     *       {@link PatientSurveyFacts}; других пациентов в промпте нет вовсе,
     *       потому что выборки в SQL ограничены {@code patient_id};</li>
     *   <li><b>промпт:</b> {@link PatientAiPromptBuilder} — «анализируй одного
     *       пациента», 3–5 наблюдений с числами, заголовок «Пациент: возраст N,
     *       заболевания: …» без ФИО;</li>
     *   <li><b>кэш:</b> ключ включает {@code patientId}, поэтому разборы разных
     *       пациентов не смешиваются (и общий разбор тоже)</li>
     *   <li><b>ноль ответов:</b> у пациента нет ответов по опросу — модель не
     *       вызывается, отдаётся {@link #NO_PATIENT_ANSWERS_SUMMARY}.</li>
     * </ul>
     *
     * @param accountId  аккаунт из токена (роль кабинета обязательна);
     * @param templateId опрос из пути (UUID шаблона);
     * @param patientId  {@code users.users.id} — разбор по одному пациенту;
     *                   {@code null} — прежний общий разбор по всем
     * @throws org.backend.exception.ApiException 403 — нет роли кабинета или
     *                                             пациент чужой,
     *                                            404 — опроса/пациента нет,
     *                                            503 — LLM не настроена
     */
    public SurveyAiAnalysisDto analyse(UUID accountId, UUID templateId, UUID patientId) {

        accessGuard.requireAnalyticsRole(accountId);

        /*
         * Проверка доступа к пациенту — до кэша: кэш в памяти процесса общий
         * для всех врачей, и кэшированный разбор нельзя отдавать тому, кому
         * пациент не принадлежит.
         */
        accessGuard.requirePatientAccess(accountId, patientId);

        CacheKey key = new CacheKey(templateId, patientId, scheduleTime.today());

        CachedAnalysis cached = cached(key);

        if (cached != null) {
            return cached.analysis();
        }

        // Single-flight: второй одновременный запрос ждёт первый и получает
        // его результат из кэша, а не второй платный вызов модели.
        Object lock = locks.computeIfAbsent(key, ignored -> new Object());

        try {
            synchronized (lock) {

                cached = cached(key);

                if (cached != null) {
                    return cached.analysis();
                }

                SurveyAiAnalysisDto analysis = generate(templateId, patientId);

                store(key, AnalysisResult.of(analysis));

                return analysis;
            }
        } finally {
            locks.remove(key);
        }
    }

    /**
     * Общий разбор <b>одного пациента по всем его опросам</b>
     * ({@code POST /api/analytics/patients/{patientId}/ai-analysis}).
     *
     * <h2>Чем отличается от {@link #analyse(UUID, UUID, UUID)}</h2>
     *
     * <p>Там разбор ограничен одним шаблоном и отвечает «что показывают ответы
     * пациента по этому опросу». Здесь — картина пациента целиком: все опросы,
     * которые он проходил, их динамика, пропуски, совпадения по дням
     * <b>между разными опросами</b> (головная боль в одном, усталость в другом
     * в тот же день) и связь с его заболеваниями/возрастом. Факты считает
     * {@link PatientAllSurveysFacts}, промпт — {@link PatientAllSurveysPromptBuilder}.
     *
     * <h2>Структура ответа: данные, картина, факты, гипотезы</h2>
     *
     * <p>Кроме текста разбора ответ несёт четыре блока, которых нет у разбора
     * опроса:
     *
     * <ul>
     *   <li>{@code dataSufficiency} — оценка достаточности данных 0–100
     *       ({@link AiDataSufficiency}): ответы, прохождения, опросы, дни с
     *       данными, период, заполненность профиля и причины. Считается по
     *       фактам <b>до</b> модели: оценка не зависит от того, что модель
     *       успела сказать, и одинаково заполнена при откате на факты;</li>
     *   <li>{@code overview}/{@code facts}/{@code hypotheses} — общая картина,
     *       наблюдения с числами и помеченные предположения. Модель отвечает
     *       именно в этой структуре; {@code summary}, {@code patterns} и
     *       {@code correlations} — те же значения для старых клиентов;</li>
     *   <li>{@code sources} — источники, собранные <b>сервером</b>
     *       ({@link SurveyAnalysisSources}): оговорка «внешние источники не
     *       цитировались» и названия документов базы знаний опросов. Модель
     *       источники не заполняет и выдумать их не может.</li>
     * </ul>
     *
     * <h2>Доступ</h2>
     *
     * <p>Роль кабинета или {@code superadmin} ({@link SurveyAccessGuard#requireAnalyticsRole})
     * и доступ к пациенту ({@link SurveyAccessGuard#requirePatientAccess}:
     * 404 «Пациент не найден», 403 «Чужой пациент»). Проверка идёт <b>до</b>
     * кэша: кэш общий для процесса, и чужой разбор из него не отдаётся.
     *
     * <h2>Повторные вызовы</h2>
     *
     * <p>Кэш — по паре «пациент + сегодняшний день (зона расписания)»:
     * {@link CacheKey} с {@code templateId == null}. Поэтому разбор по пациенту
     * не смешивается ни с одним разбором по опросу, а повторное открытие экрана
     * не тратит платный вызов модели. Одновременные запросы того же пациента
     * ждут один вызов (single-flight). Ноль ответов — сводка
     * {@link #NO_PATIENT_SURVEYS_ANSWERS_SUMMARY} <b>без</b> вызова модели.
     *
     * @param accountId аккаунт из токена (роль кабинета обязательна);
     * @param patientId {@code users.users.id} из пути;
     * @throws org.backend.exception.ApiException 403 — нет роли кабинета или
     *                                            пациент чужой,
     *                                            404 — пациента нет,
     *                                            503 — LLM не настроена
     */
    public PatientAiAnalysisDto analysePatientAllSurveys(UUID accountId, UUID patientId) {

        accessGuard.requireAnalyticsRole(accountId);

        // Пациент из пути обязателен: без него «общий разбор пациента» не
        // имеет смысла, а пустой результат выглядел бы как «нет ответов».
        if (patientId == null) {
            throw ApiErrors.notFound(ApiErrors.PATIENT_NOT_FOUND);
        }

        accessGuard.requirePatientAccess(accountId, patientId);

        // templateId == null — ключ «пациент + день»: разбор по всем опросам
        // не должен подменять и не должен подменяться разбором по шаблону.
        CacheKey key = new CacheKey(null, patientId, scheduleTime.today());

        CachedAnalysis cached = cached(key);

        if (cached != null) {
            return patientDto(cached);
        }

        Object lock = locks.computeIfAbsent(key, ignored -> new Object());

        try {
            synchronized (lock) {

                cached = cached(key);

                if (cached != null) {
                    return patientDto(cached);
                }

                AnalysisResult result = generatePatientAllSurveys(patientId);

                store(key, result);

                return patientDto(result);
            }
        } finally {
            locks.remove(key);
        }
    }

    /** Разбор прежнего формата + метаданные → общий DTO пациента. */
    private static PatientAiAnalysisDto patientDto(CachedAnalysis cached) {
        return PatientAiAnalysisDto.of(
                cached.analysis(),
                cached.surveysCount(),
                cached.from(),
                cached.to(),
                cached.dataSufficiency(),
                cached.sources()
        );
    }

    private static PatientAiAnalysisDto patientDto(AnalysisResult result) {
        return PatientAiAnalysisDto.of(
                result.analysis(),
                result.surveysCount(),
                result.from(),
                result.to(),
                result.dataSufficiency(),
                result.sources()
        );
    }

    /** Разбор из кэша, если он ещё жив; {@code null} — надо собирать. */
    private CachedAnalysis cached(CacheKey key) {

        CachedAnalysis entry = cache.get(key);

        if (entry == null) {
            return null;
        }

        if (clock.instant().isBefore(entry.expiresAt())) {
            return entry;
        }

        cache.remove(key, entry);

        return null;
    }

    private void store(CacheKey key, AnalysisResult result) {

        Instant expiresAt = clock.instant().plus(CACHE_TTL);

        purgeExpired();

        if (cache.size() >= MAX_CACHE_ENTRIES) {
            cache.clear();
        }

        cache.put(key, new CachedAnalysis(
                result.analysis(),
                result.surveysCount(),
                result.from(),
                result.to(),
                result.dataSufficiency(),
                result.sources(),
                expiresAt
        ));
    }

    private void purgeExpired() {

        Instant now = clock.instant();

        cache.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
    }

    /** Сколько записей в кэше — для диагностики и тестов. */
    int cachedEntries() {
        return cache.size();
    }

    /**
     * Сборка разбора: данные → факты → промпт → модель → DTO.
     *
     * @param templateId опрос;
     * @param patientId  пациент; {@code null} — разбор по всем пациентам
     */
    private SurveyAiAnalysisDto generate(UUID templateId, UUID patientId) {

        SurveyRow survey = usageRepository.findSurvey(templateId)
                .orElseThrow(() -> ApiErrors.notFound(ApiErrors.SURVEY_NOT_FOUND));

        if (patientId != null) {
            return generateForPatient(survey, templateId, patientId);
        }

        SurveyUsageAnalyticsDto usage = usageAnalytics.staffAnalytics(templateId);

        List<QuestionRow> questions = survey.versionId() == null
                ? List.of()
                : analyticsRepository.findQuestions(survey.versionId());

        LocalDate today = scheduleTime.today();

        List<PatientBirthdayRow> birthdays = analyticsRepository.findPatientBirthdays(templateId);
        List<PatientProfileRow> profiles = analyticsRepository.findPatientProfiles(templateId);
        List<PatientDiseaseRow> diseases = analyticsRepository.findPatientDiseases(templateId);

        /*
         * Факты собираются ДО вызова модели и решают, есть ли что разбирать:
         * объём, период, полупериоды, связи «возраст → среднее» и
         * «заболевание → среднее» (SurveyFacts).
         */
        SurveyFacts.Facts facts = SurveyFacts.build(
                questions,
                analyticsRepository.findPatientAnswers(templateId),
                birthdays,
                profiles,
                diseases,
                today,
                crypto
        );

        /*
         * Ноль ответов — разбора не будет, и модель здесь не нужна: это
         * платный вызов с заранее известным ответом. Проверяются оба
         * источника (ответы по фактам и «ответили» в аналитике использования),
         * чтобы расхождение источников не превращалось в ложное «ответов нет».
         */
        if (facts.isEmpty() && !hasAnswers(usage)) {
            return noAnswers(clock.instant(), llmService.modelName());
        }

        List<QuestionDynamicsDto> dynamics = dynamics(questions);

        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                birthdays,
                profiles,
                diseases,
                today,
                crypto
        );

        String prompt = PromptRedactor.redact(
                SurveyAiPromptBuilder.build(survey, usage, dynamics, aggregates, facts)
        );

        /*
         * Бюджет промпта: длинный вход модель обрывает, и ответ приходит
         * недописанным JSON — на экране это «Модель вернула пустой ответ».
         * Поэтому промпт больше бюджета не отправляется: данные
         * пересобираются сжатыми (меньше вопросов и рядов, целые числа).
         */
        String budgeted = budgeted(
                prompt,
                () -> PromptRedactor.redact(
                        SurveyAiPromptBuilder.buildCompact(survey, usage, dynamics, aggregates, facts)
                )
        );

        return askModel(
                budgeted,
                () -> SurveyAiFallbackBuilder.general(
                        facts, usage, questions, aggregates, llmService.modelName(), clock.instant())
        );
    }

    // ── Разбор по одному пациенту ───────────────────────────────────

    /**
     * Разбор по конкретному пациенту: только его прохождения и ответы.
     *
     * <h2>Почему ни одного запроса «по всем»</h2>
     *
     * Общий разбор собирает аналитику использования (все пациенты) и
     * агрегаты по возрасту/заболеваниям. Здесь это не просто лишнее, а
     * вредное: числа других пациентов попали бы в промпт разбора одного
     * человека. Поэтому выборки ограничены {@code patient_id} в SQL
     * ({@link SurveyAnalyticsRepository#findPatientAnswers(UUID, UUID)} и
     * соседние методы), а факты считает {@link PatientSurveyFacts}.
     *
     * <p><b>Ноль ответов.</b> Решение принимается по фактам до вызова модели:
     * если у пациента нет ответов на вопросы последней опубликованной версии,
     * отдаётся {@link #NO_PATIENT_ANSWERS_SUMMARY} без платного вызова. Ответы
     * по старой версии шаблона сюда же: вопросов этой версии у них нет, и
     * разбирать по ним нечего (это ограничение в разборе, а не пропуск).
     */
    private SurveyAiAnalysisDto generateForPatient(SurveyRow survey, UUID templateId, UUID patientId) {

        UUID versionId = survey.versionId();

        List<QuestionRow> questions = versionId == null
                ? List.of()
                : analyticsRepository.findQuestions(versionId);

        LocalDate today = scheduleTime.today();

        PatientSurveyFacts.Facts facts = PatientSurveyFacts.build(
                questions,
                analyticsRepository.findPatientAnswers(templateId, patientId),
                analyticsRepository.findPatientInstances(templateId, patientId),
                versionId,
                analyticsRepository.findPatientBirthday(patientId).orElse(null),
                analyticsRepository.findPatientProfile(patientId).orElse(null),
                analyticsRepository.findPatientDiseaseRows(patientId),
                today,
                scheduleTime.zone(),
                crypto
        );

        if (facts.isEmpty()) {
            return noPatientAnswers(clock.instant(), llmService.modelName());
        }

        String prompt = PromptRedactor.redact(PatientAiPromptBuilder.build(survey, facts));

        String budgeted = budgeted(
                prompt,
                () -> PromptRedactor.redact(PatientAiPromptBuilder.buildCompact(survey, facts))
        );

        return askModel(
                budgeted,
                () -> SurveyAiFallbackBuilder.forPatient(
                        facts, llmService.modelName(), clock.instant())
        );
    }

    /**
     * Разбор без обращения к модели: у этого пациента ответов нет.
     *
     * <p>Тот же {@link SurveyAiAnalysisDto}, что и после модели, но с заранее
     * известной сводкой: клиенту не нужно отличать «ответов нет» от «модель
     * промолчала», а платный вызов не тратится.
     */
    private static SurveyAiAnalysisDto noPatientAnswers(Instant generatedAt, String model) {

        log.debug("ИИ-разбор по пациенту: ответов нет — модель не вызывалась");

        OffsetDateTime generated = generatedAt == null
                ? OffsetDateTime.now()
                : OffsetDateTime.ofInstant(generatedAt, java.time.ZoneOffset.UTC);

        return new SurveyAiAnalysisDto(
                generated,
                model,
                NO_PATIENT_ANSWERS_SUMMARY,
                null,
                List.of(),
                List.of(),
                List.of(NO_ANSWERS_CAVEAT),
                NO_PATIENT_ANSWERS_SUMMARY
        );
    }

    // ── Общий разбор пациента по всем опросам ───────────────────────

    /**
     * Сборка общего разбора пациента: ответы по всем опросам → факты →
     * промпт → модель → разбор с объёмом.
     *
     * <h2>Почему факты считаются по всем опросам сразу</h2>
     *
     * <p>Разбор одного опроса отвечает «что показали ответы по этой анкете».
     * Здесь вопрос другой — что происходит с пациентом в целом, поэтому в
     * выборках нет фильтра по шаблону: {@code findPatientSurveyAnswers} и
     * {@code findPatientSurveyInstances} возвращают только его строки, но по
     * всем опросам. Чужих данных в промпте нет по построению — фильтр стоит в
     * SQL, а не отсеивает строки после чтения.
     *
     * <p>Опросы описываются шапкой {@link SurveyUsageRepository#findSurvey}:
     * название, последняя опубликованная версия и её вопросы — те же данные,
     * что видит врач в аналитике. Вопросы старой версии, на которые пациент
     * отвечал, не теряются: их метаданные приходят в строке ответа
     * ({@link PatientAllSurveysFacts} объединяет их с вопросами версии).
     *
     * <p><b>Ноль ответов.</b> Решение принимается до вызова модели: если
     * ответов нет ни по одному опросу, отдаётся
     * {@link #NO_PATIENT_SURVEYS_ANSWERS_SUMMARY} без платного вызова.
     */
    private AnalysisResult generatePatientAllSurveys(UUID patientId) {

        List<PatientSurveyAnswerRow> answers =
                analyticsRepository.findPatientSurveyAnswers(patientId);

        if (answers.isEmpty()) {
            return noPatientAllSurveysAnswers();
        }

        PatientAllSurveysFacts.Facts facts = PatientAllSurveysFacts.build(
                answers,
                analyticsRepository.findPatientSurveyInstances(patientId),
                surveyDefinitions(answers),
                analyticsRepository.findPatientBirthday(patientId).orElse(null),
                analyticsRepository.findPatientProfile(patientId).orElse(null),
                analyticsRepository.findPatientDiseaseRows(patientId),
                scheduleTime.today(),
                scheduleTime.zone(),
                crypto
        );

        if (facts.isEmpty()) {
            return noPatientAllSurveysAnswers();
        }

        /*
         * «Данные для анализа» и «источники» считаются по уже собранным фактам
         * и серверным данным, а не по ответу модели: оценка достаточности не
         * зависит от того, что модель успела сказать, а источники модель не
         * заполняет вовсе — иначе она выдумала бы ссылки.
         */
        DataSufficiencyDto sufficiency = AiDataSufficiency.of(facts);

        List<SurveyDataSourceDto> sources = SurveyAnalysisSources.of(
                llmService.modelName(),
                knowledgeBaseTitles(facts)
        );

        String prompt = PromptRedactor.redact(PatientAllSurveysPromptBuilder.build(facts));

        String budgeted = budgeted(
                prompt,
                () -> PromptRedactor.redact(PatientAllSurveysPromptBuilder.buildCompact(facts))
        );

        SurveyAiAnalysisDto analysis = askModel(
                budgeted,
                () -> SurveyAiFallbackBuilder.forPatientSurveys(
                        facts, llmService.modelName(), clock.instant())
        );

        return new AnalysisResult(
                analysis,
                facts.surveysCount(),
                facts.periodStart(),
                facts.periodEnd(),
                sufficiency,
                sources
        );
    }

    /**
     * Названия документов базы знаний, приложенных к опросам пациента, — для
     * блока {@code sources}. Только названия: содержимое документов в разбор
     * не уходит, поэтому {@link SurveyAnalysisSources} прямо оговаривает это в
     * {@code note}.
     *
     * <p>Ошибка выборки не должна ронять уже оплаченный разбор: база знаний —
     * дополнение к разбору, а не его условие. Поэтому список названий
     * собирается «мягко»: при исключении остаётся только запись об общих
     * знаниях модели.
     */
    private List<KbDocumentTitleRow> knowledgeBaseTitles(PatientAllSurveysFacts.Facts facts) {

        List<UUID> templateIds = new ArrayList<>();

        for (PatientAllSurveysFacts.SurveyInsight survey : facts.surveys()) {

            if (survey.templateId() != null) {
                templateIds.add(survey.templateId());
            }
        }

        if (templateIds.isEmpty()) {
            return List.of();
        }

        try {
            return analyticsRepository.findKbDocumentTitles(templateIds);
        } catch (RuntimeException e) {
            log.warn("ИИ-разбор пациента: не удалось прочитать названия документов базы знаний — {}",
                    safeHead(e.getMessage()));
            return List.of();
        }
    }

    /**
     * Опросы пациента для общего разбора: название, последняя опубликованная
     * версия и её вопросы.
     *
     * <p>Шаблон берётся из {@link SurveyUsageRepository#findSurvey} — второй
     * копии SQL шапки нет. У черновика опубликованной версии нет: вопросы
     * тогда приходят только из строк ответов, а «пропуски» не считаются —
     * публиковать было нечего.
     */
    private List<PatientAllSurveysFacts.SurveyDefinition> surveyDefinitions(
            List<PatientSurveyAnswerRow> answers
    ) {

        Map<UUID, String> templates = new LinkedHashMap<>();

        for (PatientSurveyAnswerRow row : answers) {

            if (row.templateId() != null) {
                templates.putIfAbsent(row.templateId(), row.templateTitle());
            }
        }

        List<PatientAllSurveysFacts.SurveyDefinition> result = new ArrayList<>();

        for (Map.Entry<UUID, String> entry : templates.entrySet()) {

            Optional<SurveyRow> survey = usageRepository.findSurvey(entry.getKey());

            UUID versionId = survey.map(SurveyRow::versionId).orElse(null);

            result.add(new PatientAllSurveysFacts.SurveyDefinition(
                    entry.getKey(),
                    survey.map(SurveyRow::title).orElse(entry.getValue()),
                    versionId,
                    versionId == null
                            ? List.of()
                            : analyticsRepository.findQuestions(versionId)
            ));
        }

        return result;
    }

    /**
     * Разбор без обращения к модели: у пациента нет ответов ни по одному
     * опросу.
     *
     * <p>Тот же формат ответа, что и после модели, но с заранее известной
     * сводкой и нулевым объёмом: клиенту не нужно отличать «ответов нет» от
     * «модель промолчала», а платный вызов не тратится.
     */
    private AnalysisResult noPatientAllSurveysAnswers() {

        log.debug("ИИ-разбор по всем опросам пациента: ответов нет — модель не вызывалась");

        OffsetDateTime generated = OffsetDateTime.ofInstant(clock.instant(), java.time.ZoneOffset.UTC);

        SurveyAiAnalysisDto analysis = new SurveyAiAnalysisDto(
                generated,
                llmService.modelName(),
                NO_PATIENT_SURVEYS_ANSWERS_SUMMARY,
                null,
                List.of(),
                List.of(),
                List.of(NO_PATIENT_SURVEYS_ANSWERS_CAVEAT),
                NO_PATIENT_SURVEYS_ANSWERS_SUMMARY
        );

        return new AnalysisResult(
                analysis,
                0,
                null,
                null,
                AiDataSufficiency.of(null),
                SurveyAnalysisSources.noData()
        );
    }

    /** Есть ли в аналитике использования хотя бы один ответ. */
    private static boolean hasAnswers(SurveyUsageAnalyticsDto usage) {

        if (usage == null || usage.questions() == null) {
            return false;
        }

        for (SurveyUsageAnalyticsDto.QuestionUsage question : usage.questions()) {
            if (question != null && question.answered() > 0) {
                return true;
            }
        }

        return false;
    }

    /**
     * Разбор без обращения к модели: ответов нет.
     *
     * <p>Отдаётся тот же контракт {@link SurveyAiAnalysisDto}, что и после
     * модели, но с заранее известной сводкой: клиенту не нужно отличать
     * «ответов нет» от «модель промолчала», а платный вызов не тратится.
     */
    private static SurveyAiAnalysisDto noAnswers(Instant generatedAt, String model) {

        log.debug("ИИ-разбор: ответов нет — модель не вызывалась");

        OffsetDateTime generated = generatedAt == null
                ? OffsetDateTime.now()
                : OffsetDateTime.ofInstant(generatedAt, java.time.ZoneOffset.UTC);

        return new SurveyAiAnalysisDto(
                generated,
                model,
                NO_ANSWERS_SUMMARY,
                null,
                List.of(),
                List.of(),
                List.of(NO_ANSWERS_CAVEAT),
                NO_ANSWERS_SUMMARY
        );
    }

    /**
     * Ряды динамики для промпта: по первым вопросам версии, в порядке анкеты.
     *
     * <p>Вопросы приходят уже выбранными из БД (коды нужны и фактам), поэтому
     * второй запрос в БД здесь не делается.
     * Ограничение — {@value SurveyAiPromptBuilder#MAX_DYNAMIC_QUESTIONS}
     * вопросов: промпт не должен расти линейно по анкете.
     */
    private List<QuestionDynamicsDto> dynamics(List<QuestionRow> questions) {

        if (questions == null || questions.isEmpty()) {
            return List.of();
        }

        // Вопросы без ответов интереса не представляют: график из нулей
        // модели ничего не добавляет, а промпт занимает.
        List<QuestionDynamicsDto> result = new ArrayList<>();

        for (QuestionRow question : questions) {

            if (result.size() >= SurveyAiPromptBuilder.MAX_DYNAMIC_QUESTIONS) {
                break;
            }

            QuestionDynamicsDto row = dynamicsService.build(question, DYNAMICS_DAYS);

            boolean answered = row.buckets() != null
                    && row.buckets().stream().anyMatch(bucket -> bucket.answers() > 0);

            if (answered) {
                result.add(row);
            }
        }

        return result;
    }

    // ── Ответ модели: бюджет, повтор, откат на факты ────────────────

    /**
     * Промпт в пределах {@link #PROMPT_BUDGET_CHARS}: иначе — сжатая сборка.
     *
     * @param prompt  полный промпт;
     * @param compact сборка того же разбора сжатым ({@code Limits#COMPACT})
     */
    private static String budgeted(String prompt, Supplier<String> compact) {

        if (prompt == null || prompt.length() <= PROMPT_BUDGET_CHARS) {
            return prompt;
        }

        log.debug("ИИ-разбор: промпт {} символов — больше бюджета {} — данные сокращаются",
                prompt.length(), PROMPT_BUDGET_CHARS);

        return compact.get();
    }

    /**
     * Запрос к модели с одним повтором и откатом на факты.
     *
     * <h2>Почему три ступени</h2>
     *
     * <ol>
     *   <li><b>полный промпт</b> — обычный путь;</li>
     *   <li><b>одна повторная попытка</b> с {@link #SIMPLIFIED_INSTRUCTION}: если
     *       ответ пришёл пустым, неразборчивым или вызов упал, модель просят
     *       короткий JSON с числами. Повтор ровно один: платный вызов, и
     *       третья попытка ничего не изменит;</li>
     *   <li><b>детерминированный разбор</b> ({@link SurveyAiFallbackBuilder}) —
     *       текст из уже посчитанных фактов. Это главная гарантия: врач
     *       получает числа, а не «Модель вернула пустой ответ».</li>
     * </ol>
     *
     * <p>{@link org.backend.exception.LlmNotConfiguredException} не
     * перехватывается: отсутствие ключа — состояние конфигурации, а не сбой
     * ответа, и клиент должен видеть прежний 503 «GigaChat не настроен»,
     * а не текст, собранный «на всякий случай».
     *
     * @param prompt   промпт в пределах бюджета;
     * @param fallback разбор по фактам — последняя ступень
     */
    private SurveyAiAnalysisDto askModel(
            String prompt,
            Supplier<SurveyAiAnalysisDto> fallback
    ) {

        SurveyAiAnalysisDto analysis = attempt(prompt, "полный");

        if (analysis != null) {
            return analysis;
        }

        String retry = simplifiedPrompt(prompt);

        log.debug("ИИ-разбор: повтор с упрощённым промптом — {} символов (первый был {}); "
                        + "просим только summary, patterns и caveats",
                retry.length(), prompt == null ? 0 : prompt.length());

        analysis = attempt(retry, "упрощённый");

        if (analysis != null) {
            return analysis;
        }

        log.debug("ИИ-разбор: модель не дала разбора ни разу — собираю разбор из фактов без LLM");

        return fallback.get();
    }

    /**
     * Одна попытка: вызов модели и разбор ответа.
     *
     * @return разбор модели; {@code null} — модель не дала текста (пустой
     *         ответ, неразборчивый JSON, все поля отфильтрованы) или вызов
     *         упал
     */
    private SurveyAiAnalysisDto attempt(String prompt, String kind) {

        logPrompt(prompt, kind);

        String response;

        try {
            response = llmService.chatToLLM(prompt);
        } catch (LlmNotConfiguredException e) {
            throw e;
        } catch (LlmException e) {
            log.warn("ИИ-разбор: вызов модели ({}) не удался — {}", kind, safeHead(e.getMessage()));
            return null;
        }

        SurveyAiAnalysisDto analysis = parse(response, llmService.modelName(), clock.instant());

        return isEmptyAnswer(analysis) ? null : analysis;
    }

    /** Длина промпта в debug-логе: по ней видно, упираемся ли в бюджет. */
    private static void logPrompt(String prompt, String kind) {

        if (!log.isDebugEnabled()) {
            return;
        }

        log.debug("ИИ-разбор: промпт ({}) — {} символов, бюджет {}",
                kind, prompt == null ? 0 : prompt.length(), PROMPT_BUDGET_CHARS);
    }

    /**
     * Упрощённый повторный промпт: та же инструкция не повторяется, данные
     * берутся из исходного промпта (всё после {@link #INSTRUCTION_END}).
     *
     * <p>Обрезается по границе строки: половина числа в промпте хуже, чем
     * меньше чисел, — модель читает «4» и «41» по-разному.
     */
    static String simplifiedPrompt(String prompt) {

        String data = prompt == null ? "" : prompt;

        // Первый маркер — конец инструкции: всё, что после него, и есть данные.
        int end = data.indexOf(INSTRUCTION_END);

        if (end >= 0) {
            data = data.substring(end + INSTRUCTION_END.length());
        }

        data = data.strip();

        if (data.length() > SIMPLIFIED_DATA_LIMIT) {

            int cut = data.lastIndexOf('\n', SIMPLIFIED_DATA_LIMIT);

            data = cut > 0
                    ? data.substring(0, cut)
                    : data.substring(0, SIMPLIFIED_DATA_LIMIT);

            data = data.strip() + "\n(данные сокращены)";
        }

        return SIMPLIFIED_INSTRUCTION
                + '\n' + data
                + "\nОтветь ТОЛЬКО JSON-объектом: без markdown-ограждений и без текста вокруг.";
    }

    /**
     * Пустой ли разбор модели: текста нет и показывать нечего.
     *
     * <p>Признак — {@link #EMPTY_ANSWER_CAVEAT} в {@code markdown}: его ставит
     * ровно {@link #emptyAnswer}, когда от ответа модели ничего осмысленного
     * не осталось. Такой результат — повод повторить запрос и в итоге
     * собрать разбор из фактов.
     */
    static boolean isEmptyAnswer(SurveyAiAnalysisDto analysis) {

        if (analysis == null) {
            return true;
        }

        return EMPTY_ANSWER_CAVEAT.equals(analysis.markdown())
                && (analysis.summary() == null || analysis.summary().isEmpty())
                && analysis.patterns().isEmpty()
                && analysis.correlations().isEmpty();
    }

    // ── Разбор ответа модели ────────────────────────────────────────

    /**
     * Ответ модели → DTO.
     *
     * <h2>Почему разбор многоступенчатый</h2>
     *
     * Модель регулярно нарушает контракт формы, и каждый случай виден на
     * экране:
     *
     * <ul>
     *   <li><b>JSON в markdown-ограждении</b> — {@link LlmJson#object} сначала
     *       пробует разобрать ответ целиком, потом ищет первый
     *       <b>сбалансированный</b> объект с учётом кавычек и экранирования;</li>
     *   <li><b>JSON строкой</b>: в {@code summary} или {@code markdown} лежит
     *       весь объект (видно на клиенте как сырой JSON). Тогда значение
     *       разбирается <b>второй раз</b> ({@link #unwrap}) и поля берутся
     *       оттуда; текст, бывший JSON, в {@code summary} не попадает;</li>
     *   <li><b>списки строкой</b>: {@code "patterns":"- пункт\n- пункт"} или
     *       даже {@code "[\"a\",\"b\"]"} разбивается на элементы
     *       ({@link #items});</li>
     *   <li><b>экранирование</b>: {@code \\n} в значении становится переводом
     *       строки, обрамляющие кавычки убираются ({@link LlmJson#plainText});</li>
     *   <li><b>markdown</b> собирается сервером, если модель его не дала.</li>
     * </ul>
     *
     * <p>Если объекта нет вовсе, ответ не теряется: очищенный текст
     * становится и {@code summary}, и {@code markdown}, а в {@code caveats}
     * появляется пометка «ответ модели неструктурирован». Пустой ответ модели
     * тоже не 500: разбор остаётся с пустыми полями и отдельным caveat.
     *
     * <h2>Текст проверяется, а не «чистится»</h2>
     *
     * Кириллица, {@code ё}, тире и кавычки не вырезаются ни на одном шаге:
     * {@link LlmJson#plainText} убирает только ограждения, обрамляющие
     * кавычки и экранирование. Но модель иногда отвечает не словами, а
     * скелетом разбора — одними разделителями
     * ({@code ", · : · , · :[ · , · ]"}) или строкой из символов-разделителей.
     * Такой текст врач видеть не должен, поэтому каждое текстовое поле
     * проходит {@link #meaningful}: нужны буквы (Unicode {@code \p{L}}), их
     * доля не меньше {@value #MIN_LETTER_RATIO} и длина не меньше
     * {@value #MIN_MEANINGFUL_LENGTH} символов. Если сводка «пунктуацией»
     * пришла из JSON, берётся очищенный исходный ответ модели; если и в нём
     * нет слов — {@code summary: ""} и честное сообщение
     * {@link #EMPTY_ANSWER_CAVEAT} вместо знаков.
     */
    static SurveyAiAnalysisDto parse(String raw, String model, Instant generatedAt) {

        OffsetDateTime generated = generatedAt == null
                ? OffsetDateTime.now()
                : OffsetDateTime.ofInstant(generatedAt, java.time.ZoneOffset.UTC);

        String text = raw == null ? "" : raw.trim();

        if (text.isEmpty()) {
            log.debug("ИИ-разбор: пустой разбор — причина: content ответа пустой");
            return emptyAnswer(generated, model);
        }

        // Очищенный ответ модели: резервный источник сводки и материал для
        // debug-лога. Разбор его не «улучшает»: валидация ниже только решает,
        // можно ли показывать текст, а не вырезает из него символы.
        String plain = LlmJson.plainText(text);

        logCleaned(text, plain);

        JsonNode json = LlmJson.object(text);

        if (json == null) {
            log.debug("ИИ-разбор: ответ без JSON — причина: {}", jsonReason(text));
            return unstructured(plain, generated, model);
        }

        Fields fields = unwrap(read(json));

        // JSON разобрался, но ни одного ожидаемого поля в нём нет: показывать
        // служебную структуру как анализ нельзя, а «показать текст как есть»
        // значило бы вывести на экран сырой JSON. Это тот же случай, что и
        // пустой ответ модели: разбора нет, и клиент видит причину.
        if (fields.isEmpty()) {
            log.debug("ИИ-разбор: пустой разбор — причина: JSON без ожидаемых полей");
            return emptyAnswer(generated, model);
        }

        /*
         * Два имени одного смысла: новый контракт (`overview`, `facts`,
         * `hypotheses`) и прежний (`summary`, `patterns`, `correlations`).
         * Новый промпт просит первое, повтор и старые клиенты — второе;
         * сервер понимает оба, чтобы разбор не пропал из-за формы ответа.
         * Приоритет у нового имени: оно каноническое.
         */
        String overview = prose(fields.overview());
        String summary = prose(fields.summary());

        if (overview == null && summary == null) {

            if (fields.overview() != null || fields.summary() != null) {
                log.debug("ИИ-разбор: сводка без букв — откат на очищенный ответ");
            }

            overview = rawFallback(plain);
            summary = overview;

        } else if (overview == null) {
            overview = summary;
        } else if (summary == null) {
            summary = overview;
        }

        String dynamics = prose(fields.dynamics());
        String markdown = prose(fields.markdown());

        List<String> patterns = items(fields.patterns());
        List<String> facts = items(fields.facts());

        if (!facts.isEmpty()) {
            patterns = facts;
        }

        List<String> correlations = items(fields.correlations());
        List<String> hypotheses = items(fields.hypotheses());

        // Форма ответа до подстановки псевдонимов: по ней выбираются заголовки
        // markdown. Прежний ответ (summary/patterns/correlations) остаётся
        // прежним, новый (overview/facts/hypotheses) — новым.
        boolean structured = fields.overview() != null
                || !fields.facts().isEmpty()
                || !fields.hypotheses().isEmpty();

        if (!hypotheses.isEmpty()) {
            // Контракт требует, чтобы предположение выглядело предположением:
            // метка ставится сервером, а не только просьбой в промпте.
            hypotheses = PatientAiAnalysisDto.markHypotheses(hypotheses);
            correlations = hypotheses;
        } else {
            hypotheses = correlations;
        }

        List<String> caveats = items(fields.caveats());

        // Структурированный ответ собирается с заголовками нового контракта;
        // прежний — с прежними.
        if (markdown == null) {
            markdown = structured
                    ? markdownStructured(overview, facts, hypotheses, caveats)
                    : markdown(summary, dynamics, patterns, correlations, caveats);
        }

        if (summary == null) {
            summary = "";
        }

        if (!hasContent(summary, dynamics, patterns, correlations, caveats, markdown)) {
            log.debug("ИИ-разбор: пустой разбор — причина: все поля отфильтрованы "
                    + "(нет текста с буквами); summary {}, patterns {}, caveats {}",
                    fields.overview() != null || fields.summary() != null
                            ? (fields.overview() != null
                                    ? fields.overview().length()
                                    : fields.summary().length())
                            : 0,
                    patterns.size(), caveats.size());
            return emptyAnswer(generated, model);
        }

        log.debug("ИИ-разбор: разбор собран — summary {} символов, dynamics {}, patterns {}, "
                        + "correlations {}, caveats {}, markdown {} символов",
                summary.length(),
                dynamics == null ? 0 : dynamics.length(),
                patterns.size(), correlations.size(), caveats.size(),
                markdown == null ? 0 : markdown.length());

        return new SurveyAiAnalysisDto(
                generated,
                model,
                summary,
                dynamics,
                patterns,
                correlations,
                caveats,
                markdown
        );
    }

    /**
     * Осмысленный ли текст разбора.
     *
     * <p>Ответ модели иногда выглядит как скелет разбора: только запятые,
     * двоеточия и символы-разделители
     * ({@code ", · : · , · :[ · , · ]"}). Показывать такое врачу нельзя, а
     * «почистить» пунктуацию регексом значит потерять и нормальный текст:
     * знаки препинания есть в любом предложении. Поэтому проверяются
     * <b>свойства текста</b>, а не символы:
     *
     * <ul>
     *   <li>в тексте есть буквы любого алфавита — Unicode {@code \p{L}};
     *       кириллица и {@code ё} к буквам относятся;</li>
     *   <li>доля букв не меньше {@value #MIN_LETTER_RATIO} — скелет из
     *       разделителей её не проходит;</li>
     *   <li>длина не меньше {@value #MIN_MEANINGFUL_LENGTH} символов —
     *       «…», «Кратко» и одиночные знаки разбором не являются.</li>
     * </ul>
     */
    static boolean meaningful(String text) {

        if (text == null) {
            return false;
        }

        String value = text.strip();

        if (value.length() < MIN_MEANINGFUL_LENGTH) {
            return false;
        }

        int length = 0;
        int letters = 0;

        for (int index = 0; index < value.length(); ) {

            int symbol = value.codePointAt(index);

            length++;

            if (Character.isLetter(symbol)) {
                letters++;
            }

            index += Character.charCount(symbol);
        }

        return letters > 0 && (double) letters / length >= MIN_LETTER_RATIO;
    }

    /**
     * Есть ли в тексте хотя бы одна буква — для элементов списков.
     *
     * <p>К элементам списка порог длины не применяется: тезис «Рост ответов»
     * короткий по своей природе. Отсекается только то, что тезисом не
     * является вовсе, — «·», «:», «[».
     */
    static boolean hasLetters(String text) {
        return text != null && text.codePoints().anyMatch(Character::isLetter);
    }

    /**
     * Текст поля, пригодный для экрана.
     *
     * <p>Кроме {@link #meaningful} проверяется форма: значение, которое
     * начинается с {@code &#123;} или {@code [}, — это служебная структура
     * (модель положила в поле весь ответ), а не текст. На экране она
     * выглядела бы ключами и скобками, поэтому поле отбрасывается, а разбор
     * собирается из остальных.
     */
    private static String prose(String value) {

        if (!meaningful(value)) {
            return null;
        }

        String head = value.stripLeading();

        if (head.startsWith("{") || head.startsWith("[")) {
            return null;
        }

        return truncate(value);
    }

    /**
     * Резервная сводка — очищенный исходный ответ модели целиком.
     *
     * <p>Подходит, только если в ответе нет JSON-структуры: иначе на экран
     * попадут скобки и ключи ({@code {"summary": …}}), то есть тот же мусор.
     * Если ответ полностью был JSON-объектом, резерва нет — сервер честно
     * сообщает, что текста не пришло.
     */
    private static String rawFallback(String plain) {

        if (plain == null || plain.indexOf('{') >= 0 || plain.indexOf('[') >= 0) {
            return null;
        }

        return prose(plain);
    }

    /** Есть ли в разборе хоть что-то, что можно показать врачу. */
    private static boolean hasContent(
            String summary,
            String dynamics,
            List<String> patterns,
            List<String> correlations,
            List<String> caveats,
            String markdown
    ) {
        return meaningful(summary)
                || meaningful(dynamics)
                || meaningful(markdown)
                || !patterns.isEmpty()
                || !correlations.isEmpty()
                || !caveats.isEmpty();
    }

    /** Обрезка текста до {@link #MAX_TEXT_FIELD_LENGTH}. */
    private static String truncate(String value) {

        if (value.length() > MAX_TEXT_FIELD_LENGTH) {

            log.debug("ИИ-разбор: поле ответа модели обрезано — {} → {} символов",
                    value.length(), MAX_TEXT_FIELD_LENGTH);

            return value.substring(0, MAX_TEXT_FIELD_LENGTH);
        }

        return value;
    }

    /**
     * Debug-лог ответа модели: длина и первые {@value #DEBUG_HEAD_LENGTH}
     * символов.
     *
     * <p>Нужен, чтобы отличить «модель вернула мусор» от «клиент потерял
     * текст»: если в логе есть кириллица, а на экране нет — виноват клиент.
     * Персональных данных в промпте нет (только агрегаты), поэтому начало
     * ответа можно писать; уровень {@code debug} по умолчанию выключен,
     * переводы строк схлопываются, чтобы запись была одной строкой, а
     * контакты, если модель их всё же повторила, вырезает
     * {@link PromptRedactor} — лог не должен становиться вторым местом, где
     * хранятся телефоны и почты.
     */
    private static void logCleaned(String raw, String plain) {

        if (!log.isDebugEnabled()) {
            return;
        }

        log.debug("ИИ-разбор: ответ модели — {} символов (исходный {}), начало: «{}»",
                plain == null ? 0 : plain.length(), raw.length(), head(plain));
    }

    /** Первые {@value #DEBUG_HEAD_LENGTH} символов без переводов строк и контактов. */
    static String head(String text) {

        if (text == null) {
            return "";
        }

        String value = PromptRedactor.redact(text.strip().replaceAll("\\s+", " "));

        return value.length() > DEBUG_HEAD_LENGTH
                ? value.substring(0, DEBUG_HEAD_LENGTH) + "…"
                : value;
    }

    /** То же для текста исключения: причина сбоя модели без контактов из ответа. */
    private static String safeHead(String message) {

        String value = PromptRedactor.redact(message == null ? "" : message);

        return value.length() > DEBUG_HEAD_LENGTH
                ? value.substring(0, DEBUG_HEAD_LENGTH) + "…"
                : value;
    }

    /**
     * Почему ответ модели не разобрался как JSON.
     *
     * <p>Различаются три случая, потому что лечатся они по-разному:
     * обрезанный JSON (ответ не поместился в лимит модели — помогает сжатый
     * промпт), невалидный JSON (модель нарушила контракт формы — помогает
     * упрощённая инструкция) и текст без JSON вовсе (это не пустой ответ:
     * он показывается как есть).
     */
    static String jsonReason(String text) {

        String value = text == null ? "" : text.strip();

        if (value.isEmpty()) {
            return "content пустой";
        }

        char first = value.charAt(0);

        boolean looksStructured = first == '{' || first == '[';

        if (!looksStructured) {
            return "в ответе нет JSON: текст без структуры";
        }

        char last = value.charAt(value.length() - 1);

        boolean closed = first == '{' ? last == '}' : last == ']';

        return closed
                ? "невалидный JSON"
                : "JSON обрезан: нет закрывающей скобки (ответ не поместился)";
    }

    /**
     * Разбор без текста: ничего осмысленного модель не вернула.
     *
     * <p>Отдаётся явное сообщение вместо пунктуации и разделителей. Markdown
     * дублирует его: клиенты, которые показывают только markdown, тоже видят
     * причину, а не пустую панель.
     */
    private static SurveyAiAnalysisDto emptyAnswer(OffsetDateTime generated, String model) {

        log.debug("ИИ-разбор: в ответе модели нет текста с буквами — отдан пустой разбор");

        return new SurveyAiAnalysisDto(
                generated,
                model,
                "",
                null,
                List.of(),
                List.of(),
                List.of(EMPTY_ANSWER_CAVEAT),
                EMPTY_ANSWER_CAVEAT
        );
    }

    /** Поля ответа модели до нормализации. {@code null} — поле не пришло. */
    private record Fields(
            String summary,
            String dynamics,
            List<String> patterns,
            List<String> correlations,
            List<String> caveats,
            String markdown,
            String overview,
            List<String> facts,
            List<String> hypotheses
    ) {

        static Fields empty() {
            return new Fields(
                    null, null, List.of(), List.of(), List.of(), null,
                    null, List.of(), List.of());
        }

        boolean isEmpty() {
            return summary == null
                    && dynamics == null
                    && markdown == null
                    && overview == null
                    && patterns.isEmpty()
                    && correlations.isEmpty()
                    && caveats.isEmpty()
                    && facts.isEmpty()
                    && hypotheses.isEmpty();
        }
    }

    /** Поля из JSON-объекта: текст — обычным текстом, списки — строками. */
    private static Fields read(JsonNode json) {

        if (json == null) {
            return Fields.empty();
        }

        // Списки читаются с запасом по длине: строка может содержать весь
        // список с маркерами, и обрезать её до длины одного тезиса до
        // разбиения значило бы потерять хвост. До MAX_LIST_ITEM_LENGTH
        // элементы обрезаются уже после разбиения ({@link #addItem}).
        return new Fields(
                textField(json, "summary"),
                textField(json, "dynamics"),
                LlmJson.strings(json, "patterns", MAX_TEXT_FIELD_LENGTH),
                LlmJson.strings(json, "correlations", MAX_TEXT_FIELD_LENGTH),
                LlmJson.strings(json, "caveats", MAX_TEXT_FIELD_LENGTH),
                textField(json, "markdown"),
                textField(json, "overview"),
                LlmJson.strings(json, "facts", MAX_TEXT_FIELD_LENGTH),
                LlmJson.strings(json, "hypotheses", MAX_TEXT_FIELD_LENGTH)
        );
    }

    /**
     * Второй проход разбора: модель иногда кладёт весь JSON-объект строкой
     * внутрь {@code summary} (или {@code markdown}).
     *
     * <p>Тогда внешнее значение — не текст разбора, а сам разбор: разбираем
     * его ещё раз и берём поля оттуда. Внешние поля сохраняются там, где
     * внутренних нет, а поле, бывшее JSON, не остаётся в ответе сырой
     * строкой. Вложенность глубже двух уровней не встречается, но цикл
     * ограничен явно — защита от «JSON внутри JSON внутри JSON».
     */
    private static Fields unwrap(Fields fields) {

        for (int pass = 0; pass < 2; pass++) {

            JsonNode inSummary = nestedAnalysis(fields.summary());
            JsonNode inOverview = inSummary == null ? nestedAnalysis(fields.overview()) : null;
            JsonNode inMarkdown = inSummary == null && inOverview == null
                    ? nestedAnalysis(fields.markdown())
                    : null;

            JsonNode nested = inSummary != null ? inSummary
                    : inOverview != null ? inOverview
                    : inMarkdown;

            if (nested == null) {
                return fields;
            }

            Fields inner = read(nested);

            fields = new Fields(
                    inner.summary() != null ? inner.summary()
                            : (inSummary != null ? null : fields.summary()),
                    inner.dynamics() != null ? inner.dynamics() : fields.dynamics(),
                    inner.patterns().isEmpty() ? fields.patterns() : inner.patterns(),
                    inner.correlations().isEmpty() ? fields.correlations() : inner.correlations(),
                    inner.caveats().isEmpty() ? fields.caveats() : inner.caveats(),
                    inner.markdown() != null
                            ? inner.markdown()
                            : (inMarkdown != null ? null : fields.markdown()),
                    inner.overview() != null ? inner.overview()
                            : (inOverview != null ? null : fields.overview()),
                    inner.facts().isEmpty() ? fields.facts() : inner.facts(),
                    inner.hypotheses().isEmpty() ? fields.hypotheses() : inner.hypotheses()
            );
        }

        return fields;
    }

    /**
     * Значение поля — JSON-объект с полями разбора?
     *
     * <p>{@code null} — нет: обычный текст (даже если в нём есть скобки) или
     * JSON без единого ожидаемого поля.
     */
    private static JsonNode nestedAnalysis(String value) {

        if (value == null || value.indexOf('{') < 0) {
            return null;
        }

        JsonNode nested = LlmJson.object(value);

        if (nested == null) {
            return null;
        }

        for (String field : ANALYSIS_FIELDS) {

            JsonNode node = nested.get(field);

            if (node != null && !node.isNull()) {
                return nested;
            }
        }

        return null;
    }

    /** Текстовое поле разбора: очищено от служебных символов и обрезано. */
    private static String textField(JsonNode json, String name) {

        String value = LlmJson.plainText(LlmJson.text(json, name));

        if (value == null) {
            return null;
        }

        return value.length() > MAX_TEXT_FIELD_LENGTH
                ? value.substring(0, MAX_TEXT_FIELD_LENGTH)
                : value;
    }

    /**
     * Список из ответа модели: элементы массива, строка с маркерами списка
     * ({@code - пункт}, {@code • пункт}, {@code 1. пункт}) или JSON-массив,
     * пришедший строкой.
     *
     * <p>Модель склонна отдавать сразу весь список одной строкой — на экране
     * это выглядело бы одной длинной строкой с дефисами.
     */
    private static List<String> items(List<String> values) {

        if (values == null || values.isEmpty()) {
            return List.of();
        }

        List<String> result = new ArrayList<>();

        for (String value : values) {
            for (String item : split(value)) {
                addItem(result, item);
            }
        }

        return result;
    }

    /** Одно значение → элементы списка. */
    private static List<String> split(String value) {

        String text = LlmJson.plainText(value);

        if (text == null) {
            return List.of();
        }

        List<String> asArray = LlmJson.arrayStrings(text);

        if (!asArray.isEmpty()) {
            return asArray;
        }

        String[] lines = text.split("\n");

        boolean marked = false;

        for (String line : lines) {
            if (LIST_MARKER.matcher(line).find()) {
                marked = true;
                break;
            }
        }

        // Без маркеров строка остаётся одним тезисом: это абзац, а не список.
        if (!marked) {
            return List.of(text);
        }

        List<String> result = new ArrayList<>();

        for (String line : lines) {

            String item = LIST_MARKER.matcher(line).replaceFirst("").trim();

            if (!item.isEmpty()) {
                result.add(item);
            }
        }

        return result.isEmpty() ? List.of(text) : result;
    }

    private static void addItem(List<String> target, String item) {

        if (item == null || item.isBlank()) {
            return;
        }

        String trimmed = item.trim();

        // «·», «:», «[» — разделители скелета разбора, а не тезисы: в списке
        // на экране они выглядели бы мусором.
        if (!hasLetters(trimmed)) {
            return;
        }

        target.add(trimmed.length() > MAX_LIST_ITEM_LENGTH
                ? trimmed.substring(0, MAX_LIST_ITEM_LENGTH)
                : trimmed);
    }

    /**
     * Ответ без JSON: очищенный текст становится {@code summary} и
     * {@code markdown}.
     *
     * <p>Чистятся только служебные символы ({@code ```json}-ограждения,
     * обрамляющие кавычки, экранирование) — текст модели не выбрасывается:
     * пустой экран хуже неформатированного разбора. Но текст обязан быть
     * осмысленным ({@link #prose}): ответ из одних знаков и юникод-разделителей
     * разбором не является и заменяется сообщением.
     */
    private static SurveyAiAnalysisDto unstructured(String rawPlain, OffsetDateTime generated, String model) {

        String plain = prose(rawPlain);

        if (plain == null) {
            return emptyAnswer(generated, model);
        }

        return new SurveyAiAnalysisDto(
                generated,
                model,
                plain,
                null,
                List.of(),
                List.of(),
                List.of(UNSTRUCTURED_CAVEAT),
                plain
        );
    }

    /**
     * Markdown собирается на сервере, если модель его не прислала: экран
     * показывает разбор как готовый документ, и клиенту не нужно склеивать
     * поля самому (порядок и заголовки были бы вторым контрактом).
     */
    /**
     * Markdown структурированного разбора пациента: общая картина, факты,
     * предположения, ограничения.
     *
     * <p>Заголовки отличаются от прежнего {@link #markdown} намеренно: там
     * «Закономерности» и «Возможные связи» — разделы разбора опроса, здесь
     * врач видит явное разделение «Факты / Предположения». Экран показывает
     * markdown как готовый документ, поэтому порядок разделов задаёт сервер, а
     * не клиент.
     */
    static String markdownStructured(
            String overview,
            List<String> facts,
            List<String> hypotheses,
            List<String> caveats
    ) {

        StringBuilder out = new StringBuilder();

        appendSection(out, "Общая картина", overview);
        appendList(out, "Факты", facts);
        appendList(out, "Предположения", hypotheses);
        appendList(out, "Ограничения", caveats);

        return out.toString().trim();
    }

    static String markdown(
            String summary,
            String dynamics,
            List<String> patterns,
            List<String> correlations,
            List<String> caveats
    ) {

        StringBuilder out = new StringBuilder();

        appendSection(out, "Кратко", summary);
        appendSection(out, "Динамика", dynamics);
        appendList(out, "Закономерности", patterns);
        appendList(out, "Возможные связи", correlations);
        appendList(out, "Ограничения", caveats);

        return out.toString().trim();
    }

    private static void appendSection(StringBuilder out, String title, String text) {

        if (text == null || text.isBlank()) {
            return;
        }

        out.append("## ").append(title).append("\n\n").append(text.trim()).append("\n\n");
    }

    private static void appendList(StringBuilder out, String title, List<String> items) {

        if (items == null || items.isEmpty()) {
            return;
        }

        out.append("## ").append(title).append("\n\n");

        for (String item : items) {
            out.append("- ").append(item).append('\n');
        }

        out.append('\n');
    }

    /**
     * Ключ кэша: опрос, пациент ({@code null} — все пациенты) и день (в зоне
     * расписания).
     *
     * <p>{@code patientId} входит в ключ: разбор одного пациента и общий
     * разбор — разные результаты, и они не должны подменять друг друга.
     *
     * <p>{@code templateId == null} — общий разбор пациента по <b>всем</b>
     * опросам ({@code POST /api/analytics/patients/{id}/ai-analysis}): ключ
     * вырождается в «пациент + день», как и требует контракт этого эндпоинта.
     */
    record CacheKey(UUID templateId, UUID patientId, LocalDate day) {
    }

    /**
     * Запись кэша: готовый разбор, объём общего разбора пациента и момент,
     * когда его пора пересчитать.
     *
     * <p>{@code surveysCount}, {@code from} и {@code to} заполнены только для
     * общего разбора пациента по всем опросам; у разбора по опросу они
     * нулевые/{@code null} и в ответ не попадают (у
     * {@link SurveyAiAnalysisDto} этих полей нет).
     *
     * @param analysis     разбор;
     * @param surveysCount сколько опросов вошло (только для пациента по всем
     *                     опросам);
     * @param from         первый день с ответами (только для пациента);
     * @param to           последний день с ответами (только для пациента);
     * @param dataSufficiency оценка достаточности данных (только для пациента);
     * @param sources      источники разбора (только для пациента);
     * @param expiresAt    когда запись протухает.
     */
    record CachedAnalysis(
            SurveyAiAnalysisDto analysis,
            int surveysCount,
            LocalDate from,
            LocalDate to,
            DataSufficiencyDto dataSufficiency,
            List<SurveyDataSourceDto> sources,
            Instant expiresAt
    ) {

        CachedAnalysis {
            dataSufficiency = dataSufficiency == null ? DataSufficiencyDto.empty() : dataSufficiency;
            sources = sources == null ? List.of() : List.copyOf(sources);
        }
    }

    /**
     * Свежий разбор до записи в кэш: текст модели и объём, который сервис
     * добавляет в ответ общего разбора пациента.
     *
     * @param analysis     разбор модели (или разбор по фактам, или «нет
     *                     ответов»);
     * @param surveysCount сколько опросов вошло в разбор;
     * @param from         первый день с ответами; {@code null} — ответов нет;
     * @param to           последний день с ответами;
     * @param dataSufficiency оценка достаточности данных;
     * @param sources      источники разбора (сервер, не модель).
     */
    record AnalysisResult(
            SurveyAiAnalysisDto analysis,
            int surveysCount,
            LocalDate from,
            LocalDate to,
            DataSufficiencyDto dataSufficiency,
            List<SurveyDataSourceDto> sources
    ) {

        AnalysisResult {
            dataSufficiency = dataSufficiency == null ? DataSufficiencyDto.empty() : dataSufficiency;
            sources = sources == null ? List.of() : List.copyOf(sources);
        }

        /** Результат разбора по опросу: объёма по нескольким опросам нет. */
        static AnalysisResult of(SurveyAiAnalysisDto analysis) {
            return new AnalysisResult(analysis, 0, null, null, null, List.of());
        }
    }
}
