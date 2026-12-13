package org.backend.service;

import org.backend.repository.SurveyAnalyticsRepository.PatientAnswerRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientBirthdayRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientDiseaseRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientInstanceRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientProfileRow;
import org.backend.repository.SurveyAnalyticsRepository.QuestionRow;
import org.backend.repository.SurveyUsageRepository.SurveyRow;
import org.backend.security.CryptoService;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Промпт ИИ-разбора одного пациента.
 *
 * <p>Проверяется главное требование задания: модель получает <b>одного</b>
 * пациента — заголовок «Пациент: возраст N, заболевания: …» без ФИО, его
 * динамику по дням, совпадения и заболевания, — а также требования к ответу
 * (3–5 наблюдений с числами, «не выдумывай», строгий JSON).
 */
class PatientAiPromptBuilderTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);

    private static final ZoneId ZONE = ZoneId.of("Europe/Moscow");

    private static final UUID TEMPLATE = UUID.fromString("11111111-0000-0000-0000-000000000001");
    private static final UUID VERSION = UUID.fromString("22222222-0000-0000-0000-000000000001");
    private static final UUID PATIENT = UUID.fromString("33333333-0000-0000-0000-000000000001");

    private static final UUID Q_HEADACHE = UUID.fromString("44444444-0000-0000-0000-000000000001");
    private static final UUID Q_FATIGUE = UUID.fromString("44444444-0000-0000-0000-000000000002");

    private static final List<QuestionRow> QUESTIONS = List.of(
            new QuestionRow(Q_HEADACHE, "Q1", 1, "Была ли головная боль?", "yes_no"),
            new QuestionRow(Q_FATIGUE, "Q2", 2, "Оцените усталость", "scale")
    );

    private final CryptoService crypto = mock(CryptoService.class);

    private static final SurveyRow SURVEY = new SurveyRow(
            TEMPLATE,
            "Дневник самочувствия",
            42,
            "closed",
            false,
            VERSION,
            1,
            "patient",
            "Ежедневные отметки о самочувствии",
            "Отвечайте каждый день"
    );

    @Test
    void promptStartsWithInstructionAndDescribesOnePatient() {

        String prompt = PatientAiPromptBuilder.build(SURVEY, facts("Казань", List.of(
                new PatientDiseaseRow(PATIENT, "Гипертония")
        )));

        assertTrue(prompt.startsWith(PatientAiPromptBuilder.SYSTEM_INSTRUCTION),
                "системная инструкция идёт первой");
        assertTrue(prompt.contains("ОПРОС"));
        assertTrue(prompt.contains("Название: Дневник самочувствия"));

        assertTrue(prompt.contains("Пациент: возраст 45, заболевания: гипертония"),
                "заголовок контекста — возраст и заболевания, без ФИО");
        assertTrue(prompt.contains("Аллергии: указаны"),
                "факт аллергий без текста: " + prompt);
        assertTrue(prompt.contains("город: Казань"));
        assertTrue(prompt.contains("пол: в базе не хранится"), "пол не выдумывается");

        assertTrue(prompt.contains("ОБЪЁМ ДАННЫХ (только этот пациент)"));
        assertTrue(prompt.contains("Прохождений: 2; завершено: 1"));
        assertTrue(prompt.contains("ответов: 8"));
        assertTrue(prompt.contains("период ответов: 2026-11-01 … 2026-11-04"));

        assertTrue(prompt.contains("ВОПРОСЫ: ДИНАМИКА ПО ДНЯМ"));
        assertTrue(prompt.contains("Q2 «Оцените усталость»"));
        assertTrue(prompt.contains("2026-11-01 = 6 (1 отв.)"), "значения по дням");
        assertTrue(prompt.contains("было → стало: среднее 6.5 → 3.5, дельта -3"),
                "сравнение полупериодов: " + prompt);
        assertTrue(prompt.contains("тренд: снижение"));

        assertTrue(prompt.contains("СВЯЗИ ВНУТРИ ПАЦИЕНТА"));
        assertTrue(prompt.contains("Q1 «Да» → Q2: в дни с «Да» среднее 6.5 (2 отв.)"),
                "совпадение по дням");
        assertTrue(prompt.contains("разница +3"));
        assertTrue(prompt.contains("гипертония — Q2 среднее 5 (4 отв.)"),
                "связь с заболеванием пациента");
    }

    /** Адрес в поле города строкой не уходит: только факт «указан». */
    @Test
    void addressLikePlaceIsNotPassedAsText() {

        String prompt = PatientAiPromptBuilder.build(SURVEY, facts(
                "Казань, ул. Ленина 5, кв 3", List.of()));

        assertTrue(prompt.contains("город: указан (текст не передаётся)"));
        assertFalse(prompt.contains("Ленина"), "адрес не попадает в промпт");
    }

    /** Заболеваний нет — так и пишется, а не выдумывается. */
    @Test
    void missingDiseasesAreStatedExplicitly() {

        String prompt = PatientAiPromptBuilder.build(SURVEY, facts("Москва", List.of()));

        assertTrue(prompt.contains("Пациент: возраст 45, заболевания: не указаны"));
        assertTrue(prompt.contains("заболеваний в профиле нет"));
    }

    /** Требования задания зашиты в системную инструкцию. */
    @Test
    void instructionRequiresNumbersAndStrictJson() {

        String instruction = PatientAiPromptBuilder.SYSTEM_INSTRUCTION;

        assertTrue(instruction.contains("ОДНОГО пациента"));
        assertTrue(instruction.contains("3–5 конкретных наблюдений с числами"));
        assertTrue(instruction.contains("ЧЕГО именно мало"),
                "если данных мало — назвать, чего именно");
        assertTrue(instruction.contains("не выдумывай"));
        assertTrue(instruction.contains("Верни ТОЛЬКО JSON-объект"));
        assertTrue(instruction.contains("\"summary\":\"...\""));
        assertTrue(instruction.contains("не ставь диагнозы"));
        assertTrue(instruction.contains("ФИО"));
    }

    /** Промпт не превышает лимит даже на длинной анкете. */
    @Test
    void promptFitsTheLimit() {

        String prompt = PatientAiPromptBuilder.build(SURVEY, facts("Казань", List.of()));

        assertTrue(prompt.length() <= PatientAiPromptBuilder.MAX_PROMPT_LENGTH,
                "промпт не длиннее лимита: " + prompt.length());
        assertFalse(prompt.contains(PATIENT.toString()),
                "идентификатор пациента в промпт не попадает");
    }

    // ── Подготовка ──────────────────────────────────────────────────

    /**
     * Большой объём: полный промпт выходит за бюджет, сжатый — нет.
     *
     * <p>Так же, как и у общего разбора: длинный вход модель обрывает, и
     * ответ приходит недописанным JSON. Сжатый вариант сохраняет инструкцию,
     * голову анкеты и честное число дней, но отбрасывает хвост вопросов.
     */
    @Test
    void compactPromptFitsTheBudgetAndDropsTheTail() {

        PatientSurveyFacts.Facts big = bigFacts();

        String full = PatientAiPromptBuilder.build(SURVEY, big);
        String compact = PatientAiPromptBuilder.buildCompact(SURVEY, big);

        assertTrue(full.length() > PatientAiPromptBuilder.MAX_PROMPT_BUDGET,
                "полный промпт больше бюджета: " + full.length());
        assertTrue(compact.length() <= PatientAiPromptBuilder.MAX_PROMPT_BUDGET,
                "сжатый промпт в бюджете: " + compact.length());
        assertTrue(compact.length() < full.length(), "сжатый короче полного");
        assertTrue(compact.startsWith(PatientAiPromptBuilder.SYSTEM_INSTRUCTION),
                "инструкция не урезается: от неё зависит JSON-контракт ответа");
        assertTrue(compact.contains("1. [scale] Q1"), "голова анкеты остаётся");
        assertFalse(compact.contains("Q9 «"), "хвост анкеты отбрасывается");
        assertTrue(compact.contains("дней с ответами "),
                "число дней с ответами остаётся честным");
        assertFalse(compact.contains(PATIENT.toString()),
                "идентификатор пациента в сжатый промпт тоже не попадает");
    }

    /** Десять вопросов по десять дней: объём, при котором нужен сжатый промпт. */
    private static PatientSurveyFacts.Facts bigFacts() {

        List<PatientSurveyFacts.QuestionTrend> trends = new ArrayList<>();

        for (int question = 1; question <= 10; question++) {

            List<PatientSurveyFacts.DayValue> days = new ArrayList<>();

            for (int day = 1; day <= 10; day++) {
                days.add(new PatientSurveyFacts.DayValue(
                        LocalDate.of(2026, 11, day), 1, 3.0 + day % 4, null, List.of()));
            }

            trends.add(new PatientSurveyFacts.QuestionTrend(
                    "Q" + question,
                    "Вопрос номер " + question + ": насколько выражен симптом за последние сутки, "
                            + "оцените по шкале и отметьте, что на него повлияло",
                    "scale",
                    SurveyFacts.KIND_AVERAGE,
                    10,
                    0,
                    4.5,
                    null,
                    days,
                    null,
                    "без изменений",
                    null));
        }

        return new PatientSurveyFacts.Facts(
                new PatientSurveyFacts.PatientProfile(45, List.of(), false, false, null),
                10,
                10,
                100,
                10,
                10,
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 11, 10),
                trends,
                List.of(),
                List.of());
    }

    private PatientSurveyFacts.Facts facts(String place, List<PatientDiseaseRow> diseases) {

        List<PatientAnswerRow> answers = List.of(
                row(Q_HEADACHE, "text", "Да", "2026-11-01"),
                row(Q_FATIGUE, "number", "6", "2026-11-01"),
                row(Q_HEADACHE, "text", "Да", "2026-11-02"),
                row(Q_FATIGUE, "number", "7", "2026-11-02"),
                row(Q_HEADACHE, "text", "Нет", "2026-11-03"),
                row(Q_FATIGUE, "number", "3", "2026-11-03"),
                row(Q_HEADACHE, "text", "Нет", "2026-11-04"),
                row(Q_FATIGUE, "number", "4", "2026-11-04")
        );

        List<PatientInstanceRow> instances = List.of(
                new PatientInstanceRow(UUID.randomUUID(), VERSION, "completed", 2, 2,
                        day("2026-11-01"), day("2026-11-01")),
                new PatientInstanceRow(UUID.randomUUID(), VERSION, "active", 2, 1,
                        day("2026-11-03"), null)
        );

        return PatientSurveyFacts.build(
                QUESTIONS,
                answers,
                instances,
                VERSION,
                new PatientBirthdayRow(PATIENT, LocalDate.of(1981, 11, 30)),
                new PatientProfileRow(PATIENT, "45", place, "пенициллин", null),
                diseases,
                TODAY,
                ZONE,
                crypto
        );
    }

    private static PatientAnswerRow row(UUID question, String kind, String value, String date) {

        boolean numeric = "number".equals(kind);

        return new PatientAnswerRow(
                PATIENT,
                question,
                kind,
                numeric ? null : value,
                numeric ? Double.valueOf(value) : null,
                null,
                day(date)
        );
    }

    private static OffsetDateTime day(String date) {
        return OffsetDateTime.of(LocalDate.parse(date).atTime(12, 0), ZoneOffset.UTC);
    }
}
