package com.example.service;

import com.example.dto.StudentClassMembershipDto;
import com.example.entity.*;
import com.example.exception.ForbiddenException;
import com.example.repository.AccountRepository;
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
    @Mock AccountRepository accountRepository;
    @Mock StudentGuardianLinkRepository linkRepository;
    @Mock StudentRepository studentRepository;
    @Mock StudentLessonRepository lessonRepository;
    @Mock StudentHomeworkRepository homeworkRepository;
    @Mock StudentSubmissionRepository submissionRepository;
    @Mock StudentClassEnrollmentService enrollmentService;
    @Mock GuardianLifecycleService lifecycleService;
    private GuardianReadService service;

    @BeforeEach
    void setUp() {
        service = new GuardianReadService(accountRepository, linkRepository, studentRepository,
                lessonRepository, homeworkRepository, submissionRepository, enrollmentService, lifecycleService, mock(HomeworkUnitHistory.class));
    }

    @Test
    void rejectsStudentWithoutActiveGuardianLink() {
        activeGuardian();
        when(linkRepository.findByGuardianAccountIdAndStudentId(9L, 4L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.overview(9L, 4L, null))
                .isInstanceOf(SecurityException.class).hasMessageContaining("권한");
        verifyNoInteractions(studentRepository, enrollmentService, lessonRepository, homeworkRepository, submissionRepository);
    }

    @Test
    void returnsOnlyExplicitlyLinkedStudentOverview() {
        activeLinkedStudent();
        when(enrollmentService.getMemberships(4L)).thenReturn(List.of(
                membership(10L, 17L, StudentClassEnrollmentStatus.COMPLETED),
                membership(10L, 20L, StudentClassEnrollmentStatus.ACTIVE)));
        emptyRecords(20L);

        GuardianReadService.GuardianStudentOverview result = service.overview(9L, 4L, null);

        assertThat(result.student().id()).isEqualTo(4L);
        assertThat(result.student().name()).isEqualTo("학생");
        assertThat(result.classes()).extracting(GuardianReadService.GuardianClassSummary::classId)
                .containsExactly(17L, 20L);
        assertThat(result.selectedClassId()).isEqualTo(20L);
        assertThat(result.lessons()).isEmpty();
        assertThat(result.homeworks()).isEmpty();
        assertThat(result.tests()).isEmpty();
        verify(lessonRepository).findByStudentIdAndLessonAcademyClassIdOrderByLesson_LessonDateDesc(4L, 20L);
        verify(homeworkRepository).findByStudentIdAndHomeworkAcademyClassId(4L, 20L);
        verify(submissionRepository).findByStudentIdAndTestAcademyClassId(4L, 20L);
        verify(lessonRepository, never()).findByStudentIdOrderByLesson_LessonDateDesc(any());
        verify(homeworkRepository, never()).findByStudentId(any());
        verify(submissionRepository, never()).findByStudentId(any());
    }

    @Test
    void allowsCompletedClassEvenWhenActiveClassExists() {
        activeLinkedStudent();
        when(enrollmentService.getMemberships(4L)).thenReturn(List.of(
                membership(10L, 20L, StudentClassEnrollmentStatus.ACTIVE),
                membership(10L, 17L, StudentClassEnrollmentStatus.COMPLETED)));
        emptyRecords(17L);

        GuardianReadService.GuardianStudentOverview result = service.overview(9L, 4L, 17L);

        assertThat(result.selectedClassId()).isEqualTo(17L);
        assertThat(result.student().className()).isEqualTo("반17");
        verify(lessonRepository).findByStudentIdAndLessonAcademyClassIdOrderByLesson_LessonDateDesc(4L, 17L);
    }

    @Test
    void defaultsToCompletedClassWhenNoActiveClassRemains() {
        activeLinkedStudent();
        when(enrollmentService.getMemberships(4L)).thenReturn(List.of(
                membership(10L, 17L, StudentClassEnrollmentStatus.COMPLETED)));
        emptyRecords(17L);

        assertThat(service.overview(9L, 4L, null).selectedClassId()).isEqualTo(17L);
    }

    @Test
    void rejectsClassNotInStudentMembershipsBeforeQueryingLearningData() {
        activeLinkedStudent();
        when(enrollmentService.getMemberships(4L)).thenReturn(List.of(
                membership(10L, 20L, StudentClassEnrollmentStatus.ACTIVE)));

        assertThatThrownBy(() -> service.overview(9L, 4L, 99L))
                .isInstanceOf(SecurityException.class).hasMessageContaining("반 열람 권한");
        verifyNoInteractions(lessonRepository, homeworkRepository, submissionRepository);
    }

    @Test
    void rejectsMembershipInDifferentAcademy() {
        activeLinkedStudent();
        when(enrollmentService.getMemberships(4L)).thenReturn(List.of(
                membership(11L, 99L, StudentClassEnrollmentStatus.ACTIVE)));

        assertThatThrownBy(() -> service.overview(9L, 4L, 99L))
                .isInstanceOf(SecurityException.class).hasMessageContaining("반 열람 권한");
        verifyNoInteractions(lessonRepository, homeworkRepository, submissionRepository);
    }

    @Test
    void rejectsRevokedLinkBeforeLoadingStudent() {
        activeGuardian();
        when(linkRepository.findByGuardianAccountIdAndStudentId(9L, 4L)).thenReturn(Optional.of(
                StudentGuardianLink.builder().guardianAccountId(9L).studentId(4L)
                        .status(GuardianLinkStatus.REVOKED).build()));

        assertThatThrownBy(() -> service.overview(9L, 4L, 20L)).isInstanceOf(SecurityException.class);
        verifyNoInteractions(studentRepository, enrollmentService, lessonRepository, homeworkRepository, submissionRepository);
    }

    @Test
    void rejectsStudentAfterConsentWithdrawal() {
        Student student = activeLinkedStudent();
        student.setStatus(StudentStatus.REVOKED);

        assertThatThrownBy(() -> service.overview(9L, 4L, 20L)).isInstanceOf(SecurityException.class);
        verifyNoInteractions(enrollmentService, lessonRepository, homeworkRepository, submissionRepository);
    }

    @Test
    void rejectsSuspendedGuardianBeforeLoadingLinks() {
        when(accountRepository.findById(9L)).thenReturn(Optional.of(
                Account.builder().id(9L).status(AccountStatus.SUSPENDED).build()));

        assertThatThrownBy(() -> service.students(9L)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> service.overview(9L, 4L, 20L)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> service.unlink(9L, 4L, 71L)).isInstanceOf(SecurityException.class);
        verifyNoInteractions(linkRepository, studentRepository, enrollmentService,
                lessonRepository, homeworkRepository, submissionRepository);
    }

    @Test
    void excludesInactiveStudentsFromLinkedStudentList() {
        activeGuardian();
        when(linkRepository.findByGuardianAccountIdAndStatus(9L, GuardianLinkStatus.ACTIVE)).thenReturn(List.of(
                StudentGuardianLink.builder().studentId(4L).build(),
                StudentGuardianLink.builder().studentId(5L).build(),
                StudentGuardianLink.builder().studentId(6L).build()));
        when(studentRepository.findById(4L)).thenReturn(Optional.of(Student.builder().id(4L).name("활성 학생").build()));
        when(studentRepository.findById(5L)).thenReturn(Optional.of(
                Student.builder().id(5L).status(StudentStatus.REVOKED).build()));
        when(studentRepository.findById(6L)).thenReturn(Optional.of(
                Student.builder().id(6L).status(StudentStatus.PENDING_CONSENT).build()));

        assertThat(service.students(9L)).extracting(GuardianReadService.GuardianStudentSummary::id)
                .containsExactly(4L);
    }

    @Test
    void excludesScheduledAndWithdrawnClasses() {
        activeLinkedStudent();
        when(enrollmentService.getMemberships(4L)).thenReturn(List.of(
                membership(10L, 17L, StudentClassEnrollmentStatus.SCHEDULED),
                membership(10L, 18L, StudentClassEnrollmentStatus.WITHDRAWN)));

        GuardianReadService.GuardianStudentOverview overview = service.overview(9L, 4L, null);
        assertThat(overview.classes()).isEmpty();
        assertThat(overview.selectedClassId()).isNull();
        assertThatThrownBy(() -> service.overview(9L, 4L, 18L)).isInstanceOf(SecurityException.class);
        verifyNoInteractions(lessonRepository, homeworkRepository, submissionRepository);
    }

    @Test
    void respectsStudentScoreVisibilityInSelectedClass() {
        Student student = activeLinkedStudent();
        student.setHideScoresFromStudent(true);
        when(enrollmentService.getMemberships(4L)).thenReturn(List.of(
                membership(10L, 20L, StudentClassEnrollmentStatus.ACTIVE)));
        when(lessonRepository.findByStudentIdAndLessonAcademyClassIdOrderByLesson_LessonDateDesc(4L, 20L))
                .thenReturn(List.of());
        when(homeworkRepository.findByStudentIdAndHomeworkAcademyClassId(4L, 20L)).thenReturn(List.of());
        when(submissionRepository.findByStudentIdAndTestAcademyClassId(4L, 20L)).thenReturn(List.of(
                StudentSubmission.builder().test(com.example.entity.Test.builder().title("시험")
                                .academy(student.getAcademy()).build())
                        .totalScore(90).build()));

        assertThat(service.overview(9L, 4L, 20L).tests()).singleElement().satisfies(test -> {
            assertThat(test.scoreVisible()).isFalse();
            assertThat(test.score()).isNull();
        });
    }

    @Test
    void excludesLearningRecordsWhoseAcademyDoesNotMatchStudent() {
        activeLinkedStudent();
        when(enrollmentService.getMemberships(4L)).thenReturn(List.of(
                membership(10L, 20L, StudentClassEnrollmentStatus.ACTIVE)));
        Academy otherAcademy = Academy.builder().id(11L).name("다른 학원").build();
        when(lessonRepository.findByStudentIdAndLessonAcademyClassIdOrderByLesson_LessonDateDesc(4L, 20L))
                .thenReturn(List.of(StudentLesson.builder()
                        .lesson(Lesson.builder().academy(otherAcademy).build()).build()));
        when(homeworkRepository.findByStudentIdAndHomeworkAcademyClassId(4L, 20L)).thenReturn(List.of(
                StudentHomework.builder().homework(Homework.builder().academy(otherAcademy).build()).build()));
        when(submissionRepository.findByStudentIdAndTestAcademyClassId(4L, 20L)).thenReturn(List.of(
                StudentSubmission.builder().test(com.example.entity.Test.builder().academy(otherAcademy).build()).build()));

        GuardianReadService.GuardianStudentOverview result = service.overview(9L, 4L, 20L);

        assertThat(result.lessons()).isEmpty();
        assertThat(result.homeworks()).isEmpty();
        assertThat(result.tests()).isEmpty();
    }

    @Test
    void locksStudentBeforeLoadingLinkToSerializeWithMerge() {
        activeGuardian();
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(Student.builder().id(4L).build()));
        StudentGuardianLink link = StudentGuardianLink.builder().studentId(4L).guardianAccountId(9L)
                .status(GuardianLinkStatus.ACTIVE).build();
        when(linkRepository.findLockedByGuardianAccountIdAndStudentId(9L, 4L)).thenReturn(Optional.of(link));

        service.unlink(9L, 4L, 71L);

        var order = inOrder(studentRepository, lifecycleService, linkRepository);
        order.verify(studentRepository).findLockedById(4L);
        order.verify(lifecycleService).assertCurrent(9L, 71L);
        order.verify(linkRepository).findLockedByGuardianAccountIdAndStudentId(9L, 4L);
        order.verify(linkRepository).saveAndFlush(link);
        verify(lifecycleService).disconnected(eq(List.of(9L)), any(java.time.LocalDateTime.class));
        assertThat(link.getStatus()).isEqualTo(GuardianLinkStatus.REVOKED);
    }

    @Test
    void unlinkDoesNotFollowDeletedSourceStudentToCanonicalStudent() {
        activeGuardian();
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.unlink(9L, 4L, 71L)).isInstanceOf(SecurityException.class);
        verifyNoInteractions(linkRepository);
    }

    @Test
    void delayed_old_guardian_generation_cannot_unlink_a_recreated_roles_student() {
        activeGuardian();
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(Student.builder().id(4L).build()));
        doThrow(new ForbiddenException("보호자 역할이 변경되었습니다"))
                .when(lifecycleService).assertCurrent(9L, 70L);

        assertThatThrownBy(() -> service.unlink(9L, 4L, 70L)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(linkRepository);
        verify(lifecycleService, never()).disconnected(any(), any());
    }

    private void activeGuardian() {
        when(accountRepository.findById(9L)).thenReturn(Optional.of(Account.builder().id(9L).build()));
    }

    private Student activeLinkedStudent() {
        activeGuardian();
        when(linkRepository.findByGuardianAccountIdAndStudentId(9L, 4L)).thenReturn(Optional.of(
                StudentGuardianLink.builder().guardianAccountId(9L).studentId(4L)
                        .status(GuardianLinkStatus.ACTIVE).build()));
        Student student = Student.builder().id(4L).name("학생").grade("고1").school("학교")
                .academy(Academy.builder().id(10L).name("학원").build()).build();
        when(studentRepository.findById(4L)).thenReturn(Optional.of(student));
        return student;
    }

    private StudentClassMembershipDto membership(Long academyId, Long classId, StudentClassEnrollmentStatus status) {
        return StudentClassMembershipDto.builder().classId(classId).className("반" + classId)
                .academyId(academyId).status(status).selectable(status == StudentClassEnrollmentStatus.ACTIVE)
                .readOnly(status != StudentClassEnrollmentStatus.ACTIVE).build();
    }

    private void emptyRecords(Long classId) {
        when(lessonRepository.findByStudentIdAndLessonAcademyClassIdOrderByLesson_LessonDateDesc(4L, classId))
                .thenReturn(List.of());
        when(homeworkRepository.findByStudentIdAndHomeworkAcademyClassId(4L, classId)).thenReturn(List.of());
        when(submissionRepository.findByStudentIdAndTestAcademyClassId(4L, classId)).thenReturn(List.of());
    }
}
