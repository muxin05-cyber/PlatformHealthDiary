package org.backend.dto;

import java.util.UUID;

/**
 * Назначение опроса из кабинета врача
 * (POST /api/clinician/patients/{patientId}/assign).
 *
 * Пациент — в пути, опрос — в теле. Отличается от AssignRequestDto
 * конструктора ({patientId} в теле), потому что в кабинете пациент уже
 * выбран, а опрос выбирают из списка.
 */
public record ClinicianAssignRequestDto(UUID templateId) {
}
