package com.example.controller;

import com.example.config.GuardianPrivacyProperties;
import com.example.entity.*;
import com.example.repository.GuardianAccountLifecycleRepository;
import com.example.repository.KakaoUnlinkJobRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class GuardianAccountLifecycleControllerTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private GuardianPrivacyProperties properties;
    @Autowired private GuardianAccountLifecycleRepository lifecycles;
    @Autowired private KakaoUnlinkJobRepository jobs;
    @Autowired private JdbcTemplate jdbc;
    @PersistenceContext private EntityManager em;
    private Account guardian;
    private GuardianAccountLifecycle lifecycle;
    private Teacher operator;
    private final LocalDateTime oldUse = LocalDateTime.of(2020, 2, 29, 12, 0);

    @BeforeEach
    void setUp() {
        properties.setOperatorTeacherIds(Set.of());
        guardian = Account.builder().build();
        em.persist(guardian);
        em.persist(AccountPersonaGrant.builder().account(guardian).persona(AccountPersona.GUARDIAN).build());
        em.persist(AccountConsent.builder().accountId(guardian.getId()).persona(AccountPersona.GUARDIAN)
                .consentVersion("guardian-v1").consentedAt(oldUse).consentMethod("KAKAO_SELF_SIGNUP").build());
        em.persist(OAuthIdentity.builder().account(guardian).provider(OAuthProvider.KAKAO)
                .providerSubject("123456789").build());
        lifecycle = GuardianAccountLifecycle.builder().accountId(guardian.getId()).lastUsedAt(oldUse).build();
        em.persist(lifecycle);
        operator = Teacher.builder().name("서비스 운영자").username("guardian-lifecycle-operator").build();
        em.persist(operator);
        em.flush();
    }

    @AfterEach
    void resetAllowlist() {
        properties.setOperatorTeacherIds(Set.of());
    }

    @Test
    void account_status_and_passive_auth_or_student_list_reads_do_not_extend_retention() throws Exception {
        MockHttpSession session = guardianSession();
        mvc.perform(get("/api/guardian/account").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(guardian.getId()))
                .andExpect(jsonPath("$.lifecycleId").value(lifecycle.getId()))
                .andExpect(jsonPath("$.activeLinkCount").value(0))
                .andExpect(jsonPath("$.purgeAfter").value("2023-02-28T12:00:00"));
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk());
        mvc.perform(get("/api/guardian/students").session(session)).andExpect(status().isOk());
        mvc.perform(get("/api/guardian/account").session(session)).andExpect(status().isOk());
        em.flush();
        em.clear();
        assertThat(lifecycles.findByAccountId(guardian.getId())).get()
                .extracting(GuardianAccountLifecycle::getLastUsedAt).isEqualTo(oldUse);
    }

    @Test
    void explicit_activity_refreshes_only_the_authenticated_guardian_generation() throws Exception {
        LocalDateTime before = LocalDateTime.now().minusSeconds(1);
        mvc.perform(post("/api/guardian/account/activity").with(csrf()).session(guardianSession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountId").value(guardian.getId()));
        em.flush();
        em.clear();
        assertThat(lifecycles.findByAccountId(guardian.getId()).orElseThrow().getLastUsedAt()).isAfter(before);
    }

    @Test
    void operator_access_defaults_to_deny_even_for_an_academy_administrator() throws Exception {
        MockHttpSession admin = operatorSession();
        Academy academy = Academy.builder().name("학원 관리자 범위").build();
        em.persist(academy);
        em.persist(TeacherAcademy.builder().teacherId(operator.getId()).academyId(academy.getId())
                .role(TeacherAcademyRole.ACADEMY_ADMIN).build());
        em.flush();
        admin.setAttribute("activeAcademyId", academy.getId());
        admin.setAttribute("activeRole", "ACADEMY_ADMIN");

        mvc.perform(get("/api/operator/guardian-privacy/expired").session(admin)).andExpect(status().isForbidden());
        operatorAction("preview", "RETENTION_EXPIRED", false, guardian.getId(), lifecycle.getId(), true)
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/auth/me").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.guardianPrivacyOperator").value(false));
    }

    @Test
    void only_an_allowlisted_existing_teacher_can_use_the_global_operator_endpoints() throws Exception {
        allowOperator();
        mvc.perform(get("/api/operator/guardian-privacy/expired").session(operatorSession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].accountId").value(guardian.getId()));
        mvc.perform(get("/api/auth/me").session(operatorSession())).andExpect(status().isOk())
                .andExpect(jsonPath("$.guardianPrivacyOperator").value(true));
        mvc.perform(get("/api/operator/guardian-privacy/expired").session(guardianSession()))
                .andExpect(status().isForbidden());
        MockHttpSession nonexistentTeacher = operatorSession();
        nonexistentTeacher.setAttribute("userId", operator.getId() + 10_000);
        properties.setOperatorTeacherIds(Set.of(operator.getId() + 10_000));
        mvc.perform(get("/api/operator/guardian-privacy/expired").session(nonexistentTeacher))
                .andExpect(status().isForbidden());
    }

    @Test
    void allowlisted_teacher_keeps_operator_access_while_using_academy_admin_or_assistant_role() throws Exception {
        allowOperator();
        Academy academy = Academy.builder().name("운영자의 활성 학원").build();
        em.persist(academy);
        TeacherAcademy membership = TeacherAcademy.builder().teacherId(operator.getId()).academyId(academy.getId())
                .role(TeacherAcademyRole.ACADEMY_ADMIN).build();
        em.persist(membership);
        em.flush();

        for (TeacherAcademyRole role : new TeacherAcademyRole[]{TeacherAcademyRole.ACADEMY_ADMIN, TeacherAcademyRole.ASSISTANT}) {
            membership.setRole(role);
            em.flush();
            MockHttpSession session = operatorSession();
            session.setAttribute("activeAcademyId", academy.getId());
            session.setAttribute("activeRole", role.name());
            mvc.perform(get("/api/operator/guardian-privacy/expired").session(session))
                    .andExpect(status().isOk()).andExpect(jsonPath("$[0].accountId").value(guardian.getId()));
            mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.guardianPrivacyOperator").value(true));
        }
    }

    @Test
    void unknown_last_use_is_not_expired_from_account_creation_or_disconnect_time() throws Exception {
        allowOperator();
        lifecycle.setLastUsedAt(null);
        lifecycle.setLastUnlinkedAt(oldUse);
        em.flush();
        operatorAction("preview", "RETENTION_EXPIRED", false, guardian.getId(), lifecycle.getId(), true)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(false));
        mvc.perform(get("/api/operator/guardian-privacy/expired").session(operatorSession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        assertThat(em.find(Account.class, guardian.getId())).isNotNull();
    }

    @Test
    void expiry_uses_the_later_usage_or_last_disconnect_time() throws Exception {
        allowOperator();
        lifecycle.setLastUnlinkedAt(LocalDateTime.now().minusMonths(1));
        em.flush();
        operatorAction("preview", "RETENTION_EXPIRED", false, guardian.getId(), lifecycle.getId(), true)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(false));
        mvc.perform(get("/api/operator/guardian-privacy/expired").session(operatorSession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void near_expiry_candidates_do_not_hide_an_expired_account_on_the_next_page() throws Exception {
        allowOperator();
        LocalDateTime now = LocalDateTime.now();
        lifecycle.setLastUsedAt(now.minusYears(3).minusMonths(1));
        lifecycle.setLastUnlinkedAt(now.minusYears(3).minusDays(1));
        for (int index = 0; index < 100; index++) {
            Account candidate = Account.builder().build();
            em.persist(candidate);
            em.persist(AccountPersonaGrant.builder().account(candidate).persona(AccountPersona.GUARDIAN).build());
            em.persist(GuardianAccountLifecycle.builder().accountId(candidate.getId())
                    .lastUsedAt(now.minusYears(4))
                    .lastUnlinkedAt(now.minusYears(3).plusHours(1)).build());
        }
        em.flush();

        mvc.perform(get("/api/operator/guardian-privacy/expired").session(operatorSession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].accountId").value(guardian.getId()));
    }

    @Test
    void any_active_student_link_blocks_retention_expiry_even_when_usage_is_old() throws Exception {
        allowOperator();
        link(student());
        em.flush();
        operatorAction("preview", "RETENTION_EXPIRED", false, guardian.getId(), lifecycle.getId(), true)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(false))
                .andExpect(jsonPath("$.activeLinkCount").value(1));
        operatorAction("purge", "RETENTION_EXPIRED", false, guardian.getId(), lifecycle.getId(), true)
                .andExpect(status().isBadRequest());
        assertThat(em.find(Account.class, guardian.getId())).isNotNull();
    }

    @Test
    void purge_rechecks_new_activity_after_an_expired_preview() throws Exception {
        allowOperator();
        operatorAction("preview", "RETENTION_EXPIRED", false, guardian.getId(), lifecycle.getId(), true)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(true));
        mvc.perform(post("/api/guardian/account/activity").session(guardianSession()).with(csrf()))
                .andExpect(status().isOk());
        operatorAction("purge", "RETENTION_EXPIRED", false, guardian.getId(), lifecycle.getId(), true)
                .andExpect(status().isBadRequest());
        assertThat(lifecycles.findByAccountId(guardian.getId())).isPresent();
    }

    @Test
    void stale_confirmation_cannot_delete_a_recreated_guardian_role_on_the_same_account() throws Exception {
        allowOperator();
        long oldLifecycleId = lifecycle.getId();
        em.remove(lifecycle);
        em.flush();
        lifecycle = GuardianAccountLifecycle.builder().accountId(guardian.getId()).lastUsedAt(oldUse).build();
        em.persist(lifecycle);
        em.flush();

        operatorAction("purge", "USER_REQUEST", true, guardian.getId(), oldLifecycleId, true)
                .andExpect(status().isForbidden());
        assertThat(lifecycles.findByAccountId(guardian.getId()).orElseThrow().getId()).isNotEqualTo(oldLifecycleId);
    }

    @Test
    void self_withdrawal_ignores_another_account_id_in_the_request_and_requires_exact_confirmation() throws Exception {
        Account unrelated = Account.builder().build();
        em.persist(unrelated);
        em.flush();
        selfAction("withdraw", unrelated.getId(), lifecycle.getId(), true).andExpect(status().isBadRequest());
        selfAction("withdraw", guardian.getId(), lifecycle.getId() + 1, true).andExpect(status().isForbidden());
        selfAction("withdraw", guardian.getId(), lifecycle.getId(), false).andExpect(status().isBadRequest());
        assertThat(em.find(Account.class, guardian.getId())).isNotNull();
        assertThat(em.find(Account.class, unrelated.getId())).isNotNull();
    }

    @Test
    void standalone_self_withdrawal_removes_guardian_only_data_and_enqueues_external_unlink() throws Exception {
        Student student = student();
        StudentGuardianLink link = link(student);
        GuardianInvitation invitation = GuardianInvitation.builder().studentId(student.getId())
                .tokenHash("independent-student-invite").expiresAt(LocalDateTime.now().plusDays(1)).build();
        em.persist(invitation);
        em.flush();
        MockHttpSession session = guardianSession();

        mvc.perform(post("/api/guardian/account/withdraw").with(csrf()).session(session)
                        .contentType("application/json").content(request("USER_REQUEST", true, guardian.getId(), lifecycle.getId(), true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountDeleted").value(true))
                .andExpect(jsonPath("$.kakaoUnlinkRequests").value(1));
        em.clear();
        assertThat(em.find(Account.class, guardian.getId())).isNull();
        assertThat(lifecycles.findByAccountId(guardian.getId())).isEmpty();
        assertThat(em.find(StudentGuardianLink.class, link.getId())).isNull();
        assertThat(em.find(Student.class, student.getId())).isNotNull();
        assertThat(em.find(GuardianInvitation.class, invitation.getId())).isNotNull();
        assertThat(jobs.findByProviderSubject("123456789")).isPresent();
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void a_shared_teacher_account_and_other_role_data_survive_guardian_withdrawal() throws Exception {
        em.persist(AccountPersonaGrant.builder().account(guardian).persona(AccountPersona.STAFF).build());
        Teacher teacher = Teacher.builder().accountId(guardian.getId()).name("보호자 겸 교사")
                .username("shared-guardian-teacher").build();
        em.persist(teacher);
        em.persist(AccountConsent.builder().accountId(guardian.getId()).persona(AccountPersona.STAFF)
                .consentVersion("teacher-v1").consentedAt(oldUse).consentMethod("TEST").build());
        em.flush();
        MockHttpSession oldSession = guardianSession();

        mvc.perform(post("/api/guardian/account/withdraw").with(csrf()).session(oldSession)
                        .contentType("application/json").content(request("USER_REQUEST", true, guardian.getId(), lifecycle.getId(), true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountDeleted").value(false))
                .andExpect(jsonPath("$.kakaoUnlinkRequests").value(0));
        em.clear();
        assertThat(em.find(Account.class, guardian.getId())).isNotNull();
        assertThat(em.find(Teacher.class, teacher.getId())).isNotNull();
        assertThat(jobs.findByProviderSubject("123456789")).isEmpty();
        assertThat(em.createQuery("select count(p) from AccountPersonaGrant p where p.account.id = :id and p.persona = :persona", Long.class)
                .setParameter("id", guardian.getId()).setParameter("persona", AccountPersona.GUARDIAN).getSingleResult()).isZero();
        assertThat(em.createQuery("select count(c) from AccountConsent c where c.accountId = :id and c.persona = :persona", Long.class)
                .setParameter("id", guardian.getId()).setParameter("persona", AccountPersona.STAFF).getSingleResult()).isEqualTo(1);
        mvc.perform(get("/api/auth/me").session(oldSession)).andExpect(status().isUnauthorized());
    }

    @Test
    void a_shared_student_profile_is_not_erased_when_the_guardian_role_is_removed() throws Exception {
        Student own = student();
        own.setAccountId(guardian.getId());
        em.persist(AccountPersonaGrant.builder().account(guardian).persona(AccountPersona.STUDENT).build());
        em.flush();

        selfAction("withdraw", guardian.getId(), lifecycle.getId(), true)
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountDeleted").value(false));
        em.clear();
        assertThat(em.find(Student.class, own.getId())).isNotNull();
        assertThat(em.find(Account.class, guardian.getId())).isNotNull();
        assertThat(jobs.findByProviderSubject("123456789")).isEmpty();
    }

    @Test
    void a_previous_guardian_session_is_invalid_even_if_the_shared_account_gets_a_new_guardian_role() throws Exception {
        em.persist(AccountPersonaGrant.builder().account(guardian).persona(AccountPersona.STAFF).build());
        em.flush();
        MockHttpSession oldSession = guardianSession();
        selfAction("withdraw", guardian.getId(), lifecycle.getId(), true).andExpect(status().isOk());
        Account remaining = em.find(Account.class, guardian.getId());
        em.persist(AccountPersonaGrant.builder().account(remaining).persona(AccountPersona.GUARDIAN).build());
        GuardianAccountLifecycle newLifecycle = GuardianAccountLifecycle.builder().accountId(guardian.getId())
                .lastUsedAt(LocalDateTime.now()).build();
        em.persist(newLifecycle);
        em.flush();

        mvc.perform(get("/api/guardian/account").session(oldSession)).andExpect(status().isUnauthorized());
        assertThat(oldSession.getAttribute("guardianLifecycleId")).isNull();
        assertThat(lifecycles.findById(newLifecycle.getId())).isPresent();
    }

    @Test
    void operator_user_request_requires_identity_verification_while_preview_is_non_destructive() throws Exception {
        allowOperator();
        operatorAction("preview", "USER_REQUEST", false, guardian.getId(), lifecycle.getId(), false)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(true));
        operatorAction("purge", "USER_REQUEST", false, guardian.getId(), lifecycle.getId(), true)
                .andExpect(status().isBadRequest());
        assertThat(em.find(Account.class, guardian.getId())).isNotNull();
    }

    @Test
    void unknown_account_foreign_key_rolls_back_persona_consent_lifecycle_and_queued_unlink() throws Exception {
        allowOperator();
        em.flush();
        TestTransaction.flagForCommit();
        TestTransaction.end();
        boolean tableCreated = false;
        try {
            jdbc.execute("CREATE TABLE guardian_privacy_future_reference (id BIGINT PRIMARY KEY, account_id BIGINT NOT NULL, "
                    + "CONSTRAINT guardian_privacy_future_fk FOREIGN KEY (account_id) REFERENCES accounts(id))");
            tableCreated = true;
            jdbc.update("INSERT INTO guardian_privacy_future_reference(id, account_id) VALUES(1, ?)", guardian.getId());

            operatorAction("purge", "USER_REQUEST", true, guardian.getId(), lifecycle.getId(), true)
                    .andExpect(status().isConflict());

            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accounts WHERE id = ?", Long.class, guardian.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account_personas WHERE account_id = ?", Long.class, guardian.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account_consents WHERE account_id = ?", Long.class, guardian.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM guardian_account_lifecycles WHERE account_id = ?", Long.class, guardian.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM oauth_identities WHERE account_id = ?", Long.class, guardian.getId())).isEqualTo(1);
            assertThat(jobs.findByProviderSubject("123456789")).isEmpty();
        } finally {
            if (tableCreated) jdbc.execute("DROP TABLE guardian_privacy_future_reference");
            operatorAction("purge", "USER_REQUEST", true, guardian.getId(), lifecycle.getId(), true).andExpect(status().isOk());
            jdbc.update("DELETE FROM kakao_unlink_jobs WHERE provider_subject = ?", "123456789");
            jdbc.update("DELETE FROM teachers WHERE id = ?", operator.getId());
            TestTransaction.start();
        }
    }

    private void allowOperator() { properties.setOperatorTeacherIds(Set.of(operator.getId())); }

    private String request(String reason, boolean verified, Long accountId, Long lifecycleId, boolean confirmed) throws Exception {
        return mapper.writeValueAsString(Map.of("reason", reason, "identityVerified", verified,
                "confirmationAccountId", accountId, "confirmationLifecycleId", lifecycleId, "confirmed", confirmed));
    }

    private ResultActions selfAction(String action, Long accountId, Long lifecycleId, boolean confirmed) throws Exception {
        return mvc.perform(post("/api/guardian/account/" + action).with(csrf()).session(guardianSession())
                .contentType("application/json").content(request("USER_REQUEST", true, accountId, lifecycleId, confirmed)));
    }

    private ResultActions operatorAction(String action, String reason, boolean verified, Long accountId,
                                         Long lifecycleId, boolean confirmed) throws Exception {
        return mvc.perform(post("/api/operator/guardian-privacy/{id}/" + action, guardian.getId())
                .with(csrf()).session(operatorSession()).contentType("application/json")
                .content(request(reason, verified, accountId, lifecycleId, confirmed)));
    }

    private MockHttpSession guardianSession() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", guardian.getId());
        session.setAttribute("userRole", "GUARDIAN");
        session.setAttribute("guardianLifecycleId", lifecycle.getId());
        return session;
    }

    private MockHttpSession operatorSession() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", operator.getId());
        session.setAttribute("userRole", "TEACHER");
        return session;
    }

    private Student student() {
        Academy academy = Academy.builder().name("보존해야 할 학생 학원").build();
        em.persist(academy);
        AcademyClass clazz = AcademyClass.builder().academy(academy).name("학생 반").build();
        em.persist(clazz);
        Student value = Student.builder().academy(academy).academyClass(clazz).name("학생")
                .school("고등학교").grade("고1").build();
        em.persist(value);
        return value;
    }

    private StudentGuardianLink link(Student student) {
        StudentGuardianLink value = StudentGuardianLink.builder().guardianAccountId(guardian.getId())
                .studentId(student.getId()).verificationMethod("STUDENT_INVITE_AND_PHONE_LAST4")
                .verifiedAt(oldUse).build();
        em.persist(value);
        return value;
    }
}
