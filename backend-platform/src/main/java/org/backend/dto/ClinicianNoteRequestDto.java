package org.backend.dto;

/**
 * Тело {@code POST /api/clinician/patients/{patientId}/notes}.
 *
 * {@code text} — текст заметки, пустой или отсутствующий — {@code 400}.
 * {@code nextVisitDate} — необязательная ориентировочная дата следующего
 * приёма в формате {@code "YYYY-MM-DD"} (v197); {@code null} или пустая строка
 * означают «дата не указана», любой другой формат — {@code 400}.
 * Дату создания, автора и пациента задаёт сервер.
 */
public record ClinicianNoteRequestDto(String text, String nextVisitDate) {
}
