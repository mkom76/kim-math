package com.example.service.kakao;

import com.example.config.KakaoUnlinkProperties;
import com.example.config.security.TenantContext;
import com.example.dto.KakaoUnlinkJobDto;
import com.example.dto.KakaoUnlinkRetryRequest;
import com.example.dto.KakaoUnlinkRetryResult;
import com.example.entity.KakaoUnlinkJob;
import com.example.entity.OAuthProvider;
import com.example.exception.ForbiddenException;
import com.example.repository.KakaoUnlinkJobRepository;
import com.example.repository.OAuthIdentityRepository;
import com.example.service.AuthorizationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class KakaoUnlinkService {
    private final KakaoUnlinkJobRepository jobs;
    private final OAuthIdentityRepository identities;
    private final KakaoUnlinkProperties properties;
    private final KakaoUnlinkClient client;
    private final AuthorizationService authorizationService;

    /** Persist before deleting the identity, in exactly the same database transaction. No HTTP here. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(Long academyId, String providerSubject) {
        if (academyId == null || providerSubject == null || providerSubject.isBlank()
                || providerSubject.length() > 191) {
            throw new IllegalArgumentException("카카오 연결 해제 대상을 확인할 수 없습니다");
        }
        var existing = jobs.findLockedByProviderSubject(providerSubject);
        if (existing.isPresent()) {
            if (!academyId.equals(existing.get().getAcademyId())) {
                throw new IllegalArgumentException("카카오 연결 해제 작업의 학원 정보가 일치하지 않습니다");
            }
            return;
        }
        jobs.save(KakaoUnlinkJob.builder().academyId(academyId).providerSubject(providerSubject).build());
    }

    /** A newly created login must not be disconnected by an older deletion job. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void assertNotPending(String providerSubject) {
        // A locking/current read must join and remain held through signup's transaction.
        // InnoDB RR also locks the unique-index gap when no job exists, so purge must enqueue
        // before deleting the old identity. A snapshot/exists check would allow a stale signup
        // to create a fresh identity while a committed older unlink job is executing.
        if (jobs.findLockedByProviderSubject(providerSubject).isPresent()) {
            throw new KakaoAuthException("KAKAO_UNLINK_PENDING",
                    "이전 계정의 카카오 연결 해제가 진행 중입니다. 관리자에게 문의해주세요.");
        }
    }

    @Transactional(readOnly = true)
    public List<KakaoUnlinkJobDto> pending() {
        return jobs.findTop100ByAcademyIdOrderByCreatedAtAscIdAsc(requireAdmin().academyId())
                .stream().map(KakaoUnlinkJobDto::from).toList();
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public KakaoUnlinkRetryResult retry(Long jobId, KakaoUnlinkRetryRequest request) {
        TenantContext.Context context = requireAdmin();
        if (jobId == null || request == null || !jobId.equals(request.confirmationJobId())) {
            throw new IllegalArgumentException("연결 해제할 작업 ID를 정확히 입력해주세요");
        }
        KakaoUnlinkJob job = jobs.findLockedById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("카카오 연결 해제 작업을 찾을 수 없습니다"));
        if (!context.academyId().equals(job.getAcademyId())) {
            throw new ForbiddenException("다른 학원의 카카오 연결 해제 작업에 접근할 수 없습니다");
        }
        job.setAttempts(job.getAttempts() + 1);
        if (identities.findByProviderAndProviderSubject(OAuthProvider.KAKAO, job.getProviderSubject()).isPresent()) {
            return failed(job, "LIVE_IDENTITY");
        }
        if (!properties.isConfigured()) {
            return failed(job, "NOT_CONFIGURED");
        }
        KakaoUnlinkClient.Outcome outcome;
        try {
            outcome = client.unlink(job.getProviderSubject());
        } catch (RuntimeException ignored) {
            // Keep even an unexpected client implementation's exception out of persistence/logging.
            outcome = KakaoUnlinkClient.Outcome.KAKAO_UNAVAILABLE;
        }
        if (outcome == KakaoUnlinkClient.Outcome.COMPLETED) {
            jobs.delete(job);
            return new KakaoUnlinkRetryResult(job.getId(), true, null);
        }
        return failed(job, outcome == null ? "INVALID_RESPONSE" : outcome.name());
    }

    private KakaoUnlinkRetryResult failed(KakaoUnlinkJob job, String failure) {
        job.setLastFailure(failure);
        return new KakaoUnlinkRetryResult(job.getId(), false, failure);
    }

    private TenantContext.Context requireAdmin() {
        authorizationService.assertIsAcademyAdmin();
        TenantContext.Context context = TenantContext.current();
        if (context.academyId() == null || context.teacherId() == null) {
            throw new ForbiddenException("활성 학원 관리자 정보를 확인할 수 없습니다");
        }
        return context;
    }
}
