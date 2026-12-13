package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Запись проекций опроса из {@code definition}: разделы, вопросы, варианты
 * ответа и картинки.
 *
 * <p>Выделено из {@link ConstructorSurveyService} при распиле сервиса по
 * ответственностям ({@code docs/backend-refactor-plan.md}, §2.8). Таблицы-
 * проекции строятся из {@code definition} заново при каждом сохранении:
 * проще удалить и записать, чем вычислять дифф, и это совпадает с тем, как
 * схема описана в {@code db/README.md}.
 *
 * <p><b>Поведение не меняется:</b> порядок INSERT'ов, значения по умолчанию,
 * коды вопросов и тексты «Раздел N»/«Вопрос N» перенесены дословно. Порядок
 * берётся из массива definition: конструктор уже хранит вопросы в нужной
 * последовательности (включая разделы).
 *
 * <p>Баллы (survey_question_scoring, шкалы, пороги) пока не проецируются —
 * это отдельный шаг плана (§3), формат {@code definition} он не меняет.
 */
@Component
public class SurveyProjectionWriter {

    /** Подписи вариантов yes_no по умолчанию: индекс 0 — «Да», 1 — «Нет». */
    static final String YES_NO_YES = "Да";
    static final String YES_NO_NO = "Нет";

    /** Коды question_type_registry, к которым приводим типы конструктора. */
    private static final Map<String, String> TYPE_CODES = Map.ofEntries(
            Map.entry("single", "choice"),
            Map.entry("multiple", "multiple_choice"),
            Map.entry("yesno", "yes_no"),
            Map.entry("scale", "scale"),
            Map.entry("number", "number"),
            Map.entry("likert", "likert"),
            Map.entry("text", "text"),
            Map.entry("date", "date"),
            Map.entry("choice", "choice"),
            Map.entry("multiple_choice", "multiple_choice"),
            Map.entry("yes_no", "yes_no"),
            Map.entry("matrix", "matrix"),
            Map.entry("ranking", "ranking")
    );

    private final JdbcTemplate jdbc;
    private final SurveyDefinitionCodec codec;
    private final SurveyMediaService media;

    public SurveyProjectionWriter(
            JdbcTemplate jdbc,
            SurveyDefinitionCodec codec,
            SurveyMediaService media
    ) {
        this.jdbc = jdbc;
        this.codec = codec;
        this.media = media;
    }

    /**
     * Разделы, вопросы и варианты ответа текущей версии.
     *
     * @param validateImages {@code true} — пользовательский payload, картинки
     *                       проверяются {@link SurveyMediaService#attachImage};
     *                       {@code false} — копия/вилка уже сохранённого
     *                       определения, размеры не перепроверяются
     */
    public void writeProjections(
            UUID versionId,
            UUID accountId,
            ObjectNode survey,
            boolean validateImages
    ) {

        Map<String, UUID> sectionIds = new HashMap<>();

        JsonNode sections = survey.path("sections");
        int sectionOrder = 1;

        if (sections.isArray()) {
            for (JsonNode section : sections) {
                UUID sectionId = jdbc.queryForObject("""
                                INSERT INTO surveys.survey_sections
                                    (template_version_id, title, description, order_number, config_jsonb)
                                VALUES (?, ?, ?, ?, '{}'::jsonb)
                                RETURNING id
                                """,
                        UUID.class,
                        versionId,
                        codec.fallback(codec.str(section, "title"), "Раздел " + sectionOrder),
                        codec.str(section, "description"),
                        sectionOrder
                );

                String key = section.path("id").asText("");
                if (!key.isEmpty()) {
                    sectionIds.put(key, sectionId);
                }
                sectionOrder++;
            }
        }

        JsonNode questions = survey.path("questions");
        if (!questions.isArray()) {
            return;
        }

        Set<String> usedCodes = new HashSet<>();
        int questionOrder = 1;

        for (JsonNode question : questions) {

            String code = uniqueCode("Q" + codec.fallback(question.path("id").asText(""),
                    String.valueOf(questionOrder)), usedCodes);
            String typeCode = resolveTypeCode(codec.str(question, "type"));
            String sectionKey = question.path("sectionId").asText("");

            UUID questionId = jdbc.queryForObject("""
                            INSERT INTO surveys.survey_template_questions
                                (template_version_id, section_id, question_code, question_text_snapshot,
                                 question_type_code, order_number, config_jsonb, is_required,
                                 instruction, extra)
                            VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, '{}'::jsonb)
                            RETURNING id
                            """,
                    UUID.class,
                    versionId,
                    sectionIds.get(sectionKey),
                    code,
                    codec.fallback(codec.str(question, "text"), "Вопрос " + questionOrder),
                    typeCode,
                    questionOrder,
                    // base64-картинки в проекции не храним: файл уже в
                    // media_assets, а вторая копия в config_jsonb — лишние
                    // мегабайты (аудит P1-2, п. 4).
                    configJsonOf(question),
                    question.path("required").asBoolean(false),
                    codec.str(question, "instruction")
            );

            writeOptions(questionId, typeCode, question);
            media.attachImage(questionId, accountId, question, validateImages);

            questionOrder++;
        }
    }

    /**
     * Удалить проекции версии перед перезаписью: варианты удаляются первыми,
     * иначе внешний ключ на вопрос не даст удалить вопрос.
     */
    public void clearProjections(UUID versionId) {
        jdbc.update("""
                DELETE FROM surveys.survey_question_options o
                      USING surveys.survey_template_questions q
                      WHERE o.template_question_id = q.id
                        AND q.template_version_id = ?
                """, versionId);

        jdbc.update("DELETE FROM surveys.survey_template_questions WHERE template_version_id = ?", versionId);
        jdbc.update("DELETE FROM surveys.survey_sections WHERE template_version_id = ?", versionId);
    }

    private void writeOptions(UUID questionId, String typeCode, JsonNode question) {

        List<String> labels = new ArrayList<>();

        JsonNode options = question.path("options");
        if (options.isArray()) {
            for (JsonNode option : options) {
                labels.add(option.asText(""));
            }
        }

        /*
         * Да/Нет для yes_no. Варианты считаются незаполненными не только
         * при пустом списке, но и когда все подписи пустые после trim:
         * конструктор присылает для yesno ["", ""] (или [" ", ""]), и
         * проверка «список пуст» такой случай пропускала — в проекцию
         * попадали два варианта с пустыми подписями. Мобильное приложение
         * видит у вопроса пустые варианты и показывает поле ввода вместо
         * Да/Нет, а правило перехода по optionIndex не срабатывает.
         *
         * Осмысленные пользовательские подписи (в том числе свои у yes_no)
         * не перезаписываются, а choice / multiple_choice не затрагиваются
         * вовсе: подстановка только для yes_no.
         */
        if ("yes_no".equals(typeCode) && allBlank(labels)) {
            labels = List.of(YES_NO_YES, YES_NO_NO);
        }

        boolean allowCustom = question.path("allowCustomOption").asBoolean(false);
        int order = 1;

        for (String label : labels) {
            jdbc.update("""
                            INSERT INTO surveys.survey_question_options
                                (template_question_id, option_code, label, order_number, is_other, config_jsonb)
                            VALUES (?, ?, ?, ?, ?, '{}'::jsonb)
                            """,
                    questionId,
                    "o" + order,
                    label == null ? "" : label,
                    order,
                    allowCustom
            );
            order++;
        }
    }

    /**
     * Конфиг вопроса для колонки {@code config_jsonb} — без inline-картинки.
     *
     * Файл картинки уже лежит в media_assets и привязан к вопросу
     * ({@code image_media_id}), а base64 в проекции — вторая копия тех же
     * мегабайт (аудит P1-2, п. 4). Само {@code definition} картинку
     * сохраняет: конструктор читает её оттуда при открытии опроса, и
     * замена на ссылку без правки клиента потеряла бы иллюстрации.
     */
    static String configJsonOf(JsonNode question) {
        if (!question.isObject()) {
            return question.toString();
        }

        JsonNode image = question.path("image");
        if (!image.isTextual() || !image.asText("").startsWith("data:")) {
            return question.toString();
        }

        ObjectNode copy = ((ObjectNode) question).deepCopy();
        copy.remove("image");
        return copy.toString();
    }

    /**
     * Все подписи пустые после {@code trim} (в том числе пустой список).
     *
     * <p>{@code null} считается пустой подписью: варианта без подписи в
     * definition быть не должно, но пропустить его молча хуже, чем
     * подставить Да/Нет.
     */
    static boolean allBlank(List<String> labels) {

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

    private String resolveTypeCode(String type) {
        if (type == null) {
            return "text";
        }
        return TYPE_CODES.getOrDefault(type.trim().toLowerCase(Locale.ROOT), "text");
    }

    private static String uniqueCode(String base, Set<String> used) {
        String code = base;
        int suffix = 2;

        while (!used.add(code)) {
            code = base + "_" + suffix++;
        }
        return code;
    }
}
