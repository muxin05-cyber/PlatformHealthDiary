package org.backend.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * ИИ-разбор опроса
 * ({@code POST /api/analytics/surveys/{templateId}/ai-analysis}).
 *
 * <h2>Откуда берутся поля</h2>
 *
 * <p>Модель получает обезличенную сводку (описание и инструкция опроса,
 * вопросы, статистику ответов, динамику за 30 дней и агрегаты пациентов) и
 * обязана ответить JSON-объектом с теми же полями, что здесь. Сервер
 * разбирает ответ и подставляет служебные значения:
 *
 * <ul>
 *   <li>{@code generatedAt} — время, когда разбор <b>собран</b> (не время
 *       ответа из кэша: кэшированный разбор сохраняет исходную отметку);</li>
 *   <li>{@code model} — имя модели, которой отвечает Советчик
 *       ({@code LLMService}); хардкода ключей и адресов здесь нет;</li>
 *   <li>{@code summary}, {@code dynamics}, {@code patterns},
 *       {@code correlations}, {@code caveats}, {@code markdown} — из ответа
 *       модели.</li>
 * </ul>
 *
 * <p>Если модель ответила не JSON-объектом, разбор не падает: текстом
 * ответа заполняются {@code summary} и {@code markdown}, списки остаются
 * пустыми. Ответ без структуры — повод показать текст, а не 500. Текст
 * проверяется на осмысленность (буквы Unicode {@code \p{L}}, их доля ≥ 30%,
 * длина ≥ 20 символов) — ответ из одних разделителей не показывается.
 *
 * <p><b>Если текста нет вовсе</b> (пустой ответ, обрезанный или невалидный
 * JSON, все поля отфильтрованы), сервис делает один повтор с упрощённым
 * промптом, а затем собирает <b>детерминированный разбор по уже посчитанным
 * фактам</b> ({@code SurveyAiFallbackBuilder}): {@code summary} с числами,
 * {@code dynamics} «было → стало», {@code patterns} из связей, {@code caveats}
 * с пометкой «Сформировано автоматически по данным опроса — модель ИИ
 * недоступна». Форма ответа от этого не меняется, новых полей нет: экран
 * показывает {@code markdown} и ограничения.
 *
 * <h2>Кэш</h2>
 *
 * Результат кэшируется на {@code SurveyAiAnalysisService.CACHE_TTL}
 * (10 минут) в памяти процесса по паре «опрос + сегодняшний день»: повторное
 * открытие экрана не тратит платный вызов модели. Повторный вызов после
 * истечения окна собирает разбор заново.
 *
 * @param generatedAt  когда разбор собран;
 * @param model        модель, которой отвечал LLM-сервис;
 * @param summary      краткое резюме (2–4 предложения);
 * @param dynamics     описание динамики за последние 30 дней;
 * @param patterns     замеченные закономерности (список коротких тезисов);
 * @param correlations возможные связи с возрастом и заболеваниями;
 * @param caveats      ограничения разбора и предупреждение о малой выборке;
 * @param markdown     тот же разбор в markdown — для показа в вебе как есть.
 */
@JsonPropertyOrder({
        "generatedAt", "model", "summary", "dynamics", "patterns",
        "correlations", "caveats", "markdown"
})
public record SurveyAiAnalysisDto(
        OffsetDateTime generatedAt,
        String model,
        String summary,
        String dynamics,
        List<String> patterns,
        List<String> correlations,
        List<String> caveats,
        String markdown
) {

    /** Копия с тем же содержимым, но новыми списками (record-поля неизменяемы). */
    public SurveyAiAnalysisDto {
        patterns = patterns == null ? List.of() : List.copyOf(patterns);
        correlations = correlations == null ? List.of() : List.copyOf(correlations);
        caveats = caveats == null ? List.of() : List.copyOf(caveats);
    }
}
