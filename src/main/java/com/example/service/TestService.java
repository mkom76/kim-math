package com.example.service;

import com.example.config.security.TenantContext;
import com.example.dto.*;
import com.example.entity.*;
import com.example.exception.ForbiddenException;
import com.example.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import org.springframework.transaction.annotation.Isolation;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class TestService {
    private final TestRepository testRepository;
    private final TestQuestionRepository testQuestionRepository;
    private final StudentSubmissionRepository studentSubmissionRepository;
    private final StudentSubmissionDetailRepository studentSubmissionDetailRepository;
    private final AcademyRepository academyRepository;
    private final AcademyClassRepository academyClassRepository;
    private final LessonService lessonService;
    private final AuthorizationService authorizationService;
    private final TextbookProblemRepository textbookProblemRepository;
    private final StudentClassEnrollmentService studentClassEnrollmentService;
    private final ExamPdfImportRepository examPdfImportRepository;

    private final ExamPdfQuestionRepository pdfQuestions;
    private static final String IN_USE = "수업 연결, 학생 답안 또는 오답노트 제작 기록이 있어 삭제할 수 없습니다. 숨기기를 이용해 주세요.";

    public Page<TestDto> getTests(Pageable pageable, boolean archived) {
        var ctx = TenantContext.current();
        if (ctx == null || ctx.academyId() == null) throw new ForbiddenException("학원을 먼저 선택해 주세요.");
        var page = testRepository.findForManagement(archived, pageable);
        if (page.isEmpty()) return page.map(TestDto::from);
        var pdfs = examPdfImportRepository.findByTestIdIn(page.getContent().stream().map(Test::getId).toList())
                .stream().collect(Collectors.toMap(ExamPdfImport::getTestId, pdf -> pdf));
        var unused = pdfs.isEmpty() ? Set.<Long>of() : Set.copyOf(testRepository.findUnusedIds(pdfs.keySet()));
        return page.map(test -> {
            var dto = TestDto.from(test);
            var pdf = pdfs.get(test.getId());
            if (pdf == null) return dto;
            dto.setPdfImportId(pdf.getId());
            dto.setArchived(pdf.getArchivedAt() != null);
            dto.setPdfManageable(ctx.role() != TeacherAcademyRole.ASSISTANT
                    && authorizationService.canAccessClass(test.getAcademyClass()));
            if (dto.isPdfManageable() && !dto.isArchived()) {
                dto.setPdfDeletable(unused.contains(test.getId()));
                if (!dto.isPdfDeletable()) dto.setPdfDeletionBlockedReason(IN_USE);
            }
            return dto;
        });
    }
    
    public TestDto getTest(Long id) {
        Test test = testRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Test not found"));
        authorizationService.assertCanAccessTest(test);
        var dto = TestDto.from(test);
        examPdfImportRepository.findByTestIdIn(List.of(id)).stream().findFirst()
                .ifPresent(pdf -> dto.setPdfImportId(pdf.getId()));
        return dto;
    }

    public TestDto createTest(TestDto dto) {
        TenantContext.Context ctx = TenantContext.current();
        if (ctx == null) {
            throw new ForbiddenException("인증 컨텍스트가 없습니다");
        }
        if (dto.getAcademyId() != null && !dto.getAcademyId().equals(ctx.academyId())) {
            throw new ForbiddenException("활성 학원과 다른 학원에 시험을 생성할 수 없습니다");
        }

        Academy academy = academyRepository.findById(ctx.academyId())
                .orElseThrow(() -> new RuntimeException("Academy not found"));
        AcademyClass academyClass = academyClassRepository.findById(dto.getClassId())
                .orElseThrow(() -> new RuntimeException("Class not found"));
        authorizationService.assertCanModifyClass(academyClass);
        AcademyClassPolicy.assertActive(academyClass);

        Test test = Test.builder()
                .title(dto.getTitle())
                .academy(academy)
                .academyClass(academyClass)
                .lesson(null)  // Lesson will be attached later via LessonService
                .build();

        test = testRepository.save(test);
        return TestDto.from(test);
    }

    /**
     * 담당 반의 기존 시험을 다른 반의 새 시험으로 복사한다.
     * 문항 설정만 복제하고 수업 연결과 학생 제출/성적은 의도적으로 제외한다.
     */
    public TestDto copyTest(Long sourceTestId, CopyTestRequest request) {
        Test sourceTest = testRepository.findById(sourceTestId)
                .orElseThrow(() -> new IllegalArgumentException("원본 시험을 찾을 수 없습니다"));
        authorizationService.assertCanAccessTest(sourceTest);

        AcademyClass targetClass = academyClassRepository.findById(request.targetClassId())
                .orElseThrow(() -> new IllegalArgumentException("대상 반을 찾을 수 없습니다"));
        authorizationService.assertCanModifyClass(targetClass);
        AcademyClassPolicy.assertActive(targetClass);

        Long sourceAcademyId = sourceTest.getAcademy() != null ? sourceTest.getAcademy().getId() : null;
        Long targetAcademyId = targetClass.getAcademy() != null ? targetClass.getAcademy().getId() : null;
        if (sourceAcademyId == null || !sourceAcademyId.equals(targetAcademyId)) {
            throw new ForbiddenException("같은 학원 안에서만 시험을 복사할 수 있습니다");
        }

        Test copiedTest = testRepository.save(Test.builder()
                .title(request.title().trim())
                .academy(sourceTest.getAcademy())
                .academyClass(targetClass)
                .lesson(null)
                .build());

        boolean pdfSource = examPdfImportRepository.existsByTestId(sourceTestId);
        List<TestQuestion> copiedQuestions = testQuestionRepository
                .findByTestIdOrderByNumber(sourceTestId)
                .stream()
                .map(sourceQuestion -> {
                    TestQuestion copiedQuestion = TestQuestion.builder()
                            .test(copiedTest)
                            .number(sourceQuestion.getNumber())
                            .answer(sourceQuestion.getAnswer())
                            .multipleAnswers(Boolean.TRUE.equals(sourceQuestion.getMultipleAnswers()))
                            .points(sourceQuestion.getPoints())
                            .questionType(sourceQuestion.getQuestionType())
                            .textbookProblem(sourceQuestion.getTextbookProblem())
                            .build();
                    if (pdfSource) {
                        copiedQuestion.setTopic(sourceQuestion.getTopic());
                        copiedQuestion.setTopicL1(sourceQuestion.getTopicL1());
                        copiedQuestion.setTopicL2(sourceQuestion.getTopicL2());
                        copiedQuestion.setTopicL3(sourceQuestion.getTopicL3());
                        copiedQuestion.setTopicL4(sourceQuestion.getTopicL4());
                        copiedQuestion.setTopicL5(sourceQuestion.getTopicL5());
                    } else applyTopic(copiedQuestion, effectiveTopic(sourceQuestion));
                    return copiedQuestion;
                })
                .collect(Collectors.toList());

        testQuestionRepository.saveAll(copiedQuestions);
        copiedTest.getQuestions().addAll(copiedQuestions);
        return TestDto.from(copiedTest);
    }

    public TestDto updateTest(Long id, TestDto dto) {
        Test test = testRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Test not found"));
        authorizationService.assertCanAccessTest(test);

        if (examPdfImportRepository.existsByTestId(id)
                && ((dto.getClassId() != null && !dto.getClassId().equals(test.getAcademyClass().getId()))
                || (dto.getAcademyId() != null && !dto.getAcademyId().equals(test.getAcademy().getId())))) {
            throw new IllegalArgumentException("PDF 시험의 학원과 반은 변경할 수 없습니다.");
        }

        test.setTitle(dto.getTitle());

        if (dto.getAcademyId() != null && !dto.getAcademyId().equals(test.getAcademy().getId())) {
            Academy academy = academyRepository.findById(dto.getAcademyId())
                    .orElseThrow(() -> new RuntimeException("Academy not found"));
            test.setAcademy(academy);
        }

        if (dto.getClassId() != null && !dto.getClassId().equals(test.getAcademyClass().getId())) {
            AcademyClass academyClass = academyClassRepository.findById(dto.getClassId())
                    .orElseThrow(() -> new RuntimeException("Class not found"));
            authorizationService.assertCanModifyClass(academyClass);
            AcademyClassPolicy.assertActive(academyClass);
            test.setAcademyClass(academyClass);
        }

        test = testRepository.save(test);
        return TestDto.from(test);
    }

    private Test lockForModification(Long id) {
        var test = testRepository.findByIdForQuestionWrite(id)
                .orElseThrow(() -> new ForbiddenException("접근 가능한 시험을 찾을 수 없습니다."));
        authorizationService.assertCanAccessTest(test);
        return test;
    }

    private void checkRegistered(Test test, ExamPdfImport pdf) {
        authorizationService.assertNotAssistant();
        authorizationService.assertCanModifyClass(test.getAcademyClass());
        if (!"REGISTERED".equals(pdf.getState())) throw new IllegalArgumentException("등록된 PDF 시험이 아닙니다.");
    }

    public void setArchived(Long id, boolean archived) {
        var test = lockForModification(id);
        var pdf = examPdfImportRepository.findLockedByTestId(id)
                .orElseThrow(() -> new IllegalArgumentException("PDF 시험만 숨길 수 있습니다."));
        checkRegistered(test, pdf);
        if ((pdf.getArchivedAt() != null) == archived) return;
        var now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        pdf.setArchivedAt(archived ? now : null);
        pdf.setUpdatedAt(now);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteTest(Long id) {
        var test = lockForModification(id);
        var registered = examPdfImportRepository.findLockedByTestId(id);
        if (registered.isEmpty()) {
            testRepository.delete(test);
            return;
        }
        var pdf = registered.get();
        checkRegistered(test, pdf);
        if (pdf.getArchivedAt() != null) throw new IllegalArgumentException("다시 표시한 뒤 삭제해 주세요.");
        if (testRepository.findUnusedIds(List.of(id)).isEmpty()) throw new IllegalArgumentException(IN_USE);

        // The existing cleanup worker can only see the cancellation after commit.
        var now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        pdf.setTestId(null);
        pdf.setState("CANCELLED");
        pdf.setExpiresAt(now);
        pdf.setUpdatedAt(now);
        examPdfImportRepository.flush();
        pdfQuestions.deleteDraftRows(pdf.getId());
        testQuestionRepository.deleteUnusedPdfQuestions(id);
        if (testRepository.deleteUnlinked(id) != 1) throw new IllegalArgumentException(IN_USE);
    }

    public void saveTestAnswers(TestAnswersDto dto) {
        Test test = testRepository.findByIdForQuestionWrite(dto.getTestId())
                .orElseThrow(() -> new RuntimeException("Test not found"));
        authorizationService.assertCanAccessTest(test);

        // 기존 문제 조회
        List<TestQuestion> existingQuestions = testQuestionRepository.findByTestIdForSnapshot(dto.getTestId());

        Map<Long, TestQuestion> existingQuestionsById = existingQuestions.stream()
                .collect(Collectors.toMap(TestQuestion::getId, question -> question));
        if (dto.getExpectedQuestionIds() == null || dto.getExpectedQuestionIds().contains(null)
                || new HashSet<>(dto.getExpectedQuestionIds()).size() != dto.getExpectedQuestionIds().size()) {
            throw new IllegalArgumentException("문항 목록을 다시 불러온 후 저장해주세요");
        }
        if (!existingQuestionsById.keySet().equals(new HashSet<>(dto.getExpectedQuestionIds()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "시험 문항이 변경되었습니다. 새로고침 후 다시 시도해주세요");
        }
        if (dto.getAnswers() == null) {
            throw new IllegalArgumentException("문항 목록이 필요합니다");
        }
        boolean pdfTest = examPdfImportRepository.existsByTestId(dto.getTestId());
        Set<Long> retainedQuestionIds = new HashSet<>();
        Set<Integer> questionNumbers = new HashSet<>();
        for (TestAnswersDto.QuestionAnswer answer : dto.getAnswers()) {
            if (answer == null || answer.number() == null || answer.number() < 1
                    || !questionNumbers.add(answer.number())) {
                throw new IllegalArgumentException("문항 번호는 중복되지 않는 양의 정수여야 합니다");
            }
            if (answer.id() != null && (!existingQuestionsById.containsKey(answer.id())
                    || !retainedQuestionIds.add(answer.id()))) {
                throw new IllegalArgumentException("문항 정보를 확인할 수 없습니다. 새로고침 후 다시 시도해주세요");
            }
        }

        if (pdfTest && (!retainedQuestionIds.equals(existingQuestionsById.keySet())
                || dto.getAnswers().size() != existingQuestions.size()
                || dto.getAnswers().stream().anyMatch(answer -> answer.id() == null
                    || !answer.number().equals(existingQuestionsById.get(answer.id()).getNumber())
                    || !java.util.Objects.equals(answer.topic(), existingQuestionsById.get(answer.id()).getTopic())))) {
            throw new IllegalArgumentException("PDF 시험의 문항·번호·유형은 고정됩니다. 정답과 배점만 수정해 주세요.");
        }

        // 번호가 바뀌어도 남아 있는 문항은 ID로 식별한다.
        List<TestQuestion> questionsToDelete = existingQuestions.stream()
                .filter(question -> !retainedQuestionIds.contains(question.getId()))
                .collect(Collectors.toList());

        // 업데이트 또는 생성
        List<TestQuestion> questionsToSave = new ArrayList<>();
        for (TestAnswersDto.QuestionAnswer answer : dto.getAnswers()) {
            TestQuestion question = answer.id() != null ? existingQuestionsById.get(answer.id()) : null;
            Double points = answer.points() != null ? answer.points() : 0.0;
            QuestionType questionType = answer.questionType() != null ? answer.questionType() : QuestionType.SUBJECTIVE;
            boolean multipleAnswers = questionType == QuestionType.OBJECTIVE
                    && Boolean.TRUE.equals(answer.multipleAnswers());
            String correctAnswer = TestAnswerMatcher.canonicalize(answer.answer(), multipleAnswers);

            if (question == null) {
                question = TestQuestion.builder()
                        .test(test)
                        .build();
            }
            question.setNumber(answer.number());
            question.setAnswer(correctAnswer);
            question.setMultipleAnswers(multipleAnswers);
            question.setPoints(points);
            question.setQuestionType(questionType);
            if (!pdfTest) applyTopic(question, answer.topic());
            questionsToSave.add(question);
        }

        // 저장
        testQuestionRepository.saveAll(questionsToSave);

        // 삭제한 문항의 상세 답안만 함께 제거한다.
        if (!questionsToDelete.isEmpty()) {
            Set<Long> deletedQuestionIds = questionsToDelete.stream()
                    .map(TestQuestion::getId).collect(Collectors.toSet());
            for (StudentSubmission submission : studentSubmissionRepository.findByTestId(dto.getTestId())) {
                submission.getDetails().removeIf(detail -> deletedQuestionIds.contains(detail.getQuestion().getId()));
            }
            // 삭제된 문항을 참조하는 답안을 먼저 지운 뒤 문항을 삭제한다.
            studentSubmissionRepository.flush();
            test.getQuestions().removeIf(question -> deletedQuestionIds.contains(question.getId()));
            testQuestionRepository.deleteAll(questionsToDelete);
        }

        // 기존 제출 답안 재채점
        recalculateScores(dto.getTestId());
    }
    
    public void recalculateScores(Long testId) {
        Test testForAuth = testRepository.findByIdForQuestionWrite(testId)
                .orElseThrow(() -> new RuntimeException("Test not found"));
        authorizationService.assertCanAccessTest(testForAuth);

        List<StudentSubmission> submissions = studentSubmissionRepository.findByTestId(testId);
        List<TestQuestion> questions = testQuestionRepository.findByTestIdOrderByNumber(testId);

        for (StudentSubmission submission : submissions) {
            Map<Long, StudentSubmissionDetail> detailsByQuestionId = submission.getDetails().stream()
                    .collect(Collectors.toMap(detail -> detail.getQuestion().getId(), detail -> detail));
            double earnedPoints = 0.0;
            double totalPoints = 0.0;

            for (TestQuestion question : questions) {
                StudentSubmissionDetail detail = detailsByQuestionId.get(question.getId());
                if (detail == null) {
                    // 제출 이후 추가된 문항도 미응답 기록을 만들어 재채점에 포함한다.
                    detail = StudentSubmissionDetail.builder()
                            .submission(submission)
                            .question(question)
                            .build();
                    submission.getDetails().add(detail);
                }
                totalPoints += question.getPoints();

                QuestionType questionType = question.getQuestionType() != null
                        ? question.getQuestionType()
                        : QuestionType.SUBJECTIVE;
                if (questionType != QuestionType.ESSAY) {
                    boolean isCorrect = TestAnswerMatcher.matches(question, detail.getStudentAnswer());
                    detail.setIsCorrect(isCorrect);
                    detail.setEarnedPoints(isCorrect ? question.getPoints() : 0.0);
                    if (isCorrect) {
                        earnedPoints += question.getPoints();
                    }
                } else {
                    detail.setIsCorrect(null);
                    if (detail.getEarnedPoints() != null) {
                        earnedPoints += detail.getEarnedPoints();
                    }
                }
            }

            // 총점 계산 (배점 기반, 반올림) - submitAnswers와 동일한 방식
            int totalScore = totalPoints == 0 ? 0 : (int) Math.round((earnedPoints / totalPoints) * 100);
            submission.setTotalScore(totalScore);
            submission.markErrorCausesForReview();
        }

        studentSubmissionRepository.saveAll(submissions);
    }

    public TestStatsDto getTestStats(Long testId) {
        Test test = testRepository.findById(testId)
                .orElseThrow(() -> new RuntimeException("Test not found"));
        authorizationService.assertCanAccessTest(test);

        // 평균 점수
        Double averageScore = studentSubmissionRepository.getAverageScoreByTestId(testId);
        if (averageScore == null) averageScore = 0.0;

        // 학생별 점수
        List<StudentSubmission> submissions = studentSubmissionRepository.findByTestId(testId);
        List<TestStatsDto.StudentScore> studentScores = submissions.stream()
                .map(s -> TestStatsDto.StudentScore.builder()
                        .studentId(s.getStudent().getId())
                        .studentName(s.getStudent().getName())
                        .totalScore(s.getTotalScore())
                        .build())
                .sorted((a, b) -> b.getTotalScore().compareTo(a.getTotalScore())) // 점수 내림차순 정렬
                .collect(Collectors.toList());

        // 최고 점수
        Integer maxScore = submissions.stream()
                .map(StudentSubmission::getTotalScore)
                .max(Integer::compareTo)
                .orElse(0);

        // ESSAY 평균 획득률 맵 (문제번호 → 평균 획득률%)
        Map<Integer, Double> essayAvgEarnedMap = new HashMap<>();
        studentSubmissionDetailRepository.getEssayAvgEarnedRatesByTestId(testId)
                .forEach(arr -> essayAvgEarnedMap.put((Integer) arr[0], (Double) arr[1]));

        // 문제번호 → 시험 문항 스냅샷. 유형은 시험 문항, 해설 영상은 교재 메타를 사용한다.
        List<TestQuestion> questions = testQuestionRepository.findByTestIdOrderByNumber(testId);
        Map<Integer, TestQuestion> questionByNumber = new HashMap<>();
        for (TestQuestion q : questions) {
            questionByNumber.put(q.getNumber(), q);
        }

        // 문제별 정답률 및 틀린/미채점 학생 명단
        List<Object[]> correctRates = studentSubmissionDetailRepository.getQuestionCorrectRatesByTestId(testId);
        List<TestStatsDto.QuestionStat> questionStats = correctRates.stream()
                .map(arr -> {
                    Integer questionNumber = (Integer) arr[0];
                    Double correctRate = (Double) arr[1];
                    QuestionType questionType = (QuestionType) arr[2];
                    TestQuestion question = questionByNumber.get(questionNumber);
                    TextbookProblem meta = question != null ? question.getTextbookProblem() : null;
                    String topic = question != null ? effectiveTopic(question) : null;
                    String videoLink = meta != null ? meta.getVideoLink() : null;

                    if (questionType == QuestionType.ESSAY) {
                        // 서술형: 미채점 학생 목록
                        List<String> pendingStudents = submissions.stream()
                                .flatMap(submission -> submission.getDetails().stream()
                                        .filter(detail -> detail.getQuestion().getNumber().equals(questionNumber)
                                                && detail.getEarnedPoints() == null)
                                        .map(detail -> submission.getStudent().getName()))
                                .collect(Collectors.toList());

                        return TestStatsDto.QuestionStat.builder()
                                .questionNumber(questionNumber)
                                .questionType(questionType.name())
                                .avgEarnedRate(essayAvgEarnedMap.get(questionNumber)) // null = 아직 아무도 채점 안 됨
                                .incorrectStudents(pendingStudents)
                                .topic(topic)
                                .videoLink(videoLink)
                                .build();
                    } else {
                        // 객관식/주관식: 틀린 학생 목록
                        List<String> incorrectStudents = submissions.stream()
                                .flatMap(submission -> submission.getDetails().stream()
                                        .filter(detail -> detail.getQuestion().getNumber().equals(questionNumber)
                                                && Boolean.FALSE.equals(detail.getIsCorrect()))
                                        .map(detail -> submission.getStudent().getName()))
                                .collect(Collectors.toList());

                        return TestStatsDto.QuestionStat.builder()
                                .questionNumber(questionNumber)
                                .questionType(questionType.name())
                                .correctRate(correctRate)
                                .incorrectStudents(incorrectStudents)
                                .topic(topic)
                                .videoLink(videoLink)
                                .build();
                    }
                })
                .collect(Collectors.toList());

        return TestStatsDto.builder()
                .testId(test.getId())
                .testTitle(test.getTitle())
                .averageScore(averageScore)
                .maxScore(maxScore)
                .studentScores(studentScores)
                .questionStats(questionStats)
                .build();
    }

    public List<TestSubmissionRosterDto> getSubmissionRoster(Long testId) {
        Test test = testRepository.findById(testId)
                .orElseThrow(() -> new RuntimeException("Test not found"));
        authorizationService.assertCanAccessTest(test);

        Long classId = test.getAcademyClass() != null ? test.getAcademyClass().getId() : null;
        List<Student> students = studentClassEnrollmentService.getActiveStudentsForClass(classId).stream()
                .sorted((a, b) -> a.getName().compareToIgnoreCase(b.getName()))
                .collect(Collectors.toList());

        Map<Long, StudentSubmission> submissionsByStudentId = studentSubmissionRepository.findByTestId(testId)
                .stream()
                .collect(Collectors.toMap(
                        submission -> submission.getStudent().getId(),
                        submission -> submission,
                        (left, right) -> left));

        return students.stream()
                .map(student -> {
                    StudentSubmission submission = submissionsByStudentId.get(student.getId());
                    return TestSubmissionRosterDto.builder()
                            .studentId(student.getId())
                            .studentName(student.getName())
                            .grade(student.getGrade())
                            .school(student.getSchool())
                            .submitted(submission != null)
                            .submissionId(submission != null ? submission.getId() : null)
                            .errorCauses(submission != null ? ErrorCausesDto.from(submission) : null)
                            .score(submission != null ? submission.getTotalScore() : null)
                            .pendingEssayCount(submission != null
                                    ? studentSubmissionRepository.countPendingEssays(submission.getId()).intValue()
                                    : null)
                            .submittedAt(submission != null ? submission.getSubmittedAt() : null)
                            .build();
                })
                .collect(Collectors.toList());
    }
    
    public List<TestQuestionDto> getTestQuestions(Long testId) {
        Test testForAuth = testRepository.findById(testId)
                .orElseThrow(() -> new RuntimeException("Test not found"));
        authorizationService.assertCanAccessTest(testForAuth);

        List<TestQuestion> questions = testQuestionRepository.findByTestIdOrderByNumber(testId);
        TenantContext.Context ctx = TenantContext.current();
        boolean includeAnswer = ctx != null && ctx.role() != null;
        return questions.stream()
                .map(question -> TestQuestionDto.from(question, includeAnswer))
                .collect(Collectors.toList());
    }

    /**
     * 교재 문제들을 시험 문항으로 일괄 추가. 답/배점/출제형식은 교재에서 복사(스냅샷)하고,
     * textbook_problem_id FK를 채워서 라이브 메타데이터(주제/해설영상) 조회 경로를 남긴다.
     */
    public List<TestQuestionDto> addQuestionsFromTextbook(Long testId, List<FromTextbookItem> items) {
        Test test = testRepository.findByIdForQuestionWrite(testId)
                .orElseThrow(() -> new RuntimeException("Test not found"));
        authorizationService.assertCanAccessTest(test);
        assertNotPdfStructure(testId);

        TenantContext.Context ctx = TenantContext.current();
        Long teacherId = ctx != null ? ctx.teacherId() : null;
        if (teacherId == null) {
            throw new ForbiddenException("선생님 권한이 필요합니다");
        }

        List<TestQuestionDto> result = new ArrayList<>();
        for (FromTextbookItem item : items) {
            TextbookProblem tp = textbookProblemRepository.findById(item.textbookProblemId())
                    .orElseThrow(() -> new ForbiddenException("교재 문제를 찾을 수 없습니다"));
            if (tp.getTextbook() == null || !teacherId.equals(tp.getTextbook().getOwnerTeacherId())) {
                throw new ForbiddenException("본인의 교재 문제만 출제할 수 있습니다");
            }

            TestQuestion q = TestQuestion.builder()
                    .test(test)
                    .number(item.number())
                    .answer(tp.getAnswer())
                    .multipleAnswers(false)
                    .points(item.points())
                    .questionType(tp.getQuestionType() != null ? tp.getQuestionType() : QuestionType.SUBJECTIVE)
                    .textbookProblem(tp)
                    .build();
            applyTopic(q, tp.getTopic());
            q = testQuestionRepository.save(q);
            result.add(TestQuestionDto.from(q));
        }
        return result;
    }

    public record FromTextbookItem(Long textbookProblemId, Integer number, Double points) {}

    public TestQuestionDto addQuestion(Long testId, TestQuestionDto dto) {
        Test test = testRepository.findByIdForQuestionWrite(testId)
                .orElseThrow(() -> new RuntimeException("Test not found"));
        authorizationService.assertCanAccessTest(test);
        assertNotPdfStructure(testId);

        QuestionType questionType = dto.getQuestionType() != null ? dto.getQuestionType() : QuestionType.SUBJECTIVE;
        boolean multipleAnswers = questionType == QuestionType.OBJECTIVE
                && Boolean.TRUE.equals(dto.getMultipleAnswers());

        TestQuestion question = TestQuestion.builder()
                .test(test)
                .number(dto.getNumber())
                .answer(TestAnswerMatcher.canonicalize(dto.getAnswer(), multipleAnswers))
                .multipleAnswers(multipleAnswers)
                .points(dto.getPoints())
                .questionType(questionType)
                .build();

        applyTopic(question, dto.getTopic());

        question = testQuestionRepository.save(question);
        return TestQuestionDto.from(question);
    }

    public List<TestDto> getUnattachedTests(Long academyId, Long classId) {
        return testRepository.findUnattachedByAcademyIdAndClassId(academyId, classId)
                .stream()
                .map(TestDto::from)
                .collect(Collectors.toList());
    }

    private void assertNotPdfStructure(Long testId) {
        if (examPdfImportRepository.existsByTestId(testId)) {
            throw new IllegalArgumentException("PDF 시험의 문항과 원본 연결은 보존됩니다. 새 시험으로 등록해 주세요.");
        }
    }

    private static String effectiveTopic(TestQuestion question) {
        return question.getTopic();
    }

    private static void applyTopic(TestQuestion question, String rawTopic) {
        String[] levels = TopicNormalizer.parse(rawTopic);
        question.setTopic(TopicNormalizer.format(levels));
        question.setTopicL1(TopicNormalizer.levelAt(levels, 1));
        question.setTopicL2(TopicNormalizer.levelAt(levels, 2));
        question.setTopicL3(TopicNormalizer.levelAt(levels, 3));
        question.setTopicL4(TopicNormalizer.levelAt(levels, 4));
        question.setTopicL5(TopicNormalizer.levelAt(levels, 5));
    }
}
