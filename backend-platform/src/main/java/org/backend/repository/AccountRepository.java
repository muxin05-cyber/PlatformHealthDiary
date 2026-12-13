package org.backend.repository;

import org.backend.model.Account;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    Optional<Account> findByEmailHash(String emailHash);

    boolean existsByEmailHash(String emailHash);
}
