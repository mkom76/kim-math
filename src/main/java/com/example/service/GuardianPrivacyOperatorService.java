package com.example.service;

import com.example.config.GuardianPrivacyProperties;
import com.example.exception.ForbiddenException;
import com.example.repository.TeacherRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.Set;

@Service
@RequiredArgsConstructor
public class GuardianPrivacyOperatorService {
    private static final Set<String> TEACHER_AUTHORITIES = Set.of(
            "ROLE_TEACHER", "ROLE_ACADEMY_ADMIN", "ROLE_ASSISTANT");
    private final GuardianPrivacyProperties properties;
    private final TeacherRepository teachers;

    public boolean isOperator() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof Long teacherId
                && authentication.getAuthorities().stream()
                    .anyMatch(authority -> TEACHER_AUTHORITIES.contains(authority.getAuthority()))
                && isOperatorTeacher(teacherId);
    }

    /** Login responses may advertise this only after that teacher identity was authenticated. */
    public boolean isOperatorTeacher(Long teacherId) {
        return teacherId != null && properties.getOperatorTeacherIds() != null
                && properties.getOperatorTeacherIds().contains(teacherId) && teachers.existsById(teacherId);
    }

    public void assertOperator() {
        if (!isOperator()) {
            throw new ForbiddenException("지정된 서비스 운영자만 보호자 계정을 관리할 수 있습니다");
        }
    }
}
