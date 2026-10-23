package com.example.service;

import com.example.dto.StudentClassMembershipDto;
import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.Student;
import com.example.entity.Teacher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthSessionServiceTest {
    @Mock StudentClassEnrollmentService enrollmentService;
    private AuthSessionService service;

    @BeforeEach
    void setUp() {
        service = new AuthSessionService(new StudentClassContextService(enrollmentService));
    }

    @Test
    void studentLoginUsesDefaultMembershipInsteadOfLegacyClassPointer() {
        Academy academy = Academy.builder().id(1L).build();
        Student student = Student.builder().id(4L).name("학생").academy(academy)
                .academyClass(AcademyClass.builder().id(10L).academy(academy).build()).build();
        when(enrollmentService.getDefaultMembership(4L)).thenReturn(StudentClassMembershipDto.builder()
                .classId(20L).academyId(1L).selectable(true).readOnly(false).build());
        MockHttpSession session = previousRoleSession();

        service.bindStudent(session, student);

        assertThat(session.getAttribute("userId")).isEqualTo(4L);
        assertThat(session.getAttribute("userRole")).isEqualTo("STUDENT");
        assertThat(session.getAttribute("studentAcademyId")).isEqualTo(1L);
        assertThat(session.getAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_ID)).isEqualTo(20L);
        assertThat(session.getAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_READ_ONLY)).isEqualTo(false);
        assertThat(session.getAttribute("activeAcademyId")).isNull();
        assertThat(session.getAttribute("activeRole")).isNull();
        assertNoPendingOAuth(session);
        verify(enrollmentService).getDefaultMembership(4L);
    }

    @Test
    void completedDefaultClassKeepsReadOnlyContext() {
        Student student = Student.builder().id(4L).name("학생").academy(Academy.builder().id(1L).build()).build();
        when(enrollmentService.getDefaultMembership(4L)).thenReturn(StudentClassMembershipDto.builder()
                .classId(20L).selectable(true).readOnly(true).build());
        MockHttpSession session = new MockHttpSession();

        service.bindStudent(session, student);

        assertThat(session.getAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_READ_ONLY)).isEqualTo(true);
    }

    @Test
    void studentWithNoSelectableClassDoesNotLeavePartiallyAuthenticatedSession() {
        when(enrollmentService.getDefaultMembership(4L)).thenThrow(new IllegalStateException("선택 가능한 반 소속이 없습니다"));
        MockHttpSession session = previousRoleSession();

        assertThatThrownBy(() -> service.bindStudent(session, Student.builder().id(4L).name("학생").build()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(session.getAttribute("userId")).isNull();
        assertThat(session.getAttribute("userRole")).isNull();
        assertNoStudentOrTeacherContext(session);
        assertNoPendingOAuth(session);
    }

    @Test
    void guardianLoginClearsStudentClassTeacherTenantAndPendingOAuth() {
        MockHttpSession session = previousRoleSession();

        service.bindGuardian(session, 8L, "보호자", 18L);

        assertThat(session.getAttribute("userRole")).isEqualTo("GUARDIAN");
        assertThat(session.getAttribute("userId")).isEqualTo(8L);
        assertThat(session.getAttribute("guardianLifecycleId")).isEqualTo(18L);
        assertNoStudentOrTeacherContext(session);
        assertNoPendingOAuth(session);
    }

    @Test
    void teacherLoginClearsStudentClassAndPendingOAuth() {
        MockHttpSession session = previousRoleSession();

        service.bindTeacher(session, Teacher.builder().id(7L).name("교사").build());

        assertThat(session.getAttribute("userRole")).isEqualTo("TEACHER");
        assertThat(session.getAttribute("userId")).isEqualTo(7L);
        assertNoStudentOrTeacherContext(session);
        assertNoPendingOAuth(session);
    }

    private MockHttpSession previousRoleSession() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", 99L);
        session.setAttribute("userRole", "STUDENT");
        session.setAttribute("studentAcademyId", 99L);
        session.setAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_ID, 99L);
        session.setAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_READ_ONLY, true);
        session.setAttribute("activeAcademyId", 99L);
        session.setAttribute("activeRole", "ACADEMY_ADMIN");
        session.setAttribute("kakaoOAuthState", "old-state");
        session.setAttribute("kakaoStudentSignupSubject", "old-student");
        session.setAttribute("kakaoGuardianSignupSubject", "old-guardian");
        return session;
    }

    private void assertNoStudentOrTeacherContext(MockHttpSession session) {
        assertThat(session.getAttribute("studentAcademyId")).isNull();
        assertThat(session.getAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_ID)).isNull();
        assertThat(session.getAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_READ_ONLY)).isNull();
        assertThat(session.getAttribute("activeAcademyId")).isNull();
        assertThat(session.getAttribute("activeRole")).isNull();
    }

    private void assertNoPendingOAuth(MockHttpSession session) {
        assertThat(session.getAttribute("kakaoOAuthState")).isNull();
        assertThat(session.getAttribute("kakaoStudentSignupSubject")).isNull();
        assertThat(session.getAttribute("kakaoGuardianSignupSubject")).isNull();
    }
}
