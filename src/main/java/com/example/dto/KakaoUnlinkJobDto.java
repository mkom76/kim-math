package com.example.dto;

import com.example.entity.KakaoUnlinkJob;

import java.time.LocalDateTime;

/** Deliberately excludes the Kakao user identifier. */
public record KakaoUnlinkJobDto(Long id, LocalDateTime createdAt, int attempts, String lastFailure) {
    public static KakaoUnlinkJobDto from(KakaoUnlinkJob job) {
        return new KakaoUnlinkJobDto(job.getId(), job.getCreatedAt(), job.getAttempts(), job.getLastFailure());
    }
}
