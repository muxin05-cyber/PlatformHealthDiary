package org.backend.dto;

/**
 * Разрешённый формат документа базы знаний.
 *
 * Приходит из таблицы {@code helper.kb_file_formats}: это не константа в коде,
 * а данные, поэтому перечень ограничений в интерфейсе и проверка загрузки на
 * сервере не могут разойтись. Расширение — ключ формата ({@code pdf},
 * {@code docx}, {@code txt}, {@code md}); {@code maxSizeMb} — предел размера
 * именно для этого формата, а не общий лимит запроса.
 *
 * {@code note} — оговорка, которую видит пользователь рядом с форматом
 * (например, что сканы без текстового слоя не принимаются).
 */
public record KbFileFormatDto(
        String extension,
        String mimeType,
        String label,
        int maxSizeMb,
        String extractor,
        String note
) {
}
