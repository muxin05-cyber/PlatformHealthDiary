package org.backend.model.enums;

/**
 * Значения колонки surveys.survey_instances.status.
 * Должны точно совпадать с CHECK-ограничением БД:
 * active | partial | completed | abandoned.
 */
public enum Status {
    active,
    partial,
    completed,
    abandoned
}
