package com.example.service;

import com.example.dto.DailyFeedbackDto;
import com.example.dto.StudentLessonDto;
import com.example.entity.*;
import com.example.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DailyFeedbackService {
    private final StudentLessonRepository studentLessonRepository;
    private final LessonRepository lessonRepository;
    private final StudentSubmissionRepository studentSubmissionRepository;
    private final StudentSubmissionDetailRepository studentSubmissionDetailRepository;
    private final StudentRepository studentRepository;
    private final AuthorizationService authorizationService;
    private final PushNotificationService pushNotificationService;
    private final StudentClassEnrollmentService studentClassEnrollmentService;
    private final LessonHomeworkAssignmentService homeworkAssignmentService;
    private final HomeworkFeedbackAnalysis homeworkAnalysis;

    public List<StudentLessonDto> getLessonFeedbacks(Long lessonId) {
        Lesson lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new IllegalArgumentException("수업을 찾을 수 없습니다"));
        authorizationService.assertCanAccessLesson(lesson);
        Map<Long, StudentLesson> records = studentLessonRepository.findByLessonId(lessonId).stream()
                .collect(Collectors.toMap(record -> record.getStudent().getId(), record -> record));
        return studentClassEnrollmentService.getActiveStudentsForClass(lesson.getAcademyClass().getId())
                .stream()
                .sorted(java.util.Comparator.comparing(Student::getName).thenComparing(Student::getId))
                .map(student -> {
                    StudentLesson record = records.get(student.getId());
                    return record != null ? StudentLessonDto.from(record) : StudentLessonDto.builder()
                            .studentId(student.getId())
                            .studentName(student.getName())
                            .lessonId(lessonId)
                            .lessonDate(lesson.getLessonDate())
                            .build();
                }).toList();
    }

    public DailyFeedbackDto getDailyFeedback(Long studentId, Long lessonId) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new RuntimeException("Student not found"));
        authorizationService.assertCanAccessStudent(student);
        Lesson lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new RuntimeException("Lesson not found"));
        authorizationService.assertCanAccessLesson(lesson);
        StudentLesson studentLesson = studentLessonRepository
                .findByStudentIdAndLessonId(studentId, lessonId)
                .orElse(null);

        DailyFeedbackDto feedback = new DailyFeedbackDto();
        feedback.setLessonId(lessonId);
        feedback.setLessonDate(lesson.getLessonDate());

        // A. Today's homework - 학생에게 할당된 숙제만 조회
        if (!lesson.getHomeworks().isEmpty()) {
            Optional<StudentHomework> assignedHomework = getAssignedHomework(studentId, lesson);
            assignedHomework.ifPresent(progress -> {
                var summary = getHomeworkSummary(progress);
                summary.setAnalysis(homeworkAnalysis.analyze(summary));
                feedback.setTodayHomework(summary);
            });
        }

        // Next homework - 다음 수업에서 학생에게 할당된 숙제만 조회
        List<Lesson> nextLessons = lessonRepository.findNextLessonsAfter(
            lesson.getAcademyClass().getId(), lesson.getLessonDate());
        if (!nextLessons.isEmpty() && !nextLessons.get(0).getHomeworks().isEmpty()) {
            Optional<StudentHomework> nextAssignedHomework = getAssignedHomework(studentId, nextLessons.get(0));
            nextAssignedHomework.ifPresent(homework ->
                feedback.setNextHomework(getHomeworkSummary(homework)));
        }

        // B. Today's test with incorrect questions and academy accuracy
        if (lesson.getTest() != null) {
            feedback.setTodayTest(getTestFeedback(studentId, lesson.getTest()));
        }

        // C. Instructor feedback
        if (studentLesson != null) {
            feedback.setInstructorFeedback(studentLesson.getInstructorFeedback());
            feedback.setFeedbackAuthor(studentLesson.getFeedbackAuthor());
        }

        return feedback;
    }

    @Transactional
    public StudentLessonDto updateInstructorFeedback(Long studentId, Long lessonId,
                                                      String feedback, String authorName) {
        return updateInstructorFeedback(studentId, lessonId, feedback, authorName, false);
    }

    @Transactional
    public StudentLessonDto updateInstructorFeedback(Long studentId, Long lessonId,
                                                      String feedback, String authorName,
                                                      boolean isAiFeedback) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new RuntimeException("Student not found"));
        authorizationService.assertCanAccessStudent(student);
        Lesson lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new RuntimeException("Lesson not found"));
        authorizationService.assertCanAccessLesson(lesson);

        StudentLesson studentLesson = studentLessonRepository
                .findByStudentIdAndLessonId(studentId, lessonId)
                .orElseGet(() -> StudentLesson.builder()
                        .student(student)
                        .lesson(lesson)
                        .build());

        studentLesson.setInstructorFeedback(feedback);
        studentLesson.setFeedbackAuthor(authorName);
        studentLesson.setIsAiFeedback(isAiFeedback);
        return StudentLessonDto.from(studentLessonRepository.save(studentLesson));
    }

    /**
     * Push a "daily feedback arrived" notification to every student in this lesson
     * who has an instructor feedback written. Triggered by the teacher's explicit
     * "발송" button in the lesson detail screen.
     *
     * <p>Runs outside the class-level read-only transaction (push delivery does its
     * own token cleanup writes and we don't want to hold a DB connection during
     * the FCM network call).
     *
     * @return actual FCM delivery summary for students with feedback
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PushNotificationService.DeliveryResult notifyLessonFeedback(Long lessonId) {
        Lesson lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new RuntimeException("Lesson not found"));
        authorizationService.assertCanAccessLesson(lesson);

        List<Long> studentIds = studentLessonRepository.findStudentIdsWithFeedbackByLessonId(lessonId);
        if (studentIds.isEmpty()) return PushNotificationService.DeliveryResult.empty();

        return pushNotificationService.sendToStudents(
                studentIds,
                "오늘의 피드백이 도착했어요",
                "선생님이 남긴 피드백을 확인해보세요",
                Map.of("path", "/student/daily-feedback", "type", "FEEDBACK"),
                "lesson-feedback:" + lessonId);
    }

    private DailyFeedbackDto.HomeworkSummary getHomeworkSummary(StudentHomework progress) {
        Homework homework = progress.getHomework();
        return DailyFeedbackDto.HomeworkSummary.builder()
                .studentHomeworkId(progress.getId())
                .lessonId(progress.getLesson() != null ? progress.getLesson().getId() : null)
                .homeworkId(homework.getId())
                .homeworkTitle(homework.getTitle())
                .questionCount(homework.getQuestionCount())
                .incorrectCount(progress.getIncorrectCount())
                .unsolvedCount(progress.getUnsolvedCount())
                .incorrectQuestions(progress.getIncorrectQuestions())
                .unsolvedQuestions(progress.getUnsolvedQuestions())
                .questionedQuestions(progress.getQuestionedQuestions())
                .completion(progress.getCompletion())
                .dueDate(homework.getDueDate())
                .memo(homework.getMemo())
                .build();
    }

    private DailyFeedbackDto.TestFeedback getTestFeedback(Long studentId, Test test) {
        Optional<StudentSubmission> submission = studentSubmissionRepository
                .findByStudentIdAndTestId(studentId, test.getId());

        if (submission.isEmpty()) return null;

        StudentSubmission sub = submission.get();

        List<StudentSubmissionDetail> details = studentSubmissionDetailRepository.findBySubmissionId(sub.getId());
        Map<Integer, String> topicByQuestionNumber = details.stream()
                .collect(Collectors.toMap(
                        d -> d.getQuestion().getNumber(),
                        d -> Optional.ofNullable(d.getQuestion().getTopic()).orElse(""),
                        (left, right) -> left));

        // Get incorrect question numbers (객관식/주관식만 - ESSAY 제외)
        List<Integer> incorrectQuestions = details.stream()
                .filter(d -> Boolean.FALSE.equals(d.getIsCorrect()))
                .map(d -> d.getQuestion().getNumber())
                .sorted()
                .collect(Collectors.toList());

        // Get essay details
        List<DailyFeedbackDto.EssayDetail> essayDetails = details.stream()
                .filter(d -> d.getQuestion().getQuestionType() == QuestionType.ESSAY)
                .sorted(java.util.Comparator.comparing(d -> d.getQuestion().getNumber()))
                .map(d -> DailyFeedbackDto.EssayDetail.builder()
                        .questionNumber(d.getQuestion().getNumber())
                        .topic(d.getQuestion().getTopic())
                        .maxPoints(d.getQuestion().getPoints())
                        .studentAnswer(d.getStudentAnswer())
                        .earnedPoints(d.getEarnedPoints())
                        .teacherComment(d.getTeacherComment())
                        .build())
                .collect(Collectors.toList());

        // Get academy accuracy rates (서술형 제외 - questionType으로 필터)
        List<Object[]> accuracyData = studentSubmissionDetailRepository
                .getQuestionCorrectRatesByTestId(test.getId());

        List<DailyFeedbackDto.QuestionAccuracy> rates = accuracyData.stream()
                .filter(arr -> arr[2] != QuestionType.ESSAY)
                .map(arr -> DailyFeedbackDto.QuestionAccuracy.builder()
                        .questionNumber((Integer) arr[0])
                        .correctRate((Double) arr[1])
                        .topic(emptyToNull(topicByQuestionNumber.get((Integer) arr[0])))
                        .build())
                .collect(Collectors.toList());

        // Calculate class average and rank
        List<StudentSubmission> allSubmissions = studentSubmissionRepository.findByTestId(test.getId());

        // Class average
        double classAverage = allSubmissions.stream()
                .mapToInt(StudentSubmission::getTotalScore)
                .average()
                .orElse(0.0);

        // Calculate rank
        List<Integer> scores = allSubmissions.stream()
                .map(StudentSubmission::getTotalScore)
                .sorted((a, b) -> b.compareTo(a)) // Descending order
                .collect(Collectors.toList());

        int rank = 1;
        for (int i = 0; i < scores.size(); i++) {
            if (scores.get(i).equals(sub.getTotalScore())) {
                rank = i + 1;
                break;
            }
        }

        return DailyFeedbackDto.TestFeedback.builder()
                .testId(test.getId())
                .testTitle(test.getTitle())
                .studentScore(sub.getTotalScore())
                .classAverage(classAverage)
                .rank(rank)
                .incorrectQuestions(incorrectQuestions)
                .questionAccuracyRates(rates)
                .essayDetails(essayDetails.isEmpty() ? null : essayDetails)
                .build();
    }

    private static String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private Optional<StudentHomework> getAssignedHomework(Long studentId, Lesson lesson) {
        return Optional.ofNullable(homeworkAssignmentService.getProgressByStudent(lesson).get(studentId));
    }
}
