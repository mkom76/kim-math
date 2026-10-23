package com.example.service;

import com.example.entity.Student;
import com.example.entity.Teacher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collections;

@Service
@RequiredArgsConstructor
public class AuthSessionService {

    private final StudentClassContextService studentClassContextService;

    public HttpSession startAuthenticatedSession(HttpServletRequest request) {
        HttpSession session = request.getSession();
        request.changeSessionId();
        return session;
    }

    public void bindStudent(HttpSession session, Student student) {
        clearAuthenticationContext(session);
        studentClassContextService.initialize(session, student.getId());
        session.setAttribute("userId", student.getId());
        session.setAttribute("userRole", "STUDENT");
        session.setAttribute("userName", student.getName());

        Long academyId = studentAcademyId(student);
        if (academyId != null) {
            session.setAttribute("studentAcademyId", academyId);
        }
    }

    public void bindTeacher(HttpSession session, Teacher teacher) {
        clearAuthenticationContext(session);
        session.setAttribute("userId", teacher.getId());
        session.setAttribute("userRole", "TEACHER");
        session.setAttribute("userName", teacher.getName());
    }

    public void bindGuardian(HttpSession session, Long accountId, String displayName, Long lifecycleId) {
        clearAuthenticationContext(session);
        if (lifecycleId == null) throw new IllegalArgumentException("보호자 계정 보유 정보를 확인할 수 없습니다.");
        session.setAttribute("userId", accountId);
        session.setAttribute("userRole", "GUARDIAN");
        session.setAttribute("guardianLifecycleId", lifecycleId);
        session.setAttribute("userName", displayName == null || displayName.isBlank() ? "보호자" : displayName);
    }

    public void clearAuthenticationContext(HttpSession session) {
        session.removeAttribute("userId");
        session.removeAttribute("userRole");
        session.removeAttribute("userName");
        session.removeAttribute("guardianLifecycleId");
        session.removeAttribute("activeAcademyId");
        session.removeAttribute("activeRole");
        session.removeAttribute("studentAcademyId");
        session.removeAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_ID);
        session.removeAttribute(StudentClassContextService.ACTIVE_STUDENT_CLASS_READ_ONLY);
        Collections.list(session.getAttributeNames()).stream()
                .filter(name -> name.startsWith("kakaoOAuth")
                        || name.startsWith("kakaoStudentSignup")
                        || name.startsWith("kakaoGuardianSignup"))
                .forEach(session::removeAttribute);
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
