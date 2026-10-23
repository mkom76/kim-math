package com.example.controller;

import com.example.entity.Account;
import com.example.entity.AccountPersona;
import com.example.entity.AccountPersonaGrant;
import com.example.entity.GuardianAccountLifecycle;
import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.Student;
import com.example.entity.StudentConsent;
import com.example.entity.StudentStatus;
import com.example.entity.Teacher;
import com.example.repository.StudentConsentRepository;
import com.example.service.RememberMeService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.consent.reconsent-required=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class StudentReconsentControllerTest {
    private static final String AGREEMENT = """
            {"consentVersion":"student-v2","minimumAgeConfirmed":true,"privacyConsent":true}
            """;

    @Autowired private MockMvc mockMvc;
    @Autowired private StudentConsentRepository studentConsentRepository;
    @PersistenceContext private EntityManager em;

    private Academy academy;
    private AcademyClass academyClass;
    private Student student;
    private Student otherStudent;
    private Teacher teacher;
    private Account guardian;
    private GuardianAccountLifecycle guardianLifecycle;

    @BeforeEach
    void setUp() {
        academy = Academy.builder().name("재동의 학원").build();
        em.persist(academy);
        academyClass = AcademyClass.builder().name("재동의 반").academy(academy).build();
        em.persist(academyClass);
        student = newStudent("재동의 학생");
        otherStudent = newStudent("다른 학생");
        teacher = Teacher.builder().name("재동의 선생님").username("reconsent-teacher").build();
        em.persist(teacher);
        guardian = Account.builder().build();
        em.persist(guardian);
        em.persist(AccountPersonaGrant.builder().account(guardian).persona(AccountPersona.GUARDIAN).build());
        guardianLifecycle = GuardianAccountLifecycle.builder().accountId(guardian.getId())
                .lastUsedAt(LocalDateTime.now()).build();
        em.persist(guardianLifecycle);
        em.flush();
    }

    @Test
    void missing_current_self_consent_blocks_student_data_but_preserves_the_session() throws Exception {
        MockHttpSession session = studentSession();

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.studentConsentRequired").value(true));
        mockMvc.perform(get("/api/auth/student-consent").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.required").value(true))
                .andExpect(jsonPath("$.consentVersion").value("student-v2"))
                .andExpect(jsonPath("$.minimumAge").value(15));
        mockMvc.perform(get("/api/students/{id}", student.getId()).session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_CONSENT_REQUIRED"));
        mockMvc.perform(get("/api/auth/csrf").session(session)).andExpect(status().isOk());

        assertThat(session.getAttribute("userId")).isEqualTo(student.getId());
        assertThat(session.getAttribute("userRole")).isEqualTo("STUDENT");
        assertThat(studentConsentRepository.findByStudentIdOrderByIdDesc(student.getId())).isEmpty();
    }

    @Test
    void agreement_appends_a_self_consent_preserves_v1_and_is_idempotent() throws Exception {
        Account account = Account.builder().build();
        em.persist(account);
        student.setAccountId(account.getId());
        LocalDateTime originalConsentTime = LocalDateTime.of(2025, 2, 1, 10, 0);
        StudentConsent legacy = consent(student, "v1", "PARENT", null, originalConsentTime);
        legacy.setConsentMethod("LEGACY_PHONE");
        legacy.setSignerPhoneLast4("1234");
        em.flush();
        MockHttpSession session = studentSession();

        mockMvc.perform(post("/api/auth/student-consent/agree").session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT)
                        .header(HttpHeaders.USER_AGENT, "reconsent-integration-test")
                        .with(request -> { request.setRemoteAddr("203.0.113.15"); return request; }))
                .andExpect(status().isOk()).andExpect(jsonPath("$.required").value(false));
        mockMvc.perform(post("/api/auth/student-consent/agree").session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT))
                .andExpect(status().isOk()).andExpect(jsonPath("$.required").value(false));
        em.flush();

        List<StudentConsent> consents = studentConsentRepository.findByStudentIdOrderByIdDesc(student.getId());
        assertThat(consents).hasSize(2);
        StudentConsent current = consents.get(0);
        assertThat(current.getConsentVersion()).isEqualTo("student-v2");
        assertThat(current.getSignerType()).isEqualTo("STUDENT");
        assertThat(current.getConsentMethod()).isEqualTo("SESSION_RECONSENT");
        assertThat(current.getMinimumAgeConfirmed()).isEqualTo(15);
        assertThat(current.getAccountId()).isEqualTo(account.getId());
        assertThat(current.getConsentedAt()).isNotNull();
        assertThat(current.getSignerIp()).isEqualTo("203.0.113.15");
        assertThat(current.getSignerUserAgent()).isEqualTo("reconsent-integration-test");
        assertThat(current.getToken()).isNull();
        assertThat(consents.get(1).getId()).isEqualTo(legacy.getId());
        assertThat(consents.get(1).getConsentVersion()).isEqualTo("v1");
        assertThat(consents.get(1).getConsentedAt()).isEqualTo(originalConsentTime);
        assertThat(consents.get(1).getSignerPhoneLast4()).isEqualTo("1234");

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.studentConsentRequired").value(false));
        mockMvc.perform(get("/api/students/{id}", student.getId()).session(session))
                .andExpect(status().isOk());
    }

    @Test
    void legacy_pin_student_without_an_account_can_agree() throws Exception {
        mockMvc.perform(post("/api/auth/student-consent/agree").session(studentSession())
                        .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT))
                .andExpect(status().isOk()).andExpect(jsonPath("$.required").value(false));
        em.flush();

        assertThat(studentConsentRepository.findByStudentIdOrderByIdDesc(student.getId()))
                .singleElement().satisfies(record -> {
                    assertThat(record.getAccountId()).isNull();
                    assertThat(record.getSignerType()).isEqualTo("STUDENT");
                    assertThat(record.getConsentVersion()).isEqualTo("student-v2");
                });
    }

    @Test
    void current_kakao_self_consent_does_not_require_or_duplicate_reconsent() throws Exception {
        StudentConsent current = consent(student, "student-v2", "STUDENT", 15, LocalDateTime.now());
        current.setConsentMethod("KAKAO_SELF_SIGNUP");
        em.flush();
        MockHttpSession session = studentSession();

        mockMvc.perform(get("/api/auth/student-consent").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.required").value(false));
        mockMvc.perform(get("/api/students/{id}", student.getId()).session(session))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/auth/student-consent/agree").session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT))
                .andExpect(status().isOk()).andExpect(jsonPath("$.required").value(false));

        assertThat(studentConsentRepository.findByStudentIdOrderByIdDesc(student.getId()))
                .singleElement().satisfies(record -> assertThat(record.getId()).isEqualTo(current.getId()));
    }

    @Test
    void parent_older_underage_unsigned_or_other_student_proof_cannot_bypass_reconsent() throws Exception {
        consent(student, "student-v2", "PARENT", 15, LocalDateTime.now());
        consent(student, "student-v1", "STUDENT", 15, LocalDateTime.now());
        consent(student, "student-v2", "STUDENT", 14, LocalDateTime.now());
        consent(student, "student-v2", "STUDENT", 15, null);
        StudentConsent unsupportedMethod = consent(student, "student-v2", "STUDENT", 15, LocalDateTime.now());
        unsupportedMethod.setConsentMethod("LEGACY_PHONE");
        consent(otherStudent, "student-v2", "STUDENT", 15, LocalDateTime.now());
        em.flush();
        MockHttpSession session = studentSession();

        mockMvc.perform(get("/api/auth/student-consent").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.required").value(true));
        mockMvc.perform(get("/api/students/{id}", student.getId()).session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_CONSENT_REQUIRED"));
    }

    @Test
    void wrong_versions_and_missing_required_checks_do_not_create_any_consent() throws Exception {
        MockHttpSession session = studentSession();
        for (String body : List.of(
                "{\"consentVersion\":\"student-v1\",\"minimumAgeConfirmed\":true,\"privacyConsent\":true}",
                "{\"consentVersion\":\"v2\",\"minimumAgeConfirmed\":true,\"privacyConsent\":true}",
                "{\"consentVersion\":\"student-v2\",\"minimumAgeConfirmed\":false,\"privacyConsent\":true}",
                "{\"consentVersion\":\"student-v2\",\"minimumAgeConfirmed\":true,\"privacyConsent\":false}",
                "{\"consentVersion\":\"student-v2\",\"privacyConsent\":true}",
                "{\"minimumAgeConfirmed\":true,\"privacyConsent\":true}")) {
            mockMvc.perform(post("/api/auth/student-consent/agree").session(session)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }

        assertThat(studentConsentRepository.findByStudentIdOrderByIdDesc(student.getId())).isEmpty();
        mockMvc.perform(get("/api/auth/student-consent").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.required").value(true));
    }

    @Test
    void agreement_uses_the_authenticated_student_not_a_body_student_id() throws Exception {
        String body = """
                {"consentVersion":"student-v2","minimumAgeConfirmed":true,"privacyConsent":true,"studentId":%d}
                """.formatted(otherStudent.getId());

        mockMvc.perform(post("/api/auth/student-consent/agree").session(studentSession())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.required").value(false));
        em.flush();

        assertThat(studentConsentRepository.findByStudentIdOrderByIdDesc(student.getId())).hasSize(1);
        assertThat(studentConsentRepository.findByStudentIdOrderByIdDesc(otherStudent.getId())).isEmpty();
    }

    @Test
    void student_reconsent_endpoints_reject_teacher_guardian_and_unauthenticated_callers() throws Exception {
        for (MockHttpSession session : List.of(roleSession("TEACHER", teacher.getId()),
                roleSession("GUARDIAN", guardian.getId()))) {
            mockMvc.perform(get("/api/auth/student-consent").session(session))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/auth/student-consent/agree").session(session)
                            .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get("/api/auth/student-consent")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/student-consent/agree")
                        .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT))
                .andExpect(status().isUnauthorized());
        assertThat(studentConsentRepository.findByStudentIdOrderByIdDesc(student.getId())).isEmpty();
    }

    @Test
    void teacher_and_guardian_requests_are_not_subject_to_the_student_consent_gate() throws Exception {
        mockMvc.perform(get("/api/auth/me").session(roleSession("TEACHER", teacher.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("TEACHER"));
        mockMvc.perform(get("/api/guardian/students").session(roleSession("GUARDIAN", guardian.getId())))
                .andExpect(status().isOk());
    }

    @Test
    void revoked_or_deleted_students_cannot_use_reconsent_to_restore_access() throws Exception {
        MockHttpSession revokedSession = studentSession();
        student.setStatus(StudentStatus.REVOKED);
        em.flush();

        mockMvc.perform(post("/api/auth/student-consent/agree").session(revokedSession)
                        .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT))
                .andExpect(status().isUnauthorized());
        assertThat(revokedSession.getAttribute("userId")).isNull();
        assertThat(student.getStatus()).isEqualTo(StudentStatus.REVOKED);
        assertThat(studentConsentRepository.findByStudentIdOrderByIdDesc(student.getId())).isEmpty();

        student.setStatus(StudentStatus.ACTIVE);
        MockHttpSession deletedSession = studentSession();
        em.remove(student);
        em.flush();
        mockMvc.perform(get("/api/auth/student-consent").session(deletedSession))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/student-consent/agree").session(deletedSession)
                        .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT))
                .andExpect(status().isUnauthorized());
        assertThat(deletedSession.getAttribute("userId")).isNull();
    }

    @Test
    void withdrawn_read_only_student_must_agree_without_becoming_enrolled_again() throws Exception {
        LocalDateTime withdrawal = LocalDateTime.of(2025, 4, 1, 9, 0);
        student.setWithdrawnAt(withdrawal);
        academyClass.setEndedAt(withdrawal);
        em.flush();
        MockHttpSession session = studentSession();

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.studentClassReadOnly").value(true))
                .andExpect(jsonPath("$.studentConsentRequired").value(true));
        mockMvc.perform(get("/api/students/{id}", student.getId()).session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_CONSENT_REQUIRED"));
        mockMvc.perform(post("/api/auth/student-consent/agree").session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT))
                .andExpect(status().isOk()).andExpect(jsonPath("$.required").value(false));
        em.flush();

        assertThat(student.getWithdrawnAt()).isEqualTo(withdrawal);
        assertThat(student.getStatus()).isEqualTo(StudentStatus.ACTIVE);
        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.studentClassReadOnly").value(true))
                .andExpect(jsonPath("$.studentConsentRequired").value(false));
        mockMvc.perform(get("/api/students/{id}", student.getId()).session(session))
                .andExpect(status().isOk());
    }

    @Test
    void pin_login_reports_reconsent_and_remember_me_cannot_bypass_the_gate() throws Exception {
        student.setPin("1234");
        em.flush();
        MvcResult login = mockMvc.perform(post("/api/auth/student/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentId\":%d,\"pin\":\"1234\",\"rememberMe\":true}"
                                .formatted(student.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.studentConsentRequired").value(true))
                .andReturn();
        String cookieHeader = login.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(cookieHeader).startsWith(RememberMeService.COOKIE_NAME + "=");
        String cookieValue = cookieHeader.split(";", 2)[0]
                .substring(RememberMeService.COOKIE_NAME.length() + 1);

        MvcResult restored = mockMvc.perform(get("/api/students/{id}", student.getId())
                        .cookie(new Cookie(RememberMeService.COOKIE_NAME, cookieValue)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_CONSENT_REQUIRED"))
                .andReturn();
        MockHttpSession restoredSession = (MockHttpSession) restored.getRequest().getSession(false);
        assertThat(restoredSession).isNotNull();
        assertThat(restoredSession.getAttribute("userId")).isEqualTo(student.getId());

        mockMvc.perform(post("/api/auth/student-consent/agree").session(restoredSession)
                        .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT))
                .andExpect(status().isOk()).andExpect(jsonPath("$.required").value(false));
        mockMvc.perform(get("/api/students/{id}", student.getId()).session(restoredSession))
                .andExpect(status().isOk());
    }

    @Test
    void pin_login_reports_no_reconsent_for_an_already_consented_student() throws Exception {
        student.setPin("1234");
        consent(student, "student-v2", "STUDENT", 15, LocalDateTime.now());
        em.flush();

        mockMvc.perform(post("/api/auth/student/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentId\":%d,\"pin\":\"1234\"}".formatted(student.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.studentConsentRequired").value(false));
    }

    @Test
    void leftover_security_context_and_client_session_flags_do_not_bypass_fresh_consent_check() throws Exception {
        MockHttpSession session = studentSession();
        session.setAttribute("studentConsentRequired", false);
        var securityContext = SecurityContextHolder.createEmptyContext();
        securityContext.setAuthentication(new UsernamePasswordAuthenticationToken(student.getId(), null,
                List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))));
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, securityContext);

        mockMvc.perform(get("/api/students/{id}", student.getId()).session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_CONSENT_REQUIRED"));
        assertThat(session.getAttribute("userId")).isEqualTo(student.getId());
    }

    @Test
    void student_waiting_for_initial_consent_cannot_self_activate_via_reconsent() throws Exception {
        student.setStatus(StudentStatus.PENDING_CONSENT);
        em.flush();

        mockMvc.perform(post("/api/auth/student-consent/agree").session(studentSession())
                        .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT))
                .andExpect(status().isUnauthorized());
        assertThat(student.getStatus()).isEqualTo(StudentStatus.PENDING_CONSENT);
        assertThat(studentConsentRepository.findByStudentIdOrderByIdDesc(student.getId())).isEmpty();
    }

    @Test
    void student_can_log_out_before_agreeing() throws Exception {
        MockHttpSession session = studentSession();

        mockMvc.perform(post("/api/auth/logout").session(session)).andExpect(status().isOk());

        assertThat(session.isInvalid()).isTrue();
        mockMvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    }

    private Student newStudent(String name) {
        Student created = Student.builder().name(name).grade("고1").school("재동의 고등학교")
                .academy(academy).academyClass(academyClass).build();
        em.persist(created);
        return created;
    }

    private StudentConsent consent(Student owner, String version, String signerType, Integer minimumAge,
                                   LocalDateTime consentedAt) {
        StudentConsent record = StudentConsent.builder().studentId(owner.getId()).accountId(owner.getAccountId())
                .consentVersion(version).signerType(signerType).minimumAgeConfirmed(minimumAge)
                .consentMethod("SESSION_RECONSENT").consentedAt(consentedAt).build();
        em.persist(record);
        return record;
    }

    private MockHttpSession studentSession() {
        MockHttpSession session = roleSession("STUDENT", student.getId());
        session.setAttribute("studentAcademyId", academy.getId());
        return session;
    }

    private MockHttpSession roleSession(String role, Long userId) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", userId);
        session.setAttribute("userRole", role);
        if ("GUARDIAN".equals(role)) session.setAttribute("guardianLifecycleId", guardianLifecycle.getId());
        session.setAttribute("userName", "재동의 경계 테스트");
        return session;
    }
}
