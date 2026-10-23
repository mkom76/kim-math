package com.example.controller;

import com.example.dto.GuardianAccountStatusDto;
import com.example.dto.GuardianPrivacyPurgePreviewDto;
import com.example.dto.GuardianPrivacyPurgeRequest;
import com.example.dto.GuardianPrivacyPurgeResultDto;
import com.example.dto.KakaoUnlinkJobDto;
import com.example.dto.KakaoUnlinkRetryRequest;
import com.example.dto.KakaoUnlinkRetryResult;
import com.example.service.GuardianPrivacyService;
import com.example.service.kakao.KakaoUnlinkService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/operator/guardian-privacy")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('TEACHER', 'ACADEMY_ADMIN', 'ASSISTANT')")
public class OperatorGuardianPrivacyController {
    private final GuardianPrivacyService privacyService;
    private final KakaoUnlinkService kakaoUnlinkService;

    @GetMapping("/expired")
    public List<GuardianAccountStatusDto> expired() {
        return privacyService.expired();
    }

    @PostMapping("/{accountId}/preview")
    public GuardianPrivacyPurgePreviewDto preview(@PathVariable Long accountId,
                                                 @Valid @RequestBody GuardianPrivacyPurgeRequest request) {
        return privacyService.previewOperator(accountId, request);
    }

    @PostMapping("/{accountId}/purge")
    public GuardianPrivacyPurgeResultDto purge(@PathVariable Long accountId,
                                              @Valid @RequestBody GuardianPrivacyPurgeRequest request) {
        return privacyService.purgeOperator(accountId, request);
    }

    @GetMapping("/kakao-unlinks")
    public List<KakaoUnlinkJobDto> pendingUnlinks() {
        return kakaoUnlinkService.pendingForOperator();
    }

    @PostMapping("/kakao-unlinks/{id}/retry")
    public KakaoUnlinkRetryResult retryUnlink(@PathVariable Long id,
                                            @Valid @RequestBody KakaoUnlinkRetryRequest request) {
        return kakaoUnlinkService.retryForOperator(id, request);
    }
}
