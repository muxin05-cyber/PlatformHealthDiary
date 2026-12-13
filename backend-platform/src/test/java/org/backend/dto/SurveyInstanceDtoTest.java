package org.backend.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.backend.model.SurveyInstance;
import org.backend.model.SurveyTemplate;
import org.backend.model.SurveyTemplateVersion;
import org.backend.model.enums.Status;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Категория прохождения читается из снимка версии шаблона (DOM-V1):
 * правка черновика ({@code survey_templates}) не должна переписывать
 * историю уже пройденных опросов. Здесь же — {@code templateId}: по нему
 * мобильный клиент связывает прохождение с опросом из «Моих опросов».
 */
class SurveyInstanceDtoTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Moscow");

    @Test
    void categoryComesFromVersionSnapshot() {
        SurveyInstance instance = instance("cardio", "Кардиология", "neuro", "Неврология");

        assertEquals("Неврология", from(instance).getCategory());
    }

    /** Подписи нет — отдаётся код категории версии, а не шаблона. */
    @Test
    void blankVersionLabelFallsBackToVersionCode() {
        SurveyInstance instance = instance("cardio", "Кардиология", "neuro", " ");

        assertEquals("neuro", from(instance).getCategory());
    }

    /** Старые прохождения без версии читаются из шаблона, как раньше. */
    @Test
    void categoryFallsBackToTemplateWithoutVersion() {
        SurveyInstance instance = instance("cardio", "Кардиология", null, null);

        assertEquals("Кардиология", from(instance).getCategory());
    }

    @Test
    void otherWhenNothingIsSet() {
        SurveyInstance instance = instance(null, null, null, null);

        assertEquals("other", from(instance).getCategory());
    }

    /**
     * templateId — id шаблона прохождения: клиент открывает опрос из
     * «Моих опросов» точным совпадением, а не по категории и числу вопросов.
     */
    @Test
    void templateIdComesFromSurveyTemplate() {

        SurveyInstance instance = instance("cardio", "Кардиология", "neuro", "Неврология");
        UUID templateId = UUID.randomUUID();
        instance.getSurveyTemplate().setId(templateId);

        assertEquals(templateId, from(instance).getTemplateId());
        assertEquals(templateId, instance.getSurveyTemplate().getId());
    }

    /** Прохождение без шаблона отдаёт null: поле дополнительное, не обязательное. */
    @Test
    void templateIdIsNullWithoutTemplate() {

        SurveyInstance instance = new SurveyInstance();
        instance.setId(UUID.randomUUID());
        instance.setStartedAt(OffsetDateTime.parse("2026-10-24T09:00:00+03:00"));

        assertNull(from(instance).getTemplateId());
        assertEquals("other", from(instance).getCategory());
        assertNull(from(instance).getTitle());
    }

    /**
     * title (v192) — название опроса из снимка версии: мобильная
     * «Статистика» подписывает карточку опроса названием, а не
     * категорией, потому что в одной категории бывает несколько шаблонов.
     */
    @Test
    void titleComesFromVersionSnapshot() {

        SurveyInstance instance = instance("cardio", "Кардиология", "neuro", "Неврология");
        instance.getSurveyTemplate().setTitle("Дневник давления");
        instance.getTemplateVersion().setTitle("Дневник давления, 2-я редакция");

        assertEquals("Дневник давления, 2-я редакция", from(instance).getTitle());
    }

    /** Прохождение без версии (до снапшотов) читается из шаблона. */
    @Test
    void titleFallsBackToTemplateWithoutVersion() {

        SurveyInstance instance = instance("cardio", "Кардиология", null, null);
        instance.getSurveyTemplate().setTitle("Дневник давления");

        assertEquals("Дневник давления", from(instance).getTitle());
    }

    /** Названия нет нигде — null, клиент покажет категорию. */
    @Test
    void titleIsNullWhenNothingIsSet() {

        SurveyInstance instance = instance("cardio", "Кардиология", null, null);

        assertNull(from(instance).getTitle());
    }

    /**
     * Тип прохождения (миграция 35): по умолчанию {@code full}, а короткое
     * прохождение отдаёт {@code repeatType = focused} и {@code isFocused}. Оба
     * поля дополнительные: старые клиенты их просто не читают.
     */
    @Test
    void repeatTypeIsFullByDefaultAndFocusedWhenShort() {

        SurveyInstance instance = instance("cardio", "Кардиология", null, null);
        SurveyInstanceDto full = from(instance);

        assertEquals("full", full.getRepeatType());
        assertFalse(full.isFocused());

        instance.setRepeatType("focused");
        SurveyInstanceDto focused = from(instance);

        assertEquals("focused", focused.getRepeatType());
        assertTrue(focused.isFocused());
    }

    /**
     * JSON-контракт: признак короткого прохождения отдаётся как
     * {@code repeatType} и {@code isFocused} — ровно те имена, на которые
     * рассчитывают клиенты (аннотация {@code @JsonProperty}).
     */
    @Test
    void focusedFlagIsSerializedAsIsFocused() throws Exception {

        SurveyInstance instance = instance("cardio", "Кардиология", null, null);
        instance.setRepeatType("focused");

        JsonNode json = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .valueToTree(from(instance));

        assertEquals("focused", json.get("repeatType").asText());
        assertTrue(json.get("isFocused").asBoolean());
        assertNull(json.get("focused"), "поле называется isFocused, дубля focused быть не должно");
    }

    /**
     * completionPercent считает сервер по правилу
     * {@link org.backend.model.SurveyProgressRules}: не начато — 0, частично —
     * доля ответов, завершено — 100 даже при ветвлении (3 из 8). Поле
     * аддитивное: старые клиенты по-прежнему считают долю сами.
     */
    @Test
    void completionPercentFollowsServerRule() {

        // Не начато: 0 ответов.
        SurveyInstance unstarted = instance("cardio", "Кардиология", null, null);
        unstarted.setQuestionsTotal(8);
        unstarted.setQuestionsAnswered(0);
        assertEquals(0, from(unstarted).getCompletionPercent());

        // Начато, но не завершено: доля ответов.
        SurveyInstance partial = instance("cardio", "Кардиология", null, null);
        partial.setQuestionsTotal(8);
        partial.setQuestionsAnswered(2);
        assertEquals(25, from(partial).getCompletionPercent());

        // Завершено с ветвлением: отвечено 3 из 8, но пройдено — 100.
        SurveyInstance completed = instance("cardio", "Кардиология", null, null);
        completed.setQuestionsTotal(8);
        completed.setQuestionsAnswered(3);
        completed.setStatus(Status.completed);
        assertEquals(100, from(completed).getCompletionPercent());
    }

    private static SurveyInstanceDto from(SurveyInstance instance) {
        return SurveyInstanceDto.fromEntity(instance, List.of(), ZONE);
    }

    private static SurveyInstance instance(
            String templateCode,
            String templateLabel,
            String versionCode,
            String versionLabel
    ) {
        SurveyTemplate template = new SurveyTemplate();
        template.setCategoryCode(templateCode);
        template.setCategoryLabel(templateLabel);

        SurveyInstance instance = new SurveyInstance();
        instance.setId(UUID.randomUUID());
        instance.setSurveyTemplate(template);
        instance.setStartedAt(OffsetDateTime.parse("2026-10-24T09:00:00+03:00"));

        if (versionCode != null || versionLabel != null) {
            SurveyTemplateVersion version = new SurveyTemplateVersion();
            version.setCategoryCode(versionCode);
            version.setCategoryLabel(versionLabel);
            instance.setTemplateVersion(version);
        }

        return instance;
    }
}
