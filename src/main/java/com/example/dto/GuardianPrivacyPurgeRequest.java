package com.example.dto;

import jakarta.validation.constraints.NotNull;

public record GuardianPrivacyPurgeRequest(
        @NotNull GuardianPrivacyPurgeReason reason,
        boolean identityVerified,
        Long confirmationAccountId,
        @NotNull Long confirmationLifecycleId,
        boolean confirmed) {
}
