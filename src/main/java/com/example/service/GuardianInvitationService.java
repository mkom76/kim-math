package com.example.service;

import com.example.config.GuardianSignupProperties;
import com.example.config.KakaoAuthProperties;
import com.example.entity.GuardianInvitation;
import com.example.repository.GuardianInvitationRepository;
import com.example.repository.StudentGuardianLinkRepository;
import com.example.entity.GuardianLinkStatus;
import com.example.entity.Student;
import com.example.entity.StudentStatus;
import com.example.repository.StudentRepository;
import com.example.exception.ForbiddenException;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;

@Service
public class GuardianInvitationService {
    private final GuardianInvitationRepository repository;
    private final GuardianSignupProperties properties;
    private final KakaoAuthProperties kakaoProperties;
    private final StudentGuardianLinkRepository linkRepository;
    private final StudentRepository studentRepository;
    private final GuardianLifecycleService guardianLifecycleService;
    private final AuthorizationService authorizationService;
    private final SecureRandom random = new SecureRandom();

    public GuardianInvitationService(GuardianInvitationRepository repository,
                                     GuardianSignupProperties properties,
                                     KakaoAuthProperties kakaoProperties,
                                     StudentGuardianLinkRepository linkRepository,
                                     StudentRepository studentRepository,
                                     GuardianLifecycleService guardianLifecycleService,
                                     AuthorizationService authorizationService) {
        this.repository = repository;
        this.properties = properties;
        this.kakaoProperties = kakaoProperties;
        this.linkRepository = linkRepository;
        this.studentRepository = studentRepository;
        this.guardianLifecycleService = guardianLifecycleService;
        this.authorizationService = authorizationService;
    }

    @Transactional
    public InvitationResponse create(Long studentId) {
        Student student = studentRepository.findLockedById(studentId)
                .filter(s -> s.getStatus() == StudentStatus.ACTIVE && s.getWithdrawnAt() == null)
                .orElseThrow(() -> new ForbiddenException("보호자를 초대할 수 없는 학생입니다"));
        authorizationService.assertCanInviteGuardian(student);
        if (StudentBulkService.last4Digits(student.getParentPhone()) == null
                && StudentBulkService.last4Digits(student.getSecondaryParentPhone()) == null) {
            throw new IllegalArgumentException("보호자 휴대폰 번호를 먼저 등록해 주세요.");
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        LocalDateTime expiresAt = LocalDateTime.now().plusDays(properties.getInvitationTtlDays());
        repository.save(GuardianInvitation.builder().studentId(studentId).tokenHash(hash(token))
                .expiresAt(expiresAt).build());
        String frontendBase = kakaoProperties.getFrontendBaseUrl().replaceAll("/+$", "");
        // URL fragments are not sent in HTTP requests or Referer headers. The SPA exchanges
        // this secret through a CSRF-protected POST body before starting OAuth.
        return new InvitationResponse(frontendBase + "/guardian/join#" + token, expiresAt);
    }

    public static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    @Transactional(readOnly = true)
    public int activeLinkCount(HttpSession session) {
        return linkRepository.findByStudentIdAndStatus(requireActiveStudent(session, false).getId(), GuardianLinkStatus.ACTIVE).size();
    }

    @Transactional
    public void revokeStudentLinks(HttpSession session) {
        Long studentId = requireActiveStudent(session, true).getId();
        var accountIds = linkRepository.findGuardianAccountIdsByStudentIdAndStatus(studentId, GuardianLinkStatus.ACTIVE);
        guardianLifecycleService.lockAccounts(accountIds);
        // Reload current relationship rows after the Account lock, not from an older snapshot.
        var changed = new java.util.ArrayList<com.example.entity.StudentGuardianLink>();
        for (Long accountId : accountIds) {
            linkRepository.findLockedByGuardianAccountIdAndStudentId(accountId, studentId)
                    .filter(link -> link.getStatus() == GuardianLinkStatus.ACTIVE).ifPresent(link -> {
                        link.setStatus(GuardianLinkStatus.REVOKED);
                        changed.add(link);
                    });
        }
        linkRepository.saveAllAndFlush(changed);
        guardianLifecycleService.disconnected(changed.stream()
                .map(com.example.entity.StudentGuardianLink::getGuardianAccountId).distinct().toList(), LocalDateTime.now());
        repository.revokeUnusedByStudentId(studentId, LocalDateTime.now());
    }

    private Student requireActiveStudent(HttpSession session, boolean forUpdate) {
        if (session == null) {
            throw new ForbiddenException("학생 로그인이 필요합니다.");
        }
        if (!"STUDENT".equals(session.getAttribute("userRole"))
                || !(session.getAttribute("userId") instanceof Long studentId)) {
            throw new ForbiddenException("학생 로그인이 필요합니다.");
        }
        return (forUpdate ? studentRepository.findLockedById(studentId) : studentRepository.findById(studentId))
                .filter(student -> student.getStatus() == StudentStatus.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("학생 계정이 변경되었거나 비활성화되었습니다. 다시 로그인해 주세요."));
    }

    public record InvitationResponse(String invitationUrl, LocalDateTime expiresAt) {}
}
