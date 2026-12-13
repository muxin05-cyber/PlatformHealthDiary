package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Документ базы знаний для административной очереди проверки
 * ({@code /api/admin/kb/documents}).
 *
 * В отличие от {@link KbDocumentDto} (владелец видит только свои документы),
 * здесь список не фильтруется владельцем: администратор проверяет документы
 * по всем опросам. Поэтому добавлены {@code uploadedBy} — аккаунт, загрузивший
 * файл, и {@code authorName} — расшифрованное имя автора (через
 * {@code SurveyAuthorResolver}, fallback «HealthDiary»).
 *
 * Поля названы так же, как колонки {@code helper.kb_documents}, чтобы ответ
 * не требовал отдельного словаря: {@code uploadedAt} — {@code uploaded_at},
 * {@code sizeBytes} — {@code size_bytes}, {@code pageCount} — {@code page_count}.
 */
public record KbAdminDocumentDto(
        UUID id,
        String title,
        String fileName,
        UUID surveyId,
        String surveyTitle,
        String rightsStatus,
        String status,
        long sizeBytes,
        int pageCount,
        int chunkCount,
        int tokenCount,
        String mimeType,
        String extension,
        UUID uploadedBy,
        String authorName,
        OffsetDateTime uploadedAt
) {
}
