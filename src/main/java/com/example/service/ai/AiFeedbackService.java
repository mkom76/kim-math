package com.example.service.ai;

import com.example.config.security.TenantContext;
import com.example.dto.AiFeedbackRequest;
import com.example.dto.AiFeedbackResponse;
import com.example.dto.BulkAiFeedbackRequest;
import com.example.dto.BulkAiFeedbackResponse;
import com.example.dto.DailyFeedbackDto;
import com.example.entity.FeedbackPromptTemplate;
import com.example.entity.Lesson;
import com.example.entity.Student;
import com.example.entity.StudentLesson;
import com.example.exception.ForbiddenException;
import com.example.repository.FeedbackPromptTemplateRepository;
import com.example.repository.LessonRepository;
import com.example.repository.StudentLessonRepository;
import com.example.repository.StudentRepository;
import com.example.service.AuthorizationService;
import com.example.service.DailyFeedbackService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;

@Service
@RequiredArgsConstructor
@Slf4j
public class AiFeedbackService {

    private final DailyFeedbackService dailyFeedbackService;
    private final FeedbackPromptTemplateRepository promptTemplateRepository;
    private final StudentLessonRepository studentLessonRepository;
    private final StudentRepository studentRepository;
    private final LessonRepository lessonRepository;
    private final OpenAiApiClient openAiApiClient;
    private final BulkAiFeedbackProcessor bulkProcessor;
    private final AuthorizationService authorizationService;
    private final AiScoreHistoryService scoreHistoryService;
    private final com.example.service.HomeworkUnitHistory unitHistory;

    // (academyId:lessonId) -> 진행 상태 (per-academy namespace to prevent cross-tenant collisions)
    private static final int MAX_BULK_STATUSES = 64;
    private static final Duration BULK_STATUS_TTL = Duration.ofMinutes(30);
    private record BulkStatus(BulkAiFeedbackResponse response, Instant completedAt) {}
    private final Map<String, BulkStatus> bulkStatusMap = new LinkedHashMap<>();
    private Clock bulkStatusClock = Clock.systemUTC();

    private Long requireTeacherId() {
        TenantContext.Context ctx = TenantContext.current();
        if (ctx == null || ctx.teacherId() == null || ctx.role() == null) {
            throw new ForbiddenException("선생님 인증이 필요합니다");
        }
        return ctx.teacherId();
    }

    private static String statusKey(Long academyId, Long lessonId) {
        return academyId + ":" + lessonId;
    }

    public synchronized BulkAiFeedbackResponse getBulkStatus(Long lessonId) {
        TenantContext.Context ctx = TenantContext.current();
        if (ctx == null || ctx.academyId() == null) {
            throw new ForbiddenException("인증 컨텍스트가 없습니다");
        }
        Lesson lesson = lessonRepository.findById(lessonId).orElse(null);
        if (lesson != null) {
            authorizationService.assertCanAccessLesson(lesson);
        }
        removeExpiredBulkStatuses();
        var status = bulkStatusMap.get(statusKey(ctx.academyId(), lessonId));
        return status == null ? null : status.response();
    }

    public synchronized BulkAiFeedbackResponse startBulkFeedback(BulkAiFeedbackRequest request) {
        Long teacherId = requireTeacherId();
        Long lessonId = request.getLessonId();

        // Load and authorize the lesson
        Lesson lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new RuntimeException("Lesson not found"));
        authorizationService.assertCanAccessLesson(lesson);

        TenantContext.Context ctx = TenantContext.current();
        Long academyId = ctx.academyId();
        String key = statusKey(academyId, lessonId);

        // 이미 진행 중이면 현재 상태 반환
        removeExpiredBulkStatuses();
        BulkStatus existing = bulkStatusMap.get(key);
        if (existing != null && existing.completedAt() == null) {
            return existing.response();
        }
        bulkStatusMap.remove(key);
        if (bulkStatusMap.size() >= MAX_BULK_STATUSES) {
            var oldestCompleted = bulkStatusMap.entrySet().stream()
                    .filter(entry -> entry.getValue().completedAt() != null)
                    .min(Comparator.comparing(entry -> entry.getValue().completedAt()));
            if (oldestCompleted.isEmpty()) throw bulkBusy();
            bulkStatusMap.remove(oldestCompleted.get().getKey());
        }

        List<StudentLesson> studentLessons = studentLessonRepository.findByLessonId(lessonId);

        // 엔티티 → 스냅샷 변환 (비동기 스레드에서 Lazy 프록시 접근 방지)
        List<BulkAiFeedbackProcessor.StudentSnapshot> snapshots = studentLessons.stream()
                .map(sl -> new BulkAiFeedbackProcessor.StudentSnapshot(
                        sl.getStudent().getId(),
                        sl.getStudent().getName(),
                        sl.getAttendanceStatus(),
                        sl.getInstructorFeedback()))
                .toList();

        // 초기 상태 등록
        BulkAiFeedbackResponse initial = BulkAiFeedbackResponse.builder()
                .status("PROCESSING")
                .totalCount(snapshots.size())
                .processedCount(0)
                .successCount(0)
                .failCount(0)
                .skippedCount(0)
                .skippedStudents(new ArrayList<>())
                .build();
        bulkStatusMap.put(key, new BulkStatus(initial, null));

        // Override DTO teacherId with context-derived teacherId for downstream calls
        request.setTeacherId(teacherId);

        // 별도 빈을 통한 비동기 실행 (프록시 경유)
        // Pass captured tenant context for propagation into the async thread
        try {
            bulkProcessor.processAsync(request, snapshots, initial, ctx);
        } catch (RuntimeException e) {
            bulkStatusMap.remove(key);
            if (e instanceof RejectedExecutionException) throw bulkBusy();
            throw e;
        }

        return initial;
    }

    synchronized void finishBulkFeedback(Long lessonId, BulkAiFeedbackResponse response, TenantContext.Context context) {
        String key = statusKey(context.academyId(), lessonId);
        var current = bulkStatusMap.get(key);
        if (current != null && current.response() == response) {
            bulkStatusMap.put(key, new BulkStatus(response, bulkStatusClock.instant()));
        }
    }

    private void removeExpiredBulkStatuses() {
        Instant now = bulkStatusClock.instant();
        // Checked on access/admission; the hard cap also bounds retention while idle.
        bulkStatusMap.values().removeIf(status -> status.completedAt() != null
                && !status.completedAt().plus(BULK_STATUS_TTL).isAfter(now));
    }

    private static ResponseStatusException bulkBusy() {
        return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "AI 피드백을 처리 중입니다. 잠시 후 다시 시도해 주세요.");
    }

    public AiFeedbackResponse generateFeedback(AiFeedbackRequest request) {
        // Always derive teacherId from context, ignore DTO value
        Long teacherId = requireTeacherId();

        // Authorize student and lesson access up front
        Student student = studentRepository.findById(request.getStudentId())
                .orElseThrow(() -> new RuntimeException("Student not found"));
        authorizationService.assertCanAccessStudent(student);

        Lesson lesson = lessonRepository.findById(request.getLessonId())
                .orElseThrow(() -> new RuntimeException("Lesson not found"));
        authorizationService.assertCanAccessLesson(lesson);

        // 1. 학생 시험 데이터 수집
        DailyFeedbackDto feedbackData = dailyFeedbackService.getDailyFeedback(
                request.getStudentId(), request.getLessonId());

        if (feedbackData.getTodayTest() == null && feedbackData.getTodayHomework() == null) {
            throw new RuntimeException("No test or homework data available for this lesson");
        }

        // 2. 선생님별 프롬프트 템플릿 조회 (없으면 기본값)
        var savedTemplate = promptTemplateRepository.findByTeacherId(teacherId);
        var activeTemplate = savedTemplate
                .filter(template -> Boolean.TRUE.equals(template.getIsActive()));
        String systemPrompt = activeTemplate
                .map(FeedbackPromptTemplate::getSystemPrompt)
                .orElse(DefaultFeedbackPrompt.SYSTEM_PROMPT);
        if (!systemPrompt.contains(DefaultFeedbackPrompt.SCORE_HISTORY_GUIDELINES.strip())) {
            systemPrompt += "\n" + DefaultFeedbackPrompt.SCORE_HISTORY_GUIDELINES;
        }

        int fewShotCount = activeTemplate
                .map(FeedbackPromptTemplate::getFewShotCount)
                .orElse(DefaultFeedbackPrompt.DEFAULT_FEW_SHOT_COUNT);

        int scoreHistoryCount = savedTemplate
                .map(FeedbackPromptTemplate::getScoreHistoryCount)
                .orElse(DefaultFeedbackPrompt.DEFAULT_SCORE_HISTORY_COUNT);
        String scoreHistory = scoreHistoryService.buildSummary(
                student.getId(), lesson, feedbackData.getTodayTest(), scoreHistoryCount);
        var today = feedbackData.getTodayHomework();
        if (today != null && today.getStudentHomeworkId() != null) {
            scoreHistory += unitHistory.insight(student.getId(), lesson, today.getStudentHomeworkId());
        }

        // 3. Few-shot 예시 수집 (해당 선생님이 이전에 작성한 피드백)
        List<Map<String, String>> messages = buildMessages(
                feedbackData, student, teacherId, fewShotCount, scoreHistory);

        // 4. OpenAI API 호출
        if (feedbackData.getTodayHomework() != null
                && !systemPrompt.contains(DefaultFeedbackPrompt.HOMEWORK_GUIDELINES.strip())) {
            systemPrompt += "\n" + DefaultFeedbackPrompt.HOMEWORK_GUIDELINES;
        }
        String generated = openAiApiClient.sendMessage(systemPrompt, messages, request.getModel());

        return AiFeedbackResponse.builder()
                .generatedFeedback(generated)
                .studentId(request.getStudentId())
                .lessonId(request.getLessonId())
                .build();
    }

    private List<Map<String, String>> buildMessages(
            DailyFeedbackDto feedbackData, Student student,
            Long teacherId, int fewShotCount, String scoreHistory) {

        List<Map<String, String>> messages = new ArrayList<>();

        // Few-shot 예시: 해당 선생님이 작성한 최근 피드백을 예시로 포함
        List<StudentLesson> recentFeedbacks = studentLessonRepository
                .findRecentByFeedbackAuthorTeacherId(teacherId, fewShotCount);

        for (StudentLesson example : recentFeedbacks) {
            String exampleInput = buildStudentDataSummary(example);
            if (exampleInput != null) {
                messages.add(Map.of("role", "user", "content", exampleInput));
                messages.add(Map.of("role", "assistant", "content", example.getInstructorFeedback()));
            }
        }

        // 실제 요청: 현재 학생의 시험 데이터
        String currentInput = buildCurrentStudentData(feedbackData, student, scoreHistory);
        messages.add(Map.of("role", "user", "content", currentInput));

        return messages;
    }

    String buildCurrentStudentData(DailyFeedbackDto feedbackData, Student student) {
        return buildCurrentStudentData(feedbackData, student, "");
    }

    private String buildCurrentStudentData(DailyFeedbackDto feedbackData, Student student, String scoreHistory) {
        StringBuilder sb = new StringBuilder();

        // 시험 데이터
        DailyFeedbackDto.TestFeedback test = feedbackData.getTodayTest();
        if (test != null) {
            sb.append("## 학생 시험 결과\n");
            sb.append("- 학생: ").append(student.getName()).append("\n");
            sb.append("- 시험: ").append(test.getTestTitle()).append("\n");
            sb.append("- 점수: ").append(test.getStudentScore()).append("점\n");
            sb.append("- 반 평균: ").append(String.format("%.1f", test.getClassAverage())).append("점\n");
            sb.append("- 순위: ").append(test.getRank()).append("등\n\n");

            List<Integer> incorrectQuestions = test.getIncorrectQuestions() != null
                    ? test.getIncorrectQuestions() : List.of();
            List<DailyFeedbackDto.QuestionAccuracy> questionResults = test.getQuestionAccuracyRates() != null
                    ? test.getQuestionAccuracyRates() : List.of();
            Set<Integer> incorrectSet = new HashSet<>(incorrectQuestions);

            if (!questionResults.isEmpty()) {
                sb.append("## 문항별 결과 (서술형 제외)\n");
                for (DailyFeedbackDto.QuestionAccuracy question : questionResults) {
                    sb.append("- ").append(question.getQuestionNumber()).append("번: ")
                            .append(incorrectSet.contains(question.getQuestionNumber()) ? "오답" : "정답")
                            .append(" / 유형: ").append(displayTopic(question.getTopic()))
                            .append(" / 반 정답률: ")
                            .append(String.format("%.0f", question.getCorrectRate())).append("%\n");
                }
            }

            if (test.getEssayDetails() != null && !test.getEssayDetails().isEmpty()) {
                sb.append("\n## 서술형\n");
                for (DailyFeedbackDto.EssayDetail essay : test.getEssayDetails()) {
                    sb.append("- ").append(essay.getQuestionNumber()).append("번")
                            .append(" / 유형: ").append(displayTopic(essay.getTopic())).append(": ");
                    sb.append(essay.getEarnedPoints() != null ? essay.getEarnedPoints() : "미채점");
                    sb.append("/").append(essay.getMaxPoints()).append("점");
                    if (essay.getTeacherComment() != null) {
                        sb.append(" (코멘트: ").append(essay.getTeacherComment()).append(")");
                    }
                    sb.append("\n");
                }
            }
        }

        sb.append(scoreHistory);

        // 숙제 데이터
        DailyFeedbackDto.HomeworkSummary homework = feedbackData.getTodayHomework();
        if (homework != null) {
            sb.append("\n## 숙제 결과\n");
            sb.append("- 숙제: ").append(homework.getHomeworkTitle()).append("\n");
            sb.append("- 전체 문제 수: ").append(homework.getQuestionCount()).append("문항\n");
            if (homework.getCompletion() != null) {
                sb.append("- 완성도: ").append(homework.getCompletion()).append("%\n");
                sb.append("- 오답 개수: ").append(homework.getIncorrectCount() != null ? homework.getIncorrectCount() : 0).append("개\n");
                sb.append("- 안 푼 문제 수: ").append(homework.getUnsolvedCount() != null ? homework.getUnsolvedCount() : 0).append("개\n");
                if (homework.getIncorrectQuestions() != null && !homework.getIncorrectQuestions().isEmpty()) {
                    sb.append("- 오답 문항번호: ").append(homework.getIncorrectQuestions()).append("\n");
                }
                if (homework.getUnsolvedQuestions() != null && !homework.getUnsolvedQuestions().isEmpty()) {
                    sb.append("- 안 푼 문항번호: ").append(homework.getUnsolvedQuestions()).append("\n");
                }
            } else {
                sb.append("- 미제출\n");
            }
            appendHomeworkTypes(sb, homework);
            if (homework.getMemo() != null && !homework.getMemo().isEmpty()) {
                sb.append("- 숙제 메모 (문항별 유형 정보): ").append(homework.getMemo()).append("\n");
            }
        }

        sb.append("\n위 데이터를 바탕으로 피드백을 작성해주세요.");
        return sb.toString();
    }

    private static void appendHomeworkTypes(StringBuilder sb, DailyFeedbackDto.HomeworkSummary homework) {
        if (homework.getCompletion() == null || homework.getIncorrectCount() == null) return;
        if (homework.getIncorrectCount() == 0) {
            sb.append("미풀이와 구분하여 실제로 푼 범위만 격려하고 취약점을 만들지 마세요.\n");
            return;
        }
        var analysis = homework.getAnalysis();
        List<DailyFeedbackDto.TypeMistakes> types = analysis == null ? List.of() : analysis.types();
        if (analysis != null && analysis.incomplete()) {
            // Use only independently matched labels. Counts and denominators may be unreliable.
            Set<String> confirmed = homeworkNumbers(homework.getIncorrectQuestions());
            confirmed.removeAll(homeworkNumbers(homework.getUnsolvedQuestions()));
            confirmed.removeAll(analysis.unmatched());
            types = types.stream().filter(item -> item.numbers().stream().anyMatch(confirmed::contains)).toList();
        }
        if (types.isEmpty()) {
            sb.append("오답 번호와 메모에서 직접 연결되는 유형만 참고하세요. 연결되지 않으면 원인을 추측하지 말고 ")
                    .append("오답을 다시 풀며 어느 조건을 놓쳤는지 스스로 설명하는 등 복습 방향만 제안하세요.\n");
            return;
        }
        sb.append("- 확인된 숙제 오답 유형 (미풀이 제외): ")
                .append(String.join(", ", types.stream().map(DailyFeedbackDto.TypeMistakes::type).toList())).append("\n");
        if (!analysis.incomplete()) {
            types.stream().limit(5).forEach(item -> sb.append("  · ").append(item.type())
                    .append(" / 푼 문항 ").append(item.attempted()).append("개 중 오답 ")
                    .append(item.numbers().size()).append("개 / 오답 번호 ")
                    .append(String.join(", ", item.numbers().stream().limit(10).toList()))
                    .append(item.numbers().size() > 10 ? " 외" : "").append("\n"));
        }
        if (types.size() > 1) {
            sb.append("한 문항씩 틀린 유형도 포함해 서로 관련된 유형을 비교하세요. 공통으로 필요한 능력을 짚고 ")
                    .append("어떻게 보완하고 개선을 확인할지 학부모에게 설명하세요.\n");
        } else {
            sb.append("이 유형에 필요한 능력과 구체적인 보완 방향을 학부모에게 설명하세요.\n");
        }
    }

    private static Set<String> homeworkNumbers(String input) {
        Set<String> numbers = new HashSet<>();
        if (input != null) for (String part : input.split(",")) {
            if (!part.isBlank()) numbers.add(part.strip());
        }
        return numbers;
    }

    private static String displayTopic(String topic) {
        return topic == null || topic.isBlank() ? "유형 미지정" : topic;
    }

    private String buildStudentDataSummary(StudentLesson studentLesson) {
        try {
            DailyFeedbackDto data = dailyFeedbackService.getDailyFeedback(
                    studentLesson.getStudent().getId(),
                    studentLesson.getLesson().getId());
            if (data.getTodayTest() == null) return null;
            return buildCurrentStudentData(data, studentLesson.getStudent());
        } catch (Exception e) {
            log.warn("Failed to build few-shot example for studentLesson {}", studentLesson.getId(), e);
            return null;
        }
    }
}
