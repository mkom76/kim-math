package com.example.repository;

import com.example.entity.StudentConsent;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface StudentConsentRepository extends JpaRepository<StudentConsent, Long> {
    Optional<StudentConsent> findByToken(String token);
    @Query("select c.studentId from StudentConsent c where c.token = :token")
    Optional<Long> findStudentIdByToken(@Param("token") String token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<StudentConsent> findLockedByToken(String token);

    @Modifying
    @Query("update StudentConsent c set c.token = null where c.studentId = :studentId "
            + "and c.token is not null and c.consentedAt is null")
    int revokePendingLinks(@Param("studentId") Long studentId);

    List<StudentConsent> findByStudentIdOrderByIdDesc(Long studentId);

    @Query("select (count(c) > 0) from StudentConsent c where c.studentId = :studentId "
            + "and c.consentVersion = :version and c.signerType = 'STUDENT' "
            + "and c.minimumAgeConfirmed >= :minimumAge and c.consentedAt is not null "
            + "and c.consentMethod in ('KAKAO_SELF_SIGNUP', 'SESSION_RECONSENT')")
    boolean hasCurrentStudentConsent(@Param("studentId") Long studentId,
                                     @Param("version") String version,
                                     @Param("minimumAge") int minimumAge);
}
