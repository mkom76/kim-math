package com.example.dto;

import jakarta.validation.constraints.NotNull;

public record StudentPrivacyPurgeRequest(
        @NotNull StudentPrivacyPurgeReason reason,
        boolean identityVerified,
        Long confirmationStudentId,
        String printNotebookRevision,
        boolean printNotebookAcknowledged) {
}
