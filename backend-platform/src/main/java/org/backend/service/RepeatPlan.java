package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * План таймлайна адаптивного опроса (v256): какие вопросы пациент видит в
 * какой день цикла или месяца.
 *
 * <h2>Где живёт</h2>
 *
 * <p>План — часть определения версии: {@code definition.meta.repeatPlan}.
 * Отдельных колонок в БД нет и не нужно: план неотделим от редакции опроса,
 * а версия уже хранит определение целиком (JSONB). Определения без плана
 * читаются как {@code null} — поведение опубликованных до v256 опросов не
 * меняется (миграция 39 добавляет только значение {@code review} в CHECK
 * {@code survey_instance_instances.repeat_type}).
 *
 * <pre>{@code
 * { "anchoring": "cycle"|"calendar", "cycleDays": 30,
 *   "blocks": [ { "id": "b1", "fromDay": 1, "toDay": 7,
 *                 "kind": "full"|"below"|"review"|"pause"|"test",
 *                 "sourceTestId": "t1",
 *                 "uniformThreshold": true,
 *                 "threshold": {"mode": "percent"|"absolute", "value": 40,
 *                               "direction": "less"|"greater"},
 *                 "questionThresholds": {"1": {"mode": "percent", "value": 3,
 *                                              "direction": "greater"}},
 *                 "include": "all"|"below"|"selected",
 *                 "questionIds": [1, 2],
 *                 "affectsNext": true,
 *                 "patientTitle": "Недельный обзор" } ] }
 * }</pre>
 *
 * <h2>День плана</h2>
 *
 * <ul>
 *   <li>{@code anchoring = "cycle"} (значение по умолчанию) — день считается
 *       от начала назначения: {@code day = (дата прохождения − дата
 *       starts_at) + 1}, затем {@code dayOfCycle = ((day − 1) % cycleDays) +
 *       1}. Первый день назначения — день 1 первого цикла, тридцать первый —
 *       снова день 1 (при {@code cycleDays = 30}). {@code cycleDays} — 7..90;
 *       значения вне диапазона при чтении нормализуются, при сохранении —
 *       {@code 400}.</li>
 *   <li>{@code anchoring = "calendar"} — день месяца ({@code fromDay/toDay}
 *       блоков — числа месяца 1..31). Блок, у которого {@code toDay = 31},
 *       растягивается до конца месяца, если месяц короче: в феврале такой
 *       блок достаётся и 28-го (29-го в високосный год), в апреле — 30-го.
 *       Иначе дни 29–31 в коротком месяце в план не попадали бы вовсе.</li>
 * </ul>
 *
 * <p>День вне всех блоков (дыра в плане) или пустой список блоков — полный
 * набор вопросов: пациента нельзя оставлять без прохождения из-за опечатки в
 * разбиении. Блок {@code pause} — наоборот, осознанное «в этот день не
 * спрашиваем».
 *
 * <h2>Что делает блок</h2>
 *
 * <ol>
 *   <li>{@code kind = "pause"} — прохождение не создаётся (см.
 *       {@link SurveyRepeatSelector.Selection#skippedSelection()});</li>
 *   <li>{@code kind = "full"} или {@code include = "all"} — все вопросы
 *       версии;</li>
 *   <li>{@code include = "selected"} — только {@code questionIds}
 *       (порядок — как в определении, порог для такого блока не применяется);</li>
 *   <li>{@code include = "below"} — вопросы, чей балл проходит порог (по
 *       умолчанию — ниже порога, см. {@code direction}); источник
 *       балла — ответы прохождения тест-блока, если блок периода задаёт
 *       {@code sourceTestId} (v257), иначе последнее завершённое прохождение;
 *       порог выбирается по лестнице из
 *       {@link SurveyRepeatSelector#thresholdFor}: порог вопроса в блоке →
 *       общий порог блока ({@code uniformThreshold = true}) → порог вопроса в
 *       определении → порог блока → общий порог шаблона;</li>
 *   <li>тип прохождения ({@code repeat_type}) задаёт {@code kind}:
 *       {@code full → full}, {@code below → focused}, {@code review → review},
 *       {@code test → review} (см.
 *       {@link SurveyRepeatSelector#repeatTypeOf}).</li>
 * </ol>
 *
 * <p>{@code include} по умолчанию: {@code "all"} у {@code kind = "full"} и
 * {@code kind = "test"}, {@code "below"} у остальных видов — так блок без поля
 * работает по смыслу своего {@code kind}, а не молча показывает всё.
 * Тестирование по умолчанию спрашивает всё: его ответы — источник для
 * последующих периодов, и обрезать их без явной просьбы врача нельзя.
 *
 * <h2>Однодневное тестирование и {@code sourceTestId} (v257)</h2>
 *
 * <p>Два новых поля плана:
 *
 * <ul>
 *   <li>{@code kind = "test"} — блок-тестирование: занимает <b>ровно один
 *       день</b> ({@code fromDay == toDay}). Это полноценное прохождение:
 *       генератор создаёт его по общим правилам, пациент проходит, ответы
 *       сохраняются обычным путём. Свои {@code uniformThreshold} /
 *       {@code threshold} / {@code questionThresholds} / {@code include} /
 *       {@code questionIds} у него есть — как у любого блока, — но сам набор
 *       теста ни от чего, кроме дня, не зависит;</li>
 *   <li>{@code sourceTestId} — id блока-тестирования, по ответам которого
 *       период собирает вопросы. Ссылаться можно только на уже прошедший
 *       тест: тест обязан заканчиваться <b>строго раньше</b> начала блока
 *       периода ({@code test.toDay < period.fromDay}), иначе период собирал
 *       бы вопросы по ответам, которых в момент генерации ещё нет.</li>
 * </ul>
 *
 * <p>Связь «прохождение → блок плана» хранится в
 * {@code surveys.survey_instances.plan_block_id} (миграция 40): генератор
 * записывает в неё id выпавшего блока, а блок периода ищет по нему последнее
 * завершённое прохождение теста. Из даты связь не выводится: это повторная
 * реализация правила «день плана → блок», она ломается при правке плана
 * задним числом и в режиме {@code times} (несколько прохождений в день).
 *
 * <h2>Терпимое чтение плана</h2>
 *
 * <p>Уже сохранённое определение не роняет генератор: {@code sourceTestId},
 * который не находит блок, указывает не на {@code kind = "test"} или на блок
 * не строго раньше периода, читается как {@code null} — период считается по
 * прежнему правилу (последние ответы). Блок {@code kind = "test"} длиннее
 * одного дня <b>не обрезается и не отбрасывается</b>: он живёт как тест на
 * своём диапазоне дней, а источником служит последнее завершённое прохождение
 * этого блока. Обрезать его до одного дня значило бы объявить оставшиеся дни
 * дырой в плане и отдать по ним полный набор — это потеря данных пациента
 * ради формальности. Строгая проверка однодневности — только при сохранении
 * ({@link #validate}).
 *
 * <h2>Пороги блока</h2>
 *
 * <p>{@code threshold} — общий порог блока: {@code {"mode":"percent","value":
 * 40}} — «слабее 40 % максимума», {@code {"mode":"absolute","value":3}} —
 * «балл строго меньше 3». Значения: процент 1..100, абсолютный балл 0..1000
 * (та же защита от опечатки, что у колонки шаблона, миграция 38).
 * {@code questionThresholds} — точечные переопределения в блоке, ключ — id
 * вопроса в определении (число из {@code questions[].id}); для вопросов без
 * {@code id} ключом считается его порядковый номер. Отсутствующий порог — не
 * ошибка: лестница выше заканчивается общим порогом шаблона
 * ({@code repeat_low_score_absolute} / {@code repeat_low_score_percent}).
 *
 * <h2>Направление порога ({@code direction})</h2>
 *
 * <p>И у {@code threshold}, и у каждого порога в {@code questionThresholds}
 * есть необязательное поле {@code direction}: {@code "less"} (значение по
 * умолчанию) или {@code "greater"}. Оно задаёт, какие вопросы попадают в
 * набор {@code include = "below"}:
 *
 * <ul>
 *   <li>{@code less} — балл <b>строго ниже</b> порога: абсолютный
 *       {@code value < t}, процентный {@code fraction < t / 100.0} (прежнее
 *       поведение);</li>
 *   <li>{@code greater} — балл <b>строго выше</b> порога: абсолютный
 *       {@code value > t}, процентный {@code fraction > t / 100.0}. Сравнение
 *       тоже строгое: вопрос, набравший ровно порог, не попадает ни в
 *       {@code less}, ни в {@code greater}.</li>
 * </ul>
 *
 * <p>{@code direction} работает одинаково для {@code kind = "test"} и
 * обычных блоков: тест-блок тоже создаёт прохождение, и его набор может быть
 * «выше порога» ({@code include = "below"} у теста допустим). Направление
 * принадлежит конкретному порогу: порог вопроса в блоке может смотреть вверх,
 * а общий порог блока — вниз, и наоборот. Неизвестное или отсутствующее
 * значение при чтении — {@code less}: старые планы и определения не меняют
 * поведения, а опечатка в уже сохранённом определении не роняет генератор.
 * При сохранении неизвестное значение — {@code 400} (см. {@link #validate}).
 *
 * <h2>affectsNext в MVP не влияет на отбор</h2>
 *
 * <p>{@code affectsNext} читается и сохраняется, но <b>не участвует</b> в
 * выборе вопросов: набор всегда считается по ответам пациента (последнее
 * завершённое прохождение или — при {@code sourceTestId} — прохождение
 * тест-блока). Поле заведено для будущего «предсказания» следующего блока по
 * текущим ответам; пока оно не влияет ни на день, ни на состав, ни на тип
 * прохождения. Молчаливое «как будто true» недопустимо: врач видит настройку,
 * и она не должна менять опрос.
 *
 * <p>{@code patientTitle} — подпись блока для пациента («Недельный обзор»),
 * её использует клиент; сервер её не переписывает и в отборе не учитывает.
 *
 * <h2>Проверка при сохранении</h2>
 *
 * <p>{@link #validate(JsonNode)} вызывается валидатором payload конструктора
 * до любых INSERT/UPDATE: плана без блоков, пересекающихся блоков,
 * {@code fromDay > toDay}, дней вне диапазона (цикл — 1..cycleDays, календарь
 * — 1..31), неизвестных {@code kind/include/mode}, порогов вне диапазона,
 * {@code cycleDays} вне 7..90, ссылок на несуществующие вопросы, тестового
 * блока длиннее одного дня, {@code sourceTestId} без id блока/на сам себя/на
 * не тест-блок/не строго раньше начала периода — {@code 400} с понятным
 * текстом. Чтение при создании прохождения, наоборот, терпимое
 * ({@link #of}): дрейф данных в уже опубликованном определении не должен
 * ронять генератор расписания — битые блоки просто не участвуют в отборе.
 */
public record RepeatPlan(String anchoring, int cycleDays, List<Block> blocks) {

    /** Поле определения: {@code meta.repeatPlan}. */
    public static final String PLAN_FIELD = "repeatPlan";

    /** День цикла от даты начала назначения (значение по умолчанию). */
    public static final String ANCHORING_CYCLE = "cycle";

    /** День месяца: блоки считаются числами месяца. */
    public static final String ANCHORING_CALENDAR = "calendar";

    public static final int MIN_CYCLE_DAYS = 7;
    public static final int MAX_CYCLE_DAYS = 90;

    /** Цикл по умолчанию (как в примере формата): месяц. */
    public static final int DEFAULT_CYCLE_DAYS = 30;

    public static final int MIN_DAY = 1;
    public static final int MAX_CALENDAR_DAY = 31;

    /** Все вопросы версии. */
    public static final String KIND_FULL = "full";

    /** Только «слабые» вопросы (ниже порога). */
    public static final String KIND_BELOW = "below";

    /** Обзорное прохождение (тоже по порогу, но со своим типом). */
    public static final String KIND_REVIEW = "review";

    /** День без прохождения. */
    public static final String KIND_PAUSE = "pause";

    /**
     * Однодневное тестирование (v257): полноценное прохождение, чьи ответы
     * служат источником для блоков периода с {@code sourceTestId}. Занимает
     * ровно один день.
     */
    public static final String KIND_TEST = "test";

    public static final String INCLUDE_ALL = "all";
    public static final String INCLUDE_BELOW = "below";
    public static final String INCLUDE_SELECTED = "selected";

    public static final String THRESHOLD_MODE_PERCENT = "percent";
    public static final String THRESHOLD_MODE_ABSOLUTE = "absolute";

    /**
     * Направление порога (значение по умолчанию): вопрос попадает в набор,
     * если его балл <b>строго ниже</b> порога.
     */
    public static final String THRESHOLD_DIRECTION_LESS = "less";

    /**
     * Направление порога: вопрос попадает в набор, если его балл <b>строго
     * выше</b> порога.
     */
    public static final String THRESHOLD_DIRECTION_GREATER = "greater";

    public static final int MIN_THRESHOLD_PERCENT = 1;
    public static final int MAX_THRESHOLD_PERCENT = 100;
    public static final int MIN_THRESHOLD_ABSOLUTE = 0;
    public static final int MAX_THRESHOLD_ABSOLUTE = 1000;

    /** План без блоков бессмысленен: он ничем не отличается от «плана нет». */
    public RepeatPlan {
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
    }

    /** {@code true} — блоки заданы днями месяца, а не днями цикла. */
    public boolean calendar() {
        return ANCHORING_CALENDAR.equals(anchoring);
    }

    /** {@code true} — блоки заданы днями цикла от начала назначения. */
    public boolean cycle() {
        return !calendar();
    }

    /**
     * День плана для даты прохождения.
     *
     * <p>{@code cycle}: {@code day = (дата − starts_at) + 1}, затем
     * {@code dayOfCycle = ((day − 1) % cycleDays) + 1}. Дата прохождения —
     * <b>дата, на которую создаётся прохождение</b> в зоне расписания, а не
     * системное «сегодня»: генератор создаёт карточки на несколько дней
     * вперёд, и день каждого прохождения должен считаться по его дате, иначе
     * заранее созданная карточка получила бы неверный состав. Для «сегодня»
     * это то же самое, что {@code LocalDate.now(зоны)}.
     *
     * <p>{@code calendar}: число месяца даты.
     *
     * @param date             дата создаваемого прохождения в зоне расписания;
     *                         {@code null} — считается днём 1;
     * @param assignmentStart  дата начала назначения ({@code starts_at} в зоне
     *                         расписания); {@code null} — днём 1 считается
     *                         сама дата прохождения
     */
    public int dayOf(LocalDate date, LocalDate assignmentStart) {

        if (date == null) {
            return MIN_DAY;
        }

        if (calendar()) {
            return date.getDayOfMonth();
        }

        LocalDate start = assignmentStart == null ? date : assignmentStart;
        long day = ChronoUnit.DAYS.between(start, date) + 1;

        if (day < MIN_DAY) {
            // Прохождение раньше начала назначения (ручная правка данных):
            // считаем это первым днём, а не отрицательным.
            day = MIN_DAY;
        }

        int cycle = cycleDays < MIN_CYCLE_DAYS ? DEFAULT_CYCLE_DAYS : cycleDays;

        return (int) (((day - 1) % cycle) + 1);
    }

    /**
     * Блок, в который попадает день даты, или {@code null} — день вне блоков
     * (тогда набор полный).
     *
     * <p>В календарном режиме последний блок с {@code toDay = 31}
     * растягивается до конца месяца: в феврале он заканчивается 28-м (29-м в
     * високосный год), в апреле — 30-м.
     *
     * @param date            дата прохождения в зоне расписания;
     * @param assignmentStart дата начала назначения (для режима цикла)
     */
    public Block blockFor(LocalDate date, LocalDate assignmentStart) {

        if (blocks.isEmpty()) {
            return null;
        }

        int day = dayOf(date, assignmentStart);
        Block last = blocks.get(blocks.size() - 1);
        int monthLength = date == null ? MAX_CALENDAR_DAY : date.lengthOfMonth();

        for (Block block : blocks) {

            int to = block.toDay();

            if (calendar() && block == last && to == MAX_CALENDAR_DAY) {
                to = Math.max(to, monthLength);
            }

            if (day >= block.fromDay() && day <= to) {
                return block;
            }
        }

        return null;
    }

    // ── Чтение определения (терпимое) ───────────────────────────────

    /**
     * План из блока {@code meta} определения. {@code null} — плана нет,
     * он битый или в нём нет ни одного пригодного блока: тогда набор
     * считается по прежним правилам ({@link SurveyRepeatSelector}).
     *
     * <p>Чтение терпимое, {@code 400} здесь не бывает: это уже сохранённое
     * определение, и мусор в нём не должен ронять создание прохождения
     * (проверка payload — {@link #validate}). Блок без
     * {@code fromDay}/{@code toDay} или с {@code fromDay > toDay}
     * отбрасывается, неизвестные {@code kind}/{@code include} читаются как
     * {@code full}/{@code all}, порог вне диапазона — как «порога нет».
     * {@code sourceTestId}, который не находит тест-блок строго раньше
     * периода, читается как {@code null} — блок периода считается по прежнему
     * правилу (последние ответы), а не остаётся без набора вовсе.
     *
     * @param meta блок {@code meta} определения; {@code null} — нет данных
     */
    public static RepeatPlan of(JsonNode meta) {

        if (meta == null || !meta.isObject()) {
            return null;
        }

        JsonNode node = meta.path(PLAN_FIELD);

        if (!node.isObject()) {
            return null;
        }

        String anchoring = ANCHORING_CALENDAR.equals(text(node.path("anchoring")))
                ? ANCHORING_CALENDAR
                : ANCHORING_CYCLE;

        int cycleDays = intOr(node.path("cycleDays"), DEFAULT_CYCLE_DAYS);

        if (cycleDays < MIN_CYCLE_DAYS || cycleDays > MAX_CYCLE_DAYS) {
            cycleDays = DEFAULT_CYCLE_DAYS;
        }

        List<Block> parsed = new ArrayList<>();

        JsonNode nodes = node.path("blocks");

        if (nodes.isArray()) {
            for (JsonNode block : nodes) {
                Block value = blockOf(block);
                if (value != null) {
                    parsed.add(value);
                }
            }
        }

        if (parsed.isEmpty()) {
            return null;
        }

        List<Block> resolved = new ArrayList<>(parsed.size());

        for (Block block : parsed) {
            resolved.add(resolveSource(block, parsed));
        }

        return new RepeatPlan(anchoring, cycleDays, resolved);
    }

    /**
     * Блок с проверенной ссылкой на тестирование. Ссылка, которая не решает
     * ничего полезного (нет такого блока, это не тест, тест не строго раньше,
     * ссылка на себя), снимается — так уже сохранённое определение не теряет
     * прохождение из-за правки плана задним числом.
     */
    private static Block resolveSource(Block block, List<Block> all) {

        if (block.sourceTestId() == null) {
            return block;
        }

        Block source = null;

        for (Block candidate : all) {
            if (block.sourceTestId().equals(candidate.id()) && candidate.test()) {
                source = candidate;
                break;
            }
        }

        boolean usable = source != null
                && !block.equals(source)
                && source.toDay() < block.fromDay();

        return usable ? block : block.withSourceTestId(null);
    }

    /** Блок-тестирование с указанным id или {@code null}, если его нет. */
    public Block testBlock(String id) {

        if (id == null || id.isBlank()) {
            return null;
        }

        for (Block block : blocks) {
            if (block.test() && id.equals(block.id())) {
                return block;
            }
        }

        return null;
    }

    /** Блок определения или {@code null}, если его нельзя применить. */
    private static Block blockOf(JsonNode node) {

        if (node == null || !node.isObject()) {
            return null;
        }

        Integer fromDay = intOrNull(node.path("fromDay"));
        Integer toDay = intOrNull(node.path("toDay"));

        if (fromDay == null || toDay == null
                || fromDay < MIN_DAY || toDay < MIN_DAY || fromDay > toDay) {
            return null;
        }

        String kind = kindOf(text(node.path("kind")));
        if (kind == null) {
            kind = KIND_FULL;
        }

        String include = includeOf(text(node.path("include")));
        if (include == null) {
            include = defaultInclude(kind);
        }

        Map<String, Threshold> questionThresholds = new LinkedHashMap<>();
        JsonNode thresholds = node.path("questionThresholds");

        if (thresholds.isObject()) {
            thresholds.fields().forEachRemaining(entry -> {
                Threshold value = thresholdOf(entry.getValue());
                if (value != null) {
                    questionThresholds.put(entry.getKey().trim(), value);
                }
            });
        }

        List<String> questionIds = new ArrayList<>();
        JsonNode ids = node.path("questionIds");

        if (ids.isArray()) {
            for (JsonNode id : ids) {
                String key = questionIdText(id);
                if (key != null) {
                    questionIds.add(key);
                }
            }
        }

        return new Block(
                text(node.path("id")),
                fromDay,
                toDay,
                kind,
                node.path("uniformThreshold").asBoolean(false),
                thresholdOf(node.path("threshold")),
                questionThresholds,
                include,
                questionIds,
                node.path("affectsNext").asBoolean(false),
                text(node.path("patientTitle")),
                text(node.path("sourceTestId"))
        );
    }

    // ── Проверка payload конструктора (строгая) ─────────────────────

    /**
     * Проверка плана при сохранении черновика и создании опроса — до любых
     * INSERT/UPDATE (вызывается {@link SurveyPayloadValidator}).
     *
     * <p>Отказы ({@code 400}, тексты — контракт с клиентом):
     * <ul>
     *   <li>{@code meta.repeatPlan} не объект или {@code blocks} не массив/
     *       пуст — плана без блоков не бывает;</li>
     *   <li>{@code anchoring} — только {@code cycle}/{@code calendar};</li>
     *   <li>{@code cycleDays} — 7..90, в режиме цикла обязателен;</li>
     *   <li>{@code fromDay/toDay} — {@code fromDay <= toDay}, в диапазоне
     *       1..cycleDays (цикл) или 1..31 (календарь);</li>
     *   <li>блоки не пересекаются (в том числе не совпадают);</li>
     *   <li>{@code kind} — {@code full|below|review|pause}, {@code include} —
     *       {@code all|below|selected};</li>
     *   <li>порог — {@code mode = percent|absolute}, значение 1..100 или
     *       0..1000 соответственно, {@code direction} — {@code less|greater}
     *       (нет поля — {@code less});</li>
     *   <li>{@code questionIds} и ключи {@code questionThresholds} должны
     *       ссылаться на существующие вопросы определения;</li>
     *   <li>{@code kind = test} — ровно один день, обязательный {@code id},
     *       без своего {@code sourceTestId};</li>
     *   <li>{@code sourceTestId} — id блока {@code kind = test}, который
     *       существует, не является самим блоком и заканчивается <b>строго
     *       раньше</b> начала блока периода.</li>
     * </ul>
     *
     * <p>Плана нет — проверка ничего не делает: определения без него
     * сохраняются как раньше.
     *
     * @param survey нормализованный объект опроса конструктора
     * @throws ApiException {@code 400} на первый найденный дефект плана
     */
    public static void validate(JsonNode survey) {

        if (survey == null || !survey.isObject()) {
            return;
        }

        JsonNode meta = survey.path("meta");
        JsonNode plan = meta.isObject() ? meta.path(PLAN_FIELD) : null;

        if (plan == null || plan.isMissingNode() || plan.isNull()) {
            return;
        }

        if (!plan.isObject()) {
            throw ApiErrors.badRequest(
                    "Некорректный план таймлайна (" + PLAN_FIELD
                            + "): ожидался JSON-объект");
        }

        String anchoring = requireAnchoring(text(plan.path("anchoring")));
        int cycleDays = requireCycleDays(plan.path("cycleDays"), anchoring);

        JsonNode nodes = plan.path("blocks");

        if (!nodes.isArray() || nodes.isEmpty()) {
            throw ApiErrors.badRequest(
                    "План таймлайна (" + PLAN_FIELD + ") без блоков: "
                            + "добавьте хотя бы один блок или удалите план");
        }

        int dayLimit = calendar(anchoring) ? MAX_CALENDAR_DAY : cycleDays;
        Set<String> questionKeys = questionKeysOf(survey);
        List<DayRange> ranges = new ArrayList<>();
        List<Validated> valid = new ArrayList<>();

        int index = 0;

        for (JsonNode node : nodes) {

            index++;

            if (node == null || !node.isObject()) {
                throw invalidBlock(index, "ожидался JSON-объект");
            }

            int fromDay = requireDay(node.path("fromDay"), "fromDay", index, dayLimit, anchoring);
            int toDay = requireDay(node.path("toDay"), "toDay", index, dayLimit, anchoring);

            if (fromDay > toDay) {
                throw invalidBlock(
                        index, "fromDay = " + fromDay + " больше toDay = " + toDay);
            }

            String kind = requireKind(text(node.path("kind")), index);

            requireInclude(text(node.path("include")), index);

            requireThreshold(node.path("threshold"), index);

            JsonNode thresholds = node.path("questionThresholds");

            if (!thresholds.isMissingNode() && !thresholds.isNull()) {

                if (!thresholds.isObject()) {
                    throw invalidBlock(index, "questionThresholds должен быть объектом");
                }

                var fields = thresholds.fields();

                while (fields.hasNext()) {

                    var entry = fields.next();
                    String key = entry.getKey() == null ? "" : entry.getKey().trim();

                    if (!questionKeys.contains(key)) {
                        throw invalidBlock(index,
                                "questionThresholds ссылается на вопрос " + describe(key)
                                        + ", которого нет в определении");
                    }

                    requireThreshold(entry.getValue(), index);
                }
            }

            JsonNode ids = node.path("questionIds");

            if (!ids.isMissingNode() && !ids.isNull()) {

                if (!ids.isArray()) {
                    throw invalidBlock(index, "questionIds должен быть массивом");
                }

                for (JsonNode id : ids) {

                    String key = questionIdText(id);

                    if (key == null || !questionKeys.contains(key)) {
                        throw invalidBlock(index,
                                "questionIds ссылается на вопрос " + describe(key == null
                                        ? id.asText("")
                                        : key)
                                        + ", которого нет в определении");
                    }
                }
            }

            String id = text(node.path("id"));
            String sourceTestId = readSourceTestId(node.path("sourceTestId"), index);

            /*
             * Пауза ничего не спрашивает: пороги и список вопросов у неё
             * бессмысленны, но и не ошибка — они просто не используются.
             * Отклонять такой блок значило бы ломать переключение вида
             * блока в конструкторе, не потеряв ни одного дня плана.
             */
            ranges.add(new DayRange(fromDay, toDay, index));
            valid.add(new Validated(index, id, kind, fromDay, toDay, sourceTestId));
        }

        checkNoOverlaps(ranges, anchoring, dayLimit);
        checkTestBlocks(valid);

        /* Тест-блок может быть только источником: свой sourceTestId — ошибка. */
        for (Validated block : valid) {

            if (block.test() && block.sourceTestId() != null) {
                throw invalidBlock(block.index(),
                        "тестовый блок (kind = " + KIND_TEST + ") не может ссылаться "
                                + "на другое тестирование (sourceTestId = "
                                + block.sourceTestId() + ")");
            }
        }

        checkSources(valid);
    }

    /**
     * Тестовый блок обязан быть однодневным и иметь {@code id}: ссылаться на
     * блок без id невозможно, а «тест на неделю» — это не тест, а период.
     */
    private static void checkTestBlocks(List<Validated> blocks) {

        for (Validated block : blocks) {

            if (!block.test()) {
                continue;
            }

            if (block.fromDay() != block.toDay()) {
                throw invalidBlock(block.index(),
                        "тестовый блок (kind = " + KIND_TEST + ") должен занимать ровно "
                                + "один день: fromDay = " + block.fromDay()
                                + ", toDay = " + block.toDay());
            }

            if (block.id() == null) {
                throw invalidBlock(block.index(),
                        "тестовый блок (kind = " + KIND_TEST + ") должен задавать id: "
                                + "на него ссылается sourceTestId блока периода");
            }
        }
    }

    /**
     * Ссылки {@code sourceTestId}: блок существует, это тестирование, оно не
     * само это поле и заканчивается строго раньше начала периода.
     */
    private static void checkSources(List<Validated> blocks) {

        Map<String, List<Validated>> byId = new LinkedHashMap<>();

        for (Validated block : blocks) {
            if (block.id() != null) {
                byId.computeIfAbsent(block.id(), key -> new ArrayList<>()).add(block);
            }
        }

        for (Validated block : blocks) {

            String sourceTestId = block.sourceTestId();

            if (sourceTestId == null) {
                continue;
            }

            if (sourceTestId.equals(block.id())) {
                throw invalidBlock(block.index(),
                        "sourceTestId = " + sourceTestId
                                + " ссылается на сам этот блок: тестирование должно быть "
                                + "отдельным блоком строго раньше периода");
            }

            List<Validated> matches = byId.get(sourceTestId);

            if (matches == null || matches.isEmpty()) {
                throw invalidBlock(block.index(),
                        "sourceTestId = " + sourceTestId + " ссылается на блок, которого "
                                + "нет в плане: добавьте блок с id = " + sourceTestId
                                + " или исправьте ссылку");
            }

            if (matches.size() > 1) {
                throw invalidBlock(block.index(),
                        "sourceTestId = " + sourceTestId + " совпадает с несколькими "
                                + "блоками плана (№" + matches.get(0).index() + " и №"
                                + matches.get(1).index() + "): id блока должен быть уникален");
            }

            Validated source = matches.get(0);

            if (!source.test()) {
                throw invalidBlock(block.index(),
                        "sourceTestId = " + sourceTestId + " ссылается на блок №"
                                + source.index() + " с kind = " + source.kind()
                                + ": источником ответов может быть только тестирование "
                                + "(kind = " + KIND_TEST + ")");
            }

            if (source.toDay() >= block.fromDay()) {
                throw invalidBlock(block.index(),
                        "sourceTestId = " + sourceTestId + " ссылается на тестирование дня "
                                + source.fromDay() + ", а блок периода начинается днём "
                                + block.fromDay() + ": тестирование должно заканчиваться "
                                + "строго раньше периода — иначе ответов теста на момент "
                                + "создания прохождения ещё нет");
            }
        }
    }

    /**
     * {@code sourceTestId} плана: непустая строка (число и uuid тоже
     * принимаются как текст), {@code null} — поля нет. Объект, массив или
     * логическое значение — {@code 400}: это не id блока, и молча читать его
     * как «ссылки нет» значит скрыть опечатку в уже согласованном плане.
     */
    private static String readSourceTestId(JsonNode node, int index) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }

        if (node.isObject() || node.isArray() || node.isBoolean()) {
            throw invalidBlock(index,
                    "sourceTestId — ожидался id блока-тестирования строкой");
        }

        String value = node.asText("").trim();

        return value.isEmpty() ? null : value;
    }

    /** Пересечение блоков: после сортировки по началу достаточно соседей. */
    private static void checkNoOverlaps(List<DayRange> ranges, String anchoring, int dayLimit) {

        List<DayRange> sorted = new ArrayList<>(ranges);
        sorted.sort(Comparator.comparingInt(DayRange::fromDay));

        for (int index = 1; index < sorted.size(); index++) {

            DayRange previous = sorted.get(index - 1);
            DayRange current = sorted.get(index);

            if (current.fromDay() <= previous.toDay()) {
                throw ApiErrors.badRequest(
                        "Блоки плана таймлайна пересекаются: блок №" + previous.index()
                                + " (" + rangeText(previous, anchoring, dayLimit) + ") и блок №"
                                + current.index() + " (" + rangeText(current, anchoring, dayLimit)
                                + "). Дни в плане не должны повторяться");
            }
        }
    }

    private static String rangeText(DayRange range, String anchoring, int dayLimit) {
        return "дни " + range.fromDay() + "–" + range.toDay()
                + (calendar(anchoring) ? " месяца" : " (из " + dayLimit + ")");
    }

    /** Ключи вопросов определения: {@code id} вопроса и его порядковый номер. */
    private static Set<String> questionKeysOf(JsonNode survey) {

        Set<String> keys = new LinkedHashSet<>();
        JsonNode questions = survey.path("questions");

        if (!questions.isArray()) {
            return keys;
        }

        int order = 0;

        for (JsonNode question : questions) {
            order++;
            keys.addAll(questionKeys(question, order));
        }

        return keys;
    }

    /**
     * Ключи, по которым вопрос узнаётся в плане: значение
     * {@code questions[].id} (как текст) и порядковый номер в определении.
     * Порядковый номер нужен для вопросов без {@code id}: проекция всё равно
     * присваивает им код {@code Q<order>}, и план должен уметь на них
     * ссылаться.
     *
     * @param question    узел {@code definition.questions[i]} или {@code null}
     * @param orderNumber порядок вопроса, начиная с 1
     */
    public static Set<String> questionKeys(JsonNode question, int orderNumber) {

        Set<String> keys = new LinkedHashSet<>();

        if (question != null && question.isObject()) {
            String id = text(question.path("id"));
            if (id != null) {
                keys.add(id);
            }
        }

        keys.add(String.valueOf(orderNumber));

        return keys;
    }

    /** Основной ключ вопроса: {@code id} из определения, иначе порядковый номер. */
    public static String questionId(JsonNode question, int orderNumber) {

        if (question != null && question.isObject()) {
            String id = text(question.path("id"));
            if (id != null) {
                return id;
            }
        }

        return String.valueOf(orderNumber);
    }

    // ── Разбор значений ─────────────────────────────────────────────

    private static boolean calendar(String anchoring) {
        return ANCHORING_CALENDAR.equals(anchoring);
    }

    /**
     * Значение {@code include} по умолчанию: {@code all} у полного блока и у
     * тестирования (его ответы — источник для периодов, обрезать их без
     * явной просьбы врача нельзя), {@code below} — у остальных видов.
     */
    private static String defaultInclude(String kind) {
        return KIND_FULL.equals(kind) || KIND_TEST.equals(kind) ? INCLUDE_ALL : INCLUDE_BELOW;
    }

    /** {@code kind} из текста или {@code null}, если значение неизвестно. */
    private static String kindOf(String text) {

        String value = text == null ? "" : text.toLowerCase(Locale.ROOT);

        return switch (value) {
            case KIND_FULL, KIND_BELOW, KIND_REVIEW, KIND_PAUSE, KIND_TEST -> value;
            default -> null;
        };
    }

    /** {@code include} из текста или {@code null}, если значение неизвестно. */
    private static String includeOf(String text) {

        String value = text == null ? "" : text.toLowerCase(Locale.ROOT);

        return switch (value) {
            case INCLUDE_ALL, INCLUDE_BELOW, INCLUDE_SELECTED -> value;
            default -> null;
        };
    }

    /** Режим порога из текста или {@code null}. */
    private static String thresholdModeOf(String text) {

        String value = text == null ? "" : text.toLowerCase(Locale.ROOT);

        return switch (value) {
            case THRESHOLD_MODE_PERCENT, THRESHOLD_MODE_ABSOLUTE -> value;
            default -> null;
        };
    }

    /** Порог из узла; {@code null} — поля нет или оно битое (при чтении). */
    private static Threshold thresholdOf(JsonNode node) {

        if (node == null || !node.isObject()) {
            return null;
        }

        Integer value = intOrNull(node.path("value"));

        if (value == null) {
            return null;
        }

        String mode = thresholdModeOf(text(node.path("mode")));

        if (mode == null) {
            mode = THRESHOLD_MODE_PERCENT;
        }

        if (value < minThreshold(mode) || value > maxThreshold(mode)) {
            return null;
        }

        return new Threshold(mode, value, text(node.path("direction")));
    }

    private static int minThreshold(String mode) {
        return THRESHOLD_MODE_ABSOLUTE.equals(mode)
                ? MIN_THRESHOLD_ABSOLUTE
                : MIN_THRESHOLD_PERCENT;
    }

    private static int maxThreshold(String mode) {
        return THRESHOLD_MODE_ABSOLUTE.equals(mode)
                ? MAX_THRESHOLD_ABSOLUTE
                : MAX_THRESHOLD_PERCENT;
    }

    /** Строгий порог при сохранении: {@code 400} на битое значение. */
    private static void requireThreshold(JsonNode node, int index) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return;
        }

        if (!node.isObject()) {
            throw invalidBlock(index, "threshold должен быть объектом "
                    + "{\"mode\":\"percent|absolute\",\"value\":N}");
        }

        String mode = thresholdModeOf(text(node.path("mode")));

        if (mode == null) {
            throw invalidBlock(index, "неизвестный threshold.mode: "
                    + describe(text(node.path("mode")))
                    + ". Допустимо: " + THRESHOLD_MODE_PERCENT
                    + ", " + THRESHOLD_MODE_ABSOLUTE);
        }

        Integer value = intOrNull(node.path("value"));

        if (value == null) {
            throw invalidBlock(index, "threshold.value — ожидалось целое число");
        }

        int min = minThreshold(mode);
        int max = maxThreshold(mode);

        if (value < min || value > max) {
            throw invalidBlock(index, "threshold.value = " + value
                    + " вне диапазона " + min + ".." + max
                    + " для режима " + mode);
        }

        requireDirection(node.path("direction"), index);
    }

    /**
     * Направление порога при сохранении: {@code less|greater} (регистр не
     * значим). Поля нет (или оно пустое) — допустимо: это прежнее поведение
     * «строго ниже порога», старые клиенты его не присылают. Неизвестное
     * значение — {@code 400}: молча читать «опечатку в направлении» как
     * {@code less} значило бы показать врачу в блоке «выше порога» совсем не
     * те вопросы, которые он имел в виду.
     */
    private static void requireDirection(JsonNode node, int index) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return;
        }

        if (node.isObject() || node.isArray() || node.isBoolean()) {
            throw invalidBlock(index, "threshold.direction — ожидалось \""
                    + THRESHOLD_DIRECTION_LESS + "\" или \"" + THRESHOLD_DIRECTION_GREATER + "\"");
        }

        String value = node.asText("").trim();

        if (value.isEmpty()) {
            return;
        }

        String normalized = value.toLowerCase(Locale.ROOT);

        if (!THRESHOLD_DIRECTION_LESS.equals(normalized)
                && !THRESHOLD_DIRECTION_GREATER.equals(normalized)) {
            throw invalidBlock(index, "неизвестный threshold.direction: " + describe(value)
                    + ". Допустимо: " + THRESHOLD_DIRECTION_LESS
                    + ", " + THRESHOLD_DIRECTION_GREATER);
        }
    }

    private static String requireAnchoring(String anchoring) {

        if (anchoring == null) {
            return ANCHORING_CYCLE;
        }

        String value = anchoring.toLowerCase(Locale.ROOT);

        if (!ANCHORING_CYCLE.equals(value) && !ANCHORING_CALENDAR.equals(value)) {
            throw ApiErrors.badRequest(
                    "Неизвестный режим привязки плана таймлайна (" + PLAN_FIELD
                            + ".anchoring): " + anchoring
                            + ". Допустимо: " + ANCHORING_CYCLE + ", " + ANCHORING_CALENDAR);
        }

        return value;
    }

    private static int requireCycleDays(JsonNode node, String anchoring) {

        Integer value = intOrNull(node);

        if (value == null) {

            if (calendar(anchoring)) {
                return DEFAULT_CYCLE_DAYS;
            }

            throw ApiErrors.badRequest(
                    "План таймлайна (" + PLAN_FIELD + ") не задаёт cycleDays: "
                            + "для привязки " + ANCHORING_CYCLE
                            + " нужно целое число от " + MIN_CYCLE_DAYS
                            + " до " + MAX_CYCLE_DAYS);
        }

        if (value < MIN_CYCLE_DAYS || value > MAX_CYCLE_DAYS) {
            throw ApiErrors.badRequest(
                    "Некорректный период плана таймлайна (" + PLAN_FIELD + ".cycleDays): "
                            + value + ". Допустимо от " + MIN_CYCLE_DAYS
                            + " до " + MAX_CYCLE_DAYS + " дней");
        }

        return value;
    }

    private static int requireDay(
            JsonNode node, String field, int index, int limit, String anchoring
    ) {

        Integer value = intOrNull(node);

        if (value == null) {
            throw invalidBlock(index, field + " — ожидалось целое число");
        }

        if (value < MIN_DAY || value > limit) {
            throw invalidBlock(index, field + " = " + value + " вне диапазона "
                    + MIN_DAY + ".." + limit
                    + (calendar(anchoring)
                    ? " (дни месяца)"
                    : " (дни цикла из " + limit + ")"));
        }

        return value;
    }

    private static String requireKind(String kind, int index) {

        if (kind == null || kind.isBlank()) {
            return KIND_FULL;
        }

        String value = kindOf(kind);

        if (value == null) {
            throw invalidBlock(index, "неизвестный kind: " + describe(kind)
                    + ". Допустимо: " + KIND_FULL + ", " + KIND_BELOW
                    + ", " + KIND_REVIEW + ", " + KIND_PAUSE + ", " + KIND_TEST);
        }

        return value;
    }

    private static String requireInclude(String include, int index) {

        if (include == null || include.isBlank()) {
            return INCLUDE_ALL;
        }

        String value = includeOf(include);

        if (value == null) {
            throw invalidBlock(index, "неизвестный include: " + describe(include)
                    + ". Допустимо: " + INCLUDE_ALL + ", " + INCLUDE_BELOW
                    + ", " + INCLUDE_SELECTED);
        }

        return value;
    }

    private static ApiException invalidBlock(int index, String reason) {
        return ApiErrors.badRequest(
                "Некорректный блок №" + index + " плана таймлайна (" + PLAN_FIELD + "): "
                        + reason);
    }

    private static String describe(String value) {
        return value == null || value.isBlank() ? "(пусто)" : value;
    }

    /** Число из узла: целое число, строка с числом или {@code null}. */
    private static Integer intOrNull(JsonNode node) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }

        if (node.isBoolean() || node.isObject() || node.isArray()) {
            return null;
        }

        if (node.isIntegralNumber()) {
            return node.canConvertToInt() ? node.asInt() : null;
        }

        if (node.isNumber()) {
            double value = node.asDouble();
            return Double.isFinite(value) && value == Math.rint(value)
                    && value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE
                    ? (int) value
                    : null;
        }

        String text = node.asText("").trim();

        if (text.isEmpty()) {
            return null;
        }

        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int intOr(JsonNode node, int fallback) {

        Integer value = intOrNull(node);
        return value == null ? fallback : value;
    }

    /** Текст поля с обрезкой пробелов; {@code null} — поля нет или оно пустое. */
    private static String text(JsonNode node) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }

        String value = node.asText("").trim();
        return value.isEmpty() ? null : value;
    }

    /** id вопроса из значения {@code questionIds}: число или непустая строка. */
    private static String questionIdText(JsonNode node) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }

        if (node.isBoolean() || node.isObject() || node.isArray()) {
            return null;
        }

        String value = node.asText("").trim();
        return value.isEmpty() ? null : value;
    }

    // ── Модель блока и порога ───────────────────────────────────────

    /**
     * Блок плана: дни {@code fromDay..toDay} (включительно), вид, пороги и
     * список вопросов.
     *
     * @param id                 идентификатор блока в плане: сервер в отборе его
     *                           не использует, но на него ссылается
     *                           {@code sourceTestId} другого блока (v257),
     *                           поэтому у тест-блока он обязателен;
     * @param fromDay            первый день блока (1..cycleDays или 1..31);
     * @param toDay              последний день блока (включительно);
     * @param kind               {@code full|below|review|pause|test};
     * @param uniformThreshold   {@code true} — все вопросы блока судятся по
     *                           общему порогу {@link #threshold()}, а пороги
     *                           самих вопросов из определения не читаются;
     * @param threshold          общий порог блока (режим, значение и
     *                           направление сравнения — {@link Threshold})
     *                           или {@code null};
     * @param questionThresholds пороги отдельных вопросов блока: ключ — id
     *                           вопроса в определении (или его порядковый
     *                           номер), значение — порог со своим
     *                           направлением сравнения;
     * @param include            {@code all|below|selected};
     * @param questionIds        вопросы для {@code include = selected} (порядок
     *                           результата всегда по определению);
     * @param affectsNext        в MVP на отбор не влияет (см. javadoc класса);
     * @param patientTitle       подпись блока для пациента или {@code null};
     * @param sourceTestId       id блока {@code kind = test}, по ответам
     *                           которого блок периода собирает вопросы
     *                           (v257), или {@code null}.
     */
    public record Block(
            String id,
            int fromDay,
            int toDay,
            String kind,
            boolean uniformThreshold,
            Threshold threshold,
            Map<String, Threshold> questionThresholds,
            String include,
            List<String> questionIds,
            boolean affectsNext,
            String patientTitle,
            String sourceTestId
    ) {

        public Block {
            questionThresholds =
                    questionThresholds == null ? Map.of() : Map.copyOf(questionThresholds);
            questionIds = questionIds == null ? List.of() : List.copyOf(questionIds);
            sourceTestId = sourceTestId == null || sourceTestId.isBlank()
                    ? null
                    : sourceTestId.trim();
        }

        /** День без прохождения. */
        public boolean pause() {
            return KIND_PAUSE.equals(kind);
        }

        /** Полный блок: все вопросы версии, тип прохождения {@code full}. */
        public boolean full() {
            return KIND_FULL.equals(kind);
        }

        /** Однодневное тестирование (v257): источник ответов для периодов. */
        public boolean test() {
            return KIND_TEST.equals(kind);
        }

        /** Вопросы набора берутся из ответов тест-блока ({@link #sourceTestId()}). */
        public boolean usesTestAnswers() {
            return sourceTestId != null;
        }

        /** Копия блока с другой ссылкой на тестирование (терпимое чтение). */
        public Block withSourceTestId(String value) {

            if (Objects.equals(sourceTestId, value)) {
                return this;
            }

            return new Block(id, fromDay, toDay, kind, uniformThreshold, threshold,
                    questionThresholds, include, questionIds, affectsNext, patientTitle, value);
        }

        /** Блок показывает все вопросы ({@code kind = full} или {@code include = all}). */
        public boolean selectsAll() {
            return full() || INCLUDE_ALL.equals(include);
        }

        /** Блок показывает только перечисленные вопросы. */
        public boolean selectsSelected() {
            return INCLUDE_SELECTED.equals(include);
        }

        /** Тип прохождения блока: {@code full}, {@code focused} или {@code review}. */
        public String repeatType() {
            return SurveyRepeatSelector.repeatTypeOf(kind);
        }

        /** Пара блоков не должна пересекаться; для тестов и диагностики. */
        public boolean intersects(Block other) {

            if (other == null) {
                return false;
            }

            return fromDay <= other.toDay && other.fromDay <= toDay;
        }
    }

    /**
     * Порог вопроса блока: режим, целое значение и направление сравнения.
     *
     * <p>{@code mode} — {@code percent} (доля максимума вопроса: сравнение
     * идёт с {@code value / 100.0}) или {@code absolute} (балл в единицах
     * шкалы: сравнение с {@code value}).
     *
     * <p>{@code direction} — {@code less} (значение по умолчанию) или
     * {@code greater}. {@code less}: вопрос попадает в блок
     * {@code include = below}, если балл <b>строго ниже</b> порога
     * ({@code fraction < value / 100.0} или {@code value < порог}) — то же,
     * что legacy-правило шаблона {@code repeat_low_score_percent}.
     * {@code greater}: балл <b>строго выше</b> порога
     * ({@code fraction > value / 100.0} или {@code value > порог}) — для
     * блоков «вопросы выше нормы». Оба сравнения строгие: ровно порог не
     * попадает ни туда, ни туда.
     *
     * <p>Неизвестное или отсутствующее направление читается как {@code less}:
     * планы, сохранённые до появления поля, продолжают работать по-прежнему
     * (см. {@link #of}); при сохранении неизвестное значение — {@code 400}
     * (см. {@link #validate}).
     */
    public record Threshold(String mode, int value, String direction) {

        public Threshold {
            mode = THRESHOLD_MODE_ABSOLUTE.equals(mode)
                    ? THRESHOLD_MODE_ABSOLUTE
                    : THRESHOLD_MODE_PERCENT;
            direction = THRESHOLD_DIRECTION_GREATER.equalsIgnoreCase(
                    direction == null ? "" : direction.trim())
                    ? THRESHOLD_DIRECTION_GREATER
                    : THRESHOLD_DIRECTION_LESS;
        }

        /** Порог в процентах от максимума вопроса; сравнение — строго ниже. */
        public static Threshold percentOf(int value) {
            return new Threshold(THRESHOLD_MODE_PERCENT, value, THRESHOLD_DIRECTION_LESS);
        }

        /** Порог в абсолютных единицах шкалы вопроса; сравнение — строго ниже. */
        public static Threshold absoluteOf(int value) {
            return new Threshold(THRESHOLD_MODE_ABSOLUTE, value, THRESHOLD_DIRECTION_LESS);
        }

        /** {@code true} — порог в абсолютных единицах, а не в процентах. */
        public boolean absolute() {
            return THRESHOLD_MODE_ABSOLUTE.equals(mode);
        }

        /** {@code true} — порог в процентах от максимума вопроса. */
        public boolean percent() {
            return !absolute();
        }

        /** {@code true} — в набор попадают вопросы <b>выше</b> порога. */
        public boolean greater() {
            return THRESHOLD_DIRECTION_GREATER.equals(direction);
        }

        /** {@code true} — в набор попадают вопросы <b>ниже</b> порога. */
        public boolean less() {
            return !greater();
        }

        /**
         * Попадает ли балл вопроса под этот порог с учётом направления.
         *
         * <p>Сравнение строгое в обе стороны: {@code less} —
         * {@code value < порог} / {@code fraction < value / 100.0},
         * {@code greater} — {@code value > порог} /
         * {@code fraction > value / 100.0}. Проценты сравниваются по долям,
         * а не по процентам: {@code 0.7 * 100} в double даёт 69,999…, и
         * «строго выше 70 %» ложно бы не выполнялось на ровных 70 %.
         *
         * @param value    балл вопроса без деления на максимум;
         * @param fraction доля максимума вопроса, 0..1
         */
        public boolean matches(double value, double fraction) {

            if (absolute()) {
                return greater() ? value > this.value : value < this.value;
            }

            double limit = this.value / 100.0;

            return greater() ? fraction > limit : fraction < limit;
        }
    }

    /** Диапазон дней блока для проверки пересечений. */
    private record DayRange(int fromDay, int toDay, int index) {
    }

    /**
     * Разобранный блок на время проверки payload: то, что нужно для
     * проверки ссылок {@code sourceTestId} между блоками (номер в плане — для
     * текста ошибки).
     */
    private record Validated(
            int index,
            String id,
            String kind,
            int fromDay,
            int toDay,
            String sourceTestId
    ) {

        boolean test() {
            return KIND_TEST.equals(kind);
        }
    }
}
