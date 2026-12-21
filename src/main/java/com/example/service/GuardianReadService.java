package com.example.service;

import com.example.dto.StudentClassMembershipDto;
import com.example.entity.*;
import com.example.repository.AccountRepository;
import com.example.repository.StudentGuardianLinkRepository;
import com.example.repository.StudentHomeworkRepository;
import com.example.repository.StudentLessonRepository;
import com.example.repository.StudentRepository;
import com.example.repository.StudentSubmissionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

@Service
public class GuardianReadService {
    private final AccountRepository accountRepository;
    private final StudentGuardianLinkRepository linkRepository;
    private final StudentRepository studentRepository;
    private final StudentLessonRepository lessonRepository;
    private final StudentHomeworkRepository homeworkRepository;
    private final StudentSubmissionRepository submissionRepository;
    private final StudentClassEnrollmentService enrollmentService;
    private final GuardianLifecycleService guardianLifecycleService;

    private final HomeworkUnitHistory unitHistory;

    public GuardianReadService(AccountRepository accountRepository,
                               StudentGuardianLinkRepository linkRepository,
                               StudentRepository studentRepository,
                               StudentLessonRepository lessonRepository,
                               StudentHomeworkRepository homeworkRepository,
                               StudentSubmissionRepository submissionRepository,
                               StudentClassEnrollmentService enrollmentService,
                               GuardianLifecycleService guardianLifecycleService, HomeworkUnitHistory unitHistory) {
        this.unitHistory = unitHistory;
        this.accountRepository = accountRepository;
        this.linkRepository = linkRepository;
        this.studentRepository = studentRepository;
        this.lessonRepository = lessonRepository;
        this.homeworkRepository = homeworkRepository;
        this.submissionRepository = submissionRepository;
        this.enrollmentService = enrollmentService;
        this.guardianLifecycleService = guardianLifecycleService;
    }

    @Transactional(readOnly = true)
    public List<GuardianStudentSummary> students(Long guardianAccountId) {
        requireActiveGuardian(guardianAccountId);
        return linkRepository.findByGuardianAccountIdAndStatus(guardianAccountId, GuardianLinkStatus.ACTIVE)
                .stream().map(link -> studentRepository.findById(link.getStudentId()).orElse(null))
                .filter(java.util.Objects::nonNull)
                .filter(student -> student.getStatus() == StudentStatus.ACTIVE)
                .map(student -> summary(student, null)).toList();
    }

    @Transactional(readOnly = true)
    public GuardianStudentOverview overview(Long guardianAccountId, Long studentId, Long classId) {
        requireActiveGuardian(guardianAccountId);
        requireLink(guardianAccountId, studentId);
        Student student = studentRepository.findById(studentId)
                .filter(value -> value.getStatus() == StudentStatus.ACTIVE)
                .orElseThrow(() -> new SecurityException("학생 열람 권한이 없습니다."));
        List<GuardianClassSummary> classes = readableClasses(student);
        GuardianClassSummary selectedClass = classId == null ? defaultClass(classes) : classes.stream()
                .filter(membership -> membership.classId().equals(classId)).findFirst()
                .orElseThrow(() -> new SecurityException("반 열람 권한이 없습니다."));
        if (selectedClass == null) {
            return new GuardianStudentOverview(summary(student, null), classes, null, List.of(), List.of(), List.of());
        }
        Long selectedClassId = selectedClass.classId();
        Long academyId = student.getAcademy().getId();
        List<LearningRecord> lessons = lessonRepository
                .findByStudentIdAndLessonAcademyClassIdOrderByLesson_LessonDateDesc(studentId, selectedClassId)
                .stream().filter(record -> belongsToAcademy(record.getLesson().getAcademy(), academyId))
                .limit(10).map(record -> new LearningRecord(
                        record.getLesson().getLessonDate(),
                        record.getAttendanceStatus() == null ? null : record.getAttendanceStatus().name(),
                        record.getInstructorFeedback(), record.getLesson().getCommonFeedback(),
                        record.getLesson().getAnnouncement())).toList();
        var visibleHomework = homeworkRepository
                .findByStudentIdAndHomeworkAcademyClassId(studentId, selectedClassId).stream()
                .filter(record -> belongsToAcademy(record.getHomework().getAcademy(), academyId))
                .sorted((left, right) -> compareDates(right.getHomework().getDueDate(), left.getHomework().getDueDate()))
                .limit(10).toList();
        var rounds = unitHistory.rounds(visibleHomework);
        var homeworks = visibleHomework.stream().map(record -> new HomeworkRecord(record.getHomework().getTitle(),
                        record.getHomework().getDueDate(), record.getCompletion(),
                        record.getIncorrectCount(), record.getUnsolvedCount(), rounds.get(record.getId()))).toList();
        List<TestRecord> tests = submissionRepository
                .findByStudentIdAndTestAcademyClassId(studentId, selectedClassId).stream()
                .filter(submission -> belongsToAcademy(submission.getTest().getAcademy(), academyId))
                .sorted((left, right) -> compareDateTimes(right.getSubmittedAt(), left.getSubmittedAt()))
                .limit(10).map(submission -> new TestRecord(submission.getTest().getTitle(),
                        submission.getSubmittedAt(), !Boolean.TRUE.equals(student.getHideScoresFromStudent()),
                        Boolean.TRUE.equals(student.getHideScoresFromStudent()) ? null : submission.getTotalScore())).toList();
        return new GuardianStudentOverview(summary(student, selectedClass.className()), classes,
                selectedClassId, lessons, homeworks, tests);
    }

    @Transactional
    public void unlink(Long guardianAccountId, Long studentId, Long lifecycleId) {
        requireActiveGuardian(guardianAccountId);
        // Serialize with merge/signup before loading a mutable link. Otherwise a
        // stale full-row update could restore the deleted source student_id.
        studentRepository.findLockedById(studentId)
                .orElseThrow(() -> new SecurityException("학생 연결을 찾을 수 없습니다."));
        guardianLifecycleService.assertCurrent(guardianAccountId, lifecycleId);
        StudentGuardianLink link = linkRepository.findLockedByGuardianAccountIdAndStudentId(guardianAccountId, studentId)
                .orElseThrow(() -> new SecurityException("학생 연결을 찾을 수 없습니다."));
        if (link.getStatus() != GuardianLinkStatus.ACTIVE) return;
        link.setStatus(GuardianLinkStatus.REVOKED);
        linkRepository.saveAndFlush(link);
        guardianLifecycleService.disconnected(List.of(guardianAccountId), java.time.LocalDateTime.now());
    }

    private void requireActiveGuardian(Long guardianAccountId) {
        accountRepository.findById(guardianAccountId)
                .filter(account -> account.getStatus() == AccountStatus.ACTIVE)
                .orElseThrow(() -> new SecurityException("보호자 열람 권한이 없습니다."));
    }

    private void requireLink(Long guardianAccountId, Long studentId) {
        StudentGuardianLink link = linkRepository.findByGuardianAccountIdAndStudentId(guardianAccountId, studentId)
                .orElseThrow(() -> new SecurityException("학생 열람 권한이 없습니다."));
        if (link.getStatus() != GuardianLinkStatus.ACTIVE) throw new SecurityException("학생 열람 권한이 없습니다.");
    }

    private List<GuardianClassSummary> readableClasses(Student student) {
        Long academyId = student.getAcademy() == null ? null : student.getAcademy().getId();
        if (academyId == null) throw new SecurityException("반 열람 권한이 없습니다.");
        List<StudentClassMembershipDto> memberships;
        try {
            memberships = enrollmentService.getMemberships(student.getId());
        } catch (IllegalArgumentException exception) {
            throw new SecurityException("반 열람 권한이 없습니다.");
        }
        if (memberships.stream().anyMatch(membership -> !academyId.equals(membership.getAcademyId()))) {
            throw new SecurityException("반 열람 권한이 없습니다.");
        }
        return memberships.stream()
                .filter(membership -> membership.getStatus() == StudentClassEnrollmentStatus.ACTIVE
                        || membership.getStatus() == StudentClassEnrollmentStatus.COMPLETED)
                .map(membership -> new GuardianClassSummary(membership.getClassId(), membership.getClassName(),
                        membership.getStatus())).toList();
    }

    private GuardianClassSummary defaultClass(List<GuardianClassSummary> classes) {
        return classes.stream().filter(membership -> membership.status() == StudentClassEnrollmentStatus.ACTIVE)
                .findFirst().orElse(classes.isEmpty() ? null : classes.get(0));
    }

    private boolean belongsToAcademy(Academy academy, Long academyId) {
        return academy != null && academyId.equals(academy.getId());
    }

    private GuardianStudentSummary summary(Student student, String className) {
        return new GuardianStudentSummary(student.getId(), student.getName(), student.getGrade(), student.getSchool(),
                student.getAcademy() == null ? null : student.getAcademy().getName(), className);
    }

    private int compareDates(LocalDate left, LocalDate right) {
        if (left == null && right == null) return 0;
        if (left == null) return -1;
        if (right == null) return 1;
        return left.compareTo(right);
    }

    private int compareDateTimes(java.time.LocalDateTime left, java.time.LocalDateTime right) {
        if (left == null && right == null) return 0;
        if (left == null) return -1;
        if (right == null) return 1;
        return left.compareTo(right);
    }

    public record GuardianStudentSummary(Long id, String name, String grade, String school, String academyName, String className) {}
    public record GuardianClassSummary(Long classId, String className, StudentClassEnrollmentStatus status) {}
    public record LearningRecord(LocalDate lessonDate, String attendanceStatus, String instructorFeedback,
                                 String commonFeedback, String announcement) {}
    public record HomeworkRecord(String title, LocalDate dueDate, Integer completion, Integer incorrectCount, Integer unsolvedCount,
                                 com.example.dto.HomeworkRound unitRound) {}
    public record TestRecord(String title, java.time.LocalDateTime submittedAt, boolean scoreVisible, Integer score) {}
    public record GuardianStudentOverview(GuardianStudentSummary student, List<GuardianClassSummary> classes,
                                          Long selectedClassId, List<LearningRecord> lessons,
                                          List<HomeworkRecord> homeworks, List<TestRecord> tests) {}
}
