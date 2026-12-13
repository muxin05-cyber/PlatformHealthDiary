package org.backend.dto;

import java.util.UUID;

/** Назначение опроса пациенту врачом (POST .../{id}/assign). */
public record AssignRequestDto(UUID patientId) {
}
