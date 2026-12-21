package com.example.controller;

import com.example.entity.*;
import com.example.repository.StudentRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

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
class StudentPrivacyControllerTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private StudentRepository students;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @PersistenceContext private EntityManager em;

    private Academy academy;
    private AcademyClass clazz;
    private Teacher admin;
    private Student student;

    @BeforeEach
    void setUp() {
        academy = Academy.builder().name("파기 테스트 학원").build();
        em.persist(academy);
        admin = teacher("privacy-admin", null);
        em.persist(TeacherAcademy.builder().teacherId(admin.getId()).academyId(academy.getId())
                .role(TeacherAcademyRole.ACADEMY_ADMIN).build());
        clazz = AcademyClass.builder().name("개인정보 반").academy(academy).ownerTeacherId(admin.getId()).build();
        em.persist(clazz);
        student = student("파기 학생", null, null);
        enrollment(student, StudentClassEnrollmentStatus.ACTIVE);
        em.flush();
        em.clear();
    }

    @org.junit.jupiter.api.Test
    void verified_user_request_deletes_every_student_owned_table_and_only_the_students_login_account() throws Exception {
        Account account = account();
        connect(account);
        persona(account, AccountPersona.STUDENT);
        accountConsent(account, AccountPersona.STUDENT);
        OAuthIdentity identity = identity(account, "123456789");
        SharedRecords shared = learningRecords(student);
        SmsHistoryFixture.record(em, admin.getId(), academy.getId(), student);
        Account guardian = account();
        persona(guardian, AccountPersona.GUARDIAN);
        AccountConsent guardianConsent = accountConsent(guardian, AccountPersona.GUARDIAN);
        OAuthIdentity guardianIdentity = identity(guardian, "keep-guardian");
        GuardianAccountLifecycle guardianLifecycle = GuardianAccountLifecycle.builder().accountId(guardian.getId())
                .lastUsedAt(LocalDateTime.of(2025, 1, 1, 0, 0)).build();
        em.persist(guardianLifecycle);
        link(student, guardian);
        invitation(student);
        em.find(Student.class, student.getId()).addInitialGuardian("보호자", "010-0000-8888");
        em.persist(new GuardianContactChange(student.getId(), admin.getId(), "대표 번호", LocalDateTime.now()));
        em.persist(StudentConsent.builder().studentId(student.getId()).accountId(account.getId())
                .consentVersion("student-v2").consentedAt(LocalDateTime.now()).signerIp("127.0.0.1").build());
        em.persist(DeviceToken.builder().studentId(student.getId()).token("purge-device").platform("android").build());
        em.persist(StudentNotification.builder().studentId(student.getId()).type("LESSON")
                .title("제목").body("학생 개인 알림").build());
        em.persist(StudentUiFeedback.builder().studentId(student.getId()).academyId(academy.getId())
                .sentiment("GOOD").pagePath("/").uiVersion("v1").message("개인 의견").build());
        rememberToken(student.getId(), "purge-student-token");
        merge(student.getId() + 100_000, student.getId());
        em.flush();
        em.clear();

        String body = request("USER_REQUEST", true, student.getId());
        JsonNode preview = mapper.readTree(action(student, "preview", body)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(true))
                .andExpect(jsonPath("$.accountWillBeDeleted").value(true))
                .andExpect(jsonPath("$.kakaoUnlinkRequired").value(true))
                .andReturn().getResponse().getContentAsString());
        for (JsonNode impact : preview.path("impacts")) {
            assertThat(impact.path("count").asLong()).as(impact.path("key").asText()).isEqualTo(1);
        }
        JsonNode result = mapper.readTree(action(student, "purge", body)
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountDeleted").value(true))
                .andExpect(jsonPath("$.kakaoUnlinkRequests").value(1))
                .andReturn().getResponse().getContentAsString());
        assertThat(result.path("impacts")).isEqualTo(preview.path("impacts"));
        assertThat(students.findById(student.getId())).isEmpty();
        assertThat(em.find(Account.class, account.getId())).isNull();
        assertThat(em.find(OAuthIdentity.class, identity.getId())).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM kakao_unlink_jobs WHERE academy_id = ? "
                + "AND provider_subject = ?", Long.class, academy.getId(), "123456789")).isEqualTo(1);
        assertThat(em.find(Account.class, guardian.getId())).isNotNull();
        assertThat(em.find(AccountConsent.class, guardianConsent.getId())).isNotNull();
        assertThat(em.find(OAuthIdentity.class, guardianIdentity.getId())).isNotNull();
        GuardianAccountLifecycle retainedLifecycle = em.find(GuardianAccountLifecycle.class, guardianLifecycle.getId());
        assertThat(retainedLifecycle.getLastUnlinkedAt()).isAfter(LocalDateTime.now().minusMinutes(1));
        assertThat(retainedLifecycle.getLastUsedAt()).isEqualTo(LocalDateTime.of(2025, 1, 1, 0, 0));
        assertThat(em.find(Lesson.class, shared.lessonId())).isNotNull();
        assertThat(em.find(Homework.class, shared.homeworkId())).isNotNull();
        assertThat(em.find(com.example.entity.Test.class, shared.testId())).isNotNull();
        assertThat(em.find(TestQuestion.class, shared.questionId())).isNotNull();
        assertThat(em.find(Clinic.class, shared.clinicId())).isNotNull();
        assertThat(em.find(LessonVideo.class, shared.videoId())).isNotNull();
        for (String table : List.of("student_submissions", "student_homeworks", "student_lessons",
                "student_video_progress", "clinic_registrations", "clinic_homework_progress", "student_consents",
                "device_tokens", "student_notifications", "student_ui_feedback", "student_guardian_links",
                "sms_recipients", "guardian_invitations", "student_guardian_contacts", "guardian_contact_changes", "student_class_enrollments")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE student_id = ?",
                    Long.class, student.getId())).as(table).isZero();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_submission_details WHERE submission_id = ?",
                Long.class, shared.submissionId())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM remember_me_tokens WHERE user_role = 'STUDENT' AND user_id = ?",
                Long.class, student.getId())).isZero();
    }

    @org.junit.jupiter.api.Test
    void student_homework_class_history_is_previewed_and_deleted_without_touching_other_students() throws Exception {
        Student other = student("보존할 학생", null, null);
        AcademyClass secondClass = AcademyClass.builder().name("과거 숙제 반").academy(academy)
                .ownerTeacherId(admin.getId()).build();
        em.persist(secondClass);
        Homework homework = Homework.builder().title("공유할 숙제").questionCount(10)
                .academy(academy).academyClass(clazz).build();
        em.persist(homework);
        StudentHomework targetRecord = StudentHomework.builder()
                .student(em.getReference(Student.class, student.getId())).homework(homework).build();
        targetRecord.recordClass(clazz);
        targetRecord.recordClass(secondClass);
        em.persist(targetRecord);
        StudentHomework otherRecord = StudentHomework.builder().student(other).homework(homework).build();
        em.persist(otherRecord);
        em.flush();
        em.clear();

        action(student, "preview", request("USER_REQUEST", false, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.impacts[?(@.key == 'studentHomeworkClasses')].count").value(2));
        action(student, "purge", request("USER_REQUEST", true, student.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.impacts[?(@.key == 'studentHomeworkClasses')].count").value(2));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_homework_classes WHERE student_homework_id = ?",
                Long.class, targetRecord.getId())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_homework_classes WHERE student_homework_id = ?",
                Long.class, otherRecord.getId())).isEqualTo(1);
        assertThat(em.find(StudentHomework.class, otherRecord.getId())).isNotNull();
        assertThat(em.find(Student.class, other.getId())).isNotNull();
        assertThat(em.find(Homework.class, homework.getId())).isNotNull();
        assertThat(em.find(AcademyClass.class, secondClass.getId())).isNotNull();
    }

    @org.junit.jupiter.api.Test
    void student_who_is_also_guardian_keeps_other_student_link_and_guardian_identity() throws Exception {
        Account account = account();
        connect(account);
        persona(account, AccountPersona.STUDENT);
        AccountPersonaGrant guardianPersona = persona(account, AccountPersona.GUARDIAN);
        AccountConsent guardianConsent = accountConsent(account, AccountPersona.GUARDIAN);
        AccountConsent studentConsent = accountConsent(account, AccountPersona.STUDENT);
        OAuthIdentity identity = identity(account, "student-also-guardian");
        Student other = student("다른 학생", null, null);
        StudentGuardianLink ownGuardianLink = link(other, account);
        em.flush();
        em.clear();

        action(student, "preview", request("USER_REQUEST", false, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(true))
                .andExpect(jsonPath("$.accountWillBeDeleted").value(false))
                .andExpect(jsonPath("$.accountRetentionReason").isString());
        action(student, "purge", request("USER_REQUEST", true, student.getId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountDeleted").value(false))
                .andExpect(jsonPath("$.kakaoUnlinkRequests").value(0));
        assertThat(em.find(Account.class, account.getId())).isNotNull();
        assertThat(em.find(AccountPersonaGrant.class, guardianPersona.getId())).isNotNull();
        assertThat(em.find(AccountConsent.class, guardianConsent.getId())).isNotNull();
        assertThat(em.find(AccountConsent.class, studentConsent.getId())).isNull();
        assertThat(em.find(StudentGuardianLink.class, ownGuardianLink.getId())).isNotNull();
        assertThat(em.find(Student.class, other.getId())).isNotNull();
        assertThat(em.find(OAuthIdentity.class, identity.getId())).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account_personas WHERE account_id = ? AND persona = 'STUDENT'",
                Long.class, account.getId())).isZero();
    }

    @org.junit.jupiter.api.Test
    void teacher_profile_reference_preserves_common_account_even_when_persona_grant_is_missing() throws Exception {
        Account account = account();
        connect(account);
        Teacher teacher = teacher("student-also-teacher", account);
        OAuthIdentity identity = identity(account, "student-also-teacher");
        em.flush();
        em.clear();
        action(student, "purge", request("USER_REQUEST", true, student.getId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountDeleted").value(false));
        assertThat(em.find(Account.class, account.getId())).isNotNull();
        assertThat(em.find(Teacher.class, teacher.getId())).isNotNull();
        assertThat(em.find(OAuthIdentity.class, identity.getId())).isNotNull();
    }

    @org.junit.jupiter.api.Test
    void another_students_consent_keeps_account_and_that_evidence() throws Exception {
        Account account = account();
        connect(account);
        Student other = student("타 학생", null, null);
        StudentConsent otherConsent = StudentConsent.builder().studentId(other.getId()).accountId(account.getId())
                .consentVersion("v1").consentedAt(LocalDateTime.now()).build();
        em.persist(otherConsent);
        em.flush();
        em.clear();
        action(student, "purge", request("USER_REQUEST", true, student.getId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountDeleted").value(false));
        assertThat(em.find(Account.class, account.getId())).isNotNull();
        assertThat(em.find(StudentConsent.class, otherConsent.getId())).isNotNull();
    }

    @org.junit.jupiter.api.Test
    void merged_legacy_ids_and_chained_audit_rows_and_legacy_tokens_are_purged() throws Exception {
        long oldId = student.getId() + 100_000;
        long oldestId = student.getId() + 200_000;
        merge(oldestId, oldId);
        merge(oldId, student.getId());
        rememberToken(oldestId, "oldest-token");
        rememberToken(oldId, "old-token");
        em.persist(StudentConsent.builder().studentId(oldId).consentVersion("legacy-v1")
                .signerIp("127.0.0.1").consentedAt(LocalDateTime.now()).build());
        em.flush();
        em.clear();
        action(student, "preview", request("USER_REQUEST", false, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.impacts[?(@.key == 'mergeHistory')].count").value(2))
                .andExpect(jsonPath("$.impacts[?(@.key == 'rememberMeTokens')].count").value(2));
        action(student, "purge", request("USER_REQUEST", true, student.getId())).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_account_merges WHERE target_student_id IN (?, ?)",
                Long.class, student.getId(), oldId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM remember_me_tokens WHERE user_id IN (?, ?)",
                Long.class, oldId, oldestId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_consents WHERE student_id = ?",
                Long.class, oldId)).isZero();
    }

    @org.junit.jupiter.api.Test
    void expired_list_is_academy_scoped_and_excludes_missing_date_future_date_and_ongoing_enrollments() throws Exception {
        withdraw(student, LocalDateTime.now().minusYears(4));
        completeEnrollment(student);
        Student future = student("미도래", null, LocalDateTime.now().minusYears(2));
        Student missing = student("퇴원일 없음", null, null);
        Student active = student("수강중", null, LocalDateTime.now().minusYears(4));
        enrollment(active, StudentClassEnrollmentStatus.ACTIVE);
        Student scheduled = student("수강예정", null, LocalDateTime.now().minusYears(4));
        enrollment(scheduled, StudentClassEnrollmentStatus.SCHEDULED);
        Academy anotherAcademy = Academy.builder().name("다른 학원").build();
        em.persist(anotherAcademy);
        Student outsider = Student.builder().name("타 학원 만료").grade("고1").school("고등학교")
                .academy(anotherAcademy).academyClass(clazz).withdrawnAt(LocalDateTime.now().minusYears(4)).build();
        em.persist(outsider);
        em.flush();
        em.clear();

        mockMvc.perform(get("/api/admin/student-privacy/expired").session(session(TeacherAcademyRole.ACADEMY_ADMIN)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(student.getId()))
                .andExpect(jsonPath("$[0].purgeAfter").exists());
        for (Student blocked : List.of(future, missing, active, scheduled)) {
            action(blocked, "preview", request("RETENTION_EXPIRED", false, null))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(false));
        }
        action(student, "purge", request("RETENTION_EXPIRED", false, student.getId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountDeleted").value(false));
        assertThat(em.find(Student.class, outsider.getId())).isNotNull();
    }

    @org.junit.jupiter.api.Test
    void expiration_is_rechecked_when_enrollment_or_withdrawal_date_changes_after_preview() throws Exception {
        withdraw(student, LocalDateTime.now().minusYears(4));
        completeEnrollment(student);
        em.flush();
        em.clear();
        action(student, "preview", request("RETENTION_EXPIRED", false, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(true));
        jdbc.update("UPDATE student_class_enrollments SET status = 'SCHEDULED' WHERE student_id = ?", student.getId());
        action(student, "purge", request("RETENTION_EXPIRED", false, student.getId()))
                .andExpect(status().isBadRequest());
        assertThat(students.findById(student.getId())).isPresent();
    }

    @org.junit.jupiter.api.Test
    void user_request_requires_identity_verification_and_exact_student_id_but_preview_does_not() throws Exception {
        action(student, "preview", request("USER_REQUEST", false, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(true));
        action(student, "purge", request("USER_REQUEST", false, student.getId())).andExpect(status().isBadRequest());
        action(student, "purge", request("USER_REQUEST", true, null)).andExpect(status().isBadRequest());
        action(student, "purge", request("USER_REQUEST", true, student.getId() + 1)).andExpect(status().isBadRequest());
        assertThat(students.findById(student.getId())).isPresent();
    }

    @org.junit.jupiter.api.Test
    void non_admin_and_other_academy_are_denied_without_exposing_the_preview() throws Exception {
        jdbc.update("UPDATE teacher_academies SET role = 'TEACHER' WHERE teacher_id = ? AND academy_id = ?",
                admin.getId(), academy.getId());
        mockMvc.perform(post("/api/admin/student-privacy/{id}/preview", student.getId()).with(csrf())
                        .session(session(TeacherAcademyRole.TEACHER)).contentType("application/json")
                        .content(request("USER_REQUEST", false, null)))
                .andExpect(status().isForbidden());
        jdbc.update("UPDATE teacher_academies SET role = 'ACADEMY_ADMIN' WHERE teacher_id = ? AND academy_id = ?",
                admin.getId(), academy.getId());
        em.clear();
        Academy other = Academy.builder().name("권한 밖 학원").build();
        em.persist(other);
        Student outsider = Student.builder().name("권한 밖 학생").grade("고1").school("고등학교")
                .academy(other).academyClass(clazz).build();
        em.persist(outsider);
        em.flush();
        em.clear();
        action(outsider, "preview", request("USER_REQUEST", false, null)).andExpect(status().isForbidden());
        // The locked JPQL lookup applies the tenant filter, so an outsider is indistinguishable from a missing ID.
        action(outsider, "purge", request("USER_REQUEST", true, outsider.getId())).andExpect(status().isBadRequest());
        assertThat(em.find(Student.class, outsider.getId())).isNotNull();
    }

    @org.junit.jupiter.api.Test
    void live_profile_in_merge_ancestry_blocks_a_destructive_misidentified_merge_history() throws Exception {
        Student other = student("살아있는 타 학생", null, null);
        merge(other.getId(), student.getId());
        em.flush();
        em.clear();
        action(student, "preview", request("USER_REQUEST", false, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(false));
        action(student, "purge", request("USER_REQUEST", true, student.getId())).andExpect(status().isBadRequest());
        assertThat(students.findById(student.getId())).isPresent();
        assertThat(students.findById(other.getId())).isPresent();
    }

    @org.junit.jupiter.api.Test
    void unknown_student_foreign_key_rolls_back_all_partial_deletions() throws Exception {
        Account rollbackAccount = account();
        connect(rollbackAccount);
        OAuthIdentity rollbackIdentity = identity(rollbackAccount, "987654321");
        em.persist(StudentNotification.builder().studentId(student.getId()).type("LESSON")
                .title("롤백 알림").body("부분 삭제되면 안 되는 기록").build());
        rememberToken(student.getId(), "rollback-token");
        em.flush();
        // End the test transaction so the HTTP service owns a real commit/rollback boundary.
        TestTransaction.flagForCommit();
        TestTransaction.end();
        boolean created = false;
        try {
            // H2 test-only future table: an inventory omission must not partially erase the student.
            jdbc.execute("CREATE TABLE privacy_test_unknown_reference (id BIGINT PRIMARY KEY, student_id BIGINT NOT NULL, " +
                    "CONSTRAINT privacy_test_unknown_student_fk FOREIGN KEY (student_id) REFERENCES students(id))");
            created = true;
            jdbc.update("INSERT INTO privacy_test_unknown_reference (id, student_id) VALUES (1, ?)", student.getId());
            action(student, "purge", request("USER_REQUEST", true, student.getId())).andExpect(status().isConflict());
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM students WHERE id = ?", Long.class, student.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_notifications WHERE student_id = ?",
                    Long.class, student.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_class_enrollments WHERE student_id = ?",
                    Long.class, student.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM remember_me_tokens WHERE user_id = ?",
                    Long.class, student.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accounts WHERE id = ?",
                    Long.class, rollbackAccount.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM oauth_identities WHERE id = ?",
                    Long.class, rollbackIdentity.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM kakao_unlink_jobs WHERE provider_subject = ?",
                    Long.class, "987654321")).isZero();
        } finally {
            if (created) {
                jdbc.execute("DROP TABLE privacy_test_unknown_reference");
            }
            action(student, "purge", request("USER_REQUEST", true, student.getId())).andExpect(status().isOk());
            jdbc.update("DELETE FROM kakao_unlink_jobs WHERE academy_id = ? AND provider_subject = ?",
                    academy.getId(), "987654321");
            jdbc.update("DELETE FROM academy_classes WHERE id = ?", clazz.getId());
            jdbc.update("DELETE FROM teacher_academies WHERE teacher_id = ?", admin.getId());
            jdbc.update("DELETE FROM teachers WHERE id = ?", admin.getId());
            jdbc.update("DELETE FROM academies WHERE id = ?", academy.getId());
        }
    }

    private SharedRecords learningRecords(Student student) {
        Student reference = em.getReference(Student.class, student.getId());
        Lesson lesson = Lesson.builder().academy(academy).academyClass(clazz).lessonDate(LocalDate.now()).build();
        em.persist(lesson);
        Homework homework = Homework.builder().academy(academy).academyClass(clazz).title("공유 숙제")
                .questionCount(10).lesson(lesson).build();
        em.persist(homework);
        em.persist(StudentHomework.builder().student(reference).homework(homework).incorrectCount(1).build());
        em.persist(StudentLesson.builder().student(reference).lesson(lesson).instructorFeedback("개별 피드백").build());
        com.example.entity.Test test = com.example.entity.Test.builder().title("공유 시험")
                .academy(academy).academyClass(clazz).lesson(lesson).build();
        em.persist(test);
        TestQuestion question = TestQuestion.builder().test(test).number(1).answer("2").points(10.0).build();
        em.persist(question);
        StudentSubmission submission = StudentSubmission.builder().student(reference).test(test).totalScore(10).build();
        em.persist(submission);
        em.persist(StudentSubmissionDetail.builder().submission(submission).question(question).studentAnswer("2").build());
        LessonVideo video = LessonVideo.builder().lesson(lesson).youtubeUrl("https://youtube.com/watch?v=test")
                .youtubeVideoId("test").orderIndex(0).build();
        em.persist(video);
        em.persist(StudentVideoProgress.builder().student(reference).lessonVideo(video)
                .watchedTime(10).duration(100).completed(false).build());
        Clinic clinic = Clinic.builder().academyClass(clazz).clinicDate(LocalDate.now()).clinicTime(LocalTime.NOON).build();
        em.persist(clinic);
        em.persist(ClinicRegistration.builder().student(reference).clinic(clinic).build());
        em.persist(ClinicHomeworkProgress.builder().student(reference).clinic(clinic).homework(homework).build());
        return new SharedRecords(lesson.getId(), homework.getId(), test.getId(), question.getId(),
                clinic.getId(), video.getId(), submission.getId());
    }

    private Student student(String name, Account account, LocalDateTime withdrawnAt) {
        Student value = Student.builder().name(name).grade("고1").school("고등학교").academy(academy)
                .academyClass(clazz).accountId(account == null ? null : account.getId()).withdrawnAt(withdrawnAt).build();
        em.persist(value);
        return value;
    }

    private Teacher teacher(String username, Account account) {
        Teacher value = Teacher.builder().username(username).name(username).pin("123456")
                .accountId(account == null ? null : account.getId()).build();
        em.persist(value);
        return value;
    }

    private void enrollment(Student value, StudentClassEnrollmentStatus status) {
        em.persist(StudentClassEnrollment.builder().student(em.getReference(Student.class, value.getId()))
                .academyClass(clazz).status(status).startedAt(LocalDateTime.now().minusYears(5)).build());
    }

    private void completeEnrollment(Student value) {
        em.createQuery("update StudentClassEnrollment e set e.status = :status, e.endedAt = :ended where e.student.id = :id")
                .setParameter("status", StudentClassEnrollmentStatus.COMPLETED).setParameter("ended", LocalDateTime.now().minusYears(4))
                .setParameter("id", value.getId()).executeUpdate();
    }

    private void withdraw(Student value, LocalDateTime time) {
        em.find(Student.class, value.getId()).setWithdrawnAt(time);
    }

    private void connect(Account account) {
        em.find(Student.class, student.getId()).setAccountId(account.getId());
    }

    private Account account() {
        Account account = Account.builder().build();
        em.persist(account);
        return account;
    }

    private AccountPersonaGrant persona(Account account, AccountPersona role) {
        AccountPersonaGrant value = AccountPersonaGrant.builder().account(account).persona(role).build();
        em.persist(value);
        return value;
    }

    private AccountConsent accountConsent(Account account, AccountPersona role) {
        AccountConsent value = AccountConsent.builder().accountId(account.getId()).persona(role).consentVersion("v1")
                .consentedAt(LocalDateTime.now()).consentMethod("TEST").signerIp("127.0.0.1").build();
        em.persist(value);
        return value;
    }

    private OAuthIdentity identity(Account account, String subject) {
        OAuthIdentity value = OAuthIdentity.builder().account(account).provider(OAuthProvider.KAKAO)
                .providerSubject(subject).build();
        em.persist(value);
        return value;
    }

    private StudentGuardianLink link(Student student, Account guardian) {
        StudentGuardianLink value = StudentGuardianLink.builder().studentId(student.getId()).guardianAccountId(guardian.getId())
                .verificationMethod("TEST").verifiedAt(LocalDateTime.now()).status(GuardianLinkStatus.ACTIVE).build();
        em.persist(value);
        return value;
    }

    private void invitation(Student student) {
        em.persist(GuardianInvitation.builder().studentId(student.getId()).tokenHash("invite".repeat(10))
                .expiresAt(LocalDateTime.now().plusDays(7)).build());
    }

    private void rememberToken(long studentId, String token) {
        em.persist(RememberMeToken.builder().userId(studentId).userRole("STUDENT").selectorHash(token)
                .validatorHash("v".repeat(64)).createdAt(LocalDateTime.now()).expiresAt(LocalDateTime.now().plusDays(7)).build());
    }

    private void merge(long source, long target) {
        em.persist(StudentAccountMerge.builder().academyId(academy.getId()).sourceStudentId(source).targetStudentId(target)
                .mergedByTeacherId(admin.getId()).mergedAt(LocalDateTime.now()).build());
    }

    private ResultActions action(Student value, String action, String body) throws Exception {
        return mockMvc.perform(post("/api/admin/student-privacy/{id}/{action}", value.getId(), action).with(csrf())
                .session(session(TeacherAcademyRole.ACADEMY_ADMIN)).contentType("application/json").content(body));
    }

    private MockHttpSession session(TeacherAcademyRole role) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", admin.getId());
        session.setAttribute("userRole", "TEACHER");
        session.setAttribute("activeAcademyId", academy.getId());
        session.setAttribute("activeRole", role.name());
        return session;
    }

    private static String request(String reason, boolean verified, Long confirmationId) {
        return "{\"reason\":\"" + reason + "\",\"identityVerified\":" + verified
                + ",\"confirmationStudentId\":" + confirmationId + "}";
    }

    private record SharedRecords(Long lessonId, Long homeworkId, Long testId, Long questionId,
                                 Long clinicId, Long videoId, Long submissionId) {}
}
