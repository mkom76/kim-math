package com.example.dto;

import java.util.List;

public record GuardianPrivacyPurgeResultDto(
        Long accountId,
        Long lifecycleId,
        List<GuardianPrivacyPurgeImpactDto> impacts,
        boolean accountDeleted,
        long kakaoUnlinkRequests) {
}
