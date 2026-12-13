package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Настройки адаптивного режима (миграция 35): значения по умолчанию, разбор
 * payload конструктора и проверка диапазонов.
 *
 * <p>Правило важное для безопасности поведения: отсутствие ключей в payload —
 * это НЕ «сбросить настройку», а «оставить как есть». Иначе клиент, ещё не
 * знающий о режиме, при каждом сохранении выключал бы настройку врача.
 */
class SurveyRepeatSettingsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** По умолчанию режим выключен — поведение до миграции. */
    @Test
    void defaultIsStandardMode() {

        SurveyRepeatSettings settings = SurveyRepeatSettings.DEFAULT;

        assertEquals("standard", settings.mode());
        assertEquals(7, settings.cycleDays());
        assertEquals(50, settings.lowScorePercent());
        assertFalse(settings.adaptive());
    }

    /** Плоские ключи payload: их проще прислать совместимому клиенту. */
    @Test
    void flatMetaKeysAreRead() throws Exception {

        SurveyRepeatSettings settings = SurveyRepeatSettings.fromMeta(
                meta("""
                        {"repeatMode":"adaptive","repeatCycleDays":30,"repeatLowScorePercent":40}
                        """),
                SurveyRepeatSettings.DEFAULT
        );

        assertTrue(settings.adaptive());
        assertEquals(30, settings.cycleDays());
        assertEquals(40, settings.lowScorePercent());
    }

    /** Объект {@code meta.repeat} — второй поддерживаемый формат. */
    @Test
    void repeatObjectIsRead() throws Exception {

        SurveyRepeatSettings settings = SurveyRepeatSettings.fromMeta(
                meta("""
                        {"repeat":{"mode":"adaptive","cycleDays":"14","lowScorePercent":"60"}}
                        """),
                SurveyRepeatSettings.DEFAULT
        );

        assertTrue(settings.adaptive());
        assertEquals(14, settings.cycleDays());
        assertEquals(60, settings.lowScorePercent());
    }

    /** Плоский ключ главнее объекта (порядок разбора документирован). */
    @Test
    void flatKeysWinOverRepeatObject() throws Exception {

        SurveyRepeatSettings settings = SurveyRepeatSettings.fromMeta(
                meta("""
                        {"repeat":{"mode":"standard","cycleDays":30},
                         "repeatMode":"adaptive","repeatCycleDays":3}
                        """),
                SurveyRepeatSettings.DEFAULT
        );

        assertTrue(settings.adaptive());
        assertEquals(3, settings.cycleDays());
    }

    /** Отсутствующие поля берутся из fallback — сохранение не сбрасывает настройку. */
    @Test
    void missingFieldsKeepFallback() throws Exception {

        SurveyRepeatSettings fallback = new SurveyRepeatSettings("adaptive", 30, 40);

        // Ни одного ключа режима: остаются текущие значения шаблона.
        assertEquals(fallback, SurveyRepeatSettings.fromMeta(meta("{\"title\":\"Опрос\"}"), fallback));

        // Прислан только период — остальные поля по-прежнему из fallback.
        assertEquals(
                new SurveyRepeatSettings("adaptive", 3, 40),
                SurveyRepeatSettings.fromMeta(meta("{\"repeatCycleDays\":3}"), fallback)
        );
    }

    /** Наличие любого ключа режима — сигнал «настройка прислана». */
    @Test
    void presentDetectsAnyRepeatKey() throws Exception {

        assertFalse(SurveyRepeatSettings.present(meta("{\"title\":\"Опрос\"}")));
        assertFalse(SurveyRepeatSettings.present(null));
        assertTrue(SurveyRepeatSettings.present(meta("{\"repeatMode\":\"adaptive\"}")));
        assertTrue(SurveyRepeatSettings.present(meta("{\"repeat\":{}}")));
    }

    /** Неизвестный режим — 400: иначе опрос сохранился бы с неработающей настройкой. */
    @Test
    void unknownModeIs400() throws Exception {

        ApiException e = assertThrows(
                ApiException.class,
                () -> SurveyRepeatSettings.fromMeta(meta("{\"repeatMode\":\"sometimes\"}"),
                        SurveyRepeatSettings.DEFAULT)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertTrue(e.message().contains("Неизвестный режим"), e.message());
    }

    /** Период вне 1..365 и порог вне 1..100 — 400. */
    @Test
    void cycleAndPercentAreValidated() throws Exception {

        assertEquals(
                HttpStatus.BAD_REQUEST,
                assertThrows(ApiException.class, () -> SurveyRepeatSettings.fromMeta(
                        meta("{\"repeatCycleDays\":0}"), SurveyRepeatSettings.DEFAULT)).status()
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                assertThrows(ApiException.class, () -> SurveyRepeatSettings.fromMeta(
                        meta("{\"repeatCycleDays\":366}"), SurveyRepeatSettings.DEFAULT)).status()
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                assertThrows(ApiException.class, () -> SurveyRepeatSettings.fromMeta(
                        meta("{\"repeatLowScorePercent\":0}"), SurveyRepeatSettings.DEFAULT)).status()
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                assertThrows(ApiException.class, () -> SurveyRepeatSettings.fromMeta(
                        meta("{\"repeatLowScorePercent\":101}"), SurveyRepeatSettings.DEFAULT)).status()
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                assertThrows(ApiException.class, () -> SurveyRepeatSettings.fromMeta(
                        meta("{\"repeatCycleDays\":\"неделя\"}"), SurveyRepeatSettings.DEFAULT)).status()
        );
    }

    /**
     * Битые значения в БД (ручная правка в обход CHECK) не ломают создание
     * прохождения: чтение возвращает значения по умолчанию.
     */
    @Test
    void brokenDatabaseValuesFallBackToDefaults() {

        SurveyRepeatSettings broken = SurveyRepeatSettings.of("иное", 0, 500);

        assertEquals("standard", broken.mode());
        assertEquals(7, broken.cycleDays());
        assertEquals(50, broken.lowScorePercent());

        assertTrue(SurveyRepeatSettings.of("ADAPTIVE ", 30, 40).adaptive());
    }

    // ── Абсолютный порог (миграция 38) ──────────────────────────────

    /**
     * По умолчанию абсолютного порога нет — режим процентов. Это важно:
     * у всех шаблонов, созданных до миграции 38, в колонке {@code null}, и
     * состав их повторных прохождений меняться не должен.
     */
    @Test
    void absoluteThresholdIsNullByDefault() {

        assertNull(SurveyRepeatSettings.DEFAULT.lowScoreAbsolute());
        assertFalse(SurveyRepeatSettings.DEFAULT.absoluteThreshold());

        SurveyRepeatSettings fromDatabase = SurveyRepeatSettings.of("adaptive", 7, 50, null);

        assertNull(fromDatabase.lowScoreAbsolute());
        assertFalse(fromDatabase.absoluteThreshold());
        assertEquals(50, fromDatabase.lowScorePercent());

        // Короткая форма конструктора (без миграции 38) — тоже проценты.
        assertFalse(new SurveyRepeatSettings("adaptive", 7, 50).absoluteThreshold());
    }

    /** Плоский ключ {@code repeatLowScoreAbsolute} читается числом и строкой. */
    @Test
    void absoluteThresholdIsReadFromFlatKey() throws Exception {

        SurveyRepeatSettings number = SurveyRepeatSettings.fromMeta(
                meta("""
                        {"repeatMode":"adaptive","repeatCycleDays":30,
                         "repeatLowScorePercent":40,"repeatLowScoreAbsolute":3}
                        """),
                SurveyRepeatSettings.DEFAULT
        );

        assertEquals(3, number.lowScoreAbsolute());
        assertTrue(number.absoluteThreshold());
        // Процент остаётся в настройках, но при отборе игнорируется: он нужен,
        // если абсолютный порог потом очистят.
        assertEquals(40, number.lowScorePercent());
        assertEquals(30, number.cycleDays());

        assertEquals(1000, SurveyRepeatSettings.fromMeta(
                meta("{\"repeatLowScoreAbsolute\":\"1000\"}"),
                SurveyRepeatSettings.DEFAULT
        ).lowScoreAbsolute());

        assertEquals(0, SurveyRepeatSettings.fromMeta(
                meta("{\"repeatLowScoreAbsolute\":0}"),
                SurveyRepeatSettings.DEFAULT
        ).lowScoreAbsolute());
    }

    /** Объект {@code meta.repeat.lowScoreAbsolute} — второй формат, плоский главнее. */
    @Test
    void absoluteThresholdIsReadFromRepeatObject() throws Exception {

        assertEquals(3, SurveyRepeatSettings.fromMeta(
                meta("{\"repeat\":{\"mode\":\"adaptive\",\"lowScoreAbsolute\":3}}"),
                SurveyRepeatSettings.DEFAULT
        ).lowScoreAbsolute());

        assertEquals(4, SurveyRepeatSettings.fromMeta(
                meta("""
                        {"repeat":{"lowScoreAbsolute":3},"repeatLowScoreAbsolute":4}
                        """),
                SurveyRepeatSettings.DEFAULT
        ).lowScoreAbsolute());
    }

    /** Ключа нет — остаётся значение шаблона (сохранение не сбрасывает порог). */
    @Test
    void missingAbsoluteThresholdKeepsFallback() throws Exception {

        SurveyRepeatSettings fallback = new SurveyRepeatSettings("adaptive", 30, 40, 3);

        assertEquals(fallback, SurveyRepeatSettings.fromMeta(
                meta("{\"repeatMode\":\"adaptive\",\"repeatCycleDays\":30,\"repeatLowScorePercent\":40}"),
                fallback
        ));

        // Меняется только цикл — абсолютный порог остаётся прежним.
        assertEquals(
                new SurveyRepeatSettings("adaptive", 3, 40, 3),
                SurveyRepeatSettings.fromMeta(meta("{\"repeatCycleDays\":3}"), fallback)
        );
    }

    /**
     * Явный {@code null} очищает абсолютный порог: опрос возвращается к
     * процентам. Это единственный способ «выключить» настройку, поэтому он
     * не должен читаться как «ключа не было».
     */
    @Test
    void explicitNullClearsAbsoluteThreshold() throws Exception {

        SurveyRepeatSettings fallback = new SurveyRepeatSettings("adaptive", 30, 40, 3);

        SurveyRepeatSettings cleared = SurveyRepeatSettings.fromMeta(
                meta("{\"repeatLowScoreAbsolute\":null}"), fallback);

        assertNull(cleared.lowScoreAbsolute());
        assertFalse(cleared.absoluteThreshold());
        assertEquals(40, cleared.lowScorePercent());
        assertEquals(30, cleared.cycleDays());

        // В объекте meta.repeat — то же.
        assertNull(SurveyRepeatSettings.fromMeta(
                meta("{\"repeat\":{\"lowScoreAbsolute\":null}}"), fallback
        ).lowScoreAbsolute());
    }

    /** Наличие абсолютного порога (даже null) — сигнал «настройка прислана». */
    @Test
    void absoluteThresholdCountsAsPresent() throws Exception {

        assertTrue(SurveyRepeatSettings.present(meta("{\"repeatLowScoreAbsolute\":3}")));
        assertTrue(SurveyRepeatSettings.present(meta("{\"repeatLowScoreAbsolute\":null}")));
        assertTrue(SurveyRepeatSettings.present(meta("{\"repeat\":{\"lowScoreAbsolute\":3}}")));

        assertTrue(SurveyRepeatSettings.absoluteSpecified(meta("{\"repeatLowScoreAbsolute\":3}")));
        assertTrue(SurveyRepeatSettings.absoluteSpecified(meta("{\"repeatLowScoreAbsolute\":null}")));
        assertTrue(SurveyRepeatSettings.absoluteSpecified(
                meta("{\"repeat\":{\"lowScoreAbsolute\":3}}")));

        assertFalse(SurveyRepeatSettings.absoluteSpecified(meta("{\"repeatMode\":\"adaptive\"}")));
        assertFalse(SurveyRepeatSettings.absoluteSpecified(null));
    }

    /**
     * Границы абсолютного порога: 0 и 1000 включительно; −1, 1001, пустая
     * строка, дробь и текст — {@code 400}. Пустое значение не считается
     * «сбросом»: для сброса клиент присылает именно {@code null}.
     */
    @Test
    void absoluteThresholdBoundsAreValidated() throws Exception {

        assertEquals(0, SurveyRepeatSettings.fromMeta(
                meta("{\"repeatLowScoreAbsolute\":0}"), SurveyRepeatSettings.DEFAULT
        ).lowScoreAbsolute());
        assertEquals(1000, SurveyRepeatSettings.fromMeta(
                meta("{\"repeatLowScoreAbsolute\":1000}"), SurveyRepeatSettings.DEFAULT
        ).lowScoreAbsolute());

        for (String json : new String[]{
                "{\"repeatLowScoreAbsolute\":-1}",
                "{\"repeatLowScoreAbsolute\":1001}",
                "{\"repeatLowScoreAbsolute\":100000}",
                "{\"repeatLowScoreAbsolute\":\"\"}",
                "{\"repeatLowScoreAbsolute\":\"  \"}",
                "{\"repeatLowScoreAbsolute\":\"abc\"}",
                "{\"repeatLowScoreAbsolute\":2.5}",
                "{\"repeatLowScoreAbsolute\":true}",
                "{\"repeatLowScoreAbsolute\":[3]}"
        }) {
            ApiException e = assertThrows(
                    ApiException.class,
                    () -> SurveyRepeatSettings.fromMeta(meta(json), SurveyRepeatSettings.DEFAULT),
                    json
            );

            assertEquals(HttpStatus.BAD_REQUEST, e.status(), json);
            assertTrue(e.message().contains("repeat_low_score_absolute"), e.message());
        }
    }

    /** Отрицательный порог в объекте {@code meta.repeat} — тоже 400. */
    @Test
    void negativeAbsoluteInRepeatObjectIs400() throws Exception {

        assertEquals(
                HttpStatus.BAD_REQUEST,
                assertThrows(ApiException.class, () -> SurveyRepeatSettings.fromMeta(
                        meta("{\"repeat\":{\"lowScoreAbsolute\":-3}}"),
                        SurveyRepeatSettings.DEFAULT)).status()
        );
    }

    /**
     * Битое значение абсолютного порога в БД (ручная правка в обход CHECK)
     * читается как {@code null} — режим процентов. Создание прохождения из-за
     * настройки падать не должно.
     */
    @Test
    void brokenAbsoluteInDatabaseFallsBackToPercentMode() {

        assertNull(SurveyRepeatSettings.of("adaptive", 7, 50, 1001).lowScoreAbsolute());
        assertNull(SurveyRepeatSettings.of("adaptive", 7, 50, -5).lowScoreAbsolute());
        assertEquals(0, SurveyRepeatSettings.of("adaptive", 7, 50, 0).lowScoreAbsolute());
        assertEquals(1000, SurveyRepeatSettings.of("adaptive", 7, 50, 1000).lowScoreAbsolute());
    }

    /**
     * v255: порог у вопроса — правильные значения проходят проверку:
     * процент 1..100, абсолютный балл 0..1000, режим без числа, отсутствие
     * порога и legacy-определение без режима с 0 %.
     */
    @Test
    void questionThresholdsValidValuesPass() throws Exception {

        for (String json : new String[]{
                "{\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":40}",
                "{\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":1}",
                "{\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":100}",
                "{\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":0}",
                "{\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":3}",
                "{\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":1000}",
                "{\"repeatThresholdMode\":\"absolute\"}",
                "{\"repeatThresholdMode\":\"percent\"}",
                "{\"repeatThreshold\":40}",
                "{\"repeatThreshold\":0}",
                "{\"repeatThreshold\":\"40\"}",
                "{\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":\" 75 \"}",
                "{}"
        }) {
            SurveyRepeatSettings.validateQuestionThresholds(survey(json));
        }

        // Нет массива вопросов — проверять нечего.
        SurveyRepeatSettings.validateQuestionThresholds(meta("{\"title\":\"Опрос\"}"));
        SurveyRepeatSettings.validateQuestionThresholds(null);
    }

    /**
     * Некорректный тип порога или значение — {@code 400} с номером вопроса:
     * иначе опрос сохранился бы с настройкой, которая никогда не сработает.
     */
    @Test
    void invalidQuestionThresholdsAre400() throws Exception {

        for (String json : new String[]{
                "{\"repeatThresholdMode\":\"sometimes\",\"repeatThreshold\":40}",
                "{\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":0}",
                "{\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":-1}",
                "{\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":101}",
                "{\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":2.5}",
                "{\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":\"abc\"}",
                "{\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":-1}",
                "{\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":1001}",
                "{\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":\"abc\"}",
                "{\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":true}",
                "{\"repeatThreshold\":150}",
                "{\"repeatThreshold\":-3}",
                "{\"repeatThreshold\":\"abc\"}",
                "{\"repeatThreshold\":2.5}"
        }) {
            ApiException e = assertThrows(
                    ApiException.class,
                    () -> SurveyRepeatSettings.validateQuestionThresholds(survey(json)),
                    json
            );

            assertEquals(HttpStatus.BAD_REQUEST, e.status(), json);
            assertTrue(e.message().contains("вопроса №1"), e.message());
            assertTrue(e.message().contains("repeatThreshold"), e.message());
        }
    }

    /** Номер вопроса в тексте ошибки — порядковый, с единицы. */
    @Test
    void invalidQuestionThresholdReportsQuestionNumber() throws Exception {

        ApiException e = assertThrows(
                ApiException.class,
                () -> SurveyRepeatSettings.validateQuestionThresholds(meta("""
                        {"questions":[{}, {"repeatThresholdMode":"percent","repeatThreshold":101}]}
                        """))
        );

        assertTrue(e.message().contains("вопроса №2"), e.message());
    }

    private static JsonNode meta(String json) throws Exception {
        return MAPPER.readTree(json);
    }

    /** Опрос с одним вопросом — для проверки порогов у вопросов (v255). */
    private static JsonNode survey(String questionJson) throws Exception {
        return MAPPER.readTree("{\"questions\":[" + questionJson + "]}");
    }
}
