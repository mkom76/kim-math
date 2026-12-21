package com.example.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DailyFeedbackDto {
    public record HomeworkAnalysis(Integer attempted, Integer correct, List<TypeMistakes> types,
                                   List<String> unclassified, List<String> unmatched, boolean incomplete) {}
    public record TypeMistakes(String type, List<String> numbers, Integer attempted, Integer correct) {}

    private Long lessonId;
    private LocalDate lessonDate;
    private HomeworkSummary todayHomework;
    private HomeworkSummary nextHomework;
    private TestFeedback todayTest;
    private String instructorFeedback;
    private String feedbackAuthor;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class HomeworkSummary {
        private HomeworkAnalysis analysis;
        private Long studentHomeworkId;
        private Long lessonId;
        private Long homeworkId;
        private String homeworkTitle;
        private Integer questionCount;
        private Integer incorrectCount; // 오답 개수
        private Integer unsolvedCount; // 안 푼 문제 개수
        private String incorrectQuestions; // 오답 문항번호
        private String unsolvedQuestions; // 안 푼 문항번호
        private String questionedQuestions; // 학생이 질문하고 싶은 문항번호
        private Integer completion; // 0-100
        private LocalDate dueDate;
        private String memo; // 숙제 메모 (유형 정보 등)
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class TestFeedback {
        private Long testId;
        private String testTitle;
        private Integer studentScore;
        private Double classAverage;
        private Integer rank;
        private List<Integer> incorrectQuestions;
        private List<QuestionAccuracy> questionAccuracyRates;
        private List<EssayDetail> essayDetails;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class QuestionAccuracy {
        private Integer questionNumber;
        private Double correctRate;
        private String topic;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class EssayDetail {
        private Integer questionNumber;
        private String topic;
        private Double maxPoints;
        private String studentAnswer;
        private Double earnedPoints;   // null = 미채점
        private String teacherComment; // null = 코멘트 없음
    }
}
