package com.example.dto;

import jakarta.validation.constraints.*;
import java.util.List;

public record SmsPreviewRequest(
        @NotNull @Pattern(regexp = "(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}") String requestId,
        @NotEmpty @Size(max = 500) List<@NotNull @Positive Long> studentIds,
        @NotNull @Pattern(regexp = "GENERAL") String purpose,
        @NotBlank @Size(max = 2000) String message) {}
