package org.backend.repository;

import org.backend.model.SurveyInstanceQuestion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SurveyInstanceQuestionRepository extends JpaRepository<SurveyInstanceQuestion, UUID> {
    List<SurveyInstanceQuestion> findByInstanceIdOrderByOrderNumber(UUID instanceId);

    /**
     * Вопросы пачки прохождений одним запросом (волна 2c, §2.4 плана).
     *
     * До этого списка прохождений спрашивал вопросы по одному прохождению
     * ({@link #findByInstanceIdOrderByOrderNumber}) — на окно в 31 день это
     * десятки запросов. Здесь один запрос на весь список, а разбивка по
     * прохождениям — в сервисе ({@code Map<instanceId, List>}).
     *
     * Порядок сохранён: внутри прохождения — {@code order_number} по
     * возрастанию (как у одиночного метода), прохождения идут подряд, чтобы
     * группировка в сервисе не перемешивала строки.
     *
     * {@code JOIN FETCH templateQuestion} — вопрос версии нужен каждому DTO
     * ({@code templateQuestionId}, {@code questionCode}, id библиотечного
     * вопроса), и без него Hibernate делал бы ленивую загрузку на каждый
     * вопрос.
     */
    @Query("""
            SELECT q FROM SurveyInstanceQuestion q
            JOIN FETCH q.templateQuestion
            WHERE q.instance.id IN :instanceIds
            ORDER BY q.instance.id, q.orderNumber
            """)
    List<SurveyInstanceQuestion> findAllByInstanceIds(@Param("instanceIds") Collection<UUID> instanceIds);

    /** Сколько вопросов прохождения уже имеет указанный display_status. */
    long countByInstanceIdAndDisplayStatus(UUID instanceId, String displayStatus);
}
