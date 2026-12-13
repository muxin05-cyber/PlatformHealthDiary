package org.backend.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * surveys.survey_question_options — вариант ответа вопроса версии шаблона.
 */
@Entity
@Table(name = "survey_question_options", schema = "surveys")
@Data
public class SurveyQuestionOption {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_question_id", nullable = false)
    private SurveyTemplateQuestion templateQuestion;

    @Column(name = "option_code", nullable = false)
    private String optionCode;

    @Column(name = "label", nullable = false)
    private String label;

    @Column(name = "stored_value")
    private String storedValue;

    @Column(name = "order_number", nullable = false)
    private int orderNumber;

    @Column(name = "is_other", nullable = false)
    private boolean isOther = false;

    @Column(name = "is_exclusive", nullable = false)
    private boolean isExclusive = false;

    @Column(name = "is_none_of_the_above", nullable = false)
    private boolean isNoneOfTheAbove = false;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "value_jsonb")
    private JsonNode valueJsonb;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "config_jsonb", nullable = false)
    private JsonNode configJsonb = JsonNodeFactory.instance.objectNode();

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "is_hidden", nullable = false)
    private boolean isHidden = false;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "visibility_rule")
    private JsonNode visibilityRule;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extra", nullable = false)
    private JsonNode extra = JsonNodeFactory.instance.objectNode();
}
