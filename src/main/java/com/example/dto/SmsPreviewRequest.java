package com.example.dto;

import jakarta.validation.constraints.*;
import java.util.List;

public record SmsPreviewRequest(
        @NotNull @Pattern(regexp = "(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}") String requestId,
        @Size(max = 500) List<@NotNull @Positive Long> studentIds,
        @NotNull @Pattern(regexp = "GENERAL|DIRECT") String purpose,
        @NotBlank @Size(max = 2000) String message,
        @Size(max = 500) List<@NotBlank @Size(max = 32) String> phones,
        @Positive Long assistantClassId) {

    public SmsPreviewRequest {
        if (studentIds == null) studentIds = List.of();
        if (phones == null) phones = List.of();
    }

    public SmsPreviewRequest(String requestId, List<Long> studentIds, String purpose, String message) {
        this(requestId, studentIds, purpose, message, List.of());
    }

    public SmsPreviewRequest(String requestId, List<Long> studentIds, String purpose, String message, List<String> phones) {
        this(requestId, studentIds, purpose, message, phones, null);
    }

    @Override public String toString() { return "SmsPreviewRequest[content=REDACTED]"; }
}
