package org.backend.repository;

import jakarta.persistence.LockModeType;
import org.backend.model.PatientProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PatientProfileRepository extends JpaRepository<PatientProfile, UUID> {

    /**
     * Строка профиля под блокировкой записи ({@code SELECT … FOR UPDATE}).
     *
     * Проверка версии и запись нового {@code updated_at} должны быть
     * атомарными: без блокировки два параллельных {@code PUT} могли бы
     * прочитать одну и ту же версию, оба пройти проверку {@code If-Match}
     * и последний молча затёр бы первого (потерянная правка). Блокировку
     * держит транзакция {@code ProfileService.putProfile}.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PatientProfile p where p.patientId = :patientId")
    Optional<PatientProfile> findByIdForUpdate(@Param("patientId") UUID patientId);
}
