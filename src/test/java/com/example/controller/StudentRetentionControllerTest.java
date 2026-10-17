package com.example.controller;

import com.example.entity.*;
import com.example.service.StudentClassEnrollmentService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class StudentRetentionControllerTest {
    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired StudentClassEnrollmentService enrollmentService;
    Academy academy;
    Teacher admin;
    AcademyClass clazz;
    Student student;
    StudentClassEnrollment enrollment;

    @BeforeEach
    void setUp() {
        academy = Academy.builder().name("보유 정책 학원").build();
        em.persist(academy);
        admin = Teacher.builder().name("관리자").username("retention-admin").pin("123456").build();
        em.persist(admin);
        em.persist(TeacherAcademy.builder().teacherId(admin.getId()).academyId(academy.getId())
                .role(TeacherAcademyRole.ACADEMY_ADMIN).build());
        clazz = AcademyClass.builder().name("종료된 수강").academy(academy).ownerTeacherId(admin.getId()).build();
        em.persist(clazz);
        student = Student.builder().name("학생").school("학교").grade("고1").academy(academy)
                .academyClass(clazz).status(StudentStatus.ACTIVE).build();
        em.persist(student);
        enrollment = StudentClassEnrollment.builder().student(student).academyClass(clazz)
                .status(StudentClassEnrollmentStatus.COMPLETED).startedAt(LocalDateTime.now().minusMonths(4))
                .endedAt(LocalDateTime.now().minusMonths(1)).endReason("MANUAL_COMPLETION").build();
        em.persist(enrollment);
        em.flush();
    }

    @Test
    void finalWithdrawalIsExplicitAndRepeatingItDoesNotExtendRetention() throws Exception {
        assertThat(student.getWithdrawnAt()).isNull();
        mvc.perform(post(path("withdraw")).session(session(TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json").content(confirmation(student.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.withdrawnAt").exists())
                .andExpect(jsonPath("$.purgeAfter").exists())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        em.flush();
        LocalDateTime recorded = student.getWithdrawnAt();
        assertThat(recorded).isNotNull();
        assertThat(com.example.dto.StudentDto.from(student).getPurgeAfter()).isEqualTo(recorded.plusYears(3));

        mvc.perform(post(path("withdraw")).session(session(TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json").content(confirmation(student.getId())))
                .andExpect(status().isOk());
        assertThat(student.getWithdrawnAt()).isEqualTo(recorded);
    }

    @ParameterizedTest
    @EnumSource(value = StudentClassEnrollmentStatus.class, names = {"ACTIVE", "SCHEDULED"})
    void cannotConfirmWithdrawalWhileAnyEnrollmentIsOngoing(StudentClassEnrollmentStatus status) throws Exception {
        enrollment.setStatus(status);
        em.flush();
        mvc.perform(post(path("withdraw")).session(session(TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json").content(confirmation(student.getId())))
                .andExpect(status().isBadRequest());
        assertThat(student.getWithdrawnAt()).isNull();
    }

    @Test
    void confirmationMustMatchTheTargetStudent() throws Exception {
        mvc.perform(post(path("withdraw")).session(session(TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json").content(confirmation(student.getId() + 1)))
                .andExpect(status().isBadRequest());
        assertThat(student.getWithdrawnAt()).isNull();
    }

    @Test
    void teacherAndOtherAcademyCannotConfirmWithdrawal() throws Exception {
        mvc.perform(post(path("withdraw")).session(session(TeacherAcademyRole.TEACHER))
                        .contentType("application/json").content(confirmation(student.getId())))
                .andExpect(status().isForbidden());
        Academy other = Academy.builder().name("다른 학원").build();
        em.persist(other);
        em.persist(TeacherAcademy.builder().teacherId(admin.getId()).academyId(other.getId())
                .role(TeacherAcademyRole.ACADEMY_ADMIN).build());
        em.flush();
        MockHttpSession foreign = session(TeacherAcademyRole.ACADEMY_ADMIN);
        foreign.setAttribute("activeAcademyId", other.getId());
        mvc.perform(post(path("withdraw")).session(foreign)
                        .contentType("application/json").content(confirmation(student.getId())))
                .andExpect(status().isForbidden());
        assertThat(student.getWithdrawnAt()).isNull();
    }

    @Test
    void reenrollmentRequiresExplicitRestorationAndDoesNotRestoreRevokedConsent() throws Exception {
        student.setWithdrawnAt(LocalDateTime.now().minusYears(2));
        student.setStatus(StudentStatus.REVOKED);
        em.flush();
        mvc.perform(post("/api/students/{id}/enrollments", student.getId())
                        .session(session(TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json").content("{\"classId\":" + clazz.getId() + "}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(path("restore")).session(session(TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json").content(confirmation(student.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.withdrawnAt").doesNotExist())
                .andExpect(jsonPath("$.purgeAfter").doesNotExist())
                .andExpect(jsonPath("$.status").value("REVOKED"));
        assertThat(student.getWithdrawnAt()).isNull();
        assertThat(student.getStatus()).isEqualTo(StudentStatus.REVOKED);
    }

    @Test
    void reopeningClassDoesNotImplicitlyReenrollAWithdrawnStudent() {
        student.setWithdrawnAt(LocalDateTime.now().minusDays(1));
        enrollment.setEndReason("CLASS_ENDED");
        em.flush();
        enrollmentService.reopenClassEnrollments(clazz.getId());
        em.flush();
        assertThat(enrollment.getStatus()).isEqualTo(StudentClassEnrollmentStatus.COMPLETED);
        assertThat(enrollment.getEndedAt()).isNotNull();
        assertThat(student.getWithdrawnAt()).isNotNull();
    }

    private String path(String action) { return "/api/admin/students/" + student.getId() + "/" + action; }
    private String confirmation(Long id) { return "{\"confirmationStudentId\":" + id + "}"; }
    private MockHttpSession session(TeacherAcademyRole role) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", admin.getId());
        session.setAttribute("userRole", "TEACHER");
        session.setAttribute("activeAcademyId", academy.getId());
        session.setAttribute("activeRole", role.name());
        return session;
    }
}
