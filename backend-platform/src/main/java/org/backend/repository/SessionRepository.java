package org.backend.repository;

import org.backend.model.Session;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface SessionRepository extends JpaRepository<Session, String> {

    /**
     * Удаление всех сессий аккаунта одним DELETE (выход на всех устройствах).
     *
     * Массовая операция, а не {@code deleteByAccountId}: сущности не
     * загружаются в память, поэтому стоимость не зависит от числа
     * устройств. Требует транзакции — её даёт вызывающий сервис.
     *
     * @return сколько строк удалено (0 — сессий уже не было, это не ошибка)
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from Session s where s.accountId = :accountId")
    int deleteAllForAccount(@Param("accountId") UUID accountId);
}
