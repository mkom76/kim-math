package com.example.controller;

import com.example.config.security.TenantContext;
import com.example.entity.*;
import com.example.repository.PrintNotebookJobRepository;
import com.example.repository.TestRepository;
import com.example.service.printnotebook.PrintFiles;
import com.example.service.printnotebook.PrintNotebookFileDeletionService;
import com.example.service.printnotebook.PrintNotebookService;
import com.example.service.printnotebook.PrintTypes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** No test transaction: HTTP requests must really commit before file cleanup starts. */
@SpringBootTest(properties = {
        "app.print-notebook.enabled=true",
        "app.print-notebook.cleanup-ms=86400000",
        "app.print-notebook.file-deletion-retry-ms=86400000",
        "app.security.csrf.enabled=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StudentPrintNotebookPrivacyIntegrationTest {
    private static final String API = "/api/admin/student-privacy";
    private static final String VERSION = "a".repeat(64);
    private static final Path STORAGE = storage();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.print-notebook.storage-dir", STORAGE::toString);
        registry.add("app.homework-pdf.storage-dir", STORAGE::toString);
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private PrintNotebookService notebooks;
    @MockitoSpyBean private PrintFiles files;
    @MockitoSpyBean private PrintNotebookFileDeletionService deletions;
    @MockitoSpyBean private PrintNotebookJobRepository jobs;
    @MockitoSpyBean private TestRepository tests;
    @PersistenceContext private EntityManager em;

    private TransactionTemplate tx;
    private Fixture fixture;
    private final List<Fixture> fixtures = new ArrayList<>();
    private final List<String> artifactKeys = new ArrayList<>();
    private final List<Long> guardianAccountIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        TenantContext.clear();
        tx = new TransactionTemplate(transactionManager);
        fixture = createFixture();
    }

    @AfterEach
    void tearDown() throws IOException {
        TenantContext.clear();
        reset(files, deletions, jobs, tests);
        for (Fixture f : fixtures) {
            tx.executeWithoutResult(ignored -> {
                jdbc.update("DELETE FROM print_notebook_file_deletions WHERE academy_id = ?", f.academyId());
                jdbc.update("DELETE FROM print_notebook_jobs WHERE academy_id = ?", f.academyId());
                jdbc.update("DELETE FROM print_notebook_workers WHERE academy_id = ?", f.academyId());
                jdbc.update("DELETE FROM student_submission_details WHERE submission_id IN "
                        + "(SELECT id FROM student_submissions WHERE test_id = ?)", f.testId());
                jdbc.update("DELETE FROM student_submissions WHERE test_id = ?", f.testId());
                jdbc.update("DELETE FROM student_account_merges WHERE academy_id = ?", f.academyId());
                jdbc.update("DELETE FROM student_class_enrollments WHERE class_id = ?", f.classId());
                jdbc.update("DELETE FROM students WHERE academy_id = ?", f.academyId());
                jdbc.update("DELETE FROM test_questions WHERE test_id = ?", f.testId());
                jdbc.update("DELETE FROM tests WHERE academy_id = ?", f.academyId());
                jdbc.update("DELETE FROM academy_classes WHERE academy_id = ?", f.academyId());
                jdbc.update("DELETE FROM teacher_academies WHERE academy_id = ?", f.academyId());
                jdbc.update("DELETE FROM academies WHERE id = ?", f.academyId());
                jdbc.update("DELETE FROM teachers WHERE id = ?", f.teacherId());
            });
        }
        for (Long accountId : guardianAccountIds) {
            tx.executeWithoutResult(ignored -> {
                jdbc.update("DELETE FROM guardian_account_lifecycles WHERE account_id = ?", accountId);
                jdbc.update("DELETE FROM account_personas WHERE account_id = ?", accountId);
                jdbc.update("DELETE FROM accounts WHERE id = ?", accountId);
            });
        }
        for (String key : artifactKeys) {
            Files.deleteIfExists(STORAGE.resolve(key));
        }
    }

    @Test
    void removes_shared_batches_and_all_merged_ids_but_preserves_other_students_and_academies() throws Exception {
        long legacyId = fixture.studentId() + 100_000;
        long oldestId = fixture.studentId() + 200_000;
        merge(oldestId, legacyId);
        merge(legacyId, fixture.studentId());
        Job direct = job(fixture, false, fixture.studentId());
        Job shared = job(fixture, true, legacyId, fixture.otherStudentId());
        Job oldest = job(fixture, true, oldestId);
        Job unrelated = job(fixture, true, fixture.otherStudentId());
        Fixture foreign = createFixture();
        // The same scalar ID in another academy must not expand this purge's scope.
        Job foreignJob = job(foreign, true, fixture.studentId(), foreign.studentId());
        mvc.perform(get("/api/tests/{testId}/print-notebooks/{id}/download", fixture.testId(), shared.id())
                .session(admin(fixture))).andExpect(status().isOk());

        JsonNode preview = preview();
        assertCounts(preview.path("printNotebooks"), 3, 3, 2, 1, 1);
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(count("SELECT COUNT(*) FROM students WHERE id = ?", fixture.studentId())).isZero();
            return invocation.callRealMethod();
        }).when(deletions).cleanupBatch(anyString());

        JsonNode result = json(purge(preview).andExpect(status().isOk()));

        assertThat(result.path("printNotebooks")).isEqualTo(preview.path("printNotebooks"));
        assertThat(result.path("printNotebookDeletionBatchId").asText()).isNotBlank();
        assertCleanup(result.path("printNotebookCleanup"), "COMPLETED", 0);
        for (Job removed : List.of(direct, shared, oldest)) {
            assertThat(jobCount(removed.id())).isZero();
            if (removed.key() != null) assertThat(STORAGE.resolve(removed.key())).doesNotExist();
        }
        mvc.perform(get("/api/tests/{testId}/print-notebooks/{id}/download", fixture.testId(), shared.id())
                .session(admin(fixture))).andExpect(status().is4xxClientError());
        assertThat(count("SELECT COUNT(*) FROM students WHERE id = ?", fixture.studentId())).isZero();
        assertThat(count("SELECT COUNT(*) FROM students WHERE id = ?", fixture.otherStudentId())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM student_submission_details WHERE id = ?", fixture.otherDetailId()))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM tests WHERE id = ?", fixture.testId())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM test_questions WHERE id = ?", fixture.questionId())).isEqualTo(1);
        for (Job retained : List.of(unrelated, foreignJob)) {
            assertThat(jobCount(retained.id())).isEqualTo(1);
            assertThat(STORAGE.resolve(retained.key())).exists();
            assertThat(jdbc.queryForObject("SELECT payload FROM print_notebook_jobs WHERE id = ?",
                    String.class, retained.id())).isEqualTo(retained.payload());
        }
        assertThat(queueCount(fixture)).isZero();
    }

    @Test
    void related_notebooks_require_a_separate_acknowledgement_and_the_exact_preview_revision() throws Exception {
        Job job = job(fixture, true, fixture.studentId());
        JsonNode preview = preview();
        String revision = revision(preview);

        action("purge", request(null, null)).andExpect(status().is4xxClientError());
        action("purge", request(revision, false)).andExpect(status().is4xxClientError());
        action("purge", request(null, true)).andExpect(status().is4xxClientError());
        action("purge", request("outdated-revision", true)).andExpect(status().is4xxClientError());

        assertThat(jobCount(job.id())).isEqualTo(1);
        assertThat(STORAGE.resolve(job.key())).exists();
        assertThat(queueCount(fixture)).isZero();
        verify(files, never()).delete(anyString());
        purge(preview).andExpect(status().isOk());
    }

    @Test
    void a_new_job_or_new_artifact_invalidates_the_previous_confirmation() throws Exception {
        Job first = job(fixture, false, fixture.studentId());
        JsonNode beforeJob = preview();
        Job second = job(fixture, false, fixture.studentId());
        purge(beforeJob).andExpect(status().is4xxClientError());
        JsonNode beforeFile = preview();
        assertThat(revision(beforeFile)).isNotEqualTo(revision(beforeJob));
        String key = artifact();
        byte[] archive = Files.readAllBytes(STORAGE.resolve(key));
        tx.executeWithoutResult(ignored -> {
            PrintNotebookJob row = em.find(PrintNotebookJob.class, first.id());
            row.artifactKey = key;
            row.artifactHash = PrintFiles.hash(archive);
            row.artifactBytes = (long) archive.length;
            row.status = "NEEDS_REVIEW";
        });

        purge(beforeFile).andExpect(status().is4xxClientError());
        JsonNode current = preview();
        assertThat(revision(current)).isNotEqualTo(revision(beforeFile));
        assertCounts(current.path("printNotebooks"), 2, 2, 1, 0, 0);
        assertThat(jobCount(first.id())).isEqualTo(1);
        assertThat(jobCount(second.id())).isEqualTo(1);
        assertThat(STORAGE.resolve(key)).exists();
        assertThat(queueCount(fixture)).isZero();
        purge(current).andExpect(status().isOk());
    }

    @Test
    void existing_three_field_requests_still_work_when_no_notebook_is_affected() throws Exception {
        JsonNode preview = preview();
        assertCounts(preview.path("printNotebooks"), 0, 0, 0, 0, 0);
        JsonNode result = json(action("purge", request(null, null)).andExpect(status().isOk()));
        assertThat(result.path("printNotebookDeletionBatchId").isNull()).isTrue();
        assertCleanup(result.path("printNotebookCleanup"), "COMPLETED", 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not-json",
            "{\"schema_version\":99,\"students\":[{\"student_id\":\"STUDENT_ID\"}]}",
            "{\"schema_version\":4294967297,\"students\":[{\"student_id\":\"STUDENT_ID\"}]}",
            "{\"schema_version\":1,\"students\":[{\"student_id\":123}]}"
    })
    void an_unreadable_or_unsupported_snapshot_blocks_partial_erasure_and_preserves_the_archive(String template)
            throws Exception {
        Job job = job(fixture, true, fixture.studentId());
        String payload = template.replace("STUDENT_ID", fixture.studentId().toString());
        tx.executeWithoutResult(ignored -> jdbc.update("UPDATE print_notebook_jobs SET payload = ? WHERE id = ?",
                payload, job.id()));

        JsonNode preview = preview();

        assertThat(preview.path("eligible").asBoolean()).isFalse();
        assertThat(preview.path("blockers").isEmpty()).isFalse();
        purge(preview).andExpect(status().is4xxClientError());
        assertThat(count("SELECT COUNT(*) FROM students WHERE id = ?", fixture.studentId())).isEqualTo(1);
        assertThat(jobCount(job.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT payload FROM print_notebook_jobs WHERE id = ?", String.class, job.id()))
                .isEqualTo(payload);
        assertThat(STORAGE.resolve(job.key())).exists();
        assertThat(queueCount(fixture)).isZero();
        verify(files, never()).delete(anyString());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void a_zip_referenced_by_an_unrelated_job_in_any_academy_blocks_erasure(boolean otherAcademy) throws Exception {
        Job target = job(fixture, true, fixture.studentId());
        Fixture owner = otherAcademy ? createFixture() : fixture;
        Job unrelated = job(owner, false, owner.otherStudentId());
        tx.executeWithoutResult(ignored -> jdbc.update("UPDATE print_notebook_jobs SET artifact_key = ? WHERE id = ?",
                target.key(), unrelated.id()));

        JsonNode preview = preview();

        assertThat(preview.path("eligible").asBoolean()).isFalse();
        assertThat(preview.path("blockers").isEmpty()).isFalse();
        purge(preview).andExpect(status().is4xxClientError());
        assertThat(count("SELECT COUNT(*) FROM students WHERE id = ?", fixture.studentId())).isEqualTo(1);
        assertThat(jobCount(target.id())).isEqualTo(1);
        assertThat(jobCount(unrelated.id())).isEqualTo(1);
        assertThat(STORAGE.resolve(target.key())).exists();
        assertThat(queueCount(fixture)).isZero();
        verify(files, never()).delete(anyString());
    }

    @Test
    void a_database_rollback_preserves_the_job_the_archive_and_the_empty_deletion_queue() throws Exception {
        Job job = job(fixture, true, fixture.studentId());
        JsonNode preview = preview();
        jdbc.execute("CREATE TABLE privacy_hwpx_unknown_reference (id BIGINT PRIMARY KEY, student_id BIGINT NOT NULL, "
                + "CONSTRAINT privacy_hwpx_unknown_student_fk FOREIGN KEY(student_id) REFERENCES students(id))");
        try {
            jdbc.update("INSERT INTO privacy_hwpx_unknown_reference (id, student_id) VALUES (?, ?)", 1, fixture.studentId());
            purge(preview).andExpect(status().isConflict());

            assertThat(count("SELECT COUNT(*) FROM students WHERE id = ?", fixture.studentId())).isEqualTo(1);
            assertThat(jobCount(job.id())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT payload FROM print_notebook_jobs WHERE id = ?",
                    String.class, job.id())).isEqualTo(job.payload());
            assertThat(STORAGE.resolve(job.key())).exists();
            assertThat(queueCount(fixture)).isZero();
            verify(files, never()).delete(anyString());
            verify(deletions, never()).cleanupBatch(anyString());
        } finally {
            jdbc.execute("DROP TABLE privacy_hwpx_unknown_reference");
        }
    }

    @Test
    void file_failure_leaves_a_private_durable_queue_and_admin_can_confirm_and_retry_it() throws Exception {
        Job job = job(fixture, true, fixture.studentId());
        doThrow(new IOException("PRIVATE path /secret/학생이름.zip")).when(files).delete(job.key());

        JsonNode result = json(purge(preview()).andExpect(status().isOk()));

        assertCleanup(result.path("printNotebookCleanup"), "PENDING", 1);
        assertThat(result.path("printNotebookDeletionBatchId").asText()).isNotBlank();
        assertThat(count("SELECT COUNT(*) FROM students WHERE id = ?", fixture.studentId())).isZero();
        assertThat(jobCount(job.id())).isZero();
        assertThat(STORAGE.resolve(job.key())).exists();
        assertThat(queueCount(fixture)).isEqualTo(1);
        JsonNode pending = json(mvc.perform(get(API + "/print-notebook-files").session(admin(fixture)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store")));
        assertThat(pending.size()).isEqualTo(1);
        JsonNode entry = pending.get(0);
        assertThat(entry.path("attempts").asInt()).isPositive();
        assertThat(entry.hasNonNull("createdAt")).isTrue();
        assertThat(entry.hasNonNull("lastFailure")).isTrue();
        assertThat(pending.toString()).doesNotContain(job.key(), "PRIVATE", "/secret/", "학생이름", "artifactKey", "payload");
        long id = entry.path("id").asLong();
        retry(id, id + 1, admin(fixture)).andExpect(status().is4xxClientError());
        assertThat(STORAGE.resolve(job.key())).exists();
        assertThat(queueCount(fixture)).isEqualTo(1);

        Fixture foreign = createFixture();
        assertThat(json(mvc.perform(get(API + "/print-notebook-files").session(admin(foreign)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))).isEmpty()).isTrue();
        retry(id, id, admin(foreign)).andExpect(status().is4xxClientError());
        assertThat(queueCount(fixture)).isEqualTo(1);
        assertThat(STORAGE.resolve(job.key())).exists();

        doCallRealMethod().when(files).delete(job.key());
        JsonNode retried = json(retry(id, id, admin(fixture)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")));
        assertCleanup(retried, "COMPLETED", 0);
        assertThat(STORAGE.resolve(job.key())).doesNotExist();
        assertThat(queueCount(fixture)).isZero();
    }

    @Test
    void retry_completes_when_the_archive_is_already_absent_and_is_safe_to_repeat() throws Exception {
        Job job = job(fixture, true, fixture.studentId());
        doThrow(new IOException("Unavailable storage")).when(files).delete(job.key());
        JsonNode result = json(purge(preview()).andExpect(status().isOk()));
        assertCleanup(result.path("printNotebookCleanup"), "PENDING", 1);
        long id = pendingId();
        doCallRealMethod().when(files).delete(job.key());
        Files.delete(STORAGE.resolve(job.key()));

        assertCleanup(json(retry(id, id, admin(fixture)).andExpect(status().isOk())), "COMPLETED", 0);
        assertCleanup(json(retry(id, id, admin(fixture)).andExpect(status().isOk())), "COMPLETED", 0);
        assertThat(queueCount(fixture)).isZero();
        assertThat(STORAGE.resolve(job.key())).doesNotExist();
    }

    @Test
    void scheduled_retry_finishes_a_failed_deletion_even_when_notebook_creation_is_disabled() throws Exception {
        Job job = job(fixture, true, fixture.studentId());
        doThrow(new IOException("Unavailable storage")).when(files).delete(job.key());
        assertCleanup(json(purge(preview()).andExpect(status().isOk())).path("printNotebookCleanup"), "PENDING", 1);
        PrintNotebookService target = AopTestUtils.getUltimateTargetObject(notebooks);
        Object enabled = ReflectionTestUtils.getField(target, "enabled");
        ReflectionTestUtils.setField(target, "enabled", false);
        try {
            mvc.perform(get("/api/tests/{testId}/print-notebooks", fixture.testId()).session(admin(fixture)))
                    .andExpect(status().isServiceUnavailable());
            // The recurring task has no browser identity and must preserve failures for a later run.
            TenantContext.clear();
            deletions.retryScheduled();
            assertThat(queueCount(fixture)).isEqualTo(1);
            assertThat(STORAGE.resolve(job.key())).exists();
            assertThat(jdbc.queryForObject("SELECT attempts FROM print_notebook_file_deletions WHERE id = ?",
                    Integer.class, pendingId())).isEqualTo(2);
            doCallRealMethod().when(files).delete(job.key());

            deletions.retryScheduled();

            assertThat(queueCount(fixture)).isZero();
            assertThat(STORAGE.resolve(job.key())).doesNotExist();
            assertThat(jobCount(job.id())).isZero();
        } finally {
            ReflectionTestUtils.setField(target, "enabled", enabled);
        }
    }

    @Test
    void an_unexpected_cleanup_failure_does_not_undo_database_erasure_or_claim_file_completion() throws Exception {
        Job job = job(fixture, true, fixture.studentId());
        doThrow(new IllegalStateException("PRIVATE cleanup failure")).when(deletions).cleanupBatch(anyString());

        JsonNode result = json(purge(preview()).andExpect(status().isOk()));

        assertThat(result.path("printNotebookCleanup").path("status").asText()).isEqualTo("UNKNOWN");
        assertThat(result.path("printNotebookCleanup").path("pendingFiles").isNull()).isTrue();
        assertThat(result.toString()).doesNotContain("PRIVATE");
        assertThat(count("SELECT COUNT(*) FROM students WHERE id = ?", fixture.studentId())).isZero();
        assertThat(jobCount(job.id())).isZero();
        assertThat(queueCount(fixture)).isEqualTo(1);
        assertThat(STORAGE.resolve(job.key())).exists();
    }

    @Test
    void ordinary_teachers_and_guardians_cannot_preview_purge_list_or_retry_notebook_erasure() throws Exception {
        Job job = job(fixture, true, fixture.studentId());
        MockHttpSession guardian = guardian();
        tx.executeWithoutResult(ignored -> jdbc.update("UPDATE teacher_academies SET role = 'TEACHER' "
                + "WHERE teacher_id = ? AND academy_id = ?", fixture.teacherId(), fixture.academyId()));
        MockHttpSession teacher = session(fixture, TeacherAcademyRole.TEACHER);

        for (MockHttpSession denied : List.of(teacher, guardian)) {
            mvc.perform(post(API + "/{id}/preview", fixture.studentId()).with(csrf()).session(denied)
                    .contentType("application/json").content(request(null, null))).andExpect(status().isForbidden());
            mvc.perform(post(API + "/{id}/purge", fixture.studentId()).with(csrf()).session(denied)
                    .contentType("application/json").content(request("any", true))).andExpect(status().isForbidden());
            mvc.perform(get(API + "/print-notebook-files").session(denied)).andExpect(status().isForbidden());
            retry(1, 1, denied).andExpect(status().isForbidden());
        }
        assertThat(jobCount(job.id())).isEqualTo(1);
        assertThat(STORAGE.resolve(job.key())).exists();
        assertThat(queueCount(fixture)).isZero();
    }

    @Test
    void erasure_revokes_an_existing_worker_lease_and_prevents_late_upload_or_download() throws Exception {
        Job job = job(fixture, false, fixture.studentId());
        TenantContext.set(fixture.teacherId(), fixture.academyId(), TeacherAcademyRole.ACADEMY_ADMIN);
        PrintTypes.Registration worker;
        try {
            worker = notebooks.register(fixture.testId(), "파기 검증 PC");
        } finally {
            TenantContext.clear();
        }
        notebooks.advertise(worker.token(), List.of(new PrintTypes.Material("sample", VERSION,
                fixture.testId(), "자료", java.util.Set.of(1))));
        JsonNode claim = json(mvc.perform(post("/api/print-worker/claim")
                .header("Authorization", "Bearer " + worker.token())).andExpect(status().isOk()));
        assertThat(claim.path("id").asText()).isEqualTo(job.id());
        String lease = claim.path("leaseToken").asText();
        assertThat(lease).isNotBlank();
        purge(preview()).andExpect(status().isOk());
        byte[] data = archive();

        mvc.perform(post("/api/print-worker/{id}/heartbeat", job.id())
                .header("Authorization", "Bearer " + worker.token()).header("X-Lease-Token", lease))
                .andExpect(status().is4xxClientError());
        mvc.perform(put("/api/print-worker/{id}/artifact", job.id())
                .header("Authorization", "Bearer " + worker.token()).header("X-Lease-Token", lease)
                .header("X-Content-SHA256", PrintFiles.hash(data)).contentType("application/zip").content(data))
                .andExpect(status().is4xxClientError());
        mvc.perform(get("/api/tests/{testId}/print-notebooks/{id}/download", fixture.testId(), job.id())
                .session(admin(fixture))).andExpect(status().is4xxClientError());
        assertThat(jobCount(job.id())).isZero();
        assertThat(queueCount(fixture)).isZero();
        try (var entries = Files.list(STORAGE)) {
            assertThat(entries.toList()).isEmpty();
        }
    }

    @Test
    void a_concurrent_creation_cannot_restore_a_student_snapshot_after_erasure_commits() throws Exception {
        job(fixture, true, fixture.studentId());
        TenantContext.set(fixture.teacherId(), fixture.academyId(), TeacherAcademyRole.ACADEMY_ADMIN);
        PrintTypes.Registration worker;
        try {
            worker = notebooks.register(fixture.testId(), "동시 생성 검증 PC");
        } finally {
            TenantContext.clear();
        }
        notebooks.advertise(worker.token(), List.of(new PrintTypes.Material("sample", VERSION,
                fixture.testId(), "자료", java.util.Set.of(1))));
        String purgeBody = request(revision(preview()), true);
        String createBody = mapper.writeValueAsString(new PrintTypes.CreateRequest(UUID.randomUUID().toString(),
                List.of(new PrintTypes.StudentChoice(fixture.studentId(), "sample", VERSION))));
        CountDownLatch purgeLocked = new CountDownLatch(1);
        CountDownLatch finishPurge = new CountDownLatch(1);
        CountDownLatch createStarted = new CountDownLatch(1);
        PrintNotebookFileDeletionService deletionTarget = AopTestUtils.getUltimateTargetObject(deletions);
        doAnswer(invocation -> {
            purgeLocked.countDown();
            assertThat(finishPurge.await(10, TimeUnit.SECONDS)).isTrue();
            return invocation.callRealMethod();
        }).when(deletionTarget).enqueue(eq(fixture.academyId()), anyString(), anyList());

        try (var executor = Executors.newFixedThreadPool(2)) {
            var purge = executor.submit(() -> action("purge", purgeBody).andReturn().getResponse().getStatus());
            try {
                assertThat(purgeLocked.await(10, TimeUnit.SECONDS)).isTrue();
                var creation = executor.submit(() -> {
                    createStarted.countDown();
                    return mvc.perform(post("/api/tests/{id}/print-notebooks", fixture.testId())
                            .with(csrf()).session(admin(fixture)).contentType("application/json").content(createBody))
                            .andReturn().getResponse().getStatus();
                });
                assertThat(createStarted.await(5, TimeUnit.SECONDS)).isTrue();
                assertThrows(TimeoutException.class, () -> creation.get(300, TimeUnit.MILLISECONDS));
                finishPurge.countDown();

                assertThat(purge.get(10, TimeUnit.SECONDS)).isEqualTo(200);
                assertThat(creation.get(10, TimeUnit.SECONDS)).isBetween(400, 499);
                assertThat(count("SELECT COUNT(*) FROM students WHERE id = ?", fixture.studentId())).isZero();
                assertThat(count("SELECT COUNT(*) FROM print_notebook_jobs WHERE academy_id = ?", fixture.academyId()))
                        .isZero();
                assertThat(queueCount(fixture)).isZero();
            } finally {
                finishPurge.countDown();
            }
        }
    }

    @Test
    void expiration_waits_for_upload_commit_and_deletes_the_latest_archive_not_a_cached_job_snapshot() throws Exception {
        Job job = job(fixture, false, fixture.studentId());
        String key = artifact();
        byte[] archive = Files.readAllBytes(STORAGE.resolve(key));
        tx.executeWithoutResult(ignored -> jdbc.update("UPDATE print_notebook_jobs SET expires_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(60)), job.id()));
        CountDownLatch uploadLocked = new CountDownLatch(1);
        CountDownLatch expiryCandidateRead = new CountDownLatch(1);
        CountDownLatch commitUpload = new CountDownLatch(1);
        // Reaching the locking read proves that the non-locking candidate query already completed.
        var repositoryDelegate = mockingDetails(jobs).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            expiryCandidateRead.countDown();
            // Spring Data methods are abstract; retain the spy's real repository proxy delegate.
            return repositoryDelegate.answer(invocation);
        }).when(jobs).locked(job.id());

        try (var executor = Executors.newFixedThreadPool(2)) {
            var upload = executor.submit(() -> tx.execute(ignored -> {
                jdbc.queryForObject("SELECT id FROM print_notebook_jobs WHERE id = ? FOR UPDATE", String.class, job.id());
                uploadLocked.countDown();
                try {
                    assertThat(commitUpload.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                jdbc.update("UPDATE print_notebook_jobs SET artifact_key = ?, artifact_hash = ?, "
                                + "artifact_bytes = ?, status = 'NEEDS_REVIEW' WHERE id = ?",
                        key, PrintFiles.hash(archive), archive.length, job.id());
                return null;
            }));
            try {
                assertThat(uploadLocked.await(5, TimeUnit.SECONDS)).isTrue();
                var expiry = executor.submit(() -> {
                    TenantContext.clear();
                    notebooks.expire();
                    return null;
                });
                assertThat(expiryCandidateRead.await(5, TimeUnit.SECONDS)).isTrue();
                assertThrows(TimeoutException.class, () -> expiry.get(300, TimeUnit.MILLISECONDS));
                assertThat(STORAGE.resolve(key)).exists();
                commitUpload.countDown();

                upload.get(10, TimeUnit.SECONDS);
                expiry.get(10, TimeUnit.SECONDS);

                assertThat(STORAGE.resolve(key)).doesNotExist();
                assertThat(jdbc.queryForObject("SELECT artifact_key FROM print_notebook_jobs WHERE id = ?",
                        String.class, job.id())).isNull();
                assertThat(jdbc.queryForObject("SELECT status FROM print_notebook_jobs WHERE id = ?",
                        String.class, job.id())).isEqualTo("EXPIRED");
                JsonNode payload = mapper.readTree(jdbc.queryForObject("SELECT payload FROM print_notebook_jobs WHERE id = ?",
                        String.class, job.id()));
                assertThat(payload.path("students").isArray()).isTrue();
                assertThat(payload.path("students").isEmpty()).isTrue();
            } finally {
                commitUpload.countDown();
            }
        }
    }

    @Test
    void creation_waits_for_the_test_before_taking_student_locks_so_omr_writes_keep_the_same_order() throws Exception {
        worker();
        String createBody = mapper.writeValueAsString(new PrintTypes.CreateRequest(UUID.randomUUID().toString(),
                List.of(new PrintTypes.StudentChoice(fixture.studentId(), "sample", VERSION))));
        CountDownLatch testLocked = new CountDownLatch(1);
        CountDownLatch creatorAtTestLock = new CountDownLatch(1);
        CountDownLatch releaseTest = new CountDownLatch(1);
        var testRepositoryDelegate = mockingDetails(tests).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            creatorAtTestLock.countDown();
            return testRepositoryDelegate.answer(invocation);
        }).when(tests).findByIdForQuestionWrite(fixture.testId());

        try (var executor = Executors.newFixedThreadPool(3)) {
            var existingTestWrite = executor.submit(() -> tx.execute(ignored -> {
                jdbc.queryForObject("SELECT id FROM tests WHERE id = ? FOR UPDATE", Long.class, fixture.testId());
                testLocked.countDown();
                try {
                    assertThat(releaseTest.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                return null;
            }));
            try {
                assertThat(testLocked.await(5, TimeUnit.SECONDS)).isTrue();
                var creation = executor.submit(() -> mvc.perform(post("/api/tests/{id}/print-notebooks", fixture.testId())
                        .with(csrf()).session(admin(fixture)).contentType("application/json").content(createBody))
                        .andReturn());
                assertThat(creatorAtTestLock.await(5, TimeUnit.SECONDS)).isTrue();
                assertThrows(TimeoutException.class, () -> creation.get(300, TimeUnit.MILLISECONDS));

                // A student-first creator would retain this lock while waiting for the test and block the probe.
                var studentProbe = executor.submit(() -> tx.execute(ignored -> jdbc.queryForObject(
                        "SELECT id FROM students WHERE id = ? FOR UPDATE", Long.class, fixture.studentId())));
                assertThat(studentProbe.get(1, TimeUnit.SECONDS)).isEqualTo(fixture.studentId());
                assertThat(creation.isDone()).isFalse();
                releaseTest.countDown();
                existingTestWrite.get(10, TimeUnit.SECONDS);
                var response = creation.get(10, TimeUnit.SECONDS).getResponse();

                assertThat(response.getStatus()).isEqualTo(200);
                JsonNode result = mapper.readTree(response.getContentAsString());
                assertThat(result.path("status").asText()).isEqualTo("QUEUED");
                JsonNode payload = mapper.readTree(jdbc.queryForObject("SELECT payload FROM print_notebook_jobs WHERE id = ?",
                        String.class, result.path("id").asText()));
                assertThat(payload.path("students").size()).isEqualTo(1);
                assertThat(payload.path("students").get(0).path("student_id").asText())
                        .isEqualTo(fixture.studentId().toString());
                assertThat(payload.path("students").get(0).path("questions").get(0).path("score").asDouble())
                        .isEqualTo(2d);
            } finally {
                releaseTest.countDown();
            }
        }
    }

    private PrintTypes.Registration worker() {
        TenantContext.set(fixture.teacherId(), fixture.academyId(), TeacherAcademyRole.ACADEMY_ADMIN);
        PrintTypes.Registration worker;
        try {
            worker = notebooks.register(fixture.testId(), "잠금순서 검증 PC");
        } finally {
            TenantContext.clear();
        }
        notebooks.advertise(worker.token(), List.of(new PrintTypes.Material("sample", VERSION,
                fixture.testId(), "자료", java.util.Set.of(1))));
        return worker;
    }

    private Fixture createFixture() {
        Fixture created = tx.execute(ignored -> {
            Academy academy = Academy.builder().name("HWPX 개인정보 학원").build();
            em.persist(academy);
            Teacher teacher = Teacher.builder().name("개인정보 관리자")
                    .username("hwpx-privacy-" + UUID.randomUUID()).pin("123456").build();
            em.persist(teacher);
            em.persist(TeacherAcademy.builder().teacherId(teacher.getId()).academyId(academy.getId())
                    .role(TeacherAcademyRole.ACADEMY_ADMIN).build());
            AcademyClass clazz = AcademyClass.builder().name("파기 검증 반").academy(academy)
                    .ownerTeacherId(teacher.getId()).build();
            em.persist(clazz);
            Student target = student(academy, clazz, "파기할 학생");
            Student other = student(academy, clazz, "보존할 학생");
            com.example.entity.Test test = com.example.entity.Test.builder().title("공유 시험")
                    .academy(academy).academyClass(clazz).build();
            em.persist(test);
            TestQuestion question = TestQuestion.builder().test(test).number(1).points(4d)
                    .questionType(QuestionType.ESSAY).build();
            em.persist(question);
            detail(target, test, question);
            StudentSubmissionDetail otherDetail = detail(other, test, question);
            em.flush();
            return new Fixture(academy.getId(), clazz.getId(), teacher.getId(), test.getId(),
                    target.getId(), other.getId(), question.getId(), otherDetail.getId());
        });
        fixtures.add(created);
        return created;
    }

    private Student student(Academy academy, AcademyClass clazz, String name) {
        Student student = Student.builder().name(name).grade("고1").school("가상고")
                .academy(academy).academyClass(clazz).status(StudentStatus.ACTIVE).build();
        em.persist(student);
        em.persist(StudentClassEnrollment.builder().student(student).academyClass(clazz)
                .status(StudentClassEnrollmentStatus.ACTIVE).startedAt(LocalDateTime.now()).build());
        return student;
    }

    private StudentSubmissionDetail detail(Student student, com.example.entity.Test test, TestQuestion question) {
        StudentSubmission submission = StudentSubmission.builder().student(student).test(test)
                .submittedAt(LocalDateTime.now()).build();
        em.persist(submission);
        StudentSubmissionDetail detail = StudentSubmissionDetail.builder().submission(submission)
                .question(question).earnedPoints(2d).build();
        em.persist(detail);
        return detail;
    }

    private Job job(Fixture f, boolean withFile, Long... studentIds) throws Exception {
        List<PrintTypes.Student> copies = new ArrayList<>();
        for (Long id : studentIds) {
            copies.add(new PrintTypes.Student(id.toString(), "스냅샷 학생 " + id, "ACTIVE",
                    List.of(new PrintTypes.Question(1, "WRONG", 2d, 4d)), "sample", VERSION));
        }
        String payload = mapper.writeValueAsString(new PrintTypes.Snapshot(1, f.testId(), copies));
        String key = withFile ? artifact() : null;
        byte[] archive = key == null ? null : Files.readAllBytes(STORAGE.resolve(key));
        String id = UUID.randomUUID().toString();
        tx.executeWithoutResult(ignored -> {
            PrintNotebookJob job = new PrintNotebookJob();
            job.id = id;
            job.academyId = f.academyId();
            job.classId = f.classId();
            job.testId = f.testId();
            job.requestedBy = f.teacherId();
            job.requestKey = UUID.randomUUID().toString();
            job.status = withFile ? "NEEDS_REVIEW" : "QUEUED";
            job.payload = payload;
            job.payloadHash = PrintFiles.hash(payload.getBytes(StandardCharsets.UTF_8));
            job.createdAt = Instant.now();
            job.expiresAt = Instant.now().plusSeconds(3600);
            job.artifactKey = key;
            if (key != null) {
                job.artifactHash = PrintFiles.hash(archive);
                job.artifactBytes = (long) archive.length;
            }
            em.persist(job);
        });
        return new Job(id, key, payload);
    }

    private void merge(long source, long target) {
        tx.executeWithoutResult(ignored -> em.persist(StudentAccountMerge.builder().academyId(fixture.academyId())
                .sourceStudentId(source).targetStudentId(target).mergedByTeacherId(fixture.teacherId())
                .mergedAt(LocalDateTime.now()).build()));
    }

    private String artifact() throws IOException {
        String key = files.write(archive());
        artifactKeys.add(key);
        return key;
    }

    private JsonNode preview() throws Exception {
        return json(action("preview", request(null, null)).andExpect(status().isOk()));
    }

    private ResultActions purge(JsonNode preview) throws Exception {
        return action("purge", request(revision(preview), true));
    }

    private String request(String revision, Boolean acknowledged) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("reason", "USER_REQUEST");
        body.put("identityVerified", true);
        body.put("confirmationStudentId", fixture.studentId());
        if (revision != null) body.put("printNotebookRevision", revision);
        if (acknowledged != null) body.put("printNotebookAcknowledged", acknowledged);
        return mapper.writeValueAsString(body);
    }

    private ResultActions action(String action, String body) throws Exception {
        return mvc.perform(post(API + "/{id}/{action}", fixture.studentId(), action).with(csrf())
                .session(admin(fixture)).contentType("application/json").content(body));
    }

    private ResultActions retry(long id, long confirmationId, MockHttpSession session) throws Exception {
        return mvc.perform(post(API + "/print-notebook-files/{id}/retry", id).with(csrf()).session(session)
                .contentType("application/json").content(mapper.writeValueAsString(Map.of("confirmationJobId", confirmationId))));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private MockHttpSession guardian() {
        return tx.execute(ignored -> {
            Account account = Account.builder().build();
            em.persist(account);
            em.persist(AccountPersonaGrant.builder().account(account).persona(AccountPersona.GUARDIAN).build());
            GuardianAccountLifecycle lifecycle = GuardianAccountLifecycle.builder().accountId(account.getId()).build();
            em.persist(lifecycle);
            em.flush();
            guardianAccountIds.add(account.getId());
            MockHttpSession session = new MockHttpSession();
            session.setAttribute("userId", account.getId());
            session.setAttribute("userRole", "GUARDIAN");
            session.setAttribute("guardianLifecycleId", lifecycle.getId());
            return session;
        });
    }

    private MockHttpSession admin(Fixture f) {
        return session(f, TeacherAcademyRole.ACADEMY_ADMIN);
    }

    private MockHttpSession session(Fixture f, TeacherAcademyRole role) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", f.teacherId());
        session.setAttribute("userRole", "TEACHER");
        session.setAttribute("activeAcademyId", f.academyId());
        session.setAttribute("activeRole", role.name());
        return session;
    }

    private long jobCount(String id) {
        return count("SELECT COUNT(*) FROM print_notebook_jobs WHERE id = ?", id);
    }

    private long queueCount(Fixture f) {
        return count("SELECT COUNT(*) FROM print_notebook_file_deletions WHERE academy_id = ?", f.academyId());
    }

    private long pendingId() {
        return jdbc.queryForObject("SELECT id FROM print_notebook_file_deletions WHERE academy_id = ?",
                Long.class, fixture.academyId());
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private static String revision(JsonNode preview) {
        String revision = preview.path("printNotebooks").path("revision").asText();
        assertThat(revision).isNotBlank();
        return revision;
    }

    private static void assertCounts(JsonNode value, int jobs, int copies, int fileCount, int shared, int others) {
        assertThat(value.path("revision").asText()).isNotBlank();
        for (String field : List.of("jobs", "studentCopies", "files", "sharedJobs", "otherStudentCopies")) {
            assertThat(value.path(field).isIntegralNumber()).as(field).isTrue();
        }
        assertThat(value.path("jobs").asInt()).isEqualTo(jobs);
        assertThat(value.path("studentCopies").asInt()).isEqualTo(copies);
        assertThat(value.path("files").asInt()).isEqualTo(fileCount);
        assertThat(value.path("sharedJobs").asInt()).isEqualTo(shared);
        assertThat(value.path("otherStudentCopies").asInt()).isEqualTo(others);
    }

    private static void assertCleanup(JsonNode cleanup, String status, int pending) {
        assertThat(cleanup.path("status").asText()).isEqualTo(status);
        assertThat(cleanup.path("pendingFiles").asInt(-1)).isEqualTo(pending);
    }

    private static Path storage() {
        try {
            return Files.createTempDirectory("student-hwpx-erasure-test-");
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private static byte[] archive() throws IOException {
        ByteArrayOutputStream inner = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(inner)) {
            for (String name : List.of("mimetype", "Contents/header.xml", "Contents/section0.xml")) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write("test".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        ByteArrayOutputStream outer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(outer)) {
            zip.putNextEntry(new ZipEntry("sample.hwpx"));
            zip.write(inner.toByteArray());
            zip.closeEntry();
        }
        return outer.toByteArray();
    }

    private record Fixture(Long academyId, Long classId, Long teacherId, Long testId, Long studentId,
                           Long otherStudentId, Long questionId, Long otherDetailId) {}
    private record Job(String id, String key, String payload) {}
}
