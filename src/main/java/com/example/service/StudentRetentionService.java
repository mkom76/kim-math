package com.example.service;

import com.example.dto.StudentDto;
import com.example.entity.Student;
import com.example.entity.StudentClassEnrollmentStatus;
import com.example.exception.ForbiddenException;
import com.example.repository.StudentClassEnrollmentRepository;
import com.example.repository.StudentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
@Transactional
public class StudentRetentionService {
    private final StudentRepository studentRepository;
    private final StudentClassEnrollmentRepository enrollmentRepository;
    private final AuthorizationService authorizationService;

    public StudentDto withdraw(Long studentId, Long confirmationStudentId) {
        Student student = requireStudent(studentId, confirmationStudentId);
        var enrollments = enrollmentRepository.findByStudentIdOrderByStartedAtDescIdDesc(studentId);
        boolean hasOngoing = enrollments.stream().anyMatch(enrollment ->
                enrollment.getStatus() == StudentClassEnrollmentStatus.ACTIVE
                        || enrollment.getStatus() == StudentClassEnrollmentStatus.SCHEDULED);
        if (hasOngoing || (enrollments.isEmpty() && student.getAcademyClass() != null
                && !student.getAcademyClass().isEnded())) {
            throw new IllegalArgumentException("수강 중이거나 예정된 모든 반 소속을 종료한 뒤 최종 퇴원을 확정해주세요");
        }
        // Repeated confirmation must not extend the retention period.
        if (student.getWithdrawnAt() == null) student.setWithdrawnAt(LocalDateTime.now());
        return StudentDto.from(studentRepository.save(student));
    }

    public StudentDto restore(Long studentId, Long confirmationStudentId) {
        Student student = requireStudent(studentId, confirmationStudentId);
        student.setWithdrawnAt(null);
        // Restoring enrollment eligibility is not a fresh consent or permission to log in.
        return StudentDto.from(studentRepository.save(student));
    }

    private Student requireStudent(Long studentId, Long confirmationStudentId) {
        authorizationService.assertIsAcademyAdmin();
        if (!studentId.equals(confirmationStudentId)) {
            throw new IllegalArgumentException("확인한 학생 ID가 일치하지 않습니다");
        }
        Student student = studentRepository.findLockedById(studentId)
                .orElseThrow(() -> new ForbiddenException("학생을 찾을 수 없습니다"));
        authorizationService.assertCanAccessStudent(student);
        return student;
    }
}
