package org.backend.dto;

/**
 * Тело {@code PUT /api/clinician/patients/{patientId}/visit}: дата
 * следующего приёма в формате {@code "YYYY-MM-DD"}.
 *
 * {@code null} или пустая строка — «приём не назначен» (дата убирается).
 * Другой формат — {@code 400}.
 */
public record ClinicianVisitRequestDto(String date) {
}
