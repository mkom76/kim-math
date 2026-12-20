package com.example.controller;

import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.Student;
import com.example.service.SubmissionService;
import com.example.service.omr.OmrService;
import com.example.service.omr.OmrTypes;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.security.csrf.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class OmrSecurityControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean OmrService service;
    @MockitoBean SubmissionService submissions;
    @PersistenceContext EntityManager em;
    private Student activeStudent;
    private Academy academy;

    @BeforeEach
    void setUpStudent() {
        academy = Academy.builder().name("OMR 권한 학원").build();
        em.persist(academy);
        var academyClass = AcademyClass.builder().name("OMR 권한 반").academy(academy).build();
        em.persist(academyClass);
        activeStudent = Student.builder().name("OMR 권한 학생").grade("고1").school("OMR 고등학교")
                .academy(academy).academyClass(academyClass).build();
        em.persist(activeStudent);
        em.flush();
    }

    private MockHttpSession session(String role) {
        var session = new MockHttpSession();
        session.setAttribute("userId", "STUDENT".equals(role) ? activeStudent.getId() : 1L);
        session.setAttribute("userRole", "STUDENT".equals(role) ? "STUDENT" : "TEACHER");
        session.setAttribute("activeAcademyId", academy.getId()); session.setAttribute("activeRole", role);
        session.setAttribute("studentAcademyId", academy.getId());
        return session;
    }

    @Test void upload_and_confirmation_require_csrf_and_teacher_role() throws Exception {
        when(service.scan(anyLong(), any())).thenReturn(new OmrTypes.Scan(List.of(), List.of(), List.of()));
        mvc.perform(multipart("/api/tests/1/omr/scan").file("file", "%PDF-test".getBytes()).session(session("TEACHER")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/tests/1/omr/submissions/2").contentType("application/json")
                        .content("{\"reviewed\":true}").session(session("TEACHER")))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/tests/1/omr/submissions/2").contentType("application/json")
                        .content("{\"reviewed\":true,\"expectedRevision\":\"new\"}").session(session("TEACHER")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service, submissions);
        mvc.perform(multipart("/api/tests/1/omr/scan").file("file", "%PDF-test".getBytes()).session(session("TEACHER")).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(get("/api/tests/1/omr/submissions/2/review").session(session("STUDENT"))).andExpect(status().isForbidden());
        mvc.perform(put("/api/tests/1/omr/submissions/2").contentType("application/json")
                        .content("{\"reviewed\":true,\"expectedRevision\":\"new\"}").session(session("STUDENT")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(multipart("/api/tests/1/omr/scan").file("file", "%PDF-test".getBytes()).session(session("STUDENT")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/tests/1/omr/submissions/2").contentType("application/json")
                        .content("{\"reviewed\":true}").session(session("STUDENT")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(multipart("/api/tests/1/omr/scan").file("file", "%PDF-test".getBytes()).session(session("ASSISTANT")))
                .andExpect(status().isForbidden());
        mvc.perform(multipart("/api/tests/1/omr/scan").file("file", "%PDF-test".getBytes()).session(session("ASSISTANT")).with(csrf()))
                .andExpect(status().isOk());
        verify(service, times(2)).scan(anyLong(), any());
        verifyNoInteractions(submissions);
    }
}
