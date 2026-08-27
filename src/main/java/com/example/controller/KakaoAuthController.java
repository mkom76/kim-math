package com.example.controller;

import com.example.config.KakaoAuthProperties;
import com.example.dto.AuthResponse;
import com.example.dto.StudentKakaoSignupRequest;
import com.example.dto.GuardianSignupRequest;
import com.example.service.kakao.KakaoAuthException;
import com.example.service.kakao.KakaoAuthService;
import com.example.service.kakao.StudentKakaoSignupService;
import com.example.service.kakao.GuardianKakaoSignupService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;
import jakarta.validation.Valid;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Map;

@Controller
@RequestMapping("/api/auth/kakao")
public class KakaoAuthController {
    private static final Logger log = LoggerFactory.getLogger(KakaoAuthController.class);
    private final KakaoAuthService kakaoAuthService;
    private final KakaoAuthProperties properties;
    private final StudentKakaoSignupService studentSignupService;
    private final GuardianKakaoSignupService guardianSignupService;

    public KakaoAuthController(KakaoAuthService kakaoAuthService,
                               KakaoAuthProperties properties,
                               StudentKakaoSignupService studentSignupService,
                               GuardianKakaoSignupService guardianSignupService) {
        this.kakaoAuthService = kakaoAuthService;
        this.properties = properties;
        this.studentSignupService = studentSignupService;
        this.guardianSignupService = guardianSignupService;
    }

    @GetMapping("/login")
    public void login(@RequestParam(defaultValue = "teacher") String persona,
                      @RequestParam(required = false) String invite,
                      HttpServletRequest request,
                      HttpServletResponse response) throws IOException {
        response.sendRedirect(kakaoAuthService.startLogin(request, persona, invite));
    }

    @PostMapping("/guardian-invite")
    @ResponseBody
    public ResponseEntity<?> guardianInvitation(@RequestBody Map<String, String> body,
                                                 HttpServletRequest request) {
        try {
            kakaoAuthService.acceptGuardianInvitation(request.getSession(true), body.get("invitation"));
            return ResponseEntity.noContent().build();
        } catch (KakaoAuthException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    @GetMapping("/link")
    @PreAuthorize("hasRole('TEACHER')")
    public void link(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.sendRedirect(kakaoAuthService.startTeacherLink(request));
    }

    @GetMapping("/callback")
    public void callback(@RequestParam(required = false) String code,
                         @RequestParam(required = false) String state,
                         @RequestParam(required = false) String error,
                         HttpServletRequest request,
                         HttpServletResponse response) throws IOException {
        if (error != null || code == null) {
            response.sendRedirect(kakaoAuthService.cancel(request));
            return;
        }
        try {
            response.sendRedirect(kakaoAuthService.complete(request, code, state));
        } catch (KakaoAuthException exception) {
            response.sendRedirect(errorRedirect(exception.getCode()));
        } catch (RuntimeException exception) {
            log.warn("Kakao authentication callback failed", exception);
            response.sendRedirect(errorRedirect("KAKAO_PROVIDER_ERROR"));
        }
    }

    @GetMapping("/status")
    @PreAuthorize("hasRole('TEACHER')")
    public ResponseEntity<Map<String, Boolean>> status(HttpSession session) {
        Object userId = session.getAttribute("userId");
        if (!(userId instanceof Long teacherId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "교사 로그인이 필요합니다.");
        }
        return ResponseEntity.ok(Map.of("linked", kakaoAuthService.isTeacherLinked(teacherId)));
    }

    @GetMapping("/student-signup/status")
    @ResponseBody
    public ResponseEntity<?> studentSignupStatus(HttpSession session) {
        try {
            return ResponseEntity.ok(studentSignupService.status(session));
        } catch (KakaoAuthException exception) {
            return ResponseEntity.status(HttpStatus.GONE).body(Map.of(
                    "code", exception.getCode(),
                    "message", exception.getMessage()));
        }
    }

    @PostMapping("/student-signup")
    @ResponseBody
    public ResponseEntity<?> studentSignup(@Valid @RequestBody StudentKakaoSignupRequest signupRequest,
                                           HttpServletRequest request) {
        try {
            AuthResponse response = studentSignupService.signup(signupRequest, request);
            return ResponseEntity.ok(response);
        } catch (KakaoAuthException exception) {
            HttpStatus status = switch (exception.getCode()) {
                case "STUDENT_CREDENTIAL_INVALID" -> HttpStatus.UNAUTHORIZED;
                case "STUDENT_LOCKED" -> HttpStatus.TOO_MANY_REQUESTS;
                case "KAKAO_SIGNUP_EXPIRED" -> HttpStatus.GONE;
                default -> HttpStatus.BAD_REQUEST;
            };
            return ResponseEntity.status(status).body(Map.of(
                    "code", exception.getCode(),
                    "message", exception.getMessage()));
        }
    }

    @GetMapping("/guardian-signup/status")
    @ResponseBody
    public ResponseEntity<?> guardianSignupStatus(HttpSession session) {
        try {
            return ResponseEntity.ok(guardianSignupService.status(session));
        } catch (KakaoAuthException exception) {
            return ResponseEntity.status(HttpStatus.GONE).body(Map.of(
                    "code", exception.getCode(), "message", exception.getMessage()));
        }
    }

    @PostMapping("/guardian-signup")
    @ResponseBody
    public ResponseEntity<?> guardianSignup(@Valid @RequestBody GuardianSignupRequest signupRequest,
                                            HttpServletRequest request) {
        try {
            return ResponseEntity.ok(guardianSignupService.signup(signupRequest, request));
        } catch (KakaoAuthException exception) {
            HttpStatus status = switch (exception.getCode()) {
                case "GUARDIAN_SIGNUP_EXPIRED", "GUARDIAN_INVITATION_INVALID" -> HttpStatus.GONE;
                case "GUARDIAN_PHONE_INVALID" -> HttpStatus.UNAUTHORIZED;
                default -> HttpStatus.BAD_REQUEST;
            };
            return ResponseEntity.status(status).body(Map.of(
                    "code", exception.getCode(), "message", exception.getMessage()));
        }
    }

    private String frontendUrl(String path) {
        return properties.getFrontendBaseUrl().replaceAll("/+$", "") + path;
    }

    private String errorRedirect(String reason) {
        return UriComponentsBuilder.fromUriString(frontendUrl("/login"))
                .queryParam("kakao", "error")
                .queryParam("reason", reason)
                .build().encode().toUriString();
    }
}
