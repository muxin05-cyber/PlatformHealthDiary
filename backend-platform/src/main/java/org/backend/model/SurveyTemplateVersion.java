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
import java.util.UUID;

/**
 * surveys.survey_template_versions — конкретная версия шаблона.
 * definition — полный JSON конструктора, источник истины при round-trip.
 */
@Entity
@Table(name = "survey_template_versions", schema = "surveys")
@Data
public class SurveyTemplateVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "survey_template_id", nullable = false)
    private SurveyTemplate surveyTemplate;

    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "description")
    private String description;

    @Column(name = "category_code")
    private String categoryCode;

    @Column(name = "language_code", nullable = false)
    private String languageCode = "ru";

    /** draft | published | retired | legacy */
    @Column(name = "status", nullable = false)
    private String status = "draft";

    @Column(name = "schema_version", nullable = false)
    private int schemaVersion = 1;

    @Column(name = "scoring_engine_code")
    private String scoringEngineCode;

    @Column(name = "scoring_engine_version")
    private String scoringEngineVersion;

    /** FK surveys.survey_methodology_versions(id); сущности нет — сырой UUID. */
    @Column(name = "methodology_version_id")
    private UUID methodologyVersionId;

    /** FK users.accounts(id); сущности нет — сырой UUID. */
    @Column(name = "created_by_account_id")
    private UUID createdByAccountId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "published_at")
    private OffsetDateTime publishedAt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "definition", nullable = false)
    private JsonNode definition = JsonNodeFactory.instance.objectNode();

    @Column(name = "definition_schema", nullable = false)
    private int definitionSchema = 1;

    @Column(name = "definition_digest")
    private String definitionDigest;

    @Column(name = "source_format")
    private String sourceFormat;

    @Column(name = "source_format_version")
    private Integer sourceFormatVersion;

    /** FK surveys.import_sources(id); сущности нет — сырой UUID. */
    @Column(name = "source_import_id")
    private UUID sourceImportId;

    @Column(name = "normalized_at")
    private OffsetDateTime normalizedAt;

    @Column(name = "instruction")
    private String instruction;

    @Column(name = "category_label")
    private String categoryLabel;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extra", nullable = false)
    private JsonNode extra = JsonNodeFactory.instance.objectNode();

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Column(name = "respondent_code", nullable = false)
    private String respondentCode = "patient";
}
