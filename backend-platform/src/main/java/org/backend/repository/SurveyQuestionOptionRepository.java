package org.backend.repository;

import org.backend.model.SurveyQuestionOption;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SurveyQuestionOptionRepository extends JpaRepository<SurveyQuestionOption, UUID> {
    List<SurveyQuestionOption> findByTemplateQuestionIdOrderByOrderNumber(UUID templateQuestionId);

    /**
     * Варианты ответа пачки вопросов одним запросом (волна 2c, §2.4 плана).
     *
     * Список прохождений отдаёт {@code options} для каждого вопроса; при
     * чтении по одному это был отдельный запрос на вопрос. Здесь — один на
     * всю страницу, порядок подписей сохраняется прежним: {@code order_number}
     * по возрастанию внутри вопроса (как у одиночного метода).
     */
    @Query("""
            SELECT o FROM SurveyQuestionOption o
            WHERE o.templateQuestion.id IN :templateQuestionIds
            ORDER BY o.templateQuestion.id, o.orderNumber
            """)
    List<SurveyQuestionOption> findAllByTemplateQuestionIds(
            @Param("templateQuestionIds") Collection<UUID> templateQuestionIds
    );
}
