package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Документ базы знаний, привязанный к опросу.
 *
 * {@code surveyId} и {@code surveyTitle} — привязка (v200: документ всегда
 * принадлежит опросу, поэтому в списке они повторяются у каждой строки).
 * {@code surveyVersionId} — редакция опроса на момент загрузки: по ней видно,
 * из какой версии пришёл документ, но перепубликация опроса связь не рвёт.
 *
 * {@code sha256} — отпечаток содержимого: повторная загрузка того же файла к
 * тому же опросу отклоняется, а одинаковые файлы у разных опросов хранятся на
 * диске один раз.
 *
 * {@code rightsStatus} — правовой статус из {@code surveys.rights_statuses}.
 * Только {@code permitted} и {@code public_domain} допускают выдачу документа
 * как источника поиска (правило §15 спецификации RAG); остальные документы
 * хранятся и разбираются, но в поиске не участвуют.
 *
 * Счётчики {@code pageCount}, {@code chunkCount}, {@code tokenCount} и
 * {@code extractNote} — что получилось при разборе: интерфейс показывает их
 * вместо обещания «документ проиндексирован».
 */
public record KbDocumentDto(
        UUID id,
        UUID surveyId,
        String surveyTitle,
        UUID surveyVersionId,
        String title,
        String fileName,
        String mimeType,
        String extension,
        long sizeBytes,
        String sha256,
        String rightsStatus,
        String status,
        int pageCount,
        int chunkCount,
        int tokenCount,
        String extractNote,
        OffsetDateTime uploadedAt
) {
}
