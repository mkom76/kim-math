package com.example.controller;

import com.example.config.KakaoUnlinkProperties;
import com.example.config.GuardianPrivacyProperties;
import com.example.entity.Account;
import com.example.entity.AccountPersona;
import com.example.entity.AccountPersonaGrant;
import com.example.entity.GuardianAccountLifecycle;
import com.example.entity.Academy;
import com.example.entity.KakaoUnlinkJob;
import com.example.entity.OAuthIdentity;
import com.example.entity.OAuthProvider;
import com.example.entity.Teacher;
import com.example.entity.TeacherAcademy;
import com.example.entity.TeacherAcademyRole;
import com.example.repository.KakaoUnlinkJobRepository;
import com.example.service.kakao.KakaoAuthException;
import com.example.service.kakao.KakaoUnlinkClient;
import com.example.service.kakao.KakaoUnlinkService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdminKakaoUnlinkControllerTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private KakaoUnlinkService service;
    @Autowired private KakaoUnlinkJobRepository jobs;
    @Autowired private KakaoUnlinkProperties properties;
    @Autowired private GuardianPrivacyProperties guardianPrivacy;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockitoBean private KakaoUnlinkClient client;
    @PersistenceContext private EntityManager em;

    private Academy academy;
    private Teacher admin;

    @BeforeEach
    void setUp() {
        properties.setEnabled(false);
        properties.setAdminKey("");
        guardianPrivacy.setOperatorTeacherIds(Set.of());
        academy = Academy.builder().name("카카오 작업 학원").build();
        em.persist(academy);
        admin = Teacher.builder().name("관리자").username("unlink-admin").pin("123456").build();
        em.persist(admin);
        em.persist(TeacherAcademy.builder().teacherId(admin.getId()).academyId(academy.getId())
                .role(TeacherAcademyRole.ACADEMY_ADMIN).build());
        em.flush();
    }

    @AfterEach
    void restoreDisabledConfiguration() {
        properties.setEnabled(false);
        properties.setAdminKey("");
        guardianPrivacy.setOperatorTeacherIds(Set.of());
    }

    @Test
    void enqueue_is_durable_idempotent_and_does_not_call_kakao() {
        service.enqueue(academy.getId(), "123456789");
        service.enqueue(academy.getId(), "123456789");
        em.flush();
        em.clear();
        assertThat(jobs.findAll()).hasSize(1);
        assertThat(jobs.findByProviderSubject("123456789")).get()
                .extracting(KakaoUnlinkJob::getAcademyId, KakaoUnlinkJob::getAttempts, KakaoUnlinkJob::getLastFailure)
                .containsExactly(academy.getId(), 0, null);
        verifyNoInteractions(client);
    }

    @Test
    void enqueue_must_share_an_existing_transaction() {
        TransactionTemplate suspended = new TransactionTemplate(transactionManager);
        suspended.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        suspended.executeWithoutResult(status -> assertThatThrownBy(() -> service.enqueue(academy.getId(), "123456789"))
                .isInstanceOf(IllegalTransactionStateException.class));
        assertThat(jobs.findByProviderSubject("123456789")).isEmpty();
        verifyNoInteractions(client);
    }

    @Test
    void enqueue_never_reuses_a_different_academys_job() {
        service.enqueue(academy.getId(), "123456789");
        assertThatThrownBy(() -> service.enqueue(academy.getId() + 1000, "123456789"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("카카오 연결 해제 작업의 관리 범위가 일치하지 않습니다");
        assertThat(jobs.findByProviderSubject("123456789")).get()
                .extracting(KakaoUnlinkJob::getAcademyId).isEqualTo(academy.getId());
        verifyNoInteractions(client);
    }

    @Test
    void rolled_back_deletion_rolls_back_the_job_without_remote_side_effects() {
        service.enqueue(academy.getId(), "123456789");
        em.flush();
        TestTransaction.flagForRollback();
        TestTransaction.end();
        TestTransaction.start();
        assertThat(jobs.findByProviderSubject("123456789")).isEmpty();
        verifyNoInteractions(client);
    }

    @Test
    void pending_identifiers_cannot_be_reused_until_the_job_completes() {
        service.enqueue(academy.getId(), "123456789");
        assertThatThrownBy(() -> service.assertNotPending("123456789"))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("KAKAO_UNLINK_PENDING");
        service.assertNotPending("987654321");
        verifyNoInteractions(client);
    }

    @Test
    void administrator_list_is_tenant_scoped_and_never_exposes_the_kakao_identifier() throws Exception {
        KakaoUnlinkJob own = job(academy.getId(), "123456789");
        job(academy.getId() + 1000, "987654321");
        String json = mockMvc.perform(get("/api/admin/kakao-unlinks").session(session(TeacherAcademyRole.ACADEMY_ADMIN)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(own.getId()))
                .andExpect(jsonPath("$[0].attempts").value(0))
                .andExpect(jsonPath("$[0].providerSubject").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(json).doesNotContain("123456789", "987654321");
        verifyNoInteractions(client);
    }

    @Test
    void disabled_or_missing_configuration_preserves_jobs_without_remote_calls() throws Exception {
        KakaoUnlinkJob job = job(academy.getId(), "123456789");
        retry(job, job.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.completed").value(false))
                .andExpect(jsonPath("$.lastFailure").value("NOT_CONFIGURED"));
        properties.setEnabled(true);
        retry(job, job.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.lastFailure").value("NOT_CONFIGURED"));
        em.flush();
        assertThat(jobs.findById(job.getId())).get().extracting(KakaoUnlinkJob::getAttempts).isEqualTo(2);
        verifyNoInteractions(client);
    }

    @Test
    void live_login_identity_always_blocks_remote_unlink_even_when_enabled() throws Exception {
        KakaoUnlinkJob job = job(academy.getId(), "123456789");
        Account account = Account.builder().build();
        em.persist(account);
        em.persist(OAuthIdentity.builder().account(account).provider(OAuthProvider.KAKAO)
                .providerSubject("123456789").build());
        configure();
        retry(job, job.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.completed").value(false))
                .andExpect(jsonPath("$.lastFailure").value("LIVE_IDENTITY"));
        assertThat(jobs.findById(job.getId())).isPresent();
        verifyNoInteractions(client);
    }

    @Test
    void remote_failures_are_persisted_as_safe_codes_and_can_be_retried() throws Exception {
        KakaoUnlinkJob job = job(academy.getId(), "123456789");
        configure();
        when(client.unlink("123456789")).thenThrow(new IllegalStateException("test-admin-key private-body 123456789"))
                .thenReturn(KakaoUnlinkClient.Outcome.COMPLETED);
        String json = retry(job, job.getId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.completed").value(false))
                .andExpect(jsonPath("$.lastFailure").value("KAKAO_UNAVAILABLE"))
                .andReturn().getResponse().getContentAsString();
        em.flush();
        assertThat(json).doesNotContain("test-admin-key", "private-body", "123456789");
        assertThat(jobs.findById(job.getId())).get().extracting(KakaoUnlinkJob::getLastFailure)
                .isEqualTo("KAKAO_UNAVAILABLE");
        retry(job, job.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.completed").value(true));
        em.flush();
        assertThat(jobs.findById(job.getId())).isEmpty();
        service.assertNotPending("123456789");
    }

    @Test
    void success_deletes_the_minimal_identifier_and_retrying_a_deleted_job_does_not_call_again() throws Exception {
        KakaoUnlinkJob job = job(academy.getId(), "123456789");
        configure();
        when(client.unlink("123456789")).thenReturn(KakaoUnlinkClient.Outcome.COMPLETED);
        retry(job, job.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.completed").value(true))
                .andExpect(jsonPath("$.lastFailure").isEmpty());
        em.flush();
        assertThat(jobs.findByProviderSubject("123456789")).isEmpty();
        retry(job, job.getId()).andExpect(status().isBadRequest());
        verify(client).unlink("123456789");
    }

    @Test
    void confirmation_must_match_the_exact_job_id_before_any_remote_call() throws Exception {
        KakaoUnlinkJob job = job(academy.getId(), "123456789");
        configure();
        retry(job, job.getId() + 1).andExpect(status().isBadRequest());
        assertThat(jobs.findById(job.getId())).get().extracting(KakaoUnlinkJob::getAttempts).isEqualTo(0);
        verifyNoInteractions(client);
    }

    @Test
    void anonymous_teacher_and_other_academy_admin_cannot_list_or_retry() throws Exception {
        KakaoUnlinkJob job = job(academy.getId(), "123456789");
        mockMvc.perform(get("/api/admin/kakao-unlinks")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/kakao-unlinks").session(session(TeacherAcademyRole.TEACHER)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/kakao-unlinks/{id}/retry", job.getId()).with(csrf())
                        .session(session(TeacherAcademyRole.TEACHER)).contentType("application/json")
                        .content("{\"confirmationJobId\":" + job.getId() + "}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/kakao-unlinks").session(session(TeacherAcademyRole.ASSISTANT)))
                .andExpect(status().isForbidden());
        Account guardian = Account.builder().build();
        em.persist(guardian);
        em.persist(AccountPersonaGrant.builder().account(guardian).persona(AccountPersona.GUARDIAN).build());
        GuardianAccountLifecycle lifetime = GuardianAccountLifecycle.builder().accountId(guardian.getId())
                .lastUsedAt(java.time.LocalDateTime.now()).build();
        em.persist(lifetime);
        em.flush();
        MockHttpSession guardianSession = new MockHttpSession();
        guardianSession.setAttribute("userId", guardian.getId());
        guardianSession.setAttribute("userRole", "GUARDIAN");
        guardianSession.setAttribute("guardianLifecycleId", lifetime.getId());
        mockMvc.perform(get("/api/admin/kakao-unlinks").session(guardianSession)).andExpect(status().isForbidden());
        KakaoUnlinkJob foreign = job(academy.getId() + 1000, "987654321");
        retry(foreign, foreign.getId()).andExpect(status().isForbidden());
        assertThat(jobs.findById(foreign.getId())).get().extracting(KakaoUnlinkJob::getAttempts).isEqualTo(0);
        verifyNoInteractions(client);
    }

    @Test
    void operator_owned_jobs_are_invisible_to_academy_administrators_and_default_operator_access_is_denied() throws Exception {
        service.enqueueForOperator("123456789");
        em.flush();
        KakaoUnlinkJob job = jobs.findByProviderSubject("123456789").orElseThrow();
        assertThat(job.getAcademyId()).isNull();
        mockMvc.perform(get("/api/admin/kakao-unlinks").session(session(TeacherAcademyRole.ACADEMY_ADMIN)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        retry(job, job.getId()).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/operator/guardian-privacy/kakao-unlinks")
                        .session(session(TeacherAcademyRole.ACADEMY_ADMIN))).andExpect(status().isForbidden());
        verifyNoInteractions(client);
    }

    @Test
    void allowlisted_service_operator_sees_only_global_jobs_and_retries_those_jobs_without_exposing_subjects() throws Exception {
        service.enqueueForOperator("123456789");
        em.flush();
        KakaoUnlinkJob global = jobs.findByProviderSubject("123456789").orElseThrow();
        KakaoUnlinkJob academyJob = job(academy.getId(), "987654321");
        guardianPrivacy.setOperatorTeacherIds(Set.of(admin.getId()));
        String json = mockMvc.perform(get("/api/operator/guardian-privacy/kakao-unlinks")
                        .session(session(TeacherAcademyRole.ACADEMY_ADMIN)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(global.getId()))
                .andReturn().getResponse().getContentAsString();
        assertThat(json).doesNotContain("123456789", "987654321", "providerSubject");
        mockMvc.perform(post("/api/operator/guardian-privacy/kakao-unlinks/{id}/retry", academyJob.getId())
                        .with(csrf()).session(session(TeacherAcademyRole.ACADEMY_ADMIN)).contentType("application/json")
                        .content("{\"confirmationJobId\":" + academyJob.getId() + "}"))
                .andExpect(status().isForbidden());
        configure();
        when(client.unlink("123456789")).thenReturn(KakaoUnlinkClient.Outcome.COMPLETED);
        mockMvc.perform(post("/api/operator/guardian-privacy/kakao-unlinks/{id}/retry", global.getId())
                        .with(csrf()).session(session(TeacherAcademyRole.ACADEMY_ADMIN)).contentType("application/json")
                        .content("{\"confirmationJobId\":" + global.getId() + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.completed").value(true));
        assertThat(jobs.findById(global.getId())).isEmpty();
        assertThat(jobs.findById(academyJob.getId())).isPresent();
    }

    private KakaoUnlinkJob job(Long academyId, String subject) {
        service.enqueue(academyId, subject);
        em.flush();
        return jobs.findByProviderSubject(subject).orElseThrow();
    }

    private void configure() {
        properties.setEnabled(true);
        properties.setAdminKey("test-admin-key");
    }

    private MockHttpSession session(TeacherAcademyRole role) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", admin.getId());
        session.setAttribute("userRole", "TEACHER");
        session.setAttribute("activeAcademyId", academy.getId());
        session.setAttribute("activeRole", role.name());
        return session;
    }

    private ResultActions retry(KakaoUnlinkJob job, Long confirmation) throws Exception {
        return mockMvc.perform(post("/api/admin/kakao-unlinks/{id}/retry", job.getId()).with(csrf())
                .session(session(TeacherAcademyRole.ACADEMY_ADMIN)).contentType("application/json")
                .content("{\"confirmationJobId\":" + confirmation + "}"));
    }
}
