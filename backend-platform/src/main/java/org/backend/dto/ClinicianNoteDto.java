package org.backend.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Заметка врача по пациенту.
 *
 * {@code id} — UUID сервера: клиент хранит его в локальном кэше и по нему
 * удаляет заметку. {@code createdAt} — момент создания с часовым поясом
 * (ISO-8601 в JSON), формат отображения выбирает клиент.
 *
 * {@code nextVisitDate} — ориентировочная дата следующего приёма из самой
 * заметки (v197): {@code "YYYY-MM-DD"} или {@code null}, если врач её не
 * указал. Отдельного «следующего приёма» на пару (врач, пациент) больше нет:
 * дата живёт в заметке и приходит вместе с остальными её полями.
 *
 * Заметка принадлежит паре (врач, пациент): другим врачам она не видна,
 * поэтому в DTO нет ни автора, ни пациента — они известны из запроса.
 */
public record ClinicianNoteDto(
        UUID id,
        String text,
        OffsetDateTime createdAt,
        LocalDate nextVisitDate
) {
}
