package com.example.repository;

import com.example.config.JpaAuditingConfig;
import com.example.entity.Account;
import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.GuardianLinkStatus;
import com.example.entity.Student;
import com.example.entity.StudentGuardianLink;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaAuditingConfig.class)
@ActiveProfiles("test")
class StudentGuardianLinkRepositoryTest {

    @Autowired
    private StudentGuardianLinkRepository linkRepository;

    @Autowired
    private org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager em;

    @Test
    void allowsMultipleGuardiansForOneStudent() {
        Academy academy = em.persist(Academy.builder().name("학원A").build());
        AcademyClass academyClass = em.persist(AcademyClass.builder()
                .name("반1").academy(academy).build());
        Student student = em.persist(Student.builder()
                .name("학생1").grade("고1").school("학교A")
                .academy(academy).academyClass(academyClass).build());
        Account firstGuardian = em.persist(Account.builder().build());
        Account secondGuardian = em.persist(Account.builder().build());

        linkRepository.save(link(firstGuardian.getId(), student.getId()));
        linkRepository.save(link(secondGuardian.getId(), student.getId()));
        linkRepository.flush();

        assertThat(linkRepository.findByStudentIdAndStatus(student.getId(), GuardianLinkStatus.ACTIVE))
                .extracting(StudentGuardianLink::getGuardianAccountId)
                .containsExactlyInAnyOrder(firstGuardian.getId(), secondGuardian.getId());
    }

    private StudentGuardianLink link(Long guardianAccountId, Long studentId) {
        return StudentGuardianLink.builder()
                .guardianAccountId(guardianAccountId)
                .studentId(studentId)
                .status(GuardianLinkStatus.ACTIVE)
                .verificationMethod("STUDENT_INVITE_AND_PHONE_LAST4")
                .verifiedAt(LocalDateTime.now())
                .build();
    }
}
