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
 * surveys.survey_instance_questions — вопрос внутри конкретного прохождения.
 * Текст, тип и конфиг берутся из снапшота, а не из текущего шаблона.
 */
@Entity
@Table(name = "survey_instance_questions", schema = "surveys")
@Data
public class SurveyInstanceQuestion {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "instance_id", nullable = false)
    private SurveyInstance instance;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_version_id", nullable = false)
    private SurveyTemplateVersion templateVersion;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_question_id", nullable = false)
    private SurveyTemplateQuestion templateQuestion;

    @Column(name = "occurrence_number", nullable = false)
    private int occurrenceNumber = 1;

    @Column(name = "order_number", nullable = false)
    private int orderNumber;

    @Column(name = "question_text_snapshot", nullable = false)
    private String questionTextSnapshot;

    /** Код типа вопроса на момент прохождения. */
    @Column(name = "question_type_snapshot", nullable = false)
    private String questionTypeSnapshot;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "question_config_snapshot", nullable = false)
    private JsonNode questionConfigSnapshot = JsonNodeFactory.instance.objectNode();

    @Column(name = "displayed_at")
    private OffsetDateTime displayedAt;

    /** shown | answered | skipped | not_reached | unknown */
    @Column(name = "display_status", nullable = false)
    private String displayStatus = "unknown";

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
}
