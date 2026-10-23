package com.example.repository;

import com.example.entity.GuardianAccountLifecycle;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface GuardianAccountLifecycleRepository extends JpaRepository<GuardianAccountLifecycle, Long> {
    Optional<GuardianAccountLifecycle> findByAccountId(Long accountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from GuardianAccountLifecycle g where g.accountId = :accountId")
    Optional<GuardianAccountLifecycle> findLockedByAccountId(@Param("accountId") Long accountId);

    @Query("""
            select (count(g) > 0) from GuardianAccountLifecycle g
            where g.id = :lifecycleId and g.accountId = :accountId
              and exists (select a.id from Account a where a.id = g.accountId
                          and a.status = com.example.entity.AccountStatus.ACTIVE)
              and exists (select p.id from AccountPersonaGrant p where p.account.id = g.accountId
                          and p.persona = com.example.entity.AccountPersona.GUARDIAN)
            """)
    boolean isActiveSession(@Param("accountId") Long accountId, @Param("lifecycleId") Long lifecycleId);
}
