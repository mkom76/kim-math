package com.example.service;

import com.example.entity.Student;
import com.example.entity.Teacher;
import com.example.repository.AcademyClassRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuthSessionService {

    private final AcademyClassRepository academyClassRepository;

    public HttpSession startAuthenticatedSession(HttpServletRequest request) {
        HttpSession session = request.getSession();
        request.changeSessionId();
        return session;
    }

    public void bindStudent(HttpSession session, Student student) {
        session.removeAttribute("activeAcademyId");
        session.removeAttribute("activeRole");
        session.removeAttribute("studentAcademyId");
        session.removeAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_ID);
        session.removeAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_READ_ONLY);
        session.setAttribute("userId", student.getId());
        session.setAttribute("userRole", "STUDENT");
        session.setAttribute("userName", student.getName());

        Long academyId = studentAcademyId(student);
        if (academyId != null) {
            session.setAttribute("studentAcademyId", academyId);
        }
        if (student.getAcademyClass() != null) {
            session.setAttribute(
                    StudentClassContextService.ACTIVE_STUDENT_CLASS_ID,
                    student.getAcademyClass().getId());
            session.setAttribute(
                    StudentClassContextService.ACTIVE_STUDENT_CLASS_READ_ONLY,
                    academyClassRepository.existsByIdAndEndedAtIsNotNull(
                            student.getAcademyClass().getId()));
        }
    }

    public void bindTeacher(HttpSession session, Teacher teacher) {
        session.removeAttribute("activeAcademyId");
        session.removeAttribute("activeRole");
        session.removeAttribute("studentAcademyId");
        session.removeAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_ID);
        session.removeAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_READ_ONLY);
        session.setAttribute("userId", teacher.getId());
        session.setAttribute("userRole", "TEACHER");
        session.setAttribute("userName", teacher.getName());
    }

    public void bindGuardian(HttpSession session, Long accountId, String displayName) {
        session.removeAttribute("activeAcademyId");
        session.removeAttribute("activeRole");
        session.removeAttribute("studentAcademyId");
        session.setAttribute("userId", accountId);
        session.setAttribute("userRole", "GUARDIAN");
        session.setAttribute("userName", displayName == null || displayName.isBlank() ? "보호자" : displayName);
    }

    private Long studentAcademyId(Student student) {
        if (student.getAcademy() != null) {
            return student.getAcademy().getId();
        }
        if (student.getAcademyClass() != null && student.getAcademyClass().getAcademy() != null) {
            return student.getAcademyClass().getAcademy().getId();
        }
        return null;
    }
}
