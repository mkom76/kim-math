package com.example.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record StudentKakaoSignupRequest(
        @NotNull Long studentId,
        @NotBlank @Pattern(regexp = "^[0-9]{4}$") String pin,
        @NotBlank String consentVersion,
        @AssertTrue boolean minimumAgeConfirmed,
        @AssertTrue boolean privacyConsent
) {}
