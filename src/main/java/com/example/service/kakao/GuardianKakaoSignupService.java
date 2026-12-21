package com.example.service.kakao;

import com.example.config.GuardianSignupProperties;
import com.example.dto.AuthResponse;
import com.example.dto.GuardianSignupRequest;
import com.example.entity.*;
import com.example.repository.*;
import com.example.service.AuthSessionService;
import com.example.service.GuardianInvitationService;
import com.example.service.GuardianLifecycleService;
import com.example.service.StudentBulkService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.time.LocalDateTime;

@Service
public class GuardianKakaoSignupService {
    private final KakaoAuthService kakaoAuthService;
    private final GuardianSignupProperties properties;
    private final GuardianInvitationRepository invitationRepository;
    private final StudentGuardianLinkRepository linkRepository;
    private final StudentRepository studentRepository;
    private final AccountRepository accountRepository;
    private final OAuthIdentityRepository identityRepository;
    private final AccountPersonaGrantRepository personaRepository;
    private final AccountConsentRepository consentRepository;
    private final AuthSessionService authSessionService;
    private final KakaoUnlinkService kakaoUnlinkService;
    private final GuardianLifecycleService guardianLifecycleService;

    public GuardianKakaoSignupService(KakaoAuthService kakaoAuthService,
                                      GuardianSignupProperties properties,
                                      GuardianInvitationRepository invitationRepository,
                                      StudentGuardianLinkRepository linkRepository,
                                      StudentRepository studentRepository,
                                      AccountRepository accountRepository,
                                      OAuthIdentityRepository identityRepository,
                                      AccountPersonaGrantRepository personaRepository,
                                      AccountConsentRepository consentRepository,
                                      AuthSessionService authSessionService,
                                      KakaoUnlinkService kakaoUnlinkService,
                                      GuardianLifecycleService guardianLifecycleService) {
        this.kakaoAuthService = kakaoAuthService;
        this.properties = properties;
        this.invitationRepository = invitationRepository;
        this.linkRepository = linkRepository;
        this.studentRepository = studentRepository;
        this.accountRepository = accountRepository;
        this.identityRepository = identityRepository;
        this.personaRepository = personaRepository;
        this.consentRepository = consentRepository;
        this.authSessionService = authSessionService;
        this.kakaoUnlinkService = kakaoUnlinkService;
        this.guardianLifecycleService = guardianLifecycleService;
    }

    public SignupStatus status(HttpSession session) {
        kakaoAuthService.requirePendingGuardianSignup(session);
        return new SignupStatus(true, properties.getVersion());
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public AuthResponse signup(GuardianSignupRequest request, HttpServletRequest http) {
        HttpSession session = http.getSession(false);
        KakaoAuthService.PendingGuardianSignup pending = kakaoAuthService.requirePendingGuardianSignup(session);
        if (!request.privacyConsent() || !properties.getVersion().equals(request.consentVersion())) {
            throw new KakaoAuthException("GUARDIAN_CONSENT_REQUIRED", "최신 개인정보 동의가 필요합니다.");
        }
        String tokenHash = GuardianInvitationService.hash(pending.invitation());
        Long studentId = invitationRepository.findStudentIdByTokenHash(tokenHash)
                .orElseThrow(() -> invalidInvitation());
        // Match the merge lock order: student first, then invitation. Never follow a
        // deleted source student's invitation to the merged target automatically.
        Student student = studentRepository.findLockedById(studentId)
                .filter(value -> value.getStatus() == StudentStatus.ACTIVE)
                .orElseThrow(() -> invalidInvitation());
        kakaoUnlinkService.assertNotPending(pending.subject());
        GuardianInvitation invitation = invitationRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> invalidInvitation());
        LocalDateTime now = LocalDateTime.now();
        if (invitation.getUsedAt() != null || invitation.getRevokedAt() != null
                || !invitation.getExpiresAt().isAfter(now)
                || !studentId.equals(invitation.getStudentId())) {
            throw invalidInvitation();
        }
        String last4 = request.parentPhoneLast4();
        if (last4 == null || (!last4.equals(StudentBulkService.last4Digits(student.getParentPhone()))
                && !last4.equals(StudentBulkService.last4Digits(student.getSecondaryParentPhone())))) {
            kakaoAuthService.recordGuardianSignupFailure(session);
            throw new KakaoAuthException("GUARDIAN_PHONE_INVALID", "보호자 휴대폰 뒤 4자리가 일치하지 않습니다.");
        }

        OAuthIdentity identity = identityRepository
                .findByProviderAndProviderSubject(OAuthProvider.KAKAO, pending.subject()).orElse(null);
        Account account;
        if (identity == null) {
            account = accountRepository.save(Account.builder().build());
            identity = OAuthIdentity.builder().account(account).provider(OAuthProvider.KAKAO)
                    .providerSubject(pending.subject()).build();
        } else {
            account = accountRepository.findLockedById(identity.getAccount().getId())
                    .orElseThrow(() -> new KakaoAuthException("ACCOUNT_NOT_FOUND", "연결 계정이 삭제되었습니다. 로그인부터 다시 시작해 주세요."));
        }
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new KakaoAuthException("ACCOUNT_INACTIVE", "사용할 수 없는 계정입니다.");
        }
        kakaoUnlinkService.assertNotPending(pending.subject());

        StudentGuardianLink link = linkRepository
                .findLockedByGuardianAccountIdAndStudentId(account.getId(), student.getId())
                .orElseGet(() -> StudentGuardianLink.builder()
                        .guardianAccountId(account.getId()).studentId(student.getId()).build());
        link.setStatus(GuardianLinkStatus.ACTIVE);
        link.setVerificationMethod("STUDENT_INVITE_AND_PHONE_LAST4");
        link.setVerifiedAt(now);
        linkRepository.save(link);
        if (!personaRepository.existsByAccount_IdAndPersona(account.getId(), AccountPersona.GUARDIAN)) {
            personaRepository.save(AccountPersonaGrant.builder().account(account).persona(AccountPersona.GUARDIAN).build());
        }
        account.setLastLoginAt(now);
        identity.setLastUsedAt(now);
        accountRepository.save(account);
        identityRepository.save(identity);
        consentRepository.save(AccountConsent.builder().accountId(account.getId())
                .persona(AccountPersona.GUARDIAN).consentVersion(properties.getVersion())
                .consentedAt(now).consentMethod("KAKAO_GUARDIAN_SIGNUP")
                .signerIp(clientIp(http)).signerUserAgent(truncate(http.getHeader("User-Agent"), 255)).build());
        invitation.setUsedAt(now);
        invitationRepository.save(invitation);

        var lifecycle = guardianLifecycleService.registerUse(account, now);
        kakaoAuthService.clearPendingGuardianSignup(session);
        authSessionService.bindGuardian(authSessionService.startAuthenticatedSession(http), account.getId(), "보호자",
                lifecycle.getId());
        return AuthResponse.builder().userId(account.getId()).name("보호자")
                .role("GUARDIAN").message("보호자 계정 연결이 완료되었습니다.").build();
    }

    private KakaoAuthException invalidInvitation() {
        return new KakaoAuthException("GUARDIAN_INVITATION_INVALID", "유효하지 않거나 만료된 보호자 초대입니다.");
    }

    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        return forwarded == null || forwarded.isBlank() ? request.getRemoteAddr() : forwarded.split(",")[0].trim();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    public record SignupStatus(boolean ready, String consentVersion) {}
}
