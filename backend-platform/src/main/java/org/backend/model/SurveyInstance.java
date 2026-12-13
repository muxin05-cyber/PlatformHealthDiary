package org.backend.model;

import jakarta.persistence.*;
import lombok.Data;
import org.backend.model.enums.Status;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * surveys.survey_instances — прохождение опроса пользователем.
 * Жёстко привязан к версии шаблона: все вопросы/ответы ссылаются
 * на снапшоты этой версии, даже если шаблон потом изменится.
 */
@Entity
@Table(name = "survey_instances", schema = "surveys")
@Data
public class SurveyInstance {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_id", nullable = false)
    private SurveyTemplate surveyTemplate;

    /** Версия, по которой создан this прохождение (FK + template_id — составной). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_version_id", nullable = false)
    private SurveyTemplateVersion templateVersion;

    /** FK surveys.survey_assignments(id); сущности нет — сырой UUID. */
    @Column(name = "assignment_id")
    private UUID assignmentId;

    @Column(name = "started_at", nullable = false)
    private OffsetDateTime startedAt;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.active;

    /** complete | partial | reconstructed | unknown */
    @Column(name = "historical_fidelity_status", nullable = false)
    private String historicalFidelityStatus = "complete";

    /**
     * Тип прохождения (миграция 35): {@code full} — полный набор вопросов,
     * {@code focused} — короткий набор «слабых» вопросов адаптивного режима.
     * По {@code full} ищется «последнее полное прохождение»; значение по
     * умолчанию совпадает с прежним поведением для всех старых строк.
     */
    @Column(name = "repeat_type", nullable = false)
    private String repeatType = "full";

    @Column(name = "questions_total", nullable = false)
    private int questionsTotal;

    @Column(name = "questions_answered", nullable = false)
    private int questionsAnswered;
}
