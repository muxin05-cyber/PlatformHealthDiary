package org.backend.repository;

import jakarta.persistence.LockModeType;
import org.backend.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    /**
     * Строка пользователя под блокировкой записи ({@code SELECT … FOR UPDATE}).
     *
     * Используется при сохранении профиля: строка {@code users.users}
     * существует всегда, поэтому её блокировка сериализует параллельные
     * {@code PUT /api/profile} одного пациента. Это закрывает гонку
     * первых вставок {@code users.patient_profiles} (два устройства
     * одновременно создают профиль) — второй запрос дожидается коммита
     * первого и видит уже созданную строку, а не падает с нарушением
     * уникальности.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") UUID id);
}
