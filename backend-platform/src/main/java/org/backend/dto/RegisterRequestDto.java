package org.backend.dto;

import lombok.Data;

/**
 * Регистрация мобильного клиента.
 * id — UUID, сгенерированный на устройстве (нужен для офлайн-режима
 * и совпадения локального/серверного идентификатора).
 *
 * <p>{@code role} — необязательное поле веб-регистрации специалиста:
 * {@code null}/отсутствует/{@code "patient"} — обычный пациент (путь
 * мобильного приложения), {@code "clinician"}/{@code "survey_architect"} —
 * роль кабинета и только при включённом флаге стенда
 * {@code app.auth.role-registration-enabled}. Любое другое значение — 400.
 * Старые клиенты поле не присылают, поэтому контракт для них не меняется.
 */
@Data
public class RegisterRequestDto {
    private String id;
    private String email;
    private String password;
    private String displayName;
    private String role;
}
