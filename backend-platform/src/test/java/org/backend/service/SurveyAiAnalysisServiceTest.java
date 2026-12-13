package org.backend.service;

import org.backend.dto.QuestionDynamicsDto;
import org.backend.dto.SurveyAiAnalysisDto;
import org.backend.dto.SurveyUsageAnalyticsDto;
import org.backend.exception.ApiException;
import org.backend.exception.LlmNotConfiguredException;
import org.backend.repository.SurveyAnalyticsRepository;
import org.backend.repository.SurveyUsageRepository;
import org.backend.repository.SurveyUsageRepository.SurveyRow;
import org.backend.security.CryptoService;
import org.backend.time.MutableClock;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ИИ-разбор опроса (задача C): промпт без ПДн, кэш, 403/503, разбор ответа.
 *
 * <p>Модель подменяется записывающим стабом: проверяется <b>что именно
 * уходит в LLM</b> (агрегаты, а не имена и контакты) и как разбирается
 * ответ. Данные (аналитика использования, динамика, пациенты) — моками:
 * их расчёт покрыт своими тестами, здесь важна сборка.
 */
class SurveyAiAnalysisServiceTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID TEMPLATE = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID VERSION = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID QUESTION_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID PATIENT_ONE = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID PATIENT_TWO = UUID.fromString("66666666-6666-6666-6666-666666666666");

    /** Свободный текст ответа, который не должен попасть в промпт. */
    private static final String CONTACT =
            "Меня зовут Иван Петров, почта ivan@example.com, телефон +7 999 123-45-67";

    /**
     * Сегодня в зоне расписания — от этой даты считаются возрастные группы.
     *
     * Берётся настоящее «сегодня», а не жёсткая дата: группы в промпте
     * зависят от возраста, и тест не должен перестать проходить в новом
     * году. Даты рождения пациентов задаются относительно этой даты.
     */
    private static final LocalDate TODAY = LocalDate.now(java.time.ZoneId.of("Europe/Moscow"));

    /** Пациент 25–34 лет. */
    private static final LocalDate YOUNG_BIRTHDAY = TODAY.minusYears(25);

    /** Пациент 65+. */
    private static final LocalDate OLD_BIRTHDAY = TODAY.minusYears(75);

    private JdbcTemplate jdbc;
    private SurveyUsageRepository usageRepository;
    private SurveyUsageAnalyticsService usageAnalytics;
    private SurveyUsageDynamicsService dynamicsService;
    private SurveyAnalyticsRepository analyticsRepository;
    private RecordingLlm llm;
    private MutableClock clock;
    private SurveyAiAnalysisService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        usageRepository = mock(SurveyUsageRepository.class);
        usageAnalytics = mock(SurveyUsageAnalyticsService.class);
        dynamicsService = mock(SurveyUsageDynamicsService.class);
        analyticsRepository = mock(SurveyAnalyticsRepository.class);
        llm = new RecordingLlm();
        clock = new MutableClock();

        ScheduleTime scheduleTime = new ScheduleTime("Europe/Moscow", clock);
        SurveyAccessGuard guard = new SurveyAccessGuard(jdbc, new ClinicianAccess(jdbc));

        service = new SurveyAiAnalysisService(
                guard,
                usageRepository,
                usageAnalytics,
                dynamicsService,
                analyticsRepository,
                llm,
                mock(CryptoService.class),
                scheduleTime,
                clock
        );
    }

    // ── Доступ ──────────────────────────────────────────────────────

    @Test
    void withoutAnalyticsRoleIs403AndLlmIsNotCalled() {
        stubRoleCount(0);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.analyse(ACCOUNT, TEMPLATE)
        );

        assertEquals(HttpStatus.FORBIDDEN, error.status());
        assertEquals("Нет доступа: у аккаунта нет роли врача", error.message());
        assertTrue(llm.prompts.isEmpty(), "модель не вызывается без роли");
        assertEquals(0, staffAnalyticsCalls());
    }

    // ── LLM не настроена: 503 ───────────────────────────────────────

    @Test
    void notConfiguredLlmPropagatesAsServiceUnavailable() {
        stubRoleCount(1);
        stubSurveyAndData();
        llm.failure = new LlmNotConfiguredException(
                "GigaChat не настроен: задайте переменную окружения GIGACHAT_AUTH_KEY "
                        + "и перезапустите сервис"
        );

        LlmNotConfiguredException error = assertThrows(
                LlmNotConfiguredException.class,
                () -> service.analyse(ACCOUNT, TEMPLATE)
        );

        assertTrue(error.getMessage().contains("GigaChat не настроен"),
                "текст 503 остаётся прежним");
        assertEquals(0, service.cachedEntries(), "ошибка не кэшируется");
    }

    // ── Промпт: что уходит в LLM ────────────────────────────────────

    @Test
    void promptContainsAggregatesAndQuestionsButNoPersonalData() {
        stubRoleCount(1);
        stubSurveyAndData();

        // Свободный ответ пациента: в промпт попасть не должен.
        when(usageAnalytics.staffAnalytics(TEMPLATE)).thenReturn(usageWithFreeText(
                "Меня зовут Иван Петров, телефон +7 999 123-45-67"
        ));

        service.analyse(ACCOUNT, TEMPLATE);

        String prompt = llm.lastPrompt();

        assertTrue(prompt.startsWith(SurveyAiPromptBuilder.SYSTEM_INSTRUCTION),
                "системная инструкция идёт первой");
        assertTrue(prompt.contains("Название: Тестовый опрос"));
        assertTrue(prompt.contains("Описание: Опрос про самочувствие"));
        assertTrue(prompt.contains("Инструкция пациенту: Отвечайте честно"));
        assertTrue(prompt.contains("ВОПРОСЫ И ОТВЕТЫ"));
        assertTrue(prompt.contains("Как вы себя чувствуете?"));
        assertTrue(prompt.contains("варианты: Да — 3 (75%); Нет — 1 (25%)"));
        assertTrue(prompt.contains("средние по дням"), "динамика по шкале в промпте");

        // Объём: модель видит, сколько ответов и за какой период.
        assertTrue(prompt.contains("ОБЪЁМ ДАННЫХ"));
        assertTrue(prompt.contains("ответов: 4"), "число ответов — первым делом");
        assertTrue(prompt.contains("уникальных респондентов: 2"));
        assertTrue(prompt.contains("Период ответов: 2026-11-02 … 2026-11-10"),
                "период данных считается по ответам");

        // Полупериоды: готовое «было → стало» с числами.
        assertTrue(prompt.contains("СРАВНЕНИЕ ПЕРВОЙ И ВТОРОЙ ПОЛОВИНЫ ПЕРИОДА"));
        assertTrue(prompt.contains("Q3: среднее 3.5 → 5.5"), "числа динамики, а не общие слова");
        assertTrue(prompt.contains("дельта +2"));
        assertTrue(prompt.contains("направление: рост"));

        // Связи: средние по возрастным группам, посчитанные заранее.
        assertTrue(prompt.contains("СВЯЗИ"));
        assertTrue(prompt.contains("Q3 — среднее по возрастным группам: 25–34 — 4 (2 отв.); "
                + "65 и старше — 5 (2 отв.)"), "связь возраст → среднее в промпте");

        assertTrue(prompt.contains("Опрошено пациентов: 2; из них с заполненным профилем: 2"),
                "заполненность профиля передаётся явно");
        assertTrue(prompt.contains("Возрастные группы:"), "возрастные группы — агрегат");
        assertTrue(prompt.contains("25–34: 1"));
        assertTrue(prompt.contains("65 и старше: 1"));
        assertTrue(prompt.contains("Хронические заболевания (пациентов с упоминанием):"));
        assertTrue(prompt.contains("гипертония: 2"));
        assertTrue(prompt.contains("Пол: в базе не хранится"), "пол не выдумывается");
        assertTrue(prompt.contains("не ставь диагнозы"), "запрет диагнозов в инструкции");
        assertTrue(prompt.contains("если данных мало"), "инструкция про малую выборку");

        // Главное правило инструкции: числа вместо «недостаточно данных».
        assertTrue(prompt.contains("НЕ ПИШИ «недостаточно данных для разбора»"),
                "модели прямо запрещено отвечать «недостаточно данных»");
        assertTrue(prompt.contains("если в фактах есть хотя бы одно число"));
        assertTrue(prompt.contains("3–5 конкретных наблюдений с числами"));
        assertTrue(prompt.contains("1–3 закономерности"));

        assertFalse(prompt.contains("Иван Петров"), "свободный текст ответа не уходит в модель");
        assertFalse(prompt.contains("123-45-67"), "телефон не уходит в модель");
        assertFalse(prompt.contains("Москва"), "место проживания из профиля не уходит в модель");
        assertFalse(prompt.contains("пенициллин"), "аллергии из профиля не уходят в модель");
        assertFalse(prompt.contains(PATIENT_ONE.toString()), "идентификаторы пациентов не уходят");
        assertFalse(prompt.contains(PATIENT_TWO.toString()));
        assertFalse(prompt.contains(YOUNG_BIRTHDAY.toString()), "даты рождения не уходят");
        assertFalse(prompt.contains(OLD_BIRTHDAY.toString()));
    }

    /** Пациентов мало — промпт просит сказать об этом честно. */
    @Test
    void thinDataIsReportedInPrompt() {
        stubRoleCount(1);
        stubSurveyAndData();

        // Всего два пациента: порог MIN_PATIENTS_FOR_CONCLUSIONS = 5.
        service.analyse(ACCOUNT, TEMPLATE);

        assertTrue(llm.lastPrompt().contains("данных мало"),
                "модель получает предупреждение о малой выборке");
    }

    /**
     * Динамика по вариантам: к дню добавляется доля «Да», чтобы модели не
     * приходилось самой делить числа из «Да=2, Нет=1».
     */
    @Test
    void choiceDynamicsCarriesYesSharePerDay() {
        stubRoleCount(1);
        stubSurveyAndData();

        when(dynamicsService.build(any(), anyInt())).thenReturn(choiceDynamics());

        service.analyse(ACCOUNT, TEMPLATE);

        String prompt = llm.lastPrompt();

        assertTrue(prompt.contains("2026-11-02: Да=2, Нет=1, доля «Да» 67%"),
                "доля «Да» по дню в промпте: " + prompt);
    }

    // ── Ноль ответов: модель не вызывается ──────────────────────────

    /**
     * Ответов нет вовсе: сервис отвечает заранее известной сводкой и не
     * тратит платный вызов. Раньше такой запрос уходил в модель, и она
     * отвечала «Недостаточно данных для разбора» — тем самым общим текстом.
     */
    @Test
    void zeroAnswersGiveSummaryWithoutLlmCall() {
        stubRoleCount(1);
        stubSurveyAndData();

        when(usageAnalytics.staffAnalytics(TEMPLATE)).thenReturn(usageWithoutAnswers());
        when(analyticsRepository.findPatientAnswers(TEMPLATE)).thenReturn(List.of());

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(SurveyAiAnalysisService.NO_ANSWERS_SUMMARY, analysis.summary());
        assertEquals(SurveyAiAnalysisService.NO_ANSWERS_SUMMARY, analysis.markdown(),
                "markdown тоже сообщает причину");
        assertEquals(List.of(SurveyAiAnalysisService.NO_ANSWERS_CAVEAT), analysis.caveats());
        assertTrue(analysis.patterns().isEmpty());
        assertTrue(llm.prompts.isEmpty(), "без ответов модель не вызывается");
    }

    /** Нулевой разбор тоже кэшируется: повторное открытие не идёт в модель. */
    @Test
    void zeroAnswersResultIsCached() {
        stubRoleCount(1);
        stubSurveyAndData();

        when(usageAnalytics.staffAnalytics(TEMPLATE)).thenReturn(usageWithoutAnswers());
        when(analyticsRepository.findPatientAnswers(TEMPLATE)).thenReturn(List.of());

        service.analyse(ACCOUNT, TEMPLATE);

        long analyticsCalls = staffAnalyticsCalls();

        service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(analyticsCalls, staffAnalyticsCalls(), "данные второй раз не собираются");
        assertTrue(llm.prompts.isEmpty(), "модель не вызывалась ни разу");
    }

    /** Ответы есть в аналитике использования — модель вызывается даже без строк фактов. */
    @Test
    void usageAnswersKeepTheModelInTheLoop() {
        stubRoleCount(1);
        stubSurveyAndData();

        when(analyticsRepository.findPatientAnswers(TEMPLATE)).thenReturn(List.of());

        service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(1, llm.prompts.size(),
                "расхождение источников не превращается в ложное «ответов нет»");
    }

    // ── Кэш ─────────────────────────────────────────────────────────

    @Test
    void secondCallWithinTenMinutesComesFromCache() {
        stubRoleCount(1);
        stubSurveyAndData();

        SurveyAiAnalysisDto first = service.analyse(ACCOUNT, TEMPLATE);
        SurveyAiAnalysisDto second = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(1, llm.prompts.size(), "модель вызвана один раз");
        assertSame(first, second, "второй ответ — тот же объект из кэша");
        assertEquals(1, staffAnalyticsCalls(), "данные тоже не пересобираются");
    }

    @Test
    void cacheExpiresAfterTenMinutes() {
        stubRoleCount(1);
        stubSurveyAndData();

        service.analyse(ACCOUNT, TEMPLATE);

        clock.plus(Duration.ofMinutes(SurveyAiAnalysisService.CACHE_TTL_MINUTES + 1));

        service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(2, llm.prompts.size(), "после окна кэша разбор собирается заново");
    }

    @Test
    void cacheKeyIncludesTheDay() {
        stubRoleCount(1);
        stubSurveyAndData();

        service.analyse(ACCOUNT, TEMPLATE);

        // Тот же опрос, но следующий день: кэш другого дня не подходит.
        clock.plus(Duration.ofDays(1));

        service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(2, llm.prompts.size());
    }

    // ── Разбор ответа модели ────────────────────────────────────────

    @Test
    void structuredJsonAnswerIsMappedToDto() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = """
                ```json
                {"summary":"Ответов мало, но доля завершения высокая.",
                 "dynamics":"Средний балл вырос к концу окна.",
                 "patterns":["Число прохождений выросло после 10-го числа"],
                 "correlations":["Пациенты 60+ чаще отвечают «Да»"],
                 "caveats":["Выборка 2 пациента"],
                 "markdown":"## Кратко\\n\\nОтветов мало, но доля завершения высокая — это видно по последним дням."}
                ```
                """;

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals("stub-model", analysis.model());
        assertEquals("Ответов мало, но доля завершения высокая.", analysis.summary());
        assertEquals("Средний балл вырос к концу окна.", analysis.dynamics());
        assertEquals(List.of("Число прохождений выросло после 10-го числа"), analysis.patterns());
        assertEquals(List.of("Пациенты 60+ чаще отвечают «Да»"), analysis.correlations());
        assertEquals(List.of("Выборка 2 пациента"), analysis.caveats());
        assertEquals("## Кратко\n\nОтветов мало, но доля завершения высокая — это видно по последним дням.",
                analysis.markdown());
        assertTrue(analysis.generatedAt().isBefore(OffsetDateTime.now().plusMinutes(1)));
    }

    @Test
    void markdownIsBuiltWhenModelOmitsIt() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = "{\"summary\":\"Ответов мало, но доля завершения высокая.\","
                + "\"dynamics\":\"Средний балл вырос к концу окна.\","
                + "\"patterns\":[\"Рост ответов\"]}";

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals("## Кратко\n\nОтветов мало, но доля завершения высокая."
                        + "\n\n## Динамика\n\nСредний балл вырос к концу окна."
                        + "\n\n## Закономерности\n\n- Рост ответов",
                analysis.markdown());
    }

    @Test
    void unstructuredAnswerBecomesSummaryAndMarkdown() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = "Просто текстовый разбор без JSON.";

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals("Просто текстовый разбор без JSON.", analysis.summary());
        assertEquals("Просто текстовый разбор без JSON.", analysis.markdown());
        assertTrue(analysis.patterns().isEmpty());
        assertEquals(1, analysis.caveats().size(), "клиенту видно, что структуры нет");
        assertTrue(analysis.caveats().get(0).contains("без структуры"));
    }

    /**
     * Главный случай отчёта: модель не дала текста. На экран уходит
     * <b>детерминированный разбор по фактам</b> — с числами и с честной
     * пометкой, а не «Модель вернула пустой ответ».
     */
    @Test
    void emptyModelAnswerGivesDeterministicAnalysis() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = "";

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(2, llm.prompts.size(), "пустой ответ модели — ровно один повтор");

        String visible = visible(analysis);

        assertFalse(visible.contains(SurveyAiAnalysisService.EMPTY_ANSWER_CAVEAT),
                "вместо «Модель вернула пустой ответ» — разбор по фактам");
        assertFalse(visible.contains("Модель вернула пустой ответ"));

        assertTrue(analysis.summary().contains("4"),
                "в сводке числа из фактов: " + analysis.summary());
        assertTrue(analysis.summary().contains("ответов 4"),
                "объём данных в сводке");
        assertTrue(analysis.markdown().contains("## Кратко"),
                "markdown собран: " + analysis.markdown());
        assertTrue(analysis.markdown().matches("(?s).*\\d.*"), "в markdown есть числа");
        assertEquals(SurveyAiFallbackBuilder.AUTO_CAVEAT, analysis.caveats().get(0),
                "первым ограничением — пометка об автоматическом разборе");
        assertFalse(visible.contains(CONTACT), "персональные данные в разбор не попадают");
        assertFalse(visible.contains("Иван Петров"));
    }

    /**
     * Повтор: ровно один, с упрощённой инструкцией и без потери данных
     * (вопросы остаются в промпте, но полей ответа требуется меньше).
     */
    @Test
    void retryIsCalledExactlyOnceWithSimplifiedPrompt() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.replies.add("");
        llm.replies.add("{\"summary\":\"За период ответили 4 раза, среднее 3.5.\","
                + "\"patterns\":[\"Рост числа ответов\"]}");

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(2, llm.prompts.size(), "модель вызвана дважды: полный и упрощённый промпт");

        String retry = llm.prompts.get(1);

        assertTrue(retry.startsWith(SurveyAiAnalysisService.SIMPLIFIED_INSTRUCTION),
                "повтор идёт с упрощённой инструкцией");
        assertTrue(retry.length() < llm.prompts.get(0).length(),
                "упрощённый промпт короче полного");
        assertTrue(retry.contains("Как вы себя чувствуете?"),
                "данные исходного промпта в повторе сохраняются");
        assertTrue(retry.contains("summary") && retry.contains("patterns"),
                "модель просят о коротком JSON");
        assertEquals("За период ответили 4 раза, среднее 3.5.", analysis.summary(),
                "второй ответ модели показан как есть");
        assertEquals(List.of("Рост числа ответов"), analysis.patterns());
        assertTrue(analysis.caveats().isEmpty(), "это разбор модели, а не откат на факты");
    }

    /**
     * Упрощённый промпт: инструкция заменяется короткой, данные остаются,
     * длинный хвост отрезается по границе строки.
     */
    @Test
    void simplifiedPromptKeepsFactsAndDropsTheLongInstruction() {
        String full = "длинная инструкция\n[КОНЕЦ ИНСТРУКЦИИ]\nОПРОС\nответов: 4\n"
                + ("строка данных\n".repeat(1000));

        String retry = SurveyAiAnalysisService.simplifiedPrompt(full);

        assertTrue(retry.startsWith(SurveyAiAnalysisService.SIMPLIFIED_INSTRUCTION),
                "повтор идёт с упрощённой инструкцией, а не с полной");
        assertTrue(retry.contains("ответов: 4"), "данные исходного промпта сохраняются");
        assertTrue(retry.contains("(данные сокращены)"), "длинный хвост отрезан");
        assertTrue(retry.length() <= SurveyAiAnalysisService.SIMPLIFIED_INSTRUCTION.length()
                        + SurveyAiAnalysisService.SIMPLIFIED_DATA_LIMIT + 200,
                "повторный промпт ограничен по длине: " + retry.length());
        assertFalse(retry.contains("длинная инструкция"), "полная инструкция не дублируется");
    }

    /**
     * Обрезанный JSON (ответ не поместился в лимит модели) — главная причина
     * «пустого» ответа. Повтор не помог — разбор собран из фактов.
     */
    @Test
    void truncatedJsonGetsOneRetryAndFallsBackToFacts() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.replies.add("{\"summary\":\"За период ответили 4 раза, но ответ обр");
        llm.replies.add("");

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(2, llm.prompts.size(), "повтор был, но тоже пустой");
        assertEquals(SurveyAiFallbackBuilder.AUTO_CAVEAT, analysis.caveats().get(0));
        assertTrue(analysis.summary().contains("4"), "разбор по фактам с числами");
        assertFalse(visible(analysis).contains("\"summary\""),
                "обломки JSON на экран не попадают");
    }

    /**
     * Сбой вызова модели (не «не настроена») — тоже повод собрать разбор из
     * фактов, а не отдать 503: врач должен увидеть данные.
     */
    @Test
    void llmFailureGivesDeterministicAnalysisInsteadOfServiceUnavailable() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.failure = new org.backend.exception.LlmException("Ошибка GigaChat: timeout");

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(2, llm.prompts.size(), "сбой модели — одна повторная попытка");
        assertEquals(SurveyAiFallbackBuilder.AUTO_CAVEAT, analysis.caveats().get(0));
        assertTrue(analysis.summary().contains("ответов 4"));
    }

    /**
     * Промпт больше бюджета в модель не уходит: данные пересобираются сжатыми
     * (меньше вопросов и рядов динамики, целые числа).
     */
    @Test
    void hugePromptIsShortenedToTheBudget() {
        stubRoleCount(1);
        stubSurveyAndData();

        when(usageAnalytics.staffAnalytics(TEMPLATE)).thenReturn(usageWithManyQuestions());
        when(dynamicsService.build(any(), anyInt())).thenReturn(longNumericDynamics());

        // Полный промпт на этих данных действительно больше бюджета — иначе
        // проверка ниже ничего не доказывала бы.
        SurveyRow survey = new SurveyRow(
                TEMPLATE, "Тестовый опрос", 123456, "closed", false, VERSION, 1,
                "patient", "Опрос про самочувствие", "Отвечайте честно");

        String full = SurveyAiPromptBuilder.build(
                survey, usageWithManyQuestions(), List.of(longNumericDynamics()),
                PatientAggregator.Aggregates.empty(), SurveyFacts.Facts.empty());

        assertTrue(full.length() > SurveyAiPromptBuilder.MAX_PROMPT_BUDGET,
                "данные большие: " + full.length());

        service.analyse(ACCOUNT, TEMPLATE);

        String prompt = llm.lastPrompt();

        assertEquals(1, llm.prompts.size(), "сокращение не тратит второй вызов");
        assertTrue(prompt.length() <= SurveyAiPromptBuilder.MAX_PROMPT_BUDGET,
                "промпт в пределах бюджета: " + prompt.length());
        assertFalse(prompt.contains("Вопрос номер 10"),
                "хвост анкеты в сжатый промпт не попадает");
        assertTrue(prompt.contains("Вопрос номер 1"),
                "голова анкеты сохраняется");
        assertTrue(prompt.startsWith(SurveyAiPromptBuilder.SYSTEM_INSTRUCTION),
                "инструкция не урезается: от неё зависит JSON-контракт ответа");
        assertTrue(prompt.contains("(показаны первые "),
                "дни ряда динамики урезаны, но число дней с ответами честное");
        assertFalse(prompt.contains("2026-10-30"), "дальние дни ряда не печатаются");
        assertTrue(prompt.contains("среднее: 4"),
                "числа в сжатом промпте округлены до целого: " + prompt);
        assertFalse(prompt.contains("3.5"), "десятые в сжатом промпте не печатаются");
    }

    /** Разбор по фактам для общего разбора: связи по возрасту и «было → стало». */
    @Test
    void generalFallbackContainsHalvesAndLinks() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = "";

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertTrue(analysis.dynamics().contains("3.5 → 5.5"),
                "«было → стало» с числами: " + analysis.dynamics());
        assertTrue(analysis.dynamics().contains("дельта +2"));

        assertFalse(analysis.patterns().isEmpty(), "связи по возрасту попали в закономерности");
        assertTrue(String.join(" ", analysis.patterns()).contains("25–34"),
                "возрастная группа с числом: " + analysis.patterns());
        assertTrue(analysis.markdown().contains("## Динамика"));
        assertTrue(analysis.markdown().contains("## Закономерности"));
        assertTrue(analysis.caveats().stream().anyMatch(caveat -> caveat.contains("Мало данных")),
                "ограничения при малой выборке: " + analysis.caveats());
    }

    /** Персональные данные в детерминированный разбор не попадают. */
    @Test
    void fallbackHasNoPersonalData() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = "";

        String general = visible(service.analyse(ACCOUNT, TEMPLATE));

        assertFalse(general.contains(CONTACT), "свободный текст ответа не уходит в разбор");
        assertFalse(general.contains("Иван Петров"));
        assertFalse(general.contains("ivan@example.com"));
        assertFalse(general.contains("+7 999 123-45-67"));
        assertFalse(general.contains(PATIENT_ONE.toString()), "идентификаторов пациентов нет");
        assertFalse(general.contains(YOUNG_BIRTHDAY.toString()), "дат рождения нет");
    }

    // ── Разбор «грязных» ответов модели ─────────────────────────────

    /**
     * Главный случай из отчёта: модель положила <b>весь JSON строкой</b> в
     * {@code summary}. Клиент видел в поле сырые символы — сервер обязан
     * разобрать второй раз и отдать текст.
     */
    @Test
    void jsonInsideSummaryIsParsedSecondPass() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = """
                {"summary":"{\\"summary\\":\\"Ответов мало, но динамика ровная.\\",\\"dynamics\\":\\"Средний балл вырос с 3,2 до 3,9 за две недели.\\",\\"patterns\\":[\\"Рост после 10-го числа\\"],\\"caveats\\":[\\"Выборка 2 пациента\\"]}"}
                """;

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals("Ответов мало, но динамика ровная.", analysis.summary(),
                "в summary — текст из вложенного JSON, а не сам JSON");
        assertEquals("Средний балл вырос с 3,2 до 3,9 за две недели.", analysis.dynamics());
        assertEquals(List.of("Рост после 10-го числа"), analysis.patterns());
        assertEquals(List.of("Выборка 2 пациента"), analysis.caveats());
        assertFalse(analysis.summary().contains("{"), "служебные символы не показываются");
        assertTrue(analysis.markdown().contains("## Кратко"),
                "markdown собран, хотя модель его не дала");
    }

    /** Ответ целиком — JSON строкой (в кавычках): объект разворачивается. */
    @Test
    void wholeAnswerAsJsonStringIsUnwrapped() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = """
                "{\\"summary\\":\\"Отчёт за две недели: ответов мало, но динамика ровная.\\",\\"dynamics\\":\\"Средний балл вырос с 3 до 4 за две недели.\\",\\"patterns\\":[\\"Один тезис\\"]}"
                """;

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals("Отчёт за две недели: ответов мало, но динамика ровная.", analysis.summary());
        assertEquals("Средний балл вырос с 3 до 4 за две недели.", analysis.dynamics());
        assertEquals(List.of("Один тезис"), analysis.patterns());
    }

    /** JSON в середине текста: находится сбалансированный объект, текст вокруг — нет. */
    @Test
    void jsonInTheMiddleOfTextIsParsed() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = """
                Вот разбор по вашим данным.
                ```json
                {"summary":"Ответов мало, но динамика ровная.","dynamics":"Средний балл вырос к концу окна."}
                ```
                Готово. Спасибо }  за внимание.
                """;

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals("Ответов мало, но динамика ровная.", analysis.summary());
        assertEquals("Средний балл вырос к концу окна.", analysis.dynamics());
        assertFalse(analysis.summary().contains("```"), "ограждение в summary не попадает");
    }

    /**
     * Невалидный JSON не показывается как текст: врач увидел бы ключи, скобки
     * и обрывки структуры (именно так на экран попадал «мусор»). Разбор
     * ответа отдаёт пустой результат и caveat — а сервис на этом месте
     * повторяет запрос и собирает разбор из фактов
     * ({@link #truncatedJsonGetsOneRetryAndFallsBackToFacts}).
     */
    @Test
    void invalidJsonIsNotShownAsRawText() {
        SurveyAiAnalysisDto analysis = SurveyAiAnalysisService.parse("""
                ```json
                {"summary":"битый ответ","patterns":[}
                ```
                """, "stub-model", null);

        assertEquals("", analysis.summary(), "сырая структура не становится разбором");
        assertEquals(SurveyAiAnalysisService.EMPTY_ANSWER_CAVEAT, analysis.markdown());
        assertTrue(analysis.patterns().isEmpty());
        assertEquals(List.of(SurveyAiAnalysisService.EMPTY_ANSWER_CAVEAT), analysis.caveats());
        assertFalse(visible(analysis).contains("```"), "markdown-ограждение не попадает в UI");
        assertFalse(visible(analysis).contains("["), "обломки JSON не попадают в UI");
    }

    /** Текст без JSON: очищенный текст становится разбором. */
    @Test
    void plainTextAnswerGetsUnstructuredCaveat() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = "Просто текстовый разбор без JSON.";

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals("Просто текстовый разбор без JSON.", analysis.summary());
        assertTrue(analysis.caveats().get(0).contains("ответ модели неструктурирован"));
    }

    /** Пустые поля: пустой ответ, без падения и без выдуманного текста. */
    @Test
    void emptyFieldsGiveEmptyAnswer() {
        SurveyAiAnalysisDto analysis = SurveyAiAnalysisService.parse("""
                {"summary":"","dynamics":"","patterns":[],"correlations":[],"caveats":[],"markdown":""}
                """, "stub-model", null);

        assertEquals("", analysis.summary());
        assertNull(analysis.dynamics());
        assertTrue(analysis.patterns().isEmpty());
        assertTrue(analysis.correlations().isEmpty());
        assertEquals(List.of(SurveyAiAnalysisService.EMPTY_ANSWER_CAVEAT), analysis.caveats());
        assertEquals(SurveyAiAnalysisService.EMPTY_ANSWER_CAVEAT, analysis.markdown());
    }

    /** JSON без ожидаемых полей: структура модели на экран как анализ не уходит. */
    @Test
    void jsonWithoutKnownFieldsIsNotShownAsSummary() {
        SurveyAiAnalysisDto analysis = SurveyAiAnalysisService.parse(
                "{\"error\":\"quota exceeded\"}", "stub-model", null);

        assertEquals("", analysis.summary(), "служебный JSON не становится текстом разбора");
        assertEquals(SurveyAiAnalysisService.EMPTY_ANSWER_CAVEAT, analysis.markdown());
        assertEquals(List.of(SurveyAiAnalysisService.EMPTY_ANSWER_CAVEAT), analysis.caveats());
    }

    /** Список одной строкой с маркерами: разбивается на тезисы. */
    @Test
    void listMarkersInOneStringAreSplitIntoItems() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = """
                {"summary":"Ответов мало, но динамика ровная.","patterns":"- Рост числа ответов\\n- Снижение доли «Нет»"}
                """;

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(List.of("Рост числа ответов", "Снижение доли «Нет»"), analysis.patterns());
    }

    /** JSON-массив, пришедший строкой, тоже становится списком. */
    @Test
    void jsonArrayStringBecomesList() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = """
                {"summary":"Ответов мало, но динамика ровная.","correlations":"[\\"Связь с возрастом\\",\\"Связь с заболеванием\\"]"}
                """;

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(List.of("Связь с возрастом", "Связь с заболеванием"), analysis.correlations());
    }

    /** Экранированные переводы строк в значениях: в DTO — настоящие переводы строк. */
    @Test
    void escapedNewlinesAreDecoded() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = """
                {"summary":"Первая строка\\nВторая строка"}
                """;

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals("Первая строка\nВторая строка", analysis.summary());
        assertFalse(analysis.summary().contains("\\n"), "двухсимвольные \\n не остаются");
    }

    /**
     * Длинный список одной строкой разбивается до обрезки элементов: иначе
     * второй тезис потерялся бы вместе с хвостом строки.
     */
    @Test
    void longMarkedListIsSplitBeforeTruncation() {
        stubRoleCount(1);
        stubSurveyAndData();

        llm.reply = "{\"summary\":\"Ответов мало, но динамика ровная.\",\"patterns\":\"- " + "А".repeat(300)
                + "\\n- " + "Б".repeat(300) + "\"}";

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(2, analysis.patterns().size(), "оба тезиса на месте");
        assertEquals(300, analysis.patterns().get(0).length());
        assertEquals(300, analysis.patterns().get(1).length());
    }

    // ── Валидация текста: мусор вместо разбора ──────────────────────

    /**
     * Ответ из отчёта врача: в {@code summary} — только разделители, в
     * {@code patterns} — «·». На экран это уходить не должно: пунктуация без
     * слов — не разбор, а причина показать честное сообщение.
     */
    @Test
    void punctuationOnlySummaryIsNotShown() {
        SurveyAiAnalysisDto analysis = SurveyAiAnalysisService.parse(
                "{\"summary\":\", · : · , · :[ · , · ]\",\"patterns\":[\"·\",\"·\"]}",
                "stub-model",
                null);

        assertEquals("", analysis.summary(), "пунктуация не становится сводкой");
        assertTrue(analysis.patterns().isEmpty(), "«·» — разделитель, а не тезис");
        assertEquals(List.of(SurveyAiAnalysisService.EMPTY_ANSWER_CAVEAT), analysis.caveats());
        assertEquals(SurveyAiAnalysisService.EMPTY_ANSWER_CAVEAT, analysis.markdown(),
                "markdown тоже сообщает причину, а не показывает мусор");
        assertFalse(visible(analysis).contains("·"), "разделители не попадают в UI");
        assertFalse(visible(analysis).contains("["));
        assertFalse(visible(analysis).contains("]"));
    }

    /** Ответ без JSON, но только из знаков и юникод-разделителей: тоже пусто. */
    @Test
    void separatorsOnlyAnswerIsEmpty() {
        SurveyAiAnalysisDto analysis = SurveyAiAnalysisService.parse(
                "· · : · [ · ] · · · · · · · · · · · · · · · · · · · · · ·",
                "stub-model",
                null);

        assertEquals("", analysis.summary());
        assertEquals(List.of(SurveyAiAnalysisService.EMPTY_ANSWER_CAVEAT), analysis.caveats());
        assertEquals(SurveyAiAnalysisService.EMPTY_ANSWER_CAVEAT, analysis.markdown());
        assertFalse(visible(analysis).contains("·"), "в UI нет разделителей");
        assertFalse(visible(analysis).contains("["));
    }

    /**
     * Нормальный русский текст с кириллицей, «ё», тире и кавычками доходит до
     * DTO символ в символ: валидация проверяет наличие букв, а не режет
     * не-ASCII.
     */
    @Test
    void russianTextWithYoDashesAndQuotesIsNotDamaged() {
        stubRoleCount(1);
        stubSurveyAndData();

        String summary = "Съешь ещё этих мягких французских булок — да выпей чаю: «ёж» и ёлка в тумане.";
        String dynamics = "Динамика ровная: «ёлочка» росла, к концу окна чуть снизилась.";

        llm.reply = "{\"summary\":\"" + summary + "\",\"dynamics\":\"" + dynamics + "\"}";

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(summary, analysis.summary(), "кириллица, «ё», тире и кавычки не теряются");
        assertEquals(dynamics, analysis.dynamics());
        assertFalse(visible(analysis).contains("\\u"), "юникод-экранирование не остаётся текстом");
    }

    /** Мусор в {@code markdown}: поле пересобирается из проверенных полей. */
    @Test
    void garbageMarkdownIsRebuiltFromFields() {
        stubRoleCount(1);
        stubSurveyAndData();

        String summary = "Ответов мало, но доля завершения высокая — это видно по последним дням.";

        llm.reply = "{\"summary\":\"" + summary + "\","
                + "\"markdown\":\"· : · [ · ] · · · · · · · · · · · · · · · ·\"}";

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE);

        assertEquals(summary, analysis.summary());
        assertTrue(analysis.markdown().contains("## Кратко"), "markdown собирается сервером");
        assertTrue(analysis.markdown().contains(summary));
        assertFalse(analysis.markdown().contains("·"), "мусорный markdown модели не уходит клиенту");
        assertTrue(analysis.caveats().isEmpty(), "разбор есть — отдельного caveat не нужно");
    }

    /**
     * Короткая фраза без букв (или короче порога) не считается разбором:
     * вместо неё — сообщение, а не знаки.
     */
    @Test
    void tooShortOrLetterlessTextIsReplacedWithMessage() {
        SurveyAiAnalysisDto analysis = SurveyAiAnalysisService.parse(
                "{\"summary\":\"...\",\"dynamics\":\":[\"}", "stub-model", null);

        assertEquals("", analysis.summary());
        assertEquals(List.of(SurveyAiAnalysisService.EMPTY_ANSWER_CAVEAT), analysis.caveats());
        assertFalse(visible(analysis).contains("["));
    }

    /**
     * Порог осмысленности: буквы Unicode {@code \p{L}}, их доля и длина.
     * Это единственное место, где решается «показывать или сообщение».
     */
    @Test
    void meaningfulTextRequiresLettersRatioAndLength() {
        assertTrue(SurveyAiAnalysisService.meaningful("Недостаточно данных для разбора."));

        // «ё» — буква: кириллица проверяется как \p{L}, а не по ASCII.
        String russian = "Ёлка растёт у дома: ёж пробежал мимо.";
        assertTrue(SurveyAiAnalysisService.meaningful(russian));
        assertTrue(java.util.regex.Pattern.compile("\\p{L}").matcher(russian).find(),
                "\\p{L} находит кириллицу");

        assertFalse(SurveyAiAnalysisService.meaningful(", · : · , · :[ · , · ]"), "пунктуация — не текст");
        assertFalse(SurveyAiAnalysisService.meaningful("·".repeat(40)), "разделители — не текст");
        assertFalse(SurveyAiAnalysisService.meaningful("Кратко"), "короче порога — не разбор");
        assertFalse(SurveyAiAnalysisService.meaningful(null));
        assertFalse(SurveyAiAnalysisService.meaningful("   "));

        // Букв меньше 30%: знаки препинания перевешивают.
        assertFalse(SurveyAiAnalysisService.meaningful("а" + "- ".repeat(20) + "б"));
    }

    // ── Разбор по одному пациенту ───────────────────────────────────

    /**
     * Пациент чужой: роль кабинета есть, но пациента нет ни в «моих», ни в
     * назначениях/прохождениях врача — 403 «Чужой пациент», модель не
     * вызывается.
     */
    @Test
    void foreignPatientIs403AndLlmIsNotCalled() {
        stubCabinetRole();
        stubPatientExists(1);
        stubPatientAccess(0);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.analyse(ACCOUNT, TEMPLATE, PATIENT_ONE)
        );

        assertEquals(HttpStatus.FORBIDDEN, error.status());
        assertEquals("Чужой пациент", error.message());
        assertTrue(llm.prompts.isEmpty(), "чужого пациента в модель не отправляем");
        assertEquals(0, staffAnalyticsCalls(), "данные всех пациентов даже не читаются");
    }

    /** Несуществующий пациент — 404 «Пациент не найден». */
    @Test
    void unknownPatientIs404() {
        stubCabinetRole();
        stubPatientExists(0);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.analyse(ACCOUNT, TEMPLATE, PATIENT_ONE)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.status());
        assertEquals("Пациент не найден", error.message());
        assertTrue(llm.prompts.isEmpty());
    }

    /** Нет роли — 403 и для разбора по пациенту. */
    @Test
    void patientAnalysisWithoutRoleIs403() {
        stubRoleCount(0);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.analyse(ACCOUNT, TEMPLATE, PATIENT_ONE)
        );

        assertEquals(HttpStatus.FORBIDDEN, error.status());
        assertTrue(llm.prompts.isEmpty());
    }

    /**
     * У пациента нет ответов: сервис отдаёт заранее известную сводку и не
     * тратит платный вызов.
     */
    @Test
    void patientWithoutAnswersGivesSummaryWithoutLlmCall() {
        stubCabinetRole();
        stubPatientExists(1);
        stubPatientAccess(1);
        stubSurveyAndQuestions();

        when(analyticsRepository.findPatientAnswers(TEMPLATE, PATIENT_ONE)).thenReturn(List.of());

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE, PATIENT_ONE);

        assertEquals(SurveyAiAnalysisService.NO_PATIENT_ANSWERS_SUMMARY, analysis.summary());
        assertEquals(SurveyAiAnalysisService.NO_PATIENT_ANSWERS_SUMMARY, analysis.markdown());
        assertEquals(List.of(SurveyAiAnalysisService.NO_ANSWERS_CAVEAT), analysis.caveats());
        assertTrue(llm.prompts.isEmpty(), "без ответов модель не вызывается");
    }

    /** Повторный вызов по тому же пациенту берётся из кэша. */
    @Test
    void patientAnalysisIsCached() {
        stubCabinetRole();
        stubPatientExists(1);
        stubPatientAccess(1);
        stubSurveyAndQuestions();
        stubPatientData(PATIENT_ONE, List.of(
                answer(PATIENT_ONE, 4.0, "2026-11-02"),
                answer(PATIENT_ONE, 6.0, "2026-11-09")
        ));

        service.analyse(ACCOUNT, TEMPLATE, PATIENT_ONE);
        service.analyse(ACCOUNT, TEMPLATE, PATIENT_ONE);

        assertEquals(1, llm.prompts.size(), "модель вызвана один раз");
    }

    /**
     * Ключ кэша включает {@code patientId}: разборы двух пациентов — разные
     * результаты и два вызова модели.
     */
    @Test
    void cacheKeyIncludesPatientId() {
        stubCabinetRole();
        stubPatientExists(1);
        stubPatientAccess(1);
        stubSurveyAndQuestions();

        stubPatientData(PATIENT_ONE, List.of(
                answer(PATIENT_ONE, 4.0, "2026-11-02"),
                answer(PATIENT_ONE, 6.0, "2026-11-09")
        ));

        stubPatientData(PATIENT_TWO, List.of(
                new SurveyAnalyticsRepository.PatientAnswerRow(
                        PATIENT_TWO,
                        QUESTION_ID,
                        "number",
                        null,
                        9.9,
                        null,
                        LocalDate.of(2026, 11, 5).atTime(12, 0)
                                .atOffset(java.time.ZoneOffset.UTC))
        ));

        service.analyse(ACCOUNT, TEMPLATE, PATIENT_ONE);
        service.analyse(ACCOUNT, TEMPLATE, PATIENT_TWO);

        assertEquals(2, llm.prompts.size(), "разные пациенты — разные записи кэша");
        assertTrue(llm.prompts.get(1).contains("9.9"), "второй промпт — по второму пациенту");
        assertFalse(llm.prompts.get(0).contains("9.9"), "чужие ответы в первый не попали");
    }

    /** Общий разбор и разбор пациента — разные записи кэша. */
    @Test
    void generalAndPatientAnalysesDoNotShareCache() {
        stubCabinetRole();
        stubPatientExists(1);
        stubPatientAccess(1);
        stubSurveyAndData();
        stubPatientData(PATIENT_ONE, List.of(
                answer(PATIENT_ONE, 4.0, "2026-11-02"),
                answer(PATIENT_ONE, 6.0, "2026-11-09")
        ));

        service.analyse(ACCOUNT, TEMPLATE);
        service.analyse(ACCOUNT, TEMPLATE, PATIENT_ONE);

        assertEquals(2, llm.prompts.size());
        assertTrue(llm.prompts.get(1).contains("Пациент: возраст"),
                "второй промпт — разбор по пациенту");
    }

    /**
     * Промпт по пациенту: только этот пациент, его профиль без контактов,
     * без агрегатов по всем респондентам.
     */
    @Test
    void patientPromptContainsThisPatientOnlyAndNoContacts() {
        stubCabinetRole();
        stubPatientExists(1);
        stubPatientAccess(1);
        stubSurveyAndQuestions();
        stubPatientData(PATIENT_ONE, List.of(
                answer(PATIENT_ONE, 4.0, "2026-11-02"),
                answer(PATIENT_ONE, 6.0, "2026-11-09")
        ));

        service.analyse(ACCOUNT, TEMPLATE, PATIENT_ONE);

        String prompt = llm.lastPrompt();

        assertTrue(prompt.startsWith(PatientAiPromptBuilder.SYSTEM_INSTRUCTION));
        assertTrue(prompt.contains("Пациент: возраст 25, заболевания: гипертония"),
                "заголовок контекста: возраст и заболевания");
        assertTrue(prompt.contains("ОБЪЁМ ДАННЫХ (только этот пациент)"));
        assertTrue(prompt.contains("ответов: 2"));

        // Данные других пациентов и их агрегаты в промпт не попадают.
        assertTrue(prompt.contains("ПАЦИЕНТ (данные этого пациента"));
        assertFalse(prompt.contains("Опрошено пациентов"),
                "общих агрегатов по всем пациентам в разборе одного нет");
        assertFalse(prompt.contains("уникальных респондентов"));
        assertFalse(prompt.contains(PATIENT_TWO.toString()), "идентификаторов пациентов нет");

        // Контактов и свободного текста профиля нет.
        assertFalse(prompt.contains("пенициллин"), "текст аллергий не уходит");
        assertFalse(prompt.contains(CONTACT), "свободный текст ответа не уходит");
        assertEquals(0, staffAnalyticsCalls(), "аналитика по всем не собирается");
        verify(dynamicsService, never()).build(any(), anyInt());
    }

    /**
     * Свободный текст ответа пациента не попадает в промпт ни как ответ, ни
     * как «распределение».
     */
    @Test
    void freeTextAnswerIsNotPassedToPatientPrompt() {
        stubCabinetRole();
        stubPatientExists(1);
        stubPatientAccess(1);
        stubSurveyAndQuestions();

        when(analyticsRepository.findPatientAnswers(TEMPLATE, PATIENT_ONE)).thenReturn(List.of(
                new SurveyAnalyticsRepository.PatientAnswerRow(
                        PATIENT_ONE,
                        QUESTION_ID,
                        "text",
                        CONTACT,
                        null,
                        null,
                        LocalDate.of(2026, 11, 2).atTime(12, 0)
                                .atOffset(java.time.ZoneOffset.UTC))
        ));

        service.analyse(ACCOUNT, TEMPLATE, PATIENT_ONE);

        assertFalse(llm.lastPrompt().contains(CONTACT),
                "свободный ответ не уходит в модель");
    }

    /**
     * Разбор по пациенту без модели: числа из его фактов, пометка об
     * автоматическом разборе и ни одного персонального данного.
     */
    @Test
    void patientFallbackIsBuiltFromFactsWithoutPersonalData() {
        stubCabinetRole();
        stubPatientExists(1);
        stubPatientAccess(1);
        stubSurveyAndQuestions();
        stubPatientData(PATIENT_ONE, List.of(
                answer(PATIENT_ONE, 4.0, "2026-11-02"),
                answer(PATIENT_ONE, 6.0, "2026-11-09")
        ));

        llm.reply = "";

        SurveyAiAnalysisDto analysis = service.analyse(ACCOUNT, TEMPLATE, PATIENT_ONE);

        assertEquals(2, llm.prompts.size(), "по пациенту тоже ровно один повтор");

        assertTrue(analysis.summary().startsWith("За "),
                "сводка начинается с периода: " + analysis.summary());
        assertTrue(analysis.summary().contains("ответов 2"), "число ответов в сводке");
        assertTrue(analysis.summary().contains("Среднее по «Как вы себя чувствуете?» — 5"),
                "среднее по вопросу в сводке: " + analysis.summary());
        assertEquals(SurveyAiFallbackBuilder.AUTO_CAVEAT, analysis.caveats().get(0));
        assertTrue(analysis.markdown().contains("Сформировано автоматически"),
                "пометка видна и в markdown");

        String visible = visible(analysis);

        assertFalse(visible.contains("Модель вернула пустой ответ"));
        assertFalse(visible.contains(CONTACT), "свободного текста ответа нет");
        assertFalse(visible.contains("пенициллин"), "текст аллергий не попадает");
        assertFalse(visible.contains(PATIENT_TWO.toString()), "идентификаторов пациентов нет");
        assertFalse(visible.contains(YOUNG_BIRTHDAY.toString()), "даты рождения нет");
    }

    /** Роль кабинета есть; запросы пациента различаются по тексту SQL. */
    private void stubCabinetRole() {
        when(jdbc.queryForObject(contains("account_roles"), eq(Integer.class), any()))
                .thenReturn(1);
    }

    /** Существует ли строка {@code users.users} с таким id. */
    private void stubPatientExists(int count) {
        when(jdbc.queryForObject(contains("FROM users.users"), eq(Integer.class), any()))
                .thenReturn(count);
    }

    /**
     * Доступ врача к пациенту (миграция 44): только подтверждённая связь.
     * Назначение и прохождение доступа больше не дают, поэтому запрос теперь
     * один — «clinician_patients + status = 'accepted'», без UNION.
     */
    private void stubPatientAccess(int count) {
        when(jdbc.queryForObject(
                contains("users.clinician_patients"),
                eq(Integer.class),
                any(), any()))
                .thenReturn(count);
    }

    /** Опрос и его вопросы — без аналитики использования (она тут не нужна). */
    private void stubSurveyAndQuestions() {

        when(usageRepository.findSurvey(TEMPLATE)).thenReturn(Optional.of(new SurveyRow(
                TEMPLATE,
                "Тестовый опрос",
                123456,
                "closed",
                false,
                VERSION,
                1,
                "patient",
                "Опрос про самочувствие",
                "Отвечайте честно"
        )));

        when(analyticsRepository.findQuestions(VERSION)).thenReturn(List.of(
                new SurveyAnalyticsRepository.QuestionRow(
                        QUESTION_ID, "Q3", 1, "Как вы себя чувствуете?", "scale")
        ));
    }

    /** Ответы, профиль и заболевания одного пациента. */
    private void stubPatientData(
            UUID patientId,
            List<SurveyAnalyticsRepository.PatientAnswerRow> answers
    ) {

        when(analyticsRepository.findPatientAnswers(TEMPLATE, patientId)).thenReturn(answers);

        when(analyticsRepository.findPatientInstances(TEMPLATE, patientId)).thenReturn(List.of(
                new SurveyAnalyticsRepository.PatientInstanceRow(
                        UUID.randomUUID(), VERSION, "completed", 1, 1,
                        LocalDate.of(2026, 11, 2).atTime(9, 0)
                                .atOffset(java.time.ZoneOffset.UTC),
                        LocalDate.of(2026, 11, 2).atTime(9, 5)
                                .atOffset(java.time.ZoneOffset.UTC))
        ));

        when(analyticsRepository.findPatientBirthday(patientId)).thenReturn(Optional.of(
                new SurveyAnalyticsRepository.PatientBirthdayRow(patientId, YOUNG_BIRTHDAY)));

        when(analyticsRepository.findPatientProfile(patientId)).thenReturn(Optional.of(
                new SurveyAnalyticsRepository.PatientProfileRow(
                        patientId, "25", "Москва", "пенициллин", null)));

        when(analyticsRepository.findPatientDiseaseRows(patientId)).thenReturn(List.of(
                new SurveyAnalyticsRepository.PatientDiseaseRow(patientId, "Гипертония")));
    }

    // ── Служебное ───────────────────────────────────────────────────

    /** Всё, что панель показывает текстом: сводка, markdown и списки. */
    private static String visible(SurveyAiAnalysisDto analysis) {
        return String.join("\n",
                analysis.summary() == null ? "" : analysis.summary(),
                analysis.markdown() == null ? "" : analysis.markdown(),
                String.join("\n", analysis.patterns()),
                String.join("\n", analysis.correlations()),
                String.join("\n", analysis.caveats()));
    }

    /** Сколько раз сервис аналитики спрашивали за тест. */
    private long staffAnalyticsCalls() {
        return org.mockito.Mockito.mockingDetails(usageAnalytics)
                .getInvocations()
                .stream()
                .filter(invocation -> "staffAnalytics".equals(invocation.getMethod().getName()))
                .count();
    }

    private void stubRoleCount(int count) {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(count);
    }

    private void stubSurveyAndData() {

        when(usageRepository.findSurvey(TEMPLATE)).thenReturn(Optional.of(new SurveyRow(
                TEMPLATE,
                "Тестовый опрос",
                123456,
                "closed",
                false,
                VERSION,
                1,
                "patient",
                "Опрос про самочувствие",
                "Отвечайте честно"
        )));

        when(usageAnalytics.staffAnalytics(TEMPLATE)).thenReturn(usage());
        when(dynamicsService.build(any(), anyInt())).thenReturn(numericDynamics());

        when(analyticsRepository.findQuestions(VERSION)).thenReturn(List.of(
                new SurveyAnalyticsRepository.QuestionRow(
                        QUESTION_ID, "Q3", 1, "Как вы себя чувствуете?", "scale")
        ));

        when(analyticsRepository.findPatientBirthdays(TEMPLATE)).thenReturn(List.of(
                new SurveyAnalyticsRepository.PatientBirthdayRow(PATIENT_ONE, YOUNG_BIRTHDAY),
                new SurveyAnalyticsRepository.PatientBirthdayRow(PATIENT_TWO, OLD_BIRTHDAY)
        ));

        // Профиль: возраст открытым текстом и «заполненные» поля. Шифрование
        // проверяется в PatientAggregatorTest, здесь — сборка промпта.
        when(analyticsRepository.findPatientProfiles(TEMPLATE)).thenReturn(List.of(
                new SurveyAnalyticsRepository.PatientProfileRow(PATIENT_ONE, "25", "Москва", null, null),
                new SurveyAnalyticsRepository.PatientProfileRow(PATIENT_TWO, "75", null, "пенициллин", null)
        ));

        // Заболевания хранятся открытым текстом в этом тесте: шифрование —
        // забота CryptoService, а здесь проверяется агрегат.
        when(analyticsRepository.findPatientDiseases(TEMPLATE)).thenReturn(List.of(
                new SurveyAnalyticsRepository.PatientDiseaseRow(PATIENT_ONE, "Гипертония"),
                new SurveyAnalyticsRepository.PatientDiseaseRow(PATIENT_TWO, "гипертония "),
                new SurveyAnalyticsRepository.PatientDiseaseRow(PATIENT_TWO, "Диабет 2 типа")
        ));

        /*
         * Ответы с пациентом — источник полупериодов и связей. Период
         * 2–10 ноября: первая половина 3.5 (2 ответа), вторая 5.5 (2 ответа),
         * то есть в промпте появляется «среднее 3.5 → 5.5».
         */
        when(analyticsRepository.findPatientAnswers(TEMPLATE)).thenReturn(List.of(
                answer(PATIENT_ONE, 3.0, "2026-11-02"),
                answer(PATIENT_TWO, 4.0, "2026-11-03"),
                answer(PATIENT_ONE, 5.0, "2026-11-09"),
                answer(PATIENT_TWO, 6.0, "2026-11-10")
        ));
    }

    /** Ответ на вопрос-шкалу: число и время ответа, без текста. */
    private static SurveyAnalyticsRepository.PatientAnswerRow answer(
            UUID patientId,
            double value,
            String day
    ) {
        return new SurveyAnalyticsRepository.PatientAnswerRow(
                patientId,
                QUESTION_ID,
                "number",
                null,
                value,
                null,
                LocalDate.parse(day).atTime(12, 0).atOffset(java.time.ZoneOffset.UTC)
        );
    }

    private static SurveyUsageAnalyticsDto usage() {
        return new SurveyUsageAnalyticsDto(
                new SurveyUsageAnalyticsDto.Survey(
                        TEMPLATE, "Тестовый опрос", 123456, "closed", "published", "patient", 1),
                new SurveyUsageAnalyticsDto.Totals(2, 2, 4, 3, 0.75, 0.9, null),
                List.of(new SurveyUsageAnalyticsDto.RespondentUsage("patient", 4, 3)),
                List.of(
                        new SurveyUsageAnalyticsDto.TimelinePoint("2026-01-14", 1, 1),
                        new SurveyUsageAnalyticsDto.TimelinePoint("2026-01-15", 2, 1)
                ),
                List.of(
                        new SurveyUsageAnalyticsDto.QuestionUsage(
                                QUESTION_ID, 1, "Как вы себя чувствуете?", "choice", 4,
                                List.of(
                                        new SurveyUsageAnalyticsDto.DistributionEntry("Да", 3, 75),
                                        new SurveyUsageAnalyticsDto.DistributionEntry("Нет", 1, 25)
                                ),
                                null, null),
                        new SurveyUsageAnalyticsDto.QuestionUsage(
                                QUESTION_ID, 2, "Как вы себя чувствуете?", "scale", 4,
                                null,
                                new SurveyUsageAnalyticsDto.QuestionStats(3.5, 3.5, 3, 4, 4),
                                null)
                )
        );
    }

    /** Та же аналитика, но ни одного ответа: вопросы с нулём отвеченных. */    private static SurveyUsageAnalyticsDto usageWithoutAnswers() {
        SurveyUsageAnalyticsDto base = usage();

        return new SurveyUsageAnalyticsDto(
                base.survey(),
                new SurveyUsageAnalyticsDto.Totals(0, 0, 0, 0, 0, 0, null),
                List.of(),
                base.timeline(),
                List.of(
                        new SurveyUsageAnalyticsDto.QuestionUsage(
                                QUESTION_ID, 1, "Как вы себя чувствуете?", "choice", 0,
                                List.of(), null, null),
                        new SurveyUsageAnalyticsDto.QuestionUsage(
                                QUESTION_ID, 2, "Как вы себя чувствуете?", "scale", 0,
                                null, null, null)
                )
        );
    }

    /** Та же аналитика, но у текстового вопроса есть свободные ответы. */
    private static SurveyUsageAnalyticsDto usageWithFreeText(String freeText) {
        SurveyUsageAnalyticsDto base = usage();

        return new SurveyUsageAnalyticsDto(
                base.survey(),
                base.totals(),
                base.byRespondent(),
                base.timeline(),
                List.of(
                        base.questions().get(0),
                        base.questions().get(1),
                        new SurveyUsageAnalyticsDto.QuestionUsage(
                                QUESTION_ID, 3, "Комментарий", "text", 1,
                                null, null, List.of(freeText))
                )
        );
    }

    private static QuestionDynamicsDto numericDynamics() {
        return new QuestionDynamicsDto(
                "Q3",
                30,
                List.of(
                        new QuestionDynamicsDto.Bucket("2026-01-14", 1, 3.0),
                        new QuestionDynamicsDto.Bucket("2026-01-15", 2, 4.0)
                ),
                SurveyUsageDynamicsService.KIND_SCALE,
                List.of()
        );
    }

    /** Динамика вопроса с вариантами: «Да» и «Нет» за один день. */
    private static QuestionDynamicsDto choiceDynamics() {
        return new QuestionDynamicsDto(
                "Q1",
                30,
                List.of(new QuestionDynamicsDto.Bucket("2026-11-02", 3, null)),
                SurveyUsageDynamicsService.KIND_YES_NO,
                List.of(
                        new QuestionDynamicsDto.Series("Да", List.of(
                                new QuestionDynamicsDto.Point("2026-11-02", 2))),
                        new QuestionDynamicsDto.Series("Нет", List.of(
                                new QuestionDynamicsDto.Point("2026-11-02", 1)))
                )
        );
    }

    /**
     * Аналитика «большого» опроса: двенадцать вопросов с длинными текстами и
     * распределениями. Нужна, чтобы полный промпт вышел за бюджет.
     */
    private static SurveyUsageAnalyticsDto usageWithManyQuestions() {

        SurveyUsageAnalyticsDto base = usage();

        List<SurveyUsageAnalyticsDto.QuestionUsage> questions = new ArrayList<>();

        for (int index = 1; index <= 12; index++) {

            List<SurveyUsageAnalyticsDto.DistributionEntry> distribution = new ArrayList<>();

            for (int option = 1; option <= 8; option++) {
                distribution.add(new SurveyUsageAnalyticsDto.DistributionEntry(
                        "Вариант ответа " + option + " на вопрос " + index
                                + " с длинной подписью, как в анкете",
                        4 - (option % 3),
                        12.5));
            }

            questions.add(new SurveyUsageAnalyticsDto.QuestionUsage(
                    QUESTION_ID,
                    index,
                    "Вопрос номер " + index + ": как вы оцениваете своё состояние "
                            + "за последнюю неделю по этой шкале, подробно и с уточнениями",
                    "choice",
                    4,
                    distribution,
                    new SurveyUsageAnalyticsDto.QuestionStats(3.5, 3.5, 2, 5, 4),
                    null));
        }

        return new SurveyUsageAnalyticsDto(
                base.survey(),
                base.totals(),
                base.byRespondent(),
                base.timeline(),
                questions
        );
    }

    /** Длинный ряд динамики: тридцать дней с ответами по одному вопросу. */
    private static QuestionDynamicsDto longNumericDynamics() {

        List<QuestionDynamicsDto.Bucket> buckets = new ArrayList<>();

        for (int day = 1; day <= 30; day++) {
            buckets.add(new QuestionDynamicsDto.Bucket(
                    String.format("2026-10-%02d", day), 2, 2.0 + day % 5));
        }

        return new QuestionDynamicsDto(
                "Q3",
                30,
                buckets,
                SurveyUsageDynamicsService.KIND_SCALE,
                List.of()
        );
    }

    /**
     * LLM-стаб: запоминает промпты, отдаёт заданный ответ.
     *
     * <p>Ответ по умолчанию — осмысленный JSON: большинство тестов проверяют
     * промпт или кэш, и им не нужен повтор из-за «пустого» ответа. Очередь
     * {@link #replies} задаёт разные ответы на разные вызовы — так
     * проверяется повтор с упрощённым промптом.
     */
    private static final class RecordingLlm extends LLMService {

        private final List<String> prompts = new ArrayList<>();
        private final List<String> replies = new ArrayList<>();
        private int calls;
        private String reply = "{\"summary\":\"За период 4 ответа, среднее 3.5 из 5.\","
                + "\"patterns\":[\"Рост числа ответов к концу периода\"]}";
        private RuntimeException failure;

        private RecordingLlm() {
            super(null);
        }

        @Override
        public String chatToLLM(String prompt) {
            prompts.add(prompt);

            if (failure != null) {
                throw failure;
            }

            if (!replies.isEmpty()) {
                int index = Math.min(calls, replies.size() - 1);
                calls++;
                return replies.get(index);
            }

            return reply;
        }

        @Override
        public String modelName() {
            return "stub-model";
        }

        private String lastPrompt() {
            return prompts.get(prompts.size() - 1);
        }
    }
}
