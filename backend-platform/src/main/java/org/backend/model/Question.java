package org.backend.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * surveys.questions — «библиотечный» вопрос.
 * Варианты ответа здесь больше не хранятся: они в survey_question_options
 * на уровне вопроса версии шаблона (survey_template_questions).
 */
@Entity
@Table(name = "questions", schema = "surveys")
@Data
public class Question {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "text", nullable = false)
    private String text;

    /** Код типа вопроса (text, single_choice, scale, ...) или null. */
    @Column(name = "default_type_code")
    private String defaultTypeCode;

    @Column(name = "category", nullable = false)
    private String category = "other";

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "tags", nullable = false)
    private List<String> tags = new ArrayList<>();

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
}
