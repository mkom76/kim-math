package com.example.service;

import com.example.dto.DailyFeedbackDto.HomeworkSummary;
import com.example.entity.HomeworkPdfQuestion;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class HomeworkFeedbackAnalysisTest {
    private final HomeworkFeedbackAnalysis analysis = new HomeworkFeedbackAnalysis(null, null, new ObjectMapper());

    private HomeworkPdfQuestion row(int position, String number, String id) {
        var q = new HomeworkPdfQuestion();
        q.setPosition(position);
        q.setSourceNumber(number);
        q.setConfirmedTypeId(id);
        q.setTypePathSnapshot("[\"과목\",\"단원\",\"중단원\",\"함수\"]");
        return q;
    }

    @Test void groupsPrintedNumbersAndExcludesUnsolved() {
        var h = HomeworkSummary.builder().questionCount(5).incorrectCount(2).incorrectQuestions("12, 15")
                .unsolvedCount(1).unsolvedQuestions("13").build();
        var rows = List.of(row(1,"11","a"),row(2,"12","a"),row(3,"13","a"),
                row(4,"14","b"),row(5,"15","a"));
        var result = analysis.summarize(h, rows);
        assertThat(result.incomplete()).isFalse();
        assertThat(result.correct()).isEqualTo(2);
        assertThat(result.attempted()).isEqualTo(4);
        assertThat(result.types()).singleElement().satisfies(type -> {
            assertThat(type.numbers()).containsExactly("12","15");
            assertThat(type.attempted()).isEqualTo(3);
            assertThat(type.correct()).isEqualTo(1);
        });
        h.setIncorrectQuestions("12,99");
        var missing = analysis.summarize(h,rows);
        assertThat(missing.unmatched()).containsExactly("99");
        assertThat(missing.types().getFirst().correct()).isNull();
        h.setIncorrectQuestions("12,13");
        assertThat(analysis.summarize(h,rows).incomplete()).isTrue();
    }

    @Test void noGuessForMissingTypeOrUngradedWork() {
        var h = HomeworkSummary.builder().homeworkId(3L).questionCount(2).build();
        assertThat(analysis.analyze(h)).isNull();
        var rows = List.of(row(1,"7",null),row(2,"8","a"));
        h.setIncorrectCount(1);
        h.setIncorrectQuestions("7");
        assertThat(analysis.summarize(h,rows).unclassified()).containsExactly("7");
        h.setIncorrectQuestions(null);
        assertThat(analysis.summarize(h,rows).incomplete()).isTrue();
        h.setIncorrectCount(0);
        h.setUnsolvedCount(2);
        h.setUnsolvedQuestions("7,8");
        assertThat(analysis.summarize(h,rows).attempted()).isZero();
    }
}
