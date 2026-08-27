package com.example.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record GuardianSignupRequest(
        @NotBlank @Pattern(regexp = "^[0-9]{4}$") String parentPhoneLast4,
        @NotBlank String consentVersion,
        @AssertTrue boolean privacyConsent
) {}
