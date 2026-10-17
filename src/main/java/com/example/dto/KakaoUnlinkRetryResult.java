package com.example.dto;

public record KakaoUnlinkRetryResult(Long jobId, boolean completed, String lastFailure) {}
