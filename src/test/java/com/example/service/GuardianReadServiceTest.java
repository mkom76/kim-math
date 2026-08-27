package com.example.service;

import com.example.entity.*;
import com.example.repository.StudentGuardianLinkRepository;
import com.example.repository.StudentHomeworkRepository;
import com.example.repository.StudentLessonRepository;
import com.example.repository.StudentRepository;
import com.example.repository.StudentSubmissionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GuardianReadServiceTest {
    @Mock StudentGuardianLinkRepository linkRepository;
    @Mock StudentRepository studentRepository;
    @Mock StudentLessonRepository lessonRepository;
    @Mock StudentHomeworkRepository homeworkRepository;
    @Mock StudentSubmissionRepository submissionRepository;
    private GuardianReadService service;

    @BeforeEach
    void setUp() {
        service = new GuardianReadService(linkRepository, studentRepository, lessonRepository, homeworkRepository, submissionRepository);
    }

    @Test
    void rejectsStudentWithoutActiveGuardianLink() {
        when(linkRepository.findByGuardianAccountIdAndStudentId(9L, 4L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.overview(9L, 4L))
                .isInstanceOf(SecurityException.class).hasMessageContaining("권한");
        verifyNoInteractions(studentRepository, lessonRepository, homeworkRepository, submissionRepository);
    }

    @Test
    void returnsOnlyExplicitlyLinkedStudentOverview() {
        StudentGuardianLink link = StudentGuardianLink.builder().guardianAccountId(9L).studentId(4L)
                .status(GuardianLinkStatus.ACTIVE).build();
        Student student = Student.builder().id(4L).name("학생").grade("고1").school("학교").build();
        when(linkRepository.findByGuardianAccountIdAndStudentId(9L, 4L)).thenReturn(Optional.of(link));
        when(studentRepository.findById(4L)).thenReturn(Optional.of(student));
        when(lessonRepository.findByStudentIdOrderByLesson_LessonDateDesc(4L)).thenReturn(List.of());
        when(homeworkRepository.findByStudentId(4L)).thenReturn(List.of());
        when(submissionRepository.findByStudentId(4L)).thenReturn(List.of());

        GuardianReadService.GuardianStudentOverview result = service.overview(9L, 4L);

        assertThat(result.student().id()).isEqualTo(4L);
        assertThat(result.student().name()).isEqualTo("학생");
        assertThat(result.lessons()).isEmpty();
        assertThat(result.homeworks()).isEmpty();
        assertThat(result.tests()).isEmpty();
    }
}
