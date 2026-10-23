package com.example.controller;

import com.example.entity.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class GuardianControllerTest {
    @Autowired private MockMvc mockMvc;
    @PersistenceContext private EntityManager em;

    private Account guardian;
    private GuardianAccountLifecycle guardianLifecycle;
    private Academy academy;
    private AcademyClass currentClass;
    private AcademyClass completedClass;
    private Student student;

    @BeforeEach
    void setUp() {
        guardian = Account.builder().build();
        em.persist(guardian);
        em.persist(AccountPersonaGrant.builder().account(guardian).persona(AccountPersona.GUARDIAN).build());
        guardianLifecycle = GuardianAccountLifecycle.builder().accountId(guardian.getId())
                .lastUsedAt(LocalDateTime.now().minusDays(1).truncatedTo(java.time.temporal.ChronoUnit.MICROS)).build();
        em.persist(guardianLifecycle);
        academy = Academy.builder().name("보호자 테스트 학원").build();
        em.persist(academy);
        currentClass = persistClass("현재반", academy);
        completedClass = persistClass("종강반", academy);
        completedClass.setEndedAt(LocalDateTime.now().minusMonths(1));
        student = persistStudent("연결 학생", currentClass);
        persistLink(student);
        persistEnrollment(currentClass, StudentClassEnrollmentStatus.ACTIVE);
        persistEnrollment(completedClass, StudentClassEnrollmentStatus.COMPLETED);
        persistLearningRecords(student, currentClass, "현재반", LocalDate.now());
        persistLearningRecords(student, completedClass, "종강반", LocalDate.now().minusMonths(1));
        // Another student's records in the same class must not be included.
        persistLearningRecords(persistStudent("다른 학생", currentClass), currentClass, "다른 학생", LocalDate.now().minusDays(1));
        flushAndClear();
    }

    @Test
    void defaultsToActiveClassAndReturnsOnlySelectedStudentClassRecords() throws Exception {
        mockMvc.perform(get("/api/guardian/students/{id}", student.getId()).session(guardianSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selectedClassId").value(currentClass.getId()))
                .andExpect(jsonPath("$.classes", hasSize(2)))
                .andExpect(jsonPath("$.lessons", hasSize(1)))
                .andExpect(jsonPath("$.lessons[0].instructorFeedback").value("현재반 피드백"))
                .andExpect(jsonPath("$.homeworks", hasSize(1)))
                .andExpect(jsonPath("$.homeworks[0].title").value("현재반 숙제"))
                .andExpect(jsonPath("$.tests", hasSize(1)))
                .andExpect(jsonPath("$.tests[0].title").value("현재반 시험"));
    }

    @Test
    void allowsReadOnlyCompletedClassAlongsideActiveClass() throws Exception {
        mockMvc.perform(get("/api/guardian/students/{id}", student.getId())
                        .param("classId", completedClass.getId().toString()).session(guardianSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selectedClassId").value(completedClass.getId()))
                .andExpect(jsonPath("$.lessons", hasSize(1)))
                .andExpect(jsonPath("$.lessons[0].instructorFeedback").value("종강반 피드백"))
                .andExpect(jsonPath("$.homeworks[0].title").value("종강반 숙제"))
                .andExpect(jsonPath("$.tests[0].title").value("종강반 시험"));
    }

    @Test
    void rejectsUnenrolledClassWithoutExposingItsRecords() throws Exception {
        AcademyClass unrelatedClass = persistClass("다른 반", em.find(Academy.class, academy.getId()));
        flushAndClear();

        mockMvc.perform(get("/api/guardian/students/{id}", student.getId())
                        .param("classId", unrelatedClass.getId().toString()).session(guardianSession()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("반 열람 권한이 없습니다."))
                .andExpect(jsonPath("$.lessons").doesNotExist());
    }

    @Test
    void rejectsUnlinkedStudent() throws Exception {
        Student unlinked = persistStudent("연결 안 된 학생", em.find(AcademyClass.class, currentClass.getId()));
        flushAndClear();

        mockMvc.perform(get("/api/guardian/students/{id}", unlinked.getId()).session(guardianSession()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.student").doesNotExist());
    }

    @Test
    void stopsListingAndReadingStudentAfterConsentWithdrawal() throws Exception {
        em.find(Student.class, student.getId()).setStatus(StudentStatus.REVOKED);
        flushAndClear();

        mockMvc.perform(get("/api/guardian/students").session(guardianSession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(get("/api/guardian/students/{id}", student.getId()).session(guardianSession()))
                .andExpect(status().isForbidden());
    }

    @Test
    void unlinkingLastStudentRevokesAccessButPreservesGuardianAccountAndSession() throws Exception {
        Account account = em.find(Account.class, guardian.getId());
        OAuthIdentity identity = OAuthIdentity.builder().account(account).provider(OAuthProvider.KAKAO)
                .providerSubject("guardian-retained-after-unlink").build();
        em.persist(identity);
        flushAndClear();
        MockHttpSession session = guardianSession();

        mockMvc.perform(delete("/api/guardian/students/{id}", student.getId()).session(session).with(csrf()))
                .andExpect(status().isNoContent());
        flushAndClear();

        assertThat(em.find(Account.class, guardian.getId()).getStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(em.find(OAuthIdentity.class, identity.getId())).isNotNull();
        assertThat(em.find(Student.class, student.getId())).isNotNull();
        assertThat(em.createQuery("select l.status from StudentGuardianLink l where l.guardianAccountId = :accountId and l.studentId = :studentId", GuardianLinkStatus.class)
                .setParameter("accountId", guardian.getId()).setParameter("studentId", student.getId())
                .getSingleResult()).isEqualTo(GuardianLinkStatus.REVOKED);
        mockMvc.perform(get("/api/guardian/students").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(get("/api/guardian/students/{id}", student.getId()).session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("GUARDIAN"));
        assertThat(session.getAttribute("userId")).isEqualTo(guardian.getId());
    }

    @Test
    void unlinking_one_of_multiple_students_does_not_start_retention_or_touch_last_use() throws Exception {
        Student other = persistStudent("두 번째 학생", em.find(AcademyClass.class, currentClass.getId()));
        persistLink(other);
        LocalDateTime originalUse = guardianLifecycle.getLastUsedAt();
        flushAndClear();

        mockMvc.perform(delete("/api/guardian/students/{id}", student.getId()).session(guardianSession()).with(csrf()))
                .andExpect(status().isNoContent());
        flushAndClear();

        GuardianAccountLifecycle value = em.find(GuardianAccountLifecycle.class, guardianLifecycle.getId());
        assertThat(value.getLastUnlinkedAt()).isNull();
        assertThat(value.getLastUsedAt()).isEqualTo(originalUse);
    }

    @Test
    void repeated_unlink_does_not_extend_the_last_actual_disconnect_time() throws Exception {
        mockMvc.perform(delete("/api/guardian/students/{id}", student.getId()).session(guardianSession()).with(csrf()))
                .andExpect(status().isNoContent());
        LocalDateTime actualDisconnect = LocalDateTime.of(2026, 10, 1, 12, 0);
        em.find(GuardianAccountLifecycle.class, guardianLifecycle.getId()).setLastUnlinkedAt(actualDisconnect);
        flushAndClear();

        mockMvc.perform(delete("/api/guardian/students/{id}", student.getId()).session(guardianSession()).with(csrf()))
                .andExpect(status().isNoContent());
        flushAndClear();

        assertThat(em.find(GuardianAccountLifecycle.class, guardianLifecycle.getId()).getLastUnlinkedAt())
                .isEqualTo(actualDisconnect);
    }

    @Test
    void student_revoking_all_guardians_records_the_disconnect_without_refreshing_guardian_use() throws Exception {
        LocalDateTime originalUse = guardianLifecycle.getLastUsedAt();
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", student.getId());
        session.setAttribute("userRole", "STUDENT");
        session.setAttribute("studentAcademyId", academy.getId());

        mockMvc.perform(delete("/api/guardian/links").session(session).with(csrf())).andExpect(status().isNoContent());
        flushAndClear();

        GuardianAccountLifecycle value = em.find(GuardianAccountLifecycle.class, guardianLifecycle.getId());
        assertThat(value.getLastUnlinkedAt()).isAfter(LocalDateTime.now().minusMinutes(1));
        assertThat(value.getLastUsedAt()).isEqualTo(originalUse);
    }

    @Test
    void stopsReadingWhenGuardianAccountIsSuspended() throws Exception {
        em.find(Account.class, guardian.getId()).setStatus(AccountStatus.SUSPENDED);
        flushAndClear();

        MockHttpSession session = guardianSession();
        mockMvc.perform(get("/api/guardian/students").session(session))
                .andExpect(status().isUnauthorized());
        assertNull(session.getAttribute("userId"));
        assertNull(session.getAttribute("role"));
        assertNull(session.getAttribute("SPRING_SECURITY_CONTEXT"));
        mockMvc.perform(get("/api/guardian/students/{id}", student.getId()).session(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsCorruptedCrossAcademyMembership() throws Exception {
        Academy otherAcademy = Academy.builder().name("다른 학원").build();
        em.persist(otherAcademy);
        AcademyClass otherClass = persistClass("다른 학원 반", otherAcademy);
        persistEnrollment(otherClass, StudentClassEnrollmentStatus.ACTIVE);
        flushAndClear();

        mockMvc.perform(get("/api/guardian/students/{id}", student.getId())
                        .param("classId", otherClass.getId().toString()).session(guardianSession()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("반 열람 권한이 없습니다."));
    }

    @Test
    void supportsLegacyStudentWithoutEnrollmentRows() throws Exception {
        Student legacy = persistStudent("이전 구조 학생", em.find(AcademyClass.class, currentClass.getId()));
        persistLink(legacy);
        flushAndClear();

        mockMvc.perform(get("/api/guardian/students/{id}", legacy.getId()).session(guardianSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.classes", hasSize(1)))
                .andExpect(jsonPath("$.selectedClassId").value(currentClass.getId()))
                .andExpect(jsonPath("$.lessons", hasSize(0)));
    }

    @Test
    void requiresGuardianRole() throws Exception {
        MockHttpSession studentSession = new MockHttpSession();
        studentSession.setAttribute("userId", student.getId());
        studentSession.setAttribute("userRole", "STUDENT");

        mockMvc.perform(get("/api/guardian/students/{id}", student.getId()).session(studentSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/guardian/students/{id}", student.getId()))
                .andExpect(status().isUnauthorized());
    }

    private AcademyClass persistClass(String name, Academy targetAcademy) {
        AcademyClass academyClass = AcademyClass.builder().name(name).academy(targetAcademy).build();
        em.persist(academyClass);
        return academyClass;
    }

    private Student persistStudent(String name, AcademyClass academyClass) {
        Student value = Student.builder().name(name).grade("고1").school("학교")
                .academy(academyClass.getAcademy()).academyClass(academyClass).build();
        em.persist(value);
        return value;
    }

    private void persistLink(Student value) {
        em.persist(StudentGuardianLink.builder().guardianAccountId(guardian.getId()).studentId(value.getId())
                .verificationMethod("STUDENT_INVITE_AND_PHONE_LAST4").verifiedAt(LocalDateTime.now()).build());
    }

    private void persistEnrollment(AcademyClass academyClass, StudentClassEnrollmentStatus enrollmentStatus) {
        em.persist(StudentClassEnrollment.builder().student(em.find(Student.class, student.getId()))
                .academyClass(academyClass).status(enrollmentStatus).startedAt(LocalDateTime.now().minusMonths(2)).build());
    }

    private void persistLearningRecords(Student value, AcademyClass academyClass, String label, LocalDate date) {
        Lesson lesson = Lesson.builder().academy(academyClass.getAcademy()).academyClass(academyClass)
                .lessonDate(date).build();
        em.persist(lesson);
        em.persist(StudentLesson.builder().student(value).lesson(lesson).instructorFeedback(label + " 피드백").build());
        Homework homework = Homework.builder().title(label + " 숙제").questionCount(10)
                .academy(academyClass.getAcademy()).academyClass(academyClass).dueDate(date).build();
        em.persist(homework);
        em.persist(StudentHomework.builder().student(value).homework(homework).incorrectCount(1).build());
        com.example.entity.Test exam = com.example.entity.Test.builder().title(label + " 시험")
                .academy(academyClass.getAcademy()).academyClass(academyClass).build();
        em.persist(exam);
        em.persist(StudentSubmission.builder().student(value).test(exam).totalScore(90)
                .submittedAt(date.atStartOfDay()).build());
    }

    private void flushAndClear() {
        em.flush();
        em.clear();
    }

    private MockHttpSession guardianSession() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", guardian.getId());
        session.setAttribute("userRole", "GUARDIAN");
        session.setAttribute("guardianLifecycleId", guardianLifecycle.getId());
        return session;
    }
}
