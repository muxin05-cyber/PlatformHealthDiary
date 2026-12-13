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
 * surveys.survey_template_questions — вопрос внутри версии шаблона.
 * Историческая копия (снапшот) вопроса: правится только вместе с версией.
 */
@Entity
@Table(name = "survey_template_questions", schema = "surveys")
@Data
public class SurveyTemplateQuestion {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_version_id", nullable = false)
    private SurveyTemplateVersion templateVersion;

    /** Может отсутствовать: вопрос вставлен прямо в конструкторе, без записи в surveys.questions. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_question_id")
    private Question sourceQuestion;

    /** FK surveys.survey_sections(id); сущности нет — сырой UUID. */
    @Column(name = "section_id")
    private UUID sectionId;

    @Column(name = "question_code", nullable = false)
    private String questionCode;

    @Column(name = "question_text_snapshot", nullable = false)
    private String questionTextSnapshot;

    /** Код типа вопроса из question_type_registry (text, single_choice, scale, ...). */
    @Column(name = "question_type_code", nullable = false)
    private String questionTypeCode;

    @Column(name = "order_number", nullable = false)
    private int orderNumber;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "config_jsonb", nullable = false)
    private JsonNode configJsonb = JsonNodeFactory.instance.objectNode();

    /** FK surveys.survey_flow_nodes(id); сущности нет — сырой UUID. */
    @Column(name = "flow_node_id")
    private UUID flowNodeId;

    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "is_required", nullable = false)
    private boolean isRequired = false;

    @Column(name = "instruction")
    private String instruction;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "display_config", nullable = false)
    private JsonNode displayConfig = JsonNodeFactory.instance.objectNode();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extra", nullable = false)
    private JsonNode extra = JsonNodeFactory.instance.objectNode();

    /** FK surveys.media_assets(id); сущности нет — сырой UUID. */
    @Column(name = "image_media_id")
    private UUID imageMediaId;
}
