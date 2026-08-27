package com.example.service;

import com.example.config.GuardianSignupProperties;
import com.example.config.KakaoAuthProperties;
import com.example.entity.GuardianInvitation;
import com.example.repository.GuardianInvitationRepository;
import com.example.repository.StudentGuardianLinkRepository;
import com.example.entity.GuardianLinkStatus;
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
    private final SecureRandom random = new SecureRandom();

    public GuardianInvitationService(GuardianInvitationRepository repository,
                                     GuardianSignupProperties properties,
                                     KakaoAuthProperties kakaoProperties,
                                     StudentGuardianLinkRepository linkRepository) {
        this.repository = repository;
        this.properties = properties;
        this.kakaoProperties = kakaoProperties;
        this.linkRepository = linkRepository;
    }

    @Transactional
    public InvitationResponse create(HttpSession session) {
        if (!"STUDENT".equals(session.getAttribute("userRole"))
                || !(session.getAttribute("userId") instanceof Long studentId)) {
            throw new IllegalArgumentException("학생 로그인이 필요합니다.");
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
        return linkRepository.findByStudentIdAndStatus(studentId(session), GuardianLinkStatus.ACTIVE).size();
    }

    @Transactional
    public void revokeStudentLinks(HttpSession session) {
        var links = linkRepository.findByStudentIdAndStatus(studentId(session), GuardianLinkStatus.ACTIVE);
        links.forEach(link -> link.setStatus(GuardianLinkStatus.REVOKED));
        linkRepository.saveAll(links);
    }

    private Long studentId(HttpSession session) {
        if (!"STUDENT".equals(session.getAttribute("userRole"))
                || !(session.getAttribute("userId") instanceof Long studentId)) {
            throw new IllegalArgumentException("학생 로그인이 필요합니다.");
        }
        return studentId;
    }

    public record InvitationResponse(String invitationUrl, LocalDateTime expiresAt) {}
}
