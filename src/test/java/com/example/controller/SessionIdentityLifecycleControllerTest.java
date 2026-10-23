package com.example.controller;

import com.example.entity.Account;
import com.example.entity.AccountStatus;
import com.example.entity.AccountPersona;
import com.example.entity.AccountPersonaGrant;
import com.example.entity.GuardianAccountLifecycle;
import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.Student;
import com.example.entity.StudentStatus;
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

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SessionIdentityLifecycleControllerTest {
    @Autowired private MockMvc mockMvc;
    @PersistenceContext private EntityManager em;
    private Student student;

    @BeforeEach
    void setUp() {
        Academy academy = Academy.builder().name("세션 보호 학원").build();
        em.persist(academy);
        AcademyClass academyClass = AcademyClass.builder().name("세션 보호 반").academy(academy).build();
        em.persist(academyClass);
        student = Student.builder().name("세션 학생").grade("고1").school("고등학교")
                .academy(academy).academyClass(academyClass).build();
        em.persist(student);
        em.flush();
    }

    @Test
    void deletion_rejects_every_existing_student_session_on_the_next_request() throws Exception {
        MockHttpSession firstDevice = studentSession();
        MockHttpSession secondDevice = studentSession();
        mockMvc.perform(get("/api/auth/me").session(firstDevice)).andExpect(status().isOk());
        mockMvc.perform(get("/api/students/{id}", student.getId()).session(secondDevice))
                .andExpect(status().isOk());

        Long deletedStudentId = student.getId();
        em.remove(student);
        em.flush();
        em.clear();

        for (MockHttpSession session : new MockHttpSession[]{firstDevice, secondDevice}) {
            mockMvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
            mockMvc.perform(get("/api/students/{id}", deletedStudentId).session(session))
                    .andExpect(status().isUnauthorized());
            assertThat(session.getAttribute("userId")).isNull();
            assertThat(session.getAttribute("activeStudentClassId")).isNull();
        }
    }

    @Test
    void consent_revocation_rejects_previously_authenticated_sessions() throws Exception {
        MockHttpSession session = studentSession();
        mockMvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk());
        student.setStatus(StudentStatus.REVOKED);
        em.flush();
        em.clear();

        mockMvc.perform(get("/api/students/{id}", student.getId()).session(session))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void withdrawal_alone_does_not_block_historical_access() throws Exception {
        student.setWithdrawnAt(LocalDateTime.now().minusYears(1));
        student.getAcademyClass().setEndedAt(LocalDateTime.now().minusYears(1));
        em.flush();
        MockHttpSession session = studentSession();

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("STUDENT"))
                .andExpect(jsonPath("$.studentClassReadOnly").value(true));
        mockMvc.perform(get("/api/students/{id}", student.getId()).session(session))
                .andExpect(status().isOk());
    }

    @Test
    void active_guardian_can_log_in_without_a_link_but_cannot_access_a_student() throws Exception {
        Account guardian = Account.builder().build();
        em.persist(guardian);
        em.flush();
        MockHttpSession session = guardianSession(guardian.getId());

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("GUARDIAN"));
        mockMvc.perform(get("/api/guardian/students/{id}", student.getId()).session(session))
                .andExpect(status().isForbidden());
    }

    @Test
    void account_deletion_status_rejects_an_existing_guardian_session() throws Exception {
        Account guardian = Account.builder().build();
        em.persist(guardian);
        em.flush();
        MockHttpSession session = guardianSession(guardian.getId());
        mockMvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk());
        guardian.setStatus(AccountStatus.DELETED);
        em.flush();
        em.clear();

        mockMvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/guardian/students").session(session)).andExpect(status().isUnauthorized());
    }

    private MockHttpSession studentSession() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", student.getId());
        session.setAttribute("userRole", "STUDENT");
        session.setAttribute("userName", student.getName());
        session.setAttribute("studentAcademyId", student.getAcademy().getId());
        return session;
    }

    private MockHttpSession guardianSession(Long accountId) {
        em.persist(AccountPersonaGrant.builder().account(em.find(Account.class, accountId))
                .persona(AccountPersona.GUARDIAN).build());
        GuardianAccountLifecycle lifecycle = GuardianAccountLifecycle.builder().accountId(accountId)
                .lastUsedAt(LocalDateTime.now()).build();
        em.persist(lifecycle);
        em.flush();
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", accountId);
        session.setAttribute("userRole", "GUARDIAN");
        session.setAttribute("guardianLifecycleId", lifecycle.getId());
        session.setAttribute("userName", "세션 보호자");
        return session;
    }
}
