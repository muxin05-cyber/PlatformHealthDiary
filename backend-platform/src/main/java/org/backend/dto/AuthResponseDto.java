package org.backend.dto;

import lombok.Data;

import java.util.List;
import java.util.UUID;

/**
 * Ответ входа и возобновлённой сессии ({@code POST /api/auth/login},
 * resume регистрации).
 *
 * <p>{@code roles} — роли аккаунта из {@code users.account_roles}
 * ({@code patient}, {@code clinician}, {@code survey_architect}, …). Поле
 * добавлено для мобильного клиента: он показывает пациентский интерфейс
 * любому аккаунту, но знать про кабинетную роль ему полезно. Роли — не
 * разрешение на вход: специалист входит тем же логином, что и на сайте, и
 * проходит опросы как пациент у себя. Пустой список — ролей нет.
 */
@Data
public class AuthResponseDto {
    private UUID accountId;
    private String email;
    private String displayName;
    private String token;
    private List<String> roles;
}
