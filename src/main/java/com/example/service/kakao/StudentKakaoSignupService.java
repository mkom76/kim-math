package com.example.service.kakao;

import com.example.config.StudentSignupProperties;
import com.example.dto.AuthResponse;
import com.example.dto.StudentKakaoSignupRequest;
import com.example.entity.*;
import com.example.repository.*;
import com.example.service.AuthSessionService;
import com.example.service.LoginSecurityService;
import com.example.service.PinCredentialService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.time.LocalDateTime;

@Service
public class StudentKakaoSignupService {
    private final KakaoAuthService kakaoAuthService;
    private final StudentSignupProperties properties;
    private final StudentRepository studentRepository;
    private final StudentConsentRepository consentRepository;
    private final AccountRepository accountRepository;
    private final OAuthIdentityRepository identityRepository;
    private final AccountPersonaGrantRepository personaRepository;
    private final PinCredentialService pinCredentialService;
    private final LoginSecurityService loginSecurityService;
    private final AuthSessionService authSessionService;
    private final KakaoUnlinkService kakaoUnlinkService;

    public StudentKakaoSignupService(KakaoAuthService kakaoAuthService,
                                     StudentSignupProperties properties,
                                     StudentRepository studentRepository,
                                     StudentConsentRepository consentRepository,
                                     AccountRepository accountRepository,
                                     OAuthIdentityRepository identityRepository,
                                     AccountPersonaGrantRepository personaRepository,
                                     PinCredentialService pinCredentialService,
                                     LoginSecurityService loginSecurityService,
                                     AuthSessionService authSessionService,
                                     KakaoUnlinkService kakaoUnlinkService) {
        this.kakaoAuthService = kakaoAuthService;
        this.properties = properties;
        this.studentRepository = studentRepository;
        this.consentRepository = consentRepository;
        this.accountRepository = accountRepository;
        this.identityRepository = identityRepository;
        this.personaRepository = personaRepository;
        this.pinCredentialService = pinCredentialService;
        this.loginSecurityService = loginSecurityService;
        this.authSessionService = authSessionService;
        this.kakaoUnlinkService = kakaoUnlinkService;
    }

    public SignupStatus status(HttpSession session) {
        kakaoAuthService.requirePendingStudentSubject(session);
        return new SignupStatus(true, properties.getVersion(), properties.getMinimumAge());
    }

    @Transactional(noRollbackFor = StudentSignupValidationException.class, isolation = Isolation.REPEATABLE_READ)
    public AuthResponse signup(StudentKakaoSignupRequest request, HttpServletRequest http) {
        HttpSession session = http.getSession(false);
        String subject = kakaoAuthService.requirePendingStudentSubject(session);
        if (!request.minimumAgeConfirmed() || !request.privacyConsent()) {
            throw new StudentSignupValidationException("CONSENT_REQUIRED", "필수 확인 및 개인정보 동의가 필요합니다.");
        }
        if (!properties.getVersion().equals(request.consentVersion())) {
            throw new StudentSignupValidationException("CONSENT_VERSION_CHANGED", "동의서가 변경되었습니다. 내용을 다시 확인해 주세요.");
        }

        Student student = studentRepository.findLockedById(request.studentId())
                .orElseThrow(() -> invalidCredential());
        LocalDateTime now = LocalDateTime.now();
        if (loginSecurityService.isLocked(student, now)) {
            throw new StudentSignupValidationException("STUDENT_LOCKED", loginSecurityService.lockMessage(student.getLockedUntil(), now));
        }
        if (!pinCredentialService.verifyStudentPin(student, request.pin())) {
            loginSecurityService.recordFailure(student, now);
            throw invalidCredential();
        }
        if (student.getStatus() == StudentStatus.REVOKED) {
            throw new StudentSignupValidationException("STUDENT_REVOKED", "비활성화된 학생입니다. 학원에 문의해 주세요.");
        }
        kakaoUnlinkService.assertNotPending(subject);

        OAuthIdentity identity = identityRepository
                .findByProviderAndProviderSubject(OAuthProvider.KAKAO, subject).orElse(null);
        Account account;
        if (identity != null) {
            account = accountRepository.findLockedById(identity.getAccount().getId())
                    .orElseThrow(() -> new KakaoAuthException("ACCOUNT_NOT_FOUND", "연결 계정이 삭제되었습니다. 로그인부터 다시 시작해 주세요."));
        } else if (student.getAccountId() != null) {
            if (identityRepository.findByAccount_IdAndProvider(student.getAccountId(), OAuthProvider.KAKAO).isPresent()) {
                throw new KakaoAuthException("STUDENT_ALREADY_LINKED", "이미 다른 카카오 계정에 연결된 학생입니다.");
            }
            account = accountRepository.findLockedById(student.getAccountId())
                    .orElseThrow(() -> new KakaoAuthException("ACCOUNT_NOT_FOUND", "연결 계정을 찾을 수 없습니다."));
            identity = OAuthIdentity.builder().account(account).provider(OAuthProvider.KAKAO)
                    .providerSubject(subject).build();
        } else {
            account = accountRepository.save(Account.builder().build());
            identity = OAuthIdentity.builder().account(account).provider(OAuthProvider.KAKAO)
                    .providerSubject(subject).build();
        }

        // Recheck after a potentially contended Account lock before granting a new role.
        kakaoUnlinkService.assertNotPending(subject);
        studentRepository.findByAccountId(account.getId())
                .filter(other -> !other.getId().equals(student.getId()))
                .ifPresent(other -> { throw new KakaoAuthException("KAKAO_ALREADY_LINKED", "다른 학생에게 연결된 카카오 계정입니다."); });
        if (student.getAccountId() != null && !student.getAccountId().equals(account.getId())) {
            throw new KakaoAuthException("STUDENT_ALREADY_LINKED", "이미 다른 로그인 계정에 연결된 학생입니다.");
        }
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new KakaoAuthException("ACCOUNT_INACTIVE", "사용할 수 없는 계정입니다.");
        }

        student.setAccountId(account.getId());
        student.setStatus(StudentStatus.ACTIVE);
        loginSecurityService.recordSuccess(student, now);
        account.setLastLoginAt(now);
        identity.setLastUsedAt(now);
        studentRepository.save(student);
        accountRepository.save(account);
        identityRepository.save(identity);
        if (!personaRepository.existsByAccount_IdAndPersona(account.getId(), AccountPersona.STUDENT)) {
            personaRepository.save(AccountPersonaGrant.builder().account(account).persona(AccountPersona.STUDENT).build());
        }

        consentRepository.save(StudentConsent.builder()
                .studentId(student.getId())
                .accountId(account.getId())
                .consentVersion(properties.getVersion())
                .consentedAt(now)
                .signerType("STUDENT")
                .consentMethod("KAKAO_SELF_SIGNUP")
                .minimumAgeConfirmed(properties.getMinimumAge())
                .signerIp(clientIp(http))
                .signerUserAgent(truncate(http.getHeader("User-Agent"), 255))
                .build());

        kakaoAuthService.clearPendingStudentSignup(session);
        authSessionService.bindStudent(authSessionService.startAuthenticatedSession(http), student);
        return AuthResponse.builder().userId(student.getId()).name(student.getName())
                .role("STUDENT").message("가입 및 로그인이 완료되었습니다.").build();
    }

    private StudentSignupValidationException invalidCredential() {
        return new StudentSignupValidationException("STUDENT_CREDENTIAL_INVALID", "학생 ID 또는 PIN이 올바르지 않습니다.");
    }

    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        return forwarded == null || forwarded.isBlank()
                ? request.getRemoteAddr() : forwarded.split(",")[0].trim();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    public record SignupStatus(boolean ready, String consentVersion, int minimumAge) {}
}
