package org.backend.dto;

/**
 * Ответ {@code PUT /api/clinician/patients/{patientId}/visit}: дата,
 * которая теперь сохранена на сервере.
 *
 * {@code date} — {@code "YYYY-MM-DD"} или {@code null}, если дату убрали.
 * Клиент сравнивает ответ со своим локальным значением: расхождение
 * означает, что сервер — источник правды.
 */
public record ClinicianVisitDto(String date) {
}
