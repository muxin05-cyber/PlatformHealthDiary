package org.backend.model;

import jakarta.persistence.*;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * users.sessions — сессия мобильного клиента (opaque Bearer-токен).
 *
 * В БД лежит не сам токен, а sha256(token) в hex (колонка token_hash,
 * миграция 22): предъявленный токен хешируется и ищется по первичному
 * ключу. Утёкшая таблица сессий не даёт войти под пользователем.
 */
@Entity
@Table(name = "sessions", schema = "users")
@Data
public class Session {

    @Id
    @Column(name = "token_hash")
    private String tokenHash;

    @Column(name = "account_id", nullable = false)
    private UUID accountId;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    private OffsetDateTime expiresAt;
}
