package com.example.config.security;

import com.example.entity.AccountStatus;
import com.example.entity.StudentStatus;
import com.example.entity.TeacherAcademyRole;
import com.example.repository.AccountRepository;
import com.example.repository.GuardianAccountLifecycleRepository;
import com.example.repository.StudentRepository;
import com.example.service.RememberMeService;
import com.example.service.StudentReconsentService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RequiredArgsConstructor
public class SessionAuthenticationFilter extends OncePerRequestFilter {

    private final StudentRepository studentRepository;
    private final AccountRepository accountRepository;
    private final RememberMeService rememberMeService;
    private final StudentReconsentService studentReconsentService;
    private final GuardianAccountLifecycleRepository guardianLifecycles;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        try {
            // Session identity is revalidated on every request, including when Spring
            // restored an existing SecurityContext. Lookups precede tenant filtering.
            TenantContext.clear();
            SecurityContextHolder.clearContext();
            HttpSession session = request.getSession(false);
            if (session != null) {
                Long userId = (Long) session.getAttribute("userId");
                String userRole = (String) session.getAttribute("userRole");

                if ((userId != null || userRole != null) && !isActiveIdentity(userId, userRole, session)) {
                    clearAuthentication(session);
                    rememberMeService.clear(request, response);
                    filterChain.doFilter(request, response);
                    return;
                }

                if (userId != null && userRole != null) {
                    String effectiveRole = userRole;

                    if ("TEACHER".equals(userRole)) {
                        Long activeAcademyId = (Long) session.getAttribute("activeAcademyId");
                        String activeRoleStr = (String) session.getAttribute("activeRole");
                        if (activeAcademyId != null && activeRoleStr != null) {
                            TeacherAcademyRole activeRole = TeacherAcademyRole.valueOf(activeRoleStr);
                            TenantContext.set(userId, activeAcademyId, activeRole);
                            effectiveRole = activeRoleStr;
                        }
                    } else if ("STUDENT".equals(userRole)) {
                        Long studentAcademyId = (Long) session.getAttribute("studentAcademyId");
                        Long activeStudentClassId =
                                (Long) session.getAttribute("activeStudentClassId");
                        boolean activeStudentClassReadOnly = Boolean.TRUE.equals(
                                session.getAttribute("activeStudentClassReadOnly"));
                        if (studentAcademyId != null) {
                            TenantContext.setStudent(
                                    userId,
                                    studentAcademyId,
                                    activeStudentClassId,
                                    activeStudentClassReadOnly);
                        }
                    }

                    SimpleGrantedAuthority authority = new SimpleGrantedAuthority("ROLE_" + effectiveRole);
                    UsernamePasswordAuthenticationToken authentication =
                            new UsernamePasswordAuthenticationToken(userId, null, List.of(authority));
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                    if ("STUDENT".equals(userRole) && !isConsentFlow(request)
                            && studentReconsentService.required(userId)) {
                        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                        response.setContentType("application/json;charset=UTF-8");
                        new ObjectMapper().writeValue(response.getWriter(), Map.of(
                                "code", "STUDENT_CONSENT_REQUIRED",
                                "message", "변경된 개인정보 수집·이용 내용을 확인하고 동의해 주세요."));
                        return;
                    }
                }
            }

            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private boolean isConsentFlow(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        // Only login/consent/session termination remain accessible while renewal is pending.
        return path.equals("/api/auth/me") || path.equals("/api/auth/logout")
                || path.equals("/api/auth/csrf")
                || path.equals("/api/auth/student-consent")
                || path.equals("/api/auth/student-consent/agree")
                || path.equals("/api/auth/student/login") || path.equals("/api/auth/teacher/login")
                || path.equals("/api/auth/kakao/login") || path.equals("/api/auth/kakao/callback")
                || path.equals("/api/auth/kakao/guardian-invite")
                || path.startsWith("/api/auth/kakao/student-signup/")
                || path.equals("/api/auth/kakao/student-signup")
                || path.startsWith("/api/auth/kakao/guardian-signup/")
                || path.equals("/api/auth/kakao/guardian-signup")
                || path.startsWith("/api/consents/") || path.equals("/actuator/health")
                || path.equals("/error");
    }

    private boolean isActiveIdentity(Long userId, String userRole, HttpSession session) {
        if (userId == null || userRole == null) {
            return false;
        }
        return switch (userRole) {
            case "STUDENT" -> studentRepository.findById(userId)
                    .filter(student -> student.getStatus() == StudentStatus.ACTIVE)
                    .isPresent();
            case "GUARDIAN" -> accountRepository.findById(userId)
                    .filter(account -> account.getStatus() == AccountStatus.ACTIVE)
                    .isPresent() && session.getAttribute("guardianLifecycleId") instanceof Long lifecycleId
                    && guardianLifecycles.isActiveSession(userId, lifecycleId);
            case "TEACHER" -> true;
            default -> false;
        };
    }

    private void clearAuthentication(HttpSession session) {
        // Do not invalidate the whole session: CSRF tokens and an in-progress Kakao
        // signup belong to a new authentication flow and must remain usable.
        for (String name : List.of("userId", "userRole", "userName", "activeAcademyId", "activeRole",
                "guardianLifecycleId",
                "studentAcademyId", "activeStudentClassId", "activeStudentClassReadOnly",
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)) {
            session.removeAttribute(name);
        }
    }
}
