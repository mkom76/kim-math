package com.example.controller;

import com.example.config.SmsProperties;
import com.example.dto.SmsPreviewRequest;
import com.example.entity.*;
import com.example.repository.SmsBatchRepository;
import com.example.service.sms.SmsClient;
import com.example.service.sms.SmsCredentials;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "app.sms.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "app.sms.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:smsbatchtest;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SmsBatchControllerTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager manager;
    @Autowired SmsBatchRepository batches;
    @Autowired SmsProperties properties;
    @MockitoBean SmsClient solapi;
    private TransactionTemplate tx;
    private Long teacherId;
    private Long otherTeacherId;
    private Long academyId;
    private Long classId;
    private Long studentId;
    private String userId;
    private String otherUserId;

    private SmsClient.Balance balance(int amount) {
        return new SmsClient.Balance(BigDecimal.valueOf(amount), BigDecimal.ZERO, BigDecimal.valueOf(18), BigDecimal.valueOf(45));
    }

    @BeforeEach
    void setup() throws Exception {
        tx = new TransactionTemplate(manager);
        properties.setEnabled(true);
        when(solapi.verifyAccount(any())).thenAnswer(call -> "org-" + call.<SmsCredentials>getArgument(0).apiKey());
        when(solapi.remain(any())).thenReturn(balance(1000));
        when(solapi.sendMass(any(), anyList(), anyString()))
                .thenAnswer(invocation -> new SmsClient.SendResult("G4V12345", ((List<?>) invocation.getArgument(1)).size(), Set.of()));
        tx.executeWithoutResult(ignored -> {
            Academy academy = Academy.builder().name("문자 테스트 학원").build();
            em.persist(academy);
            academyId = academy.getId();
            Teacher first = teacher();
            Teacher second = teacher();
            teacherId = first.getId();
            otherTeacherId = second.getId();
            AcademyClass clazz = AcademyClass.builder().name("문자 반").academy(academy).ownerTeacherId(teacherId).build();
            em.persist(clazz);
            classId = clazz.getId();
            Student student = student(clazz, "학생1", "010-1234-5678");
            studentId = student.getId();
        });
        userId = "solapi" + teacherId;
        otherUserId = "solapi" + otherTeacherId;
        connect(teacherId, userId);
        connect(otherTeacherId, otherUserId);
    }

    @Test
    void ownAccountPaysAndRepeatSendDoesNotSendTwice() throws Exception {
        JsonNode draft = preview(teacherId, List.of(studentId), "GENERAL", "학부모 안내입니다.");
        Long batchId = draft.path("id").asLong();
        when(solapi.sendMass(any(), anyList(), anyString())).thenAnswer(invocation -> {
            SmsCredentials credentials = invocation.getArgument(0);
            assertThat(credentials.teacherId()).isEqualTo(teacherId);
            assertThat(credentials.userId()).isEqualTo("org-" + userId);
            assertThat(credentials.apiKey()).isEqualTo(userId);
            assertThat(credentials.apiSecret()).isEqualTo("secret-" + teacherId);
            // This test is deliberately non-transactional: the send marker must be committed before I/O.
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(batches.findById(batchId).orElseThrow().getStatus()).isEqualTo("SENDING");
            return new SmsClient.SendResult("G4V12345", 1, Set.of());
        });
        for (int n = 0; n < 2; n++) {
            mvc.perform(post("/api/sms/batches/{id}/send", batchId).session(session(teacherId)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        }
        mvc.perform(get("/api/sms/batches").session(session(teacherId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].recipientCount").value(1))
                .andExpect(jsonPath("$[0].status").value("ACCEPTED"))
                .andExpect(jsonPath("$[0].recipients").doesNotExist());
        verify(solapi, times(1)).sendMass(any(), anyList(), anyString());
    }

    @Test
    void previewValidatesByteLimitWithoutProviderCalls() throws Exception {
        clearInvocations(solapi);
        String single = "한".repeat(45);
        assertThat(preview(teacherId, List.of(studentId), "GENERAL", single).path("messageType").asText())
                .isEqualTo("SMS");
        JsonNode draft = preview(teacherId, List.of(studentId), "GENERAL", single + "!");
        assertThat(draft.path("messageType").asText()).isEqualTo("LMS");
        verifyNoInteractions(solapi);
        assertThat(batches.findById(draft.path("id").asLong()).orElseThrow().getProviderMessageId()).isNull();
    }

    private JsonNode directPreview(String requestId, List<String> phones) throws Exception {
        var request = new SmsPreviewRequest(requestId, List.of(), "DIRECT", "개별 안내", phones);
        return json.readTree(mvc.perform(post("/api/sms/batches/preview").session(session(teacherId))
                .contentType("application/json").content(json.writeValueAsString(request)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void directNumbersNeedNoStudentAreDeduplicatedAndRemainMaskedInHistory() throws Exception {
        String key = UUID.randomUUID().toString();
        var draft = directPreview(key, List.of("010-2222-3333", "+82 10 2222 3333", "01044445555"));
        long id = draft.path("id").asLong();
        assertThat(draft.path("purpose").asText()).isEqualTo("DIRECT");
        assertThat(draft.path("recipients").size()).isEqualTo(2);
        assertThat(draft.path("recipients").get(0).path("phone").asText()).isEqualTo("010-****-3333");
        assertThat(draft.toString()).doesNotContain("01022223333", "01044445555");
        assertThat(directPreview(key, List.of("01022223333", "01044445555")).path("id").asLong()).isEqualTo(id);
        var changed = new SmsPreviewRequest(key, List.of(), "DIRECT", "개별 안내", List.of("01022223334"));
        mvc.perform(post("/api/sms/batches/preview").session(session(teacherId)).contentType("application/json")
                .content(json.writeValueAsString(changed))).andExpect(status().isConflict());
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(otherTeacherId))).andExpect(status().isForbidden());
        for (int n = 0; n < 2; n++) {
            mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        }
        verify(solapi).sendMass(any(), eq(List.of(new SmsClient.OutgoingMessage("01022223333", "개별 안내"),
                new SmsClient.OutgoingMessage("01044445555", "개별 안내"))), eq("SMS"));
        mvc.perform(get("/api/sms/batches").session(session(teacherId))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].recipientCount").value(2)).andExpect(jsonPath("$[0].purpose").value("DIRECT"));
        when(solapi.deliveries(any(), anyString())).thenReturn(List.of(new SmsClient.Delivery("01022223333", "발송 완료")));
        mvc.perform(post("/api/sms/batches/{id}/refresh", id).session(session(teacherId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.recipients[0].deliveryState").value("발송 완료"));
    }

    @Test
    void directEntryNeverMixesStudentsAndPhonesAndRejectsInvalidRecipients() throws Exception {
        String key = UUID.randomUUID().toString();
        for (var invalid : List.of(
                new SmsPreviewRequest(key, List.of(studentId), "DIRECT", "안내", List.of("01022223333")),
                new SmsPreviewRequest(key, List.of(studentId), "GENERAL", "안내", List.of("01022223333")),
                new SmsPreviewRequest(key, List.of(), "GENERAL", "안내"),
                new SmsPreviewRequest(key, List.of(), "DIRECT", "안내", List.of()),
                new SmsPreviewRequest(key, List.of(), "DIRECT", "안내", List.of("01022223333", "02-123-1234")),
                new SmsPreviewRequest(key, List.of(), "DIRECT", "안내", java.util.Collections.nCopies(501, "01022223333")))) {
            mvc.perform(post("/api/sms/batches/preview").session(session(teacherId)).contentType("application/json")
                    .content(json.writeValueAsString(invalid))).andExpect(status().isBadRequest());
        }
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void manualEntryRechecksOptOutIncludingSecondaryContactsAndDoesNotBypassAssignments() throws Exception {
        tx.executeWithoutResult(ignored -> em.find(Student.class, studentId).getGuardianContacts()
                .add(new GuardianContact("second", "이름", "010-4444-9999", false, true)));
        long id = directPreview(UUID.randomUUID().toString(), List.of("01044449999")).path("id").asLong();
        tx.executeWithoutResult(ignored -> {
            var contacts = em.find(Student.class, studentId).getGuardianContacts();
            contacts.removeIf(contact -> !contact.isPrimary());
            contacts.add(new GuardianContact("second", "이름", "010-4444-9999", false, false));
        });
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isConflict());
        var request = new SmsPreviewRequest(UUID.randomUUID().toString(), List.of(), "DIRECT", "안내", List.of("+82 10 4444 9999"));
        mvc.perform(post("/api/sms/batches/preview").session(session(teacherId)).contentType("application/json")
                .content(json.writeValueAsString(request))).andExpect(status().isConflict());
        mvc.perform(post("/api/sms/batches/preview").session(session(otherTeacherId)).contentType("application/json")
                .content(json.writeValueAsString(request))).andExpect(status().isForbidden());
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void directRequestCannotSendToRemovedGuardian() throws Exception {
        long linked = directPreview(UUID.randomUUID().toString(), List.of("01012345678")).path("id").asLong();
        replacePrimary("changed", "01099998888", true);
        mvc.perform(post("/api/sms/batches/{id}/send", linked).session(session(teacherId))).andExpect(status().isConflict());
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void retiredTestRequestsCannotBecomeBillable() throws Exception {
        clearInvocations(solapi);
        mvc.perform(post("/api/sms/batches/preview").session(session(teacherId)).contentType("application/json")
                .content(body(List.of(studentId), "SELF_TEST", "custom"))).andExpect(status().isBadRequest());
        for (boolean simulated : List.of(true, false)) {
            long id = directPreview(UUID.randomUUID().toString(), List.of("01090901234")).path("id").asLong();
            tx.executeWithoutResult(ignored -> {
                var batch = em.find(SmsBatch.class, id);
                if (simulated) batch.setTestMode(true);
                else batch.setPurpose("SELF_TEST");
            });
            mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isConflict());
        }
        verifyNoInteractions(solapi);
    }

    @Test
    void disabledServerBlocksExistingDraftsAndNewConnections() throws Exception {
        long id = directPreview(UUID.randomUUID().toString(), List.of("01090901234")).path("id").asLong();
        properties.setEnabled(false);
        clearInvocations(solapi);
        mvc.perform(get("/api/sms/account").session(session(teacherId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.available").value(false));
        mvc.perform(put("/api/sms/account").session(session(teacherId)).contentType("application/json")
                .content("{}")).andExpect(status().isServiceUnavailable());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId)))
                .andExpect(status().isServiceUnavailable());
        verifyNoInteractions(solapi);
    }

    @Test
    void currentAcademyAdminCanPrepareOnTheirOwnAccount() throws Exception {
        tx.executeWithoutResult(ignored -> em.createQuery("update TeacherAcademy ta set ta.role = :role where ta.teacherId = :teacher")
                .setParameter("teacher", otherTeacherId).setParameter("role", TeacherAcademyRole.ACADEMY_ADMIN).executeUpdate());
        MockHttpSession admin = session(otherTeacherId);
        admin.setAttribute("activeRole", "ACADEMY_ADMIN");
        mvc.perform(get("/api/sms/account").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("org-" + otherUserId));
        mvc.perform(post("/api/sms/batches/preview").session(admin).contentType("application/json")
                .content(body(List.of(studentId), "GENERAL", "안내")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.recipients.length()").value(1));
    }

    @Test
    void anotherKeyFromSameOrganizationCannotReplaceSecondTeachersConnectionOrSendFirstDraft() throws Exception {
        long id = directPreview(UUID.randomUUID().toString(), List.of("01055556666")).path("id").asLong();
        doReturn("org-" + userId).when(solapi).verifyAccount(argThat(c -> "replacement".equals(c.apiKey())));
        mvc.perform(put("/api/sms/account").session(session(otherTeacherId)).contentType("application/json")
                .content(json.writeValueAsString(java.util.Map.of(
                        "apiKey", "replacement", "apiSecret", "secret", "sender", "0212345678"))))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/sms/account").session(session(otherTeacherId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value("org-" + otherUserId));
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(otherTeacherId)))
                .andExpect(status().isForbidden());
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        verify(solapi).sendMass(argThat(c -> c.teacherId().equals(teacherId) && c.userId().equals("org-" + userId)),
                anyList(), eq("SMS"));
    }

    @Test
    void secondTeacherUsesOwnAccountEvenWhenSameAcademy() throws Exception {
        Long secondStudent = tx.execute(ignored -> {
            AcademyClass clazz = AcademyClass.builder().name("두번째 반")
                    .academy(em.find(Academy.class, academyId)).ownerTeacherId(otherTeacherId).build();
            em.persist(clazz);
            return student(clazz, "다른 학생", "01098765432").getId();
        });
        long id = preview(otherTeacherId, List.of(secondStudent), "GENERAL", "두번째 선생님 안내").path("id").asLong();
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(otherTeacherId))).andExpect(status().isOk());
        verify(solapi).sendMass(argThat(c -> c.teacherId().equals(otherTeacherId) && c.userId().equals("org-" + otherUserId)),
                anyList(), anyString());
    }

    @Test
    void concurrentConfirmationsDispatchOnlyOnceWithOsiv() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "동시 발송").path("id").asLong();
        CyclicBarrier barrier = new CyclicBarrier(2);
        when(solapi.remain(any())).thenAnswer(ignored -> {
            barrier.await(5, TimeUnit.SECONDS);
            return balance(1000);
        });
        Callable<Integer> confirm = () -> mvc.perform(post("/api/sms/batches/{id}/send", id)
                .session(session(teacherId))).andReturn().getResponse().getStatus();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(confirm);
            var second = pool.submit(confirm);
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(200);
        }
        verify(solapi, times(1)).sendMass(any(), anyList(), anyString());
    }

    @Test
    void foreignStudentAndOtherTeachersHistoryAreForbidden() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        mvc.perform(get("/api/sms/batches/{id}", id).session(session(otherTeacherId))).andExpect(status().isForbidden());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(otherTeacherId))).andExpect(status().isForbidden());
        mvc.perform(post("/api/sms/batches/preview").session(session(otherTeacherId)).contentType("application/json")
                        .content(body(List.of(studentId), "GENERAL", "안내")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/sms/batches").session(session(otherTeacherId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void switchingAcademyCannotReadOrSendPreviousDraft() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        MockHttpSession switched = session(teacherId);
        switched.setAttribute("activeAcademyId", academyId + 100000);
        mvc.perform(get("/api/sms/batches/{id}", id).session(switched)).andExpect(status().isForbidden());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(switched)).andExpect(status().isForbidden());
    }

    @Test
    void generalMessageDeduplicatesSiblingPhones() throws Exception {
        Long sibling = tx.execute(ignored -> student(em.find(AcademyClass.class, classId), "형제", "01012345678").getId());
        JsonNode general = preview(teacherId, List.of(studentId, sibling), "GENERAL", "공지사항");
        assertThat(general.path("recipients").size()).isEqualTo(1);
        assertThat(general.path("skipped").size()).isEqualTo(1);
    }

    @Test
    void onlyOptedInPrimaryReceivesAndSkippedNumbersStayPrivate() throws Exception {
        var ids = tx.execute(ignored -> {
            var clazz = em.find(AcademyClass.class, classId);
            var main = em.find(Student.class, studentId);
            main.getGuardianContacts().add(new GuardianContact(null, "부", "01011112222", false, true));
            Student off = student(clazz, "수신 꺼짐", null);
            off.getGuardianContacts().add(new GuardianContact(null, "부", "01033334444", true, false));
            off.getGuardianContacts().add(new GuardianContact(null, "모", "01055556666", false, true));
            Student missing = student(clazz, "미등록", null);
            Student invalid = student(clazz, "잘못된 번호", "0101234567");
            Student withdrawn = student(clazz, "퇴원", "01000001234");
            withdrawn.setWithdrawnAt(LocalDateTime.now());
            Student pending = student(clazz, "대기", "01000004321");
            pending.setStatus(StudentStatus.PENDING_CONSENT);
            return List.of(studentId, off.getId(), missing.getId(), invalid.getId(), withdrawn.getId(), pending.getId());
        });
        JsonNode draft = preview(teacherId, ids, "GENERAL", "공지");
        assertThat(draft.path("recipients").size()).isEqualTo(1);
        assertThat(draft.path("recipients").get(0).path("phone").asText()).isEqualTo("010-****-5678");
        assertThat(draft.path("skipped").size()).isEqualTo(5);
        assertThat(draft.toString()).contains("수신 꺼짐", "대표번호 미등록", "퇴원한 학생", "계정 비활성")
                .doesNotContain("01012345678", "01011112222", "01033334444", "01055556666");
        mvc.perform(post("/api/sms/batches/{id}/send", draft.path("id").asLong()).session(session(teacherId)))
                .andExpect(status().isOk());
        verify(solapi).sendMass(any(), eq(List.of(new SmsClient.OutgoingMessage("01012345678", "공지"))), eq("SMS"));
    }

    @Test
    void primaryOrOptInChangeRequiresNewPreviewEvenWhenPhoneIsUnchanged() throws Exception {
        for (boolean enabled : List.of(false, true)) {
            replacePrimary("original", "01012345678", true);
            long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
            replacePrimary(enabled ? "replacement" : "original", "01012345678", enabled);
            mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId)))
                    .andExpect(status().isConflict());
        }
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    private void replacePrimary(String id, String phone, boolean enabled) {
        tx.executeWithoutResult(ignored -> {
            var contacts = em.find(Student.class, studentId).getGuardianContacts();
            contacts.clear();
            contacts.add(new GuardianContact(id, "대표", phone, true, enabled));
        });
    }

    @Test
    void completedEnrollmentGrantsNeitherNewPreviewNorConfirmation() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        tx.executeWithoutResult(ignored -> em.persist(StudentClassEnrollment.builder()
                .student(em.find(Student.class, studentId)).academyClass(em.find(AcademyClass.class, classId))
                .startedAt(LocalDateTime.now().minusDays(1)).endedAt(LocalDateTime.now())
                .status(StudentClassEnrollmentStatus.COMPLETED).build()));
        mvc.perform(post("/api/sms/batches/preview").session(session(teacherId)).contentType("application/json")
                .content(body(List.of(studentId), "GENERAL", "안내"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isForbidden());
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void revokedTeacherMembershipCannotUseSavedSessionOrAccount() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        tx.executeWithoutResult(ignored -> em.createQuery("delete from TeacherAcademy ta where ta.teacherId = :teacher")
                .setParameter("teacher", teacherId).executeUpdate());
        mvc.perform(get("/api/sms/account").session(session(teacherId))).andExpect(status().isForbidden());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isForbidden());
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void balanceUsesAccountPricesAndPoints() throws Exception {
        when(solapi.remain(any())).thenReturn(new SmsClient.Balance(BigDecimal.ZERO, BigDecimal.valueOf(300),
                new BigDecimal("17.5"), BigDecimal.valueOf(45)));
        mvc.perform(get("/api/sms/balance").session(session(teacherId))).andExpect(status().isOk())
                .andExpect(jsonPath("$.smsRemaining").value(17)).andExpect(jsonPath("$.lmsRemaining").value(6))
                .andExpect(jsonPath("$.point").value(300)).andExpect(jsonPath("$.smsPrice").value(17.5));
    }

    @Test
    void lowBalanceDoesNotDispatchOrChangeDraft() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        when(solapi.remain(any())).thenReturn(balance(0));
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isConflict());
        assertThat(batches.findById(id).orElseThrow().getStatus()).isEqualTo("DRAFT");
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void timeoutIsUnknownAndNeverAutomaticallyResent() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        when(solapi.sendMass(any(), anyList(), anyString())).thenThrow(new IllegalStateException("transport failure"));
        for (int n = 0; n < 2; n++) {
            mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNKNOWN"));
        }
        verify(solapi, times(1)).sendMass(any(), anyList(), anyString());
    }

    @Test
    void partialResponseStaysPartialAndRefreshShowsPerPhoneResult() throws Exception {
        Long another = tx.execute(ignored -> student(em.find(AcademyClass.class, classId), "다른 번호", "01099998888").getId());
        long id = preview(teacherId, List.of(studentId, another), "GENERAL", "안내").path("id").asLong();
        when(solapi.sendMass(any(), anyList(), anyString())).thenReturn(new SmsClient.SendResult("G4V12345", 1, Set.of("01099998888")));
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PARTIAL"));
        when(solapi.deliveries(any(), eq("G4V12345"))).thenReturn(List.of(
                new SmsClient.Delivery("01012345678", "발송완료")));
        mvc.perform(post("/api/sms/batches/{id}/refresh", id).session(session(teacherId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.recipients[0].deliveryState").value("발송완료"))
                .andExpect(jsonPath("$.recipients[1].deliveryState").value("접수 실패"));
    }

    @Test
    void noEligiblePrimaryBlocksDispatchAndUnsupportedPurposeIsRejected() throws Exception {
        replacePrimary("primary", "01012345678", false);
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/sms/batches/preview").session(session(teacherId)).contentType("application/json")
                .content(body(List.of(studentId), "CONSENT", "안내"))).andExpect(status().isBadRequest());
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void accountChangeOrDisconnectDoesNotMovePreparedCosts() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        connect(teacherId, userId + "new");
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isConflict());
        mvc.perform(delete("/api/sms/account").session(session(teacherId))).andExpect(status().isNoContent());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isConflict());
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void changedPhoneRequiresNewPreview() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        replacePrimary("primary", "01022223333", true);
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isConflict());
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void idempotencyRejectsChangedContentAndEmojiAndOversizedMessages() throws Exception {
        String requestId = UUID.randomUUID().toString();
        SmsPreviewRequest request = new SmsPreviewRequest(requestId, List.of(studentId), "GENERAL", "첫 내용");
        String original = json.writeValueAsString(request);
        long id = json.readTree(mvc.perform(post("/api/sms/batches/preview").session(session(teacherId))
                .contentType("application/json").content(original)).andReturn().getResponse().getContentAsString()).path("id").asLong();
        mvc.perform(post("/api/sms/batches/preview").session(session(teacherId)).contentType("application/json").content(original))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        mvc.perform(post("/api/sms/batches/preview").session(session(teacherId)).contentType("application/json")
                        .content(json.writeValueAsString(new SmsPreviewRequest(requestId, List.of(studentId), "GENERAL", "다른 내용"))))
                .andExpect(status().isConflict());
        for (String message : List.of("이모지 😀", "가".repeat(1001))) {
            mvc.perform(post("/api/sms/batches/preview").session(session(teacherId)).contentType("application/json")
                    .content(body(List.of(studentId), "GENERAL", message))).andExpect(status().isBadRequest());
        }
    }

    private MockHttpSession assignedAssistant() {
        tx.executeWithoutResult(ignored -> {
            em.createQuery("update TeacherAcademy m set m.role=:role where m.teacherId=:id and m.academyId=:academy")
                    .setParameter("role", TeacherAcademyRole.ASSISTANT).setParameter("id", otherTeacherId)
                    .setParameter("academy", academyId).executeUpdate();
            em.find(Teacher.class, otherTeacherId).setName("조교1");
            em.persist(ClassAssistant.builder().classId(classId).teacherId(otherTeacherId).build());
        });
        var assistant = session(otherTeacherId);
        assistant.setAttribute("activeRole", "ASSISTANT");
        return assistant;
    }

    private String assistantRequest(Long student, String phone) throws Exception {
        return json.writeValueAsString(phone == null
                ? new SmsPreviewRequest(UUID.randomUUID().toString(), List.of(student), "GENERAL", "안내", List.of(), classId)
                : new SmsPreviewRequest(UUID.randomUUID().toString(), List.of(), "DIRECT", "안내", List.of(phone)));
    }

    private long assistantPreview(MockHttpSession session, String request) throws Exception {
        var result = mvc.perform(post("/api/sms/batches/preview").session(session)
                        .contentType("application/json").content(request))
                .andExpect(status().isOk()).andExpect(jsonPath("$.recipients.length()").value(1)).andReturn();
        String response = result.getResponse().getContentAsString();
        assertThat(response).doesNotContain("01012345678", "0212345678", "apiSecret", "apiKey", "balance", "smsRemaining", "org-");
        var draft = json.readTree(response);
        assertThat(draft.path("assistantClassId").asLong()).isEqualTo(classId);
        assertThat(draft.path("billing").path("estimatedCost").asInt()).isEqualTo(18);
        return json.readTree(response).path("id").asLong();
    }

    @Test
    void assistantUsesOwnersAccountAndOnlyOwnerCanManageIt() throws Exception {
        tx.executeWithoutResult(ignored -> em.createQuery("delete from TeacherSmsAccount where teacherId = :id")
                .setParameter("id", otherTeacherId).executeUpdate());
        var assistant = assignedAssistant();
        mvc.perform(get("/api/sms/account").session(assistant)).andExpect(status().isOk())
                .andExpect(jsonPath("$.connected").value(false));
        mvc.perform(delete("/api/sms/account").session(assistant)).andExpect(status().is2xxSuccessful());
        String request = assistantRequest(studentId, null);
        long id = assistantPreview(assistant, request);
        assertThat(assistantPreview(assistant, request)).isEqualTo(id);
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId)))
                .andExpect(status().isForbidden());
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/sms/batches/{id}/send", id).session(assistant))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        }
        verify(solapi).sendMass(argThat(c -> c.teacherId().equals(teacherId)
                && c.apiKey().equals(userId) && c.apiSecret().equals("secret-" + teacherId)
                && c.sender().equals("0212345678")), argThat(messages -> messages.size() == 1
                && messages.getFirst().phone().equals("01012345678")), eq("SMS"));
        verify(solapi, never()).remain(argThat(c -> !teacherId.equals(c.teacherId())));
        when(solapi.deliveries(any(), eq("G4V12345"))).thenReturn(List.of(new SmsClient.Delivery("01012345678", "수신 완료")));
        for (var viewer : List.of(assistant, session(teacherId))) {
            mvc.perform(get("/api/sms/batches").session(viewer))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].actorName").value("조교1"))
                    .andExpect(jsonPath("$[0].ownerName").value("선생님"))
                    .andExpect(jsonPath("$[0].className").value("문자 반"));
            mvc.perform(post("/api/sms/batches/{id}/refresh", id).session(viewer)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.recipients[0].deliveryState").value("수신 완료"));
        }
        verify(solapi, times(2)).deliveries(argThat(c -> teacherId.equals(c.teacherId())), eq("G4V12345"));
        mvc.perform(get("/api/students/guardian-contacts/{id}/history", studentId).session(assistant))
                .andExpect(status().isForbidden());
    }

    @Test
    void missingOwnerAccountNeverFallsBackToAssistantCredentials() throws Exception {
        var assistant = assignedAssistant();
        mvc.perform(delete("/api/sms/account").session(session(teacherId))).andExpect(status().isNoContent());
        clearInvocations(solapi);
        mvc.perform(post("/api/sms/batches/preview").session(assistant).contentType("application/json")
                .content(assistantRequest(studentId, null))).andExpect(status().isConflict());
        verifyNoInteractions(solapi);
    }

    @Test
    void ownerChangeDuringBalanceCheckPreventsDispatch() throws Exception {
        var assistant = assignedAssistant();
        long id = assistantPreview(assistant, assistantRequest(studentId, null));
        var replacement = tx.execute(ignored -> teacher().getId());
        connect(replacement, "new" + replacement);
        when(solapi.remain(any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            tx.executeWithoutResult(ignored -> em.find(AcademyClass.class, classId).setOwnerTeacherId(replacement));
            return balance(1000);
        });
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(assistant)).andExpect(status().isForbidden());
        mvc.perform(get("/api/sms/batches/{id}", id).session(assistant)).andExpect(status().isForbidden());
        mvc.perform(get("/api/sms/batches").session(assistant)).andExpect(jsonPath("$.length()").value(0));
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void assistantCanSendAcrossAssignedClassesWithOwnAccount() throws Exception {
        var assistant = assignedAssistant();
        var second = tx.execute(ignored -> {
            var clazz = AcademyClass.builder().name("추가 반").academy(em.find(Academy.class, academyId))
                    .ownerTeacherId(teacherId).build();
            em.persist(clazz);
            em.persist(ClassAssistant.builder().classId(clazz.getId()).teacherId(otherTeacherId).build());
            return student(clazz, "추가 학생", "010-7777-8888").getId();
        });
        var response = mvc.perform(post("/api/sms/batches/preview").session(assistant)
                .contentType("application/json").content(body(List.of(studentId, second), "GENERAL", "안내")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.recipients.length()").value(2)).andReturn();
        long id = json.readTree(response.getResponse().getContentAsString()).path("id").asLong();
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(assistant)).andExpect(status().isOk());
        verify(solapi).sendMass(argThat(c -> c.teacherId().equals(otherTeacherId)), argThat(m -> m.size() == 2), eq("SMS"));
        mvc.perform(get("/api/sms/batches").session(assistant)).andExpect(jsonPath("$[0].id").value(id));
    }

    @Test
    void assistantCannotMixClassesOrChooseAnotherPayer() throws Exception {
        var assistant = assignedAssistant();
        var otherOwner = tx.execute(ignored -> teacher().getId());
        connect(otherOwner, "extra" + otherOwner);
        var otherClass = tx.execute(ignored -> {
            var clazz = AcademyClass.builder().name("다른 반").academy(em.find(Academy.class, academyId))
                    .ownerTeacherId(otherOwner).build();
            em.persist(clazz);
            em.persist(ClassAssistant.builder().classId(clazz.getId()).teacherId(otherTeacherId).build());
            return clazz.getId();
        });
        clearInvocations(solapi);
        for (var request : List.of(
                json.writeValueAsString(new SmsPreviewRequest(UUID.randomUUID().toString(), List.of(),
                        "DIRECT", "안내", List.of("01077778888"), classId)),
                json.writeValueAsString(
                new SmsPreviewRequest(UUID.randomUUID().toString(), List.of(studentId), "GENERAL", "안내", List.of(), otherClass)))) {
            mvc.perform(post("/api/sms/batches/preview").session(assistant)
                    .contentType("application/json").content(request)).andExpect(status().isForbidden());
        }
        mvc.perform(post("/api/sms/batches/preview").session(session(teacherId))
                .contentType("application/json").content(assistantRequest(studentId, null))).andExpect(status().isForbidden());
        verifyNoInteractions(solapi);
    }

    @Test
    void selectedEnrollmentDeterminesPayerForStudentInTwoClasses() throws Exception {
        var assistant = assignedAssistant();
        var anotherOwner = tx.execute(ignored -> teacher().getId());
        connect(anotherOwner, "owner" + anotherOwner);
        var anotherClass = tx.execute(ignored -> {
            var clazz = AcademyClass.builder().name("심화반").academy(em.find(Academy.class, academyId))
                    .ownerTeacherId(anotherOwner).build();
            em.persist(clazz);
            em.persist(ClassAssistant.builder().classId(clazz.getId()).teacherId(otherTeacherId).build());
            for (var current : List.of(clazz, em.find(AcademyClass.class, classId))) {
                em.persist(StudentClassEnrollment.builder().student(em.find(Student.class, studentId))
                        .academyClass(current).startedAt(LocalDateTime.now()).status(StudentClassEnrollmentStatus.ACTIVE).build());
            }
            return clazz.getId();
        });
        var key = UUID.randomUUID().toString();
        var request = new SmsPreviewRequest(key, List.of(studentId), "GENERAL", "안내", List.of(), anotherClass);
        var result = mvc.perform(post("/api/sms/batches/preview").session(assistant)
                        .contentType("application/json").content(json.writeValueAsString(request)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.billing.className").value("심화반")).andReturn();
        long id = json.readTree(result.getResponse().getContentAsString()).path("id").asLong();
        mvc.perform(post("/api/sms/batches/preview").session(assistant).contentType("application/json")
                .content(json.writeValueAsString(new SmsPreviewRequest(key, List.of(studentId), "GENERAL", "안내", List.of(), classId))))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(assistant)).andExpect(status().isOk());
        verify(solapi).sendMass(argThat(c -> anotherOwner.equals(c.teacherId())), anyList(), eq("SMS"));
        mvc.perform(get("/api/sms/batches/{id}", id).session(session(teacherId))).andExpect(status().isForbidden());
        mvc.perform(get("/api/sms/batches/{id}", id).session(session(anotherOwner))).andExpect(status().isOk());
    }

    @Test
    void assistantCannotSendWhenClassEndsOrOwnerReconnects() throws Exception {
        var assistant = assignedAssistant();
        long id = assistantPreview(assistant, assistantRequest(studentId, null));
        connect(teacherId, "changed" + teacherId);
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(assistant)).andExpect(status().isConflict());
        long next = assistantPreview(assistant, assistantRequest(studentId, null));
        tx.executeWithoutResult(ignored -> em.find(AcademyClass.class, classId).setEndedAt(LocalDateTime.now()));
        mvc.perform(post("/api/sms/batches/{id}/send", next).session(assistant)).andExpect(status().isForbidden());
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void assistantCannotBypassAssignmentThroughDirectNumbers() throws Exception {
        var assistant = assignedAssistant();
        var unrelated = tx.execute(ignored -> {
            var clazz = AcademyClass.builder().name("다른반").academy(em.find(Academy.class, academyId))
                    .ownerTeacherId(teacherId).build();
            em.persist(clazz);
            return student(clazz, "다른 학생", "010-7777-8888").getId();
        });
        for (String request : List.of(assistantRequest(unrelated, null), assistantRequest(null, "01077778888"), body(List.of(unrelated), "GENERAL", "안내"))) {
            mvc.perform(post("/api/sms/batches/preview").session(assistant)
                    .contentType("application/json").content(request)).andExpect(status().isForbidden());
        }
        replacePrimary("new", "01012345678", false);
        mvc.perform(post("/api/sms/batches/preview").session(assistant)
                .contentType("application/json").content(assistantRequest(studentId, null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.recipients.length()").value(0))
                .andExpect(jsonPath("$.skipped.length()").value(1));
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void assistantDirectMessagesUseOwnAccountAndRejectStaleRole() throws Exception {
        var oldDraft = mvc.perform(post("/api/sms/batches/preview").session(session(otherTeacherId))
                .contentType("application/json").content(assistantRequest(null, "01022223333")))
                .andExpect(status().isOk()).andReturn();
        var id = json.readTree(oldDraft.getResponse().getContentAsString()).path("id").asLong();
        var assistant = assignedAssistant();
        clearInvocations(solapi);
        for (String phone : List.of("01012345678", "01022223333")) {
            mvc.perform(post("/api/sms/batches/preview").session(assistant)
                    .contentType("application/json").content(assistantRequest(null, phone)))
                    .andExpect(status().isOk());
        }
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(assistant))
                .andExpect(status().isOk());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(otherTeacherId)))
                .andExpect(status().isForbidden());
        verify(solapi).sendMass(argThat(c -> c.teacherId().equals(otherTeacherId)), anyList(), anyString());
    }

    @Test
    void assistantAssignmentAndMembershipAreRecheckedBeforeBilling() throws Exception {
        var assistant = assignedAssistant();
        var general = assistantPreview(assistant, assistantRequest(studentId, null));
        tx.executeWithoutResult(ignored -> em.remove(em.find(ClassAssistant.class,
                new ClassAssistant.PK(classId, otherTeacherId))));
        mvc.perform(post("/api/sms/batches/{id}/send", general).session(assistant))
                .andExpect(status().isForbidden());
        tx.executeWithoutResult(ignored -> em.createQuery("delete from TeacherAcademy m where m.teacherId = :id")
                .setParameter("id", otherTeacherId).executeUpdate());
        mvc.perform(get("/api/sms/account").session(assistant)).andExpect(status().isForbidden());
        mvc.perform(post("/api/sms/batches/{id}/send", general).session(assistant))
                .andExpect(status().isForbidden());
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void assistantLosesAccessWhenStudentEnrollmentEndsEvenIfLegacyClassStillMatches() throws Exception {
        var assistant = assignedAssistant();
        tx.executeWithoutResult(ignored -> em.persist(StudentClassEnrollment.builder()
                .student(em.find(Student.class, studentId)).academyClass(em.find(AcademyClass.class, classId))
                .startedAt(LocalDateTime.now().minusDays(2)).status(StudentClassEnrollmentStatus.ACTIVE).build()));
        long id = assistantPreview(assistant, assistantRequest(studentId, null));
        tx.executeWithoutResult(ignored -> em.createQuery("update StudentClassEnrollment e set e.status=:status where e.student.id=:student")
                .setParameter("status", StudentClassEnrollmentStatus.COMPLETED).setParameter("student", studentId).executeUpdate());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(assistant)).andExpect(status().isForbidden());
        mvc.perform(post("/api/sms/batches/preview").session(assistant)
                .contentType("application/json").content(assistantRequest(studentId, null)))
                .andExpect(status().isForbidden());
        verify(solapi, never()).sendMass(any(), anyList(), anyString());
    }

    @Test
    void studentAndStaleAssistantSessionCannotUsePersonalSms() throws Exception {
        MockHttpSession assistant = session(teacherId);
        assistant.setAttribute("activeRole", "ASSISTANT");
        mvc.perform(get("/api/sms/account").session(assistant)).andExpect(status().isForbidden());
        mvc.perform(get("/api/sms/batches").session(assistant)).andExpect(status().isForbidden());
        MockHttpSession student = new MockHttpSession();
        student.setAttribute("userId", studentId);
        student.setAttribute("userRole", "STUDENT");
        student.setAttribute("studentAcademyId", academyId);
        mvc.perform(get("/api/sms/account").session(student)).andExpect(status().isForbidden());
        mvc.perform(get("/api/sms/batches").session(student)).andExpect(status().isForbidden());
    }

    private JsonNode preview(Long teacher, List<Long> ids, String purpose, String message) throws Exception {
        return json.readTree(mvc.perform(post("/api/sms/batches/preview").session(session(teacher))
                .contentType("application/json").content(body(ids, purpose, message)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private String body(List<Long> ids, String purpose, String message) throws Exception {
        return json.writeValueAsString(new SmsPreviewRequest(UUID.randomUUID().toString(), ids, purpose, message));
    }

    private void connect(Long teacher, String user) throws Exception {
        mvc.perform(put("/api/sms/account").session(session(teacher)).contentType("application/json")
                .content(json.writeValueAsString(java.util.Map.of("apiKey", user, "apiSecret", "secret-" + teacher, "sender", "0212345678"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.apiKey").doesNotExist())
                .andExpect(jsonPath("$.apiSecret").doesNotExist());
    }

    private MockHttpSession session(Long teacher) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", teacher);
        session.setAttribute("userRole", "TEACHER");
        session.setAttribute("activeAcademyId", academyId);
        session.setAttribute("activeRole", "TEACHER");
        return session;
    }

    private Teacher teacher() {
        Teacher teacher = Teacher.builder().name("선생님").username(UUID.randomUUID().toString()).build();
        em.persist(teacher);
        em.persist(TeacherAcademy.builder().teacherId(teacher.getId()).academyId(academyId).role(TeacherAcademyRole.TEACHER).build());
        return teacher;
    }

    private Student student(AcademyClass clazz, String name, String phone) {
        Student student = Student.builder().name(name).school("학교").grade("고1")
                .academy(clazz.getAcademy()).academyClass(clazz).build();
        if (phone != null) student.getGuardianContacts().add(new GuardianContact(null, "보호자", phone, true, true));
        em.persist(student);
        return student;
    }
}
