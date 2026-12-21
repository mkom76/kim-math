package com.example.controller;

import com.example.entity.Account;
import com.example.entity.AccountPersona;
import com.example.entity.AccountPersonaGrant;
import com.example.entity.GuardianAccountLifecycle;
import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.Student;
import com.example.entity.Teacher;
import com.example.entity.TeacherAcademy;
import com.example.entity.TeacherAcademyRole;
import com.example.entity.StudentClassEnrollment;
import com.example.entity.StudentClassEnrollmentStatus;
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

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class KakaoRoleBoundaryControllerTest {
    @Autowired private MockMvc mockMvc;
    @PersistenceContext private EntityManager em;
    private Student student;
    private Teacher teacher;
    private Account guardian;
    private GuardianAccountLifecycle guardianLifecycle;

    @BeforeEach
    void setUp() {
        Academy academy = Academy.builder().name("역할 경계 학원").build();
        em.persist(academy);
        AcademyClass academyClass = AcademyClass.builder().name("역할 경계 반").academy(academy).build();
        em.persist(academyClass);
        student = Student.builder().name("역할 경계 학생").school("고등학교").grade("고1")
                .academy(academy).academyClass(academyClass).build();
        em.persist(student);
        teacher = Teacher.builder().name("역할 경계 선생님").username("role-boundary-teacher").build();
        em.persist(teacher);
        guardian = Account.builder().build();
        em.persist(guardian);
        em.persist(AccountPersonaGrant.builder().account(guardian).persona(AccountPersona.GUARDIAN).build());
        guardianLifecycle = GuardianAccountLifecycle.builder().accountId(guardian.getId())
                .lastUsedAt(java.time.LocalDateTime.now()).build();
        em.persist(guardianLifecycle);
        em.flush();
    }

    @Test
    void guardian_cannot_access_teacher_lists_even_with_leftover_academy_context() throws Exception {
        MockHttpSession guardian = session("GUARDIAN");
        guardian.setAttribute("activeAcademyId", 1L);
        guardian.setAttribute("activeRole", "ACADEMY_ADMIN");
        for (String path : new String[]{"/api/students", "/api/lessons", "/api/homeworks", "/api/tests",
                "/api/admin/student-account-merges/candidates"}) {
            mockMvc.perform(get(path).session(guardian)).andExpect(status().isForbidden());
        }
    }

    @Test
    void student_and_teacher_sessions_cannot_use_guardian_read_api() throws Exception {
        for (String role : new String[]{"STUDENT", "TEACHER"}) {
            mockMvc.perform(get("/api/guardian/students").session(session(role)))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void guardian_cannot_issue_student_invites_or_change_a_pin() throws Exception {
        MockHttpSession guardian = session("GUARDIAN");
        mockMvc.perform(post("/api/guardian/invitations").with(csrf()).session(guardian))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/auth/change-pin").with(csrf()).session(guardian)
                        .contentType("application/json").content("{\"currentPin\":\"1234\",\"newPin\":\"5678\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void currentEnrollmentAllowsInvitationUntilClassEnds() throws Exception {
        var owner = staff(TeacherAcademyRole.TEACHER);
        em.persist(StudentClassEnrollment.builder().student(student).academyClass(student.getAcademyClass())
                .startedAt(java.time.LocalDateTime.now()).status(StudentClassEnrollmentStatus.ACTIVE).build());
        em.flush();
        invite(owner).andExpect(status().isOk());
        student.getAcademyClass().setEndedAt(java.time.LocalDateTime.now());
        em.flush();
        invite(owner).andExpect(status().isForbidden());
    }

    private MockHttpSession staff(TeacherAcademyRole role) {
        Long academyId = student.getAcademy().getId();
        em.persist(TeacherAcademy.builder().teacherId(teacher.getId()).academyId(academyId).role(role).build());
        student.addInitialGuardian("보호자", "010-0000-0000");
        student.getAcademyClass().setOwnerTeacherId(teacher.getId());
        em.flush();
        MockHttpSession session = session("TEACHER");
        session.setAttribute("activeAcademyId", academyId);
        session.setAttribute("activeRole", role.name());
        return session;
    }

    private org.springframework.test.web.servlet.ResultActions invite(MockHttpSession session) throws Exception {
        return mockMvc.perform(post("/api/guardian/invitations").with(csrf()).session(session)
                .param("studentId", student.getId().toString()));
    }

    @Test
    void onlyCurrentClassOwnerMayInvite() throws Exception {
        var owner = staff(TeacherAcademyRole.TEACHER);
        invite(owner).andExpect(status().isOk());
        student.getAcademyClass().setOwnerTeacherId(null);
        em.flush();
        invite(owner).andExpect(status().isForbidden());
        student.getAcademyClass().setOwnerTeacherId(teacher.getId());
        em.persist(StudentClassEnrollment.builder().student(student).academyClass(student.getAcademyClass())
                .startedAt(java.time.LocalDateTime.now()).status(StudentClassEnrollmentStatus.COMPLETED).build());
        em.flush();
        invite(owner).andExpect(status().isForbidden());
    }

    @Test
    void studentGuardianAndAssistantCannotInviteEvenWithStudentId() throws Exception {
        invite(session("STUDENT")).andExpect(status().isForbidden());
        invite(session("GUARDIAN")).andExpect(status().isForbidden());
        var assistant = staff(TeacherAcademyRole.ASSISTANT);
        invite(assistant).andExpect(status().isForbidden());
        assistant.setAttribute("activeRole", "TEACHER");
        invite(assistant).andExpect(status().isForbidden());
    }

    @Test
    void adminIsLimitedToCurrentAcademyAndActiveStudents() throws Exception {
        var admin = staff(TeacherAcademyRole.ACADEMY_ADMIN);
        invite(admin).andExpect(status().isOk());
        admin.setAttribute("activeAcademyId", student.getAcademy().getId() + 1);
        invite(admin).andExpect(status().isForbidden());
        admin.setAttribute("activeAcademyId", student.getAcademy().getId());
        student.setWithdrawnAt(java.time.LocalDateTime.now());
        em.flush();
        invite(admin).andExpect(status().isForbidden());
    }

    @Test
    void guardian_api_requires_authentication() throws Exception {
        mockMvc.perform(get("/api/guardian/students")).andExpect(status().isUnauthorized());
    }

    private MockHttpSession session(String role) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", switch (role) {
            case "STUDENT" -> student.getId();
            case "TEACHER" -> teacher.getId();
            case "GUARDIAN" -> guardian.getId();
            default -> throw new IllegalArgumentException(role);
        });
        session.setAttribute("userRole", role);
        if ("GUARDIAN".equals(role)) session.setAttribute("guardianLifecycleId", guardianLifecycle.getId());
        session.setAttribute("userName", "역할 경계 테스트");
        return session;
    }
}
