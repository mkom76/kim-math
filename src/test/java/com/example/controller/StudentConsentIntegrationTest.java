package com.example.controller;

import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.Student;
import com.example.entity.StudentConsent;
import com.example.entity.StudentStatus;
import com.example.entity.Teacher;
import com.example.entity.TeacherAcademy;
import com.example.entity.TeacherAcademyRole;
import com.example.repository.StudentConsentRepository;
import com.example.repository.StudentRepository;
import com.example.service.RememberMeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Parent-link bypass must not bypass the independently required student self-consent. */
@SpringBootTest(properties = {
        "app.consent.parent-required=false",
        "app.consent.reconsent-required=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class StudentConsentIntegrationTest {
    private static final String AGREEMENT = """
            {"consentVersion":"student-v2","minimumAgeConfirmed":true,"privacyConsent":true}
            """;

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private StudentRepository studentRepository;
    @Autowired private StudentConsentRepository consentRepository;
    @PersistenceContext private EntityManager em;

    private Academy academy;
    private AcademyClass academyClass;
    private MockHttpSession adminSession;

    @BeforeEach
    void setUp() {
        academy = Academy.builder().name("학생 본인 동의 통합 학원").build();
        em.persist(academy);
        Teacher admin = Teacher.builder().username("consent-integration-admin")
                .name("동의 통합 관리자").pin("000000").build();
        em.persist(admin);
        em.persist(TeacherAcademy.builder().teacherId(admin.getId()).academyId(academy.getId())
                .role(TeacherAcademyRole.ACADEMY_ADMIN).build());
        academyClass = AcademyClass.builder().name("학생 동의 반").academy(academy)
                .ownerTeacherId(admin.getId()).build();
        em.persist(academyClass);
        em.flush();

        adminSession = new MockHttpSession();
        adminSession.setAttribute("userId", admin.getId());
        adminSession.setAttribute("userRole", "TEACHER");
        adminSession.setAttribute("activeAcademyId", academy.getId());
        adminSession.setAttribute("activeRole", "ACADEMY_ADMIN");
    }

    @Test
    void single_registration_requires_student_self_consent_after_successful_pin_login() throws Exception {
        MvcResult registration = mockMvc.perform(post("/api/students").session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"name":"단건 학생","grade":"고1","school":"A고","classId":%d,
                                 "parentName":"단건 보호자","parentPhone":"010-1111-4321"}
                                """.formatted(academyClass.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.consentToken").isEmpty())
                .andReturn();
        long studentId = objectMapper.readTree(registration.getResponse().getContentAsString()).get("id").asLong();

        assertActiveWithoutEvidence(studentId);
        MockHttpSession session = loginRequiringConsent(studentId, "4321");
        assertGated(studentId, session);
        agreeAndAssertAccess(studentId, session);
        assertSelfConsent(studentId);
    }

    @Test
    void bulk_registration_requires_a_separate_self_consent_for_each_student() throws Exception {
        MvcResult registration = mockMvc.perform(post("/api/students/bulk").session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"classId":%d,"students":[
                                  {"name":"일괄 학생 하나","grade":"고1","school":"A고",
                                   "parentName":"보호자 하나","parentPhone":"010-1111-1234"},
                                  {"name":"일괄 학생 둘","grade":"고2","school":"B고",
                                   "parentName":"보호자 둘","parentPhone":"010-2222-5678"}
                                ]}
                                """.formatted(academyClass.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.created.length()").value(2))
                .andReturn();
        JsonNode created = objectMapper.readTree(registration.getResponse().getContentAsString()).get("created");
        long firstId = created.get(0).get("studentId").asLong();
        long secondId = created.get(1).get("studentId").asLong();
        for (JsonNode item : created) {
            assertThat(item.get("consentToken").isNull()).isTrue();
            assertActiveWithoutEvidence(item.get("studentId").asLong());
        }

        MockHttpSession firstSession = loginRequiringConsent(firstId, "1234");
        MockHttpSession secondSession = loginRequiringConsent(secondId, "5678");
        assertGated(firstId, firstSession);
        assertGated(secondId, secondSession);
        agreeAndAssertAccess(firstId, firstSession);
        assertSelfConsent(firstId);
        assertGated(secondId, secondSession);
        assertThat(consentRepository.findByStudentIdOrderByIdDesc(secondId)).isEmpty();
        agreeAndAssertAccess(secondId, secondSession);
        assertSelfConsent(secondId);
    }

    @Test
    void pending_student_activates_only_after_valid_pin_without_consuming_parent_consent_link() throws Exception {
        Student student = existingStudent(StudentStatus.PENDING_CONSENT);
        LocalDateTime issuedAt = LocalDateTime.of(2026, 9, 1, 9, 0);
        LocalDateTime expiresAt = LocalDateTime.of(2026, 9, 8, 9, 0);
        StudentConsent parent = consentRepository.save(StudentConsent.builder().studentId(student.getId())
                .consentVersion("v1").token("original-unconsumed-parent-link")
                .tokenIssuedAt(issuedAt).tokenExpiresAt(expiresAt).build());
        em.flush();

        MockHttpSession session = loginRequiringConsent(student.getId(), "5678");
        em.flush();
        em.clear();
        assertThat(studentRepository.findById(student.getId()).orElseThrow().getStatus())
                .isEqualTo(StudentStatus.ACTIVE);
        assertGated(student.getId(), session);
        assertThat(consentRepository.findByStudentIdOrderByIdDesc(student.getId())).hasSize(1);
        agreeAndAssertAccess(student.getId(), session);
        em.flush();
        em.clear();

        StudentConsent preserved = consentRepository.findById(parent.getId()).orElseThrow();
        assertThat(preserved.getConsentVersion()).isEqualTo("v1");
        assertThat(preserved.getToken()).isEqualTo("original-unconsumed-parent-link");
        assertThat(preserved.getTokenIssuedAt()).isEqualTo(issuedAt);
        assertThat(preserved.getTokenExpiresAt()).isEqualTo(expiresAt);
        assertThat(preserved.getConsentedAt()).isNull();
        assertThat(preserved.getSignerType()).isNull();
        assertThat(preserved.getConsentMethod()).isNull();
        assertThat(consentRepository.findByStudentIdOrderByIdDesc(student.getId())).hasSize(2);
        assertSelfConsent(student.getId());
    }

    @Test
    void signed_parent_evidence_is_preserved_and_does_not_replace_student_self_consent() throws Exception {
        Student student = existingStudent(StudentStatus.PENDING_CONSENT);
        LocalDateTime parentAgreedAt = LocalDateTime.of(2026, 9, 2, 10, 30);
        StudentConsent parent = consentRepository.save(StudentConsent.builder().studentId(student.getId())
                .consentVersion("v2").consentedAt(parentAgreedAt).signerType("PARENT")
                .consentMethod("LEGACY_PHONE").signerPhoneLast4("5678")
                .signerIp("198.51.100.5").signerUserAgent("original-parent-client").build());
        em.flush();

        MockHttpSession session = loginRequiringConsent(student.getId(), "5678");
        assertGated(student.getId(), session);
        agreeAndAssertAccess(student.getId(), session);
        em.flush();
        em.clear();

        StudentConsent preserved = consentRepository.findById(parent.getId()).orElseThrow();
        assertThat(preserved.getConsentVersion()).isEqualTo("v2");
        assertThat(preserved.getConsentedAt()).isEqualTo(parentAgreedAt);
        assertThat(preserved.getSignerType()).isEqualTo("PARENT");
        assertThat(preserved.getConsentMethod()).isEqualTo("LEGACY_PHONE");
        assertThat(preserved.getSignerPhoneLast4()).isEqualTo("5678");
        assertThat(preserved.getSignerIp()).isEqualTo("198.51.100.5");
        assertThat(preserved.getSignerUserAgent()).isEqualTo("original-parent-client");
        assertThat(consentRepository.findByStudentIdOrderByIdDesc(student.getId())).hasSize(2);
        assertSelfConsent(student.getId());
    }

    @Test
    void remember_me_restores_authentication_but_cannot_bypass_student_consent() throws Exception {
        Student student = existingStudent(StudentStatus.PENDING_CONSENT);
        MvcResult login = login(student.getId(), "5678", true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.studentConsentRequired").value(true))
                .andExpect(cookie().exists(RememberMeService.COOKIE_NAME))
                .andReturn();
        Cookie rememberMe = login.getResponse().getCookie(RememberMeService.COOKIE_NAME);
        assertThat(rememberMe).isNotNull();

        MvcResult restored = mockMvc.perform(get("/api/students/{id}", student.getId()).cookie(rememberMe))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_CONSENT_REQUIRED"))
                .andReturn();
        MockHttpSession restoredSession = (MockHttpSession) restored.getRequest().getSession(false);
        assertThat(restoredSession).isNotNull();
        assertThat(restoredSession.getAttribute("userId")).isEqualTo(student.getId());
        assertThat(consentRepository.findByStudentIdOrderByIdDesc(student.getId())).isEmpty();
        agreeAndAssertAccess(student.getId(), restoredSession);
        assertSelfConsent(student.getId());
    }

    @Test
    void wrong_pin_cannot_activate_a_pending_student_or_create_consent() throws Exception {
        Student student = existingStudent(StudentStatus.PENDING_CONSENT);

        login(student.getId(), "0000", true)
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().doesNotExist(RememberMeService.COOKIE_NAME));
        em.flush();
        em.clear();

        Student unchanged = studentRepository.findById(student.getId()).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(StudentStatus.PENDING_CONSENT);
        assertThat(unchanged.getFailedLoginCount()).isEqualTo(1);
        assertThat(unchanged.getLastLoginAt()).isNull();
        assertThat(consentRepository.findByStudentIdOrderByIdDesc(student.getId())).isEmpty();
        mockMvc.perform(get("/api/students/{id}", student.getId())).andExpect(status().isUnauthorized());
    }

    @Test
    void locked_pending_student_remains_locked_and_pending_even_with_the_correct_pin() throws Exception {
        Student student = existingStudent(StudentStatus.PENDING_CONSENT);
        LocalDateTime lockedUntil = LocalDateTime.now().plusMinutes(15).withNano(0);
        student.setFailedLoginCount(5);
        student.setLockedUntil(lockedUntil);
        em.flush();

        login(student.getId(), "5678", true)
                .andExpect(status().isTooManyRequests())
                .andExpect(cookie().doesNotExist(RememberMeService.COOKIE_NAME));
        em.flush();
        em.clear();

        Student unchanged = studentRepository.findById(student.getId()).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(StudentStatus.PENDING_CONSENT);
        assertThat(unchanged.getLockedUntil()).isEqualTo(lockedUntil);
        assertThat(unchanged.getFailedLoginCount()).isEqualTo(5);
        assertThat(unchanged.getLastLoginAt()).isNull();
        assertThat(consentRepository.findByStudentIdOrderByIdDesc(student.getId())).isEmpty();
    }

    @Test
    void revoked_student_cannot_log_in_or_self_restore_through_consent() throws Exception {
        Student student = existingStudent(StudentStatus.REVOKED);

        login(student.getId(), "5678", true)
                .andExpect(status().isForbidden())
                .andExpect(cookie().doesNotExist(RememberMeService.COOKIE_NAME));
        mockMvc.perform(post("/api/auth/student-consent/agree")
                        .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT))
                .andExpect(status().isUnauthorized());
        em.flush();
        em.clear();

        assertThat(studentRepository.findById(student.getId()).orElseThrow().getStatus())
                .isEqualTo(StudentStatus.REVOKED);
        assertThat(consentRepository.findByStudentIdOrderByIdDesc(student.getId())).isEmpty();
    }

    @Test
    void missing_required_student_agreement_does_not_unlock_the_combined_flow() throws Exception {
        Student student = existingStudent(StudentStatus.PENDING_CONSENT);
        MockHttpSession session = loginRequiringConsent(student.getId(), "5678");

        mockMvc.perform(post("/api/auth/student-consent/agree").session(session)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"consentVersion":"student-v2","minimumAgeConfirmed":true,"privacyConsent":false}
                                """))
                .andExpect(status().isBadRequest());

        assertThat(consentRepository.findByStudentIdOrderByIdDesc(student.getId())).isEmpty();
        assertGated(student.getId(), session);
    }

    private void assertActiveWithoutEvidence(long studentId) {
        em.flush();
        em.clear();
        Student student = studentRepository.findById(studentId).orElseThrow();
        assertThat(student.getStatus()).isEqualTo(StudentStatus.ACTIVE);
        assertThat(student.getPin()).isNull();
        assertThat(student.getPinHash()).isNotBlank();
        assertThat(consentRepository.findByStudentIdOrderByIdDesc(studentId)).isEmpty();
    }

    private MockHttpSession loginRequiringConsent(long studentId, String pin) throws Exception {
        MvcResult result = login(studentId, pin, false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(studentId))
                .andExpect(jsonPath("$.role").value("STUDENT"))
                .andExpect(jsonPath("$.studentConsentRequired").value(true))
                .andReturn();
        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(session).isNotNull();
        assertThat(session.getAttribute("userId")).isEqualTo(studentId);
        return session;
    }

    private void assertGated(long studentId, MockHttpSession session) throws Exception {
        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.studentConsentRequired").value(true));
        mockMvc.perform(get("/api/students/{id}", studentId).session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_CONSENT_REQUIRED"));
    }

    private void agreeAndAssertAccess(long studentId, MockHttpSession session) throws Exception {
        mockMvc.perform(post("/api/auth/student-consent/agree").session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(AGREEMENT)
                        .header(HttpHeaders.USER_AGENT, "combined-consent-integration")
                        .with(request -> { request.setRemoteAddr("203.0.113.18"); return request; }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.required").value(false));
        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.studentConsentRequired").value(false));
        mockMvc.perform(get("/api/students/{id}", studentId).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(studentId));
    }

    private void assertSelfConsent(long studentId) {
        em.flush();
        em.clear();
        assertThat(consentRepository.findByStudentIdOrderByIdDesc(studentId).stream()
                .filter(record -> "STUDENT".equals(record.getSignerType())).toList())
                .singleElement().satisfies(record -> {
                    assertThat(record.getStudentId()).isEqualTo(studentId);
                    assertThat(record.getAccountId()).isNull();
                    assertThat(record.getConsentVersion()).isEqualTo("student-v2");
                    assertThat(record.getConsentMethod()).isEqualTo("SESSION_RECONSENT");
                    assertThat(record.getMinimumAgeConfirmed()).isEqualTo(15);
                    assertThat(record.getConsentedAt()).isNotNull();
                    assertThat(record.getSignerIp()).isEqualTo("203.0.113.18");
                    assertThat(record.getSignerUserAgent()).isEqualTo("combined-consent-integration");
                    assertThat(record.getToken()).isNull();
                    assertThat(record.getTokenIssuedAt()).isNull();
                    assertThat(record.getTokenExpiresAt()).isNull();
                    assertThat(record.getSignerPhoneLast4()).isNull();
                });
    }

    private Student existingStudent(StudentStatus status) {
        Student student = studentRepository.save(Student.builder().name("기존 통합 학생")
                .grade("고1").school("A고").pin("5678").parentName("기존 보호자")
                .parentPhone("010-1234-5678").status(status).academy(academy)
                .academyClass(academyClass).build());
        em.flush();
        return student;
    }

    private ResultActions login(long studentId, String pin, boolean rememberMe) throws Exception {
        return mockMvc.perform(post("/api/auth/student/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"studentId\":%d,\"pin\":\"%s\",\"rememberMe\":%s}"
                        .formatted(studentId, pin, rememberMe)));
    }
}
