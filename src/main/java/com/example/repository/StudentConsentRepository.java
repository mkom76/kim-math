package com.example.repository;

import com.example.entity.StudentConsent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface StudentConsentRepository extends JpaRepository<StudentConsent, Long> {
    Optional<StudentConsent> findByToken(String token);
    List<StudentConsent> findByStudentIdOrderByIdDesc(Long studentId);

    @Query("select (count(c) > 0) from StudentConsent c where c.studentId = :studentId "
            + "and c.consentVersion = :version and c.signerType = 'STUDENT' "
            + "and c.minimumAgeConfirmed >= :minimumAge and c.consentedAt is not null "
            + "and c.consentMethod in ('KAKAO_SELF_SIGNUP', 'SESSION_RECONSENT')")
    boolean hasCurrentStudentConsent(@Param("studentId") Long studentId,
                                     @Param("version") String version,
                                     @Param("minimumAge") int minimumAge);
}
