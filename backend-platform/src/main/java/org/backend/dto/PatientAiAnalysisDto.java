package org.backend.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Общий ИИ-разбор <b>одного пациента по всем его опросам</b>
 * ({@code POST /api/analytics/patients/{patientId}/ai-analysis}).
 *
 * <h2>Структура ответа: данные, картина, факты, гипотезы</h2>
 *
 * <p>Врач видит разбор четырьмя разными по смыслу блоками, и смешивать их
 * нельзя — у них разная степень достоверности:
 *
 * <ol>
 *   <li>{@code dataSufficiency} — <b>данные для анализа</b>: оценка 0–100,
 *       из каких чисел она сложилась и чего именно не хватает
 *       ({@link DataSufficiencyDto}; кольцо на клиенте рисуется по
 *       {@code score});</li>
 *   <li>{@code overview} — <b>общая картина</b>: 2–4 предложения связного
 *       текста, «что увидел ИИ»;</li>
 *   <li>{@code facts} — <b>конкретные факты</b>: только числа и наблюдения из
 *       данных («средняя интенсивность боли 4,1 из 10», «в дни с головной
 *       болью сон короче на 1,3»), без догадок;</li>
 *   <li>{@code hypotheses} — <b>предположения</b>: каждый пункт явно помечен
 *       «Предположение:» и сформулирован осторожно; причинность не
 *       утверждается;</li>
 *   <li>{@code caveats} — ограничения разбора;</li>
 *   <li>{@code sources} — на что опирался ИИ ({@link SurveyDataSourceDto}):
 *       общие знания модели (с оговоркой, что внешние источники не
 *       цитировались) и названия документов базы знаний опросов. Модель
 *       источники не заполняет и не может выдумать — их собирает сервер.</li>
 * </ol>
 *
 * <h2>Совместимость: прежние поля остаются и значат то же</h2>
 *
 * <p>Поля прежнего разбора сохранены по именам и типам, а новые блоки — это
 * те же значения под понятными именами. Инвариант держит конструктор:
 *
 * <ul>
 *   <li>{@code summary} = {@code overview};</li>
 *   <li>{@code patterns} = {@code facts};</li>
 *   <li>{@code correlations} = {@code hypotheses}.</li>
 * </ul>
 *
 * <p>Поэтому старый клиент, который знает только
 * {@link SurveyAiAnalysisDto} ({@code summary}, {@code dynamics},
 * {@code patterns}, {@code correlations}, {@code caveats}, {@code markdown}),
 * продолжает читать знакомые поля и получает ровно тот же разбор, а новый
 * клиент показывает блоки раздельно. Если в конструктор пришла только одна
 * из пар, вторая заполняется из неё; приоритет — у нового имени. {@code
 * dynamics} в общем разборе пациента не заполняется (null): в новом контракте
 * динамика входит в {@code facts}; поле оставлено, чтобы старый клиент не
 * упал на отсутствии ключа.
 *
 * @param generatedAt     когда разбор собран;
 * @param model           модель, которой отвечал LLM-сервис;
 * @param summary         краткое резюме = {@code overview};
 * @param dynamics        описание динамики; в разборе пациента не заполняется;
 * @param patterns        закономерности = {@code facts};
 * @param correlations    возможные связи = {@code hypotheses};
 * @param caveats         ограничения разбора;
 * @param markdown        тот же разбор в markdown — для показа в вебе как есть;
 * @param surveysCount    сколько опросов пациента вошло в разбор;
 * @param from            первый день с ответами; {@code null} — ответов нет;
 * @param to              последний день с ответами; {@code null} — ответов нет;
 * @param overview        общая картина: 2–4 предложения;
 * @param facts           конкретные факты с числами;
 * @param hypotheses      предположения, каждое помечено «Предположение:»;
 * @param dataSufficiency данные для анализа (оценка 0–100 и причины);
 * @param sources         источники разбора ({@code title}, {@code note}).
 */
@JsonPropertyOrder({
        "generatedAt", "model", "summary", "dynamics", "patterns",
        "correlations", "caveats", "markdown", "surveysCount", "from", "to",
        "overview", "facts", "hypotheses", "dataSufficiency", "sources"
})
public record PatientAiAnalysisDto(
        OffsetDateTime generatedAt,
        String model,
        String summary,
        String dynamics,
        List<String> patterns,
        List<String> correlations,
        List<String> caveats,
        String markdown,
        int surveysCount,
        LocalDate from,
        LocalDate to,
        String overview,
        List<String> facts,
        List<String> hypotheses,
        DataSufficiencyDto dataSufficiency,
        List<SurveyDataSourceDto> sources
) {

    /** Префикс предположения: по нему клиент и тесты отличают гипотезу от факта. */
    public static final String HYPOTHESIS_PREFIX = "Предположение: ";

    /**
     * Начала фраз, которые уже помечают пункт как осторожный: префикс
     * «Предположение:» к ним не добавляется. Сравнение — без учёта регистра.
     */
    private static final List<String> CAUTIOUS_PREFIXES = List.of(
            "предположение", "гипотеза", "возможно", "вероятно",
            "не исключено", "предположительно", "может быть", "may ", "possibly"
    );

    /** Копия с согласованными парами «новое имя ↔ прежнее имя». */
    public PatientAiAnalysisDto {

        patterns = patterns == null ? List.of() : List.copyOf(patterns);
        correlations = correlations == null ? List.of() : List.copyOf(correlations);
        caveats = caveats == null ? List.of() : List.copyOf(caveats);

        // Приоритет — у нового имени: новый контракт канонический, старое —
        // совместимый псевдоним.
        overview = overview == null || overview.isBlank() ? summary : overview;
        facts = facts == null || facts.isEmpty() ? patterns : List.copyOf(facts);
        hypotheses = hypotheses == null || hypotheses.isEmpty()
                ? correlations
                : List.copyOf(hypotheses);

        // Предположение обязано выглядеть предположением, чем бы оно ни было
        // получено: так клиент может показать метку, не разбирая текст.
        hypotheses = markHypotheses(hypotheses);

        // Инвариант совместимости: старые поля — те же значения, не копия.
        summary = overview;
        patterns = facts;
        correlations = hypotheses;

        dataSufficiency = dataSufficiency == null ? DataSufficiencyDto.empty() : dataSufficiency;
        sources = sources == null ? List.of() : List.copyOf(sources);
    }

    /**
     * Разбор в прежнем формате {@link SurveyAiAnalysisDto} + объём, оценка
     * достаточности и источники: модель, повтор и откат на факты работают с
     * прежним DTO, а метаданные добавляет сервис.
     *
     * @param analysis         готовый разбор (модель или факты);
     * @param surveysCount     сколько опросов вошло в разбор;
     * @param from             первый день с ответами; {@code null} — ответов нет;
     * @param to               последний день с ответами;
     * @param dataSufficiency  оценка достаточности данных;
     * @param sources          источники разбора (сервер, не модель).
     */
    public static PatientAiAnalysisDto of(
            SurveyAiAnalysisDto analysis,
            int surveysCount,
            LocalDate from,
            LocalDate to,
            DataSufficiencyDto dataSufficiency,
            List<SurveyDataSourceDto> sources
    ) {

        if (analysis == null) {
            return new PatientAiAnalysisDto(
                    OffsetDateTime.now(), null, "", null, List.of(), List.of(), List.of(),
                    "", surveysCount, from, to,
                    "", List.of(), List.of(),
                    dataSufficiency,
                    sources
            );
        }

        return new PatientAiAnalysisDto(
                analysis.generatedAt(),
                analysis.model(),
                analysis.summary(),
                analysis.dynamics(),
                analysis.patterns(),
                analysis.correlations(),
                analysis.caveats(),
                analysis.markdown(),
                surveysCount,
                from,
                to,
                analysis.summary(),
                analysis.patterns(),
                analysis.correlations(),
                dataSufficiency,
                sources
        );
    }

    /**
     * Пометить пункты как предположения.
     *
     * <p>Модель просят начинать гипотезы с «Предположение:», но инструкцию
     * она выполняет не всегда, а fallback без модели собирает текст сам.
     * Поэтому метка ставится здесь — в одной точке, через которую проходит
     * любой разбор пациента. Уже осторожная формулировка («Возможно, …»,
     * «Гипотеза: …») не дублируется.
     */
    public static List<String> markHypotheses(List<String> items) {

        if (items == null || items.isEmpty()) {
            return List.of();
        }

        List<String> result = new ArrayList<>(items.size());

        for (String item : items) {

            if (item == null || item.isBlank()) {
                continue;
            }

            String trimmed = item.strip();

            result.add(cautious(trimmed) ? trimmed : HYPOTHESIS_PREFIX + trimmed);
        }

        return List.copyOf(result);
    }

    /** Пункт уже сформулирован как предположение? */
    private static boolean cautious(String text) {

        String lower = text.toLowerCase(Locale.ROOT);

        for (String prefix : CAUTIOUS_PREFIXES) {
            if (lower.startsWith(prefix)) {
                return true;
            }
        }

        return false;
    }
}
