package com.example.controller;

import com.example.entity.Account;
import com.example.entity.AccountPersona;
import com.example.entity.AccountPersonaGrant;
import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.GuardianAccountLifecycle;
import com.example.entity.Student;
import com.example.entity.StudentStatus;
import com.example.entity.Teacher;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.stream.Stream;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** New main features must retain the existing guardian and student-consent boundaries. */
@SpringBootTest(properties = {
        "app.consent.parent-required=false",
        "app.consent.reconsent-required=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class KakaoMainFeatureSecurityIntegrationTest {
    @Autowired private MockMvc mvc;
    @PersistenceContext private EntityManager em;

    private Student student;
    private Academy academy;
    private AcademyClass academyClass;
    private Account guardian;
    private GuardianAccountLifecycle guardianLifecycle;

    @BeforeEach
    void setUp() {
        academy = Academy.builder().name("카카오 main 통합 학원").build();
        em.persist(academy);
        Teacher teacher = Teacher.builder().username("kakao-main-security-teacher").name("담당 교사").build();
        em.persist(teacher);
        academyClass = AcademyClass.builder().name("통합 보안 반").academy(academy)
                .ownerTeacherId(teacher.getId()).build();
        em.persist(academyClass);
        student = Student.builder().name("미동의 학생").grade("고1").school("통합 고등학교")
                .academy(academy).academyClass(academyClass)
                .status(StudentStatus.ACTIVE).build();
        em.persist(student);
        guardian = Account.builder().build();
        em.persist(guardian);
        em.persist(AccountPersonaGrant.builder().account(guardian).persona(AccountPersona.GUARDIAN).build());
        guardianLifecycle = GuardianAccountLifecycle.builder().accountId(guardian.getId())
                .lastUsedAt(LocalDateTime.now()).build();
        em.persist(guardianLifecycle);
        em.flush();
    }

    @ParameterizedTest
    @MethodSource("featureReadPaths")
    void student_without_current_self_consent_cannot_read_new_features(String path) throws Exception {
        mvc.perform(get(path).session(studentSession()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_CONSENT_REQUIRED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/solution-notebook/live-jobs",
            "/api/homeworks/pdf-imports",
            "/api/tests/pdf-imports",
            "/api/tests/1/omr/scan",
            "/api/tests/1/print-notebooks",
            "/api/tests/1/print-notebooks/workers"
    })
    void student_without_current_self_consent_cannot_submit_new_feature_requests(String path) throws Exception {
        mvc.perform(post(path).session(studentSession()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_CONSENT_REQUIRED"));
    }

    @ParameterizedTest
    @MethodSource("featureReadPaths")
    void guardian_cannot_use_new_teacher_or_student_feature_apis(String path) throws Exception {
        mvc.perform(get(path).session(guardianSession()))
                .andExpect(status().isForbidden());
    }

    @Test
    void consenting_student_can_reach_notebook_but_not_teacher_pdf_or_omr_apis() throws Exception {
        MockHttpSession session = studentSession();
        mvc.perform(post("/api/auth/student-consent/agree").session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"consentVersion":"student-v2","minimumAgeConfirmed":true,"privacyConsent":true}
                                """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.required").value(false));

        mvc.perform(get("/api/solution-notebook/config").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("mock"));
        for (String path : new String[]{"/api/homeworks/pdf-config", "/api/tests/pdf-config",
                "/api/tests/1/omr/submissions/1/review", "/api/tests/1/print-notebooks",
                "/api/tests/1/print-notebooks/pdf/areas"}) {
            mvc.perform(get(path).session(session)).andExpect(status().isForbidden());
        }
    }

    private static Stream<String> featureReadPaths() {
        return Stream.of("/api/solution-notebook/config", "/api/solution-notebook/live-config",
                "/api/solution-notebook/trial-config", "/api/homeworks/pdf-config", "/api/homeworks/pdf-types",
                "/api/tests/pdf-config", "/api/tests/1/omr/submissions/1/review",
                "/api/tests/1/print-notebooks", "/api/tests/1/print-notebooks/materials",
                "/api/tests/1/print-notebooks/workers", "/api/tests/1/print-notebooks/pdf",
                "/api/tests/1/print-notebooks/pdf/areas", "/api/tests/1/print-notebooks/pdf/question/1",
                "/api/tests/1/print-notebooks/example-job/download");
    }

    private MockHttpSession studentSession() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", student.getId());
        session.setAttribute("userRole", "STUDENT");
        session.setAttribute("studentAcademyId", academy.getId());
        session.setAttribute("activeStudentClassId", academyClass.getId());
        return session;
    }

    private MockHttpSession guardianSession() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", guardian.getId());
        session.setAttribute("userRole", "GUARDIAN");
        session.setAttribute("guardianLifecycleId", guardianLifecycle.getId());
        return session;
    }
}
