package org.backend.repository;

import org.backend.model.SurveyInstance;
import org.backend.model.enums.Status;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface SurveyInstanceRepository extends JpaRepository<SurveyInstance, UUID> {

    /**
     * Прохождения пациента в окне времени.
     *
     * {@code @EntityGraph} тянет тем же запросом шаблон и версию шаблона:
     * DTO прохождения отдаёт {@code templateId}, {@code category} и
     * {@code title} из снимка версии, и без этого Hibernate грузил бы
     * шаблон и версию лениво — по запросу на каждое прохождение (волна 2c,
     * §2.4 плана). Связи — {@code @ManyToOne}, поэтому строк не размножает
     * и порядок выдачи не меняет.
     */
    @EntityGraph(attributePaths = {"surveyTemplate", "templateVersion"})
    List<SurveyInstance> findByUserIdAndStartedAtBetween(UUID userId, OffsetDateTime start, OffsetDateTime end);

    /**
     * Активные назначения пациента: множество {@code id}, с которым
     * сверяется {@code survey_instances.assignment_id}.
     *
     * <p>Нужно статистике: прохождение считается «актуальным», если его
     * назначение не погашено. Сущности назначения в JPA нет (в прохождении
     * лежит сырой UUID), поэтому JOIN в JPQL невозможен — читаем только
     * идентификаторы отдельным лёгким запросом.
     *
     * <p>Фильтр по {@code patient_id}, а не по шаблону: прохождение ссылается
     * на конкретное назначение, и чужое/несуществующее назначение в этом
     * множестве не окажется — для статистики это и значит «неактуально».
     */
    @Query(value = """
            SELECT a.id
              FROM surveys.survey_assignments a
             WHERE a.patient_id = :patientId
               AND a.is_active = true
            """, nativeQuery = true)
    List<UUID> findActiveAssignmentIds(@Param("patientId") UUID patientId);

    /**
     * Завершённые прохождения пациента, новые сверху.
     *
     * <p>Историю ({@code GET /api/statistics/history}) этот метод больше не
     * обслуживает: лента показывает только неактуальные опросы и требует
     * {@code JOIN} по {@code survey_assignments} — см.
     * {@link StatisticsHistoryRepository#findHistory}. Метод оставлен для
     * обычных выборок по статусу, где фильтр по назначению не нужен.
     *
     * <p>Сортировка и лимит задаёт {@link Pageable}: {@code completed_at DESC
     * NULLS LAST} (строка «завершена, но время не записано» — битые данные,
     * она не должна вытеснять настоящие записи из первой страницы),
     * {@code started_at DESC} как второй ключ и {@code id DESC} как третий,
     * чтобы порядок был детерминированным при одинаковом времени.
     *
     * <p>{@code @EntityGraph} тянет шаблон и версию: без графа Hibernate
     * делал бы по запросу на строку.
     */
    @EntityGraph(attributePaths = {"surveyTemplate", "templateVersion"})
    List<SurveyInstance> findByUserIdAndStatus(UUID userId, Status status, Pageable pageable);
}
