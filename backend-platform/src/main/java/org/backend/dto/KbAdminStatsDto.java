package org.backend.dto;

/**
 * Счётчики базы знаний для дашборда администратора.
 *
 * {@code total} — все документы, включая архивные. Дальше — разбивка по
 * правовому статусу {@code helper.kb_documents.rights_status}
 * ({@code not_checked} / {@code permitted} / {@code restricted} /
 * {@code public_domain} / {@code unknown}) и по статусу разбора
 * {@code helper.kb_documents.status}
 * ({@code uploaded} / {@code chunked} / {@code indexed} / {@code archived}).
 */
public record KbAdminStatsDto(
        int total,
        int notChecked,
        int permitted,
        int restricted,
        int publicDomain,
        int unknown,
        int uploaded,
        int chunked,
        int indexed,
        int archived
) {
}
