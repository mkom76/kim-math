package com.example.service;

import com.example.entity.Account;
import com.example.entity.AccountStatus;
import com.example.entity.GuardianAccountLifecycle;
import com.example.exception.ForbiddenException;
import com.example.repository.AccountRepository;
import com.example.repository.GuardianAccountLifecycleRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;

@Service
@RequiredArgsConstructor
public class GuardianLifecycleService {
    private final AccountRepository accounts;
    private final GuardianAccountLifecycleRepository lifecycles;
    private final JdbcTemplate jdbc;
    private final EntityManager entityManager;

    /** Caller already holds the shared Account lock, or just created that Account. */
    @Transactional(propagation = Propagation.MANDATORY)
    public GuardianAccountLifecycle registerUse(Account account, LocalDateTime now) {
        if (account == null || account.getId() == null || account.getStatus() != AccountStatus.ACTIVE) {
            throw new ForbiddenException("보호자 계정을 확인할 수 없습니다.");
        }
        entityManager.flush();
        if (jdbc.queryForList("SELECT id FROM account_personas WHERE account_id = ? AND persona = 'GUARDIAN' FOR UPDATE",
                Long.class, account.getId()).isEmpty()) {
            throw new ForbiddenException("보호자 권한이 종료되었습니다.");
        }
        GuardianAccountLifecycle lifecycle = lifecycles.findLockedByAccountId(account.getId())
                .orElseGet(() -> GuardianAccountLifecycle.builder().accountId(account.getId()).build());
        if (lifecycle.getLastUsedAt() == null || lifecycle.getLastUsedAt().isBefore(now)) {
            lifecycle.setLastUsedAt(now);
        }
        return lifecycles.saveAndFlush(lifecycle);
    }

    /** Explicit guardian interaction only; never call from polling, /me or passive reads. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void touch(Long accountId, Long lifecycleId) {
        Account account = lockCurrent(accountId, lifecycleId);
        registerUse(account, LocalDateTime.now());
    }

    /** Recheck the request's generation after waiting for mutation locks, without recording activity. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void assertCurrent(Long accountId, Long lifecycleId) {
        lockCurrent(accountId, lifecycleId);
    }

    private Account lockCurrent(Long accountId, Long lifecycleId) {
        Account account = accounts.findLockedById(accountId)
                .filter(value -> value.getStatus() == AccountStatus.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("보호자 계정을 확인할 수 없습니다."));
        lifecycles.findLockedByAccountId(accountId)
                .filter(value -> value.getId().equals(lifecycleId))
                .orElseThrow(() -> new ForbiddenException("보호자 로그인부터 다시 진행해주세요."));
        // Current reads after Account lock avoid an old transaction snapshot restoring a deleted role.
        if (jdbc.queryForList("SELECT id FROM account_personas WHERE account_id = ? AND persona = 'GUARDIAN' FOR UPDATE",
                Long.class, accountId).isEmpty()) {
            throw new ForbiddenException("보호자 권한이 종료되었습니다.");
        }
        return account;
    }

    /** Student -> sorted Account -> role/relationship locks is the shared mutation order. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockAccounts(Collection<Long> accountIds) {
        accountIds.stream().distinct().sorted().forEach(id -> accounts.findLockedById(id)
                .orElseThrow(() -> new ForbiddenException("연결된 보호자 계정을 찾을 수 없습니다.")));
    }

    /** Only call for accounts whose ACTIVE link was actually removed, after flushing that removal. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void disconnected(Collection<Long> accountIds, LocalDateTime now) {
        lockAccounts(accountIds);
        for (Long accountId : accountIds.stream().distinct().sorted().toList()) {
            var lifecycle = lifecycles.findLockedByAccountId(accountId);
            if (lifecycle.isEmpty()) continue; // Unknown legacy lifetimes are never guessed or expired.
            var active = jdbc.queryForList("SELECT id FROM student_guardian_links "
                    + "WHERE guardian_account_id = ? AND status = 'ACTIVE' FOR UPDATE", Long.class, accountId);
            if (active.isEmpty() && (lifecycle.get().getLastUnlinkedAt() == null
                    || lifecycle.get().getLastUnlinkedAt().isBefore(now))) {
                lifecycle.get().setLastUnlinkedAt(now);
                lifecycles.save(lifecycle.get());
            }
        }
    }
}
