package com.example.dto;

import java.util.List;

public record StudentPrivacyPurgeResultDto(
        Long studentId,
        List<StudentPrivacyPurgeImpactDto> impacts,
        boolean accountDeleted,
        long kakaoUnlinkRequests) {
}
