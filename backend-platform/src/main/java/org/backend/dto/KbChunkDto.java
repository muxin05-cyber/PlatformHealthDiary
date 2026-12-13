package org.backend.dto;

import java.util.UUID;

/**
 * Канонический чанк документа (§5.2 спецификации RAG).
 *
 * {@code headingPath} — путь раздела («Демо-методика 1.0 → 3 Подсчёт →
 * 3.2 Диапазоны»), {@code page} — страница PDF, если она известна. По этим
 * двум полям строится ссылка на источник в ответе Советчика, поэтому они
 * возвращаются вместе с текстом, а не подразумеваются.
 *
 * {@code text} — точный текст чанка без пересказа: цитата обязана совпадать с
 * документом. {@code tokenCount} — оценка объёма, по ней видно, влезает ли
 * фрагмент в контекст модели.
 */
public record KbChunkDto(
        UUID id,
        int ordinal,
        String headingPath,
        Integer page,
        int tokenCount,
        String text
) {
}
