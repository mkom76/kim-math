package com.example.service.kakao;

import com.example.config.KakaoAuthProperties;
import com.example.entity.*;
import com.example.repository.*;
import com.example.service.AuthSessionService;
import com.example.service.GuardianLifecycleService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;

@Service
public class KakaoAuthService {
    private static final String STATE = "kakaoOAuthState";
    private static final String NONCE = "kakaoOAuthNonce";
    private static final String FLOW = "kakaoOAuthFlow";
    private static final String STARTED_AT = "kakaoOAuthStartedAt";
    private static final String TEACHER_ID = "kakaoOAuthTeacherId";
    private static final String PERSONA = "kakaoOAuthPersona";
    private static final String SIGNUP_SUBJECT = "kakaoStudentSignupSubject";
    private static final String SIGNUP_STARTED_AT = "kakaoStudentSignupStartedAt";
    private static final String GUARDIAN_INVITE = "kakaoOAuthGuardianInvite";
    private static final String GUARDIAN_SIGNUP_SUBJECT = "kakaoGuardianSignupSubject";
    private static final String GUARDIAN_SIGNUP_INVITE = "kakaoGuardianSignupInvite";
    private static final String GUARDIAN_SIGNUP_STARTED_AT = "kakaoGuardianSignupStartedAt";
    private static final String GUARDIAN_SIGNUP_FAILURES = "kakaoGuardianSignupFailures";
    private static final Duration FLOW_TTL = Duration.ofMinutes(10);

    private final KakaoAuthProperties properties;
    private final KakaoTokenClient tokenClient;
    private final KakaoIdTokenVerifier idTokenVerifier;
    private final AccountRepository accountRepository;
    private final OAuthIdentityRepository identityRepository;
    private final AccountPersonaGrantRepository personaRepository;
    private final TeacherRepository teacherRepository;
    private final StudentRepository studentRepository;
    private final TeacherAcademyRepository membershipRepository;
    private final StudentGuardianLinkRepository guardianLinkRepository;
    private final AuthSessionService authSessionService;
    private final KakaoUnlinkService kakaoUnlinkService;
    private final GuardianLifecycleService guardianLifecycleService;
    private final SecureRandom secureRandom = new SecureRandom();

    public KakaoAuthService(KakaoAuthProperties properties,
                            KakaoTokenClient tokenClient,
                            KakaoIdTokenVerifier idTokenVerifier,
                            AccountRepository accountRepository,
                            OAuthIdentityRepository identityRepository,
                            AccountPersonaGrantRepository personaRepository,
                            TeacherRepository teacherRepository,
                            StudentRepository studentRepository,
                            TeacherAcademyRepository membershipRepository,
                            StudentGuardianLinkRepository guardianLinkRepository,
                            AuthSessionService authSessionService,
                            KakaoUnlinkService kakaoUnlinkService,
                            GuardianLifecycleService guardianLifecycleService) {
        this.properties = properties;
        this.tokenClient = tokenClient;
        this.idTokenVerifier = idTokenVerifier;
        this.accountRepository = accountRepository;
        this.identityRepository = identityRepository;
        this.personaRepository = personaRepository;
        this.teacherRepository = teacherRepository;
        this.studentRepository = studentRepository;
        this.membershipRepository = membershipRepository;
        this.guardianLinkRepository = guardianLinkRepository;
        this.authSessionService = authSessionService;
        this.kakaoUnlinkService = kakaoUnlinkService;
        this.guardianLifecycleService = guardianLifecycleService;
    }

    public String startLogin(HttpServletRequest request) {
        return startLogin(request, "TEACHER");
    }

    public String startLogin(HttpServletRequest request, String persona) {
        return startLogin(request, persona, null);
    }

    public String startLogin(HttpServletRequest request, String persona, String guardianInvite) {
        String normalized = switch (persona == null ? "" : persona.toUpperCase()) {
            case "STUDENT" -> "STUDENT";
            case "GUARDIAN" -> "GUARDIAN";
            default -> "TEACHER";
        };
        return start(request, "LOGIN", null, normalized, guardianInvite);
    }

    public String startTeacherLink(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null || !"TEACHER".equals(session.getAttribute("userRole"))
                || !(session.getAttribute("userId") instanceof Long teacherId)) {
            throw new KakaoAuthException("AUTH_REQUIRED", "교사 로그인이 필요합니다.");
        }
        return start(request, "LINK_TEACHER", teacherId, "TEACHER", null);
    }

    private String start(HttpServletRequest request, String flow, Long teacherId, String persona, String guardianInvite) {
        assertConfigured();
        String state = randomValue();
        String nonce = randomValue();
        HttpSession session = request.getSession(true);
        String invitation = guardianInvite;
        if ("GUARDIAN".equals(persona) && (invitation == null || invitation.isBlank())) {
            invitation = (String) session.getAttribute(GUARDIAN_INVITE);
        }
        if ("LOGIN".equals(flow)) {
            // A role switch must not carry the old tenant into the callback request.
            authSessionService.clearAuthenticationContext(session);
        } else {
            // Teacher linking still needs the authenticated teacher in the callback.
            clearPendingStudentSignup(session);
            clearPendingGuardianSignup(session);
        }
        session.setAttribute(STATE, state);
        session.setAttribute(NONCE, nonce);
        session.setAttribute(FLOW, flow);
        session.setAttribute(PERSONA, persona);
        if ("GUARDIAN".equals(persona)) {
            if (invitation != null && !invitation.isBlank() && invitation.length() <= 128) {
                session.setAttribute(GUARDIAN_INVITE, invitation);
            } else {
                session.removeAttribute(GUARDIAN_INVITE);
            }
        } else {
            session.removeAttribute(GUARDIAN_INVITE);
        }
        session.setAttribute(STARTED_AT, Instant.now().toEpochMilli());
        if (teacherId != null) session.setAttribute(TEACHER_ID, teacherId);
        else session.removeAttribute(TEACHER_ID);

        return UriComponentsBuilder.fromUriString(properties.getAuthorizeUri())
                .queryParam("client_id", properties.getClientId())
                .queryParam("redirect_uri", properties.getRedirectUri())
                .queryParam("response_type", "code")
                .queryParam("state", state)
                .queryParam("nonce", nonce)
                .build().encode().toUriString();
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public String complete(HttpServletRequest request, String code, String returnedState) {
        assertConfigured();
        HttpSession session = request.getSession(false);
        PendingFlow pending = consumeAndValidate(session, returnedState);
        String subject = idTokenVerifier.verifyAndGetSubject(tokenClient.exchange(code).idToken(), pending.nonce());
        kakaoUnlinkService.assertNotPending(subject);
        if ("LINK_TEACHER".equals(pending.flow())) {
            linkTeacher(request, pending.teacherId(), subject);
            return frontendUrl("/settings?kakao=linked");
        }
        if ("STUDENT".equals(pending.persona())) {
            if (!loginStudentIfLinked(request, subject)) {
                prepareStudentSignup(authSessionService.startAuthenticatedSession(request), subject);
                return frontendUrl("/signup/student");
            }
            return frontendUrl("/student/dashboard");
        }
        if ("GUARDIAN".equals(pending.persona())) {
            // A new invitation must be verified and consented to even by an existing guardian.
            if (pending.guardianInvite() != null && !pending.guardianInvite().isBlank()) {
                prepareGuardianSignup(authSessionService.startAuthenticatedSession(request), subject, pending.guardianInvite());
                return frontendUrl("/signup/guardian");
            }
            if (!loginGuardianIfLinked(request, subject)) {
                throw new KakaoAuthException("GUARDIAN_INVITE_REQUIRED", "선생님이 보낸 보호자 초대 링크가 필요합니다.");
            }
            return frontendUrl("/guardian");
        }
        loginTeacher(request, subject);
        return frontendUrl("/");
    }

    public String cancel(HttpServletRequest request) {
        clearPending(request.getSession(false));
        clearPendingStudentSignup(request.getSession(false));
        clearPendingGuardianSignup(request.getSession(false));
        return frontendUrl("/login?kakao=cancelled");
    }

    @Transactional(readOnly = true)
    public boolean isTeacherLinked(Long teacherId) {
        return teacherRepository.findById(teacherId)
                .map(Teacher::getAccountId)
                .flatMap(accountId -> identityRepository.findByAccount_IdAndProvider(accountId, OAuthProvider.KAKAO))
                .isPresent();
    }

    public String requirePendingStudentSubject(HttpSession session) {
        if (session == null) throw new KakaoAuthException("KAKAO_SIGNUP_EXPIRED", "카카오 가입 요청이 만료되었습니다.");
        String subject = (String) session.getAttribute(SIGNUP_SUBJECT);
        Long startedAt = (Long) session.getAttribute(SIGNUP_STARTED_AT);
        if (subject == null || startedAt == null
                || Duration.between(Instant.ofEpochMilli(startedAt), Instant.now()).compareTo(FLOW_TTL) > 0) {
            clearPendingStudentSignup(session);
            throw new KakaoAuthException("KAKAO_SIGNUP_EXPIRED", "카카오 가입 요청이 만료되었습니다.");
        }
        kakaoUnlinkService.assertNotPending(subject);
        return subject;
    }

    public void clearPendingStudentSignup(HttpSession session) {
        if (session == null) return;
        session.removeAttribute(SIGNUP_SUBJECT);
        session.removeAttribute(SIGNUP_STARTED_AT);
    }

    public PendingGuardianSignup requirePendingGuardianSignup(HttpSession session) {
        if (session == null) throw guardianSignupExpired();
        String subject = (String) session.getAttribute(GUARDIAN_SIGNUP_SUBJECT);
        String invite = (String) session.getAttribute(GUARDIAN_SIGNUP_INVITE);
        Long startedAt = (Long) session.getAttribute(GUARDIAN_SIGNUP_STARTED_AT);
        if (subject == null || invite == null || startedAt == null
                || Duration.between(Instant.ofEpochMilli(startedAt), Instant.now()).compareTo(FLOW_TTL) > 0) {
            clearPendingGuardianSignup(session);
            throw guardianSignupExpired();
        }
        kakaoUnlinkService.assertNotPending(subject);
        return new PendingGuardianSignup(subject, invite);
    }

    public void acceptGuardianInvitation(HttpSession session, String invitation) {
        if (invitation == null || invitation.isBlank() || invitation.length() > 128) {
            throw new KakaoAuthException("GUARDIAN_INVITATION_INVALID", "유효하지 않은 보호자 초대입니다.");
        }
        session.setAttribute(GUARDIAN_INVITE, invitation);
    }

    public void recordGuardianSignupFailure(HttpSession session) {
        int failures = session.getAttribute(GUARDIAN_SIGNUP_FAILURES) instanceof Integer value ? value + 1 : 1;
        if (failures >= 5) clearPendingGuardianSignup(session);
        else session.setAttribute(GUARDIAN_SIGNUP_FAILURES, failures);
    }

    public void clearPendingGuardianSignup(HttpSession session) {
        if (session == null) return;
        session.removeAttribute(GUARDIAN_SIGNUP_SUBJECT);
        session.removeAttribute(GUARDIAN_SIGNUP_INVITE);
        session.removeAttribute(GUARDIAN_SIGNUP_STARTED_AT);
        session.removeAttribute(GUARDIAN_SIGNUP_FAILURES);
    }

    private void linkTeacher(HttpServletRequest request, Long teacherId, String subject) {
        HttpSession current = request.getSession(false);
        if (teacherId == null || current == null
                || !"TEACHER".equals(current.getAttribute("userRole"))
                || !teacherId.equals(current.getAttribute("userId"))) {
            throw new KakaoAuthException("SESSION_CHANGED", "교사 로그인 상태가 변경되었습니다.");
        }
        Teacher teacher = teacherRepository.findLockedById(teacherId)
                .orElseThrow(() -> new KakaoAuthException("TEACHER_NOT_FOUND", "교사 계정을 찾을 수 없습니다."));

        OAuthIdentity identity = identityRepository
                .findByProviderAndProviderSubject(OAuthProvider.KAKAO, subject).orElse(null);
        Account account;
        if (identity != null) {
            account = accountRepository.findLockedById(identity.getAccount().getId())
                    .orElseThrow(() -> new KakaoAuthException("ACCOUNT_NOT_FOUND", "연결 계정이 삭제되었습니다. 로그인부터 다시 시작해 주세요."));
        } else if (teacher.getAccountId() != null) {
            if (identityRepository.findByAccount_IdAndProvider(teacher.getAccountId(), OAuthProvider.KAKAO).isPresent()) {
                throw new KakaoAuthException("TEACHER_ALREADY_LINKED", "이미 다른 카카오 계정에 연결된 교사입니다.");
            }
            account = accountRepository.findLockedById(teacher.getAccountId())
                    .orElseThrow(() -> new KakaoAuthException("ACCOUNT_NOT_FOUND", "연결 계정을 찾을 수 없습니다."));
            identity = OAuthIdentity.builder().account(account).provider(OAuthProvider.KAKAO)
                    .providerSubject(subject).build();
        } else {
            account = accountRepository.save(Account.builder().build());
            identity = OAuthIdentity.builder().account(account).provider(OAuthProvider.KAKAO)
                    .providerSubject(subject).build();
        }

        kakaoUnlinkService.assertNotPending(subject);
        teacherRepository.findByAccountId(account.getId())
                .filter(other -> !other.getId().equals(teacherId))
                .ifPresent(other -> { throw new KakaoAuthException("KAKAO_ALREADY_LINKED", "다른 교사 계정에 연결된 카카오 계정입니다."); });
        if (teacher.getAccountId() != null && !teacher.getAccountId().equals(account.getId())) {
            throw new KakaoAuthException("TEACHER_ALREADY_LINKED", "이 교사는 다른 로그인 계정에 연결되어 있습니다.");
        }
        assertActive(account);

        teacher.setAccountId(account.getId());
        teacherRepository.save(teacher);
        if (!personaRepository.existsByAccount_IdAndPersona(account.getId(), AccountPersona.STAFF)) {
            personaRepository.save(AccountPersonaGrant.builder().account(account).persona(AccountPersona.STAFF).build());
        }
        LocalDateTime now = LocalDateTime.now();
        account.setLastLoginAt(now);
        identity.setLastUsedAt(now);
        accountRepository.save(account);
        identityRepository.save(identity);

        HttpSession authenticated = authSessionService.startAuthenticatedSession(request);
        authSessionService.bindTeacher(authenticated, teacher);
    }

    private void loginTeacher(HttpServletRequest request, String subject) {
        OAuthIdentity identity = identityRepository
                .findByProviderAndProviderSubject(OAuthProvider.KAKAO, subject)
                .orElseThrow(() -> new KakaoAuthException("KAKAO_NOT_LINKED", "먼저 PIN으로 로그인한 뒤 설정에서 카카오 계정을 연결해 주세요."));
        Account account = identity.getAccount();
        assertActive(account);
        Teacher teacher = teacherRepository.findByAccountId(account.getId())
                .orElseThrow(() -> new KakaoAuthException("TEACHER_NOT_LINKED", "연결된 교사 계정이 없습니다."));
        if (membershipRepository.findByTeacherId(teacher.getId()).isEmpty()) {
            throw new KakaoAuthException("MEMBERSHIP_REQUIRED", "소속 학원이 없는 교사 계정입니다.");
        }

        LocalDateTime now = LocalDateTime.now();
        account.setLastLoginAt(now);
        identity.setLastUsedAt(now);
        accountRepository.save(account);
        identityRepository.save(identity);
        HttpSession authenticated = authSessionService.startAuthenticatedSession(request);
        authSessionService.bindTeacher(authenticated, teacher);
    }

    private boolean loginStudentIfLinked(HttpServletRequest request, String subject) {
        OAuthIdentity identity = identityRepository
                .findByProviderAndProviderSubject(OAuthProvider.KAKAO, subject).orElse(null);
        if (identity == null) return false;
        Account account = identity.getAccount();
        assertActive(account);
        Student student = studentRepository.findLockedByAccountId(account.getId()).orElse(null);
        if (student == null) return false;
        if (student.getStatus() != StudentStatus.ACTIVE) {
            throw new KakaoAuthException("STUDENT_INACTIVE", "이용할 수 없는 학생 계정입니다.");
        }
        LocalDateTime now = LocalDateTime.now();
        account.setLastLoginAt(now);
        identity.setLastUsedAt(now);
        student.setLastLoginAt(now);
        accountRepository.save(account);
        identityRepository.save(identity);
        studentRepository.save(student);
        authSessionService.bindStudent(authSessionService.startAuthenticatedSession(request), student);
        return true;
    }

    private boolean loginGuardianIfLinked(HttpServletRequest request, String subject) {
        OAuthIdentity identity = identityRepository
                .findByProviderAndProviderSubject(OAuthProvider.KAKAO, subject).orElse(null);
        if (identity == null) return false;
        Account account = accountRepository.findLockedById(identity.getAccount().getId())
                .orElseThrow(() -> new KakaoAuthException("ACCOUNT_NOT_FOUND", "연결 계정을 찾을 수 없습니다."));
        assertActive(account);
        if (!personaRepository.existsByAccount_IdAndPersona(account.getId(), AccountPersona.GUARDIAN)) return false;
        LocalDateTime now = LocalDateTime.now();
        var lifecycle = guardianLifecycleService.registerUse(account, now);
        account.setLastLoginAt(now);
        identity.setLastUsedAt(now);
        accountRepository.save(account);
        identityRepository.save(identity);
        String displayName = guardianLinkRepository
                .findByGuardianAccountIdAndStatus(account.getId(), GuardianLinkStatus.ACTIVE).stream()
                .findFirst().flatMap(link -> studentRepository.findById(link.getStudentId()))
                .map(Student::getParentName).orElse("보호자");
        authSessionService.bindGuardian(authSessionService.startAuthenticatedSession(request), account.getId(), displayName,
                lifecycle.getId());
        return true;
    }

    private void prepareStudentSignup(HttpSession session, String subject) {
        authSessionService.clearAuthenticationContext(session);
        session.setAttribute(SIGNUP_SUBJECT, subject);
        session.setAttribute(SIGNUP_STARTED_AT, Instant.now().toEpochMilli());
    }

    private void prepareGuardianSignup(HttpSession session, String subject, String invitation) {
        authSessionService.clearAuthenticationContext(session);
        session.setAttribute(GUARDIAN_SIGNUP_SUBJECT, subject);
        session.setAttribute(GUARDIAN_SIGNUP_INVITE, invitation);
        session.setAttribute(GUARDIAN_SIGNUP_STARTED_AT, Instant.now().toEpochMilli());
        session.setAttribute(GUARDIAN_SIGNUP_FAILURES, 0);
    }

    private PendingFlow consumeAndValidate(HttpSession session, String returnedState) {
        if (session == null) throw invalidState();
        String expectedState = (String) session.getAttribute(STATE);
        String nonce = (String) session.getAttribute(NONCE);
        String flow = (String) session.getAttribute(FLOW);
        String persona = (String) session.getAttribute(PERSONA);
        Long startedAt = (Long) session.getAttribute(STARTED_AT);
        Long teacherId = (Long) session.getAttribute(TEACHER_ID);
        String guardianInvite = (String) session.getAttribute(GUARDIAN_INVITE);
        clearPending(session);

        if (expectedState == null || returnedState == null || nonce == null || flow == null || startedAt == null
                || !MessageDigest.isEqual(expectedState.getBytes(StandardCharsets.UTF_8), returnedState.getBytes(StandardCharsets.UTF_8))
                || Duration.between(Instant.ofEpochMilli(startedAt), Instant.now()).compareTo(FLOW_TTL) > 0) {
            throw invalidState();
        }
        return new PendingFlow(flow, nonce, teacherId, persona == null ? "TEACHER" : persona, guardianInvite);
    }

    private void clearPending(HttpSession session) {
        if (session == null) return;
        session.removeAttribute(STATE);
        session.removeAttribute(NONCE);
        session.removeAttribute(FLOW);
        session.removeAttribute(PERSONA);
        session.removeAttribute(STARTED_AT);
        session.removeAttribute(TEACHER_ID);
        session.removeAttribute(GUARDIAN_INVITE);
    }

    private void assertConfigured() {
        if (!properties.isConfigured()) {
            throw new KakaoAuthException("KAKAO_NOT_CONFIGURED", "카카오 로그인 환경변수가 설정되지 않았습니다.");
        }
    }

    private void assertActive(Account account) {
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new KakaoAuthException("ACCOUNT_INACTIVE", "사용할 수 없는 계정입니다.");
        }
    }

    private KakaoAuthException invalidState() {
        return new KakaoAuthException("KAKAO_STATE_INVALID", "카카오 로그인 요청이 만료되었거나 올바르지 않습니다.");
    }

    private KakaoAuthException guardianSignupExpired() {
        return new KakaoAuthException("GUARDIAN_SIGNUP_EXPIRED", "보호자 가입 요청이 만료되었습니다. 초대 링크부터 다시 시작해 주세요.");
    }

    private String randomValue() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String frontendUrl(String path) {
        return properties.getFrontendBaseUrl().replaceAll("/+$", "") + path;
    }

    private record PendingFlow(String flow, String nonce, Long teacherId, String persona, String guardianInvite) {}
    public record PendingGuardianSignup(String subject, String invitation) {}
}
