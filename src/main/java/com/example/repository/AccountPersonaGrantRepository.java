package com.example.repository;

import com.example.entity.AccountPersona;
import com.example.entity.AccountPersonaGrant;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountPersonaGrantRepository extends JpaRepository<AccountPersonaGrant, Long> {
    boolean existsByAccount_IdAndPersona(Long accountId, AccountPersona persona);
}
