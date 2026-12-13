package org.backend.dto;

import java.util.UUID;

/**
 * Фрагмент, найденный поиском по базе знаний опроса.
 *
 * Поиск в v200 лексический (полнотекстовый {@code tsvector('russian')} с
 * ранжированием {@code ts_rank}), поэтому {@code score} — величина
 * относительная: сравнивать имеет смысл только попадания одного запроса.
 *
 * {@code snippet} — окно текста с подсвеченными совпадениями
 * ({@code ts_headline}), {@code citation} — готовая ссылка на источник в
 * формате §5.2: {@code [chunk <doc>#<ordinal>, с. <page>]}. Ссылка собирается
 * на сервере, чтобы нумерация и страница не разъехались с чанками.
 *
 * В выдачу попадают только документы с правовым статусом {@code permitted}
 * или {@code public_domain} — остальные хранятся, но источником не являются.
 */
public record KbSearchHitDto(
        UUID docId,
        UUID chunkId,
        String docTitle,
        int ordinal,
        String headingPath,
        Integer page,
        String snippet,
        String citation,
        double score
) {
}
