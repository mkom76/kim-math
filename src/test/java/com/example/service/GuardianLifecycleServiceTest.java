package com.example.service;

import com.example.entity.Account;
import com.example.entity.AccountStatus;
import com.example.entity.GuardianAccountLifecycle;
import com.example.exception.ForbiddenException;
import com.example.repository.AccountRepository;
import com.example.repository.GuardianAccountLifecycleRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GuardianLifecycleServiceTest {
    @Mock AccountRepository accounts;
    @Mock GuardianAccountLifecycleRepository lifecycles;
    @Mock JdbcTemplate jdbc;
    @Mock EntityManager em;
    private GuardianLifecycleService service;
    private final LocalDateTime now = LocalDateTime.of(2026, 10, 19, 12, 0);

    @BeforeEach
    void setUp() {
        service = new GuardianLifecycleService(accounts, lifecycles, jdbc, em);
    }

    @Test
    void first_guardian_use_records_only_that_roles_clock() {
        allowGuardianRole();
        when(lifecycles.findLockedByAccountId(9L)).thenReturn(Optional.empty());
        when(lifecycles.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        GuardianAccountLifecycle result = service.registerUse(account(), now);

        assertThat(result.getAccountId()).isEqualTo(9L);
        assertThat(result.getLastUsedAt()).isEqualTo(now);
        assertThat(result.getLastUnlinkedAt()).isNull();
        verifyNoInteractions(accounts);
    }

    @Test
    void existing_role_generation_is_reused_and_disconnect_evidence_is_preserved() {
        allowGuardianRole();
        GuardianAccountLifecycle value = lifecycle(now.minusDays(2));
        LocalDateTime disconnectedAt = now.minusDays(1);
        value.setLastUnlinkedAt(disconnectedAt);
        when(lifecycles.findLockedByAccountId(9L)).thenReturn(Optional.of(value));
        when(lifecycles.saveAndFlush(value)).thenReturn(value);

        assertThat(service.registerUse(account(), now)).isSameAs(value);
        assertThat(value.getId()).isEqualTo(71L);
        assertThat(value.getLastUsedAt()).isEqualTo(now);
        assertThat(value.getLastUnlinkedAt()).isEqualTo(disconnectedAt);
    }

    @Test
    void delayed_requests_never_move_the_usage_clock_backwards() {
        allowGuardianRole();
        GuardianAccountLifecycle value = lifecycle(now.plusSeconds(1));
        when(lifecycles.findLockedByAccountId(9L)).thenReturn(Optional.of(value));
        when(lifecycles.saveAndFlush(value)).thenReturn(value);

        service.registerUse(account(), now);

        assertThat(value.getLastUsedAt()).isEqualTo(now.plusSeconds(1));
    }

    @Test
    void suspended_account_cannot_start_or_recreate_guardian_lifetime() {
        Account value = account();
        value.setStatus(AccountStatus.SUSPENDED);

        assertThatThrownBy(() -> service.registerUse(value, now)).isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(lifecycles, jdbc);
    }

    @Test
    void stale_generation_cannot_refresh_the_new_guardian_lifetime() {
        when(accounts.findLockedById(9L)).thenReturn(Optional.of(account()));
        when(lifecycles.findLockedByAccountId(9L)).thenReturn(Optional.of(lifecycle(now)));

        assertThatThrownBy(() -> service.touch(9L, 70L)).isInstanceOf(ForbiddenException.class);

        verify(lifecycles, never()).saveAndFlush(any());
        verifyNoInteractions(jdbc);
    }

    @Test
    void revoked_guardian_persona_cannot_be_restored_by_activity() {
        when(accounts.findLockedById(9L)).thenReturn(Optional.of(account()));
        when(lifecycles.findLockedByAccountId(9L)).thenReturn(Optional.of(lifecycle(now)));
        when(jdbc.queryForList(contains("account_personas"), eq(Long.class), eq(9L))).thenReturn(List.of());

        assertThatThrownBy(() -> service.touch(9L, 71L)).isInstanceOf(ForbiddenException.class);

        verify(lifecycles, never()).saveAndFlush(any());
    }

    @Test
    void locked_generation_validation_rejects_a_delayed_request_without_touching_the_new_role() {
        when(accounts.findLockedById(9L)).thenReturn(Optional.of(account()));
        when(lifecycles.findLockedByAccountId(9L)).thenReturn(Optional.of(lifecycle(now)));

        assertThatThrownBy(() -> service.assertCurrent(9L, 70L)).isInstanceOf(ForbiddenException.class);

        verify(lifecycles, never()).save(any());
        verify(lifecycles, never()).saveAndFlush(any());
        verifyNoInteractions(jdbc);
    }

    @Test
    void validating_a_current_generation_does_not_count_as_use_or_extend_retention() {
        allowGuardianRole();
        GuardianAccountLifecycle value = lifecycle(now.minusDays(2));
        value.setLastUnlinkedAt(now.minusDays(1));
        when(accounts.findLockedById(9L)).thenReturn(Optional.of(account()));
        when(lifecycles.findLockedByAccountId(9L)).thenReturn(Optional.of(value));

        service.assertCurrent(9L, 71L);

        assertThat(value.getLastUsedAt()).isEqualTo(now.minusDays(2));
        assertThat(value.getLastUnlinkedAt()).isEqualTo(now.minusDays(1));
        verify(lifecycles, never()).save(any());
        verify(lifecycles, never()).saveAndFlush(any());
    }

    @Test
    void losing_one_of_multiple_links_does_not_start_the_inactive_retention_clock() {
        GuardianAccountLifecycle value = lifecycle(now.minusDays(2));
        when(accounts.findLockedById(9L)).thenReturn(Optional.of(account()));
        when(lifecycles.findLockedByAccountId(9L)).thenReturn(Optional.of(value));
        when(jdbc.queryForList(contains("student_guardian_links"), eq(Long.class), eq(9L)))
                .thenReturn(List.of(123L));

        service.disconnected(List.of(9L), now);

        assertThat(value.getLastUnlinkedAt()).isNull();
        verify(lifecycles, never()).save(any());
    }

    @Test
    void losing_the_last_link_records_the_actual_disconnect_time_without_touching_usage() {
        GuardianAccountLifecycle value = lifecycle(now.minusDays(2));
        when(accounts.findLockedById(9L)).thenReturn(Optional.of(account()));
        when(lifecycles.findLockedByAccountId(9L)).thenReturn(Optional.of(value));
        when(jdbc.queryForList(contains("student_guardian_links"), eq(Long.class), eq(9L)))
                .thenReturn(List.of());

        service.disconnected(List.of(9L, 9L), now);

        assertThat(value.getLastUnlinkedAt()).isEqualTo(now);
        assertThat(value.getLastUsedAt()).isEqualTo(now.minusDays(2));
        verify(lifecycles).save(value);
        verify(accounts).findLockedById(9L);
    }

    @Test
    void unknown_legacy_lifetime_is_not_invented_from_other_role_activity() {
        when(accounts.findLockedById(9L)).thenReturn(Optional.of(account()));
        when(lifecycles.findLockedByAccountId(9L)).thenReturn(Optional.empty());

        service.disconnected(List.of(9L), now);

        verify(lifecycles, never()).save(any());
        verifyNoInteractions(jdbc);
    }

    private Account account() {
        return Account.builder().id(9L).build();
    }

    private void allowGuardianRole() {
        when(jdbc.queryForList(contains("account_personas"), eq(Long.class), eq(9L))).thenReturn(List.of(5L));
    }

    private GuardianAccountLifecycle lifecycle(LocalDateTime usedAt) {
        return GuardianAccountLifecycle.builder().id(71L).accountId(9L).lastUsedAt(usedAt).build();
    }
}
