package org.backend.dto;

import java.util.List;

/**
 * Перечень ограничений на загрузку документов базы знаний.
 *
 * Один ответ на два вопроса: «что можно загрузить» ({@code formats},
 * {@code maxDocumentsPerSurvey}) и «почему так» ({@code rules}). Всё это
 * приходит с сервера, чтобы интерфейс не обещал больше, чем сервер принимает:
 * список форматов собирается из {@code helper.kb_file_formats}, правовые
 * статусы — из справочника {@code surveys.rights_statuses}.
 *
 * {@code rules} — готовые для показа строки ограничений (лимиты, требования к
 * текстовому слою, запрет сканов, что документ можно приложить только к своему
 * опросу). Формулировки живут на сервере, рядом с проверками, которые они
 * описывают.
 */
public record KbRestrictionsDto(
        List<KbFileFormatDto> formats,
        List<KbRightStatusDto> rightsStatuses,
        List<String> rules,
        int maxDocumentsPerSurvey,
        long maxRequestSizeMb
) {

    /**
     * Правовой статус документа: код из {@code surveys.rights_statuses} и
     * признак, выдаётся ли документ как источник поиска.
     */
    public record KbRightStatusDto(
            String code,
            String label,
            boolean indexable
    ) {
    }
}
