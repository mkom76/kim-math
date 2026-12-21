package com.example.service;

import com.example.config.security.TenantContext;
import com.example.dto.StudentDto;
import com.example.dto.StudentPrivacyPurgeImpactDto;
import com.example.dto.StudentPrivacyPurgePreviewDto;
import com.example.dto.StudentPrivacyPurgeReason;
import com.example.dto.StudentPrivacyPurgeRequest;
import com.example.dto.StudentPrivacyPurgeResultDto;
import com.example.dto.PrintNotebookCleanupDto;
import com.example.entity.Student;
import com.example.exception.ForbiddenException;
import com.example.repository.StudentRepository;
import com.example.service.kakao.KakaoUnlinkService;
import com.example.service.printnotebook.PrintNotebookPrivacyService;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class StudentPrivacyPurgeService {
    private static final int EXPIRED_LIMIT = 100;
    private static final String STUDENT_ROWS = "student_id IN (:studentIds)";

    // Child-first fixed inventory shared by the preview and the transaction.
    // Add every new student-owned table here, including scalar-ID and ON DELETE CASCADE tables.
    // Unknown RESTRICT/NO ACTION FKs fail closed; they do not replace inventory maintenance.
    // JSON snapshots and server ZIPs have their separate inventory in PrintNotebookPrivacyService.
    private static final List<Reference> STUDENT_REFERENCES = List.of(
            new Reference("submissionDetails", "시험 답안·문항별 평가", "student_submission_details",
                    "submission_id IN (SELECT id FROM student_submissions WHERE " + STUDENT_ROWS + ")"),
            new Reference("submissions", "시험 제출·성적", "student_submissions", STUDENT_ROWS),
            new Reference("studentHomeworkClasses", "숙제 반 소속 이력", "student_homework_classes",
                    "student_homework_id IN (SELECT id FROM student_homeworks WHERE " + STUDENT_ROWS + ")"),
            new Reference("homeworks", "숙제 기록", "student_homeworks", STUDENT_ROWS),
            new Reference("lessons", "출결·수업 피드백", "student_lessons", STUDENT_ROWS),
            new Reference("videoProgress", "영상 진도", "student_video_progress", STUDENT_ROWS),
            new Reference("clinicHomeworkProgress", "클리닉 숙제 기록", "clinic_homework_progress", STUDENT_ROWS),
            new Reference("clinicRegistrations", "클리닉 신청", "clinic_registrations", STUDENT_ROWS),
            new Reference("smsRecipients", "보호자 문자 수신자·발송 내용", "sms_recipients", STUDENT_ROWS),
            new Reference("guardianContacts", "보호자 연락처·문자 수신 설정", "student_guardian_contacts", STUDENT_ROWS),
            new Reference("guardianContactChanges", "보호자 연락처 변경 이력", "guardian_contact_changes", STUDENT_ROWS),
            new Reference("consents", "개인정보 동의 이력·접속 증빙", "student_consents", STUDENT_ROWS),
            new Reference("deviceTokens", "푸시 기기", "device_tokens", STUDENT_ROWS),
            new Reference("notifications", "알림", "student_notifications", STUDENT_ROWS),
            new Reference("uiFeedback", "UI 의견", "student_ui_feedback", STUDENT_ROWS),
            new Reference("guardianLinks", "학생의 보호자 연결", "student_guardian_links", STUDENT_ROWS),
            new Reference("guardianInvitations", "학생의 보호자 초대", "guardian_invitations", STUDENT_ROWS),
            new Reference("enrollments", "반 소속 이력", "student_class_enrollments", STUDENT_ROWS),
            new Reference("rememberMeTokens", "학생 자동 로그인 토큰", "remember_me_tokens",
                    "user_role = 'STUDENT' AND user_id IN (:studentIds)"),
            new Reference("mergeHistory", "이전 중복 계정 통합 이력", "student_account_merges",
                    "source_student_id IN (:studentIds) OR target_student_id IN (:studentIds)"),
            new Reference("studentProfile", "학생 프로필·연락처·PIN", "students", "id = :studentId")
    );

    private static final List<Reference> STUDENT_ACCOUNT_REFERENCES = List.of(
            new Reference("studentAccountConsents", "공통 계정의 학생 동의 이력", "account_consents",
                    "account_id = :accountId AND persona = 'STUDENT'"),
            new Reference("studentPersona", "공통 계정의 학생 역할", "account_personas",
                    "account_id = :accountId AND persona = 'STUDENT'")
    );
    private static final List<Reference> ACCOUNT_REFERENCES = List.of(
            new Reference("oauthIdentities", "단독 학생 계정의 카카오 로그인 연결", "oauth_identities",
                    "account_id = :accountId"),
            new Reference("loginAccount", "단독 학생 로그인 계정", "accounts", "id = :accountId")
    );

    private final StudentRepository studentRepository;
    private final AuthorizationService authorizationService;
    private final NamedParameterJdbcTemplate jdbc;
    private final EntityManager entityManager;
    private final KakaoUnlinkService kakaoUnlinkService;
    private final GuardianLifecycleService guardianLifecycleService;
    private final PrintNotebookPrivacyService printNotebookPrivacyService;

    @Transactional(readOnly = true)
    public List<StudentDto> getExpiredStudents() {
        TenantContext.Context context = requireAdmin();
        LocalDateTime now = LocalDateTime.now();
        // The extra day covers Feb 29 -> Feb 28 calendar-year clamping; Java performs the exact check.
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("academyId", context.academyId())
                .addValue("upperBound", now.minusYears(3).plusDays(1));
        List<Long> ids = jdbc.queryForList("SELECT s.id FROM students s " +
                "WHERE s.academy_id = :academyId AND s.withdrawn_at IS NOT NULL " +
                "AND s.withdrawn_at <= :upperBound " +
                "AND NOT EXISTS (SELECT 1 FROM student_class_enrollments sce " +
                "WHERE sce.student_id = s.id AND sce.status IN ('ACTIVE', 'SCHEDULED')) " +
                "ORDER BY s.withdrawn_at, s.id LIMIT " + EXPIRED_LIMIT, parameters, Long.class);
        return ids.stream().map(studentRepository::findById)
                .flatMap(java.util.Optional::stream)
                .filter(student -> retentionExpired(student.getWithdrawnAt(), now))
                .map(StudentDto::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public StudentPrivacyPurgePreviewDto preview(Long studentId, StudentPrivacyPurgeRequest request) {
        Selection selection = load(studentId, request, false);
        return snapshot(selection, request.reason(), LocalDateTime.now(), false).preview();
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public StudentPrivacyPurgeResultDto purge(Long studentId, StudentPrivacyPurgeRequest request) {
        Selection selection = load(studentId, request, true);
        if (!studentId.equals(request.confirmationStudentId())) {
            throw new IllegalArgumentException("삭제할 학생 ID를 정확히 입력해주세요");
        }
        if (request.reason() == StudentPrivacyPurgeReason.USER_REQUEST && !request.identityVerified()) {
            throw new IllegalArgumentException("학생 본인의 삭제 요청과 본인 확인을 먼저 확인해주세요");
        }
        List<Long> guardianAccounts = jdbc.queryForList("SELECT DISTINCT guardian_account_id FROM student_guardian_links "
                + "WHERE " + STUDENT_ROWS + " AND status = 'ACTIVE'", selection.parameters(), Long.class);
        guardianLifecycleService.lockAccounts(guardianAccounts);
        entityManager.flush();
        // Do not trust a previous browser preview: rebuild eligibility and impact under the locks.
        Snapshot snapshot = snapshot(selection, request.reason(), LocalDateTime.now(), true);
        if (!snapshot.preview().eligible()) {
            throw new IllegalArgumentException(String.join(" / ", snapshot.preview().blockers()));
        }
        printNotebookPrivacyService.assertConfirmation(snapshot.printNotebooks(), request);
        String printNotebookBatchId = printNotebookPrivacyService.erase(selection.student().getAcademy().getId(),
                snapshot.printNotebooks());
        List<String> kakaoSubjects = snapshot.preview().accountWillBeDeleted()
                ? jdbc.queryForList("SELECT provider_subject FROM oauth_identities "
                        + "WHERE account_id = :accountId AND provider = 'KAKAO'",
                        selection.parameters(), String.class)
                : List.of();
        // Queue insertion and local erasure commit together. Never call Kakao during this transaction.
        for (String subject : kakaoSubjects) {
            kakaoUnlinkService.enqueue(selection.student().getAcademy().getId(), subject);
        }
        for (Deletion deletion : snapshot.deletions()) {
            Reference reference = deletion.reference();
            int deleted = jdbc.update("DELETE FROM " + reference.table() + " WHERE " + reference.where(),
                    selection.parameters());
            if (deleted != deletion.count()) {
                throw new IllegalStateException("삭제 대상이 변경되었습니다. 새 미리보기를 확인해주세요");
            }
        }
        guardianLifecycleService.disconnected(guardianAccounts, LocalDateTime.now());
        entityManager.flush();
        entityManager.clear();
        return new StudentPrivacyPurgeResultDto(studentId, snapshot.preview().impacts(),
                snapshot.preview().accountWillBeDeleted(), kakaoSubjects.size(), snapshot.preview().printNotebooks(),
                printNotebookBatchId, PrintNotebookCleanupDto.pending(snapshot.preview().printNotebooks().files()));
    }

    private Selection load(Long studentId, StudentPrivacyPurgeRequest request, boolean lock) {
        TenantContext.Context context = requireAdmin();
        if (studentId == null || request == null || request.reason() == null) {
            throw new IllegalArgumentException("학생과 개인정보 삭제 사유를 선택해주세요");
        }
        Student student = (lock ? studentRepository.findLockedById(studentId)
                : studentRepository.findById(studentId))
                .orElseThrow(() -> new IllegalArgumentException("학생을 찾을 수 없습니다"));
        if (student.getAcademy() == null || !context.academyId().equals(student.getAcademy().getId())) {
            throw new ForbiddenException("다른 학원의 학생 개인정보를 삭제할 수 없습니다");
        }
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("studentId", studentId)
                .addValue("academyId", context.academyId())
                .addValue("accountId", student.getAccountId());
        if (lock && student.getAccountId() != null) {
            // Keep the same student -> account lock order as signup and student-account merge.
            jdbc.queryForList("SELECT id FROM accounts WHERE id = :accountId FOR UPDATE", parameters, Long.class);
        }
        Set<Long> studentIds = new LinkedHashSet<>();
        studentIds.add(studentId);
        List<Long> frontier = List.of(studentId);
        while (!frontier.isEmpty()) {
            List<Long> sources = jdbc.queryForList("SELECT source_student_id FROM student_account_merges " +
                    "WHERE academy_id = :academyId AND target_student_id IN (:frontier)",
                    new MapSqlParameterSource("academyId", context.academyId()).addValue("frontier", frontier),
                    Long.class);
            frontier = sources.stream().filter(studentIds::add).toList();
        }
        parameters.addValue("studentIds", List.copyOf(studentIds));
        return new Selection(student, parameters, List.copyOf(studentIds));
    }

    private Snapshot snapshot(Selection selection, StudentPrivacyPurgeReason reason, LocalDateTime now, boolean lock) {
        Student student = selection.student();
        MapSqlParameterSource parameters = selection.parameters();
        List<String> blockers = new ArrayList<>();
        var notebooks = printNotebookPrivacyService.plan(student.getAcademy().getId(), selection.studentIds(), lock);
        blockers.addAll(notebooks.blockers());
        if (reason == StudentPrivacyPurgeReason.RETENTION_EXPIRED) {
            if (student.getWithdrawnAt() == null) {
                blockers.add("관리자가 확정한 최종 퇴원일이 없습니다");
            } else if (!retentionExpired(student.getWithdrawnAt(), now)) {
                blockers.add("최종 퇴원 후 3년의 보유 기간이 아직 끝나지 않았습니다");
            }
            if (count("student_class_enrollments", STUDENT_ROWS + " AND status IN ('ACTIVE', 'SCHEDULED')",
                    parameters) > 0) {
                blockers.add("수강 중이거나 수강 예정인 반이 있어 기간 만료 삭제를 할 수 없습니다");
            }
        }
        if (count("students", "id IN (:studentIds) AND id <> :studentId", parameters) > 0) {
            blockers.add("통합 이력에 남아 있는 다른 학생 프로필을 먼저 확인해주세요");
        }
        if (count("student_account_merges", "(" +
                "source_student_id IN (:studentIds) OR target_student_id IN (:studentIds)) " +
                "AND academy_id <> :academyId", parameters) > 0) {
            blockers.add("다른 학원의 통합 이력이 연결되어 있어 자동 삭제할 수 없습니다");
        }
        boolean hasAccount = student.getAccountId() != null;
        boolean accountExists = hasAccount && count("accounts", "id = :accountId", parameters) == 1;
        if (hasAccount && !accountExists) {
            blockers.add("연결된 로그인 계정을 찾을 수 없어 계정 상태를 먼저 확인해야 합니다");
        }
        boolean deleteAccount = accountExists && !accountHasOtherReferences(parameters);
        List<Deletion> deletions = new ArrayList<>();
        for (Reference reference : STUDENT_REFERENCES) {
            deletions.add(new Deletion(reference, count(reference.table(), reference.where(), parameters)));
        }
        if (accountExists) {
            for (Reference reference : STUDENT_ACCOUNT_REFERENCES) {
                deletions.add(new Deletion(reference, count(reference.table(), reference.where(), parameters)));
            }
            if (deleteAccount) {
                for (Reference reference : ACCOUNT_REFERENCES) {
                    deletions.add(new Deletion(reference, count(reference.table(), reference.where(), parameters)));
                }
            }
        }
        List<StudentPrivacyPurgeImpactDto> impacts = deletions.stream()
                .map(deletion -> new StudentPrivacyPurgeImpactDto(deletion.reference().key(),
                        deletion.reference().label(), deletion.count())).toList();
        StudentPrivacyPurgePreviewDto preview = new StudentPrivacyPurgePreviewDto(student.getId(), student.getName(),
                reason, student.getWithdrawnAt(), student.getWithdrawnAt() == null ? null
                : student.getWithdrawnAt().plusYears(3), impacts, List.copyOf(blockers), blockers.isEmpty(),
                deleteAccount, accountExists && !deleteAccount
                ? "교사·보호자 역할 또는 다른 학생의 기록이 연결된 공통 로그인 계정은 유지됩니다." : null,
                deleteAccount && count("oauth_identities", "account_id = :accountId AND provider = 'KAKAO'",
                        parameters) > 0, notebooks.impact());
        return new Snapshot(preview, deletions, notebooks);
    }

    private boolean accountHasOtherReferences(MapSqlParameterSource parameters) {
        return count("guardian_account_lifecycles", "account_id = :accountId", parameters) > 0
                || count("account_personas", "account_id = :accountId AND persona <> 'STUDENT'", parameters) > 0
                || count("account_consents", "account_id = :accountId AND persona <> 'STUDENT'", parameters) > 0
                || count("teachers", "account_id = :accountId", parameters) > 0
                || count("students", "account_id = :accountId AND id <> :studentId", parameters) > 0
                || count("student_guardian_links", "guardian_account_id = :accountId AND student_id NOT IN (:studentIds)",
                    parameters) > 0
                || count("student_consents", "account_id = :accountId AND student_id NOT IN (:studentIds)", parameters) > 0;
    }

    static boolean retentionExpired(LocalDateTime withdrawnAt, LocalDateTime now) {
        return withdrawnAt != null && !withdrawnAt.plusYears(3).isAfter(now);
    }

    private long count(String table, String where, MapSqlParameterSource parameters) {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + where,
                parameters, Long.class);
        return value == null ? 0 : value;
    }

    private TenantContext.Context requireAdmin() {
        authorizationService.assertIsAcademyAdmin();
        TenantContext.Context context = TenantContext.current();
        if (context.academyId() == null || context.teacherId() == null) {
            throw new ForbiddenException("활성 학원 관리자 정보를 확인할 수 없습니다");
        }
        return context;
    }

    private record Reference(String key, String label, String table, String where) {}
    private record Deletion(Reference reference, long count) {}
    private record Selection(Student student, MapSqlParameterSource parameters, List<Long> studentIds) {}
    private record Snapshot(StudentPrivacyPurgePreviewDto preview, List<Deletion> deletions,
                            PrintNotebookPrivacyService.Plan printNotebooks) {}
}
