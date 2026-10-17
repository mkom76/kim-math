package com.example.service;

import com.example.dto.StudentUiFeedbackRequest;
import com.example.entity.Student;
import com.example.entity.StudentStatus;
import com.example.repository.DeviceTokenRepository;
import com.example.repository.StudentNotificationRepository;
import com.example.repository.StudentRepository;
import com.example.repository.StudentUiFeedbackRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class StudentPrivacyWriteSerializationTest {
    StudentRepository students = mock(StudentRepository.class);

    @Test
    void lateDeviceRegistrationCannotRecreateDeletedStudentsScalarIdData() {
        DeviceTokenRepository tokens = mock(DeviceTokenRepository.class);
        when(students.findLockedById(4L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> new DeviceTokenService(tokens, students)
                .register(4L, "device", "web", "1"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(students).findLockedById(4L);
        verifyNoInteractions(tokens);
    }

    @Test
    void lateUiFeedbackCannotRecreateDeletedStudentsScalarIdData() {
        StudentUiFeedbackRepository feedback = mock(StudentUiFeedbackRepository.class);
        when(students.findLockedById(4L)).thenReturn(Optional.empty());
        var request = new StudentUiFeedbackRequest("POSITIVE", null, null, "/student/dashboard",
                "v2", 400, "web", "1");
        assertThatThrownBy(() -> new StudentUiFeedbackService(feedback, students).create(4L, request))
                .isInstanceOf(IllegalArgumentException.class);
        verify(students).findLockedById(4L);
        verify(feedback, never()).save(any());
    }

    @Test
    void notificationProducerLocksSortedProfilesAndSkipsDeletedOrRevokedStudents() {
        StudentNotificationRepository notifications = mock(StudentNotificationRepository.class);
        Student active = Student.builder().id(4L).status(StudentStatus.ACTIVE).build();
        Student revoked = Student.builder().id(8L).status(StudentStatus.REVOKED).build();
        when(students.findAllLockedById(List.of(4L, 8L, 9L))).thenReturn(List.of(active, revoked));
        new StudentNotificationService(notifications, students).createForStudents(
                List.of(9L, 4L, 8L, 4L), "GENERAL", "제목", "내용", "/student", null);
        verify(students).findAllLockedById(List.of(4L, 8L, 9L));
        verify(notifications).save(argThat(record -> record.getStudentId().equals(4L)));
        verify(notifications, times(1)).save(any());
    }
}
