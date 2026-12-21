package com.example.controller;

import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.Account;
import com.example.entity.AccountStatus;
import com.example.entity.GuardianContact;
import com.example.entity.GuardianContactChange;
import com.example.entity.GuardianInvitation;
import com.example.entity.GuardianLinkStatus;
import com.example.entity.Homework;
import com.example.entity.OAuthIdentity;
import com.example.entity.OAuthProvider;
import com.example.entity.RememberMeToken;
import com.example.entity.Student;
import com.example.entity.StudentAccountMerge;
import com.example.entity.StudentClassEnrollment;
import com.example.entity.StudentClassEnrollmentStatus;
import com.example.entity.StudentConsent;
import com.example.entity.StudentHomework;
import com.example.entity.StudentGuardianLink;
import com.example.entity.StudentStatus;
import com.example.entity.Teacher;
import com.example.entity.TeacherAcademy;
import com.example.entity.TeacherAcademyRole;
import com.example.repository.StudentAccountMergeRepository;
import com.example.repository.StudentClassEnrollmentRepository;
import com.example.repository.StudentHomeworkRepository;
import com.example.repository.StudentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class StudentAccountMergeControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private StudentRepository studentRepository;
    @Autowired private StudentClassEnrollmentRepository enrollmentRepository;
    @Autowired private StudentHomeworkRepository homeworkRepository;
    @Autowired private StudentAccountMergeRepository mergeRepository;
    @PersistenceContext private EntityManager em;

    private Academy academy;
    private AcademyClass firstClass;
    private AcademyClass secondClass;
    private Teacher admin;
    private Teacher teacher;
    private Student target;
    private Student source;

    @BeforeEach
    void setUp() {
        academy = Academy.builder().name("계정 통합 학원").build();
        em.persist(academy);

        admin = persistTeacher("merge-admin", TeacherAcademyRole.ACADEMY_ADMIN);
        teacher = persistTeacher("merge-teacher", TeacherAcademyRole.TEACHER);
        firstClass = persistClass("기존 반", admin);
        secondClass = persistClass("새 반", teacher);
        target = persistStudent("김통합", firstClass, "고1", "통합고", "010-1111-2222");
        source = persistStudent("김통합", secondClass, "고1", "통합고", "01011112222");
        persistEnrollment(target, firstClass);
        persistEnrollment(source, secondClass);
        em.flush();
        em.clear();
    }

    @Test
    void admin_previews_and_merges_distinct_class_history_atomically() throws Exception {
        Homework homework = Homework.builder()
                .title("중복 계정 숙제")
                .questionCount(20)
                .academy(academy)
                .academyClass(secondClass)
                .build();
        em.persist(homework);
        em.persist(StudentHomework.builder()
                .student(em.getReference(Student.class, source.getId()))
                .homework(homework)
                .incorrectCount(3)
                .build());
        em.persist(RememberMeToken.builder()
                .selectorHash("s".repeat(64))
                .validatorHash("v".repeat(64))
                .userRole("STUDENT")
                .userId(source.getId())
                .createdAt(LocalDateTime.now())
                .expiresAt(LocalDateTime.now().plusDays(1))
                .build());
        var sms = SmsHistoryFixture.record(em, admin.getId(), academy.getId(), source);
        var keptContacts = em.find(Student.class, target.getId()).getGuardianContacts();
        keptContacts.set(0, new GuardianContact(keptContacts.getFirst().getId(), "보호자", "010-1111-2222", true, true));
        em.find(Student.class, source.getId()).getGuardianContacts()
                .add(new GuardianContact(null, "추가", "010-2222-1111", false, true));
        var oldInvite = persistInvitation(target, "old-target-invite", false);
        var change = new GuardianContactChange(source.getId(), admin.getId(), "추가 번호", LocalDateTime.now());
        em.persist(change);
        StudentConsent unusedConsent = StudentConsent.builder()
                .studentId(source.getId())
                .consentVersion("v1")
                .token("unused-source-consent-link")
                .tokenIssuedAt(LocalDateTime.now())
                .tokenExpiresAt(LocalDateTime.now().plusDays(1))
                .build();
        em.persist(unusedConsent);
        em.flush();
        em.clear();

        mockMvc.perform(get("/api/admin/student-account-merges/candidates")
                        .session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].students", hasSize(2)))
                .andExpect(jsonPath("$[0].matchReasons", hasSize(2)));

        String request = requestBody(target.getId(), source.getId());
        mockMvc.perform(post("/api/admin/student-account-merges/preview")
                        .with(csrf())
                        .session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mergeable").value(true))
                .andExpect(jsonPath("$.target.id").value(target.getId()))
                .andExpect(jsonPath("$.sources[0].id").value(source.getId()))
                .andExpect(jsonPath("$.impacts[?(@.key == 'homeworks')].count").value(1))
                .andExpect(jsonPath("$.impacts[?(@.key == 'rememberMeTokens')].count").value(1))
                .andExpect(jsonPath("$.impacts[?(@.key == 'pendingConsentLinks')].count").value(1));

        mockMvc.perform(post("/api/admin/student-account-merges")
                        .with(csrf())
                        .session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetStudentId").value(target.getId()))
                .andExpect(jsonPath("$.mergedSourceStudentIds[0]").value(source.getId()));

        em.flush();
        em.clear();
        assertThat(studentRepository.findById(source.getId())).isEmpty();
        assertThat(studentRepository.findById(target.getId())).isPresent();
        assertThat(enrollmentRepository.findByStudentIdOrderByStartedAtDescIdDesc(target.getId()))
                .hasSize(2);
        assertThat(homeworkRepository.findByStudentId(target.getId())).hasSize(1);
        assertThat(homeworkRepository.findByStudentId(source.getId())).isEmpty();
        var contacts = studentRepository.findById(target.getId()).orElseThrow().getGuardianContacts();
        assertThat(contacts).hasSize(2);
        assertThat(em.find(GuardianInvitation.class, oldInvite.getId()).getRevokedAt()).isNotNull();
        assertThat(em.find(Student.class, target.getId()).getGuardianContactVersion()).isEqualTo(1);
        assertThat(contacts).filteredOn(GuardianContact::isPrimary).extracting(GuardianContact::getPhone)
                .containsExactly("010-1111-2222");
        assertThat(contacts).filteredOn(GuardianContact::isSmsEnabled).extracting(GuardianContact::getPhone)
                .containsExactly("010-2222-1111");
        assertThat(em.find(com.example.entity.SmsRecipient.class, sms.getId()).getStudentId()).isEqualTo(target.getId());
        assertThat(em.find(GuardianContactChange.class, change.getId()).getStudentId()).isEqualTo(target.getId());
        StudentConsent movedConsent = em.find(StudentConsent.class, unusedConsent.getId());
        assertThat(movedConsent.getStudentId()).isEqualTo(target.getId());
        assertThat(movedConsent.getToken()).isNull();
        assertThat(em.createQuery("select count(t) from RememberMeToken t where t.userRole = 'STUDENT' " +
                        "and t.userId = :studentId", Long.class)
                .setParameter("studentId", source.getId())
                .getSingleResult()).isZero();
        assertThat(mergeRepository.findAll())
                .singleElement()
                .extracting(StudentAccountMerge::getSourceStudentId,
                        StudentAccountMerge::getTargetStudentId,
                        StudentAccountMerge::getMergedByTeacherId)
                .containsExactly(source.getId(), target.getId(), admin.getId());
    }

    @Test
    void sameHomeworkFromDifferentLessonsCanBeMergedWithoutLosingEitherGrade() throws Exception {
        Homework homework = Homework.builder().title("공통 숙제").questionCount(10).academy(academy).academyClass(firstClass).build();
        em.persist(homework);
        com.example.entity.Lesson first = com.example.entity.Lesson.builder().academy(academy).academyClass(firstClass)
                .lessonDate(java.time.LocalDate.of(2026, 10, 20)).build();
        com.example.entity.Lesson second = com.example.entity.Lesson.builder().academy(academy).academyClass(secondClass)
                .lessonDate(java.time.LocalDate.of(2026, 10, 21)).build();
        em.persist(first);
        em.persist(second);
        em.persist(StudentHomework.builder().student(em.getReference(Student.class, target.getId())).homework(homework)
                .lesson(first).incorrectCount(2).build());
        em.persist(StudentHomework.builder().student(em.getReference(Student.class, source.getId())).homework(homework)
                .lesson(second).incorrectCount(4).build());
        em.flush();
        em.clear();
        performMerge(target, source).andExpect(status().isOk());
        assertThat(homeworkRepository.findByStudentId(target.getId())).extracting(StudentHomework::getIncorrectCount)
                .containsExactlyInAnyOrder(2, 4);
    }

    @Test
    void overlapping_records_block_execution_without_changing_either_account() throws Exception {
        persistEnrollment(source, firstClass);
        em.flush();
        em.clear();
        String request = requestBody(target.getId(), source.getId());

        mockMvc.perform(post("/api/admin/student-account-merges/preview")
                        .with(csrf())
                        .session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mergeable").value(false))
                .andExpect(jsonPath("$.conflicts[0].key").value("enrollments"))
                .andExpect(jsonPath("$.conflicts[0].conflictCount").value(1));

        mockMvc.perform(post("/api/admin/student-account-merges")
                        .with(csrf())
                        .session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isBadRequest());

        assertThat(studentRepository.findById(source.getId())).isPresent();
        assertThat(mergeRepository.findAll()).isEmpty();
    }

    @Test
    void pending_or_revoked_accounts_cannot_be_merged_into_an_active_account() throws Exception {
        em.find(Student.class, source.getId()).setStatus(StudentStatus.PENDING_CONSENT);
        em.flush();
        em.clear();

        String request = requestBody(target.getId(), source.getId());
        mockMvc.perform(post("/api/admin/student-account-merges/preview")
                        .with(csrf())
                        .session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mergeable").value(false))
                .andExpect(jsonPath("$.conflicts[0].key").value("accountStatus"));

        mockMvc.perform(post("/api/admin/student-account-merges")
                        .with(csrf())
                        .session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isBadRequest());
        assertThat(studentRepository.findById(source.getId())).isPresent();
    }

    @Test
    void missing_enrollment_blocks_merge_instead_of_losing_legacy_class() throws Exception {
        enrollmentRepository.deleteAll(enrollmentRepository
                .findByStudentIdOrderByStartedAtDescIdDesc(source.getId()));
        em.flush();
        em.clear();

        String request = requestBody(target.getId(), source.getId());
        mockMvc.perform(post("/api/admin/student-account-merges/preview")
                        .with(csrf())
                        .session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mergeable").value(false))
                .andExpect(jsonPath("$.conflicts[0].key").value("missingEnrollments"));

        mockMvc.perform(post("/api/admin/student-account-merges")
                        .with(csrf())
                        .session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isBadRequest());
        assertThat(studentRepository.findById(source.getId())).isPresent();
    }

    @Test
    void normal_teacher_cannot_list_or_merge_accounts() throws Exception {
        MockHttpSession teacherSession = session(teacher, TeacherAcademyRole.TEACHER);
        mockMvc.perform(get("/api/admin/student-account-merges/candidates").session(teacherSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/student-account-merges")
                        .with(csrf())
                        .session(teacherSession)
                        .contentType("application/json")
                        .content(requestBody(target.getId(), source.getId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void name_alone_does_not_create_a_candidate() throws Exception {
        persistStudent("김통합", firstClass, "고2", "다른고", "010-9999-8888");
        em.flush();
        em.clear();

        mockMvc.perform(get("/api/admin/student-account-merges/candidates")
                        .session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].students", hasSize(2)));
    }

    @Test
    void source_kakao_connection_and_guardians_move_but_unused_invites_are_revoked() throws Exception {
        Account studentAccount = persistAccount(AccountStatus.ACTIVE);
        Account guardianAccount = persistAccount(AccountStatus.ACTIVE);
        LocalDateTime guardianLastUse = LocalDateTime.of(2026, 1, 1, 12, 0);
        LocalDateTime guardianLastUnlink = guardianLastUse.minusDays(1);
        com.example.entity.GuardianAccountLifecycle guardianLifetime = com.example.entity.GuardianAccountLifecycle.builder()
                .accountId(guardianAccount.getId()).lastUsedAt(guardianLastUse).lastUnlinkedAt(guardianLastUnlink).build();
        em.persist(guardianLifetime);
        em.find(Student.class, source.getId()).setAccountId(studentAccount.getId());
        OAuthIdentity identity = OAuthIdentity.builder().account(studentAccount)
                .provider(OAuthProvider.KAKAO).providerSubject("merge-student-sub").build();
        em.persist(identity);
        StudentGuardianLink link = persistGuardianLink(source, guardianAccount, GuardianLinkStatus.ACTIVE);
        GuardianInvitation unused = persistInvitation(source, "unused-invite", false);
        GuardianInvitation used = persistInvitation(source, "used-invite", true);
        StudentConsent consent = StudentConsent.builder()
                .studentId(source.getId()).accountId(studentAccount.getId())
                .consentVersion("student-v1").consentedAt(LocalDateTime.now())
                .consentMethod("KAKAO_SELF_SIGNUP").signerType("STUDENT").build();
        em.persist(consent);
        em.flush();
        em.clear();

        mockMvc.perform(post("/api/admin/student-account-merges/preview")
                        .with(csrf()).session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json").content(requestBody(target.getId(), source.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mergeable").value(true))
                .andExpect(jsonPath("$.sources[0].accountLinked").value(true))
                .andExpect(jsonPath("$.impacts[?(@.key == 'loginAccount')].count").value(1))
                .andExpect(jsonPath("$.impacts[?(@.key == 'guardianLinks')].count").value(1))
                .andExpect(jsonPath("$.impacts[?(@.key == 'pendingGuardianInvitations')].count").value(1));

        performMerge(target, source).andExpect(status().isOk());
        em.flush();
        em.clear();
        assertThat(studentRepository.findByAccountId(studentAccount.getId()))
                .get().extracting(Student::getId).isEqualTo(target.getId());
        assertThat(studentRepository.findById(source.getId())).isEmpty();
        assertThat(em.find(OAuthIdentity.class, identity.getId()).getAccount().getId())
                .isEqualTo(studentAccount.getId());
        assertThat(em.find(StudentGuardianLink.class, link.getId()).getStudentId()).isEqualTo(target.getId());
        assertThat(em.find(StudentGuardianLink.class, link.getId()).getStatus()).isEqualTo(GuardianLinkStatus.ACTIVE);
        assertThat(em.find(com.example.entity.GuardianAccountLifecycle.class, guardianLifetime.getId()).getLastUsedAt())
                .isEqualTo(guardianLastUse);
        assertThat(em.find(com.example.entity.GuardianAccountLifecycle.class, guardianLifetime.getId()).getLastUnlinkedAt())
                .isEqualTo(guardianLastUnlink);
        assertThat(em.find(StudentConsent.class, consent.getId()).getStudentId()).isEqualTo(target.getId());
        assertThat(em.find(StudentConsent.class, consent.getId()).getAccountId()).isEqualTo(studentAccount.getId());
        assertThat(em.find(GuardianInvitation.class, unused.getId()).getStudentId()).isEqualTo(target.getId());
        assertThat(em.find(GuardianInvitation.class, unused.getId()).getRevokedAt()).isNotNull();
        assertThat(em.find(GuardianInvitation.class, used.getId()).getRevokedAt()).isNull();
    }

    @Test
    void target_kakao_connection_is_preserved_when_sources_are_unlinked() throws Exception {
        Account account = persistAccount(AccountStatus.ACTIVE);
        em.find(Student.class, target.getId()).setAccountId(account.getId());
        em.flush();
        em.clear();

        performMerge(target, source).andExpect(status().isOk());
        assertThat(studentRepository.findByAccountId(account.getId()))
                .get().extracting(Student::getId).isEqualTo(target.getId());
    }

    @Test
    void distinct_kakao_accounts_block_merge_without_dropping_connections() throws Exception {
        Account targetAccount = persistAccount(AccountStatus.ACTIVE);
        Account sourceAccount = persistAccount(AccountStatus.ACTIVE);
        em.find(Student.class, target.getId()).setAccountId(targetAccount.getId());
        em.find(Student.class, source.getId()).setAccountId(sourceAccount.getId());
        em.flush();
        em.clear();

        mockMvc.perform(post("/api/admin/student-account-merges/preview")
                        .with(csrf()).session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json").content(requestBody(target.getId(), source.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mergeable").value(false))
                .andExpect(jsonPath("$.conflicts[?(@.key == 'loginAccounts')].conflictCount").value(2));
        performMerge(target, source).andExpect(status().isBadRequest());
        assertThat(studentRepository.findById(target.getId()).orElseThrow().getAccountId())
                .isEqualTo(targetAccount.getId());
        assertThat(studentRepository.findById(source.getId()).orElseThrow().getAccountId())
                .isEqualTo(sourceAccount.getId());
        assertThat(mergeRepository.findAll()).isEmpty();
    }

    @Test
    void distinct_source_kakao_accounts_are_also_blocked_for_an_unlinked_target() throws Exception {
        Student anotherSource = persistStudent("김통합", persistClass("세 번째 반", teacher),
                "고1", "통합고", "010-1111-2222");
        persistEnrollment(anotherSource, anotherSource.getAcademyClass());
        em.find(Student.class, source.getId()).setAccountId(persistAccount(AccountStatus.ACTIVE).getId());
        anotherSource.setAccountId(persistAccount(AccountStatus.ACTIVE).getId());
        em.flush();
        em.clear();

        String request = """
                {"targetStudentId": %d, "sourceStudentIds": [%d, %d]}
                """.formatted(target.getId(), source.getId(), anotherSource.getId());
        mockMvc.perform(post("/api/admin/student-account-merges")
                        .with(csrf()).session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json").content(request))
                .andExpect(status().isBadRequest());
        assertThat(studentRepository.findById(target.getId()).orElseThrow().getAccountId()).isNull();
        assertThat(studentRepository.findById(source.getId())).isPresent();
        assertThat(studentRepository.findById(anotherSource.getId())).isPresent();
    }

    @Test
    void inactive_login_account_cannot_be_transferred() throws Exception {
        Account account = persistAccount(AccountStatus.SUSPENDED);
        em.find(Student.class, source.getId()).setAccountId(account.getId());
        em.flush();
        em.clear();

        mockMvc.perform(post("/api/admin/student-account-merges/preview")
                        .with(csrf()).session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json").content(requestBody(target.getId(), source.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mergeable").value(false))
                .andExpect(jsonPath("$.conflicts[?(@.key == 'loginAccountStatus')].conflictCount").value(1));
        performMerge(target, source).andExpect(status().isBadRequest());
        assertThat(studentRepository.findById(source.getId())).isPresent();
    }

    @Test
    void overlapping_guardian_links_do_not_restore_revoked_permissions() throws Exception {
        Account guardian = persistAccount(AccountStatus.ACTIVE);
        StudentGuardianLink revoked = persistGuardianLink(target, guardian, GuardianLinkStatus.REVOKED);
        persistGuardianLink(source, guardian, GuardianLinkStatus.ACTIVE);
        em.flush();
        em.clear();

        mockMvc.perform(post("/api/admin/student-account-merges/preview")
                        .with(csrf()).session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json").content(requestBody(target.getId(), source.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mergeable").value(false))
                .andExpect(jsonPath("$.conflicts[?(@.key == 'guardianLinks')].conflictCount").value(1));
        performMerge(target, source).andExpect(status().isBadRequest());
        assertThat(em.find(StudentGuardianLink.class, revoked.getId()).getStatus()).isEqualTo(GuardianLinkStatus.REVOKED);
        assertThat(studentRepository.findById(source.getId())).isPresent();
    }

    @Test
    void ordinary_admin_delete_does_not_leave_a_linked_kakao_account_without_student_profile() throws Exception {
        em.find(Student.class, target.getId()).setAccountId(persistAccount(AccountStatus.ACTIVE).getId());
        em.flush();
        em.clear();
        assertOrdinaryDeleteIsBlocked();
    }

    @Test
    void ordinary_admin_delete_is_blocked_for_unused_invitation_history() throws Exception {
        GuardianInvitation invitation = persistInvitation(target, "delete-blocked-invite", false);
        invitation.setRevokedAt(LocalDateTime.now());
        em.flush();
        em.clear();
        assertOrdinaryDeleteIsBlocked();
        assertThat(em.find(GuardianInvitation.class, invitation.getId())).isNotNull();
    }

    @Test
    void ordinary_admin_delete_is_blocked_for_revoked_guardian_link_history() throws Exception {
        persistGuardianLink(target, persistAccount(AccountStatus.ACTIVE), GuardianLinkStatus.REVOKED);
        em.flush();
        em.clear();
        assertOrdinaryDeleteIsBlocked();
    }

    private void assertOrdinaryDeleteIsBlocked() throws Exception {
        mockMvc.perform(delete("/api/students/{id}", target.getId())
                        .with(csrf()).session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("일반 삭제할 수 없습니다")));
        assertThat(studentRepository.findById(target.getId())).isPresent();
    }

    @Test
    void withdrawnProfileCannotLoseItsRetentionBoundaryThroughMerge() throws Exception {
        em.find(Student.class, source.getId()).setWithdrawnAt(LocalDateTime.now().minusYears(2));
        em.flush();
        em.clear();
        mockMvc.perform(post("/api/admin/student-account-merges/preview")
                        .with(csrf()).session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                        .contentType("application/json").content(requestBody(target.getId(), source.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mergeable").value(false))
                .andExpect(jsonPath("$.conflicts[?(@.key == 'withdrawnProfiles')].conflictCount").value(1));
        performMerge(target, source).andExpect(status().isBadRequest());
        assertThat(studentRepository.findById(source.getId())).isPresent();
    }

    private Account persistAccount(AccountStatus status) {
        Account account = Account.builder().status(status).build();
        em.persist(account);
        return account;
    }

    private StudentGuardianLink persistGuardianLink(Student student, Account account, GuardianLinkStatus status) {
        StudentGuardianLink link = StudentGuardianLink.builder()
                .studentId(student.getId()).guardianAccountId(account.getId()).status(status)
                .verificationMethod("INVITATION_PARENT_PHONE_LAST4").verifiedAt(LocalDateTime.now()).build();
        em.persist(link);
        return link;
    }

    private GuardianInvitation persistInvitation(Student student, String token, boolean used) {
        GuardianInvitation invitation = GuardianInvitation.builder().studentId(student.getId())
                .tokenHash(com.example.service.GuardianInvitationService.hash(token))
                .expiresAt(LocalDateTime.now().plusDays(7))
                .usedAt(used ? LocalDateTime.now() : null).build();
        em.persist(invitation);
        return invitation;
    }

    private org.springframework.test.web.servlet.ResultActions performMerge(Student target, Student source) throws Exception {
        return mockMvc.perform(post("/api/admin/student-account-merges")
                .with(csrf()).session(session(admin, TeacherAcademyRole.ACADEMY_ADMIN))
                .contentType("application/json").content(requestBody(target.getId(), source.getId())));
    }

    private Teacher persistTeacher(String username, TeacherAcademyRole role) {
        Teacher value = new Teacher();
        value.setUsername(username);
        value.setName(username);
        value.setPin("123456");
        em.persist(value);
        em.persist(TeacherAcademy.builder()
                .teacherId(value.getId())
                .academyId(academy.getId())
                .role(role)
                .build());
        return value;
    }

    private AcademyClass persistClass(String name, Teacher owner) {
        AcademyClass value = AcademyClass.builder()
                .name(name)
                .academy(academy)
                .ownerTeacherId(owner.getId())
                .build();
        em.persist(value);
        return value;
    }

    private Student persistStudent(
            String name,
            AcademyClass academyClass,
            String grade,
            String school,
            String parentPhone) {
        Student value = Student.builder()
                .name(name)
                .grade(grade)
                .school(school)
                .status(StudentStatus.ACTIVE)
                .academy(academy)
                .academyClass(academyClass)
                .build();
        value.addInitialGuardian("보호자", parentPhone);
        em.persist(value);
        return value;
    }

    private void persistEnrollment(Student student, AcademyClass academyClass) {
        em.persist(StudentClassEnrollment.builder()
                .student(em.getReference(Student.class, student.getId()))
                .academyClass(em.getReference(AcademyClass.class, academyClass.getId()))
                .status(StudentClassEnrollmentStatus.ACTIVE)
                .startedAt(LocalDateTime.now())
                .build());
    }

    private MockHttpSession session(Teacher user, TeacherAcademyRole role) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", user.getId());
        session.setAttribute("userRole", "TEACHER");
        session.setAttribute("activeAcademyId", academy.getId());
        session.setAttribute("activeRole", role.name());
        return session;
    }

    private static String requestBody(Long targetId, Long sourceId) {
        return """
                {
                  "targetStudentId": %d,
                  "sourceStudentIds": [%d]
                }
                """.formatted(targetId, sourceId);
    }
}
