package com.example.controller;

import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.Student;
import com.example.service.StudentUiPolicyService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.mockito.Mockito.when;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class StudentUiPolicyAuthTest {

    @Autowired MockMvc mockMvc;
    @PersistenceContext private EntityManager em;
    @MockitoBean private StudentUiPolicyService studentUiPolicyService;

    @Test
    void current_student_response_exposes_v2_default_for_rollout_academy() throws Exception {
        mockMvc.perform(get("/api/auth/me").session(studentSession("v2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.studentUiDefaultMode").value("v2"));
    }

    @Test
    void current_student_response_keeps_legacy_default_for_other_academies() throws Exception {
        mockMvc.perform(get("/api/auth/me").session(studentSession("legacy")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.studentUiDefaultMode").value("legacy"));
    }

    private MockHttpSession studentSession(String defaultMode) {
        Academy academy = Academy.builder().name("화면 정책 학원").build();
        em.persist(academy);
        AcademyClass academyClass = AcademyClass.builder().name("화면 정책 반").academy(academy).build();
        em.persist(academyClass);
        Student student = Student.builder().name("테스트 학생").grade("고1").school("고등학교")
                .academy(academy).academyClass(academyClass).build();
        em.persist(student);
        em.flush();
        when(studentUiPolicyService.defaultModeForAcademy(academy.getId())).thenReturn(defaultMode);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", student.getId());
        session.setAttribute("userName", "테스트 학생");
        session.setAttribute("userRole", "STUDENT");
        session.setAttribute("studentAcademyId", academy.getId());
        return session;
    }
}
