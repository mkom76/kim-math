package com.example.dto;

import java.util.List;

public record StudentPrivacyPurgeResultDto(
        Long studentId,
        List<StudentPrivacyPurgeImpactDto> impacts,
        boolean accountDeleted,
        long kakaoUnlinkRequests,
        PrintNotebookPurgeImpactDto printNotebooks,
        String printNotebookDeletionBatchId,
        PrintNotebookCleanupDto printNotebookCleanup) {

    public StudentPrivacyPurgeResultDto withPrintNotebookCleanup(PrintNotebookCleanupDto cleanup) {
        return new StudentPrivacyPurgeResultDto(studentId, impacts, accountDeleted, kakaoUnlinkRequests,
                printNotebooks, printNotebookDeletionBatchId, cleanup);
    }
}
