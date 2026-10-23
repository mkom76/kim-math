package com.example.repository;

import com.example.entity.GuardianLinkStatus;
import com.example.entity.StudentGuardianLink;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;

public interface StudentGuardianLinkRepository extends JpaRepository<StudentGuardianLink, Long> {
    boolean existsByStudentId(Long studentId);

    List<StudentGuardianLink> findByGuardianAccountIdAndStatus(Long accountId, GuardianLinkStatus status);
    Optional<StudentGuardianLink> findByGuardianAccountIdAndStudentId(Long accountId, Long studentId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from StudentGuardianLink l where l.guardianAccountId = :accountId and l.studentId = :studentId")
    Optional<StudentGuardianLink> findLockedByGuardianAccountIdAndStudentId(@Param("accountId") Long accountId,
                                                                          @Param("studentId") Long studentId);
    boolean existsByGuardianAccountIdAndStatus(Long accountId, GuardianLinkStatus status);
    List<StudentGuardianLink> findByStudentIdAndStatus(Long studentId, GuardianLinkStatus status);

    @Query("select distinct l.guardianAccountId from StudentGuardianLink l where l.studentId = :studentId and l.status = :status")
    List<Long> findGuardianAccountIdsByStudentIdAndStatus(@Param("studentId") Long studentId,
                                                        @Param("status") GuardianLinkStatus status);
}
