package com.example.controller;

import com.example.config.SmsProperties;
import com.example.dto.SmsPreviewRequest;
import com.example.entity.*;
import com.example.repository.SmsBatchRepository;
import com.example.service.sms.AligoClient;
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
import java.util.List;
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
        "app.sms.test-mode=false",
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
    @MockitoBean AligoClient aligo;
    private TransactionTemplate tx;
    private Long teacherId;
    private Long otherTeacherId;
    private Long academyId;
    private Long classId;
    private Long studentId;
    private String userId;
    private String otherUserId;

    @BeforeEach
    void setup() throws Exception {
        tx = new TransactionTemplate(manager);
        properties.setTestMode(false);
        when(aligo.remain(any())).thenReturn(new AligoClient.Balance(1000, 1000));
        when(aligo.sendMass(any(), anyList(), anyString(), anyBoolean()))
                .thenAnswer(invocation -> new AligoClient.SendResult("12345", ((List<?>) invocation.getArgument(1)).size(), 0));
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
        userId = "aligo" + teacherId;
        otherUserId = "aligo" + otherTeacherId;
        connect(teacherId, userId);
        connect(otherTeacherId, otherUserId);
    }

    @Test
    void ownAccountPaysAndRepeatSendDoesNotSendTwice() throws Exception {
        JsonNode draft = preview(teacherId, List.of(studentId), "GENERAL", "학부모 안내입니다.");
        Long batchId = draft.path("id").asLong();
        when(aligo.sendMass(any(), anyList(), anyString(), anyBoolean())).thenAnswer(invocation -> {
            SmsCredentials credentials = invocation.getArgument(0);
            assertThat(credentials.teacherId()).isEqualTo(teacherId);
            assertThat(credentials.userId()).isEqualTo(userId);
            assertThat(credentials.apiKey()).isEqualTo("secret-" + teacherId);
            // This test is deliberately non-transactional: the send marker must be committed before I/O.
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(batches.findById(batchId).orElseThrow().getStatus()).isEqualTo("SENDING");
            return new AligoClient.SendResult("12345", 1, 0);
        });
        for (int n = 0; n < 2; n++) {
            mvc.perform(post("/api/sms/batches/{id}/send", batchId).session(session(teacherId)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        }
        mvc.perform(get("/api/sms/batches").session(session(teacherId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].recipientCount").value(1))
                .andExpect(jsonPath("$[0].status").value("ACCEPTED"))
                .andExpect(jsonPath("$[0].recipients").doesNotExist());
        verify(aligo, times(1)).sendMass(any(), anyList(), anyString(), eq(false));
    }

    @Test
    void testModeUsesProviderTestFlagAndByteLimitEvenForOneRecipient() throws Exception {
        properties.setTestMode(true);
        String single = "한".repeat(45);
        assertThat(preview(teacherId, List.of(studentId), "GENERAL", single).path("messageType").asText())
                .isEqualTo("SMS");
        JsonNode draft = preview(teacherId, List.of(studentId), "GENERAL", single + "!");
        assertThat(draft.path("messageType").asText()).isEqualTo("LMS");
        mvc.perform(post("/api/sms/batches/{id}/send", draft.path("id").asLong()).session(session(teacherId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("TESTED"));
        verify(aligo).sendMass(any(), anyList(), eq("LMS"), eq(true));
    }

    @Test
    void currentAcademyAdminCanPrepareOnTheirOwnAccount() throws Exception {
        tx.executeWithoutResult(ignored -> em.createQuery("update TeacherAcademy ta set ta.role = :role where ta.teacherId = :teacher")
                .setParameter("teacher", otherTeacherId).setParameter("role", TeacherAcademyRole.ACADEMY_ADMIN).executeUpdate());
        MockHttpSession admin = session(otherTeacherId);
        admin.setAttribute("activeRole", "ACADEMY_ADMIN");
        mvc.perform(get("/api/sms/account").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(otherUserId));
        mvc.perform(post("/api/sms/batches/preview").session(admin).contentType("application/json")
                .content(body(List.of(studentId), "GENERAL", "안내")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.recipients.length()").value(1));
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
        verify(aligo).sendMass(argThat(c -> c.teacherId().equals(otherTeacherId) && c.userId().equals(otherUserId)),
                anyList(), anyString(), eq(false));
    }

    @Test
    void concurrentConfirmationsDispatchOnlyOnceWithOsiv() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "동시 발송").path("id").asLong();
        CyclicBarrier barrier = new CyclicBarrier(2);
        when(aligo.remain(any())).thenAnswer(ignored -> {
            barrier.await(5, TimeUnit.SECONDS);
            return new AligoClient.Balance(1000, 1000);
        });
        Callable<Integer> confirm = () -> mvc.perform(post("/api/sms/batches/{id}/send", id)
                .session(session(teacherId))).andReturn().getResponse().getStatus();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(confirm);
            var second = pool.submit(confirm);
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(200);
        }
        verify(aligo, times(1)).sendMass(any(), anyList(), anyString(), anyBoolean());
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
        verify(aligo, never()).sendMass(any(), anyList(), anyString(), anyBoolean());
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
        verify(aligo).sendMass(any(), eq(List.of(new AligoClient.OutgoingMessage("01012345678", "공지"))), eq("SMS"), eq(false));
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
        verify(aligo, never()).sendMass(any(), anyList(), anyString(), anyBoolean());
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
        verify(aligo, never()).sendMass(any(), anyList(), anyString(), anyBoolean());
    }

    @Test
    void revokedTeacherMembershipCannotUseSavedSessionOrAccount() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        tx.executeWithoutResult(ignored -> em.createQuery("delete from TeacherAcademy ta where ta.teacherId = :teacher")
                .setParameter("teacher", teacherId).executeUpdate());
        mvc.perform(get("/api/sms/account").session(session(teacherId))).andExpect(status().isForbidden());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isForbidden());
        verify(aligo, never()).sendMass(any(), anyList(), anyString(), anyBoolean());
    }

    @Test
    void lowBalanceDoesNotDispatchOrChangeDraft() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        when(aligo.remain(any())).thenReturn(new AligoClient.Balance(0, 0));
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isConflict());
        assertThat(batches.findById(id).orElseThrow().getStatus()).isEqualTo("DRAFT");
        verify(aligo, never()).sendMass(any(), anyList(), anyString(), anyBoolean());
    }

    @Test
    void timeoutIsUnknownAndNeverAutomaticallyResent() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        when(aligo.sendMass(any(), anyList(), anyString(), anyBoolean())).thenThrow(new IllegalStateException("transport failure"));
        for (int n = 0; n < 2; n++) {
            mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNKNOWN"));
        }
        verify(aligo, times(1)).sendMass(any(), anyList(), anyString(), anyBoolean());
    }

    @Test
    void partialResponseStaysPartialAndRefreshShowsPerPhoneResult() throws Exception {
        Long another = tx.execute(ignored -> student(em.find(AcademyClass.class, classId), "다른 번호", "01099998888").getId());
        long id = preview(teacherId, List.of(studentId, another), "GENERAL", "안내").path("id").asLong();
        when(aligo.sendMass(any(), anyList(), anyString(), anyBoolean())).thenReturn(new AligoClient.SendResult("12345", 1, 1));
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PARTIAL"));
        when(aligo.deliveries(any(), eq("12345"))).thenReturn(List.of(
                new AligoClient.Delivery("01012345678", "발송완료"), new AligoClient.Delivery("01099998888", "가입자없음")));
        mvc.perform(post("/api/sms/batches/{id}/refresh", id).session(session(teacherId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.recipients[0].deliveryState").value("발송완료"))
                .andExpect(jsonPath("$.recipients[1].deliveryState").value("가입자없음"));
    }

    @Test
    void noEligiblePrimaryBlocksDispatchAndUnsupportedPurposeIsRejected() throws Exception {
        replacePrimary("primary", "01012345678", false);
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/sms/batches/preview").session(session(teacherId)).contentType("application/json")
                .content(body(List.of(studentId), "CONSENT", "안내"))).andExpect(status().isBadRequest());
        verify(aligo, never()).sendMass(any(), anyList(), anyString(), anyBoolean());
    }

    @Test
    void accountChangeOrDisconnectDoesNotMovePreparedCosts() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        connect(teacherId, userId + "new");
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isConflict());
        mvc.perform(delete("/api/sms/account").session(session(teacherId))).andExpect(status().isNoContent());
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isConflict());
        verify(aligo, never()).sendMass(any(), anyList(), anyString(), anyBoolean());
    }

    @Test
    void changedPhoneAndModeRequireNewPreview() throws Exception {
        long id = preview(teacherId, List.of(studentId), "GENERAL", "안내").path("id").asLong();
        properties.setTestMode(true);
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isConflict());
        properties.setTestMode(false);
        replacePrimary("primary", "01022223333", true);
        mvc.perform(post("/api/sms/batches/{id}/send", id).session(session(teacherId))).andExpect(status().isConflict());
        verify(aligo, never()).sendMass(any(), anyList(), anyString(), anyBoolean());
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

    @Test
    void studentAndAssistantCannotUsePersonalSms() throws Exception {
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
                .content(json.writeValueAsString(java.util.Map.of("userId", user, "apiKey", "secret-" + teacher, "sender", "0212345678"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.apiKey").doesNotExist());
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
