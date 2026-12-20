package com.example.dto;

import java.time.LocalDateTime;
import java.util.List;

public record StudentPrivacyPurgePreviewDto(
        Long studentId,
        String studentName,
        StudentPrivacyPurgeReason reason,
        LocalDateTime withdrawnAt,
        LocalDateTime purgeAfter,
        List<StudentPrivacyPurgeImpactDto> impacts,
        List<String> blockers,
        boolean eligible,
        boolean accountWillBeDeleted,
        String accountRetentionReason,
        boolean kakaoUnlinkRequired,
        PrintNotebookPurgeImpactDto printNotebooks) {
}
