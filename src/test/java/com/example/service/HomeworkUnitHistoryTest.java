package com.example.service;

import com.example.dto.HomeworkRound;
import com.example.entity.*;
import com.example.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class HomeworkUnitHistoryTest {
    @Test void excludesFutureOtherClassesAndOtherLessonsOnSameDay() {
        var progress = mock(StudentHomeworkRepository.class);
        var imports = mock(HomeworkPdfImportRepository.class);
        var service = new HomeworkUnitHistory(imports, mock(HomeworkPdfQuestionRepository.class),
                progress, new ObjectMapper());
        var academy = Academy.builder().id(1L).build();
        var clazz = AcademyClass.builder().id(2L).academy(academy).build();
        var other = AcademyClass.builder().id(3L).academy(academy).build();
        var history = new java.util.ArrayList<StudentHomework>();
        for (long id : List.of(1L, 2L, 3L, 4L, 5L)) {
            var lesson = Lesson.builder().id(id).academy(academy).academyClass(id == 5 ? other : clazz)
                    .lessonDate(LocalDate.of(2026, 11, id == 4 ? 2 : id == 5 ? 1 : (int)id)).build();
            history.add(StudentHomework.builder().id(id).lesson(lesson).incorrectCount(1)
                    .homework(Homework.builder().id(id).build()).build());
        }
        when(progress.findByStudentIdAndHomeworkAcademyClassId(9L, 2L)).thenReturn(history);
        assertThat(service.insight(9L, history.get(1).getLesson(), 2L)).isEmpty();
        verify(imports).findByHomeworkIdIn(List.of(2L, 1L));
    }

    @Test void repeatsRequireDifferentRoundsAndTenAttemptsInSameUnit() {
        var a = new HomeworkRound.Part("함수", "역함수", "그래프", 5, 4, List.of("1"));
        var b = new HomeworkRound.Part("함수", "역함수", "합성", 4, 4, List.of("2"));
        var c = new HomeworkRound.Part("다른 단원", "역함수", "합성", 10, 0, List.of("3"));
        var first = new HomeworkRound("공통수학2", null, List.of(a));
        var second = new HomeworkRound("공통수학2", null, List.of(b, c));
        assertThat(HomeworkUnitHistory.context(List.of(first, second))).isEmpty();
        assertThat(HomeworkUnitHistory.context(List.of(first, first))).contains("함수 / 역함수");
        var single = new HomeworkRound("공통수학2", null, List.of(a, a));
        assertThat(HomeworkUnitHistory.context(List.of(single, new HomeworkRound("공통수학2", null, List.of(c))))).isEmpty();
    }
}
