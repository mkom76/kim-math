package com.example.service;

import com.example.dto.GuardianAccountStatusDto;
import com.example.dto.GuardianPrivacyPurgeImpactDto;
import com.example.dto.GuardianPrivacyPurgePreviewDto;
import com.example.dto.GuardianPrivacyPurgeReason;
import com.example.dto.GuardianPrivacyPurgeRequest;
import com.example.dto.GuardianPrivacyPurgeResultDto;
import com.example.entity.Account;
import com.example.entity.AccountStatus;
import com.example.entity.GuardianAccountLifecycle;
import com.example.exception.ForbiddenException;
import com.example.repository.AccountRepository;
import com.example.repository.GuardianAccountLifecycleRepository;
import com.example.service.kakao.KakaoUnlinkService;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class GuardianPrivacyService {
    private static final String GUARDIAN_ROWS = "account_id = :accountId AND persona = 'GUARDIAN'";
    // Fixed, child-first inventory: student records and student-owned invitations are not guardian-owned.
    // New guardian-owned tables, including scalar IDs and CASCADE FKs, must be explicitly added here.
    private static final List<Reference> GUARDIAN_REFERENCES = List.of(
            new Reference("guardianLinks", "보호자의 학생 연결 이력", "student_guardian_links",
                    "guardian_account_id = :accountId"),
            new Reference("guardianConsents", "보호자 동의 이력·접속 증빙", "account_consents", GUARDIAN_ROWS),
            new Reference("guardianPersona", "보호자 역할", "account_personas", GUARDIAN_ROWS),
            new Reference("guardianLifecycle", "보호자 이용·연결 해제 시각", "guardian_account_lifecycles",
                    "account_id = :accountId AND id = :lifecycleId")
    );
    private static final List<Reference> ACCOUNT_REFERENCES = List.of(
            new Reference("oauthIdentities", "단독 보호자 계정의 카카오 로그인 연결", "oauth_identities",
                    "account_id = :accountId"),
            new Reference("loginAccount", "단독 보호자 로그인 계정", "accounts", "id = :accountId")
    );

    private final AccountRepository accounts;
    private final GuardianAccountLifecycleRepository lifecycles;
    private final GuardianPrivacyOperatorService operators;
    private final NamedParameterJdbcTemplate jdbc;
    private final EntityManager entityManager;
    private final KakaoUnlinkService kakaoUnlinkService;

    @Transactional(readOnly = true)
    public GuardianAccountStatusDto status(Long accountId, Long lifecycleId) {
        Selection selection = load(accountId, lifecycleId, false, true);
        return status(selection);
    }

    @Transactional(readOnly = true)
    public GuardianPrivacyPurgePreviewDto previewSelf(Long accountId, Long lifecycleId,
                                                     GuardianPrivacyPurgeRequest request) {
        requireSelfRequest(request, lifecycleId);
        return snapshot(load(accountId, lifecycleId, false, true), request.reason()).preview();
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public GuardianPrivacyPurgeResultDto withdraw(Long accountId, Long lifecycleId,
                                                GuardianPrivacyPurgeRequest request) {
        requireSelfRequest(request, lifecycleId);
        return erase(load(accountId, lifecycleId, true, true), request, false);
    }

    @Transactional(readOnly = true)
    public GuardianPrivacyPurgePreviewDto previewOperator(Long accountId, GuardianPrivacyPurgeRequest request) {
        operators.assertOperator();
        requireRequest(request);
        return snapshot(load(accountId, request.confirmationLifecycleId(), false, false), request.reason()).preview();
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public GuardianPrivacyPurgeResultDto purgeOperator(Long accountId, GuardianPrivacyPurgeRequest request) {
        operators.assertOperator();
        requireRequest(request);
        return erase(load(accountId, request.confirmationLifecycleId(), true, false), request, true);
    }

    @Transactional(readOnly = true)
    public List<GuardianAccountStatusDto> expired() {
        operators.assertOperator();
        LocalDateTime now = LocalDateTime.now();
        // Fetch one extra calendar day for Feb 29 clamping; Java checks the exact anniversary.
        String candidates = "SELECT g.account_id FROM guardian_account_lifecycles g "
                + "WHERE g.last_used_at IS NOT NULL AND "
                + "(CASE WHEN g.last_unlinked_at IS NULL OR g.last_used_at >= g.last_unlinked_at "
                + "THEN g.last_used_at ELSE g.last_unlinked_at END) <= :upperBound "
                + "AND EXISTS (SELECT 1 FROM account_personas p WHERE p.account_id = g.account_id "
                + "AND p.persona = 'GUARDIAN') "
                + "AND NOT EXISTS (SELECT 1 FROM student_guardian_links l "
                + "WHERE l.guardian_account_id = g.account_id AND l.status = 'ACTIVE') "
                + "ORDER BY g.last_used_at, g.id LIMIT 100 OFFSET :offset";
        MapSqlParameterSource query = new MapSqlParameterSource("upperBound", now.minusYears(3).plusDays(1));
        List<GuardianAccountStatusDto> expired = new ArrayList<>();
        int offset = 0;
        // A full page may contain only near-expiry rows. Do not let it hide expired rows after it.
        while (expired.size() < 100) {
            List<Long> ids = jdbc.queryForList(candidates, query.addValue("offset", offset), Long.class);
            for (Long id : ids) {
                GuardianAccountLifecycle lifecycle = lifecycles.findByAccountId(id).orElse(null);
                if (lifecycle == null) continue;
                GuardianAccountStatusDto value = status(new Selection(lifecycle,
                        parameters(lifecycle.getAccountId(), lifecycle.getId()), false));
                if (value.activeLinkCount() == 0 && value.purgeAfter() != null && !value.purgeAfter().isAfter(now)) {
                    expired.add(value);
                    if (expired.size() == 100) break;
                }
            }
            if (ids.size() < 100) break;
            offset += ids.size();
        }
        return List.copyOf(expired);
    }

    private GuardianPrivacyPurgeResultDto erase(Selection selection, GuardianPrivacyPurgeRequest request,
                                               boolean operator) {
        if (!request.confirmed() || !selection.lifecycle().getAccountId().equals(request.confirmationAccountId())
                || !selection.lifecycle().getId().equals(request.confirmationLifecycleId())) {
            throw new IllegalArgumentException("삭제할 보호자 계정·역할 ID와 최종 확인을 정확히 입력해주세요");
        }
        if (operator && request.reason() == GuardianPrivacyPurgeReason.USER_REQUEST && !request.identityVerified()) {
            throw new IllegalArgumentException("보호자 본인의 삭제 요청과 본인 확인을 먼저 확인해주세요");
        }
        entityManager.flush();
        // Current locking reads serialize re-link and activity with removal of this exact role generation.
        Snapshot snapshot = snapshot(selection, request.reason());
        if (!snapshot.preview().eligible()) {
            throw new IllegalArgumentException(String.join(" / ", snapshot.preview().blockers()));
        }
        List<String> subjects = snapshot.preview().accountWillBeDeleted()
                ? jdbc.queryForList("SELECT provider_subject FROM oauth_identities "
                        + "WHERE account_id = :accountId AND provider = 'KAKAO' FOR UPDATE",
                        selection.parameters(), String.class)
                : List.of();
        // Only persist the minimum unlink identifier here; never call an external provider during erasure.
        subjects.forEach(kakaoUnlinkService::enqueueForOperator);
        for (Deletion deletion : snapshot.deletions()) {
            Reference reference = deletion.reference();
            int deleted = jdbc.update("DELETE FROM " + reference.table() + " WHERE " + reference.where(),
                    selection.parameters());
            if (deleted != deletion.count()) {
                throw new IllegalStateException("삭제 대상이 변경되었습니다. 새 미리보기를 확인해주세요");
            }
        }
        entityManager.clear();
        return new GuardianPrivacyPurgeResultDto(selection.lifecycle().getAccountId(), selection.lifecycle().getId(),
                snapshot.preview().impacts(), snapshot.preview().accountWillBeDeleted(), subjects.size());
    }

    private Selection load(Long accountId, Long lifecycleId, boolean lock, boolean requireActive) {
        if (accountId == null || lifecycleId == null) {
            throw new ForbiddenException("보호자 역할의 인증 정보를 확인할 수 없습니다");
        }
        Account account = (lock ? accounts.findLockedById(accountId) : accounts.findById(accountId))
                .orElseThrow(() -> new ForbiddenException("보호자 계정을 찾을 수 없습니다"));
        if (requireActive && account.getStatus() != AccountStatus.ACTIVE) {
            throw new ForbiddenException("활성 보호자 계정이 필요합니다");
        }
        GuardianAccountLifecycle lifecycle = (lock ? lifecycles.findLockedByAccountId(accountId)
                : lifecycles.findByAccountId(accountId))
                .filter(value -> lifecycleId.equals(value.getId()))
                .orElseThrow(() -> new ForbiddenException("보호자 역할이 변경되었습니다. 다시 로그인해주세요"));
        MapSqlParameterSource parameters = parameters(accountId, lifecycleId);
        if (count("account_personas", GUARDIAN_ROWS, parameters, lock) != 1) {
            throw new ForbiddenException("보호자 역할이 없습니다");
        }
        return new Selection(lifecycle, parameters, lock);
    }

    private Snapshot snapshot(Selection selection, GuardianPrivacyPurgeReason reason) {
        GuardianAccountStatusDto status = status(selection);
        List<String> blockers = new ArrayList<>();
        if (reason == GuardianPrivacyPurgeReason.RETENTION_EXPIRED) {
            if (status.activeLinkCount() > 0) {
                blockers.add("연결 중인 학생이 있어 기간 만료 삭제를 할 수 없습니다");
            }
            if (status.purgeAfter() == null) {
                blockers.add("확정된 보호자 이용 시각이 없어 보유 기간을 판정할 수 없습니다");
            } else if (status.purgeAfter().isAfter(LocalDateTime.now())) {
                blockers.add("연결과 이용이 없는 3년의 보유 기간이 아직 끝나지 않았습니다");
            }
        }
        boolean deleteAccount = !accountHasOtherReferences(selection);
        List<Deletion> deletions = new ArrayList<>();
        GUARDIAN_REFERENCES.forEach(reference -> deletions.add(new Deletion(reference,
                count(reference.table(), reference.where(), selection))));
        if (deleteAccount) {
            ACCOUNT_REFERENCES.forEach(reference -> deletions.add(new Deletion(reference,
                    count(reference.table(), reference.where(), selection))));
        }
        List<GuardianPrivacyPurgeImpactDto> impacts = deletions.stream().map(deletion ->
                new GuardianPrivacyPurgeImpactDto(deletion.reference().key(), deletion.reference().label(),
                        deletion.count())).toList();
        GuardianPrivacyPurgePreviewDto preview = new GuardianPrivacyPurgePreviewDto(status.accountId(),
                status.lifecycleId(), reason, status.lastUsedAt(), status.lastUnlinkedAt(), status.purgeAfter(),
                status.activeLinkCount(), impacts, List.copyOf(blockers), blockers.isEmpty(), deleteAccount,
                deleteAccount ? null : "교사·학생 역할 또는 다른 기록이 연결된 공통 로그인 계정과 카카오 연결은 유지됩니다.",
                deleteAccount && count("oauth_identities", "account_id = :accountId AND provider = 'KAKAO'",
                        selection) > 0);
        return new Snapshot(preview, deletions);
    }

    private GuardianAccountStatusDto status(Selection selection) {
        GuardianAccountLifecycle lifecycle = selection.lifecycle();
        long active = count("student_guardian_links", "guardian_account_id = :accountId AND status = 'ACTIVE'",
                selection);
        LocalDateTime started = active == 0 ? retentionStartedAt(lifecycle.getLastUsedAt(),
                lifecycle.getLastUnlinkedAt()) : null;
        return new GuardianAccountStatusDto(lifecycle.getAccountId(), lifecycle.getId(), active,
                lifecycle.getLastUsedAt(), lifecycle.getLastUnlinkedAt(), started,
                started == null ? null : started.plusYears(3));
    }

    private boolean accountHasOtherReferences(Selection selection) {
        return count("account_personas", "account_id = :accountId AND persona <> 'GUARDIAN'", selection) > 0
                || count("account_consents", "account_id = :accountId AND persona <> 'GUARDIAN'", selection) > 0
                || count("teachers", "account_id = :accountId", selection) > 0
                || count("students", "account_id = :accountId", selection) > 0
                || count("student_consents", "account_id = :accountId", selection) > 0;
    }

    static LocalDateTime retentionStartedAt(LocalDateTime lastUsedAt, LocalDateTime lastUnlinkedAt) {
        // Do not invent the last use of legacy data. A confirmed role use starts its lifecycle.
        if (lastUsedAt == null) return null;
        return lastUnlinkedAt != null && lastUnlinkedAt.isAfter(lastUsedAt) ? lastUnlinkedAt : lastUsedAt;
    }

    private void requireSelfRequest(GuardianPrivacyPurgeRequest request, Long lifecycleId) {
        requireRequest(request);
        if (request.reason() != GuardianPrivacyPurgeReason.USER_REQUEST
                || !request.confirmationLifecycleId().equals(lifecycleId)) {
            throw new ForbiddenException("본인의 현재 보호자 역할에 대한 탈퇴만 요청할 수 있습니다");
        }
    }

    private void requireRequest(GuardianPrivacyPurgeRequest request) {
        if (request == null || request.reason() == null || request.confirmationLifecycleId() == null) {
            throw new IllegalArgumentException("보호자 역할과 삭제 사유를 확인해주세요");
        }
    }

    private MapSqlParameterSource parameters(Long accountId, Long lifecycleId) {
        return new MapSqlParameterSource("accountId", accountId).addValue("lifecycleId", lifecycleId);
    }

    private long count(String table, String where, Selection selection) {
        return count(table, where, selection.parameters(), selection.locked());
    }

    private long count(String table, String where, MapSqlParameterSource parameters, boolean lock) {
        if (lock) {
            // Operator authorization can establish a RR snapshot before Account is locked. Current reads
            // must also cover references, so a newly linked student/role cannot be missed after waiting.
            return jdbc.queryForList("SELECT id FROM " + table + " WHERE " + where + " FOR UPDATE",
                    parameters, Long.class).size();
        }
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + where, parameters, Long.class);
        return value == null ? 0 : value;
    }

    private record Reference(String key, String label, String table, String where) {}
    private record Deletion(Reference reference, long count) {}
    private record Selection(GuardianAccountLifecycle lifecycle, MapSqlParameterSource parameters, boolean locked) {}
    private record Snapshot(GuardianPrivacyPurgePreviewDto preview, List<Deletion> deletions) {}
}
