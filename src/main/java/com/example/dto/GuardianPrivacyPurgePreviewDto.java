package com.example.dto;

import java.time.LocalDateTime;
import java.util.List;

public record GuardianPrivacyPurgePreviewDto(
        Long accountId,
        Long lifecycleId,
        GuardianPrivacyPurgeReason reason,
        LocalDateTime lastUsedAt,
        LocalDateTime lastUnlinkedAt,
        LocalDateTime purgeAfter,
        long activeLinkCount,
        List<GuardianPrivacyPurgeImpactDto> impacts,
        List<String> blockers,
        boolean eligible,
        boolean accountWillBeDeleted,
        String accountRetentionReason,
        boolean kakaoUnlinkRequired) {
}
