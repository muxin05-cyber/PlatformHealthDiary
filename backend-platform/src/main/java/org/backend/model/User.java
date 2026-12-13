package org.backend.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * users.users.
 */
@Entity
@Table(name = "users", schema = "users")
@Data
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "surname", nullable = false)
    private String surname;

    /**
     * Blind index имени (§2.6 плана, миграция 28): HMAC-SHA256 от
     * нормализованного значения, см. {@code security/NameHasher}. Пишется
     * вместе с {@code name}; {@code null} — имя пустое или индекс ещё не
     * посчитан (backfill {@code PatientNameHashRunner}).
     */
    @Column(name = "name_hash")
    private String nameHash;

    /** То же для фамилии (миграция 28). */
    @Column(name = "surname_hash")
    private String surnameHash;

    /** Мобильный клиент не собирает дату рождения; в БД колонка nullable. */
    @Column(name = "birthday")
    private LocalDate birthday;

    /** created_at timestamptz DEFAULT now() — проставляется автоматически. */
    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
}
