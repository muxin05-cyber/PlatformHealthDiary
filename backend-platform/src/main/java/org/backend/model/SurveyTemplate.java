package org.backend.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * surveys.survey_templates — «шапка» опроса.
 * Версии и вопросы живут в survey_template_versions / survey_template_questions.
 */
@Entity
@Table(name = "survey_templates", schema = "surveys")
@Data
public class SurveyTemplate {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "description")
    private String description;

    /** В БД nullable, DEFAULT 'other'; в version-таблице это FK на survey_categories. */
    @Column(name = "category_code")
    private String categoryCode;

    @Column(name = "icon")
    private String icon;

    @Column(name = "access_level", nullable = false)
    private String accessLevel = "assigned";

    /** users.accounts(id); сущности нет — держим сырой UUID. */
    @Column(name = "created_by_account_id")
    private UUID createdByAccountId;

    @Column(name = "is_archived", nullable = false)
    private boolean isArchived = false;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "tags", nullable = false)
    private List<String> tags = new ArrayList<>();

    @Column(name = "instruction")
    private String instruction;

    @Column(name = "category_label")
    private String categoryLabel;

    @Column(name = "assignment_policy")
    private String assignmentPolicy;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extra", nullable = false)
    private JsonNode extra = JsonNodeFactory.instance.objectNode();

    @Column(name = "respondent_code", nullable = false)
    private String respondentCode = "patient";

    /**
     * Режим повторных прохождений (миграция 35): {@code standard} — каждое
     * прохождение полное (прежнее поведение); {@code adaptive} — после
     * полного прохождения создаются короткие, только по «слабым» вопросам.
     */
    @Column(name = "repeat_mode", nullable = false)
    private String repeatMode = "standard";

    /** Через сколько дней в адаптивном режиме повторяется полное прохождение. */
    @Column(name = "repeat_cycle_days", nullable = false)
    private int repeatCycleDays = 7;

    /** Порог «низкого» балла в процентах от максимума вопроса (1..100). */
    @Column(name = "repeat_low_score_percent", nullable = false)
    private int repeatLowScorePercent = 50;

    /**
     * Порог «низкого» балла в абсолютных единицах шкалы вопроса (0..1000,
     * миграция 38). {@code null} — режим процентов (значение по умолчанию):
     * действует {@link #repeatLowScorePercent}. Заданное число главнее
     * процента: вопрос считается слабым, если его балл без деления на
     * максимум строго меньше порога.
     */
    @Column(name = "repeat_low_score_absolute")
    private Integer repeatLowScoreAbsolute;
}
