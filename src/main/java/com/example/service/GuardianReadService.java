package com.example.service;

import com.example.entity.*;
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
    private final StudentGuardianLinkRepository linkRepository;
    private final StudentRepository studentRepository;
    private final StudentLessonRepository lessonRepository;
    private final StudentHomeworkRepository homeworkRepository;
    private final StudentSubmissionRepository submissionRepository;

    public GuardianReadService(StudentGuardianLinkRepository linkRepository,
                               StudentRepository studentRepository,
                               StudentLessonRepository lessonRepository,
                               StudentHomeworkRepository homeworkRepository,
                               StudentSubmissionRepository submissionRepository) {
        this.linkRepository = linkRepository;
        this.studentRepository = studentRepository;
        this.lessonRepository = lessonRepository;
        this.homeworkRepository = homeworkRepository;
        this.submissionRepository = submissionRepository;
    }

    @Transactional(readOnly = true)
    public List<GuardianStudentSummary> students(Long guardianAccountId) {
        return linkRepository.findByGuardianAccountIdAndStatus(guardianAccountId, GuardianLinkStatus.ACTIVE)
                .stream().map(link -> studentRepository.findById(link.getStudentId()).orElse(null))
                .filter(java.util.Objects::nonNull).map(this::summary).toList();
    }

    @Transactional(readOnly = true)
    public GuardianStudentOverview overview(Long guardianAccountId, Long studentId) {
        requireLink(guardianAccountId, studentId);
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new IllegalArgumentException("학생을 찾을 수 없습니다."));
        List<LearningRecord> lessons = lessonRepository.findByStudentIdOrderByLesson_LessonDateDesc(studentId)
                .stream().limit(10).map(record -> new LearningRecord(
                        record.getLesson().getLessonDate(),
                        record.getAttendanceStatus() == null ? null : record.getAttendanceStatus().name(),
                        record.getInstructorFeedback(), record.getLesson().getCommonFeedback(),
                        record.getLesson().getAnnouncement())).toList();
        List<HomeworkRecord> homeworks = homeworkRepository.findByStudentId(studentId).stream()
                .sorted((left, right) -> compareDates(right.getHomework().getDueDate(), left.getHomework().getDueDate()))
                .limit(10).map(record -> new HomeworkRecord(record.getHomework().getTitle(),
                        record.getHomework().getDueDate(), record.getCompletion(),
                        record.getIncorrectCount(), record.getUnsolvedCount())).toList();
        List<TestRecord> tests = submissionRepository.findByStudentId(studentId).stream()
                .sorted((left, right) -> compareDateTimes(right.getSubmittedAt(), left.getSubmittedAt()))
                .limit(10).map(submission -> new TestRecord(submission.getTest().getTitle(),
                        submission.getSubmittedAt(), !Boolean.TRUE.equals(student.getHideScoresFromStudent()),
                        Boolean.TRUE.equals(student.getHideScoresFromStudent()) ? null : submission.getTotalScore())).toList();
        return new GuardianStudentOverview(summary(student), lessons, homeworks, tests);
    }

    @Transactional
    public void unlink(Long guardianAccountId, Long studentId) {
        StudentGuardianLink link = linkRepository.findByGuardianAccountIdAndStudentId(guardianAccountId, studentId)
                .orElseThrow(() -> new SecurityException("학생 연결을 찾을 수 없습니다."));
        link.setStatus(GuardianLinkStatus.REVOKED);
        linkRepository.save(link);
    }

    private void requireLink(Long guardianAccountId, Long studentId) {
        StudentGuardianLink link = linkRepository.findByGuardianAccountIdAndStudentId(guardianAccountId, studentId)
                .orElseThrow(() -> new SecurityException("학생 열람 권한이 없습니다."));
        if (link.getStatus() != GuardianLinkStatus.ACTIVE) throw new SecurityException("학생 열람 권한이 없습니다.");
    }

    private GuardianStudentSummary summary(Student student) {
        return new GuardianStudentSummary(student.getId(), student.getName(), student.getGrade(), student.getSchool(),
                student.getAcademy() == null ? null : student.getAcademy().getName(),
                student.getAcademyClass() == null ? null : student.getAcademyClass().getName());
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
    public record LearningRecord(LocalDate lessonDate, String attendanceStatus, String instructorFeedback,
                                 String commonFeedback, String announcement) {}
    public record HomeworkRecord(String title, LocalDate dueDate, Integer completion, Integer incorrectCount, Integer unsolvedCount) {}
    public record TestRecord(String title, java.time.LocalDateTime submittedAt, boolean scoreVisible, Integer score) {}
    public record GuardianStudentOverview(GuardianStudentSummary student, List<LearningRecord> lessons,
                                          List<HomeworkRecord> homeworks, List<TestRecord> tests) {}
}
