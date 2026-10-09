package com.example.repository;

import com.example.entity.GuardianLinkStatus;
import com.example.entity.StudentGuardianLink;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface StudentGuardianLinkRepository extends JpaRepository<StudentGuardianLink, Long> {
    boolean existsByStudentId(Long studentId);

    List<StudentGuardianLink> findByGuardianAccountIdAndStatus(Long accountId, GuardianLinkStatus status);
    Optional<StudentGuardianLink> findByGuardianAccountIdAndStudentId(Long accountId, Long studentId);
    boolean existsByGuardianAccountIdAndStatus(Long accountId, GuardianLinkStatus status);
    List<StudentGuardianLink> findByStudentIdAndStatus(Long studentId, GuardianLinkStatus status);
}
