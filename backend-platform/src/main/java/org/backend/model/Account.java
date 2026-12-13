package org.backend.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * users.accounts — учётная запись идентификации.
 * id назначается явно (мобильный клиент присылает свой UUID при
 * регистрации), поэтому @GeneratedValue здесь не используется.
 */
@Entity
@Table(name = "accounts", schema = "users")
@Data
public class Account {

    @Id
    @Column(name = "id")
    private UUID id;

    @Column(name = "identity_provider", nullable = false)
    private String identityProvider = "local";

    @Column(name = "external_subject", nullable = false)
    private String externalSubject;

    /** Шифротекст email (AES-GCM). */
    @Column(name = "email")
    private String email;

    /** HMAC-SHA256 от нормализованного email: поиск при логине. */
    @Column(name = "email_hash")
    private String emailHash;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "disabled_at")
    private OffsetDateTime disabledAt;
}
