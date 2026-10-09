package com.example.repository;

import com.example.entity.GuardianInvitation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.time.LocalDateTime;

public interface GuardianInvitationRepository extends JpaRepository<GuardianInvitation, Long> {
    boolean existsByStudentId(Long studentId);

    @Query("select invitation.studentId from GuardianInvitation invitation where invitation.tokenHash = :tokenHash")
    Optional<Long> findStudentIdByTokenHash(@Param("tokenHash") String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<GuardianInvitation> findByTokenHash(String tokenHash);

    @Modifying(flushAutomatically = true)
    @Query("update GuardianInvitation invitation set invitation.revokedAt = :revokedAt "
            + "where invitation.studentId = :studentId and invitation.usedAt is null and invitation.revokedAt is null")
    int revokeUnusedByStudentId(@Param("studentId") Long studentId,
                               @Param("revokedAt") LocalDateTime revokedAt);
}
