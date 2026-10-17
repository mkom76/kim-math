package com.example.controller;

import com.example.dto.KakaoUnlinkJobDto;
import com.example.dto.KakaoUnlinkRetryRequest;
import com.example.dto.KakaoUnlinkRetryResult;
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
@RequestMapping("/api/admin/kakao-unlinks")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ACADEMY_ADMIN')")
public class AdminKakaoUnlinkController {
    private final KakaoUnlinkService service;

    @GetMapping
    public List<KakaoUnlinkJobDto> pending() {
        return service.pending();
    }

    @PostMapping("/{jobId}/retry")
    public KakaoUnlinkRetryResult retry(@PathVariable Long jobId, @Valid @RequestBody KakaoUnlinkRetryRequest request) {
        return service.retry(jobId, request);
    }
}
