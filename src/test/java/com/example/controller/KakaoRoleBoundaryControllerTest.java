package com.example.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class KakaoRoleBoundaryControllerTest {
    @Autowired private MockMvc mockMvc;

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
    void guardian_api_requires_authentication() throws Exception {
        mockMvc.perform(get("/api/guardian/students")).andExpect(status().isUnauthorized());
    }

    private MockHttpSession session(String role) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", 1L);
        session.setAttribute("userRole", role);
        session.setAttribute("userName", "역할 경계 테스트");
        return session;
    }
}
