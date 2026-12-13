package org.backend.model;

import jakarta.persistence.*;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * users.credentials — хеш пароля аккаунта (PBKDF2-HMAC-SHA256).
 * PK = account_id; отдельный от identity-таблицы.
 */
@Entity
@Table(name = "credentials", schema = "users")
@Data
public class Credentials {

    @Id
    @Column(name = "account_id")
    private UUID accountId;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
}
