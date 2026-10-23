package com.example.dto;

import java.time.LocalDateTime;

public record GuardianAccountStatusDto(
        Long accountId,
        Long lifecycleId,
        long activeLinkCount,
        LocalDateTime lastUsedAt,
        LocalDateTime lastUnlinkedAt,
        LocalDateTime retentionStartedAt,
        LocalDateTime purgeAfter) {
}
