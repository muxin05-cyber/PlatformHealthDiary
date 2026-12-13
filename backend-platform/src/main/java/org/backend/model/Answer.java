package org.backend.model;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * surveys.answers — ответ на вопрос прохождения.
 * Значение лежит ровно в одной колонке в зависимости от answer_kind
 * (text | number | boolean | date | json | single_choice | multiple_choice).
 */
@Entity
@Table(name = "answers", schema = "surveys")
@Data
public class Answer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "instance_question_id", nullable = false)
    private SurveyInstanceQuestion instanceQuestion;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_question_id", nullable = false)
    private SurveyTemplateQuestion templateQuestion;

    /** text | number | boolean | date | json | single_choice | multiple_choice */
    @Column(name = "answer_kind", nullable = false)
    private String answerKind;

    /** Ключ идемпотентности мобильного клиента (surveys.answers.client_id). */
    @Column(name = "client_id")
    private String clientId;

    /**
     * users.accounts.id аккаунта, который сохранил ответ (пациент или врач).
     * NULL — автор неизвестен (старые строки). FK нет: удаление аккаунта
     * не должно трогать ответы.
     */
    @Column(name = "author_account_id")
    private UUID authorAccountId;

    /** Кто сохранил ответ: {@code patient} | {@code clinician}; NULL — неизвестно. */
    @Column(name = "source")
    private String source;

    @Column(name = "value_text")
    private String valueText;

    @Column(name = "value_number")
    private BigDecimal valueNumber;

    @Column(name = "value_boolean")
    private Boolean valueBoolean;

    @Column(name = "value_date")
    private LocalDate valueDate;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "value_jsonb")
    private JsonNode valueJsonb;

    @Column(name = "answered_at", nullable = false)
    private OffsetDateTime answeredAt;
}
