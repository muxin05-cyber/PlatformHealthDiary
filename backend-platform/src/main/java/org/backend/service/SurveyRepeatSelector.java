package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.security.CryptoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * Выбор набора вопросов для нового прохождения: полный или короткий
 * (только вопросы, прошедшие порог повтора; адаптивный режим, миграция 35).
 *
 * <h2>Правило</h2>
 *
 * <ol>
 *   <li>Режим шаблона {@code standard} (по умолчанию) — всегда полный набор:
 *       поведение до миграции не меняется.</li>
 *   <li>У пациента нет <b>завершённого полного</b> прохождения по этому
 *       шаблону — полный набор (первое прохождение всегда полное).</li>
 *   <li>С момента последнего завершённого полного прохождения прошёл период
 *       повтора (v253: дни, неделя или месяц — см. ниже) — снова полный
 *       набор, и он же становится новым «последним полным».</li>
 *   <li>Иначе — короткое прохождение: вопросы, прошедшие правило повтора
 *       (см. ниже), а не все подряд.</li>
 * </ol>
 *
 * <h2>Период полного прохождения (v253)</h2>
 *
 * <p>Период — не только «раз в N дней». Конструктор v252 позволяет в
 * адаптивном режиме выбрать день недели или число месяца; ключи едут в
 * {@code definition.meta} и разбираются {@link RepeatPeriod}. Момент, с
 * которого новое прохождение снова полное ({@link #nextFullAt}), считается
 * так:
 *
 * <ul>
 *   <li>{@code days} (по умолчанию и у всех определений до v252) —
 *       {@code lastFullAt.plusDays(settings.cycleDays())}, как с v246;</li>
 *   <li>{@code weekly} — ближайшая дата с днём недели
 *       {@code meta.repeatWeekday} (ISO: Пн=1 … Вс=7) <b>строго после</b>
 *       даты последнего полного: последнее полное в понедельник при
 *       weekday=1 даёт следующий понедельник, а не тот же день;</li>
 *   <li>{@code monthly} — ближайшее число {@code meta.repeatMonthDay}
 *       <b>строго после</b> даты последнего полного: если в текущем месяце
 *       оно ещё впереди — этот месяц, иначе следующий. Числа, которого в
 *       месяце нет (31 в феврале), не бывает — берётся последний день
 *       месяца (28 или 29 по году).</li>
 * </ul>
 *
 * <p>Время суток у {@code weekly}/{@code monthly} — локальное время
 * {@code lastFullAt}, смещение — смещение {@code instanceStart}: сравнение
 * с плановым стартом должно быть корректным в зоне расписания, а не в
 * системной. У {@code days} момент остаётся {@code lastFullAt.plusDays(...)}
 * до символа, чтобы поведение уже опубликованных опросов не менялось.
 *
 * <h2>Правило повтора: порог у каждого вопроса (v250, тип — v255)</h2>
 *
 * <p>С v249 порог задаётся не у шаблона, а у каждого вопроса —
 * {@code repeatThreshold} в {@code definition.questions[]}. Отдельной колонки
 * в БД нет (поле живёт только в definition), поэтому и миграция не нужна.
 * С v255 у вопроса есть тип порога
 * ({@code repeatThresholdMode} = {@code "percent"} | {@code "absolute"}), и
 * врач может выбрать его для каждого вопроса отдельно. Правило выбирается
 * по приоритету, <b>от вопроса к шаблону</b>:
 *
 * <ol>
 *   <li><b>Порог вопроса в абсолютных единицах</b>
 *       ({@code repeatThresholdMode = "absolute"} и число
 *       {@code repeatThreshold} 0…1000) — вопрос попадает в короткое
 *       прохождение, если его <b>абсолютный</b> балл
 *       ({@link SurveyQuestionScore.Score#value()} — без деления на максимум)
 *       <b>строго меньше</b> порога: {@code value < repeatThreshold}.
 *       Это то же правило, что у шаблонного абсолютного порога, но для одного
 *       вопроса. Режим {@code "absolute"} без корректного числа (нет поля,
 *       мусор, {@code -3}, {@code 1001}, дробь) <b>не роняет</b> отбор —
 *       вопрос переходит к следующему правилу (общий порог шаблона): это
 *       либо недописанная настройка, либо дрейф данных.</li>
 *   <li><b>Порог вопроса в процентах</b> ({@code repeatThresholdMode =
 *       "percent"} или режим не задан, но {@code repeatThreshold} есть —
 *       обратная совместимость с v249) — вопрос повторяется, если его балл
 *       <b>не ниже</b> порога: {@code fraction >= repeatThreshold / 100.0}.
 *       {@code 0 %} — проходят все оцениваемые вопросы (набор совпадает с
 *       полным, см. {@link #focused}); {@code 100 %} — только вопросы с
 *       максимальным баллом.</li>
 *   <li><b>Общий абсолютный порог шаблона</b>
 *       ({@code surveys.survey_templates.repeat_low_score_absolute},
 *       миграция 38) — вопрос повторяется, если его абсолютный балл строго
 *       меньше порога. Действует, когда у вопроса своего порога нет.</li>
 *   <li><b>Общий процент шаблона</b> ({@code repeat_low_score_percent}, по
 *       умолчанию 50 %) — legacy-правило v246: вопрос попадает в короткое
 *       прохождение, если он <b>слабее</b> порога:
 *       {@code fraction < repeat_low_score_percent / 100.0}. Переворачивать
 *       это правило молча нельзя: у уже опубликованного опроса поменялся бы
 *       состав каждого повторного прохождения, а врач об этом не просил.</li>
 * </ol>
 *
 * <p>Сравнение процентов — по долям ({@code fraction >= repeatThreshold /
 * 100.0}), а не по процентам: у вопроса, набравшего ровно 70 %, произведение
 * {@code 0.7 * 100} в double даёт 69,999…, и «не ниже 70 %» ложно бы
 * не выполнялось. Битое значение порога ({@code 150}, {@code -3},
 * {@code "abc"}, дробное) читается как отсутствие поля: мусор в definition
 * не должен молча менять поведение уже опубликованного опроса.
 *
 * <h2>Абсолютный порог шаблона (миграция 38)</h2>
 *
 * <p>Порог «низкого» балла бывает не только в процентах от максимума, но и в
 * абсолютных единицах шкалы: {@code repeat_low_score_absolute} шаблона
 * («меньше 3 — плохо»). После v255 — это <b>общий</b> порог: он главнее
 * шаблонного процента, но уступает <b>обоим</b> порогам вопроса (см.
 * приоритет выше). Вопрос без балла (тип text/date, нет весов, нет ответа,
 * ответ вне шкалы) слабым не считается — как и в процентных правилах.
 *
 * <p>{@code null} в колонке — режим процентов: вопрос без своего порога
 * судится legacy-правилом шаблона. Поэтому включение колонки в миграции 38
 * не меняет ни одного уже опубликованного опроса: у всех существующих строк
 * там {@code NULL}.
 *
 * <p>Фолбэк «ни один вопрос не прошёл правило → 1–3 вопроса с наименьшим
 * баллом» остаётся общим для обоих режимов: он сортирует по
 * <b>относительному</b> баллу ({@code fraction}), потому что вопросы могут
 * иметь разные шкалы, и «наименьший абсолютный» у шкалы 0..100 не сравним со
 * шкалой 0..5.
 *
 * <h2>Краевые случаи</h2>
 *
 * <ul>
 *   <li><b>Ни один вопрос не прошёл правило повтора</b> (или «слабых» нет
 *       в legacy-опросе). Короткое прохождение всё равно остаётся коротким:
 *       в него попадают 1–3 вопроса с наименьшим относительным баллом (при
 *       равенстве — раньше по порядку опроса). Полный набор в этот момент не
 *       нужен: полное прохождение и так произойдёт по циклу. Если
 *       оцениваемых вопросов нет вовсе (опрос из свободного текста),
 *       короткое прохождение не имеет смысла — набор полный.</li>
 *   <li><b>Вопрос без балла</b> (тип text/date, не заданы веса вариантов, нет
 *       ответа, ответ вне границ шкалы) не проходит ни одно правило и в
 *       короткое прохождение не попадает.</li>
 *   <li><b>Прошли все вопросы</b> — набор совпадает с полным, поэтому
 *       прохождение помечается {@code full}: коротким его называть нельзя,
 *       и цикл полного прохождения сбрасывается. Для правила v250 это
 *       обычный случай: порог {@code 0 %} у всех вопросов.</li>
 *   <li><b>Версия шаблона сменилась.</b> Баллы берутся из последнего полного
 *       прохождения, вопросы — из новой версии. Связь между ними — код
 *       вопроса ({@code question_code}, {@code Q<id конструктора>}).
 *       Вопрос новой версии без пары в старом прохождении балла не имеет;
 *       если пар нет вовсе, набор полный.</li>
 *   <li><b>Ветвление.</b> Правила переходов на клиент отдаёт
 *       {@link SurveyRoutingRules}: ребро попадает в ответ только если оба его
 *       конца есть среди вопросов прохождения. Поэтому переход из короткого
 *       набора на вопрос вне набора просто не отдаётся — клиент продолжает
 *       линейно по порядку, а не застревает на несуществующем адресате.
 *       Дополнительно вопрос в короткий набор НЕ добавляется: это нарушило бы
 *       правило повтора.</li>
 *   <li><b>Битое/отсутствующее определение версии.</b> Баллы неизвестны —
 *       такие вопросы не проходят правило повтора; если определение пустое
 *       у всех, набор полный. Ошибка чтения БД здесь не глушится: она означает
 *       сбой базы, и создание прохождения должно упасть так же, как любое
 *       другое чтение, а не молча подменить правило.</li>
 * </ul>
 *
 * <h2>План таймлайна (v256)</h2>
 *
 * <p>В {@code definition.meta.repeatPlan} врач может задать план: какие
 * вопросы спрашивать в какой день цикла или месяца (модель и проверка —
 * {@link RepeatPlan}). Если план есть и режим шаблона {@code adaptive}, отбор
 * идёт <b>по плану</b>, а прежние правила периода полного прохождения
 * ({@link RepeatPeriod}) не применяются — «полное» задаёт блок
 * {@code kind = full}. Порядок решения:
 *
 * <ol>
 *   <li>режим не адаптивный, определения/прохождения нет — полный набор, как
 *       раньше;</li>
 *   <li>у пациента ещё нет <b>завершённых</b> прохождений по этому опросу —
 *       всегда полный набор ({@code kind = full}), независимо от дня: первое
 *       прохождение не должно оказаться пустым или сокращённым;</li>
 *   <li>блок {@code pause} — прохождение не создаётся
 *       ({@link Selection#skippedSelection()});</li>
 *   <li>блок {@code full} или {@code include = all} — все вопросы версии;</li>
 *   <li>{@code include = selected} — только {@code questionIds} в порядке
 *       определения, порог не применяется;</li>
 *   <li>{@code include = below} — вопросы, чей балл проходит порог по
 *       направлению (по умолчанию — ниже порога; у порога блока может быть
 *       {@code direction = "greater"} — тогда «выше порога», v258); источник
 *       балла — ответы последнего завершённого прохождения, а при
 *       {@code sourceTestId} — ответы указанного тестирования (v257); лестница
 *       порогов — {@link #thresholdFor} (порог вопроса в блоке → общий порог
 *       блока при {@code uniformThreshold} → порог вопроса из определения →
 *       порог блока → общий порог шаблона), фолбэк «ни один не прошёл порог»
 *       прежний по смыслу: при {@code less} — 1–3 самых слабых вопроса, при
 *       {@code greater} — 1–3 самых выраженных (v258);</li>
 *   <li>день вне всех блоков или пустой список блоков — полный набор: дыра в
 *       плане не должна оставлять пациента без опроса.</li>
 * </ol>
 *
 * <p>Тип прохождения задаёт вид блока: {@code full → full},
 * {@code below → focused}, {@code review → review}, {@code test → review}
 * (значение {@code review} добавлено миграцией 39; тестирование пишется тем же
 * типом — см. {@link #repeatTypeOf}). {@code affectsNext} в отборе не
 * участвует — набор всегда считается по ответам пациента (см.
 * {@link RepeatPlan}).
 *
 * <h2>Однодневное тестирование как источник (v257)</h2>
 *
 * <p>Блок {@code kind = test} — обычное прохождение по своему дню. Блок
 * периода с {@code sourceTestId} собирает «слабые» вопросы по ответам
 * прохождения тест-блока: {@link #decide} получает {@link TestAnswers}, а тот
 * читает последнее завершённое прохождение с
 * {@code survey_instances.plan_block_id = <id тест-блока>} (миграция 40).
 * Сравнение с порогом периода не меняется. Нет завершённого прохождения
 * теста — работает прежнее правило (последние ответы), без падения.
 *
 * <p>Определений без плана это не касается вовсе: там работают прежние
 * правила ({@code repeat_mode} / {@code repeat_cycle_days} /
 * {@code repeat_low_score_*}), поэтому уже опубликованные опросы продолжают
 * проходиться как раньше.
 *
 * <h2>Почему выбор делается при создании прохождения</h2>
 *
 * <p>Прохождения создаёт генератор расписания на несколько дней вперёд
 * ({@link SurveyInstanceGenerator}), поэтому состав вопросов фиксируется
 * снимком в {@code survey_instance_questions} в момент создания. Иначе
 * пациент открыл бы прохождение, начатое вчера, и увидел другой набор.
 *
 * <p>Прохождение «на приёме» у врача ({@link SurveyInstanceGenerator#ensureInstance})
 * всегда полное: форму врача нельзя укорачивать автоматически.
 *
 * <h2>Окно предварительной генерации</h2>
 *
 * <p>Генератор создаёт прохождения на несколько дней вперёд (по умолчанию —
 * сегодня и три следующих дня). Прохождения, созданные <b>до</b> завершения
 * первого полного, остаются полными: их состав уже зафиксирован снимком, а
 * баллов для отбора по порогам ещё нет. Короткие прохождения появляются на
 * датах, которые создаются уже после завершения полного. Поэтому сразу после
 * первого полного прохождения одна-две заранее созданные карточки на
 * ближайшие дни могут остаться полными — это следствие предварительной
 * генерации, а не ошибка правила. Полное прохождение по циклу от этого не
 * страдает: отсчёт идёт от завершённого полного.
 */
@Service
public class SurveyRepeatSelector {

    /** {@code surveys.survey_instances.repeat_type}: полный набор вопросов. */
    public static final String REPEAT_FULL = "full";

    /** {@code surveys.survey_instances.repeat_type}: короткий набор слабых вопросов. */
    public static final String REPEAT_FOCUSED = "focused";

    /**
     * {@code surveys.survey_instances.repeat_type}: обзорное прохождение по
     * плану таймлайна (v256, миграция 39). От {@code focused} отличается
     * только смыслом для интерфейса: набор вопросов тоже собирается по
     * порогу, но врач назвал блок «обзором», и статистика/лента показывают
     * его отдельно.
     */
    public static final String REPEAT_REVIEW = "review";

    /** Сколько вопросов берём, когда ни один не прошёл порог: лучшие из худших. */
    static final int FALLBACK_QUESTION_COUNT = 3;

    /**
     * Поле вопроса в definition (v249): значение порога повтора. Поля нет у
     * опросов, опубликованных до v249, — для них действует общее правило
     * шаблона.
     */
    static final String REPEAT_THRESHOLD_FIELD = "repeatThreshold";

    /**
     * Поле вопроса в definition (v255): тип порога. {@code "percent"} —
     * доля максимума (правило v250), {@code "absolute"} — балл в единицах
     * шкалы. Оба необязательны: без {@code repeatThreshold} действует общий
     * порог шаблона.
     */
    static final String REPEAT_THRESHOLD_MODE_FIELD = "repeatThresholdMode";

    /** Тип порога вопроса: процент от максимума (v250). */
    static final String REPEAT_THRESHOLD_MODE_PERCENT = "percent";

    /** Тип порога вопроса: абсолютный балл (v255). */
    static final String REPEAT_THRESHOLD_MODE_ABSOLUTE = "absolute";

    static final int MIN_REPEAT_THRESHOLD_PERCENT = 0;
    static final int MAX_REPEAT_THRESHOLD_PERCENT = 100;

    static final int MIN_REPEAT_THRESHOLD_ABSOLUTE = 0;
    static final int MAX_REPEAT_THRESHOLD_ABSOLUTE = 1000;

    private static final Logger log = LoggerFactory.getLogger(SurveyRepeatSelector.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;

    public SurveyRepeatSelector(
            JdbcTemplate jdbc,
            CryptoService crypto
    ) {
        this.jdbc = jdbc;
        this.crypto = crypto;
    }

    /**
     * Набор вопросов нового прохождения.
     *
     * <p>Данные читаются <b>одним запросом</b> (аудит P2-6): последнее полное
     * прохождение, ответы к нему и {@code definition} версии соединяются
     * {@code JOIN LATERAL}. Раньше на каждое создание прохождения уходило
     * четыре запроса — «последнее полное», ответы, вопросы версии и
     * definition. Настройки шаблона генератор уже передаёт; отдельное
     * чтение — только если {@code settings == null}.
     *
     * <p>План таймлайна (v256) не учитывается: у вызова нет даты
     * прохождения, поэтому определение читается прежним путём и отбор идёт
     * по правилам периода. Генератор расписания передаёт
     * {@link PlanContext} — см. {@link #select(UUID, UUID, UUID,
     * SurveyRepeatSettings, OffsetDateTime, PlanContext)}.
     *
     * @param patientId   {@code survey_instances.user_id};
     * @param templateId  {@code survey_instances.template_id};
     * @param versionId   версия, по которой создаётся прохождение;
     * @param settings    настройки шаблона (уже прочитаны генератором) или
     *                    {@code null} — тогда читаются из БД;
     * @param instanceStart время начала создаваемого прохождения (по расписанию)
     */
    public Selection select(
            UUID patientId,
            UUID templateId,
            UUID versionId,
            SurveyRepeatSettings settings,
            OffsetDateTime instanceStart
    ) {
        return select(patientId, templateId, versionId, settings, instanceStart, null);
    }

    /**
     * То же, но с датой прохождения и датой начала назначения — для плана
     * таймлайна (v256).
     *
     * <p>План читается из {@code definition.meta.repeatPlan} версии. Если его
     * нет или {@code planContext == null}, работает прежнее правило периода
     * повтора: определения без плана проходятся ровно как раньше.
     *
     * @param patientId       {@code survey_instances.user_id};
     * @param templateId      {@code survey_instances.template_id};
     * @param versionId       версия, по которой создаётся прохождение;
     * @param settings        настройки шаблона или {@code null};
     * @param instanceStart   время начала создаваемого прохождения;
     * @param planContext     дата прохождения в зоне расписания и дата начала
     *                        назначения ({@code starts_at}); {@code null} —
     *                        план не учитывать
     */
    public Selection select(
            UUID patientId,
            UUID templateId,
            UUID versionId,
            SurveyRepeatSettings settings,
            OffsetDateTime instanceStart,
            PlanContext planContext
    ) {

        SurveyRepeatSettings resolved = settings != null ? settings : settingsOf(templateId);

        if (!resolved.adaptive() || patientId == null || templateId == null
                || versionId == null || instanceStart == null) {
            return Selection.fullSelection();
        }

        Upcoming upcoming = planOf(patientId, templateId, versionId, planContext);

        if (upcoming == null) {
            return Selection.fullSelection();
        }

        /*
         * Ответы тест-блоков читаются лениво: запрос уходит только если
         * выпавший блок периода ссылается на тестирование (v257). Без
         * завершённого прохождения теста ответов нет, и блок периода
         * считается по прежнему правилу — падения нет.
         */
        TestAnswers testAnswers = planBlockId ->
                testAnswersOf(patientId, templateId, versionId, planBlockId);

        Selection selection = upcoming.plan() != null
                ? decide(
                        resolved,
                        upcoming.plan(),
                        planContext,
                        upcoming.lastFullAt(),
                        instanceStart,
                        upcoming.candidates(),
                        testAnswers)
                : decide(
                        resolved,
                        RepeatPeriod.of(upcoming.meta(), resolved),
                        upcoming.lastFullAt(),
                        instanceStart,
                        upcoming.candidates());

        log.debug(
                "Адаптивный режим {}: последнее полное {} — {} прохождение из {} вопросов{}",
                templateId, upcoming.lastFullAt(), selection.repeatType(),
                selection.full() ? upcoming.candidates().size() : selection.questionIds().size(),
                upcoming.plan() != null ? " (план таймлайна)" : ""
        );

        return selection;
    }

    /**
     * Ответы последнего завершённого прохождения, созданного по конкретному
     * блоку плана ({@code survey_instances.plan_block_id}, миграция 40).
     *
     * <p>Поиск по колонке, а не по дате: связь «прохождение → блок» записана
     * генератором в момент создания, поэтому правка плана задним числом и
     * режим {@code times} (несколько прохождений в день) не путают источник.
     * Нет завершённого прохождения — {@code null}, и блок периода работает по
     * прежнему правилу.
     */
    private List<Candidate> testAnswersOf(
            UUID patientId, UUID templateId, UUID versionId, String planBlockId
    ) {

        if (planBlockId == null || planBlockId.isBlank()) {
            return null;
        }

        Loaded loaded = load(patientId, templateId, versionId, false, planBlockId);

        return loaded == null ? null : loaded.candidates();
    }

    /**
     * Что нужно решению: последнее полное прохождение, вопросы с ответами и
     * план (если он есть в определении).
     *
     * <p>Обычный случай — один запрос ({@link #load}). Второй нужен только
     * там, где «последнего полного» нет, а план есть: у плана может не быть
     * ни одного блока {@code kind = full}, и тогда прохождения существуют, но
     * «полного» среди них нет. Такой пациент уже проходил опрос, и план
     * обязан работать — иначе он навсегда получал бы полный набор.
     *
     * <p>Завершённых прохождений нет вовсе — набор полный (первое прохождение
     * не сокращается), но план всё равно читается: связь с блоком дня
     * записывается в {@code plan_block_id} (миграция 40). Иначе тест-блок
     * первого дня плана — обычное начало курса — не стал бы источником ответов
     * для последующих периодов, и {@code sourceTestId} молча не работал бы
     * ровно у тех пациентов, кто начал с тестирования.
     */
    private Upcoming planOf(
            UUID patientId, UUID templateId, UUID versionId, PlanContext planContext
    ) {

        Loaded loaded = load(patientId, templateId, versionId, true);

        RepeatPlan plan = loaded == null ? null : RepeatPlan.of(loaded.meta());

        if (planContext == null || planContext.date() == null) {
            // Даты нет — прежний путь: правило периода, план не учитывается.
            return loaded == null
                    ? null
                    : new Upcoming(
                            loaded.fullAt(), loaded.candidates(), loaded.meta(), null);
        }

        if (plan == null) {

            if (loaded == null) {

                loaded = load(patientId, templateId, versionId, false);

                if (loaded == null) {
                    /*
                     * Пациент ещё ничего не проходил: полный набор, но план из
                     * определения версии нужен для связи с блоком дня.
                     */
                    RepeatPlan first = planOfDefinition(versionId);

                    return first == null
                            ? null
                            : new Upcoming(null, List.of(), null, first);
                }
            }

            plan = RepeatPlan.of(loaded.meta());
        }

        return new Upcoming(loaded.fullAt(), loaded.candidates(), loaded.meta(), plan);
    }

    /**
     * План из определения версии — без прохождений пациента. Нужен только
     * первому прохождению: чтобы записать {@code plan_block_id}, не требуется
     * ни ответов, ни баллов. Битое определение — {@code null} (плана нет):
     * {@link #parseDefinition} уже пишет WARN и не роняет создание
     * прохождения.
     */
    private RepeatPlan planOfDefinition(UUID versionId) {

        if (versionId == null) {
            return null;
        }

        List<String> rows = jdbc.queryForList(
                "SELECT definition::text FROM surveys.survey_template_versions WHERE id = ?",
                String.class,
                versionId
        );

        if (rows.isEmpty() || rows.get(0) == null) {
            return null;
        }

        return RepeatPlan.of(parseDefinition(rows.get(0)).meta());
    }

    /**
     * Настройки шаблона из БД. Нет шаблона или битые значения — режим
     * выключен ({@link SurveyRepeatSettings#DEFAULT}).
     */
    public SurveyRepeatSettings settingsOf(UUID templateId) {

        if (templateId == null) {
            return SurveyRepeatSettings.DEFAULT;
        }

        List<SurveyRepeatSettings> rows = jdbc.query(
                """
                        SELECT repeat_mode, repeat_cycle_days, repeat_low_score_percent,
                               repeat_low_score_absolute
                          FROM surveys.survey_templates
                         WHERE id = ?
                        """,
                (rs, rowNum) -> SurveyRepeatSettings.of(
                        rs.getString("repeat_mode"),
                        rs.getObject("repeat_cycle_days", Integer.class),
                        rs.getObject("repeat_low_score_percent", Integer.class),
                        rs.getObject("repeat_low_score_absolute", Integer.class)
                ),
                templateId
        );

        return rows.isEmpty() ? SurveyRepeatSettings.DEFAULT : rows.get(0);
    }

    /**
     * Чистое правило выбора набора: без БД и без часов, поэтому проверяется
     * unit-тестами.
     *
     * <p>Период не передан — считается «каждые N дней» из настроек шаблона,
     * то есть прежнее поведение v246/v250. Так старые вызовы и тесты
     * остаются осмысленными.
     *
     * @param settings      настройки шаблона;
     * @param lastFullAt    когда завершилось последнее полное прохождение;
     *                      {@code null} — полного ещё не было;
     * @param instanceStart время начала создаваемого прохождения;
     * @param candidates    вопросы версии по порядку, с ответами последнего
     *                      полного прохождения (если нашлись)
     */
    static Selection decide(
            SurveyRepeatSettings settings,
            OffsetDateTime lastFullAt,
            OffsetDateTime instanceStart,
            List<Candidate> candidates
    ) {

        return decide(
                settings,
                RepeatPeriod.of(settings),
                lastFullAt,
                instanceStart,
                candidates
        );
    }

    /**
     * То же правило с явным периодом полного прохождения (v253).
     *
     * @param settings      настройки шаблона;
     * @param period        период полного прохождения из {@code definition.meta};
     *                      {@code null} — «каждые N дней» из настроек;
     * @param lastFullAt    когда завершилось последнее полное прохождение;
     *                      {@code null} — полного ещё не было;
     * @param instanceStart время начала создаваемого прохождения;
     * @param candidates    вопросы версии по порядку, с ответами последнего
     *                      полного прохождения (если нашлись)
     */
    static Selection decide(
            SurveyRepeatSettings settings,
            RepeatPeriod period,
            OffsetDateTime lastFullAt,
            OffsetDateTime instanceStart,
            List<Candidate> candidates
    ) {

        List<Candidate> all = candidates == null ? List.of() : candidates;

        if (settings == null || !settings.adaptive()
                || lastFullAt == null || instanceStart == null || all.isEmpty()) {
            return Selection.fullSelection();
        }

        RepeatPeriod resolved = period == null ? RepeatPeriod.of(settings) : period;
        OffsetDateTime nextFullAt = nextFullAt(resolved, lastFullAt, instanceStart);

        if (!instanceStart.isBefore(nextFullAt)) {
            return Selection.fullSelection();
        }

        List<Scored> scorable = new ArrayList<>(all.size());
        List<Scored> repeat = new ArrayList<>(all.size());

        for (Candidate candidate : all) {
            Optional<SurveyQuestionScore.Score> score =
                    SurveyQuestionScore.of(candidate.definitionQuestion(), candidate.answer());

            if (score.isEmpty()) {
                continue;
            }

            Scored item = new Scored(candidate, score.get());
            scorable.add(item);

            if (repeats(item, settings)) {
                repeat.add(item);
            }
        }

        if (scorable.isEmpty()) {
            return Selection.fullSelection();
        }

        if (repeat.isEmpty()) {
            /*
             * Ни один вопрос не прошёл порог — короткое прохождение всё
             * равно короткое: берём до трёх вопросов с наименьшим
             * относительным баллом (при равенстве — раньше по порядку
             * опроса). Полное прохождение произойдёт по циклу.
             */
            List<UUID> fallback = scorable.stream()
                    .sorted(Comparator
                            .comparingDouble(Scored::fraction)
                            .thenComparingInt(item -> item.candidate().orderNumber()))
                    .limit(FALLBACK_QUESTION_COUNT)
                    .sorted(Comparator.comparingInt(item -> item.candidate().orderNumber()))
                    .map(item -> item.candidate().templateQuestionId())
                    .toList();

            return focused(fallback, all.size());
        }

        List<UUID> repeatIds = repeat.stream()
                .sorted(Comparator.comparingInt(item -> item.candidate().orderNumber()))
                .map(item -> item.candidate().templateQuestionId())
                .toList();

        return focused(repeatIds, all.size());
    }

    /**
     * Правило выбора набора по плану таймлайна (v256) — чистое, без БД и
     * часов.
     *
     * <p>В отличие от {@link #decide(SurveyRepeatSettings, RepeatPeriod,
     * OffsetDateTime, OffsetDateTime, List)}, период повтора не участвует:
     * «полное» прохождение задаёт блок {@code kind = full}. {@code lastFullAt}
     * нужен только как признак «пациент уже проходил опрос» — пока он
     * {@code null}, набор всегда полный, какой бы блок ни выпал на день.
     *
     * @param settings      настройки шаблона (режим должен быть адаптивным);
     * @param plan          план таймлайна; {@code null} — правило периода;
     * @param context       дата прохождения и дата начала назначения;
     *                      {@code null} — план не учитывать;
     * @param lastFullAt    когда завершилось последнее полное прохождение
     *                      ({@code null} — опрос ещё не проходили; с включённым
     *                      планом сюда передаётся последнее <b>любое</b>
     *                      завершённое прохождение);
     * @param instanceStart время начала создаваемого прохождения;
     * @param candidates    вопросы версии по порядку, с ответами последнего
     *                      завершённого прохождения
     */
    static Selection decide(
            SurveyRepeatSettings settings,
            RepeatPlan plan,
            PlanContext context,
            OffsetDateTime lastFullAt,
            OffsetDateTime instanceStart,
            List<Candidate> candidates
    ) {
        return decide(
                settings, plan, context, lastFullAt, instanceStart, candidates, null);
    }

    /**
     * То же правило с ответами тест-блоков (v257).
     *
     * <p>Блок периода, у которого задан {@code sourceTestId}, собирает
     * «слабые» вопросы по <b>ответам указанного тестирования</b>, а не по
     * последним ответам пациента. Правило сравнения, лестница порогов и
     * фолбэк «слабых нет» не меняются: меняется только источник балла
     * ({@link #scoredSource}).
     *
     * @param testAnswers ответы прохождений тест-блоков;
     *                    {@code null} — их нет, работает прежнее правило
     */
    static Selection decide(
            SurveyRepeatSettings settings,
            RepeatPlan plan,
            PlanContext context,
            OffsetDateTime lastFullAt,
            OffsetDateTime instanceStart,
            List<Candidate> candidates,
            TestAnswers testAnswers
    ) {

        if (plan == null || context == null || context.date() == null) {
            return decide(
                    settings,
                    RepeatPeriod.of(settings),
                    lastFullAt,
                    instanceStart,
                    candidates
            );
        }

        List<Candidate> all = candidates == null ? List.of() : candidates;

        if (settings == null || !settings.adaptive() || instanceStart == null) {
            return Selection.fullSelection();
        }

        RepeatPlan.Block block = plan.blockFor(context.date(), context.assignmentStart());

        if (block == null) {
            /*
             * День вне всех блоков (дыра в плане): полный набор, а не пустое
             * прохождение — опечатка в разбиении не должна отнимать у
             * пациента опрос.
             */
            return Selection.fullSelection();
        }

        if (lastFullAt == null) {
            /*
             * Пациент ещё не проходил опрос: набор всегда полный, какой бы
             * блок ни выпал на день (пауза — тоже, иначе пациент остался бы
             * без первого прохождения вовсе). Связь с блоком дня при этом
             * записывается (v257): тест-блок первого дня — обычный случай
             * начала плана, и блок периода должен найти его ответы.
             */
            return block.pause()
                    ? Selection.fullSelection()
                    : new Selection(REPEAT_FULL, List.of(), block.id());
        }

        if (all.isEmpty()) {
            return Selection.fullSelection();
        }

        if (block.pause()) {
            return Selection.skippedSelection();
        }

        String repeatType = block.repeatType();

        if (block.selectsAll()) {
            /*
             * kind = full даёт repeat_type = full и пустой список id («все
             * вопросы»). Для review/test с include = all набор тоже полный, но
             * тип прохождения остаётся типом блока: его задаёт блок, а не
             * размер набора.
             */
            return block.full()
                    ? new Selection(REPEAT_FULL, List.of(), block.id())
                    : new Selection(repeatType, List.of(), block.id());
        }

        if (block.selectsSelected()) {

            List<UUID> selected = selectedIds(block, all);

            if (selected.isEmpty()) {
                // Ссылки на несуществующие вопросы (дрейф данных) — показываем
                // всё, а не пустую форму.
                return new Selection(repeatType, List.of(), block.id());
            }

            return new Selection(repeatType, selected, block.id());
        }

        List<Candidate> source = scoredSource(plan, block, all, testAnswers);

        List<Scored> scorable = new ArrayList<>(source.size());
        List<Scored> weak = new ArrayList<>(source.size());

        /*
         * Направление фолбэка «ни один вопрос не прошёл порог» (v258): общий
         * порог блока — его направление задаёт врач для всего блока. Если
         * общего порога нет, берётся направление первого по порядку порога,
         * которым блок судил вопрос (смешанный блок — редкий случай, и
         * предсказуемое «первый порог» лучше случайного выбора).
         */
        RepeatPlan.Threshold reference = block.threshold();

        for (Candidate candidate : source) {

            Optional<SurveyQuestionScore.Score> score =
                    SurveyQuestionScore.of(candidate.definitionQuestion(), candidate.answer());

            if (score.isEmpty()) {
                continue;
            }

            Scored item = new Scored(candidate, score.get());
            scorable.add(item);

            RepeatPlan.Threshold threshold = thresholdFor(block, item, settings);

            if (reference == null) {
                reference = threshold;
            }

            if (qualifies(item, threshold, settings)) {
                weak.add(item);
            }
        }

        if (scorable.isEmpty()) {
            /*
             * Ни один вопрос не оценивается (опрос из свободного текста или
             * прохождение теста без ответов на эти вопросы): сокращать нечего —
             * набор полный, как и в прежнем правиле.
             */
            return Selection.fullSelection();
        }

        if (weak.isEmpty()) {
            /*
             * Ни один вопрос не прошёл порог — фолбэк: до трёх вопросов с
             * крайним относительным баллом (при равенстве — раньше по опросу).
             * Направление то же, что у порогов блока: при {@code less} —
             * наименьшие баллы («самые слабые»), при {@code greater} —
             * наибольшие («самые выраженные»). Смысл сохраняется: фолбэк
             * показывает вопросы, ближе всего подошедшие к порогу со своей
             * стороны, и не оставляет блок-период без набора вовсе. Тип
             * прохождения остаётся типом блока: план сказал «по порогу»,
             * набор полным не становится.
             */
            Comparator<Scored> order = Comparator.comparingDouble(Scored::fraction);

            if (reference != null && reference.greater()) {
                order = order.reversed();
            }

            List<UUID> fallback = scorable.stream()
                    .sorted(order.thenComparingInt(item -> item.candidate().orderNumber()))
                    .limit(FALLBACK_QUESTION_COUNT)
                    .sorted(Comparator.comparingInt(item -> item.candidate().orderNumber()))
                    .map(item -> item.candidate().templateQuestionId())
                    .toList();

            return new Selection(repeatType, fallback, block.id());
        }

        List<UUID> weakIds = weak.stream()
                .sorted(Comparator.comparingInt(item -> item.candidate().orderNumber()))
                .map(item -> item.candidate().templateQuestionId())
                .toList();

        return new Selection(repeatType, weakIds, block.id());
    }

    /**
     * Источник балла для блока {@code include = below} (v257).
     *
     * <p>Без {@code sourceTestId} — вопросы версии с ответами последнего
     * завершённого прохождения (прежнее правило). Со {@code sourceTestId} —
     * вопросы версии с ответами последнего завершённого прохождения
     * тест-блока. Тестирование ещё не пройдено (или ссылка не разрешилась при
     * терпимом чтении) — прежнее правило: пациент не остаётся без периода
     * из-за того, что тест не заполнен.
     *
     * <p>Вопросы, на которые в тестировании ответа нет, балла не имеют и в
     * набор не попадают: период собирается по ответам теста, а не по
     * последним ответам. Если ответов не нашлось ни на один вопрос, работает
     * фолбэк «набор полный».
     */
    private static List<Candidate> scoredSource(
            RepeatPlan plan,
            RepeatPlan.Block block,
            List<Candidate> all,
            TestAnswers testAnswers
    ) {

        if (!block.usesTestAnswers() || testAnswers == null) {
            return all;
        }

        RepeatPlan.Block testBlock = plan.testBlock(block.sourceTestId());

        if (testBlock == null) {
            return all;
        }

        List<Candidate> answers = testAnswers.answersFor(testBlock.id());

        return answers == null || answers.isEmpty() ? all : answers;
    }

    /**
     * Тип прохождения по виду блока плана (v256/v257): {@code full → full},
     * {@code below → focused}, {@code review → review}, {@code test → review}.
     * Неизвестный вид читается как {@code full}: это то же, что «плана нет».
     *
     * <p>Тестирование пишется типом {@code review}, а не новым значением
     * словаря: CHECK {@code survey_instances_repeat_type_check} (миграция 39)
     * не расширялся, а «найти прохождение теста» позволяет
     * {@code survey_instances.plan_block_id} (миграция 40) — тождество
     * прохождения задаёт блок плана, а не тип. Новое значение словаря
     * пришлось бы учитывать в статистике, ленте и кабинете врача, не добавив
     * ни одной возможности отбора.
     *
     * @param kind {@code full | below | review | pause | test} (регистр не значим)
     */
    public static String repeatTypeOf(String kind) {

        String value = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);

        return switch (value) {
            case RepeatPlan.KIND_BELOW -> REPEAT_FOCUSED;
            case RepeatPlan.KIND_REVIEW, RepeatPlan.KIND_TEST -> REPEAT_REVIEW;
            default -> REPEAT_FULL;
        };
    }

    /**
     * Порог «слабого» балла для вопроса в блоке плана (v256). Лестница от
     * частного к общему:
     *
     * <ol>
     *   <li>порог вопроса в блоке ({@code questionThresholds[qid]}) — самый
     *       частный и главный;</li>
     *   <li>{@code uniformThreshold = true} — общий порог блока
     *       {@link RepeatPlan.Block#threshold()}: один порог на все вопросы
     *       блока, пороги вопросов из определения не читаются;</li>
     *   <li>порог вопроса из определения ({@code repeatThreshold} /
     *       {@code repeatThresholdMode}, v249/v255) — когда единого порога
     *       нет и блок не требует единого;</li>
     *   <li>общий порог блока {@link RepeatPlan.Block#threshold()} — как
     *       значение по умолчанию для всего блока;</li>
     *   <li>{@code null} — порогов нет, действует общий порог шаблона
     *       ({@code repeat_low_score_absolute} / {@code
     *       repeat_low_score_percent}), см. {@link #qualifies}.</li>
     * </ol>
     *
     * <p>Вместе с порогом выбирается и его направление
     * ({@link RepeatPlan.Threshold#direction()}, v258): {@code less} —
     * вопрос попадает в набор, если балл строго ниже порога, {@code greater} —
     * если строго выше. Направление принадлежит выбранному порогу, а не
     * блоку: порог вопроса в блоке может смотреть вверх, а общий порог блока
     * — вниз. У порога из определения и у общего порога шаблона направления
     * нет — они всегда {@code less}.
     *
     * <p>{@code id} вопроса для поиска в {@code questionThresholds} — это
     * {@code questions[].id} определения (как текст), а для вопросов без
     * {@code id} — порядковый номер; {@code questionIds} блока работают так
     * же (см. {@link RepeatPlan#questionKeys}).
     *
     * @param block    блок плана;
     * @param item     вопрос с баллом;
     * @param settings настройки шаблона — последний фолбэк {@link #qualifies}
     */
    static RepeatPlan.Threshold thresholdFor(
            RepeatPlan.Block block,
            Scored item,
            SurveyRepeatSettings settings
    ) {

        if (block == null || item == null) {
            return null;
        }

        Candidate candidate = item.candidate();
        String primary = RepeatPlan.questionId(
                candidate.definitionQuestion(), candidate.orderNumber());
        String byOrder = String.valueOf(candidate.orderNumber());

        RepeatPlan.Threshold perQuestion = block.questionThresholds().get(primary);

        if (perQuestion == null) {
            perQuestion = block.questionThresholds().get(byOrder);
        }

        if (perQuestion != null) {
            return perQuestion;
        }

        if (block.uniformThreshold() && block.threshold() != null) {
            return block.threshold();
        }

        if (!block.uniformThreshold()) {

            RepeatPlan.Threshold fromQuestion =
                    definitionThreshold(candidate.definitionQuestion());

            if (fromQuestion != null) {
                return fromQuestion;
            }
        }

        return block.threshold();
    }

    /**
     * Порог вопроса из определения (v249/v255) как порог плана: абсолютный
     * режим читает {@link #repeatThresholdAbsolute}, иначе — процент
     * {@link #repeatThreshold}. Битого или отсутствующего порога нет — их
     * отсутствие и есть {@code null}.
     */
    private static RepeatPlan.Threshold definitionThreshold(JsonNode question) {

        if (REPEAT_THRESHOLD_MODE_ABSOLUTE.equals(questionThresholdMode(question))) {

            OptionalInt absolute = repeatThresholdAbsolute(question);

            return absolute.isPresent()
                    ? RepeatPlan.Threshold.absoluteOf(absolute.getAsInt())
                    : null;
        }

        OptionalInt percent = repeatThreshold(question);

        return percent.isPresent()
                ? RepeatPlan.Threshold.percentOf(percent.getAsInt())
                : null;
    }

    /**
     * Попадает ли вопрос в блок {@code include = below} по своему порогу.
     *
     * <p>Направление сравнения задаёт сам порог
     * ({@link RepeatPlan.Threshold#direction()}): {@code less} — вопросы
     * <b>строго ниже</b> порога (абсолютный {@code value < threshold},
     * процентный {@code fraction < threshold / 100.0} — то же, что у
     * legacy-правила шаблона); {@code greater} — <b>строго выше</b>
     * ({@code value > threshold} / {@code fraction > threshold / 100.0}).
     * Сравнение строгое в обе стороны. Порог вопроса из определения v250
     * смотрит наоборот — «не ниже»; это разные правила, и путать их нельзя.
     *
     * <p>Порога нет ({@code threshold == null}) — вопрос судится общим порогом
     * шаблона: абсолютным ({@code repeat_low_score_absolute}), если он задан,
     * иначе процентом {@code repeat_low_score_percent}. Общий порог шаблона
     * направления не имеет: это legacy-правило «слабее порога», и молча
     * переворачивать его нельзя. Вопрос без балла сюда не попадает вовсе
     * (его отсеял вызывающий код).
     *
     * @param item      вопрос с баллом;
     * @param threshold порог из {@link #thresholdFor}; {@code null} — порога в
     *                  плане нет;
     * @param settings  настройки шаблона: последний фолбэк, когда плана нет
     */
    static boolean qualifies(
            Scored item,
            RepeatPlan.Threshold threshold,
            SurveyRepeatSettings settings
    ) {

        if (item == null) {
            return false;
        }

        if (threshold != null) {
            return threshold.matches(item.value(), item.fraction());
        }

        if (settings == null) {
            return false;
        }

        if (settings.absoluteThreshold()) {
            return item.value() < settings.lowScoreAbsolute();
        }

        return item.fraction() < settings.lowScorePercent() / 100.0;
    }

    /**
     * Вопросы блока {@code include = selected} в порядке определения. Порог
     * для такого блока не применяется вовсе: врач перечислил вопросы явно.
     */
    private static List<UUID> selectedIds(RepeatPlan.Block block, List<Candidate> all) {

        List<UUID> ids = new ArrayList<>();

        for (Candidate candidate : all) {

            Set<String> keys = RepeatPlan.questionKeys(
                    candidate.definitionQuestion(), candidate.orderNumber());

            for (String id : block.questionIds()) {
                if (keys.contains(id)) {
                    ids.add(candidate.templateQuestionId());
                    break;
                }
            }
        }

        return ids;
    }

    /**
     * Момент, начиная с которого новое прохождение снова полное (v253):
     * сравнение прежнее — {@code instanceStart >= nextFullAt}.
     *
     * <ul>
     *   <li>{@code days} — {@code lastFullAt.plusDays(cycleDays)}: как с v246,
     *       вместе со смещением {@code lastFullAt} (поведение не меняется);</li>
     *   <li>{@code weekly} — ближайшая дата строго после даты
     *       {@code lastFullAt} с днём недели {@link RepeatPeriod#weekday()}
     *       (ISO: Пн=1 … Вс=7). Последнее полное в понедельник при
     *       weekday=1 даёт следующий понедельник: прохождение, завершённое в
     *       день планового полного, не считается «следующим полным» —
     *       иначе полный набор шёл бы два раза подряд;</li>
     *   <li>{@code monthly} — ближайшее число
     *       {@link RepeatPeriod#monthDay()} строго после даты
     *       {@code lastFullAt}: если в текущем месяце оно ещё впереди —
     *       этот месяц, иначе следующий. Числа, которого в месяце нет
     *       (31 в феврале), не бывает — берётся последний день месяца
     *       (28 или 29 по году); в следующем месяце clamp применяется к
     *       нему же.</li>
     * </ul>
     *
     * <p>Время суток у {@code weekly}/{@code monthly} — локальное время
     * {@code lastFullAt}, смещение — {@code instanceStart.getOffset()}: так
     * сравнение с плановым стартом не зависит от системной зоны сервера
     * (в Москве перехода на летнее время нет, но код на это не опирается).
     * Дата для выбора дня недели/числа — локальная дата {@code lastFullAt},
     * как она сохранена в БД.
     *
     * @param period        период полного прохождения; {@code null} — дни;
     * @param lastFullAt    когда завершилось последнее полное прохождение;
     * @param instanceStart время начала создаваемого прохождения
     */
    static OffsetDateTime nextFullAt(
            RepeatPeriod period,
            OffsetDateTime lastFullAt,
            OffsetDateTime instanceStart
    ) {

        if (lastFullAt == null || instanceStart == null) {
            return lastFullAt;
        }

        RepeatPeriod resolved = period == null ? RepeatPeriod.DEFAULT : period;

        String mode = resolved.mode() == null ? RepeatPeriod.DAYS : resolved.mode();

        LocalTime time = lastFullAt.toLocalTime();
        ZoneOffset offset = instanceStart.getOffset();

        return switch (mode) {
            case RepeatPeriod.WEEKLY -> OffsetDateTime.of(
                    nextWeeklyDate(lastFullAt.toLocalDate(), resolved.weekday()), time, offset
            );
            case RepeatPeriod.MONTHLY -> OffsetDateTime.of(
                    nextMonthlyDate(lastFullAt.toLocalDate(), resolved.monthDay()), time, offset
            );
            default -> lastFullAt.plusDays(resolved.cycleDays());
        };
    }

    /**
     * Ближайшая дата с днём недели {@code weekday} (ISO: Пн=1 … Вс=7)
     * <b>строго после</b> {@code date}. Если {@code date} уже приходится на
     * этот день недели, берётся следующая неделя, а не тот же день.
     */
    static LocalDate nextWeeklyDate(LocalDate date, int weekday) {

        int shift = weekday - date.getDayOfWeek().getValue();

        if (shift <= 0) {
            shift += 7;
        }

        return date.plusDays(shift);
    }

    /**
     * Ближайшая дата с числом {@code monthDay} <b>строго после</b>
     * {@code date}: этот месяц, если число ещё впереди, иначе следующий.
     * Число, которого в месяце нет (31 в феврале), заменяется последним днём
     * месяца.
     */
    static LocalDate nextMonthlyDate(LocalDate date, int monthDay) {

        YearMonth current = YearMonth.from(date);
        int day = dayOfMonth(current, monthDay);

        if (day > date.getDayOfMonth()) {
            return current.atDay(day);
        }

        YearMonth next = current.plusMonths(1);

        return next.atDay(dayOfMonth(next, monthDay));
    }

    /** Число месяца с clamp: 31 в феврале — 28 или 29. */
    private static int dayOfMonth(YearMonth month, int monthDay) {
        return Math.min(monthDay, month.lengthOfMonth());
    }

    /**
     * Проходит ли вопрос правило повтора. Правила выбираются <b>для каждого
     * вопроса отдельно</b> и по приоритету от вопроса к шаблону:
     *
     * <ol>
     *   <li>{@code repeatThresholdMode = "absolute"} и корректное число
     *       {@code repeatThreshold} — вопрос повторяется, если его абсолютный
     *       балл <b>строго ниже</b> порога: {@code value < repeatThreshold}.
     *       Режим без числа или с битым значением переходит к общему правилу
     *       шаблона (недописанная настройка не должна ронять отбор);</li>
     *   <li>{@code repeatThreshold} задан (режим {@code "percent"} или режим
     *       не задан — опрос конструктора v249) — вопрос повторяется, если
     *       его балл <b>не ниже</b> порога: {@code fraction >= repeatThreshold
     *       / 100.0};</li>
     *   <li>общий абсолютный порог шаблона
     *       ({@code repeat_low_score_absolute}, миграция 38) — вопрос
     *       повторяется, если его абсолютный балл строго ниже порога;</li>
     *   <li>иначе — legacy-правило v246: вопрос повторяется, если он
     *       <b>слабее</b> шаблонного процента {@code repeat_low_score_percent}:
     *       {@code fraction < lowScorePercent / 100.0}.</li>
     * </ol>
     *
     * <p>Сравниваем доли, а не проценты: {@code fraction * 100} для 7/10
     * в double даёт 69,999… и «не ниже 70 %» ложно бы не выполнялось.
     *
     * @param item     вопрос с посчитанным баллом и долей максимума;
     * @param settings настройки шаблона: общий абсолютный порог (или
     *                 {@code null}) и процент для старых определений, 1..100
     */
    private static boolean repeats(Scored item, SurveyRepeatSettings settings) {

        JsonNode definition = item.candidate().definitionQuestion();

        if (REPEAT_THRESHOLD_MODE_ABSOLUTE.equals(questionThresholdMode(definition))) {
            OptionalInt absolute = repeatThresholdAbsolute(definition);

            if (absolute.isPresent()) {
                return item.value() < absolute.getAsInt();
            }

            /*
             * «Абсолютный» без корректного числа — не ошибка отбора: настройку
             * могли не дописать, а definition мог прийти с дрейфом данных.
             * Дальше действует общий порог шаблона, как если бы своего порога
             * у вопроса не было.
             */
        } else {
            OptionalInt threshold = repeatThreshold(definition);

            if (threshold.isPresent()) {
                return item.fraction() >= threshold.getAsInt() / 100.0;
            }
        }

        if (settings.absoluteThreshold()) {
            return item.value() < settings.lowScoreAbsolute();
        }

        return item.fraction() < settings.lowScorePercent() / 100.0;
    }

    /**
     * Тип порога вопроса ({@code repeatThresholdMode}, v255):
     * {@code "percent"}, {@code "absolute"} или {@code null} — режима нет
     * (опрос до v255) либо значение битое. Неизвестное значение трактуется
     * как «режим не задан»: тогда процентный порог читается по правилу
     * обратной совместимости v249.
     *
     * @param question узел {@code definition.questions[order−1]} или
     *                 {@code null}, если definition нет
     */
    static String questionThresholdMode(JsonNode question) {

        if (question == null || !question.isObject()) {
            return null;
        }

        JsonNode node = question.path(REPEAT_THRESHOLD_MODE_FIELD);

        if (node.isMissingNode() || node.isNull()) {
            return null;
        }

        String text = node.asText("").trim().toLowerCase(Locale.ROOT);

        if (REPEAT_THRESHOLD_MODE_ABSOLUTE.equals(text)) {
            return REPEAT_THRESHOLD_MODE_ABSOLUTE;
        }

        if (REPEAT_THRESHOLD_MODE_PERCENT.equals(text)) {
            return REPEAT_THRESHOLD_MODE_PERCENT;
        }

        return null;
    }

    /**
     * Порог повтора вопроса в процентах из {@code definition.questions[i]}
     * ({@code repeatThreshold}, v249): целое 0…100 %.
     *
     * <p>Принимается число или строка с числом. Пустое, дробное, вне
     * диапазона (например {@code 150} или {@code -3}) или нечисловое
     * ({@code "abc"}) значение — {@link OptionalInt#empty()}: это то же
     * самое, что поле не задано, то есть общее правило шаблона. Так мусор
     * в definition не переворачивает правило уже опубликованного опроса.
     *
     * <p>Читается, когда тип порога — {@code "percent"} или не задан (опрос
     * до v255). В абсолютном режиме вместо этого метода вызывается
     * {@link #repeatThresholdAbsolute}.
     *
     * @param question узел {@code definition.questions[order−1]} или
     *                 {@code null}, если definition нет
     */
    static OptionalInt repeatThreshold(JsonNode question) {

        return questionThreshold(
                question, MIN_REPEAT_THRESHOLD_PERCENT, MAX_REPEAT_THRESHOLD_PERCENT);
    }

    /**
     * Порог повтора вопроса в абсолютных единицах шкалы
     * ({@code repeatThreshold} при {@code repeatThresholdMode = "absolute"},
     * v255): целое 0…1000. Нет поля, битые и дробные значения — пусто, то
     * есть «своего порога нет» и действует общее правило шаблона.
     *
     * @param question узел {@code definition.questions[order−1]} или
     *                 {@code null}, если definition нет
     */
    static OptionalInt repeatThresholdAbsolute(JsonNode question) {

        return questionThreshold(
                question, MIN_REPEAT_THRESHOLD_ABSOLUTE, MAX_REPEAT_THRESHOLD_ABSOLUTE);
    }

    /**
     * Целое значение {@code repeatThreshold} в диапазоне {@code min..max}.
     * Число и строка с числом поддерживаются; пустое, дробное, нечисловое и
     * выходящее за границы значение — {@link OptionalInt#empty()}.
     */
    private static OptionalInt questionThreshold(JsonNode question, int min, int max) {

        if (question == null || !question.isObject()) {
            return OptionalInt.empty();
        }

        JsonNode node = question.path(REPEAT_THRESHOLD_FIELD);

        if (node.isMissingNode() || node.isNull()) {
            return OptionalInt.empty();
        }

        if (node.isIntegralNumber()) {
            return node.canConvertToInt()
                    ? thresholdOf(node.asInt(), min, max)
                    : OptionalInt.empty();
        }

        if (node.isNumber()) {
            double value = node.asDouble();
            return Double.isFinite(value) && value == Math.rint(value)
                    ? thresholdOf((int) value, min, max)
                    : OptionalInt.empty();
        }

        String text = node.asText("").trim();

        if (text.isEmpty()) {
            return OptionalInt.empty();
        }

        try {
            return thresholdOf(Integer.parseInt(text), min, max);
        } catch (NumberFormatException e) {
            return OptionalInt.empty();
        }
    }

    /** Целое в допустимом диапазоне или {@link OptionalInt#empty()}. */
    private static OptionalInt thresholdOf(int value, int min, int max) {

        if (value < min || value > max) {
            return OptionalInt.empty();
        }

        return OptionalInt.of(value);
    }

    /**
     * Короткий набор. Если он совпал с полным (порог прошли все вопросы),
     * это полное прохождение: иначе цикл «раз в N дней полное» не наступал бы
     * никогда.
     */
    private static Selection focused(List<UUID> ids, int totalQuestions) {

        if (ids.isEmpty() || ids.size() >= totalQuestions) {
            return Selection.fullSelection();
        }

        return new Selection(REPEAT_FOCUSED, List.copyOf(ids));
    }

    // ── Чтение данных ───────────────────────────────────────────────

    /**
     * Последнее полное прохождение, вопросы версии с ответами на него и
     * definition — <b>один</b> запрос (аудит P2-6).
     *
     * <p>{@code CROSS JOIN LATERAL} даёт строку только при наличии
     * завершённого полного прохождения; если его нет, запрос не возвращает
     * ничего — это «первое прохождение», то есть полный набор.
     *
     * <p>Пара «вопрос → ответ» ищется по коду: id строк версии в новом и
     * старом прохождении разные (снимок версии), а код
     * ({@code Q<id конструктора>}) стабилен. При повторе вопроса в одном
     * прохождении берётся первый по id экземпляр вопроса и последний по
     * времени ответ к нему — прежнее правило ({@code DISTINCT ON}).
     *
     * <p>{@code definition} версии отдаётся строкой в каждой строке
     * результата: разбирается один раз, а не отдельным запросом.
     */
    private Loaded load(UUID patientId, UUID templateId, UUID versionId) {
        return load(patientId, templateId, versionId, true);
    }

    /**
     * То же чтение с выбором «какое прохождение считать исходным»:
     * {@code fullOnly = true} — последнее завершённое <b>полное</b>
     * (поведение всех правил до v256), {@code false} — последнее завершённое
     * любого типа. Второй режим нужен плану таймлайна: у плана может не быть
     * ни одного блока {@code kind = full}, и «полного» прохождения не
     * появится никогда — но пациент опрос уже проходил, и план обязан
     * работать.
     *
     * <p>{@code planBlockId} (v257) сужает выборку до прохождений, созданных
     * по конкретному блоку плана ({@code survey_instances.plan_block_id},
     * миграция 40): так блок периода находит ответы тестирования. Дата здесь
     * не годится — она не различает несколько прохождений одного дня (режим
     * {@code times}) и не знает о правке плана задним числом.
     *
     * @param fullOnly    {@code true} — искать только {@code repeat_type = 'full'};
     * @param planBlockId id блока плана или {@code null} — без фильтра
     */
    private Loaded load(
            UUID patientId, UUID templateId, UUID versionId, boolean fullOnly
    ) {
        return load(patientId, templateId, versionId, fullOnly, null);
    }

    private Loaded load(
            UUID patientId,
            UUID templateId,
            UUID versionId,
            boolean fullOnly,
            String planBlockId
    ) {

        String repeatFilter = fullOnly ? "AND inst.repeat_type = 'full'" : "";

        String planFilter = planBlockId == null || planBlockId.isBlank()
                ? ""
                : "AND inst.plan_block_id = ?";

        List<Object> params = new ArrayList<>(4);
        params.add(patientId);
        params.add(templateId);

        if (!planFilter.isEmpty()) {
            params.add(planBlockId);
        }

        params.add(versionId);

        List<Row> rows = jdbc.query(
                """
                        SELECT i.id AS instance_id,
                               coalesce(i.completed_at, i.started_at) AS full_at,
                               q.id AS template_question_id,
                               q.order_number AS order_number,
                               ans.value_text AS value_text,
                               ans.value_number AS value_number,
                               v.definition::text AS definition
                          FROM surveys.survey_template_versions v
                          CROSS JOIN LATERAL (
                                SELECT inst.id, inst.completed_at, inst.started_at
                                  FROM surveys.survey_instances inst
                                 WHERE inst.user_id = ?
                                   AND inst.template_id = ?
                                   """
                        + repeatFilter + """
                                   AND inst.status = 'completed'
                                   """
                        + planFilter + """
                                 ORDER BY coalesce(inst.completed_at, inst.started_at) DESC,
                                          inst.started_at DESC,
                                          inst.id DESC
                                 LIMIT 1
                          ) i
                          JOIN surveys.survey_template_questions q
                            ON q.template_version_id = v.id
                          LEFT JOIN LATERAL (
                                SELECT answer.value_text, answer.value_number
                                  FROM surveys.survey_instance_questions iq
                                  JOIN surveys.survey_template_questions tq
                                    ON tq.id = iq.template_question_id
                                  JOIN LATERAL (
                                        SELECT a.value_text,
                                               a.value_number::text AS value_number
                                          FROM surveys.answers a
                                         WHERE a.instance_question_id = iq.id
                                         ORDER BY a.answered_at DESC, a.id DESC
                                         LIMIT 1
                                  ) answer ON true
                                 WHERE iq.instance_id = i.id
                                   AND btrim(tq.question_code) = btrim(q.question_code)
                                 ORDER BY iq.id
                                 LIMIT 1
                          ) ans ON true
                         WHERE v.id = ?
                         ORDER BY q.order_number, q.id
                        """,
                (rs, rowNum) -> new Row(
                        rs.getObject("instance_id", UUID.class),
                        rs.getObject("full_at", OffsetDateTime.class),
                        rs.getObject("template_question_id", UUID.class),
                        rs.getInt("order_number"),
                        rs.getString("value_text"),
                        rs.getString("value_number"),
                        rs.getString("definition")
                ),
                params.toArray()
        );

        if (rows.isEmpty() || rows.get(0).fullAt() == null) {
            return null;
        }

        /*
         * JSON версии разбирается один раз: из него берутся и вопросы
         * (пороги повтора), и meta (период полного прохождения, v253).
         */
        ParsedDefinition parsed = parseDefinition(rows.get(0).definition());

        List<Candidate> candidates = new ArrayList<>(rows.size());

        for (Row row : rows) {
            candidates.add(new Candidate(
                    row.templateQuestionId(),
                    row.orderNumber(),
                    parsed.questions().get(row.orderNumber()),
                    answerOf(row)
            ));
        }

        return new Loaded(rows.get(0).fullAt(), candidates, parsed.meta());
    }

    /** Ответ строки: расшифрованный текст либо числовое значение. */
    private String answerOf(Row row) {

        if (row.valueText() == null) {
            return row.valueNumber();
        }

        return crypto.decrypt(row.valueText());
    }

    /**
     * Разобранное definition версии: вопросы по {@code order_number} и блок
     * {@code meta} (период повтора, v253). Возвращается пара, а не карта:
     * JSON большой, второй раз его разбирать незачем.
     *
     * <p>Вопросы: проекция присваивает вопросу номер = позиции в массиве + 1,
     * это же правило использует {@link SurveyRoutingRules}. Нет definition, он
     * битый или короче проекции — у таких вопросов настройки нет, значит и
     * балла нет. {@code meta} — только объект; иначе {@code null}, и период
     * читается как {@code days}.
     *
     * <p>Битый JSON — WARN и пустой результат, как в
     * {@link SurveyRoutingRules#readDefinitions}: дрейф данных не должен
     * ронять создание прохождения.
     */
    private ParsedDefinition parseDefinition(String raw) {

        if (raw == null || raw.isBlank()) {
            return ParsedDefinition.EMPTY;
        }

        JsonNode definition;

        try {
            definition = MAPPER.readTree(raw);
        } catch (Exception e) {
            log.warn("Битый definition версии опроса: вопросы без настроек, "
                    + "адаптивный набор считается полным", e);
            return ParsedDefinition.EMPTY;
        }

        if (definition == null || definition.isNull()) {
            return ParsedDefinition.EMPTY;
        }

        JsonNode questions = definition.path("questions");
        Map<Integer, JsonNode> byOrder = new LinkedHashMap<>();

        if (questions.isArray()) {
            for (int index = 0; index < questions.size(); index++) {
                byOrder.put(index + 1, questions.get(index));
            }
        }

        JsonNode meta = definition.path("meta");

        return new ParsedDefinition(byOrder, meta.isObject() ? meta : null);
    }

    /** Строка соединения: прохождение, вопрос версии и ответ на него. */
    private record Row(
            UUID instanceId,
            OffsetDateTime fullAt,
            UUID templateQuestionId,
            int orderNumber,
            String valueText,
            String valueNumber,
            String definition
    ) {
    }

    /** Определение версии: вопросы по порядку и блок {@code meta} (или {@code null}). */
    private record ParsedDefinition(Map<Integer, JsonNode> questions, JsonNode meta) {

        static final ParsedDefinition EMPTY = new ParsedDefinition(Map.of(), null);
    }

    /**
     * Данные одного чтения: когда было последнее полное, вопросы с ответами и
     * блок {@code meta} определения (период полного прохождения, v253).
     */
    private record Loaded(OffsetDateTime fullAt, List<Candidate> candidates, JsonNode meta) {
    }

    /**
     * Данные решения с учётом плана (v256): тот же набор плюс сам план —
     * {@code null}, если плана в определении нет.
     */
    private record Upcoming(
            OffsetDateTime lastFullAt,
            List<Candidate> candidates,
            JsonNode meta,
            RepeatPlan plan
    ) {
    }

    /**
     * Прохождение: полный набор (пустой список id = «все вопросы»), короткий
     * набор конкретных вопросов или «в этот день не спрашиваем» (блок
     * {@code pause} плана таймлайна).
     *
     * @param repeatType   {@code full | focused | review};
     * @param questionIds  выбранные вопросы (пустой список — все вопросы
     *                     версии);
     * @param skipped      {@code true} — прохождение не создаётся вовсе
     *                     (блок {@code pause}); прочие поля при этом
     *                     синтетические и не используются;
     * @param planBlockId  id блока плана, по которому выбрано прохождение
     *                     (v257), или {@code null} — тогда связь не
     *                     записывается. Генератор сохраняет его в
     *                     {@code survey_instances.plan_block_id}: по нему блок
     *                     периода с {@code sourceTestId} находит ответы теста
     *                     (миграция 40)
     */
    public record Selection(
            String repeatType,
            List<UUID> questionIds,
            boolean skipped,
            String planBlockId
    ) {

        public Selection(String repeatType, List<UUID> questionIds) {
            this(repeatType, questionIds, false, null);
        }

        public Selection(String repeatType, List<UUID> questionIds, boolean skipped) {
            this(repeatType, questionIds, skipped, null);
        }

        public Selection(String repeatType, List<UUID> questionIds, String planBlockId) {
            this(repeatType, questionIds, false, planBlockId);
        }

        public Selection {
            questionIds = questionIds == null ? List.of() : List.copyOf(questionIds);
            planBlockId = planBlockId == null || planBlockId.isBlank()
                    ? null
                    : planBlockId.trim();
        }

        static Selection fullSelection() {
            return new Selection(REPEAT_FULL, List.of());
        }

        /**
         * В этот день прохождения не создаётся: блок {@code pause} плана
         * таймлайна. Генератор не вставляет строку и возвращает 0 созданных —
         * ровно так же, как когда создавать нечего.
         */
        static Selection skippedSelection() {
            return new Selection(REPEAT_FULL, List.of(), true);
        }

        /** {@code true} — набор полный: {@link #questionIds()} пуст, берутся все вопросы версии. */
        public boolean full() {
            return REPEAT_FULL.equals(repeatType) || questionIds.isEmpty();
        }
    }

    /**
     * Ответы прохождений тест-блоков для блока периода ({@code sourceTestId},
     * v257): по id блока — вопросы версии с ответами последнего завершённого
     * прохождения этого блока.
     *
     * <p>Интерфейс, а не готовый список: решение {@link #decide} — чистое, и
     * лишний запрос к БД делается только тогда, когда выпавший блок периода
     * действительно ссылается на тестирование.
     */
    @FunctionalInterface
    public interface TestAnswers {

        /**
         * @param planBlockId id блока {@code kind = test};
         * @return вопросы с ответами прохождения теста или {@code null}/
         *         пустой список — завершённого прохождения нет
         */
        List<Candidate> answersFor(String planBlockId);
    }

    /**
     * Контекст плана таймлайна (v256) для выбора набора: дата, на которую
     * создаётся прохождение, и дата начала назначения — от неё считается день
     * цикла.
     *
     * @param date            дата прохождения в зоне расписания;
     * @param assignmentStart дата {@code starts_at} назначения в зоне
     *                        расписания или {@code null} (тогда днём 1
     *                        считается сама дата прохождения)
     */
    public record PlanContext(LocalDate date, LocalDate assignmentStart) {
    }

    /**
     * Вопрос версии до выбора набора.
     *
     * @param templateQuestionId {@code survey_template_questions.id} версии;
     * @param orderNumber        порядок вопроса в опросе;
     * @param definitionQuestion узел {@code definition.questions[order−1]}
     *                           или {@code null}, если definition нет;
     * @param answer             ответ последнего полного прохождения
     *                           (расшифрованный) или {@code null}
     */
    public record Candidate(
            UUID templateQuestionId,
            int orderNumber,
            JsonNode definitionQuestion,
            String answer
    ) {
    }

    /**
     * Вопрос с посчитанным баллом: абсолютное значение и доля максимума.
     * Абсолютное значение нужно правилу {@code repeat_low_score_absolute}
     * (миграция 38), доля — процентным правилам и фолбэку «крайний
     * относительный балл» (наименьший при {@code direction = less},
     * наибольший при {@code greater}).
     */
    record Scored(Candidate candidate, SurveyQuestionScore.Score score) {

        /** Набранный балл без деления на максимум. */
        double value() {
            return score.value();
        }

        /** Доля максимума, 0..1. */
        double fraction() {
            return score.fraction();
        }
    }
}
