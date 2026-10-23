package com.example.repository;

import com.example.entity.KakaoUnlinkJob;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface KakaoUnlinkJobRepository extends JpaRepository<KakaoUnlinkJob, Long> {
    Optional<KakaoUnlinkJob> findByProviderSubject(String providerSubject);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select job from KakaoUnlinkJob job where job.providerSubject = :subject")
    Optional<KakaoUnlinkJob> findLockedByProviderSubject(String subject);

    List<KakaoUnlinkJob> findTop100ByAcademyIdOrderByCreatedAtAscIdAsc(Long academyId);

    List<KakaoUnlinkJob> findTop100ByAcademyIdIsNullOrderByCreatedAtAscIdAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select job from KakaoUnlinkJob job where job.id = :id")
    Optional<KakaoUnlinkJob> findLockedById(Long id);
}
