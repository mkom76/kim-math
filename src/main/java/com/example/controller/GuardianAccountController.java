package com.example.controller;

import com.example.dto.GuardianAccountStatusDto;
import com.example.dto.GuardianPrivacyPurgePreviewDto;
import com.example.dto.GuardianPrivacyPurgeRequest;
import com.example.dto.GuardianPrivacyPurgeResultDto;
import com.example.exception.ForbiddenException;
import com.example.service.GuardianLifecycleService;
import com.example.service.GuardianPrivacyService;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/guardian/account")
@RequiredArgsConstructor
@PreAuthorize("hasRole('GUARDIAN')")
public class GuardianAccountController {
    private final GuardianPrivacyService privacyService;
    private final GuardianLifecycleService lifecycleService;

    @GetMapping
    public GuardianAccountStatusDto status(HttpSession session) {
        return privacyService.status(sessionId(session, "userId"), sessionId(session, "guardianLifecycleId"));
    }

    @PostMapping("/activity")
    public GuardianAccountStatusDto activity(HttpSession session) {
        Long accountId = sessionId(session, "userId");
        Long lifecycleId = sessionId(session, "guardianLifecycleId");
        lifecycleService.touch(accountId, lifecycleId);
        return privacyService.status(accountId, lifecycleId);
    }

    @PostMapping("/preview")
    public GuardianPrivacyPurgePreviewDto preview(HttpSession session,
                                                @Valid @RequestBody GuardianPrivacyPurgeRequest request) {
        return privacyService.previewSelf(sessionId(session, "userId"),
                sessionId(session, "guardianLifecycleId"), request);
    }

    @PostMapping("/withdraw")
    public GuardianPrivacyPurgeResultDto withdraw(HttpSession session,
                                                 @Valid @RequestBody GuardianPrivacyPurgeRequest request) {
        GuardianPrivacyPurgeResultDto result = privacyService.withdraw(sessionId(session, "userId"),
                sessionId(session, "guardianLifecycleId"), request);
        // Invalidate only after a committed erasure. Failed validation/rollback leaves this session intact.
        session.invalidate();
        SecurityContextHolder.clearContext();
        return result;
    }

    private Long sessionId(HttpSession session, String name) {
        if (!(session.getAttribute(name) instanceof Long id)) {
            throw new ForbiddenException("보호자 역할의 인증 정보를 확인할 수 없습니다");
        }
        return id;
    }
}
