package org.backend.service;

import org.backend.repository.SurveyAnalyticsRepository.PatientBirthdayRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientDiseaseRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientProfileRow;
import org.backend.security.CryptoService;

import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Агрегаты о пациентах для ИИ-разбора опроса: возрастные группы, частоты
 * хронических заболеваний и заполненность профиля.
 *
 * <h2>Только агрегаты</h2>
 *
 * На вход приходят строки «пациент + дата рождения», «пациент + профиль» и
 * «пациент + заболевание»; наружу уходят <b>счётчики по группам и ярлыкам</b>.
 * Ни имён, ни дат рождения, ни идентификаторов пациентов в {@link Aggregates}
 * нет — это то, что уходит в промпт модели (и то, что видно в логе при
 * отладке). Именно поэтому класс принимает уже выбранные из БД строки: SQL
 * отдаёт значение, а решение «что это не ПДн» принимается здесь, в одном
 * месте.
 *
 * <h2>Возраст берётся из двух мест</h2>
 *
 * {@code users.users.birthday} есть не у всех, а {@code users.patient_profiles.age}
 * заполняется пациентом вручную и <b>зашифрован</b> ({@code CryptoService},
 * AES-GCM). Поэтому возраст считается так:
 *
 * <ol>
 *   <li>есть дата рождения — по ней ({@link Period}, полных лет): это точное
 *       значение и оно важнее ручного поля;</li>
 *   <li>даты рождения нет — расшифрованный {@code age}: из строки берётся
 *       первое число лет («45», «45 лет», «45 г.» — одно и то же);</li>
 *   <li>нет ни того, ни другого (или шифротекст не читается после ротации
 *       ключа) — группа {@link #UNKNOWN_AGE}.</li>
 * </ol>
 *
 * Расшифровка — тем же хелпером, что и у ответов опроса и заболеваний
 * ({@link SurveyAnswerValues#plainText}): своего формата шифротекста здесь не
 * появляется. Нечитаемое значение считается отсутствующим, класс не падает.
 *
 * <h2>Заболевания шифруются</h2>
 *
 * {@code users.patient_diseases.disease} пишется через
 * {@link CryptoService}; разбор строки — {@link SurveyAnswerValues#plainText}.
 * Нечитаемое значение (нет ключа после ротации) пропускается: считать
 * шифротекст за ярлык болезни бессмысленно.
 *
 * <h2>Заполненность профиля — без содержимого</h2>
 *
 * Кроме возраста профиль хранит {@code place_of_inhabit}, {@code allergies} и
 * {@code health_notes} (всё зашифровано и всё — свободный текст). В промпт
 * уходят <b>только счётчики заполненности</b>: содержимое заметок и аллергий
 * пациент мог написать что угодно, включая имя и телефон, а город при малой
 * выборке легко опознаёт человека. Модели достаточно знать, сколько профилей
 * заполнено и насколько, чтобы оценить достоверность связей с возрастом.
 *
 * <h2>Пола в схеме нет</h2>
 *
 * Требование «возрастные группы, пол, заболевания» выполняется настолько,
 * насколько данные есть в БД: пол пациентом не собирается (ни
 * {@code users.users}, ни {@code users.patient_profiles} такого поля не
 * имеют), поэтому агрегат по полу не строится, а промпт прямо запрещает
 * модели рассуждать о поле и придумывать его. Выдуманный агрегат был бы
 * хуже отсутствующего.
 *
 * <p>Класс без Spring и без состояния — покрыт unit-тестами.
 */
public final class PatientAggregator {

    /** Сколько ярлыков заболеваний попадает в промпт: остальное — «ещё N». */
    public static final int MAX_DISEASES = 10;

    /** Предел длины ярлыка заболевания: свободный текст не должен дуть промпт. */
    public static final int MAX_DISEASE_LABEL_LENGTH = 60;

    /**
     * Возрастные группы: границы в годах включительно.
     *
     * Разбивка из задания: до 18, 18–24, 25–34, 35–44, 45–54, 55–64, 65+.
     * Подписи не переводятся: модель получает русские подписи как есть.
     */
    private static final int[] AGE_UPPER_BOUNDS = {17, 24, 34, 44, 54, 64};

    private static final String[] AGE_LABELS = {
            "до 18", "18–24", "25–34", "35–44", "45–54", "55–64", "65 и старше"
    };

    /** Группа для пациентов без возраста (нет даты рождения и читаемого поля age). */
    public static final String UNKNOWN_AGE = "неизвестен";

    /**
     * Верхняя граница правдоподобного возраста.
     *
     * {@code patient_profiles.age} — свободный текст, пациент мог ввести «150»
     * или год рождения. Значение вне диапазона считается отсутствующим:
     * группа «65+» от такого числа не изменится, а мусор в промпте виден.
     */
    public static final int MAX_AGE_YEARS = 120;

    /** Первое число в поле возраста: «45», «45 лет», «45 г.» → 45. */
    private static final Pattern AGE_NUMBER = Pattern.compile("\\d{1,3}");

    private PatientAggregator() {
    }

    /**
     * Агрегаты по спискам пациентов.
     *
     * @param birthdays уникальные пары «пациент + дата рождения»;
     * @param profiles  строки {@code users.patient_profiles} (значения как в БД);
     * @param diseases  пары «пациент + заболевание» (значение как в БД);
     * @param today     сегодня в зоне расписания — от него считается возраст;
     * @param crypto    ключ приложения; {@code null} — значения не
     *                  расшифровываются (считаются открытыми)
     */
    public static Aggregates aggregate(
            List<PatientBirthdayRow> birthdays,
            List<PatientProfileRow> profiles,
            List<PatientDiseaseRow> diseases,
            LocalDate today,
            CryptoService crypto
    ) {

        List<PatientBirthdayRow> birthdayRows = birthdays == null ? List.of() : birthdays;
        List<PatientProfileRow> profileRows = profiles == null ? List.of() : profiles;
        List<PatientDiseaseRow> diseaseRows = diseases == null ? List.of() : diseases;

        Map<UUID, String> ageGroups = ageGroupByPatient(birthdayRows, profileRows, today, crypto);
        Map<String, Integer> ageCounts = new LinkedHashMap<>();

        for (String group : ageGroups.values()) {
            ageCounts.merge(group, 1, Integer::sum);
        }

        List<DiseaseCount> diseaseCounts = diseaseCounts(diseaseRows, crypto);

        int patients = distinctPatients(birthdayRows, profileRows, diseaseRows);
        int unknownAge = ageCounts.getOrDefault(UNKNOWN_AGE, 0);

        List<AgeGroup> groups = new ArrayList<>();

        for (String label : AGE_LABELS) {

            int count = ageCounts.getOrDefault(label, 0);

            if (count > 0) {
                groups.add(new AgeGroup(label, count));
            }
        }

        if (unknownAge > 0) {
            groups.add(new AgeGroup(UNKNOWN_AGE, unknownAge));
        }

        int diseaseVariants = distinctVariants(diseaseRows, crypto);
        int diseaseMentions = diseaseCountsTotal(diseaseRows, crypto);

        return new Aggregates(
                patients,
                unknownAge,
                groups,
                diseaseCounts,
                diseaseVariants,
                diseaseMentions,
                profileFill(profileRows, crypto)
        );
    }

    /**
     * Возраст → группа.
     *
     * @param birthday дата рождения; {@code null}/будущая дата — «неизвестен»
     */
    static String ageGroup(LocalDate birthday, LocalDate today) {

        if (birthday == null || today == null || birthday.isAfter(today)) {
            return UNKNOWN_AGE;
        }

        return ageGroupForYears(Period.between(birthday, today).getYears());
    }

    /**
     * Возраст в годах → группа.
     *
     * Границы включительно: 17 → «до 18», 18 → «18–24», 24 → «18–24»,
     * 25 → «25–34», 64 → «55–64», 65 → «65 и старше». Возраст вне
     * 0…{@value #MAX_AGE_YEARS} — «неизвестен».
     */
    public static String ageGroupForYears(int years) {

        if (years < 0 || years > MAX_AGE_YEARS) {
            return UNKNOWN_AGE;
        }

        for (int index = 0; index < AGE_UPPER_BOUNDS.length; index++) {
            if (years <= AGE_UPPER_BOUNDS[index]) {
                return AGE_LABELS[index];
            }
        }

        return AGE_LABELS[AGE_LABELS.length - 1];
    }

    /**
     * Подписи возрастных групп в порядке возрастания.
     *
     * Порядок нужен там, где группы печатаются списком
     * ({@link SurveyFacts}): без общего источника подписи в промпте и в
     * тестах разошлись бы при первой же правке разбивки.
     */
    public static List<String> ageGroupLabels() {
        return List.of(AGE_LABELS);
    }

    /**
     * Возраст в годах из {@code users.patient_profiles.age}.
     *
     * Поле свободное и зашифрованное: берётся первое число, правдоподобное
     * число лет возвращается, всё остальное (пусто, не число, шифротекст без
     * ключа, «150») — {@code null}, то есть «возраст не указан».
     */
    static Integer ageYears(String storedAge, CryptoService crypto) {

        String plain = SurveyAnswerValues.plainText(storedAge, crypto);

        if (plain == null || plain.isBlank()) {
            return null;
        }

        Matcher matcher = AGE_NUMBER.matcher(plain);

        if (!matcher.find()) {
            return null;
        }

        int years = Integer.parseInt(matcher.group());

        return years <= MAX_AGE_YEARS ? years : null;
    }

    /**
     * Возрастная группа каждого пациента.
     *
     * Дата рождения приоритетнее ручного поля {@code age}. Пациенты без даты
     * рождения получают группу из профиля; если и там пусто — «неизвестен».
     *
     * <p>Карта нужна перекрёстным таблицам «возрастная группа → средний
     * ответ» ({@link SurveyFacts}): идентификаторы пациентов остаются внутри
     * сервиса, в промпт уходят только подписи групп и средние.
     */
    public static Map<UUID, String> ageGroupByPatient(
            List<PatientBirthdayRow> birthdays,
            List<PatientProfileRow> profiles,
            LocalDate today,
            CryptoService crypto
    ) {

        Map<UUID, String> groups = new LinkedHashMap<>();

        for (PatientBirthdayRow row : birthdays == null ? List.<PatientBirthdayRow>of() : birthdays) {

            if (row == null || row.patientId() == null) {
                continue;
            }

            groups.put(row.patientId(), ageGroup(row.birthday(), today));
        }

        for (PatientProfileRow row : profiles == null ? List.<PatientProfileRow>of() : profiles) {

            if (row == null || row.patientId() == null) {
                continue;
            }

            String known = groups.get(row.patientId());

            // Дата рождения уже дала группу — ручное поле её не перебивает.
            if (known != null && !UNKNOWN_AGE.equals(known)) {
                continue;
            }

            Integer years = ageYears(row.age(), crypto);

            if (years != null) {
                groups.put(row.patientId(), ageGroupForYears(years));
            } else if (known == null) {
                groups.put(row.patientId(), UNKNOWN_AGE);
            }
        }

        return groups;
    }

    /**
     * Заполненность профиля: сколько пациентов и какие поля указали.
     *
     * Содержимое {@code place_of_inhabit}, {@code allergies} и
     * {@code health_notes} не сохраняется — только факт «заполнено»:
     * свободный текст в промпт не уходит (см. javadoc класса).
     */
    private static ProfileFill profileFill(List<PatientProfileRow> rows, CryptoService crypto) {

        Map<UUID, Boolean> filled = new LinkedHashMap<>();
        Map<UUID, Boolean> age = new LinkedHashMap<>();
        Map<UUID, Boolean> place = new LinkedHashMap<>();
        Map<UUID, Boolean> allergies = new LinkedHashMap<>();
        Map<UUID, Boolean> notes = new LinkedHashMap<>();

        for (PatientProfileRow row : rows) {

            if (row == null || row.patientId() == null) {
                continue;
            }

            UUID patientId = row.patientId();

            boolean hasAge = ageYears(row.age(), crypto) != null;
            boolean hasPlace = notBlank(SurveyAnswerValues.plainText(row.placeOfInhabit(), crypto));
            boolean hasAllergies = notBlank(SurveyAnswerValues.plainText(row.allergies(), crypto));
            boolean hasNotes = notBlank(SurveyAnswerValues.plainText(row.healthNotes(), crypto));

            if (hasAge) {
                age.put(patientId, Boolean.TRUE);
            }
            if (hasPlace) {
                place.put(patientId, Boolean.TRUE);
            }
            if (hasAllergies) {
                allergies.put(patientId, Boolean.TRUE);
            }
            if (hasNotes) {
                notes.put(patientId, Boolean.TRUE);
            }

            if (hasAge || hasPlace || hasAllergies || hasNotes) {
                filled.put(patientId, Boolean.TRUE);
            }
        }

        return new ProfileFill(
                filled.size(), age.size(), place.size(), allergies.size(), notes.size());
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * Частоты заболеваний: сколько пациентов упомянуло ярлык.
     *
     * Пары «пациент + заболевание» уже уникальны (их схлопнул SQL), поэтому
     * счётчик — это число пациентов. Ярлыки нормализуются: регистр,
     * «ё», пробелы и длина. Сортировка — по частоте, затем по алфавиту,
     * чтобы промпт был детерминированным (иначе кэш и тесты «плавали» бы).
     */
    private static List<DiseaseCount> diseaseCounts(List<PatientDiseaseRow> rows, CryptoService crypto) {

        Map<String, Integer> counts = new LinkedHashMap<>();

        for (PatientDiseaseRow row : rows) {

            String label = diseaseLabel(row, crypto);

            if (label == null) {
                continue;
            }

            counts.merge(label, 1, Integer::sum);
        }

        List<DiseaseCount> result = new ArrayList<>(counts.size());

        counts.forEach((label, count) -> result.add(new DiseaseCount(label, count)));

        result.sort(Comparator
                .comparingInt(DiseaseCount::patients).reversed()
                .thenComparing(DiseaseCount::label));

        return result.size() <= MAX_DISEASES ? result : result.subList(0, MAX_DISEASES);
    }

    private static int distinctVariants(List<PatientDiseaseRow> rows, CryptoService crypto) {

        Map<String, Boolean> labels = new LinkedHashMap<>();

        for (PatientDiseaseRow row : rows) {

            String label = diseaseLabel(row, crypto);

            if (label != null) {
                labels.put(label, Boolean.TRUE);
            }
        }

        return labels.size();
    }

    /**
     * Сколько всего упоминаний болезней — сумма по нормализованным ярлыкам.
     *
     * Считается по тем же ярлыкам, что и {@link #diseaseCounts}: «Гипертония»
     * и «гипертония » — один ярлык и один пациент, а не два.
     */
    private static int diseaseCountsTotal(List<PatientDiseaseRow> rows, CryptoService crypto) {

        Map<String, Integer> counts = new LinkedHashMap<>();

        for (PatientDiseaseRow row : rows) {

            String label = diseaseLabel(row, crypto);

            if (label != null) {
                counts.merge(label, 1, Integer::sum);
            }
        }

        int total = 0;

        for (Integer count : counts.values()) {
            total += count;
        }

        return total;
    }

    /** Нормализованный ярлык заболевания; {@code null} — значения нет/не читается. */
    static String diseaseLabel(PatientDiseaseRow row, CryptoService crypto) {

        if (row == null) {
            return null;
        }

        String plain = SurveyAnswerValues.plainText(row.disease(), crypto);

        if (plain == null || plain.isBlank()) {
            return null;
        }

        String label = plain.trim()
                .toLowerCase(Locale.ROOT)
                .replace('ё', 'е')
                .replaceAll("\\s+", " ");

        return label.length() <= MAX_DISEASE_LABEL_LENGTH
                ? label
                : label.substring(0, MAX_DISEASE_LABEL_LENGTH);
    }

    /** Сколько разных пациентов во всех списках (объединение). */
    private static int distinctPatients(
            List<PatientBirthdayRow> birthdays,
            List<PatientProfileRow> profiles,
            List<PatientDiseaseRow> diseases
    ) {

        Map<UUID, Boolean> patients = new LinkedHashMap<>();

        for (PatientBirthdayRow row : birthdays) {
            if (row != null && row.patientId() != null) {
                patients.put(row.patientId(), Boolean.TRUE);
            }
        }

        for (PatientProfileRow row : profiles) {
            if (row != null && row.patientId() != null) {
                patients.put(row.patientId(), Boolean.TRUE);
            }
        }

        for (PatientDiseaseRow row : diseases) {
            if (row != null && row.patientId() != null) {
                patients.put(row.patientId(), Boolean.TRUE);
            }
        }

        return patients.size();
    }

    /**
     * Агрегаты, пригодные для промпта: только счётчики.
     *
     * @param patients         сколько разных пациентов участвовало;
     * @param unknownAge       сколько без возраста;
     * @param ageGroups        группы с ненулевым счётчиком (и «неизвестен»);
     * @param diseases         до {@link #MAX_DISEASES} ярлыков по частоте;
     * @param diseaseVariants  сколько разных ярлыков всего;
     * @param diseaseMentions  сколько всего упоминаний (сумма по ярлыкам);
     * @param profileFill      заполненность профиля (счётчики, без содержимого).
     */
    public record Aggregates(
            int patients,
            int unknownAge,
            List<AgeGroup> ageGroups,
            List<DiseaseCount> diseases,
            int diseaseVariants,
            int diseaseMentions,
            ProfileFill profileFill
    ) {

        /** Пустые агрегаты: пациентов нет (или данных о них нет). */
        public static Aggregates empty() {
            return new Aggregates(
                    0, 0, List.of(), List.of(), 0, 0, ProfileFill.empty());
        }

        /** true — данных настолько мало, что выводы делать нельзя. */
        public boolean isThin() {
            return patients < MIN_PATIENTS_FOR_CONCLUSIONS;
        }
    }

    /** Ниже этого числа пациентов промпт просит модель быть осторожнее с выводами. */
    public static final int MIN_PATIENTS_FOR_CONCLUSIONS = 5;

    /**
     * Возрастная группа и число пациентов в ней.
     *
     * @param label   подпись группы («18–24», «65 и старше», «неизвестен»);
     * @param patients сколько пациентов.
     */
    public record AgeGroup(String label, int patients) {
    }

    /**
     * Ярлык заболевания и число пациентов с ним.
     *
     * @param label    нормализованный ярлык;
     * @param patients сколько пациентов упомянули.
     */
    public record DiseaseCount(String label, int patients) {
    }

    /**
     * Заполненность профиля — только счётчики.
     *
     * @param filled    сколько пациентов заполнили хотя бы одно поле;
     * @param age       у скольких есть читаемый возраст;
     * @param place     у скольких заполнено место проживания (значение не
     *                  передаётся);
     * @param allergies у скольких заполнены аллергии (значение не передаётся);
     * @param notes     у скольких заполнены заметки о здоровье (значение не
     *                  передаётся).
     */
    public record ProfileFill(int filled, int age, int place, int allergies, int notes) {

        /** Профилей нет. */
        public static ProfileFill empty() {
            return new ProfileFill(0, 0, 0, 0, 0);
        }
    }
}
